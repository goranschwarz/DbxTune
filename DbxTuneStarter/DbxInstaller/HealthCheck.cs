using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net.Http;
using System.Net.Sockets;
using System.Security.Principal;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32;

namespace DbxInstaller
{
    internal enum HealthStatus { Ok, Info, Warn, Fail, Skipped }

    // Install / Upgrade: right after the service was (re)started — waits for the processes, Central and
    // the first data. Diagnose: the "Check installation…" button / --diagnose — no waiting, the state now.
    internal enum HealthCheckMode { Install, Upgrade, Diagnose }

    // One line of a check: what was found, and for WARN/FAIL what to do about it.
    internal sealed record HealthItem(HealthStatus Status, string Text, string? WayForward = null);

    // The result of one check: its items, and the worst status of them.
    internal sealed class HealthResult
    {
        public string Title { get; }
        public List<HealthItem> Items { get; } = new();
        public HealthResult(string title) => Title = title;

        public HealthStatus Status =>
            Items.Any(i => i.Status == HealthStatus.Fail) ? HealthStatus.Fail
          : Items.Any(i => i.Status == HealthStatus.Warn) ? HealthStatus.Warn
          : Items.Any(i => i.Status == HealthStatus.Ok)   ? HealthStatus.Ok
          : Items.Any(i => i.Status == HealthStatus.Skipped) ? HealthStatus.Skipped
          : HealthStatus.Ok;

        public void Ok(string text)                       => Items.Add(new(HealthStatus.Ok, text));
        public void Info(string text)                     => Items.Add(new(HealthStatus.Info, text));
        public void Skip(string text)                     => Items.Add(new(HealthStatus.Skipped, text));
        public void Warn(string text, string? way = null) => Items.Add(new(HealthStatus.Warn, text, way));
        public void Fail(string text, string? way = null) => Items.Add(new(HealthStatus.Fail, text, way));
    }

    // Health check of an installation: the service account, the service, the software, and then what runs
    // (service, Java, environment, started processes, Central, first data, disk/memory/mail). Report only —
    // nothing is changed. Each WARN/FAIL says what was found and the way forward. See
    // tasks/todo_2026-12-05_installer_health_check.md.
    internal static class HealthCheck
    {
        private const string SvcName = "DbxStarterService";

        // What one check finds and a later one needs (the account's SIDs, the web port, SERVER_LIST, …).
        private sealed class State
        {
            public required InstallConfig C;
            public required HealthCheckMode Mode;
            public required bool ServiceExpected;   // false: the user unchecked "Start DbxStarterService now"

            public string Account = "";
            public bool Gmsa;
            public HashSet<string> Sids = new(StringComparer.OrdinalIgnoreCase);  // from the service logon token
            public bool ServiceLogonOk;
            public bool LogonUntested;                // no password to test with (--diagnose: the service's copy is unreadable)
            public string? Password;                 // the stored service password, when it works — never logged
            public string? ProfileDir;
            public Dictionary<string, string> UserEnv = new(StringComparer.OrdinalIgnoreCase);  // the account's, unexpanded
            public Dictionary<string, string> Vars = new(StringComparer.OrdinalIgnoreCase);     // system + account, for %X%

            public string? BinaryPath;
            public bool ServiceRunning;
            public int WebPort = 8055;
            public string WebBind = "localhost";
            public bool ManageCentral = true;
            public int CentralPort = 80;
            public List<ServerEntry> Entries = new();
            public List<ProcStatus>? Processes;      // from the service's /api/status
        }

        private sealed record ServerEntry(string Name, bool Enabled, string Script, string ScriptFile, string ConfigFile);
        private sealed record ProcStatus(string Name, string Alias, bool Running, string ProcessId, string StartTime,
                                         string ConsoleFile, string LogFile, string CommandLine, string Info);

        private static readonly HttpClient Http = new(new HttpClientHandler { AllowAutoRedirect = false })
        {
            Timeout = TimeSpan.FromSeconds(10),
        };

        // ── Run all checks, in this order ───────────────────────────────────────

        // The checks in the order RunAllAsync runs them — the page lists them all before they run.
        internal static readonly string[] CheckTitles =
        {
            "A. Service account", "B. Service configuration", "C. Software and files",
            "1. DbxStarterService running", "2. Java for the service account", "3. The account's DBXTUNE_* variables",
            "4. Test run as the service account", "5. Processes started by DbxStarterService", "6. DbxTune Central answers",
            "7. Data from the collectors", "8. Disk, memory, anti-virus, mail",
        };

        internal static async Task<List<HealthResult>> RunAllAsync(InstallConfig c, HealthCheckMode mode, bool serviceExpected,
            Action<HealthResult> onResult, Action<string> progress, CancellationToken skipWait)
        {
            var s = new State { C = c, Mode = mode, ServiceExpected = serviceExpected };
            s.Account = c.ServiceAccount;
            s.Gmsa = InstallActions.IsGmsa(s.Account);
            var results = new List<HealthResult>();

            async Task Add(string what, Func<HealthResult> check) => Done(what, await Task.Run(check));
            async Task AddAsync(string what, Func<Task<HealthResult>> check) => Done(what, await Task.Run(check));
            void Done(string what, HealthResult r) { results.Add(r); onResult(r); }

            progress("Checking the service account…");
            await Add("A", () => Guard(CheckTitles[0], r => CheckAccount(s, r)));
            FillDefaultDirs(s);
            progress("Checking the service configuration…");
            await Add("B", () => Guard(CheckTitles[1], r => CheckServiceConfig(s, r)));
            progress("Checking the software and files…");
            await Add("C", () => Guard(CheckTitles[2], r => CheckSoftware(s, r)));
            progress("Checking that DbxStarterService runs…");
            await Add("1", () => Guard(CheckTitles[3], r => CheckServiceRunning(s, r)));
            progress("Checking Java for the service account…");
            await Add("2", () => Guard(CheckTitles[4], r => CheckJava(s, r)));
            progress("Checking the service account's environment variables…");
            await Add("3", () => Guard(CheckTitles[5], r => CheckEnvVars(s, r)));
            progress("Running a test as the service account (folders, SERVER_LIST, java)…");
            await Add("4", () => Guard(CheckTitles[6], r => CheckAsAccount(s, r)));
            await AddAsync("5", () => GuardAsync(CheckTitles[7], r => CheckProcessesAsync(s, r, progress, skipWait)));
            await AddAsync("6", () => GuardAsync(CheckTitles[8], r => CheckCentralAsync(s, r, progress, skipWait)));
            await AddAsync("7", () => GuardAsync(CheckTitles[9], r => CheckFirstDataAsync(s, r, progress, skipWait)));
            progress("Checking disk, memory, Defender and mail…");
            await Add("8", () => Guard(CheckTitles[10], r => CheckSanity(s, r)));
            progress("");
            return results;
        }

        // Folders the account's DBXTUNE_* variables don't give (or that couldn't be read): DbxStarterService's
        // own defaults, <profile>\.dbxtune\dbxc\conf|log|info|reports|data.
        private static void FillDefaultDirs(State s)
        {
            var c = s.C;
            string dbxtune = Path.Combine(s.ProfileDir ?? InstallActions.AccountHome(s.Account), ".dbxtune");
            string dbxc = Path.Combine(dbxtune, "dbxc");
            if (c.DbxUserHome.Length   == 0) c.DbxUserHome   = dbxtune;
            if (c.DbxConfDir.Length    == 0) c.DbxConfDir    = Path.Combine(dbxc, "conf");
            if (c.DbxLogDir.Length     == 0) c.DbxLogDir     = Path.Combine(dbxc, "log");
            if (c.DbxInfoDir.Length    == 0) c.DbxInfoDir    = Path.Combine(dbxc, "info");
            if (c.DbxReportsDir.Length == 0) c.DbxReportsDir = Path.Combine(dbxc, "reports");
            if (c.DbxSaveDir.Length    == 0) c.DbxSaveDir    = Path.Combine(dbxc, "data");
        }

        // A check that throws is reported as FAIL of that check — the others still run.
        private static HealthResult Guard(string title, Action<HealthResult> check)
        {
            var r = new HealthResult(title);
            try { check(r); }
            catch (Exception ex) { r.Fail($"The check itself failed: {ex.Message}"); }
            return r;
        }

        private static async Task<HealthResult> GuardAsync(string title, Func<HealthResult, Task> check)
        {
            var r = new HealthResult(title);
            try { await check(r); }
            catch (Exception ex) { r.Fail($"The check itself failed: {ex.Message}"); }
            return r;
        }

        // ── A. The service account ──────────────────────────────────────────────

        private static void CheckAccount(State s, HealthResult r)
        {
            string account = s.Account;
            r.Info($"Account: {account}{(s.Gmsa ? "  (gMSA)" : "")}");

            string sid;
            try { sid = LsaPrivileges.GetSidString(account); }
            catch (Exception ex)
            {
                r.Fail($"The account can't be found: {ex.Message}",
                       "Was it deleted or renamed (in AD)? Create it again with the same name, then run this installer: Upgrade / Repair. " +
                       "Or install again with an existing account.");
                return;
            }
            r.Ok($"Exists (SID {sid}).");
            s.Sids.Add(sid);

            // State: disabled, locked, expired, password expired / can expire, 'Log On To', Protected Users.
            var props = s.Gmsa ? null : AccountProperties.Read(account);
            if (s.Gmsa)
                r.Info("gMSA — Active Directory manages it and its password.");
            else if (props == null)
                r.Warn("Could not read the account's settings (no domain controller reachable?) — enabled / locked / expired not checked.");
            else if (props.Count == 0)
                r.Ok("Enabled, not locked out, not expired, password never expires.");
            else
                foreach (var f in props)
                    if (f.Serious) r.Fail(f.Text); else r.Warn(f.Text);

            // Profile: the service loads it at start — the DBXTUNE_* variables live in it.
            s.ProfileDir = UninstallActions.GetProfileDir(account);
            if (s.ProfileDir == null)
                r.Fail("The account has no profile folder — the service can't read its DBXTUNE_* variables.",
                       "Run this installer: Upgrade / Repair (step 'Create user profile').");
            else if (!File.Exists(Path.Combine(s.ProfileDir, "NTUSER.DAT")))
                r.Fail($"Profile folder {s.ProfileDir} has no NTUSER.DAT — the account's settings and DBXTUNE_* variables are missing.",
                       "Run this installer: Upgrade / Repair (step 'Create user profile').");
            else
                r.Ok($"Profile folder: {s.ProfileDir}");

            // One service logon with the account's password. Right after Install / Upgrade the installer
            // has the password that was just set in the service — use that. Otherwise (--diagnose) try
            // the copy the service keeps (LSA secret _SC_DbxStarterService); Windows normally lets only
            // SYSTEM read it, so an elevated installer usually can't — that is not a fault of the install.
            string? password = string.IsNullOrEmpty(s.C.Password) ? null : s.C.Password;
            string which = "The password entered in this installer (set in DbxStarterService)";
            if (!s.Gmsa)
            {
                if (password == null)
                {
                    which = "The password stored in DbxStarterService";
                    try { password = LsaPrivileges.GetServicePassword(SvcName); } catch { /* reported below */ }
                }
                if (string.IsNullOrEmpty(password))
                    s.LogonUntested = true;   // nothing to report here: only matters when the service doesn't run (check 1 says so)
                else
                {
                    int err = InstallActions.LogonAs(account, password, InstallActions.LOGON32_LOGON_SERVICE, s.Sids);
                    if (err == 0)
                    {
                        s.ServiceLogonOk = true;
                        s.Password = password;
                        r.Ok($"{which} works (service logon test).");
                    }
                    else
                        r.Fail($"{which} does NOT work: " + InstallActions.DescribeLogonError(err),
                               err == 1326
                                   ? "The password was changed after the install (in AD, or with 'net user'). Run this installer: " +
                                     "Upgrade / Repair, and enter the new password — it sets it in the service. " +
                                     "(Or: services.msc > DbxStarterService > Log On.)"
                                   : err == 1385
                                   ? "'Log on as a service' is not allowed for the account — see the Group Policy lines below; ask the AD administrator."
                                   : "Fix the account as described, then: Upgrade / Repair.");
                }
            }

            // User rights the installer grants (directly to the account).
            List<string>? rights = null;
            try { rights = LsaPrivileges.GetAccountRights(account); }
            catch (Exception ex) { r.Warn($"Could not read the account's user rights: {ex.Message}"); }
            if (rights != null)
            {
                foreach (var (right, name, consequence, notForGmsa) in InstallActions.PolicyAllowRights)
                {
                    if (!LsaPrivileges.InstallerGrantedRights.Contains(right)) continue;   // given through a group (Remote Desktop Users)
                    if (notForGmsa && s.Gmsa) continue;
                    if (rights.Contains(right, StringComparer.OrdinalIgnoreCase))
                        r.Ok($"User right '{name}'.");
                    else if (right == LsaPrivileges.SeServiceLogonRight && s.ServiceLogonOk)
                        r.Ok($"User right '{name}' — not granted to the account itself, but the service logon works (through a group or GPO).");
                    else if (right == LsaPrivileges.SeServiceLogonRight)
                        r.Fail($"User right '{name}' is NOT granted — {consequence}.",
                               "Run this installer: Upgrade / Repair (grants it). If a domain GPO sets this right, ask the AD administrator to include the account.");
                    else
                        r.Warn($"User right '{name}' is not granted — {consequence}.",
                               "Run this installer: Upgrade / Repair (grants it again).");
                }
            }

            // Local groups (by well-known SID — the names depend on the OS language).
            foreach (var (groupSid, name, consequence, notForGmsa) in InstallActions.PolicyLocalGroups)
            {
                if (notForGmsa && s.Gmsa) continue;
                bool? member = s.ServiceLogonOk ? s.Sids.Contains(groupSid) : IsLocalGroupMember(groupSid, account);
                if (member == true) r.Ok($"Member of '{name}'.");
                else if (member == null) r.Info($"Could not check membership of '{name}'.");
                else if (groupSid == "S-1-5-32-555") r.Info($"Not a member of '{name}' — {consequence} (only needed to log on as the account).");
                else r.Warn($"Not a member of '{name}' — {consequence}.", "Run this installer: Upgrade / Repair (step 'Add to local groups').");
            }

            // Group Policy + logon tests: the installer's own 'Check logon rights' step, read only, with the stored password.
            if (s.Gmsa || s.ServiceLogonOk)
            {
                var cc = new InstallConfig { ServiceAccount = account, Password = password ?? "", Mode = s.C.Mode };
                var lines = new List<string>();
                try
                {
                    InstallActions.Steps.First(st => st.Name == "Check logon rights").Run!(cc, msg => lines.Add(msg)).GetAwaiter().GetResult();
                    foreach (var line in lines) r.Info("Logon rights: " + line);
                    if (cc.PolicyWarningDetail.Length > 0)
                        r.Warn("Group Policy: " + cc.PolicyWarningDetail);
                    else
                        r.Ok("Group Policy / logon rights: no problem found.");
                }
                catch (Exception ex)
                {
                    foreach (var line in lines) r.Info("Logon rights: " + line);
                    r.Fail("Logon rights: " + ex.Message);
                }
            }
        }

        // Is the account in the local group (by SID)? null = couldn't tell. Used when there is no logon token.
        private static bool? IsLocalGroupMember(string groupSid, string account)
        {
            try
            {
                string group = new SecurityIdentifier(groupSid).Translate(typeof(NTAccount)).Value;
                if (group.Contains('\\')) group = group.Split('\\', 2)[1];
                var (ok, output) = InstallActions.Run("net", $"localgroup \"{group}\"");
                if (!ok) return null;
                string user = account.Contains('\\') ? account.Split('\\', 2)[1] : account.Contains('@') ? account.Split('@')[0] : account;
                return output.Split('\n').Any(l =>
                {
                    string m = l.Trim();
                    return m.Equals(account, StringComparison.OrdinalIgnoreCase) || m.Equals(user, StringComparison.OrdinalIgnoreCase) ||
                           m.EndsWith("\\" + user, StringComparison.OrdinalIgnoreCase);
                });
            }
            catch { return null; }
        }

        // ── B. The service configuration ────────────────────────────────────────

        private static void CheckServiceConfig(State s, HealthResult r)
        {
            var (registered, qc) = InstallActions.Run("sc", $"qc {SvcName}");
            if (!registered)
            {
                r.Fail("DbxStarterService is not registered as a Windows service.",
                       "Run this installer: Install (Upgrade / Repair does not register the service).");
                return;
            }
            string Field(string name) => qc.Split('\n').Select(l => l.Trim())
                .Where(l => l.StartsWith(name, StringComparison.OrdinalIgnoreCase))
                .Select(l => l[(l.IndexOf(':') + 1)..].Trim()).FirstOrDefault() ?? "";

            // The program
            string bin = Field("BINARY_PATH_NAME");
            string exe = bin.StartsWith('"') ? bin.Trim('"').Split('"')[0] : bin.Split(' ')[0];
            s.BinaryPath = exe;
            if (File.Exists(exe)) r.Ok($"Program: {exe}");
            else r.Fail($"The service program does not exist: {exe}",
                        "Run this installer: Upgrade / Repair (step 'Copy DbxStarter executables').");

            if (InstallActions.IsAspNetCore10Installed()) r.Ok("ASP.NET Core Runtime 10 is installed.");
            else r.Fail("ASP.NET Core Runtime 10 is not installed — DbxStarterService can't start without it (error 1053).",
                        "Install the 'ASP.NET Core Runtime 10' (x64) from https://dotnet.microsoft.com/download/dotnet/10.0, then start the service.");

            // Start type
            string startType = Field("START_TYPE");
            if (startType.Contains("AUTO_START", StringComparison.OrdinalIgnoreCase))
                r.Ok($"Start type: automatic{(startType.Contains("DELAYED", StringComparison.OrdinalIgnoreCase) ? " (delayed)" : "")}.");
            else if (startType.Contains("DISABLED", StringComparison.OrdinalIgnoreCase))
                r.Fail("The service is DISABLED.", "sc config DbxStarterService start= auto");
            else
                r.Warn($"Start type is not automatic ({startType}) — the service does not start after a reboot.", "sc config DbxStarterService start= auto");

            // Account
            string runsAs = Field("SERVICE_START_NAME");
            string norm = runsAs.StartsWith(@".\") ? runsAs[2..] : runsAs;
            if (norm.Equals(s.Account, StringComparison.OrdinalIgnoreCase) ||
                norm.Equals($"{Environment.MachineName}\\{s.Account}", StringComparison.OrdinalIgnoreCase))
                r.Ok($"Runs as: {runsAs}");
            else
                r.Warn($"Runs as '{runsAs}', expected '{s.Account}'.", "Run this installer: Upgrade / Repair (sets the account and password of the service).");

            // Failure recovery — older installs reboot the server at the 3rd crash
            var (_, qf) = InstallActions.Run("sc", $"qfailure {SvcName}");
            const string recoveryCmd = "sc failure DbxStarterService reset= 86400 actions= restart/60000/restart/60000/restart/60000";
            // Match the action ("REBOOT -- Delay = ..."), not the 'REBOOT_MESSAGE :' line sc always prints.
            if (Regex.IsMatch(qf, @"\bREBOOT\s+--", RegexOptions.IgnoreCase))
                r.Warn("Failure recovery includes REBOOT — a 3rd crash within a day restarts this server.",
                       "Run this installer: Upgrade / Repair (sets restart / restart / restart), or: " + recoveryCmd);
            else if (qf.Contains("RESTART", StringComparison.OrdinalIgnoreCase))
                r.Ok("Failure recovery: restart the service.");
            else
                r.Warn("No failure recovery — the service is not restarted when it stops unexpectedly.", recoveryCmd);

            // Start/stop rights for the account (the ACE GrantServiceControlRights adds)
            string? sid = null;
            try { sid = LsaPrivileges.GetSidString(s.Account); } catch { /* check A reports it */ }
            if (sid != null)
            {
                var (_, sd) = InstallActions.Run("sc", $"sdshow {SvcName}");
                var ace = Regex.Match(sd, $@"\(A;[^;]*;([A-Z]+);[^;]*;[^;]*;{Regex.Escape(sid)}\)", RegexOptions.IgnoreCase);
                if (ace.Success && ace.Groups[1].Value.Contains("RP") && ace.Groups[1].Value.Contains("WP"))
                    r.Ok("The account may start and stop the service.");
                else
                    r.Warn("The account may not start/stop its own service — DbxStarterClient and the Web UI can't restart it.",
                           "Run this installer: Upgrade / Repair (step 'Configure service account').");
            }

            // Config: HKLM\...\DbxStarterService\Parameters\ConfigDir → DbxStarterService.json
            string? confDir = Registry.GetValue(@"HKEY_LOCAL_MACHINE\SYSTEM\CurrentControlSet\Services\DbxStarterService\Parameters", "ConfigDir", null) as string;
            string? json = confDir != null ? Path.Combine(confDir, "DbxStarterService.json")
                         : s.BinaryPath != null ? Path.Combine(Path.GetDirectoryName(s.BinaryPath) ?? "", "DbxStarterService.json") : null;
            if (confDir == null)
                r.Warn("The service's ConfigDir is not set in the registry — it looks for DbxStarterService.json next to its program.",
                       $"Set it: reg add HKLM\\SYSTEM\\CurrentControlSet\\Services\\DbxStarterService\\Parameters /v ConfigDir /d \"{s.C.DbxConfDir}\"");
            if (json != null && File.Exists(json))
            {
                try
                {
                    using var doc = JsonDocument.Parse(File.ReadAllText(json));
                    if (doc.RootElement.TryGetProperty("DbxStarter", out var sec))
                    {
                        if (sec.TryGetProperty("WebPort", out var p) && p.TryGetInt32(out int port)) s.WebPort = port;
                        if (sec.TryGetProperty("WebBind", out var b) && b.GetString() is string bind) s.WebBind = bind;
                        if (sec.TryGetProperty("ManageDbxCentral", out var m) && (m.ValueKind == JsonValueKind.True || m.ValueKind == JsonValueKind.False))
                            s.ManageCentral = m.GetBoolean();
                    }
                    r.Ok($"Config: {json}  (WebPort {s.WebPort}, WebBind {s.WebBind}, ManageDbxCentral {s.ManageCentral})");
                }
                catch (Exception ex)
                {
                    r.Fail($"{json} can't be read: {ex.Message} — the service uses its defaults.", "Fix the JSON (or delete the file and run Install to write it again).");
                }
            }
            else
                r.Info($"No DbxStarterService.json{(json != null ? $" at {json}" : "")} — the service uses its defaults (WebPort 8055, localhost).");
            s.C.WebPort = s.WebPort;
            s.C.WebBind = s.WebBind;
            s.C.ManageDbxCentral = s.ManageCentral;
        }

        // ── C. Software and files ───────────────────────────────────────────────

        private static void CheckSoftware(State s, HealthResult r)
        {
            var c = s.C;
            BuildVars(s);

            // <InstallDir>\0 → the version folder
            string home0 = Path.Combine(c.InstallDir, "0");
            var di = new DirectoryInfo(home0);
            if (!di.Exists && di.LinkTarget == null)
                r.Fail($"{home0} does not exist — there is no DbxTune software to start.", "Run this installer: Upgrade / Repair (installs the package again).");
            else if (di.LinkTarget != null)
            {
                string target = Path.GetFullPath(di.LinkTarget, c.InstallDir);
                if (Directory.Exists(target)) r.Ok($"{home0} → {target}  (DbxTune {Path.GetFileName(target.TrimEnd('\\'))})");
                else r.Fail($"{home0} points to {target}, which does not exist.", "Run this installer: Upgrade / Repair (installs the package again).");
            }
            else
                r.Info($"{home0} is a folder, not a link to a version folder.");

            foreach (var rel in new[] { @"bin\dbxtune.bat", @"bin\dbxcentral.bat", @"lib\dbxtune.jar" })
            {
                string f = Path.Combine(home0, rel);
                if (!File.Exists(f)) r.Fail($"Missing: {f}", "Run this installer: Upgrade / Repair (installs the package again).");
            }

            // DbxStarter programs and their versions
            string exeDir = s.BinaryPath != null ? Path.GetDirectoryName(s.BinaryPath)! : Path.Combine(c.InstallDir, "win", "bin");
            foreach (var name in new[] { "DbxStarterService.exe", "DbxStarterClient.exe" })
            {
                string f = Path.Combine(exeDir, name);
                if (File.Exists(f)) r.Ok($"{name} {FileVersionInfo.GetVersionInfo(f).FileVersion}  ({exeDir})");
                else r.Fail($"Missing: {f}", "Run this installer: Upgrade / Repair (step 'Copy DbxStarter executables').");
            }
            r.Info($"This installer: DbxInstaller {DbxStarterCommon.Version.VersionString}");

            // SERVER_LIST and the start scripts
            string serverList = InstallActions.GetServerListPath(c);
            if (!File.Exists(serverList))
                r.Fail($"{serverList} does not exist — DbxStarterService stops right after it starts.",
                       "Run this installer: Upgrade / Repair ('Initialize DbxTune home' creates it), then add your servers (DbxStarterClient).");
            else
            {
                s.Entries = ReadServerList(serverList, s);
                int enabled = s.Entries.Count(e => e.Enabled);
                if (enabled == 0)
                    r.Warn($"{serverList}: no enabled server — nothing is monitored.",
                           "Add a server: DbxStarterClient > SERVER_LIST, or the DBMS configuration wizard of the installer.");
                else
                    r.Ok($"{serverList}: {s.Entries.Count} entr{(s.Entries.Count == 1 ? "y" : "ies")}, {enabled} enabled.");
                foreach (var e in s.Entries.Where(e => e.Enabled))
                {
                    if (File.Exists(e.ScriptFile)) r.Ok($"'{e.Name}': start script {e.ScriptFile}");
                    else r.Fail($"'{e.Name}': start script not found: {e.ScriptFile}",
                                "Fix the path in SERVER_LIST, or create the script (the installer's DBMS configuration wizard).");
                }
            }
            if (s.ManageCentral)
            {
                string script = s.UserEnv.TryGetValue("DBXTUNE_CENTRAL_START_SCRIPT", out var v) && v.Length > 0
                    ? Expand(v, s.Vars)
                    : Path.Combine(s.ProfileDir ?? InstallActions.AccountHome(s.Account), ".dbxtune", "dbxc", "bin", "start_dbxcentral.bat");
                if (File.Exists(script)) r.Ok($"DbxCentral start script: {script}");
                else r.Fail($"DbxCentral start script not found: {script} — the service can't start Central.",
                            "Run this installer: Upgrade / Repair ('Initialize DbxTune home' creates it).");
            }

            // Firewall rules the 'Configure firewall' step adds
            string centralConf = Path.Combine(c.DbxConfDir, "DBX_CENTRAL.conf");
            s.CentralPort = InstallActions.ReadJavaPropInt(centralConf, "DbxTuneCentral.web.http.port.windows", 80);
            var rules = new List<(string Name, int Port)> { (InstallActions.FwRuleCentralHttp, s.CentralPort) };
            if (s.WebPort > 0 && !s.WebBind.Equals("localhost", StringComparison.OrdinalIgnoreCase))
                rules.Add((InstallActions.FwRuleStarterWeb, s.WebPort));
            foreach (var (name, port) in rules)
            {
                var (ok, output) = InstallActions.Run("netsh", $"advfirewall firewall show rule name=\"{name}\"");
                if (ok && !output.Contains("No rules match", StringComparison.OrdinalIgnoreCase))
                    r.Ok($"Firewall rule '{name}'.");
                else
                    r.Warn($"Firewall rule '{name}' (TCP {port} inbound) is missing — other computers can't reach port {port}.",
                           $"netsh advfirewall firewall add rule name=\"{name}\" dir=in action=allow protocol=TCP localport={port}");
            }
        }

        // SERVER_LIST: "name ; enabled ; description ; start script", like DbxStarterService.ReadServerList.
        private static List<ServerEntry> ReadServerList(string path, State s)
        {
            var list = new List<ServerEntry>();
            foreach (var raw in File.ReadAllLines(path))
            {
                string line = raw.Trim();
                if (line.Length == 0 || line.StartsWith('#')) continue;
                var parts = line.Split(';');
                if (parts.Length < 4) continue;
                string name = parts[0].Trim();
                string script = Expand(Regex.Replace(parts[3].Trim(), @"\$\{(\w+)\}", "%$1%"), s.Vars);
                string alias = Regex.Match(script, @"(?:-A|--serverAlias)\s+(\S+)").Groups[1].Value.Trim();
                var cfg = Regex.Match(script, @"(?:-C|--config|-n|--noGui)\s+(?:""([^""]+)""|(\S+))");
                string cfgFile = cfg.Success ? (cfg.Groups[1].Success ? cfg.Groups[1].Value : cfg.Groups[2].Value) : "";
                string cmd = script.TrimStart();
                string file = cmd.StartsWith('"') ? cmd.Trim('"').Split('"')[0] : cmd.Split(' ')[0];
                list.Add(new ServerEntry(alias.Length > 0 ? alias : name, parts[1].Trim() == "1", script, file, cfgFile));
            }
            return list;
        }

        // ── 1. The service runs ─────────────────────────────────────────────────

        private static void CheckServiceRunning(State s, HealthResult r)
        {
            var st = InstallActions.QueryServiceStatus();
            if (st == null)
            {
                r.Fail("Could not query DbxStarterService (not registered, or no access).", "Run the installer as Administrator.");
                return;
            }
            var v = st.Value;
            if (v.dwCurrentState == 4)
            {
                s.ServiceRunning = true;
                string since = "";
                try { since = $", since {Process.GetProcessById(v.dwProcessId).StartTime:yyyy-MM-dd HH:mm:ss}"; } catch { }
                r.Ok($"Running (PID {v.dwProcessId}{since}).");
                if (s.WebPort >= 0)
                {
                    if (InstallActions.IsPortAnswering(s.WebPort)) r.Ok($"Its web UI answers on port {s.WebPort}.");
                    else
                    {
                        string? owner = InstallActions.FindPortOwner(s.WebPort);
                        r.Warn($"Nothing answers on its web port {s.WebPort}{(owner != null ? $" (port held by {owner})" : "")}.",
                               $"See {Path.Combine(s.C.DbxLogDir, "DbxStarterService.log")} — e.g. the port is used by another program.");
                    }
                }
                return;
            }
            if (!s.ServiceExpected)
            {
                r.Skip($"Not started ('Start DbxStarterService now' was unchecked) — state {InstallActions.ServiceStateName(v.dwCurrentState)}.");
                return;
            }
            DateTime since2 = s.Mode == HealthCheckMode.Diagnose ? DateTime.Now.AddHours(-24) : DateTime.Now.AddMinutes(-15);
            InstallActions.DiagnoseServiceStartFailure(s.C, since2, 0, line => r.Info(line));
            if (s.LogonUntested)
                r.Info($"The password of '{s.Account}' could not be tested here (Windows keeps the service's copy unreadable). " +
                       "If it was changed (in AD, or with 'net user'): run Upgrade / Repair and enter the current one.");
            r.Fail($"DbxStarterService is {InstallActions.ServiceStateName(v.dwCurrentState)}.",
                   "Fix the cause in the diagnosis above, then start it: sc start DbxStarterService (or services.msc).");
        }

        // ── 2. Java for the service account ─────────────────────────────────────

        // Like bin\dbxtune.bat: DBXTUNE.env.bat is called first, then PATH = DBXTUNE_JAVA_HOME\bin;
        // JAVA_HOME\bin;…;%PATH% — with the ACCOUNT's environment (system + its user variables), not ours.
        private static void CheckJava(State s, HealthResult r)
        {
            BuildVars(s);
            string userHome = s.C.DbxUserHome.Length > 0 ? s.C.DbxUserHome
                            : Path.Combine(s.ProfileDir ?? InstallActions.AccountHome(s.Account), ".dbxtune");
            string envBat = Path.Combine(userHome, "DBXTUNE.env.bat");
            var batVars = ReadEnvBatSets(envBat);

            string? Lookup(string name) =>
                batVars.TryGetValue(name, out var b) ? Expand(b, s.Vars) :
                s.Vars.TryGetValue(name, out var v) ? v : null;

            var candidates = new List<(string Dir, string From)>();
            foreach (var name in new[] { "DBXTUNE_JAVA_HOME", "JAVA_HOME" })
            {
                string? home = Lookup(name);
                if (string.IsNullOrWhiteSpace(home)) continue;
                string from = batVars.ContainsKey(name) ? $"{name} in {envBat}" : $"{name} = {home}";
                string bin = Path.Combine(home.Trim('"'), "bin");
                if (File.Exists(Path.Combine(bin, "java.exe"))) candidates.Add((bin, from));
                else r.Warn($"{from}: {Path.Combine(bin, "java.exe")} does not exist.", $"Point {name} at a Java 17+ folder (the one that has bin\\java.exe).");
            }
            string path = s.Vars.TryGetValue("PATH", out var p) ? p : "";
            foreach (var dir in path.Split(';', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
                if (File.Exists(Path.Combine(dir.Trim('"'), "java.exe"))) { candidates.Add((dir.Trim('"'), "PATH (system + the account's)")); break; }

            if (candidates.Count > 0)
            {
                var (dir, from) = candidates[0];
                string java = Path.Combine(dir, "java.exe");
                var (_, output) = InstallActions.Run(java, "-version");
                var m = Regex.Match(output ?? "", @"version ""(?:1\.)?(\d+)");
                if (!m.Success) r.Warn($"{java} (from {from}): could not read its version.", "Run it by hand: \"" + java + "\" -version");
                else if (int.Parse(m.Groups[1].Value) < 17)
                    r.Fail($"Java {m.Groups[1].Value} ({java}, from {from}) — DbxTune needs Java 17 or later.",
                           $"Install Java 17+ and point JAVA_HOME at it (in {envBat}: set JAVA_HOME=<folder>), then restart DbxStarterService.");
                else r.Ok($"Java {m.Groups[1].Value}: {java}  (from {from})");
                return;
            }

            // Not found for the account — is it there for the installing admin (= on your user PATH only)?
            var (whereOk, whereOut) = InstallActions.Run("where", "java");
            string? mine = whereOk ? whereOut.Split('\n').Select(l => l.Trim()).FirstOrDefault(l => l.EndsWith("java.exe", StringComparison.OrdinalIgnoreCase)) : null;
            string? mineHome = mine != null ? Path.GetDirectoryName(Path.GetDirectoryName(mine)) : null;
            r.Fail("No java.exe for the service account — looked at DBXTUNE_JAVA_HOME, JAVA_HOME and the PATH (system + the account's)." +
                   (mine != null ? $" For you (the installing user) it is {mine} — on YOUR environment only." : ""),
                   mineHome != null
                       ? $"Add to {envBat}:  set JAVA_HOME={mineHome}   (or for all accounts: setx /M JAVA_HOME \"{mineHome}\"), then restart DbxStarterService."
                       : "Install Java 17+ for all users (e.g. Microsoft Build of OpenJDK, https://learn.microsoft.com/java/openjdk/download) and " +
                         $"set JAVA_HOME in {envBat}, then restart DbxStarterService.");
        }

        // "set NAME=value" / set "NAME=value" lines of a .bat file (also after "if not defined X"), last one wins.
        private static Dictionary<string, string> ReadEnvBatSets(string bat)
        {
            var d = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            if (!File.Exists(bat)) return d;
            var re = new Regex(@"^\s*@?(?:if\s+.*?\s+)?set\s+""?(\w+)=([^""\r\n]*)""?\s*$", RegexOptions.IgnoreCase);
            foreach (var line in File.ReadAllLines(bat))
            {
                string t = line.TrimStart();
                if (t.StartsWith("rem", StringComparison.OrdinalIgnoreCase) || t.StartsWith("::") || t.StartsWith("@rem", StringComparison.OrdinalIgnoreCase)) continue;
                var m = re.Match(line);
                if (m.Success && m.Groups[2].Value.Trim().Length > 0) d[m.Groups[1].Value] = m.Groups[2].Value.Trim();
            }
            return d;
        }

        // ── 3. The account's DBXTUNE_* variables ────────────────────────────────

        private static void CheckEnvVars(State s, HealthResult r)
        {
            BuildVars(s);
            var c = s.C;
            if (!s.UserEnv.Keys.Any(k => k.StartsWith("DBXTUNE_", StringComparison.OrdinalIgnoreCase)))
            {
                r.Fail($"The account has no DBXTUNE_* variables (or its profile could not be read) — DbxTune uses its defaults, not your folders.",
                       "Run this installer: Upgrade / Repair (step 'Set DbxTune directories').");
                return;
            }
            bool compare = s.Mode != HealthCheckMode.Diagnose;   // in Diagnose the config comes FROM these variables
            var vars = new (string Name, string Expected, bool Required)[]
            {
                ("DBXTUNE_HOME",                Path.Combine(c.InstallDir, "0"), true),
                ("DBXTUNE_USER_HOME",           c.DbxUserHome,   true),
                ("DBXTUNE_CENTRAL_SAVE_DIR",    c.DbxSaveDir,    false),
                ("DBXTUNE_CENTRAL_REPORTS_DIR", c.DbxReportsDir, false),
                ("DBXTUNE_CENTRAL_LOG_DIR",     c.DbxLogDir,     false),
                ("DBXTUNE_CENTRAL_CONF_DIR",    c.DbxConfDir,    false),
                ("DBXTUNE_CENTRAL_INFO_DIR",    c.DbxInfoDir,    false),
            };
            foreach (var (name, expected, required) in vars)
            {
                if (!s.UserEnv.TryGetValue(name, out var raw) || raw.Trim().Length == 0)
                {
                    if (required || (compare && expected.Length > 0))
                        r.Fail($"{name} is not set for the account.", "Run this installer: Upgrade / Repair (step 'Set DbxTune directories').");
                    else
                        r.Info($"{name} is not set — DbxTune's default is used.");
                    continue;
                }
                string value = Expand(raw, s.Vars);
                if (compare && expected.Length > 0 &&
                    !value.TrimEnd('\\').Equals(expected.TrimEnd('\\'), StringComparison.OrdinalIgnoreCase))
                    r.Fail($"{name} = {value}, but the installer set up {expected}.", "Run this installer: Upgrade / Repair (step 'Set DbxTune directories').");
                else if (!Directory.Exists(value))
                    r.Fail($"{name} = {value} — the folder does not exist.", "Run this installer: Upgrade / Repair (step 'Verify DbxTune directories').");
                else
                    r.Ok($"{name} = {value}");
            }
        }

        // ── 4. A test run AS the service account ────────────────────────────────

        // Through a service logon (like DbxStarterService, so also when 'Deny log on locally' applies), with the
        // account's profile and environment: write + delete a file in its folders, read SERVER_LIST, run java
        // -version the way bin\dbxtune.bat finds java. The script and its output live in a temporary folder
        // under ProgramData that only the account (and admins) may use; it is deleted afterwards.
        private static void CheckAsAccount(State s, HealthResult r)
        {
            var c = s.C;
            if (s.Gmsa) { r.Skip("gMSA — no password to log on with (the service itself shows whether it can run)."); return; }
            if (!s.ServiceLogonOk || s.Password == null) { r.Skip(s.LogonUntested
                ? "Needs the account's password — runs when the health check is started from Install or Upgrade / Repair."
                : "No working password for the service logon (see check A)."); return; }

            var dirs = new (string Name, string Path)[]
            {
                ("DBXTUNE_USER_HOME", c.DbxUserHome), ("DBXTUNE_CENTRAL_LOG_DIR", c.DbxLogDir), ("DBXTUNE_CENTRAL_SAVE_DIR", c.DbxSaveDir),
                ("DBXTUNE_CENTRAL_CONF_DIR", c.DbxConfDir), ("DBXTUNE_CENTRAL_INFO_DIR", c.DbxInfoDir),
            }.Where(d => d.Path.Length > 0 && Directory.Exists(d.Path)).ToArray();
            string serverList = InstallActions.GetServerListPath(c);

            var script = new StringBuilder();
            script.AppendLine("@echo off");
            script.AppendLine("echo USER=%USERDOMAIN%\\%USERNAME%");
            script.AppendLine("echo USERPROFILE=%USERPROFILE%");
            script.AppendLine("set DBXTUNE_ 2>nul");
            for (int i = 0; i < dirs.Length; i++)
            {
                string f = Path.Combine(dirs[i].Path, "dbxinstaller_check.tmp");
                script.AppendLine($"echo x> \"{f}\" 2>nul");
                script.AppendLine($"if exist \"{f}\" (echo WRITE_OK {i}) else (echo WRITE_FAIL {i})");
                script.AppendLine($"del \"{f}\" 2>nul");
            }
            if (File.Exists(serverList))
                script.AppendLine($"type \"{serverList}\" >nul 2>&1 && echo READ_OK || echo READ_FAIL");
            // Like bin\dbxtune.bat: DBXTUNE.env.bat first, then DBXTUNE_JAVA_HOME\bin;JAVA_HOME\bin;%PATH%
            script.AppendLine("IF NOT DEFINED DBXTUNE_USER_ENV_FILE set \"DBXTUNE_USER_ENV_FILE=%USERPROFILE%\\.dbxtune\\DBXTUNE.env.bat\"");
            script.AppendLine("if exist \"%DBXTUNE_USER_ENV_FILE%\" call \"%DBXTUNE_USER_ENV_FILE%\" >nul 2>&1");
            script.AppendLine("set \"PATH=%DBXTUNE_JAVA_HOME%\\bin;%JAVA_HOME%\\bin;%PATH%\"");
            script.AppendLine("echo JAVA_BEGIN");
            script.AppendLine("java -version 2>&1");
            script.AppendLine("echo JAVA_EXIT=%ERRORLEVEL%");

            string tmp = "";
            try
            {
                tmp = InstallActions.CreateTempDirFor(s.Account);
                string bat = Path.Combine(tmp, "check.cmd"), outFile = Path.Combine(tmp, "out.txt");
                File.WriteAllText(bat, script.ToString(), Encoding.ASCII);

                var (err, step, exit) = InstallActions.RunAsServiceLogon(s.Account, s.Password,
                    $"cmd.exe /d /c \"\"{bat}\" > \"{outFile}\" 2>&1\"", tmp, 60_000);
                if (err == -1) { r.Warn("The test run as the account did not finish within 60 s (killed)."); return; }
                if (err != 0)
                {
                    string msg = new System.ComponentModel.Win32Exception(err).Message;
                    if (step == "logon") r.Fail($"Service logon as '{s.Account}' failed: {InstallActions.DescribeLogonError(err)}");
                    else if (err == 1058) r.Skip("Can't run a test as the account: the 'Secondary Logon' service (seclogon) is disabled. " +
                                                 "(Not needed by DbxTune; to run this check: sc config seclogon start= demand)");
                    else if (err == 1314) r.Skip("Can't run a test as the account: needs an elevated Administrator (SeImpersonatePrivilege).");
                    else r.Warn($"Can't run a test as the account: {msg} (Win32 error {err}, {step}).");
                    return;
                }
                if (exit == unchecked((int)0xC0000142))
                {
                    r.Warn("Windows refused the test process a desktop (0xC0000142) — the check could not run as the account.");
                    return;
                }
                if (!File.Exists(outFile))
                {
                    r.Fail($"The test ran as '{s.Account}' but could not write its output in {tmp} (exit code {exit}).");
                    return;
                }

                var lines = File.ReadAllText(outFile, Encoding.Latin1).Replace("\r\n", "\n").Split('\n').Select(l => l.TrimEnd()).ToList();
                r.Ok($"Ran a test as '{s.Account}' through a service logon (the way the service runs).");
                foreach (var l in lines.Where(l => l.StartsWith("USER") || l.StartsWith("DBXTUNE_", StringComparison.OrdinalIgnoreCase)))
                    r.Info("As the account: " + l);

                for (int i = 0; i < dirs.Length; i++)
                {
                    if (lines.Contains($"WRITE_OK {i}")) r.Ok($"The account can write to {dirs[i].Path}");
                    else r.Fail($"The account can NOT write to {dirs[i].Path} ({dirs[i].Name}) — DbxTune can't write its logs / recordings / config there.",
                                $"icacls \"{dirs[i].Path}\" /grant \"{s.Account}\":(OI)(CI)M   (or: Upgrade / Repair)");
                }
                if (lines.Contains("READ_OK")) r.Ok($"The account can read {serverList}");
                else if (lines.Contains("READ_FAIL")) r.Fail($"The account can NOT read {serverList} — the service can't start the collectors.",
                                                            $"icacls \"{serverList}\" /grant \"{s.Account}\":R");

                int jb = lines.IndexOf("JAVA_BEGIN");
                var javaOut = jb >= 0 ? lines.Skip(jb + 1).TakeWhile(l => !l.StartsWith("JAVA_EXIT=")).Where(l => l.Length > 0).ToList() : new List<string>();
                string javaExit = lines.FirstOrDefault(l => l.StartsWith("JAVA_EXIT=")) ?? "JAVA_EXIT=?";
                var m = Regex.Match(string.Join("\n", javaOut), @"version ""(?:1\.)?(\d+)");
                if (javaExit == "JAVA_EXIT=0" && m.Success && int.Parse(m.Groups[1].Value) >= 17)
                    r.Ok($"As the account, java -version: Java {m.Groups[1].Value}  ({javaOut.FirstOrDefault()})");
                else if (javaExit == "JAVA_EXIT=-1073741502")   // 0xC0000142: java was found but Windows refused it a desktop
                    r.Warn("As the account, java could not start in this test: Windows refused it a desktop (0xC0000142) — " +
                           "a limit of the test, not of the service (check 2 and 5 show whether Java runs for the service).");
                else
                {
                    r.Fail($"As the account, java -version fails or is too old ({javaExit}): {string.Join(" | ", javaOut.Take(4))}",
                           "See check 2: set JAVA_HOME to a Java 17+ folder in the account's DBXTUNE.env.bat, then restart DbxStarterService.");
                }
            }
            finally
            {
                if (tmp.Length > 0) try { Directory.Delete(tmp, recursive: true); } catch { /* best effort */ }
            }
        }

        // ── 5. Processes started by the service ─────────────────────────────────

        private static async Task CheckProcessesAsync(State s, HealthResult r, Action<string> progress, CancellationToken skipWait)
        {
            if (!s.ServiceRunning) { r.Skip("DbxStarterService is not running (check 1)."); return; }
            if (s.WebPort < 0)
            {
                r.Skip("The DbxStarter web UI is disabled (WebPort -1), so the service can't be asked what runs — see DbxStarterClient.");
                return;
            }

            bool wait = s.Mode != HealthCheckMode.Diagnose;
            var sw = Stopwatch.StartNew();
            List<ProcStatus>? procs = null;
            while (true)
            {
                procs = await GetProcessesAsync(s.WebPort);
                var waitingFor = procs?.Where(p => Expected(p) && !p.Running).Select(p => p.Name).ToList();
                bool done = procs != null && waitingFor!.Count == 0;
                if (done || !wait || skipWait.IsCancellationRequested || sw.Elapsed.TotalSeconds >= 90) break;
                progress(procs == null
                    ? $"Waiting for the DbxStarter web UI on port {s.WebPort}… ({sw.Elapsed.TotalSeconds:0} s)"
                    : $"Waiting for {string.Join(", ", waitingFor!)} to start… ({sw.Elapsed.TotalSeconds:0} s of max 90 — Skip waiting to check now)");
                await Delay(3000, skipWait);
            }
            if (procs == null)
            {
                r.Fail($"The DbxStarter web UI on port {s.WebPort} does not answer /api/status.",
                       $"See {Path.Combine(s.C.DbxLogDir, "DbxStarterService.log")}.");
                return;
            }

            // Stay up: started processes that die again are restarted by the service — same PID after 20 s?
            if (wait && !skipWait.IsCancellationRequested && procs.Any(p => Expected(p) && p.Running))
            {
                for (int i = 20; i > 0 && !skipWait.IsCancellationRequested; i--)
                {
                    progress($"Checking that the processes stay up… {i} s");
                    await Delay(1000, skipWait);
                }
                var again = await GetProcessesAsync(s.WebPort);
                if (again != null)
                {
                    foreach (var p in procs.Where(p => Expected(p) && p.Running))
                    {
                        var q = again.FirstOrDefault(x => x.Name == p.Name);
                        if (q != null && (!q.Running || q.ProcessId != p.ProcessId))
                            r.Warn($"'{p.Name}' stopped again (PID {p.ProcessId} → {(q.Running ? q.ProcessId : "not running")}).");
                    }
                    procs = again;
                }
            }
            s.Processes = procs;

            foreach (var p in procs.Where(Expected))
            {
                if (p.Running) { r.Ok($"'{p.Name}' runs (PID {p.ProcessId}{(p.StartTime.Length > 0 ? $", started {p.StartTime}" : "")})."); continue; }
                string console = p.ConsoleFile.Length > 0 ? p.ConsoleFile : Path.Combine(s.C.DbxLogDir, p.Name + ".console");
                var tail = ReadTail(console, 30);
                var known = MatchKnownErrors(tail);
                r.Fail($"'{p.Name}' is NOT running{(p.Info.Length > 0 ? $" ({p.Info})" : "")}." +
                       (known.Count > 0 ? $" {known[0].Cause}: \"{known[0].Line.Trim()}\"" : ""),
                       known.Count > 0 ? known[0].Way
                       : $"See {console}; then restart '{p.Name}' in the DbxStarter Web UI / DbxStarterClient.");
                AddTail(r, console, tail);
            }
            if (!procs.Any(Expected)) r.Info("No process to start (no enabled entries in SERVER_LIST, and no DbxCentral).");
        }

        private static bool Expected(ProcStatus p) =>
            !p.Info.Contains("DISABLED", StringComparison.OrdinalIgnoreCase) && !p.Info.Contains("NOT in SERVER_LIST", StringComparison.OrdinalIgnoreCase);

        // GET http://127.0.0.1:<port>/api/status → RunningProcesses (no login needed). null = no answer.
        private static async Task<List<ProcStatus>?> GetProcessesAsync(int port)
        {
            try
            {
                string json = await Http.GetStringAsync($"http://127.0.0.1:{port}/api/status");
                using var doc = JsonDocument.Parse(json);
                var list = new List<ProcStatus>();
                if (Prop(doc.RootElement, "RunningProcesses") is JsonElement arr && arr.ValueKind == JsonValueKind.Array)
                    foreach (var e in arr.EnumerateArray())
                    {
                        string name = Str(e, "ServerName"), alias = Str(e, "ServerAliasName");
                        list.Add(new ProcStatus(alias.Length > 0 ? alias : name, alias,
                            Prop(e, "Running") is JsonElement run && run.ValueKind == JsonValueKind.True,
                            Str(e, "ProcessId"), Str(e, "StartTime"), Str(e, "ConsoleFile"), Str(e, "LogFile"),
                            Str(e, "CommandLine"), Str(e, "Info")));
                    }
                return list;
            }
            catch { return null; }
        }

        // ASP.NET writes camelCase, Jackson as declared — compare names without case.
        private static JsonElement? Prop(JsonElement e, string name)
        {
            if (e.ValueKind != JsonValueKind.Object) return null;
            foreach (var p in e.EnumerateObject())
                if (p.Name.Equals(name, StringComparison.OrdinalIgnoreCase)) return p.Value;
            return null;
        }

        private static string Str(JsonElement e, string name) =>
            Prop(e, name) is JsonElement v ? (v.ValueKind == JsonValueKind.String ? v.GetString() ?? "" : v.ValueKind is JsonValueKind.Null or JsonValueKind.Undefined ? "" : v.ToString()) : "";

        // ── 6. Central answers ──────────────────────────────────────────────────

        private static async Task CheckCentralAsync(State s, HealthResult r, Action<string> progress, CancellationToken skipWait)
        {
            if (!s.ManageCentral) { r.Skip("DbxCentral is not managed on this host (ManageDbxCentral = false) — it runs on another host."); return; }
            if (!s.ServiceRunning) { r.Skip("DbxStarterService is not running (check 1), so DbxCentral isn't started."); return; }

            string url = $"http://localhost:{s.CentralPort}/";
            bool wait = s.Mode != HealthCheckMode.Diagnose;
            var sw = Stopwatch.StartNew();
            int? code = null;
            string error = "";
            while (true)
            {
                try
                {
                    using var resp = await Http.GetAsync(url);
                    code = (int)resp.StatusCode;
                    if (code < 500) break;
                }
                catch (Exception ex) { error = ex.GetBaseException().Message; }
                if (!wait || skipWait.IsCancellationRequested || sw.Elapsed.TotalSeconds >= 120) break;
                progress($"Waiting for DbxCentral on {url}… ({sw.Elapsed.TotalSeconds:0} s of max 120 — it opens its database first)");
                await Delay(3000, skipWait);
            }
            if (code is < 500)
            {
                r.Ok($"DbxCentral answers on {url}  (HTTP {code}).");
                return;
            }

            string? owner = InstallActions.FindPortOwner(s.CentralPort);
            bool otherOwner = owner != null && !owner.Contains("java", StringComparison.OrdinalIgnoreCase);
            string console = Path.Combine(s.C.DbxLogDir, "DBX_CENTRAL.console");
            string log = Path.Combine(s.C.DbxLogDir, "DBX_CENTRAL.log");
            var tail = ReadTail(console, 40).Concat(ReadTail(log, 40)).ToList();
            var known = MatchKnownErrors(tail);
            r.Fail($"DbxCentral does not answer on {url}" + (code != null ? $" (HTTP {code})" : error.Length > 0 ? $" ({error})" : "") + "." +
                   (otherOwner ? $" Port {s.CentralPort} is used by {owner} — not DbxCentral." : "") +
                   (known.Count > 0 ? $" {known[0].Cause}: \"{known[0].Line.Trim()}\"" : ""),
                   otherOwner
                       ? $"Stop {owner} (IIS / http.sys on port 80 is common), or change DbxTuneCentral.web.http.port.windows in {Path.Combine(s.C.DbxConfDir, "DBX_CENTRAL.conf")}; then restart DBX_CENTRAL in the DbxStarter Web UI."
                       : known.Count > 0 ? known[0].Way
                       : $"See {console} and {log}; then restart DBX_CENTRAL in the DbxStarter Web UI.");
            AddTail(r, console, ReadTail(console, 40));
            AddTail(r, log, ReadTail(log, 40));
        }

        // ── 7. First data from each collector ───────────────────────────────────

        private static async Task CheckFirstDataAsync(State s, HealthResult r, Action<string> progress, CancellationToken skipWait)
        {
            if (!s.ManageCentral) { r.Skip("DbxCentral runs on another host — check the collectors there (http://<central>/api/healthcheck)."); return; }
            if (!s.ServiceRunning) { r.Skip("DbxStarterService is not running (check 1)."); return; }
            var collectors = s.Entries.Where(e => e.Enabled).ToList();
            if (collectors.Count == 0) { r.Skip("No enabled collector in SERVER_LIST."); return; }

            string url = $"http://localhost:{s.CentralPort}/api/healthcheck?srvInfo=false";
            bool wait = s.Mode != HealthCheckMode.Diagnose;
            var sw = Stopwatch.StartNew();
            Dictionary<string, (bool Healthy, string Message)>? sessions = null;
            while (true)
            {
                sessions = await GetHealthAsync(url);
                var missing = collectors.Where(e => sessions == null || !sessions.ContainsKey(e.Name)).Select(e => e.Name).ToList();
                if (missing.Count == 0 || !wait || skipWait.IsCancellationRequested || sw.Elapsed.TotalSeconds >= 180) break;
                progress($"Waiting for the first data from {string.Join(", ", missing)}… ({sw.Elapsed.TotalSeconds:0} s of max 180 — Skip waiting to check now)");
                await Delay(5000, skipWait);
            }
            if (sessions == null)
            {
                r.Fail($"DbxCentral's {url} does not answer.", "See check 6.");
                return;
            }

            foreach (var e in collectors)
            {
                if (sessions.TryGetValue(e.Name, out var h))
                {
                    if (h.Healthy) r.Ok($"'{e.Name}': data is arriving.");
                    else r.Fail($"'{e.Name}': {h.Message}", $"See the collector's log: {CollectorLog(s, e.Name)}");
                    continue;
                }
                string logFile = CollectorLog(s, e.Name);
                var tail = ReadTail(logFile, 40);
                var known = MatchKnownErrors(tail);
                if (known.Count > 0)
                    r.Fail($"'{e.Name}': no data received. {known[0].Cause}: \"{known[0].Line.Trim()}\"", known[0].Way);
                else
                    r.Warn($"'{e.Name}': no data received {(wait ? $"after {sw.Elapsed.TotalSeconds:0} s" : "yet")}. " +
                           $"(DbxCentral has data from: {(sessions.Count > 0 ? string.Join(", ", sessions.Keys) : "nothing")} — the name may differ.)",
                           $"See the collector's log {logFile}.");
                AddTail(r, logFile, tail);
            }
        }

        private static string CollectorLog(State s, string name)
        {
            var p = s.Processes?.FirstOrDefault(x => x.Name.Equals(name, StringComparison.OrdinalIgnoreCase));
            return p != null && p.LogFile.Length > 0 ? p.LogFile : Path.Combine(s.C.DbxLogDir, name + ".log");
        }

        private static async Task<Dictionary<string, (bool, string)>?> GetHealthAsync(string url)
        {
            try
            {
                string json = await Http.GetStringAsync(url);
                using var doc = JsonDocument.Parse(json);
                var d = new Dictionary<string, (bool, string)>(StringComparer.OrdinalIgnoreCase);
                if (doc.RootElement.ValueKind == JsonValueKind.Array)
                    foreach (var e in doc.RootElement.EnumerateArray())
                        d[Str(e, "serverName")] = (Prop(e, "healthy") is JsonElement h && h.ValueKind == JsonValueKind.True, Str(e, "message"));
                return d;
            }
            catch { return null; }
        }

        // ── 8. Disk, memory, anti-virus, mail ───────────────────────────────────

        private static void CheckSanity(State s, HealthResult r)
        {
            var c = s.C;

            // Disk: where the recordings go
            string saveDir = c.DbxSaveDir.Length > 0 ? c.DbxSaveDir : c.DbxUserHome;
            try
            {
                var drive = new DriveInfo(Path.GetPathRoot(Path.GetFullPath(saveDir))!);
                double gb = drive.AvailableFreeSpace / 1024.0 / 1024 / 1024;
                string text = $"Free space on {drive.Name} ({saveDir}): {gb:0.0} GB";
                if (gb < 2) r.Fail(text + " — recordings stop when the disk is full.", "Free disk space, or move DBXTUNE_CENTRAL_SAVE_DIR to a larger disk.");
                else if (gb < 10) r.Warn(text + " — low.", "Free disk space, or move DBXTUNE_CENTRAL_SAVE_DIR to a larger disk.");
                else r.Ok(text + ".");
            }
            catch (Exception ex) { r.Info($"Free disk space not checked: {ex.Message}"); }

            // Memory: the -Xmx of what runs (or will run) vs physical memory
            long ram = GC.GetGCMemoryInfo().TotalAvailableMemoryBytes;
            long defaultXmx = ParseXmx(ReadJvmMemoryParams(s)) ?? 4096L * 1024 * 1024;
            var procs = s.Processes?.Where(Expected).ToList();
            long total = procs != null
                ? procs.Sum(p => ParseXmx(p.CommandLine) ?? defaultXmx)
                : (s.Entries.Count(e => e.Enabled) + (s.ManageCentral ? 1 : 0)) * defaultXmx;
            int count = procs?.Count ?? s.Entries.Count(e => e.Enabled) + (s.ManageCentral ? 1 : 0);
            if (ram > 0 && count > 0)
            {
                string text = $"Java max heap (-Xmx) of {count} process(es): {total / 1024 / 1024} MB, physical memory {ram / 1024 / 1024} MB";
                if (total > ram * 0.8)
                    r.Warn(text + " — more than 80 %: Java may not get the memory, or Windows starts paging.",
                           $"Lower DBXTUNE_JVM_MEMORY_PARAMS (e.g. -Xmx2048m) in {Path.Combine(c.DbxUserHome, ".dbxtune_jvm_settings.properties")}, or add memory.");
                else r.Ok(text + ".");
            }

            // Defender: is the recordings folder excluded? (H2 database files — scanning slows every write)
            var (ok, excl) = InstallActions.Run("powershell", "-NoProfile -NonInteractive -Command \"(Get-MpPreference).ExclusionPath -join ';'\"");
            if (!ok || excl.Contains("N/A") || excl.Contains("Exception", StringComparison.OrdinalIgnoreCase) || excl.Contains("not recognized", StringComparison.OrdinalIgnoreCase))
                r.Info("Microsoft Defender exclusions not checked (Defender not present, or not readable).");
            else
            {
                var paths = excl.Trim().Split(';', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
                string full = Path.GetFullPath(saveDir).TrimEnd('\\') + "\\";
                if (paths.Any(p => full.StartsWith(p.TrimEnd('\\') + "\\", StringComparison.OrdinalIgnoreCase)))
                    r.Ok($"Microsoft Defender excludes {saveDir}.");
                else
                    r.Warn($"Microsoft Defender scans {saveDir} — every write of the H2 recording databases is scanned, which slows them down.",
                           $"Add-MpPreference -ExclusionPath \"{saveDir}\"   (PowerShell as Administrator; or your anti-virus' own exclusion list)");
            }

            // Mail: the SMTP server of DBX_CENTRAL.conf and the collector configs — reachable? (nothing is sent)
            var confs = new List<string> { Path.Combine(c.DbxConfDir, "DBX_CENTRAL.conf") };
            confs.AddRange(s.Entries.Where(e => e.Enabled && e.ConfigFile.Length > 0).Select(e => e.ConfigFile));
            var hosts = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (var conf in confs.Distinct(StringComparer.OrdinalIgnoreCase).Where(File.Exists))
            {
                string? host = InstallActions.ReadMailProp(conf, "smtp.hostname");
                if (string.IsNullOrWhiteSpace(host)) continue;
                if (host.Contains("fixme", StringComparison.OrdinalIgnoreCase))   // the templates' example value
                {
                    r.Info($"Mail server not configured in {Path.GetFileName(conf)} (still the example value {host.Trim()}).");
                    continue;
                }
                string port = InstallActions.ReadMailProp(conf, "smtp.port") ?? "";
                hosts.TryAdd($"{host.Trim()}:{(int.TryParse(port, out int pn) ? pn : 25)}", conf);
            }
            if (hosts.Count == 0) r.Info("No mail server configured (alarms / reports by mail are off).");
            foreach (var (hostPort, conf) in hosts)
            {
                var parts = hostPort.Split(':');
                bool reach;
                try
                {
                    using var tcp = new TcpClient();
                    reach = tcp.ConnectAsync(parts[0], int.Parse(parts[1])).Wait(5000) && tcp.Connected;
                }
                catch { reach = false; }
                if (reach) r.Ok($"Mail server {hostPort} answers ({Path.GetFileName(conf)}).");
                else r.Warn($"Mail server {hostPort} can't be reached ({conf}) — alarm and report mails won't be sent.",
                            "Check the host name and port in that file, and the firewall between this server and the mail server.");
            }
        }

        private static string ReadJvmMemoryParams(State s)
        {
            string f = Path.Combine(s.C.DbxUserHome, ".dbxtune_jvm_settings.properties");
            if (!File.Exists(f)) return "";
            var line = File.ReadAllLines(f).FirstOrDefault(l => l.TrimStart().StartsWith("DBXTUNE_JVM_MEMORY_PARAMS", StringComparison.OrdinalIgnoreCase));
            return line ?? "";
        }

        private static long? ParseXmx(string text)
        {
            var m = Regex.Match(text ?? "", @"-Xmx(\d+)([kKmMgG]?)");
            if (!m.Success) return null;
            long n = long.Parse(m.Groups[1].Value);
            return m.Groups[2].Value.ToLowerInvariant() switch
            {
                "k" => n * 1024, "m" => n * 1024 * 1024, "g" => n * 1024 * 1024 * 1024, _ => n,
            };
        }

        // ── Known errors in console / log tails ─────────────────────────────────

        private static Regex R(string pattern) => new(pattern, RegexOptions.IgnoreCase | RegexOptions.Compiled);

        // (pattern, likely cause, way forward) — the first match, newest line first, is reported.
        private static readonly (Regex Re, string Cause, string Way)[] KnownErrors =
        {
            (R(@"'java' is not recognized|Must set the DBXTUNE_JAVA_HOME or JAVA_HOME"), "Java is not found for the service account",
                "See check 2: set JAVA_HOME in the account's DBXTUNE.env.bat, then restart it in the DbxStarter Web UI."),
            (R(@"Use a higher java version|UnsupportedClassVersionError"), "The Java version is too old",
                "Install Java 17+ and point JAVA_HOME at it (DBXTUNE.env.bat), then restart it."),
            (R(@"Could not reserve enough space|Invalid maximum heap size|Could not create the Java Virtual Machine"), "Java can't get the memory set with -Xmx",
                "Lower DBXTUNE_JVM_MEMORY_PARAMS (e.g. -Xmx2048m) in .dbxtune_jvm_settings.properties, or add memory; then restart it."),
            (R(@"OutOfMemoryError"), "Java ran out of memory",
                "Raise -Xmx (DBXTUNE_JVM_MEMORY_PARAMS in .dbxtune_jvm_settings.properties), then restart it."),
            (R(@"Address already in use|BindException|Failed to bind"), "The port is already used by another program",
                "Stop the other program, or change the port in the config file; then restart it."),
            (R(@"Database may be already in use|Locked by another process|\.lock\.db"), "The H2 database is locked — another DbxCentral / java process has it open",
                "Stop the other process (Task Manager: java.exe of the service account), then restart DBX_CENTRAL."),
            (R(@"Login failed for user|ErrorCode=18456|\b18456\b"), "SQL Server login failed (wrong user/password, or the login is disabled)",
                "Fix the password (bin\\dbxPassword.bat, or the collector's config file), then restart the collector in the DbxStarter Web UI."),
            (R(@"VIEW SERVER STATE permission was denied|VIEW SERVER PERFORMANCE STATE"), "The SQL Server login lacks VIEW SERVER STATE",
                "GRANT VIEW SERVER STATE TO <login>  (SQL Server 2022+: VIEW SERVER PERFORMANCE STATE), then restart the collector."),
            (R(@"PKIX path building failed|could not establish a secure connection|SSLHandshakeException|unable to find valid certification path"), "TLS: the DBMS certificate is not trusted",
                "Add trustServerCertificate=true (SQL Server) / the matching SSL option to the JDBC URL, or import the certificate; then restart the collector."),
            (R(@"ORA-01017"), "Oracle: invalid username/password", "Fix the password (bin\\dbxPassword.bat), then restart the collector."),
            (R(@"ORA-125(41|14|05)|ORA-12170"), "Oracle: no listener / unknown service name", "Check host, port and service name in the JDBC URL, and the listener."),
            (R(@"password authentication failed"), "Postgres: wrong password", "Fix the password (bin\\dbxPassword.bat), then restart the collector."),
            (R(@"no pg_hba\.conf entry"), "Postgres: pg_hba.conf does not allow this host/user",
                "Add a 'host' line for this server's IP to pg_hba.conf and reload Postgres (SELECT pg_reload_conf())."),
            (R(@"Access denied for user"), "MySQL: access denied (user/password/host)", "Fix the user/password/host grant, then restart the collector."),
            (R(@"JZ00L"), "Sybase: login failed", "Fix the user/password (bin\\dbxPassword.bat), then restart the collector."),
            (R(@"JZ006|JZ00M"), "Sybase: can't connect to the host/port", "Check host and port, that ASE runs, and the firewall."),
            (R(@"SQL30082N|ERRORCODE=-4214"), "Db2: user/password rejected", "Fix the user/password (bin\\dbxPassword.bat), then restart the collector."),
            (R(@"Connection refused|connect timed out|UnknownHostException|The TCP/IP connection to the host .* has failed|Communications link failure|No route to host"),
                "The DBMS host/port can't be reached", "Check the host name and port, that the DBMS runs, and the firewall between the hosts."),
            (R(@"Access is denied|AccessDeniedException|Permission denied"), "The service account may not access a file or folder",
                "Give the service account Modify on that folder (icacls \"<folder>\" /grant \"<account>\":(OI)(CI)M), then restart it."),
            (R(@"The system cannot find the path|NoSuchFileException|FileNotFoundException|cannot find the file"), "A file or folder is missing",
                "Check the path in the line shown, and the DBXTUNE_* variables (check 3)."),
        };

        private static List<(string Line, string Cause, string Way)> MatchKnownErrors(List<string> lines)
        {
            var found = new List<(string, string, string)>();
            foreach (var (re, cause, way) in KnownErrors)
            {
                var line = Enumerable.Reverse(lines).FirstOrDefault(l => re.IsMatch(l));
                if (line != null) found.Add((line.Length > 300 ? line[..300] + "…" : line, cause, way));
            }
            return found;
        }

        private static List<string> ReadTail(string path, int lines)
        {
            try
            {
                if (!File.Exists(path)) return new();
                using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
                long start = Math.Max(0, fs.Length - 256 * 1024);
                fs.Seek(start, SeekOrigin.Begin);
                using var sr = new StreamReader(fs);
                return sr.ReadToEnd().Replace("\r\n", "\n").Split('\n').Where(l => l.Trim().Length > 0).TakeLast(lines).ToList();
            }
            catch { return new(); }
        }

        private static void AddTail(HealthResult r, string path, List<string> tail)
        {
            if (!File.Exists(path)) { r.Info($"{path} does not exist."); return; }
            r.Info($"{path}  (last written {File.GetLastWriteTime(path):yyyy-MM-dd HH:mm:ss}), last {tail.Count} lines:");
            foreach (var l in tail) r.Info("    " + l);
        }

        // ── Environment of the account ──────────────────────────────────────────

        // System variables + the account's user variables (PATH = system PATH;user PATH, like Windows builds it),
        // and its profile folder as USERPROFILE / HOME — to expand %X% the way the service's processes see it.
        private static void BuildVars(State s)
        {
            if (s.Vars.Count > 0) return;
            if (s.UserEnv.Count == 0) s.UserEnv = new(InstallActions.ReadUserEnvVars(s.Account, allVars: true), StringComparer.OrdinalIgnoreCase);
            string profile = s.ProfileDir ?? InstallActions.AccountHome(s.Account);
            var v = s.Vars;
            foreach (System.Collections.DictionaryEntry e in Environment.GetEnvironmentVariables(EnvironmentVariableTarget.Machine))
                v[(string)e.Key] = e.Value?.ToString() ?? "";
            v["USERPROFILE"] = profile;
            v["HOME"] = profile;
            v["HOMEDRIVE"] = Path.GetPathRoot(profile)?.TrimEnd('\\') ?? "C:";
            v["HOMEPATH"] = profile.Length > 2 ? profile[2..] : "\\";
            v["USERNAME"] = s.Account.Contains('\\') ? s.Account.Split('\\', 2)[1] : s.Account;
            v["APPDATA"] = Path.Combine(profile, "AppData", "Roaming");
            v["LOCALAPPDATA"] = Path.Combine(profile, "AppData", "Local");
            foreach (var (name, raw) in s.UserEnv)
            {
                if (name.Equals("PATH", StringComparison.OrdinalIgnoreCase))
                    v["PATH"] = (v.TryGetValue("PATH", out var sys) ? sys.TrimEnd(';') + ";" : "") + raw;
                else v[name] = raw;
            }
            foreach (var key in v.Keys.ToList()) v[key] = Expand(v[key], v);
        }

        private static string Expand(string text, Dictionary<string, string> vars)
        {
            for (int i = 0; i < 3 && text.Contains('%'); i++)
                text = Regex.Replace(text, @"%([^%;\\]+)%", m => vars.TryGetValue(m.Groups[1].Value, out var val) ? val : m.Value);
            return text;
        }

        private static async Task Delay(int ms, CancellationToken skip)
        {
            try { await Task.Delay(ms, skip); } catch (OperationCanceledException) { }
        }

        // ── Output ──────────────────────────────────────────────────────────────

        internal static string Tag(HealthStatus st) => st switch
        {
            HealthStatus.Ok      => "[ OK ]",
            HealthStatus.Warn    => "[WARN]",
            HealthStatus.Fail    => "[FAIL]",
            HealthStatus.Skipped => "[SKIP]",
            _                    => "[INFO]",
        };

        // The summary grid (SSMS-like): icon | Check | Result | Message.
        internal static string Glyph(HealthStatus st) => st switch
        {
            HealthStatus.Ok      => "✔",
            HealthStatus.Warn    => "⚠",
            HealthStatus.Fail    => "✖",
            HealthStatus.Skipped => "–",
            _                    => "ℹ",
        };

        internal static string ResultText(HealthStatus st) => st switch
        {
            HealthStatus.Ok      => "Success",
            HealthStatus.Warn    => "Warning",
            HealthStatus.Fail    => "Failed",
            HealthStatus.Skipped => "Skipped",
            _                    => "Info",
        };

        // The one line that says most: the first FAIL, else the first WARN (+ how many more), else
        // the skip reason, else how many things were OK.
        internal static string Message(HealthResult r)
        {
            foreach (var st in new[] { HealthStatus.Fail, HealthStatus.Warn })
            {
                var hits = r.Items.Where(i => i.Status == st).ToList();
                if (hits.Count > 0) return hits[0].Text + (hits.Count > 1 ? $"  (+{hits.Count - 1} more)" : "");
            }
            var skip = r.Items.FirstOrDefault(i => i.Status == HealthStatus.Skipped);
            if (skip != null && r.Status == HealthStatus.Skipped) return skip.Text;
            int ok = r.Items.Count(i => i.Status == HealthStatus.Ok);
            return ok == 1 ? r.Items.First(i => i.Status == HealthStatus.Ok).Text : $"All {ok} checks OK";
        }

        internal static string Brush(HealthStatus st) => st switch
        {
            HealthStatus.Ok      => "GreenBrush",
            HealthStatus.Warn    => "OrangeBrush",
            HealthStatus.Fail    => "RedBrush",
            HealthStatus.Skipped => "FgDimBrush",
            _                    => "FgDimBrush",
        };

        // The lines of one check: header, then each item ("FAIL  text", "Way forward: …").
        internal static List<(string Text, string Brush)> Format(HealthResult r)
        {
            var lines = new List<(string, string)> { ($"{Tag(r.Status)}  {r.Title}", Brush(r.Status)) };
            foreach (var i in r.Items)
            {
                string label = i.Status switch
                {
                    HealthStatus.Ok => "OK  ", HealthStatus.Warn => "WARN", HealthStatus.Fail => "FAIL",
                    HealthStatus.Skipped => "SKIP", _ => "    ",
                };
                string brush = i.Status == HealthStatus.Ok ? "FgBrush" : Brush(i.Status);
                var textLines = i.Text.Replace("\r\n", "\n").Split('\n');
                lines.Add(($"          {label}  {textLines[0]}", brush));
                foreach (var t in textLines.Skip(1)) lines.Add(($"                {t}", brush));
                if (!string.IsNullOrEmpty(i.WayForward))
                    lines.Add(($"                Way forward: {i.WayForward}", "YellowBrush"));
            }
            return lines;
        }

        internal static List<string> Recommendations(IEnumerable<HealthResult> results) =>
            results.SelectMany(r => r.Items.Where(i => i.Status is HealthStatus.Fail or HealthStatus.Warn).Select(i => (r, i)))
                   .OrderBy(x => x.i.Status == HealthStatus.Fail ? 0 : 1)
                   .Select(x => $"{(x.i.Status == HealthStatus.Fail ? "FAIL" : "WARN")}  {x.r.Title.Split(' ')[0]}  {FirstLine(x.i.Text)}" +
                                (x.i.WayForward != null ? $"\n      → {x.i.WayForward}" : ""))   // no way forward: the text says what to do
                   .Distinct()
                   .ToList();

        private static string FirstLine(string text)
        {
            string l = text.Replace("\r\n", "\n").Split('\n')[0];
            return l.Length > 220 ? l[..220] + "…" : l;
        }

        internal static string SummaryLine(List<HealthResult> results)
        {
            int fail = results.Count(r => r.Status == HealthStatus.Fail);
            int warn = results.Count(r => r.Status == HealthStatus.Warn);
            return fail + warn == 0 ? "Health check: all OK."
                 : $"Health check: {fail} FAIL, {warn} WARN.";
        }

        internal static int ExitCode(List<HealthResult> results) =>
            results.Any(r => r.Status == HealthStatus.Fail) ? 2 : results.Any(r => r.Status == HealthStatus.Warn) ? 1 : 0;

        // The whole report as text: header, every check, summary, recommendations.
        internal static string ReportText(InstallConfig c, HealthCheckMode mode, List<HealthResult> results)
        {
            var sb = new StringBuilder();
            sb.AppendLine($"DbxTune health check ({mode}) — {Environment.MachineName}, {DateTime.Now:yyyy-MM-dd HH:mm:ss}, DbxInstaller {DbxStarterCommon.Version.VersionString}");
            sb.AppendLine($"Service account: {c.ServiceAccount}   Install dir: {c.InstallDir}   DbxUserHome: {c.DbxUserHome}");
            sb.AppendLine();
            foreach (var r in results)
            {
                foreach (var (t, _) in Format(r)) sb.AppendLine(t);
                sb.AppendLine();
            }
            sb.AppendLine("Summary");
            foreach (var r in results) sb.AppendLine($"  {Tag(r.Status)}  {r.Title}");
            sb.AppendLine("  " + SummaryLine(results));
            var recs = Recommendations(results);
            if (recs.Count > 0)
            {
                sb.AppendLine();
                sb.AppendLine("Recommendations (most important first)");
                for (int i = 0; i < recs.Count; i++) sb.AppendLine($"  {i + 1,2}. {recs[i].Replace("\n", "\n      ")}");
            }
            return sb.ToString();
        }

        // ── Report zip ──────────────────────────────────────────────────────────

        // DbxTune_diagnose_<machine>_<ts>.zip in 'dir': the report, the latest installer logs, the service log,
        // the tails of the console/log files, the config files (secrets masked), sc qc / qfailure. Returns its path.
        internal static string SaveReportZip(string dir, InstallConfig c, string reportText)
        {
            Directory.CreateDirectory(dir);
            string zipPath = Path.Combine(dir, $"DbxTune_diagnose_{Environment.MachineName}_{DateTime.Now:yyyy-MM-dd_HHmmss}.zip");
            using var zip = ZipFile.Open(zipPath, ZipArchiveMode.Create);

            void AddText(string name, string text)
            {
                var e = zip.CreateEntry(name);
                using var w = new StreamWriter(e.Open(), new UTF8Encoding(false));
                w.Write(Mask(text));
            }
            void AddFile(string name, string path, long maxBytes = 2 * 1024 * 1024)
            {
                try
                {
                    if (!File.Exists(path)) return;
                    using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
                    fs.Seek(Math.Max(0, fs.Length - maxBytes), SeekOrigin.Begin);
                    using var sr = new StreamReader(fs);
                    AddText(name, sr.ReadToEnd());
                }
                catch (Exception ex) { AddText(name + ".error.txt", $"Could not read {path}: {ex.Message}"); }
            }

            AddText("health_check_report.txt", reportText);
            AddText("sc_qc_qfailure.txt", InstallActions.Run("sc", $"qc {SvcName}").output + "\n" + InstallActions.Run("sc", $"qfailure {SvcName}").output);

            foreach (var logDir in new[] { AppDomain.CurrentDomain.BaseDirectory, Path.GetTempPath() }.Distinct())
                try
                {
                    foreach (var f in new DirectoryInfo(logDir).GetFiles("DbxInstaller_*.log").OrderByDescending(f => f.LastWriteTime).Take(4))
                        AddFile("installer_logs/" + f.Name, f.FullName);
                }
                catch { }

            if (c.DbxLogDir.Length > 0 && Directory.Exists(c.DbxLogDir))
                foreach (var f in new DirectoryInfo(c.DbxLogDir).EnumerateFiles()
                             .Where(f => f.Extension is ".log" or ".console")
                             .OrderByDescending(f => f.LastWriteTime).Take(40))   // the newest, however old (a stopped install)
                    AddFile("log/" + f.Name, f.FullName);

            if (c.DbxConfDir.Length > 0 && Directory.Exists(c.DbxConfDir))
                foreach (var f in new DirectoryInfo(c.DbxConfDir).EnumerateFiles()
                             .Where(f => f.Name is "SERVER_LIST" or "DbxStarterService.json" || f.Extension == ".conf"))
                    AddFile("conf/" + f.Name, f.FullName);
            return zipPath;
        }

        // Secrets out: "key = value" where the key looks like a password/secret/token, and -P / --password args.
        internal static string Mask(string text)
        {
            text = Regex.Replace(text, @"^(\s*[^#=\r\n]*(?:password|passwd|pwd|secret|token|apikey|api\.key)[^=:\r\n]*[=:]\s*)(\S.*)$", "$1***",
                                 RegexOptions.IgnoreCase | RegexOptions.Multiline);
            text = Regex.Replace(text, @"(\s(?:-P|--passwd|--password)\s+)(""[^""]*""|\S+)", "$1***");
            return text;
        }
    }
}

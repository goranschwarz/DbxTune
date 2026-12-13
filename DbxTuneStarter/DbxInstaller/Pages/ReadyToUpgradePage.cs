using System.Collections.Generic;
using System.IO;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using DbxInstaller.Wizard;

namespace DbxInstaller.Pages
{
    // Recaps the detected existing install (read on the Welcome page) and populates the
    // Config fields that Upgrade mode skips asking for (Service Account / Install Location /
    // DBMS Selection pages aren't part of the Upgrade flow).
    internal sealed class ReadyToUpgradePage : WizardPage
    {
        public override string StepTitle => "Ready to Upgrade / Repair";

        private readonly TextBox _summary = new()
        {
            Style = (Style)Application.Current.Resources["SelectableText"],
            FontFamily = new System.Windows.Media.FontFamily("Consolas"),
        };
        private readonly PasswordBox _txtPassword = new() { Margin = new Thickness(0, 4, 0, 4) };
        private readonly Button _btnCheck = new() { Content = "Check" };
        private readonly TextBlock _lblPasswordStatus = new() { TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 12) };

        // The profile folder of the account (checked when the page opens, and by Check), with "Clean up…".
        private readonly ProfileCheckPanel _profile = new("upgrade / repair");

        private readonly CheckBox _chkDefender = new()
        {
            Content = "Exclude the recordings folder from Microsoft Defender scanning (recommended for performance)",
            Margin = new Thickness(0, 0, 0, 2),
        };
        private readonly TextBlock _defenderNote = PageHelpers.Dim("");

        private bool _isGmsa;
        private string _account = "dbxtune";

        public ReadyToUpgradePage()
        {
            _btnCheck.Click += async (_, _) =>
            {
                _lblPasswordStatus.Text = "Checking…";
                _lblPasswordStatus.SetResourceReference(TextBlock.ForegroundProperty, "FgDimBrush");
                _btnCheck.IsEnabled = false;
                // LogonUser against a domain controller can take a noticeable moment — let the
                // "Checking…" text actually paint before the blocking call runs.
                await Dispatcher.Yield(DispatcherPriority.Background);

                var (outcome, message) = InstallActions.TryVerifyPassword(_account, _txtPassword.Password, upgrade: true);
                _lblPasswordStatus.Text = message;
                string brush = outcome switch
                {
                    InstallActions.VerifyOutcome.Verified => "GreenBrush",
                    InstallActions.VerifyOutcome.Info     => "OrangeBrush",
                    _                                      => "RedBrush",
                };
                _lblPasswordStatus.SetResourceReference(TextBlock.ForegroundProperty, brush);

                await _profile.CheckAsync(_account);
                _btnCheck.IsEnabled = true;
            };

            // What the steps on the next page do (UpgradeProgressPage.UpgradeStepNames) — keep in line.
            var does = PageHelpers.Stack(
                PageHelpers.Dim("1.  The service account, set up again: the account (a missing local account is created again), its profile " +
                                "folder, the user rights Log on as a service, Allow log on locally, Create symbolic links and Debug programs, " +
                                "the local groups Performance Log Users, Performance Monitor Users and Remote Desktop Users — then a logon " +
                                "test and the Group Policy check. A problem stops it here, before the service is stopped."),
                PageHelpers.Dim("2.  The software: stop the service, install the package from the previous page (a newer version, or the " +
                                "same one to repair the files), the DBXTUNE_* variables, initialize the DbxTune home, and (if ticked " +
                                "below) the Microsoft Defender exclusion for the recordings folder."),
                PageHelpers.Dim("3.  The service: its account and password set again (sc config), start/stop rights, then restart."),
                PageHelpers.Dim("Kept as they are: your configuration and recordings, the service's web settings, the firewall rules, " +
                                "the DBMS configuration."));
            foreach (TextBlock line in does.Children) line.Margin = new Thickness(0, 0, 0, 3);

            Content = new ScrollViewer
            {
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                Content = PageHelpers.Stack(
                    PageHelpers.Title("Ready to Upgrade / Repair"),
                    PageHelpers.Subtitle("Updates the existing DbxTune installation below, or repairs it. Service account, install " +
                                          "location and DBMS selection are unchanged."),
                    _summary,
                    PageHelpers.SectionHeader("What Upgrade / Repair does"),
                    does,
                    PageHelpers.SectionHeader("Service Account Password"),
                    PageHelpers.Row("Password", _txtPassword, _btnCheck),
                    _lblPasswordStatus,
                    PageHelpers.SectionHeader("Service Account Profile"),
                    _profile,
                    PageHelpers.SectionHeader("Microsoft Defender"),
                    _chkDefender,
                    _defenderNote),
            };
        }

        public override void OnEnter(WizardContext ctx)
        {
            FillConfigFromDetected(ctx, ctx.Config);
            string account = ctx.Config.ServiceAccount;
            _account = account;

            var c = ctx.Config;
            string saveDir = c.DbxSaveDir.Length > 0 ? c.DbxSaveDir : Path.Combine(c.DbxUserHome, "dbxc", "data");
            _chkDefender.IsChecked = c.DefenderExclusion;
            _defenderNote.Text = $"Folder: {saveDir} (the H2 recording databases — otherwise every write is scanned). Nothing changes " +
                                 "when it is already excluded. Untick if your security team manages anti-virus exclusions.";

            _summary.Text =
                $"Service account   : {ctx.Config.ServiceAccount}\n" +
                $"Install directory : {ctx.Config.InstallDir}\n" +
                $"DbxUserHome       : {ctx.Config.DbxUserHome}\n" +
                $"Package source    : {(ctx.Config.DownloadZip ? ctx.Config.ZipUrl : ctx.Config.ZipLocalPath)}\n\n" +
                "Need to change the account, location, or DBMS selection instead? Cancel and choose Install.";

            // Repair step 1 starts here: show right away whether the profile folder is in order (read only).
            _ = _profile.CheckAsync(account);

            // Extraction/upgrade steps (extract package, init DbxTune home, etc.) run as the
            // service account, so we need its password. Rather than re-asking, try reading it
            // straight from the LSA secret Windows Service Control Manager already stores for
            // DbxStarterService ("sc config ... password=" writes it there) — the same secret
            // SCM itself decrypts every time the service starts.
            _isGmsa = account.TrimEnd().EndsWith('$');
            if (_isGmsa)
            {
                _lblPasswordStatus.Text = "gMSA account — Active Directory manages the password automatically; no password needed.";
                _txtPassword.IsEnabled = false;
                _btnCheck.IsEnabled = false;
                SetNextEnabled(true);
                return;
            }

            string? extracted = LsaPrivileges.GetServicePassword("DbxStarterService");
            if (!string.IsNullOrEmpty(extracted))
            {
                _txtPassword.Password = extracted;
                _lblPasswordStatus.Text = "Password auto-detected from the DbxStarterService configuration.";
                _lblPasswordStatus.SetResourceReference(TextBlock.ForegroundProperty, "GreenBrush");
            }
            else
            {
                _lblPasswordStatus.Text = "Could not auto-detect the password from the service configuration — enter it manually.";
                _lblPasswordStatus.SetResourceReference(TextBlock.ForegroundProperty, "OrangeBrush");
            }
        }

        // The config of the installation the Welcome page detected (account, folders from its DBXTUNE_*
        // variables) — for Upgrade / Repair, and for the health check's Diagnose mode.
        internal static void FillConfigFromDetected(WizardContext ctx, InstallConfig c)
        {
            string account = ctx.DetectedServiceAccount ?? "dbxtune";
            c.ServiceAccount = account;
            c.InstallDir     = ctx.DetectedInstallDir ?? Path.Combine(InstallActions.AccountHome(account), "dbxtune_sw");
            c.InitCommand    = $"\"{Path.Combine(c.InstallDir, "0", "bin", "dbxcentral.bat")}\" --createAppDir";

            var env = ctx.DetectedEnvVars;
            c.DbxUserHome   = env.GetValueOrDefault("DBXTUNE_USER_HOME", "");
            c.DbxSaveDir    = env.GetValueOrDefault("DBXTUNE_CENTRAL_SAVE_DIR", "");
            c.DbxReportsDir = env.GetValueOrDefault("DBXTUNE_CENTRAL_REPORTS_DIR", "");
            c.DbxLogDir     = env.GetValueOrDefault("DBXTUNE_CENTRAL_LOG_DIR", "");
            c.DbxConfDir    = env.GetValueOrDefault("DBXTUNE_CENTRAL_CONF_DIR", "");
            c.DbxInfoDir    = env.GetValueOrDefault("DBXTUNE_CENTRAL_INFO_DIR", "");
        }

        public override void OnLeave(WizardContext ctx)
        {
            ctx.Config.Password = _txtPassword.Password;
            ctx.Config.DefenderExclusion = _chkDefender.IsChecked == true;
        }

        public override Task<WizardValidationResult> ValidateBeforeNextAsync(WizardContext ctx) =>
            Task.FromResult(!_isGmsa && string.IsNullOrEmpty(_txtPassword.Password)
                ? WizardValidationResult.Fail("Service account password is required to upgrade (couldn't auto-detect it).")
                : WizardValidationResult.Ok());
    }
}

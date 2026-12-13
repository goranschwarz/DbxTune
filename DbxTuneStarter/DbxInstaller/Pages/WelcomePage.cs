using System.Collections.Generic;
using System.Windows;
using System.Windows.Controls;
using DbxInstaller.Wizard;

namespace DbxInstaller.Pages
{
    internal sealed class WelcomePage : WizardPage
    {
        public override string StepTitle => "Welcome";

        private readonly RadioButton _rbInstall = new() { GroupName = "mode", IsChecked = true, Margin = new Thickness(0, 8, 0, 4) };
        private readonly RadioButton _rbUpgrade = new() { GroupName = "mode", Margin = new Thickness(0, 8, 0, 4) };
        private readonly RadioButton _rbRemove  = new() { GroupName = "mode", Margin = new Thickness(0, 8, 0, 4) };

        private bool _detected;

        public WelcomePage()
        {
            _rbInstall.Content = "Install — set up DbxTune on this machine";
            _rbUpgrade.Content = "Upgrade / Repair — update an existing DbxTune installation, or repair it";
            _rbRemove.Content  = "Remove — uninstall DbxTune from this machine";

            var upgradeHint = PageHelpers.Dim(
                "Sets up the service account again (profile folder, user rights, local groups, the account and password of the " +
                "service), then installs the package you choose: a newer version, or the same one to repair the software. " +
                "Your configuration and recordings are kept.");
            upgradeHint.Margin = new Thickness(22, 0, 0, 4);

            // Check installation… — the health check of the existing install, in a dialog; changes nothing.
            _btnCheck.Click += (_, _) =>
            {
                if (_ctx == null) return;
                HealthCheckPage.CreateDiagnoseWindow(_ctx, Window.GetWindow(this)).ShowDialog();
            };
            var checkHint = PageHelpers.Dim("Checks the service account, the service, the software and what runs, and says what " +
                                            "to do about each problem found — changes nothing.");
            checkHint.Margin = new Thickness(0, 4, 0, 0);

            var stack = PageHelpers.Stack(
                PageHelpers.Title("DbxTune Setup Wizard"),
                PageHelpers.Subtitle("This wizard installs, upgrades / repairs, or removes DbxTune and the DbxStarter service " +
                                     "on this machine. Choose what you'd like to do, then click Next."),
                _rbInstall, _rbUpgrade, upgradeHint, _rbRemove,
                PageHelpers.SectionHeader("Existing installation"),
                _btnCheck, checkHint);
            Content = stack;
        }

        private readonly Button _btnCheck = new() { Content = "Check installation…", IsEnabled = false, HorizontalAlignment = HorizontalAlignment.Left };
        private WizardContext? _ctx;

        public override void OnEnter(WizardContext ctx)
        {
            _ctx = ctx;
            if (_detected) return;
            _detected = true;
            DetectExistingInstall(ctx);

            _rbUpgrade.IsEnabled = ctx.ExistingInstallDetected;
            _rbRemove.IsEnabled  = ctx.ExistingInstallDetected;
            _btnCheck.IsEnabled  = ctx.ExistingInstallDetected;
            _btnCheck.ToolTip    = ctx.ExistingInstallDetected ? null : "No existing DbxTune installation found on this machine.";
            ToolTipService.SetShowOnDisabled(_btnCheck, true);
            if (!ctx.ExistingInstallDetected) _rbInstall.IsChecked = true;
        }

        // Shared with MainWizardWindow's --remove fast path, which skips the Welcome page's UI
        // entirely but still needs this same detection to populate the Discovery/RemovalOptions pages.
        public static void DetectExistingInstall(WizardContext ctx)
        {
            string? account = UninstallActions.GetServiceAccount();
            string? accountToScan = account;
            if (accountToScan == null && System.IO.Directory.Exists(@"C:\Users\dbxtune"))
                accountToScan = "dbxtune";

            if (accountToScan == null) return;

            ctx.DetectedServiceAccount = accountToScan;
            ctx.DetectedIsLocalAccount = !accountToScan.Contains('\\') && !accountToScan.Contains('@') && !accountToScan.EndsWith('$');
            ctx.DetectedProfileDir     = UninstallActions.GetProfileDir(accountToScan);
            if (account != null) ctx.DetectedEnvVars = InstallActions.ReadUserEnvVars(account);

            string? dbxHome = ctx.DetectedEnvVars.GetValueOrDefault("DBXTUNE_HOME");
            ctx.DetectedInstallDir = !string.IsNullOrEmpty(dbxHome)
                ? System.IO.Path.GetDirectoryName(dbxHome.TrimEnd('\\', '/'))
                : null;

            ctx.DetectedDataDirs     = UninstallActions.BuildDataDirList(ctx.DetectedEnvVars);
            ctx.DetectedExternalDirs = ctx.DetectedDataDirs.FindAll(d =>
                ctx.DetectedProfileDir == null ||
                !d.StartsWith(ctx.DetectedProfileDir + System.IO.Path.DirectorySeparatorChar,
                    System.StringComparison.OrdinalIgnoreCase));

            ctx.ExistingInstallDetected = true;
        }

        public override void OnLeave(WizardContext ctx)
        {
            ctx.Config.Mode = _rbUpgrade.IsChecked == true ? InstallMode.Upgrade
                            : _rbRemove.IsChecked  == true ? InstallMode.Remove
                            : InstallMode.Install;
        }
    }
}

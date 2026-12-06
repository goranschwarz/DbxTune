using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using DbxInstaller.Wizard;

namespace DbxInstaller.Pages
{
    internal sealed class FirewallStartServicePage : WizardPage
    {
        public override string StepTitle => "Firewall + Start Service";

        private readonly TextBlock _firewallStatus = new() { TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 8) };
        private readonly TextBox _firewallLog = new()
        {
            Style = (Style)Application.Current.Resources["SelectableText"],
            Margin = new Thickness(0, 0, 0, 16),
            FontFamily = new System.Windows.Media.FontFamily("Consolas"),
        };
        private readonly CheckBox _chkStart     = new() { Content = "Start DbxStarterService now", IsChecked = true };
        private readonly CheckBox _chkLaunch    = new() { Content = "Launch DbxStarterClient now", IsChecked = true };
        private readonly CheckBox _chkLaunchWeb = new() { Content = "Open the DbxStarter Web UI in a browser", IsChecked = true };
        private readonly CheckBox _chkLaunchCentral = new() { Content = "Open the DbxTune Central landing page in a browser", IsChecked = true };
        private readonly TextBox _resultLog = new()
        {
            Style = (Style)Application.Current.Resources["SelectableText"],
            Margin = new Thickness(0, 12, 0, 0),
            FontFamily = new System.Windows.Media.FontFamily("Consolas"),
        };

        private bool _firewallDone;

        public FirewallStartServicePage()
        {
            Content = PageHelpers.Stack(
                PageHelpers.Title("Firewall + Start Service"),
                PageHelpers.Subtitle("Windows Firewall rules are added automatically. Choose whether to start the service now."),
                _firewallStatus,
                _firewallLog,
                _chkStart, _chkLaunch, _chkLaunchWeb, _chkLaunchCentral,
                _resultLog);
        }

        public override void OnEnter(WizardContext ctx)
        {
            bool webUiEnabled = ctx.Config.WebPort >= 0;
            if (webUiEnabled)
            {
                bool anyNet = ctx.Config.WebBind.Equals("*", System.StringComparison.OrdinalIgnoreCase);
                string host = anyNet ? System.Environment.MachineName : "localhost";
                _chkLaunchWeb.Content = $"Open the DbxStarter Web UI in a browser (http://{host}:{ctx.Config.WebPort})";
            }
            _chkLaunchWeb.Visibility = webUiEnabled ? Visibility.Visible : Visibility.Collapsed;
            _chkLaunchWeb.IsChecked  = webUiEnabled;

            // ConfigureFirewall opens the Central HTTP firewall rule regardless of ManageDbxCentral
            // (DBX_CENTRAL.conf exists on every node) — mirror that here: always show the checkbox,
            // just default it unchecked on a collector-only node since Central likely isn't running.
            string centralConfFile = System.IO.Path.Combine(ctx.Config.DbxConfDir, "DBX_CENTRAL.conf");
            int centralPort = InstallActions.ReadJavaPropInt(centralConfFile, "DbxTuneCentral.web.http.port.windows", 80);
            _chkLaunchCentral.Content   = $"Open the DbxTune Central landing page in a browser (http://localhost:{centralPort})";
            _chkLaunchCentral.IsChecked = ctx.Config.ManageDbxCentral;

            if (_firewallDone) return;
            _firewallDone = true;
            _firewallStatus.Text = "Configuring firewall rules…";

            var step = InstallActions.Steps.First(s => s.Name == "Configure firewall");
            var lines = new System.Text.StringBuilder();
            string? logFile = ctx.LogFilePath;
            _ = step.Run!(ctx.Config, msg => lines.AppendLine(msg)).ContinueWith(t =>
            {
                bool ok = t.Status == TaskStatus.RanToCompletion && t.Result;
                if (t.Exception != null) lines.AppendLine("ERROR: " + t.Exception.GetBaseException().Message);
                // The install progress page has closed its log file — append this page's output to it.
                InstallActions.AppendToLogFile(logFile, "\n> Configure firewall\n" + IndentLines(lines.ToString()));
                Dispatcher.Invoke(() =>
                {
                    _firewallStatus.Text = ok ? "Firewall rules configured — see below for what was added or skipped." : "Firewall configuration reported a problem — see below.";
                    _firewallStatus.SetResourceReference(TextBlock.ForegroundProperty, ok ? "GreenBrush" : "OrangeBrush");
                    _firewallLog.Text = lines.ToString().TrimEnd();
                });
            });
        }

        // Set when the service did not start and the diagnosis is shown: the next click on Next
        // continues to the Finish page instead of trying to start it again.
        private bool _startFailedShown;

        public override async Task<WizardValidationResult> ValidateBeforeNextAsync(WizardContext ctx)
        {
            if (_startFailedShown) return WizardValidationResult.Ok();

            bool startService = _chkStart.IsChecked == true;
            if (startService)
            {
                _resultLog.Text = "Starting DbxStarterService and checking that it runs (can take up to a minute)…";
                _resultLog.SetResourceReference(TextBox.ForegroundProperty, "FgBrush");
            }

            var lines = new System.Text.StringBuilder();
            bool running = await InstallActions.StartServiceCore(ctx.Config, msg => lines.AppendLine(msg),
                startService, _chkLaunch.IsChecked == true,
                _chkLaunchWeb.IsChecked == true, _chkLaunchCentral.IsChecked == true);
            ctx.ServiceRunning = startService ? running : null;

            InstallActions.AppendToLogFile(ctx.LogFilePath, "\n> Start service\n" + IndentLines(lines.ToString()));
            _resultLog.Text = lines.ToString();

            if (running) return WizardValidationResult.Ok();

            // Stay on this page so the diagnosis can be read; Next again continues.
            _startFailedShown = true;
            _resultLog.SetResourceReference(TextBox.ForegroundProperty, "RedBrush");
            _resultLog.Focus();
            return WizardValidationResult.Fail(
                "DbxStarterService did not start — the reason is shown below (and in the install log file). " +
                "Click Next to continue anyway.");
        }

        private static string IndentLines(string text) =>
            string.Join("\n", text.TrimEnd().Replace("\r\n", "\n").Split('\n').Select(l => "  " + l)) + "\n";
    }
}

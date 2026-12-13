using System;
using System.IO;
using System.Linq;
using System.Windows;
using DbxInstaller.Wizard;

namespace DbxInstaller
{
    static class Program
    {
        static bool IsRemove(string a) =>
            a.Equals("--remove", StringComparison.OrdinalIgnoreCase) ||
            a.Equals("-remove",  StringComparison.OrdinalIgnoreCase) ||
            a.Equals("/remove",  StringComparison.OrdinalIgnoreCase);

        static bool IsDiagnose(string a) =>
            a.Equals("--diagnose", StringComparison.OrdinalIgnoreCase) ||
            a.Equals("-diagnose",  StringComparison.OrdinalIgnoreCase) ||
            a.Equals("/diagnose",  StringComparison.OrdinalIgnoreCase);

        static bool IsReport(string a) =>
            a.Equals("--report", StringComparison.OrdinalIgnoreCase) || a.Equals("-report", StringComparison.OrdinalIgnoreCase);

        [STAThread]
        static int Main(string[] args)
        {
            // --diagnose [--report <dir>]: the value after --report is not an unknown argument
            int reportIdx = Array.FindIndex(args, IsReport);
            string? reportDir = reportIdx >= 0 && reportIdx + 1 < args.Length ? args[reportIdx + 1] : null;
            var unknown = args.Where((a, i) => !IsRemove(a) && !IsDiagnose(a) && !(reportIdx >= 0 && (i == reportIdx || i == reportIdx + 1))).ToArray();
            if (unknown.Length > 0 || (reportIdx >= 0 && (reportDir == null || !args.Any(IsDiagnose))))
            {
                ShowUsage(unknown.Length > 0 ? unknown : new[] { "--report" });
                return 3;
            }
            bool diagnose = args.Any(IsDiagnose);

            // --diagnose --report <dir>: no window — the report + zip into <dir>, exit code 0 OK / 1 WARN / 2 FAIL.
            if (diagnose && reportDir != null)
                return DiagnoseToFolder(reportDir);

            var app = new Application { ShutdownMode = ShutdownMode.OnMainWindowClose };
            app.Resources.MergedDictionaries.Add(new ResourceDictionary
            {
                Source = new Uri(InstallerTheme.IsDark ? "Themes/Dark.xaml" : "Themes/Light.xaml", UriKind.Relative)
            });
            app.Resources.MergedDictionaries.Add(new ResourceDictionary
            {
                Source = new Uri("Themes/WizardStyles.xaml", UriKind.Relative)
            });

            app.DispatcherUnhandledException += (s, e) =>
            {
                ShowFatal("Unhandled UI exception", e.Exception);
                e.Handled = true;
            };
            AppDomain.CurrentDomain.UnhandledException += (s, e) =>
                ShowFatal("Fatal error", e.ExceptionObject as Exception);

            try
            {
                if (diagnose)
                {
                    // --diagnose: the "Check installation…" dialog on its own
                    var ctx = new WizardContext(new InstallConfig { Mode = InstallMode.Diagnose });
                    Pages.WelcomePage.DetectExistingInstall(ctx);
                    if (!ctx.ExistingInstallDetected)
                    {
                        MessageBox.Show("No DbxTune installation found on this machine (no DbxStarterService, no C:\\Users\\dbxtune).",
                                        "DbxInstaller — Check installation", MessageBoxButton.OK, MessageBoxImage.Information);
                        return 2;
                    }
                    app.Run(Pages.HealthCheckPage.CreateDiagnoseWindow(ctx, owner: null));
                    return 0;
                }
                var config = new InstallConfig { Mode = args.Any(IsRemove) ? InstallMode.Remove : InstallMode.Install };
                var window = new MainWizardWindow(config, skipWelcome: args.Any(IsRemove));
                app.Run(window);
            }
            catch (Exception ex)
            {
                ShowFatal("Startup error", ex);
            }
            return 0;
        }

        // --diagnose --report <dir>: runs every check (no waiting), writes DbxInstaller_diagnose_<ts>.log
        // and DbxTune_diagnose_<machine>_<ts>.zip into <dir>. Exit code 0 = all OK, 1 = WARN, 2 = FAIL.
        private static int DiagnoseToFolder(string dir)
        {
            try
            {
                Directory.CreateDirectory(dir);
                var ctx = new WizardContext(new InstallConfig { Mode = InstallMode.Diagnose });
                Pages.WelcomePage.DetectExistingInstall(ctx);
                string ts = DateTime.Now.ToString("yyyy-MM-dd_HHmmss");
                string logFile = Path.Combine(dir, $"DbxInstaller_diagnose_{ts}.log");
                if (!ctx.ExistingInstallDetected)
                {
                    File.WriteAllText(logFile, "No DbxTune installation found on this machine." + Environment.NewLine);
                    return 2;
                }
                var config = Pages.HealthCheckPage.BuildDiagnoseConfig(ctx);
                var results = HealthCheck.RunAllAsync(config, HealthCheckMode.Diagnose, serviceExpected: true,
                    _ => { }, _ => { }, System.Threading.CancellationToken.None).GetAwaiter().GetResult();
                string report = HealthCheck.ReportText(config, HealthCheckMode.Diagnose, results);
                File.WriteAllText(logFile, report.Replace("\r\n", "\n").Replace("\n", Environment.NewLine));
                HealthCheck.SaveReportZip(dir, config, report);
                return HealthCheck.ExitCode(results);
            }
            catch (Exception ex)
            {
                try { File.WriteAllText(Path.Combine(dir, "DbxInstaller_diagnose_error.log"), ex.ToString()); } catch { }
                return 2;
            }
        }

        private static void ShowUsage(string[] unknownArgs)
        {
            string bad = string.Join("  ", unknownArgs.Select(a => $"'{a}'"));
            string msg =
                $"Unknown argument{(unknownArgs.Length == 1 ? "" : "s")}:  {bad}\n" +
                "\n" +
                "Usage:\n" +
                "\n" +
                "  DbxInstaller.exe\n" +
                "        Open the setup wizard (no arguments)\n" +
                "\n" +
                "  DbxInstaller.exe  --remove\n" +
                "        Open the setup wizard directly in Remove mode\n" +
                "        Aliases: -remove  /remove\n" +
                "\n" +
                "  DbxInstaller.exe  --diagnose\n" +
                "        Check the existing installation (changes nothing)\n" +
                "\n" +
                "  DbxInstaller.exe  --diagnose --report <folder>\n" +
                "        The same without a window: writes the report (.log) and a .zip with the logs and\n" +
                "        config files (secrets masked) into <folder>. Exit code 0 = OK, 1 = WARN, 2 = FAIL\n";

            MessageBox.Show(msg, "DbxInstaller — Usage", MessageBoxButton.OK, MessageBoxImage.Warning);
        }

        private static void ShowFatal(string title, Exception? ex)
        {
            string text = ex?.ToString() ?? "Unknown error";

            var txt = new System.Windows.Controls.TextBox
            {
                IsReadOnly = true,
                AcceptsReturn = true,
                TextWrapping = TextWrapping.NoWrap,
                VerticalScrollBarVisibility = System.Windows.Controls.ScrollBarVisibility.Auto,
                HorizontalScrollBarVisibility = System.Windows.Controls.ScrollBarVisibility.Auto,
                FontFamily = new System.Windows.Media.FontFamily("Consolas"),
                Text = text,
            };
            var btn = new System.Windows.Controls.Button { Content = "Close", Height = 30, Width = 90,
                Margin = new Thickness(8), HorizontalAlignment = HorizontalAlignment.Right };

            var grid = new System.Windows.Controls.Grid();
            grid.RowDefinitions.Add(new System.Windows.Controls.RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            grid.RowDefinitions.Add(new System.Windows.Controls.RowDefinition { Height = GridLength.Auto });
            System.Windows.Controls.Grid.SetRow(txt, 0);
            System.Windows.Controls.Grid.SetRow(btn, 1);
            grid.Children.Add(txt);
            grid.Children.Add(btn);

            var dlg = new Window
            {
                Title = $"DbxInstaller — {title}",
                Width = 700,
                Height = 400,
                WindowStartupLocation = WindowStartupLocation.CenterScreen,
                Content = grid,
            };
            btn.Click += (_, _) => dlg.Close();
            dlg.ShowDialog();
        }
    }
}

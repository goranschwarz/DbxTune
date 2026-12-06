using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using DbxInstaller.Wizard;

namespace DbxInstaller.Pages
{
    // Health check of the installation (HealthCheck.RunAllAsync): one line per check at the top (click =
    // jump to its details), the details below, then the recommendations. Used after Install / Upgrade
    // (waits for the processes, Central and the first data — "Skip waiting" checks right away), and in
    // the Welcome page's "Check installation…" dialog (Diagnose: no waiting, changes nothing).
    internal sealed class HealthCheckPage : WizardPage, IBusyPage
    {
        public override string StepTitle => "Health Check";
        public bool IsRunning { get; private set; }

        // Set by the dialog: shows a Close button.
        public Action? CloseRequested { get; set; }

        private readonly bool _diagnose;
        private readonly TextBlock _progress = new() { TextWrapping = TextWrapping.Wrap, VerticalAlignment = VerticalAlignment.Center };
        private readonly Button _btnSkip = new() { Content = "Skip waiting", Visibility = Visibility.Collapsed, Margin = new Thickness(8, 0, 0, 0) };
        // SSMS-like summary: icon | Check | Result | Message — every check listed before it runs.
        private readonly Grid _resultGrid = new() { Margin = new Thickness(0, 6, 0, 8) };
        private readonly Dictionary<string, ResultRow> _rows = new();
        private sealed record ResultRow(Border Back, TextBlock Glyph, TextBlock Result, TextBlock Message);
        private readonly LogBox _log = new();
        private readonly Button _btnRunAgain = new() { Content = "Run again", IsEnabled = false };
        private readonly Button _btnSave = new() { Content = "Save report…", IsEnabled = false, Margin = new Thickness(8, 0, 0, 0) };
        private readonly Button _btnCopy = new() { Content = "Copy to clipboard", IsEnabled = false, Margin = new Thickness(8, 0, 0, 0) };
        private readonly Button _btnClose = new() { Content = "Close", Visibility = Visibility.Collapsed, Margin = new Thickness(8, 0, 0, 0) };

        private WizardContext? _ctx;
        private InstallConfig? _config;
        private CancellationTokenSource? _skip;
        private string _report = "";
        private bool _done;

        public HealthCheckPage(bool diagnose = false)
        {
            _diagnose = diagnose;
            _btnSkip.Click += (_, _) => { _skip?.Cancel(); _btnSkip.IsEnabled = false; };
            _btnRunAgain.Click += async (_, _) => await RunAsync();
            _btnCopy.Click += (_, _) => { try { Clipboard.SetText(_report); _progress.Text = "Report copied to the clipboard."; } catch { } };
            _btnSave.Click += (_, _) => SaveReport();
            _btnClose.Click += (_, _) => CloseRequested?.Invoke();

            var top = new DockPanel { Margin = new Thickness(0, 4, 0, 0) };
            DockPanel.SetDock(_btnSkip, Dock.Right);
            top.Children.Add(_btnSkip);
            top.Children.Add(_progress);

            var buttons = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 8, 0, 0) };
            foreach (var b in new[] { _btnRunAgain, _btnSave, _btnCopy, _btnClose }) buttons.Children.Add(b);

            var grid = new Grid();
            for (int i = 0; i < 5; i++)
                grid.RowDefinitions.Add(new RowDefinition { Height = i == 3 ? new GridLength(1, GridUnitType.Star) : GridLength.Auto });
            var head = PageHelpers.Stack(
                PageHelpers.Title(diagnose ? "Check Installation" : "Health Check"),
                PageHelpers.Subtitle(diagnose
                    ? "Checks the service account, the service, the software and what runs — changes nothing. Click a line to see its details."
                    : "Checks that everything the install set up works, and waits for the first data. Click a line to see its details."));
            Grid.SetRow(head, 0); grid.Children.Add(head);
            Grid.SetRow(top, 1); grid.Children.Add(top);
            foreach (var w in new[] { new GridLength(26), GridLength.Auto, GridLength.Auto, new GridLength(1, GridUnitType.Star) })
                _resultGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = w });
            var listScroll = new ScrollViewer { Content = _resultGrid, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, MaxHeight = 300 };
            Grid.SetRow(listScroll, 2); grid.Children.Add(listScroll);
            Grid.SetRow(_log.Control, 3); grid.Children.Add(_log.Control);
            Grid.SetRow(buttons, 4); grid.Children.Add(buttons);
            Content = grid;
        }

        // Wizard flow (after Install / Upgrade): runs once, with the wizard's config.
        public override void OnEnter(WizardContext ctx)
        {
            if (_diagnose || _done || IsRunning) return;
            _ctx = ctx;
            _config = ctx.Config;
            _ = RunAsync();
        }

        // The "Check installation…" dialog / --diagnose: the config of the installation found on this machine.
        public void StartDiagnose(WizardContext ctx)
        {
            _ctx = ctx;
            _config = BuildDiagnoseConfig(ctx);
            _btnClose.Visibility = CloseRequested != null ? Visibility.Visible : Visibility.Collapsed;
            _ = RunAsync();
        }

        // The "Check installation…" dialog: a normal window (moved / resized / maximized like any window),
        // over the wizard (owner) or on its own (--diagnose).
        internal static Window CreateDiagnoseWindow(WizardContext ctx, Window? owner)
        {
            var page = new HealthCheckPage(diagnose: true);
            var win = new Window
            {
                Title = $"DbxTune — Check installation  ({Environment.MachineName})",
                Width = Math.Min(1150, SystemParameters.WorkArea.Width - 60),
                Height = Math.Min(860, SystemParameters.WorkArea.Height - 60),
                MinWidth = 640,
                MinHeight = 420,
                Owner = owner,
                WindowStartupLocation = owner != null ? WindowStartupLocation.CenterOwner : WindowStartupLocation.CenterScreen,
                Content = new Border { Padding = new Thickness(20), Child = page },
            };
            if (owner?.Icon != null) win.Icon = owner.Icon;
            page.CloseRequested = () => win.Close();
            win.Loaded += (_, _) => page.StartDiagnose(ctx);
            return win;
        }

        internal static InstallConfig BuildDiagnoseConfig(WizardContext ctx)
        {
            var c = new InstallConfig { Mode = InstallMode.Diagnose };
            ReadyToUpgradePage.FillConfigFromDetected(ctx, c);
            return c;
        }

        private async Task RunAsync()
        {
            if (_config == null || _ctx == null) return;
            IsRunning = true;
            SetNextEnabled(false, "Wait for the health check to finish (or click Skip waiting).");
            _btnRunAgain.IsEnabled = _btnSave.IsEnabled = _btnCopy.IsEnabled = false;
            BuildResultGrid();
            _log.Clear();
            _skip = new CancellationTokenSource();
            _btnSkip.Visibility = _diagnose ? Visibility.Collapsed : Visibility.Visible;
            _btnSkip.IsEnabled = true;

            var mode = _diagnose ? HealthCheckMode.Diagnose
                     : _config.Mode == InstallMode.Upgrade ? HealthCheckMode.Upgrade : HealthCheckMode.Install;
            // Install with "Start DbxStarterService now" unchecked: ServiceRunning stays null.
            bool serviceExpected = _diagnose || _ctx.ServiceRunning != null;

            List<HealthResult> results;
            try
            {
                results = await HealthCheck.RunAllAsync(_config, mode, serviceExpected,
                    r => Dispatcher.Invoke(() => ShowResult(r)),
                    msg => Dispatcher.Invoke(() => _progress.Text = msg),
                    _skip.Token);
            }
            catch (Exception ex)
            {
                _log.AppendLine("Health check failed: " + ex.Message, "RedBrush");
                results = new List<HealthResult>();
            }

            // Recommendations at the end
            var recs = HealthCheck.Recommendations(results);
            _log.AppendLine("");
            if (recs.Count == 0)
                _log.AppendLine("Recommendations: none — everything checked is OK.", "GreenBrush", scrollToEnd: false);
            else
            {
                _log.AppendLine("Recommendations (most important first):", "YellowBrush", scrollToEnd: false);
                for (int i = 0; i < recs.Count; i++)
                    _log.AppendLine($"  {i + 1,2}. {recs[i].Replace("\n", "\n      ")}",
                                    recs[i].StartsWith("FAIL") ? "RedBrush" : "OrangeBrush", scrollToEnd: false);
            }

            _report = HealthCheck.ReportText(_config, mode, results);
            string summary = HealthCheck.SummaryLine(results);
            _ctx.HealthSummary = summary;

            // Into the log file: the install / upgrade log, or a diagnose log of its own.
            string? logPath;
            if (_diagnose)
            {
                var (w, p) = InstallActions.OpenLogFile(InstallMode.Diagnose);
                w.Write(_report.Replace("\r\n", "\n").Replace("\n", Environment.NewLine));
                w.Close();
                logPath = p;
            }
            else
            {
                InstallActions.AppendToLogFile(_ctx.LogFilePath, "\n> Health check\n" + _report);
                logPath = _ctx.LogFilePath;
            }

            _progress.Text = summary + (logPath != null ? $"   Log file: {logPath}" : "");
            _progress.SetResourceReference(TextBlock.ForegroundProperty,
                results.Exists(r => r.Status == HealthStatus.Fail) ? "RedBrush" :
                results.Exists(r => r.Status == HealthStatus.Warn) ? "OrangeBrush" : "GreenBrush");
            _btnSkip.Visibility = Visibility.Collapsed;
            _btnRunAgain.IsEnabled = _btnSave.IsEnabled = _btnCopy.IsEnabled = true;
            IsRunning = false;
            _done = true;
            SetNextEnabled(true);
        }

        private void ShowResult(HealthResult r)
        {
            var lines = HealthCheck.Format(r);
            var para = _log.AppendLine(lines[0].Text, lines[0].Brush);
            for (int i = 1; i < lines.Count; i++) _log.AppendLine(lines[i].Text, lines[i].Brush);
            _log.AppendLine("");

            if (!_rows.TryGetValue(r.Title, out var row)) return;
            string brush = HealthCheck.Brush(r.Status);
            row.Glyph.Text = HealthCheck.Glyph(r.Status);
            row.Glyph.SetResourceReference(TextBlock.ForegroundProperty, brush);
            row.Result.Text = HealthCheck.ResultText(r.Status);
            row.Result.TextDecorations = TextDecorations.Underline;
            row.Result.SetResourceReference(TextBlock.ForegroundProperty, brush);
            string msg = HealthCheck.Message(r).Replace("\r", "").Split('\n')[0];
            row.Message.Text = msg;
            row.Back.ToolTip = HealthCheck.Message(r) + "\n\n(click: show the details)";
            row.Back.Cursor = Cursors.Hand;
            row.Back.MouseLeftButtonUp += (_, _) => _log.ScrollTo(para);

            // The next check that has not run yet is the one running now.
            int next = Array.IndexOf(HealthCheck.CheckTitles, r.Title) + 1;
            if (next > 0 && next < HealthCheck.CheckTitles.Length) SetRunning(_rows[HealthCheck.CheckTitles[next]]);
        }

        // Header + one "Pending" row per check (HealthCheck.CheckTitles); the first one "In progress…".
        private void BuildResultGrid()
        {
            _resultGrid.Children.Clear();
            _resultGrid.RowDefinitions.Clear();
            _rows.Clear();

            TextBlock Cell(string text, int col, int rowIdx, string brush = "FgBrush")
            {
                var tb = new TextBlock { Text = text, Margin = new Thickness(6, 3, 10, 3), IsHitTestVisible = false,
                                         TextTrimming = TextTrimming.CharacterEllipsis, VerticalAlignment = VerticalAlignment.Center };
                tb.SetResourceReference(TextBlock.ForegroundProperty, brush);
                Grid.SetColumn(tb, col); Grid.SetRow(tb, rowIdx);
                _resultGrid.Children.Add(tb);
                return tb;
            }
            Border Back(int rowIdx)
            {
                var b = new Border { Background = System.Windows.Media.Brushes.Transparent };
                b.SetResourceReference(Border.BorderBrushProperty, "Bg3Brush");
                b.BorderThickness = new Thickness(0, 0, 0, 1);
                Grid.SetRow(b, rowIdx); Grid.SetColumnSpan(b, 4);
                _resultGrid.Children.Add(b);
                return b;
            }

            _resultGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            Back(0).SetResourceReference(Border.BackgroundProperty, "Bg2Brush");
            foreach (var (h, col) in new[] { ("Check", 1), ("Result", 2), ("Message", 3) })
                Cell(h, col, 0, "FgDimBrush").FontWeight = FontWeights.SemiBold;

            for (int i = 0; i < HealthCheck.CheckTitles.Length; i++)
            {
                int rowIdx = i + 1;
                _resultGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                var back = Back(rowIdx);
                back.MouseEnter += (_, _) => back.SetResourceReference(Border.BackgroundProperty, "Bg2Brush");
                back.MouseLeave += (_, _) => back.Background = System.Windows.Media.Brushes.Transparent;
                var glyph = Cell("○", 0, rowIdx, "FgDimBrush");
                glyph.HorizontalAlignment = HorizontalAlignment.Center;
                glyph.Margin = new Thickness(0, 3, 0, 3);
                Cell(HealthCheck.CheckTitles[i], 1, rowIdx);
                var result = Cell("Pending", 2, rowIdx, "FgDimBrush");
                var message = Cell("", 3, rowIdx, "FgDimBrush");
                _rows[HealthCheck.CheckTitles[i]] = new ResultRow(back, glyph, result, message);
            }
            SetRunning(_rows[HealthCheck.CheckTitles[0]]);
        }

        private static void SetRunning(ResultRow row)
        {
            row.Glyph.Text = "◉";
            row.Glyph.SetResourceReference(TextBlock.ForegroundProperty, "YellowBrush");
            row.Result.Text = "In progress…";
            row.Result.SetResourceReference(TextBlock.ForegroundProperty, "YellowBrush");
        }

        private void SaveReport()
        {
            var dlg = new Microsoft.Win32.OpenFolderDialog
            {
                Title = "Folder for the report (a .zip is written there)",
                InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
            };
            if (dlg.ShowDialog() != true || _config == null) return;
            try
            {
                Mouse.OverrideCursor = Cursors.Wait;
                string zip = HealthCheck.SaveReportZip(dlg.FolderName, _config, _report);
                _progress.Text = $"Report saved: {zip}  (passwords and secrets in the config files are masked)";
                try { Process.Start("explorer.exe", $"/select,\"{zip}\""); } catch { }
            }
            catch (Exception ex)
            {
                MessageBox.Show(ex.Message, "Save report", MessageBoxButton.OK, MessageBoxImage.Error);
            }
            finally { Mouse.OverrideCursor = null; }
        }

        public override bool CanGoBack(WizardContext ctx) => !IsRunning && _diagnose;
        public override bool CanCancel(WizardContext ctx) => !IsRunning;
    }
}

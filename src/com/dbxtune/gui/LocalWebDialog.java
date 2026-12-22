/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is a family of sub-products *Tune, hence the Dbx
 * Here are some of the tools: AseTune, IqTune, RsTune, RaxTune, HanaTune,
 *          SqlServerTune, PostgresTune, MySqlTune, MariaDbTune, Db2Tune, ...
 *
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.gui;

import java.awt.Component;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import org.apache.commons.io.FileUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.AppDir;
import com.dbxtune.CounterController;
import com.dbxtune.DbxTune;
import com.dbxtune.Version;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.mgt.LocalWebAccessFilter;
import com.dbxtune.mgt.NoGuiManagementServer;
import com.dbxtune.mgt.controllers.LocalPlanHandoffServlet;
import com.dbxtune.pcs.OfflineRecording;
import com.dbxtune.pcs.PersistReader;
import com.dbxtune.pcs.PersistWriterJdbc;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.tools.sqlw.QueryWindow;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.SwingUtils;
import com.dbxtune.utils.propdoc.PropDoc;

import net.miginfocom.swing.MigLayout;

/**
 * The GUI's local web server: Top SQL Explorer (and the plan viewers) in the browser, without a DbxCentral.
 * <ul>
 *   <li>{@link #openTopSqlExplorer(Component)}: <i>Tools &rarr; Top SQL Explorer (in browser)</i></li>
 *   <li>{@link #showAddressAndToken(Component)}: <i>Tools &rarr; Web Server Address and Token</i></li>
 * </ul>
 * The web server is started on the first use: a dialog asks where it listens (this computer only, or all network
 * interfaces) and on which port. It runs until the GUI exits ({@link #stopServer()}).
 */
public class LocalWebDialog
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	// The choices of the start dialog, remembered in the GUI's own saved settings (not secret)
	@PropDoc(level = PropDoc.Level.UI_STATE, desc = "Swing GUI local web server (pages in the browser): the listen address chosen in the start dialog, `127.0.0.1` (this computer only) or `0.0.0.0` (all network interfaces).")
	public static final String PROPKEY_listenAddress = "LocalWeb.listenAddress";
	@PropDoc(level = PropDoc.Level.UI_STATE, desc = "Swing GUI local web server (pages in the browser): the port chosen in the start dialog.")
	public static final String PROPKEY_port          = "LocalWeb.port";

	private static final String LISTEN_LOCAL   = "127.0.0.1";
	private static final String LISTEN_NETWORK = "0.0.0.0";
	private static final String PORT_ANY       = "Any free port (from 8900)";
	private static final int    WRAP_WIDTH     = 480; // px, of the long texts in the start dialog

	/** The running server, null until the first use */
	private static NoGuiManagementServer _server;

	/** The CMs Top SQL Explorer reads (each product has some of them) */
	private static final String[] TOP_SQL_CMS = { "CmSummary", "CmExecQueryStats", "CmExecProcedureStats", "CmActiveStatements",
			"CmChattyStatements", "CmPgStatements", "CmStmntCacheDetails", "CmSqlStats", "CmStatements", "CmPlanCacheDetails" };

	/** The temporary recording's folder ({@link #startScratchRecording(Component)}), null when there is none */
	private static File _scratchDir;
	/** The CMs the temporary recording turned "Save Counters" on for: turned off again when it stops */
	private static List<CountersModel> _scratchPersistOn = new ArrayList<>();

	/**
	 * A plan clicked in a table (for example CmActiveStatements): open it in the browser plan viewer.
	 * Starts the web server first if needed (the start dialog); it then runs until the GUI exits.
	 * @param vendor  the viewer: sqlserver, ase, oracle, mysql, db2 or postgres
	 * @param sql     the statement (can be null)
	 * @param dbname  the database/schema of the statement (can be null): with the server name, the viewer can look up table info
	 */
	public static void openPlanInBrowser(Component owner, String vendor, String plan, String sql, String dbname)
	{
		if (StringUtil.isNullOrBlank(plan))
			return;
		if ( ! ensureStarted(owner) )
			return;

		// The server name only when connected: the viewer's table info is read from the live server
		String srv = CounterController.hasInstance() && CounterController.getInstance().isMonConnected() ? CounterController.getInstance().getServerName() : null;
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("plan"  , plan);
		fields.put("sql"   , sql);
		fields.put("srv"   , srv);
		fields.put("dbname", srv == null ? null : dbname);
		String id = LocalPlanHandoffServlet.put("/showplan/" + vendor, fields);
		browse(owner, loginLink("/showplan/open?id=" + id));
	}

	/**
	 * A deadlock clicked in a table (for example CmDeadlocks): open its report in the browser deadlock viewer.
	 * Starts the web server first if needed (the start dialog); it then runs until the GUI exits.
	 * @param vendor  the viewer: sqlserver, ase, oracle, mysql, db2 or postgres
	 * @param report  the deadlock report (XML, trace or log text, as the vendor's viewer takes it)
	 */
	public static void openDeadlockInBrowser(Component owner, String vendor, String report)
	{
		if (StringUtil.isNullOrBlank(report))
			return;
		if ( ! ensureStarted(owner) )
			return;

		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("xml", report); // all deadlock viewers take 'xml' (the text ones also 'log')
		String id = LocalPlanHandoffServlet.put("/deadlock/" + vendor, fields);
		browse(owner, loginLink("/showplan/open?id=" + id));
	}

	/** <i>Tools &rarr; Top SQL Explorer (in browser)</i>: start the web server if needed, then open the page */
	public static void openTopSqlExplorer(Component owner)
	{
		if ( ! PersistentCounterHandler.hasInstance() )
		{
			if (PersistReader.hasInstance())
			{
				if ( ! openOfflineRecording(owner) )
					return;
			}
			else if ( ! CounterController.getInstance().isMonConnected() )
			{
				JOptionPane.showMessageDialog(owner,
						"<html>Top SQL Explorer reads the <b>recorded</b> data.<br>"
						+ "Connect to a server first (with or without <i>Record this Session</i>), or open a recording.</html>",
						"Top SQL Explorer", JOptionPane.INFORMATION_MESSAGE);
				return;
			}
			else if ( ! startScratchRecording(owner) )
				return;
		}

		if ( ! ensureStarted(owner) )
			return;

		if (isNetwork())
			showAddressAndToken(owner);
		else
			browse(owner, loginLink("/top-sql.html"));
	}

	/**
	 * The session is not recorded: offer a temporary recording (an H2 database in the temp folder), started right
	 * away without reconnecting (the collector picks it up at the next sample). Also turns "Save Counters" on for the
	 * CMs Top SQL Explorer reads, until the recording stops. On disconnect/exit: {@link #scratchRecordingStopped(Component)}.
	 * @return true if the recording was started
	 */
	private static boolean startScratchRecording(Component owner)
	{
		String srvName = DbxTune.stripSrvName(CounterController.getInstance().getServerName());
		if (StringUtil.isNullOrBlank(srvName))
			srvName = "unknown";
		srvName = srvName.replaceAll("[^A-Za-z0-9._-]", "_");
		File dir = new File(new File(System.getProperty("java.io.tmpdir"), "DbxTune-scratch"), srvName + "_" + ProcessHandle.current().pid());

		// The CMs to save (the ones the user already saves stay as they are)
		List<CountersModel> turnOn = new ArrayList<>();
		List<String>        names  = new ArrayList<>();
		for (String name : TOP_SQL_CMS)
		{
			CountersModel cm = CounterController.getInstance().getCmByName(name);
			if (cm != null && cm.isActive() && ! cm.isPersistCountersEnabled())
			{
				turnOn.add(cm);
				names.add(cm.getDisplayName());
			}
		}

		int answer = JOptionPane.showConfirmDialog(owner,
				"<html>Top SQL Explorer reads the <b>recorded</b> data, and this session is not recorded.<br>"
				+ "<br>"
				+ "Start a <b>temporary recording</b> now? No reconnect is needed.<br>"
				+ "<ul>"
				+ "<li>Folder: <code>" + StringUtil.toHtmlStringExceptNl(dir.getAbsolutePath()) + "</code></li>"
				+ "<li>When you disconnect or exit, you choose: keep it (moved to the recordings folder) or delete it.</li>"
				+ (names.isEmpty() ? "" : "<li>Also saves: " + StringUtil.toHtmlStringExceptNl(String.join(", ", names)) + " (only while it records).</li>")
				+ "</ul>"
				+ "The page fills up as the samples come in.</html>",
				"Top SQL Explorer - Start a Temporary Recording", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
		if (answer != JOptionPane.OK_OPTION)
			return false;

		try
		{
			Configuration props = new Configuration();
			props.setProperty(PersistentCounterHandler.PROPKEY_WriterClass, PersistWriterJdbc.class.getName());
			props.setProperty(PersistWriterJdbc.PROPKEY_jdbcDriver,   "org.h2.Driver");
			props.setProperty(PersistWriterJdbc.PROPKEY_jdbcUrl,      "jdbc:h2:file:" + dir.getAbsolutePath().replace('\\', '/') + "/${SERVERNAME}_${DATE}");
			props.setProperty(PersistWriterJdbc.PROPKEY_jdbcUsername, "sa");
			props.setProperty(PersistWriterJdbc.PROPKEY_jdbcPassword, "");

			// The same as ConnectionDialog.pcsConnect()
			PersistentCounterHandler pch = new PersistentCounterHandler(DbxTune.getInstance().createPcsObjectLookupInspector(), DbxTune.getInstance().createPcsSqlCaptureBroker());
			pch.init(props);
			if ( ! pch.hasWriters() )
				throw new Exception("No writers installed to the PersistentCounterHandler.");

			for (CountersModel cm : turnOn)
				cm.setPersistCounters(true, false); // not saved in the user's settings
			_scratchPersistOn = turnOn;
			_scratchDir       = dir;

			PersistentCounterHandler.setInstance(pch);
			pch.start();

			// The same as MainFrame after a connect with recording: status bar + queue info
			pch.addChangeListener(MainFrame.getInstance());
			MainFrame.getInstance().startPcsConsumeMonitor();

			_logger.info("Started a temporary recording in '" + dir + "' (Top SQL Explorer in the browser). Save Counters turned on for: " + names);
			return true;
		}
		catch (Exception ex)
		{
			_logger.error("Problems starting the temporary recording in '" + dir + "'.", ex);
			SwingUtils.showErrorMessage(owner, "Temporary Recording", "Problems starting the temporary recording.", ex);
			return false;
		}
	}

	/**
	 * Called at the end of a disconnect (also on exit), after the recording was stopped: if it was the temporary
	 * recording, ask whether to keep it (moved to the recordings folder) or delete it.
	 */
	public static void scratchRecordingStopped(Component owner)
	{
		if (_scratchDir == null)
			return;
		File dir = _scratchDir;
		_scratchDir = null;

		for (CountersModel cm : _scratchPersistOn)
			cm.setPersistCounters(false, false);
		_scratchPersistOn = new ArrayList<>();

		if ( ! dir.exists() )
			return;

		String saveDir = StringUtil.getEnvVariableValue("DBXTUNE_SAVE_DIR");
		if (StringUtil.isNullOrBlank(saveDir))
			saveDir = AppDir.getAppDataDir();
		File keepDir = new File(saveDir, "scratch_" + dir.getName().replaceAll("_[0-9]+$", "") + "_" + new SimpleDateFormat("yyyy-MM-dd_HHmmss").format(new Date()));
		long sizeMb = FileUtils.sizeOfDirectory(dir) / 1024 / 1024;

		Object[] options = { "Keep", "Delete" };
		int answer = JOptionPane.showOptionDialog(owner,
				"<html>Keep the temporary recording (" + sizeMb + " MB)?<br>"
				+ "<br>"
				+ "<b>Keep</b>: moved to <code>" + StringUtil.toHtmlStringExceptNl(keepDir.getAbsolutePath()) + "</code><br>"
				+ "<b>Delete</b>: removes <code>" + StringUtil.toHtmlStringExceptNl(dir.getAbsolutePath()) + "</code></html>",
				"Temporary Recording", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[1]);
		try
		{
			if (answer == 0)
			{
				Files.createDirectories(keepDir.getParentFile().toPath());
				FileUtils.moveDirectory(dir, keepDir);
				_logger.info("Kept the temporary recording: moved '" + dir + "' to '" + keepDir + "'.");
			}
			else
			{
				FileUtils.deleteDirectory(dir);
				_logger.info("Deleted the temporary recording '" + dir + "'.");
			}
		}
		catch (Exception ex)
		{
			_logger.error("Problems with the temporary recording '" + dir + "'.", ex);
			SwingUtils.showErrorMessage(owner, "Temporary Recording", "Problems with the temporary recording '" + dir + "'.", ex);
		}
	}

	/**
	 * At GUI start: delete temporary recordings left by a DbxTune that didn't exit normally (its process is gone)
	 * and that are older than 1 day (so a crash can still be rescued from the temp folder the same day).
	 */
	public static void deleteScratchLeftovers()
	{
		File[] dirs = new File(System.getProperty("java.io.tmpdir"), "DbxTune-scratch").listFiles(File::isDirectory);
		if (dirs == null)
			return;
		long dayAgo = System.currentTimeMillis() - 24L * 3600 * 1000;
		for (File d : dirs)
		{
			try
			{
				long pid = Long.parseLong(d.getName().replaceAll("^.*_", ""));
				if (ProcessHandle.of(pid).isPresent())
					continue;
				long newest = d.lastModified();
				for (File f : FileUtils.listFiles(d, null, true))
					newest = Math.max(newest, f.lastModified());
				if (newest > dayAgo)
					continue;
				FileUtils.deleteDirectory(d);
				_logger.info("Deleted a temporary recording left by an earlier " + Version.getAppName() + " (process " + pid + " is gone): '" + d + "'.");
			}
			catch (Exception ex)
			{
				_logger.info("Could not delete the old temporary recording '" + d + "': " + ex);
			}
		}
	}

	/**
	 * A recording is opened in the GUI (offline): open it for the web pages, with their own read-only connection
	 * (again if the GUI opened another recording since). Closed by MainFrame on disconnect.
	 * @return false on errors (shown)
	 */
	private static boolean openOfflineRecording(Component owner)
	{
		PersistReader reader = PersistReader.getInstance();
		OfflineRecording rec = OfflineRecording.getInstance();
		if (rec != null && reader.getJdbcUrl().equals(rec.getRecordingUrl()))
			return true;
		try
		{
			OfflineRecording.open(reader.getJdbcDriver(), reader.getJdbcUrl(), reader.getJdbcUser(), reader.getJdbcPasswd());
			return true;
		}
		catch (Exception ex)
		{
			_logger.error("Problems opening the recording '" + reader.getJdbcUrl() + "' for the web pages.", ex);
			SwingUtils.showErrorMessage(owner, "Top SQL Explorer", "Problems opening the recording for the web pages.", ex);
			return false;
		}
	}

	/** <i>Tools &rarr; Web Server Address and Token</i>: the address, a one-time link and the access token, with Copy buttons */
	public static void showAddressAndToken(Component owner)
	{
		if ( ! ensureStarted(owner) )
			return;

		if ( ! PersistentCounterHandler.hasInstance() && PersistReader.hasInstance() && ! openOfflineRecording(owner) )
			return;

		String pageUrl = baseUrl() + "/top-sql.html";
		String link    = loginLink("/top-sql.html");
		String token   = LocalWebAccessFilter.getAccessToken();

		JPanel p = new JPanel(new MigLayout("insets 0, wrap 3", "[][grow, fill, 420lp][]"));

		p.add(new JLabel("<html>The web server listens on <b>" + (isNetwork() ? "all network interfaces" : "this computer only")
				+ "</b>, port <b>" + _server.getPort() + "</b>.</html>"), "span 3, wrap 10");

		p.add(new JLabel("Address"));
		p.add(readOnly(pageUrl));
		p.add(copyButton(pageUrl));

		p.add(new JLabel("One-time link"));
		p.add(readOnly(link));
		p.add(copyButton(link));
		p.add(new JLabel("<html><font color='gray'>Logs the browser in directly: works once, within 10 minutes.</font></html>"), "skip 1, span 2, wrap 8");

		p.add(new JLabel("Access token"));
		p.add(readOnly(token));
		p.add(copyButton(token));
		p.add(new JLabel("<html><font color='gray'>For the Address above (the browser asks for it): valid until "
				+ Version.getAppName() + " exits.</font></html>"), "skip 1, span 2, wrap 8");

		if (isNetwork())
			p.add(new JLabel("<html><font color='#b02a37'>Plain HTTP: the token and the data travel unencrypted. Use it only on a network you trust.</font></html>"), "span 3");

		Object[] options = { "Open in Browser Here", "Close" };
		int answer = JOptionPane.showOptionDialog(owner, p, Version.getAppName() + " - Web Server Address and Token",
				JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, options, options[isNetwork() ? 1 : 0]);
		if (answer == 0)
			browse(owner, loginLink("/top-sql.html")); // a new code: the one shown may be copied to another machine
	}

	/** Stop the web server (GUI exit) */
	public static void stopServer()
	{
		if (_server != null)
			_server.stopServer();
		_server = null;
	}

	//-----------------------------------------------------------------------------------
	// Start dialog
	//-----------------------------------------------------------------------------------

	/** Start the web server (the dialog), unless it runs. false = not started (cancelled or failed) */
	private static boolean ensureStarted(Component owner)
	{
		if (_server != null && _server.isRunning())
			return true;

		Configuration tmpConf = Configuration.getInstance(Configuration.USER_TEMP);
		String savedAddress = tmpConf == null ? LISTEN_LOCAL : tmpConf.getProperty(PROPKEY_listenAddress, LISTEN_LOCAL);
		String savedPort    = tmpConf == null ? ""           : tmpConf.getProperty(PROPKEY_port, "");

		JRadioButton local_rb   = new JRadioButton("This computer only (127.0.0.1)", ! LISTEN_NETWORK.equals(savedAddress));
		JRadioButton network_rb = new JRadioButton("All network interfaces (0.0.0.0): other machines can connect", LISTEN_NETWORK.equals(savedAddress));
		ButtonGroup group = new ButtonGroup();
		group.add(local_rb);
		group.add(network_rb);

		JComboBox<String> port_cbx = new JComboBox<>(new String[] { PORT_ANY, "8080", "80" });
		port_cbx.setEditable(true);
		port_cbx.setSelectedItem(StringUtil.hasValue(savedPort) && !"0".equals(savedPort) ? savedPort : PORT_ANY);

		JLabel firewall_lbl = new JLabel(" ");

		// The long texts: a fixed width in the HTML, so Swing knows the wrapped height (else the dialog is cut off at the bottom)
		String w = "<html><body style='width:" + WRAP_WIDTH + "px'>";
		JPanel p = new JPanel(new MigLayout("insets 0, wrap 1", "[]"));
		// SQL Window has no recording (no Top SQL Explorer): only the plan viewers
		String whatRuns = QueryWindow.APP_NAME.equals(Version.getAppName()) ? "The plan viewers run" : "Top SQL Explorer and the plan viewers run";
		p.add(new JLabel(w + whatRuns + " in your web browser, served by "
				+ Version.getAppName() + " itself (no DbxCentral needed).<br>"
				+ "The web server runs until " + Version.getAppName() + " exits.</html>"), "wrap 10");
		p.add(new JLabel("<html><b>Listen on</b></html>"));
		p.add(local_rb, "gapleft 10");
		p.add(network_rb, "gapleft 10");
		p.add(new JLabel(w + "<font color='gray'>For example when " + Version.getAppName()
				+ " runs on a jump host, and the browser on your own PC. Every browser needs the access token.</font></html>"), "gapleft 30, wrap 10");
		p.add(new JLabel("<html><b>Port</b></html>"));
		p.add(port_cbx, "gapleft 10, width 220lp!");
		p.add(firewall_lbl, "gapleft 10, gaptop 8");

		// The firewall hint: when "network" is chosen, and the port changes (checked in the background, it runs OS commands)
		Runnable checkFirewall = () ->
		{
			if ( ! network_rb.isSelected() )
			{
				firewall_lbl.setText(" ");
				return;
			}
			int port = parsePort(port_cbx.getSelectedItem());
			if (port < 0)
			{
				firewall_lbl.setText("<html><font color='#b02a37'>The port must be a number (1-65535), or '" + PORT_ANY + "'.</font></html>");
				return;
			}
			firewall_lbl.setText("<html><font color='gray'>Checking the local firewall...</font></html>");
			new SwingWorker<String, Object>()
			{
				@Override protected String doInBackground() { return firewallHint(port); }
				@Override protected void done()
				{
					// stale answer (the choice changed meanwhile)?
					if ( ! network_rb.isSelected() || parsePort(port_cbx.getSelectedItem()) != port )
						return;
					try { String hint = get(); firewall_lbl.setText(hint.startsWith("<html>") ? w + hint.substring("<html>".length()) : hint); }
					catch (Exception ex) { firewall_lbl.setText(" "); }
					SwingUtilities.getWindowAncestor(firewall_lbl).pack();
				}
			}.execute();
		};
		local_rb  .addActionListener(e -> checkFirewall.run());
		network_rb.addActionListener(e -> checkFirewall.run());
		port_cbx  .addActionListener(e -> checkFirewall.run());
		checkFirewall.run();

		while (true)
		{
			int answer = JOptionPane.showConfirmDialog(owner, p, Version.getAppName() + " - Start the Web Server", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
			if (answer != JOptionPane.OK_OPTION)
				return false;

			int port = parsePort(port_cbx.getSelectedItem());
			if (port < 0)
			{
				JOptionPane.showMessageDialog(owner, "The port must be a number (1-65535), or '" + PORT_ANY + "'.", "Port", JOptionPane.ERROR_MESSAGE);
				continue;
			}
			String address = network_rb.isSelected() ? LISTEN_NETWORK : LISTEN_LOCAL;

			NoGuiManagementServer server = new NoGuiManagementServer();
			Cursor oldCursor = owner == null ? null : owner.getCursor();
			if (owner != null) owner.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
			try
			{
				server.startLocalWebServer(address, port);
			}
			catch (Exception ex)
			{
				_logger.warn("Could not start the local web server: " + ex.getMessage());
				JOptionPane.showMessageDialog(owner, "<html>The web server could not be started:<br><br>" + StringUtil.toHtmlStringExceptNl(ex.getMessage()) + "</html>",
						"Start the Web Server", JOptionPane.ERROR_MESSAGE);
				continue; // the dialog again: choose another port
			}
			finally
			{
				if (owner != null) owner.setCursor(oldCursor);
			}

			_server = server;
			if (tmpConf != null)
			{
				tmpConf.setProperty(PROPKEY_listenAddress, address);
				tmpConf.setProperty(PROPKEY_port,          port);
				tmpConf.save();
			}
			return true;
		}
	}

	/** "Any free port..." = 0; a number 1-65535; otherwise -1 */
	private static int parsePort(Object item)
	{
		String s = item == null ? "" : item.toString().trim();
		if (s.isEmpty() || PORT_ANY.equals(s))
			return 0;
		try
		{
			int port = Integer.parseInt(s);
			return (port >= 1 && port <= 65535) ? port : -1;
		}
		catch (NumberFormatException ex)
		{
			return -1;
		}
	}

	//-----------------------------------------------------------------------------------
	// Firewall hint (only a hint: network firewalls can't be seen from here; never changes any setting)
	//-----------------------------------------------------------------------------------

	/** HTML text for the start dialog: does the local firewall seem to let other machines in on this port? */
	private static String firewallHint(int port)
	{
		String portText = port == 0 ? "the chosen port (8900 or above)" : "TCP port " + port;
		String ruleCmd  = "netsh advfirewall firewall add rule name=\"" + Version.getAppName() + " web\" dir=in action=allow protocol=TCP localport=" + (port == 0 ? "8900" : port);
		try
		{
			if (System.getProperty("os.name", "").startsWith("Windows"))
			{
				// PowerShell objects, not netsh text: netsh's output is in the Windows display language
				String ps = ""
					+ "$ErrorActionPreference='SilentlyContinue'\n"
					+ "'PROFILES=' + ((Get-NetFirewallProfile -PolicyStore ActiveStore | Where-Object { $_.Enabled -eq 'True' } | ForEach-Object { $_.Name }) -join ',')\n"
					+ "$ids=@{}; Get-NetFirewallRule -PolicyStore ActiveStore -Direction Inbound -Enabled True -Action Allow | ForEach-Object { $ids[$_.InstanceID]=1 }\n"
					+ "$ports=@{}; Get-NetFirewallPortFilter -PolicyStore ActiveStore -All -ErrorVariable pfErr | Where-Object { $ids.ContainsKey($_.InstanceID) -and ($_.Protocol -eq 'TCP' -or $_.Protocol -eq 'Any') } | ForEach-Object { $ports[$_.InstanceID]=(@($_.LocalPort) -join ',') }\n"
					+ "Get-NetFirewallApplicationFilter -PolicyStore ActiveStore -All | Where-Object { $ports.ContainsKey($_.InstanceID) } | ForEach-Object { 'RULE=' + $ports[$_.InstanceID] + '|' + $_.Program }\n"
					+ "'PARTIAL=' + ($pfErr.Count -gt 0)\n"; // a normal user may not read all rules ("Access is denied")
				List<String> lines = runCommand("powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand",
						Base64.getEncoder().encodeToString(ps.getBytes(StandardCharsets.UTF_16LE)));

				String profiles = null;
				boolean partial = false;     // not all rules could be read
				boolean portAllowed = false; // a rule for this port (any program, or this Java)
				boolean javaAllowed = false; // a rule for this Java, all ports
				String java = ProcessHandle.current().info().command().orElse("");
				for (String line : lines)
				{
					if (line.startsWith("PROFILES="))
						profiles = line.substring("PROFILES=".length()).trim();
					if (line.startsWith("PARTIAL="))
						partial = "True".equalsIgnoreCase(line.substring("PARTIAL=".length()).trim());
					if (line.startsWith("RULE=") && line.contains("|"))
					{
						String  ports    = line.substring("RULE=".length(), line.indexOf('|')).trim();
						String  program  = line.substring(line.indexOf('|') + 1).trim();
						boolean anyPort  = "Any".equalsIgnoreCase(ports);
						boolean anyProg  = "Any".equalsIgnoreCase(program);
						boolean thisJava = sameJavaDir(program, java);
						if ( ! anyPort && port != 0 && portMatches(ports, port) && (anyProg || thisJava) )
							portAllowed = true;
						if ( anyPort && thisJava )
							javaAllowed = true;
					}
				}
				if (profiles == null)
					return " "; // PowerShell said nothing: no hint
				if (profiles.isEmpty())
					return "<html><font color='gray'>The Windows Firewall is off on this machine.</font></html>";
				if (portAllowed)
					return "<html><font color='green'>The Windows Firewall has an inbound rule that allows " + portText + ".</font></html>";
				if (javaAllowed)
					return "<html><font color='green'>The Windows Firewall has an inbound rule that allows this Java (" + StringUtil.toHtmlStringExceptNl(java) + ") on all ports.</font></html>";
				if (partial)
					return "<html><font color='#9a6700'>The Windows Firewall is on (" + profiles + "). Not all its rules can be read without administrator rights, so it is not known whether " + portText + " is allowed.<br>"
							+ "If other machines can't connect, an administrator can allow it with:<br>"
							+ "<code>" + StringUtil.toHtmlStringExceptNl(ruleCmd) + "</code></font></html>";
				return "<html><font color='#9a6700'>The Windows Firewall is on (" + profiles + ") and no inbound rule allows " + portText + ": other machines may not reach it.<br>"
						+ "Windows may ask itself when the server starts. Or an administrator can allow it with:<br>"
						+ "<code>" + StringUtil.toHtmlStringExceptNl(ruleCmd) + "</code></font></html>";
			}
			else
			{
				// firewalld (RHEL, ...): only when the command is there and the firewall runs
				List<String> state = runCommand("firewall-cmd", "--state");
				if ( ! state.isEmpty() && "running".equals(state.get(0).trim()) )
				{
					List<String> ports = runCommand("firewall-cmd", "--list-ports");
					String all = String.join(" ", ports);
					if (port != 0 && (" " + all + " ").contains(" " + port + "/tcp "))
						return "<html><font color='green'>firewalld is running and allows " + portText + ".</font></html>";
					return "<html><font color='#9a6700'>firewalld is running and does not list " + portText + ": other machines may not reach it.<br>"
							+ "An administrator can allow it with: <code>firewall-cmd --add-port=" + (port == 0 ? 8900 : port) + "/tcp</code></font></html>";
				}
				// ufw (Ubuntu, ...): 'ufw status' usually needs root; no answer = no hint
				List<String> ufw = runCommand("ufw", "status");
				if ( ! ufw.isEmpty() && ufw.get(0).contains("active") && !ufw.get(0).contains("inactive") )
				{
					boolean allowed = port != 0 && ufw.stream().anyMatch(l -> l.trim().startsWith(port + "/tcp") || l.trim().startsWith(port + " "));
					if (allowed)
						return "<html><font color='green'>ufw is active and allows " + portText + ".</font></html>";
					return "<html><font color='#9a6700'>ufw is active and does not list " + portText + ": other machines may not reach it.<br>"
							+ "An administrator can allow it with: <code>ufw allow " + (port == 0 ? 8900 : port) + "/tcp</code></font></html>";
				}
				return " ";
			}
		}
		catch (Exception ex)
		{
			_logger.debug("Firewall check failed: " + ex.getMessage());
			return " ";
		}
	}

	/** Is the port in a firewall rule's port list: "Any", "8900", "8000-9000", "80,443,8900" */
	private static boolean portMatches(String ports, int port)
	{
		for (String part : ports.split(","))
		{
			part = part.trim();
			if (part.equalsIgnoreCase("Any"))
				return true;
			try
			{
				int dash = part.indexOf('-');
				if (dash > 0)
				{
					if (port >= Integer.parseInt(part.substring(0, dash).trim()) && port <= Integer.parseInt(part.substring(dash + 1).trim()))
						return true;
				}
				else if (Integer.parseInt(part) == port)
				{
					return true;
				}
			}
			catch (NumberFormatException ignore) { } // "RPC", "IPHTTPSIn", ...
		}
		return false;
	}

	/** A rule for this java(w).exe: same folder (java.exe and javaw.exe are both there) */
	private static boolean sameJavaDir(String program, String java)
	{
		if (StringUtil.isNullOrBlank(program) || StringUtil.isNullOrBlank(java))
			return false;
		File p = new File(program);
		File j = new File(java);
		return p.getName().toLowerCase().startsWith("java") && p.getParentFile() != null && j.getParentFile() != null
				&& p.getParentFile().getAbsolutePath().equalsIgnoreCase(j.getParentFile().getAbsolutePath());
	}

	/** Run a command (max 20 seconds), its output lines; empty when it can't be run */
	private static List<String> runCommand(String... cmd)
	{
		List<String> lines = new ArrayList<>();
		try
		{
			Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
			p.getOutputStream().close();
			try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)))
			{
				String line;
				while ((line = r.readLine()) != null)
					lines.add(line);
			}
			if ( ! p.waitFor(20, TimeUnit.SECONDS) )
				p.destroyForcibly();
		}
		catch (Exception ex)
		{
			lines.clear(); // command not there
		}
		return lines;
	}

	//-----------------------------------------------------------------------------------
	// Small helpers
	//-----------------------------------------------------------------------------------

	private static boolean isNetwork()
	{
		return _server != null && LISTEN_NETWORK.equals(_server.getListenerHost());
	}

	/** http://localhost:port, or http://<this host>:port when it listens on the network */
	private static String baseUrl()
	{
		String host = "localhost";
		if (isNetwork())
		{
			// The machine's name; the full name only when it really is this machine's (the reverse lookup may
			// give another name of the same IP, e.g. Docker Desktop's 'host.docker.internal' from the hosts file)
			String shortName = StringUtil.getHostname();
			String fullName  = StringUtil.getHostnameWithDomain();
			host = shortName;
			if (shortName != null && fullName != null && fullName.toLowerCase().startsWith(shortName.toLowerCase() + "."))
				host = fullName;
			if (StringUtil.isNullOrBlank(host))
				host = "localhost";
		}
		return "http://" + host + ":" + _server.getPort();
	}

	/** A one-time link that logs the browser in and goes to the page */
	private static String loginLink(String page)
	{
		try
		{
			return baseUrl() + "/local-login?t=" + LocalWebAccessFilter.newLoginCode() + "&next=" + URLEncoder.encode(page, "UTF-8");
		}
		catch (Exception ex)
		{
			return baseUrl() + page;
		}
	}

	private static void browse(Component owner, String url)
	{
		try
		{
			if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))
			{
				Desktop.getDesktop().browse(new URI(url));
				return;
			}
		}
		catch (Exception ex)
		{
			_logger.warn("Could not open the web browser: " + ex.getMessage());
		}
		// No desktop browser (for example over X11): the user opens it
		showAddressAndToken(owner);
	}

	private static JTextField readOnly(String text)
	{
		JTextField f = new JTextField(text);
		f.setEditable(false);
		f.setCaretPosition(0);
		return f;
	}

	private static JButton copyButton(String text)
	{
		JButton b = new JButton("Copy");
		b.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null));
		return b;
	}
}

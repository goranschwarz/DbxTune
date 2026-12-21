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
 * the Free Software Foundation, version 3 of the License.
 * 
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.central;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.net.InetAddress;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Properties;

import java.util.EnumSet;

import javax.servlet.DispatcherType;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;

import com.dbxtune.central.controllers.DbxTuneConfServlet;
import com.dbxtune.central.controllers.MandatoryLoginFilter;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.CommandLineParser;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.mail.HtmlEmail;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.eclipse.jetty.server.CustomRequestLog;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.RequestLog.Writer;
import org.eclipse.jetty.server.RequestLogWriter;
import org.eclipse.jetty.server.SecureRequestCustomizer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.webapp.WebAppContext;

import com.dbxtune.AppDir;
import com.dbxtune.CounterController;
import com.dbxtune.DbxTune;
import com.dbxtune.NormalExitException;
import com.dbxtune.Version;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.writers.AlarmWriterToMail;
import com.dbxtune.central.check.ReceiverAlarmCheck;
import com.dbxtune.central.cleanup.CentralDailyReportSender;
import com.dbxtune.central.cleanup.CentralH2Defrag;
import com.dbxtune.central.cleanup.CentralPcsDropEmptyColumns;
import com.dbxtune.central.cleanup.CentralPcsJdbcCleaner;
import com.dbxtune.central.cleanup.DataDirectoryCleaner;
import com.dbxtune.central.cleanup.DsrPriorityFileWriter;
import com.dbxtune.central.lmetrics.LocalMetricsCollectorThread;
import com.dbxtune.central.lmetrics.LocalMetricsCounterController;
import com.dbxtune.central.lmetrics.LocalMetricsSpool;
import com.dbxtune.central.pcs.CentralPcsDirectoryReceiver;
import com.dbxtune.central.pcs.CentralPcsWriterHandler;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.CentralPersistWriterJdbc;
import com.dbxtune.central.pcs.CentralPersistWriterJdbc.H2ShutdownType;
import com.dbxtune.central.pcs.ICentralPersistWriter;
import com.dbxtune.central.pcs.H2CentralDbAutoUpgrade;
import com.dbxtune.central.pcs.DbxCentralRealm;
import com.dbxtune.central.pcs.H2WriterStatCronTask;
import com.dbxtune.check.CheckForUpdates;
import com.dbxtune.check.CheckForUpdatesDbxCentral;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.os.CmOsMeminfo;
import com.dbxtune.cm.os.CmOsUptime;
import com.dbxtune.cm.os.CmOsVmstat;
import com.dbxtune.gui.GuiLogAppender;
import com.dbxtune.gui.Log4jTableModel;
import com.dbxtune.pcs.PersistContainer;
import com.dbxtune.pcs.PersistReader;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.senders.MailHelper;
import com.dbxtune.pcs.report.senders.ReportSenderToMail;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.CronUtils;
import com.dbxtune.utils.DbxEnvironment;
import com.dbxtune.utils.Debug;
import com.dbxtune.utils.FileUtils;
import com.dbxtune.utils.JavaUtils;
import com.dbxtune.utils.Log4jUtils;
import com.dbxtune.utils.Logging;
import com.dbxtune.utils.Memory;
import com.dbxtune.utils.NetUtils;
import com.dbxtune.utils.PlatformUtils;
import com.dbxtune.utils.ShutdownHandler;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;

import it.sauronsoftware.cron4j.Scheduler;

public class DbxTuneCentral
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, restartRequired = true, desc = "Start H2's TCP server for DbxCentral's database (so other programs can read it while DbxCentral runs).")
	public static final String  PROPKEY_h2TcpStartServer = "h2.tcp.startServer";
	public static final boolean DEFAULT_h2TcpStartServer = true;

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, restartRequired = true, desc = "Start H2's web console for DbxCentral's database.")
	public static final String  PROPKEY_h2WebStartServer = "h2.web.startServer";
	public static final boolean DEFAULT_h2WebStartServer = true;

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, restartRequired = true, desc = "Start H2's PostgreSQL protocol server for DbxCentral's database.")
	public static final String  PROPKEY_h2PgStartServer  = "h2.pg.startServer";
	public static final boolean DEFAULT_h2PgStartServer  = true;

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, restartRequired = true, desc = "First port tried for H2's TCP server; the next free port is used if it is taken.")
	public static final String  PROPKEY_h2TcpPort = "h2.tcp.port";
	public static final int     DEFAULT_h2TcpPort = 9092;

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, restartRequired = true, desc = "First port tried for H2's web console; the next free port is used if it is taken.")
	public static final String  PROPKEY_h2WebPort = "h2.web.port";
	public static final int     DEFAULT_h2WebPort = 8082;

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, restartRequired = true, desc = "First port tried for H2's PostgreSQL protocol server; the next free port is used if it is taken.")
	public static final String  PROPKEY_h2PgPort  = "h2.pg.port";
	public static final int     DEFAULT_h2PgPort  = 5435;

	@PropDoc(tools = "central", restartRequired = true, desc = "DbxCentral's web server port (HTTP) on Linux/Unix. The collectors send their samples to this port too.")
	public static final String  PROPKEY_WEB_PORT = "DbxTuneCentral.web.http.port";
	public static final int     DEFAULT_WEB_PORT = 8080;

	@PropDoc(tools = "central", restartRequired = true, desc = "DbxCentral's web server port for HTTPS on Linux/Unix (used when a certificate is configured).")
	public static final String  PROPKEY_WEB_SSL_PORT = "DbxTuneCentral.web.https.port";
	public static final int     DEFAULT_WEB_SSL_PORT = 8443;

	// to implement a static method to get port numbers, based on what OS we are on
	@PropDoc(tools = "central", restartRequired = true, desc = "DbxCentral's web server port (HTTP) on Windows. The collectors send their samples to this port too.")
	public static final String  PROPKEY_WEB_PORT_WINDOWS = "DbxTuneCentral.web.http.port.windows";
	public static final int     DEFAULT_WEB_PORT_WINDOWS = 80;

	@PropDoc(tools = "central", restartRequired = true, desc = "DbxCentral's web server port for HTTPS on Windows (used when a certificate is configured).")
	public static final String  PROPKEY_WEB_SSL_PORT_WINDOWS = "DbxTuneCentral.web.https.port.windows";
	public static final int     DEFAULT_WEB_SSL_PORT_WINDOWS = 443;

	@PropDoc(tools = "central", desc = "Reverse proxies / load balancers in front of DbxCentral (IPs or ranges like 10.104.0.0/24, comma separated) whose `X-Forwarded-For` header is trusted, so the real client IP is used (MCP usage log, MCP token 'last used from', `DbxTuneCentral.mcp.allowedHosts`). The client is the right-most address in the header that is not a trusted proxy. Localhost is always trusted. Empty = only localhost.")
	public static final String  PROPKEY_web_trustedProxies = "DbxTuneCentral.web.trustedProxies";
	public static final String  DEFAULT_web_trustedProxies = "";

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, unit = "ms", desc = "At shutdown: how long to wait for the database to close cleanly. A database that is not closed cleanly can take hours to open at the next start.")
	public static final String  PROPKEY_shutdown_maxWaitTime = "DbxTuneCentral.shutdown.maxWaitTime";
	public static final int     DEFAULT_shutdown_maxWaitTime = 180*1000; // 180 sec (2.5 minutes) -- if it goes down "ugly" if **WILL** take several hours to come up "clean"

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, desc = "Collect metrics of the DbxCentral machine itself (CPU, memory, disk: the host monitor Counter Models).")
	public static final String  PROPKEY_startLocalMetricsCollector = "DbxTuneCentral.start.localMetricsCollector";
	public static final boolean DEFAULT_startLocalMetricsCollector = true;
	
	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, desc = "Write a log file of all web requests (DbxCentral.web.request.<date>.log).")
	public static final String  PROPKEY_web_createRequestLog = "DbxTuneCentral.web.createRequestLog";
	public static final boolean DEFAULT_web_createRequestLog = true;

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, unit = "days", desc = "How many days the web request log files are kept.")
	public static final String  PROPKEY_web_createRequestLog_retainDays = "DbxTuneCentral.web.createRequestLog.retainDays";
	public static final int     DEFAULT_web_createRequestLog_retainDays = 7;

	@PropDoc(level = PropDoc.Level.ADVANCED, sensitive = true, restartRequired = true, desc = "Token for the management REST API (`Authorization` header). Empty = a random token is generated at each start (written to the info file).")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_auth_token = "DbxCentral.management.http.auth.token";
	public static final String  DEFAULT_NOGUI_MANAGEMENT_http_auth_token = "";

	@PropDoc(level = PropDoc.Level.INTERNAL, sensitive = true, desc = "Set by DbxCentral at startup (system property): the expected `Basic` value of the management REST API `Authorization` header. Do not set it.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_auth_Basic = "DbxCentral.management.http.auth.basic";
	public static final String  DEFAULT_NOGUI_MANAGEMENT_http_auth_Basic = "";

	@PropDoc(level = PropDoc.Level.INTERNAL, sensitive = true, desc = "Set by DbxCentral at startup (system property): the expected `Bearer` value of the management REST API `Authorization` header. Do not set it.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_auth_Bearer = "DbxCentral.management.http.auth.bearer";
	public static final String  DEFAULT_NOGUI_MANAGEMENT_http_auth_Bearer = "";
	
	/** Kill switch: the admin "SQL Query Tool" (/admin/sql.html), which sends SQL to the monitored DBMS via its Collector */
	@PropDoc(tools = "central", desc = "Allow the admin 'SQL Query Tool' (/admin/sql.html), which sends SQL to a monitored DBMS through its collector. false = turned off for everybody.")
	public static final String  PROPKEY_admin_sqlQueryTool_enabled   = "DbxTuneCentral.admin.sqlQueryTool.enabled";
	public static final boolean DEFAULT_admin_sqlQueryTool_enabled   = true;

	/** SQL Query Tool: servers it can NOT be used for. A comma separated list of regular expressions for the server name (they are still listed, but marked as disabled) */
	@PropDoc(tools = "central", desc = "SQL Query Tool: servers it can NOT be used for. A comma separated list of regular expressions for the server name (they are listed, but disabled).")
	public static final String  PROPKEY_admin_sqlQueryTool_disabledServers = "DbxTuneCentral.admin.sqlQueryTool.disabledServers";
	public static final String  DEFAULT_admin_sqlQueryTool_disabledServers = "";

	/** Kill switch: the H2 Console inside DbxCentral's web server (/admin/h2console/), needs a restart of DbxCentral */
	@PropDoc(tools = "central", restartRequired = true, desc = "Allow the H2 Console in DbxCentral's web server (/admin/h2console/, admins only).")
	public static final String  PROPKEY_admin_h2Console_enabled      = "DbxTuneCentral.admin.h2Console.enabled";
	public static final boolean DEFAULT_admin_h2Console_enabled      = true;

	@PropDoc(tools = "central", restartRequired = true, desc = "Everybody must log in: all pages and APIs are blocked for a user that is not logged in, except the login page, OAuth, the health check and the collectors' receiver (see `DbxTuneCentral.login.whitelist.extra`).")
	public static final String  PROPKEY_login_mandatory              = "DbxTuneCentral.login.mandatory";
	public static final boolean DEFAULT_login_mandatory              = false;

	@PropDoc(tools = "central", restartRequired = true, desc = "When login is mandatory: more URL paths (prefixes, comma separated) that are open without a login, for example `/my/custom/api`.")
	public static final String  PROPKEY_login_whitelist_extra        = "DbxTuneCentral.login.whitelist.extra";
	public static final String  DEFAULT_login_whitelist_extra        = "";

	@PropDoc(tools = "central", desc = "Mail address(es) that get a mail when a new account asks for access (comma separated). Empty = all admins that have a mail address.")
	public static final String  PROPKEY_login_newAccount_notifyEmail   = "DbxTuneCentral.login.newAccount.notifyEmail";
	public static final String  DEFAULT_login_newAccount_notifyEmail   = "";

	@PropDoc(tools = "central", desc = "Must an admin approve a new account (self registered or from OAuth) before it can log in? `true`, `false` (approved at once, role USER), or `-1` = the same as `DbxTuneCentral.login.mandatory`.")
	public static final String  PROPKEY_login_newAccount_requireApproval = "DbxTuneCentral.login.newAccount.requireApproval";
	// -1 = inherit from login.mandatory; true = always require approval; false = auto-approve
	public static final String  DEFAULT_login_newAccount_requireApproval = "-1";

	/** Returns true if new accounts must be approved by an admin before they can log in. */
	public static boolean isNewAccountRequireApproval()
	{
		Configuration cfg = Configuration.getCombinedConfiguration();
		String raw = cfg.getProperty(PROPKEY_login_newAccount_requireApproval, DEFAULT_login_newAccount_requireApproval).trim();
		if ("-1".equals(raw))
			return cfg.getBooleanProperty(PROPKEY_login_mandatory, DEFAULT_login_mandatory);
		return Boolean.parseBoolean(raw);
	}


//	public static String getAppName()           { return "DbxTuneCentral"; }
	public static String getAppHomeEnvName()    { return "DBXTUNE_HOME"; }
	public static String getAppSaveDirEnvName() { return "DBXTUNE_SAVE_DIR"; }

	private static org.h2.tools.Server _h2TcpServer = null;
	private static org.h2.tools.Server _h2WebServer = null;
	private static org.h2.tools.Server _h2PgServer  = null;

	/** Returns the TCP port of DbxCentral's embedded H2 TCP server, or -1 if it is not running. */
	public static int getH2TcpPort()
	{
		return (_h2TcpServer != null && _h2TcpServer.isRunning(false)) ? _h2TcpServer.getPort() : -1;
	}
	
    private static Server _server = null;

    private static String _logFilename = null;
    private static String _cfgFilename = null;

	/** Auth Token. null if not started */
	private static String _authorizationToken = null;
    
    private static Scheduler _scheduler = null;

//	public static void main(String[] args) 
//	{
//		SpringApplication.run(DbxTuneCentralApplication.class, args);
//	}

	/**
	 * Print command line options.
	 * @param options
	 */
	public static void printHelp(Options options, String errorStr)
	{
		PrintWriter pw = new PrintWriter(System.out);

		if (errorStr != null)
		{
			pw.println();
			pw.println(errorStr);
			pw.println();
		}

		pw.println("usage: " + Version.getAppName() + " [-h] [-v] [-x]");
		pw.println("              [-C <cfgfile>] [-L <logfile>] [-H <dirname>] [-R <dirname>] [-D <key=val>]");
		pw.println("  ");
		pw.println("options:");
		pw.println("  -h,--help                 Usage information.");
		pw.println("  -v,--version              Display " + Version.getAppName() + " and JVM Version.");
		pw.println("  -x,--debug <dbg1,dbg2>    Debug options: a comma separated string");
		pw.println("                            To get available option, do -x list");
		pw.println("  -a,--createAppDir         Create application dir (~/.dbxtune) and exit.");
		pw.println("  ");
		pw.println("  -C,--config  <filename>   System Config file.");
		pw.println("  -L,--logfile <filename>   Name of the logfile where application logging is saved.");
		pw.println("  -H,--homedir <dirname>    HOME Directory, where all personal files are stored.");
		pw.println("  -R,--savedir <dirname>    DBXTUNE_SAVE_DIR, where H2 Database recordings are stored.");
		pw.println("  -D,--javaSystemProp <k=v> set Java System Property, same as java -Dkey=value");
		pw.println("  ");
		pw.flush();

//		pw.println("usage: " + Version.getAppName() + " [-C <cfgFile>] [-c <cfgFile>] [-t <filename>] [-h] [-v] ");
//		pw.println("              [-U <user>]   [-P <passwd>]    [-S <server>]");
//		pw.println("              [-u <ssUser>] [-p <sshPasswd>] [-s <sshHostname>] ");
//		pw.println("              [-L <logfile>] [-H <dirname>] [-R <dirname>] [-D <key=val>]");
//		pw.println("              [-n <cfgFile|cmNames>] [-r] [-l] [-i <seconds>] [-f <hours>]");
//		pw.println("              [-d <dbname>] [-T <H2|ASE|ASE>] ");
//		pw.println("  ");
//		pw.println("options:");
//		pw.println("  -C,--config <cfgName>     System Config file");
//		pw.println("  -c,--userConfig <cfgName> User Config file, overrides values in System cfg.");
//		pw.println("  -t,--tmpConfig <filename> Config file where temporary stuff are stored.");
//		pw.println("  -h,--help                 Usage information.");
//		pw.println("  -v,--version              Display " + Version.getAppName() + " and JVM Version.");
//		pw.println("  -x,--debug <dbg1,dbg2>    Debug options: a comma separated string");
//		pw.println("                            To get available option, do -x list");
//		pw.println("  ");
//		pw.println("  -U,--user <user>          Username when connecting to server.");
//		pw.println("  -P,--passwd <passwd>      Password when connecting to server. null=noPasswd");
//		pw.println("  -S,--server <server>      Server to connect to.");
//		pw.println("  ");
//		pw.println("  -u,--sshUser <user>       SSH Username, used by Host Monitoring subsystem.");
//		pw.println("  -p,--sshPasswd <passwd>   SSH Password, used by Host Monitoring subsystem.");
//		pw.println("  -s,--sshServer <host>     SSH Hostname, used by Host Monitoring subsystem.");
//		pw.println("  ");
//		pw.println("  -L,--logfile <filename>   Name of the logfile where application logging is saved.");
//		pw.println("  -H,--homedir <dirname>    HOME Directory, where all personal files are stored.");
//		pw.println("  -R,--savedir <dirname>    DBXTUNE_SAVE_DIR, where H2 Database recordings are stored.");
//		pw.println("  -D,--javaSystemProp <k=v> set Java System Property, same as java -Dkey=value");
//		pw.println("  ");
//		pw.println("  Switches for offline mode:");
//		pw.println("  -n,--noGui <cfgFile|cmNames> Do not start with GUI.");
//		pw.println("                            instead collect counters to a database.");
//		pw.println("                            cfgFile = <a config file for offline sample>");
//		pw.println("                                      which can be generated with the wizard.");
//		pw.println("                            cmNames = <small|medium|large|all>.");
//		pw.println("                                      or a comma separated list on CMNames.");
//		pw.println("                            You can also combine a template and add/remove cm's.");
//		pw.println("                            Example: -n medium,-CmDeviceIo,+CmSpinlockSum");
//		pw.println("  -r,--reconfigure          If the monitored ASE is not properly configured,");
//		pw.println("                            then try to configure it using predefined values.");
//		pw.println("  -l,--listcm               List cm's that can be used in '-n' switch.");
//		pw.println("  -i,--interval <seconds>   sample Interval, time between samples.");
//		pw.println("  -e,--enable   <hh[:mm]>   enable/start the recording at Hour(00-23) Minute(00-59)");
//		pw.println("  -f,--finish   <hh[:mm]>   shutdown/stop the no-gui service after # hours.");
//		pw.println("  -T,--dbtype <H2|ASE|ASA>  type of database to use as offline store.");
//		pw.println("  -d,--dbname <connSpec>    Connection specification to store offline data.");
//		pw.println("                            Depends on -T, see below for more info.");
//		pw.println("");
//		pw.println("If you specify '-T and -d':");
//		pw.println("  -T H2  -d h2dbfile|default");
//		pw.println("  -T ASE -d hostname:port:dbname:user:passwd");
//		pw.println("  -T ASA -d hostname:port:dbname:user:passwd");
//		pw.println("  Default connection specifications for different dbtypes:");
//		pw.println("     H2:  'h2dbfile' file is mandatory.");
//		pw.println("          Use: -d default, will set h2dbfile to '${<DBXTUNE>_SAVE_DIR}/${SERVERNAME}_${DATE}'");
//		pw.println("     ASE: 'hostname:port:dbname:user:passwd' is all mandatory.");
//		pw.println("     ASA: port=2638, dbname='', user='DBA', passwd='SQL'");
//		pw.println("  If only '-d' is given, the default value for '-T' is 'H2'.");
//		pw.println("");
//		pw.flush();
	}

	/**
	 * Build the options parser. Has to be synchronized because of the way
	 * Options are constructed.
	 *
	 * @return an options parser.
	 */
	public static synchronized Options buildCommandLineOptions()
	{
		Options options = new Options();

		// create the Options
		options.addOption( Option.builder("C").longOpt("config"        ).hasArg(true ).build() );
//		options.addOption( Option.builder("c").longOpt("userConfig"    ).hasArg(true ).build() );
//		options.addOption( Option.builder("t").longOpt("tmpConfig"     ).hasArg(true ).build() );
		options.addOption( Option.builder("h").longOpt("help"          ).hasArg(false).build() );
		options.addOption( Option.builder("v").longOpt("version"       ).hasArg(false).build() );
		options.addOption( Option.builder("x").longOpt("debug"         ).hasArg(true ).build() );

		options.addOption( Option.builder("a").longOpt("createAppDir"  ).hasArg(false).build() );

//		options.addOption( Option.builder("U").longOpt("user"          ).hasArg(true ).build() );
//		options.addOption( Option.builder("P").longOpt("passwd"        ).hasArg(true ).build() );
//		options.addOption( Option.builder("S").longOpt("server"        ).hasArg(true ).build() );
//
//		options.addOption( Option.builder("u").longOpt("sshUser"       ).hasArg(true ).build() );
//		options.addOption( Option.builder("p").longOpt("sshPasswd"     ).hasArg(true ).build() );
//		options.addOption( Option.builder("s").longOpt("sshServer"     ).hasArg(true ).build() );

		options.addOption( Option.builder("L").longOpt("logfile"       ).hasArg(true ).build() );
		options.addOption( Option.builder("H").longOpt("homedir"       ).hasArg(true ).build() );
		options.addOption( Option.builder("R").longOpt("savedir"       ).hasArg(true ).build() );
		options.addOption( Option.builder("D").longOpt("javaSystemProp").hasArgs().valueSeparator('=').build() ); // NOTE the hasArgs() instead of hasArg() *** the 's' at the end of hasArg<s>() does the trick...

//		options.addOption( Option.builder("n").longOpt("noGui"         ).hasArg(true ).build() );
//		options.addOption( Option.builder("r").longOpt("reconfigure"   ).hasArg(false).build() );
//		options.addOption( Option.builder("l").longOpt("listcm"        ).hasArg(false).build() );
//		options.addOption( Option.builder("i").longOpt("interval"      ).hasArg(true ).build() );
//		options.addOption( Option.builder("T").longOpt("dbtype"        ).hasArg(true ).build() );
//		options.addOption( Option.builder("d").longOpt("dbname"        ).hasArg(true ).build() );
//		options.addOption( Option.builder("f").longOpt("finish"        ).hasArg(true ).build() );
//		options.addOption( Option.builder("e").longOpt("enable"        ).hasArg(true ).build() );

		return options;
	}


	//---------------------------------------------------
	// Command Line Parsing
	//---------------------------------------------------
	public static CommandLine parseCommandLine(String[] args, Options options)
	throws ParseException
	{
		// create the command line parser
		CommandLineParser parser = new DefaultParser();

		// parse the command line arguments
		CommandLine cmd = parser.parse( options, args );

		if (_logger.isDebugEnabled())
		{
			for (Iterator<Option> it=cmd.iterator(); it.hasNext();)
			{
				Option opt = it.next();
				_logger.debug("parseCommandLine: swith='" + opt.getOpt() + "', value='" + opt.getValue() + "'.");
			}
		}

		return cmd;
	}

	public static String getConfigFileName()  { return "dbxTuneCentral.properties"; }
//	public static String getConfigFileName()  { return "conf" + File.separatorChar + "dbxTuneCentral.properties"; }

	public static void init(CommandLine cmd)
	throws Exception
	{
		// Create store dir if it did not exists.
		List<String> crAppDirLog = AppDir.checkCreateAppDir( null, System.out, cmd );

		
		final String CONFIG_FILE_NAME      = System.getProperty(DbxEnvironment.CONFIG_FILE_NAME, getConfigFileName());

		final String APP_HOME              = System.getProperty(getAppHomeEnvName());

		String defaultPropsFile = (APP_HOME != null) ? APP_HOME + File.separator + CONFIG_FILE_NAME : CONFIG_FILE_NAME;

		String propFile = cmd.getOptionValue("config", defaultPropsFile);

		if ( cmd.hasOption("homedir") )
			System.setProperty("user.home", cmd.getOptionValue("homedir"));

		if ( cmd.hasOption("savedir") )
			System.setProperty("DBXTUNE_SAVE_DIR", cmd.getOptionValue("savedir"));
		
		// Take all Environment variables and add them as System Properties
		// But: Do NOT overwrite already set System Properties with Environment variables
		StringUtil.setEnvironmentVariablesToSystemProperties(false, false);  

		//-------------------------------
		// Set system properties
		//-------------------------------
		if (cmd.hasOption('D'))
		{
			Properties javaProps = cmd.getOptionProperties("D");

			for (String key : javaProps.stringPropertyNames())
			{
				String val = javaProps.getProperty(key);
				System.setProperty(key, val);

				boolean debug = true;
				if (debug)
					System.out.println("   SETTING SYSTEM PROPERTY: key=|" + key + "|, val=|" + val + "|.");
			}
		}
		
		// Should we set this to headless... so that we throws "headless exception" if accessing GUI parts
		System.setProperty("java.awt.headless", "true");

		
		// Check if we have a specific LOG filename before we initialize the logger...
		String logFilename = null;
		if (cmd.hasOption('L'))
		{
			String opt = cmd.getOptionValue('L');
			logFilename = opt;
		}
		else
		{
			logFilename = getAppLogDir() + File.separatorChar + "log" + File.separatorChar + Version.getAppName() + ".log";
		}
		_logFilename = logFilename;

//System.setProperty("log.console.debug", "true");
		// Initialize the log file
//		String propFile = null;
		Logging.init(null, propFile, logFilename);

		// Set log levels that was saved from the Web UI (Admin -> Log Levels), and remember where to save them
		// NOTE: The file is created the first time something is saved (hence: only load it if it exists)
		File logLevelSaveFile = new File(getAppConfDir() + File.separatorChar + "DbxCentral.save.conf");
		Configuration logLevelSaveCfg = new Configuration();
		logLevelSaveCfg.setConfName("DBXC_SAVE");
		if (logLevelSaveFile.exists())
			logLevelSaveCfg.load(logLevelSaveFile.getAbsolutePath());
		else
			logLevelSaveCfg.setFilename(logLevelSaveFile.getAbsolutePath());
		logLevelSaveCfg.setSaveEnable(true);
		Log4jUtils.initSavedLogLevels(logLevelSaveCfg);

		// Always register the "gui" LogAppender, which will also send errors to 'dbxtune.com'
		// Calling this would make GuiLogAppender, to register itself in log4j.
		GuiLogAppender.getInstance();

		// Keep only WARN/ERROR (like the Collectors in NO-GUI mode), otherwise INFO messages push the errors out of the list (MCP: get_errors)
		Log4jTableModel logTm = GuiLogAppender.getTableModel();
		if (logTm != null)
		{
			logTm.setMaxRecords(1000);
			logTm.setNoGuiMode(true);
		}

		// Print out the memory configuration
		// And the JVM info
		_logger.info("Starting " + Version.getAppName() + ", version " + Version.getVersionStr() + ", build " + Version.getBuildStr());
//		_logger.info("GUI mode " + _gui);
		_logger.info("Debug Options enabled: " + Debug.getDebugsString());

		_logger.info("Using Java Runtime Environment Version: " + System.getProperty("java.version"));
//		_logger.info("Using Java Runtime Environment Vendor: " + System.getProperty("java.vendor"));
//		_logger.info("Using Java Vendor URL: " + System.getProperty("java.vendor.url"));
//		_logger.info("Using Java VM Specification Version: " + System.getProperty("java.vm.specification.version"));
//		_logger.info("Using Java VM Specification Vendor:  " + System.getProperty("java.vm.specification.vendor"));
//		_logger.info("Using Java VM Specification Name:    " + System.getProperty("java.vm.specification.name"));
		_logger.info("Using Java VM Implementation  Version: " + System.getProperty("java.vm.version"));
		_logger.info("Using Java VM Implementation  Vendor:  " + System.getProperty("java.vm.vendor"));
		_logger.info("Using Java VM Implementation  Name:    " + System.getProperty("java.vm.name"));
		_logger.info("Using Java VM Home:    " + System.getProperty("java.home"));
		_logger.info("Java class format version number: " + System.getProperty("java.class.version"));
		_logger.info("Java class path: " + System.getProperty("java.class.path"));
		_logger.info("List of paths to search when loading libraries: " + System.getProperty("java.library.path"));
		_logger.info("Name of JIT compiler to use: " + System.getProperty("java.compiler"));
		_logger.info("Path of extension directory or directories: " + System.getProperty("java.ext.dirs"));

		_logger.info("Maximum memory is set to:  " + Runtime.getRuntime().maxMemory() / 1024 / 1024 + " MB. this could be changed with  -Xmx###m (where ### is number of MB)"); // jdk 1.4 or higher
		_logger.info("Total Physical Memory on this machine:  " +  Memory.getTotalPhysicalMemorySizeInMB() + " MB.");
		_logger.info("Free Physical Memory on this machine:  " +  Memory.getFreePhysicalMemorySizeInMB() + " MB.");
		_logger.info("Running on Operating System Name:  " + System.getProperty("os.name"));
		_logger.info("Running on Operating System Version:  " + System.getProperty("os.version"));
		_logger.info("Running on Operating System Architecture:  " + System.getProperty("os.arch"));
		_logger.info("The application was started by the username:  " + System.getProperty("user.name"));
		_logger.info("The application was started in the directory:   " + System.getProperty("user.dir"));
		_logger.info("The user '" + System.getProperty("user.name") + "' home directory:   " + System.getProperty("user.home"));

		_logger.info("System configuration file is '" + propFile + "'.");
//		_logger.info("User configuration file is '" + userPropFile + "'.");
//		_logger.info("Storing temporary configurations in file '" + tmpPropFile + "'.");
		_logger.info("Combined Configuration Search Order '" + StringUtil.toCommaStr(Configuration.getSearchOrder()) + "'.");
		_logger.info("Combined Configuration Search Order, With file names: " + StringUtil.toCommaStr(Configuration.getSearchOrder(true)));

		if (crAppDirLog != null && !crAppDirLog.isEmpty())
		{
			_logger.info("Below messages was created earlier by 'check/create application directory'.");
			for (String msg : crAppDirLog)
				_logger.info(msg);
		}

		
		// If the config file exists, read it, if not create empty
		if ( (new File(propFile)).exists() )
		{
			_cfgFilename = propFile;
			_logger.info("Using configuration file '" + propFile + "'.");
			Configuration appProps = new Configuration(propFile);
			Configuration.setInstance(Configuration.SYSTEM_CONF, appProps);
		}
		else
		{
			_logger.info("The configuration file '" + propFile + "', did not exists, starting with an empty configuration.");
			Configuration appProps = new Configuration();
			Configuration.setInstance(Configuration.SYSTEM_CONF, appProps);
		}

		// Deprecated property name: 'DbxCentral.baseUrl' --> 'DbxCentral.public.base.url'
		String deprecatedBaseUrl = Configuration.getCombinedConfiguration().getProperty(DailySummaryReportAbstract.PROPKEY_DbxCentralBaseUrl_deprecated, "");
		if (StringUtil.hasValue(deprecatedBaseUrl))
		{
			boolean publicIsSet = StringUtil.hasValue(Configuration.getCombinedConfiguration().getProperty(DailySummaryReportAbstract.PROPKEY_DbxCentralPublicBaseUrl, ""));
			_logger.warn("The property '" + DailySummaryReportAbstract.PROPKEY_DbxCentralBaseUrl_deprecated + "' is deprecated, use '" + DailySummaryReportAbstract.PROPKEY_DbxCentralPublicBaseUrl + "' instead."
					+ (publicIsSet ? " Both are set, so '" + DailySummaryReportAbstract.PROPKEY_DbxCentralBaseUrl_deprecated + "' is ignored." : ""));
		}

		_logger.info("getHomeDir(): " + getAppHomeDir());
		_logger.info("getDataDir(): " + getAppDataDir());
		_logger.info("getConfDir(): " + getAppConfDir());
		_logger.info("getLogDir():  " + getAppLogDir());
		_logger.info("getInfoDir(): " + getAppInfoDir());
		_logger.info("getWebDir():  " + getAppWebDir());
		

		//-------------------------------------------------------------------------
		// HARDCODE a STOP date when this "DEVELOPMENT VERSION" will STOP working
		//-------------------------------------------------------------------------
		boolean enforceOldDbxTuneVersionsCheck = System.getProperty("_ENFORCE_OLD_DBXTUNE_VERSIONS_CHECK_", "true").equalsIgnoreCase("true");
		if (Version.IS_DEVELOPMENT_VERSION && enforceOldDbxTuneVersionsCheck)
		{
			SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd");

			_logger.info("This DEVELOPMENT VERSION will NOT work after '" + df.format(Version.DEV_VERSION_EXPIRE_DATE) + "', then you will have to download a later version..");
			if ( System.currentTimeMillis() > Version.DEV_VERSION_EXPIRE_DATE.getTime() )
			{
				//_hasDevVersionExpired = true;

				String msg = "This DEVELOPMENT VERSION has expired. (version='" + Version.getVersionStr() + "', buildStr='" + Version.getBuildStr() + "'). The \"time to live\" period ended at '" + df.format(Version.DEV_VERSION_EXPIRE_DATE) + "', and the current date is '" + df.format(new Date()) + "'. A new version can be downloaded here 'http://www.dbxtune.com'";
				_logger.error(msg);
				throw new Exception(msg);
			}
		}

		// Install a "CheckForUpdate" instance
		CheckForUpdates.setInstance( new CheckForUpdatesDbxCentral() );

		//---------------------------------
		// Go and check for updates, before continuing (timeout 10 seconds)
		// This has to be done before: startCentralPcs()
		//---------------------------------
		_logger.info("Checking for new release...");
//		CheckForUpdates.blockCheck(10*1000);
		CheckForUpdates.getInstance().checkForUpdateBlock(10*1000);
		if (CheckForUpdates.getInstance().hasUpgrade())
		{
			sendDbxTuneUpdateMail();
		}

		// Start watching configuration files for CHANGES (ONLY IN NO-GUI mode)
        Configuration.startCombinedConfigurationFileWatcher();
		Configuration.addCombinedConfigPropertyChangeListener(new PropertyChangeListener()
		{
			@Override
			public void propertyChange(PropertyChangeEvent evt)
			{
				String instName = "";
				if (evt.getSource() instanceof Configuration)
					instName = ((Configuration)evt.getSource()).getConfName();

				String propName = evt.getPropertyName();
				Object type     = evt.getPropagationId();
				Object newValue = evt.getNewValue();
				Object oldValue = evt.getOldValue();
				
				// If "Password" or another secret (API keys/tokens, client secrets, LLM extraHeaders that may carry
				// an Authorization header), don't print the value. Same check as the /conf page uses.
				if (DbxTuneConfServlet.isSecretPropertyKey(propName))
				{
					newValue = "*secret*";
					oldValue = "*secret*";
				}
				_logger.info("COMBINED CONFIG CHANGE[" + instName + "]: propName='" + propName + "', type=" + Configuration.changeTypeToStr(type) + ", newValue='" + newValue + "', oldValue='" + oldValue + "'.");
			}
		});
		// do not care about keys starting with: "conn."
		Configuration.addCombinedConfigurationFileWatcher_SkipKeyPrefix("conn.");  

		// Start the Persistent Counter Service
		startCentralPcs();

		// Start the Alarm Handler
		startAlarmHandler();

		// Start Receiver Alarm Checker
		startReceiverAlarmChecker();
		
		// Start the Web Server
		startWebServer();

		// Start scheduler
		startScheduler();

		// Start Local Host Monitor (if it's configured)
		startLocalMetricsMonitor();

		// Possibly start the Local PCS Directory Receiver (if the directory exists, or "forceStart" is set)
		startLocalPcsDirectoryReceiver();

		// Create an Authorization token that can later be used for accepting shutdown requests etc...
		// This can be used by local admin scripts to stop the server if 'kill' is not sufficient (so possibly on a Windows System)
		// Note: The information id written by: writeDbxTuneServiceFile()
		createAuthorizationToken();

		// 
		// Create a file, that will be deleted when the process ends.
		// This file will hold various configuration about the NO-GUI process
		// This is used by DBXTUNE Central...
		//
		boolean writeDbxTuneServiceFile = true;
		if (writeDbxTuneServiceFile)
			writeDbxTuneServiceFile();
		
		
		// Create a statistics object that will be used by various subsystems to
		// track how many times we doe stuff...
		// This will later on be sent to dbxtune.com, just as we do with checking for updates etc.
		DbxCentralStatistics.getInstance(); // Not really needed, but lets do it anyway

//Fix the below to work better
//- Implement a CheckForUpdate for the DbxCentral instance
//DONE: - Check for new release should: mail (using {sendReport|sendAlarm}ToMail) properties (if we can find any)
//DONE: - Shutdown hook, should be in current shutdown
//- A scheduler task that sends in Usage behaviour at HH:mm every day (or when doing "dailyReport")
//- The ServerSide of "checkForUpdate" probably needs some new table(s) to handle the DbxCentral Statistics

// Statistics: shutdown reason
		
		//---------------------------------
		// Install shutdown hook -- SEND Counter Usage - add it as FIRST (index: 0)
//		ShutdownHandler.addShutdownHandler(0, new ShutdownHandler.Shutdownable()
//		{
//			@Override
//			public List<String> systemShutdown()
//			{
////System.out.println("----Start Shutdown Hook: sendCounterUsageInfo");
//				_logger.debug("----Start Shutdown Hook: sendCounterUsageInfo");
//
//				DbxCentralStatistics stat = DbxCentralStatistics.getInstance();
//
//				stat.setShutdownReason  ( ShutdownHandler.getShutdownReason()   );
//				stat.setRestartSpecified( ShutdownHandler.wasRestartSpecified() );
//				
//				// Send the statistics object to dbxtune.com
//				CheckForUpdates.getInstance().sendCounterUsageInfo(true, stat);
//				
//				_logger.debug("----End Shutdown Hook: sendCounterUsageInfo");
////System.out.println("----End Shutdown Hook: sendCounterUsageInfo");
//				
//				return null;
//			}
//		});
	}
	
	private static void sendDbxTuneUpdateMail()
	{
		CheckForUpdates cfu = CheckForUpdates.getInstance();
		Configuration conf = Configuration.getCombinedConfiguration();

		_logger.info(Version.getAppName() + " new Upgrade is Available. New version is '" + cfu.getNewAppVersionStr() + "' and can be downloaded here '" + cfu.getDownloadUrl() + "'.");
		
		String msgSubject = Version.getAppName() + " new Upgrade is Available";
		String msgBody = "<html>" +
				Version.getAppName() + " new Upgrade is Available. <br>" + 
				"New version is '" + cfu.getNewAppVersionStr() + "'.<br>" +
				"And can be downloaded here: <a href='" + cfu.getDownloadUrl() + "'>" + cfu.getDownloadUrl() + "</a><br>" +
				"<hr>" +
				"Whats new: <a href='" + cfu.getWhatsNewUrl() + "'>" + cfu.getWhatsNewUrl() + "</a>" +
				"</html>";
		
		String  smtpHostname       = conf.getProperty       (AlarmWriterToMail.PROPKEY_smtpHostname,           AlarmWriterToMail.DEFAULT_smtpHostname);
		String  toCsv              = conf.getProperty       (AlarmWriterToMail.PROPKEY_to,                     AlarmWriterToMail.DEFAULT_to);
//		String  ccCsv              = conf.getProperty       (AlarmWriterToMail.PROPKEY_cc,                     AlarmWriterToMail.DEFAULT_cc);
		String  from               = conf.getProperty       (AlarmWriterToMail.PROPKEY_from,                   AlarmWriterToMail.DEFAULT_from);

		String  username           = conf.getProperty       (AlarmWriterToMail.PROPKEY_username,               AlarmWriterToMail.DEFAULT_username);
		String  password           = conf.getProperty       (AlarmWriterToMail.PROPKEY_password,               AlarmWriterToMail.DEFAULT_password);
		int     smtpPort           = conf.getIntProperty    (AlarmWriterToMail.PROPKEY_smtpPort,               AlarmWriterToMail.DEFAULT_smtpPort);
		int     sslPort            = conf.getIntProperty    (AlarmWriterToMail.PROPKEY_sslPort,                AlarmWriterToMail.DEFAULT_sslPort);
		boolean useSsl             = conf.getBooleanProperty(AlarmWriterToMail.PROPKEY_useSsl,                 AlarmWriterToMail.DEFAULT_useSsl);
		int     smtpConnectTimeout = conf.getIntProperty    (AlarmWriterToMail.PROPKEY_connectionTimeout,      AlarmWriterToMail.DEFAULT_connectionTimeout);
		
		if (StringUtil.isNullOrBlank(smtpHostname))
		{
			smtpHostname       = conf.getProperty       (ReportSenderToMail.PROPKEY_smtpHostname,           ReportSenderToMail.DEFAULT_smtpHostname);
			toCsv              = conf.getProperty       (ReportSenderToMail.PROPKEY_to,                     ReportSenderToMail.DEFAULT_to);
//			ccCsv              = conf.getProperty       (ReportSenderToMail.PROPKEY_cc,                     ReportSenderToMail.DEFAULT_cc);
			from               = conf.getProperty       (ReportSenderToMail.PROPKEY_from,                   ReportSenderToMail.DEFAULT_from);

			username           = conf.getProperty       (ReportSenderToMail.PROPKEY_username,               ReportSenderToMail.DEFAULT_username);
			password           = conf.getProperty       (ReportSenderToMail.PROPKEY_password,               ReportSenderToMail.DEFAULT_password);
			smtpPort           = conf.getIntProperty    (ReportSenderToMail.PROPKEY_smtpPort,               ReportSenderToMail.DEFAULT_smtpPort);
			sslPort            = conf.getIntProperty    (ReportSenderToMail.PROPKEY_sslPort,                ReportSenderToMail.DEFAULT_sslPort);
			useSsl             = conf.getBooleanProperty(ReportSenderToMail.PROPKEY_useSsl,                 ReportSenderToMail.DEFAULT_useSsl);
			smtpConnectTimeout = conf.getIntProperty    (ReportSenderToMail.PROPKEY_connectionTimeout,      ReportSenderToMail.DEFAULT_connectionTimeout);
		}

		if (StringUtil.hasValue(smtpHostname) && StringUtil.hasValue(toCsv) && StringUtil.hasValue(from))
		{
			// If the TO List contains any JSON entry (filters)... then STRIP OUT the server name and just get the email addresses
			// If it's a CSV just split and add
			List<String> toList = MailHelper.getAllMailToAddress(toCsv);

//			List<String> ccList = new ArrayList<>();
//			if (StringUtil.hasValue(ccCsv))
//				ccList = StringUtil.commaStrToList(ccCsv);
			
			int msgBodySizeKb = msgBody == null ? 0 : msgBody.length() / 1024;

			try
			{
				HtmlEmail email = new HtmlEmail();

				email.setHostName(smtpHostname);

				// Charset
				//email.setCharset(StandardCharsets.UTF_8.name());
				
				// Connection timeout
				if (smtpConnectTimeout >= 0)
					email.setSocketConnectionTimeout( Duration.ofSeconds(smtpConnectTimeout) );

				// SMTP PORT
				if (smtpPort >= 0)
					email.setSmtpPort(smtpPort);

				// USE SSL
				if (useSsl)
					email.setSSLOnConnect(useSsl);

				// SSL PORT
				if (useSsl && sslPort >= 0)
					email.setSslSmtpPort(sslPort + ""); // Hmm why is this a String parameter?

				// AUTHENTICATION
				if (StringUtil.hasValue(username))
					email.setAuthentication(username, password);
				
				// add TO and CC
				for (String to : toList)
					email.addTo(to);

//				for (String cc : ccList)
//					email.addCc(cc);

				// FROM
//				email.setFrom(from);
				String fromMailAddress = StringUtil.parseMailFromAddress_getEmailAddress(from);
				String fromDisplayName = StringUtil.parseMailFromAddress_getDisplayName (from);
				email.setFrom(fromMailAddress, fromDisplayName);

				// SUBJECT
				email.setSubject(msgSubject);

				// CONTENT HTML or PLAIN
				if (StringUtils.startsWithIgnoreCase(msgBody.trim(), "<html>"))
					email.setHtmlMsg(msgBody);
				else
					email.setTextMsg(msgBody);
//				email.setHtmlMsg(msgBodyHtml);
//				email.setTextMsg(msgBodyText);
				
//				System.out.println("About to send the following message: \n" + msgBody);
				if (_logger.isDebugEnabled())
				{
					_logger.debug("About to send the following message: \n" + msgBody);
				}

				// SEND
				email.send();

				_logger.info("Sent mail message: msgBodySizeKb=" + msgBodySizeKb + ", host='" + smtpHostname + "', to='" + toCsv + "', subject='" + msgSubject + "'.");
			}
			catch (Exception ex)
			{
				_logger.error("Problems sending mail (msgBodySizeKb=" + msgBodySizeKb + ", host='" + smtpHostname + "', to='" + toCsv + "', subject='" + msgSubject + "').", ex);
			}
		}
		else // not enough params to send mail.
		{
			if (StringUtil.hasValue(smtpHostname) && StringUtil.hasValue(toCsv) && StringUtil.hasValue(from))
			_logger.info(Version.getAppName() + " new Upgrade is Available. New version is '" + cfu.getNewAppVersionStr() + "' and can be downloaded here '" + cfu.getDownloadUrl() + "'.");
			_logger.info("Not enough email parameters to send mail. One of the following parameters are blank: smtpHostname='" + smtpHostname + "', to='" + toCsv + "', from='" + from + "'. Tried to be retrived from 'AlarmWriterToMail.*', or 'ReportSenderToMail.*'.");
		}
	}

	private static void sendCounterUsageInfo()
	{
		DbxCentralStatistics stat = DbxCentralStatistics.getInstance();

		stat.setShutdownReason  ( ShutdownHandler.getShutdownReason()   );
		stat.setRestartSpecified( ShutdownHandler.wasRestartSpecified() );
		
		// Send the statistics object to dbxtune.com
		CheckForUpdates.getInstance().sendCounterUsageInfo(true, stat);
	}

	private static void close()
	{
		// Log how long each step takes, so we can see what is slowing down a shutdown/restart
		long closeStartTime = System.currentTimeMillis();
		long stepStartTime;
		try
		{
			stepStartTime = System.currentTimeMillis(); stopLocalPcsDirectoryReceiver(); logCloseStepTime("stopLocalPcsDirectoryReceiver", stepStartTime);
			stepStartTime = System.currentTimeMillis(); stopWebServer();                 logCloseStepTime("stopWebServer",                 stepStartTime);
			stepStartTime = System.currentTimeMillis(); stopReceiverAlarmChecker();      logCloseStepTime("stopReceiverAlarmChecker",      stepStartTime); // Do not send any "missing data from xxxTune collector"
			stepStartTime = System.currentTimeMillis(); stopScheduler();                 logCloseStepTime("stopScheduler",                 stepStartTime); // No more "cron" jobs

			// With H2 'shutdown defrag/compact' (can take hours), Local Metrics keeps running during stopCentralPcs(), saving to a spool database.
			// On any other shutdown (or if the spool can't be used), Local Metrics is stopped here, as before.
			stepStartTime = System.currentTimeMillis(); switchLocalMetricsToSpool();     logCloseStepTime("switchLocalMetricsToSpool",     stepStartTime);

			stepStartTime = System.currentTimeMillis(); stopCentralPcs();                logCloseStepTime("stopCentralPcs",                stepStartTime); // if it's a H2 DB, it might take time to stop (if defrag/compress is requested)
			stepStartTime = System.currentTimeMillis(); stopLocalMetricsMonitor();       logCloseStepTime("stopLocalMetricsMonitor",       stepStartTime); // also closes the spool database

			// Stopped after Local Metrics, so its alarms (disk full, CPU...) are still sent during the 'shutdown defrag'
			stepStartTime = System.currentTimeMillis(); stopAlarmHandler();              logCloseStepTime("stopAlarmHandler",              stepStartTime); // No more Alarms will be sent

			stepStartTime = System.currentTimeMillis(); sendCounterUsageInfo();          logCloseStepTime("sendCounterUsageInfo",          stepStartTime);
		}
		catch(Exception ex)
		{
			_logger.warn("Problems when closing the system down.", ex);
		}
		_logger.info("close(): Total time for closing the system: " + TimeUtils.msDiffNow(closeStartTime) + " ms.");
	}

	private static void logCloseStepTime(String stepName, long stepStartTime)
	{
		_logger.info("close(): Step '" + stepName + "' took " + TimeUtils.msDiffNow(stepStartTime) + " ms.");
	}

	/** where is application started */
	public static String getAppHomeDir()
	{
		String dbx = System.getProperty(DbxEnvironment.DBXTUNE_HOME, ".");
		String val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_HOME, dbx);
	//	       val = System.getProperty("DBXTUNE_CENTRAL_BASE", val);
		
		return val;
	}
	/** Where is DbxTune Central collector Configuration directory located */
	public static String getAppConfDir()
	{
//		String dbx = System.getProperty("DBXTUNE_CONF_DIR", getAppHomeDir() + File.separator + "conf");
		String dbx = System.getProperty(DbxEnvironment.DBXTUNE_CONF_DIR, AppDir.getDbxUserHomeDir() + File.separator + "dbxc" + File.separator + "conf");
		String val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_CONF_DIR, dbx);
		
		return val;
	}
	/** Where is DbxTune Central collector "data" or "save" directory located */
	public static String getAppDataDir()
	{
//		String dbx = System.getProperty("DBXTUNE_SAVE_DIR", getAppHomeDir() + File.separator + "data");
		String dbx = System.getProperty(DbxEnvironment.DBXTUNE_SAVE_DIR, AppDir.getDbxUserHomeDir() + File.separator + "dbxc" + File.separator + "data");
		String val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_SAVE_DIR, dbx);
		       val = System.getProperty(DbxEnvironment.DBXTUNE_DATA_DIR, val);
		       val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_DATA_DIR, val);
		
		return val;
	}
	/** Where is DbxTune Central collector "log" directory located */
	public static String getAppLogDir()
	{
//		String dbx = System.getProperty("DBXTUNE_LOG_DIR", getAppHomeDir() + File.separator + "log");
		String dbx = System.getProperty(DbxEnvironment.DBXTUNE_LOG_DIR, AppDir.getDbxUserHomeDir() + File.separator + "dbxc" + File.separator + "log");
		String val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_LOG_DIR, dbx);
		
		return val;
	}
	/** Where is DbxTune Central collector "info files" directory located */
	public static String getAppInfoDir()
	{
//		String dbx = System.getProperty("DBXTUNE_INFO_DIR", AppDir.getDbxUserHomeDir() + File.separator + "dbxc" + File.separator + "info");
//		String val = System.getProperty("DBXTUNE_CENTRAL_INFO_DIR", dbx);

		// NOTE: This is placed by The Collectors... and by default they do not place it in DbxCentral catalog structure
		String dbx = System.getProperty(DbxEnvironment.DBXTUNE_INFO_DIR, AppDir.getDbxUserHomeDir() + File.separator + "info");
		String val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_INFO_DIR, dbx);
		
		return val;
	}
	/** Where is DbxTune Central Web "content" directory located */
	public static String getAppWebDir()
	{
		String val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_WEB_DIR, getAppHomeDir() + File.separator + "resources/WebContent");
		
		return val;
	}
	/** Where is DbxTune Central collector "reports" directory located */
	public static String getAppReportsDir()
	{
//		String dbx = System.getProperty("DBXTUNE_REPORTS_DIR", getAppHomeDir() + File.separator + "reports");
		String dbx = System.getProperty(DbxEnvironment.DBXTUNE_REPORTS_DIR, AppDir.getDbxUserHomeDir() + File.separator + "dbxc" + File.separator + "reports");
		String val = System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_REPORTS_DIR, dbx);
		
		return val;
	}

	/**
	 *  Add a shudown hook so we can shutdown in a gracefull way on "kill"
	 * 
	 * @return The installed Thread object, in case you want to call <code>Runtime.getRuntime().removeShutdownHook(hook)</code>
	 */
	private static void installShutdownHandler()
	{
		_logger.info("Installing shutdown hook, which will help us stop the system gracefully if we are killed.");

		// tell H2 to NOT run it's shutdown hook: THE SYSTEM property did NOT WORK
		//System.setProperty("h2.dbCloseOnExit", "false");
		//System.setProperty("h2.DB_CLOSE_ON_EXIT", "FALSE");

		// Setting this property so that CentralPersistenWriter can append DB_CLOSE_ON_EXIT on the URL when connectiong to H2
		System.setProperty("dbxtune.isShutdownHookInstalled", "true");

		ShutdownHandler.addShutdownHandler( new ShutdownHandler.Shutdownable()
		{
			@Override
			public List<String> systemShutdown()
			{
				// Let the main thread continue, which will do close()...
				ShutdownHandler.shutdown("shutdown-handler");

				//close();
				
				// wait for the "main" thread to terminate...
				return Arrays.asList( new String[]{"main"} );
			}
		});
		
		int maxWaitTime = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_shutdown_maxWaitTime, DEFAULT_shutdown_maxWaitTime);
		ShutdownHandler.setMaxWaitTime(maxWaitTime);
		_logger.info("Shutdown handler will wait Gracefully for " + ShutdownHandler.getMaxWaitTime() + " seconds before doing HARD Exit.");
	}
//		Thread shutdownHook = new Thread("ShudtownHook-" + Version.getAppName()) 
//		{
//			@Override
//			public void run() 
//			{
//				_logger.info("Shutdown-hook: Starting to do 'shutdown'...");
//				
//				if (_logger.isDebugEnabled())
//				{
//					_logger.debug("--------------------------------------------------");
//					for (Thread th : Thread.getAllStackTraces().keySet()) 
//						_logger.debug("1-shutdownHook: isDaemon=" + th.isDaemon() + ", threadName=|" + th.getName() + "|, th.getClass().getName()=|" + th.getClass().getName() + "|.");
//				}
//
//				// Signal the main thread that it should "continue" and do shutdown
//				ShutdownHandler.shutdown("shutdown-hook");
//				
//				// This is probably not needed, since close() is also called from the "main" thread after WaitforShutdown.shutdown() has continued
//				close();
//
//				// Code below this point can probably be removed it's just for "extras"
//				
////				_logger.info("Shutdown-hook: Interrupting threads...");
////				Set<Thread> runningThreads   = Thread.getAllStackTraces().keySet();
////				Set<Thread> interruptThreads = new LinkedHashSet<>();
////				for (Thread th : runningThreads) 
////				{
////					if (    th != Thread.currentThread()
////					     && ! th.isDaemon() 
////					     && th.getClass().getName().startsWith("com.dbxtune")) 
////					{
////						_logger.info("Shutdown-hook: Interrupting thread '" + th.getName() + "', at class '" + th.getClass() + "'.");
////						interruptThreads.add(th);
////						th.interrupt();
////					}
////				}
//				
//				if (_logger.isDebugEnabled())
//				{
//					_logger.debug("--------------------------------------------------");
//					for (Thread th : Thread.getAllStackTraces().keySet()) 
//						_logger.debug("2-shutdownHook: isDaemon=" + th.isDaemon() + ", threadName=|" + th.getName() + "|, th.getClass().getName()=|" + th.getClass().getName() + "|.");
//				}
//
////				// Wait for interupted threads
////				for (Thread th : interruptThreads) 
////				{
////					try 
////					{
////						if (th.isInterrupted()) 
////						{
////							_logger.info("Shutdown-hook: Waiting for thread '" + th.getName() + "' to terminate");
////							th.join();
////						}
////					} 
////					catch (InterruptedException ex) 
////					{
////						_logger.info("Shutdown-hook: The shutdown was interrupted");
////					}
////				}
////
////				if (_logger.isDebugEnabled())
////				{
////					_logger.debug("--------------------------------------------------");
////					for (Thread th : Thread.getAllStackTraces().keySet()) 
////						_logger.debug("3-shutdownHook: isDaemon=" + th.isDaemon() + ", threadName=|" + th.getName() + "|, th.getClass().getName()=|" + th.getClass().getName() + "|.");
////				}
////
////				_logger.info("Shutdown-hook: Shutdown finished. (interrupted " + interruptThreads.size() + " threads.");
//
//				_logger.info("Shutdown-hook: Shutdown finished.");
//			}
//		};
//		Runtime.getRuntime().addShutdownHook(shutdownHook);
//		return shutdownHook;
//	}
	
	private static void writeDbxTuneServiceFile() 
	throws IOException
	{
		// file location: ${HOME}/.dbxtune/info/${dbmsSrvName}.dbxtune
//		String centralServiceInfoFile = getAppInfoDir() + File.separator + ".dbxtune_central";
		String centralServiceInfoFile = getAppInfoDir() + File.separator + "DbxCentral.info";
		File f = new File(centralServiceInfoFile);

		_logger.info("Creating DbxTune - Central Service information file '" + f.getAbsolutePath() + "'.");

		// Create the directory structure (if it's not there)
		if (f.getParentFile() != null)
			f.getParentFile().mkdirs();

		// Create the file
		f.createNewFile();
		
		// Mark it as to be removed when the JVM ends.
		f.deleteOnExit();

//		int port = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_WEB_PORT, DEFAULT_WEB_PORT);
		int port = getWebHttpPort();

		// Create the configuration
		Configuration conf = new Configuration(centralServiceInfoFile);
//		Configuration.setInstance(DBXTUNE_CENTRAL_INFO_CONFIG, conf);
		
		// Set some configuartion in the file
		conf.setProperty("dbxtune.central.app.name",     Version.getAppName());
		conf.setProperty("dbxtune.central.startTime",    new Timestamp(System.currentTimeMillis()) + "" );
		conf.setProperty("dbxtune.central.pid",          JavaUtils.getProcessId("-1"));
		conf.setProperty("dbxtune.central.port",         port);
		conf.setProperty("dbxtune.central.log.file",     _logFilename);
		conf.setProperty("dbxtune.central.config.file",  _cfgFilename);

		String hostname = InetAddress.getLocalHost().getHostName();
		conf.setProperty("dbxtune.management.host",      hostname); // noGuiMngmntSrv.getListenerHost());
		conf.setProperty("dbxtune.management.port",      port); // noGuiMngmntSrv.getPort());
		conf.setProperty("dbxtune.management.info",      getAuthInfo());
//		conf.setProperty("dbxtune.management.shutdown.url", "http://admin:" + getAuthPassword() + "@" + hostname + ":" + port + "/mgt/shutdown"); // ???
		conf.setProperty("dbxtune.management.shutdown.url", "http://" + hostname + ":" + port + "/api/mgt/shutdown?access_token=" + getAuthTokenString(true)); // ???

		// Authorization: Bearer <token>

		// Save it; with override
		conf.save(true);
	}


	private static void createAuthorizationToken()
	{
		String  authorizationToken = Configuration.getCombinedConfiguration().getProperty(PROPKEY_NOGUI_MANAGEMENT_http_auth_token, DEFAULT_NOGUI_MANAGEMENT_http_auth_token);
		
		String authorizationTokenBasic  = "";
		String authorizationTokenBearer = "";

		// Generate a random Authorization Token
		if (StringUtil.isNullOrBlank(authorizationToken))
		{
			String authUser   = "admin";
		//	String authPasswd = UUID.randomUUID().toString();
//			String authPasswd = RandomStringUtils.randomAlphanumeric(32);      // Deprecated
			String authPasswd = RandomStringUtils.secure().nextAlphabetic(32); // this may work on: commons-lang3-3.17.0.jar

			String encodeThis = authUser + ":" + authPasswd;
			String base64 = Base64.getEncoder().encodeToString(encodeThis.getBytes());
			
			authorizationTokenBasic  = "Basic " + base64;
			authorizationTokenBearer = "Bearer " + authPasswd;

			authorizationToken = authorizationTokenBearer;

			// Possibly the below can be used...
			// https://www.fortytools.com/blog/servlet-filter-for-http-basic-auth
			
			// https://github.com/riversun/jetty-basic-auth-helper/tree/master
			// https://github.com/riversun/jetty-basic-auth-helper-examples
			//BasicAuth basicAuth = new BasicAuth.Builder().setRealm("MgtRealm")
			//		.addUserPath(authUser, authPasswd, "/config/set")
			//		.addUserPath(authUser, authPasswd, "/restart")
			//		.build();
		}
		else
		{
			// A configured token: "Bearer xxx", "Basic xxx", or a plain secret
			// (a plain secret is the Bearer token, and the password of user 'admin' for Basic)
			String token = authorizationToken.trim();
			if (token.startsWith("Bearer "))
			{
				authorizationTokenBearer = token;
			}
			else if (token.startsWith("Basic "))
			{
				authorizationTokenBasic = token;
			}
			else
			{
				authorizationTokenBasic  = "Basic "  + Base64.getEncoder().encodeToString(("admin:" + token).getBytes(StandardCharsets.UTF_8));
				authorizationTokenBearer = "Bearer " + token;
				authorizationToken       = authorizationTokenBearer; // what is published: DbxCentral sends it as the Authorization header
			}
		}
		_authorizationToken = authorizationToken;

		// Set System Property, for easy access from Servlets
		System.setProperty(PROPKEY_NOGUI_MANAGEMENT_http_auth_Basic , authorizationTokenBasic);
		System.setProperty(PROPKEY_NOGUI_MANAGEMENT_http_auth_Bearer, authorizationTokenBearer);
	}
	/** 
	 * Get Extra Info as a JSON String: {"authorization":"Basic uuEncodedStringWithUserAndPassword"}<br>
	 * */
	private static String getAuthInfo()
	{
		return "{\"authorization\":\"" + getAuthTokenString(false) + "\"}";
	}

	/**
	 * Get authorization token... <code>Basic uuEncodedStringWithUserAndPassword</code>
	 * 
	 * @param skipType do NOT include 'Basic' or 'Bearer' only return the token
	 * @return
	 */
	private static String getAuthTokenString(boolean skipType)
	{
		if (skipType)
		{
			String token = _authorizationToken;
			if (token != null && token.contains(" "))
			{
				token = token.substring(token.indexOf(" ")).trim();
				return token;
			}
		}
		return _authorizationToken;
	}
	
	//-------------------------------------------------------------------------------
	//-- Start PCS
	//-------------------------------------------------------------------------------
	private static void startCentralPcs() 
	throws Exception
	{
//		CentralPersistWriterJdbc jdbcWriter = new CentralPersistWriterJdbc();
//		jdbcWriter.init( conf );
//		
//		// This will probably be moved to: PersistWriterHandler or similar, that will be responsible for writing data...
//		// The CentralPersistWriterBase->CentralPersistWriterJdbc should only be the implementation for how to do it...
//		CentralPersistWriterBase.setInstance(jdbcWriter);

//		Configuration conf = new Configuration();
//		conf.setProperty(CentralPcsWriterHandler.PROPKEY_WriterClass, "com.dbxtune.central.pcs.CentralPersistWriterJdbc");
//			
//		conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_DRIVER,   "org.h2.Driver");
//		conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_URL,      "jdbc:h2:file:${DBXTUNE_SAVE_DIR}/DBXTUNE_CENTRAL_DB");
//		conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_USERNAME, "sa");
//		conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_PASSWORD, "");
		
		Configuration conf = Configuration.getInstance(Configuration.SYSTEM_CONF);
		if (conf == null)
			throw new Exception("Can't get configuration 'SYSTEM_CONF'.");
		
		// If no properties is set... set some defaults...
		if ( ! conf.hasProperty(CentralPcsWriterHandler.PROPKEY_WriterClass  ) ) conf.setProperty(CentralPcsWriterHandler.PROPKEY_WriterClass  , "com.dbxtune.central.pcs.CentralPersistWriterJdbc");
		
		if ( ! conf.hasProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_DRIVER  ) ) conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_DRIVER  , "org.h2.Driver");
		if ( ! conf.hasProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_URL     ) ) conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_URL     , "jdbc:h2:file:${DBXTUNE_SAVE_DIR}/DBXTUNE_CENTRAL_DB");
		if ( ! conf.hasProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_USERNAME) ) conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_USERNAME, "sa");
		if ( ! conf.hasProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_PASSWORD) ) conf.setProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_PASSWORD, "");

		//---------------------------
		// If the H2 database file is written by an older H2 version: upgrade it (before anyone opens it)
		//---------------------------
		H2CentralDbAutoUpgrade.checkAndUpgrade(conf);

		
		//---------------------------
		// START the Persistent Storage thread
		//---------------------------
		CentralPcsWriterHandler pcsw = null;
		try
		{
			pcsw = new CentralPcsWriterHandler();
			pcsw.init( conf );
			pcsw.start();
			
			CentralPcsWriterHandler.setInstance(pcsw);
		}
		catch (Exception e)
		{
			throw e;
//			_logger.error("Problems initializing PersistentCounterHandler,", e);
//			return;
		}
		if ( ! pcsw.hasWriters() )
		{
			throw new Exception("No writers installed to the PersistentCounterHandler, this is NO-GUI... So I do not see the need for me to start.");
//			_logger.error("No writers installed to the PersistentCounterHandler, this is NO-GUI... So I do not see the need for me to start.");
//			return;
		}

		
		//---------------------------
		// START the Persistent Reader
		//---------------------------
		if ( ! PersistReader.hasInstance() )
		{
			CentralPersistReader reader = new CentralPersistReader();
//			CentralPersistReader reader = new CentralPersistReader(getOfflineConnection());

			reader.setJdbcDriver(conf.getMandatoryProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_DRIVER));
			reader.setJdbcUrl   (conf.getMandatoryProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_URL));
			reader.setJdbcUser  (conf.getMandatoryProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_USERNAME));
			reader.setJdbcPasswd(conf.getMandatoryProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_PASSWORD));

			reader.init();
			
			CentralPersistReader.setInstance(reader);
		}
		
		//
		// Start H2 tcp/pg/web services...
		//
//		if ( _jdbcDriver.equals("org.h2.Driver") && _startH2NetworkServer )
		if ( true )
		{
			try
			{
//				boolean writeDbxTuneServiceFile = false;
//				String baseDir = StringUtil.getEnvVariableValue("DBXTUNE_SAVE_DIR");
				String baseDir = getAppDataDir();

				List<String> tcpSwitches = new ArrayList<>();
				List<String> webSwitches = new ArrayList<>();
				List<String> pgSwitches  = new ArrayList<>();

				boolean startTcpServer = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_h2TcpStartServer, DEFAULT_h2TcpStartServer);
				boolean startWebServer = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_h2WebStartServer, DEFAULT_h2WebStartServer);
				boolean startPgServer  = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_h2PgStartServer,  DEFAULT_h2PgStartServer);

				int     tcpBasePortNumber  = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_h2TcpPort, DEFAULT_h2TcpPort);
				int     webBasePortNumber  = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_h2WebPort, DEFAULT_h2WebPort);
				int     pgBasePortNumber   = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_h2PgPort,  DEFAULT_h2PgPort);

				tcpBasePortNumber = NetUtils.getFirstFreeLocalPortNumber(tcpBasePortNumber);
				webBasePortNumber = NetUtils.getFirstFreeLocalPortNumber(webBasePortNumber);
				pgBasePortNumber  = NetUtils.getFirstFreeLocalPortNumber(pgBasePortNumber);

				// If we couldn't get a port number... do not start that specific service
				if (tcpBasePortNumber == -1) { startTcpServer = false; _logger.warn("Could not get a valid port for H2 TCP Network Service, which wont be started."); }
				if (webBasePortNumber == -1) { startWebServer = false; _logger.warn("Could not get a valid port for H2 WEB Network Service, which wont be started."); }
				if (pgBasePortNumber  == -1) { startPgServer  = false; _logger.warn("Could not get a valid port for H2 Postgres Network Service, which wont be started."); }

				//-------------------------------------------
				// Switches to TCP server
				tcpSwitches.add("-tcpDaemon");         // Start the service thread as a daemon
				tcpSwitches.add("-tcpAllowOthers");    // Allow other that the localhost to connect
				tcpSwitches.add("-tcpPort");           // Try this port as a base, if it's bussy, H2 will grab "next" available
				tcpSwitches.add("" + tcpBasePortNumber); // Try this port as a base, if it's bussy, H2 will grab "next" available
				tcpSwitches.add("-ifExists");          // If the database file DO NOT exists, DO NOT CREATE one
				if (StringUtil.hasValue(baseDir))
				{
					tcpSwitches.add("-baseDir");
					tcpSwitches.add(baseDir);
					
//					writeDbxTuneServiceFile = true;
				}
				
				//-------------------------------------------
				// Switches to WEB server
				webSwitches.add("-webDaemon");         // Start the service thread as a daemon
				webSwitches.add("-webAllowOthers");    // Allow other that the localhost to connect
				webSwitches.add("-webPort");           // Try this port as a base, if it's bussy, H2 will grab "next" available
				webSwitches.add("" + webBasePortNumber); // Try this port as a base, if it's bussy, H2 will grab "next" available
				webSwitches.add("-ifExists");          // If the database file DO NOT exists, DO NOT CREATE one
				if (StringUtil.hasValue(baseDir))
				{
					webSwitches.add("-baseDir");
					webSwitches.add(baseDir);
				}

				//-------------------------------------------
				// Switches to POSTGRES server
				pgSwitches.add("-pgDaemon");         // Start the service thread as a daemon
				pgSwitches.add("-pgAllowOthers");    // Allow other that the localhost to connect
				pgSwitches.add("-pgPort");           // Try this port as a base, if it's bussy, H2 will grab "next" available
				pgSwitches.add("" + pgBasePortNumber); // Try this port as a base, if it's bussy, H2 will grab "next" available
				pgSwitches.add("-ifExists");          // If the database file DO NOT exists, DO NOT CREATE one
				if (StringUtil.hasValue(baseDir))
				{
					pgSwitches.add("-baseDir");
					pgSwitches.add(baseDir);
				}
				
				
				//java -cp ${H2_JAR} org.h2.tools.Server -tcp -tcpAllowOthers -tcpPort ${portStart} -ifExists -baseDir ${baseDir} &

				
				if (startTcpServer)
				{
					_logger.info("Starting a H2 TCP server. Switches: " + tcpSwitches);
					_h2TcpServer = org.h2.tools.Server.createTcpServer(tcpSwitches.toArray(new String[0]));
					_h2TcpServer.start();
		
		//			_logger.info("H2 TCP server, listening on port='" + h2TcpServer.getPort() + "', url='" + h2TcpServer.getURL() + "', service='" + h2TcpServer.getService() + "'.");
					_logger.info("H2 TCP server, url='" + _h2TcpServer.getURL() + "', Status='" + _h2TcpServer.getStatus() + "'.");
				}
	
				if (startWebServer)
				{
					try
					{
						_logger.info("Starting a H2 WEB server. Switches: " + webSwitches);
						_h2WebServer = org.h2.tools.Server.createWebServer(webSwitches.toArray(new String[0]));
						_h2WebServer.start();

						_logger.info("H2 WEB server, url='" + _h2WebServer.getURL() + "', Status='" + _h2WebServer.getStatus() + "'.");
					}
					catch (Exception e)
					{
						_logger.info("H2 WEB server, failed to start, but I will continue anyway... Caught: " + e);
					}
				}

				if (startPgServer)
				{
					try
					{
						_logger.info("Starting a H2 Postgres server. Switches: " + pgSwitches);
						_h2PgServer = org.h2.tools.Server.createPgServer(pgSwitches.toArray(new String[0]));
						_h2PgServer.start();
		
						_logger.info("H2 Postgres server, url='" + _h2PgServer.getURL() + "', Status='" + _h2PgServer.getStatus() + "'.");
					}
					catch (Exception e)
					{
						_logger.info("H2 Postgres server, failed to start, but I will continue anyway... Caught: " + e);
					}
				}
				
//				if (writeDbxTuneServiceFile)
//				{
//					Configuration conf = Configuration.getInstance(DbxTune.DBXTUNE_NOGUI_INFO_CONFIG);
//					H2UrlHelper urlHelper = new H2UrlHelper(_lastUsedUrl);
//
//					conf.setProperty("pcs.last.url", _lastUsedUrl);
//					
//					if (_h2TcpServer != null)
//					{
//						conf.setProperty("pcs.h2.tcp.port" ,_h2TcpServer.getPort());
//						conf.setProperty("pcs.h2.tcp.url"  ,_h2TcpServer.getURL());
//						conf.setProperty("pcs.h2.jdbc.url" ,"jdbc:h2:" + _h2TcpServer.getURL() + "/" + urlHelper.getFile().getName() );
//					}
//					if (_h2WebServer != null)
//					{
//						conf.setProperty("pcs.h2.web.port", _h2WebServer.getPort());
//						conf.setProperty("pcs.h2.web.url",  _h2WebServer.getURL());
//					}
//					if (_h2PgServer != null)
//					{
//						conf.setProperty("pcs.h2.pg.port", _h2PgServer.getPort());
//						conf.setProperty("pcs.h2.pg.url",  _h2PgServer.getURL());
//					}
//					
//					conf.save(true);
//				}
			}
			catch (SQLException e) 
			{
				_logger.warn("Problem starting H2 network service", e);
			}
		}
	}

	private static void stopCentralPcs() 
	throws Exception
	{
		if (CentralPcsWriterHandler.hasInstance())
		{
			CentralPcsWriterHandler.getInstance().stop(true, 10*1000);
		}

		if (_h2TcpServer != null)
			_h2TcpServer.stop();

		if (_h2WebServer != null)
			_h2WebServer.stop();

		if (_h2PgServer != null)
			_h2PgServer.stop();

	}

	//-------------------------------------------------------------------------------
	//-- Start Scheduler
	//-------------------------------------------------------------------------------
	private static void startScheduler()
	throws Exception
	{
		_scheduler = new Scheduler();

		//--------------------------------------------
		// H2 Database File Cleanup - Scheduling Task
		//--------------------------------------------
		boolean h2DbFileCleanupStart = Configuration.getCombinedConfiguration().getBooleanProperty(DataDirectoryCleaner.PROPKEY_start, DataDirectoryCleaner.DEFAULT_start);
		if (h2DbFileCleanupStart)
		{
			File logFile = Logging.getBaseLogFile("_" + DataDirectoryCleaner.class.getSimpleName() + ".log");
			if (logFile != null)
			{
				String pattern = Configuration.getCombinedConfiguration().getProperty(DataDirectoryCleaner.PROPKEY_LOG_FILE_PATTERN, DataDirectoryCleaner.DEFAULT_LOG_FILE_PATTERN);

				Log4jUtils.addRollingFileAppenderWithFilter(
						DataDirectoryCleaner.EXTRA_LOG_NAME, // Name of the logger 
						logFile,                             // Filename
						pattern,                             // File layout/pattern
						5,                                   // Number of files
						10,                                  // MaxSize for each File in MB
						DataDirectoryCleaner.class,          // Filter on this class only
						null,                                // Extra filters
						Level.INFO);                         // And the Log Level
			}

			String cron  = Configuration.getCombinedConfiguration().getProperty(DataDirectoryCleaner.PROPKEY_cron,  DataDirectoryCleaner.DEFAULT_cron);
			_logger.info("Adding 'Data Directory Cleanup' scheduling with cron entry '" + cron + "', human readable '" + CronUtils.getCronExpressionDescription(cron) + "'.");
			_scheduler.schedule(cron, new DataDirectoryCleaner());
		}

		//--------------------------------------------
		// H2 Database Writer Statistics - Scheduling Task
		//--------------------------------------------
		boolean h2WriterStatisticsStart = Configuration.getCombinedConfiguration().getBooleanProperty(H2WriterStatCronTask.PROPKEY_start, H2WriterStatCronTask.DEFAULT_start);
		if (h2WriterStatisticsStart)
		{
			File logFile = Logging.getBaseLogFile("_" + H2WriterStatCronTask.class.getSimpleName() + ".log");
			if (logFile != null)
			{
				String pattern = Configuration.getCombinedConfiguration().getProperty(H2WriterStatCronTask.PROPKEY_LOG_FILE_PATTERN, H2WriterStatCronTask.DEFAULT_LOG_FILE_PATTERN);

				Log4jUtils.addRollingFileAppenderWithFilter(
						H2WriterStatCronTask.EXTRA_LOG_NAME, // Name of the logger 
						logFile,                             // Filename
						pattern,                             // File layout/pattern
						5,                                   // Number of files
						10,                                  // MaxSize for each File in MB
						H2WriterStatCronTask.class,          // Filter on this class only
						null,                                // Extra filters
						Level.INFO);                         // And the Log Level
			}

			String cron  = Configuration.getCombinedConfiguration().getProperty(H2WriterStatCronTask.PROPKEY_cron,  H2WriterStatCronTask.DEFAULT_cron);
			_logger.info("Adding 'H2 Writer File Size Statistics' scheduling with cron entry '" + cron + "', human readable '" + CronUtils.getCronExpressionDescription(cron) + "'.");
			_scheduler.schedule(cron, new H2WriterStatCronTask());
		}

		//--------------------------------------------
		// Central PCS Database Data/Content Cleanup - Scheduling Task
		//--------------------------------------------
		boolean centralPcsDataCleanupStart = Configuration.getCombinedConfiguration().getBooleanProperty(CentralPcsJdbcCleaner.PROPKEY_start, CentralPcsJdbcCleaner.DEFAULT_start);
		if (centralPcsDataCleanupStart)
		{
			File logFile = Logging.getBaseLogFile("_" + CentralPcsJdbcCleaner.class.getSimpleName() + ".log");
			if (logFile != null)
			{
				String pattern = Configuration.getCombinedConfiguration().getProperty(CentralPcsJdbcCleaner.PROPKEY_LOG_FILE_PATTERN, CentralPcsJdbcCleaner.DEFAULT_LOG_FILE_PATTERN);

				Log4jUtils.addRollingFileAppenderWithFilter(
						CentralPcsJdbcCleaner.EXTRA_LOG_NAME, // Name of the logger 
						logFile,                             // Filename
						pattern,                             // File layout/pattern
						5,                                   // Number of files
						10,                                  // MaxSize for each File in MB
						CentralPcsJdbcCleaner.class,         // Filter on this class only
						null,                                // Extra filters
						Level.INFO);                         // And the Log Level
			}

			String cron  = Configuration.getCombinedConfiguration().getProperty(CentralPcsJdbcCleaner.PROPKEY_cron,  CentralPcsJdbcCleaner.DEFAULT_cron);
			_logger.info("Adding 'Central PCS Data Retention/Cleanup' scheduling with cron entry '" + cron + "', human readable '" + CronUtils.getCronExpressionDescription(cron) + "'.");
			_scheduler.schedule(cron, new CentralPcsJdbcCleaner());
		}
		
		//--------------------------------------------
		// Central PCS Database 'Drop Empty Columns' Cleanup - Scheduling Task
		//--------------------------------------------
		boolean centralPcsDropEmptyColumnsStart = Configuration.getCombinedConfiguration().getBooleanProperty(CentralPcsDropEmptyColumns.PROPKEY_start, CentralPcsDropEmptyColumns.DEFAULT_start);
		if (centralPcsDropEmptyColumnsStart)
		{
			File logFile = Logging.getBaseLogFile("_" + CentralPcsDropEmptyColumns.class.getSimpleName() + ".log");
			if (logFile != null)
			{
				String pattern = Configuration.getCombinedConfiguration().getProperty(CentralPcsDropEmptyColumns.PROPKEY_LOG_FILE_PATTERN, CentralPcsDropEmptyColumns.DEFAULT_LOG_FILE_PATTERN);

				Log4jUtils.addRollingFileAppenderWithFilter(
						CentralPcsDropEmptyColumns.EXTRA_LOG_NAME, // Name of the logger 
						logFile,                             // Filename
						pattern,                             // File layout/pattern
						5,                                   // Number of files
						10,                                  // MaxSize for each File in MB
						CentralPcsDropEmptyColumns.class,    // Filter on this class only
						null,                                // Extra filters
						Level.INFO);                         // And the Log Level
			}

			String cron  = Configuration.getCombinedConfiguration().getProperty(CentralPcsDropEmptyColumns.PROPKEY_cron,  CentralPcsDropEmptyColumns.DEFAULT_cron);
			_logger.info("Adding 'Central PCS Drop-Empty-Columns Cleanup' scheduling with cron entry '" + cron + "', human readable '" + CronUtils.getCronExpressionDescription(cron) + "'.");
			_scheduler.schedule(cron, new CentralPcsDropEmptyColumns());
		}
		
		//--------------------------------------------
		// Central H2 Database DEFRAG - Scheduling Task
		//--------------------------------------------
		boolean centralH2DefragStart = Configuration.getCombinedConfiguration().getBooleanProperty(CentralH2Defrag.PROPKEY_start, CentralH2Defrag.DEFAULT_start);
		if (centralH2DefragStart)
		{
			File logFile = Logging.getBaseLogFile("_" + CentralH2Defrag.class.getSimpleName() + ".log");
			if (logFile != null)
			{
				String pattern = Configuration.getCombinedConfiguration().getProperty(CentralH2Defrag.PROPKEY_LOG_FILE_PATTERN, CentralH2Defrag.DEFAULT_LOG_FILE_PATTERN);

				// Special Filter for 'CentralPersistWriterJdbc' and if message contains " H2 "
				List<AbstractFilter> extraFilter = new ArrayList<>();
				extraFilter.add( new Log4jUtils.FilterOnClassNameAndMessage(CentralPersistWriterJdbc.class, " H2 ") ); 
				
				Log4jUtils.addRollingFileAppenderWithFilter(
						CentralH2Defrag.EXTRA_LOG_NAME, // Name of the logger 
						logFile,                             // Filename
						pattern,                             // File layout/pattern
						5,                                   // Number of files
						10,                                  // MaxSize for each File in MB
						CentralH2Defrag.class,               // Filter on this class only
						extraFilter,                         // Extra filters
						Level.INFO);                         // And the Log Level
			}

			String cron  = Configuration.getCombinedConfiguration().getProperty(CentralH2Defrag.PROPKEY_cron,  CentralH2Defrag.DEFAULT_cron);
			_logger.info("Adding 'H2 Database Defrag' scheduling with cron entry '" + cron + "', human readable '" + CronUtils.getCronExpressionDescription(cron) + "'.");
			_scheduler.schedule(cron, new CentralH2Defrag());
		}

		//--------------------------------------------
		// Central Daily Summary REPORT
		//--------------------------------------------
		boolean centralDailyReportStart = Configuration.getCombinedConfiguration().getBooleanProperty(CentralDailyReportSender.PROPKEY_start, CentralDailyReportSender.DEFAULT_start);
		if (centralDailyReportStart)
		{
			File logFile = Logging.getBaseLogFile("_" + CentralDailyReportSender.class.getSimpleName() + ".log");
			if (logFile != null)
			{
				String pattern = Configuration.getCombinedConfiguration().getProperty(CentralDailyReportSender.PROPKEY_LOG_FILE_PATTERN, CentralDailyReportSender.DEFAULT_LOG_FILE_PATTERN);

				Log4jUtils.addRollingFileAppenderWithFilter(
						CentralDailyReportSender.EXTRA_LOG_NAME, // Name of the logger 
						logFile,                             // Filename
						pattern,                             // File layout/pattern
						5,                                   // Number of files
						10,                                  // MaxSize for each File in MB
						CentralDailyReportSender.class,      // Filter on this class only
						null,                                // Extra filters
						Level.INFO);                         // And the Log Level
			}

			String cron  = Configuration.getCombinedConfiguration().getProperty(CentralDailyReportSender.PROPKEY_cron,  CentralDailyReportSender.DEFAULT_cron);
			_logger.info("Adding 'Central Daily Summary Report' scheduling with cron entry '" + cron + "', human readable '" + CronUtils.getCronExpressionDescription(cron) + "'.");
			_scheduler.schedule(cron, new CentralDailyReportSender());
		}
		
		
		//--------------------------------------------
		// Daily Summary Report File Writer
		//--------------------------------------------
		boolean dsrPriorityFileWriterStart = Configuration.getCombinedConfiguration().getBooleanProperty(DsrPriorityFileWriter.PROPKEY_start, DsrPriorityFileWriter.DEFAULT_start);
		if (dsrPriorityFileWriterStart)
		{
			String cron  = Configuration.getCombinedConfiguration().getProperty(DsrPriorityFileWriter.PROPKEY_cron,  DsrPriorityFileWriter.DEFAULT_cron);
			_logger.info("Adding 'Daily Summary Report File Writer' scheduling with cron entry '" + cron + "', human readable '" + CronUtils.getCronExpressionDescription(cron) + "'.");
			_scheduler.schedule(cron, new DsrPriorityFileWriter());
		}
		
		
		//--------------------------------------------
		// Start the scheduler
		//--------------------------------------------
		_logger.info("Starting scheduler thread.");
		//_scheduler.setName("cron4j-sched"); // this would have been nice...
		_scheduler.setDaemon(true);
		_scheduler.start();
	}

	public static void stopScheduler() 
	throws Exception
	{
		_logger.info("Stopping scheduler thread.");
		_scheduler.stop();
	}

	
	//-------------------------------------------------------------------------------
	//-- DbxCentral Local Metrics (Host Monitoring)
	//-------------------------------------------------------------------------------
	private static LocalMetricsCollectorThread _localMetrics;

	public static void startLocalMetricsMonitor() 
	throws Exception
	{
		boolean startLocalMetricsCollector = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_startLocalMetricsCollector, DEFAULT_startLocalMetricsCollector);
		if (startLocalMetricsCollector)
		{
			_logger.info("Starting Local Metrics Monitoring thread.");
			
			// Set Specific Alarm Thresholds/Periods for some alarms (since the Daily Summary Reports are taking A LOT of resources)
			setOverrideDefaultLocalMetricsAlarmHandling();
			
			LocalMetricsCounterController cc = new LocalMetricsCounterController();
			CounterController.setInstance(cc);
			
			_localMetrics = new LocalMetricsCollectorThread( cc );
			_localMetrics.init(false);
			_localMetrics.start();
		}
	}

	public static void stopLocalMetricsMonitor()
	throws Exception
	{
		// Close the spool first: it waits for a save in progress (an interrupt while H2 writes could harm the spool file)
		LocalMetricsSpool.close();

		if (_localMetrics != null)
		{
			_logger.info("Stopping Local Metrics Monitoring thread.");
			_localMetrics.shutdown();
			_localMetrics = null;
		}
	}

	/**
	 * At shutdown with H2 'SHUTDOWN DEFRAG' or 'SHUTDOWN COMPACT' (which can take hours): let Local Metrics save to a spool database while DBX_CENTRAL is stopped.<br>
	 * The spool is copied into DBX_CENTRAL after the restart, see {@link LocalMetricsSpool}.<br>
	 * On any other shutdown, or if the spool can't be opened, Local Metrics is stopped now (as before).
	 */
	private static void switchLocalMetricsToSpool()
	throws Exception
	{
		if (_localMetrics == null)
			return;

		ConnectionProp mainConnProp = null;
		if (CentralPcsWriterHandler.hasInstance())
		{
			for (ICentralPersistWriter pw : CentralPcsWriterHandler.getInstance().getWriters())
			{
				if (pw instanceof CentralPersistWriterJdbc)
					mainConnProp = ((CentralPersistWriterJdbc) pw).getStorageConnectionProps();
			}
		}

		// Only a long H2 shutdown needs the spool (a normal 'SHUTDOWN' takes seconds)
		boolean isH2 = mainConnProp != null && mainConnProp.getUrl() != null && mainConnProp.getUrl().startsWith("jdbc:h2:");
		H2ShutdownType h2ShutdownType = CentralPersistWriterJdbc.getRequestedH2ShutdownType();
		boolean longShutdown = isH2 && (h2ShutdownType == H2ShutdownType.DEFRAG || h2ShutdownType == H2ShutdownType.COMPACT);

		if ( ! longShutdown || ! LocalMetricsSpool.open(mainConnProp) )
		{
			stopLocalMetricsMonitor();
			return;
		}

		// Samples still waiting in the queue would be discarded when the writer stops: save them to the spool
		if (CentralPcsWriterHandler.hasInstance())
		{
			List<PersistContainer> queued = CentralPcsWriterHandler.getInstance().drainLocalMetricsQueue();
			for (PersistContainer pc : queued)
				LocalMetricsSpool.save(pc);

			if ( ! queued.isEmpty() )
				_logger.info("Local Metrics spool: saved " + queued.size() + " queued samples to the spool.");
		}
	}

	/**
	 * Override some Alarm settings for Local Metrics.<br>
	 * Only change if it's the default value (not changed by any other configuration)<br>
	 * <p>
	 * The setting will be done using <code>System.setProperty(key, val)</code> which is the <b>last</b> level we check in <code>Configuration.getCombinedConfiguration()</code>
	 */
	private static void setOverrideDefaultLocalMetricsAlarmHandling()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		String tmpPropKey    = "";
		String tmpPropVal    = "";
		String tmpPropDefVal = CountersModel.DEFAULT_ALARM_isSystemAlarmsForColumnInTimeRange;
		String newPropDefVal = "!* 0 * * *"; // NOT between 00:00 and 01:00 or "At every minute past hour 0" -- https://crontab.guru/#*_0_*_*_*
		
		String newPropDefDesc = CronUtils.getCronExpressionDescriptionForAlarms(newPropDefVal);

//		public static final String  PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange = "<CMNAME>.alarm.system.enabled.<COLNAME>.timeRange.cron";
//		public static final String  DEFAULT_ALARM_isSystemAlarmsForColumnInTimeRange = "* * * * *";

		
		//-----------------------
		// Adjusted Load Average
		//-----------------------

		//----------------------- adjLoadAverage_1Min
		tmpPropKey = CountersModel.replaceCmAndColName(CmOsUptime.CM_NAME, CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, CmOsUptime.ALARM_NAME_adjLoadAverage_1Min);
		tmpPropVal = conf.getProperty(tmpPropKey);
		if ( tmpPropVal == null )
		{
			_logger.info("Local Metrics: No configuration for '" + tmpPropKey + "' was set. Overriding the default '" + tmpPropDefVal + "' with value '" + newPropDefVal + "'  #-- desc: " + newPropDefDesc);
			System.setProperty(tmpPropKey, newPropDefVal);
		}

		//----------------------- adjLoadAverage_5Min
		tmpPropKey = CountersModel.replaceCmAndColName(CmOsUptime.CM_NAME, CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, CmOsUptime.ALARM_NAME_adjLoadAverage_5Min);
		tmpPropVal = conf.getProperty(tmpPropKey);
		if ( tmpPropVal == null )
		{
			_logger.info("Local Metrics: No configuration for '" + tmpPropKey + "' was set. Overriding the default '" + tmpPropDefVal + "' with value '" + newPropDefVal + "'  #-- desc: " + newPropDefDesc);
			System.setProperty(tmpPropKey, newPropDefVal);
		}

		//----------------------- adjLoadAverage_15Min
		tmpPropKey = CountersModel.replaceCmAndColName(CmOsUptime.CM_NAME, CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, CmOsUptime.ALARM_NAME_adjLoadAverage_15Min);
		tmpPropVal = conf.getProperty(tmpPropKey);
		if ( tmpPropVal == null )
		{
			_logger.info("Local Metrics: No configuration for '" + tmpPropKey + "' was set. Overriding the default '" + tmpPropDefVal + "' with value '" + newPropDefVal + "'  #-- desc: " + newPropDefDesc);
			System.setProperty(tmpPropKey, newPropDefVal);
		}



		//-----------------------
		// Swapping
		//-----------------------

		//----------------------- Swapping
		tmpPropKey = CountersModel.replaceCmAndColName(CmOsVmstat.CM_NAME, CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, CmOsVmstat.ALARM_NAME_Swapping);
		tmpPropVal = conf.getProperty(tmpPropKey);
		if ( tmpPropVal == null )
		{
			_logger.info("Local Metrics: No configuration for '" + tmpPropKey + "' was set. Overriding the default '" + tmpPropDefVal + "' with value '" + newPropDefVal + "'  #-- desc: " + newPropDefDesc);
			System.setProperty(tmpPropKey, newPropDefVal);
		}

		//----------------------- SwapThrashing
		tmpPropKey = CountersModel.replaceCmAndColName(CmOsVmstat.CM_NAME, CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, CmOsVmstat.ALARM_NAME_SwapThrashing);
		tmpPropVal = conf.getProperty(tmpPropKey);
		if ( tmpPropVal == null )
		{
			_logger.info("Local Metrics: No configuration for '" + tmpPropKey + "' was set. Overriding the default '" + tmpPropDefVal + "' with value '" + newPropDefVal + "'  #-- desc: " + newPropDefDesc);
			System.setProperty(tmpPropKey, newPropDefVal);
		}


		//---- (Windows) -------- Swapping
		tmpPropKey = CountersModel.replaceCmAndColName(CmOsMeminfo.CM_NAME, CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, CmOsMeminfo.ALARM_NAME_Swapping);
		tmpPropVal = conf.getProperty(tmpPropKey);
		if ( tmpPropVal == null )
		{
			_logger.info("Local Metrics: No configuration for '" + tmpPropKey + "' was set. Overriding the default '" + tmpPropDefVal + "' with value '" + newPropDefVal + "'  #-- desc: " + newPropDefDesc);
			System.setProperty(tmpPropKey, newPropDefVal);
		}

		//---- (Windows) -------- SwapThrashing
		tmpPropKey = CountersModel.replaceCmAndColName(CmOsMeminfo.CM_NAME, CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, CmOsMeminfo.ALARM_NAME_SwapThrashing);
		tmpPropVal = conf.getProperty(tmpPropKey);
		if ( tmpPropVal == null )
		{
			_logger.info("Local Metrics: No configuration for '" + tmpPropKey + "' was set. Overriding the default '" + tmpPropDefVal + "' with value '" + newPropDefVal + "'  #-- desc: " + newPropDefDesc);
			System.setProperty(tmpPropKey, newPropDefVal);
		}
	}
	
	
	//-------------------------------------------------------------------------------
	//-- Local PCS File Reader (Directory Receiver)
	//-- (if DbxCollectors do NOT use "http://localhost:8080/api/pcs/receiver" then they may send/place it as a FILE if on same host as DbxCentral)
	//-------------------------------------------------------------------------------
	public static void startLocalPcsDirectoryReceiver() 
	throws Exception
	{
		boolean forceStart = Configuration.getCombinedConfiguration().getBooleanProperty(CentralPcsDirectoryReceiver.PROPKEY_forceStart, CentralPcsDirectoryReceiver.DEFAULT_forceStart);
		String  receiveDir = CentralPcsDirectoryReceiver.getResolvedStorageDir();

		if (forceStart || FileUtils.isDirectoryCreated(receiveDir))
		{
			CentralPcsDirectoryReceiver.startWatcher(receiveDir);
		}
		else
		{
			_logger.info("Note: The Local PCS Directory Receiver was NOT started. To start this: create the directory '" + receiveDir + "' or set property '" + CentralPcsDirectoryReceiver.PROPKEY_forceStart + " = true'.");

			// The directory may be created later: a collector with 'PersistWriterToDbxCentral.writer.type = file' creates it at its start
			// (for example after a reboot that emptied /tmp, when DbxCentral starts before the collectors).
			// Check now and then, and start the receiver when it exists. The files written meanwhile are read when it starts.
			int checkMinutes = Configuration.getCombinedConfiguration().getIntProperty(CentralPcsDirectoryReceiver.PROPKEY_checkDirIntervalMinutes, CentralPcsDirectoryReceiver.DEFAULT_checkDirIntervalMinutes);
			if (checkMinutes > 0)
			{
				_logger.info("The Local PCS Directory Receiver will be started when the directory '" + receiveDir + "' exists. Checking every " + checkMinutes + " minutes (property '" + CentralPcsDirectoryReceiver.PROPKEY_checkDirIntervalMinutes + "', 0 = do not check).");

				Thread checkThread = new Thread(() ->
				{
					while (true)
					{
						try { Thread.sleep(checkMinutes * 60_000L); }
						catch (InterruptedException ex) { return; }

						if (FileUtils.isDirectoryCreated(receiveDir))
						{
							_logger.info("The directory '" + receiveDir + "' has been created. Starting the Local PCS Directory Receiver.");
							CentralPcsDirectoryReceiver.startWatcher(receiveDir);
							return;
						}
					}
				}, "PcsDirectoryReceiverStarter");
				checkThread.setDaemon(true);
				checkThread.start();
			}
		}
	}

	public static void stopLocalPcsDirectoryReceiver() 
	throws Exception
	{
		CentralPcsDirectoryReceiver.stopWatcher();
	}

	
	//-------------------------------------------------------------------------------
	//-- Start Web Server
	//-------------------------------------------------------------------------------
	private static void startWebServer()
	throws Exception
	{
		File webDir = new File( getAppHomeDir() + File.separatorChar + "resources" + File.separatorChar + "WebContent");
		if ( ! webDir.exists() )
		{
			throw new Exception("The WEB Content directory '" + webDir + "' can't be found... Check env DBXTUNE_HOME and/or DBXTUNE_CENTRAL_HOME");
		}
		
		startWebServerJetty();
//		startWebServerTomcat();
	}

	public static void stopWebServer() 
	throws Exception
	{
		if (_server == null)
			return;
		
		// Try to stop the Web Service in it's own thread, so we can detect any timeout
		// NOTE: We might have to create/allocate the thread "up-front" we might not have memory here...
		_server.setStopTimeout(10_000L);
		Thread stopWebServerThread = new Thread("WebSeverStop")
		{
			@Override
			public void run()
			{
				try 
				{
					_logger.info("Initiating stop on the WebServer.");
					_server.stop();
					_logger.info("Stop on the WebServer is now complete");
				} 
				catch (Exception ex) 
				{
					_logger.error("Problem when trying to stop the WebServer.", ex);
				}
			}
		};
		// Wait for the above thread to do the shutdown.
		long webShutdownTimeout = 15_000L;
		long webShutdownStartTime = System.currentTimeMillis();
		stopWebServerThread.setDaemon(true);
		stopWebServerThread.start();
		stopWebServerThread.join(webShutdownTimeout);
		long webShutdownMs = TimeUtils.msDiffNow(webShutdownStartTime);
		if ( webShutdownMs >= webShutdownTimeout)
		{
			_logger.info("Problems shutting down WebServer, Timedout waiting after " + webShutdownMs + " ms. Continuing with the shutdown sequence.");
		}
	}

//	private static void convertPemToPkcs12(File certFile, File keyFile, File chainFile, File outputFile, String password) 
//	throws Exception
//	{
//		ProcessBuilder pb = new ProcessBuilder(
//				"openssl", "pkcs12", "-export",
//				"-in", certFile.getAbsolutePath(),
//				"-inkey", keyFile.getAbsolutePath(),
//				"-out", outputFile.getAbsolutePath(),
//				"-name", "jetty",
//				"-passout", "pass:" + password
//		);
//
//		if (chainFile.exists())
//		{
//			pb.command().add("-certfile");
//			pb.command().add(chainFile.getAbsolutePath());
//		}
//
//		Process process = pb.start();
//		int exitCode = process.waitFor();
//
//		if (exitCode != 0)
//		{
//			throw new RuntimeException("Failed to convert PEM to PKCS12. Exit code: " + exitCode);
//		}
//
//		_logger.info("Successfully converted PEM files to PKCS12 keystore: " + outputFile);
//	}

	public static int getWebHttpPort()
	{
		if (PlatformUtils.isWindows())
		{
			return Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_WEB_PORT_WINDOWS, DEFAULT_WEB_PORT_WINDOWS);
		}
		return Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_WEB_PORT, DEFAULT_WEB_PORT);
	}
	public static int getWebHttpsPort()
	{
		if (PlatformUtils.isWindows())
		{
			return Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_WEB_SSL_PORT_WINDOWS, DEFAULT_WEB_SSL_PORT_WINDOWS);
		}
		return Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_WEB_SSL_PORT, DEFAULT_WEB_SSL_PORT);
	}

	/**
	 * Configure and start the Jetty WebServer Engine
	 * @throws Exception
	 */
	private static void startWebServerJetty()
	throws Exception
	{
		// Create and Configure -- Add: Handlers like: Static and Servlets
		_server = WebServerInitializerJetty.createServer();
		
		// Starting the Server
		_server.start();
		_logger.info("Started 'Jetty' as Web server.");

		// Print it's configuration (can possibly removed, but keeping for debug purposes)
		_logger.info("Web server 'Jetty' configuration. \n" + _server.dump());
	}

//	private static void startWebServerJetty__OLD()
//	throws Exception
//	{
////		System.out.println("jetty.home    = '" + System.getProperty("jetty.home")     + "'.");
////		System.out.println("jetty.VERSION = '" + org.eclipse.jetty.util.Jetty.VERSION + "'.");
//		_logger.info("jetty.home = '"    + System.getProperty("jetty.home")     + "'.");
//		_logger.info("jetty.VERSION = '" + org.eclipse.jetty.util.Jetty.VERSION + "'.");
//		
//		// Start the webserver
//
//		// https://examples.javacodegeeks.com/enterprise-java/jetty/jetty-web-xml-configuration-example/
//		if (true)
//		{
////			Server server = new Server(8080);
////			int port    = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_WEB_PORT    , DEFAULT_WEB_PORT);
////			int sslPort = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_WEB_SSL_PORT, DEFAULT_WEB_SSL_PORT);
//			int port    = getWebHttpPort();
//			int sslPort = getWebHttpsPort();
//			_server = new Server(port);
//
//			HttpConfiguration httpConfig = new HttpConfiguration();
//			httpConfig.setSendServerVersion(false); // disables 'Server' header
//			httpConfig.setSendXPoweredBy(false);    // disables 'X-Powered-By' header
//			
//			// Configure SSL with PEM files
//			String sslFilePath = getAppConfDir() + "/ssl"; // must contain: 'cert.pem', 'key.pem', (optional) 'chain.pem'
//			File   sslFileFile = new File(sslFilePath);
//			if (sslFileFile.exists())
//			{
//				File sslFileCertFile  = new File(sslFilePath + "/cert.pem");
//				File sslFileKeyFile   = new File(sslFilePath + "/key.pem");
//				File sslFileChainFile = new File(sslFilePath + "/chain.pem");
//
//				boolean doSslConfig = true;
//				if (sslFileCertFile.exists())
//				{
//					_logger.info("Found SSL 'Certificate' file 'cert.pem' at '" + sslFileCertFile + "'.");
//				}
//				else
//				{
//					_logger.info("SSL will NOT be configured. Missing 'Certificate' file '" + sslFileCertFile + "'.");
//					doSslConfig = false;
//				}
//
//				if (sslFileKeyFile.exists())
//				{
//					_logger.info("Found SSL 'Private Key' file 'key.pem' at '" + sslFileKeyFile + "'.");
//				}
//				else
//				{
//					_logger.info("SSL will NOT be configured. Missing 'Private Key' file '" + sslFileKeyFile + "'.");
//					doSslConfig = false;
//				}
//
//				if (sslFileChainFile.exists())
//				{
//					_logger.info("Found optional SSL 'CA Chain' file '" + sslFileChainFile + "', which also will be used for CA Chain.");
//				}
//
//				if (doSslConfig)
//				{
//					_logger.info("SSL will be configured at port " + sslPort + ", using files ('cert.pem', 'key.pem', optional:'chain.pem') in directory '" + sslFileFile + "'.");
//
//					File keystoreFile        = new File(sslFilePath + "/keystore.p12");
//					File keystoreRefreshFile = new File(sslFilePath + "/keystore.p12.refresh");
//					String keystorePassword  = "SmslTVkv21GS5NJdQXxP"; // Consider making this configurable
//
//					try
//					{
//						boolean createNewKeyStoreFile = false;
//
//						// If we do NOT have a KeyStore file
//						if ( ! keystoreFile.exists() )
//						{
//							createNewKeyStoreFile = true;
//						}
//						
//						// Or if the PEM file has changed...
//						// FIXME: We need to save the last date of 'cert.pem' and check if we got any new file (save it in a properties file)
//						//  DONE: I did a simpler solution, if the file 'keystore.p12.refresh' exists... Then do refresh... Not as good as saving the time... But it's at least something...
//						if (keystoreRefreshFile.exists())
//						{
//							_logger.info("Found signal file '" + keystoreRefreshFile + "' to recreate SSL Certificate File '" + sslFileCertFile + ". So lets convert the new PEM files to PKCS12 keystore...");
//
//							// Delete the 'signal/refresh' and 'keystoreFile' file: 
//							keystoreRefreshFile.delete();
//							keystoreFile.delete();
//
////							_logger.info("The SSL Certificate File '" + sslFileCertFile + "' has changed (lastKnownDate='', newDate=''). So lets convert the new PEM files to PKCS12 keystore...");
//							createNewKeyStoreFile = true;
//						}
//
//						// Convert PEM to PKCS12 if not already done
//						if ( createNewKeyStoreFile )
//						{
//							_logger.info("Converting PEM files to PKCS12 keystore...");
//							convertPemToPkcs12(sslFileCertFile, sslFileKeyFile, sslFileChainFile, keystoreFile, keystorePassword);
//						}
//
//						SslContextFactory.Server sslContextFactory = new SslContextFactory.Server();
//						sslContextFactory.setKeyStorePath(keystoreFile.getAbsolutePath());
//						sslContextFactory.setKeyStorePassword(keystorePassword);
//						sslContextFactory.setKeyStoreType("PKCS12");
//						sslContextFactory.setKeyManagerPassword(keystorePassword);
//
//						httpConfig.addCustomizer(new SecureRequestCustomizer());
//
//						ServerConnector sslConnector = new ServerConnector(
//								_server,
//								new SslConnectionFactory(sslContextFactory, "http/1.1"),
//								new HttpConnectionFactory(httpConfig)
//						);
//						sslConnector.setPort(sslPort);
//						_server.addConnector(sslConnector);
//						
//					}
//					catch (Exception ex)
//					{
//						_logger.error("Failed to configure SSL", ex);
//					}
//
//					boolean useOldCode = false;
//					if (useOldCode)
//					{
//						SslContextFactory.Server sslContextFactory = new SslContextFactory.Server();
//				        sslContextFactory.setKeyStoreType("PEM");
//				        sslContextFactory.setKeyStorePath(sslFilePath);  // must contain cert.pem, key.pem, (optional) chain.pem
////				        sslContextFactory.setCertChainPath(sslFileCertFile);      // your public cert or full chain "cert.pem"
////				        sslContextFactory.setKeyPath(sslFileKeyFile);             // your private key "key.pem"
////				        if (sslFileChainFile.exists())
////				        {
////					        sslContextFactory.setTrustStoreType("PEM");               // optional for client auth
////					        sslContextFactory.setTrustStorePath(sslFileChainFile);    // CA chain, optional "chain.pem"
////				        }
//						
//						httpConfig.addCustomizer(new SecureRequestCustomizer());
//
//						ServerConnector sslConnector = new ServerConnector(
//								_server,
//								new SslConnectionFactory(sslContextFactory, "http/1.1"),
//								new HttpConnectionFactory(httpConfig)
//			            );
//						sslConnector.setPort(sslPort);
//						_server.addConnector(sslConnector);
//					}
//				}
//			}
//			else
//			{
//				_logger.info("SSL will NOT be configured. The directory '" + sslFileFile + "' does NOT EXISTS. Which should hold 'Certificate' file 'cert.pem' and 'Private Key' file 'key.pem' (possibly 'CA Chain' file 'chain.pem').");
//			}
//			
//			
//			// Handler for multiple web apps
////			HandlerCollection handlers = new HandlerCollection();
//	 
////			// Creating the first web application context
////			WebAppContext webapp1 = new WebAppContext();
////			webapp1.setResourceBase("C:\\projects\\DbxTune\\resources\\WebContent");
////			webapp1.setContextPath("/");
//////			webapp1.setDefaultsDescriptor("src/main/webdefault/webdefault.xml");
////			handlers.addHandler(webapp1);
//			
//			// Enable Debugging
////			org.eclipse.jetty.util.log.Log.setLog(new org.eclipse.jetty.util.log.StdErrLog());
////			org.eclipse.jetty.util.log.Log.getLog().setDebugEnabled(true);
//
//			
//			String webDir = getAppWebDir();
//
//			// Check if "webDir" contains any symbolic links
//			Path webDirOriginPath   = Paths.get(webDir);
//			Path webDirResolvedPath = Paths.get(webDir).toRealPath();
//			if ( ! webDirOriginPath.equals(webDirResolvedPath) )
//			{
//				webDir = webDirResolvedPath.toString();
//				_logger.info("Found that 'WebAppDir' contains symlinks, which was resolved to '" + webDir + "'. Origin value was '" + webDirOriginPath + "'.");
//			}
//
//			WebAppContext webapp1 = WebServerInitializerJetty.createWebApp(webDir);
//
////--------- BEGIN: Keeping old code for a while -- The below now lives in: WebServerInitializerJetty.createWebApp(webDir);
//// BUT WE NEEED TO CLEANUP ALOT OF STUFF IN HERE...
////			WebAppContext webapp1 = new WebAppContext();
////			webapp1.setDescriptor(webDir + "/WEB-INF/web.xml");
////			webapp1.setResourceBase(webDir);
////			webapp1.setContextPath("/");
////			webapp1.setWelcomeFiles(new String[]{"index.html"});
//////			webapp1.setInitParameter("aliases", "true");  // Enables symlink following
////			webapp1.getInitParams().put("org.eclipse.jetty.servlet.Default.useFileMappedBuffer", "false");
////			webapp1.getInitParams().put("org.eclipse.jetty.servlet.Default.dirAllowed", "false");
//////			webapp1.getServletContext().getContextHandler().setMaxFormContentSize(10000000);
////			webapp1.getServletContext().getContextHandler().setMaxFormContentSize(-1);
////
////
////			webapp1.setParentLoaderPriority(true);
////
////			webapp1.addFilter(MandatoryLoginFilter.class, "/*", EnumSet.of(DispatcherType.REQUEST, DispatcherType.FORWARD));
////--------- BEGIN: Keeping old code for a while
//			
//
////			InterceptExceptionsFilter interceptFilter = new InterceptExceptionsFilter();
////			webapp1.addFilter(InterceptExceptionsFilter.class, "/*", EnumSet.of(DispatcherType.INCLUDE, DispatcherType.REQUEST));
//
////	        // The below 4 lines is to get JSP going????
////	        webapp1.setAttribute("org.eclipse.jetty.server.webapp.ContainerIncludeJarPattern",".*/[^/]*jstl.*\\.jar$");
////	        org.eclipse.jetty.webapp.Configuration.ClassList classlist = org.eclipse.jetty.webapp.Configuration.ClassList.setServerDefault(_server);
////	        classlist.addAfter("org.eclipse.jetty.webapp.FragmentConfiguration", "org.eclipse.jetty.plus.webapp.EnvConfiguration", "org.eclipse.jetty.plus.webapp.PlusConfiguration");
////	        classlist.addBefore("org.eclipse.jetty.webapp.JettyWebXmlConfiguration", "org.eclipse.jetty.annotations.AnnotationConfiguration");
//
////			handlers.addHandler(webapp1);
//
////			// Creating the second web application context
////			WebAppContext webapp2 = new WebAppContext();
////			webapp2.setResourceBase("src/main/webapp2");
////			webapp2.setContextPath("/webapp2");
////			webapp2.setDefaultsDescriptor("src/main/webdefault/webdefault.xml");
////			handlers.addHandler(webapp2);
//
////-----------------------------------------------------
//// Possibly we can learn something from this:
////https://github.com/jetty-project/embedded-jetty-cookbook/tree/master/src/main/java/org/eclipse/jetty/cookbook
////-----------------------------------------------------
//	
//			// Creating the LoginService for the realm
//			DbxCentralRealm loginService = new DbxCentralRealm("DbxTuneCentralRealm");
//
////			// Creating the LoginService for the realm
////			HashLoginService loginService = new HashLoginService("DbxTuneCentralRealm");
////
////			// Setting the realm configuration there the users, passwords and roles reside
////			String userFile = Configuration.getCombinedConfiguration().getProperty("realm.users.file", webDir + "/dbxtune_central_users.txt");
//			// The above file should look like:
//			// admin: admin,admin,user
//			//user1: user1pass,user
//
////			loginService.setConfig(userFile);
////			_logger.info("Web Autentication. Using property 'realm.users.file', which is set to '" + userFile + "'.");
//////			loginService.setConfig("/projects/DbxTune/resources/WebContent/dbxtune_central_users.txt");
//////			Map<String, UserIdentity> userMap = new HashMap<>();
//////			userMap.put("xxx", new UserIdentity()
//////			loginService.setUsers();
//
//			// Appending the loginService to the Server
//			_server.addBean(loginService);
//
//			// Adding the handlers to the server
////			_server.setHandler(handlers);
//			_server.setHandler(webapp1);
//
//
//			// Configuring Jetty Request Logs
//			// If we only want to log ERRORS look at: https://stackoverflow.com/questions/68737248/how-to-override-request-logging-mechanism-in-jetty-11-0-6
//			boolean createRequestLog = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_web_createRequestLog, DEFAULT_web_createRequestLog);
//			if (createRequestLog)
//			{
//				String requestLogFormat = "%{client}a - %u %{yyyy-MM-dd HH:mm:ss.SSS XXX}t '%r' %s %O '%{Referer}i' '%{User-Agent}i' '%C'";
////				String requestLogFormat = CustomRequestLog.EXTENDED_NCSA_FORMAT;
//				CustomRequestLog customRequestLog = new CustomRequestLog(getAppLogDir() + File.separatorChar + "DbxCentral.web.request.yyyy_mm_dd.log", requestLogFormat);
//				_server.setRequestLog(customRequestLog);
//				
//				Writer tmpWriter = customRequestLog.getWriter();
//				if (tmpWriter instanceof RequestLogWriter)
//				{
//					RequestLogWriter writer = (RequestLogWriter) tmpWriter;
//					
//					int retainDays = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_web_createRequestLog_retainDays, DEFAULT_web_createRequestLog_retainDays);
//					writer.setRetainDays(retainDays);
//
//					_logger.info("Web Access/Request log file: name='"      + writer.getFileName() + "'.");
//					_logger.info("Web Access/Request log file: retainDays=" + writer.getRetainDays());
//					_logger.info("Web Access/Request log file: can be disabled using: " + PROPKEY_web_createRequestLog + " = false");
//				}
//			}
//
//			_server.setStopAtShutdown(true);
//
//			// Starting the Server
//			_server.start();
//			_logger.info("Started 'Jetty' as Web server.");
//
//			_logger.info("Web server 'Jetty' configuration. \n" + _server.dump());
////			_server.dumpStdErr();
//			
//			//server.join();
//		}
//		
//		// https://wiki.eclipse.org/Jetty/Tutorial/Embedding_Jetty
//		//TEST THE ABOVE
//	}
	
	public static class InterceptExceptionsFilter implements javax.servlet.Filter
	{
		@Override
		public void init(FilterConfig filterConfig) throws ServletException
		{
			_logger.info("Initializing 'InterceptExceptionsFilter' to intercept Exceptions and possible do restart of the server. filterConfig=" + filterConfig);
		}

		@Override
		public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) 
		throws IOException, ServletException
		{
			try 
			{
//System.out.println(">>>>> InterceptExceptionsFilter.doFilter(): request=|" + request + "|, response=|" + response + "|, chain=|" + chain + "|.");
				chain.doFilter(request, response);
//System.out.println("<<<<< InterceptExceptionsFilter.doFilter(): request=|" + request + "|, response=|" + response + "|, chain=|" + chain + "|.");
			} 
			catch (Throwable ex) 
			{
				inspectException(ex);

				throw ex;
//				if (ex instanceof IOException) 
//				{
//					throw (IOException) ex;
//				} 
//				else if (ex instanceof ServletException) 
//				{
//					throw (ServletException) ex;
//				} 
//				else if (ex instanceof RuntimeException) 
//				{
//					throw (RuntimeException) ex;
//				} 
//				else 
//				{
//					//This should never be hit
//					throw new RuntimeException("Unexpected Exception", ex);
//				}
		    }
		}

		private void inspectException(Throwable ex)
		{
//			ex.printStackTrace();
			_logger.info("InterceptExceptionsFilter is inspecting an Exception |" + ex + "|.");;

			// Loop some chained exceptions (max 500, so we do not end up in an infinitive loop here)
			for (int cnt = 0; ex != null && cnt < 500; cnt++)
			{
				if (ex instanceof RuntimeException && "DUMMY-SIMULATE-OutOfMemoryError".equals(ex.getMessage()))
				{
					ShutdownHandler.shutdownWithRestart("Caught 'DUMMY-SIMULATE-OutOfMemoryError' Exception when in a Web Request.");
				}

				if (ex instanceof SQLException)
				{
					SQLException sqlEx = (SQLException) ex;

					// org.h2.jdbc.JdbcSQLNonTransientConnectionException: The database has been closed [90098-214]
					if (sqlEx.getMessage() != null && sqlEx.getMessage().contains("[90098-"))
					{
						_logger.info("InterceptExceptionsFilter found Exception |" + ex + "|, which we made the decition to Restart the server.");;
						ShutdownHandler.shutdownWithRestart("Caught SQLException '" + sqlEx.getMessage() + "' when in a Web Request.");
					}

					// Possibly also check for: java.sql.SQLNonTransientConnectionException
					// BUT: I don't think that many Vendors has implemented any java.sql "Sub classes of SQLException" 
					//      I have only seen H2 so far, most just throws SQLException with a SQLState set to "something"
				}
				else if (ex instanceof OutOfMemoryError)
				{
					System.out.println("*********************** OutOfMemoryError ************************ TIME TO RESTART **************** cnt=" + cnt);
					_logger.info("InterceptExceptionsFilter found Exception |" + ex + "|, which we made the decition to Restart the server.");;
					ShutdownHandler.shutdownWithRestart("Caught 'OutOfMemoryError' Exception when in a Web Request.");
				}

				ex = ex.getCause();
//				System.out.println("**** InterceptExceptionsFilter.doCustomErrorLogging(): Exceptins Loop counter=" + cnt);
			}
		}

		@Override
		public void destroy()
		{
			_logger.info("destroy 'InterceptExceptionsFilter'.");
		}
		
	}
//	private static void startWebServerTomcat()
//	throws Exception
//	{
////		System.setProperty("DBXTUNE_CENTRAL_HOME", "C:/tmp/DbxTuneCentral/maxm");
////		System.setProperty("catalina.home", new File("./").getAbsolutePath());
//		
//		String webappDirLocation = "resources/WebContent/";
//		Tomcat tomcat = new Tomcat();
//
//		// The port that we should run on can be set into an environment
//		// variable
//		// Look for that variable and default to 8080 if it isn't there.
//		String webPort = System.getenv("PORT");
//		if ( webPort == null || webPort.isEmpty() )
//		{
//			webPort = "8080";
//		}
//		
////		UserDatabaseRealm realm = new UserDatabaseRealm();
////		realm.setRealmPath("C:\\Users\\gorans\\workspace\\TomcatTest\\WebContent\\config\\tomcat-users.xml");
//		
//		System.out.println("tomcat.getHost().getCatalinaHome()='" + tomcat.getHost().getCatalinaHome() + "'");
////		tomcat.getHost().setRealm(realm);
//
////		MemoryRealm realm = new MemoryRealm();
////		UserDatabase ud = (UserDatabase) new InitialContext().lookup("java:comp/env/UserDatabase");
////		ud.createRole("admin", "description");
////		ud.createUser("username", "password", "fullname");
////		ud.createUser("admin", "admin", "fullname");
//
//		
//		tomcat.setPort(Integer.valueOf(webPort));
//
//		System.out.println("configuring app with basedir: " + new File("./" + webappDirLocation).getAbsolutePath());
//		StandardContext ctx = (StandardContext) tomcat.addWebapp("/", new File(webappDirLocation).getAbsolutePath());
//
////		File fileDir1 = new File("www");
////		String baseDir1 = fileDir1.getAbsolutePath();
////		System.out.println("Adding context2: " + baseDir1 + ", exists=" + fileDir1.exists());
////		Context ctx1 = tomcat.addContext("/", baseDir1);
//
////		tomcat.addWebapp("/maxm",   new File("C:\\tmp\\DbxTuneCentral\\maxm").getAbsolutePath());
////		tomcat.addWebapp("/config", new File("C:\\tmp\\DbxTuneCentral\\maxm\\config").getAbsolutePath());
//
//		File fileDir2 = new File("C:\\tmp\\DbxTuneCentral\\maxm\\log");
//		String baseDir2 = fileDir2.getAbsolutePath();
//		System.out.println("Adding context2: " + baseDir2 + ", exists=" + fileDir2.exists());
////		Context ctx2 = tomcat.addContext("/ctx2", baseDir2);
//		StandardContext ctx2 = (StandardContext) tomcat.addWebapp("/log", baseDir2);
//		
//		
////		tomcat.addContext("/log", "C:\\tmp\\DbxTuneCentral\\maxm\\log");
////		tomcat.addContext("/log/*", new File("C:\\tmp\\DbxTuneCentral\\maxm\\log").getAbsolutePath());
//		
////		String srvletName;
////		
////		srvletName = DummyServlet.class.getName();
////		Tomcat.addServlet(ctx, srvletName, new DummyServlet());
////		ctx.addServletMappingDecoded("/xxx", srvletName);
////		
////		srvletName = OverviewServlet.class.getName();
////		Tomcat.addServlet(ctx, srvletName, new OverviewServlet());
////		ctx.addServletMappingDecoded("/overview", srvletName);
////
////		srvletName = AlarmLogServlet.class.getName();
////		Tomcat.addServlet(ctx, srvletName, new AlarmLogServlet());
////		ctx.addServletMappingDecoded("/alarmLog", srvletName);
////
//////		srvletName = HTMLManagerServlet.class.getName();
//////		Tomcat.addServlet(ctx, srvletName, new HTMLManagerServlet());
//////		ctx.addServletMappingDecoded("/manager", srvletName);
//
//		HashMap<String, HttpServlet> map = new HashMap<>();
//		
////		map.put("/xxx",          new DummyServlet());
////		map.put("/overview",     new OverviewServlet());
////		map.put("/alarmLog",     new AlarmLogServlet());
////		map.put("/admin",        new AdminServlet());
////		map.put("/api/receiver", new PcsReceiverServlet());
////		map.put("/tomcat",       new HTMLManagerServlet());
//
//		for (Entry<String, HttpServlet> entry : map.entrySet())
//		{
//			String mapping    = entry.getKey();
//			String srvletName = entry.getValue().getClass().getName();
//
//			System.out.println("Adding servlet mapping '" + mapping + "' using the class/servletName '" + srvletName + "'.");
//			
//			Tomcat.addServlet(ctx, srvletName,entry.getValue());
//			ctx.addServletMappingDecoded(mapping, srvletName);
//		}
//		
//		
////		srvletName = "LogFiles";
////		DefaultServlet defaultServlet = new DefaultServlet()
////		{
//////			protected String pathPrefix = "C:\\tmp\\DbxTuneCentral\\maxm\\log";
////			protected String pathPrefix = "C:\\tmp\\DbxTuneCentral\\maxm";
////			@Override
////			public void init(ServletConfig config) throws ServletException
////			{
////				System.out.println("init(config)...............................");
////				super.init(config);
////				listings = true;
////				
////				if ( config.getInitParameter("pathPrefix") != null )
////				{
////					pathPrefix = config.getInitParameter("pathPrefix");
////				}
////				System.out.println("pathPrefix='" + pathPrefix + "'.");
////			}
////			@Override
////			protected String getRelativePath(HttpServletRequest req)
////			{
////				System.out.println("getRelativePath(): " +  pathPrefix + super.getRelativePath(req));
////				return pathPrefix + super.getRelativePath(req);
////			}
////		};
////		Tomcat.addServlet(ctx, srvletName, defaultServlet);
////		ctx.addServletMappingDecoded("/log/*", srvletName);
//				
//		tomcat.start();
////		tomcat.getServer().await();
//	}
	
	//-------------------------------------------------------------------------------
	//-- Start Alarm Handler
	//-------------------------------------------------------------------------------
	public static void startAlarmHandler()
	throws Exception
	{
		//--------------------------------------------------------
		// ALARM Handling
		//--------------------------------------------------------
//		boolean enableAlarmHandler = Configuration.getCombinedConfiguration().getBooleanProperty(AlarmHandler.PROPKEY_enable, AlarmHandler.DEFAULT_enable);
//		boolean enableAlarmHandler = false; // FIXME: implement/check how often we receive info from each collector, and alarm if it's been to long...
		boolean enableAlarmHandler = true; // FIXME: implement/check how often we receive info from each collector, and alarm if it's been to long...
		if (enableAlarmHandler)
		{
			//--------------------------------------------------------
			// Alarm Handler
			//--------------------------------------------------------
//System.setProperty("AlarmHandler.WriterClass",                 "com.dbxtune.alarm.writers.AlarmWriterToStdout");
//System.setProperty("AlarmHandler.WriterClass",                 "com.dbxtune.alarm.writers.AlarmWriterToStdout, com.dbxtune.alarm.writers.AlarmWriterToFile");
//System.setProperty("AlarmWriterToFile.alarms.active.filename", "c:\\tmp\\DbxCentral_alarm_active.log");
//System.setProperty("AlarmWriterToFile.alarms.log.filename",    "c:\\tmp\\DbxCentral_alarm.log");

			try
			{
				Configuration conf = Configuration.getCombinedConfiguration();
				
				// Initialize the DEFAULT alarm handler
				AlarmHandler ah = new AlarmHandler(AlarmHandler.DEFAULT_INSTANCE);
				AlarmHandler.setInstance(AlarmHandler.DEFAULT_INSTANCE, ah); // Set this before init() if it throws an exception and we are in GUI more, we still want to fix the error...
				ah.init(conf, false, "DBX_CENTRAL", false, true, true); // createTableModelWriter=false, createPcsWriter=true, createToApplicationLog=true
				ah.start();
				
				// Initialize the alarm handler for 'NOT Receiving Information from Collectors'
				AlarmHandler receiverAlarmHandler = new AlarmHandler(ReceiverAlarmCheck.ALARM_HANDLER_NAME);
				AlarmHandler.setInstance(ReceiverAlarmCheck.ALARM_HANDLER_NAME, receiverAlarmHandler); // Set this before init() if it throws an exception and we are in GUI more, we still want to fix the error...
				receiverAlarmHandler.init(conf, false, "DBX_CENTRAL", false, true, true); // createTableModelWriter=false, createPcsWriter=true, createToApplicationLog=true
				receiverAlarmHandler.start();
				
//				String alarmWriters = conf.getProperty(AlarmHandler.PROPKEY_WriterClass);
//				if (StringUtil.hasValue(alarmWriters))
//				{
//					//--------------------------------------------------------
//					// User Defined Alarm Handler
//					// Compiling some dynamic java classes
//					//--------------------------------------------------------
////					UserDefinedAlarmHandler udah = new UserDefinedAlarmHandler();
////					udah.init(conf);
////					UserDefinedAlarmHandler.setInstance(udah);
//
//					// Initialize the alarm handler
//					AlarmHandler ah = new AlarmHandler();
//					AlarmHandler.setInstance(ah); // Set this before init() if it throws an exception and we are in GUI more, we still want to fix the error...
//					ah.init(conf, false, true, true); // createTableModelWriter=false, createPcsWriter=true, createToApplicationLog=true
//					ah.start();
//				}
//				else
//				{
//					_logger.warn("No 'Alarm Writers' was found in the current configuration '" + conf.getFilename() + "'. Alarm Handler will NOT be enabled. To enable the AlarmHandler, please specify any Alarm Writer classes using the configuration key '" + AlarmHandler.PROPKEY_WriterClass + "'.");
//				}
			}
			catch (Exception ex)
			{
				_logger.error("Problems Initializing the Alarm Handler Module", ex);
				throw ex;
			}
		}
	}
	public static void stopAlarmHandler()
	{
		if (AlarmHandler.hasInstance())
		{
			AlarmHandler.getInstance().shutdown();
		}
	}

	public static void startReceiverAlarmChecker()
	throws Exception
	{
		try
		{
			Configuration conf = Configuration.getCombinedConfiguration();
			ReceiverAlarmCheck checker = new ReceiverAlarmCheck();
			
			checker.init(conf);
			checker.start();

			ReceiverAlarmCheck.setInstance(checker);
		}
		catch (Exception ex)
		{
			_logger.error("Problems Initializing the Receiver Alarm Check Module", ex);
			throw ex;
		}
	}
	public static void stopReceiverAlarmChecker() 
	{
		if (ReceiverAlarmCheck.hasInstance())
		{
			ReceiverAlarmCheck.getInstance().shutdown();
		}
	}



	public static final String APP_NAME = "DbxTuneCentral";
	//---------------------------------------------------
	// MAIN
	//---------------------------------------------------
	public static void main(String[] args)
	{
		Version.setAppName(APP_NAME);
		DbxTune.setStartTime();

		Options options = buildCommandLineOptions();
		try
		{
			CommandLine cmd = parseCommandLine(args, options);

			//-------------------------------
			// HELP
			//-------------------------------
			if ( cmd.hasOption("help") )
			{
				printHelp(options, "The option '--help' was passed.");
			}
			//-------------------------------
			// VERSION
			//-------------------------------
			else if ( cmd.hasOption("version") )
			{
				System.out.println();
				System.out.println(Version.getAppName() + " Version: " + Version.getVersionStr() + " JVM: " + System.getProperty("java.version"));
				System.out.println();
			}
			//-------------------------------
			// CREATE APP DIR
			//-------------------------------
			else if ( cmd.hasOption("createAppDir") )
			{
				// Create store dir if it did not exists.
				AppDir.checkCreateAppDir( null, System.out, cmd );
			}
			//-------------------------------
			// Check for correct number of cmd line parameters
			//-------------------------------
			else if ( cmd.getArgs() != null && cmd.getArgs().length > 0 )
			{
//				String error = "Unknown options: " + StringUtil.toCommaStr(cmd.getArgs());
				String error = "Unknown options: " + Arrays.toString(cmd.getArgs());
				printHelp(options, error);
			}
			//-------------------------------
			// Start DbxTune, GUI/NOGUI will be determined later on.
			//-------------------------------
			else
			{
				// Install a shutdown hook.
				installShutdownHandler();
				
				// Initialize some things
				init(cmd);

				// WAIT Here for "anyone" to signal "stop" to the system...
				//   - Servlet request "shutdonw" or "restart" ca be used
				//   - The installed Shutdown Hook can signal "shutdown" on Ctrl-C or kill <pid>
				// Then we can stop the components
				ShutdownHandler.waitforShutdown();

				// Stop various parts of the system
				close();
				
				_logger.info("The server has now been STOPPED.");
			}
		}
		catch (ParseException pe)
		{
			String error = "Error: " + pe.getMessage();
			printHelp(options, error);
			System.exit(1);
		}
		catch (NormalExitException e)
		{
			// This was probably throws when checking command line parameters in the underlying DbxTune initialization: init(cmd)
			// do normal exit
			System.exit(1);
		}
		catch (Exception e)
		{
			System.out.println();
			System.out.println("Error: " + e.getMessage());
			System.out.println();
			System.out.println("Printing a stacktrace, where the error occurred.");
			System.out.println("--------------------------------------------------------------------");
			e.printStackTrace();
			System.out.println("--------------------------------------------------------------------");
			System.exit(1);
		}

		// WAIT FOR SHUTDOWN -- Possibly change this to: if ( no-gui ) { ShutdownHandler.waitforShutdown(); }
		// Note: This method print out: 
		//    1 - Waiting for shutdown on thread...
		//    do: _waitforObject.wait();
		//    2 - AFTER-Waiting for shutdown on thread
// This was grabbed from DbxTune.java, not 100% sure we need it for DbxCentral, we do it slightly different...
//		ShutdownHandler.waitforShutdown();

		// Was the shutdown in restart...
		if (ShutdownHandler.wasRestartSpecified())
		{
			_logger.info("Shutdown with 'restart' was specified, Exiting with return code: " + ShutdownHandler.RESTART_EXIT_CODE);
			System.exit(ShutdownHandler.RESTART_EXIT_CODE);
		}
		else
		{
			_logger.info("Normal shutdown, Exiting with return code: 0");
			System.exit(0);
		}
	}
}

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
package com.dbxtune.mgt;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.BindException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumSet;

import javax.servlet.DispatcherType;

import org.apache.commons.lang3.RandomStringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.ErrorHandler;
import org.eclipse.jetty.servlet.DefaultServlet;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.eclipse.jetty.util.thread.QueuedThreadPool;

import com.dbxtune.central.controllers.AseDeadlockParseServlet;
import com.dbxtune.central.controllers.Db2DeadlockParseServlet;
import com.dbxtune.central.controllers.DeadlockAseServlet;
import com.dbxtune.central.controllers.DeadlockDb2Servlet;
import com.dbxtune.central.controllers.DeadlockMySqlServlet;
import com.dbxtune.central.controllers.DeadlockOracleServlet;
import com.dbxtune.central.controllers.DeadlockPostgresServlet;
import com.dbxtune.central.controllers.DeadlockSqlServerServlet;
import com.dbxtune.central.controllers.MySqlDeadlockParseServlet;
import com.dbxtune.central.controllers.OracleDeadlockParseServlet;
import com.dbxtune.central.controllers.PostgresDeadlockParseServlet;
import com.dbxtune.central.controllers.ShowplanAseServlet;
import com.dbxtune.central.controllers.ShowplanDb2Servlet;
import com.dbxtune.central.controllers.ShowplanIndexServlet;
import com.dbxtune.central.controllers.ShowplanMySqlServlet;
import com.dbxtune.central.controllers.ShowplanOracleServlet;
import com.dbxtune.central.controllers.ShowplanPostgresServlet;
import com.dbxtune.central.controllers.ShowplanSqlServerServlet;
import com.dbxtune.central.controllers.SqlServerDeadlockParseServlet;
import com.dbxtune.mgt.controllers.LocalModeServlet;
import com.dbxtune.mgt.controllers.LocalPlanHandoffServlet;
import com.dbxtune.utils.DbxEnvironment;
import com.dbxtune.mgt.controllers.ErrorsServlet;
import com.dbxtune.mgt.controllers.ExecSqlServlet;
import com.dbxtune.mgt.controllers.CmDataServlet;
import com.dbxtune.mgt.controllers.CmListServlet;
import com.dbxtune.mgt.controllers.CmForceRefreshServlet;
import com.dbxtune.mgt.controllers.CmNavSampleServlet;
import com.dbxtune.mgt.controllers.DbmsConfigServlet;
import com.dbxtune.mgt.controllers.DdlStorageServlet;
import com.dbxtune.mgt.controllers.QueryStoreServlet;
import com.dbxtune.mgt.controllers.TopSqlServlet;
import com.dbxtune.mgt.controllers.TableInfoServlet;
import com.dbxtune.mgt.controllers.RecordingDatabasesServlet;
import com.dbxtune.mgt.controllers.DeadlockServlet;
import com.dbxtune.mgt.controllers.JobSchedulerServlet;
import com.dbxtune.mgt.controllers.LogLevelServlet;
import com.dbxtune.mgt.controllers.NoGuiConfigGetServlet;
import com.dbxtune.mgt.controllers.NoGuiConfigSetServlet;
import com.dbxtune.mgt.controllers.NoGuiRefreshServlet;
import com.dbxtune.mgt.controllers.NoGuiRestartServlet;
import com.dbxtune.mgt.controllers.NoGuiShutdownServlet;
import com.dbxtune.mgt.controllers.OracleJobSchedulerReport;
import com.dbxtune.mgt.controllers.OracleJobSchedulerTimeline;
import com.dbxtune.mgt.controllers.SqlServerJobSchedulerReport;
import com.dbxtune.mgt.controllers.SqlServerJobSchedulerTimeline;
import com.dbxtune.mgt.controllers.AlarmWriterTryServlet;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

public class NoGuiManagementServer
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	/**
	 * Shared Bearer token used to authenticate collector→Central registration requests.
	 * Both the collector (sender) and DbxCentral (receiver) reference this constant.
	 * Change this value — and redeploy both sides — if the token is ever compromised.
	 * Can be overridden via config property: {@code DbxTune.central.registration.token}
	 */
	@PropDoc(level = Level.ADVANCED, sensitive = true, tools = { "collectors", "central" }, desc = "Shared token the collectors use to authenticate to DbxCentral (collector registration, fetching active alarms and the server group). Must be the same on DbxCentral and on all collectors; change it from the built-in default.")
	public static final String  PROPKEY_collectorRegToken                      = "DbxTune.central.registration.token";
	public static final String  DEFAULT_collectorRegToken                      = "DbxTune-CollectorReg-2026-v1";

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Start the collector's management HTTP server (REST API under `/api/mgt/...`), used by DbxCentral to read and change the collector's configuration, restart it, run reports, etc.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_START                 = "DbxTune.nogui.management.start";
	public static final boolean DEFAULT_NOGUI_MANAGEMENT_START                 = true;

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Address the collector's management HTTP server listens on. `127.0.0.1` = local connections only (DbxCentral on the same host), `0.0.0.0` = all network interfaces.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_listener_address = "DbxTune.nogui.management.http.listener.address";
	public static final String  DEFAULT_NOGUI_MANAGEMENT_http_listener_address = "127.0.0.1";

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "First port the collector's management HTTP server tries; if it is busy the next ports are tried. 0 = any free port.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_listener_port    = "DbxTune.nogui.management.http.listener.port";
	public static final int     DEFAULT_NOGUI_MANAGEMENT_http_listener_port    = 8900;

	@PropDoc(level = Level.ADVANCED, sensitive = true, restartRequired = true, desc = "Authorization value of the collector's management HTTP server (published in the collector's info file). Blank = a random token is generated at each start.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_auth_token       = "DbxTune.nogui.management.http.auth.token";
	public static final String  DEFAULT_NOGUI_MANAGEMENT_http_auth_token       = "";

	@PropDoc(level = Level.INTERNAL, sensitive = true, desc = "Internal: set at startup (as a system property) to the generated Basic authorization value, which the management servlets check. Do not set.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_auth_Basic       = "DbxTune.nogui.management.http.auth.basic";
	public static final String  DEFAULT_NOGUI_MANAGEMENT_http_auth_Basic       = "";

	@PropDoc(level = Level.INTERNAL, sensitive = true, desc = "Internal: set at startup (as a system property) to the generated Bearer authorization value, which the management servlets check. Do not set.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_auth_Bearer      = "DbxTune.nogui.management.http.auth.bearer";
	public static final String  DEFAULT_NOGUI_MANAGEMENT_http_auth_Bearer      = "";

	/** Kill switch: allow DbxCentral's "SQL Query Tool" to run ad-hoc SQL on the monitored DBMS (/api/mgt/exec-sql) */
	@PropDoc(desc = "Allow DbxCentral's SQL Query Tool to run ad-hoc SQL on the monitored DBMS through this collector (`/api/mgt/exec-sql`). false = turned off.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_sqlQueryTool_enabled  = "DbxTune.nogui.management.sqlQueryTool.enabled";
	public static final boolean DEFAULT_NOGUI_MANAGEMENT_sqlQueryTool_enabled  = true;

	/** SQL Query Tool: also allow it when the Collector's login is an admin (sysadmin, superuser, DBA...). At customers the Collector should NOT use a privileged login */
	@PropDoc(desc = "Allow DbxCentral's SQL Query Tool also when the collector's DBMS login is privileged (sysadmin, superuser, DBA, ...). Off by default, a collector should not use a privileged login.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_sqlQueryTool_allowPrivilegedLogin = "DbxTune.nogui.management.sqlQueryTool.allowPrivilegedLogin";
	public static final boolean DEFAULT_NOGUI_MANAGEMENT_sqlQueryTool_allowPrivilegedLogin = false;

	@PropDoc(level = Level.INTERNAL, restartRequired = true, desc = "Debug: write the Jetty configuration of the management HTTP server to the log when it starts.")
	public static final String  PROPKEY_NOGUI_MANAGEMENT_http_onStartup_doDump ="DbxTune.nogui.management.http.onStartup.doDump";
	public static final boolean DEFAULT_NOGUI_MANAGEMENT_http_onStartup_doDump = false;

	/** Hold the "Jetty server" instance in a NO-GUI mode */
	private Server _server;

	/** Port number the server was started on. -1 if not started */
	private int _port = -1;

	/** Host name the server was started on. null if not started */
	private String _listenerHost = null;
	
	/** Auth Token. null if not started */
	private String _authorizationToken = null;
	
	//----------------------------------------------------------------
	// BEGIN: instance
	//----------------------------------------------------------------
	private static NoGuiManagementServer _instance = null;
	public static NoGuiManagementServer getInstance()
	{
		if (_instance == null)
		{
			throw new RuntimeException("DbmsObjectIdCache doesn't have an instance yet, please set with setInstance(instance).");
		}
		return _instance;
	}
	public static void setInstance(NoGuiManagementServer instance)
	{
		_instance = instance;
	}
	public static boolean hasInstance()
	{
		return _instance != null;
	}
	//----------------------------------------------------------------
	// END: instance
	//----------------------------------------------------------------

	public NoGuiManagementServer()
	{
	}

	
	/**
	 * Checks if a specific port is available for listening.
	 * 
	 * @param port the port number to check
	 * @return true if the port is available, false otherwise
	 */
	private static boolean isPortAvailable(int port)
	{
		try (ServerSocket serverSocket = new ServerSocket(port))
		{
			return true;
		}
		catch (IOException e)
		{
			return false;
		}
	}

	/**
	 * Finds the next available port starting from the given port number.
	 * 
	 * @param startPort      the starting port number to check
	 * @param tryNumOfPorts  Number of ports to try before giving up
	 * @return the first available port found
	 * 
	 * @throws IllegalArgumentException if no available port is found
	 */
	public static int findAvailablePort(int startPort, int tryNumOfPorts)
	{
		int maxPort = startPort + tryNumOfPorts;

		if (maxPort > 65535)
			maxPort = 65535;
		
		for (int port = startPort; port <= maxPort; port++)
		{
			if ( isPortAvailable(port) )
			{
				return port;
			}
		}

		throw new IllegalArgumentException("No available port found between " + startPort + " and " + maxPort);
	}
    
    /**
	 * Start the Server
	 */
	public void startServer()
	{
		// Start a HTTP Server so DbxTune Central can "talk" to the NOGUI instance
		boolean doStart = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_NOGUI_MANAGEMENT_START, DEFAULT_NOGUI_MANAGEMENT_START);
//		doStart = false;

		_port = -1;
		_listenerHost = null;
		_authorizationToken = null;

		// Exit if we should NOT start
		if ( ! doStart )
		{
			return;
		}

		int     tryNumOfPorts      = 1_000;
		String  listnerAddress     = Configuration.getCombinedConfiguration().getProperty       (PROPKEY_NOGUI_MANAGEMENT_http_listener_address, DEFAULT_NOGUI_MANAGEMENT_http_listener_address);
		int     startPort          = Configuration.getCombinedConfiguration().getIntProperty    (PROPKEY_NOGUI_MANAGEMENT_http_listener_port   , DEFAULT_NOGUI_MANAGEMENT_http_listener_port); // 0 = grab any available port
		String  authorizationToken = Configuration.getCombinedConfiguration().getProperty       (PROPKEY_NOGUI_MANAGEMENT_http_auth_token      , DEFAULT_NOGUI_MANAGEMENT_http_auth_token);
		boolean onStartDoDump      = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_NOGUI_MANAGEMENT_http_onStartup_doDump, DEFAULT_NOGUI_MANAGEMENT_http_onStartup_doDump);
		int     maxPort            = startPort + tryNumOfPorts;

		// Lets find a "start" port to try listen to.
		// yes we might be missing out on some port numbers if there are concurrently Management Server that does this at the exact same time... but who cares...
		startPort = findAvailablePort(startPort, tryNumOfPorts);
		
		// Loop a couple of ports (if they are busy)
		for (int i = 0; i < tryNumOfPorts; i++)
		{
			int port = i + startPort;
			if (startPort == 0)
				port = 0;

			try
			{
				QueuedThreadPool threadPool = new QueuedThreadPool();
				threadPool.setMinThreads(2);
				threadPool.setMaxThreads(20);
				threadPool.setIdleTimeout(60_000);  // 60 seconds
				threadPool.setName("JettyThreadPool");

				Server server = new Server(threadPool);
//				Server server = new Server();

				ServerConnector http = new ServerConnector(server);
		        http.setHost(listnerAddress);
		        http.setPort(port);
		        http.setIdleTimeout(30000);

		        // Error handler
		        ErrorHandler errorHandler = new ErrorHandler();
		        errorHandler.setShowStacks(false);
		        errorHandler.setShowServlet(true);
		        server.addBean(errorHandler);
		        
		        // Set the connector
		        server.addConnector(http);

				// Add a Servlet Context Handler
				ServletContextHandler context = new ServletContextHandler(ServletContextHandler.SESSIONS);
//				context.setContextPath( "/api/management" ); // or should we use "/api/mgt"
				context.setContextPath( "/api" ); // or should we use "/api/management"
		        
				server.setHandler( context );

				// Add Servlet's 
//					context.addServlet(new DbxTuneNoGuiManagementHandler(), "/*");
				context.addServlet(new ServletHolder(new NoGuiConfigGetServlet())    , "/mgt/config/get"); // can we do regex like: "/config/(get|set)"
				context.addServlet(new ServletHolder(new NoGuiConfigSetServlet())    , "/mgt/config/set"); // can we do regex like: "/config/(get|set)"
				context.addServlet(new ServletHolder(new NoGuiShutdownServlet())     , "/mgt/shutdown");
				context.addServlet(new ServletHolder(new NoGuiRestartServlet())      , "/mgt/restart");
				context.addServlet(new ServletHolder(new NoGuiRefreshServlet())      , "/mgt/refresh");
				context.addServlet(new ServletHolder(new CmListServlet())            , "/mgt/cm/list");
				context.addServlet(new ServletHolder(new CmDataServlet())            , "/mgt/cm/data");
				context.addServlet(new ServletHolder(new CmNavSampleServlet())       , "/mgt/cm/navSample");
				context.addServlet(new ServletHolder(new CmForceRefreshServlet())    , "/mgt/cm/force-refresh");
				context.addServlet(new ServletHolder(new DbmsConfigServlet())        , "/mgt/dbms-config");
				context.addServlet(new ServletHolder(new DdlStorageServlet())        , "/mgt/ddl-storage");
				context.addServlet(new ServletHolder(new QueryStoreServlet())        , "/mgt/query-store");
				context.addServlet(new ServletHolder(new TopSqlServlet())            , "/mgt/top-sql");
				context.addServlet(new ServletHolder(new TableInfoServlet())         , "/mgt/table-info");
				context.addServlet(new ServletHolder(new RecordingDatabasesServlet()), "/mgt/recording-databases");
				context.addServlet(new ServletHolder(new DeadlockServlet())          , "/mgt/deadlock");
				context.addServlet(new ServletHolder(new JobSchedulerServlet())      , "/mgt/job-scheduler");
				context.addServlet(new ServletHolder(new LogLevelServlet())          , "/mgt/log-level");
				context.addServlet(new ServletHolder(new AlarmWriterTryServlet())    , "/mgt/writer/try");
				context.addServlet(new ServletHolder(new ExecSqlServlet())           , "/mgt/exec-sql");
				context.addServlet(new ServletHolder(new ErrorsServlet())            , "/mgt/errors");     // DbxCentral MCP 'get_errors': in-memory WARN/ERROR messages, health findings, CM problems   // DbxCentral "SQL Query Tool": ad-hoc SQL on the monitored DBMS

				// I guess the URL would be '/api/mgt/reports/...' Can we change this to '/reports' with another context (or should we do it in another way???)
				// AND: I guess the below implementations will just "stream" over HTML as the "end-result", or how should we do it ???
				//      Should we have some SSE for feedback (during report creation) or should we just stream the HTML ???
				// I want the COLLECTORS doing the main work, since they have the "user/password" to the DBMS
				context.addServlet(new ServletHolder(new SqlServerJobSchedulerReport())  , "/reports/sqlserver/job-scheduler-report");   // Like the DSR but just get midnight until now
				context.addServlet(new ServletHolder(new SqlServerJobSchedulerTimeline()), "/reports/sqlserver/job-scheduler-timeline"); // This would replace the User Defined Chart - SqlServerAgentJobs
				context.addServlet(new ServletHolder(new OracleJobSchedulerReport())     , "/reports/oracle/job-scheduler-report");      // The section 'OracleJobScheduler' of the DSR, made now: midnight until now
				context.addServlet(new ServletHolder(new OracleJobSchedulerTimeline())   , "/reports/oracle/job-scheduler-timeline");    // The runs of the Oracle Scheduler jobs as a timeline
				
				_logger.info("Trying to start NO-GUI Management Server at address '" + listnerAddress + "', port " + port + ".");
				server.start();

				// Generate a random Authorization Token
				String authorizationTokenBasic  = "";
				String authorizationTokenBearer = "";

				if (StringUtil.isNullOrBlank(authorizationToken))
				{
					String authUser   = "admin";
				//	String authPasswd = UUID.randomUUID().toString();
//					String authPasswd = RandomStringUtils.randomAlphanumeric(32);      // Deprecated
					String authPasswd = RandomStringUtils.secure().nextAlphabetic(32); // this may work on: commons-lang3-3.17.0.jar

					String encodeThis = authUser + ":" + authPasswd;
					String base64 = Base64.getEncoder().encodeToString(encodeThis.getBytes());
					
					authorizationTokenBasic  = "Basic "  + base64;
					authorizationTokenBearer = "Bearer " + authPasswd;
					authorizationToken       = authorizationTokenBearer;
					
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
				// Set System Property, for easy access from Servlets
				System.setProperty(PROPKEY_NOGUI_MANAGEMENT_http_auth_Basic , authorizationTokenBasic);
				System.setProperty(PROPKEY_NOGUI_MANAGEMENT_http_auth_Bearer, authorizationTokenBearer);
				_authorizationToken = authorizationToken;

				_listenerHost = listnerAddress;
				_port = ((ServerConnector)server.getConnectors()[0]).getLocalPort();
				_logger.info("Succeeded to start Local Web server at address '" + listnerAddress + "', port " + _port + ".");
				
				// Set the server instance so we can do "stop" later on
				_server = server;

				if (onStartDoDump)
					_logger.info("Management Web server 'Jetty' configuration. \n" + _server.dump());

				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/config/get");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/config/set");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/shutdown");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/restart");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/refresh");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/cm/list");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/cm/data");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/cm/navSample");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/dbms-config");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/ddl-storage");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/query-store");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/top-sql");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/recording-databases");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/deadlock");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/job-scheduler");
				_logger.info("Adding servlet: http://" + listnerAddress + ":" + port + "/api/mgt/log-level");

				// Get out of the "start on port number" loop
				break;
			}
			catch(Exception ex)
			{
				if (ex.getCause() instanceof BindException)
				{
					_logger.warn("Failed to start NO-GUI Management Server at address '" + listnerAddress + "', port " + port + ". Lets try another port number.");
				}
				else
				{
					_logger.debug("Starting NO-GUI Management Server failed, but I will continue anyway...", ex);
					
					// Unknown error, get out of the "start on port number" loop
					break;
				}
			}
		} // end: loop "trying to start on free port"
		
		if (_port == -1)
		{
			_logger.warn("Failed to start NO-GUI Management Server (exhausted available ports, startPort=" + startPort + ", maxPort=" + maxPort + ", see messages above). No management via HTTP will be available.");
		}
	}

	/**
	 * Start the GUI's local web server: the web pages (Top SQL Explorer, the plan viewers) and the read-only data
	 * servlets they use, so a GUI user gets them without a DbxCentral. Every request needs the access token
	 * ({@link LocalWebAccessFilter}). The servlets that change things or reach the monitored DBMS (config set, restart,
	 * exec-sql, ...) are not on it.
	 * <p>
	 * Not started by the NO-GUI collector: that one is {@link #startServer()}, unchanged.
	 *
	 * @param listenAddress  "127.0.0.1" (this computer only) or "0.0.0.0" (all network interfaces)
	 * @param port           the port; 0 = the first free port from 8900
	 * @throws Exception when it can't start (for example the port is busy: the message says so)
	 */
	public void startLocalWebServer(String listenAddress, int port)
	throws Exception
	{
		if (port == 0)
			port = findAvailablePort(DEFAULT_NOGUI_MANAGEMENT_http_listener_port, 1_000);

		String webDir = System.getProperty(DbxEnvironment.DBXTUNE_HOME, ".") + File.separator + "resources" + File.separator + "WebContent";
		if ( ! new File(webDir, "top-sql.html").exists() )
			throw new Exception("The web pages were not found in '" + webDir + "' (DBXTUNE_HOME is '" + System.getProperty(DbxEnvironment.DBXTUNE_HOME) + "').");

		QueuedThreadPool threadPool = new QueuedThreadPool();
		threadPool.setMinThreads(2);
		threadPool.setMaxThreads(20);
		threadPool.setIdleTimeout(60_000);
		threadPool.setName("LocalWebThreadPool");

		Server server = new Server(threadPool);

		ServerConnector http = new ServerConnector(server);
		http.setHost(listenAddress);
		http.setPort(port);
		http.setIdleTimeout(30_000);
		server.addConnector(http);

		ErrorHandler errorHandler = new ErrorHandler();
		errorHandler.setShowStacks(false);
		errorHandler.setShowServlet(false);
		server.addBean(errorHandler);

		ServletContextHandler context = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
		context.setContextPath("/");
		context.setResourceBase(webDir);
		context.setWelcomeFiles(new String[] { "top-sql.html" });
		context.setMaxFormContentSize(-1); // the 'detail' POST carries the whole SQL text
		server.setHandler(context);

		context.addFilter(LocalWebAccessFilter.class, "/*", EnumSet.of(DispatcherType.REQUEST));

		// The read-only data servlets, each on its own path (/api/mgt/...) AND on the path the pages use in DbxCentral (/api/cc/mgt/...)
		ServletHolder cmList       = new ServletHolder(new CmListServlet());
		ServletHolder cmData       = new ServletHolder(new CmDataServlet());
		ServletHolder cmNavSample  = new ServletHolder(new CmNavSampleServlet());
		ServletHolder dbmsConfig   = new ServletHolder(new DbmsConfigServlet());
		ServletHolder ddlStorage   = new ServletHolder(new DdlStorageServlet());
		ServletHolder queryStore   = new ServletHolder(new QueryStoreServlet());
		ServletHolder topSql       = new ServletHolder(new TopSqlServlet());
		ServletHolder tableInfo    = new ServletHolder(new TableInfoServlet());
		ServletHolder recordingDbs = new ServletHolder(new RecordingDatabasesServlet());
		ServletHolder deadlock     = new ServletHolder(new DeadlockServlet());
		ServletHolder jobScheduler = new ServletHolder(new JobSchedulerServlet());
		for (String prefix : new String[] { "/api/mgt", "/api/cc/mgt" })
		{
			context.addServlet(cmList      , prefix + "/cm/list");
			context.addServlet(cmData      , prefix + "/cm/data");
			context.addServlet(cmNavSample , prefix + "/cm/navSample");
			context.addServlet(dbmsConfig  , prefix + "/dbms-config");
			context.addServlet(ddlStorage  , prefix + "/ddl-storage");
			context.addServlet(queryStore  , prefix + "/query-store");
			context.addServlet(topSql      , prefix + "/top-sql");
			context.addServlet(tableInfo   , prefix + "/table-info");
			context.addServlet(recordingDbs, prefix + "/recording-databases");
			context.addServlet(deadlock    , prefix + "/deadlock");
			context.addServlet(jobScheduler, prefix + "/job-scheduler");
		}

		// What the pages ask DbxCentral itself
		ServletHolder localMode = new ServletHolder(new LocalModeServlet());
		context.addServlet(localMode, "/login-check");
		context.addServlet(localMode, "/api/sessions");
		context.addServlet(localMode, "/api/graphs");
		context.addServlet(localMode, "/api/llm/config");
		context.addServlet(localMode, "/api/login/config");
		context.addServlet(localMode, "/api/login/providers");

		// The plan viewers (plain page servlets, no DbxCentral state)
		context.addServlet(new ServletHolder("ShowplanIndex", ShowplanIndexServlet.class), "/showplan");
		context.addServlet(ShowplanPostgresServlet .class, "/showplan/postgres");
		context.addServlet(ShowplanSqlServerServlet.class, "/showplan/sqlserver");
		context.addServlet(ShowplanAseServlet      .class, "/showplan/ase");
		context.addServlet(ShowplanOracleServlet   .class, "/showplan/oracle");
		context.addServlet(ShowplanMySqlServlet    .class, "/showplan/mysql");
		context.addServlet(ShowplanDb2Servlet      .class, "/showplan/db2");
		context.addServlet(LocalPlanHandoffServlet .class, "/showplan/open"); // a plan (or deadlock) clicked in the GUI

		// The deadlock viewers (plain page servlets as the plan viewers: a pasted or POSTed report)
		context.addServlet(DeadlockSqlServerServlet.class, "/deadlock/sqlserver");
		context.addServlet(DeadlockAseServlet      .class, "/deadlock/ase");
		context.addServlet(DeadlockPostgresServlet .class, "/deadlock/postgres");
		context.addServlet(DeadlockOracleServlet   .class, "/deadlock/oracle");
		context.addServlet(DeadlockMySqlServlet    .class, "/deadlock/mysql");
		context.addServlet(DeadlockDb2Servlet      .class, "/deadlock/db2");
		context.addServlet(SqlServerDeadlockParseServlet.class, "/api/sqlserver/deadlock-parse"); // the viewers parse the report here
		context.addServlet(AseDeadlockParseServlet      .class, "/api/ase/deadlock-parse");
		context.addServlet(PostgresDeadlockParseServlet .class, "/api/postgres/deadlock-parse");
		context.addServlet(OracleDeadlockParseServlet   .class, "/api/oracle/deadlock-parse");
		context.addServlet(MySqlDeadlockParseServlet    .class, "/api/mysql/deadlock-parse");
		context.addServlet(Db2DeadlockParseServlet      .class, "/api/db2/deadlock-parse");

		// Static files (as DbxCentral: no directory listings, browsers revalidate)
		ServletHolder files = new ServletHolder("default", DefaultServlet.class);
		files.setInitParameter("dirAllowed"         , "false");
		files.setInitParameter("cacheControl"       , "no-cache");
		files.setInitParameter("useFileMappedBuffer", "false");
		context.addServlet(files, "/");

		// The plan viewers' scripts are copied into WebContent by the build (build.xml); running from the source tree they are still in src/
		File showplanSrc = new File(System.getProperty(DbxEnvironment.DBXTUNE_HOME, "."), "src/com/dbxtune/sql/showplan");
		if ( ! new File(webDir, "scripts/showplan/sqlserver").exists() && showplanSrc.isDirectory() )
		{
			ServletHolder showplanFiles = new ServletHolder("showplanFiles", DefaultServlet.class);
			showplanFiles.setInitParameter("resourceBase", showplanSrc.getAbsolutePath());
			showplanFiles.setInitParameter("pathInfoOnly", "true");
			showplanFiles.setInitParameter("dirAllowed"  , "false");
			showplanFiles.setInitParameter("cacheControl", "no-cache");
			context.addServlet(showplanFiles, "/scripts/showplan/*");
		}

		_logger.info("Starting the local web server at address '" + listenAddress + "', port " + port + ", web pages from '" + webDir + "'.");
		try
		{
			server.start();
		}
		catch (Exception ex)
		{
			try { server.stop(); } catch (Exception ignore) {}
			if (ex instanceof BindException || ex.getCause() instanceof BindException)
				throw new Exception("Port " + port + " on '" + listenAddress + "' can't be used (" + ex.getMessage() + ")."
						+ (port < 1024 && !System.getProperty("os.name", "").startsWith("Windows") ? " Ports below 1024 need root on Linux/Unix." : ""), ex);
			throw ex;
		}

		_server       = server;
		_listenerHost = listenAddress;
		_port         = http.getLocalPort();
		_logger.info("The local web server is started at address '" + listenAddress + "', port " + _port + ".");
	}

	/**
	 * Stop the Server
	 */
	public void stopServer()
	{
		if (_server == null)
			return;
		
		try
		{
			_logger.info("Stopping NO-GUI Management server...");
			_server.setStopTimeout(5_000);    // Only wait for 5 seconds
			_server.setStopAtShutdown(true);  
			_server.stop();

//			QueuedThreadPool qtp = (QueuedThreadPool) _server.getThreadPool();
//			qtp.stop(); // attempts to stop QueuedThreadPool
//
//			_logger.info("Jetty QueuedThreadPool is running:   " + qtp.isRunning());
//			_logger.info("Jetty QueuedThreadPool threads:      " + qtp.getThreads());
//			_logger.info("Jetty QueuedThreadPool idle threads: " + qtp.getIdleThreads());
		}
		catch (Exception ex)
		{
			_logger.error("Problems Stopping NO-GUI Management server. Continuing anyway...", ex);
		}
	}

	/**
	 * Indicate if we are running or not
	 * @return
	 */
	public boolean isRunning()
	{
		if (_server == null)
			return false;
		
		return _server.isRunning();
	}

	public String getListenerHost()
	{
		return _listenerHost;
	}
	/**
	 * Get port number this server was started on
	 * @return
	 */
	public int getPort()
	{
		return _port;
	}

	/** 
	 * Get Extra Info as a JSON String: {"authorization":"Basic uuEncodedStringWithUserAndPassword"}<br>
	 * */
	public String getExInfo()
	{
		return "{\"authorization\":\"" + _authorizationToken + "\"}";
	}

	/**
	 * Get authorization token... <code>Basic uuEncodedStringWithUserAndPassword</code>
	 * 
	 * @param skipType do NOT include 'Basic' or 'Bearer' only return the token
	 * @return
	 */
	public String getAuthTokenString(boolean skipType)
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
}

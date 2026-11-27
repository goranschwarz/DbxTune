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
package com.dbxtune.test;

import java.io.File;
import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.Properties;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.Configurator;

import com.dbxtune.cloud.CloudConfig;
import com.dbxtune.cloud.GcpCredentialsHelper;
import com.dbxtune.hostmon.HostMonitorConnection;
import com.dbxtune.hostmon.HostMonitorConnectionCloud;
import com.dbxtune.hostmon.HostMonitorConnectionGcp;
import com.dbxtune.hostmon.HostMonitorConnectionSsh;
import com.dbxtune.ssh.SshConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

/**
 * Command line test of the two connections a collector makes: JDBC to the DBMS, and the Host Monitor connection
 * (GCP Cloud SQL / SSH). It uses the same property names as a collector <code>.conf</code> file, and the same helpers
 * as the collector (GCP IAM token as the JDBC password, CloudConfig resolving), so a pass here means the collector can connect.
 * <p>
 * Run it with: <code>dbxtune.sh gcpconntest /path/to/file.props</code> (no file: prints an example properties file)
 */
public class GcpConnectivityTest
{
	private static final String EXAMPLE_PROPS = ""
		+ "#--------------------------------------------------------------------------\n"
		+ "# GcpConnectivityTest - example properties file\n"
		+ "# Same property names as a collector .conf file (so you can also pass the collector's own .conf)\n"
		+ "#--------------------------------------------------------------------------\n"
		+ "\n"
		+ "#--- JDBC: full URL\n"
		+ "conn.url = jdbc:postgresql://10.20.30.40:5432/postgres?sslmode=require\n"
		+ "#--- or: host:port (then the URL is jdbc:postgresql://<hostPort>/postgres)\n"
		+ "#conn.dbmsHostPort = 10.20.30.40:5432\n"
		+ "\n"
		+ "#--- GCP Cloud SQL IAM login: the Service Account as user, and NO password\n"
		+ "#    (an OAuth2 token is fetched: from the VM's attached Service Account, or GOOGLE_APPLICATION_CREDENTIALS)\n"
		+ "conn.dbmsUsername = dbxtune-monitor@my-prod-project.iam\n"
		+ "#    or use a key file:  conn.dbmsPassword = gcp-iam:/etc/dbxtune/gcp-dbxtune-sa.json\n"
		+ "#    or a SQL login:     conn.dbmsUsername = dbxtune  +  conn.dbmsPassword = secret\n"
		+ "#conn.dbmsPassword = \n"
		+ "\n"
		+ "#--- Extra SQL to run (optional): supports multiple statements, multiple ResultSets, and non-ResultSet commands\n"
		+ "#test.sql = select current_user, pg_has_role('pg_monitor', 'member') as has_pg_monitor, version();\n"
		+ "#test.sql = DO $$ BEGIN RAISE WARNING 'dbxtune errorlog test'; END $$;\n"
		+ "\n"
		+ "#--- ErrorLog & Monitoring test options (optional)\n"
		+ "#    Emit a harmless RAISE LOG/WARNING marker at JDBC connect so Cloud Logging has a fresh entry to verify (default: true)\n"
		+ "#test.errorlog.emitMarker     = true\n"
		+ "#    Number of recent Postgres log records to fetch and display from GCP Cloud Logging (default: 10)\n"
		+ "#test.errorlog.records        = 10\n"
		+ "#    List all cloudsql.googleapis.com/* metric descriptors and live values on this instance (default: false)\n"
		+ "#test.monitoring.listMetrics  = true\n"
		+ "#    Inspect Cloud SQL Query Insights config, per-query hashes, and Cloud Trace v1 spans (default: false)\n"
		+ "#test.trace.listTraces        = true\n"
		+ "#test.trace.records           = 10\n"
		+ "#test.trace.filter            = \n"
		+ "\n"
		+ "#--- Host Monitor: GCP Cloud Monitoring + Cloud Logging\n"
		+ "conn.sshUsername = gcp\n"
		+ "#    The Cloud SQL instance: <instance>  or  <project>:<instance>  or  <project>:<region>:<instance>\n"
		+ "conn.sshHostname = pg-orders-01\n"
		+ "#    Key file (only when NOT on a GCP VM with an attached Service Account)\n"
		+ "#conn.sshKeyFile = /etc/dbxtune/gcp-dbxtune-sa.json\n"
		+ "#    Or explicit (optional if resolved from the above)\n"
		+ "#conn.hostmon.cloud.project          = my-prod-project\n"
		+ "#conn.hostmon.cloud.instance         = pg-orders-01\n"
		+ "#conn.hostmon.cloud.credentialsFile  = /etc/dbxtune/gcp-dbxtune-sa.json\n"
		+ "#    Optional: only when '_Default' sink is disabled and logs go to a custom central Log View name\n"
		+ "#conn.hostmon.cloud.logResourceNames = projects/my-log-project/locations/europe-north1/buckets/my-log-bucket/views/my-view\n"
		+ "\n"
		+ "#--- Host Monitor: SSH (instead of GCP)\n"
		+ "#conn.sshUsername = dbxtune\n"
		+ "#conn.sshHostname = dbhost.acme.com\n"
		+ "#conn.sshPort     = 22\n"
		+ "#conn.sshPassword = secret\n"
		+ "#conn.sshKeyFile  = /home/dbxtune/.ssh/id_rsa\n"
		;

	private static void printUsage(String errorMsg)
	{
		if (errorMsg != null)
			System.out.println("ERROR: " + errorMsg + "\n");
		System.out.println("Usage: dbxtune.sh gcpconntest [file.props] [-S host[:port][/dbname]] [-U user] [-P passwd] [-A alias] [-u gcp|sshUser] [-s project:instance|sshHost[:port]] [-k keyFile] [-p sshPasswd] [--logRecords N] [--listMetrics] [--listTraces] [--traceRecords N] [--traceFilter expr]");
		System.out.println("       Tests the JDBC connection, the Host Monitor connection (GCP Cloud SQL or SSH), and GCP Cloud Logging (CmErrorLog).");
		System.out.println("       Pass --listMetrics to dump all cloudsql.googleapis.com/* metric descriptors and live values on the instance.");
		System.out.println("       Pass --listTraces  to inspect Cloud SQL Query Insights settings, per-query hashes, and Cloud Trace spans.");
		System.out.println("       The switches are the same as when starting the collector (postgrestune.sh), and they override the properties file.");
		System.out.println("");
		System.out.println("Example, the same switches as the collector in SERVER_LIST:");
		System.out.println("  dbxtune.sh gcpconntest -S pg-host.acme.com:5432 -U dbxtune-monitor@my-sa-project.iam -u gcp -s my-db-project:my-instance -A MY_SRV");
		System.out.println("");
		System.out.println("Example properties file:");
		System.out.println("");
		System.out.println(EXAMPLE_PROPS);
	}

	/** Marker emitted during testJdbc() so testHostMon() can verify end-to-end Cloud Logging delivery */
	private static String  _emittedLogMarker   = null;
	private static String  _dbmsLogMinMessages = null;
	private static Boolean _cloudLoggingOk     = null;
	private static Boolean _cloudTraceOk       = null;

	public static void main(String[] args)
	{
		// The same switches as the collector (DbxTune.java): -S -U -P -A for the DBMS, -u -p -s -k for the Host Monitor
		Options options = new Options();
		options.addOption( Option.builder("S").longOpt("server"      ).hasArg(true).build() );
		options.addOption( Option.builder("U").longOpt("user"        ).hasArg(true).build() );
		options.addOption( Option.builder("P").longOpt("passwd"      ).hasArg(true).build() );
		options.addOption( Option.builder("A").longOpt("serverAlias" ).hasArg(true).build() );
		options.addOption( Option.builder("u").longOpt("sshUser"     ).hasArg(true).build() );
		options.addOption( Option.builder("p").longOpt("sshPasswd"   ).hasArg(true).build() );
		options.addOption( Option.builder("s").longOpt("sshServer"   ).hasArg(true).build() );
		options.addOption( Option.builder("k").longOpt("sshKeyFile"  ).hasArg(true).build() );
		options.addOption( Option.builder()   .longOpt("logRecords"  ).hasArg(true).build() );
		options.addOption( Option.builder()   .longOpt("listMetrics" ).hasArg(false).build() );
		options.addOption( Option.builder()   .longOpt("listTraces"  ).hasArg(false).build() );
		options.addOption( Option.builder()   .longOpt("traceRecords").hasArg(true).build() );
		options.addOption( Option.builder()   .longOpt("traceFilter" ).hasArg(true).build() );

		CommandLine cmd;
		try
		{
			cmd = new DefaultParser().parse(options, args);
		}
		catch (ParseException ex)
		{
			printUsage(ex.getMessage());
			System.exit(1);
			return;
		}

		if (cmd.getArgList().size() > 1)
		{
			printUsage("Only one properties file can be given, got: " + cmd.getArgList());
			System.exit(1);
		}

		String propFile = cmd.getArgList().isEmpty() ? null : cmd.getArgList().get(0);
		if (propFile != null && ! new File(propFile).exists())
		{
			printUsage("The file '" + propFile + "' does not exist.");
			System.exit(1);
		}
		if (propFile == null && ! cmd.hasOption('S') && ! ((cmd.hasOption("listMetrics") || cmd.hasOption("listTraces")) && cmd.hasOption('s')))
		{
			printUsage(null);
			System.exit(1);
		}

		// Show INFO messages from the GCP helpers (which token/credentials file was used, what was resolved)
		Configurator.setRootLevel(Level.INFO);

		// The GCP helpers read some properties from the Combined Configuration (conn.dbms.cloud.iamAuth, ...)
		Configuration conf = propFile != null ? new Configuration(propFile) : new Configuration();
		Configuration.setInstance(Configuration.SYSTEM_CONF, conf);
		Configuration.setSearchOrder(Configuration.SYSTEM_CONF);

		// The switches into the same properties as the collector does it (DbxTune.java)
		if (cmd.hasOption('S')) conf.setProperty("conn.dbmsHostPort",    cmd.getOptionValue('S'));
		if (cmd.hasOption('U')) conf.setProperty("conn.dbmsUsername",    cmd.getOptionValue('U'));
		if (cmd.hasOption('P')) conf.setProperty("conn.dbmsPassword",    cmd.getOptionValue('P'));
		if (cmd.hasOption('A')) conf.setProperty("conn.dbmsServerAlias", cmd.getOptionValue('A'));
		if (cmd.hasOption('u')) conf.setProperty("conn.sshUsername",     cmd.getOptionValue('u'));
		if (cmd.hasOption('p')) conf.setProperty("conn.sshPassword",     cmd.getOptionValue('p'));
		if (cmd.hasOption('k')) conf.setProperty("conn.sshKeyFile",      cmd.getOptionValue('k'));
		if (cmd.hasOption("logRecords"))   conf.setProperty("test.errorlog.records",        cmd.getOptionValue("logRecords"));
		if (cmd.hasOption("listMetrics"))  conf.setProperty("test.monitoring.listMetrics", "true");
		if (cmd.hasOption("listTraces"))   conf.setProperty("test.trace.listTraces",       "true");
		if (cmd.hasOption("traceRecords")) conf.setProperty("test.trace.records",           cmd.getOptionValue("traceRecords"));
		if (cmd.hasOption("traceFilter"))  conf.setProperty("test.trace.filter",            cmd.getOptionValue("traceFilter"));
		if (cmd.hasOption('s'))
		{
			// 'host:22' is host + port, other 'a:b' (like 'project:instance') is kept as it is
			String   s  = cmd.getOptionValue('s');
			String[] sa = s.split(":");
			boolean  hostAndPort = sa.length == 2 && StringUtil.isInteger(sa[1]);
			conf.setProperty("conn.sshHostname", hostAndPort ? sa[0] : s);
			if (hostAndPort)
				conf.setProperty("conn.sshPort", sa[1]);
		}
		// Like the collector: a Host Monitor user, but no host -> take the host from the DBMS host
		if ( ! conf.hasProperty("conn.sshHostname") && conf.hasProperty("conn.sshUsername") && conf.hasProperty("conn.dbmsHostPort") )
		{
			String sshHostname = conf.getProperty("conn.dbmsHostPort").split("[:/]")[0];
			conf.setProperty("conn.sshHostname", sshHostname);
			System.out.println("NOTE: No Host Monitor host (-s) was given, taking it from the DBMS host (-S), as the collector does: '" + sshHostname + "'.");
		}

		printCollectorCommandLine(conf);

		boolean hasJdbcConfig = StringUtil.hasValue(conf.getProperty("conn.url", "")) || StringUtil.hasValue(conf.getProperty("conn.dbmsHostPort", ""));
		boolean cloudOnlyList = conf.getBooleanProperty("test.monitoring.listMetrics", false) || conf.getBooleanProperty("test.trace.listTraces", false);
		Boolean jdbcOk    = (!hasJdbcConfig && cloudOnlyList) ? null : testJdbc(conf);
		Boolean hostMonOk = testHostMon(conf);

		System.out.println("");
		System.out.println("==========================================================================");
		System.out.println(" JDBC:          " + (jdbcOk    == null ? "skipped"        : jdbcOk    ? "OK" : "FAILED"));
		System.out.println(" Host Monitor:  " + (hostMonOk == null ? "not configured" : hostMonOk ? "OK" : "FAILED"));
		if (_cloudLoggingOk != null)
			System.out.println(" Cloud Logging: " + (_cloudLoggingOk ? "OK" : "FAILED"));
		if (_cloudTraceOk != null)
			System.out.println(" Cloud Trace:   " + (_cloudTraceOk   ? "OK" : "FAILED"));
		System.out.println("==========================================================================");

		boolean allOk = (jdbcOk == null || jdbcOk)
			&& (hostMonOk == null || hostMonOk)
			&& (_cloudLoggingOk == null || _cloudLoggingOk)
			&& (_cloudTraceOk   == null || _cloudTraceOk);
		System.exit(allOk ? 0 : 1);
	}

	/** Print how the collector would be started with the same settings (for SERVER_LIST, where the .conf is the shared GENERIC one) */
	private static void printCollectorCommandLine(Configuration conf)
	{
		String url      = conf.getProperty("conn.url", "");
		String hostPort = conf.getProperty("conn.dbmsHostPort", "");
		String urlOpts  = "";
		if (StringUtil.isNullOrBlank(hostPort) && url.startsWith("jdbc:postgresql://"))
		{
			// jdbc:postgresql://host:port/db?a=b&c=d  -->  -S host:port/db  -O "a=b;c=d"
			String rest = url.substring("jdbc:postgresql://".length());
			int    q    = rest.indexOf('?');
			hostPort = q < 0 ? rest : rest.substring(0, q);
			urlOpts  = q < 0 ? ""   : rest.substring(q + 1).replace('&', ';');
		}

		String passwd   = conf.getProperty("conn.dbmsPassword", "");
		String sshPw    = conf.getProperty("conn.sshPassword", "");
		String sshUser  = conf.getProperty("conn.sshUsername", "");
		String sshHost  = conf.getProperty("conn.sshHostname", "");
		String sshPort  = conf.getProperty("conn.sshPort", "22");
		String keyFile  = conf.getProperty("conn.sshKeyFile", "");

		StringBuilder sb = new StringBuilder("postgrestune.sh -n <collector.conf>");
		if (StringUtil.hasValue(hostPort)) sb.append(" -S ").append(hostPort);
		if (StringUtil.hasValue(urlOpts))  sb.append(" -O \"").append(urlOpts).append("\"");
		sb.append(" -U ").append(conf.getProperty("conn.dbmsUsername", "<user>"));
		if (StringUtil.hasValue(passwd))   sb.append(" -P ").append(passwd.regionMatches(true, 0, "gcp-iam", 0, 7) ? passwd : "'***'");
		if (conf.hasProperty("conn.dbmsServerAlias")) sb.append(" -A ").append(conf.getProperty("conn.dbmsServerAlias"));

		// Host Monitor: for a Cloud instance '-s' gets what was resolved (project:instance), so it works without any 'conn.hostmon.cloud.*' in the .conf
		CloudConfig cloudConfig = CloudConfig.fromConfiguration(conf, sshHost, sshUser, keyFile);
		if (cloudConfig != null)
		{
			sb.append(" -u ").append(StringUtil.hasValue(sshUser) ? sshUser : cloudConfig.getProvider().name().toLowerCase());
			String region = StringUtil.hasValue(cloudConfig.getRegion()) ? cloudConfig.getRegion() + ":" : "";
			sb.append(" -s ").append(cloudConfig.getProjectId()).append(":").append(region).append(cloudConfig.getInstanceId());
			if (StringUtil.hasValue(cloudConfig.getCredentialsFile())) sb.append(" -k ").append(cloudConfig.getCredentialsFile());
		}
		else if (StringUtil.hasValue(sshUser))
		{
			sb.append(" -u ").append(sshUser);
			if (StringUtil.hasValue(sshHost)) sb.append(" -s ").append(sshHost).append("22".equals(sshPort) ? "" : ":" + sshPort);
			if (StringUtil.hasValue(sshPw))   sb.append(" -p '***'");
			if (StringUtil.hasValue(keyFile)) sb.append(" -k ").append(keyFile);
		}

		System.out.println("");
		System.out.println("==========================================================================");
		System.out.println(" Collector command line with the same settings");
		System.out.println("==========================================================================");
		System.out.println(sb);
		System.out.println("(In SERVER_LIST add: -L <logDir> --savedir <dataDir>, and use <SRVNAME> for -S)");
	}

	private static boolean testJdbc(Configuration conf)
	{
		System.out.println("");
		System.out.println("==========================================================================");
		System.out.println(" JDBC Connection");
		System.out.println("==========================================================================");

		String url      = conf.getProperty("conn.url", "");
		String hostPort = conf.getProperty("conn.dbmsHostPort", "");
		String user     = conf.getProperty("conn.dbmsUsername", "");
		String passwd   = conf.getProperty("conn.dbmsPassword", ""); // empty + IAM user = GCP IAM login (as the collector)
		String testSql  = conf.getProperty("test.sql", "");

		// The same URL as the collector (CounterControllerAbstract.noGuiConnect): '/postgres' if no database was given
		if (StringUtil.isNullOrBlank(url) && StringUtil.hasValue(hostPort))
			url = "jdbc:postgresql://" + hostPort + (hostPort.contains("/") ? "" : "/postgres");

		if (StringUtil.isNullOrBlank(url))
		{
			System.out.println("ERROR: No '-S', 'conn.url' or 'conn.dbmsHostPort' was given.");
			return false;
		}

		System.out.println("URL:  " + url);
		System.out.println("User: " + user);

		Properties props = new Properties();
		props.put("user",     user);
		props.put("password", passwd);

		try
		{
			// The same as DbxConnection.connect(): an IAM user (or password 'gcp-iam[:keyFile]') gets an OAuth2 token as the password
			boolean iam = GcpCredentialsHelper.applyGcpIamPostgresAuth(url, props, null, true);
			System.out.println("Auth: " + (iam ? "GCP IAM (OAuth2 access token), as user '" + props.getProperty("user") + "'" : "password"));

			long startTime = System.currentTimeMillis();
			try (Connection conn = DriverManager.getConnection(url, props))
			{
				System.out.println("Connected in " + (System.currentTimeMillis() - startTime) + " ms.");

				DatabaseMetaData dbmd = conn.getMetaData();
				System.out.println("JDBC Driver:  " + dbmd.getDriverName() + " " + dbmd.getDriverVersion());
				System.out.println("DBMS Product: " + dbmd.getDatabaseProductName() + " " + dbmd.getDatabaseProductVersion());
				System.out.println("DBMS User:    " + dbmd.getUserName());

				System.out.println("");
				System.out.println("Databases:");
				try (ResultSet rs = dbmd.getCatalogs())
				{
					while (rs.next())
						System.out.println("    " + rs.getString(1));
				}

				if (url.startsWith("jdbc:postgresql:"))
				{
					inspectPostgresLoggingAndEmitMarker(conn, conf);
					if (conf.getBooleanProperty("test.trace.listTraces", false))
						inspectPostgresQueryIdsForTraceCorrelation(conn, System.out);
				}

				if (StringUtil.hasValue(testSql))
				{
					System.out.println("");
					System.out.println("test.sql: " + testSql);
					try (Statement stmnt = conn.createStatement())
					{
						executeGenericSql(stmnt, testSql, System.out);
					}
				}
			}
			return true;
		}
		catch (Exception ex)
		{
			System.out.println("ERROR: JDBC connection failed: " + ex);
			ex.printStackTrace(System.out);
			return false;
		}
	}

	/**
	 * Read PostgreSQL logging settings and (by default, when GCP Cloud HostMon is configured) emit a harmless
	 * <code>RAISE LOG</code> + <code>RAISE WARNING</code> marker at the start of the test so Cloud Logging
	 * is guaranteed to have a fresh entry to read in <code>testHostMon()</code>.
	 */
	private static void inspectPostgresLoggingAndEmitMarker(Connection conn, Configuration conf)
	{
		try (Statement stmnt = conn.createStatement();
		     ResultSet rs = stmnt.executeQuery("SELECT current_setting('log_min_messages', true), current_setting('log_error_verbosity', true), current_setting('log_min_duration_statement', true)"))
		{
			if (rs.next())
			{
				_dbmsLogMinMessages = rs.getString(1);
				System.out.println("");
				System.out.println("Postgres Log Settings: log_min_messages=" + _dbmsLogMinMessages
					+ ", log_error_verbosity=" + rs.getString(2)
					+ ", log_min_duration_statement=" + rs.getString(3));
			}
		}
		catch (SQLException ignore) {}

		boolean emitMarker = conf.getBooleanProperty("test.errorlog.emitMarker", true);
		CloudConfig cloudCfg = CloudConfig.fromConfiguration(conf,
			conf.getProperty("conn.sshHostname"),
			conf.getProperty("conn.sshUsername"),
			conf.getProperty("conn.sshKeyFile"));

		if (emitMarker && cloudCfg != null)
		{
			String marker = "dbxtune-gcpconntest-" + System.currentTimeMillis();
			String sql    = "DO $$ BEGIN RAISE LOG '" + marker + "'; RAISE WARNING '" + marker + "'; END $$;";
			try (Statement stmnt = conn.createStatement())
			{
				stmnt.execute(sql);
				_emittedLogMarker = marker;
				System.out.println("Emitted ErrorLog test marker via SQL: '" + marker + "'");
			}
			catch (SQLException ex)
			{
				System.out.println("NOTE: Could not emit ErrorLog test marker via DO block (continuing without marker): " + ex.getMessage());
			}
		}
	}

	/**
	 * When <code>--listTraces</code> is used with a JDBC connection, print top <code>pg_stat_statements</code>
	 * rows alongside <code>to_hex(queryid)</code> so <code>queryid</code> (signed int64) can be correlated directly
	 * with GCP Query Insights <code>query_hash</code> / Cloud Trace labels.
	 */
	private static void inspectPostgresQueryIdsForTraceCorrelation(Connection conn, PrintStream out)
	{
		out.println("");
		out.println("--- Top pg_stat_statements (queryid & to_hex(queryid) for Query Insights correlation) ---");
		String sql = "SELECT queryid, "
			+ "to_hex(queryid) AS queryid_hex, "
			+ "calls, "
			+ "round(total_exec_time::numeric, 2) AS total_exec_ms, "
			+ "round(mean_exec_time::numeric, 2)  AS mean_exec_ms, "
			+ "rows, "
			+ "left(regexp_replace(query, '\\s+', ' ', 'g'), 90) AS query_sample "
			+ "FROM pg_stat_statements "
			+ "WHERE queryid IS NOT NULL AND queryid <> 0 "
			+ "ORDER BY total_exec_time DESC "
			+ "LIMIT 15";
		try (Statement stmnt = conn.createStatement();
		     ResultSet rs = stmnt.executeQuery(sql))
		{
			int row = 0;
			while (rs.next())
			{
				row++;
				out.println(String.format(java.util.Locale.US,
					"  [%2d] queryid=%-21s hex=%-17s calls=%-8s total_ms=%-10s mean_ms=%-8s sql=%s",
					row,
					rs.getString("queryid"),
					rs.getString("queryid_hex"),
					rs.getString("calls"),
					rs.getString("total_exec_ms"),
					rs.getString("mean_exec_ms"),
					rs.getString("query_sample")));
			}
			if (row == 0)
				out.println("  (0 rows in pg_stat_statements)");
		}
		catch (SQLException ex)
		{
			out.println("  NOTE: Could not read pg_stat_statements (" + ex.getMessage() + ").");
		}
	}

	/**
	 * Execute arbitrary SQL that may contain multiple statements, return zero or multiple {@link ResultSet}s,
	 * return update counts, or emit {@link SQLWarning}s (such as PostgreSQL <code>RAISE WARNING</code> / <code>RAISE NOTICE</code>).
	 * Package-private for unit testing.
	 */
	public static void executeGenericSql(Statement stmnt, String sql, PrintStream out)
	throws SQLException
	{
		boolean hasRs   = stmnt.execute(sql);
		int     rsIndex = 0;
		int     step    = 0;

		while (true)
		{
			printSqlWarnings(stmnt.getWarnings(), out);
			stmnt.clearWarnings();

			if (hasRs)
			{
				rsIndex++;
				step++;
				try (ResultSet rs = stmnt.getResultSet())
				{
					if (rsIndex > 1)
						out.println("  === ResultSet #" + rsIndex + " ===");
					ResultSetMetaData rsmd = rs.getMetaData();
					int row = 0;
					while (rs.next())
					{
						row++;
						out.println("  --- row " + row);
						for (int c = 1; c <= rsmd.getColumnCount(); c++)
							out.println("    " + rsmd.getColumnLabel(c) + " = " + rs.getString(c));
					}
					if (row == 0)
						out.println("  (0 rows)");
				}
			}
			else
			{
				int updateCount = stmnt.getUpdateCount();
				if (updateCount == -1)
				{
					if (step == 0)
						out.println("  (Statement executed OK; no ResultSet returned)");
					break;
				}
				step++;
				out.println("  (Statement executed OK; updateCount=" + updateCount + ")");
			}

			hasRs = stmnt.getMoreResults();
		}
	}

	private static void printSqlWarnings(SQLWarning warn, PrintStream out)
	{
		while (warn != null)
		{
			String state = StringUtil.hasValue(warn.getSQLState()) ? " (SQLState=" + warn.getSQLState() + ")" : "";
			out.println("  [SQLWarning" + state + "]: " + warn.getMessage());
			warn = warn.getNextWarning();
		}
	}

	/** @return null if no Host Monitor is configured */
	private static Boolean testHostMon(Configuration conf)
	{
		String sshUser    = conf.getProperty("conn.sshUsername");
		String sshPasswd  = conf.getProperty("conn.sshPassword");
		String sshKeyFile = conf.getProperty("conn.sshKeyFile");
		String sshHost    = conf.getProperty("conn.sshHostname");
		int    sshPort    = conf.getIntProperty("conn.sshPort", 22);
		int    logRecords = conf.getIntProperty("test.errorlog.records", 10);

		// The same as the collector (CounterCollectorThreadNoGui): Cloud first, then SSH
		CloudConfig cloudConfig = CloudConfig.fromConfiguration(conf, sshHost, sshUser, sshKeyFile);

		if (cloudConfig == null && (StringUtil.isNullOrBlank(sshHost) || StringUtil.isNullOrBlank(sshUser)))
			return null;

		System.out.println("");
		System.out.println("==========================================================================");
		System.out.println(" Host Monitor Connection (" + (cloudConfig != null ? "Cloud: " + cloudConfig.getProvider() : "SSH") + ")");
		System.out.println("==========================================================================");

		HostMonitorConnection hostMonConn = null;
		try
		{
			if (cloudConfig != null)
			{
				HostMonitorConnectionCloud cloudConn = HostMonitorConnectionCloud.create(cloudConfig);
				hostMonConn = cloudConn;

				// Printed after create(): it may resolve the project from the credentials file / VM metadata
				System.out.println("Cloud Config: " + cloudConfig);

				cloudConn.connect(); // Cloud Monitoring
				System.out.println("");
				if (cloudConn instanceof HostMonitorConnectionGcp)
				{
					HostMonitorConnectionGcp gcpConn = (HostMonitorConnectionGcp) cloudConn;
					System.out.println(gcpConn.getMonitoringClient().testConnection());
					if (conf.getBooleanProperty("test.monitoring.listMetrics", false))
					{
						gcpConn.getMonitoringClient().listCloudSqlMetrics(System.out);
					}
					_cloudLoggingOk = gcpConn.getLoggingClient().diagnoseErrorLog(logRecords, _emittedLogMarker, _dbmsLogMinMessages, System.out);
					if (conf.getBooleanProperty("test.trace.listTraces", false))
					{
						int    traceRecords = conf.getIntProperty("test.trace.records", 10);
						String traceFilter  = conf.getProperty("test.trace.filter", "");
						_cloudTraceOk = gcpConn.getTraceClient().listCloudSqlTraces(traceRecords, traceFilter, System.out);
					}
				}
				else
				{
					System.out.println(cloudConn.testCloudConnection());
				}
			}
			else
			{
				System.out.println("Host: " + sshHost + ":" + sshPort + ", User: " + sshUser + ", KeyFile: " + sshKeyFile);

				SshConnection sshConn = new SshConnection(sshHost, sshPort, sshUser, sshPasswd, sshKeyFile);
				sshConn.connect();
				hostMonConn = new HostMonitorConnectionSsh(sshConn);

				System.out.println("Connected.");
				System.out.println("OS Name:    " + hostMonConn.getOsName());
				System.out.println("OS Cores:   " + hostMonConn.getOsCoreCount());
			}
			return true;
		}
		catch (Exception ex)
		{
			System.out.println("ERROR: Host Monitor connection failed: " + ex);
			ex.printStackTrace(System.out);
			return false;
		}
		finally
		{
			if (hostMonConn != null)
				hostMonConn.closeConnection();
		}
	}
}

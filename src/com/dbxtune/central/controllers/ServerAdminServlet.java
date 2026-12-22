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
package com.dbxtune.central.controllers;

import java.io.File;
import java.io.IOException;
import java.lang.ProcessBuilder.Redirect;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.cli.Option;
import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterCollectorThreadNoGui;
import com.dbxtune.DbxTune;
import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.pcs.CentralPcsWriterHandler;
import com.dbxtune.central.pcs.CentralPcsWriterHandler.NotificationType;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.DbxCentralRealm;
import com.dbxtune.central.pcs.objects.DbxCentralSessions;
import com.dbxtune.central.pcs.objects.ServerListFile;
import com.dbxtune.central.pcs.objects.ServerListFile.Line;
import com.dbxtune.central.pcs.objects.ServerListFile.LineType;
import com.dbxtune.central.pcs.objects.ServerListFile.Problem;
import com.dbxtune.utils.AseConnectionFactory;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbxConfUpdater;
import com.dbxtune.utils.DbxEnvironment;
import com.dbxtune.cloud.CloudConfig;
import com.dbxtune.cloud.CloudProvider;
import com.dbxtune.cloud.GcpCredentialsHelper;
import com.dbxtune.utils.OpenSslAesUtil;
import com.dbxtune.utils.OpenSslAesUtil.PasswdFileEntry;
import com.dbxtune.utils.PlatformUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Admin-only servlet behind the "DBMS Servers" card on {@code /admin/admin.html} (dbxServerAdmin.js).
 * Mapped to {@code /admin/server-admin}, protected by the {@code /admin/*} security constraint.
 * <p>
 * The servers DbxCentral starts are the rows of {@code conf/SERVER_LIST}: {@code name ; 1|0 ; description ; start command}.
 * The start command is normally a "start wrapper" in {@code ${DBXTUNE_CENTRAL_BASE}/bin/start_<type>tune.sh|bat}
 * (templates in {@code ${DBXTUNE_HOME}/resources/dbxcentral/scripts}), which sets the collector switches.
 * <p>
 * Operations ({@code op}):
 * <ul>
 *   <li>{@code GET  list}           - the rows of SERVER_LIST (groups, labels, servers) + collector state + problems</li>
 *   <li>{@code GET  scripts}        - the start wrappers in bin/ and the templates, with the switches each one sets</li>
 *   <li>{@code GET  switches}       - the collector command line switches (short + long) from {@link DbxTune#buildCommandLineOptions()}</li>
 *   <li>{@code POST buildRow}       - the SERVER_LIST row the "Add server" dialog will write (+ problems), nothing is written</li>
 *   <li>{@code POST save}           - add/update a row (+ copy a wrapper from a template, + save the password), optionally start it</li>
 *   <li>{@code POST testConnection} - connect to the DBMS with the given user/password (or the saved password)</li>
 *   <li>{@code POST dryRun}         - run the start command with DBXTUNE_DRYRUN=1: the java command line it would run (+ the running one)</li>
 *   <li>{@code POST dryRunEdited}   - the same for the row in the Edit/Add dialog (not saved; body as buildRow)</li>
 *   <li>{@code POST start|stop|restart} - the collector of a server (Windows: through the DbxStarter service when it runs)</li>
 *   <li>{@code GET  status}         - running or not + the end of the {@code .console} file</li>
 *   <li>{@code GET  passwords}      - "Saved passwords": the entries of the password file (never a password), which server uses which (DBMS/SSH), what is missing</li>
 *   <li>{@code POST passwordSet|passwordRemove|passwordTest} - change the password file (backup first), log in with a saved password</li>
 *   <li>{@code POST passwordLookup} - "Which entry is used?" for a user + server (as the collector looks it up)</li>
 * </ul>
 * The file itself (raw text, backups, diff) is edited in the "Config Files" card ({@link ConfUpdateAdminServlet}).
 */
public class ServerAdminServlet
extends HttpServlet
{
	private static final long   serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(level = Level.ADVANCED, desc = "URL of the DbxStarter service (Windows): when it is reachable, the server admin page asks it to start the collectors.")
	public static final String  PROPKEY_starterUrl = "DbxTuneCentral.starter.url";
	public static final String  DEFAULT_starterUrl = "http://localhost:8055";

	@PropDoc(level = Level.ADVANCED, unit = "ms", desc = "Restart/stop of a collector from the server admin page: how long to wait for the collector to stop.")
	public static final String  PROPKEY_collectorStopTimeout = "collector.stop.timeout";
	public static final long    DEFAULT_collectorStopTimeout = 65 * 1000;

	private static final Pattern SAFE_SCRIPT_NAME = Pattern.compile("^start_[A-Za-z0-9_.-]+\\.(sh|bat)$");

	/** The DBMS types that have a start wrapper template */
	static class DbmsType
	{
		final String key, product, confPrefix, defaultPort;
		DbmsType(String key, String product, String confPrefix, String defaultPort) { this.key = key; this.product = product; this.confPrefix = confPrefix; this.defaultPort = defaultPort; }
		String templateBase() { return "start_" + key + "tune"; }
		String collectorScript() { return key + "tune"; }
	}
	static final List<DbmsType> TYPES = Arrays.asList(
			new DbmsType("ase"      , "AseTune"      , "ase"      , "5000" ),
			new DbmsType("rs"       , "RsTune"       , "rs"       , "5000" ),
			new DbmsType("sqlserver", "SqlServerTune", "sqlserver", "1433" ),
			new DbmsType("postgres" , "PostgresTune" , "postgres" , "5432" ),
			new DbmsType("mysql"    , "MySqlTune"    , "mysql"    , "3306" ),
			new DbmsType("oracle"   , "OracleTune"   , "oracle"   , "1521" ),
			new DbmsType("db2"      , "Db2Tune"      , "db2"      , "50000"));
	private static final Pattern TYPE_IN_NAME = Pattern.compile("(ase|rs|sqlserver|postgres|mysql|oracle|db2)tune");

	static DbmsType getType(String key)
	{
		for (DbmsType t : TYPES)
			if (t.key.equalsIgnoreCase(key))
				return t;
		return null;
	}

	/** The type from a start command or script name: start_sqlservertune.sh -> sqlserver */
	static DbmsType typeFromCommand(String command)
	{
		if (StringUtil.isNullOrBlank(command))
			return null;
		String first = command.trim().split("\\s+")[0];
		String base  = first.replace('\\', '/');
		base = base.substring(base.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
		Matcher m = TYPE_IN_NAME.matcher(base);
		return m.find() ? getType(m.group(1)) : null;
	}

	//-------------------------------------------------------------------------
	// Directories (overridable for unit tests)
	//-------------------------------------------------------------------------
	private final File _confDir;
	private final File _baseDir;
	private final File _infoDir;
	private final File _logDir;
	private final File _dataDir;      // H2 recordings (DBXTUNE_CENTRAL_SAVE_DIR)
	private final File _reportsDir;   // DSR files
	private final File _scriptTemplateDir;
	private final boolean _isWindows;

	public ServerAdminServlet()
	{
		this(null, null, null, null, PlatformUtils.isWindows());
	}

	/** Package-private constructor for unit tests: confDir's parent is the DbxCentral base dir (with bin/) */
	ServerAdminServlet(File confDir, File infoDir, File logDir, File scriptTemplateDir, boolean isWindows)
	{
		_confDir           = (confDir != null ? confDir : new File(DbxTuneCentral.getAppConfDir())).getAbsoluteFile();
		_baseDir           = _confDir.getParentFile();
		_infoDir           = (infoDir != null ? infoDir : new File(DbxTuneCentral.getAppInfoDir())).getAbsoluteFile();
		_logDir            = (logDir  != null ? logDir  : new File(DbxTuneCentral.getAppLogDir() )).getAbsoluteFile();
		_dataDir           = new File(DbxTuneCentral.getAppDataDir()).getAbsoluteFile();
		_reportsDir        = new File(DbxTuneCentral.getAppReportsDir()).getAbsoluteFile();
		File tplConf       = DbxConfUpdater.resolveDefaultTemplateDir();
		_scriptTemplateDir = scriptTemplateDir != null ? scriptTemplateDir.getAbsoluteFile() : (tplConf != null ? tplConf.getAbsoluteFile().getParentFile() : null);
		_isWindows         = isWindows;
	}

	File getServerListFile() { return new File(_confDir, "SERVER_LIST"); }
	File getBinDir()         { return new File(_baseDir, "bin"); }
	String getScriptExt()    { return _isWindows ? ".bat" : ".sh"; }

	static String getDbxHome()
	{
		return System.getProperty(DbxEnvironment.DBXTUNE_HOME, DbxTuneCentral.getAppHomeDir());
	}

	/** ${VAR}, $VAR and %VAR% in a start command: DbxCentral's own dirs first, then the environment */
	String expandVars(String str)
	{
		if (str == null)
			return null;
		Map<String, String> vars = new LinkedHashMap<>();
		vars.put("DBXTUNE_CENTRAL_BASE", _baseDir.getPath());
		vars.put("DBXTUNE_CENTRAL_CONF", _confDir.getPath());
		vars.put("DBXTUNE_CENTRAL_LOG" , _logDir.getPath());
		vars.put("DBXTUNE_HOME"        , getDbxHome());
		vars.put("HOME"                , System.getProperty("user.home"));
		vars.put("USERPROFILE"         , System.getProperty("user.home"));

		Pattern p = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)\\}|\\$([A-Za-z_][A-Za-z0-9_]*)|%([A-Za-z_][A-Za-z0-9_]*)%");
		Matcher m = p.matcher(str);
		StringBuffer sb = new StringBuffer();
		while (m.find())
		{
			String name = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
			String val  = vars.containsKey(name) ? vars.get(name) : System.getenv(name);
			m.appendReplacement(sb, Matcher.quoteReplacement(val != null ? val : m.group()));
		}
		m.appendTail(sb);
		String out = sb.toString();
		if (out.startsWith("~/"))
			out = System.getProperty("user.home") + out.substring(1);
		return out;
	}

	/** The script file a start command runs (null when it can't be told, for example "service xxx") */
	File resolveScript(String command)
	{
		if (StringUtil.isNullOrBlank(command))
			return null;
		String[] tokens = StringUtil.translateCommandline(expandVars(command.trim()), false);
		if (tokens.length == 0)
			return null;
		String first = tokens[0];
		if ( ! first.contains("/") && ! first.contains("\\") )
			return null;
		return new File(first);
	}

	/** Name the collector's info file, log and console file use: the alias, else the name */
	static String passwordKey(String serverName, String alias)
	{
		// Same as DbxTune: the -A alias, else the -S value up to the first ':' (host:port)
		if (StringUtil.hasValue(alias))
			return alias;
		return serverName.contains(":") ? serverName.substring(0, serverName.indexOf(':')) : serverName;
	}

	//-------------------------------------------------------------------------
	// HTTP
	//-------------------------------------------------------------------------
	private static boolean isAdmin(HttpServletRequest req)
	{
		return req.isUserInRole(DbxCentralRealm.ROLE_ADMIN) || "admin".equals(req.getRemoteUser());
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		ObjectMapper om = Helper.createObjectMapper();

		if ( ! isAdmin(req) )
		{
			sendError(resp, om, HttpServletResponse.SC_FORBIDDEN, "Admin role required.");
			return;
		}

		String op = StringUtil.nullToValue(req.getParameter("op"), "list").trim();
		try
		{
			Map<String, Object> out;
			switch (op)
			{
				case "list":     out = opList();                                break;
				case "scripts":  out = opScripts();                             break;
				case "switches": out = opSwitches();                            break;
				case "status":   out = opStatus(req.getParameter("name"));      break;
				case "passwords": out = opPasswords(isSecureOrLocal(req));      break;
				default:
					sendError(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Unknown GET operation: '" + op + "'.");
					return;
			}
			om.writeValue(resp.getWriter(), out);
		}
		catch (UserException ex)
		{
			sendError(resp, om, HttpServletResponse.SC_BAD_REQUEST, ex.getMessage());
		}
		catch (Exception ex)
		{
			_logger.error("ServerAdminServlet GET op='" + op + "' failed.", ex);
			sendError(resp, om, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex.toString());
		}
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		ObjectMapper om = Helper.createObjectMapper();

		if ( ! isAdmin(req) )
		{
			sendError(resp, om, HttpServletResponse.SC_FORBIDDEN, "Admin role required.");
			return;
		}

		String   bodyStr = IOUtils.toString(req.getInputStream(), StandardCharsets.UTF_8);
		JsonNode body    = StringUtil.hasValue(bodyStr) ? om.readTree(bodyStr) : om.createObjectNode();
		String   op      = StringUtil.nullToValue(req.getParameter("op"), body.path("op").asText("")).trim();
		String   actor   = "user '" + req.getRemoteUser() + "' from '" + req.getRemoteAddr() + "'";

		try
		{
			Map<String, Object> out;
			switch (op)
			{
				case "buildRow":       out = opBuildRow(body);                   break;
				case "save":           out = opSave(body, actor);                break;
				case "testConnection": out = opTestConnection(body);             break;
				case "dryRun":         out = opDryRun    (body.path("name").asText(), actor); break;
				case "dryRunEdited":   out = opDryRunEdited(body, actor);        break;
				case "start":          out = opStart     (body.path("name").asText(), actor); break;
				case "stop":           out = opStop      (body.path("name").asText(), actor); break;
				case "restart":        out = opRestart   (body.path("name").asText(), actor); break;
				case "removeStep":     out = opRemoveStep(body.path("name").asText(), body.path("step").asText(), actor); break;
				case "setHidden":      out = opSetHidden (body.path("name").asText(), body.path("hidden").asBoolean(true), actor); break;
				case "setEnabled":     out = opSetEnabled(body.path("name").asText(), body.path("enabled").asBoolean(true), actor); break;
				case "passwordSet":    out = opPasswordSet   (body, actor);      break;
				case "passwordRemove": out = opPasswordRemove(body, actor);      break;
				case "passwordTest":   out = opPasswordTest  (body);             break;
				case "passwordLookup": out = opPasswordLookup(body);             break;
				default:
					sendError(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Unknown POST operation: '" + op + "'.");
					return;
			}
			om.writeValue(resp.getWriter(), out);
		}
		catch (UserException ex)
		{
			sendError(resp, om, HttpServletResponse.SC_BAD_REQUEST, ex.getMessage());
		}
		catch (Exception ex)
		{
			_logger.error("ServerAdminServlet POST op='" + op + "' failed.", ex);
			sendError(resp, om, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex.toString());
		}
	}

	/** An error the user can fix (bad input): answered with HTTP 400 and the message */
	static class UserException extends Exception
	{
		private static final long serialVersionUID = 1L;
		UserException(String msg) { super(msg); }
	}

	/** HTTPS (also behind a proxy), or a browser on this host: a password typed in the page does not go over the network as plain text */
	private static boolean isSecureOrLocal(HttpServletRequest req)
	{
		if (req.isSecure() || "https".equalsIgnoreCase(req.getHeader("X-Forwarded-Proto")))
			return true;
		try { return java.net.InetAddress.getByName(req.getRemoteAddr()).isLoopbackAddress(); }
		catch (Exception ex) { return false; }
	}

	private static void sendError(HttpServletResponse resp, ObjectMapper om, int httpStatus, String message)
	throws IOException
	{
		resp.setStatus(httpStatus);
		Map<String, Object> err = new LinkedHashMap<>();
		err.put("status",  "FAILED");
		err.put("message", message != null ? message : "Unexpected error");
		om.writeValue(resp.getWriter(), err);
	}

	private ServerListFile readServerList()
	throws IOException, UserException
	{
		File f = getServerListFile();
		if ( ! f.exists() )
			throw new UserException("The file '" + f + "' does not exist.");
		return ServerListFile.read(f);
	}

	private List<Map<String, Object>> problemsToJson(List<Problem> problems)
	{
		List<Map<String, Object>> list = new ArrayList<>();
		for (Problem p : problems)
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("lineNo",  p.lineNo);
			m.put("error",   p.error);
			m.put("message", p.message);
			list.add(m);
		}
		return list;
	}

	//-------------------------------------------------------------------------
	// op = list
	//-------------------------------------------------------------------------
	Map<String, Object> opList()
	throws IOException, UserException
	{
		ServerListFile slf = readServerList();

		// The servers DbxCentral has recorded data for (a "session" per server): matched to the rows, the rest is "recorded only"
		List<DbxCentralSessions> sessions = null;
		String sessionsError = null;
		try
		{
			sessions = readSessions();
		}
		catch (Exception ex)
		{
			sessionsError = "Could not read the recorded servers: " + ex;
			_logger.warn("ServerAdminServlet: " + sessionsError);
		}
		Map<String, DbxCentralSessions> sessionByName = new LinkedHashMap<>();
		if (sessions != null)
			for (DbxCentralSessions s : sessions)
				sessionByName.put(s.getServerName(), s);
		Set<String> matched = new HashSet<>();

		List<Map<String, Object>> rows = new ArrayList<>();
		for (Line l : slf.getLines())
		{
			if (l.type == LineType.GROUP || l.type == LineType.LABEL)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("type",   l.type == LineType.GROUP ? "group" : "label");
				m.put("lineNo", l.lineNo);
				m.put("text",   l.formatText);
				rows.add(m);
			}
			else if (l.type == LineType.SERVER)
			{
				Map<String, Object> m = serverToJson(l);
				DbxCentralSessions s = findSession(sessionByName, l);
				if (s != null)
					matched.add(s.getServerName());
				m.put("recorded", s != null ? sessionToJson(s) : null);
				rows.add(m);
			}
		}

		List<Map<String, Object>> recordedOnly = new ArrayList<>();
		for (DbxCentralSessions s : sessionByName.values())
			if ( ! matched.contains(s.getServerName()) )
				recordedOnly.add(sessionToJson(s));

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",         "success");
		out.put("isWindows",      _isWindows);
		out.put("serverListFile", getServerListFile().getPath());
		out.put("baseDir",        _baseDir.getPath());
		out.put("binDir",         getBinDir().getPath());
		out.put("dbxHome",        getDbxHome());
		out.put("groups",         slf.getGroupNames());
		out.put("rows",           rows);
		out.put("recordedOnly",   recordedOnly);
		out.put("sessionsError",  sessionsError);
		out.put("problems",       problemsToJson(slf.validate(this::resolveScript)));
		if (_isWindows)
		{
			Map<String, Object> st = new LinkedHashMap<>();
			st.put("url",       getStarterUrl());
			st.put("reachable", isStarterReachable());
			out.put("starter", st);
		}
		return out;
	}

	/** The servers DbxCentral has recorded data for, the last session of each (null when there is no DbxCentral database, as in tests) */
	List<DbxCentralSessions> readSessions()
	throws Exception
	{
		return CentralPersistReader.hasInstance() ? CentralPersistReader.getInstance().getSessions(true, -1) : null;
	}

	/** The SERVER_LIST row of a recorded server name: by field 1 or the -A alias, else by the collector's own -S (a row without -A) */
	static Line findRowOfRecorded(ServerListFile slf, String name)
	{
		Line l = slf.findServer(name);
		if (l != null)
			return l;
		for (Line x : slf.getServers())
			if (name.equals(collectorName(x)))
				return x;
		return null;
	}

	/** The recorded data of a SERVER_LIST row: it is saved under the -A alias, else the collector's -S, else field 1 */
	static DbxCentralSessions findSession(Map<String, DbxCentralSessions> sessionByName, Line l)
	{
		for (String n : new String[] { l.aliasName, collectorName(l), l.name })
			if (n != null && sessionByName.containsKey(n))
				return sessionByName.get(n);
		return null;
	}

	private static Map<String, Object> sessionToJson(DbxCentralSessions s)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name",           s.getServerName());
		m.put("displayName",    s.getServerDisplayName());
		m.put("product",        s.getProductString());
		m.put("numOfSamples",   s.getNumOfSamples());
		m.put("lastSampleTime", s.getLastSampleTime() != null ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(s.getLastSampleTime()) : null);
		m.put("ageSec",         s.getLastSampleTime() != null ? (System.currentTimeMillis() - s.getLastSampleTime().getTime()) / 1000 : null);
		m.put("hidden",         s.hasStatus(DbxCentralSessions.ST_DISABLED));
		return m;
	}

	/**
	 * Hide / show a server in DbxCentral (the session status DISABLED): not on the overview and graph pages,
	 * and no "no data received" alarm. Not the same as field 2 in SERVER_LIST (start the collector or not).
	 */
	Map<String, Object> opSetHidden(String name, boolean hidden, String actor)
	throws Exception
	{
		if (StringUtil.isNullOrBlank(name))
			throw new UserException("No server name.");
		if ( ! CentralPersistReader.hasInstance() )
			throw new UserException("There is no DbxCentral database to change.");
		CentralPersistReader reader = CentralPersistReader.getInstance();
		int rows = hidden ? reader.sessionStatusSet(name, DbxCentralSessions.ST_DISABLED) : reader.sessionStatusUnSet(name, DbxCentralSessions.ST_DISABLED);
		if (rows == 0)
			throw new UserException("DbxCentral has no recorded data for '" + name + "'.");
		_logger.info("ServerAdminServlet: " + (hidden ? "HIDE" : "SHOW") + " '" + name + "' in DbxCentral (session status DISABLED " + (hidden ? "set" : "unset") + ", " + rows + " row(s)) by " + actor + ".");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",  "success");
		out.put("message", hidden
				? "'" + name + "' is now hidden in DbxCentral: not on the overview and graph pages, and no \"no data received\" alarm. The collector is not stopped by this."
				: "'" + name + "' is shown in DbxCentral again.");
		return out;
	}

	private Map<String, Object> serverToJson(Line l)
	{
		DbmsType type   = typeFromCommand(l.command);
		File     script = resolveScript(l.command);
		String   key    = l.getNameOrAlias();
		long     pid    = getRunningPid(collectorName(l));

		Map<String, Object> m = new LinkedHashMap<>();
		m.put("type",         "server");
		m.put("lineNo",       l.lineNo);
		m.put("name",         l.name);
		m.put("alias",        l.aliasName);
		m.put("displayName",  l.displayName);
		m.put("nameOrAlias",  key);
		m.put("enabled",      l.enabled);
		m.put("description",  l.description);
		m.put("command",      l.command);
		m.put("commandExpanded", expandVars(StringUtil.nullToValue(l.command, "").replace("<SRVNAME>", l.name)));
		m.put("group",        l.groupName);
		m.put("dbmsType",     type != null ? type.key     : null);
		m.put("product",      type != null ? type.product : null);
		m.put("script",       script != null ? script.getName() : null);
		m.put("scriptInBin",  script != null && script.getAbsoluteFile().getParentFile() != null && script.getAbsoluteFile().getParentFile().equals(getBinDir().getAbsoluteFile()));
		m.put("scriptExists", script == null || script.exists());
		m.put("running",      pid > 0);
		m.put("pid",          pid > 0 ? pid : null);
		m.put("state",        pid > 0 ? "running" : (l.enabled ? "stopped" : "disabled"));
		m.put("logFile",      key + ".log");
		m.put("consoleFile",  key + ".console");
		m.put("edit",         parseCommandForEdit(l, script));
		return m;
	}

	/**
	 * How the "Edit" dialog shows the start command: a wrapper in bin/ + switches ('existing'),
	 * or the command as it is ('custom', for everything else).
	 */
	Map<String, Object> parseCommandForEdit(Line l, File script)
	{
		Map<String, Object> e = new LinkedHashMap<>();
		e.put("scriptChoice",  "custom");
		e.put("customCommand", StringUtil.nullToValue(l.command, "").replace(";", "\\;"));

		boolean inBin = script != null && script.getAbsoluteFile().getParentFile() != null
				&& script.getAbsoluteFile().getParentFile().equals(getBinDir().getAbsoluteFile())
				&& SAFE_SCRIPT_NAME.matcher(script.getName()).matches();
		String[] tokens = StringUtil.translateCommandline(StringUtil.nullToValue(l.command, ""), false);
		if ( ! inBin || tokens.length < 2 || ! "<SRVNAME>".equals(tokens[1]) )
			return e;

		// short/long name -> {short, hasArg}
		Map<String, Object[]> opts = new LinkedHashMap<>();
		for (Option o : DbxTune.buildCommandLineOptions().getOptions())
		{
			Object[] v = new Object[] { switchKey(o), o.hasArg() || o.hasArgs() };
			if (o.getOpt()     != null) opts.put("-"  + o.getOpt(),     v);
			if (o.getLongOpt() != null) opts.put("--" + o.getLongOpt(), v);
			// A long name after ONE dash (-displayName, -localHostMon): DefaultParser takes it as the long option (before -d + "isplayName")
			if (o.getLongOpt() != null) opts.putIfAbsent("-" + o.getLongOpt(), v);
		}

		List<Map<String, String>> switches = new ArrayList<>();
		for (int i = 2; i < tokens.length; i++)
		{
			String tok = tokens[i];
			String opt = null, val = "";
			if (opts.containsKey(tok))
			{
				opt = (String) opts.get(tok)[0];
				if ((Boolean) opts.get(tok)[1])
				{
					if (i + 1 >= tokens.length)
						return e;
					val = tokens[++i];
				}
			}
			else if (tok.startsWith("--") && tok.contains("=") && opts.containsKey(tok.substring(0, tok.indexOf('='))))
			{
				opt = (String) opts.get(tok.substring(0, tok.indexOf('=')))[0];
				val = tok.substring(tok.indexOf('=') + 1);
			}
			else if (tok.length() > 2 && tok.startsWith("-") && ! tok.startsWith("--") && opts.containsKey(tok.substring(0, 2)) && (Boolean) opts.get(tok.substring(0, 2))[1])
			{
				opt = tok.substring(0, 2);   // -Aalias
				val = tok.substring(2);
			}
			else
				return e; // something else: keep it as a custom command

			Map<String, String> sw = new LinkedHashMap<>();
			sw.put("opt",   opt);
			sw.put("value", val);
			switches.add(sw);
		}
		e.put("scriptChoice", "existing");
		e.put("script",       script.getName());
		e.put("switches",     switches);
		return e;
	}

	Map<String, Object> opSetEnabled(String name, boolean enabled, String actor)
	throws IOException, UserException
	{
		ServerListFile slf = readServerList();
		if ( ! slf.setEnabled(name, enabled) )
			throw new UserException("Server '" + name + "' is not in SERVER_LIST.");

		File slFile = getServerListFile();
		File bak    = ConfUpdateAdminServlet.createTimestampedBackup(slFile, "bak");
		slf.write(slFile);
		_logger.info("ServerAdminServlet: " + (enabled ? "ENABLE" : "DISABLE") + " '" + name + "' in '" + slFile + "' (backup '" + bak.getName() + "') by " + actor + ".");
		if (_isWindows)
			notifyStarterReload();

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",  "success");
		out.put("message", (enabled ? "Enabled '" : "Disabled '") + name + "' in SERVER_LIST (field 2 = " + (enabled ? "1" : "0") + "). "
				+ (enabled ? "Start it with 'Start'." : "A running collector is not stopped by this: use 'Stop'."));
		return out;
	}

	/** pid of the running collector (from its info file), or -1 */
	/**
	 * The name the collector itself uses for its info file (DbxTune: the -A alias, else the raw -S value):
	 * the alias, else the -S of the start command (when it is not &lt;SRVNAME&gt;, so field 1 can be any name), else field 1
	 */
	static String collectorName(Line l)
	{
		if (StringUtil.hasValue(l.aliasName))
			return l.aliasName;
		String s = switchValue(l.command, "S", "server");
		if (StringUtil.hasValue(s) && ! s.contains("<SRVNAME>"))
			return s;
		return l.name;
	}

	long getRunningPid(String nameOrAlias)
	{
		File f = new File(_infoDir, nameOrAlias + ".dbxtune");
		if ( ! f.exists() )
			return -1;
		try
		{
			Configuration conf = new Configuration(f.getAbsolutePath());
			conf.load();
			long pid = conf.getLongProperty("dbxtune.pid", -1); // propdoc:ignore: collector info file
			if (pid <= 0)
				return -1;
			return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false) ? pid : -1;
		}
		catch (Exception ex)
		{
			_logger.debug("Problems reading info file '" + f + "'.", ex);
			return -1;
		}
	}

	//-------------------------------------------------------------------------
	// op = scripts
	//-------------------------------------------------------------------------
	/** What a start wrapper sets: parsed from the line that calls the collector (xxxtune.sh / xxxtune.bat) */
	static class WrapperInfo
	{
		String       name;
		String       dbmsType;
		String       cfgFile;
		String       dbmsUser;
		List<String> switches = new ArrayList<>(); // short names ('-U', '-n', '--savedir' -> '-R') of the switches it sets
		String       collectorLine;
	}

	static WrapperInfo parseWrapper(File f)
	throws IOException
	{
		WrapperInfo wi = new WrapperInfo();
		wi.name = f.getName();
		DbmsType t = typeFromCommand(f.getName());
		wi.dbmsType = t != null ? t.key : null;

		boolean isBat = f.getName().toLowerCase(Locale.ROOT).endsWith(".bat");
		Pattern collectorCall = Pattern.compile("(?i)[/\\\\]bin[/\\\\][a-z0-9]+tune\\." + (isBat ? "bat" : "sh") + "\\b");
		Pattern cfgAssign     = Pattern.compile("(?i)^\\s*(set\\s+)?cfgFile=(.*)$");
		Pattern userAssign    = Pattern.compile("(?i)^\\s*(set\\s+)?dbmsUser=(.*)$");

		for (String raw : Files.readAllLines(f.toPath(), StandardCharsets.ISO_8859_1))
		{
			String line = raw.trim();
			if (line.isEmpty() || line.startsWith("#") || line.toLowerCase(Locale.ROOT).startsWith("rem ") || line.startsWith("::") || line.toLowerCase(Locale.ROOT).startsWith("@rem"))
				continue;

			Matcher m;
			if (wi.cfgFile  == null && (m = cfgAssign .matcher(line)).matches()) wi.cfgFile  = m.group(2).trim();
			if (wi.dbmsUser == null && (m = userAssign.matcher(line)).matches()) wi.dbmsUser = m.group(2).trim();

			if (collectorCall.matcher(line).find())
				wi.collectorLine = line; // the last one wins (the active call)
		}

		if (wi.collectorLine != null)
		{
			// long name -> the dialog's key (-X, or --name for a long name only)
			Map<String, String> longToKey = new LinkedHashMap<>();
			for (Option o : DbxTune.buildCommandLineOptions().getOptions())
				if (o.getLongOpt() != null)
					longToKey.put(o.getLongOpt().toLowerCase(Locale.ROOT), switchKey(o));

			String[] tokens = wi.collectorLine.split("\\s+");
			for (int i = 1; i < tokens.length; i++)
			{
				String tok = tokens[i];
				String sw  = null;
				// a long name after one dash too (-displayName, -localHostMon), as DefaultParser takes it
				String lng = tok.startsWith("-") ? tok.replaceFirst("^--?", "").split("[^A-Za-z0-9]")[0].toLowerCase(Locale.ROOT) : "";
				if (tok.contains("osUserSwitch"))
					sw = "-u";
				else if (longToKey.containsKey(lng) && (tok.startsWith("--") || lng.length() == tok.length() - 1 || tok.charAt(lng.length() + 1) == '='))
					sw = longToKey.get(lng);
				else if (tok.startsWith("--"))
					sw = tok.split("=")[0];
				else if (tok.startsWith("-") && tok.length() >= 2)
					sw = tok.substring(0, 2);

				if (sw != null && ! wi.switches.contains(sw))
					wi.switches.add(sw);
			}
		}
		return wi;
	}

	private Map<String, Object> wrapperToJson(WrapperInfo wi, boolean isTemplate)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("name",       wi.name);
		m.put("dbmsType",   wi.dbmsType);
		m.put("cfgFile",    wi.cfgFile);
		m.put("dbmsUser",   wi.dbmsUser);
		m.put("switches",   wi.switches);
		m.put("isTemplate", isTemplate);
		// No line that calls the collector: it can't start one (the Windows .bat templates of some types are only "echo SORRY NOT YET IMPLEMENTED")
		m.put("usable",     wi.collectorLine != null);
		return m;
	}

	Map<String, Object> opScripts()
	throws IOException
	{
		String ext = getScriptExt();

		List<Map<String, Object>> wrappers = new ArrayList<>();
		File[] binFiles = getBinDir().listFiles((d, n) -> n.startsWith("start_") && n.endsWith(ext) && ! n.equals("start_dbxcentral" + ext) && ! n.startsWith("start_ALL"));
		if (binFiles != null)
		{
			Arrays.sort(binFiles);
			for (File f : binFiles)
				wrappers.add(wrapperToJson(parseWrapper(f), false));
		}

		List<Map<String, Object>> templates = new ArrayList<>();
		if (_scriptTemplateDir != null)
		{
			for (DbmsType t : TYPES)
			{
				File f = new File(_scriptTemplateDir, t.templateBase() + ext);
				if (f.isFile())
					templates.add(wrapperToJson(parseWrapper(f), true));
			}
		}

		List<Map<String, Object>> types = new ArrayList<>();
		for (DbmsType t : TYPES)
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("key",         t.key);
			m.put("product",     t.product);
			m.put("defaultPort", t.defaultPort);
			m.put("template",    t.templateBase() + ext);
			List<String> confs = new ArrayList<>();
			File[] cf = _confDir.listFiles((d, n) -> n.startsWith(t.confPrefix + ".GENERIC") && n.endsWith(".conf"));
			if (cf != null)
			{
				Arrays.sort(cf);
				for (File f : cf)
					confs.add(f.getName());
			}
			m.put("confFiles", confs);
			types.add(m);
		}

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",    "success");
		out.put("isWindows", _isWindows);
		out.put("binDir",    getBinDir().getPath());
		out.put("wrappers",  wrappers);
		out.put("templates", templates);
		out.put("types",     types);
		return out;
	}

	//-------------------------------------------------------------------------
	// op = switches
	//-------------------------------------------------------------------------
	/** The switches the dialog offers, with a description (DbxTune's Options have none). Passwords (-P, -p) are left out: they go to the password file. */
	private static final String[][] SWITCH_DESC = {
			// short, description, group
			{ "A", "Alias: names the log files, recordings and the DbxCentral schema (needed when the name has / \\ : ;)", "common" },
			{ "N", "Display name on the DbxCentral landing page and in alarm mails (_My_Name_ = spaces)",                  "common" },
			{ "O", "Extra JDBC URL options (key=val;key=val)",                                                         "common" },
			{ "u", "SSH user for host monitoring (OS counters)",                                                       "common" },
			{ "s", "SSH host for host monitoring (default: the host of the server name)",                              "common" },
			{ "k", "SSH key file for host monitoring",                                                                 "common" },
			{ "localHostMon", "Host monitoring on this host (no SSH)",                                                 "common" },
			{ "i", "Sample interval in seconds",                                                                       "common" },
			{ "D", "Java system property: -Dname=value",                                                               "other"  },
			{ "r", "ASE: configure the server for monitoring if needed",                                               "other"  },
			{ "f", "Stop the collector after # hours",                                                                 "other"  },
			{ "e", "Start recording at HH:MM",                                                                         "other"  },
			{ "x", "Debug options: dbg1,dbg2",                                                                         "other"  },
			{ "localHostMonWrapperCmd", "Wrapper command for local host monitoring",                                   "other"  },
			{ "n", "No GUI collector: the .conf file",                                                                 "direct" },
			{ "U", "DBMS user",                                                                                        "direct" },
			{ "S", "Server to connect to (<SRVNAME>)",                                                                 "direct" },
			{ "L", "Log file or directory",                                                                            "direct" },
			{ "R", "Save directory (H2 recordings)",                                                                   "direct" },
			{ "H", "Home directory",                                                                                   "direct" },
	};

	/**
	 * How a switch is written in SERVER_LIST and named in the dialog: -X, or --name for an option with only a long name (localHostMon).
	 * Older rows and start scripts have -localHostMon (one dash): read as the same switch (DefaultParser accepts both).
	 */
	static String switchKey(Option o)
	{
		return o.getOpt() != null ? "-" + o.getOpt() : "--" + o.getLongOpt();
	}

	Map<String, Object> opSwitches()
	{
		Map<String, Option> byName = new LinkedHashMap<>();
		for (Option o : DbxTune.buildCommandLineOptions().getOptions())
			byName.put(o.getOpt() != null ? o.getOpt() : o.getLongOpt(), o);

		List<Map<String, Object>> list = new ArrayList<>();
		for (String[] sd : SWITCH_DESC)
		{
			Option o = byName.get(sd[0]);
			if (o == null)
				continue;
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("short",  o.getOpt()     != null ? "-"  + o.getOpt()     : null);
			m.put("long",   o.getLongOpt() != null ? "--" + o.getLongOpt() : null);
			m.put("key",    switchKey(o));
			m.put("hasArg", o.hasArg() || o.hasArgs());
			m.put("desc",   sd[1]);
			m.put("group",  sd[2]);
			list.add(m);
		}

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",   "success");
		out.put("switches", list);
		return out;
	}

	//-------------------------------------------------------------------------
	// op = buildRow / save
	//-------------------------------------------------------------------------
	/** The "Add server" dialog, as sent by dbxServerAdmin.js */
	static class ServerSpec
	{
		String  originalName;   // null = add
		String  name;
		boolean enabled = true;
		String  description;
		String  group;          // null = keep place, "" = no group, else a group (new or existing)
		String  dbmsType;
		String  scriptChoice;   // existing | template | direct
		String  script;         // existing: file name in bin/
		String  newScriptName;  // template: file name of the copy in bin/
		String  confFile;       // template/direct: <type>.GENERIC[.SIZE].conf
		String  dbmsUser;       // template/direct
		String  dbmsPassword;   // saved in the password file (never in SERVER_LIST)
		String  sshUser;        // direct
		String  customCommand;  // custom: field 4 as written
		List<String[]> switches = new ArrayList<>(); // {"-A", "alias"} ...
		boolean start;
	}

	static ServerSpec specFromJson(JsonNode b)
	{
		ServerSpec s = new ServerSpec();
		s.originalName  = b.hasNonNull("originalName") && ! b.get("originalName").asText().isEmpty() ? b.get("originalName").asText() : null;
		s.name          = b.path("name").asText("").trim();
		s.enabled       = b.path("enabled").asBoolean(true);
		s.description   = b.path("description").asText("");
		s.group         = b.hasNonNull("group") ? b.get("group").asText("") : null;
		s.dbmsType      = b.path("dbmsType").asText("");
		s.scriptChoice  = b.path("scriptChoice").asText("existing");
		s.script        = b.path("script").asText("");
		s.newScriptName = b.path("newScriptName").asText("");
		s.confFile      = b.path("confFile").asText("");
		s.dbmsUser      = b.path("dbmsUser").asText("").trim();
		s.dbmsPassword  = b.path("dbmsPassword").asText("");
		s.sshUser       = b.path("sshUser").asText("").trim();
		s.customCommand = b.path("customCommand").asText("").trim();
		s.start         = b.path("start").asBoolean(false);
		for (JsonNode sw : b.path("switches"))
		{
			String opt = sw.path("opt").asText("").trim();
			String val = sw.path("value").asText("").trim();
			if ( ! opt.isEmpty() )
				s.switches.add(new String[] { opt, val });
		}
		return s;
	}

	/** Quote a switch value for the start command when it has blanks */
	private static String quote(String val)
	{
		return val.matches(".*\\s.*") ? "\"" + val.replace("\"", "") + "\"" : val;
	}

	/**
	 * The long form of a switch, as written in a built row (readable): -A -> --serverAlias. The switch itself if it has no long name.
	 * Not -D: written as java's own -D (--javaSystemProp is the same, but nobody writes it so).
	 */
	static String longSwitch(String sw)
	{
		if ("-D".equals(sw))
			return sw;
		for (Option o : DbxTune.buildCommandLineOptions().getOptions())
			if (o.getLongOpt() != null && sw.equals(switchKey(o)))
				return "--" + o.getLongOpt();
		return sw;
	}

	/** The extra switches, long form when the switch has one: ' --serverAlias alias' */
	static String switchesToString(List<String[]> switches)
	{
		StringBuilder sb = new StringBuilder();
		for (String[] sw : switches)
		{
			sb.append(' ').append(longSwitch(sw[0]));
			if (StringUtil.hasValue(sw[1]))
				sb.append(' ').append(quote(sw[1]));
		}
		return sb.toString();
	}

	/** Field 4 of the row */
	String buildCommand(ServerSpec s)
	throws UserException
	{
		String sep   = "/"; // SERVER_LIST uses ${DBXTUNE_CENTRAL_BASE}/bin/... on Windows too (see SERVER_LIST.windows)
		String extra = switchesToString(s.switches);
		String choice = StringUtil.nullToValue(s.scriptChoice, "existing");

		if ("existing".equals(choice) || "template".equals(choice))
		{
			String script = "existing".equals(choice) ? s.script : s.newScriptName;
			if (StringUtil.isNullOrBlank(script))
				throw new UserException("Choose a start script.");
			if ( ! SAFE_SCRIPT_NAME.matcher(script).matches() || ! script.endsWith(getScriptExt()) )
				throw new UserException("Start script name '" + script + "' must look like start_xxx" + getScriptExt() + " (letters, digits, '.', '_', '-').");
			return "${DBXTUNE_CENTRAL_BASE}" + sep + "bin" + sep + script + " <SRVNAME>" + extra;
		}
		else if ("direct".equals(choice))
		{
			DbmsType t = getType(s.dbmsType);
			if (t == null)
				throw new UserException("Choose a DBMS type.");
			if (StringUtil.isNullOrBlank(s.confFile))
				throw new UserException("Choose a config file (-n).");
			if (StringUtil.isNullOrBlank(s.dbmsUser))
				throw new UserException("Enter the DBMS user (-U).");

			StringBuilder sb = new StringBuilder();
			sb.append("${DBXTUNE_HOME}").append(sep).append("bin").append(sep).append(t.collectorScript()).append(getScriptExt());
			// long switch names: readable in SERVER_LIST
			sb.append(" --noGui ${DBXTUNE_CENTRAL_BASE}").append(sep).append("conf").append(sep).append(s.confFile);
			sb.append(" --user ").append(s.dbmsUser);
			sb.append(" --server <SRVNAME>");
			if (StringUtil.hasValue(s.sshUser))
				sb.append(" --sshUser ").append(s.sshUser);
			sb.append(" --logfile ${DBXTUNE_CENTRAL_BASE}").append(sep).append("log");
			sb.append(" --savedir ${DBXTUNE_CENTRAL_BASE}").append(sep).append("data");
			if ("ase".equals(t.key))
				sb.append(" --reconfigure");
			sb.append(extra);
			return sb.toString();
		}
		else if ("custom".equals(choice))
		{
			if (StringUtil.isNullOrBlank(s.customCommand))
				throw new UserException("Enter the start command.");
			if (s.customCommand.contains("\n") || s.customCommand.contains("\r"))
				throw new UserException("The start command must be one line.");
			if (s.customCommand.replace("\\;", "").contains(";"))
				throw new UserException("The start command can't have a ';' (write it as '\\;').");
			return s.customCommand;
		}
		throw new UserException("Unknown start script choice '" + choice + "'.");
	}

	/** The value of a switch in a command line: -Sval, -S val, --server val, --server=val (null if it is not there) */
	static String switchValue(String command, String shortOpt, String longOpt)
	{
		if (StringUtil.isNullOrBlank(command))
			return null;
		String[] t = StringUtil.translateCommandline(command, false);
		for (int i = 0; i < t.length; i++)
		{
			String tok = t[i];
			if (tok.equals("-" + shortOpt) || tok.equals("--" + longOpt))
				return i + 1 < t.length ? t[i + 1] : null;
			if (tok.startsWith("--" + longOpt + "="))
				return tok.substring(longOpt.length() + 3);
			if (tok.startsWith("-" + shortOpt) && ! tok.startsWith("--") && tok.length() > 2)
				return tok.substring(2);
		}
		return null;
	}

	/** A switch of the "command of my own", with &lt;SRVNAME&gt; replaced (null if it is not there, or for the other choices) */
	private static String customSwitch(ServerSpec s, String shortOpt, String longOpt)
	{
		if ( ! "custom".equals(s.scriptChoice) )
			return null;
		String v = switchValue(s.customCommand, shortOpt, longOpt);
		return StringUtil.hasValue(v) ? v.replace("<SRVNAME>", StringUtil.nullToValue(s.name, "")) : null;
	}

	/** The alias: -A / --serverAlias in the spec's switches, or in the "command of my own" */
	static String aliasOf(ServerSpec s)
	{
		for (String[] sw : s.switches)
			if (("-A".equals(sw[0]) || "--serverAlias".equals(sw[0])) && StringUtil.hasValue(sw[1]))
				return sw[1];
		return customSwitch(s, "A", "serverAlias");
	}

	/**
	 * The server the collector connects to: field 1 (&lt;SRVNAME&gt;), or the -S of a "command of my own"
	 * (then field 1 can be any name, for example DUMMY_NAME, and is NOT what the collector uses)
	 */
	static String connectServer(ServerSpec s)
	{
		String v = customSwitch(s, "S", "server");
		return v != null ? v : s.name;
	}

	/** The DBMS user the collector will use: from the dialog (template/direct), the existing wrapper's dbmsUser, or the -U of a command of my own */
	String effectiveDbmsUser(ServerSpec s)
	{
		String cu = customSwitch(s, "U", "user");
		if (cu != null && ! cu.contains("$") && ! cu.contains("%"))
			return cu;
		if ( ! "existing".equals(s.scriptChoice) )
			return s.dbmsUser;
		try
		{
			File f = new File(getBinDir(), s.script);
			if (SAFE_SCRIPT_NAME.matcher(s.script).matches() && f.isFile())
			{
				String u = parseWrapper(f).dbmsUser;
				if (StringUtil.hasValue(u) && ! u.contains("$") && ! u.contains("%"))
					return u;
			}
		}
		catch (IOException ignore) {}
		return s.dbmsUser;
	}

	private void checkSpec(ServerSpec s)
	throws UserException
	{
		if (StringUtil.isNullOrBlank(s.name))
			throw new UserException("Enter the server name.");
		if (s.name.contains(";") || s.name.matches(".*\\s.*"))
			throw new UserException("The server name can't have a ';' or blanks.");
		if (s.description != null && s.description.contains("\n"))
			throw new UserException("The description must be one line.");
		for (String[] sw : s.switches)
		{
			if ( ! sw[0].matches("^--?[A-Za-z][A-Za-z0-9]*$") )
				throw new UserException("Bad switch '" + sw[0] + "'.");
			if (sw[1].contains(";") || sw[1].contains("\n") || sw[1].contains("\""))
				throw new UserException("The value of " + sw[0] + " can't have ';', '\"' or a line break.");
		}
		if ( ! StringUtil.nullToValue(s.dbmsUser, "").matches("^[^\\s;\"]*$") || ! StringUtil.nullToValue(s.sshUser, "").matches("^[^\\s;\"]*$"))
			throw new UserException("A user name can't have blanks, ';' or '\"'.");
	}

	/** The file as it would be after the change, without writing it (newRow[0] = the added/changed row) */
	private ServerListFile applySpec(ServerSpec s, String row, Line[] newRow)
	throws IOException, UserException
	{
		ServerListFile slf = readServerList();
		Line l = slf.upsertServer(s.originalName, row, s.group);
		if (l == null)
			throw new UserException("Server '" + s.originalName + "' was not found in SERVER_LIST (changed by someone else? Reload the page).");
		if (newRow != null)
			newRow[0] = l;
		return slf;
	}

	Map<String, Object> opBuildRow(JsonNode body)
	throws IOException, UserException
	{
		ServerSpec s = specFromJson(body);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status", "success");

		List<Problem> problems = new ArrayList<>();
		String row = null;
		try
		{
			checkSpec(s);
			String cmd = buildCommand(s);
			row = ServerListFile.formatRow(s.name, s.enabled, s.description, cmd);
			out.put("command",         cmd);
			out.put("commandExpanded", expandVars(cmd.replace("<SRVNAME>", s.name)));

			Line[] me = new Line[1];
			ServerListFile after = applySpec(s, row, me);
			Function<String, File> resolver = c -> {
				File f = resolveScript(c);
				// A copy from a template does not exist yet: it is made by the save
				if (f != null && "template".equals(s.scriptChoice) && f.getName().equals(s.newScriptName))
					return null;
				return f;
			};
			problems.addAll(after.validate(resolver));
			// only the problems of this row; duplicates are checked here (validate() reports them on the later of the two rows)
			problems.removeIf(p -> p.lineNo != me[0].lineNo || p.message.contains("already used"));
			for (Line other : after.getServers())
			{
				if (other == me[0])
					continue;
				if (other.name.equals(me[0].name))
					problems.add(new Problem(me[0].lineNo, true, "Server name '" + me[0].name + "' is already used at line " + other.lineNo + "."));
				else if (other.getNameOrAlias().equals(me[0].getNameOrAlias()) || other.name.equals(me[0].getNameOrAlias()))
					problems.add(new Problem(me[0].lineNo, true, "The name/alias '" + me[0].getNameOrAlias() + "' is already used by '" + other.name + "' at line " + other.lineNo + " (it names the log files, recordings and the DbxCentral schema)."));
			}
		}
		catch (UserException ex)
		{
			problems.add(new Problem(0, true, ex.getMessage()));
		}

		String user = effectiveDbmsUser(s);
		out.put("row",         row);
		out.put("dbmsUser",    user);
		out.put("passwordKey", StringUtil.hasValue(s.name) ? passwordKey(connectServer(s), aliasOf(s)) : null);
		out.put("problems",    problemsToJson(problems));
		out.put("hasErrors",   ServerListFile.hasErrors(problems));
		return out;
	}

	/** The start script made from a template: a copy with cfgFile and dbmsUser set (executable on Unix) */
	void writeTemplateCopy(ServerSpec s, File tpl, File newScript)
	throws IOException
	{
		String text = new String(Files.readAllBytes(tpl.toPath()), StandardCharsets.ISO_8859_1);
		text = setWrapperVariable(text, "cfgFile",  s.confFile, true);
		text = setWrapperVariable(text, "dbmsUser", s.dbmsUser, false);
		Files.write(newScript.toPath(), text.getBytes(StandardCharsets.ISO_8859_1));
		if ( ! _isWindows )
		{
			try { Files.setPosixFilePermissions(newScript.toPath(), PosixFilePermissions.fromString("rwxr-xr-x")); }
			catch (UnsupportedOperationException ignore) {}
		}
	}

	Map<String, Object> opSave(JsonNode body, String actor)
	throws Exception
	{
		ServerSpec s = specFromJson(body);
		checkSpec(s);
		String cmd = buildCommand(s);
		String row = ServerListFile.formatRow(s.name, s.enabled, s.description, cmd);

		List<String> done = new ArrayList<>();

		// The new start wrapper: a copy of the template, with cfgFile and dbmsUser set
		File newScript = null;
		if ("template".equals(s.scriptChoice))
		{
			DbmsType t = getType(s.dbmsType);
			if (t == null)
				throw new UserException("Choose a DBMS type.");
			File tpl = _scriptTemplateDir != null ? new File(_scriptTemplateDir, t.templateBase() + getScriptExt()) : null;
			if (tpl == null || ! tpl.isFile())
				throw new UserException("The template '" + t.templateBase() + getScriptExt() + "' was not found in '" + _scriptTemplateDir + "'.");
			if (parseWrapper(tpl).collectorLine == null)
				throw new UserException("The template '" + tpl.getName() + "' does not start a collector (it is not done yet for " + t.product + " on this platform): choose 'No start script' instead.");
			newScript = new File(getBinDir(), s.newScriptName);
			if (newScript.exists())
				throw new UserException("The start script '" + newScript.getName() + "' already exists in bin/: choose it as an existing script, or give the copy another name.");
		}

		ServerListFile after = applySpec(s, row, null);
		final String newScriptName = newScript != null ? newScript.getName() : null;
		Function<String, File> resolver = c -> {
			File f = resolveScript(c);
			return (f != null && f.getName().equals(newScriptName)) ? null : f;
		};
		List<Problem> problems = after.validate(resolver);
		if (ServerListFile.hasErrors(problems))
		{
			StringBuilder sb = new StringBuilder("SERVER_LIST would have errors, nothing was saved:");
			for (Problem p : problems)
				if (p.error)
					sb.append("\n - ").append(p.message);
			throw new UserException(sb.toString());
		}

		if (newScript != null)
		{
			File tpl = new File(_scriptTemplateDir, getType(s.dbmsType).templateBase() + getScriptExt());
			getBinDir().mkdirs();
			writeTemplateCopy(s, tpl, newScript);
			done.add("Created the start script bin/" + newScript.getName() + " from the template " + tpl.getName() + ".");
			_logger.info("ServerAdminServlet: created start script '" + newScript + "' from template '" + tpl + "' by " + actor + ".");
		}

		// The file: backup + write
		File slFile = getServerListFile();
		File bak    = ConfUpdateAdminServlet.createTimestampedBackup(slFile, "bak");
		long sizeBefore = slFile.length();
		after.write(slFile);
		done.add((s.originalName == null ? "Added '" : "Updated '") + s.name + "' in SERVER_LIST (backup: backup/" + bak.getName() + ").");
		_logger.info("ServerAdminServlet: " + (s.originalName == null ? "ADD" : "UPDATE") + " server '" + s.name + "'"
				+ (s.originalName != null && ! s.originalName.equals(s.name) ? " (was '" + s.originalName + "')" : "")
				+ " in '" + slFile + "' (size " + sizeBefore + " -> " + slFile.length() + ", backup '" + bak.getName() + "') by " + actor + ". Row: " + row);

		// The password: in the password file, never in SERVER_LIST
		String user = effectiveDbmsUser(s);
		if (StringUtil.hasValue(s.dbmsPassword))
		{
			if (StringUtil.isNullOrBlank(user) || "integratedSecurity".equalsIgnoreCase(user))
				throw new UserException("Saved SERVER_LIST, but not the password: the DBMS user is not known (or is integratedSecurity, which needs no password).");
			String key = passwordKey(connectServer(s), aliasOf(s));
			OpenSslAesUtil.writePasswdToFile(s.dbmsPassword, user, key);
			done.add("Saved the password for user '" + user + "', server '" + key + "' in " + OpenSslAesUtil.getPasswordFilename() + ".");
			_logger.info("ServerAdminServlet: saved the password for user '" + user + "', server '" + key + "' by " + actor + ".");
		}

		if (_isWindows)
			notifyStarterReload();

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",   "success");
		out.put("row",      row);
		out.put("messages", done);
		out.put("problems", problemsToJson(problems));

		if (s.start)
		{
			Map<String, Object> st = opStart(s.name, actor);
			out.put("start", st);
		}
		return out;
	}

	/** Set 'name=value' (sh) or 'set name=value' (bat) on the first active assignment in a start wrapper */
	static String setWrapperVariable(String text, String name, String value, boolean isConfFile)
	{
		if (StringUtil.isNullOrBlank(value))
			return text;
		String[] lines = text.split("\n", -1);
		Pattern p = Pattern.compile("(?i)^(\\s*)(set\\s+)?" + name + "=(.*?)(\\r?)$");
		for (int i = 0; i < lines.length; i++)
		{
			Matcher m = p.matcher(lines[i]);
			if (m.matches())
			{
				String oldVal = m.group(3);
				String newVal = value;
				if (isConfFile)
				{
					// keep the directory part: ${dbxCentralBase}/conf/xxx.conf or %DBXTUNE_CENTRAL_CONF%\xxx.conf
					int idx = Math.max(oldVal.lastIndexOf('/'), oldVal.lastIndexOf('\\'));
					newVal = (idx >= 0 ? oldVal.substring(0, idx + 1) : "") + value;
				}
				lines[i] = m.group(1) + (m.group(2) != null ? m.group(2) : "") + name + "=" + newVal + m.group(4);
				break;
			}
		}
		return String.join("\n", lines);
	}

	//-------------------------------------------------------------------------
	// op = testConnection
	//-------------------------------------------------------------------------
	Map<String, Object> opTestConnection(JsonNode body)
	throws Exception
	{
		ServerSpec s = specFromJson(body);
		if (StringUtil.isNullOrBlank(s.name))
			throw new UserException("Enter the server name.");
		DbmsType t = getType(s.dbmsType);
		if (t == null)
			throw new UserException("Choose a DBMS type.");

		String user = effectiveDbmsUser(s);
		if (StringUtil.isNullOrBlank(user))
			throw new UserException("The DBMS user is not known: enter it (or choose a start script that sets dbmsUser).");

		boolean integrated = "integratedSecurity".equalsIgnoreCase(user);
		String  passwd     = s.dbmsPassword;
		String  pwdFrom    = "the dialog";
		if (StringUtil.isNullOrBlank(passwd) && ! integrated)
		{
			String key = passwordKey(connectServer(s), aliasOf(s));
			passwd  = OpenSslAesUtil.readPasswdFromFile(user, key);
			pwdFrom = "the password file (user '" + user + "', server '" + key + "')";
			if (passwd == null)
				throw new UserException("No password: enter one, or save it first. There is none in the password file for user '" + user + "', server '" + key + "'.");
		}

		return testDbmsLogin(t, connectServer(s), user, passwd, integrated, pwdFrom);
	}

	/** Log in to a DBMS (25 seconds max): the answer of testConnection, also used by the "Saved passwords" Test */
	private Map<String, Object> testDbmsLogin(DbmsType t, String name, String user, String passwd, boolean integrated, String pwdFrom)
	throws Exception
	{
		Properties props = new Properties();
		String     url;
		switch (t.key)
		{
			case "ase":
			case "rs":
			{
				String hostPort = name.contains(":") ? name : AseConnectionFactory.getIHostPortStr(name);
				if (StringUtil.isNullOrBlank(hostPort))
					throw new UserException("Server '" + name + "' is not in the interfaces file (" + AseConnectionFactory.getIFileName() + "): use host:port, or add it there.");
				url = "jdbc:sybase:Tds:" + hostPort;
				props.setProperty("ENCRYPT_PASSWORD", "true");
				props.setProperty("LOGIN_TIMEOUT", "15");
				break;
			}
			case "sqlserver":
				url = "jdbc:sqlserver://" + name + ";encrypt=true;trustServerCertificate=true;loginTimeout=15" + (integrated ? ";integratedSecurity=true" : "");
				break;
			case "postgres":
				url = "jdbc:postgresql://" + name + (name.contains("/") ? "" : "/postgres");
				props.setProperty("connectTimeout", "15");
				break;
			case "mysql":
				url = "jdbc:mysql://" + name;
				props.setProperty("connectTimeout", "15000");
				break;
			case "oracle":
				url = "jdbc:oracle:thin:@//" + name;
				props.setProperty("oracle.net.CONNECT_TIMEOUT", "15000");
				break;
			case "db2":
				url = "jdbc:db2://" + name;
				props.setProperty("loginTimeout", "15");
				break;
			default:
				throw new UserException("Test connection is not supported for '" + t.product + "'.");
		}
		if ( ! integrated )
		{
			props.setProperty("user",     user);
			props.setProperty("password", passwd);
		}

		final String connUrl = url;
		ExecutorService ex = Executors.newSingleThreadExecutor(r -> { Thread th = new Thread(r, "ServerAdmin-testConnection"); th.setDaemon(true); return th; });
		long t0 = System.currentTimeMillis();
		try
		{
			Future<String[]> fut = ex.submit(() -> {
				try (Connection conn = DriverManager.getConnection(connUrl, props))
				{
					DatabaseMetaData md = conn.getMetaData();
					return new String[] { md.getDatabaseProductName(), md.getDatabaseProductVersion() };
				}
			});
			String[] res = fut.get(25, TimeUnit.SECONDS);

			Map<String, Object> out = new LinkedHashMap<>();
			out.put("status",  "success");
			out.put("ok",      true);
			out.put("product", res[0]);
			out.put("version", res[1]);
			out.put("url",     connUrl);
			out.put("message", "Connected as '" + user + "' (password from " + pwdFrom + ") in " + (System.currentTimeMillis() - t0) + " ms: " + res[0] + " " + res[1]);
			return out;
		}
		catch (TimeoutException tex)
		{
			return testFailed(connUrl, "No answer within 25 seconds (host/port right? firewall?).");
		}
		catch (java.util.concurrent.ExecutionException eex)
		{
			Throwable cause = eex.getCause() != null ? eex.getCause() : eex;
			return testFailed(connUrl, cause.getMessage() != null ? cause.getMessage() : cause.toString());
		}
		finally
		{
			ex.shutdownNow();
		}
	}

	private static Map<String, Object> testFailed(String url, String msg)
	{
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",  "success");
		out.put("ok",      false);
		out.put("url",     url);
		out.put("message", msg);
		return out;
	}

	//-------------------------------------------------------------------------
	// Saved passwords: op = passwords (GET), passwordSet / passwordRemove / passwordTest (POST)
	// The password file (~/.passwd.enc) of the OS user running DbxCentral. A password never goes to the browser.
	//-------------------------------------------------------------------------
	/** One password a server's collector needs: the DBMS login, or the SSH login (Host Monitoring) */
	static class PwdUse
	{
		String  type;        // dbms | ssh
		String  server;      // SERVER_LIST field 1
		String  dbmsType;
		String  user;        // the user looked up in the password file (ssh: the lookup key, '-u user:key')
		String  loginUser;   // the user it logs in with (ssh with '-u user:key': differs from 'user')
		String  host;        // the server/host of the lookup (null = not known)
		int     port = 22;   // ssh
		String  connectName; // dbms: what the collector connects to (-S)
		String  source;      // collector (running: what it looked up) | startCommand (stopped: from a dry run of its start command)
		String  passwdFrom;  // passwordFile | commandLine | configFile | keyFile | notNeeded | gcpIam (DBMS: an OAuth2 token) | cloud (Host Monitoring from a Cloud API, no SSH)
		String  credFile;    // gcpIam / cloud GCP: the GCP credentials file ("" = Application Default Credentials)
		String  credProblem; // gcpIam / cloud GCP: what is wrong with the credentials file (null = looks OK)
		String  cloud;       // cloud: provider + instance, like "GCP my-proj:europe-north1:pg-01"
		Boolean found;       // running collector: did it find the password in the file
		PasswdFileEntry entry; // the entry the lookup will use (null = none)
		String  match;       // how the entry matched: server | shortHost | anyServer (null = none)
	}

	/** Dry run java command lines of stopped collectors: {time, command, javaCmd}, so a list does not run every start script each time */
	private final Map<String, Object[]> _dryRunCache = new java.util.concurrent.ConcurrentHashMap<>();
	private static final long DRYRUN_CACHE_MS = 10 * 60 * 1000;

	/** The java command line of a server's collector: the running one (info file), else a dry run of the start command (cached) */
	private String javaCmdOf(Line l)
	{
		String running = getRunningPid(collectorName(l)) > 0 ? getRunningCmd(collectorName(l)) : null;
		if (running != null)
			return running;
		if (StringUtil.isNullOrBlank(l.command))
			return null;

		File   script = resolveScript(l.command);
		String key    = l.command + "|" + (script != null ? script.lastModified() : 0);
		synchronized (_dryRunCache) // one dry run at a time (two pages open): parallel runs of dbxtune.bat collide
		{
			Object[] c = _dryRunCache.get(l.name);
			if (c != null && key.equals(c[1]) && System.currentTimeMillis() - (Long) c[0] < DRYRUN_CACHE_MS)
				return (String) c[2];
			try
			{
				Object javaCmd = dryRun(l.name, l.command, getStartCommand(l), null, "Saved passwords (lookup of the switches)").get("javaCmd");
				if (javaCmd != null)
					_dryRunCache.put(l.name, new Object[] { System.currentTimeMillis(), key, javaCmd });
				return (String) javaCmd;
			}
			catch (Exception ex)
			{
				_logger.info("ServerAdminServlet: Saved passwords: dry run of '" + l.name + "' failed: " + ex);
				return null;
			}
		}
	}

	/** The collector switches of a java command line (what follows the com.dbxtune main class), parsed as DbxTune does. null if not possible */
	static org.apache.commons.cli.CommandLine parseCollectorArgs(String javaCmd)
	{
		if (StringUtil.isNullOrBlank(javaCmd))
			return null;
		String[] t = StringUtil.translateCommandline(javaCmd, false);
		for (int i = 0; i < t.length; i++)
		{
			if (t[i].startsWith("com.dbxtune."))
			{
				try
				{
					return new org.apache.commons.cli.DefaultParser().parse(DbxTune.buildCommandLineOptions(), Arrays.copyOfRange(t, i + 1, t.length), true);
				}
				catch (Exception ex)
				{
					_logger.debug("parseCollectorArgs: " + ex);
					return null;
				}
			}
		}
		return null;
	}

	/** The info file of a running collector (null when it does not run) */
	private Properties runningInfo(Line l)
	{
		if (getRunningPid(collectorName(l)) <= 0)
			return null;
		return readProps(new File(_infoDir, collectorName(l) + ".dbxtune"));
	}

	private static Properties readProps(File f)
	{
		Properties p = new Properties();
		if (f == null || ! f.isFile())
			return p;
		try (java.io.Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8))
		{
			p.load(r);
		}
		catch (Exception ex)
		{
			// a config file in ISO-8859-1 (old) or with bad bytes: try again as ISO
			try (java.io.Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.ISO_8859_1)) { p.load(r); } catch (Exception ignore) {}
		}
		return p;
	}

	/**
	 * The passwords a server's collector looks up, as DbxTune.init() does it: -U/-S/-A for the DBMS, -u [user:key]/-s for SSH,
	 * else the same keys in its config file (-n). A running collector wrote what it really looked up to its info file: that wins.
	 */
	List<PwdUse> resolvePasswordUses(Line l, List<PasswdFileEntry> entries)
	{
		List<PwdUse> list = new ArrayList<>();
		String   javaCmd = javaCmdOf(l);
		DbmsType t       = typeFromCommand(l.command);
		if (t == null && javaCmd != null) // a start script with a name of its own: the collector's main class (com.dbxtune.PostgresTune)
		{
			Matcher m = Pattern.compile("com\\.dbxtune\\.([A-Za-z0-9]+)").matcher(javaCmd);
			if (m.find())
				for (DbmsType x : TYPES)
					if (x.product.equalsIgnoreCase(m.group(1)))
						t = x;
		}
		org.apache.commons.cli.CommandLine cmd = parseCollectorArgs(javaCmd);
		Properties info = runningInfo(l);
		if (cmd == null && info == null)
			return list;

		Properties conf = new Properties();
		if (cmd != null && cmd.hasOption('n'))
			conf = readProps(new File(expandVars(cmd.getOptionValue('n'))));
		String source = info != null ? "collector" : "startCommand";

		// ---- DBMS
		PwdUse d = new PwdUse();
		d.type        = "dbms";
		d.server      = l.name;
		d.dbmsType    = t != null ? t.key : null;
		d.source      = source;
		d.user        = cmd != null && cmd.hasOption('U') ? cmd.getOptionValue('U') : conf.getProperty("conn.dbmsUsername", "sa");
		d.loginUser   = d.user;
		d.connectName = cmd != null ? cmd.getOptionValue('S') : null;
		d.host        = d.connectName != null ? passwordKey(d.connectName, cmd.getOptionValue('A')) : null;
		if      (cmd != null && cmd.hasOption('P'))                 d.passwdFrom = "commandLine";
		else if (conf.containsKey("conn.dbmsPassword"))              d.passwdFrom = "configFile";
		else if ("integratedSecurity".equalsIgnoreCase(d.user))      d.passwdFrom = "notNeeded";
		else                                                         d.passwdFrom = "passwordFile";

		// GCP Cloud SQL IAM database login: no password, an OAuth2 token at connect time (as DbxTune.init() and GcpCredentialsHelper decide)
		String keyFile = cmd != null && cmd.hasOption('k') ? cmd.getOptionValue('k') : conf.getProperty("conn.sshKeyFile");
		String pOpt    = cmd != null ? cmd.getOptionValue('P') : null;
		boolean pIsIam = pOpt != null && ("gcp-iam".equalsIgnoreCase(pOpt.trim()) || pOpt.trim().regionMatches(true, 0, "gcp-iam:", 0, 8));
		boolean iam    = "passwordFile".equals(d.passwdFrom) && (GcpCredentialsHelper.isGcpIamUsername(d.user) || "true".equalsIgnoreCase(conf.getProperty(GcpCredentialsHelper.PROPKEY_dbmsIamAuth, "").trim()));
		if (iam || pIsIam)
		{
			d.passwdFrom = "gcpIam";
			d.loginUser  = GcpCredentialsHelper.normalizeGcpIamPostgresUsername(d.user);
			if (pIsIam && pOpt.trim().length() > 8)
				d.credFile = pOpt.trim().substring(8).trim();
			else
				d.credFile = firstValue(conf.getProperty(GcpCredentialsHelper.PROPKEY_dbmsCredentialsFile), conf.getProperty(CloudConfig.PROPKEY_credentialsFile), gcpKeyFileOrNull(keyFile));
			d.credFile    = d.credFile == null ? "" : expandVars(d.credFile);
			d.credProblem = gcpCredentialsProblem(d.credFile);
		}
		if (info != null && info.containsKey("dbxtune.passwdFile.dbms.user") && ! "gcpIam".equals(d.passwdFrom))
		{
			d.user  = info.getProperty("dbxtune.passwdFile.dbms.user"); // propdoc:ignore: collector info file
			d.host  = StringUtil.hasValue(info.getProperty("dbxtune.passwdFile.dbms.server")) ? info.getProperty("dbxtune.passwdFile.dbms.server") : null; // propdoc:ignore: collector info file
			d.found = "true".equals(info.getProperty("dbxtune.passwdFile.dbms.found")); // propdoc:ignore: collector info file
			d.passwdFrom = "passwordFile";
		}
		String[] dm = new String[1];
		if ("passwordFile".equals(d.passwdFrom))
			d.entry = findPasswdEntry(entries, d.user, d.host, dm);
		d.match = dm[0];
		list.add(d);

		// ---- SSH (only when the collector does Host Monitoring over SSH)
		boolean local   = (cmd != null && cmd.hasOption("localHostMon")) || "true".equalsIgnoreCase(conf.getProperty(CounterCollectorThreadNoGui.PROPKEY_conn_hostmonLocal));
		String  sshUser = cmd != null && cmd.hasOption('u') ? cmd.getOptionValue('u') : conf.getProperty("conn.sshUsername");
		if (local || StringUtil.isNullOrBlank(sshUser))
			return list;

		PwdUse s = new PwdUse();
		s.type      = "ssh";
		s.server    = l.name;
		s.dbmsType  = d.dbmsType;
		s.source    = source;
		s.loginUser = sshUser.contains(":") ? sshUser.substring(0, sshUser.indexOf(':'))  : sshUser;
		s.user      = sshUser.contains(":") ? sshUser.substring(sshUser.indexOf(':') + 1) : sshUser;
		String sshHost = cmd != null && cmd.hasOption('s') ? cmd.getOptionValue('s') : conf.getProperty("conn.sshHostname");
		if (StringUtil.isNullOrBlank(sshHost) && d.connectName != null && d.connectName.contains(":"))
			sshHost = d.connectName.substring(0, d.connectName.indexOf(':')); // the DBMS host (as DbxTune does with conn.dbmsHostPort)
		if (StringUtil.hasValue(sshHost) && sshHost.contains(":"))
		{
			String portStr = sshHost.substring(sshHost.indexOf(':') + 1);
			if (StringUtil.isInteger(portStr))
				s.port = Integer.parseInt(portStr);
			sshHost = sshHost.substring(0, sshHost.indexOf(':'));
		}
		s.host = StringUtil.hasValue(sshHost) ? sshHost : null;

		// Host Monitoring from a Cloud API (-u gcp, -s gcp://..., project:region:instance, or conn.hostmon.cloud.*): no SSH, no password
		String rawSshHost = cmd != null && cmd.hasOption('s') ? cmd.getOptionValue('s') : conf.getProperty("conn.sshHostname");
		CloudConfig cc = CloudConfig.fromShorthand(rawSshHost, s.loginUser, keyFile);
		boolean cloudProps = StringUtil.hasValue(conf.getProperty(CloudConfig.PROPKEY_instance)) || StringUtil.hasValue(conf.getProperty(CloudConfig.PROPKEY_project));
		if (cc != null || cloudProps)
		{
			CloudProvider prov = cc != null && cc.getProvider() != null ? cc.getProvider() : CloudProvider.fromString(conf.getProperty(CloudConfig.PROPKEY_provider));
			String inst = firstValue(conf.getProperty(CloudConfig.PROPKEY_instance), cc != null ? cc.getInstanceId() : null);
			String proj = firstValue(conf.getProperty(CloudConfig.PROPKEY_project),  cc != null ? cc.getProjectId()  : null);
			String reg  = firstValue(conf.getProperty(CloudConfig.PROPKEY_region),   cc != null ? cc.getRegion()     : null);
			s.type       = "cloud";
			s.passwdFrom = "cloud";
			s.user       = null;
			s.loginUser  = null;
			s.cloud      = prov.name() + (inst != null ? " " + (proj != null ? proj + ":" : "") + (reg != null ? reg + ":" : "") + inst : "");
			if (prov == CloudProvider.GCP)
			{
				String cf     = firstValue(conf.getProperty(CloudConfig.PROPKEY_credentialsFile), cc != null ? cc.getCredentialsFile() : null);
				s.credFile    = cf == null ? "" : expandVars(cf);
				s.credProblem = gcpCredentialsProblem(s.credFile);
			}
			list.add(s);
			return list;
		}
		if      (cmd != null && cmd.hasOption('p'))                                        s.passwdFrom = "commandLine";
		else if (conf.containsKey("conn.sshPassword"))                                      s.passwdFrom = "configFile";
		else if ((cmd != null && cmd.hasOption('k')) || conf.containsKey("conn.sshKeyFile")) s.passwdFrom = "keyFile";
		else                                                                                s.passwdFrom = "passwordFile";
		if (info != null && info.containsKey("dbxtune.passwdFile.ssh.user"))
		{
			s.user  = info.getProperty("dbxtune.passwdFile.ssh.user"); // propdoc:ignore: collector info file
			s.host  = StringUtil.hasValue(info.getProperty("dbxtune.passwdFile.ssh.server")) ? info.getProperty("dbxtune.passwdFile.ssh.server") : s.host; // propdoc:ignore: collector info file
			s.found = "true".equals(info.getProperty("dbxtune.passwdFile.ssh.found")); // propdoc:ignore: collector info file
			if (StringUtil.hasValue(info.getProperty("dbxtune.ssh.user"))) // propdoc:ignore: collector info file
				s.loginUser = info.getProperty("dbxtune.ssh.user"); // propdoc:ignore: collector info file
			if ( ! "keyFile".equals(s.passwdFrom) )
				s.passwdFrom = "passwordFile";
		}
		String[] sm = new String[1];
		s.entry = findPasswdEntry(entries, s.user, s.host, sm);
		s.match = sm[0];
		list.add(s);
		return list;
	}

	private static String firstValue(String... values)
	{
		for (String v : values)
			if (StringUtil.hasValue(v))
				return v.trim();
		return null;
	}

	/** The Host Monitor key file, only when it is a GCP credentials file (not an SSH private key), as GcpCredentialsHelper.resolveCredentialsFile() */
	private String gcpKeyFileOrNull(String keyFile)
	{
		return StringUtil.hasValue(keyFile) && GcpCredentialsHelper.isGcpCredentialsFile(expandVars(keyFile)) ? keyFile : null;
	}

	/** What is wrong with a GCP credentials file, as seen from DbxCentral (null = looks OK; "" = Application Default Credentials, not checked) */
	private static String gcpCredentialsProblem(String credFile)
	{
		if (StringUtil.isNullOrBlank(credFile))
			return null;
		File f = new File(credFile);
		if ( ! f.exists() )
			return "The credentials file does not exist: " + credFile;
		if ( ! f.canRead() )
			return "The credentials file can't be read (by DbxCentral's OS user): " + credFile;
		if ( ! GcpCredentialsHelper.isGcpCredentialsFile(credFile) )
			return "Not a GCP credentials JSON file (a Service Account key has \"type\": \"service_account\"): " + credFile;
		return null;
	}

	/**
	 * The entry OpenSslAesUtil.readPasswdFromFile() uses: user + server (also on the short host name), else the user's entry for any server
	 * @param matchOut  [0] = how it matched: server | shortHost | anyServer (null = no entry)
	 */
	static PasswdFileEntry findPasswdEntry(List<PasswdFileEntry> entries, String user, String server, String[] matchOut)
	{
		matchOut[0] = null;
		if (StringUtil.isNullOrBlank(user))
			return null;
		PasswdFileEntry generic = null;
		for (PasswdFileEntry e : entries)
		{
			if ( ! user.equals(e.user) )
				continue;
			if (e.server == null)
				generic = e;
			else if (server != null && server.equals(e.server))
			{
				matchOut[0] = "server";
				return e;
			}
			else if (server != null && StringUtil.extractHostnameFromFqdn(server).equals(StringUtil.extractHostnameFromFqdn(e.server)))
			{
				matchOut[0] = "shortHost";
				return e;
			}
		}
		if (generic != null)
			matchOut[0] = "anyServer";
		return generic;
	}

	/** "Which entry is used?": body {user, server} -> the entry readPasswdFromFile() would use, and how it matched */
	Map<String, Object> opPasswordLookup(JsonNode body)
	throws Exception
	{
		String user   = body.path("user").asText("").trim();
		String server = StringUtil.isNullOrBlank(body.path("server").asText("")) ? null : body.path("server").asText().trim();
		if (StringUtil.isNullOrBlank(user))
			throw new UserException("Enter the user.");

		// Logins that use no password (as DbxTune.init() decides from the user name)
		String noPwd = null;
		if ("integratedSecurity".equalsIgnoreCase(user))
			noPwd = "No password is used: 'integratedSecurity' = a Windows (AD) login as the collector's OS user.";
		else if (GcpCredentialsHelper.isGcpIamUsername(user))
			noPwd = "No password is used: '" + user + "' is a GCP IAM user, the collector logs in with an OAuth2 token (see the server's GCP IAM badge for the credentials file).";
		if (noPwd != null)
		{
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("status",   "success");
			out.put("entryRow", null);
			out.put("match",    null);
			out.put("fallback", false);
			out.put("noPassword", true);
			out.put("message",  noPwd);
			return out;
		}

		String[] m = new String[1];
		PasswdFileEntry e = findPasswdEntry(OpenSslAesUtil.listPasswdFileEntries(null), user, server, m);
		String key = "user '" + user + "'" + (server != null ? ", server '" + server + "'" : "");
		String msg;
		if (e == null)
			msg = "No entry: a collector with " + key + " gets no password from the file (it stops at start).";
		else if ("server".equals(m[0]))
			msg = "Row " + e.row + ": '" + e.user + ": " + e.server + "', the entry for this server.";
		else if ("shortHost".equals(m[0]))
			msg = "Row " + e.row + ": '" + e.user + ": " + e.server + "', matched on the short host name (the domain is not compared).";
		else if (server != null)
			msg = "Row " + e.row + ": '" + e.user + "' (any server) - a FALLBACK: there is no '" + user + ": " + server + "' entry.";
		else
			msg = "Row " + e.row + ": '" + e.user + "' (any server).";

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",   "success");
		out.put("entryRow", e != null ? e.row : null);
		out.put("match",    m[0]);
		out.put("fallback", e != null && "anyServer".equals(m[0]) && server != null);
		out.put("message",  msg);
		return out;
	}

	private static Map<String, Object> useToJson(PwdUse u)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("type",       u.type);
		m.put("server",     u.server);
		m.put("dbmsType",   u.dbmsType);
		m.put("user",       u.user);
		m.put("loginUser",  u.loginUser);
		m.put("host",       u.host);
		m.put("source",     u.source);
		m.put("passwdFrom", u.passwdFrom);
		m.put("found",      u.found);
		m.put("entryRow",   u.entry != null ? u.entry.row : null);
		m.put("entryServer",u.entry != null ? u.entry.server : null);
		m.put("match",      u.match);
		m.put("credFile",   u.credFile);
		m.put("credProblem",u.credProblem);
		m.put("cloud",      u.cloud);
		// missing: the collector reads the password file, and there is no entry for it
		m.put("missing",    "passwordFile".equals(u.passwdFrom) && u.entry == null);
		return m;
	}

	Map<String, Object> opPasswords(boolean secureRequest)
	throws Exception
	{
		String filename = OpenSslAesUtil.getPasswordFilename();
		List<PasswdFileEntry> entries = OpenSslAesUtil.listPasswdFileEntries(filename);

		// The servers, one at a time: a stopped collector is a dry run of its start script, and parallel runs
		// of the Windows launcher (dbxtune.bat) collide (seen: no java command line printed, 20 s instead of 4 s each)
		List<PwdUse> uses = new ArrayList<>();
		for (Line l : readServerList().getServers())
		{
			try { uses.addAll(resolvePasswordUses(l, entries)); }
			catch (Exception ex) { _logger.info("ServerAdminServlet: Saved passwords: server '" + l.name + "': " + ex); }
		}

		List<Map<String, Object>> entryList = new ArrayList<>();
		for (PasswdFileEntry e : entries)
		{
			List<Map<String, Object>> usedBy = new ArrayList<>();
			for (PwdUse u : uses)
				if (u.entry == e && "passwordFile".equals(u.passwdFrom))
					usedBy.add(useToJson(u));

			Map<String, Object> m = new LinkedHashMap<>();
			m.put("row",     e.row);
			m.put("user",    e.user);
			m.put("server",  e.server);
			m.put("version", e.version);
			m.put("ssh",     e.user.endsWith("-os")); // a key ending with -os is always an SSH password
			m.put("usedBy",  usedBy);
			entryList.add(m);
		}
		List<Map<String, Object>> useList = new ArrayList<>();
		for (PwdUse u : uses)
			useList.add(useToJson(u));

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",     "success");
		out.put("file",       filename);
		out.put("fileExists", new File(filename).exists());
		out.put("osUser",     System.getProperty("user.name"));
		out.put("insecure",   ! secureRequest);
		out.put("backupDir",  new File(_confDir, "backup").getPath());
		out.put("entries",    entryList);
		out.put("uses",       useList);
		return out;
	}

	/** user / server of an entry: no blanks or ':' (the file's separator) */
	private static void checkEntryKey(String user, String server)
	throws UserException
	{
		if (StringUtil.isNullOrBlank(user))
			throw new UserException("Enter the user.");
		if ( ! user.matches("^[^\\s:;\"]+$") || (server != null && ! server.matches("^[^\\s:;\"]+$")))
			throw new UserException("The user and the server/host can't have blanks, ':', ';' or '\"'.");
		if (user.startsWith("#"))
			throw new UserException("The user can't start with '#': the line would be a comment in the password file.");
	}

	/** Copy the password file to conf/backup (owner read/write only on Unix): the backup file, or null when there is no file yet */
	private File backupPasswordFile(File f)
	throws IOException
	{
		if ( ! f.exists() )
			return null;
		File dir = new File(_confDir, "backup");
		dir.mkdirs();
		File bak = new File(dir, "passwd.enc." + new java.text.SimpleDateFormat("yyyy-MM-dd_HHmmss_SSS").format(new java.util.Date()) + ".bak");
		Files.copy(f.toPath(), bak.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		if ( ! _isWindows )
			Files.setPosixFilePermissions(bak.toPath(), PosixFilePermissions.fromString("rw-------"));
		return bak;
	}

	/** The use (DBMS or SSH) of a SERVER_LIST row */
	private PwdUse findUse(String serverName, String type)
	throws IOException, UserException
	{
		Line l = findServerOrFail(serverName);
		for (PwdUse u : resolvePasswordUses(l, OpenSslAesUtil.listPasswdFileEntries(null)))
			if (u.type.equals(type))
				return u;
		throw new UserException("Server '" + serverName + "' has no " + ("ssh".equals(type) ? "SSH (Host Monitoring)" : "DBMS") + " login that could be found from its start command.");
	}

	private static String credText(String credFile)
	{
		return StringUtil.isNullOrBlank(credFile) ? "Application Default Credentials (DbxCentral's OS user)" : "'" + credFile + "'";
	}

	/** Get a fresh GCP access token (never returned): null = OK, else the error */
	private static String gcpTokenCheck(String credFile)
	{
		try
		{
			GcpCredentialsHelper.loadCredentials(credFile).refreshAccessToken();
			return null;
		}
		catch (Exception ex)
		{
			return "Could not get a GCP access token with " + credText(credFile) + ": " + ex.getMessage();
		}
	}

	/** Log in with a password: the DBMS of a server, or its SSH host */
	private Map<String, Object> testLogin(PwdUse u, String passwd, String pwdFrom)
	throws Exception
	{
		if ("cloud".equals(u.type))
		{
			if (StringUtil.isNullOrBlank(u.credFile) && u.credProblem == null && ! u.cloud.startsWith("GCP"))
				throw new UserException("Can't test: Host Monitoring of '" + u.server + "' uses " + u.cloud + " (only GCP can be tested here).");
			long t0 = System.currentTimeMillis();
			String err = gcpTokenCheck(u.credFile);
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("status",  "success");
			out.put("ok",      err == null);
			out.put("url",     u.cloud);
			out.put("message", err != null ? err : "Got a GCP access token with " + credText(u.credFile) + " in " + (System.currentTimeMillis() - t0) + " ms (the Cloud Monitoring permissions are not checked).");
			return out;
		}

		if ("dbms".equals(u.type) && "gcpIam".equals(u.passwdFrom))
		{
			DbmsType t = getType(u.dbmsType);
			if (t == null || ! "postgres".equals(t.key) || StringUtil.isNullOrBlank(u.connectName))
				throw new UserException("Can't test: GCP IAM login is only for Postgres, with a known server (-S).");
			String token;
			try
			{
				token = GcpCredentialsHelper.loadCredentials(u.credFile).refreshAccessToken().getTokenValue();
			}
			catch (Exception ex)
			{
				return testFailed(u.connectName, "Could not get a GCP access token with " + credText(u.credFile) + ": " + ex.getMessage());
			}
			return testDbmsLogin(t, u.connectName, u.loginUser, token, false, "a GCP IAM token from " + credText(u.credFile));
		}

		if ("dbms".equals(u.type))
		{
			DbmsType t = getType(u.dbmsType);
			if (t == null || StringUtil.isNullOrBlank(u.connectName))
				throw new UserException("Can't test: the DBMS type or server (-S) of '" + u.server + "' is not known.");
			return testDbmsLogin(t, u.connectName, u.loginUser, passwd, "integratedSecurity".equalsIgnoreCase(u.loginUser), pwdFrom);
		}

		if (StringUtil.isNullOrBlank(u.host))
			throw new UserException("Can't test: the SSH host of '" + u.server + "' is not known (start the collector, or set -s / conn.sshHostname).");
		final String target = u.loginUser + "@" + u.host + ":" + u.port;
		ExecutorService ex = Executors.newSingleThreadExecutor(r -> { Thread th = new Thread(r, "ServerAdmin-testSsh"); th.setDaemon(true); return th; });
		long t0 = System.currentTimeMillis();
		try
		{
			Future<Boolean> fut = ex.submit(() -> {
				com.dbxtune.ssh.SshConnection conn = new com.dbxtune.ssh.SshConnection(u.host, u.port, u.loginUser, passwd, null);
				try { return conn.connect(); }
				finally { conn.close(); }
			});
			boolean ok = fut.get(25, TimeUnit.SECONDS);
			if ( ! ok )
				return testFailed("ssh://" + target, "SSH login failed.");
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("status",  "success");
			out.put("ok",      true);
			out.put("url",     "ssh://" + target);
			out.put("message", "SSH login as '" + u.loginUser + "' on " + u.host + ":" + u.port + " (password from " + pwdFrom + ") in " + (System.currentTimeMillis() - t0) + " ms.");
			return out;
		}
		catch (TimeoutException tex)
		{
			return testFailed("ssh://" + target, "No answer within 25 seconds (host/port right? firewall?).");
		}
		catch (java.util.concurrent.ExecutionException eex)
		{
			Throwable cause = eex.getCause() != null ? eex.getCause() : eex;
			return testFailed("ssh://" + target, cause.getMessage() != null ? cause.getMessage() : cause.toString());
		}
		finally
		{
			ex.shutdownNow();
		}
	}

	/** Log in with the SAVED password of a server's DBMS or SSH login: body {server, type} */
	Map<String, Object> opPasswordTest(JsonNode body)
	throws Exception
	{
		PwdUse u = findUse(body.path("server").asText(""), body.path("type").asText("dbms"));
		if ( "gcpIam".equals(u.passwdFrom) || "cloud".equals(u.passwdFrom) )
		{
			if (u.credProblem != null)
				return testFailed(u.cloud != null ? u.cloud : u.connectName, u.credProblem);
			return testLogin(u, null, null); // a GCP token, no password
		}
		if ( ! "passwordFile".equals(u.passwdFrom) )
			throw new UserException("'" + u.server + "' does not read this password from the password file (" + u.passwdFrom + ").");
		String passwd = OpenSslAesUtil.readPasswdFromFile(u.user, u.host);
		if (passwd == null)
			throw new UserException("There is no password in the password file for user '" + u.user + "'" + (u.host != null ? ", server '" + u.host + "'" : "") + ".");
		Map<String, Object> out = testLogin(u, passwd, "the password file (user '" + u.user + "'" + (u.host != null ? ", server '" + u.host + "'" : "") + ")");
		out.put("server", u.server);
		out.put("type",   u.type);
		return out;
	}

	/**
	 * Add or change an entry: body {user, server ("" = any server), password, testServer, testType}.
	 * With testServer: log in with the new password first, nothing is saved when that fails.
	 */
	Map<String, Object> opPasswordSet(JsonNode body, String actor)
	throws Exception
	{
		String user   = body.path("user").asText("").trim();
		String server = StringUtil.isNullOrBlank(body.path("server").asText("")) ? null : body.path("server").asText().trim();
		String passwd = body.path("password").asText("");
		checkEntryKey(user, server);
		if (passwd.isEmpty())
			throw new UserException("Enter the password.");

		String testServer = body.path("testServer").asText("");
		if (StringUtil.hasValue(testServer))
		{
			PwdUse u = findUse(testServer, body.path("testType").asText("dbms"));
			Map<String, Object> test = testLogin(u, passwd, "the dialog");
			if ( ! Boolean.TRUE.equals(test.get("ok")) )
			{
				test.put("message", "Not saved: the login failed. " + test.get("message"));
				return test;
			}
		}

		File f = new File(OpenSslAesUtil.getPasswordFilename());
		OpenSslAesUtil.createPasswordFilenameIfNotExists(f.getPath());
		File bak = backupPasswordFile(f);
		OpenSslAesUtil.writePasswdToFile(passwd, user, server, f.getPath());

		// writePasswdToFile() only logs a failed write: read it back
		if ( ! passwd.equals(OpenSslAesUtil.readPasswdFromFile(user, server, f.getPath())) )
			throw new UserException("The password file '" + f + "' could not be written (is it writable for OS user '" + System.getProperty("user.name") + "'?).");
		_logger.info("ServerAdminServlet: Saved passwords: SET the password for user '" + user + "', server '" + StringUtil.nullToValue(server, "(any)") + "' in '" + f + "'" + (bak != null ? " (backup '" + bak.getName() + "')" : "") + " by " + actor + ".");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",  "success");
		out.put("ok",      true);
		out.put("message", "Saved the password for user '" + user + "', " + (server != null ? "server '" + server + "'" : "any server") + "."
				+ (bak != null ? " Backup: " + bak.getName() + "." : "") + " A running collector uses it at its next start.");
		return out;
	}

	/** Remove an entry: body {user, server (null/"" = the entry for any server)} */
	Map<String, Object> opPasswordRemove(JsonNode body, String actor)
	throws Exception
	{
		String user   = body.path("user").asText("").trim();
		String server = StringUtil.isNullOrBlank(body.path("server").asText("")) ? null : body.path("server").asText().trim();
		checkEntryKey(user, server);

		File f = new File(OpenSslAesUtil.getPasswordFilename());
		boolean exists = false;
		for (PasswdFileEntry e : OpenSslAesUtil.listPasswdFileEntries(f.getPath()))
			if (user.equals(e.user) && java.util.Objects.equals(server, e.server))
				exists = true;
		if ( ! exists )
			throw new UserException("There is no entry for user '" + user + "', " + (server != null ? "server '" + server + "'" : "any server") + ".");

		File bak = backupPasswordFile(f);
		OpenSslAesUtil.removePasswdFromFile(user, server, f.getPath());
		for (PasswdFileEntry e : OpenSslAesUtil.listPasswdFileEntries(f.getPath()))
			if (user.equals(e.user) && java.util.Objects.equals(server, e.server))
				throw new UserException("The password file '" + f + "' could not be written (is it writable for OS user '" + System.getProperty("user.name") + "'?).");
		_logger.info("ServerAdminServlet: Saved passwords: REMOVED the entry for user '" + user + "', server '" + StringUtil.nullToValue(server, "(any)") + "' from '" + f + "' (backup '" + bak.getName() + "') by " + actor + ".");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",  "success");
		out.put("message", "Removed the entry for user '" + user + "', " + (server != null ? "server '" + server + "'" : "any server") + ". Backup: " + bak.getName() + ".");
		return out;
	}

	//-------------------------------------------------------------------------
	// op = start / stop / restart / status
	//-------------------------------------------------------------------------
	private Line findServerOrFail(String name)
	throws IOException, UserException
	{
		if (StringUtil.isNullOrBlank(name))
			throw new UserException("No server name.");
		Line l = readServerList().findServer(name);
		if (l == null)
			throw new UserException("Server '" + name + "' is not in SERVER_LIST.");
		return l;
	}

	Map<String, Object> opStatus(String name)
	throws IOException, UserException
	{
		Line l = findServerOrFail(name);
		Map<String, Object> out = serverToJson(l);
		out.put("status",      "success");
		out.put("consoleTail", tail(new File(_logDir, l.getNameOrAlias() + ".console"), 40));
		return out;
	}

	/** The start command of a SERVER_LIST row as it is run: {@code <SRVNAME>} and the variables replaced */
	String getStartCommand(Line l)
	{
		return expandVars(StringUtil.nullToValue(l.command, "").replace("<SRVNAME>", l.name));
	}

	/**
	 * How Start (and the dry run) runs a start command: {@code cmd.exe /c} on Windows, {@code bash -c "exec ..."} elsewhere.
	 * Output is not redirected here (stderr goes to stdout), stdin is empty.
	 * @param detach  Unix: in its own session (setsid), so it survives a DbxCentral restart
	 */
	ProcessBuilder newStartProcessBuilder(String cmd, boolean detach)
	{
		ProcessBuilder pb;
		if (_isWindows)
		{
			// One argument per token: a single "whole command" argument gets an extra '"' at the end through cmd.exe's quote rules
			List<String> args = new ArrayList<>(Arrays.asList("cmd.exe", "/c"));
			args.addAll(Arrays.asList(StringUtil.translateCommandline(cmd, false)));
			pb = new ProcessBuilder(args);
		}
		else
		{
			// As dbxc_start_ALL.sh: the command is shell text ("eval"), a '\' in the name (HOST\INSTANCE) must survive the shell
			String shCmd = "exec " + cmd.replace("\\", "\\\\");
			boolean hasSetsid = detach && (new File("/usr/bin/setsid").exists() || new File("/bin/setsid").exists());
			pb = hasSetsid ? new ProcessBuilder("setsid", "bash", "-c", shCmd) : new ProcessBuilder("bash", "-c", shCmd);
		}
		pb.environment().putIfAbsent("DBXTUNE_CENTRAL_BASE", _baseDir.getPath());
		pb.environment().putIfAbsent("DBXTUNE_HOME", getDbxHome());
		pb.directory(getBinDir().isDirectory() ? getBinDir() : _baseDir);
		pb.redirectErrorStream(true);
		pb.redirectInput(Redirect.from(new File(_isWindows ? "NUL" : "/dev/null")));
		return pb;
	}

	/** The line bin/dbxtune.sh|bat prints instead of starting java when DBXTUNE_DRYRUN=1 */
	static final String DRYRUN_MARKER = "DBXTUNE_DRYRUN_CMD: ";

	/**
	 * Run the start command with {@code DBXTUNE_DRYRUN=1}: the launcher prints the java command line it would run, and exits.
	 * What the start script does before it calls the launcher (sourcing DBXTUNE.env, setting variables) is still done.
	 * Always run by DbxCentral itself (also on Windows with DbxStarter: nothing is started).
	 */
	Map<String, Object> opDryRun(String name, String actor)
	throws Exception
	{
		Line l = findServerOrFail(name);
		if (StringUtil.isNullOrBlank(l.command))
			throw new UserException("Server '" + l.name + "' has no start command.");
		return dryRun(l.name, l.command, getStartCommand(l), l, actor);
	}

	/**
	 * The dry run of the row as it is in the Edit/Add dialog (not saved): the same spec as buildRow/save.
	 * A "new start script from a template" does not exist yet: a temporary copy (as the save would make it) is run, and deleted.
	 */
	Map<String, Object> opDryRunEdited(JsonNode body, String actor)
	throws Exception
	{
		ServerSpec s = specFromJson(body);
		checkSpec(s);
		String cmd = buildCommand(s);
		String runCmd = expandVars(cmd.replace("<SRVNAME>", s.name));

		File tmpScript = null;
		if ("template".equals(s.scriptChoice))
		{
			DbmsType t = getType(s.dbmsType);
			File tpl = (t != null && _scriptTemplateDir != null) ? new File(_scriptTemplateDir, t.templateBase() + getScriptExt()) : null;
			if (tpl == null || ! tpl.isFile())
				throw new UserException("The template for the new start script was not found in '" + _scriptTemplateDir + "'.");
			// In bin/ (as the real copy), so the script finds what it reads relative to itself
			tmpScript = new File(getBinDir(), "dbxc_dryrun_" + System.currentTimeMillis() + "_" + s.newScriptName);
			writeTemplateCopy(s, tpl, tmpScript);
			runCmd = runCmd.replace("/" + s.newScriptName + " ", "/" + tmpScript.getName() + " ");
		}
		try
		{
			// The running collector is the one of the saved row
			Line saved = s.originalName != null ? readServerList().findServer(s.originalName) : null;
			Map<String, Object> out = dryRun(s.name, cmd, runCmd, saved, actor);
			if (tmpScript != null)
			{
				for (String key : new String[] { "javaCmd", "output" })
					if (out.get(key) instanceof String)
						out.put(key, ((String) out.get(key)).replace(tmpScript.getName(), s.newScriptName));
				out.put("commandExpanded", StringUtil.maskCommandLinePasswords(runCmd.replace(tmpScript.getName(), s.newScriptName)));
			}
			return out;
		}
		finally
		{
			if (tmpScript != null)
				tmpScript.delete();
		}
	}

	/**
	 * @param rawCmd   the start command as in SERVER_LIST (shown)
	 * @param cmd      the command that is run (variables expanded)
	 * @param running  the saved row, to show the command line of its running collector (null: none)
	 */
	private Map<String, Object> dryRun(String srvName, String rawCmd, String cmd, Line running, String actor)
	throws Exception
	{
		File outFile = File.createTempFile("dbxc_dryrun_", ".txt");
		try
		{
			ProcessBuilder pb = newStartProcessBuilder(cmd, false);
			pb.environment().put("DBXTUNE_DRYRUN", "1");
			pb.environment().remove("DBXTUNE_PAUSE_ON_EXIT");
			pb.redirectOutput(Redirect.to(outFile));

			long startTime = System.currentTimeMillis();
			Process p = pb.start();
			_logger.info("ServerAdminServlet: DRY RUN '" + srvName + "' (pid " + p.pid() + ") by " + actor + ". Command: " + StringUtil.maskCommandLinePasswords(cmd));

			int timeoutSec = 30;
			boolean ended = p.waitFor(timeoutSec, TimeUnit.SECONDS);
			if ( ! ended )
			{
				p.descendants().forEach(ProcessHandle::destroyForcibly);
				p.destroyForcibly();
				p.waitFor(5, TimeUnit.SECONDS);
			}

			String javaCmd = null;
			List<String> other = new ArrayList<>();
			// new String() (not readAllLines): a byte that is not valid in the charset is replaced, not an exception
			String outText = new String(Files.readAllBytes(outFile.toPath()), _isWindows ? Charset.defaultCharset() : StandardCharsets.UTF_8);
			for (String line : outText.split("\\r?\\n"))
			{
				if (javaCmd == null && line.startsWith(DRYRUN_MARKER))
					javaCmd = line.substring(DRYRUN_MARKER.length()).trim();
				else
					other.add(line);
			}

			Map<String, Object> out = new LinkedHashMap<>();
			out.put("status",    "success");
			out.put("name",      srvName);
			out.put("command",   StringUtil.maskCommandLinePasswords(rawCmd));
			out.put("commandExpanded", StringUtil.maskCommandLinePasswords(cmd));
			out.put("javaCmd",   StringUtil.maskCommandLinePasswords(javaCmd));
			out.put("output",    StringUtil.maskCommandLinePasswords(String.join("\n", other)));
			out.put("exitCode",  ended ? p.exitValue() : null);
			out.put("timedOut",  ! ended);
			out.put("elapsedMs", System.currentTimeMillis() - startTime);
			if ( ! ended )
				out.put("message", "The start command did not end within " + timeoutSec + " seconds (it was stopped). It may not be a DbxTune start script, or it waits for something.");
			else if (javaCmd == null)
				out.put("message", "The start command did not reach the DbxTune launcher (bin/dbxtune" + getScriptExt() + "), or the launcher is older than this DbxCentral. See the output.");

			if (running != null && getRunningPid(collectorName(running)) > 0)
				out.put("runningCmd", getRunningCmd(collectorName(running)));
			return out;
		}
		finally
		{
			outFile.delete();
		}
	}

	/** The command line a running collector was started with (from its info file, written by DbxTune), null if not known */
	String getRunningCmd(String nameOrAlias)
	{
		File f = new File(_infoDir, nameOrAlias + ".dbxtune");
		if ( ! f.exists() )
			return null;
		try
		{
			Configuration conf = new Configuration(f.getAbsolutePath());
			conf.load();
			String val = conf.getProperty("dbxtune.cmdline", null); // propdoc:ignore: collector info file
			return StringUtil.hasValue(val) ? val : null;
		}
		catch (Exception ex)
		{
			_logger.debug("Problems reading info file '" + f + "'.", ex);
			return null;
		}
	}

	Map<String, Object> opStart(String name, String actor)
	throws Exception
	{
		Line l = findServerOrFail(name);
		String key = l.getNameOrAlias();

		if ( ! l.enabled )
			throw new UserException("Server '" + l.name + "' is disabled in SERVER_LIST (field 2 = 0): enable it first.");
		long pid = getRunningPid(collectorName(l));
		if (pid > 0)
			throw new UserException("The collector for '" + l.name + "' is already running (pid " + pid + ").");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status", "success");

		// Windows + DbxStarter service: let it start (and own) the process
		if (_isWindows && isStarterReachable())
		{
			notifyStarterReload();
			String res = starterPost("/api/servers/" + URLEncoder.encode(l.name, StandardCharsets.UTF_8).replace("+", "%20") + "/start");
			out.put("startedBy", "DbxStarter");
			out.put("message",   "Asked the DbxStarter service (" + getStarterUrl() + ") to start '" + l.name + "': " + res);
			_logger.info("ServerAdminServlet: START '" + l.name + "' through DbxStarter by " + actor + ": " + res);
			return out;
		}

		String cmd = getStartCommand(l);
		File console = new File(_logDir, key + ".console");
		_logDir.mkdirs();

		ProcessBuilder pb = newStartProcessBuilder(cmd, true);
		pb.redirectOutput(Redirect.to(console));

		Process p = pb.start();
		_logger.info("ServerAdminServlet: START '" + l.name + "' (pid " + p.pid() + ", output to '" + console + "') by " + actor + ". Command: " + cmd);

		// Like dbxc_start_ALL.sh: a few seconds, then check that it is still alive
		if (p.waitFor(4, TimeUnit.SECONDS))
		{
			out.put("status",      "FAILED");
			out.put("message",     "The start command ended at once (exit code " + p.exitValue() + "). See the output below (" + console.getName() + ").");
			out.put("consoleTail", tail(console, 40));
			out.put("command",     cmd);
			return out;
		}
		out.put("startedBy", "DbxCentral");
		out.put("pid",       p.pid());
		out.put("message",   "Started '" + l.name + "' (pid " + p.pid() + "), output to " + console.getName() + ". Waiting for the collector to come up...");
		return out;
	}

	Map<String, Object> opStop(String name, String actor)
	throws Exception
	{
		Line l = findServerOrFail(name);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status", "success");

		if (_isWindows && isStarterReachable())
		{
			String res = starterPost("/api/servers/" + URLEncoder.encode(l.name, StandardCharsets.UTF_8).replace("+", "%20") + "/stop");
			out.put("message", "Asked the DbxStarter service to stop '" + l.name + "': " + res);
			_logger.info("ServerAdminServlet: STOP '" + l.name + "' through DbxStarter by " + actor + ": " + res);
			return out;
		}

		if (getRunningPid(collectorName(l)) <= 0)
			throw new UserException("The collector for '" + l.name + "' is not running.");
		int pid = AdminServlet.stopCollector(collectorName(l));
		_logger.info("ServerAdminServlet: STOP '" + l.name + "' (kill " + pid + ") by " + actor + ".");
		out.put("message", "Asked the collector for '" + l.name + "' to stop (pid " + pid + ").");
		return out;
	}

	Map<String, Object> opRestart(String name, String actor)
	throws Exception
	{
		Line l = findServerOrFail(name);
		List<String> msgs = new ArrayList<>();
		if (getRunningPid(collectorName(l)) > 0)
		{
			msgs.add((String) opStop(name, actor).get("message"));
			long timeout = Configuration.getCombinedConfiguration().getLongProperty(PROPKEY_collectorStopTimeout, DEFAULT_collectorStopTimeout);
			long t0 = System.currentTimeMillis();
			while (getRunningPid(collectorName(l)) > 0)
			{
				if (System.currentTimeMillis() - t0 > timeout)
					throw new UserException("The collector for '" + l.name + "' did not stop within " + (timeout / 1000) + " seconds.");
				Thread.sleep(1000);
			}
			msgs.add("Stopped after " + ((System.currentTimeMillis() - t0) / 1000) + " seconds.");
		}
		Map<String, Object> out = opStart(name, actor);
		msgs.add((String) out.get("message"));
		out.put("message", String.join(" ", msgs));
		return out;
	}

	//-------------------------------------------------------------------------
	// op = removeStep: one step of "Remove server" (the browser runs them one at a time and shows a tick per step)
	//-------------------------------------------------------------------------
	static final String RS_OK      = "OK";
	static final String RS_WARNING = "WARNING";
	static final String RS_FAILED  = "FAILED";

	private static Map<String, Object> stepResult(String status, String message, List<String> details)
	{
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",  status);
		out.put("message", message);
		out.put("details", details != null ? details : new ArrayList<>());
		return out;
	}

	/**
	 * @param name  the server name as DbxCentral knows it (the session/schema name: the -A alias, or the name the DBMS reported)
	 * @param step  stop | waitStop | serverList | dbmsData | h2Files | logFiles | dsrFiles
	 */
	Map<String, Object> opRemoveStep(String name, String step, String actor)
	throws Exception
	{
		if (StringUtil.isNullOrBlank(name))
			throw new UserException("No server name.");

		// The row in SERVER_LIST (if any) gives the name the collector uses for its info file
		Line   l     = getServerListFile().exists() ? findRowOfRecorded(readServerList(), name) : null;
		String cname = l != null ? collectorName(l) : name;

		switch (step)
		{
			case "stop":
			{
				if (_isWindows && l != null && isStarterReachable())
				{
					String res = starterPost("/api/servers/" + URLEncoder.encode(l.name, StandardCharsets.UTF_8).replace("+", "%20") + "/stop");
					_logger.info("ServerAdminServlet: REMOVE '" + name + "', STOP through DbxStarter by " + actor + ": " + res);
					return stepResult(RS_OK, "Asked the DbxStarter service to stop '" + l.name + "'.", Arrays.asList(res));
				}
				long pid = getRunningPid(cname);
				if (pid <= 0)
					return stepResult(RS_OK, "The collector was not running (no live pid in '" + cname + ".dbxtune').", null);
				int killed = AdminServlet.stopCollector(cname);
				_logger.info("ServerAdminServlet: REMOVE '" + name + "', STOP (kill " + killed + ") by " + actor + ".");
				return stepResult(RS_OK, "Asked the collector to stop (pid " + killed + ").", Arrays.asList((_isWindows ? "taskkill /F /PID " : "kill ") + killed));
			}

			case "waitStop":
			{
				long timeout = Configuration.getCombinedConfiguration().getLongProperty(PROPKEY_collectorStopTimeout, DEFAULT_collectorStopTimeout);
				long t0 = System.currentTimeMillis();
				long pid;
				while ((pid = getRunningPid(cname)) > 0)
				{
					if (System.currentTimeMillis() - t0 > timeout)
						return stepResult(RS_WARNING, "Still running (pid " + pid + ") after " + (timeout / 1000) + " seconds. The files of a running collector may not be removable.", null);
					Thread.sleep(500);
				}
				long secs = (System.currentTimeMillis() - t0) / 1000;
				return stepResult(RS_OK, secs == 0 ? "Not running (any more)." : "Stopped after " + secs + " seconds.", null);
			}

			case "serverList":
			{
				File slFile = getServerListFile();
				if ( ! slFile.exists() )
					return stepResult(RS_WARNING, "There is no '" + slFile + "'.", null);
				ServerListFile slf = ServerListFile.read(slFile);
				Line row = findRowOfRecorded(slf, name);
				String before = row != null ? slf.commentOut(row.getNameOrAlias()) : null;
				if (before == null)
					return stepResult(RS_WARNING, "'" + name + "' is not in SERVER_LIST (no row with that name or -A alias): nothing to comment out.", null);
				File bak = ConfUpdateAdminServlet.createTimestampedBackup(slFile, "bak");
				slf.write(slFile);
				_logger.info("ServerAdminServlet: REMOVE '" + name + "', commented out in '" + slFile + "' (backup '" + bak.getName() + "') by " + actor + ".");
				if (_isWindows)
					notifyStarterReload();
				return stepResult(RS_OK, "Commented out the row in " + slFile.getName() + " (backup " + bak.getName() + ").", Arrays.asList("before: " + before, "after:  #" + before));
			}

			case "dbmsData":
			{
				List<String> details = new ArrayList<>();
				String status = RS_OK;
				CentralPersistReader reader = CentralPersistReader.getInstance();
				try
				{
					reader.removeServerSchema(name);
					details.add("Dropped the schema '" + name + "'.");
					if (CentralPcsWriterHandler.hasInstance())
						CentralPcsWriterHandler.getInstance().fireNotification(NotificationType.DROP_SERVER, name);  // the writer caches it
				}
				catch (Exception ex)
				{
					status = RS_FAILED;
					details.add("Problems dropping the schema '" + name + "': " + ex);
				}
				try
				{
					int rows = reader.removeServerMetaData(name);
					details.add("Removed " + rows + " meta data row(s).");
				}
				catch (Exception ex)
				{
					status = RS_FAILED;
					details.add("Problems removing the meta data: " + ex);
				}
				_logger.info("ServerAdminServlet: REMOVE '" + name + "', DbxCentral data by " + actor + ": " + details);
				return stepResult(status, RS_OK.equals(status) ? "Removed the recorded data in DbxCentral." : "Not everything could be removed.", details);
			}

			case "h2Files":
				// <name>_YYYY-MM-DD.mv.db / .trace.db
				return removeFiles(name, _dataDir, "H2 recording", f ->
				{
					String fn = f.getName();
					String rest = fn.startsWith(name) ? fn.substring(name.length()) : "";
					return rest.matches("_[0-9]{4}-[0-9]{2}-[0-9]{2}\\.(mv|trace)\\.db");
				}, actor);

			case "logFiles":
			{
				// <name>.log[.N], <name>.console, ALARM.ACTIVE.<name>.txt, ALARM.LOG.<name>.log (also by the collector's own name)
				List<String> names = new ArrayList<>(Arrays.asList(name));
				if ( ! cname.equals(name) )
					names.add(cname);
				return removeFiles(name, _logDir, "log", f ->
				{
					String fn = f.getName();
					for (String n : names)
						if (fn.startsWith(n + ".log") || fn.equals(n + ".console") || fn.equals("ALARM.ACTIVE." + n + ".txt") || fn.equals("ALARM.LOG." + n + ".log"))
							return true;
					return false;
				}, actor);
			}

			case "dsrFiles":
				// <name>.YYYY-MM-DD_HHMM[.-NTR-|.-FYI-|.-WARN-].html, and its AI digest: <report>.html.digest.json
				return removeFiles(name, _reportsDir, "DSR", f ->
				{
					String fn = f.getName();
					return fn.startsWith(name + ".")
						&& fn.substring(name.length() + 1).matches("[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{4}(\\.-NTR-|\\.-FYI-|\\.-WARN-)?\\.html(\\.digest\\.json)?");
				}, actor);

			default:
				throw new UserException("Unknown remove step '" + step + "'.");
		}
	}

	/** Delete the files in dir that match: OK (also when none are found), WARNING when one could not be deleted */
	private Map<String, Object> removeFiles(String name, File dir, String what, java.util.function.Predicate<File> match, String actor)
	{
		File[] files = dir.listFiles(f -> f.isFile() && match.test(f));
		if (files == null || files.length == 0)
			return stepResult(RS_OK, "No " + what + " files found in " + dir + ".", null);

		Arrays.sort(files);
		List<String> details = new ArrayList<>();
		int removed = 0;
		int failed  = 0;
		for (File f : files)
		{
			if (f.delete())
			{
				removed++;
				details.add(f.getName());
			}
			else
			{
				failed++;
				details.add("NOT removed (in use?): " + f.getName());
			}
		}
		_logger.info("ServerAdminServlet: REMOVE '" + name + "', " + what + " files in '" + dir + "' by " + actor + ": " + details);
		return stepResult(failed > 0 ? RS_WARNING : RS_OK,
				"Removed " + removed + " " + what + " file(s) from " + dir + (failed > 0 ? ", " + failed + " could not be removed." : "."), details);
	}

	static String tail(File f, int lines)
	{
		if (f == null || ! f.isFile())
			return null;
		try
		{
			List<String> all = Files.readAllLines(f.toPath(), StandardCharsets.ISO_8859_1);
			return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
		}
		catch (IOException ex)
		{
			return "Problems reading '" + f + "': " + ex;
		}
	}

	//-------------------------------------------------------------------------
	// DbxStarter service (Windows)
	//-------------------------------------------------------------------------
	static String getStarterUrl()
	{
		return Configuration.getCombinedConfiguration().getProperty(PROPKEY_starterUrl, DEFAULT_starterUrl);
	}

	private static HttpClient httpClient()
	{
		return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
	}

	static boolean isStarterReachable()
	{
		try
		{
			HttpRequest r = HttpRequest.newBuilder(URI.create(getStarterUrl() + "/api/status")).timeout(Duration.ofSeconds(3)).GET().build();
			return httpClient().send(r, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
		}
		catch (Exception ex)
		{
			return false;
		}
	}

	static String starterPost(String path)
	throws IOException, InterruptedException
	{
		HttpRequest r = HttpRequest.newBuilder(URI.create(getStarterUrl() + path)).timeout(Duration.ofSeconds(30)).POST(HttpRequest.BodyPublishers.noBody()).build();
		HttpResponse<String> res = httpClient().send(r, HttpResponse.BodyHandlers.ofString());
		return "HTTP " + res.statusCode() + " " + StringUtil.nullToValue(res.body(), "").trim();
	}

	/** After SERVER_LIST changed: the DbxStarter service reads it again (if it runs) */
	static void notifyStarterReload()
	{
		if ( ! isStarterReachable() )
			return;
		try
		{
			_logger.info("ServerAdminServlet: asked the DbxStarter service to reload SERVER_LIST: " + starterPost("/api/servers/reload"));
		}
		catch (Exception ex)
		{
			_logger.warn("ServerAdminServlet: problems asking the DbxStarter service to reload SERVER_LIST. Caught: " + ex);
		}
	}
}

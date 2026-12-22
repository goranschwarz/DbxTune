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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpServletResponseWrapper;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.h2.server.web.WebServlet;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.lmetrics.LocalMetricsPersistWriterJdbc;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.CentralPersistWriterJdbc;
import com.dbxtune.central.pcs.objects.DbxCentralSessions;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.H2UrlHelper;
import com.dbxtune.utils.StringUtil;

/**
 * Wrapper around H2's {@link WebServlet} mounted at {@code /admin/h2console/*} (admin only).
 * <p>
 * Bare H2 {@code WebServlet} ignores {@code url}/{@code driver}/{@code user} query parameters on a
 * new session and always shows its first saved setting (typically {@code jdbc:h2:~/test}) in a
 * narrow 300px text box. This subclass:
 * <ul>
 *   <li>Resolves the requested server's live recording JDBC URL on the server
 *       ({@code /admin/h2console/?srvName=XXX}), or explicit {@code ?url=...}, or DbxCentral's own
 *       H2 database when opened with no parameters.</li>
 *   <li>Pre-fills {@code Setting Name}, {@code Driver Class}, {@code JDBC URL}, and {@code User Name}
 *       on {@code login.jsp} for that session without mutating {@code ~/.h2.server.properties} until
 *       the user connects or saves.</li>
 *   <li>Adds a "DbxTune Database" quick-picker dropdown on {@code login.jsp} (all servers' current
 *       recordings, DbxCentral DB, and older local recordings for the focused server).</li>
 *   <li>Widens the {@code JDBC URL} input box and preserves submitted fields on failed logins and
 *       Test Connection responses.</li>
 * </ul>
 * Only the small login-flow HTML pages are buffered; all query execution and static assets stream
 * directly through {@link WebServlet}.
 */
public class H2ConsoleServlet
extends WebServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String H2_DRIVER       = "org.h2.Driver";
	public static final String H2_DEFAULT_USER = "sa";

	private static final long SESSION_TTL_MS           = 30L * 60L * 1000L; // 30 minutes
	private static final int  MAX_TRACKED_SESSIONS     = 500;
	private static final int  MAX_OLDER_RECORDINGS     = 14;

	private static final Pattern JSESSION_REDIRECT_RE = Pattern.compile("login\\.jsp\\?jsessionid=([0-9a-fA-F]+)");
	private static final Pattern SAVED_SETTING_ROW_RE = Pattern.compile("(<tr\\s+class=\"login\">\\s*<td\\s+class=\"login\">[^<]*</td>\\s*<td\\s+class=\"login\">\\s*<select\\s+name=\"setting\")", Pattern.CASE_INSENSITIVE);
	private static final Pattern FORM_LOGIN_RE        = Pattern.compile("<form\\b[^>]*\\bname=\"login\"", Pattern.CASE_INSENSITIVE);

	/** Immutable login form defaults for H2 Console's login.jsp. */
	public static final class LoginDefaults
	{
		public final String name;
		public final String driver;
		public final String url;
		public final String user;
		public final String srvName;

		public LoginDefaults(String name, String driver, String url, String user, String srvName)
		{
			this.name    = name    != null ? name    : "";
			this.driver  = driver  != null ? driver  : H2_DRIVER;
			this.url     = url     != null ? url     : "";
			this.user    = user    != null ? user    : H2_DEFAULT_USER;
			this.srvName = srvName;
		}
	}

	/** One option in the "DbxTune Database" quick-picker dropdown on login.jsp. */
	public static final class PickerEntry
	{
		public final String group;
		public final String label;
		public final String name;
		public final String driver;
		public final String url;
		public final String user;

		public PickerEntry(String group, String label, String name, String driver, String url, String user)
		{
			this.group  = group;
			this.label  = label;
			this.name   = name;
			this.driver = driver;
			this.url    = url;
			this.user   = user;
		}
	}

	private static final class SessionContext
	{
		final LoginDefaults prefill; // null once consumed/cleared (e.g. Saved Setting switch, login, test)
		final String        srvName; // focused server for "Older Recordings" group in picker
		final long          updatedAtMs;

		SessionContext(LoginDefaults prefill, String srvName, long updatedAtMs)
		{
			this.prefill     = prefill;
			this.srvName     = srvName;
			this.updatedAtMs = updatedAtMs;
		}
	}

	private final ConcurrentHashMap<String, SessionContext> _sessionCtx = new ConcurrentHashMap<>();

	@Override
	public void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String pathInfo = req.getPathInfo();
		if (pathInfo == null)
		{
			// Preserve query string when adding trailing slash (bare WebServlet drops it)
			String qs = req.getQueryString();
			String target = req.getRequestURI() + "/" + (StringUtil.hasValue(qs) ? "?" + qs : "");
			resp.sendRedirect(target);
			return;
		}

		String file = pathInfo.startsWith("/") ? pathInfo.substring(1) : pathInfo;
		String jsessionId = req.getParameter("jsessionid");

		// 1. Fresh session entry (no jsessionid): H2 creates a WebSession and returns index.jsp
		//    which redirects to login.jsp?jsessionid=<hex>. Capture the new jsessionid and bind our prefill.
		if (StringUtil.isNullOrBlank(jsessionId)
				&& (file.isEmpty() || "index.do".equals(file) || "login.jsp".equals(file)))
		{
			LoginDefaults defaults = resolveRequestDefaults(req);
			BufferingResponseWrapper buf = new BufferingResponseWrapper(resp);
			super.doGet(req, buf);

			String body = buf.getBodyAsUtf8();
			String newSessionId = extractRedirectSessionId(body);
			if (newSessionId != null)
			{
				String focusSrv = (defaults != null && StringUtil.hasValue(defaults.srvName))
						? defaults.srvName
						: getRequestedServerName(req);
				putSessionContext(newSessionId, new SessionContext(defaults, focusSrv, System.currentTimeMillis()));
			}
			buf.writeTo(resp);
			return;
		}

		// 2. Existing session switching Saved Setting, logging out, or saving/removing settings:
		//    clear pending prefill so H2's chosen setting is respected.
		if (StringUtil.hasValue(jsessionId))
		{
			if ("index.do".equals(file))
			{
				if (req.getParameter("setting") != null)
					clearPrefill(jsessionId);
				super.doGet(req, resp);
				return;
			}
			if ("logout.do".equals(file) || "settingSave.do".equals(file) || "settingRemove.do".equals(file))
			{
				clearPrefill(jsessionId);
				super.doGet(req, resp);
				return;
			}

			// 3. Login page render: apply pending prefill (if any), widen URL input, inject DbxTune picker.
			if ("login.jsp".equals(file))
			{
				BufferingResponseWrapper buf = new BufferingResponseWrapper(resp);
				super.doGet(req, buf);

				String body = buf.getBodyAsUtf8();
				if (isLoginPageHtml(body))
				{
					SessionContext ctx = _sessionCtx.get(jsessionId);
					LoginDefaults prefill = (ctx != null) ? ctx.prefill : null;
					String focusSrv       = (ctx != null) ? ctx.srvName : null;
					String rewritten = rewriteLoginHtml(body, prefill, buildPickerEntries(focusSrv));
					buf.writeRewrittenUtf8To(resp, rewritten);
					return;
				}
				buf.writeTo(resp);
				return;
			}

			// 4. login.do / test.do: H2 returns frame.jsp on successful login, or login.jsp on error/test.
			//    Clear pending prefill; if login.jsp is returned, preserve the submitted fields so H2
			//    does not revert the user's inputs back to its old saved default.
			if ("login.do".equals(file) || "test.do".equals(file))
			{
				BufferingResponseWrapper buf = new BufferingResponseWrapper(resp);
				super.doGet(req, buf);

				String focusSrv = clearPrefill(jsessionId);
				String body = buf.getBodyAsUtf8();
				if (isLoginPageHtml(body))
				{
					LoginDefaults submitted = extractSubmittedLoginDefaults(req, focusSrv);
					String rewritten = rewriteLoginHtml(body, submitted, buildPickerEntries(focusSrv));
					buf.writeRewrittenUtf8To(resp, rewritten);
					return;
				}
				buf.writeTo(resp);
				return;
			}
		}

		// Everything else (query.do, tables.do, result.jsp, CSS, JS, icons...): pass straight through unbuffered.
		super.doGet(req, resp);
	}

	@Override
	public void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		doGet(req, resp);
	}

	//------------------------------------------------------------------
	// Session context tracking (bounded TTL map)
	//------------------------------------------------------------------

	private void putSessionContext(String jsessionId, SessionContext ctx)
	{
		pruneSessionContexts();
		_sessionCtx.put(jsessionId, ctx);
	}

	private String clearPrefill(String jsessionId)
	{
		SessionContext ctx = _sessionCtx.get(jsessionId);
		if (ctx == null)
			return null;
		if (ctx.prefill != null)
			_sessionCtx.put(jsessionId, new SessionContext(null, ctx.srvName, System.currentTimeMillis()));
		return ctx.srvName;
	}

	private void pruneSessionContexts()
	{
		long cutoff = System.currentTimeMillis() - SESSION_TTL_MS;
		Iterator<Map.Entry<String, SessionContext>> it = _sessionCtx.entrySet().iterator();
		while (it.hasNext())
		{
			if (it.next().getValue().updatedAtMs < cutoff)
				it.remove();
		}
		if (_sessionCtx.size() >= MAX_TRACKED_SESSIONS)
		{
			// Evict oldest entries if somehow flooded
			List<Map.Entry<String, SessionContext>> entries = new ArrayList<>(_sessionCtx.entrySet());
			entries.sort(Comparator.comparingLong(e -> e.getValue().updatedAtMs));
			int toRemove = entries.size() - (MAX_TRACKED_SESSIONS / 2);
			for (int i = 0; i < toRemove && i < entries.size(); i++)
				_sessionCtx.remove(entries.get(i).getKey());
		}
	}

	//------------------------------------------------------------------
	// URL & LoginDefaults resolution
	//------------------------------------------------------------------

	/**
	 * Resolve initial login defaults from request parameters:
	 * <ol>
	 *   <li>Explicit {@code url} parameter (+ optional {@code driver}, {@code user}, {@code name})</li>
	 *   <li>{@code srvName} / {@code srv} / {@code sessionName} -> server's current recording</li>
	 *   <li>Fallback -> DbxCentral's own H2 database ({@code DBXTUNE_CENTRAL_DB})</li>
	 * </ol>
	 */
	LoginDefaults resolveRequestDefaults(HttpServletRequest req)
	{
		String explicitUrl = trimToNull(req.getParameter("url"));
		if (explicitUrl != null)
		{
			String driver = firstNonBlank(req.getParameter("driver"), H2_DRIVER);
			String user   = firstNonBlank(req.getParameter("user"),   H2_DEFAULT_USER);
			String name   = trimToNull(req.getParameter("name"));
			if (name == null)
			{
				String dbLabel = extractShortDbName(explicitUrl);
				name = StringUtil.hasValue(dbLabel) ? "DbxTune - " + dbLabel : "DbxTune";
			}
			return new LoginDefaults(name, driver, ensureIfExists(explicitUrl), user, getRequestedServerName(req));
		}

		String srvName = getRequestedServerName(req);
		if (srvName != null)
			return resolveServerDefaults(srvName);

		return resolveDbxCentralDefaults();
	}

	private static String getRequestedServerName(HttpServletRequest req)
	{
		String v = trimToNull(req.getParameter("srvName"));
		if (v == null) v = trimToNull(req.getParameter("srv"));
		if (v == null) v = trimToNull(req.getParameter("sessionName"));
		return v;
	}

	private static LoginDefaults extractSubmittedLoginDefaults(HttpServletRequest req, String focusSrv)
	{
		String url    = req.getParameter("url");
		String driver = req.getParameter("driver");
		String user   = req.getParameter("user");
		String name   = req.getParameter("name");
		if (url == null && driver == null && user == null && name == null)
			return null;
		return new LoginDefaults(
				name   != null ? name   : "",
				driver != null ? driver : H2_DRIVER,
				url    != null ? url    : "",
				user   != null ? user   : "",
				focusSrv);
	}

	/**
	 * Resolve login defaults for a monitored server's current recording:
	 * <ol>
	 *   <li>{@code DbxCentral} / {@code DbxcLocalMetrics} -> DbxCentral's own database</li>
	 *   <li>Local running collector {@code <srv>.dbxtune} info file ({@code pcs.h2.jdbc.url})</li>
	 *   <li>Remote collector {@code DbxCentralSessions.getCollectorCurrentUrl()}</li>
	 *   <li>Stopped local collector -> newest {@code <srv>_YYYY-MM-DD*.mv.db} in {@code DATA_DIR}</li>
	 *   <li>Fallback -> {@code session.getCollectorCurrentUrl()}, then DbxCentral DB</li>
	 * </ol>
	 */
	public LoginDefaults resolveServerDefaults(String srvName)
	{
		if (StringUtil.isNullOrBlank(srvName)
				|| "DbxCentral".equalsIgnoreCase(srvName)
				|| LocalMetricsPersistWriterJdbc.LOCAL_METRICS_SCHEMA_NAME.equalsIgnoreCase(srvName))
		{
			return resolveDbxCentralDefaults();
		}

		// 1. Running local collector info file (always fresh across restarts & midnight rollover)
		String localActiveUrl = readLocalInfoFileH2Url(srvName);
		if (StringUtil.hasValue(localActiveUrl))
		{
			return new LoginDefaults("DbxTune - " + srvName, H2_DRIVER, ensureIfExists(localActiveUrl), H2_DEFAULT_USER, srvName);
		}

		// 2. Central sessions lookup
		DbxCentralSessions session = findSession(srvName);
		if (session != null && !session.getCollectorIsLocal() && StringUtil.hasValue(session.getCollectorCurrentUrl()))
		{
			return new LoginDefaults("DbxTune - " + srvName, H2_DRIVER, ensureIfExists(session.getCollectorCurrentUrl()), H2_DEFAULT_USER, srvName);
		}

		// 3. Stopped local collector: newest local .mv.db recording in DATA_DIR
		List<File> localFiles = findLocalRecordingFiles(srvName);
		if (!localFiles.isEmpty())
		{
			String offlineUrl = buildLocalOfflineH2Url(localFiles.get(0));
			return new LoginDefaults("DbxTune - " + srvName, H2_DRIVER, offlineUrl, H2_DEFAULT_USER, srvName);
		}

		// 4. Fallback to session's last known collectorCurrentUrl
		if (session != null && StringUtil.hasValue(session.getCollectorCurrentUrl()))
		{
			return new LoginDefaults("DbxTune - " + srvName, H2_DRIVER, ensureIfExists(session.getCollectorCurrentUrl()), H2_DEFAULT_USER, srvName);
		}

		// 5. Final fallback: DbxCentral's own database
		LoginDefaults central = resolveDbxCentralDefaults();
		return central != null
				? new LoginDefaults(central.name, central.driver, central.url, central.user, srvName)
				: null;
	}

	/** Resolve login defaults for DbxCentral's own H2 database (DBXTUNE_CENTRAL_DB). */
	protected LoginDefaults resolveDbxCentralDefaults()
	{
		String driver = CentralPersistWriterJdbc.DEFAULT_JDBC_DRIVER;
		String user   = CentralPersistWriterJdbc.DEFAULT_JDBC_USERNAME;
		String rawUrl = null;

		if (CentralPersistReader.hasInstance())
		{
			CentralPersistReader reader = CentralPersistReader.getInstance();
			if (StringUtil.hasValue(reader.getJdbcDriver())) driver = reader.getJdbcDriver();
			if (StringUtil.hasValue(reader.getJdbcUser()))   user   = reader.getJdbcUser();
			if (StringUtil.hasValue(reader.getJdbcUrl()))    rawUrl = reader.getJdbcUrl();
		}

		if (StringUtil.isNullOrBlank(rawUrl))
		{
			Configuration cfg = Configuration.getCombinedConfiguration();
			if (cfg != null)
			{
				rawUrl = cfg.getProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_URL, CentralPersistWriterJdbc.DEFAULT_JDBC_URL);
				if (StringUtil.hasValue(rawUrl))
					rawUrl = StringUtil.envVariableSubstitution(rawUrl);
				driver = cfg.getProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_DRIVER,   driver);
				user   = cfg.getProperty(CentralPersistWriterJdbc.PROPKEY_JDBC_USERNAME, user);
			}
		}

		if (StringUtil.isNullOrBlank(rawUrl))
			return null;

		String finalUrl = rawUrl;
		if (rawUrl.startsWith("jdbc:h2:"))
		{
			int tcpPort = getCentralH2TcpPort();
			H2UrlHelper helper = new H2UrlHelper(rawUrl);
			File f = helper.getFile();
			String dbName = (f != null) ? f.getName() : null;
			File dataDir = getDataDir();

			// Prefer DbxCentral's local H2 TCP server when the DB file lives in DATA_DIR
			if (tcpPort > 0 && helper.isUrlTypeFile() && StringUtil.hasValue(dbName)
					&& dataDir != null && new File(dataDir, dbName + ".mv.db").exists())
			{
				finalUrl = buildLocalTcpUrl(tcpPort, dbName);
			}
			else
			{
				finalUrl = ensureIfExists(rawUrl);
			}
		}

		return new LoginDefaults("DbxCentral", driver, finalUrl, user, null);
	}

	/** Build the options for the "DbxTune Database" quick-picker dropdown on login.jsp. */
	protected List<PickerEntry> buildPickerEntries(String focusSrvName)
	{
		List<PickerEntry> entries = new ArrayList<>();

		// Map local running collectors: srvName -> pcs.h2.jdbc.url
		Map<String, String> activeLocalUrls = readAllLocalInfoFileH2Urls();

		// Collect all known server names (central sessions first in order, then any extra local info files)
		Map<String, DbxCentralSessions> sessionsByName = new LinkedHashMap<>();
		for (DbxCentralSessions s : getCentralSessions())
		{
			if (s == null || StringUtil.isNullOrBlank(s.getServerName()))
				continue;
			if (s.hasStatus(DbxCentralSessions.ST_DISABLED))
				continue;
			if (LocalMetricsPersistWriterJdbc.LOCAL_METRICS_SCHEMA_NAME.equalsIgnoreCase(s.getServerName()))
				continue;
			sessionsByName.put(s.getServerName(), s);
		}

		List<String> allServers = new ArrayList<>(sessionsByName.keySet());
		for (String srv : activeLocalUrls.keySet())
		{
			if (!sessionsByName.containsKey(srv))
				allServers.add(srv);
		}
		Collections.sort(allServers, String.CASE_INSENSITIVE_ORDER);

		String focusActiveDbName = null;

		// Group 1: Current Recordings (one entry per server)
		for (String srv : allServers)
		{
			String activeUrl = activeLocalUrls.get(srv);
			if (StringUtil.hasValue(activeUrl))
			{
				String url    = ensureIfExists(activeUrl);
				String dbName = extractShortDbName(url);
				if (srv.equalsIgnoreCase(focusSrvName))
					focusActiveDbName = dbName;
				String label = srv + (StringUtil.hasValue(dbName) ? "  (active: " + dbName + ")" : "  (active)");
				entries.add(new PickerEntry("Current Recordings", label, "DbxTune - " + srv, H2_DRIVER, url, H2_DEFAULT_USER));
				continue;
			}

			DbxCentralSessions session = sessionsByName.get(srv);
			if (session != null && !session.getCollectorIsLocal() && StringUtil.hasValue(session.getCollectorCurrentUrl()))
			{
				String url    = ensureIfExists(session.getCollectorCurrentUrl());
				String dbName = extractShortDbName(url);
				if (srv.equalsIgnoreCase(focusSrvName))
					focusActiveDbName = dbName;
				String label = srv + (StringUtil.hasValue(dbName) ? "  (remote: " + dbName + ")" : "  (remote)");
				entries.add(new PickerEntry("Current Recordings", label, "DbxTune - " + srv, H2_DRIVER, url, H2_DEFAULT_USER));
				continue;
			}

			List<File> localFiles = findLocalRecordingFiles(srv);
			if (!localFiles.isEmpty())
			{
				File newest   = localFiles.get(0);
				String url    = buildLocalOfflineH2Url(newest);
				String dbName = stripMvDbSuffix(newest.getName());
				if (srv.equalsIgnoreCase(focusSrvName))
					focusActiveDbName = dbName;
				String label = srv + "  (latest offline: " + dbName + ")";
				entries.add(new PickerEntry("Current Recordings", label, "DbxTune - " + srv, H2_DRIVER, url, H2_DEFAULT_USER));
				continue;
			}

			if (session != null && StringUtil.hasValue(session.getCollectorCurrentUrl()))
			{
				String url    = ensureIfExists(session.getCollectorCurrentUrl());
				String dbName = extractShortDbName(url);
				if (srv.equalsIgnoreCase(focusSrvName))
					focusActiveDbName = dbName;
				String label = srv + (StringUtil.hasValue(dbName) ? "  (" + dbName + ")" : "");
				entries.add(new PickerEntry("Current Recordings", label, "DbxTune - " + srv, H2_DRIVER, url, H2_DEFAULT_USER));
			}
		}

		// Group 2: DbxCentral's own database
		LoginDefaults central = resolveDbxCentralDefaults();
		if (central != null && StringUtil.hasValue(central.url))
		{
			String dbName = extractShortDbName(central.url);
			String label  = "DbxCentral" + (StringUtil.hasValue(dbName) ? "  (" + dbName + ")" : "");
			entries.add(new PickerEntry("DbxCentral", label, central.name, central.driver, central.url, central.user));
		}

		// Group 3: Older local recordings for the focused server (so today's live file is never duplicated)
		if (StringUtil.hasValue(focusSrvName)
				&& !"DbxCentral".equalsIgnoreCase(focusSrvName)
				&& !LocalMetricsPersistWriterJdbc.LOCAL_METRICS_SCHEMA_NAME.equalsIgnoreCase(focusSrvName))
		{
			List<File> localFiles = findLocalRecordingFiles(focusSrvName);
			int added = 0;
			for (File f : localFiles)
			{
				String dbName = stripMvDbSuffix(f.getName());
				if (dbName.equalsIgnoreCase(focusActiveDbName))
					continue;
				String url    = buildLocalOfflineH2Url(f);
				String sizeMb = String.format(Locale.US, "%.1f MB", f.length() / (1024.0 * 1024.0));
				entries.add(new PickerEntry("Older Recordings - " + focusSrvName, dbName + "  (" + sizeMb + ")", "DbxTune - " + focusSrvName + " (offline)", H2_DRIVER, url, H2_DEFAULT_USER));
				if (++added >= MAX_OLDER_RECORDINGS)
					break;
			}
		}

		return entries;
	}

	//------------------------------------------------------------------
	// Environment providers (protected for clean unit testing)
	//------------------------------------------------------------------

	protected File getInfoDir()
	{
		String dir = DbxTuneCentral.getAppInfoDir();
		return StringUtil.hasValue(dir) ? new File(dir) : null;
	}

	protected File getDataDir()
	{
		String dir = DbxTuneCentral.getAppDataDir();
		return StringUtil.hasValue(dir) ? new File(dir) : null;
	}

	protected int getCentralH2TcpPort()
	{
		return DbxTuneCentral.getH2TcpPort();
	}

	protected List<DbxCentralSessions> getCentralSessions()
	{
		if (!CentralPersistReader.hasInstance())
			return Collections.emptyList();
		try
		{
			List<DbxCentralSessions> list = CentralPersistReader.getInstance().getSessions(true, -1);
			return list != null ? list : Collections.emptyList();
		}
		catch (SQLException ex)
		{
			_logger.warn("H2ConsoleServlet: problems reading central sessions. Caught: " + ex);
			return Collections.emptyList();
		}
	}

	//------------------------------------------------------------------
	// File & URL helpers
	//------------------------------------------------------------------

	private DbxCentralSessions findSession(String srvName)
	{
		for (DbxCentralSessions s : getCentralSessions())
		{
			if (s != null && srvName.equalsIgnoreCase(s.getServerName()))
				return s;
		}
		return null;
	}

	private String readLocalInfoFileH2Url(String srvName)
	{
		File infoDir = getInfoDir();
		if (infoDir == null || !infoDir.isDirectory())
			return null;

		File exact = new File(infoDir, srvName + ".dbxtune");
		if (exact.isFile())
			return readH2UrlFromInfoFile(exact);

		// Case-insensitive fallback
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(infoDir.toPath(), "*.dbxtune"))
		{
			String target = srvName + ".dbxtune";
			for (Path p : ds)
			{
				if (p.getFileName().toString().equalsIgnoreCase(target))
					return readH2UrlFromInfoFile(p.toFile());
			}
		}
		catch (IOException ex)
		{
			_logger.debug("H2ConsoleServlet: problems scanning INFO_DIR '{}': {}", infoDir, ex.getMessage());
		}
		return null;
	}

	private Map<String, String> readAllLocalInfoFileH2Urls()
	{
		Map<String, String> map = new LinkedHashMap<>();
		File infoDir = getInfoDir();
		if (infoDir == null || !infoDir.isDirectory())
			return map;

		try (DirectoryStream<Path> ds = Files.newDirectoryStream(infoDir.toPath(), "*.dbxtune"))
		{
			for (Path p : ds)
			{
				File f = p.toFile();
				if (!f.isFile())
					continue;
				String fname = f.getName();
				String srv = fname.substring(0, fname.length() - ".dbxtune".length());
				String url = readH2UrlFromInfoFile(f);
				if (StringUtil.hasValue(url))
					map.put(srv, url);
			}
		}
		catch (IOException ex)
		{
			_logger.debug("H2ConsoleServlet: problems listing INFO_DIR '{}': {}", infoDir, ex.getMessage());
		}
		return map;
	}

	private String readH2UrlFromInfoFile(File infoFile)
	{
		try
		{
			Configuration conf = new Configuration(infoFile.getAbsolutePath());
			return trimToNull(conf.getProperty("pcs.h2.jdbc.url", null)); // propdoc:ignore: collector info file
		}
		catch (Exception ex)
		{
			_logger.debug("H2ConsoleServlet: problems reading info file '{}': {}", infoFile, ex.getMessage());
			return null;
		}
	}

	/** Find local recording .mv.db files for srvName in DATA_DIR, sorted newest-first by name. */
	private List<File> findLocalRecordingFiles(String srvName)
	{
		List<File> matches = new ArrayList<>();
		File dataDir = getDataDir();
		if (dataDir == null || !dataDir.isDirectory())
			return matches;

		// Require "_YYYY-MM-DD" after srvName so "PROD" never matches "PROD_2_2026-12-01.mv.db"
		Pattern pat = Pattern.compile("^" + Pattern.quote(srvName) + "_[0-9]{4}-[0-9]{2}-[0-9]{2}.*\\.mv\\.db$", Pattern.CASE_INSENSITIVE);
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(dataDir.toPath()))
		{
			for (Path p : ds)
			{
				String fname = p.getFileName().toString();
				if (pat.matcher(fname).matches())
				{
					File f = p.toFile();
					if (f.isFile())
						matches.add(f);
				}
			}
		}
		catch (IOException ex)
		{
			_logger.debug("H2ConsoleServlet: problems scanning DATA_DIR '{}': {}", dataDir, ex.getMessage());
		}

		matches.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER).reversed());
		return matches;
	}

	private String buildLocalOfflineH2Url(File mvDbFile)
	{
		String dbName = stripMvDbSuffix(mvDbFile.getName());
		int tcpPort = getCentralH2TcpPort();
		if (tcpPort > 0)
			return buildLocalTcpUrl(tcpPort, dbName);
		return "jdbc:h2:file:" + stripMvDbSuffix(mvDbFile.getAbsolutePath()) + ";IFEXISTS=TRUE";
	}

	static String buildLocalTcpUrl(int tcpPort, String dbName)
	{
		String hostPort = (tcpPort == 9092) ? "localhost" : ("localhost:" + tcpPort);
		return "jdbc:h2:tcp://" + hostPort + "/" + dbName + ";IFEXISTS=TRUE";
	}

	static String ensureIfExists(String url)
	{
		if (url == null)
			return "";
		if (!url.startsWith("jdbc:h2:"))
			return url;
		if (url.toUpperCase(Locale.ROOT).contains("IFEXISTS="))
			return url;
		return url + ";IFEXISTS=TRUE";
	}

	static String stripMvDbSuffix(String name)
	{
		if (name != null && name.toLowerCase(Locale.ROOT).endsWith(".mv.db"))
			return name.substring(0, name.length() - ".mv.db".length());
		return name;
	}

	static String extractShortDbName(String jdbcUrl)
	{
		if (StringUtil.isNullOrBlank(jdbcUrl))
			return "";
		String s = jdbcUrl;
		int semi = s.indexOf(';');
		if (semi >= 0)
			s = s.substring(0, semi);
		s = s.replace('\\', '/');
		int slash = s.lastIndexOf('/');
		if (slash >= 0)
			s = s.substring(slash + 1);
		else
		{
			int colon = s.lastIndexOf(':');
			if (colon >= 0)
				s = s.substring(colon + 1);
		}
		return stripMvDbSuffix(s.trim());
	}

	//------------------------------------------------------------------
	// HTML inspection & rewriting (login.jsp only)
	//------------------------------------------------------------------

	static String extractRedirectSessionId(String html)
	{
		if (html == null)
			return null;
		Matcher m = JSESSION_REDIRECT_RE.matcher(html);
		return m.find() ? m.group(1) : null;
	}

	static boolean isLoginPageHtml(String html)
	{
		return html != null && FORM_LOGIN_RE.matcher(html).find();
	}

	static String rewriteLoginHtml(String html, LoginDefaults defaults, List<PickerEntry> pickerEntries)
	{
		String out = html;

		if (defaults != null)
		{
			out = replaceInputValue(out, "name",   defaults.name);
			out = replaceInputValue(out, "driver", defaults.driver);
			out = replaceInputValue(out, "url",    defaults.url);
			out = replaceInputValue(out, "user",   defaults.user);
		}

		// Widen inputs so long JDBC URLs (jdbc:h2:tcp://host:port/SRV_YYYY-MM-DD;IFEXISTS=TRUE) are readable
		out = widenControl(out, "select", "setting", "width:520px; max-width:75vw;");
		out = widenControl(out, "input",  "name",    "width:360px; max-width:60vw;");
		out = widenControl(out, "input",  "driver",  "width:520px; max-width:75vw;");
		out = widenControl(out, "input",  "url",     "width:520px; max-width:75vw;");

		// Inject "DbxTune Database" quick-picker row above H2's "Saved Settings" row
		if (pickerEntries != null && !pickerEntries.isEmpty())
		{
			String activeUrl = (defaults != null && StringUtil.hasValue(defaults.url))
					? defaults.url
					: extractInputValue(out, "url");
			String pickerRow = buildPickerRowHtml(pickerEntries, activeUrl);
			Matcher m = SAVED_SETTING_ROW_RE.matcher(out);
			if (m.find())
			{
				out = m.replaceFirst(Matcher.quoteReplacement(pickerRow) + "$1");
			}
		}

		return out;
	}

	private static String replaceInputValue(String html, String fieldName, String newValue)
	{
		Pattern p = Pattern.compile(
				"(<input\\b[^>]*\\bname=\"" + Pattern.quote(fieldName) + "\"[^>]*\\bvalue=\")([^\"]*)(\")",
				Pattern.CASE_INSENSITIVE);
		Matcher m = p.matcher(html);
		if (!m.find())
			return html;
		return m.replaceFirst("$1" + Matcher.quoteReplacement(escapeHtmlAttr(newValue)) + "$3");
	}

	private static String extractInputValue(String html, String fieldName)
	{
		Pattern p = Pattern.compile(
				"<input\\b[^>]*\\bname=\"" + Pattern.quote(fieldName) + "\"[^>]*\\bvalue=\"([^\"]*)\"",
				Pattern.CASE_INSENSITIVE);
		Matcher m = p.matcher(html);
		return m.find() ? unescapeBasicHtmlAttr(m.group(1)) : "";
	}

	private static String widenControl(String html, String tagName, String fieldName, String newStyle)
	{
		Pattern p = Pattern.compile(
				"(<" + tagName + "\\b[^>]*\\bname=\"" + Pattern.quote(fieldName) + "\"[^>]*\\bstyle=\")([^\"]*)(\")",
				Pattern.CASE_INSENSITIVE);
		Matcher m = p.matcher(html);
		if (!m.find())
			return html;
		return m.replaceFirst("$1" + Matcher.quoteReplacement(newStyle) + "$3");
	}

	private static String buildPickerRowHtml(List<PickerEntry> entries, String activeUrl)
	{
		// Group entries while preserving insertion order
		Map<String, List<PickerEntry>> byGroup = new LinkedHashMap<>();
		for (PickerEntry e : entries)
			byGroup.computeIfAbsent(e.group, k -> new ArrayList<>()).add(e);

		StringBuilder sb = new StringBuilder();
		sb.append("<tr class=\"login\">\n");
		sb.append("    <td class=\"login\">DbxTune Database:</td>\n");
		sb.append("    <td class=\"login\">\n");
		sb.append("        <select id=\"dbx-h2-picker\" size=\"1\" style=\"width:520px; max-width:75vw;\" onchange=\"");
		sb.append("var o=this.options[this.selectedIndex]; ");
		sb.append("if(o &amp;&amp; o.getAttribute('data-url')){ ");
		sb.append("var f=document.forms['login']; ");
		sb.append("f.elements['name'].value=o.getAttribute('data-name')||''; ");
		sb.append("f.elements['driver'].value=o.getAttribute('data-driver')||'org.h2.Driver'; ");
		sb.append("f.elements['url'].value=o.getAttribute('data-url'); ");
		sb.append("f.elements['user'].value=o.getAttribute('data-user')||'sa'; ");
		sb.append("f.elements['password'].value=''; ");
		sb.append("}\">\n");
		sb.append("            <option value=\"\">-- pick a DbxTune H2 database --</option>\n");

		boolean matched = false;
		for (Map.Entry<String, List<PickerEntry>> grp : byGroup.entrySet())
		{
			sb.append("            <optgroup label=\"").append(escapeHtmlAttr(grp.getKey())).append("\">\n");
			for (PickerEntry e : grp.getValue())
			{
				boolean sel = !matched && StringUtil.hasValue(activeUrl) && activeUrl.equals(e.url);
				if (sel)
					matched = true;
				sb.append("                <option value=\"").append(escapeHtmlAttr(e.url)).append("\"")
				  .append(" data-name=\"").append(escapeHtmlAttr(e.name)).append("\"")
				  .append(" data-driver=\"").append(escapeHtmlAttr(e.driver)).append("\"")
				  .append(" data-url=\"").append(escapeHtmlAttr(e.url)).append("\"")
				  .append(" data-user=\"").append(escapeHtmlAttr(e.user)).append("\"")
				  .append(sel ? " selected" : "")
				  .append(">").append(escapeHtmlText(e.label)).append("</option>\n");
			}
			sb.append("            </optgroup>\n");
		}

		sb.append("        </select>\n");
		sb.append("    </td>\n");
		sb.append("</tr>\n");
		return sb.toString();
	}

	static String escapeHtmlAttr(String s)
	{
		if (s == null || s.isEmpty())
			return "";
		StringBuilder sb = new StringBuilder(s.length() + 16);
		for (int i = 0; i < s.length(); i++)
		{
			char c = s.charAt(i);
			switch (c)
			{
				case '&':  sb.append("&amp;");  break;
				case '<':  sb.append("&lt;");   break;
				case '>':  sb.append("&gt;");   break;
				case '"':  sb.append("&quot;"); break;
				case '\'': sb.append("&#39;");  break;
				default:   sb.append(c);        break;
			}
		}
		return sb.toString();
	}

	private static String escapeHtmlText(String s)
	{
		return escapeHtmlAttr(s);
	}

	private static String unescapeBasicHtmlAttr(String s)
	{
		if (s == null)
			return "";
		return s.replace("&quot;", "\"")
		        .replace("&#39;",  "'")
		        .replace("&lt;",   "<")
		        .replace("&gt;",   ">")
		        .replace("&amp;",  "&");
	}

	private static String trimToNull(String s)
	{
		if (s == null)
			return null;
		String t = s.trim();
		return t.isEmpty() ? null : t;
	}

	private static String firstNonBlank(String val, String defVal)
	{
		String t = trimToNull(val);
		return t != null ? t : defVal;
	}

	//------------------------------------------------------------------
	// Lightweight response buffer (used only for small login HTML pages)
	//------------------------------------------------------------------

	private static final class BufferingResponseWrapper
	extends HttpServletResponseWrapper
	{
		private final ByteArrayOutputStream _baos = new ByteArrayOutputStream(4096);
		private ServletOutputStream _stream;
		private PrintWriter         _writer;
		private boolean             _errorSent;
		private int                 _errorCode;
		private String              _errorMsg;

		BufferingResponseWrapper(HttpServletResponse response)
		{
			super(response);
		}

		@Override
		public void sendError(int sc) throws IOException
		{
			_errorSent = true;
			_errorCode = sc;
			_errorMsg  = null;
		}

		@Override
		public void sendError(int sc, String msg) throws IOException
		{
			_errorSent = true;
			_errorCode = sc;
			_errorMsg  = msg;
		}

		@Override
		public void setContentLength(int len)
		{
			// Computed from final bytes when flushing
		}

		@Override
		public void setContentLengthLong(long len)
		{
			// Computed from final bytes when flushing
		}

		@Override
		public ServletOutputStream getOutputStream()
		{
			if (_stream == null)
			{
				_stream = new ServletOutputStream()
				{
					@Override public boolean isReady() { return true; }
					@Override public void setWriteListener(WriteListener writeListener) {}
					@Override public void write(int b) { _baos.write(b); }
					@Override public void write(byte[] b, int off, int len) { _baos.write(b, off, len); }
				};
			}
			return _stream;
		}

		@Override
		public PrintWriter getWriter()
		{
			if (_writer == null)
				_writer = new PrintWriter(new OutputStreamWriter(_baos, StandardCharsets.UTF_8), true);
			return _writer;
		}

		@Override
		public void flushBuffer()
		{
			if (_writer != null)
				_writer.flush();
		}

		String getBodyAsUtf8()
		{
			flushBuffer();
			return new String(_baos.toByteArray(), StandardCharsets.UTF_8);
		}

		void writeTo(HttpServletResponse resp) throws IOException
		{
			flushBuffer();
			if (_errorSent)
			{
				if (_errorMsg != null)
					resp.sendError(_errorCode, _errorMsg);
				else
					resp.sendError(_errorCode);
				return;
			}
			byte[] bytes = _baos.toByteArray();
			if (bytes.length > 0)
			{
				resp.getOutputStream().write(bytes);
			}
		}

		void writeRewrittenUtf8To(HttpServletResponse resp, String html) throws IOException
		{
			if (_errorSent)
			{
				if (_errorMsg != null)
					resp.sendError(_errorCode, _errorMsg);
				else
					resp.sendError(_errorCode);
				return;
			}
			resp.setCharacterEncoding("UTF-8");
			byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
			resp.getOutputStream().write(bytes);
		}
	}
}

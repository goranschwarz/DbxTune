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
package com.dbxtune.cloud;

import java.io.IOException;
import java.io.PrintStream;
import java.lang.invoke.MethodHandles;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * REST client for Google Cloud Logging v2 (<code>https://logging.googleapis.com/v2/entries:list</code>)
 * to tail and parse Cloud SQL for PostgreSQL error logs (<code>cloudsql.googleapis.com/postgres.log</code>)
 * into the 28-column schema of Postgres <code>CmErrorLog</code>.
 */
public class GcpLoggingClient
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final String LOGGING_API_V2_URL  = "https://logging.googleapis.com/v2/";
	private static final String LOGGING_ENTRIES_URL = LOGGING_API_V2_URL + "entries:list";

	public static final String LOG_NAME_POSTGRES  = "cloudsql.googleapis.com/postgres.log";
	public static final String LOG_NAME_SQLSERVER = "cloudsql.googleapis.com/sqlserver.err";

	/**
	 * Matches standard SQL Server errorlog lines:
	 * <code>2026-06-07 12:34:56.78 spid51      Starting up database 'Model'.</code>
	 */
	private static final Pattern SQLSERVER_ERRLOG_LINE_PATTERN = Pattern.compile(
		"^(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)\\s+(\\S+)\\s+(.*)$"
	);

	/**
	 * Matches Cloud SQL Postgres fixed log_line_prefix:
	 * <code>2026-11-18 14:22:01.123 UTC [12345]: [1-1] db=mydb,user=postgres ERROR:  ...</code>
	 * Also handles optional extra key=value pairs (e.g. app=...,client=...) and optional prefix without timestamp.
	 */
	private static final Pattern CLOUDSQL_PREFIX_PATTERN = Pattern.compile(
		"^(?:(\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)\\s+[A-Z0-9+-]+\\s+)?"
		+ "\\[(\\d+)\\]:\\s*\\[(\\d+)-(\\d+)\\]\\s*"
		+ "(?:db=([^,\\s]*),user=([^,\\s]*)(?:,app=([^,\\s]*))?(?:,client=([^,\\s]*))?\\s*)?"
		+ "(DEBUG[1-5]?|INFO|NOTICE|WARNING|ERROR|LOG|FATAL|PANIC|DETAIL|HINT|CONTEXT|STATEMENT|QUERY|LOCATION):\\s*(.*)$",
		Pattern.DOTALL
	);

	/**
	 * Fallback pattern when a line starts directly with SEVERITY: message (without [pid]: [line-1])
	 */
	private static final Pattern SIMPLE_SEVERITY_PATTERN = Pattern.compile(
		"^(DEBUG[1-5]?|INFO|NOTICE|WARNING|ERROR|LOG|FATAL|PANIC|DETAIL|HINT|CONTEXT|STATEMENT|QUERY|LOCATION):\\s*(.*)$",
		Pattern.DOTALL
	);

	/**
	 * When <code>log_error_verbosity = verbose</code>, Postgres prefixes the message with the 5-char SQLSTATE:
	 * <code>ERROR:  23505: duplicate key value violates unique constraint ...</code>
	 */
	private static final Pattern VERBOSE_SQLSTATE_PATTERN = Pattern.compile(
		"^([0-9A-Z]{5}):\\s+(.*)$",
		Pattern.DOTALL
	);

	private final CloudConfig          _config;
	private final GcpCredentialsHelper _credentialsHelper;
	private final GcpHttpClient        _httpClient;

	/**
	 * Cloud Logging delivers entries late and out of order (an entry can arrive after a newer one).
	 * So we read on <code>receiveTimestamp</code> (when Cloud Logging got it), from a bit before the newest one we have seen,
	 * and remove what was already read by its <code>insertId</code>.
	 */
	private static final long RECEIVE_OVERLAP_SEC   = 30;
	/** How late (in log time) an entry may arrive and still be read. Only to keep the query cheap. */
	private static final long MAX_LATE_ARRIVAL_SEC  = 3600;
	private static final int  MAX_PAGES_PER_POLL    = 20;
	private static final int  MAX_REMEMBERED_IDS    = 50_000;
	/** Retry interval (5 min) when auto-detecting a routed central Log View fails with HTTP 403 or transient connectivity errors */
	private static final long RESOLVE_RETRY_MS      = 300_000L;

	private       Instant              _watermarkInstant;   // the newest receiveTimestamp we have read
	private final Set<String>          _recentInsertIds = new LinkedHashSet<>();
	private       long                 _syntheticRowId  = 0L;

	private       String               _logName              = LOG_NAME_POSTGRES;
	private       List<String>         _resolvedResourceNames;
	private       SinkRoutingInfo      _cachedSinkRouting;
	private       long                 _resolutionFailedAtMs = 0L;
	private       String               _lastResolutionError  = null;

	public GcpLoggingClient(CloudConfig config, GcpCredentialsHelper credentialsHelper)
	{
		this(config, credentialsHelper, new GcpHttpClient(Duration.ofSeconds(10)));
	}

	GcpLoggingClient(CloudConfig config, GcpCredentialsHelper credentialsHelper, GcpHttpClient httpClient)
	{
		_config            = config;
		_credentialsHelper = credentialsHelper;
		_httpClient        = httpClient != null ? httpClient : new GcpHttpClient(Duration.ofSeconds(10));
		// Start tailing from now (minus 60 seconds to catch recent startup/connection events on initial connect)
		_watermarkInstant  = Instant.now().minusSeconds(60);
	}

	public String  getLogName()               { return _logName; }
	public void    setLogName(String logName) { if (StringUtil.hasValue(logName)) _logName = logName; }
	public boolean isSqlServerLog()           { return LOG_NAME_SQLSERVER.equals(_logName); }

	/**
	 * Select the Cloud SQL error-log name matching the Cloud SQL instance's databaseVersion
	 * (e.g. {@code SQLSERVER_2019_STANDARD} -> {@code cloudsql.googleapis.com/sqlserver.err},
	 * {@code POSTGRES_17} -> {@code cloudsql.googleapis.com/postgres.log}).
	 */
	public void configureForDatabaseVersion(String databaseVersion)
	{
		if (StringUtil.hasValue(databaseVersion) && databaseVersion.toUpperCase().startsWith("SQLSERVER"))
			_logName = LOG_NAME_SQLSERVER;
		else
			_logName = LOG_NAME_POSTGRES;
	}

	/**
	 * Test connectivity and permissions to GCP Cloud Logging for this Cloud SQL instance.
	 */
	public synchronized String testConnection()
	throws IOException
	{
		String       token         = _credentialsHelper.getAccessToken();
		List<String> resourceNames = resolveResourceNames(token, true);
		String       filter        = buildFilter(Instant.now().minusSeconds(3600));

		ObjectNode reqJson = MAPPER.createObjectNode();
		ArrayNode resNames = reqJson.putArray("resourceNames");
		for (String rn : resourceNames)
			resNames.add(rn);
		reqJson.put("filter", filter);
		reqJson.put("orderBy", "timestamp desc");
		reqJson.put("pageSize", 1);

		GcpHttpClient.Response resp = _httpClient.postJson(
			LOGGING_ENTRIES_URL, token, MAPPER.writeValueAsString(reqJson), Duration.ofSeconds(15));
		if (resp.statusCode() != 200)
		{
			throw new IOException("GCP Cloud Logging returned HTTP " + resp.statusCode() + " for resourceNames=" + resourceNames + ": " + resp.body());
		}
		JsonNode root = MAPPER.readTree(resp.body());
		JsonNode entries = root.path("entries");
		int count = entries.isArray() ? entries.size() : 0;
		String defaultRes = "projects/" + _config.getProjectId();
		String viaInfo = (resourceNames.size() == 1 && defaultRes.equals(resourceNames.get(0)))
			? ""
			: " via " + resourceNames;
		return "Connected to GCP Cloud Logging ('" + _logName + "') for '"
			+ _config.getGcpDatabaseId() + "'" + viaInfo + " (verified read access; recent entries in last hour: "
			+ (count > 0 ? "yes" : "0") + ").";
	}

	/**
	 * Fetch and parse new Postgres error-log entries since the last poll watermark.
	 */
	public synchronized List<CloudLogEntry> fetchNewLogEntries()
	throws IOException
	{
		String token   = _credentialsHelper.getAccessToken();
		int    maxRows = _config.getMaxLogRowsPerSample();

		List<String> resourceNames;
		try
		{
			resourceNames = resolveResourceNames(token, false);
		}
		catch (IOException ex)
		{
			// Logged once per retry window inside resolveResourceNames(); return empty list during cooldown to avoid stacktrace spam every sample
			return Collections.emptyList();
		}

		// On receiveTimestamp (late entries are read too), with an overlap that the insertId check removes
		Instant prevWatermark = _watermarkInstant;
		Instant since         = prevWatermark.minusSeconds(RECEIVE_OVERLAP_SEC);
		String  filter        = buildFilter(since.minusSeconds(MAX_LATE_ARRIVAL_SEC)) + " AND receiveTimestamp>=\"" + since + "\"";

		List<CloudLogEntry> result = new ArrayList<>();
		String pageToken = null;
		int    pages     = 0;
		do
		{
			ObjectNode reqJson = MAPPER.createObjectNode();
			ArrayNode resNames = reqJson.putArray("resourceNames");
			for (String rn : resourceNames)
				resNames.add(rn);
			reqJson.put("filter", filter);
			reqJson.put("orderBy", "timestamp asc");
			reqJson.put("pageSize", 1000);
			if (StringUtil.hasValue(pageToken))
				reqJson.put("pageToken", pageToken);

			GcpHttpClient.Response resp;
			try
			{
				resp = _httpClient.postJson(
					LOGGING_ENTRIES_URL, token, MAPPER.writeValueAsString(reqJson), Duration.ofSeconds(15));
			}
			catch (IOException ex)
			{
				_watermarkInstant = prevWatermark; // read it all again next time (the insertId check removes what was already read)
				throw ex;
			}
			if (resp.statusCode() != 200)
			{
				_watermarkInstant = prevWatermark;
				// If auto-detected Log View access was revoked/deleted (403/404), re-enter 5-minute discovery instead of failing forever
				if ((resp.statusCode() == 403 || resp.statusCode() == 404) && _config.getResolvedLogResourceNames().isEmpty())
				{
					_resolvedResourceNames = null;
					String msg = "GCP Cloud Logging returned HTTP " + resp.statusCode() + " for auto-detected resourceNames="
						+ resourceNames + ": " + resp.body();
					recordResolutionFailure(msg, false);
					return Collections.emptyList();
				}
				throw new IOException("GCP Cloud Logging returned HTTP " + resp.statusCode() + " for resourceNames=" + resourceNames + ": " + resp.body());
			}

			result.addAll(parseEntriesListResponse(resp.body()));
			pageToken = MAPPER.readTree(resp.body()).path("nextPageToken").asText("");
			pages++;
		}
		while (StringUtil.hasValue(pageToken) && pages < MAX_PAGES_PER_POLL && result.size() < maxRows);

		// Not all was read: the entries are sorted on log time, not on receive time, so moving the watermark could skip some.
		// Keep it, and read the rest next time (what we already have is removed by its insertId).
		if (StringUtil.hasValue(pageToken))
		{
			_watermarkInstant = prevWatermark;
			_logger.info("GCP Cloud Logging: more entries than read in one sample (rows=" + result.size() + ", pages=" + pages + ", maxRows=" + maxRows + "). The rest is read at the next sample.");
		}

		return result;
	}

	/**
	 * Resolve the Cloud Logging <code>resourceNames</code> to pass to <code>entries:list</code>:
	 * <ol>
	 *   <li>If <code>conn.hostmon.cloud.logResourceNames</code> is configured, use it directly.</li>
	 *   <li>Otherwise inspect <code>GET /v2/projects/&lt;projectId&gt;/sinks</code> once:
	 *     <ul>
	 *       <li>When the <code>_Default</code> sink is enabled (standard setup), use <code>["projects/&lt;projectId&gt;"]</code>.</li>
	 *       <li>When <code>_Default</code> is disabled (or excludes Cloud SQL) and logs are routed via a sink to a centralized
	 *           Cloud Logging bucket (e.g. <code>logging.googleapis.com/projects/&lt;log-project&gt;/locations/&lt;region&gt;/buckets/&lt;bucket&gt;</code>),
	 *           automatically discover and probe candidate Log Views on that bucket (from <code>logScopes</code>, <code>/views</code>,
	 *           and standard names <code>&lt;projectId&gt;</code>, <code>cloudsql</code>, <code>dbxtune</code>, <code>_AllLogs</code>, <code>_Default</code>).</li>
	 *     </ul>
	 *   </li>
	 * </ol>
	 */
	private List<String> resolveResourceNames(String token, boolean forceRetry)
	throws IOException
	{
		List<String> explicit = _config.getResolvedLogResourceNames();
		if (!explicit.isEmpty())
		{
			_resolvedResourceNames = explicit;
			_resolutionFailedAtMs  = 0L;
			_lastResolutionError   = null;
			return _resolvedResourceNames;
		}

		if (_resolvedResourceNames != null)
			return _resolvedResourceNames;

		long now = System.currentTimeMillis();
		if (!forceRetry && _resolutionFailedAtMs > 0L && (now - _resolutionFailedAtMs) < RESOLVE_RETRY_MS && _lastResolutionError != null)
		{
			throw new IOException(_lastResolutionError);
		}

		String projectId   = _config.getProjectId();
		String defaultRes  = "projects/" + projectId;
		String probeFilter = buildFilter(Instant.now().minusSeconds(3600));

		GcpHttpClient.Response sinksResp;
		try
		{
			sinksResp = _httpClient.get(LOGGING_API_V2_URL + "projects/" + encodePathSegment(projectId) + "/sinks", token, Duration.ofSeconds(10));
		}
		catch (IOException ex)
		{
			// Network / connectivity failure MUST NOT poison _resolvedResourceNames: keep 5-minute retry alive
			String msg = "GCP Cloud Logging connectivity check failed while reading Log Router sinks for project '" + projectId + "': " + ex.getMessage();
			recordResolutionFailure(msg, forceRetry);
			throw new IOException(msg, ex);
		}

		SinkRoutingInfo routing;
		if (sinksResp.statusCode() == 200)
		{
			routing = parseSinkRouting(sinksResp.body(), projectId);
			_cachedSinkRouting = routing;
		}
		else if (sinksResp.statusCode() == 403 || sinksResp.statusCode() == 404)
		{
			if (_cachedSinkRouting != null && (_cachedSinkRouting.defaultSinkDisabled || _cachedSinkRouting.defaultSinkExcludesPostgres))
			{
				// Keep previously discovered sink routing rather than falling back to a disabled '_Default' bucket
				routing = _cachedSinkRouting;
			}
			else
			{
				// Minimal custom role lacking logging.sinks.list -> verify read access on projects/<projectId> before caching it
				try
				{
					int defStatus = probeResourceName(defaultRes, probeFilter, token);
					if (defStatus == 200)
					{
						_resolvedResourceNames = Collections.singletonList(defaultRes);
						_resolutionFailedAtMs  = 0L;
						_lastResolutionError   = null;
						return _resolvedResourceNames;
					}
					String msg = "GCP Cloud Logging access check got HTTP " + defStatus + " on '" + defaultRes
						+ "' (and HTTP " + sinksResp.statusCode() + " on '/sinks'). Grant 'roles/logging.viewer' (or 'roles/logging.viewAccessor' + '"
						+ CloudConfig.PROPKEY_logResourceNames + "' for centralized log buckets).";
					recordResolutionFailure(msg, forceRetry);
					throw new IOException(msg);
				}
				catch (IOException probeEx)
				{
					if (_lastResolutionError != null && _lastResolutionError.equals(probeEx.getMessage()))
						throw probeEx;
					String msg = "GCP Cloud Logging connectivity check failed on '" + defaultRes + "': " + probeEx.getMessage();
					recordResolutionFailure(msg, forceRetry);
					throw new IOException(msg, probeEx);
				}
			}
		}
		else
		{
			// Transient HTTP error (e.g. 401/429/500/503) -> keep 5-minute retry alive without caching fallback
			String msg = "GCP Cloud Logging '/v2/projects/" + projectId + "/sinks' returned HTTP " + sinksResp.statusCode() + ": " + sinksResp.body();
			recordResolutionFailure(msg, forceRetry);
			throw new IOException(msg);
		}

		if (!routing.defaultSinkDisabled && !routing.defaultSinkExcludesPostgres)
		{
			_resolvedResourceNames = Collections.singletonList(defaultRes);
			_resolutionFailedAtMs  = 0L;
			_lastResolutionError   = null;
			return _resolvedResourceNames;
		}

		// _Default sink does not store postgres.log locally -> gather candidate Log Views from logScopes and routed sinks
		Set<String> candidates = new LinkedHashSet<>();

		GcpHttpClient.Response scopesResp = sendGetOptional(LOGGING_API_V2_URL + "projects/" + encodePathSegment(projectId) + "/locations/global/logScopes", token);
		if (scopesResp != null && scopesResp.statusCode() == 200)
		{
			candidates.addAll(parseCustomLogScopeResources(scopesResp.body(), projectId));
		}

		for (String dest : routing.routedDestinations)
		{
			List<String> listedViews = Collections.emptyList();
			if (dest.contains("/buckets/"))
			{
				GcpHttpClient.Response viewsResp = sendGetOptional(LOGGING_API_V2_URL + dest + "/views", token);
				if (viewsResp != null && viewsResp.statusCode() == 200)
				{
					listedViews = parseBucketViews(viewsResp.body());
				}
			}
			candidates.addAll(buildBucketViewCandidates(dest, projectId, listedViews));
		}

		if (candidates.isEmpty())
		{
			String msg = "GCP Cloud Logging '_Default' sink in project '" + projectId + "' is disabled, and no project-level Cloud Logging bucket sink was found "
				+ "(logs are likely routed by a Folder/Organization sink to a central log bucket). "
				+ "Configure '" + CloudConfig.PROPKEY_logResourceNames + "=projects/<log-project>/locations/<region>/buckets/<bucket>/views/<view>' "
				+ "and grant 'roles/logging.viewAccessor' to the Service Account on that view.";
			recordResolutionFailure(msg, forceRetry);
			throw new IOException(msg);
		}

		int lastStatus = 0;
		try
		{
			for (String candidate : candidates)
			{
				int status = probeResourceName(candidate, probeFilter, token);
				if (status == 200)
				{
					_resolvedResourceNames = Collections.singletonList(candidate);
					_resolutionFailedAtMs  = 0L;
					_lastResolutionError   = null;
					_logger.info("GCP Cloud Logging: '_Default' sink in project '" + projectId + "' is disabled; auto-detected routed Log View '"
						+ candidate + "' (via sink " + routing.sinkNames + ") for '" + _config.getGcpDatabaseId() + "'.");
					return _resolvedResourceNames;
				}
				lastStatus = status;
			}
		}
		catch (IOException ex)
		{
			String msg = "GCP Cloud Logging connectivity error while probing Log Views " + candidates + ": " + ex.getMessage();
			recordResolutionFailure(msg, forceRetry);
			throw new IOException(msg, ex);
		}

		String primaryBucket = routing.routedDestinations.isEmpty() ? "<central-bucket>" : routing.routedDestinations.get(0);
		String statusDetail  = (lastStatus == 403) ? (lastStatus + " (PERMISSION_DENIED)") : String.valueOf(lastStatus);
		String msg = "GCP Cloud Logging '_Default' sink in project '" + projectId + "' is disabled; logs are routed via sink "
			+ routing.sinkNames + " to '" + primaryBucket + "', but this Service Account got HTTP " + statusDetail
			+ " when probing Log Views " + candidates + ". "
			+ "Fix: grant 'roles/logging.viewAccessor' to the collector's Service Account on a Log View in '" + primaryBucket + "' "
			+ "(e.g. 'views/cloudsql', 'views/" + projectId + "', or 'views/_AllLogs' — auto-detected with no config changes!), "
			+ "or if using a custom view name, also set '" + CloudConfig.PROPKEY_logResourceNames + "=" + primaryBucket + "/views/<VIEW_NAME>'.";
		recordResolutionFailure(msg, forceRetry);
		throw new IOException(msg);
	}

	private void recordResolutionFailure(String msg, boolean fromTestConnection)
	{
		boolean firstOrExpired = (_resolutionFailedAtMs == 0L) || ((System.currentTimeMillis() - _resolutionFailedAtMs) >= RESOLVE_RETRY_MS);
		_resolutionFailedAtMs = System.currentTimeMillis();
		_lastResolutionError  = msg;
		if (!fromTestConnection && firstOrExpired)
		{
			_logger.warn(msg + " (Will re-check automatically every " + (RESOLVE_RETRY_MS / 60_000L) + " minutes.)");
		}
	}

	/** Package-private helper for unit tests to simulate the 5-minute cooldown expiring without sleeping. */
	void expireResolutionCooldownForTest()
	{
		if (_resolutionFailedAtMs > 0L)
			_resolutionFailedAtMs = System.currentTimeMillis() - RESOLVE_RETRY_MS - 1000L;
	}

	/** Package-private getter for unit tests to inspect cached resourceNames state. */
	List<String> getResolvedResourceNamesForTest()
	{
		return _resolvedResourceNames;
	}

	private GcpHttpClient.Response sendGetOptional(String url, String token)
	{
		try
		{
			return _httpClient.get(url, token, Duration.ofSeconds(10));
		}
		catch (Exception ex)
		{
			if (_logger.isDebugEnabled())
				_logger.debug("Optional GCP Cloud Logging metadata GET '" + url + "' failed: " + ex.getMessage());
			return null;
		}
	}

	private int probeResourceName(String resourceName, String filter, String token)
	throws IOException
	{
		ObjectNode reqJson = MAPPER.createObjectNode();
		reqJson.putArray("resourceNames").add(resourceName);
		reqJson.put("filter", filter);
		reqJson.put("orderBy", "timestamp desc");
		reqJson.put("pageSize", 1);

		GcpHttpClient.Response resp = _httpClient.postJson(
			LOGGING_ENTRIES_URL, token, MAPPER.writeValueAsString(reqJson), Duration.ofSeconds(10));
		return resp.statusCode();
	}

	private static String encodePathSegment(String s)
	{
		return URLEncoder.encode(s != null ? s : "", StandardCharsets.UTF_8);
	}

	/** Package-private holder &amp; parsers for unit testing Log Router sink / view discovery */
	static class SinkRoutingInfo
	{
		boolean      defaultSinkDisabled         = false;
		boolean      defaultSinkExcludesPostgres = false;
		List<String> sinkNames                   = new ArrayList<>();
		List<String> routedDestinations          = new ArrayList<>();
	}

	static SinkRoutingInfo parseSinkRouting(String sinksJson, String sourceProjectId)
	{
		SinkRoutingInfo info = new SinkRoutingInfo();
		if (StringUtil.isNullOrBlank(sinksJson))
			return info;

		try
		{
			JsonNode root  = MAPPER.readTree(sinksJson);
			JsonNode sinks = root.path("sinks");
			if (!sinks.isArray())
				return info;

			String localDefaultBucket = "projects/" + sourceProjectId + "/locations/global/buckets/_Default";

			for (JsonNode sink : sinks)
			{
				String  name     = sink.path("name").asText("");
				boolean disabled = sink.path("disabled").asBoolean(false);
				String  dest     = sink.path("destination").asText("");

				if ("_Default".equals(name))
				{
					info.defaultSinkDisabled = disabled;
					for (JsonNode excl : sink.path("exclusions"))
					{
						if (excl.path("disabled").asBoolean(false))
							continue;
						String exFilter = excl.path("filter").asText("").toLowerCase();
						if (exFilter.contains("cloudsql_database") || exFilter.contains("postgres.log") || exFilter.contains("sqlserver.err"))
							info.defaultSinkExcludesPostgres = true;
					}
					continue;
				}

				if ("_Required".equals(name) || disabled)
					continue;

				if (dest.startsWith("logging.googleapis.com/"))
				{
					String stripped = dest.substring("logging.googleapis.com/".length()).trim();
					if (!stripped.isEmpty() && !localDefaultBucket.equals(stripped) && !info.routedDestinations.contains(stripped))
					{
						info.sinkNames.add(name);
						info.routedDestinations.add(stripped);
					}
				}
			}
		}
		catch (Exception ex)
		{
			if (_logger.isDebugEnabled())
				_logger.debug("Failed parsing GCP Logging sinks JSON: " + ex.getMessage());
		}
		return info;
	}

	static List<String> parseCustomLogScopeResources(String logScopesJson, String sourceProjectId)
	{
		List<String> list = new ArrayList<>();
		if (StringUtil.isNullOrBlank(logScopesJson))
			return list;

		String defaultProj = "projects/" + sourceProjectId;
		try
		{
			JsonNode root = MAPPER.readTree(logScopesJson);
			for (JsonNode scope : root.path("logScopes"))
			{
				for (JsonNode rn : scope.path("resourceNames"))
				{
					String val = rn.asText("").trim();
					if (!val.isEmpty() && !defaultProj.equals(val) && !list.contains(val))
						list.add(val);
				}
			}
		}
		catch (Exception ignore) {}
		return list;
	}

	static List<String> parseBucketViews(String viewsJson)
	{
		List<String> list = new ArrayList<>();
		if (StringUtil.isNullOrBlank(viewsJson))
			return list;

		try
		{
			JsonNode root = MAPPER.readTree(viewsJson);
			for (JsonNode v : root.path("views"))
			{
				String name = v.path("name").asText("").trim();
				if (!name.isEmpty())
					list.add(name);
			}
		}
		catch (Exception ignore) {}
		return list;
	}

	static List<String> buildBucketViewCandidates(String dest, String sourceProjectId, List<String> listedViews)
	{
		Set<String> ordered = new LinkedHashSet<>();
		if (StringUtil.isNullOrBlank(dest))
			return Collections.emptyList();

		if (dest.contains("/views/"))
		{
			ordered.add(dest);
			return new ArrayList<>(ordered);
		}

		if (dest.contains("/buckets/"))
		{
			// Preferred view names first (least-privilege Cloud SQL / DbxTune / per-project views, then _AllLogs / _Default)
			String[] preferredIds = new String[] { sourceProjectId, "cloudsql", "dbxtune", "_AllLogs", "_Default" };

			if (listedViews != null && !listedViews.isEmpty())
			{
				for (String pref : preferredIds)
				{
					String full = dest + "/views/" + pref;
					if (listedViews.contains(full))
						ordered.add(full);
				}
				ordered.addAll(listedViews);
			}

			// Always include standard candidate view names too (in case logging.views.list returned 403 because IAM is view-scoped)
			for (String pref : preferredIds)
			{
				if (StringUtil.hasValue(pref))
					ordered.add(dest + "/views/" + pref);
			}

			// Fallback: destination project container itself (works if the SA has roles/logging.viewer + view access at project level)
			if (dest.startsWith("projects/"))
			{
				int secondSlash = dest.indexOf('/', "projects/".length());
				if (secondSlash > 0)
					ordered.add(dest.substring(0, secondSlash));
			}
		}
		else
		{
			ordered.add(dest);
		}

		return new ArrayList<>(ordered);
	}

	/** The newest receiveTimestamp read so far (package-private: for the test) */
	Instant getWatermark()
	{
		return _watermarkInstant;
	}

	/**
	 * Interactive diagnostic check used by <code>gcpconntest</code>:
	 * <ol>
	 *   <li>Fetches the latest <code>maxRecords</code> entries from <code>cloudsql.googleapis.com/postgres.log</code>
	 *       (waiting briefly if <code>expectedMarker</code> was just emitted over JDBC).</li>
	 *   <li>If 0 entries are found in the last 1 hour, progressively expands the search window (24h -&gt; 7d -&gt; 30d).</li>
	 *   <li>If still 0 entries (or on error), inspects Log Router sinks, instance <code>logName</code>s, project <code>database_id</code>s,
	 *       and raw project logs to explain why no records are arriving.</li>
	 * </ol>
	 *
	 * @return <code>true</code> if Cloud Logging API access succeeded (even if the instance genuinely has 0 log lines),
	 *         <code>false</code> on authentication / permission / routing error.
	 */
	public boolean diagnoseErrorLog(int maxRecords, String expectedMarker, String dbmsLogMinMessages, PrintStream out)
	{
		if (maxRecords <= 0)
			maxRecords = 10;

		out.println("--------------------------------------------------------------------------");
		out.println(" GCP Cloud Logging Diagnostics (CmErrorLog)");
		out.println("--------------------------------------------------------------------------");

		String token;
		try
		{
			token = _credentialsHelper.getAccessToken();
		}
		catch (Exception ex)
		{
			out.println("ERROR: Failed to obtain GCP OAuth2 access token: " + ex.getMessage());
			return false;
		}

		List<String> resourceNames;
		try
		{
			resourceNames = resolveResourceNames(token, true);
		}
		catch (IOException ex)
		{
			out.println("ERROR: " + ex.getMessage());
			printSinkAndRoutingDiagnostics(token, out);
			return false;
		}

		out.println("Target Database ID: " + _config.getGcpDatabaseId());
		out.println("Log Resource Names: " + resourceNames);
		out.println("Expected Log Name:  projects/" + _config.getProjectId() + "/logs/cloudsql.googleapis.com%2Fpostgres.log");

		Duration[] windows     = new Duration[] { Duration.ofHours(1), Duration.ofHours(24), Duration.ofDays(7), Duration.ofDays(30) };
		String[]   windowNames = new String[]   { "1 hour",            "24 hours",           "7 days",           "30 days"           };

		List<CloudLogEntry> foundEntries = Collections.emptyList();
		String              foundWindow  = null;

		try
		{
			// 1. Check last 1 hour first (with brief retries if a JDBC marker was just emitted and hasn't landed yet)
			int maxMarkerAttempts = StringUtil.hasValue(expectedMarker) ? 4 : 1;
			for (int attempt = 1; attempt <= maxMarkerAttempts; attempt++)
			{
				Instant since = Instant.now().minus(windows[0]);
				foundEntries  = fetchRecentLogEntries(token, resourceNames, buildFilter(since), maxRecords);
				if (containsMarker(foundEntries, expectedMarker) || attempt == maxMarkerAttempts)
				{
					if (!foundEntries.isEmpty())
						foundWindow = windowNames[0];
					break;
				}

				if (attempt == 1)
					out.println("Waiting briefly for JDBC test marker '" + expectedMarker + "' to be ingested into Cloud Logging...");
				try { Thread.sleep(3000L); }
				catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
			}

			// 2. If 0 entries in last 1 hour -> expand search window progressively (24h -> 7d -> 30d)
			if (foundEntries.isEmpty())
			{
				for (int w = 1; w < windows.length; w++)
				{
					out.println("No entries in last " + windowNames[w - 1] + " -> expanding search window to last " + windowNames[w] + "...");
					Instant since = Instant.now().minus(windows[w]);
					foundEntries  = fetchRecentLogEntries(token, resourceNames, buildFilter(since), maxRecords);
					if (!foundEntries.isEmpty())
					{
						foundWindow = windowNames[w];
						break;
					}
				}
			}
		}
		catch (IOException ex)
		{
			out.println("ERROR querying Cloud Logging: " + ex.getMessage());
			printSinkAndRoutingDiagnostics(token, out);
			return false;
		}

		// 3. Print fetched records if any were found
		if (!foundEntries.isEmpty())
		{
			boolean markerSeen = containsMarker(foundEntries, expectedMarker);
			out.println("");
			out.println("Found " + foundEntries.size() + " Postgres log record(s) (search window: last " + foundWindow
				+ (StringUtil.hasValue(expectedMarker) ? ", JDBC test marker seen: " + (markerSeen ? "YES" : "NO (may still be ingesting or filtered)") : "")
				+ "):");

			int idx = 0;
			for (CloudLogEntry e : foundEntries)
			{
				idx++;
				String msg = e.getMessage() != null ? e.getMessage().replace('\n', ' ').replace('\r', ' ') : "";
				if (msg.length() > 160)
					msg = msg.substring(0, 157) + "...";
				out.println(String.format("  [%d] %s | %-7s | %-5s | db=%s user=%s | %s",
					idx,
					e.getLogTime(),
					e.getErrorSeverity(),
					e.getSqlStateCode(),
					e.getDatabaseName() != null ? e.getDatabaseName() : "-",
					e.getUserName()     != null ? e.getUserName()     : "-",
					msg));
			}

			if (!"1 hour".equals(foundWindow))
			{
				out.println("");
				out.println("NOTE: No log entries occurred in the last 1 hour (newest entry above is from window '" + foundWindow + "').");
				out.println("      Note that CmErrorLog starts tailing from (now - 60s), so quiet servers show 0 rows until new log events occur.");
				if (StringUtil.hasValue(expectedMarker) && !markerSeen)
				{
					printWhyMarkerMissingHint(dbmsLogMinMessages, out);
				}
			}
			else if (StringUtil.hasValue(expectedMarker) && !markerSeen)
			{
				out.println("");
				printWhyMarkerMissingHint(dbmsLogMinMessages, out);
			}
			return true;
		}

		// 4. Still 0 records across 30 days -> investigate WHY!
		out.println("");
		out.println("WARNING: 0 Postgres errorlog records found even in the last 30 days! Running root-cause checks...");
		runZeroRecordsDiagnostics(token, resourceNames, dbmsLogMinMessages, out);
		return true;
	}

	private static boolean containsMarker(List<CloudLogEntry> entries, String marker)
	{
		if (StringUtil.isNullOrBlank(marker) || entries == null)
			return false;
		for (CloudLogEntry e : entries)
		{
			if (e.getMessage() != null && e.getMessage().contains(marker))
				return true;
		}
		return false;
	}

	private void printWhyMarkerMissingHint(String dbmsLogMinMessages, PrintStream out)
	{
		out.println("NOTE: The freshly emitted JDBC marker was not seen yet in 'postgres.log'. Possible reasons:");
		out.println("  - GCP Cloud Logging ingestion lag (occasionally 10-30s on busy regions).");
		if (StringUtil.hasValue(dbmsLogMinMessages))
			out.println("  - PostgreSQL log_min_messages='" + dbmsLogMinMessages + "' (if set to 'fatal'/'panic', LOG/WARNING messages are suppressed).");
		out.println("  - A Log Router exclusion filter may drop WARNING/INFO entries, or JDBC '-S' points to a different instance than '-s " + _config.getGcpDatabaseId() + "'.");
	}

	/**
	 * Fetch up to <code>maxRecords</code> newest entries matching <code>filter</code> (returned in chronological oldest-to-newest order),
	 * following <code>nextPageToken</code> when Cloud Logging returns empty intermediate scan pages, without mutating live tail watermarks.
	 */
	private List<CloudLogEntry> fetchRecentLogEntries(String token, List<String> resourceNames, String filter, int maxRecords)
	throws IOException
	{
		List<JsonNode> rawNewestFirst = new ArrayList<>();
		String pageToken = null;
		int    pages     = 0;
		int    fetchSize = Math.max(maxRecords * 2, 20); // extra room for DETAIL/STATEMENT continuation lines

		do
		{
			ObjectNode reqJson = MAPPER.createObjectNode();
			ArrayNode resNames = reqJson.putArray("resourceNames");
			for (String rn : resourceNames)
				resNames.add(rn);
			reqJson.put("filter", filter);
			reqJson.put("orderBy", "timestamp desc");
			reqJson.put("pageSize", fetchSize);
			if (StringUtil.hasValue(pageToken))
				reqJson.put("pageToken", pageToken);

			GcpHttpClient.Response resp = _httpClient.postJson(
				LOGGING_ENTRIES_URL, token, MAPPER.writeValueAsString(reqJson), Duration.ofSeconds(15));

			if (resp.statusCode() != 200)
			{
				throw new IOException("HTTP " + resp.statusCode() + " for resourceNames=" + resourceNames + ": " + resp.body());
			}

			JsonNode root    = MAPPER.readTree(resp.body());
			JsonNode entries = root.path("entries");
			if (entries.isArray())
			{
				for (JsonNode item : entries)
					rawNewestFirst.add(item);
			}
			pageToken = root.path("nextPageToken").asText("");
			pages++;
		}
		while (StringUtil.hasValue(pageToken) && pages < 10 && rawNewestFirst.size() < fetchSize);

		if (rawNewestFirst.isEmpty())
			return Collections.emptyList();

		// Reverse into chronological order so DETAIL / STATEMENT continuation records merge into their parent entry
		List<JsonNode> chronological = new ArrayList<>(rawNewestFirst);
		Collections.reverse(chronological);

		List<CloudLogEntry> parsed = parseEntryNodesStateless(chronological);
		if (parsed.size() > maxRecords)
			return new ArrayList<>(parsed.subList(parsed.size() - maxRecords, parsed.size()));
		return parsed;
	}

	private List<CloudLogEntry> parseEntryNodesStateless(List<JsonNode> chronologicalNodes)
	{
		List<CloudLogEntry> result = new ArrayList<>();
		CloudLogEntry lastPrimaryEntry = null;
		long rowId = 0L;

		for (JsonNode item : chronologicalNodes)
		{
			String receiveIso   = item.path("receiveTimestamp").asText("");
			String timestampIso = item.path("timestamp").asText("");
			if (StringUtil.isNullOrBlank(timestampIso))
				timestampIso = receiveIso;

			Timestamp logTime = null;
			if (StringUtil.hasValue(timestampIso))
			{
				try { logTime = Timestamp.from(Instant.parse(timestampIso)); }
				catch (Exception ignore) {}
			}
			if (logTime == null)
				logTime = new Timestamp(System.currentTimeMillis());

			String insertId      = item.path("insertId").asText("");
			String cloudSeverity = item.path("severity").asText("INFO");
			String textPayload   = item.path("textPayload").asText("");
			if (StringUtil.isNullOrBlank(textPayload) && item.has("jsonPayload"))
			{
				JsonNode jp = item.get("jsonPayload");
				textPayload = jp.path("message").asText(jp.toString());
			}

			if (isSqlServerLog())
			{
				List<CloudLogEntry> sqlSrvEntries = parseSqlServerLogPayload(textPayload, logTime, cloudSeverity, insertId);
				for (CloudLogEntry entry : sqlSrvEntries)
				{
					rowId++;
					entry.setRowId(rowId);
					result.add(entry);
				}
				continue;
			}

			CloudLogEntry parsed = parseSingleLogPayload(textPayload, logTime, cloudSeverity, insertId);
			if (parsed == null)
				continue;

			if (isContinuationSeverity(parsed.getErrorSeverity()) && lastPrimaryEntry != null
				&& sameProcess(lastPrimaryEntry.getProcessId(), parsed.getProcessId()))
			{
				attachContinuationField(lastPrimaryEntry, parsed.getErrorSeverity(), parsed.getMessage());
			}
			else
			{
				rowId++;
				parsed.setRowId(rowId);
				parsed.setLogfile(_logName);
				if (StringUtil.isNullOrBlank(parsed.getSqlStateCode()))
					parsed.setSqlStateCode(inferSqlState(parsed.getErrorSeverity(), parsed.getMessage()));
				result.add(parsed);
				lastPrimaryEntry = parsed;
			}
		}
		return result;
	}

	/**
	 * When 0 records were returned for the expected filter across 30 days, probe progressively broader filters
	 * and Log Router sinks to pinpoint why.
	 */
	private void runZeroRecordsDiagnostics(String token, List<String> resourceNames, String dbmsLogMinMessages, PrintStream out)
	{
		// Check A: Log Router sinks in the Cloud SQL project
		printSinkAndRoutingDiagnostics(token, out);

		String since7d = Instant.now().minus(Duration.ofDays(7)).toString();

		// Check B: Same database_id, WITHOUT the logName=".../postgres.log" restriction
		String instanceOnlyFilter = "resource.type=\"cloudsql_database\""
			+ " AND resource.labels.database_id=\"" + _config.getGcpDatabaseId() + "\""
			+ " AND timestamp>=\"" + since7d + "\"";
		List<JsonNode> instanceEntries = queryRawSample(token, resourceNames, instanceOnlyFilter, 20);
		if (!instanceEntries.isEmpty())
		{
			Set<String> logNames = new LinkedHashSet<>();
			for (JsonNode n : instanceEntries)
				logNames.add(n.path("logName").asText(""));
			out.println("  [Check Instance Logs] Found entries for '" + _config.getGcpDatabaseId() + "' under OTHER logName(s): " + logNames);
			out.println("                        (Expected 'projects/" + _config.getProjectId() + "/logs/" + URLEncoder.encode(_logName, StandardCharsets.UTF_8) + "'.)");
			return;
		}
		out.println("  [Check Instance Logs] 0 entries of ANY logName for database_id='" + _config.getGcpDatabaseId() + "' in last 7 days.");

		// Check C: Any cloudsql_database in resourceNames (catches wrong instance ID or wrong project ID!)
		String anyCloudSqlFilter = "resource.type=\"cloudsql_database\" AND timestamp>=\"" + since7d + "\"";
		List<JsonNode> anySqlEntries = queryRawSample(token, resourceNames, anyCloudSqlFilter, 50);
		if (!anySqlEntries.isEmpty())
		{
			Set<String> dbIds = new LinkedHashSet<>();
			for (JsonNode n : anySqlEntries)
				dbIds.add(n.path("resource").path("labels").path("database_id").asText(""));
			out.println("  [Check Database IDs]  MISMATCH! Found Cloud SQL logs in " + resourceNames + " for OTHER database_id(s): " + dbIds);
			out.println("                        Your configured database_id is '" + _config.getGcpDatabaseId() + "'. Fix '-s <project>:<instance>' to match!");
			return;
		}
		out.println("  [Check Database IDs]  0 'cloudsql_database' entries at all in " + resourceNames + " in last 7 days.");

		// Check D: Any log entry at all in resourceNames (no filter)
		List<JsonNode> anyEntries = queryRawSample(token, resourceNames, null, 10);
		if (!anyEntries.isEmpty())
		{
			Set<String> seenTypes = new LinkedHashSet<>();
			boolean onlyAudit = true;
			for (JsonNode n : anyEntries)
			{
				String ln = n.path("logName").asText("");
				String rt = n.path("resource").path("type").asText("");
				seenTypes.add(rt + " (" + ln + ")");
				if (!ln.contains("cloudaudit.googleapis.com"))
					onlyAudit = false;
			}
			out.println("  [Check Visible Logs]  This Service Account CAN see logs in " + resourceNames + ": " + seenTypes);
			if (onlyAudit)
			{
				out.println("  --> CAUSE: Only '_Required' audit logs (cloudaudit.googleapis.com) are visible here!");
				out.println("      Either '_Default' sink is disabled/filtered (routing non-audit logs to another bucket/project),");
				out.println("      or the Service Account only has access to '_Required' and lacks 'roles/logging.viewer' / 'roles/logging.viewAccessor' on the bucket storing 'postgres.log'.");
			}
		}
		else
		{
			out.println("  [Check Visible Logs]  0 log entries of ANY type are visible to this Service Account in " + resourceNames + ".");
			out.println("      Verify IAM role 'roles/logging.viewer' (or 'roles/logging.viewAccessor' for custom buckets/views).");
		}

		if (StringUtil.hasValue(dbmsLogMinMessages))
		{
			out.println("  [Check Postgres Conf] PostgreSQL log_min_messages='" + dbmsLogMinMessages + "'"
				+ (StringUtil.hasValue(_config.getLogFilter()) ? ", extra conn.hostmon.cloud.logFilter='" + _config.getLogFilter() + "'" : "") + ".");
		}
	}

	private void printSinkAndRoutingDiagnostics(String token, PrintStream out)
	{
		String projectId = _config.getProjectId();
		GcpHttpClient.Response sinksResp = sendGetOptional(LOGGING_API_V2_URL + "projects/" + encodePathSegment(projectId) + "/sinks", token);
		if (sinksResp == null)
			return;
		if (sinksResp.statusCode() != 200)
		{
			out.println("  [Check Log Sinks]     Could not read '/v2/projects/" + projectId + "/sinks' (HTTP " + sinksResp.statusCode() + ").");
			return;
		}

		try
		{
			JsonNode sinks = MAPPER.readTree(sinksResp.body()).path("sinks");
			if (!sinks.isArray() || sinks.isEmpty())
				return;

			out.println("  [Check Log Sinks]     Log Router sinks in project '" + projectId + "':");
			for (JsonNode s : sinks)
			{
				String  name     = s.path("name").asText("");
				boolean disabled = s.path("disabled").asBoolean(false);
				String  dest     = s.path("destination").asText("");
				out.println("    - sink='" + name + "', status=" + (disabled ? "DISABLED" : "ENABLED") + ", destination='" + dest + "'");
				for (JsonNode excl : s.path("exclusions"))
				{
					if (!excl.path("disabled").asBoolean(false))
						out.println("        exclusion '" + excl.path("name").asText("") + "': " + excl.path("filter").asText(""));
				}
			}
		}
		catch (Exception ignore) {}
	}

	private List<JsonNode> queryRawSample(String token, List<String> resourceNames, String filter, int pageSize)
	{
		List<JsonNode> list = new ArrayList<>();
		try
		{
			ObjectNode reqJson = MAPPER.createObjectNode();
			ArrayNode resNames = reqJson.putArray("resourceNames");
			for (String rn : resourceNames)
				resNames.add(rn);
			if (StringUtil.hasValue(filter))
				reqJson.put("filter", filter);
			reqJson.put("orderBy", "timestamp desc");
			reqJson.put("pageSize", pageSize);

			GcpHttpClient.Response resp = _httpClient.postJson(
				LOGGING_ENTRIES_URL, token, MAPPER.writeValueAsString(reqJson), Duration.ofSeconds(10));
			if (resp.statusCode() == 200)
			{
				JsonNode entries = MAPPER.readTree(resp.body()).path("entries");
				if (entries.isArray())
				{
					for (JsonNode n : entries)
						list.add(n);
				}
			}
		}
		catch (Exception ignore) {}
		return list;
	}

	private String buildFilter(Instant sinceInstant)
	{
		String projectId  = _config.getProjectId();
		String databaseId = _config.getGcpDatabaseId();
		String logName    = "projects/" + projectId + "/logs/" + URLEncoder.encode(_logName, StandardCharsets.UTF_8);

		StringBuilder sb = new StringBuilder();
		sb.append("resource.type=\"cloudsql_database\"");
		sb.append(" AND resource.labels.database_id=\"").append(databaseId).append("\"");
		sb.append(" AND logName=\"").append(logName).append("\"");
		if (sinceInstant != null)
		{
			sb.append(" AND timestamp>=\"").append(sinceInstant.toString()).append("\"");
		}
		if (StringUtil.hasValue(_config.getLogFilter()))
		{
			sb.append(" AND (").append(_config.getLogFilter()).append(")");
		}
		return sb.toString();
	}

	/**
	 * Parse a JSON response from <code>entries:list</code> into a list of {@link CloudLogEntry} objects,
	 * merging multi-line or consecutive DETAIL / HINT / CONTEXT / STATEMENT / LOCATION entries into their parent entry.
	 * Package-private for unit testing.
	 */
	public List<CloudLogEntry> parseEntriesListResponse(String jsonResponse)
	throws IOException
	{
		List<CloudLogEntry> result = new ArrayList<>();
		if (StringUtil.isNullOrBlank(jsonResponse))
			return result;

		JsonNode root = MAPPER.readTree(jsonResponse);
		JsonNode entriesNode = root.path("entries");
		if (!entriesNode.isArray() || entriesNode.isEmpty())
			return result;

		CloudLogEntry lastPrimaryEntry = null;

		for (JsonNode item : entriesNode)
		{
			// The watermark is the newest receiveTimestamp (when Cloud Logging got the entry): also for entries we already have
			String receiveIso = item.path("receiveTimestamp").asText("");
			if (StringUtil.hasValue(receiveIso))
			{
				try
				{
					Instant received = Instant.parse(receiveIso);
					if (_watermarkInstant == null || received.isAfter(_watermarkInstant))
						_watermarkInstant = received;
				}
				catch (Exception ignore) {}
			}

			// Already read (the overlap of the previous read)
			String insertId = item.path("insertId").asText("");
			if (StringUtil.hasValue(insertId) && _recentInsertIds.contains(insertId))
				continue;

			String timestampIso = item.path("timestamp").asText("");
			if (StringUtil.isNullOrBlank(timestampIso))
				timestampIso = receiveIso;

			Timestamp logTime = null;
			if (StringUtil.hasValue(timestampIso))
			{
				try { logTime = Timestamp.from(Instant.parse(timestampIso)); }
				catch (Exception ignore) {}
			}
			if (logTime == null)
				logTime = new Timestamp(System.currentTimeMillis());

			if (StringUtil.hasValue(insertId))
			{
				_recentInsertIds.add(insertId);
				if (_recentInsertIds.size() > MAX_REMEMBERED_IDS)
				{
					// Evict oldest insertId
					String oldest = _recentInsertIds.iterator().next();
					_recentInsertIds.remove(oldest);
				}
			}

			String cloudSeverity = item.path("severity").asText("INFO");
			String textPayload   = item.path("textPayload").asText("");
			if (StringUtil.isNullOrBlank(textPayload) && item.has("jsonPayload"))
			{
				JsonNode jp = item.get("jsonPayload");
				textPayload = jp.path("message").asText(jp.toString());
			}

			if (isSqlServerLog())
			{
				List<CloudLogEntry> sqlSrvEntries = parseSqlServerLogPayload(textPayload, logTime, cloudSeverity, insertId);
				for (CloudLogEntry entry : sqlSrvEntries)
				{
					_syntheticRowId++;
					entry.setRowId(_syntheticRowId);
					result.add(entry);
				}
				continue;
			}

			CloudLogEntry parsed = parseSingleLogPayload(textPayload, logTime, cloudSeverity, insertId);
			if (parsed == null)
				continue;

			// If this entry is a standalone continuation record (DETAIL, HINT, CONTEXT, STATEMENT, QUERY, LOCATION)
			// from the same process_id right after lastPrimaryEntry, attach it to lastPrimaryEntry!
			if (isContinuationSeverity(parsed.getErrorSeverity()) && lastPrimaryEntry != null
				&& sameProcess(lastPrimaryEntry.getProcessId(), parsed.getProcessId()))
			{
				attachContinuationField(lastPrimaryEntry, parsed.getErrorSeverity(), parsed.getMessage());
			}
			else
			{
				_syntheticRowId++;
				parsed.setRowId(_syntheticRowId);
				parsed.setLogfile(_logName);
				if (StringUtil.isNullOrBlank(parsed.getSqlStateCode()))
				{
					parsed.setSqlStateCode(inferSqlState(parsed.getErrorSeverity(), parsed.getMessage()));
				}
				result.add(parsed);
				lastPrimaryEntry = parsed;
			}
		}

		return result;
	}

	/**
	 * Parse a Cloud SQL for SQL Server errorlog <code>textPayload</code>
	 * (<code>cloudsql.googleapis.com/sqlserver.err</code>) into one {@link CloudLogEntry} per line,
	 * preserving <code>LogDate</code>, <code>ProcessInfo</code>, and <code>Text</code> so SQL Server
	 * <code>CmErrorLog</code> alarms (including two-line <code>Error: ###, Severity: ###</code> pairs)
	 * work identically to <code>xp_readerrorlog</code>.
	 */
	public static List<CloudLogEntry> parseSqlServerLogPayload(String textPayload, Timestamp fallbackLogTime, String fallbackSeverity, String insertId)
	{
		List<CloudLogEntry> entries = new ArrayList<>();
		if (StringUtil.isNullOrBlank(textPayload))
			return entries;

		String normalizedSeverity = normalizeCloudSeverity(fallbackSeverity);
		Timestamp lastLogTime     = fallbackLogTime != null ? fallbackLogTime : new Timestamp(System.currentTimeMillis());
		String    lastProcessInfo = "Server";

		String[] lines = textPayload.split("\\r?\\n");
		for (String rawLine : lines)
		{
			String line = rawLine.stripTrailing();
			if (line.isEmpty())
				continue;

			Timestamp lineTime    = lastLogTime;
			String    processInfo = lastProcessInfo;
			String    text        = line;

			Matcher m = SQLSERVER_ERRLOG_LINE_PATTERN.matcher(line);
			if (m.matches())
			{
				String tsStr = m.group(1).trim();
				try
				{
					lineTime = Timestamp.valueOf(tsStr);
				}
				catch (IllegalArgumentException ignore)
				{
					lineTime = lastLogTime;
				}
				processInfo = m.group(2).trim();
				text        = m.group(3);

				lastLogTime     = lineTime;
				lastProcessInfo = processInfo;
			}

			CloudLogEntry entry = new CloudLogEntry();
			entry.setInsertId(insertId);
			entry.setLogTime(lineTime);
			entry.setProcessInfo(processInfo);
			entry.setBackendType(processInfo);
			entry.setMessage(text);
			entry.setErrorSeverity(normalizedSeverity);
			entry.setLogfile(LOG_NAME_SQLSERVER);
			entries.add(entry);
		}

		return entries;
	}

	/**
	 * Parse a single <code>textPayload</code> (which may itself contain embedded newlines with
	 * <code>DETAIL:</code>, <code>HINT:</code>, <code>CONTEXT:</code>, <code>STATEMENT:</code>, or <code>plan:</code>).
	 */
	public static CloudLogEntry parseSingleLogPayload(String textPayload, Timestamp fallbackLogTime, String fallbackSeverity, String insertId)
	{
		if (StringUtil.isNullOrBlank(textPayload))
			return null;

		CloudLogEntry entry = new CloudLogEntry();
		entry.setInsertId(insertId);
		entry.setLogTime(fallbackLogTime);

		String trimmed = textPayload.stripTrailing();

		Matcher m = CLOUDSQL_PREFIX_PATTERN.matcher(trimmed);
		String body;
		if (m.matches())
		{
			String pidStr     = m.group(2);
			String lineNumStr = m.group(3);
			String dbName     = m.group(5);
			String userName   = m.group(6);
			String appName    = m.group(7);
			String clientHost = m.group(8);
			String severity   = m.group(9);
			body              = m.group(10);

			if (StringUtil.hasValue(pidStr))
			{
				Integer pid = StringUtil.parseInt(pidStr, 0);
				entry.setProcessId(pid);
				entry.setSessionId("cloudsql-" + pidStr);
			}
			if (StringUtil.hasValue(lineNumStr))
			{
				entry.setSessionLineNum(StringUtil.parseLong(lineNumStr, 1L));
			}
			if (StringUtil.hasValue(dbName) && !"[unknown]".equals(dbName))
				entry.setDatabaseName(dbName);
			if (StringUtil.hasValue(userName) && !"[unknown]".equals(userName))
				entry.setUserName(userName);
			if (StringUtil.hasValue(appName) && !"[unknown]".equals(appName))
				entry.setApplicationName(appName);
			if (StringUtil.hasValue(clientHost) && !"[unknown]".equals(clientHost))
				entry.setConnectionFrom(clientHost);

			entry.setErrorSeverity( severity );
		}
		else
		{
			Matcher sm = SIMPLE_SEVERITY_PATTERN.matcher(trimmed);
			if (sm.matches())
			{
				entry.setErrorSeverity(sm.group(1));
				body = sm.group(2);
			}
			else
			{
				entry.setErrorSeverity(normalizeCloudSeverity(fallbackSeverity));
				body = trimmed;
			}
		}

		// Check if body starts with a verbose 5-character SQLSTATE code (e.g. "23505: duplicate key...")
		Matcher vm = VERBOSE_SQLSTATE_PATTERN.matcher(body);
		if (vm.matches())
		{
			entry.setSqlStateCode(vm.group(1));
			body = vm.group(2);
		}

		// Split multi-line body if it contains embedded DETAIL: / HINT: / CONTEXT: / STATEMENT: / QUERY: / LOCATION: lines
		splitEmbeddedSections(entry, body);

		return entry;
	}

	/**
	 * Splits a multi-line message body that may contain embedded PostgreSQL secondary lines
	 * (<code>DETAIL:</code>, <code>HINT:</code>, <code>CONTEXT:</code>, <code>STATEMENT:</code>, <code>QUERY:</code>, <code>LOCATION:</code>)
	 * while keeping multi-line <code>auto_explain</code> plans intact inside <code>message</code>.
	 */
	private static void splitEmbeddedSections(CloudLogEntry entry, String body)
	{
		if (body == null)
		{
			entry.setMessage("");
			return;
		}

		// Fast path: single-line message
		if (body.indexOf('\n') < 0)
		{
			entry.setMessage(body.trim());
			return;
		}

		String[] lines = body.split("\\r?\\n");
		StringBuilder currentBuf = new StringBuilder();
		String currentSection = "MESSAGE";
		boolean insideAutoExplainPlan = body.startsWith("duration:") && body.contains("plan:");

		for (int i = 0; i < lines.length; i++)
		{
			String line = lines[i];

			// Strip optional repeated Cloud SQL prefix on secondary lines
			String cleanLine = line;
			Matcher pm = CLOUDSQL_PREFIX_PATTERN.matcher(line);
			String sectionKeyword = null;
			String sectionRest    = null;

			if (pm.matches() && isContinuationSeverity(pm.group(9)))
			{
				sectionKeyword = pm.group(9);
				sectionRest    = pm.group(10);
			}
			else
			{
				String ltrim = line.stripLeading();
				Matcher sm = SIMPLE_SEVERITY_PATTERN.matcher(ltrim);
				if (sm.matches() && isContinuationSeverity(sm.group(1)))
				{
					sectionKeyword = sm.group(1);
					sectionRest    = sm.group(2);
				}
			}

			// Do not split inside an auto_explain plan block unless it is a genuine STATEMENT:/CONTEXT:/LOCATION: footer
			if (sectionKeyword != null && (!insideAutoExplainPlan || "STATEMENT".equals(sectionKeyword) || "CONTEXT".equals(sectionKeyword) || "LOCATION".equals(sectionKeyword)))
			{
				saveSection(entry, currentSection, currentBuf.toString().stripTrailing());
				currentBuf.setLength(0);
				currentSection = sectionKeyword;
				currentBuf.append(sectionRest != null ? sectionRest : "");
			}
			else
			{
				if (currentBuf.length() > 0)
					currentBuf.append("\n");
				currentBuf.append(cleanLine);
			}
		}

		saveSection(entry, currentSection, currentBuf.toString().stripTrailing());
	}

	private static void saveSection(CloudLogEntry entry, String section, String content)
	{
		if ("MESSAGE".equals(section))
			entry.setMessage(content);
		else
			attachContinuationField(entry, section, content);
	}

	private static void attachContinuationField(CloudLogEntry entry, String section, String content)
	{
		if (StringUtil.isNullOrBlank(content))
			return;

		switch (section.toUpperCase())
		{
			case "DETAIL":
				entry.setDetail(appendText(entry.getDetail(), content));
				break;
			case "HINT":
				entry.setHint(appendText(entry.getHint(), content));
				break;
			case "CONTEXT":
				entry.setContext(appendText(entry.getContext(), content));
				break;
			case "STATEMENT":
				entry.setQuery(appendText(entry.getQuery(), content));
				break;
			case "QUERY":
				entry.setInternalQuery(appendText(entry.getInternalQuery(), content));
				break;
			case "LOCATION":
				entry.setLocation(appendText(entry.getLocation(), content));
				break;
		}
	}

	private static String appendText(String existing, String add)
	{
		if (StringUtil.isNullOrBlank(existing))
			return add;
		return existing + "\n" + add;
	}

	private static boolean isContinuationSeverity(String sev)
	{
		if (sev == null)
			return false;
		switch (sev.toUpperCase())
		{
			case "DETAIL":
			case "HINT":
			case "CONTEXT":
			case "STATEMENT":
			case "QUERY":
			case "LOCATION":
				return true;
			default:
				return false;
		}
	}

	private static boolean sameProcess(Integer pid1, Integer pid2)
	{
		if (pid1 == null && pid2 == null)
			return true;
		if (pid1 != null && pid2 != null)
			return pid1.equals(pid2);
		return false;
	}

	private static String normalizeCloudSeverity(String cloudSev)
	{
		if (StringUtil.isNullOrBlank(cloudSev))
			return "LOG";
		switch (cloudSev.toUpperCase())
		{
			case "EMERGENCY":
			case "ALERT":
				return "PANIC";
			case "CRITICAL":
				return "FATAL";
			case "ERROR":
				return "ERROR";
			case "WARNING":
				return "WARNING";
			case "NOTICE":
				return "NOTICE";
			case "DEBUG":
				return "DEBUG1";
			case "INFO":
			case "DEFAULT":
			default:
				return "LOG";
		}
	}

	/**
	 * Best-effort SQLSTATE inference when <code>log_error_verbosity</code> is <code>default</code>
	 * instead of <code>verbose</code>.
	 */
	public static String inferSqlState(String severity, String message)
	{
		if (StringUtil.isNullOrBlank(message))
			return "00000";

		String msg = message.toLowerCase();

		// Integrity Constraint Violations (Class 23)
		if (msg.contains("duplicate key value violates unique constraint")) return "23505";
		if (msg.contains("violates foreign key constraint"))                return "23503";
		if (msg.contains("violates not-null constraint"))                   return "23502";
		if (msg.contains("violates check constraint"))                      return "23514";
		if (msg.contains("violates exclusion constraint"))                  return "23P01";

		// Transaction Rollback / Deadlock / Serialization (Class 40)
		if (msg.contains("deadlock detected"))                              return "40P01";
		if (msg.contains("could not serialize access"))                     return "40001";

		// Operator Intervention / Timeouts / Shutdown (Class 57 & 55 & 25)
		if (msg.contains("canceling statement due to statement timeout"))   return "57014";
		if (msg.contains("canceling statement due to user request"))        return "57014";
		if (msg.contains("canceling statement due to lock timeout"))        return "55P03";
		if (msg.contains("could not obtain lock on row") || msg.contains("could not obtain lock on relation")) return "55P03";
		if (msg.contains("idle-in-transaction timeout"))                    return "25P03";
		if (msg.contains("idle_session_timeout"))                           return "57P05";
		if (msg.contains("terminating connection due to administrator command")) return "57P01";
		if (msg.contains("the database system is starting up") || msg.contains("the database system is in recovery mode") || msg.contains("the database system is shutting down")) return "57P03";

		// Insufficient Resources (Class 53)
		if (msg.contains("out of memory"))                                  return "53200";
		if (msg.contains("too many clients already") || msg.contains("remaining connection slots are reserved")) return "53300";
		if (msg.contains("no space left on device") || msg.contains("could not extend file")) return "53100";
		if (msg.contains("temporary file size exceeds temp_file_limit"))    return "53400";

		// Invalid Authorization (Class 28)
		if (msg.contains("password authentication failed") || msg.contains("no pg_hba.conf entry")) return "28P01";
		if (msg.contains("role \"") && msg.contains("\" does not exist"))   return "28000";

		// Syntax Error or Access Rule Violation (Class 42)
		if (msg.contains("permission denied for"))                          return "42501";
		if (msg.contains("syntax error at or near"))                        return "42601";
		if (msg.contains("relation \"") && msg.contains("\" does not exist")) return "42P01";
		if (msg.contains("column \"") && msg.contains("\" does not exist")) return "42703";
		if (msg.contains("function ") && msg.contains(" does not exist"))   return "42883";
		if (msg.contains("already exists"))                                 return "42P07";

		// Data Exception (Class 22)
		if (msg.contains("division by zero"))                               return "22012";
		if (msg.contains("invalid input syntax for"))                       return "22P02";
		if (msg.contains("value too long for type"))                        return "22001";
		if (msg.contains("numeric field overflow"))                         return "22003";

		// Normal LOG/INFO/NOTICE/WARNING fallback
		if ("ERROR".equalsIgnoreCase(severity) || "FATAL".equalsIgnoreCase(severity) || "PANIC".equalsIgnoreCase(severity))
			return "XX000";

		return "00000";
	}
}

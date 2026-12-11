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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * REST client for Google Cloud Trace v1 (<code>https://cloudtrace.googleapis.com/v1/projects/{project}/traces</code>)
 * and Cloud SQL Query Insights execution plan extraction / diagnostics.
 * <p>
 * Note: Cloud Trace v2 is write-only (<code>batchWrite</code>); reading traces and spans uses Cloud Trace REST v1
 * with <code>view=COMPLETE</code> so full span trees and span labels are returned in a single call.
 */
public class GcpTraceClient
implements CloudQueryPlanProvider
{
	private static final Logger       _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final ObjectMapper MAPPER  = new ObjectMapper();

	private static final String TRACE_V1_BASE_URL   = "https://cloudtrace.googleapis.com/v1/projects/";
	private static final String MONITORING_BASE_URL = "https://monitoring.googleapis.com/v3/projects/";
	private static final String SQLADMIN_BASE_URL   = "https://sqladmin.googleapis.com/sql/v1beta4/projects/";

	private static final String PERQUERY_EXEC_TIME_METRIC =
		"cloudsql.googleapis.com/database/postgresql/insights/perquery/execution_time";

	/** Lookback windows tried in order when searching for recent traces (1h -> 6h -> 24h -> 7d). */
	private static final long[] SEARCH_WINDOWS_SEC  = new long[] { 3600L, 6 * 3600L, 24 * 3600L, 7 * 86400L };
	private static final String[] SEARCH_WINDOW_LABELS = new String[] { "1h", "6h", "24h", "7d" };

	private final CloudConfig          _config;
	private final GcpCredentialsHelper _credentialsHelper;
	private final GcpHttpClient        _httpClient;

	private volatile boolean _permanentlyDisabled = false;
	private volatile String  _disabledReason      = null;

	public GcpTraceClient(CloudConfig config, GcpCredentialsHelper credentialsHelper)
	{
		this(config, credentialsHelper, new GcpHttpClient(Duration.ofSeconds(15)));
	}

	/** Package-private constructor for unit testing with a mock {@link GcpHttpClient}. */
	GcpTraceClient(CloudConfig config, GcpCredentialsHelper credentialsHelper, GcpHttpClient httpClient)
	{
		_config            = config;
		_credentialsHelper = credentialsHelper;
		_httpClient        = httpClient != null ? httpClient : new GcpHttpClient(Duration.ofSeconds(15));
	}

	// -------------------------------------------------------------------------
	// CloudQueryPlanProvider implementation (batched runtime plan extraction)
	// -------------------------------------------------------------------------

	@Override
	public String getSourceName()
	{
		return GcpTracePlanStitcher.SOURCE_NAME;
	}

	@Override
	public boolean isAvailable()
	{
		return !_permanentlyDisabled && _config != null && _config.isValid();
	}

	/** Reason why Cloud Trace polling was disabled (e.g. HTTP 403), or {@code null} if still enabled. */
	public String getDisabledReason()
	{
		return _disabledReason;
	}

	@Override
	public List<CloudQueryPlan> fetchRecentPlans(Instant since, Instant until)
	throws IOException
	{
		if (!isAvailable())
			return Collections.emptyList();

		Instant end   = (until != null) ? until : Instant.now();
		Instant start = (since != null && since.isBefore(end)) ? since : end.minusSeconds(900);

		return fetchPlans(start, end, null, 2, Integer.MAX_VALUE);
	}

	/** Cloud Trace keeps traces for 30 days */
	@Override
	public Duration getRetention()
	{
		return Duration.ofDays(30);
	}

	/** Cloud Monitoring pages (1000 series each) read when looking for a statement's query_hash by its SQL text */
	private static final int QUERY_ID_LOOKUP_MAX_PAGES = 10;

	/**
	 * The Query Insights {@code query_hash} of a statement, found by its SQL text in the per-query metric series
	 * ({@code perquery/execution_time}, labels {@code query_hash} + {@code querystring}; headers only, no data points).
	 * <p>
	 * GCP computes its own {@code query_hash} ("Query ID" in the GCP Console): it is NOT the pg_stat_statements {@code queryid}
	 * (seen on the sandbox 2026-12-11: queryid 4561126129288862906 = Query ID 6569231375067037679).
	 */
	@Override
	public List<String> findQueryIdsBySql(String sqlText, String dbname, Instant since, Instant until)
	throws IOException
	{
		String normSql = GcpTracePlanStitcher.normalizeSqlForMatching(sqlText);
		if (!isAvailable() || StringUtil.isNullOrBlank(normSql))
			return Collections.emptyList();

		Instant end   = (until != null) ? until : Instant.now();
		Instant start = (since != null && since.isBefore(end)) ? since : end.minusSeconds(3600);

		String projectId  = _config.getProjectId();
		String instanceId = _config.getInstanceId();
		String databaseId = _config.getGcpDatabaseId();
		String token      = _credentialsHelper.getAccessToken();
		String filter     = "metric.type = \"" + PERQUERY_EXEC_TIME_METRIC + "\"";

		List<String> inDb    = new ArrayList<>(); // seen in 'dbname'
		List<String> otherDb = new ArrayList<>();
		String pageToken = "";
		int pages = 0;
		do
		{
			String url = MONITORING_BASE_URL + encode(projectId) + "/timeSeries"
				+ "?filter=" + encode(filter)
				+ "&interval.startTime=" + encode(start.toString())
				+ "&interval.endTime=" + encode(end.toString())
				+ "&view=HEADERS&pageSize=1000"
				+ (StringUtil.hasValue(pageToken) ? "&pageToken=" + encode(pageToken) : "");

			GcpHttpClient.Response resp = _httpClient.get(url, token, Duration.ofSeconds(15));
			if (resp.statusCode() != 200)
				throw new IOException("Cloud Monitoring API returned HTTP " + resp.statusCode() + " for project '" + projectId + "': " + oneLine(resp.body(), 300));

			JsonNode root = MAPPER.readTree(resp.body());
			for (JsonNode ts : root.path("timeSeries"))
			{
				JsonNode resLabels = ts.path("resource").path("labels");
				String resLabelsText = resLabels.toString();
				if (StringUtil.hasValue(instanceId)
					&& !resLabelsText.contains(databaseId)
					&& !resLabelsText.contains("\"" + instanceId + "\"")
					&& !resLabelsText.contains(":" + instanceId + "\""))
				{
					continue;
				}
				JsonNode metLabels = ts.path("metric").path("labels");
				String queryHash = metLabels.path("query_hash").asText("").trim();
				if (StringUtil.isNullOrBlank(queryHash)
					|| !GcpTracePlanStitcher.normalizedSqlMatches(normSql, GcpTracePlanStitcher.normalizeSqlForMatching(metLabels.path("querystring").asText(""))))
				{
					continue;
				}
				String db = resLabels.path("database").asText("");
				List<String> list = (StringUtil.isNullOrBlank(dbname) || dbname.equalsIgnoreCase(db)) ? inDb : otherDb;
				if (!list.contains(queryHash))
					list.add(queryHash);
			}
			pageToken = root.path("nextPageToken").asText("");
			pages++;
		}
		while (StringUtil.hasValue(pageToken) && pages < QUERY_ID_LOOKUP_MAX_PAGES);

		return inDb.isEmpty() ? otherDb : inDb;
	}

	/**
	 * The sampled plans of one statement: Cloud Trace filter {@code +query_hash:"<Query Insights query_hash>"}
	 * ({@code query_hash} is a label of the root span "Cloud SQL Query" only, verified on the sandbox 2026-12-11).
	 * <p>
	 * The value is quoted: unquoted, Cloud Trace reads it as an int64 and a value above 2^63
	 * gives HTTP 400 "Could not parse [...] into an int64"; quoted works for all (sandbox 2026-12-11).
	 */
	@Override
	public List<CloudQueryPlan> fetchPlansForQueryId(String cloudQueryId, Instant since, Instant until, int maxSamples)
	throws IOException
	{
		// digits only: it goes into the filter
		if (!isAvailable() || cloudQueryId == null || !cloudQueryId.trim().matches("\\d{1,20}"))
			return Collections.emptyList();

		Instant end   = (until != null) ? until : Instant.now();
		Instant start = (since != null && since.isBefore(end)) ? since : end.minusSeconds(3600);
		int     max   = Math.max(1, maxSamples);

		// pageSize 50 -> enough pages for maxSamples (+1 for traces that do not stitch)
		return fetchPlans(start, end, "+query_hash:\"" + cloudQueryId.trim() + "\"", (max / 50) + 2, max);
	}

	private List<CloudQueryPlan> fetchPlans(Instant start, Instant end, String filter, int maxPages, int maxPlans)
	throws IOException
	{
		String projectId  = _config.getProjectId();
		String instanceId = _config.getInstanceId();
		String databaseId = _config.getGcpDatabaseId();

		String token = _credentialsHelper.getAccessToken();

		List<CloudQueryPlan> plans = new ArrayList<>();
		String pageToken = "";
		int pages = 0;

		do
		{
			StringBuilder url = new StringBuilder(TRACE_V1_BASE_URL)
				.append(encode(projectId))
				.append("/traces?view=COMPLETE&pageSize=50")
				.append("&startTime=").append(encode(start.toString()))
				.append("&endTime=").append(encode(end.toString()));
			if (StringUtil.hasValue(filter))
				url.append("&filter=").append(encode(filter));
			if (StringUtil.hasValue(pageToken))
				url.append("&pageToken=").append(encode(pageToken));

			GcpHttpClient.Response resp = _httpClient.get(url.toString(), token, Duration.ofSeconds(20));
			if (resp.statusCode() == 403)
			{
				handlePermanent403(projectId, resp.body());
				return Collections.emptyList();
			}
			if (resp.statusCode() == 401)
			{
				GcpCredentialsHelper.clearCache();
				throw new IOException("Cloud Trace API returned HTTP 401 Unauthorized for project '" + projectId + "'.");
			}
			if (resp.statusCode() != 200)
			{
				throw new IOException("Cloud Trace API returned HTTP " + resp.statusCode()
					+ " for project '" + projectId + "': " + oneLine(resp.body(), 250));
			}

			JsonNode root = MAPPER.readTree(resp.body());
			JsonNode arr  = root.path("traces");
			if (arr.isArray())
			{
				for (JsonNode trace : arr)
				{
					CloudQueryPlan plan = GcpTracePlanStitcher.stitchTrace(trace, instanceId, databaseId);
					if (plan != null)
						plans.add(plan);
					if (plans.size() >= maxPlans)
						return plans;
				}
			}

			pageToken = root.path("nextPageToken").asText("");
			pages++;
		}
		while (StringUtil.hasValue(pageToken) && pages < maxPages);

		return plans;
	}

	@Override
	public Map<String, String> fetchRecentQueryHashToSqlMap(Instant since, Instant until)
	{
		if (_config == null || !_config.isValid())
			return Collections.emptyMap();

		Instant end   = (until != null) ? until : Instant.now();
		Instant start = (since != null && since.isBefore(end)) ? since : end.minusSeconds(3600);

		String projectId  = _config.getProjectId();
		String instanceId = _config.getInstanceId();
		String databaseId = _config.getGcpDatabaseId();

		Map<String, String> hashToSql = new HashMap<>();
		try
		{
			String token  = _credentialsHelper.getAccessToken();
			String filter = "metric.type = \"" + PERQUERY_EXEC_TIME_METRIC + "\"";
			String url    = MONITORING_BASE_URL + encode(projectId) + "/timeSeries"
				+ "?filter=" + encode(filter)
				+ "&interval.startTime=" + encode(start.toString())
				+ "&interval.endTime=" + encode(end.toString())
				+ "&pageSize=200";

			GcpHttpClient.Response resp = _httpClient.get(url, token, Duration.ofSeconds(15));
			if (resp.statusCode() != 200)
				return Collections.emptyMap();

			JsonNode tsArr = MAPPER.readTree(resp.body()).path("timeSeries");
			if (!tsArr.isArray())
				return Collections.emptyMap();

			for (JsonNode ts : tsArr)
			{
				String resLabelsText = ts.path("resource").path("labels").toString();
				if (StringUtil.hasValue(instanceId)
					&& !resLabelsText.contains(databaseId)
					&& !resLabelsText.contains("\"" + instanceId + "\"")
					&& !resLabelsText.contains(":" + instanceId + "\""))
				{
					continue;
				}
				JsonNode metLabels = ts.path("metric").path("labels");
				String queryHash = metLabels.path("query_hash").asText("");
				String queryStr  = metLabels.path("querystring").asText("");
				if (StringUtil.hasValue(queryHash) && StringUtil.hasValue(queryStr))
				{
					hashToSql.put(GcpTracePlanStitcher.canonicalizeQueryHash(queryHash), queryStr);
				}
			}
		}
		catch (Exception ex)
		{
			_logger.debug("fetchRecentQueryHashToSqlMap(): skipped due to error: " + ex.getMessage());
		}
		return hashToSql;
	}

	private void handlePermanent403(String projectId, String body)
	{
		String safeBody = body != null ? body : "";
		boolean apiDisabled = safeBody.contains("SERVICE_DISABLED")
			|| safeBody.contains("has not been used")
			|| safeBody.contains("is disabled");

		String reason;
		if (apiDisabled)
		{
			reason = "Cloud Trace API (cloudtrace.googleapis.com) is disabled in project '" + projectId
				+ "'. Fix: gcloud services enable cloudtrace.googleapis.com --project=" + projectId;
		}
		else
		{
			reason = "Missing IAM permission 'cloudtrace.traces.list' (roles/cloudtrace.user) on project '" + projectId
				+ "' or Cloud Trace API is disabled.";
		}

		if (!_permanentlyDisabled)
		{
			_permanentlyDisabled = true;
			_disabledReason      = reason;
			_logger.warn("Disabling GCP Query Insights Cloud Trace plan lookup for instance '"
				+ _config.getGcpDatabaseId() + "' after HTTP 403: " + reason);
		}
	}

	/**
	 * Inspect Cloud SQL Query Insights configuration, per-query monitoring <code>query_hash</code> labels,
	 * and recent Cloud Trace v1 spans (<code>view=COMPLETE</code>) for the configured project &amp; instance.
	 *
	 * @param maxTraces    maximum number of traces to print in detail (default 10 when &lt;= 0)
	 * @param customFilter optional Cloud Trace v1 filter expression (<code>null</code> or empty = unfiltered scan)
	 * @param out          output stream
	 * @return <code>true</code> if Cloud Trace API responded with HTTP 200, <code>false</code> on auth/permission/API error
	 */
	public boolean listCloudSqlTraces(int maxTraces, String customFilter, PrintStream out)
	{
		if (maxTraces <= 0)
			maxTraces = 10;

		String projectId  = _config.getProjectId();
		String instanceId = _config.getInstanceId();
		String databaseId = _config.getGcpDatabaseId();

		out.println("");
		out.println("==========================================================================");
		out.println(" GCP Cloud SQL Query Insights & Cloud Trace (cloudtrace.googleapis.com)");
		out.println(" Project: " + projectId + "   Instance: " + databaseId);
		out.println("==========================================================================");

		String token;
		try
		{
			token = _credentialsHelper.getAccessToken();
		}
		catch (IOException ex)
		{
			out.println("ERROR: Failed to obtain GCP OAuth2 access token: " + ex.getMessage());
			return false;
		}

		// 1. Optional Cloud SQL Admin API check: print insightsConfig if permitted
		printInsightsConfigOptional(token, projectId, instanceId, out);

		// 2. Cloud Monitoring per-query probe: inspect live 'query_hash' + 'querystring' labels & resource.type
		printPerQueryHashesOptional(token, projectId, instanceId, databaseId, out);

		// 3. Cloud Trace v1: progressive search with view=COMPLETE
		out.println("");
		out.println("--- Cloud Trace API (v1 projects.traces.list?view=COMPLETE) ---");
		if (StringUtil.hasValue(customFilter))
			out.println("Custom Trace Filter: " + customFilter);

		Instant now = Instant.now();
		List<JsonNode> allTraces = new ArrayList<>();
		String matchedWindowLabel = null;

		for (int w = 0; w < SEARCH_WINDOWS_SEC.length; w++)
		{
			Instant start = now.minusSeconds(SEARCH_WINDOWS_SEC[w]);
			String windowLabel = SEARCH_WINDOW_LABELS[w];

			try
			{
				List<JsonNode> windowTraces = fetchCompleteTracesWindow(token, projectId, start.toString(), now.toString(), customFilter, out);
				if (windowTraces == null)
				{
					// HTTP error already printed with diagnostics
					return false;
				}
				if (!windowTraces.isEmpty())
				{
					allTraces = windowTraces;
					matchedWindowLabel = windowLabel;
					break;
				}
			}
			catch (IOException ex)
			{
				out.println("ERROR: Cloud Trace API request failed (" + windowLabel + " window): " + ex.getMessage());
				return false;
			}
		}

		if (allTraces.isEmpty())
		{
			out.println("Cloud Trace API OK (HTTP 200), but 0 traces were found in project '" + projectId + "' over the last 7d.");
			out.println("Checklist if you expected Query Insights execution plan traces:");
			out.println("  1. Ensure Query Insights is enabled on '" + instanceId + "' (--insights-config-query-insights-enabled)");
			out.println("     and --insights-config-query-plans-per-minute > 0 (default 5 on Enterprise, up to 200 on Enterprise Plus).");
			out.println("  2. Ensure Cloud Trace API (cloudtrace.googleapis.com) was enabled BEFORE the queries ran.");
			out.println("  3. Run a few non-trivial SQL queries against '" + instanceId + "' and wait 1-2 minutes for trace ingestion.");
			return true;
		}

		// Partition into DB/Cloud SQL candidate traces vs unrelated project traces
		List<JsonNode> dbTraces    = new ArrayList<>();
		List<JsonNode> otherTraces = new ArrayList<>();
		Map<String, String> distinctLabels = new TreeMap<>();
		int multiSpanCount = 0;

		for (JsonNode trace : allTraces)
		{
			JsonNode spans = trace.path("spans");
			if (spans.isArray() && spans.size() > 1)
				multiSpanCount++;

			collectDistinctLabels(spans, distinctLabels);

			if (isDatabaseCandidateTrace(trace, instanceId, databaseId))
				dbTraces.add(trace);
			else
				otherTraces.add(trace);
		}

		// Sort DB candidate traces so multi-span (execution plan) traces come first
		dbTraces.sort((a, b) -> Integer.compare(b.path("spans").size(), a.path("spans").size()));

		out.println("Found " + allTraces.size() + " trace(s) in window '" + matchedWindowLabel
			+ "' (DB/Cloud SQL candidates=" + dbTraces.size()
			+ ", multi-span=" + multiSpanCount
			+ ", other=" + otherTraces.size() + ").");

		// Print dictionary of all distinct span.labels keys seen
		out.println("");
		out.println("Distinct span.labels keys observed (" + distinctLabels.size() + "):");
		if (distinctLabels.isEmpty())
		{
			out.println("  (none)");
		}
		else
		{
			for (Map.Entry<String, String> e : distinctLabels.entrySet())
				out.println(String.format(Locale.US, "  %-44s = %s", e.getKey(), e.getValue()));
		}

		// Build display list up to maxTraces (DB candidates first, then other traces if room remains)
		List<JsonNode> toPrint = new ArrayList<>();
		for (JsonNode t : dbTraces)
		{
			if (toPrint.size() >= maxTraces)
				break;
			toPrint.add(t);
		}
		if (toPrint.isEmpty())
		{
			out.println("");
			out.println("NOTE: None of the " + allTraces.size() + " trace(s) matched obvious DB/Cloud SQL keywords; showing up to "
				+ maxTraces + " general trace(s) from the project:");
			for (JsonNode t : otherTraces)
			{
				if (toPrint.size() >= maxTraces)
					break;
				toPrint.add(t);
			}
		}

		out.println("");
		out.println("--- Span Trees (showing " + toPrint.size() + " of " + allTraces.size() + " trace(s)) ---");
		for (int i = 0; i < toPrint.size(); i++)
		{
			printTraceSpanTree(i + 1, toPrint.get(i), out);
		}

		// Print 1 verbatim pretty-printed JSON trace (preferring a multi-span DB trace) so exact wire schema is visible
		JsonNode rawSample = pickBestRawSample(dbTraces, toPrint);
		if (rawSample != null)
		{
			out.println("");
			out.println("--- Raw JSON Sample (1 complete trace verbatim) ---");
			try
			{
				out.println(MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(rawSample));
			}
			catch (Exception ex)
			{
				out.println(rawSample.toString());
			}

			CloudQueryPlan stitched = GcpTracePlanStitcher.stitchTrace(rawSample, instanceId, databaseId);
			if (stitched != null)
			{
				out.println("");
				out.println("--- Stitched PostgreSQL EXPLAIN JSON Preview (" + stitched + ") ---");
				out.println(stitched.getPlanText());
			}
		}

		return true;
	}

	private void printInsightsConfigOptional(String token, String projectId, String instanceId, PrintStream out)
	{
		out.println("");
		out.println("--- Cloud SQL Admin insightsConfig (optional check) ---");
		try
		{
			String url = SQLADMIN_BASE_URL + encode(projectId) + "/instances/" + encode(instanceId);
			GcpHttpClient.Response resp = _httpClient.get(url, token, Duration.ofSeconds(10));
			if (resp.statusCode() == 200)
			{
				JsonNode root     = MAPPER.readTree(resp.body());
				String dbVersion  = root.path("databaseVersion").asText("");
				JsonNode settings = root.path("settings");
				String edition    = settings.path("edition").asText("");
				String tier       = settings.path("tier").asText("");
				JsonNode ic       = settings.path("insightsConfig");

				out.println("  Database Version: " + dbVersion
					+ (StringUtil.hasValue(edition) ? "   Edition: " + edition : "")
					+ (StringUtil.hasValue(tier)    ? "   Tier: " + tier       : ""));
				if (ic.isMissingNode() || ic.isEmpty())
				{
					out.println("  insightsConfig:   (not set / disabled on instance)");
				}
				else
				{
					out.println("  queryInsightsEnabled:   " + ic.path("queryInsightsEnabled").asBoolean(false));
					out.println("  queryPlansPerMinute:    " + ic.path("queryPlansPerMinute").asText("(default)"));
					out.println("  queryStringLength:      " + ic.path("queryStringLength").asText("(default)"));
					out.println("  recordApplicationTags:  " + ic.path("recordApplicationTags").asBoolean(false));
					out.println("  recordClientAddress:    " + ic.path("recordClientAddress").asBoolean(false));
				}
			}
			else if (resp.statusCode() == 403)
			{
				out.println("  Skipped (HTTP 403 -- roles/cloudsql.viewer is optional and not granted).");
			}
			else
			{
				out.println("  Skipped (HTTP " + resp.statusCode() + ").");
			}
		}
		catch (Exception ex)
		{
			out.println("  Skipped (" + ex.getMessage() + ").");
		}
	}

	private void printPerQueryHashesOptional(String token, String projectId, String instanceId, String databaseId, PrintStream out)
	{
		out.println("");
		out.println("--- Cloud Monitoring Per-Query Insights Probe (last 1h) ---");
		try
		{
			Instant now   = Instant.now();
			Instant start = now.minusSeconds(3600);
			// Do not filter on resource.type because perquery/* uses 'cloudsql_instance_database' (not 'cloudsql_database')
			String filter = "metric.type = \"" + PERQUERY_EXEC_TIME_METRIC + "\"";
			String url    = MONITORING_BASE_URL + encode(projectId) + "/timeSeries"
				+ "?filter=" + encode(filter)
				+ "&interval.startTime=" + encode(start.toString())
				+ "&interval.endTime=" + encode(now.toString())
				+ "&pageSize=100";

			GcpHttpClient.Response resp = _httpClient.get(url, token, Duration.ofSeconds(15));
			if (resp.statusCode() != 200)
			{
				out.println("  " + PERQUERY_EXEC_TIME_METRIC + " returned HTTP " + resp.statusCode() + " (skipped).");
				return;
			}

			JsonNode tsArr = MAPPER.readTree(resp.body()).path("timeSeries");
			if (!tsArr.isArray() || tsArr.isEmpty())
			{
				out.println("  0 series returned for '" + PERQUERY_EXEC_TIME_METRIC + "' in the last 1h.");
				return;
			}

			List<JsonNode> matched = new ArrayList<>();
			Set<String> resourceTypes = new HashSet<>();
			for (JsonNode ts : tsArr)
			{
				JsonNode res = ts.path("resource");
				resourceTypes.add(res.path("type").asText(""));
				String resLabelsText = res.path("labels").toString();
				if (StringUtil.isNullOrBlank(instanceId)
					|| resLabelsText.contains(databaseId)
					|| resLabelsText.contains("\"" + instanceId + "\"")
					|| resLabelsText.contains(":" + instanceId + "\""))
				{
					matched.add(ts);
				}
			}

			out.println("  Resource type(s): " + resourceTypes
				+ "   Matched series for '" + instanceId + "': " + matched.size() + " (total in project=" + tsArr.size() + ")");

			int limit = Math.min(15, matched.size());
			for (int i = 0; i < limit; i++)
			{
				JsonNode ts         = matched.get(i);
				JsonNode resLabels  = ts.path("resource").path("labels");
				JsonNode metLabels  = ts.path("metric").path("labels");
				String   queryHash  = metLabels.path("query_hash").asText("");
				String   user       = metLabels.path("user").asText("");
				String   db         = resLabels.path("database").asText(resLabels.path("database_id").asText(""));
				String   queryStr   = oneLine(metLabels.path("querystring").asText(""), 90);
				out.println(String.format(Locale.US, "  [%2d] query_hash=%-20s db=%-16s user=%-16s sql=%s",
					i + 1, queryHash, db, user, queryStr));
			}
			if (matched.size() > limit)
				out.println("  ... (" + (matched.size() - limit) + " more series omitted)");
		}
		catch (Exception ex)
		{
			out.println("  Per-query probe skipped: " + ex.getMessage());
		}
	}

	/**
	 * Fetch up to 2 pages (100 traces) for a single time window with <code>view=COMPLETE</code>.
	 * Returns <code>null</code> on HTTP error (after printing actionable diagnostics to <code>out</code>).
	 */
	private List<JsonNode> fetchCompleteTracesWindow(String token, String projectId, String startIso, String endIso, String customFilter, PrintStream out)
	throws IOException
	{
		List<JsonNode> traces = new ArrayList<>();
		String pageToken = "";
		int pages = 0;

		do
		{
			StringBuilder url = new StringBuilder(TRACE_V1_BASE_URL)
				.append(encode(projectId))
				.append("/traces?view=COMPLETE&pageSize=50")
				.append("&startTime=").append(encode(startIso))
				.append("&endTime=").append(encode(endIso));
			if (StringUtil.hasValue(customFilter))
				url.append("&filter=").append(encode(customFilter));
			if (StringUtil.hasValue(pageToken))
				url.append("&pageToken=").append(encode(pageToken));

			GcpHttpClient.Response resp = _httpClient.get(url.toString(), token, Duration.ofSeconds(20));
			if (resp.statusCode() != 200)
			{
				printHttpErrorDiagnostics(resp.statusCode(), resp.body(), projectId, out);
				return null;
			}

			JsonNode root = MAPPER.readTree(resp.body());
			JsonNode arr  = root.path("traces");
			if (arr.isArray())
			{
				for (JsonNode t : arr)
					traces.add(t);
			}

			pageToken = root.path("nextPageToken").asText("");
			pages++;
		}
		while (StringUtil.hasValue(pageToken) && pages < 2);

		return traces;
	}

	private static void printHttpErrorDiagnostics(int status, String body, String projectId, PrintStream out)
	{
		String safeBody = body != null ? body : "";
		out.println("ERROR: Cloud Trace API returned HTTP " + status + " for project '" + projectId + "'.");
		if (status == 403)
		{
			if (safeBody.contains("SERVICE_DISABLED") || safeBody.contains("has not been used in project") || safeBody.contains("cloudtrace.googleapis.com"))
			{
				if (safeBody.contains("SERVICE_DISABLED") || safeBody.contains("has not been used") || safeBody.contains("is disabled"))
				{
					out.println("CAUSE: The Cloud Trace API (cloudtrace.googleapis.com) is NOT enabled in project '" + projectId + "'.");
					out.println("FIX:   gcloud services enable cloudtrace.googleapis.com --project=" + projectId);
					out.println("RAW:   " + oneLine(safeBody, 300));
					return;
				}
			}
			out.println("CAUSE: Missing IAM permission 'cloudtrace.traces.list' (included in 'roles/cloudtrace.user') on project '" + projectId + "',");
			out.println("       OR Cloud Trace API (cloudtrace.googleapis.com) is disabled.");
			out.println("FIX 1: gcloud services enable cloudtrace.googleapis.com --project=" + projectId);
			out.println("FIX 2: gcloud projects add-iam-policy-binding " + projectId
				+ " --member=\"serviceAccount:<SA_EMAIL>\" --role=\"roles/cloudtrace.user\"");
		}
		out.println("RAW:   " + oneLine(safeBody, 400));
	}

	private static void collectDistinctLabels(JsonNode spans, Map<String, String> distinctLabels)
	{
		if (!spans.isArray())
			return;
		for (JsonNode span : spans)
		{
			JsonNode labels = span.path("labels");
			if (labels.isObject())
			{
				Iterator<Map.Entry<String, JsonNode>> it = labels.fields();
				while (it.hasNext())
				{
					Map.Entry<String, JsonNode> field = it.next();
					distinctLabels.putIfAbsent(field.getKey(), "\"" + oneLine(field.getValue().asText(""), 80) + "\"");
				}
			}
		}
	}

	private static boolean isDatabaseCandidateTrace(JsonNode trace, String instanceId, String databaseId)
	{
		JsonNode spans = trace.path("spans");
		if (!spans.isArray() || spans.isEmpty())
			return false;

		String instLower = instanceId != null ? instanceId.toLowerCase(Locale.US) : "";
		String dbIdLower = databaseId != null ? databaseId.toLowerCase(Locale.US) : "";

		for (JsonNode span : spans)
		{
			String nameLower = span.path("name").asText("").toLowerCase(Locale.US);
			if (StringUtil.hasValue(instLower) && nameLower.contains(instLower))
				return true;
			if (containsDbKeyword(nameLower))
				return true;

			JsonNode labels = span.path("labels");
			if (labels.isObject())
			{
				Iterator<Map.Entry<String, JsonNode>> it = labels.fields();
				while (it.hasNext())
				{
					Map.Entry<String, JsonNode> f = it.next();
					String k = f.getKey().toLowerCase(Locale.US);
					String v = f.getValue().asText("").toLowerCase(Locale.US);
					if ((StringUtil.hasValue(instLower) && v.contains(instLower))
						|| (StringUtil.hasValue(dbIdLower) && v.contains(dbIdLower))
						|| k.contains("sql") || k.contains("query") || k.contains("db.") || k.startsWith("/db/")
						|| k.contains("database") || k.contains("postgres") || k.contains("plan"))
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean containsDbKeyword(String s)
	{
		return s.contains("sql") || s.contains("postgres") || s.contains("query") || s.contains("plan")
			|| s.contains("scan") || s.contains("join") || s.startsWith("select") || s.startsWith("insert")
			|| s.startsWith("update") || s.startsWith("delete");
	}

	private static JsonNode pickBestRawSample(List<JsonNode> dbTraces, List<JsonNode> fallback)
	{
		for (JsonNode t : dbTraces)
		{
			if (t.path("spans").size() > 1)
				return t;
		}
		if (!dbTraces.isEmpty())
			return dbTraces.get(0);
		return fallback.isEmpty() ? null : fallback.get(0);
	}

	private static void printTraceSpanTree(int index, JsonNode trace, PrintStream out)
	{
		String traceId = trace.path("traceId").asText("");
		JsonNode spansNode = trace.path("spans");
		if (!spansNode.isArray() || spansNode.isEmpty())
		{
			out.println("");
			out.println("Trace #" + index + ": traceId=" + traceId + " (0 spans)");
			return;
		}

		List<JsonNode> spans = new ArrayList<>();
		for (JsonNode s : spansNode)
			spans.add(s);

		spans.sort(Comparator.comparing(s -> s.path("startTime").asText("")));

		Set<String> spanIds = new HashSet<>();
		Instant minStart = null;
		Instant maxEnd   = null;
		for (JsonNode s : spans)
		{
			String id = s.path("spanId").asText("");
			if (StringUtil.hasValue(id))
				spanIds.add(id);
			Instant st = parseInstantSafe(s.path("startTime").asText(""));
			Instant et = parseInstantSafe(s.path("endTime").asText(""));
			if (st != null && (minStart == null || st.isBefore(minStart))) minStart = st;
			if (et != null && (maxEnd   == null || et.isAfter(maxEnd)))    maxEnd   = et;
		}

		Map<String, List<JsonNode>> childrenByParent = new LinkedHashMap<>();
		List<JsonNode> roots = new ArrayList<>();
		for (JsonNode s : spans)
		{
			String parentId = s.path("parentSpanId").asText("");
			if (StringUtil.isNullOrBlank(parentId) || "0".equals(parentId) || !spanIds.contains(parentId))
				roots.add(s);
			else
				childrenByParent.computeIfAbsent(parentId, k -> new ArrayList<>()).add(s);
		}

		double totalMs = (minStart != null && maxEnd != null)
			? Duration.between(minStart, maxEnd).toNanos() / 1_000_000.0
			: -1.0;

		out.println("");
		out.println(String.format(Locale.US, "Trace #%d: traceId=%s  spans=%d  start=%s  duration=%s",
			index,
			traceId,
			spans.size(),
			minStart != null ? minStart.toString() : "?",
			totalMs >= 0 ? String.format(Locale.US, "%.2f ms", totalMs) : "?"));

		Set<String> visited = new HashSet<>();
		for (JsonNode root : roots)
			printSpanRecursive(root, childrenByParent, visited, 1, out);
	}

	private static void printSpanRecursive(JsonNode span, Map<String, List<JsonNode>> childrenByParent, Set<String> visited, int depth, PrintStream out)
	{
		String spanId   = span.path("spanId").asText("");
		if (StringUtil.hasValue(spanId) && !visited.add(spanId))
			return;

		String parentId = span.path("parentSpanId").asText("");
		String kind     = span.path("kind").asText("");
		String name     = span.path("name").asText("");
		Instant st      = parseInstantSafe(span.path("startTime").asText(""));
		Instant et      = parseInstantSafe(span.path("endTime").asText(""));
		double durMs    = (st != null && et != null) ? Duration.between(st, et).toNanos() / 1_000_000.0 : -1.0;

		String indent = "  ".repeat(Math.max(1, depth));
		StringBuilder hdr = new StringBuilder(indent).append("+- [spanId=").append(spanId);
		if (StringUtil.hasValue(parentId) && !"0".equals(parentId))
			hdr.append(", parent=").append(parentId);
		if (StringUtil.hasValue(kind) && !"SPAN_KIND_UNSPECIFIED".equals(kind))
			hdr.append(", kind=").append(kind);
		if (durMs >= 0)
			hdr.append(String.format(Locale.US, ", %.2f ms", durMs));
		hdr.append("] \"").append(oneLine(name, 120)).append("\"");
		out.println(hdr);

		JsonNode labels = span.path("labels");
		if (labels.isObject() && labels.size() > 0)
		{
			Map<String, String> sorted = new TreeMap<>();
			Iterator<Map.Entry<String, JsonNode>> it = labels.fields();
			while (it.hasNext())
			{
				Map.Entry<String, JsonNode> f = it.next();
				sorted.put(f.getKey(), f.getValue().asText(""));
			}
			for (Map.Entry<String, String> e : sorted.entrySet())
			{
				out.println(indent + "   label " + e.getKey() + " = \"" + oneLine(e.getValue(), 200) + "\"");
			}
		}

		List<JsonNode> kids = childrenByParent.getOrDefault(spanId, Collections.emptyList());
		for (JsonNode child : kids)
			printSpanRecursive(child, childrenByParent, visited, depth + 1, out);
	}

	private static Instant parseInstantSafe(String iso)
	{
		if (StringUtil.isNullOrBlank(iso))
			return null;
		try
		{
			return Instant.parse(iso);
		}
		catch (Exception ex)
		{
			return null;
		}
	}

	private static String oneLine(String s, int maxLen)
	{
		if (s == null)
			return "";
		String clean = s.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
		if (maxLen > 3 && clean.length() > maxLen)
			return clean.substring(0, maxLen - 3) + "...";
		return clean;
	}

	private static String encode(String s)
	{
		return URLEncoder.encode(s != null ? s : "", StandardCharsets.UTF_8);
	}
}

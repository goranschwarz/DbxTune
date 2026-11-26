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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterController;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * REST client for Google Cloud Monitoring v3 (<code>monitoring.googleapis.com</code>)
 * and optional Cloud SQL Admin metadata (<code>sqladmin.googleapis.com</code>).
 * <p>
 * Uses {@link GcpHttpClient} so all Cloud SQL metric series are fetched concurrently in one poll cycle.
 */
public class GcpMonitoringClient
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final String MONITORING_BASE_URL = "https://monitoring.googleapis.com/v3/projects/";
	private static final String SQLADMIN_BASE_URL   = "https://sqladmin.googleapis.com/sql/v1beta4/projects/";

	/** Cloud SQL metric types queried in a snapshot refresh */
	public static final String[] CLOUDSQL_METRICS = new String[] {
		// CPU
		"cloudsql.googleapis.com/database/cpu/utilization",
		"cloudsql.googleapis.com/database/cpu/reserved_cores",
		"cloudsql.googleapis.com/database/cpu/usage_time",

		// Memory & Swap
		"cloudsql.googleapis.com/database/memory/quota",
		"cloudsql.googleapis.com/database/memory/usage",
		"cloudsql.googleapis.com/database/memory/total_usage",
		"cloudsql.googleapis.com/database/memory/utilization",
		"cloudsql.googleapis.com/database/memory/components",
		"cloudsql.googleapis.com/database/swap/bytes_used",
		"cloudsql.googleapis.com/database/swap/pages_swapped_in_count",
		"cloudsql.googleapis.com/database/swap/pages_swapped_out_count",

		// Disk I/O, Provisioning & Enterprise Plus Data Cache
		// Note: GCP Cloud SQL does NOT expose block-level database/disk/read_latency or write_latency on cloudsql_database
		"cloudsql.googleapis.com/database/disk/read_ops_count",
		"cloudsql.googleapis.com/database/disk/write_ops_count",
		"cloudsql.googleapis.com/database/disk/read_bytes_count",
		"cloudsql.googleapis.com/database/disk/write_bytes_count",
		"cloudsql.googleapis.com/database/disk/provisioning/iops",
		"cloudsql.googleapis.com/database/disk/provisioning/throughput",
		"cloudsql.googleapis.com/database/data_cache/quota",
		"cloudsql.googleapis.com/database/data_cache/bytes_used",

		// Disk Space
		"cloudsql.googleapis.com/database/disk/quota",
		"cloudsql.googleapis.com/database/disk/bytes_used",
		"cloudsql.googleapis.com/database/disk/utilization",
		"cloudsql.googleapis.com/database/disk/bytes_used_by_data_type",

		// Network, State, HA & Replication
		"cloudsql.googleapis.com/database/network/received_bytes_count",
		"cloudsql.googleapis.com/database/network/sent_bytes_count",
		"cloudsql.googleapis.com/database/network/connections",
		"cloudsql.googleapis.com/database/state",
		"cloudsql.googleapis.com/database/up",
		"cloudsql.googleapis.com/database/available_for_failover",
		"cloudsql.googleapis.com/database/replication/replica_lag",
		"cloudsql.googleapis.com/database/replication/network_lag"
		// Not 'database/uptime': it is a DELTA metric (seconds up per minute). The uptime is from the DBMS start time (see fetchMetricsSnapshot)
	};

	private final CloudConfig          _config;
	private final GcpCredentialsHelper _credentialsHelper;
	private final GcpHttpClient        _httpClient;

	// Cached instance metadata from Cloud SQL Admin API (queried once if permitted)
	private boolean _sqlAdminChecked     = false;
	private String  _cachedTier          = "";
	private String  _cachedDbVersion     = "";
	private String  _cachedRegion        = "";

	// true when the API refused one call for all metrics (HTTP 400/404): then one call per metric
	private boolean _useOneCallPerMetric = false;

	// Metric types that returned HTTP 404 (descriptor does not exist in project), skipped on subsequent polls
	private final Set<String> _unsupportedMetrics = ConcurrentHashMap.newKeySet();

	// Synthetic monotonic counters for network bytes so DIFF/RATE CounterModels work naturally
	private long    _lastNetUpdateMs     = 0L;
	private long    _cumulativeRxBytes   = 0L;
	private long    _cumulativeTxBytes   = 0L;

	public GcpMonitoringClient(CloudConfig config, GcpCredentialsHelper credentialsHelper)
	{
		this(config, credentialsHelper, new GcpHttpClient(Duration.ofSeconds(10)));
	}

	/** Package-private constructor for unit testing with a mock {@link GcpHttpClient}. */
	GcpMonitoringClient(CloudConfig config, GcpCredentialsHelper credentialsHelper, GcpHttpClient httpClient)
	{
		_config            = config;
		_credentialsHelper = credentialsHelper;
		_httpClient        = httpClient != null ? httpClient : new GcpHttpClient(Duration.ofSeconds(10));
	}

	/**
	 * Verify connectivity and permissions to Cloud Monitoring for the configured project &amp; instance.
	 * @return A human-readable status summary on success
	 * @throws IOException on authentication, permission, or network error
	 */
	public String testConnection()
	throws IOException
	{
		CloudMetricsSnapshot snap = fetchMetricsSnapshot();
		StringBuilder sb = new StringBuilder();
		sb.append("Connected to GCP Cloud Monitoring for '").append(_config.getGcpDatabaseId()).append("'.\n");
		if (StringUtil.hasValue(snap.getRegion()))
			sb.append("  Region:           ").append(snap.getRegion()).append("\n");
		if (StringUtil.hasValue(snap.getInstanceTier()))
			sb.append("  Instance Tier:    ").append(snap.getInstanceTier()).append("\n");
		if (StringUtil.hasValue(snap.getDatabaseVersion()))
			sb.append("  Database Version: ").append(snap.getDatabaseVersion()).append("\n");
		sb.append("  Instance State:   ").append(snap.getInstanceState())
			.append(" (up=").append(snap.isInstanceUp()).append(")\n");
		if (snap.getAvailableForFailover() != null)
			sb.append("  HA Failover Rdy:  ").append(snap.getAvailableForFailover()).append("\n");
		sb.append("  Reserved vCPUs:   ").append(snap.getCpuReservedCores()).append("\n");
		sb.append("  CPU Utilization:  ").append(String.format(Locale.US, "%.1f%% (%.3f core-s/s)", snap.getCpuUtilizationPct(), snap.getCpuUsageTimeSecPerS())).append("\n");
		sb.append("  Memory Quota:     ").append(String.format(Locale.US, "%.2f GB (used=%.2f GB, cache=%.2f GB, swap=%.1f MB)",
				snap.getMemoryQuotaBytes() / (1024.0 * 1024.0 * 1024.0),
				snap.getMemoryUsageBytes() / (1024.0 * 1024.0 * 1024.0),
				snap.getMemoryCacheBytes() / (1024.0 * 1024.0 * 1024.0),
				snap.getSwapUsedBytes()    / (1024.0 * 1024.0))).append("\n");
		if (snap.getDataCacheQuotaBytes() > 0)
			sb.append("  Data Cache (NVMe):").append(String.format(Locale.US, " %.2f GB / %.2f GB",
					snap.getDataCacheBytesUsed()  / (1024.0 * 1024.0 * 1024.0),
					snap.getDataCacheQuotaBytes() / (1024.0 * 1024.0 * 1024.0))).append("\n");
		sb.append("  Storage Quota:    ").append(String.format(Locale.US, "%.2f GB (used=%.2f GB)",
				snap.getDiskQuotaBytes() / (1024.0 * 1024.0 * 1024.0),
				snap.getDiskBytesUsed()  / (1024.0 * 1024.0 * 1024.0))).append("\n");
		sb.append("  Disk I/O:         ").append(String.format(Locale.US, "read=%.1f IOPS (%.1f KB/s), write=%.1f IOPS (%.1f KB/s)",
				snap.getDiskReadOpsPerSec(),  snap.getDiskReadBytesPerSec()  / 1024.0,
				snap.getDiskWriteOpsPerSec(), snap.getDiskWriteBytesPerSec() / 1024.0));
		if (snap.getDiskProvisionedIops() > 0 || snap.getDiskProvisionedThroughputBytes() > 0)
		{
			sb.append(String.format(Locale.US, " [provisioned=%d IOPS, %.0f MB/s]",
					snap.getDiskProvisionedIops(),
					snap.getDiskProvisionedThroughputBytes() / (1024.0 * 1024.0)));
		}
		sb.append("\n");
		if (snap.getReplicaLagSec() >= 0.0)
			sb.append("  Replica Lag:      ").append(String.format(Locale.US, "%.2f s (network=%.2f s)", snap.getReplicaLagSec(), Math.max(0.0, snap.getNetworkLagSec()))).append("\n");
		return sb.toString();
	}

	/**
	 * List all <code>cloudsql.googleapis.com/*</code> metric descriptors in the GCP project and probe which
	 * <code>cloudsql_database</code> metrics currently return live data points for this instance.
	 */
	public void listCloudSqlMetrics(PrintStream out)
	throws IOException
	{
		String token      = _credentialsHelper.getAccessToken();
		String projectId  = _config.getProjectId();
		String databaseId = _config.getGcpDatabaseId();

		out.println("");
		out.println("==========================================================================");
		out.println(" GCP Cloud SQL Metric Descriptors & Live Instance Values");
		out.println(" Project: " + projectId + "   Instance: " + databaseId);
		out.println("==========================================================================");

		// 1. Fetch all cloudsql.googleapis.com/* metricDescriptors
		List<JsonNode> descriptors = new ArrayList<>();
		String filter    = "metric.type = starts_with(\"cloudsql.googleapis.com/\")";
		String pageToken = "";
		int    pages     = 0;
		do
		{
			String url = MONITORING_BASE_URL + encode(projectId) + "/metricDescriptors"
				+ "?filter=" + encode(filter)
				+ "&pageSize=500"
				+ (StringUtil.hasValue(pageToken) ? "&pageToken=" + encode(pageToken) : "");

			GcpHttpClient.Response resp = send(url, token);
			if (resp.statusCode() != 200)
				throw new IOException("metricDescriptors.list failed: HTTP " + resp.statusCode() + ": " + resp.body());

			JsonNode root = MAPPER.readTree(resp.body());
			for (JsonNode md : root.path("metricDescriptors"))
				descriptors.add(md);

			pageToken = root.path("nextPageToken").asText("");
			pages++;
		}
		while (StringUtil.hasValue(pageToken) && pages < 20);

		descriptors.sort((a, b) -> a.path("type").asText("").compareTo(b.path("type").asText("")));
		out.println("Discovered " + descriptors.size() + " metric descriptors under 'cloudsql.googleapis.com/'.");

		// 2. Probe live values (last 10 minutes) for database/* descriptors on this instance in small parallel batches
		Instant now          = Instant.now();
		String  startTimeIso = now.minusSeconds(600).toString();
		String  endTimeIso   = now.toString();

		Set<String> dbxCollected = Set.of(CLOUDSQL_METRICS);
		List<String> databaseMetricTypes = new ArrayList<>();
		for (JsonNode md : descriptors)
		{
			String type = md.path("type").asText("");
			if (type.startsWith("cloudsql.googleapis.com/database/"))
				databaseMetricTypes.add(type);
		}

		Map<String, String> liveSummaryByType = new LinkedHashMap<>();
		int batchSize = 25;
		for (int i = 0; i < databaseMetricTypes.size(); i += batchSize)
		{
			List<String> batch = databaseMetricTypes.subList(i, Math.min(i + batchSize, databaseMetricTypes.size()));
			Map<String, CompletableFuture<GcpHttpClient.Response>> futures = new LinkedHashMap<>();
			for (String metricType : batch)
			{
				String tsFilter = "resource.type = \"cloudsql_database\""
					+ " AND resource.labels.database_id = \"" + databaseId + "\""
					+ " AND metric.type = \"" + metricType + "\"";
				String tsUrl = MONITORING_BASE_URL + encode(projectId) + "/timeSeries"
					+ "?filter=" + encode(tsFilter)
					+ "&interval.startTime=" + encode(startTimeIso)
					+ "&interval.endTime=" + encode(endTimeIso)
					+ "&pageSize=5";
				futures.put(metricType, _httpClient.getAsync(tsUrl, token, Duration.ofSeconds(15)));
			}
			CompletableFuture.allOf(futures.values().toArray(new CompletableFuture[0])).join();

			for (Map.Entry<String, CompletableFuture<GcpHttpClient.Response>> entry : futures.entrySet())
			{
				GcpHttpClient.Response resp = entry.getValue().join();
				if (resp.statusCode() == 200)
				{
					String summary = summarizeLiveTimeSeries(resp.body());
					if (StringUtil.hasValue(summary))
						liveSummaryByType.put(entry.getKey(), summary);
				}
			}
		}

		out.println("Metrics with live data on '" + databaseId + "' (last 10m): " + liveSummaryByType.size() + " / " + databaseMetricTypes.size());
		out.println("");
		out.println(String.format(Locale.US, "%-62s | %-10s | %-12s | %-8s | %-9s | %s",
				"Metric Type (short)", "Kind", "ValueType", "Unit", "DbxTune", "Live Sample / Description"));
		out.println("-".repeat(140));

		for (JsonNode md : descriptors)
		{
			String fullType  = md.path("type").asText("");
			String shortType = fullType.startsWith("cloudsql.googleapis.com/")
				? fullType.substring("cloudsql.googleapis.com/".length())
				: fullType;
			String kind      = md.path("metricKind").asText("");
			String valType   = md.path("valueType").asText("");
			String unit      = md.path("unit").asText("");
			String desc      = md.path("description").asText("").replace('\n', ' ').trim();
			String inDbx     = dbxCollected.contains(fullType) ? "YES" : "-";
			String live      = liveSummaryByType.get(fullType);

			StringBuilder labelsStr = new StringBuilder();
			for (JsonNode lbl : md.path("labels"))
			{
				String key = lbl.path("key").asText("");
				if (StringUtil.hasValue(key))
					labelsStr.append(labelsStr.length() == 0 ? "labels=[" : ",").append(key);
			}
			if (labelsStr.length() > 0)
				labelsStr.append("] ");

			String detail = live != null
				? ("LIVE: " + live + (labelsStr.length() > 0 ? " (" + labelsStr.toString().trim() + ")" : ""))
				: (labelsStr + desc);

			out.println(String.format(Locale.US, "%-62s | %-10s | %-12s | %-8s | %-9s | %s",
					shortType, kind, valType, unit, inDbx, detail));
		}
	}

	private static String summarizeLiveTimeSeries(String jsonBody)
	{
		try
		{
			JsonNode timeSeries = MAPPER.readTree(jsonBody).path("timeSeries");
			if (!timeSeries.isArray() || timeSeries.isEmpty())
				return null;

			StringBuilder sb = new StringBuilder();
			int count = 0;
			for (JsonNode ts : timeSeries)
			{
				JsonNode points = ts.path("points");
				if (!points.isArray() || points.isEmpty())
					continue;

				if (count > 0)
					sb.append("; ");
				if (count >= 3)
				{
					sb.append("... (").append(timeSeries.size()).append(" series)");
					break;
				}

				JsonNode metricLabels = ts.path("metric").path("labels");
				if (metricLabels.isObject() && metricLabels.size() > 0)
				{
					sb.append(metricLabels.toString()).append("=");
				}

				JsonNode val = points.get(0).path("value");
				if      (val.has("doubleValue"))       sb.append(String.format(Locale.US, "%.4f", val.get("doubleValue").asDouble()));
				else if (val.has("int64Value"))        sb.append(val.get("int64Value").asText());
				else if (val.has("boolValue"))         sb.append(val.get("boolValue").asBoolean());
				else if (val.has("stringValue"))       sb.append("'").append(val.get("stringValue").asText()).append("'");
				else if (val.has("distributionValue")) sb.append("dist(count=").append(val.path("distributionValue").path("count").asText("0"))
				                                         .append(", mean=").append(String.format(Locale.US, "%.2f", val.path("distributionValue").path("mean").asDouble(0.0))).append(")");
				else                                   sb.append(val.toString());
				count++;
			}
			return sb.toString();
		}
		catch (Exception ex)
		{
			return null;
		}
	}

	/**
	 * Fetch a complete {@link CloudMetricsSnapshot} for the configured Cloud SQL instance.
	 */
	public CloudMetricsSnapshot fetchMetricsSnapshot()
	throws IOException
	{
		String token = _credentialsHelper.getAccessToken();

		if (!_sqlAdminChecked)
		{
			_sqlAdminChecked = true;
			fetchInstanceMetadataOptional(token);
		}

		Instant now   = Instant.now();
		// Look back 5 minutes because Cloud SQL metrics are sampled every 60s with a ~60-120s ingestion delay
		Instant start = now.minusSeconds(300);

		String startTimeIso = start.toString();
		String endTimeIso   = now.toString();
		String databaseId   = _config.getGcpDatabaseId();
		String projectId    = _config.getProjectId();

		// metricType -> timeSeries.list JSON body. One call for all metrics, or one call per metric if the API refuses the combined filter
		Map<String, String> bodies = null;
		if ( ! _useOneCallPerMetric )
			bodies = fetchAllMetricsInOneCall(token, projectId, databaseId, startTimeIso, endTimeIso);
		if (bodies == null)
			bodies = fetchOneCallPerMetric(token, projectId, databaseId, startTimeIso, endTimeIso);

		CloudMetricsSnapshot snap = new CloudMetricsSnapshot();
		long fetchMs = System.currentTimeMillis();
		snap.setFetchTimeMs(fetchMs);
		snap.setProviderName(_config.getProvider().getDisplayName());
		snap.setProjectId(projectId);
		snap.setInstanceId(_config.getInstanceId());
		snap.setRegion(StringUtil.hasValue(_cachedRegion) ? _cachedRegion : _config.getRegion());
		snap.setInstanceTier(_cachedTier);
		snap.setDatabaseVersion(_cachedDbVersion);

		Instant latestPointInstant = null;
		for (Map.Entry<String, String> entry : bodies.entrySet())
		{
			Instant pointTime = parseMetricResponse(entry.getKey(), entry.getValue(), snap);
			if (pointTime != null && (latestPointInstant == null || pointTime.isAfter(latestPointInstant)))
				latestPointInstant = pointTime;
		}

		if (latestPointInstant != null)
		{
			snap.setMetricTimestamp(Timestamp.from(latestPointInstant));
		}

		// Update synthetic monotonic network counters
		long elapsedMs = _lastNetUpdateMs > 0 ? Math.max(1000L, fetchMs - _lastNetUpdateMs) : 10000L;
		_lastNetUpdateMs = fetchMs;
		double elapsedSec = elapsedMs / 1000.0;

		_cumulativeRxBytes += Math.round(snap.getNetRxBytesPerSec() * elapsedSec);
		_cumulativeTxBytes += Math.round(snap.getNetTxBytesPerSec() * elapsedSec);
		snap.setNetRxBytesTotal(_cumulativeRxBytes);
		snap.setNetTxBytesTotal(_cumulativeTxBytes);

		// Uptime: 'database/uptime' is a DELTA metric (about 60 seconds of uptime per 1-minute point), not the time since the start.
		// Summing it up only gives the time since the collector started, and a restart is never seen.
		// The database knows when it was started: CmSummary (pg_postmaster_start_time()), which is refreshed first in every sample. 0 = not known yet.
		Timestamp dbmsStartTime = null;
		if (CounterController.hasInstance() && CounterController.getInstance().getSummaryCm() != null)
			dbmsStartTime = CounterController.getInstance().getSummaryCm().getDbmsStartTime();
		snap.setUptimeSeconds(dbmsStartTime == null ? 0L : (fetchMs - dbmsStartTime.getTime()) / 1000L);

		snap.computeDerivedFields();
		return snap;
	}

	/**
	 * All metrics in ONE <code>timeSeries.list</code> call (<code>metric.type = one_of(...)</code>), following <code>nextPageToken</code>.<br>
	 * The time series are split per metric type into a body each, so {@link #parseMetricResponse} is the same as for one call per metric.
	 *
	 * @return metricType -&gt; JSON body, or <code>null</code> if the API refused the combined filter (HTTP 400/404): then call per metric
	 */
	private Map<String, String> fetchAllMetricsInOneCall(String token, String projectId, String databaseId, String startTimeIso, String endTimeIso)
	throws IOException
	{
		StringBuilder oneOf = new StringBuilder();
		for (String metricType : CLOUDSQL_METRICS)
		{
			if (_unsupportedMetrics.contains(metricType))
				continue;
			oneOf.append(oneOf.length() == 0 ? "" : ", ").append("\"").append(metricType).append("\"");
		}

		String filter = "resource.type = \"cloudsql_database\""
			+ " AND resource.labels.database_id = \"" + databaseId + "\""
			+ " AND metric.type = one_of(" + oneOf + ")";

		Map<String, ArrayNode> seriesByType = new LinkedHashMap<>();
		String pageToken = null;
		int    pages     = 0;
		do
		{
			String url = MONITORING_BASE_URL + encode(projectId) + "/timeSeries"
				+ "?filter=" + encode(filter)
				+ "&interval.startTime=" + encode(startTimeIso)
				+ "&interval.endTime=" + encode(endTimeIso)
				+ "&pageSize=1000"
				+ (StringUtil.hasValue(pageToken) ? "&pageToken=" + encode(pageToken) : "");

			GcpHttpClient.Response resp = send(url, token);
			if (resp.statusCode() == 400 || resp.statusCode() == 404)
			{
				// GCP timeSeries.list requires a single metric.type per filter. Remember it: no need to try again every sample
				_useOneCallPerMetric = true;
				String apiMsg = "";
				try { apiMsg = MAPPER.readTree(resp.body()).path("error").path("message").asText(""); } catch (Exception ignore) {}
				_logger.info("GCP Cloud Monitoring: fetching all " + CLOUDSQL_METRICS.length + " metrics in ONE call is not accepted by this API/instance (HTTP " + resp.statusCode() + ": " + (StringUtil.hasValue(apiMsg) ? apiMsg : resp.body()) + "). "
						+ "This is NOT a problem: falling back to one call per metric (sent in parallel), which is used from now on for this collector. The metrics are collected as usual.");
				return null;
			}
			if (resp.statusCode() != 200)
				throw new IOException("GCP Cloud Monitoring API failed: HTTP " + resp.statusCode() + ": " + resp.body());

			JsonNode root = MAPPER.readTree(resp.body());
			for (JsonNode ts : root.path("timeSeries"))
			{
				String type = ts.path("metric").path("type").asText("");
				seriesByType.computeIfAbsent(type, k -> MAPPER.createArrayNode()).add(ts);
			}
			pageToken = root.path("nextPageToken").asText("");
			pages++;
		}
		while (StringUtil.hasValue(pageToken) && pages < 20);

		Map<String, String> bodies = new LinkedHashMap<>();
		for (Map.Entry<String, ArrayNode> e : seriesByType.entrySet())
		{
			ObjectNode body = MAPPER.createObjectNode();
			body.set("timeSeries", e.getValue());
			bodies.put(e.getKey(), MAPPER.writeValueAsString(body));
		}
		return bodies;
	}

	/**
	 * One <code>timeSeries.list</code> call per metric (in parallel). A metric descriptor that does not exist (HTTP 404) is remembered and skipped.
	 * @return metricType -&gt; JSON body
	 */
	private Map<String, String> fetchOneCallPerMetric(String token, String projectId, String databaseId, String startTimeIso, String endTimeIso)
	throws IOException
	{
		Map<String, CompletableFuture<GcpHttpClient.Response>> futures = new LinkedHashMap<>();
		for (String metricType : CLOUDSQL_METRICS)
		{
			if (_unsupportedMetrics.contains(metricType))
				continue;

			String filter = "resource.type = \"cloudsql_database\""
				+ " AND resource.labels.database_id = \"" + databaseId + "\""
				+ " AND metric.type = \"" + metricType + "\"";

			String url = MONITORING_BASE_URL + encode(projectId) + "/timeSeries"
				+ "?filter=" + encode(filter)
				+ "&interval.startTime=" + encode(startTimeIso)
				+ "&interval.endTime=" + encode(endTimeIso)
				+ "&pageSize=20";

			futures.put(metricType, _httpClient.getAsync(url, token, Duration.ofSeconds(15)));
		}

		// Wait for all parallel requests
		try
		{
			CompletableFuture.allOf(futures.values().toArray(new CompletableFuture[0])).join();
		}
		catch (Exception ex)
		{
			throw new IOException("Failed fetching GCP Cloud Monitoring metrics for '" + databaseId + "': " + ex.getMessage(), ex);
		}

		Map<String, String> bodies = new LinkedHashMap<>();
		String firstError = null;
		for (Map.Entry<String, CompletableFuture<GcpHttpClient.Response>> entry : futures.entrySet())
		{
			String metricType = entry.getKey();
			GcpHttpClient.Response resp = entry.getValue().join();
			int status = resp.statusCode();

			if (status == 200)
				bodies.put(metricType, resp.body());
			else if (status == 404 || status == 400)
			{
				if (status == 404)
					_unsupportedMetrics.add(metricType);
				if (_logger.isDebugEnabled())
					_logger.debug("Metric '" + metricType + "' returned HTTP " + status + " (ignored).");
			}
			else if (firstError == null)
				firstError = "HTTP " + status + " for " + metricType + ": " + resp.body();
		}

		if (bodies.isEmpty() && firstError != null)
			throw new IOException("GCP Cloud Monitoring API failed: " + firstError);

		return bodies;
	}

	private GcpHttpClient.Response send(String url, String token)
	throws IOException
	{
		return _httpClient.get(url, token, Duration.ofSeconds(15));
	}

	/**
	 * Parse a single <code>timeSeries.list</code> JSON response into {@link CloudMetricsSnapshot}.
	 * Package-private for unit testing.
	 */
	Instant parseMetricResponse(String metricType, String jsonBody, CloudMetricsSnapshot snap)
	{
		if (StringUtil.isNullOrBlank(jsonBody))
			return null;

		try
		{
			JsonNode root = MAPPER.readTree(jsonBody);
			JsonNode timeSeriesArr = root.path("timeSeries");
			if (!timeSeriesArr.isArray() || timeSeriesArr.isEmpty())
				return null;

			Instant latestTime = null;

			// Accumulators for metrics that may return multiple labeled time series
			double cpuUsageSum        = 0.0; boolean hasCpuUsage    = false;
			double swapPagesInSum     = 0.0; boolean hasSwapIn      = false;
			double swapPagesOutSum    = 0.0; boolean hasSwapOut     = false;
			double diskReadOpsSum     = 0.0; boolean hasReadOps     = false;
			double diskWriteOpsSum    = 0.0; boolean hasWriteOps    = false;
			double diskReadBytesSum   = 0.0; boolean hasReadBytes   = false;
			double diskWriteBytesSum  = 0.0; boolean hasWriteBytes  = false;
			double netRxBytesSum      = 0.0; boolean hasNetRx       = false;
			double netTxBytesSum      = 0.0; boolean hasNetTx       = false;
			long   diskLogBytesSum    = snap.getDiskLogBytes();
			long   diskOtherBytesSum  = snap.getDiskOtherBytes();

			for (JsonNode ts : timeSeriesArr)
			{
				// Extract region from resource.labels.region if not yet set
				String region = ts.path("resource").path("labels").path("region").asText("");
				if (StringUtil.hasValue(region) && StringUtil.isNullOrBlank(snap.getRegion()))
				{
					snap.setRegion(region);
					_cachedRegion = region;
				}

				String valueKind = ts.path("metricKind").asText("GAUGE");
				JsonNode metricLabels = ts.path("metric").path("labels");
				JsonNode points = ts.path("points");
				if (!points.isArray() || points.isEmpty())
					continue;

				// Points are ordered newest-first (index 0 is most recent)
				JsonNode latestPoint = points.get(0);
				JsonNode interval    = latestPoint.path("interval");
				String   startStr    = interval.path("startTime").asText("");
				String   endStr      = interval.path("endTime").asText("");

				Instant endInstant = StringUtil.hasValue(endStr) ? Instant.parse(endStr) : null;
				if (endInstant != null && (latestTime == null || endInstant.isAfter(latestTime)))
				{
					latestTime = endInstant;
				}

				double periodSec = 60.0;
				if (StringUtil.hasValue(startStr) && StringUtil.hasValue(endStr))
				{
					long diffSec = Duration.between(Instant.parse(startStr), endInstant).getSeconds();
					if (diffSec > 0)
						periodSec = diffSec;
				}

				JsonNode valNode = latestPoint.path("value");
				double doubleVal = extractDoubleValue(valNode);
				long   longVal   = extractLongValue(valNode);

				double ratePerSec = "DELTA".equalsIgnoreCase(valueKind) ? (doubleVal / periodSec) : doubleVal;

				switch (metricType)
				{
					case "cloudsql.googleapis.com/database/cpu/utilization":
						snap.setCpuUtilizationPct(doubleVal <= 1.5 ? doubleVal * 100.0 : doubleVal);
						break;

					case "cloudsql.googleapis.com/database/cpu/reserved_cores":
						snap.setCpuReservedCores((int) Math.round(doubleVal));
						break;

					case "cloudsql.googleapis.com/database/cpu/usage_time":
						cpuUsageSum += ratePerSec;
						hasCpuUsage  = true;
						break;

					case "cloudsql.googleapis.com/database/memory/quota":
						snap.setMemoryQuotaBytes(longVal);
						break;

					case "cloudsql.googleapis.com/database/memory/usage":
						snap.setMemoryUsageBytes(longVal);
						break;

					case "cloudsql.googleapis.com/database/memory/total_usage":
						snap.setMemoryTotalUsageBytes(longVal);
						break;

					case "cloudsql.googleapis.com/database/memory/utilization":
						snap.setMemoryUtilizationPct(doubleVal <= 1.5 ? doubleVal * 100.0 : doubleVal);
						break;

					case "cloudsql.googleapis.com/database/memory/components":
					{
						String comp = metricLabels.path("component").asText("");
						// memory/components reports percentage (0-100) of memory quota; defer byte conversion to computeDerivedFields()
						// so parse order relative to database/memory/quota never matters!
						if (doubleVal <= 100.0)
						{
							if      ("Usage".equalsIgnoreCase(comp)) snap.setMemoryCompUsagePct(doubleVal);
							else if ("Cache".equalsIgnoreCase(comp)) snap.setMemoryCompCachePct(doubleVal);
							else if ("Free" .equalsIgnoreCase(comp)) snap.setMemoryCompFreePct(doubleVal);
						}
						else
						{
							if      ("Usage".equalsIgnoreCase(comp)) snap.setMemoryUsageBytes(longVal);
							else if ("Cache".equalsIgnoreCase(comp)) snap.setMemoryCacheBytes(longVal);
							else if ("Free" .equalsIgnoreCase(comp)) snap.setMemoryFreeBytes(longVal);
						}
						break;
					}

					case "cloudsql.googleapis.com/database/swap/bytes_used":
					case "cloudsql.googleapis.com/database/memory/swap_utilization":
						snap.setSwapUsedBytes(longVal);
						break;

					case "cloudsql.googleapis.com/database/swap/pages_swapped_in_count":
						swapPagesInSum += ratePerSec;
						hasSwapIn       = true;
						break;

					case "cloudsql.googleapis.com/database/swap/pages_swapped_out_count":
						swapPagesOutSum += ratePerSec;
						hasSwapOut       = true;
						break;

					case "cloudsql.googleapis.com/database/data_cache/quota":
						snap.setDataCacheQuotaBytes(longVal);
						break;

					case "cloudsql.googleapis.com/database/data_cache/bytes_used":
						snap.setDataCacheBytesUsed(longVal);
						break;

					case "cloudsql.googleapis.com/database/disk/read_ops_count":
						diskReadOpsSum += ratePerSec;
						hasReadOps      = true;
						break;

					case "cloudsql.googleapis.com/database/disk/write_ops_count":
						diskWriteOpsSum += ratePerSec;
						hasWriteOps      = true;
						break;

					case "cloudsql.googleapis.com/database/disk/read_bytes_count":
						diskReadBytesSum += ratePerSec;
						hasReadBytes      = true;
						break;

					case "cloudsql.googleapis.com/database/disk/write_bytes_count":
						diskWriteBytesSum += ratePerSec;
						hasWriteBytes      = true;
						break;

					case "cloudsql.googleapis.com/database/disk/provisioning/iops":
					{
						String ioType = metricLabels.path("io_type").asText("");
						if      ("read" .equalsIgnoreCase(ioType)) snap.setDiskReadOpsQuota(longVal);
						else if ("write".equalsIgnoreCase(ioType)) snap.setDiskWriteOpsQuota(longVal);
						else                                       snap.setDiskProvisionedIops(longVal);
						break;
					}

					case "cloudsql.googleapis.com/database/disk/provisioning/throughput":
					{
						// Hyperdisk provisioned throughput is configured in MiB/s (e.g. 140..2400); values >= 1,000,000 are already Bytes/s
						long bytesPerSec = (longVal > 0L && longVal < 1_000_000L) ? (longVal * 1024L * 1024L) : longVal;
						String ioType = metricLabels.path("io_type").asText("");
						if      ("read" .equalsIgnoreCase(ioType)) snap.setDiskReadBytesQuota(bytesPerSec);
						else if ("write".equalsIgnoreCase(ioType)) snap.setDiskWriteBytesQuota(bytesPerSec);
						else                                       snap.setDiskProvisionedThroughputBytes(bytesPerSec);
						break;
					}

					case "cloudsql.googleapis.com/database/disk/read_ops_quota":
						snap.setDiskReadOpsQuota(longVal);
						break;

					case "cloudsql.googleapis.com/database/disk/write_ops_quota":
						snap.setDiskWriteOpsQuota(longVal);
						break;

					case "cloudsql.googleapis.com/database/disk/read_bytes_quota":
						snap.setDiskReadBytesQuota(longVal);
						break;

					case "cloudsql.googleapis.com/database/disk/write_bytes_quota":
						snap.setDiskWriteBytesQuota(longVal);
						break;

					case "cloudsql.googleapis.com/database/disk/quota":
						snap.setDiskQuotaBytes(longVal);
						break;

					case "cloudsql.googleapis.com/database/disk/bytes_used":
						snap.setDiskBytesUsed(longVal);
						break;

					case "cloudsql.googleapis.com/database/disk/utilization":
						snap.setDiskUtilizationPct(doubleVal <= 1.5 ? doubleVal * 100.0 : doubleVal);
						break;

					case "cloudsql.googleapis.com/database/disk/bytes_used_by_data_type":
					{
						String dataType = metricLabels.path("data_type").asText("");
						if ("data".equalsIgnoreCase(dataType))
							snap.setDiskDataBytes(longVal);
						else if ("binlog".equalsIgnoreCase(dataType) || "wal".equalsIgnoreCase(dataType))
							snap.setDiskBinlogBytes(longVal);
						else if ("tmp_data".equalsIgnoreCase(dataType) || "tmp".equalsIgnoreCase(dataType))
							snap.setDiskTmpBytes(longVal);
						else if ("slow_log".equalsIgnoreCase(dataType) || "general_log".equalsIgnoreCase(dataType) || "log".equalsIgnoreCase(dataType))
							diskLogBytesSum += longVal;
						else if ("other".equalsIgnoreCase(dataType))
							diskOtherBytesSum += longVal;
						break;
					}

					case "cloudsql.googleapis.com/database/network/received_bytes_count":
						netRxBytesSum += ratePerSec;
						hasNetRx       = true;
						break;

					case "cloudsql.googleapis.com/database/network/sent_bytes_count":
						netTxBytesSum += ratePerSec;
						hasNetTx       = true;
						break;

					case "cloudsql.googleapis.com/database/network/connections":
						snap.setActiveConnections((int) longVal);
						break;

					case "cloudsql.googleapis.com/database/state":
					{
						String strVal = valNode.path("stringValue").asText("");
						if (StringUtil.hasValue(strVal))
							snap.setInstanceState(strVal);
						break;
					}

					case "cloudsql.googleapis.com/database/up":
						snap.setInstanceUp(extractBooleanValue(valNode));
						break;

					case "cloudsql.googleapis.com/database/available_for_failover":
						snap.setAvailableForFailover(Boolean.valueOf(extractBooleanValue(valNode)));
						break;

					case "cloudsql.googleapis.com/database/replication/replica_lag":
						snap.setReplicaLagSec(doubleVal);
						break;

					case "cloudsql.googleapis.com/database/replication/network_lag":
						snap.setNetworkLagSec(doubleVal);
						break;
				}
			}

			if (hasCpuUsage)   snap.setCpuUsageTimeSecPerS(cpuUsageSum);
			if (hasSwapIn)     snap.setSwapPagesInPerSec(swapPagesInSum);
			if (hasSwapOut)    snap.setSwapPagesOutPerSec(swapPagesOutSum);
			if (hasReadOps)    snap.setDiskReadOpsPerSec(diskReadOpsSum);
			if (hasWriteOps)   snap.setDiskWriteOpsPerSec(diskWriteOpsSum);
			if (hasReadBytes)  snap.setDiskReadBytesPerSec(diskReadBytesSum);
			if (hasWriteBytes) snap.setDiskWriteBytesPerSec(diskWriteBytesSum);
			if (hasNetRx)      snap.setNetRxBytesPerSec(netRxBytesSum);
			if (hasNetTx)      snap.setNetTxBytesPerSec(netTxBytesSum);
			if (diskLogBytesSum   > 0) snap.setDiskLogBytes(diskLogBytesSum);
			if (diskOtherBytesSum > 0) snap.setDiskOtherBytes(diskOtherBytesSum);

			return latestTime;
		}
		catch (Exception ex)
		{
			_logger.debug("Failed parsing metric response for '" + metricType + "': " + ex.getMessage());
			return null;
		}
	}

	/**
	 * Optionally query Cloud SQL Admin API for instance tier, databaseVersion, and region.
	 * Silently ignored if the service account only has monitoring.viewer / logging.viewer roles.
	 */
	private void fetchInstanceMetadataOptional(String token)
	{
		try
		{
			String url = SQLADMIN_BASE_URL + encode(_config.getProjectId())
				+ "/instances/" + encode(_config.getInstanceId());

			GcpHttpClient.Response resp = _httpClient.get(url, token, Duration.ofSeconds(8));
			if (resp.statusCode() == 200)
			{
				JsonNode root = MAPPER.readTree(resp.body());
				_cachedDbVersion = root.path("databaseVersion").asText("");
				_cachedRegion    = root.path("region").asText("");
				String tier      = root.path("settings").path("tier").asText("");
				String edition   = root.path("settings").path("edition").asText("");
				if (StringUtil.hasValue(tier))
				{
					_cachedTier = StringUtil.hasValue(edition) ? (tier + " (" + edition + ")") : tier;
				}
			}
		}
		catch (Exception ex)
		{
			if (_logger.isDebugEnabled())
				_logger.debug("Optional Cloud SQL Admin metadata lookup skipped: " + ex.getMessage());
		}
	}

	private static double extractDoubleValue(JsonNode valNode)
	{
		if (valNode == null || valNode.isMissingNode())
			return 0.0;
		if (valNode.has("doubleValue"))
			return valNode.get("doubleValue").asDouble(0.0);
		if (valNode.has("int64Value"))
			return Double.parseDouble(valNode.get("int64Value").asText("0"));
		if (valNode.has("boolValue"))
			return valNode.get("boolValue").asBoolean(false) ? 1.0 : 0.0;
		return 0.0;
	}

	private static long extractLongValue(JsonNode valNode)
	{
		if (valNode == null || valNode.isMissingNode())
			return 0L;
		if (valNode.has("int64Value"))
			return Long.parseLong(valNode.get("int64Value").asText("0"));
		if (valNode.has("doubleValue"))
			return Math.round(valNode.get("doubleValue").asDouble(0.0));
		if (valNode.has("boolValue"))
			return valNode.get("boolValue").asBoolean(false) ? 1L : 0L;
		return 0L;
	}

	private static boolean extractBooleanValue(JsonNode valNode)
	{
		if (valNode == null || valNode.isMissingNode())
			return false;
		if (valNode.has("boolValue"))
			return valNode.get("boolValue").asBoolean(false);
		if (valNode.has("int64Value"))
			return Long.parseLong(valNode.get("int64Value").asText("0")) > 0L;
		if (valNode.has("doubleValue"))
			return valNode.get("doubleValue").asDouble(0.0) > 0.0;
		return false;
	}

	private static String encode(String s)
	{
		return URLEncoder.encode(s != null ? s : "", StandardCharsets.UTF_8);
	}
}

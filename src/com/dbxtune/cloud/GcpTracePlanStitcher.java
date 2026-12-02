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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Stitches a Google Cloud Trace v1 {@code Trace} JSON payload (flat {@code spans[]} array linked by
 * {@code spanId} / {@code parentSpanId}) from Cloud SQL Query Insights into a standard PostgreSQL
 * {@code EXPLAIN (FORMAT JSON)} document compatible with PEV2 ({@code dbxShowplan.js}),
 * {@code TopSqlServlet}, {@code CmActiveStatements}, and {@code PostgresErrorLogBgParser}.
 * <p>
 * All Cloud Trace span label aliases are centralized in this class and normalized (lowercased,
 * slashes/dots/hyphens/spaces mapped to underscores) so adjustments after inspecting a live
 * {@code gcpconntest --listTraces} dump require editing only the alias arrays below.
 */
public class GcpTracePlanStitcher
{
	public static final String SOURCE_NAME = "GcpQueryInsights";

	private static final ObjectMapper MAPPER = new ObjectMapper();

	// -------------------------------------------------------------------------
	// Centralized label alias tables (normalized: lowercase, '/', '.', '-', ' ' -> '_')
	// -------------------------------------------------------------------------
	private static final String[] INSTANCE_LABEL_KEYS = {
		"instance", "database_id", "cloudsql_database_id", "db_instance", "db_instance_id",
		"instance_id", "cloudsql_instance_id", "resource_database_id", "g_co_r_cloudsql_database_database_id"
	};

	private static final String[] DATABASE_LABEL_KEYS = {
		"database", "db_name", "dbname", "db_namespace"
	};

	private static final String[] USER_LABEL_KEYS = {
		"userid", "user", "db_user", "username"
	};

	private static final String[] QUERY_ID_LABEL_KEYS = {
		"query_id", "queryid", "pg_query_id", "pg_queryid", "query_identifier", "db_query_id"
	};

	private static final String[] QUERY_HASH_LABEL_KEYS = {
		"query_hash", "queryhash", "db_query_hash", "db_statement_hash",
		"db_normalized_query_hash", "sql_query_hash", "cloudsql_query_hash", "fingerprint"
	};

	private static final String[] SQL_TEXT_LABEL_KEYS = {
		"normalized_query", "querystring", "query_string", "query_text", "db_statement", "sql",
		"sql_query", "query", "db_query_text", "statement"
	};

	/** Non-EXPLAIN trace/cloud envelope keys that must never be passed through into PostgreSQL Plan nodes. */
	private static final Set<String> ENVELOPE_LABEL_KEYS = Set.of(
		"gcp_project_id", "project_id", "instance", "database", "database_id",
		"userid", "user", "query_hash", "query_id", "queryid", "normalized_query",
		"querystring", "db_statement", "db_name", "db_system", "db_user"
	);

	/** Known integer-typed PostgreSQL EXPLAIN (FORMAT JSON) node properties for pass-through coercion. */
	private static final Set<String> PG_EXPLAIN_INT_FIELDS = Set.of(
		"Plan Rows", "Plan Width", "Actual Loops", "Hash Batches", "Hash Buckets",
		"Original Hash Batches", "Original Hash Buckets", "Peak Memory Usage", "Heap Fetches",
		"Sort Space Used", "Rows Removed by Filter", "Rows Removed by Join Filter",
		"Rows Removed by Index Recheck", "Rows Removed by Conflict Filter",
		"Shared Hit Blocks", "Shared Read Blocks", "Shared Dirtied Blocks", "Shared Written Blocks",
		"Local Hit Blocks", "Local Read Blocks", "Local Dirtied Blocks", "Local Written Blocks",
		"Temp Read Blocks", "Temp Written Blocks", "Workers Planned", "Workers Launched",
		"Exact Heap Blocks", "Lossy Heap Blocks", "Cache Hits", "Cache Misses",
		"Cache Evictions", "Cache Overflows", "WAL Records", "WAL FPI", "WAL Bytes"
	);

	/** Known floating-point PostgreSQL EXPLAIN (FORMAT JSON) node properties for pass-through coercion. */
	private static final Set<String> PG_EXPLAIN_DOUBLE_FIELDS = Set.of(
		"Startup Cost", "Total Cost", "Actual Startup Time", "Actual Total Time",
		"I/O Read Time", "I/O Write Time", "Temp I/O Read Time", "Temp I/O Write Time"
	);

	/** Known boolean PostgreSQL EXPLAIN (FORMAT JSON) node properties for pass-through coercion. */
	private static final Set<String> PG_EXPLAIN_BOOL_FIELDS = Set.of(
		"Parallel Aware", "Async Capable", "Inner Unique", "Single Copy", "Conflicting Tuples"
	);

	private static final String[] EMBEDDED_PLAN_LABEL_KEYS = {
		"query_plan", "explain_plan", "execution_plan", "postgresql_query_plan", "db_plan", "plan_json", "plan"
	};

	private static final String[] NODE_TYPE_LABEL_KEYS = {
		"node_type", "plan_node_type", "operator", "plan_operator", "operation", "plan_type"
	};

	private static final String[] RELATION_LABEL_KEYS = {
		"relation_name", "relation", "table_name", "table", "db_sql_table"
	};

	private static final String[] INDEX_LABEL_KEYS = {
		"index_name", "index"
	};

	private static final String[] ALIAS_LABEL_KEYS = {
		"alias", "relation_alias"
	};

	private static final String[] SCHEMA_LABEL_KEYS = {
		"schema", "schema_name", "namespace"
	};

	private static final String[] JOIN_TYPE_LABEL_KEYS = {
		"join_type"
	};

	private static final String[] STRATEGY_LABEL_KEYS = {
		"strategy"
	};

	private static final String[] PARENT_REL_LABEL_KEYS = {
		"parent_relationship"
	};

	private static final String[] PARALLEL_AWARE_LABEL_KEYS = {
		"parallel_aware"
	};

	private static final String[] STARTUP_COST_LABEL_KEYS = {
		"startup_cost", "plan_startup_cost"
	};

	private static final String[] TOTAL_COST_LABEL_KEYS = {
		"total_cost", "plan_total_cost", "cost"
	};

	private static final String[] PLAN_ROWS_LABEL_KEYS = {
		"plan_rows", "estimated_rows", "est_rows"
	};

	private static final String[] PLAN_WIDTH_LABEL_KEYS = {
		"plan_width", "width"
	};

	private static final String[] ACTUAL_STARTUP_TIME_LABEL_KEYS = {
		"actual_startup_time", "startup_time_ms"
	};

	private static final String[] ACTUAL_TOTAL_TIME_LABEL_KEYS = {
		"actual_total_time", "total_time_ms", "execution_time_ms", "duration_ms"
	};

	private static final String[] ACTUAL_ROWS_LABEL_KEYS = {
		"actual_rows", "rows", "rows_returned", "row_count", "tuples"
	};

	private static final String[] ACTUAL_LOOPS_LABEL_KEYS = {
		"actual_loops", "loops"
	};

	private static final String[] SHARED_HIT_LABEL_KEYS = {
		"shared_hit_blocks", "shared_blks_hit", "shared_hit"
	};

	private static final String[] SHARED_READ_LABEL_KEYS = {
		"shared_read_blocks", "shared_blks_read", "shared_read"
	};

	private static final String[] SHARED_DIRTIED_LABEL_KEYS = {
		"shared_dirtied_blocks", "shared_blks_dirtied", "shared_dirtied"
	};

	private static final String[] SHARED_WRITTEN_LABEL_KEYS = {
		"shared_written_blocks", "shared_blks_written", "shared_written"
	};

	private static final String[] LOCAL_HIT_LABEL_KEYS = {
		"local_hit_blocks", "local_blks_hit"
	};

	private static final String[] LOCAL_READ_LABEL_KEYS = {
		"local_read_blocks", "local_blks_read"
	};

	private static final String[] LOCAL_DIRTIED_LABEL_KEYS = {
		"local_dirtied_blocks", "local_blks_dirtied"
	};

	private static final String[] LOCAL_WRITTEN_LABEL_KEYS = {
		"local_written_blocks", "local_blks_written"
	};

	private static final String[] TEMP_READ_LABEL_KEYS = {
		"temp_read_blocks", "temp_blks_read"
	};

	private static final String[] TEMP_WRITTEN_LABEL_KEYS = {
		"temp_written_blocks", "temp_blks_written"
	};

	private static final String[] IO_READ_TIME_LABEL_KEYS = {
		"i_o_read_time", "io_read_time", "blk_read_time"
	};

	private static final String[] IO_WRITE_TIME_LABEL_KEYS = {
		"i_o_write_time", "io_write_time", "blk_write_time"
	};

	private static final String[] FILTER_LABEL_KEYS = {
		"filter", "plan_filter"
	};

	private static final String[] INDEX_COND_LABEL_KEYS = {
		"index_cond", "index_condition"
	};

	private static final String[] HASH_COND_LABEL_KEYS = {
		"hash_cond", "hash_condition"
	};

	private static final String[] MERGE_COND_LABEL_KEYS = {
		"merge_cond", "merge_condition"
	};

	private static final String[] JOIN_FILTER_LABEL_KEYS = {
		"join_filter"
	};

	private static final String[] RECHECK_COND_LABEL_KEYS = {
		"recheck_cond"
	};

	private static final String[] SORT_KEY_LABEL_KEYS = {
		"sort_key"
	};

	private static final String[] GROUP_KEY_LABEL_KEYS = {
		"group_key"
	};

	private static final String[] SORT_METHOD_LABEL_KEYS = {
		"sort_method"
	};

	private static final String[] SORT_SPACE_USED_LABEL_KEYS = {
		"sort_space_used"
	};

	private static final String[] SORT_SPACE_TYPE_LABEL_KEYS = {
		"sort_space_type"
	};

	private static final String[] ROWS_REMOVED_BY_FILTER_LABEL_KEYS = {
		"rows_removed_by_filter"
	};

	/** Known PostgreSQL EXPLAIN operator prefixes for recognizing plan-node spans from span.name. */
	private static final String[] KNOWN_PG_PLAN_OPERATORS = {
		"Index Only Scan", "Index Scan", "Bitmap Index Scan", "Bitmap Heap Scan",
		"Seq Scan", "Parallel Seq Scan", "Parallel Index Scan", "Parallel Index Only Scan",
		"Parallel Bitmap Heap Scan", "Tid Scan", "Tid Range Scan", "Subquery Scan",
		"Function Scan", "Table Function Scan", "Values Scan", "CTE Scan", "Named Tuplestore Scan",
		"WorkTable Scan", "Foreign Scan", "Custom Scan", "Sample Scan",
		"Hash Join", "Parallel Hash Join", "Nested Loop", "Merge Join",
		"HashAggregate", "GroupAggregate", "MixedAggregate", "Aggregate", "Partial Aggregate", "Finalize Aggregate",
		"Incremental Sort", "Sort", "Limit", "LockRows", "Unique", "Group", "WindowAgg",
		"Hash", "Parallel Hash", "Materialize", "Memoize", "Result", "ProjectSet",
		"Append", "Parallel Append", "Merge Append", "Recursive Union", "BitmapAnd", "BitmapOr",
		"Gather Merge", "Gather", "ModifyTable", "Insert", "Update", "Delete", "Merge",
		"SetOp", "Bitmap Scan"
	};

	// Matches patterns like "Index Scan on orders_cust_idx" or "Seq Scan on public.orders o"
	private static final Pattern PAT_SCAN_ON_USING = Pattern.compile(
		"^(Index Only Scan|Index Scan|Bitmap Index Scan|Parallel Index Only Scan|Parallel Index Scan)"
		+ "\\s+(?:Backward\\s+)?using\\s+([^\\s(]+)(?:\\s+on\\s+([^\\s(]+))?.*",
		Pattern.CASE_INSENSITIVE);

	private static final Pattern PAT_SCAN_ON = Pattern.compile(
		"^(.+?)\\s+on\\s+([^\\s(]+)(?:\\s+([^\\s(]+))?.*$",
		Pattern.CASE_INSENSITIVE);

	private static final Pattern PAT_BLOCK_COMMENTS = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
	private static final Pattern PAT_LINE_COMMENTS  = Pattern.compile("--[^\\r\\n]*");
	private static final Pattern PAT_PG_PARAM       = Pattern.compile("\\$\\d+");
	private static final Pattern PAT_WHITESPACE     = Pattern.compile("\\s+");
	private static final Pattern PAT_PUNCT_SPACE    = Pattern.compile("\\s*([,()])\\s*");

	/**
	 * Attempt to stitch a Cloud Trace v1 {@code Trace} JSON node into a {@link CloudQueryPlan}.
	 * Returns {@code null} if the trace does not look like a PostgreSQL query execution plan
	 * for the configured Cloud SQL instance.
	 */
	public static CloudQueryPlan stitchTrace(JsonNode trace, String expectedInstanceId, String expectedDatabaseId)
	{
		if (trace == null || !trace.isObject())
			return null;

		JsonNode spansNode = trace.path("spans");
		if (!spansNode.isArray() || spansNode.isEmpty())
			return null;

		String traceId = trace.path("traceId").asText("");

		List<SpanInfo> spans = new ArrayList<>(spansNode.size());
		Map<String, SpanInfo> spanById = new HashMap<>();
		for (JsonNode s : spansNode)
		{
			SpanInfo info = new SpanInfo(s);
			spans.add(info);
			if (StringUtil.hasValue(info.spanId))
				spanById.put(info.spanId, info);
		}
		spans.sort(Comparator.comparing(s -> s.startTimeIso));

		// Check instance filter: if the trace explicitly names a different Cloud SQL instance, skip it
		if (!matchesExpectedInstance(spans, expectedInstanceId, expectedDatabaseId))
			return null;

		// Build parent -> children adjacency list
		Map<String, List<SpanInfo>> childrenByParent = new LinkedHashMap<>();
		List<SpanInfo> roots = new ArrayList<>();
		for (SpanInfo s : spans)
		{
			if (StringUtil.isNullOrBlank(s.parentSpanId) || "0".equals(s.parentSpanId) || !spanById.containsKey(s.parentSpanId))
				roots.add(s);
			else
				childrenByParent.computeIfAbsent(s.parentSpanId, k -> new ArrayList<>()).add(s);
		}

		// Extract trace-wide query metadata (query_id, query_hash, SQL text, database, user, capture timestamp)
		String queryId   = firstLabelAcrossSpans(spans, QUERY_ID_LABEL_KEYS);
		String queryHash = firstLabelAcrossSpans(spans, QUERY_HASH_LABEL_KEYS);
		String sqlText   = firstLabelAcrossSpans(spans, SQL_TEXT_LABEL_KEYS);
		String dbName    = firstLabelAcrossSpans(spans, DATABASE_LABEL_KEYS);
		String dbUser    = firstLabelAcrossSpans(spans, USER_LABEL_KEYS);

		Instant minStart = null;
		Instant maxEnd   = null;
		double  queryEnvelopeDurMs = -1.0;
		boolean traceHasExplicitActualTiming = false;
		for (SpanInfo s : spans)
		{
			if (s.startInstant != null && (minStart == null || s.startInstant.isBefore(minStart))) minStart = s.startInstant;
			if (s.endInstant   != null && (maxEnd   == null || s.endInstant.isAfter(maxEnd)))      maxEnd   = s.endInstant;
			if (queryEnvelopeDurMs < 0 && isQueryEnvelopeSpan(s) && s.durationMs >= 0)
				queryEnvelopeDurMs = round3(s.durationMs);
			if (!traceHasExplicitActualTiming
				&& (StringUtil.hasValue(s.firstLabel(ACTUAL_TOTAL_TIME_LABEL_KEYS))
					|| StringUtil.hasValue(s.firstLabel(ACTUAL_LOOPS_LABEL_KEYS))))
			{
				traceHasExplicitActualTiming = true;
			}
		}
		double spanRangeDurMs = (minStart != null && maxEnd != null)
			? round3(Duration.between(minStart, maxEnd).toNanos() / 1_000_000.0)
			: -1.0;
		double traceDurMs = (queryEnvelopeDurMs >= 0) ? queryEnvelopeDurMs : spanRangeDurMs;

		// Case 4 fast-path: if any span directly embeds a PostgreSQL EXPLAIN JSON or text plan in a label
		String embeddedPlan = firstLabelAcrossSpans(spans, EMBEDDED_PLAN_LABEL_KEYS);
		if (StringUtil.hasValue(embeddedPlan) && looksLikeEmbeddedPgPlan(embeddedPlan))
		{
			String normalizedPlan = normalizeEmbeddedPlan(embeddedPlan, queryId, queryHash, sqlText, traceId, traceDurMs);
			return new CloudQueryPlan(
				normalizeSignedQueryIdOrEmpty(queryId),
				queryHash,
				sqlText,
				normalizedPlan,
				SOURCE_NAME,
				traceId,
				minStart,
				traceDurMs);
		}

		// Find the root plan-operator span(s) in the tree
		List<SpanInfo> planRoots = findPlanRootSpans(roots, childrenByParent);
		if (planRoots.isEmpty())
			return null;

		// Build the PostgreSQL EXPLAIN (FORMAT JSON) Plan tree
		Set<String> visited = new HashSet<>();
		ObjectNode rootPlanNode;
		if (planRoots.size() == 1)
		{
			rootPlanNode = buildPlanNode(planRoots.get(0), childrenByParent, visited, traceHasExplicitActualTiming);
		}
		else
		{
			// Multiple top-level operator spans under a query envelope -> wrap cleanly in a synthetic root Result node
			rootPlanNode = MAPPER.createObjectNode();
			rootPlanNode.put("Node Type", "Result");
			if (traceDurMs >= 0)
			{
				rootPlanNode.put("Actual Total Time", traceDurMs);
				rootPlanNode.put("Actual Loops", 1L);
			}
			ArrayNode childPlans = MAPPER.createArrayNode();
			for (SpanInfo pr : planRoots)
				childPlans.add(buildPlanNode(pr, childrenByParent, visited, traceHasExplicitActualTiming));
			rootPlanNode.set("Plans", childPlans);
		}

		// Compute execution time: prefer root plan node's Actual Total Time (accurate even when CTE subplans
		// have synthetic Cloud Trace timestamps extending past the root span), then query-envelope duration.
		double execMs = rootPlanNode.has("Actual Total Time")
			? rootPlanNode.path("Actual Total Time").asDouble(-1.0)
			: traceDurMs;

		// Wrap in standard auto_explain / PEV2-compatible top-level JSON object
		ObjectNode doc = MAPPER.createObjectNode();
		if (StringUtil.hasValue(sqlText))
			doc.put("Query Text", sqlText);

		String signedQueryId = normalizeSignedQueryIdOrEmpty(queryId);
		if (StringUtil.hasValue(signedQueryId))
		{
			try
			{
				doc.put("Query Identifier", Long.parseLong(signedQueryId));
			}
			catch (NumberFormatException ignore)
			{
				doc.put("Query Identifier", signedQueryId);
			}
		}

		doc.set("Plan", rootPlanNode);
		if (execMs >= 0)
			doc.put("Execution Time", round3(execMs));

		doc.put("Source", "GCP Cloud SQL Query Insights (Cloud Trace)");
		if (StringUtil.hasValue(traceId))
			doc.put("Trace Id", traceId);
		if (StringUtil.hasValue(queryHash))
			doc.put("Query Hash", queryHash);
		if (StringUtil.hasValue(dbName))
			doc.put("Database", dbName);
		if (StringUtil.hasValue(dbUser))
			doc.put("User", dbUser);

		String planJson;
		try
		{
			planJson = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(doc);
		}
		catch (Exception ex)
		{
			planJson = doc.toString();
		}

		return new CloudQueryPlan(signedQueryId, queryHash, sqlText, planJson, SOURCE_NAME, traceId, minStart, execMs);
	}

	/**
	 * Check whether a Cloud SQL {@code query_hash} (or {@code query_id}) matches a PostgreSQL
	 * signed int64 {@code queryid} in any common representation: signed decimal, unsigned decimal,
	 * or 16-char / unpadded hexadecimal (with or without {@code 0x} prefix).
	 */
	public static boolean queryHashMatchesPgQueryId(String pgQueryId, String traceHashOrId)
	{
		if (StringUtil.isNullOrBlank(pgQueryId) || StringUtil.isNullOrBlank(traceHashOrId))
			return false;

		String pgTrim    = pgQueryId.trim();
		String traceTrim = traceHashOrId.trim();
		if (pgTrim.equalsIgnoreCase(traceTrim))
			return true;

		long pgLong;
		try
		{
			pgLong = Long.parseLong(pgTrim);
		}
		catch (NumberFormatException ex)
		{
			return false;
		}

		// Unsigned int64 decimal representation
		if (traceTrim.equals(Long.toUnsignedString(pgLong)))
			return true;

		// Hex representation (with or without 0x, with or without leading zeros)
		String hexCandidate = traceTrim;
		if (hexCandidate.startsWith("0x") || hexCandidate.startsWith("0X"))
			hexCandidate = hexCandidate.substring(2);

		if (hexCandidate.length() >= 1 && hexCandidate.length() <= 16 && isHexString(hexCandidate))
		{
			try
			{
				long parsedHex = Long.parseUnsignedLong(hexCandidate, 16);
				if (parsedHex == pgLong)
					return true;
			}
			catch (NumberFormatException ignore)
			{
			}
		}

		return false;
	}

	/**
	 * Produce all canonical lookup keys for a PostgreSQL signed int64 {@code queryid}
	 * (signed decimal, unsigned decimal, and 16-char zero-padded lowercase hex).
	 */
	public static List<String> canonicalLookupKeysForPgQueryId(String pgQueryId)
	{
		if (StringUtil.isNullOrBlank(pgQueryId))
			return Collections.emptyList();

		String trimmed = pgQueryId.trim();
		List<String> keys = new ArrayList<>(3);
		keys.add(trimmed);
		try
		{
			long qid = Long.parseLong(trimmed);
			String unsigned = Long.toUnsignedString(qid);
			if (!unsigned.equals(trimmed))
				keys.add(unsigned);
			String hex16 = String.format(Locale.US, "%016x", qid);
			keys.add(hex16);
		}
		catch (NumberFormatException ignore)
		{
		}
		return keys;
	}

	/**
	 * Normalize a provider {@code query_hash} to a canonical lowercase lookup key
	 * (stripping optional {@code 0x} and zero-padding hex hashes to 16 chars when purely hex).
	 */
	public static String canonicalizeQueryHash(String rawHash)
	{
		if (StringUtil.isNullOrBlank(rawHash))
			return "";

		String s = rawHash.trim();
		if (s.startsWith("0x") || s.startsWith("0X"))
		{
			String hex = s.substring(2).toLowerCase(Locale.US);
			if (hex.length() <= 16 && isHexString(hex))
				return String.format(Locale.US, "%016x", Long.parseUnsignedLong(hex, 16));
			return hex;
		}
		// Keep negative decimal as-is
		if (s.startsWith("-"))
			return s;
		// Purely decimal digits: keep as-is unless length==16 with hex letters
		if (isDecimalDigits(s))
			return s;
		String lower = s.toLowerCase(Locale.US);
		if (lower.length() <= 16 && isHexString(lower))
			return String.format(Locale.US, "%016x", Long.parseUnsignedLong(lower, 16));
		return lower;
	}

	/**
	 * Normalize a SQL string for fallback matching between {@code pg_stat_statements.query}
	 * and Cloud SQL Query Insights {@code querystring} (strips SQL comments including sqlcommenter,
	 * maps {@code $1}/{@code $2} and {@code ?} to {@code ?}, collapses whitespace, lowercases).
	 */
	public static String normalizeSqlForMatching(String sql)
	{
		if (StringUtil.isNullOrBlank(sql))
			return "";

		String s = PAT_BLOCK_COMMENTS.matcher(sql).replaceAll(" ");
		s = PAT_LINE_COMMENTS.matcher(s).replaceAll(" ");
		s = PAT_PG_PARAM.matcher(s).replaceAll("?");
		s = PAT_WHITESPACE.matcher(s).replaceAll(" ").trim().toLowerCase(Locale.US);
		s = PAT_PUNCT_SPACE.matcher(s).replaceAll("$1");
		while (s.endsWith(";"))
			s = s.substring(0, s.length() - 1).trim();
		return s;
	}

	/**
	 * Prefix-aware matching between two already-normalized SQL strings.
	 * Handles Cloud SQL Query Insights truncating {@code normalized_query} at {@code queryStringLength}
	 * (default 1024 bytes, potentially mid-identifier or mid-placeholder).
	 */
	public static boolean normalizedSqlMatches(String pgNormSql, String traceNormSql)
	{
		if (StringUtil.isNullOrBlank(pgNormSql) || StringUtil.isNullOrBlank(traceNormSql))
			return false;
		if (pgNormSql.equals(traceNormSql))
			return true;

		// Strip trailing '$' if queryStringLength truncated right between '$' and a parameter digit
		String a = pgNormSql.endsWith("$")    ? pgNormSql.substring(0, pgNormSql.length() - 1)       : pgNormSql;
		String b = traceNormSql.endsWith("$") ? traceNormSql.substring(0, traceNormSql.length() - 1) : traceNormSql;

		if (b.length() >= 80 && a.startsWith(b))
			return true;
		if (a.length() >= 80 && b.startsWith(a))
			return true;

		return false;
	}

	// -------------------------------------------------------------------------
	// Internal tree-stitching helpers
	// -------------------------------------------------------------------------

	private static boolean matchesExpectedInstance(List<SpanInfo> spans, String expectedInstanceId, String expectedDatabaseId)
	{
		if (StringUtil.isNullOrBlank(expectedInstanceId) && StringUtil.isNullOrBlank(expectedDatabaseId))
			return true;

		String instLower = expectedInstanceId != null ? expectedInstanceId.toLowerCase(Locale.US) : "";
		String dbIdLower = expectedDatabaseId != null ? expectedDatabaseId.toLowerCase(Locale.US) : "";

		boolean sawAnyInstanceLabel = false;
		for (SpanInfo s : spans)
		{
			String instVal = s.firstLabel(INSTANCE_LABEL_KEYS);
			if (StringUtil.hasValue(instVal))
			{
				sawAnyInstanceLabel = true;
				String vLower = instVal.toLowerCase(Locale.US);
				if ((StringUtil.hasValue(dbIdLower) && vLower.contains(dbIdLower))
					|| (StringUtil.hasValue(instLower) && (vLower.equals(instLower) || vLower.endsWith(":" + instLower) || vLower.contains("/" + instLower))))
				{
					return true;
				}
			}
		}
		// If no span explicitly declared an instance label, allow plan-node detection to decide
		return !sawAnyInstanceLabel;
	}

	private static List<SpanInfo> findPlanRootSpans(List<SpanInfo> roots, Map<String, List<SpanInfo>> childrenByParent)
	{
		List<SpanInfo> result = new ArrayList<>();
		Set<String> visited = new HashSet<>();
		for (SpanInfo root : roots)
			collectPlanRoots(root, childrenByParent, visited, result);
		return result;
	}

	private static void collectPlanRoots(SpanInfo span, Map<String, List<SpanInfo>> childrenByParent, Set<String> visited, List<SpanInfo> out)
	{
		if (StringUtil.hasValue(span.spanId) && !visited.add(span.spanId))
			return;

		if (isPlanOperatorSpan(span))
		{
			out.add(span);
			return; // children of a plan operator belong inside this operator's subtree
		}

		List<SpanInfo> children = childrenByParent.getOrDefault(span.spanId, Collections.emptyList());
		if (!children.isEmpty())
		{
			// If this span looks like a SQL query envelope (has query_hash/query_id/sql) and none of its
			// descendants have recognized PG operator names, still check if children are plan nodes by structure
			int before = out.size();
			for (SpanInfo child : children)
				collectPlanRoots(child, childrenByParent, visited, out);

			if (out.size() == before && isQueryEnvelopeSpan(span))
			{
				for (SpanInfo child : children)
				{
					if (hasPlanMetricLabels(child))
						out.add(child);
				}
			}
		}
	}

	private static boolean isPlanOperatorSpan(SpanInfo span)
	{
		if (StringUtil.hasValue(span.firstLabel(NODE_TYPE_LABEL_KEYS)))
			return true;

		if (detectPgOperatorFromName(span.name) != null)
			return true;

		return false;
	}

	private static boolean isQueryEnvelopeSpan(SpanInfo span)
	{
		return StringUtil.hasValue(span.firstLabel(QUERY_HASH_LABEL_KEYS))
			|| StringUtil.hasValue(span.firstLabel(QUERY_ID_LABEL_KEYS))
			|| StringUtil.hasValue(span.firstLabel(SQL_TEXT_LABEL_KEYS));
	}

	private static boolean hasPlanMetricLabels(SpanInfo span)
	{
		return StringUtil.hasValue(span.firstLabel(ACTUAL_ROWS_LABEL_KEYS))
			|| StringUtil.hasValue(span.firstLabel(PLAN_ROWS_LABEL_KEYS))
			|| StringUtil.hasValue(span.firstLabel(TOTAL_COST_LABEL_KEYS))
			|| StringUtil.hasValue(span.firstLabel(SHARED_HIT_LABEL_KEYS))
			|| StringUtil.hasValue(span.firstLabel(RELATION_LABEL_KEYS));
	}

	private static ObjectNode buildPlanNode(SpanInfo span, Map<String, List<SpanInfo>> childrenByParent, Set<String> visited, boolean traceHasExplicitActualTiming)
	{
		if (StringUtil.hasValue(span.spanId))
			visited.add(span.spanId);

		ObjectNode node = MAPPER.createObjectNode();

		// 1. Node Type + optional relation/index parsed from span.name
		String nodeType = span.firstLabel(NODE_TYPE_LABEL_KEYS);
		String parsedRelation = null;
		String parsedIndex    = null;
		String parsedAlias    = null;

		if (StringUtil.isNullOrBlank(nodeType))
		{
			String detected = detectPgOperatorFromName(span.name);
			nodeType = StringUtil.hasValue(detected) ? detected : (StringUtil.hasValue(span.name) ? span.name.trim() : "Unknown");
		}

		// Parse "Index Scan using idx on tbl" or "Seq Scan on tbl alias" when labels omit relation/index
		if (StringUtil.hasValue(span.name))
		{
			Matcher mUsing = PAT_SCAN_ON_USING.matcher(span.name.trim());
			if (mUsing.matches())
			{
				parsedIndex    = cleanIdent(mUsing.group(2));
				parsedRelation = cleanIdent(mUsing.group(3));
			}
			else
			{
				Matcher mOn = PAT_SCAN_ON.matcher(span.name.trim());
				if (mOn.matches())
				{
					String target = cleanIdent(mOn.group(2));
					if (nodeType.toLowerCase(Locale.US).contains("index"))
						parsedIndex = target;
					else
						parsedRelation = target;
					parsedAlias = cleanIdent(mOn.group(3));
				}
			}
		}

		node.put("Node Type", nodeType);

		putStringIfPresent(node, "Relation Name",       firstNonBlank(span.firstLabel(RELATION_LABEL_KEYS), parsedRelation));
		putStringIfPresent(node, "Index Name",          firstNonBlank(span.firstLabel(INDEX_LABEL_KEYS),    parsedIndex));
		putStringIfPresent(node, "Alias",               firstNonBlank(span.firstLabel(ALIAS_LABEL_KEYS),    parsedAlias));
		putStringIfPresent(node, "Schema",              span.firstLabel(SCHEMA_LABEL_KEYS));
		putStringIfPresent(node, "Join Type",           span.firstLabel(JOIN_TYPE_LABEL_KEYS));
		putStringIfPresent(node, "Strategy",            span.firstLabel(STRATEGY_LABEL_KEYS));
		putStringIfPresent(node, "Parent Relationship", span.firstLabel(PARENT_REL_LABEL_KEYS));
		putBoolIfPresent  (node, "Parallel Aware",      span.firstLabel(PARALLEL_AWARE_LABEL_KEYS));

		// 2. Estimated costs & rows (default Startup Cost to 0.0 when Total Cost is present, matching PG EXPLAIN JSON)
		Double startupCost = parseDoubleSafe(span.firstLabel(STARTUP_COST_LABEL_KEYS));
		Double totalCost   = parseDoubleSafe(span.firstLabel(TOTAL_COST_LABEL_KEYS));
		if (startupCost != null)
			node.put("Startup Cost", round3(startupCost));
		else if (totalCost != null)
			node.put("Startup Cost", 0.0);
		if (totalCost != null)
			node.put("Total Cost", round3(totalCost));

		putLongIfPresent(node, "Plan Rows",  span.firstLabel(PLAN_ROWS_LABEL_KEYS));
		putLongIfPresent(node, "Plan Width", span.firstLabel(PLAN_WIDTH_LABEL_KEYS));

		// 3. Actual execution timing, rows, and loops
		Double actualStartMs = parseDoubleSafe(span.firstLabel(ACTUAL_STARTUP_TIME_LABEL_KEYS));
		Double actualTotalMs = parseDoubleSafe(span.firstLabel(ACTUAL_TOTAL_TIME_LABEL_KEYS));
		Double actualRowsDbl = parseDoubleSafe(span.firstLabel(ACTUAL_ROWS_LABEL_KEYS));
		Long   actualLoops   = parseLongSafe  (span.firstLabel(ACTUAL_LOOPS_LABEL_KEYS));

		boolean spanHasAnyActual = (actualStartMs != null || actualTotalMs != null || actualRowsDbl != null || actualLoops != null);
		if (!spanHasAnyActual && traceHasExplicitActualTiming)
		{
			// Live Cloud SQL Query Insights omits Actual* labels on "(never executed)" nodes (1ns placeholder spans)
			node.put("Actual Loops", 0L);
		}
		else
		{
			if (actualTotalMs == null && !traceHasExplicitActualTiming && span.durationMs >= 0)
				actualTotalMs = span.durationMs;

			if (actualStartMs != null)
				node.put("Actual Startup Time", round3(actualStartMs));
			else if (actualTotalMs != null)
				node.put("Actual Startup Time", 0.0);

			if (actualTotalMs != null)
				node.put("Actual Total Time", round3(actualTotalMs));

			if (actualRowsDbl != null)
				putWholeOrDouble(node, "Actual Rows", actualRowsDbl);
			else if (actualLoops != null && actualLoops.longValue() > 0)
				node.put("Actual Rows", 0L); // Cloud SQL omits Actual Rows when 0 rows were emitted

			if (actualLoops != null)
				node.put("Actual Loops", actualLoops);
			else if (actualTotalMs != null || actualRowsDbl != null)
				node.put("Actual Loops", 1L);
		}

		// 4. Buffer / I/O counters
		putLongIfPresent  (node, "Shared Hit Blocks",     span.firstLabel(SHARED_HIT_LABEL_KEYS));
		putLongIfPresent  (node, "Shared Read Blocks",    span.firstLabel(SHARED_READ_LABEL_KEYS));
		putLongIfPresent  (node, "Shared Dirtied Blocks", span.firstLabel(SHARED_DIRTIED_LABEL_KEYS));
		putLongIfPresent  (node, "Shared Written Blocks", span.firstLabel(SHARED_WRITTEN_LABEL_KEYS));
		putLongIfPresent  (node, "Local Hit Blocks",      span.firstLabel(LOCAL_HIT_LABEL_KEYS));
		putLongIfPresent  (node, "Local Read Blocks",     span.firstLabel(LOCAL_READ_LABEL_KEYS));
		putLongIfPresent  (node, "Local Dirtied Blocks",  span.firstLabel(LOCAL_DIRTIED_LABEL_KEYS));
		putLongIfPresent  (node, "Local Written Blocks",  span.firstLabel(LOCAL_WRITTEN_LABEL_KEYS));
		putLongIfPresent  (node, "Temp Read Blocks",      span.firstLabel(TEMP_READ_LABEL_KEYS));
		putLongIfPresent  (node, "Temp Written Blocks",   span.firstLabel(TEMP_WRITTEN_LABEL_KEYS));
		putDoubleIfPresent(node, "I/O Read Time",         span.firstLabel(IO_READ_TIME_LABEL_KEYS));
		putDoubleIfPresent(node, "I/O Write Time",        span.firstLabel(IO_WRITE_TIME_LABEL_KEYS));

		// 5. Predicates & sort/group metadata
		putStringIfPresent(node, "Filter",                 span.firstLabel(FILTER_LABEL_KEYS));
		putStringIfPresent(node, "Index Cond",             span.firstLabel(INDEX_COND_LABEL_KEYS));
		putStringIfPresent(node, "Hash Cond",              span.firstLabel(HASH_COND_LABEL_KEYS));
		putStringIfPresent(node, "Merge Cond",             span.firstLabel(MERGE_COND_LABEL_KEYS));
		putStringIfPresent(node, "Join Filter",            span.firstLabel(JOIN_FILTER_LABEL_KEYS));
		putStringIfPresent(node, "Recheck Cond",           span.firstLabel(RECHECK_COND_LABEL_KEYS));
		putStringIfPresent(node, "Sort Method",            span.firstLabel(SORT_METHOD_LABEL_KEYS));
		putLongIfPresent  (node, "Sort Space Used",        span.firstLabel(SORT_SPACE_USED_LABEL_KEYS));
		putStringIfPresent(node, "Sort Space Type",        span.firstLabel(SORT_SPACE_TYPE_LABEL_KEYS));
		putLongIfPresent  (node, "Rows Removed by Filter", span.firstLabel(ROWS_REMOVED_BY_FILTER_LABEL_KEYS));
		putStringArrayIfPresent(node, "Sort Key",          span.firstLabel(SORT_KEY_LABEL_KEYS));
		putStringArrayIfPresent(node, "Group Key",         span.firstLabel(GROUP_KEY_LABEL_KEYS));

		// 5b. Pass through ALL additional native PostgreSQL EXPLAIN labels verbatim
		// (Cloud SQL Query Insights emits exact PG keys like "CTE Name", "Inner Unique", "Hash Buckets",
		// "Hash Batches", "Original Hash Buckets", "Original Hash Batches", "Peak Memory Usage",
		// "Heap Fetches", "Partial Mode", "Scan Direction", "Workers Planned", "WAL Records", etc.)
		for (Map.Entry<String, String> raw : span.rawLabels.entrySet())
		{
			String k = raw.getKey();
			String v = raw.getValue();
			if (StringUtil.isNullOrBlank(k) || StringUtil.isNullOrBlank(v))
				continue;
			if (node.has(k))
				continue;
			// Only pass through native PG Title-Case EXPLAIN keys (skip lowercase/slashed trace metadata)
			if (!Character.isUpperCase(k.charAt(0)) || k.contains("/") || k.contains("."))
				continue;
			if (ENVELOPE_LABEL_KEYS.contains(normalizeLabelKey(k)))
				continue;

			putPgExplainTypedValue(node, k, v);
		}

		// 6. Recursively attach child spans
		List<SpanInfo> kids = childrenByParent.getOrDefault(span.spanId, Collections.emptyList());
		if (!kids.isEmpty())
		{
			ArrayNode childArr = MAPPER.createArrayNode();
			for (SpanInfo kid : kids)
			{
				if (StringUtil.hasValue(kid.spanId) && visited.contains(kid.spanId))
					continue;
				childArr.add(buildPlanNode(kid, childrenByParent, visited, traceHasExplicitActualTiming));
			}
			if (childArr.size() > 0)
				node.set("Plans", childArr);
		}

		return node;
	}

	private static void putPgExplainTypedValue(ObjectNode node, String key, String rawVal)
	{
		String v = rawVal.trim();
		if (PG_EXPLAIN_BOOL_FIELDS.contains(key))
		{
			putBoolIfPresent(node, key, v);
			return;
		}
		if (PG_EXPLAIN_INT_FIELDS.contains(key))
		{
			Long l = parseLongSafe(v);
			if (l != null) { node.put(key, l); return; }
		}
		if (PG_EXPLAIN_DOUBLE_FIELDS.contains(key))
		{
			Double d = parseDoubleSafe(v);
			if (d != null) { node.put(key, round3(d)); return; }
		}
		// Generic coercion for any future PG EXPLAIN fields
		if ("true".equalsIgnoreCase(v))  { node.put(key, true);  return; }
		if ("false".equalsIgnoreCase(v)) { node.put(key, false); return; }
		if (isDecimalDigits(v) || (v.startsWith("-") && v.length() > 1 && isDecimalDigits(v.substring(1))))
		{
			try { node.put(key, Long.parseLong(v)); return; } catch (NumberFormatException ignore) {}
		}
		Double d = parseDoubleSafe(v);
		if (d != null)
		{
			putWholeOrDouble(node, key, d);
			return;
		}
		node.put(key, v);
	}

	private static void putWholeOrDouble(ObjectNode node, String field, double val)
	{
		double rounded = round3(val);
		if (rounded == Math.rint(rounded) && Math.abs(rounded) < 1e15)
			node.put(field, (long) rounded);
		else
			node.put(field, rounded);
	}

	private static String detectPgOperatorFromName(String spanName)
	{
		if (StringUtil.isNullOrBlank(spanName))
			return null;
		String trimmed = spanName.trim();
		String lower   = trimmed.toLowerCase(Locale.US);
		for (String op : KNOWN_PG_PLAN_OPERATORS)
		{
			String opLower = op.toLowerCase(Locale.US);
			if (lower.equals(opLower)
				|| lower.startsWith(opLower + " ")
				|| lower.startsWith(opLower + "(")
				|| lower.startsWith(opLower + ":"))
			{
				return op;
			}
		}
		return null;
	}

	private static boolean looksLikeEmbeddedPgPlan(String val)
	{
		String s = val.trim();
		if (s.startsWith("{") || s.startsWith("["))
			return s.contains("\"Plan\"") || s.contains("\"Node Type\"");
		return s.contains("(cost=") || s.contains("Query Text:");
	}

	private static String normalizeEmbeddedPlan(String rawPlan, String queryId, String queryHash, String sqlText, String traceId, double traceDurMs)
	{
		String trimmed = rawPlan.trim();
		if (trimmed.startsWith("{") || trimmed.startsWith("["))
		{
			try
			{
				JsonNode node = MAPPER.readTree(trimmed);
				if (node.isArray() && node.size() > 0 && node.get(0).isObject())
					node = node.get(0);
				if (node.isObject())
				{
					ObjectNode obj = (ObjectNode) node;
					// If raw JSON was a bare Plan node (has "Node Type" without outer "Plan"), wrap it
					if (!obj.has("Plan") && obj.has("Node Type"))
					{
						ObjectNode wrapped = MAPPER.createObjectNode();
						wrapped.set("Plan", obj);
						obj = wrapped;
					}
					if (StringUtil.hasValue(sqlText) && !obj.has("Query Text"))
						obj.put("Query Text", sqlText);
					String signedQid = normalizeSignedQueryIdOrEmpty(queryId);
					if (StringUtil.hasValue(signedQid) && !obj.has("Query Identifier"))
					{
						try { obj.put("Query Identifier", Long.parseLong(signedQid)); }
						catch (NumberFormatException ignore) { obj.put("Query Identifier", signedQid); }
					}
					if (traceDurMs >= 0 && !obj.has("Execution Time"))
						obj.put("Execution Time", round3(traceDurMs));
					if (!obj.has("Source"))
						obj.put("Source", "GCP Cloud SQL Query Insights (Cloud Trace)");
					if (StringUtil.hasValue(traceId) && !obj.has("Trace Id"))
						obj.put("Trace Id", traceId);
					if (StringUtil.hasValue(queryHash) && !obj.has("Query Hash"))
						obj.put("Query Hash", queryHash);
					return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(obj);
				}
			}
			catch (Exception ignore)
			{
			}
		}
		return rawPlan;
	}

	private static String firstLabelAcrossSpans(List<SpanInfo> spans, String[] candidateKeys)
	{
		for (SpanInfo s : spans)
		{
			String v = s.firstLabel(candidateKeys);
			if (StringUtil.hasValue(v))
				return v;
		}
		return "";
	}

	static String normalizeLabelKey(String rawKey)
	{
		if (rawKey == null)
			return "";
		String s = rawKey.trim().toLowerCase(Locale.US);
		while (s.startsWith("/"))
			s = s.substring(1);
		StringBuilder sb = new StringBuilder(s.length());
		boolean prevUnderscore = false;
		for (int i = 0; i < s.length(); i++)
		{
			char c = s.charAt(i);
			if (c == '/' || c == '.' || c == '-' || c == ' ')
			{
				if (!prevUnderscore)
				{
					sb.append('_');
					prevUnderscore = true;
				}
			}
			else
			{
				sb.append(c);
				prevUnderscore = (c == '_');
			}
		}
		return sb.toString();
	}

	private static String normalizeSignedQueryIdOrEmpty(String raw)
	{
		if (StringUtil.isNullOrBlank(raw))
			return "";
		String s = raw.trim();
		if ("0".equals(s))
			return "";
		try
		{
			return Long.toString(Long.parseLong(s));
		}
		catch (NumberFormatException ignore)
		{
			try
			{
				long u = Long.parseUnsignedLong(s);
				return Long.toString(u);
			}
			catch (NumberFormatException ignore2)
			{
				return "";
			}
		}
	}

	private static String cleanIdent(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return null;
		String t = s.trim();
		if (t.endsWith(",") || t.endsWith(";"))
			t = t.substring(0, t.length() - 1);
		if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\""))
			t = t.substring(1, t.length() - 1);
		return t.isEmpty() ? null : t;
	}

	private static String firstNonBlank(String a, String b)
	{
		return StringUtil.hasValue(a) ? a : b;
	}

	private static void putStringIfPresent(ObjectNode node, String field, String val)
	{
		if (StringUtil.hasValue(val))
			node.put(field, val.trim());
	}

	private static void putStringArrayIfPresent(ObjectNode node, String field, String val)
	{
		if (StringUtil.isNullOrBlank(val))
			return;
		ArrayNode arr = MAPPER.createArrayNode();
		String t = val.trim();
		if (t.startsWith("[") && t.endsWith("]"))
		{
			try
			{
				JsonNode parsed = MAPPER.readTree(t);
				if (parsed.isArray())
				{
					for (JsonNode item : parsed)
						arr.add(item.asText(""));
					node.set(field, arr);
					return;
				}
			}
			catch (Exception ignore) {}
		}
		for (String part : t.split(","))
		{
			String p = part.trim();
			if (!p.isEmpty())
				arr.add(p);
		}
		if (arr.size() > 0)
			node.set(field, arr);
	}

	private static void putBoolIfPresent(ObjectNode node, String field, String val)
	{
		if (StringUtil.isNullOrBlank(val))
			return;
		String t = val.trim().toLowerCase(Locale.US);
		if ("true".equals(t) || "1".equals(t) || "yes".equals(t))
			node.put(field, true);
		else if ("false".equals(t) || "0".equals(t) || "no".equals(t))
			node.put(field, false);
	}

	private static void putDoubleIfPresent(ObjectNode node, String field, String val)
	{
		Double d = parseDoubleSafe(val);
		if (d != null)
			node.put(field, round3(d));
	}

	private static void putLongIfPresent(ObjectNode node, String field, String val)
	{
		Long l = parseLongSafe(val);
		if (l != null)
			node.put(field, l);
	}

	private static Double parseDoubleSafe(String val)
	{
		if (StringUtil.isNullOrBlank(val))
			return null;
		String s = val.trim();
		if (s.endsWith("ms") || s.endsWith("MS"))
			s = s.substring(0, s.length() - 2).trim();
		try
		{
			return Double.parseDouble(s);
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	private static Long parseLongSafe(String val)
	{
		if (StringUtil.isNullOrBlank(val))
			return null;
		try
		{
			return Long.parseLong(val.trim());
		}
		catch (NumberFormatException ex)
		{
			Double d = parseDoubleSafe(val);
			return d != null ? Long.valueOf(Math.round(d)) : null;
		}
	}

	private static double round3(double v)
	{
		return Math.round(v * 1000.0) / 1000.0;
	}

	private static boolean isHexString(String s)
	{
		for (int i = 0; i < s.length(); i++)
		{
			char c = s.charAt(i);
			boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
			if (!hex)
				return false;
		}
		return !s.isEmpty();
	}

	private static boolean isDecimalDigits(String s)
	{
		for (int i = 0; i < s.length(); i++)
		{
			char c = s.charAt(i);
			if (c < '0' || c > '9')
				return false;
		}
		return !s.isEmpty();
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

	private static final class SpanInfo
	{
		final String              spanId;
		final String              parentSpanId;
		final String              name;
		final String              startTimeIso;
		final Instant             startInstant;
		final Instant             endInstant;
		final double              durationMs;
		final Map<String, String> rawLabels        = new LinkedHashMap<>();
		final Map<String, String> normalizedLabels = new HashMap<>();

		SpanInfo(JsonNode span)
		{
			spanId       = span.path("spanId").asText("");
			parentSpanId = span.path("parentSpanId").asText("");
			name         = span.path("name").asText("");
			startTimeIso = span.path("startTime").asText("");
			startInstant = parseInstantSafe(startTimeIso);
			endInstant   = parseInstantSafe(span.path("endTime").asText(""));
			durationMs   = (startInstant != null && endInstant != null)
				? Math.max(0.0, Duration.between(startInstant, endInstant).toNanos() / 1_000_000.0)
				: -1.0;

			JsonNode labels = span.path("labels");
			if (labels.isObject())
			{
				Iterator<Map.Entry<String, JsonNode>> it = labels.fields();
				while (it.hasNext())
				{
					Map.Entry<String, JsonNode> f = it.next();
					String rawKey  = f.getKey();
					String normKey = normalizeLabelKey(rawKey);
					String val     = f.getValue().asText("");
					if (StringUtil.hasValue(rawKey) && StringUtil.hasValue(val))
						rawLabels.put(rawKey, val);
					if (StringUtil.hasValue(normKey) && StringUtil.hasValue(val))
					{
						normalizedLabels.putIfAbsent(normKey, val);
						// Also index the trailing segment after the last '/' when prefixed
						int slashIdx = rawKey.lastIndexOf('/');
						if (slashIdx >= 0 && slashIdx + 1 < rawKey.length())
						{
							String tail = normalizeLabelKey(rawKey.substring(slashIdx + 1));
							if (StringUtil.hasValue(tail))
								normalizedLabels.putIfAbsent(tail, val);
						}
					}
				}
			}
		}

		String firstLabel(String[] candidateNormalizedKeys)
		{
			for (String k : candidateNormalizedKeys)
			{
				String v = normalizedLabels.get(k);
				if (StringUtil.hasValue(v))
					return v;
			}
			return null;
		}
	}
}

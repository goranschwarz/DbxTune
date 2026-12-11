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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.dbxtune.cache.ExecPlanCachePostgres;
import com.dbxtune.pcs.DdlDetails;
import com.dbxtune.pcs.ObjectLookupQueueEntry;
import com.dbxtune.pcs.PersistWriterBase;
import com.dbxtune.pcs.PersistWriterJdbc;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.pcs.inspection.ObjectLookupInspectorPostgres;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.ConnectionProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained unit tests for:
 * <ul>
 *   <li>{@link GcpTracePlanStitcher} (Cloud Trace v1 span tree -> PEV2 PostgreSQL EXPLAIN JSON,
 *       embedded plan labels, instance filtering, 4-way query_id / query_hash / SQL correlation)</li>
 *   <li>{@link GcpTraceClient} {@link CloudQueryPlanProvider} batch fetch, Monitoring hash->SQL bridge,
 *       and HTTP 403 auto-disable</li>
 *   <li>{@link PersistWriterJdbc#getDdlDetailsExtraInfoText} real H2 L2 MonDdlStorage read-back
 *       and {@link ObjectLookupInspectorPostgres} source handling</li>
 *   <li>{@link ExecPlanCachePostgres} full L1 -> L2 -> L3 flow, OOM purge recovery, midnight rollover
 *       re-persist, SQL-text fallback correlation, negative-cache suppression, and zero PG JDBC connections</li>
 * </ul>
 */
public class GcpQueryInsightsPlanTest
{
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static int _passed = 0;
	private static int _failed = 0;

	public static void main(String[] args)
	{
		GcpQueryInsightsPlanTest test = new GcpQueryInsightsPlanTest();
		run("testStitchMultiSpanTraceTree",                 test::testStitchMultiSpanTraceTree);
		run("testStitchEmbeddedPlanAndInstanceFilter",      test::testStitchEmbeddedPlanAndInstanceFilter);
		run("testQueryIdHashAndSqlCorrelation",             test::testQueryIdHashAndSqlCorrelation);
		run("testGcpTraceClientBatchFetchAnd403Disable",    test::testGcpTraceClientBatchFetchAnd403Disable);
		run("testPersistWriterJdbcL2MonDdlStorageReadBack", test::testPersistWriterJdbcL2MonDdlStorageReadBack);
		run("testExecPlanCachePostgresFull3TierFlow",        test::testExecPlanCachePostgresFull3TierFlow);
		run("testLiveCloudSqlQueryInsightsTraceVerbatim",   test::testLiveCloudSqlQueryInsightsTraceVerbatim);

		System.out.println("");
		System.out.println("=================================================================");
		System.out.println("GcpQueryInsightsPlanTest: " + _passed + " passed, " + _failed + " failed.");
		System.out.println("=================================================================");
		if (_failed > 0)
			System.exit(1);
	}

	@FunctionalInterface
	private interface ThrowingRunnable { void run() throws Exception; }

	private static void run(String name, ThrowingRunnable r)
	{
		try
		{
			r.run();
			_passed++;
			System.out.println("  [PASS] " + name);
		}
		catch (Throwable t)
		{
			_failed++;
			System.err.println("  [FAIL] " + name + ": " + t);
			t.printStackTrace(System.err);
		}
	}

	private static void assertTrue(boolean cond, String msg)
	{
		if (!cond) throw new AssertionError(msg);
	}

	private static void assertFalse(boolean cond, String msg)
	{
		if (cond) throw new AssertionError(msg);
	}

	private static void assertEquals(Object expected, Object actual, String msg)
	{
		if (expected == null ? actual != null : !expected.equals(actual))
			throw new AssertionError(msg + " (expected=" + expected + ", actual=" + actual + ")");
	}

	private static void assertNotNull(Object obj, String msg)
	{
		if (obj == null) throw new AssertionError(msg);
	}

	private static void assertNull(Object obj, String msg)
	{
		if (obj != null) throw new AssertionError(msg + " (actual=" + obj + ")");
	}

	// -------------------------------------------------------------------------
	// 1. Multi-span Cloud Trace tree -> PEV2 PostgreSQL EXPLAIN JSON
	// -------------------------------------------------------------------------
	public void testStitchMultiSpanTraceTree() throws Exception
	{
		String traceJson = "{"
			+ "\"projectId\": \"proj-1\","
			+ "\"traceId\": \"aaaa1111bbbb2222cccc3333dddd4444\","
			+ "\"spans\": ["
			+ "  {"
			+ "    \"spanId\": \"10\","
			+ "    \"name\": \"GET /api/orders\","
			+ "    \"startTime\": \"2026-12-02T09:00:00.000Z\","
			+ "    \"endTime\":   \"2026-12-02T09:00:00.120Z\","
			+ "    \"labels\": { \"/http/method\": \"GET\" }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"20\","
			+ "    \"parentSpanId\": \"10\","
			+ "    \"name\": \"SELECT orders\","
			+ "    \"startTime\": \"2026-12-02T09:00:00.005Z\","
			+ "    \"endTime\":   \"2026-12-02T09:00:00.105Z\","
			+ "    \"labels\": {"
			+ "      \"database_id\": \"proj-1:pg-inst-1\","
			+ "      \"query_hash\": \"d096a9f08a7c1c00\","
			+ "      \"db.statement\": \"SELECT * FROM orders o JOIN customers c ON c.id = o.cust_id WHERE o.status = $1\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"30\","
			+ "    \"parentSpanId\": \"20\","
			+ "    \"name\": \"Hash Join\","
			+ "    \"startTime\": \"2026-12-02T09:00:00.006Z\","
			+ "    \"endTime\":   \"2026-12-02T09:00:00.104Z\","
			+ "    \"labels\": {"
			+ "      \"join_type\": \"Inner\","
			+ "      \"hash_cond\": \"(o.cust_id = c.id)\","
			+ "      \"startup_cost\": \"12.50\","
			+ "      \"total_cost\": \"442.75\","
			+ "      \"plan_rows\": \"150\","
			+ "      \"actual_rows\": \"142\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"31\","
			+ "    \"parentSpanId\": \"30\","
			+ "    \"name\": \"Seq Scan on orders o\","
			+ "    \"startTime\": \"2026-12-02T09:00:00.007Z\","
			+ "    \"endTime\":   \"2026-12-02T09:00:00.067Z\","
			+ "    \"labels\": {"
			+ "      \"rows\": \"500\","
			+ "      \"filter\": \"(status = $1)\","
			+ "      \"shared_hit_blocks\": \"88\","
			+ "      \"shared_read_blocks\": \"12\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"32\","
			+ "    \"parentSpanId\": \"30\","
			+ "    \"name\": \"Hash\","
			+ "    \"startTime\": \"2026-12-02T09:00:00.068Z\","
			+ "    \"endTime\":   \"2026-12-02T09:00:00.098Z\","
			+ "    \"labels\": { \"actual_rows\": \"200\" }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"33\","
			+ "    \"parentSpanId\": \"32\","
			+ "    \"name\": \"Index Scan using customers_pk on customers\","
			+ "    \"startTime\": \"2026-12-02T09:00:00.069Z\","
			+ "    \"endTime\":   \"2026-12-02T09:00:00.095Z\","
			+ "    \"labels\": {"
			+ "      \"actual_rows\": \"200\","
			+ "      \"shared_hit_blocks\": \"45\""
			+ "    }"
			+ "  }"
			+ "]"
			+ "}";

		JsonNode traceNode = MAPPER.readTree(traceJson);
		CloudQueryPlan plan = GcpTracePlanStitcher.stitchTrace(traceNode, "pg-inst-1", "proj-1:pg-inst-1");
		assertNotNull(plan, "Should stitch multi-span Cloud SQL trace into a CloudQueryPlan");
		assertEquals("d096a9f08a7c1c00", plan.getQueryHash(), "queryHash");
		assertEquals("GcpQueryInsights", plan.getSource(), "source");
		assertTrue(plan.getNormalizedSql().contains("SELECT * FROM orders"), "SQL text extracted");

		// Verify stitched JSON structure matches PEV2 / PostgreSQL EXPLAIN (FORMAT JSON)
		JsonNode doc = MAPPER.readTree(plan.getPlanText());
		assertEquals("Hash Join", doc.path("Plan").path("Node Type").asText(), "root plan node");
		assertEquals("Inner",     doc.path("Plan").path("Join Type").asText(), "join type");
		assertEquals(442.75,      doc.path("Plan").path("Total Cost").asDouble(), "total cost");
		assertEquals(142L,        doc.path("Plan").path("Actual Rows").asLong(), "actual rows");
		assertEquals(1L,          doc.path("Plan").path("Actual Loops").asLong(), "default actual loops");
		assertEquals(2,           doc.path("Plan").path("Plans").size(), "Hash Join has 2 children");

		JsonNode seqScan = doc.path("Plan").path("Plans").get(0);
		assertEquals("Seq Scan", seqScan.path("Node Type").asText(), "child 0 node type");
		assertEquals("orders",   seqScan.path("Relation Name").asText(), "child 0 relation parsed from name");
		assertEquals("o",        seqScan.path("Alias").asText(), "child 0 alias parsed from name");
		assertEquals(88L,        seqScan.path("Shared Hit Blocks").asLong(), "shared hit blocks");
		assertEquals(12L,        seqScan.path("Shared Read Blocks").asLong(), "shared read blocks");
		assertEquals(60.0,       seqScan.path("Actual Total Time").asDouble(), "duration from span timestamps");

		JsonNode hashNode = doc.path("Plan").path("Plans").get(1);
		assertEquals("Hash", hashNode.path("Node Type").asText(), "child 1 node type");
		assertEquals(1, hashNode.path("Plans").size(), "Hash has 1 child");
		JsonNode idxScan = hashNode.path("Plans").get(0);
		assertEquals("Index Scan",    idxScan.path("Node Type").asText(), "grandchild node type");
		assertEquals("customers_pk",  idxScan.path("Index Name").asText(), "index parsed from using");
		assertEquals("customers",     idxScan.path("Relation Name").asText(), "relation parsed from on");

		// Verify withResolvedMetadata injects numeric Query Identifier cleanly (exact format expected by dbxShowplan.js / PEV2)
		CloudQueryPlan resolved = plan.withResolvedMetadata("-3416356442043621232", null);
		JsonNode resolvedDoc = MAPPER.readTree(resolved.getPlanText());
		assertEquals(-3416356442043621232L, resolvedDoc.path("Query Identifier").asLong(), "Query Identifier stamped as int64");
		assertTrue(resolvedDoc.path("Query Text").asText().contains("SELECT * FROM orders"), "Query Text preserved at top-level JSON");
	}

	// -------------------------------------------------------------------------
	// 2. Embedded plan JSON label & instance filtering
	// -------------------------------------------------------------------------
	public void testStitchEmbeddedPlanAndInstanceFilter() throws Exception
	{
		String embeddedTrace = "{"
			+ "\"traceId\": \"bbbb2222\","
			+ "\"spans\": [{"
			+ "  \"spanId\": \"1\","
			+ "  \"name\": \"pg_query\","
			+ "  \"startTime\": \"2026-12-02T09:00:00.000Z\","
			+ "  \"endTime\":   \"2026-12-02T09:00:00.050Z\","
			+ "  \"labels\": {"
			+ "    \"database_id\": \"proj-1:pg-inst-1\","
			+ "    \"query_id\": \"-123456789\","
			+ "    \"postgresql.query_plan\": \"[{\\\"Plan\\\": {\\\"Node Type\\\": \\\"Limit\\\", \\\"Plan Rows\\\": 10}}]\""
			+ "  }"
			+ "}]"
			+ "}";

		JsonNode node = MAPPER.readTree(embeddedTrace);
		CloudQueryPlan ok = GcpTracePlanStitcher.stitchTrace(node, "pg-inst-1", "proj-1:pg-inst-1");
		assertNotNull(ok, "Embedded plan JSON should be extracted");
		assertEquals("-123456789", ok.getQueryId(), "queryId from label");
		JsonNode parsed = MAPPER.readTree(ok.getPlanText());
		assertEquals("Limit", parsed.path("Plan").path("Node Type").asText(), "embedded plan preserved");
		assertEquals(-123456789L, parsed.path("Query Identifier").asLong(), "Query Identifier added");

		// Wrong instance must be skipped
		CloudQueryPlan wrongInst = GcpTracePlanStitcher.stitchTrace(node, "other-inst", "proj-1:other-inst");
		assertNull(wrongInst, "Trace belonging to a different instance must be ignored");

		// Pure non-DB HTTP trace must be skipped
		String httpOnly = "{\"traceId\":\"http1\",\"spans\":[{\"spanId\":\"1\",\"name\":\"GET /health\",\"labels\":{\"/http/status_code\":\"200\"}}]}";
		assertNull(GcpTracePlanStitcher.stitchTrace(MAPPER.readTree(httpOnly), "pg-inst-1", "proj-1:pg-inst-1"),
			"Non-DB HTTP trace must return null");
	}

	// -------------------------------------------------------------------------
	// 3. 4-way query_id / query_hash / SQL normalization correlation
	// -------------------------------------------------------------------------
	public void testQueryIdHashAndSqlCorrelation()
	{
		String hexLower    = "d096a9f08a7c1c00";
		String signedQid   = Long.toString(Long.parseUnsignedLong(hexLower, 16)); // exact signed int64 for 0xd096a9f08a7c1c00
		String unsignedQid = Long.toUnsignedString(Long.parseLong(signedQid));
		String hexUpper0x  = "0xD096A9F08A7C1C00";

		assertTrue (GcpTracePlanStitcher.queryHashMatchesPgQueryId(signedQid, signedQid),   "match signed decimal");
		assertTrue (GcpTracePlanStitcher.queryHashMatchesPgQueryId(signedQid, unsignedQid), "match unsigned decimal");
		assertTrue (GcpTracePlanStitcher.queryHashMatchesPgQueryId(signedQid, hexLower),    "match lowercase hex");
		assertTrue (GcpTracePlanStitcher.queryHashMatchesPgQueryId(signedQid, hexUpper0x),  "match 0x uppercase hex");
		assertFalse(GcpTracePlanStitcher.queryHashMatchesPgQueryId(signedQid, "deadbeefcafebabe"), "reject mismatched hex");

		String pgSql = "SELECT * FROM orders /*action='list',traceparent='00-abc-def-01'*/ WHERE cust_id = $1 AND status = $2; -- trailing";
		String qiSql = "  select *   from orders where cust_id = ? and status = ? ";
		assertEquals(
			GcpTracePlanStitcher.normalizeSqlForMatching(pgSql),
			GcpTracePlanStitcher.normalizeSqlForMatching(qiSql),
			"Normalized PG SQL and Query Insights SQL should match");
	}

	// -------------------------------------------------------------------------
	// 4. GcpTraceClient batch plan fetch, Monitoring hash->SQL bridge, 403 auto-disable
	// -------------------------------------------------------------------------
	public void testGcpTraceClientBatchFetchAnd403Disable() throws Exception
	{
		String tracesBody = "{ \"traces\": ["
			+ "  {"
			+ "    \"traceId\": \"t1\","
			+ "    \"spans\": ["
			+ "      {\"spanId\":\"1\",\"name\":\"SELECT orders\",\"startTime\":\"2026-12-02T09:00:00.000Z\",\"endTime\":\"2026-12-02T09:00:00.045Z\","
			+ "       \"labels\":{\"database_id\":\"proj-1:pg-1\",\"query_hash\":\"d096a9f08a7c1c00\"}},"
			+ "      {\"spanId\":\"2\",\"parentSpanId\":\"1\",\"name\":\"Index Scan on orders_pk\",\"startTime\":\"2026-12-02T09:00:00.002Z\",\"endTime\":\"2026-12-02T09:00:00.042Z\","
			+ "       \"labels\":{\"rows\":\"10\"}}"
			+ "    ]"
			+ "  },"
			+ "  {"
			+ "    \"traceId\": \"t2\","
			+ "    \"spans\": [{\"spanId\":\"9\",\"name\":\"GET /health\"}]"
			+ "  }"
			+ "] }";

		String monitoringBody = "{ \"timeSeries\": [{"
			+ "\"resource\": { \"type\": \"cloudsql_instance_database\", \"labels\": { \"database_id\": \"proj-1:pg-1\" } },"
			+ "\"metric\": { \"labels\": { \"query_hash\": \"d096a9f08a7c1c00\", \"querystring\": \"SELECT * FROM orders WHERE id = ?\" } }"
			+ "}] }";

		final int[] traceStatus = { 200 };
		final String[] traceResp = { tracesBody };
		AtomicInteger traceCalls = new AtomicInteger(0);

		GcpHttpClient mockHttp = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			if (url.contains("cloudtrace.googleapis.com"))
			{
				traceCalls.incrementAndGet();
				return new GcpHttpClient.Response(traceStatus[0], traceResp[0]);
			}
			if (url.contains("monitoring.googleapis.com"))
				return new GcpHttpClient.Response(200, monitoringBody);
			return new GcpHttpClient.Response(200, "{}");
		});
		GcpCredentialsHelper stubCreds = new GcpCredentialsHelper("")
		{
			@Override public synchronized String getAccessToken() { return "fake-token"; }
		};

		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "proj-1", "europe-north1", "pg-1", "");
		GcpTraceClient client = new GcpTraceClient(cfg, stubCreds, mockHttp);

		assertTrue(client.isAvailable(), "Client should initially be available");
		List<CloudQueryPlan> plans = client.fetchRecentPlans(Instant.now().minusSeconds(600), Instant.now());
		assertEquals(1, plans.size(), "Only the DB plan trace should be returned");
		assertEquals("d096a9f08a7c1c00", plans.get(0).getQueryHash(), "Extracted query_hash");
		assertEquals(1, traceCalls.get(), "Exactly 1 trace HTTP call");

		// One statement: GCP has its own Query ID (query_hash), NOT the pg queryid (sandbox 2026-12-11:
		// queryid 4561126129288862906 = Query ID 6569231375067037679), so it is found by the SQL text first
		final List<String> urls = new java.util.ArrayList<>();
		final String[] monPages = {
			"{ \"timeSeries\": ["
			+ "{ \"resource\": { \"labels\": { \"database_id\": \"proj-1:pg-1\", \"database\": \"postgres\" } },"
			+ "  \"metric\": { \"labels\": { \"query_hash\": \"111\", \"querystring\": \"select 1\" } } },"
			+ "{ \"resource\": { \"labels\": { \"database_id\": \"other-proj:other-inst\", \"database\": \"app\" } },"
			+ "  \"metric\": { \"labels\": { \"query_hash\": \"999\", \"querystring\": \"SELECT * FROM orders WHERE id = ?\" } } }"
			+ "], \"nextPageToken\": \"p2\" }",
			"{ \"timeSeries\": ["
			+ "{ \"resource\": { \"labels\": { \"database_id\": \"proj-1:pg-1\", \"database\": \"postgres\" } },"
			+ "  \"metric\": { \"labels\": { \"query_hash\": \"6569231375067037679\", \"querystring\": \"SELECT *  FROM orders WHERE id = ?\" } } },"
			+ "{ \"resource\": { \"labels\": { \"database_id\": \"proj-1:pg-1\", \"database\": \"app\" } },"
			+ "  \"metric\": { \"labels\": { \"query_hash\": \"13998542600356745778\", \"querystring\": \"select * from orders where id = ?\" } } }"
			+ "] }" };
		GcpHttpClient urlHttp = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			urls.add(url);
			if (url.contains("monitoring.googleapis.com"))
				return new GcpHttpClient.Response(200, url.contains("pageToken=p2") ? monPages[1] : monPages[0]);
			return new GcpHttpClient.Response(200, tracesBody);
		});
		GcpTraceClient qClient = new GcpTraceClient(cfg, stubCreds, urlHttp);
		Instant qSince = Instant.now().minusSeconds(3600);
		List<String> ids = qClient.findQueryIdsBySql("SELECT * FROM orders WHERE id = $1", "postgres", qSince, Instant.now());
		assertEquals(java.util.Arrays.asList("6569231375067037679"), ids, "findQueryIdsBySql: matched by SQL text, this instance, 2 pages, the database first");
		assertTrue(urls.get(0).contains("view=HEADERS"), "findQueryIdsBySql: series headers only, was: " + urls.get(0));
		assertEquals(java.util.Arrays.asList("6569231375067037679", "13998542600356745778"), qClient.findQueryIdsBySql("SELECT * FROM orders WHERE id = $1", "", qSince, Instant.now()),
			"findQueryIdsBySql: no database -> every database of the instance");
		assertEquals(java.util.Arrays.asList("6569231375067037679", "13998542600356745778"), qClient.findQueryIdsBySql("SELECT * FROM orders WHERE id = $1", "nodb", qSince, Instant.now()),
			"findQueryIdsBySql: not seen in that database -> the other databases");
		assertEquals(0, qClient.findQueryIdsBySql("select 2", "postgres", qSince, Instant.now()).size(), "findQueryIdsBySql: other SQL text -> not found");

		// Cloud Trace filter +query_hash:"<id>", quoted (unquoted, a value above 2^63 is HTTP 400 "into an int64")
		List<CloudQueryPlan> qPlans = qClient.fetchPlansForQueryId("13998542600356745778", qSince, Instant.now(), 200);
		assertEquals(1, qPlans.size(), "fetchPlansForQueryId: the DB plan trace");
		String lastUrl = urls.get(urls.size() - 1);
		assertTrue(lastUrl.contains("filter=%2Bquery_hash%3A%2213998542600356745778%22"), "fetchPlansForQueryId: quoted filter in the URL, was: " + lastUrl);
		int before = urls.size();
		assertEquals(0, qClient.fetchPlansForQueryId("1\" OR x", qSince, Instant.now(), 200).size(), "fetchPlansForQueryId: not digits -> nothing");
		assertEquals(before, urls.size(), "fetchPlansForQueryId: not digits -> no call");
		assertEquals(java.time.Duration.ofDays(30), qClient.getRetention(), "Cloud Trace retention 30 days");

		Map<String, String> hashToSql = client.fetchRecentQueryHashToSqlMap(Instant.now().minusSeconds(600), Instant.now());
		assertEquals("SELECT * FROM orders WHERE id = ?", hashToSql.get("d096a9f08a7c1c00"), "Monitoring hash->SQL bridge");

		// Simulate HTTP 403 SERVICE_DISABLED -> disables provider cleanly so no further HTTP calls happen
		traceStatus[0] = 403;
		traceResp[0]   = "{\"error\":{\"code\":403,\"message\":\"SERVICE_DISABLED: cloudtrace.googleapis.com is disabled\"}}";
		List<CloudQueryPlan> after403 = client.fetchRecentPlans(Instant.now().minusSeconds(600), Instant.now());
		assertTrue(after403.isEmpty(), "403 should return empty list without throwing");
		assertFalse(client.isAvailable(), "Client should permanently disable after 403");
		assertTrue(client.getDisabledReason() != null && client.getDisabledReason().contains("gcloud services enable cloudtrace.googleapis.com"),
			"Disabled reason should contain gcloud enable command");

		int callsAfter403 = traceCalls.get();
		client.fetchRecentPlans(Instant.now().minusSeconds(600), Instant.now());
		assertEquals(callsAfter403, traceCalls.get(), "Subsequent call after 403 must make 0 HTTP requests");
	}

	// -------------------------------------------------------------------------
	// 5. Real H2 L2 MonDdlStorage read-back + ObjectLookupInspectorPostgres
	// -------------------------------------------------------------------------
	public void testPersistWriterJdbcL2MonDdlStorageReadBack() throws Exception
	{
		String jdbcUrl = "jdbc:h2:mem:test_mon_ddl_l2_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
		try (Connection rawConn = DriverManager.getConnection(jdbcUrl, "sa", ""))
		{
			DbxConnection h2Conn = DbxConnection.createDbxConnection(rawConn);

			// Create MonDdlStorage using production DDL generator
			List<String> ddls = PersistWriterBase.getTableDdlString(h2Conn, null, PersistWriterBase.DDL_STORAGE, null);
			try (Statement st = h2Conn.createStatement())
			{
				for (String ddl : ddls)
					st.execute(ddl);
			}

			// Wire a PersistWriterJdbc backed by our in-memory H2 connection
			PersistWriterJdbc writer = new PersistWriterJdbc()
			{
				{
					_mainConn       = h2Conn;
					_ddlStorageConn = h2Conn;
					setSessionStarted(true);
				}
			};

			// Verify ObjectLookupInspectorPostgres builds DdlDetails for both GcpQueryInsights and CmErrorLog
			ObjectLookupInspectorPostgres inspector = new ObjectLookupInspectorPostgres();
			String gcpPlanJson = "{\"Query Identifier\": -3416356442043621232, \"Plan\": {\"Node Type\": \"Seq Scan\"}}";
			ObjectLookupQueueEntry qeGcp = new ObjectLookupQueueEntry(
				PersistentCounterHandler.STATEMENT_CACHE_NAME, "-3416356442043621232",
				GcpTracePlanStitcher.SOURCE_NAME + "|" + gcpPlanJson, null, 0);
			assertTrue(inspector.allowInspection(qeGcp), "Inspector must allow STATEMENT_CACHE_NAME");
			List<DdlDetails> gcpList = inspector.doObjectInfoLookup(null, qeGcp, null);
			assertEquals(1, gcpList.size(), "Inspector should return 1 DdlDetails for GcpQueryInsights");
			assertEquals("GcpQueryInsights", gcpList.get(0).getSource(), "Source preserved");
			assertEquals("SS", gcpList.get(0).getType(), "Type is SS");
			assertEquals(gcpPlanJson, gcpList.get(0).getExtraInfoText(), "extraInfoText holds plan JSON");

			ObjectLookupQueueEntry qeErr = new ObjectLookupQueueEntry(
				PersistentCounterHandler.STATEMENT_CACHE_NAME, "555111",
				"CmErrorLog|duration: 1200.0 ms  plan:\n{\"Plan\":{\"Node Type\":\"Limit\"}}", null, 0);
			List<DdlDetails> errList = inspector.doObjectInfoLookup(null, qeErr, null);
			assertEquals(1, errList.size(), "Inspector must still accept CmErrorLog| prefix");
			assertEquals("CmErrorLog", errList.get(0).getSource(), "CmErrorLog source preserved");

			// Before saving: O(1) gate returns null
			assertNull(writer.getDdlDetailsExtraInfoText(PersistentCounterHandler.STATEMENT_CACHE_NAME, "-3416356442043621232"),
				"Unstored key must return null");

			// Save into H2 MonDdlStorage and read back via PK lookup
			assertTrue(writer.saveDdlDetails(gcpList.get(0)), "saveDdlDetails should succeed");
			assertTrue(writer.isDdlDetailsStored(PersistentCounterHandler.STATEMENT_CACHE_NAME, "-3416356442043621232"),
				"isDdlDetailsStored should be true");
			String readBack = writer.getDdlDetailsExtraInfoText(PersistentCounterHandler.STATEMENT_CACHE_NAME, "-3416356442043621232");
			assertEquals(gcpPlanJson, readBack, "L2 H2 read-back must return exact stored plan JSON");

			// Simulate collector restart: clear in-memory _ddlDetailsCache, repopulate from H2, and verify read-back still works
			writer.clearDdlDetailesCache();
			assertNull(writer.getDdlDetailsExtraInfoText(PersistentCounterHandler.STATEMENT_CACHE_NAME, "-3416356442043621232"),
				"Cleared cache gates L2 lookup");
			writer.populateDdlDetailesCache();
			assertEquals(gcpPlanJson,
				writer.getDdlDetailsExtraInfoText(PersistentCounterHandler.STATEMENT_CACHE_NAME, "-3416356442043621232"),
				"After restart + populateDdlDetailesCache, L2 read-back must succeed");
		}
	}

	// -------------------------------------------------------------------------
	// 6. ExecPlanCachePostgres full 3-tier L1 -> L2 -> L3 + OOM purge + rollover + SQL fallback
	// -------------------------------------------------------------------------
	public void testExecPlanCachePostgresFull3TierFlow() throws Exception
	{
		// ConnectionProvider that fails if ExecPlanCache ever tries to open a monitored Postgres JDBC connection
		ConnectionProvider forbidPgConn = new ConnectionProvider()
		{
			@Override public DbxConnection getNewConnection(String appname) { throw new AssertionError("ExecPlanCachePostgres must NOT open a PG JDBC connection!"); }
			@Override public DbxConnection getConnection()                  { throw new AssertionError("ExecPlanCachePostgres must NOT call getConnection()!"); }
		};

		// In-memory fake MonDdlStorage bridge tracking reads & writes
		Map<String, String> monDdlStore   = new ConcurrentHashMap<>();
		Map<String, String> monDdlSources = new ConcurrentHashMap<>();
		AtomicInteger ddlReadCalls  = new AtomicInteger(0);
		AtomicInteger ddlWriteCalls = new AtomicInteger(0);

		ExecPlanCachePostgres.DdlStorageBridge fakeDdl = new ExecPlanCachePostgres.DdlStorageBridge()
		{
			@Override public boolean isPlanStored(String queryId) { return monDdlStore.containsKey(queryId); }
			@Override public String  readPlan(String queryId)     { ddlReadCalls.incrementAndGet(); return monDdlStore.get(queryId); }
			@Override public void    storePlan(String queryId, String source, String planText)
			{
				ddlWriteCalls.incrementAndGet();
				monDdlStore.put(queryId, planText);
				monDdlSources.put(queryId, source);
			}
		};

		// Mock CloudQueryPlanProvider returning 3 plans:
		//   Plan A: matches PG queryId -3416356442043621232 via 16-char hex query_hash "d096a9f08a7c1c00"
		//   Plan B: has an unrelated Google query_hash "aaaa1111bbbb2222" and NO SQL in trace,
		//           resolved via Monitoring hash->SQL bridge + normalized SQL hint from CmPgStatements!
		//   Plan C: matches PG queryId 555666777 (not requested yet at poll time) -> staged, then promoted on later getPlan!
		String qidA       = Long.toString(Long.parseUnsignedLong("d096a9f08a7c1c00", 16));
		String qidB       = "987654321";
		String qidC       = "555666777";
		String qidCHex    = String.format(java.util.Locale.US, "%016x", Long.parseLong(qidC));
		String qidMissing = "111222333";

		CloudQueryPlan planA = new CloudQueryPlan("", "d096a9f08a7c1c00",
			"SELECT * FROM orders WHERE id = ?",
			"{\"Plan\":{\"Node Type\":\"Index Scan\",\"Index Name\":\"orders_pk\"}}",
			"GcpQueryInsights", "trace-A", Instant.now(), 12.5);
		CloudQueryPlan planB = new CloudQueryPlan("", "aaaa1111bbbb2222",
			"",
			"{\"Plan\":{\"Node Type\":\"Seq Scan\",\"Relation Name\":\"invoices\"}}",
			"GcpQueryInsights", "trace-B", Instant.now(), 85.0);
		CloudQueryPlan planC = new CloudQueryPlan("", qidCHex,
			"SELECT * FROM shipments WHERE id = ?",
			"{\"Plan\":{\"Node Type\":\"Index Only Scan\",\"Index Name\":\"shipments_pk\"}}",
			"GcpQueryInsights", "trace-C", Instant.now(), 4.2);

		AtomicInteger cloudFetchCalls  = new AtomicInteger(0);
		AtomicInteger bridgeFetchCalls = new AtomicInteger(0);

		CloudQueryPlanProvider mockProvider = new CloudQueryPlanProvider()
		{
			@Override public String getSourceName() { return "GcpQueryInsights"; }
			@Override public boolean isAvailable()  { return true; }
			@Override public List<CloudQueryPlan> fetchRecentPlans(Instant since, Instant until) throws IOException
			{
				cloudFetchCalls.incrementAndGet();
				List<CloudQueryPlan> list = new ArrayList<>();
				list.add(planA);
				list.add(planB);
				list.add(planC);
				return list;
			}
			@Override public Map<String, String> fetchRecentQueryHashToSqlMap(Instant since, Instant until)
			{
				bridgeFetchCalls.incrementAndGet();
				Map<String, String> m = new HashMap<>();
				m.put("aaaa1111bbbb2222", "select * from invoices where cust_id = ?");
				return m;
			}
		};

		ExecPlanCachePostgres cache = new ExecPlanCachePostgres(forbidPgConn);
		try
		{
			cache.setDdlStorageBridge(fakeDdl);
			cache.setCloudQueryPlanProvider(mockProvider);

			// 1. Register SQL hint for qidB (as CmPgStatements does) & trigger cold miss for qidA and qidMissing
			cache.registerQueryText(qidB, "SELECT * FROM invoices WHERE cust_id = $1;");
			assertNull(cache.getPlan(qidA),       "Cold miss returns null immediately (non-blocking) and opens 0 PG conns");
			assertNull(cache.getPlan(qidMissing), "Cold miss for un-sampled query returns null immediately");

			// Wait for the poll getPlan() queued: it sets 'in flight' only when it starts, so wait for the plan itself
			// (a forced poll while the queued one runs is skipped: only poll here when none is running)
			long deadline = System.currentTimeMillis() + 5000L;
			while (!cache.isPlanCached(qidA) && System.currentTimeMillis() < deadline)
			{
				if (!cache.isPollInFlight())
					cache.runCloudPlanPollNow(true);
				Thread.sleep(10);
			}
			while (cache.isPollInFlight() && System.currentTimeMillis() < deadline)
				Thread.sleep(10);

			// Both plans must be stored in BOTH MonDdlStorage and L1 ExecPlanCache
			assertTrue(cache.isPlanCached(qidA), "qidA in L1");
			assertTrue(cache.isPlanCached(qidB), "qidB in L1");
			assertTrue(monDdlStore.containsKey(qidA), "qidA in MonDdlStorage");
			assertTrue(monDdlStore.containsKey(qidB), "qidB in MonDdlStorage");
			assertFalse(monDdlStore.containsKey("aaaa1111bbbb2222"), "Unrelated provider hash must NEVER pollute MonDdlStorage");
			assertFalse(monDdlStore.containsKey(qidC), "Unrequested qidC stays staged until actually requested");
			assertEquals("GcpQueryInsights", monDdlSources.get(qidA), "MonDdlStorage source for qidA");
			assertEquals("GcpQueryInsights", monDdlSources.get(qidB), "MonDdlStorage source for qidB");
			assertTrue(bridgeFetchCalls.get() >= 1, "Monitoring hash->SQL bridge should have been used for planB");

			// 1b. Staging promotion: requesting qidC later promotes it synchronously with 0 extra Cloud API calls
			int cloudBeforeStage = cloudFetchCalls.get();
			String fromStaging = cache.getPlan(qidC);
			assertNotNull(fromStaging, "Staged planC must promote synchronously on first getPlan(qidC)");
			assertEquals(cloudBeforeStage, cloudFetchCalls.get(), "Staging hit must NOT trigger another Cloud API call");
			assertEquals(1L, cache.getStatStagingHits(), "Staging hit stat incremented");
			assertTrue(monDdlStore.containsKey(qidC), "Promoted planC stored in MonDdlStorage");
			assertTrue(cache.isPlanCached(qidC), "Promoted planC cached in L1");

			// Verify Query Identifier was stamped into JSON
			JsonNode storedDocA = MAPPER.readTree(monDdlStore.get(qidA));
			assertEquals(Long.parseLong(qidA), storedDocA.path("Query Identifier").asLong(), "qidA stamped in JSON");
			JsonNode storedDocB = MAPPER.readTree(monDdlStore.get(qidB));
			assertEquals(Long.parseLong(qidB), storedDocB.path("Query Identifier").asLong(), "qidB stamped in JSON");
			assertTrue(storedDocB.path("Query Text").asText().contains("invoices"), "SQL text stamped in JSON for qidB");

			// 2. L1 hit does NOT touch MonDdlStorage or Cloud API
			int cloudBeforeL1 = cloudFetchCalls.get();
			int ddlReadsBeforeL1 = ddlReadCalls.get();
			String fromL1 = cache.getPlan(qidA);
			assertNotNull(fromL1, "L1 hit returns plan");
			assertEquals(cloudBeforeL1, cloudFetchCalls.get(), "L1 hit must not call Cloud API");
			assertEquals(ddlReadsBeforeL1, ddlReadCalls.get(), "L1 hit must not read MonDdlStorage");

			// 3. Simulate low-memory / OOM purge of ExecPlanCache -> L2 MonDdlStorage reloads transparently!
			cache.outOfMemoryHandler();
			assertEquals(0, cache.size(), "OOM handler cleared L1 cache");

			int cloudBeforeL2 = cloudFetchCalls.get();
			String reloaded = cache.getPlan(qidA);
			assertNotNull(reloaded, "After OOM purge, getPlan must reload from L2 MonDdlStorage");
			assertEquals(monDdlStore.get(qidA), reloaded, "Reloaded plan matches MonDdlStorage");
			assertEquals(1L, cache.getStatL2DdlHits(), "L2 hit counter incremented");
			assertTrue(cache.isPlanCached(qidA), "Reloaded plan repopulated L1 cache");
			assertEquals(cloudBeforeL2, cloudFetchCalls.get(), "L2 reload must NOT call Cloud API");

			// 4. Simulate midnight H2 rollover: MonDdlStorage is now empty, while qidA is still in L1
			monDdlStore.clear();
			int writesBeforeRollover = ddlWriteCalls.get();
			String afterRollover = cache.getPlan(qidA);
			assertNotNull(afterRollover, "L1 still serves plan after midnight rollover");
			assertTrue(monDdlStore.containsKey(qidA), "L1 hit after rollover must re-persist plan into today's MonDdlStorage");
			assertEquals(writesBeforeRollover + 1, ddlWriteCalls.get(), "Rollover triggered 1 re-persist write");
			assertEquals(1L, cache.getStatRolloverRepersists(), "Rollover repersist stat incremented");

			// 5. Negative-cache check: qidMissing was not found in poll -> repeat getPlan() does not re-poll
			int cloudBeforeNeg = cloudFetchCalls.get();
			assertNull(cache.getPlan(qidMissing), "Missing query still returns null");
			Thread.sleep(50);
			assertEquals(cloudBeforeNeg, cloudFetchCalls.get(), "Negative cache must suppress repeated Cloud API calls");
		}
		finally
		{
			cache.close();
		}
	}

	// -------------------------------------------------------------------------
	// 7. Real live GCP Cloud SQL Query Insights trace (exact wire schema from --listTraces)
	// -------------------------------------------------------------------------
	public void testLiveCloudSqlQueryInsightsTraceVerbatim() throws Exception
	{
		// Exact structure captured from GCP Cloud SQL PG 16 Enterprise (sandbox-team-p-shared-pg16-c7d48d)
		String liveTraceJson = "{"
			+ "\"projectId\": \"sandbox-team-p-1920f585\","
			+ "\"traceId\": \"02bfe4ef2ab6de967dafa1156e7c06e6\","
			+ "\"spans\": ["
			+ "  {"
			+ "    \"spanId\": \"8079259000612882042\","
			+ "    \"name\": \"Cloud SQL Query\","
			+ "    \"startTime\": \"2026-12-02T08:38:36.407732963Z\","
			+ "    \"endTime\":   \"2026-12-02T08:38:36.407912963Z\","
			+ "    \"labels\": {"
			+ "      \"database\": \"sandbox-ext-eventbridge\","
			+ "      \"gcp.project_id\": \"sandbox-team-p-1920f585\","
			+ "      \"instance\": \"sandbox-team-p-1920f585:sandbox-team-p-shared-pg16-c7d48d\","
			+ "      \"normalized_query\": \"select current_database() AS dbname ,schemaname ,relname ,((coalesce(heap_blks_read,$1) + coalesce(idx_blks_read,$2) + coalesce(toast_blks_read,$3) + coalesce(tidx_blks_read,$4)) + (coalesce(heap_b\","
			+ "      \"query_hash\": \"14121540068658259167\","
			+ "      \"userid\": \"dbxtune-monitor@mgmt-vms-02b8b9eb.iam\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"17264179680873365362\","
			+ "    \"parentSpanId\": \"8079259000612882042\","
			+ "    \"name\": \"Nested Loop\","
			+ "    \"startTime\": \"2026-12-02T08:38:36.407732963Z\","
			+ "    \"endTime\":   \"2026-12-02T08:38:36.407909963Z\","
			+ "    \"labels\": {"
			+ "      \"Actual Loops\": \"1\","
			+ "      \"Actual Startup Time\": \"0.175000\","
			+ "      \"Actual Total Time\": \"0.177000\","
			+ "      \"Join Type\": \"Left\","
			+ "      \"Node Type\": \"Nested Loop\","
			+ "      \"Plan Rows\": \"54\","
			+ "      \"Plan Width\": \"298\","
			+ "      \"Shared Hit Blocks\": \"15\","
			+ "      \"Startup Cost\": \"13.540000\","
			+ "      \"Total Cost\": \"708.690000\","
			+ "      \"gcp.project_id\": \"sandbox-team-p-1920f585\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"10353260057741489840\","
			+ "    \"parentSpanId\": \"17264179680873365362\","
			+ "    \"name\": \"Hash Join\","
			+ "    \"startTime\": \"2026-12-02T08:38:36.407732963Z\","
			+ "    \"endTime\":   \"2026-12-02T08:38:36.407908963Z\","
			+ "    \"labels\": {"
			+ "      \"Actual Loops\": \"1\","
			+ "      \"Actual Startup Time\": \"0.175000\","
			+ "      \"Actual Total Time\": \"0.176000\","
			+ "      \"Inner Unique\": \"true\","
			+ "      \"Join Type\": \"Inner\","
			+ "      \"Node Type\": \"Hash Join\","
			+ "      \"Plan Rows\": \"54\","
			+ "      \"Plan Width\": \"136\","
			+ "      \"Shared Hit Blocks\": \"15\","
			+ "      \"Startup Cost\": \"1.080000\","
			+ "      \"Total Cost\": \"21.350000\","
			+ "      \"gcp.project_id\": \"sandbox-team-p-1920f585\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"7337539017752164063\","
			+ "    \"parentSpanId\": \"10353260057741489840\","
			+ "    \"name\": \"Seq Scan\","
			+ "    \"startTime\": \"2026-12-02T08:38:36.407732963Z\","
			+ "    \"endTime\":   \"2026-12-02T08:38:36.407877963Z\","
			+ "    \"labels\": {"
			+ "      \"Actual Loops\": \"1\","
			+ "      \"Actual Rows\": \"108.000000\","
			+ "      \"Actual Startup Time\": \"0.011000\","
			+ "      \"Actual Total Time\": \"0.145000\","
			+ "      \"Alias\": \"c\","
			+ "      \"Node Type\": \"Seq Scan\","
			+ "      \"Plan Rows\": \"108\","
			+ "      \"Plan Width\": \"76\","
			+ "      \"Relation Name\": \"pg_class\","
			+ "      \"Rows Removed by Filter\": \"305\","
			+ "      \"Schema\": \"pg_catalog\","
			+ "      \"Shared Hit Blocks\": \"14\","
			+ "      \"Total Cost\": \"19.680000\","
			+ "      \"gcp.project_id\": \"sandbox-team-p-1920f585\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"13427421408216629757\","
			+ "    \"parentSpanId\": \"10353260057741489840\","
			+ "    \"name\": \"Hash\","
			+ "    \"startTime\": \"2026-12-02T08:38:36.407877963Z\","
			+ "    \"endTime\":   \"2026-12-02T08:38:36.407895963Z\","
			+ "    \"labels\": {"
			+ "      \"Actual Loops\": \"1\","
			+ "      \"Actual Rows\": \"1.000000\","
			+ "      \"Actual Startup Time\": \"0.017000\","
			+ "      \"Actual Total Time\": \"0.018000\","
			+ "      \"Hash Batches\": \"1\","
			+ "      \"Hash Buckets\": \"1024\","
			+ "      \"Node Type\": \"Hash\","
			+ "      \"Original Hash Batches\": \"1\","
			+ "      \"Original Hash Buckets\": \"1024\","
			+ "      \"Peak Memory Usage\": \"9\","
			+ "      \"Plan Rows\": \"2\","
			+ "      \"Plan Width\": \"68\","
			+ "      \"Shared Hit Blocks\": \"1\","
			+ "      \"Startup Cost\": \"1.060000\","
			+ "      \"Total Cost\": \"1.060000\","
			+ "      \"gcp.project_id\": \"sandbox-team-p-1920f585\""
			+ "    }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"16227379854513017485\","
			+ "    \"parentSpanId\": \"17264179680873365362\","
			+ "    \"name\": \"Index Only Scan\","
			+ "    \"startTime\": \"2026-12-02T08:38:36.407909963Z\","
			+ "    \"endTime\":   \"2026-12-02T08:38:36.407909964Z\","
			+ "    \"labels\": {"
			+ "      \"Alias\": \"t\","
			+ "      \"Index Name\": \"pg_class_oid_index\","
			+ "      \"Node Type\": \"Index Only Scan\","
			+ "      \"Plan Rows\": \"1\","
			+ "      \"Plan Width\": \"4\","
			+ "      \"Relation Name\": \"pg_class\","
			+ "      \"Scan Direction\": \"Forward\","
			+ "      \"Schema\": \"pg_catalog\","
			+ "      \"Startup Cost\": \"0.270000\","
			+ "      \"Total Cost\": \"0.440000\","
			+ "      \"gcp.project_id\": \"sandbox-team-p-1920f585\""
			+ "    }"
			+ "  }"
			+ "]"
			+ "}";

		JsonNode traceNode = MAPPER.readTree(liveTraceJson);
		CloudQueryPlan plan = GcpTracePlanStitcher.stitchTrace(
			traceNode, "sandbox-team-p-shared-pg16-c7d48d", "sandbox-team-p-1920f585:sandbox-team-p-shared-pg16-c7d48d");
		assertNotNull(plan, "Live Cloud SQL trace must stitch cleanly");
		assertEquals("14121540068658259167", plan.getQueryHash(), "Unsigned int64 query_hash extracted");
		assertEquals(0.177, plan.getExecutionTimeMs(), "Execution time prefers root plan Actual Total Time");

		// Verify wrong instance is rejected using live "instance" label
		assertNull(GcpTracePlanStitcher.stitchTrace(traceNode, "different-instance", "sandbox-team-p-1920f585:different-instance"),
			"Live 'instance' label must reject non-matching instances");

		JsonNode doc = MAPPER.readTree(plan.getPlanText());
		assertEquals("sandbox-ext-eventbridge", doc.path("Database").asText(), "Database metadata preserved");
		assertEquals("dbxtune-monitor@mgmt-vms-02b8b9eb.iam", doc.path("User").asText(), "User metadata preserved");
		assertEquals(0.177, doc.path("Execution Time").asDouble(), "Top-level Execution Time");

		// Root Nested Loop: Actual Rows omitted by GCP -> defaulted to 0 when Actual Loops >= 1
		JsonNode root = doc.path("Plan");
		assertEquals("Nested Loop", root.path("Node Type").asText(), "Root Node Type");
		assertEquals(0L, root.path("Actual Rows").asLong(), "Omitted Actual Rows defaulted to 0 for executed node");
		assertFalse(root.has("gcp.project_id"), "gcp.project_id must NOT leak into Plan node");

		// Hash Join: Inner Unique passed through as JSON boolean true
		JsonNode hashJoin = root.path("Plans").get(0);
		assertTrue(hashJoin.path("Inner Unique").isBoolean() && hashJoin.path("Inner Unique").asBoolean(),
			"Inner Unique passed through as JSON boolean true");

		// Seq Scan: Startup Cost omitted by GCP -> defaulted to 0.0; Actual Rows "108.000000" -> integer 108
		JsonNode seqScan = hashJoin.path("Plans").get(0);
		assertEquals(0.0,  seqScan.path("Startup Cost").asDouble(), "Omitted Startup Cost defaulted to 0.0");
		assertTrue(seqScan.path("Actual Rows").isIntegralNumber(), "Whole Actual Rows emitted as integer");
		assertEquals(108L, seqScan.path("Actual Rows").asLong(), "Actual Rows value");

		// Hash: Hash Buckets, Original Hash Buckets, Peak Memory Usage passed through as integers
		JsonNode hash = hashJoin.path("Plans").get(1);
		assertEquals(1024L, hash.path("Hash Buckets").asLong(), "Hash Buckets passed through");
		assertEquals(1024L, hash.path("Original Hash Buckets").asLong(), "Original Hash Buckets passed through");
		assertEquals(9L,    hash.path("Peak Memory Usage").asLong(), "Peak Memory Usage passed through");

		// Index Only Scan (never executed, 1ns span, no Actual* labels) -> Actual Loops = 0, no fake Actual Total Time!
		JsonNode neverExec = root.path("Plans").get(1);
		assertEquals("Index Only Scan", neverExec.path("Node Type").asText(), "Never-executed node type");
		assertEquals("Forward",         neverExec.path("Scan Direction").asText(), "Scan Direction passed through");
		assertEquals(0L,                neverExec.path("Actual Loops").asLong(), "Never-executed node must have Actual Loops = 0");
		assertFalse(neverExec.has("Actual Total Time"), "Never-executed node must not synthesize fake Actual Total Time");

		// Verify unsigned int64 query_hash matches signed PG queryid (-4325204005051292449)
		String signedPgId = Long.toString(Long.parseUnsignedLong("14121540068658259167"));
		assertTrue(GcpTracePlanStitcher.queryHashMatchesPgQueryId(signedPgId, "14121540068658259167"),
			"Unsigned query_hash must match signed PG queryid");

		// Verify prefix-aware SQL matching handles 1024-byte truncated normalized_query (cut mid-word "heap_b")
		String fullPgSql = "select current_database() AS dbname, schemaname, relname, "
			+ "((coalesce(heap_blks_read,$1) + coalesce(idx_blks_read,$2) + coalesce(toast_blks_read,$3) + coalesce(tidx_blks_read,$4)) + "
			+ "(coalesce(heap_blks_hit,$5) + coalesce(idx_blks_hit,$6))) as total_blks from pg_statio_user_tables";
		assertTrue(GcpTracePlanStitcher.normalizedSqlMatches(
				GcpTracePlanStitcher.normalizeSqlForMatching(fullPgSql),
				GcpTracePlanStitcher.normalizeSqlForMatching(plan.getNormalizedSql())),
			"Prefix-aware SQL matcher must handle mid-word queryStringLength truncation");
	}
}

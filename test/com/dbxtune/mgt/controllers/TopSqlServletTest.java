/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 ******************************************************************************/
package com.dbxtune.mgt.controllers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;

import com.dbxtune.central.controllers.ShowplanAseServlet;
import com.dbxtune.central.llm.LlmServerContextBuilder;
import com.dbxtune.mgt.controllers.TopSqlServlet.DayConnection;
import com.dbxtune.mgt.controllers.TopSqlServlet.DayResolution;
import com.dbxtune.mgt.controllers.TopSqlServlet.TopSqlRequest;
import com.dbxtune.sql.conn.DbxConnection;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained CLI verification suite for {@link TopSqlServlet}.
 *
 * Verifies:
 *   1. Multi-day midnight stitching across two separate H2 databases (SqlServerTune)
 *   2. Dictionary-compressed ($dcc$) SQL text resolution
 *   3. Plan regression & multi-plan detection + MonDdlStorage plan & table DDL lookup
 *   4. CmRowState newRowsMode ('auto' vs 'strict') safeguard
 *   5. In-flight [CmActiveStatements_abs] merging
 *   6. All 7 vendor adapters (SQL Server, Postgres PG17 + legacy PG11, ASE SqlCap + StmntCache,
 *      Oracle, MySQL, Db2, SAP HANA) and all 10 ranking angles
 *   7. Compare period (regressed / new / gone), plan changes, DbxTune's own SQL left out, 429 when busy
 */
public class TopSqlServletTest
{
	private static int _passed = 0;

	private static void assertTrue(boolean cond, String msg)
	{
		if (!cond)
			throw new AssertionError("ASSERTION FAILED: " + msg);
		_passed++;
	}

	private static void assertEquals(Object expected, Object actual, String msg)
	{
		if (expected == null ? actual != null : !expected.equals(actual))
			throw new AssertionError("ASSERTION FAILED: " + msg + " | expected=<" + expected + "> actual=<" + actual + ">");
		_passed++;
	}

	private static void assertNear(double expected, double actual, double eps, String msg)
	{
		if (Math.abs(expected - actual) > eps)
			throw new AssertionError("ASSERTION FAILED: " + msg + " | expected=" + expected + " actual=" + actual);
		_passed++;
	}

	private static DbxConnection openMemH2(String dbName) throws Exception
	{
		Class.forName("org.h2.Driver");
		return DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1", "sa", ""));
	}

	@SuppressWarnings("unchecked")
	private static void testSqlServerMultiDayStitchingAndDetail() throws Exception
	{
		DbxConnection d1 = openMemH2("tsq_ss_day1");
		DbxConnection d2 = openMemH2("tsq_ss_day2");

		String ddlDiff = ""
				+ "CREATE TABLE \"CmExecQueryStats_diff\" ("
				+ "  \"SessionSampleTime\" TIMESTAMP,"
				+ "  \"CmRowState\" INT,"
				+ "  \"dbname\" VARCHAR(128),"
				+ "  \"object_name\" VARCHAR(128),"
				+ "  \"query_hash\" VARCHAR(64),"
				+ "  \"query_plan_hash\" VARCHAR(64),"
				+ "  \"plan_handle\" VARCHAR(64),"
				+ "  \"creation_time\" TIMESTAMP,"
				+ "  \"SqlText$dcc$\" VARCHAR(64),"
				+ "  \"execution_count\" BIGINT,"
				+ "  \"total_elapsed_time\" BIGINT,"
				+ "  \"total_worker_time\" BIGINT,"
				+ "  \"total_logical_reads\" BIGINT,"
				+ "  \"total_physical_reads\" BIGINT,"
				+ "  \"total_logical_writes\" BIGINT,"
				+ "  \"total_spills\" BIGINT,"
				+ "  \"plan_generation_num\" BIGINT,"
				+ "  \"total_rows\" BIGINT,"
				+ "  \"total_grant_kb\" BIGINT,"
				+ "  \"total_used_grant_kb\" BIGINT,"
				+ "  \"total_dop\" BIGINT"
				+ ")";
		String ddlDcc = "CREATE TABLE \"CmExecQueryStats$dcc$SqlText\" (\"hashId\" VARCHAR(64), \"colVal\" CLOB)";

		for (DbxConnection c : Arrays.asList(d1, d2))
		{
			try (Statement st = c.createStatement())
			{
				st.execute(ddlDiff);
				st.execute(ddlDcc);
				st.execute("INSERT INTO \"CmExecQueryStats$dcc$SqlText\" VALUES ('h_q1', 'SELECT o.id, c.name FROM dbo.orders o JOIN dbo.customers c ON c.id = o.cust_id WHERE o.status = ?')");
				st.execute("INSERT INTO \"CmExecQueryStats$dcc$SqlText\" VALUES ('h_q2', 'UPDATE dbo.inventory SET qty = qty - 1 WHERE sku = ?')");
				st.execute("INSERT INTO \"CmExecQueryStats$dcc$SqlText\" VALUES ('h_old', 'SELECT * FROM dbo.legacy_cached_3_days_ago')");
				st.execute("INSERT INTO \"CmExecQueryStats$dcc$SqlText\" VALUES ('h_dw', 'SELECT SUM(amount) FROM dbo.dw_fact_sales OPTION (RECOMPILE)')");
			}
		}

		// Day 1 (2026-11-29 23:10): Query 1 uses fast Plan A (100 execs, 200ms total = 2.0ms avg)
		try (Statement st = d1.createStatement())
		{
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ("
					+ "'2026-11-29 23:10:00', 0, 'OrdersDB', 'usp_GetOrders', '0xAAA1', '0xP1', '0xHANDLE_P1', '2026-11-29 20:00:00', 'h_q1',"
					+ "100, 200000, 150000, 5000, 100, 0, 0, 0, 1000, 2048, 1024, 100)");
			// Old cached row seen for first time (CmRowState=1, creation_time 3 days earlier) -> must be skipped in auto & strict!
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ("
					+ "'2026-11-29 23:10:00', 1, 'OrdersDB', NULL, '0xOLD9', '0xP9', '0xHANDLE_P9', '2026-11-26 10:00:00', 'h_old',"
					+ "999999, 999000000, 999000000, 999999, 999999, 0, 0, 0, 1, 0, 0, 1)");
		}

		// Day 2 (2026-11-30 00:20): Query 1 switches to regressed Plan B (50 execs, 1500ms total = 30.0ms avg, 800 spills!)
		// Plus Query 2 (high executions) + DW Newly Compiled Query (CmRowState=1, compiled 1 min before sample!)
		try (Statement st = d2.createStatement())
		{
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ("
					+ "'2026-11-30 00:20:00', 0, 'OrdersDB', 'usp_GetOrders', '0xAAA1', '0xP2', '0xHANDLE_P2', '2026-11-30 00:15:00', 'h_q1',"
					+ "50, 1500000, 300000, 45000, 9000, 0, 800, 1, 500, 8192, 8000, 50)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ("
					+ "'2026-11-30 00:25:00', 0, 'OrdersDB', NULL, '0xBBB2', '0xPB', '0xHANDLE_PB', '2026-11-29 12:00:00', 'h_q2',"
					+ "10000, 400000, 350000, 20000, 0, 12000, 0, 237746, 10000, 0, 0, 10000)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ("
					+ "'2026-11-30 00:30:00', 1, 'OrdersDB', NULL, '0xDW01', '0xPDW', '0xHANDLE_DW', '2026-11-30 00:29:15', 'h_dw',"
					+ "1, 600000, 500000, 30000, 15000, 0, 200, 1, 1, 16384, 16000, 4)");

			// MonDdlStorage on Day 2: XML Showplan + Table DDL for orders
			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(128), \"owner\" VARCHAR(128), \"objectName\" VARCHAR(256), \"type\" VARCHAR(10),"
					+ "\"source\" VARCHAR(128), \"sampleTime\" TIMESTAMP, \"objectText\" CLOB, \"extraInfoText\" CLOB)");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'statement_cache', 'OrdersDB', '0xHANDLE_P1', 'SS', 'CmExecQueryStats', '2026-11-30 00:20:00', '', '<ShowPlanXML><BatchSequence/></ShowPlanXML>')");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'OrdersDB', 'dbo', 'orders', 'U', 'DDL', '2026-11-30 00:20:00', 'CREATE TABLE dbo.orders (id INT PRIMARY KEY, cust_id INT, status VARCHAR(20))', 'CREATE INDEX ix_orders_status ON dbo.orders(status)')");

			// Active In-Flight statement at 00:59:30 (30s before endTs 01:00:00)
			st.execute("CREATE TABLE \"CmActiveStatements_abs\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"dbname\" VARCHAR(128), \"lastKnownSql\" CLOB,"
					+ "\"exec_elapsed_time_ms\" BIGINT, \"exec_cpu_time\" BIGINT, \"exec_logical_reads\" BIGINT)");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ("
					+ "'2026-11-30 00:59:30', 'OrdersDB', 'SELECT /* stuck_etl */ COUNT(*) FROM dbo.huge_archive', 45000, 12000, 88000)");
		}

		List<DayConnection> days = Arrays.asList(
				new DayConnection("2026-11-29", d1, false),
				new DayConnection("2026-11-30", d2, true)
		);

		TopSqlRequest req = new TopSqlRequest();
		req.startTs       = Timestamp.valueOf("2026-11-29 22:00:00");
		req.endTs         = Timestamp.valueOf("2026-11-30 01:00:00");
		req.rankBy        = "elapsed";
		req.aggMode       = "total";
		req.includeActive = true;
		req.newRowsMode   = "auto";

		Map<String, Object> res = TopSqlServlet.executeTopSql(days, "SqlServerTune", req);
		assertEquals("sqlserver", res.get("vendor"), "SQL Server vendor key");
		assertEquals(1, res.get("inFlightMerged"), "One in-flight statement merged");

		List<Map<String, Object>> stmts = (List<Map<String, Object>>) res.get("statements");
		// Expect: 0xAAA1 (1700ms), active_... (45000ms! ranked #1 by elapsed!), 0xDW01 (600ms, newlyCompiled), 0xBBB2 (400ms); 0xOLD9 excluded!
		assertEquals(4, stmts.size(), "4 statements matched (old un-diffed row 0xOLD9 excluded, newly compiled 0xDW01 & active included)");
		assertTrue(stmts.stream().noneMatch(s -> "0xOLD9".equals(s.get("statementId"))), "0xOLD9 must be excluded");

		Map<String, Object> q1 = stmts.stream().filter(s -> "0xAAA1".equals(s.get("statementId"))).findFirst().orElseThrow();
		assertEquals(150L, q1.get("execs"), "0xAAA1 stitched execs (100 + 50)");
		assertNear(1700.0, ((Number) q1.get("elapsedMs")).doubleValue(), 0.2, "0xAAA1 stitched elapsedMs (200 + 1500)");
		assertNear(450.0,  ((Number) q1.get("cpuMs")).doubleValue(),     0.2, "0xAAA1 stitched cpuMs (150 + 300)");
		assertNear(1250.0, ((Number) q1.get("waitMs")).doubleValue(),    0.2, "0xAAA1 stitched waitMs");
		assertEquals(50000L, q1.get("lio"), "0xAAA1 stitched LIO");
		assertEquals(9100L,  q1.get("pio"), "0xAAA1 stitched PIO");
		assertNear(800.0, ((Number) q1.get("sortSpill")).doubleValue(), 0.1, "0xAAA1 spills");
		assertEquals(1L, q1.get("compileCount"), "0xAAA1 mid-window plan switch counts 1 recompile");
		assertEquals(2, q1.get("planCount"), "0xAAA1 saw 2 distinct plans across midnight");
		assertEquals(Boolean.TRUE, q1.get("hasMultiplePlans"), "hasMultiplePlans true");
		assertEquals(Boolean.TRUE, q1.get("planRegressed"), "planRegressed true (30ms vs 2ms)");
		assertPlanSeries(q1, "0xAAA1");
		assertTrue(((String) q1.get("sqlText")).contains("FROM dbo.orders"), "$dcc$ SQL text decompressed");

		// Verify Inspector per-metric sparkSeries (core angles + extras)
		Map<String, List<Number>> spk = (Map<String, List<Number>>) q1.get("sparkSeries");
		assertEquals(50000L, spk.get("lio").stream().mapToLong(Number::longValue).sum(), "sparkSeries.lio sums to 50000");
		assertEquals(9100L,  spk.get("pio").stream().mapToLong(Number::longValue).sum(), "sparkSeries.pio sums to 9100");
		assertNear(800.0,    spk.get("sort").stream().mapToDouble(Number::doubleValue).sum(), 0.1, "sparkSeries.sort sums to 800");
		assertNear(10240.0,  spk.get("extra:grantKb").stream().mapToDouble(Number::doubleValue).sum(), 0.5, "sparkSeries.extra:grantKb sums to 10240");
		assertNear(9024.0,   spk.get("extra:usedGrantKb").stream().mapToDouble(Number::doubleValue).sum(), 0.5, "sparkSeries.extra:usedGrantKb sums to 9024");
		assertNear(150.0,    spk.get("extra:dopSum").stream().mapToDouble(Number::doubleValue).sum(), 0.5, "sparkSeries.extra:dopSum sums to 150");
		assertTrue(spk.get("extra:avgDop").stream().anyMatch(v -> Math.abs(v.doubleValue() - 1.0) < 0.01), "sparkSeries.extra:avgDop contains 1.0");

		// Verify high PK plan_generation_num (237746) on cached 0xBBB2 does NOT inflate compileCount
		Map<String, Object> q2 = stmts.stream().filter(s -> "0xBBB2".equals(s.get("statementId"))).findFirst().orElseThrow();
		assertEquals(0L, q2.get("compileCount"), "High PK plan_generation_num on existing cached plan does not inflate compileCount");

		// Check rollover flag in timeline
		List<Map<String, Object>> timeline = (List<Map<String, Object>>) res.get("timeline");
		assertTrue(timeline.stream().anyMatch(b -> Boolean.TRUE.equals(b.get("rollover"))), "Timeline marks H2 day rollover");

		// Test strict mode excludes 0xDW01
		req.newRowsMode   = "strict";
		req.includeActive = false;
		req.rankBy        = "execs";
		Map<String, Object> resStrict = TopSqlServlet.executeTopSql(days, "SqlServerTune", req);
		List<Map<String, Object>> strictStmts = (List<Map<String, Object>>) resStrict.get("statements");
		assertEquals(2, strictStmts.size(), "Strict mode excludes newly compiled 0xDW01");
		assertEquals("0xBBB2", strictStmts.get(0).get("statementId"), "Ranked #1 by execs is 0xBBB2 (10,000 execs)");

		// Test detail endpoint (MonDdlStorage plan + parsed table DDL)
		TopSqlRequest detReq = new TopSqlRequest();
		detReq.action      = "detail";
		detReq.startTs     = req.startTs;
		detReq.endTs       = req.endTs;
		detReq.dbname      = "OrdersDB";
		detReq.statementId = "0xAAA1";
		detReq.planHandle  = (String) q1.get("planHandle");
		detReq.sqlTextHint = (String) q1.get("sqlText");

		Map<String, Object> det = TopSqlServlet.executeStatementDetail(days, "SqlServerTune", detReq);
		List<Map<String, Object>> plans  = (List<Map<String, Object>>) det.get("plans");
		List<Map<String, Object>> tables = (List<Map<String, Object>>) det.get("tables");
		assertEquals(1, plans.size(), "Detail found stored XML plan in MonDdlStorage");
		assertTrue(((String) plans.get(0).get("planText")).contains("<ShowPlanXML>"), "Plan XML text returned");
		assertEquals(1, tables.size(), "Detail resolved dbo.orders DDL via SqlParserUtils");
		assertTrue(((String) det.get("ddlContext")).contains("ix_orders_status"), "ddlContext includes index DDL");

		d1.closeNoThrow();
		d2.closeNoThrow();
	}

	@SuppressWarnings("unchecked")
	private static void testAllOtherVendorsAndLegacySchemas() throws Exception
	{
		Timestamp tStart = Timestamp.valueOf("2026-11-30 08:00:00");
		Timestamp tEnd   = Timestamp.valueOf("2026-11-30 12:00:00");

		// 1. PostgreSQL 17 (full columns) + PostgreSQL 11 (legacy schema missing wal_bytes, plans, total_plan_time)
		DbxConnection pg17 = openMemH2("tsq_pg17");
		DbxConnection pg11 = openMemH2("tsq_pg11");
		try (Statement st = pg17.createStatement())
		{
			st.execute("CREATE TABLE \"CmPgStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"datname\" VARCHAR(64), \"usename\" VARCHAR(64), \"queryid\" BIGINT,"
					+ "\"query\" CLOB, \"calls\" BIGINT, \"total_time\" DOUBLE, \"total_plan_time\" DOUBLE, \"plans\" BIGINT,"
					+ "\"blk_read_time\" DOUBLE, \"blk_write_time\" DOUBLE, \"shared_blks_hit\" BIGINT, \"shared_blks_read\" BIGINT,"
					+ "\"shared_blks_dirtied\" BIGINT, \"shared_blks_written\" BIGINT, \"temp_blks_written\" BIGINT, \"temp_blks_read\" BIGINT,"
					+ "\"wal_bytes\" BIGINT, \"rows\" BIGINT)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ("
					+ "'2026-11-30 09:00:00', 'payments', 'app_user', 123456789, 'SELECT * FROM ledger WHERE acct = $1',"
					+ "500, 2500.0, 100.0, 5, 400.0, 0.0, 20000, 1200, 50, 10, 300, 100, 1048576, 5000)");
		}
		try (Statement st = pg11.createStatement())
		{
			// Legacy PG 11: no total_plan_time, no plans, no wal_bytes
			st.execute("CREATE TABLE \"CmPgStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"datname\" VARCHAR(64), \"usename\" VARCHAR(64), \"queryid\" BIGINT,"
					+ "\"query\" CLOB, \"calls\" BIGINT, \"total_time\" DOUBLE,"
					+ "\"shared_blks_hit\" BIGINT, \"shared_blks_read\" BIGINT, \"temp_blks_written\" BIGINT, \"rows\" BIGINT)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ("
					+ "'2026-11-30 09:30:00', 'legacy_db', 'postgres', 98765, 'SELECT 1', 10, 50.0, 100, 5, 0, 10)");
		}

		TopSqlRequest req = new TopSqlRequest();
		req.startTs = tStart;
		req.endTs   = tEnd;
		req.rankBy  = "sort";
		Map<String, Object> pgRes = TopSqlServlet.executeTopSql(
				Arrays.asList(new DayConnection("d1", pg11, false), new DayConnection("d2", pg17, true)),
				"PostgresTune", req);
		List<Map<String, Object>> pgStmts = (List<Map<String, Object>>) pgRes.get("statements");
		assertEquals(1, pgStmts.size(), "Postgres sort ranking filters out 0-temp query and returns temp-writing query");
		assertEquals("123456789", pgStmts.get(0).get("statementId"), "PG17 queryid");
		assertNear(300.0, ((Number) pgStmts.get(0).get("sortSpill")).doubleValue(), 0.01, "Postgres temp = temp_blks_written only (a spill read back is not counted again)");
		assertEquals(50L, pgStmts.get(0).get("writes"), "Postgres writes = shared_blks_dirtied only (not + shared_blks_written)");
		assertEquals("Temp Blocks Written", ((Map<String, String>) pgRes.get("angleLabels")).get("sort"), "Postgres sort label");
		pg17.closeNoThrow();
		pg11.closeNoThrow();

		// 2. Sybase ASE (MonSqlCapStatements$dcc$SQLText AND CmStmntCacheDetails$dcc$sqltext lowercase DCC + MonDdlStorage XML SQL)
		DbxConnection ase = openMemH2("tsq_ase");
		try (Statement st = ase.createStatement())
		{
			st.execute("CREATE TABLE \"MonSqlCapStatements\" ("
					+ "\"StartTime\" TIMESTAMP, \"ErrorStatus\" INT, \"DBName\" VARCHAR(64), \"ProcName\" VARCHAR(64),"
					+ "\"NormJavaSqlHashCode\" INT, \"JavaSqlHashCode\" INT, \"SSQLID\" INT, \"SQLText$dcc$\" VARCHAR(64),"
					+ "\"Elapsed_ms\" BIGINT, \"CpuTime\" BIGINT, \"WaitTime\" BIGINT,"
					+ "\"LogicalReads\" BIGINT, \"PhysicalReads\" BIGINT, \"PagesModified\" BIGINT,"
					+ "\"SortCount\" BIGINT, \"WorkTables\" BIGINT, \"QueryOptimizationTime\" BIGINT, \"RowsAffected\" BIGINT)");
			st.execute("CREATE TABLE \"MonSqlCapStatements$dcc$SQLText\" (\"hashId\" VARCHAR(64), \"colVal\" CLOB)");
			st.execute("INSERT INTO \"MonSqlCapStatements$dcc$SQLText\" VALUES ('7a4fa9eef5a913a6aa373b630b866e94', 'exec sp_trade @id = 42')");
			st.execute("INSERT INTO \"MonSqlCapStatements\" VALUES ("
					+ "'2026-11-30 10:00:00', 0, 'trading', 'sp_trade', -1, 778899, 101, '7a4fa9eef5a913a6aa373b630b866e94', 800, 300, 500, 9000, 400, 50, 2, 1, 15, 10)");

			// Note: CmStmntCacheDetails uses lowercase 'sqltext' -> 'sqltext$dcc$' and 'CmStmntCacheDetails$dcc$sqltext'
			st.execute("CREATE TABLE \"CmStmntCacheDetails_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"DBName\" VARCHAR(64), \"ObjectName\" VARCHAR(64),"
					+ "\"Hashkey\" INT, \"SSQLID\" INT, \"sqltext$dcc$\" VARCHAR(64), \"UseCountDiff\" BIGINT,"
					+ "\"TotalElapsedTimeDiff\" BIGINT, \"TotalCpuTimeDiff\" BIGINT, \"TotalLioDiff\" BIGINT, \"TotalPioDiff\" BIGINT,"
					+ "\"SortCountDiff\" BIGINT, \"SortSpilledCount\" BIGINT)");
			st.execute("CREATE TABLE \"CmStmntCacheDetails$dcc$sqltext\" (\"hashId\" VARCHAR(64), \"colVal\" CLOB)");
			st.execute("INSERT INTO \"CmStmntCacheDetails$dcc$sqltext\" VALUES ('7a4fa9eef5a913a6aa373b630b866e94', 'select * from positions where account_id = ?')");
			st.execute("INSERT INTO \"CmStmntCacheDetails_diff\" VALUES ("
					+ "'2026-11-30 10:05:00', 0, 'trading', '*ss0101', 554433, 101, '7a4fa9eef5a913a6aa373b630b866e94', 200, 600, 450, 12000, 20, 4, 0)");
			// Second statement where sqltext was NOT sampled (NULL), resolved from MonDdlStorage ASE XML showplan CDATA!
			st.execute("INSERT INTO \"CmStmntCacheDetails_diff\" VALUES ("
					+ "'2026-11-30 10:06:00', 0, 'trading', '*ss0202', 665544, 202, NULL, 50, 400, 250, 5000, 10, 0, 0)");
			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(128), \"owner\" VARCHAR(128), \"objectName\" VARCHAR(256), \"type\" VARCHAR(10),"
					+ "\"source\" VARCHAR(128), \"sampleTime\" TIMESTAMP, \"objectText\" CLOB, \"extraInfoText\" CLOB)");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'statement_cache', 'ssql', '*ss0202', 'SS', 'CmStmntCacheDetails', '2026-11-30 10:06:00', '', '<query><![CDATA[SQL Text: select * from trades where trade_dt >= ?]]></query>')");
		}
		req.rankBy = "share";
		req.source = "auto";
		Map<String, Object> aseCapRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("today", ase, true)), "AseTune", req);
		assertEquals("MonSqlCapStatements", aseCapRes.get("sourceTable"), "ASE auto-selects MonSqlCapStatements when populated");
		List<Map<String, Object>> aseCapStmts = (List<Map<String, Object>>) aseCapRes.get("statements");
		assertEquals(1, aseCapStmts.size(), "ASE SqlCap row returned");
		assertEquals("778899", aseCapStmts.get(0).get("statementId"), "ASE SqlCap falls back from NormJavaSqlHashCode=-1 to JavaSqlHashCode");
		assertEquals("exec sp_trade @id = 42", aseCapStmts.get(0).get("sqlText"), "ASE MonSqlCapStatements$dcc$SQLText MD5 resolved");
		assertTrue(aseCapStmts.get(0).get("plans") == null || ((List<Map<String, Object>>) aseCapStmts.get(0).get("plans")).get(0).get("series") == null,
				"ASE SqlCap with 1 plan: no Plan Samples series");

		// Plan Samples: the detail of an ASE SQL Capture statement has its executions [startMs, elapsedMs, cpuMs, lio, planId]
		// (no MonSqlCapWaitInfo table here: the executions are still read)
		TopSqlRequest aseDetReq = new TopSqlRequest();
		aseDetReq.action      = "detail";
		aseDetReq.source      = "sqlcap";
		aseDetReq.startTs     = req.startTs;
		aseDetReq.endTs       = req.endTs;
		aseDetReq.dbname      = "trading";
		aseDetReq.statementId = "778899";
		Map<String, Object> aseDet = TopSqlServlet.executeStatementDetail(Collections.singletonList(new DayConnection("today", ase, true)), "AseTune", aseDetReq);
		List<Object[]> aseExecs = (List<Object[]>) aseDet.get("executions");
		assertTrue(aseExecs != null && aseExecs.size() == 1, "ASE SqlCap detail returns 1 execution, got " + (aseExecs == null ? "null" : aseExecs.size()));
		if (aseExecs != null && aseExecs.size() == 1)
		{
			Object[] e = aseExecs.get(0);
			assertEquals(java.sql.Timestamp.valueOf("2026-11-30 10:00:00").getTime(), e[0], "ASE execution startMs");
			assertNear(800.0, ((Number) e[1]).doubleValue(), 0.01, "ASE execution elapsedMs");
			assertNear(300.0, ((Number) e[2]).doubleValue(), 0.01, "ASE execution cpuMs");
			assertEquals(9000L, e[3], "ASE execution lio");
			assertEquals("101", e[4], "ASE execution planId = SSQLID when there is no PlanID column");
		}

		req.source = "cache";
		Map<String, Object> aseCacheRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("today", ase, true)), "AseTune", req);
		assertEquals("CmStmntCacheDetails_diff", aseCacheRes.get("sourceTable"), "ASE source=cache switches to CmStmntCacheDetails_diff");
		List<Map<String, Object>> aseCacheStmts = (List<Map<String, Object>>) aseCacheRes.get("statements");
		assertEquals(2, aseCacheStmts.size(), "ASE StmntCache 2 rows returned");
		Map<String, Object> aseS1 = aseCacheStmts.stream().filter(s -> "554433".equals(s.get("statementId"))).findFirst().orElseThrow();
		Map<String, Object> aseS2 = aseCacheStmts.stream().filter(s -> "665544".equals(s.get("statementId"))).findFirst().orElseThrow();
		assertEquals("select * from positions where account_id = ?", aseS1.get("sqlText"), "ASE lowercase CmStmntCacheDetails$dcc$sqltext MD5 resolved (not 7a4fa9eef5a913a6aa373b630b866e94)");
		assertEquals("select * from trades where trade_dt >= ?", aseS2.get("sqlText"), "ASE null sqltext resolved from MonDdlStorage XML plan CDATA");
		ase.closeNoThrow();

		// 3. Oracle (CmSqlStats_diff)
		DbxConnection ora = openMemH2("tsq_ora");
		try (Statement st = ora.createStatement())
		{
			st.execute("CREATE TABLE \"CmSqlStats_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"CON_NAME\" VARCHAR(64), \"SQL_ID\" VARCHAR(32),"
					+ "\"PLAN_HASH_VALUE\" BIGINT, \"SQL_FULLTEXT\" CLOB, \"EXECUTIONS\" BIGINT,"
					+ "\"ELAPSED_TIME\" BIGINT, \"CPU_TIME\" BIGINT, \"USER_IO_WAIT_TIME\" BIGINT, \"APPLICATION_WAIT_TIME\" BIGINT,"
					+ "\"CONCURRENCY_WAIT_TIME\" BIGINT, \"CLUSTER_WAIT_TIME\" BIGINT,"
					+ "\"BUFFER_GETS\" BIGINT, \"DISK_READS\" BIGINT, \"DIRECT_WRITES\" BIGINT, \"SORTS\" BIGINT, \"PARSE_CALLS\" BIGINT, \"ROWS_PROCESSED\" BIGINT)");
			st.execute("INSERT INTO \"CmSqlStats_diff\" VALUES ("
					+ "'2026-11-30 10:15:00', 0, 'PDB1', '8f3k9abc12345', 332211, 'SELECT * FROM hr.employees WHERE dept_id = :1',"
					+ "40, 1200000, 400000, 600000, 200000, 0, 0, 18000, 2500, 0, 12, 4, 400)");
		}
		req.source = "auto";
		req.rankBy = "wait";
		Map<String, Object> oraRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("today", ora, true)), "OracleTune", req);
		List<Map<String, Object>> oraStmts = (List<Map<String, Object>>) oraRes.get("statements");
		assertEquals(1, oraStmts.size(), "Oracle statement returned");
		assertNear(800.0, ((Number) oraStmts.get(0).get("waitMs")).doubleValue(), 0.2, "Oracle waitMs sums wait classes (600ms + 200ms)");
		ora.closeNoThrow();

		// 4. MySQL (CmStatements_diff)
		DbxConnection my = openMemH2("tsq_mysql");
		try (Statement st = my.createStatement())
		{
			st.execute("CREATE TABLE \"CmStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"SchemaName\" VARCHAR(64), \"Digest\" VARCHAR(64),"
					+ "\"DigestText\" CLOB, \"ExecCount\" BIGINT, \"TotalTimeMs\" DOUBLE, \"LockTimeMs\" DOUBLE, \"CpuTimeMs\" DOUBLE,"
					+ "\"RowsExamined\" BIGINT, \"RowsAffected\" BIGINT, \"RowsSent\" BIGINT, \"SortRows\" BIGINT, \"TmpDiskTables\" BIGINT, \"NoIndexUsed\" BIGINT)");
			st.execute("INSERT INTO \"CmStatements_diff\" VALUES ("
					+ "'2026-11-30 10:20:00', 0, 'shop', 'd123456789abcdef', 'SELECT * FROM products WHERE category = ?', "
					+ "250, 950.0, 150.0, 800.0, 125000, 0, 2500, 5000, 3, 250)");
		}
		req.rankBy = "lio";
		Map<String, Object> myRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("today", my, true)), "MySqlTune", req);
		assertEquals(1, ((List<?>) myRes.get("statements")).size(), "MySQL statement returned");
		my.closeNoThrow();

		// 5. Db2 (CmStatements_diff)
		DbxConnection db2 = openMemH2("tsq_db2");
		try (Statement st = db2.createStatement())
		{
			st.execute("CREATE TABLE \"CmStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"PACKAGE_SCHEMA\" VARCHAR(64), \"PACKAGE_NAME\" VARCHAR(64),"
					+ "\"EXECUTABLE_ID\" VARCHAR(64), \"STMT_TEXT\" CLOB, \"NUM_EXECUTIONS\" BIGINT,"
					+ "\"STMT_EXEC_TIME_MS\" DOUBLE, \"TOTAL_CPU_TIME_MS\" DOUBLE, \"TOTAL_ACT_WAIT_TIME_MS\" DOUBLE,"
					+ "\"LOGICAL_READS\" BIGINT, \"PHYSICAL_READS\" BIGINT, \"ROWS_MODIFIED\" BIGINT, \"TOTAL_SORTS\" BIGINT, \"SORT_OVERFLOWS\" BIGINT, \"NUM_COMPILATIONS\" BIGINT, \"ROWS_RETURNED\" BIGINT)");
			st.execute("INSERT INTO \"CmStatements_diff\" VALUES ("
					+ "'2026-11-30 10:30:00', 0, 'FIN', 'PKG1', 'x010000ABCD', 'SELECT * FROM GL_POSTINGS', 80, 1400.0, 900.0, 500.0, 44000, 1200, 0, 20, 3, 2, 800)");
		}
		req.rankBy = "pio";
		Map<String, Object> db2Res = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("today", db2, true)), "Db2Tune", req);
		assertEquals(1, ((List<?>) db2Res.get("statements")).size(), "Db2 statement returned");
		db2.closeNoThrow();

		// 6. SAP HANA (CmPlanCacheDetails_diff)
		DbxConnection hana = openMemH2("tsq_hana");
		try (Statement st = hana.createStatement())
		{
			st.execute("CREATE TABLE \"CmPlanCacheDetails_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"SCHEMA_NAME\" VARCHAR(64), \"USER_NAME\" VARCHAR(64),"
					+ "\"STATEMENT_HASH\" VARCHAR(64), \"PLAN_ID\" BIGINT, \"STATEMENT_STRING\" CLOB,"
					+ "\"EXECUTION_COUNT\" BIGINT, \"TOTAL_EXECUTION_TIME\" BIGINT, \"TOTAL_LOCK_WAIT_DURATION\" BIGINT,"
					+ "\"PLAN_MEMORY_SIZE\" BIGINT, \"PREPARATION_COUNT\" BIGINT, \"TOTAL_PREPARATION_TIME\" BIGINT, \"TOTAL_RESULT_RECORD_COUNT\" BIGINT)");
			st.execute("INSERT INTO \"CmPlanCacheDetails_diff\" VALUES ("
					+ "'2026-11-30 10:45:00', 0, 'SAPABAP1', 'SAPUSER', '99887766aabbccdd', 42, 'SELECT * FROM VBAK WHERE MANDT = ?', "
					+ "300, 3600000, 600000, 10485760, 5, 25000, 3000)");
		}
		req.rankBy = "compile";
		Map<String, Object> hanaRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("today", hana, true)), "HanaTune", req);
		List<Map<String, Object>> hanaStmts = (List<Map<String, Object>>) hanaRes.get("statements");
		assertEquals(1, hanaStmts.size(), "HANA statement returned");
		assertNear(3600.0, ((Number) hanaStmts.get(0).get("elapsedMs")).doubleValue(), 0.2, "HANA microsecond-to-ms conversion");
		hana.closeNoThrow();
	}

	private static void testEmbeddedJettyHttpAndTimestampParsing() throws Exception
	{
		long anchor = Timestamp.valueOf("2026-11-30 12:00:00").getTime();
		assertEquals(Timestamp.valueOf("2026-11-30 08:00:00"), TopSqlServlet.parseTimestampExpr("-4h", anchor), "-4h relative timestamp");
		assertEquals(Timestamp.valueOf("2026-11-30 11:30:00"), TopSqlServlet.parseTimestampExpr("-30m", anchor), "-30m relative timestamp");
		assertEquals(Timestamp.valueOf("2026-11-28 12:00:00"), TopSqlServlet.parseTimestampExpr("-2d", anchor), "-2d relative timestamp");
		assertEquals(Timestamp.valueOf("2026-11-30 01:15:00"), TopSqlServlet.parseTimestampExpr("2026-11-30T01:15:00", anchor), "ISO timestamp");

		Server server = new Server(0);
		ServletContextHandler ctx = new ServletContextHandler();
		ctx.setContextPath("/api");
		ctx.addServlet(new ServletHolder(new TopSqlServlet()), "/mgt/top-sql");
		server.setHandler(ctx);
		server.start();
		try
		{
			int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
			HttpClient client = HttpClient.newHttpClient();

			// Bad hours parameter -> HTTP 400 JSON error
			HttpResponse<String> badResp = client.send(
					HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?hours=-5")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(400, badResp.statusCode(), "Negative hours returns HTTP 400");
			assertTrue(badResp.body().contains("bad-param"), "HTTP 400 body contains bad-param error code");

			// Bad days parameter -> HTTP 400 JSON error
			HttpResponse<String> badDaysResp = client.send(
					HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?days=-2")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(400, badDaysResp.statusCode(), "Negative days returns HTTP 400");

			// Valid days parameter & days=all when PCS is not initialized -> HTTP 503 (validates days parsing succeeds!)
			HttpResponse<String> validDaysResp = client.send(
					HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?days=8&rankBy=share")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(503, validDaysResp.statusCode(), "Valid days=8 parses cleanly (503 no-pcs)");

			HttpResponse<String> allDaysResp = client.send(
					HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?days=all&rankBy=share")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(503, allDaysResp.statusCode(), "Valid days=all parses cleanly (503 no-pcs)");

			// Valid params when PCS is not initialized -> HTTP 503 JSON error (clean UTF-8 JSON, no 500 stacktrace)
			HttpResponse<String> noPcsResp = client.send(
					HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?hours=4&rankBy=share")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(503, noPcsResp.statusCode(), "Missing PCS returns HTTP 503");
			assertTrue(noPcsResp.body().contains("no-pcs"), "HTTP 503 body contains no-pcs error code");

			// Large 16 KB sqlText: GET exceeds Jetty's default 8 KB header limit (HTTP 431),
			// whereas POST (application/x-www-form-urlencoded) succeeds through TopSqlServlet.doPost!
			StringBuilder bigSql = new StringBuilder("SELECT ");
			for (int i = 0; i < 1600; i++)
				bigSql.append("col_").append(i).append(", ");
			bigSql.append("1 FROM dbo.huge_table WHERE id = @P0");
			String encodedBigSql = java.net.URLEncoder.encode(bigSql.toString(), java.nio.charset.StandardCharsets.UTF_8);

			HttpResponse<String> getTooLargeResp = client.send(
					HttpRequest.newBuilder()
							.uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?action=detail&statementId=19693999&sqlText=" + encodedBigSql))
							.GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertTrue(getTooLargeResp.statusCode() == 414 || getTooLargeResp.statusCode() == 431,
					"GET with 16 KB sqlText exceeds Jetty 8 KB header/URI limit (414/431), got=" + getTooLargeResp.statusCode());

			String postBody = "action=detail&source=querystore&dbname=Analytics&statementId=19693999&hours=12&sqlText=" + encodedBigSql;
			HttpResponse<String> postResp = client.send(
					HttpRequest.newBuilder()
							.uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql"))
							.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
							.POST(HttpRequest.BodyPublishers.ofString(postBody, java.nio.charset.StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(503, postResp.statusCode(), "POST with 16 KB sqlText bypasses 8 KB header limit and reaches servlet (503 no-pcs, not 431/405)");
			assertTrue(postResp.body().contains("no-pcs"), "POST response returns clean JSON from TopSqlServlet.doPost");
		}
		finally
		{
			server.stop();
		}
	}

	@SuppressWarnings("unchecked")
	private static void testSqlServerQueryStoreAndCoverage() throws Exception
	{
		DbxConnection qsDay1 = openMemH2("tsq_qs_day1");
		DbxConnection qsDay2 = openMemH2("tsq_qs_day2");
		DbxConnection qsLive = openMemH2("tsq_qs_live_empty");

		String[] qsDdls = {
			"CREATE SCHEMA \"qs:SalesDB\"",
			"CREATE TABLE \"qs:SalesDB\".\"query_store_query_text\" (\"query_text_id\" BIGINT, \"query_sql_text\" CLOB)",
			"CREATE TABLE \"qs:SalesDB\".\"query_store_query\" ("
				+ "\"query_id\" BIGINT, \"query_text_id\" BIGINT, \"schema_name\" VARCHAR(64), \"object_name\" VARCHAR(128),"
				+ "\"query_hash\" VARBINARY(8), \"count_compiles\" BIGINT, \"avg_compile_duration\" DOUBLE)",
			"CREATE TABLE \"qs:SalesDB\".\"query_store_plan\" ("
				+ "\"plan_id\" BIGINT, \"query_id\" BIGINT, \"is_forced_plan\" BOOLEAN,"
				+ "\"last_compile_start_time\" TIMESTAMP, \"query_plan\" CLOB)",
			"CREATE TABLE \"qs:SalesDB\".\"query_store_runtime_stats_interval\" ("
				+ "\"runtime_stats_interval_id\" BIGINT, \"start_time\" TIMESTAMP, \"end_time\" TIMESTAMP)",
			"CREATE TABLE \"qs:SalesDB\".\"query_store_runtime_stats\" ("
				+ "\"runtime_stats_id\" BIGINT, \"plan_id\" BIGINT, \"runtime_stats_interval_id\" BIGINT, \"execution_type\" INT,"
				+ "\"count_executions\" BIGINT, \"avg_duration\" DOUBLE, \"avg_cpu_time\" DOUBLE,"
				+ "\"avg_logical_io_reads\" DOUBLE, \"avg_physical_io_reads\" DOUBLE, \"avg_logical_io_writes\" DOUBLE,"
				+ "\"avg_rowcount\" DOUBLE, \"avg_tempdb_space_used\" DOUBLE, \"avg_query_max_used_memory\" DOUBLE)",
			"CREATE TABLE \"qs:SalesDB\".\"query_store_wait_stats\" ("
				+ "\"wait_stats_id\" BIGINT, \"plan_id\" BIGINT, \"runtime_stats_interval_id\" BIGINT,"
				+ "\"wait_category_desc\" VARCHAR(60), \"total_query_wait_time_ms\" BIGINT)"
		};

		for (DbxConnection c : Arrays.asList(qsDay1, qsDay2))
		{
			try (Statement st = c.createStatement())
			{
				for (String ddl : qsDdls) st.execute(ddl);
				st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_query_text\" VALUES (501, 'SELECT s.region, SUM(s.total) FROM dbo.sales_orders s GROUP BY s.region')");
				st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_query\" VALUES (101, 501, 'dbo', 'usp_SalesSummary', X'1122334455667788', 4, 15000.0)");
				st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_plan\" VALUES (201, 101, TRUE,  '2026-11-28 20:00:00', '<ShowPlanXML><BatchSequence><Plan201/></BatchSequence></ShowPlanXML>')");
				st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_plan\" VALUES (202, 101, FALSE, '2026-11-29 10:00:00', '<ShowPlanXML><BatchSequence><Plan202/></BatchSequence></ShowPlanXML>')");
			}
		}

		// Day 1 (2026-11-28): Interval 10 (22:00-23:00), Plan 201: 20 execs * 5000 us = 100ms total (5ms avg), wait 30ms
		try (Statement st = qsDay1.createStatement())
		{
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats_interval\" VALUES (10, '2026-11-28 22:00:00', '2026-11-28 23:00:00')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats\" VALUES (1, 201, 10, 0, 20, 5000.0, 3500.0, 100.0, 5.0, 2.0, 50.0, 0.0, 256.0)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (1, 201, 10, 'Buffer IO', 30)");
		}

		// Day 2 (2026-11-29): ALSO contains Interval 10 (simulating daysToCopy > 1 -> must NOT double count!)
		// PLUS Interval 20 (10:00-11:00), regressed Plan 202: 10 execs * 80000 us = 800ms total (80ms avg!), wait 600ms, tempdb 512 pages
		try (Statement st = qsDay2.createStatement())
		{
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats_interval\" VALUES (10, '2026-11-28 22:00:00', '2026-11-28 23:00:00')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats\" VALUES (1, 201, 10, 0, 20, 5000.0, 3500.0, 100.0, 5.0, 2.0, 50.0, 0.0, 256.0)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (1, 201, 10, 'Buffer IO', 30)");

			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats_interval\" VALUES (20, '2026-11-29 10:00:00', '2026-11-29 11:00:00')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats\" VALUES (2, 202, 20, 0, 10, 80000.0, 20000.0, 2000.0, 400.0, 10.0, 50.0, 512.0, 1024.0)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (2, 202, 20, 'Lock', 600)");

			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(128), \"owner\" VARCHAR(128), \"objectName\" VARCHAR(256), \"type\" VARCHAR(10),"
					+ "\"source\" VARCHAR(128), \"sampleTime\" TIMESTAMP, \"objectText\" CLOB, \"extraInfoText\" CLOB)");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'SalesDB', 'dbo', 'sales_orders', 'U', 'DDL', '2026-11-29 11:00:00', 'CREATE TABLE dbo.sales_orders (id INT, region VARCHAR(20), total DECIMAL(12,2))', '')");
		}

		// Build DayResolution with 1 missing historical day (2026-11-27) + 2 QS days + 1 live day missing QS
		DayResolution dr = new DayResolution();
		dr.requestedDays.addAll(Arrays.asList("2026-11-27", "2026-11-28", "2026-11-29", "2026-11-30"));
		dr.missingDays.add("2026-11-27");
		dr.availableDays.addAll(Arrays.asList("2026-11-30", "2026-11-29", "2026-11-28"));
		dr.dayConns.add(new DayConnection("2026-11-28", qsDay1, false));
		dr.dayConns.add(new DayConnection("2026-11-29", qsDay2, false));
		dr.dayConns.add(new DayConnection("2026-11-30", qsLive, true));

		TopSqlRequest qsReq = new TopSqlRequest();
		qsReq.startTs = Timestamp.valueOf("2026-11-27 12:00:00");
		qsReq.endTs   = Timestamp.valueOf("2026-11-30 12:00:00");
		qsReq.source  = "querystore";
		qsReq.rankBy  = "elapsed";

		Map<String, Object> qsRes = TopSqlServlet.executeTopSql(dr, "SqlServerTune", qsReq);
		assertEquals("querystore", qsRes.get("selectedSource"), "Selected source is querystore");
		assertEquals(Boolean.TRUE, qsRes.get("liveDayMissingQueryStore"), "Detects live PCS day has no Query Store extract yet");
		assertEquals(Boolean.FALSE, qsRes.get("coverageComplete"), "Detects partial recording coverage (2026-11-27 missing)");
		assertTrue(((String) qsRes.get("coverageNote")).contains("3 of 4"), "Coverage note reports 3 of 4 requested days available");

		List<Map<String, Object>> qsTimeline = (List<Map<String, Object>>) qsRes.get("timeline");
		assertTrue(qsTimeline.stream().anyMatch(b -> Boolean.TRUE.equals(b.get("unrecorded"))), "Missing day buckets flagged unrecorded=true");
		long qsRolloverCnt = qsTimeline.stream().filter(b -> Boolean.TRUE.equals(b.get("rollover"))).count();
		assertEquals(2L, qsRolloverCnt, "Query Store timeline marks both PCS day rollovers (2026-11-29 & live 2026-11-30)");

		List<Map<String, Object>> qsStmts = (List<Map<String, Object>>) qsRes.get("statements");
		assertEquals(1, qsStmts.size(), "Query Store query 101 aggregated cleanly across days");
		Map<String, Object> q101 = qsStmts.get(0);
		assertEquals("0x1122334455667788", q101.get("statementId"), "Query Store statementId is the query_hash (literal SQL variants grouped by default)");
		assertEquals(Arrays.asList("101"), q101.get("queryIds"), "Query Store query_hash group lists its one query_id (101)");
		assertTrue(q101.get("variantCount") == null, "One query_id: no variantCount");
		assertEquals(30L, q101.get("execs"), "Interval 10 deduplicated across days (20 + 10 = 30 execs, NOT 50)");
		assertNear(900.0, ((Number) q101.get("elapsedMs")).doubleValue(), 0.5, "Query Store elapsed us->ms (100ms + 800ms)");
		assertNear(630.0, ((Number) q101.get("waitMs")).doubleValue(),    0.5, "Query Store wait_stats ms (30ms + 600ms)");
		assertEquals(2, q101.get("planCount"), "Query Store saw 2 plans (201 & 202)");
		assertEquals(Boolean.TRUE, q101.get("planRegressed"), "Query Store plan regression flagged (80ms vs 5ms)");
		List<Map<String, Object>> qsPlanChanges = (List<Map<String, Object>>) q101.get("planChanges");
		assertEquals(1, qsPlanChanges.size(), "Query Store detected mid-window plan change 201 -> 202");
		assertTrue(((Number) qsPlanChanges.get(0).get("bucketIdx")).intValue() >= 0, "Query Store plan change has valid timeline bucketIdx >= 0");
		assertPlanSeries(q101, "Query Store 101");
		assertTrue(((String) q101.get("sqlText")).contains("FROM dbo.sales_orders"), "Query Store SQL text joined");

		// Verify per-bucket sparkExecs populated for Timeline Execution Markers
		List<Number> sparkEx = (List<Number>) q101.get("sparkExecs");
		long sparkExSum = sparkEx.stream().mapToLong(Number::longValue).sum();
		assertEquals(30L, sparkExSum, "Per-bucket sparkExecs sums to exact total executions (30)");

		// Verify detail endpoint pulls XML ShowPlan from [qs:SalesDB].[query_store_plan] + DDL from MonDdlStorage
		TopSqlRequest qsDetReq = new TopSqlRequest();
		qsDetReq.action      = "detail";
		qsDetReq.source      = "querystore";
		qsDetReq.dbname      = "SalesDB";
		qsDetReq.statementId = "0x1122334455667788";
		qsDetReq.queryIds    = "101";
		qsDetReq.sqlTextHint = (String) q101.get("sqlText");
		Map<String, Object> qsDet = TopSqlServlet.executeStatementDetail(dr.dayConns, "SqlServerTune", qsDetReq);
		List<Map<String, Object>> qsPlans = (List<Map<String, Object>>) qsDet.get("plans");
		assertEquals(2, qsPlans.size(), "Detail found both Query Store XML plans");
		assertTrue(qsPlans.stream().anyMatch(p -> ((String) p.get("planKey")).contains("FORCED")), "Forced plan marked in planKey");
		assertTrue(((String) qsDet.get("ddlContext")).contains("sales_orders"), "Detail also resolved SalesDB table DDL from MonDdlStorage");

		// Verify zero-coverage custom range returns graceful empty response with availableDays note (no exception)
		DayResolution emptyDr = new DayResolution();
		emptyDr.requestedDays.addAll(Arrays.asList("2025-01-01", "2025-01-02"));
		emptyDr.missingDays.addAll(Arrays.asList("2025-01-01", "2025-01-02"));
		emptyDr.availableDays.addAll(Arrays.asList("2026-11-30", "2026-11-29", "2026-11-28"));
		TopSqlRequest emptyReq = new TopSqlRequest();
		emptyReq.startTs = Timestamp.valueOf("2025-01-01 00:00:00");
		emptyReq.endTs   = Timestamp.valueOf("2025-01-02 00:00:00");
		Map<String, Object> emptyRes = TopSqlServlet.executeTopSql(emptyDr, "SqlServerTune", emptyReq);
		assertEquals(Boolean.TRUE, emptyRes.get("noRecordingForRange"), "noRecordingForRange=true when 0 PCS DBs match");
		assertTrue(((String) emptyRes.get("coverageNote")).contains("2026-11-28 to 2026-11-30"), "Zero-coverage note lists available date range");

		qsDay1.closeNoThrow();
		qsDay2.closeNoThrow();
		qsLive.closeNoThrow();
	}

	/** Literal SQL (SQL Server): the texts (variants) of one query_hash; Plan Cache counts them, Query Store groups them (or not) */
	@SuppressWarnings("unchecked")
	private static void testSqlServerLiteralSqlVariants() throws Exception
	{
		// --- Plan Cache: 12 texts (sql_handle) of 0xLIT1 = literal SQL, 2 texts of 0xTWO2, 1 text of 0xONE3
		DbxConnection pc = openMemH2("tsq_ss_literal_pc");
		try (Statement st = pc.createStatement())
		{
			st.execute("CREATE TABLE \"CmExecQueryStats_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"dbname\" VARCHAR(128), \"object_name\" VARCHAR(128),"
					+ "\"query_hash\" VARCHAR(64), \"query_plan_hash\" VARCHAR(64), \"sql_handle\" VARCHAR(64), \"plan_handle\" VARCHAR(64),"
					+ "\"creation_time\" TIMESTAMP, \"SqlText\" CLOB, \"execution_count\" BIGINT,"
					+ "\"total_elapsed_time\" BIGINT, \"total_worker_time\" BIGINT, \"total_logical_reads\" BIGINT,"
					+ "\"total_physical_reads\" BIGINT, \"total_logical_writes\" BIGINT, \"total_spills\" BIGINT,"
					+ "\"plan_generation_num\" BIGINT, \"total_rows\" BIGINT)");
			for (int i = 1; i <= 12; i++)
				st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-11-30 10:" + (10 + i) + ":00', 0, 'ShopDB', NULL, '0xLIT1', '0xPL1', '0xSH_LIT_" + i + "', '0xPH_LIT_" + i + "',"
						+ " '2026-11-30 09:00:00', 'SELECT * FROM dbo.t1 j JOIN dbo.t2 k ON k.id = j.id WHERE j.id = " + i + "', 1, 1000, 800, 10, 0, 0, 0, 1, 1)");
			for (int i = 1; i <= 2; i++)
				st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-11-30 10:30:00', 0, 'ShopDB', NULL, '0xTWO2', '0xPL2', '0xSH_TWO_" + i + "', '0xPH_TWO_" + i + "',"
						+ " '2026-11-30 09:00:00', 'SELECT name FROM dbo.t3 WHERE code = " + (1000 + i) + "', 5, 5000, 4000, 50, 0, 0, 0, 1, 5)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-11-30 10:40:00', 0, 'ShopDB', NULL, '0xONE3', '0xPL3', '0xSH_ONE', '0xPH_ONE',"
					+ " '2026-11-30 09:00:00', 'SELECT COUNT(*) FROM dbo.t4 WHERE x = @p1', 50, 50000, 40000, 500, 0, 0, 0, 1, 50)");
		}
		TopSqlRequest pcReq = new TopSqlRequest();
		pcReq.startTs = Timestamp.valueOf("2026-11-30 10:00:00");
		pcReq.endTs   = Timestamp.valueOf("2026-11-30 11:00:00");
		pcReq.includeActive = false;
		Map<String, Object> pcRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("2026-11-30", pc, false)), "SqlServerTune", pcReq);
		assertEquals(10, ((Number) pcRes.get("literalSqlMin")).intValue(), "Literal SQL threshold = the DSR's minPlanCount (10)");
		Map<String, Map<String, Object>> pcBy = new java.util.HashMap<>();
		for (Map<String, Object> m : (List<Map<String, Object>>) pcRes.get("statements"))
			pcBy.put((String) m.get("statementId"), m);
		assertEquals(3, pcBy.size(), "Plan Cache: one row per query_hash (12 + 2 + 1 texts -> 3 rows)");
		assertEquals(12L, ((Number) pcBy.get("0xLIT1").get("variantCount")).longValue(), "Plan Cache 0xLIT1: 12 variants (distinct sql_handle)");
		assertEquals(12L, ((Number) pcBy.get("0xLIT1").get("execs")).longValue(), "Plan Cache 0xLIT1: the executions of all 12 variants");
		assertEquals(Boolean.TRUE, pcBy.get("0xLIT1").get("literalSql"), "Plan Cache 0xLIT1: literal SQL (12 >= 10)");
		assertEquals(2L, ((Number) pcBy.get("0xTWO2").get("variantCount")).longValue(), "Plan Cache 0xTWO2: 2 variants");
		assertEquals(Boolean.FALSE, pcBy.get("0xTWO2").get("literalSql"), "Plan Cache 0xTWO2: below the threshold, not literal SQL");
		assertTrue(pcBy.get("0xONE3").get("variantCount") == null, "Plan Cache 0xONE3: one text, no variantCount");
		pc.closeNoThrow();

		// --- Query Store: query_ids 111, 112, 113 share query_hash 0xaa.. (literal variants), 120 has its own
		DbxConnection qs = openMemH2("tsq_ss_literal_qs");
		try (Statement st = qs.createStatement())
		{
			st.execute("CREATE SCHEMA \"qs:ShopDB\"");
			st.execute("CREATE TABLE \"qs:ShopDB\".\"query_store_query_text\" (\"query_text_id\" BIGINT, \"query_sql_text\" CLOB)");
			st.execute("CREATE TABLE \"qs:ShopDB\".\"query_store_query\" (\"query_id\" BIGINT, \"query_text_id\" BIGINT, \"schema_name\" VARCHAR(64), \"object_name\" VARCHAR(128),"
					+ " \"query_hash\" VARBINARY(8), \"count_compiles\" BIGINT, \"avg_compile_duration\" DOUBLE)");
			st.execute("CREATE TABLE \"qs:ShopDB\".\"query_store_plan\" (\"plan_id\" BIGINT, \"query_id\" BIGINT, \"is_forced_plan\" BOOLEAN, \"last_compile_start_time\" TIMESTAMP, \"query_plan\" CLOB)");
			st.execute("CREATE TABLE \"qs:ShopDB\".\"query_store_runtime_stats_interval\" (\"runtime_stats_interval_id\" BIGINT, \"start_time\" TIMESTAMP, \"end_time\" TIMESTAMP)");
			st.execute("CREATE TABLE \"qs:ShopDB\".\"query_store_runtime_stats\" (\"runtime_stats_id\" BIGINT, \"plan_id\" BIGINT, \"runtime_stats_interval_id\" BIGINT, \"execution_type\" INT,"
					+ " \"count_executions\" BIGINT, \"avg_duration\" DOUBLE, \"avg_cpu_time\" DOUBLE, \"avg_logical_io_reads\" DOUBLE, \"avg_physical_io_reads\" DOUBLE,"
					+ " \"avg_logical_io_writes\" DOUBLE, \"avg_rowcount\" DOUBLE, \"avg_tempdb_space_used\" DOUBLE, \"avg_query_max_used_memory\" DOUBLE)");
			st.execute("INSERT INTO \"qs:ShopDB\".\"query_store_runtime_stats_interval\" VALUES (1, '2026-11-30 10:00:00', '2026-11-30 11:00:00')");
			int n = 0;
			for (int qid : new int[] { 111, 112, 113, 120 })
			{
				n++;
				String hash = qid == 120 ? "X'BBBBBBBBBBBBBBBB'" : "X'AAAAAAAAAAAAAAAA'";
				st.execute("INSERT INTO \"qs:ShopDB\".\"query_store_query_text\" VALUES (" + (500 + qid) + ", 'SELECT * FROM dbo.t1 j JOIN dbo.t2 k ON k.id = j.id WHERE j.id = " + qid + "')");
				st.execute("INSERT INTO \"qs:ShopDB\".\"query_store_query\" VALUES (" + qid + ", " + (500 + qid) + ", 'dbo', NULL, " + hash + ", 1, 1000.0)");
				st.execute("INSERT INTO \"qs:ShopDB\".\"query_store_plan\" VALUES (" + (200 + qid) + ", " + qid + ", FALSE, '2026-11-30 10:00:00', '<ShowPlanXML><Plan" + (200 + qid) + "/></ShowPlanXML>')");
				st.execute("INSERT INTO \"qs:ShopDB\".\"query_store_runtime_stats\" VALUES (" + n + ", " + (200 + qid) + ", 1, 0, 10, 2000.0, 1000.0, 10.0, 0.0, 0.0, 1.0, 0.0, 0.0)");
			}
		}
		List<DayConnection> qsDays = Collections.singletonList(new DayConnection("2026-11-30", qs, false));
		TopSqlRequest qsReq = new TopSqlRequest();
		qsReq.startTs = Timestamp.valueOf("2026-11-30 10:00:00");
		qsReq.endTs   = Timestamp.valueOf("2026-11-30 11:00:00");
		qsReq.source  = "querystore";
		Map<String, Object> grouped = TopSqlServlet.executeTopSql(qsDays, "SqlServerTune", qsReq);
		List<Map<String, Object>> gStmts = (List<Map<String, Object>>) grouped.get("statements");
		assertEquals("query_hash", grouped.get("idLabel"), "Query Store grouped: the id is the query_hash");
		assertEquals(Boolean.TRUE, grouped.get("groupVariants"), "Query Store: groupVariants on by default");
		assertEquals(2, gStmts.size(), "Query Store grouped: 4 query_ids -> 2 query_hash rows");
		Map<String, Object> lit = gStmts.stream().filter(m -> "0xaaaaaaaaaaaaaaaa".equals(m.get("statementId"))).findFirst().orElse(null);
		assertTrue(lit != null, "Query Store grouped: the query_hash 0xaa.. row");
		assertEquals(3L, ((Number) lit.get("variantCount")).longValue(), "Query Store grouped: 3 variants (query_ids)");
		assertEquals(Arrays.asList("111", "112", "113"), lit.get("queryIds"), "Query Store grouped: its query_ids");
		assertEquals(30L, ((Number) lit.get("execs")).longValue(), "Query Store grouped: the executions of all 3 query_ids");
		assertEquals(3, lit.get("planCount"), "Query Store grouped: one plan per query_id (3)");

		TopSqlRequest searchReq = new TopSqlRequest();
		searchReq.startTs = qsReq.startTs; searchReq.endTs = qsReq.endTs; searchReq.source = "querystore"; searchReq.search = "112";
		List<Map<String, Object>> found = (List<Map<String, Object>>) TopSqlServlet.executeTopSql(qsDays, "SqlServerTune", searchReq).get("statements");
		assertTrue(found.stream().anyMatch(m -> "0xaaaaaaaaaaaaaaaa".equals(m.get("statementId"))), "Search by a query_id (112) finds its query_hash group");

		TopSqlRequest detReq = new TopSqlRequest();
		detReq.action = "detail"; detReq.source = "querystore"; detReq.dbname = "ShopDB";
		detReq.statementId = "0xaaaaaaaaaaaaaaaa";
		detReq.queryIds    = "111,112,113";
		List<Map<String, Object>> detPlans = (List<Map<String, Object>>) TopSqlServlet.executeStatementDetail(qsDays, "SqlServerTune", detReq).get("plans");
		assertEquals(3, detPlans.size(), "Query Store detail of a query_hash group: the plans of its 3 query_ids");

		TopSqlRequest ungReq = new TopSqlRequest();
		ungReq.startTs = qsReq.startTs; ungReq.endTs = qsReq.endTs; ungReq.source = "querystore"; ungReq.groupVariants = false;
		Map<String, Object> ungrouped = TopSqlServlet.executeTopSql(qsDays, "SqlServerTune", ungReq);
		List<Map<String, Object>> uStmts = (List<Map<String, Object>>) ungrouped.get("statements");
		assertEquals("query_id", ungrouped.get("idLabel"), "Query Store ungrouped: the id is the query_id");
		assertEquals(4, uStmts.size(), "Query Store ungrouped: one row per query_id (4)");
		assertTrue(uStmts.stream().allMatch(m -> m.get("variantCount") == null), "Query Store ungrouped: no variantCount");
		assertTrue(uStmts.stream().anyMatch(m -> "112".equals(m.get("statementId"))), "Query Store ungrouped: query_id 112 is its own row");
		qs.closeNoThrow();
	}

	@SuppressWarnings("unchecked")
	private static void testLlmDetailTableInfoAndServerContext() throws Exception
	{
		// 1. SQL Server: dbmsVersion from CmSummary_abs + cross-DB XML Showplan <Object> & stored procedure TableList extraction
		DbxConnection ss = openMemH2("tsq_llm_ss");
		try (Statement st = ss.createStatement())
		{
			st.execute("CREATE TABLE \"CmSummary_abs\" (\"SessionSampleTime\" TIMESTAMP, \"srvVersion\" VARCHAR(256), \"StartDate\" TIMESTAMP, \"DaysRunning\" INT)");
			st.execute("INSERT INTO \"CmSummary_abs\" VALUES ('2026-11-30 11:00:00', 'Microsoft SQL Server 2019 (RTM-CU28) - 15.0.4385.2', '2026-11-01 00:00:00', 29)");

			st.execute("CREATE TABLE \"CmExecQueryStats_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"dbname\" VARCHAR(128), \"object_name\" VARCHAR(128),"
					+ "\"query_hash\" VARCHAR(64), \"query_plan_hash\" VARCHAR(64), \"plan_handle\" VARCHAR(64),"
					+ "\"creation_time\" TIMESTAMP, \"SqlText\" CLOB, \"execution_count\" BIGINT,"
					+ "\"total_elapsed_time\" BIGINT, \"total_worker_time\" BIGINT, \"total_logical_reads\" BIGINT,"
					+ "\"total_physical_reads\" BIGINT, \"total_logical_writes\" BIGINT, \"total_spills\" BIGINT,"
					+ "\"plan_generation_num\" BIGINT, \"total_rows\" BIGINT)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ("
					+ "'2026-11-30 11:05:00', 0, 'master', 'dbo.usp_rpt_ControversialPosts', '0xPROC1', '0xPLAN1', '0xHND_PROC1',"
					+ "'2026-11-30 09:00:00', 'EXEC dbo.usp_rpt_ControversialPosts', 5, 290000000, 15000000, 500000, 10000, 0, 0, 1, 2500)");

			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(128), \"owner\" VARCHAR(128), \"objectName\" VARCHAR(256), \"type\" VARCHAR(32),"
					+ "\"crdate\" TIMESTAMP, \"sampleTime\" TIMESTAMP, \"source\" VARCHAR(128), \"dependParent\" VARCHAR(128),"
					+ "\"dependLevel\" INT, \"dependList\" CLOB, \"objectText\" CLOB, \"extraInfoText\" CLOB)");
			// Captured Showplan XML referencing [StackOverflow2013].[dbo].[Posts]
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'statement_cache', 'master', '0xHND_PROC1', 'SS', '2026-11-30 09:00:00', '2026-11-30 11:05:00', 'CmExecQueryStats', NULL, 0, '', '',"
					+ "'<ShowPlanXML><BatchSequence><Batch><Statements><StmtSimple>"
					+ "<QueryPlan><RelOp><IndexScan><Object Database=\"[StackOverflow2013]\" Schema=\"[dbo]\" Table=\"[Posts]\" Index=\"[PK_Posts_Id]\"/></IndexScan></RelOp></QueryPlan>"
					+ "</StmtSimple></Statements></Batch></BatchSequence></ShowPlanXML>')");
			// Stored procedure definition in StackOverflow2013 referencing Votes via TableList + body
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'StackOverflow2013', 'dbo', 'usp_rpt_ControversialPosts', 'P', '2026-01-01 00:00:00', '2026-11-30 11:05:00', 'DDL', NULL, 0, 'U:dbo.Comments',"
					+ "'CREATE PROCEDURE dbo.usp_rpt_ControversialPosts AS SELECT p.Id FROM dbo.Posts p JOIN dbo.Votes v ON v.PostId = p.Id',"
					+ "'TableList: Votes')");

			// Posts stored with real SQL Server sp_help + dm_db_index_physical_stats ASCII tables
			String postsSpHelp = ""
					+ "+-----------+-------+--------+------+----+-----+--------+-----------------------------+\n"
					+ "|Column_name|Type   |Computed|Length|Prec|Scale|Nullable|Collation                    |\n"
					+ "+-----------+-------+--------+------+----+-----+--------+-----------------------------+\n"
					+ "|Id         |int    |no      |     4|10  |0    |no      |(NULL)                       |\n"
					+ "|Title      |varchar|no      |   250|    |     |yes     |SQL_Latin1_General_CP1_CI_AS |\n"
					+ "+-----------+-------+--------+------+----+-----+--------+-----------------------------+\n"
					+ "Rows 2\n\n"
					+ "+-----------+------------------------------------------------+----------+\n"
					+ "|index_name |index_description                               |index_keys|\n"
					+ "+-----------+------------------------------------------------+----------+\n"
					+ "|PK_Posts_Id|clustered, unique, primary key located on PRIMARY|Id        |\n"
					+ "+-----------+------------------------------------------------+----------+\n"
					+ "Rows 1\n";
			String postsIdxExtra = ""
					+ "+-----------------+-----------+-----------+-----------+--------+---------+-----------------------+--------------+---------+-----------+---------------+---------------+-----------------+-----------------------+-------------------+---------------------------+\n"
					+ "|dbname           |schema_name|object_name|index_name |index_id|IndexType|StatsUpdated           |PartitionCount|row_count|RowsPerPage|TotalUsedSizeMB|InRowUsedSizeMB|used_page_count  |in_row_used_page_count |lob_used_page_count|row_overflow_used_page_count|\n"
					+ "+-----------------+-----------+-----------+-----------+--------+---------+-----------------------+--------------+---------+-----------+---------------+---------------+-----------------+-----------------------+-------------------+---------------------------+\n"
					+ "|StackOverflow2013|dbo        |Posts      |PK_Posts_Id|       1|CLUSTERED|2026-11-29 04:00:00.0  |             1|  3729195|       12.5|         2330.0|         2330.0|           298240|                 298240|                  0|                          0|\n"
					+ "+-----------------+-----------+-----------+-----------+--------+---------+-----------------------+--------------+---------+-----------+---------------+---------------+-----------------+-----------------------+-------------------+---------------------------+\n"
					+ "Rows 1\n";

			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'StackOverflow2013', 'dbo', 'Posts', 'U', '2026-01-01 00:00:00', '2026-11-30 11:05:00', 'DDL', NULL, 0, '',"
					+ "'" + postsSpHelp.replace("'", "''") + "', '" + postsIdxExtra.replace("'", "''") + "')");
			// Votes & Comments stored with plain DDL (verifies mixed *Abstract + plain-DDL fallback)
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'StackOverflow2013', 'dbo', 'Votes', 'U', '2026-01-01 00:00:00', '2026-11-30 11:05:00', 'DDL', NULL, 0, '',"
					+ "'CREATE TABLE dbo.Votes (Id INT NOT NULL PRIMARY KEY, PostId INT NOT NULL, VoteTypeId TINYINT)', '')");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'StackOverflow2013', 'dbo', 'Comments', 'U', '2026-01-01 00:00:00', '2026-11-30 11:05:00', 'DDL', NULL, 0, '',"
					+ "'CREATE TABLE dbo.Comments (Id INT NOT NULL PRIMARY KEY, PostId INT NOT NULL)', '')");
		}

		List<DayConnection> ssDays = Collections.singletonList(new DayConnection("2026-11-30", ss, true));
		TopSqlRequest topReq = new TopSqlRequest();
		topReq.startTs = Timestamp.valueOf("2026-11-30 10:00:00");
		topReq.endTs   = Timestamp.valueOf("2026-11-30 12:00:00");
		Map<String, Object> topRes = TopSqlServlet.executeTopSql(ssDays, "SqlServerTune", topReq);
		assertTrue(((String) topRes.get("dbmsVersion")).contains("SQL Server 2019"), "executeTopSql resolves dbmsVersion from CmSummary_abs");

		TopSqlRequest detReq = new TopSqlRequest();
		detReq.action      = "detail";
		detReq.dbname      = "master";
		detReq.objectName  = "dbo.usp_rpt_ControversialPosts";
		detReq.statementId = "0xPROC1";
		detReq.planHandle  = "0xHND_PROC1";
		detReq.sqlTextHint = "EXEC dbo.usp_rpt_ControversialPosts";

		Map<String, Object> detRes = TopSqlServlet.executeStatementDetail(ssDays, "SqlServerTune", detReq);
		assertTrue(((String) detRes.get("dbmsVersion")).contains("SQL Server 2019"), "executeStatementDetail resolves dbmsVersion");
		List<String> parsed = (List<String>) detRes.get("parsedTables");
		assertTrue(parsed.stream().anyMatch(t -> t.contains("Posts")), "Extracted Posts from XML Showplan <Object>");
		assertTrue(parsed.stream().anyMatch(t -> t.contains("Votes")), "Extracted Votes from stored procedure MonDdlStorage");
		assertTrue(parsed.stream().anyMatch(t -> t.contains("Comments")), "Extracted Comments from procedure dependList");

		List<Map<String, Object>> foundTabs = (List<Map<String, Object>>) detRes.get("tables");
		assertEquals(3, foundTabs.size(), "Resolved all 3 cross-DB StackOverflow2013 tables despite dbname=master");
		String ddlCtx = (String) detRes.get("ddlContext");
		String tiHtml = (String) detRes.get("tableInfoHtml");
		assertTrue(ddlCtx.contains("StackOverflow2013.dbo.Posts") && ddlCtx.contains("PK_Posts_Id") && ddlCtx.contains("rows=3729195")
				&& ddlCtx.contains("CREATE TABLE dbo.Votes") && ddlCtx.contains("CREATE TABLE dbo.Comments"),
				"ddlContext combines SqlServerAbstract sp_help DDL/stats for Posts with fallback DDL for Votes & Comments");
		assertTrue(tiHtml.contains("qs-tableinfo") && tiHtml.contains("PK_Posts_Id") && tiHtml.contains("Votes"),
				"SqlServerAbstract.getTableInfoHtml rendered qs-tableinfo HTML plus fallback pre");
		ss.closeNoThrow();

		// 2. PostgreSQL relkind 'r' and Oracle 'TABLE' in MonDdlStorage resolve cleanly (not filtered out by legacy type='U')
		DbxConnection pg = openMemH2("tsq_llm_pg");
		try (Statement st = pg.createStatement())
		{
			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(128), \"owner\" VARCHAR(128), \"objectName\" VARCHAR(256), \"type\" VARCHAR(32),"
					+ "\"crdate\" TIMESTAMP, \"sampleTime\" TIMESTAMP, \"source\" VARCHAR(128), \"dependList\" CLOB,"
					+ "\"objectText\" CLOB, \"extraInfoText\" CLOB)");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ("
					+ "'payments', 'public', 'ledger', 'r', '2026-01-01 00:00:00', '2026-11-30 11:10:00', 'DDL', '',"
					+ "'CREATE TABLE public.ledger (id BIGSERIAL PRIMARY KEY, acct VARCHAR(32), amount NUMERIC(14,2))', '')");
		}
		TopSqlRequest pgDetReq = new TopSqlRequest();
		pgDetReq.action      = "detail";
		pgDetReq.dbname      = "payments";
		pgDetReq.statementId = "123456789";
		pgDetReq.sqlTextHint = "SELECT * FROM public.ledger WHERE acct = $1";
		Map<String, Object> pgDet = TopSqlServlet.executeStatementDetail(
				Collections.singletonList(new DayConnection("2026-11-30", pg, true)), "PostgresTune", pgDetReq);
		assertEquals(1, ((List<?>) pgDet.get("tables")).size(), "Postgres relkind='r' resolved in MonDdlStorage");
		assertTrue(((String) pgDet.get("ddlContext")).contains("CREATE TABLE public.ledger"), "Postgres ddlContext populated");
		pg.closeNoThrow();

		// 3. LlmServerContextBuilder: appends active MonSessionDbmsConfigIssues (stripping HTML, excluding filesystem paths)
		ObjectMapper om = new ObjectMapper();
		JsonNode cfgJson = om.readTree("{"
				+ "\"params\": {\"columns\": [\"ConfigName\", \"CfgValue\", \"RunValue\", \"NonDefault\"], \"rows\": [[\"cost threshold for parallelism\", 5, 5, true], [\"max degree of parallelism\", 8, 8, true]]},"
				+ "\"texts\": [],"
				+ "\"issues\": {"
				+ "  \"columns\": [\"ConfigName\", \"Severity\", \"Description\"],"
				+ "  \"rows\": ["
				+ "    [\"cost threshold for parallelism\", \"WARNING\", \"Value <b>5</b> is too low for OLTP &amp; causes excessive parallelism.<br>Consider 50.\"],"
				+ "    [\"backup directory\", \"WARNING\", \"Default backup path is C:\\\\Program Files\\\\Microsoft SQL Server\\\\Backup\"]"
				+ "  ]"
				+ "}"
				+ "}");
		String srvCtx = LlmServerContextBuilder.buildSqlServer(cfgJson, "StackOverflow2013");
		assertTrue(srvCtx.contains("Detected DBMS configuration warnings"), "Server context includes config warnings section");
		assertTrue(srvCtx.contains("- [WARNING] cost threshold for parallelism: Value 5 is too low for OLTP & causes excessive parallelism.; Consider 50."),
				"HTML stripped & entities decoded in config warning");
		assertTrue(!srvCtx.contains("Program Files"), "Filesystem path warning excluded from LLM server context");
	}

	/** Plan Samples: each plan of a 2+ plan statement has a per-bucket series whose execs/elapsed add up to the plan's totals */
	@SuppressWarnings("unchecked")
	private static void assertPlanSeries(Map<String, Object> stmt, String what)
	{
		List<Map<String, Object>> plans = (List<Map<String, Object>>) stmt.get("plans");
		assertTrue(plans != null && plans.size() > 1, what + ": 2+ plans");
		for (Map<String, Object> p : plans)
		{
			List<Object[]> series = (List<Object[]>) p.get("series");
			assertTrue(series != null && !series.isEmpty(), what + " plan " + p.get("planId") + ": has a Plan Samples series");
			if (series == null)
				continue;
			long execs = 0; double elap = 0;
			for (Object[] s : series)
			{
				assertEquals(5, s.length, what + ": series entry is [bucketIdx, execs, elapsedMs, cpuMs, lio]");
				execs += ((Number) s[1]).longValue();
				elap  += ((Number) s[2]).doubleValue();
			}
			assertEquals(((Number) p.get("execs")).longValue(), execs, what + " plan " + p.get("planId") + ": series execs = plan execs");
			assertNear(((Number) p.get("elapsedMs")).doubleValue(), elap, 0.5, what + " plan " + p.get("planId") + ": series elapsed = plan elapsed");
		}
	}

	/**
	 * Compare period (regressed / new / gone), plan changes, DbxTune's own SQL left out, and 429 when busy.
	 * Two in-memory "day files": the compare period (yesterday 10:00-11:00) and this period (today 10:00-11:00).
	 */
	@SuppressWarnings("unchecked")
	private static void testCompareRegressedPlanChangesOwnSql() throws Exception
	{
		DbxConnection yday  = openMemH2("tsq_cmp_yday");
		DbxConnection today = openMemH2("tsq_cmp_today");
		String ddl = "CREATE TABLE \"CmExecQueryStats_diff\" (\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"dbname\" VARCHAR(30),"
				+ " \"object_name\" VARCHAR(30), \"query_hash\" VARCHAR(30), \"query_plan_hash\" VARCHAR(30), \"plan_handle\" VARCHAR(30),"
				+ " \"plan_generation_num\" BIGINT, \"creation_time\" TIMESTAMP, \"SqlText$dcc$\" VARCHAR(30),"
				+ " \"execution_count\" BIGINT, \"total_elapsed_time\" BIGINT, \"total_worker_time\" BIGINT, \"total_logical_reads\" BIGINT)";
		for (DbxConnection c : Arrays.asList(yday, today))
		{
			try (Statement st = c.createStatement())
			{
				st.execute(ddl);
				st.execute("CREATE TABLE \"CmExecQueryStats$dcc$SqlText\" (\"hashId\" VARCHAR(30), \"colVal\" CLOB)");
				st.execute("INSERT INTO \"CmExecQueryStats$dcc$SqlText\" VALUES ('h_reg', 'SELECT * FROM dbo.orders WHERE id = ?'), ('h_new', 'SELECT * FROM dbo.new_feature'),"
						+ " ('h_gone', 'SELECT id, col1, col2, col3, col4, col5, col6, col7, col8, col9, col10, col11, col12, col13, col14, col15, col16 FROM dbo.retired_report WHERE archived_flag = 1 AND tail_marker = 999'),"
						+ " ('h_plan', 'SELECT * FROM dbo.customers WHERE region = ?'),"
						+ " ('h_coex', 'SELECT * FROM dbo.coexisting_plans WHERE tenant_id = ?'),"
						+ " ('h_own', 'SELECT /* SqlServerTune:CmDatabases */ name FROM sys.databases')");
			}
		}
		// columns: time, rowstate, db, obj, query_hash, plan_hash, handle, pgn, creation, text, execs, elapsed(us), cpu(us), lio
		String ins = "INSERT INTO \"CmExecQueryStats_diff\" VALUES ";
		try (Statement st = yday.createStatement())
		{
			st.execute(ins + "('2026-11-29 10:10:00', 0, 'db1', NULL, '0xREG', '0xPR', 'hR', 1, '2026-11-01 00:00:00', 'h_reg',  100,  100000,  90000, 1000)");  // 1 ms avg
			st.execute(ins + "('2026-11-29 10:10:00', 0, 'db1', NULL, '0xGONE','0xPG', 'hG', 1, '2026-11-01 00:00:00', 'h_gone',  20, 4000000, 100000, 9000)");
			st.execute(ins + "('2026-11-29 10:10:00', 0, 'db1', NULL, '0xPLAN','0xPA', 'hA', 1, '2026-11-01 00:00:00', 'h_plan',  50,   50000,  40000,  500)");
		}
		try (Statement st = today.createStatement())
		{
			st.execute(ins + "('2026-11-30 10:10:00', 0, 'db1', NULL, '0xREG', '0xPR', 'hR', 1, '2026-11-01 00:00:00', 'h_reg',  100, 1000000, 900000, 9000)");  // 10 ms avg: regressed
			st.execute(ins + "('2026-11-30 10:10:00', 0, 'db1', NULL, '0xNEW', '0xPN', 'hN', 1, '2026-11-01 00:00:00', 'h_new',   30,  300000, 200000, 3000)");
			st.execute(ins + "('2026-11-30 10:10:00', 0, 'db1', NULL, '0xPLAN','0xPA', 'hA', 1, '2026-11-01 00:00:00', 'h_plan',  50,   50000,  40000,  500)");  // plan A: 1 ms
			st.execute(ins + "('2026-11-30 10:40:00', 1, 'db1', NULL, '0xPLAN','0xPB', 'hB', 2, '2026-11-30 10:35:00', 'h_plan',  50,  500000, 400000, 5000)");  // plan B: 10 ms (CmRowState=1, newly compiled)
			// Coexisting old cached plans (both compiled weeks ago, C1 runs before AND after C2): must NOT be flagged as a mid-window plan change
			st.execute(ins + "('2026-11-30 10:10:00', 0, 'db1', NULL, '0xCOEX','0xC1', 'hC1', 1, '2026-11-01 00:00:00', 'h_coex', 10,   20000,  15000,  200)");
			st.execute(ins + "('2026-11-30 10:25:00', 0, 'db1', NULL, '0xCOEX','0xC2', 'hC2', 1, '2026-11-01 00:00:00', 'h_coex', 10,   25000,  18000,  250)");
			st.execute(ins + "('2026-11-30 10:50:00', 0, 'db1', NULL, '0xCOEX','0xC1', 'hC1', 1, '2026-11-01 00:00:00', 'h_coex', 10,   20000,  15000,  200)");
			st.execute(ins + "('2026-11-30 10:10:00', 0, 'db1', NULL, '0xOWN', '0xPO', 'hO', 1, '2026-11-01 00:00:00', 'h_own',   10, 9000000, 900000, 100)");  // DbxTune's own SQL
		}

		TopSqlRequest req = new TopSqlRequest();
		req.startTs    = Timestamp.valueOf("2026-11-30 10:00:00");
		req.endTs      = Timestamp.valueOf("2026-11-30 11:00:00");
		req.cmpStartTs = Timestamp.valueOf("2026-11-29 10:00:00");
		req.cmpEndTs   = Timestamp.valueOf("2026-11-29 11:00:00");
		req.compare    = "1d";
		req.includeActive = false;
		List<DayConnection> now  = Collections.singletonList(new DayConnection("2026-11-30", today, true));
		List<DayConnection> then = Collections.singletonList(new DayConnection("2026-11-29", yday,  false));

		// Own SQL is shown by default, and left out (in SQL) with excludeOwnSql=true
		req.rankBy = "elapsed";
		assertEquals(false, req.excludeOwnSql, "DbxTune's own SQL is shown by default");
		List<Map<String, Object>> withOwn = (List<Map<String, Object>>) TopSqlServlet.executeTopSql(now, then, "SqlServerTune", req).get("statements");
		assertEquals("0xOWN", withOwn.get(0).get("statementId"), "by default: DbxTune's own SQL is there (and largest)");
		req.excludeOwnSql = true;
		Map<String, Object> res = TopSqlServlet.executeTopSql(now, then, "SqlServerTune", req);
		List<Map<String, Object>> stmts = (List<Map<String, Object>>) res.get("statements");
		assertTrue(stmts.stream().noneMatch(x -> "0xOWN".equals(x.get("statementId"))), "excludeOwnSql=true: DbxTune's own SQL is left out");

		// The compare figures per statement
		Map<String, Object> reg = stmts.stream().filter(x -> "0xREG".equals(x.get("statementId"))).findFirst().orElseThrow();
		assertEquals(Boolean.TRUE, reg.get("cmpFound"), "0xREG is in the compare period");
		assertNear(10.0,  ((Number) reg.get("deltaAvgX")).doubleValue(),   0.01, "0xREG is 10x slower per execution");
		assertNear(900.0, ((Number) reg.get("extraTimeMs")).doubleValue(), 0.1,  "0xREG extra time = (10 - 1) ms * 100 execs");
		assertTrue(((List<String>) res.get("supportedAngles")).containsAll(Arrays.asList("regressed", "new", "planchange")), "regressed/new/planchange offered with a compare period");
		assertEquals(8192, res.get("pageSizeBytes"), "SQL Server: 8 KB pages (the page shows MB)");
		assertTrue(((List<String>) res.get("pageAngles")).containsAll(Arrays.asList("lio", "pio", "write", "sort")), "SQL Server: lio/pio/write/sort are pages");
		int[] mysqlPs = new int[1];
		TopSqlServlet.VendorSpec mySpec = new TopSqlServlet.VendorSpec();
		mySpec.vendorKey = "mysql";
		TopSqlServlet.resolvePageSize(mySpec, now, mysqlPs);
		assertEquals(0, mysqlPs[0], "MySQL: rows examined are rows, no page size");
		TopSqlServlet.VendorSpec aseSpec = new TopSqlServlet.VendorSpec();
		aseSpec.vendorKey      = "ase";
		aseSpec.selectedSource = "cache";
		TopSqlServlet.resolvePageSize(aseSpec, now, new int[1]);
		assertEquals(Arrays.asList("lio", "pio"), aseSpec.pageAngles, "ASE: logical and physical IO get a size");
		assertEquals(Arrays.asList("pio"), aseSpec.pageAnglesMin, "ASE: physical IO counts I/Os (a large I/O reads up to 8 pages): its size is the least, shown as '>='");

		// regressed: 0xREG (9 ms * 100 = 900 ms extra), then 0xPLAN (avg 5.5 ms now vs 1 ms then: 4.5 ms * 100 = 450 ms extra)
		req.rankBy = "regressed";
		List<Map<String, Object>> regs = (List<Map<String, Object>>) TopSqlServlet.executeTopSql(now, then, "SqlServerTune", req).get("statements");
		assertEquals(2, regs.size(), "regressed: 2 statements");
		assertEquals("0xREG",  regs.get(0).get("statementId"), "regressed: 0xREG first (900 ms extra)");
		assertEquals("0xPLAN", regs.get(1).get("statementId"), "regressed: 0xPLAN second (450 ms extra)");

		// new: 0xNEW and 0xCOEX (both absent from yesterday)
		req.rankBy = "new";
		List<Map<String, Object>> news = (List<Map<String, Object>>) TopSqlServlet.executeTopSql(now, then, "SqlServerTune", req).get("statements");
		assertEquals(2, news.size(), "new: 2 statements (0xNEW and 0xCOEX)");
		assertEquals("0xNEW", news.get(0).get("statementId"), "new: 0xNEW first by elapsed");

		// Coexisting old cached plans: multiple plans badge, but NO false mid-window plan change
		Map<String, Object> coex = stmts.stream().filter(x -> "0xCOEX".equals(x.get("statementId"))).findFirst().orElseThrow();
		assertEquals(Boolean.TRUE, coex.get("hasMultiplePlans"), "0xCOEX has multiple cached plans");
		assertEquals(2, coex.get("planCount"), "0xCOEX has 2 plans");
		assertTrue(((List<?>) coex.get("planChanges")).isEmpty(), "0xCOEX coexisting old plans are NOT flagged as a mid-window plan change");

		// gone: 0xGONE, with both preview AND full untruncated sqlText
		List<Map<String, Object>> gone = (List<Map<String, Object>>) res.get("gone");
		assertEquals(1, gone.size(), "gone: 1 statement");
		assertEquals("0xGONE", gone.get(0).get("statementId"), "gone: 0xGONE");
		assertTrue(((String) gone.get(0).get("sqlTextPreview")).contains("retired_report"), "gone: preview contains retired_report");
		assertTrue(((String) gone.get(0).get("sqlText")).contains("tail_marker = 999"), "gone: full sqlText preserved beyond 160-char preview");

		// Plan change: 0xPLAN went from plan A (1 ms) to plan B (10 ms) at 10:40, and compileCount + sparkSeries.compile stay in sync (1, not double-counted 2)
		req.rankBy = "planchange";
		List<Map<String, Object>> pcs = (List<Map<String, Object>>) TopSqlServlet.executeTopSql(now, then, "SqlServerTune", req).get("statements");
		assertEquals(1, pcs.size(), "planchange: 1 statement (0xPLAN only, not 0xCOEX)");
		Map<String, Object> planStmt = pcs.get(0);
		assertEquals(1L, planStmt.get("compileCount"), "0xPLAN compileCount is 1 (not double-counted as 2 when CmRowState=1)");
		Map<String, List<Number>> planSparkSeries = (Map<String, List<Number>>) planStmt.get("sparkSeries");
		double compSparkSum = planSparkSeries.get("compile").stream().mapToDouble(Number::doubleValue).sum();
		assertNear(1.0, compSparkSum, 0.001, "0xPLAN sparkSeries.compile sums to 1.0 matching compileCount");
		List<Map<String, Object>> changes = (List<Map<String, Object>>) planStmt.get("planChanges");
		assertEquals(1, changes.size(), "0xPLAN: 1 plan change");
		assertEquals("0xPA", changes.get(0).get("fromPlan"), "plan change from 0xPA");
		assertEquals("0xPB", changes.get(0).get("toPlan"),   "plan change to 0xPB");
		assertNear(1.0,  ((Number) changes.get(0).get("avgBeforeMs")).doubleValue(), 0.01, "avg before 1 ms");
		assertNear(10.0, ((Number) changes.get(0).get("avgAfterMs")).doubleValue(),  0.01, "avg after 10 ms");
		assertEquals(Boolean.TRUE, changes.get(0).get("slower"), "the change made it slower");
		assertEquals(Timestamp.valueOf("2026-11-30 10:40:00").getTime(), changes.get(0).get("epochMs"), "the change was first seen at 10:40");
		assertTrue(((Number) changes.get(0).get("bucketIdx")).intValue() >= 0, "0xPLAN plan change has valid timeline bucketIdx >= 0");

		// Without a compare period regressed/new are not offered (with a reason)
		req.cmpStartTs = null;
		req.rankBy     = "elapsed";
		Map<String, Object> noCmp = TopSqlServlet.executeTopSql(now, "SqlServerTune", req);
		assertTrue(!((List<String>) noCmp.get("supportedAngles")).contains("regressed"), "no compare period: regressed not offered");
		assertTrue(((Map<String, String>) noCmp.get("angleNotes")).get("regressed").contains("Compare period"), "no compare period: the reason");

		// 429 when another topSql request runs on the collector, while lightweight action=detail bypasses BUSY
		Server server = new Server(0);
		ServletContextHandler ctx = new ServletContextHandler();
		ctx.setContextPath("/api");
		ctx.addServlet(new ServletHolder(new TopSqlServlet()), "/mgt/top-sql");
		server.setHandler(ctx);
		server.start();
		TopSqlServlet.BUSY.acquire();
		try
		{
			int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
			HttpClient hc = HttpClient.newHttpClient();
			HttpResponse<String> busy = hc.send(
					HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?hours=4")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(429, busy.statusCode(), "Another topSql request running: HTTP 429");
			assertTrue(busy.body().contains("\"busy\""), "429 body: error 'busy'");

			HttpResponse<String> detailWhileBusy = hc.send(
					HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/api/mgt/top-sql?action=detail&statementId=0x1")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(503, detailWhileBusy.statusCode(), "action=detail bypasses BUSY semaphore (reaches 503 no-pcs instead of 429 busy)");
		}
		finally
		{
			TopSqlServlet.BUSY.release();
			server.stop();
		}

		yday.closeNoThrow();
		today.closeNoThrow();
	}

	/** action=chatty: ranked by executions, the N+1 parent found (the child runs once per row the parent returns) */
	@SuppressWarnings("unchecked")
	private static void testChattyNPlusOne() throws Exception
	{
		DbxConnection c = openMemH2("tsq_chatty");
		try (Statement st = c.createStatement())
		{
			st.execute("CREATE TABLE \"CmChattyStatements_abs\" (\"SessionSampleTime\" TIMESTAMP, \"dbname\" VARCHAR(30), \"query_hash\" VARCHAR(30),"
					+ " \"ExecCount\" BIGINT, \"RowCount\" BIGINT, \"ExecPerSec\" NUMERIC(12,1), \"ElapsedMs\" NUMERIC(16,3), \"EstRoundTripMs\" NUMERIC(16,1), \"SqlText$dcc$\" VARCHAR(30))");
			st.execute("CREATE TABLE \"CmChattyStatements$dcc$SqlText\" (\"hashId\" VARCHAR(30), \"colVal\" CLOB)");
			st.execute("INSERT INTO \"CmChattyStatements$dcc$SqlText\" VALUES ('h_parent', 'SELECT id FROM dbo.orders WHERE cust = ?'), ('h_child', 'SELECT * FROM dbo.order_lines WHERE order_id = ?')");
			// 6 samples: the parent runs 10..60 times returning 50..300 rows, the child runs once per parent row
			for (int i = 1; i <= 6; i++)
			{
				String ts = "'2026-11-30 10:0" + i + ":00'";
				int parentExecs = 10 * i, parentRows = 50 * i + (i % 2) * 7;
				st.execute("INSERT INTO \"CmChattyStatements_abs\" VALUES (" + ts + ", 'db1', '0xPARENT', " + parentExecs + ", " + parentRows + ", 1.0, 5.0, 3.0, 'h_parent')");
				st.execute("INSERT INTO \"CmChattyStatements_abs\" VALUES (" + ts + ", 'db1', '0xCHILD', "  + parentRows  + ", " + parentRows + ", 9.0, 2.0, 15.0, 'h_child')");
			}
		}
		TopSqlRequest req = new TopSqlRequest();
		req.action  = "chatty";
		req.startTs = Timestamp.valueOf("2026-11-30 10:00:00");
		req.endTs   = Timestamp.valueOf("2026-11-30 11:00:00");
		Map<String, Object> res = TopSqlServlet.executeChatty(Collections.singletonList(new DayConnection("2026-11-30", c, true)), "SqlServerTune", req);
		List<Map<String, Object>> stmts = (List<Map<String, Object>>) res.get("statements");
		assertEquals(Boolean.TRUE, res.get("supported"), "chatty: supported for SQL Server");
		assertEquals("sqlserver", res.get("vendor"), "chatty: returns vendor metadata");
		assertTrue(((List<String>) res.get("databases")).contains("db1"), "chatty: returns databases list for dropdown");
		assertTrue(!((List<?>) res.get("availableSources")).isEmpty(), "chatty: returns availableSources for dropdown");
		assertTrue(((List<String>) res.get("supportedAngles")).contains("elapsed"), "chatty: returns supportedAngles for angle bar");
		assertEquals(2, res.get("totalMatched"), "chatty: returns totalMatched");
		assertEquals("0xCHILD", stmts.get(0).get("statementId"), "chatty: ranked by executions (the child first)");
		Map<String, Object> np = (Map<String, Object>) stmts.get(0).get("nPlusOne");
		assertTrue(np != null, "chatty: the child has an N+1 parent");
		assertEquals("0xPARENT", np.get("parentStatementId"), "chatty: the parent is 0xPARENT");
		assertTrue(((String) np.get("parentSqlText")).contains("dbo.orders"), "chatty: the parent's SQL text");
		assertTrue(((String) stmts.get(0).get("sqlText")).contains("order_lines"), "chatty: the child's SQL text");
		assertEquals(1, res.get("nPlusOneCount"), "chatty: 1 N+1 statement");

		Map<String, Object> hana = TopSqlServlet.executeChatty(Collections.emptyList(), "HanaTune", req);
		assertEquals(Boolean.FALSE, hana.get("supported"), "chatty: not recorded for HANA");
		c.closeNoThrow();
	}

	/**
	 * File-backed H2 CLOB regression test: on disk H2 stores CLOBs out-of-line so a single
	 * Reader.read(buf) returns only one 8,192-char chunk. Verify both TopSqlServlet (MonDdlStorage
	 * and Query Store plans, including plans > 256 KB) and CmDataServlet read the full CLOB with no cap.
	 */
	@SuppressWarnings("unchecked")
	private static void testFileBackedH2LargeClobPlans() throws Exception
	{
		java.nio.file.Path tmpDir = java.nio.file.Files.createTempDirectory("tsq_file_clob_");
		DbxConnection conn = null;
		try
		{
			Class.forName("org.h2.Driver");
			String url = "jdbc:h2:file:" + tmpDir.resolve("rec_day1").toAbsolutePath();
			conn = DbxConnection.createDbxConnection(DriverManager.getConnection(url, "sa", ""));

			// Build a > 350 KB SQL Server XML plan (exceeds both H2's 8,192-char read chunk and the old 262,144 cap)
			StringBuilder bigPlanSb = new StringBuilder(360_000);
			bigPlanSb.append("<ShowPlanXML xmlns=\"http://schemas.microsoft.com/sqlserver/2004/07/showplan\">");
			for (int i = 0; i < 4000; i++)
				bigPlanSb.append("<RelOp NodeId=\"").append(i).append("\" PhysicalOp=\"Compute Scalar\" LogicalOp=\"Compute Scalar\" EstimateRows=\"10\"/>");
			bigPlanSb.append("<Object Database=\"[BigDB]\" Schema=\"[dbo]\" Table=\"[tail_table_after_350kb]\"/>");
			bigPlanSb.append("</ShowPlanXML>");
			String bigPlan = bigPlanSb.toString();
			assertTrue(bigPlan.length() > 350_000, "test fixture bigPlan exceeds 350 KB");

			// Build a ~30 KB Query Store XML plan (exceeds H2's 8,192-char read chunk)
			StringBuilder qsPlanSb = new StringBuilder(32_000);
			qsPlanSb.append("<ShowPlanXML xmlns=\"http://schemas.microsoft.com/sqlserver/2004/07/showplan\">");
			for (int i = 0; i < 350; i++)
				qsPlanSb.append("<RelOp NodeId=\"").append(i).append("\" PhysicalOp=\"Index Seek\" LogicalOp=\"Index Seek\" EstimateRows=\"5\"/>");
			qsPlanSb.append("<Object Database=\"[BigDB]\" Schema=\"[dbo]\" Table=\"[qs_tail_table]\"/>");
			qsPlanSb.append("</ShowPlanXML>");
			String qsPlan = qsPlanSb.toString();
			assertTrue(qsPlan.length() > 25_000, "test fixture qsPlan exceeds 25 KB");

			try (Statement st = conn.createStatement())
			{
				st.execute("CREATE TABLE \"MonDdlStorage\" ("
						+ "\"dbname\" VARCHAR(64), \"owner\" VARCHAR(64), \"objectName\" VARCHAR(128),"
						+ "\"type\" VARCHAR(16), \"source\" VARCHAR(64), \"sampleTime\" TIMESTAMP,"
						+ "\"crdate\" TIMESTAMP, \"dependList\" VARCHAR(1500),"
						+ "\"objectText\" CLOB, \"extraInfoText\" CLOB, \"optdiagText\" CLOB)");
				st.execute("CREATE SCHEMA \"qs:BigDB\"");
				st.execute("CREATE TABLE \"qs:BigDB\".\"query_store_plan\" ("
						+ "\"plan_id\" BIGINT, \"query_id\" BIGINT, \"is_forced_plan\" BOOLEAN,"
						+ "\"last_compile_start_time\" TIMESTAMP, \"query_plan\" CLOB)");
			}

			try (java.sql.PreparedStatement ps = conn.prepareStatement(
					"INSERT INTO \"MonDdlStorage\" VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"))
			{
				ps.setString(1, "statement_cache");
				ps.setString(2, "dbo");
				ps.setString(3, "0xBIGPLANHANDLE");
				ps.setString(4, "SS");
				ps.setString(5, "CmExecQueryStats");
				ps.setTimestamp(6, Timestamp.valueOf("2026-12-01 10:00:00"));
				ps.setTimestamp(7, Timestamp.valueOf("2026-12-01 10:00:00"));
				ps.setString(8, "");
				ps.setString(9, "");
				ps.setString(10, bigPlan);
				ps.setString(11, "");
				ps.executeUpdate();
			}

			try (java.sql.PreparedStatement ps = conn.prepareStatement(
					"INSERT INTO \"qs:BigDB\".\"query_store_plan\" VALUES (?, ?, ?, ?, ?)"))
			{
				ps.setLong(1, 9001L);
				ps.setLong(2, 42L);
				ps.setBoolean(3, false);
				ps.setTimestamp(4, Timestamp.valueOf("2026-12-01 10:05:00"));
				ps.setString(5, qsPlan);
				ps.executeUpdate();
			}

			List<DayConnection> days = Collections.singletonList(new DayConnection("2026-12-01", conn, true));

			// 1. MonDdlStorage plan (> 350 KB)
			TopSqlRequest req1 = new TopSqlRequest();
			req1.action      = "detail";
			req1.dbname      = "BigDB";
			req1.statementId = "0xBIGQUERYHASH";
			req1.planHandle  = "0xBIGPLANHANDLE";
			Map<String, Object> det1 = TopSqlServlet.executeStatementDetail(days, "SqlServerTune", req1);
			List<Map<String, Object>> plans1 = (List<Map<String, Object>>) det1.get("plans");
			assertEquals(1, plans1.size(), "file-backed H2: MonDdlStorage returned 1 plan");
			String gotBigPlan = (String) plans1.get(0).get("planText");
			assertEquals(bigPlan.length(), gotBigPlan.length(), "file-backed H2: full >350 KB MonDdlStorage plan length preserved");
			assertEquals(bigPlan, gotBigPlan, "file-backed H2: full >350 KB MonDdlStorage plan content preserved");
			List<String> parsed1 = (List<String>) det1.get("parsedTables");
			assertTrue(parsed1.stream().anyMatch(t -> t.contains("tail_table_after_350kb")),
					"file-backed H2: table referenced after 350 KB extracted from full plan");

			// 2. Query Store plan (~30 KB)
			TopSqlRequest req2 = new TopSqlRequest();
			req2.action      = "detail";
			req2.source      = "querystore";
			req2.dbname      = "BigDB";
			req2.statementId = "42";
			Map<String, Object> det2 = TopSqlServlet.executeStatementDetail(days, "SqlServerTune", req2);
			List<Map<String, Object>> plans2 = (List<Map<String, Object>>) det2.get("plans");
			assertEquals(1, plans2.size(), "file-backed H2: Query Store returned 1 plan");
			String gotQsPlan = (String) plans2.get(0).get("planText");
			assertEquals(qsPlan.length(), gotQsPlan.length(), "file-backed H2: full Query Store plan length preserved");
			assertEquals(qsPlan, gotQsPlan, "file-backed H2: full Query Store plan content preserved");
			List<String> parsed2 = (List<String>) det2.get("parsedTables");
			assertTrue(parsed2.stream().anyMatch(t -> t.contains("qs_tail_table")),
					"file-backed H2: table referenced at end of Query Store plan extracted");

			// 3. CmDataServlet.extractColValue on file-backed H2 CLOB (> 350 KB, no NUL padding, no 64 KB cap)
			java.lang.reflect.Method extractMethod = CmDataServlet.class.getDeclaredMethod(
					"extractColValue", java.sql.ResultSet.class, int.class, int.class);
			extractMethod.setAccessible(true);
			try (Statement st = conn.createStatement();
				 java.sql.ResultSet rs = st.executeQuery("SELECT \"extraInfoText\" FROM \"MonDdlStorage\" WHERE \"objectName\" = '0xBIGPLANHANDLE'"))
			{
				assertTrue(rs.next(), "CmDataServlet CLOB test row exists");
				String gotCmClob = (String) extractMethod.invoke(null, rs, 1, java.sql.Types.CLOB);
				assertEquals(bigPlan.length(), gotCmClob.length(), "CmDataServlet: full >350 KB CLOB length preserved");
				assertEquals(bigPlan, gotCmClob, "CmDataServlet: full >350 KB CLOB content preserved without NUL padding");
			}
		}
		finally
		{
			if (conn != null)
				conn.closeNoThrow();
			try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(tmpDir))
			{
				walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
					try { java.nio.file.Files.deleteIfExists(p); } catch (Exception ignored) {}
				});
			}
		}
	}

	private static javax.servlet.http.HttpServletRequest mockReq(Map<String, String> params)
	{
		return (javax.servlet.http.HttpServletRequest) java.lang.reflect.Proxy.newProxyInstance(
				javax.servlet.http.HttpServletRequest.class.getClassLoader(),
				new Class<?>[] { javax.servlet.http.HttpServletRequest.class },
				(proxy, method, args) -> {
					String m = method.getName();
					if ("getParameter".equals(m) && args != null && args.length == 1)
						return params.get(String.valueOf(args[0]));
					if ("getParameterMap".equals(m))
					{
						Map<String, String[]> pm = new java.util.LinkedHashMap<>();
						for (Map.Entry<String, String> e : params.entrySet())
							pm.put(e.getKey(), new String[] { e.getValue() });
						return pm;
					}
					if ("getParameterNames".equals(m))
						return Collections.enumeration(params.keySet());
					return null;
				});
	}

	/**
	 * Verifies:
	 *  1. compare=custom with cmpStartTime only (auto equal duration), explicit cmpEndTime (incl. swap),
	 *     and resolveCompareWindow recomputation after days=all bounds resolution.
	 *  2. SQL Server Query Store per-statement waitStats breakdown (cross-day deduplication, Parallelism split,
	 *     sparklines, clrMs, physIoOps, sparkSeries.rows).
	 *  3. SQL Server source=procs (CmExecProcedureStats_diff DbName/SchemaName/ObjectName/cached_time).
	 *  4. Multi-vendor waitStats & new DSR KPIs (Oracle, Db2, Postgres block I/O, ASE SQLCap detail MonSqlCapWaitInfo,
	 *     ASE Statement Cache LockWaitTimeDiff/LockWaitsDiff).
	 *  5. Execution-plan parameter extraction (SQL Server ShowPlanXML, SAP ASE show_cached_plan_in_xml,
	 *     Oracle DBMS_XPLAN Peeked Binds + SQL Monitor Binds, PostgreSQL Query Parameters).
	 */
	@SuppressWarnings("unchecked")
	private static void testCustomCompareWaitStatsProcsAndPlanParams() throws Exception
	{
		// 1. Custom Compare Date/Time parsing & equal-duration auto-end
		Map<String, String> pAuto = new java.util.LinkedHashMap<>();
		pAuto.put("startTime",    "2026-12-01 10:00:00");
		pAuto.put("endTime",      "2026-12-01 14:00:00");
		pAuto.put("compare",      "custom");
		pAuto.put("cmpStartTime", "2026-11-28 08:00:00");
		TopSqlRequest rAuto = TopSqlServlet.parseRequest(mockReq(pAuto));
		assertEquals("custom", rAuto.compare, "compare=custom parsed");
		assertEquals(Boolean.TRUE, rAuto.cmpCustomAutoEnd, "single cmpStartTime sets cmpCustomAutoEnd=true");
		assertEquals(Timestamp.valueOf("2026-11-28 08:00:00"), rAuto.cmpStartTs, "cmpStartTs matches input");
		assertEquals(Timestamp.valueOf("2026-11-28 12:00:00"), rAuto.cmpEndTs,   "cmpEndTs auto-computed to equal 4h duration");

		// Explicit cmpStartTime + cmpEndTime (swapped order gets normalized)
		Map<String, String> pExpl = new java.util.LinkedHashMap<>();
		pExpl.put("hours",        "4");
		pExpl.put("compare",      "custom");
		pExpl.put("cmpStartTime", "2026-11-28 15:00:00");
		pExpl.put("cmpEndTime",   "2026-11-28 11:00:00");
		TopSqlRequest rExpl = TopSqlServlet.parseRequest(mockReq(pExpl));
		assertEquals(Boolean.FALSE, rExpl.cmpCustomAutoEnd, "explicit cmpEndTime keeps cmpCustomAutoEnd=false");
		assertEquals(Timestamp.valueOf("2026-11-28 11:00:00"), rExpl.cmpStartTs, "inverted custom compare swapped start");
		assertEquals(Timestamp.valueOf("2026-11-28 15:00:00"), rExpl.cmpEndTs,   "inverted custom compare swapped end");

		// Missing cmpStartTime -> IllegalArgumentException
		Map<String, String> pBad = new java.util.LinkedHashMap<>();
		pBad.put("compare", "custom");
		boolean threwBad = false;
		try { TopSqlServlet.parseRequest(mockReq(pBad)); }
		catch (IllegalArgumentException expected) { threwBad = true; }
		assertTrue(threwBad, "compare=custom without cmpStartTime throws IllegalArgumentException");

		// days=all + compare=custom: after startTs/endTs resolve to 2 days, resolveCompareWindow updates cmpEndTs to +2 days
		Map<String, String> pAll = new java.util.LinkedHashMap<>();
		pAll.put("days",         "all");
		pAll.put("compare",      "custom");
		pAll.put("cmpStartTime", "2026-11-20 00:00:00");
		TopSqlRequest rAll = TopSqlServlet.parseRequest(mockReq(pAll));
		rAll.startTs = Timestamp.valueOf("2026-11-29 00:00:00");
		rAll.endTs   = Timestamp.valueOf("2026-12-01 00:00:00");
		TopSqlServlet.resolveCompareWindow(rAll);
		assertEquals(Timestamp.valueOf("2026-11-22 00:00:00"), rAll.cmpEndTs, "days=all resolveCompareWindow recomputes equal 48h custom span");

		// 2. SQL Server Query Store Wait Statistics breakdown (multi-category, cross-day dedup, Parallelism split, clrMs, physIoOps)
		DbxConnection qsD1 = openMemH2("tsq_qswait_d1");
		DbxConnection qsD2 = openMemH2("tsq_qswait_d2");
		String qsDdl = "CREATE SCHEMA \"qs:SalesDB\";"
				+ "CREATE TABLE \"qs:SalesDB\".\"query_store_query_text\" (\"query_text_id\" BIGINT, \"query_sql_text\" CLOB);"
				+ "CREATE TABLE \"qs:SalesDB\".\"query_store_query\" (\"query_id\" BIGINT, \"query_text_id\" BIGINT, \"schema_name\" VARCHAR(32), \"object_name\" VARCHAR(64), \"query_hash\" VARCHAR(32), \"count_compiles\" BIGINT, \"avg_compile_duration\" DOUBLE);"
				+ "CREATE TABLE \"qs:SalesDB\".\"query_store_plan\" (\"plan_id\" BIGINT, \"query_id\" BIGINT, \"is_forced_plan\" BOOLEAN, \"query_plan\" CLOB);"
				+ "CREATE TABLE \"qs:SalesDB\".\"query_store_runtime_stats_interval\" (\"runtime_stats_interval_id\" BIGINT, \"start_time\" TIMESTAMP, \"end_time\" TIMESTAMP);"
				+ "CREATE TABLE \"qs:SalesDB\".\"query_store_runtime_stats\" ("
				+ " \"plan_id\" BIGINT, \"runtime_stats_interval_id\" BIGINT, \"execution_type\" INT,"
				+ " \"count_executions\" BIGINT, \"avg_duration\" DOUBLE, \"avg_cpu_time\" DOUBLE,"
				+ " \"avg_logical_io_reads\" DOUBLE, \"avg_physical_io_reads\" DOUBLE, \"avg_logical_io_writes\" DOUBLE,"
				+ " \"avg_rowcount\" DOUBLE, \"avg_tempdb_space_used\" DOUBLE, \"avg_query_max_used_memory\" DOUBLE,"
				+ " \"avg_dop\" DOUBLE, \"avg_log_bytes_used\" DOUBLE, \"avg_clr_time\" DOUBLE, \"avg_num_physical_io_reads\" DOUBLE);"
				+ "CREATE TABLE \"qs:SalesDB\".\"query_store_wait_stats\" ("
				+ " \"wait_stats_id\" BIGINT, \"plan_id\" BIGINT, \"runtime_stats_interval_id\" BIGINT,"
				+ " \"wait_category\" INT, \"wait_category_desc\" VARCHAR(60), \"total_query_wait_time_ms\" BIGINT, \"max_query_wait_time_ms\" BIGINT);";
		try (Statement st = qsD1.createStatement())
		{
			st.execute(qsDdl);
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_query_text\" VALUES (1, 'SELECT * FROM dbo.Orders WHERE cust = ?')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_query\" VALUES (101, 1, 'dbo', 'usp_orders', '0xAA11', 2, 1500)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_plan\" VALUES (201, 101, FALSE, '<ShowPlanXML/>')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats_interval\" VALUES (1, '2026-11-30 10:00:00', '2026-11-30 11:00:00')");
			// 10 execs, avg 50000 us = 500 ms total elapsed, 200 ms cpu, 15 ms clr, 40 phys io ops, 200 rows, avg_dop=4
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats\" VALUES (201, 1, 0, 10, 50000, 20000, 100, 10, 5, 20, 16, 64, 4, 4096, 1500, 4)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (1, 201, 1, 6,  'Buffer IO',   300, 95)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (2, 201, 1, 16, 'Parallelism', 500, 180)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (3, 201, 1, 3,  'Lock',        100, 40)");
		}
		try (Statement st = qsD2.createStatement())
		{
			st.execute(qsDdl);
			// Overlap interval 1 (must be deduplicated!) + new interval 2
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_query_text\" VALUES (1, 'SELECT * FROM dbo.Orders WHERE cust = ?')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_query\" VALUES (101, 1, 'dbo', 'usp_orders', '0xAA11', 2, 1500)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_plan\" VALUES (201, 101, FALSE, '<ShowPlanXML/>')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats_interval\" VALUES (1, '2026-11-30 10:00:00', '2026-11-30 11:00:00'), (2, '2026-11-30 11:00:00', '2026-11-30 12:00:00')");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats\" VALUES (201, 1, 0, 10, 50000, 20000, 100, 10, 5, 20, 16, 64, 4, 4096, 1500, 4)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_runtime_stats\" VALUES (201, 2, 0, 10, 50000, 20000, 100, 10, 5, 20, 16, 64, 4, 4096, 1500, 4)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (1, 201, 1, 6,  'Buffer IO',   300, 95)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (2, 201, 1, 16, 'Parallelism', 500, 180)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (3, 201, 1, 3,  'Lock',        100, 40)");
			st.execute("INSERT INTO \"qs:SalesDB\".\"query_store_wait_stats\" VALUES (4, 201, 2, 6,  'Buffer IO',   200, 110)");
		}
		TopSqlRequest qsReq = new TopSqlRequest();
		qsReq.source        = "querystore";
		qsReq.includeActive = false;
		qsReq.startTs       = Timestamp.valueOf("2026-11-30 10:00:00");
		qsReq.endTs         = Timestamp.valueOf("2026-11-30 12:00:00");
		Map<String, Object> qsRes = TopSqlServlet.executeTopSql(
				Arrays.asList(new DayConnection("2026-11-30", qsD1, false), new DayConnection("2026-12-01", qsD2, true)),
				"SqlServerTune", qsReq);
		List<Map<String, Object>> qsStmts = (List<Map<String, Object>>) qsRes.get("statements");
		assertEquals(1, qsStmts.size(), "QS wait test: 1 deduplicated query");
		Map<String, Object> qsRow = qsStmts.get(0);
		assertEquals(20L, qsRow.get("execs"), "QS wait test: deduplicated execs=20 (not 30)");
		List<Map<String, Object>> qsWs = (List<Map<String, Object>>) qsRow.get("waitStats");
		assertTrue(qsWs != null && qsWs.size() == 3, "QS waitStats: 3 categories");
		// Buffer IO = 300 + 200 = 500, Parallelism = 500, Lock = 100 -> total 1100
		Map<String, Map<String, Object>> qsWsByName = new java.util.LinkedHashMap<>();
		for (Map<String, Object> w : qsWs)
			qsWsByName.put((String) w.get("category"), w);
		assertNear(500.0, ((Number) qsWsByName.get("Buffer IO").get("waitMs")).doubleValue(),   0.1, "QS waitStats: Buffer IO deduplicated = 500ms");
		assertNear(110.0, ((Number) qsWsByName.get("Buffer IO").get("maxWaitMs")).doubleValue(),0.1, "QS waitStats: Buffer IO maxWaitMs = 110ms");
		assertNear(500.0, ((Number) qsWsByName.get("Parallelism").get("waitMs")).doubleValue(), 0.1, "QS waitStats: Parallelism deduplicated = 500ms");
		assertEquals(Boolean.TRUE, qsWsByName.get("Parallelism").get("isParallel"), "QS waitStats: Parallelism flagged isParallel=true");
		assertNear(100.0, ((Number) qsWsByName.get("Lock").get("waitMs")).doubleValue(),        0.1, "QS waitStats: Lock = 100ms");
		assertTrue(((List<?>) qsWsByName.get("Buffer IO").get("sparkMs")).size() > 0, "QS waitStats: sparkMs populated");
		assertEquals("Query Store (query_store_wait_stats)", qsRow.get("waitStatsSource"), "QS waitStatsSource set");
		assertTrue(String.valueOf(qsWsByName.get("Lock").get("description")).contains("LCK_M_%"), "QS waitStats: Lock description lists the LCK_M_% wait types");
		assertTrue(String.valueOf(qsWsByName.get("Buffer IO").get("description")).contains("PAGEIOLATCH_%"), "QS waitStats: Buffer IO description lists PAGEIOLATCH_%");
		Map<String, Object> qsEx = (Map<String, Object>) qsRow.get("extras");
		assertNear(600.0, ((Number) qsEx.get("waitOtherMs")).doubleValue(),    0.1, "QS extras: waitOtherMs = 600ms");
		assertNear(500.0, ((Number) qsEx.get("waitParallelMs")).doubleValue(), 0.1, "QS extras: waitParallelMs = 500ms");
		assertNear(30.0,  ((Number) qsEx.get("clrMs")).doubleValue(),          0.1, "QS extras: clrMs = 30ms");
		assertNear(80.0,  ((Number) qsEx.get("physIoOps")).doubleValue(),      0.1, "QS extras: physIoOps = 80");
		Map<String, Object> qsSparks = (Map<String, Object>) qsRow.get("sparkSeries");
		assertTrue(qsSparks.get("rows") instanceof List && !((List<?>) qsSparks.get("rows")).isEmpty(), "QS sparkSeries.rows populated");
		qsD1.closeNoThrow();
		qsD2.closeNoThrow();

		// 3. SQL Server Procedures (source=procs, CmExecProcedureStats_diff real column names: DbName, SchemaName, ObjectName, cached_time)
		DbxConnection prConn = openMemH2("tsq_ss_procs");
		try (Statement st = prConn.createStatement())
		{
			st.execute("CREATE TABLE \"CmExecProcedureStats_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"DbName\" VARCHAR(64), \"SchemaName\" VARCHAR(64),"
					+ "\"ObjectName\" VARCHAR(128), \"sql_handle\" VARCHAR(64), \"plan_handle\" VARCHAR(64), \"cached_time\" TIMESTAMP,"
					+ "\"execution_count\" BIGINT, \"total_elapsed_time\" BIGINT, \"total_worker_time\" BIGINT,"
					+ "\"total_logical_reads\" BIGINT, \"total_physical_reads\" BIGINT, \"total_logical_writes\" BIGINT, \"total_spills\" BIGINT)");
			// Normal diff row + newly-cached row inside 10min window (kept by Auto via cached_time!) + stale newly-seen row (skipped by Auto)
			st.execute("INSERT INTO \"CmExecProcedureStats_diff\" VALUES ('2026-12-01 10:05:00', 0, 'AppDB', 'dbo', 'usp_get_orders', '0xH1', '0xP1', '2026-12-01 09:00:00', 5, 250000, 100000, 500, 10, 5, 2)");
			st.execute("INSERT INTO \"CmExecProcedureStats_diff\" VALUES ('2026-12-01 10:06:00', 1, 'AppDB', 'dbo', 'usp_new_proc',   '0xH2', '0xP2', '2026-12-01 10:03:00', 3, 120000,  60000, 200,  4, 2, 0)");
			st.execute("INSERT INTO \"CmExecProcedureStats_diff\" VALUES ('2026-12-01 10:06:00', 1, 'AppDB', 'dbo', 'usp_old_cached', '0xH3', '0xP3', '2026-11-01 08:00:00', 999, 9990000, 9990000, 99999, 999, 0, 0)");
		}
		TopSqlRequest prReq = new TopSqlRequest();
		prReq.source        = "procs";
		prReq.newRowsMode   = "auto";
		prReq.includeActive = false;
		prReq.startTs       = Timestamp.valueOf("2026-12-01 10:00:00");
		prReq.endTs         = Timestamp.valueOf("2026-12-01 11:00:00");
		Map<String, Object> prRes = TopSqlServlet.executeTopSql(
				Collections.singletonList(new DayConnection("2026-12-01", prConn, true)), "SqlServerTune", prReq);
		List<Map<String, Object>> prStmts = (List<Map<String, Object>>) prRes.get("statements");
		assertEquals(2, prStmts.size(), "SQL Server procs: old cached new-row excluded via cached_time, normal + fresh kept");
		assertEquals("usp_get_orders", prStmts.get(0).get("statementId"),  "procs: ObjectName mapped to statementId");
		assertEquals("usp_get_orders", prStmts.get(0).get("objectName"),   "procs: ObjectName mapped to objectName");
		assertEquals("dbo",            prStmts.get(0).get("schemaOrUser"), "procs: SchemaName mapped to schemaOrUser");
		prConn.closeNoThrow();

		// 4a. Oracle waitStats (4 V$SQLSTATS wait classes + physReadBytes/physWriteBytes)
		DbxConnection oraConn = openMemH2("tsq_ora_waits");
		try (Statement st = oraConn.createStatement())
		{
			st.execute("CREATE TABLE \"CmSqlStats_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"CON_NAME\" VARCHAR(32), \"SQL_ID\" VARCHAR(32), \"PLAN_HASH_VALUE\" BIGINT,"
					+ "\"EXECUTIONS\" BIGINT, \"ELAPSED_TIME\" BIGINT, \"CPU_TIME\" BIGINT,"
					+ "\"USER_IO_WAIT_TIME\" BIGINT, \"APPLICATION_WAIT_TIME\" BIGINT, \"CONCURRENCY_WAIT_TIME\" BIGINT, \"CLUSTER_WAIT_TIME\" BIGINT,"
					+ "\"BUFFER_GETS\" BIGINT, \"DISK_READS\" BIGINT, \"DIRECT_WRITES\" BIGINT, \"SORTS\" BIGINT, \"PARSE_CALLS\" BIGINT, \"ROWS_PROCESSED\" BIGINT,"
					+ "\"PHYSICAL_READ_BYTES\" BIGINT, \"PHYSICAL_WRITE_BYTES\" BIGINT, \"FETCHES\" BIGINT)");
			st.execute("INSERT INTO \"CmSqlStats_diff\" VALUES ('2026-12-01 10:10:00', 0, 'PDB1', 'abc123xyz', 445566, 10, 1000000, 200000, 500000, 200000, 50000, 10000, 8000, 400, 20, 5, 10, 100, 3276800, 163840, 20)");
		}
		TopSqlRequest oraReq = new TopSqlRequest();
		oraReq.includeActive = false;
		oraReq.startTs       = Timestamp.valueOf("2026-12-01 10:00:00");
		oraReq.endTs         = Timestamp.valueOf("2026-12-01 11:00:00");
		Map<String, Object> oraRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("2026-12-01", oraConn, true)), "OracleTune", oraReq);
		Map<String, Object> oraRow = ((List<Map<String, Object>>) oraRes.get("statements")).get(0);
		List<Map<String, Object>> oraWs = (List<Map<String, Object>>) oraRow.get("waitStats");
		assertEquals(4, oraWs.size(), "Oracle waitStats: 4 native wait classes");
		assertEquals("User I/O", oraWs.get(0).get("category"), "Oracle top wait class is User I/O");
		assertNear(500.0, ((Number) oraWs.get(0).get("waitMs")).doubleValue(), 0.1, "Oracle User I/O = 500ms");
		assertEquals("Application (Locks)", oraWs.get(1).get("category"), "Oracle 2nd wait class is Application (Locks)");
		assertTrue(String.valueOf(oraWs.get(0).get("description")).contains("USER_IO_WAIT_TIME"), "Oracle User I/O has a description");
		Map<String, Object> oraEx = (Map<String, Object>) oraRow.get("extras");
		assertNear(3276800.0, ((Number) oraEx.get("physReadBytes")).doubleValue(), 1.0, "Oracle extras.physReadBytes populated");
		oraConn.closeNoThrow();

		// 4b. Db2 waitStats (Lock Wait, Buffer Pool Read I/O, Direct Read I/O, Log Disk Wait + Other Wait)
		DbxConnection db2Conn = openMemH2("tsq_db2_waits");
		try (Statement st = db2Conn.createStatement())
		{
			st.execute("CREATE TABLE \"CmStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"PACKAGE_SCHEMA\" VARCHAR(32), \"PACKAGE_NAME\" VARCHAR(32), \"EXECUTABLE_ID\" VARCHAR(64),"
					+ "\"NUM_EXECUTIONS\" BIGINT, \"STMT_EXEC_TIME_MS\" DOUBLE, \"TOTAL_CPU_TIME_MS\" DOUBLE, \"TOTAL_ACT_WAIT_TIME_MS\" DOUBLE,"
					+ "\"LOCK_WAIT_TIME_MS\" DOUBLE, \"POOL_READ_TIME_MS\" DOUBLE, \"DIRECT_READ_TIME_MS\" DOUBLE, \"LOG_DISK_WAIT_TIME_MS\" DOUBLE,"
					+ "\"LOCK_WAITS\" BIGINT, \"LOCK_TIMEOUTS\" BIGINT, \"DEADLOCKS\" BIGINT, \"LOCK_ESCALS\" BIGINT, \"NUM_EXEC_WITH_ERROR\" BIGINT,"
					+ "\"LOGICAL_READS\" BIGINT, \"PHYSICAL_READS\" BIGINT, \"ROWS_READ\" BIGINT, \"ROWS_RETURNED\" BIGINT, \"ROWS_MODIFIED\" BIGINT,"
					+ "\"TOTAL_SORTS\" BIGINT, \"SORT_OVERFLOWS\" BIGINT)");
			st.execute("INSERT INTO \"CmStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'DB2INST1', 'PKG1', '0xDB2EX1', 10, 1200, 200, 900, 400, 250, 100, 50, 8, 1, 0, 2, 1, 5000, 200, 4000, 200, 50, 4, 1)");
		}
		Map<String, Object> db2Res = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("2026-12-01", db2Conn, true)), "Db2Tune", oraReq);
		Map<String, Object> db2Row = ((List<Map<String, Object>>) db2Res.get("statements")).get(0);
		List<Map<String, Object>> db2Ws = (List<Map<String, Object>>) db2Row.get("waitStats");
		assertEquals(5, db2Ws.size(), "Db2 waitStats: 4 native categories + Other Wait remainder (100ms)");
		assertEquals("Lock Wait", db2Ws.get(0).get("category"), "Db2 top wait is Lock Wait");
		assertEquals(8L, db2Ws.get(0).get("waitCount"), "Db2 Lock Wait carries lockWaits count=8");
		for (Map<String, Object> w : db2Ws)
			assertTrue(w.get("description") != null, "Db2 wait row has a description: " + w.get("category"));
		db2Conn.closeNoThrow();

		// 4c. PostgreSQL block I/O waitStats + waitStatsNote
		DbxConnection pgConn = openMemH2("tsq_pg_waits");
		try (Statement st = pgConn.createStatement())
		{
			st.execute("CREATE TABLE \"CmPgStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"datname\" VARCHAR(32), \"usename\" VARCHAR(32), \"queryid\" BIGINT,"
					+ "\"calls\" BIGINT, \"total_exec_time\" DOUBLE, \"total_plan_time\" DOUBLE, \"plans\" BIGINT, \"rows\" BIGINT,"
					+ "\"shared_blks_hit\" BIGINT, \"shared_blks_read\" BIGINT, \"shared_blks_dirtied\" BIGINT, \"temp_blks_read\" BIGINT, \"temp_blks_written\" BIGINT,"
					+ "\"blk_read_time\" DOUBLE, \"blk_write_time\" DOUBLE, \"temp_blk_read_time\" DOUBLE, \"temp_blk_write_time\" DOUBLE,"
					+ "\"wal_bytes\" BIGINT, \"wal_records\" BIGINT, \"wal_fpi\" BIGINT)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', 'app', 998877, 20, 600, 20, 2, 400, 9000, 1000, 50, 30, 40, 180.5, 40.0, 25.0, 15.0, 65536, 120, 10)");
		}
		Map<String, Object> pgRes = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("2026-12-01", pgConn, true)), "PostgresTune", oraReq);
		Map<String, Object> pgRow = ((List<Map<String, Object>>) pgRes.get("statements")).get(0);
		List<Map<String, Object>> pgWs = (List<Map<String, Object>>) pgRow.get("waitStats");
		assertEquals(3, pgWs.size(), "Postgres waitStats: Shared Block Read, Shared Block Write, Temp Block I/O");
		assertEquals("Shared Block Read I/O", pgWs.get(0).get("category"), "Postgres top I/O wait");
		assertTrue(String.valueOf(pgWs.get(0).get("description")).contains("track_io_timing"), "Postgres Shared Block Read I/O has a description");
		assertTrue(((String) pgRow.get("waitStatsNote")).contains("track_io_timing"), "Postgres waitStatsNote clarifies I/O only");
		pgConn.closeNoThrow();

		// 4d. ASE SQL Capture (MonSqlCapStatements + MonSqlCapWaitInfo on-demand in action=detail) & ASE Statement Cache Lock Waits
		DbxConnection aseConn = openMemH2("tsq_ase_waits");
		try (Statement st = aseConn.createStatement())
		{
			st.execute("CREATE TABLE \"MonSqlCapStatements\" ("
					+ "\"SPID\" INT, \"KPID\" INT, \"StartTime\" TIMESTAMP, \"EndTime\" TIMESTAMP, \"DBName\" VARCHAR(32),"
					+ "\"NormJavaSqlHashCode\" INT, \"ProcName\" VARCHAR(64), \"Elapsed_ms\" DOUBLE, \"CpuTime\" DOUBLE, \"WaitTime\" DOUBLE,"
					+ "\"LogicalReads\" BIGINT, \"PhysicalReads\" BIGINT, \"PagesModified\" BIGINT, \"RowsAffected\" BIGINT, \"MemUsageKB\" BIGINT, \"ErrorStatus\" INT)");
			st.execute("INSERT INTO \"MonSqlCapStatements\" VALUES (55, 1001, '2026-12-01 10:10:00', '2026-12-01 10:10:05', 'prod', 777111, NULL, 5000, 500, 4500, 2000, 100, 10, 50, 1024, 0)");
			st.execute("CREATE TABLE \"MonSqlCapWaitInfo\" ("
					+ "\"SPID\" INT, \"KPID\" INT, \"sampleTime\" TIMESTAMP, \"WaitEventID\" INT, \"WaitClassID\" INT, \"Waits_diff\" BIGINT, \"WaitTime_diff\" BIGINT)");
			st.execute("INSERT INTO \"MonSqlCapWaitInfo\" VALUES (55, 1001, '2026-12-01 10:10:02', 29, 2, 12, 3200)");
			st.execute("INSERT INTO \"MonSqlCapWaitInfo\" VALUES (55, 1001, '2026-12-01 10:10:04', 150, 5, 2, 1200)");
			st.execute("CREATE TABLE \"CmStmntCacheDetails_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"DBName\" VARCHAR(32), \"Hashkey\" BIGINT, \"SSQLID\" BIGINT,"
					+ "\"UseCountDiff\" BIGINT, \"TotalElapsedTimeDiff\" DOUBLE, \"TotalCpuTimeDiff\" DOUBLE, \"TotalLioDiff\" BIGINT, \"TotalPioDiff\" BIGINT,"
					+ "\"LockWaitTimeDiff\" DOUBLE, \"LockWaitsDiff\" BIGINT, \"MaxScanRows\" BIGINT)");
			st.execute("INSERT INTO \"CmStmntCacheDetails_diff\" VALUES ('2026-12-01 10:10:00', 0, 'prod', 888222, 10, 5, 1000, 200, 500, 20, 600, 3, 2500)");
		}
		List<DayConnection> aseDays = Collections.singletonList(new DayConnection("2026-12-01", aseConn, true));
		TopSqlRequest aseCapReq = new TopSqlRequest();
		aseCapReq.source = "sqlcap"; aseCapReq.includeActive = false;
		aseCapReq.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); aseCapReq.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
		Map<String, Object> aseCapRes = TopSqlServlet.executeTopSql(aseDays, "AseTune", aseCapReq);
		Map<String, Object> aseCapEx  = (Map<String, Object>) ((List<Map<String, Object>>) aseCapRes.get("statements")).get(0).get("extras");
		assertNear(1024.0, ((Number) aseCapEx.get("memUsageKb")).doubleValue(), 0.1, "ASE sqlcap extras.memUsageKb = 1024");
		assertEquals(Boolean.TRUE, aseCapRes.get("objectFilterSupported"), "Procedure / package filter: ASE SQL Capture has ProcName");

		TopSqlRequest aseDetReq = new TopSqlRequest();
		aseDetReq.action = "detail"; aseDetReq.source = "sqlcap"; aseDetReq.dbname = "prod"; aseDetReq.statementId = "777111";
		aseDetReq.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); aseDetReq.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
		Map<String, Object> aseDet = TopSqlServlet.executeStatementDetail(aseDays, "AseTune", aseDetReq);
		List<Map<String, Object>> aseWs = (List<Map<String, Object>>) aseDet.get("waitStats");
		assertEquals(2, aseWs.size(), "ASE sqlcap detail.waitStats: 2 wait events from MonSqlCapWaitInfo");
		assertTrue(((String) aseWs.get(0).get("category")).contains("[29]"), "ASE top wait event is [29] buffer read");
		assertTrue(((String) aseWs.get(0).get("waitClass")).contains("disk read"), "ASE waitClass resolved from AseAbstract");
		assertEquals(12L, aseWs.get(0).get("waitCount"), "ASE waitCount = 12");
		String ase29Desc = String.valueOf(aseWs.get(0).get("description"));
		assertTrue(ase29Desc.contains("Event 29:") && ase29Desc.contains("<h4>Action</h4>"), "ASE [29] description from MonWaitEventIdDictionary (with Action)");
		assertTrue(String.valueOf(aseWs.get(1).get("description")).contains("Event 150:"), "ASE [150] description from MonWaitEventIdDictionary");
		assertTrue(com.dbxtune.config.dict.MonWaitEventIdDictionary.getInstance().getWebToolTip(780) != null, "ASE dictionary: event 780 (SAP ASE 16.1 SP01) present");
		assertTrue(com.dbxtune.config.dict.MonWaitEventIdDictionary.getInstance().getWebToolTip(801) != null, "ASE dictionary: event 801 (SAP ASE 16.1 SP01) present");
		assertTrue(com.dbxtune.config.dict.MonWaitEventIdDictionary.getInstance().getWebToolTip(9999) == null, "ASE dictionary: unknown event -> null (servlet falls back to the slogan)");

		TopSqlRequest aseCacheReq = new TopSqlRequest();
		aseCacheReq.source = "cache"; aseCacheReq.includeActive = false;
		aseCacheReq.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); aseCacheReq.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
		Map<String, Object> aseCacheRes = TopSqlServlet.executeTopSql(aseDays, "AseTune", aseCacheReq);
		Map<String, Object> aseCacheRow = ((List<Map<String, Object>>) aseCacheRes.get("statements")).get(0);
		List<Map<String, Object>> aseCacheWs = (List<Map<String, Object>>) aseCacheRow.get("waitStats");
		assertEquals(2, aseCacheWs.size(), "ASE cache waitStats: Lock Wait + Other Est. Wait");
		assertEquals("Lock Wait", aseCacheWs.get(0).get("category"), "ASE cache top wait is Lock Wait");
		assertEquals(3L, aseCacheWs.get(0).get("waitCount"), "ASE cache Lock Wait count = 3");
		assertTrue(String.valueOf(aseCacheWs.get(0).get("description")).contains("LockWaitTime"), "ASE cache Lock Wait has a description");
		assertTrue(String.valueOf(aseCacheWs.get(1).get("description")).contains("Estimated"), "ASE cache Other Est. Wait has a description");
		aseConn.closeNoThrow();

		// 5. Execution-plan parameter extraction (SQL Server, ASE, Oracle, Postgres)
		String ssPlan = "<ShowPlanXML xmlns=\"http://schemas.microsoft.com/sqlserver/2004/07/showplan\">"
				+ "<BatchSequence><Batch><Statements>"
				+ "<StmtSimple StatementText=\"SELECT 1\" QueryHash=\"0xOTHER\"><QueryPlan><ParameterList>"
				+ "<ColumnReference Column=\"@wrong\" ParameterDataType=\"int\" ParameterCompiledValue=\"(999)\"/>"
				+ "</ParameterList></QueryPlan></StmtSimple>"
				+ "<StmtSimple StatementText=\"SELECT * FROM e WHERE e.prospect = ? AND e.xID = ?\" QueryHash=\"0xTARGET\"><QueryPlan><ParameterList>"
				+ "<ColumnReference Column=\"@P1\" ParameterDataType=\"int\" ParameterCompiledValue=\"(42)\" ParameterRuntimeValue=\"(99)\"/>"
				+ "<ColumnReference Column=\"@P0\" ParameterDataType=\"nvarchar(40)\" ParameterCompiledValue=\"N'acme'\" ParameterRuntimeValue=\"N'beta'\"/>"
				+ "</ParameterList></QueryPlan></StmtSimple>"
				+ "</Statements></Batch></BatchSequence></ShowPlanXML>";
		List<Map<String, Object>> ssParams = TopSqlServlet.extractPlanParameters(
				"sqlserver", Collections.singletonList(Collections.singletonMap("planText", ssPlan)), "0xTARGET", "");
		assertEquals(2, ssParams.size(), "SQL Server planParams: 2 params from matching QueryHash");
		assertEquals("@P0",    ssParams.get(0).get("name"),    "SQL Server planParams sorted: @P0 first");
		assertEquals("N'acme'",ssParams.get(0).get("compile"), "SQL Server @P0 compile value");
		assertEquals("N'beta'",ssParams.get(0).get("runtime"), "SQL Server @P0 runtime value");
		assertEquals("@P1",    ssParams.get(1).get("name"),    "SQL Server planParams sorted: @P1 second");
		assertEquals("(42)",   ssParams.get(1).get("compile"), "SQL Server @P1 compile value");
		assertEquals("(99)",   ssParams.get(1).get("runtime"), "SQL Server @P1 runtime value");

		String asePlan = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><query><plan>"
				+ "<compileParameters>"
				+ "  <parameter><name>@p0</name><number>1</number><type>VARCHAR</type><value>'PROSPECT_A'</value></parameter>"
				+ "  <parameter><name>@p1</name><number>2</number><type>INT4</type><value>123</value></parameter>"
				+ "</compileParameters>"
				+ "<execParameters>"
				+ "  <parameter><name>@p0</name><number>1</number><type>VARCHAR</type><value>'PROSPECT_B'</value></parameter>"
				+ "  <parameter><name>@p1</name><number>2</number><type>INT4</type><value>456</value></parameter>"
				+ "</execParameters>"
				+ "</plan></query>";
		List<Map<String, Object>> aseParams = TopSqlServlet.extractPlanParameters(
				"ase", Collections.singletonList(Collections.singletonMap("planText", asePlan)), "", "");
		assertEquals(2, aseParams.size(), "ASE planParams: 2 params");
		assertEquals("'PROSPECT_A'", aseParams.get(0).get("compile"), "ASE param 1 compile");
		assertEquals("'PROSPECT_B'", aseParams.get(0).get("runtime"), "ASE param 1 runtime");
		assertEquals("123",          aseParams.get(1).get("compile"), "ASE param 2 compile");
		assertEquals("456",          aseParams.get(1).get("runtime"), "ASE param 2 runtime");

		String oraPlan = "Plan hash value: 12345\n"
				+ "Peeked Binds (identified by position):\n"
				+ "--------------------------------------\n"
				+ "   1 - :1 (VARCHAR2(30), CSID=873): 'ACME'\n"
				+ "   2 - :2 (NUMBER): 77\n";
		List<Map<String, Object>> oraParams = TopSqlServlet.extractPlanParameters(
				"oracle", Collections.singletonList(Collections.singletonMap("planText", oraPlan)), "", "");
		assertEquals(2, oraParams.size(), "Oracle Peeked Binds: 2 params");
		assertEquals(":1",     oraParams.get(0).get("name"),    "Oracle bind 1 name");
		assertEquals("'ACME'", oraParams.get(0).get("compile"), "Oracle bind 1 compile (with nested parens in type)");
		assertEquals("77",     oraParams.get(1).get("compile"), "Oracle bind 2 compile");

		String pgPlan = "Index Scan on orders\nQuery Parameters: $1 = 'north, east', $2 = 55\n";
		List<Map<String, Object>> pgParams = TopSqlServlet.extractPlanParameters(
				"postgres", Collections.singletonList(Collections.singletonMap("planText", pgPlan)), "", "");
		assertEquals(2, pgParams.size(), "Postgres Query Parameters: 2 params");
		assertEquals("'north, east'", pgParams.get(0).get("compile"), "Postgres param 1 preserves comma inside quotes");
		assertEquals("55",            pgParams.get(1).get("compile"), "Postgres param 2");

		// 6. Multi-plan lookup via comma-separated planHandle + per-plan planParams (parameter sniffing)
		DbxConnection mpConn = openMemH2("tsq_multi_plan");
		try (Statement st = mpConn.createStatement())
		{
			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(64), \"owner\" VARCHAR(64), \"objectName\" VARCHAR(128),"
					+ "\"type\" VARCHAR(16), \"source\" VARCHAR(64), \"sampleTime\" TIMESTAMP,"
					+ "\"crdate\" TIMESTAMP, \"dependList\" VARCHAR(1500),"
					+ "\"objectText\" CLOB, \"extraInfoText\" CLOB, \"optdiagText\" CLOB)");
			String p1Xml = "<ShowPlanXML><BatchSequence><Batch><Statements><StmtSimple QueryHash=\"0xSNIFF\"><QueryPlan><ParameterList>"
					+ "<ColumnReference Column=\"@P0\" ParameterDataType=\"nvarchar(20)\" ParameterCompiledValue=\"N'SMALL'\"/>"
					+ "</ParameterList></QueryPlan></StmtSimple></Statements></Batch></BatchSequence></ShowPlanXML>";
			String p2Xml = "<ShowPlanXML><BatchSequence><Batch><Statements><StmtSimple QueryHash=\"0xSNIFF\"><QueryPlan><ParameterList>"
					+ "<ColumnReference Column=\"@P0\" ParameterDataType=\"nvarchar(20)\" ParameterCompiledValue=\"N'HUGE'\"/>"
					+ "</ParameterList></QueryPlan></StmtSimple></Statements></Batch></BatchSequence></ShowPlanXML>";
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache','dbo','0xHANDLE_A','SS','CmExecQueryStats','2026-12-01 10:00:00','2026-12-01 10:00:00','','','" + p1Xml.replace("'", "''") + "','')");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache','dbo','0xHANDLE_B','SS','CmExecQueryStats','2026-12-01 10:30:00','2026-12-01 10:30:00','','','" + p2Xml.replace("'", "''") + "','')");
		}
		TopSqlRequest mpReq = new TopSqlRequest();
		mpReq.action      = "detail";
		mpReq.statementId = "0xSNIFF";
		mpReq.planHandle  = "0xHANDLE_A,0xHANDLE_B";
		Map<String, Object> mpDet = TopSqlServlet.executeStatementDetail(
				Collections.singletonList(new DayConnection("2026-12-01", mpConn, true)), "SqlServerTune", mpReq);
		List<Map<String, Object>> mpPlans = (List<Map<String, Object>>) mpDet.get("plans");
		assertEquals(2, mpPlans.size(), "multi-planHandle detail returned both plans from MonDdlStorage");
		List<Map<String, Object>> p1Params = (List<Map<String, Object>>) mpPlans.get(0).get("planParams");
		List<Map<String, Object>> p2Params = (List<Map<String, Object>>) mpPlans.get(1).get("planParams");
		assertEquals("N'SMALL'", p1Params.get(0).get("compile"), "Plan 1 carries its own compile param N'SMALL'");
		assertEquals("N'HUGE'",  p2Params.get(0).get("compile"), "Plan 2 carries its own compile param N'HUGE'");
		mpConn.closeNoThrow();

		// 7. Query Store plan priority (prefer Query Store over MonDdlStorage, prioritize observed qsplan:<id>,
		//    fallback to MonDdlStorage only when Query Store has no plan, and load query_sql_text when sqlTextHint is blank)
		DbxConnection qsPrioConn = openMemH2("tsq_qs_plan_prio");
		try (Statement st = qsPrioConn.createStatement())
		{
			st.execute("CREATE SCHEMA \"qs:Analytics\"");
			st.execute("CREATE TABLE \"qs:Analytics\".\"query_store_query_text\" (\"query_text_id\" BIGINT, \"query_sql_text\" CLOB)");
			st.execute("CREATE TABLE \"qs:Analytics\".\"query_store_query\" (\"query_id\" BIGINT, \"query_text_id\" BIGINT)");
			st.execute("CREATE TABLE \"qs:Analytics\".\"query_store_plan\" ("
					+ "\"plan_id\" BIGINT, \"query_id\" BIGINT, \"is_forced_plan\" BOOLEAN, \"last_compile_start_time\" TIMESTAMP, \"query_plan\" CLOB)");
			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(64), \"owner\" VARCHAR(64), \"objectName\" VARCHAR(128),"
					+ "\"type\" VARCHAR(16), \"source\" VARCHAR(64), \"sampleTime\" TIMESTAMP,"
					+ "\"objectText\" CLOB, \"extraInfoText\" CLOB)");

			st.execute("INSERT INTO \"qs:Analytics\".\"query_store_query_text\" VALUES (50, 'INSERT INTO ekonomi.fakt_vy_transaktion SELECT * FROM dbo.src_tx WHERE id = @P0')");
			st.execute("INSERT INTO \"qs:Analytics\".\"query_store_query\" VALUES (19693999, 50)");
			// Insert 12 historical plans (plan_id 1..12); observed handles are qsplan:1,qsplan:2 (would be missed without priority!)
			for (int pid = 1; pid <= 12; pid++)
			{
				String xml = "<ShowPlanXML><BatchSequence><Batch><Statements><StmtSimple StatementText=\"q" + pid + "\"/></Statements></Batch></BatchSequence></ShowPlanXML>";
				st.execute("INSERT INTO \"qs:Analytics\".\"query_store_plan\" VALUES (" + pid + ", 19693999, " + (pid == 2 ? "TRUE" : "FALSE")
						+ ", '2026-12-01 10:00:00', '" + xml + "')");
			}
			// MonDdlStorage also has a plan for 19693999 (must NOT be mixed in when QS already returned plans),
			// plus a fallback plan for query_id 99999 (which has NO Query Store plan) and table DDL for fakt_vy_transaktion
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache','Analytics','19693999','SS','CmExecQueryStats','2026-12-01 10:00:00','','<ShowPlanXML><DdlDuplicate/></ShowPlanXML>')");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache','Analytics','0xFALLBACK_HND','SS','CmExecQueryStats','2026-12-01 10:00:00','','<ShowPlanXML><FallbackFromDdl/></ShowPlanXML>')");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('Analytics','ekonomi','fakt_vy_transaktion','U','DDL','2026-12-01 10:00:00','CREATE TABLE ekonomi.fakt_vy_transaktion (id INT PRIMARY KEY)','')");
		}
		List<DayConnection> qsPrioDays = Collections.singletonList(new DayConnection("2026-12-01", qsPrioConn, true));

		TopSqlRequest qsPrioReq = new TopSqlRequest();
		qsPrioReq.action      = "detail";
		qsPrioReq.source      = "querystore";
		qsPrioReq.dbname      = "Analytics";
		qsPrioReq.statementId = "19693999";
		qsPrioReq.planHandle  = "qsplan:1,qsplan:2";
		qsPrioReq.sqlTextHint = ""; // blank -> must auto-load from query_store_query_text!
		Map<String, Object> qsPrioDet = TopSqlServlet.executeStatementDetail(qsPrioDays, "SqlServerTune", qsPrioReq);
		List<Map<String, Object>> qsPrioPlans = (List<Map<String, Object>>) qsPrioDet.get("plans");
		assertEquals(10, qsPrioPlans.size(), "Query Store returns up to 10 plans from query_store_plan");
		assertTrue(qsPrioPlans.stream().allMatch(p -> "QueryStore".equals(p.get("source"))),
				"Query Store detail returns ONLY QueryStore plans (does not mix in MonDdlStorage when QS plans exist)");
		assertEquals("2", qsPrioPlans.get(0).get("planId"), "Observed qsplan:2 prioritized first before LIMIT 10");
		assertEquals("1", qsPrioPlans.get(1).get("planId"), "Observed qsplan:1 prioritized second before LIMIT 10");
		assertTrue(((String) qsPrioDet.get("ddlContext")).contains("fakt_vy_transaktion"),
				"Blank sqlTextHint auto-loaded query_sql_text from Query Store and resolved table DDL");

		// Fallback to MonDdlStorage when Query Store has NO plan for query_id 99999
		TopSqlRequest qsFbReq = new TopSqlRequest();
		qsFbReq.action      = "detail";
		qsFbReq.source      = "querystore";
		qsFbReq.dbname      = "Analytics";
		qsFbReq.statementId = "99999";
		qsFbReq.planHandle  = "0xFALLBACK_HND";
		Map<String, Object> qsFbDet = TopSqlServlet.executeStatementDetail(qsPrioDays, "SqlServerTune", qsFbReq);
		List<Map<String, Object>> qsFbPlans = (List<Map<String, Object>>) qsFbDet.get("plans");
		assertEquals(1, qsFbPlans.size(), "Query Store falls back to MonDdlStorage when query_store_plan has no plan");
		assertTrue(((String) qsFbPlans.get(0).get("planText")).contains("FallbackFromDdl"), "Fallback plan XML came from MonDdlStorage");
		qsPrioConn.closeNoThrow();
	}

	@SuppressWarnings("unchecked")
	private static void testAseMultiPlanBadgesSplittingAndShowplan()
	throws Exception
	{
		DbxConnection conn = openMemH2("tsq_ase_multiplan");
		String multiPlanXmlWithPreamble =
				"select show_cached_plan_in_xml(1673519759, 0, 0)\n"
				+ "------------------------------------------------------------------\n"
				+ "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<query>\n"
				+ "  <statementId>1673519759</statementId>\n"
				+ "  <text><![CDATA[\n"
				+ "    SQL Text: SELECT m.\"staff_id\", m.\"Namn\" FROM \"Maklare\" m WHERE m.\"xID\" = ?\n"
				+ "  ]]></text>\n"
				+ "  <plan>\n"
				+ "    <planId>12044754</planId>\n"
				+ "    <planStatus> available </planStatus>\n"
				+ "    <planSharing> notShareable </planSharing>\n"
				+ "    <execCount>100</execCount>\n"
				+ "    <maxTime>200000</maxTime>\n"
				+ "    <avgTime>50000</avgTime>\n"
				+ "    <compileParameters><parameter><name></name><number>1</number><type>INT4</type><value>101</value></parameter></compileParameters>\n"
				+ "    <execParameters><parameter><name></name><number>1</number><type>INT4</type><value>102</value></parameter></execParameters>\n"
				+ "    <opTree><Emit><VA>1</VA><IndexScan><VA>0</VA><objName>Maklare</objName></IndexScan></Emit></opTree>\n"
				+ "  </plan>\n"
				+ "  <plan>\n"
				+ "    <planId>12049999</planId>\n"
				+ "    <planStatus> available </planStatus>\n"
				+ "    <planSharing> notShareable </planSharing>\n"
				+ "    <execCount>400</execCount>\n"
				+ "    <maxTime>1800000</maxTime>\n"
				+ "    <avgTime>450000</avgTime>\n"
				+ "    <compileParameters><parameter><name></name><number>1</number><type>INT4</type><value>901</value></parameter></compileParameters>\n"
				+ "    <execParameters><parameter><name></name><number>1</number><type>INT4</type><value>902</value></parameter></execParameters>\n"
				+ "    <opTree><Emit><VA>1</VA><TableScan><VA>0</VA><objName>Maklare</objName></TableScan></Emit></opTree>\n"
				+ "  </plan>\n"
				+ "  <plan>\n"
				+ "    <planId>12050001</planId>\n"
				+ "    <planStatus> not executed </planStatus>\n"
				+ "    <planSharing> notShareable </planSharing>\n"
				+ "    <execCount>0</execCount>\n"
				+ "    <avgTime>0</avgTime>\n"
				+ "  </plan>\n"
				+ "</query>\n"
				+ "(1 row affected)\n";

		try (Statement st = conn.createStatement())
		{
			// 1. MonSqlCapStatements WITH PlanID + SsqlId + ProcName (2 plans with >2x regression + plan change)
			st.execute("CREATE TABLE \"MonSqlCapStatements\" ("
					+ "\"StartTime\" TIMESTAMP, \"EndTime\" TIMESTAMP, \"ErrorStatus\" INT, \"DBName\" VARCHAR(32),"
					+ "\"ProcName\" VARCHAR(128), \"NormJavaSqlHashCode\" BIGINT, \"SsqlId\" INT, \"PlanID\" INT,"
					+ "\"SQLText\" CLOB, \"Elapsed_ms\" BIGINT, \"CpuTime\" BIGINT, \"WaitTime\" BIGINT,"
					+ "\"LogicalReads\" BIGINT, \"PhysicalReads\" BIGINT, \"PagesModified\" BIGINT,"
					+ "\"SortCount\" BIGINT, \"WorkTables\" BIGINT, \"QueryOptimizationTime\" BIGINT, \"RowsAffected\" BIGINT)");
			// Fast plan 12044754 runs at 10:05..10:15 (avg 50ms), then stops; slow plan 12049999 starts at 10:30 (avg 450ms)
			st.execute("INSERT INTO \"MonSqlCapStatements\" VALUES ('2026-12-02 10:05:00','2026-12-02 10:05:01',0,'PML','*sq1673519759_1478182518ss*',-1291056430,1673519759,12044754,'SELECT m.\"staff_id\" FROM \"Maklare\" m WHERE m.\"xID\" = ?',50,20,30,100,0,0,0,0,0,1)");
			st.execute("INSERT INTO \"MonSqlCapStatements\" VALUES ('2026-12-02 10:10:00','2026-12-02 10:10:01',0,'PML','*sq1673519759_1478182518ss*',-1291056430,1673519759,12044754,'SELECT m.\"staff_id\" FROM \"Maklare\" m WHERE m.\"xID\" = ?',50,20,30,100,0,0,0,0,0,1)");
			st.execute("INSERT INTO \"MonSqlCapStatements\" VALUES ('2026-12-02 10:30:00','2026-12-02 10:30:01',0,'PML','*sq1673519759_1478182518ss*',-1291056430,1673519759,12049999,'SELECT m.\"staff_id\" FROM \"Maklare\" m WHERE m.\"xID\" = ?',450,150,300,5000,10,0,0,0,12,1)");
			st.execute("INSERT INTO \"MonSqlCapStatements\" VALUES ('2026-12-02 10:35:00','2026-12-02 10:35:01',0,'PML','*sq1673519759_1478182518ss*',-1291056430,1673519759,12049999,'SELECT m.\"staff_id\" FROM \"Maklare\" m WHERE m.\"xID\" = ?',450,150,300,5000,10,0,0,0,0,1)");

			// 2. CmStmntCacheDetails_diff (only 1 SSQLID row, but MonDdlStorage XML has multiple <plan> blocks, plus a 2nd SSQLID for same Hashkey)
			st.execute("CREATE TABLE \"CmStmntCacheDetails_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"DBName\" VARCHAR(32), \"ObjectName\" VARCHAR(128),"
					+ "\"Hashkey\" BIGINT, \"SSQLID\" BIGINT, \"sqltext\" CLOB, \"UseCountDiff\" BIGINT,"
					+ "\"TotalElapsedTimeDiff\" DOUBLE, \"TotalCpuTimeDiff\" DOUBLE, \"TotalLioDiff\" BIGINT, \"TotalPioDiff\" BIGINT)");
			st.execute("INSERT INTO \"CmStmntCacheDetails_diff\" VALUES ('2026-12-02 10:10:00',0,'PML','*sq1673519759_1478182518ss*',1478182518,1673519759,'SELECT m.\"staff_id\" FROM \"Maklare\" m WHERE m.\"xID\" = ?',500,95000,30000,250000,20)");
			// Zero-padded Hashkey lookup test (only numeric Hashkey 760168282 exists; MonDdlStorage has *ss0263775051_0760168282ss*)
			st.execute("INSERT INTO \"CmStmntCacheDetails_diff\" VALUES ('2026-12-02 10:15:00',0,'PML','*ss0263775051_0760168282ss*',760168282,263775051,'SELECT * FROM orders WHERE id = ?',10,500,200,1000,0)");

			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(64), \"owner\" VARCHAR(64), \"objectName\" VARCHAR(128),"
					+ "\"type\" VARCHAR(16), \"source\" VARCHAR(64), \"sampleTime\" TIMESTAMP,"
					+ "\"objectText\" CLOB, \"extraInfoText\" CLOB)");
			try (java.sql.PreparedStatement ps = conn.prepareStatement(
					"INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache','ssql',?,'SS','CmStmntCacheDetails','2026-12-02 10:35:00','',?)"))
			{
				ps.setString(1, "*sq1673519759_1478182518ss*");
				ps.setString(2, multiPlanXmlWithPreamble);
				ps.executeUpdate();

				ps.setString(1, "*ss0263775051_0760168282ss*");
				ps.setString(2, "select show_cached_plan_in_xml(263775051, 0, 0)\n----\n<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
						+ "<query><statementId>263775051</statementId><text><![CDATA[SQL Text: SELECT * FROM orders WHERE id = ?]]></text>"
						+ "<plan><planId>4968929</planId><execCount>10</execCount><avgTime>50000</avgTime><opTree><Emit><VA>0</VA></Emit></opTree></plan></query>");
				ps.executeUpdate();
			}
		}

		List<DayConnection> days = Collections.singletonList(new DayConnection("2026-12-02", conn, true));

		// A. ASE sqlcap: PlanID tracking, planChangeSupported=true, planLabel="plans", regression, planChanges, storedPlanCount
		TopSqlRequest capReq = new TopSqlRequest();
		capReq.source = "sqlcap"; capReq.includeActive = false;
		capReq.startTs = Timestamp.valueOf("2026-12-02 10:00:00");
		capReq.endTs   = Timestamp.valueOf("2026-12-02 11:00:00");
		Map<String, Object> capRes = TopSqlServlet.executeTopSql(days, "AseTune", capReq);
		assertEquals(true,    capRes.get("planChangeSupported"), "ASE sqlcap with PlanID enables planChangeSupported");
		assertEquals("plans", capRes.get("planLabel"),           "ASE sqlcap with PlanID uses planLabel='plans'");
		assertTrue(((List<String>) capRes.get("supportedAngles")).contains("planchange"), "ASE sqlcap includes planchange angle");
		List<Map<String, Object>> capStmts = (List<Map<String, Object>>) capRes.get("statements");
		assertEquals(1, capStmts.size(), "ASE sqlcap returns 1 grouped statement");
		Map<String, Object> capRow = capStmts.get(0);
		assertEquals(2,    capRow.get("planCount"),        "ASE sqlcap observed 2 distinct PlanIDs");
		assertEquals(true, capRow.get("hasMultiplePlans"), "ASE sqlcap hasMultiplePlans=true");
		assertEquals(true, capRow.get("planRegressed"),    "ASE sqlcap flags 9x latency regression between PlanIDs");
		assertEquals(3,    capRow.get("storedPlanCount"),  "ASE sqlcap enriched storedPlanCount=3 from MonDdlStorage");
		List<Map<String, Object>> capPlanChanges = (List<Map<String, Object>>) capRow.get("planChanges");
		assertEquals(1, capPlanChanges.size(), "ASE sqlcap detected 1 plan change (12044754 -> 12049999)");
		assertEquals("12044754", capPlanChanges.get(0).get("fromPlan"), "ASE planChange fromPlan=12044754");
		assertEquals("12049999", capPlanChanges.get(0).get("toPlan"),   "ASE planChange toPlan=12049999");
		assertEquals(true,       capPlanChanges.get(0).get("slower"),   "ASE planChange slower=true");

		// Plan Samples: per-plan series, and the detail's executions carry the same plan ids as the list (so the chart can colour them)
		assertPlanSeries(capRow, "ASE sqlcap");
		TopSqlRequest capDetReq = new TopSqlRequest();
		capDetReq.action      = "detail";
		capDetReq.source      = "sqlcap";
		capDetReq.startTs     = capReq.startTs;
		capDetReq.endTs       = capReq.endTs;
		capDetReq.dbname      = (String) capRow.get("dbname");
		capDetReq.statementId = (String) capRow.get("statementId");
		Map<String, Object> capDet = TopSqlServlet.executeStatementDetail(days, "AseTune", capDetReq);
		List<Object[]> capExecs = (List<Object[]>) capDet.get("executions");
		Set<String> obsPlanIds = new HashSet<>();
		for (Map<String, Object> p : (List<Map<String, Object>>) capRow.get("plans"))
			obsPlanIds.add(String.valueOf(p.get("planId")));
		Set<String> execPlanIds = new HashSet<>();
		long capExecCount = 0;
		if (capExecs != null)
			for (Object[] e : capExecs) { execPlanIds.add((String) e[4]); capExecCount++; }
		assertEquals(((Number) capRow.get("execs")).longValue(), capExecCount, "ASE sqlcap detail: one execution per captured row");
		assertEquals(obsPlanIds, execPlanIds, "ASE sqlcap detail: execution plan ids = the list's plan ids");

		// B. ASE cache: storedPlanCount enrichment even when only 1 SSQLID exists
		TopSqlRequest cacheReq = new TopSqlRequest();
		cacheReq.source = "cache"; cacheReq.includeActive = false;
		cacheReq.startTs = Timestamp.valueOf("2026-12-02 10:00:00");
		cacheReq.endTs   = Timestamp.valueOf("2026-12-02 11:00:00");
		Map<String, Object> cacheRes = TopSqlServlet.executeTopSql(days, "AseTune", cacheReq);
		assertEquals(false,           cacheRes.get("planChangeSupported"), "ASE cache keeps planChangeSupported=false");
		assertEquals("cached copies", cacheRes.get("planLabel"),           "ASE cache keeps planLabel='cached copies'");
		List<Map<String, Object>> cacheStmts = (List<Map<String, Object>>) cacheRes.get("statements");
		Map<String, Object> cacheRow1 = cacheStmts.stream().filter(s -> "1478182518".equals(s.get("statementId"))).findFirst().orElseThrow();
		assertEquals(3, cacheRow1.get("storedPlanCount"), "ASE cache enriched storedPlanCount=3 from MonDdlStorage");

		// C. ASE detail: preamble stripped, multi-<plan> split (skips unexecuted plan without <opTree>), sorted worst total time first, per-plan planParams
		TopSqlRequest detReq = new TopSqlRequest();
		detReq.action      = "detail";
		detReq.source      = "sqlcap";
		detReq.dbname      = "PML";
		detReq.statementId = "-1291056430";
		detReq.planHandle  = "*sq1673519759_1478182518ss*";
		detReq.startTs     = Timestamp.valueOf("2026-12-02 10:00:00");
		detReq.endTs       = Timestamp.valueOf("2026-12-02 11:00:00");
		Map<String, Object> det = TopSqlServlet.executeStatementDetail(days, "AseTune", detReq);
		List<Map<String, Object>> detPlans = (List<Map<String, Object>>) det.get("plans");
		assertEquals(2, detPlans.size(), "ASE detail splits 2 usable <plan> blocks (skips unexecuted plan without <opTree>)");
		assertEquals("12049999",        detPlans.get(0).get("planId"),  "ASE detail Plan 1 is worst total time (12049999: 400 * 450ms)");
		assertEquals("planId=12049999", detPlans.get(0).get("planKey"), "ASE detail Plan 1 planKey");
		assertEquals(400L,              detPlans.get(0).get("execCount"), "ASE detail Plan 1 execCount=400");
		assertNear(450.0, ((Number) detPlans.get(0).get("avgTimeMs")).doubleValue(), 0.1, "ASE detail Plan 1 avgTimeMs=450");
		assertTrue(((String) detPlans.get(0).get("planText")).startsWith("<?xml"), "ASE detail Plan 1 XML preamble stripped");
		assertTrue(!((String) detPlans.get(0).get("planText")).contains("12044754"), "ASE detail Plan 1 contains only Plan 1 XML");
		assertEquals("12044754",        detPlans.get(1).get("planId"),  "ASE detail Plan 2 is 12044754");
		assertTrue(!((String) detPlans.get(1).get("planText")).contains("12049999"), "ASE detail Plan 2 contains only Plan 2 XML");
		List<Map<String, Object>> p1Params = (List<Map<String, Object>>) detPlans.get(0).get("planParams");
		List<Map<String, Object>> p2Params = (List<Map<String, Object>>) detPlans.get(1).get("planParams");
		assertEquals("901", p1Params.get(0).get("compile"), "ASE detail Plan 1 has its own compile parameter (901)");
		assertEquals("101", p2Params.get(0).get("compile"), "ASE detail Plan 2 has its own compile parameter (101)");

		// D. ASE cache detail lookup by numeric Hashkey alone (10-digit zero-padded matching)
		TopSqlRequest padReq = new TopSqlRequest();
		padReq.action      = "detail";
		padReq.source      = "cache";
		padReq.dbname      = "PML";
		padReq.statementId = "760168282";
		padReq.planHandle  = ""; // empty -> must match *ss0263775051_0760168282ss* via 10-digit padded Hashkey!
		Map<String, Object> padDet = TopSqlServlet.executeStatementDetail(days, "AseTune", padReq);
		List<Map<String, Object>> padPlans = (List<Map<String, Object>>) padDet.get("plans");
		assertEquals(1, padPlans.size(), "ASE cache numeric Hashkey matches zero-padded *ss..._0760168282ss* in MonDdlStorage");
		assertEquals("4968929", padPlans.get(0).get("planId"), "Zero-padded Hashkey match extracted planId=4968929");

		// E. ShowplanAseServlet preamble XML detection, embedded CDATA SQL extraction, and selectedPlanId forwarding
		String html = ShowplanAseServlet.createShowplanOutput(multiPlanXmlWithPreamble, null, "Adaptive Server Enterprise", null, "PROD_A2_ASE", "PML", null, null, null, "12049999");
		assertTrue(html.contains("/(?:<\\?xml\\b|<query(?:\\s|>))/i.test(plan)"), "ShowplanAseServlet uses preamble-tolerant XML regex");
		assertTrue(html.contains("SELECT m.\\\"staff_id\\\""), "ShowplanAseServlet extracted SQL text from XML CDATA when sql param was null");
		assertTrue(html.contains("selectedPlanId: '12049999'"), "ShowplanAseServlet forwards selectedPlanId to showAseShowplanDialog");

		conn.closeNoThrow();
	}

	/**
	 * Verifies Sybase ASE Table Information rendering (qs-tableinfo HTML table) and LLM DDL
	 * transformation (CREATE TABLE + CREATE INDEX -- size) across all real-world ASE edge cases:
	 *   1. Full tables + GB unit + index sharing the table name (scrapeIndexInfo NPE guard)
	 *   2. Missing CmObjectActivity_diff (must NOT discard table info)
	 *   3. Empty CmSummary_abs / asePageSize <= 0 (must NOT throw / by zero)
	 *   4. Untrimmed CHAR(2) type = 'U '
	 *   5. Cross-DB statement dbname != MonDdlStorage.dbname (must NOT hide HTML tbody rows)
	 *   6. Missing/failed sp_spaceused extraInfoText (sp_help-only fallback still transforms DDL + HTML)
	 *   7. ASE XML plan <objName> table extraction (ignoring Worktable1)
	 *   8. Mismatched 2-part owner prefix retried via exact MonDdlStorage dbname.owner.objectName
	 */
	@SuppressWarnings("unchecked")
	private static void testAseTableInformationAndDdlTransform() throws Exception
	{
		String spHelpOrders = ""
				+ " Name   Owner Object_type Object_status Create_date        \n"
				+ " ------ ----- ----------- ------------- -------------------\n"
				+ " Orders dbo   user table  -- none --    Jan  1 2025 12:00AM\n"
				+ "\n"
				+ " Column_name Type     Length Prec Scale Nulls Identity Base_type\n"
				+ " ----------- -------- ------ ---- ----- ----- -------- ---------\n"
				+ " id          int           4 NULL NULL      0        1 NULL     \n"
				+ " cust_id     int           4 NULL NULL      0        0 NULL     \n"
				+ " status      varchar      20 NULL NULL      1        0 NULL     \n"
				+ "\n"
				+ "Object has the following indexes\n"
				+ " \n"
				+ " index_name     index_keys index_description    index_max_rows_per_page index_fillfactor index_reservepagegap index_created       index_local  plldegree disabled\n"
				+ " -------------- ---------- -------------------- ----------------------- ---------------- -------------------- ------------------- ------------ --------- --------\n"
				+ " Orders         id         nonclustered, unique                       0                0                    0 Jan  1 2025 12:00AM Global Index         0        0\n"
				+ " ix_orders_cust cust_id    nonclustered                               0                0                    0 Jan  1 2025 12:00AM Global Index         0        0\n"
				+ " index_ptn_name   index_ptn_seg index_ptn_comp    \n"
				+ " ---------------- ------------- ------------------\n"
				+ " Orders_1001      default       inherit from index\n"
				+ " ix_orders_cust_2 default       inherit from index\n"
				+ "No defined keys for this object.\n"
				+ " name       type       partition_type partitions partition_keys\n"
				+ " ---------- ---------- -------------- ---------- --------------\n"
				+ " dbo.Orders base table roundrobin              1 NULL          \n"
				+ " \n"
				+ " partition_name partition_id compression_level pages row_count segment create_date        \n"
				+ " -------------- ------------ ----------------- ----- --------- ------- -------------------\n"
				+ " Orders_1001            1001 none               1600     66932 default Jan  1 2025 12:00AM\n"
				+ "Lock scheme Datarows\n";

		String spSpaceusedOrders = ""
				+ " index_name     size    reserved unused\n"
				+ " -------------- ------- -------- ------\n"
				+ " Orders         2048 KB 2304 KB  256 KB\n"
				+ " ix_orders_cust 1 GB    1050 MB  26 MB \n"
				+ " name   rowtotal reserved data     index_size unused\n"
				+ " ------ -------- -------- -------- ---------- ------\n"
				+ " Orders 66932    36084 KB 26776 KB 8760 KB    532 KB\n";

		String ddlMonDdl = "CREATE TABLE \"MonDdlStorage\" ("
				+ "\"dbname\" VARCHAR(64), \"owner\" VARCHAR(64), \"objectName\" VARCHAR(255), \"type\" VARCHAR(20), "
				+ "\"crdate\" TIMESTAMP, \"sampleTime\" TIMESTAMP, \"source\" VARCHAR(64), \"dependParent\" VARCHAR(64), "
				+ "\"dependLevel\" INT, \"dependList\" VARCHAR(1500), \"objectText\" CLOB, \"dependsText\" CLOB, "
				+ "\"optdiagText\" CLOB, \"extraInfoText\" CLOB)";

		// Case 1: Full tables + GB unit + index named same as table ('Orders')
		DbxConnection c1 = openMemH2("tsq_ase_ti_full");
		try (Statement st = c1.createStatement())
		{
			st.execute(ddlMonDdl);
			st.execute("CREATE TABLE \"CmSummary_abs\" (\"asePageSize\" INT)");
			st.execute("INSERT INTO \"CmSummary_abs\" VALUES (16384)");
			st.execute("CREATE TABLE \"CmObjectActivity_diff\" ("
					+ "\"DBName\" VARCHAR(64), \"ObjectName\" VARCHAR(255), \"IndexName\" VARCHAR(255), \"IndexID\" INT, "
					+ "\"ObjectCacheDate\" TIMESTAMP, \"RowsInsUpdDel\" BIGINT, \"RowsInserted\" BIGINT, \"RowsUpdated\" BIGINT, "
					+ "\"RowsDeleted\" BIGINT, \"OptSelectCount\" BIGINT, \"UsedCount\" BIGINT, \"Operations\" BIGINT, "
					+ "\"Scans\" BIGINT, \"LogicalReads\" BIGINT, \"PhysicalReads\" BIGINT, \"APFReads\" BIGINT)");
			st.execute("CREATE TABLE \"CmObjectActivity_abs\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"DBName\" VARCHAR(64), \"ObjectName\" VARCHAR(255), \"IndexName\" VARCHAR(255), "
					+ "\"RowsInsUpdDel\" BIGINT, \"RowsInserted\" BIGINT, \"RowsUpdated\" BIGINT, \"RowsDeleted\" BIGINT, "
					+ "\"OptSelectCount\" BIGINT, \"UsedCount\" BIGINT, \"Operations\" BIGINT, \"Scans\" BIGINT, "
					+ "\"LogicalReads\" BIGINT, \"PhysicalReads\" BIGINT, \"APFReads\" BIGINT)");
			try (java.sql.PreparedStatement ps = c1.prepareStatement(
					"INSERT INTO \"MonDdlStorage\" VALUES ('PML', 'dbo', 'Orders', 'U', '2025-01-01 00:00:00', '2026-12-02 10:00:00', 'DDL', '', 0, '', ?, '', '', ?)"))
			{
				ps.setString(1, spHelpOrders);
				ps.setString(2, spSpaceusedOrders);
				ps.executeUpdate();
			}
		}
		List<DayConnection> days1 = Collections.singletonList(new DayConnection("2026-12-02", c1, true));
		TopSqlRequest r1 = new TopSqlRequest();
		r1.action = "detail"; r1.dbname = "PML"; r1.sqlTextHint = "SELECT * FROM dbo.Orders WHERE cust_id = 42";
		Map<String, Object> d1 = TopSqlServlet.executeStatementDetail(days1, "AseTune", r1);
		String ddl1  = (String) d1.get("ddlContext");
		String html1 = (String) d1.get("tableInfoHtml");
		assertTrue(html1.contains("<table class='qs-tableinfo'>"), "ASE Case 1: renders HTML qs-tableinfo table");
		assertTrue(html1.contains("<td>Orders</td>") && html1.contains("<td>ix_orders_cust</td>"), "ASE Case 1: HTML contains table & index rows");
		assertTrue(!html1.contains("<pre class='tsq-sql-box'"), "ASE Case 1: no raw <pre> fallback");
		assertTrue(ddl1.contains("Table: PML.dbo.Orders (rows=66932, size=34.7 MB, indexCount=2)"), "ASE Case 1: LLM DDL header has rows/size/indexCount");
		assertTrue(ddl1.contains("CREATE TABLE PML.dbo.Orders ("), "ASE Case 1: LLM DDL transformed sp_help to CREATE TABLE");
		assertTrue(ddl1.contains("CREATE UNIQUE NONCLUSTERED INDEX Orders ON Orders (id) -- 2 MB"), "ASE Case 1: index named same as table parsed without NPE and includes size");
		assertTrue(ddl1.contains("CREATE NONCLUSTERED INDEX ix_orders_cust ON Orders (cust_id) -- 1024 MB"), "ASE Case 1: GB unit converted to 1024 MB in LLM DDL");
		assertTrue(!ddl1.contains("Object_status"), "ASE Case 1: raw sp_help padding is not in LLM DDL");

		// Case 5 (same DB): Cross-DB statement dbname='OtherDb' must still show HTML tbody rows + DDL
		TopSqlRequest r5 = new TopSqlRequest();
		r5.action = "detail"; r5.dbname = "OtherDb"; r5.sqlTextHint = "SELECT * FROM Orders WHERE id = 1";
		Map<String, Object> d5 = TopSqlServlet.executeStatementDetail(days1, "AseTune", r5);
		assertTrue(((String) d5.get("tableInfoHtml")).contains("<td>Orders</td>"), "ASE Case 5: cross-DB statement keeps HTML table rows (not filtered empty)");
		assertTrue(((String) d5.get("ddlContext")).contains("CREATE TABLE PML.dbo.Orders ("), "ASE Case 5: cross-DB statement keeps transformed DDL");

		// Case 8 (same DB): 2-part 'PML.Orders' (mismatched owner) retries exact MonDdlStorage name
		TopSqlRequest r8 = new TopSqlRequest();
		r8.action = "detail"; r8.dbname = "OtherDb"; r8.sqlTextHint = "SELECT * FROM PML.Orders WHERE id = 1";
		Map<String, Object> d8 = TopSqlServlet.executeStatementDetail(days1, "AseTune", r8);
		assertTrue(((String) d8.get("tableInfoHtml")).contains("<table class='qs-tableinfo'>") && !((String) d8.get("tableInfoHtml")).contains("<pre class='tsq-sql-box'"),
				"ASE Case 8: 2-part db.table retries exact MonDdlStorage name and renders HTML table");
		assertTrue(((String) d8.get("ddlContext")).contains("CREATE TABLE PML.dbo.Orders ("), "ASE Case 8: 2-part db.table transforms DDL");

		// Case 7 (same DB): ASE XML plan <objName> extracts Orders (ignores Worktable1) when sqlTextHint is blank
		try (Statement st = c1.createStatement())
		{
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache', 'dbo', '*ss0000000001_0000000777ss*', 'SS', '2026-12-02 10:00:00', '2026-12-02 10:00:00', 'SC', '', 0, '', "
					+ "'<?xml version=\"1.0\"?><query><plan><planId>77</planId><opTree><IndexScan><objName>Orders</objName></IndexScan><WorkTable><objName>Worktable1</objName></WorkTable></opTree></plan></query>', '', '', '')");
		}
		TopSqlRequest r7 = new TopSqlRequest();
		r7.action = "detail"; r7.source = "cache"; r7.dbname = "PML"; r7.statementId = "777"; r7.planHandle = "*ss0000000001_0000000777ss*"; r7.sqlTextHint = "";
		Map<String, Object> d7 = TopSqlServlet.executeStatementDetail(days1, "AseTune", r7);
		List<String> parsed7 = (List<String>) d7.get("parsedTables");
		assertTrue(parsed7.contains("Orders") && !parsed7.contains("Worktable1"), "ASE Case 7: extracts <objName>Orders</objName> and skips Worktable1");
		assertTrue(((String) d7.get("tableInfoHtml")).contains("<table class='qs-tableinfo'>"), "ASE Case 7: XML-extracted table renders HTML table");
		assertTrue(((String) d7.get("ddlContext")).contains("CREATE TABLE PML.dbo.Orders ("), "ASE Case 7: XML-extracted table transforms DDL");
		c1.closeNoThrow();

		// Case 2 + 3 + 4 combined: Missing CmObjectActivity_diff, EMPTY CmSummary_abs (0 rows), untrimmed type='U '
		DbxConnection c2 = openMemH2("tsq_ase_ti_no_oa_empty_sum");
		try (Statement st = c2.createStatement())
		{
			st.execute(ddlMonDdl);
			st.execute("CREATE TABLE \"CmSummary_abs\" (\"asePageSize\" INT)"); // exists but 0 rows -> -1/1024 was 0 (/ by zero)!
			// Intentionally NO CmObjectActivity_diff and NO CmObjectActivity_abs!
			try (java.sql.PreparedStatement ps = c2.prepareStatement(
					"INSERT INTO \"MonDdlStorage\" VALUES ('PML', 'dbo', 'Orders', 'U ', '2025-01-01 00:00:00', '2026-12-02 10:00:00', 'DDL', '', 0, '', ?, '', '', ?)"))
			{
				ps.setString(1, spHelpOrders);
				ps.setString(2, spSpaceusedOrders);
				ps.executeUpdate();
			}
		}
		TopSqlRequest r2 = new TopSqlRequest();
		r2.action = "detail"; r2.dbname = "PML"; r2.sqlTextHint = "SELECT * FROM Orders";
		Map<String, Object> d2 = TopSqlServlet.executeStatementDetail(Collections.singletonList(new DayConnection("2026-12-02", c2, true)), "AseTune", r2);
		String ddl2  = (String) d2.get("ddlContext");
		String html2 = (String) d2.get("tableInfoHtml");
		assertTrue(html2.contains("<table class='qs-tableinfo'>") && html2.contains("<td>Orders</td>") && !html2.contains("<pre class='tsq-sql-box'"),
				"ASE Cases 2/3/4: renders HTML table without CmObjectActivity_diff, with empty CmSummary_abs, and with type='U '");
		assertTrue(ddl2.contains("CREATE TABLE PML.dbo.Orders (") && ddl2.contains("-- 2 MB") && ddl2.contains("-- 1024 MB"),
				"ASE Cases 2/3/4: transforms DDL with table/index sizes cleanly");
		c2.closeNoThrow();

		// Case 6: Missing/failed sp_spaceused extraInfoText, valid sp_help objectText
		DbxConnection c6 = openMemH2("tsq_ase_ti_no_spaceused");
		try (Statement st = c6.createStatement())
		{
			st.execute(ddlMonDdl);
			st.execute("CREATE TABLE \"CmSummary_abs\" (\"asePageSize\" INT)");
			st.execute("INSERT INTO \"CmSummary_abs\" VALUES (16384)");
			try (java.sql.PreparedStatement ps = c6.prepareStatement(
					"INSERT INTO \"MonDdlStorage\" VALUES ('PML', 'dbo', 'Orders', 'U', '2025-01-01 00:00:00', '2026-12-02 10:00:00', 'DDL', '', 0, '', ?, '', '', 'sp_spaceused: failed: Msg 123')"))
			{
				ps.setString(1, spHelpOrders);
				ps.executeUpdate();
			}
		}
		TopSqlRequest r6 = new TopSqlRequest();
		r6.action = "detail"; r6.dbname = "PML"; r6.sqlTextHint = "SELECT * FROM Orders";
		Map<String, Object> d6 = TopSqlServlet.executeStatementDetail(Collections.singletonList(new DayConnection("2026-12-02", c6, true)), "AseTune", r6);
		String ddl6  = (String) d6.get("ddlContext");
		String html6 = (String) d6.get("tableInfoHtml");
		assertTrue(html6.contains("<table class='qs-tableinfo'>") && html6.contains("<td>Orders</td>") && !html6.contains("<pre class='tsq-sql-box'"),
				"ASE Case 6: sp_help-only table still renders HTML qs-tableinfo table (no raw <pre> dump)");
		assertTrue(ddl6.contains("CREATE TABLE PML.dbo.Orders (") && ddl6.contains("CREATE UNIQUE NONCLUSTERED INDEX Orders ON Orders (id)") && ddl6.contains("rows=66932"),
				"ASE Case 6: sp_help-only table transforms to CREATE TABLE + CREATE INDEX DDL with partition row_count");
		c6.closeNoThrow();
	}

	/** cloudPlans: GCP samples of one statement grouped by plan shape, not available / too old, cached per window */
	@SuppressWarnings("unchecked")
	private static void testCloudPlansByShape() throws Exception
	{
		String seqPlan = "{ \"Plan\": { \"Node Type\": \"Seq Scan\", \"Relation Name\": \"orders\", \"Alias\": \"orders\", \"Total Cost\": %s } }";
		String idxPlan = "{ \"Plan\": { \"Node Type\": \"Index Scan\", \"Index Name\": \"orders_pk\", \"Relation Name\": \"orders\", \"Alias\": \"orders\", \"Total Cost\": 8 } }";
		java.time.Instant t0 = java.time.Instant.now().minusSeconds(1800);
		final java.util.List<com.dbxtune.cloud.CloudQueryPlan> samples = new java.util.ArrayList<>();
		samples.add(new com.dbxtune.cloud.CloudQueryPlan("", "17133562519100947475", "select", String.format(seqPlan, "100"), "GcpQueryInsights", "t1", t0,                    40.0));
		samples.add(new com.dbxtune.cloud.CloudQueryPlan("", "17133562519100947475", "select", idxPlan,                         "GcpQueryInsights", "t2", t0.plusSeconds(600),    2.0));
		samples.add(new com.dbxtune.cloud.CloudQueryPlan("", "17133562519100947475", "select", String.format(seqPlan, "900"), "GcpQueryInsights", "t3", t0.plusSeconds(1200), 60.0));
		final int[] calls = { 0 };
		final String[] gotQid = { null };
		final String[] gotSql = { null, null };

		com.dbxtune.cloud.CloudQueryPlanProvider stub = new com.dbxtune.cloud.CloudQueryPlanProvider()
		{
			@Override public String  getSourceName() { return "GcpQueryInsights"; }
			@Override public boolean isAvailable()   { return true; }
			@Override public java.util.List<com.dbxtune.cloud.CloudQueryPlan> fetchRecentPlans(java.time.Instant since, java.time.Instant until) { return new java.util.ArrayList<>(); }
			@Override public java.time.Duration getRetention() { return java.time.Duration.ofDays(30); }
			@Override public java.util.List<String> findQueryIdsBySql(String sqlText, String dbname, java.time.Instant since, java.time.Instant until)
			{
				gotSql[0] = sqlText;
				gotSql[1] = dbname;
				return sqlText.contains("orders") ? java.util.Arrays.asList("17133562519100947475") : new java.util.ArrayList<>();
			}
			@Override public java.util.List<com.dbxtune.cloud.CloudQueryPlan> fetchPlansForQueryId(String qid, java.time.Instant since, java.time.Instant until, int max)
			{
				calls[0]++;
				gotQid[0] = qid;
				return samples;
			}
		};

		Timestamp start = new Timestamp(System.currentTimeMillis() - 3600_000L);
		Timestamp end   = new Timestamp(System.currentTimeMillis());
		String sql = "select * from orders where id = $1";
		Map<String, Object> res = TopSqlServlet.executeCloudPlans(stub, "-1313181554608604141", sql, "postgres", start, end);
		assertEquals(true, res.get("available"), "cloudPlans available");
		assertEquals(sql,        gotSql[0], "cloudPlans: the cloud id is looked up by the SQL text");
		assertEquals("postgres", gotSql[1], "cloudPlans: ... and the database");
		assertEquals("17133562519100947475", gotQid[0], "cloudPlans: samples fetched by the cloud's own id, not the pg queryid");
		assertEquals(java.util.Arrays.asList("17133562519100947475"), res.get("cloudQueryIds"), "cloudPlans: the cloud id is returned");
		java.util.List<Map<String, Object>> plans = (java.util.List<Map<String, Object>>) res.get("plans");
		java.util.List<Map<String, Object>> execs = (java.util.List<Map<String, Object>>) res.get("executions");
		assertEquals(2, plans.size(), "cloudPlans: 2 shapes (2 seq scans with other costs = 1 shape)");
		assertEquals(3, execs.size(), "cloudPlans: 3 executions");
		Map<String, Object> seq = plans.get(0);
		assertEquals(2, seq.get("samples"), "cloudPlans: seq scan shape has 2 samples");
		assertNear(50.0, (Double) seq.get("avgMs"), 0.001, "cloudPlans: seq scan avg ms");
		assertTrue(((String) seq.get("planText")).contains("900"), "cloudPlans: plan text of the latest sample");
		assertEquals("pgshape:" + seq.get("shapeHash"), execs.get(2).get("planId"), "cloudPlans: execution planId = pgshape:<hash>");

		TopSqlServlet.executeCloudPlans(stub, "-1313181554608604141", sql, "postgres", start, end);
		assertEquals(1, calls[0], "cloudPlans: same window served from the cache");


		Map<String, Object> notFound = TopSqlServlet.executeCloudPlans(stub, "77", "select 1", "postgres", start, end);
		assertEquals(true, notFound.get("available"), "cloudPlans: not found is still an answer");
		assertEquals(0, ((java.util.List<?>) notFound.get("cloudQueryIds")).size(), "cloudPlans: not found -> no cloud id");
		assertEquals(1, calls[0], "cloudPlans: not found -> no trace call");

		Map<String, Object> noSql = TopSqlServlet.executeCloudPlans(stub, "78", "", "postgres", start, end);
		assertEquals(false, noSql.get("available"), "cloudPlans: no SQL text -> not available");

		Map<String, Object> old = TopSqlServlet.executeCloudPlans(stub, "42", sql, "", new Timestamp(System.currentTimeMillis() - 60L * 86400_000L), new Timestamp(System.currentTimeMillis() - 40L * 86400_000L));
		assertEquals(false, old.get("available"), "cloudPlans: older than the retention -> not available");
		assertEquals(1, calls[0], "cloudPlans: no call for a window older than the retention");

		Map<String, Object> none = TopSqlServlet.executeCloudPlans(null, "42", sql, "", start, end);
		assertEquals(false, none.get("available"), "cloudPlans: no provider -> not available");
		Map<String, Object> bad = TopSqlServlet.executeCloudPlans(stub, "0x1234", sql, "", start, end);
		assertEquals(false, bad.get("available"), "cloudPlans: non-numeric id -> not available");

		// cloudPlanSample: one sample by its trace id, with its own plan text
		Map<String, Object> s1 = TopSqlServlet.executeCloudPlanSample(stub, "-1313181554608604141", sql, "postgres", start, end, "t1");
		assertEquals(true, s1.get("available"), "cloudPlanSample t1 available");
		assertTrue(((String) s1.get("planText")).contains("100"), "cloudPlanSample: the sample's own plan text (not the latest of its shape)");
		assertNear(40.0, (Double) s1.get("elapsedMs"), 0.001, "cloudPlanSample: elapsed ms");
		assertEquals("17133562519100947475", s1.get("cloudQueryId"), "cloudPlanSample: the GCP Query ID");
		assertEquals(seq.get("shapeHash"), s1.get("shapeHash"), "cloudPlanSample: shape hash of the sample");
		assertEquals(t0.toEpochMilli(), s1.get("capturedAt"), "cloudPlanSample: captured at");
		assertEquals(1, calls[0], "cloudPlanSample: served from the samples cache (no cloud call)");

		TopSqlServlet.CLOUD_SAMPLES_CACHE.clear(); // pushed out of the samples cache, while the cloudPlans answer is still cached
		Map<String, Object> s2 = TopSqlServlet.executeCloudPlanSample(stub, "-1313181554608604141", sql, "postgres", start, end, "t2");
		assertEquals(true, s2.get("available"), "cloudPlanSample: not cached -> fetched again");
		assertTrue(((String) s2.get("planText")).contains("orders_pk"), "cloudPlanSample t2: index scan plan");
		assertEquals(2, calls[0], "cloudPlanSample: not cached -> one cloud call (the cached cloudPlans answer is bypassed)");

		Map<String, Object> sX = TopSqlServlet.executeCloudPlanSample(stub, "-1313181554608604141", sql, "postgres", start, end, "tX");
		assertEquals(false, sX.get("available"), "cloudPlanSample: unknown trace id -> not available");
		assertTrue(String.valueOf(sX.get("reason")).contains("tX"), "cloudPlanSample: unknown trace id -> says which");
		Map<String, Object> sE = TopSqlServlet.executeCloudPlanSample(stub, "-1313181554608604141", sql, "postgres", start, end, "");
		assertEquals(false, sE.get("available"), "cloudPlanSample: no trace id -> not available");
		int callsBefore = calls[0];
		Map<String, Object> sN = TopSqlServlet.executeCloudPlanSample(null, "-1313181554608604141", sql, "postgres", start, end, "t9");
		assertEquals(false, sN.get("available"), "cloudPlanSample: no provider -> not available");
		assertEquals(callsBefore, calls[0], "cloudPlanSample: no provider -> no call");
	}

	/** The 'cond' figure conditions: parsing, total / avg, an unrecorded metric, the shares stay of all statements */
	@SuppressWarnings("unchecked")
	private static void testFigureConds() throws Exception
	{
		// parsing
		assertTrue(TopSqlServlet.FigureCond.parse("avg.elapsed>50") != null, "cond: avg.elapsed>50 parses");
		assertEquals("total.lio>1000000", String.valueOf(TopSqlServlet.FigureCond.parse(" TOTAL.lio > 1000000 ")), "cond: toString round trip (case, blanks)");
		assertEquals("avg.elapsed<0.5", String.valueOf(TopSqlServlet.FigureCond.parse("avg.elapsed<0.5")), "cond: decimals kept");
		assertTrue(TopSqlServlet.FigureCond.parse("avg.execs>1")    == null, "cond: avg of execs is refused");
		assertTrue(TopSqlServlet.FigureCond.parse("avg.rows>1")     == null, "cond: avg of rows is refused");
		assertTrue(TopSqlServlet.FigureCond.parse("max.elapsed>1")  == null, "cond: unknown aggregate refused");
		assertTrue(TopSqlServlet.FigureCond.parse("total.bogus>1")  == null, "cond: unknown metric refused");
		assertTrue(TopSqlServlet.FigureCond.parse("total.lio>abc")  == null, "cond: not a number refused");
		assertTrue(TopSqlServlet.FigureCond.parse("total.lio=5")    == null, "cond: '=' refused");
		assertTrue(TopSqlServlet.FigureCond.parse("")               == null, "cond: empty refused");

		DbxConnection c = openMemH2("tsq_pg_conds");
		try (Statement st = c.createStatement())
		{
			st.execute("CREATE TABLE \"CmPgStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"datname\" VARCHAR(32), \"usename\" VARCHAR(32), \"queryid\" BIGINT,"
					+ "\"calls\" BIGINT, \"total_exec_time\" DOUBLE, \"total_plan_time\" DOUBLE, \"plans\" BIGINT, \"rows\" BIGINT,"
					+ "\"shared_blks_hit\" BIGINT, \"shared_blks_read\" BIGINT, \"CmSampleMs\" INT)");
			// 111: 15 execs, 600 ms (avg 40), lio 200, rows 15;  222: 3 execs, 300 ms (avg 100), lio 100, rows 3;  333: 2 execs, 20 ms (avg 10), lio 100, rows 2
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', 'app',   111, 10, 100, 0, 0, 10, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', 'batch', 111,  5, 500, 0, 0,  5, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', 'batch', 222,  3, 300, 0, 0,  3, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', NULL,    333,  2,  20, 0, 0,  2, 100, 0, 30000)");
		}
		List<DayConnection> days = Collections.singletonList(new DayConnection("2026-12-01", c, true));
		java.util.function.Function<String, TopSqlRequest> req = conds -> {
			TopSqlRequest r = new TopSqlRequest();
			r.includeActive = false; r.newRowsMode = "all";
			r.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); r.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
			for (String x : conds.split(","))
				if (! x.isEmpty())
					r.conds.add(TopSqlServlet.FigureCond.parse(x));
			return r;
		};
		java.util.function.Function<TopSqlRequest, Map<String, Map<String, Object>>> byId = r -> {
			try
			{
				Map<String, Map<String, Object>> m = new java.util.TreeMap<>();
				for (Map<String, Object> st : (List<Map<String, Object>>) TopSqlServlet.executeTopSql(days, "PostgresTune", r).get("statements"))
					m.put((String) st.get("statementId"), st);
				return m;
			}
			catch (Exception ex) { throw new RuntimeException(ex); }
		};

		Map<String, Map<String, Object>> m0 = byId.apply(req.apply(""));
		assertEquals("[111, 222, 333]", m0.keySet().toString(), "cond: none -> all 3");

		Map<String, Map<String, Object>> m1 = byId.apply(req.apply("avg.elapsed>50"));
		assertEquals("[222]", m1.keySet().toString(), "cond: avg.elapsed>50 -> 222 (avg 100 ms)");
		assertNear(((Number) m0.get("222").get("maxSharePct")).doubleValue(), ((Number) m1.get("222").get("maxSharePct")).doubleValue(), 0.001, "cond: the share stays of all statements");

		assertEquals("[111, 222]", byId.apply(req.apply("total.execs>2")).keySet().toString(),              "cond: total.execs>2 -> 111, 222");
		assertEquals("[222, 333]", byId.apply(req.apply("total.lio<150")).keySet().toString(),              "cond: total.lio<150 -> 222, 333");
		assertEquals("[222, 333]", byId.apply(req.apply("avg.elapsed>5,total.execs<10")).keySet().toString(), "cond: two conditions (AND) -> 222, 333");
		assertEquals("[111]",      byId.apply(req.apply("total.rows>4")).keySet().toString(),               "cond: total.rows>4 -> 111");
		assertEquals("[111, 222]", byId.apply(req.apply("total.elapsed>100")).keySet().toString(),          "cond: total.elapsed>100 -> 111 (600), 222 (300)");
		assertEquals("[]",         byId.apply(req.apply("avg.elapsed>1000")).keySet().toString(),           "cond: nothing passes -> empty");

		// a metric this source does not record (pg_stat_statements: no CPU) is not used, and listed
		TopSqlRequest ru = req.apply("avg.cpu>1,total.execs>2");
		Map<String, Object> resU = TopSqlServlet.executeTopSql(days, "PostgresTune", ru);
		assertEquals("[avg.cpu>1]", String.valueOf(resU.get("condUnused")), "cond: avg.cpu on Postgres -> condUnused");
		assertEquals("[avg.cpu>1, total.execs>2]", String.valueOf(resU.get("conds")), "cond: the conditions are echoed");
		assertEquals(2, ((List<?>) resU.get("statements")).size(), "cond: the unused one is not applied (total.execs>2 still is)");
		assertEquals(Boolean.TRUE, resU.get("rowsRecorded"), "cond: Postgres records rows");

		// the compare period has its own figures; minExecs still works
		assertTrue(req.apply("avg.elapsed>50").copyForWindow(null, null).conds.isEmpty(), "cond: copyForWindow does not copy the conditions");
		TopSqlRequest rm = req.apply(""); rm.minExecs = 3;
		assertEquals("[111, 222]", byId.apply(rm).keySet().toString(), "cond: minExecs=3 still works");
		c.close();
	}

	/** users / excludeUsers: Postgres pg_stat_statements has one row per user; the figures are those users' only, the users list is all of them */
	@SuppressWarnings("unchecked")
	private static void testPostgresUserFilter() throws Exception
	{
		DbxConnection c = openMemH2("tsq_pg_users");
		try (Statement st = c.createStatement())
		{
			st.execute("CREATE TABLE \"CmPgStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"datname\" VARCHAR(32), \"usename\" VARCHAR(32), \"queryid\" BIGINT,"
					+ "\"calls\" BIGINT, \"total_exec_time\" DOUBLE, \"total_plan_time\" DOUBLE, \"plans\" BIGINT, \"rows\" BIGINT,"
					+ "\"shared_blks_hit\" BIGINT, \"shared_blks_read\" BIGINT, \"CmSampleMs\" INT)");
			// queryid 111: app 10 calls (100 ms), batch 5 calls (500 ms); queryid 222: batch only; queryid 333: no user (NULL)
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', 'app',   111, 10, 100, 0, 0, 10, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', 'batch', 111,  5, 500, 0, 0,  5, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', 'batch', 222,  3, 300, 0, 0,  3, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'mydb', NULL,    333,  2,  20, 0, 0,  2, 100, 0, 30000)");
		}
		List<DayConnection> days = Collections.singletonList(new DayConnection("2026-12-01", c, true));
		java.util.function.Function<TopSqlRequest, Map<String, Map<String, Object>>> byId = r -> {
			try
			{
				Map<String, Map<String, Object>> m = new java.util.HashMap<>();
				for (Map<String, Object> st : (List<Map<String, Object>>) TopSqlServlet.executeTopSql(days, "PostgresTune", r).get("statements"))
					m.put((String) st.get("statementId"), st);
				return m;
			}
			catch (Exception ex) { throw new RuntimeException(ex); }
		};
		java.util.function.Supplier<TopSqlRequest> newReq = () -> {
			TopSqlRequest r = new TopSqlRequest();
			r.includeActive = false; r.newRowsMode = "all";
			r.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); r.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
			return r;
		};

		// no filter: merged figures, the users list (by executions)
		TopSqlRequest r0 = newReq.get();
		Map<String, Object> res0 = TopSqlServlet.executeTopSql(days, "PostgresTune", r0);
		assertEquals(Boolean.TRUE, res0.get("userFilterSupported"), "users: Postgres has a user column");
		assertEquals(Boolean.FALSE, res0.get("objectFilterSupported"), "Procedure / package filter: Postgres records none");
		List<Map<String, Object>> users = (List<Map<String, Object>>) res0.get("users");
		assertEquals(2, users.size(), "users: 2 users (NULL left out)");
		assertEquals("app",   users.get(0).get("name"),  "users: app first (10 execs)");
		assertEquals(10L,     users.get(0).get("execs"), "users: app 10 execs");
		assertEquals("batch", users.get(1).get("name"),  "users: batch (8 execs)");
		Map<String, Map<String, Object>> m0 = byId.apply(newReq.get());
		assertEquals(15L, ((Number) m0.get("111").get("execs")).longValue(), "users: no filter -> 111 merged (15 execs)");
		assertEquals(3, m0.size(), "users: no filter -> 3 statements");

		// only app
		TopSqlRequest r1 = newReq.get(); r1.users = java.util.Arrays.asList("app");
		Map<String, Object> res1 = TopSqlServlet.executeTopSql(days, "PostgresTune", r1);
		Map<String, Map<String, Object>> m1 = byId.apply(r1);
		assertEquals(10L, ((Number) m1.get("111").get("execs")).longValue(), "users=app -> 111 has app's 10 execs only");
		assertNear(100.0, ((Number) m1.get("111").get("elapsedMs")).doubleValue(), 0.001, "users=app -> 111 app's elapsed only");
		assertEquals(1, m1.size(), "users=app -> 222 (batch) and 333 (no user) left out");
		assertEquals(2, ((List<?>) res1.get("users")).size(), "users=app -> the users list still has both (to choose from)");

		// not app: batch + the row without a user
		TopSqlRequest r2 = newReq.get(); r2.excludeUsers = java.util.Arrays.asList("app");
		Map<String, Map<String, Object>> m2 = byId.apply(r2);
		assertEquals(5L, ((Number) m2.get("111").get("execs")).longValue(), "excludeUsers=app -> 111 has batch's 5 execs");
		assertTrue(m2.containsKey("222"), "excludeUsers=app -> 222 (batch) kept");
		assertTrue(m2.containsKey("333"), "excludeUsers=app -> 333 (no user) kept");

		// both: only batch, but not batch -> nothing
		TopSqlRequest r3 = newReq.get(); r3.users = java.util.Arrays.asList("batch"); r3.excludeUsers = java.util.Arrays.asList("batch");
		assertEquals(0, byId.apply(r3).size(), "users=batch + excludeUsers=batch -> nothing");

		// the compare period gets the same filter
		TopSqlRequest cw = r1.copyForWindow(r1.startTs, r1.endTs);
		assertEquals(r1.users, cw.users, "copyForWindow keeps users");
		assertEquals(r1.excludeUsers, cw.excludeUsers, "copyForWindow keeps excludeUsers");

		// chatty (CmPgStatements_diff): the same filter
		TopSqlRequest rc = newReq.get(); rc.action = "chatty"; rc.users = java.util.Arrays.asList("app");
		List<Map<String, Object>> ch = (List<Map<String, Object>>) TopSqlServlet.executeChatty(days, "PostgresTune", rc).get("statements");
		assertEquals(1, ch.size(), "chatty users=app -> 1 statement");
		assertEquals("111", ch.get(0).get("statementId"), "chatty users=app -> 111");
		TopSqlRequest rc0 = newReq.get(); rc0.action = "chatty";
		assertEquals(3, ((List<?>) TopSqlServlet.executeChatty(days, "PostgresTune", rc0).get("statements")).size(), "chatty no filter -> 3 statements");
		c.closeNoThrow();
	}

	/** databases / excludeDatabases (the Filter's Database: only / not, several); 'dbname' = only that one on the list actions */
	@SuppressWarnings("unchecked")
	private static void testDatabaseFilter() throws Exception
	{
		// parsing: a fake request with only getParameter
		java.util.function.Function<Map<String, String>, TopSqlRequest> parse = p -> TopSqlServlet.parseRequest((javax.servlet.http.HttpServletRequest) java.lang.reflect.Proxy.newProxyInstance(
				TopSqlServletTest.class.getClassLoader(), new Class<?>[] { javax.servlet.http.HttpServletRequest.class },
				(proxy, m, a) -> "getParameter".equals(m.getName()) ? p.get((String) a[0]) : null));
		TopSqlRequest p1 = parse.apply(Map.of("databases", "a, b", "excludeDatabases", "c"));
		assertEquals("[a, b]", p1.databases.toString(),        "db parse: databases");
		assertEquals("[c]",    p1.excludeDatabases.toString(), "db parse: excludeDatabases");
		assertEquals("[x]",    parse.apply(Map.of("dbname", "x")).databases.toString(),                     "db parse: dbname -> only x (topSql)");
		assertEquals("[x]",    parse.apply(Map.of("dbname", "x", "action", "chatty")).databases.toString(), "db parse: dbname -> only x (chatty)");
		assertEquals("[X]",    parse.apply(Map.of("dbname", "x", "databases", "X")).databases.toString(),   "db parse: dbname already listed (case) -> not twice");
		TopSqlRequest pd = parse.apply(Map.of("dbname", "x", "action", "detail"));
		assertTrue(pd.databases.isEmpty() && "x".equals(pd.dbname), "db parse: detail -> dbname is the statement's own database, no filter");
		assertTrue(parse.apply(Map.of("dbname", "ALL")).databases.isEmpty(), "db parse: dbname=ALL -> no filter");

		// dbPasses
		TopSqlRequest f = new TopSqlRequest();
		assertTrue(f.dbPasses("a") && f.dbPasses("") && f.dbPasses(null), "dbPasses: no filter -> all");
		f.databases = Arrays.asList("A", "b");
		assertTrue(f.dbPasses("a") && f.dbPasses("B"), "dbPasses: only a, b (case)");
		assertTrue(!f.dbPasses("c") && !f.dbPasses(null) && !f.dbPasses(""), "dbPasses: only -> c and no database left out");
		f.databases = Collections.emptyList(); f.excludeDatabases = Arrays.asList("c");
		assertTrue(!f.dbPasses("C") && f.dbPasses("a") && f.dbPasses(null) && f.dbPasses(""), "dbPasses: not c -> c out, the rest and no database kept");

		DbxConnection c = openMemH2("tsq_pg_dbs");
		try (Statement st = c.createStatement())
		{
			st.execute("CREATE TABLE \"CmPgStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"datname\" VARCHAR(32), \"usename\" VARCHAR(32), \"queryid\" BIGINT,"
					+ "\"calls\" BIGINT, \"total_exec_time\" DOUBLE, \"total_plan_time\" DOUBLE, \"plans\" BIGINT, \"rows\" BIGINT,"
					+ "\"shared_blks_hit\" BIGINT, \"shared_blks_read\" BIGINT, \"CmSampleMs\" INT)");
			// sales: 111 (10 execs, 600 ms), 222 (3 execs, 300 ms);  hr: 333 (2 execs, 100 ms);  tmp: 444 (5 execs, 1000 ms)
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'sales', 'app', 111, 10,  600, 0, 0, 10, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'sales', 'app', 222,  3,  300, 0, 0,  3, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'hr',    'app', 333,  2,  100, 0, 0,  2, 100, 0, 30000)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:10:00', 0, 'tmp',   'app', 444,  5, 1000, 0, 0,  5, 100, 0, 30000)");
		}
		List<DayConnection> days = Collections.singletonList(new DayConnection("2026-12-01", c, true));
		java.util.function.BiFunction<String, String, TopSqlRequest> req = (only, not) -> {
			TopSqlRequest r = new TopSqlRequest();
			r.includeActive = false; r.newRowsMode = "all";
			r.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); r.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
			if (!only.isEmpty()) r.databases        = Arrays.asList(only.split(","));
			if (!not .isEmpty()) r.excludeDatabases = Arrays.asList(not .split(","));
			return r;
		};
		java.util.function.Function<TopSqlRequest, Map<String, Map<String, Object>>> byId = r -> {
			try
			{
				Map<String, Map<String, Object>> m = new java.util.TreeMap<>();
				for (Map<String, Object> st : (List<Map<String, Object>>) TopSqlServlet.executeTopSql(days, "PostgresTune", r).get("statements"))
					m.put((String) st.get("statementId"), st);
				return m;
			}
			catch (Exception ex) { throw new RuntimeException(ex); }
		};

		Map<String, Object> res0 = TopSqlServlet.executeTopSql(days, "PostgresTune", req.apply("", ""));
		assertEquals("[hr, sales, tmp]", String.valueOf(res0.get("databases")), "db: the databases of the period");
		Map<String, Object> dx = (Map<String, Object>) res0.get("databaseExecs");
		assertEquals(13L, ((Number) dx.get("sales")).longValue(), "db: execs per database, sales 13");
		assertEquals(2L,  ((Number) dx.get("hr")).longValue(),    "db: execs per database, hr 2");

		assertEquals("[111, 222]",      byId.apply(req.apply("sales", "")).keySet().toString(),    "db: only sales");
		assertEquals("[111, 222, 333]", byId.apply(req.apply("sales,HR", "")).keySet().toString(), "db: only sales + hr (case)");
		assertEquals("[111, 222, 333]", byId.apply(req.apply("", "tmp")).keySet().toString(),      "db: not tmp");
		assertEquals("[]",              byId.apply(req.apply("tmp", "tmp")).keySet().toString(),   "db: only tmp + not tmp -> nothing");

		// the shares are of the remaining statements: 222 = 300 of 900 ms (only sales), 300 of 2000 ms (all)
		double sAll   = ((Number) byId.apply(req.apply("", "")).get("222").get("pctElapsed")).doubleValue();
		double sSales = ((Number) byId.apply(req.apply("sales", "")).get("222").get("pctElapsed")).doubleValue();
		assertNear(15.0,  sAll,   0.01, "db: 222 elapsed share of all = 15 %");
		assertNear(33.3,  sSales, 0.05, "db: 222 elapsed share of sales = 33.3 %");
		Map<String, Object> resS = TopSqlServlet.executeTopSql(days, "PostgresTune", req.apply("sales", ""));
		assertEquals(2L, ((Number) ((Map<String, Object>) resS.get("databaseExecs")).get("hr")).longValue(), "db: execs per database are of all databases (also with a filter)");
		assertEquals("[sales]", String.valueOf(resS.get("databasesFilter")), "db: databasesFilter echoed");

		// the compare period gets the same filter
		TopSqlRequest r1 = req.apply("sales", "tmp");
		TopSqlRequest cw = r1.copyForWindow(r1.startTs, r1.endTs);
		assertEquals(r1.databases,        cw.databases,        "copyForWindow keeps databases");
		assertEquals(r1.excludeDatabases, cw.excludeDatabases, "copyForWindow keeps excludeDatabases");

		// chatty: the same filter
		TopSqlRequest rc = req.apply("", "sales"); rc.action = "chatty";
		List<Map<String, Object>> ch = (List<Map<String, Object>>) TopSqlServlet.executeChatty(days, "PostgresTune", rc).get("statements");
		assertEquals(2, ch.size(), "chatty not sales -> 333, 444");
		c.closeNoThrow();
	}

	/** Sample SQL Text (Postgres): auto_explain 'Query Text' (text + JSON format, with bind values), else CmActiveStatements by query_id, else a hint */
	@SuppressWarnings("unchecked")
	private static void testPostgresSampleSql() throws Exception
	{
		String normalized = "SELECT EXISTS( SELECT $4 FROM t WHERE (individual_id = $1) AND status != $5::st )";

		// 1. auto_explain plans in MonDdlStorage: one in text format (multi-line Query Text + Query Parameters), one in JSON format (other plan shape)
		DbxConnection c1 = openMemH2("tsq_pg_sample1");
		try (Statement st = c1.createStatement())
		{
			st.execute("CREATE TABLE \"MonDdlStorage\" ("
					+ "\"dbname\" VARCHAR(128), \"owner\" VARCHAR(128), \"objectName\" VARCHAR(256), \"type\" VARCHAR(32),"
					+ "\"source\" VARCHAR(128), \"sampleTime\" TIMESTAMP, \"objectText\" CLOB, \"extraInfoText\" CLOB)");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache', '', '777', 'SS', 'CmErrorLog', '2026-12-21 10:00:00', '', "
					+ "'duration: 4001.386 ms  plan:\nQuery Text: SELECT EXISTS(\n    SELECT 1 FROM t\n    WHERE (individual_id = $1)\n      AND status != ''DONE''::st\n)\n"
					+ "Query Parameters: $1 = ''42''\nResult  (cost=0.00..0.03 rows=1 width=1)\n  ->  Seq Scan on t  (cost=0.00..1.01 rows=1 width=0)\n')");
			st.execute("INSERT INTO \"MonDdlStorage\" VALUES ('statement_cache', '', '777_abc123', 'SS', 'CmErrorLog', '2026-12-21 11:00:00', '', "
					+ "'duration: 12.5 ms  plan:\n{\n  \"Query Text\": \"SELECT EXISTS( SELECT 1 FROM t WHERE (individual_id = $1) AND status != ''NEW''::st )\",\n  \"Plan\": {\"Node Type\": \"Result\"}\n}')");
		}
		TopSqlRequest r1 = new TopSqlRequest();
		r1.action = "detail"; r1.dbname = "mydb"; r1.statementId = "777"; r1.sqlTextHint = normalized;
		r1.startTs = Timestamp.valueOf("2026-12-21 09:00:00"); r1.endTs = Timestamp.valueOf("2026-12-21 12:00:00");
		Map<String, Object> d1 = TopSqlServlet.executeStatementDetail(Collections.singletonList(new DayConnection("2026-12-21", c1, true)), "PostgresTune", r1);
		List<Map<String, Object>> s1 = (List<Map<String, Object>>) d1.get("sampleSql");
		assertTrue(s1 != null && s1.size() == 2, "Postgres sampleSql: one sample per auto_explain plan");
		assertEquals("2026-12-21 11:00:00", s1.get(0).get("sampleTime"), "sampleSql newest first");
		assertEquals("SELECT EXISTS( SELECT 1 FROM t WHERE (individual_id = $1) AND status != 'NEW'::st )", s1.get(0).get("text"), "JSON plan: Query Text");
		assertEquals("SELECT EXISTS(\n    SELECT 1 FROM t\n    WHERE (individual_id = $1)\n      AND status != 'DONE'::st\n)", s1.get(1).get("text"),
				"text plan: the whole multi-line Query Text, up to Query Parameters");
		assertEquals("auto_explain plan", s1.get(1).get("source"), "sampleSql source");
		List<Map<String, Object>> p1 = (List<Map<String, Object>>) s1.get(1).get("planParams");
		assertTrue(p1 != null && p1.size() == 1 && "$1".equals(p1.get(0).get("name")), "text plan sample carries its bind value ($1)");
		assertTrue(d1.get("sampleSqlHint") == null, "no hint when there are samples");

		// TopSqlServlet.sampleSql.max: 1 = only the newest; 0 = no samples and no hint
		com.dbxtune.utils.Configuration tmpConf = new com.dbxtune.utils.Configuration();
		com.dbxtune.utils.Configuration.setInstance(com.dbxtune.utils.Configuration.USER_TEMP, tmpConf);
		tmpConf.setProperty(TopSqlServlet.PROPKEY_sampleSqlMax, 1);
		List<Map<String, Object>> s1max = (List<Map<String, Object>>) TopSqlServlet.executeStatementDetail(Collections.singletonList(new DayConnection("2026-12-21", c1, true)), "PostgresTune", r1).get("sampleSql");
		assertTrue(s1max != null && s1max.size() == 1 && "2026-12-21 11:00:00".equals(s1max.get(0).get("sampleTime")), "sampleSql.max=1: only the newest sample");
		tmpConf.setProperty(TopSqlServlet.PROPKEY_sampleSqlMax, 0);
		Map<String, Object> d1off = TopSqlServlet.executeStatementDetail(Collections.singletonList(new DayConnection("2026-12-21", c1, true)), "PostgresTune", r1);
		assertTrue(d1off.get("sampleSql") == null && d1off.get("sampleSqlHint") == null, "sampleSql.max=0: no samples, no hint");
		tmpConf.setProperty(TopSqlServlet.PROPKEY_sampleSqlMax, TopSqlServlet.DEFAULT_sampleSqlMax);
		c1.closeNoThrow();

		// 2. No plan: CmActiveStatements_abs by query_id (and database), samples in the period first, the normalized text itself left out
		DbxConnection c2 = openMemH2("tsq_pg_sample2");
		try (Statement st = c2.createStatement())
		{
			st.execute("CREATE TABLE \"CmActiveStatements_abs\" (\"SessionSampleTime\" TIMESTAMP, \"datname\" VARCHAR(32), \"pid\" INT, \"query_id\" BIGINT, \"last_known_sql_statement\" CLOB)");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-21 08:00:00', 'mydb',    1, 777, 'SELECT 1 /* before the period */')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-21 10:00:00', 'mydb',    2, 777, 'SELECT 2 /* in the period */')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-21 10:05:00', 'mydb',    3, 777, '" + normalized.replace("'", "''") + "')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-21 10:10:00', 'otherdb', 4, 777, 'SELECT 3 /* other database */')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-21 10:15:00', 'mydb',    5, 888, 'SELECT 4 /* other query_id */')");
		}
		Map<String, Object> d2det = TopSqlServlet.executeStatementDetail(Collections.singletonList(new DayConnection("2026-12-21", c2, true)), "PostgresTune", r1);
		assertTrue(d2det.get("sampleSql") == null && Boolean.TRUE.equals(d2det.get("sampleSqlPending")), "no auto_explain plan: the detail leaves the samples to action=sampleSql (sampleSqlPending)");
		Map<String, Object> d2 = TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-21", c2, true)), "PostgresTune", r1);
		List<Map<String, Object>> s2 = (List<Map<String, Object>>) d2.get("sampleSql");
		assertTrue(s2 != null && s2.size() == 2, "CmActiveStatements samples: same query_id and database, normalized text left out");
		assertEquals("SELECT 2 /* in the period */", s2.get(0).get("text"), "a sample in the period comes first");
		assertEquals("SELECT 1 /* before the period */", s2.get(1).get("text"), "then samples outside the period");
		assertEquals("CmActiveStatements", s2.get(0).get("source"), "CmActiveStatements source");
		assertEquals(Boolean.FALSE, s2.get(0).get("truncated"), "short text is not truncated");
		c2.closeNoThrow();

		// 3. Legacy recording (PG < 14): no query_id -> no sample, a hint that says so
		DbxConnection c3 = openMemH2("tsq_pg_sample3");
		try (Statement st = c3.createStatement())
		{
			st.execute("CREATE TABLE \"CmActiveStatements_abs\" (\"SessionSampleTime\" TIMESTAMP, \"datname\" VARCHAR(32), \"last_known_sql_statement\" CLOB)");
		}
		Map<String, Object> d3 = TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-21", c3, true)), "PostgresTune", r1);
		assertTrue(((List<?>) d3.get("sampleSql")).isEmpty(), "legacy: no sampleSql");
		assertTrue(String.valueOf(d3.get("sampleSqlHint")).contains("query_id"), "legacy: the hint names query_id");
		c3.closeNoThrow();

		// 4. Truncation (track_activity_query_size), and no Query Text in a plan
		assertTrue( TopSqlServlet.isProbablyCutAtQuerySize(String.join("", Collections.nCopies(1023, "x"))), "1023 bytes: probably cut at 1024");
		assertTrue(!TopSqlServlet.isProbablyCutAtQuerySize(String.join("", Collections.nCopies(500,  "x"))), "500 bytes: not cut");
		assertTrue(com.dbxtune.pcs.report.content.postgres.PostgresErrorLogBgParser.findAutoExplainQueryText("Seq Scan on t") == null, "findAutoExplainQueryText: null when there is none");
	}

	/** In-flight merge, Postgres: CmActiveStatements text (last_known_sql_statement), query_id as the statement id, elapsed from stmnt_last_exec_sec, only state 'active' */
	@SuppressWarnings("unchecked")
	private static void testPostgresInFlightMerge() throws Exception
	{
		DbxConnection c = openMemH2("tsq_pg_inflight");
		try (Statement st = c.createStatement())
		{
			st.execute("CREATE TABLE \"CmPgStatements_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"datname\" VARCHAR(32), \"usename\" VARCHAR(32), \"queryid\" BIGINT,"
					+ "\"calls\" BIGINT, \"total_exec_time\" DOUBLE, \"total_plan_time\" DOUBLE, \"plans\" BIGINT, \"rows\" BIGINT,"
					+ "\"shared_blks_hit\" BIGINT, \"shared_blks_read\" BIGINT, \"CmSampleMs\" INT)");
			st.execute("INSERT INTO \"CmPgStatements_diff\" VALUES ('2026-12-01 10:50:00', 0, 'mydb', 'app', 111, 10, 100, 0, 0, 10, 100, 0, 30000)");

			st.execute("CREATE TABLE \"CmActiveStatements_abs\" (\"SessionSampleTime\" TIMESTAMP, \"datname\" VARCHAR(32), \"pid\" INT, \"state\" VARCHAR(128),"
					+ "\"usename\" VARCHAR(32), \"stmnt_last_exec_sec\" NUMERIC(12,1), \"query_id\" BIGINT, \"last_known_sql_statement\" CLOB)");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'mydb', 1, 'active',              'app', 30.0, 111, 'SELECT 111 /* in pg_stat_statements */')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'mydb', 2, 'active',              'app', 12.0, 999, 'SELECT 999 /* running, not in pg_stat_statements yet */')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'mydb', 3, 'idle in transaction', 'app', 50.0, 555, 'SELECT 555 /* idle in transaction */')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'mydb', 4, 'active',              'app',  0.5, 777, 'SELECT 777 /* short */')");
		}
		TopSqlRequest r = new TopSqlRequest();
		r.includeActive = true; r.newRowsMode = "all";
		r.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); r.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
		Map<String, Object> res = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("2026-12-01", c, true)), "PostgresTune", r);
		Map<String, Map<String, Object>> byId = new java.util.HashMap<>();
		for (Map<String, Object> st : (List<Map<String, Object>>) res.get("statements"))
			byId.put((String) st.get("statementId"), st);

		assertEquals(Boolean.TRUE, byId.get("111").get("inFlight"), "Postgres in-flight: the running query_id marks its pg_stat_statements row");
		assertTrue(byId.get("999") != null, "Postgres in-flight: a running statement not in pg_stat_statements is added under its query_id");
		assertEquals("SELECT 999 /* running, not in pg_stat_statements yet */", byId.get("999").get("sqlText"), "Postgres in-flight: SQL text from last_known_sql_statement");
		assertTrue(!byId.containsKey("555"), "Postgres in-flight: 'idle in transaction' is not running");
		assertTrue(!byId.containsKey("777"), "Postgres in-flight: under 1 s is left out");
		assertEquals(1, ((Number) res.get("inFlightMerged")).intValue(), "Postgres in-flight: 1 row added (999); 111 is only marked");
		c.closeNoThrow();
	}

	/**
	 * SQL Server (query_hash in CmActiveStatements, lastKnownSql dictionary compressed, ExecTimeInMs, only monSource ACTIVE)
	 * and ASE Statement Cache (a running cached statement is procedure *ss<SSQLID>_<Hashkey>ss*): in-flight merge and Sample SQL Text
	 */
	@SuppressWarnings("unchecked")
	private static void testSqlServerAndAseActiveSamples() throws Exception
	{
		// ---- SQL Server
		DbxConnection c = openMemH2("tsq_ss_samples");
		try (Statement st = c.createStatement())
		{
			st.execute("CREATE TABLE \"CmExecQueryStats_diff\" (\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"dbname\" VARCHAR(30),"
					+ " \"object_name\" VARCHAR(30), \"query_hash\" BINARY(8), \"query_plan_hash\" BINARY(8), \"plan_handle\" VARCHAR(30),"
					+ " \"plan_generation_num\" BIGINT, \"creation_time\" TIMESTAMP, \"SqlText$dcc$\" VARCHAR(30),"
					+ " \"execution_count\" BIGINT, \"total_elapsed_time\" BIGINT, \"total_worker_time\" BIGINT, \"total_logical_reads\" BIGINT)");
			st.execute("CREATE TABLE \"CmExecQueryStats$dcc$SqlText\" (\"hashId\" VARCHAR(30), \"colVal\" CLOB)");
			st.execute("INSERT INTO \"CmExecQueryStats$dcc$SqlText\" VALUES ('h1', 'SELECT * FROM dbo.orders WHERE cust_id = 42')");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-12-01 10:50:00', 0, 'shop', NULL, X'0a0b0c0d0e0f1011', X'0102030405060708', 'ph1', 1, '2026-12-01 09:00:00', 'h1', 10, 100000, 50000, 1000)");

			st.execute("CREATE TABLE \"CmActiveStatements_abs\" (\"SessionSampleTime\" TIMESTAMP, \"monSource\" VARCHAR(20), \"session_id\" INT, \"database_name\" VARCHAR(30),"
					+ " \"ExecTimeInMs\" INT, \"exec_cpu_time\" INT, \"query_hash\" BINARY(8), \"lastKnownSql$dcc$\" VARCHAR(32))");
			st.execute("CREATE TABLE \"CmActiveStatements$dcc$lastKnownSql\" (\"hashId\" VARCHAR(32), \"colVal\" CLOB)");
			st.execute("INSERT INTO \"CmActiveStatements$dcc$lastKnownSql\" VALUES ('a1', 'SELECT * FROM dbo.orders WHERE cust_id = 7'), ('a2', 'SELECT * FROM dbo.orders WHERE cust_id = 42'),"
					+ " ('a3', 'UPDATE dbo.stock SET qty = qty - 1'), ('a4', 'SELECT 1 /* the blocker''s last batch */')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'ACTIVE',  51, 'shop', 30000, 100, X'0a0b0c0d0e0f1011', 'a1')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'ACTIVE',  52, 'shop', 20000, 100, X'ffffffffffffffff', 'a3')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'BLOCKER', 53, 'shop', 90000,   0, NULL,                'a4')");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:40:00', 'ACTIVE',  54, 'shop',  5000,  10, X'0a0b0c0d0e0f1011', 'a2')");
		}
		TopSqlRequest r = new TopSqlRequest();
		r.includeActive = true; r.newRowsMode = "all";
		r.startTs = Timestamp.valueOf("2026-12-01 10:00:00"); r.endTs = Timestamp.valueOf("2026-12-01 11:00:00");
		Map<String, Object> res = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("2026-12-01", c, true)), "SqlServerTune", r);
		Map<String, Map<String, Object>> byId = new java.util.HashMap<>();
		for (Map<String, Object> st : (List<Map<String, Object>>) res.get("statements"))
			byId.put((String) st.get("statementId"), st);
		assertEquals(Boolean.TRUE, byId.get("0x0a0b0c0d0e0f1011").get("inFlight"), "SQL Server in-flight: the running query_hash marks its plan cache row");
		assertTrue(byId.get("0xffffffffffffffff") != null, "SQL Server in-flight: a running statement not in the plan cache is added under its query_hash");
		assertEquals("UPDATE dbo.stock SET qty = qty - 1", byId.get("0xffffffffffffffff").get("sqlText"), "SQL Server in-flight: text from the dictionary compressed lastKnownSql");
		assertTrue(byId.values().stream().noneMatch(st -> String.valueOf(st.get("sqlText")).contains("blocker")), "SQL Server in-flight: a BLOCKER row is not running");
		assertEquals(1, ((Number) res.get("inFlightMerged")).intValue(), "SQL Server in-flight: 1 row added");

		TopSqlRequest rd = new TopSqlRequest();
		rd.action = "detail"; rd.dbname = "shop"; rd.statementId = "0x0a0b0c0d0e0f1011"; rd.sqlTextHint = "SELECT * FROM dbo.orders WHERE cust_id = 42";
		rd.startTs = r.startTs; rd.endTs = r.endTs;
		Map<String, Object> d = TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-01", c, true)), "SqlServerTune", rd);
		List<Map<String, Object>> s = (List<Map<String, Object>>) d.get("sampleSql");
		assertTrue(s != null && s.size() == 1, "SQL Server sampleSql: the other literal variant only (the statement's own text is left out)");
		assertEquals("SELECT * FROM dbo.orders WHERE cust_id = 7", s.get(0).get("text"), "SQL Server sampleSql: text by query_hash");
		assertEquals(Boolean.FALSE, s.get(0).get("truncated"), "SQL Server sampleSql: never flagged as cut (that is Postgres' track_activity_query_size)");
		c.closeNoThrow();

		// recorded before query_hash was in CmActiveStatements: a hint that says so
		DbxConnection c2 = openMemH2("tsq_ss_samples_old");
		try (Statement st = c2.createStatement())
		{
			st.execute("CREATE TABLE \"CmActiveStatements_abs\" (\"SessionSampleTime\" TIMESTAMP, \"database_name\" VARCHAR(30), \"lastKnownSql\" CLOB)");
		}
		Map<String, Object> d2 = TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-01", c2, true)), "SqlServerTune", rd);
		assertTrue(((List<?>) d2.get("sampleSql")).isEmpty() && String.valueOf(d2.get("sampleSqlHint")).contains("query_hash"), "SQL Server, old recording: no sample, the hint names query_hash");
		c2.closeNoThrow();

		// Plan Cache literal SQL: the other texts of the query_hash as CmExecQueryStats recorded them (one sql_handle each), most executions first, days and samples added up
		DbxConnection c3 = openMemH2("tsq_ss_variants");
		try (Statement st = c3.createStatement())
		{
			st.execute("CREATE TABLE \"CmExecQueryStats_diff\" (\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"dbname\" VARCHAR(30),"
					+ " \"object_name\" VARCHAR(30), \"query_hash\" BINARY(8), \"sql_handle\" VARCHAR(30), \"plan_handle\" VARCHAR(30),"
					+ " \"SqlText$dcc$\" VARCHAR(30), \"execution_count\" BIGINT, \"total_elapsed_time\" BIGINT, \"total_worker_time\" BIGINT)");
			st.execute("CREATE TABLE \"CmExecQueryStats$dcc$SqlText\" (\"hashId\" VARCHAR(30), \"colVal\" CLOB)");
			st.execute("INSERT INTO \"CmExecQueryStats$dcc$SqlText\" VALUES ('t42', 'SELECT * FROM dbo.orders WHERE cust_id = 42'), ('t7', 'SELECT * FROM dbo.orders WHERE cust_id = 7'),"
					+ " ('t9', 'SELECT * FROM dbo.orders WHERE cust_id = 9'), ('t5', 'SELECT * FROM dbo.orders WHERE cust_id = 5'), ('tx', 'SELECT 1 /* other query_hash */')");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-12-01 10:10:00', 0, 'shop', NULL, X'0a0b0c0d0e0f1011', 'sh42', 'p42', 't42', 50, 500000, 1)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-12-01 10:10:00', 0, 'shop', NULL, X'0a0b0c0d0e0f1011', 'sh7',  'p7',  't7',   2,  80000, 1)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-12-01 10:20:00', 0, 'shop', NULL, X'0a0b0c0d0e0f1011', 'sh7',  'p7',  't7',   3, 120000, 1)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-12-01 10:20:00', 0, 'shop', NULL, X'0a0b0c0d0e0f1011', 'sh9',  'p9',  't9',  20, 100000, 1)");
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-12-01 08:00:00', 0, 'shop', NULL, X'0a0b0c0d0e0f1011', 'sh5',  'p5',  't5',  99, 100000, 1)"); // before the period
			st.execute("INSERT INTO \"CmExecQueryStats_diff\" VALUES ('2026-12-01 10:20:00', 0, 'shop', NULL, X'ffffffffffffffff', 'shx',  'px',  'tx',  99, 100000, 1)");
		}
		rd.source = "cache";
		List<Map<String, Object>> v = (List<Map<String, Object>>) TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-01", c3, true)), "SqlServerTune", rd).get("sampleSql");
		assertTrue(v != null && v.size() == 2, "SQL Server variants: the 2 other texts of the query_hash in the period (not its own text, not other periods or hashes)");
		assertEquals("SELECT * FROM dbo.orders WHERE cust_id = 9", v.get(0).get("text"), "SQL Server variants: most executions first");
		assertEquals(20L, v.get(0).get("execs"), "SQL Server variants: executions");
		assertEquals(5L, v.get(1).get("execs"), "SQL Server variants: the samples of a variant added up");
		assertTrue(Math.abs((Double) v.get(1).get("avgMs") - 40.0) < 0.001, "SQL Server variants: average ms (200000 us / 5)");
		assertEquals("2026-12-01 10:20:00", v.get(1).get("sampleTime"), "SQL Server variants: last seen");
		rd.source = "querystore";
		List<Map<String, Object>> vq = (List<Map<String, Object>>) TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-01", c3, true)), "SqlServerTune", rd).get("sampleSql");
		assertTrue(vq.stream().noneMatch(m -> m.get("execs") != null), "SQL Server variants: only for the Plan Cache source");
		rd.source = null;
		c3.closeNoThrow();

		// Query Store literal SQL: one query_id per text, the same Query Store copied into two day files (an interval of a plan counted once)
		List<DayConnection> qsDays = new java.util.ArrayList<>();
		for (String dayName : new String[] { "tsq_qsv_day1", "tsq_qsv_day2" })
		{
			DbxConnection q = openMemH2(dayName);
			try (Statement st = q.createStatement())
			{
				st.execute("CREATE SCHEMA \"qs:shop\"");
				st.execute("CREATE TABLE \"qs:shop\".\"query_store_query_text\" (\"query_text_id\" BIGINT, \"query_sql_text\" CLOB)");
				st.execute("CREATE TABLE \"qs:shop\".\"query_store_query\" (\"query_id\" BIGINT, \"query_text_id\" BIGINT, \"query_hash\" VARBINARY(8))");
				st.execute("CREATE TABLE \"qs:shop\".\"query_store_plan\" (\"plan_id\" BIGINT, \"query_id\" BIGINT)");
				st.execute("CREATE TABLE \"qs:shop\".\"query_store_runtime_stats_interval\" (\"runtime_stats_interval_id\" BIGINT, \"start_time\" TIMESTAMP, \"end_time\" TIMESTAMP)");
				st.execute("CREATE TABLE \"qs:shop\".\"query_store_runtime_stats\" (\"plan_id\" BIGINT, \"runtime_stats_interval_id\" BIGINT, \"count_executions\" BIGINT, \"avg_duration\" DOUBLE)");
				st.execute("INSERT INTO \"qs:shop\".\"query_store_query_text\" VALUES (1, 'SELECT * FROM dbo.orders WHERE cust_id = 42'), (2, 'SELECT * FROM dbo.orders WHERE cust_id = 7'),"
						+ " (3, 'SELECT * FROM dbo.orders WHERE cust_id = 9'), (4, 'SELECT * FROM dbo.orders WHERE cust_id = 5'), (5, 'SELECT 1 /* other query_hash */')");
				st.execute("INSERT INTO \"qs:shop\".\"query_store_query\" VALUES (11, 1, X'0a0b0c0d0e0f1011'), (12, 2, X'0a0b0c0d0e0f1011'), (13, 3, X'0a0b0c0d0e0f1011'), (14, 4, X'0a0b0c0d0e0f1011'), (15, 5, X'ffffffffffffffff')");
				st.execute("INSERT INTO \"qs:shop\".\"query_store_plan\" VALUES (21, 11), (22, 12), (23, 13), (24, 14), (25, 15)");
				st.execute("INSERT INTO \"qs:shop\".\"query_store_runtime_stats_interval\" VALUES (1, '2026-12-01 10:00:00', '2026-12-01 10:30:00'), (2, '2026-12-01 10:30:00', '2026-12-01 11:00:00'), (3, '2026-12-01 07:00:00', '2026-12-01 07:30:00')");
				st.execute("INSERT INTO \"qs:shop\".\"query_store_runtime_stats\" VALUES (21, 1, 50, 1000), (22, 1, 2, 40000), (22, 2, 3, 40000), (23, 2, 20, 5000), (24, 3, 99, 1000), (25, 2, 99, 1000)");
			}
			qsDays.add(new DayConnection(dayName, q, false));
		}
		rd.source = "querystore";
		List<Map<String, Object>> qv = (List<Map<String, Object>>) TopSqlServlet.executeSampleSql(qsDays, "SqlServerTune", rd).get("sampleSql");
		assertTrue(qv != null && qv.size() == 2, "Query Store variants: the 2 other texts of the query_hash in the period (not its own text, not other periods or hashes)");
		assertEquals("SELECT * FROM dbo.orders WHERE cust_id = 9", qv.get(0).get("text"), "Query Store variants: most executions first");
		assertEquals(20L, qv.get(0).get("execs"), "Query Store variants: executions (the copy in the second day file not counted again)");
		assertEquals(5L, qv.get(1).get("execs"), "Query Store variants: the intervals of a variant added up");
		assertTrue(Math.abs((Double) qv.get(1).get("avgMs") - 40.0) < 0.001, "Query Store variants: average ms (avg_duration 40000 us)");
		assertEquals("2026-12-01 11:00:00", qv.get(1).get("sampleTime"), "Query Store variants: the end of the last interval");
		assertTrue(String.valueOf(qv.get(0).get("source")).contains("query_id 13"), "Query Store variants: the source names the query_id");
		rd.statementId = "13";
		assertTrue(((List<?>) TopSqlServlet.executeSampleSql(qsDays, "SqlServerTune", rd).get("sampleSql")).stream().noneMatch(m -> ((Map<?, ?>) m).get("execs") != null), "Query Store variants: not for one query_id (Group literal variants off)");
		rd.statementId = "0x0a0b0c0d0e0f1011"; rd.source = null;
		for (DayConnection dc : qsDays)
			dc.conn.closeNoThrow();

		// ---- ASE Statement Cache
		DbxConnection a = openMemH2("tsq_ase_samples");
		try (Statement st = a.createStatement())
		{
			st.execute("CREATE TABLE \"CmStmntCacheDetails_diff\" ("
					+ "\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"DBName\" VARCHAR(64), \"ObjectName\" VARCHAR(64),"
					+ "\"Hashkey\" INT, \"SSQLID\" INT, \"sqltext\" CLOB, \"UseCountDiff\" BIGINT,"
					+ "\"TotalElapsedTimeDiff\" BIGINT, \"TotalCpuTimeDiff\" BIGINT, \"TotalLioDiff\" BIGINT, \"TotalPioDiff\" BIGINT,"
					+ "\"SortCountDiff\" BIGINT, \"SortSpilledCount\" BIGINT)");
			st.execute("INSERT INTO \"CmStmntCacheDetails_diff\" VALUES ('2026-12-01 10:50:00', 0, 'trading', '*ss0000000101_0000554433ss*', 554433, 101,"
					+ " 'select * from positions where account_id = @@@V0_INT', 200, 600, 450, 12000, 20, 4, 0)");
			st.execute("CREATE TABLE \"CmActiveStatements_abs\" (\"SessionSampleTime\" TIMESTAMP, \"monSource\" VARCHAR(20), \"SPID\" INT, \"dbname\" VARCHAR(30),"
					+ " \"procname\" VARCHAR(255), \"ExecTimeInMs\" INT, \"MonSqlText\" CLOB, \"LastKnownSqlText\" CLOB)");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'ACTIVE', 21, 'tempdb',  '*ss0000000101_0000554433ss*', 30000, '<html><pre>select * from positions where account_id = 12345</pre></html>', '-- Found 3 BatchId Entries.')");
			st.execute("INSERT INTO \"CmStmntCacheDetails_diff\" VALUES ('2026-12-01 10:50:00', 0, 'trading', '*ss0816034295_3559929076ss*', -735038220, 816034295,"
					+ " 'select * from trades where trade_id = @@@V0_INT', 100, 500, 400, 1000, 10, 0, 0)");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'ACTIVE', 23, 'tempdb',  '*ss0816034295_3559929076ss*', 30000, '<html><pre>select * from trades where trade_id = 98765</pre></html>', NULL)");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'ACTIVE', 22, 'trading', '*ss0000000102_0000999999ss*', 30000, '<html><pre>select * from positions where account_id = 777</pre></html>', NULL)");
			st.execute("INSERT INTO \"CmActiveStatements_abs\" VALUES ('2026-12-01 10:59:30', 'ACTIVE', 24, 'tempdb',  '*ss0000000103_0000888888ss*', 30000, 'This was disabled', '-- Found 3 BatchId Entries.')");
		}
		TopSqlRequest ra = new TopSqlRequest();
		ra.source = "cache"; ra.includeActive = true; ra.newRowsMode = "all";
		ra.startTs = r.startTs; ra.endTs = r.endTs;
		Map<String, Object> resA = TopSqlServlet.executeTopSql(Collections.singletonList(new DayConnection("2026-12-01", a, true)), "AseTune", ra);
		Map<String, Map<String, Object>> byIdA = new java.util.HashMap<>();
		for (Map<String, Object> st : (List<Map<String, Object>>) resA.get("statements"))
			byIdA.put((String) st.get("statementId"), st);
		assertEquals(Boolean.TRUE, byIdA.get("554433").get("inFlight"), "ASE in-flight: the *ss..ss* procedure (in tempdb) marks its Statement Cache row (Hashkey, user database)");
		assertEquals(Boolean.TRUE, byIdA.get("-735038220").get("inFlight"), "ASE in-flight: a negative Hashkey (unsigned in the name)");
		assertTrue(byIdA.get("999999") != null, "ASE in-flight: a running cached statement not in the sample is added under its Hashkey");
		assertEquals("select * from positions where account_id = 777", byIdA.get("999999").get("sqlText"), "ASE in-flight: the text is MonSqlText without <html><pre>");
		assertTrue(!byIdA.containsKey("888888"), "ASE in-flight: no running text (MonSqlText disabled, only the LastKnownSqlText batch history) -> not added");

		TopSqlRequest rda = new TopSqlRequest();
		rda.action = "detail"; rda.source = "cache"; rda.dbname = "trading"; rda.statementId = "554433";
		rda.sqlTextHint = "select * from positions where account_id = @@@V0_INT";
		rda.startTs = r.startTs; rda.endTs = r.endTs;
		List<Map<String, Object>> sa = (List<Map<String, Object>>) TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-01", a, true)), "AseTune", rda).get("sampleSql");
		assertTrue(sa != null && sa.size() == 1, "ASE sampleSql: only the statement's own *ss..ss* procedure (not Hashkey 999999)");
		assertEquals("select * from positions where account_id = 12345", sa.get(0).get("text"), "ASE sampleSql: MonSqlText without <html><pre> (not the LastKnownSqlText batch history)");
		rda.statementId = "-735038220"; rda.sqlTextHint = "select * from trades where trade_id = @@@V0_INT";
		List<Map<String, Object>> san = (List<Map<String, Object>>) TopSqlServlet.executeSampleSql(Collections.singletonList(new DayConnection("2026-12-01", a, true)), "AseTune", rda).get("sampleSql");
		assertTrue(san != null && san.size() == 1 && "select * from trades where trade_id = 98765".equals(san.get(0).get("text")), "ASE sampleSql: negative Hashkey");
		a.closeNoThrow();

		assertEquals("1345721111", TopSqlServlet.aseStmtCacheHashkey("*ss0087948680_1345721111ss*"), "aseStmtCacheHashkey");
		assertEquals("",           TopSqlServlet.aseStmtCacheHashkey("sp_who"),                     "aseStmtCacheHashkey: not a cached statement");
		assertEquals("-735038220", TopSqlServlet.aseStmtCacheHashkey("*ss0816034295_3559929076ss*"), "aseStmtCacheHashkey: unsigned in the name, signed Hashkey (real recording)");
		assertTrue(TopSqlServlet.hexToBytes("0x0a0B") != null && TopSqlServlet.hexToBytes("0x0a0B")[1] == 11 && TopSqlServlet.hexToBytes("123") == null, "hexToBytes");
	}

	public static void main(String[] args)
	{
		try
		{
			testSqlServerMultiDayStitchingAndDetail();
			testAllOtherVendorsAndLegacySchemas();
			testSqlServerQueryStoreAndCoverage();
			testSqlServerLiteralSqlVariants();
			testEmbeddedJettyHttpAndTimestampParsing();
			testLlmDetailTableInfoAndServerContext();
			testCompareRegressedPlanChangesOwnSql();
			testChattyNPlusOne();
			testFileBackedH2LargeClobPlans();
			testCustomCompareWaitStatsProcsAndPlanParams();
			testAseMultiPlanBadgesSplittingAndShowplan();
			testAseTableInformationAndDdlTransform();
			testCloudPlansByShape();
			testPostgresUserFilter();
			testDatabaseFilter();
			testFigureConds();
			testPostgresSampleSql();
			testPostgresInFlightMerge();
			testSqlServerAndAseActiveSamples();
			System.out.println("TopSqlServletTest PASSED (" + _passed + " assertions).");
			System.exit(0);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.err);
			System.exit(1);
		}
	}
}

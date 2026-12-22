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
package com.dbxtune.pcs.report.content.postgres;

import java.io.StringWriter;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;

import com.dbxtune.CounterController;
import com.dbxtune.CounterControllerNoOp;
import com.dbxtune.cache.ExecPlanCache;
import com.dbxtune.cache.ExecPlanCachePostgres;
import com.dbxtune.cloud.CloudLogEntry;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.postgres.CmActiveStatements;
import com.dbxtune.cm.postgres.CmErrorLog;
import com.dbxtune.cm.postgres.CmErrorLogJson;
import com.dbxtune.config.dbms.DbmsConfigIssue;
import com.dbxtune.config.dbms.DbmsConfigIssue.Severity;
import com.dbxtune.config.dbms.DbmsConfigManager;
import com.dbxtune.config.dbms.IDbmsConfig;
import com.dbxtune.config.dbms.PostgresConfig;
import com.dbxtune.graph.TrendGraphDataPoint;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.PostgresConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfoPostgres;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.Ver;

/**
 * Self-contained unit &amp; H2 integration tests for Phase 2:
 * {@link PostgresErrorLogBgParser} and {@link PostgresErrorLog} operational analytics.
 */
public class PostgresErrorLogAnalyticsTest
{
	private static void assertTrue(boolean cond, String msg)
	{
		if (!cond)
			throw new AssertionError("ASSERTION FAILED: " + msg);
	}

	private static void assertEquals(Object expected, Object actual, String msg)
	{
		if (expected == null && actual == null)
			return;
		if (expected == null || !expected.equals(actual))
			throw new AssertionError("ASSERTION FAILED: " + msg + " | expected=<" + expected + "> actual=<" + actual + ">");
	}

	public static void testBgParserAllCategories()
	{
		PostgresErrorLogBgParser parser = new PostgresErrorLogBgParser();
		Timestamp t1 = Timestamp.valueOf("2026-11-18 10:00:00");
		Timestamp t2 = Timestamp.valueOf("2026-11-18 10:05:00");
		Timestamp t3 = Timestamp.valueOf("2026-11-18 10:10:00");

		// 1. Checkpoints (timed + wal + PG 17 slru buffers format)
		parser.parseLogRow(t1, null, null, 100, null, "checkpoint starting: time", null, null);
		parser.parseLogRow(t1, null, null, 100, null,
				"checkpoint complete: wrote 1024 buffers (6.2%); 0 WAL file(s) added, 1 removed, 2 recycled; "
				+ "write=10.500 s, sync=0.050 s, total=10.600 s; sync files=15, longest=0.020 s, average=0.003 s; "
				+ "distance=32768 kB, estimate=32768 kB; lsn=0/1A000028, redo lsn=0/18000060",
				null, null);

		parser.parseLogRow(t2, null, null, 100, null, "checkpoint starting: wal", null, null);
		parser.parseLogRow(t2, null, null, 100, null,
				"checkpoint complete: wrote 4096 buffers (25.0%), wrote 4 slru buffers; 2 WAL file(s) added, 0 removed, 5 recycled; "
				+ "write=45.200 s, sync=1.450 s, total=46.800 s; sync files=40, longest=1.250 s, average=0.036 s; "
				+ "distance=131072 kB, estimate=131072 kB; lsn=0/22000028, redo lsn=0/20000060",
				null, null);

		ResultSetTableModel ckptRstm = parser.buildCheckpointsRstm();
		assertEquals(2, ckptRstm.getRowCount(), "Should have 2 checkpoint reason groups (time and wal)");

		// 2. Autovacuum & Autoanalyze
		parser.parseLogRow(t2, null, null, 201, null,
				"automatic aggressive vacuum to prevent wraparound of table \"prod.public.orders\": index scans: 2\n"
				+ "pages: 10 removed, 5000 remain, 4200 scanned (84.00% of total)\n"
				+ "tuples: 120000 removed, 980000 remain, 250000 are dead but not yet removable, oldest xmin: 887766\n"
				+ "buffer usage: 8400 hits, 1600 misses, 900 dirtied\n"
				+ "avg read rate: 12.500 MB/s, avg write rate: 7.200 MB/s\n"
				+ "WAL usage: 4500 records, 300 full page images, 2097152 bytes\n"
				+ "system usage: CPU: user: 1.20 s, system: 0.30 s, elapsed: 14.50 s",
				null, null);

		parser.parseLogRow(t3, null, null, 202, null,
				"automatic analyze of table \"prod.public.orders\"\n"
				+ "buffer usage: 600 hits, 50 misses, 5 dirtied\n"
				+ "avg read rate: 4.500 MB/s, avg write rate: 0.400 MB/s\n"
				+ "system usage: CPU: user: 0.10 s, system: 0.05 s, elapsed: 0.50 s",
				null, null);

		ResultSetTableModel vacRstm = parser.buildAutovacuumRstm(50);
		assertEquals(1, vacRstm.getRowCount(), "Both vacuum and analyze on prod.public.orders should aggregate into 1 row");
		assertEquals("prod.public.orders", vacRstm.getValueAsString(0, "table_name"), "table_name");
		assertEquals(1, vacRstm.getValueAsInteger(0, "vacuum_count"), "vacuum_count");
		assertEquals(1, vacRstm.getValueAsInteger(0, "wraparound_count"), "wraparound_count");
		assertEquals(1, vacRstm.getValueAsInteger(0, "analyze_count"), "analyze_count");
		assertEquals(120000L, vacRstm.getValueAsLong(0, "tuples_removed__sum"), "tuples_removed__sum");
		assertEquals(250000L, vacRstm.getValueAsLong(0, "dead_not_removable__max"), "dead_not_removable__max");
		assertEquals(15.0, vacRstm.getValueAsDouble(0, "elapsed_sec__sum"), "elapsed_sec__sum (14.50 + 0.50)");

		// 3. Temporary files
		parser.parseLogRow(t2, "app_user", "prod", 301, "billing-svc",
				"temporary file: path \"base/pgsql_tmp/pgsql_tmp301.0\", size 52428800",
				null, "SELECT customer_id, sum(amount) FROM invoices WHERE region_id = 42 GROUP BY 1 ORDER BY 2 DESC");
		parser.parseLogRow(t3, "app_user", "prod", 301, "billing-svc",
				"temporary file: path \"base/pgsql_tmp/pgsql_tmp301.1\", size 104857600",
				null, "SELECT customer_id, sum(amount) FROM invoices WHERE region_id = 99 GROUP BY 1 ORDER BY 2 DESC");

		ResultSetTableModel tempRstm = parser.buildTempFilesRstm(50);
		assertEquals(1, tempRstm.getRowCount(), "Normalized temp file queries should group into 1 row");
		assertEquals(2, tempRstm.getValueAsInteger(0, "temp_file_count"), "temp_file_count");
		assertEquals(150.0, tempRstm.getValueAsDouble(0, "size_mb__sum"), "size_mb__sum (50 + 100 MB)");
		assertEquals(100.0, tempRstm.getValueAsDouble(0, "size_mb__max"), "size_mb__max (100 MB)");

		// 4. Lock waits
		parser.parseLogRow(t2, "app_user", "prod", 401, "order-api",
				"process 401 still waiting for ShareLock on transaction 998877 after 1002.500 ms",
				"Process holding the lock: 400. Wait queue: 401.",
				"UPDATE orders SET status = 'PAID' WHERE order_id = 1001");
		parser.parseLogRow(t3, "app_user", "prod", 401, "order-api",
				"process 401 acquired ShareLock on transaction 998877 after 3500.250 ms",
				null,
				"UPDATE orders SET status = 'PAID' WHERE order_id = 1001");

		ResultSetTableModel lockSumRstm  = parser.buildLockWaitsSummaryRstm();
		ResultSetTableModel lockRowsRstm = parser.buildLockWaitDetailsRstm(25);
		assertEquals(2, lockSumRstm.getRowCount(), "Should have 'still waiting' and 'acquired' groups");
		assertEquals(2, lockRowsRstm.getRowCount(), "Should have 2 individual lock wait detail rows");
		assertEquals(3500.3, lockRowsRstm.getValueAsDouble(0, "wait_ms"), "Longest lock wait should be sorted first");

		// 5. Slow queries & auto_explain
		parser.parseLogRow(t2, "report_user", "prod", 501, "metabase",
				"duration: 2500.400 ms  statement: SELECT count(*) FROM events WHERE created_at > '2026-01-01'",
				null, null);
		parser.parseLogRow(t3, "report_user", "prod", 501, "metabase",
				"duration: 3499.600 ms  statement: SELECT count(*) FROM events WHERE created_at > '2026-02-01'",
				null, null);
		parser.parseLogRow(t3, "app_user", "prod", 502, "order-api",
				"duration: 1800.000 ms  plan:\nQuery Text: SELECT * FROM orders WHERE customer_id = 123\nSeq Scan on orders  (cost=0.00..1250.00 rows=10 width=64)",
				null, null);

		ResultSetTableModel slowRstm = parser.buildSlowQueriesRstm(50);
		assertEquals(2, slowRstm.getRowCount(), "Should have 2 slow query groups (statement group + auto_explain group)");
		assertEquals(2, slowRstm.getValueAsInteger(0, "exec_count"), "First group should have 2 executions");
		assertEquals(6.0, slowRstm.getValueAsDouble(0, "duration_sec__sum"), "2500.4 + 3499.6 ms = 6.00 s");
		assertEquals(1, slowRstm.getValueAsInteger(1, "has_plan_count"), "Second group should have 1 auto_explain plan");

		System.out.println("  [OK] testBgParserAllCategories passed");
	}

	public static void testPostgresErrorLogDsrEndToEndWithH2()
	throws Exception
	{
		try (DbxConnection conn = DbxConnection.createDbxConnection(DriverManager.getConnection("jdbc:h2:mem:pgerrlog_test;DB_CLOSE_DELAY=-1")))
		{
			try (Statement st = conn.createStatement())
			{
				st.execute("CREATE TABLE \"CmErrorLog_abs\" ("
						+ "\"SessionSampleTime\" TIMESTAMP, "
						+ "\"log_time\" TIMESTAMP, "
						+ "\"user_name\" VARCHAR(100), "
						+ "\"database_name\" VARCHAR(100), "
						+ "\"process_id\" INT, "
						+ "\"connection_from\" VARCHAR(100), "
						+ "\"error_severity\" VARCHAR(30), "
						+ "\"sql_state_code\" VARCHAR(10), "
						+ "\"sql_state_code_desc\" VARCHAR(200), "
						+ "\"message\" VARCHAR(4000), "
						+ "\"detail\" VARCHAR(2000), "
						+ "\"hint\" VARCHAR(1000), "
						+ "\"query\" VARCHAR(2000), "
						+ "\"application_name\" VARCHAR(100)"
						+ ")");

				st.execute("CREATE TABLE \"MonSessionDbmsConfig\" ("
						+ "\"SessionStartTime\" TIMESTAMP, "
						+ "\"ParameterName\" VARCHAR(100), "
						+ "\"CurrentValue\" VARCHAR(200)"
						+ ")");

				st.execute("INSERT INTO \"MonSessionDbmsConfig\" VALUES "
						+ "('2026-11-18 00:00:00', 'log_checkpoints', 'on'), "
						+ "('2026-11-18 00:00:00', 'log_lock_waits', 'off'), "
						+ "('2026-11-18 00:00:00', 'log_temp_files', '-1'), "
						+ "('2026-11-18 00:00:00', 'log_autovacuum_min_duration', '0')");
			}

			String ins = "INSERT INTO \"CmErrorLog_abs\" VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
			try (PreparedStatement ps = conn.prepareStatement(ins))
			{
				Timestamp ts = Timestamp.valueOf("2026-11-18 12:00:00");
				// 1 ERROR row
				ps.setTimestamp(1, ts);
				ps.setTimestamp(2, ts);
				ps.setString(3, "app_user");
				ps.setString(4, "prod");
				ps.setInt(5, 1001);
				ps.setString(6, "10.0.0.5:54321");
				ps.setString(7, "ERROR");
				ps.setString(8, "40P01");
				ps.setString(9, "deadlock_detected");
				ps.setString(10, "deadlock detected");
				ps.setString(11, "Process 1001 waits for ShareLock on transaction 555; blocked by process 1002.");
				ps.setString(12, "See server log for query details.");
				ps.setString(13, "UPDATE accounts SET balance = balance - 10 WHERE id = 1");
				ps.setString(14, "payment-svc");
				ps.executeUpdate();

				// 1 PANIC, 1 FATAL, 1 WARNING row (in addition to ERROR above) to verify severity ordering & badges
				ps.setTimestamp(2, Timestamp.valueOf("2026-11-18 12:00:01"));
				ps.setString(7, "WARNING");
				ps.setString(8, "01000");
				ps.setString(9, "warning");
				ps.setString(10, "nonstandard use of escape in a string literal");
				ps.setString(11, null);
				ps.setString(12, null);
				ps.setString(13, null);
				ps.executeUpdate();

				ps.setTimestamp(2, Timestamp.valueOf("2026-11-18 12:00:02"));
				ps.setString(7, "FATAL");
				ps.setString(8, "28P01");
				ps.setString(9, "invalid_password");
				ps.setString(10, "password authentication failed for user \"app_user\"");
				ps.executeUpdate();

				ps.setTimestamp(2, Timestamp.valueOf("2026-11-18 12:00:03"));
				ps.setString(7, "PANIC");
				ps.setString(8, "XX000");
				ps.setString(9, "internal_error");
				ps.setString(10, "could not locate a valid checkpoint record");
				ps.executeUpdate();

				// 1 Checkpoint Complete row with slow fsync
				ps.setTimestamp(2, ts);
				ps.setString(7, "LOG");
				ps.setString(8, "00000");
				ps.setString(9, "successful_completion");
				ps.setString(10, "checkpoint complete: wrote 500 buffers (3.1%); 0 WAL file(s) added, 0 removed, 1 recycled; "
						+ "write=5.100 s, sync=1.800 s, total=6.950 s; sync files=10, longest=1.500 s, average=0.180 s; distance=16384 kB, estimate=16384 kB");
				ps.setString(11, null);
				ps.setString(12, null);
				ps.setString(13, null);
				ps.executeUpdate();

				// 1 Autovacuum row
				ps.setString(10, "automatic vacuum to prevent wraparound of table \"prod.public.ledger\": index scans: 1\n"
						+ "pages: 0 removed, 2000 remain\n"
						+ "tuples: 5000 removed, 100000 remain, 150000 are dead but not yet removable\n"
						+ "buffer usage: 1000 hits, 200 misses, 50 dirtied\n"
						+ "WAL usage: 300 records, 20 full page images, 163840 bytes\n"
						+ "system usage: CPU: user: 0.20 s, system: 0.05 s, elapsed: 2.10 s");
				ps.executeUpdate();
			}

			DailySummaryReportDefault report = new DailySummaryReportDefault();
			PostgresErrorLog entry = new PostgresErrorLog(report);
			entry.create(conn, "pg-test-srv", new Configuration(), new Configuration());

			assertTrue(entry.getCountRstm() != null && entry.getCountRstm().getRowCount() == 4, "Should have 4 error/warning groups (PANIC, FATAL, ERROR, WARNING)");
			assertTrue(entry.getCheckpointsRstm() != null && entry.getCheckpointsRstm().getRowCount() == 1, "Should have 1 checkpoint group");
			assertTrue(entry.getAutovacuumRstm() != null && entry.getAutovacuumRstm().getRowCount() == 1, "Should have 1 autovacuum group");
			assertEquals(3, entry.getVerdicts().size(), "Should generate 3 verdicts (slow fsync, anti-wraparound vacuum, and unremovable dead tuples)");

			StringWriter sw = new StringWriter();
			entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
			String html = sw.toString();

			assertTrue(html.contains("Logged Checkpoints"), "HTML should contain Checkpoints section");
			assertTrue(html.contains("Logged Autovacuum"), "HTML should contain Autovacuum section");
			assertTrue(html.contains("log_lock_waits = on"), "HTML should suggest enabling log_lock_waits");
			assertTrue(!html.contains("<user>") && !html.contains("<project>"), "HTML must not contain unescaped <user> or <project> tags");

			// Verify error_severity badges (matching ReportChartAbstract.SEVERITY_COLORS) in both _countRstm and _rowsRstm
			assertTrue(html.contains("background-color:#7e22ce; color:#ffffff;'>PANIC</span>"),   "PANIC badge should be purple (#7e22ce) with white text");
			assertTrue(html.contains("background-color:#dc2626; color:#ffffff;'>FATAL</span>"),   "FATAL badge should be red (#dc2626) with white text");
			assertTrue(html.contains("background-color:#fb923c; color:#000000;'>ERROR</span>"),   "ERROR badge should be orange (#fb923c) with black text");
			assertTrue(html.contains("background-color:#facc15; color:#000000;'>WARNING</span>"), "WARNING badge should be yellow (#facc15) with black text");
			assertTrue(html.contains("sorttable_customkey='1'"), "PANIC cell should have sorttable_customkey='1'");
			assertTrue(html.contains("sorttable_customkey='2'"), "FATAL cell should have sorttable_customkey='2'");
			assertTrue(html.contains("sorttable_customkey='3'"), "ERROR cell should have sorttable_customkey='3'");
			assertTrue(html.contains("sorttable_customkey='4'"), "WARNING cell should have sorttable_customkey='4'");

			// Verify short mail HTML also gets inline-styled badges
			StringWriter shortSw = new StringWriter();
			entry.writeMessageText(shortSw, MessageType.SHORT_MESSAGE);
			String shortHtml = shortSw.toString();
			assertTrue(shortHtml.contains("background-color:#dc2626; color:#ffffff;'>FATAL</span>"), "Short mail HTML must also render inline-styled severity badges");

			// Verify LLM digest stays plain text (no <span> HTML injected into _countRstm cells)
			String digest = entry.getLlmDigest();
			assertTrue(digest != null && digest.contains("PANIC") && !digest.contains("<span"), "LLM digest must contain plain severity text without HTML tags");
		}
		System.out.println("  [OK] testPostgresErrorLogDsrEndToEndWithH2 passed");
	}

	private static java.util.List<Object> createLogRow(Timestamp ts, String severity, String sqlState, String message)
	{
		return createLogRow(ts, severity, sqlState, message, null);
	}

	private static java.util.List<Object> createLogRow(Timestamp ts, String severity, String sqlState, String message, Long queryId)
	{
		CloudLogEntry entry = new CloudLogEntry();
		entry.setLogTime(ts);
		entry.setErrorSeverity(severity);
		entry.setSqlStateCode(sqlState);
		entry.setMessage(message);
		entry.setQueryId(queryId);
		entry.setLogfile("postgres.log");
		return entry.toPostgresCmErrorLogRow();
	}

	public static void testCmErrorLogLiveTrendGraphs()
	throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));

		CmErrorLog cm = new CmErrorLog(CounterController.getInstance(), null);

		TrendGraphDataPoint sevGraph       = cm.getTrendGraphData(CmErrorLog.GRAPH_NAME_SEVERITY_COUNT);
		TrendGraphDataPoint sevPerSecGraph = cm.getTrendGraphData(CmErrorLog.GRAPH_NAME_SEVERITY_PER_SEC);
		TrendGraphDataPoint opsGraph       = cm.getTrendGraphData(CmErrorLog.GRAPH_NAME_OPERATIONAL_EVENTS);
		TrendGraphDataPoint opsPerSecGraph = cm.getTrendGraphData(CmErrorLog.GRAPH_NAME_OPERATIONAL_PER_SEC);
		assertTrue(sevGraph       != null, "SeverityCount trend graph should be registered on CmErrorLog");
		assertTrue(sevPerSecGraph != null, "SeverityPerSec trend graph should be registered on CmErrorLog");
		assertTrue(opsGraph       != null, "OperationalEvents trend graph should be registered on CmErrorLog");
		assertTrue(opsPerSecGraph != null, "OperationalEventsPerSec trend graph should be registered on CmErrorLog");

		try (DbxConnection conn = DbxConnection.createDbxConnection(DriverManager.getConnection("jdbc:h2:mem:pgerrlog_graph_test;DB_CLOSE_DELAY=-1")))
		{
			CounterController.getInstance().setMonConnection(conn);
			String schemaSql = "SELECT "
					+ "CAST(NULL AS TIMESTAMP) AS \"log_time\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"user_name\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"database_name\", "
					+ "CAST(NULL AS INT) AS \"process_id\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"connection_from\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"session_id\", "
					+ "CAST(NULL AS BIGINT) AS \"session_line_num\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"command_tag\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"session_start_time\", "
					+ "CAST(NULL AS VARCHAR(32)) AS \"virtual_transaction_id\", "
					+ "CAST(NULL AS VARCHAR(32)) AS \"transaction_id\", "
					+ "CAST(NULL AS VARCHAR(15)) AS \"error_severity\", "
					+ "CAST(NULL AS VARCHAR(15)) AS \"sql_state_code\", "
					+ "CAST(NULL AS VARCHAR(60)) AS \"sql_state_code_desc\", "
					+ "CAST(NULL AS VARCHAR(4000)) AS \"message\", "
					+ "CAST(NULL AS VARCHAR(512)) AS \"detail\", "
					+ "CAST(NULL AS VARCHAR(512)) AS \"hint\", "
					+ "CAST(NULL AS VARCHAR(4000)) AS \"internal_query\", "
					+ "CAST(NULL AS INT) AS \"internal_query_pos\", "
					+ "CAST(NULL AS VARCHAR(512)) AS \"context\", "
					+ "CAST(NULL AS VARCHAR(4000)) AS \"query\", "
					+ "CAST(NULL AS BIGINT) AS \"query_pos\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"location\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"application_name\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"backend_type\", "
					+ "CAST(NULL AS INT) AS \"leader_pid\", "
					+ "CAST(NULL AS BIGINT) AS \"query_id\", "
					+ "CAST(NULL AS VARCHAR(128)) AS \"pg_current_logfile\" "
					+ "WHERE 1=2";

			// 1. First sample: should NOT populate trend graphs (avoids startup log backlog spike)
			CounterSample firstSample = new CounterSample("test1", true, new String[0], null);
			firstSample.getSample(cm, conn, schemaSql, null);
			firstSample.addRow(cm, createLogRow(
					Timestamp.valueOf("2026-11-18 12:00:00"), "ERROR", "40P01", "deadlock detected"));
			cm.localCalculation(firstSample);
			cm.updateGraphData();
			assertTrue(!sevGraph.hasData(), "First time sample should not emit fake backlog spike into SeverityCount graph");

			// 2. Second sample (live monitoring, 10s interval): 1 ERROR, 1 WARNING, 5 LOG (checkpoint, autovacuum, autoanalyze, temp file, slow query)
			cm.setFirstTimeSample(false);
			CounterSample secondSample = new CounterSample("test2", true, new String[0], firstSample);
			secondSample.getSample(cm, conn, schemaSql, null);
			secondSample.setSampleInterval(10_000L); // 10 seconds -> 1 event = 0.10/sec, 5 events = 0.50/sec
			Timestamp ts2 = Timestamp.valueOf("2026-11-18 12:01:00");
			secondSample.addRow(cm, createLogRow(ts2, "ERROR", "23505", "duplicate key value"));
			secondSample.addRow(cm, createLogRow(ts2, "WARNING", "01000", "nonstandard use of \\\\ in a string literal"));
			secondSample.addRow(cm, createLogRow(ts2, "LOG", "00000",
					"checkpoint complete: wrote 100 buffers (1.0%); 0 WAL file(s) added, 0 removed, 1 recycled; write=1.000 s, sync=0.010 s, total=1.020 s; sync files=5, longest=0.005 s, average=0.002 s; distance=1024 kB, estimate=1024 kB"));
			secondSample.addRow(cm, createLogRow(ts2, "LOG", "00000",
					"automatic vacuum of table \"prod.public.t1\": index scans: 0"));
			secondSample.addRow(cm, createLogRow(ts2, "LOG", "00000",
					"automatic analyze of table \"prod.public.t1\""));
			secondSample.addRow(cm, createLogRow(ts2, "LOG", "00000",
					"temporary file: path \"base/pgsql_tmp/1\", size 10485760"));
			secondSample.addRow(cm, createLogRow(ts2, "LOG", "00000",
					"duration: 1500.000 ms  statement: SELECT 1"));

			cm.localCalculation(secondSample);
			cm.updateGraphData();

			Double[] sevData = sevGraph.getData();
			// [PANIC, FATAL, ERROR, WARNING, LOG]
			assertEquals(Arrays.asList(0.0, 0.0, 1.0, 1.0, 5.0), Arrays.asList(sevData), "SeverityCount graph data on sample 2");
			assertEquals(Arrays.asList(0.0, 0.0, 0.1, 0.1, 0.5), Arrays.asList(sevPerSecGraph.getData()), "SeverityPerSec graph data on sample 2 (10s interval)");

			Double[] opsData = opsGraph.getData();
			// [Checkpoints, Autovacuums, Autoanalyzes, TempFiles, LockWaits, SlowQueries]
			assertEquals(Arrays.asList(1.0, 1.0, 1.0, 1.0, 0.0, 1.0), Arrays.asList(opsData), "OperationalEvents graph data on sample 2");
			assertEquals(Arrays.asList(0.1, 0.1, 0.1, 0.1, 0.0, 0.1), Arrays.asList(opsPerSecGraph.getData()), "OperationalEventsPerSec graph data on sample 2 (10s interval)");

			// 3. Third sample (quiet sample with 0 rows): must reset graph points to 0.0 instead of keeping sample 2's values!
			CounterSample thirdSample = new CounterSample("test3", true, new String[0], secondSample);
			thirdSample.getSample(cm, conn, schemaSql, null);
			thirdSample.setSampleInterval(10_000L);
			cm.localCalculation(thirdSample);
			cm.updateGraphData();

			assertEquals(Arrays.asList(0.0, 0.0, 0.0, 0.0, 0.0), Arrays.asList(sevGraph.getData()), "Quiet sample 3 must zero SeverityCount");
			assertEquals(Arrays.asList(0.0, 0.0, 0.0, 0.0, 0.0), Arrays.asList(sevPerSecGraph.getData()), "Quiet sample 3 must zero SeverityPerSec");
			assertEquals(Arrays.asList(0.0, 0.0, 0.0, 0.0, 0.0, 0.0), Arrays.asList(opsGraph.getData()), "Quiet sample 3 must zero OperationalEvents");
			assertEquals(Arrays.asList(0.0, 0.0, 0.0, 0.0, 0.0, 0.0), Arrays.asList(opsPerSecGraph.getData()), "Quiet sample 3 must zero OperationalEventsPerSec");
		}
		System.out.println("  [OK] testCmErrorLogLiveTrendGraphs passed");
	}

	public static void testAutoExplainPlanCaching()
	throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));

		ExecPlanCache prevCache = ExecPlanCache.hasInstance() ? ExecPlanCache.getInstance() : null;
		ExecPlanCachePostgres cache = new ExecPlanCachePostgres(null);
		ExecPlanCache.setInstance(cache);
		try
		{
			// 1. Direct ExecPlanCache null/blank safety on ConcurrentHashMap
			assertEquals(null, cache.setPlan(null, "plan"), "setPlan(null, ...) must return null without NPE");
			assertEquals(null, cache.setPlan("", "plan"), "setPlan(\"\", ...) must return null without NPE");
			assertEquals(null, cache.setPlan("   ", "plan"), "setPlan(blank, ...) must return null without NPE");
			assertEquals(null, cache.setPlan("123", null), "setPlan(..., null) must return null without NPE");
			assertEquals(null, cache.getPlan(null), "getPlan(null) must return null without NPE");
			assertEquals(false, cache.isPlanCached(null), "isPlanCached(null) must return false without NPE");
			assertEquals(0, cache.size(), "ExecPlanCache must remain empty after null/blank inputs");

			// 2. CmErrorLog.localCalculation() with auto_explain messages
			CmErrorLog cm = new CmErrorLog(CounterController.getInstance(), null);
			cm.setFirstTimeSample(false);

			try (DbxConnection conn = DbxConnection.createDbxConnection(DriverManager.getConnection("jdbc:h2:mem:pgerrlog_autoexplain_test;DB_CLOSE_DELAY=-1")))
			{
				CounterController.getInstance().setMonConnection(conn);
				String schemaSql = "SELECT "
						+ "CAST(NULL AS TIMESTAMP) AS \"log_time\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"user_name\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"database_name\", "
						+ "CAST(NULL AS INT) AS \"process_id\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"connection_from\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"session_id\", "
						+ "CAST(NULL AS BIGINT) AS \"session_line_num\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"command_tag\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"session_start_time\", "
						+ "CAST(NULL AS VARCHAR(32)) AS \"virtual_transaction_id\", "
						+ "CAST(NULL AS VARCHAR(32)) AS \"transaction_id\", "
						+ "CAST(NULL AS VARCHAR(15)) AS \"error_severity\", "
						+ "CAST(NULL AS VARCHAR(15)) AS \"sql_state_code\", "
						+ "CAST(NULL AS VARCHAR(60)) AS \"sql_state_code_desc\", "
						+ "CAST(NULL AS VARCHAR(4000)) AS \"message\", "
						+ "CAST(NULL AS VARCHAR(512)) AS \"detail\", "
						+ "CAST(NULL AS VARCHAR(512)) AS \"hint\", "
						+ "CAST(NULL AS VARCHAR(4000)) AS \"internal_query\", "
						+ "CAST(NULL AS INT) AS \"internal_query_pos\", "
						+ "CAST(NULL AS VARCHAR(512)) AS \"context\", "
						+ "CAST(NULL AS VARCHAR(4000)) AS \"query\", "
						+ "CAST(NULL AS BIGINT) AS \"query_pos\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"location\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"application_name\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"backend_type\", "
						+ "CAST(NULL AS INT) AS \"leader_pid\", "
						+ "CAST(NULL AS BIGINT) AS \"query_id\", "
						+ "CAST(NULL AS VARCHAR(128)) AS \"pg_current_logfile\" "
						+ "WHERE 1=2";

				CounterSample sample = new CounterSample("autoexplain", true, new String[0], null);
				sample.getSample(cm, conn, schemaSql, null);
				sample.setSampleInterval(10_000L);
				Timestamp ts = Timestamp.valueOf("2026-11-27 00:01:47");

				// Row A: auto_explain without 'Query Identifier' and query_id=null (the exact NPE case!)
				String planNoQueryId = "duration: 1205.123 ms  plan:\n"
						+ "Query Text: SELECT count(*) FROM pg_class\n"
						+ "Aggregate  (cost=12.50..12.51 rows=1 width=8)\n";
				sample.addRow(cm, createLogRow(ts, "LOG", "00000", planNoQueryId, null));

				// Row B: auto_explain without 'Query Identifier' and query_id=0 -> should NOT cache under "0"
				sample.addRow(cm, createLogRow(ts, "LOG", "00000", planNoQueryId, Long.valueOf(0L)));

				// Row C: auto_explain without 'Query Identifier', but CSV/JSON log row has query_id=-777888999000111222
				String planRowQueryId = "duration: 2105.456 ms  plan:\n"
						+ "Query Text: SELECT * FROM orders WHERE id = 42\n"
						+ "Index Scan using orders_pkey on orders  (cost=0.42..8.44 rows=1 width=64)\n";
				sample.addRow(cm, createLogRow(ts, "LOG", "00000", planRowQueryId, Long.valueOf(-777888999000111222L)));

				// Row D: auto_explain WITH 'Query Identifier' in plan text (log_verbose=on) and query_id=null
				String planInlineQueryId = "duration: 4001.386 ms  plan:\n"
						+ "Query Text: select pg_sleep(4)\n"
						+ "Result  (cost=0.00..0.03 rows=1 width=4)\n"
						+ "Query Identifier: -3416356442043621232\n";
				sample.addRow(cm, createLogRow(ts, "LOG", "00000", planInlineQueryId, null));

				cm.localCalculation(sample);
				cm.updateGraphData();

				assertEquals(2, cache.size(), "Only the 2 plans with valid query identifiers should be cached");
				assertEquals(planRowQueryId, cache.getPlan("-777888999000111222"), "Row query_id fallback should cache plan");
				assertEquals(planInlineQueryId, cache.getPlan("-3416356442043621232"), "Inline Query Identifier should cache plan");
				assertEquals(false, cache.isPlanCached("0"), "query_id=0 must not be cached");
				assertEquals(2L, cm.getAutoExplainMissingQueryIdCount(), "Rows A and B lacked valid Query Identifier");

				List<String> runtimeWarnings = cm.getConfigWarnings();
				assertTrue(runtimeWarnings != null && !runtimeWarnings.isEmpty(), "CmErrorLog should expose a runtime config warning when auto_explain plans lack Query Identifier");
				assertTrue(runtimeWarnings.get(0).contains("2 auto_explain plan(s)") && runtimeWarnings.get(0).contains("auto_explain.log_verbose = on"),
						"Runtime warning should report skipped count and log_verbose fix, got: " + runtimeWarnings.get(0));

				cm.clear();
				assertEquals(0L, cm.getAutoExplainMissingQueryIdCount(), "clear() should reset skipped auto_explain count");
				assertEquals(null, cm.getConfigWarnings(), "With count=0 and no misconfigured DbmsConfig, warnings should be null");

				TrendGraphDataPoint opsGraph = cm.getTrendGraphData(CmErrorLog.GRAPH_NAME_OPERATIONAL_EVENTS);
				assertEquals(4.0, opsGraph.getData()[5], "All 4 slow query duration rows should be counted without aborting localCalculation");

				// 3. lowOnMemoryHandler() must keep fresh entries (< 60 min) and evict expired ones
				cache.lowOnMemoryHandler();
				assertEquals(2, cache.size(), "Freshly cached plans must not be evicted by lowOnMemoryHandler()");

				Configuration tempConf = Configuration.getInstance(Configuration.USER_TEMP);
				tempConf.setProperty(ExecPlanCache.PROPKEY_lowOnMememory_removeAgeMinutes, 0);
				try
				{
					cache.lowOnMemoryHandler();
					assertEquals(0, cache.size(), "Plans at/above removeAgeInMinutes=0 should be evicted by lowOnMemoryHandler()");
				}
				finally
				{
					tempConf.remove(ExecPlanCache.PROPKEY_lowOnMememory_removeAgeMinutes);
				}
			}
		}
		finally
		{
			ExecPlanCache.setInstance(prevCache);
		}
		System.out.println("  [OK] testAutoExplainPlanCaching passed");
	}

	public static void testAutoExplainJsonXmlQueryTextParsing()
	{
		PostgresErrorLogBgParser parser = new PostgresErrorLogBgParser();
		Timestamp ts = Timestamp.valueOf("2026-12-01 22:00:00");

		// JSON auto_explain plan with escaped quotes and newline in Query Text
		String jsonPlan = "duration: 13250.500 ms  plan:\n"
				+ "{\n"
				+ "  \"Query Text\": \"SELECT \\\"id\\\" FROM orders\\nWHERE total > 100\",\n"
				+ "  \"Plan\": {\n"
				+ "    \"Node Type\": \"Seq Scan\",\n"
				+ "    \"Relation Name\": \"orders\"\n"
				+ "  },\n"
				+ "  \"Query Identifier\": -123456789\n"
				+ "}";
		parser.parseLogRow(ts, "app", "prod", 101, "api", jsonPlan, null, null);

		// XML auto_explain plan with XML entities
		String xmlPlan = "duration: 2400.000 ms  plan:\n"
				+ "<explain xmlns=\"http://www.postgresql.org/2009/explain\">\n"
				+ "  <Query-Text>SELECT * FROM items WHERE price &gt; 50 AND status &lt;&gt; 'X'</Query-Text>\n"
				+ "  <Plan><Node-Type>Seq Scan</Node-Type></Plan>\n"
				+ "</explain>";
		parser.parseLogRow(ts, "app", "prod", 102, "api", xmlPlan, null, null);

		// YAML auto_explain plan with quoted Query Text
		String yamlPlan = "duration: 4100.000 ms  plan:\n"
				+ "Query Text: \"select pg_sleep(4)\\n\"\n"
				+ "Plan:\n"
				+ "  Node Type: \"Result\"\n";
		parser.parseLogRow(ts, "app", "prod", 103, "api", yamlPlan, null, null);

		ResultSetTableModel slowRstm = parser.buildSlowQueriesRstm(50);
		assertEquals(3, slowRstm.getRowCount(), "Should have 3 distinct auto_explain groups (JSON, YAML, XML)");

		// Sorted by duration_sec__sum descending: JSON (13.25s), YAML (4.10s), XML (2.40s)
		assertEquals("SELECT \"id\" FROM orders\nWHERE total > 100", slowRstm.getValueAsString(0, "example_query"), "JSON auto_explain Query Text should be extracted and unescaped");
		assertEquals(1, slowRstm.getValueAsInteger(0, "has_plan_count"), "JSON row should have has_plan_count=1");
		assertEquals("select pg_sleep(4)", slowRstm.getValueAsString(1, "example_query"), "YAML auto_explain Query Text should be unquoted/unescaped");
		assertEquals("SELECT * FROM items WHERE price > 50 AND status <> 'X'", slowRstm.getValueAsString(2, "example_query"), "XML auto_explain Query-Text should be extracted and unescaped");

		System.out.println("  [OK] testAutoExplainJsonXmlQueryTextParsing passed");
	}

	private static void insertPgSetting(PreparedStatement ps, String name, String setting)
	throws Exception
	{
		ps.setString(1, name);
		ps.setString(2, setting);
		ps.executeUpdate();
	}

	private static DbmsConfigIssue findIssueByCfg(List<DbmsConfigIssue> issues, String cfgName)
	{
		for (DbmsConfigIssue i : issues)
			if (cfgName.equals(i.getConfigName()))
				return i;
		return null;
	}

	public static void testPostgresConfigAutoExplainIssuesAndCmWarnings()
	throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));

		IDbmsConfig prevCfg = DbmsConfigManager.hasInstance() ? DbmsConfigManager.getInstance() : null;
		try (DbxConnection conn = new PostgresConnection(DriverManager.getConnection("jdbc:h2:mem:pg_autoexplain_cfg_test;DB_CLOSE_DELAY=-1"))
		{
			@Override public long getDbmsVersionNumber() { return Ver.ver(16); }
		})
		{
			conn.setDbmsVersionInfo(new DbmsVersionInfoPostgres(Ver.ver(16)));
			try (Statement st = conn.createStatement())
			{
				st.execute("CREATE SCHEMA IF NOT EXISTS pg_catalog");
				st.execute("CREATE TABLE pg_catalog.pg_settings ("
						+ "name VARCHAR(255), setting VARCHAR(255), unit VARCHAR(64), category VARCHAR(255), "
						+ "short_desc VARCHAR(512), extra_desc VARCHAR(512), context VARCHAR(64), vartype VARCHAR(64), "
						+ "source VARCHAR(64), min_val VARCHAR(64), max_val VARCHAR(64), enumvals VARCHAR(255), "
						+ "boot_val VARCHAR(255), reset_val VARCHAR(255), sourcefile VARCHAR(255), sourceline INT)");
			}

			String insSql = "INSERT INTO pg_catalog.pg_settings (name, setting, category, context, vartype, source, boot_val, reset_val) "
					+ "VALUES (?, ?, 'Customized Options', 'sighup', 'string', 'configuration file', '', '')";
			Timestamp ts = Timestamp.valueOf("2026-12-01 23:00:00");

			// Scenario A: User's exact config (log_min_duration=1000, log_verbose=off, log_analyze=on, log_buffers=off, log_settings=off, log_format=text, log_level=log)
			try (PreparedStatement ps = conn.prepareStatement(insSql))
			{
				insertPgSetting(ps, "shared_preload_libraries",      "auto_explain, pg_stat_statements");
				insertPgSetting(ps, "compute_query_id",              "auto");
				insertPgSetting(ps, "auto_explain.log_min_duration", "1000");
				insertPgSetting(ps, "auto_explain.log_verbose",      "off");
				insertPgSetting(ps, "auto_explain.log_analyze",      "on");
				insertPgSetting(ps, "auto_explain.log_buffers",      "off");
				insertPgSetting(ps, "auto_explain.log_settings",     "off");
				insertPgSetting(ps, "auto_explain.log_format",       "text");
				insertPgSetting(ps, "auto_explain.log_level",        "log");
				insertPgSetting(ps, "auto_explain.sample_rate",      "1");
			}

			PostgresConfig pgCfgA = new PostgresConfig();
			DbmsConfigManager.setInstance(pgCfgA);
			pgCfgA.initialize(conn, false, false, ts);

			List<DbmsConfigIssue> issuesA = pgCfgA.getConfigIssues();
			DbmsConfigIssue verboseIss  = findIssueByCfg(issuesA, "auto_explain.log_verbose");
			DbmsConfigIssue buffersIss  = findIssueByCfg(issuesA, "auto_explain.log_buffers");
			DbmsConfigIssue settingsIss = findIssueByCfg(issuesA, "auto_explain.log_settings");
			DbmsConfigIssue formatIss   = findIssueByCfg(issuesA, "auto_explain.log_format");
			assertTrue(verboseIss  != null && verboseIss.getSeverity()  == Severity.WARNING, "Scenario A: log_verbose=off must raise WARNING");
			assertTrue(buffersIss  != null && buffersIss.getSeverity()  == Severity.INFO,    "Scenario A: log_analyze=on + log_buffers=off must raise INFO");
			assertTrue(settingsIss != null && settingsIss.getSeverity() == Severity.INFO,    "Scenario A: log_settings=off must raise INFO");
			assertTrue(formatIss   != null && formatIss.getSeverity()   == Severity.INFO,    "Scenario A: log_format=text must raise INFO");
			assertEquals(null, findIssueByCfg(issuesA, "compute_query_id"),              "Scenario A: compute_query_id=auto with pgss must not warn");
			assertEquals(null, findIssueByCfg(issuesA, "auto_explain.log_min_duration"), "Scenario A: log_min_duration=1000 must not warn");
			assertEquals(null, findIssueByCfg(issuesA, "auto_explain.log_level"),        "Scenario A: log_level=log must not warn");

			// CM WebUI configWarnings on both CmErrorLog and CmActiveStatements
			CmErrorLog errCm = new CmErrorLog(CounterController.getInstance(), null);
			CmActiveStatements actCm = new CmActiveStatements(CounterController.getInstance(), null);
			List<String> errWarnings = errCm.getConfigWarnings();
			List<String> actWarnings = actCm.getConfigWarnings();
			assertTrue(errWarnings != null && !errWarnings.isEmpty() && errWarnings.get(0).contains("auto_explain.log_verbose") && errWarnings.get(0).contains("\nFix: "),
					"CmErrorLog.getConfigWarnings() must warn about auto_explain.log_verbose=off");
			assertTrue(actWarnings != null && !actWarnings.isEmpty() && actWarnings.get(0).contains("auto_explain.log_verbose"),
					"CmActiveStatements.getConfigWarnings() must warn about auto_explain.log_verbose=off");

			// Scenario B: log_min_duration=0, log_level=notice, compute_query_id=off (no pgss)
			try (Statement st = conn.createStatement()) { st.execute("DELETE FROM pg_catalog.pg_settings"); }
			try (PreparedStatement ps = conn.prepareStatement(insSql))
			{
				insertPgSetting(ps, "shared_preload_libraries",      "auto_explain");
				insertPgSetting(ps, "compute_query_id",              "off");
				insertPgSetting(ps, "auto_explain.log_min_duration", "0");
				insertPgSetting(ps, "auto_explain.log_verbose",      "on");
				insertPgSetting(ps, "auto_explain.log_analyze",      "on");
				insertPgSetting(ps, "auto_explain.log_buffers",      "on");
				insertPgSetting(ps, "auto_explain.log_settings",     "on");
				insertPgSetting(ps, "auto_explain.log_format",       "json");
				insertPgSetting(ps, "auto_explain.log_level",        "notice");
				insertPgSetting(ps, "auto_explain.sample_rate",      "1");
			}
			PostgresConfig pgCfgB = new PostgresConfig();
			DbmsConfigManager.setInstance(pgCfgB);
			pgCfgB.initialize(conn, false, false, ts);
			List<DbmsConfigIssue> issuesB = pgCfgB.getConfigIssues();
			assertTrue(findIssueByCfg(issuesB, "auto_explain.log_min_duration") != null, "Scenario B: log_min_duration=0 must raise WARNING");
			assertTrue(findIssueByCfg(issuesB, "auto_explain.log_level")        != null, "Scenario B: log_level=notice must raise WARNING");
			assertTrue(findIssueByCfg(issuesB, "compute_query_id")              != null, "Scenario B: compute_query_id=off must raise WARNING");

			// Scenario C: Healthy recommended setup -> zero auto_explain issues & null CM warnings
			try (Statement st = conn.createStatement()) { st.execute("DELETE FROM pg_catalog.pg_settings"); }
			try (PreparedStatement ps = conn.prepareStatement(insSql))
			{
				insertPgSetting(ps, "shared_preload_libraries",      "auto_explain, pg_stat_statements");
				insertPgSetting(ps, "compute_query_id",              "on");
				insertPgSetting(ps, "auto_explain.log_min_duration", "1000");
				insertPgSetting(ps, "auto_explain.log_verbose",      "on");
				insertPgSetting(ps, "auto_explain.log_analyze",      "on");
				insertPgSetting(ps, "auto_explain.log_buffers",      "on");
				insertPgSetting(ps, "auto_explain.log_settings",     "on");
				insertPgSetting(ps, "auto_explain.log_format",       "json");
				insertPgSetting(ps, "auto_explain.log_level",        "log");
				insertPgSetting(ps, "auto_explain.sample_rate",      "1");
			}
			PostgresConfig pgCfgC = new PostgresConfig();
			DbmsConfigManager.setInstance(pgCfgC);
			pgCfgC.initialize(conn, false, false, ts);
			for (DbmsConfigIssue iss : pgCfgC.getConfigIssues())
				assertTrue(!iss.getConfigName().startsWith("auto_explain."), "Scenario C must have no auto_explain issues, found: " + iss.getConfigName());
			assertEquals(null, errCm.getConfigWarnings(), "Scenario C: CmErrorLog warnings must be null");
			assertEquals(null, actCm.getConfigWarnings(), "Scenario C: CmActiveStatements warnings must be null");

			// Scenario D: auto_explain disabled (-1) -> zero auto_explain issues & null CM warnings even with log_verbose=off
			try (Statement st = conn.createStatement()) { st.execute("DELETE FROM pg_catalog.pg_settings"); }
			try (PreparedStatement ps = conn.prepareStatement(insSql))
			{
				insertPgSetting(ps, "auto_explain.log_min_duration", "-1");
				insertPgSetting(ps, "auto_explain.log_verbose",      "off");
				insertPgSetting(ps, "auto_explain.log_format",       "text");
			}
			PostgresConfig pgCfgD = new PostgresConfig();
			DbmsConfigManager.setInstance(pgCfgD);
			pgCfgD.initialize(conn, false, false, ts);
			for (DbmsConfigIssue iss : pgCfgD.getConfigIssues())
				assertTrue(!iss.getConfigName().startsWith("auto_explain."), "Scenario D (disabled) must have no auto_explain issues, found: " + iss.getConfigName());
			assertEquals(null, errCm.getConfigWarnings(), "Scenario D: CmErrorLog warnings must be null");
			assertEquals(null, actCm.getConfigWarnings(), "Scenario D: CmActiveStatements warnings must be null");
		}
		finally
		{
			DbmsConfigManager.setInstance(prevCfg);
		}
		System.out.println("  [OK] testPostgresConfigAutoExplainIssuesAndCmWarnings passed");
	}

	public static void testJsonLogTimestampCastInSql()
	throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));

		try (DbxConnection conn = DbxConnection.createDbxConnection(DriverManager.getConnection("jdbc:h2:mem:pg_jsonlog_sql_test;DB_CLOSE_DELAY=-1")))
		{
			CmErrorLogJson cmJson = new CmErrorLogJson(CounterController.getInstance(), null)
			{
				private static final long serialVersionUID = 1L;
				@Override public Timestamp getPreviousSampleTime() { return Timestamp.valueOf("2026-12-01 21:45:00.123"); }
			};
			String sql = cmJson.getSqlForVersion(conn, new DbmsVersionInfoPostgres(Ver.ver(16)));
			assertTrue(sql.contains("cast(entry->>'timestamp' as timestamp(3) with time zone) > '2026-12-01 21:45:00.123'"),
					"JSON log SQL must cast entry->>'timestamp' to timestamptz before comparing, got: " + sql);
		}

		System.out.println("  [OK] testJsonLogTimestampCastInSql passed");
	}

	public static void main(String[] args)
	throws Exception
	{
		System.out.println("Running PostgresErrorLogAnalyticsTest...");
		testBgParserAllCategories();
		testPostgresErrorLogDsrEndToEndWithH2();
		testCmErrorLogLiveTrendGraphs();
		testAutoExplainPlanCaching();
		testAutoExplainJsonXmlQueryTextParsing();
		testPostgresConfigAutoExplainIssuesAndCmWarnings();
		testJsonLogTimestampCastInSql();
		System.out.println("ALL POSTGRES ERRORLOG ANALYTICS TESTS PASSED!");
	}
}

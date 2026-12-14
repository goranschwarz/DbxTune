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

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringWriter;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;

import com.dbxtune.CounterController;
import com.dbxtune.CounterControllerNoOp;
import com.dbxtune.central.controllers.DeadlockPostgresServlet;
import com.dbxtune.central.controllers.PostgresDeadlockParseServlet;
import com.dbxtune.cloud.CloudLogEntry;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.postgres.CmErrorLog;
import com.dbxtune.cm.postgres.PostgresDeadlock;
import com.dbxtune.cm.postgres.PostgresDeadlock.PgProcess;
import com.dbxtune.cm.postgres.PostgresDeadlockTimelinePainter;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained unit &amp; H2/Jetty integration tests for:
 * <ul>
 *   <li>{@link PostgresDeadlock} parser (row, stderr, Cloud SQL, jsonlog, csvlog, bare DETAIL, round-trip .log)</li>
 *   <li>{@link PostgresDeadlockTimelinePainter} PNG rendering</li>
 *   <li>{@link PostgresDeadlocks} DSR section (populated H2 + legacy/missing tables H2)</li>
 *   <li>{@link DeadlockPostgresServlet} &amp; {@link PostgresDeadlockParseServlet} embedded Jetty round-trip</li>
 * </ul>
 */
public class PostgresDeadlocksTest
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

	//-------------------------------------------------------------------------
	// 1. 2-way transaction deadlock + PL/pgSQL context + holds/waits attribution
	//-------------------------------------------------------------------------
	public static void testTwoWayTransactionDeadlock()
	{
		String detail = ""
				+ "Process 101 waits for ShareLock on transaction 5002; blocked by process 102.\n"
				+ "Process 102 waits for ShareLock on transaction 5001; blocked by process 101.\n"
				+ "Process 101: UPDATE public.orders SET amount = amount - 10 WHERE id = 42;\n"
				+ "Process 102: UPDATE public.customers SET balance = balance + 10 WHERE id = 7;";
		String context = "SQL statement \"UPDATE public.orders SET amount = amount - 10 WHERE id = 42\"\n"
				+ "PL/pgSQL function transfer_order(integer,numeric) line 18 at SQL statement";

		Timestamp ts = Timestamp.valueOf("2026-11-30 12:00:05.123");
		PostgresDeadlock dl = PostgresDeadlock.parseRow(
				ts, 101, "app_user", "shopdb", "OrderService", "10.0.1.15:54122",
				"deadlock detected", detail, context, "See server log for query details.",
				"SELECT transfer_order(42, 10.00)", 1000L);

		assertEquals(Arrays.asList(101, 102), dl.getPids(), "Victim first in PID list");
		PgProcess v = dl.getVictim();
		assertEquals(101, v.pid, "Victim PID");
		assertEquals("transfer_order(integer,numeric) (line 18)", v.getProcNameAndLine(), "PL/pgSQL function & line");
		assertEquals("shopdb", dl.getVictimDbName(), "Victim database");
		assertEquals("ShareLock", dl.getLockModes(), "Lock modes");
		assertEquals("~public.customers <-> ~public.orders", dl.getObjects(), "Inferred SQL tables marked with ~");
		assertEquals(1000L, v.waitTimeMs, "Victim wait estimated from deadlock_timeout");
		assertTrue(v.waitTimeEstimated, "Victim wait marked estimated before log_lock_waits");

		// Verify holds vs waits attribution: 101 waits on orders (held by 102) and holds customers (wanted by 102)!
		assertTrue(dl.describeHeldLocks(101, true).contains("~public.customers"), "PID 101 holds lock on customers: " + dl.describeHeldLocks(101, true));
		assertTrue(dl.describeHeldLocks(102, true).contains("~public.orders"),    "PID 102 holds lock on orders: "    + dl.describeHeldLocks(102, true));

		// Attach measured log_lock_waits duration for survivor 102
		dl.applyMeasuredLockWait(102, 1845.4, true);
		PgProcess p102 = dl.getProcess(102);
		assertEquals(1845L, p102.waitTimeMs, "Measured wait ms on survivor");
		assertTrue(!p102.waitTimeEstimated, "Survivor wait is measured, not estimated");
		assertTrue(dl.hasMeasuredWaitTimes(), "Deadlock reports hasMeasuredWaitTimes=true");

		BufferedImage img = PostgresDeadlockTimelinePainter.paint(dl, 3);
		assertEquals(960, img.getWidth(), "Timeline PNG width");
		assertTrue(img.getHeight() > 140, "Timeline PNG height");
		assertTrue(PostgresDeadlockTimelinePainter.toHtmlImg(dl, 3).startsWith("<img width='960'"), "Base64 HTML img");
		System.out.println("PASS 1: testTwoWayTransactionDeadlock");
	}

	//-------------------------------------------------------------------------
	// 2. 3-way deadlock with multi-line SQL in DETAIL + tuple/relation OID resolution + lookup SQL
	//-------------------------------------------------------------------------
	public static void testThreeWayMultilineAndOidLookupSql()
	{
		String detail = ""
				+ "Process 301 waits for ExclusiveLock on tuple (4,12) of relation 16401 of database 16384; blocked by process 302.\n"
				+ "Process 302 waits for AccessExclusiveLock on relation 16402 of database 16384; blocked by process 303.\n"
				+ "Process 303 waits for ShareLock on transaction 99001; blocked by process 301.\n"
				+ "Process 301: UPDATE stock\n"
				+ "   SET qty = qty - 1,\n"
				+ "       updated_at = now()\n"
				+ " WHERE warehouse_id = 1 AND item_id = 55;\n"
				+ "Process 302: ALTER TABLE shipments ADD COLUMN carrier text;\n"
				+ "Process 303: DELETE FROM reservations\n"
				+ " WHERE reservation_id = 888;";

		PostgresDeadlock dl = PostgresDeadlock.parseRow(
				Timestamp.valueOf("2026-11-30 12:10:00.000"), 301, "postgres", null, "BatchWorker", null,
				"deadlock detected", detail, null, null, null, 1000L);

		assertEquals(3, dl.processes.size(), "3 participating processes");
		assertTrue(dl.getVictim().getStatement().contains("WHERE warehouse_id = 1 AND item_id = 55;"),
				"Multi-line SQL statement preserved in DETAIL: " + dl.getVictim().getStatement());
		assertTrue(dl.getProcess(303).getStatement().contains("WHERE reservation_id = 888;"),
				"Multi-line SQL statement on last process preserved");

		// Unresolved lookup SQL uses regclass + ctid comment
		String unresSql = dl.getWaitResourceSql(dl.getVictim());
		assertTrue(unresSql != null && unresSql.contains("16401::regclass") && unresSql.contains("ctid = '(4,12)'"),
				"Unresolved tuple lookup SQL: " + unresSql);

		// Resolve OIDs
		dl.resolveObjects(new PostgresDeadlock.OidResolver()
		{
			@Override public String resolveDbName(long dbOid) { return dbOid == 16384L ? "erp" : null; }
			@Override public String resolveRelationName(long dbOid, long relOid)
			{
				if (relOid == 16401L) return "public.stock";
				if (relOid == 16402L) return "public.shipments";
				return null;
			}
		});

		assertEquals("erp", dl.getVictimDbName(), "Resolved database name from OID");
		assertEquals("erp.public.shipments <-> erp.public.stock <-> ~reservations", dl.getObjects(), "Resolved + inferred objects");

		String resSql = dl.getWaitResourceSql(dl.getVictim());
		assertTrue(resSql.contains("SELECT ctid, xmin, xmax, * FROM \"public\".\"stock\" WHERE ctid = '(4,12)';"),
				"Resolved tuple ctid lookup SQL: " + resSql);

		// Round-trip via toLogText() -> parseText() preserves resolved OIDs and timeout
		String exported = dl.toLogText();
		try
		{
			List<PostgresDeadlock> reparsed = PostgresDeadlock.parseText(exported, null);
			assertEquals(1, reparsed.size(), "Round-trip parse count");
			assertEquals(dl.getObjects(),  reparsed.get(0).getObjects(),  "Round-trip objects preserved");
			assertEquals(dl.getShapeKey(), reparsed.get(0).getShapeKey(), "Round-trip ShapeKey preserved");
		}
		catch (Exception ex)
		{
			throw new RuntimeException(ex);
		}
		System.out.println("PASS 2: testThreeWayMultilineAndOidLookupSql");
	}

	//-------------------------------------------------------------------------
	// 3. Free-form text parsing: multi-deadlock stderr, Cloud SQL, jsonlog, csvlog, bare DETAIL
	//-------------------------------------------------------------------------
	public static void testParseAllLogFormats() throws Exception
	{
		// 3a. Two deadlocks + log_lock_waits in stderr / Cloud SQL format
		String multiStderr = ""
				+ "2026-11-30 10:15:01.500 UTC [4101]: [1-1] db=appdb,user=alice,app=WebApi ERROR:  deadlock detected\n"
				+ "2026-11-30 10:15:01.500 UTC [4101]: [2-1] db=appdb,user=alice,app=WebApi DETAIL:  Process 4101 waits for ShareLock on transaction 701; blocked by process 4102.\n"
				+ "\tProcess 4102 waits for ShareLock on transaction 700; blocked by process 4101.\n"
				+ "\tProcess 4101: UPDATE accounts SET bal = bal - 1 WHERE id = 1;\n"
				+ "\tProcess 4102: UPDATE accounts SET bal = bal + 1 WHERE id = 2;\n"
				+ "2026-11-30 10:15:01.502 UTC [4102]: [1-1] db=appdb,user=bob LOG:  process 4102 acquired ShareLock on transaction 700 after 1523.800 ms\n"
				+ "2026-11-30 10:20:00.100 UTC [5101] charlie@appdb ERROR:  deadlock detected\n"
				+ "2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5101 waits for ExclusiveLock on relation 22000 of database 16384; blocked by process 5102.\n"
				+ "2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5102 waits for AccessShareLock on relation 22001 of database 16384; blocked by process 5101.\n"
				+ "2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5101: LOCK TABLE t_alpha IN EXCLUSIVE MODE;\n"
				+ "2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5102: SELECT * FROM t_beta FOR SHARE;\n";

		List<PostgresDeadlock> stdList = PostgresDeadlock.parseText(multiStderr, null);
		assertEquals(2, stdList.size(), "Two deadlocks parsed from multiStderr");
		assertEquals(4101, stdList.get(0).getVictim().pid, "First deadlock victim");
		assertEquals("alice", stdList.get(0).getVictim().userName, "First deadlock user");
		assertEquals("appdb", stdList.get(0).getVictimDbName(), "First deadlock db");
		assertEquals(1524L, stdList.get(0).getProcess(4102).waitTimeMs, "Attached log_lock_waits ms to PID 4102");
		assertEquals(5101, stdList.get(1).getVictim().pid, "Second deadlock victim");
		assertEquals("charlie", stdList.get(1).getVictim().userName, "Second deadlock user@db parsed");

		// 3b. JSON log lines (jsonlog)
		String jsonLines = ""
				+ "{\"timestamp\":\"2026-11-30 11:00:02.250 UTC\",\"user\":\"pguser\",\"dbname\":\"jsondb\",\"pid\":6001,\"remote_host\":\"127.0.0.1\",\"error_severity\":\"ERROR\",\"state_code\":\"40P01\",\"message\":\"deadlock detected\",\"detail\":\"Process 6001 waits for ShareLock on transaction 810; blocked by process 6002.\\nProcess 6002 waits for ShareLock on transaction 809; blocked by process 6001.\\nProcess 6001: UPDATE items SET v=1 WHERE id=2;\\nProcess 6002: UPDATE items SET v=2 WHERE id=1;\",\"application_name\":\"JsonClient\"}\n"
				+ "{\"timestamp\":\"2026-11-30 11:00:02.252 UTC\",\"pid\":6002,\"error_severity\":\"LOG\",\"message\":\"process 6002 acquired ShareLock on transaction 809 after 1333.200 ms\"}\n";

		List<PostgresDeadlock> jsonList = PostgresDeadlock.parseText(jsonLines, null);
		assertEquals(1, jsonList.size(), "JSON deadlock parsed");
		assertEquals("jsondb", jsonList.get(0).getVictimDbName(), "JSON dbname");
		assertEquals("JsonClient", jsonList.get(0).getVictim().appName, "JSON appName");
		assertEquals(1333L, jsonList.get(0).getProcess(6002).waitTimeMs, "JSON log_lock_waits correlated");

		// 3c. CSV log row (multi-line detail in quotes)
		String csvRow = "2026-11-30 11:05:00.000 UTC,\"csvuser\",\"csvdb\",7001,\"10.0.0.2:4000\",674abc.1b59,1,\"UPDATE\",2026-11-30 11:00:00 UTC,4/100,901,ERROR,40P01,\"deadlock detected\",\"Process 7001 waits for ShareLock on transaction 902; blocked by process 7002.\nProcess 7002 waits for ShareLock on transaction 901; blocked by process 7001.\nProcess 7001: DELETE FROM invoices WHERE id = 10;\nProcess 7002: DELETE FROM invoices WHERE id = 11;\",\"See server log.\",,,\"\",\"DELETE FROM invoices WHERE id = 10;\",,\"DeadLockReport\",\"CsvApp\",\"client backend\",,0";
		List<PostgresDeadlock> csvList = PostgresDeadlock.parseText(csvRow, null);
		assertEquals(1, csvList.size(), "CSV deadlock parsed");
		assertEquals(7001, csvList.get(0).getVictim().pid, "CSV victim pid");
		assertEquals("csvdb", csvList.get(0).getVictimDbName(), "CSV dbname");
		assertEquals("CsvApp", csvList.get(0).getVictim().appName, "CSV appName");

		// 3d. Bare DETAIL text
		String bareDetail = ""
				+ "Process 8001 waits for ShareLock on transaction 111; blocked by process 8002.\n"
				+ "Process 8002 waits for ShareLock on transaction 110; blocked by process 8001.\n"
				+ "Process 8001: UPDATE ledger SET amt = 1 WHERE k = 'a';\n"
				+ "Process 8002: UPDATE ledger SET amt = 2 WHERE k = 'b';";
		List<PostgresDeadlock> bareList = PostgresDeadlock.parseText(bareDetail, Timestamp.valueOf("2026-11-30 11:10:00"));
		assertEquals(1, bareList.size(), "Bare DETAIL parsed");
		assertEquals(8001, bareList.get(0).getVictim().pid, "First PID in bare DETAIL is victim");

		System.out.println("PASS 3: testParseAllLogFormats");
	}

	//-------------------------------------------------------------------------
	// 4. H2 DSR Integration: populated recording (with >512-char detail) + legacy/empty recording
	//-------------------------------------------------------------------------
	public static void testPostgresDeadlocksDsrSection() throws Exception
	{
		PrintStream origOut = System.out;
		PrintStream origErr = System.err;
		ByteArrayOutputStream logCapture = new ByteArrayOutputStream();
		PrintStream teeOut = new PrintStream(new java.io.OutputStream()
		{
			@Override public void write(int b) throws java.io.IOException { origOut.write(b); logCapture.write(b); }
			@Override public void write(byte[] b, int off, int len) throws java.io.IOException { origOut.write(b, off, len); logCapture.write(b, off, len); }
		}, true, StandardCharsets.UTF_8);

		System.setOut(teeOut);
		System.setErr(teeOut);
		try
		{
			// --- 4a. Populated H2 recording (including long >800 char detail to verify no 512-char truncation) ---
			try (DbxConnection conn = DbxConnection.createDbxConnection(
					DriverManager.getConnection("jdbc:h2:mem:pg_dl_dsr_full;DB_CLOSE_DELAY=-1", "sa", "")))
			{
				try (Statement st = conn.createStatement())
				{
					st.execute("CREATE TABLE \"MonSessionDbmsConfig\" (\"SessionStartTime\" TIMESTAMP, \"ParameterName\" VARCHAR(128), \"CurrentValue\" VARCHAR(256))");
					st.execute("INSERT INTO \"MonSessionDbmsConfig\" VALUES ('2026-11-30 00:00:00', 'deadlock_timeout', '1200ms')");

					st.execute("CREATE TABLE \"CmPgDatabase_abs\" (\"SessionSampleTime\" TIMESTAMP, \"datid\" BIGINT, \"datname\" VARCHAR(128), \"deadlocks\" BIGINT)");
					st.execute("INSERT INTO \"CmPgDatabase_abs\" VALUES ('2026-11-30 12:00:00', 16384, 'shop', 2)");

					st.execute("CREATE TABLE \"CmPgDatabase_diff\" (\"SessionSampleTime\" TIMESTAMP, \"datid\" BIGINT, \"datname\" VARCHAR(128), \"deadlocks\" BIGINT)");
					st.execute("INSERT INTO \"CmPgDatabase_diff\" VALUES ('2026-11-30 12:00:00', 16384, 'shop', 2)");

					st.execute("CREATE TABLE \"CmPgTables_abs\" (\"SessionSampleTime\" TIMESTAMP, \"dbname\" VARCHAR(128), \"relid\" BIGINT, \"schemaname\" VARCHAR(128), \"relname\" VARCHAR(128))");
					st.execute("INSERT INTO \"CmPgTables_abs\" VALUES ('2026-11-30 12:00:00', 'shop', 24576, 'public', 'inventory')");

					st.execute("CREATE TABLE \"CmErrorLog_abs\" ("
							+ "\"SessionSampleTime\" TIMESTAMP, \"log_time\" TIMESTAMP, \"process_id\" INT, "
							+ "\"user_name\" VARCHAR(128), \"database_name\" VARCHAR(128), \"application_name\" VARCHAR(128), "
							+ "\"connection_from\" VARCHAR(128), \"error_severity\" VARCHAR(16), \"sql_state_code\" VARCHAR(16), "
							+ "\"message\" CLOB, \"detail\" CLOB, \"hint\" VARCHAR(512), \"context\" VARCHAR(4000), \"query\" VARCHAR(4000))");

					String longComment = "/* " + "x".repeat(650) + " */ ";
					String detail1 = "Process 9101 waits for ExclusiveLock on tuple (2,5) of relation 24576 of database 16384; blocked by process 9102.\n"
							+ "Process 9102 waits for ShareLock on transaction 44556; blocked by process 9101.\n"
							+ "Process 9101: " + longComment + "UPDATE public.inventory SET stock_cnt = stock_cnt - 1 WHERE sku = 'ABC-999';\n"
							+ "Process 9102: UPDATE public.orders SET status = 'LOCKED' WHERE order_id = 777;";

					try (PreparedStatement ps = conn.prepareStatement("INSERT INTO \"CmErrorLog_abs\" VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"))
					{
						ps.setTimestamp(1, Timestamp.valueOf("2026-11-30 12:00:10"));
						ps.setTimestamp(2, Timestamp.valueOf("2026-11-30 12:00:05.250"));
						ps.setInt      (3, 9101);
						ps.setString   (4, "checkout_svc");
						ps.setString   (5, "shop");
						ps.setString   (6, "CheckoutApp");
						ps.setString   (7, "10.1.2.3:51111");
						ps.setString   (8, "ERROR");
						ps.setString   (9, "40P01");
						ps.setString   (10, "deadlock detected");
						ps.setString   (11, detail1);
						ps.setString   (12, "See server log for query details.");
						ps.setString   (13, null);
						ps.setString   (14, "UPDATE public.inventory SET stock_cnt = stock_cnt - 1 WHERE sku = 'ABC-999';");
						ps.executeUpdate();

						// Matching log_lock_waits LOG row for survivor 9102
						ps.setTimestamp(1, Timestamp.valueOf("2026-11-30 12:00:10"));
						ps.setTimestamp(2, Timestamp.valueOf("2026-11-30 12:00:05.252"));
						ps.setInt      (3, 9102);
						ps.setString   (4, "checkout_svc");
						ps.setString   (5, "shop");
						ps.setString   (6, "CheckoutApp");
						ps.setString   (7, "10.1.2.4:51112");
						ps.setString   (8, "LOG");
						ps.setString   (9, "00000");
						ps.setString   (10, "process 9102 acquired ShareLock on transaction 44556 after 2150.400 ms");
						ps.setString   (11, null);
						ps.setString   (12, null);
						ps.setString   (13, null);
						ps.setString   (14, null);
						ps.executeUpdate();
					}
				}

				DailySummaryReportDefault dsr = new DailySummaryReportDefault()
				{
					@Override public String getDbmsServerName() { return "pg-prod-1"; }
				};
				dsr.setConnection(conn);

				PostgresDeadlocks entry = new PostgresDeadlocks(dsr);
				entry.create(conn, "pg-prod-1", Configuration.getCombinedConfiguration(), new Configuration());

				assertEquals(2, entry.getDeadlockSummaryPeriodCount(), "Summary deadlock count from CmPgDatabase_diff");
				assertEquals(IssueLevel.FYI, entry.getIssueLevel(), "IssueLevel is FYI when deadlocks > 0");
				assertEquals(1, entry.getParsedDeadlocks().size(), "1 40P01 row parsed");

				PostgresDeadlock parsed = entry.getParsedDeadlocks().get(0);
				assertTrue(parsed.getVictim().getStatement().contains("sku = 'ABC-999'"), "Long >800-char DETAIL preserved without 512-char truncation");
				assertEquals("shop.public.inventory <-> ~public.orders", parsed.getObjects(), "OID 24576 resolved from CmPgTables_abs");
				assertEquals(2150L, parsed.getProcess(9102).waitTimeMs, "Survivor wait ms correlated from CmErrorLog_abs LOG row");
				assertEquals(1200L, parsed.deadlockTimeoutMs, "deadlock_timeout parsed from MonSessionDbmsConfig ('1200ms')");

				StringWriter sw = new StringWriter();
				entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
				String html = sw.toString();
				assertTrue(html.contains("Found 2 Deadlocks in the recording period"), "Red summary banner rendered");
				assertTrue(html.contains("data:image/png;base64,"), "Timeline PNG embedded in DSR");
				assertTrue(html.contains("WHERE ctid = '(2,5)'"), "Tuple ctid lookup SQL rendered in DSR");
				assertTrue(html.contains("/deadlock/postgres"), "DbxCentral Deadlock Viewer 'view' link rendered");
				assertTrue(entry.getLlmDigest().contains("shop.public.inventory"), "LLM digest includes resolved object");
			}

			// --- 4b. Old / minimal H2 recording (missing CmErrorLog_abs, CmPgTables_abs, MonSessionDbmsConfig) ---
			try (DbxConnection connOld = DbxConnection.createDbxConnection(
					DriverManager.getConnection("jdbc:h2:mem:pg_dl_dsr_old;DB_CLOSE_DELAY=-1", "sa", "")))
			{
				try (Statement st = connOld.createStatement())
				{
					st.execute("CREATE TABLE \"CmPgDatabase_diff\" (\"SessionSampleTime\" TIMESTAMP, \"datname\" VARCHAR(128), \"deadlocks\" BIGINT)");
					st.execute("INSERT INTO \"CmPgDatabase_diff\" VALUES ('2026-11-30 08:00:00', 'legacydb', 0)");
				}

				DailySummaryReportDefault dsrOld = new DailySummaryReportDefault();
				dsrOld.setConnection(connOld);
				PostgresDeadlocks entryOld = new PostgresDeadlocks(dsrOld);
				entryOld.create(connOld, "pg-old", Configuration.getCombinedConfiguration(), new Configuration());
				assertEquals(0, entryOld.getDeadlockSummaryPeriodCount(), "0 deadlocks on old recording");
				assertEquals(IssueLevel.NONE, entryOld.getIssueLevel(), "IssueLevel.NONE when 0 deadlocks");

				StringWriter swOld = new StringWriter();
				entryOld.writeMessageText(swOld, MessageType.FULL_MESSAGE);
				assertTrue(swOld.toString().contains("Found 0 Deadlocks"), "Green 0 deadlocks message");

				// Also test count > 0 without CmErrorLog_abs to verify setup guidance HTML has no raw <user>/<project> tags
				try (Statement st = connOld.createStatement())
				{
					st.execute("INSERT INTO \"CmPgDatabase_diff\" VALUES ('2026-11-30 09:00:00', 'legacydb', 3)");
				}
				PostgresDeadlocks entryNoLog = new PostgresDeadlocks(dsrOld);
				entryNoLog.create(connOld, "pg-old", Configuration.getCombinedConfiguration(), new Configuration());
				StringWriter swNoLog = new StringWriter();
				entryNoLog.writeMessageText(swNoLog, MessageType.FULL_MESSAGE);
				String noLogHtml = swNoLog.toString();
				assertTrue(noLogHtml.contains("No detailed deadlock graphs were captured"), "Fallback setup instructions rendered");
				assertTrue(!noLogHtml.contains("<user>") && !noLogHtml.contains("<project>"), "No unescaped <user> or <project> in DSR HTML");
			}
		}
		finally
		{
			System.setOut(origOut);
			System.setErr(origErr);
		}

		String capturedLogs = logCapture.toString(StandardCharsets.UTF_8);
		assertTrue(!capturedLogs.contains("Problems getting"), "Zero 'Problems getting' query warnings in DSR logs:\n" + capturedLogs);
		assertTrue(!capturedLogs.contains(" ERROR "), "Zero ERROR lines in DSR logs:\n" + capturedLogs);
		System.out.println("PASS 4: testPostgresDeadlocksDsrSection (populated + legacy H2, 0 query warnings)");
	}

	//-------------------------------------------------------------------------
	// 5. CmErrorLog CloudLogEntry >512-char detail + embedded Jetty viewer & parse servlet test
	//-------------------------------------------------------------------------
	public static void testCmErrorLogAndJettyServlets() throws Exception
	{
		// Verify CmErrorLog localCalculation + CloudLogEntry carries >512-char detail intact
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));
		CmErrorLog cm = new CmErrorLog(CounterController.getInstance(), null);
		CloudLogEntry cle = new CloudLogEntry();
		cle.setLogTime(Timestamp.valueOf("2026-11-30 13:00:00.000"));
		cle.setUserName("app");
		cle.setDatabaseName("cloud_db");
		cle.setProcessId(551);
		cle.setErrorSeverity("ERROR");
		cle.setSqlStateCode("40P01");
		cle.setMessage("deadlock detected");
		String bigDetail = "Process 551 waits for ShareLock on transaction 12; blocked by process 552.\n"
				+ "Process 552 waits for ShareLock on transaction 11; blocked by process 551.\n"
				+ "Process 551: /* " + "z".repeat(700) + " */ UPDATE t1 SET c = 1;\n"
				+ "Process 552: UPDATE t2 SET c = 2;";
		cle.setDetail(bigDetail);
		List<Object> row = cle.toPostgresCmErrorLogRow();
		assertEquals(bigDetail, row.get(15), "CloudLogEntry detail column holds full >700-char string");
		CounterSample sample = new CounterSample("test", false, null, null);
		assertTrue(cm.getDefaultQueryTimeout() > 0 && sample != null, "CmErrorLog initialized cleanly");

		// Embedded Jetty test for /deadlock/postgres and /api/postgres/deadlock-parse
		Server server = new Server(0);
		ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
		ctx.setContextPath("/");
		ctx.addServlet(DeadlockPostgresServlet.class,      "/deadlock/postgres");
		ctx.addServlet(PostgresDeadlockParseServlet.class, "/api/postgres/deadlock-parse");
		server.setHandler(ctx);
		server.start();
		try
		{
			int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
			HttpClient client = HttpClient.newHttpClient();

			// GET /deadlock/postgres -> standards mode <!DOCTYPE html>
			HttpResponse<String> getResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/deadlock/postgres")).GET().build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, getResp.statusCode(), "GET /deadlock/postgres status");
			assertTrue(getResp.body().startsWith("<!DOCTYPE html>"), "DeadlockPostgresServlet emits <!DOCTYPE html>");
			assertTrue(getResp.body().contains("Postgres Deadlock Viewer"), "Page title heading present");

			// POST /deadlock/postgres with xml= (simulating dsrOpenLink click from DSR)
			String formDsr = "xml=" + URLEncoder.encode(bigDetail, StandardCharsets.UTF_8)
					+ "&eventTime=" + URLEncoder.encode("2026-11-30 13:00:00.000", StandardCharsets.UTF_8);
			HttpResponse<String> postViewerResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/deadlock/postgres"))
							.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
							.POST(HttpRequest.BodyPublishers.ofString(formDsr, StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, postViewerResp.statusCode(), "POST /deadlock/postgres status");
			assertTrue(postViewerResp.body().contains("pgDlViewerShow()"), "Auto-triggers pgDlViewerShow() on POST");

			// POST /api/postgres/deadlock-parse (structured detail= param, simulating CmErrorLog Row Detail)
			String formParse = "detail=" + URLEncoder.encode(bigDetail, StandardCharsets.UTF_8)
					+ "&pid=551&user=app&db=cloud_db&eventTime=" + URLEncoder.encode("2026-11-30 13:00:00.000", StandardCharsets.UTF_8);
			HttpResponse<String> parseResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/postgres/deadlock-parse"))
							.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
							.POST(HttpRequest.BodyPublishers.ofString(formParse, StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, parseResp.statusCode(), "POST /api/postgres/deadlock-parse status");

			JsonNode json = new ObjectMapper().readTree(parseResp.body());
			assertEquals(1, json.get("deadlockCount").asInt(), "Parsed deadlockCount=1");
			assertEquals(551, json.get("columns").get("VictimPid").asInt(), "Parsed VictimPid=551");
			assertEquals("~t1 <-> ~t2", json.get("columns").get("Objects").asText(), "Parsed Objects=~t1 <-> ~t2");
			assertEquals(2, json.get("processes").size(), "2 processes in JSON output");
		}
		finally
		{
			server.stop();
		}
		System.out.println("PASS 5: testCmErrorLogAndJettyServlets");
	}

	public static void main(String[] args) throws Exception
	{
		testTwoWayTransactionDeadlock();
		testThreeWayMultilineAndOidLookupSql();
		testParseAllLogFormats();
		testPostgresDeadlocksDsrSection();
		testCmErrorLogAndJettyServlets();
		System.out.println("ALL POSTGRES DEADLOCK TESTS PASSED!");
		System.exit(0);
	}
}

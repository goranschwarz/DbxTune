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
package com.dbxtune.pcs.report.content.mysql;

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
import java.util.Arrays;
import java.util.List;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;

import com.dbxtune.CounterController;
import com.dbxtune.CounterControllerNoOp;
import com.dbxtune.central.controllers.DeadlockMySqlServlet;
import com.dbxtune.central.controllers.MySqlDeadlockParseServlet;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.mysql.CmDeadlocks;
import com.dbxtune.cm.mysql.MySqlDeadlock;
import com.dbxtune.cm.mysql.MySqlDeadlockTimelinePainter;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained unit &amp; H2/Jetty integration tests for MySQL / MariaDB InnoDB deadlock support.
 */
public class MySqlDeadlocksTest
{
	private static final String SAMPLE_INNODB_STATUS = ""
			+ "=====================================\n"
			+ "2026-11-30 15:04:15 0x7f8a4c123700 INNODB MONITOR OUTPUT\n"
			+ "=====================================\n"
			+ "------------------------\n"
			+ "LATEST DETECTED DEADLOCK\n"
			+ "------------------------\n"
			+ "2026-11-30 15:04:12 0x7f8a4c123700\n"
			+ "*** (1) TRANSACTION:\n"
			+ "TRANSACTION 48291, ACTIVE 3 sec starting index read\n"
			+ "mysql tables in use 1, locked 1\n"
			+ "LOCK WAIT 3 lock struct(s), heap size 1128, 2 row lock(s), undo log entries 1\n"
			+ "MySQL thread id 41, OS thread handle 140231987654400, query id 9812 10.0.1.15 appuser updating\n"
			+ "UPDATE accounts SET balance = balance - 100 WHERE id = 2\n"
			+ "*** (1) HOLDS THE LOCK(S):\n"
			+ "RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48291 lock_mode X locks rec but not gap\n"
			+ "Record lock, heap no 2 PHYSICAL RECORD: n_fields 4; compact format; info bits 0\n"
			+ " 0: len 4; hex 80000001; asc     ;;\n"
			+ "*** (1) WAITING FOR THIS LOCK TO BE GRANTED:\n"
			+ "RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48291 lock_mode X locks rec but not gap waiting\n"
			+ "Record lock, heap no 3 PHYSICAL RECORD: n_fields 4; compact format; info bits 0\n"
			+ " 0: len 4; hex 80000002; asc     ;;\n"
			+ "*** (2) TRANSACTION:\n"
			+ "TRANSACTION 48292, ACTIVE 1 sec starting index read\n"
			+ "mysql tables in use 1, locked 1\n"
			+ "LOCK WAIT 3 lock struct(s), heap size 1128, 2 row lock(s), undo log entries 1\n"
			+ "MySQL thread id 42, OS thread handle 140231987126016, query id 9815 10.0.1.16 appuser updating\n"
			+ "UPDATE accounts SET balance = balance + 100 WHERE id = 1\n"
			+ "*** (2) HOLDS THE LOCK(S):\n"
			+ "RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48292 lock_mode X locks rec but not gap\n"
			+ "*** (2) WAITING FOR THIS LOCK TO BE GRANTED:\n"
			+ "RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48292 lock_mode X locks rec but not gap waiting\n"
			+ "*** WE ROLL BACK TRANSACTION (2)\n"
			+ "------------\n"
			+ "TRANSACTIONS\n"
			+ "------------\n";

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

	public static void testParseInnoDbStatusAndMariaDb()
	{
		MySqlDeadlock dl = MySqlDeadlock.parseInnoDbStatus(SAMPLE_INNODB_STATUS, null);
		assertTrue(dl != null, "Extracted LATEST DETECTED DEADLOCK from SHOW ENGINE INNODB STATUS");
		assertEquals(Arrays.asList(42L, 41L), dl.getThreadIds(), "Victim thread 42 (tx #2) ordered first");
		assertEquals("bank", dl.getVictimDbName(), "Schema name");
		assertEquals("bank.accounts", dl.getObjects(), "Table name");
		assertEquals("accounts.PRIMARY", dl.getIndexes(), "Index name");
		assertEquals(3L, dl.getMaxActiveSec(), "Max ACTIVE sec");
		assertTrue(dl.getWaitResourceSql().contains("signed int=2"), "InnoDB field 0 big-endian signed int decoded");

		BufferedImage img = MySqlDeadlockTimelinePainter.paint(dl, 2);
		assertEquals(960, img.getWidth(), "PNG width");
		assertTrue(img.getHeight() > 140, "PNG height");

		// MariaDB variant where transaction (1) omits HOLDS THE LOCK(S) and uses MariaDB thread id
		String mariaLog = ""
				+ "2026-11-30 16:00:00 0x7f11\n"
				+ "*** (1) TRANSACTION:\n"
				+ "TRANSACTION 901, ACTIVE 2 sec starting index read\n"
				+ "MariaDB thread id 88, OS thread handle 0x7f11, query id 500 localhost root Updating\n"
				+ "UPDATE `shop`.`items` SET qty = qty - 1 WHERE sku = 10\n"
				+ "*** (1) WAITING FOR THIS LOCK TO BE GRANTED:\n"
				+ "RECORD LOCKS space id 12 page no 3 n bits 72 index PRIMARY of table `shop`.`items` trx id 901 lock_mode X waiting\n"
				+ "*** (2) TRANSACTION:\n"
				+ "TRANSACTION 902, ACTIVE 4 sec starting index read\n"
				+ "MariaDB thread id 89, OS thread handle 0x7f12, query id 501 localhost root Updating\n"
				+ "UPDATE `shop`.`items` SET qty = qty + 1 WHERE sku = 20\n"
				+ "*** (2) HOLDS THE LOCK(S):\n"
				+ "RECORD LOCKS space id 12 page no 3 n bits 72 index PRIMARY of table `shop`.`items` trx id 902 lock_mode X\n"
				+ "*** (2) WAITING FOR THIS LOCK TO BE GRANTED:\n"
				+ "RECORD LOCKS space id 12 page no 4 n bits 72 index PRIMARY of table `shop`.`items` trx id 902 lock_mode X waiting\n"
				+ "*** WE ROLL BACK TRANSACTION (1)\n";
		List<MySqlDeadlock> mList = MySqlDeadlock.parseText(mariaLog, null);
		assertEquals(1, mList.size(), "MariaDB deadlock parsed");
		assertEquals(88L, mList.get(0).getVictim().threadId, "MariaDB victim thread 88");
		assertTrue(mList.get(0).describeHeldLocks(mList.get(0).getVictim(), true).contains("items"), "Inferred held lock on tx #1");
		System.out.println("PASS 1: testParseInnoDbStatusAndMariaDb");
	}

	public static void testDsrAndJettyServlets() throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));
		CmDeadlocks cm = new CmDeadlocks(CounterController.getInstance(), null);
		assertEquals(Type.SMALL, cm.getTemplateLevel(), "MySQL CmDeadlocks is Type.SMALL");

		PrintStream origOut = System.out;
		PrintStream origErr = System.err;
		ByteArrayOutputStream logCapture = new ByteArrayOutputStream();
		PrintStream teeOut = new PrintStream(new java.io.OutputStream()
		{
			@Override public void write(int b) { origOut.write(b); logCapture.write(b); }
			@Override public void write(byte[] b, int off, int len) { origOut.write(b, off, len); logCapture.write(b, off, len); }
		}, true, StandardCharsets.UTF_8);

		System.setOut(teeOut);
		System.setErr(teeOut);
		try (DbxConnection conn = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:mysql_dl_dsr;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			try (Statement st = conn.createStatement())
			{
				st.execute("CREATE TABLE \"CmSummary_diff\" (\"SessionSampleTime\" TIMESTAMP, \"DEADLOCKS\" BIGINT)");
				st.execute("INSERT INTO \"CmSummary_diff\" VALUES ('2026-11-30 15:05:00', 1)");

				st.execute("CREATE TABLE \"CmErrorLog_abs\" (\"SessionSampleTime\" TIMESTAMP, \"LogTime\" TIMESTAMP, \"ErrorCode\" VARCHAR(32), \"Message\" CLOB, \"LogTimeStr\" VARCHAR(64))");
				try (PreparedStatement ps = conn.prepareStatement("INSERT INTO \"CmErrorLog_abs\" VALUES ('2026-11-30 15:05:00', '2026-11-30 15:04:12', ?, ?, ?)"))
				{
					ps.setString(1, "MY-012468");
					ps.setString(2, "Transactions deadlock detected, dumping detailed information.");
					ps.setString(3, "2026-11-30 15:04:12.000001");
					ps.executeUpdate();

					ps.setString(1, "MY-012469");
					ps.setString(2, MySqlDeadlock.extractLatestDeadlockSection(SAMPLE_INNODB_STATUS));
					ps.setString(3, "2026-11-30 15:04:12.000002");
					ps.executeUpdate();
				}
			}

			DailySummaryReportDefault dsr = new DailySummaryReportDefault();
			dsr.setConnection(conn);
			MySqlDeadlocks entry = new MySqlDeadlocks(dsr);
			entry.create(conn, "mysql-prod", Configuration.getCombinedConfiguration(), new Configuration());

			assertEquals(1, entry.getDeadlockSummaryPeriodCount(), "Summary count=1");
			assertEquals(IssueLevel.FYI, entry.getIssueLevel(), "IssueLevel.FYI");
			assertEquals(1, entry.getParsedDeadlocks().size(), "1 deadlock parsed from MY-012468/MY-012469 fallback");

			StringWriter sw = new StringWriter();
			entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
			String html = sw.toString();
			assertTrue(html.contains("data:image/png;base64,"), "PNG timeline embedded");
			assertTrue(html.contains("/deadlock/mysql"), "Viewer link rendered");
			assertTrue(!html.contains("<user>"), "No raw <user> tag in HTML");
		}
		finally
		{
			System.setOut(origOut);
			System.setErr(origErr);
		}

		String logs = logCapture.toString(StandardCharsets.UTF_8);
		assertTrue(!logs.contains("Problems getting") && !logs.contains(" ERROR "), "Zero DSR SQL warnings/errors:\n" + logs);

		Server server = new Server(0);
		ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
		ctx.setContextPath("/");
		ctx.addServlet(DeadlockMySqlServlet.class,      "/deadlock/mysql");
		ctx.addServlet(MySqlDeadlockParseServlet.class, "/api/mysql/deadlock-parse");
		server.setHandler(ctx);
		server.start();
		try
		{
			int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
			HttpClient client = HttpClient.newHttpClient();

			HttpResponse<String> getResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/deadlock/mysql")).GET().build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, getResp.statusCode(), "GET /deadlock/mysql");
			assertTrue(getResp.body().startsWith("<!DOCTYPE html>"), "DOCTYPE present");

			String body = "log=" + URLEncoder.encode(SAMPLE_INNODB_STATUS, StandardCharsets.UTF_8);
			HttpResponse<String> parseResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mysql/deadlock-parse"))
							.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
							.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, parseResp.statusCode(), "POST /api/mysql/deadlock-parse");
			JsonNode json = new ObjectMapper().readTree(parseResp.body());
			assertEquals(42L, json.get("columns").get("VictimThreadId").asLong(), "VictimThreadId=42");
		}
		finally
		{
			server.stop();
		}
		System.out.println("PASS 2: testDsrAndJettyServlets");
	}

	public static void main(String[] args) throws Exception
	{
		testParseInnoDbStatusAndMariaDb();
		testDsrAndJettyServlets();
		System.out.println("ALL MYSQL / MARIADB DEADLOCK TESTS PASSED!");
		System.exit(0);
	}
}

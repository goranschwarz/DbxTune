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
package com.dbxtune.pcs.report.content.oracle;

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
import com.dbxtune.central.controllers.DeadlockOracleServlet;
import com.dbxtune.central.controllers.OracleDeadlockParseServlet;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.oracle.CmDeadlocks;
import com.dbxtune.cm.oracle.OracleDeadlock;
import com.dbxtune.cm.oracle.OracleDeadlockTimelinePainter;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained unit &amp; H2/Jetty integration tests for Oracle ORA-00060 deadlock support.
 */
public class OracleDeadlocksTest
{
	private static final String SAMPLE_ORA_TRACE = ""
			+ "*** 2026-11-30T16:15:22.418291+01:00 (ORCLPDB1(3))\n"
			+ "DEADLOCK DETECTED ( ORA-00060 )\n"
			+ "\n"
			+ "[Transaction Deadlock]\n"
			+ "\n"
			+ "Deadlock graph:\n"
			+ "                                          ---------Blocker(s)--------  ---------Waiter(s)---------\n"
			+ "Resource Name                             process session holds waits  process session holds waits\n"
			+ "TX-000A0015-000014B2                         34     142     X             36     218           X\n"
			+ "TX-00090004-000021C9                         36     218     X             34     142           X\n"
			+ "\n"
			+ "Rows waited on:\n"
			+ "  Session 142: obj - rowid = 00012A4F - AAAspPAABAAALGRAAA\n"
			+ "  (dictionary objn - 76367, file - 1, block - 45457, slot - 0)\n"
			+ "  Session 218: obj - rowid = 00012A4F - AAAspPAABAAALGRAAB\n"
			+ "  (dictionary objn - 76367, file - 1, block - 45457, slot - 1)\n"
			+ "\n"
			+ "----- Information for waiting sessions -----\n"
			+ "Session 218:\n"
			+ "  sid: 218 ser: 49182 audsid: 482910 user: 108/APPUSER\n"
			+ "  client details:\n"
			+ "    machine: appserver01 program: JDBC Thin Client\n"
			+ "    application name: OrderService, hash value=123456\n"
			+ "  current SQL:\n"
			+ "  UPDATE orders SET status = 'PAID' WHERE order_id = 1001\n"
			+ "\n"
			+ "----- End of information for waiting sessions -----\n"
			+ "\n"
			+ "Information for THIS session:\n"
			+ "\n"
			+ "----- Current SQL Statement for this session (sql_id=8f9a1b2c3d4e5) -----\n"
			+ "UPDATE orders SET status = 'SHIPPED' WHERE order_id = 1002\n"
			+ "===================================================\n";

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

	public static void testParseTraceAndRowidSql()
	{
		List<OracleDeadlock> list = OracleDeadlock.parseText(SAMPLE_ORA_TRACE, null);
		assertEquals(1, list.size(), "Parsed 1 ORA-00060 deadlock");
		OracleDeadlock dl = list.get(0);
		assertEquals("ORCLPDB1", dl.pdbName, "PDB name");
		assertEquals(Arrays.asList(142, 218), dl.getSids(), "THIS session 142 (victim) ordered first");
		assertEquals("8f9a1b2c3d4e5", dl.getVictim().sqlId, "Victim sql_id");

		dl.resolveObjects((pdb, objId) -> objId == 76367L ? "APPUSER.ORDERS" : null);
		assertEquals("APPUSER.ORDERS", dl.getObjects(), "Resolved dictionary objn");
		assertTrue(dl.getWaitResourceSql().contains("SELECT * FROM APPUSER.ORDERS WHERE rowid = 'AAAspPAABAAALGRAAA';"), "ROWID lookup SQL");

		// Verify embedded # DbxTune-ORA-ObjMap round-trips resolved object name
		List<OracleDeadlock> rt = OracleDeadlock.parseText(dl.toTraceText(), null);
		assertEquals("APPUSER.ORDERS", rt.get(0).getObjects(), "Embedded ObjMap preserved across round-trip");

		BufferedImage img = OracleDeadlockTimelinePainter.paint(dl, 1);
		assertEquals(960, img.getWidth(), "PNG width");
		assertTrue(img.getHeight() > 140, "PNG height");
		System.out.println("PASS 1: testParseTraceAndRowidSql");
	}

	public static void testDsrAndJettyServlets() throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));
		CmDeadlocks cm = new CmDeadlocks(CounterController.getInstance(), null);
		assertEquals(Type.SMALL, cm.getTemplateLevel(), "Oracle CmDeadlocks is Type.SMALL");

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
				DriverManager.getConnection("jdbc:h2:mem:ora_dl_dsr;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			try (Statement st = conn.createStatement())
			{
				st.execute("CREATE TABLE \"CmSummary_diff\" (\"SessionSampleTime\" TIMESTAMP, \"DEADLOCKS\" BIGINT)");
				st.execute("INSERT INTO \"CmSummary_diff\" VALUES ('2026-11-30 16:16:00', 1)");

				st.execute("CREATE TABLE \"CmDeadlocks_abs\" (\"SessionSampleTime\" TIMESTAMP, \"EventTime\" TIMESTAMP, \"PdbName\" VARCHAR(128), \"TraceFile\" VARCHAR(255), \"DeadlockTrace\" CLOB)");
				try (PreparedStatement ps = conn.prepareStatement("INSERT INTO \"CmDeadlocks_abs\" VALUES ('2026-11-30 16:16:00', '2026-11-30 16:15:22.418', 'ORCLPDB1', 'ORCL_ora_14258.trc', ?)"))
				{
					ps.setString(1, SAMPLE_ORA_TRACE);
					ps.executeUpdate();
				}
			}

			DailySummaryReportDefault dsr = new DailySummaryReportDefault();
			dsr.setConnection(conn);
			OracleDeadlocks entry = new OracleDeadlocks(dsr);
			entry.create(conn, "ora-prod", Configuration.getCombinedConfiguration(), new Configuration());

			assertEquals(1, entry.getDeadlockSummaryPeriodCount(), "Summary count=1");
			assertEquals(IssueLevel.FYI, entry.getIssueLevel(), "IssueLevel.FYI");
			assertEquals(1, entry.getParsedDeadlocks().size(), "1 parsed trace");

			StringWriter sw = new StringWriter();
			entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
			String html = sw.toString();
			assertTrue(html.contains("data:image/png;base64,"), "PNG timeline embedded");
			assertTrue(html.contains("/deadlock/oracle"), "Viewer link rendered");
			assertTrue(html.contains("only the victim's current statement"), "Statement-level rollback warning present");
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
		ctx.addServlet(DeadlockOracleServlet.class,      "/deadlock/oracle");
		ctx.addServlet(OracleDeadlockParseServlet.class, "/api/oracle/deadlock-parse");
		server.setHandler(ctx);
		server.start();
		try
		{
			int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
			HttpClient client = HttpClient.newHttpClient();

			HttpResponse<String> getResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/deadlock/oracle")).GET().build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, getResp.statusCode(), "GET /deadlock/oracle");
			assertTrue(getResp.body().startsWith("<!DOCTYPE html>"), "DOCTYPE present");

			String body = "log=" + URLEncoder.encode(SAMPLE_ORA_TRACE, StandardCharsets.UTF_8);
			HttpResponse<String> parseResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/oracle/deadlock-parse"))
							.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
							.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, parseResp.statusCode(), "POST /api/oracle/deadlock-parse");
			JsonNode json = new ObjectMapper().readTree(parseResp.body());
			assertEquals(142, json.get("columns").get("VictimSid").asInt(), "VictimSid=142");
		}
		finally
		{
			server.stop();
		}
		System.out.println("PASS 2: testDsrAndJettyServlets");
	}

	public static void main(String[] args) throws Exception
	{
		testParseTraceAndRowidSql();
		testDsrAndJettyServlets();
		System.out.println("ALL ORACLE DEADLOCK TESTS PASSED!");
		System.exit(0);
	}
}

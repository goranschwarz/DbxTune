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
package com.dbxtune.pcs.report.content.db2;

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
import java.util.List;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;

import com.dbxtune.CounterController;
import com.dbxtune.CounterControllerNoOp;
import com.dbxtune.central.controllers.Db2DeadlockParseServlet;
import com.dbxtune.central.controllers.DeadlockDb2Servlet;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.db2.CmDeadlocks;
import com.dbxtune.cm.db2.Db2Deadlock;
import com.dbxtune.cm.db2.Db2DeadlockTimelinePainter;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained unit &amp; H2/Jetty integration tests for IBM Db2 (LUW) deadlock support.
 */
public class Db2DeadlocksTest
{
	private static final String SAMPLE_DB2_XML = ""
			+ "<db2_lock_event id=\"14\" type=\"DEADLOCK\" timestamp=\"2026-11-30-17.20.15.412890\" member=\"0\">\n"
			+ "  <deadlock_graph dl_conns=\"2\" rolled_back_participant_no=\"2\" deadlock_type=\"LOCAL\">\n"
			+ "    <participant no=\"1\" application_handle=\"412\" holding_participant_no=\"2\">\n"
			+ "      <lock_wait start_time=\"2026-11-30-17.20.06.112000\" end_time=\"2026-11-30-17.20.15.412890\">\n"
			+ "        <lock_object_requested>\n"
			+ "          <lock_name>00020004000000000008000552</lock_name>\n"
			+ "          <lock_object_type>ROW</lock_object_type>\n"
			+ "          <lock_mode_requested>X</lock_mode_requested>\n"
			+ "          <table_schema>DB2INST1</table_schema>\n"
			+ "          <table_name>ACCOUNTS</table_name>\n"
			+ "          <row_id>5</row_id>\n"
			+ "        </lock_object_requested>\n"
			+ "      </lock_wait>\n"
			+ "    </participant>\n"
			+ "    <participant no=\"2\" application_handle=\"419\" holding_participant_no=\"1\">\n"
			+ "      <lock_wait start_time=\"2026-11-30-17.20.09.412000\" end_time=\"2026-11-30-17.20.15.412890\">\n"
			+ "        <lock_object_requested>\n"
			+ "          <lock_name>00020004000000000008000152</lock_name>\n"
			+ "          <lock_object_type>ROW</lock_object_type>\n"
			+ "          <lock_mode_requested>X</lock_mode_requested>\n"
			+ "          <table_schema>DB2INST1</table_schema>\n"
			+ "          <table_name>ACCOUNTS</table_name>\n"
			+ "          <row_id>1</row_id>\n"
			+ "        </lock_object_requested>\n"
			+ "      </lock_wait>\n"
			+ "    </participant>\n"
			+ "  </deadlock_graph>\n"
			+ "  <db2_participant no=\"1\" type=\"REQUESTOR\" application_handle=\"412\" member=\"0\">\n"
			+ "    <application_details>\n"
			+ "      <application_name>OrderApp</application_name>\n"
			+ "      <auth_id>APPUSER</auth_id>\n"
			+ "      <client_hostname>app01</client_hostname>\n"
			+ "    </application_details>\n"
			+ "    <current_activity>\n"
			+ "      <stmt_text>UPDATE DB2INST1.ACCOUNTS SET BALANCE = BALANCE - 100 WHERE ID = 2</stmt_text>\n"
			+ "    </current_activity>\n"
			+ "  </db2_participant>\n"
			+ "  <db2_participant no=\"2\" type=\"REQUESTOR\" application_handle=\"419\" member=\"0\">\n"
			+ "    <application_details>\n"
			+ "      <application_name>PayApp</application_name>\n"
			+ "      <auth_id>APPUSER</auth_id>\n"
			+ "      <client_hostname>app02</client_hostname>\n"
			+ "    </application_details>\n"
			+ "    <current_activity>\n"
			+ "      <stmt_text>UPDATE DB2INST1.ACCOUNTS SET BALANCE = BALANCE + 100 WHERE ID = 1</stmt_text>\n"
			+ "    </current_activity>\n"
			+ "  </db2_participant>\n"
			+ "</db2_lock_event>";

	private static final String SAMPLE_DB2_EVMONFMT = ""
			+ "-------------------------------------------------------\n"
			+ "Event ID               : 22\n"
			+ "Event Type             : DEADLOCK\n"
			+ "Event Timestamp        : 2026-11-30-18.00.10.500000\n"
			+ "Partition of detection : 0\n"
			+ "-------------------------------------------------------\n"
			+ "Deadlock Graph\n"
			+ "Participant No  1 requesting lock  000200040001 -- Held by Participant No  2\n"
			+ "Participant No  2 requesting lock  000200040002 -- Held by Participant No  1\n"
			+ "Rolled back Appl Participant No : 1\n"
			+ "\n"
			+ "Participant No 1\n"
			+ "  Application Handle       : 701\n"
			+ "  Application Name         : BatchJob\n"
			+ "  Authentication ID        : DB2INST1\n"
			+ "  Lock Object Type         : ROW\n"
			+ "  Lock Mode Requested      : X (Exclusive)\n"
			+ "  Lock Wait Start Time     : 2026-11-30-18.00.01.500000\n"
			+ "  Table Schema             : SALES\n"
			+ "  Table Name               : ORDERS\n"
			+ "  Statement Text           : UPDATE SALES.ORDERS SET STATUS = 'C' WHERE ID = 10\n"
			+ "\n"
			+ "Participant No 2\n"
			+ "  Application Handle       : 702\n"
			+ "  Application Name         : WebCheckout\n"
			+ "  Authentication ID        : DB2INST1\n"
			+ "  Lock Object Type         : ROW\n"
			+ "  Lock Mode Requested      : X (Exclusive)\n"
			+ "  Lock Wait Start Time     : 2026-11-30-18.00.04.500000\n"
			+ "  Table Schema             : SALES\n"
			+ "  Table Name               : ORDERS\n"
			+ "  Statement Text           : UPDATE SALES.ORDERS SET STATUS = 'P' WHERE ID = 20\n";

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

	public static void testParseXmlAndEvmonFmt()
	{
		List<Db2Deadlock> xmlList = Db2Deadlock.parseText(SAMPLE_DB2_XML, null);
		assertEquals(1, xmlList.size(), "Parsed 1 Db2 XML deadlock");
		Db2Deadlock d = xmlList.get(0);
		assertEquals(419L, d.getVictim().applHandle, "Victim appl_handle 419 (participant #2)");
		assertEquals(6000L, d.getVictim().waitTimeMs, "Exact measured wait ms (15.412 - 09.412 = 6000 ms)");
		assertEquals(9300L, d.getMaxWaitTimeMs(), "Max wait ms across participants (15.412 - 06.112 = 9300 ms)");
		assertEquals("DB2INST1.ACCOUNTS", d.getObjects(), "Table name");

		BufferedImage img = Db2DeadlockTimelinePainter.paint(d, 1);
		assertEquals(960, img.getWidth(), "PNG width");
		assertTrue(img.getHeight() > 140, "PNG height");

		List<Db2Deadlock> fmtList = Db2Deadlock.parseText(SAMPLE_DB2_EVMONFMT, null);
		assertEquals(1, fmtList.size(), "Parsed 1 db2evmonfmt deadlock");
		assertEquals(701L, fmtList.get(0).getVictim().applHandle, "db2evmonfmt victim appl_handle 701");
		assertEquals(9000L, fmtList.get(0).getVictim().waitTimeMs, "db2evmonfmt measured wait ms (9000 ms)");
		System.out.println("PASS 1: testParseXmlAndEvmonFmt");
	}

	public static void testTwoTierDsrAndJettyServlets() throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));
		CmDeadlocks cm = new CmDeadlocks(CounterController.getInstance(), null);
		assertEquals(Type.SMALL, cm.getTemplateLevel(), "Db2 CmDeadlocks is Type.SMALL");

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
				DriverManager.getConnection("jdbc:h2:mem:db2_dl_dsr;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			try (Statement st = conn.createStatement())
			{
				st.execute("CREATE TABLE \"CmSummary_diff\" (\"SessionSampleTime\" TIMESTAMP, \"DEADLOCKS\" BIGINT)");
				st.execute("INSERT INTO \"CmSummary_diff\" VALUES ('2026-11-30 17:21:00', 1)");

				st.execute("CREATE TABLE \"CmStatements_diff\" (\"SessionSampleTime\" TIMESTAMP, \"CmRowState\" INT, \"EXECUTABLE_ID\" VARCHAR(64), \"PACKAGE_SCHEMA\" VARCHAR(64), \"PACKAGE_NAME\" VARCHAR(64), \"DEADLOCKS\" BIGINT, \"LOCK_WAITS\" BIGINT, \"LOCK_WAIT_TIME_MS\" BIGINT, \"NUM_EXECUTIONS\" BIGINT, \"STMT_TEXT\" CLOB)");
				st.execute("INSERT INTO \"CmStatements_diff\" VALUES ('2026-11-30 17:21:00', 0, 'x0102', 'NULLID', 'SYSSH200', 1, 2, 15300, 10, 'UPDATE DB2INST1.ACCOUNTS SET BALANCE = BALANCE + 100 WHERE ID = ?')");

				st.execute("CREATE TABLE \"CmDeadlocks_abs\" (\"SessionSampleTime\" TIMESTAMP, \"EventTime\" TIMESTAMP, \"DeadlockEventXml\" CLOB)");
				try (PreparedStatement ps = conn.prepareStatement("INSERT INTO \"CmDeadlocks_abs\" VALUES ('2026-11-30 17:21:00', '2026-11-30 17:20:15.412', ?)"))
				{
					ps.setString(1, SAMPLE_DB2_XML);
					ps.executeUpdate();
				}
			}

			DailySummaryReportDefault dsr = new DailySummaryReportDefault();
			dsr.setConnection(conn);
			Db2Deadlocks entry = new Db2Deadlocks(dsr);
			entry.create(conn, "db2-prod", Configuration.getCombinedConfiguration(), new Configuration());

			assertEquals(1, entry.getDeadlockSummaryPeriodCount(), "Summary count=1");
			assertEquals(IssueLevel.FYI, entry.getIssueLevel(), "IssueLevel.FYI");
			assertEquals(1, entry.getParsedDeadlocks().size(), "Tier 2 parsed XML deadlock");

			StringWriter sw = new StringWriter();
			entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
			String html = sw.toString();
			assertTrue(html.contains("SYSSH200"), "Tier 1 package-cache statement table rendered");
			assertTrue(html.contains("data:image/png;base64,"), "Tier 2 PNG timeline embedded");
			assertTrue(html.contains("/deadlock/db2"), "Viewer link rendered");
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
		ctx.addServlet(DeadlockDb2Servlet.class,      "/deadlock/db2");
		ctx.addServlet(Db2DeadlockParseServlet.class, "/api/db2/deadlock-parse");
		server.setHandler(ctx);
		server.start();
		try
		{
			int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
			HttpClient client = HttpClient.newHttpClient();

			HttpResponse<String> getResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/deadlock/db2")).GET().build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, getResp.statusCode(), "GET /deadlock/db2");
			assertTrue(getResp.body().startsWith("<!DOCTYPE html>"), "DOCTYPE present");

			String body = "log=" + URLEncoder.encode(SAMPLE_DB2_EVMONFMT, StandardCharsets.UTF_8);
			HttpResponse<String> parseResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/db2/deadlock-parse"))
							.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
							.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, parseResp.statusCode(), "POST /api/db2/deadlock-parse");
			JsonNode json = new ObjectMapper().readTree(parseResp.body());
			assertEquals(701L, json.get("columns").get("VictimApplHandle").asLong(), "VictimApplHandle=701");
		}
		finally
		{
			server.stop();
		}
		System.out.println("PASS 2: testTwoTierDsrAndJettyServlets");
	}

	public static void main(String[] args) throws Exception
	{
		testParseXmlAndEvmonFmt();
		testTwoTierDsrAndJettyServlets();
		System.out.println("ALL IBM DB2 DEADLOCK TESTS PASSED!");
		System.exit(0);
	}
}

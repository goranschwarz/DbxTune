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
package com.dbxtune.pcs.report.content.ase;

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
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.h2.tools.SimpleResultSet;

import com.dbxtune.CounterController;
import com.dbxtune.CounterControllerNoOp;
import com.dbxtune.central.controllers.AseDeadlockParseServlet;
import com.dbxtune.central.controllers.DeadlockAseServlet;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.ase.AseDeadlock;
import com.dbxtune.cm.ase.AseDeadlock.AseProcess;
import com.dbxtune.cm.ase.AseDeadlockTimelinePainter;
import com.dbxtune.cm.ase.CmDeadlock;
import com.dbxtune.pcs.PersistWriterJdbc;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.ResultSetMetaDataCached;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained unit &amp; H2/Jetty integration tests for SAP ASE deadlock support.
 */
public class AseDeadlocksTest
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

	public static void testMonDeadLockRowsAndRoundTrip()
	{
		Timestamp ts = Timestamp.valueOf("2026-11-30 14:22:10.450");

		Map<String, Object> r1 = new LinkedHashMap<>();
		r1.put("DeadlockID",     14);
		r1.put("VictimKPID",     900101);
		r1.put("ResolveTime",    ts);
		r1.put("ObjectDBID",     5);
		r1.put("ObjectDBName",   "tpcc");
		r1.put("ObjectID",       128000456L);
		r1.put("ObjectName",     "accounts");
		r1.put("PageNumber",     1840L);
		r1.put("RowNumber",      1);
		r1.put("WaitSPID",       47);
		r1.put("WaitKPID",       900101);
		r1.put("WaitFamilyID",   0);
		r1.put("WaitUserName",   "app_login");
		r1.put("WaitApplName",   "TransferSvc");
		r1.put("WaitHostName",   "app01");
		r1.put("WaitLockType",   "exclusive row");
		r1.put("WaitTime",       1420L);
		r1.put("HeldSPID",       52);
		r1.put("HeldKPID",       900202);
		r1.put("HeldFamilyID",   0);
		r1.put("HeldUserName",   "app_login");
		r1.put("HeldApplName",   "BillingSvc");
		r1.put("HeldProcName",   "usp_credit");
		r1.put("HeldLineNumber", 29);
		r1.put("HeldLockType",   "exclusive row");
		r1.put("HeldCommand",    "UPDATE");

		Map<String, Object> r2 = new LinkedHashMap<>();
		r2.put("DeadlockID",     14);
		r2.put("VictimKPID",     900101);
		r2.put("ResolveTime",    ts);
		r2.put("ObjectDBID",     5);
		r2.put("ObjectDBName",   "tpcc");
		r2.put("ObjectID",       128000456L);
		r2.put("ObjectName",     "accounts");
		r2.put("PageNumber",     1842L);
		r2.put("RowNumber",      3);
		r2.put("WaitSPID",       52);
		r2.put("WaitKPID",       900202);
		r2.put("WaitFamilyID",   0);
		r2.put("WaitLockType",   "exclusive row");
		r2.put("WaitTime",       850L);
		r2.put("HeldSPID",       47);
		r2.put("HeldKPID",       900101);
		r2.put("HeldFamilyID",   0);
		r2.put("HeldProcName",   "usp_debit");
		r2.put("HeldLineNumber", 42);
		r2.put("HeldLockType",   "exclusive row");
		r2.put("HeldCommand",    "UPDATE");

		List<AseDeadlock> list = AseDeadlock.parseMonDeadLockRows(Arrays.asList(r1, r2), null);
		assertEquals(1, list.size(), "Grouped into 1 AseDeadlock");
		AseDeadlock dl = list.get(0);
		assertEquals(14, dl.deadlockId, "DeadlockID");
		assertEquals(Arrays.asList(47, 52), dl.getSpids(), "Victim SPID 47 ordered first");

		AseProcess v = dl.getVictim();
		assertEquals(47, v.spid, "Victim SPID");
		assertEquals("usp_debit (line 42)", v.getProcNameAndLine(), "Victim HeldProcName merged onto waiter SPID 47");
		assertEquals(1420L, v.waitTimeMs, "Measured WaitTime ms");
		assertTrue(dl.hasMeasuredWaitTimes(), "Measured wait times flag");
		assertEquals("tpcc..accounts", dl.getObjects(), "Qualified object name");
		assertTrue(dl.getWaitResourceSql().contains("DBCC page('tpcc', 1840, 1)"), "DBCC page lookup SQL generated");

		// Round-trip via canonical toReportText()
		String rep = dl.toReportText();
		List<AseDeadlock> rt = AseDeadlock.parseText(rep, null);
		assertEquals(1, rt.size(), "Round-trip parse count");
		assertEquals(47, rt.get(0).getVictim().spid, "Round-trip victim SPID");
		assertEquals(1420L, rt.get(0).getVictim().waitTimeMs, "Round-trip measured wait ms");

		BufferedImage img = AseDeadlockTimelinePainter.paint(dl, 2);
		assertEquals(960, img.getWidth(), "PNG width");
		assertTrue(img.getHeight() > 140, "PNG height");
		assertTrue(AseDeadlockTimelinePainter.toHtmlImg(dl, 2).startsWith("<img width='960'"), "HTML img tag");
		System.out.println("PASS 1: testMonDeadLockRowsAndRoundTrip");
	}

	public static void testErrorLogDeadlockParsing()
	{
		String errLog = ""
				+ "00:0006:00000:00047:2026/11/30 14:25:01.12 server  Deadlock Id 19 detected\n"
				+ "Deadlock Id 19: detected. 1 deadlock chain(s) involved.\n"
				+ "Deadlock Id 19: Process (Familyid 0, Spid 47, Suid 1) was executing a UPDATE command in the procedure 'usp_transfer' at line 42.\n"
				+ "SQL Text: update dbo.accounts set balance = balance - 100 where acct_id = 200\n"
				+ "Process (Familyid 0, Spid 52, Suid 1) was executing a UPDATE command at line 1.\n"
				+ "SQL Text: update dbo.accounts set balance = balance + 100 where acct_id = 100\n"
				+ "Deadlock Id 19: Process (Familyid 0, Spid 52) was waiting for a 'exclusive row' lock on row 3 of page 1842 of the 'accounts' table in database 'tpcc' (5) but process (Familyid 0, Spid 47) already held a 'exclusive row' lock on it.\n"
				+ "Deadlock Id 19: Process (Familyid 0, Spid 47) was waiting for a 'exclusive row' lock on row 1 of page 1840 of the 'accounts' table in database 'tpcc' (5) but process (Familyid 0, Spid 52) already held a 'exclusive row' lock on it.\n"
				+ "Deadlock Id 19: Process (Familyid 0, Spid 47) was chosen as the victim. End of deadlock information.\n";

		List<AseDeadlock> list = AseDeadlock.parseText(errLog, null);
		assertEquals(1, list.size(), "Parsed 1 errorlog deadlock");
		AseDeadlock d = list.get(0);
		assertEquals(19, d.deadlockId, "Deadlock Id 19");
		assertEquals(47, d.getVictim().spid, "Victim SPID 47");
		assertEquals("tpcc..accounts", d.getObjects(), "Errorlog table & db parsed");
		assertTrue(d.getVictim().getStatement().contains("acct_id = 200"), "SQL Text parsed");
		System.out.println("PASS 2: testErrorLogDeadlockParsing");
	}

	public static void testDsrAndJettyServlets() throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));
		CmDeadlock cm = new CmDeadlock(CounterController.getInstance(), null);
		assertEquals(Type.MEDIUM, cm.getTemplateLevel(), "CmDeadlock set to Type.MEDIUM");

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
				DriverManager.getConnection("jdbc:h2:mem:ase_dl_dsr;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			try (Statement st = conn.createStatement())
			{
				st.execute("CREATE TABLE \"CmSummary_diff\" (\"SessionSampleTime\" TIMESTAMP, \"NumDeadlocks\" INT)");
				st.execute("INSERT INTO \"CmSummary_diff\" VALUES ('2026-11-30 14:25:00', 1)");

				st.execute("CREATE TABLE \"CmDeadlock_abs\" ("
						+ "\"SessionSampleTime\" TIMESTAMP, \"DeadlockID\" INT, \"VictimKPID\" INT, \"ResolveTime\" TIMESTAMP, "
						+ "\"ObjectDBID\" INT, \"ObjectName\" VARCHAR(128), \"PageNumber\" BIGINT, \"RowNumber\" INT, "
						+ "\"WaitSPID\" INT, \"WaitKPID\" INT, \"WaitFamilyID\" INT, \"WaitUserName\" VARCHAR(64), \"WaitLockType\" VARCHAR(64), \"WaitTime\" INT, "
						+ "\"HeldSPID\" INT, \"HeldKPID\" INT, \"HeldFamilyID\" INT, \"HeldUserName\" VARCHAR(64), \"HeldApplName\" VARCHAR(64), \"HeldCommand\" VARCHAR(64), \"HeldLockType\" VARCHAR(64))");
				st.execute("INSERT INTO \"CmDeadlock_abs\" VALUES ('2026-11-30 14:25:00', 7, 111, '2026-11-30 14:24:58.100', 4, 'orders', 900, 2, 31, 111, 0, 'sa', 'exclusive row', 950, 38, 222, 0, 'sa', 'OrderApp', 'UPDATE', 'exclusive row')");
				st.execute("INSERT INTO \"CmDeadlock_abs\" VALUES ('2026-11-30 14:25:00', 7, 111, '2026-11-30 14:24:58.100', 4, 'orders', 901, 0, 38, 222, 0, 'sa', 'exclusive row', 410, 31, 111, 0, 'sa', 'OrderApp', 'DELETE', 'exclusive row')");
			}

			DailySummaryReportDefault dsr = new DailySummaryReportDefault();
			dsr.setConnection(conn);
			AseDeadlocks entry = new AseDeadlocks(dsr);
			entry.create(conn, "ase-prod", Configuration.getCombinedConfiguration(), new Configuration());

			assertEquals(1, entry.getDeadlockSummaryPeriodCount(), "Summary count=1");
			assertEquals(IssueLevel.FYI, entry.getIssueLevel(), "IssueLevel.FYI");
			assertEquals(1, entry.getParsedDeadlocks().size(), "1 parsed deadlock from legacy CmDeadlock_abs");

			StringWriter sw = new StringWriter();
			entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
			String html = sw.toString();
			assertTrue(html.contains("data:image/png;base64,"), "PNG timeline embedded");
			assertTrue(html.contains("/deadlock/ase"), "Viewer link rendered");
		}
		finally
		{
			System.setOut(origOut);
			System.setErr(origErr);
		}

		String logs = logCapture.toString(StandardCharsets.UTF_8);
		assertTrue(!logs.contains("Problems getting") && !logs.contains(" ERROR "), "Zero DSR SQL warnings/errors:\n" + logs);

		// Embedded Jetty servlet test
		Server server = new Server(0);
		ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
		ctx.setContextPath("/");
		ctx.addServlet(DeadlockAseServlet.class,      "/deadlock/ase");
		ctx.addServlet(AseDeadlockParseServlet.class, "/api/ase/deadlock-parse");
		server.setHandler(ctx);
		server.start();
		try
		{
			int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
			HttpClient client = HttpClient.newHttpClient();

			HttpResponse<String> getResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/deadlock/ase")).GET().build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, getResp.statusCode(), "GET /deadlock/ase");
			assertTrue(getResp.body().startsWith("<!DOCTYPE html>"), "DOCTYPE present");

			String rowsJson = "[{\"DeadlockID\":5,\"VictimKPID\":10,\"WaitSPID\":21,\"WaitKPID\":10,\"HeldSPID\":22,\"HeldKPID\":20,\"ObjectName\":\"t1\",\"WaitLockType\":\"exclusive page\",\"WaitTime\":500},"
					+ "{\"DeadlockID\":5,\"VictimKPID\":10,\"WaitSPID\":22,\"WaitKPID\":20,\"HeldSPID\":21,\"HeldKPID\":10,\"ObjectName\":\"t2\",\"WaitLockType\":\"exclusive page\",\"WaitTime\":200}]";
			String body = "rowsJson=" + URLEncoder.encode(rowsJson, StandardCharsets.UTF_8);
			HttpResponse<String> parseResp = client.send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ase/deadlock-parse"))
							.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
							.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			assertEquals(200, parseResp.statusCode(), "POST /api/ase/deadlock-parse");
			JsonNode json = new ObjectMapper().readTree(parseResp.body());
			assertEquals(21, json.get("columns").get("VictimSpid").asInt(), "Parsed VictimSpid=21");
		}
		finally
		{
			server.stop();
		}
		System.out.println("PASS 3: testDsrAndJettyServlets");
	}

	public static void testCmDeadlockDdlAndIsolation() throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));

		// 1. ASE 15.7+/16.x monDeadLock already has native ObjectDBName (plus HeldProcedureName / WaitProcedureName)
		SimpleResultSet ase16Src = new SimpleResultSet();
		ase16Src.addColumn("DeadlockID",        Types.INTEGER,   0, 0);
		ase16Src.addColumn("VictimKPID",        Types.INTEGER,   0, 0);
		ase16Src.addColumn("ResolveTime",       Types.TIMESTAMP, 0, 0);
		ase16Src.addColumn("ObjectDBID",        Types.INTEGER,   0, 0);
		ase16Src.addColumn("ObjectID",          Types.INTEGER,   0, 0);
		ase16Src.addColumn("ObjectDBName",      Types.VARCHAR,  30, 0);
		ase16Src.addColumn("ObjectName",        Types.VARCHAR,  30, 0);
		ase16Src.addColumn("HeldProcedureName", Types.VARCHAR,  60, 0);
		ase16Src.addColumn("WaitProcedureName", Types.VARCHAR,  60, 0);

		CmDeadlock cm16 = new CmDeadlock(CounterController.getInstance(), null);
		cm16.initBaseColumnsFromMetaData(ase16Src.getMetaData());
		assertTrue(cm16.hasNativeObjectDBName(), "ASE 16 monDeadLock detected native ObjectDBName");

		SimpleResultSet cm16Out = cm16.createEmptyResultSet();
		ResultSetMetaData md16 = cm16Out.getMetaData();
		Set<String> cols16 = new HashSet<>();
		int objDbNameCount16 = 0;
		for (int i = 1; i <= md16.getColumnCount(); i++)
		{
			String lbl = md16.getColumnLabel(i);
			String low = lbl.toLowerCase(Locale.ROOT);
			assertTrue(cols16.add(low), "No duplicate column in ASE 16 CmDeadlock metadata: " + lbl);
			if ("objectdbname".equals(low))
				objDbNameCount16++;
		}
		assertEquals(1, objDbNameCount16, "Exactly 1 ObjectDBName column for ASE 16");
		assertTrue(cols16.contains("deadlockgraphtext"), "DeadlockGraphText column appended");

		cm16.setResultSetMetaData(new ResultSetMetaDataCached(md16, DbUtils.DB_PROD_NAME_SYBASE_ASE).createNormalizedRsmd(DbUtils.DB_PROD_NAME_SYBASE_ASE));
		try (DbxConnection h2 = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:ase_dl_ddl16;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			PersistWriterJdbc pw = new PersistWriterJdbc();
			assertTrue(pw.saveDdl(h2, null, cm16), "PersistWriterJdbc.saveDdl succeeds for ASE 16 CmDeadlock on fresh H2 DB");
			try (Statement st = h2.createStatement();
			     ResultSet rs = st.executeQuery("SELECT \"ObjectDBName\", \"DeadlockGraphText\" FROM \"CmDeadlock_abs\" WHERE 1 = 2"))
			{
				assertEquals(2, rs.getMetaData().getColumnCount(), "CmDeadlock_abs created in H2 with ObjectDBName + DeadlockGraphText");
			}
		}

		// 2. Older ASE monDeadLock without native ObjectDBName -> synthetic ObjectDBName appended once
		SimpleResultSet legacySrc = new SimpleResultSet();
		legacySrc.addColumn("DeadlockID",  Types.INTEGER,   0, 0);
		legacySrc.addColumn("VictimKPID",  Types.INTEGER,   0, 0);
		legacySrc.addColumn("ResolveTime", Types.TIMESTAMP, 0, 0);
		legacySrc.addColumn("ObjectDBID",  Types.INTEGER,   0, 0);
		legacySrc.addColumn("ObjectName",  Types.VARCHAR,  30, 0);

		CmDeadlock cmLegacy = new CmDeadlock(CounterController.getInstance(), null);
		cmLegacy.initBaseColumnsFromMetaData(legacySrc.getMetaData());
		assertTrue(!cmLegacy.hasNativeObjectDBName(), "Legacy monDeadLock detected missing native ObjectDBName");

		SimpleResultSet cmLegacyOut = cmLegacy.createEmptyResultSet();
		ResultSetMetaData mdLegacy = cmLegacyOut.getMetaData();
		Set<String> colsLegacy = new HashSet<>();
		int objDbNameCountLegacy = 0;
		for (int i = 1; i <= mdLegacy.getColumnCount(); i++)
		{
			String lbl = mdLegacy.getColumnLabel(i);
			String low = lbl.toLowerCase(Locale.ROOT);
			assertTrue(colsLegacy.add(low), "No duplicate column in legacy CmDeadlock metadata: " + lbl);
			if ("objectdbname".equals(low))
				objDbNameCountLegacy++;
		}
		assertEquals(1, objDbNameCountLegacy, "Exactly 1 synthetic ObjectDBName column for legacy ASE");
		cmLegacy.setResultSetMetaData(new ResultSetMetaDataCached(mdLegacy, DbUtils.DB_PROD_NAME_SYBASE_ASE).createNormalizedRsmd(DbUtils.DB_PROD_NAME_SYBASE_ASE));
		try (DbxConnection h2 = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:ase_dl_ddl_leg;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			PersistWriterJdbc pw = new PersistWriterJdbc();
			assertTrue(pw.saveDdl(h2, null, cmLegacy), "PersistWriterJdbc.saveDdl succeeds for legacy CmDeadlock");
		}

		// 3. ASE 16 HeldProcedureName / WaitProcedureName column aliases parsed into AseProcess.procName
		Map<String, Object> r16a = new LinkedHashMap<>();
		r16a.put("DeadlockID", 21); r16a.put("VictimKPID", 100); r16a.put("WaitSPID", 10); r16a.put("WaitKPID", 100);
		r16a.put("HeldSPID", 11);   r16a.put("HeldKPID", 200);   r16a.put("ObjectDBName", "PML"); r16a.put("ObjectName", "orders");
		r16a.put("WaitProcedureName", "usp_wait_proc"); r16a.put("HeldProcedureName", "usp_held_proc");
		Map<String, Object> r16b = new LinkedHashMap<>();
		r16b.put("DeadlockID", 21); r16b.put("VictimKPID", 100); r16b.put("WaitSPID", 11); r16b.put("WaitKPID", 200);
		r16b.put("HeldSPID", 10);   r16b.put("HeldKPID", 100);   r16b.put("ObjectDBName", "PML"); r16b.put("ObjectName", "orders");
		List<AseDeadlock> dl16 = AseDeadlock.parseMonDeadLockRows(Arrays.asList(r16a, r16b), null);
		assertEquals(1, dl16.size(), "Parsed ASE 16 deadlock");
		assertEquals("usp_wait_proc", dl16.get(0).getVictim().procName, "WaitProcedureName parsed onto victim");
		assertEquals("usp_held_proc", dl16.get(0).processes.get(1).procName, "HeldProcedureName parsed onto blocker");

		// 4. PersistWriterJdbc.saveDdl isolates a non-severe duplicate-column DDL error in one CM so other CMs still succeed
		SimpleResultSet dupSrs = new SimpleResultSet();
		dupSrs.addColumn("ColA", Types.INTEGER, 0, 0);
		dupSrs.addColumn("ColA", Types.INTEGER, 0, 0);
		CountersModel brokenCm = new CountersModel(CounterController.getInstance(), null, "CmBrokenDup", "Test", null, null, null, null, null, null, null, 0, 0, false, true, 0);
		brokenCm.setResultSetMetaData(new ResultSetMetaDataCached(dupSrs.getMetaData(), DbUtils.DB_PROD_NAME_SYBASE_ASE).createNormalizedRsmd(DbUtils.DB_PROD_NAME_SYBASE_ASE));

		SimpleResultSet okSrs = new SimpleResultSet();
		okSrs.addColumn("GoodCol", Types.INTEGER, 0, 0);
		CountersModel healthyCm = new CountersModel(CounterController.getInstance(), null, "CmHealthyAfterBroken", "Test", null, null, null, null, null, null, null, 0, 0, false, true, 0);
		healthyCm.setResultSetMetaData(new ResultSetMetaDataCached(okSrs.getMetaData(), DbUtils.DB_PROD_NAME_SYBASE_ASE).createNormalizedRsmd(DbUtils.DB_PROD_NAME_SYBASE_ASE));

		try (DbxConnection h2 = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:ase_dl_iso;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			PersistWriterJdbc pw = new PersistWriterJdbc();
			boolean brokenOk  = pw.saveDdl(h2, null, brokenCm);
			assertTrue(!brokenOk, "Non-severe per-CM duplicate-column DDL failure returns false instead of throwing RuntimeException");
			boolean healthyOk = pw.saveDdl(h2, null, healthyCm);
			assertTrue(healthyOk, "Subsequent healthy CM still creates its DDL tables cleanly");
			try (Statement st = h2.createStatement();
			     ResultSet rs = st.executeQuery("SELECT \"GoodCol\" FROM \"CmHealthyAfterBroken_abs\" WHERE 1 = 2"))
			{
				assertEquals(1, rs.getMetaData().getColumnCount(), "CmHealthyAfterBroken_abs created in H2");
			}
		}

		System.out.println("PASS 4: testCmDeadlockDdlAndIsolation");
	}

	public static void main(String[] args) throws Exception
	{
		testMonDeadLockRowsAndRoundTrip();
		testErrorLogDeadlockParsing();
		testDsrAndJettyServlets();
		testCmDeadlockDdlAndIsolation();
		System.out.println("ALL SAP ASE DEADLOCK TESTS PASSED!");
		System.exit(0);
	}
}

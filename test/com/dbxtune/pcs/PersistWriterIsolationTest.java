/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 * 
 * This file is part of DbxTune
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
package com.dbxtune.pcs;

import java.lang.reflect.Method;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.h2.tools.SimpleResultSet;

import com.dbxtune.CounterController;
import com.dbxtune.CounterControllerNoOp;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.graph.TrendGraphDataPoint;
import com.dbxtune.sql.ResultSetMetaDataCached;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.DbUtils;

/**
 * Self-contained H2 tests proving that:
 * 1. Non-severe per-CM saveDdl() failures (e.g. duplicate column name) isolate that CM,
 *    back off after 3 attempts, retry after backoff or column-metadata change, and reset on cache clear.
 * 2. Severe/connection saveDdl() failures (closed connection or isSevereProblem() == true)
 *    throw PersistWriterSevereException and immediately abort the writer in PersistentCounterHandler.consume().
 * 3. PersistentCounterHandler.consume() isolates an unexpected RuntimeException in one CM's saveDdl()
 *    and a non-severe duplicate-column CM so healthy CMs AND MonSessionSamples still persist to H2.
 * 4. PersistWriterJdbc.saveSample() isolates a RuntimeException in one CM's saveCounterData() / saveGraphData()
 *    so MonSessionSamples and remaining healthy CMs still commit to H2.
 */
public class PersistWriterIsolationTest
{
	private static void assertTrue(boolean cond, String msg)
	{
		if (!cond)
			throw new AssertionError("ASSERT FAILED: " + msg);
	}

	private static void assertEquals(Object expected, Object actual, String msg)
	{
		if (expected == null ? actual != null : !expected.equals(actual))
			throw new AssertionError("ASSERT FAILED: " + msg + " | expected=" + expected + " actual=" + actual);
	}

	private static CountersModel makeSimpleCm(String name, String... colNames) throws Exception
	{
		SimpleResultSet srs = new SimpleResultSet();
		for (String col : colNames)
			srs.addColumn(col, Types.INTEGER, 0, 0);

		CountersModel cm = new CountersModel(CounterController.getInstance(), null, name, "Test", null, null, null, null, null, null, null, 0, 0, false, true, 0);
		cm.setResultSetMetaData(new ResultSetMetaDataCached(srs.getMetaData(), DbUtils.DB_PROD_NAME_SYBASE_ASE).createNormalizedRsmd(DbUtils.DB_PROD_NAME_SYBASE_ASE));
		return cm;
	}

	private static class RowCountersModel extends CountersModel
	{
		private static final long serialVersionUID = 1L;
		private final List<String> _cols;
		private final List<List<Object>> _rows;
		private final Timestamp _ts;
		private final boolean _throwInGetData;
		private final Map<String, TrendGraphDataPoint> _graphs = new HashMap<>();

		RowCountersModel(String name, List<String> cols, List<List<Object>> rows, Timestamp ts, boolean throwInGetData) throws Exception
		{
			super(CounterController.getInstance(), null, name, "Test", null, null, null, null, null, null, null, 0, 0, false, true, 0);
			_cols = cols;
			_rows = rows;
			_ts = ts;
			_throwInGetData = throwInGetData;

			SimpleResultSet srs = new SimpleResultSet();
			for (String col : cols)
				srs.addColumn(col, Types.INTEGER, 0, 0);
			setResultSetMetaData(new ResultSetMetaDataCached(srs.getMetaData(), DbUtils.DB_PROD_NAME_SYBASE_ASE).createNormalizedRsmd(DbUtils.DB_PROD_NAME_SYBASE_ASE));
		}

		void addBrokenGraph(String name)
		{
			// hasData()==true with null data array triggers IllegalArgumentException in saveGraphData()
			TrendGraphDataPoint tgdp = new TrendGraphDataPoint(name, name, "", TrendGraphDataPoint.Category.OTHER, false, false, new String[] { "s1" }, TrendGraphDataPoint.LabelType.Static)
			{
				@Override public boolean hasData()  { return true; }
				@Override public Double[] getData() { return null; }
			};
			_graphs.put(name, tgdp);
		}

		@Override public boolean hasValidSampleData()             { return true; }
		@Override public boolean hasAbsData()                     { return true; }
		@Override public boolean hasDiffData()                    { return false; }
		@Override public boolean hasRateData()                    { return false; }
		@Override public boolean isPersistCountersAbsEnabled()    { return true; }
		@Override public boolean isPersistCountersDiffEnabled()   { return false; }
		@Override public boolean isPersistCountersRateEnabled()   { return false; }
		@Override public Timestamp getTimestamp()                 { return _ts; }
		@Override public int getLastSampleInterval()              { return 30000; }
		@Override public boolean isNewDeltaOrRateRow(int r)       { return false; }
		@Override public boolean isAggregateRow(int r)            { return false; }
		@Override public boolean hasTrendGraphData()              { return !_graphs.isEmpty(); }
		@Override public Map<String, TrendGraphDataPoint> getTrendGraphData() { return _graphs; }

		@Override
		public List<List<Object>> getDataCollection(int whatData)
		{
			if (_throwInGetData)
				throw new IllegalStateException("Simulated unexpected per-CM RuntimeException in getDataCollection");
			return _rows;
		}

		@Override
		public List<String> getColNames(int whatData)
		{
			return _cols;
		}
	}

	private static void createSessionTables(DbxConnection h2) throws Exception
	{
		int[] tabIds = new int[] {
			PersistWriterBase.SESSIONS,
			PersistWriterBase.SESSION_SAMPLES,
			PersistWriterBase.SESSION_SAMPLE_DETAILES,
			PersistWriterBase.SESSION_SAMPLE_SUM
		};
		for (int tabId : tabIds)
		{
			List<String> ddlList = PersistWriterBase.getTableDdlString(h2, null, tabId, null);
			try (Statement st = h2.createStatement())
			{
				for (String ddl : ddlList)
					st.execute(ddl);
			}
		}
	}

	private static void invokeConsume(PersistentCounterHandler pch, PersistContainer cont) throws Exception
	{
		Method m = PersistentCounterHandler.class.getDeclaredMethod("consume", PersistContainer.class, long.class);
		m.setAccessible(true);
		m.invoke(pch, cont, 0L);
	}

	public static void testDdlBackoffAndResets() throws Exception
	{
		AtomicInteger ddlExecAttempts = new AtomicInteger(0);
		try (DbxConnection h2 = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:pcs_iso_backoff;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			PersistWriterJdbc pw = new PersistWriterJdbc()
			{
				@Override
				protected void saveDdl(DbxConnection conn, String schemaName, int type, CountersModel cm) throws SQLException
				{
					if (type == ABS)
						ddlExecAttempts.incrementAndGet();
					super.saveDdl(conn, schemaName, type, cm);
				}
			};
			pw.setDdlFailBackoffMs(120L);

			CountersModel broken = makeSimpleCm("CmDupBackoff", "DupCol", "DupCol");

			// First 3 attempts execute DDL and fail non-severely
			assertTrue(!pw.saveDdl(h2, null, broken), "Attempt 1 returns false");
			assertTrue(!pw.saveDdl(h2, null, broken), "Attempt 2 returns false");
			assertTrue(!pw.saveDdl(h2, null, broken), "Attempt 3 returns false");
			assertEquals(3, ddlExecAttempts.get(), "3 immediate DDL attempts executed");

			// Immediate 4th and 5th attempts must be skipped by backoff (no H2 DDL hit)
			assertTrue(!pw.saveDdl(h2, null, broken), "Attempt 4 skipped during backoff");
			assertTrue(!pw.saveDdl(h2, null, broken), "Attempt 5 skipped during backoff");
			assertEquals(3, ddlExecAttempts.get(), "No DDL executed during backoff window");

			// After backoff expires, periodic retry executes once and backs off again
			Thread.sleep(160L);
			assertTrue(!pw.saveDdl(h2, null, broken), "Attempt 6 executes after backoff expiry");
			assertEquals(4, ddlExecAttempts.get(), "Periodic retry executed after backoff expiry");
			assertTrue(!pw.saveDdl(h2, null, broken), "Attempt 7 skipped immediately after periodic retry");
			assertEquals(4, ddlExecAttempts.get(), "Backoff re-armed after periodic retry");

			// Fixing the CM's column metadata immediately resets backoff and succeeds
			SimpleResultSet fixedSrs = new SimpleResultSet();
			fixedSrs.addColumn("DupCol", Types.INTEGER, 0, 0);
			broken.setResultSetMetaData(new ResultSetMetaDataCached(fixedSrs.getMetaData(), DbUtils.DB_PROD_NAME_SYBASE_ASE).createNormalizedRsmd(DbUtils.DB_PROD_NAME_SYBASE_ASE));

			assertTrue(pw.saveDdl(h2, null, broken), "Column signature change bypasses backoff and succeeds");
			assertEquals(5, ddlExecAttempts.get(), "DDL executed immediately on column change");
			assertEquals(0, pw.getDdlFailureCount(broken), "Failure state cleared after success");

			// Also verify clearIsDdlCreatedCache() resets backoff state (midnight DB rollover)
			CountersModel broken2 = makeSimpleCm("CmDupRollover", "X", "X");
			pw.setDdlFailBackoffMs(60_000L);
			for (int i = 0; i < 3; i++)
				pw.saveDdl(h2, null, broken2);
			assertTrue(pw.shouldSkipDdlDueToBackoff(broken2), "broken2 is in backoff");
			pw.clearIsDdlCreatedCache();
			assertTrue(!pw.shouldSkipDdlDueToBackoff(broken2), "clearIsDdlCreatedCache resets backoff state");
		}
		System.out.println("PASS 1: testDdlBackoffAndResets");
	}

	public static void testSevereAndClosedAbortWriter() throws Exception
	{
		// Case A: Closed connection in saveDdl() must throw PersistWriterSevereException
		DbxConnection closedConn = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:pcs_iso_closed;DB_CLOSE_DELAY=-1", "sa", ""));
		closedConn.close();

		CountersModel cm1 = makeSimpleCm("CmClosedTest", "Val1");
		PersistWriterJdbc pwClosed = new PersistWriterJdbc();
		boolean caughtClosed = false;
		try
		{
			pwClosed.saveDdl(closedConn, null, cm1);
		}
		catch (PersistWriterSevereException ex)
		{
			caughtClosed = true;
		}
		assertTrue(caughtClosed, "Closed connection in saveDdl() throws PersistWriterSevereException");

		// Case B: Severe DB error (isSevereProblem() == true) aborts PersistentCounterHandler.consume()
		//         for the failing writer without invoking saveSample() or subsequent CMs, while
		//         still allowing the NEXT writer to run.
		AtomicInteger cm2DdlCalls = new AtomicInteger(0);
		AtomicInteger saveSampleCalls = new AtomicInteger(0);
		AtomicInteger endOfSampleErrorCalls = new AtomicInteger(0);
		AtomicInteger nextWriterSampleCalls = new AtomicInteger(0);

		try (DbxConnection h2 = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:pcs_iso_severe;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			PersistWriterJdbc severeWriter = new PersistWriterJdbc()
			{
				{
					_mainConn = h2;
					setSessionStarted(true);
				}

				@Override public void beginOfSample(PersistContainer cont) {}
				@Override public void endOfSample(PersistContainer cont, boolean caughtErrors)
				{
					if (caughtErrors)
						endOfSampleErrorCalls.incrementAndGet();
				}
				@Override
				protected boolean isSevereProblem(DbxConnection conn, SQLException e)
				{
					// Simulate severe error (e.g. disk full) without shutting down test JVM
					return true;
				}
				@Override
				public boolean saveDdl(CountersModel cm)
				{
					if ("CmSecond".equals(cm.getName()))
						cm2DdlCalls.incrementAndGet();
					return super.saveDdl(cm);
				}
				@Override
				public void saveSample(PersistContainer cont)
				{
					saveSampleCalls.incrementAndGet();
				}
			};

			PersistWriterJdbc nextWriter = new PersistWriterJdbc()
			{
				{ setSessionStarted(true); }
				@Override public String getName() { return "NextWriter"; }
				@Override public void beginOfSample(PersistContainer cont) {}
				@Override public void endOfSample(PersistContainer cont, boolean caughtErrors) {}
				@Override public boolean saveDdl(CountersModel cm) { return true; }
				@Override public void saveSample(PersistContainer cont) { nextWriterSampleCalls.incrementAndGet(); }
			};

			PersistentCounterHandler pch = new PersistentCounterHandler(null, null)
			{
				@Override public boolean isRunning() { return true; }
			};
			pch.getWriters().add(severeWriter);
			pch.getWriters().add(nextWriter);

			Timestamp now = new Timestamp(System.currentTimeMillis());
			PersistContainer cont = new PersistContainer(new PersistContainer.HeaderInfo(now, "TEST_ASE", "testhost", now));
			cont.add(makeSimpleCm("CmFirstSevere", "Dup", "Dup"));
			cont.add(makeSimpleCm("CmSecond", "OkCol"));

			invokeConsume(pch, cont);

			assertEquals(0, cm2DdlCalls.get(), "Severe DDL error stops DDL loop immediately (CmSecond not called)");
			assertEquals(0, saveSampleCalls.get(), "Severe DDL error skips saveSample() for aborted writer");
			assertEquals(1, endOfSampleErrorCalls.get(), "Severe DDL error calls endOfSample(cont, true)");
			assertEquals(1, nextWriterSampleCalls.get(), "Next writer still runs after severe error in first writer");
		}
		System.out.println("PASS 2: testSevereAndClosedAbortWriter");
	}

	public static void testEndToEndConsumeAndSaveSampleIsolation() throws Exception
	{
		try (DbxConnection h2 = DbxConnection.createDbxConnection(
				DriverManager.getConnection("jdbc:h2:mem:pcs_iso_e2e;DB_CLOSE_DELAY=-1", "sa", "")))
		{
			createSessionTables(h2);

			Timestamp now = new Timestamp(System.currentTimeMillis());
			PersistWriterJdbc jdbcWriter = new PersistWriterJdbc()
			{
				{
					_mainConn = h2;
					setSessionStarted(true);
					setSessionStartTime(now);
				}
				@Override public void beginOfSample(PersistContainer cont) {}
				@Override public void endOfSample(PersistContainer cont, boolean caughtErrors)
				{
					if (caughtErrors)
						throw new AssertionError("endOfSample(caughtErrors=true) must NOT be called for isolated per-CM errors");
				}
			};

			// 1) CM that throws an unexpected RuntimeException during saveDdl()
			CountersModel runtimeDdlCm = new CountersModel(CounterController.getInstance(), null, "CmRuntimeDdl", "Test", null, null, null, null, null, null, null, 0, 0, false, true, 0)
			{
				private static final long serialVersionUID = 1L;
				@Override
				public ResultSetMetaDataCached getResultSetMetaData()
				{
					throw new NullPointerException("Simulated unexpected NPE in getResultSetMetaData");
				}
			};

			// 2) CM with duplicate column name (non-severe H2 42121 DDL failure)
			CountersModel dupColCm = makeSimpleCm("CmBrokenDupCol", "ObjectDBName", "ObjectDBName");

			// 3) CM whose DDL succeeds, but saveCounterData() throws a RuntimeException
			RowCountersModel runtimeSaveCm = new RowCountersModel(
					"CmRuntimeSave",
					Arrays.asList("MetricA"),
					Collections.singletonList(Arrays.<Object>asList(11)),
					now,
					true);

			// 4) CM whose DDL & rows succeed, but has a broken TrendGraphDataPoint (null data array -> IllegalArgumentException)
			RowCountersModel brokenGraphCm = new RowCountersModel(
					"CmBrokenGraph",
					Arrays.asList("MetricB"),
					Collections.singletonList(Arrays.<Object>asList(22)),
					now,
					false);
			brokenGraphCm.addBrokenGraph("BrokenGraph1");

			// 5) Healthy CM AFTER all 4 broken CMs (simulates CmStmntCacheDetails after CmDeadlock)
			RowCountersModel healthyCm = new RowCountersModel(
					"CmHealthyStmntCache",
					Arrays.asList("Hashkey", "ExecCount"),
					Collections.singletonList(Arrays.<Object>asList(999, 42)),
					now,
					false);

			PersistentCounterHandler pch = new PersistentCounterHandler(null, null)
			{
				@Override public boolean isRunning() { return true; }
			};
			pch.getWriters().add(jdbcWriter);

			PersistContainer cont = new PersistContainer(new PersistContainer.HeaderInfo(now, "PROD_A2_ASE", "testhost", now));
			cont.add(runtimeDdlCm);
			cont.add(dupColCm);
			cont.add(runtimeSaveCm);
			cont.add(brokenGraphCm);
			cont.add(healthyCm);

			invokeConsume(pch, cont);

			// Verify MonSessionSamples was committed
			try (Statement st = h2.createStatement();
			     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM \"MonSessionSamples\""))
			{
				assertTrue(rs.next(), "MonSessionSamples query returned row");
				assertEquals(1, rs.getInt(1), "MonSessionSamples has 1 committed sample row");
			}

			// Verify healthy CM after all broken CMs created its table and committed its row
			try (Statement st = h2.createStatement();
			     ResultSet rs = st.executeQuery("SELECT \"Hashkey\", \"ExecCount\" FROM \"CmHealthyStmntCache_abs\""))
			{
				assertTrue(rs.next(), "CmHealthyStmntCache_abs has committed row");
				assertEquals(999, rs.getInt(1), "Hashkey persisted");
				assertEquals(42,  rs.getInt(2), "ExecCount persisted");
			}

			// Verify CM with broken graph STILL saved its counter row and MonSessionSampleDetailes
			try (Statement st = h2.createStatement();
			     ResultSet rs = st.executeQuery("SELECT \"MetricB\" FROM \"CmBrokenGraph_abs\""))
			{
				assertTrue(rs.next(), "CmBrokenGraph_abs still committed its row despite broken TrendGraph");
				assertEquals(22, rs.getInt(1), "MetricB persisted");
			}
		}
		System.out.println("PASS 3: testEndToEndConsumeAndSaveSampleIsolation");
	}

	public static void main(String[] args) throws Exception
	{
		if (!CounterController.hasInstance())
			CounterController.setInstance(new CounterControllerNoOp(false));

		testDdlBackoffAndResets();
		testSevereAndClosedAbortWriter();
		testEndToEndConsumeAndSaveSampleIsolation();
		System.out.println("ALL PERSIST WRITER ISOLATION TESTS PASSED!");
		System.exit(0);
	}
}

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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.mgt.controllers;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.lang.invoke.MethodHandles;
import java.sql.Clob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.Version;
import com.dbxtune.cache.XmlPlanAseUtils;
import com.dbxtune.central.controllers.Helper;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.pcs.PersistWriterJdbc;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.pcs.report.content.ase.AseAbstract;
import com.dbxtune.pcs.report.content.db2.Db2Abstract;
import com.dbxtune.pcs.report.content.mysql.MySqlAbstract;
import com.dbxtune.pcs.report.content.oracle.OracleAbstract;
import com.dbxtune.pcs.report.content.postgres.PostgresAbstract;
import com.dbxtune.pcs.report.content.sqlserver.SqlServerAbstract;
import com.dbxtune.sql.SqlParserUtils;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Cross-vendor Top SQL Explorer endpoint on the collector.
 *
 * <pre>GET /api/mgt/top-sql</pre>
 *
 * <p>Aggregates SQL statement activity over any requested time range (including
 * across midnight / multiple daily-rolled H2 recording files) for:
 * <ul>
 *   <li>SQL Server ({@code SqlServerTune}) - {@code [CmExecQueryStats_diff]} or {@code [CmExecProcedureStats_diff]}</li>
 *   <li>PostgreSQL ({@code PostgresTune})  - {@code [CmPgStatements_diff]}</li>
 *   <li>Sybase ASE ({@code AseTune})       - {@code [MonSqlCapStatements]} or {@code [CmStmntCacheDetails_diff]}</li>
 *   <li>Oracle ({@code OracleTune})        - {@code [CmSqlStats_diff]}</li>
 *   <li>MySQL/MariaDB ({@code MySqlTune})  - {@code [CmStatements_diff]}</li>
 *   <li>Db2 ({@code Db2Tune})              - {@code [CmStatements_diff]}</li>
 *   <li>SAP HANA ({@code HanaTune})        - {@code [CmPlanCacheDetails_diff]}</li>
 *   <li>Fallback / In-flight               - {@code [CmActiveStatements_abs]}</li>
 * </ul>
 *
 * <p>Actions:
 * <ul>
 *   <li>{@code topSql} (default) - ranked statements + timeline buckets + sparklines + share percentages</li>
 *   <li>{@code detail}           - execution plans &amp; table/index DDL from {@code MonDdlStorage} / {@code CmActiveStatements}</li>
 * </ul>
 */
public class TopSqlServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final int DEFAULT_TOP_N       = 50;
	private static final int MAX_TOP_N           = 500;
	private static final int SQL_PREVIEW_MAX_LEN = 400;
	private static final int SQL_FULL_MAX_LEN    = 16384;
	private static final int MAX_PLANS_PER_STMT  = 10;

	public static final List<String> ALL_ANGLES = Collections.unmodifiableList(Arrays.asList(
			"share", "elapsed", "cpu", "wait", "lio", "pio", "write", "sort", "compile", "execs"
	));

	/** One day/segment H2 connection to scan. */
	public static class DayConnection
	{
		public final String        dateKey;
		public final DbxConnection conn;
		public final boolean       live;

		public DayConnection(String dateKey, DbxConnection conn, boolean live)
		{
			this.dateKey = dateKey;
			this.conn    = conn;
			this.live    = live;
		}
	}

	/** Parsed query parameters for TopSqlServlet. */
	public static class TopSqlRequest
	{
		public String    action        = "topSql";
		public Timestamp startTs;
		public Timestamp endTs;
		public String    rankBy        = "share";
		public String    aggMode       = "total";   // total | avg | share
		public String    dbname        = "";
		public String    source        = "auto";    // auto | sqlcap | cache | procs | active
		public String    search        = "";
		public int       topN          = DEFAULT_TOP_N;
		public long      minExecs      = 0L;
		public boolean   includeActive = true;
		public String    newRowsMode   = "auto";    // auto | strict | all
		public String    statementId   = "";
		public String    planHandle    = "";
		public String    objectName    = "";
		public String    sqlTextHint   = "";
		public boolean   allAvailable  = false;
	}

	/** Per-plan sub-aggregation inside a logical statement. */
	private static class PlanAgg
	{
		String planId;
		String planHandle;
		long   execs;
		double elapsedMs;
		double cpuMs;
		long   lio;
		long   pio;
		long   firstSeenMs = Long.MAX_VALUE;
		long   lastSeenMs  = Long.MIN_VALUE;

		void add(long ex, double elap, double cpu, long l, long p, long tsMs, String handle)
		{
			execs     += Math.max(0L, ex);
			elapsedMs += Math.max(0d, elap);
			cpuMs     += Math.max(0d, cpu);
			lio       += Math.max(0L, l);
			pio       += Math.max(0L, p);
			if (tsMs > 0)
			{
				if (tsMs < firstSeenMs) firstSeenMs = tsMs;
				if (tsMs > lastSeenMs)  lastSeenMs  = tsMs;
			}
			if (StringUtil.hasValue(handle) && StringUtil.isNullOrBlank(planHandle))
				planHandle = handle;
		}
	}

	/** Aggregated metrics for one logical SQL statement across all scanned samples & days. */
	private static class StatementAgg
	{
		String key;
		String statementId;
		String dbname       = "";
		String schemaOrUser = "";
		String objectName   = "";
		String sqlText      = "";
		String sampleText   = "";
		String planHandle   = "";

		long   sampleCount;
		long   firstSeenMs  = Long.MAX_VALUE;
		long   lastSeenMs   = Long.MIN_VALUE;

		long   execs;
		double elapsedMs;
		double cpuMs;
		double waitMs;
		long   lio;
		long   pio;
		long   writes;
		double sortSpill;
		long   compileCount;
		double compileMs;
		long   rows;

		boolean inFlight;
		boolean newlyCompiled;
		int     lastBucketIdx = -1;

		final Set<String>                      seenCompileKeys = new HashSet<>();
		final Map<String, PlanAgg>             planMap         = new LinkedHashMap<>();
		final Map<Integer, Double>             bucketElapMs    = new HashMap<>();
		final Map<Integer, Double>             bucketCpuMs     = new HashMap<>();
		final Map<Integer, Double>             bucketWaitMs    = new HashMap<>();
		final Map<Integer, Long>               bucketExecs     = new HashMap<>();
		final Map<Integer, Long>               bucketLio       = new HashMap<>();
		final Map<Integer, Long>               bucketPio       = new HashMap<>();
		final Map<Integer, Long>               bucketWrites    = new HashMap<>();
		final Map<Integer, Double>             bucketSort      = new HashMap<>();
		final Map<Integer, Long>               bucketCompCnt   = new HashMap<>();
		final Map<Integer, Double>             bucketCompMs    = new HashMap<>();
		final Map<String, Double>              extraSums       = new LinkedHashMap<>();
		final Map<String, Map<Integer,Double>> extraBuckets    = new LinkedHashMap<>();
		final Map<String, String>              extraStrings    = new LinkedHashMap<>();

		double pctElapsed, pctCpu, pctWait, pctLio, pctPio, pctWrite, pctSort, pctCompile, pctExecs;
		double maxSharePct;
		String maxShareAngle = "elapsed";

		void recordSample(long tsMs, int bucketIdx, long ex, double elap, double cpu, double wait,
				long l, long p, long wr, double sort, long compCnt, double compMs, long rw,
				String planIdVal, String planHandleVal, boolean isNewComp)
		{
			lastBucketIdx = bucketIdx;
			sampleCount++;
			if (tsMs > 0)
			{
				if (tsMs < firstSeenMs) firstSeenMs = tsMs;
				if (tsMs > lastSeenMs)  lastSeenMs  = tsMs;
			}
			execs        += Math.max(0L, ex);
			elapsedMs    += Math.max(0d, elap);
			cpuMs        += Math.max(0d, cpu);
			waitMs       += Math.max(0d, wait);
			lio          += Math.max(0L, l);
			pio          += Math.max(0L, p);
			writes       += Math.max(0L, wr);
			sortSpill    += Math.max(0d, sort);
			compileCount += Math.max(0L, compCnt);
			compileMs    += Math.max(0d, compMs);
			rows         += Math.max(0L, rw);

			if (isNewComp)
				newlyCompiled = true;

			if (StringUtil.hasValue(planHandleVal) && StringUtil.isNullOrBlank(planHandle))
				planHandle = planHandleVal;

			if (StringUtil.hasValue(planIdVal) && !"0".equals(planIdVal) && !"0x0000000000000000".equalsIgnoreCase(planIdVal))
			{
				PlanAgg pa = planMap.computeIfAbsent(planIdVal, k -> {
					PlanAgg x = new PlanAgg();
					x.planId = k;
					return x;
				});
				pa.add(ex, elap, cpu, l, p, tsMs, planHandleVal);
			}

			if (bucketIdx >= 0)
			{
				if (elap    > 0d) bucketElapMs .merge(bucketIdx, elap,    Double::sum);
				if (cpu     > 0d) bucketCpuMs  .merge(bucketIdx, cpu,     Double::sum);
				if (wait    > 0d) bucketWaitMs .merge(bucketIdx, wait,    Double::sum);
				if (ex      > 0L) bucketExecs  .merge(bucketIdx, ex,      Long::sum);
				if (l       > 0L) bucketLio    .merge(bucketIdx, l,       Long::sum);
				if (p       > 0L) bucketPio    .merge(bucketIdx, p,       Long::sum);
				if (wr      > 0L) bucketWrites .merge(bucketIdx, wr,      Long::sum);
				if (sort    > 0d) bucketSort   .merge(bucketIdx, sort,    Double::sum);
				if (compCnt > 0L) bucketCompCnt.merge(bucketIdx, compCnt, Long::sum);
				if (compMs  > 0d) bucketCompMs .merge(bucketIdx, compMs,  Double::sum);
			}
		}

		void addExtraSum(String k, double val)
		{
			if (val != 0d && !Double.isNaN(val))
			{
				extraSums.merge(k, val, Double::sum);
				if (lastBucketIdx >= 0)
					extraBuckets.computeIfAbsent(k, x -> new HashMap<>()).merge(lastBucketIdx, val, Double::sum);
			}
		}

		void setExtraStrIfEmpty(String k, String val)
		{
			if (StringUtil.hasValue(val) && !extraStrings.containsKey(k))
				extraStrings.put(k, val);
		}
	}

	/** Aggregate bucket for overall timeline chart. */
	private static class TimelineBucket
	{
		long    bucketStartMs;
		double  cpuMs;
		double  waitMs;
		double  elapsedMs;
		long    lio;
		long    pio;
		long    execs;
		boolean rollover;
		boolean unrecorded;
	}

	/** Resolution of daily PCS H2 connections plus coverage metadata. */
	public static class DayResolution
	{
		public final List<DayConnection> dayConns      = new ArrayList<>();
		public final List<String>        requestedDays = new ArrayList<>();
		public final List<String>        missingDays   = new ArrayList<>();
		public final List<String>        availableDays = new ArrayList<>();
	}

	// =========================================================================
	// HTTP Entry Point
	// =========================================================================

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		ObjectMapper om  = Helper.createObjectMapper();
		PrintWriter  out = resp.getWriter();

		TopSqlRequest params;
		try
		{
			params = parseRequest(req);
		}
		catch (IllegalArgumentException ex)
		{
			resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
			om.writeValue(out, errMap("bad-param", ex.getMessage()));
			out.flush();
			return;
		}

		if (!PersistentCounterHandler.hasInstance())
		{
			resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
			om.writeValue(out, errMap("no-pcs", "PersistentCounterHandler is not running on this collector."));
			out.flush();
			return;
		}

		PersistWriterJdbc writer = PersistentCounterHandler.getInstance().getPersistWriterJdbc();
		if (writer == null)
		{
			resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
			om.writeValue(out, errMap("no-writer", "PersistWriterJdbc is not available on this collector."));
			out.flush();
			return;
		}

		if (params.allAvailable)
			applyAllAvailableBounds(params, writer);

		DayResolution dayRes = resolveDayResolution(params.startTs, params.endTs, writer);
		if (dayRes.dayConns.isEmpty() && !writer.isH2DateRolling())
		{
			resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
			om.writeValue(out, errMap("no-connection", "No PCS recording database connection is available on this collector."));
			out.flush();
			return;
		}

		String appName = Helper.getParameter(req, "appName", "");
		if (StringUtil.isNullOrBlank(appName))
			appName = detectAppName(dayRes.dayConns);

		try
		{
			Map<String, Object> payload;
			if ("detail".equalsIgnoreCase(params.action))
				payload = executeStatementDetail(dayRes.dayConns, appName, params);
			else
				payload = executeTopSql(dayRes, appName, params);

			om.writeValue(out, payload);
			out.flush();
		}
		catch (Exception ex)
		{
			_logger.warn("TopSqlServlet: error executing action='" + params.action + "': " + ex.getMessage(), ex);
			resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
			om.writeValue(out, errMap("query-error", ex.getMessage()));
			out.flush();
		}
	}

	// =========================================================================
	// Request & Time Window Parsing
	// =========================================================================

	public static TopSqlRequest parseRequest(HttpServletRequest req)
	{
		TopSqlRequest r = new TopSqlRequest();
		r.action        = Helper.getParameter(req, "action",        "topSql").trim();
		r.rankBy        = Helper.getParameter(req, "rankBy",        "share").trim().toLowerCase(Locale.ROOT);
		r.aggMode       = Helper.getParameter(req, "aggMode",       "total").trim().toLowerCase(Locale.ROOT);
		r.dbname        = Helper.getParameter(req, "dbname",        "").trim();
		r.source        = Helper.getParameter(req, "source",        "auto").trim().toLowerCase(Locale.ROOT);
		r.search        = Helper.getParameter(req, "search",        "").trim();
		r.newRowsMode   = Helper.getParameter(req, "newRowsMode",   "auto").trim().toLowerCase(Locale.ROOT);
		r.statementId   = Helper.getParameter(req, "statementId",   "").trim();
		r.planHandle    = Helper.getParameter(req, "planHandle",    "").trim();
		r.objectName    = Helper.getParameter(req, "objectName",    "").trim();
		r.sqlTextHint   = Helper.getParameter(req, "sqlText",       "").trim();
		r.includeActive = !"false".equalsIgnoreCase(Helper.getParameter(req, "includeActive", "true").trim());

		if ("ALL".equalsIgnoreCase(r.dbname))
			r.dbname = "";

		if (!ALL_ANGLES.contains(r.rankBy))
			r.rankBy = "share";

		if (!"total".equals(r.aggMode) && !"avg".equals(r.aggMode) && !"share".equals(r.aggMode))
			r.aggMode = "total";

		String topNStr     = Helper.getParameter(req, "topN",     String.valueOf(DEFAULT_TOP_N));
		String minExecsStr = Helper.getParameter(req, "minExecs", "0");
		try { r.topN     = Math.max(1, Math.min(MAX_TOP_N, Integer.parseInt(topNStr.trim()))); } catch (NumberFormatException ignored) {}
		try { r.minExecs = Math.max(0L, Long.parseLong(minExecsStr.trim()));                   } catch (NumberFormatException ignored) {}

		long nowMs = System.currentTimeMillis();
		String endParam   = Helper.getParameter(req, "endTime",   "").trim();
		String startParam = Helper.getParameter(req, "startTime", "").trim();
		String daysParam  = Helper.getParameter(req, "days",      Helper.getParameter(req, "lastDays",  "")).trim();
		String hoursParam = Helper.getParameter(req, "hours",     Helper.getParameter(req, "lastHours", "")).trim();

		r.endTs = (endParam.isEmpty() || "now".equalsIgnoreCase(endParam))
				? new Timestamp(nowMs)
				: parseTimestampExpr(endParam, nowMs);

		if ("all".equalsIgnoreCase(daysParam) || "all".equalsIgnoreCase(hoursParam) || "all".equalsIgnoreCase(startParam))
		{
			r.allAvailable = true;
			r.startTs      = new Timestamp(r.endTs.getTime() - 4L * 3600_000L);
		}
		else if (!startParam.isEmpty())
		{
			r.startTs = parseTimestampExpr(startParam, r.endTs.getTime());
		}
		else if (!daysParam.isEmpty())
		{
			double daysVal;
			try { daysVal = Double.parseDouble(daysParam); }
			catch (NumberFormatException ex) { throw new IllegalArgumentException("Invalid days parameter: " + daysParam); }
			if (daysVal <= 0 || daysVal > 90)
				throw new IllegalArgumentException("Parameter 'days' must be between 0.01 and 90.");
			r.startTs = new Timestamp(r.endTs.getTime() - Math.round(daysVal * 86400_000.0));
		}
		else
		{
			double hrs = 4.0;
			if (!hoursParam.isEmpty())
			{
				try { hrs = Double.parseDouble(hoursParam); }
				catch (NumberFormatException ex) { throw new IllegalArgumentException("Invalid hours parameter: " + hoursParam); }
			}
			if (hrs <= 0 || hrs > 24 * 90)
				throw new IllegalArgumentException("Parameter 'hours' must be between 0.05 and 2160.");
			r.startTs = new Timestamp(r.endTs.getTime() - Math.round(hrs * 3600_000.0));
		}

		if (r.startTs.after(r.endTs))
		{
			Timestamp tmp = r.startTs;
			r.startTs = r.endTs;
			r.endTs   = tmp;
		}
		return r;
	}

	public static Timestamp parseTimestampExpr(String expr, long anchorMs)
	{
		String s = expr.trim().replace('+', ' ');
		if ("now".equalsIgnoreCase(s))
			return new Timestamp(anchorMs);

		// Relative expressions like -4h, -30m, -2d, 4h
		String rel = s.startsWith("-") ? s.substring(1).trim() : s;
		if (s.startsWith("-") && rel.length() >= 2)
		{
			char unit = Character.toLowerCase(rel.charAt(rel.length() - 1));
			String numPart = rel.substring(0, rel.length() - 1).trim();
			try
			{
				double val = Double.parseDouble(numPart);
				long mult = unit == 's' ? 1000L
				          : unit == 'm' ? 60_000L
				          : unit == 'h' ? 3600_000L
				          : unit == 'd' ? 86400_000L : 0L;
				if (mult > 0L)
					return new Timestamp(anchorMs - Math.round(val * mult));
			}
			catch (NumberFormatException ignored) {}
		}

		// Epoch milliseconds
		if (s.matches("\\d{11,15}"))
		{
			try { return new Timestamp(Long.parseLong(s)); }
			catch (NumberFormatException ignored) {}
		}

		String norm = s.replace('T', ' ');
		String[] patterns = {
			"yyyy-MM-dd HH:mm:ss.SSS",
			"yyyy-MM-dd HH:mm:ss",
			"yyyy-MM-dd HH:mm",
			"yyyy-MM-dd"
		};
		for (String p : patterns)
		{
			if (norm.length() == p.length() || (p.endsWith(".SSS") && norm.contains(".")))
			{
				try
				{
					SimpleDateFormat sdf = new SimpleDateFormat(p);
					sdf.setLenient(false);
					return new Timestamp(sdf.parse(norm).getTime());
				}
				catch (ParseException ignored) {}
			}
		}
		throw new IllegalArgumentException("Cannot parse timestamp expression: '" + expr + "'");
	}

	static void applyAllAvailableBounds(TopSqlRequest params, PersistWriterJdbc writer)
	{
		try
		{
			if (!writer.isH2DateRolling())
			{
				DbxConnection liveConn = writer.getStorageConnection();
				if (liveConn != null && hasTable(liveConn, "MonSessionSamples"))
				{
					String sql = liveConn.quotifySqlString("SELECT MIN([SessionSampleTime]), MAX([SessionSampleTime]) FROM [MonSessionSamples]");
					try (PreparedStatement ps = liveConn.prepareStatement(sql);
					     ResultSet rs = ps.executeQuery())
					{
						if (rs.next() && rs.getTimestamp(1) != null)
							params.startTs = rs.getTimestamp(1);
					}
				}
				return;
			}

			List<String> avail = writer.getAvailableRecordingDatabasesDateKeys();
			if (avail == null || avail.isEmpty())
				return;
			List<String> sorted = new ArrayList<>(avail);
			Collections.sort(sorted);
			String oldestKey = sorted.get(0);
			String newestKey = sorted.get(sorted.size() - 1);
			String liveKey   = writer.getCurrentRecordingDatabaseDateKey();

			Timestamp oldestProbe = parseTimestampExpr(oldestKey + " 12:00:00", System.currentTimeMillis());
			DbxConnection oldConn = CmDataServlet.getConnectionForTimestamp(oldestProbe, writer);
			Timestamp resolvedStart = null;
			if (oldConn != null && hasTable(oldConn, "MonSessionSamples"))
			{
				String sql = oldConn.quotifySqlString("SELECT MIN([SessionSampleTime]) FROM [MonSessionSamples]");
				try (PreparedStatement ps = oldConn.prepareStatement(sql);
				     ResultSet rs = ps.executeQuery())
				{
					if (rs.next())
						resolvedStart = rs.getTimestamp(1);
				}
				catch (Exception ignored) {}
			}
			params.startTs = resolvedStart != null
					? resolvedStart
					: parseTimestampExpr(oldestKey + " 00:00:00", System.currentTimeMillis());

			if (newestKey != null && !newestKey.equals(liveKey))
			{
				Timestamp newestProbe = parseTimestampExpr(newestKey + " 12:00:00", System.currentTimeMillis());
				DbxConnection newConn = CmDataServlet.getConnectionForTimestamp(newestProbe, writer);
				Timestamp resolvedEnd = null;
				if (newConn != null && hasTable(newConn, "MonSessionSamples"))
				{
					String sql = newConn.quotifySqlString("SELECT MAX([SessionSampleTime]) FROM [MonSessionSamples]");
					try (PreparedStatement ps = newConn.prepareStatement(sql);
					     ResultSet rs = ps.executeQuery())
					{
						if (rs.next())
							resolvedEnd = rs.getTimestamp(1);
					}
					catch (Exception ignored) {}
				}
				params.endTs = resolvedEnd != null
						? resolvedEnd
						: parseTimestampExpr(newestKey + " 23:59:59", System.currentTimeMillis());
			}
		}
		catch (Exception ex)
		{
			_logger.debug("TopSqlServlet.applyAllAvailableBounds failed: " + ex.getMessage());
		}
	}

	/**
	 * Enumerates each calendar day touched by [startTs, endTs] and resolves its
	 * read-only historical or live PCS connection via CmDataServlet, tracking
	 * missing days and available recording date keys.
	 */
	static List<DayConnection> resolveDayConnections(Timestamp startTs, Timestamp endTs, PersistWriterJdbc writer)
	{
		return resolveDayResolution(startTs, endTs, writer).dayConns;
	}

	static DayResolution resolveDayResolution(Timestamp startTs, Timestamp endTs, PersistWriterJdbc writer)
	{
		DayResolution res = new DayResolution();
		if (!writer.isH2DateRolling())
		{
			DbxConnection liveConn = writer.getStorageConnection();
			if (liveConn != null)
			{
				res.requestedDays.add("live");
				res.dayConns.add(new DayConnection("live", liveConn, true));
			}
			return res;
		}

		try
		{
			List<String> avail = writer.getAvailableRecordingDatabasesDateKeys();
			if (avail != null)
				res.availableDays.addAll(avail);
		}
		catch (Exception ignored) {}

		Set<String> seenKeys = new LinkedHashSet<>();
		String liveKey = writer.getCurrentRecordingDatabaseDateKey();

		Calendar cal = Calendar.getInstance();
		cal.setTimeInMillis(startTs.getTime());
		cal.set(Calendar.HOUR_OF_DAY, 12);
		cal.set(Calendar.MINUTE, 0);
		cal.set(Calendar.SECOND, 0);
		cal.set(Calendar.MILLISECOND, 0);

		Calendar endCal = Calendar.getInstance();
		endCal.setTimeInMillis(endTs.getTime());
		endCal.set(Calendar.HOUR_OF_DAY, 12);
		endCal.set(Calendar.MINUTE, 0);
		endCal.set(Calendar.SECOND, 0);
		endCal.set(Calendar.MILLISECOND, 0);

		while (!cal.after(endCal))
		{
			Timestamp probeTs = new Timestamp(cal.getTimeInMillis());
			String dateKey = writer.formatDateKeyForDbRecording(new Date(probeTs.getTime()));
			if (dateKey != null && seenKeys.add(dateKey))
			{
				res.requestedDays.add(dateKey);
				DbxConnection conn = CmDataServlet.getConnectionForTimestamp(probeTs, writer);
				if (conn != null)
				{
					boolean isLive = dateKey.equals(liveKey);
					res.dayConns.add(new DayConnection(dateKey, conn, isLive));
				}
				else
				{
					res.missingDays.add(dateKey);
				}
			}
			cal.add(Calendar.DAY_OF_MONTH, 1);
		}

		// Ensure the exact endTs key is checked too (e.g. non-midnight custom roll pattern)
		String endKey = writer.formatDateKeyForDbRecording(new Date(endTs.getTime()));
		if (endKey != null && seenKeys.add(endKey))
		{
			res.requestedDays.add(endKey);
			DbxConnection conn = CmDataServlet.getConnectionForTimestamp(endTs, writer);
			if (conn != null)
				res.dayConns.add(new DayConnection(endKey, conn, endKey.equals(liveKey)));
			else
				res.missingDays.add(endKey);
		}

		return res;
	}

	public static String detectAppName(List<DayConnection> dayConns)
	{
		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null) continue;
			if (hasTable(conn, "MonRecordingInfo"))
			{
				String sql = conn.quotifySqlString("SELECT [ProductString] FROM [MonRecordingInfo]");
				try (PreparedStatement ps = conn.prepareStatement(sql);
				     ResultSet rs = ps.executeQuery())
				{
					if (rs.next())
					{
						String prod = rs.getString(1);
						if (StringUtil.hasValue(prod))
							return prod.trim();
					}
				}
				catch (Exception ignored) {}
			}
		}
		String v = Version.getAppName();
		return v != null ? v : "";
	}

	/**
	 * Reads the recorded DBMS version string from CmSummary_abs across the resolved PCS day connections
	 * (newest day first), using the same column priority as MonRecordingInfo / dbxLlmAdvice.js.
	 */
	public static String resolveDbmsVersion(List<DayConnection> dayConns)
	{
		if (dayConns == null)
			return "";
		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "CmSummary_abs"))
				continue;

			Map<String, String> cols = getTableColumnsCi(conn, "CmSummary_abs");
			String verCol = firstPresentCol(cols, "srvversion", "atatversion", "rsversion", "version");
			String tsCol  = firstPresentCol(cols, "sessionsampletime");
			if (verCol == null)
				continue;

			String sql = conn.quotifySqlString(
					"SELECT [" + verCol + "] FROM [CmSummary_abs]"
					+ (tsCol != null ? " ORDER BY [" + tsCol + "] DESC" : "")
					+ " LIMIT 1");
			try (PreparedStatement ps = conn.prepareStatement(sql);
			     ResultSet rs = ps.executeQuery())
			{
				if (rs.next())
				{
					String ver = readClobOrString(rs, 1);
					if (StringUtil.hasValue(ver))
						return ver.trim();
				}
			}
			catch (Exception ignored) {}
		}
		return "";
	}

	// =========================================================================
	// Core Multi-Day Top SQL Execution
	// =========================================================================

	public static Map<String, Object> executeTopSql(List<DayConnection> dayConns, String appName, TopSqlRequest req)
	{
		DayResolution dr = new DayResolution();
		if (dayConns != null)
		{
			dr.dayConns.addAll(dayConns);
			for (DayConnection dc : dayConns)
				dr.requestedDays.add(dc.dateKey);
		}
		return executeTopSql(dr, appName, req);
	}

	public static Map<String, Object> executeTopSql(DayResolution dayRes, String appName, TopSqlRequest req)
	{
		List<DayConnection> dayConns = dayRes.dayConns;
		SimpleDateFormat tsFmt  = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		SimpleDateFormat ymdFmt = new SimpleDateFormat("yyyy-MM-dd");
		SimpleDateFormat hmFmt  = new SimpleDateFormat("HH:mm");
		SimpleDateFormat dhmFmt = new SimpleDateFormat("MM-dd HH:mm");

		long startMs  = req.startTs.getTime();
		long endMs    = Math.max(startMs + 1000L, req.endTs.getTime());
		long spanMs   = endMs - startMs;
		int  bucketSec = chooseBucketSeconds(spanMs);
		long bucketMs  = bucketSec * 1000L;

		long alignedStartMs = (startMs / bucketMs) * bucketMs;
		int  bucketCount    = (int) Math.min(240L, Math.max(1L, ((endMs - alignedStartMs) / bucketMs) + 1L));

		TimelineBucket[] timeline = new TimelineBucket[bucketCount];
		for (int b = 0; b < bucketCount; b++)
		{
			TimelineBucket tb = new TimelineBucket();
			tb.bucketStartMs = alignedStartMs + (b * bucketMs);
			timeline[b] = tb;
		}

		VendorSpec spec = resolveVendorSpec(appName, req.source, dayConns);

		Map<String, StatementAgg> stmtMap       = new LinkedHashMap<>();
		Set<String>               seenDatabases = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		List<Map<String, Object>> resolvedDays  = new ArrayList<>();

		// Probe MonSessionSamples bounds across resolved PCS connections for accurate coverage reporting
		boolean hasMonSamples   = false;
		long    overallRecMinMs = Long.MAX_VALUE;
		long    overallRecMaxMs = Long.MIN_VALUE;
		for (DayConnection dc : dayConns)
		{
			if (dc.conn != null && hasTable(dc.conn, "MonSessionSamples"))
			{
				String msSql = dc.conn.quotifySqlString("SELECT MIN([SessionSampleTime]), MAX([SessionSampleTime]) FROM [MonSessionSamples]");
				try (PreparedStatement ps = dc.conn.prepareStatement(msSql);
				     ResultSet rs = ps.executeQuery())
				{
					if (rs.next())
					{
						Timestamp mn = rs.getTimestamp(1);
						Timestamp mx = rs.getTimestamp(2);
						if (mn != null && mx != null)
						{
							hasMonSamples = true;
							if (mn.getTime() < overallRecMinMs) overallRecMinMs = mn.getTime();
							if (mx.getTime() > overallRecMaxMs) overallRecMaxMs = mx.getTime();
						}
					}
				}
				catch (Exception ignored) {}
			}
		}

		boolean liveDayMissingQueryStore = false;
		int     qsSchemasFound           = 0;

		if ("querystore".equals(spec.selectedSource))
		{
			int[] qsMeta = scanQueryStoreAcrossDays(
					dayConns, req, alignedStartMs, bucketMs, bucketCount,
					timeline, stmtMap, seenDatabases, resolvedDays);
			qsSchemasFound           = qsMeta[0];
			liveDayMissingQueryStore = qsMeta[1] != 0;
		}
		else
		{
			String prevDateKey = null;
			for (DayConnection dc : dayConns)
			{
				Map<String, Object> dayInfo = new LinkedHashMap<>();
				dayInfo.put("dateKey", dc.dateKey);
				dayInfo.put("live",    dc.live);

				boolean tablePresent = spec.tableName != null && hasTable(dc.conn, spec.tableName);
				dayInfo.put("hasTable", tablePresent);

				boolean isNextDay = dc.conn != null && StringUtil.hasValue(dc.dateKey)
						&& prevDateKey != null && !prevDateKey.equals(dc.dateKey);
				boolean markedAtDayBoundary = false;
				if (isNextDay)
				{
					long rollMs = resolveDayStartMs(dc.conn, dc.dateKey);
					if (rollMs > 0L)
					{
						int rIdx = (int) ((rollMs - alignedStartMs) / bucketMs);
						if (rIdx >= 0 && rIdx < bucketCount)
						{
							timeline[rIdx].rollover = true;
							markedAtDayBoundary = true;
						}
					}
				}

				long rowsScanned = 0L;
				if (tablePresent)
				{
					rowsScanned = scanVendorTableForDay(
							dc.conn, spec, req, alignedStartMs, bucketMs, bucketCount,
							timeline, stmtMap, seenDatabases, isNextDay && !markedAtDayBoundary);
				}
				if (dc.conn != null && StringUtil.hasValue(dc.dateKey))
					prevDateKey = dc.dateKey;
				dayInfo.put("rowsScanned", rowsScanned);
				resolvedDays.add(dayInfo);
			}
		}

		// Optionally merge in-flight active statements from [CmActiveStatements_abs]
		int inFlightMerged = 0;
		if ((req.includeActive && !"querystore".equals(spec.selectedSource)) || "active".equals(spec.vendorKey))
		{
			inFlightMerged = mergeActiveStatements(
					dayConns, spec, req, alignedStartMs, bucketMs, bucketCount,
					timeline, stmtMap, seenDatabases);
		}

		// Mark unrecorded timeline buckets & build coverage summary
		Set<String> missingSet = new LinkedHashSet<>(dayRes.missingDays);
		for (int b = 0; b < bucketCount; b++)
		{
			TimelineBucket tb = timeline[b];
			if (dayConns.isEmpty())
			{
				tb.unrecorded = true;
				continue;
			}
			String bDay = ymdFmt.format(new Date(tb.bucketStartMs + bucketMs / 2L));
			if (missingSet.contains(bDay))
			{
				tb.unrecorded = true;
				continue;
			}
			if (hasMonSamples && overallRecMinMs < Long.MAX_VALUE)
			{
				if ((tb.bucketStartMs + bucketMs) < overallRecMinMs || tb.bucketStartMs > (overallRecMaxMs + bucketMs))
					tb.unrecorded = true;
			}
		}

		boolean noRecordingForRange = dayConns.isEmpty();
		boolean coverageComplete    = !noRecordingForRange && dayRes.missingDays.isEmpty();
		String  coverageNote        = "";
		if (noRecordingForRange)
		{
			String availDesc = formatAvailableDaysSummary(dayRes.availableDays);
			coverageNote = "No PCS recording databases exist for the requested period ("
					+ tsFmt.format(req.startTs) + " -> " + tsFmt.format(req.endTs) + "). " + availDesc;
		}
		else if (!dayRes.missingDays.isEmpty())
		{
			coverageNote = "Partial recording coverage: " + dayConns.size() + " of " + dayRes.requestedDays.size()
					+ " requested day(s) have PCS recordings (missing: " + formatDayListCompact(dayRes.missingDays)
					+ "). Showing results from available data.";
		}
		else if (hasMonSamples && overallRecMinMs < Long.MAX_VALUE)
		{
			long gapThreshMs = Math.max(900_000L, spanMs / 10L);
			if (overallRecMinMs > startMs + gapThreshMs || overallRecMaxMs < endMs - gapThreshMs)
			{
				coverageComplete = false;
				coverageNote = "Partial recording coverage: Available PCS samples span "
						+ tsFmt.format(new Date(overallRecMinMs)) + " -> " + tsFmt.format(new Date(overallRecMaxMs))
						+ " (requested " + tsFmt.format(req.startTs) + " -> " + tsFmt.format(req.endTs)
						+ "). Showing available data.";
			}
		}

		// Compute totals across all statements (before search/dbname filtering? After dbname filter so DB-scoped share % is meaningful!)
		List<StatementAgg> candidates = new ArrayList<>();
		for (StatementAgg sa : stmtMap.values())
		{
			if (StringUtil.hasValue(req.dbname) && !req.dbname.equalsIgnoreCase(sa.dbname))
				continue;
			if (req.minExecs > 0 && !sa.inFlight && sa.execs < req.minExecs)
				continue;
			candidates.add(sa);
		}

		computeShares(candidates, spec.supportedAngles);

		// Apply text search filter after computing workload shares (so a filtered query still shows its true server share %)
		if (StringUtil.hasValue(req.search))
		{
			String q = req.search.toLowerCase(Locale.ROOT);
			candidates.removeIf(sa -> !matchesSearch(sa, q));
		}

		// Filter out zero-value rows when ranking by a specific sparse angle (pio, sort, compile, write, wait)
		if (!"share".equals(req.rankBy) && !"elapsed".equals(req.rankBy) && !"execs".equals(req.rankBy))
		{
			// Keep rows that have > 0 on the chosen angle, unless ALL rows are 0
			boolean anyPositive = false;
			for (StatementAgg sa : candidates)
			{
				if (getRankValue(sa, req.rankBy, req.aggMode) > 0d)
				{
					anyPositive = true;
					break;
				}
			}
			if (anyPositive)
				candidates.removeIf(sa -> getRankValue(sa, req.rankBy, req.aggMode) <= 0d);
		}

		candidates.sort((a, b) -> {
			int cmp = Double.compare(getRankValue(b, req.rankBy, req.aggMode), getRankValue(a, req.rankBy, req.aggMode));
			if (cmp != 0) return cmp;
			cmp = Double.compare(b.elapsedMs, a.elapsedMs);
			if (cmp != 0) return cmp;
			return String.valueOf(a.statementId).compareTo(String.valueOf(b.statementId));
		});

		int totalMatched = candidates.size();
		List<StatementAgg> topList = candidates.size() > req.topN
				? candidates.subList(0, req.topN)
				: candidates;

		// Final safety pass on topN rows: resolve any remaining raw MD5/SHA dictionary hashes or missing ASE cache SQL texts
		resolveAnyRemainingSqlHashes(dayConns, topList);

		boolean multiDayLabels = spanMs > 18L * 3600_000L;
		List<Map<String, Object>> timelineOut = new ArrayList<>(bucketCount);
		for (int b = 0; b < bucketCount; b++)
		{
			TimelineBucket tb = timeline[b];
			Map<String, Object> m = new LinkedHashMap<>();
			Date d = new Date(tb.bucketStartMs);
			m.put("ts",        tsFmt.format(d));
			m.put("epochMs",   tb.bucketStartMs);
			m.put("label",     (multiDayLabels ? dhmFmt : hmFmt).format(d));
			m.put("elapsedMs", round1(tb.elapsedMs));
			m.put("cpuMs",     round1(tb.cpuMs));
			m.put("waitMs",    round1(tb.waitMs));
			m.put("lio",       tb.lio);
			m.put("pio",       tb.pio);
			m.put("execs",     tb.execs);
			if (tb.rollover)
				m.put("rollover", true);
			if (tb.unrecorded)
				m.put("unrecorded", true);
			timelineOut.add(m);
		}

		List<Map<String, Object>> statementsOut = new ArrayList<>(topList.size());
		for (StatementAgg sa : topList)
			statementsOut.add(serializeStatement(sa, bucketCount, tsFmt));

		Map<String, Object> resp = new LinkedHashMap<>();
		resp.put("appName",                  appName);
		resp.put("vendor",                   spec.vendorKey);
		resp.put("dbVendor",                 spec.dbVendorName);
		resp.put("dbmsVersion",              resolveDbmsVersion(dayConns));
		resp.put("idLabel",                  spec.idLabel);
		resp.put("sourceTable",              spec.tableName != null ? spec.tableName : "CmActiveStatements_abs");
		resp.put("selectedSource",           spec.selectedSource);
		resp.put("availableSources",         spec.availableSources);
		resp.put("supportedAngles",          spec.supportedAngles);
		resp.put("angleLabels",              spec.angleLabels);
		resp.put("unitNotes",                spec.unitNotes);
		resp.put("startTime",                tsFmt.format(req.startTs));
		resp.put("endTime",                  tsFmt.format(req.endTs));
		resp.put("bucketSec",                bucketSec);
		resp.put("rankBy",                   req.rankBy);
		resp.put("aggMode",                  req.aggMode);
		resp.put("resolvedDays",             resolvedDays);
		resp.put("requestedDays",            dayRes.requestedDays);
		resp.put("missingDays",              dayRes.missingDays);
		resp.put("availableDays",            dayRes.availableDays);
		resp.put("noRecordingForRange",      noRecordingForRange);
		resp.put("coverageComplete",         coverageComplete);
		resp.put("coverageNote",             coverageNote);
		if (req.allAvailable)
			resp.put("allAvailableResolved", true);
		if (hasMonSamples && overallRecMinMs < Long.MAX_VALUE)
		{
			resp.put("coverageStartTime", tsFmt.format(new Date(overallRecMinMs)));
			resp.put("coverageEndTime",   tsFmt.format(new Date(overallRecMaxMs)));
		}
		if ("querystore".equals(spec.selectedSource))
		{
			resp.put("qsSchemasFound",           qsSchemasFound);
			resp.put("liveDayMissingQueryStore", liveDayMissingQueryStore);
		}
		resp.put("databases",                new ArrayList<>(seenDatabases));
		resp.put("inFlightMerged",           inFlightMerged);
		resp.put("totalMatched",             totalMatched);
		resp.put("count",                    statementsOut.size());
		resp.put("timeline",                 timelineOut);
		resp.put("statements",               statementsOut);
		return resp;
	}

	private static String formatDayListCompact(List<String> days)
	{
		if (days == null || days.isEmpty())
			return "";
		List<String> sorted = new ArrayList<>(days);
		Collections.sort(sorted);
		if (sorted.size() <= 4)
			return String.join(", ", sorted);
		return sorted.get(0) + " .. " + sorted.get(sorted.size() - 1) + " (" + sorted.size() + " days)";
	}

	private static String formatAvailableDaysSummary(List<String> avail)
	{
		if (avail == null || avail.isEmpty())
			return "No historical PCS recording files were found on this collector.";
		List<String> sorted = new ArrayList<>(avail);
		Collections.sort(sorted);
		if (sorted.size() == 1)
			return "Available PCS recording on this collector: " + sorted.get(0) + ".";
		return "Available PCS recordings on this collector: " + sorted.get(0) + " to "
				+ sorted.get(sorted.size() - 1) + " (" + sorted.size() + " days).";
	}

	// =========================================================================
	// Vendor Specification & Column Adapters
	// =========================================================================

	private static class VendorSpec
	{
		String              vendorKey;
		String              dbVendorName;
		String              idLabel          = "Statement ID";
		String              tableName;
		String              dccBaseTable;
		String              timeCol          = "SessionSampleTime";
		String              selectedSource   = "default";
		List<Map<String, String>> availableSources = new ArrayList<>();
		List<String>        supportedAngles  = new ArrayList<>(ALL_ANGLES);
		Map<String, String> angleLabels      = new LinkedHashMap<>();
		Map<String, String> unitNotes        = new LinkedHashMap<>();
	}

	private static VendorSpec resolveVendorSpec(String appName, String requestedSource, List<DayConnection> dayConns)
	{
		VendorSpec v = new VendorSpec();
		String app = appName == null ? "" : appName.trim();

		if ("SqlServerTune".equalsIgnoreCase(app))
		{
			v.vendorKey    = "sqlserver";
			v.dbVendorName = DbUtils.DB_PROD_NAME_MSSQL;
			v.idLabel      = "query_hash";
			v.availableSources.add(srcItem("cache",      "Plan Cache (CmExecQueryStats_diff)"));
			v.availableSources.add(srcItem("procs",      "Procedures (CmExecProcedureStats_diff)"));
			v.availableSources.add(srcItem("querystore", "Query Store (qs:<db>)"));
			if ("querystore".equals(requestedSource) || "qs".equals(requestedSource))
			{
				v.selectedSource = "querystore";
				v.tableName      = "qs:*.query_store_runtime_stats";
				v.dccBaseTable   = null;
				v.idLabel        = "query_id";
				v.angleLabels.put("wait",    "Wait Time (QS)");
				v.angleLabels.put("sort",    "Tempdb / Mem (8KB)");
				v.angleLabels.put("compile", "Compiles");
				v.unitNotes.put("lio",   "8 KB pages");
				v.unitNotes.put("pio",   "8 KB pages");
				v.unitNotes.put("write", "8 KB pages");
				v.unitNotes.put("sort",  "8 KB pages");
			}
			else if ("procs".equals(requestedSource))
			{
				v.selectedSource = "procs";
				v.tableName      = "CmExecProcedureStats_diff";
				v.dccBaseTable   = "CmExecProcedureStats";
				v.idLabel        = "object_name";
				v.angleLabels.put("wait", "Est. Wait Time");
				v.angleLabels.put("sort", "Tempdb Spills");
				v.unitNotes.put("lio",  "8 KB pages");
				v.unitNotes.put("pio",  "8 KB pages");
				v.unitNotes.put("sort", "8 KB pages spilled");
			}
			else
			{
				v.selectedSource = "cache";
				v.tableName      = "CmExecQueryStats_diff";
				v.dccBaseTable   = "CmExecQueryStats";
				v.angleLabels.put("wait", "Est. Wait Time");
				v.angleLabels.put("sort", "Tempdb Spills");
				v.unitNotes.put("lio",  "8 KB pages");
				v.unitNotes.put("pio",  "8 KB pages");
				v.unitNotes.put("sort", "8 KB pages spilled");
			}
		}
		else if ("PostgresTune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "postgres";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_POSTGRES;
			v.idLabel        = "queryid";
			v.selectedSource = "pgss";
			v.tableName      = "CmPgStatements_diff";
			v.dccBaseTable   = "CmPgStatements";
			v.availableSources.add(srcItem("pgss", "pg_stat_statements (CmPgStatements_diff)"));
			v.angleLabels.put("wait",    "Block I/O Wait");
			v.angleLabels.put("sort",    "Temp Blocks R/W");
			v.angleLabels.put("compile", "Plans / Plan Time");
			v.unitNotes.put("lio",  "8 KB shared blocks hit");
			v.unitNotes.put("pio",  "8 KB shared blocks read");
			v.unitNotes.put("sort", "8 KB temp blocks");
		}
		else if ("AseTune".equalsIgnoreCase(app))
		{
			v.vendorKey    = "ase";
			v.dbVendorName = DbUtils.DB_PROD_NAME_SYBASE_ASE;
			v.availableSources.add(srcItem("sqlcap", "SQL Capture (MonSqlCapStatements)"));
			v.availableSources.add(srcItem("cache",  "Statement Cache (CmStmntCacheDetails_diff)"));

			boolean hasSqlCap = anyDayHasRows(dayConns, "MonSqlCapStatements");
			boolean useCap = "sqlcap".equals(requestedSource) || (!"cache".equals(requestedSource) && hasSqlCap);
			if (useCap)
			{
				v.selectedSource = "sqlcap";
				v.tableName      = "MonSqlCapStatements";
				v.dccBaseTable   = "MonSqlCapStatements";
				v.timeCol        = "StartTime";
				v.idLabel        = "NormJavaSqlHashCode";
			}
			else
			{
				v.selectedSource = "cache";
				v.tableName      = "CmStmntCacheDetails_diff";
				v.dccBaseTable   = "CmStmntCacheDetails";
				v.idLabel        = "Hashkey";
			}
			v.angleLabels.put("sort", "Sorts / Worktables");
		}
		else if ("OracleTune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "oracle";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_ORACLE;
			v.idLabel        = "SQL_ID";
			v.selectedSource = "sqlstats";
			v.tableName      = "CmSqlStats_diff";
			v.dccBaseTable   = "CmSqlStats";
			v.availableSources.add(srcItem("sqlstats", "V$SQLSTATS (CmSqlStats_diff)"));
			v.angleLabels.put("lio",     "Buffer Gets");
			v.angleLabels.put("pio",     "Disk Reads");
			v.angleLabels.put("compile", "Parse Calls");
		}
		else if ("MySqlTune".equalsIgnoreCase(app) || "MariaDbTune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "mysql";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_MYSQL;
			v.idLabel        = "Digest";
			v.selectedSource = "digest";
			v.tableName      = "CmStatements_diff";
			v.dccBaseTable   = "CmStatements";
			v.availableSources.add(srcItem("digest", "Statement Digests (CmStatements_diff)"));
			v.supportedAngles = Arrays.asList("share", "elapsed", "cpu", "wait", "lio", "write", "sort", "execs");
			v.angleLabels.put("wait",  "Lock Wait");
			v.angleLabels.put("lio",   "Rows Examined");
			v.angleLabels.put("write", "Rows Affected");
			v.angleLabels.put("sort",  "Sort Rows / Tmp Disk");
		}
		else if ("Db2Tune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "db2";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_DB2_LUW;
			v.idLabel        = "EXECUTABLE_ID";
			v.selectedSource = "pkgcache";
			v.tableName      = "CmStatements_diff";
			v.dccBaseTable   = "CmStatements";
			v.availableSources.add(srcItem("pkgcache", "Package Cache (CmStatements_diff)"));
			v.angleLabels.put("sort", "Sorts / Overflows");
		}
		else if ("HanaTune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "hana";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_HANA;
			v.idLabel        = "STATEMENT_HASH";
			v.selectedSource = "plancache";
			v.tableName      = "CmPlanCacheDetails_diff";
			v.dccBaseTable   = "CmPlanCacheDetails";
			v.availableSources.add(srcItem("plancache", "SQL Plan Cache (CmPlanCacheDetails_diff)"));
			v.supportedAngles = Arrays.asList("share", "elapsed", "cpu", "wait", "sort", "compile", "execs");
			v.angleLabels.put("wait",    "Lock Wait");
			v.angleLabels.put("sort",    "Plan Memory KB");
			v.angleLabels.put("compile", "Preparations");
		}
		else
		{
			v.vendorKey       = "active";
			v.dbVendorName    = app;
			v.idLabel         = "SQL Hash";
			v.selectedSource  = "active";
			v.tableName       = null;
			v.supportedAngles = Arrays.asList("share", "elapsed", "cpu", "wait", "lio", "pio", "execs");
			v.availableSources.add(srcItem("active", "Sampled Active Statements (CmActiveStatements)"));
		}

		return v;
	}

	private static Map<String, String> srcItem(String id, String label)
	{
		Map<String, String> m = new LinkedHashMap<>();
		m.put("id",    id);
		m.put("label", label);
		return m;
	}

	private static boolean anyDayHasRows(List<DayConnection> dayConns, String tableName)
	{
		for (DayConnection dc : dayConns)
		{
			if (dc.conn == null || !hasTable(dc.conn, tableName))
				continue;
			String sql = dc.conn.quotifySqlString("SELECT 1 FROM [" + tableName + "] LIMIT 1");
			try (PreparedStatement ps = dc.conn.prepareStatement(sql);
			     ResultSet rs = ps.executeQuery())
			{
				if (rs.next())
					return true;
			}
			catch (Exception ignored) {}
		}
		return false;
	}

	// =========================================================================
	// SQL Server Query Store Scanner ([qs:<dbname>].*)
	// =========================================================================

	private static String qsTab(String qsSchema, String table)
	{
		String safeSch = qsSchema.replace("[", "").replace("]", "").replace(";", "");
		String safeTab = table.replace("[", "").replace("]", "");
		return "[" + safeSch + "].[" + safeTab + "]";
	}

	private static List<String> listQueryStoreSchemas(DbxConnection conn)
	{
		List<String> out = new ArrayList<>();
		if (conn == null)
			return out;
		try
		{
			Set<String> schemas = DbUtils.getSchemaNames(conn);
			for (String s : schemas)
			{
				if (s == null || !s.toLowerCase(Locale.ROOT).startsWith("qs:"))
					continue;
				String db = s.substring(3);
				String dbLow = db.toLowerCase(Locale.ROOT);
				if ("model".equals(dbLow) || "cloudsqladmin".equals(dbLow) || dbLow.startsWith("rdsadmin"))
					continue;
				out.add(s);
			}
			Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
		}
		catch (Exception ignored) {}
		return out;
	}

	private static Map<String, String> getSchemaTableColumnsCi(DbxConnection conn, String qsSchema, String tableName)
	{
		Map<String, String> map = new LinkedHashMap<>();
		String sql = conn.quotifySqlString("SELECT * FROM " + qsTab(qsSchema, tableName) + " WHERE 1 = 2");
		try (PreparedStatement ps = conn.prepareStatement(sql);
		     ResultSet rs = ps.executeQuery())
		{
			ResultSetMetaData md = rs.getMetaData();
			for (int i = 1; i <= md.getColumnCount(); i++)
			{
				String c = md.getColumnLabel(i);
				if (c != null)
					map.put(c.toLowerCase(Locale.ROOT), c);
			}
		}
		catch (Exception ignored) {}
		return map;
	}

	/**
	 * Scans SQL Server Query Store schemas ([qs:<db>]) across resolved daily PCS connections.
	 * Iterates newest connection first when aggregating intervals so that if daysToCopy > 1
	 * caused overlapping intervals across two daily PCS files, the newest flushed snapshot wins
	 * without double-counting.
	 *
	 * @return int[] { totalQsSchemasFound, liveDayMissingQueryStore (1 or 0) }
	 */
	private static int[] scanQueryStoreAcrossDays(
			List<DayConnection> dayConns,
			TopSqlRequest req,
			long alignedStartMs,
			long bucketMs,
			int bucketCount,
			TimelineBucket[] timeline,
			Map<String, StatementAgg> stmtMap,
			Set<String> seenDatabases,
			List<Map<String, Object>> resolvedDays)
	{
		int     nDays          = dayConns.size();
		long[]  rowsPerDay     = new long[nDays];
		int[]   schemasPerDay  = new int[nDays];
		boolean liveMissingQs  = false;
		int     totalQsSchemas = 0;

		List<List<String>> daySchemas = new ArrayList<>(nDays);
		for (int i = 0; i < nDays; i++)
		{
			DayConnection dc = dayConns.get(i);
			List<String> schs = listQueryStoreSchemas(dc.conn);
			daySchemas.add(schs);
			schemasPerDay[i] = schs.size();
			totalQsSchemas  += schs.size();
			if (dc.live && schs.isEmpty())
				liveMissingQs = true;
			for (String s : schs)
				seenDatabases.add(s.substring(3));
		}

		Set<String> seenPlanIntervals = new HashSet<>();
		Set<String> seenQueryCompiles = new HashSet<>();
		long reqStartMs = req.startTs.getTime();
		long reqEndMs   = req.endTs.getTime();

		// Scan newest day first for interval deduplication
		for (int dIdx = nDays - 1; dIdx >= 0; dIdx--)
		{
			DayConnection dc   = dayConns.get(dIdx);
			List<String>  schs = daySchemas.get(dIdx);
			if (dc.conn == null || schs.isEmpty())
				continue;

			long dayRows = 0L;
			for (String qsSchema : schs)
			{
				String dbName = qsSchema.substring(3);
				if (StringUtil.hasValue(req.dbname) && !req.dbname.equalsIgnoreCase(dbName))
					continue;

				dayRows += scanSingleQueryStoreSchema(
						dc.conn, qsSchema, dbName, req,
						reqStartMs, reqEndMs, alignedStartMs, bucketMs, bucketCount,
						timeline, stmtMap, seenDatabases, seenPlanIntervals, seenQueryCompiles);
			}
			rowsPerDay[dIdx] = dayRows;
		}

		// Mark PCS day rollovers in chronological order across all resolved PCS day boundaries
		String prevDateKey = null;
		for (int i = 0; i < nDays; i++)
		{
			DayConnection dc = dayConns.get(i);
			Map<String, Object> dayInfo = new LinkedHashMap<>();
			dayInfo.put("dateKey",     dc.dateKey);
			dayInfo.put("live",        dc.live);
			dayInfo.put("hasTable",    schemasPerDay[i] > 0);
			dayInfo.put("qsDatabases", schemasPerDay[i]);
			dayInfo.put("rowsScanned", rowsPerDay[i]);
			resolvedDays.add(dayInfo);

			if (dc.conn != null && StringUtil.hasValue(dc.dateKey))
			{
				if (prevDateKey != null && !prevDateKey.equals(dc.dateKey))
				{
					long rollMs = resolveDayStartMs(dc.conn, dc.dateKey);
					if (rollMs > 0L)
					{
						int rIdx = (int) ((rollMs - alignedStartMs) / bucketMs);
						if (rIdx >= 0 && rIdx < bucketCount)
							timeline[rIdx].rollover = true;
					}
				}
				prevDateKey = dc.dateKey;
			}
		}

		return new int[] { totalQsSchemas, liveMissingQs ? 1 : 0 };
	}

	private static long resolveDayStartMs(DbxConnection conn, String dateKey)
	{
		if (conn != null && hasTable(conn, "MonSessionSamples"))
		{
			String sql = conn.quotifySqlString("SELECT MIN([SessionSampleTime]) FROM [MonSessionSamples]");
			try (PreparedStatement ps = conn.prepareStatement(sql);
			     ResultSet rs = ps.executeQuery())
			{
				if (rs.next())
				{
					Timestamp ts = rs.getTimestamp(1);
					if (ts != null)
						return ts.getTime();
				}
			}
			catch (Exception ignored) {}
		}
		if (StringUtil.hasValue(dateKey))
		{
			String norm = dateKey.trim();
			for (String pat : new String[] { "yyyy-MM-dd", "yyyyMMdd", "yyyy-MM-dd_HH", "yyyyMMdd_HH" })
			{
				if (norm.length() == pat.length())
				{
					try
					{
						SimpleDateFormat sdf = new SimpleDateFormat(pat);
						sdf.setLenient(false);
						return sdf.parse(norm).getTime();
					}
					catch (ParseException ignored) {}
				}
			}
		}
		return -1L;
	}

	private static long scanSingleQueryStoreSchema(
			DbxConnection conn,
			String qsSchema,
			String dbName,
			TopSqlRequest req,
			long reqStartMs,
			long reqEndMs,
			long alignedStartMs,
			long bucketMs,
			int bucketCount,
			TimelineBucket[] timeline,
			Map<String, StatementAgg> stmtMap,
			Set<String> seenDatabases,
			Set<String> seenPlanIntervals,
			Set<String> seenQueryCompiles)
	{
		Map<String, String> rsCols = getSchemaTableColumnsCi(conn, qsSchema, "query_store_runtime_stats");
		Map<String, String> iCols  = getSchemaTableColumnsCi(conn, qsSchema, "query_store_runtime_stats_interval");
		Map<String, String> pCols  = getSchemaTableColumnsCi(conn, qsSchema, "query_store_plan");
		Map<String, String> qCols  = getSchemaTableColumnsCi(conn, qsSchema, "query_store_query");
		Map<String, String> qtCols = getSchemaTableColumnsCi(conn, qsSchema, "query_store_query_text");
		Map<String, String> wCols  = getSchemaTableColumnsCi(conn, qsSchema, "query_store_wait_stats");

		if (rsCols.isEmpty() || iCols.isEmpty() || pCols.isEmpty() || qCols.isEmpty())
			return 0L;

		boolean hasSchemaName   = qCols.containsKey("schema_name");
		boolean hasObjectName   = qCols.containsKey("object_name");
		boolean hasQueryHash    = qCols.containsKey("query_hash");
		boolean hasCountComp    = qCols.containsKey("count_compiles");
		boolean hasAvgCompDur   = qCols.containsKey("avg_compile_duration");
		boolean hasForcedPlan   = pCols.containsKey("is_forced_plan");
		boolean hasExecType     = rsCols.containsKey("execution_type");
		boolean hasTempdbSpace  = rsCols.containsKey("avg_tempdb_space_used");
		boolean hasMaxMem       = rsCols.containsKey("avg_query_max_used_memory");
		boolean hasDop          = rsCols.containsKey("avg_dop");
		boolean hasLogBytes     = rsCols.containsKey("avg_log_bytes_used");
		boolean hasWaitStats    = wCols.containsKey("total_query_wait_time_ms");

		// 1. Load SQL texts for queries active in overlapping intervals
		Map<Long, String> sqlByTextId = new HashMap<>();
		if (!qtCols.isEmpty())
		{
			String qtSql = conn.quotifySqlString(
					"SELECT qt.[query_text_id], qt.[query_sql_text]"
					+ " FROM " + qsTab(qsSchema, "query_store_query_text") + " qt"
					+ " WHERE qt.[query_text_id] IN ("
					+ "   SELECT DISTINCT q.[query_text_id]"
					+ "   FROM " + qsTab(qsSchema, "query_store_query") + " q"
					+ "   INNER JOIN " + qsTab(qsSchema, "query_store_plan") + " p ON q.[query_id] = p.[query_id]"
					+ "   INNER JOIN " + qsTab(qsSchema, "query_store_runtime_stats") + " rs ON p.[plan_id] = rs.[plan_id]"
					+ "   INNER JOIN " + qsTab(qsSchema, "query_store_runtime_stats_interval") + " i ON rs.[runtime_stats_interval_id] = i.[runtime_stats_interval_id]"
					+ "   WHERE i.[end_time] >= ? AND i.[start_time] <= ?"
					+ " )");
			try (PreparedStatement ps = conn.prepareStatement(qtSql))
			{
				ps.setTimestamp(1, req.startTs);
				ps.setTimestamp(2, req.endTs);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						long tid = rs.getLong(1);
						String txt = readClobOrString(rs, 2);
						if (StringUtil.hasValue(txt))
							sqlByTextId.put(tid, txt);
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet: QS query_text preload failed on " + qsSchema + ": " + ex.getMessage());
			}
		}

		// 2. Load wait stats per (plan_id, interval_id) in ms
		Map<String, Double> waitMsByPlanInt = new HashMap<>();
		if (hasWaitStats)
		{
			String wSql = conn.quotifySqlString(
					"SELECT w.[plan_id], w.[runtime_stats_interval_id], COALESCE(SUM(w.[total_query_wait_time_ms]), 0)"
					+ " FROM " + qsTab(qsSchema, "query_store_wait_stats") + " w"
					+ " INNER JOIN " + qsTab(qsSchema, "query_store_runtime_stats_interval") + " i"
					+ "   ON w.[runtime_stats_interval_id] = i.[runtime_stats_interval_id]"
					+ " WHERE i.[end_time] >= ? AND i.[start_time] <= ?"
					+ " GROUP BY w.[plan_id], w.[runtime_stats_interval_id]");
			try (PreparedStatement ps = conn.prepareStatement(wSql))
			{
				ps.setTimestamp(1, req.startTs);
				ps.setTimestamp(2, req.endTs);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						String k = rs.getLong(1) + "|" + rs.getLong(2);
						waitMsByPlanInt.put(k, rs.getDouble(3));
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet: QS wait_stats preload failed on " + qsSchema + ": " + ex.getMessage());
			}
		}

		// 3. Scan aggregated runtime stats per (query_id, plan_id, interval_id)
		StringBuilder sb = new StringBuilder();
		sb.append("SELECT ")
		  .append(" q.[query_id], q.[query_text_id], p.[plan_id], i.[runtime_stats_interval_id], i.[start_time], i.[end_time]")
		  .append(hasSchemaName ? ", q.[schema_name]" : ", NULL AS [schema_name]")
		  .append(hasObjectName ? ", q.[object_name]" : ", NULL AS [object_name]")
		  .append(hasQueryHash  ? ", q.[query_hash]"  : ", NULL AS [query_hash]")
		  .append(hasCountComp  ? ", MAX(q.[count_compiles]) AS [count_compiles]" : ", 0 AS [count_compiles]")
		  .append(hasAvgCompDur ? ", MAX(q.[avg_compile_duration]) AS [avg_compile_us]" : ", 0 AS [avg_compile_us]")
		  .append(hasForcedPlan ? ", MAX(CASE WHEN p.[is_forced_plan] = TRUE THEN 1 ELSE 0 END) AS [is_forced]" : ", 0 AS [is_forced]")
		  .append(", SUM(rs.[count_executions]) AS [execs]")
		  .append(", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_duration]) / 1000.0 AS [elap_ms]")
		  .append(", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_cpu_time]) / 1000.0 AS [cpu_ms]")
		  .append(", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_logical_io_reads]) AS [lio]")
		  .append(", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_physical_io_reads]) AS [pio]")
		  .append(", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_logical_io_writes]) AS [writes]")
		  .append(", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_rowcount]) AS [rows]")
		  .append(hasTempdbSpace ? ", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_tempdb_space_used]) AS [tempdb_pages]" : ", 0 AS [tempdb_pages]")
		  .append(hasMaxMem      ? ", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_query_max_used_memory]) AS [mem_pages]" : ", 0 AS [mem_pages]")
		  .append(hasDop         ? ", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_dop]) AS [sum_dop]" : ", 0 AS [sum_dop]")
		  .append(hasLogBytes    ? ", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_log_bytes_used]) AS [log_bytes]" : ", 0 AS [log_bytes]")
		  .append(hasExecType    ? ", SUM(CASE WHEN rs.[execution_type] <> 0 THEN rs.[count_executions] ELSE 0 END) AS [aborted_execs]" : ", 0 AS [aborted_execs]")
		  .append(" FROM ").append(qsTab(qsSchema, "query_store_query")).append(" q")
		  .append(" INNER JOIN ").append(qsTab(qsSchema, "query_store_plan")).append(" p ON q.[query_id] = p.[query_id]")
		  .append(" INNER JOIN ").append(qsTab(qsSchema, "query_store_runtime_stats")).append(" rs ON p.[plan_id] = rs.[plan_id]")
		  .append(" INNER JOIN ").append(qsTab(qsSchema, "query_store_runtime_stats_interval")).append(" i ON rs.[runtime_stats_interval_id] = i.[runtime_stats_interval_id]")
		  .append(" WHERE i.[end_time] >= ? AND i.[start_time] <= ?")
		  .append(" GROUP BY q.[query_id], q.[query_text_id], p.[plan_id], i.[runtime_stats_interval_id], i.[start_time], i.[end_time]")
		  .append(hasSchemaName ? ", q.[schema_name]" : "")
		  .append(hasObjectName ? ", q.[object_name]" : "")
		  .append(hasQueryHash  ? ", q.[query_hash]"  : "");

		String sql = conn.quotifySqlString(sb.toString());
		long scanned = 0L;
		String dbLow = dbName.toLowerCase(Locale.ROOT);

		try (PreparedStatement ps = conn.prepareStatement(sql))
		{
			ps.setFetchSize(1000);
			ps.setTimestamp(1, req.startTs);
			ps.setTimestamp(2, req.endTs);

			try (ResultSet rs = ps.executeQuery())
			{
				ColIndex idx = new ColIndex(rs.getMetaData());
				while (rs.next())
				{
					long qid        = rs.getLong(1);
					long qTextId    = rs.getLong(2);
					long planIdNum  = rs.getLong(3);
					long intervalId = rs.getLong(4);
					Timestamp iStart = rs.getTimestamp(5);
					Timestamp iEnd   = rs.getTimestamp(6);
					if (iStart == null)
						continue;

					long iStartMs = iStart.getTime();
					long iEndMs   = iEnd != null ? iEnd.getTime() : iStartMs;

					// Deduplicate across daily PCS files when daysToCopy > 1
					String dedupKey = dbLow + "|" + planIdNum + "|" + iStartMs;
					if (!seenPlanIntervals.add(dedupKey))
						continue;

					scanned++;

					long anchorMs = Math.max(reqStartMs, Math.min(reqEndMs, (iStartMs + iEndMs) / 2L));
					int bIdx = (int) ((anchorMs - alignedStartMs) / bucketMs);
					if (bIdx < 0)            bIdx = 0;
					if (bIdx >= bucketCount) bIdx = bucketCount - 1;

					String schemaName = nullToEmpty(rs.getString(7));
					String objName    = nullToEmpty(rs.getString(8));
					String qHashHex   = idx.getHexOrString(rs, "query_hash");
					long   compCntVal = rs.getLong(10);
					double avgCompUs  = rs.getDouble(11);
					boolean isForced  = rs.getInt(12) != 0;

					long   execs      = Math.max(0L, Math.round(rs.getDouble(13)));
					double elapsedMs  = Math.max(0d, rs.getDouble(14));
					double cpuMs      = Math.max(0d, rs.getDouble(15));
					long   lio        = Math.max(0L, Math.round(rs.getDouble(16)));
					long   pio        = Math.max(0L, Math.round(rs.getDouble(17)));
					long   writes     = Math.max(0L, Math.round(rs.getDouble(18)));
					long   rows       = Math.max(0L, Math.round(rs.getDouble(19)));
					double tempdbPgs  = Math.max(0d, rs.getDouble(20));
					double memPgs     = Math.max(0d, rs.getDouble(21));
					double sumDop     = Math.max(0d, rs.getDouble(22));
					double logBytes   = Math.max(0d, rs.getDouble(23));
					double abortExecs = Math.max(0d, rs.getDouble(24));

					Double qsWait = waitMsByPlanInt.get(planIdNum + "|" + intervalId);
					double waitMs = qsWait != null ? Math.max(0d, qsWait.doubleValue())
							: Math.max(0d, elapsedMs - cpuMs);

					double sortSpill = hasTempdbSpace ? tempdbPgs : memPgs;

					// Compile counters on query_store_query are query-level totals, so count once per (db, qid)
					long   addCompCnt = 0L;
					double addCompMs  = 0d;
					if (seenQueryCompiles.add(dbLow + "|" + qid))
					{
						addCompCnt = Math.max(0L, compCntVal);
						addCompMs  = (addCompCnt > 0 ? addCompCnt : 1L) * Math.max(0d, avgCompUs) / 1000.0;
					}

					String stmtId     = String.valueOf(qid);
					String planIdStr  = String.valueOf(planIdNum);
					String planHandle = "qsplan:" + planIdNum;
					String sqlText    = sqlByTextId.getOrDefault(qTextId, "");

					StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbName, stmtId, schemaName, objName, sqlText, "");
					sa.recordSample(anchorMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill,
							addCompCnt, addCompMs, rows, planIdStr, planHandle, false);

					if (StringUtil.hasValue(qHashHex))
						sa.setExtraStrIfEmpty("queryHash", qHashHex);
					if (isForced)
						sa.setExtraStrIfEmpty("forcedPlan", "YES");
					if (tempdbPgs > 0d)
						sa.addExtraSum("tempdbMb", tempdbPgs / 128.0);
					if (memPgs > 0d)
						sa.addExtraSum("grantMb", memPgs / 128.0);
					if (logBytes > 0d)
						sa.addExtraSum("logMb", logBytes / 1048576.0);
					if (abortExecs > 0d)
						sa.addExtraSum("abortedExecs", abortExecs);
					if (sumDop > 0d && execs > 0L)
						sa.addExtraSum("dopWeighted", sumDop);

					TimelineBucket tb = timeline[bIdx];
					tb.elapsedMs += elapsedMs;
					tb.cpuMs     += cpuMs;
					tb.waitMs    += waitMs;
					tb.lio       += lio;
					tb.pio       += pio;
					tb.execs     += execs;
				}
			}
		}
		catch (Exception ex)
		{
			_logger.warn("TopSqlServlet: Query Store scan failed on schema [" + qsSchema + "]: " + ex.getMessage());
		}

		return scanned;
	}

	// =========================================================================
	// Per-Day Vendor Table Scanner
	// =========================================================================

	private static long scanVendorTableForDay(
			DbxConnection conn,
			VendorSpec spec,
			TopSqlRequest req,
			long alignedStartMs,
			long bucketMs,
			int bucketCount,
			TimelineBucket[] timeline,
			Map<String, StatementAgg> stmtMap,
			Set<String> seenDatabases,
			boolean markFirstBucketRollover)
	{
		Map<String, String> cols = getTableColumnsCi(conn, spec.tableName);
		if (cols.isEmpty())
			return 0L;

		String timeCol = cols.get(spec.timeCol.toLowerCase(Locale.ROOT));
		if (timeCol == null)
			return 0L;

		// Load DCC lookup maps dynamically using exact column case from metadata (e.g. 'sqltext$dcc$' vs 'SQLText$dcc$')
		Map<String, String> sqlDccMap    = Collections.emptyMap();
		Map<String, String> sampleDccMap = Collections.emptyMap();

		if ("sqlserver".equals(spec.vendorKey))
		{
			sqlDccMap = loadDccMapForCol(conn, spec.dccBaseTable, cols, "sqltext$dcc$");
		}
		else if ("postgres".equals(spec.vendorKey))
		{
			sqlDccMap = loadDccMapForCol(conn, spec.dccBaseTable, cols, "query$dcc$");
		}
		else if ("ase".equals(spec.vendorKey))
		{
			sqlDccMap    = loadDccMapForCol(conn, spec.dccBaseTable, cols, "sqltext$dcc$");
			sampleDccMap = loadDccMapForCol(conn, spec.dccBaseTable, cols, "normsqltext$dcc$");
		}
		else if ("oracle".equals(spec.vendorKey))
		{
			sqlDccMap = loadDccMapForCol(conn, spec.dccBaseTable, cols, "sql_fulltext$dcc$");
		}
		else if ("mysql".equals(spec.vendorKey))
		{
			sqlDccMap    = loadDccMapForCol(conn, spec.dccBaseTable, cols, "digesttext$dcc$");
			sampleDccMap = loadDccMapForCol(conn, spec.dccBaseTable, cols, "querysampletext$dcc$");
		}
		else if ("db2".equals(spec.vendorKey))
		{
			sqlDccMap = loadDccMapForCol(conn, spec.dccBaseTable, cols, "stmt_text$dcc$");
		}
		else if ("hana".equals(spec.vendorKey))
		{
			sqlDccMap = loadDccMapForCol(conn, spec.dccBaseTable, cols, "statement_string$dcc$");
		}

		// Build row-state expression for _diff tables (not applicable to MonSqlCapStatements or Postgres where CM pre-normalizes)
		String rowStateCol   = cols.get("cmrowstate");
		String legacyNewCol  = cols.get("cmnewdiffraterow");
		String whereRowState = "";
		if ("strict".equals(req.newRowsMode) && !"sqlcap".equals(spec.selectedSource) && !"postgres".equals(spec.vendorKey))
		{
			if (rowStateCol != null)
				whereRowState = " AND " + conn.toBitAnd("[" + rowStateCol + "]", CountersModel.ROW_STATE__IS_DIFF_OR_RATE_ROW) + " = 0 ";
			else if (legacyNewCol != null)
				whereRowState = " AND [" + legacyNewCol + "] = 0 ";
		}

		String whereExtra = buildVendorActivityWhere(spec, cols);
		String sql = conn.quotifySqlString(
				"SELECT * FROM [" + spec.tableName + "] "
				+ "WHERE [" + timeCol + "] >= ? AND [" + timeCol + "] <= ? "
				+ whereRowState
				+ whereExtra);

		long scanned = 0L;
		boolean markedRollover = false;

		try (PreparedStatement ps = conn.prepareStatement(sql))
		{
			ps.setFetchSize(2000);
			ps.setTimestamp(1, req.startTs);
			ps.setTimestamp(2, req.endTs);

			try (ResultSet rs = ps.executeQuery())
			{
				ColIndex idx = new ColIndex(rs.getMetaData());
				while (rs.next())
				{
					Timestamp sampleTs = idx.getTimestamp(rs, timeCol);
					if (sampleTs == null)
						continue;
					long tsMs = sampleTs.getTime();

					// Check new-diff-rate-row handling in 'auto' mode
					boolean isNewDiffRow = false;
					if (!"sqlcap".equals(spec.selectedSource) && !"postgres".equals(spec.vendorKey))
					{
						if (rowStateCol != null)
						{
							long st = idx.getLong(rs, rowStateCol);
							isNewDiffRow = (st & CountersModel.ROW_STATE__IS_DIFF_OR_RATE_ROW) != 0L;
						}
						else if (legacyNewCol != null)
						{
							isNewDiffRow = idx.getLong(rs, legacyNewCol) != 0L;
						}
					}

					boolean newlyCompiled = false;
					if (isNewDiffRow)
					{
						if ("strict".equals(req.newRowsMode))
							continue;
						if ("auto".equals(req.newRowsMode))
						{
							Timestamp crTs = extractCreationTimestamp(spec, idx, rs);
							// Include if compiled within 10 minutes before this sample (or inside the window)
							if (crTs != null && crTs.getTime() >= (tsMs - 600_000L) && crTs.getTime() >= req.startTs.getTime() - 60_000L)
								newlyCompiled = true;
							else
								continue;
						}
						else
						{
							newlyCompiled = true;
						}
					}

					int bIdx = (int) ((tsMs - alignedStartMs) / bucketMs);
					if (bIdx < 0)            bIdx = 0;
					if (bIdx >= bucketCount) bIdx = bucketCount - 1;

					if (markFirstBucketRollover && !markedRollover)
					{
						timeline[bIdx].rollover = true;
						markedRollover = true;
					}

					if (ingestVendorRow(spec, idx, rs, tsMs, bIdx, newlyCompiled,
							sqlDccMap, sampleDccMap, timeline[bIdx], stmtMap, seenDatabases))
					{
						scanned++;
					}
				}
			}
		}
		catch (Exception ex)
		{
			_logger.warn("TopSqlServlet: problem scanning [" + spec.tableName + "]: " + ex.getMessage(), ex);
		}
		return scanned;
	}

	private static String buildVendorActivityWhere(VendorSpec spec, Map<String, String> cols)
	{
		switch (spec.vendorKey)
		{
			case "sqlserver":
				if (cols.containsKey("execution_count") && cols.containsKey("total_elapsed_time"))
					return " AND ([" + cols.get("execution_count") + "] > 0 OR [" + cols.get("total_elapsed_time") + "] > 0) ";
				break;
			case "postgres":
				if (cols.containsKey("calls"))
					return " AND [" + cols.get("calls") + "] > 0 ";
				break;
			case "ase":
				if ("sqlcap".equals(spec.selectedSource))
				{
					if (cols.containsKey("errorstatus"))
						return " AND [" + cols.get("errorstatus") + "] = 0 ";
				}
				else if (cols.containsKey("usecountdiff"))
				{
					return " AND [" + cols.get("usecountdiff") + "] > 0 ";
				}
				break;
			case "oracle":
				if (cols.containsKey("executions") && cols.containsKey("elapsed_time"))
					return " AND ([" + cols.get("executions") + "] > 0 OR [" + cols.get("elapsed_time") + "] > 0) ";
				break;
			case "mysql":
				if (cols.containsKey("execcount") && cols.containsKey("totaltimems"))
					return " AND ([" + cols.get("execcount") + "] > 0 OR [" + cols.get("totaltimems") + "] > 0) ";
				break;
			case "db2":
				if (cols.containsKey("num_executions") && cols.containsKey("stmt_exec_time_ms"))
					return " AND ([" + cols.get("num_executions") + "] > 0 OR [" + cols.get("stmt_exec_time_ms") + "] > 0) ";
				break;
			case "hana":
				if (cols.containsKey("execution_count") && cols.containsKey("total_execution_time"))
					return " AND ([" + cols.get("execution_count") + "] > 0 OR [" + cols.get("total_execution_time") + "] > 0) ";
				break;
		}
		return "";
	}

	private static Timestamp extractCreationTimestamp(VendorSpec spec, ColIndex idx, ResultSet rs)
	throws SQLException, IOException
	{
		switch (spec.vendorKey)
		{
			case "sqlserver":
				return idx.getTimestamp(rs, "creation_time");
			case "mysql":
				return idx.getTimestamp(rs, "firstseen");
			case "hana":
				return idx.getTimestamp(rs, "last_preparation_timestamp");
			case "ase":
				return idx.getTimestamp(rs, "cacheddate");
			case "oracle":
			{
				String flt = idx.getString(rs, "first_load_time"); // YYYY-MM-DD/HH24:MI:SS
				if (StringUtil.hasValue(flt) && flt.length() >= 19)
				{
					try
					{
						return new Timestamp(new SimpleDateFormat("yyyy-MM-dd/HH:mm:ss").parse(flt.substring(0, 19)).getTime());
					}
					catch (ParseException ignored) {}
				}
				return null;
			}
			default:
				return null;
		}
	}

	private static boolean ingestVendorRow(
			VendorSpec spec,
			ColIndex idx,
			ResultSet rs,
			long tsMs,
			int bIdx,
			boolean newlyCompiled,
			Map<String, String> sqlDccMap,
			Map<String, String> sampleDccMap,
			TimelineBucket tb,
			Map<String, StatementAgg> stmtMap,
			Set<String> seenDatabases)
	throws SQLException, IOException
	{
		String dbname       = "";
		String schemaOrUser = "";
		String objectName   = "";
		String stmtId       = "";
		String planId       = "";
		String planHandle   = "";
		String sqlText      = "";
		String sampleText   = "";

		long   execs        = 0L;
		double elapsedMs    = 0d;
		double cpuMs        = 0d;
		double waitMs       = 0d;
		long   lio          = 0L;
		long   pio          = 0L;
		long   writes       = 0L;
		double sortSpill    = 0d;
		long   compCnt      = 0L;
		double compMs       = 0d;
		long   rows         = 0L;

		switch (spec.vendorKey)
		{
			case "sqlserver":
			{
				dbname     = nullToEmpty(idx.getString(rs, "dbname"));
				objectName = nullToEmpty(idx.getString(rs, "object_name"));
				stmtId     = "procs".equals(spec.selectedSource)
						? (StringUtil.hasValue(objectName) ? objectName : nullToEmpty(idx.getHexOrString(rs, "sql_handle")))
						: nullToEmpty(idx.getHexOrString(rs, "query_hash"));
				if (stmtId.isEmpty())
					stmtId = nullToEmpty(idx.getHexOrString(rs, "sql_handle"));
				planId     = nullToEmpty(idx.getHexOrString(rs, "query_plan_hash"));
				planHandle = nullToEmpty(idx.getHexOrString(rs, "plan_handle"));
				sqlText    = resolveDccOrPlain(idx, rs, "sqltext$dcc$", "sqltext", sqlDccMap);

				execs      = idx.getLong(rs, "execution_count");
				elapsedMs  = idx.getDouble(rs, "total_elapsed_time") / 1000.0;
				cpuMs      = idx.getDouble(rs, "total_worker_time")  / 1000.0;
				waitMs     = Math.max(0d, elapsedMs - cpuMs);
				lio        = idx.getLong(rs, "total_logical_reads");
				pio        = idx.getLong(rs, "total_physical_reads");
				writes     = idx.getLong(rs, "total_logical_writes");
				sortSpill  = idx.getDouble(rs, "total_spills");
				long pgn   = idx.getLong(rs, "plan_generation_num");
				rows       = idx.getLong(rs, "total_rows");

				StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, schemaOrUser, objectName, sqlText, sampleText);
				String compKey = planHandle + "#" + pgn;
				boolean firstSeenPlanGen = sa.seenCompileKeys.add(compKey);
				compCnt = (newlyCompiled || (firstSeenPlanGen && sa.seenCompileKeys.size() > 1)) ? 1L : 0L;
				sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, planId, planHandle, newlyCompiled);
				sa.addExtraSum("grantKb",     idx.getDouble(rs, "total_grant_kb"));
				sa.addExtraSum("usedGrantKb", idx.getDouble(rs, "total_used_grant_kb"));
				sa.addExtraSum("dopSum",      idx.getDouble(rs, "total_dop"));
				sa.addExtraSum("clrMs",       idx.getDouble(rs, "total_clr_time") / 1000.0);
				break;
			}
			case "postgres":
			{
				dbname       = nullToEmpty(idx.getString(rs, "datname"));
				schemaOrUser = nullToEmpty(idx.getString(rs, "usename"));
				stmtId       = nullToEmpty(idx.getString(rs, "queryid"));
				sqlText      = resolveDccOrPlain(idx, rs, "query$dcc$", "query", sqlDccMap);

				execs        = idx.getLong(rs, "calls");
				compMs       = idx.getDouble(rs, "total_plan_time");
				compCnt      = idx.getLong(rs, "plans");
				if (idx.hasCol("total_time"))
					elapsedMs = idx.getDouble(rs, "total_time");
				else
					elapsedMs = idx.getDouble(rs, "total_exec_time") + compMs;

				waitMs    = idx.getDouble(rs, "blk_read_time") + idx.getDouble(rs, "blk_write_time")
				          + idx.getDouble(rs, "temp_blk_read_time") + idx.getDouble(rs, "temp_blk_write_time");
				cpuMs     = Math.max(0d, elapsedMs - waitMs - compMs);
				lio       = idx.getLong(rs, "shared_blks_hit");
				pio       = idx.getLong(rs, "shared_blks_read");
				writes    = idx.getLong(rs, "shared_blks_dirtied") + idx.getLong(rs, "shared_blks_written");
				sortSpill = idx.getDouble(rs, "temp_blks_written") + idx.getDouble(rs, "temp_blks_read");
				rows      = idx.getLong(rs, "rows");

				StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, schemaOrUser, objectName, sqlText, sampleText);
				sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, stmtId, stmtId, newlyCompiled);
				sa.addExtraSum("walBytes",     idx.getDouble(rs, "wal_bytes"));
				sa.addExtraSum("genericPlans", idx.getDouble(rs, "generic_plan_calls"));
				sa.addExtraSum("customPlans",  idx.getDouble(rs, "custom_plan_calls"));
				break;
			}
			case "ase":
			{
				if ("sqlcap".equals(spec.selectedSource))
				{
					dbname     = nullToEmpty(idx.getString(rs, "dbname"));
					objectName = nullToEmpty(idx.getString(rs, "procname"));
					stmtId     = nullToEmpty(idx.getString(rs, "normjavasqlhashcode"));
					if (stmtId.isEmpty() || "-1".equals(stmtId) || "0".equals(stmtId))
						stmtId = nullToEmpty(idx.getString(rs, "javasqlhashcode"));
					if (stmtId.isEmpty() || "-1".equals(stmtId) || "0".equals(stmtId))
						stmtId = nullToEmpty(idx.getString(rs, "hashkey"));
					if (stmtId.isEmpty() || "-1".equals(stmtId) || "0".equals(stmtId))
						stmtId = objectName;
					planId     = nullToEmpty(idx.getString(rs, "ssqlid"));
					planHandle = StringUtil.hasValue(objectName) && objectName.startsWith("*") ? objectName : planId;
					sqlText    = resolveDccOrPlain(idx, rs, "sqltext$dcc$", "sqltext", sqlDccMap);
					if (StringUtil.isNullOrBlank(sqlText) || isLikelyRawDigestHash(sqlText))
					{
						String normTxt = resolveDccOrPlain(idx, rs, "normsqltext$dcc$", "normsqltext", sampleDccMap);
						if (StringUtil.hasValue(normTxt) && !isLikelyRawDigestHash(normTxt))
							sqlText = normTxt;
					}
					if (StringUtil.isNullOrBlank(sqlText) && StringUtil.hasValue(objectName))
						sqlText = "exec " + objectName;

					execs      = 1L;
					elapsedMs  = idx.getDouble(rs, "elapsed_ms");
					cpuMs      = idx.getDouble(rs, "cputime");
					waitMs     = idx.hasCol("waittime") ? idx.getDouble(rs, "waittime") : Math.max(0d, elapsedMs - cpuMs);
					lio        = idx.getLong(rs, "logicalreads");
					pio        = idx.getLong(rs, "physicalreads");
					writes     = idx.getLong(rs, "pagesmodified");
					sortSpill  = idx.getDouble(rs, "sortcount") + idx.getDouble(rs, "worktables");
					compMs     = idx.getDouble(rs, "queryoptimizationtime");
					compCnt    = compMs > 0d ? 1L : 0L;
					rows       = idx.getLong(rs, "rowsaffected");

					StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, schemaOrUser, objectName, sqlText, sampleText);
					sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, planId, planHandle, newlyCompiled);
					sa.addExtraSum("workTables", idx.getDouble(rs, "worktables"));
				}
				else
				{
					dbname     = nullToEmpty(idx.getString(rs, "dbname"));
					objectName = nullToEmpty(idx.getString(rs, "objectname"));
					stmtId     = nullToEmpty(idx.getString(rs, "hashkey"));
					if (stmtId.isEmpty()) stmtId = objectName;
					planId     = nullToEmpty(idx.getString(rs, "ssqlid"));
					planHandle = objectName;
					sqlText    = resolveDccOrPlain(idx, rs, "sqltext$dcc$", "sqltext", sqlDccMap);

					execs      = idx.getLong(rs, "usecountdiff");
					elapsedMs  = idx.getDouble(rs, "totalelapsedtimediff");
					cpuMs      = idx.getDouble(rs, "totalcputimediff");
					waitMs     = Math.max(0d, elapsedMs - cpuMs);
					lio        = idx.getLong(rs, "totalliodiff");
					pio        = idx.getLong(rs, "totalpiodiff");
					sortSpill  = idx.getDouble(rs, "sortcountdiff") + idx.getDouble(rs, "sortspilledcount");
					compCnt    = idx.getLong(rs, "numrecompilesschemachanges") + idx.getLong(rs, "numrecompilesplanflushes");

					StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, schemaOrUser, objectName, sqlText, sampleText);
					sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, planId, planHandle, newlyCompiled);
					sa.addExtraSum("lockWaitMs", idx.getDouble(rs, "lockwaittimediff"));
					sa.addExtraSum("sortTimeMs", idx.getDouble(rs, "totalsorttimediff"));
					sa.addExtraSum("recompiles", compCnt);
				}
				break;
			}
			case "oracle":
			{
				dbname       = nullToEmpty(idx.getString(rs, "con_name"));
				stmtId       = nullToEmpty(idx.getString(rs, "sql_id"));
				planId       = nullToEmpty(idx.getString(rs, "plan_hash_value"));
				planHandle   = (StringUtil.hasValue(stmtId) && StringUtil.hasValue(planId) && !"0".equals(planId)) ? (stmtId + "_" + planId) : stmtId;
				sqlText      = resolveDccOrPlain(idx, rs, "sql_fulltext$dcc$", "sql_fulltext", sqlDccMap);

				execs        = idx.getLong(rs, "executions");
				elapsedMs    = idx.getDouble(rs, "elapsed_time") / 1000.0;
				cpuMs        = idx.getDouble(rs, "cpu_time")     / 1000.0;
				double uioMs = idx.getDouble(rs, "user_io_wait_time")     / 1000.0;
				double appMs = idx.getDouble(rs, "application_wait_time") / 1000.0;
				double cncMs = idx.getDouble(rs, "concurrency_wait_time") / 1000.0;
				double clsMs = idx.getDouble(rs, "cluster_wait_time")     / 1000.0;
				waitMs       = uioMs + appMs + cncMs + clsMs;
				if (waitMs <= 0d && elapsedMs > cpuMs)
					waitMs = elapsedMs - cpuMs;
				lio          = idx.getLong(rs, "buffer_gets");
				pio          = idx.getLong(rs, "disk_reads");
				writes       = idx.getLong(rs, "direct_writes");
				sortSpill    = idx.getDouble(rs, "sorts");
				compCnt      = idx.getLong(rs, "parse_calls");
				rows         = idx.getLong(rs, "rows_processed");

				StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, schemaOrUser, objectName, sqlText, sampleText);
				sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, planId, planHandle, newlyCompiled);
				sa.addExtraSum("userIoWaitMs",  uioMs);
				sa.addExtraSum("appWaitMs",     appMs);
				sa.addExtraSum("concWaitMs",    cncMs);
				sa.addExtraSum("clusterWaitMs", clsMs);
				sa.addExtraSum("plsqlMs",       idx.getDouble(rs, "plsql_exec_time") / 1000.0);
				sa.addExtraSum("pxServers",     idx.getDouble(rs, "px_servers_executions"));
				sa.addExtraSum("loads",         idx.getDouble(rs, "loads"));
				sa.addExtraSum("invalidations", idx.getDouble(rs, "invalidations"));
				break;
			}
			case "mysql":
			{
				dbname     = nullToEmpty(idx.getString(rs, "schemaname"));
				stmtId     = nullToEmpty(idx.getString(rs, "digest"));
				if (stmtId.isEmpty()) stmtId = "_truncated_digest_";
				planHandle = stmtId;
				sqlText    = resolveDccOrPlain(idx, rs, "digesttext$dcc$",      "digesttext",      sqlDccMap);
				sampleText = resolveDccOrPlain(idx, rs, "querysampletext$dcc$", "querysampletext", sampleDccMap);

				execs      = idx.getLong(rs, "execcount");
				elapsedMs  = idx.getDouble(rs, "totaltimems");
				waitMs     = idx.getDouble(rs, "locktimems");
				cpuMs      = idx.hasCol("cputimems") && idx.getObject(rs, "cputimems") != null
						? idx.getDouble(rs, "cputimems")
						: Math.max(0d, elapsedMs - waitMs);
				lio        = idx.getLong(rs, "rowsexamined");
				writes     = idx.getLong(rs, "rowsaffected");
				sortSpill  = idx.getDouble(rs, "sortrows") + idx.getDouble(rs, "tmpdisktables");
				rows       = idx.getLong(rs, "rowssent");

				StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, dbname, objectName, sqlText, sampleText);
				sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, stmtId, planHandle, newlyCompiled);
				sa.addExtraSum("tmpTables",       idx.getDouble(rs, "tmptables"));
				sa.addExtraSum("tmpDiskTables",   idx.getDouble(rs, "tmpdisktables"));
				sa.addExtraSum("sortMergePasses", idx.getDouble(rs, "sortmergepasses"));
				sa.addExtraSum("sortRows",        idx.getDouble(rs, "sortrows"));
				sa.addExtraSum("noIndexUsed",     idx.getDouble(rs, "noindexused"));
				sa.addExtraSum("fullScans",       idx.getDouble(rs, "fullscans"));
				sa.addExtraSum("fullJoins",       idx.getDouble(rs, "fulljoins"));
				sa.addExtraSum("errors",          idx.getDouble(rs, "errors"));
				sa.addExtraSum("warnings",        idx.getDouble(rs, "warnings"));
				break;
			}
			case "db2":
			{
				schemaOrUser = nullToEmpty(idx.getString(rs, "package_schema"));
				dbname       = schemaOrUser;
				objectName   = nullToEmpty(idx.getString(rs, "package_name"));
				stmtId       = nullToEmpty(idx.getHexOrString(rs, "executable_id"));
				planHandle   = stmtId;
				sqlText      = resolveDccOrPlain(idx, rs, "stmt_text$dcc$", "stmt_text", sqlDccMap);

				execs        = idx.getLong(rs, "num_executions");
				elapsedMs    = idx.hasCol("stmt_exec_time_ms") ? idx.getDouble(rs, "stmt_exec_time_ms") : idx.getDouble(rs, "total_act_time");
				cpuMs        = idx.hasCol("total_cpu_time_ms") ? idx.getDouble(rs, "total_cpu_time_ms") : idx.getDouble(rs, "total_cpu_time") / 1000.0;
				waitMs       = idx.hasCol("total_act_wait_time_ms") ? idx.getDouble(rs, "total_act_wait_time_ms") : Math.max(0d, elapsedMs - cpuMs);
				lio          = idx.hasCol("logical_reads") ? idx.getLong(rs, "logical_reads") : idx.getLong(rs, "rows_read");
				pio          = idx.getLong(rs, "physical_reads");
				writes       = idx.getLong(rs, "rows_modified");
				sortSpill    = idx.getDouble(rs, "total_sorts") + idx.getDouble(rs, "sort_overflows");
				compCnt      = idx.getLong(rs, "num_compilations");
				rows         = idx.getLong(rs, "rows_returned");

				StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, schemaOrUser, objectName, sqlText, sampleText);
				sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, stmtId, planHandle, newlyCompiled);
				sa.addExtraSum("rowsRead",      idx.getDouble(rs, "rows_read"));
				sa.addExtraSum("sortOverflows", idx.getDouble(rs, "sort_overflows"));
				sa.addExtraSum("lockWaitMs",    idx.getDouble(rs, "lock_wait_time_ms"));
				sa.addExtraSum("poolReadMs",    idx.getDouble(rs, "pool_read_time_ms"));
				sa.addExtraSum("deadlocks",     idx.getDouble(rs, "deadlocks"));
				sa.setExtraStrIfEmpty("isolation", idx.getString(rs, "effective_isolation"));
				break;
			}
			case "hana":
			{
				dbname       = nullToEmpty(idx.getString(rs, "schema_name"));
				schemaOrUser = nullToEmpty(idx.getString(rs, "user_name"));
				stmtId       = nullToEmpty(idx.getString(rs, "statement_hash"));
				planId       = nullToEmpty(idx.getString(rs, "plan_id"));
				if (stmtId.isEmpty()) stmtId = planId;
				planHandle   = planId;
				sqlText      = resolveDccOrPlain(idx, rs, "statement_string$dcc$", "statement_string", sqlDccMap);

				execs        = idx.getLong(rs, "execution_count");
				elapsedMs    = idx.getDouble(rs, "total_execution_time") / 1000.0;
				waitMs       = idx.getDouble(rs, "total_lock_wait_duration") / 1000.0;
				cpuMs        = Math.max(0d, elapsedMs - waitMs);
				sortSpill    = idx.getDouble(rs, "plan_memory_size") / 1024.0;
				compCnt      = idx.getLong(rs, "preparation_count");
				compMs       = idx.getDouble(rs, "total_preparation_time") / 1000.0;
				rows         = idx.getLong(rs, "total_result_record_count");

				StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, schemaOrUser, objectName, sqlText, sampleText);
				sa.recordSample(tsMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill, compCnt, compMs, rows, planId, planHandle, newlyCompiled);
				sa.addExtraSum("cursorMs",      idx.getDouble(rs, "total_cursor_duration") / 1000.0);
				sa.addExtraSum("lockWaitCount", idx.getDouble(rs, "total_lock_wait_count"));
				sa.setExtraStrIfEmpty("accessedTables", idx.getString(rs, "accessed_table_names"));
				sa.setExtraStrIfEmpty("tableTypes",     idx.getString(rs, "table_types"));
				break;
			}
			default:
				return false;
		}

		if (stmtId.isEmpty())
			return false;

		tb.elapsedMs += Math.max(0d, elapsedMs);
		tb.cpuMs     += Math.max(0d, cpuMs);
		tb.waitMs    += Math.max(0d, waitMs);
		tb.lio       += Math.max(0L, lio);
		tb.pio       += Math.max(0L, pio);
		tb.execs     += Math.max(0L, execs);
		return true;
	}

	private static StatementAgg getOrCreateStmt(
			Map<String, StatementAgg> stmtMap,
			Set<String> seenDatabases,
			String dbname,
			String stmtId,
			String schemaOrUser,
			String objectName,
			String sqlText,
			String sampleText)
	{
		if (StringUtil.hasValue(dbname))
			seenDatabases.add(dbname);

		// MySQL digests and Oracle SQL_IDs are global across schemas/containers; SQL Server/Postgres scope by dbname
		String compositeKey = (StringUtil.hasValue(dbname) ? dbname + "|" : "") + stmtId;
		StatementAgg sa = stmtMap.computeIfAbsent(compositeKey, k -> {
			StatementAgg x = new StatementAgg();
			x.key         = k;
			x.dbname      = dbname;
			x.statementId = stmtId;
			return x;
		});
		if (sa.schemaOrUser.isEmpty() && StringUtil.hasValue(schemaOrUser))
			sa.schemaOrUser = schemaOrUser;
		if (sa.objectName.isEmpty() && StringUtil.hasValue(objectName))
			sa.objectName = objectName;
		if (StringUtil.hasValue(sqlText) && (sa.sqlText.isEmpty() || (isLikelyRawDigestHash(sa.sqlText) && !isLikelyRawDigestHash(sqlText))))
			sa.sqlText = truncate(sqlText, SQL_FULL_MAX_LEN);
		if (sa.sampleText.isEmpty() && StringUtil.hasValue(sampleText))
			sa.sampleText = truncate(sampleText, SQL_FULL_MAX_LEN);
		return sa;
	}

	// =========================================================================
	// In-Flight Active Statements Merger ([CmActiveStatements_abs])
	// =========================================================================

	private static int mergeActiveStatements(
			List<DayConnection> dayConns,
			VendorSpec spec,
			TopSqlRequest req,
			long alignedStartMs,
			long bucketMs,
			int bucketCount,
			TimelineBucket[] timeline,
			Map<String, StatementAgg> stmtMap,
			Set<String> seenDatabases)
	{
		// Inspect the latest day connection in range for currently in-flight or sampled long-running statements
		int merged = 0;
		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DayConnection dc = dayConns.get(i);
			if (dc.conn == null || !hasTable(dc.conn, "CmActiveStatements_abs"))
				continue;

			Map<String, String> cols = getTableColumnsCi(dc.conn, "CmActiveStatements_abs");
			String timeCol = cols.get("sessionsampletime");
			if (timeCol == null)
				continue;

			// Load any dictionary-compressed SQL text maps on CmActiveStatements_abs (e.g. ASE MonSqlText$dcc$, MySQL SqlText$dcc$, Db2 SQL_TEXT$dcc$)
			Map<String, Map<String, String>> activeDccMaps = new HashMap<>();
			for (String candDcc : new String[] { "lastknownsqltext$dcc$", "monsqltext$dcc$", "dbccsqltext$dcc$", "sqltext$dcc$", "sql_text$dcc$", "query$dcc$" })
			{
				if (cols.containsKey(candDcc))
					activeDccMaps.put(candDcc, loadDccMapForCol(dc.conn, "CmActiveStatements", cols, candDcc));
			}

			// Find latest sample time in [startTs, endTs] so we surface statements still running at the end of the window
			Timestamp lastActiveSample = null;
			String maxSql = dc.conn.quotifySqlString(
					"SELECT MAX([" + timeCol + "]) FROM [CmActiveStatements_abs] WHERE [" + timeCol + "] >= ? AND [" + timeCol + "] <= ?");
			try (PreparedStatement psMax = dc.conn.prepareStatement(maxSql))
			{
				psMax.setTimestamp(1, req.startTs);
				psMax.setTimestamp(2, req.endTs);
				try (ResultSet rs = psMax.executeQuery())
				{
					if (rs.next())
						lastActiveSample = rs.getTimestamp(1);
				}
			}
			catch (Exception ignored) {}

			if (lastActiveSample == null)
				continue;

			// Only treat as live in-flight if the sample is within 5 minutes of endTs (or if vendor has ONLY active statements)
			boolean onlyActiveSource = "active".equals(spec.vendorKey);
			if (!onlyActiveSource && (req.endTs.getTime() - lastActiveSample.getTime()) > 300_000L)
				break;

			String qSql = dc.conn.quotifySqlString(
					onlyActiveSource
						? "SELECT * FROM [CmActiveStatements_abs] WHERE [" + timeCol + "] >= ? AND [" + timeCol + "] <= ?"
						: "SELECT * FROM [CmActiveStatements_abs] WHERE [" + timeCol + "] = ?");

			try (PreparedStatement ps = dc.conn.prepareStatement(qSql))
			{
				if (onlyActiveSource)
				{
					ps.setTimestamp(1, req.startTs);
					ps.setTimestamp(2, req.endTs);
				}
				else
				{
					ps.setTimestamp(1, lastActiveSample);
				}

				try (ResultSet rs = ps.executeQuery())
				{
					ColIndex idx = new ColIndex(rs.getMetaData());
					while (rs.next())
					{
						Timestamp sTs = idx.getTimestamp(rs, timeCol);
						long tsMs = sTs != null ? sTs.getTime() : lastActiveSample.getTime();

						String sqlText = firstNonBlankActiveSql(idx, rs, activeDccMaps);
						if (StringUtil.isNullOrBlank(sqlText))
							continue;

						String dbname = firstNonBlank(idx, rs,
								"dbname", "datname", "schemaname", "con_name", "schema_name", "package_schema");
						String stmtId = firstNonBlank(idx, rs,
								"query_hash", "queryid", "sql_id", "digest", "executable_id", "statement_hash");
						if (StringUtil.isNullOrBlank(stmtId))
							stmtId = "active_" + Integer.toHexString(sqlText.trim().hashCode());

						double elapMs = firstPositiveDouble(idx, rs,
								"exec_elapsed_time_ms", "elapsed_ms", "total_elapsed_time", "elapsetime", "time_ms", "stmt_exec_time_ms");
						double cpuMs  = firstPositiveDouble(idx, rs,
								"exec_cpu_time", "cputime", "cpu_time", "total_cpu_time_ms");
						double waitMs = firstPositiveDouble(idx, rs,
								"exec_wait_time", "waittime", "wait_time");
						if (waitMs <= 0d && elapMs > cpuMs)
							waitMs = elapMs - cpuMs;
						long lio = (long) firstPositiveDouble(idx, rs,
								"exec_logical_reads", "logicalreads", "logical_reads", "shared_blks_hit", "buffer_gets");
						long pio = (long) firstPositiveDouble(idx, rs,
								"exec_physical_reads", "physicalreads", "physical_reads", "shared_blks_read", "disk_reads");

						// Skip tiny sub-second active snapshots when merging on top of plan-cache CMs
						if (!onlyActiveSource && elapMs < 1000d)
							continue;

						String compositeKey = (StringUtil.hasValue(dbname) ? dbname + "|" : "") + stmtId;
						if (!onlyActiveSource && stmtMap.containsKey(compositeKey))
						{
							stmtMap.get(compositeKey).inFlight = true;
							continue;
						}

						int bIdx = (int) ((tsMs - alignedStartMs) / bucketMs);
						if (bIdx < 0)            bIdx = 0;
						if (bIdx >= bucketCount) bIdx = bucketCount - 1;

						StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbname, stmtId, "", "", sqlText, "");
						sa.inFlight = true;
						sa.recordSample(tsMs, bIdx, 1L, elapMs, cpuMs, waitMs, lio, pio, 0L, 0d, 0L, 0d, 0L, "", "", false);
						merged++;
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet: active statement scan skipped: " + ex.getMessage());
			}
			if (!onlyActiveSource)
				break;
		}
		return merged;
	}

	private static String firstNonBlankActiveSql(ColIndex idx, ResultSet rs, Map<String, Map<String, String>> activeDccMaps)
	throws SQLException, IOException
	{
		String[][] pairs = {
			{ "lastknownsqltext$dcc$", "lastknownsqltext" },
			{ null,                    "lastknownsql"     },
			{ "monsqltext$dcc$",       "monsqltext"       },
			{ null,                    "monitoredsqltext" },
			{ "dbccsqltext$dcc$",      "dbccsqltext"      },
			{ "sqltext$dcc$",          "sqltext"          },
			{ "sql_text$dcc$",         "sql_text"         },
			{ "query$dcc$",            "query"            },
			{ null,                    "stmt_text"        },
			{ null,                    "statement_string" }
		};
		for (String[] p : pairs)
		{
			if (p[0] != null && idx.hasCol(p[0]))
			{
				Map<String, String> m = activeDccMaps.getOrDefault(p[0], Collections.emptyMap());
				String v = resolveDccOrPlain(idx, rs, p[0], p[1], m);
				if (StringUtil.hasValue(v) && !isLikelyRawDigestHash(v))
					return v.trim();
			}
			if (p[1] != null && idx.hasCol(p[1]))
			{
				String v = idx.getString(rs, p[1]);
				if (StringUtil.hasValue(v))
					return v.trim();
			}
		}
		return "";
	}

	private static String firstNonBlank(ColIndex idx, ResultSet rs, String... candidates)
	throws SQLException, IOException
	{
		for (String c : candidates)
		{
			if (idx.hasCol(c))
			{
				String v = idx.getHexOrString(rs, c);
				if (StringUtil.hasValue(v))
					return v.trim();
			}
		}
		return "";
	}

	private static double firstPositiveDouble(ColIndex idx, ResultSet rs, String... candidates)
	throws SQLException
	{
		for (String c : candidates)
		{
			if (idx.hasCol(c))
			{
				double v = idx.getDouble(rs, c);
				if (v > 0d)
					return v;
			}
		}
		return 0d;
	}

	// =========================================================================
	// Share Computation, Ranking & Serialization
	// =========================================================================

	private static void computeShares(List<StatementAgg> list, List<String> supportedAngles)
	{
		double sumElap = 0d, sumCpu = 0d, sumWait = 0d, sumLio = 0d, sumPio = 0d, sumWr = 0d, sumSort = 0d, sumComp = 0d, sumExec = 0d;
		for (StatementAgg sa : list)
		{
			sumElap += sa.elapsedMs;
			sumCpu  += sa.cpuMs;
			sumWait += sa.waitMs;
			sumLio  += sa.lio;
			sumPio  += sa.pio;
			sumWr   += sa.writes;
			sumSort += sa.sortSpill;
			sumComp += (sa.compileCount > 0 ? sa.compileCount : sa.compileMs);
			sumExec += sa.execs;
		}

		Set<String> sup = new LinkedHashSet<>(supportedAngles);
		for (StatementAgg sa : list)
		{
			sa.pctElapsed = sup.contains("elapsed") && sumElap > 0d ? (100.0 * sa.elapsedMs / sumElap) : 0d;
			sa.pctCpu     = sup.contains("cpu")     && sumCpu  > 0d ? (100.0 * sa.cpuMs     / sumCpu ) : 0d;
			sa.pctWait    = sup.contains("wait")    && sumWait > 0d ? (100.0 * sa.waitMs    / sumWait) : 0d;
			sa.pctLio     = sup.contains("lio")     && sumLio  > 0d ? (100.0 * sa.lio       / sumLio ) : 0d;
			sa.pctPio     = sup.contains("pio")     && sumPio  > 0d ? (100.0 * sa.pio       / sumPio ) : 0d;
			sa.pctWrite   = sup.contains("write")   && sumWr   > 0d ? (100.0 * sa.writes    / sumWr  ) : 0d;
			sa.pctSort    = sup.contains("sort")    && sumSort > 0d ? (100.0 * sa.sortSpill / sumSort) : 0d;
			double compV  = sa.compileCount > 0 ? sa.compileCount : sa.compileMs;
			sa.pctCompile = sup.contains("compile") && sumComp > 0d ? (100.0 * compV        / sumComp) : 0d;
			sa.pctExecs   = sup.contains("execs")   && sumExec > 0d ? (100.0 * sa.execs     / sumExec) : 0d;

			sa.maxSharePct   = -1d;
			sa.maxShareAngle = "elapsed";
			checkMaxShare(sa, "elapsed", sa.pctElapsed);
			checkMaxShare(sa, "cpu",     sa.pctCpu);
			checkMaxShare(sa, "wait",    sa.pctWait);
			checkMaxShare(sa, "lio",     sa.pctLio);
			checkMaxShare(sa, "pio",     sa.pctPio);
			checkMaxShare(sa, "write",   sa.pctWrite);
			checkMaxShare(sa, "sort",    sa.pctSort);
			checkMaxShare(sa, "compile", sa.pctCompile);
			checkMaxShare(sa, "execs",   sa.pctExecs);
			if (sa.maxSharePct < 0d)
				sa.maxSharePct = 0d;
		}
	}

	private static void checkMaxShare(StatementAgg sa, String angle, double pct)
	{
		if (pct > sa.maxSharePct)
		{
			sa.maxSharePct   = pct;
			sa.maxShareAngle = angle;
		}
	}

	private static double getRankValue(StatementAgg sa, String rankBy, String aggMode)
	{
		if ("share".equals(rankBy))
			return sa.maxSharePct;

		if ("share".equals(aggMode))
		{
			switch (rankBy)
			{
				case "elapsed": return sa.pctElapsed;
				case "cpu":     return sa.pctCpu;
				case "wait":    return sa.pctWait;
				case "lio":     return sa.pctLio;
				case "pio":     return sa.pctPio;
				case "write":   return sa.pctWrite;
				case "sort":    return sa.pctSort;
				case "compile": return sa.pctCompile;
				case "execs":   return sa.pctExecs;
				default:        return sa.maxSharePct;
			}
		}

		double raw;
		switch (rankBy)
		{
			case "elapsed": raw = sa.elapsedMs; break;
			case "cpu":     raw = sa.cpuMs;     break;
			case "wait":    raw = sa.waitMs;    break;
			case "lio":     raw = sa.lio;       break;
			case "pio":     raw = sa.pio;       break;
			case "write":   raw = sa.writes;    break;
			case "sort":    raw = sa.sortSpill; break;
			case "compile": raw = sa.compileCount > 0 ? sa.compileCount : sa.compileMs; break;
			case "execs":   raw = sa.execs;     break;
			default:        raw = sa.elapsedMs; break;
		}

		if ("avg".equals(aggMode) && !"execs".equals(rankBy) && !"compile".equals(rankBy))
			return raw / Math.max(1.0, (double) sa.execs);

		return raw;
	}

	private static boolean matchesSearch(StatementAgg sa, String q)
	{
		return containsCi(sa.statementId,  q)
		    || containsCi(sa.dbname,       q)
		    || containsCi(sa.schemaOrUser, q)
		    || containsCi(sa.objectName,   q)
		    || containsCi(sa.sqlText,      q);
	}

	private static boolean containsCi(String s, String qLower)
	{
		return s != null && !s.isEmpty() && s.toLowerCase(Locale.ROOT).contains(qLower);
	}

	private static Map<String, Object> serializeStatement(StatementAgg sa, int bucketCount, SimpleDateFormat tsFmt)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		double denom = Math.max(1.0, (double) sa.execs);

		m.put("key",            sa.key);
		m.put("statementId",    sa.statementId);
		m.put("dbname",         sa.dbname);
		m.put("schemaOrUser",   sa.schemaOrUser);
		m.put("objectName",     sa.objectName);
		m.put("planHandle",     sa.planHandle);
		m.put("sqlTextPreview", truncate(sa.sqlText.replaceAll("\\s+", " ").trim(), SQL_PREVIEW_MAX_LEN));
		m.put("sqlText",        sa.sqlText);
		if (StringUtil.hasValue(sa.sampleText))
			m.put("sampleText", sa.sampleText);

		m.put("sampleCount",    sa.sampleCount);
		m.put("firstSeen",      sa.firstSeenMs < Long.MAX_VALUE ? tsFmt.format(new Date(sa.firstSeenMs)) : "");
		m.put("lastSeen",       sa.lastSeenMs  > Long.MIN_VALUE ? tsFmt.format(new Date(sa.lastSeenMs))  : "");

		// Totals
		m.put("execs",          sa.execs);
		m.put("elapsedMs",      round1(sa.elapsedMs));
		m.put("cpuMs",          round1(sa.cpuMs));
		m.put("waitMs",         round1(sa.waitMs));
		m.put("lio",            sa.lio);
		m.put("pio",            sa.pio);
		m.put("writes",         sa.writes);
		m.put("sortSpill",      round1(sa.sortSpill));
		m.put("compileCount",   sa.compileCount);
		m.put("compileMs",      round1(sa.compileMs));
		m.put("rows",           sa.rows);

		// Per-execution averages
		m.put("avgElapsedMs",   round2(sa.elapsedMs / denom));
		m.put("avgCpuMs",       round2(sa.cpuMs     / denom));
		m.put("avgWaitMs",      round2(sa.waitMs    / denom));
		m.put("avgLio",         round1(sa.lio       / denom));
		m.put("avgPio",         round1(sa.pio       / denom));
		m.put("avgWrites",      round1(sa.writes    / denom));
		m.put("avgSortSpill",   round2(sa.sortSpill / denom));
		m.put("avgRows",        round1(sa.rows      / denom));

		// Workload shares (%)
		m.put("pctElapsed",     round1(sa.pctElapsed));
		m.put("pctCpu",         round1(sa.pctCpu));
		m.put("pctWait",        round1(sa.pctWait));
		m.put("pctLio",         round1(sa.pctLio));
		m.put("pctPio",         round1(sa.pctPio));
		m.put("pctWrite",       round1(sa.pctWrite));
		m.put("pctSort",        round1(sa.pctSort));
		m.put("pctCompile",     round1(sa.pctCompile));
		m.put("pctExecs",       round1(sa.pctExecs));
		m.put("maxSharePct",    round1(sa.maxSharePct));
		m.put("maxShareAngle",  sa.maxShareAngle);

		// Badges & Plans
		int planCount = Math.max(1, sa.planMap.size());
		m.put("planCount",        planCount);
		m.put("hasMultiplePlans", sa.planMap.size() > 1);
		m.put("inFlight",         sa.inFlight);
		m.put("newlyCompiled",    sa.newlyCompiled);

		boolean planRegressed = false;
		if (!sa.planMap.isEmpty())
		{
			List<PlanAgg> pList = new ArrayList<>(sa.planMap.values());
			pList.sort(Comparator.comparingDouble((PlanAgg p) -> p.elapsedMs).reversed());
			double minAvg = Double.MAX_VALUE;
			double maxAvg = 0d;
			List<Map<String, Object>> plansOut = new ArrayList<>();
			for (int i = 0; i < Math.min(MAX_PLANS_PER_STMT, pList.size()); i++)
			{
				PlanAgg p = pList.get(i);
				double avg = p.elapsedMs / Math.max(1.0, (double) p.execs);
				if (p.execs >= 1)
				{
					if (avg < minAvg) minAvg = avg;
					if (avg > maxAvg) maxAvg = avg;
				}
				Map<String, Object> pm = new LinkedHashMap<>();
				pm.put("planId",       p.planId);
				pm.put("planHandle",   p.planHandle != null ? p.planHandle : "");
				pm.put("execs",        p.execs);
				pm.put("elapsedMs",    round1(p.elapsedMs));
				pm.put("avgElapsedMs", round2(avg));
				pm.put("cpuMs",        round1(p.cpuMs));
				pm.put("lio",          p.lio);
				pm.put("pio",          p.pio);
				pm.put("firstSeen",    p.firstSeenMs < Long.MAX_VALUE ? tsFmt.format(new Date(p.firstSeenMs)) : "");
				pm.put("lastSeen",     p.lastSeenMs  > Long.MIN_VALUE ? tsFmt.format(new Date(p.lastSeenMs))  : "");
				plansOut.add(pm);
			}
			if (sa.planMap.size() > 1 && minAvg > 0d && minAvg < Double.MAX_VALUE && (maxAvg / minAvg) >= 2.0)
				planRegressed = true;
			m.put("plans", plansOut);
		}
		m.put("planRegressed", planRegressed);

		// Sparkline arrays (primary + full per-metric Inspector series)
		List<Double> sparkElap  = new ArrayList<>(bucketCount);
		List<Long>   sparkExec  = new ArrayList<>(bucketCount);
		List<Double> sparkAvg   = new ArrayList<>(bucketCount);
		List<Double> sparkCpu   = new ArrayList<>(bucketCount);
		List<Double> sparkWait  = new ArrayList<>(bucketCount);
		List<Long>   sparkLio   = new ArrayList<>(bucketCount);
		List<Long>   sparkPio   = new ArrayList<>(bucketCount);
		List<Long>   sparkWrite = new ArrayList<>(bucketCount);
		List<Double> sparkSort  = new ArrayList<>(bucketCount);
		List<Double> sparkComp  = new ArrayList<>(bucketCount);
		boolean useCompCnt = sa.compileCount > 0L;

		for (int b = 0; b < bucketCount; b++)
		{
			double el = sa.bucketElapMs.getOrDefault(b, 0d);
			long   ex = sa.bucketExecs .getOrDefault(b, 0L);
			sparkElap .add(round1(el));
			sparkExec .add(ex);
			sparkAvg  .add(ex > 0L ? round2(el / ex) : (el > 0d ? round2(el) : 0d));
			sparkCpu  .add(round1(sa.bucketCpuMs .getOrDefault(b, 0d)));
			sparkWait .add(round1(sa.bucketWaitMs.getOrDefault(b, 0d)));
			sparkLio  .add(sa.bucketLio   .getOrDefault(b, 0L));
			sparkPio  .add(sa.bucketPio   .getOrDefault(b, 0L));
			sparkWrite.add(sa.bucketWrites.getOrDefault(b, 0L));
			sparkSort .add(round1(sa.bucketSort.getOrDefault(b, 0d)));
			sparkComp .add(useCompCnt
					? (double) sa.bucketCompCnt.getOrDefault(b, 0L)
					: round1(sa.bucketCompMs.getOrDefault(b, 0d)));
		}
		m.put("sparkElapsedMs", sparkElap);
		m.put("sparkExecs",     sparkExec);
		m.put("sparkAvgMs",     sparkAvg);

		Map<String, List<? extends Number>> sparkSeries = new LinkedHashMap<>();
		sparkSeries.put("execs",      sparkExec);
		sparkSeries.put("avgElapsed", sparkAvg);
		sparkSeries.put("elapsed",    sparkElap);
		sparkSeries.put("cpu",        sparkCpu);
		sparkSeries.put("wait",       sparkWait);
		sparkSeries.put("lio",        sparkLio);
		sparkSeries.put("pio",        sparkPio);
		sparkSeries.put("write",      sparkWrite);
		sparkSeries.put("sort",       sparkSort);
		sparkSeries.put("compile",    sparkComp);

		// Vendor extras + per-bucket sparkSeries for each numeric extra
		Map<String, Object> extras = new LinkedHashMap<>();
		for (Map.Entry<String, Double> e : sa.extraSums.entrySet())
		{
			String ek = e.getKey();
			extras.put(ek, round1(e.getValue()));
			Map<Integer, Double> bMap = sa.extraBuckets.get(ek);
			List<Double> eSpark = new ArrayList<>(bucketCount);
			for (int b = 0; b < bucketCount; b++)
				eSpark.add(bMap != null ? round1(bMap.getOrDefault(b, 0d)) : 0d);
			sparkSeries.put("extra:" + ek, eSpark);
		}
		if (sa.extraSums.containsKey("dopSum") && sa.execs > 0)
		{
			extras.put("avgDop", round2(sa.extraSums.get("dopSum") / sa.execs));
			Map<Integer, Double> dopMap = sa.extraBuckets.get("dopSum");
			List<Double> avgDopSpark = new ArrayList<>(bucketCount);
			for (int b = 0; b < bucketCount; b++)
			{
				long ex = sa.bucketExecs.getOrDefault(b, 0L);
				double ds = dopMap != null ? dopMap.getOrDefault(b, 0d) : 0d;
				avgDopSpark.add(ex > 0L ? round2(ds / ex) : 0d);
			}
			sparkSeries.put("extra:avgDop", avgDopSpark);
		}
		else if (sa.extraSums.containsKey("dopWeighted") && sa.execs > 0)
		{
			extras.put("avgDop", round2(sa.extraSums.get("dopWeighted") / sa.execs));
			Map<Integer, Double> dopMap = sa.extraBuckets.get("dopWeighted");
			List<Double> avgDopSpark = new ArrayList<>(bucketCount);
			for (int b = 0; b < bucketCount; b++)
			{
				long ex = sa.bucketExecs.getOrDefault(b, 0L);
				double ds = dopMap != null ? dopMap.getOrDefault(b, 0d) : 0d;
				avgDopSpark.add(ex > 0L ? round2(ds / ex) : 0d);
			}
			sparkSeries.put("extra:avgDop", avgDopSpark);
		}
		extras.putAll(sa.extraStrings);
		m.put("extras",      extras);
		m.put("sparkSeries", sparkSeries);

		return m;
	}

	// =========================================================================
	// Statement Detail Endpoint (MonDdlStorage Plans + Table/Index DDL)
	// =========================================================================

	public static Map<String, Object> executeStatementDetail(List<DayConnection> dayConns, String appName, TopSqlRequest req)
	{
		VendorSpec spec = resolveVendorSpec(appName, req.source, dayConns);

		List<Map<String, Object>> plansFound  = new ArrayList<>();
		List<Map<String, Object>> tablesFound = new ArrayList<>();
		Set<String>               seenPlans   = new LinkedHashSet<>();
		Set<String>               seenTables  = new LinkedHashSet<>();

		// When source=querystore (or SQL Server numeric query_id), check [qs:<dbname>].[query_store_plan] first
		if ("sqlserver".equals(spec.vendorKey) && StringUtil.hasValue(req.statementId))
		{
			for (int i = dayConns.size() - 1; i >= 0; i--)
			{
				DbxConnection conn = dayConns.get(i).conn;
				if (conn == null) continue;
				lookupPlansInQueryStore(conn, req.dbname, req.statementId, seenPlans, plansFound);
			}
		}

		// Search newest day first for execution plans in MonDdlStorage (dbname = 'statement_cache')
		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "MonDdlStorage"))
				continue;

			lookupPlansInDdlStorage(conn, req.statementId, req.planHandle, seenPlans, plansFound);
		}

		// Fallback: check CmActiveStatements_abs if no plan was in MonDdlStorage
		if (plansFound.isEmpty() && StringUtil.hasValue(req.statementId))
		{
			for (int i = dayConns.size() - 1; i >= 0 && plansFound.isEmpty(); i--)
			{
				DbxConnection conn = dayConns.get(i).conn;
				if (conn == null || !hasTable(conn, "CmActiveStatements_abs"))
					continue;
				lookupPlanInActiveStatements(conn, req.statementId, seenPlans, plansFound);
			}
		}

		// Extract referenced table names from SQL text, captured execution plans, and parent stored procedure DDL
		Set<String> parsedTables = extractCandidateTables(spec, dayConns, req, plansFound);
		if (!parsedTables.isEmpty())
		{
			for (int i = dayConns.size() - 1; i >= 0; i--)
			{
				DbxConnection conn = dayConns.get(i).conn;
				if (conn == null || !hasTable(conn, "MonDdlStorage"))
					continue;
				lookupTablesInDdlStorage(conn, req.dbname, parsedTables, seenTables, tablesFound);
			}
		}

		// Build rich vendor Table Information (plain-text LLM DDL context + HTML Inspector table) across days
		Set<String> vendorResolvedBare = new HashSet<>();
		String[] vendorTi = parsedTables.isEmpty()
				? new String[] { "", "" }
				: resolveVendorTableInfo(dayConns, spec, req.dbname, parsedTables, vendorResolvedBare);
		String ddlContext    = vendorTi[0];
		String tableInfoHtml = vendorTi[1];

		// Append fallback DDL for any tables in MonDdlStorage not formatted by *Abstract (e.g. HANA or plain CREATE TABLE rows)
		if (!tablesFound.isEmpty())
		{
			StringBuilder extraDdl = new StringBuilder();
			for (Map<String, Object> t : tablesFound)
			{
				String objName = String.valueOf(t.getOrDefault("objectName", "")).trim();
				if (!objName.isEmpty() && vendorResolvedBare.contains(objName.toLowerCase(Locale.ROOT)))
					continue;
				String objTxt = (String) t.get("objectText");
				String extTxt = (String) t.get("extraInfoText");
				if (StringUtil.isNullOrBlank(objTxt) && StringUtil.isNullOrBlank(extTxt))
					continue;
				extraDdl.append("-- Object: ").append(t.get("dbname")).append(".").append(t.get("owner")).append(".").append(objName).append("\n");
				if (StringUtil.hasValue(objTxt)) extraDdl.append(objTxt.trim()).append("\n\n");
				if (StringUtil.hasValue(extTxt)) extraDdl.append(extTxt.trim()).append("\n\n");
			}
			String extraStr = extraDdl.toString().trim();
			if (StringUtil.hasValue(extraStr))
			{
				ddlContext = StringUtil.hasValue(ddlContext) ? (ddlContext + "\n\n" + extraStr) : extraStr;
				String preHtml = "<pre class='tsq-sql-box' style='margin-top:6px;max-height:240px;'>"
						+ escapeHtmlBasic(extraStr)
						+ "</pre>";
				tableInfoHtml = StringUtil.hasValue(tableInfoHtml) ? (tableInfoHtml + "\n" + preHtml) : preHtml;
			}
		}

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("vendor",        spec.vendorKey);
		out.put("dbVendor",      spec.dbVendorName);
		out.put("dbmsVersion",   resolveDbmsVersion(dayConns));
		out.put("statementId",   req.statementId);
		out.put("dbname",        req.dbname);
		out.put("parsedTables",  new ArrayList<>(parsedTables));
		out.put("plans",         plansFound);
		out.put("tables",        tablesFound);
		out.put("ddlContext",    ddlContext != null ? ddlContext.trim() : "");
		out.put("tableInfoHtml", tableInfoHtml != null ? tableInfoHtml.trim() : "");
		return out;
	}

	private static final Pattern XML_OBJECT_TAG_PATTERN = Pattern.compile("<Object\\b([^>]*)/?>", Pattern.CASE_INSENSITIVE);
	private static final Pattern XML_ATTR_DB_PATTERN    = Pattern.compile("\\bDatabase=\"\\[?([^\"\\]]+)\\]?\"", Pattern.CASE_INSENSITIVE);
	private static final Pattern XML_ATTR_SCH_PATTERN   = Pattern.compile("\\bSchema=\"\\[?([^\"\\]]+)\\]?\"", Pattern.CASE_INSENSITIVE);
	private static final Pattern XML_ATTR_TAB_PATTERN   = Pattern.compile("\\bTable=\"\\[?([^\"\\]]+)\\]?\"", Pattern.CASE_INSENSITIVE);
	private static final Pattern ASE_XML_TAB_PATTERN    = Pattern.compile("<TableName>\\s*([^<]+?)\\s*</TableName>", Pattern.CASE_INSENSITIVE);

	private static Set<String> extractCandidateTables(
			VendorSpec spec,
			List<DayConnection> dayConns,
			TopSqlRequest req,
			List<Map<String, Object>> plansFound)
	{
		Set<String> out = new LinkedHashSet<>();

		if (StringUtil.hasValue(req.sqlTextHint))
		{
			try
			{
				if ("mysql".equals(spec.vendorKey))
					out.addAll(com.dbxtune.cm.mysql.CmStatements.getTablesOfDigestText(req.sqlTextHint));
				else if ("db2".equals(spec.vendorKey))
					out.addAll(com.dbxtune.cm.db2.CmStatements.getTablesOfStmtText(req.sqlTextHint));
			}
			catch (Exception ignored) {}
			out.addAll(SqlParserUtils.getTables(req.sqlTextHint));
		}

		// Extract referenced objects from captured Execution Plans (catches tables inside procedures, views, and truncated SQL)
		if (plansFound != null && !plansFound.isEmpty())
		{
			for (Map<String, Object> pm : plansFound)
			{
				String planText = (String) pm.get("planText");
				if (StringUtil.isNullOrBlank(planText))
					continue;
				if ("sqlserver".equals(spec.vendorKey) && planText.contains("<Object"))
				{
					Matcher m = XML_OBJECT_TAG_PATTERN.matcher(planText);
					while (m.find())
					{
						String attrs = m.group(1);
						Matcher tm = XML_ATTR_TAB_PATTERN.matcher(attrs);
						if (!tm.find())
							continue;
						String tab = tm.group(1).trim();
						if (tab.isEmpty() || tab.startsWith("#") || tab.startsWith("@") || tab.toLowerCase(Locale.ROOT).startsWith("sys"))
							continue;

						Matcher sm = XML_ATTR_SCH_PATTERN.matcher(attrs);
						String sch = sm.find() ? sm.group(1).trim() : "";
						if ("sys".equalsIgnoreCase(sch) || "INFORMATION_SCHEMA".equalsIgnoreCase(sch))
							continue;

						Matcher dm = XML_ATTR_DB_PATTERN.matcher(attrs);
						String db = dm.find() ? dm.group(1).trim() : "";
						if ("tempdb".equalsIgnoreCase(db) || "mssqlsystemresource".equalsIgnoreCase(db))
							continue;

						if (StringUtil.hasValue(db) && StringUtil.hasValue(sch))
							out.add(db + "." + sch + "." + tab);
						else if (StringUtil.hasValue(sch))
							out.add(sch + "." + tab);
						else
							out.add(tab);
					}
				}
				else if ("ase".equals(spec.vendorKey) && planText.contains("<TableName>"))
				{
					Matcher m = ASE_XML_TAB_PATTERN.matcher(planText);
					while (m.find())
					{
						String tab = m.group(1).trim();
						if (!tab.isEmpty() && !tab.startsWith("#") && !tab.startsWith("@") && !tab.startsWith("Worktable"))
							out.add(tab);
					}
				}
			}
		}

		// Also inspect MonDdlStorage if the statement has a parent stored procedure / object name (e.g. source=procs or proc call)
		if (StringUtil.hasValue(req.objectName) && !req.objectName.startsWith("*") && !req.objectName.startsWith("0x"))
		{
			extractTablesFromProcedureDdl(dayConns, req.dbname, req.objectName, out);
		}

		// Deduplicate bare vs qualified names pointing to the same object in the statement's database while preserving order
		Set<String> cleaned = new LinkedHashSet<>();
		for (String t : out)
		{
			if (StringUtil.isNullOrBlank(t))
				continue;
			String trimmed = t.trim();
			if (trimmed.startsWith("#") || trimmed.startsWith("@"))
				continue;
			cleaned.add(trimmed);
		}
		return cleaned;
	}

	private static void extractTablesFromProcedureDdl(
			List<DayConnection> dayConns,
			String dbname,
			String rawObjName,
			Set<String> out)
	{
		String bareProc = rawObjName.trim();
		int dot = bareProc.lastIndexOf('.');
		if (dot >= 0 && dot < bareProc.length() - 1)
			bareProc = bareProc.substring(dot + 1);
		bareProc = bareProc.replace("[", "").replace("]", "").replace("\"", "").trim();
		if (bareProc.isEmpty())
			return;

		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "MonDdlStorage"))
				continue;

			Map<String, String> cols = getTableColumnsCi(conn, "MonDdlStorage");
			boolean hasDependList = cols.containsKey("dependlist");

			String sql = conn.quotifySqlString(
					"SELECT [objectText], [extraInfoText]"
					+ (hasDependList ? ", [dependList]" : "")
					+ " FROM [MonDdlStorage]"
					+ " WHERE [dbname] <> ? AND LOWER([objectName]) = LOWER(?)"
					+ (StringUtil.hasValue(dbname) && !"master".equalsIgnoreCase(dbname) && !"tempdb".equalsIgnoreCase(dbname)
							? " AND LOWER([dbname]) = LOWER(?)" : "")
					+ " LIMIT 3");
			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
				ps.setString(1, PersistentCounterHandler.STATEMENT_CACHE_NAME);
				ps.setString(2, bareProc);
				if (StringUtil.hasValue(dbname) && !"master".equalsIgnoreCase(dbname) && !"tempdb".equalsIgnoreCase(dbname))
					ps.setString(3, dbname);

				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						String objTxt = readClobOrString(rs, 1);
						String extTxt = readClobOrString(rs, 2);
						String depLst = hasDependList ? readClobOrString(rs, 3) : "";
						if (StringUtil.hasValue(extTxt))
						{
							for (String line : StringUtil.readLines(extTxt))
							{
								if (line.startsWith("TableList:"))
								{
									for (String item : StringUtil.parseCommaStrToList(line.substring("TableList:".length()).trim(), true))
									{
										if (StringUtil.hasValue(item))
											out.add(item.trim());
									}
								}
							}
						}
						if (StringUtil.hasValue(depLst))
						{
							for (String item : StringUtil.parseCommaStrToList(depLst, true))
							{
								String s = item.trim();
								int colon = s.indexOf(':');
								if (colon > 0 && colon < s.length() - 1)
									s = s.substring(colon + 1).trim();
								if (StringUtil.hasValue(s) && !s.startsWith("#") && !s.startsWith("@"))
									out.add(s);
							}
						}
						if (StringUtil.hasValue(objTxt))
						{
							// Strip leading CREATE PROCEDURE ... AS so TableNameParser inspects the body
							String body = objTxt.replaceFirst("(?is)^\\s*create\\s+(?:or\\s+alter\\s+)?proc(?:edure)?\\b.*?\\bas\\b", " ");
							out.addAll(SqlParserUtils.getTables(body));
						}
					}
				}
			}
			catch (Exception ignored) {}
		}
	}

	/**
	 * Resolves vendor-formatted plain-text DDL/index/stats (for LLM prompts) and HTML Table Information
	 * (for the Statement Inspector) across PCS daily H2 databases (newest day first).
	 */
	private static String[] resolveVendorTableInfo(
			List<DayConnection> dayConns,
			VendorSpec spec,
			String dbname,
			Set<String> tableList,
			Set<String> resolvedBareNamesOut)
	{
		String effectiveDb = dbname == null ? "" : dbname.trim();
		if ("master".equalsIgnoreCase(effectiveDb) || "tempdb".equalsIgnoreCase(effectiveDb))
			effectiveDb = "";

		StringBuilder plainSb = new StringBuilder();
		StringBuilder htmlSb  = new StringBuilder();
		Set<String> remaining = new LinkedHashSet<>(tableList);

		for (int i = dayConns.size() - 1; i >= 0 && !remaining.isEmpty(); i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "MonDdlStorage"))
				continue;
			Map<String, String> ddlCols = getTableColumnsCi(conn, "MonDdlStorage");
			boolean isOraMyDb2 = "oracle".equals(spec.vendorKey) || "mysql".equals(spec.vendorKey) || "db2".equals(spec.vendorKey);
			if (isOraMyDb2 ? !ddlCols.containsKey("dependstext") : (!ddlCols.containsKey("crdate") || !ddlCols.containsKey("dependlist")))
				continue;

			Set<String> resolvedThisDay = new LinkedHashSet<>();
			for (String tab : remaining)
			{
				Set<String> single = Collections.singleton(tab);
				// Pass blank currentDbname for 3-part cross-DB names so *Abstract HTML doesn't filter them out
				boolean has3PartDb = tab.indexOf('.') > 0 && tab.indexOf('.') != tab.lastIndexOf('.');
				String lookupDb = has3PartDb ? "" : effectiveDb;

				String pt = callVendorTablePlainText(conn, spec.dbVendorName, lookupDb, single);
				String usedDb = lookupDb;
				if (StringUtil.isNullOrBlank(pt) && StringUtil.hasValue(lookupDb))
				{
					pt = callVendorTablePlainText(conn, spec.dbVendorName, "", single);
					if (StringUtil.hasValue(pt))
						usedDb = "";
				}
				if (StringUtil.hasValue(pt))
				{
					plainSb.append(pt.trim()).append("\n\n");
					String ht = callVendorTableHtml(conn, spec.dbVendorName, usedDb, single);
					if (StringUtil.hasValue(ht))
						htmlSb.append(ht.trim()).append("\n");
					resolvedThisDay.add(tab);
					if (resolvedBareNamesOut != null)
					{
						String cleaned = tab.replace("[", "").replace("]", "").replace("\"", "").replace("`", "").trim();
						int lastDot = cleaned.lastIndexOf('.');
						String bare = lastDot >= 0 ? cleaned.substring(lastDot + 1).trim() : cleaned;
						if (!bare.isEmpty())
							resolvedBareNamesOut.add(bare.toLowerCase(Locale.ROOT));
					}
				}
			}
			remaining.removeAll(resolvedThisDay);
		}

		return new String[] { plainSb.toString().trim(), htmlSb.toString().trim() };
	}

	private static String callVendorTablePlainText(DbxConnection conn, String dbVendor, String dbname, Set<String> tableList)
	{
		try
		{
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_SYBASE_ASE))
				return AseAbstract.getTableInfoPlainText(conn, dbname, tableList);
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_MSSQL))
				return SqlServerAbstract.getTableInfoPlainText(conn, dbname, tableList);
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_POSTGRES))
				return PostgresAbstract.getTableInfoPlainText(conn, dbname, tableList);
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_ORACLE))
				return OracleAbstract.getTableInfoPlainText(conn, dbname, tableList);
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_MYSQL))
				return MySqlAbstract.getTableInfoPlainText(conn, dbname, tableList);
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_DB2_LUW))
				return Db2Abstract.getTableInfoPlainText(conn, dbname, tableList);
		}
		catch (Exception ex)
		{
			_logger.debug("TopSqlServlet.callVendorTablePlainText failed for vendor='" + dbVendor + "', tables=" + tableList + ": " + ex.getMessage());
		}
		return "";
	}

	private static String callVendorTableHtml(DbxConnection conn, String dbVendor, String dbname, Set<String> tableList)
	{
		try
		{
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_SYBASE_ASE))
				return AseAbstract.getTableInfoHtml(conn, dbname, tableList, true, "qs-tableinfo");
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_MSSQL))
				return SqlServerAbstract.getTableInfoHtml(conn, dbname, tableList, true, "qs-tableinfo");
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_POSTGRES))
				return PostgresAbstract.getTableInfoHtml(conn, dbname, tableList, true, "qs-tableinfo");
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_ORACLE))
				return OracleAbstract.getTableInfoHtml(conn, dbname, tableList, true, "qs-tableinfo");
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_MYSQL))
				return MySqlAbstract.getTableInfoHtml(conn, dbname, tableList, true, "qs-tableinfo");
			if (DbUtils.isProductName(dbVendor, DbUtils.DB_PROD_NAME_DB2_LUW))
				return Db2Abstract.getTableInfoHtml(conn, dbname, tableList, true, "qs-tableinfo");
		}
		catch (Exception ex)
		{
			_logger.debug("TopSqlServlet.callVendorTableHtml failed for vendor='" + dbVendor + "', tables=" + tableList + ": " + ex.getMessage());
		}
		return "";
	}

	private static String escapeHtmlBasic(String s)
	{
		if (s == null) return "";
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	private static void lookupPlansInQueryStore(
			DbxConnection conn,
			String dbname,
			String statementId,
			Set<String> seenPlans,
			List<Map<String, Object>> plansFound)
	{
		long queryId;
		try { queryId = Long.parseLong(statementId.trim()); }
		catch (NumberFormatException ex) { return; }

		List<String> qsSchemas = listQueryStoreSchemas(conn);
		for (String qsSch : qsSchemas)
		{
			String schDb = qsSch.substring(3);
			if (StringUtil.hasValue(dbname) && !dbname.equalsIgnoreCase(schDb))
				continue;

			Map<String, String> pCols = getSchemaTableColumnsCi(conn, qsSch, "query_store_plan");
			if (!pCols.containsKey("query_plan") || !pCols.containsKey("plan_id"))
				continue;

			boolean hasForced   = pCols.containsKey("is_forced_plan");
			boolean hasLastComp = pCols.containsKey("last_compile_start_time");

			String sql = conn.quotifySqlString(
					"SELECT [plan_id]"
					+ (hasForced   ? ", [is_forced_plan]"          : ", FALSE")
					+ (hasLastComp ? ", [last_compile_start_time]" : ", NULL")
					+ ", [query_plan]"
					+ " FROM " + qsTab(qsSch, "query_store_plan")
					+ " WHERE [query_id] = ?"
					+ " ORDER BY [plan_id] DESC LIMIT 10");

			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
				ps.setLong(1, queryId);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						long planId = rs.getLong(1);
						boolean forced = rs.getBoolean(2);
						Timestamp ts = rs.getTimestamp(3);
						String xml = readClobOrString(rs, 4);
						if (StringUtil.isNullOrBlank(xml))
							continue;

						String key = schDb + ":plan_id=" + planId + (forced ? " (FORCED)" : "");
						if (!seenPlans.add(key))
							continue;

						Map<String, Object> pm = new LinkedHashMap<>();
						pm.put("planKey",    key);
						pm.put("source",     "QueryStore");
						pm.put("sampleTime", ts != null ? new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(ts) : "");
						pm.put("planText",   xml);
						plansFound.add(pm);
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet: lookupPlansInQueryStore failed on " + qsSch + ": " + ex.getMessage());
			}
		}
	}

	private static void lookupPlansInDdlStorage(
			DbxConnection conn,
			String statementId,
			String planHandle,
			Set<String> seenPlans,
			List<Map<String, Object>> plansFound)
	{
		List<String> keys = new ArrayList<>();
		if (StringUtil.hasValue(planHandle))  keys.add(planHandle);
		if (StringUtil.hasValue(statementId) && !statementId.equals(planHandle)) keys.add(statementId);
		if (keys.isEmpty())
			return;

		Map<String, String> cols = getTableColumnsCi(conn, "MonDdlStorage");
		boolean hasOptdiag = cols.containsKey("optdiagtext");

		String sql = conn.quotifySqlString(
				"SELECT [objectName], [source], [sampleTime], [objectText], [extraInfoText]"
				+ (hasOptdiag ? ", [optdiagText]" : "")
				+ " FROM [MonDdlStorage]"
				+ " WHERE LOWER([dbname]) = LOWER(?) AND ("
				+ "   LOWER([objectName]) = LOWER(?) OR LOWER([objectName]) LIKE LOWER(?)"
				+ " ) LIMIT 10");

		for (String k : keys)
		{
			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
				ps.setString(1, PersistentCounterHandler.STATEMENT_CACHE_NAME);
				ps.setString(2, k);
				ps.setString(3, k + "_%");
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						String objName = rs.getString(1);
						if (objName == null || !seenPlans.add(objName))
							continue;
						String objTxt = readClobOrString(rs, 4);
						String extTxt = readClobOrString(rs, 5);
						String optTxt = hasOptdiag ? readClobOrString(rs, 6) : "";

						String planText = StringUtil.hasValue(extTxt) ? extTxt
								: (StringUtil.hasValue(optTxt) ? optTxt : objTxt);
						if (StringUtil.isNullOrBlank(planText))
							continue;

						Map<String, Object> pm = new LinkedHashMap<>();
						pm.put("planKey",    objName);
						pm.put("source",     nullToEmpty(rs.getString(2)));
						Timestamp st = rs.getTimestamp(3);
						pm.put("sampleTime", st != null ? new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(st) : "");
						pm.put("planText",   planText);
						plansFound.add(pm);
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("lookupPlansInDdlStorage failed for key='" + k + "': " + ex.getMessage());
			}
		}
	}

	private static void lookupPlanInActiveStatements(
			DbxConnection conn,
			String statementId,
			Set<String> seenPlans,
			List<Map<String, Object>> plansFound)
	{
		Map<String, String> cols = getTableColumnsCi(conn, "CmActiveStatements_abs");
		String planCol = firstPresentCol(cols, "query_plan", "livequeryplan", "execplan", "exec_plan", "optdiag");
		String idCol   = firstPresentCol(cols, "query_hash", "sql_id", "digest", "executable_id", "queryid", "statement_hash");
		if (planCol == null || idCol == null)
			return;

		String sql = conn.quotifySqlString(
				"SELECT [" + planCol + "] FROM [CmActiveStatements_abs]"
				+ " WHERE LOWER(CAST([" + idCol + "] AS VARCHAR(256))) = LOWER(?) AND [" + planCol + "] IS NOT NULL"
				+ " LIMIT 3");
		try (PreparedStatement ps = conn.prepareStatement(sql))
		{
			ps.setString(1, statementId);
			try (ResultSet rs = ps.executeQuery())
			{
				int n = 0;
				while (rs.next())
				{
					String planText = readClobOrString(rs, 1);
					if (StringUtil.isNullOrBlank(planText))
						continue;
					String key = statementId + "_active_" + (++n);
					if (seenPlans.add(key))
					{
						Map<String, Object> pm = new LinkedHashMap<>();
						pm.put("planKey",  key);
						pm.put("source",   "CmActiveStatements");
						pm.put("planText", planText);
						plansFound.add(pm);
					}
				}
			}
		}
		catch (Exception ignored) {}
	}

	private static void lookupTablesInDdlStorage(
			DbxConnection conn,
			String dbname,
			Set<String> parsedTables,
			Set<String> seenTables,
			List<Map<String, Object>> tablesFound)
	{
		String typeFilter = " AND (TRIM([type]) IN ('r', 'v', 'm', 'f', 'p')"
				+ " OR UPPER(TRIM([type])) IN ('U', 'V', 'TABLE', 'BASE TABLE', 'VIEW', 'MATERIALIZED VIEW', 'SYNONYM'))";
		String sqlWithDb = conn.quotifySqlString(
				"SELECT [dbname], [owner], [objectName], [type], [objectText], [extraInfoText]"
				+ " FROM [MonDdlStorage]"
				+ " WHERE [dbname] <> ?"
				+ typeFilter
				+ "   AND LOWER([objectName]) = LOWER(?)"
				+ "   AND LOWER([dbname]) = LOWER(?)"
				+ " LIMIT 5");
		String sqlAnyDb = conn.quotifySqlString(
				"SELECT [dbname], [owner], [objectName], [type], [objectText], [extraInfoText]"
				+ " FROM [MonDdlStorage]"
				+ " WHERE [dbname] <> ?"
				+ typeFilter
				+ "   AND LOWER([objectName]) = LOWER(?)"
				+ " LIMIT 5");

		for (String rawTab : parsedTables)
		{
			String cleaned = rawTab.replace("[", "").replace("]", "").replace("\"", "").replace("`", "").trim();
			if (cleaned.isEmpty())
				continue;

			String[] parts = cleaned.split("\\.");
			String bareTab  = parts[parts.length - 1].trim();
			String targetDb = parts.length >= 3 ? parts[0].trim() : dbname;
			if ("master".equalsIgnoreCase(targetDb) || "tempdb".equalsIgnoreCase(targetDb))
				targetDb = "";
			if (bareTab.isEmpty())
				continue;

			int foundForTab = queryDdlTableRows(conn, StringUtil.hasValue(targetDb) ? sqlWithDb : sqlAnyDb, bareTab, targetDb, seenTables, tablesFound);
			if (foundForTab == 0 && StringUtil.hasValue(targetDb))
				queryDdlTableRows(conn, sqlAnyDb, bareTab, "", seenTables, tablesFound);
		}
	}

	private static int queryDdlTableRows(
			DbxConnection conn,
			String sql,
			String bareTab,
			String targetDb,
			Set<String> seenTables,
			List<Map<String, Object>> tablesFound)
	{
		int count = 0;
		try (PreparedStatement ps = conn.prepareStatement(sql))
		{
			ps.setString(1, PersistentCounterHandler.STATEMENT_CACHE_NAME);
			ps.setString(2, bareTab);
			if (StringUtil.hasValue(targetDb))
				ps.setString(3, targetDb);

			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					count++;
					String db  = nullToEmpty(rs.getString(1));
					String own = nullToEmpty(rs.getString(2));
					String obj = nullToEmpty(rs.getString(3));
					String uniq = (db + "." + own + "." + obj).toLowerCase(Locale.ROOT);
					if (!seenTables.add(uniq))
						continue;

					Map<String, Object> tm = new LinkedHashMap<>();
					tm.put("dbname",        db);
					tm.put("owner",         own);
					tm.put("objectName",    obj);
					tm.put("type",          nullToEmpty(rs.getString(4)).trim());
					tm.put("objectText",    readClobOrString(rs, 5));
					tm.put("extraInfoText", readClobOrString(rs, 6));
					tablesFound.add(tm);
				}
			}
		}
		catch (Exception ex)
		{
			_logger.debug("lookupTablesInDdlStorage failed for table='" + bareTab + "': " + ex.getMessage());
		}
		return count;
	}

	// =========================================================================
	// JDBC & Utility Helpers
	// =========================================================================

	private static int chooseBucketSeconds(long spanMs)
	{
		if (spanMs <= 3600_000L)       return 60;    // <= 1h  -> 1m
		if (spanMs <= 6L * 3600_000L)  return 300;   // <= 6h  -> 5m
		if (spanMs <= 24L * 3600_000L) return 600;   // <= 24h -> 10m
		if (spanMs <= 72L * 3600_000L) return 1800;  // <= 72h -> 30m
		return 3600;                                 // >  72h -> 60m
	}

	private static boolean hasTable(DbxConnection conn, String tableName)
	{
		String sql = conn.quotifySqlString("SELECT 1 FROM [" + tableName + "] WHERE 1 = 2");
		try (PreparedStatement ps = conn.prepareStatement(sql);
		     ResultSet rs = ps.executeQuery())
		{
			return true;
		}
		catch (Exception ex)
		{
			return false;
		}
	}

	private static Map<String, String> getTableColumnsCi(DbxConnection conn, String tableName)
	{
		Map<String, String> map = new LinkedHashMap<>();
		String sql = conn.quotifySqlString("SELECT * FROM [" + tableName + "] WHERE 1 = 2");
		try (PreparedStatement ps = conn.prepareStatement(sql);
		     ResultSet rs = ps.executeQuery())
		{
			ResultSetMetaData md = rs.getMetaData();
			for (int i = 1; i <= md.getColumnCount(); i++)
			{
				String c = md.getColumnLabel(i);
				if (c != null)
					map.put(c.toLowerCase(Locale.ROOT), c);
			}
		}
		catch (Exception ignored) {}
		return map;
	}

	private static String firstPresentCol(Map<String, String> colsCi, String... names)
	{
		for (String n : names)
		{
			String actual = colsCi.get(n.toLowerCase(Locale.ROOT));
			if (actual != null)
				return actual;
		}
		return null;
	}

	private static boolean isLikelyRawDigestHash(String s)
	{
		if (s == null) return false;
		String t = s.trim();
		int len = t.length();
		// MD5 = 32 hex chars, SHA1 = 40 hex chars, SHA256 = 64 hex chars (with no spaces or SQL keywords)
		if (len != 32 && len != 40 && len != 64)
			return false;
		for (int i = 0; i < len; i++)
		{
			char c = t.charAt(i);
			boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
			if (!hex) return false;
		}
		return true;
	}

	/**
	 * Resolves a '$dcc$' column's lookup table using the exact column case stored in H2 metadata
	 * (e.g. 'sqltext$dcc$' -> 'CmStmntCacheDetails$dcc$sqltext', 'SQLText$dcc$' -> 'MonSqlCapStatements$dcc$SQLText'),
	 * with a case-insensitive table scan fallback if exact case is not found.
	 */
	private static Map<String, String> loadDccMapForCol(
			DbxConnection conn,
			String dccBaseTable,
			Map<String, String> colsCi,
			String dccColLower)
	{
		String actualCol = colsCi.get(dccColLower.toLowerCase(Locale.ROOT));
		if (actualCol == null || dccBaseTable == null)
			return Collections.emptyMap();

		String originCol = actualCol.endsWith("$dcc$")
				? actualCol.substring(0, actualCol.length() - "$dcc$".length())
				: actualCol;
		String candidateTable = dccBaseTable + "$dcc$" + originCol;
		if (hasTable(conn, candidateTable))
			return loadDccMap(conn, candidateTable);

		// Case-insensitive fallback via JDBC DatabaseMetaData
		try (ResultSet rs = conn.getMetaData().getTables(null, null, "%$dcc$%", new String[] { "TABLE", "BASE TABLE" }))
		{
			while (rs.next())
			{
				String tName = rs.getString("TABLE_NAME");
				if (tName != null && tName.equalsIgnoreCase(candidateTable))
					return loadDccMap(conn, tName);
			}
		}
		catch (Exception ignored) {}

		return Collections.emptyMap();
	}

	/**
	 * Safety net for top-N returned statements: if any row still has an unresolved 32/40/64-char
	 * digest hash as its SQL text (or empty SQL text on ASE Statement Cache where MonDdlStorage /
	 * MonSqlCapSQLText holds it), look it up across any *$dcc$* table or MonDdlStorage.
	 */
	private static void resolveAnyRemainingSqlHashes(List<DayConnection> dayConns, List<StatementAgg> topList)
	{
		List<StatementAgg> needsLookup = new ArrayList<>();
		for (StatementAgg sa : topList)
		{
			if (sa.sqlText.isEmpty() || isLikelyRawDigestHash(sa.sqlText))
				needsLookup.add(sa);
		}
		if (needsLookup.isEmpty())
			return;

		for (int i = dayConns.size() - 1; i >= 0 && !needsLookup.isEmpty(); i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null) continue;

			// 1. Check all *$dcc$* tables for matching hashId
			List<String> dccTables = new ArrayList<>();
			try (ResultSet rs = conn.getMetaData().getTables(null, null, "%$dcc$%", new String[] { "TABLE", "BASE TABLE" }))
			{
				while (rs.next())
				{
					String t = rs.getString("TABLE_NAME");
					if (t != null) dccTables.add(t);
				}
			}
			catch (Exception ignored) {}

			for (StatementAgg sa : needsLookup)
			{
				if (isLikelyRawDigestHash(sa.sqlText))
				{
					String targetHash = sa.sqlText.trim();
					for (String dccTab : dccTables)
					{
						String q = conn.quotifySqlString("SELECT [colVal] FROM [" + dccTab + "] WHERE [hashId] = ?");
						try (PreparedStatement ps = conn.prepareStatement(q))
						{
							ps.setString(1, targetHash);
							try (ResultSet rs = ps.executeQuery())
							{
								if (rs.next())
								{
									String resolved = readClobOrString(rs, 1);
									if (StringUtil.hasValue(resolved) && !isLikelyRawDigestHash(resolved))
									{
										sa.sqlText = truncate(resolved, SQL_FULL_MAX_LEN);
										break;
									}
								}
							}
						}
						catch (Exception ignored) {}
					}
				}

				// 2. If still empty/unresolved and MonDdlStorage has objectText for planHandle/objectName (ASE *ss...)
				if ((sa.sqlText.isEmpty() || isLikelyRawDigestHash(sa.sqlText))
						&& StringUtil.hasValue(sa.objectName)
						&& hasTable(conn, "MonDdlStorage"))
				{
					String q = conn.quotifySqlString(
							"SELECT [objectText], [extraInfoText] FROM [MonDdlStorage]"
							+ " WHERE LOWER([dbname]) = LOWER(?) AND LOWER([objectName]) = LOWER(?) LIMIT 1");
					try (PreparedStatement ps = conn.prepareStatement(q))
					{
						ps.setString(1, PersistentCounterHandler.STATEMENT_CACHE_NAME);
						ps.setString(2, sa.objectName);
						try (ResultSet rs = ps.executeQuery())
						{
							if (rs.next())
							{
								String objTxt = readClobOrString(rs, 1);
								String extTxt = readClobOrString(rs, 2);
								String xmlSql = XmlPlanAseUtils.getSqlStatement(extTxt);
								if (StringUtil.hasValue(xmlSql) && !isLikelyRawDigestHash(xmlSql))
									sa.sqlText = truncate(xmlSql, SQL_FULL_MAX_LEN);
								else if (StringUtil.hasValue(objTxt) && !isLikelyRawDigestHash(objTxt))
									sa.sqlText = truncate(objTxt, SQL_FULL_MAX_LEN);
							}
						}
					}
					catch (Exception ignored) {}
				}
			}
			needsLookup.removeIf(sa -> !sa.sqlText.isEmpty() && !isLikelyRawDigestHash(sa.sqlText));
		}
	}

	private static Map<String, String> loadDccMap(DbxConnection conn, String dccTableName)
	{
		Map<String, String> map = new HashMap<>();
		if (!hasTable(conn, dccTableName))
			return map;
		String sql = conn.quotifySqlString("SELECT [hashId], [colVal] FROM [" + dccTableName + "]");
		try (PreparedStatement ps = conn.prepareStatement(sql);
		     ResultSet rs = ps.executeQuery())
		{
			while (rs.next())
			{
				String h = rs.getString(1);
				String v = readClobOrString(rs, 2);
				if (h != null)
					map.put(h, v);
			}
		}
		catch (Exception ex)
		{
			_logger.debug("TopSqlServlet.loadDccMap failed on [" + dccTableName + "]: " + ex.getMessage());
		}
		return map;
	}

	private static String resolveDccOrPlain(
			ColIndex idx,
			ResultSet rs,
			String dccColLower,
			String plainColLower,
			Map<String, String> dccMap)
	throws SQLException, IOException
	{
		if (idx.hasCol(dccColLower))
		{
			String hashOrVal = idx.getString(rs, dccColLower);
			if (hashOrVal == null)
				return "";
			String resolved = dccMap.get(hashOrVal);
			return resolved != null ? resolved : hashOrVal;
		}
		return nullToEmpty(idx.getString(rs, plainColLower));
	}

	private static String readClobOrString(ResultSet rs, int col)
	throws SQLException, IOException
	{
		Object obj = rs.getObject(col);
		if (obj == null)
			return "";
		if (obj instanceof Clob)
		{
			Clob clob = (Clob) obj;
			try
			{
				int len = (int) Math.min(clob.length(), 262_144L);
				char[] buf = new char[len];
				try (Reader r = clob.getCharacterStream())
				{
					int read = r.read(buf);
					return read > 0 ? new String(buf, 0, read) : "";
				}
			}
			finally
			{
				try { clob.free(); } catch (Exception ignored) {}
			}
		}
		if (obj instanceof byte[])
			return bytesToHex((byte[]) obj);
		return obj.toString();
	}

	/** Case-insensitive ResultSet column index helper. */
	private static class ColIndex
	{
		private final Map<String, Integer> map = new HashMap<>();

		ColIndex(ResultSetMetaData md) throws SQLException
		{
			int n = md.getColumnCount();
			for (int i = 1; i <= n; i++)
			{
				String lbl = md.getColumnLabel(i);
				if (lbl != null)
					map.putIfAbsent(lbl.toLowerCase(Locale.ROOT), i);
				String nm = md.getColumnName(i);
				if (nm != null)
					map.putIfAbsent(nm.toLowerCase(Locale.ROOT), i);
			}
		}

		boolean hasCol(String name)
		{
			return name != null && map.containsKey(name.toLowerCase(Locale.ROOT));
		}

		Object getObject(ResultSet rs, String name) throws SQLException
		{
			Integer pos = map.get(name.toLowerCase(Locale.ROOT));
			return pos == null ? null : rs.getObject(pos);
		}

		long getLong(ResultSet rs, String name) throws SQLException
		{
			Integer pos = map.get(name.toLowerCase(Locale.ROOT));
			if (pos == null) return 0L;
			Object o = rs.getObject(pos);
			if (o instanceof Number) return ((Number) o).longValue();
			if (o == null) return 0L;
			try { return Long.parseLong(o.toString().trim()); } catch (NumberFormatException ex) { return 0L; }
		}

		double getDouble(ResultSet rs, String name) throws SQLException
		{
			Integer pos = map.get(name.toLowerCase(Locale.ROOT));
			if (pos == null) return 0d;
			Object o = rs.getObject(pos);
			if (o instanceof Number) return ((Number) o).doubleValue();
			if (o == null) return 0d;
			try { return Double.parseDouble(o.toString().trim()); } catch (NumberFormatException ex) { return 0d; }
		}

		Timestamp getTimestamp(ResultSet rs, String name) throws SQLException
		{
			Integer pos = map.get(name.toLowerCase(Locale.ROOT));
			return pos == null ? null : rs.getTimestamp(pos);
		}

		String getString(ResultSet rs, String name) throws SQLException, IOException
		{
			Integer pos = map.get(name.toLowerCase(Locale.ROOT));
			return pos == null ? null : readClobOrString(rs, pos);
		}

		String getHexOrString(ResultSet rs, String name) throws SQLException, IOException
		{
			Integer pos = map.get(name.toLowerCase(Locale.ROOT));
			if (pos == null) return null;
			Object o = rs.getObject(pos);
			if (o == null) return null;
			if (o instanceof byte[]) return bytesToHex((byte[]) o);
			if (o instanceof Clob)   return readClobOrString(rs, pos);
			return o.toString();
		}
	}

	private static String bytesToHex(byte[] bytes)
	{
		if (bytes == null) return "";
		StringBuilder sb = new StringBuilder(2 + bytes.length * 2);
		sb.append("0x");
		for (byte b : bytes)
			sb.append(String.format("%02x", b));
		return sb.toString();
	}

	private static String nullToEmpty(String s)
	{
		return s == null ? "" : s.trim();
	}

	private static String truncate(String s, int maxLen)
	{
		if (s == null) return "";
		return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
	}

	private static double round1(double v)
	{
		return Math.round(v * 10.0) / 10.0;
	}

	private static double round2(double v)
	{
		return Math.round(v * 100.0) / 100.0;
	}

	private static Map<String, Object> errMap(String code, String message)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("error",   code);
		m.put("message", message != null ? message : "");
		return m;
	}
}

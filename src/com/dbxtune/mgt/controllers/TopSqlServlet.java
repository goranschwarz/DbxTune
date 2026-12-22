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
import java.io.StringReader;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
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
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import org.apache.commons.text.StringEscapeUtils;

import com.dbxtune.Version;
import com.dbxtune.cache.XmlPlanAseUtils;
import com.dbxtune.cache.ExecPlanCachePostgres;
import com.dbxtune.cloud.CloudQueryPlan;
import com.dbxtune.cloud.CloudQueryPlanProvider;
import com.dbxtune.central.controllers.Helper;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.pcs.PersistWriterJdbc;
import com.dbxtune.pcs.RecordingFileSet;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.pcs.report.content.ase.AseAbstract;
import com.dbxtune.pcs.report.content.db2.Db2Abstract;
import com.dbxtune.pcs.report.content.mysql.MySqlAbstract;
import com.dbxtune.pcs.report.content.oracle.OracleAbstract;
import com.dbxtune.pcs.report.content.postgres.PostgresAbstract;
import com.dbxtune.pcs.report.content.postgres.PostgresErrorLogBgParser;
import com.dbxtune.pcs.report.content.sqlserver.SqlServerAbstract;
import com.dbxtune.pcs.report.content.sqlserver.SqlServerLiteralSql;
import com.dbxtune.sql.SqlParserUtils;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.showplan.postgres.PgPlanShape;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.pcs.report.content.NPlusOneParent;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;
import com.dbxtune.CounterController;
import com.dbxtune.config.dbms.DbmsConfigManager;
import com.dbxtune.config.dbms.IDbmsConfigEntry;
import com.dbxtune.config.dict.MonWaitEventIdDictionary;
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
 *   <li>{@code chatty}           - cheap statements that run very often, with their N+1 parent (CmChattyStatements, as the DSR)</li>
 * </ul>
 */
public class TopSqlServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(level = Level.ADVANCED, desc = "Top SQL Explorer, Postgres Statement Inspector: how many 'Sample SQL Text' entries (real executions of the statement, "
			+ "from the auto_explain plans' Query Text or CmActiveStatements) are returned, newest first. 0 = none (the section is not shown).")
	public static final String PROPKEY_sampleSqlMax = "TopSqlServlet.sampleSql.max";
	public static final int    DEFAULT_sampleSqlMax = 3;

	@PropDoc(level = Level.ADVANCED, desc = "Top SQL Explorer, SQL Server Plan Cache and Query Store: how many literal SQL variants (the other texts of the statement's query_hash, "
			+ "as CmExecQueryStats or the Query Store recorded them, most executions first) the 'Sample SQL Text' also shows. 0 = none.")
	public static final String PROPKEY_sampleSqlVariantsMax = "TopSqlServlet.sampleSql.variants.max";
	public static final int    DEFAULT_sampleSqlVariantsMax = 50;

	private static final int DEFAULT_TOP_N       = 50;
	private static final int MAX_TOP_N           = 500;
	private static final int SQL_PREVIEW_MAX_LEN = 400;
	private static final int SQL_FULL_MAX_LEN    = 16384;
	private static final int MAX_PLANS_PER_STMT  = 10;
	private static final int MAX_ASE_EXECUTIONS  = 500; // ASE SQL Capture: executions sent for the Inspector's Plan Samples chart (more = it uses the buckets)

	public static final List<String> ALL_ANGLES = Collections.unmodifiableList(Arrays.asList(
			"share", "elapsed", "cpu", "wait", "lio", "pio", "write", "sort", "compile", "execs",
			"regressed", "new", "planchange"   // regressed/new: need a compare period; planchange: a table that records a plan id
	));

	/** The summed measures of the GROUP BY queries, in this order (column [m_&lt;name&gt;]); the M_ constants are the index */
	private static final String[] MEASURES = { "execs", "elapsed", "cpu", "wait", "lio", "pio", "write", "sort", "compCnt", "compMs", "rows" };
	private static final int M_EXECS = 0, M_ELAPSED = 1, M_CPU = 2, M_WAIT = 3, M_LIO = 4, M_PIO = 5, M_WRITE = 6, M_SORT = 7, M_COMPCNT = 8, M_COMPMS = 9, M_ROWS = 10;

	/** The angles that each need a measure: an angle whose measure is not recorded is left out of 'supportedAngles' */
	private static final String[][] ANGLE_MEASURE = {
		{ "elapsed", "elapsed" }, { "cpu", "cpu" }, { "wait", "wait" }, { "lio", "lio" }, { "pio", "pio" },
		{ "write", "write" }, { "sort", "sort" }, { "compile", "compCnt" }, { "execs", "execs" } };

	/** 'regressed': at least this much slower per execution than in the compare period (smaller changes are noise) */
	private static final double MIN_REGRESSED_X = 1.2;

	/** Query timeout (seconds) for the queries on the recording database */
	private static final int QUERY_TIMEOUT_SEC = 120;

	/** A period longer than this needs 'confirmLong=true' (the page asks first) */
	private static final long CONFIRM_LONG_MS = 7L * 86400_000L + 3600_000L;

	/** One Top SQL request at a time on a collector (the queries read the whole period of the recording) */
	static final java.util.concurrent.Semaphore BUSY = new java.util.concurrent.Semaphore(1);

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
		public String    owner         = "";        // action 'objectSource': the object's schema/owner (preferred, not required)
		public String    sqlTextHint   = "";
		public boolean   allAvailable  = false;
		public boolean   confirmLong   = false;  // a period over 7 days is only read when the page confirmed it
		public boolean   excludeOwnSql = false;  // true: leave out DbxTune's own monitoring SQL (see ownSqlCond); shown by default: what the tool itself does on the server
		public String    compare          = "none"; // none | 1d | 7d | custom: the period to compare with (the same window 1 or 7 days back, or cmpStartTime[/cmpEndTime])
		public Timestamp cmpStartTs;                // null = no compare period
		public Timestamp cmpEndTs;
		public boolean   cmpCustomAutoEnd = false;  // true when compare=custom omitted cmpEndTime -> cmpEndTs = cmpStartTs + (endTs - startTs)
		public long      minExecsCmp      = 10L;    // 'regressed': at least this many executions in both periods (else it is noise)
		public boolean   groupVariants    = true;   // SQL Server Query Store: one row per query_hash (literal SQL variants together), false = one row per query_id
		public String    queryIds         = "";     // SQL Server Query Store detail of a query_hash group: its query_ids (comma separated)
		public String    traceId          = "";     // action=cloudPlanSample: the GCP Query Insights sample (Cloud Trace id)
		public List<String> users         = new ArrayList<>(); // only these users (the source's user column, see DaySql.userExpr): their figures only
		public List<String> excludeUsers  = new ArrayList<>(); // not these users (a row without a user is kept)
		public List<String> databases        = new ArrayList<>(); // the list actions (topSql, chatty): only these databases (a row without a database is left out); 'dbname' is added here
		public List<String> excludeDatabases = new ArrayList<>(); // the list actions: not these databases (a row without a database is kept)
		public List<FigureCond> conds     = new ArrayList<>(); // 'cond': figure conditions on the period's totals ("avg.elapsed>500"), all must hold
		public List<String> condErrors    = new ArrayList<>(); // the 'cond' entries that could not be parsed

		/** The same request for another window (the compare period): no search, so all its statements are aggregated */
		TopSqlRequest copyForWindow(Timestamp start, Timestamp end)
		{
			TopSqlRequest c = new TopSqlRequest();
			c.action        = action;
			c.startTs       = start;
			c.endTs         = end;
			c.dbname        = dbname;
			c.source        = source;
			c.newRowsMode   = newRowsMode;
			c.excludeOwnSql = excludeOwnSql;
			c.groupVariants = groupVariants;
			c.users         = users;
			c.excludeUsers  = excludeUsers;
			c.databases        = databases;
			c.excludeDatabases = excludeDatabases;
			c.includeActive = false;
			return c;
		}

		/** The list actions' database filter: false when 'databases' is set and does not have it, or 'excludeDatabases' has it (case insensitive) */
		boolean dbPasses(String db)
		{
			if (!databases.isEmpty() && (db == null || databases.stream().noneMatch(x -> x.equalsIgnoreCase(db))))
				return false;
			if (db != null && excludeDatabases.stream().anyMatch(x -> x.equalsIgnoreCase(db)))
				return false;
			return true;
		}
	}

	/**
	 * One figure condition of the 'cond' parameter: "&lt;total|avg&gt;.&lt;metric&gt;&lt;'&gt;'|'&lt;'&gt;&lt;value&gt;", for example "avg.elapsed&gt;500".
	 * The metric is an angle id (elapsed cpu wait lio pio write sort compile execs) or rows; the value is in the stored unit (ms, pages, counts).
	 */
	static class FigureCond
	{
		static final List<String> METRICS = Arrays.asList("elapsed", "cpu", "wait", "lio", "pio", "write", "sort", "compile", "execs", "rows");

		final boolean avg;     // false: the period's total, true: per execution
		final String  metric;
		final boolean gt;      // true: '>', false: '<'
		final double  value;

		FigureCond(boolean avg, String metric, boolean gt, double value)
		{
			this.avg    = avg;
			this.metric = metric;
			this.gt     = gt;
			this.value  = value;
		}

		/** null when the text is not a condition */
		static FigureCond parse(String text)
		{
			String t = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
			int op = Math.max(t.indexOf('>'), t.indexOf('<'));
			int dot = t.indexOf('.');
			if (op <= 0 || dot <= 0 || dot > op)
				return null;
			String agg    = t.substring(0, dot);
			String metric = t.substring(dot + 1, op).trim();
			if (! ("total".equals(agg) || "avg".equals(agg)) || ! METRICS.contains(metric))
				return null;
			if ("avg".equals(agg) && ("execs".equals(metric) || "rows".equals(metric)))
				return null; // one value only: the total
			try
			{
				double v = Double.parseDouble(t.substring(op + 1).trim());
				if (Double.isNaN(v) || Double.isInfinite(v))
					return null;
				return new FigureCond("avg".equals(agg), metric, t.charAt(op) == '>', v);
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}

		@Override
		public String toString()
		{
			return (avg ? "avg." : "total.") + metric + (gt ? ">" : "<") + (value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value));
		}

		/** True when the statement passes */
		boolean test(StatementAgg sa)
		{
			double v;
			switch (metric)
			{
				case "elapsed": v = sa.elapsedMs;    break;
				case "cpu":     v = sa.cpuMs;        break;
				case "wait":    v = sa.waitMs;       break;
				case "lio":     v = sa.lio;          break;
				case "pio":     v = sa.pio;          break;
				case "write":   v = sa.writes;       break;
				case "sort":    v = sa.sortSpill;    break;
				case "compile": v = sa.compileCount; break;
				case "execs":   v = sa.execs;        break;
				default:        v = sa.rows;         break;
			}
			if (avg)
				v = v / Math.max(1.0, (double) sa.execs);
			return gt ? v > value : v < value;
		}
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
		boolean compiledInWindow;
		final Map<Integer, Long>   bucketExecs  = new HashMap<>();
		final Map<Integer, Double> bucketElapMs = new HashMap<>();
		final Map<Integer, Double> bucketCpuMs  = new HashMap<>(); // the Inspector's Plan Samples chart
		final Map<Integer, Long>   bucketLio    = new HashMap<>();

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

	/** Per-wait-category breakdown inside a logical statement (SQL Server QS, Oracle, Db2, ASE, Postgres I/O). */
	private static class WaitCatAgg
	{
		String  category;
		String  waitClass      = "";
		int     waitCategoryId = -1;
		boolean isParallel;
		String  description;  // HTML tooltip text for the Wait Statistics table (our own static texts)
		double  totalWaitMs;
		double  maxWaitMs;
		long    waitCount;
		final Map<Integer, Double> bucketWaitMs = new HashMap<>();

		void add(double ms, double maxMs, long count, int bucketIdx)
		{
			if (ms > 0d)
			{
				totalWaitMs += ms;
				if (bucketIdx >= 0)
					bucketWaitMs.merge(bucketIdx, ms, Double::sum);
			}
			if (maxMs > maxWaitMs)
				maxWaitMs = maxMs;
			if (count > 0L)
				waitCount += count;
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
		boolean searchHit;          // the SQL text matched 'search' (checked in the GROUP BY query, the text itself is only read for the top N)
		Object  rawKey;             // the key value as stored in the table (byte[] for SQL Server query_hash), bound in the top N queries
		String  topPlanId   = "";   // a plan id of the statement (from the totals query), for the statement's planHandle
		String  textHash    = "";   // the $dcc$ hash of the SQL text (the text is read for the top N only)
		String  sampleHash  = "";   // the $dcc$ hash of the sample text (MySQL query sample, ASE normalized text)
		long    variantCount;       // SQL Server: distinct texts (sql_handle / query_id) of this query_hash, i.e. literal SQL variants (0 = not counted)
		final Set<String> variantIds = new LinkedHashSet<>(); // SQL Server Query Store, grouped by query_hash: the query_ids of the group
		final Set<String>          compileKeys           = new HashSet<>();       // SQL Server: the plan_handle#plan_generation_num seen in the period
		final Map<String, Integer> compileKeyFirstBucket = new LinkedHashMap<>(); // SQL Server: earliest bucket each plan_handle#pgn was seen in
		final Set<Integer>         newRowBuckets         = new HashSet<>();       // buckets where a newly-compiled diff row (k_new > 0) appeared
		int     lastBucketIdx = -1;

		final Set<String>                      seenCompileKeys = new HashSet<>();
		final Map<String, PlanAgg>             planMap         = new LinkedHashMap<>();
		int                                    storedPlanCount = 0; // ASE: cached <plan> count found in MonDdlStorage for top-N rows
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
		final Map<Integer, Long>               bucketRows      = new HashMap<>();
		final Map<String, Double>              extraSums       = new LinkedHashMap<>();
		final Map<String, Map<Integer,Double>> extraBuckets    = new LinkedHashMap<>();
		final Map<String, String>              extraStrings    = new LinkedHashMap<>();
		final Map<String, WaitCatAgg>          waitCategories  = new LinkedHashMap<>();
		String waitStatsSource = "";
		String waitStatsNote   = "";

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

			if (StringUtil.hasValue(planIdVal) && !"0".equals(planIdVal) && !"-1".equals(planIdVal) && !"0x0000000000000000".equalsIgnoreCase(planIdVal))
			{
				PlanAgg pa = planMap.computeIfAbsent(planIdVal, k -> {
					PlanAgg x = new PlanAgg();
					x.planId = k;
					return x;
				});
				pa.add(ex, elap, cpu, l, p, tsMs, planHandleVal);
				if (isNewComp)
					pa.compiledInWindow = true;
				if (bucketIdx >= 0)
				{
					if (ex   > 0L) pa.bucketExecs .merge(bucketIdx, ex,   Long::sum);
					if (elap > 0d) pa.bucketElapMs.merge(bucketIdx, elap, Double::sum);
					if (cpu  > 0d) pa.bucketCpuMs .merge(bucketIdx, cpu,  Double::sum);
					if (l    > 0L) pa.bucketLio   .merge(bucketIdx, l,    Long::sum);
				}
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
				if (rw      > 0L) bucketRows   .merge(bucketIdx, rw,      Long::sum);
			}
		}

		/** Totals of one GROUP BY row (one day file), values in the order of {@link #MEASURES} */
		void addTotals(double[] v, long samples, long firstMs, long lastMs)
		{
			sampleCount  += samples;
			if (firstMs > 0 && firstMs < firstSeenMs) firstSeenMs = firstMs;
			if (lastMs  > 0 && lastMs  > lastSeenMs)  lastSeenMs  = lastMs;
			execs        += Math.max(0L, Math.round(v[M_EXECS]));
			elapsedMs    += Math.max(0d, v[M_ELAPSED]);
			cpuMs        += Math.max(0d, v[M_CPU]);
			waitMs       += Math.max(0d, v[M_WAIT]);
			lio          += Math.max(0L, Math.round(v[M_LIO]));
			pio          += Math.max(0L, Math.round(v[M_PIO]));
			writes       += Math.max(0L, Math.round(v[M_WRITE]));
			sortSpill    += Math.max(0d, v[M_SORT]);
			compileCount += Math.max(0L, Math.round(v[M_COMPCNT]));
			compileMs    += Math.max(0d, v[M_COMPMS]);
			rows         += Math.max(0L, Math.round(v[M_ROWS]));
		}

		/** One (plan, bucket) row of the top N query: the sparklines and the per-plan list (the totals are already added) */
		void addBucket(int b, String planIdVal, String planHandleVal, double[] v, long firstMs, long lastMs, boolean planCompiledInWin)
		{
			long   ex   = Math.max(0L, Math.round(v[M_EXECS]));
			double elap = Math.max(0d, v[M_ELAPSED]);
			double cpu  = Math.max(0d, v[M_CPU]);
			long   l    = Math.max(0L, Math.round(v[M_LIO]));
			long   p    = Math.max(0L, Math.round(v[M_PIO]));

			if (elap               > 0d) bucketElapMs .merge(b, elap,                         Double::sum);
			if (cpu                > 0d) bucketCpuMs  .merge(b, cpu,                          Double::sum);
			if (v[M_WAIT]          > 0d) bucketWaitMs .merge(b, v[M_WAIT],                    Double::sum);
			if (ex                 > 0L) bucketExecs  .merge(b, ex,                           Long::sum);
			if (l                  > 0L) bucketLio    .merge(b, l,                            Long::sum);
			if (p                  > 0L) bucketPio    .merge(b, p,                            Long::sum);
			if (v[M_WRITE]         > 0d) bucketWrites .merge(b, Math.round(v[M_WRITE]),       Long::sum);
			if (v[M_SORT]          > 0d) bucketSort   .merge(b, v[M_SORT],                    Double::sum);
			if (v[M_COMPCNT]       > 0d) bucketCompCnt.merge(b, Math.round(v[M_COMPCNT]),     Long::sum);
			if (v[M_COMPMS]        > 0d) bucketCompMs .merge(b, v[M_COMPMS],                  Double::sum);
			if (v[M_ROWS]          > 0d) bucketRows   .merge(b, Math.round(v[M_ROWS]),        Long::sum);

			if (StringUtil.hasValue(planIdVal) && !"0".equals(planIdVal) && !"-1".equals(planIdVal) && !"0x0000000000000000".equalsIgnoreCase(planIdVal))
			{
				PlanAgg pa = planMap.computeIfAbsent(planIdVal, k -> {
					PlanAgg x = new PlanAgg();
					x.planId = k;
					return x;
				});
				pa.add(ex, elap, cpu, l, p, firstMs, planHandleVal);
				if (lastMs > pa.lastSeenMs)
					pa.lastSeenMs = lastMs;
				if (planCompiledInWin)
					pa.compiledInWindow = true;
				pa.bucketExecs .merge(b, ex,   Long::sum);
				pa.bucketElapMs.merge(b, elap, Double::sum);
				if (cpu > 0d) pa.bucketCpuMs.merge(b, cpu, Double::sum);
				if (l   > 0L) pa.bucketLio  .merge(b, l,   Long::sum);
			}
		}

		StatementAgg cmp;                                            // the same statement in the compare period, null = not there (or no compare period)
		final List<Map<String, Object>> planChanges = new ArrayList<>(); // computePlanChanges()
		double planChangeScore = Double.NEGATIVE_INFINITY;           // the worst change: (avg after - avg before) * executions after

		double avgElapsedMs()
		{
			return elapsedMs / Math.max(1.0, (double) execs);
		}

		/** (avg now - avg then) * executions now: the time this period spent more than it would have at the compare period's speed */
		double extraTimeMs()
		{
			return cmp == null ? 0d : (avgElapsedMs() - cmp.avgElapsedMs()) * execs;
		}

		/**
		 * A plan first seen after another plan of the statement already ran: only treated as a plan change
		 * when either the new plan was compiled inside the window or the previous plan stopped executing
		 * (avoids flagging long-lived coexisting cached child cursors / SET-option plans as a mid-window flip).
		 */
		void computePlanChanges(long bucketMs)
		{
			planChanges.clear();
			planChangeScore = Double.NEGATIVE_INFINITY;
			if (planMap.size() < 2)
				return;
			List<PlanAgg> byFirst = new ArrayList<>(planMap.values());
			byFirst.removeIf(pa -> pa.firstSeenMs == Long.MAX_VALUE);
			byFirst.sort(Comparator.comparingLong(pa -> pa.firstSeenMs));
			for (int i = 1; i < byFirst.size(); i++)
			{
				PlanAgg from = byFirst.get(i - 1);
				PlanAgg to   = byFirst.get(i);
				if (to.firstSeenMs <= firstSeenMs) // there from the start of the period: not a change we saw
					continue;
				boolean prevStopped = from.lastSeenMs <= (to.firstSeenMs + Math.max(60_000L, bucketMs));
				if (!to.compiledInWindow && !prevStopped)
					continue;
				double avgBefore = from.elapsedMs / Math.max(1.0, (double) from.execs);
				double avgAfter  = to  .elapsedMs / Math.max(1.0, (double) to  .execs);
				double score     = (avgAfter - avgBefore) * to.execs;
				int    firstB    = to.bucketExecs.isEmpty() ? -1 : Collections.min(to.bucketExecs.keySet());

				Map<String, Object> c = new LinkedHashMap<>();
				c.put("epochMs",     to.firstSeenMs);
				c.put("bucketIdx",   firstB);
				c.put("fromPlan",    from.planId);
				c.put("toPlan",      to.planId);
				c.put("avgBeforeMs", round2(avgBefore));
				c.put("avgAfterMs",  round2(avgAfter));
				c.put("execsAfter",  to.execs);
				c.put("slower",      avgAfter > avgBefore * 1.2);
				planChanges.add(c);
				planChangeScore = Math.max(planChangeScore, score);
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

		/** @return the wait row (null if nothing was added) */
		WaitCatAgg addWaitCategory(String category, String waitClass, int catId, boolean isParallel, double ms, double maxMs, long count, int bucketIdx)
		{
			if (StringUtil.isNullOrBlank(category) || (ms <= 0d && count <= 0L))
				return null;
			String key = category.trim();
			WaitCatAgg w = waitCategories.computeIfAbsent(key, k -> {
				WaitCatAgg x = new WaitCatAgg();
				x.category       = k;
				x.waitClass      = waitClass != null ? waitClass : "";
				x.waitCategoryId = catId;
				x.isParallel     = isParallel;
				return x;
			});
			if (StringUtil.isNullOrBlank(w.waitClass) && StringUtil.hasValue(waitClass))
				w.waitClass = waitClass;
			if (isParallel)
				w.isParallel = true;
			w.add(ms, maxMs, count, bucketIdx);
			return w;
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
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (req.getCharacterEncoding() == null)
			req.setCharacterEncoding("UTF-8");
		doGet(req, resp);
	}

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

		// GCP Query Insights samples of one statement: a Cloud API call, nothing read from the recording
		if ("cloudPlans".equalsIgnoreCase(params.action))
		{
			om.writeValue(out, executeCloudPlans(ExecPlanCachePostgres.resolveDefaultCloudProvider(), params.statementId, params.sqlTextHint, params.dbname, params.startTs, params.endTs));
			out.flush();
			return;
		}

		// One GCP Query Insights sample (by its trace id) with its own plan text: the Plan Samples chart's clicked dot
		if ("cloudPlanSample".equalsIgnoreCase(params.action))
		{
			om.writeValue(out, executeCloudPlanSample(ExecPlanCachePostgres.resolveDefaultCloudProvider(), params.statementId, params.sqlTextHint, params.dbname, params.startTs, params.endTs, params.traceId));
			out.flush();
			return;
		}

		// Single-statement 'detail', 'sampleSql' and 'objectSource' lookups read one statement and do not contend for the full-period scan lock
		if ("detail".equalsIgnoreCase(params.action) || "sampleSql".equalsIgnoreCase(params.action) || "objectSource".equalsIgnoreCase(params.action))
		{
			doGetAcquired(req, resp, om, out, params);
			return;
		}

		// One scan request at a time on this collector (the queries read the whole period of the recording)
		boolean acquired = false;
		try { acquired = BUSY.tryAcquire(3, java.util.concurrent.TimeUnit.SECONDS); }
		catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
		if ( ! acquired )
		{
			resp.setStatus(429);
			om.writeValue(out, errMap("busy", "Another Top SQL request is running on this collector. Try again in a moment."));
			out.flush();
			return;
		}
		try
		{
			doGetAcquired(req, resp, om, out, params);
		}
		finally
		{
			BUSY.release();
		}
	}

	private void doGetAcquired(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, PrintWriter out, TopSqlRequest params)
	throws IOException
	{

		// The live recording, or the recording opened in the GUI (offline)
		RecordingFileSet writer = RecordingFileSet.getActive();
		if (writer == null)
		{
			resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
			om.writeValue(out, errMap("no-pcs", "No recording: the collector does not record (PersistentCounterHandler/PersistWriterJdbc is not running)."));
			out.flush();
			return;
		}

		if (params.allAvailable)
			applyAllAvailableBounds(params, writer);

		// A long period reads a lot of the recording: only when the page confirmed it (the 'detail' and 'sampleSql' actions read one statement)
		if ( ! "detail".equalsIgnoreCase(params.action) && ! "sampleSql".equalsIgnoreCase(params.action) && ! "objectSource".equalsIgnoreCase(params.action) && ! params.confirmLong && (params.endTs.getTime() - params.startTs.getTime()) > CONFIRM_LONG_MS)
		{
			resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
			om.writeValue(out, errMap("confirm-long", "The period is longer than 7 days, it may take a while to read. Send 'confirmLong=true' to read it."));
			out.flush();
			return;
		}

		doGetLocked(req, resp, om, out, params, writer);
	}

	private void doGetLocked(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, PrintWriter out, TopSqlRequest params, RecordingFileSet writer)
	throws IOException
	{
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
			else if ("sampleSql".equalsIgnoreCase(params.action))
				payload = executeSampleSql(dayRes.dayConns, appName, params);
			else if ("objectSource".equalsIgnoreCase(params.action))
			{
				// The period's days, and the live recording (where a requested DDL lookup is stored), newest last
				List<DayConnection> conns = new ArrayList<>(dayRes.dayConns);
				DbxConnection liveConn = writer.getStorageConnection();
				if (liveConn != null && conns.stream().noneMatch(dc -> dc.live || dc.conn == liveConn))
					conns.add(new DayConnection("live", liveConn, true));
				payload = executeObjectSource(conns, params);
			}
			else if ("chatty".equalsIgnoreCase(params.action))
				payload = executeChatty(dayRes, appName, params);
			else
				payload = executeTopSql(dayRes, params.cmpStartTs == null ? null : resolveDayResolution(params.cmpStartTs, params.cmpEndTs, writer), appName, params);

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
		r.owner         = Helper.getParameter(req, "owner",         "").trim();
		r.sqlTextHint   = Helper.getParameter(req, "sqlText",       "").trim();
		r.includeActive = !"false".equalsIgnoreCase(Helper.getParameter(req, "includeActive", "true").trim());
		r.confirmLong   =  "true" .equalsIgnoreCase(Helper.getParameter(req, "confirmLong",   "false").trim());
		r.excludeOwnSql =  "true" .equalsIgnoreCase(Helper.getParameter(req, "excludeOwnSql", "false").trim());
		r.groupVariants = !"false".equalsIgnoreCase(Helper.getParameter(req, "groupVariants", "true").trim());
		r.queryIds      = Helper.getParameter(req, "queryIds",      "").trim();
		r.traceId       = Helper.getParameter(req, "traceId",       "").trim();
		r.users         = StringUtil.parseCommaStrToList(Helper.getParameter(req, "users",        ""), true);
		r.excludeUsers  = StringUtil.parseCommaStrToList(Helper.getParameter(req, "excludeUsers", ""), true);
		r.databases        = StringUtil.parseCommaStrToList(Helper.getParameter(req, "databases",        ""), true);
		r.excludeDatabases = StringUtil.parseCommaStrToList(Helper.getParameter(req, "excludeDatabases", ""), true);
		for (String c : StringUtil.parseCommaStrToList(Helper.getParameter(req, "cond", ""), true))
		{
			FigureCond fc = FigureCond.parse(c);
			if (fc != null)
				r.conds.add(fc);
			else
				r.condErrors.add(c);
		}

		if ("ALL".equalsIgnoreCase(r.dbname))
			r.dbname = "";
		// The list actions: 'dbname' (old links, MCP) = only that database. The detail actions: it is the statement's own database
		boolean detailAction = "detail".equalsIgnoreCase(r.action) || "sampleSql".equalsIgnoreCase(r.action) || "objectSource".equalsIgnoreCase(r.action) || "cloudPlans".equalsIgnoreCase(r.action) || "cloudPlanSample".equalsIgnoreCase(r.action);
		if (!detailAction && StringUtil.hasValue(r.dbname) && r.databases.stream().noneMatch(x -> x.equalsIgnoreCase(r.dbname)))
			r.databases.add(r.dbname);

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

		// The compare period: the same window 1 or 7 days back, or a custom date/time (defaulting to the same duration as the current period)
		r.compare = Helper.getParameter(req, "compare", "none").trim().toLowerCase(Locale.ROOT);
		try { r.minExecsCmp = Math.max(1L, Long.parseLong(Helper.getParameter(req, "minExecsCmp", "10").trim())); } catch (NumberFormatException ignored) {}
		if ("1d".equals(r.compare) || "7d".equals(r.compare))
		{
			resolveCompareWindow(r);
		}
		else if ("custom".equals(r.compare))
		{
			String cs = Helper.getParameter(req, "cmpStartTime", "").trim();
			String ce = Helper.getParameter(req, "cmpEndTime",   "").trim();
			if (cs.isEmpty())
				throw new IllegalArgumentException("compare=custom needs 'cmpStartTime' (and optional 'cmpEndTime').");
			r.cmpStartTs = parseTimestampExpr(cs, r.endTs.getTime());
			if (ce.isEmpty())
			{
				r.cmpCustomAutoEnd = true;
			}
			else
			{
				r.cmpEndTs = parseTimestampExpr(ce, r.endTs.getTime());
			}
			resolveCompareWindow(r);
		}
		else
			r.compare = "none";
		return r;
	}

	/**
	 * Computes or refreshes {@code cmpStartTs}/{@code cmpEndTs} from the resolved main period
	 * ({@code startTs}/{@code endTs}). Called both from {@link #parseRequest} and after
	 * {@link #applyAllAvailableBounds} resolves {@code days=all}.
	 */
	static void resolveCompareWindow(TopSqlRequest r)
	{
		if (r == null || r.startTs == null || r.endTs == null)
			return;
		if ("1d".equals(r.compare) || "7d".equals(r.compare))
		{
			long shiftMs = ("1d".equals(r.compare) ? 1L : 7L) * 86400_000L;
			r.cmpStartTs = new Timestamp(r.startTs.getTime() - shiftMs);
			r.cmpEndTs   = new Timestamp(r.endTs  .getTime() - shiftMs);
		}
		else if ("custom".equals(r.compare) && r.cmpStartTs != null)
		{
			if (r.cmpCustomAutoEnd || r.cmpEndTs == null)
			{
				long spanMs = Math.max(60_000L, r.endTs.getTime() - r.startTs.getTime());
				r.cmpEndTs = new Timestamp(r.cmpStartTs.getTime() + spanMs);
			}
			else if (r.cmpStartTs.after(r.cmpEndTs))
			{
				Timestamp tmp = r.cmpStartTs;
				r.cmpStartTs = r.cmpEndTs;
				r.cmpEndTs   = tmp;
			}
		}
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

	static void applyAllAvailableBounds(TopSqlRequest params, RecordingFileSet writer)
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
		finally
		{
			resolveCompareWindow(params);
		}
	}

	/**
	 * Enumerates each calendar day touched by [startTs, endTs] and resolves its
	 * read-only historical or live PCS connection via CmDataServlet, tracking
	 * missing days and available recording date keys.
	 */
	static List<DayConnection> resolveDayConnections(Timestamp startTs, Timestamp endTs, RecordingFileSet writer)
	{
		return resolveDayResolution(startTs, endTs, writer).dayConns;
	}

	static DayResolution resolveDayResolution(Timestamp startTs, Timestamp endTs, RecordingFileSet writer)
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
	throws SQLException, IOException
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

	/** With a compare period: the compare period's day files (as in the request's cmpStartTs/cmpEndTs) */
	public static Map<String, Object> executeTopSql(List<DayConnection> dayConns, List<DayConnection> cmpDayConns, String appName, TopSqlRequest req)
	throws SQLException, IOException
	{
		DayResolution dr  = new DayResolution();
		DayResolution cdr = new DayResolution();
		dr .dayConns.addAll(dayConns);
		cdr.dayConns.addAll(cmpDayConns);
		for (DayConnection dc : dayConns)    dr .requestedDays.add(dc.dateKey);
		for (DayConnection dc : cmpDayConns) cdr.requestedDays.add(dc.dateKey);
		return executeTopSql(dr, cdr, appName, req);
	}

	public static Map<String, Object> executeTopSql(DayResolution dayRes, String appName, TopSqlRequest req)
	throws SQLException, IOException
	{
		return executeTopSql(dayRes, null, appName, req);
	}

	/**
	 * @param cmpDayRes the compare period's day files, null = no compare period
	 */
	public static Map<String, Object> executeTopSql(DayResolution dayRes, DayResolution cmpDayRes, String appName, TopSqlRequest req)
	throws SQLException, IOException
	{
		List<DayConnection> dayConns = dayRes.dayConns;
		SimpleDateFormat tsFmt  = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		SimpleDateFormat ymdFmt = new SimpleDateFormat("yyyy-MM-dd");
		SimpleDateFormat hmFmt  = new SimpleDateFormat("HH:mm");
		SimpleDateFormat dhmFmt = new SimpleDateFormat("MM-dd HH:mm");

		long startMs  = req.startTs.getTime();
		long endMs    = Math.max(startMs + 1000L, req.endTs.getTime());
		long spanMs   = endMs - startMs;

		VendorSpec spec = resolveVendorSpec(appName, req.source, dayConns);
		if ("querystore".equals(spec.selectedSource) && req.groupVariants)
			spec.idLabel = "query_hash"; // the literal SQL variants (query_ids) of a query_hash are one row

		// A bucket is never shorter than how often the CM samples (SQL Server's CmExecQueryStats: every 10 minutes), else the timeline is zeros with spikes
		int  sampleIntervalSec = "querystore".equals(spec.selectedSource) || spec.tableName == null ? 0 : resolveSampleIntervalSec(dayConns, spec, req);
		int  bucketSec = chooseBucketSeconds(spanMs, sampleIntervalSec);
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

		// The vendor table's SQL per day file (the columns can differ between days, after an upgrade), used again for the top N texts
		Map<DayConnection, DaySql> daySqls = new LinkedHashMap<>();
		Map<String, Long>          usersInPeriod = new HashMap<>(); // the users to choose from (userFilterSupported)
		Map<String, Long> timingsMs = new LinkedHashMap<>(); // where the time went (in the response, for the provenance line)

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
					DaySql ds = buildDaySql(spec, dc.conn, req);
					if (ds != null)
					{
						daySqls.put(dc, ds);
						long t0 = System.currentTimeMillis();
						rowsScanned = queryDay(dc.conn, ds, req, spec, alignedStartMs, bucketSec, bucketCount, timeline, stmtMap, seenDatabases, isNextDay && !markedAtDayBoundary);
						timingsMs.put("day:" + dc.dateKey, System.currentTimeMillis() - t0);
						if (ds.userExpr != null && !ds.userExpr.equals(ds.dbExpr))
						{
							long t1 = System.currentTimeMillis();
							queryDayUsers(dc.conn, ds, req, usersInPeriod);
							timingsMs.merge("users", System.currentTimeMillis() - t1, Long::sum);
						}
					}
				}
				if (dc.conn != null && StringUtil.hasValue(dc.dateKey))
					prevDateKey = dc.dateKey;
				dayInfo.put("rowsScanned", rowsScanned);
				resolvedDays.add(dayInfo);
			}
		}

		// SQL Server: keep total compileCount and per-bucket bucketCompCnt sparkline in sync without double-counting
		if ("sqlserver".equals(spec.vendorKey) && "cache".equals(spec.selectedSource))
			finalizeSqlServerCompiles(stmtMap.values());

		// MySQL: CpuTimeMs exists but is NULL before 8.0.28 (CPU timing off): then CPU is not recorded
		if ("mysql".equals(spec.vendorKey) && !stmtMap.isEmpty() && stmtMap.values().stream().allMatch(sa -> sa.cpuMs == 0d))
			spec.recordedAngles.remove("cpu");

		// Offer only the angles some day file records (an angle that is not recorded gets a note, shown as the tab's tooltip)
		if (!daySqls.isEmpty())
		{
			for (String a : new ArrayList<>(spec.supportedAngles))
			{
				if ("share".equals(a) || "regressed".equals(a) || "new".equals(a) || "planchange".equals(a) || spec.recordedAngles.contains(a))
					continue;
				spec.supportedAngles = new ArrayList<>(spec.supportedAngles);
				spec.supportedAngles.remove(a);
				spec.angleNotes.putIfAbsent(a, "Not recorded in " + spec.tableName);
			}
		}

		// The compare views need a compare period, the plan changes a recorded plan id
		List<String> sup = new ArrayList<>(spec.supportedAngles);
		sup.removeAll(Arrays.asList("regressed", "new", "planchange"));
		if (spec.planChangeSupported)
			sup.add("planchange");
		else
			spec.angleNotes.put("planchange", "ase".equals(spec.vendorKey)
					? "Statement Cache (CmStmntCacheDetails) tracks SSQLID, not PlanID; switch Source to SQL Capture (MonSqlCapStatements) to see per-PlanID plan changes"
					: "No plan id is recorded for this DBMS (" + spec.tableName + "), so plan changes cannot be seen");
		if (req.cmpStartTs != null)
		{
			sup.add("regressed");
			sup.add("new");
		}
		else
		{
			spec.angleNotes.put("regressed", "Choose a Compare period (for example: same time yesterday)");
			spec.angleNotes.put("new",       "Choose a Compare period (for example: same time yesterday)");
		}
		spec.supportedAngles = sup;

		// Optionally merge in-flight active statements from [CmActiveStatements_abs]
		int inFlightMerged = 0;
		if ((req.includeActive && !"querystore".equals(spec.selectedSource)) || "active".equals(spec.vendorKey))
		{
			inFlightMerged = mergeActiveStatements(
					dayConns, spec, req, alignedStartMs, bucketMs, bucketCount,
					timeline, stmtMap, seenDatabases);
		}

		// The compare period: the same aggregation over its window (its own buckets, at the same offsets from its start)
		Map<String, StatementAgg> cmpMap      = null;
		TimelineBucket[]          cmpTimeline = null;
		Map<DayConnection, DaySql> cmpDaySqls = new LinkedHashMap<>();
		if (req.cmpStartTs != null && cmpDayRes != null)
		{
			long t0 = System.currentTimeMillis();
			TopSqlRequest cr = req.copyForWindow(req.cmpStartTs, req.cmpEndTs);
			long cmpAlignedStartMs = (cr.startTs.getTime() / bucketMs) * bucketMs;
			cmpMap      = new LinkedHashMap<>();
			cmpTimeline = new TimelineBucket[bucketCount];
			for (int b = 0; b < bucketCount; b++)
			{
				cmpTimeline[b] = new TimelineBucket();
				cmpTimeline[b].bucketStartMs = cmpAlignedStartMs + (b * bucketMs);
			}
			Set<String> cmpDbs = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			if ("querystore".equals(spec.selectedSource))
			{
				scanQueryStoreAcrossDays(cmpDayRes.dayConns, cr, cmpAlignedStartMs, bucketMs, bucketCount, cmpTimeline, cmpMap, cmpDbs, new ArrayList<>());
			}
			else
			{
				for (DayConnection dc : cmpDayRes.dayConns)
				{
					if (spec.tableName == null || !hasTable(dc.conn, spec.tableName))
						continue;
					DaySql ds = buildDaySql(spec, dc.conn, cr);
					if (ds == null)
						continue;
					cmpDaySqls.put(dc, ds);
					queryDay(dc.conn, ds, cr, spec, cmpAlignedStartMs, bucketSec, bucketCount, cmpTimeline, cmpMap, cmpDbs, false);
				}
				if ("sqlserver".equals(spec.vendorKey) && "cache".equals(spec.selectedSource))
					finalizeSqlServerCompiles(cmpMap.values());
			}
			for (StatementAgg sa : stmtMap.values())
				sa.cmp = cmpMap.get(sa.key);
			timingsMs.put("compare", System.currentTimeMillis() - t0);
		}

		// Plan changes: a plan first seen after another plan of the statement already ran (from the per-plan buckets)
		if (spec.planChangeSupported)
			for (StatementAgg sa : stmtMap.values())
				sa.computePlanChanges(bucketMs);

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
		Map<String, Long> dbExecs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER); // executions per database (the Filter's database list)
		for (StatementAgg sa : stmtMap.values())
		{
			if (!sa.inFlight && StringUtil.hasValue(sa.dbname))
				dbExecs.merge(sa.dbname, sa.execs, Long::sum);
			if (!req.dbPasses(sa.dbname))
				continue;
			if (req.minExecs > 0 && !sa.inFlight && sa.execs < req.minExecs)
				continue;
			if (req.excludeOwnSql && isOwnSql(sa.sqlText)) // the vendor tables do this in SQL, this is for Query Store and the in-flight statements
				continue;
			candidates.add(sa);
		}

		// The shares are of all statements (of the database): the figure conditions below only choose which are listed
		computeShares(candidates, spec.supportedAngles);

		// Figure conditions: on the period's totals, before the top N is picked; one on a metric this source does not record is not used
		List<FigureCond> condUsed   = new ArrayList<>();
		List<String>     condUnused = new ArrayList<>();
		for (FigureCond fc : req.conds)
		{
			boolean rec = "execs".equals(fc.metric) || ("rows".equals(fc.metric) ? spec.rowsRecorded : spec.supportedAngles.contains(fc.metric));
			if (rec)
				condUsed.add(fc);
			else
				condUnused.add(fc.toString());
		}
		if (! condUsed.isEmpty())
			candidates.removeIf(sa -> ! sa.inFlight && ! condUsed.stream().allMatch(fc -> fc.test(sa))); // in-flight: only the running part, so not tested

		// The compare views: 'regressed' needs enough executions in both periods, 'new' is not in the compare period
		final long minExecsCmp = req.minExecsCmp;
		final boolean hasCmp = cmpMap != null;
		if ("regressed".equals(req.rankBy))
			candidates.removeIf(sa -> sa.cmp == null || sa.execs < minExecsCmp || sa.cmp.execs < minExecsCmp || sa.avgElapsedMs() < sa.cmp.avgElapsedMs() * MIN_REGRESSED_X);
		else if ("new".equals(req.rankBy))
			candidates.removeIf(sa -> !hasCmp || sa.cmp != null || sa.inFlight);
		else if ("planchange".equals(req.rankBy))
			candidates.removeIf(sa -> sa.planChanges.isEmpty());

		// Apply text search filter after computing workload shares (so a filtered query still shows its true server share %)
		if (StringUtil.hasValue(req.search))
		{
			String q = req.search.toLowerCase(Locale.ROOT);
			candidates.removeIf(sa -> !sa.searchHit && !matchesSearch(sa, q)); // searchHit: the SQL text matched in the GROUP BY query
		}

		// Filter out zero-value rows when ranking by a specific sparse angle (pio, sort, compile, write, wait)
		if (!"share".equals(req.rankBy) && !"elapsed".equals(req.rankBy) && !"execs".equals(req.rankBy) && !"planchange".equals(req.rankBy) && !"new".equals(req.rankBy))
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

		// The SQL text of the top N only (from the $dcc$ dictionary by hash)
		long tText = System.currentTimeMillis();
		for (Map.Entry<DayConnection, DaySql> e : daySqls.entrySet())
		{
			queryTopNTextsForDay(e.getKey().conn, e.getValue(), req, topList);
			queryTopNVariantsForDay(e.getKey().conn, e.getValue(), req, topList);
		}
		timingsMs.put("texts", System.currentTimeMillis() - tText);

		// Final safety pass on topN rows: resolve any remaining raw MD5/SHA dictionary hashes or missing ASE cache SQL texts
		resolveAnyRemainingSqlHashes(dayConns, topList, "sqlserver".equals(spec.vendorKey) && "procs".equals(spec.selectedSource));
		for (StatementAgg sa : topList)
		{
			if (!usableText(sa.sqlText) && "sqlcap".equals(spec.selectedSource) && usableText(sa.sampleText)) // ASE SQL Capture: the normalized text when there is no text
			{
				sa.sqlText    = sa.sampleText;
				sa.sampleText = "";
			}
			if (!usableText(sa.sqlText) && "ase".equals(spec.vendorKey) && "cache".equals(spec.selectedSource))
				sa.sqlText = "-- SQL text not sampled (property CmStmntCacheDetails.sample.sqlText=false), and not found in MonDdlStorage";
			if (StringUtil.isNullOrBlank(sa.planHandle))
				sa.planHandle = vendorPlanHandle(spec, sa.statementId, sa.topPlanId, sa.objectName);
		}
		if ("ase".equals(spec.vendorKey) && !topList.isEmpty())
			enrichAseStoredPlanCounts(dayConns, spec, topList);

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
			if (cmpTimeline != null)
			{
				m.put("cmpElapsedMs", round1(cmpTimeline[b].elapsedMs));
				m.put("cmpExecs",     cmpTimeline[b].execs);
			}
			timelineOut.add(m);
		}

		List<Map<String, Object>> statementsOut = new ArrayList<>(topList.size());
		for (StatementAgg sa : topList)
		{
			populateVendorWaitStats(sa, spec);
			Map<String, Object> m = serializeStatement(sa, bucketCount, tsFmt, spec.planChangeSupported);
			if (cmpMap != null)
				serializeCompare(m, sa, bucketCount);
			statementsOut.add(m);
		}

		// 'gone': the compare period's top statements (by elapsed) that did not run in this period
		List<Map<String, Object>> goneOut = new ArrayList<>();
		if (cmpMap != null)
		{
			List<StatementAgg> gone = new ArrayList<>();
			for (StatementAgg c : cmpMap.values())
			{
				if (stmtMap.containsKey(c.key))
					continue;
				if (!req.dbPasses(c.dbname))
					continue;
				gone.add(c);
			}
			gone.sort((a, b) -> Double.compare(b.elapsedMs, a.elapsedMs));
			if (gone.size() > 20)
				gone = new ArrayList<>(gone.subList(0, 20));
			for (Map.Entry<DayConnection, DaySql> e : cmpDaySqls.entrySet())
				queryTopNTextsForDay(e.getKey().conn, e.getValue(), req.copyForWindow(req.cmpStartTs, req.cmpEndTs), gone);
			resolveAnyRemainingSqlHashes(cmpDayRes.dayConns, gone, "sqlserver".equals(spec.vendorKey) && "procs".equals(spec.selectedSource));
			for (StatementAgg c : gone)
			{
				Map<String, Object> g = new LinkedHashMap<>();
				g.put("key",            c.key);
				g.put("statementId",    c.statementId);
				g.put("dbname",         c.dbname);
				g.put("objectName",     c.objectName);
				g.put("sqlTextPreview", truncate(c.sqlText.replaceAll("\\s+", " ").trim(), SQL_PREVIEW_MAX_LEN));
				g.put("sqlText",        c.sqlText);
				g.put("execs",          c.execs);
				g.put("elapsedMs",      round1(c.elapsedMs));
				g.put("cpuMs",          round1(c.cpuMs));
				g.put("lio",            c.lio);
				g.put("avgElapsedMs",   round2(c.elapsedMs / Math.max(1.0, (double) c.execs)));
				g.put("lastSeen",       c.lastSeenMs > Long.MIN_VALUE ? tsFmt.format(new Date(c.lastSeenMs)) : "");
				goneOut.add(g);
			}
		}

		Map<String, Object> resp = new LinkedHashMap<>();
		resp.put("appName",                  appName);
		resp.put("vendor",                   spec.vendorKey);
		resp.put("dbVendor",                 spec.dbVendorName);
		resp.put("dbmsVersion",              resolveDbmsVersion(dayConns));
		resp.put("idLabel",                  spec.idLabel);
		if ("sqlserver".equals(spec.vendorKey))
		{
			resp.put("groupVariants",   "querystore".equals(spec.selectedSource) ? req.groupVariants : true); // the Plan Cache is always one row per query_hash
			resp.put("literalSqlMin",   literalSqlMinVariants());
		}
		resp.put("sourceTable",              spec.tableName != null ? spec.tableName : "CmActiveStatements_abs");
		resp.put("selectedSource",           spec.selectedSource);
		resp.put("availableSources",         spec.availableSources);
		resp.put("supportedAngles",          spec.supportedAngles);
		resp.put("angleLabels",              spec.angleLabels);
		resp.put("unitNotes",                spec.unitNotes);
		resp.put("angleSources",             spec.angleSources);
		resp.put("extraSources",             spec.extraSources);
		resp.put("angleNotes",               spec.angleNotes);
		resp.put("planLabel",                spec.planLabel);
		resp.put("planChangeSupported",      spec.planChangeSupported);
		if ("postgres".equals(spec.vendorKey))
		{
			// Postgres on GCP Cloud SQL: the Inspector may ask for the Query Insights plan samples (action=cloudPlans)
			CloudQueryPlanProvider cpp = ExecPlanCachePostgres.resolveDefaultCloudProvider();
			resp.put("cloudPlansSupported", cpp != null && cpp.isAvailable());
		}
		int[] pageSize = new int[1];
		String pageSizeNote = resolvePageSize(spec, dayConns, pageSize);
		if (pageSize[0] > 0)
		{
			resp.put("pageSizeBytes", pageSize[0]);  // lio/pio/write/sort (the 'pageAngles') are pages of this size: the page shows MB too
			resp.put("pageSizeNote",  pageSizeNote);
			resp.put("pageAngles",    spec.pageAngles);
			resp.put("pageAnglesMin", spec.pageAnglesMin);
		}
		resp.put("sampleIntervalSec",        sampleIntervalSec);
		resp.put("excludeOwnSql",            req.excludeOwnSql);
		resp.put("userFilterSupported",      spec.userFilterSupported);
		resp.put("objectFilterSupported",    spec.objectFilterSupported);
		resp.put("rowsRecorded",             spec.rowsRecorded);
		resp.put("conds",                    req.conds.stream().map(FigureCond::toString).collect(Collectors.toList()));
		resp.put("condUnused",               condUnused);
		resp.put("condErrors",               req.condErrors);
		if (spec.userFilterSupported)
		{
			List<Map<String, Object>> ul = new ArrayList<>();
			usersInPeriod.entrySet().stream()
				.sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
				.forEach(e -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("name", e.getKey()); m.put("execs", e.getValue()); ul.add(m); });
			resp.put("users",        ul);
			resp.put("usersFilter",  req.users);
			resp.put("excludeUsers", req.excludeUsers);
		}
		resp.put("timingsMs",                timingsMs);
		if (cmpMap != null)
		{
			Map<String, Object> cmpInfo = new LinkedHashMap<>();
			double cmpElap = 0d; long cmpExec = 0L;
			for (StatementAgg c : cmpMap.values()) { cmpElap += c.elapsedMs; cmpExec += c.execs; }
			cmpInfo.put("mode",           req.compare);
			cmpInfo.put("startTime",      tsFmt.format(req.cmpStartTs));
			cmpInfo.put("endTime",        tsFmt.format(req.cmpEndTs));
			cmpInfo.put("statements",     cmpMap.size());
			cmpInfo.put("totalElapsedMs", round1(cmpElap));
			cmpInfo.put("totalExecs",     cmpExec);
			cmpInfo.put("missingDays",    cmpDayRes.missingDays);
			cmpInfo.put("minExecsCmp",    req.minExecsCmp);
			resp.put("compare", cmpInfo);
			resp.put("gone",    goneOut);
		}
		resp.put("startTime",                tsFmt.format(req.startTs));
		resp.put("endTime",                  tsFmt.format(req.endTs));
		resp.put("bucketSec",                bucketSec);
		String[] cpuCol = dbmsCpuCountCol(spec.vendorKey);
		resp.put("dbmsCpuCount",             cpuCol == null ? -1 : dbmsCpuCount(dayRes.dayConns, cpuCol[0], cpuCol[1]));
		resp.put("dbmsCpuCountFrom",         cpuCol == null ? "" : cpuCol[2]);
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
		resp.put("databaseExecs",            dbExecs);
		resp.put("databasesFilter",          req.databases);
		resp.put("excludeDatabases",         req.excludeDatabases);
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

	static class VendorSpec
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
		Map<String, String> angleNotes       = new LinkedHashMap<>(); // angle -> why it is not available (shown as the tab's tooltip)
		Map<String, String> angleSources     = new LinkedHashMap<>(); // angle (and "rows") -> where it is read from: "<CM table> (<DBMS view>): <column(s)>" (shown in the tooltips)
		Map<String, String> extraSources     = new LinkedHashMap<>(); // extra name -> where it is read from (same form)
		String              sourceView;                               // the DBMS view behind the CM table, e.g. "sys.dm_exec_query_stats" (the "Source:" tooltips)
		String              planLabel        = "plans";               // ASE statement cache: "cached copies" (SSQLID is not a plan hash)
		boolean             planChangeSupported = false;              // the table records a plan id, so plan changes can be seen
		boolean             userFilterSupported = false;              // the table has a user column of its own (not the database/schema): users / excludeUsers
		boolean             objectFilterSupported = false;            // the table records the procedure / package of a statement (the page's Procedure / package filter)
		Set<String>         recordedAngles   = new LinkedHashSet<>();     // the angles some day file records (buildDaySql)
		boolean             rowsRecorded     = false;                     // some day file records the rows (a 'cond' on rows needs it)
		List<String>        pageAngles       = new ArrayList<>();         // the angles counted in pages (or blocks) of the DBMS page size: shown in MB too
		List<String>        pageAnglesMin    = new ArrayList<>();         // of those, the ones where one count can be several pages (ASE large I/O): the MB is the least, shown as ">="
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
				v.planChangeSupported = true; // query_store_plan.plan_id
				v.dccBaseTable   = null;
				v.idLabel        = "query_id";
				v.angleLabels.put("wait",    "Wait Time (QS)");
				v.angleLabels.put("sort",    "Tempdb / Mem (8KB)");
				v.angleLabels.put("compile", "Compiles");
				v.angleLabels.put("write",   "Logical Writes"); // avg_logical_io_writes only; the log (WAL) has a card of its own: Log Bytes (WAL)
				v.unitNotes.put("lio",   "8 KB pages");
				v.unitNotes.put("pio",   "8 KB pages");
				v.unitNotes.put("write", "8 KB pages dirtied in the buffer pool (logical writes), not disk writes and not the transaction log");
				String qsRs = "Query Store (query_store_runtime_stats): ";
				v.angleSources.put("execs",   qsRs + "count_executions");
				v.angleSources.put("elapsed", qsRs + "avg_duration x count_executions / 1000");
				v.angleSources.put("cpu",     qsRs + "avg_cpu_time x count_executions / 1000");
				v.angleSources.put("wait",    "Query Store (query_store_wait_stats): total_query_wait_time_ms of the plan and interval; without wait stats: Elapsed - CPU");
				v.angleSources.put("lio",     qsRs + "avg_logical_io_reads x count_executions");
				v.angleSources.put("pio",     qsRs + "avg_physical_io_reads x count_executions");
				v.angleSources.put("write",   qsRs + "avg_logical_io_writes x count_executions (8 KB pages dirtied in the buffer pool, not disk writes)");
				v.angleSources.put("sort",    qsRs + "avg_tempdb_space_used x count_executions (2017+), else avg_query_max_used_memory x count_executions");
				v.angleSources.put("compile", "Query Store (query_store_query): count_compiles, avg_compile_duration x count_compiles / 1000 (totals of the query, counted once)");
				v.angleSources.put("rows",    qsRs + "avg_rowcount x count_executions");
				v.extraSources.put("tempdbMb",     qsRs + "avg_tempdb_space_used x count_executions / 128 (8 KB pages to MB)");
				v.extraSources.put("grantMb",      qsRs + "avg_query_max_used_memory x count_executions / 128 (8 KB pages to MB)");
				v.extraSources.put("logMb",        qsRs + "avg_log_bytes_used x count_executions / 1048576 (bytes to MB)");
				v.extraSources.put("abortedExecs", qsRs + "count_executions where execution_type <> 0 (aborted or exception)");
				v.extraSources.put("dopWeighted",  qsRs + "avg_dop x count_executions");
				v.extraSources.put("avgDop",       qsRs + "avg_dop x count_executions, divided by the executions");
				v.extraSources.put("clrMs",        qsRs + "avg_clr_time x count_executions / 1000");
				v.extraSources.put("physIoOps",    qsRs + "avg_num_physical_io_reads x count_executions");
				v.extraSources.put("queryHash",    "Query Store (query_store_query): query_hash");
				v.extraSources.put("forcedPlan",   "Query Store (query_store_plan): is_forced_plan");
				v.unitNotes.put("sort",  "8 KB pages");
			}
			else if ("procs".equals(requestedSource))
			{
				v.selectedSource = "procs";
				v.tableName      = "CmExecProcedureStats_diff";
				v.sourceView     = "sys.dm_exec_procedure_stats";
				v.dccBaseTable   = "CmExecProcedureStats";
				v.idLabel        = "object_name";
				v.angleLabels.put("wait", "Est. Wait Time");
				v.angleLabels.put("sort", "Tempdb Spills");
				v.unitNotes.put("lio",   "8 KB pages read in the buffer pool; a page read again counts again");
				v.unitNotes.put("pio",   "8 KB pages read from disk");
				v.unitNotes.put("write", "8 KB pages dirtied in the buffer pool (logical writes), not disk writes");
				v.unitNotes.put("sort",  "8 KB pages spilled to tempdb");
			}
			else
			{
				v.selectedSource = "cache";
				v.tableName      = "CmExecQueryStats_diff";
				v.sourceView     = "sys.dm_exec_query_stats";
				v.dccBaseTable   = "CmExecQueryStats";
				v.angleLabels.put("wait", "Est. Wait Time");
				v.angleLabels.put("sort", "Tempdb Spills");
				v.unitNotes.put("lio",   "8 KB pages read in the buffer pool; a page read again counts again");
				v.unitNotes.put("pio",   "8 KB pages read from disk");
				v.unitNotes.put("write", "8 KB pages dirtied in the buffer pool (logical writes), not disk writes");
				v.unitNotes.put("sort",  "8 KB pages spilled to tempdb");
			}
		}
		else if ("PostgresTune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "postgres";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_POSTGRES;
			v.idLabel        = "queryid";
			v.selectedSource = "pgss";
			v.tableName      = "CmPgStatements_diff";
			v.sourceView     = "pg_stat_statements";
			v.dccBaseTable   = "CmPgStatements";
			v.availableSources.add(srcItem("pgss", "pg_stat_statements (CmPgStatements_diff)"));
			v.angleLabels.put("wait",    "Block I/O Wait");
			v.angleLabels.put("sort",    "Temp Blocks Written");
			v.angleLabels.put("write",   "Blocks Dirtied");
			v.angleLabels.put("compile", "Plans / Plan Time");
			v.unitNotes.put("lio",   "shared blocks hit in shared_buffers; a block read again counts again");
			v.unitNotes.put("pio",   "blocks read from outside shared_buffers: from disk or from the OS cache");
			v.unitNotes.put("write", "shared blocks dirtied (changed) by the statement");
			v.angleSources.put("write", "CmPgStatements_diff (pg_stat_statements): shared_blks_dirtied. shared_blks_written is not added (a block dirtied and then written would count twice), it has a card of its own");
			v.unitNotes.put("sort",  "temp blocks written (spilled to disk)");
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
				v.sourceView     = "monSysStatement";
				v.dccBaseTable   = "MonSqlCapStatements";
				v.timeCol        = "StartTime";
				v.idLabel        = "NormJavaSqlHashCode";
			}
			else
			{
				v.selectedSource = "cache";
				v.tableName      = "CmStmntCacheDetails_diff";
				v.sourceView     = "monCachedStatement";
				v.dccBaseTable   = "CmStmntCacheDetails";
				v.idLabel        = "Hashkey";
			}
			v.angleLabels.put("sort", "Sorts / Worktables");
			v.unitNotes.put("lio", "pages read in the data cache; a page read again counts again");
			v.unitNotes.put("pio", "physical I/Os, not pages: a large I/O reads up to 8 pages, so the size shown (pages x page size) is the least");
			if ("sqlcap".equals(v.selectedSource))
			{
				v.unitNotes.put("write", "pages modified");
			}
		}
		else if ("OracleTune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "oracle";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_ORACLE;
			v.idLabel        = "SQL_ID";
			v.selectedSource = "sqlstats";
			v.tableName      = "CmSqlStats_diff";
			v.sourceView     = "V$SQLSTATS";
			v.dccBaseTable   = "CmSqlStats";
			v.availableSources.add(srcItem("sqlstats", "V$SQLSTATS (CmSqlStats_diff)"));
			v.angleLabels.put("lio",     "Buffer Gets");
			v.angleLabels.put("pio",     "Disk Reads");
			v.unitNotes.put("lio",   "blocks read in the buffer cache; a block read again counts again");
			v.unitNotes.put("pio",   "blocks read from disk");
			v.unitNotes.put("write", "blocks written by direct path writes");
			v.angleLabels.put("compile", "Parse Calls");
		}
		else if ("MySqlTune".equalsIgnoreCase(app) || "MariaDbTune".equalsIgnoreCase(app))
		{
			v.vendorKey      = "mysql";
			v.dbVendorName   = DbUtils.DB_PROD_NAME_MYSQL;
			v.idLabel        = "Digest";
			v.selectedSource = "digest";
			v.tableName      = "CmStatements_diff";
			v.sourceView     = "performance_schema.events_statements_summary_by_digest";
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
			v.sourceView     = "MON_GET_PKG_CACHE_STMT";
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
			v.sourceView     = "M_SQL_PLAN_CACHE";
			v.dccBaseTable   = "CmPlanCacheDetails";
			v.availableSources.add(srcItem("plancache", "SQL Plan Cache (CmPlanCacheDetails_diff)"));
			v.supportedAngles = Arrays.asList("share", "elapsed", "wait", "compile", "execs");
			v.angleLabels.put("wait",    "Lock Wait");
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
			for (String a : v.supportedAngles)
				if (!"share".equals(a))
					v.angleSources.put(a, "CmActiveStatements_abs: the statements running when a sample was taken (their own elapsed / CPU / reads so far), not a statement cache");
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
				if (!req.dbPasses(dbName))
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
		boolean hasClrTime      = rsCols.containsKey("avg_clr_time");
		boolean hasNumPhysIo    = rsCols.containsKey("avg_num_physical_io_reads");
		boolean hasWaitStats    = wCols.containsKey("total_query_wait_time_ms");
		boolean hasWaitCatId    = wCols.containsKey("wait_category");
		boolean hasWaitCatDesc  = wCols.containsKey("wait_category_desc");
		boolean hasWaitMaxMs    = wCols.containsKey("max_query_wait_time_ms");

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

		// 2. Load wait stats per (plan_id, interval_id, wait_category) in ms (SQL Server 2017+)
		Map<String, Double>          waitMsByPlanInt   = new HashMap<>();
		Map<String, List<QsWaitRow>> waitRowsByPlanInt = new HashMap<>();
		if (hasWaitStats)
		{
			String wSql = conn.quotifySqlString(
					"SELECT w.[plan_id], w.[runtime_stats_interval_id]"
					+ ", " + (hasWaitCatId   ? "w.[wait_category]"      : "-1")    + " AS [w_cat]"
					+ ", " + (hasWaitCatDesc ? "w.[wait_category_desc]" : "'Wait'") + " AS [w_desc]"
					+ ", COALESCE(SUM(w.[total_query_wait_time_ms]), 0) AS [w_total_ms]"
					+ ", " + (hasWaitMaxMs   ? "COALESCE(MAX(w.[max_query_wait_time_ms]), 0)" : "0") + " AS [w_max_ms]"
					+ " FROM " + qsTab(qsSchema, "query_store_wait_stats") + " w"
					+ " INNER JOIN " + qsTab(qsSchema, "query_store_runtime_stats_interval") + " i"
					+ "   ON w.[runtime_stats_interval_id] = i.[runtime_stats_interval_id]"
					+ " WHERE i.[end_time] >= ? AND i.[start_time] <= ?"
					+ " GROUP BY w.[plan_id], w.[runtime_stats_interval_id]"
					+ (hasWaitCatId   ? ", w.[wait_category]"      : "")
					+ (hasWaitCatDesc ? ", w.[wait_category_desc]" : ""));
			try (PreparedStatement ps = conn.prepareStatement(wSql))
			{
				ps.setTimestamp(1, req.startTs);
				ps.setTimestamp(2, req.endTs);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						String k       = rs.getLong(1) + "|" + rs.getLong(2);
						int    catId   = rs.getInt(3);
						String catDesc = nullToEmpty(rs.getString(4));
						double totMs   = Math.max(0d, rs.getDouble(5));
						double maxMs   = Math.max(0d, rs.getDouble(6));
						if (catDesc.isEmpty())
							catDesc = catId >= 0 ? ("Category " + catId) : "Wait";
						waitMsByPlanInt.merge(k, totMs, Double::sum);
						if (totMs > 0d)
						{
							QsWaitRow wr = new QsWaitRow(catId, catDesc, totMs, maxMs);
							waitRowsByPlanInt.computeIfAbsent(k, x -> new ArrayList<>()).add(wr);
						}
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
		  .append(hasClrTime     ? ", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_clr_time]) / 1000.0 AS [clr_ms]" : ", 0 AS [clr_ms]")
		  .append(hasNumPhysIo   ? ", SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_num_physical_io_reads]) AS [phys_io_ops]" : ", 0 AS [phys_io_ops]")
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
					double clrMs      = Math.max(0d, idx.getDouble(rs, "clr_ms"));
					double physIoOps  = Math.max(0d, idx.getDouble(rs, "phys_io_ops"));

					String planIntKey = planIdNum + "|" + intervalId;
					Double qsWait = waitMsByPlanInt.get(planIntKey);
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

					// Literal SQL: every text has its own query_id, the variants share the query_hash (grouped unless the page turned it off)
					boolean byHash    = req.groupVariants && StringUtil.hasValue(qHashHex) && !qHashHex.matches("(?i)(0x)?0*");
					String stmtId     = byHash ? qHashHex : String.valueOf(qid);
					String planIdStr  = String.valueOf(planIdNum);
					String planHandle = "qsplan:" + planIdNum;
					String sqlText    = sqlByTextId.getOrDefault(qTextId, "");

					StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, dbName, stmtId, schemaName, objName, sqlText, "");
					sa.recordSample(anchorMs, bIdx, execs, elapsedMs, cpuMs, waitMs, lio, pio, writes, sortSpill,
							addCompCnt, addCompMs, rows, planIdStr, planHandle, false);
					if (byHash)
					{
						sa.variantIds.add(String.valueOf(qid));
						sa.variantCount = sa.variantIds.size();
					}

					if (StringUtil.hasValue(qHashHex))
						sa.setExtraStrIfEmpty("queryHash", qHashHex);
					if (isForced)
						sa.setExtraStrIfEmpty("forcedPlan", "YES");
					if (tempdbPgs > 0d)
						sa.addExtraSum("tempdbMb", tempdbPgs / 128.0);
					if (memPgs > 0d)
						sa.addExtraSum("grantMb", memPgs / 128.0);
					if (hasLogBytes) // also 0 (addExtraSum skips 0), so the Log Bytes (WAL) card is shown for read-only statements too (2017+ only)
					{
						sa.extraSums.putIfAbsent("logMb", 0d);
						sa.addExtraSum("logMb", logBytes / 1048576.0);
					}
					if (abortExecs > 0d)
						sa.addExtraSum("abortedExecs", abortExecs);
					if (sumDop > 0d && execs > 0L)
						sa.addExtraSum("dopWeighted", sumDop);
					if (clrMs > 0d)
						sa.addExtraSum("clrMs", clrMs);
					if (physIoOps > 0d)
						sa.addExtraSum("physIoOps", physIoOps);

					List<QsWaitRow> wList = waitRowsByPlanInt.get(planIntKey);
					if (wList != null && !wList.isEmpty())
					{
						sa.waitStatsSource = "Query Store (query_store_wait_stats)";
						for (QsWaitRow wr : wList)
						{
							boolean isPar = wr.catId == 16 || "Parallelism".equalsIgnoreCase(wr.catDesc);
							WaitCatAgg wca = sa.addWaitCategory(wr.catDesc, "", wr.catId, isPar, wr.totalMs, wr.maxMs, 0L, bIdx);
							if (wca != null && wca.description == null)
							{
								// What the Query Store wait_category means + the wait types it holds (sys.query_store_wait_stats docs)
								String what, types;
								switch (wr.catId)
								{
									case 0:  what = "Wait types that Query Store does not map to a category.";                                                          types = "Unknown"; break;
									case 1:  what = "The worker used its time slice (quantum) and yielded the scheduler, waiting to get on the CPU again. High values: CPU pressure.";  types = "SOS_SCHEDULER_YIELD"; break;
									case 2:  what = "Waiting for a worker thread. The server is out of worker threads (too many concurrent requests or long blocking chains).";       types = "THREADPOOL"; break;
									case 3:  what = "Waiting to acquire a lock held by another session (blocking).";                                                     types = "LCK_M_%"; break;
									case 4:  what = "Non-buffer latches protecting internal structures (for example ACCESS_METHODS_DATASET_PARENT in parallel scans).";      types = "LATCH_%"; break;
									case 5:  what = "Latch on a data page that is already in memory: hot pages (last-page insert, tempdb allocation pages).";                types = "PAGELATCH_%"; break;
									case 6:  what = "Waiting for a data page to be read from disk into the buffer pool: physical reads (missing index, scans, slow storage, small buffer pool).";  types = "PAGEIOLATCH_%"; break;
									case 7:  what = "Waiting for a compile memory gate: many concurrent or large compilations.";                                       types = "RESOURCE_SEMAPHORE_QUERY_COMPILE"; break;
									case 8:  what = "SQL CLR (.NET code) waits.";                                                                                       types = "CLR%, SQLCLR%"; break;
									case 9:  what = "Database Mirroring waits.";                                                                                       types = "DBMIRROR%"; break;
									case 10: what = "Transaction management waits (distributed transactions, transaction marks, transaction mutex).";                  types = "XACT%, DTC%, TRAN_MARKLATCH_%, MSQL_XACT_%, TRANSACTION_MUTEX"; break;
									case 11: what = "Idle / background sleep waits. Not a bottleneck.";                                                                 types = "SLEEP_%, LAZYWRITER_SLEEP, SQLTRACE_BUFFER_FLUSH, SQLTRACE_INCREMENTAL_FLUSH_SLEEP, SQLTRACE_WAIT_ENTRIES, FT_IFTS_SCHEDULER_IDLE_WAIT, XE_DISPATCHER_WAIT, REQUEST_FOR_DEADLOCK_SEARCH, LOGMGR_QUEUE, ONDEMAND_TASK_QUEUE, CHECKPOINT_QUEUE, XE_TIMER_EVENT"; break;
									case 12: what = "The worker runs outside SQL Server scheduling, calling the operating system or external code (file system, authentication, linked servers, ...).";  types = "PREEMPTIVE_%"; break;
									case 13: what = "Service Broker waits.";                                                                                            types = "BROKER_% (but not BROKER_RECEIVE_WAITFOR)"; break;
									case 14: what = "Waiting for transaction log writes (commit/flush). High values: slow log disk or very many small commits.";      types = "LOGMGR, LOGBUFFER, LOGMGR_RESERVE_APPEND, LOGMGR_FLUSH, LOGMGR_PMM_LOG, CHKPT, WRITELOG"; break;
									case 15: what = "Mostly ASYNC_NETWORK_IO: the client does not fetch the result fast enough (row-by-row processing in the application, large result sets, slow network).";  types = "ASYNC_NETWORK_IO, NET_WAITFOR_PACKET, PROXY_NETWORK_IO, EXTERNAL_SCRIPT_NETWORK_IOF"; break;
									case 16: what = "Parallel query thread coordination (exchange operators). Adds up over all worker threads, so it often hides the real bottleneck.";  types = "CXPACKET, EXCHANGE, HT%, BMP%, BP%"; break;
									case 17: what = "Waiting for memory, mostly a memory grant (RESOURCE_SEMAPHORE) for sorts and hashes. Look for large or over-estimated grants.";  types = "RESOURCE_SEMAPHORE, CMEMTHREAD, CMEMPARTITIONED, EE_PMOLOCK, MEMORY_ALLOCATION_EXT, RESERVED_MEMORY_ALLOCATION_EXT, MEMORY_GRANT_UPDATE"; break;
									case 18: what = "Intentional waits asked for by the code (WAITFOR, WAITFOR RECEIVE). Not a server bottleneck.";                     types = "WAITFOR, WAIT_FOR_RESULTS, BROKER_RECEIVE_WAITFOR"; break;
									case 19: what = "SQL Trace / Profiler waits.";                                                                                      types = "TRACEWRITE, SQLTRACE_LOCK, SQLTRACE_FILE_BUFFER, SQLTRACE_FILE_WRITE_IO_COMPLETION, SQLTRACE_FILE_READ_IO_COMPLETION, SQLTRACE_PENDING_BUFFER_WRITERS, SQLTRACE_SHUTDOWN, QUERY_TRACEOUT, TRACE_EVTNOTIFF"; break;
									case 20: what = "Full-text search waits.";                                                                                          types = "FT_RESTART_CRAWL, FULLTEXT GATHERER, MSSEARCH, FT_METADATA_MUTEX, FT_IFTSHC_MUTEX, FT_IFTSISM_MUTEX, FT_IFTS_RWLOCK, FT_COMPROWSET_RWLOCK, FT_MASTER_MERGE, FT_PROPERTYLIST_CACHE, FT_MASTER_MERGE_COORDINATOR, PWAIT_RESOURCE_SEMAPHORE_FT_PARALLEL_QUERY_SYNC"; break;
									case 21: what = "Other disk I/O than data pages and log (for example sort/hash spills to tempdb, backup, file growth).";            types = "ASYNC_IO_COMPLETION, IO_COMPLETION, BACKUPIO, WRITE_COMPLETION, IO_QUEUE_LIMIT, IO_RETRY"; break;
									case 22: what = "Replication and Availability Group (HADR) waits, for example a synchronous secondary that commits slowly.";       types = "SE_REPL_%, REPL_%, HADR_% (but not HADR_THROTTLE_LOG_RATE_GOVERNOR), PWAIT_HADR_%, REPLICA_WRITES, FCB_REPLICA_WRITE, FCB_REPLICA_READ, PWAIT_HADRSIM"; break;
									case 23: what = "Log generation is throttled by the log rate governor (Azure SQL / service tier limits).";                         types = "LOG_RATE_GOVERNOR, POOL_LOG_RATE_GOVERNOR, HADR_THROTTLE_LOG_RATE_GOVERNOR, INSTANCE_LOG_RATE_GOVERNOR"; break;
									default: what = null; types = null; break;
								}
								if (what != null)
									wca.description = "<b>" + StringEscapeUtils.escapeHtml4(wr.catDesc) + "</b> (Query Store wait_category " + wr.catId + ")"
										+ "<p>" + what + "</p>"
										+ "<h4>Wait types in this category</h4><p><code>" + types + "</code></p>"
										+ "<div class='tsq-tip-src'>Source: Microsoft docs, sys.query_store_wait_stats</div>";
							}
							if (isPar)
								sa.addExtraSum("waitParallelMs", wr.totalMs);
							else
								sa.addExtraSum("waitOtherMs", wr.totalMs);
						}
					}
					else if ((!hasWaitStats || waitRowsByPlanInt.isEmpty()) && sa.waitCategories.isEmpty() && sa.waitStatsNote.isEmpty())
					{
						sa.waitStatsNote = "Query Store wait statistics not captured for this database (requires SQL Server 2017+ with WAIT_STATS_CAPTURE_MODE = ON); Wait Time is estimated (Elapsed - CPU).";
					}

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

	private static class QsWaitRow
	{
		final int    catId;
		final String catDesc;
		final double totalMs;
		final double maxMs;

		QsWaitRow(int catId, String catDesc, double totalMs, double maxMs)
		{
			this.catId   = catId;
			this.catDesc = catDesc;
			this.totalMs = totalMs;
			this.maxMs   = maxMs;
		}
	}

	// =========================================================================
	// Vendor tables: GROUP BY queries per day file
	// =========================================================================

	/**
	 * The SQL of the vendor table in one day file. Every measure is an expression on one row, summed by the GROUP BY queries;
	 * null = not recorded in this table (then its angle is not offered).
	 * <ul>
	 *   <li>{@link #queryDay}             - one read per day file: GROUP BY (db, key, plan, bucket): totals, timeline, sparklines, plans</li>
	 *   <li>{@link #queryTopNTextsForDay} - the top N only: SQL text</li>
	 * </ul>
	 */
	private static class DaySql
	{
		String       table;
		String       tsCol;                                    // [SessionSampleTime], or [StartTime] for ASE SQL Capture
		String       dbExpr;                                   // null = none
		String       userExpr;                                 // null = none
		String       keyExpr;
		String       objExpr;                                  // null = none
		String       planExpr;                                 // null = no plan id recorded
		String       handleExpr;                               // SQL Server plan_handle, null = made from the key/plan (vendorPlanHandle)
		String       textHashCol,   textDccTable,   textPlainCol;    // the SQL text: a $dcc$ hash + its dictionary table, or a plain column
		String       sampleHashCol, sampleDccTable, samplePlainCol;  // MySQL query sample text, ASE normalized text
		final String[] m = new String[MEASURES.length];        // per-row expression of each measure, null = not recorded
		final Map<String, String> extraSum = new LinkedHashMap<>();
		final Map<String, String> extraMax = new LinkedHashMap<>();
		final Map<String, String> extraStr = new LinkedHashMap<>();
		String       compileKeyExpr;                           // SQL Server: plan_handle + '#' + plan_generation_num (a new one = a compilation), null = none
		String       variantExpr;                              // SQL Server: sql_handle (one per text), counted per query_hash for the top N; null = not counted
		String       newRowFlag;                               // SQL boolean: a "new" diff row (its counters are absolute values), null = no such column
		String       compiledInWinExpr;                        // CASE WHEN creation >= ? THEN 1 ELSE 0 END, null = no creation column
		Timestamp    compiledInWinParam;
		String       where = "";                               // activity + new rows + own SQL + users
		final List<Object> whereParams  = new ArrayList<>();
		String       whereNoUser = "";                         // ... without the users filter: the list of users to choose from
		final List<Object> whereNoUserParams = new ArrayList<>();
		String       searchCase;                               // CASE WHEN <the SQL text matches 'search'> THEN 1 ELSE 0 END, null = no search
		final List<Object> searchParams = new ArrayList<>();
	}

	/** "[ActualName]" of the first of the columns that exists in the table, null if none */
	private static String col(Map<String, String> cols, String... names)
	{
		String c = firstPresentCol(cols, names);
		return c == null ? null : "[" + c + "]";
	}

	/** COALESCE(a,0) + COALESCE(b,0) ... of the expressions that are not null; null if all are null */
	private static String plus(String... exprs)
	{
		StringBuilder sb = new StringBuilder();
		for (String e : exprs)
		{
			if (e == null)
				continue;
			if (sb.length() > 0)
				sb.append(" + ");
			sb.append("COALESCE(").append(e).append(", 0)");
		}
		return sb.length() == 0 ? null : "(" + sb + ")";
	}

	/** expr / divisor, null if expr is null */
	private static String div(String expr, int divisor)
	{
		return expr == null ? null : "(" + expr + " / " + divisor + ".0)";
	}

	/** GREATEST(a - b, 0), null if one of them is null */
	private static String minusPos(String a, String b)
	{
		return (a == null || b == null) ? null : "GREATEST(" + a + " - " + b + ", 0)";
	}

	/**
	 * A measure's SQL expression as text for the "Source:" tooltips: the column names and how they are combined,
	 * without the SQL around them. "GREATEST(([a] / 1000.0) - ([b] / 1000.0), 0)" -> "a / 1000 - b / 1000"; null for null.
	 */
	private static String sourceText(String expr)
	{
		if (expr == null)
			return null;
		String s = expr.replace("[", "").replace("]", "");
		String prev;
		do
		{
			prev = s;
			s = s.replaceAll("COALESCE\\(([^(),]+), 0\\)",          "$1");
			s = s.replaceAll("COALESCE\\((\\([^()]*\\)), 0\\)",     "$1");
			s = s.replaceAll("CAST\\(([^()]+) AS DOUBLE\\)",         "$1");
			s = s.replaceAll("\\(([^()]+) / (\\d+)\\.0\\)",          "$1 / $2");
			s = s.replaceAll("GREATEST\\(([^()]+), 0\\)",            "$1");
			s = s.replaceAll("\\((\\([^()]*\\)) / (\\d+)\\.0\\)",     "$1 / $2");
		}
		while (!s.equals(prev));
		// leave out brackets around the whole text
		while (s.startsWith("(") && s.endsWith(")"))
		{
			int depth = 0;
			boolean wraps = true;
			for (int i = 0; i < s.length() - 1 && wraps; i++)
			{
				depth += s.charAt(i) == '(' ? 1 : s.charAt(i) == ')' ? -1 : 0;
				wraps = depth > 0;
			}
			if (!wraps)
				break;
			s = s.substring(1, s.length() - 1);
		}
		return s.replace(" * ", " x ");
	}

	/**
	 * Builds the SQL of the vendor table for one day file, from the columns the table has in that file.
	 * Also records in the spec which angles are recorded (an angle that no day records is not offered).
	 * @return null if the table has no such columns
	 */
	private static DaySql buildDaySql(VendorSpec spec, DbxConnection conn, TopSqlRequest req)
	{
		Map<String, String> cols = getTableColumnsCi(conn, spec.tableName);
		if (cols.isEmpty())
			return null;

		DaySql d = new DaySql();
		d.table = "[" + spec.tableName + "]";
		d.tsCol = col(cols, spec.timeCol);
		if (d.tsCol == null)
			return null;

		String creation = null; // when the statement entered the cache, for "New Rows: Auto"
		String activity = null; // the row did something in the sample

		switch (spec.vendorKey)
		{
			case "sqlserver":
			{
				boolean procs = "procs".equals(spec.selectedSource);
				d.dbExpr     = col(cols, "dbname");
				d.userExpr   = procs ? col(cols, "schemaname") : null;
				d.objExpr    = procs ? col(cols, "objectname", "object_name") : col(cols, "object_name");
				d.keyExpr    = procs ? col(cols, "objectname", "object_name", "sql_handle") : col(cols, "query_hash", "sql_handle");
				d.planExpr   = procs ? null : col(cols, "query_plan_hash");
				d.handleExpr = col(cols, "plan_handle");
				String pgn   = col(cols, "plan_generation_num");
				d.compileKeyExpr = (procs || d.handleExpr == null || pgn == null) ? null
				                 : "CONCAT(RAWTOHEX(" + d.handleExpr + "), '#', CAST(" + pgn + " AS VARCHAR))";
				d.variantExpr    = procs || !cols.containsKey("query_hash") ? null : col(cols, "sql_handle"); // literal SQL: one sql_handle per text
				setText(d, conn, spec.dccBaseTable, cols, "sqltext", false);

				String el  = div(col(cols, "total_elapsed_time"), 1000);
				String cpu = div(col(cols, "total_worker_time"),  1000);
				d.m[M_EXECS]   = col(cols, "execution_count");
				d.m[M_ELAPSED] = el;
				d.m[M_CPU]     = cpu;
				d.m[M_WAIT]    = minusPos(el, cpu);
				d.m[M_LIO]     = col(cols, "total_logical_reads");
				d.m[M_PIO]     = col(cols, "total_physical_reads");
				d.m[M_WRITE]   = col(cols, "total_logical_writes");
				d.m[M_SORT]    = col(cols, "total_spills");
				d.m[M_ROWS]    = col(cols, "total_rows");
				// M_COMPCNT: the new rows (a plan that was compiled in the period), set below when the new-row flag is known
				d.extraStr.put("objtype",       procs ? null : col(cols, "objtype")); // sys.dm_exec_cached_plans: Proc, Trigger, Prepared, Adhoc, ... (shown in the page, no badge)
				d.extraSum.put("grantKb",       col(cols, "total_grant_kb"));
				d.extraSum.put("usedGrantKb",   col(cols, "total_used_grant_kb"));
				d.extraSum.put("idealGrantKb",  col(cols, "total_ideal_grant_kb"));
				d.extraSum.put("dopSum",        col(cols, "total_dop"));
				d.extraSum.put("clrMs",         div(col(cols, "total_clr_time"), 1000));
				d.extraSum.put("colstoreReads", col(cols, "total_columnstore_segment_reads"));
				d.extraSum.put("colstoreSkips", col(cols, "total_columnstore_segment_skips"));
				creation = procs ? col(cols, "cached_time", "creation_time") : col(cols, "creation_time");
				activity = orNotNull(gt0(d.m[M_EXECS]), gt0(col(cols, "total_elapsed_time")));
				spec.unitNotes.put("compile", "plans compiled in the period (new plan_handle / plan_generation_num)");
				break;
			}
			case "postgres":
			{
				d.dbExpr   = col(cols, "datname");
				d.userExpr = col(cols, "usename");
				d.keyExpr  = col(cols, "queryid");
				setText(d, conn, spec.dccBaseTable, cols, "query", false);

				String planMs     = col(cols, "total_plan_time");
				String blkReadMs  = col(cols, "blk_read_time", "shared_blk_read_time");
				String blkWriteMs = col(cols, "blk_write_time", "shared_blk_write_time");
				String localIoMs  = plus(col(cols, "local_blk_read_time"), col(cols, "local_blk_write_time"));
				String tempIoMs   = plus(col(cols, "temp_blk_read_time"),  col(cols, "temp_blk_write_time"));
				d.m[M_EXECS]   = col(cols, "calls");
				d.m[M_ELAPSED] = cols.containsKey("total_time") ? col(cols, "total_time") : plus(col(cols, "total_exec_time"), planMs);
				d.m[M_CPU]     = null; // pg_stat_statements has no CPU time (pg_stat_kcache has)
				d.m[M_WAIT]    = plus(blkReadMs, blkWriteMs, localIoMs, tempIoMs);
				d.m[M_LIO]     = col(cols, "shared_blks_hit");
				d.m[M_PIO]     = col(cols, "shared_blks_read");
				d.m[M_WRITE]   = col(cols, "shared_blks_dirtied");   // not + shared_blks_written: a block dirtied and then written by the backend would count twice
				d.m[M_SORT]    = col(cols, "temp_blks_written");     // not + temp_blks_read: a spill written and read back would count twice (the DSR's "temp" is written too)
				d.m[M_COMPCNT] = col(cols, "plans");
				d.m[M_COMPMS]  = planMs;
				d.m[M_ROWS]    = col(cols, "rows");
				d.extraSum.put("sharedBlksWritten", col(cols, "shared_blks_written"));
				d.extraSum.put("tempBlksRead",      col(cols, "temp_blks_read"));
				d.extraSum.put("walBytes",          col(cols, "wal_bytes"));
				d.extraSum.put("walRecords",        col(cols, "wal_records"));
				d.extraSum.put("walFpi",            col(cols, "wal_fpi"));
				d.extraSum.put("walBuffersFull",    col(cols, "wal_buffers_full"));
				d.extraSum.put("genericPlans",      col(cols, "generic_plan_calls"));
				d.extraSum.put("customPlans",       col(cols, "custom_plan_calls"));
				d.extraSum.put("parallelWorkers",   col(cols, "parallel_workers_launched"));
				d.extraSum.put("jitTimeMs",         plus(col(cols, "jit_generation_time"), col(cols, "jit_inlining_time"),
				                                         col(cols, "jit_optimization_time"), col(cols, "jit_emission_time")));
				d.extraSum.put("blkReadMs",         blkReadMs);
				d.extraSum.put("blkWriteMs",        blkWriteMs);
				d.extraSum.put("tempBlkIoMs",       tempIoMs);
				d.extraSum.put("localBlkIoMs",      localIoMs);
				activity = gt0(d.m[M_EXECS]);
				creation = col(cols, "stats_since"); // PG 17+: when the entry started counting
				spec.angleNotes.put("cpu", "pg_stat_statements does not record CPU time (the extension pg_stat_kcache does)");
				spec.unitNotes.put("wait", "block I/O time (track_io_timing = on), not lock waits");
				break;
			}
			case "ase":
			{
				if ("sqlcap".equals(spec.selectedSource))
				{
					// The first id of: NormJavaSqlHashCode, JavaSqlHashCode, Hashkey (-1 and 0 are no id), else the procedure name
					String n = col(cols, "normjavasqlhashcode"), j = col(cols, "javasqlhashcode"), h = col(cols, "hashkey"), p = col(cols, "procname");
					StringBuilder k = new StringBuilder("CASE");
					for (String c : new String[] { n, j, h })
						if (c != null)
							k.append(" WHEN ").append(c).append(" IS NOT NULL AND ").append(c).append(" NOT IN (-1, 0) THEN CAST(").append(c).append(" AS VARCHAR)");
					k.append(" ELSE ").append(p != null ? p : "NULL").append(" END");
					d.dbExpr   = col(cols, "dbname");
					d.objExpr  = p;
					d.keyExpr  = k.toString();
					String planIdCol = col(cols, "planid");
					String ssqlIdCol = col(cols, "ssqlid");
					if (planIdCol != null && ssqlIdCol != null)
						d.planExpr = "CASE WHEN " + planIdCol + " > 0 THEN " + planIdCol + " WHEN " + ssqlIdCol + " > 0 THEN " + ssqlIdCol + " ELSE 0 END";
					else if (planIdCol != null)
						d.planExpr = planIdCol;
					else
						d.planExpr = ssqlIdCol;
					d.handleExpr = p != null ? ("CASE WHEN " + p + " LIKE '*%' THEN " + p + " ELSE NULL END") : null;
					setText(d, conn, spec.dccBaseTable, cols, "sqltext",     false);
					setText(d, conn, spec.dccBaseTable, cols, "normsqltext", true);   // used when sqltext is empty

					String el  = col(cols, "elapsed_ms");
					String cpu = col(cols, "cputime");
					String qot = col(cols, "queryoptimizationtime");
					d.m[M_EXECS]   = "1";
					d.m[M_ELAPSED] = el;
					d.m[M_CPU]     = cpu;
					d.m[M_WAIT]    = cols.containsKey("waittime") ? col(cols, "waittime") : minusPos(el, cpu);
					d.m[M_LIO]     = col(cols, "logicalreads");
					d.m[M_PIO]     = col(cols, "physicalreads");
					d.m[M_WRITE]   = col(cols, "pagesmodified");
					d.m[M_SORT]    = plus(col(cols, "sortcount"), col(cols, "worktables"));
					d.m[M_COMPCNT] = qot == null ? null : "CASE WHEN " + qot + " > 0 THEN 1 ELSE 0 END";
					d.m[M_COMPMS]  = qot;
					d.m[M_ROWS]    = col(cols, "rowsaffected");
					d.extraSum.put("memUsageKb", col(cols, "memusagekb"));
					d.extraSum.put("workTables", col(cols, "worktables"));
					String err = col(cols, "errorstatus");
					activity = err == null ? null : err + " = 0";
					if (planIdCol != null)
					{
						spec.planLabel           = "plans";
						spec.planChangeSupported = true;
					}
					else
					{
						spec.planLabel = "cached copies";
					}
				}
				else
				{
					d.dbExpr     = col(cols, "dbname");
					d.objExpr    = col(cols, "objectname");
					d.keyExpr    = col(cols, "hashkey", "objectname");
					d.planExpr   = col(cols, "ssqlid");
					d.handleExpr = d.objExpr;
					setText(d, conn, spec.dccBaseTable, cols, "sqltext", false);

					String el  = col(cols, "totalelapsedtimediff");
					String cpu = col(cols, "totalcputimediff");
					d.m[M_EXECS]   = col(cols, "usecountdiff");
					d.m[M_ELAPSED] = el;
					d.m[M_CPU]     = cpu;
					d.m[M_WAIT]    = minusPos(el, cpu);
					d.m[M_LIO]     = col(cols, "totalliodiff");
					d.m[M_PIO]     = col(cols, "totalpiodiff");
					d.m[M_WRITE]   = null; // monCachedStatement has no writes
					d.m[M_SORT]    = plus(col(cols, "sortcountdiff"), col(cols, "sortspilledcount"));
					d.m[M_COMPCNT] = plus(col(cols, "numrecompilesschemachanges"), col(cols, "numrecompilesplanflushes"));
					d.extraSum.put("lockWaitMs",       col(cols, "lockwaittimediff"));
					d.extraSum.put("lockWaits",        col(cols, "lockwaitsdiff"));
					d.extraSum.put("sortTimeMs",       col(cols, "totalsorttimediff"));
					d.extraSum.put("sortSpills",       col(cols, "sortspilledcount"));
					d.extraMax.put("maxScanRows",      col(cols, "maxscanrows"));
					d.extraMax.put("maxQualReadRows",  col(cols, "maxqualifyingreadrows"));
					d.extraMax.put("maxQualWriteRows", col(cols, "maxqualifyingwriterows"));

					// Rows scanned vs rows that qualified (how much is filtered out): the Avg columns are averages since the statement
					// was cached (no Diff), weighted here by the executions of the sample, so the sums are estimates for the window (ASE 15.7+)
					String useDiff = col(cols, "usecountdiff");
					String avgScan = col(cols, "avgscanrows");
					String avgQRd  = col(cols, "avgqualifyingreadrows");
					String avgQWr  = col(cols, "avgqualifyingwriterows");
					if (useDiff != null && avgScan != null)
					{
						d.extraSum.put("scanRows", "CAST(" + avgScan + " AS DOUBLE) * " + useDiff);
						if (avgQRd != null) d.extraSum.put("qualReadRows",  "CAST(" + avgQRd + " AS DOUBLE) * " + useDiff);
						if (avgQWr != null) d.extraSum.put("qualWriteRows", "CAST(" + avgQWr + " AS DOUBLE) * " + useDiff);
					}
					creation = col(cols, "cacheddate");
					activity = gt0(d.m[M_EXECS]);
					spec.angleNotes.put("write", "The statement cache (monCachedStatement) has no write counters");
					spec.planLabel = "cached copies"; // SSQLID: one cached copy of the statement, not a plan hash
				}
				break;
			}
			case "oracle":
			{
				d.dbExpr   = col(cols, "con_name");
				d.keyExpr  = col(cols, "sql_id");
				d.planExpr = col(cols, "plan_hash_value");
				setText(d, conn, spec.dccBaseTable, cols, "sql_fulltext", false);

				String el    = div(col(cols, "elapsed_time"), 1000);
				String cpu   = div(col(cols, "cpu_time"),     1000);
				String waits = div(plus(col(cols, "user_io_wait_time"), col(cols, "application_wait_time"),
				                        col(cols, "concurrency_wait_time"), col(cols, "cluster_wait_time")), 1000);
				d.m[M_EXECS]   = col(cols, "executions");
				d.m[M_ELAPSED] = el;
				d.m[M_CPU]     = cpu;
				d.m[M_WAIT]    = waits == null ? minusPos(el, cpu)
				               : (el == null || cpu == null) ? waits
				               : "CASE WHEN " + waits + " <= 0 AND " + el + " > " + cpu + " THEN " + el + " - " + cpu + " ELSE " + waits + " END";
				d.m[M_LIO]     = col(cols, "buffer_gets");
				d.m[M_PIO]     = col(cols, "disk_reads");
				d.m[M_WRITE]   = col(cols, "direct_writes");
				d.m[M_SORT]    = col(cols, "sorts");
				d.m[M_COMPCNT] = col(cols, "parse_calls");
				d.m[M_ROWS]    = col(cols, "rows_processed");
				d.extraSum.put("userIoWaitMs",   div(col(cols, "user_io_wait_time"),     1000));
				d.extraSum.put("appWaitMs",      div(col(cols, "application_wait_time"), 1000));
				d.extraSum.put("concWaitMs",     div(col(cols, "concurrency_wait_time"), 1000));
				d.extraSum.put("clusterWaitMs",  div(col(cols, "cluster_wait_time"),     1000));
				d.extraSum.put("plsqlMs",        div(col(cols, "plsql_exec_time"),       1000));
				d.extraSum.put("pxServers",      col(cols, "px_servers_executions"));
				d.extraSum.put("physReadBytes",  col(cols, "physical_read_bytes"));
				d.extraSum.put("physWriteBytes", col(cols, "physical_write_bytes"));
				d.extraSum.put("fetches",        col(cols, "fetches"));
				d.extraSum.put("loads",          col(cols, "loads"));
				d.extraSum.put("invalidations",  col(cols, "invalidations"));
				String flt = col(cols, "first_load_time"); // 'YYYY-MM-DD/HH24:MI:SS'
				creation = flt == null ? null : "PARSEDATETIME(LEFT(" + flt + ", 19), 'yyyy-MM-dd/HH:mm:ss')";
				activity = orNotNull(gt0(d.m[M_EXECS]), gt0(col(cols, "elapsed_time")));
				break;
			}
			case "mysql":
			{
				d.dbExpr   = col(cols, "schemaname");
				d.userExpr = d.dbExpr;
				String dg  = col(cols, "digest");
				d.keyExpr  = dg == null ? null : "COALESCE(" + dg + ", '_truncated_digest_')";
				setText(d, conn, spec.dccBaseTable, cols, "digesttext",      false);
				setText(d, conn, spec.dccBaseTable, cols, "querysampletext", true);

				d.m[M_EXECS]   = col(cols, "execcount");
				d.m[M_ELAPSED] = col(cols, "totaltimems");
				d.m[M_CPU]     = col(cols, "cputimems");  // MySQL 8.0.28+ (performance_schema CPU timing), else not recorded
				d.m[M_WAIT]    = col(cols, "locktimems");
				d.m[M_LIO]     = col(cols, "rowsexamined");
				d.m[M_PIO]     = null;
				d.m[M_WRITE]   = col(cols, "rowsaffected");
				d.m[M_SORT]    = plus(col(cols, "sortrows"), col(cols, "tmpdisktables"));
				d.m[M_ROWS]    = col(cols, "rowssent");
				for (String[] x : new String[][] { {"tmpTables","tmptables"}, {"tmpDiskTables","tmpdisktables"}, {"sortMergePasses","sortmergepasses"},
						{"sortRows","sortrows"}, {"noIndexUsed","noindexused"}, {"noGoodIndexUsed","nogoodindexused"},
						{"fullScans","fullscans"}, {"fullJoins","fulljoins"}, {"errors","errors"}, {"warnings","warnings"} })
					d.extraSum.put(x[0], col(cols, x[1]));
				d.extraMax.put("maxTimeMs",   col(cols, "maxtimems"));
				d.extraMax.put("q95Ms",       col(cols, "quantile95ms"));
				d.extraMax.put("q99Ms",       col(cols, "quantile99ms"));
				d.extraMax.put("maxMemoryMb", col(cols, "maxmemorymb"));
				creation = col(cols, "firstseen");
				activity = orNotNull(gt0(d.m[M_EXECS]), gt0(d.m[M_ELAPSED]));
				spec.angleNotes.put("cpu",     "Not recorded: CPU time per digest needs MySQL 8.0.28 or later");
				spec.angleNotes.put("pio",     "performance_schema has no physical reads per statement digest");
				spec.angleNotes.put("compile", "performance_schema has no compilations per statement digest");
				break;
			}
			case "db2":
			{
				d.dbExpr   = col(cols, "package_schema");
				d.userExpr = d.dbExpr;
				d.objExpr  = col(cols, "package_name");
				d.keyExpr  = col(cols, "executable_id");
				setText(d, conn, spec.dccBaseTable, cols, "stmt_text", false);

				String el  = cols.containsKey("stmt_exec_time_ms") ? col(cols, "stmt_exec_time_ms") : col(cols, "total_act_time");
				String cpu = cols.containsKey("total_cpu_time_ms") ? col(cols, "total_cpu_time_ms") : div(col(cols, "total_cpu_time"), 1000);
				d.m[M_EXECS]   = col(cols, "num_executions");
				d.m[M_ELAPSED] = el;
				d.m[M_CPU]     = cpu;
				d.m[M_WAIT]    = cols.containsKey("total_act_wait_time_ms") ? col(cols, "total_act_wait_time_ms") : minusPos(el, cpu);
				d.m[M_LIO]     = col(cols, "logical_reads", "rows_read");
				d.m[M_PIO]     = col(cols, "physical_reads");
				d.m[M_WRITE]   = col(cols, "rows_modified");
				d.m[M_SORT]    = plus(col(cols, "total_sorts"), col(cols, "sort_overflows"));
				d.m[M_COMPCNT] = null; // MON_GET_PKG_CACHE_STMT has no compilation counter (PREP_TIME_MS is the last prepare: an extra)
				d.m[M_ROWS]    = col(cols, "rows_returned");
				d.extraSum.put("rowsRead",      col(cols, "rows_read"));
				d.extraSum.put("sortOverflows", col(cols, "sort_overflows"));
				d.extraSum.put("lockWaitMs",    col(cols, "lock_wait_time_ms"));
				d.extraSum.put("poolReadMs",    col(cols, "pool_read_time_ms"));
				d.extraSum.put("directReadMs",  col(cols, "direct_read_time_ms"));
				d.extraSum.put("logDiskWaitMs", col(cols, "log_disk_wait_time_ms"));
				d.extraSum.put("lockWaits",     col(cols, "lock_waits"));
				d.extraSum.put("lockTimeouts",  col(cols, "lock_timeouts"));
				d.extraSum.put("deadlocks",     col(cols, "deadlocks"));
				d.extraSum.put("lockEscals",    col(cols, "lock_escals"));
				d.extraSum.put("execErrors",    col(cols, "num_exec_with_error"));
				d.extraMax.put("maxExecMs",     col(cols, "stmt_exec_time_ms"));
				d.extraMax.put("maxPrepTimeMs", col(cols, "prep_time_ms"));
				d.extraStr.put("isolation",     col(cols, "effective_isolation"));
				activity = orNotNull(gt0(d.m[M_EXECS]), gt0(el));
				spec.angleNotes.put("compile", "The package cache has no compilation counter per sample (the prepare time is shown as an extra)");
				break;
			}
			case "hana":
			{
				d.dbExpr   = col(cols, "schema_name");
				d.userExpr = col(cols, "user_name");
				String sh  = col(cols, "statement_hash"), pid = col(cols, "plan_id");
				d.keyExpr  = sh == null ? pid : pid == null ? sh : "COALESCE(" + sh + ", CAST(" + pid + " AS VARCHAR))";
				d.planExpr = pid;
				setText(d, conn, spec.dccBaseTable, cols, "statement_string", false);

				d.m[M_EXECS]   = col(cols, "execution_count");
				d.m[M_ELAPSED] = div(col(cols, "total_execution_time"),     1000);
				d.m[M_CPU]     = null;
				d.m[M_WAIT]    = div(col(cols, "total_lock_wait_duration"), 1000);
				d.m[M_SORT]    = null;
				d.m[M_COMPCNT] = col(cols, "preparation_count");
				d.m[M_COMPMS]  = div(col(cols, "total_preparation_time"),   1000);
				d.m[M_ROWS]    = col(cols, "total_result_record_count");
				d.extraSum.put("cursorMs",        div(col(cols, "total_cursor_duration"), 1000));
				d.extraSum.put("lockWaitCount",   col(cols, "total_lock_wait_count"));
				d.extraSum.put("metaCacheMisses", col(cols, "total_metadata_cache_miss_count"));
				d.extraMax.put("maxPlanMemoryKb", div(col(cols, "plan_memory_size"), 1024)); // a size, not a counter: the largest
				d.extraStr.put("accessedTables",  col(cols, "accessed_table_names"));
				d.extraStr.put("tableTypes",      col(cols, "table_types"));
				creation = col(cols, "last_preparation_timestamp");
				activity = orNotNull(gt0(d.m[M_EXECS]), gt0(col(cols, "total_execution_time")));
				spec.angleNotes.put("cpu",  "The plan cache (M_SQL_PLAN_CACHE) has no CPU time");
				spec.angleNotes.put("sort", "The plan cache has no sort or spill counters (the plan memory size is shown as an extra)");
				break;
			}
			default:
				return null;
		}
		if (d.keyExpr == null)
			return null;
		d.extraSum.values().removeIf(v -> v == null);
		d.extraMax.values().removeIf(v -> v == null);
		d.extraStr.values().removeIf(v -> v == null);
		if (d.planExpr != null && ! "ase".equals(spec.vendorKey))
			spec.planChangeSupported = true;
		// ASE Statement Cache: its object name is the cache's own name (*ss0123_4567ss*), not a procedure
		if (d.objExpr != null && ! ("ase".equals(spec.vendorKey) && ! "sqlcap".equals(spec.selectedSource)))
			spec.objectFilterSupported = true;

		// New diff rows: a statement that was not in the previous sample has its absolute counters as the "diff"
		boolean hasNewRows = !"sqlcap".equals(spec.selectedSource);
		String rowState  = hasNewRows ? col(cols, "cmrowstate")       : null;
		String legacyNew = hasNewRows ? col(cols, "cmnewdiffraterow") : null;
		d.newRowFlag = rowState  != null ? "(" + conn.toBitAnd(rowState, CountersModel.ROW_STATE__IS_DIFF_OR_RATE_ROW) + " <> 0)"
		             : legacyNew != null ? "(" + legacyNew + " <> 0)"
		             : null;
		if ("sqlserver".equals(spec.vendorKey) && d.newRowFlag != null)
			d.m[M_COMPCNT] = "CASE WHEN " + d.newRowFlag + " THEN 1 ELSE 0 END";

		// "Source:" of each metric (tooltips): written by hand where the expression is a CASE, else made from the expression itself
		String srcPrefix = spec.tableName + (spec.sourceView != null ? " (" + spec.sourceView + ")" : "") + ": ";
		if ("sqlserver".equals(spec.vendorKey) && d.newRowFlag != null)
			spec.angleSources.putIfAbsent("compile", srcPrefix + "plans compiled in the period: a plan_handle / plan_generation_num that was not in the previous sample (a new row)");
		if ("sqlcap".equals(spec.selectedSource))
		{
			spec.angleSources.putIfAbsent("execs",   srcPrefix + "one row per captured execution");
			spec.angleSources.putIfAbsent("compile", srcPrefix + "executions with QueryOptimizationTime > 0, and the sum of QueryOptimizationTime");
		}
		if ("oracle".equals(spec.vendorKey) && d.m[M_WAIT] != null && d.m[M_WAIT].startsWith("CASE"))
			spec.angleSources.putIfAbsent("wait", srcPrefix + "(user_io_wait_time + application_wait_time + concurrency_wait_time + cluster_wait_time) / 1000; elapsed_time - cpu_time when those are 0");
		String[][] angleOfMeasure = { {"execs","execs"}, {"elapsed","elapsed"}, {"cpu","cpu"}, {"wait","wait"}, {"lio","lio"}, {"pio","pio"},
				{"write","write"}, {"sort","sort"}, {"compCnt","compile"}, {"rows","rows"} };
		for (String[] am : angleOfMeasure)
		{
			int i = Arrays.asList(MEASURES).indexOf(am[0]);
			String txt = sourceText(d.m[i]);
			if (txt != null)
				spec.angleSources.putIfAbsent(am[1], srcPrefix + txt);
		}
		if (d.m[M_COMPCNT] == null && d.m[M_COMPMS] != null)
			spec.angleSources.putIfAbsent("compile", srcPrefix + sourceText(d.m[M_COMPMS]));
		for (Map.Entry<String, String> e : d.extraSum.entrySet())
			if (e.getValue() != null)
				spec.extraSources.putIfAbsent(e.getKey(), srcPrefix + sourceText(e.getValue()));
		for (Map.Entry<String, String> e : d.extraMax.entrySet())
			if (e.getValue() != null)
				spec.extraSources.putIfAbsent(e.getKey(), srcPrefix + "the largest " + sourceText(e.getValue()) + " in the window");
		for (Map.Entry<String, String> e : d.extraStr.entrySet())
			if (e.getValue() != null)
				spec.extraSources.putIfAbsent(e.getKey(), srcPrefix + sourceText(e.getValue()));
		if (spec.extraSources.containsKey("dopSum"))
			spec.extraSources.putIfAbsent("avgDop", spec.extraSources.get("dopSum") + ", divided by the executions");
		if (creation != null)
		{
			d.compiledInWinExpr  = "CASE WHEN " + creation + " >= ? THEN 1 ELSE 0 END";
			d.compiledInWinParam = new Timestamp(req.startTs.getTime() - 600_000L);
		}

		StringBuilder w = new StringBuilder();
		if (activity != null)
			w.append(" AND (").append(activity).append(")");
		if (d.newRowFlag != null && !"all".equals(req.newRowsMode))
		{
			// auto: a new row counts if the statement was compiled within 10 minutes before the sample (it did that work now), strict: never
			if ("auto".equals(req.newRowsMode) && creation != null)
			{
				w.append(" AND (NOT ").append(d.newRowFlag)
				 .append(" OR (").append(creation).append(" >= DATEADD(SECOND, -600, ").append(d.tsCol).append(")")
				 .append(" AND ").append(creation).append(" >= ?))");
				d.whereParams.add(new Timestamp(req.startTs.getTime() - 60_000L));
			}
			else
				w.append(" AND NOT ").append(d.newRowFlag);
		}
		if (req.excludeOwnSql)
		{
			String own = textCond(d, TopSqlServlet::ownSqlCond);
			if (own != null)
				w.append(" AND NOT COALESCE(").append(own).append(", FALSE)");

			// SQL Server: the marker comment is only in the batch's FIRST statement, the other statements of the batch have
			// their own text (without it) but the same plan_handle: leave out every statement of a batch that has the marker
			if (own != null && "sqlserver".equals(spec.vendorKey) && d.handleExpr != null)
			{
				w.append(" AND NOT COALESCE(").append(d.handleExpr).append(" IN (SELECT ").append(d.handleExpr).append(" FROM ").append(d.table)
				 .append(" WHERE ").append(d.tsCol).append(" >= ? AND ").append(d.tsCol).append(" <= ? AND ").append(own).append("), FALSE)");
				d.whereParams.add(req.startTs);
				d.whereParams.add(req.endTs);
			}
		}
		d.whereNoUser = w.toString();
		d.whereNoUserParams.addAll(d.whereParams);

		// Users: only when the table has a user column of its own (MySQL / Db2 have only the schema, which is the Database filter)
		if (d.userExpr != null && !d.userExpr.equals(d.dbExpr))
		{
			spec.userFilterSupported = true;
			w.append(userCond(d.userExpr, req, d.whereParams));
		}
		d.where = w.toString();

		if (StringUtil.hasValue(req.search))
		{
			String hit = textCond(d, c -> "LOWER(" + c + ") LIKE ?");
			if (hit != null)
			{
				d.searchCase = "CASE WHEN " + hit + " THEN 1 ELSE 0 END";
				d.searchParams.add("%" + req.search.toLowerCase(Locale.ROOT) + "%");
			}
		}

		// The angles this day records
		for (String[] am : ANGLE_MEASURE)
		{
			int mi = Arrays.asList(MEASURES).indexOf(am[1]);
			boolean rec = d.m[mi] != null || ("compile".equals(am[0]) && d.m[M_COMPMS] != null);
			if (rec)
				spec.recordedAngles.add(am[0]);
		}
		if (d.m[M_ROWS] != null)
			spec.rowsRecorded = true;
		return d;
	}

	private static String gt0(String expr)
	{
		return expr == null ? null : expr + " > 0";
	}

	private static String orNotNull(String a, String b)
	{
		return a == null ? b : b == null ? a : a + " OR " + b;
	}

	/** Sets the text (or sample text) columns: the $dcc$ hash column + its dictionary table, else the plain column */
	private static void setText(DaySql d, DbxConnection conn, String dccBase, Map<String, String> cols, String colLower, boolean sample)
	{
		String hashCol  = cols.get(colLower + "$dcc$");
		String dccTable = hashCol == null ? null : resolveDccTable(conn, dccBase, hashCol);
		String plainCol = cols.get(colLower);
		if (sample)
		{
			d.sampleHashCol  = dccTable != null ? "[" + hashCol  + "]" : null;
			d.sampleDccTable = dccTable != null ? "[" + dccTable + "]" : null;
			d.samplePlainCol = dccTable == null && plainCol != null ? "[" + plainCol + "]" : null;
		}
		else
		{
			d.textHashCol  = dccTable != null ? "[" + hashCol  + "]" : null;
			d.textDccTable = dccTable != null ? "[" + dccTable + "]" : null;
			d.textPlainCol = dccTable == null && plainCol != null ? "[" + plainCol + "]" : null;
		}
	}

	/** SQL boolean: the statement's SQL text matches (e.g. "LIKE '%x%'"), null if the table has no SQL text */
	private static String textCond(DaySql d, java.util.function.Function<String, String> condOnText)
	{
		if (d.textHashCol != null)
			return d.textHashCol + " IN (SELECT [hashId] FROM " + d.textDccTable + " WHERE " + condOnText.apply("[colVal]") + ")";
		if (d.textPlainCol != null)
			return condOnText.apply(d.textPlainCol);
		return null;
	}

	/**
	 * SQL boolean: DbxTune's own monitoring SQL. The CMs mark their SQL with a comment: "/* SqlServerTune:CmXxx *&#47;"
	 * (${cmCollectorName}), "/* SqlServerTune:CounterSample... *&#47;", or "/* CmXxx *&#47;" (no tool name).
	 */
	private static String ownSqlCond(String textExpr)
	{
		return "(" + textExpr + " LIKE '%Tune:%' OR " + textExpr + " LIKE '%/* Cm%')";
	}

	/**
	 * The SUM() of every measure and extra: [m_&lt;measure&gt;], [x_&lt;extra&gt;], [xmax_&lt;extra&gt;].
	 * Each row counts as at least 0: a diff counter the DBMS lowered (ASE's SortSpilledCount, recorded with negativeDiffCountersToZero=false)
	 * would otherwise take away from the other rows, and the total could even go negative.
	 */
	private static String sumList(DaySql d, boolean withStrings)
	{
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < MEASURES.length; i++)
			sb.append(", ").append(d.m[i] == null ? "0" : "COALESCE(SUM(GREATEST(" + d.m[i] + ", 0)), 0)").append(" AS [m_").append(MEASURES[i]).append("]");
		for (Map.Entry<String, String> e : d.extraSum.entrySet())
			sb.append(", COALESCE(SUM(GREATEST(").append(e.getValue()).append(", 0)), 0) AS [x_").append(e.getKey()).append("]");
		for (Map.Entry<String, String> e : d.extraMax.entrySet())
			sb.append(", MAX(").append(e.getValue()).append(") AS [xmax_").append(e.getKey()).append("]");
		if (withStrings)
			for (Map.Entry<String, String> e : d.extraStr.entrySet())
				sb.append(", MAX(").append(e.getValue()).append(") AS [xstr_").append(e.getKey()).append("]");
		return sb.toString();
	}

	private static double[] readMeasures(ColIndex idx, ResultSet rs) throws SQLException
	{
		double[] v = new double[MEASURES.length];
		for (int i = 0; i < MEASURES.length; i++)
			v[i] = idx.getDouble(rs, "m_" + MEASURES[i]);
		return v;
	}

	/** The bucket number of a row: whole buckets since the (aligned) start of the period */
	private static String bucketExpr(DaySql d, long alignedStartMs, int bucketSec)
	{
		String start = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(new Date(alignedStartMs));
		return "(DATEDIFF(SECOND, TIMESTAMP '" + start + "', " + d.tsCol + ") / " + bucketSec + ")";
	}

	private static String dbSel(DaySql d)
	{
		return d.dbExpr != null ? d.dbExpr : "CAST(NULL AS VARCHAR)";
	}

	private static String groupKeys(DaySql d)
	{
		return d.dbExpr != null ? d.dbExpr + ", " + d.keyExpr : d.keyExpr;
	}

	private static PreparedStatement prepare(DbxConnection conn, String sql) throws SQLException
	{
		PreparedStatement ps = conn.prepareStatement(conn.quotifySqlString(sql));
		ps.setQueryTimeout(QUERY_TIMEOUT_SEC);
		ps.setFetchSize(2000);
		return ps;
	}

	/**
	 * How often the CM sampled in the period (seconds), from MonSessionSampleDetailes (one row per CM and sample, a small table).
	 * 0 = unknown (ASE SQL Capture: one row per statement, not samples).
	 */
	private static int resolveSampleIntervalSec(List<DayConnection> dayConns, VendorSpec spec, TopSqlRequest req)
	{
		if (!"SessionSampleTime".equals(spec.timeCol) || spec.tableName == null || !spec.tableName.endsWith("_diff"))
			return 0;
		String cmName = spec.tableName.substring(0, spec.tableName.length() - "_diff".length());
		long samples = 0, minMs = Long.MAX_VALUE, maxMs = Long.MIN_VALUE;
		for (DayConnection dc : dayConns)
		{
			if (dc.conn == null)
				continue;
			String sql = "SELECT COUNT(*), MIN([SessionSampleTime]), MAX([SessionSampleTime]) FROM [MonSessionSampleDetailes]"
			           + " WHERE [CmName] = ? AND [diffRows] > 0 AND [SessionSampleTime] >= ? AND [SessionSampleTime] <= ?";
			try (PreparedStatement ps = prepare(dc.conn, sql))
			{
				ps.setString(1, cmName);
				ps.setTimestamp(2, req.startTs);
				ps.setTimestamp(3, req.endTs);
				try (ResultSet rs = ps.executeQuery())
				{
					if (rs.next() && rs.getTimestamp(2) != null)
					{
						samples += rs.getLong(1);
						minMs = Math.min(minMs, rs.getTimestamp(2).getTime());
						maxMs = Math.max(maxMs, rs.getTimestamp(3).getTime());
					}
				}
			}
			catch (SQLException ex)
			{
				_logger.debug("TopSqlServlet: sample interval of '" + cmName + "' not read: " + ex.getMessage());
			}
		}
		return samples < 2 ? 0 : (int) ((maxMs - minMs) / 1000L / (samples - 1));
	}

	/**
	 * " AND user IN (?,..) AND (user IS NULL OR user NOT IN (?,..))" for the request's users / excludeUsers, "" when none; the values are added to params
	 */
	private static String userCond(String userExpr, TopSqlRequest req, List<Object> params)
	{
		StringBuilder sb = new StringBuilder();
		if (!req.users.isEmpty())
		{
			sb.append(" AND ").append(userExpr).append(" IN (").append(String.join(",", Collections.nCopies(req.users.size(), "?"))).append(")");
			params.addAll(req.users);
		}
		if (!req.excludeUsers.isEmpty())
		{
			sb.append(" AND (").append(userExpr).append(" IS NULL OR ").append(userExpr).append(" NOT IN (").append(String.join(",", Collections.nCopies(req.excludeUsers.size(), "?"))).append("))");
			params.addAll(req.excludeUsers);
		}
		return sb.toString();
	}

	/** The users of one day file in the period (without the users filter, so the page can offer all of them), with their executions */
	private static void queryDayUsers(DbxConnection conn, DaySql d, TopSqlRequest req, Map<String, Long> users)
	throws SQLException, IOException
	{
		String execs = d.m[M_EXECS] != null ? "SUM(" + d.m[M_EXECS] + ")" : "COUNT(*)";
		String sql = "SELECT " + d.userExpr + " AS [k_user], " + execs + " AS [k_execs]"
				+ " FROM " + d.table
				+ " WHERE " + d.tsCol + " >= ? AND " + d.tsCol + " <= ?" + d.whereNoUser
				+ " GROUP BY " + d.userExpr;
		try (PreparedStatement ps = prepare(conn, sql))
		{
			int p = 1;
			ps.setTimestamp(p++, req.startTs);
			ps.setTimestamp(p++, req.endTs);
			for (Object o : d.whereNoUserParams) ps.setObject(p++, o);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					String u = rs.getString(1);
					if (StringUtil.hasValue(u))
						users.merge(u, rs.getLong(2), Long::sum);
				}
			}
		}
	}

	/**
	 * One read of the day file: GROUP BY (db, key, plan, bucket) with the summed measures. In Java the rows give
	 * the statements' totals, the timeline, the sparklines and the per-plan figures (the plan changes).
	 * @return the number of sample rows read
	 */
	private static long queryDay(DbxConnection conn, DaySql d, TopSqlRequest req, VendorSpec spec, long alignedStartMs, int bucketSec, int bucketCount,
			TimelineBucket[] timeline, Map<String, StatementAgg> stmtMap, Set<String> seenDatabases, boolean markFirstBucketRollover)
	throws SQLException, IOException
	{
		String bucket = bucketExpr(d, alignedStartMs, bucketSec);
		String plan   = d.planExpr != null ? d.planExpr : "CAST(NULL AS VARCHAR)";
		String ck     = d.compileKeyExpr;
		String sql = "SELECT " + dbSel(d) + " AS [k_db], " + d.keyExpr + " AS [k_key], " + plan + " AS [k_plan], " + bucket + " AS [k_b]"
				+ ", MAX(" + nz(d.objExpr)       + ") AS [k_obj]"
				+ ", MAX(" + nz(d.userExpr)      + ") AS [k_user]"
				+ ", MAX(" + nz(d.textHashCol)   + ") AS [k_text]"
				+ ", MAX(" + nz(d.sampleHashCol) + ") AS [k_sample]"
				+ ", MAX(" + nz(d.handleExpr)    + ") AS [k_handle]"
				+ ", " + (ck != null ? "LISTAGG(DISTINCT " + ck + ", ',') WITHIN GROUP (ORDER BY " + ck + ")" : "NULL") + " AS [k_cks]"
				+ ", " + (d.newRowFlag != null ? "SUM(CASE WHEN " + d.newRowFlag + " THEN 1 ELSE 0 END)" : "0") + " AS [k_new]"
				+ ", " + (d.compiledInWinExpr != null ? "MAX(" + d.compiledInWinExpr + ")" : "0") + " AS [k_crnew]"
				+ ", " + (d.searchCase != null ? "MAX(" + d.searchCase + ")" : "0") + " AS [k_hit]"
				+ ", COUNT(*) AS [k_samples], MIN(" + d.tsCol + ") AS [k_first], MAX(" + d.tsCol + ") AS [k_last]"
				+ sumList(d, true)
				+ " FROM " + d.table
				+ " WHERE " + d.tsCol + " >= ? AND " + d.tsCol + " <= ?" + d.where
				+ " GROUP BY " + groupKeys(d) + (d.planExpr != null ? ", " + d.planExpr : "") + ", " + bucket;

		long rowsRead    = 0;
		int  firstBucket = Integer.MAX_VALUE;
		try (PreparedStatement ps = prepare(conn, sql))
		{
			int p = 1;
			if (d.compiledInWinParam != null) ps.setTimestamp(p++, d.compiledInWinParam);
			for (Object o : d.searchParams) ps.setObject(p++, o);
			ps.setTimestamp(p++, req.startTs);
			ps.setTimestamp(p++, req.endTs);
			for (Object o : d.whereParams)  ps.setObject(p++, o);

			try (ResultSet rs = ps.executeQuery())
			{
				ColIndex idx = new ColIndex(rs.getMetaData());
				while (rs.next())
				{
					String key = nullToEmpty(idx.getHexOrString(rs, "k_key"));
					if (key.isEmpty())
						continue;
					String db     = nullToEmpty(idx.getString(rs, "k_db"));
					String rowObj = nullToEmpty(idx.getString(rs, "k_obj"));
					StatementAgg sa = getOrCreateStmt(stmtMap, seenDatabases, db, key,
							nullToEmpty(idx.getString(rs, "k_user")), rowObj, "", "");
					if (sa.rawKey == null)
						sa.rawKey = idx.getObject(rs, "k_key");

					int       b       = clampBucket(idx.getLong(rs, "k_b"), bucketCount);
					long      samples = idx.getLong(rs, "k_samples");
					Timestamp f       = idx.getTimestamp(rs, "k_first");
					Timestamp l       = idx.getTimestamp(rs, "k_last");
					long      fMs     = f == null ? 0 : f.getTime();
					long      lMs     = l == null ? 0 : l.getTime();
					double[]  v       = readMeasures(idx, rs);
					String    planId  = nullToEmpty(idx.getHexOrString(rs, "k_plan"));
					String    handle  = d.handleExpr != null
							? nullToEmpty(idx.getHexOrString(rs, "k_handle"))
							: vendorPlanHandle(spec, key, planId, rowObj.isEmpty() ? sa.objectName : rowObj);
					boolean   hasNew  = idx.getLong(rs, "k_new") > 0;
					boolean   crInWin = hasNew || idx.getLong(rs, "k_crnew") > 0;

					sa.addTotals(v, samples, fMs, lMs);
					sa.addBucket(b, planId, handle, v, fMs, lMs, crInWin);
					rowsRead   += samples;
					firstBucket = Math.min(firstBucket, b);

					TimelineBucket tb = timeline[b];
					tb.elapsedMs += Math.max(0d, v[M_ELAPSED]);
					tb.cpuMs     += Math.max(0d, v[M_CPU]);
					tb.waitMs    += Math.max(0d, v[M_WAIT]);
					tb.lio       += Math.max(0L, Math.round(v[M_LIO]));
					tb.pio       += Math.max(0L, Math.round(v[M_PIO]));
					tb.execs     += Math.max(0L, Math.round(v[M_EXECS]));

					for (String x : d.extraSum.keySet())
					{
						double xv = idx.getDouble(rs, "x_" + x);
						if (xv != 0d)
						{
							sa.extraSums.merge(x, xv, Double::sum);
							sa.extraBuckets.computeIfAbsent(x, k -> new HashMap<>()).merge(b, xv, Double::sum);
						}
					}
					for (String x : d.extraMax.keySet())
					{
						double xv = idx.getDouble(rs, "xmax_" + x);
						if (xv != 0d)
							sa.extraSums.merge(x, xv, Math::max);
					}
					for (String x : d.extraStr.keySet())
						sa.setExtraStrIfEmpty(x, idx.getString(rs, "xstr_" + x));

					// SQL Server compilations: track earliest bucket of each distinct plan_handle#plan_generation_num
					String cks = idx.getString(rs, "k_cks");
					if (StringUtil.hasValue(cks))
						for (String ckv : cks.split(","))
							if (!ckv.isEmpty())
							{
								sa.compileKeys.add(ckv);
								sa.compileKeyFirstBucket.merge(ckv, b, Math::min);
							}

					if (hasNew)
					{
						sa.newlyCompiled = true;
						sa.newRowBuckets.add(b);
					}
					if (idx.getLong(rs, "k_hit") > 0) sa.searchHit     = true;
					if (sa.textHash  .isEmpty()) sa.textHash   = nullToEmpty(idx.getString(rs, "k_text"));
					if (sa.sampleHash.isEmpty()) sa.sampleHash = nullToEmpty(idx.getString(rs, "k_sample"));
					if (sa.planHandle.isEmpty()) sa.planHandle = handle;
					if (sa.topPlanId .isEmpty()) sa.topPlanId  = planId;
				}
			}
		}
		if (markFirstBucketRollover && firstBucket != Integer.MAX_VALUE)
			timeline[firstBucket].rollover = true;
		return rowsRead;
	}

	/**
	 * SQL Server plan-cache compilation count & sparkline alignment:
	 *  - The earliest seen plan_handle#pgn counts as 1 compilation only if it entered cache inside this window (newRowBuckets),
	 *    avoiding false compiles from high PK plan_generation_num values on pre-existing cached plans.
	 *  - Every subsequent distinct plan_handle#pgn counts as 1 compilation in the bucket where it first appeared,
	 *    without double-counting if that recompile also had k_new > 0.
	 */
	private static void finalizeSqlServerCompiles(Iterable<StatementAgg> stmts)
	{
		for (StatementAgg sa : stmts)
		{
			sa.bucketCompCnt.clear();
			sa.compileCount = 0L;
			if (!sa.compileKeyFirstBucket.isEmpty())
			{
				List<Map.Entry<String, Integer>> ordered = new ArrayList<>(sa.compileKeyFirstBucket.entrySet());
				ordered.sort(Comparator.comparingInt(Map.Entry::getValue));
				for (int i = 0; i < ordered.size(); i++)
				{
					int b = ordered.get(i).getValue();
					if (i == 0 && !sa.newRowBuckets.contains(b))
						continue;
					sa.compileCount++;
					sa.bucketCompCnt.merge(b, 1L, Long::sum);
				}
			}
			else if (!sa.newRowBuckets.isEmpty())
			{
				for (int b : sa.newRowBuckets)
				{
					sa.compileCount++;
					sa.bucketCompCnt.merge(b, 1L, Long::sum);
				}
			}
		}
	}

	private static String nz(String expr)
	{
		return expr != null ? expr : "NULL";
	}

	private static int clampBucket(long b, int bucketCount)
	{
		return (int) Math.max(0L, Math.min(bucketCount - 1, b));
	}

	/** The statements of the list that are stored in this table (in-flight-only statements have no key here), by their composite key */
	private static Map<String, StatementAgg> keyedForQuery(List<StatementAgg> list)
	{
		Map<String, StatementAgg> m = new LinkedHashMap<>();
		for (StatementAgg sa : list)
			if (sa.rawKey != null)
				m.put(sa.key, sa);
		return m;
	}

	/** The SQL text of the top N in one day file: from the $dcc$ dictionary (by hash), else the plain text column */
	private static void queryTopNTextsForDay(DbxConnection conn, DaySql d, TopSqlRequest req, List<StatementAgg> topList)
	throws SQLException, IOException
	{
		readTexts(conn, d, req, topList, false);
		readTexts(conn, d, req, topList, true);
	}

	/**
	 * SQL Server Plan Cache, the top N: how many texts (sql_handle) each query_hash had in one day file, i.e. its literal SQL variants.
	 * A distinct count can't be added up over days: the largest day is kept (so it is "at least").
	 */
	private static void queryTopNVariantsForDay(DbxConnection conn, DaySql d, TopSqlRequest req, List<StatementAgg> topList)
	throws SQLException, IOException
	{
		if (d.variantExpr == null)
			return;
		Map<String, StatementAgg> top = keyedForQuery(topList);
		if (top.isEmpty())
			return;
		String sql = "SELECT " + dbSel(d) + " AS [k_db], " + d.keyExpr + " AS [k_key], COUNT(DISTINCT " + d.variantExpr + ") AS [k_variants]"
				+ " FROM " + d.table
				+ " WHERE " + d.tsCol + " >= ? AND " + d.tsCol + " <= ?" + d.where
				+ " GROUP BY " + groupKeys(d); // all keys (a few hundred rows): faster than an IN list of the top N, which costs H2 more than the scan
		try (PreparedStatement ps = prepare(conn, sql))
		{
			int p = 1;
			ps.setTimestamp(p++, req.startTs);
			ps.setTimestamp(p++, req.endTs);
			for (Object o : d.whereParams)     ps.setObject(p++, o);
			try (ResultSet rs = ps.executeQuery())
			{
				ColIndex idx = new ColIndex(rs.getMetaData());
				while (rs.next())
				{
					String key = nullToEmpty(idx.getHexOrString(rs, "k_key"));
					String db  = nullToEmpty(idx.getString(rs, "k_db"));
					StatementAgg sa = top.get((StringUtil.hasValue(db) ? db + "|" : "") + key);
					if (sa != null)
						sa.variantCount = Math.max(sa.variantCount, idx.getLong(rs, "k_variants"));
				}
			}
		}
	}

	private static void readTexts(DbxConnection conn, DaySql d, TopSqlRequest req, List<StatementAgg> topList, boolean sample)
	throws SQLException, IOException
	{
		String dccTable = sample ? d.sampleDccTable : d.textDccTable;
		String plainCol = sample ? d.samplePlainCol : d.textPlainCol;

		if (dccTable != null)
		{
			Map<String, List<StatementAgg>> byHash = new LinkedHashMap<>();
			for (StatementAgg sa : topList)
			{
				String h = sample ? sa.sampleHash : sa.textHash;
				String t = sample ? sa.sampleText : sa.sqlText;
				if (StringUtil.hasValue(h) && !usableText(t))
					byHash.computeIfAbsent(h, k -> new ArrayList<>()).add(sa);
			}
			if (byHash.isEmpty())
				return;
			String sql = "SELECT [hashId], [colVal] FROM " + dccTable + " WHERE [hashId] IN (" + String.join(",", Collections.nCopies(byHash.size(), "?")) + ")";
			try (PreparedStatement ps = prepare(conn, sql))
			{
				int p = 1;
				for (String h : byHash.keySet()) ps.setString(p++, h);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						String txt = readClobOrString(rs, 2);
						List<StatementAgg> l = byHash.get(rs.getString(1));
						if (l != null && usableText(txt))
							for (StatementAgg sa : l)
								putText(sa, txt, sample);
					}
				}
			}
		}
		else if (plainCol != null)
		{
			Map<String, StatementAgg> top = keyedForQuery(topList);
			top.values().removeIf(sa -> usableText(sample ? sa.sampleText : sa.sqlText));
			if (top.isEmpty())
				return;
			String sql = "SELECT " + dbSel(d) + " AS [k_db], " + d.keyExpr + " AS [k_key], MAX(CAST(LEFT(" + plainCol + ", " + SQL_FULL_MAX_LEN + ") AS VARCHAR(" + SQL_FULL_MAX_LEN + "))) AS [k_text]"
					+ " FROM " + d.table
					+ " WHERE " + d.tsCol + " >= ? AND " + d.tsCol + " <= ? AND " + plainCol + " IS NOT NULL"
					+ " AND " + d.keyExpr + " IN (" + String.join(",", Collections.nCopies(top.size(), "?")) + ")"
					+ " GROUP BY " + groupKeys(d);
			try (PreparedStatement ps = prepare(conn, sql))
			{
				int p = 1;
				ps.setTimestamp(p++, req.startTs);
				ps.setTimestamp(p++, req.endTs);
				for (StatementAgg sa : top.values()) ps.setObject(p++, sa.rawKey);
				try (ResultSet rs = ps.executeQuery())
				{
					ColIndex idx = new ColIndex(rs.getMetaData());
					while (rs.next() && !top.isEmpty())
					{
						String key = nullToEmpty(idx.getHexOrString(rs, "k_key"));
						String db  = nullToEmpty(idx.getString(rs, "k_db"));
						String txt = idx.getString(rs, "k_text");
						StatementAgg sa = top.get((StringUtil.hasValue(db) ? db + "|" : "") + key);
						if (sa != null && usableText(txt))
						{
							putText(sa, txt, sample);
							top.remove(sa.key);
						}
					}
				}
			}
		}
	}

	private static void putText(StatementAgg sa, String txt, boolean sample)
	{
		if (sample)
			sa.sampleText = truncate(txt, SQL_FULL_MAX_LEN);
		else
			sa.sqlText    = truncate(txt, SQL_FULL_MAX_LEN);
	}

	/** A real SQL text: not empty, not an unresolved dictionary hash, not the "Property: ... is false" note of a CM that does not sample the text */
	private static boolean usableText(String s)
	{
		if (StringUtil.isNullOrBlank(s) || isLikelyRawDigestHash(s))
			return false;
		String t = s.trim();
		return !(t.startsWith("Property: ") && t.endsWith(" is false."));
	}

	/** DbxTune's own monitoring SQL: the CMs put "/* &lt;AppName&gt;:&lt;CmName&gt; *&#47;" in their SQL (${cmCollectorName}) */
	private static boolean isOwnSql(String sqlText)
	{
		return sqlText != null && (sqlText.contains("Tune:") || sqlText.contains("/* Cm"));
	}

	/** The plan handle the 'detail' action looks a plan up with, for the vendors that store no handle */
	private static String vendorPlanHandle(VendorSpec spec, String stmtId, String planId, String objectName)
	{
		switch (spec.vendorKey)
		{
			case "ase":
				if ("sqlcap".equals(spec.selectedSource))
					return StringUtil.hasValue(objectName) && objectName.startsWith("*") ? objectName : planId;
				return objectName;
			case "oracle":
				return StringUtil.hasValue(planId) && !"0".equals(planId) ? stmtId + "_" + planId : stmtId;
			case "hana":
				return planId;
			case "sqlserver":
				return "";
			default:
				return stmtId;
		}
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
			for (String candDcc : new String[] { "lastknownsqltext$dcc$", "lastknownsql$dcc$", "last_known_sql_statement$dcc$", "monsqltext$dcc$", "dbccsqltext$dcc$", "sqltext$dcc$", "sql_text$dcc$", "query$dcc$" })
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

						// Postgres: the CM also has 'idle in transaction' sessions, their statement is not running
						boolean isPostgres = "postgres".equals(spec.vendorKey);
						if (isPostgres && idx.hasCol("state") && !"active".equalsIgnoreCase(nullToEmpty(idx.getString(rs, "state")).trim()))
							continue;
						// SQL Server / ASE: BLOCKER and HOLDING-LOCKS rows have the session's last batch, it is not running
						if (idx.hasCol("monsource") && !"ACTIVE".equalsIgnoreCase(nullToEmpty(idx.getString(rs, "monsource")).trim()))
							continue;

						String sqlText = firstNonBlankActiveSql(idx, rs, activeDccMaps, activeSqlTextCols(spec.vendorKey));
						if (StringUtil.isNullOrBlank(sqlText))
							continue;

						String dbname = firstNonBlank(idx, rs,
								"dbname", "datname", "database_name", "schemaname", "con_name", "schema_name", "package_schema");
						String stmtId = firstNonBlank(idx, rs,
								"query_hash", "queryid", "query_id", "sql_id", "digest", "executable_id", "statement_hash");
						boolean aseCacheId = false;
						if (StringUtil.isNullOrBlank(stmtId) && "ase".equals(spec.vendorKey) && "cache".equals(spec.selectedSource))
						{
							stmtId     = aseStmtCacheHashkey(firstNonBlank(idx, rs, "procname")); // the Statement Cache rows are keyed on the Hashkey
							aseCacheId = StringUtil.hasValue(stmtId);
						}
						if (StringUtil.isNullOrBlank(stmtId) || "0".equals(stmtId.trim())) // Postgres: query_id 0/NULL = not computed (compute_query_id off, or PG < 14)
							stmtId = "active_" + Integer.toHexString(sqlText.trim().hashCode());

						double elapMs = firstPositiveDouble(idx, rs,
								"exec_elapsed_time_ms", "elapsed_ms", "total_elapsed_time", "elapsetime", "time_ms", "stmt_exec_time_ms", "exectimeinms");
						if (elapMs <= 0d && isPostgres)
							elapMs = firstPositiveDouble(idx, rs, "stmnt_last_exec_sec") * 1000d; // active: seconds since query_start
						double cpuMs  = firstPositiveDouble(idx, rs,
								"exec_cpu_time", "cputime", "cpu_time", "total_cpu_time_ms");
						double waitMs = firstPositiveDouble(idx, rs,
								"exec_wait_time", "waittime", "wait_time");
						if (waitMs <= 0d && elapMs > cpuMs && !isPostgres) // Postgres: no CPU time, and 'wait' is block I/O time there
							waitMs = elapMs - cpuMs;
						long lio = (long) firstPositiveDouble(idx, rs,
								"exec_logical_reads", "logicalreads", "logical_reads", "shared_blks_hit", "buffer_gets");
						long pio = (long) firstPositiveDouble(idx, rs,
								"exec_physical_reads", "physicalreads", "physical_reads", "shared_blks_read", "disk_reads");

						// Skip tiny sub-second active snapshots when merging on top of plan-cache CMs
						if (!onlyActiveSource && elapMs < 1000d)
							continue;

						// the users filter: the session's user (sessions with no user column are kept, but not when only some users are asked for)
						if (!req.users.isEmpty() || !req.excludeUsers.isEmpty())
						{
							String user = firstNonBlank(idx, rs, "usename", "login", "loginname", "username", "user_name");
							if (!req.users.isEmpty() && (user == null || !req.users.contains(user)))
								continue;
							if (user != null && req.excludeUsers.contains(user))
								continue;
						}

						String compositeKey = (StringUtil.hasValue(dbname) ? dbname + "|" : "") + stmtId;
						if (aseCacheId && !stmtMap.containsKey(compositeKey)) // a running cached statement is in tempdb, its Statement Cache row in the user's database
						{
							for (String k : stmtMap.keySet())
							{
								if (k.endsWith("|" + stmtId))
								{
									compositeKey = k;
									break;
								}
							}
						}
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

	/** CmActiveStatements_abs SQL text columns (lower case), first found wins: { dictionary compressed column (or null), plain column } */
	private static final String[][] ACTIVE_SQL_TEXT_COLS = {
		{ "lastknownsqltext$dcc$",         "lastknownsqltext"         },
		{ "lastknownsql$dcc$",             "lastknownsql"             }, // SQL Server
		{ "last_known_sql_statement$dcc$", "last_known_sql_statement" }, // Postgres
		{ "monsqltext$dcc$",               "monsqltext"               },
		{ null,                            "monitoredsqltext"         },
		{ "dbccsqltext$dcc$",              "dbccsqltext"              },
		{ "sqltext$dcc$",                  "sqltext"                  },
		{ "sql_text$dcc$",                 "sql_text"                 },
		{ "query$dcc$",                    "query"                    },
		{ null,                            "stmt_text"                },
		{ null,                            "statement_string"         }
	};

	/**
	 * ASE: MonSqlText is the running batch (else DbccSqlText). Not LastKnownSqlText: that is the session's batch history ("Found 14 BatchId Entries ..."), not one statement
	 */
	private static final String[][] ASE_ACTIVE_SQL_TEXT_COLS = {
		{ "monsqltext$dcc$",       "monsqltext"       },
		{ "dbccsqltext$dcc$",      "dbccsqltext"      }
	};

	private static String[][] activeSqlTextCols(String vendorKey)
	{
		return "ase".equals(vendorKey) ? ASE_ACTIVE_SQL_TEXT_COLS : ACTIVE_SQL_TEXT_COLS;
	}

	/** ASE CmActiveStatements stores MonSqlText / DbccSqlText as '&lt;html&gt;&lt;pre&gt;text&lt;/pre&gt;&lt;/html&gt;' (and 'This was disabled' when it was): the text, or "" */
	private static String activeSqlTextValue(String v)
	{
		if (StringUtil.isNullOrBlank(v))
			return "";
		String t = v.trim();
		if (t.startsWith("<html><pre>") && t.endsWith("</pre></html>"))
			t = t.substring("<html><pre>".length(), t.length() - "</pre></html>".length()).trim();
		return "This was disabled".equals(t) || "Not Available".equals(t) ? "" : t;
	}

	private static String firstNonBlankActiveSql(ColIndex idx, ResultSet rs, Map<String, Map<String, String>> activeDccMaps, String[][] textCols)
	throws SQLException, IOException
	{
		for (String[] p : textCols)
		{
			if (p[0] != null && idx.hasCol(p[0]))
			{
				Map<String, String> m = activeDccMaps.getOrDefault(p[0], Collections.emptyMap());
				String v = resolveDccOrPlain(idx, rs, p[0], p[1], m);
				if (StringUtil.hasValue(v) && !isLikelyRawDigestHash(v) && !activeSqlTextValue(v).isEmpty())
					return activeSqlTextValue(v);
			}
			if (p[1] != null && idx.hasCol(p[1]))
			{
				String v = activeSqlTextValue(idx.getString(rs, p[1]));
				if (!v.isEmpty())
					return v;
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
		if ("regressed".equals(rankBy))   // the extra time this period: (avg now - avg then) * executions now
			return sa.extraTimeMs();
		if ("new".equals(rankBy))         // not in the compare period: by elapsed
			return sa.elapsedMs;
		if ("planchange".equals(rankBy))  // the worst plan change: (avg after - avg before) * executions after
			return sa.planChangeScore;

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
		    || containsCi(sa.sqlText,      q)
		    || sa.variantIds.contains(q); // a query_id of a Query Store query_hash group (literal SQL variants)
	}

	private static boolean containsCi(String s, String qLower)
	{
		return s != null && !s.isEmpty() && s.toLowerCase(Locale.ROOT).contains(qLower);
	}

	/** The query_ids of a Query Store query_hash group sent to the page (the detail looks them up; the count is in variantCount) */
	private static final int MAX_VARIANT_IDS = 50;

	/** Literal SQL: this many texts (variants) per query_hash or more, the same threshold as the DSR's "Literal SQL" section */
	private static int literalSqlMinVariants()
	{
		return Configuration.getCombinedConfiguration().getIntProperty(SqlServerLiteralSql.PROPKEY_minPlanCount, SqlServerLiteralSql.DEFAULT_minPlanCount);
	}

	private static Map<String, Object> serializeStatement(StatementAgg sa, int bucketCount, SimpleDateFormat tsFmt, boolean planChangeSupported)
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
		if (sa.variantCount > 1)
		{
			// Literal SQL: the texts (variants) of this query_hash; at the DSR's "Literal SQL" threshold it is flagged
			m.put("variantCount", sa.variantCount);
			m.put("literalSql",   sa.variantCount >= literalSqlMinVariants());
		}
		if (!sa.variantIds.isEmpty()) // Query Store query_hash group (also of one): the detail looks its plans up by these
			m.put("queryIds", sa.variantIds.stream().limit(MAX_VARIANT_IDS).collect(Collectors.toList()));
		m.put("hasMultiplePlans", sa.planMap.size() > 1);
		if (sa.storedPlanCount > 0)
			m.put("storedPlanCount", sa.storedPlanCount);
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
				// The Inspector's Plan Samples chart: [bucketIdx, execs, elapsedMs, cpuMs, lio] per bucket the plan ran in (2+ plans only, keeps the response small)
				if (sa.planMap.size() > 1)
				{
					List<Object[]> series = new ArrayList<>();
					for (Integer b : new TreeSet<>(p.bucketExecs.keySet()))
					{
						long ex = p.bucketExecs.getOrDefault(b, 0L);
						if (ex > 0L)
							series.add(new Object[] { b, ex, round1(p.bucketElapMs.getOrDefault(b, 0d)), round1(p.bucketCpuMs.getOrDefault(b, 0d)), p.bucketLio.getOrDefault(b, 0L) });
					}
					pm.put("series", series);
				}
				plansOut.add(pm);
			}
			if (planChangeSupported && sa.planMap.size() > 1 && minAvg > 0d && minAvg < Double.MAX_VALUE && (maxAvg / minAvg) >= 2.0)
				planRegressed = true;
			m.put("plans", plansOut);
		}
		m.put("planRegressed", planRegressed);
		m.put("planChanges",   sa.planChanges);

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
		List<Long>   sparkRows  = new ArrayList<>(bucketCount);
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
			sparkRows .add(sa.bucketRows  .getOrDefault(b, 0L));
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
		sparkSeries.put("rows",       sparkRows);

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

		// Per-statement Wait Statistics breakdown (SQL Server Query Store, Oracle, Db2, Postgres I/O, ASE Cache)
		if (!sa.waitCategories.isEmpty())
		{
			List<WaitCatAgg> wList = new ArrayList<>(sa.waitCategories.values());
			wList.sort(Comparator.comparingDouble((WaitCatAgg w) -> w.totalWaitMs).reversed());
			double totalCatMs = 0d;
			for (WaitCatAgg w : wList)
				totalCatMs += w.totalWaitMs;

			List<Map<String, Object>> wsOut = new ArrayList<>(wList.size());
			for (WaitCatAgg w : wList)
			{
				Map<String, Object> wm = new LinkedHashMap<>();
				wm.put("category", w.category);
				if (StringUtil.hasValue(w.waitClass))
					wm.put("waitClass", w.waitClass);
				if (w.waitCategoryId >= 0)
					wm.put("waitCategoryId", w.waitCategoryId);
				if (w.isParallel)
					wm.put("isParallel", true);
				if (StringUtil.hasValue(w.description))
					wm.put("description", w.description);
				wm.put("waitMs",    round1(w.totalWaitMs));
				wm.put("pct",       totalCatMs > 0d ? round1(100.0 * w.totalWaitMs / totalCatMs) : 0d);
				wm.put("avgWaitMs", round2(w.totalWaitMs / denom));
				if (w.maxWaitMs > 0d)
					wm.put("maxWaitMs", round1(w.maxWaitMs));
				if (w.waitCount > 0L)
					wm.put("waitCount", w.waitCount);
				if (!w.bucketWaitMs.isEmpty() && bucketCount > 0)
				{
					List<Double> wSpark = new ArrayList<>(bucketCount);
					for (int b = 0; b < bucketCount; b++)
						wSpark.add(round1(w.bucketWaitMs.getOrDefault(b, 0d)));
					wm.put("sparkMs", wSpark);
				}
				wsOut.add(wm);
			}
			m.put("waitStats", wsOut);
			if (StringUtil.hasValue(sa.waitStatsSource))
				m.put("waitStatsSource", sa.waitStatsSource);
		}
		if (StringUtil.hasValue(sa.waitStatsNote))
			m.put("waitStatsNote", sa.waitStatsNote);

		return m;
	}

	/**
	 * Assembles per-statement Wait Statistics breakdown from vendor-specific wait columns
	 * (Oracle V$SQLSTATS wait classes, Db2 MON_GET_PKG_CACHE_STMT wait columns, PostgreSQL
	 * block I/O timing, and ASE Statement Cache lock wait time). SQL Server Query Store
	 * populates {@code sa.waitCategories} directly during {@link #scanSingleQueryStoreSchema}.
	 */
	private static void populateVendorWaitStats(StatementAgg sa, VendorSpec spec)
	{
		if (sa == null || spec == null || !sa.waitCategories.isEmpty())
			return;

		if ("oracle".equals(spec.vendorKey))
		{
			double sum = 0d;
			sum += addWaitFromExtra(sa, "userIoWaitMs",  "User I/O",            "<b>User I/O</b><p>Oracle wait class <code>User I/O</code> (USER_IO_WAIT_TIME): reading blocks from disk, like <i>db file sequential read</i> (index access) and <i>db file scattered read</i> / <i>direct path read</i> (full scans). High values: missing index, full scans, or slow storage.</p>", 0L);
			sum += addWaitFromExtra(sa, "appWaitMs",     "Application (Locks)", "<b>Application</b><p>Oracle wait class <code>Application</code> (APPLICATION_WAIT_TIME): mostly row lock waits (<i>enq: TX - row lock contention</i>) and table locks (<i>enq: TM</i>), caused by the application holding locks (uncommitted transactions, unindexed foreign keys).</p>", 0L);
			sum += addWaitFromExtra(sa, "concWaitMs",    "Concurrency",         "<b>Concurrency</b><p>Oracle wait class <code>Concurrency</code> (CONCURRENCY_WAIT_TIME): internal resources like latches, mutexes and <i>buffer busy waits</i> (hot blocks, hard parsing, library cache).</p>", 0L);
			sum += addWaitFromExtra(sa, "clusterWaitMs", "Cluster (RAC)",       "<b>Cluster</b><p>Oracle wait class <code>Cluster</code> (CLUSTER_WAIT_TIME): RAC global cache transfers between instances (<i>gc cr / gc current</i> requests). Only on RAC.</p>", 0L);
			if (sum > 0d)
			{
				sa.waitStatsSource = "V$SQLSTATS (CmSqlStats_diff)";
				double rem = sa.waitMs - sum;
				if (rem > 1.0)
				{
					WaitCatAgg w = sa.addWaitCategory("Other / Unaccounted", "", -1, false, rem, 0d, 0L, -1);
					if (w != null)
						w.description = "<b>Other / Unaccounted</b><p>Elapsed - CPU - the four wait classes above. Other Oracle wait classes (Commit, Network, Configuration, Scheduler, System I/O, ...) and time not measured as a wait.</p>";
				}
			}
		}
		else if ("db2".equals(spec.vendorKey))
		{
			long lockCnt = Math.max(0L, Math.round(sa.extraSums.getOrDefault("lockWaits", 0d)));
			double sum = 0d;
			sum += addWaitFromExtra(sa, "lockWaitMs",    "Lock Wait",             "<b>Lock Wait</b><p>Db2 LOCK_WAIT_TIME: waiting for locks held by other applications. See Lock Waits for the number of waits.</p>", lockCnt);
			sum += addWaitFromExtra(sa, "poolReadMs",    "Buffer Pool Read I/O",  "<b>Buffer Pool Read I/O</b><p>Db2 POOL_READ_TIME: synchronous reads of data and index pages into the buffer pool (physical reads). High values: scans, missing index, small buffer pool, or slow storage.</p>", 0L);
			sum += addWaitFromExtra(sa, "directReadMs",  "Direct Read I/O",       "<b>Direct Read I/O</b><p>Db2 DIRECT_READ_TIME: reads that bypass the buffer pool (LOB, LONG and XML data).</p>", 0L);
			sum += addWaitFromExtra(sa, "logDiskWaitMs", "Log Disk Wait",         "<b>Log Disk Wait</b><p>Db2 LOG_DISK_WAIT_TIME: waiting for transaction log records to be written to disk (commit). High values: slow log disk or very many small commits.</p>", 0L);
			if (sum > 0d)
			{
				sa.waitStatsSource = "Package Cache (MON_GET_PKG_CACHE_STMT)";
				double rem = sa.waitMs - sum;
				if (rem > 1.0)
				{
					WaitCatAgg w = sa.addWaitCategory("Other Wait", "", -1, false, rem, 0d, 0L, -1);
					if (w != null)
						w.description = "<b>Other Wait</b><p>Total wait time - the wait columns above: other Db2 waits like FCM, prefetch, latches, agent and network waits.</p>";
				}
			}
		}
		else if ("postgres".equals(spec.vendorKey))
		{
			double sum = 0d;
			sum += addWaitFromExtra(sa, "blkReadMs",    "Shared Block Read I/O",  "<b>Shared Block Read I/O</b><p>pg_stat_statements <code>shared_blk_read_time</code> (<code>blk_read_time</code> before PG 17): time reading table and index blocks that were not in shared buffers (from the OS cache or disk). Needs <code>track_io_timing = on</code>.</p>", 0L);
			sum += addWaitFromExtra(sa, "blkWriteMs",   "Shared Block Write I/O", "<b>Shared Block Write I/O</b><p>pg_stat_statements <code>shared_blk_write_time</code>: time the backend itself wrote dirty shared blocks (when bgwriter/checkpointer did not keep up). Needs <code>track_io_timing = on</code>.</p>", 0L);
			sum += addWaitFromExtra(sa, "tempBlkIoMs",  "Temp Block I/O",         "<b>Temp Block I/O</b><p>pg_stat_statements <code>temp_blk_read_time + temp_blk_write_time</code> (PG 15+): sorts and hashes that spilled to temp files. Check <code>work_mem</code> and the plan. Needs <code>track_io_timing = on</code>.</p>", 0L);
			sum += addWaitFromExtra(sa, "localBlkIoMs", "Local Block I/O",        "<b>Local Block I/O</b><p>pg_stat_statements <code>local_blk_read_time + local_blk_write_time</code> (PG 17+): reading and writing blocks of temporary tables. Needs <code>track_io_timing = on</code>.</p>", 0L);
			if (sum > 0d)
			{
				sa.waitStatsSource = "pg_stat_statements (Block I/O)";
				sa.waitStatsNote   = "pg_stat_statements records block I/O wait time only (requires track_io_timing = on); lock and LWLock waits are not tracked per statement.";
			}
		}
		else if ("ase".equals(spec.vendorKey) && "cache".equals(spec.selectedSource))
		{
			long lockCnt = Math.max(0L, Math.round(sa.extraSums.getOrDefault("lockWaits", 0d)));
			double lockMs = addWaitFromExtra(sa, "lockWaitMs", "Lock Wait", "<b>Lock Wait</b><p>ASE monCachedStatement <code>LockWaitTime</code>: time the statement waited for locks held by other sessions (WaitEventID 150). See Lock Waits for the number of waits.</p>", lockCnt);
			if (lockMs > 0d)
			{
				sa.waitStatsSource = "Statement Cache (monCachedStatement)";
				double rem = sa.waitMs - lockMs;
				if (rem > 1.0)
				{
					WaitCatAgg w = sa.addWaitCategory("Other Est. Wait", "", -1, false, rem, 0d, 0L, -1);
					if (w != null)
						w.description = "<b>Other Est. Wait</b><p>Estimated: Elapsed - CPU - Lock Wait. monCachedStatement has no breakdown of the other waits (disk I/O, network, run queue, ...). The SQL Capture source has the WaitEventIDs.</p>";
				}
			}
		}
	}

	/** @param description HTML tooltip for the Wait Statistics row */
	private static double addWaitFromExtra(StatementAgg sa, String extraKey, String label, String description, long waitCount)
	{
		double val = sa.extraSums.getOrDefault(extraKey, 0d);
		if (val <= 0d)
			return 0d;
		Map<Integer, Double> bMap = sa.extraBuckets.get(extraKey);
		if (bMap != null && !bMap.isEmpty())
		{
			boolean first = true;
			for (Map.Entry<Integer, Double> e : bMap.entrySet())
			{
				double bv = e.getValue() != null ? e.getValue().doubleValue() : 0d;
				if (bv > 0d)
				{
					sa.addWaitCategory(label, "", -1, false, bv, 0d, first ? waitCount : 0L, e.getKey().intValue());
					first = false;
				}
			}
			// Fallback if bucket entries were all zero despite positive total
			if (first)
				sa.addWaitCategory(label, "", -1, false, val, 0d, waitCount, -1);
		}
		else
		{
			sa.addWaitCategory(label, "", -1, false, val, 0d, waitCount, -1);
		}
		WaitCatAgg w = sa.waitCategories.get(label.trim());
		if (w != null)
			w.description = description;
		return val;
	}

	/** The compare period's figures of a statement (cmp = null: not in the compare period, a 'new' statement) */
	private static void serializeCompare(Map<String, Object> m, StatementAgg sa, int bucketCount)
	{
		StatementAgg c = sa.cmp;
		m.put("cmpFound", c != null);
		if (c == null)
			return;
		double den = Math.max(1.0, (double) c.execs);
		Map<String, Object> cm = new LinkedHashMap<>();
		cm.put("execs",        c.execs);
		cm.put("elapsedMs",    round1(c.elapsedMs));
		cm.put("cpuMs",        round1(c.cpuMs));
		cm.put("waitMs",       round1(c.waitMs));
		cm.put("lio",          c.lio);
		cm.put("pio",          c.pio);
		cm.put("avgElapsedMs", round2(c.elapsedMs / den));
		cm.put("avgCpuMs",     round2(c.cpuMs     / den));
		cm.put("avgLio",       round1(c.lio       / den));
		cm.put("avgPio",       round1(c.pio       / den));
		m.put("cmp", cm);

		double avgThen = c.avgElapsedMs();
		m.put("deltaAvgX",   avgThen > 0d ? round2(sa.avgElapsedMs() / avgThen) : null); // x times slower (>1) or faster (<1) per execution
		m.put("deltaExecsX", c.execs > 0 ? round2((double) sa.execs / c.execs) : null);
		m.put("extraTimeMs", round1(sa.extraTimeMs()));

		// The compare period's avg per execution per bucket (same offsets from the period start), for a dashed line in the timeline
		List<Double> cmpAvg   = new ArrayList<>(bucketCount);
		List<Long>   cmpExecs = new ArrayList<>(bucketCount);
		for (int b = 0; b < bucketCount; b++)
		{
			double el = c.bucketElapMs.getOrDefault(b, 0d);
			long   ex = c.bucketExecs .getOrDefault(b, 0L);
			cmpAvg  .add(ex > 0L ? round2(el / ex) : 0d);
			cmpExecs.add(ex);
		}
		m.put("cmpSparkAvgMs", cmpAvg);
		m.put("cmpSparkExecs", cmpExecs);
	}

	/**
	 * The page (block) size the IO counters of the vendor's statement table count in, so the page can show them in MB.
	 * The live configuration of this collector is used (the same server as the recording), else the DBMS default.
	 * Also sets spec.pageAngles: the angles that are pages (MySQL's "rows examined" and Db2's "rows modified" are rows).
	 * @param out out[0] = the page size in bytes, 0 = the counters are not pages
	 * @return where the size comes from (shown as the tooltip)
	 */
	static String resolvePageSize(VendorSpec spec, List<DayConnection> dayConns, int[] out)
	{
		out[0] = 0;
		spec.pageAngles.clear();
		spec.pageAnglesMin.clear();
		switch (spec.vendorKey)
		{
			case "sqlserver":
				out[0] = 8192;
				spec.pageAngles.addAll(Arrays.asList("lio", "pio", "write", "sort"));
				return "SQL Server pages are 8 KB";
			case "postgres":
			{
				int bs = dbmsConfigInt("block_size");
				out[0] = bs > 0 ? bs : 8192;
				spec.pageAngles.addAll(Arrays.asList("lio", "pio", "write", "sort", "extra:sharedBlksWritten", "extra:tempBlksRead"));
				return bs > 0 ? "block_size = " + bs + " (pg_settings)" : "block_size not known: the default 8 KB is used";
			}
			case "oracle":
			{
				int bs = dbmsConfigInt("db_block_size");
				out[0] = bs > 0 ? bs : 8192;
				spec.pageAngles.addAll(Arrays.asList("lio", "pio", "write"));
				return (bs > 0 ? "db_block_size = " + bs : "db_block_size not known: the default 8 KB is used")
						+ " (a table space with another block size counts in its own size)";
			}
			case "ase":
			{
				int ps = asePageSize(dayConns);
				out[0] = ps > 0 ? ps : 2048;
				spec.pageAngles.addAll(Arrays.asList("lio", "pio"));
				spec.pageAnglesMin.add("pio"); // the physical I/O counters are I/Os, and a large I/O reads up to 8 pages: pages x page size is the least
				if ("sqlcap".equals(spec.selectedSource))
					spec.pageAngles.add("write"); // SQL Capture's PagesModified
				return ps > 0 ? "@@maxpagesize = " + ps : "@@maxpagesize not known: 2 KB is used";
			}
			case "db2":
			{
				int ps = dbmsConfigInt("pagesize");
				out[0] = ps > 0 ? ps : 4096;
				spec.pageAngles.addAll(Arrays.asList("lio", "pio"));
				return "approx: the database's default page size " + (ps > 0 ? "(pagesize = " + ps + ")" : "is not known, 4 KB is used")
						+ "; table spaces with another page size count in their own size";
			}
			default:
				return ""; // MySQL: rows examined / rows affected are rows, HANA: no IO counters
		}
	}

	/** An integer setting of the DBMS configuration this collector read (pg_settings, V$PARAMETER, Db2 db cfg), -1 if not known */
	private static int dbmsConfigInt(String name)
	{
		try
		{
			if (!DbmsConfigManager.hasInstance())
				return -1;
			IDbmsConfigEntry e = DbmsConfigManager.getInstance().getDbmsConfigEntry(name);
			if (e == null || e.getConfigValue() == null)
				return -1;
			return Integer.parseInt(e.getConfigValue().trim());
		}
		catch (RuntimeException ex)
		{
			return -1;
		}
	}

	/**
	 * Where the DBMS itself records the CPU count of its host: { CM, column, description }, null = it does not.
	 * Used by the Top SQL Explorer page to draw the SQL CPU as % of the host CPUs when no OS counters are recorded.
	 */
	private static String[] dbmsCpuCountCol(String vendorKey)
	{
		if ("oracle"   .equals(vendorKey)) return new String[] { "CmSummary", "NUM_CPUS",        "V$OSSTAT NUM_CPUS" };
		if ("sqlserver".equals(vendorKey)) return new String[] { "CmSummary", "scheduler_count", "sys.dm_os_sys_info scheduler_count" };
		return null;
	}

	/** The DBMS's own CPU count (see dbmsCpuCountCol): from the running collector, else the newest recording; -1 if not known */
	private static int dbmsCpuCount(List<DayConnection> dayConns, String cmName, String colName)
	{
		try
		{
			if (CounterController.hasInstance())
			{
				CountersModel cm = CounterController.getInstance().getCmByName(cmName);
				Integer cnt = cm == null || !cm.hasAbsData() ? null : cm.getAbsValueAsInteger(0, colName);
				if (cnt != null && cnt > 0)
					return cnt;
			}
		}
		catch (RuntimeException ignored) {}

		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DayConnection dc = dayConns.get(i);
			if (dc.conn == null || !hasTable(dc.conn, cmName + "_abs"))
				continue;
			String col = firstPresentCol(getTableColumnsCi(dc.conn, cmName + "_abs"), colName);
			if (col == null)
				continue;
			try (PreparedStatement ps = prepare(dc.conn, "SELECT MAX([" + col + "]) FROM [" + cmName + "_abs]");
			     ResultSet rs = ps.executeQuery())
			{
				if (rs.next() && rs.getInt(1) > 0)
					return rs.getInt(1);
			}
			catch (SQLException ignored) {}
		}
		return -1;
	}

	/** ASE's page size: CmSummary's asePageSize (@@maxpagesize) of the running collector, else from the recording; -1 if not known */
	private static int asePageSize(List<DayConnection> dayConns)
	{
		try
		{
			if (CounterController.hasInstance())
			{
				CountersModel cm = CounterController.getInstance().getCmByName("CmSummary");
				Integer ps = cm == null ? null : cm.getAbsValueAsInteger(0, "asePageSize");
				if (ps != null && ps > 0)
					return ps;
			}
		}
		catch (RuntimeException ignored) {}

		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DayConnection dc = dayConns.get(i);
			if (dc.conn == null || !hasTable(dc.conn, "CmSummary_abs"))
				continue;
			try (PreparedStatement ps = prepare(dc.conn, "SELECT MAX([asePageSize]) FROM [CmSummary_abs]");
			     ResultSet rs = ps.executeQuery())
			{
				if (rs.next() && rs.getInt(1) > 0)
					return rs.getInt(1);
			}
			catch (SQLException ignored) {}
		}
		return -1;
	}

	// =========================================================================
	// Chatty statements / N+1 (action=chatty)
	// =========================================================================

	/**
	 * The chatty statements' table of a vendor: CmChattyStatements_abs (cheap statements that run very often, per sample),
	 * for Postgres CmPgStatements_diff. The same tables and N+1 detection ({@link NPlusOneParent}) as the DSR's *ChattyStatements sections.
	 */
	private static class ChattySql
	{
		String  table;
		String  textBase;        // the CM name: the $dcc$ dictionary is <textBase>$dcc$<textCol>
		String  textCol;
		String  db;              // null = none
		String  user;            // the user column (users / excludeUsers), null = none
		String  key;
		String  exec, rows, elapsedMs, roundTripMs, execPerSec;   // roundTripMs null = executions * roundTripMsPerExec
		double  roundTripMsPerExec;
		boolean skipNewRows;     // a statement's first row holds its counters since it came into the view (Postgres)
	}

	private static ChattySql chattySql(String appName)
	{
		ChattySql c = new ChattySql();
		c.table       = "CmChattyStatements_abs";
		c.textBase    = "CmChattyStatements";
		c.textCol     = "SqlText";
		c.exec        = "[ExecCount]";
		c.rows        = "[RowCount]";
		c.elapsedMs   = "[ElapsedMs]";
		c.roundTripMs = "[EstRoundTripMs]";
		c.execPerSec  = "[ExecPerSec]";
		String app = appName == null ? "" : appName;
		switch (app)
		{
			case "SqlServerTune": c.db = "[dbname]";      c.key = "[query_hash]"; break;
			case "AseTune":       c.db = "[DBName]";      c.key = "[Hashkey]";    break;
			case "OracleTune":    c.db = "[CON_NAME]";    c.key = "[SIGNATURE]";  break;
			case "MySqlTune":
			case "MariaDbTune":   c.db = "[SCHEMA_NAME]"; c.key = "[DIGEST]";     break;
			case "Db2Tune":       c.db = null;            c.key = "CONCAT(CAST([MEMBER] AS VARCHAR), ':', CAST([STMTID] AS VARCHAR), ':', CAST([SEMANTIC_ENV_ID] AS VARCHAR))"; break;
			case "PostgresTune":
				c.table       = "CmPgStatements_diff";
				c.textBase    = "CmPgStatements";
				c.textCol     = "query";
				c.db          = "[datname]";
				c.user        = "[usename]";
				c.key         = "[queryid]";
				c.exec        = "[calls]";
				c.rows        = "[rows]";
				c.elapsedMs   = null; // total_time (PG 12) or total_exec_time (13+): from the table's columns
				c.roundTripMs = null;
				c.roundTripMsPerExec = Configuration.getCombinedConfiguration().getDoubleProperty(
						com.dbxtune.pcs.report.content.postgres.PostgresChattyStatements.PROPKEY_roundTripMs,
						com.dbxtune.pcs.report.content.postgres.PostgresChattyStatements.DEFAULT_roundTripMs);
				c.execPerSec  = "([calls] * 1000.0 / NULLIF([CmSampleMs], 0))";
				c.skipNewRows = true;
				break;
			default:
				return null;
		}
		return c;
	}

	/** One chatty statement over the period */
	private static class ChattyAgg
	{
		String key, statementId, dbname = "", textHash = "", sqlText = "";
		long   execs, rows, samples;
		double elapsedMs, roundTripMs, execPerSecMax;
		long   firstMs = Long.MAX_VALUE, lastMs = Long.MIN_VALUE;
	}

	public static Map<String, Object> executeChatty(List<DayConnection> dayConns, String appName, TopSqlRequest req)
	throws SQLException, IOException
	{
		DayResolution dr = new DayResolution();
		if (dayConns != null)
		{
			dr.dayConns.addAll(dayConns);
			for (DayConnection dc : dayConns)
				dr.requestedDays.add(dc.dateKey);
		}
		return executeChatty(dr, appName, req);
	}

	/**
	 * The chatty statements of the period (ranked by executions), with the N+1 parent of each (as the DSR finds it):
	 * a statement whose rows per sample follow the child's executions per sample.
	 */
	public static Map<String, Object> executeChatty(DayResolution dayRes, String appName, TopSqlRequest req)
	throws SQLException, IOException
	{
		List<DayConnection> dayConns = dayRes.dayConns;
		VendorSpec spec = resolveVendorSpec(appName, req.source, dayConns);
		SimpleDateFormat tsFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		Map<String, Object> resp = new LinkedHashMap<>();
		resp.put("appName",          appName);
		resp.put("vendor",           spec.vendorKey);
		resp.put("dbVendor",         spec.dbVendorName);
		resp.put("dbmsVersion",      resolveDbmsVersion(dayConns));
		resp.put("availableSources", spec.availableSources);
		resp.put("selectedSource",   spec.selectedSource);
		resp.put("supportedAngles",  spec.supportedAngles);
		resp.put("angleLabels",      spec.angleLabels);
		resp.put("angleNotes",       spec.angleNotes);
		resp.put("angleSources",     spec.angleSources);
		resp.put("extraSources",     spec.extraSources);
		resp.put("startTime",        tsFmt.format(req.startTs));
		resp.put("endTime",          tsFmt.format(req.endTs));
		resp.put("requestedDays",    dayRes.requestedDays);
		resp.put("missingDays",      dayRes.missingDays);
		resp.put("availableDays",    dayRes.availableDays);
		resp.put("noRecordingForRange", dayConns.isEmpty());
		resp.put("coverageComplete", !dayConns.isEmpty() && dayRes.missingDays.isEmpty());
		if (dayConns.isEmpty())
			resp.put("coverageNote", "No PCS recording databases exist for the requested period ("
					+ tsFmt.format(req.startTs) + " -> " + tsFmt.format(req.endTs) + "). "
					+ formatAvailableDaysSummary(dayRes.availableDays));
		else if (!dayRes.missingDays.isEmpty())
			resp.put("coverageNote", "Partial recording coverage: " + dayConns.size() + " of " + dayRes.requestedDays.size()
					+ " requested day(s) have PCS recordings (missing: " + formatDayListCompact(dayRes.missingDays)
					+ "). Showing results from available data.");
		else
			resp.put("coverageNote", "");
		if (req.allAvailable)
			resp.put("allAvailableResolved", true);

		ChattySql c = chattySql(appName);
		if (c == null)
		{
			resp.put("supported",  false);
			resp.put("note",       "No chatty statements are recorded for " + appName + ".");
			resp.put("databases",  Collections.emptyList());
			resp.put("statements", Collections.emptyList());
			return resp;
		}
		resp.put("supported",   true);
		resp.put("sourceTable", c.table);

		Map<String, ChattyAgg>             aggs          = new LinkedHashMap<>();
		Map<String, NPlusOneParent.Series> seriesMap     = new LinkedHashMap<>();
		TreeSet<Timestamp>                 samples       = new TreeSet<>();
		Map<DbxConnection, String>         dccTables     = new LinkedHashMap<>();
		Set<String>                        seenDatabases = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		List<Map<String, Object>>          resolvedDays  = new ArrayList<>();

		for (DayConnection dc : dayConns)
		{
			Map<String, Object> dayInfo = new LinkedHashMap<>();
			dayInfo.put("dateKey", dc.dateKey);
			dayInfo.put("live",    dc.live);
			long rowsScanned = 0L;
			if (dc.conn == null || !hasTable(dc.conn, c.table))
			{
				dayInfo.put("hasTable",    false);
				dayInfo.put("rowsScanned", 0L);
				resolvedDays.add(dayInfo);
				continue;
			}
			dayInfo.put("hasTable", true);
			Map<String, String> cols = getTableColumnsCi(dc.conn, c.table);
			String elapsed = c.elapsedMs != null ? c.elapsedMs : col(cols, "total_time", "total_exec_time");
			String hashCol = cols.get(c.textCol.toLowerCase(Locale.ROOT) + "$dcc$");
			String dcc     = hashCol == null ? null : resolveDccTable(dc.conn, c.textBase, hashCol);
			if (dcc != null)
				dccTables.put(dc.conn, dcc);
			String rowState = col(cols, "cmrowstate");
			String ownCond  = req.excludeOwnSql && dcc != null ? "[" + hashCol + "] IN (SELECT [hashId] FROM [" + dcc + "] WHERE " + ownSqlCond("[colVal]") + ")" : null;
			String handle   = col(cols, "plan_handle"); // SQL Server: the other statements of a marked batch (same plan_handle), see buildDaySql()
			String ownBatch = ownCond != null && handle != null
					? " AND NOT COALESCE(" + handle + " IN (SELECT " + handle + " FROM [" + c.table + "] WHERE [SessionSampleTime] >= ? AND [SessionSampleTime] <= ? AND " + ownCond + "), FALSE)"
					: "";

			List<Object> userParams = new ArrayList<>();
			String userWhere = c.user != null && cols.containsKey(c.user.substring(1, c.user.length() - 1).toLowerCase(Locale.ROOT)) ? userCond(c.user, req, userParams) : "";
			String sql = "SELECT [SessionSampleTime] AS [k_ts], " + (c.db != null ? c.db : "CAST(NULL AS VARCHAR)") + " AS [k_db], " + c.key + " AS [k_key]"
					+ ", SUM(" + c.exec + ") AS [k_exec], SUM(" + c.rows + ") AS [k_rows]"
					+ ", SUM(" + nz(elapsed) + ") AS [k_el]"
					+ ", " + (c.roundTripMs != null ? "SUM(" + c.roundTripMs + ")" : "0") + " AS [k_rt]"
					+ ", MAX(" + c.execPerSec + ") AS [k_eps]"
					+ ", MAX(" + (dcc != null ? "[" + hashCol + "]" : "NULL") + ") AS [k_text]"
					+ " FROM [" + c.table + "]"
					+ " WHERE [SessionSampleTime] >= ? AND [SessionSampleTime] <= ? AND " + c.exec + " > 0"
					+ (c.skipNewRows && rowState != null ? " AND " + dc.conn.toBitAnd(rowState, CountersModel.ROW_STATE__IS_DIFF_OR_RATE_ROW) + " = 0" : "")
					+ (ownCond != null ? " AND NOT COALESCE(" + ownCond + ", FALSE)" : "")
					+ ownBatch
					+ userWhere
					+ " GROUP BY [SessionSampleTime], " + (c.db != null ? c.db + ", " : "") + c.key;

			try (PreparedStatement ps = prepare(dc.conn, sql))
			{
				ps.setTimestamp(1, req.startTs);
				ps.setTimestamp(2, req.endTs);
				int p = 3;
				if (!ownBatch.isEmpty())
				{
					ps.setTimestamp(p++, req.startTs);
					ps.setTimestamp(p++, req.endTs);
				}
				for (Object o : userParams) ps.setObject(p++, o);
				try (ResultSet rs = ps.executeQuery())
				{
					ColIndex idx = new ColIndex(rs.getMetaData());
					while (rs.next())
					{
						String key = nullToEmpty(idx.getHexOrString(rs, "k_key"));
						if (key.isEmpty())
							continue;
						String    db  = nullToEmpty(idx.getString(rs, "k_db"));
						if (!db.isEmpty())
							seenDatabases.add(db);
						rowsScanned++;
						Timestamp ts  = idx.getTimestamp(rs, "k_ts");
						long      ex  = idx.getLong(rs, "k_exec");
						long      rw  = idx.getLong(rs, "k_rows");
						String    ck  = (db.isEmpty() ? "" : db + "|") + key;
						if (!req.dbPasses(db))
							continue;

						ChattyAgg a = aggs.computeIfAbsent(ck, k -> { ChattyAgg x = new ChattyAgg(); x.key = k; x.statementId = key; x.dbname = db; return x; });
						a.execs         += ex;
						a.rows          += rw;
						a.elapsedMs     += idx.getDouble(rs, "k_el");
						a.roundTripMs   += c.roundTripMs != null ? idx.getDouble(rs, "k_rt") : ex * c.roundTripMsPerExec;
						a.execPerSecMax  = Math.max(a.execPerSecMax, idx.getDouble(rs, "k_eps"));
						a.samples++;
						if (ts != null)
						{
							a.firstMs = Math.min(a.firstMs, ts.getTime());
							a.lastMs  = Math.max(a.lastMs,  ts.getTime());
							samples.add(ts);
							NPlusOneParent.Series s = seriesMap.computeIfAbsent(ck, k -> { NPlusOneParent.Series x = new NPlusOneParent.Series(); x.dbname = db; return x; });
							s.perSample.merge(ts, new long[] { ex, rw }, (o, n) -> new long[] { o[0] + n[0], o[1] + n[1] });
						}
						if (a.textHash.isEmpty())
							a.textHash = nullToEmpty(idx.getString(rs, "k_text"));
					}
				}
			}
			dayInfo.put("rowsScanned", rowsScanned);
			resolvedDays.add(dayInfo);
		}

		int totalMatched = aggs.size();
		List<ChattyAgg> list = new ArrayList<>(aggs.values());
		list.sort((x, y) -> Long.compare(y.execs, x.execs));
		if (list.size() > req.topN)
			list = new ArrayList<>(list.subList(0, req.topN));

		// N+1: the parent of each (the parent can be outside the top N)
		List<Timestamp> sampleList = new ArrayList<>(samples);
		Map<String, NPlusOneParent.ParentMatch> parents = new LinkedHashMap<>();
		for (ChattyAgg a : list)
		{
			NPlusOneParent.ParentMatch pm = NPlusOneParent.findParent(a.key, seriesMap, sampleList);
			if (pm != null)
				parents.put(a.key, pm);
		}

		// SQL text of the listed statements and their parents (from the $dcc$ dictionaries, by hash)
		Map<String, ChattyAgg> needText = new LinkedHashMap<>();
		for (ChattyAgg a : list)
			needText.put(a.key, a);
		for (NPlusOneParent.ParentMatch pm : parents.values())
			if (aggs.containsKey(pm.parentKey))
				needText.put(pm.parentKey, aggs.get(pm.parentKey));
		for (Map.Entry<DbxConnection, String> e : dccTables.entrySet())
		{
			Map<String, List<ChattyAgg>> byHash = new LinkedHashMap<>();
			for (ChattyAgg a : needText.values())
				if (StringUtil.hasValue(a.textHash) && !usableText(a.sqlText))
					byHash.computeIfAbsent(a.textHash, k -> new ArrayList<>()).add(a);
			if (byHash.isEmpty())
				break;
			String sql = "SELECT [hashId], [colVal] FROM [" + e.getValue() + "] WHERE [hashId] IN (" + String.join(",", Collections.nCopies(byHash.size(), "?")) + ")";
			try (PreparedStatement ps = prepare(e.getKey(), sql))
			{
				int p = 1;
				for (String h : byHash.keySet())
					ps.setString(p++, h);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						String txt = readClobOrString(rs, 2);
						List<ChattyAgg> l = byHash.get(rs.getString(1));
						if (l != null && usableText(txt))
							for (ChattyAgg a : l)
								a.sqlText = truncate(txt, SQL_FULL_MAX_LEN);
					}
				}
			}
		}

		List<Map<String, Object>> out = new ArrayList<>();
		int nPlusOne = 0;
		for (ChattyAgg a : list)
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("key",              a.key);
			m.put("statementId",      a.statementId);
			m.put("dbname",           a.dbname);
			m.put("execs",            a.execs);
			m.put("rows",             a.rows);
			m.put("rowsPerExec",      round2(a.rows / Math.max(1.0, (double) a.execs)));
			m.put("execPerSecMax",    round1(a.execPerSecMax));
			m.put("avgElapsedUs",     round1(a.elapsedMs * 1000.0 / Math.max(1.0, (double) a.execs)));
			m.put("elapsedMs",        round1(a.elapsedMs));
			m.put("estRoundTripMs",   round1(a.roundTripMs));
			m.put("samples",          a.samples);
			m.put("firstSeen",        a.firstMs < Long.MAX_VALUE ? tsFmt.format(new Date(a.firstMs)) : "");
			m.put("lastSeen",         a.lastMs  > Long.MIN_VALUE ? tsFmt.format(new Date(a.lastMs))  : "");
			m.put("sqlTextPreview",   truncate(a.sqlText.replaceAll("\\s+", " ").trim(), SQL_PREVIEW_MAX_LEN));
			m.put("sqlText",          a.sqlText);
			NPlusOneParent.ParentMatch pm = parents.get(a.key);
			if (pm != null)
			{
				nPlusOne++;
				ChattyAgg parent = aggs.get(pm.parentKey);
				Map<String, Object> pmOut = new LinkedHashMap<>();
				pmOut.put("parentKey",         pm.parentKey);
				pmOut.put("parentStatementId", parent != null ? parent.statementId : pm.parentKey);
				pmOut.put("parentSqlText",     parent != null ? parent.sqlText : "");
				pmOut.put("correlation",       round2(pm.corr));
				pmOut.put("execPerParentRow",  round2(pm.execPerParentRow));
				pmOut.put("execPerParentExec", round1(pm.execPerParentExec));
				m.put("nPlusOne", pmOut);
			}
			out.add(m);
		}
		resp.put("resolvedDays",  resolvedDays);
		resp.put("databases",     new ArrayList<>(seenDatabases));
		resp.put("totalMatched",  totalMatched);
		resp.put("nPlusOneCount", nPlusOne);
		resp.put("samples",       samples.size());
		resp.put("statements",    out);
		return resp;
	}

	// =========================================================================
	// Object Source Endpoint (the list's object badge: procedure, function, trigger, view, ...)
	// =========================================================================

	/**
	 * The source of one object (the Top SQL list's object badge), dayConns newest last:
	 * <ol>
	 *   <li>DDL Storage (MonDdlStorage), newest day first, the owner (schema) preferred</li>
	 *   <li>SQL Server temporary procedure (#name): CmExecProcedureStats.SqlText (the DDL Storage can't look them up)</li>
	 *   <li>Not found, and a live recording: a DDL lookup is requested (stored within a minute, if the object exists and the lookup is allowed)</li>
	 * </ol>
	 * Answer: found, text, from (where it was found), dbname, owner, objectName, type, sampleTime; else reason (+ lookupRequested)
	 */
	public static Map<String, Object> executeObjectSource(List<DayConnection> dayConns, TopSqlRequest req)
	{
		// "schema.name" or "[schema].[name]": the name, and the schema is the owner when none was sent
		String objName = req.objectName.trim();
		String owner   = req.owner;
		int dot = objName.lastIndexOf('.');
		if (dot > 0 && dot < objName.length() - 1 && !objName.startsWith("#"))
		{
			if (StringUtil.isNullOrBlank(owner))
				owner = objName.substring(0, dot);
			objName = objName.substring(dot + 1);
		}
		objName = objName.replace("[", "").replace("]", "").replace("\"", "").trim();
		owner   = owner == null ? "" : owner.replace("[", "").replace("]", "").replace("\"", "").trim();
		String dbname = req.dbname == null ? "" : req.dbname.trim();

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("found",      false);
		out.put("objectName", objName);
		out.put("dbname",     dbname);
		out.put("owner",      owner);

		if (objName.isEmpty())
		{
			out.put("reason", "No object name was given.");
			return out;
		}
		if (objName.startsWith("*") || objName.startsWith("0x"))
		{
			out.put("reason", "'" + objName + "' is a statement cache entry, not a stored object: its SQL text is in the SQL Text box.");
			return out;
		}

		// 1. DDL Storage, newest day first
		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "MonDdlStorage"))
				continue;

			String sql = conn.quotifySqlString(
					"SELECT [dbname], [owner], [objectName], [type], [sampleTime], [source], [objectText] FROM [MonDdlStorage]"
					+ " WHERE [dbname] <> ? AND LOWER([objectName]) = LOWER(?) AND [objectText] IS NOT NULL"
					+ (dbname.isEmpty() ? "" : " AND LOWER([dbname]) = LOWER(?)")
					+ " ORDER BY CASE WHEN LOWER([owner]) = LOWER(?) THEN 0 ELSE 1 END, [sampleTime] DESC LIMIT 1");
			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
				int p = 1;
				ps.setString(p++, PersistentCounterHandler.STATEMENT_CACHE_NAME);
				ps.setString(p++, objName);
				if ( ! dbname.isEmpty() )
					ps.setString(p++, dbname);
				ps.setString(p++, owner);
				try (ResultSet rs = ps.executeQuery())
				{
					if (rs.next())
					{
						String text = readClobOrString(rs, 7);
						if (StringUtil.hasValue(text))
						{
							out.put("found",      true);
							out.put("from",       "DDL Storage (MonDdlStorage)" + ("live".equals(dayConns.get(i).dateKey) ? "" : ", recording " + dayConns.get(i).dateKey));
							out.put("dbname",     rs.getString(1));
							out.put("owner",      rs.getString(2));
							out.put("objectName", rs.getString(3));
							out.put("type",       rs.getString(4));
							out.put("sampleTime", String.valueOf(rs.getTimestamp(5)));
							out.put("source",     rs.getString(6));
							out.put("text",       text);
							return out;
						}
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("executeObjectSource: MonDdlStorage lookup failed for dbname='" + dbname + "', objectName='" + objName + "': " + ex.getMessage());
			}
		}

		// 2. SQL Server temporary procedure: the text CmExecProcedureStats got from sys.dm_exec_sql_text() (property CmExecProcedureStats.sample.tempProcSqlText)
		if (objName.startsWith("#"))
		{
			for (int i = dayConns.size() - 1; i >= 0; i--)
			{
				DbxConnection conn = dayConns.get(i).conn;
				if (conn == null || !hasTable(conn, "CmExecProcedureStats_abs"))
					continue;

				Map<String, String> cols = getTableColumnsCi(conn, "CmExecProcedureStats_abs");
				String objCol   = cols.get("objectname");
				String hashCol  = cols.get("sqltext$dcc$");
				String plainCol = cols.get("sqltext");
				String dccTable = hashCol == null ? null : resolveDccTable(conn, "CmExecProcedureStats", hashCol);
				if (objCol == null || (dccTable == null && plainCol == null))
					continue;

				String sql = dccTable != null
						? "SELECT d.[colVal] FROM [" + dccTable + "] d WHERE d.[hashId] = (SELECT MAX(a.[" + hashCol + "]) FROM [CmExecProcedureStats_abs] a WHERE a.[" + objCol + "] = ? AND a.[" + hashCol + "] IS NOT NULL)"
						: "SELECT [" + plainCol + "] FROM [CmExecProcedureStats_abs] WHERE [" + objCol + "] = ? AND [" + plainCol + "] IS NOT NULL ORDER BY [SessionSampleTime] DESC LIMIT 1";
				try (PreparedStatement ps = conn.prepareStatement(conn.quotifySqlString(sql)))
				{
					ps.setString(1, objName);
					try (ResultSet rs = ps.executeQuery())
					{
						if (rs.next())
						{
							String text = readClobOrString(rs, 1);
							if (StringUtil.hasValue(text))
							{
								out.put("found", true);
								out.put("from",  "CmExecProcedureStats (sys.dm_exec_sql_text), a temporary procedure" + ("live".equals(dayConns.get(i).dateKey) ? "" : ", recording " + dayConns.get(i).dateKey));
								out.put("type",  "P");
								out.put("text",  text);
								return out;
							}
						}
					}
				}
				catch (Exception ex)
				{
					_logger.debug("executeObjectSource: CmExecProcedureStats SqlText lookup failed for objectName='" + objName + "': " + ex.getMessage());
				}
			}
			out.put("reason", "The text of temporary procedure '" + objName + "' was not recorded."
					+ " A temporary procedure belongs to a session, so the DDL Storage can't look it up; the text is only recorded by CmExecProcedureStats"
					+ " (property CmExecProcedureStats.sample.tempProcSqlText=true, from the version that added it).");
			return out;
		}

		// 3. Not stored: on a live collector, ask for a DDL lookup (the inspector decides if it's allowed, a queued object is not queued twice)
		boolean lookupRequested = false;
		if (PersistentCounterHandler.hasInstance() && StringUtil.hasValue(dbname))
		{
			PersistentCounterHandler.getInstance().addDdl(dbname, objName, "TopSqlExplorer"); // the bare name, as the CMs send it
			lookupRequested = true;
		}
		out.put("lookupRequested", lookupRequested);
		out.put("reason", "'" + (StringUtil.hasValue(owner) ? owner + "." : "") + objName + "'" + (dbname.isEmpty() ? "" : " in database '" + dbname + "'")
				+ " is not in the DDL Storage for this period."
				+ (lookupRequested ? " A lookup was requested from the DBMS: if the object exists (and is not excluded from DDL lookups), it is stored within a minute, click the badge again." : ""));
		return out;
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

		// When source=querystore (or SQL Server numeric query_id), check [qs:<dbname>].[query_store_plan] FIRST
		boolean isQueryStore = "querystore".equals(spec.selectedSource);
		if ("sqlserver".equals(spec.vendorKey) && StringUtil.hasValue(req.statementId))
		{
			for (int i = dayConns.size() - 1; i >= 0; i--)
			{
				DbxConnection conn = dayConns.get(i).conn;
				if (conn == null) continue;
				lookupPlansInQueryStore(conn, req.dbname, queryStoreIds(req), req.planHandle, seenPlans, plansFound);
			}
			// If Query Store detail request omitted sqlText (e.g. truncated GET fallback), load full query_sql_text from Query Store
			if (isQueryStore && StringUtil.isNullOrBlank(req.sqlTextHint))
			{
				for (int i = dayConns.size() - 1; i >= 0 && StringUtil.isNullOrBlank(req.sqlTextHint); i--)
				{
					DbxConnection conn = dayConns.get(i).conn;
					if (conn == null) continue;
					String qsTxt = lookupSqlTextInQueryStore(conn, req.dbname, queryStoreIds(req));
					if (StringUtil.hasValue(qsTxt))
						req.sqlTextHint = qsTxt;
				}
			}
		}

		// Search newest day first for execution plans in MonDdlStorage (dbname = 'statement_cache').
		// For Query Store, only fall back to MonDdlStorage when Query Store had no plan XML stored.
		if (!isQueryStore || plansFound.isEmpty())
		{
			if ("ase".equals(spec.vendorKey))
			{
				lookupAsePlansInDdlStorage(dayConns, spec, req, seenPlans, plansFound);
			}
			else
			{
				for (int i = dayConns.size() - 1; i >= 0; i--)
				{
					DbxConnection conn = dayConns.get(i).conn;
					if (conn == null || !hasTable(conn, "MonDdlStorage"))
						continue;

					lookupPlansInDdlStorage(conn, req.statementId, req.planHandle, seenPlans, plansFound);
				}
			}
		}

		// ASE SQL Capture: no cached XML plan in MonDdlStorage -> the plans that were seen for the executions themselves
		if (plansFound.isEmpty() && "ase".equals(spec.vendorKey) && "sqlcap".equals(spec.selectedSource) && StringUtil.hasValue(req.statementId))
			lookupAsePlansFromSqlCapture(dayConns, req, seenPlans, plansFound);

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

		// If lookupTablesInDdlStorage found MonDdlStorage rows that parsedTables did not resolve directly
		// (e.g. 2-part 'db.tab' or mismatched owner prefix), retry vendor formatting with the exact stored names.
		if (!tablesFound.isEmpty())
		{
			Set<String> unresolvedExact = new LinkedHashSet<>();
			for (Map<String, Object> t : tablesFound)
			{
				String objName = String.valueOf(t.getOrDefault("objectName", "")).trim();
				if (objName.isEmpty() || vendorResolvedBare.contains(objName.toLowerCase(Locale.ROOT)))
					continue;
				String db  = String.valueOf(t.getOrDefault("dbname", "")).trim();
				String own = String.valueOf(t.getOrDefault("owner",  "")).trim();
				if (StringUtil.hasValue(db) && StringUtil.hasValue(own))
					unresolvedExact.add(db + "." + own + "." + objName);
				else if (StringUtil.hasValue(db))
					unresolvedExact.add(db + ".." + objName);
				else
					unresolvedExact.add(objName);
			}
			if (!unresolvedExact.isEmpty())
			{
				String[] retryTi = resolveVendorTableInfo(dayConns, spec, req.dbname, unresolvedExact, vendorResolvedBare);
				if (StringUtil.hasValue(retryTi[0]))
					ddlContext = StringUtil.hasValue(ddlContext) ? (ddlContext + "\n\n" + retryTi[0]) : retryTi[0];
				if (StringUtil.hasValue(retryTi[1]))
					tableInfoHtml = StringUtil.hasValue(tableInfoHtml) ? (tableInfoHtml + "\n" + retryTi[1]) : retryTi[1];
			}
		}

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
				String fullName = t.get("dbname") + "." + t.get("owner") + "." + objName;
				extraDdl.append("-- Object: ").append(fullName).append("\n");
				if (StringUtil.hasValue(objTxt))
				{
					String formattedObj = "ase".equals(spec.vendorKey)
							? AseAbstract.formatObjectTextAsDdl(fullName, objTxt, null)
							: null;
					extraDdl.append(StringUtil.hasValue(formattedObj) ? formattedObj.trim() : objTxt.trim()).append("\n\n");
				}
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

		// Extract execution-plan compile/runtime parameter values per plan (and first non-empty at top level)
		List<Map<String, Object>> planParams = null;
		for (Map<String, Object> pm : plansFound)
		{
			List<Map<String, Object>> perPlan = extractPlanParameters(
					spec.vendorKey, Collections.singletonList(pm), req.statementId, req.sqlTextHint);
			if (perPlan != null && !perPlan.isEmpty())
			{
				pm.put("planParams", perPlan);
				if (planParams == null)
					planParams = perPlan;
			}
		}

		// Real executions of the statement, with their literals (the statement's text is normalized, or one of its literal variants)
		// Here only the auto_explain plans just read; CmActiveStatements is read by its own request (action=sampleSql), so the plans and tables are not held up by it
		List<Map<String, Object>> sampleSql = null;
		boolean sampleSqlPending = false;
		int sampleSqlMax = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_sampleSqlMax, DEFAULT_sampleSqlMax);
		ActiveSampleMatch sampleMatch = ActiveSampleMatch.of(spec, req.statementId);
		if (sampleMatch != null && sampleSqlMax > 0)
		{
			sampleSql = new ArrayList<>();
			Set<String> seen = new HashSet<>();
			if (StringUtil.hasValue(req.sqlTextHint))
				seen.add(normalizeWs(req.sqlTextHint));
			for (Map<String, Object> pm : "postgres".equals(sampleMatch.vendorKey) ? plansFound : Collections.<Map<String, Object>>emptyList())
			{
				Object pt = pm.get("planText");
				String qt = pt instanceof String ? PostgresErrorLogBgParser.findAutoExplainQueryText((String) pt) : null;
				if (StringUtil.isNullOrBlank(qt) || !seen.add(normalizeWs(qt)))
					continue;
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("text",       qt);
				m.put("source",     "auto_explain plan");
				m.put("sampleTime", nullToEmpty((String) pm.get("sampleTime")));
				m.put("truncated",  false);
				if (pm.get("planParams") != null)
					m.put("planParams", pm.get("planParams"));
				sampleSql.add(m);
			}
			sampleSql.sort(Comparator.comparing((Map<String, Object> m) -> String.valueOf(m.get("sampleTime"))).reversed());
			if (sampleSql.size() > sampleSqlMax)
				sampleSql = new ArrayList<>(sampleSql.subList(0, sampleSqlMax));
			sampleSqlPending = sampleSql.isEmpty();
		}

		// ASE SQL Capture: on-demand SPID-correlated per-statement wait events from MonSqlCapWaitInfo (same method as DSR)
		// ... and the executions themselves (one dot per execution in the Plan Samples chart), read by the same query
		List<Map<String, Object>> aseWaitStats = null;
		List<Object[]>            aseExecs     = new ArrayList<>();
		if ("ase".equals(spec.vendorKey) && "sqlcap".equals(spec.selectedSource) && StringUtil.hasValue(req.statementId))
			aseWaitStats = lookupAseSqlCapWaitStats(dayConns, req, aseExecs);

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("vendor",        spec.vendorKey);
		out.put("dbVendor",      spec.dbVendorName);
		out.put("dbmsVersion",   resolveDbmsVersion(dayConns));
		out.put("statementId",   req.statementId);
		out.put("dbname",        req.dbname);
		out.put("parsedTables",  new ArrayList<>(parsedTables));
		out.put("plans",         plansFound);
		if (planParams != null && !planParams.isEmpty())
			out.put("planParams", planParams);
		if (sampleSql != null && !sampleSql.isEmpty())
			out.put("sampleSql", sampleSql);
		if (sampleSqlPending)
			out.put("sampleSqlPending", true); // the page asks for them with action=sampleSql
		if (aseWaitStats != null && !aseWaitStats.isEmpty())
		{
			out.put("waitStats",       aseWaitStats);
			out.put("waitStatsSource", "ASE SQL Capture (MonSqlCapWaitInfo)");
			out.put("waitStatsNote",   "SPID-level waits from MonSqlCapWaitInfo correlated within +/-1s of statement execution (ASE monSysStatement does not record per-statement WaitEventIDs). Can include waits from other statements or idle time (e.g. [250]) on that SPID -- be skeptical and use as guidance only (avg is per wait event).");
		}
		if (aseExecs.size() > MAX_ASE_EXECUTIONS)
			out.put("executionsTruncated", true);
		else if (!aseExecs.isEmpty())
		{
			aseExecs.sort(Comparator.comparingLong(e -> (Long) e[0]));
			out.put("executions", aseExecs); // [startMs, elapsedMs, cpuMs, lio, planId]
		}
		out.put("tables",        tablesFound);
		out.put("ddlContext",    ddlContext != null ? ddlContext.trim() : "");
		out.put("tableInfoHtml", tableInfoHtml != null ? tableInfoHtml.trim() : "");
		return out;
	}

	/**
	 * Queries {@code MonSqlCapStatements} joined to {@code MonSqlCapWaitInfo} across resolved daily PCS files
	 * for one statement key, matching {@link AseAbstract}'s DSR SPID-correlated wait event breakdown.
	 * <p>
	 * The executions read for that are also added to {@code outExecs} as {@code [startMs, elapsedMs, cpuMs, lio, planId]}
	 * (at most {@link #MAX_ASE_EXECUTIONS} + 1, so the caller can see there were more), for the Plan Samples chart.
	 */
	private static List<Map<String, Object>> lookupAseSqlCapWaitStats(List<DayConnection> dayConns, TopSqlRequest req, List<Object[]> outExecs)
	{
		if (dayConns == null || dayConns.isEmpty() || StringUtil.isNullOrBlank(req.statementId))
			return Collections.emptyList();

		Map<Integer, WaitCatAgg> byEvent = new LinkedHashMap<>();
		for (DayConnection dc : dayConns)
		{
			DbxConnection conn = dc.conn;
			if (conn == null || !hasTable(conn, "MonSqlCapStatements"))
				continue;

			Map<String, String> capCols = getTableColumnsCi(conn, "MonSqlCapStatements");
			Map<String, String> wCols   = hasTable(conn, "MonSqlCapWaitInfo") ? getTableColumnsCi(conn, "MonSqlCapWaitInfo") : Collections.emptyMap();
			String spidCol  = col(capCols, "spid");
			String kpidCol  = col(capCols, "kpid");
			String stCol    = col(capCols, "starttime");
			String etCol    = col(capCols, "endtime");
			String dbCol    = col(capCols, "dbname");
			String wSpid    = col(wCols,   "spid");
			String wKpid    = col(wCols,   "kpid");
			String wSample  = col(wCols,   "sampletime");
			String wEvId    = col(wCols,   "waiteventid");
			String wClsId   = col(wCols,   "waitclassid");
			String wCnt     = col(wCols,   "waits_diff");
			String wTime    = col(wCols,   "waittime_diff");

			if (stCol == null)
				continue;
			boolean canWaits = spidCol != null && kpidCol != null && etCol != null
					&& wSpid != null && wKpid != null && wSample != null && wEvId != null && wTime != null;

			// the plan id as the Top SQL list has it (PlanID, else SSQLID), so the chart can match an execution to its plan
			String elCol  = col(capCols, "elapsed_ms"),   cpuCol  = col(capCols, "cputime"),
			       lioCol = col(capCols, "logicalreads"), planCol = col(capCols, "planid"), ssqlCol = col(capCols, "ssqlid");
			String planExpr = (planCol != null && ssqlCol != null) ? "CASE WHEN cap." + planCol + " > 0 THEN cap." + planCol + " WHEN cap." + ssqlCol + " > 0 THEN cap." + ssqlCol + " ELSE 0 END"
					: planCol != null ? "cap." + planCol
					: ssqlCol != null ? "cap." + ssqlCol
					: "0";

			String n = col(capCols, "normjavasqlhashcode"), j = col(capCols, "javasqlhashcode"),
			       h = col(capCols, "hashkey"),             p = col(capCols, "procname");
			StringBuilder kExpr = new StringBuilder("CASE");
			for (String c : new String[] { n, j, h })
				if (c != null)
					kExpr.append(" WHEN cap.").append(c).append(" IS NOT NULL AND cap.").append(c).append(" NOT IN (-1, 0) THEN CAST(cap.").append(c).append(" AS VARCHAR)");
			kExpr.append(" ELSE ").append(p != null ? ("cap." + p) : "NULL").append(" END");

			// Two steps: first the executions of the statement, then their wait rows.
			// As one query (cap as a CTE) H2 drove the join from MonSqlCapWaitInfo and ran the cap filter (a CASE, no index) once per wait row:
			// 27 million rows read for one statement of a 25K statement day, ~6 s with the DSR indexes, and it grows with (statements * waits)
			boolean filterDb = StringUtil.hasValue(req.dbname) && dbCol != null;
			String capSql = "SELECT cap." + stCol + " AS [st]"
					+ (canWaits ? ", cap." + spidCol + " AS [spid], cap." + kpidCol + " AS [kpid], cap." + etCol + " AS [et]" : "")
					+ ", " + (elCol  != null ? "cap." + elCol  : "NULL") + " AS [el_ms]"
					+ ", " + (cpuCol != null ? "cap." + cpuCol : "NULL") + " AS [cpu_ms]"
					+ ", " + (lioCol != null ? "cap." + lioCol : "NULL") + " AS [lio]"
					+ ", " + planExpr + " AS [plan_id]"
					+ " FROM [MonSqlCapStatements] cap"
					+ " WHERE cap." + stCol + " >= ? AND cap." + stCol + " <= ?"
					+ "   AND (" + kExpr + ") = ?"
					+ (filterDb ? " AND LOWER(cap." + dbCol + ") = LOWER(?)" : "");

			List<Object> capSpid = new ArrayList<>();
			List<Object> capKpid = new ArrayList<>();
			List<Object> capSt   = new ArrayList<>();
			List<Object> capEt   = new ArrayList<>();
			try (PreparedStatement ps = prepare(conn, capSql))
			{
				int idx = 1;
				ps.setTimestamp(idx++, req.startTs);
				ps.setTimestamp(idx++, req.endTs);
				ps.setString(idx++, req.statementId);
				if (filterDb)
					ps.setString(idx++, req.dbname);

				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						Timestamp st = rs.getTimestamp("st");
						if (canWaits)
						{
							capSpid.add(rs.getInt("spid"));
							capKpid.add(rs.getInt("kpid"));
							capSt  .add(st);
							capEt  .add(rs.getTimestamp("et"));
						}
						if (outExecs != null && outExecs.size() <= MAX_ASE_EXECUTIONS && st != null)
						{
							String planId = rs.getString("plan_id");
							outExecs.add(new Object[] { st.getTime(), round1(rs.getDouble("el_ms")), round1(rs.getDouble("cpu_ms")), rs.getLong("lio"),
									(planId == null || "0".equals(planId)) ? "" : planId });
						}
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet.lookupAseSqlCapWaitStats (executions) failed: " + ex.getMessage());
				continue;
			}
			if (capSpid.isEmpty())
				continue;

			// The executions as an H2 TABLE() of arrays: H2 reads it first and finds the wait rows of each execution with the [sampleTime, SPID, KPID] index
			String sql = "SELECT sw." + wEvId + " AS [ev_id]"
					+ ", " + (wClsId != null ? "MAX(sw." + wClsId + ")" : "-1") + " AS [cls_id]"
					+ ", " + (wCnt   != null ? "COALESCE(SUM(sw." + wCnt + "), 0)" : "0") + " AS [w_cnt]"
					+ ", COALESCE(SUM(sw." + wTime + "), 0) AS [w_ms]"
					+ ", COALESCE(MAX(sw." + wTime + "), 0) AS [w_max]"
					+ " FROM TABLE([SPID] INT = ?, [KPID] INT = ?, [StartTime] TIMESTAMP = ?, [EndTime] TIMESTAMP = ?) cap"
					+ " INNER JOIN [MonSqlCapWaitInfo] sw"
					+ "   ON sw." + wSpid + " = cap.[SPID] AND sw." + wKpid + " = cap.[KPID]"
					+ "  AND sw." + wSample + " BETWEEN DATEADD(SECOND, -1, cap.[StartTime]) AND DATEADD(SECOND, 1, cap.[EndTime])"
					+ " WHERE sw." + wTime + " > 0"
					+ " GROUP BY sw." + wEvId;

			try (PreparedStatement ps = prepare(conn, sql))
			{
				ps.setArray(1, conn.createArrayOf("INTEGER",   capSpid.toArray()));
				ps.setArray(2, conn.createArrayOf("INTEGER",   capKpid.toArray()));
				ps.setArray(3, conn.createArrayOf("TIMESTAMP", capSt  .toArray()));
				ps.setArray(4, conn.createArrayOf("TIMESTAMP", capEt  .toArray()));

				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next())
					{
						int    evId  = rs.getInt(1);
						int    clsId = rs.getInt(2);
						long   cnt   = Math.max(0L, rs.getLong(3));
						double ms    = Math.max(0d, rs.getDouble(4));
						double maxMs = Math.max(0d, rs.getDouble(5));
						if (ms <= 0d)
							continue;

						WaitCatAgg agg = byEvent.computeIfAbsent(evId, id -> {
							WaitCatAgg x = new WaitCatAgg();
							String evDesc  = AseAbstract.getWaitEventDescription(id);
							String clsDesc = clsId >= 0 ? AseAbstract.getWaitClassDescription(clsId) : null;
							x.category       = "[" + id + "] " + (StringUtil.hasValue(evDesc) ? evDesc : ("WaitEvent " + id));
							x.waitClass      = clsDesc != null ? clsDesc : "";
							x.waitCategoryId = id;
							x.description    = MonWaitEventIdDictionary.getInstance().getWebToolTip(id);
							if (x.description == null)
								x.description = "<b>Event " + id + ": " + StringEscapeUtils.escapeHtml4(StringUtil.hasValue(evDesc) ? evDesc : "unknown") + "</b>"
									+ (StringUtil.hasValue(clsDesc) ? "<p>Wait class: " + StringEscapeUtils.escapeHtml4(clsDesc) + "</p>" : "")
									+ "<p><i>No detailed write-up for this event in DbxTune (SAP documents only the most common events).</i></p>";
							return x;
						});
						agg.add(ms, maxMs, cnt, -1);
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet.lookupAseSqlCapWaitStats failed: " + ex.getMessage());
			}
		}

		if (byEvent.isEmpty())
			return Collections.emptyList();

		List<WaitCatAgg> sorted = new ArrayList<>(byEvent.values());
		sorted.sort(Comparator.comparingDouble((WaitCatAgg w) -> w.totalWaitMs).reversed());
		double totalMs = 0d;
		for (WaitCatAgg w : sorted)
			totalMs += w.totalWaitMs;

		List<Map<String, Object>> out = new ArrayList<>(sorted.size());
		for (WaitCatAgg w : sorted)
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("category",       w.category);
			if (StringUtil.hasValue(w.waitClass))
				m.put("waitClass",  w.waitClass);
			m.put("waitCategoryId", w.waitCategoryId);
			if (StringUtil.hasValue(w.description))
				m.put("description", w.description);
			m.put("waitMs",         round1(w.totalWaitMs));
			m.put("pct",            totalMs > 0d ? round1(100.0 * w.totalWaitMs / totalMs) : 0d);
			m.put("avgWaitMs",      w.waitCount > 0L ? round2(w.totalWaitMs / w.waitCount) : round2(w.totalWaitMs));
			if (w.maxWaitMs > 0d)
				m.put("maxWaitMs",  round1(w.maxWaitMs));
			if (w.waitCount > 0L)
				m.put("waitCount",  w.waitCount);
			out.add(m);
		}
		return out;
	}

	// =========================================================================
	// Execution Plan Parameter Extraction (SQL Server, ASE, Oracle, Postgres)
	// =========================================================================

	private static final Pattern SS_INDEXED_PARAM_PATTERN   = Pattern.compile("^@[Pp]?(\\d+)$");
	private static final Pattern ORA_PEEKED_BIND_PATTERN    = Pattern.compile("^\\s*(\\d+)\\s*-\\s*(?:(:\\S+)\\s+)?\\((.+)\\)\\s*:\\s*(.+?)\\s*$");
	private static final Pattern ORA_MONITOR_BIND_PATTERN   = Pattern.compile("^\\|\\s*([^|]+?)\\s*\\|\\s*(\\d+)\\s*\\|\\s*([^|]+?)\\s*\\|\\s*([^|]+?)\\s*\\|$");
	private static final Pattern PG_QUERY_PARAMS_PATTERN    = Pattern.compile("Query Parameters\\s*:\\s*(.+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern PG_JSON_PARAMS_PATTERN     = Pattern.compile("\"Query Parameters\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

	private static class PlanParamEntry
	{
		int    pos;
		String name     = "";
		String dataType = "";
		String compile  = "";
		final Set<String> runtimes = new LinkedHashSet<>();

		void addRuntime(String v)
		{
			if (StringUtil.hasValue(v))
				runtimes.add(v.trim());
		}

		String runtimeJoined()
		{
			if (runtimes.isEmpty())
				return "";
			if (runtimes.size() == 1)
				return runtimes.iterator().next();
			StringBuilder sb = new StringBuilder();
			int i = 0;
			for (String r : runtimes)
			{
				if (i >= 3) { sb.append(" | ..."); break; }
				if (i > 0) sb.append(" | ");
				sb.append(r);
				i++;
			}
			return sb.toString();
		}

		boolean hasValue()
		{
			return StringUtil.hasValue(compile) || !runtimes.isEmpty();
		}
	}

	/**
	 * Extracts ordered compile and/or runtime parameter values from captured execution plans
	 * (SQL Server {@code ShowPlanXML}, SAP ASE {@code show_cached_plan_in_xml}, Oracle
	 * {@code DBMS_XPLAN} Peeked Binds / SQL Monitor Binds, PostgreSQL {@code Query Parameters}).
	 */
	static List<Map<String, Object>> extractPlanParameters(
			String vendorKey,
			List<Map<String, Object>> plansFound,
			String statementId,
			String sqlTextHint)
	{
		if (plansFound == null || plansFound.isEmpty())
			return Collections.emptyList();

		for (Map<String, Object> pm : plansFound)
		{
			Object ptObj = pm.get("planText");
			if (!(ptObj instanceof String))
				continue;
			String planText = ((String) ptObj).trim();
			if (planText.isEmpty())
				continue;

			List<PlanParamEntry> entries = extractPlanParamsFromSinglePlan(vendorKey, planText, statementId, sqlTextHint);
			if (entries == null || entries.isEmpty())
				continue;

			boolean anyValue = false;
			for (PlanParamEntry e : entries)
				if (e.hasValue()) { anyValue = true; break; }
			if (!anyValue)
				continue;

			List<Map<String, Object>> out = new ArrayList<>(entries.size());
			int pos = 1;
			for (PlanParamEntry e : entries)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("pos",      e.pos > 0 ? e.pos : pos);
				m.put("name",     e.name != null ? e.name : "");
				if (StringUtil.hasValue(e.dataType))
					m.put("dataType", e.dataType);
				if (StringUtil.hasValue(e.compile))
					m.put("compile",  e.compile);
				String rt = e.runtimeJoined();
				if (StringUtil.hasValue(rt))
					m.put("runtime",  rt);
				out.add(m);
				pos++;
			}
			return out;
		}
		return Collections.emptyList();
	}

	private static List<PlanParamEntry> extractPlanParamsFromSinglePlan(String vendorKey, String planText, String statementId, String sqlTextHint)
	{
		if (planText.contains("<ShowPlanXML") && planText.contains("ParameterList"))
			return extractSqlServerPlanParams(planText, statementId, sqlTextHint);

		if (planText.contains("<compileParameters>") || planText.contains("<execParameters>"))
			return extractAseXmlPlanParams(planText);

		if ("oracle".equals(vendorKey) || planText.contains("Peeked Binds") || planText.contains("SQL Plan Monitoring Details"))
			return extractOraclePlanParams(planText);

		if ("postgres".equals(vendorKey) || planText.contains("Query Parameters"))
			return extractPostgresPlanParams(planText);

		return Collections.emptyList();
	}

	private static Document parseXmlSafely(String xml) throws Exception
	{
		DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
		dbf.setNamespaceAware(false);
		try { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) {}
		try { dbf.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Exception ignored) {}
		try { dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Exception ignored) {}
		dbf.setXIncludeAware(false);
		dbf.setExpandEntityReferences(false);
		DocumentBuilder db = dbf.newDocumentBuilder();
		return db.parse(new InputSource(new StringReader(xml)));
	}

	private static List<PlanParamEntry> extractSqlServerPlanParams(String xmlText, String statementId, String sqlTextHint)
	{
		try
		{
			Document doc = parseXmlSafely(xmlText);
			Element chosenParamList = null;

			// Prefer the <ParameterList> belonging to the <StmtSimple> matching statementId (QueryHash) or SQL text
			NodeList paramLists = doc.getElementsByTagName("ParameterList");
			if (paramLists.getLength() == 0)
				return Collections.emptyList();

			String normStmtId = statementId != null ? statementId.trim().toLowerCase(Locale.ROOT) : "";
			String normHint   = normalizeSqlForMatch(sqlTextHint);
			if (normHint.length() > 160)
				normHint = normHint.substring(0, 160);

			if (paramLists.getLength() > 1 && (!normStmtId.isEmpty() || !normHint.isEmpty()))
			{
				for (int i = 0; i < paramLists.getLength(); i++)
				{
					Node pl = paramLists.item(i);
					Element stmtEl = findAncestorStmtElement(pl);
					if (stmtEl == null)
						continue;
					String qh = stmtEl.getAttribute("QueryHash");
					if (!normStmtId.isEmpty() && StringUtil.hasValue(qh) && qh.trim().equalsIgnoreCase(normStmtId))
					{
						chosenParamList = (Element) pl;
						break;
					}
					if (chosenParamList == null && !normHint.isEmpty())
					{
						String stNorm = normalizeSqlForMatch(stmtEl.getAttribute("StatementText"));
						String ptNorm = normalizeSqlForMatch(stmtEl.getAttribute("ParameterizedText"));
						if ((!stNorm.isEmpty() && (stNorm.contains(normHint) || normHint.contains(stNorm)))
								|| (!ptNorm.isEmpty() && (ptNorm.contains(normHint) || normHint.contains(ptNorm))))
						{
							chosenParamList = (Element) pl;
						}
					}
				}
			}
			if (chosenParamList == null)
				chosenParamList = (Element) paramLists.item(0);

			List<PlanParamEntry> raw = new ArrayList<>();
			NodeList kids = chosenParamList.getChildNodes();
			for (int i = 0; i < kids.getLength(); i++)
			{
				Node n = kids.item(i);
				if (n.getNodeType() != Node.ELEMENT_NODE || !"ColumnReference".equals(n.getNodeName()))
					continue;
				Element e = (Element) n;
				PlanParamEntry p = new PlanParamEntry();
				p.name     = e.getAttribute("Column");
				p.dataType = e.getAttribute("ParameterDataType");
				if (e.hasAttribute("ParameterCompiledValue"))
					p.compile = e.getAttribute("ParameterCompiledValue");
				if (e.hasAttribute("ParameterRuntimeValue"))
					p.addRuntime(e.getAttribute("ParameterRuntimeValue"));
				raw.add(p);
			}
			if (raw.isEmpty())
				return Collections.emptyList();

			// SQL Server emits <ParameterList> in reverse order; if all params are numbered (@P0/@P1 or @1/@2), sort by number
			boolean allIndexed = true;
			for (PlanParamEntry p : raw)
			{
				if (p.name == null || !SS_INDEXED_PARAM_PATTERN.matcher(p.name.trim()).matches())
				{
					allIndexed = false;
					break;
				}
			}
			if (allIndexed)
			{
				raw.sort(Comparator.comparingInt(p -> {
					Matcher m = SS_INDEXED_PARAM_PATTERN.matcher(p.name.trim());
					return m.matches() ? Integer.parseInt(m.group(1)) : Integer.MAX_VALUE;
				}));
			}
			else
			{
				Collections.reverse(raw);
			}

			for (int i = 0; i < raw.size(); i++)
				raw.get(i).pos = i + 1;
			return raw;
		}
		catch (Exception ex)
		{
			_logger.debug("TopSqlServlet.extractSqlServerPlanParams failed: " + ex.getMessage());
			return Collections.emptyList();
		}
	}

	private static Element findAncestorStmtElement(Node n)
	{
		Node cur = n != null ? n.getParentNode() : null;
		while (cur != null)
		{
			if (cur.getNodeType() == Node.ELEMENT_NODE && cur.getNodeName().startsWith("Stmt"))
				return (Element) cur;
			cur = cur.getParentNode();
		}
		return null;
	}

	/** Normalizes whitespace and strips any leading sp_executesql "(@P0 ..., @P1 ...)" declaration header for matching. */
	private static String normalizeSqlForMatch(String sql)
	{
		if (StringUtil.isNullOrBlank(sql))
			return "";
		String s = sql.trim();
		if (s.startsWith("("))
		{
			int afterOpen = 1;
			while (afterOpen < s.length() && Character.isWhitespace(s.charAt(afterOpen)))
				afterOpen++;
			if (afterOpen < s.length() && s.charAt(afterOpen) == '@')
			{
				int depth = 0;
				boolean inQ = false;
				for (int i = 0; i < s.length(); i++)
				{
					char c = s.charAt(i);
					if (c == '\'')
						inQ = !inQ;
					else if (!inQ)
					{
						if (c == '(') depth++;
						else if (c == ')')
						{
							depth--;
							if (depth == 0)
							{
								s = s.substring(i + 1).trim();
								break;
							}
						}
					}
				}
			}
		}
		return s.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static List<PlanParamEntry> extractAseXmlPlanParams(String xmlText)
	{
		Map<String, PlanParamEntry> byKey = new LinkedHashMap<>();
		try
		{
			parseAseParamSection(xmlText, "compileParameters", true,  byKey);
			parseAseParamSection(xmlText, "execParameters",    false, byKey);
		}
		catch (Exception ex)
		{
			_logger.debug("TopSqlServlet.extractAseXmlPlanParams failed: " + ex.getMessage());
		}
		if (byKey.isEmpty())
			return Collections.emptyList();

		List<PlanParamEntry> out = new ArrayList<>(byKey.values());
		out.sort(Comparator.comparingInt(p -> p.pos > 0 ? p.pos : Integer.MAX_VALUE));
		return out;
	}

	private static void parseAseParamSection(String xmlText, String tagName, boolean isCompile, Map<String, PlanParamEntry> byKey)
	{
		String openTag  = "<" + tagName + ">";
		String closeTag = "</" + tagName + ">";
		int start = xmlText.indexOf(openTag);
		if (start < 0)
			return;
		int end = xmlText.indexOf(closeTag, start);
		if (end < 0)
			return;

		String frag = xmlText.substring(start, end + closeTag.length());
		try
		{
			Document doc = parseXmlSafely(frag);
			NodeList params = doc.getElementsByTagName("parameter");
			for (int i = 0; i < params.getLength(); i++)
			{
				Node n = params.item(i);
				if (n.getNodeType() != Node.ELEMENT_NODE)
					continue;
				Element el = (Element) n;
				String name   = firstChildTagText(el, "name");
				String numStr = firstChildTagText(el, "number");
				String type   = firstChildTagText(el, "type");
				String val    = firstChildTagText(el, "value");

				int num = -1;
				if (StringUtil.hasValue(numStr))
					try { num = Integer.parseInt(numStr.trim()); } catch (NumberFormatException ignored) {}

				String key = num > 0 ? ("#" + num) : (StringUtil.hasValue(name) ? name.trim() : ("#" + (i + 1)));
				PlanParamEntry entry = byKey.computeIfAbsent(key, k -> new PlanParamEntry());
				if (num > 0 && entry.pos <= 0)
					entry.pos = num;
				if (StringUtil.hasValue(name) && StringUtil.isNullOrBlank(entry.name))
					entry.name = name.trim();
				if (StringUtil.hasValue(type) && StringUtil.isNullOrBlank(entry.dataType))
					entry.dataType = type.trim();

				if (isCompile)
				{
					if (StringUtil.hasValue(val) && StringUtil.isNullOrBlank(entry.compile))
						entry.compile = val.trim();
				}
				else
				{
					entry.addRuntime(val);
				}
			}
		}
		catch (Exception ex)
		{
			_logger.debug("TopSqlServlet.parseAseParamSection(" + tagName + ") failed: " + ex.getMessage());
		}
	}

	private static String firstChildTagText(Element parent, String tag)
	{
		NodeList nl = parent.getElementsByTagName(tag);
		if (nl == null || nl.getLength() == 0)
			return "";
		String s = nl.item(0).getTextContent();
		return s != null ? s : "";
	}

	private static List<PlanParamEntry> extractOraclePlanParams(String planText)
	{
		Map<Integer, PlanParamEntry> byPos = new LinkedHashMap<>();
		String[] lines = planText.split("\\r?\\n");
		boolean inPeeked   = false;
		boolean inCaptured = false;   // "Captured Binds": V$SQL_BIND_CAPTURE, added below the plan by OracleCmUtils.getExecutionPlanText()
		boolean inBinds    = false;

		for (String rawLine : lines)
		{
			String trimmed = rawLine.trim();
			if (trimmed.startsWith("Peeked Binds") || trimmed.startsWith("Captured Binds"))
			{
				inPeeked   = trimmed.startsWith("Peeked Binds");
				inCaptured = !inPeeked;
				inBinds    = false;
				continue;
			}
			if (trimmed.equalsIgnoreCase("Binds"))
			{
				inBinds    = true;
				inPeeked   = false;
				inCaptured = false;
				continue;
			}
			if (inPeeked || inCaptured)
			{
				if (trimmed.isEmpty() || trimmed.startsWith("---"))
					continue;
				Matcher m = ORA_PEEKED_BIND_PATTERN.matcher(rawLine);
				if (m.matches())
				{
					// Peeked Binds often has only the position ("1 - (NUMBER): 42"): the name then comes from the Captured Binds, or is ":<pos>" (below)
					int    pos  = Integer.parseInt(m.group(1));
					String name = m.group(2) != null ? m.group(2).trim() : null;
					String type = m.group(3).trim();
					String val  = m.group(4).trim();
					PlanParamEntry e = byPos.computeIfAbsent(pos, k -> { PlanParamEntry x = new PlanParamEntry(); x.pos = k; return x; });
					if (StringUtil.isNullOrBlank(e.name))     e.name     = name;
					if (StringUtil.isNullOrBlank(e.dataType)) e.dataType = type;
					if (inPeeked && StringUtil.isNullOrBlank(e.compile)) e.compile = val;
					if (inCaptured)                                      e.addRuntime(val);
				}
				else if (!Character.isWhitespace(rawLine.charAt(0)))
				{
					inPeeked   = false;
					inCaptured = false;
				}
			}
			else if (inBinds)
			{
				if (trimmed.isEmpty() || trimmed.startsWith("===") || trimmed.startsWith("---"))
					continue;
				if (!trimmed.startsWith("|"))
				{
					inBinds = false;
					continue;
				}
				Matcher m = ORA_MONITOR_BIND_PATTERN.matcher(trimmed);
				if (m.matches())
				{
					String name = m.group(1).trim();
					int    pos  = Integer.parseInt(m.group(2));
					String type = m.group(3).trim();
					String val  = m.group(4).trim();
					if ("Name".equalsIgnoreCase(name))
						continue;
					PlanParamEntry e = byPos.computeIfAbsent(pos, k -> { PlanParamEntry x = new PlanParamEntry(); x.pos = k; return x; });
					if (StringUtil.isNullOrBlank(e.name))     e.name     = name;
					if (StringUtil.isNullOrBlank(e.dataType)) e.dataType = type;
					e.addRuntime(val);
				}
			}
		}
		if (byPos.isEmpty())
			return Collections.emptyList();

		List<PlanParamEntry> out = new ArrayList<>(byPos.values());
		out.sort(Comparator.comparingInt(p -> p.pos));
		for (PlanParamEntry e : out)
			if (StringUtil.isNullOrBlank(e.name))
				e.name = ":" + e.pos;
		return out;
	}

	private static List<PlanParamEntry> extractPostgresPlanParams(String planText)
	{
		String rawList = null;
		Matcher jm = PG_JSON_PARAMS_PATTERN.matcher(planText);
		if (jm.find())
		{
			rawList = jm.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
		}
		else
		{
			Matcher tm = PG_QUERY_PARAMS_PATTERN.matcher(planText);
			if (tm.find())
				rawList = tm.group(1).trim();
		}
		if (StringUtil.isNullOrBlank(rawList))
			return Collections.emptyList();

		// Split "$1 = 'a, b', $2 = 42" on commas outside single-quoted literals
		List<String> parts = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		boolean inQuote = false;
		for (int i = 0; i < rawList.length(); i++)
		{
			char ch = rawList.charAt(i);
			if (ch == '\'')
			{
				cur.append(ch);
				if (inQuote && i + 1 < rawList.length() && rawList.charAt(i + 1) == '\'')
					cur.append(rawList.charAt(++i));
				else
					inQuote = !inQuote;
			}
			else if (ch == ',' && !inQuote)
			{
				parts.add(cur.toString().trim());
				cur.setLength(0);
			}
			else
			{
				cur.append(ch);
			}
		}
		if (cur.length() > 0)
			parts.add(cur.toString().trim());

		List<PlanParamEntry> out = new ArrayList<>();
		for (String part : parts)
		{
			int eq = part.indexOf('=');
			if (eq <= 0)
				continue;
			String name = part.substring(0, eq).trim();
			String val  = part.substring(eq + 1).trim();
			if (!name.startsWith("$") || val.isEmpty())
				continue;
			int pos = -1;
			try { pos = Integer.parseInt(name.substring(1)); } catch (NumberFormatException ignored) {}
			PlanParamEntry e = new PlanParamEntry();
			e.pos     = pos > 0 ? pos : (out.size() + 1);
			e.name    = name;
			e.compile = val;
			out.add(e);
		}
		return out;
	}

	private static final Pattern XML_OBJECT_TAG_PATTERN = Pattern.compile("<Object\\b([^>]*)/?>", Pattern.CASE_INSENSITIVE);
	private static final Pattern XML_ATTR_DB_PATTERN    = Pattern.compile("\\bDatabase=\"\\[?([^\"\\]]+)\\]?\"", Pattern.CASE_INSENSITIVE);
	private static final Pattern XML_ATTR_SCH_PATTERN   = Pattern.compile("\\bSchema=\"\\[?([^\"\\]]+)\\]?\"", Pattern.CASE_INSENSITIVE);
	private static final Pattern XML_ATTR_TAB_PATTERN   = Pattern.compile("\\bTable=\"\\[?([^\"\\]]+)\\]?\"", Pattern.CASE_INSENSITIVE);
	private static final Pattern ASE_XML_TAB_PATTERN    = Pattern.compile("<(?:objName|TableName)>\\s*([^<]+?)\\s*</(?:objName|TableName)>", Pattern.CASE_INSENSITIVE);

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
				else if ("ase".equals(spec.vendorKey) && (planText.contains("<objName>") || planText.contains("<TableName>")))
				{
					Matcher m = ASE_XML_TAB_PATTERN.matcher(planText);
					while (m.find())
					{
						String tab = m.group(1).trim();
						if (!tab.isEmpty() && !tab.startsWith("#") && !tab.startsWith("@") && !tab.toLowerCase(Locale.ROOT).startsWith("worktable"))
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
			boolean isAse = DbUtils.isProductName(spec.dbVendorName, DbUtils.DB_PROD_NAME_SYBASE_ASE);
			for (String tab : remaining)
			{
				Set<String> single = Collections.singleton(tab);
				// Pass blank currentDbname for 3-part cross-DB names so *Abstract HTML doesn't filter them out
				boolean has3PartDb = tab.indexOf('.') > 0 && tab.indexOf('.') != tab.lastIndexOf('.');
				String lookupDb = has3PartDb ? "" : effectiveDb;

				String pt;
				String ht;
				if (isAse)
				{
					// Single-pass ASE lookup: builds plain-text DDL/sizes and HTML table from the same AseTableInfo set
					String[] pair = callAseTablePlainTextAndHtml(conn, lookupDb, single);
					pt = pair[0];
					ht = pair[1];
				}
				else
				{
					pt = callVendorTablePlainText(conn, spec.dbVendorName, lookupDb, single);
					String usedDb = lookupDb;
					if (StringUtil.isNullOrBlank(pt) && StringUtil.hasValue(lookupDb))
					{
						pt = callVendorTablePlainText(conn, spec.dbVendorName, "", single);
						if (StringUtil.hasValue(pt))
							usedDb = "";
					}
					ht = "";
					if (StringUtil.hasValue(pt))
					{
						ht = callVendorTableHtml(conn, spec.dbVendorName, usedDb, single);
						// If currentDbname filtered out all rows (empty tbody), retry without dbname restriction
						if (StringUtil.hasValue(usedDb) && !htmlHasTableDataRows(ht))
						{
							String retryHt = callVendorTableHtml(conn, spec.dbVendorName, "", single);
							if (htmlHasTableDataRows(retryHt))
								ht = retryHt;
						}
					}
				}

				if (StringUtil.hasValue(pt))
				{
					plainSb.append(pt.trim()).append("\n\n");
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

	private static boolean htmlHasTableDataRows(String html)
	{
		if (StringUtil.isNullOrBlank(html))
			return false;
		String lo = html.toLowerCase(Locale.ROOT);
		return lo.contains("<td") || lo.contains("<li");
	}

	private static String[] callAseTablePlainTextAndHtml(DbxConnection conn, String dbname, Set<String> tableList)
	{
		try
		{
			return AseAbstract.getTableInfoPlainTextAndHtml(conn, dbname, tableList, true, "qs-tableinfo");
		}
		catch (Exception ex)
		{
			_logger.warn("TopSqlServlet.callAseTablePlainTextAndHtml failed for dbname='" + dbname + "', tables=" + tableList + ": " + ex.getMessage(), ex);
		}
		return new String[] { "", "" };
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
			_logger.warn("TopSqlServlet.callVendorTablePlainText failed for vendor='" + dbVendor + "', tables=" + tableList + ": " + ex.getMessage(), ex);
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
			_logger.warn("TopSqlServlet.callVendorTableHtml failed for vendor='" + dbVendor + "', tables=" + tableList + ": " + ex.getMessage(), ex);
		}
		return "";
	}

	private static String escapeHtmlBasic(String s)
	{
		if (s == null) return "";
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/**
	 * The Query Store query_ids of a detail request: the statementId when it is a query_id, plus the 'queryIds' the page sent
	 * for a query_hash group (literal SQL variants, see TopSqlRequest.groupVariants).
	 */
	private static Set<Long> queryStoreIds(TopSqlRequest req)
	{
		Set<Long> ids = new LinkedHashSet<>();
		for (String part : (req.statementId + "," + req.queryIds).split(","))
		{
			String p = part.trim();
			if (isPositiveNumeric(p))
			{
				try { ids.add(Long.parseLong(p)); }
				catch (NumberFormatException ignored) {}
			}
		}
		return ids;
	}

	private static void lookupPlansInQueryStore(
			DbxConnection conn,
			String dbname,
			Set<Long> queryIds,
			String planHandleHint,
			Set<String> seenPlans,
			List<Map<String, Object>> plansFound)
	{

		// Parse any observed qsplan:<id> handles so those exact plan_ids are prioritized even if a query has >10 historical plans
		Set<Long> preferredPlanIds = new LinkedHashSet<>();
		if (StringUtil.hasValue(planHandleHint))
		{
			for (String part : planHandleHint.split(","))
			{
				String p = part.trim();
				if (p.toLowerCase(Locale.ROOT).startsWith("qsplan:"))
				{
					try { preferredPlanIds.add(Long.parseLong(p.substring(7).trim())); }
					catch (NumberFormatException ignored) {}
				}
			}
		}

		if (queryIds.isEmpty() && preferredPlanIds.isEmpty())
			return;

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

			String cPlanId   = "[" + pCols.get("plan_id") + "]";
			String cQueryId  = "[" + pCols.getOrDefault("query_id", "query_id") + "]";
			String cPlanXml  = "[" + pCols.get("query_plan") + "]";
			String cForced   = hasForced   ? ("[" + pCols.get("is_forced_plan") + "]")          : "FALSE";
			String cLastComp = hasLastComp ? ("[" + pCols.get("last_compile_start_time") + "]") : "NULL";

			String orderPrefix = "";
			if (!preferredPlanIds.isEmpty())
			{
				StringBuilder inList = new StringBuilder();
				for (Long pid : preferredPlanIds)
				{
					if (inList.length() > 0) inList.append(',');
					inList.append(pid.longValue());
				}
				orderPrefix = "CASE WHEN " + cPlanId + " IN (" + inList + ") THEN 0 ELSE 1 END, ";
			}

			String sql = conn.quotifySqlString(
					"SELECT " + cPlanId
					+ ", " + cForced
					+ ", " + cLastComp
					+ ", " + cPlanXml
					+ " FROM " + qsTab(qsSch, "query_store_plan")
					// the query_ids (a query_hash group has several), or the plans seen in the window (a plan_id is unique in the database)
					+ " WHERE " + (queryIds.isEmpty() ? "FALSE" : cQueryId + " IN (" + joinLongs(queryIds) + ")")
					+ (preferredPlanIds.isEmpty() ? "" : " OR " + cPlanId + " IN (" + joinLongs(preferredPlanIds) + ")")
					+ " ORDER BY " + orderPrefix + cPlanId + " DESC LIMIT 10");

			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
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

						String dedupKey = schDb + ":plan_id=" + planId;
						if (!seenPlans.add(dedupKey))
							continue;
						String key = dedupKey + (forced ? " (FORCED)" : "");

						Map<String, Object> pm = new LinkedHashMap<>();
						pm.put("planKey",    key);
						pm.put("planId",     String.valueOf(planId));
						pm.put("isForced",   forced);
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

	/** The numbers as a SQL IN list (numbers only: nothing to bind) */
	private static String joinLongs(Set<Long> ids)
	{
		return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
	}

	/** The SQL text of the first of the query_ids (the variants of a query_hash group differ only in their literals) */
	private static String lookupSqlTextInQueryStore(DbxConnection conn, String dbname, Set<Long> queryIds)
	{
		if (queryIds.isEmpty())
			return "";
		long queryId = queryIds.iterator().next();

		for (String qsSch : listQueryStoreSchemas(conn))
		{
			String schDb = qsSch.substring(3);
			if (StringUtil.hasValue(dbname) && !dbname.equalsIgnoreCase(schDb))
				continue;
			Map<String, String> qCols  = getSchemaTableColumnsCi(conn, qsSch, "query_store_query");
			Map<String, String> qtCols = getSchemaTableColumnsCi(conn, qsSch, "query_store_query_text");
			if (!qCols.containsKey("query_id") || !qCols.containsKey("query_text_id") || !qtCols.containsKey("query_sql_text"))
				continue;

			String sql = conn.quotifySqlString(
					"SELECT qt.[query_sql_text]"
					+ " FROM " + qsTab(qsSch, "query_store_query") + " q"
					+ " INNER JOIN " + qsTab(qsSch, "query_store_query_text") + " qt ON q.[query_text_id] = qt.[query_text_id]"
					+ " WHERE q.[query_id] = ? LIMIT 1");
			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
				ps.setLong(1, queryId);
				try (ResultSet rs = ps.executeQuery())
				{
					if (rs.next())
					{
						String txt = readClobOrString(rs, 1);
						if (StringUtil.hasValue(txt))
							return txt;
					}
				}
			}
			catch (Exception ignored) {}
		}
		return "";
	}

	private static void lookupPlansInDdlStorage(
			DbxConnection conn,
			String statementId,
			String planHandle,
			Set<String> seenPlans,
			List<Map<String, Object>> plansFound)
	{
		Set<String> keys = new LinkedHashSet<>();
		if (StringUtil.hasValue(planHandle))
		{
			for (String part : planHandle.split(","))
			{
				String p = part.trim();
				if (!p.isEmpty() && keys.size() < 10)
					keys.add(p);
			}
		}
		if (StringUtil.hasValue(statementId))
			keys.add(statementId.trim());
		if (keys.isEmpty())
			return;

		Map<String, String> cols = getTableColumnsCi(conn, "MonDdlStorage");
		boolean hasOptdiag = cols.containsKey("optdiagtext");

		String sql = conn.quotifySqlString(
				"SELECT [objectName], [source], [sampleTime], [objectText], [extraInfoText]"
				+ (hasOptdiag ? ", [optdiagText]" : "")
				+ " FROM [MonDdlStorage]"
				+ " WHERE LOWER([dbname]) = LOWER(?) AND ("
				+ "   LOWER([objectName]) = LOWER(?) OR LOWER([objectName]) LIKE LOWER(?) ESCAPE '\\'"
				+ " ) LIMIT 60"); // Postgres: one row per plan shape (queryId, queryId_<shapeHash>), at most 50 a day

		for (String k : keys)
		{
			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
				ps.setString(1, PersistentCounterHandler.STATEMENT_CACHE_NAME);
				ps.setString(2, k);
				ps.setString(3, k.replace("\\", "\\\\").replace("_", "\\_").replace("%", "\\%") + "\\_%"); // SQL Server: plan_handle_query_plan_hash (a later plan of the same plan_handle)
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
						String shape = PgPlanShape.shapeHash(planText); // Postgres plans (JSON / text): the plan shape, to merge with the GCP samples by shape
						if (shape != null)
							pm.put("shapeHash", shape);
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

	private static final int MAX_ASE_EXPANDED_PLANS = 20;

	/**
	 * Lightweight batch enrichment for top-N ASE statements: queries MonDdlStorage (statement_cache)
	 * by exact cached objectName (*ss...* / *sq...*) to count how many cached &lt;plan&gt; entries exist,
	 * populating {@link StatementAgg#storedPlanCount} for left-side badges.
	 */
	private static void enrichAseStoredPlanCounts(List<DayConnection> dayConns, VendorSpec spec, List<StatementAgg> topList)
	{
		if (dayConns == null || dayConns.isEmpty() || topList == null || topList.isEmpty())
			return;

		Map<String, List<StatementAgg>> objLowToStmts = new LinkedHashMap<>();
		for (StatementAgg sa : topList)
		{
			Set<String> names = new LinkedHashSet<>();
			if (StringUtil.hasValue(sa.objectName) && sa.objectName.startsWith("*"))
				names.add(sa.objectName.trim());
			if (StringUtil.hasValue(sa.planHandle) && sa.planHandle.startsWith("*"))
				names.add(sa.planHandle.trim());
			for (PlanAgg pa : sa.planMap.values())
			{
				if (StringUtil.hasValue(pa.planHandle) && pa.planHandle.startsWith("*"))
					names.add(pa.planHandle.trim());
			}
			for (String nm : names)
				objLowToStmts.computeIfAbsent(nm.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(sa);
		}
		if (objLowToStmts.isEmpty())
			return;

		Map<StatementAgg, Set<String>> planIdsByStmt = new IdentityHashMap<>();
		Map<StatementAgg, Integer>     anonCntByStmt = new IdentityHashMap<>();
		Set<String> resolvedObjLow = new HashSet<>();

		for (int d = dayConns.size() - 1; d >= 0 && resolvedObjLow.size() < objLowToStmts.size(); d--)
		{
			DbxConnection conn = dayConns.get(d).conn;
			if (conn == null || !hasTable(conn, "MonDdlStorage"))
				continue;

			List<String> pending = new ArrayList<>();
			for (String k : objLowToStmts.keySet())
				if (!resolvedObjLow.contains(k))
					pending.add(k);
			if (pending.isEmpty())
				break;

			// Batch IN query in chunks of 40
			for (int off = 0; off < pending.size(); off += 40)
			{
				List<String> chunk = pending.subList(off, Math.min(pending.size(), off + 40));
				StringBuilder ph = new StringBuilder();
				for (int i = 0; i < chunk.size(); i++)
				{
					if (i > 0) ph.append(',');
					ph.append('?');
				}
				String sql = conn.quotifySqlString(
						"SELECT [objectName], [extraInfoText] FROM [MonDdlStorage]"
						+ " WHERE LOWER([dbname]) = LOWER(?) AND LOWER([objectName]) IN (" + ph + ")");
				try (PreparedStatement ps = conn.prepareStatement(sql))
				{
					ps.setString(1, PersistentCounterHandler.STATEMENT_CACHE_NAME);
					for (int i = 0; i < chunk.size(); i++)
						ps.setString(i + 2, chunk.get(i));
					try (ResultSet rs = ps.executeQuery())
					{
						while (rs.next())
						{
							String objName = rs.getString(1);
							if (objName == null)
								continue;
							String objLow = objName.trim().toLowerCase(Locale.ROOT);
							if (!resolvedObjLow.add(objLow))
								continue;

							String extTxt = readClobOrString(rs, 2);
							if (StringUtil.isNullOrBlank(extTxt))
								continue;

							List<String> ids = extractAseXmlPlanIdsFast(extTxt);
							int blkCnt = ids.isEmpty() ? countAseXmlPlanBlocks(extTxt) : ids.size();
							if (blkCnt <= 0)
								continue;

							List<StatementAgg> stmts = objLowToStmts.get(objLow);
							if (stmts == null)
								continue;
							for (StatementAgg sa : stmts)
							{
								if (!ids.isEmpty())
									planIdsByStmt.computeIfAbsent(sa, k -> new LinkedHashSet<>()).addAll(ids);
								else
									anonCntByStmt.merge(sa, blkCnt, Integer::sum);
							}
						}
					}
				}
				catch (Exception ex)
				{
					_logger.debug("TopSqlServlet.enrichAseStoredPlanCounts failed: " + ex.getMessage());
				}
			}
		}

		for (StatementAgg sa : topList)
		{
			Set<String> ids = planIdsByStmt.get(sa);
			int cnt = (ids != null ? ids.size() : 0) + anonCntByStmt.getOrDefault(sa, 0);
			if (cnt > 0)
				sa.storedPlanCount = cnt;
		}
	}

	/**
	 * ASE-specific MonDdlStorage plan lookup:
	 *  1. Collects all statement-cache object names (*ss...* / *sq...*) from planHandle, objectName,
	 *     and (for sqlcap) MonSqlCapStatements.ProcName; also matches 10-digit zero-padded SSQLID/Hashkey patterns.
	 *  2. Strips the "select show_cached_plan_in_xml(...)\n-----\n" preamble stored in MonDdlStorage.
	 *  3. Splits multi-&lt;plan&gt; ASE XML documents into individual selectable single-&lt;plan&gt; XML entries sorted
	 *     by worst total cached time (execCount * avgTime) descending, with per-plan planId and timing metadata.
	 */
	private static void lookupAsePlansInDdlStorage(
			List<DayConnection> dayConns,
			VendorSpec spec,
			TopSqlRequest req,
			Set<String> seenPlans,
			List<Map<String, Object>> plansFound)
	{
		Set<String> exactNames  = new LinkedHashSet<>();
		Set<String> numericKeys = new LinkedHashSet<>();

		if (StringUtil.hasValue(req.planHandle))
		{
			for (String part : req.planHandle.split(","))
			{
				String p = part.trim();
				if (p.isEmpty()) continue;
				if (p.startsWith("*"))
					exactNames.add(p);
				else if (isPositiveNumeric(p))
					numericKeys.add(p);
				else
					exactNames.add(p);
				if (exactNames.size() + numericKeys.size() >= 15)
					break;
			}
		}
		if (StringUtil.hasValue(req.objectName) && req.objectName.trim().startsWith("*"))
			exactNames.add(req.objectName.trim());
		if (StringUtil.hasValue(req.statementId))
		{
			String sid = req.statementId.trim();
			if (sid.startsWith("*"))
				exactNames.add(sid);
			else if (isPositiveNumeric(sid))
				numericKeys.add(sid);
		}

		// For ASE sqlcap, gather any additional *ss/*sq ProcName entries mapped to this normalized SQL hash
		if ("sqlcap".equals(spec.selectedSource) && StringUtil.hasValue(req.statementId) && exactNames.size() < 10)
			collectAseSqlCapStmtCacheNames(dayConns, req, exactNames, 10);

		List<Map<String, Object>> rawRows = new ArrayList<>();
		Set<String> seenObjLow = new HashSet<>();

		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "MonDdlStorage"))
				continue;

			Map<String, String> cols = getTableColumnsCi(conn, "MonDdlStorage");
			boolean hasOptdiag = cols.containsKey("optdiagtext");
			String selCols = "SELECT [objectName], [source], [sampleTime], [objectText], [extraInfoText]"
					+ (hasOptdiag ? ", [optdiagText]" : "")
					+ " FROM [MonDdlStorage]";

			// 1. Exact objectName matches (*ss...* / *sq...*)
			if (!exactNames.isEmpty())
			{
				String sqlExact = conn.quotifySqlString(
						selCols + " WHERE LOWER([dbname]) = LOWER(?) AND (LOWER([objectName]) = LOWER(?) OR LOWER([objectName]) LIKE LOWER(?)) LIMIT 10");
				for (String k : exactNames)
				{
					if (seenObjLow.contains(k.toLowerCase(Locale.ROOT)))
						continue;
					queryRawAseDdlRows(conn, sqlExact, hasOptdiag, seenObjLow, rawRows, k, k + "_%");
				}
			}

			// 2. For ASE Statement Cache (Hashkey / SSQLID) or when no exact match was found,
			//    match ASE's zero-padded naming convention: *ss<10-digit-SSQLID>_<10-digit-Hashkey>ss* / *sq...*
			if (("cache".equals(spec.selectedSource) || rawRows.isEmpty()) && !numericKeys.isEmpty())
			{
				String sqlPad = conn.quotifySqlString(
						selCols + " WHERE LOWER([dbname]) = LOWER(?) AND ("
						+ "   LOWER([objectName]) = LOWER(?)"
						+ "   OR LOWER([objectName]) LIKE LOWER(?)"
						+ "   OR LOWER([objectName]) LIKE LOWER(?)"
						+ "   OR LOWER([objectName]) LIKE LOWER(?)"
						+ " ) LIMIT 10");
				for (String nk : numericKeys)
				{
					String pad10 = formatAsePad10(nk);
					if (pad10 == null)
						continue;
					queryRawAseDdlRows(conn, sqlPad, hasOptdiag, seenObjLow, rawRows,
							nk, "*ss" + pad10 + "_%", "*sq" + pad10 + "_%", "%_" + pad10 + "ss*");
				}
			}
		}

		if (rawRows.isEmpty())
			return;

		List<Map<String, Object>> expanded = expandAseXmlPlans(rawRows);
		for (Map<String, Object> pm : expanded)
		{
			String dedup = StringUtil.hasValue((String) pm.get("planId"))
					? ("ase_plan_" + pm.get("planId"))
					: String.valueOf(pm.get("planKey"));
			if (seenPlans.add(dedup))
				plansFound.add(pm);
		}
	}

	private static void collectAseSqlCapStmtCacheNames(List<DayConnection> dayConns, TopSqlRequest req, Set<String> outNames, int limit)
	{
		for (int i = dayConns.size() - 1; i >= 0 && outNames.size() < limit; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "MonSqlCapStatements"))
				continue;

			Map<String, String> capCols = getTableColumnsCi(conn, "MonSqlCapStatements");
			String p   = col(capCols, "procname");
			String st  = col(capCols, "starttime");
			String db  = col(capCols, "dbname");
			String n   = col(capCols, "normjavasqlhashcode");
			String j   = col(capCols, "javasqlhashcode");
			String h   = col(capCols, "hashkey");
			if (p == null || st == null)
				continue;

			StringBuilder kExpr = new StringBuilder("CASE");
			for (String c : new String[] { n, j, h })
				if (c != null)
					kExpr.append(" WHEN ").append(c).append(" IS NOT NULL AND ").append(c).append(" NOT IN (-1, 0) THEN CAST(").append(c).append(" AS VARCHAR)");
			kExpr.append(" ELSE ").append(p).append(" END");

			boolean filterDb   = StringUtil.hasValue(req.dbname) && db != null;
			boolean filterTime = req.startTs != null && req.endTs != null;
			String sql = "SELECT DISTINCT " + p
					+ " FROM [MonSqlCapStatements]"
					+ " WHERE (" + kExpr + ") = ?"
					+ (filterTime ? " AND " + st + " >= ? AND " + st + " <= ?" : "")
					+ "   AND " + p + " LIKE '*%'"
					+ (filterDb ? " AND LOWER(" + db + ") = LOWER(?)" : "")
					+ " LIMIT " + limit;
			try (PreparedStatement ps = prepare(conn, sql))
			{
				int idx = 1;
				ps.setString(idx++, req.statementId);
				if (filterTime)
				{
					ps.setTimestamp(idx++, req.startTs);
					ps.setTimestamp(idx++, req.endTs);
				}
				if (filterDb)
					ps.setString(idx++, req.dbname);
				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next() && outNames.size() < limit)
					{
						String pn = rs.getString(1);
						if (StringUtil.hasValue(pn) && pn.trim().startsWith("*"))
							outNames.add(pn.trim());
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet.collectAseSqlCapStmtCacheNames failed: " + ex.getMessage());
			}
		}
	}

	private static void queryRawAseDdlRows(
			DbxConnection conn,
			String sql,
			boolean hasOptdiag,
			Set<String> seenObjLow,
			List<Map<String, Object>> outRows,
			String... patterns)
	{
		try (PreparedStatement ps = conn.prepareStatement(sql))
		{
			ps.setString(1, PersistentCounterHandler.STATEMENT_CACHE_NAME);
			for (int i = 0; i < patterns.length; i++)
				ps.setString(i + 2, patterns[i]);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					String objName = rs.getString(1);
					if (objName == null)
						continue;
					String objLow = objName.trim().toLowerCase(Locale.ROOT);
					if (!seenObjLow.add(objLow))
						continue;
					String objTxt = readClobOrString(rs, 4);
					String extTxt = readClobOrString(rs, 5);
					String optTxt = hasOptdiag ? readClobOrString(rs, 6) : "";
					String planText = StringUtil.hasValue(extTxt) ? extTxt
							: (StringUtil.hasValue(optTxt) ? optTxt : objTxt);
					if (StringUtil.isNullOrBlank(planText))
						continue;

					Map<String, Object> row = new LinkedHashMap<>();
					row.put("planKey",    objName.trim());
					row.put("source",     nullToEmpty(rs.getString(2)));
					Timestamp st = rs.getTimestamp(3);
					row.put("sampleTime", st != null ? new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(st) : "");
					row.put("planText",   planText);
					outRows.add(row);
				}
			}
		}
		catch (Exception ex)
		{
			_logger.debug("queryRawAseDdlRows failed: " + ex.getMessage());
		}
	}

	private static boolean isPositiveNumeric(String s)
	{
		if (s == null || s.isEmpty() || s.length() > 18)
			return false;
		for (int i = 0; i < s.length(); i++)
		{
			char c = s.charAt(i);
			if (c < '0' || c > '9')
				return false;
		}
		try { return Long.parseLong(s) > 0L; }
		catch (NumberFormatException ex) { return false; }
	}

	private static String formatAsePad10(String numStr)
	{
		if (!isPositiveNumeric(numStr))
			return null;
		try
		{
			long v = Long.parseLong(numStr);
			return String.format(Locale.ROOT, "%010d", v);
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
	}

	/**
	 * Strips any non-XML preamble (such as {@code select show_cached_plan_in_xml(...)\n-----\n})
	 * and trailing text after {@code </query>} from an ASE XML plan. Returns null if not an ASE XML plan.
	 */
	static String stripAseXmlPreamble(String rawText)
	{
		if (StringUtil.isNullOrBlank(rawText))
			return null;
		String lower = rawText.toLowerCase(Locale.ROOT);
		int xmlPos   = lower.indexOf("<?xml");
		int queryPos = findTagStartCi(lower, "query", 0);
		int start;
		if (xmlPos >= 0 && (queryPos < 0 || xmlPos < queryPos))
			start = xmlPos;
		else if (queryPos >= 0)
			start = queryPos;
		else
			return null;

		int endClose = lower.lastIndexOf("</query>");
		if (endClose > start)
			return rawText.substring(start, endClose + "</query>".length()).trim();
		return rawText.substring(start).trim();
	}

	private static int findTagStartCi(String lowerXml, String tagLower, int fromIdx)
	{
		String needle = "<" + tagLower;
		int pos = fromIdx;
		while (pos >= 0 && pos < lowerXml.length())
		{
			int idx = lowerXml.indexOf(needle, pos);
			if (idx < 0)
				return -1;
			int after = idx + needle.length();
			if (after < lowerXml.length())
			{
				char ch = lowerXml.charAt(after);
				if (ch == '>' || Character.isWhitespace(ch))
					return idx;
			}
			pos = after;
		}
		return -1;
	}

	private static int countAseXmlPlanBlocks(String rawText)
	{
		String clean = stripAseXmlPreamble(rawText);
		if (clean == null)
			return 0;
		String lower = clean.toLowerCase(Locale.ROOT);
		int scanFrom = lower.indexOf("</text>");
		scanFrom = scanFrom >= 0 ? scanFrom + "</text>".length() : 0;
		int count = 0;
		int pos = scanFrom;
		while (true)
		{
			int pStart = findTagStartCi(lower, "plan", pos);
			if (pStart < 0)
				break;
			int pEnd = lower.indexOf("</plan>", pStart);
			count++;
			pos = pEnd >= 0 ? (pEnd + "</plan>".length()) : (pStart + 5);
		}
		return count;
	}

	private static List<String> extractAseXmlPlanIdsFast(String rawText)
	{
		List<String> ids = new ArrayList<>();
		String clean = stripAseXmlPreamble(rawText);
		if (clean == null)
			return ids;
		String lower = clean.toLowerCase(Locale.ROOT);
		int scanFrom = lower.indexOf("</text>");
		scanFrom = scanFrom >= 0 ? scanFrom + "</text>".length() : 0;
		int pos = scanFrom;
		while (true)
		{
			int pStart = findTagStartCi(lower, "plan", pos);
			if (pStart < 0)
				break;
			int pEnd = lower.indexOf("</plan>", pStart);
			int blockEnd = pEnd >= 0 ? (pEnd + "</plan>".length()) : clean.length();
			String block = clean.substring(pStart, blockEnd);
			String pid = extractXmlSimpleTagValue(block, "planId");
			if (StringUtil.hasValue(pid))
				ids.add(pid);
			pos = blockEnd;
		}
		return ids;
	}

	private static String extractXmlSimpleTagValue(String xml, String tagName)
	{
		String lower = xml.toLowerCase(Locale.ROOT);
		String tagLow = tagName.toLowerCase(Locale.ROOT);
		int s = findTagStartCi(lower, tagLow, 0);
		if (s < 0)
			return "";
		int gt = xml.indexOf('>', s);
		if (gt < 0)
			return "";
		int e = lower.indexOf("</" + tagLow + ">", gt + 1);
		if (e < 0)
			return "";
		return xml.substring(gt + 1, e).trim();
	}

	private static double parseDoubleSafe(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return -1d;
		try { return Double.parseDouble(s.trim()); }
		catch (NumberFormatException ex) { return -1d; }
	}

	private static long parseLongSafe(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return -1L;
		try { return Long.parseLong(s.trim()); }
		catch (NumberFormatException ex) { return -1L; }
	}

	private static String shortenAseStmtCacheName(String objectName)
	{
		if (StringUtil.isNullOrBlank(objectName))
			return "";
		String s = objectName.trim();
		if (s.startsWith("*") && s.endsWith("ss*") && s.length() > 4)
			s = s.substring(1, s.length() - 3);
		int under = s.indexOf('_');
		if (under > 3)
		{
			// Strip leading zeros from SSQLID prefix: sq0001673519 -> sq1673519
			String pfx = s.substring(0, 2);
			String num = s.substring(2, under).replaceFirst("^0+(?!$)", "");
			return pfx + num;
		}
		return s;
	}

	private static class AseExpandedPlan
	{
		String objName;
		String source;
		String sampleTime;
		String planId;
		String planStatus;
		String planSharing;
		long   execCount   = -1L;
		double avgTimeUs   = -1d;
		double maxTimeUs   = -1d;
		double totalTimeUs = 0d;
		boolean hasOpTree;
		int    origOrder;
		String planText;
	}

	/**
	 * Cleans preambles and splits multi-&lt;plan&gt; ASE {@code show_cached_plan_in_xml} rows into
	 * individual standalone XML plan entries sorted by worst total cached time descending.
	 */
	static List<Map<String, Object>> expandAseXmlPlans(List<Map<String, Object>> rawRows)
	{
		List<AseExpandedPlan> all = new ArrayList<>();
		Set<String> distinctObjNames = new LinkedHashSet<>();
		int seq = 0;

		for (Map<String, Object> row : rawRows)
		{
			String objName    = nullToEmpty((String) row.get("planKey"));
			String source     = nullToEmpty((String) row.get("source"));
			String sampleTime = nullToEmpty((String) row.get("sampleTime"));
			String rawText    = nullToEmpty((String) row.get("planText"));

			String cleanXml = stripAseXmlPreamble(rawText);
			if (cleanXml == null)
			{
				// Classic sp_showplan text or non-XML entry: pass through as-is
				AseExpandedPlan ep = new AseExpandedPlan();
				ep.objName    = objName;
				ep.source     = source;
				ep.sampleTime = sampleTime;
				ep.planText   = rawText;
				ep.hasOpTree  = true;
				ep.origOrder  = seq++;
				all.add(ep);
				continue;
			}

			String lower = cleanXml.toLowerCase(Locale.ROOT);
			int scanFrom = lower.indexOf("</text>");
			scanFrom = scanFrom >= 0 ? scanFrom + "</text>".length() : 0;

			List<int[]> planSpans = new ArrayList<>();
			int pos = scanFrom;
			while (true)
			{
				int pStart = findTagStartCi(lower, "plan", pos);
				if (pStart < 0)
					break;
				int pEnd = lower.indexOf("</plan>", pStart);
				if (pEnd < 0)
					break;
				int closeEnd = pEnd + "</plan>".length();
				planSpans.add(new int[] { pStart, closeEnd });
				pos = closeEnd;
			}

			if (planSpans.isEmpty())
			{
				// Session showplan_in_xml or XML without <plan> wrapper: keep clean XML as single entry
				AseExpandedPlan ep = new AseExpandedPlan();
				ep.objName    = objName;
				ep.source     = source;
				ep.sampleTime = sampleTime;
				ep.planText   = cleanXml;
				ep.hasOpTree  = true;
				ep.origOrder  = seq++;
				all.add(ep);
				continue;
			}

			distinctObjNames.add(objName);
			String header = cleanXml.substring(0, planSpans.get(0)[0]).trim();
			List<AseExpandedPlan> rowPlans = new ArrayList<>(planSpans.size());
			boolean anyHasOpTree = false;

			for (int[] sp : planSpans)
			{
				String block = cleanXml.substring(sp[0], sp[1]).trim();
				String blockLow = block.toLowerCase(Locale.ROOT);
				AseExpandedPlan ep = new AseExpandedPlan();
				ep.objName     = objName;
				ep.source      = source;
				ep.sampleTime  = sampleTime;
				ep.planId      = extractXmlSimpleTagValue(block, "planId");
				ep.planStatus  = extractXmlSimpleTagValue(block, "planStatus");
				ep.planSharing = extractXmlSimpleTagValue(block, "planSharing");
				ep.execCount   = parseLongSafe(extractXmlSimpleTagValue(block, "execCount"));
				ep.avgTimeUs   = parseDoubleSafe(extractXmlSimpleTagValue(block, "avgTime"));
				ep.maxTimeUs   = parseDoubleSafe(extractXmlSimpleTagValue(block, "maxTime"));
				ep.totalTimeUs = (ep.execCount > 0L && ep.avgTimeUs > 0d) ? (ep.execCount * ep.avgTimeUs) : 0d;
				ep.hasOpTree   = findTagStartCi(blockLow, "optree", 0) >= 0;
				ep.origOrder   = seq++;
				ep.planText    = header + "\n\t" + block + "\n</query>";
				if (ep.hasOpTree)
					anyHasOpTree = true;
				rowPlans.add(ep);
			}

			for (AseExpandedPlan ep : rowPlans)
			{
				if (!anyHasOpTree || ep.hasOpTree)
					all.add(ep);
			}
		}

		// Sort worst total cached time first (matching dbxShowplanAse.js)
		all.sort((a, b) -> {
			int cmp = Double.compare(b.totalTimeUs, a.totalTimeUs);
			if (cmp != 0) return cmp;
			cmp = Double.compare(b.avgTimeUs, a.avgTimeUs);
			if (cmp != 0) return cmp;
			cmp = Long.compare(b.execCount, a.execCount);
			if (cmp != 0) return cmp;
			return Integer.compare(a.origOrder, b.origOrder);
		});

		boolean multiObj = distinctObjNames.size() > 1;
		List<Map<String, Object>> out = new ArrayList<>();
		Set<String> seenIds = new HashSet<>();

		for (AseExpandedPlan ep : all)
		{
			if (out.size() >= MAX_ASE_EXPANDED_PLANS)
				break;
			if (StringUtil.hasValue(ep.planId) && !seenIds.add(ep.planId))
				continue;

			String planKey;
			if (StringUtil.hasValue(ep.planId))
				planKey = multiObj
						? (shortenAseStmtCacheName(ep.objName) + " / planId=" + ep.planId)
						: ("planId=" + ep.planId);
			else
				planKey = ep.objName;

			Map<String, Object> pm = new LinkedHashMap<>();
			pm.put("planKey", planKey);
			if (StringUtil.hasValue(ep.planId))
				pm.put("planId", ep.planId);
			if (StringUtil.hasValue(ep.objName) && ep.objName.startsWith("*"))
				pm.put("ssqlObjectName", ep.objName);
			if (ep.execCount >= 0L)
				pm.put("execCount", ep.execCount);
			if (ep.avgTimeUs >= 0d)
				pm.put("avgTimeMs", round2(ep.avgTimeUs / 1000.0));
			if (ep.maxTimeUs >= 0d)
				pm.put("maxTimeMs", round1(ep.maxTimeUs / 1000.0));
			if (StringUtil.hasValue(ep.planStatus))
				pm.put("planStatus", ep.planStatus);
			if (StringUtil.hasValue(ep.planSharing))
				pm.put("planSharing", ep.planSharing);
			pm.put("source",     ep.source);
			pm.put("sampleTime", ep.sampleTime);
			pm.put("planText",   ep.planText);
			out.add(pm);
		}
		return out;
	}

	/**
	 * How a statement of the Top SQL list is found in CmActiveStatements_abs (null = the vendor/source has no sample to show:
	 * Oracle and Db2 key a statement on its exact text, so their text already has the literals).
	 */
	static final class ActiveSampleMatch
	{
		final String   vendorKey;
		final String   idCol;      // CmActiveStatements_abs column (lower case)
		final String   dbCol;      // the database column (lower case), compared with req.dbname (null = not compared)
		final String   whereOp;    // "= ?" or "LIKE ?"
		final Object   idValue;    // bound to the '?'
		final String   noIdHint;   // the recording has no idCol

		private ActiveSampleMatch(String vendorKey, String idCol, String dbCol, String whereOp, Object idValue, String noIdHint)
		{
			this.vendorKey = vendorKey;
			this.idCol     = idCol;
			this.dbCol     = dbCol;
			this.whereOp   = whereOp;
			this.idValue   = idValue;
			this.noIdHint  = noIdHint;
		}

		static ActiveSampleMatch of(VendorSpec spec, String statementId)
		{
			if (StringUtil.isNullOrBlank(statementId))
				return null;
			String id = statementId.trim();
			switch (spec.vendorKey)
			{
				case "postgres":
				{
					// pg_stat_statements has the literals as $n; query_id = pg_stat_activity.query_id (PG 14+)
					try { return new ActiveSampleMatch("postgres", "query_id", "datname", "= ?", Long.parseLong(id),
							"No sample: CmActiveStatements has no query_id (PostgreSQL 14+ with compute_query_id = on/auto is needed to match a running statement to this one)."); }
					catch (NumberFormatException ex) { return null; }
				}
				case "sqlserver":
				{
					// the plan cache / Query Store row of a query_hash is one of its literal variants: the others ran with other literals
					byte[] hash = hexToBytes(id);
					return hash == null ? null : new ActiveSampleMatch("sqlserver", "query_hash", "database_name", "= ?", hash,
							"No sample: CmActiveStatements has no query_hash in this recording (it is recorded by SqlServerTune versions from December 2026 on).");
				}
				case "ase":
				{
					// Statement Cache: the text has its literals as @@@V0_INT...; a running cached statement executes as procedure *ss<SSQLID>_<Hashkey>ss*
					if (!"cache".equals(spec.selectedSource))
						return null;
					// (a negative Hashkey is written unsigned in the name: -735038220 = *ss..._3559929076ss*)
					long hashkey;
					try { hashkey = Long.parseLong(id); }
					catch (NumberFormatException ex) { return null; }
					String pad10 = String.format(Locale.ROOT, "%010d", hashkey < 0 ? hashkey + 0x1_0000_0000L : hashkey);
					return new ActiveSampleMatch("ase", "procname", null, "LIKE ?", "*s%\\_" + pad10 + "ss*", null);
				}
				default:
					return null;
			}
		}
	}

	/** "0x0a1b..." (or without 0x) to bytes, null if it is not hex */
	static byte[] hexToBytes(String hex)
	{
		String h = hex.startsWith("0x") || hex.startsWith("0X") ? hex.substring(2) : hex;
		if (h.isEmpty() || (h.length() % 2) != 0 || !h.matches("[0-9a-fA-F]+"))
			return null;
		byte[] b = new byte[h.length() / 2];
		for (int i = 0; i < b.length; i++)
			b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
		return b;
	}

	private static final Pattern ASE_STMT_CACHE_NAME = Pattern.compile("^\\*s[sq]\\d+_(\\d+)ss\\*$");

	/**
	 * ASE: the Hashkey of a Statement Cache procedure name (*ss0087948680_1345721111ss* = 1345721111), else "".
	 * The name has it unsigned, the Hashkey column is a signed int: *ss0816034295_3559929076ss* = -735038220
	 */
	static String aseStmtCacheHashkey(String procName)
	{
		Matcher m = procName == null ? null : ASE_STMT_CACHE_NAME.matcher(procName.trim());
		if (m == null || !m.matches())
			return "";
		long v = Long.parseLong(m.group(1));
		return String.valueOf(v > Integer.MAX_VALUE ? v - 0x1_0000_0000L : v);
	}

	/**
	 * The Inspector's Sample SQL Text when the 'detail' answer had none (sampleSqlPending): action=sampleSql, its own request, as it may take a while
	 * Answer: sampleSql (a list, maybe empty), sampleSqlHint (why there is none)
	 */
	public static Map<String, Object> executeSampleSql(List<DayConnection> dayConns, String appName, TopSqlRequest req)
	{
		Map<String, Object> out = new LinkedHashMap<>();
		int sampleSqlMax = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_sampleSqlMax, DEFAULT_sampleSqlMax);
		ActiveSampleMatch match = ActiveSampleMatch.of(resolveVendorSpec(appName, req.source, dayConns), req.statementId);
		List<Map<String, Object>> samples = (match == null || sampleSqlMax <= 0) ? new ArrayList<>() : lookupSampleSql(dayConns, req, match, sampleSqlMax);

		// SQL Server literal SQL: the other texts of the query_hash.
		// Plan Cache: as CmExecQueryStats recorded them (one row per sql_handle); Query Store: one query_id per text
		VendorSpec spec = resolveVendorSpec(appName, req.source, dayConns);
		int variantsMax = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_sampleSqlVariantsMax, DEFAULT_sampleSqlVariantsMax);
		boolean planCache  = "cache".equals(spec.selectedSource);
		boolean queryStore = "querystore".equals(spec.selectedSource);
		byte[] queryHash = "sqlserver".equals(spec.vendorKey) && (planCache || queryStore) && req.statementId.matches("(?i)0x[0-9a-f]+") ? hexToBytes(req.statementId) : null;
		if (queryHash != null && variantsMax > 0)
		{
			Set<String> seen = new HashSet<>();
			if (StringUtil.hasValue(req.sqlTextHint))
				seen.add(normalizeWs(req.sqlTextHint));
			for (Map<String, Object> m : samples)
				seen.add(normalizeWs((String) m.get("text")));

			// per text: [text, execs, elapsedMs, last seen, source]; days added up
			Map<String, Object[]> variants = new LinkedHashMap<>();
			if (queryStore)
				lookupQueryStoreVariants(dayConns, req, queryHash, seen, variants, variantsMax);
			for (DayConnection dc : planCache ? dayConns : Collections.<DayConnection>emptyList())
			{
				DbxConnection conn = dc.conn;
				if (conn == null || !hasTable(conn, spec.tableName))
					continue;
				DaySql d = buildDaySql(spec, conn, req);
				if (d == null || d.variantExpr == null || d.m[M_EXECS] == null || d.m[M_ELAPSED] == null || (d.textHashCol == null && d.textPlainCol == null))
					continue;
				String textSel = d.textHashCol != null ? "(SELECT [colVal] FROM " + d.textDccTable + " WHERE [hashId] = " + d.textHashCol + ")" : d.textPlainCol;
				String textKey = d.textHashCol != null ? d.textHashCol : d.textPlainCol;
				boolean byDb = d.dbExpr != null && StringUtil.hasValue(req.dbname);
				String sql = "SELECT " + textSel + " AS [txt], SUM(" + d.m[M_EXECS] + ") AS [execs], SUM(" + d.m[M_ELAPSED] + ") AS [elapsedMs], MAX(" + d.tsCol + ") AS [lastTs]"
						+ " FROM " + d.table
						+ " WHERE " + d.keyExpr + " = ?" + (byDb ? " AND " + d.dbExpr + " = ?" : "") + " AND " + d.tsCol + " >= ? AND " + d.tsCol + " <= ?"
						+ " GROUP BY " + d.variantExpr + ", " + textKey
						+ " ORDER BY [execs] DESC"
						+ " LIMIT " + (variantsMax + seen.size());
				try (PreparedStatement ps = prepare(conn, sql))
				{
					int p = 1;
					ps.setBytes(p++, queryHash);
					if (byDb)
						ps.setString(p++, req.dbname);
					ps.setTimestamp(p++, req.startTs);
					ps.setTimestamp(p++, req.endTs);
					try (ResultSet rs = ps.executeQuery())
					{
						while (rs.next())
						{
							String txt = readClobOrString(rs, 1).trim();
							String norm = normalizeWs(txt);
							if (txt.isEmpty() || seen.contains(norm))
								continue;
							Object[] v = variants.computeIfAbsent(norm, k -> new Object[] { txt, 0L, 0d, null, "CmExecQueryStats, literal variant" });
							v[1] = (Long) v[1] + rs.getLong(2);
							v[2] = (Double) v[2] + rs.getDouble(3);
							Timestamp ts = rs.getTimestamp(4);
							if (ts != null && (v[3] == null || ts.after((Timestamp) v[3])))
								v[3] = ts;
						}
					}
				}
				catch (Exception ex)
				{
					_logger.debug("executeSampleSql: literal variants lookup failed for query_hash " + req.statementId + ": " + ex.getMessage());
				}
			}
			SimpleDateFormat tsFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
			variants.values().stream()
				.sorted((a, b) -> { // most executions first, then the newest
					int cmp = Long.compare((Long) b[1], (Long) a[1]);
					return cmp != 0 ? cmp : String.valueOf(b[3]).compareTo(String.valueOf(a[3]));
				})
				.limit(variantsMax)
				.forEach(v -> {
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("text",       v[0]);
					m.put("source",     v[4]);
					m.put("sampleTime", v[3] == null ? "" : tsFmt.format((Timestamp) v[3]));
					m.put("truncated",  false);
					m.put("execs",      v[1]);
					m.put("avgMs",      (Long) v[1] > 0 ? (Double) v[2] / (Long) v[1] : null);
					samples.add(m);
				});
		}

		out.put("sampleSql", samples);
		if (samples.isEmpty() && match != null && sampleSqlMax > 0)
			out.put("sampleSqlHint", sampleSqlHint(dayConns, match));
		return out;
	}

	/**
	 * SQL Server Query Store, literal SQL: the texts (one query_id each) of a query_hash in the period, as variants of {@link #executeSampleSql}
	 * ([text, execs, elapsedMs, last seen, source] per normalized text). The Query Store is copied into every day file: an interval of a plan is counted once.
	 */
	private static void lookupQueryStoreVariants(List<DayConnection> dayConns, TopSqlRequest req, byte[] queryHash, Set<String> seen, Map<String, Object[]> variants, int variantsMax)
	{
		// query_id -> [query_text_id, execs, elapsedMs, last seen, the day's connection, qs schema]
		Map<Long, Object[]> byQueryId = new HashMap<>();
		Set<String> seenIntervals = new HashSet<>();
		for (int d = dayConns.size() - 1; d >= 0; d--)
		{
			DbxConnection conn = dayConns.get(d).conn;
			for (String qsSch : conn == null ? Collections.<String>emptyList() : listQueryStoreSchemas(conn))
			{
				if (StringUtil.hasValue(req.dbname) && !req.dbname.equalsIgnoreCase(qsSch.substring(3)))
					continue;
				if (!getSchemaTableColumnsCi(conn, qsSch, "query_store_query").containsKey("query_hash"))
					continue;
				String sql = conn.quotifySqlString(
						"SELECT q.[query_id], q.[query_text_id], p.[plan_id], i.[start_time], i.[end_time],"
						+ " SUM(rs.[count_executions]), SUM(CAST(rs.[count_executions] AS DOUBLE) * rs.[avg_duration]) / 1000.0"
						+ " FROM " + qsTab(qsSch, "query_store_query") + " q"
						+ " INNER JOIN " + qsTab(qsSch, "query_store_plan") + " p ON q.[query_id] = p.[query_id]"
						+ " INNER JOIN " + qsTab(qsSch, "query_store_runtime_stats") + " rs ON p.[plan_id] = rs.[plan_id]"
						+ " INNER JOIN " + qsTab(qsSch, "query_store_runtime_stats_interval") + " i ON rs.[runtime_stats_interval_id] = i.[runtime_stats_interval_id]"
						+ " WHERE q.[query_hash] = ? AND i.[end_time] >= ? AND i.[start_time] <= ?"
						+ " GROUP BY q.[query_id], q.[query_text_id], p.[plan_id], i.[start_time], i.[end_time]");
				try (PreparedStatement ps = conn.prepareStatement(sql))
				{
					ps.setBytes(1, queryHash);
					ps.setTimestamp(2, req.startTs);
					ps.setTimestamp(3, req.endTs);
					try (ResultSet rs = ps.executeQuery())
					{
						while (rs.next())
						{
							long qid = rs.getLong(1);
							Timestamp iStart = rs.getTimestamp(4);
							if (iStart == null || !seenIntervals.add(qsSch.toLowerCase(Locale.ROOT) + "|" + rs.getLong(3) + "|" + iStart.getTime()))
								continue;
							Object[] v = byQueryId.computeIfAbsent(qid, k -> new Object[] { 0L, 0L, 0d, null, conn, qsSch });
							v[0] = rs.getLong(2);
							v[1] = (Long) v[1] + rs.getLong(6);
							v[2] = (Double) v[2] + rs.getDouble(7);
							Timestamp iEnd = rs.getTimestamp(5);
							if (iEnd != null && (v[3] == null || iEnd.after((Timestamp) v[3])))
								v[3] = iEnd;
						}
					}
				}
				catch (Exception ex)
				{
					_logger.debug("lookupQueryStoreVariants: " + qsSch + " lookup failed for query_hash " + req.statementId + ": " + ex.getMessage());
				}
			}
		}

		// the texts, most executions first (a few more than shown: the statement's own text is left out)
		byQueryId.entrySet().stream()
			.sorted((a, b) -> Long.compare((Long) b.getValue()[1], (Long) a.getValue()[1]))
			.limit(variantsMax + seen.size())
			.forEach(e -> {
				Object[] q = e.getValue();
				DbxConnection conn = (DbxConnection) q[4];
				String qsSch = (String) q[5];
				String sql = conn.quotifySqlString("SELECT [query_sql_text] FROM " + qsTab(qsSch, "query_store_query_text") + " WHERE [query_text_id] = ?");
				try (PreparedStatement ps = conn.prepareStatement(sql))
				{
					ps.setLong(1, (Long) q[0]);
					try (ResultSet rs = ps.executeQuery())
					{
						String txt = rs.next() ? readClobOrString(rs, 1).trim() : "";
						String norm = normalizeWs(txt);
						if (txt.isEmpty() || seen.contains(norm))
							return;
						Object[] v = variants.computeIfAbsent(norm, k -> new Object[] { txt, 0L, 0d, null, "Query Store, literal variant (query_id " + e.getKey() + ")" });
						v[1] = (Long) v[1] + (Long) q[1];
						v[2] = (Double) v[2] + (Double) q[2];
						if (q[3] != null && (v[3] == null || ((Timestamp) q[3]).after((Timestamp) v[3])))
							v[3] = q[3];
					}
				}
				catch (Exception ex)
				{
					_logger.debug("lookupQueryStoreVariants: text of query_id " + e.getKey() + " failed: " + ex.getMessage());
				}
			});
	}

	/**
	 * Up to maxSamples ({@link #PROPKEY_sampleSqlMax}) real executions of the statement from CmActiveStatements_abs (see {@link ActiveSampleMatch}),
	 * samples in the requested period first, newest first, with their literals as they were written (bind parameters stay $1, @P0, ?...).
	 * (PostgreSQL auto_explain plans' 'Query Text' are found by the 'detail' action itself.)
	 * A text equal to the statement's own text (no other literals to show) is left out.
	 * Each entry: text, source, sampleTime, truncated (PostgreSQL: probably cut at track_activity_query_size).
	 */
	static List<Map<String, Object>> lookupSampleSql(List<DayConnection> dayConns, TopSqlRequest req, ActiveSampleMatch match, int maxSamples)
	{
		List<Map<String, Object>> out  = new ArrayList<>();
		Set<String>               seen = new HashSet<>();
		String normalized = normalizeWs(req.sqlTextHint);
		if (StringUtil.hasValue(normalized))
			seen.add(normalized);

		// 2. CmActiveStatements
		SimpleDateFormat tsFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		List<Object[]> cand = new ArrayList<>(); // [Timestamp, text, inPeriod]
		int inPeriodCount = 0;
		for (int i = dayConns.size() - 1; i >= 0 && inPeriodCount < maxSamples; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "CmActiveStatements_abs"))
				continue;

			Map<String, String> cols = getTableColumnsCi(conn, "CmActiveStatements_abs");
			String idCol   = cols.get(match.idCol);
			String timeCol = cols.get("sessionsampletime");
			String dbCol   = match.dbCol == null ? null : cols.get(match.dbCol);
			if (idCol == null || timeCol == null)
				continue;

			// only the SQL text columns (CmActiveStatements also has plans), read as the in-flight merge reads them
			// a dictionary compressed column: only the texts of these rows, by the dictionary's primary key (not the whole dictionary, it can be big)
			StringBuilder selCols = new StringBuilder("t.[" + timeCol + "]");
			String[][] textCols = activeSqlTextCols(match.vendorKey);
			for (String[] p : textCols)
			{
				String dccTable = (p[0] != null && cols.containsKey(p[0])) ? resolveDccTable(conn, "CmActiveStatements", cols.get(p[0])) : null;
				if (dccTable != null)
					selCols.append(", (SELECT d.[colVal] FROM [").append(dccTable).append("] d WHERE d.[hashId] = t.[").append(cols.get(p[0])).append("]) AS [").append(p[1]).append("]");
				else if (cols.containsKey(p[1]))
					selCols.append(", t.[").append(cols.get(p[1])).append("]");
			}

			boolean byDb = dbCol != null && StringUtil.hasValue(req.dbname);
			String sql = conn.quotifySqlString(
					"SELECT " + selCols + " FROM [CmActiveStatements_abs] t"
					+ " WHERE t.[" + idCol + "] " + match.whereOp + (byDb ? " AND t.[" + dbCol + "] = ?" : "")
					+ " ORDER BY CASE WHEN t.[" + timeCol + "] BETWEEN ? AND ? THEN 0 ELSE 1 END, t.[" + timeCol + "] DESC"
					+ " LIMIT 50");
			try (PreparedStatement ps = conn.prepareStatement(sql))
			{
				int p = 1;
				ps.setObject(p++, match.idValue);
				if (byDb)
					ps.setString(p++, req.dbname);
				ps.setTimestamp(p++, req.startTs);
				ps.setTimestamp(p++, req.endTs);
				try (ResultSet rs = ps.executeQuery())
				{
					ColIndex idx = new ColIndex(rs.getMetaData());
					while (rs.next())
					{
						Timestamp ts  = rs.getTimestamp(1);
						String    txt = firstNonBlankActiveSql(idx, rs, Collections.emptyMap(), textCols);
						if (ts == null || StringUtil.isNullOrBlank(txt))
							continue;
						boolean inPeriod = !ts.before(req.startTs) && !ts.after(req.endTs);
						cand.add(new Object[] { ts, txt.trim(), inPeriod });
						if (inPeriod)
							inPeriodCount++;
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("lookupSampleSql: CmActiveStatements_abs lookup failed for " + match.idCol + "=" + req.statementId + ": " + ex.getMessage());
			}
		}

		cand.sort((a, b) -> {
			int c = Boolean.compare((Boolean) b[2], (Boolean) a[2]);
			return c != 0 ? c : ((Timestamp) b[0]).compareTo((Timestamp) a[0]);
		});
		for (Object[] c : cand)
		{
			String txt = (String) c[1];
			if (!seen.add(normalizeWs(txt)))
				continue;
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("text",       txt);
			m.put("source",     "CmActiveStatements");
			m.put("sampleTime", tsFmt.format((Timestamp) c[0]));
			m.put("truncated",  "postgres".equals(match.vendorKey) && isProbablyCutAtQuerySize(txt));
			out.add(m);
			if (out.size() >= maxSamples)
				break;
		}
		return out;
	}

	/** Why there is no sample (one line, for the Inspector): the recording can't match a running statement to this one, or it was never caught */
	private static String sampleSqlHint(List<DayConnection> dayConns, ActiveSampleMatch match)
	{
		for (int i = dayConns.size() - 1; i >= 0; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "CmActiveStatements_abs"))
				continue;
			if (match.noIdHint != null && !getTableColumnsCi(conn, "CmActiveStatements_abs").containsKey(match.idCol))
				return match.noIdHint;
			break;
		}
		if ("postgres".equals(match.vendorKey))
			return "No sample: no auto_explain plan was logged for this statement, and it was not running when CmActiveStatements took a sample. "
					+ "auto_explain (auto_explain.log_min_duration) logs the real text of slow executions; on PostgreSQL 16+ auto_explain.log_parameter_max_length also logs the bind values ($1, $2...).";
		return "No sample: it was not running with other literals when CmActiveStatements took a sample.";
	}

	/** pg_stat_activity.query is cut at track_activity_query_size - 1 bytes (on a character boundary): a text that ends just below 1024, 2048, 4096... bytes probably was */
	static boolean isProbablyCutAtQuerySize(String txt)
	{
		int bytes = txt.getBytes(StandardCharsets.UTF_8).length;
		for (int size = 1024; size <= 1024 * 1024; size *= 2)
			if (bytes <= size - 1 && bytes >= size - 4)
				return true;
		return false;
	}

	/** Whitespace collapsed + lower case: to compare SQL texts */
	private static String normalizeWs(String s)
	{
		return s == null ? "" : s.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static void lookupPlanInActiveStatements(
			DbxConnection conn,
			String statementId,
			Set<String> seenPlans,
			List<Map<String, Object>> plansFound)
	{
		Map<String, String> cols = getTableColumnsCi(conn, "CmActiveStatements_abs");
		String planCol = firstPresentCol(cols, "query_plan", "livequeryplan", "execplan", "exec_plan", "optdiag");
		String idCol   = firstPresentCol(cols, "query_hash", "sql_id", "digest", "executable_id", "query_id", "queryid", "statement_hash");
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

	/**
	 * ASE SQL Capture, when MonDdlStorage has no cached XML plan for the statement: the plans seen for its
	 * slowest executions in the window (newest day first, identical plans only once):
	 * <ol>
	 *   <li>MonSqlCapStatements.PlanText - monSysPlanText, when the SQL Capture collects plan text</li>
	 *   <li>else CmActiveStatements_abs CachedPlanInXml, or ShowPlanText (sp_showplan), sampled while that
	 *       execution ran: same SPID, KPID and BatchID, SessionSampleTime between StartTime and EndTime</li>
	 * </ol>
	 */
	private static void lookupAsePlansFromSqlCapture(List<DayConnection> dayConns, TopSqlRequest req, Set<String> seenPlans, List<Map<String, Object>> plansFound)
	{
		final int maxPlans = 5;
		for (int i = dayConns.size() - 1; i >= 0 && plansFound.size() < maxPlans; i--)
		{
			DbxConnection conn = dayConns.get(i).conn;
			if (conn == null || !hasTable(conn, "MonSqlCapStatements"))
				continue;

			Map<String, String> capCols = getTableColumnsCi(conn, "MonSqlCapStatements");
			String spid  = col(capCols, "spid");
			String kpid  = col(capCols, "kpid");
			String batch = col(capCols, "batchid");
			String st    = col(capCols, "starttime");
			String et    = col(capCols, "endtime");
			String el    = col(capCols, "elapsed_ms");
			String db    = col(capCols, "dbname");
			String pt    = textColExpr(conn, "MonSqlCapStatements", capCols, "plantext");
			String p     = col(capCols, "procname");
			String n     = col(capCols, "normjavasqlhashcode");
			String j     = col(capCols, "javasqlhashcode");
			String h     = col(capCols, "hashkey");
			if (spid == null || kpid == null || batch == null || st == null || et == null || p == null)
				continue;

			// The statement id, same expression as the Top SQL list (see buildDaySql(), case "ase")
			StringBuilder kExpr = new StringBuilder("CASE");
			for (String c : new String[] { n, j, h })
				if (c != null)
					kExpr.append(" WHEN ").append(c).append(" IS NOT NULL AND ").append(c).append(" NOT IN (-1, 0) THEN CAST(").append(c).append(" AS VARCHAR)");
			kExpr.append(" ELSE ").append(p).append(" END");

			// The CmActiveStatements plan columns of this day (an older recording can lack them)
			Map<String, String> actCols = hasTable(conn, "CmActiveStatements_abs") ? getTableColumnsCi(conn, "CmActiveStatements_abs") : Collections.emptyMap();
			String actXml  = textColExpr(conn, "CmActiveStatements", actCols, "cachedplaninxml");
			String actText = textColExpr(conn, "CmActiveStatements", actCols, "showplantext");
			String actSql  = null;
			if ((actXml != null || actText != null) && col(actCols, "spid") != null && col(actCols, "kpid") != null && col(actCols, "batchid") != null && col(actCols, "sessionsampletime") != null)
			{
				actSql = "SELECT [SessionSampleTime], " + (actXml != null ? actXml : "NULL") + ", " + (actText != null ? actText : "NULL")
						+ " FROM [CmActiveStatements_abs]"
						+ " WHERE [SPID] = ? AND [KPID] = ? AND [BatchID] = ?"
						+ "   AND [SessionSampleTime] >= ? AND [SessionSampleTime] <= ?"
						+ " ORDER BY [SessionSampleTime] DESC"
						+ " LIMIT 10";
			}
			if (pt == null && actSql == null)
				continue;

			boolean filterDb   = StringUtil.hasValue(req.dbname) && db != null;
			boolean filterTime = req.startTs != null && req.endTs != null;
			String sql = "SELECT " + spid + ", " + kpid + ", " + batch + ", " + st + ", " + et + ", " + (pt != null ? pt : "NULL")
					+ " FROM [MonSqlCapStatements]"
					+ " WHERE (" + kExpr + ") = ?"
					+ (filterTime ? " AND " + st + " >= ? AND " + st + " <= ?" : "")
					+ (filterDb   ? " AND LOWER(" + db + ") = LOWER(?)" : "")
					+ (el != null ? " ORDER BY " + el + " DESC" : "")
					+ " LIMIT 20";
			try (PreparedStatement ps = prepare(conn, sql))
			{
				int idx = 1;
				ps.setString(idx++, req.statementId);
				if (filterTime)
				{
					ps.setTimestamp(idx++, req.startTs);
					ps.setTimestamp(idx++, req.endTs);
				}
				if (filterDb)
					ps.setString(idx++, req.dbname);

				try (ResultSet rs = ps.executeQuery())
				{
					while (rs.next() && plansFound.size() < maxPlans)
					{
						int       execSpid  = rs.getInt(1);
						int       execKpid  = rs.getInt(2);
						int       execBatch = rs.getInt(3);
						Timestamp execStart = rs.getTimestamp(4);
						Timestamp execEnd   = rs.getTimestamp(5);
						String    planText  = readClobOrString(rs, 6);
						if (!planText.contains("QUERY PLAN FOR"))
							planText = "";
						String    source    = "SQL Capture (monSysPlanText)";
						String    shortSrc  = "monSysPlanText";
						Timestamp planTime  = execStart;

						if (StringUtil.isNullOrBlank(planText) && actSql != null && execStart != null && execEnd != null)
						{
							try (PreparedStatement aps = prepare(conn, actSql))
							{
								aps.setInt      (1, execSpid);
								aps.setInt      (2, execKpid);
								aps.setInt      (3, execBatch);
								aps.setTimestamp(4, execStart);
								aps.setTimestamp(5, execEnd);
								try (ResultSet ars = aps.executeQuery())
								{
									while (ars.next() && StringUtil.isNullOrBlank(planText))
									{
										// Only real plans: the columns also hold "Not Available", a show_cached_plan_in_xml()
										// header with a null result, or sp_showplan messages like "The current batch id ... does not match"
										String xml  = stripAseXmlPreamble(readClobOrString(ars, 2));
										String text = readClobOrString(ars, 3);
										int    preS = text.indexOf("<pre>");
										int    preE = text.lastIndexOf("</pre>");
										if (text.startsWith("<html>") && preS >= 0 && preE > preS) // AseConnectionUtils.getShowplan(..., addHtmlTags=true)
											text = text.substring(preS + "<pre>".length(), preE);
										planTime = ars.getTimestamp(1);
										if (xml != null)
										{
											planText = xml;
											source   = "Active Statements (show_cached_plan_in_xml)";
											shortSrc = "cached XML";
										}
										else if (text.contains("QUERY PLAN FOR"))
										{
											planText = text;
											source   = "Active Statements (sp_showplan)";
											shortSrc = "sp_showplan";
										}
									}
								}
							}
						}

						if (StringUtil.isNullOrBlank(planText) || !seenPlans.add("ase_sqlcap_" + planText.trim().hashCode()))
							continue;

						Map<String, Object> pm = new LinkedHashMap<>();
						pm.put("planKey",    shortSrc + ", SPID " + execSpid);
						pm.put("source",     source);
						pm.put("planText",   planText);
						pm.put("sampleTime", planTime != null ? planTime.toString() : "");
						plansFound.add(pm);
					}
				}
			}
			catch (Exception ex)
			{
				_logger.debug("TopSqlServlet.lookupAsePlansFromSqlCapture failed: " + ex.getMessage());
			}
		}
	}

	/**
	 * SQL expression for a text column that can be dictionary compressed: the value from the
	 * {@code <dccBase>$dcc$<col>} table when the row holds the {@code <col>$dcc$} hash, else the plain column.
	 * null when the table has neither.
	 */
	private static String textColExpr(DbxConnection conn, String dccBase, Map<String, String> cols, String colLower)
	{
		String hashCol  = cols.get(colLower + "$dcc$");
		String dccTable = hashCol == null ? null : resolveDccTable(conn, dccBase, hashCol);
		if (dccTable != null)
			return "(SELECT [colVal] FROM [" + dccTable + "] WHERE [hashId] = [" + hashCol + "])";
		return col(cols, colLower);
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

	/** The bucket size: by the span, but never shorter than how often the CM samples (rounded up to a whole size) */
	private static int chooseBucketSeconds(long spanMs, int sampleIntervalSec)
	{
		int b = chooseBucketSeconds(spanMs);
		if (sampleIntervalSec > b)
			for (int nice : new int[] { 60, 120, 300, 600, 900, 1200, 1800, 3600, 7200, 14400, 28800, 86400 })
				if (nice >= sampleIntervalSec * 0.95)
					return Math.max(b, nice);
		return b;
	}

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
		String dccTable  = actualCol == null ? null : resolveDccTable(conn, dccBaseTable, actualCol);
		return dccTable == null ? Collections.emptyMap() : loadDccMap(conn, dccTable);
	}

	/**
	 * The dictionary table of a '$dcc$' column, with the column's exact case
	 * (e.g. 'sqltext$dcc$' -> 'CmStmntCacheDetails$dcc$sqltext', 'SQLText$dcc$' -> 'MonSqlCapStatements$dcc$SQLText'),
	 * else a case-insensitive match; null if there is none.
	 */
	private static String resolveDccTable(DbxConnection conn, String dccBaseTable, String actualCol)
	{
		if (actualCol == null || dccBaseTable == null)
			return null;

		String originCol = actualCol.endsWith("$dcc$")
				? actualCol.substring(0, actualCol.length() - "$dcc$".length())
				: actualCol;
		String candidateTable = dccBaseTable + "$dcc$" + originCol;
		if (hasTable(conn, candidateTable))
			return candidateTable;

		// Case-insensitive fallback via JDBC DatabaseMetaData
		try (ResultSet rs = conn.getMetaData().getTables(null, null, "%$dcc$%", new String[] { "TABLE", "BASE TABLE" }))
		{
			while (rs.next())
			{
				String tName = rs.getString("TABLE_NAME");
				if (tName != null && tName.equalsIgnoreCase(candidateTable))
					return tName;
			}
		}
		catch (Exception ignored) {}

		return null;
	}

	/**
	 * Safety net for top-N returned statements: if any row still has an unresolved 32/40/64-char
	 * digest hash as its SQL text (or empty SQL text on ASE Statement Cache where MonDdlStorage /
	 * MonSqlCapSQLText holds it), look it up across any *$dcc$* table or MonDdlStorage.
	 * <p>
	 * objectTextFromDdl: a row is a whole object (SQL Server procedures source), its text is the object's DDL in MonDdlStorage (dbname + objectName)
	 */
	private static void resolveAnyRemainingSqlHashes(List<DayConnection> dayConns, List<StatementAgg> topList, boolean objectTextFromDdl)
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

				// 3. A whole object (SQL Server procedure, function, trigger): its DDL, stored when it was among the top objects of a sample
				//    The schema (owner) is preferred when known, a same-named object of another schema otherwise
				if (objectTextFromDdl
						&& (sa.sqlText.isEmpty() || isLikelyRawDigestHash(sa.sqlText))
						&& StringUtil.hasValue(sa.dbname) && StringUtil.hasValue(sa.objectName)
						&& hasTable(conn, "MonDdlStorage"))
				{
					String q = conn.quotifySqlString(""
							+ "SELECT [objectText] \n"
							+ "FROM [MonDdlStorage] \n"
							+ "WHERE [dbname] = ? \n"
							+ "  AND [objectName] = ? \n" 
							+ "  AND [objectText] IS NOT NULL \n"
							+ "ORDER BY CASE WHEN [owner] = ? THEN 0 ELSE 1 END, [sampleTime] DESC LIMIT 1 \n");
					try (PreparedStatement ps = conn.prepareStatement(q))
					{
						ps.setString(1, sa.dbname);
						ps.setString(2, sa.objectName);
						ps.setString(3, sa.schemaOrUser);
						try (ResultSet rs = ps.executeQuery())
						{
							if (rs.next())
							{
								String objTxt = readClobOrString(rs, 1);
								if (StringUtil.hasValue(objTxt))
									sa.sqlText = truncate(objTxt, SQL_FULL_MAX_LEN);
							}
						}
					}
					catch (Exception ex)
					{
						_logger.debug("resolveAnyRemainingSqlHashes: MonDdlStorage object text failed for dbname='" + sa.dbname + "', objectName='" + sa.objectName + "': " + ex.getMessage());
					}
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
				long clobLen = clob.length();
				if (clobLen <= 0L)
					return "";
				StringBuilder sb = new StringBuilder((int) Math.min(clobLen, 1_048_576L));
				char[] buf = new char[8192];
				try (Reader r = clob.getCharacterStream())
				{
					int n;
					while ((n = r.read(buf)) != -1)
						sb.append(buf, 0, n);
				}
				return sb.toString();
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

	// =========================================================================
	// Cloud plan samples (GCP Cloud SQL Query Insights) of one statement
	// =========================================================================

	private static final int  CLOUD_PLANS_MAX_SAMPLES = 200;
	private static final long CLOUD_PLANS_TIMEOUT_MS  = 8_000L;
	private static final long CLOUD_PLANS_CACHE_TTL_MS = 3 * 60_000L;
	private static final int  CLOUD_PLANS_CACHE_SIZE   = 50;

	/** (query_id, window rounded to the minute) -> [createdMs, payload]: clicking around in the Inspector does not call GCP again */
	private static final Map<String, Object[]> CLOUD_PLANS_CACHE = Collections.synchronizedMap(new LinkedHashMap<String, Object[]>(16, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;
		@Override protected boolean removeEldestEntry(Map.Entry<String, Object[]> eldest) { return size() > CLOUD_PLANS_CACHE_SIZE; }
	});

	private static final java.util.concurrent.ExecutorService CLOUD_PLANS_EXECUTOR = java.util.concurrent.Executors.newCachedThreadPool(r -> {
		Thread t = new Thread(r, "TopSqlServlet-CloudPlans");
		t.setDaemon(true);
		return t;
	});

	/** trace id -> the sample (with its own plan text: actual times and rows), for {@link #executeCloudPlanSample}. Filled by executeCloudPlans, LRU */
	private static final int  CLOUD_SAMPLES_CACHE_SIZE = 1000;
	static final Map<String, CloudQueryPlan> CLOUD_SAMPLES_CACHE = Collections.synchronizedMap(new LinkedHashMap<String, CloudQueryPlan>(16, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;
		@Override protected boolean removeEldestEntry(Map.Entry<String, CloudQueryPlan> eldest) { return size() > CLOUD_SAMPLES_CACHE_SIZE; }
	});

	/** At most this many cloud ids of one statement are read (the same SQL text in several databases or by several users) */
	private static final int  CLOUD_PLANS_MAX_IDS      = 3;

	/**
	 * The sampled execution plans of one Postgres statement (query_id) in [startTs, endTs], grouped by plan shape.
	 * <p>
	 * The cloud has its own statement id (GCP Query Insights: query_hash, "Query ID" in the GCP Console), not the pg queryid:
	 * it is looked up by the statement's SQL text first, and returned in {@code cloudQueryIds} (empty = not found in the period).
	 * <pre>
	 * { available, reason, truncated, source, cloudQueryIds: [ "&lt;id&gt;" ],
	 *   plans:      [ { shapeHash, planText, samples, avgMs, maxMs, firstSeen, lastSeen } ],   (planText = the latest sample)
	 *   executions: [ { startMs, elapsedMs, planId: "pgshape:&lt;hash&gt;", traceId, cloudQueryId } ] }
	 * </pre>
	 */
	public static Map<String, Object> executeCloudPlans(CloudQueryPlanProvider provider, String queryId, String sqlText, String dbname, Timestamp startTs, Timestamp endTs)
	{
		return executeCloudPlans(provider, queryId, sqlText, dbname, startTs, endTs, true);
	}

	/** @param useCache false: ask the cloud again even if the answer is cached (a sample's plan text was dropped from CLOUD_SAMPLES_CACHE) */
	private static Map<String, Object> executeCloudPlans(CloudQueryPlanProvider provider, String queryId, String sqlText, String dbname, Timestamp startTs, Timestamp endTs, boolean useCache)
	{
		Map<String, Object> res = new LinkedHashMap<>();
		res.put("available",  false);
		res.put("reason",     "");
		res.put("truncated",  false);
		res.put("cloudQueryIds", new ArrayList<>());
		res.put("plans",      new ArrayList<>());
		res.put("executions", new ArrayList<>());

		if (provider == null || !provider.isAvailable())
		{
			res.put("reason", "No cloud plan source on this collector (GCP Cloud SQL Query Insights).");
			return res;
		}
		long qid;
		try { qid = Long.parseLong(StringUtil.hasValue(queryId) ? queryId.trim() : ""); }
		catch (NumberFormatException ex)
		{
			res.put("reason", "Not a Postgres query_id: '" + queryId + "'.");
			return res;
		}
		res.put("source", provider.getSourceName());
		if (StringUtil.isNullOrBlank(sqlText))
		{
			res.put("reason", "The SQL text of the statement is not known: it is needed to find the statement in " + provider.getSourceName() + ".");
			return res;
		}

		long nowMs   = System.currentTimeMillis();
		long endMs   = endTs   != null ? Math.min(endTs.getTime(), nowMs) : nowMs;
		long startMs = startTs != null ? startTs.getTime() : endMs - 3600_000L;
		java.time.Duration retention = provider.getRetention();
		if (retention != null)
			startMs = Math.max(startMs, nowMs - retention.toMillis());
		if (startMs >= endMs)
		{
			res.put("reason", "The period is older than what " + provider.getSourceName() + " keeps" + (retention != null ? " (" + retention.toDays() + " days)" : "") + ".");
			return res;
		}

		String cacheKey = qid + "|" + (startMs / 60_000L) + "|" + (endMs / 60_000L);
		Object[] cached = CLOUD_PLANS_CACHE.get(cacheKey);
		if (useCache && cached != null && nowMs - (Long) cached[0] < CLOUD_PLANS_CACHE_TTL_MS)
		{
			@SuppressWarnings("unchecked")
			Map<String, Object> payload = (Map<String, Object>) cached[1];
			return payload;
		}

		final java.time.Instant since = java.time.Instant.ofEpochMilli(startMs);
		final java.time.Instant until = java.time.Instant.ofEpochMilli(endMs);
		final List<String>         cloudIds = Collections.synchronizedList(new ArrayList<>());
		final List<CloudQueryPlan> samples  = Collections.synchronizedList(new ArrayList<>());
		java.util.concurrent.Future<?> fut = CLOUD_PLANS_EXECUTOR.submit(() -> {
			// the cloud's own id(s) of the statement, by its SQL text, then the samples of each
			for (String id : provider.findQueryIdsBySql(sqlText, dbname, since, until))
			{
				if (cloudIds.size() >= CLOUD_PLANS_MAX_IDS || samples.size() >= CLOUD_PLANS_MAX_SAMPLES)
					break;
				cloudIds.add(id);
				for (CloudQueryPlan p : provider.fetchPlansForQueryId(id, since, until, CLOUD_PLANS_MAX_SAMPLES - samples.size()))
					samples.add(p);
			}
			return null;
		});
		try
		{
			fut.get(CLOUD_PLANS_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
		}
		catch (java.util.concurrent.TimeoutException ex)
		{
			fut.cancel(true);
			res.put("reason", provider.getSourceName() + " did not answer within " + (CLOUD_PLANS_TIMEOUT_MS / 1000) + " seconds.");
			return res;
		}
		catch (Exception ex)
		{
			Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
			_logger.info("TopSqlServlet: cloudPlans for query_id " + qid + " failed: " + cause.getMessage());
			res.put("reason", provider.getSourceName() + ": " + cause.getMessage());
			return res;
		}

		// Group the samples by plan shape (oldest first, so the latest sample's plan text wins)
		List<CloudQueryPlan> sorted;
		synchronized (samples) { sorted = new ArrayList<>(samples); }
		sorted.sort(Comparator.comparing(p -> p.getCapturedAt() != null ? p.getCapturedAt() : java.time.Instant.EPOCH));

		Map<String, Map<String, Object>> byShape = new LinkedHashMap<>();
		List<Map<String, Object>> executions = new ArrayList<>();
		for (CloudQueryPlan p : sorted)
		{
			String shape = PgPlanShape.shapeHash(p.getPlanText());
			if (shape == null)
				continue;
			long   atMs = p.getCapturedAt() != null ? p.getCapturedAt().toEpochMilli() : 0L;
			double ms   = p.getExecutionTimeMs();

			Map<String, Object> plan = byShape.computeIfAbsent(shape, k -> {
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("shapeHash", k);
				m.put("samples",   0);
				m.put("sumMs",     0d);
				m.put("maxMs",     0d);
				m.put("firstSeen", atMs);
				return m;
			});
			plan.put("planText", p.getPlanText());
			plan.put("lastSeen", atMs);
			plan.put("samples",  (Integer) plan.get("samples") + 1);
			plan.put("sumMs",    (Double)  plan.get("sumMs") + ms);
			plan.put("maxMs",    Math.max((Double) plan.get("maxMs"), ms));

			Map<String, Object> e = new LinkedHashMap<>();
			e.put("startMs",   atMs);
			e.put("elapsedMs", ms);
			e.put("planId",    "pgshape:" + shape);
			e.put("traceId",   p.getTraceId());
			if (StringUtil.hasValue(p.getTraceId()))
				CLOUD_SAMPLES_CACHE.put(p.getTraceId(), p);
			e.put("cloudQueryId", p.getQueryHash());
			executions.add(e);
		}
		List<Map<String, Object>> plans = new ArrayList<>();
		for (Map<String, Object> plan : byShape.values())
		{
			double sumMs = (Double) plan.remove("sumMs");
			int    cnt   = (Integer) plan.get("samples");
			plan.put("avgMs", cnt > 0 ? sumMs / cnt : 0d);
			plans.add(plan);
		}

		res.put("available",  true);
		synchronized (cloudIds) { res.put("cloudQueryIds", new ArrayList<>(cloudIds)); }
		res.put("truncated",  sorted.size() >= CLOUD_PLANS_MAX_SAMPLES);
		res.put("plans",      plans);
		res.put("executions", executions);
		CLOUD_PLANS_CACHE.put(cacheKey, new Object[] { nowMs, res });
		return res;
	}

	/**
	 * One GCP Query Insights sample of a statement, by its trace id, with its own plan text (actual times and rows of that execution).
	 * The samples come from {@link #executeCloudPlans}; when it is not in the cache any more, they are fetched again for the period.
	 * <pre>
	 * { available, reason, traceId, cloudQueryId, capturedAt (ms), elapsedMs, shapeHash, source, planText }
	 * </pre>
	 */
	public static Map<String, Object> executeCloudPlanSample(CloudQueryPlanProvider provider, String queryId, String sqlText, String dbname, Timestamp startTs, Timestamp endTs, String traceId)
	{
		Map<String, Object> res = new LinkedHashMap<>();
		res.put("available", false);
		res.put("reason",    "");
		res.put("traceId",   traceId);
		if (StringUtil.isNullOrBlank(traceId))
		{
			res.put("reason", "No trace id given.");
			return res;
		}

		CloudQueryPlan p = CLOUD_SAMPLES_CACHE.get(traceId);
		if (p == null)
		{
			// not cached: the answer for the period may still be (its samples were pushed out of CLOUD_SAMPLES_CACHE), so ask the cloud again
			Map<String, Object> all = executeCloudPlans(provider, queryId, sqlText, dbname, startTs, endTs, false);
			if (!Boolean.TRUE.equals(all.get("available")))
			{
				res.put("reason", all.get("reason"));
				return res;
			}
			p = CLOUD_SAMPLES_CACHE.get(traceId);
		}
		if (p == null)
		{
			res.put("reason", "The sample " + traceId + " is not in the period any more.");
			return res;
		}
		res.put("available",    true);
		res.put("cloudQueryId", p.getQueryHash());
		res.put("capturedAt",   p.getCapturedAt() != null ? p.getCapturedAt().toEpochMilli() : 0L);
		res.put("elapsedMs",    p.getExecutionTimeMs());
		res.put("shapeHash",    PgPlanShape.shapeHash(p.getPlanText()));
		res.put("source",       p.getSource());
		res.put("planText",     p.getPlanText());
		return res;
	}

	private static Map<String, Object> errMap(String code, String message)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("error",   code);
		m.put("message", message != null ? message : "");
		return m;
	}
}

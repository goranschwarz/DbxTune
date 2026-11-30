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

import java.io.IOException;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.postgres.CmErrorLog;
import com.dbxtune.cm.postgres.CmPgDatabase;
import com.dbxtune.cm.postgres.PostgresDeadlock;
import com.dbxtune.cm.postgres.PostgresDeadlock.PgProcess;
import com.dbxtune.cm.postgres.PostgresDeadlockTimelinePainter;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.content.IReportChart;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

/**
 * PostgreSQL Deadlock section in the Daily Summary Report (mirroring {@code SqlServerDeadlocks}):
 * <ul>
 *   <li>Reads total and per-database deadlock counts from {@code CmPgDatabase_diff}.</li>
 *   <li>Parses {@code 40P01} ({@code deadlock_detected}) rows from {@code CmErrorLog_abs}, correlates
 *       nearby {@code LOG} lock-wait durations ({@code log_lock_waits = on}), and resolves numeric
 *       {@code dbOid}/{@code relOid} values from {@code CmPgDatabase_abs}, {@code CmPgTables_abs}, and {@code CmPgIndexes_abs}.</li>
 *   <li>Groups deadlocks by {@code ShapeKey}, renders swimlane timeline PNGs ({@link PostgresDeadlockTimelinePainter})
 *       with {@code regclass}/{@code ctid} lookup SQL, and links each deadlock to DbxCentral's {@code /deadlock/postgres} viewer.</li>
 * </ul>
 */
public class PostgresDeadlocks
extends PostgresAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final int MAX_SHAPES_IN_TABLE = 25;
	private static final int MAX_PICTURES        = 10;
	private static final int MAX_DETAIL_ROWS     = 500;

	private static final Pattern LOCK_WAIT_MSG_PATTERN = Pattern.compile(
			"^process\\s+(\\d+)\\s+(still\\s+waiting\\s+for|acquired|avoided\\s+deadlock\\s+for)\\s+\\S+\\s+on\\s+.+?\\s+after\\s+([0-9.]+)\\s*ms",
			Pattern.CASE_INSENSITIVE);

	private int                    _deadlockSummaryPeriodCount = -1;
	private boolean                _hasErrorLogTable           = false;
	private ResultSetTableModel    _perDbRstm                  = null;
	private IReportChart           _CmPgDatabase_Deadlocks     = null;
	private List<PostgresDeadlock> _deadlocks                  = new ArrayList<>();

	public PostgresDeadlocks(DailySummaryReportAbstract reportingInstance)
	{
		super(reportingInstance);
	}

	@Override
	public boolean hasMinimalMessageText()
	{
		return false;
	}

	@Override
	public boolean hasShortMessageText()
	{
		return true;
	}

	@Override
	public String getSubject()
	{
		return "Deadlock Information for the full day (origin: CmPgDatabase, CmErrorLog)";
	}

	@Override
	public IssueLevel getIssueLevel()
	{
		// FYI (matching SqlServerDeadlocks and the INFO severity of AlarmEventPgDeadlock)
		return _deadlockSummaryPeriodCount > 0 ? IssueLevel.FYI : IssueLevel.NONE;
	}

	@Override
	public String getIssueReason()
	{
		return _deadlockSummaryPeriodCount + " deadlock(s)";
	}

	@Override
	public String getLlmDigest()
	{
		if (_deadlockSummaryPeriodCount <= 0)
			return "Deadlocks: 0";

		StringBuilder sb = new StringBuilder();
		sb.append("Deadlocks in period: ").append(_deadlockSummaryPeriodCount);
		if (!_deadlocks.isEmpty())
		{
			List<List<PostgresDeadlock>> shapes = getShapes();
			sb.append(" (parsed from CmErrorLog: ").append(_deadlocks.size()).append(", distinct shapes: ").append(shapes.size()).append(")\n");
			for (int i = 0; i < shapes.size() && i < 10; i++)
			{
				List<PostgresDeadlock> shape = shapes.get(i);
				PostgresDeadlock last = shape.get(shape.size() - 1);
				sb.append("  - count=").append(shape.size())
				  .append(", db=").append(StringUtil.nullToValue(last.getVictimDbName(), "-"))
				  .append(", objects=").append(StringUtil.nullToValue(last.getObjects(), "-"))
				  .append(", locks=").append(StringUtil.nullToValue(last.getLockModes(), "-"))
				  .append(", first=").append(shape.get(0).eventTime)
				  .append(", last=").append(last.eventTime)
				  .append("\n");
			}
		}
		else if (_perDbRstm != null && _perDbRstm.getRowCount() > 0)
		{
			sb.append("\n").append(llmDigestRows(_perDbRstm, 10, "datname", "deadlocks"));
		}
		return sb.toString().trim();
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String schema = getReportingInstance().getDbmsSchemaName();

		// 1. Deadlock counts from CmPgDatabase_diff (works even when CmErrorLog is not enabled)
		Set<String> dbDiffCols = getRecordedColumns(conn, "CmPgDatabase_diff");
		if (dbDiffCols.contains("deadlocks") && dbDiffCols.contains("datname"))
		{
			String sqlSum = conn.quotifySqlString(""
					+ "select coalesce(sum([deadlocks]), 0) \n"
					+ "from [CmPgDatabase_diff] \n"
					+ "where 1 = 1 \n"
					+ getReportPeriodSqlWhere());
			try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sqlSum))
			{
				if (rs.next())
					_deadlockSummaryPeriodCount = rs.getInt(1);
			}
			catch (SQLException ex)
			{
				_logger.warn("Problems getting total deadlock count from 'CmPgDatabase_diff'. Caught: " + ex);
			}

			if (_deadlockSummaryPeriodCount > 0)
			{
				String sqlPerDb = ""
						+ "select \n"
						+ "     [datname] \n"
						+ "    ,sum([deadlocks])         as [deadlocks] \n"
						+ "    ,min([SessionSampleTime]) as [first_sample] \n"
						+ "    ,max([SessionSampleTime]) as [last_sample] \n"
						+ "from [CmPgDatabase_diff] \n"
						+ "where [deadlocks] > 0 \n"
						+ getReportPeriodSqlWhere()
						+ "group by [datname] \n"
						+ "order by sum([deadlocks]) desc, [datname] \n";
				_perDbRstm = executeQuery(conn, sqlPerDb, true, "PostgresDeadlocksPerDb");
				if (_perDbRstm != null)
				{
					_perDbRstm.setHighlightSortColumns("deadlocks");
					_perDbRstm.setDescription("Deadlocks per database during the report period (from <code>pg_stat_database.deadlocks</code>).<br>");
					_perDbRstm.setColumnDescription("datname",      "Database name");
					_perDbRstm.setColumnDescription("deadlocks",    "Number of deadlocks detected in this database during the period");
					_perDbRstm.setColumnDescription("first_sample", "First sample in the period with deadlocks > 0");
					_perDbRstm.setColumnDescription("last_sample",  "Last sample in the period with deadlocks > 0");
				}
			}
		}

		// 2. Detailed 40P01 deadlock entries from CmErrorLog_abs (if recorded)
		_hasErrorLogTable = doTableExist(conn, schema, "CmErrorLog_abs");
		if (_hasErrorLogTable)
		{
			long deadlockTimeoutMs = parsePgDurationMs(getServerSetting(conn, "deadlock_timeout"), PostgresDeadlock.DEFAULT_DEADLOCK_TIMEOUT_MS);
			readCmErrorLogDeadlocks(conn, deadlockTimeoutMs);
			if (_deadlockSummaryPeriodCount < 0)
				_deadlockSummaryPeriodCount = _deadlocks.size();
			else if (_deadlocks.size() > _deadlockSummaryPeriodCount)
				_deadlockSummaryPeriodCount = _deadlocks.size();
		}

		// 3. Trend chart from CmPgDatabase
		if (_deadlockSummaryPeriodCount > 0 && doTableExist(conn, schema, CmPgDatabase.CM_NAME + "_" + CmPgDatabase.GRAPH_NAME_DEADLOCKS))
		{
			_CmPgDatabase_Deadlocks = createTsLineChart(conn, schema, CmPgDatabase.CM_NAME, CmPgDatabase.GRAPH_NAME_DEADLOCKS, -1, false, null, "Deadlocks per second (Server -> Databases)");
		}
	}

	private void readCmErrorLogDeadlocks(DbxConnection conn, long deadlockTimeoutMs)
	{
		Set<String> cols = getRecordedColumns(conn, "CmErrorLog_abs");
		if (!cols.contains("sql_state_code") || !cols.contains("detail") || !cols.contains("log_time"))
			return;

		String selPid   = cols.contains("process_id")       ? "[process_id]"       : "cast(null as int) as [process_id]";
		String selUser  = cols.contains("user_name")        ? "[user_name]"        : "cast(null as varchar(128)) as [user_name]";
		String selDb    = cols.contains("database_name")    ? "[database_name]"    : "cast(null as varchar(128)) as [database_name]";
		String selApp   = cols.contains("application_name") ? "[application_name]" : "cast(null as varchar(128)) as [application_name]";
		String selHost  = cols.contains("connection_from")  ? "[connection_from]"  : "cast(null as varchar(128)) as [connection_from]";
		String selMsg   = cols.contains("message")          ? "[message]"          : "cast(null as varchar(200)) as [message]";
		String selHint  = cols.contains("hint")             ? "[hint]"             : "cast(null as varchar(512)) as [hint]";
		String selCtx   = cols.contains("context")          ? "[context]"          : "cast(null as varchar(4000)) as [context]";
		String selQuery = cols.contains("query")            ? "[query]"            : "cast(null as varchar(4000)) as [query]";

		String sql = conn.quotifySqlString(""
				+ "select \n"
				+ "     [log_time] \n"
				+ "    ," + selPid + " \n"
				+ "    ," + selUser + " \n"
				+ "    ," + selDb + " \n"
				+ "    ," + selApp + " \n"
				+ "    ," + selHost + " \n"
				+ "    ," + selMsg + " \n"
				+ "    ,[detail] \n"
				+ "    ," + selHint + " \n"
				+ "    ," + selCtx + " \n"
				+ "    ," + selQuery + " \n"
				+ "from [CmErrorLog_abs] \n"
				+ "where [sql_state_code] = '40P01' \n"
				+ getReportPeriodSqlWhere()
				+ "order by [log_time] asc \n");

		Set<String> seen = new HashSet<>();
		int parseErrors = 0;

		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp logTime = rs.getTimestamp(1);
				int       pidVal  = rs.getInt(2);
				Integer   pid     = rs.wasNull() ? null : pidVal;
				String    user    = rs.getString(3);
				String    db      = rs.getString(4);
				String    app     = rs.getString(5);
				String    host    = rs.getString(6);
				String    msg     = rs.getString(7);
				String    detail  = rs.getString(8);
				String    hint    = rs.getString(9);
				String    ctx     = rs.getString(10);
				String    query   = rs.getString(11);

				String dedupKey = String.valueOf(logTime) + "|" + pid + "|" + StringUtil.nullToValue(detail, "").hashCode();
				if (!seen.add(dedupKey))
					continue;

				try
				{
					PostgresDeadlock dl = PostgresDeadlock.parseRow(logTime, pid, user, db, app, host, msg, detail, ctx, hint, query, deadlockTimeoutMs);
					_deadlocks.add(dl);
				}
				catch (Exception ex)
				{
					parseErrors++;
				}
			}
		}
		catch (SQLException ex)
		{
			_logger.warn("Problems reading 40P01 deadlock rows from 'CmErrorLog_abs'. Caught: " + ex);
		}

		if (parseErrors > 0)
			addInfoMessage("Problems parsing " + parseErrors + " deadlock row(s) from 'CmErrorLog_abs' (for example truncated or terse DETAIL).");

		if (_deadlocks.isEmpty())
			return;

		// Enrich with nearby LOG lock-wait durations (log_lock_waits = on)
		enrichWithLockWaits(conn, cols);

		// Enrich numeric database / relation OIDs from recorded catalog tables
		enrichWithRecordedOids(conn);
	}

	private void enrichWithLockWaits(DbxConnection conn, Set<String> errorLogCols)
	{
		if (!errorLogCols.contains("error_severity") || !errorLogCols.contains("message"))
			return;

		String sql = conn.quotifySqlString(""
				+ "select [log_time], [message] \n"
				+ "from [CmErrorLog_abs] \n"
				+ "where [error_severity] = 'LOG' \n"
				+ "  and [message] like 'process % after % ms%' \n"
				+ getReportPeriodSqlWhere()
				+ "order by [log_time] asc \n");

		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp lwTime = rs.getTimestamp(1);
				String    msg    = rs.getString(2);
				if (msg == null)
					continue;
				Matcher m = LOCK_WAIT_MSG_PATTERN.matcher(msg.trim());
				if (!m.find())
					continue;

				int     pid      = StringUtil.parseInt(m.group(1), 0);
				boolean acquired = m.group(2).toLowerCase(Locale.ROOT).startsWith("acquired");
				double  waitMs   = Double.parseDouble(m.group(3));

				for (PostgresDeadlock dl : _deadlocks)
				{
					if (dl.eventTime != null && lwTime != null)
					{
						long diff = Math.abs(lwTime.getTime() - dl.eventTime.getTime());
						if (diff > 60_000L)
							continue;
					}
					dl.applyMeasuredLockWait(pid, waitMs, acquired);
				}
			}
		}
		catch (Exception ex)
		{
			_logger.debug("Problems enriching deadlocks with log_lock_waits entries. Caught: " + ex);
		}
	}

	private void enrichWithRecordedOids(DbxConnection conn)
	{
		Set<Long> neededDbOids  = new HashSet<>();
		Set<Long> neededRelOids = new HashSet<>();
		for (PostgresDeadlock dl : _deadlocks)
		{
			for (PgProcess p : dl.processes)
			{
				if (p.dbOid != null && p.dbOid > 0)   neededDbOids.add(p.dbOid);
				if (p.relOid != null && p.relOid > 0) neededRelOids.add(p.relOid);
			}
		}
		if (neededDbOids.isEmpty() && neededRelOids.isEmpty())
			return;

		final Map<Long, String> dbByOid = new HashMap<>();
		Set<String> pgDbCols = getRecordedColumns(conn, "CmPgDatabase_abs");
		if (!neededDbOids.isEmpty() && pgDbCols.contains("datid") && pgDbCols.contains("datname"))
		{
			String sql = conn.quotifySqlString("select distinct [datid], [datname] from [CmPgDatabase_abs] where [datid] in (" + joinLongs(neededDbOids) + ")");
			try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
			{
				while (rs.next())
					dbByOid.put(rs.getLong(1), rs.getString(2));
			}
			catch (SQLException ex)
			{
				_logger.debug("Problems resolving dbOid from CmPgDatabase_abs. Caught: " + ex);
			}
		}

		// Map key: "dbname|relOid" and fallback "*|relOid" -> "schemaname.relname"
		final Map<String, String> relByDbAndOid = new HashMap<>();
		if (!neededRelOids.isEmpty())
		{
			String inList = joinLongs(neededRelOids);
			Set<String> tabCols = getRecordedColumns(conn, "CmPgTables_abs");
			if (tabCols.contains("relid") && tabCols.contains("schemaname") && tabCols.contains("relname"))
			{
				String dbExpr = tabCols.contains("dbname") ? "[dbname]" : "''";
				String sql = conn.quotifySqlString("select distinct " + dbExpr + ", [relid], [schemaname], [relname] from [CmPgTables_abs] where [relid] in (" + inList + ")");
				try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
				{
					while (rs.next())
					{
						String db  = rs.getString(1);
						long   oid = rs.getLong(2);
						String qn  = rs.getString(3) + "." + rs.getString(4);
						if (StringUtil.hasValue(db))
							relByDbAndOid.put(db + "|" + oid, qn);
						relByDbAndOid.put("*|" + oid, qn);
					}
				}
				catch (SQLException ex)
				{
					_logger.debug("Problems resolving relOid from CmPgTables_abs. Caught: " + ex);
				}
			}

			Set<String> idxCols = getRecordedColumns(conn, "CmPgIndexes_abs");
			if (idxCols.contains("indexrelid") && idxCols.contains("schemaname") && idxCols.contains("indexrelname"))
			{
				String dbExpr = idxCols.contains("dbname") ? "[dbname]" : "''";
				String sql = conn.quotifySqlString("select distinct " + dbExpr + ", [indexrelid], [schemaname], [indexrelname] from [CmPgIndexes_abs] where [indexrelid] in (" + inList + ")");
				try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
				{
					while (rs.next())
					{
						String db  = rs.getString(1);
						long   oid = rs.getLong(2);
						String qn  = rs.getString(3) + "." + rs.getString(4);
						if (StringUtil.hasValue(db))
							relByDbAndOid.putIfAbsent(db + "|" + oid, qn);
						relByDbAndOid.putIfAbsent("*|" + oid, qn);
					}
				}
				catch (SQLException ex)
				{
					_logger.debug("Problems resolving indexrelid from CmPgIndexes_abs. Caught: " + ex);
				}
			}
		}

		PostgresDeadlock.OidResolver resolver = new PostgresDeadlock.OidResolver()
		{
			@Override
			public String resolveDbName(long dbOid)
			{
				return dbByOid.get(dbOid);
			}

			@Override
			public String resolveRelationName(long dbOid, long relOid)
			{
				String db = dbByOid.get(dbOid);
				if (db != null)
				{
					String hit = relByDbAndOid.get(db + "|" + relOid);
					if (hit != null)
						return hit;
				}
				return relByDbAndOid.get("*|" + relOid);
			}
		};

		for (PostgresDeadlock dl : _deadlocks)
			dl.resolveObjects(resolver);
	}

	@Override
	public void writeMessageText(Writer w, MessageType messageType)
	throws IOException
	{
		if (_deadlockSummaryPeriodCount > 0)
		{
			w.append("<p style='color:red'><b>Found " + _deadlockSummaryPeriodCount + " Deadlocks in the recording period...</b></p>\n");

			if (_perDbRstm != null && _perDbRstm.getRowCount() > 0)
			{
				w.append(getSectionDescriptionHtml(_perDbRstm, true));
				w.append(toHtmlTable(_perDbRstm));
				w.append("<br>\n");
			}

			if (_CmPgDatabase_Deadlocks != null)
			{
				w.append(getDbxCentralLinkWithDescForGraphs(false, "Below is the Deadlocks per second chart across databases during the day.",
						CmPgDatabase.CM_NAME + "_" + CmPgDatabase.GRAPH_NAME_DEADLOCKS));
				_CmPgDatabase_Deadlocks.writeHtmlContent(w, null, null);
			}

			if (!_deadlocks.isEmpty())
			{
				writeParsedDeadlocks(w);
			}
			else
			{
				w.append("<p><b>No detailed deadlock graphs were captured in <code>" + CmErrorLog.CM_NAME + "</code></b> ");
				if (!_hasErrorLogTable)
				{
					w.append("(table <code>CmErrorLog_abs</code> does not exist in this recording).<br>\n");
				}
				else
				{
					w.append("(no <code>40P01</code> entries were found in <code>CmErrorLog_abs</code> for the period).<br>\n");
				}
				w.append("PostgreSQL only writes deadlock details to the server log. To capture deadlock timelines and statements here:</p>\n");
				w.append("<ul>\n");
				w.append("  <li><b>On-prem / VM</b>: enable CSV or JSON logging (<code>ALTER SYSTEM SET logging_collector = on;</code> and "
						+ "<code>ALTER SYSTEM SET log_destination = 'stderr,csvlog';</code> or <code>'stderr,jsonlog'</code>) and grant "
						+ "<code>GRANT pg_read_server_files TO &lt;user&gt;;</code>.</li>\n");
				w.append("  <li><b>GCP Cloud SQL</b>: configure Host Monitor with <code>gcp://&lt;project&gt;:&lt;region&gt;:&lt;instance&gt;</code> "
						+ "and grant <code>roles/logging.viewer</code>.</li>\n");
				w.append("  <li><b>Exact lock wait durations</b>: set <code>ALTER SYSTEM SET log_lock_waits = on;</code> so surviving sessions log exact wait times.</li>\n");
				w.append("</ul>\n");
			}

			if (hasInfogMsg())
				w.append(getInfoMsg());
		}
		else if (_deadlockSummaryPeriodCount == 0)
		{
			w.append("<p style='color:green'>Found 0 Deadlocks in the recording period...<br><br></p>\n");
		}
		else
		{
			w.append("Deadlock statistics were not recorded (neither <code>CmPgDatabase_diff</code> nor <code>CmErrorLog_abs</code> exists in this recording).<br>\n");
		}
	}

	private List<List<PostgresDeadlock>> getShapes()
	{
		Map<String, List<PostgresDeadlock>> map = new LinkedHashMap<>();
		for (PostgresDeadlock d : _deadlocks)
			map.computeIfAbsent(d.getShapeKey(), k -> new ArrayList<>()).add(d);
		List<List<PostgresDeadlock>> shapes = new ArrayList<>(map.values());
		shapes.sort((a, b) -> Integer.compare(b.size(), a.size()));
		return shapes;
	}

	private static String who(PostgresDeadlock d)
	{
		Set<String> set = new LinkedHashSet<>();
		for (PgProcess p : d.processes)
		{
			if (StringUtil.hasValue(p.procName))
				set.add(p.procName);
			else if (StringUtil.hasValue(p.getStatement()))
				set.add(StringUtil.truncate(p.getStatement().replaceAll("\\s+", " ").trim(), 80, true, null));
		}
		return String.join(" / ", set);
	}

	private static String esc(String str)
	{
		return str == null ? "" : StringEscapeUtils.escapeHtml4(str);
	}

	private void writeParsedDeadlocks(Writer w)
	throws IOException
	{
		List<List<PostgresDeadlock>> shapes = getShapes();

		w.append("<p>Deadlock details from '<code>" + CmErrorLog.CM_NAME + "</code>' (SQLSTATE <code>40P01</code>): <b>"
				+ _deadlocks.size() + "</b> deadlocks, <b>" + shapes.size() + "</b> different kinds "
				+ "(same objects/tables, lock modes, and functions/statements = same kind; <code>~table</code> = table name inferred from SQL).</p>\n");

		// 1. Summary per kind
		StringBuilder sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Count</th><th>First</th><th>Last</th><th>Database</th><th>Objects / Lock Targets</th><th>Lock Modes</th><th>Target Types</th><th>Victims (app / user)</th><th>Functions / Statements</th></tr></thead>\n<tbody>\n");
		for (int i = 0; i < shapes.size() && i < MAX_SHAPES_IN_TABLE; i++)
		{
			List<PostgresDeadlock> shape = shapes.get(i);
			PostgresDeadlock first = shape.get(0);
			PostgresDeadlock last  = shape.get(shape.size() - 1);

			Set<String> victims = new LinkedHashSet<>();
			for (PostgresDeadlock d : shape)
			{
				PgProcess v = d.getVictim();
				if (v != null && (StringUtil.hasValue(v.appName) || StringUtil.hasValue(v.userName)))
					victims.add(StringUtil.hasValue(v.appName) ? v.appName + " / " + StringUtil.nullToValue(v.userName, "-") : v.userName);
			}

			sb.append("<tr>")
			  .append("<td align='right'>").append(shape.size()).append("</td>")
			  .append("<td>").append(first.eventTime).append("</td>")
			  .append("<td>").append(last .eventTime).append("</td>")
			  .append("<td>").append(esc(last.getVictimDbName())).append("</td>")
			  .append("<td>").append(esc(last.getObjects())).append("</td>")
			  .append("<td>").append(esc(last.getLockModes())).append("</td>")
			  .append("<td>").append(esc(last.getLockTargetTypes())).append("</td>")
			  .append("<td>").append(esc(String.join(", ", victims))).append("</td>")
			  .append("<td>").append(esc(who(last))).append("</td>")
			  .append("</tr>\n");
		}
		sb.append("</tbody></table>\n");
		if (shapes.size() > MAX_SHAPES_IN_TABLE)
			sb.append("<p>... and ").append(shapes.size() - MAX_SHAPES_IN_TABLE).append(" more kinds.</p>\n");
		w.append(sb.toString());

		// 2. Timeline pictures (newest deadlock of each kind)
		sb = new StringBuilder();
		for (int i = 0; i < shapes.size() && i < MAX_PICTURES; i++)
		{
			List<PostgresDeadlock> shape = shapes.get(i);
			PostgresDeadlock latest = shape.get(shape.size() - 1);
			sb.append(PostgresDeadlockTimelinePainter.toHtmlImg(latest, shape.size())).append("<br>\n");
			String lookupSql = latest.getWaitResourceSql();
			if (lookupSql != null)
				sb.append("<b>SQL to look up what the sessions waited for</b> (as it is now):\n<pre style='font-size:11px; margin:2px 0 0 0;'>").append(esc(lookupSql)).append("</pre>\n");
			sb.append("<br>\n");
		}
		String picLabel = "<b>Deadlock timelines</b> (the newest deadlock of the " + Math.min(shapes.size(), MAX_PICTURES) + " most common kinds)";
		w.append(createShowHideDiv("PgDeadlockTimelines", true, picLabel, sb.toString()));

		// 3. Each deadlock (newest first), with .log download and DbxCentral Deadlock Viewer 'view' link
		sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Time</th><th>Database</th><th>Victim</th><th>Objects / Targets</th><th>Victim statement</th><th>Other statements</th><th>Wait ms</th><th>Log</th></tr></thead>\n<tbody>\n");
		String dbxCentralBaseUrl = DailySummaryReportAbstract.getDbxCentralPublicBaseUrl();
		int rows = 0;
		for (int i = _deadlocks.size() - 1; i >= 0 && rows < MAX_DETAIL_ROWS; i--, rows++)
		{
			PostgresDeadlock d = _deadlocks.get(i);
			PgProcess v = d.getVictim();
			String logText  = d.toLogText();
			String fileName = "pg_deadlock_" + String.valueOf(d.eventTime).replaceAll("[^0-9]", "") + ".log";
			String logId    = "dsr-pg-deadlock-log-" + rows;
			String logLink  = "<a id='" + logId + "' download='" + fileName + "' href='data:text/plain;base64,"
					+ Base64.getEncoder().encodeToString(logText.getBytes(StandardCharsets.UTF_8)) + "'>.log</a>";

			if (StringUtil.hasValue(dbxCentralBaseUrl))
			{
				logLink += "<br><a href='javascript:void(0)' class='dsr-link' data-kind='deadlock' data-path='" + esc(dbxCentralBaseUrl + "/deadlock/postgres") + "'"
						+ " data-xdl-id='" + logId + "' data-event-time='" + (d.eventTime == null ? "" : d.eventTime) + "' onclick='dsrOpenLink(this); return false;'"
						+ " title='Opens the deadlock in the DbxCentral Postgres Deadlock Viewer (interactive timeline picture, step-by-step Play, lookup SQL). Requires JavaScript, so it does not work in an e-mail client.'>view</a>";
			}

			String victimStmt = v == null ? "" : (v.getProcNameAndLine() == null ? "" : "-- " + v.getProcNameAndLine() + "\n") + StringUtil.nullToValue(v.getStatement(), "");
			String waitStr    = d.hasMeasuredWaitTimes() ? String.valueOf(d.getMaxWaitTimeMs()) : ("~" + d.getMaxWaitTimeMs());

			sb.append("<tr>")
			  .append("<td>").append(d.eventTime).append("</td>")
			  .append("<td>").append(esc(d.getVictimDbName())).append("</td>")
			  .append("<td>").append(v == null ? "" : "pid " + v.pid + " " + esc(StringUtil.nullToValue(v.appName, "")) + " " + esc(StringUtil.nullToValue(v.userName, ""))).append("</td>")
			  .append("<td>").append(esc(d.getObjects())).append("</td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(victimStmt, 1000, true, null))).append("</pre></td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(d.getOtherStatements(), 1000, true, null))).append("</pre></td>")
			  .append("<td align='right'>").append(esc(waitStr)).append("</td>")
			  .append("<td>").append(logLink).append("</td>")
			  .append("</tr>\n");
		}
		sb.append("</tbody></table>\n");
		String label = "<b>Each deadlock</b> (newest first" + (_deadlocks.size() > MAX_DETAIL_ROWS ? ", the latest " + MAX_DETAIL_ROWS + " of " + _deadlocks.size() : ", " + _deadlocks.size() + " rows") + "). Save the .log link or click 'view' to open it in DbxCentral.";
		w.append(msOutlookAlternateText(createShowHideDiv("PgDeadlockDetails", false, label, sb.toString()), "PgDeadlockDetails", null));
	}

	/** Parse PostgreSQL duration strings such as "1000" (ms), "1000ms", "1s", "2min" into milliseconds */
	static long parsePgDurationMs(String raw, long defaultMs)
	{
		if (StringUtil.isNullOrBlank(raw))
			return defaultMs;
		String s = raw.trim().toLowerCase(Locale.ROOT);
		try
		{
			if (s.endsWith("ms"))  return Math.round(Double.parseDouble(s.substring(0, s.length() - 2).trim()));
			if (s.endsWith("us"))  return Math.max(1L, Math.round(Double.parseDouble(s.substring(0, s.length() - 2).trim()) / 1000.0));
			if (s.endsWith("min")) return Math.round(Double.parseDouble(s.substring(0, s.length() - 3).trim()) * 60_000.0);
			if (s.endsWith("s"))   return Math.round(Double.parseDouble(s.substring(0, s.length() - 1).trim()) * 1000.0);
			if (s.endsWith("h"))   return Math.round(Double.parseDouble(s.substring(0, s.length() - 1).trim()) * 3_600_000.0);
			return Long.parseLong(s);
		}
		catch (NumberFormatException ex)
		{
			return defaultMs;
		}
	}

	private static String joinLongs(Set<Long> set)
	{
		StringBuilder sb = new StringBuilder();
		for (Long v : set)
			sb.append(sb.length() == 0 ? "" : ", ").append(v);
		return sb.toString();
	}

	// Package-private getters for unit testing
	int                    getDeadlockSummaryPeriodCount() { return _deadlockSummaryPeriodCount; }
	List<PostgresDeadlock> getParsedDeadlocks()            { return _deadlocks; }
	ResultSetTableModel    getPerDbRstm()                  { return _perDbRstm; }
}

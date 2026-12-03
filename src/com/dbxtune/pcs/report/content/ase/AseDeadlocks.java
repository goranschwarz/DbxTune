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

import java.io.IOException;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.ase.AseDeadlock;
import com.dbxtune.cm.ase.AseDeadlock.AseProcess;
import com.dbxtune.cm.ase.AseDeadlockTimelinePainter;
import com.dbxtune.cm.ase.CmDeadlock;
import com.dbxtune.cm.ase.CmErrorLog;
import com.dbxtune.cm.ase.CmSummary;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.content.IReportChart;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

/**
 * SAP ASE Deadlock section in the Daily Summary Report:
 * <ul>
 *   <li>Reads total deadlock count from {@code CmSummary_diff.NumDeadlocks} and renders {@code CmSummary_DeadlockCount}.</li>
 *   <li>Reads {@code CmDeadlock_abs} ({@code master..monDeadLock} rows, supporting both new recordings with {@code DeadlockGraphText}
 *       and historical recordings with raw {@code monDeadLock} columns) and falls back to {@code CmErrorLog_abs}
 *       ({@code print deadlock information = 1} blocks) when {@code CmDeadlock_abs} has no rows.</li>
 *   <li>Groups deadlocks by {@code ShapeKey}, renders {@link AseDeadlockTimelinePainter} PNGs + {@code DBCC page} lookup SQL,
 *       and links each deadlock into DbxCentral's {@code /deadlock/ase} viewer.</li>
 * </ul>
 */
public class AseDeadlocks
extends AseAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final int MAX_SHAPES_IN_TABLE = 25;
	private static final int MAX_PICTURES        = 10;
	private static final int MAX_DETAIL_ROWS     = 500;

	private int               _deadlockSummaryPeriodCount = -1;
	private boolean           _hasCmDeadlockTable         = false;
	private boolean           _hasCmErrorLogTable         = false;
	private String            _detailsSource              = null;
	private IReportChart      _CmSummary_DeadlockCount    = null;
	private List<AseDeadlock> _deadlocks                  = new ArrayList<>();

	public AseDeadlocks(DailySummaryReportAbstract reportingInstance)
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
		return "Deadlock Information for the full day (origin: CmSummary, CmDeadlock, CmErrorLog)";
	}

	@Override
	public IssueLevel getIssueLevel()
	{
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
			List<List<AseDeadlock>> shapes = getShapes();
			sb.append(" (parsed from ").append(_detailsSource).append(": ").append(_deadlocks.size())
			  .append(", distinct shapes: ").append(shapes.size()).append(")\n");
			for (int i = 0; i < shapes.size() && i < 10; i++)
			{
				List<AseDeadlock> shape = shapes.get(i);
				AseDeadlock last = shape.get(shape.size() - 1);
				sb.append("  - count=").append(shape.size())
				  .append(", db=").append(StringUtil.nullToValue(last.getVictimDbName(), "-"))
				  .append(", objects=").append(StringUtil.nullToValue(last.getObjects(), "-"))
				  .append(", locks=").append(StringUtil.nullToValue(last.getLockTypes(), "-"))
				  .append(", first=").append(shape.get(0).eventTime)
				  .append(", last=").append(last.eventTime)
				  .append("\n");
			}
		}
		return sb.toString().trim();
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String schema = getReportingInstance().getDbmsSchemaName();

		// 1. Summary count from CmSummary_diff.NumDeadlocks
		Set<String> sumCols = getRecordedColumns(conn, "CmSummary_diff");
		if (sumCols.contains("NumDeadlocks"))
		{
			String sqlSum = conn.quotifySqlString(""
					+ "select coalesce(sum([NumDeadlocks]), 0) \n"
					+ "from [CmSummary_diff] \n"
					+ "where 1 = 1 \n"
					+ getReportPeriodSqlWhere());
			try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sqlSum))
			{
				if (rs.next())
					_deadlockSummaryPeriodCount = rs.getInt(1);
			}
			catch (SQLException ex)
			{
				_logger.warn("Problems getting total deadlock count from 'CmSummary_diff'. Caught: " + ex);
			}
		}

		// 2. Primary detail source: CmDeadlock_abs (master..monDeadLock)
		_hasCmDeadlockTable = doTableExist(conn, schema, "CmDeadlock_abs");
		if (_hasCmDeadlockTable)
		{
			readCmDeadlockRows(conn);
			if (!_deadlocks.isEmpty())
				_detailsSource = CmDeadlock.CM_NAME;
		}

		// 3. Fallback detail source: CmErrorLog_abs ("Deadlock Id <N> detected" blocks)
		_hasCmErrorLogTable = doTableExist(conn, schema, "CmErrorLog_abs");
		if (_deadlocks.isEmpty() && _hasCmErrorLogTable)
		{
			readCmErrorLogDeadlocks(conn);
			if (!_deadlocks.isEmpty())
				_detailsSource = CmErrorLog.CM_NAME;
		}

		if (_deadlockSummaryPeriodCount < 0 && (_hasCmDeadlockTable || _hasCmErrorLogTable))
			_deadlockSummaryPeriodCount = _deadlocks.size();
		else if (_deadlocks.size() > _deadlockSummaryPeriodCount)
			_deadlockSummaryPeriodCount = _deadlocks.size();

		// 4. Trend chart from CmSummary
		if (_deadlockSummaryPeriodCount > 0 && doTableExist(conn, schema, CmSummary.CM_NAME + "_" + CmSummary.GRAPH_NAME_DEADLOCK_COUNT))
		{
			_CmSummary_DeadlockCount = createTsLineChart(conn, schema, CmSummary.CM_NAME, CmSummary.GRAPH_NAME_DEADLOCK_COUNT, -1, false, null, "Deadlocks per sample (Summary -> Deadlock Count)");
		}
	}

	private void readCmDeadlockRows(DbxConnection conn)
	{
		Set<String> cols = getRecordedColumns(conn, "CmDeadlock_abs");
		if (!cols.contains("DeadlockID") || !cols.contains("WaitSPID") || !cols.contains("HeldSPID"))
			return;

		String orderCol = cols.contains("ResolveTime") ? "[ResolveTime], [DeadlockID]" : "[DeadlockID]";
		String sql = conn.quotifySqlString(""
				+ "select * \n"
				+ "from [CmDeadlock_abs] \n"
				+ "where 1 = 1 \n"
				+ getReportPeriodSqlWhere()
				+ "order by " + orderCol + " \n");

		// Deduplicate across samples in case an older recording re-sampled the monDeadLock ring buffer!
		Map<String, Map<String, Object>> uniqueEdgeRows = new LinkedHashMap<>();
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			ResultSetMetaData md = rs.getMetaData();
			int colCount = md.getColumnCount();
			while (rs.next())
			{
				Map<String, Object> m = new LinkedHashMap<>();
				for (int c = 1; c <= colCount; c++)
					m.put(md.getColumnLabel(c), rs.getObject(c));

				String edgeKey = String.valueOf(m.get("DeadlockID")) + "|"
						+ String.valueOf(m.get("ResolveTime")) + "|"
						+ String.valueOf(m.get("WaitSPID")) + "|"
						+ String.valueOf(m.get("WaitKPID")) + "|"
						+ String.valueOf(m.get("HeldSPID")) + "|"
						+ String.valueOf(m.get("HeldKPID")) + "|"
						+ String.valueOf(m.get("PageNumber")) + "|"
						+ String.valueOf(m.get("RowNumber"));
				uniqueEdgeRows.putIfAbsent(edgeKey, m);
			}
		}
		catch (SQLException ex)
		{
			_logger.warn("Problems reading deadlock rows from 'CmDeadlock_abs'. Caught: " + ex);
			return;
		}

		if (uniqueEdgeRows.isEmpty())
			return;

		AseDeadlock.ObjectResolver resolver = buildPcsObjectResolver(conn);
		_deadlocks.addAll(AseDeadlock.parseMonDeadLockRows(new ArrayList<>(uniqueEdgeRows.values()), resolver));
	}

	private void readCmErrorLogDeadlocks(DbxConnection conn)
	{
		Set<String> cols = getRecordedColumns(conn, "CmErrorLog_abs");
		if (!cols.contains("ErrorMessage"))
			return;
		String timeCol = cols.contains("Time") ? "[Time]" : "[SessionSampleTime]";

		String sql = conn.quotifySqlString(""
				+ "select " + timeCol + ", [ErrorMessage] \n"
				+ "from [CmErrorLog_abs] \n"
				+ "where (lower([ErrorMessage]) like '%deadlock%' or [ErrorMessage] like '%SQL Text:%' or [ErrorMessage] like '%Executing procedure:%' or [ErrorMessage] like '%Process (%') \n"
				+ getReportPeriodSqlWhere()
				+ "order by " + timeCol + " asc \n");

		StringBuilder logBuf = new StringBuilder();
		Timestamp firstTs = null;
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp ts  = rs.getTimestamp(1);
				String    msg = rs.getString(2);
				if (StringUtil.isNullOrBlank(msg))
					continue;
				if (firstTs == null && ts != null)
					firstTs = ts;
				if (ts != null && msg.toLowerCase().contains("deadlock id") && msg.toLowerCase().contains("detected"))
				{
					// Inject synthetic ASE errorlog prefix so AseDeadlock captures exact per-deadlock timestamp
					String tsFmt = new java.text.SimpleDateFormat("yyyy/MM/dd HH:mm:ss.SS").format(ts);
					logBuf.append("00:0000:00000:00000:").append(tsFmt).append(" server  ").append(msg).append("\n");
				}
				else
				{
					logBuf.append(msg).append("\n");
				}
			}
		}
		catch (SQLException ex)
		{
			_logger.debug("Problems reading deadlock lines from 'CmErrorLog_abs'. Caught: " + ex);
			return;
		}

		if (logBuf.length() == 0 || !logBuf.toString().toLowerCase().contains("deadlock id"))
			return;

		try
		{
			_deadlocks.addAll(AseDeadlock.parseText(logBuf.toString(), firstTs));
		}
		catch (Exception ex)
		{
			_logger.debug("Could not parse ASE errorlog deadlock text: " + ex);
		}
	}

	private AseDeadlock.ObjectResolver buildPcsObjectResolver(DbxConnection conn)
	{
		final Map<Integer, String> dbById = new HashMap<>();
		Set<String> dbCols = getRecordedColumns(conn, "CmOpenDatabases_abs");
		if (dbCols.contains("DBID") && dbCols.contains("DBName"))
		{
			String sql = conn.quotifySqlString("select distinct [DBID], [DBName] from [CmOpenDatabases_abs] where [DBID] is not null");
			try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
			{
				while (rs.next())
					dbById.put(rs.getInt(1), rs.getString(2));
			}
			catch (SQLException ignore)
			{
			}
		}

		return new AseDeadlock.ObjectResolver()
		{
			@Override
			public String resolveDbName(int dbId)
			{
				return dbById.get(dbId);
			}

			@Override
			public String resolveObjectName(int dbId, long objectId)
			{
				return null;
			}
		};
	}

	@Override
	public void writeMessageText(Writer w, MessageType messageType)
	throws IOException
	{
		if (_deadlockSummaryPeriodCount > 0)
		{
			w.append("<p style='color:red'><b>Found " + _deadlockSummaryPeriodCount + " Deadlocks in the recording period...</b></p>\n");

			if (_CmSummary_DeadlockCount != null)
			{
				w.append(getDbxCentralLinkWithDescForGraphs(false, "Below is the Deadlock Count chart during the day.",
						CmSummary.CM_NAME + "_" + CmSummary.GRAPH_NAME_DEADLOCK_COUNT));
				_CmSummary_DeadlockCount.writeHtmlContent(w, null, null);
			}

			if (!_deadlocks.isEmpty())
			{
				writeParsedDeadlocks(w);
			}
			else
			{
				w.append("<p><b>No detailed deadlock graphs were captured in <code>CmDeadlock</code> or <code>CmErrorLog</code>.</b><br>\n");
				w.append("To capture full SAP ASE deadlock timelines, wait durations, and statements:</p>\n");
				w.append("<ul>\n");
				w.append("  <li>Enable the MDA deadlock pipe: <code>exec sp_configure 'enable monitoring', 1</code>, "
						+ "<code>exec sp_configure 'deadlock pipe active', 1</code>, and <code>exec sp_configure 'deadlock pipe max', 500</code>.</li>\n");
				w.append("  <li>Optionally print deadlock SQL text to the ASE errorlog: <code>exec sp_configure 'print deadlock information', 1</code>.</li>\n");
				w.append("</ul>\n");
			}
		}
		else if (_deadlockSummaryPeriodCount == 0)
		{
			w.append("<p style='color:green'>Found 0 Deadlocks in the recording period...<br><br></p>\n");
		}
		else
		{
			w.append("Deadlock statistics were not recorded (neither <code>CmSummary_diff</code> nor <code>CmDeadlock_abs</code> exists in this recording).<br>\n");
		}
	}

	private List<List<AseDeadlock>> getShapes()
	{
		Map<String, List<AseDeadlock>> map = new LinkedHashMap<>();
		for (AseDeadlock d : _deadlocks)
			map.computeIfAbsent(d.getShapeKey(), k -> new ArrayList<>()).add(d);
		List<List<AseDeadlock>> shapes = new ArrayList<>(map.values());
		shapes.sort((a, b) -> Integer.compare(b.size(), a.size()));
		return shapes;
	}

	private static String who(AseDeadlock d)
	{
		Set<String> set = new LinkedHashSet<>();
		for (AseProcess p : d.processes)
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
		List<List<AseDeadlock>> shapes = getShapes();

		w.append("<p>Deadlock details from '<code>" + esc(_detailsSource) + "</code>': <b>"
				+ _deadlocks.size() + "</b> deadlocks, <b>" + shapes.size() + "</b> different kinds "
				+ "(same objects, lock types, and procedures/statements = same kind).</p>\n");

		// 1. Summary per kind
		StringBuilder sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Count</th><th>First</th><th>Last</th><th>Database</th><th>Objects</th><th>Lock Types</th><th>Victims (app / user)</th><th>Procedures / Statements</th></tr></thead>\n<tbody>\n");
		for (int i = 0; i < shapes.size() && i < MAX_SHAPES_IN_TABLE; i++)
		{
			List<AseDeadlock> shape = shapes.get(i);
			AseDeadlock first = shape.get(0);
			AseDeadlock last  = shape.get(shape.size() - 1);

			Set<String> victims = new LinkedHashSet<>();
			for (AseDeadlock d : shape)
			{
				AseProcess v = d.getVictim();
				if (v != null && (StringUtil.hasValue(v.appName) || StringUtil.hasValue(v.userName)))
					victims.add(StringUtil.hasValue(v.appName) ? v.appName + " / " + StringUtil.nullToValue(v.userName, "-") : v.userName);
			}

			sb.append("<tr>")
			  .append("<td align='right'>").append(shape.size()).append("</td>")
			  .append("<td>").append(first.eventTime).append("</td>")
			  .append("<td>").append(last .eventTime).append("</td>")
			  .append("<td>").append(esc(last.getVictimDbName())).append("</td>")
			  .append("<td>").append(esc(last.getObjects())).append("</td>")
			  .append("<td>").append(esc(last.getLockTypes())).append("</td>")
			  .append("<td>").append(esc(String.join(", ", victims))).append("</td>")
			  .append("<td>").append(esc(who(last))).append("</td>")
			  .append("</tr>\n");
		}
		sb.append("</tbody></table>\n");
		if (shapes.size() > MAX_SHAPES_IN_TABLE)
			sb.append("<p>... and ").append(shapes.size() - MAX_SHAPES_IN_TABLE).append(" more kinds.</p>\n");
		w.append(sb.toString());

		// 2. Timeline pictures
		sb = new StringBuilder();
		for (int i = 0; i < shapes.size() && i < MAX_PICTURES; i++)
		{
			List<AseDeadlock> shape = shapes.get(i);
			AseDeadlock latest = shape.get(shape.size() - 1);
			sb.append(AseDeadlockTimelinePainter.toHtmlImg(latest, shape.size())).append("<br>\n");
			String lookupSql = latest.getWaitResourceSql();
			if (lookupSql != null)
				sb.append("<b>SQL to look up what the sessions waited for</b> (as it is now):\n<pre style='font-size:11px; margin:2px 0 0 0;'>").append(esc(lookupSql)).append("</pre>\n");
			sb.append("<br>\n");
		}
		String picLabel = "<b>Deadlock timelines</b> (the newest deadlock of the " + Math.min(shapes.size(), MAX_PICTURES) + " most common kinds)";
		w.append(createShowHideDiv("AseDeadlockTimelines", true, picLabel, sb.toString()));

		// 3. Each deadlock (newest first)
		sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Time</th><th>DeadlockID</th><th>Database</th><th>Victim</th><th>Objects</th><th>Victim statement</th><th>Other statements</th><th>Wait ms</th><th>Report</th></tr></thead>\n<tbody>\n");
		String dbxCentralBaseUrl = DailySummaryReportAbstract.getDbxCentralPublicBaseUrl();
		int rows = 0;
		for (int i = _deadlocks.size() - 1; i >= 0 && rows < MAX_DETAIL_ROWS; i--, rows++)
		{
			AseDeadlock d = _deadlocks.get(i);
			AseProcess v = d.getVictim();
			String repText  = d.toReportText();
			String fileName = "ase_deadlock_" + (d.deadlockId > 0 ? d.deadlockId + "_" : "") + String.valueOf(d.eventTime).replaceAll("[^0-9]", "") + ".log";
			String linkId   = "dsr-ase-deadlock-log-" + rows;
			String repLink  = "<a id='" + linkId + "' download='" + fileName + "' href='data:text/plain;base64,"
					+ Base64.getEncoder().encodeToString(repText.getBytes(StandardCharsets.UTF_8)) + "'>.log</a>";

			if (StringUtil.hasValue(dbxCentralBaseUrl))
			{
				repLink += "<br><a href='javascript:void(0)' class='dsr-link' data-kind='deadlock' data-path='" + esc(dbxCentralBaseUrl + "/deadlock/ase") + "'"
						+ " data-xdl-id='" + linkId + "' data-event-time='" + (d.eventTime == null ? "" : d.eventTime) + "' onclick='dsrOpenLink(this); return false;'"
						+ " title='Opens the deadlock in the DbxCentral SAP ASE Deadlock Viewer (interactive timeline picture, step-by-step Play, DBCC page SQL).'>view</a>";
			}

			String victimStmt = v == null ? "" : (v.getProcNameAndLine() == null ? "" : "-- " + v.getProcNameAndLine() + "\n") + StringUtil.nullToValue(v.getStatement(), "");
			String waitStr    = d.hasMeasuredWaitTimes() ? String.valueOf(d.getMaxWaitTimeMs()) : ("~" + d.getMaxWaitTimeMs());

			sb.append("<tr>")
			  .append("<td>").append(d.eventTime).append("</td>")
			  .append("<td align='right'>").append(d.deadlockId > 0 ? d.deadlockId : "").append("</td>")
			  .append("<td>").append(esc(d.getVictimDbName())).append("</td>")
			  .append("<td>").append(v == null ? "" : "spid " + v.spid + " " + esc(StringUtil.nullToValue(v.appName, "")) + " " + esc(StringUtil.nullToValue(v.userName, ""))).append("</td>")
			  .append("<td>").append(esc(d.getObjects())).append("</td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(victimStmt, 1000, true, null))).append("</pre></td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(d.getOtherStatements(), 1000, true, null))).append("</pre></td>")
			  .append("<td align='right'>").append(esc(waitStr)).append("</td>")
			  .append("<td>").append(repLink).append("</td>")
			  .append("</tr>\n");
		}
		sb.append("</tbody></table>\n");
		String label = "<b>Each deadlock</b> (newest first" + (_deadlocks.size() > MAX_DETAIL_ROWS ? ", the latest " + MAX_DETAIL_ROWS + " of " + _deadlocks.size() : ", " + _deadlocks.size() + " rows") + "). Save the .log link or click 'view' to open it in DbxCentral.";
		w.append(msOutlookAlternateText(createShowHideDiv("AseDeadlockDetails", false, label, sb.toString()), "AseDeadlockDetails", null));
	}

	// Package-private getters for tests
	int               getDeadlockSummaryPeriodCount() { return _deadlockSummaryPeriodCount; }
	List<AseDeadlock> getParsedDeadlocks()            { return _deadlocks; }
}

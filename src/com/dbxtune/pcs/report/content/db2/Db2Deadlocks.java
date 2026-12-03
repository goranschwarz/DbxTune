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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.db2.CmDeadlocks;
import com.dbxtune.cm.db2.CmSummary;
import com.dbxtune.cm.db2.Db2Deadlock;
import com.dbxtune.cm.db2.Db2Deadlock.Db2Participant;
import com.dbxtune.cm.db2.Db2DeadlockTimelinePainter;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.DictCompression;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.content.IReportChart;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

/**
 * Two-tier IBM Db2 (LUW) Deadlock section in the Daily Summary Report:
 * <ul>
 *   <li><b>Tier 1 (always works out-of-the-box)</b>: total deadlocks from {@code CmSummary_diff.DEADLOCKS},
 *       {@code CmSummary_LocksGraph} trend chart, and all package-cache SQL statements with {@code DEADLOCKS > 0}
 *       from {@code CmStatements_diff} ({@code MON_GET_PKG_CACHE_STMT}).</li>
 *   <li><b>Tier 2 (when a {@code FOR LOCKING} event monitor was active)</b>: full {@code ShapeKey} summary,
 *       top 10 {@link Db2DeadlockTimelinePainter} PNGs + index lookup SQL, and collapsible detail rows with
 *       {@code .xml} download + {@code view} link into DbxCentral's {@code /deadlock/db2} viewer.</li>
 * </ul>
 */
public class Db2Deadlocks
extends Db2Abstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final int MAX_SHAPES_IN_TABLE = 25;
	private static final int MAX_PICTURES        = 10;
	private static final int MAX_DETAIL_ROWS     = 500;

	private int                 _deadlockSummaryPeriodCount = -1;
	private boolean             _hasCmDeadlocksTable        = false;
	private IReportChart        _CmSummary_LocksGraph       = null;
	private ResultSetTableModel _deadlockStmtsRstm          = null;
	private List<Db2Deadlock>   _deadlocks                  = new ArrayList<>();

	public Db2Deadlocks(DailySummaryReportAbstract reportingInstance)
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
		return "Deadlock Information for the full day (origin: CmSummary, CmStatements, CmDeadlocks)";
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
		sb.append("Deadlocks (SQL0911N rc=2) in period: ").append(_deadlockSummaryPeriodCount);
		if (!_deadlocks.isEmpty())
		{
			List<List<Db2Deadlock>> shapes = getShapes();
			sb.append(" (parsed from CmDeadlocks: ").append(_deadlocks.size())
			  .append(", distinct shapes: ").append(shapes.size()).append(")\n");
			for (int i = 0; i < shapes.size() && i < 10; i++)
			{
				List<Db2Deadlock> shape = shapes.get(i);
				Db2Deadlock last = shape.get(shape.size() - 1);
				sb.append("  - count=").append(shape.size())
				  .append(", objects=").append(StringUtil.nullToValue(last.getObjects(), "-"))
				  .append(", locks=").append(StringUtil.nullToValue(last.getLockModes(), "-"))
				  .append(", first=").append(shape.get(0).eventTime)
				  .append(", last=").append(last.eventTime)
				  .append("\n");
			}
		}
		else if (_deadlockStmtsRstm != null && _deadlockStmtsRstm.getRowCount() > 0)
		{
			sb.append("\n").append(llmDigestRows(_deadlockStmtsRstm, 10, "DEADLOCKS__sum", "SqlText"));
		}
		return sb.toString().trim();
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String schema = getReportingInstance().getDbmsSchemaName();

		// 1. Tier 1a: Total deadlocks from CmSummary_diff.DEADLOCKS
		Set<String> sumCols = getRecordedColumns(conn, "CmSummary_diff");
		if (sumCols.contains("DEADLOCKS"))
		{
			String sqlSum = conn.quotifySqlString(""
					+ "select coalesce(sum([DEADLOCKS]), 0) \n"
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

		// 2. Tier 1b: Package-cache SQL statements with DEADLOCKS > 0 in CmStatements_diff
		Set<String> stmtCols = getRecordedColumns(conn, "CmStatements_diff");
		if (stmtCols.contains("DEADLOCKS") && stmtCols.contains("EXECUTABLE_ID"))
		{
			readStatementsWithDeadlocks(conn, stmtCols);
		}

		// 3. Tier 2: Locking event monitor XML rows in CmDeadlocks_abs
		_hasCmDeadlocksTable = doTableExist(conn, schema, "CmDeadlocks_abs");
		if (_hasCmDeadlocksTable)
		{
			readCmDeadlocksRows(conn);
			if (_deadlockSummaryPeriodCount < 0)
				_deadlockSummaryPeriodCount = _deadlocks.size();
			else if (_deadlocks.size() > _deadlockSummaryPeriodCount)
				_deadlockSummaryPeriodCount = _deadlocks.size();
		}

		// 4. Trend chart from CmSummary (LocksGraph)
		if (_deadlockSummaryPeriodCount > 0 && doTableExist(conn, schema, CmSummary.CM_NAME + "_" + CmSummary.GRAPH_NAME_LOCKS))
		{
			_CmSummary_LocksGraph = createTsLineChart(conn, schema, CmSummary.CM_NAME, CmSummary.GRAPH_NAME_LOCKS, -1, false, null, "Locks per Second: Waits, Timeouts, Deadlocks, Escalations (Summary)");
		}
	}

	private void readStatementsWithDeadlocks(DbxConnection conn, Set<String> stmtCols)
	{
		boolean hasDictCompCols = false;
		try { hasDictCompCols = DictCompression.hasCompressedColumnNames(conn, null, "CmStatements_diff"); }
		catch (SQLException ignore) {}

		String colStmtText = hasDictCompCols && stmtCols.contains("STMT_TEXT$dcc$") ? "STMT_TEXT$dcc$"
				: (stmtCols.contains("STMT_TEXT") ? "STMT_TEXT" : null);
		if (colStmtText == null)
			return;

		String skipNew = stmtCols.contains("CmRowState")
				? "  and " + conn.toBitAnd("[CmRowState]", CountersModel.ROW_STATE__IS_DIFF_OR_RATE_ROW) + " = 0 \n"
				: "";
		String selPkgSchema = stmtCols.contains("PACKAGE_SCHEMA") ? "max([PACKAGE_SCHEMA]) as [PACKAGE_SCHEMA]," : "";
		String selPkgName   = stmtCols.contains("PACKAGE_NAME")   ? "max([PACKAGE_NAME])   as [PACKAGE_NAME],"   : "";
		String selLockWaits = stmtCols.contains("LOCK_WAITS")     ? "sum([LOCK_WAITS])     as [LOCK_WAITS__sum]," : "";
		String selLockWaitT = stmtCols.contains("LOCK_WAIT_TIME_MS") ? "sum([LOCK_WAIT_TIME_MS]) as [LOCK_WAIT_TIME_MS__sum]," : "";
		String selNumExec   = stmtCols.contains("NUM_EXECUTIONS") ? "sum([NUM_EXECUTIONS]) as [NUM_EXECUTIONS__sum]," : "";

		String sql = ""
				+ "select \n"
				+ "     [EXECUTABLE_ID] \n"
				+ "    ," + selPkgSchema + " \n"
				+ "     " + selPkgName + " \n"
				+ "     sum([DEADLOCKS]) as [DEADLOCKS__sum] \n"
				+ "    ," + selLockWaits + " \n"
				+ "     " + selLockWaitT + " \n"
				+ "     " + selNumExec + " \n"
				+ "     max([" + colStmtText + "]) as [SqlText] \n"
				+ "from [CmStatements_diff] \n"
				+ "where 1 = 1 \n"
				+ skipNew
				+ getReportPeriodSqlWhere()
				+ "group by [EXECUTABLE_ID] \n"
				+ "having sum([DEADLOCKS]) > 0 \n"
				+ "order by sum([DEADLOCKS]) desc \n";

		_deadlockStmtsRstm = executeQuery(conn, sql, false, "Db2DeadlockStatements", false);
		if (_deadlockStmtsRstm != null && _deadlockStmtsRstm.getRowCount() > 0)
		{
			if (hasDictCompCols && "STMT_TEXT$dcc$".equals(colStmtText))
				updateDictionaryCompressedColumn(_deadlockStmtsRstm, conn, null, "CmStatements", "STMT_TEXT", "SqlText");
			_deadlockStmtsRstm.setHighlightSortColumns("DEADLOCKS__sum");
			_deadlockStmtsRstm.setDescription("Package-cache SQL statements that experienced deadlocks during the period (from <code>CmStatements_diff</code> / <code>MON_GET_PKG_CACHE_STMT</code>).<br>");
		}
	}

	private void readCmDeadlocksRows(DbxConnection conn)
	{
		Set<String> cols = getRecordedColumns(conn, "CmDeadlocks_abs");
		if (!cols.contains("DeadlockEventXml"))
			return;
		String timeCol = cols.contains("EventTime") ? "[EventTime]" : "[SessionSampleTime]";

		String sql = conn.quotifySqlString(""
				+ "select " + timeCol + ", [DeadlockEventXml] \n"
				+ "from [CmDeadlocks_abs] \n"
				+ "where [DeadlockEventXml] is not null \n"
				+ getReportPeriodSqlWhere()
				+ "order by " + timeCol + " asc \n");

		Set<String> seen = new LinkedHashSet<>();
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp ts  = rs.getTimestamp(1);
				String    xml = rs.getString(2);
				if (StringUtil.isNullOrBlank(xml))
					continue;
				for (Db2Deadlock dl : Db2Deadlock.parseText(xml, ts))
				{
					if (seen.add(dl.getDeadlockId()))
						_deadlocks.add(dl);
				}
			}
		}
		catch (Exception ex)
		{
			_logger.warn("Problems reading deadlock rows from 'CmDeadlocks_abs'. Caught: " + ex);
		}
	}

	@Override
	public void writeMessageText(Writer w, MessageType messageType)
	throws IOException
	{
		if (_deadlockSummaryPeriodCount > 0)
		{
			w.append("<p style='color:red'><b>Found " + _deadlockSummaryPeriodCount + " Deadlocks (SQL0911N reason code 2) in the recording period...</b></p>\n");

			if (_CmSummary_LocksGraph != null)
			{
				w.append(getDbxCentralLinkWithDescForGraphs(false, "Below is the Locks per Second chart (Waits, Timeouts, Deadlocks, Escalations) during the day.",
						CmSummary.CM_NAME + "_" + CmSummary.GRAPH_NAME_LOCKS));
				_CmSummary_LocksGraph.writeHtmlContent(w, null, null);
			}

			if (_deadlockStmtsRstm != null && _deadlockStmtsRstm.getRowCount() > 0)
			{
				w.append(getSectionDescriptionHtml(_deadlockStmtsRstm, true));
				w.append(toHtmlTable(_deadlockStmtsRstm));
				w.append("<br>\n");
			}

			if (!_deadlocks.isEmpty())
			{
				writeParsedDeadlocks(w);
			}
			else
			{
				w.append("<p><b>No detailed deadlock graphs were captured in <code>" + CmDeadlocks.CM_NAME + "</code></b> "
						+ "(no active <code>FOR LOCKING WRITE TO UNFORMATTED EVENT TABLE</code> event monitor was enabled).<br>\n");
				w.append("To capture full Db2 deadlock timelines, wait start times, and blocking cycles automatically:</p>\n");
				w.append("<pre style='font-size:11px;'>"
						+ "CREATE EVENT MONITOR DBXTUNE_LOCKING FOR LOCKING WRITE TO UNFORMATTED EVENT TABLE;\n"
						+ "SET EVENT MONITOR DBXTUNE_LOCKING STATE 1;\n"
						+ "UPDATE DB CFG USING MON_DEADLOCK WITHOUT_HIST;\n"
						+ "GRANT SELECT ON TABLE SYSCAT.EVENTMONITORS, SYSCAT.EVENTS, SYSCAT.EVENTTABLES TO ROLE DBXTUNE_MON;\n"
						+ "GRANT EXECUTE ON FUNCTION SYSPROC.EVMON_FORMAT_UE_TO_XML TO ROLE DBXTUNE_MON;"
						+ "</pre>\n");
			}
		}
		else if (_deadlockSummaryPeriodCount == 0)
		{
			w.append("<p style='color:green'>Found 0 Deadlocks in the recording period...<br><br></p>\n");
		}
		else
		{
			w.append("Deadlock statistics were not recorded (neither <code>CmSummary_diff</code> nor <code>CmDeadlocks_abs</code> exists in this recording).<br>\n");
		}
	}

	private List<List<Db2Deadlock>> getShapes()
	{
		Map<String, List<Db2Deadlock>> map = new LinkedHashMap<>();
		for (Db2Deadlock d : _deadlocks)
			map.computeIfAbsent(d.getShapeKey(), k -> new ArrayList<>()).add(d);
		List<List<Db2Deadlock>> shapes = new ArrayList<>(map.values());
		shapes.sort((a, b) -> Integer.compare(b.size(), a.size()));
		return shapes;
	}

	private static String who(Db2Deadlock d)
	{
		Set<String> set = new LinkedHashSet<>();
		for (Db2Participant p : d.processes)
		{
			if (StringUtil.hasValue(p.statement))
				set.add(StringUtil.truncate(p.statement.replaceAll("\\s+", " ").trim(), 80, true, null));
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
		List<List<Db2Deadlock>> shapes = getShapes();

		w.append("<p>Deadlock details from '<code>" + CmDeadlocks.CM_NAME + "</code>' (<code>FOR LOCKING</code> event monitor): <b>"
				+ _deadlocks.size() + "</b> deadlocks, <b>" + shapes.size() + "</b> different kinds "
				+ "(same tables, lock modes, and SQL statements = same kind).</p>\n");

		// 1. Summary per kind
		StringBuilder sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Count</th><th>First</th><th>Last</th><th>Tables</th><th>Lock Modes</th><th>Victims (appl / user)</th><th>Statements</th></tr></thead>\n<tbody>\n");
		for (int i = 0; i < shapes.size() && i < MAX_SHAPES_IN_TABLE; i++)
		{
			List<Db2Deadlock> shape = shapes.get(i);
			Db2Deadlock first = shape.get(0);
			Db2Deadlock last  = shape.get(shape.size() - 1);

			Set<String> victims = new LinkedHashSet<>();
			for (Db2Deadlock d : shape)
			{
				Db2Participant v = d.getVictim();
				if (v != null && (StringUtil.hasValue(v.applName) || StringUtil.hasValue(v.authId)))
					victims.add(StringUtil.hasValue(v.applName) ? v.applName + " / " + StringUtil.nullToValue(v.authId, "-") : v.authId);
			}

			sb.append("<tr>")
			  .append("<td align='right'>").append(shape.size()).append("</td>")
			  .append("<td>").append(first.eventTime).append("</td>")
			  .append("<td>").append(last .eventTime).append("</td>")
			  .append("<td>").append(esc(last.getObjects())).append("</td>")
			  .append("<td>").append(esc(last.getLockModes())).append("</td>")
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
			List<Db2Deadlock> shape = shapes.get(i);
			Db2Deadlock latest = shape.get(shape.size() - 1);
			sb.append(Db2DeadlockTimelinePainter.toHtmlImg(latest, shape.size())).append("<br>\n");
			String lookupSql = latest.getWaitResourceSql();
			if (lookupSql != null)
				sb.append("<b>SQL to inspect deadlocked table indexes</b>:\n<pre style='font-size:11px; margin:2px 0 0 0;'>").append(esc(lookupSql)).append("</pre>\n");
			sb.append("<br>\n");
		}
		String picLabel = "<b>Deadlock timelines</b> (the newest deadlock of the " + Math.min(shapes.size(), MAX_PICTURES) + " most common kinds)";
		w.append(createShowHideDiv("Db2DeadlockTimelines", true, picLabel, sb.toString()));

		// 3. Each deadlock (newest first)
		sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Time</th><th>Victim</th><th>Tables</th><th>Victim statement</th><th>Other statements</th><th>Wait ms</th><th>Event</th></tr></thead>\n<tbody>\n");
		String dbxCentralBaseUrl = DailySummaryReportAbstract.getDbxCentralPublicBaseUrl();
		int rows = 0;
		for (int i = _deadlocks.size() - 1; i >= 0 && rows < MAX_DETAIL_ROWS; i--, rows++)
		{
			Db2Deadlock d = _deadlocks.get(i);
			Db2Participant v = d.getVictim();
			String repText  = d.toReportText();
			String ext      = repText.trim().startsWith("<") ? ".xml" : ".txt";
			String fileName = "db2_deadlock_" + String.valueOf(d.eventTime).replaceAll("[^0-9]", "") + ext;
			String linkId   = "dsr-db2-deadlock-ev-" + rows;
			String evLink   = "<a id='" + linkId + "' download='" + fileName + "' href='data:text/plain;base64,"
					+ Base64.getEncoder().encodeToString(repText.getBytes(StandardCharsets.UTF_8)) + "'>" + ext + "</a>";

			if (StringUtil.hasValue(dbxCentralBaseUrl))
			{
				evLink += "<br><a href='javascript:void(0)' class='dsr-link' data-kind='deadlock' data-path='" + esc(dbxCentralBaseUrl + "/deadlock/db2") + "'"
						+ " data-xdl-id='" + linkId + "' data-event-time='" + (d.eventTime == null ? "" : d.eventTime) + "' onclick='dsrOpenLink(this); return false;'"
						+ " title='Opens the deadlock in the DbxCentral Db2 Deadlock Viewer (interactive timeline picture, step-by-step Play, lookup SQL).'>view</a>";
			}

			String waitStr = d.hasMeasuredWaitTimes() ? String.valueOf(d.getMaxWaitTimeMs()) : ("~" + d.getMaxWaitTimeMs());

			sb.append("<tr>")
			  .append("<td>").append(d.eventTime).append("</td>")
			  .append("<td>").append(v == null ? "" : "handle " + v.applHandle + " " + esc(StringUtil.nullToValue(v.applName, "")) + " " + esc(StringUtil.nullToValue(v.authId, ""))).append("</td>")
			  .append("<td>").append(esc(d.getObjects())).append("</td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(v == null ? "" : v.statement, 1000, true, null))).append("</pre></td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(d.getOtherStatements(), 1000, true, null))).append("</pre></td>")
			  .append("<td align='right'>").append(esc(waitStr)).append("</td>")
			  .append("<td>").append(evLink).append("</td>")
			  .append("</tr>\n");
		}
		sb.append("</tbody></table>\n");
		String label = "<b>Each deadlock</b> (newest first" + (_deadlocks.size() > MAX_DETAIL_ROWS ? ", the latest " + MAX_DETAIL_ROWS + " of " + _deadlocks.size() : ", " + _deadlocks.size() + " rows") + "). Save the XML/text link or click 'view' to open it in DbxCentral.";
		w.append(msOutlookAlternateText(createShowHideDiv("Db2DeadlockDetails", false, label, sb.toString()), "Db2DeadlockDetails", null));
	}

	int               getDeadlockSummaryPeriodCount() { return _deadlockSummaryPeriodCount; }
	List<Db2Deadlock> getParsedDeadlocks()            { return _deadlocks; }
}

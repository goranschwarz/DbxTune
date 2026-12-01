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

import com.dbxtune.cm.oracle.CmDeadlocks;
import com.dbxtune.cm.oracle.OracleDeadlock;
import com.dbxtune.cm.oracle.OracleDeadlock.OraProcess;
import com.dbxtune.cm.oracle.OracleDeadlockTimelinePainter;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

/**
 * Oracle <code>ORA-00060</code> Deadlock section in the Daily Summary Report:
 * <ul>
 *   <li>Reads total deadlock count from {@code CmSummary_diff.DEADLOCKS} (or {@code CmErrorLog_abs} {@code ORA-00060} alert log rows).</li>
 *   <li>Reads parsed {@code ORA-00060} deadlock trace dumps from {@code CmDeadlocks_abs}, groups by {@code ShapeKey},
 *       renders {@link OracleDeadlockTimelinePainter} PNGs + {@code ROWID} lookup SQL, and links each deadlock into
 *       DbxCentral's {@code /deadlock/oracle} viewer.</li>
 * </ul>
 */
public class OracleDeadlocks
extends OracleAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final int MAX_SHAPES_IN_TABLE = 25;
	private static final int MAX_PICTURES        = 10;
	private static final int MAX_DETAIL_ROWS     = 500;

	private int                  _deadlockSummaryPeriodCount = -1;
	private boolean              _hasCmDeadlocksTable        = false;
	private ResultSetTableModel  _alertLogOra60Rstm          = null;
	private List<OracleDeadlock> _deadlocks                  = new ArrayList<>();

	public OracleDeadlocks(DailySummaryReportAbstract reportingInstance)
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
		return "Deadlock Information for the full day (origin: CmSummary, CmDeadlocks, CmErrorLog)";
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
		sb.append("Deadlocks (ORA-00060) in period: ").append(_deadlockSummaryPeriodCount);
		if (!_deadlocks.isEmpty())
		{
			List<List<OracleDeadlock>> shapes = getShapes();
			sb.append(" (parsed from CmDeadlocks: ").append(_deadlocks.size())
			  .append(", distinct shapes: ").append(shapes.size()).append(")\n");
			for (int i = 0; i < shapes.size() && i < 10; i++)
			{
				List<OracleDeadlock> shape = shapes.get(i);
				OracleDeadlock last = shape.get(shape.size() - 1);
				sb.append("  - count=").append(shape.size())
				  .append(", pdb=").append(StringUtil.nullToValue(last.pdbName, "-"))
				  .append(", objects=").append(StringUtil.nullToValue(last.getObjects(), "-"))
				  .append(", locks=").append(StringUtil.nullToValue(last.getLockModes(), "-"))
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

		// 1. Summary count from CmSummary_diff.DEADLOCKS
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

		// 2. Alert log ORA-00060 entries (if CmErrorLog_abs exists)
		Set<String> errCols = getRecordedColumns(conn, "CmErrorLog_abs");
		if (errCols.contains("MESSAGE_TEXT"))
		{
			String selTime = errCols.contains("LOG_TIME") ? "[LOG_TIME]" : "[SessionSampleTime] as [LOG_TIME]";
			String selPdb  = errCols.contains("CON_NAME") ? "[CON_NAME]" : "cast(null as varchar(128)) as [CON_NAME]";
			String sqlErr = ""
					+ "select " + selTime + ", " + selPdb + ", [MESSAGE_TEXT] \n"
					+ "from [CmErrorLog_abs] \n"
					+ "where [MESSAGE_TEXT] like '%ORA-00060%' \n"
					+ getReportPeriodSqlWhere()
					+ "order by 1 asc \n";
			_alertLogOra60Rstm = executeQuery(conn, sqlErr, false, "OracleAlertLogOra60");
			if (_alertLogOra60Rstm != null && _alertLogOra60Rstm.getRowCount() > _deadlockSummaryPeriodCount)
				_deadlockSummaryPeriodCount = _alertLogOra60Rstm.getRowCount();
		}

		// 3. Detailed ORA-00060 traces from CmDeadlocks_abs
		_hasCmDeadlocksTable = doTableExist(conn, schema, "CmDeadlocks_abs");
		if (_hasCmDeadlocksTable)
		{
			readCmDeadlocksRows(conn);
			if (_deadlockSummaryPeriodCount < 0)
				_deadlockSummaryPeriodCount = _deadlocks.size();
			else if (_deadlocks.size() > _deadlockSummaryPeriodCount)
				_deadlockSummaryPeriodCount = _deadlocks.size();
		}
	}

	private void readCmDeadlocksRows(DbxConnection conn)
	{
		Set<String> cols = getRecordedColumns(conn, "CmDeadlocks_abs");
		if (!cols.contains("DeadlockTrace"))
			return;
		String timeCol  = cols.contains("EventTime") ? "[EventTime]" : "[SessionSampleTime]";
		String traceCol = cols.contains("TraceFile") ? "[TraceFile]" : "cast(null as varchar(255))";
		String pdbCol   = cols.contains("PdbName")   ? "[PdbName]"   : "cast(null as varchar(128))";

		String sql = conn.quotifySqlString(""
				+ "select " + timeCol + ", " + pdbCol + ", " + traceCol + ", [DeadlockTrace] \n"
				+ "from [CmDeadlocks_abs] \n"
				+ "where [DeadlockTrace] is not null \n"
				+ getReportPeriodSqlWhere()
				+ "order by " + timeCol + " asc \n");

		Set<String> seen = new LinkedHashSet<>();
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp ts    = rs.getTimestamp(1);
				String    pdb   = rs.getString(2);
				String    tfile = rs.getString(3);
				String    trace = rs.getString(4);
				if (StringUtil.isNullOrBlank(trace))
					continue;
				for (OracleDeadlock dl : OracleDeadlock.parseText(trace, ts))
				{
					if (dl.pdbName == null && StringUtil.hasValue(pdb))
						dl.pdbName = pdb;
					dl.traceFileName = tfile;
					if (seen.add(dl.getDeadlockId()))
						_deadlocks.add(dl);
				}
			}
		}
		catch (Exception ex)
		{
			_logger.warn("Problems reading ORA-00060 trace rows from 'CmDeadlocks_abs'. Caught: " + ex);
		}
	}

	@Override
	public void writeMessageText(Writer w, MessageType messageType)
	throws IOException
	{
		if (_deadlockSummaryPeriodCount > 0)
		{
			w.append("<p style='color:red'><b>Found " + _deadlockSummaryPeriodCount + " Deadlocks (ORA-00060) in the recording period...</b><br>\n");
			w.append("<span style='color:#444;font-size:0.95em;'><b>Important Oracle note:</b> <code>ORA-00060</code> rolls back <i>only the victim's current statement</i> "
					+ "- its transaction remains <b>open</b> and continues holding all locks from earlier statements until the application issues <code>ROLLBACK</code> or <code>COMMIT</code>.</span></p>\n");

			if (!_deadlocks.isEmpty())
			{
				writeParsedDeadlocks(w);
			}
			else
			{
				if (_alertLogOra60Rstm != null && _alertLogOra60Rstm.getRowCount() > 0)
				{
					w.append("<p><code>ORA-00060</code> entries recorded in <code>CmErrorLog</code> (alert log):</p>\n");
					w.append(toHtmlTable(_alertLogOra60Rstm));
					w.append("<br>\n");
				}
				w.append("<p><b>No detailed <code>ORA-00060</code> trace graphs were captured in <code>" + CmDeadlocks.CM_NAME + "</code>.</b><br>\n");
				w.append("Oracle writes the deadlock graph and SQL statements to the session's ADR <code>.trc</code> file. To let OracleTune read them automatically (Oracle 12.2+):</p>\n");
				w.append("<ul>\n");
				w.append("  <li>Grant read access on both ADR views (as <code>SYS</code>):<br>"
						+ "<code>GRANT SELECT ON SYS.V_$DIAG_ALERT_EXT TO &lt;user&gt;;</code><br>"
						+ "<code>GRANT SELECT ON SYS.V_$DIAG_TRACE_FILE_CONTENTS TO &lt;user&gt;;</code></li>\n");
				w.append("  <li>Or paste the <code>.trc</code> file directly into DbxCentral under <b>Tools -&gt; Deadlock -&gt; Oracle</b>.</li>\n");
				w.append("</ul>\n");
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

	private List<List<OracleDeadlock>> getShapes()
	{
		Map<String, List<OracleDeadlock>> map = new LinkedHashMap<>();
		for (OracleDeadlock d : _deadlocks)
			map.computeIfAbsent(d.getShapeKey(), k -> new ArrayList<>()).add(d);
		List<List<OracleDeadlock>> shapes = new ArrayList<>(map.values());
		shapes.sort((a, b) -> Integer.compare(b.size(), a.size()));
		return shapes;
	}

	private static String who(OracleDeadlock d)
	{
		Set<String> set = new LinkedHashSet<>();
		for (OraProcess p : d.processes)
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
		List<List<OracleDeadlock>> shapes = getShapes();

		w.append("<p>Deadlock details from '<code>" + CmDeadlocks.CM_NAME + "</code>' (<code>V$DIAG_TRACE_FILE_CONTENTS</code>): <b>"
				+ _deadlocks.size() + "</b> deadlocks, <b>" + shapes.size() + "</b> different kinds "
				+ "(same objects, lock modes, and SQL statements = same kind).</p>\n");

		// 1. Summary per kind
		StringBuilder sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Count</th><th>First</th><th>Last</th><th>PDB</th><th>Objects</th><th>Lock Modes</th><th>Victims (program / user)</th><th>Statements</th></tr></thead>\n<tbody>\n");
		for (int i = 0; i < shapes.size() && i < MAX_SHAPES_IN_TABLE; i++)
		{
			List<OracleDeadlock> shape = shapes.get(i);
			OracleDeadlock first = shape.get(0);
			OracleDeadlock last  = shape.get(shape.size() - 1);

			Set<String> victims = new LinkedHashSet<>();
			for (OracleDeadlock d : shape)
			{
				OraProcess v = d.getVictim();
				if (v != null && (StringUtil.hasValue(v.appName) || StringUtil.hasValue(v.program) || StringUtil.hasValue(v.userName)))
				{
					String prog = StringUtil.hasValue(v.appName) ? v.appName : v.program;
					victims.add(StringUtil.hasValue(prog) ? prog + " / " + StringUtil.nullToValue(v.userName, "-") : v.userName);
				}
			}

			sb.append("<tr>")
			  .append("<td align='right'>").append(shape.size()).append("</td>")
			  .append("<td>").append(first.eventTime).append("</td>")
			  .append("<td>").append(last .eventTime).append("</td>")
			  .append("<td>").append(esc(last.pdbName)).append("</td>")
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
			List<OracleDeadlock> shape = shapes.get(i);
			OracleDeadlock latest = shape.get(shape.size() - 1);
			sb.append(OracleDeadlockTimelinePainter.toHtmlImg(latest, shape.size())).append("<br>\n");
			String lookupSql = latest.getWaitResourceSql();
			if (lookupSql != null)
				sb.append("<b>SQL to look up the rows waited on</b> (as they look now):\n<pre style='font-size:11px; margin:2px 0 0 0;'>").append(esc(lookupSql)).append("</pre>\n");
			sb.append("<br>\n");
		}
		String picLabel = "<b>Deadlock timelines</b> (the newest deadlock of the " + Math.min(shapes.size(), MAX_PICTURES) + " most common kinds)";
		w.append(createShowHideDiv("OraDeadlockTimelines", true, picLabel, sb.toString()));

		// 3. Each deadlock (newest first)
		sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Time</th><th>PDB</th><th>Victim</th><th>Objects</th><th>Victim statement</th><th>Other statements</th><th>Trace</th></tr></thead>\n<tbody>\n");
		String dbxCentralBaseUrl = DailySummaryReportAbstract.getDbxCentralPublicBaseUrl();
		int rows = 0;
		for (int i = _deadlocks.size() - 1; i >= 0 && rows < MAX_DETAIL_ROWS; i--, rows++)
		{
			OracleDeadlock d = _deadlocks.get(i);
			OraProcess v = d.getVictim();
			String traceTxt = d.toTraceText();
			String fileName = StringUtil.hasValue(d.traceFileName) ? d.traceFileName
					: ("ora_deadlock_" + String.valueOf(d.eventTime).replaceAll("[^0-9]", "") + ".trc");
			String linkId   = "dsr-ora-deadlock-trc-" + rows;
			String trcLink  = "<a id='" + linkId + "' download='" + esc(fileName) + "' href='data:text/plain;base64,"
					+ Base64.getEncoder().encodeToString(traceTxt.getBytes(StandardCharsets.UTF_8)) + "'>.trc</a>";

			if (StringUtil.hasValue(dbxCentralBaseUrl))
			{
				trcLink += "<br><a href='javascript:void(0)' class='dsr-link' data-kind='deadlock' data-path='" + esc(dbxCentralBaseUrl + "/deadlock/oracle") + "'"
						+ " data-xdl-id='" + linkId + "' data-event-time='" + (d.eventTime == null ? "" : d.eventTime) + "' onclick='dsrOpenLink(this); return false;'"
						+ " title='Opens the deadlock in the DbxCentral Oracle Deadlock Viewer (interactive timeline picture, step-by-step Play, ROWID lookup SQL).'>view</a>";
			}

			String victimStmt = v == null ? "" : (StringUtil.hasValue(v.sqlId) ? "-- sql_id=" + v.sqlId + "\n" : "") + StringUtil.nullToValue(v.statement, "");

			sb.append("<tr>")
			  .append("<td>").append(d.eventTime).append("</td>")
			  .append("<td>").append(esc(d.pdbName)).append("</td>")
			  .append("<td>").append(v == null ? "" : "sid " + v.sid + " " + esc(StringUtil.nullToValue(v.userName, ""))).append("</td>")
			  .append("<td>").append(esc(d.getObjects())).append("</td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(victimStmt, 1000, true, null))).append("</pre></td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(d.getOtherStatements(), 1000, true, null))).append("</pre></td>")
			  .append("<td>").append(trcLink).append("</td>")
			  .append("</tr>\n");
		}
		sb.append("</tbody></table>\n");
		String label = "<b>Each deadlock</b> (newest first" + (_deadlocks.size() > MAX_DETAIL_ROWS ? ", the latest " + MAX_DETAIL_ROWS + " of " + _deadlocks.size() : ", " + _deadlocks.size() + " rows") + "). Save the .trc link or click 'view' to open it in DbxCentral.";
		w.append(msOutlookAlternateText(createShowHideDiv("OraDeadlockDetails", false, label, sb.toString()), "OraDeadlockDetails", null));
	}

	int                  getDeadlockSummaryPeriodCount() { return _deadlockSummaryPeriodCount; }
	List<OracleDeadlock> getParsedDeadlocks()            { return _deadlocks; }
}

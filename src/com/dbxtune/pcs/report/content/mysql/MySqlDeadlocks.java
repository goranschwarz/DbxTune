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
package com.dbxtune.pcs.report.content.mysql;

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

import com.dbxtune.cm.mysql.CmDeadlocks;
import com.dbxtune.cm.mysql.CmErrorLog;
import com.dbxtune.cm.mysql.MySqlDeadlock;
import com.dbxtune.cm.mysql.MySqlDeadlock.MyProcess;
import com.dbxtune.cm.mysql.MySqlDeadlockTimelinePainter;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

/**
 * MySQL / MariaDB InnoDB Deadlock section in the Daily Summary Report:
 * <ul>
 *   <li>Reads total deadlock count from {@code CmSummary_diff.DEADLOCKS} (or {@code CmInnoDbMetrics_diff}).</li>
 *   <li>Reads detailed InnoDB deadlock dumps from {@code CmDeadlocks_abs} and falls back to {@code CmErrorLog_abs}
 *       ({@code MY-012468} + {@code MY-012469} rows) for recordings made before {@code CmDeadlocks} existed.</li>
 *   <li>Groups deadlocks by {@code ShapeKey}, renders {@link MySqlDeadlockTimelinePainter} PNGs + lookup SQL,
 *       and links each deadlock into DbxCentral's {@code /deadlock/mysql} viewer.</li>
 * </ul>
 */
public class MySqlDeadlocks
extends MySqlAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final int MAX_SHAPES_IN_TABLE = 25;
	private static final int MAX_PICTURES        = 10;
	private static final int MAX_DETAIL_ROWS     = 500;

	private int                 _deadlockSummaryPeriodCount = -1;
	private boolean             _hasCmDeadlocksTable        = false;
	private boolean             _hasCmErrorLogTable         = false;
	private String              _detailsSource              = null;
	private List<MySqlDeadlock> _deadlocks                  = new ArrayList<>();

	public MySqlDeadlocks(DailySummaryReportAbstract reportingInstance)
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
		sb.append("Deadlocks in period: ").append(_deadlockSummaryPeriodCount);
		if (!_deadlocks.isEmpty())
		{
			List<List<MySqlDeadlock>> shapes = getShapes();
			sb.append(" (parsed from ").append(_detailsSource).append(": ").append(_deadlocks.size())
			  .append(", distinct shapes: ").append(shapes.size()).append(")\n");
			for (int i = 0; i < shapes.size() && i < 10; i++)
			{
				List<MySqlDeadlock> shape = shapes.get(i);
				MySqlDeadlock last = shape.get(shape.size() - 1);
				sb.append("  - count=").append(shape.size())
				  .append(", schema=").append(StringUtil.nullToValue(last.getVictimDbName(), "-"))
				  .append(", objects=").append(StringUtil.nullToValue(last.getObjects(), "-"))
				  .append(", indexes=").append(StringUtil.nullToValue(last.getIndexes(), "-"))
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

		// 1. Summary count from CmSummary_diff.DEADLOCKS (fallback: CmInnoDbMetrics_diff name='lock_deadlocks')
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
		else
		{
			Set<String> mCols = getRecordedColumns(conn, "CmInnoDbMetrics_diff");
			if (mCols.contains("name") && mCols.contains("count"))
			{
				String sqlM = conn.quotifySqlString(""
						+ "select coalesce(sum([count]), 0) \n"
						+ "from [CmInnoDbMetrics_diff] \n"
						+ "where [name] = 'lock_deadlocks' \n"
						+ getReportPeriodSqlWhere());
				try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sqlM))
				{
					if (rs.next())
						_deadlockSummaryPeriodCount = rs.getInt(1);
				}
				catch (SQLException ignore) {}
			}
		}

		// 2. Primary detail source: CmDeadlocks_abs
		_hasCmDeadlocksTable = doTableExist(conn, schema, "CmDeadlocks_abs");
		if (_hasCmDeadlocksTable)
		{
			readCmDeadlocksRows(conn);
			if (!_deadlocks.isEmpty())
				_detailsSource = CmDeadlocks.CM_NAME;
		}

		// 3. Fallback / supplement: CmErrorLog_abs (MY-012468 + MY-012469)
		_hasCmErrorLogTable = doTableExist(conn, schema, "CmErrorLog_abs");
		if (_hasCmErrorLogTable)
		{
			int before = _deadlocks.size();
			readCmErrorLogDeadlocks(conn);
			if (before == 0 && !_deadlocks.isEmpty())
				_detailsSource = CmErrorLog.CM_NAME;
			else if (before > 0 && _deadlocks.size() > before)
				_detailsSource = CmDeadlocks.CM_NAME + " + " + CmErrorLog.CM_NAME;
		}

		if (_deadlockSummaryPeriodCount < 0 && (_hasCmDeadlocksTable || _hasCmErrorLogTable))
			_deadlockSummaryPeriodCount = _deadlocks.size();
		else if (_deadlocks.size() > _deadlockSummaryPeriodCount)
			_deadlockSummaryPeriodCount = _deadlocks.size();
	}

	private void readCmDeadlocksRows(DbxConnection conn)
	{
		Set<String> cols = getRecordedColumns(conn, "CmDeadlocks_abs");
		if (!cols.contains("DeadlockText"))
			return;
		String timeCol = cols.contains("EventTime") ? "[EventTime]" : "[SessionSampleTime]";

		String sql = conn.quotifySqlString(""
				+ "select " + timeCol + ", [DeadlockText] \n"
				+ "from [CmDeadlocks_abs] \n"
				+ "where [DeadlockText] is not null \n"
				+ getReportPeriodSqlWhere()
				+ "order by " + timeCol + " asc \n");

		Set<String> seen = new LinkedHashSet<>();
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp ts  = rs.getTimestamp(1);
				String    txt = rs.getString(2);
				if (StringUtil.isNullOrBlank(txt))
					continue;
				for (MySqlDeadlock dl : MySqlDeadlock.parseText(txt, ts))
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

	private void readCmErrorLogDeadlocks(DbxConnection conn)
	{
		Set<String> cols = getRecordedColumns(conn, "CmErrorLog_abs");
		if (!cols.contains("ErrorCode") || !cols.contains("Message"))
			return;
		String timeCol = cols.contains("LogTime") ? "[LogTime]" : "[SessionSampleTime]";
		String orderCol = cols.contains("LogTimeStr") ? "[LogTimeStr]" : timeCol;

		String sql = conn.quotifySqlString(""
				+ "select " + timeCol + ", [ErrorCode], [Message] \n"
				+ "from [CmErrorLog_abs] \n"
				+ "where [ErrorCode] in ('MY-012468', 'MY-012469') \n"
				+ getReportPeriodSqlWhere()
				+ "order by " + orderCol + " asc \n");

		Set<String> existingIds = new LinkedHashSet<>();
		for (MySqlDeadlock d : _deadlocks)
			existingIds.add(d.getDeadlockId());

		StringBuilder buf = new StringBuilder();
		Timestamp firstTs = null;
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp ts   = rs.getTimestamp(1);
				String    code = rs.getString(2);
				String    msg  = rs.getString(3);
				if (msg == null)
					continue;
				if ("MY-012468".equals(code) && buf.length() > 0)
				{
					appendParsedErrorLogBlock(buf.toString(), firstTs, existingIds);
					buf.setLength(0);
					firstTs = ts;
				}
				if (firstTs == null)
					firstTs = ts;
				buf.append(msg).append("\n");
			}
			if (buf.length() > 0)
				appendParsedErrorLogBlock(buf.toString(), firstTs, existingIds);
		}
		catch (SQLException ex)
		{
			_logger.debug("Problems reading MY-012468/MY-012469 from 'CmErrorLog_abs'. Caught: " + ex);
		}
	}

	private void appendParsedErrorLogBlock(String block, Timestamp ts, Set<String> existingIds)
	{
		try
		{
			for (MySqlDeadlock dl : MySqlDeadlock.parseText(block, ts))
			{
				if (existingIds.add(dl.getDeadlockId()))
					_deadlocks.add(dl);
			}
		}
		catch (Exception ignore)
		{
		}
	}

	@Override
	public void writeMessageText(Writer w, MessageType messageType)
	throws IOException
	{
		if (_deadlockSummaryPeriodCount > 0)
		{
			w.append("<p style='color:red'><b>Found " + _deadlockSummaryPeriodCount + " Deadlocks in the recording period...</b></p>\n");

			if (!_deadlocks.isEmpty())
			{
				writeParsedDeadlocks(w);
			}
			else
			{
				w.append("<p><b>No detailed InnoDB deadlock dumps were captured in <code>CmDeadlocks</code> or <code>CmErrorLog</code>.</b><br>\n");
				w.append("To capture full InnoDB deadlock timelines, indexes, and statements:</p>\n");
				w.append("<ul>\n");
				w.append("  <li>Grant <code>GRANT PROCESS ON *.* TO &lt;user&gt;;</code> so <code>CmDeadlocks</code> can run <code>SHOW ENGINE INNODB STATUS</code> whenever <code>lock_deadlocks</code> increases.</li>\n");
				w.append("  <li>To capture <i>every</i> deadlock even when multiple deadlocks happen in the same sample interval (MySQL 8.0.22+): "
						+ "set <code>SET PERSIST innodb_print_all_deadlocks = ON;</code> and <code>SET PERSIST log_error_verbosity = 3;</code>.</li>\n");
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

	private List<List<MySqlDeadlock>> getShapes()
	{
		Map<String, List<MySqlDeadlock>> map = new LinkedHashMap<>();
		for (MySqlDeadlock d : _deadlocks)
			map.computeIfAbsent(d.getShapeKey(), k -> new ArrayList<>()).add(d);
		List<List<MySqlDeadlock>> shapes = new ArrayList<>(map.values());
		shapes.sort((a, b) -> Integer.compare(b.size(), a.size()));
		return shapes;
	}

	private static String who(MySqlDeadlock d)
	{
		Set<String> set = new LinkedHashSet<>();
		for (MyProcess p : d.processes)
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
		List<List<MySqlDeadlock>> shapes = getShapes();

		w.append("<p>Deadlock details from '<code>" + esc(_detailsSource) + "</code>': <b>"
				+ _deadlocks.size() + "</b> deadlocks, <b>" + shapes.size() + "</b> different kinds "
				+ "(same tables, indexes, lock modes, and SQL statements = same kind).</p>\n");

		// 1. Summary per kind
		StringBuilder sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Count</th><th>First</th><th>Last</th><th>Schema</th><th>Tables</th><th>Indexes</th><th>Lock Modes</th><th>Victims (user@host)</th><th>Statements</th></tr></thead>\n<tbody>\n");
		for (int i = 0; i < shapes.size() && i < MAX_SHAPES_IN_TABLE; i++)
		{
			List<MySqlDeadlock> shape = shapes.get(i);
			MySqlDeadlock first = shape.get(0);
			MySqlDeadlock last  = shape.get(shape.size() - 1);

			Set<String> victims = new LinkedHashSet<>();
			for (MySqlDeadlock d : shape)
			{
				MyProcess v = d.getVictim();
				if (v != null && (StringUtil.hasValue(v.userName) || StringUtil.hasValue(v.host)))
					victims.add(StringUtil.nullToValue(v.userName, "?") + "@" + StringUtil.nullToValue(v.host, "?"));
			}

			sb.append("<tr>")
			  .append("<td align='right'>").append(shape.size()).append("</td>")
			  .append("<td>").append(first.eventTime).append("</td>")
			  .append("<td>").append(last .eventTime).append("</td>")
			  .append("<td>").append(esc(last.getVictimDbName())).append("</td>")
			  .append("<td>").append(esc(last.getObjects())).append("</td>")
			  .append("<td>").append(esc(last.getIndexes())).append("</td>")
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
			List<MySqlDeadlock> shape = shapes.get(i);
			MySqlDeadlock latest = shape.get(shape.size() - 1);
			sb.append(MySqlDeadlockTimelinePainter.toHtmlImg(latest, shape.size())).append("<br>\n");
			String lookupSql = latest.getWaitResourceSql();
			if (lookupSql != null)
				sb.append("<b>SQL to inspect deadlocked table / locks</b> (as it is now):\n<pre style='font-size:11px; margin:2px 0 0 0;'>").append(esc(lookupSql)).append("</pre>\n");
			sb.append("<br>\n");
		}
		String picLabel = "<b>Deadlock timelines</b> (the newest deadlock of the " + Math.min(shapes.size(), MAX_PICTURES) + " most common kinds)";
		w.append(createShowHideDiv("MySqlDeadlockTimelines", true, picLabel, sb.toString()));

		// 3. Each deadlock (newest first)
		sb = new StringBuilder();
		sb.append("<table class='sortable'>\n");
		sb.append("<thead><tr><th>Time</th><th>Schema</th><th>Victim</th><th>Tables / Indexes</th><th>Victim statement</th><th>Other statements</th><th>Max Active s</th><th>Log</th></tr></thead>\n<tbody>\n");
		String dbxCentralBaseUrl = DailySummaryReportAbstract.getDbxCentralPublicBaseUrl();
		int rows = 0;
		for (int i = _deadlocks.size() - 1; i >= 0 && rows < MAX_DETAIL_ROWS; i--, rows++)
		{
			MySqlDeadlock d = _deadlocks.get(i);
			MyProcess v = d.getVictim();
			String logText  = d.toLogText();
			String fileName = "mysql_deadlock_" + String.valueOf(d.eventTime).replaceAll("[^0-9]", "") + ".log";
			String linkId   = "dsr-mysql-deadlock-log-" + rows;
			String logLink  = "<a id='" + linkId + "' download='" + fileName + "' href='data:text/plain;base64,"
					+ Base64.getEncoder().encodeToString(logText.getBytes(StandardCharsets.UTF_8)) + "'>.log</a>";

			if (StringUtil.hasValue(dbxCentralBaseUrl))
			{
				logLink += "<br><a href='javascript:void(0)' class='dsr-link' data-kind='deadlock' data-path='" + esc(dbxCentralBaseUrl + "/deadlock/mysql") + "'"
						+ " data-xdl-id='" + linkId + "' data-event-time='" + (d.eventTime == null ? "" : d.eventTime) + "' onclick='dsrOpenLink(this); return false;'"
						+ " title='Opens the deadlock in the DbxCentral MySQL Deadlock Viewer (interactive timeline picture, step-by-step Play, lookup SQL).'>view</a>";
			}

			String tblIdx = StringUtil.nullToValue(d.getObjects(), "") + (StringUtil.hasValue(d.getIndexes()) ? " [" + d.getIndexes() + "]" : "");

			sb.append("<tr>")
			  .append("<td>").append(d.eventTime).append("</td>")
			  .append("<td>").append(esc(d.getVictimDbName())).append("</td>")
			  .append("<td>").append(v == null ? "" : "thread " + v.threadId + " " + esc(StringUtil.nullToValue(v.userName, "")) + (StringUtil.hasValue(v.host) ? "@" + esc(v.host) : "")).append("</td>")
			  .append("<td>").append(esc(tblIdx)).append("</td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(v == null ? "" : v.statement, 1000, true, null))).append("</pre></td>")
			  .append("<td><pre class='dbx-sql-text-cell'>").append(esc(StringUtil.truncate(d.getOtherStatements(), 1000, true, null))).append("</pre></td>")
			  .append("<td align='right'>").append(d.getMaxActiveSec()).append("</td>")
			  .append("<td>").append(logLink).append("</td>")
			  .append("</tr>\n");
		}
		sb.append("</tbody></table>\n");
		String label = "<b>Each deadlock</b> (newest first" + (_deadlocks.size() > MAX_DETAIL_ROWS ? ", the latest " + MAX_DETAIL_ROWS + " of " + _deadlocks.size() : ", " + _deadlocks.size() + " rows") + "). Save the .log link or click 'view' to open it in DbxCentral.";
		w.append(msOutlookAlternateText(createShowHideDiv("MySqlDeadlockDetails", false, label, sb.toString()), "MySqlDeadlockDetails", null));
	}

	int                 getDeadlockSummaryPeriodCount() { return _deadlockSummaryPeriodCount; }
	List<MySqlDeadlock> getParsedDeadlocks()            { return _deadlocks; }
}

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
package com.dbxtune.pcs.report.content.sqlserver;

import java.io.IOException;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.cm.sqlserver.CmChattyStatements;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.DictCompression;
import com.dbxtune.pcs.PersistWriterBase;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

/**
 * "Literal SQL / Non-parameterized Statements": one row per <code>dbname + query_hash</code> for the whole report period.
 * <p>
 * Two sources, both already recorded:
 * <ul>
 *   <li><code>CmChattyStatements_abs</code>: per sample and query_hash, the number of plans (<code>PlanCount</code>), executions, CPU and reads (top rows per sample only)</li>
 *   <li>The alarm history: <code>AlarmEventLiteralSql</code> raises (extraInfo = <code>dbname/query_hash</code>, data = plans created since the previous sample)</li>
 * </ul>
 * A known design finding (fix it in the application), so the Issue Level is always NONE: it never flags the report.
 */
public class SqlServerLiteralSql
extends SqlServerAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(level = Level.PUBLIC, desc = "Literal SQL section (SQL Server): list a query_hash when it had at least this many plans in one sample (or a LiteralSql alarm).")
	public static final String PROPKEY_minPlanCount = "DailySummaryReport.SqlServerLiteralSql.minPlanCount";
	public static final int    DEFAULT_minPlanCount = 10;

	private ResultSetTableModel _shortRstm;
	private boolean _hasCmTable    = false;
	private boolean _hasAlarmTable = false;
	private int     _alarmOnlyRows = 0;

	public SqlServerLiteralSql(DailySummaryReportAbstract reportingInstance)
	{
		super(reportingInstance);
	}

	@Override public boolean hasMinimalMessageText() { return false; }
	@Override public boolean hasShortMessageText()   { return false; }
	@Override public int     getTopRowsDefault()     { return 50; }

	@Override
	public String getSubject()
	{
		return "Literal SQL / Non-parameterized Statements (origin: CmChattyStatements, AlarmEventLiteralSql)";
	}

	@Override
	public IssueLevel getIssueLevel()
	{
		// An overview of known design findings: never flags the report (the LiteralSql alarms themselves are in the Alarm History)
		return IssueLevel.NONE;
	}

	@Override
	public String[] getMandatoryTables()
	{
		return null; // each source is checked in create(): CM table and/or alarm history
	}

	@Override
	public Map<String, String> getKeyFacts()
	{
		int cnt = _shortRstm == null ? 0 : _shortRstm.getRowCount();
		return Map.of("Literal SQL", "<b>" + cnt + "</b> query_hash");
	}

	@Override
	public String getLlmDigest()
	{
		// No SQL text: numbers and names only
		return llmDigestRows(_shortRstm, 25, "dbname", "query_hash", "PlanCount__max", "ExecCount", "WorkerMs", "AlarmSamples", "AlarmAction");
	}

	@Override
	public void writeMessageText(Writer sb, MessageType messageType)
	throws IOException
	{
		int minPlanCount = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_minPlanCount, DEFAULT_minPlanCount);

		if ( ! _hasCmTable && ! _hasAlarmTable )
		{
			sb.append("No data: neither 'CmChattyStatements_abs' nor the alarm history is in this recording. <br>\n");
			return;
		}
		if (_shortRstm == null || _shortRstm.getRowCount() == 0)
		{
			sb.append("No statement with " + minPlanCount + " or more plans per query_hash in one sample, and no LiteralSql alarms. <br>\n");
			if ( ! _hasCmTable )
				sb.append("Note: 'CmChattyStatements_abs' is not in this recording, only the LiteralSql alarms were checked. <br>\n");
			return;
		}

		sb.append(getSectionDescriptionHtml(_shortRstm, true));

		// Totals: query_hash, databases, executions, alarms
		Map<String, Integer> perDb = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		long execCount   = 0;
		int  withAlarm   = 0;
		int  accepted    = 0;
		for (int r = 0; r < _shortRstm.getRowCount(); r++)
		{
			perDb.merge(_shortRstm.getValueAsString(r, "dbname", false, "?"), 1, Integer::sum);
			execCount += _shortRstm.getValueAsLong(r, "ExecCount", false, 0L);
			if (_shortRstm.getValueAsInteger(r, "AlarmSamples", false, 0) > 0)
				withAlarm++;
			if (AlarmEvent.Action.ACCEPTED.name().equalsIgnoreCase(_shortRstm.getValueAsString(r, "AlarmAction", false, "")))
				accepted++;
		}
		sb.append("<b>" + _shortRstm.getRowCount() + " query_hash</b> in " + perDb.size() + " database(s), "
				+ String.format("%,d", execCount) + " executions, "
				+ withAlarm + " with LiteralSql alarms" + (accepted > 0 ? " (" + accepted + " ACCEPTED)" : "")
				+ ". Per database: ");
		StringBuilder dbList = new StringBuilder();
		for (Map.Entry<String, Integer> e : perDb.entrySet())
			dbList.append(dbList.length() == 0 ? "" : ", ").append("<code>").append(e.getKey()).append("</code> ").append(e.getValue());
		sb.append(dbList).append("<br>\n");

		sb.append("Listed: at least " + minPlanCount + " plans per query_hash in one sample (property <code>" + PROPKEY_minPlanCount + "</code>), or a LiteralSql alarm. "
				+ "Row Count: " + _shortRstm.getRowCount() + " (max " + getTopRows() + ", property <code>" + getTopRowsPropertyName() + "</code>)<br>\n");
		if (_alarmOnlyRows > 0)
			sb.append(_alarmOnlyRows + " row(s) only have alarm data: the statement was not in CmChattyStatements' top list in any sample (the SQL text is the alarm's example).<br>\n");
		if ( ! _hasCmTable )
			sb.append("Note: 'CmChattyStatements_abs' is not in this recording: only the alarm columns have values.<br>\n");

		sb.append(_shortRstm.toHtmlTableString("sortable", true, true, null, new ReportEntryTableStringRenderer()
		{
			@Override
			public String cellValue(ResultSetTableModel rstm, int row, int col, String colName, Object objVal, String strVal)
			{
				if ("SqlText".equals(colName))
				{
					String text = rstm.getValueAsString(row, colName);
					if (StringUtil.isNullOrBlank(text))
						return "";
					return getFormattedSqlAsTooltipDiv(text, "Hover or Click to see formatted SQL Text...", DbUtils.DB_PROD_NAME_MSSQL, 120); // the start of the SQL, the full SQL as tooltip + popup
				}
				return strVal;
			}
		}));

		sb.append("<br>\n");
		sb.append("<b>How to fix literal SQL:</b> \n");
		sb.append("<ul>\n");
		sb.append("  <li>In the application: use parameters (prepared statements, <code>sp_executesql</code>, the ORM's parameters) instead of values in the SQL text. One plan is then reused.</li>\n");
		sb.append("  <li>Per database: <code>ALTER DATABASE [db] SET PARAMETERIZATION FORCED</code> lets SQL Server replace the literals. "
				+ "Trade-offs: one plan for all values (bad for skewed data), and not every statement can be parameterized. Test it first.</li>\n");
		sb.append("  <li>Server: <code>optimize for ad hoc workloads</code> stores only a small stub for single-use plans. It saves plan cache memory, but the compilations stay.</li>\n");
		sb.append("</ul>\n");
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		int minPlanCount = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_minPlanCount, DEFAULT_minPlanCount);
		String cmTabName = CmChattyStatements.CM_NAME + "_abs";
		String schemaName = getReportingInstance().getDbmsSchemaName();

		_hasCmTable    = DbUtils.checkIfTableExistsNoThrow(conn, null, schemaName, cmTabName);
		_hasAlarmTable = DbUtils.checkIfTableExistsNoThrow(conn, null, schemaName, PersistWriterBase.getTableName(null, null, PersistWriterBase.ALARM_HISTORY, null, false));

		//----------------------------------------------
		// LiteralSql alarms: per "dbname/query_hash" (the alarm's extraInfo)
		//----------------------------------------------
		Map<String, AlarmSum> alarms = new LinkedHashMap<>();
		if (_hasAlarmTable)
		{
			String alarmTab = PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.ALARM_HISTORY, null, true);
			boolean hasAlarmAction = executeQuery(conn, "select * from " + alarmTab + " where 1 = 2", true, "metadata").hasColumnNoCase("alarmAction"); // not in older recordings

			// RAISE and RE-RAISE: an alarm that stays active (literal SQL all day) is RAISEd once, then RE-RAISEd every sample with that sample's plan count
			String sql = "select [action], [extraInfo], [eventTime], [data], [description], " + (hasAlarmAction ? "[alarmAction]" : "cast(null as varchar(10))") + " as [alarmAction] \n"
					+ "from " + alarmTab + " \n"
					+ "where [action] in ('RAISE', 'RE-RAISE') \n"
					+ "  and [alarmClass] in ('LiteralSql', 'AlarmEventLiteralSql') \n" // stored abbreviated (AlarmEvent.getAlarmClassAbriviated())
					+ getReportPeriodSqlWhere("eventTime")
					+ "order by [eventTime] \n";
			ResultSetTableModel rstm = executeQuery(conn, sql, true, "LiteralSql Alarms");
			for (int r = 0; rstm != null && r < rstm.getRowCount(); r++)
			{
				String extraInfo = rstm.getValueAsString(r, "extraInfo", false, "");
				AlarmSum a = alarms.computeIfAbsent(extraInfo.toUpperCase(), k -> new AlarmSum());
				Timestamp ts = rstm.getValueAsTimestamp(r, "eventTime");
				if (a.first == null) a.first = ts;
				a.last = ts;
				a.extraInfo = extraInfo;
				a.samples++;
				if ("RAISE".equals(rstm.getValueAsString(r, "action", false, "")))
					a.raises++;
				a.plansCreated += StringUtil.parseLong(rstm.getValueAsString(r, "data", false, ""), 0L);
				a.action = rstm.getValueAsString(r, "alarmAction", false, a.action); // the last one (the action can change during the day)

				// "... Example: <sql>" (cut in the middle to fit the description)
				String desc = rstm.getValueAsString(r, "description", false, "");
				int pos = desc.indexOf("Example: ");
				if (pos >= 0)
					a.exampleSql = desc.substring(pos + "Example: ".length());
			}
		}

		//----------------------------------------------
		// CmChattyStatements: per dbname + query_hash, kept if many plans in one sample, or if it has an alarm
		//----------------------------------------------
		String alarmCols = ""
				+ "    ,cast(null as int)                                                           as [AlarmRaises] \n"
				+ "    ,cast(null as int)                                                           as [AlarmSamples] \n"
				+ "    ,cast(null as bigint)                                                        as [AlarmPlansCreated] \n"
				+ "    ,cast(null as timestamp)                                                     as [AlarmFirst] \n"
				+ "    ,cast(null as timestamp)                                                     as [AlarmLast] \n"
				+ "    ,cast(null as varchar(10))                                                   as [AlarmAction] \n";
		if (_hasCmTable)
		{
			// SqlText can be Dictionary Compressed
			boolean hasDictCompCols = false;
			try {
				hasDictCompCols = DictCompression.hasCompressedColumnNames(conn, null, cmTabName);
			} catch (SQLException ex) {
				_logger.error("Problems checking for Dictionary Compressed Columns in table '" + cmTabName + "'.", ex);
			}
			String col_SqlText = hasDictCompCols ? "SqlText$dcc$" : "SqlText";

			// The alarm keys, as a literal list (few rows; the alarm stores 'dbname/query_hash')
			StringBuilder alarmKeys = new StringBuilder();
			for (String key : alarms.keySet())
				alarmKeys.append(alarmKeys.length() == 0 ? "" : ", ").append("'").append(key.replace("'", "''")).append("'");

			String sql = ""
				+ "select top " + getTopRows() + " \n"
				+ "     [dbname] \n"
				+ "    ,[query_hash] \n"
				+ "    ,max([PlanCount])                                                            as [PlanCount__max] \n"
				+ "    ,cast(avg([PlanCount] * 1.0) as numeric(12,1))                               as [PlanCount__avg] \n"
				+ "    ,sum([ExecCount])                                                            as [ExecCount] \n"
				+ "    ,cast(sum([WorkerMs]) as numeric(16,1))                                      as [WorkerMs] \n"
				+ "    ,cast(sum([WorkerMs]) * 1000.0 / nullif(sum([ExecCount]), 0) as numeric(14,1)) as [AvgWorkerUs] \n"
				+ "    ,sum([LogicalReads])                                                         as [LogicalReads] \n"
				+ "    ,count(*)                                                                    as [SampleCount] \n"
				+ "    ,min([SessionSampleTime])                                                    as [FirstSeen] \n"
				+ "    ,max([SessionSampleTime])                                                    as [LastSeen] \n"
				+ alarmCols
				+ "    ,max([" + col_SqlText + "])                                                  as [SqlText] \n"
				+ "from [" + cmTabName + "] \n"
				+ "where 1 = 1 \n"
				+ getReportPeriodSqlWhere()
				+ "group by [dbname], [query_hash] \n"
				+ "having max([PlanCount]) >= " + minPlanCount + " \n"
				+ (alarmKeys.length() == 0 ? "" : "    or upper([dbname] || '/' || [query_hash]) in (" + alarmKeys + ") \n")
				+ "order by max([PlanCount]) desc, sum([ExecCount]) desc \n"
				;

			_shortRstm = executeQuery(conn, sql, false, "LiteralSql");
			if (_shortRstm != null && hasDictCompCols)
				updateDictionaryCompressedColumn(_shortRstm, conn, null, CmChattyStatements.CM_NAME, "SqlText", null);
		}
		else
		{
			// Only the alarms: the same columns, no rows (the alarm rows are added below)
			String sql = "select cast(null as varchar(128)) as [dbname], cast(null as varchar(128)) as [query_hash] \n"
				+ "    ,cast(null as int) as [PlanCount__max], cast(null as numeric(12,1)) as [PlanCount__avg], cast(null as bigint) as [ExecCount] \n"
				+ "    ,cast(null as numeric(16,1)) as [WorkerMs], cast(null as numeric(14,1)) as [AvgWorkerUs], cast(null as bigint) as [LogicalReads] \n"
				+ "    ,cast(null as int) as [SampleCount], cast(null as timestamp) as [FirstSeen], cast(null as timestamp) as [LastSeen] \n"
				+ alarmCols
				+ "    ,cast(null as varchar(4000)) as [SqlText] \n"
				+ "where 1 = 2 \n";
			_shortRstm = executeQuery(conn, sql, false, "LiteralSql");
		}
		if (_shortRstm == null)
		{
			_shortRstm = ResultSetTableModel.createEmpty("LiteralSql");
			return;
		}

		//----------------------------------------------
		// Alarm columns on the CM rows, then the alarm-only rows
		//----------------------------------------------
		int pos_AlarmRaises       = _shortRstm.findColumn("AlarmRaises");
		int pos_AlarmSamples      = _shortRstm.findColumn("AlarmSamples");
		int pos_AlarmPlansCreated = _shortRstm.findColumn("AlarmPlansCreated");
		int pos_AlarmFirst        = _shortRstm.findColumn("AlarmFirst");
		int pos_AlarmLast         = _shortRstm.findColumn("AlarmLast");
		int pos_AlarmAction       = _shortRstm.findColumn("AlarmAction");
		Map<String, AlarmSum> alarmOnly = new LinkedHashMap<>(alarms);
		for (int r = 0; r < _shortRstm.getRowCount(); r++)
		{
			String key = (_shortRstm.getValueAsString(r, "dbname", false, "") + "/" + _shortRstm.getValueAsString(r, "query_hash", false, "")).toUpperCase();
			AlarmSum a = alarmOnly.remove(key);
			if (a == null)
				continue;
			_shortRstm.setValueAtWithOverride(a.raises      , r, pos_AlarmRaises);
			_shortRstm.setValueAtWithOverride(a.samples     , r, pos_AlarmSamples);
			_shortRstm.setValueAtWithOverride(a.plansCreated, r, pos_AlarmPlansCreated);
			_shortRstm.setValueAtWithOverride(a.first       , r, pos_AlarmFirst);
			_shortRstm.setValueAtWithOverride(a.last        , r, pos_AlarmLast);
			_shortRstm.setValueAtWithOverride(a.action      , r, pos_AlarmAction);
		}

		_alarmOnlyRows = 0;
		for (Map.Entry<String, AlarmSum> e : alarmOnly.entrySet())
		{
			if (_shortRstm.getRowCount() >= getTopRows())
				break;
			AlarmSum a   = e.getValue();
			String   key = a.extraInfo; // dbname/0xHASH, as stored in the alarm (cut at 80 chars)
			int      sep = key.lastIndexOf('/');

			ArrayList<Object> row = new ArrayList<>();
			for (int c = 0; c < _shortRstm.getColumnCount(); c++)
				row.add(null);
			row.set(_shortRstm.findColumn("dbname")    , sep < 0 ? key : key.substring(0, sep));
			row.set(_shortRstm.findColumn("query_hash"), sep < 0 ? ""  : key.substring(sep + 1));
			row.set(_shortRstm.findColumn("SqlText")   , a.exampleSql);
			row.set(pos_AlarmRaises      , a.raises);
			row.set(pos_AlarmSamples     , a.samples);
			row.set(pos_AlarmPlansCreated, a.plansCreated);
			row.set(pos_AlarmFirst       , a.first);
			row.set(pos_AlarmLast        , a.last);
			row.set(pos_AlarmAction      , a.action);
			_shortRstm.addRow(row);
			_alarmOnlyRows++;
		}

		setSectionDescription(_shortRstm);
	}

	/** LiteralSql alarms for one dbname/query_hash */
	private static class AlarmSum
	{
		String    extraInfo; // dbname/query_hash, as stored
		int       raises;    // RAISE
		int       samples;   // RAISE + RE-RAISE: samples with the alarm active
		long      plansCreated;
		Timestamp first;
		Timestamp last;
		String    action;
		String    exampleSql;
	}

	private void setSectionDescription(ResultSetTableModel rstm)
	{
		if (rstm == null)
			return;

		rstm.setDescription(
				"<b>Literal SQL</b>: the same statement sent with different values in the SQL text (no parameters). " +
				"SQL Server compiles and caches a new plan for every variant: compilations (CPU) and plan cache memory go up, and the cache holds fewer reusable plans. <br>" +
				"All variants have the same <code>query_hash</code>: one row per database and query_hash for the whole report period, the most plans first. <br>" +
				"An overview of a known design finding: this section never flags the report (the LiteralSql alarms are also in the Alarm History). <br>" +
				"<br>" +
				"SQL Source table is 'sys.dm_exec_query_stats' (grouped by query_hash in CmChattyStatements, top rows per sample only). <br>" +
				"PCS Source table is 'CmChattyStatements_abs' and the alarm history ('AlarmEventLiteralSql'). (PCS = Persistent Counter Store) <br>" +
				"");

		rstm.setColumnDescription("query_hash"        , "All variants of the statement (different literals) have the same query_hash.");
		rstm.setColumnDescription("PlanCount__max"    , "Highest number of plans with this query_hash that were executed in one sample. Many plans = literal SQL.");
		rstm.setColumnDescription("PlanCount__avg"    , "Average number of plans per sample (in the samples where the statement was in the top list).");
		rstm.setColumnDescription("ExecCount"         , "Executions during the report period (in the samples where this statement was in the top list).");
		rstm.setColumnDescription("WorkerMs"          , "CPU (worker time) in milliseconds during the report period.");
		rstm.setColumnDescription("AvgWorkerUs"       , "Average CPU per execution in microseconds.");
		rstm.setColumnDescription("LogicalReads"      , "Logical reads during the report period.");
		rstm.setColumnDescription("SampleCount"       , "Number of samples where this statement was in CmChattyStatements' top list.");
		rstm.setColumnDescription("AlarmRaises"       , "Number of 'AlarmEventLiteralSql' RAISEs for this database and query_hash (an alarm that stays active is raised once).");
		rstm.setColumnDescription("AlarmSamples"      , "Number of samples with the LiteralSql alarm active (RAISE + RE-RAISE).");
		rstm.setColumnDescription("AlarmPlansCreated" , "Sum of the plans created between two samples, from the alarms (RAISE + RE-RAISE: only while the alarm was active).");
		rstm.setColumnDescription("AlarmFirst"        , "First LiteralSql alarm raise.");
		rstm.setColumnDescription("AlarmLast"         , "Last LiteralSql alarm raise.");
		rstm.setColumnDescription("AlarmAction"       , "The alarm's action (property 'AlarmEventLiteralSql.action'): ALARM, REPORT or ACCEPTED. The last one in the period.");
		rstm.setColumnDescription("SqlText"           , "One of the statements (the alarm's example for rows that only have alarm data).");
	}
}

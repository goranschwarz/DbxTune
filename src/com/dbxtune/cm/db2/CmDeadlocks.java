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
package com.dbxtune.cm.db2;

import java.lang.invoke.MethodHandles;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.naming.NameNotFoundException;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.h2.tools.SimpleResultSet;

import com.dbxtune.ICounterController;
import com.dbxtune.IGuiController;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.AlarmEventDeadlock;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.CountersModelAppend;
import com.dbxtune.cm.NoValidRowsInSample;
import com.dbxtune.cm.db2.Db2Deadlock.Db2Participant;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.gui.TabularCntrPanel;
import com.dbxtune.gui.TabularCntrPanelAppend;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;

/**
 * IBM Db2 (LUW) deadlocks, one row per deadlock, read from an active <code>FOR LOCKING WRITE TO UNFORMATTED EVENT TABLE</code>
 * event monitor via <code>EVMON_FORMAT_UE_TO_XML</code>:
 * <ul>
 *   <li>Strictly read-only: discovers any active locking UE table in <code>SYSCAT.EVENTMONITORS</code> / <code>SYSCAT.EVENTTABLES</code>
 *       at connect time; if none exists, disables cleanly with optional DBA setup instructions.</li>
 *   <li>Counter-gated on {@link CmSummary}'s <code>DEADLOCKS</code> delta and bookmarks <code>EVENT_TIMESTAMP</code>.</li>
 *   <li>Raises {@link AlarmEventDeadlock} (INFO) enriched with {@link Db2DeadlockTimelinePainter} PNG + index lookup SQL.</li>
 * </ul>
 */
public class CmDeadlocks
extends CountersModelAppend
{
	private static final Logger  _logger          = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmDeadlocks.class.getSimpleName();
	public static final String   SHORT_NAME       = "Deadlocks";
	public static final String   HTML_DESC        =
		"<html>" +
		"<p>IBM Db2 deadlocks (<code>SQL0911N</code> rc=2), one row per deadlock (from an active <code>FOR LOCKING</code> unformatted event table via <code>EVMON_FORMAT_UE_TO_XML</code>).</p>" +
		"<p>Only read when <code>CmSummary.DEADLOCKS</code> increases.</p>" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_SERVER;
	public static final String   GUI_ICON_FILE    = "images/CmDeadlock.png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {"EVMON_FORMAT_UE_TO_XML"};
	public static final String[] NEED_ROLES       = new String[] {};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final boolean  IS_SYSTEM_CM          = true;
	public static final int      DEFAULT_POSTPONE_TIME = 0;
	public static final int      DEFAULT_QUERY_TIMEOUT = 15;

	@Override public int  getDefaultPostponeTime() { return DEFAULT_POSTPONE_TIME; }
	@Override public int  getDefaultQueryTimeout() { return DEFAULT_QUERY_TIMEOUT; }
	@Override public Type getTemplateLevel()       { return Type.SMALL; }

	public static CountersModel create(ICounterController counterController, IGuiController guiController)
	{
		if (guiController != null && guiController.hasGUI())
			guiController.splashWindowProgress("Loading: Counter Model '" + CM_NAME + "'");

		return new CmDeadlocks(counterController, guiController);
	}

	public CmDeadlocks(ICounterController counterController, IGuiController guiController)
	{
		super(counterController, guiController, CM_NAME, GROUP_NAME, null, MON_TABLES, NEED_ROLES, NEED_CONFIG, NEED_SRV_VERSION, NEED_CE_VERSION, IS_SYSTEM_CM);

		setDisplayName(SHORT_NAME);
		setDescription(HTML_DESC);
		setIconFile(GUI_ICON_FILE);

		setCounterController(counterController);
		setGuiController(guiController);

		CounterSetTemplates.register(this);
	}

	//------------------------------------------------------------
	// Settings & Alarm Configuration
	//------------------------------------------------------------
	private static final String  PROP_PREFIX                      = CM_NAME;

	public static final String   PROPKEY_sample_firstReadMinutes   = PROP_PREFIX + ".sample.firstReadMinutes";
	public static final int      DEFAULT_sample_firstReadMinutes   = 15;

	public static final String   PROPKEY_sample_pendingReadSeconds = PROP_PREFIX + ".sample.pendingReadSeconds";
	public static final int      DEFAULT_sample_pendingReadSeconds = 120;

	public static final String   PROPKEY_alarm_Deadlocks           = PROP_PREFIX + ".alarm.system.on.Deadlocks";
	public static final boolean  DEFAULT_alarm_Deadlocks           = true;

	@Override
	protected void registerDefaultValues()
	{
		super.registerDefaultValues();
		Configuration.registerDefaultValue(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes);
		Configuration.registerDefaultValue(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds);
		Configuration.registerDefaultValue(PROPKEY_alarm_Deadlocks,           DEFAULT_alarm_Deadlocks);
	}

	@Override
	public List<CmSettingsHelper> getLocalSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		list.add(new CmSettingsHelper("First Read Minutes",         PROPKEY_sample_firstReadMinutes,   Integer.class, conf.getIntProperty(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes),   DEFAULT_sample_firstReadMinutes,   "On first connect, keep deadlock events from the last ## minutes."));
		list.add(new CmSettingsHelper("Read Seconds After Counter", PROPKEY_sample_pendingReadSeconds, Integer.class, conf.getIntProperty(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds), DEFAULT_sample_pendingReadSeconds, "Poll the locking UE table for ## seconds after CmSummary.DEADLOCKS increases."));
		return list;
	}

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		list.add(new CmSettingsHelper("Deadlocks", CmSettingsHelper.Type.IS_ALARM_SWITCH, PROPKEY_alarm_Deadlocks, Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_Deadlocks, DEFAULT_alarm_Deadlocks), DEFAULT_alarm_Deadlocks, "When new deadlocks are read from the FOR LOCKING event monitor, send 'AlarmEventDeadlock' with timeline image."));
		return list;
	}

	@Override
	protected TabularCntrPanel createGui()
	{
		TabularCntrPanelAppend panel = new TabularCntrPanelAppend(this);
		panel.addDeadlockClickColumn("DeadlockEventXml", "db2"); // double-click: the browser deadlock viewer (the GUI's local web server)
		return panel;
	}

	//------------------------------------------------------------
	// Read-only Event Monitor Discovery
	//------------------------------------------------------------
	private String _evmonName = null;
	private String _ueSchema  = null;
	private String _ueTable   = null;

	@Override
	public boolean checkDependsOnOther(DbxConnection conn)
	{
		_evmonName = null;
		_ueSchema  = null;
		_ueTable   = null;

		String findSql = ""
				+ "select rtrim(m.EVMONNAME), rtrim(t.TABSCHEMA), rtrim(t.TABNAME), EVENT_MON_STATE(m.EVMONNAME) "
				+ "from SYSCAT.EVENTMONITORS m "
				+ "join SYSCAT.EVENTS e on e.EVMONNAME = m.EVMONNAME and e.TYPE = 'LOCKING' "
				+ "join SYSCAT.EVENTTABLES t on t.EVMONNAME = m.EVMONNAME "
				+ "where m.TARGET_TYPE = 'U' "
				+ "order by EVENT_MON_STATE(m.EVMONNAME) desc";

		String foundInactiveName = null;
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(findSql))
		{
			while (rs.next())
			{
				String evName = rs.getString(1);
				String sch    = rs.getString(2);
				String tab    = rs.getString(3);
				int    state  = rs.getInt(4);
				if (state == 1)
				{
					_evmonName = evName;
					_ueSchema  = sch;
					_ueTable   = tab;
					break;
				}
				if (foundInactiveName == null)
					foundInactiveName = evName;
			}
		}
		catch (SQLException ex)
		{
			return Db2CmUtils.disable(this,
					"Cannot query SYSCAT.EVENTMONITORS to locate a FOR LOCKING event monitor (" + ex.getMessage() + ").",
					"GRANT SELECT ON SYSCAT.EVENTMONITORS, SYSCAT.EVENTS, SYSCAT.EVENTTABLES TO ROLE " + Db2CmUtils.MONITOR_ROLE + ";");
		}

		if (_ueTable == null)
		{
			if (foundInactiveName != null)
			{
				return Db2CmUtils.disable(this,
						"Found FOR LOCKING unformatted event monitor '" + foundInactiveName + "', but its state is 0 (inactive).",
						"SET EVENT MONITOR " + foundInactiveName + " STATE 1; UPDATE DB CFG USING MON_DEADLOCK WITHOUT_HIST;");
			}
			return Db2CmUtils.disable(this,
					"No active 'FOR LOCKING WRITE TO UNFORMATTED EVENT TABLE' event monitor exists in this Db2 database.",
					"CREATE EVENT MONITOR DBXTUNE_LOCKING FOR LOCKING WRITE TO UNFORMATTED EVENT TABLE; SET EVENT MONITOR DBXTUNE_LOCKING STATE 1; UPDATE DB CFG USING MON_DEADLOCK WITHOUT_HIST;");
		}

		String fullUeTable = "\"" + _ueSchema + "\".\"" + _ueTable + "\"";
		if (!DbUtils.checkIfTableIsSelectable(conn, fullUeTable))
		{
			return Db2CmUtils.disable(this,
					"The login cannot read locking event table " + _ueSchema + "." + _ueTable + " (event monitor '" + _evmonName + "').",
					"GRANT SELECT ON TABLE " + fullUeTable + " TO ROLE " + Db2CmUtils.MONITOR_ROLE + "; GRANT EXECUTE ON FUNCTION SYSPROC.EVMON_FORMAT_UE_TO_XML TO ROLE " + Db2CmUtils.MONITOR_ROLE + ";");
		}
		return true;
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addTable(CM_NAME, HTML_DESC);
			mtd.addColumn(CM_NAME, "EventTime",        "<html>When the Db2 deadlock was detected.</html>");
			mtd.addColumn(CM_NAME, "DeadlockId",       "<html>Unique identifier of the deadlock event.</html>");
			mtd.addColumn(CM_NAME, "Member",           "<html>Db2 member where the deadlock was detected.</html>");
			mtd.addColumn(CM_NAME, "ProcessCount",     "<html>Number of applications participating in the deadlock.</html>");
			mtd.addColumn(CM_NAME, "VictimApplHandle", "<html>Application handle rolled back with SQL0911N reason code 2.</html>");
			mtd.addColumn(CM_NAME, "VictimAuthId",     "<html>Authorization ID (user) of the victim application.</html>");
			mtd.addColumn(CM_NAME, "VictimApplName",   "<html>Application name of the victim.</html>");
			mtd.addColumn(CM_NAME, "VictimHost",       "<html>Client hostname of the victim.</html>");
			mtd.addColumn(CM_NAME, "VictimStatement",  "<html>SQL statement of the victim application.</html>");
			mtd.addColumn(CM_NAME, "OtherHandles",     "<html>Application handles of the other applications in the deadlock.</html>");
			mtd.addColumn(CM_NAME, "OtherStatements",  "<html>SQL statements of the other applications.</html>");
			mtd.addColumn(CM_NAME, "Objects",          "<html>Tables involved in the deadlock.</html>");
			mtd.addColumn(CM_NAME, "LockModes",        "<html>Requested lock types and modes (e.g. <code>ROW:X</code>).</html>");
			mtd.addColumn(CM_NAME, "MaxWaitTimeMs",    "<html>Longest lock wait time (ms) among participants.</html>");
			mtd.addColumn(CM_NAME, "ShapeKey",         "<html>Grouping hash for deadlocks sharing the same tables, lock modes, and SQL.</html>");
			mtd.addColumn(CM_NAME, "DeadlockEventXml", "<html>Formatted XML report from <code>EVMON_FORMAT_UE_TO_XML</code> (rendered interactively in DbxCentral Row Detail).<br><i>Double-click to open it in the browser deadlock viewer.</i></html>");
		}
		catch (NameNotFoundException ignore)
		{
		}
	}

	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		return "-- reads DEADLOCK events from active FOR LOCKING UE table via EVMON_FORMAT_UE_TO_XML";
	}

	@Override
	public CounterSample createCounterSample(String name, boolean negativeDiffCountersToZero, String[] diffColumns, CounterSample prevSample)
	{
		return new CounterSamplePrivate(name, negativeDiffCountersToZero, diffColumns, prevSample);
	}

	private static class CounterSamplePrivate
	extends CounterSample
	{
		private static final long serialVersionUID = 1L;

		public CounterSamplePrivate(String name, boolean negativeDiffCountersToZero, String[] diffColumns, CounterSample prevSample)
		{
			super(name, negativeDiffCountersToZero, diffColumns, prevSample);
		}

		@Override
		public boolean getSample(CountersModel cm, DbxConnection conn, String sql, List<String> pkList)
		throws SQLException, NoValidRowsInSample
		{
			updateSampleTime(conn, cm);
			_rows = new ArrayList<>();

			ResultSet rs = ((CmDeadlocks) cm).createResultSet(conn);
			ResultSetMetaData originRsmd = rs.getMetaData();
			if (!cm.hasResultSetMetaData())
				cm.setResultSetMetaData(cm.createResultSetMetaData(originRsmd));

			if (readResultset(cm, rs, cm.getResultSetMetaData(), originRsmd, pkList, 0))
				rs.close();

			return true;
		}
	}

	//------------------------------------------------------------
	// Sampling State
	//------------------------------------------------------------
	private static final int      RECENT_IDS_MAX       = 2000;
	private String                _lastEventTsStr      = null;
	private long                  _lastCounterMoveTime = 0L;
	private final Set<String>     _seenIds             = new LinkedHashSet<>();
	private List<Db2Deadlock>     _lastSampleDeadlocks = new ArrayList<>();

	@Override
	public void close()
	{
		_lastEventTsStr      = null;
		_lastCounterMoveTime = 0L;
		_seenIds.clear();
		_lastSampleDeadlocks.clear();
		super.close();
	}

	private ResultSet createResultSet(DbxConnection conn)
	throws SQLException
	{
		_lastSampleDeadlocks = new ArrayList<>();
		SimpleResultSet srs = createEmptyResultSet();
		if (_ueSchema == null || _ueTable == null)
			return srs;

		Configuration conf = Configuration.getCombinedConfiguration();
		int firstReadMinutes   = conf.getIntProperty(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes);
		int pendingReadSeconds = conf.getIntProperty(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds);

		CountersModel cmSummary = getCounterController() == null ? null : getCounterController().getCmByName(CmSummary.CM_NAME);
		if (cmSummary != null && cmSummary.hasDiffData() && cmSummary.getDiffValueAsInteger(0, "DEADLOCKS", false, 0) > 0)
			_lastCounterMoveTime = System.currentTimeMillis();

		String fullUeTable = "\"" + _ueSchema + "\".\"" + _ueTable + "\"";
		String whereTime;
		if (_lastEventTsStr == null)
		{
			// Seed bookmark with latest timestamp in UE table if older than firstReadMinutes
			_lastEventTsStr = queryMaxUeTimestampStr(conn, fullUeTable);
			if (firstReadMinutes <= 0)
				return srs;
			whereTime = "EVENT_TIMESTAMP >= CURRENT TIMESTAMP - " + firstReadMinutes + " MINUTES";
		}
		else
		{
			if (_lastCounterMoveTime == 0L || (System.currentTimeMillis() - _lastCounterMoveTime) > pendingReadSeconds * 1000L)
				return srs;
			whereTime = "EVENT_TIMESTAMP > TIMESTAMP('" + _lastEventTsStr + "')";
		}

		String sql = ""
				+ "select VARCHAR_FORMAT(x.EVENT_TIMESTAMP, 'YYYY-MM-DD-HH24.MI.SS.FF6'), x.EVENT_TIMESTAMP, XMLSERIALIZE(x.XMLREPORT AS CLOB(2M)) "
				+ "from table(EVMON_FORMAT_UE_TO_XML(NULL, FOR EACH ROW OF ("
				+ "    select * from " + fullUeTable
				+ "    where EVENT_TYPE = 'DEADLOCK' and " + whereTime
				+ "    order by EVENT_TIMESTAMP"
				+ "))) as x";

		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			stmnt.setQueryTimeout(getQueryTimeout());
			while (rs.next())
			{
				String    tsStr = rs.getString(1);
				Timestamp ts    = rs.getTimestamp(2);
				String    xml   = rs.getString(3);
				if (StringUtil.hasValue(tsStr))
					_lastEventTsStr = tsStr;
				if (StringUtil.isNullOrBlank(xml))
					continue;

				for (Db2Deadlock d : Db2Deadlock.parseText(xml, ts))
				{
					String id = d.getDeadlockId();
					if (!_seenIds.add(id))
						continue;
					while (_seenIds.size() > RECENT_IDS_MAX)
						_seenIds.remove(_seenIds.iterator().next());

					_lastSampleDeadlocks.add(d);
					Db2Participant v = d.getVictim();
					srs.addRow(
						d.eventTime,
						id,
						d.member,
						d.processes.size(),
						v == null ? null : v.applHandle,
						v == null ? null : v.authId,
						v == null ? null : v.applName,
						v == null ? null : v.clientHost,
						v == null ? null : StringUtil.truncate(v.statement, 4000, false, null),
						d.getOtherHandles(),
						StringUtil.truncate(d.getOtherStatements(), 8000, false, null),
						d.getObjects(),
						d.getLockModes(),
						d.getMaxWaitTimeMs(),
						d.getShapeKey(),
						d.toReportText()
					);
				}
			}
		}

		return srs;
	}

	private static String queryMaxUeTimestampStr(DbxConnection conn, String fullUeTable)
	{
		String sql = "select VARCHAR_FORMAT(coalesce(max(EVENT_TIMESTAMP), CURRENT TIMESTAMP), 'YYYY-MM-DD-HH24.MI.SS.FF6') from " + fullUeTable;
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			if (rs.next())
				return rs.getString(1);
		}
		catch (SQLException ignore)
		{
		}
		return "1970-01-01-00.00.00.000000";
	}

	private static SimpleResultSet createEmptyResultSet()
	{
		SimpleResultSet srs = new SimpleResultSet();
		srs.addColumn("EventTime",        Types.TIMESTAMP,   0, 0);
		srs.addColumn("DeadlockId",       Types.VARCHAR,   100, 0);
		srs.addColumn("Member",           Types.INTEGER,     0, 0);
		srs.addColumn("ProcessCount",     Types.INTEGER,     0, 0);
		srs.addColumn("VictimApplHandle", Types.BIGINT,      0, 0);
		srs.addColumn("VictimAuthId",     Types.VARCHAR,   128, 0);
		srs.addColumn("VictimApplName",   Types.VARCHAR,   128, 0);
		srs.addColumn("VictimHost",       Types.VARCHAR,   128, 0);
		srs.addColumn("VictimStatement",  Types.VARCHAR, Integer.MAX_VALUE, 0);
		srs.addColumn("OtherHandles",     Types.VARCHAR,   200, 0);
		srs.addColumn("OtherStatements",  Types.VARCHAR, Integer.MAX_VALUE, 0);
		srs.addColumn("Objects",          Types.VARCHAR,  1000, 0);
		srs.addColumn("LockModes",        Types.VARCHAR,   200, 0);
		srs.addColumn("MaxWaitTimeMs",    Types.BIGINT,      0, 0);
		srs.addColumn("ShapeKey",         Types.VARCHAR,    40, 0);
		srs.addColumn("DeadlockEventXml", Types.VARCHAR, Integer.MAX_VALUE, 0);
		return srs;
	}

	//------------------------------------------------------------
	// Alarm Generation
	//------------------------------------------------------------
	@Override
	public void sendAlarmRequest()
	{
		if (!AlarmHandler.hasInstance() || isFirstTimeSample())
			return;
		if (_lastSampleDeadlocks == null || _lastSampleDeadlocks.isEmpty())
			return;

		Configuration conf = Configuration.getCombinedConfiguration();
		if (!isSystemAlarmsForColumnEnabledAndInTimeRange("Deadlocks")
				|| !conf.getBooleanProperty(PROPKEY_alarm_Deadlocks, DEFAULT_alarm_Deadlocks))
			return;

		Db2Deadlock latest = _lastSampleDeadlocks.get(_lastSampleDeadlocks.size() - 1);
		Db2Participant v = latest.getVictim();
		String summary = "SQL0911N rc=2, objects=" + StringUtil.nullToValue(latest.getObjects(), "?")
				+ (v != null ? ", victimApplHandle=" + v.applHandle : "");

		StringBuilder txt = new StringBuilder();
		StringBuilder html = new StringBuilder();
		html.append("<p><b>IBM Db2 Deadlocks in sample: ").append(_lastSampleDeadlocks.size()).append("</b></p>\n");

		int shown = 0;
		for (int i = _lastSampleDeadlocks.size() - 1; i >= 0 && shown < 3; i--, shown++)
		{
			Db2Deadlock dl = _lastSampleDeadlocks.get(i);
			txt.append(dl.toReportText()).append("\n\n");
			html.append(Db2DeadlockTimelinePainter.toHtmlImg(dl, 1)).append("<br>\n");
			String lookupSql = dl.getWaitResourceSql();
			if (StringUtil.hasValue(lookupSql))
			{
				html.append("<b>SQL to inspect deadlocked table indexes</b>:\n")
				    .append("<pre style='font-size:11px; margin:2px 0 8px 0;'>")
				    .append(StringEscapeUtils.escapeHtml4(lookupSql))
				    .append("</pre>\n");
			}
		}

		AlarmEvent ae = new AlarmEventDeadlock(this, latest.getDeadlockId(), _lastSampleDeadlocks.size(), summary, latest.eventTime);
		ae.setExtendedDescription(txt.toString(), html.toString());
		ae.createAlarmOptionsMessage(this, "Deadlocks");
		AlarmHandler.getInstance().addAlarm(ae);
	}
}

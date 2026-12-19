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
package com.dbxtune.cm.mysql;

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
import com.dbxtune.cm.mysql.MySqlDeadlock.MyProcess;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.gui.TabularCntrPanel;
import com.dbxtune.gui.TabularCntrPanelAppend;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

/**
 * MySQL / MariaDB InnoDB deadlocks, one row per deadlock:
 * <ul>
 *   <li>Counter-gated on {@link CmSummary}'s <code>DEADLOCKS</code> delta (from <code>information_schema.INNODB_METRICS</code>
 *       <code>lock_deadlocks</code>) or {@link CmErrorLog} seeing <code>MY-012468</code>.</li>
 *   <li>Executes <code>SHOW ENGINE INNODB STATUS</code> (works on both MySQL and MariaDB with <code>PROCESS</code> privilege)
 *       and extracts <code>LATEST DETECTED DEADLOCK</code>, plus merges any <code>MY-012468</code>/<code>MY-012469</code>
 *       deadlocks from {@link CmErrorLog} when <code>innodb_print_all_deadlocks = ON</code>.</li>
 *   <li>Raises {@link AlarmEventDeadlock} (INFO) enriched with {@link MySqlDeadlockTimelinePainter} PNG + lookup SQL.</li>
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
		"<p>InnoDB deadlocks, one row per deadlock (from <code>SHOW ENGINE INNODB STATUS</code> and <code>performance_schema.error_log</code>).</p>" +
		"<p>Only read when the <code>lock_deadlocks</code> counter increases.</p>" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_SERVER;
	public static final String   GUI_ICON_FILE    = "images/CmDeadlock.png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {"INNODB_STATUS"};
	public static final String[] NEED_ROLES       = new String[] {"PROCESS"};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final boolean  IS_SYSTEM_CM          = true;
	public static final int      DEFAULT_POSTPONE_TIME = 0;
	public static final int      DEFAULT_QUERY_TIMEOUT = 10;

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
	public static final int      DEFAULT_sample_pendingReadSeconds = 60;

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
		list.add(new CmSettingsHelper("First Read Minutes",         PROPKEY_sample_firstReadMinutes,   Integer.class, conf.getIntProperty(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes),   DEFAULT_sample_firstReadMinutes,   "On first connect, keep LATEST DETECTED DEADLOCK if it occurred within the last ## minutes."));
		list.add(new CmSettingsHelper("Read Seconds After Counter", PROPKEY_sample_pendingReadSeconds, Integer.class, conf.getIntProperty(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds), DEFAULT_sample_pendingReadSeconds, "Read SHOW ENGINE INNODB STATUS for ## seconds after lock_deadlocks increases."));
		return list;
	}

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		list.add(new CmSettingsHelper("Deadlocks", CmSettingsHelper.Type.IS_ALARM_SWITCH, PROPKEY_alarm_Deadlocks, Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_Deadlocks, DEFAULT_alarm_Deadlocks), DEFAULT_alarm_Deadlocks, "When new InnoDB deadlocks are captured, send 'AlarmEventDeadlock' with timeline image."));
		return list;
	}

	@Override
	protected TabularCntrPanel createGui()
	{
		TabularCntrPanelAppend panel = new TabularCntrPanelAppend(this);
		panel.addDeadlockClickColumn("DeadlockText", "mysql"); // double-click: the browser deadlock viewer (the GUI's local web server)
		return panel;
	}

	@Override
	public boolean checkDependsOnOther(DbxConnection conn)
	{
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery("SHOW ENGINE INNODB STATUS"))
		{
			return rs.next();
		}
		catch (SQLException ex)
		{
			String msg = "The login cannot execute 'SHOW ENGINE INNODB STATUS' (" + ex.getMessage() + "). Fix: GRANT PROCESS ON *.* TO <user>;";
			_logger.warn("When trying to initialize Counters Model '" + getName() + "': " + msg);
			setActive(false, msg);
			TabularCntrPanel tcp = getTabPanel();
			if (tcp != null)
				tcp.setToolTipText(msg);
			return false;
		}
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addTable(CM_NAME, HTML_DESC);
			mtd.addColumn(CM_NAME, "EventTime",       "<html>When the InnoDB deadlock was detected.</html>");
			mtd.addColumn(CM_NAME, "DeadlockId",      "<html>Unique identifier of the deadlock (timestamp, victim thread id, victim trx id).</html>");
			mtd.addColumn(CM_NAME, "DbName",          "<html>Schema/database of the deadlocked table.</html>");
			mtd.addColumn(CM_NAME, "ProcessCount",    "<html>Number of transactions in the deadlock cycle.</html>");
			mtd.addColumn(CM_NAME, "VictimThreadId",  "<html>MySQL connection / thread id rolled back with Error 1213.</html>");
			mtd.addColumn(CM_NAME, "VictimUser",      "<html>MySQL user of the victim transaction.</html>");
			mtd.addColumn(CM_NAME, "VictimHost",      "<html>Client host of the victim transaction.</html>");
			mtd.addColumn(CM_NAME, "VictimStatement", "<html>SQL statement executed by the victim transaction.</html>");
			mtd.addColumn(CM_NAME, "OtherThreadIds",  "<html>Connection / thread ids of the other participating transactions.</html>");
			mtd.addColumn(CM_NAME, "OtherStatements", "<html>SQL statements of the other participating transactions.</html>");
			mtd.addColumn(CM_NAME, "Objects",         "<html>Tables involved in the deadlock.</html>");
			mtd.addColumn(CM_NAME, "Indexes",         "<html>Indexes involved in the deadlock.</html>");
			mtd.addColumn(CM_NAME, "LockModes",       "<html>InnoDB lock modes waited on (X, S, gap, rec, insert-intent, ...).</html>");
			mtd.addColumn(CM_NAME, "MaxActiveSec",    "<html>Longest ACTIVE transaction duration (seconds) among participants.</html>");
			mtd.addColumn(CM_NAME, "ShapeKey",        "<html>Grouping hash for deadlocks sharing the same tables, indexes, lock modes, and SQL statements.</html>");
			mtd.addColumn(CM_NAME, "DeadlockText",    "<html>Full InnoDB deadlock dump text (rendered interactively in DbxCentral Row Detail).<br><i>Double-click to open it in the browser deadlock viewer.</i></html>");
		}
		catch (NameNotFoundException ignore)
		{
		}
	}

	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		return "-- SHOW ENGINE INNODB STATUS (LATEST DETECTED DEADLOCK), counter-gated on lock_deadlocks";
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
	private static final int       RECENT_IDS_MAX       = 2000;
	private boolean                _firstSampleDone     = false;
	private long                   _lastCounterMoveTime = 0L;
	private final Set<String>      _seenIds             = new LinkedHashSet<>();
	private List<MySqlDeadlock>    _lastSampleDeadlocks = new ArrayList<>();

	@Override
	public void close()
	{
		_firstSampleDone     = false;
		_lastCounterMoveTime = 0L;
		_seenIds.clear();
		_lastSampleDeadlocks.clear();
		super.close();
	}

	private ResultSet createResultSet(DbxConnection conn)
	throws SQLException
	{
		_lastSampleDeadlocks = new ArrayList<>();

		Configuration conf = Configuration.getCombinedConfiguration();
		int firstReadMinutes   = conf.getIntProperty(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes);
		int pendingReadSeconds = conf.getIntProperty(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds);

		SimpleResultSet srs = createEmptyResultSet();

		// 1. Check if CmSummary.DEADLOCKS moved
		CountersModel cmSummary = getCounterController() == null ? null : getCounterController().getCmByName(CmSummary.CM_NAME);
		if (cmSummary != null && cmSummary.hasDiffData() && cmSummary.getDiffValueAsInteger(0, "DEADLOCKS", false, 0) > 0)
			_lastCounterMoveTime = System.currentTimeMillis();

		// 2. Also extract any MY-012468 / MY-012469 deadlock dumps from CmErrorLog (if refreshed in this cycle)
		List<MySqlDeadlock> candidates = new ArrayList<>();
		if (_firstSampleDone)
		{
			List<MySqlDeadlock> fromErrLog = extractDeadlocksFromCmErrorLog();
			if (!fromErrLog.isEmpty())
			{
				_lastCounterMoveTime = System.currentTimeMillis();
				candidates.addAll(fromErrLog);
			}
		}

		boolean shouldReadStatus = !_firstSampleDone
				|| (_lastCounterMoveTime > 0L && (System.currentTimeMillis() - _lastCounterMoveTime) <= pendingReadSeconds * 1000L);

		if (shouldReadStatus)
		{
			String statusText = queryInnoDbStatus(conn);
			MySqlDeadlock latest = MySqlDeadlock.parseInnoDbStatus(statusText, null);
			if (latest != null)
			{
				if (!_firstSampleDone)
				{
					// Always record in _seenIds so an old deadlock sitting in SHOW ENGINE INNODB STATUS never triggers later
					String id = latest.getDeadlockId();
					if (latest.eventTime != null && firstReadMinutes > 0
							&& (System.currentTimeMillis() - latest.eventTime.getTime()) <= firstReadMinutes * 60_000L)
					{
						candidates.add(latest);
					}
					else
					{
						rememberId(id);
					}
				}
				else
				{
					candidates.add(latest);
				}
			}
			_firstSampleDone = true;
		}

		for (MySqlDeadlock d : candidates)
		{
			String id = d.getDeadlockId();
			if (!rememberId(id))
				continue;

			_lastSampleDeadlocks.add(d);
			MyProcess v = d.getVictim();
			srs.addRow(
				d.eventTime,
				id,
				d.getVictimDbName(),
				d.processes.size(),
				v == null ? null : v.threadId,
				v == null ? null : v.userName,
				v == null ? null : v.host,
				v == null ? null : StringUtil.truncate(v.statement, 4000, false, null),
				d.getOtherThreadIds(),
				StringUtil.truncate(d.getOtherStatements(), 8000, false, null),
				d.getObjects(),
				d.getIndexes(),
				d.getLockModes(),
				d.getMaxActiveSec(),
				d.getShapeKey(),
				d.toLogText()
			);
		}

		return srs;
	}

	private boolean rememberId(String id)
	{
		if (!_seenIds.add(id))
			return false;
		while (_seenIds.size() > RECENT_IDS_MAX)
		{
			String first = _seenIds.iterator().next();
			_seenIds.remove(first);
		}
		return true;
	}

	private String queryInnoDbStatus(DbxConnection conn)
	throws SQLException
	{
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery("SHOW ENGINE INNODB STATUS"))
		{
			stmnt.setQueryTimeout(getQueryTimeout());
			if (rs.next())
			{
				ResultSetMetaData md = rs.getMetaData();
				for (int i = 1; i <= md.getColumnCount(); i++)
				{
					if ("Status".equalsIgnoreCase(md.getColumnLabel(i)))
						return rs.getString(i);
				}
				return rs.getString(md.getColumnCount());
			}
		}
		return null;
	}

	private List<MySqlDeadlock> extractDeadlocksFromCmErrorLog()
	{
		List<MySqlDeadlock> out = new ArrayList<>();
		if (getCounterController() == null)
			return out;
		CountersModel cmErr = getCounterController().getCmByName(CmErrorLog.CM_NAME);
		if (!(cmErr instanceof CmErrorLog) || !cmErr.isActive())
			return out;

		List<List<Object>> rows = ((CmErrorLog) cmErr).getDataCollectionForLastRefresh();
		if (rows == null || rows.isEmpty())
			return out;

		int posCode = cmErr.findColumn("ErrorCode");
		int posMsg  = cmErr.findColumn("Message");
		int posTime = cmErr.findColumn("LogTime");
		if (posCode < 0 || posMsg < 0 || posTime < 0)
			return out;

		StringBuilder buf = new StringBuilder();
		Timestamp firstTs = null;
		boolean inDeadlock = false;
		for (List<Object> r : rows)
		{
			String code = String.valueOf(r.get(posCode));
			String msg  = r.get(posMsg) == null ? "" : r.get(posMsg).toString();
			Timestamp t = r.get(posTime) instanceof Timestamp ? (Timestamp) r.get(posTime) : null;
			if ("MY-012468".equals(code))
			{
				inDeadlock = true;
				if (firstTs == null)
					firstTs = t;
				buf.append(msg).append("\n");
			}
			else if (inDeadlock && "MY-012469".equals(code))
			{
				buf.append(msg).append("\n");
			}
		}

		if (buf.length() > 0)
		{
			try { out.addAll(MySqlDeadlock.parseText(buf.toString(), firstTs)); }
			catch (Exception ignore) {}
		}
		return out;
	}

	private static SimpleResultSet createEmptyResultSet()
	{
		SimpleResultSet srs = new SimpleResultSet();
		srs.addColumn("EventTime",       Types.TIMESTAMP,   0, 0);
		srs.addColumn("DeadlockId",      Types.VARCHAR,   120, 0);
		srs.addColumn("DbName",          Types.VARCHAR,   128, 0);
		srs.addColumn("ProcessCount",    Types.INTEGER,     0, 0);
		srs.addColumn("VictimThreadId",  Types.BIGINT,      0, 0);
		srs.addColumn("VictimUser",      Types.VARCHAR,   128, 0);
		srs.addColumn("VictimHost",      Types.VARCHAR,   128, 0);
		srs.addColumn("VictimStatement", Types.VARCHAR, Integer.MAX_VALUE, 0);
		srs.addColumn("OtherThreadIds",  Types.VARCHAR,   200, 0);
		srs.addColumn("OtherStatements", Types.VARCHAR, Integer.MAX_VALUE, 0);
		srs.addColumn("Objects",         Types.VARCHAR,  1000, 0);
		srs.addColumn("Indexes",         Types.VARCHAR,  1000, 0);
		srs.addColumn("LockModes",       Types.VARCHAR,   300, 0);
		srs.addColumn("MaxActiveSec",    Types.BIGINT,      0, 0);
		srs.addColumn("ShapeKey",        Types.VARCHAR,    40, 0);
		srs.addColumn("DeadlockText",    Types.VARCHAR, Integer.MAX_VALUE, 0);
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

		MySqlDeadlock latest = _lastSampleDeadlocks.get(_lastSampleDeadlocks.size() - 1);
		MyProcess v = latest.getVictim();
		String summary = "objects=" + StringUtil.nullToValue(latest.getObjects(), "?")
				+ (v != null ? ", victimThreadId=" + v.threadId : "");

		StringBuilder txt = new StringBuilder();
		StringBuilder html = new StringBuilder();
		html.append("<p><b>InnoDB Deadlocks in sample: ").append(_lastSampleDeadlocks.size()).append("</b></p>\n");

		int shown = 0;
		for (int i = _lastSampleDeadlocks.size() - 1; i >= 0 && shown < 3; i--, shown++)
		{
			MySqlDeadlock dl = _lastSampleDeadlocks.get(i);
			txt.append(dl.toLogText()).append("\n\n");
			html.append(MySqlDeadlockTimelinePainter.toHtmlImg(dl, 1)).append("<br>\n");
			String lookupSql = dl.getWaitResourceSql();
			if (StringUtil.hasValue(lookupSql))
			{
				html.append("<b>SQL to inspect deadlocked table / locks</b> (as it is now):\n")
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

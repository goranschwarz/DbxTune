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
package com.dbxtune.cm.oracle;

import java.lang.invoke.MethodHandles;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
import com.dbxtune.cm.oracle.OracleDeadlock.OraProcess;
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
import com.dbxtune.utils.Ver;

/**
 * Oracle <code>ORA-00060</code> deadlocks, one row per deadlock, read from <code>V$DIAG_TRACE_FILE_CONTENTS</code> (Oracle 12.2+):
 * <ul>
 *   <li>Counter-gated: reads trace files only when {@link CmErrorLog} captures an <code>ORA-00060</code> alert log message
 *       (extracting <code>&lt;trace_filename&gt;.trc</code> from <code>MESSAGE_TEXT</code>) or when {@link CmSummary}'s <code>DEADLOCKS</code> counter moves.</li>
 *   <li>Resolves numeric <code>dictionary objn</code> values via <code>DBA_OBJECTS</code> / <code>ALL_OBJECTS</code>.</li>
 *   <li>Raises a single deduplicated {@link AlarmEventDeadlock} (INFO) enriched with {@link OracleDeadlockTimelinePainter} PNG
 *       and <code>ROWID</code> lookup SQL (suppressing {@link CmErrorLog}'s plain-text <code>ORA-00060</code> alarm only when the trace was captured).</li>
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
		"<p>Oracle <code>ORA-00060</code> deadlocks, one row per deadlock (from <code>V$DIAG_TRACE_FILE_CONTENTS</code>, Oracle 12.2+).</p>" +
		"<p>Only read when an <code>ORA-00060</code> alert log entry or <code>enqueue deadlocks</code> delta occurs.</p>" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_SERVER;
	public static final String   GUI_ICON_FILE    = "images/CmDeadlock.png";

	public static final long     NEED_SRV_VERSION = Ver.ver(12, 2);
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {"V$DIAG_TRACE_FILE_CONTENTS"};
	public static final String[] NEED_ROLES       = new String[] {};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final boolean  IS_SYSTEM_CM          = true;
	public static final int      DEFAULT_POSTPONE_TIME = 0;
	public static final int      DEFAULT_QUERY_TIMEOUT = 15;

	private static final Pattern TRACE_FILE_PATTERN = Pattern.compile("([A-Za-z0-9_.-]+\\.trc)", Pattern.CASE_INSENSITIVE);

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

	public static final String   PROPKEY_alarm_Deadlocks           = PROP_PREFIX + ".alarm.system.on.Deadlocks";
	public static final boolean  DEFAULT_alarm_Deadlocks           = true;

	@Override
	protected void registerDefaultValues()
	{
		super.registerDefaultValues();
		Configuration.registerDefaultValue(PROPKEY_sample_firstReadMinutes, DEFAULT_sample_firstReadMinutes);
		Configuration.registerDefaultValue(PROPKEY_alarm_Deadlocks,         DEFAULT_alarm_Deadlocks);
	}

	@Override
	public List<CmSettingsHelper> getLocalSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		list.add(new CmSettingsHelper("First Read Minutes", PROPKEY_sample_firstReadMinutes, Integer.class, conf.getIntProperty(PROPKEY_sample_firstReadMinutes, DEFAULT_sample_firstReadMinutes), DEFAULT_sample_firstReadMinutes, "On first connect, keep ORA-00060 traces from the last ## minutes (without firing alarms for old deadlocks)."));
		return list;
	}

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		list.add(new CmSettingsHelper("Deadlocks", CmSettingsHelper.Type.IS_ALARM_SWITCH, PROPKEY_alarm_Deadlocks, Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_Deadlocks, DEFAULT_alarm_Deadlocks), DEFAULT_alarm_Deadlocks, "On ORA-00060 trace capture, send 'AlarmEventDeadlock' with timeline image (replaces CmErrorLog's plain-text ORA-00060 alarm)."));
		return list;
	}

	@Override
	protected TabularCntrPanel createGui()
	{
		TabularCntrPanelAppend panel = new TabularCntrPanelAppend(this);
		panel.addDeadlockClickColumn("DeadlockTrace", "oracle"); // double-click: the browser deadlock viewer (the GUI's local web server)
		return panel;
	}

	@Override
	public boolean checkDependsOnOther(DbxConnection conn)
	{
		if (DbUtils.checkIfTableIsSelectable(conn, "V$DIAG_TRACE_FILE_CONTENTS"))
			return true;

		String username = "<user>";
		if (conn.getConnPropOrDefault() != null && StringUtil.hasValue(conn.getConnPropOrDefault().getUsername()))
			username = conn.getConnPropOrDefault().getUsername();

		String msg = "The login can't read 'V$DIAG_TRACE_FILE_CONTENTS' (needed to read ORA-00060 deadlock trace graphs). It is NOT part of SELECT_CATALOG_ROLE.";
		String fix = "(as SYS) GRANT SELECT ON SYS.V_$DIAG_TRACE_FILE_CONTENTS TO " + username + ";";

		_logger.warn("When trying to initialize Counters Model '" + getName() + "', named '" + getDisplayName() + "': " + msg + " Fix: " + fix);
		setActive(false, msg + "\nFix: " + fix);

		TabularCntrPanel tcp = getTabPanel();
		if (tcp != null)
		{
			tcp.setUseFocusableTips(true);
			tcp.setToolTipText("<html>" + msg + "<br>Fix: <code>" + fix.replace("<", "&lt;").replace(">", "&gt;") + "</code></html>");
		}
		return false;
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addTable(CM_NAME, HTML_DESC);
			mtd.addColumn(CM_NAME, "EventTime",       "<html>When the ORA-00060 deadlock was detected.</html>");
			mtd.addColumn(CM_NAME, "DeadlockId",      "<html>Unique identifier of the deadlock (timestamp and victim SID).</html>");
			mtd.addColumn(CM_NAME, "PdbName",         "<html>PDB / container name, if applicable.</html>");
			mtd.addColumn(CM_NAME, "TraceFile",       "<html>Trace file basename in ADR (e.g. <code>ORCL_ora_14258.trc</code>).</html>");
			mtd.addColumn(CM_NAME, "ProcessCount",    "<html>Number of Oracle sessions in the deadlock cycle.</html>");
			mtd.addColumn(CM_NAME, "VictimSid",       "<html>SID of the victim session whose statement received ORA-00060.</html>");
			mtd.addColumn(CM_NAME, "VictimUser",      "<html>Oracle schema/user of the victim session.</html>");
			mtd.addColumn(CM_NAME, "VictimMachine",   "<html>Client machine of the victim session.</html>");
			mtd.addColumn(CM_NAME, "VictimProgram",   "<html>Client program/application of the victim session.</html>");
			mtd.addColumn(CM_NAME, "VictimSqlId",     "<html>SQL_ID of the victim statement.</html>");
			mtd.addColumn(CM_NAME, "VictimStatement", "<html>SQL statement rolled back with ORA-00060.</html>");
			mtd.addColumn(CM_NAME, "OtherSids",       "<html>SIDs of the other sessions in the deadlock.</html>");
			mtd.addColumn(CM_NAME, "OtherStatements", "<html>SQL statements of the other sessions in the deadlock.</html>");
			mtd.addColumn(CM_NAME, "Objects",         "<html>Tables/objects waited on.</html>");
			mtd.addColumn(CM_NAME, "LockModes",       "<html>Enqueue types and lock modes (e.g. <code>TX:X, TX:S</code>).</html>");
			mtd.addColumn(CM_NAME, "ShapeKey",        "<html>Grouping hash for deadlocks sharing the same objects, lock modes, and SQL.</html>");
			mtd.addColumn(CM_NAME, "DeadlockTrace",   "<html>Extracted ORA-00060 deadlock trace dump (rendered interactively in DbxCentral Row Detail).<br><i>Double-click to open it in the browser deadlock viewer.</i></html>");
		}
		catch (NameNotFoundException ignore)
		{
		}
	}

	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		return "select PAYLOAD from V$DIAG_TRACE_FILE_CONTENTS where TRACE_FILENAME = ? order by LINE_NUMBER";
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
	private static final int        RECENT_IDS_MAX       = 2000;
	private boolean                 _firstSampleDone     = false;
	private final Set<String>       _seenIds             = new LinkedHashSet<>();
	private List<OracleDeadlock>    _lastSampleDeadlocks = new ArrayList<>();

	public boolean hasCapturedDeadlocksInLastSample()
	{
		return _lastSampleDeadlocks != null && !_lastSampleDeadlocks.isEmpty();
	}

	@Override
	public void close()
	{
		_firstSampleDone = false;
		_seenIds.clear();
		_lastSampleDeadlocks.clear();
		super.close();
	}

	private ResultSet createResultSet(DbxConnection conn)
	throws SQLException
	{
		_lastSampleDeadlocks = new ArrayList<>();
		SimpleResultSet srs = createEmptyResultSet();

		Configuration conf = Configuration.getCombinedConfiguration();
		int firstReadMinutes = conf.getIntProperty(PROPKEY_sample_firstReadMinutes, DEFAULT_sample_firstReadMinutes);

		// 1. Collect candidate trace filenames from CmErrorLog's last refresh
		Map<String, Timestamp> traceFiles = collectTraceFilesFromCmErrorLog();

		// 2. Fallback if CmErrorLog is disabled/postponed and CmSummary.DEADLOCKS moved
		CountersModel cmSummary = getCounterController() == null ? null : getCounterController().getCmByName(CmSummary.CM_NAME);
		boolean deadlocksCounterMoved = cmSummary != null && cmSummary.hasDiffData() && cmSummary.getDiffValueAsInteger(0, "DEADLOCKS", false, 0) > 0;
		if (traceFiles.isEmpty() && deadlocksCounterMoved)
			traceFiles.putAll(queryRecentOra60TraceFilesFromAlertExt(conn, 15));

		boolean wasFirst = !_firstSampleDone;
		_firstSampleDone = true;

		if (traceFiles.isEmpty())
			return srs;

		OracleDeadlock.ObjectResolver resolver = buildLiveObjectResolver(conn);

		for (Map.Entry<String, Timestamp> entry : traceFiles.entrySet())
		{
			String    traceFile = entry.getKey();
			Timestamp alertTs   = entry.getValue();
			String    payload   = readTracePayload(conn, traceFile);
			if (StringUtil.isNullOrBlank(payload))
				continue;

			List<OracleDeadlock> parsed;
			try
			{
				parsed = OracleDeadlock.parseText(payload, alertTs);
			}
			catch (Exception ex)
			{
				_logger.debug(getName() + ": Could not parse ORA-00060 trace '" + traceFile + "': " + ex);
				continue;
			}

			for (OracleDeadlock d : parsed)
			{
				d.traceFileName = traceFile;
				String id = d.getDeadlockId();
				if (wasFirst && d.eventTime != null && firstReadMinutes > 0
						&& (System.currentTimeMillis() - d.eventTime.getTime()) > firstReadMinutes * 60_000L)
				{
					rememberId(id);
					continue;
				}
				if (!rememberId(id))
					continue;

				d.resolveObjects(resolver);
				_lastSampleDeadlocks.add(d);

				OraProcess v = d.getVictim();
				srs.addRow(
					d.eventTime,
					id,
					d.pdbName,
					traceFile,
					d.processes.size(),
					v == null ? null : v.sid,
					v == null ? null : v.userName,
					v == null ? null : v.machine,
					v == null ? null : (StringUtil.hasValue(v.appName) ? v.appName : v.program),
					v == null ? null : v.sqlId,
					v == null ? null : StringUtil.truncate(v.statement, 4000, false, null),
					d.getOtherSids(),
					StringUtil.truncate(d.getOtherStatements(), 8000, false, null),
					d.getObjects(),
					d.getLockModes(),
					d.getShapeKey(),
					d.toTraceText()
				);
			}
		}

		return srs;
	}

	private Map<String, Timestamp> collectTraceFilesFromCmErrorLog()
	{
		Map<String, Timestamp> out = new LinkedHashMap<>();
		if (getCounterController() == null)
			return out;
		CountersModel cmErr = getCounterController().getCmByName(CmErrorLog.CM_NAME);
		if (!(cmErr instanceof CmErrorLog) || !cmErr.isActive())
			return out;

		List<List<Object>> rows = ((CmErrorLog) cmErr).getDataCollectionForLastRefresh();
		if (rows == null || rows.isEmpty())
			return out;

		int posTime = cmErr.findColumn("LOG_TIME");
		int posMsg  = cmErr.findColumn("MESSAGE_TEXT");
		if (posMsg < 0)
			return out;

		for (List<Object> r : rows)
		{
			Object mObj = r.get(posMsg);
			if (mObj == null)
				continue;
			String msg = mObj.toString();
			if (!msg.contains("ORA-00060") && !msg.contains("ORA-60"))
				continue;
			Matcher m = TRACE_FILE_PATTERN.matcher(msg);
			if (m.find())
			{
				Timestamp ts = (posTime >= 0 && r.get(posTime) instanceof Timestamp) ? (Timestamp) r.get(posTime) : null;
				out.put(m.group(1), ts);
			}
		}
		return out;
	}

	private Map<String, Timestamp> queryRecentOra60TraceFilesFromAlertExt(DbxConnection conn, int minutes)
	{
		Map<String, Timestamp> out = new LinkedHashMap<>();
		String sql = "select CAST(ORIGINATING_TIMESTAMP as TIMESTAMP(3)), MESSAGE_TEXT "
				+ "from V$DIAG_ALERT_EXT "
				+ "where COMPONENT_ID = 'rdbms' "
				+ "  and ORIGINATING_TIMESTAMP > SYSTIMESTAMP - NUMTODSINTERVAL(" + minutes + ", 'MINUTE') "
				+ "  and MESSAGE_TEXT like '%ORA-00060%'";
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				Timestamp ts  = rs.getTimestamp(1);
				String    msg = rs.getString(2);
				if (msg == null) continue;
				Matcher m = TRACE_FILE_PATTERN.matcher(msg);
				if (m.find())
					out.put(m.group(1), ts);
			}
		}
		catch (SQLException ignore)
		{
		}
		return out;
	}

	private String readTracePayload(DbxConnection conn, String traceFileName)
	{
		String sql = "select PAYLOAD from V$DIAG_TRACE_FILE_CONTENTS where TRACE_FILENAME = ? order by LINE_NUMBER";
		StringBuilder sb = new StringBuilder();
		try (PreparedStatement ps = conn.prepareStatement(sql))
		{
			ps.setQueryTimeout(getQueryTimeout());
			ps.setString(1, traceFileName);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					String line = rs.getString(1);
					if (line != null)
					{
						sb.append(line);
						if (!line.endsWith("\n"))
							sb.append("\n");
					}
				}
			}
		}
		catch (SQLException ex)
		{
			_logger.warn(getName() + ": Problems reading trace file '" + traceFileName + "' from V$DIAG_TRACE_FILE_CONTENTS: " + ex);
			return null;
		}
		return sb.toString();
	}

	private OracleDeadlock.ObjectResolver buildLiveObjectResolver(final DbxConnection conn)
	{
		final Map<Long, String> cache = new HashMap<>();
		return new OracleDeadlock.ObjectResolver()
		{
			@Override
			public String resolveObjectName(String pdbName, long objectId)
			{
				if (cache.containsKey(objectId))
					return cache.get(objectId);

				String resolved = queryObjectById(conn, "DBA_OBJECTS", objectId);
				if (resolved == null)
					resolved = queryObjectById(conn, "ALL_OBJECTS", objectId);
				cache.put(objectId, resolved);
				return resolved;
			}
		};
	}

	private static String queryObjectById(DbxConnection conn, String view, long objectId)
	{
		String sql = "select OWNER, OBJECT_NAME from " + view + " where OBJECT_ID = " + objectId + " and ROWNUM = 1";
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			if (rs.next())
				return rs.getString(1) + "." + rs.getString(2);
		}
		catch (SQLException ignore)
		{
		}
		return null;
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

	private static SimpleResultSet createEmptyResultSet()
	{
		SimpleResultSet srs = new SimpleResultSet();
		srs.addColumn("EventTime",       Types.TIMESTAMP,   0, 0);
		srs.addColumn("DeadlockId",      Types.VARCHAR,   100, 0);
		srs.addColumn("PdbName",         Types.VARCHAR,   128, 0);
		srs.addColumn("TraceFile",       Types.VARCHAR,   255, 0);
		srs.addColumn("ProcessCount",    Types.INTEGER,     0, 0);
		srs.addColumn("VictimSid",       Types.INTEGER,     0, 0);
		srs.addColumn("VictimUser",      Types.VARCHAR,   128, 0);
		srs.addColumn("VictimMachine",   Types.VARCHAR,   128, 0);
		srs.addColumn("VictimProgram",   Types.VARCHAR,   128, 0);
		srs.addColumn("VictimSqlId",     Types.VARCHAR,    30, 0);
		srs.addColumn("VictimStatement", Types.VARCHAR, Integer.MAX_VALUE, 0);
		srs.addColumn("OtherSids",       Types.VARCHAR,   200, 0);
		srs.addColumn("OtherStatements", Types.VARCHAR, Integer.MAX_VALUE, 0);
		srs.addColumn("Objects",         Types.VARCHAR,  1000, 0);
		srs.addColumn("LockModes",       Types.VARCHAR,   200, 0);
		srs.addColumn("ShapeKey",        Types.VARCHAR,    40, 0);
		srs.addColumn("DeadlockTrace",   Types.VARCHAR, Integer.MAX_VALUE, 0);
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

		OracleDeadlock latest = _lastSampleDeadlocks.get(_lastSampleDeadlocks.size() - 1);
		OraProcess v = latest.getVictim();
		String summary = "ORA-00060, objects=" + StringUtil.nullToValue(latest.getObjects(), "?")
				+ (v != null ? ", victimSid=" + v.sid : "");

		StringBuilder txt = new StringBuilder();
		StringBuilder html = new StringBuilder();
		html.append("<p><b>Oracle ORA-00060 Deadlocks in sample: ").append(_lastSampleDeadlocks.size()).append("</b> ")
		    .append("(<i>Note: ORA-00060 only rolls back the victim's statement - its transaction remains open!</i>)</p>\n");

		int shown = 0;
		for (int i = _lastSampleDeadlocks.size() - 1; i >= 0 && shown < 3; i--, shown++)
		{
			OracleDeadlock dl = _lastSampleDeadlocks.get(i);
			txt.append(dl.toTraceText()).append("\n\n");
			html.append(OracleDeadlockTimelinePainter.toHtmlImg(dl, 1)).append("<br>\n");
			String lookupSql = dl.getWaitResourceSql();
			if (StringUtil.hasValue(lookupSql))
			{
				html.append("<b>SQL to look up the rows waited on</b> (as they look now):\n")
				    .append("<pre style='font-size:11px; margin:2px 0 8px 0;'>")
				    .append(StringEscapeUtils.escapeHtml4(lookupSql))
				    .append("</pre>\n");
			}
		}

		AlarmEvent ae = new AlarmEventDeadlock(this, "ORA-00060:" + latest.getDeadlockId(), _lastSampleDeadlocks.size(), summary, latest.eventTime);
		ae.setExtendedDescription(txt.toString(), html.toString());
		ae.createAlarmOptionsMessage(this, "Deadlocks");
		AlarmHandler.getInstance().addAlarm(ae);
	}
}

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
package com.dbxtune.cm.ase;

import java.lang.invoke.MethodHandles;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import com.dbxtune.cache.DbmsObjectIdCache;
import com.dbxtune.cache.DbmsObjectIdCache.ObjectInfo;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.CountersModelAppend;
import com.dbxtune.cm.NoValidRowsInSample;
import com.dbxtune.cm.ase.AseDeadlock.AseProcess;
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
 * SAP ASE deadlocks from <code>master..monDeadLock</code>:
 * <ul>
 *   <li>Included in <code>Type.MEDIUM</code> because reads are counter-gated on {@link CmSummary}'s <code>NumDeadlocks</code> delta.</li>
 *   <li><code>monDeadLock</code> is stateful (each row is returned once per connection, also rows a where clause filters out),
 *       so a refresh runs only ONE query against it. <code>_lastDeadlockId</code> is kept as an extra guard against re-reads.</li>
 *   <li>Appends <code>ObjectDBName</code> and <code>DeadlockGraphText</code> (canonical report for DbxCentral Row Detail) and raises
 *       {@link AlarmEventDeadlock} (INFO) enriched with {@link AseDeadlockTimelinePainter} PNG + <code>DBCC page</code> lookup SQL.</li>
 * </ul>
 */
public class CmDeadlock
extends CountersModelAppend
{
	private static final Logger  _logger          = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmDeadlock.class.getSimpleName();
	public static final String   SHORT_NAME       = "Deadlock";
	public static final String   HTML_DESC        =
		"<html>" +
		"<p>Have we had any deadlocks in the system? (from <code>master..monDeadLock</code>).</p>" +
		"<p>Only read when <code>CmSummary.NumDeadlocks</code> increases, and only rows with <code>DeadlockID</code> greater than the previous bookmark.</p>" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_SERVER;
	public static final String   GUI_ICON_FILE    = "images/" + CM_NAME + ".png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {"monDeadLock"};
	public static final String[] NEED_ROLES       = new String[] {"mon_role"};
	public static final String[] NEED_CONFIG      = new String[] {"enable monitoring=1", "deadlock pipe active=1", "deadlock pipe max=500"};

	public static final boolean  IS_SYSTEM_CM          = true;
	public static final int      DEFAULT_POSTPONE_TIME = 0;
	public static final int      DEFAULT_QUERY_TIMEOUT = CountersModel.DEFAULT_sqlQueryTimeout;

	@Override public int  getDefaultPostponeTime() { return DEFAULT_POSTPONE_TIME; }
	@Override public int  getDefaultQueryTimeout() { return DEFAULT_QUERY_TIMEOUT; }
	@Override public Type getTemplateLevel()       { return Type.MEDIUM; }

	public static CountersModel create(ICounterController counterController, IGuiController guiController)
	{
		if (guiController != null && guiController.hasGUI())
			guiController.splashWindowProgress("Loading: Counter Model '" + CM_NAME + "'");

		return new CmDeadlock(counterController, guiController);
	}

	public CmDeadlock(ICounterController counterController, IGuiController guiController)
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

	public static final String   PROPKEY_sample_maxRowsPerSample   = PROP_PREFIX + ".sample.maxRowsPerSample";
	public static final int      DEFAULT_sample_maxRowsPerSample   = 1000;

	public static final String   PROPKEY_alarm_Deadlocks           = PROP_PREFIX + ".alarm.system.on.Deadlocks";
	public static final boolean  DEFAULT_alarm_Deadlocks           = true;

	@Override
	protected void registerDefaultValues()
	{
		super.registerDefaultValues();
		Configuration.registerDefaultValue(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes);
		Configuration.registerDefaultValue(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds);
		Configuration.registerDefaultValue(PROPKEY_sample_maxRowsPerSample,   DEFAULT_sample_maxRowsPerSample);
		Configuration.registerDefaultValue(PROPKEY_alarm_Deadlocks,           DEFAULT_alarm_Deadlocks);
	}

	@Override
	public List<CmSettingsHelper> getLocalSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		list.add(new CmSettingsHelper("First Read Minutes",         PROPKEY_sample_firstReadMinutes,   Integer.class, conf.getIntProperty(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes),   DEFAULT_sample_firstReadMinutes,   "On first connect, capture deadlocks resolved within the last ## minutes (without firing alarms for old deadlocks)."));
		list.add(new CmSettingsHelper("Read Seconds After Counter", PROPKEY_sample_pendingReadSeconds, Integer.class, conf.getIntProperty(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds), DEFAULT_sample_pendingReadSeconds, "Poll master..monDeadLock for ## seconds after CmSummary.NumDeadlocks increases."));
		list.add(new CmSettingsHelper("Max Rows Per Sample",        PROPKEY_sample_maxRowsPerSample,   Integer.class, conf.getIntProperty(PROPKEY_sample_maxRowsPerSample,   DEFAULT_sample_maxRowsPerSample),   DEFAULT_sample_maxRowsPerSample,   "Save at most ## monDeadLock rows per sample."));
		return list;
	}

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		list.add(new CmSettingsHelper("Deadlocks", CmSettingsHelper.Type.IS_ALARM_SWITCH, PROPKEY_alarm_Deadlocks, Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_Deadlocks, DEFAULT_alarm_Deadlocks), DEFAULT_alarm_Deadlocks, "When new deadlocks are captured in master..monDeadLock, send 'AlarmEventDeadlock' with timeline image."));
		return list;
	}

	@Override
	protected TabularCntrPanel createGui()
	{
		TabularCntrPanelAppend panel = new TabularCntrPanelAppend(this);
		panel.addDeadlockClickColumn("DeadlockGraphText", "ase"); // double-click: the browser deadlock viewer (the GUI's local web server)
		return panel;
	}

	@Override
	public String[] getDependsOnConfigForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		return NEED_CONFIG;
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addColumn("monDeadLock", "ObjectDBName",      "<html>Database name resolved via <code>db_name(ObjectDBID)</code>.</html>");
			mtd.addColumn("monDeadLock", "DeadlockGraphText", "<html>Canonical deadlock report text for all participants of this <code>DeadlockID</code> (rendered in DbxCentral Row Detail).<br><i>Double-click to open it in the browser deadlock viewer.</i></html>");
		}
		catch (NameNotFoundException ignore)
		{
		}
	}

	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		return "select * from master..monDeadLock where DeadlockID > 0";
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

			ResultSet rs = ((CmDeadlock) cm).createResultSet(conn);
			ResultSetMetaData originRsmd = rs.getMetaData();
			if (!cm.hasResultSetMetaData())
				cm.setResultSetMetaData(cm.createResultSetMetaData(originRsmd));

			if (readResultset(cm, rs, cm.getResultSetMetaData(), originRsmd, pkList, 0))
				rs.close();

			return true;
		}
	}

	//------------------------------------------------------------
	// Bookmark & Counter-Gated Sampling State
	//------------------------------------------------------------
	private static class ColDef
	{
		int    rsIndex;
		String name;
		int    sqlType;
		int    precision;
		int    scale;
	}

	private boolean            _bookmarkInitialized       = false;
	private int                _lastDeadlockId            = 0;
	private long               _lastCounterMoveTime       = 0L;
	private boolean            _hasNativeObjectDBName     = false;
	private boolean            _hasNativeDeadlockGraphTxt = false;
	private List<ColDef>       _baseColumns               = null;
	private List<AseDeadlock>  _lastSampleDeadlocks       = new ArrayList<>();

	@Override
	public void close()
	{
		_bookmarkInitialized       = false;
		_lastDeadlockId            = 0;
		_lastCounterMoveTime       = 0L;
		_hasNativeObjectDBName     = false;
		_hasNativeDeadlockGraphTxt = false;
		_baseColumns               = null;
		_lastSampleDeadlocks.clear();
		super.close();
	}

	private String buildSelectSql(String whereAndOrder)
	{
		String select = _hasNativeObjectDBName
				? "select * from master..monDeadLock "
				: "select *, ObjectDBName = db_name(ObjectDBID) from master..monDeadLock ";
		return select + whereAndOrder;
	}

	private ResultSet createResultSet(DbxConnection conn)
	throws SQLException
	{
		_lastSampleDeadlocks = new ArrayList<>();

		Configuration conf = Configuration.getCombinedConfiguration();
		int firstReadMinutes   = conf.getIntProperty(PROPKEY_sample_firstReadMinutes,   DEFAULT_sample_firstReadMinutes);
		int pendingReadSeconds = conf.getIntProperty(PROPKEY_sample_pendingReadSeconds, DEFAULT_sample_pendingReadSeconds);
		int maxRowsPerSample   = conf.getIntProperty(PROPKEY_sample_maxRowsPerSample,   DEFAULT_sample_maxRowsPerSample);

		// 1. Discover exact monDeadLock columns once per connection
		if (_baseColumns == null)
			initBaseColumns(conn);

		// 2. Check if CmSummary.NumDeadlocks moved
		CountersModel cmSummary = getCounterController() == null ? null : getCounterController().getCmByName(CmSummary.CM_NAME);
		if (cmSummary != null && cmSummary.hasDiffData() && cmSummary.getDiffValueAsInteger(0, "NumDeadlocks", false, 0) > 0)
			_lastCounterMoveTime = System.currentTimeMillis();

		// NOTE: monDeadLock is a STATEFUL table: a query returns each row only ONCE per connection, and rows
		//       that a where clause filters out are used up as well (so is any row a 'select max(DeadlockID)' reads).
		//       So every refresh may run only ONE query against it: the one that reads the rows we want.
		//       A new connection sees all rows in the pipe. After an ASE restart we have a new connection, and close() resets the bookmark.
		String sql;
		if (!_bookmarkInitialized)
		{
			_bookmarkInitialized = true;

			// Do not capture old deadlocks: read (and use up) the rows in the pipe, keep only the highest DeadlockID
			if (firstReadMinutes <= 0)
			{
				_lastDeadlockId = queryMaxDeadlockId(conn);
				return createEmptyResultSet();
			}

			// Capture deadlocks resolved in the last 'firstReadMinutes' (older rows are used up by the where clause)
			sql = buildSelectSql("where ResolveTime >= dateadd(mi, -" + firstReadMinutes + ", getdate()) order by DeadlockID");
		}
		else
		{
			if (_lastCounterMoveTime == 0L || (System.currentTimeMillis() - _lastCounterMoveTime) > pendingReadSeconds * 1000L)
				return createEmptyResultSet();

			sql = buildSelectSql("where DeadlockID > " + _lastDeadlockId + " order by DeadlockID");
		}

		List<Object[]> rawRows = new ArrayList<>();
		List<Map<String, Object>> rowMaps = new ArrayList<>();
		int maxSeenId = _lastDeadlockId;

		try (Statement stmnt = conn.createStatement())
		{
			stmnt.setQueryTimeout(getQueryTimeout());
			try (ResultSet rs = stmnt.executeQuery(sql))
			{
				int colCount = _baseColumns.size();
				while (rs.next())
				{
					Object[] vals = new Object[colCount];
					Map<String, Object> m = new LinkedHashMap<>();
					for (int c = 0; c < colCount; c++)
					{
						ColDef cd = _baseColumns.get(c);
						Object v = rs.getObject(cd.rsIndex);
						vals[c] = v;
						m.put(cd.name, v);
						if ("DeadlockID".equalsIgnoreCase(cd.name) && v instanceof Number)
							maxSeenId = Math.max(maxSeenId, ((Number) v).intValue());
					}
					rawRows.add(vals);
					rowMaps.add(m);
				}
			}
		}

		if (maxSeenId > _lastDeadlockId)
			_lastDeadlockId = maxSeenId;

		if (rawRows.isEmpty())
			return createEmptyResultSet();

		// Parse grouped deadlocks and attach DeadlockGraphText per DeadlockID
		AseDeadlock.ObjectResolver resolver = buildCacheResolver();
		List<AseDeadlock> parsed = AseDeadlock.parseMonDeadLockRows(rowMaps, resolver);
		_lastSampleDeadlocks = parsed;

		Map<Integer, String> textByDlId = new LinkedHashMap<>();
		for (AseDeadlock d : parsed)
			textByDlId.put(d.deadlockId, d.toReportText());

		SimpleResultSet srs = createEmptyResultSet();
		int dlIdPos      = findBaseCol("DeadlockID");
		int graphTextPos = _hasNativeDeadlockGraphTxt ? findBaseCol("DeadlockGraphText") : -1;
		int saved = 0;
		for (Object[] vals : rawRows)
		{
			if (saved >= maxRowsPerSample)
				break;
			saved++;

			int dlId = (dlIdPos >= 0 && vals[dlIdPos] instanceof Number) ? ((Number) vals[dlIdPos]).intValue() : 0;
			String graphText = textByDlId.get(dlId);
			if (_hasNativeDeadlockGraphTxt)
			{
				Object[] outRow = new Object[vals.length];
				System.arraycopy(vals, 0, outRow, 0, vals.length);
				if (graphTextPos >= 0)
					outRow[graphTextPos] = graphText;
				srs.addRow(outRow);
			}
			else
			{
				Object[] outRow = new Object[vals.length + 1];
				System.arraycopy(vals, 0, outRow, 0, vals.length);
				outRow[vals.length] = graphText;
				srs.addRow(outRow);
			}
		}
		return srs;
	}

	private void initBaseColumns(DbxConnection conn)
	throws SQLException
	{
		String sql = "select * from master..monDeadLock where 1 = 2";
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			initBaseColumnsFromMetaData(rs.getMetaData());
		}
	}

	/**
	 * Populates base column metadata from {@code select * from master..monDeadLock where 1 = 2}.
	 * Only appends a synthetic {@code ObjectDBName} column when the ASE version's {@code monDeadLock}
	 * does not already include one (ASE 15.7+/16.x include {@code ObjectDBName} natively).
	 */
	public void initBaseColumnsFromMetaData(ResultSetMetaData md)
	throws SQLException
	{
		List<ColDef> cols = new ArrayList<>();
		Set<String> seenLower = new HashSet<>();
		boolean hasNativeObjectDBName = false;
		boolean hasNativeGraphText    = false;

		int colCount = md.getColumnCount();
		for (int i = 1; i <= colCount; i++)
		{
			String name = md.getColumnLabel(i);
			if (StringUtil.isNullOrBlank(name))
				continue;

			String key = name.toLowerCase(Locale.ROOT);
			if (!seenLower.add(key))
				continue;

			if ("objectdbname".equals(key))
				hasNativeObjectDBName = true;
			else if ("deadlockgraphtext".equals(key))
				hasNativeGraphText = true;

			ColDef d = new ColDef();
			d.rsIndex   = i;
			d.name      = name;
			d.sqlType   = md.getColumnType(i);
			d.precision = Math.max(0, md.getPrecision(i));
			d.scale     = Math.max(0, md.getScale(i));
			if (d.sqlType == Types.VARCHAR || d.sqlType == Types.CHAR || d.sqlType == Types.NVARCHAR)
				d.precision = Math.max(d.precision, 128);
			cols.add(d);
		}

		if (!hasNativeObjectDBName)
		{
			ColDef d = new ColDef();
			d.rsIndex   = colCount + 1;
			d.name      = "ObjectDBName";
			d.sqlType   = Types.VARCHAR;
			d.precision = 128;
			d.scale     = 0;
			cols.add(d);
		}

		_hasNativeObjectDBName     = hasNativeObjectDBName;
		_hasNativeDeadlockGraphTxt = hasNativeGraphText;
		_baseColumns               = cols;
	}

	public boolean hasNativeObjectDBName()
	{
		return _hasNativeObjectDBName;
	}

	private int findBaseCol(String name)
	{
		if (_baseColumns == null)
			return -1;
		for (int i = 0; i < _baseColumns.size(); i++)
		{
			if (_baseColumns.get(i).name.equalsIgnoreCase(name))
				return i;
		}
		return -1;
	}

	public SimpleResultSet createEmptyResultSet()
	{
		SimpleResultSet srs = new SimpleResultSet();
		if (_baseColumns != null)
		{
			for (ColDef c : _baseColumns)
				srs.addColumn(c.name, c.sqlType, c.precision, c.scale);
		}
		if (!_hasNativeDeadlockGraphTxt)
			srs.addColumn("DeadlockGraphText", Types.VARCHAR, Integer.MAX_VALUE, 0);
		return srs;
	}

	private static int queryMaxDeadlockId(DbxConnection conn)
	throws SQLException
	{
		try (Statement stmnt = conn.createStatement();
		     ResultSet rs = stmnt.executeQuery("select coalesce(max(DeadlockID), 0) from master..monDeadLock"))
		{
			return rs.next() ? rs.getInt(1) : 0;
		}
	}

	private static AseDeadlock.ObjectResolver buildCacheResolver()
	{
		if (!DbmsObjectIdCache.hasInstance())
			return null;
		final DbmsObjectIdCache cache = DbmsObjectIdCache.getInstance();
		return new AseDeadlock.ObjectResolver()
		{
			@Override
			public String resolveDbName(int dbId)
			{
				try { return cache.getDBName((long) dbId); }
				catch (Throwable ignore) { return null; }
			}

			@Override
			public String resolveObjectName(int dbId, long objectId)
			{
				try
				{
					ObjectInfo info = cache.getByObjectId((long) dbId, objectId);
					if (info == null || StringUtil.isNullOrBlank(info.getObjectName()))
						return null;
					return StringUtil.hasValue(info.getSchemaName())
							? info.getSchemaName() + "." + info.getObjectName()
							: info.getObjectName();
				}
				catch (Throwable ignore) { return null; }
			}
		};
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

		AseDeadlock latest = _lastSampleDeadlocks.get(_lastSampleDeadlocks.size() - 1);
		AseProcess v = latest.getVictim();
		String summary = "objects=" + StringUtil.nullToValue(latest.getObjects(), "?")
				+ (v != null ? ", victimSpid=" + v.spid : "");

		StringBuilder txt = new StringBuilder();
		StringBuilder html = new StringBuilder();
		html.append("<p><b>SAP ASE Deadlocks in sample: ").append(_lastSampleDeadlocks.size()).append("</b></p>\n");

		int shown = 0;
		for (int i = _lastSampleDeadlocks.size() - 1; i >= 0 && shown < 3; i--, shown++)
		{
			AseDeadlock dl = _lastSampleDeadlocks.get(i);
			txt.append(dl.toReportText()).append("\n");
			html.append(AseDeadlockTimelinePainter.toHtmlImg(dl, 1)).append("<br>\n");
			String lookupSql = dl.getWaitResourceSql();
			if (StringUtil.hasValue(lookupSql))
			{
				html.append("<b>SQL to look up what the sessions waited for</b> (as it is now):\n")
				    .append("<pre style='font-size:11px; margin:2px 0 8px 0;'>")
				    .append(StringEscapeUtils.escapeHtml4(lookupSql))
				    .append("</pre>\n");
			}
		}

		AlarmEvent ae = new AlarmEventDeadlock(this, "DeadlockID=" + latest.deadlockId, _lastSampleDeadlocks.size(), summary, latest.eventTime);
		ae.setExtendedDescription(txt.toString(), html.toString());
		ae.createAlarmOptionsMessage(this, "Deadlocks");
		AlarmHandler.getInstance().addAlarm(ae);
	}
}

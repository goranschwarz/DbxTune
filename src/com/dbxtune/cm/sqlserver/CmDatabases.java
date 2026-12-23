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
package com.dbxtune.cm.sqlserver;

import java.awt.event.MouseEvent;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import javax.naming.NameNotFoundException;

import org.apache.commons.lang3.math.NumberUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterControllerSqlServer;
import com.dbxtune.ICounterController;
import com.dbxtune.ICounterController.DbmsOption;
import com.dbxtune.IGuiController;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmDescriptionProvider;
import com.dbxtune.alarm.events.AlarmDescriptionProviderBase;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.AlarmEventDatabaseOption;
import com.dbxtune.alarm.events.AlarmEventDatabaseState;
import com.dbxtune.alarm.events.AlarmEventDbSizeChanged;
import com.dbxtune.alarm.events.AlarmEventLongRunningTransaction;
import com.dbxtune.alarm.events.AlarmEventLowDbFreeSpace;
import com.dbxtune.alarm.events.AlarmEventLowLogFreeSpace;
import com.dbxtune.alarm.events.AlarmEventLowOsDiskFreeSpace;
import com.dbxtune.alarm.events.AlarmEventOldBackup;
import com.dbxtune.alarm.events.AlarmEventOldIncrementalBackup;
import com.dbxtune.alarm.events.AlarmEventOldTranLogBackup;
import com.dbxtune.alarm.events.sqlserver.AlarmEventAdrCleanupStuck;
import com.dbxtune.alarm.events.sqlserver.AlarmEventAdrPvsSizeHigh;
import com.dbxtune.alarm.events.sqlserver.AlarmEventDbNotInHadr;
import com.dbxtune.alarm.events.sqlserver.AlarmEventDbccCheckdbAge;
import com.dbxtune.alarm.events.sqlserver.AlarmEventHighVirtualLogFileCount;
import com.dbxtune.alarm.events.sqlserver.AlarmEventQueryStoreLowFreeSpace;
import com.dbxtune.alarm.events.sqlserver.AlarmEventQueryStoreUnexpectedState;
import com.dbxtune.backup.BackupCheck;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.cm.CmChartDescriptor;
import com.dbxtune.cm.CmHighlighterDescriptor;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CmSettingsHelper.MapNumberValidator;
import com.dbxtune.cm.CmSettingsHelper.RegExpInputValidator;
import com.dbxtune.cm.CmSummaryAbstract.ServerRole;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.sqlserver.gui.CmDatabasesPanel;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.graph.TrendGraphDataPoint;
import com.dbxtune.graph.TrendGraphDataPoint.LabelType;
import com.dbxtune.gui.DbSelectionForGraphsDialog;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.gui.TabularCntrPanel;
import com.dbxtune.pcs.PcsColumnOptions;
import com.dbxtune.pcs.PcsColumnOptions.ColumnType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.sql.conn.info.DbmsVersionInfoSqlServer;
import com.dbxtune.utils.CollectionUtils;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbxEnvironment;
import com.dbxtune.utils.SqlServerUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.Ver;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

/**
 * @author Goran Schwarz (goran_schwarz@hotmail.com)
 */
public class CmDatabases
extends CountersModel
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmDatabases.class.getSimpleName();
	public static final String   SHORT_NAME       = "Databases";
	public static final String   HTML_DESC        = 
		"<html>" +
		"Various information on a database level.<br>" +
		"<br>" +
		"<b>Note:</b><br>" +
		"Databases in the attached Graphs can be included or excluded<br>" +
		"Click button \"Set 'Graph' databases\"" +
		"<br><br>" +
		"Table Background colors:" +
		"<ul>" +
//		"    <li>LIGHT_BLUE/PURPLE - A Database backup is in progress</li>" +
		"    <li>YELLOW            - Has a long running transaction issued by a user.</li>" +
//		"    <li>PINK              - The transaction log for this database is filled to 90%, and will probably soon be full.</li>" +
//		"    <li>RED               - The transaction log for this database is <b>full</b> and users are probably suspended.</li>" +
		"</ul>" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_SERVER;
	public static final String   GUI_ICON_FILE    = "images/" + CM_NAME + ".png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {
			"CmDatabases", 
			"databases", 
			"dm_db_file_space_usage", 
			"dm_db_log_space_usage", 
			"dm_exec_sessions", 
			"dm_exec_connections", 
			"dm_tran_session_transactions", 
			"dm_tran_active_transactions", 
			"dm_exec_sql_text", 
			"dm_exec_query_plan", 
			"dm_os_volume_stats", 
			"backupset"};
	public static final String[] NEED_ROLES       = new String[] {"VIEW SERVER STATE", "CONNECT ANY DATABASE"};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final String[] PCT_COLUMNS      = new String[] {
			"LogSizeUsedPct", 
			"DataSizeUsedPct", 
			"LogOsDiskUsedPct", 
			"LogOsDiskFreePct", 
			"DataOsDiskUsedPct",
			"DataOsDiskFreePct",
			"QsUsedPct"
	};
	public static final String[] DIFF_COLUMNS     = new String[] {
			"DbSizeInMbDiff",
			"LogSizeInMbDiff",
			"DataSizeInMbDiff",
			"LogSizeUsedInMbDiff",
			"LogSizeFreeInMbDiff",
			"DataSizeUsedInMbDiff",
			"DataSizeFreeInMbDiff"
	};

	public static final boolean  NEGATIVE_DIFF_COUNTERS_TO_ZERO = false;
	public static final boolean  IS_SYSTEM_CM                   = true;
	public static final int      DEFAULT_POSTPONE_TIME          = 0;
//	public static final int      DEFAULT_QUERY_TIMEOUT          = CountersModel.DEFAULT_sqlQueryTimeout;
	public static final int      DEFAULT_QUERY_TIMEOUT          = 20;

	@Override public int     getDefaultPostponeTime()                 { return DEFAULT_POSTPONE_TIME; }
	@Override public int     getDefaultQueryTimeout()                 { return DEFAULT_QUERY_TIMEOUT; }
	@Override public boolean getDefaultIsNegativeDiffCountersToZero() { return NEGATIVE_DIFF_COUNTERS_TO_ZERO; }
	@Override public Type    getTemplateLevel()                       { return Type.MEDIUM; }

	/**
	 * FACTORY  method to create the object
	 */
	public static CountersModel create(ICounterController counterController, IGuiController guiController)
	{
		if (guiController != null && guiController.hasGUI())
			guiController.splashWindowProgress("Loading: Counter Model '" + CM_NAME + "'");

		return new CmDatabases(counterController, guiController);
	}

	public CmDatabases(ICounterController counterController, IGuiController guiController)
	{
		super(counterController, guiController,
				CM_NAME, GROUP_NAME, /*sql*/null, /*pkList*/null, 
				DIFF_COLUMNS, PCT_COLUMNS, MON_TABLES, 
				NEED_ROLES, NEED_CONFIG, NEED_SRV_VERSION, NEED_CE_VERSION, 
				NEGATIVE_DIFF_COUNTERS_TO_ZERO, IS_SYSTEM_CM, DEFAULT_POSTPONE_TIME);

		setDisplayName(SHORT_NAME);
		setDescription(HTML_DESC);

		setIconFile(GUI_ICON_FILE);

		setCounterController(counterController);
		setGuiController(guiController);
		
//		addDependsOnCm(CmXxx.CM_NAME); // CMspinlockSum must have been executed before this cm

		addTrendGraphs();
		
		CounterSetTemplates.register(this);
	}


	//------------------------------------------------------------
	// Implementation
	//------------------------------------------------------------
	private static final String  PROP_PREFIX                          = CM_NAME;

//	public static final String  PROPKEY_sample_spaceusage            = PROP_PREFIX + ".sample.spaceusage";
//	public static final boolean DEFAULT_sample_spaceusage            = false;

	public static final String  PROPKEY_sample_showplan              = PROP_PREFIX + ".sample.showplan";
	public static final boolean DEFAULT_sample_showplan              = true;
	
	public static final String  PROPKEY_sample_monSqlText            = PROP_PREFIX + ".sample.monSqltext";
	public static final boolean DEFAULT_sample_monSqlText            = true;

	@PropDoc(desc = "For the SPID with the oldest open transaction in a database: also get a summary of the locks it holds.")
	public static final String  PROPKEY_sample_locks                 = PROP_PREFIX + ".sample.locks";
	public static final boolean DEFAULT_sample_locks                 = true;

	@PropDoc(desc = "When composing SQL for 'database_query_store_options' use OPTION (RECOMPILE)")
	public static final String  PROPKEY_sql_useRecompile_databaseQueryStoreOptions = PROP_PREFIX + ".sql.use.recompile.database_query_store_options";
	public static final boolean DEFAULT_sql_useRecompile_databaseQueryStoreOptions = false;

//	public static final String  PROPKEY_spaceusageInMb               = PROP_PREFIX + ".sample.spaceusageInMb";
//	public static final boolean DEFAULT_spaceusageInMb               = false;
	

//	public static final String  PROPKEY_disable_spaceusage_onTimeout = PROP_PREFIX + ".disable.spaceusage.onTimeoutException";
//	public static final boolean DEFAULT_disable_spaceusage_onTimeout = true;
	
//	public static final String GRAPH_NAME_LOGSEMAPHORE_CONT  = "DbLogSemapContGraph";   //String x=GetCounters.CM_GRAPH_NAME__OPEN_DATABASES__LOGSEMAPHORE_CONT;
	public static final String GRAPH_NAME_DB_SIZE_MB         = "DbSizeMb";
	public static final String GRAPH_NAME_LOGSIZE_LEFT_MB    = "DbLogSizeLeftMbGraph";  //String x=GetCounters.CM_GRAPH_NAME__OPEN_DATABASES__LOGSIZE_LEFT;
	public static final String GRAPH_NAME_LOGSIZE_USED_MB    = "DbLogSizeUsedMbGraph";
	public static final String GRAPH_NAME_LOGSIZE_USED_PCT   = "DbLogSizeUsedPctGraph"; //String x=GetCounters.CM_GRAPH_NAME__OPEN_DATABASES__LOGSIZE_USED_PCT;
	public static final String GRAPH_NAME_LOGSIZE_MB         = "DbLogSizeMbGraph";      // Not that important... but for DbxCentral Space Prediction Report
	public static final String GRAPH_NAME_DATASIZE_LEFT_MB   = "DbDataSizeLeftMbGraph";
	public static final String GRAPH_NAME_DATASIZE_USED_MB   = "DbDataSizeUsedMbGraph";
	public static final String GRAPH_NAME_DATASIZE_USED_PCT  = "DbDataSizeUsedPctGraph";
	public static final String GRAPH_NAME_DATASIZE_MB        = "DbDataSizeMbGraph";      // Not that important... but for DbxCentral Space Prediction Report
//	public static final String GRAPH_NAME_OLDEST_TRAN_IN_SEC = "OldestTranInSecGraph";
	public static final String GRAPH_NAME_TEMPDB_USED_MB     = "TempdbUsedMbGraph";
	public static final String GRAPH_NAME_PVS_SIZE_MB        = "DbPvsSizeMb";            // ADR - Persistent Version Store size

	public static final String GRAPH_NAME_OS_DISK_FREE_MB    = "OsDiskFreeMb";
	public static final String GRAPH_NAME_OS_DISK_USED_MB    = "OsDiskUsedMb";
	public static final String GRAPH_NAME_OS_DISK_USED_PCT   = "OsDiskUsedPct";
	
	private void addTrendGraphs()
	{
		addTrendGraph(GRAPH_NAME_DB_SIZE_MB,
			"Database Size in MB",        // Menu CheckBox text
			"Database Size in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_LOGSIZE_LEFT_MB,
			"DB Transaction Log Space Available in MB",        // Menu CheckBox text
			"DB Transaction Log Space Available in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MIN_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_LOGSIZE_USED_MB,
			"DB Transaction Log Space Used in MB",        // Menu CheckBox text
			"DB Transaction Log Space Used in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_LOGSIZE_USED_PCT,
			"DB Transaction Log Space Used in PCT",     // Menu CheckBox text
			"DB Transaction Log Space Used in Percent (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_PERCENT, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			true,  // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_LOGSIZE_MB,
			"DB Transaction Log Space Size in MB",     // Menu CheckBox text
			"DB Transaction Log Space Size in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_DATASIZE_LEFT_MB,
			"DB Data Space Available in MB",        // Menu CheckBox text
			"DB Data Space Available in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MIN_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_DATASIZE_USED_MB,
			"DB Data Space Used in MB",     // Menu CheckBox text
			"DB Data Space Used in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false,  // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_DATASIZE_USED_PCT,
			"DB Data Space Used in PCT",     // Menu CheckBox text
			"DB Data Space Used in Percent (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_PERCENT, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			true,  // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_DATASIZE_MB,
			"DB Data Space Size in MB",        // Menu CheckBox text
			"DB Data Space Size in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_TEMPDB_USED_MB,
			"TempDB Space Used in MB",     // Menu CheckBox text
			"TempDB Space Used in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_PVS_SIZE_MB,
			"ADR Persistent Version Store (PVS) Size in MB",     // Menu CheckBox text
			"ADR Persistent Version Store (PVS) Size in MB, only databases with ADR (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null,
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			Ver.ver(2019), // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above
			-1);   // minimum height


		addTrendGraph(GRAPH_NAME_OS_DISK_FREE_MB,
			"DB OS Disk Space Available in MB",        // Menu CheckBox text
			"DB OS Disk Space Available in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MIN_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_OS_DISK_USED_MB,
			"DB OS Disk Space Used in MB",        // Menu CheckBox text
			"DB OS Disk Space Used in MB (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MB, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height

		addTrendGraph(GRAPH_NAME_OS_DISK_USED_PCT,
			"DB OS Disk Space Used in PCT",     // Menu CheckBox text
			"DB OS Disk Space Used in Percent (" + GROUP_NAME + "->" + SHORT_NAME + ")", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_PERCENT, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.SPACE,
			true,  // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height
	}

	@Override
	protected TabularCntrPanel createGui()
	{
		return new CmDatabasesPanel(this);
	}

	@Override
	public String[] getDependsOnConfigForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		return NEED_CONFIG;
	}

//	@Override
//	public void addMonTableDictForVersion(DbxConnection conn, long srvVersion, boolean isClusterEnabled)
//	{
//		try 
//		{
//			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
//			mtd.addColumn("monOpenDatabases", "CeDbRecoveryStatus", "<html>" +
//			                                                             "1 = The database is currently undergoing <B>node-failure</B> recovery.<br> " +
//			                                                             "0 = Normal, <B>not</B> in node-failure recovery." +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "AppendLogContPct",   "<html>" +
//			                                                             "Log Semaphore Contention in percent.<br> " +
//			                                                             "<b>Formula</b>: Pct = (AppendLogWaits / AppendLogRequests) * 100<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "LogDataIsMixed",     "<html>Data Pages and Log pages are mixed on some device(s).<br><b>Formula</b>: sysdatabases.status2 has bit 32768 (0x8000) set.</html>");
//			mtd.addColumn("monOpenDatabases", "DbSizeInMb",         "<html>Database size in MB</html>");
//			mtd.addColumn("monOpenDatabases", "LogSizeInMb",        "<html>" +
//			                                                             "Size in MB of the transaction log in the database. <br>" +
//			                                                             "<b>Formula</b>: This is simply grabbed by: sum(size) from sysusages where (segmap & 4) = 4<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "LogSizeUsedInMb",    "<html>" +
//			                                                             "How many MB have we used of the Transaction log.<br> " +
//			                                                             "<b>Formula</b>: LogSizeInMb - LogSizeFreeInMb<br>" +
//			                                                             "<b>Note 1</b>: This is the same formula as sp_helpdb 'dbname' uses to calculate space left.<br>" +
//			                                                             "<b>Note 2</b>: This might not work correct for databases with mixed data and log.<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "LogSizeUsedInMbDiff","<html>Same as column 'LogSizeUsedInMb', but just show the difference from previous sample.</html>");
//			mtd.addColumn("monOpenDatabases", "LogSizeFreeInMb",    "<html>" +
//			                                                             "How many MB have we got left in the Transaction log.<br> " +
//			                                                             "<b>Formula</b>: (lct_admin('logsegment_freepages',DBID)-lct_admin('reserved_for_rollbacks',DBID)) / (1024.0*1024.0/@@maxpagesize)<br>" +
//			                                                             "<b>Note 1</b>: This is the same formula as sp_helpdb 'dbname' uses to calculate space left.<br>" +
//			                                                             "<b>Note 2</b>: This might not work correct for databases with mixed data and log.<br>" +
//			                                                             "<b>Note 3</b>: If column 'TransactionLogFull' then 'LogSizeFreeInMb' is set to 0, this to prevent any faulty calculations or strange values from lct_admin().<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "LogSizeFreeInMbDiff","<html>Same as column 'LogSizeFreeInMb', but just show the difference from previous sample.</html>");
//			mtd.addColumn("monOpenDatabases", "LogSizeUsedPct",     "<html>" +
//			                                                            "How many percent have we <b>used</b> of the transaction log. near 100% = Full<br> " +
//			                                                            "<b>Formula</b>: Pct = 100.0 - ((oval_LogSizeFreeInMb / oval_LogSizeInMb) * 100.0)<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "DataSizeInMb",       "<html>" +
//			                                                            "Size in MB of the Data Portion in the database. <br>" +
//			                                                            "<b>Formula</b>: This is simply grabbed by: sum(size) from sysusages where (segmap & (2147483647-4)) > 0 -- meaning: all segments except 4, the logsegment<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "DataSizeUsedInMb",   "<html>" +
//			                                                            "How many MB have we used of the Data Area (everything with segmap not in 4 'logsegment').<br> " +
//			                                                            "<b>Formula</b>: DataSizeInMb - DataSizeFreeInMb<br>" +
//			                                                            "<b>Note 1</b>: This is the same formula as sp_helpdb 'dbname' uses to calculate space left.<br>" +
//			                                                            "<b>Note 2</b>: This might not work correct for databases with mixed data and log.<br>" +
//			                                                         "</html>");
//			mtd.addColumn("monOpenDatabases", "DataSizeUsedInMbDiff","<html>Same as column 'DataSizeUsedInMb', but just show the difference from previous sample.</html>");
//			mtd.addColumn("monOpenDatabases", "DataSizeFreeInMb",   "<html>" +
//			                                                            "How many MB have we got left in the Data Portion.<br> " +
//			                                                            "<b>Formula</b>: (select sum(curunreservedpgs(u.dbid, u.lstart, u.unreservedpgs)/(1024.0*1024.0/@@maxpagesize)) from master.dbo.sysusages u readpast where u.dbid = od.DBID and (segmap & (2147483647-4)) > 0) -- -- meaning: all segments except 4, the logsegment<br>" +
//			                                                            "<b>Note 1</b>: This is the same formula as sp_helpdb 'dbname' uses to calculate space left.<br>" +
//			                                                            "<b>Note 2</b>: This might not work correct for databases with mixed data and log.<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "DataSizeFreeInMbDiff","<html>Same as column 'DataSizeFreeInMb', but just show the difference from previous sample.</html>");
//			mtd.addColumn("monOpenDatabases", "DataSizeUsedPct",     "<html>" +
//			                                                            "How many percent have we <b>used</b> of the Data Portion. near 100% = Full<br> " +
//			                                                            "<b>Formula</b>: Pct = 100.0 - ((oval_DataSizeFreeInMb / oval_DataSizeInMb) * 100.0)<br>" +
//			                                                         "</html>");
//			mtd.addColumn("monOpenDatabases", "OldestTranStartTime","<html>" +
//			                                                            "Start time of the oldest open transaction in this database.<br> " +
//			                                                            "<b>Formula</b>: OldestTranStartTime = column: master.dbo.syslogshold.starttime<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "OldestTranInSeconds","<html>" +
//			                                                            "Number of seconds since the oldest open transaction in this database was started. <br> " +
//			                                                            "<b>Formula</b>: OldestTranInSeconds = datediff(ss, master.dbo.syslogshold.starttime, getdate())<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "OldestTranName",     "<html>" +
//			                                                            "Name of the oldest open transaction in this database.<br> " +
//			                                                            "<b>Formula</b>: OldestTranName = column: master.dbo.syslogshold.name<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "OldestTranSpid",     "<html>" +
//			                                                            "SPID, which is responsible for the oldest open transaction in this database<br> " +
//			                                                            "<b>Formula</b>: OldestTranSpid = column: master.dbo.syslogshold.spid<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "SPID",               "<html>" +
//			                                                            "<b>Note</b>: same column as <code>OldestTranSpid</code>, just as another label to enable right click menu in table<br>" +
//			                                                            "SPID, which is responsible for the oldest open transaction in this database<br> " +
//			                                                            "<b>Formula</b>: SPID = column: master.dbo.syslogshold.spid<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "OldestTranProg",     "<html>" +
//			                                                             "Application Name, which is resopnsible for the oldest open transaction in this database<br> " +
//			                                                             "<b>Formula</b>: OldestTranProg = (select p.program_name from master.dbo.sysprocesses p where p.spid = master.dbo.syslogshold.spid)<br>" +
//			                                                        "</html>");
//			mtd.addColumn("monOpenDatabases", "OldestTranPage",     "<html>" +
//			                                                            "Page number in the transaction log, which holds the oldest open transaction in this database.<br> " +
//			                                                            "<b>Note:</b> you can do: dbcc traceon(3604)  dbcc page(dbid, pagenum) to see the content of that page.<br> " +
//			                                                            "<b>Formula</b>: OldestTranProg = column: master.dbo.syslogshold.page<br>" +
//			                                                        "</html>");
//
//			mtd.addColumn("monOpenDatabases",  "SrvPageSize",    "ASE Servers page size (@@maxpagesize)");
//
//			mtd.addColumn("monOpenDatabases", "RawSpaceUsage",     
//					"<html>" +
//						"Returns metrics for space use in SAP ASE as a comma-separated string.<br> " +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
//						"<br>" +
//						"Below is a description from the SAP/Sybase manual" +
//						"<ul>" +
//						"  <li><code>reserved pages</code>   - number of pages reserved for an object, which may include index pages if you selected index IDs based on the input parameters</li>" +
//						"  <li><code>used pages</code>       - number of pages used by the object, which may include index pages if you selected index IDs based on the input parameters.<br>"
//						                                    + "The value for used pages that spaceusage returns when you specify index_id = 1 (that is, for all-pages clustered indexes) is the used page count for the index layer of the clustered index. However, the value the used_pages function returns when you specify index_id = 1 includes the used page counts for the data and the index layers.</li>" +
//						"  <li><code>data pages</code>       - number of data pages used by the object, which may include index pages if you selected index IDs based on the input parameters.</li>" +
//						"  <li><code>index pages</code>      - index pages � number of index-only pages, if the input parameters specified processing indexes on the objects. To determine the number of pages used for only the index-level pages, subtract the number of large object (LOB) pages from the number of index pages.</li>" +
//						"  <li><code>oam pages</code>        - number of OAM pages for all OAM chains, as selected by the input parameters.<br>"
//						                                    + "For example, if you specify:<br>"
//						                                    + "<code>spaceusage(database_id, object_id, index_id)</code><br>"
//						                                    + "oam pages indicates the number of OAM pages found for this index and any of its local index partitions. If you run spaceusage against a specific object, oam pages returns the amount of overhead for the extra pages used for this object�s space management.<br>"
//						                                    + "When you execute spaceusage for an <b>entire database</i>, oam pages returns the total overhead for the number of OAM pages needed to track space across all objects, and their off-row LOB columns.</li>" +
//						"  <li><code>allocation units</code> - number of allocation units that hold one or more extents for the specified object, index, or partition. allocation units indicates how many allocation units (or pages) Adaptive Server must scan while accessing all the pages of that object, index, or partition.<br>"
//						                                    + "When you run spaceusage against the <b>entire database</b>, allocation units returns the total number of allocation units reserving space for an object. However, because Adaptive Server can share allocation units across objects, this field might show a number greater than the total number of allocation units in the entire database.</li>" +
//						"  <li><code>row count</code>        - number of rows in the object or partition. spaceusage reports this row count as 0 when you specify the index_id parameter.</li>" +
//						"  <li><code>tables</code>           - total number of tables processed when you execute spaceusage and include only the database_id parameter (that is, when you are investigating space metrics for the entire database).</li>" +
//						"  <li><code>LOB pages</code>        - number of off-row large object pages for which the index ID is 255.<br>"
//						                                    + "LOB pages returns a nonzero value only when you use spaceusage to determine the space metrics for all indexes, or only the LOB index, on objects that contain off-row LOB data. LOB pages returns 0 when you use spaceusage to examine the space metrics only for tables (which have index IDs of 0).<br>"
//						                                    + "When you run spaceusage against the <b>entire database</b>, LOB pages displays the aggregate page counts for all LOB columns occupying off-row storage in all objects.</li>" +
//						"  <li><code>syslog pages</code>     - Currently, spaceusage does not report on syslogs</li>" +
//						"</ul>" +
//						"However, spaceusage does not report on tables that do not occupy space (for example, fake and proxy tables).<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "ReservedMb",
//					"<html>" +
//						"This is 'reserved pages' represented as MB instead of Pages, output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>reserved pages</code> - number of pages reserved for an object, which may include index pages if you selected index IDs based on the input parameters.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "UsedMb",
//					"<html>" +
//						"This is 'used pages' represented as MB instead of Pages, output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>used pages</code> - number of pages used by the object, which may include index pages if you selected index IDs based on the input parameters.<br>" +
//						"The value for used pages that spaceusage returns when you specify index_id = 1 (that is, for all-pages clustered indexes) is the used page count for the index layer of the clustered index. However, the value the used_pages function returns when you specify index_id = 1 includes the used page counts for the data and the index layers.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "UnUsedMb",
//					"<html>" +
//						"Calculate how many MB that are Un-Used.<br>" +
//						"<b>Formula</b>: (ReservedPages - UsedPages) / (1024*1024/@@maxpagesize)<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "DataMb",
//					"<html>" +
//						"This is 'data pages' represented as MB instead of Pages, output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>data pages</code> - number of data pages used by the object, which may include index pages if you selected index IDs based on the input parameters.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "DataMbReal",
//					"<html>" +
//						"Take away Index MB from the data pages and you get <i>actual</i> usage.<br>" +
//						"<b>Formula</b>: (DataPages - IndexPages) / (1024*1024/@@maxpagesize)<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "IndexMb",
//					"<html>" +
//						"This is 'index pages' represented as MB instead of Pages, output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>index pages</code> - index pages � number of index-only pages, if the input parameters specified processing indexes on the objects. To determine the number of pages used for only the index-level pages, subtract the number of large object (LOB) pages from the number of index pages.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "IndexMbReal",
//					"<html>" +
//						"Take away LOB pages from the index pages and you get <i>actual</i> usage.<br>" +
//						"<b>Formula</b>: (IndexPages - LobPages) / (1024*1024/@@maxpagesize)<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "LobMb",
//					"<html>" +
//						"This is 'LOB pages' represented as MB instead of Pages, output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>LOB pages</code> - number of off-row large object pages for which the index ID is 255.<br>" +
//                        "LOB pages returns a nonzero value only when you use spaceusage to determine the space metrics for all indexes, or only the LOB index, on objects that contain off-row LOB data. LOB pages returns 0 when you use spaceusage to examine the space metrics only for tables (which have index IDs of 0).<br>" +
//                        "When you run spaceusage against the <b>entire database</b>, LOB pages displays the aggregate page counts for all LOB columns occupying off-row storage in all objects.</li>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
//					"</html>");
//
//
//			mtd.addColumn("monOpenDatabases", "ReservedPages",
//					"<html>" +
//						"This is 'reserved pages' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>reserved pages</code> - number of pages reserved for an object, which may include index pages if you selected index IDs based on the input parameters.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this will be in MB, check column 'RawSpaceUsage' for the <i>raw</i> values.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "UsedPages",
//					"<html>" +
//						"This is 'used pages' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>used pages</code> - number of pages used by the object, which may include index pages if you selected index IDs based on the input parameters.<br>" +
//						"The value for used pages that spaceusage returns when you specify index_id = 1 (that is, for all-pages clustered indexes) is the used page count for the index layer of the clustered index. However, the value the used_pages function returns when you specify index_id = 1 includes the used page counts for the data and the index layers.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this will be in MB, check column 'RawSpaceUsage' for the <i>raw</i> values.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "UnUsedPages",
//					"<html>" +
//						"Calculate how many pages that are Un-Used.<br>" +
//						"<b>Formula</b>: ReservedPages - UsedPages<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "DataPages",
//					"<html>" +
//						"This is 'data pages' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>data pages</code> - number of data pages used by the object, which may include index pages if you selected index IDs based on the input parameters.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this will be in MB, check column 'RawSpaceUsage' for the <i>raw</i> values.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "DataPagesReal",
//					"<html>" +
//						"Take away Index pages from the data pages and you get <i>actual</i> usage.<br>" +
//						"<b>Formula</b>: DataPages - IndexPages<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "IndexPages",
//					"<html>" +
//						"This is 'index pages' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>index pages</code> - index pages � number of index-only pages, if the input parameters specified processing indexes on the objects. To determine the number of pages used for only the index-level pages, subtract the number of large object (LOB) pages from the number of index pages.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this will be in MB, check column 'RawSpaceUsage' for the <i>raw</i> values.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "IndexPagesReal",
//					"<html>" +
//						"Take away LOB pages from the index pages and you get <i>actual</i> usage.<br>" +
//						"<b>Formula</b>: IndexPages - LobPages<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "LobPages",
//					"<html>" +
//						"This is 'LOB pages' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>LOB pages</code> - number of off-row large object pages for which the index ID is 255.<br>" +
//                        "LOB pages returns a nonzero value only when you use spaceusage to determine the space metrics for all indexes, or only the LOB index, on objects that contain off-row LOB data. LOB pages returns 0 when you use spaceusage to examine the space metrics only for tables (which have index IDs of 0).<br>" +
//                        "When you run spaceusage against the <b>entire database</b>, LOB pages displays the aggregate page counts for all LOB columns occupying off-row storage in all objects.</li>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this will be in MB, check column 'RawSpaceUsage' for the <i>raw</i> values.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "Tables",
//					"<html>" +
//						"This is 'tables' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>tables</code> - total number of tables processed when you execute spaceusage and include only the database_id parameter (that is, when you are investigating space metrics for the entire database).<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this is <b>NOT</b> presenetd as MB.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "RowCountSum",
//					"<html>" +
//						"This is 'row count' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>row count</code> - number of rows in the object or partition. spaceusage reports this row count as 0 when you specify the index_id parameter.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this is <b>NOT</b> presenetd as MB.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "OamPages",
//					"<html>" +
//						"This is 'oam pages' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>oam pages</code> - number of OAM pages for all OAM chains, as selected by the input parameters.<br>" +
//						"For example, if you specify:<br>" +
//						"<code>spaceusage(database_id, object_id, index_id)</code><br>" +
//						"oam pages indicates the number of OAM pages found for this index and any of its local index partitions. If you run spaceusage against a specific object, oam pages returns the amount of overhead for the extra pages used for this object�s space management.<br>" +
//						"When you execute spaceusage for an <b>entire database</i>, oam pages returns the total overhead for the number of OAM pages needed to track space across all objects, and their off-row LOB columns.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this will be in MB, check column 'RawSpaceUsage' for the <i>raw</i> values.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "AllocationUnits",
//					"<html>" +
//						"This is 'allocation units' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>allocation units</code> - number of allocation units that hold one or more extents for the specified object, index, or partition. allocation units indicates how many allocation units (or pages) Adaptive Server must scan while accessing all the pages of that object, index, or partition.<br>" +
//						"When you run spaceusage against the <b>entire database</b>, allocation units returns the total number of allocation units reserving space for an object. However, because Adaptive Server can share allocation units across objects, this field might show a number greater than the total number of allocation units in the entire database.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this is <b>NOT</b> presenetd as MB.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "SyslogPages",
//					"<html>" +
//						"This is 'syslog pages' output from the function <code>spaceusage(dbid)</code>.<br>" +
//						"<code>syslog pages</code> - Currently, spaceusage does not report on syslogs.<br>" +
//						"<b>Formula</b>: function: spaceusage(dbid)<br>" +
////						"<b>Note</b>: if 'Spaceusage in MB' is checked, this will be in MB, check column 'RawSpaceUsage' for the <i>raw</i> values.<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "LastDbBackupAgeInHours",
//					"<html>" +
//						"Number of hours since last database backup/dump was done.<br>" +
//						"-1 if 'dump database...' has ever been done.<br>" +
//						"<b>Formula</b>: datediff(hour, x.BackupStartTime, getdate())<br>" +
//					"</html>");
//
//			mtd.addColumn("monOpenDatabases", "LastLogBackupAgeInHours",
//					"<html>" +
//						"Number of hours since last transaction log backup/dump was done.<br>" +
//						"-1 if 'dump tran...' has ever been done.<br>" +
//						"<b>Formula</b>: datediff(hour, x.LastTranLogDumpTime, getdate())<br>" +
//					"</html>");
//
//		}
//		catch (NameNotFoundException e) {/*ignore*/}
//	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try 
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();

			String cmName = this.getName();
			mtd.addTable(cmName, HTML_DESC);

			mtd.addColumn(cmName, "DBName"                      ,"<html>Name of the database</html>");
			mtd.addColumn(cmName, "database_id"                 ,"<html>ID of the database</html>");
			mtd.addColumn(cmName, "compatibility_level"         ,"<html>Integer corresponding to the version of SQL Server for which behavior is compatible. (same as sys.database.compatibility_level)</html>");
			mtd.addColumn(cmName, "user_access_desc"            ,"<html>User-access setting, MULTI_USER, SINGLE_USER , RESTRICTED_USER. (same as sys.database.compatibility_level)</html>");
			mtd.addColumn(cmName, "is_read_only"                ,"<html>Is database in read-only or read-write mode... (same as sys.database.is_read_only)</html>");
//			mtd.addColumn(cmName, "updateability"               ,"<html>Is database in read-only or read-write mode... Can be 'READ_ONLY' or 'READ_WRITE' (uses: sys.database.is_read_only)</html>");
			mtd.addColumn(cmName, "state_desc"                  ,"<html>Description of the database state: ONLINE, RESTORING, RECOVERING, RECOVERY_PENDING, SUSPECT, EMERGENCY, OFFLINE, COPYING, OFFLINE_SECONDARY (same as sys.database.state_desc)</html>");
			mtd.addColumn(cmName, "recovery_model_desc"         ,"<html>Description of recovery model selected: FULL, BULK_LOGGED, SIMPLE. (same as sys.database.recovery_model_desc)</html>");
			mtd.addColumn(cmName, "rcsi"                        ,"<html>Is RCSI (Read Comitted Snapshot Isolation) enabled on this database (same as MVCC -- Multi Version Concurrency Control on most other DBMS).<br> <code>ALTER DATABASE dbname SET READ_COMMITTED_SNAPSHOT ON/OFF</code><br> (column name sys.database.is_read_committed_snapshot_on)</html>");
			mtd.addColumn(cmName, "si_state"                    ,"<html>Is SI (Snapshot Isolation) enabled on this database (so you can '<b>opt-in</b>' on RCSI when you need it).<br> <code>ALTER DATABASE dbname SET ALLOW_SNAPSHOT_ISOLATION ON/OFF</code><br> (column name sys.database.snapshot_isolation_state_desc)</html>");
			mtd.addColumn(cmName, "adr"                         ,"<html>Is ADR (Accelerated Database Recovery) enabled on this database (you should also have RCSI enabled).<br> <code>ALTER DATABASE dbname SET ACCELERATED_DATABASE_RECOVERY ON/OFF</code><br> (column name sys.database.is_accelerated_database_recovery_on)<br>Note: From SQL Server 2019 and above.</html>");
			mtd.addColumn(cmName, "PvsSizeInMb"                 ,"<html>ADR: Size of the Persistent Version Store (PVS) in MB.<br>"
			                                                    + "The PVS is stored in the <b>data files of this database</b> (not in tempdb), so it is part of 'DataSizeUsedInMb'.<br>"
			                                                    + "If cleanup is held back (see 'PvsCleanupWait'), the PVS grows until the database is full.<br>"
			                                                    + "NULL if ADR is not enabled (and the PVS is empty).<br>"
			                                                    + "(column sys.dm_tran_persistent_version_store_stats.persistent_version_store_size_kb / 1024)</html>");
			mtd.addColumn(cmName, "PvsCleanupLagInMin"          ,"<html>ADR: For how many minutes PVS cleanup has been held back.<br>"
			                                                    + "The highest of:"
			                                                    + "<ul>"
			                                                    + "  <li>Minutes the transaction that holds back cleanup has been running (only if 60 seconds or more), see 'PvsCleanupWait'.</li>"
			                                                    + "  <li>Minutes since the PVS cleaner last finished (or since it started, if it is running now; or since SQL Server started, if it has not run yet).</li>"
			                                                    + "</ul>"
			                                                    + "The cleaner normally runs about once a minute, so 0 or 1 is normal.<br>"
			                                                    + "NULL if ADR is not enabled.</html>");
			mtd.addColumn(cmName, "PvsCleanupWait"              ,"<html>ADR: What holds back PVS cleanup (similar to 'log_reuse_wait_desc', but for the PVS).<br>"
			                                                    + "<ul>"
			                                                    + "  <li><code>NOTHING</code> - Cleanup works.</li>"
			                                                    + "  <li><code>ACTIVE_TRANSACTION: spid=#, sessionDb=x</code> - An open transaction (60 seconds or older) holds back cleanup. End it (commit/rollback/kill).</li>"
			                                                    + "  <li><code>ACTIVE_SNAPSHOT: spid=#, sessionDb=x</code> - A SNAPSHOT isolation transaction (60 seconds or older) holds back cleanup. <b>Note:</b> it can be in <b>any</b> database, also one without ADR.</li>"
			                                                    + "  <li><code>AG_SECONDARY</code> - A query on a readable secondary replica holds back cleanup on the primary.</li>"
			                                                    + "  <li><code>ABORTED_TRANSACTIONS: count=#</code> - Aborted (rolled back) transactions are waiting for the aborted version cleaner.</li>"
			                                                    + "  <li><code>CLEANER_RUNNING</code> - The PVS cleaner runs right now.</li>"
			                                                    + "  <li><code>CLEANER_NOT_YET_RUN</code> - The PVS cleaner has not run since SQL Server started.</li>"
			                                                    + "</ul>"
			                                                    + "Manual cleanup: <code>EXEC sys.sp_persistent_version_cleanup 'dbname'</code><br>"
			                                                    + "NULL if ADR is not enabled.</html>");
			mtd.addColumn(cmName, "db_scoped_nondefault_configs","<html>This is NON Default Scoped Database Configurations<br> (From sys.database_scoped_configurations)<br>Note: From SQL Server 2016 and above.</html>");
			mtd.addColumn(cmName, "ag_name"                     ,"<html>Availability Group Name</html>");
			mtd.addColumn(cmName, "ag_role"                     ,"<html>Availability Group Role</html>");
			mtd.addColumn(cmName, "ag_primary_server"           ,"<html>Primary Server of the Availability Group (null if none)</html>");
			mtd.addColumn(cmName, "DataFileGroupCount"          ,"<html>How many DATA <i>OS files</i> does the database consist of. Typically just ONE...</html>");
			mtd.addColumn(cmName, "DBOwner"                     ,"<html>Username that ownes the database</html>");
			mtd.addColumn(cmName, "log_reuse_wait"              ,"<html>Reuse of transaction log space depends on <i>this</i>, see 'log_reuse_wait_desc' for a text value (same as sys.database.log_reuse_wait)</html>");
			mtd.addColumn(cmName, "log_reuse_wait_desc"         ,"<html>Reuse of transaction log space depends on <i>this</i>, for example if 'LOG_BACKUP' = We need do a 'backup tran' before the tran log space can be truncated or re-used. (same as sys.database.log_reuse_wait_desc)</html>");

			mtd.addColumn(cmName, "DbSizeInMb"                  ,"<html>Total Allocated Size in MB of the database (both data and log). Note: there are probably free space within the total size. (see: 'DataSizeUsedPct/DataSizeUsedInMb/DataSizeFreeInMb' and 'LogSizeUsedPct/LogSizeUsedInMb/LogSizeFreeInMb')</html>");
			mtd.addColumn(cmName, "LogSizeInMb"                 ,"<html>Total Allocated Size of the transaction log.</html>");                                                         //  = log.totalLogSizeMb 
			mtd.addColumn(cmName, "DataSizeInMb"                ,"<html>Total Allocated Size of the <i>data</i> part.</html>");                                                        //   = data.totalDataSizeMb 
			mtd.addColumn(cmName, "LogSizeUsedPct"              ,"<html>How much of the allocated LOG space is actually used.</html>");                                                //   = log.usedLogSpaceInPct 
			mtd.addColumn(cmName, "DataSizeUsedPct"             ,"<html>How much of the allocated DATA space is actually used.</html>");                                               //   = data.usedDataPct 
			mtd.addColumn(cmName, "LogOsDiskUsedPct"            ,"<html>On the Operating System, where the LOG file(s) are located. How much space is <b>used</b>.</html>");           //   = osvLog.osUsedPct 
			mtd.addColumn(cmName, "DataOsDiskUsedPct"           ,"<html>On the Operating System, where the DATA file(s) are located. How much space is <b>used</b>.</html>");          //   = osvData.osUsedPct 

			mtd.addColumn(cmName, "vlf_count"                   ,"<html>How many Virtual Log Files does this database have.<br>"
					+ "Read more about VLF at https://red9.com/blog/sql-server-high-vlf-count/<br>"
					+ "<br>"
					+ "How many VLF is to high?"
					+ "<ul>"
					+ "   <li>Under 100   - You can ignore it</li>"
					+ "   <li>Between 100 and 200 - You can ignore, but better to fix</li>"
					+ "   <li>Above 400   - It's getting urgent, so fix it.</li>"
					+ "   <li>Above 600   - Slowdowns are happening, but it's not easy to diagnose these. So fix it.</li>"
					+ "   <li>above 5000  - Fix now!</li>"
					+ "</ul>"
					+ "</html>");
			mtd.addColumn(cmName, "LogSizeUsedInMb"             ,"<html>How much of the allocated LOG space is actually used.</html>");                                                //   = log.usedLogSpaceInMb 
			mtd.addColumn(cmName, "LogSizeFreeInMb"             ,"<html>How much of the allocated LOG space is NOT used.</html>");                                                     //   = log.totalLogSizeMb - log.usedLogSpaceInMb 
			mtd.addColumn(cmName, "LogSizeUsedInMbDiff"         ,"<html>Same as 'LogSizeUsedInMb', but this column is diff calculated to see how fast it grows/shrinks.</html>");      //   = log.usedLogSpaceInMb 
			mtd.addColumn(cmName, "LogSizeFreeInMbDiff"         ,"<html>Same as 'LogSizeFreeInMb', but this column is diff calculated to see how fast it grows/shrinks.</html>");      //   = log.totalLogSizeMb - log.usedLogSpaceInMb 

			mtd.addColumn(cmName, "LogOsDisk"                   ,"<html>Drive or <i>mount point</i> where the LOG files are located</html>");                                          //   = osvLog.volume_mount_point 
			mtd.addColumn(cmName, "LogOsDiskUsedPct"            ,"<html>How much of the Operating System <i>disk/mount point</i> are USED in Percent</html>");                         //   = osvLog.osUsedPct 
			mtd.addColumn(cmName, "LogOsDiskFreePct"            ,"<html>How much of the Operating System <i>disk/mount point</i> are FREE in Percent</html>");                         //   = osvLog.osFreePct 
			mtd.addColumn(cmName, "LogOsFileName"               ,"<html>Physical name on Operating System. <br>NOTE: Only the <b>first</b> file is visible here.</html>");             //   = osvLog.physical_name 
			mtd.addColumn(cmName, "LogFileName"                 ,"<html>SQL-Servers internal name if the <i>file</i>. <br>NOTE: Only the <b>first</b> file is visible here.</html>");  //   = osvLog.name 
			mtd.addColumn(cmName, "LogFileId"                   ,"<html>SQL-Servers internal ID of the <i>file</i>. <br>NOTE: Only the <b>first</b> file is visible here.</html>");    //   = osvLog.file_id 
			mtd.addColumn(cmName, "LogFileCount"                ,"<html>Number of LOG file(s). <br>NOTE: Only the <b>first</b> file is displayed in the tab, this would be number of files.</html>");    //   = osvLog.file_count 
			mtd.addColumn(cmName, "LogOsDiskUsedMb"             ,"<html>How much of the Operating System <i>disk/mount point</i> are USED in MB</html>");                              //   = osvLog.osUsedMb 
			mtd.addColumn(cmName, "LogOsDiskFreeMb"             ,"<html>How much of the Operating System <i>disk/mount point</i> are FREE in MB</html>");                              //   = osvLog.osFreeMb 
			mtd.addColumn(cmName, "LogNextGrowthSizeMb"         ,"<html>Next time the database needs to grow the LOG file on the Operating System, how many MB will we grow.</html>"); //   = osvLog.nextGrowSizeMb 

			mtd.addColumn(cmName, "DataSizeUsedInMb"            ,"<html>How much of the allocated DATA space is actually used.</html>");                                               //   = data.usedDataMb 
			mtd.addColumn(cmName, "DataSizeFreeInMb"            ,"<html>How much of the allocated DATA space is NOT used.</html>");                                                    //   = data.freeDataMb 
			mtd.addColumn(cmName, "DataSizeUsedInMbDiff"        ,"<html>Same as 'DataSizeUsedInMb', but this column is diff calculated to see how fast it grows/shrinks.</html>");     //   = data.usedDataMb 
			mtd.addColumn(cmName, "DataSizeFreeInMbDiff"        ,"<html>Same as 'DataSizeFreeInMb', but this column is diff calculated to see how fast it grows/shrinks.</html>");     //   = data.freeDataMb 

			mtd.addColumn(cmName, "DataOsDisk"                  ,"<html>Drive or <i>mount point</i> where the DATA files are located</html>");                                         //   = osvData.volume_mount_point 
			mtd.addColumn(cmName, "DataOsDiskUsedPct"           ,"<html>How much of the Operating System <i>disk/mount point</i> are USED in Percent</html>");                         //   = osvData.osUsedPct 
			mtd.addColumn(cmName, "DataOsDiskFreePct"           ,"<html>How much of the Operating System <i>disk/mount point</i> are FREE in Percent</html>");                         //   = osvData.osFreePct 
			mtd.addColumn(cmName, "DataOsFileName"              ,"<html>Physical name on Operating System. <br>NOTE: Only the <b>first</b> file is visible here.</html>");             //   = osvData.physical_name 
			mtd.addColumn(cmName, "DataFileName"                ,"<html>SQL-Servers internal name if the <i>file</i>. <br>NOTE: Only the <b>first</b> file is visible here.</html>");  //   = osvData.name 
			mtd.addColumn(cmName, "DataFileId"                  ,"<html>SQL-Servers internal ID if the <i>file</i>. <br>NOTE: Only the <b>first</b> file is visible here.</html>");    //   = osvData.file_id 
			mtd.addColumn(cmName, "DataFileCount"               ,"<html>Number of DATA file(s) available. <br>NOTE: Only the <b>first</b> file is displayed in the tab, this would be number of files.</html>");    //   = osvData.file_count 
			mtd.addColumn(cmName, "DataOsDiskUsedMb"            ,"<html>How much of the Operating System <i>disk/mount point</i> are USED in MB</html>");                              //   = osvData.osUsedMb 
			mtd.addColumn(cmName, "DataOsDiskFreeMb"            ,"<html>How much of the Operating System <i>disk/mount point</i> are FREE in MB</html>");                              //   = osvData.osFreeMb 
			mtd.addColumn(cmName, "DataNextGrowthSizeMb"        ,"<html>Next time the database needs to grow the DATA file on the Operating System, how many MB will we grow.</html>");//   = osvData.nextGrowSizeMb 

			mtd.addColumn(cmName, "OldestTranStartTime"         ,"<html>Start time of the oldest transaction in this database.</html>");                                               //   = oti.last_request_start_time 
			mtd.addColumn(cmName, "OldestTranWaitType"          ,"<html>What are the oldest transaction waiting for?</html>");                                                         //   = oti.wait_type 
			mtd.addColumn(cmName, "OldestTranECT"               ,"<html>Estimated Completion Time of the oldest transaction.</html>");                                                 //   = oti.estimated_completion_time 
			mtd.addColumn(cmName, "OldestTranInSeconds"         ,"<html>Seconds since the oldest transaction started.</html>");                                                        //   = datediff(second, oti.last_request_start_time, getdate()) 
			mtd.addColumn(cmName, "OldestTranName"              ,"<html>Name of the oldest transaction</html>");                                                                       //   = -1 
			mtd.addColumn(cmName, "OldestTranSpid"              ,"<html>What SPID is responsible or started the oldest transaction</html>");                                           //   = oti.session_id 
			mtd.addColumn(cmName, "OldestTranProg"              ,"<html>What <i>program name</i> is responsible or started the oldest transaction</html>");                            //   = oti.program_name 
			mtd.addColumn(cmName, "OldestTranUser"              ,"<html>Name of the <i>user</i> that is responsible or started the oldest transaction</html>");                        //   = oti.login_name 
			mtd.addColumn(cmName, "OldestTranHost"              ,"<html>Name of the <i>host</i> that is responsible or started the oldest transaction</html>");                        //   = oti.host_name 
			mtd.addColumn(cmName, "OldestTranHasSqlText"        ,"<html>SQL Text of the oldest open transaction</html>");                                                              //   = CASE WHEN oti.most_recent_sql_text is not null THEN convert(bit,1) ELSE convert(bit,0) END 
			mtd.addColumn(cmName, "OldestTranHasShowPlan"       ,"<html>Showplan Text of the oldest open transaction</html>");                                                         //   = CASE WHEN oti.plan_text            is not null THEN convert(bit,1) ELSE convert(bit,0) END 

			mtd.addColumn(cmName, "LastDbBackupTime"             ,"<html>Last Date/time a backup was done.</html>");                                                                    //   =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D') 
			mtd.addColumn(cmName, "LastDbBackupAgeInHours"       ,"<html>How many hours ago was the last backup taken.</html>");                                                        //   = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D'), -1) 
			mtd.addColumn(cmName, "LastIncDbBackupTime"          ,"<html>Last Date/time a incremental backup was done.</html>");                                                                    //   =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D') 
			mtd.addColumn(cmName, "LastIncDbBackupAgeInHours    ","<html>How many hours ago was the last incremental backup taken.</html>");                                                        //   = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D'), -1) 
			mtd.addColumn(cmName, "LastLogBackupTime"            ,"<html>Last Date/time a LOG backup was done.</html>");                                                                //   =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'L') 
			mtd.addColumn(cmName, "LastLogBackupAgeInHours"      ,"<html>How many hours ago was the last LOG backup taken.</html>");                                                    //   = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'L'), -1) 

			mtd.addColumn(cmName, "QsIsEnabled"                 ,"<html>If the Query Store is enabled on not for this database</html>"); 
			mtd.addColumn(cmName, "QsIsOk"                      ,"<html>If column '' and '' is in the same state, then this is true/yes, if it's NULL means that no entry was found in the table <i>dbname</i>.sys.database_query_store_options</html>"); 
			mtd.addColumn(cmName, "QsDesiredState"              ,"<html>Indicates the desired operation mode of Query Store, explicitly set by user.</html>"); 
			mtd.addColumn(cmName, "QsActualState"               ,"<html>Indicates the operation mode of Query Store. In addition to list of desired states required by the user, actual state can be an error state.</html>"); 
			mtd.addColumn(cmName, "QsMaxSizeInMb"               ,"<html>Maximum disk size for the Query Store in megabytes (MB)</html>"); 
			mtd.addColumn(cmName, "QsUsedSpaceInMb"             ,"<html>Size of Query Store on disk in megabytes.</html>"); 
			mtd.addColumn(cmName, "QsFreeSpaceInMb"             ,"<html>Free Space in Query Store before it gets full, and state will be set to <i>read-only</i>.</html>"); 
			mtd.addColumn(cmName, "QsUsedPct"                   ,"<html>How many Percent of the Query Store MAX Size have we used.</html>"); 
			mtd.addColumn(cmName, "QsReadOnlyReason"            ,"<html>When the <b>desired_state_desc</b> is READ_WRITE and the <b>actual_state_desc</b> is READ_ONLY, <b>readonly_reason</b> returns a bit map to indicate why the Query Store is in readonly mode."
			                                                    + "<ul>"
			                                                    + "   <li>1 - database is in read-only mode</li>"
			                                                    + "   <li>2 - database is in single-user mode</li>"
			                                                    + "   <li>4 - database is in emergency mode</li>"
			                                                    + "   <li>8 - database is secondary replica (applies to Always On and Azure SQL Database geo-replication). This value can be effectively observed only on readable secondary replicas</li>"
			                                                    + "   <li>65536 - the Query Store has reached the size limit set by the MAX_STORAGE_SIZE_MB option. For more information about this option, see ALTER DATABASE SET options (Transact-SQL)</li>"
			                                                    + "   <li>131072 - The number of different statements in Query Store has reached the internal memory limit. Consider removing queries that you do not need or upgrading to a higher service tier to enable transferring Query Store to read-write mode.</li>"
			                                                    + "   <li>262144 - Size of in-memory items waiting to be persisted on disk has reached the internal memory limit. Query Store will be in read-only mode temporarily until the in-memory items are persisted on disk.</li>"
			                                                    + "   <li>524288 - Database has reached disk size limit. Query Store is part of user database, so if there is no more available space for a database, that means that Query Store cannot grow further anymore.</li>"
			                                                    + "</ul>"
			                                                    + "To switch the Query Store operations mode back to read-write, see Verify Query Store is Collecting Query Data Continuously section of Best Practice with the Query Store."
			                                                    + "</html>"); 

			mtd.addColumn(cmName, "OldestTranSqlText"           ,"<html>SQL Text of the oldest open transaction</html>");                                                              //   = oti.most_recent_sql_text 
			mtd.addColumn(cmName, "OldestTranShowPlanText"      ,"<html>Showplan Text of the oldest open transaction</html>");                                                         //   = oti.plan_text 
			mtd.addColumn(cmName, "OldestTranLocks"             ,"<html>Summary of what locks this spid is using.</html>");                                                            //   = oti.plan_text 
			mtd.addColumn(cmName, "LastGoodCheckDbTime"         ,"<html>Timestamp when we last executed a successfull DBCC CHECKDB. <br>NOTE: only in 2016 SP2 and later.</html>"); 
			mtd.addColumn(cmName, "LastGoodCheckDbDays"         ,"<html>How many days since we executed a successfull DBCC CHECKDB. <br>NOTE: only in 2016 SP2 and later.</html>"); 
		}
		catch (NameNotFoundException e) 
		{
			_logger.warn("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e); 
		//	System.out.println("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e); 
		}
	}

	@Override
	public Map<String, PcsColumnOptions> getPcsColumnOptions()
	{
		Map<String, PcsColumnOptions> map = super.getPcsColumnOptions();

		// No settings in the super, create one, and set it at super
		if (map == null)
		{
			map = new HashMap<>();
			map.put("OldestTranSqlText"     , new PcsColumnOptions(ColumnType.DICTIONARY_COMPRESSION));
			map.put("OldestTranShowPlanText", new PcsColumnOptions(ColumnType.DICTIONARY_COMPRESSION));
//			map.put("OldestTranLocks"       , new PcsColumnOptions(ColumnType.DICTIONARY_COMPRESSION));

			// Set the map in the super
			setPcsColumnOptions(map);
		}

		return map;
	}

	// Present Database NAME instead of ID for PK tool-tip and sticky DisplayPK
	@Override
	public Map<String, String> getPkRewriteColumns()
	{
		return buildPkRewriteColumns(getPk(),
			"database_id", "DBName");
	}

	@Override
	public List<String> getPkForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		List <String> pkCols = new LinkedList<String>();

		pkCols.add("database_id");

		return pkCols;
	}

	/** Used by the: Create 'Offline Session' Wizard */
	@Override
	public List<CmSettingsHelper> getLocalSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		
		list.add(new CmSettingsHelper("Sample Showplan on Open Trans", PROPKEY_sample_showplan       , Boolean.class, conf.getBooleanProperty(PROPKEY_sample_showplan       , DEFAULT_sample_showplan   )    , DEFAULT_sample_showplan       , "Get sp_showplan on on SPID's that has an open transaction." ));
		list.add(new CmSettingsHelper("Sample SQL Text on Open Trans", PROPKEY_sample_monSqlText     , Boolean.class, conf.getBooleanProperty(PROPKEY_sample_monSqlText     , DEFAULT_sample_monSqlText )    , DEFAULT_sample_monSqlText     , "Get SQL Text (from monProcessSQLText) on on SPID's that has an open transaction" ));

		list.add(new CmSettingsHelper("Check Backups on Role"        , BackupCheck.PROPKEY_onRole    , String .class, conf.getProperty       (BackupCheck.PROPKEY_onRole    , BackupCheck.DEFAULT_onRole)    , BackupCheck.DEFAULT_onRole    , BackupCheck.DESCRIPTION_onRole, new BackupCheck.OnRoleInputValidator()));
		list.add(new CmSettingsHelper("Check Log Backups on Role"    , BackupCheck.PROPKEY_onRole_log, String .class, conf.getProperty       (BackupCheck.PROPKEY_onRole_log, BackupCheck.DEFAULT_onRole_log), BackupCheck.DEFAULT_onRole_log, "Same as 'Check Backups on Role', but for transaction log backups: 'primary', 'standby' or 'any'. Blank = same as 'Check Backups on Role'.", new BackupCheck.OnRoleLogInputValidator()));

		return list;
	}


//	@Override
//	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
//	{
//		DbmsVersionInfoSqlServer versionInfo = (DbmsVersionInfoSqlServer) conn.getDbmsVersionInfo();
//		
//		if (versionInfo.isAzureDb() || versionInfo.isAzureSynapseAnalytics())
//		{
//			return getSqlForVersion_azure(conn, versionInfo);
//		}
//		else
//		{
//			return getSqlForVersion_onPrem(conn, srvVersion, isAzure);
//		}
//	}
//
//	private String getSqlForVersion_azure(DbxConnection conn, DbmsVersionInfoSqlServer versionInfo)
//	{
//		return "not-yet-implemented";
//	}
//
//	private String getSqlForVersion_onPrem(DbxConnection conn, DbmsVersionInfo versionInfo)
//	{
//		return "not-yet-implemented";
//	}

//	@Override
//	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
//	{
//		// Table names are probably different in Normal SQL-Server and Azure SQL-Server
//		String dm_db_file_space_usage        = "sys.dm_db_file_space_usage";
//		String dm_db_log_space_usage         = "sys.dm_db_log_space_usage";
//		String dm_exec_sessions              = "sys.dm_exec_sessions";
//		String dm_exec_connections           = "sys.dm_exec_connections";
//		String dm_exec_requests              = "sys.dm_exec_requests";
//		String dm_tran_database_transactions = "sys.dm_tran_database_transactions";
//		String dm_tran_session_transactions  = "sys.dm_tran_session_transactions";
//		String dm_tran_active_transactions   = "sys.dm_tran_active_transactions";
//		String dm_exec_sql_text              = "sys.dm_exec_sql_text";
//		String dm_exec_query_plan            = "sys.dm_exec_query_plan";
//		String master_files                  = "sys.master_files";
//		String dm_os_volume_stats            = "sys.dm_os_volume_stats";
//		String databases                     = "sys.databases";
//		String backupset                     = "msdb.dbo.backupset";
//
//		// get Actual-Query-Plan instead of Estimated-QueryPlan
//		if (isDbmsOptionEnabled(DbmsOption.SQL_SERVER__LAST_QUERY_PLAN_STATS))
//		{
//			dm_exec_query_plan = "sys.dm_exec_query_plan_stats";
//		}
//
//		if (isAzure)
//		{
//			dm_db_file_space_usage       = "sys.dm_pdw_nodes_db_file_space_usage";
//			dm_db_log_space_usage        = "sys.dm_db_log_space_usage";               // same as Normal SQL-Server
//			dm_exec_sessions             = "sys.dm_pdw_nodes_exec_sessions";
//			dm_exec_connections          = "sys.dm_pdw_exec_connections";
//			dm_exec_requests             = "sys.dm_exec_requests";                    // same as Normal SQL-Server
//			dm_tran_session_transactions = "sys.dm_pdw_nodes_tran_session_transactions";
//			dm_tran_active_transactions  = "sys.dm_pdw_nodes_tran_active_transactions";
//			dm_exec_sql_text             = "sys.dm_exec_sql_text";                    // same as Normal SQL-Server
//			dm_exec_query_plan           = "sys.dm_exec_query_plan";                  // same as Normal SQL-Server
//			master_files                 = "sys.master_files";                        // same as Normal SQL-Server
//			dm_os_volume_stats           = "sys.dm_os_volume_stats";                  // same as Normal SQL-Server
//			databases                    = "sys.databases";                           // same as Normal SQL-Server
//			backupset                    = "msdb.dbo.backupset";                      // same as Normal SQL-Server
//		}
//
//		// Special thing for Azure SQL Database
//		DbmsVersionInfoSqlServer versionInfo = (DbmsVersionInfoSqlServer) conn.getDbmsVersionInfo();
//		if (versionInfo.isAzureDb() || versionInfo.isAzureSynapseAnalytics())
//		{
//			// NOTE: for Azure SQL Database, tempdb will have faulty 'devicename' and 'physical_name' (but lets fix that LATER)
//		}
//
//		// ----- SQL-Server 2012 and above
//		String availabilityGroupName          = "";
//		String availabilityGroupRole          = "";
//		String availabilityGroupPrimaryServer = "";
//		String whereAvailabilityGroup         = "";
//		
//		if (srvVersion >= Ver.ver(2012) || isAzure)
//		{
//			availabilityGroupName          = "    ,ag_name                  = (SELECT ag.name             FROM sys.availability_replicas ar JOIN sys.availability_groups                ag ON ar.group_id = ag.group_id  WHERE ar.replica_id  = d.replica_id) \n"; 
//			availabilityGroupRole          = "    ,ag_role                  = (SELECT ars.role_desc       FROM sys.dm_hadr_availability_replica_states ars                                                               WHERE ars.replica_id = d.replica_id) \n";
//			availabilityGroupPrimaryServer = "    ,ag_primary_server        = (SELECT ags.primary_replica FROM sys.availability_replicas ar JOIN sys.dm_hadr_availability_group_states ags ON ar.group_id = ags.group_id WHERE ar.replica_id  = d.replica_id) \n";
//			whereAvailabilityGroup         = "  OR d.replica_id is not null \n";
//		}
//
//		// ----- SQL-Server 2014 and above
//		String user_objects_deferred_dealloc_page_count = "0";
//		if (srvVersion >= Ver.ver(2014))
//		{
//			user_objects_deferred_dealloc_page_count = "user_objects_deferred_dealloc_page_count";
//		}
//
//		// ----- SQL-Server 2016 and above
//		String queryStoreCreateTempTable   = "";
//		String queryStoreColumns           = "";
//		String queryStoreJoin              = "";
//		String queryStoreDropTempTable1    = "";
//		String queryStoreDropTempTable2    = "";
//
//		if (srvVersion >= Ver.ver(2016))
//		{
//			queryStoreCreateTempTable   = "--------------------------- \n"
//			                            + "-- Query Store \n"
//			                            + "--------------------------- \n"
//			                            + "CREATE TABLE #queryStore (database_id int, is_enabled bit, state_is_ok varchar(3), desired_state_desc varchar(60), actual_state_desc varchar(60), max_storage_size_mb bigint, current_storage_size_mb bigint, usedPct numeric(10,1), readonly_reason int) \n"
//			                            + "INSERT INTO #queryStore \n"
//			                            + "EXEC sp_MSforeachdb ' \n"
//			                            + "SELECT /* ${cmCollectorName} */ \n"
//			                            + "     DB_ID(''?'')   as database_id \n"
//			                            + "    ,CASE WHEN (desired_state = 0 /*0=OFF*/ ) THEN cast(0 as bit) ELSE cast(1 as bit) END as is_enabled \n"
//			                            + "    ,CASE WHEN (desired_state = actual_state) THEN ''YES''        ELSE ''NO''         END as state_is_ok \n"
//			                            + "    ,desired_state_desc \n"
//			                            + "    ,actual_state_desc \n"
//			                            + "    ,max_storage_size_mb \n"
//			                            + "    ,current_storage_size_mb \n"
//			                            + "    ,cast(((current_storage_size_mb*1.0)/(max_storage_size_mb*1.0))*100.0 as numeric(10,1)) as usedPct \n"
//			                            + "    ,readonly_reason \n"
//			                            + "FROM [?].sys.database_query_store_options' \n"
//			                            + " \n";
//
//			queryStoreColumns           = "    ,QsIsEnabled              = qs.is_enabled \n"
//			                            + "    ,QsIsOk                   = qs.state_is_ok \n"
//			                            + "    ,QsDesiredState           = qs.desired_state_desc \n"
//			                            + "    ,QsActualState            = qs.actual_state_desc \n"
//			                            + "    ,QsMaxSizeInMb            = qs.max_storage_size_mb \n"
//			                            + "    ,QsUsedSpaceInMb          = qs.current_storage_size_mb \n"
//			                            + "    ,QsFreeSpaceInMb          = qs.max_storage_size_mb - qs.current_storage_size_mb \n"
//			                            + "    ,QsUsedPct                = qs.usedPct \n"
//			                            + "    ,QsReadOnlyReason         = qs.readonly_reason \n"
//			                            + "\n";
//
//			queryStoreJoin              = "LEFT OUTER JOIN #queryStore  qs     ON d.database_id = qs     .database_id \n";
//			queryStoreDropTempTable1    = "if (object_id('tempdb..#queryStore') is not null) drop table #queryStore \n";
//			queryStoreDropTempTable2    = "drop table #queryStore \n";
//		}
//
//		// ----- SQL-Server 2016, SP2 and above
//		String lastGoodCheckDbTime   = "";
//		String lastGoodCheckDbDays   = "";
//		if (srvVersion >= Ver.ver(2016,0,0, 2)) // 2016 SP2
//		{
//			lastGoodCheckDbTime += "\n";
//			lastGoodCheckDbTime += "    ,LastGoodCheckDbTime      = convert(datetime, DATABASEPROPERTYEX(d.Name, 'LastGoodCheckDbTime')) \n";
//			lastGoodCheckDbDays  = "    ,LastGoodCheckDbDays      = datediff(day, convert(datetime, DATABASEPROPERTYEX(d.Name, 'LastGoodCheckDbTime')), getdate()) \n";
//		}
//
//
//		//		String sql = ""
////			    + " \n"
////			    + "--------------------------- \n"
////			    + "-- DATA SIZE MB \n"
////			    + "--------------------------- \n"
////			    + "DECLARE @dataSizeMb TABLE (database_id int, fileGroupCount int, totalDataSizeMb numeric(12,1), usedDataMb numeric(12,1), freeDataMb numeric(12,1), usedDataPct numeric(5,1), freeDataPct numeric(5,1)) \n"
////			    + "INSERT INTO @dataSizeMb \n"
////			    + "EXEC sp_MSforeachdb ' \n"
////			    + "SELECT \n"
////			    + "     database_id \n"
////			    + "    ,fileGroupCount = count(*) \n"
////			    + "    ,totalMb        = sum(total_page_count) / 128.0 \n"
////			    + "    ,allocatedMb    = sum(allocated_extent_page_count) / 128.0 \n"
////			    + "    ,unallocatedMb  = sum(unallocated_extent_page_count) / 128.0 \n"
////			    + "    ,usedPct        = (sum(allocated_extent_page_count)  *1.0) / (sum(total_page_count)*1.0) * 100.0 \n"
////			    + "    ,freePct        = (sum(unallocated_extent_page_count)*1.0) / (sum(total_page_count)*1.0) * 100.0 \n"
////			    + "FROM [?]." + dm_db_file_space_usage + " GROUP BY database_id' \n"
////			    + " \n"
////			    + "--------------------------- \n"
////			    + "-- LOG SIZE MB \n"
////			    + "--------------------------- \n"
////			    + "DECLARE @logSizeMb TABLE (database_id int, totalLogSizeMb int, usedLogSpaceInMb int, usedLogSpaceInPct numeric(5,1), logSpaceInMbSinceLastBackup int) \n"
////			    + "INSERT INTO @logSizeMb \n"
////			    + "EXEC sp_MSforeachdb ' \n"
////			    + "SELECT \n"
////			    + "     database_id \n"
////			    + "    ,total_log_size_in_bytes/1024/1024 \n"
////			    + "    ,used_log_space_in_bytes/1024/1024 \n"
////			    + "    ,used_log_space_in_percent \n"
////			    + "    ,log_space_in_bytes_since_last_backup/1024/1024 \n"
////			    + "FROM [?]." + dm_db_log_space_usage + "' \n"
////			    + " \n"
////			    + "--------------------------- \n"
////			    + "-- Backup Info \n"
////			    + "--------------------------- \n"
////			    + "DECLARE @backupInfo TABLE (database_name nvarchar(128), type char(2), last_backup_finish_date datetime) \n"
////			    + "INSERT INTO @backupInfo \n"
////			    + "    SELECT \n"
////			    + "         bus.database_name \n"
////			    + "        ,bus.type \n"
////			    + "        ,last_backup_finish_date = MAX(bus.backup_finish_date) \n"
////			    + "    FROM msdb.dbo.backupset bus \n"
////			    + "    GROUP BY bus.database_name, bus.type \n"
////			    + "; --- we need a ';' here for SQL-Server to use the Table Variables in the below Statement \n"
////			    + " \n"
////			    + " \n"
////			    + "WITH \n"
//////			    + "--------------------------- \n"
//////			    + "-- Backup Info \n"
//////			    + "--------------------------- \n"
//////			    + "bi AS ( \n"
//////			    + "    SELECT \n"
//////			    + "         bus.database_name \n"
//////			    + "        ,bus.type \n"
//////			    + "        ,last_backup_finish_date = MAX(bus.backup_finish_date) \n"
//////			    + "    FROM " + backupset + " bus \n"
//////			    + "    GROUP BY bus.database_name, bus.type \n"
//////			    + "), \n"
////			    + "--------------------------- \n"
////			    + "-- Open Transaction Info \n"
////			    + "--------------------------- \n"
////			    + "oti AS ( \n"
////			    + "    SELECT --top 1 \n"
////			    + "         es.session_id \n"
////			    + "        ,es.database_id \n"
////			    + "        ,es.status \n"
////			    + "        ,es.program_name \n"
////			    + "        ,es.login_name \n"
////			    + "        ,es.host_name \n"
////			    + "        ,es.open_transaction_count \n"
////			    + "        ,es.last_request_start_time \n"
////			    + "        ,es.last_request_end_time \n"
////			    + "        ,er.statement_start_offset \n"
////			    + "        ,er.statement_end_offset \n"
////			    + "        ,er.wait_type \n"
////			    + "        ,er.estimated_completion_time \n"
//////			    + ",at.transaction_id \n"           // possibly to get active transaction, needs to be tested/investigated
//////			    + ",at.name AS tran_name \n"        // possibly to get active transaction, needs to be tested/investigated
//////			    + ",at.transaction_begin_time \n"   // possibly to get active transaction, needs to be tested/investigated
////				+ "        ,SUBSTRING(sql_text.text, er.statement_start_offset / 2,  \n"
////				+ "             ( CASE WHEN er.statement_end_offset = -1  \n"
////				+ "                    THEN DATALENGTH(sql_text.text)  \n"
////				+ "                    ELSE er.statement_end_offset  \n"
////				+ "               END - er.statement_start_offset ) / 2) AS most_recent_sql_text \n"
////			    + "        ,plan_text.query_plan as plan_text \n"
////			    + "        ,ROW_NUMBER() OVER (PARTITION BY es.database_id ORDER BY es.last_request_start_time) AS row_num \n"
////			    + "    FROM " + dm_exec_sessions + " es \n"
////			    + "    JOIN " + dm_exec_connections + " ec            ON es.session_id = ec.session_id \n"
////			    + "    LEFT OUTER JOIN " + dm_exec_requests + " er    ON er.session_id = es.session_id \n"
//////			    + "LEFT OUTER JOIN " + dm_tran_active_transactions + " at ON er.transaction_id = at.transaction_id \n"  // possibly to get active transaction, needs to be tested/investigated
////			    + "    OUTER APPLY " + dm_exec_sql_text + " (ec.most_recent_sql_handle) AS sql_text \n"
////			    + "    OUTER APPLY " + dm_exec_query_plan + " (er.plan_handle)          AS plan_text \n"
////			    + "    WHERE es.open_transaction_count > 0 \n"
////			    + "    --AND es.status = 'sleeping' \n"
////			    + "      AND es.is_user_process = 1 \n"
////			    + "), \n"
////			    + "--------------------------- \n"
////			    + "-- Operating System Volume DATA \n"
////			    + "--------------------------- \n"
////			    + "osvData as ( \n"
////			    + "    SELECT \n"
////			    + "         mf.database_id \n"
////			    + "        ,mf.file_id \n"
////			    + "        ,mf.size  as sizePg \n"
////			    + "        ,mf.size / 128 as sizeMb \n"
////			    + "        ,mf.max_size \n"
////			    + "        ,mf.growth \n"
////			    + "        ,mf.is_percent_growth \n"
////			    + "        , CASE WHEN mf.max_size = -1 AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW' \n"
////			    + "               WHEN mf.max_size = -1 AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW' \n"
////			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW   OK for MAX_SIZE' \n"
////			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW OK for MAX_SIZE' \n"
////			    + "               ELSE 0 \n"
////			    + "          END AS nextGrowSizeMb \n"
////			    + "        ,mf.type \n"
////			    + "        ,mf.type_desc \n"
////			    + "        ,mf.name \n"
////			    + "        ,mf.physical_name \n"
////			    + "        ,osv.volume_mount_point \n"
////			    + "        ,osv.logical_volume_name \n"
////			    + "        ,osv.total_bytes / 1024 / 1024                         AS osTotalMb \n"
////			    + "        ,osv.available_bytes / 1024 / 1024                     AS osFreeMb \n"
////			    + "        ,(osv.total_bytes - osv.available_bytes) / 1024 / 1024 AS osUsedMb \n" 
////			    + "        ,convert(numeric(5,1), (osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)           AS osFreePct \n"
////			    + "        ,convert(numeric(5,1), 100.0 - ((osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)) AS osUsedPct \n" 
////			    + "        ,ROW_NUMBER() OVER (PARTITION BY mf.database_id ORDER BY osv.available_bytes)               AS row_num \n"
////			    + "    FROM " + master_files + " AS mf \n"
////			    + "    CROSS APPLY " + dm_os_volume_stats + " (mf.database_id, mf.file_id) AS osv \n"
////			    + "    WHERE mf.type IN (0) /*0=ROWS, 0=LOG*/ \n"
////			    + "), \n"
////			    + "--------------------------- \n"
////			    + "-- Operating System Volume LOG \n"
////			    + "--------------------------- \n"
////			    + "osvLog as ( \n"
////			    + "    SELECT \n"
////			    + "         mf.database_id \n"
////			    + "        ,mf.file_id \n"
////			    + "        ,mf.size  as sizePg \n"
////			    + "        ,mf.size / 128 as sizeMb \n"
////			    + "        ,mf.max_size \n"
////			    + "        ,mf.growth \n"
////			    + "        ,mf.is_percent_growth \n"
////			    + "        , CASE WHEN mf.max_size = -1 AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW' \n"
////			    + "               WHEN mf.max_size = -1 AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW' \n"
////			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW   OK for MAX_SIZE' \n"
////			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW OK for MAX_SIZE' \n"
////			    + "               ELSE 0 \n"
////			    + "          END AS nextGrowSizeMb \n"
////			    + "        ,mf.type \n"
////			    + "        ,mf.type_desc \n"
////			    + "        ,mf.name \n"
////			    + "        ,mf.physical_name \n"
////			    + "        ,osv.volume_mount_point \n"
////			    + "        ,osv.logical_volume_name \n"
////			    + "        ,osv.total_bytes / 1024 / 1024                         AS osTotalMb \n"
////			    + "        ,osv.available_bytes / 1024 / 1024                     AS osFreeMb \n"
////			    + "        ,(osv.total_bytes - osv.available_bytes) / 1024 / 1024 AS osUsedMb \n" 
////			    + "        ,convert(numeric(5,1), (osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)           AS osFreePct \n"
////			    + "        ,convert(numeric(5,1), 100.0 - ((osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)) AS osUsedPct \n" 
////			    + "        ,ROW_NUMBER() OVER (PARTITION BY mf.database_id ORDER BY osv.available_bytes)               AS row_num \n"
////			    + "    FROM " + master_files + " AS mf \n"
////			    + "    CROSS APPLY " + dm_os_volume_stats + " (mf.database_id, mf.file_id) AS osv \n"
////			    + "    WHERE mf.type IN (1) /*0=ROWS, 0=LOG*/ \n"
////			    + ") \n"
////			    + "------------------------------- \n"
////			    + "-- The final select statement   \n"
////			    + "------------------------------- \n"
////			    + "SELECT \n"
////			    + "     DBName                   = d.Name \n"
////			    + "    ,d.database_id \n"
////			    + "    ,compatibility_level      = convert(int, d.compatibility_level) \n"
////			    + "    ,d.user_access_desc \n"
////			    + "    ,d.state_desc \n"
////			    + "    ,d.recovery_model_desc \n"
////			    + availabilityGroupName
////			    + availabilityGroupRole
////			    + availabilityGroupPrimaryServer
////			    + "    ,DataFileGroupCount       = data.fileGroupCount \n"
////			    + "    ,DBOwner                  = suser_name(d.owner_sid) \n"
////			    + "    ,d.log_reuse_wait \n"
////			    + "    ,d.log_reuse_wait_desc \n"
////			    + " \n"
////			    + "    ,DbSizeInMb               = data.totalDataSizeMb + log.totalLogSizeMb \n"
////			    + "    ,LogSizeInMb              = log.totalLogSizeMb \n"
////			    + "    ,DataSizeInMb             = data.totalDataSizeMb \n"
////			    + "    ,LogSizeUsedPct           = log.usedLogSpaceInPct \n"
////			    + "    ,DataSizeUsedPct          = data.usedDataPct \n"
//////			    + "    ,LogOsDiskUsedPct         = osvLog.osUsedPct \n"
//////			    + "    ,DataOsDiskUsedPct        = osvData.osUsedPct \n"
////			    + " \n"
////			    + "    ,LogSizeUsedInMb          = log.usedLogSpaceInMb \n"
////			    + "    ,LogSizeFreeInMb          = log.totalLogSizeMb - log.usedLogSpaceInMb \n"
////			    + "    ,LogSizeUsedInMbDiff      = log.usedLogSpaceInMb \n"
////			    + "    ,LogSizeFreeInMbDiff      = log.totalLogSizeMb - log.usedLogSpaceInMb \n"
////			    + " \n"
////			    + "    ,LogOsDisk                = osvLog.volume_mount_point \n"
////			    + "    ,LogOsDiskUsedPct         = osvLog.osUsedPct \n"
////			    + "    ,LogOsDiskFreePct         = osvLog.osFreePct \n"
////			    + "    ,LogOsFileName            = osvLog.physical_name \n"
////			    + "    ,LogFileName              = osvLog.name \n"
////			    + "    ,logFileId                = osvLog.file_id \n"
////			    + "    ,LogOsDiskUsedMb          = osvLog.osUsedMb \n"
////			    + "    ,LogOsDiskFreeMb          = osvLog.osFreeMb \n"
////			    + "    ,LogNextGrowthSizeMb      = osvLog.nextGrowSizeMb \n"
////			    + " \n"
////			    + "    ,DataSizeUsedInMb         = data.usedDataMb \n"
////			    + "    ,DataSizeFreeInMb         = data.freeDataMb \n"
////			    + "    ,DataSizeUsedInMbDiff     = data.usedDataMb \n"
////			    + "    ,DataSizeFreeInMbDiff     = data.freeDataMb \n"
////			    + " \n"
////			    + "    ,DataOsDisk               = osvData.volume_mount_point \n"
////			    + "    ,DataOsDiskUsedPct        = osvData.osUsedPct \n"
////			    + "    ,DataOsDiskFreePct        = osvData.osFreePct \n"
////			    + "    ,DataOsFileName           = osvData.physical_name \n"
////			    + "    ,DataFileName             = osvData.name \n"
////			    + "    ,DataFileId               = osvData.file_id \n"
////			    + "    ,DataOsDiskUsedMb         = osvData.osUsedMb \n"
////			    + "    ,DataOsDiskFreeMb         = osvData.osFreeMb \n"
////			    + "    ,DataNextGrowthSizeMb     = osvData.nextGrowSizeMb \n"
////			    + " \n"
//////			    + "--	,TransactionLogFull = -1 \n"
//////			    + " \n"
////			    + "    ,OldestTranStartTime      = oti.last_request_start_time \n"
////			    + "    ,OldestTranWaitType       = oti.wait_type \n"
////			    + "    ,OldestTranECT            = oti.estimated_completion_time \n"
////			    + "    ,OldestTranInSeconds      = datediff(second, oti.last_request_start_time, getdate()) \n"
////			    + "    ,OldestTranName           = -1 \n"
////			    + "    ,OldestTranSpid           = oti.session_id \n"
////			    + "    ,OldestTranProg           = oti.program_name \n"
////			    + "    ,OldestTranUser           = oti.login_name \n"
////			    + "    ,OldestTranHost           = oti.host_name \n"
//////			    + "--  ,OldestTranPage           = -1 \n"
//////			    + "--  ,OldestTranProcName       = -1 \n"
////			    + "    ,OldestTranHasSqlText     = CASE WHEN oti.most_recent_sql_text is not null THEN convert(bit,1) ELSE convert(bit,0) END \n"
////			    + "    ,OldestTranHasShowPlan    = CASE WHEN oti.plan_text            is not null THEN convert(bit,1) ELSE convert(bit,0) END \n"
////			    + " \n"
////				+ "    ,LastDbBackupTime         =         (SELECT bi.last_backup_finish_date                            FROM @backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D') \n"
////				+ "    ,LastDbBackupAgeInHours   = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM @backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D'), -1) \n"
////				+ "    ,LastLogBackupTime        =         (SELECT bi.last_backup_finish_date                            FROM @backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'L') \n"
////				+ "    ,LastLogBackupAgeInHours  = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM @backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'L'), -1) \n"
////			    + " \n"
////			    + "    ,OldestTranSqlText        = oti.most_recent_sql_text \n"
////			    + "    ,OldestTranShowPlanText   = oti.plan_text \n"
////			    + "FROM " + databases + " d \n"
////			    + "LEFT OUTER JOIN oti              ON d.database_id = oti    .database_id and oti.row_num = 1 \n"
////			    + "LEFT OUTER JOIN @dataSizeMb data ON d.database_id = data   .database_id \n"
////			    + "LEFT OUTER JOIN @logSizeMb   log ON d.database_id = log    .database_id \n"
////			    + "LEFT OUTER JOIN osvData          ON d.database_id = osvData.database_id and osvData.row_num = 1 \n"
////			    + "LEFT OUTER JOIN osvLog           ON d.database_id = osvLog .database_id and osvLog .row_num = 1 \n"
////			    + "WHERE has_dbaccess(d.name) != 0 \n"
////			    + whereAvailabilityGroup
////			    + " \n"
////			    + "";
//
//		String sql = ""
//			    + "-- Drop any of the old temporary tables if they still exists \n" 
//			    + "if (object_id('tempdb..#dataSizeMb') is not null) drop table #dataSizeMb \n" 
//			    + "if (object_id('tempdb..#logSizeMb')  is not null) drop table #logSizeMb  \n"
//			    + "if (object_id('tempdb..#backupInfo') is not null) drop table #backupInfo  \n"
//			    + "if (object_id('tempdb..#oti')        is not null) drop table #oti  \n"
//			    + "if (object_id('tempdb..#osvData')    is not null) drop table #osvData  \n"
//			    + "if (object_id('tempdb..#osvLog')     is not null) drop table #osvLog  \n"
//			    + queryStoreDropTempTable1
//			    + "go \n"
//			    + " \n"
//			    + "--------------------------- \n"
//			    + "-- DATA SIZE MB \n"
//			    + "--------------------------- \n"
//			    + "CREATE TABLE #dataSizeMb (database_id int, fileGroupCount int, totalDataSizeMb numeric(12,1), usedDataMb numeric(12,1), freeDataMb numeric(12,1), usedDataPct numeric(5,1), freeDataPct numeric(5,1)) \n"
//			    + "INSERT INTO #dataSizeMb \n"
//			    + "EXEC sp_MSforeachdb ' \n"
//			    + "SELECT /* ${cmCollectorName} */ \n"
//			    + "     database_id \n"
//			    + "    ,fileGroupCount = count(*) \n"
//			    + "    ,totalMb        = sum(total_page_count) / 128.0 \n"
//			    + "    ,allocatedMb    = sum(allocated_extent_page_count) / 128.0 \n"
//			    + "    ,unallocatedMb  = sum(unallocated_extent_page_count) / 128.0 \n"
//			    + "    ,usedPct        = (sum(allocated_extent_page_count)  *1.0) / (sum(total_page_count)*1.0) * 100.0 \n"
//			    + "    ,freePct        = (sum(unallocated_extent_page_count)*1.0) / (sum(total_page_count)*1.0) * 100.0 \n"
//			    + "FROM [?]." + dm_db_file_space_usage + " GROUP BY database_id' \n"
//			    + " \n"
//			    + "--------------------------- \n"
//			    + "-- LOG SIZE MB \n"
//			    + "--------------------------- \n"
//			    + "CREATE TABLE #logSizeMb (database_id int, totalLogSizeMb int, usedLogSpaceInMb int, usedLogSpaceInPct numeric(5,1), logSpaceInMbSinceLastBackup int) \n"
//			    + "INSERT INTO #logSizeMb \n"
//			    + "EXEC sp_MSforeachdb ' \n"
//			    + "SELECT /* ${cmCollectorName} */ \n"
//			    + "     database_id \n"
//			    + "    ,total_log_size_in_bytes/1024/1024 \n"
//			    + "    ,used_log_space_in_bytes/1024/1024 \n"
//			    + "    ,used_log_space_in_percent \n"
//			    + "    ,log_space_in_bytes_since_last_backup/1024/1024 \n"
//			    + "FROM [?]." + dm_db_log_space_usage + "' \n"
//			    + " \n"
//			    
//			    // Query Store (if 2016 or above)
//			    + queryStoreCreateTempTable
//			    
//			    + "--------------------------- \n"
//			    + "-- Backup Info \n"
//			    + "--------------------------- \n"
//			    + "    SELECT /* ${cmCollectorName} */ \n"
//			    + "         bus.database_name \n"
//			    + "        ,bus.type \n"
//			    + "        ,last_backup_finish_date = MAX(bus.backup_finish_date) \n"
//			    + "    INTO #backupInfo \n"
//			    + "    FROM " + backupset + " bus \n"
//			    + "    GROUP BY bus.database_name, bus.type \n"
//			    + " \n"
//			    + " \n"
//			    + "--------------------------- \n"
//			    + "-- Open Transaction Info \n"
//			    + "--------------------------- \n"
////add the below "somhow" to get TempdbUsageMb
////				"    ,TempdbUsageMb       = (select \n" + 
////				"                            CAST( ( \n" + // The below calculations also used in: CmTempdbSpidUsage
////				"                                        (user_objects_alloc_page_count - user_objects_dealloc_page_count - " + user_objects_deferred_dealloc_page_count + ") \n" + 
////				"                                      + (internal_objects_alloc_page_count - internal_objects_dealloc_page_count) \n" + 
////				"                                  ) / 128.0 AS decimal(12,1) \n" + 
////				"                                ) \n" + 
////				"                            from tempdb.sys.dm_db_session_space_usage ts \n" + 
////				"                            where ts.session_id = des.session_id \n" +
////				"                           ) \n" +
//			    
////			    + "    SELECT --top 1 \n"
////			    + "         es.session_id \n"
////			    + "        ,es.database_id \n"
////			    + "        ,es.status \n"
////			    + "        ,es.program_name \n"
////			    + "        ,es.login_name \n"
////			    + "        ,es.host_name \n"
////			    + "        ,es.open_transaction_count \n"
////			    
////			    + "        ,tat.transaction_id \n"
////			    + "        ,tat.name AS transaction_name  \n"
////			    + "        ,tat.transaction_begin_time \n"
////
////			    + "        ,es.last_request_start_time \n"
////			    + "        ,es.last_request_end_time \n"
////			    + "        ,er.statement_start_offset \n"
////			    + "        ,er.statement_end_offset \n"
////			    + "        ,er.wait_type \n"
////			    + "        ,er.estimated_completion_time \n"
////				+ "        ,SUBSTRING(sql_text.text, er.statement_start_offset / 2,  \n"
////				+ "             ( CASE WHEN er.statement_end_offset = -1  \n"
////				+ "                    THEN DATALENGTH(sql_text.text)  \n"
////				+ "                    ELSE er.statement_end_offset  \n"
////				+ "               END - er.statement_start_offset ) / 2 +2) AS most_recent_sql_text \n"
////			    + "        ,plan_text.query_plan as plan_text \n"
//////			    + "        ,ROW_NUMBER() OVER (PARTITION BY es.database_id ORDER BY es.last_request_start_time) AS row_num \n"
////			    + "        ,ROW_NUMBER() OVER (PARTITION BY es.database_id ORDER BY tat.transaction_begin_time) AS row_num \n"
////			    + "    INTO #oti \n"
////			    + "    FROM " + dm_exec_sessions + " es \n"
////			    + "    JOIN " + dm_exec_connections + " ec            ON es.session_id = ec.session_id \n"
////			    + "    LEFT OUTER JOIN " + dm_exec_requests + " er    ON er.session_id = es.session_id \n"
////			    + "    LEFT OUTER JOIN " + dm_tran_session_transactions + " tst ON es.session_id = tst.session_id \n"
////			    + "    LEFT OUTER JOIN " + dm_tran_active_transactions  + " tat ON tst.transaction_id = tat.transaction_id \n"
////			    + "    OUTER APPLY " + dm_exec_sql_text + " (ec.most_recent_sql_handle) AS sql_text \n"
////			    + "    OUTER APPLY " + dm_exec_query_plan + " (er.plan_handle)          AS plan_text \n"
////			    + "    WHERE es.open_transaction_count > 0 \n"
////			    + "    --AND es.status = 'sleeping' \n"
////			    + "      AND es.is_user_process = 1 \n"
////			    + "      AND es.session_id != @@spid \n"
////			    + "\n"
//			    + "    SELECT /* ${cmCollectorName} */ \n"
//			    + "         tst.session_id \n"
//			    + "        ,tdt.database_id \n"
//			    + "        ,es.status \n"
//			    + "        ,es.program_name \n"
//			    + "        ,es.login_name \n"
//			    + "        ,es.host_name \n"
//			    + "        ,es.open_transaction_count \n"
//			    + "\n"
//			    + "        ,tat.transaction_id \n"
//			    + "        ,tat.name AS transaction_name \n"
//			    + "        ,tat.transaction_begin_time \n"
//			    + "        ,tdt.database_transaction_begin_time \n"
//			    + "\n"
//			    + "        ,es.last_request_start_time \n"
//			    + "        ,es.last_request_end_time \n"
//			    + "        ,er.statement_start_offset \n"
//			    + "        ,er.statement_end_offset \n"
//			    + "        ,er.wait_type \n"
//			    + "        ,er.estimated_completion_time \n"
//			    + "        ,SUBSTRING(sql_text.text, er.statement_start_offset / 2, \n"
//			    + "             ( CASE WHEN er.statement_end_offset = -1 \n"
//			    + "                    THEN DATALENGTH(sql_text.text) \n"
//			    + "                    ELSE er.statement_end_offset \n"
//			    + "               END - er.statement_start_offset ) / 2 +2) AS most_recent_sql_text \n"
//			    + "        ,plan_text.query_plan as plan_text \n"
//			    + "        ,ROW_NUMBER() OVER (PARTITION BY tdt.database_id ORDER BY tdt.database_transaction_begin_time) AS row_num \n"
//			    + "        ,COUNT(*)     OVER (PARTITION BY tdt.database_id)                                              AS active_tran_count \n"
//			    + "    INTO #oti \n"
//			    + "    FROM " + dm_tran_database_transactions + "            tdt \n"
//			    + "    INNER JOIN      " + dm_tran_session_transactions + "             tst ON tdt.transaction_id = tst.transaction_id \n"
//			    + "    INNER JOIN      " + dm_tran_active_transactions  + "             tat ON tst.transaction_id = tat.transaction_id \n"
//			    + "    LEFT OUTER JOIN " + dm_exec_sessions             + "              es ON tst.session_id     =  es.session_id \n"
//			    + "    LEFT OUTER JOIN " + dm_exec_connections          + "              ec ON tst.session_id     =  ec.session_id \n"
//			    + "    LEFT OUTER JOIN " + dm_exec_requests             + "              er ON tst.session_id     =  er.session_id \n"
//			    + "    OUTER APPLY     " + dm_exec_sql_text   + "(ec.most_recent_sql_handle) AS sql_text \n"
//			    + "    OUTER APPLY     " + dm_exec_query_plan + "(er.plan_handle)            AS plan_text \n"
//			    + "\n"
//			    + "    WHERE tdt.database_transaction_begin_time IS NOT NULL \n"
//			    + "      AND tdt.database_transaction_type  = 1 /* 1=read/write transaction, 2=Read-only transaction, 3=System transaction */ \n"
//			    + "      AND tdt.database_transaction_log_record_count > 0 \n"
//			    + "      AND tst.session_id != @@spid \n"
//			    + "\n"
//
//			    + "--------------------------- \n"
//			    + "-- Operating System Volume DATA \n"
//			    + "--------------------------- \n"
//			    + "    SELECT /* ${cmCollectorName} */ \n"
//			    + "         mf.database_id \n"
//			    + "        ,mf.file_id \n"
//			    + "        ,mf.size  as sizePg \n"
//			    + "        ,mf.size / 128 as sizeMb \n"
//			    + "        ,mf.max_size \n"
//			    + "        ,mf.growth \n"
//			    + "        ,mf.is_percent_growth \n"
//			    + "        , CASE WHEN mf.max_size = -1 AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW' \n"
//			    + "               WHEN mf.max_size = -1 AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW' \n"
//			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW   OK for MAX_SIZE' \n"
//			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW OK for MAX_SIZE' \n"
//			    + "               ELSE 0 \n"
//			    + "          END AS nextGrowSizeMb \n"
//			    + "        ,mf.type \n"
//			    + "        ,mf.type_desc \n"
//			    + "        ,mf.name \n"
//			    + "        ,mf.physical_name \n"
//			    + "        ,osv.volume_mount_point \n"
//			    + "        ,osv.logical_volume_name \n"
//			    + "        ,osv.total_bytes / 1024 / 1024                         AS osTotalMb \n"
//			    + "        ,osv.available_bytes / 1024 / 1024                     AS osFreeMb \n"
//			    + "        ,(osv.total_bytes - osv.available_bytes) / 1024 / 1024 AS osUsedMb \n" 
//			    + "        ,convert(numeric(5,1), (osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)           AS osFreePct \n"
//			    + "        ,convert(numeric(5,1), 100.0 - ((osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)) AS osUsedPct \n" 
//			    + "        ,ROW_NUMBER() OVER (PARTITION BY mf.database_id ORDER BY osv.available_bytes)               AS row_num \n"
//			    + "        ,COUNT(*)     OVER (PARTITION BY mf.database_id)                                            AS file_count \n"
//			    + "    INTO #osvData \n"
//			    + "    FROM " + master_files + " AS mf \n"
//			    + "    CROSS APPLY " + dm_os_volume_stats + " (mf.database_id, mf.file_id) AS osv \n"
//			    + "    WHERE mf.type IN (0)   /* 0=ROWS, 1=LOG, 2=FILESTREAM */ \n"
//			    + "\n"
//			    + "--------------------------- \n"
//			    + "-- Operating System Volume LOG \n"
//			    + "--------------------------- \n"
//			    + "    SELECT /* ${cmCollectorName} */ \n"
//			    + "         mf.database_id \n"
//			    + "        ,mf.file_id \n"
//			    + "        ,mf.size  as sizePg \n"
//			    + "        ,mf.size / 128 as sizeMb \n"
//			    + "        ,mf.max_size \n"
//			    + "        ,mf.growth \n"
//			    + "        ,mf.is_percent_growth \n"
//			    + "        , CASE WHEN mf.max_size = -1 AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW' \n"
//			    + "               WHEN mf.max_size = -1 AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW' \n"
//			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW   OK for MAX_SIZE' \n"
//			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW OK for MAX_SIZE' \n"
//			    + "               ELSE 0 \n"
//			    + "          END AS nextGrowSizeMb \n"
//			    + "        ,mf.type \n"
//			    + "        ,mf.type_desc \n"
//			    + "        ,mf.name \n"
//			    + "        ,mf.physical_name \n"
//			    + "        ,osv.volume_mount_point \n"
//			    + "        ,osv.logical_volume_name \n"
//			    + "        ,osv.total_bytes / 1024 / 1024                         AS osTotalMb \n"
//			    + "        ,osv.available_bytes / 1024 / 1024                     AS osFreeMb \n"
//			    + "        ,(osv.total_bytes - osv.available_bytes) / 1024 / 1024 AS osUsedMb \n" 
//			    + "        ,convert(numeric(5,1), (osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)           AS osFreePct \n"
//			    + "        ,convert(numeric(5,1), 100.0 - ((osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)) AS osUsedPct \n" 
//			    + "        ,ROW_NUMBER() OVER (PARTITION BY mf.database_id ORDER BY osv.available_bytes)               AS row_num \n"
//			    + "        ,COUNT(*)     OVER (PARTITION BY mf.database_id)                                            AS file_count \n"
//			    + "    INTO #osvLog \n"
//			    + "    FROM " + master_files + " AS mf \n"
//			    + "    CROSS APPLY " + dm_os_volume_stats + " (mf.database_id, mf.file_id) AS osv \n"
//			    + "    WHERE mf.type IN (1)   /* 0=ROWS, 1=LOG, 2=FILESTREAM */ \n"
//			    + "go\n"
//			    + "\n"
//			    + "------------------------------- \n"
//			    + "-- The final select statement   \n"
//			    + "------------------------------- \n"
//			    + "SELECT /* ${cmCollectorName} */ \n"
//			    + "     DBName                   = d.Name \n"
//			    + "    ,d.database_id \n"
//			    + "    ,compatibility_level      = convert(int, d.compatibility_level) \n"
//			    + "    ,d.user_access_desc \n"
//			    + "    ,d.state_desc \n"
//			    + "    ,d.recovery_model_desc \n"
//			    + availabilityGroupName
//			    + availabilityGroupRole
//			    + availabilityGroupPrimaryServer
//			    + "    ,DataFileGroupCount       = data.fileGroupCount \n"
//			    + "    ,DBOwner                  = suser_name(d.owner_sid) \n"
//			    + "    ,d.log_reuse_wait \n"
//			    + "    ,d.log_reuse_wait_desc \n"
//			    + " \n"
//			    + "    ,DbSizeInMb               = data.totalDataSizeMb + log.totalLogSizeMb \n"
//			    + "    ,LogSizeInMb              = log.totalLogSizeMb \n"
//			    + "    ,DataSizeInMb             = data.totalDataSizeMb \n"
//			    + "    ,LogSizeUsedPct           = log.usedLogSpaceInPct \n"
//			    + "    ,DataSizeUsedPct          = data.usedDataPct \n"
////			    + "    ,LogOsDiskUsedPct         = osvLog.osUsedPct \n"
////			    + "    ,DataOsDiskUsedPct        = osvData.osUsedPct \n"
//			    + " \n"
//			    + "    ,LogSizeUsedInMb          = log.usedLogSpaceInMb \n"
//			    + "    ,LogSizeFreeInMb          = log.totalLogSizeMb - log.usedLogSpaceInMb \n"
//			    + "    ,LogSizeUsedInMbDiff      = log.usedLogSpaceInMb \n"
//			    + "    ,LogSizeFreeInMbDiff      = log.totalLogSizeMb - log.usedLogSpaceInMb \n"
//			    + " \n"
//			    + "    ,LogOsDisk                = osvLog.volume_mount_point \n"
//			    + "    ,LogOsDiskUsedPct         = osvLog.osUsedPct \n"
//			    + "    ,LogOsDiskFreePct         = osvLog.osFreePct \n"
//			    + "    ,LogOsFileName            = osvLog.physical_name \n"
//			    + "    ,LogFileName              = osvLog.name \n"
//			    + "    ,LogFileId                = osvLog.file_id \n"
//			    + "    ,LogFileCount             = osvLog.file_count \n"
//			    + "    ,LogOsDiskUsedMb          = osvLog.osUsedMb \n"
//			    + "    ,LogOsDiskFreeMb          = osvLog.osFreeMb \n"
//			    + "    ,LogNextGrowthSizeMb      = osvLog.nextGrowSizeMb \n"
//			    + " \n"
//			    + "    ,DataSizeUsedInMb         = data.usedDataMb \n"
//			    + "    ,DataSizeFreeInMb         = data.freeDataMb \n"
//			    + "    ,DataSizeUsedInMbDiff     = data.usedDataMb \n"
//			    + "    ,DataSizeFreeInMbDiff     = data.freeDataMb \n"
//			    + " \n"
//			    + "    ,DataOsDisk               = osvData.volume_mount_point \n"
//			    + "    ,DataOsDiskUsedPct        = osvData.osUsedPct \n"
//			    + "    ,DataOsDiskFreePct        = osvData.osFreePct \n"
//			    + "    ,DataOsFileName           = osvData.physical_name \n"
//			    + "    ,DataFileName             = osvData.name \n"
//			    + "    ,DataFileId               = osvData.file_id \n"
//			    + "    ,DataFileCount            = osvData.file_count \n"
//			    + "    ,DataOsDiskUsedMb         = osvData.osUsedMb \n"
//			    + "    ,DataOsDiskFreeMb         = osvData.osFreeMb \n"
//			    + "    ,DataNextGrowthSizeMb     = osvData.nextGrowSizeMb \n"
//			    + " \n"
////			    + "--	,TransactionLogFull = -1 \n"
////			    + " \n"
////			    + "    ,OldestTranStartTime      = oti.last_request_start_time \n"
//			    + "    ,OldestTranStartTime      = oti.transaction_begin_time \n"
//			    + "    ,OldestTranWaitType       = oti.wait_type \n"
//			    + "    ,OldestTranECT            = oti.estimated_completion_time \n"
////			    + "    ,OldestTranInSeconds      = datediff(second, oti.last_request_start_time, getdate()) \n"
//			    + "    ,OldestTranInSeconds      = datediff(second, oti.transaction_begin_time, getdate()) \n"
//			    + "    ,OldestTranName           = oti.transaction_name \n"
//			    + "    ,OldestTranId             = oti.transaction_id \n"
//			    + "    ,OldestTranSpid           = oti.session_id \n"
//				+ "    ,OldestTranTempdbUsageMb  = (select \n" 
//				+ "                                 CAST( ( \n"  // The below calculations also used in: CmTempdbSpidUsage
//				+ "                                             (ts.user_objects_alloc_page_count - ts.user_objects_dealloc_page_count - " + user_objects_deferred_dealloc_page_count + ") \n"  
//				+ "                                           + (ts.internal_objects_alloc_page_count - ts.internal_objects_dealloc_page_count) \n" 
//				+ "                                       ) / 128.0 AS decimal(12,1) \n" 
//				+ "                                     ) \n" 
//				+ "                                 from tempdb.sys.dm_db_session_space_usage ts \n" 
//				+ "                                 where ts.session_id = oti.session_id \n"
//				+ "                                ) \n"
////Possibly move above (OldestTranTempdbUsageMb) to section; "oti"
//			    + "    ,OldestTranProg           = oti.program_name \n"
//			    + "    ,OldestTranUser           = oti.login_name \n"
//			    + "    ,OldestTranHost           = oti.host_name \n"
////			    + "--  ,OldestTranPage           = -1 \n"
////			    + "--  ,OldestTranProcName       = -1 \n"
//			    + "    ,OldestTranHasSqlText     = CASE WHEN oti.most_recent_sql_text is not null THEN convert(bit,1) ELSE convert(bit,0) END \n"
//			    + "    ,OldestTranHasLocks       = convert(bit,0) \n"
//			    + "    ,OldestTranHasShowPlan    = CASE WHEN oti.plan_text            is not null THEN convert(bit,1) ELSE convert(bit,0) END \n"
//			    + " \n"
//				+ "    ,LastDbBackupTime          =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D') \n"
//				+ "    ,LastDbBackupAgeInHours    = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'D'), -1) \n"
//				+ "    ,LastIncDbBackupTime       =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'I') \n"
//				+ "    ,LastIncDbBackupAgeInHours = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'I'), -1) \n"
//				+ "    ,LastLogBackupTime         =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'L') \n"
//				+ "    ,LastLogBackupAgeInHours   = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.type = 'L'), -1) \n"
//			    + lastGoodCheckDbTime
//			    + lastGoodCheckDbDays
//			    + " \n"
//			    + queryStoreColumns
//			    + "    ,OldestTranSqlText        = oti.most_recent_sql_text \n"
//			    + "    ,OldestTranLocks          = convert(varchar(max), null) \n" // NOTE: This will be deferred and fetched at: localCalculation()
//			    + "    ,OldestTranShowPlanText   = oti.plan_text \n"
//			    + "FROM " + databases + " d \n"
//			    + "LEFT OUTER JOIN #oti            oti ON d.database_id = oti    .database_id and oti.row_num = 1 \n"
//			    + "LEFT OUTER JOIN #dataSizeMb    data ON d.database_id = data   .database_id \n"
//			    + "LEFT OUTER JOIN #logSizeMb      log ON d.database_id = log    .database_id \n"
//			    + "LEFT OUTER JOIN #osvData    osvData ON d.database_id = osvData.database_id and osvData.row_num = 1 \n"
//			    + "LEFT OUTER JOIN #osvLog      osvLog ON d.database_id = osvLog .database_id and osvLog .row_num = 1 \n"
//			    + queryStoreJoin
//			    + "WHERE has_dbaccess(d.name) != 0 \n"
//			    + whereAvailabilityGroup
//			    + "go \n"
//			    + " \n"
//			    + "-- Drop temporary tables \n" 
//			    + "drop table #dataSizeMb \n" 
//			    + "drop table #logSizeMb  \n"
//			    + "drop table #backupInfo  \n"
//			    + "drop table #oti  \n"
//			    + "drop table #osvData  \n"
//			    + "drop table #osvLog  \n"
//			    + queryStoreDropTempTable2
//			    + "go \n"
//			    + "";
//
//		return sql;
//	}

	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		DbmsVersionInfoSqlServer ssVersionInfo = (DbmsVersionInfoSqlServer) versionInfo;
		long srvVersion = ssVersionInfo.getLongVersion();

		// Table names are probably different in Normal SQL-Server and Azure SQL-Server
//		String dm_db_file_space_usage        = "sys.dm_db_file_space_usage";
		String dm_db_log_space_usage         = "sys.dm_db_log_space_usage";
		String dm_exec_sessions              = "sys.dm_exec_sessions";
		String dm_exec_connections           = "sys.dm_exec_connections";
		String dm_exec_requests              = "sys.dm_exec_requests";
		String dm_tran_database_transactions = "sys.dm_tran_database_transactions";
		String dm_tran_session_transactions  = "sys.dm_tran_session_transactions";
		String dm_tran_active_transactions   = "sys.dm_tran_active_transactions";
		String dm_exec_sql_text              = "sys.dm_exec_sql_text";
		String dm_exec_query_plan            = "sys.dm_exec_query_plan";
		String master_files                  = "sys.master_files";
		String dm_os_volume_stats            = "sys.dm_os_volume_stats";
		String databases                     = "sys.databases";
		String backupset                     = "msdb.dbo.backupset";

		// get Actual-Query-Plan instead of Estimated-QueryPlan
		if (isDbmsOptionEnabled(DbmsOption.SQL_SERVER__LAST_QUERY_PLAN_STATS))
		{
			dm_exec_query_plan = "sys.dm_exec_query_plan_stats";
		}

//		if (isAzure)
//		{
//			dm_db_file_space_usage       = "sys.dm_pdw_nodes_db_file_space_usage";
//			dm_db_log_space_usage        = "sys.dm_db_log_space_usage";               // same as Normal SQL-Server
//			dm_exec_sessions             = "sys.dm_pdw_nodes_exec_sessions";
//			dm_exec_connections          = "sys.dm_pdw_exec_connections";
//			dm_exec_requests             = "sys.dm_exec_requests";                    // same as Normal SQL-Server
//			dm_tran_session_transactions = "sys.dm_pdw_nodes_tran_session_transactions";
//			dm_tran_active_transactions  = "sys.dm_pdw_nodes_tran_active_transactions";
//			dm_exec_sql_text             = "sys.dm_exec_sql_text";                    // same as Normal SQL-Server
//			dm_exec_query_plan           = "sys.dm_exec_query_plan";                  // same as Normal SQL-Server
//			master_files                 = "sys.master_files";                        // same as Normal SQL-Server
//			dm_os_volume_stats           = "sys.dm_os_volume_stats";                  // same as Normal SQL-Server
//			databases                    = "sys.databases";                           // same as Normal SQL-Server
//			backupset                    = "msdb.dbo.backupset";                      // same as Normal SQL-Server
//		}
		
		// T-SQL Variables (using a cursor to get database context, see: sql_cursorLoopAllDbs)
		String sql_topDeclareSqlVariables = ""
			    + "\n"
				+ "/** declare some variables **/ \n"
			    + "declare @c_dbname        sysname \n"
			    + "declare @c_dbcompat_lvl  int \n"
			    + "declare @sql_execFull    nvarchar(max) = '' \n"
			    + "declare @sql_dataSizeMb  varchar(max) = '' \n"
			    + "declare @sql_logSizeMb   varchar(max) = '' \n"
			    + "declare @sql_queryStore  varchar(max) = '' \n"
			    + "declare @sql_dbScopeCfg  varchar(max) = '' \n"
			    + "";
		
		// Get DB Size Information (using a cursor to get database context, see: sql_cursorLoopAllDbs)
		String sql_dataSizeMb = ""
			    + "\n"
			    + "\n"
			    + "--------------------------- \n"
			    + "-- DATA SIZE MB \n"
			    + "--------------------------- \n"
			    + "CREATE TABLE #dataSizeMb (database_id int, fileGroupCount int, totalDataSizeMb numeric(12,1), usedDataMb numeric(12,1), freeDataMb numeric(12,1), usedDataPct numeric(5,1), freeDataPct numeric(5,1)) \n"
			    + "set @sql_dataSizeMb = ' \n"
			    + ";WITH dbsize AS ( /*  ${cmCollectorName} */ \n"
			    + "    SELECT \n"
			    + "         database_id    = DB_ID() \n"
			    + "        ,fileGroupCount = COUNT(*) \n"
			    + "        ,totalMb        = SUM(size) / 128.0 \n"
			    + "        ,allocatedMb    = SUM(CAST(FILEPROPERTY(name, ''SpaceUsed'') AS bigint) / 128.0) \n"
			    + "        ,unallocatedMb  = SUM(size / 128.0) - SUM(CAST(FILEPROPERTY(name, ''SpaceUsed'') AS bigint) / 128.0) \n"
			    + "    FROM sys.database_files \n"
			    + "    WHERE type_desc IN (''ROWS'') \n"
			    + ") \n"
			    + "INSERT INTO #dataSizeMb \n"
			    + "SELECT \n"
			    + "     database_id \n"
			    + "    ,fileGroupCount \n"
			    + "    ,totalMb \n"
			    + "    ,allocatedMb \n"
			    + "    ,unallocatedMb \n"
			    + "    ,usedPct        = allocatedMb   / totalMb * 100.0 \n"
			    + "    ,freePct        = unallocatedMb / totalMb * 100.0 \n"
			    + "FROM dbsize; \n"
			    + "' \n"
			    + "";
		
		// Get LOG Size Information (using a cursor to get database context, see: sql_cursorLoopAllDbs)
		String sql_logSizeMb = ""
			    + "\n"
			    + "\n"
			    + "--------------------------- \n"
			    + "-- LOG SIZE MB \n"
			    + "--------------------------- \n"
			    + "CREATE TABLE #logSizeMb (database_id int, totalLogSizeMb int, usedLogSpaceInMb int, usedLogSpaceInPct numeric(5,1), logSpaceInMbSinceLastBackup int) \n"
			    + "set @sql_logSizeMb = ' \n"
			    + "INSERT INTO #logSizeMb \n"
			    + "SELECT /*  ${cmCollectorName} */ \n"
			    + "     database_id \n"
			    + "    ,total_log_size_in_bytes/1024/1024 \n"
			    + "    ,used_log_space_in_bytes/1024/1024 \n"
			    + "    ,used_log_space_in_percent \n"
			    + "    ,log_space_in_bytes_since_last_backup/1024/1024 \n"
			    + "FROM " + dm_db_log_space_usage + "; \n"
			    + "' \n"
			    + "";

		// Get Query Store Information (using a cursor to get database context, see: sql_cursorLoopAllDbs)
		String sql_queryStore = "";
		if (srvVersion >= Ver.ver(2016))
		{
			String optionRecompile = "";
			if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_sql_useRecompile_databaseQueryStoreOptions, DEFAULT_sql_useRecompile_databaseQueryStoreOptions))
			{
				optionRecompile = "OPTION (RECOMPILE) \n";
			}

			sql_queryStore = ""
			    + "\n"
			    + "\n"
			    + "--------------------------- \n"
			    + "-- Query Store \n"
			    + "--------------------------- \n"
			    + "CREATE TABLE #queryStore (database_id int, is_enabled bit, state_is_ok varchar(3), desired_state_desc varchar(60), actual_state_desc varchar(60), max_storage_size_mb bigint, current_storage_size_mb bigint, usedPct numeric(10,1), readonly_reason int) \n"
			    + "set @sql_queryStore = ' \n"
			    + "INSERT INTO #queryStore \n"
			    + "SELECT /*  ${cmCollectorName} */ \n"
			    + "     DB_ID() as database_id \n"
			    + "    ,CASE WHEN (desired_state = 0 /*0=OFF*/ ) THEN cast(0 as bit) ELSE cast(1 as bit) END as is_enabled \n"
			    + "    ,CASE WHEN (desired_state = actual_state) THEN ''YES''        ELSE ''NO''         END as state_is_ok \n"
			    + "    ,desired_state_desc \n"
			    + "    ,actual_state_desc \n"
			    + "    ,max_storage_size_mb \n"
			    + "    ,current_storage_size_mb \n"
			    + "    ,cast(((current_storage_size_mb*1.0)/(max_storage_size_mb*1.0))*100.0 as numeric(10,1)) as usedPct \n"
			    + "    ,readonly_reason \n"
			    + "FROM sys.database_query_store_options \n"
			    + optionRecompile
			    + "' \n"
			    + "-- Note: Sometimes: 'actual_state' shows WRONG value WITHOUT OPTION(RECOMPILE) \n"
			    + "";
		}

		// ----- DB Scoped Configuration -- SQL-Server 2016 and above OR: Azure DB, Azure ManagedInstance
		String sql_dbScopeCfg                 = "";
		String dbScopedConfig_Columns         = "    ,db_scoped_nondefault_configs = CAST(NULL as varchar(4096)) \n";
		String dbScopedConfig_Join            = "";
		String dbScopedConfig_DropTempTable1  = "";
		String dbScopedConfig_DropTempTable2  = "";
		if (srvVersion >= Ver.ver(2017) || ssVersionInfo.isAzureDb() || ssVersionInfo.isAzureManagedInstance())
		{
			// database_scoped_configurations was introduced in 2016 but STRING_AGG(...) was introduced in 2017. So we need 2017...
			sql_dbScopeCfg = ""
				    + "\n"
				    + "\n"
				    + "--------------------------- \n"
				    + "-- Database Scoped Configuration (Only Non Defaults) \n"
				    + "--------------------------- \n"
				    + "CREATE TABLE #dbScopeCfg (database_id int, nondefault_configs varchar(4096) null) \n"
				    + "set @sql_dbScopeCfg = ' \n"
				    + "INSERT INTO #dbScopeCfg \n"
				    + "SELECT /*  ${cmCollectorName} */ \n"
				    + "     DB_ID() as database_id \n"
				    + "    ,isnull(STRING_AGG(CONVERT(VARCHAR(4096), CONCAT(name, ''='', convert(varchar(255),value))), '', '') WITHIN GROUP(ORDER BY configuration_id), '''') AS nondefault_configs \n"
				    + "FROM sys.database_scoped_configurations \n"
				    + "WHERE is_value_default != 1; \n"
				    + "' \n"
				    + "";

//			dbScopedConfig_Columns = "    ,db_scoped_nondefault_configs = isnull(dbsc.nondefault_configs, '-UNKNOWN-') \n";
			dbScopedConfig_Columns = "    ,db_scoped_nondefault_configs = dbsc.nondefault_configs \n";
			
			dbScopedConfig_Join           = "LEFT OUTER JOIN #dbScopeCfg    dbsc ON d.database_id = dbsc   .database_id \n";
			dbScopedConfig_DropTempTable1 = "if (object_id('tempdb..#dbScopeCfg') is not null) drop table #dbScopeCfg  \n";
			dbScopedConfig_DropTempTable2 = "drop table #dbScopeCfg  \n";
		}
		
		// With the below construct: we can STOP using 'sp_MSforeachdb', and possibly remove all that code
		String sql_cursorLoopAllDbs = ""
			    + "\n"
			    + "\n"
			    + "--------------------------- \n"
			    + "-- Loop all databases and execute anything that needs database context: @sql_dataSizeMb, @sql_logSizeMb, @sql_queryStore **/ \n"
			    + "--------------------------- \n"
			    + "DECLARE c_dbnames CURSOR LOCAL FAST_FORWARD \n"
			    + "FOR \n"
			    + "    SELECT /*  ${cmCollectorName} */ \n"
			    + "         QUOTENAME(name) AS dbname \n"
			    + "        ,compatibility_level \n"
			    + "    FROM sys.databases \n"
			    + "    WHERE HAS_DBACCESS(name) = 1; \n"
			    + " \n"
			    + "OPEN c_dbnames; \n"
			    + " \n"
			    + "WHILE (1=1) \n"
			    + "BEGIN \n"
			    + "    FETCH NEXT FROM c_dbnames INTO @c_dbname, @c_dbcompat_lvl; \n"
			    + " \n"
			    + "    IF (@@fetch_status <> 0) \n"
			    + "        BREAK; \n"
			    + " \n"
			    + "     SET @sql_execFull = 'USE ' + @c_dbname + ';' + CHAR(10) \n"
			    + "         + @sql_dataSizeMb + @sql_logSizeMb + @sql_queryStore; \n"
			    + " \n"
			    + "     /* Only add '@sql_dbScopeCfg' if we are above some compatibility_level, otherwise we might get Syntax Error... */ \n"
			    + "     IF (@c_dbcompat_lvl >= 130) /* 130: SQL Server 2016 */ \n"
			    + "         SET @sql_execFull = @sql_execFull + @sql_dbScopeCfg; \n"
			    + " \n"
			    + "    /* change context to each database and collect database properties into temp table */ \n"
			    + "    BEGIN TRY \n"
			    + "        EXEC sys.sp_executesql @sql_execFull; \n"
			    + "    END TRY \n"
			    + "    BEGIN CATCH \n"
			    + "        /* silenty ignore certain transient database access errors and continue the loop */ \n"
			    + "        IF error_number() NOT IN (911, 916, 922, 927, 941, 942, 952, 976, 978, 40863, 1222) \n"
			    + "            THROW; \n"
			    + "    END CATCH; \n"
			    + "END; \n"
			    + "CLOSE c_dbnames; \n"
			    + "DEALLOCATE c_dbnames; \n"
			    + "\n"
			    + "\n"
			    + "";
			    //------------------------------------------------------
			    // Description of "catch" error messages
			    //------------------------------------------------------
			    // 911   = Database '%.*ls' does not exist. Make sure that the name is entered correctly.
			    // 916   = The server principal "%.*ls" is not able to access the database "%.*ls" under the current security context.
			    // 922   = Database '%.*ls' is being recovered. Waiting until recovery is finished.
			    // 927   = Database '%.*ls' cannot be opened. It is in the middle of a restore.
			    // 941   = Database '%.*ls' cannot be opened because it is not started. Retry when the database is started.
			    // 942   = Database '%.*ls' cannot be opened because it is offline.
			    // 952   = Database '%.*ls' is in transition. Try the statement later.
			    // 976   = The target database, '%.*ls', is participating in an availability group and is currently not accessible for queries. Either data movement is suspended or the availability replica is not enabled for read access. To allow read-only access to this and other databases in the availability group, enable read access to one or more secondary availability replicas in the group. For more information, see the ALTER AVAILABILITY GROUP statement in SQL Server Books Online.
			    // 978   = The target database ('%.*ls') is in an availability group and is currently accessible for connections when the application intent is set to read only. For more information about application intent, see SQL Server Books Online.
			    // 40863 = Connections to this database are no longer allowed.
			    // 1222  = Lock request time out period exceeded.
		
		//TODO; // Look at 'sp_ineachdb' and how a similar approach can be used instead of 'sp_MSforeachdb' 
//		String foreachDbBegin = "EXEC sp_MSforeachdb ' \n"; // NOTE: possibly use 'sp_ineachdb' from Brent Ozar instead, it's safer (but it needs to be *installed*)
//		String foreachDbEnd   = "FROM [?].${TABLE_NAME}' \n";
//
//		
//		// Special thing for Azure SQL Database
//		if (ssVersionInfo.isAzureDb() || ssVersionInfo.isAzureSynapseAnalytics())
//		{
//			foreachDbBegin = "";
//			foreachDbEnd   = "FROM ${TABLE_NAME} \n";
//		}

		// ----- SQL-Server 2012 and above
		String availabilityGroupName          = "";
		String availabilityGroupRole          = "";
		String availabilityGroupPrimaryServer = "";
		String whereAvailabilityGroup         = "";

		if (srvVersion >= Ver.ver(2012))
		{
			availabilityGroupName          = "    ,ag_name                  = (SELECT ag.name             FROM sys.availability_replicas ar JOIN sys.availability_groups                ag ON ar.group_id = ag.group_id  WHERE ar.replica_id  = d.replica_id) \n"; 
			availabilityGroupRole          = "    ,ag_role                  = (SELECT ars.role_desc       FROM sys.dm_hadr_availability_replica_states ars                                                               WHERE ars.replica_id = d.replica_id) \n";
			availabilityGroupPrimaryServer = "    ,ag_primary_server        = (SELECT ags.primary_replica FROM sys.availability_replicas ar JOIN sys.dm_hadr_availability_group_states ags ON ar.group_id = ags.group_id WHERE ar.replica_id  = d.replica_id) \n";
			whereAvailabilityGroup         = "  OR d.replica_id is not null \n";
		}
		// Not supported in Azure DB
		if (ssVersionInfo.isAzureDb())
		{
			availabilityGroupName          = ""; 
			availabilityGroupRole          = "";
			availabilityGroupPrimaryServer = "";
			whereAvailabilityGroup         = "";
		}


		// ----- SQL-Server 2014 and above
//		String user_objects_deferred_dealloc_page_count = "0";
//		if (srvVersion >= Ver.ver(2014))
//		{
//			user_objects_deferred_dealloc_page_count = "user_objects_deferred_dealloc_page_count";
//		}

		// ----- SQL-Server 2016 and above
//		String queryStoreCreateTempTable   = "";
		String queryStoreColumns           = "";
		String queryStoreJoin              = "";
		String queryStoreDropTempTable1    = "";
		String queryStoreDropTempTable2    = "";

		if (srvVersion >= Ver.ver(2016))
		{
//			String foreachDbId   = "     DB_ID(''?'')            as database_id \n";
//			String foreachDbSq   = "''"; // sq == SingleQuote
//			if (ssVersionInfo.isAzureDb() || ssVersionInfo.isAzureSynapseAnalytics())
//			{
//				foreachDbId   = "     DB_ID()   as database_id \n";
//				foreachDbSq   = "'";
//			}

//			queryStoreCreateTempTable   = "--------------------------- \n"
//			                            + "-- Query Store \n"
//			                            + "--------------------------- \n"
//			                            + "CREATE TABLE #queryStore (database_id int, is_enabled bit, state_is_ok varchar(3), desired_state_desc varchar(60), actual_state_desc varchar(60), max_storage_size_mb bigint, current_storage_size_mb bigint, usedPct numeric(10,1), readonly_reason int) \n"
//			                            + "INSERT INTO #queryStore \n"
//			                            + foreachDbBegin
//			                            + "SELECT /* ${cmCollectorName} */ \n"
//			                            + foreachDbId
////			                            + foreachDbName
//			                            + "    ,CASE WHEN (desired_state = 0 /*0=OFF*/ ) THEN cast(0 as bit) ELSE cast(1 as bit) END as is_enabled \n"
//			                            + "    ,CASE WHEN (desired_state = actual_state) THEN #YES#        ELSE #NO#         END as state_is_ok \n".replace("#", foreachDbSq)
//			                            + "    ,desired_state_desc \n"
//			                            + "    ,actual_state_desc \n"
//			                            + "    ,max_storage_size_mb \n"
//			                            + "    ,current_storage_size_mb \n"
//			                            + "    ,cast(((current_storage_size_mb*1.0)/(max_storage_size_mb*1.0))*100.0 as numeric(10,1)) as usedPct \n"
//			                            + "    ,readonly_reason \n"
//			                            + foreachDbEnd.replace("${TABLE_NAME}", "sys.database_query_store_options \nOPTION(RECOMPILE)") // Sometimes: 'actual_state' shows WRONG value WITHOUT OPTION(RECOMPILE)
//			                            + " \n";

			queryStoreColumns           = "    ,QsIsEnabled              = qs.is_enabled \n"
			                            + "    ,QsIsOk                   = qs.state_is_ok \n"
			                            + "    ,QsDesiredState           = qs.desired_state_desc \n"
			                            + "    ,QsActualState            = qs.actual_state_desc \n"
			                            + "    ,QsMaxSizeInMb            = qs.max_storage_size_mb \n"
			                            + "    ,QsUsedSpaceInMb          = qs.current_storage_size_mb \n"
			                            + "    ,QsFreeSpaceInMb          = qs.max_storage_size_mb - qs.current_storage_size_mb \n"
			                            + "    ,QsUsedPct                = qs.usedPct \n"
			                            + "    ,QsReadOnlyReason         = qs.readonly_reason \n"
			                            + "\n";

			queryStoreJoin              = "LEFT OUTER JOIN #queryStore  qs     ON d.database_id = qs     .database_id \n";
			queryStoreDropTempTable1    = "if (object_id('tempdb..#queryStore') is not null) drop table #queryStore \n";
			queryStoreDropTempTable2    = "drop table #queryStore \n";
		}

		// ----- SQL-Server 2016, SP2 and above
		String lastGoodCheckDbTime   = "";
		String lastGoodCheckDbDays   = "";
		if (srvVersion >= Ver.ver(2016,0,0, 2)) // 2016 SP2
		{
			lastGoodCheckDbTime += "\n";
			lastGoodCheckDbTime += "    ,LastGoodCheckDbTime      = convert(datetime, DATABASEPROPERTYEX(d.Name, 'LastGoodCheckDbTime')) \n";
			lastGoodCheckDbDays  = "    ,LastGoodCheckDbDays      = datediff(day, convert(datetime, DATABASEPROPERTYEX(d.Name, 'LastGoodCheckDbTime')), getdate()) \n";
		}

		// Is 'context_info_str' enabled (if it causes any problem, it can be disabled)
		String contextInfoStr_1 = "/*        ,context_info_str = replace(cast(er.context_info as varchar(128)),char(0),'') -- " + SqlServerCmUtils.HELPTEXT_howToEnable__context_info_str + " */ \n";
		String contextInfoStr_2 = "/*    ,OldestTranContextInfoStr = oti.context_info_str -- " + SqlServerCmUtils.HELPTEXT_howToEnable__context_info_str + " */ \n";
		if (SqlServerCmUtils.isContextInfoStrEnabled())
		{
			// Make the binary 'context_info' into a String
			contextInfoStr_1 = "        ,context_info_str = replace(cast(er.context_info as varchar(128)),char(0),'') /* " + SqlServerCmUtils.HELPTEXT_howToDisable__context_info_str + " */ \n";
			contextInfoStr_2 = "    ,OldestTranContextInfoStr = oti.context_info_str /* " + SqlServerCmUtils.HELPTEXT_howToDisable__context_info_str + " */ \n";
		}
		
		// ----- SQL-Server 2019 and above
		String adr_column = ""; // ADR - Accelerated Database Recovery
		String pvsColumns = ""; // ADR - Persistent Version Store (PVS) size and cleanup
		String pvsJoin    = "";
		if (srvVersion >= Ver.ver(2019))
		{
			adr_column = "    ,adr                      = d.is_accelerated_database_recovery_on \n";

			// The PVS cleaner runs about once a minute (for all ADR databases).
			// What holds back cleanup is the transaction whose 'transaction_sequence_num' = 'min_transaction_timestamp' (can be in ANY database, for snapshot transactions).
			// Blockers younger than 60 seconds are normal and are not reported.
			pvsColumns = ""
				+ "    ,PvsSizeInMb              = convert(numeric(12,1), pvs.persistent_version_store_size_kb / 1024.0) \n"
				+ "    ,PvsCleanupLagInMin       = CASE WHEN pvs.database_id IS NULL THEN NULL \n"
				+ "                                     ELSE (SELECT max(v) FROM (VALUES \n"
				+ "                                               (CASE WHEN pvsBlk.elapsed_time_seconds >= 60 THEN pvsBlk.elapsed_time_seconds / 60 ELSE 0 END) \n"
				+ "                                              ,(datediff_big(second, CASE WHEN pvs.offrow_version_cleaner_start_time IS NOT NULL \n"
				+ "                                                                               AND (pvs.offrow_version_cleaner_end_time IS NULL OR pvs.offrow_version_cleaner_start_time > pvs.offrow_version_cleaner_end_time) \n"
				+ "                                                                          THEN pvs.offrow_version_cleaner_start_time /* running now */ \n"
				+ "                                                                          ELSE isnull(pvs.offrow_version_cleaner_end_time, (SELECT sqlserver_start_time FROM sys.dm_os_sys_info)) \n"
				+ "                                                                     END, sysdatetime()) / 60) \n"
				+ "                                           ) x(v)) \n"
				+ "                                END \n"
				+ "    ,PvsCleanupWait           = convert(varchar(160), \n"
				+ "                                CASE WHEN pvs.database_id IS NULL THEN NULL \n"
				+ "                                     WHEN pvsBlk.elapsed_time_seconds >= 60 \n"
				+ "                                          THEN CASE WHEN pvsBlk.is_snapshot = 1 THEN 'ACTIVE_SNAPSHOT' ELSE 'ACTIVE_TRANSACTION' END \n"
				+ "                                             + ': spid=' + cast(pvsBlk.session_id as varchar(10)) + ', sessionDb=' + isnull(db_name(pvsBlkSes.database_id), '?') \n"
				+ "                                     WHEN d.replica_id IS NOT NULL AND pvs.secondary_low_water_mark > 0 AND pvs.secondary_low_water_mark < pvs.min_transaction_timestamp \n"
				+ "                                          THEN 'AG_SECONDARY' \n"
				+ "                                     WHEN pvs.current_aborted_transaction_count > 0 \n"
				+ "                                          THEN 'ABORTED_TRANSACTIONS: count=' + cast(pvs.current_aborted_transaction_count as varchar(20)) \n"
				+ "                                     WHEN pvs.offrow_version_cleaner_start_time IS NOT NULL \n"
				+ "                                      AND (pvs.offrow_version_cleaner_end_time IS NULL OR pvs.offrow_version_cleaner_start_time > pvs.offrow_version_cleaner_end_time) \n"
				+ "                                          THEN 'CLEANER_RUNNING' \n"
				+ "                                     WHEN pvs.offrow_version_cleaner_start_time IS NULL AND pvs.offrow_version_cleaner_end_time IS NULL \n"
				+ "                                          THEN 'CLEANER_NOT_YET_RUN' \n"
				+ "                                     ELSE 'NOTHING' \n"
				+ "                                END) \n";

			// Only databases with ADR on (or with PVS left after ADR was turned off) get values, all others get NULL
			pvsJoin = ""
				+ "LEFT OUTER JOIN sys.dm_tran_persistent_version_store_stats        pvs ON d.database_id = pvs.database_id AND (d.is_accelerated_database_recovery_on = 1 OR pvs.persistent_version_store_size_kb > 0) \n"
				+ "LEFT OUTER JOIN sys.dm_tran_active_snapshot_database_transactions pvsBlk    ON pvs.min_transaction_timestamp > 0 AND pvsBlk.transaction_sequence_num = pvs.min_transaction_timestamp \n"
				+ "LEFT OUTER JOIN " + dm_exec_sessions + "                                    pvsBlkSes ON pvsBlkSes.session_id = pvsBlk.session_id \n";
		}

		// ---- BACKUP INFORMATION
		String backupInfo = ""
				+ "--------------------------- \n"
				+ "-- Backup Info \n"
				+ "--------------------------- \n"
				+ "    SELECT /* ${cmCollectorName} */ \n"
				+ "         bus.database_name \n"
				+ "        ,backup_type             = bus.type \n"
				+ "        ,last_backup_finish_date = MAX(bus.backup_finish_date) \n"
				+ "    INTO #backupInfo \n"
				+ "    FROM " + backupset + " bus \n"
				+ "    GROUP BY bus.database_name, bus.type \n"
				+ " \n"
				+ " \n"
				+ "";

		if (ssVersionInfo.isAzureDb() || ssVersionInfo.isAzureSynapseAnalytics())
		{
			// Azure SQL Database
			backupInfo = ""
					+ "--------------------------- \n"
					+ "-- Backup Info \n"
					+ "--------------------------- \n"
					+ "    SELECT /* ${cmCollectorName} */ \n"
					+ "            db_name() as database_name \n"
					+ "           ,backup_type \n"
					+ "           ,last_backup_finish_date = MAX(bus.backup_finish_date) \n"
					+ "    INTO #backupInfo \n"
					+ "    FROM sys.dm_database_backups bus \n"
					+ "    GROUP BY bus.backup_type \n"
					+ " \n"
					+ " \n"
					+ "";
		}

		
		// Add: OS DATA disk information (not available in Azure)
		String osvDataCreateTempTable = ""
			    + "--------------------------- \n"
			    + "-- Operating System Volume DATA \n"
			    + "--------------------------- \n"
			    + "    SELECT /* ${cmCollectorName} */ \n"
			    + "         mf.database_id \n"
			    + "        ,mf.file_id \n"
			    + "        ,mf.size  as sizePg \n"
			    + "        ,mf.size / 128 as sizeMb \n"
			    + "        ,mf.max_size \n"
			    + "        ,mf.growth \n"
			    + "        ,mf.is_percent_growth \n"
			    + "        , CASE WHEN mf.max_size = -1 AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW' \n"
			    + "               WHEN mf.max_size = -1 AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW' \n"
			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW   OK for MAX_SIZE' \n"
			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW OK for MAX_SIZE' \n"
			    + "               ELSE 0 \n"
			    + "          END AS nextGrowSizeMb \n"
			    + "        ,mf.type \n"
			    + "        ,mf.type_desc \n"
			    + "        ,mf.name \n"
			    + "        ,mf.physical_name \n"
			    + "        ,osv.volume_mount_point \n"
			    + "        ,osv.logical_volume_name \n"
			    + "        ,osv.total_bytes / 1024 / 1024                         AS osTotalMb \n"
			    + "        ,osv.available_bytes / 1024 / 1024                     AS osFreeMb \n"
			    + "        ,(osv.total_bytes - osv.available_bytes) / 1024 / 1024 AS osUsedMb \n" 
			    + "        ,convert(numeric(5,1), (osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)           AS osFreePct \n"
			    + "        ,convert(numeric(5,1), 100.0 - ((osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)) AS osUsedPct \n" 
			    + "        ,ROW_NUMBER() OVER (PARTITION BY mf.database_id ORDER BY osv.available_bytes)               AS row_num \n"
			    + "        ,COUNT(*)     OVER (PARTITION BY mf.database_id)                                            AS file_count \n"
			    + "    INTO #osvData \n"
			    + "    FROM " + master_files + " AS mf \n"
			    + "    CROSS APPLY " + dm_os_volume_stats + " (mf.database_id, mf.file_id) AS osv \n"
			    + "    WHERE mf.type IN (0)   /* 0=ROWS, 1=LOG, 2=FILESTREAM */ \n"
			    + "\n"
			    + "";
		String osvDataColumns = " \n"
			    + "    ,DataOsDiskLabel          = osvData.logical_volume_name \n"
			    + "    ,DataOsDisk               = osvData.volume_mount_point \n"
			    + "    ,DataOsDiskUsedPct        = osvData.osUsedPct \n"
			    + "    ,DataOsDiskFreePct        = osvData.osFreePct \n"
			    + "    ,DataOsFileName           = osvData.physical_name \n"
			    + "    ,DataFileName             = osvData.name \n"
			    + "    ,DataFileId               = osvData.file_id \n"
			    + "    ,DataFileCount            = osvData.file_count \n"
			    + "    ,DataOsDiskUsedMb         = osvData.osUsedMb \n"
			    + "    ,DataOsDiskFreeMb         = osvData.osFreeMb \n"
			    + "    ,DataNextGrowthSizeMb     = osvData.nextGrowSizeMb \n"
			    + "";
		String osvDataJoin              = "LEFT OUTER JOIN #osvData    osvData ON d.database_id = osvData.database_id and osvData.row_num = 1 \n";
		String osvDataDropTempTable1    = "if (object_id('tempdb..#osvData')    is not null) drop table #osvData  \n";
		String osvDataDropTempTable2    = "drop table #osvData  \n";

		// Add: OS LOG disk information (not available in Azure)
		String osvLogCreateTempTable = ""
			    + "--------------------------- \n"
			    + "-- Operating System Volume LOG \n"
			    + "--------------------------- \n"
			    + "    SELECT /* ${cmCollectorName} */ \n"
			    + "         mf.database_id \n"
			    + "        ,mf.file_id \n"
			    + "        ,mf.size  as sizePg \n"
			    + "        ,mf.size / 128 as sizeMb \n"
			    + "        ,mf.max_size \n"
			    + "        ,mf.growth \n"
			    + "        ,mf.is_percent_growth \n"
			    + "        , CASE WHEN mf.max_size = -1 AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW' \n"
			    + "               WHEN mf.max_size = -1 AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW' \n"
			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 1 THEN mf.size * (mf.growth / 100.0) / 128 --'PCT_GROW   OK for MAX_SIZE' \n"
			    + "               WHEN mf.max_size > 0  AND mf.size < mf.max_size AND mf.is_percent_growth = 0 THEN mf.growth / 128                     --'FIXED_GROW OK for MAX_SIZE' \n"
			    + "               ELSE 0 \n"
			    + "          END AS nextGrowSizeMb \n"
			    + "        ,mf.type \n"
			    + "        ,mf.type_desc \n"
			    + "        ,mf.name \n"
			    + "        ,mf.physical_name \n"
			    + "        ,osv.volume_mount_point \n"
			    + "        ,osv.logical_volume_name \n"
			    + "        ,osv.total_bytes / 1024 / 1024                         AS osTotalMb \n"
			    + "        ,osv.available_bytes / 1024 / 1024                     AS osFreeMb \n"
			    + "        ,(osv.total_bytes - osv.available_bytes) / 1024 / 1024 AS osUsedMb \n" 
			    + "        ,convert(numeric(5,1), (osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)           AS osFreePct \n"
			    + "        ,convert(numeric(5,1), 100.0 - ((osv.available_bytes*1.0) / (osv.total_bytes*1.0) * 100.0)) AS osUsedPct \n" 
			    + "        ,ROW_NUMBER() OVER (PARTITION BY mf.database_id ORDER BY osv.available_bytes)               AS row_num \n"
			    + "        ,COUNT(*)     OVER (PARTITION BY mf.database_id)                                            AS file_count \n"
			    + "    INTO #osvLog \n"
			    + "    FROM " + master_files + " AS mf \n"
			    + "    CROSS APPLY " + dm_os_volume_stats + " (mf.database_id, mf.file_id) AS osv \n"
			    + "    WHERE mf.type IN (1)   /* 0=ROWS, 1=LOG, 2=FILESTREAM */ \n"
			    + "\n"
			    + "";
		String osvLogColumns = " \n"
			    + "    ,LogOsDiskLabel           = osvLog.logical_volume_name \n"
			    + "    ,LogOsDisk                = osvLog.volume_mount_point \n"
			    + "    ,LogOsDiskUsedPct         = osvLog.osUsedPct \n"
			    + "    ,LogOsDiskFreePct         = osvLog.osFreePct \n"
			    + "    ,LogOsFileName            = osvLog.physical_name \n"
			    + "    ,LogFileName              = osvLog.name \n"
			    + "    ,LogFileId                = osvLog.file_id \n"
			    + "    ,LogFileCount             = osvLog.file_count \n"
			    + "    ,LogOsDiskUsedMb          = osvLog.osUsedMb \n"
			    + "    ,LogOsDiskFreeMb          = osvLog.osFreeMb \n"
			    + "    ,LogNextGrowthSizeMb      = osvLog.nextGrowSizeMb \n"
			    + "";
		String osvLogJoin               = "LEFT OUTER JOIN #osvLog      osvLog ON d.database_id = osvLog .database_id and osvLog .row_num = 1 \n";
		String osvLogDropTempTable1     = "if (object_id('tempdb..#osvLog')     is not null) drop table #osvLog  \n";
		String osvLogDropTempTable2     = "drop table #osvLog  \n";

		if (ssVersionInfo.isAzureDb() || ssVersionInfo.isAzureSynapseAnalytics())
		{
			osvDataCreateTempTable   = "";
			osvDataColumns           = "";
			osvDataJoin              = "";
			osvDataDropTempTable1    = "";
			osvDataDropTempTable2    = "";
			
			osvLogCreateTempTable    = "";
			osvLogColumns            = "";
			osvLogJoin               = "";
			osvLogDropTempTable1     = "";
			osvLogDropTempTable2     = "";
		}

		// Azure DB -- does not support  suser_sname(xxx) with a parameter...
		String DBOwner = "    ,DBOwner                  = suser_sname(d.owner_sid) \n";
		if (ssVersionInfo.isAzureDb())
		{
			DBOwner = "    ,DBOwner                  = 'AzureDB' \n";
		}
		
		
		// ----- VLF Info -- SQL-Server 2016, SP2 and above OR: Azure DB, Azure ManagedInstance
		String vlfInfoCreateTempTable = "";
		String vlfInfoColumns         = "    ,vlf_count                = CAST(-1 as INT) \n";
		String vlfInfoJoin            = "";
		String vlfInfoDropTempTable1  = "";
		String vlfInfoDropTempTable2  = "";
		if (srvVersion >= Ver.ver(2016,0,0, 2) || ssVersionInfo.isAzureDb() || ssVersionInfo.isAzureManagedInstance()) // 2016 SP2
		{
//			vlfInfoCreateTempTable = ""
//				    + "--------------------------- \n"
//				    + "-- VLF - Virtual Log File Info \n"
//				    + "--------------------------- \n"
//				    + "    SELECT \n"
//				    + "         li.database_id \n"
//				    + "        ,vlf_count            = COUNT(li.database_id) \n"
////				    + "        ,active_vlf           = SUM(CAST(li.vlf_active AS INT)) \n"
////				    + "        ,inactive_vlf         = COUNT(li.database_id) - SUM(CAST(li.vlf_active AS INT)) \n"
////				    + "        ,vlf_size_mb          = CAST(SUM(li.vlf_size_mb) AS INT) \n"
////				    + "        ,active_vlf_size_mb   = CAST(SUM(li.vlf_active * li.vlf_size_mb) AS INT) \n"
////				    + "        ,inactive_vlf_size_mb = CAST(SUM(li.vlf_size_mb) - SUM(li.vlf_active * li.vlf_size_mb) AS int) \n"
//				    + "    INTO #vlfInfo \n"
//				    + "    FROM sys.databases d \n"
//				    + "    CROSS APPLY sys.dm_db_log_info(d.database_id) li \n"
//				    + "    GROUP BY li.database_id \n"
//				    + "";

			// Possibly use the below (it must be cheaper... there is no GROUP BY... but I have NOT tested it)
			vlfInfoCreateTempTable = ""
				    + "--------------------------- \n"
				    + "-- VLF - Virtual Log File Info \n"
				    + "--------------------------- \n"
				    + "    SELECT /* ${cmCollectorName} */ \n"
				    + "         ls.database_id \n"
				    + "        ,vlf_count = ls.total_vlf_count \n"
			//	    + "        ,ls.log_since_last_checkpoint_mb \n"
			//	    + "        ,ls.active_log_size_mb \n"
					+ "    INTO #vlfInfo \n"
				    + "    FROM sys.databases d \n"
				    + "    CROSS APPLY sys.dm_db_log_stats (d.database_id) ls \n"
				    + "";

			vlfInfoColumns = "    ,vlf_count                = vlfInfo.vlf_count \n";
			
			vlfInfoJoin           = "LEFT OUTER JOIN #vlfInfo    vlfInfo ON d.database_id = vlfInfo.database_id \n";
			vlfInfoDropTempTable1 = "if (object_id('tempdb..#vlfInfo')    is not null) drop table #vlfInfo  \n";
			vlfInfoDropTempTable2 = "drop table #vlfInfo  \n";
		}

		String sql = ""
			    + "-- Drop any of the old temporary tables if they still exists \n" 
			    + "if (object_id('tempdb..#dataSizeMb') is not null) drop table #dataSizeMb \n" 
			    + "if (object_id('tempdb..#logSizeMb')  is not null) drop table #logSizeMb  \n"
			    + "if (object_id('tempdb..#backupInfo') is not null) drop table #backupInfo  \n"
			    + "if (object_id('tempdb..#oti')        is not null) drop table #oti  \n"
			    + osvDataDropTempTable1
			    + osvLogDropTempTable1
			    + queryStoreDropTempTable1
			    + vlfInfoDropTempTable1
			    + dbScopedConfig_DropTempTable1
			    + "go \n"
			    + " \n"
//			    + "--------------------------- \n"
//			    + "-- DATA SIZE MB \n"
//			    + "--------------------------- \n"
//			    + "CREATE TABLE #dataSizeMb (database_id int, fileGroupCount int, totalDataSizeMb numeric(12,1), usedDataMb numeric(12,1), freeDataMb numeric(12,1), usedDataPct numeric(5,1), freeDataPct numeric(5,1)) \n"
//			    + "INSERT INTO #dataSizeMb \n"
//			    + foreachDbBegin
//			    + "SELECT /* ${cmCollectorName} */ \n"
//			    + "     database_id \n"
//			    + "    ,fileGroupCount = count(*) \n"
//			    + "    ,totalMb        = sum(total_page_count) / 128.0 \n"
//			    + "    ,allocatedMb    = sum(allocated_extent_page_count) / 128.0 \n"
//			    + "    ,unallocatedMb  = sum(unallocated_extent_page_count) / 128.0 \n"
//			    + "    ,usedPct        = (sum(allocated_extent_page_count)  *1.0) / (sum(total_page_count)*1.0) * 100.0 \n"
//			    + "    ,freePct        = (sum(unallocated_extent_page_count)*1.0) / (sum(total_page_count)*1.0) * 100.0 \n"
//			    + foreachDbEnd.replace("${TABLE_NAME}", dm_db_file_space_usage + " GROUP BY database_id")
//			    + " \n"
//			    + "--------------------------- \n"
//			    + "-- LOG SIZE MB \n"
//			    + "--------------------------- \n"
//			    + "CREATE TABLE #logSizeMb (database_id int, totalLogSizeMb int, usedLogSpaceInMb int, usedLogSpaceInPct numeric(5,1), logSpaceInMbSinceLastBackup int) \n"
//			    + "INSERT INTO #logSizeMb \n"
//			    + foreachDbBegin
//			    + "SELECT /* ${cmCollectorName} */ \n"
//			    + "     database_id \n"
//			    + "    ,total_log_size_in_bytes/1024/1024 \n"
//			    + "    ,used_log_space_in_bytes/1024/1024 \n"
//			    + "    ,used_log_space_in_percent \n"
//			    + "    ,log_space_in_bytes_since_last_backup/1024/1024 \n"
//			    + foreachDbEnd.replace("${TABLE_NAME}", dm_db_log_space_usage)
//			    + " \n"
//			    
//			    // Query Store (if 2016 or above)
//			    + queryStoreCreateTempTable

			    // Some basic T-SQL Variables, if we need to use Cursor for DB Context sensitive information
			    + sql_topDeclareSqlVariables

			    // DATA Size (by cursor)
			    + sql_dataSizeMb

			    // LOG Size (by cursor)
			    + sql_logSizeMb

			    // Query Store Info (by cursor)
			    + sql_queryStore

			    // Database Scoped Configurations -- Only Non Defaults (by cursor)
			    + sql_dbScopeCfg

			    // Loop all databases where we need DB Context sensitive information
			    + sql_cursorLoopAllDbs

			    // Backup information
			    + backupInfo

			    // Add: Open Transaction Info
			    + "--------------------------- \n"
			    + "-- Open Transaction Info \n"
			    + "--------------------------- \n"
			    + "    SELECT /* ${cmCollectorName} */ \n"
			    + "         tst.session_id \n"
			    + "        ,tdt.database_id \n"
			    + "        ,es.status \n"
			    + "        ,es.program_name \n"
			    + "        ,es.login_name \n"
			    + "        ,es.host_name \n"
			    + "        ,es.open_transaction_count \n"
			    + "\n"
			    + "        ,tat.transaction_id \n"
			    + "        ,tat.name AS transaction_name \n"
			    + "        ,tat.transaction_begin_time \n"
			    + "        ,tdt.database_transaction_begin_time \n"
			    + "\n"
			    + "        ,es.last_request_start_time \n"
			    + "        ,es.last_request_end_time \n"
				+ contextInfoStr_1
			    + "        ,er.statement_start_offset \n"
			    + "        ,er.statement_end_offset \n"
			    + "        ,er.wait_type \n"
			    + "        ,er.estimated_completion_time \n"
			    + "        ,SUBSTRING(sql_text.text, er.statement_start_offset / 2, \n"
			    + "             ( CASE WHEN er.statement_end_offset = -1 \n"
			    + "                    THEN DATALENGTH(sql_text.text) \n"
			    + "                    ELSE er.statement_end_offset \n"
			    + "               END - er.statement_start_offset ) / 2 +2) AS most_recent_sql_text \n"
			    + "        ,plan_text.query_plan as plan_text \n"
			    + "        ,ROW_NUMBER() OVER (PARTITION BY tdt.database_id ORDER BY tdt.database_transaction_begin_time) AS row_num \n"
			    + "        ,COUNT(*)     OVER (PARTITION BY tdt.database_id)                                              AS active_tran_count \n"
			    + "    INTO #oti \n"
			    + "    FROM " + dm_tran_database_transactions + "            tdt \n"
			    + "    INNER JOIN      " + dm_tran_session_transactions + "             tst ON tdt.transaction_id = tst.transaction_id \n"
			    + "    INNER JOIN      " + dm_tran_active_transactions  + "             tat ON tst.transaction_id = tat.transaction_id \n"
			    + "    LEFT OUTER JOIN " + dm_exec_sessions             + "              es ON tst.session_id     =  es.session_id \n"
			    + "    LEFT OUTER JOIN " + dm_exec_connections          + "              ec ON tst.session_id     =  ec.session_id \n"
			    + "    LEFT OUTER JOIN " + dm_exec_requests             + "              er ON tst.session_id     =  er.session_id \n"
			    + "    OUTER APPLY     " + dm_exec_sql_text   + "(ec.most_recent_sql_handle) AS sql_text \n"
			    + "    OUTER APPLY     " + dm_exec_query_plan + "(er.plan_handle)            AS plan_text \n"
			    + "\n"
			    + "    WHERE tdt.database_transaction_begin_time IS NOT NULL \n"
			    + "      AND tdt.database_transaction_type  = 1 /* 1=read/write transaction, 2=Read-only transaction, 3=System transaction */ \n"
			    + "      AND tdt.database_transaction_log_record_count > 0 \n"
			    + "      AND tst.session_id != @@spid \n"
			    + "\n"
			    + ""

			    // Add: OS Data/Log info (not available in Azure)
			    + osvDataCreateTempTable
			    + osvLogCreateTempTable
			    
			    + vlfInfoCreateTempTable

			    + "go\n"
			    + "\n"

			    + "------------------------------- \n"
			    + "-- The final select statement   \n"
			    + "------------------------------- \n"
			    + "SELECT /* ${cmCollectorName} */ \n"
			    + "     DBName                   = d.Name \n"
			    + "    ,d.database_id \n"
			    + "    ,compatibility_level      = convert(int, d.compatibility_level) \n"
			    + "    ,d.user_access_desc \n"
			    + "    ,d.is_read_only \n"
//			    + "    ,updateability            = CASE WHEN d.is_read_only = 1 THEN 'READ_ONLY' ELSE 'READ_WRITE' END \n" // use above 'is_read_only' instead it was more "visual"
			    + "    ,d.state_desc \n"
			    + "    ,d.recovery_model_desc \n"
			    + "    ,rcsi                     = d.is_read_committed_snapshot_on \n"
			    + "    ,si_state                 = d.snapshot_isolation_state_desc \n"
			    + adr_column
			    + pvsColumns
			    + dbScopedConfig_Columns
			    + "    ,d.create_date \n"
			    + availabilityGroupName
			    + availabilityGroupRole
			    + availabilityGroupPrimaryServer
			    + "    ,DataFileGroupCount       = data.fileGroupCount \n"
			    + DBOwner
			    + "    ,d.collation_name \n"
			    + "    ,d.log_reuse_wait \n"
			    + "    ,d.log_reuse_wait_desc \n"
			    + vlfInfoColumns
			    + " \n"
			    + "    ,DbSizeInMbDiff           = data.totalDataSizeMb + log.totalLogSizeMb \n"
			    + "    ,LogSizeInMbDiff          = log.totalLogSizeMb \n"
			    + "    ,DataSizeInMbDiff         = data.totalDataSizeMb \n"
			    + " \n"
			    + "    ,DbSizeInMb               = data.totalDataSizeMb + log.totalLogSizeMb \n"
			    + "    ,LogSizeInMb              = log.totalLogSizeMb \n"
			    + "    ,DataSizeInMb             = data.totalDataSizeMb \n"
			    + "    ,LogSizeUsedPct           = log.usedLogSpaceInPct \n"
			    + "    ,DataSizeUsedPct          = data.usedDataPct \n"
			    + " \n"
			    + "    ,LogSizeUsedInMb          = log.usedLogSpaceInMb \n"
			    + "    ,LogSizeFreeInMb          = log.totalLogSizeMb - log.usedLogSpaceInMb \n"
			    + "    ,LogSizeUsedInMbDiff      = log.usedLogSpaceInMb \n"
			    + "    ,LogSizeFreeInMbDiff      = log.totalLogSizeMb - log.usedLogSpaceInMb \n"
			    + osvLogColumns
			    + " \n"
			    + "    ,DataSizeUsedInMb         = data.usedDataMb \n"
			    + "    ,DataSizeFreeInMb         = data.freeDataMb \n"
			    + "    ,DataSizeUsedInMbDiff     = data.usedDataMb \n"
			    + "    ,DataSizeFreeInMbDiff     = data.freeDataMb \n"
			    + osvDataColumns
			    + " \n"
//			    + "--	,TransactionLogFull = -1 \n"
//			    + " \n"
//			    + "    ,OldestTranStartTime      = oti.last_request_start_time \n"
			    + "    ,OldestTranStartTime      = oti.transaction_begin_time \n"
			    + "    ,OldestTranWaitType       = oti.wait_type \n"
			    + "    ,OldestTranECT            = oti.estimated_completion_time \n"
//			    + "    ,OldestTranInSeconds      = datediff(second, oti.last_request_start_time, getdate()) \n"
			    + "    ,OldestTranInSeconds      = datediff(second, oti.transaction_begin_time, getdate()) \n"
			    + "    ,OldestTranName           = oti.transaction_name \n"
			    + "    ,OldestTranId             = oti.transaction_id \n"
			    + "    ,OldestTranSpid           = oti.session_id \n"
//			    + "    ,OldestTranTempdbUsageMb         = convert(numeric(12,1), -1) \n" 
			    + "    ,OldestTranTempdbUsageMbAll      = convert(numeric(12,1), NULL) \n" 
			    + "    ,OldestTranTempdbUsageMbUser     = convert(numeric(12,1), NULL) \n" 
			    + "    ,OldestTranTempdbUsageMbInternal = convert(numeric(12,1), NULL) \n" 
//			    + "    ,OldestTranTempdbUsageMb  = (select \n" 
//			    + "                                 CAST( ( \n"  // The below calculations also used in: CmTempdbSpidUsage
//			    + "                                             (ts.user_objects_alloc_page_count - ts.user_objects_dealloc_page_count - " + user_objects_deferred_dealloc_page_count + ") \n"  
//			    + "                                           + (ts.internal_objects_alloc_page_count - ts.internal_objects_dealloc_page_count) \n" 
//			    + "                                       ) / 128.0 AS decimal(12,1) \n" 
//			    + "                                     ) \n" 
//			    + "                                 from tempdb.sys.dm_db_session_space_usage ts \n" 
//			    + "                                 where ts.session_id = oti.session_id \n"
//			    + "                                ) \n"
//Possibly move above (OldestTranTempdbUsageMb) to section; "oti"
			    + "    ,OldestTranProg           = oti.program_name \n"
			    + contextInfoStr_2
			    + "    ,OldestTranUser           = oti.login_name \n"
			    + "    ,OldestTranHost           = oti.host_name \n"
//			    + "--  ,OldestTranPage           = -1 \n"
//			    + "--  ,OldestTranProcName       = -1 \n"
			    + "    ,OldestTranHasSqlText     = CASE WHEN oti.most_recent_sql_text is not null THEN convert(bit,1) ELSE convert(bit,0) END \n"
			    + "    ,OldestTranHasLocks       = convert(bit,0) \n"
			    + "    ,OldestTranHasShowPlan    = CASE WHEN oti.plan_text            is not null THEN convert(bit,1) ELSE convert(bit,0) END \n"
			    + " \n"
			    + "    ,LastDbBackupTime          =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.backup_type = 'D') \n"
			    + "    ,LastDbBackupAgeInHours    = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.backup_type = 'D'), -1) \n"
			    + "    ,LastIncDbBackupTime       =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.backup_type = 'I') \n"
			    + "    ,LastIncDbBackupAgeInHours = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.backup_type = 'I'), -1) \n"
			    + "    ,LastLogBackupTime         =         (SELECT bi.last_backup_finish_date                            FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.backup_type = 'L') \n"
			    + "    ,LastLogBackupAgeInHours   = isnull( (SELECT datediff(hour, bi.last_backup_finish_date, getdate()) FROM #backupInfo bi WHERE d.name = bi.database_name AND bi.backup_type = 'L'), -1) \n"
			    + lastGoodCheckDbTime
			    + lastGoodCheckDbDays
			    + " \n"
			    + queryStoreColumns
			    + "    ,OldestTranSqlText        = oti.most_recent_sql_text \n"
			    + "    ,OldestTranLocks          = convert(varchar(max), null) \n" // NOTE: This will be deferred and fetched at: localCalculation()
			    + "    ,OldestTranShowPlanText   = oti.plan_text \n"
			    + "FROM " + databases + " d \n"
			    + "LEFT OUTER JOIN #oti            oti ON d.database_id = oti    .database_id and oti.row_num = 1 \n"
			    + "LEFT OUTER JOIN #dataSizeMb    data ON d.database_id = data   .database_id \n"
			    + "LEFT OUTER JOIN #logSizeMb      log ON d.database_id = log    .database_id \n"
			    + osvDataJoin
			    + osvLogJoin
			    + queryStoreJoin
			    + vlfInfoJoin
			    + dbScopedConfig_Join
			    + pvsJoin
			    + "WHERE has_dbaccess(d.name) != 0  /** NOTE: if database is in SINGLE_USER mode, this will disqualify a row if 'someone' is in the database, and ALARMS will RAISED/CANCELED inpredictable **/ \n"
			    + whereAvailabilityGroup
			    + "go \n"
			    + " \n"
			    + "-- Drop temporary tables \n" 
			    + "drop table #dataSizeMb \n" 
			    + "drop table #logSizeMb  \n"
			    + "drop table #backupInfo  \n"
			    + "drop table #oti  \n"
			    + osvDataDropTempTable2
			    + osvLogDropTempTable2
			    + queryStoreDropTempTable2
			    + vlfInfoDropTempTable2
			    + dbScopedConfig_DropTempTable2
			    + "go \n"
			    + "";

		return sql;
	}
	
	@Override
	public void updateGraphData(TrendGraphDataPoint tgdp)
	{
		// Get what databases should be part of the graphs
		Map<String, Integer> dbMap = DbSelectionForGraphsDialog.getDbsInGraphList(this);

		if (dbMap.isEmpty())
		{
			_logger.info("updateGraphData(): Skipping the graphName='" + tgdp.getName() + "' for cm='" + getName() + "', reason: No DB names are availiable in the mapped list. dbMap.isEmpty() == true");
			return;
		}
		
		if (GRAPH_NAME_DB_SIZE_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString       (row, "DBName");
				Double dvalue = this.getAbsValueAsDouble(row, "DbSizeInMb");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_LOGSIZE_LEFT_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString       (row, "DBName");
				Double dvalue = this.getAbsValueAsDouble(row, "LogSizeFreeInMb");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_LOGSIZE_USED_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString       (row, "DBName");
				Double dvalue = this.getAbsValueAsDouble(row, "LogSizeUsedInMb");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_LOGSIZE_USED_PCT.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString        (row, "DBName");
				Double dvalue = this.getDiffValueAsDouble(row, "LogSizeUsedPct");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_LOGSIZE_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString       (row, "DBName");
				Double dvalue = this.getAbsValueAsDouble(row, "LogSizeInMb");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_DATASIZE_LEFT_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString       (row, "DBName");
				Double dvalue = this.getAbsValueAsDouble(row, "DataSizeFreeInMb");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_DATASIZE_USED_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString        (row, "DBName");
				Double dvalue = this.getDiffValueAsDouble(row, "DataSizeUsedInMb");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_DATASIZE_USED_PCT.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString        (row, "DBName");
				Double dvalue = this.getDiffValueAsDouble(row, "DataSizeUsedPct");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

		if (GRAPH_NAME_DATASIZE_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database
			Double[] dArray = new Double[dbMap.size()];
			String[] lArray = new String[dbMap.size()];
			int d = 0;
			for (int row : dbMap.values())
			{
				String dbname = this.getAbsString       (row, "DBName");
				Double dvalue = this.getAbsValueAsDouble(row, "DataSizeInMb");

				lArray[d] = dbname;
				dArray[d] = dvalue;
				d++;
			}

			// Set the values
			tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
		}

//		if (GRAPH_NAME_OLDEST_TRAN_IN_SEC.equals(tgdp.getName()))
//		{
//			Double[] arr = new Double[1];
//			arr[0] = this.getAbsValueMax("OldestTranInSeconds"); // MAX
//			
//			// Set the values
//			tgdp.setDate(this.getTimestamp());
//			tgdp.setData(arr);
//		}

		if (GRAPH_NAME_TEMPDB_USED_MB.equals(tgdp.getName()))
		{
			int tempdbCount = 0;
			for (int row = 0; row < this.size(); row++) // NOTE: loop all table rows (no filters here, since we need to find all tempdb's)
			{
				boolean isUserTempdb = "true".equalsIgnoreCase(this.getAbsString(row, "IsUserTempdb"));
				String  dbname       = this.getAbsString(row, "DBName");

				if (isUserTempdb || dbname.equals("tempdb"))
					tempdbCount++;
			}

			// no databases found... do not do anything
			if (tempdbCount > 0)
			{
				// Write 1 "line" for every 'tempdb' database
				Double[] dArray = new Double[tempdbCount];
				String[] lArray = new String[tempdbCount];
				int d = 0;
				for (int row = 0; row < this.size(); row++)
				{
					boolean isUserTempdb = "true".equalsIgnoreCase(this.getAbsString(row, "IsUserTempdb"));
					String  dbname       = this.getAbsString(row, "DBName");

					if (isUserTempdb || dbname.equals("tempdb"))
					{
						Double dvalue = this.getAbsValueAsDouble(row, "DataSizeUsedInMb");

						lArray[d] = dbname;
						dArray[d] = dvalue;
						d++;
					}
				}

				// Set the values
				tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
			}
		}

		if (GRAPH_NAME_PVS_SIZE_MB.equals(tgdp.getName()))
		{
			// Write 1 "line" for every database that has ADR enabled (PvsSizeInMb is NULL for all others)
			List<String> lList = new ArrayList<>();
			List<Double> dList = new ArrayList<>();
			for (int row : dbMap.values())
			{
				Double dvalue = this.getAbsValueAsDouble(row, "PvsSizeInMb");
				if (dvalue == null)
					continue;

				lList.add(this.getAbsString(row, "DBName"));
				dList.add(dvalue);
			}

			// Set the values (only if any database has ADR enabled)
			if ( ! lList.isEmpty() )
				tgdp.setDataPoint(this.getTimestamp(), lList.toArray(new String[0]), dList.toArray(new Double[0]));
		}


		if (GRAPH_NAME_OS_DISK_FREE_MB.equals(tgdp.getName()))
		{
			updateOsDiskGraph(tgdp, "LogOsDiskFreeMb", "DataOsDiskFreeMb");
		}

		if (GRAPH_NAME_OS_DISK_USED_MB.equals(tgdp.getName()))
		{
			updateOsDiskGraph(tgdp, "LogOsDiskUsedMb", "DataOsDiskUsedMb");
		}

		if (GRAPH_NAME_OS_DISK_USED_PCT.equals(tgdp.getName()))
		{
			updateOsDiskGraph(tgdp, "LogOsDiskUsedPct", "DataOsDiskUsedPct");
		}

	}
	
	private void updateOsDiskGraph(TrendGraphDataPoint tgdp, String logColName, String dataColName)
	{
		Map<String, Double> diskMap = new LinkedHashMap<>();
		
		int LogOsDiskLabel_pos      = this.findColumn("LogOsDiskLabel");
		int LogOsDisk_pos           = this.findColumn("LogOsDisk");
		int LogOsFileName_pos       = this.findColumn("LogOsFileName");
		int LogColName_pos          = this.findColumn(logColName);
		
		int DataOsDiskLabel_pos     = this.findColumn("DataOsDiskLabel");
		int DataOsDisk_pos          = this.findColumn("DataOsDisk");
		int DataOsFileName_pos      = this.findColumn("DataOsFileName");
		int DataColName_pos         = this.findColumn(dataColName);

		// Error checking if columns exists
//		if (LogOsDisk_pos  == -1 || LogOsFileName_pos  == -1 || LogColName_pos  == -1) { _logger.error(tgdp.getName() + ": Cant find some columns in dataset. LogOsDisk="  + LogOsDisk_pos  + ", LogOsFileName="  + LogOsFileName_pos  + ", " + logColName  + "=" + LogColName_pos ); return; }
//		if (DataOsDisk_pos == -1 || DataOsFileName_pos == -1 || DataColName_pos == -1) { _logger.error(tgdp.getName() + ": Cant find some columns in dataset. DataOsDisk=" + DataOsDisk_pos + ", DataOsFileName=" + DataOsFileName_pos + ", " + dataColName + "=" + DataColName_pos); return; }
		if (LogOsDisk_pos  == -1 || LogOsFileName_pos  == -1 || LogColName_pos  == -1) { return; } // Azure do NOT have OS Data/Log information
		if (DataOsDisk_pos == -1 || DataOsFileName_pos == -1 || DataColName_pos == -1) { return; } // Azure do NOT have OS Data/Log information

		// Loop all rows and store values (duplicates will be discarded) in a MAP
		for (int r=0; r<this.size(); r++)
		{
			String LogOsDiskLabel      = ((LogOsDiskLabel_pos == -1) ? "" : this.getAbsString(r, LogOsDiskLabel_pos));
			String LogOsDisk           = this.getAbsString(r, LogOsDisk_pos);
			String LogOsFileName       = this.getAbsString(r, LogOsFileName_pos);
			Double LogColValue         = this.getAbsValueAsDouble(r, LogColName_pos);
			
			String DataOsDiskLabel     = ((DataOsDiskLabel_pos == -1) ? "" : this.getAbsString(r, DataOsDiskLabel_pos));
			String DataOsDisk          = this.getAbsString(r, DataOsDisk_pos);
			String DataOsFileName      = this.getAbsString(r, DataOsFileName_pos);
			Double DataColValue        = this.getAbsValueAsDouble(r, DataColName_pos);

			if (_logger.isDebugEnabled())
			{
				_logger.debug("createDataset():GRAPH-OS-DISK: " + getName() + ": "
						+ "LogOsDisk("         + LogOsDisk_pos         + ")='" + LogOsDisk         + "', "
						+ "LogOsFileName("     + LogOsFileName_pos     + ")='" + LogOsFileName     + "', "
						+ logColName + "("     + LogColName_pos        + ")='" + LogColValue       + "', "
						+ "DataOsDisk("        + DataOsDisk_pos        + ")='" + DataOsDisk        + "', "
						+ "DataOsFileName("    + DataOsFileName_pos    + ")='" + DataOsFileName    + "', "
						+ dataColName + "("    + DataColName_pos       + ")='" + DataColValue      + "'.");
			}

			// Maintain: _diskIdToLabel
			setDiskDescription(LogOsDisk , LogOsDiskLabel);
			setDiskDescription(DataOsDisk, DataOsDiskLabel);
			
			String logOsName  = LogOsDisk  == null ? "" : LogOsDisk;
			String dataOsName = DataOsDisk == null ? "" : DataOsDisk;
			
			if (StringUtil.isNullOrBlank(logOsName))  logOsName  = CounterControllerSqlServer.resolvFileNameToDirectory(LogOsFileName);
			if (StringUtil.isNullOrBlank(dataOsName)) dataOsName = CounterControllerSqlServer.resolvFileNameToDirectory(DataOsFileName);
			
			if (StringUtil.hasValue(LogOsDiskLabel)  && !logOsName .contains(" [")) logOsName  += " [" + LogOsDiskLabel  + "]";
			if (StringUtil.hasValue(DataOsDiskLabel) && !dataOsName.contains(" [")) dataOsName += " [" + DataOsDiskLabel + "]";

			diskMap.put(logOsName,  LogColValue);
			diskMap.put(dataOsName, DataColValue);
		}

		// Write 1 "line" for every OS Disk
		Double[] dArray = new Double[diskMap.size()];
		String[] lArray = new String[diskMap.size()];

		int d = 0;
		for (Entry<String, Double> entry : diskMap.entrySet())
		{
			lArray[d] = entry.getKey();
			dArray[d] = entry.getValue();
			d++;
		}

		// Set the values
		tgdp.setDataPoint(this.getTimestamp(), lArray, dArray);
	}

	/** A map (specific for Windows machines. Map&lt;DiskDrive, DiskLabel&gt; */
	private Map<String, String> _diskIdToLabel = new ConcurrentHashMap<>();
	
	private void setDiskDescription(String driveName, String labelName)
	{
		if (_diskIdToLabel == null)
			return;

		String tmpDriveName = driveName.trim();
		if (tmpDriveName.endsWith(":\\"))
			tmpDriveName = tmpDriveName.substring(0, tmpDriveName.length()-2); // looks like "D:\"  -- remove last ":\"

		tmpDriveName = tmpDriveName.trim();
		
		_diskIdToLabel.put(tmpDriveName, labelName);
	}
	/**
	 * Get a "Label" for a specific disk drive
	 * @param driveName       Name of the drive, for example "D", "D:", "D:\", "1 D:"
	 * @param doFormat        If you want to format in the following way: "$driveName [$label]"
	 * 
	 * @return 
	 * <ul>
	 *   <li>The label name of the driveName</li>
	 *   <li>or if doFormat=true "$driveName [$label]"</li>
	 *   <li>If the driveName can't be resolved, simply return the inputed "driveName"</li>
	 * </ul>
	 * 
	 * This may typically be called from: CmOsIoStat -- to Resolve "1 D:" --> "1 D: [labelName]"
	 */
	public String getDiskDescription(String driveName, boolean doFormat)
	{
		if (StringUtil.isNullOrBlank(driveName))
			return driveName;

		if (_diskIdToLabel == null)
			return driveName;
		
		if (_diskIdToLabel.isEmpty())
			return driveName;
		
		// 
		String tmpDriveName = driveName.trim();
		if (tmpDriveName.matches("^[0-9] .*")) tmpDriveName = tmpDriveName.substring(2);                          // looks like "1 D:" -- remove "1 "
		if (tmpDriveName.endsWith("\\"))       tmpDriveName = tmpDriveName.substring(0, tmpDriveName.length()-1); // looks like "D:\"  -- remove last "\"
		if (tmpDriveName.endsWith(":"))        tmpDriveName = tmpDriveName.substring(0, tmpDriveName.length()-1); // looks like "D:"   -- remove last ":"

		String labelName = _diskIdToLabel.get(tmpDriveName);
		if (labelName == null)
		{
			// NOT Found, return input...
			return driveName;
		}
		else
		{
			if (doFormat)
				return driveName + " [" + labelName + "]";

			return labelName;
		}
	}

	@Override
	public Class<?> getColumnClass(int columnIndex)
	{
		// use CHECKBOX for column "HasShowPlan"
		String colName = getColumnName(columnIndex);

		if      ("OldestTranHasSqlText" .equals(colName)) return Boolean.class;
		else if ("OldestTranHasShowPlan".equals(colName)) return Boolean.class;
		else return super.getColumnClass(columnIndex);
	}

	@Override
	public String getToolTipTextOnTableCell(MouseEvent e, String colName, Object cellValue, int modelRow, int modelCol) 
	{
		// SQL TEXT
		if ("OldestTranHasSqlText".equals(colName))
		{
			// Find 'OldestTranSqlText' column, is so get it and set it as the tool tip
			int pos = findColumn("OldestTranSqlText");
			if (pos > 0)
			{
				Object cellVal = getValueAt(modelRow, pos);
				if (cellVal instanceof String)
					return (String) cellVal;
			}
		}
		if ("OldestTranSqlText".equals(colName))
		{
			return cellValue == null ? null : cellValue.toString();
		}
		
		// SHOWPLAN
		if ("OldestTranHasShowPlan".equals(colName))
		{
			// Find 'OldestTranShowPlanText' column, is so get it and set it as the tool tip
			int pos = findColumn("OldestTranShowPlanText");
			if (pos > 0)
			{
				Object cellVal = getValueAt(modelRow, pos);
				if (cellVal instanceof String)
				{
					//return (String) cellVal;
					return ToolTipSupplierSqlServer.createXmlPlanTooltip( (String) cellVal );
				}
			}
		}
		if ("OldestTranShowPlanText".equals(colName))
		{
//			return cellValue == null ? null : cellValue.toString();
			return cellValue == null ? null : ToolTipSupplierSqlServer.createXmlPlanTooltip(cellValue.toString());
		}
		
		// LOCKS
		if ("OldestTranHasLocks".equals(colName))
		{
			// Find 'OldestTranLocks' column, is so get it and set it as the tool tip
			int pos = findColumn("OldestTranLocks");
			if (pos > 0)
			{
				Object cellVal = getValueAt(modelRow, pos);
				if (cellVal instanceof String)
					//return (String) cellVal;
					return "<html><pre>" + cellVal + "</pre></html>";
			}
		}
		if ("OldestTranLocks".equals(colName))
		{
			return cellValue == null ? null : "<html><pre>" + cellValue + "</pre></html>";
		}

		// ADR - Persistent Version Store (built from this row only, so it also works for recorded/offline data)
		if ("PvsSizeInMb".equals(colName) || "PvsCleanupLagInMin".equals(colName) || "PvsCleanupWait".equals(colName))
		{
			if (cellValue == null)
				return "<html>ADR (Accelerated Database Recovery) is not enabled for this database.</html>";

			// Get a cell value (from the same row) as a String
			java.util.function.Function<String, String> val = (col) -> {
				int pos = findColumn(col);
				Object o = pos < 0 ? null : getValueAt(modelRow, pos);
				return o == null ? null : o.toString();
			};

			String pvsMb      = val.apply("PvsSizeInMb");
			String usedDataMb = val.apply("DataSizeUsedInMb");
			String lagMin     = val.apply("PvsCleanupLagInMin");
			String waitStr    = val.apply("PvsCleanupWait");
			String dbname     = val.apply("DBName");

			String pctOfUsed = "";
			double pvsMbDbl      = StringUtil.parseDouble(pvsMb, -1);
			double usedDataMbDbl = StringUtil.parseDouble(usedDataMb, -1);
			if (pvsMbDbl >= 0 && usedDataMbDbl > 0)
				pctOfUsed = String.format(java.util.Locale.US, " (%.1f%% of the used data space, %.1f MB)", pvsMbDbl / usedDataMbDbl * 100.0, usedDataMbDbl);

			StringBuilder sb = new StringBuilder();
			sb.append("<html>");
			sb.append("<b>ADR - Persistent Version Store (PVS)</b> for database <b>").append(dbname).append("</b><br>");
			sb.append("<table border=0 cellspacing=0 cellpadding=1>");
			sb.append("<tr><td><b>PVS Size</b></td><td>").append(pvsMb).append(" MB").append(pctOfUsed).append("</td></tr>");
			sb.append("<tr><td><b>Cleanup Lag</b></td><td>").append(lagMin).append(" minutes (0 or 1 is normal, the cleaner runs about once a minute)</td></tr>");
			sb.append("<tr><td><b>Cleanup Wait</b></td><td>").append(waitStr).append("</td></tr>");

			// If the blocker is the oldest transaction in THIS database, we know more about it (from the OldestTran* columns)
			if (waitStr != null && (waitStr.startsWith("ACTIVE_TRANSACTION") || waitStr.startsWith("ACTIVE_SNAPSHOT")))
			{
				String oldestTranSpid = val.apply("OldestTranSpid");
				if (oldestTranSpid != null && waitStr.contains("spid=" + oldestTranSpid + ","))
				{
					sb.append("<tr><td colspan=2><br><b>The blocker is the oldest transaction in this database:</b></td></tr>");
					sb.append("<tr><td><b>Seconds</b></td><td>").append(val.apply("OldestTranInSeconds")).append("</td></tr>");
					sb.append("<tr><td><b>Name</b></td><td>"   ).append(val.apply("OldestTranName")).append("</td></tr>");
					sb.append("<tr><td><b>Program</b></td><td>").append(val.apply("OldestTranProg")).append("</td></tr>");
					sb.append("<tr><td><b>User</b></td><td>"   ).append(val.apply("OldestTranUser")).append("</td></tr>");
					sb.append("<tr><td><b>Host</b></td><td>"   ).append(val.apply("OldestTranHost")).append("</td></tr>");
				}
				else
				{
					sb.append("<tr><td colspan=2><br>The blocker is <b>not</b> the oldest transaction in this database (it can be in another database). See 'Active Statements' or 'Sessions' for that spid.</td></tr>");
				}
			}
			sb.append("</table>");

			// What to do
			String todo = null;
			if (waitStr == null)                                  todo = null;
			else if (waitStr.startsWith("ACTIVE_TRANSACTION"))    todo = "End the transaction (commit, rollback or kill the spid).";
			else if (waitStr.startsWith("ACTIVE_SNAPSHOT"))       todo = "End the SNAPSHOT isolation transaction (commit, rollback or kill the spid). Note: it holds back PVS cleanup in <b>all</b> ADR databases.";
			else if (waitStr.startsWith("AG_SECONDARY"))          todo = "A query on a readable secondary replica holds back cleanup on the primary. Look for long running queries on the secondary replicas.";
			else if (waitStr.startsWith("ABORTED_TRANSACTIONS"))  todo = "Aborted transactions are normally cleaned within a minute. If this stays, run the manual cleanup below.";
			else if (waitStr.startsWith("CLEANER_RUNNING"))       todo = "The PVS cleaner is running right now (SQL Server 2022+: if it takes a long time, consider the server option 'ADR cleaner thread count').";
			else if (waitStr.startsWith("CLEANER_NOT_YET_RUN"))   todo = "The PVS cleaner has not run since SQL Server started (it normally runs within a minute or two).";

			sb.append("<br>");
			if (todo != null)
				sb.append("<b>What to do:</b> ").append(todo).append("<br>");
			sb.append("<b>Manual cleanup:</b> <code>EXEC sys.sp_persistent_version_cleanup '").append(dbname).append("'</code><br>");
			sb.append("</html>");
			return sb.toString();
		}

		return super.getToolTipTextOnTableCell(e, colName, cellValue, modelRow, modelCol);
	}
//	/** add HTML around the string, and translate linebreaks into <br> */
//	private String toHtmlString(String in, boolean breakLines)
//	{
//		String str = in;
//		str = str.replaceAll("<", "&lt;");
//		str = str.replaceAll(">", "&gt;");
//		if (breakLines)
//			str = StringUtil.makeApproxLineBreak(in, 150, 5, "\n");
//		str = str.replaceAll("\\n", "<br>");
//
//		return "<html><pre>" + str + "</pre></html>";
//	}

	@Override
	public void localCalculation(CounterSample newSample)
	{
		// make: column 'program_name' with value "SQLAgent - TSQL JobStep (Job 0x38AAD6888E5C5E408DE573B0A25EE970 : Step 1)"
		// into:                                  "SQLAgent - TSQL JobStep (Job '<name-of-the-job>' : Step 1 '<name-of-the-step>')
		SqlServerCmUtils.localCalculation_resolveSqlAgentProgramName(newSample);


		boolean getTempdbSpidUsage = Configuration.getCombinedConfiguration().getBooleanProperty(CmSummary.PROPKEY_sample_tempdbSpidUsage, CmSummary.DEFAULT_sample_tempdbSpidUsage);

		int pos_OldestTranSpid         = -1; 
		int pos_OldestTranHasLocks     = -1; 
		int pos_OldestTranLocks        = -1;
		int pos_most_recent_sql_text   = -1;
		
		// Find column Id's
		List<String> colNames = newSample.getColNames();
		if (colNames == null)
			return;

		for (int colId=0; colId < colNames.size(); colId++) 
		{
			String colName = colNames.get(colId);

			if      (colName.equals("OldestTranSpid"))         pos_OldestTranSpid         = colId;
			else if (colName.equals("OldestTranHasLocks"))     pos_OldestTranHasLocks     = colId;
			else if (colName.equals("OldestTranLocks"))        pos_OldestTranLocks        = colId;
			else if (colName.equals("most_recent_sql_text"))   pos_most_recent_sql_text   = colId;
		}

		// Fix 'DataOsDisk' and 'LogOsDisk'
		// For Windows it means ... in {log|data}OsDisk set value: X: [disk Label]
		// For Linux   it means ... in {log|data}OsDisk set value: Linux Directory name from the {Log|Data}OsFileName
		boolean fixOsDisk = true;
		if (fixOsDisk)
		{
			int LogOsDiskLabel_pos      = newSample.findColumn("LogOsDiskLabel");
			int LogOsDisk_pos           = newSample.findColumn("LogOsDisk");
			int LogOsFileName_pos       = newSample.findColumn("LogOsFileName");

			int DataOsDiskLabel_pos     = newSample.findColumn("DataOsDiskLabel");
			int DataOsDisk_pos          = newSample.findColumn("DataOsDisk");
			int DataOsFileName_pos      = newSample.findColumn("DataOsFileName");
			
			if (LogOsDisk_pos != -1 && DataOsDisk_pos != -1) // On Azure the OS Log/Data is unknown
			{
				for(int r=0; r<newSample.getRowCount(); r++)
				{
					String LogOsDiskLabel      = ((LogOsDiskLabel_pos == -1) ? "" : newSample.getValueAsString(r, LogOsDiskLabel_pos));
					String LogOsDisk           = newSample.getValueAsString(r, LogOsDisk_pos);
					String LogOsFileName       = newSample.getValueAsString(r, LogOsFileName_pos);
					
					String DataOsDiskLabel     = ((DataOsDiskLabel_pos == -1) ? "" : newSample.getValueAsString(r, DataOsDiskLabel_pos));
					String DataOsDisk          = newSample.getValueAsString(r, DataOsDisk_pos);
					String DataOsFileName      = newSample.getValueAsString(r, DataOsFileName_pos);
					
					if (_logger.isDebugEnabled())
						_logger.debug("createDataset():GRAPH-OS-DISK: " + getName() + ": "
								+ "LogOsDiskLabel("    + LogOsDiskLabel_pos    + ")='" + LogOsDiskLabel    + "', "
								+ "LogOsDisk("         + LogOsDisk_pos         + ")='" + LogOsDisk         + "', "
								+ "LogOsFileName("     + LogOsFileName_pos     + ")='" + LogOsFileName     + "', "
								+ "DataOsDiskLabel("   + DataOsDiskLabel_pos   + ")='" + DataOsDiskLabel   + "', "
								+ "DataOsDisk("        + DataOsDisk_pos        + ")='" + DataOsDisk        + "', "
								+ "DataOsFileName("    + DataOsFileName_pos    + ")='" + DataOsFileName    + "'.");

					String logOsName  = LogOsDisk  == null ? "" : LogOsDisk ;
					String dataOsName = DataOsDisk == null ? "" : DataOsDisk;
					
					if (StringUtil.isNullOrBlank(logOsName))  logOsName  = CounterControllerSqlServer.resolvFileNameToDirectory(LogOsFileName);
					if (StringUtil.isNullOrBlank(dataOsName)) dataOsName = CounterControllerSqlServer.resolvFileNameToDirectory(DataOsFileName);

					if (StringUtil.hasValue(LogOsDiskLabel)  && !logOsName .contains(" [")) logOsName  += " [" + LogOsDiskLabel  + "]";
					if (StringUtil.hasValue(DataOsDiskLabel) && !dataOsName.contains(" [")) dataOsName += " [" + DataOsDiskLabel + "]";

//System.out.println("localCalculation(CounterSample newSample) -- {log|data}OsDisk to value: r=" + r + ": logOsName=|" + logOsName + "|, dataOsName=|" + dataOsName + "|.     LogOsFileName=|"+LogOsFileName+"|, DataOsFileName=|"+DataOsFileName+"|. RESOLVED: L=|"+CounterControllerSqlServer.resolvFileNameToDirectory(LogOsFileName)+"|, D=|"+CounterControllerSqlServer.resolvFileNameToDirectory(DataOsFileName)+"|.");
					if (_logger.isDebugEnabled())
						_logger.debug("localCalculation(CounterSample newSample) -- {log|data}OsDisk to value: r=" + r + ": logOsName=|" + logOsName + "|, dataOsName=|" + dataOsName + "|.");
						
					newSample.setValueAt(logOsName , r, LogOsDisk_pos);
					newSample.setValueAt(dataOsName, r, DataOsDisk_pos);
				}
			}
		}

		// Used to NOT lookup AFTER first time it happened in THIS loop
		int getLockSummaryForSpid_timeoutOnPrevoisLookup_rowId = -1;
		
		// Loop on all rows
		for (int rowId = 0; rowId < newSample.getRowCount(); rowId++)
		{
//			OldestTranLocks
			Object oval_OldestTranSpid = newSample.getValueAt(rowId, pos_OldestTranSpid);
			if (oval_OldestTranSpid != null && oval_OldestTranSpid instanceof Number)
			{
				Configuration conf = Configuration.getCombinedConfiguration();
//				boolean getShowplan   = conf.getBooleanProperty(PROPKEY_sample_showplan,   DEFAULT_sample_showplan);
//				boolean getMonSqltext = conf.getBooleanProperty(PROPKEY_sample_monSqlText, DEFAULT_sample_monSqlText);
				boolean getLocks      = conf.getBooleanProperty(PROPKEY_sample_locks,   DEFAULT_sample_locks);

				int OldestTranSpid = ((Number)newSample.getValueAt(rowId, pos_OldestTranSpid)).intValue();

				if (OldestTranSpid > 0) // NULL result from the DBMS is translated as 0... so lets not hope that the SPID 0 has issues.
				{
					//---------------------------------------------
					// Get locks
					//---------------------------------------------
					String sysLocks = "This was disabled";
					if (getLocks)
					{
						if (getLockSummaryForSpid_timeoutOnPrevoisLookup_rowId != -1)
						{
							sysLocks = "Timeout - on rowId=" + getLockSummaryForSpid_timeoutOnPrevoisLookup_rowId + ", so skipping LockSummary for this ActiveStatement (spid=" + OldestTranSpid + ")";
						}
						else
						{
							try
							{
								sysLocks  = SqlServerUtils.getLockSummaryForSpid(getCounterController().getMonConnection(), OldestTranSpid, this, true, false);
								if (sysLocks == null)
									sysLocks = NO_LOCKS_WAS_FOUND; // "No locks was found"; //sysLocks = "Not Available";
							}
							catch (TimeoutException ex)
							{
								sysLocks = "Timeout - when getting lock information: " + ex.getMessage();
								getLockSummaryForSpid_timeoutOnPrevoisLookup_rowId = rowId;
							}						
						}
					}

					// Set the values: *Has* and *Text*
					boolean b = true;

					b = !"This was disabled".equals(sysLocks) && !NO_LOCKS_WAS_FOUND.equals(sysLocks) && !"Timeout - when getting lock information".equals(sysLocks);
					newSample.setValueAt(Boolean.valueOf(b), rowId, pos_OldestTranHasLocks);
					newSample.setValueAt(sysLocks,       rowId, pos_OldestTranLocks);

					//---------------------------------------------
					// Get tempdb space usage
					//---------------------------------------------
					if (getTempdbSpidUsage)
					{
						// 1: Get tempdb info about 'oldestOpenTranSpid', and if we have a value:
						//    2: Set values for columns
						//       - OldestTranTempdbUsageMbAll
						//       - OldestTranTempdbUsageMbUser
						//       - OldestTranTempdbUsageMbInternal
						//       (if the above columns can't be found... Simply write a message to the error log)
						TempdbUsagePerSpid.TempDbSpaceInfo spaceInfo = TempdbUsagePerSpid.getInstance().getEntryForSpid(OldestTranSpid);
						if (spaceInfo != null)
						{
							newSample.setValueAt(spaceInfo.getTotalSpaceUsedInMb()         , rowId, "OldestTranTempdbUsageMbAll");
							newSample.setValueAt(spaceInfo.getUserObjectSpaceUsedInMb()    , rowId, "OldestTranTempdbUsageMbUser");
							newSample.setValueAt(spaceInfo.getInternalObjectSpaceUsedInMb(), rowId, "OldestTranTempdbUsageMbInternal");
						}
					} // end: getTempdbSpidUsage
				} // end: OldestTranSpid > 0
			} // end: HAS: oval_OldestTranSpid

			
			// "fix" SQL Text -- If SQL Starts with ")", simply remove it
			if (pos_most_recent_sql_text != -1)
			{
				String lastKnownSql = newSample.getValueAsString(rowId, pos_most_recent_sql_text);
				if (lastKnownSql != null && lastKnownSql.startsWith(")"))
				{
					lastKnownSql = lastKnownSql.substring(1);
					newSample.setValueAt(lastKnownSql, rowId, pos_most_recent_sql_text);
				}
			}

		} // end: Loop on all rows
	}
	
	private static final String NO_LOCKS_WAS_FOUND = "No locks was found";
	
	
	/**
	 * The provider for the 'LowDbFreeSpaceInMb' and 'LowDbFreeSpaceInPct' alarms: the database row and the data size graphs from the CURRENT data,
	 * and at CANCEL: the free data space now.
	 * <p>
	 * Called from AlarmHandler on: Raise, RE-RAISE &amp; CANCEL
	 *
	 * @param r              The row the alarm is about (only used to get its PK)
	 * @param thresholdUnit  " MB" or "%"
	 * @param dbname         The database name (used when the row is gone)
	 * @param threshold      The threshold
	 */
	private AlarmDescriptionProvider createDataFreeSpaceDescriptionProvider(int r, String thresholdUnit, String dbname, Number threshold)
	{
		return new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), threshold)
		{
			// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised, the graphs are from the CURRENT data
			@Override
			public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
			{
				String rowPk = getRowPk();
				int    rowId = cm.getAbsRowIdForPkValue(rowPk);

				String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
				String label   = "Database '" + ldbname + "'";

				if (rowId != -1)
				{
					// Always: (RAISE, RE-RAISE, CANCEL) - Set graph values
					String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
					String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

					extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DATASIZE_LEFT_MB , ldbname);
					extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DATASIZE_USED_PCT, ldbname);

					// ADR: the Persistent Version Store (PVS) is stored in the data files, and is often the reason why the database is full
					Double pvsSizeInMb = cm.getAbsValueAsDouble(rowId, "PvsSizeInMb"); // NULL if ADR is not enabled
					if (pvsSizeInMb != null)
					{
						Double usedDataInMb = cm.getAbsValueAsDouble(rowId, "DataSizeUsedInMb");
						String pctOfUsed    = (usedDataInMb != null && usedDataInMb > 0) ? String.format(java.util.Locale.US, " (%.1f%% of the used data space)", pvsSizeInMb / usedDataInMb * 100.0) : "";
						String pvsInfo      = "ADR: the Persistent Version Store (PVS) uses " + pvsSizeInMb + " MB" + pctOfUsed + ", PvsCleanupWait='" + cm.getAbsString(rowId, "PvsCleanupWait") + "'.";

						extendedDescText = pvsInfo + "\n\n" + extendedDescText;
						extendedDescHtml = "<b>" + pvsInfo + "</b><br><br>" + extendedDescHtml;
						extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_PVS_SIZE_MB, ldbname);
					}
					alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

					// Set CANCEL message (values that was found AFTER last raise/re-raise event)
					if (AlarmPhase.CANCEL.equals(phase))
					{
						Double DataSizeFreeInMb = cm.getAbsValueAsDouble(rowId, "DataSizeFreeInMb");
						Double DataSizeUsedPct  = cm.getAbsValueAsDouble(rowId, "DataSizeUsedPct");

						String cancelMsg = getAlarmCancelText(label + ": free data space", toAlarmCancelValue(DataSizeFreeInMb) + " MB, " + toAlarmCancelValue(DataSizeUsedPct) + "% used", thresholdUnit);
						alarmEvent.setCancelDescription(cancelMsg);
					}
				}
				else
				{
					if (AlarmPhase.CANCEL.equals(phase))
					{
						alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
					}
				}
			}
		};
	}

	/**
	 * The provider for the 'LowLogFreeSpaceInMb' and 'LowLogFreeSpaceInPct' alarms: the database row and the log size graphs from the CURRENT data,
	 * and at CANCEL: the free log space now.
	 * <p>
	 * Called from AlarmHandler on: Raise, RE-RAISE &amp; CANCEL
	 *
	 * @param r              The row the alarm is about (only used to get its PK)
	 * @param thresholdUnit  " MB" or "%"
	 * @param dbname         The database name (used when the row is gone)
	 * @param threshold      The threshold
	 */
	private AlarmDescriptionProvider createLogFreeSpaceDescriptionProvider(int r, String thresholdUnit, String dbname, Number threshold)
	{
		return new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), threshold)
		{
			// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised, the graphs are from the CURRENT data
			@Override
			public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
			{
				String rowPk = getRowPk();
				int    rowId = cm.getAbsRowIdForPkValue(rowPk);

				String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
				String label   = "Database '" + ldbname + "'";

				if (rowId != -1)
				{
					// Always: (RAISE, RE-RAISE, CANCEL) - Set graph values
					String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
					String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

					extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_LOGSIZE_LEFT_MB , ldbname);
					extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_LOGSIZE_USED_PCT, ldbname);
					alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

					// Set CANCEL message (values that was found AFTER last raise/re-raise event)
					if (AlarmPhase.CANCEL.equals(phase))
					{
						Double LogSizeFreeInMb = cm.getAbsValueAsDouble(rowId, "LogSizeFreeInMb");
						Double LogSizeUsedPct  = cm.getAbsValueAsDouble(rowId, "LogSizeUsedPct");

						String cancelMsg = getAlarmCancelText(label + ": free log space", toAlarmCancelValue(LogSizeFreeInMb) + " MB, " + toAlarmCancelValue(LogSizeUsedPct) + "% used", thresholdUnit);
						alarmEvent.setCancelDescription(cancelMsg);
					}
				}
				else
				{
					if (AlarmPhase.CANCEL.equals(phase))
					{
						alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
					}
				}
			}
		};
	}

	/**
	 * The provider for the 'LowOsDiskFreeSpaceInMb' and 'LowOsDiskFreeSpaceInPct' alarms: the database row and the OS disk graphs from the CURRENT data,
	 * and at CANCEL: the free space of the disk now.
	 * <p>
	 * Called from AlarmHandler on: Raise, RE-RAISE &amp; CANCEL
	 *
	 * @param r              The row the alarm is about (the database, only used to get its PK)
	 * @param thresholdUnit  " MB" or "%"
	 * @param dbname         The database name (used when the row is gone)
	 * @param disk           "Data" or "Log": the disk of the database the alarm is about (the one with the least free space)
	 * @param diskLabel      The mount point text, used in the CANCEL text
	 * @param threshold      The threshold
	 */
	private AlarmDescriptionProvider createOsDiskFreeSpaceDescriptionProvider(int r, String thresholdUnit, String dbname, String disk, String diskLabel, Number threshold)
	{
		return new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), threshold)
		{
			// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised, the graphs are from the CURRENT data
			@Override
			public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
			{
				String rowPk = getRowPk();   // the database row (PK 'database_id')
				int    rowId = cm.getAbsRowIdForPkValue(rowPk);

				String label = "OS disk '" + diskLabel + "'";

				if (rowId != -1)
				{
					// Always: (RAISE, RE-RAISE, CANCEL) - Set graph values
					String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
					String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

					extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_OS_DISK_FREE_MB);
					extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_OS_DISK_USED_PCT);
					alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

					// Set CANCEL message (values that was found AFTER last raise/re-raise event)
					if (AlarmPhase.CANCEL.equals(phase))
					{
						Double OsDiskFreeMb  = cm.getAbsValueAsDouble(rowId, disk + "OsDiskFreeMb");
						Double OsDiskUsedPct = cm.getAbsValueAsDouble(rowId, disk + "OsDiskUsedPct");

						String cancelMsg = getAlarmCancelText(label + ": free space", toAlarmCancelValue(OsDiskFreeMb) + " MB, " + toAlarmCancelValue(OsDiskUsedPct) + "% used", thresholdUnit);
						alarmEvent.setCancelDescription(cancelMsg);
					}
				}
				else
				{
					if (AlarmPhase.CANCEL.equals(phase))
					{
						alarmEvent.setCancelDescription(getAlarmCancelTextGone("Database '" + dbname + "' (" + label + ")"));
					}
				}
			}
		};
	}

	private static final String NOT_CHECKED_ON_THIS_REPLICA = ". The role of the database has changed: old backups are now checked on another replica (" + BackupCheck.PROPKEY_onRole + ").";

	/** Role of ONE database, from 'ag_role'. No role = not in an Availability Group (or Azure SQL Database). RESOLVING = UNKNOWN */
	static ServerRole getDatabaseRole(String agRole)
	{
		if (StringUtil.isNullOrBlank(agRole))     return ServerRole.STANDALONE;
		if ("PRIMARY"  .equalsIgnoreCase(agRole)) return ServerRole.PRIMARY;
		if ("SECONDARY".equalsIgnoreCase(agRole)) return ServerRole.STANDBY;
		return ServerRole.UNKNOWN;
	}

	@Override
	public void sendAlarmRequest()
	{
		if ( ! hasDiffData() )
			return;
		
		if ( ! AlarmHandler.hasInstance() )
			return;

		AlarmHandler alarmHandler = AlarmHandler.getInstance();
		
		CountersModel cm = this;
		String dbmsSrvName = cm.getServerName();

		boolean debugPrint = System.getProperty(DbxEnvironment.SEND_ALARM_REQUEST_DEBUG, "false").equalsIgnoreCase("true");

		
		
		// Lists used by Availability Group checks
		List<String> agMandaroryDbnamesList           = Collections.emptyList();
		List<String> agMandaroryDbnamesSkipList       = Collections.emptyList();
		List<String> agMandaroryDbnamesSkipSystemList = Collections.emptyList();

		int dbCountWithAg = 0; // Count number of databases that IS PART of a Availability Group
		if (hasColumn("ag_name"))
		{
			for (int r=0; r<cm.getDiffRowCount(); r++)
			{
				String ag_name = cm.getAbsString(r, "ag_name");
				if (StringUtil.hasValue(ag_name))
					dbCountWithAg++;
			}

			// Get list of Availability Group -- database names which might be "Mandatory" or part of the "SkipList"
			if (dbCountWithAg > 0)
			{
				agMandaroryDbnamesList           = StringUtil.parseCommaStrToList(Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_AgMandatoryDbnames          , DEFAULT_alarm_AgMandatoryDbnames          ), true);
				agMandaroryDbnamesSkipList       = StringUtil.parseCommaStrToList(Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_AgMandatoryDbnamesSkip      , DEFAULT_alarm_AgMandatoryDbnamesSkip      ), true);
				agMandaroryDbnamesSkipSystemList = StringUtil.parseCommaStrToList(Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_AgMandatoryDbnamesSkipSystem, DEFAULT_alarm_AgMandatoryDbnamesSkipSystem), true);
			}
		}
		
		
		
		// If some databases (in Db/Log dump) is not available... we may still want to alarm, due to "any" reason
		// So add those databases to the below list, and make decitions after looping all databases
		List<String> examedDbList  = new ArrayList<>();
		
		for (int r=0; r<cm.getDiffRowCount(); r++)
		{
			String dbname = cm.getAbsString(r, "DBName");

			// add examined DB's to list... so we can detect missing databases, and make alarms *after* the db-loop is done 
			examedDbList.add(dbname);

			//-------------------------------------------------------
			// Long running transaction
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("OldestTranInSeconds"))
			{
				Double OldestTranInSeconds = cm.getAbsValueAsDouble(r, "OldestTranInSeconds");
				if (OldestTranInSeconds != null)
				{
					// Check for "No locks was found" 
					String OldestTranLocks = cm.getAbsString(r, "OldestTranLocks");
					if (NO_LOCKS_WAS_FOUND.equals(OldestTranLocks))
					{
						// Reset OldestTranInSeconds to -1
						if (debugPrint || _logger.isDebugEnabled())
							System.out.println("##### sendAlarmRequest(" + cm.getName() + "): dbname='" + dbname + "', OldestTranInSeconds='" + OldestTranInSeconds + "'. BUT OldestTranLocks='" + NO_LOCKS_WAS_FOUND + "' -- Setting: OldestTranInSeconds to: -1");
						OldestTranInSeconds = Double.valueOf(-1);
					}

					int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_OldestTranInSeconds, DEFAULT_alarm_OldestTranInSeconds);

					if (debugPrint || _logger.isDebugEnabled())
						System.out.println("##### sendAlarmRequest(" + cm.getName() + "): threshold=" + threshold + ", dbname='" + dbname + "', OldestTranInSeconds='" + OldestTranInSeconds + "'.");

					if (OldestTranInSeconds.intValue() > threshold)
					{
						// Get OldestTranName
						String OldestTranName = cm.getAbsString(r, "OldestTranName");
						String OldestTranProg = cm.getAbsString(r, "OldestTranProg");
						String OldestTranUser = cm.getAbsString(r, "OldestTranUser");
						String OldestTranHost = cm.getAbsString(r, "OldestTranHost");
						
						// Get config 'skip some transaction names'
						String skipTranNameRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_OldestTranInSecondsSkipTranName, DEFAULT_alarm_OldestTranInSecondsSkipTranName);
						String skipTranProgRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_OldestTranInSecondsSkipTranProg, DEFAULT_alarm_OldestTranInSecondsSkipTranProg);
						String skipTranUserRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_OldestTranInSecondsSkipTranUser, DEFAULT_alarm_OldestTranInSecondsSkipTranUser);
						String skipTranHostRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_OldestTranInSecondsSkipTranHost, DEFAULT_alarm_OldestTranInSecondsSkipTranHost);

						// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
						boolean doAlarm = true;

						// The below could have been done with nested if(skip-name), if(skip-prog), if(skip-user), if(skip-host) doAlarm=true; 
						// Below is more readable, from a variable context point-of-view, but HARDER to understand
						// to *continue*: doAlarm needs to be true AND (regExp is empty OR not-matching)
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipTranNameRegExp) || ! OldestTranName.matches(skipTranNameRegExp)));
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipTranProgRegExp) || ! OldestTranProg.matches(skipTranProgRegExp)));
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipTranUserRegExp) || ! OldestTranUser.matches(skipTranUserRegExp)));
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipTranHostRegExp) || ! OldestTranHost.matches(skipTranHostRegExp)));

						if (doAlarm)
						{
							AlarmEvent ae = new AlarmEventLongRunningTransaction(cm, threshold, dbname, OldestTranInSeconds, OldestTranName);

							// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
							ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
							{
								// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
								@Override
								public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
								{
									String rowPk = getRowPk();
									int    rowId = cm.getAbsRowIdForPkValue(rowPk);

									String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
									String label   = "Database '" + ldbname + "'";

									if (rowId != -1)
									{
										// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
										String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
										String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

										// ADR: if this transaction is what holds back cleanup of the Persistent Version Store (PVS), say so
										String  pvsCleanupWait = cm.getAbsString        (rowId, "PvsCleanupWait");   // empty if ADR is not enabled
										Integer oldestTranSpid = cm.getAbsValueAsInteger(rowId, "OldestTranSpid");
										if (pvsCleanupWait != null && oldestTranSpid != null && pvsCleanupWait.startsWith("ACTIVE_") && pvsCleanupWait.contains("spid=" + oldestTranSpid + ","))
										{
											String pvsInfo = "ADR: this transaction also holds back cleanup of the Persistent Version Store (PVS)."
											               + " PVS in this database is " + cm.getAbsValueAsDouble(rowId, "PvsSizeInMb") + " MB, and grows until the transaction ends.";

											extendedDescText = pvsInfo + "\n\n" + extendedDescText;
											extendedDescHtml = "<b>" + pvsInfo + "</b><br><br>" + extendedDescHtml;
											extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_PVS_SIZE_MB, ldbname);
										}
										alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

										// Set CANCEL message (values that was found AFTER last raise/re-raise event)
										if (AlarmPhase.CANCEL.equals(phase))
										{
											Double OldestTranInSeconds = cm.getAbsValueAsDouble(rowId, "OldestTranInSeconds");

											if (OldestTranInSeconds == null || OldestTranInSeconds < 0)
												alarmEvent.setCancelDescription(label + ": there is no open transaction now");
											else
												alarmEvent.setCancelDescription(getAlarmCancelText(label + ": the oldest open transaction", OldestTranInSeconds.intValue() + " seconds", " seconds"));
										}
									}
									else
									{
										if (AlarmPhase.CANCEL.equals(phase))
										{
											alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
										}
									}
								}
							});
							
							// Information about how to disable this alarm
							ae.createAlarmOptionsMessage(this, "OldestTranInSeconds");

							alarmHandler.addAlarm( ae );
						}
					}
				}
			}

			
//			//-------------------------------------------------------
//			// Full transaction log
//			//-------------------------------------------------------
//			if (isSystemAlarmsForColumnEnabledAndInTimeRange("TransactionLogFull"))
//			{
//				Double TransactionLogFull = cm.getAbsValueAsDouble(r, "TransactionLogFull");
//				if (TransactionLogFull != null)
//				{
//					if (debugPrint || _logger.isDebugEnabled())
//						System.out.println("##### sendAlarmRequest("+cm.getName()+"): dbname='"+dbname+"', TransactionLogFull='"+TransactionLogFull+"'.");
//
//					int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_TransactionLogFull, DEFAULT_alarm_TransactionLogFull);
//					if (TransactionLogFull.intValue() > threshold)
//					{
//						String extendedDescText = cm.toTextTableString(DATA_RATE, r);
//						String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, r, true, false, false);
//						AlarmEvent ae = new AlarmEventFullTranLog(cm, threshold, dbname);
//						ae.setExtendedDescription(extendedDescText, extendedDescHtml);
//						
//						alarmHandler.addAlarm( ae );
//						//alarmHandler.addAlarm( new AlarmEventFullTranLog(cm, threshold, dbname) );
//					}
//				}
//			}


			//-------------------------------------------------------
			// DATA Size usage
			//-------------------------------------------------------
			// figgure out a "rule" for how to do this...
			// - skip smaller databases ??? (what is the limit)
			// - Use PCT or Actual MB Left (for example a database with: dataSize=491,520 MB, freeDataSize=35,180 MB, dataSizeUsedPct=92.8) 
			//                              should this be alarmed??? it still got 35 GB space left, but it's at 92 PCT Usage...


			//-------------------------------------------------------
			// LOG Size usage
			//-------------------------------------------------------
			// figgure out a "rule" for how to do this...
			// - Simular situation as above...
			// - BUT if we got little LOG Space left we need to alarm quickly - maybe LogSizeUsedPct can be used here
			//   what about "mixed data and log" should that be considdered.


//			//-------------------------------------------------------
//			// LastBackupFailed
//			//-------------------------------------------------------
//			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LastBackupFailed"))
//			{
//				Double val = cm.getAbsValueAsDouble(r, "LastBackupFailed");
//				if (val != null)
//				{
//					int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastBackupFailed, DEFAULT_alarm_LastBackupFailed);
//					if (val.intValue() > threshold)
//					{
//						alarmHandler.addAlarm( new AlarmEventLastBackupFailed(cm, dbname, threshold) );
//					}
//				}
//			}

			// Old backups: only checked on the replica where backups are expected (primary / secondary)
			ServerRole dbRole             = getDatabaseRole(cm.getAbsString(r, "ag_role"));
			boolean    isBackupChecked    = BackupCheck.isAgeCheckedFor(dbRole);
			boolean    isLogBackupChecked = BackupCheck.isLogAgeCheckedFor(dbRole);

			//-------------------------------------------------------
			// LastDbBackupAgeInHours
			//-------------------------------------------------------
			if (isBackupChecked && isSystemAlarmsForColumnEnabledAndInTimeRange("LastDbBackupAgeInHours"))
			{
				Double val = cm.getAbsValueAsDouble(r, "LastDbBackupAgeInHours");
				if (val == null)
					val = -1.0;
				
				int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastDbBackupAgeInHours, DEFAULT_alarm_LastDbBackupAgeInHours);

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LastDbBackupAgeInHours -- dbname='" + dbname + "', threshold=" + threshold + ", val='" + val + "'.");

				if (val.intValue() > threshold || val.intValue() < 0)
				{
					// Get config 'skip some transaction names'
					String keepDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastDbBackupAgeInHoursForDbs,  DEFAULT_alarm_LastDbBackupAgeInHoursForDbs);
					String skipDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastDbBackupAgeInHoursSkipDbs, DEFAULT_alarm_LastDbBackupAgeInHoursSkipDbs);
					String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastDbBackupAgeInHoursForSrv,  DEFAULT_alarm_LastDbBackupAgeInHoursForSrv);
					String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastDbBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastDbBackupAgeInHoursSkipSrv);

					// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
					boolean doAlarm = true;

					// The below could have been done with nested if(keep-db), if(keep-srv), if(!skipDb), if(!skipSrv) doAlarm=true; 
					// Below is more readable, from a variable context point-of-view, but HARDER to understand
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepDbRegExp)  ||   dbname     .matches(keepDbRegExp ))); //     matches the KEEP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipDbRegExp)  || ! dbname     .matches(skipDbRegExp ))); // NO match in the SKIP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp

					// Suppress val=-1 only when doAlarm=true came from default pass-through (no keep rules).
					// If a keep rule explicitly matched this db/srv, honour it even for val=-1.
					if (doAlarm && val.intValue() < 0)
					{
						boolean keptExplicitly = ( ! StringUtil.isNullOrBlank(keepDbRegExp)  && dbname     .matches(keepDbRegExp ))
						                      || ( ! StringUtil.isNullOrBlank(keepSrvRegExp) && dbmsSrvName.matches(keepSrvRegExp));
						if ( ! keptExplicitly )
							doAlarm = false;
					}

					if (doAlarm)
					{
						String lastBackupDate = cm.getAbsValue(r, "LastDbBackupTime") + "";
						
						AlarmEvent ae = new AlarmEventOldBackup(cm, threshold, dbname, lastBackupDate, val.intValue());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
									String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
									String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);
									alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										Double LastDbBackupAgeInHours = cm.getAbsValueAsDouble(rowId, "LastDbBackupAgeInHours");
										Object LastDbBackupTime       = cm.getAbsValue        (rowId, "LastDbBackupTime");

										String cancelMsg = getAlarmCancelText(label + ": the last full backup", toAlarmCancelValue(LastDbBackupAgeInHours) + " hours old (" + toAlarmCancelValue(LastDbBackupTime) + ")", " hours");
										if ( ! BackupCheck.isAgeCheckedFor(getDatabaseRole(cm.getAbsString(rowId, "ag_role"))) )
											cancelMsg += NOT_CHECKED_ON_THIS_REPLICA;
										alarmEvent.setCancelDescription(cancelMsg);
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});
						
						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LastDbBackupAgeInHours");

						alarmHandler.addAlarm( ae );
					}
				}
			}

			//-------------------------------------------------------
			// LastDbBackupAgeInHours
			//-------------------------------------------------------
			if (isBackupChecked && isSystemAlarmsForColumnEnabledAndInTimeRange("LastIncDbBackupAgeInHours"))
			{
				Double val = cm.getAbsValueAsDouble(r, "LastIncDbBackupAgeInHours");
				if (val == null)
					val = -1.0;
				
				int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastIncDbBackupAgeInHours, DEFAULT_alarm_LastIncDbBackupAgeInHours);

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LastIncDbBackupAgeInHours -- dbname='" + dbname + "', threshold=" + threshold + ", val='" + val + "'.");

				if (val.intValue() > threshold || val.intValue() < 0)
				{
					// Get config 'skip some transaction names'
					String keepDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastIncDbBackupAgeInHoursForDbs,  DEFAULT_alarm_LastIncDbBackupAgeInHoursForDbs);
					String skipDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipDbs, DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipDbs);
					String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastIncDbBackupAgeInHoursForSrv,  DEFAULT_alarm_LastIncDbBackupAgeInHoursForSrv);
					String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipSrv);

					// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
					boolean doAlarm = true;

					// The below could have been done with nested if(keep-db), if(keep-srv), if(!skipDb), if(!skipSrv) doAlarm=true;
					// Below is more readable, from a variable context point-of-view, but HARDER to understand
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepDbRegExp)  ||   dbname     .matches(keepDbRegExp ))); //     matches the KEEP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipDbRegExp)  || ! dbname     .matches(skipDbRegExp ))); // NO match in the SKIP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp

					// Suppress val=-1 only when doAlarm=true came from default pass-through (no keep rules).
					// If a keep rule explicitly matched this db/srv, honour it even for val=-1.
					if (doAlarm && val.intValue() < 0)
					{
						boolean keptExplicitly = ( ! StringUtil.isNullOrBlank(keepDbRegExp)  && dbname     .matches(keepDbRegExp ))
						                      || ( ! StringUtil.isNullOrBlank(keepSrvRegExp) && dbmsSrvName.matches(keepSrvRegExp));
						if ( ! keptExplicitly )
							doAlarm = false;
					}

					if (doAlarm)
					{
						String lastBackupDate = cm.getAbsValue(r, "LastIncDbBackupTime") + "";
						
						AlarmEvent ae = new AlarmEventOldIncrementalBackup(cm, threshold, dbname, lastBackupDate, val.intValue());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
									String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
									String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);
									alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										Double LastIncDbBackupAgeInHours = cm.getAbsValueAsDouble(rowId, "LastIncDbBackupAgeInHours");
										Object LastIncDbBackupTime       = cm.getAbsValue        (rowId, "LastIncDbBackupTime");

										String cancelMsg = getAlarmCancelText(label + ": the last incremental backup", toAlarmCancelValue(LastIncDbBackupAgeInHours) + " hours old (" + toAlarmCancelValue(LastIncDbBackupTime) + ")", " hours");
										if ( ! BackupCheck.isAgeCheckedFor(getDatabaseRole(cm.getAbsString(rowId, "ag_role"))) )
											cancelMsg += NOT_CHECKED_ON_THIS_REPLICA;
										alarmEvent.setCancelDescription(cancelMsg);
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});
						
						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LastIncDbBackupAgeInHours");

						alarmHandler.addAlarm( ae );
					}
				}
			}

			//-------------------------------------------------------
			// LastLogBackupAgeInHours
			//-------------------------------------------------------
			if (isLogBackupChecked && isSystemAlarmsForColumnEnabledAndInTimeRange("LastLogBackupAgeInHours"))
			{
				Double val = cm.getAbsValueAsDouble(r, "LastLogBackupAgeInHours");
				if (val == null)
					val = -1.0;
				
				int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastLogBackupAgeInHours, DEFAULT_alarm_LastLogBackupAgeInHours);

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LastLogBackupAgeInHours -- dbname='" + dbname + "', threshold=" + threshold + ", val='" + val + "'.");

				if (val.intValue() > threshold || val.intValue() < 0)
				{
					// Get config 'skip some transaction names'
					String keepDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastLogBackupAgeInHoursForDbs,  DEFAULT_alarm_LastLogBackupAgeInHoursForDbs);
					String skipDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastLogBackupAgeInHoursSkipDbs, DEFAULT_alarm_LastLogBackupAgeInHoursSkipDbs);
					String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastLogBackupAgeInHoursForSrv,  DEFAULT_alarm_LastLogBackupAgeInHoursForSrv);
					String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastLogBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastLogBackupAgeInHoursSkipSrv);

					// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
					boolean doAlarm = true;

					// The below could have been done with nested if(keep-db), if(keep-srv), if(!skipDb), if(!skipSrv) doAlarm=true;
					// Below is more readable, from a variable context point-of-view, but HARDER to understand
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepDbRegExp)  ||   dbname     .matches(keepDbRegExp ))); //     matches the KEEP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipDbRegExp)  || ! dbname     .matches(skipDbRegExp ))); // NO match in the SKIP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp

					// Suppress val=-1 only when doAlarm=true came from default pass-through (no keep rules).
					// If a keep rule explicitly matched this db/srv, honour it even for val=-1.
					if (doAlarm && val.intValue() < 0)
					{
						boolean keptExplicitly = ( ! StringUtil.isNullOrBlank(keepDbRegExp)  && dbname     .matches(keepDbRegExp ))
						                      || ( ! StringUtil.isNullOrBlank(keepSrvRegExp) && dbmsSrvName.matches(keepSrvRegExp));
						if ( ! keptExplicitly )
							doAlarm = false;
					}

					if (doAlarm)
					{
						String lastBackupDate = cm.getAbsValue(r, "LastLogBackupTime") + "";
						
						AlarmEvent ae = new AlarmEventOldTranLogBackup(cm, threshold, dbname, lastBackupDate, val.intValue());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
									String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
									String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);
									alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										Double LastLogBackupAgeInHours = cm.getAbsValueAsDouble(rowId, "LastLogBackupAgeInHours");
										Object LastLogBackupTime       = cm.getAbsValue        (rowId, "LastLogBackupTime");

										String cancelMsg = getAlarmCancelText(label + ": the last log backup", toAlarmCancelValue(LastLogBackupAgeInHours) + " hours old (" + toAlarmCancelValue(LastLogBackupTime) + ")", " hours");
										if ( ! BackupCheck.isLogAgeCheckedFor(getDatabaseRole(cm.getAbsString(rowId, "ag_role"))) )
											cancelMsg += NOT_CHECKED_ON_THIS_REPLICA;
										alarmEvent.setCancelDescription(cancelMsg);
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});
						
						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LastLogBackupAgeInHours");

						alarmHandler.addAlarm( ae );
					}
				}
			}
			
			//-------------------------------------------------------
			// LowDbFreeSpaceInMb
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LowDbFreeSpaceInMb"))
			{
				Double freeMb    = cm.getAbsValueAsDouble(r, "DataSizeFreeInMb");
				Double usedPct   = cm.getAbsValueAsDouble(r, "DataSizeUsedPct");
				Number threshold = getDbFreeSpaceThreshold(dbname, _map_alarm_LowDbFreeSpaceInMb); // This uses dbname.matches(map:anyKey)

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LowDbFreeSpaceInMb -- dbname='" + dbname + "', threshold=" + threshold + ", freeMb='" + freeMb + "', usedPct='" + usedPct + "'.");

				if (freeMb != null && usedPct != null && threshold != null)
				{
					if (freeMb.intValue() < threshold.intValue())
					{
						AlarmEvent ae = new AlarmEventLowDbFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.intValue());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, createDataFreeSpaceDescriptionProvider(r, " MB", dbname, threshold));
						
						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LowDbFreeSpaceInMb");

						alarmHandler.addAlarm( ae );
						//alarmHandler.addAlarm( new AlarmEventLowDbFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.intValue()) );
					}
				}
			}

			//-------------------------------------------------------
			// LowLogFreeSpaceInMb
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LowLogFreeSpaceInMb"))
			{
				Double freeMb     = cm.getAbsValueAsDouble(r, "LogSizeFreeInMb");
				Double usedPct    = cm.getAbsValueAsDouble(r, "LogSizeUsedPct");
				Number threshold = getDbFreeSpaceThreshold(dbname, _map_alarm_LowLogFreeSpaceInMb); // This uses dbname.matches(map:anyKey)

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LowLogFreeSpaceInMb -- dbname='" + dbname + "', threshold=" + threshold + ", freeMb='" + freeMb + "', usedPct='" + usedPct + "'.");

				if (freeMb != null && usedPct != null && threshold != null)
				{
					if (freeMb.intValue() < threshold.intValue())
					{
						AlarmEvent ae = new AlarmEventLowLogFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.intValue());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, createLogFreeSpaceDescriptionProvider(r, " MB", dbname, threshold));

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LowLogFreeSpaceInMb");

						alarmHandler.addAlarm( ae );
						//alarmHandler.addAlarm( new AlarmEventLowLogFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.intValue()) );
					}
				}
			}

			//-------------------------------------------------------
			// LowDbFreeSpaceInPct
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LowDbFreeSpaceInPct"))
			{
				Double freeMb     = cm.getAbsValueAsDouble(r, "DataSizeFreeInMb");
				Double usedPct    = cm.getAbsValueAsDouble(r, "DataSizeUsedPct");
				Number threshold = getDbFreeSpaceThreshold(dbname, _map_alarm_LowDbFreeSpaceInPct); // This uses dbname.matches(map:anyKey)

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LowDbFreeSpaceInPct -- dbname='" + dbname + "', threshold=" + threshold + ", freeMb='" + freeMb + "', usedPct='" + usedPct + "'.");

				if (freeMb != null && usedPct != null && threshold != null)
				{
					if (usedPct > threshold.doubleValue())
					{
						AlarmEvent ae = new AlarmEventLowDbFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.doubleValue());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, createDataFreeSpaceDescriptionProvider(r, "%", dbname, threshold));

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LowDbFreeSpaceInPct");

						alarmHandler.addAlarm( ae );
						//alarmHandler.addAlarm( new AlarmEventLowDbFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.doubleValue()) );
					}
				}
			}
			
			//-------------------------------------------------------
			// LowLogFreeSpaceInPct
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LowLogFreeSpaceInPct"))
			{
				Double freeMb     = cm.getAbsValueAsDouble(r, "LogSizeFreeInMb");
				Double usedPct    = cm.getAbsValueAsDouble(r, "LogSizeUsedPct");
				Number threshold = getDbFreeSpaceThreshold(dbname, _map_alarm_LowLogFreeSpaceInPct); // This uses dbname.matches(map:anyKey)

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LowLogFreeSpaceInPct -- dbname='" + dbname + "', threshold=" + threshold + ", freeMb='" + freeMb + "', usedPct='" + usedPct + "'.");

				if (freeMb != null && usedPct != null && threshold != null)
				{
					if (usedPct > threshold.doubleValue())
					{
						AlarmEvent ae = new AlarmEventLowLogFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.doubleValue());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, createLogFreeSpaceDescriptionProvider(r, "%", dbname, threshold));

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LowLogFreeSpaceInPct");

						alarmHandler.addAlarm( ae );
						//alarmHandler.addAlarm( new AlarmEventLowLogFreeSpace(cm, dbname, freeMb.intValue(), usedPct, threshold.doubleValue()) );
					}
				}
			}

			
			//-------------------------------------------------------
			// LowOsDiskFreeSpaceInMb  -- MB
			// 
			// - for either DATA or LOG
			//   take: data or log with the lowest 'freeMb'
			//   use 'OsVolume' or if dont't exists: use directory of FileName... 
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LowOsDiskFreeSpaceInMb"))
			{
				Double dataFreeMb  = cm.getAbsValueAsDouble(r, "DataOsDiskFreeMb");
				Double dataUsedPct = cm.getAbsValueAsDouble(r, "DataOsDiskUsedPct");
				Double logFreeMb   = cm.getAbsValueAsDouble(r, "LogOsDiskFreeMb");
				Double logUsedPct  = cm.getAbsValueAsDouble(r, "LogOsDiskUsedPct");

				Double freeMb     = -99d;
				Double usedPct    = -99d;

//FIXME; Double is OBJECT and not a 'double' ... so we need to do xxx.equal(yyy) 
//And this issue id probably in ALOT of places...

				if (dataFreeMb  != null && logFreeMb  != null) freeMb  = Math.min(dataFreeMb,  logFreeMb);
				if (dataUsedPct != null && logUsedPct != null) usedPct = Math.max(dataUsedPct, logUsedPct);
				
				Number threshold = getDbFreeSpaceThreshold(dbname, _map_alarm_LowOsDiskFreeSpaceInMb); // This uses dbname.matches(map:anyKey)

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LowOsDiskFreeSpaceInMb -- dbname='" + dbname + "', threshold=" + threshold + ", freeMb='" + freeMb + "', usedPct='" + usedPct + "'.");

				if (freeMb != -99d && usedPct != -99d && threshold != null)
				{
					if (freeMb.intValue() < threshold.intValue()) // FREE-MB CHECK
					{
						String osVolume   = "";
						String osFileName = "";

						if (freeMb.equals(logFreeMb))
						{
							String lbl  = cm.getAbsString(r, "LogOsDiskLabel");
							osVolume    = cm.getAbsString(r, "LogOsDisk");
							osFileName  = cm.getAbsString(r, "LogOsFileName");

							if (StringUtil.hasValue(osVolume) && !osVolume.contains(" [") && StringUtil.hasValue(lbl))
								osVolume += " [" + lbl + "]";
						}

						if (freeMb.equals(dataFreeMb))
						{
							String lbl  = cm.getAbsString(r, "DataOsDiskLabel");
							osVolume    = cm.getAbsString(r, "DataOsDisk");
							osFileName  = cm.getAbsString(r, "DataOsFileName");

							if (StringUtil.hasValue(osVolume) && !osVolume.contains(" [") && StringUtil.hasValue(lbl))
								osVolume += " [" + lbl + "]";
						}
						
						// If 'osVolume' is empty... try to get the File directory...
						String mountPoint = osVolume;
						if (StringUtil.isNullOrBlank(mountPoint))
						{
							mountPoint = "-unknown-";
							if (StringUtil.hasValue(osFileName))
								mountPoint = CounterControllerSqlServer.resolvFileNameToDirectory(osFileName);
						}
//_logger.info("---DEBUG---: LowOsDiskFreeSpaceInMb --- "
//		+ "freeMb="      + freeMb      + ", usedPct="    + usedPct    + ", "
//		+ "dataFreeMb="  + dataFreeMb  + ", logFreeMb="  + logFreeMb  + ", "
//		+ "dataUsedPct=" + dataUsedPct + ", logUsedPct=" + logUsedPct + ", "
//		+ "osVolume="    + osVolume    + ", osFileName=" + osFileName + ", "
//		+ "mountPoint="  + mountPoint  + ", threshold="  + threshold  + ".");
						
						AlarmEvent ae = new AlarmEventLowOsDiskFreeSpace(cm, mountPoint, freeMb.intValue(), usedPct, threshold.intValue()); // NOTE: threshold is Integer = MB

						// The disk the alarm is about: the database's Data or Log disk (decided above, the same way as 'mountPoint')
						final String disk       = freeMb.equals(dataFreeMb)   ? "Data" : "Log";
						final String diskLabel  = mountPoint;

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, createOsDiskFreeSpaceDescriptionProvider(r, " MB", dbname, disk, diskLabel, threshold));

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LowOsDiskFreeSpaceInMb");

						alarmHandler.addAlarm( ae );
					}
				}
			}

			//-------------------------------------------------------
			// LowOsDiskFreeSpaceInPct  -- PCT
			// 
			// - for either DATA or LOG
			//   take: data or log with the highest 'usedPct'
			//   use 'OsVolume' or if dont't exists: use directory of FileName... 
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LowOsDiskFreeSpaceInPct"))
			{
				Double dataFreeMb  = cm.getAbsValueAsDouble(r, "DataOsDiskFreeMb");
				Double dataUsedPct = cm.getAbsValueAsDouble(r, "DataOsDiskUsedPct");
				Double logFreeMb   = cm.getAbsValueAsDouble(r, "LogOsDiskFreeMb");
				Double logUsedPct  = cm.getAbsValueAsDouble(r, "LogOsDiskUsedPct");

				Double freeMb     = -99d;
				Double usedPct    = -99d;

				if (dataFreeMb  != null && logFreeMb  != null) freeMb  = Math.min(dataFreeMb,  logFreeMb);
				if (dataUsedPct != null && logUsedPct != null) usedPct = Math.max(dataUsedPct, logUsedPct);
				
				Number threshold = getDbFreeSpaceThreshold(dbname, _map_alarm_LowOsDiskFreeSpaceInPct); // This uses dbname.matches(map:anyKey)
	
				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LowOsDiskFreeSpaceInPct -- dbname='" + dbname + "', threshold=" + threshold + ", freeMb='" + freeMb + "', usedPct='" + usedPct + "'.");

				if (freeMb != -99d && usedPct != -99d && threshold != null)
				{
					if (usedPct > threshold.doubleValue()) // Percent CHECK
					{
						String osVolume   = "";
						String osFileName = "";
						if (usedPct.equals(logUsedPct))
						{
							String lbl  = cm.getAbsString(r, "LogOsDiskLabel");
							osVolume    = cm.getAbsString(r, "LogOsDisk");
							osFileName  = cm.getAbsString(r, "LogOsFileName");

							if (StringUtil.hasValue(osVolume) && !osVolume.contains(" [")  && StringUtil.hasValue(lbl))
								osVolume += " [" + lbl + "]";
						}
						if (usedPct.equals(dataUsedPct))
						{
							String lbl  = cm.getAbsString(r, "DataOsDiskLabel");
							osVolume    = cm.getAbsString(r, "DataOsDisk");
							osFileName  = cm.getAbsString(r, "DataOsFileName");

							if (StringUtil.hasValue(osVolume) && !osVolume.contains(" [")  && StringUtil.hasValue(lbl))
								osVolume += " [" + lbl + "]";
						}

						// If 'osVolume' is empty... try to get the File directory...
						String mountPoint = osVolume;
						if (StringUtil.isNullOrBlank(mountPoint))
						{
							mountPoint = "-unknown-";
							if (StringUtil.hasValue(osFileName))
								mountPoint = CounterControllerSqlServer.resolvFileNameToDirectory(osFileName);
						}
						
//_logger.info("---DEBUG---: LowOsDiskFreeSpaceInPct --- "
//		+ "freeMb="      + freeMb      + ", usedPct="    + usedPct    + ", "
//		+ "dataFreeMb="  + dataFreeMb  + ", logFreeMb="  + logFreeMb  + ", "
//		+ "dataUsedPct=" + dataUsedPct + ", logUsedPct=" + logUsedPct + ", "
//		+ "osVolume="    + osVolume    + ", osFileName=" + osFileName + ", "
//		+ "mountPoint="  + mountPoint  + ", threshold="  + threshold  + ".");
												
						AlarmEvent ae = new AlarmEventLowOsDiskFreeSpace(cm, mountPoint, freeMb.intValue(), usedPct, threshold.doubleValue()); // NOTE: threshold is Double = PCT

						// The disk the alarm is about: the database's Data or Log disk (decided above, the same way as 'mountPoint')
						final String disk       = usedPct.equals(dataUsedPct) ? "Data" : "Log";
						final String diskLabel  = mountPoint;

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, createOsDiskFreeSpaceDescriptionProvider(r, "%", dbname, disk, diskLabel, threshold));
						
						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "LowOsDiskFreeSpaceInPct");

						alarmHandler.addAlarm( ae );
					}
				}
			}

			
			//-------------------------------------------------------
			// DbState, check: user_access_desc & state_desc
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("DbState"))
			{
				String user_access_desc = cm.getAbsString(r, "user_access_desc");
				String state_desc       = cm.getAbsString(r, "state_desc");

				if (user_access_desc != null && state_desc != null)
				{
					String alarm = "";

					// This will ALWAYS return a Pattern
					Pattern p = getDbStatePattern(dbname, _map_alarm_DbState);

					// check: 'user_access_desc'
					if (user_access_desc != null && !p.matcher(user_access_desc).matches())
						alarm += "user_access='" + user_access_desc + "'";

					// check: 'state_desc'
					if (state_desc != null && !p.matcher(state_desc).matches())
						alarm += (StringUtil.isNullOrBlank(alarm) ? "" : ", ") + "state='" + state_desc + "'";

					if (StringUtil.hasValue(alarm))
					{
						AlarmEvent ae = new AlarmEventDatabaseState(cm, dbname, alarm, p.pattern());

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), null)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
									String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
									String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);
									alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										String state_desc       = cm.getAbsString(rowId, "state_desc");
										String user_access_desc = cm.getAbsString(rowId, "user_access_desc");

										String cancelMsg = getAlarmCancelText(label + ": state", "'" + state_desc + "', user access '" + user_access_desc + "'");
										alarmEvent.setCancelDescription(cancelMsg);
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});

						// If the database is in SINGLE_USER Mode, then set TTL (Time To Live) to 10 minutes
						// Because the database that ARE in single user mode will not always be available, which means the alarms will be RAISED/CANCELED often...
						// due to the WHERE has_dbaccess(d.name) != 0  -- (HAS_DBACCESS returns 0 if the database is in single-user mode and the database is in use by another user.)
						// So this is a "try" to limit/reduce number of faulty 'RAIS/CANCEL' due to other users are using the database
						if (user_access_desc.equals("SINGLE_USER"))
						{
							int ttlMs = 10 * 60 * 1000;
							ae.setTimeToLive(ttlMs);
						}
						
						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "DbState");

						alarmHandler.addAlarm( ae );
					}
				}
			}

			//-------------------------------------------------------
			// QsIsOk
			//-------------------------------------------------------
//TestThis;
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("QsIsOk") && isQueryStoreEnabledForDatabaseAtRow(r))
			{
				String QsIsOk = cm.getAbsString(r, "QsIsOk");
				
				if (QsIsOk != null)
				{
					String expectedStr = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_QsIsOk, DEFAULT_alarm_QsIsOk);

					if (debugPrint || _logger.isDebugEnabled())
						System.out.println("##### sendAlarmRequest(" + cm.getName() + "): QsUsedSpaceInPct -- dbname='" + dbname + "', expectedStr=" + expectedStr + ", QsIsOk='" + QsIsOk + "'.");

					if ( ! QsIsOk.equals(expectedStr) ) // NOT EQUAL
					{
						String qsDesiredState   = cm.getAbsString       (r, "QsDesiredState");
						String qsActualState    = cm.getAbsString       (r, "QsActualState");
						Double qsReadOnlyReason = cm.getAbsValueAsDouble(r, "QsReadOnlyReason");

						AlarmEvent ae = new AlarmEventQueryStoreUnexpectedState(cm, dbname, qsDesiredState, qsActualState, qsReadOnlyReason, expectedStr);

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), null)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
									String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
									String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);
									alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										String QsIsOk = cm.getAbsString(rowId, "QsIsOk");

										String cancelMsg = getAlarmCancelText(label + ": Query Store status", "'" + QsIsOk + "'");
										alarmEvent.setCancelDescription(cancelMsg);
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});
						
						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "QsIsOk");

						alarmHandler.addAlarm( ae );
					}
				}
			}
			//-------------------------------------------------------
			// QsUsedSpaceInPct
			//-------------------------------------------------------
//TestThis;
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("QsUsedSpaceInPct") && isQueryStoreEnabledForDatabaseAtRow(r))
			{
				Double QsUsedSpaceInPct = cm.getAbsValueAsDouble(r, "QsUsedSpaceInPct");

				if (QsUsedSpaceInPct != null)
				{
					Double threshold = Configuration.getCombinedConfiguration().getDoubleProperty(PROPKEY_alarm_QsUsedSpaceInPct, DEFAULT_alarm_QsUsedSpaceInPct);

					if (debugPrint || _logger.isDebugEnabled())
						System.out.println("##### sendAlarmRequest(" + cm.getName() + "): QsUsedSpaceInPct -- dbname='" + dbname + "', threshold=" + threshold + ", QsUsedSpaceInPct='" + QsUsedSpaceInPct + "'.");

					Double QsMaxSizeInMb   = cm.getAbsValueAsDouble(r, "QsMaxSizeInMb");
					Double QsUsedSpaceInMb = cm.getAbsValueAsDouble(r, "QsUsedSpaceInMb");
					Double QsFreeSpaceInMb = cm.getAbsValueAsDouble(r, "QsFreeSpaceInMb");
					
					if (QsUsedSpaceInPct > threshold.doubleValue())
					{
						AlarmEvent ae = new AlarmEventQueryStoreLowFreeSpace(cm, dbname, QsUsedSpaceInPct, QsMaxSizeInMb, QsUsedSpaceInMb, QsFreeSpaceInMb, AlarmEventQueryStoreLowFreeSpace.Type.PCT, threshold);

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
									String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
									String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

//									extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_XXX, dbname);
									alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										Double QsUsedSpaceInPct = cm.getAbsValueAsDouble(rowId, "QsUsedSpaceInPct");
										Double QsFreeSpaceInMb  = cm.getAbsValueAsDouble(rowId, "QsFreeSpaceInMb");

										String cancelMsg = getAlarmCancelText(label + ": Query Store", toAlarmCancelValue(QsUsedSpaceInPct) + "% used, " + toAlarmCancelValue(QsFreeSpaceInMb) + " MB free", "%");
										alarmEvent.setCancelDescription(cancelMsg);
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "QsUsedSpaceInPct");

						alarmHandler.addAlarm( ae );
					}
				}
			}
			//-------------------------------------------------------
			// QsFreeSpaceInMb
			//-------------------------------------------------------
//TestThis;
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("QsFreeSpaceInMb") && isQueryStoreEnabledForDatabaseAtRow(r))
			{
				Double QsFreeSpaceInMb = cm.getAbsValueAsDouble(r, "QsFreeSpaceInMb");

				if (QsFreeSpaceInMb != null)
				{
					Double threshold = Configuration.getCombinedConfiguration().getDoubleProperty(PROPKEY_alarm_QsFreeSpaceInMb, DEFAULT_alarm_QsFreeSpaceInMb);

					if (debugPrint || _logger.isDebugEnabled())
						System.out.println("##### sendAlarmRequest(" + cm.getName() + "): QsUsedSpaceInPct -- dbname='" + dbname + "', threshold=" + threshold + ", QsFreeSpaceInMb='" + QsFreeSpaceInMb + "'.");

					Double QsMaxSizeInMb    = cm.getAbsValueAsDouble(r, "QsMaxSizeInMb");
					Double QsUsedSpaceInMb  = cm.getAbsValueAsDouble(r, "QsUsedSpaceInMb");
					Double QsUsedSpaceInPct = cm.getAbsValueAsDouble(r, "QsUsedPct");

					// Only check this if the MAX size is well above the threshold (otherwise if Query Store is SMALL then we will always get this alarm)  
					if (QsMaxSizeInMb > (threshold * 2))
					{
						if (QsFreeSpaceInMb < threshold.doubleValue())
						{
							AlarmEvent ae = new AlarmEventQueryStoreLowFreeSpace(cm, dbname, QsUsedSpaceInPct, QsMaxSizeInMb, QsUsedSpaceInMb, QsFreeSpaceInMb, AlarmEventQueryStoreLowFreeSpace.Type.MB, threshold);

							// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
							ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
							{
								// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
								@Override
								public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
								{
									String rowPk = getRowPk();
									int    rowId = cm.getAbsRowIdForPkValue(rowPk);

									String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
									String label   = "Database '" + ldbname + "'";

									if (rowId != -1)
									{
										// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
										String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
										String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

//										extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_XXX, dbname);
										alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

										// Set CANCEL message (values that was found AFTER last raise/re-raise event)
										if (AlarmPhase.CANCEL.equals(phase))
										{
											Double QsUsedSpaceInPct = cm.getAbsValueAsDouble(rowId, "QsUsedSpaceInPct");
											Double QsFreeSpaceInMb  = cm.getAbsValueAsDouble(rowId, "QsFreeSpaceInMb");

											String cancelMsg = getAlarmCancelText(label + ": Query Store", toAlarmCancelValue(QsUsedSpaceInPct) + "% used, " + toAlarmCancelValue(QsFreeSpaceInMb) + " MB free", " MB");
											alarmEvent.setCancelDescription(cancelMsg);
										}
									}
									else
									{
										if (AlarmPhase.CANCEL.equals(phase))
										{
											alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
										}
									}
								}
							});
							
							// Information about how to disable this alarm
							ae.createAlarmOptionsMessage(this, "QsFreeSpaceInMb");

							alarmHandler.addAlarm( ae );
						}
					}
				}
			}

			//-------------------------------------------------------
			// LastGoodCheckDbDays
			//-------------------------------------------------------
//TestThis;
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LastGoodCheckDbDays"))
			{
				// Skip tempdb, model
				if ( ! StringUtil.equalsAny(dbname, "tempdb", "model") )
				{
					// Only if we has the column... which was introduced in: 2016 SP2
					if (cm.findColumn("LastGoodCheckDbDays") != -1)
					{
						Double LastGoodCheckDbDays = cm.getAbsValueAsDouble(r, "LastGoodCheckDbDays");
						String LastGoodCheckDbTime = cm.getAbsValue(r, "LastGoodCheckDbTime") + "";

//						int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastGoodCheckDbDays, DEFAULT_alarm_LastGoodCheckDbDays);
						Number threshold = getDbFreeSpaceThreshold(dbname, _map_alarm_LastGoodCheckDbDays); // This uses dbname.matches(map:anyKey)

						if (debugPrint || _logger.isDebugEnabled())
							System.out.println("##### sendAlarmRequest(" + cm.getName() + "): LastGoodCheckDbDays -- dbname='" + dbname + "', threshold=" + threshold + ", LastGoodCheckDbDays='" + LastGoodCheckDbDays + "'.");

						if (threshold != null && LastGoodCheckDbDays != null && LastGoodCheckDbDays.intValue() > threshold.intValue())
						{
							AlarmEvent ae = new AlarmEventDbccCheckdbAge(cm, dbname, LastGoodCheckDbDays.intValue(), LastGoodCheckDbTime, threshold.intValue());

							// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
							ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
							{
								// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
								@Override
								public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
								{
									String rowPk = getRowPk();
									int    rowId = cm.getAbsRowIdForPkValue(rowPk);

									String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
									String label   = "Database '" + ldbname + "'";

									if (rowId != -1)
									{
										// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
										String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
										String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);
										alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

										// Set CANCEL message (values that was found AFTER last raise/re-raise event)
										if (AlarmPhase.CANCEL.equals(phase))
										{
											Double LastGoodCheckDbDays = cm.getAbsValueAsDouble(rowId, "LastGoodCheckDbDays");
											Object LastGoodCheckDbTime = cm.getAbsValue        (rowId, "LastGoodCheckDbTime");

											String cancelMsg = getAlarmCancelText(label + ": the last good CHECKDB", toAlarmCancelValue(LastGoodCheckDbDays) + " days old (" + toAlarmCancelValue(LastGoodCheckDbTime) + ")", " days");
											alarmEvent.setCancelDescription(cancelMsg);
										}
									}
									else
									{
										if (AlarmPhase.CANCEL.equals(phase))
										{
											alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
										}
									}
								}
							});
							
							// Information about how to disable this alarm
							ae.createAlarmOptionsMessage(this, "LastGoodCheckDbDays");

							alarmHandler.addAlarm( ae );
						}
					}
				}
			} // end: LastGoodCheckDbDays
			
			//-------------------------------------------------------
			// AgMandatoryDbnames
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("AgMandatoryDbnames") && dbCountWithAg > 0)
			{
				String ag_name = cm.getAbsString(r, "ag_name");
				if (StringUtil.isNullOrBlank(ag_name))
				{
					if ( StringUtil.matchesAny(dbname, agMandaroryDbnamesList) )
					{
						String info = "part-of-mandatory-list=" + agMandaroryDbnamesList;
						AlarmEvent ae = new AlarmEventDbNotInHadr(cm, dbname, info);

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), null)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										String ag_name = cm.getAbsString(rowId, "ag_name");

										if (StringUtil.hasValue(ag_name))
											alarmEvent.setCancelDescription(label + " is now in Availability Group '" + ag_name + "'");
										else
											alarmEvent.setCancelDescription(label + " is still not in an Availability Group (the alarm settings may have changed)");
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "AgMandatoryDbnames");

						alarmHandler.addAlarm( ae );
					}
				}
			} // end: MandatoryDbnames

			//-------------------------------------------------------
			// AgMandatoryDbnamesSkip
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("AgMandatoryDbnamesSkip") && dbCountWithAg > 0)
			{
				// Skip System databases like: master, tempdb, model, msdb, SSISDB, ReportServer, ReportServerTempDB
				if ( ! StringUtil.matchesAny(dbname, agMandaroryDbnamesSkipSystemList) )
				{
					String ag_name = cm.getAbsString(r, "ag_name");
					if (StringUtil.isNullOrBlank(ag_name))
					{
						if ( StringUtil.matchesAny(dbname, agMandaroryDbnamesSkipList) )
						{
							_logger.debug("Database '" + dbname + "' does NOT belong to a Availability Group. But NO Alarm since it's part of the SKIP List: " + agMandaroryDbnamesSkipList);
						}
						else
						{
							String info = "not-part-of-skip-list=" + agMandaroryDbnamesSkipList;
							AlarmEvent ae = new AlarmEventDbNotInHadr(cm, dbname, info);

							// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
							ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), null)
							{
								// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
								@Override
								public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
								{
									String rowPk = getRowPk();
									int    rowId = cm.getAbsRowIdForPkValue(rowPk);

									String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
									String label   = "Database '" + ldbname + "'";

									if (rowId != -1)
									{
										// Set CANCEL message (values that was found AFTER last raise/re-raise event)
										if (AlarmPhase.CANCEL.equals(phase))
										{
											String ag_name = cm.getAbsString(rowId, "ag_name");

											if (StringUtil.hasValue(ag_name))
												alarmEvent.setCancelDescription(label + " is now in Availability Group '" + ag_name + "'");
											else
												alarmEvent.setCancelDescription(label + " is still not in an Availability Group (the alarm settings may have changed)");
										}
									}
									else
									{
										if (AlarmPhase.CANCEL.equals(phase))
										{
											alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
										}
									}
								}
							});

							// Information about how to disable this alarm
							ae.createAlarmOptionsMessage(this, "AgMandatoryDbnamesSkip");

							alarmHandler.addAlarm( ae );
						}
					}
				}
			} // end: MandatoryDbnamesSkip


			//-------------------------------------------------------
			// DbGrow/LogGrow (when the database increases in size)
			//-------------------------------------------------------
			//-------------------------------------------------------
			// DbSizeInMbDiff
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("DbSizeInMbDiff"))
			{
				Double val = cm.getDiffValueAsDouble(r, "DbSizeInMbDiff");
				if (val == null)
					val = 0.0;
				
				int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_DbSizeInMbDiff, DEFAULT_alarm_DbSizeInMbDiff);

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): DbSizeInMbDiff -- dbname='" + dbname + "', threshold=" + threshold + ", val='" + val + "'.");

				// If database size is lower than earlier (negative), then turn it into a positive number
				if (val < 0)
					val = Math.abs(val);

				if (val.intValue() > threshold)
				{
					// Get config 'skip some transaction names'
					String keepDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbSizeInMbDiffForDbs,  DEFAULT_alarm_DbSizeInMbDiffForDbs);
					String skipDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbSizeInMbDiffSkipDbs, DEFAULT_alarm_DbSizeInMbDiffSkipDbs);
					String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbSizeInMbDiffForSrv,  DEFAULT_alarm_DbSizeInMbDiffForSrv);
					String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbSizeInMbDiffSkipSrv, DEFAULT_alarm_DbSizeInMbDiffSkipSrv);

					// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
					boolean doAlarm = true;

					// if (DbSizeInMbDiff) val < 0 -- never alarm when database is smaller
					if (val.intValue() < 0)
						doAlarm = false;

					// The below could have been done with nested if(keep-db), if(keep-srv), if(!skipDb), if(!skipSrv) doAlarm=true;
					// Below is more readable, from a variable context point-of-view, but HARDER to understand
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepDbRegExp)  ||   dbname     .matches(keepDbRegExp ))); //     matches the KEEP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipDbRegExp)  || ! dbname     .matches(skipDbRegExp ))); // NO match in the SKIP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp

					Double DbSizeInMbAbs  = cm.getAbsValueAsDouble (r, "DbSizeInMb");
					Double DbSizeInMbDiff = cm.getDiffValueAsDouble(r, "DbSizeInMbDiff");
//					boolean isNewDeltaOrRateRow = cm.isNewDeltaOrRateRow(r);
					
					// If DbSize is equal in ABS and DIFF values, it can be:
					//   - a new database
					//   - or that is has been "detach" copy the files and then "attached" (seems like some applications are using that as a "backup" strategy)
					// If the size is "big enough", lets NOT alarm on it
					// But if it's a small size, it's probably a new database (and it might be good to have a "notification" about that)
					if (DbSizeInMbAbs.equals(DbSizeInMbDiff))
					{
						if (DbSizeInMbAbs.intValue() > 512)
							doAlarm = false;
					}

					Double DataSizeInMbDiff = cm.getDiffValueAsDouble(r, "DataSizeInMbDiff");
					Double LogSizeInMbDiff  = cm.getDiffValueAsDouble(r, "LogSizeInMbDiff");
					
					Double DataSizeInMbAbs = cm.getAbsValueAsDouble(r, "DataSizeInMb");
					Double LogSizeInMbAbs  = cm.getAbsValueAsDouble(r, "LogSizeInMb");

					// DATA: If "first time expand" do no alarm (in some cases, probably shrink... the size could go down to 0)
					if (Objects.equals(DataSizeInMbDiff, DataSizeInMbAbs))
						doAlarm = false;
					
					// WAL: If "first time expand" do no alarm (in some cases, probably shrink... the size could go down to 0)
					if (Objects.equals(LogSizeInMbDiff, LogSizeInMbAbs))
						doAlarm = false;
					
					if (doAlarm)
					{
						String extendedDescText = cm.toTextTableString(DATA_DIFF, r);
						String extendedDescHtml = cm.toHtmlTableString(DATA_DIFF, r, true, false, false);

						extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DB_SIZE_MB      , dbname);
						extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DATASIZE_LEFT_MB, dbname);
						extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_LOGSIZE_LEFT_MB , dbname);
						
						AlarmEvent ae = new AlarmEventDbSizeChanged(cm, threshold, dbname, 
								DbSizeInMbDiff, DataSizeInMbDiff, LogSizeInMbDiff, 
								DbSizeInMbAbs , DataSizeInMbAbs , LogSizeInMbAbs);
						ae.setExtendedDescription(extendedDescText, extendedDescHtml);

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "DbSizeInMbDiff");

						alarmHandler.addAlarm( ae );
					}
				}
			} // end: DbSizeInMbDiff


			//-------------------------------------------------------
			// vlf_count  -- Virtual Log File Count
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("vlf_count"))
			{
				int vlf_count = cm.getAbsValueAsInteger(r, "vlf_count", true, -1);
				int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_VlfCount, DEFAULT_alarm_VlfCount);

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): vlf_count -- dbname='" + dbname + "', threshold=" + threshold + ", vlf_count=" + vlf_count);

				if (vlf_count >= threshold)
				{
					AlarmEvent ae = new AlarmEventHighVirtualLogFileCount(cm, dbname, vlf_count, threshold);

					// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
					{
						// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							String rowPk = getRowPk();
							int    rowId = cm.getAbsRowIdForPkValue(rowPk);

							String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
							String label   = "Database '" + ldbname + "'";

							if (rowId != -1)
							{
								// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
								String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
								String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

//								extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DATASIZE_LEFT_MB , dbname);
//								extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DATASIZE_USED_PCT, dbname);
								alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

								// Set CANCEL message (values that was found AFTER last raise/re-raise event)
								if (AlarmPhase.CANCEL.equals(phase))
								{
									int vlf_count = cm.getAbsValueAsInteger(rowId, "vlf_count", false, -1);

									String cancelMsg = getAlarmCancelText(label + ": VLF count", vlf_count);
									alarmEvent.setCancelDescription(cancelMsg);
								}
							}
							else
							{
								if (AlarmPhase.CANCEL.equals(phase))
								{
									alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
								}
							}
						}
					});
					
					// Information about how to disable this alarm
					ae.createAlarmOptionsMessage(this, "vlf_count");

					alarmHandler.addAlarm( ae );
				}
			} // end: vlf_count

			//-------------------------------------------------------
			// PvsCleanupLagInMin  -- ADR: Persistent Version Store cleanup held back
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("PvsCleanupLagInMin"))
			{
				Double lagInMin    = cm.getAbsValueAsDouble(r, "PvsCleanupLagInMin");  // NULL if ADR is not enabled (or SQL Server below 2019)
				Double pvsSizeInMb = cm.getAbsValueAsDouble(r, "PvsSizeInMb");

				int threshold    = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_PvsCleanupLagInMin,          DEFAULT_alarm_PvsCleanupLagInMin);
				int minPvsSizeMb = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_PvsCleanupLagInMinMinPvsMb, DEFAULT_alarm_PvsCleanupLagInMinMinPvsMb);

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): PvsCleanupLagInMin -- dbname='" + dbname + "', threshold=" + threshold + ", minPvsSizeMb=" + minPvsSizeMb + ", lagInMin=" + lagInMin + ", pvsSizeInMb=" + pvsSizeInMb + ".");

				if (lagInMin != null && pvsSizeInMb != null && lagInMin.intValue() > threshold && pvsSizeInMb > minPvsSizeMb)
				{
					String keepDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsCleanupLagInMinForDbs,  DEFAULT_alarm_PvsCleanupLagInMinForDbs);
					String skipDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsCleanupLagInMinSkipDbs, DEFAULT_alarm_PvsCleanupLagInMinSkipDbs);
					String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsCleanupLagInMinForSrv,  DEFAULT_alarm_PvsCleanupLagInMinForSrv);
					String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsCleanupLagInMinSkipSrv, DEFAULT_alarm_PvsCleanupLagInMinSkipSrv);

					// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
					boolean doAlarm = true;
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepDbRegExp)  ||   dbname     .matches(keepDbRegExp ))); //     matches the KEEP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipDbRegExp)  || ! dbname     .matches(skipDbRegExp ))); // NO match in the SKIP Db  regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp

					if (doAlarm)
					{
						String cleanupWait = cm.getAbsString(r, "PvsCleanupWait");

						AlarmEvent ae = new AlarmEventAdrCleanupStuck(cm, dbname, lagInMin.intValue(), pvsSizeInMb, cleanupWait, threshold);

						// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
						{
							// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								String rowPk = getRowPk();
								int    rowId = cm.getAbsRowIdForPkValue(rowPk);

								String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
								String label   = "Database '" + ldbname + "'";

								if (rowId != -1)
								{
									// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description (the row has the OldestTran* columns, with the blocker if it is in this database)
									String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
									String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

									extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_PVS_SIZE_MB     , ldbname);
									extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DATASIZE_LEFT_MB, ldbname);
									alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

									// Set CANCEL message (values that was found AFTER last raise/re-raise event)
									if (AlarmPhase.CANCEL.equals(phase))
									{
										Double lPvsCleanupLagInMin = cm.getAbsValueAsDouble(rowId, "PvsCleanupLagInMin");
										Double lPvsSizeInMb        = cm.getAbsValueAsDouble(rowId, "PvsSizeInMb");
										String lPvsCleanupWait     = cm.getAbsString       (rowId, "PvsCleanupWait");

										String cancelMsg = getAlarmCancelText(label + ": PVS cleanup lag", toAlarmCancelValue(lPvsCleanupLagInMin) + " minutes (PvsSizeInMb=" + toAlarmCancelValue(lPvsSizeInMb) + ", PvsCleanupWait='" + lPvsCleanupWait + "')", " minutes");
										alarmEvent.setCancelDescription(cancelMsg);
									}
								}
								else
								{
									if (AlarmPhase.CANCEL.equals(phase))
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
									}
								}
							}
						});

						// Information about how to disable this alarm
						ae.createAlarmOptionsMessage(this, "PvsCleanupLagInMin");

						alarmHandler.addAlarm( ae );
					}
				}
			} // end: PvsCleanupLagInMin

			//-------------------------------------------------------
			// PvsSizeInMb  -- ADR: Persistent Version Store is big
			// threshold = clamp( pct * DataSizeUsedInMb, minMb, maxMb ), so it works for both small and TB databases
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("PvsSizeOfUsedDataPct"))
			{
				Double pvsSizeInMb  = cm.getAbsValueAsDouble(r, "PvsSizeInMb");  // NULL if ADR is not enabled (or SQL Server below 2019)
				Double usedDataInMb = cm.getAbsValueAsDouble(r, "DataSizeUsedInMb");

				double pct   = Configuration.getCombinedConfiguration().getDoubleProperty(PROPKEY_alarm_PvsSizeOfUsedDataPct,      DEFAULT_alarm_PvsSizeOfUsedDataPct);
				int    minMb = Configuration.getCombinedConfiguration().getIntProperty   (PROPKEY_alarm_PvsSizeOfUsedDataPctMinMb, DEFAULT_alarm_PvsSizeOfUsedDataPctMinMb);
				int    maxMb = Configuration.getCombinedConfiguration().getIntProperty   (PROPKEY_alarm_PvsSizeOfUsedDataPctMaxMb, DEFAULT_alarm_PvsSizeOfUsedDataPctMaxMb);

				if (pvsSizeInMb != null && usedDataInMb != null)
				{
					double pctMb       = usedDataInMb * pct / 100.0;
					double thresholdMb = Math.round(Math.min(Math.max(pctMb, minMb), maxMb) * 10.0) / 10.0;

					String thresholdDesc;
					if      (pctMb < minMb) thresholdDesc = "minimum; " + pct + "% of used data would be " + Math.round(pctMb) + " MB";
					else if (pctMb > maxMb) thresholdDesc = "maximum; " + pct + "% of used data would be " + Math.round(pctMb) + " MB";
					else                    thresholdDesc = pct + "% of used data";

					if (debugPrint || _logger.isDebugEnabled())
						System.out.println("##### sendAlarmRequest(" + cm.getName() + "): PvsSizeOfUsedDataPct -- dbname='" + dbname + "', pvsSizeInMb=" + pvsSizeInMb + ", usedDataInMb=" + usedDataInMb + ", thresholdMb=" + thresholdMb + " (" + thresholdDesc + ").");

					if (pvsSizeInMb > thresholdMb)
					{
						String keepDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsSizeOfUsedDataPctForDbs,  DEFAULT_alarm_PvsSizeOfUsedDataPctForDbs);
						String skipDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsSizeOfUsedDataPctSkipDbs, DEFAULT_alarm_PvsSizeOfUsedDataPctSkipDbs);
						String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsSizeOfUsedDataPctForSrv,  DEFAULT_alarm_PvsSizeOfUsedDataPctForSrv);
						String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_PvsSizeOfUsedDataPctSkipSrv, DEFAULT_alarm_PvsSizeOfUsedDataPctSkipSrv);

						// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
						boolean doAlarm = true;
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepDbRegExp)  ||   dbname     .matches(keepDbRegExp ))); //     matches the KEEP Db  regexp
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipDbRegExp)  || ! dbname     .matches(skipDbRegExp ))); // NO match in the SKIP Db  regexp
						doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp

						if (doAlarm)
						{
							String cleanupWait = cm.getAbsString(r, "PvsCleanupWait");

							AlarmEvent ae = new AlarmEventAdrPvsSizeHigh(cm, dbname, pvsSizeInMb, usedDataInMb, thresholdMb, thresholdDesc, cleanupWait);

							// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
							ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), thresholdMb)
							{
								// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
								@Override
								public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
								{
									String rowPk = getRowPk();
									int    rowId = cm.getAbsRowIdForPkValue(rowPk);

									String ldbname = (rowId == -1) ? dbname : cm.getAbsString(rowId, "DBName");
									String label   = "Database '" + ldbname + "'";

									if (rowId != -1)
									{
										// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
										String extendedDescText = cm.toTextTableString(DATA_RATE, rowId);
										String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, rowId, true, false, false);

										extendedDescHtml += "<br>Note: on big databases this alarm is an early warning only."
										                 +  " The real protection is 'PvsCleanupLagInMin' (cleanup held back) and 'LowDbFreeSpace*' (database full).";
										extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_PVS_SIZE_MB     , ldbname);
										extendedDescHtml += "<br><br>" + cm.getGraphDataHistoryAsHtmlImage(GRAPH_NAME_DATASIZE_LEFT_MB, ldbname);
										alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

										// Set CANCEL message (values that was found AFTER last raise/re-raise event)
										if (AlarmPhase.CANCEL.equals(phase))
										{
											Double lPvsSizeInMb = cm.getAbsValueAsDouble(rowId, "PvsSizeInMb");

											String cancelMsg = getAlarmCancelText(label + ": PVS size", toAlarmCancelValue(lPvsSizeInMb), " MB");
											alarmEvent.setCancelDescription(cancelMsg);
										}
									}
									else
									{
										if (AlarmPhase.CANCEL.equals(phase))
										{
											alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
										}
									}
								}
							});

							// Information about how to disable this alarm
							ae.createAlarmOptionsMessage(this, "PvsSizeOfUsedDataPct");

							alarmHandler.addAlarm( ae );
						}
					}
				}
			} // end: PvsSizeOfUsedDataPct
			
			//-------------------------------------------------------
			// Scoped DB Options
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("DbScopedOptions"))
			{
				Object o_DbScopedOptions  = cm.getAbsValue(r, "db_scoped_nondefault_configs");

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): dbname='" + dbname + "', DbScopedOptions='" + o_DbScopedOptions + "'.");

				if (o_DbScopedOptions != null)
				{
					String currDbScopedOptions = o_DbScopedOptions.toString();
					String prevDbScopedOptions = _prevDbScopedOptionsMap.get(dbname);
					
					// On first sample
					//  - The check will be SKIPPED
					//  - The configuration data will be added to _prevDbScopedOptionsMap AFTER this (thats why we wont get alarms on FIRST check)
					if ( prevDbScopedOptions != null )  
					{
						if ( ! currDbScopedOptions.equals(prevDbScopedOptions) )
						{
							// Get config 'skip/allow'
							String keepDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbScopedOptionsForDbs,  DEFAULT_alarm_DbScopedOptionsForDbs);
							String skipDbRegExp  = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbScopedOptionsSkipDbs, DEFAULT_alarm_DbScopedOptionsSkipDbs);
							String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbScopedOptionsForSrv,  DEFAULT_alarm_DbScopedOptionsForSrv);
							String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_DbScopedOptionsSkipSrv, DEFAULT_alarm_DbScopedOptionsSkipSrv);

							// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
							boolean doAlarm = true;

							// The below could have been done with neasted if(keep-db), if(keep-srv), if(!skipDb), if(!skipSrv) doAlarm=true; 
							// Below is more readable, from a variable context point-of-view, but HARDER to understand
							doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepDbRegExp)  ||   dbname     .matches(keepDbRegExp ))); //     matches the KEEP Db  regexp
							doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
							doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipDbRegExp)  || ! dbname     .matches(skipDbRegExp ))); // NO match in the SKIP Db  regexp
							doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp
							
							if (doAlarm)
							{
								// Parse the CSV Text into a List, this so we can find out what DBOption that was added or removed
								List<String> prevDbScopedOptionsList = StringUtil.parseCommaStrToList(prevDbScopedOptions);
								List<String> currDbScopedOptionsList = StringUtil.parseCommaStrToList(currDbScopedOptions);

								List<String> addedOptions   = new ArrayList<>(currDbScopedOptionsList); 
								addedOptions  .removeAll(prevDbScopedOptionsList);
								
								List<String> removedOptions = new ArrayList<>(prevDbScopedOptionsList); 
								removedOptions.removeAll(currDbScopedOptionsList);

								String extendedDescText = cm.toTextTableString(DATA_RATE, r);
								String extendedDescHtml = cm.toHtmlTableString(DATA_RATE, r, true, false, false);

								AlarmEvent ae = new AlarmEventDatabaseOption(cm, dbname, addedOptions, removedOptions, currDbScopedOptionsList);
								ae.setExtendedDescription(extendedDescText, extendedDescHtml);
								
								// Information about how to disable this alarm
								ae.createAlarmOptionsMessage(this, "DbScopedOptions");

								alarmHandler.addAlarm( ae );
							}
						}
					}
					
					// Always set/remember the "last" DbScopedOptions so we can compare at/with next sample
					_prevDbScopedOptionsMap.put(dbname, currDbScopedOptions);
				}
			} // end: Scoped DB Options

		} // end: loop dbname(s)
	}

	/** Remember DbScopedOptions. key=dbname, val=DBOption, the value will be set at every call to sendAlarmRequest() */
	private Map<String, String> _prevDbScopedOptionsMap = new HashMap<>();
	
	@Override
	public void reset()
	{
		super.reset();
	
		// Or should this be done in: clear()
		_prevDbScopedOptionsMap = new HashMap<>();
	}
	
	@Override
	public boolean isGraphDataHistoryEnabled(String name)
	{
		// ENABLED for the following graphs
		if (GRAPH_NAME_DB_SIZE_MB       .equals(name)) return true;
		if (GRAPH_NAME_LOGSIZE_LEFT_MB  .equals(name)) return true;
//		if (GRAPH_NAME_LOGSIZE_USED_MB  .equals(name)) return true;
		if (GRAPH_NAME_LOGSIZE_USED_PCT .equals(name)) return true;
		if (GRAPH_NAME_DATASIZE_LEFT_MB .equals(name)) return true;
//		if (GRAPH_NAME_DATASIZE_USED_MB .equals(name)) return true;
		if (GRAPH_NAME_DATASIZE_USED_PCT.equals(name)) return true;
//		if (GRAPH_NAME_TEMPDB_USED_MB   .equals(name)) return true;
		if (GRAPH_NAME_PVS_SIZE_MB      .equals(name)) return true; // used in the ADR/PVS alarms

		if (GRAPH_NAME_OS_DISK_FREE_MB  .equals(name)) return true;
//		if (GRAPH_NAME_OS_DISK_USED_MB  .equals(name)) return true;
		if (GRAPH_NAME_OS_DISK_USED_PCT .equals(name)) return true;

		// default: DISABLED
		return false;
	}
	@Override
	public int getGraphDataHistoryTimeInterval(String name)
	{
		// Keep interval: default is 60 minutes
		return super.getGraphDataHistoryTimeInterval(name);
	}

	
	/** Helper method to check if a Query Store is enabled */
	private boolean isQueryStoreEnabledForDatabaseAtRow(int row)
	{
		Object o_isEnabled = getAbsValue(row, "QsIsEnabled");
		if (o_isEnabled == null)
			return false;
		
		if (o_isEnabled instanceof Boolean)
		{
			return (Boolean) o_isEnabled;
		}
		return false;
	}

	/**
	 * Helper method to get the Threshold for a specific DB, using direct access to map or by check all key values in map with regexp...
	 * 
	 * @param dbname
	 * @param map
	 * @return
	 */
    private Number getDbFreeSpaceThreshold(String dbname, Map<String, Number> map)
    {
    	if (map == null)
    	{
    		_logger.warn("getDbFreeSpaceThreshold(dbname=|" + dbname + "|, map=|" + map + "|). map is NULL, which wasn't expected... some initialization must have failed.");
    		return null;
    	}

		if (map.isEmpty())
			return null;

    	if (StringUtil.isNullOrBlank(dbname))
    		return null;

    	// Lookup the map for DIRECT match
    	Number num = map.get(dbname);
    	if (num != null)
    		return num;

//    	// Check all key in the match and check if they match the REGEXP in the key of the map
//    	for (String key : map.keySet())
//		{
//			if (dbname.matches(key))
//				return map.get(key);
//		}
    	
    	// Check all key in the match and check if they match the REGEXP in the key of the map
    	for (String key : map.keySet())
		{
			if (dbname.matches(key))
			{
				Number val= map.get(key);
				
				if (_logger.isDebugEnabled())
					_logger.debug("<<<--  <<-MATCH: getDbFreeSpaceThreshold() dbname='" + dbname + "', matches='" + key + "', returns: " + val);

				return val;
			}
			else
			{
				if (_logger.isDebugEnabled())
					_logger.debug("   --  NO-MATCH: getDbFreeSpaceThreshold() dbname='" + dbname + "', regex='" + key + "'.");
			}
		}

    	// no match
    	return null;
    }


	/**
	 * Helper method to get the Compiled Regexp for a specific DB, using direct access to map or by check all key values in map with regexp...
	 * 
	 * @param dbname
	 * @param map
	 * @return
	 */
    private Pattern getDbStatePattern(String dbname, Map<String, Pattern> map)
    {
    	if (map == null)
    	{
    		_logger.warn("getDbStatePattern(dbname=|" + dbname + "|, map=|" + map + "|). map is NULL, which wasn't expected... some initialization must have failed.");
			return Pattern.compile(DEFAULT_alarm_DbState);
    	}

		if (map.isEmpty())
			return Pattern.compile(DEFAULT_alarm_DbState);

    	if (StringUtil.isNullOrBlank(dbname))
			return Pattern.compile(DEFAULT_alarm_DbState);

    	// Lookup the map for DIRECT match
    	Pattern p = map.get(dbname);
    	if (p != null)
    		return p;

    	// Check all key in the match and check if they match the REGEXP in the key of the map
    	for (String key : map.keySet())
		{
			if (dbname.matches(key))
				return map.get(key);
		}
    	
    	// no match
		return Pattern.compile(DEFAULT_alarm_DbState);
    }


//	private Map<String, Number> _map_alarm_LowDbFreeSpaceInMb   = new HashMap<>();
//	private Map<String, Number> _map_alarm_LowLogFreeSpaceInMb  = new HashMap<>();
//	private Map<String, Number> _map_alarm_LowDbFreeSpaceInPct  = new HashMap<>();
//	private Map<String, Number> _map_alarm_LowLogFreeSpaceInPct = new HashMap<>();
	private Map<String, Number> _map_alarm_LowDbFreeSpaceInMb;  // Note: do NOT initialize this here... since the initAlarms() is done in super, if initialized it will be overwritten here...
	private Map<String, Number> _map_alarm_LowLogFreeSpaceInMb; // Note: do NOT initialize this here... since the initAlarms() is done in super, if initialized it will be overwritten here...
	private Map<String, Number> _map_alarm_LowDbFreeSpaceInPct; // Note: do NOT initialize this here... since the initAlarms() is done in super, if initialized it will be overwritten here...
	private Map<String, Number> _map_alarm_LowLogFreeSpaceInPct;// Note: do NOT initialize this here... since the initAlarms() is done in super, if initialized it will be overwritten here...
	
	private Map<String, Number> _map_alarm_LowOsDiskFreeSpaceInMb;  // Note: do NOT initialize this here... since the initAlarms() is done in super, if initialized it will be overwritten here...
	private Map<String, Number> _map_alarm_LowOsDiskFreeSpaceInPct; // Note: do NOT initialize this here... since the initAlarms() is done in super, if initialized it will be overwritten here...

	private Map<String, Number> _map_alarm_LastGoodCheckDbDays; // Note: do NOT initialize this here... since the initAlarms() is done in super, if initialized it will be overwritten here...

	private Map<String, Pattern> _map_alarm_DbState;


	/**
	 * Initialize stuff that has to do with alarms
	 */
	@Override
	public void initAlarms()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		String cfgVal;

		_map_alarm_LowDbFreeSpaceInMb   = new LinkedHashMap<>();
		_map_alarm_LowLogFreeSpaceInMb  = new LinkedHashMap<>();
		_map_alarm_LowDbFreeSpaceInPct  = new LinkedHashMap<>();
		_map_alarm_LowLogFreeSpaceInPct = new LinkedHashMap<>();

		_map_alarm_LowOsDiskFreeSpaceInMb  = new LinkedHashMap<>();
		_map_alarm_LowOsDiskFreeSpaceInPct = new LinkedHashMap<>();

		_map_alarm_LastGoodCheckDbDays     = new LinkedHashMap<>();

		_map_alarm_DbState = new LinkedHashMap<>();

		String prefix = "       ";
		
		//--------------------------------------
		// LowDbFreeSpaceInMb
		cfgVal = conf.getProperty(PROPKEY_alarm_LowDbFreeSpaceInMb, DEFAULT_alarm_LowDbFreeSpaceInMb);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'LowDbFreeSpaceInMb'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					int mb = NumberUtils.createNumber(val).intValue();
					_map_alarm_LowDbFreeSpaceInMb.put(key, mb);

					_logger.info(prefix + "Initializing alarm. Using 'LowDbFreeSpaceInMb', dbname='" + key + "', mb=" + mb);
				}
				catch (NumberFormatException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'LowDbFreeSpaceInMb' enty dbname='" + key + "', val='" + val + "'. The value is not a number.");
				}
			}
			
			// Sort the MAP by value in descending order (high number first)
			_map_alarm_LowDbFreeSpaceInMb = CollectionUtils.sortByMapValueNumber(_map_alarm_LowDbFreeSpaceInMb, false);
			
			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_LowDbFreeSpaceInMb.containsKey(".*"))
			{
				Number num = _map_alarm_LowDbFreeSpaceInMb.get(".*");
				_map_alarm_LowDbFreeSpaceInMb.put(".*", num);
			}

			_logger.info(prefix + "Evaluating alarm for 'LowDbFreeSpaceInMb' in the following order:");
			for (Entry<String, Number> entry : _map_alarm_LowDbFreeSpaceInMb.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', mb=" + entry.getValue());
			}
		}
		
		//--------------------------------------
		// LowLogFreeSpaceInMb
		cfgVal = conf.getProperty(PROPKEY_alarm_LowLogFreeSpaceInMb, DEFAULT_alarm_LowLogFreeSpaceInMb);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'LowLogFreeSpaceInMb'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					int mb = NumberUtils.createNumber(val).intValue();
					_map_alarm_LowLogFreeSpaceInMb.put(key, mb);

					_logger.info(prefix + "Initializing alarm. Using 'LowLogFreeSpaceInMb', dbname='" + key + "', mb=" + mb);
				}
				catch (NumberFormatException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'LowLogFreeSpaceInMb' enty dbname='" + key + "', val='" + val + "'. The value is not a number.");
				}
			}
			
			// Sort the MAP by value in descending order (high number first)
			_map_alarm_LowLogFreeSpaceInMb = CollectionUtils.sortByMapValueNumber(_map_alarm_LowLogFreeSpaceInMb, false);
			
			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_LowLogFreeSpaceInMb.containsKey(".*"))
			{
				Number num = _map_alarm_LowLogFreeSpaceInMb.get(".*");
				_map_alarm_LowLogFreeSpaceInMb.put(".*", num);
			}

			_logger.info(prefix + "Evaluating alarm for 'LowLogFreeSpaceInMb' in the following order:");
			for (Entry<String, Number> entry : _map_alarm_LowLogFreeSpaceInMb.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', mb=" + entry.getValue());
			}
		}
		
		//--------------------------------------
		// LowDbFreeSpaceInPct
		cfgVal = conf.getProperty(PROPKEY_alarm_LowDbFreeSpaceInPct, DEFAULT_alarm_LowDbFreeSpaceInPct);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'LowDbFreeSpaceInPct'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					double pct = NumberUtils.createNumber(val).doubleValue();
					_map_alarm_LowDbFreeSpaceInPct.put(key, pct);

					_logger.info(prefix + "Initializing alarm. Using 'LowDbFreeSpaceInPct', dbname='" + key + "', pct=" + pct);
				}
				catch (NumberFormatException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'LowDbFreeSpaceInPct' enty dbname='" + key + "', val='" + val + "'. The value is not a number.");
				}
			}
			
			// Sort the MAP by value in ascending order (low number first)
			_map_alarm_LowDbFreeSpaceInPct = CollectionUtils.sortByMapValueNumber(_map_alarm_LowDbFreeSpaceInPct, true);
			
			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_LowDbFreeSpaceInPct.containsKey(".*"))
			{
				Number num = _map_alarm_LowDbFreeSpaceInPct.get(".*");
				_map_alarm_LowDbFreeSpaceInPct.put(".*", num);
			}

			_logger.info(prefix + "Evaluating alarm for 'LowDbFreeSpaceInPct' in the following order:");
			for (Entry<String, Number> entry : _map_alarm_LowDbFreeSpaceInPct.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', mb=" + entry.getValue());
			}
		}
		
		//--------------------------------------
		// LowLogFreeSpaceInPct
		cfgVal = conf.getProperty(PROPKEY_alarm_LowLogFreeSpaceInPct, DEFAULT_alarm_LowLogFreeSpaceInPct);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'LowLogFreeSpaceInPct'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					double pct = NumberUtils.createNumber(val).doubleValue();
					_map_alarm_LowLogFreeSpaceInPct.put(key, pct);

					_logger.info(prefix + "Initializing alarm. Using 'LowLogFreeSpaceInPct', dbname='" + key + "', pct=" + pct);
				}
				catch (NumberFormatException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'LowLogFreeSpaceInPct' enty dbname='" + key + "', val='" + val + "'. The value is not a number.");
				}
			}

			// Sort the MAP by value in ascending order (low number first)
			_map_alarm_LowLogFreeSpaceInPct = CollectionUtils.sortByMapValueNumber(_map_alarm_LowLogFreeSpaceInPct, true);
			
			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_LowLogFreeSpaceInPct.containsKey(".*"))
			{
				Number num = _map_alarm_LowLogFreeSpaceInPct.get(".*");
				_map_alarm_LowLogFreeSpaceInPct.put(".*", num);
			}

			_logger.info(prefix + "Evaluating alarm for 'LowLogFreeSpaceInPct' in the following order:");
			for (Entry<String, Number> entry : _map_alarm_LowLogFreeSpaceInPct.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', mb=" + entry.getValue());
			}		}

	
	
		//--------------------------------------
		// LowOsDiskFreeSpaceInMb
		cfgVal = conf.getProperty(PROPKEY_alarm_LowOsDiskFreeSpaceInMb, DEFAULT_alarm_LowOsDiskFreeSpaceInMb);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'LowOsDiskFreeSpaceInMb'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					int mb = NumberUtils.createNumber(val).intValue();
					_map_alarm_LowOsDiskFreeSpaceInMb.put(key, mb);

					_logger.info(prefix + "Initializing alarm. Using 'LowOsDiskFreeSpaceInMb', dbname='" + key + "', mb=" + mb);
				}
				catch (NumberFormatException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'LowOsDiskFreeSpaceInMb' enty dbname='" + key + "', val='" + val + "'. The value is not a number.");
				}
			}

			// Sort the MAP by value in descending order (high number first)
			_map_alarm_LowOsDiskFreeSpaceInMb = CollectionUtils.sortByMapValueNumber(_map_alarm_LowOsDiskFreeSpaceInMb, false);
			
			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_LowOsDiskFreeSpaceInMb.containsKey(".*"))
			{
				Number num = _map_alarm_LowOsDiskFreeSpaceInMb.get(".*");
				_map_alarm_LowOsDiskFreeSpaceInMb.put(".*", num);
			}

			_logger.info(prefix + "Evaluating alarm for 'LowOsDiskFreeSpaceInMb' in the following order:");
			for (Entry<String, Number> entry : _map_alarm_LowOsDiskFreeSpaceInMb.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', mb=" + entry.getValue());
			}
		}
		
		//--------------------------------------
		// LowOsDiskFreeSpaceInPct
		cfgVal = conf.getProperty(PROPKEY_alarm_LowOsDiskFreeSpaceInPct, DEFAULT_alarm_LowOsDiskFreeSpaceInPct);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'LowOsDiskFreeSpaceInPct'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					double pct = NumberUtils.createNumber(val).doubleValue();
					_map_alarm_LowOsDiskFreeSpaceInPct.put(key, pct);

					_logger.info(prefix + "Initializing alarm. Using 'LowOsDiskFreeSpaceInPct', dbname='" + key + "', pct=" + pct);
				}
				catch (NumberFormatException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'LowOsDiskFreeSpaceInPct' enty dbname='" + key + "', val='" + val + "'. The value is not a number.");
				}
			}
			
			// Sort the MAP by value in ascending order (low number first)
			_map_alarm_LowOsDiskFreeSpaceInPct = CollectionUtils.sortByMapValueNumber(_map_alarm_LowOsDiskFreeSpaceInPct, true);
			
			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_LowOsDiskFreeSpaceInPct.containsKey(".*"))
			{
				Number num = _map_alarm_LowOsDiskFreeSpaceInPct.get(".*");
				_map_alarm_LowOsDiskFreeSpaceInPct.put(".*", num);
			}

			_logger.info(prefix + "Evaluating alarm for 'LowOsDiskFreeSpaceInPct' in the following order:");
			for (Entry<String, Number> entry : _map_alarm_LowOsDiskFreeSpaceInPct.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', mb=" + entry.getValue());
			}
		}

		
		//--------------------------------------
		// LastGoodCheckDbDays
		cfgVal = conf.getProperty(PROPKEY_alarm_LastGoodCheckDbDays, DEFAULT_alarm_LastGoodCheckDbDays);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'LastGoodCheckDbDays'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					int age = NumberUtils.createNumber(val).intValue();
					_map_alarm_LastGoodCheckDbDays.put(key, age);

					_logger.info(prefix + "Initializing alarm. Using 'LastGoodCheckDbDays', dbname='" + key + "', age=" + age);
				}
				catch (NumberFormatException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'LastGoodCheckDbDays' enty dbname='" + key + "', val='" + val + "'. The value is not a number.");
				}
			}
			
			// Sort the MAP by value in ascending order (low number first)
			_map_alarm_LastGoodCheckDbDays = CollectionUtils.sortByMapValueNumber(_map_alarm_LastGoodCheckDbDays, true);
			
			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_LastGoodCheckDbDays.containsKey(".*"))
			{
				Number num = _map_alarm_LastGoodCheckDbDays.get(".*");
				_map_alarm_LastGoodCheckDbDays.put(".*", num);
			}

			_logger.info(prefix + "Evaluating alarm for 'LastGoodCheckDbDays' in the following order:");
			for (Entry<String, Number> entry : _map_alarm_LastGoodCheckDbDays.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', age=" + entry.getValue());
			}
		}

		
		//--------------------------------------
		// DbState
		cfgVal = conf.getProperty(PROPKEY_alarm_DbState, DEFAULT_alarm_DbState);
		if (StringUtil.hasValue(cfgVal))
		{
			Map<String, String> map = StringUtil.parseCommaStrToMap(cfgVal);
			if (_logger.isDebugEnabled())
				_logger.debug(prefix + "Initializing alarm 'DbState'. After parseCommaStrToMap, map looks like: " + map);
			
			for (String key : map.keySet())
			{
				String val = map.get(key);
				
				try
				{
					Pattern pattern = Pattern.compile(val);
					_map_alarm_DbState.put(key, pattern);

					_logger.info(prefix + "Initializing alarm. Using 'DbState', dbname='" + key + "', val=" + val);
				}
				catch (PatternSyntaxException ex)
				{
					_logger.info(prefix + "Initializing alarm. Skipping 'DbState' enty dbname='" + key + "', val='" + val + "'. The value is not a Regexp. Instead the default '" + DEFAULT_alarm_DbState + "' will be used. Caught: " + ex);

					Pattern pattern = Pattern.compile(DEFAULT_alarm_DbState);
					_map_alarm_DbState.put(key, pattern);
				}
			}

			// Remove ".*" wild-card and add that to the *end*
			if (_map_alarm_DbState.containsKey(".*"))
			{
				Pattern pat = _map_alarm_DbState.get(".*");
				_map_alarm_DbState.put(".*", pat);
			}

			_logger.info(prefix + "Evaluating alarm for 'DbState' in the following order:");
			for (Entry<String, Pattern> entry : _map_alarm_DbState.entrySet())
			{
				_logger.info(prefix + "    dbname='" + entry.getKey() + "', pattern=" + entry.getValue());
			}
		}
	}

	public static final String  PROPKEY_alarm_OldestTranInSeconds                = CM_NAME + ".alarm.system.if.OldestTranInSeconds.gt";
	public static final int     DEFAULT_alarm_OldestTranInSeconds                = 60;

	public static final String  PROPKEY_alarm_OldestTranInSecondsSkipTranName    = CM_NAME + ".alarm.system.if.OldestTranInSeconds.skip.tranName";
	public static final String  DEFAULT_alarm_OldestTranInSecondsSkipTranName    = "";

	public static final String  PROPKEY_alarm_OldestTranInSecondsSkipTranProg    = CM_NAME + ".alarm.system.if.OldestTranInSeconds.skip.tranProg";
	public static final String  DEFAULT_alarm_OldestTranInSecondsSkipTranProg    = "";

	public static final String  PROPKEY_alarm_OldestTranInSecondsSkipTranUser    = CM_NAME + ".alarm.system.if.OldestTranInSeconds.skip.tranUser";
	public static final String  DEFAULT_alarm_OldestTranInSecondsSkipTranUser    = "";

	public static final String  PROPKEY_alarm_OldestTranInSecondsSkipTranHost    = CM_NAME + ".alarm.system.if.OldestTranInSeconds.skip.tranHost";
	public static final String  DEFAULT_alarm_OldestTranInSecondsSkipTranHost    = "";

//	public static final String  PROPKEY_alarm_TransactionLogFull                 = CM_NAME + ".alarm.system.if.TransactionLogFull.gt";
//	public static final int     DEFAULT_alarm_TransactionLogFull                 = 0;

//	public static final String  PROPKEY_alarm_LastBackupFailed                   = CM_NAME + ".alarm.system.if.LastBackupFailed.gt";
//	public static final int     DEFAULT_alarm_LastBackupFailed                   = 0;

	public static final String  PROPKEY_alarm_LastDbBackupAgeInHours             = CM_NAME + ".alarm.system.if.LastDbBackupAgeInHours.gt";
	public static final int     DEFAULT_alarm_LastDbBackupAgeInHours             = 999_999; // 114 years; more or less disabled
	public static final String  PROPKEY_alarm_LastDbBackupAgeInHoursForDbs       = CM_NAME + ".alarm.system.if.LastDbBackupAgeInHours.for.dbs";
	public static final String  DEFAULT_alarm_LastDbBackupAgeInHoursForDbs       = "";
	public static final String  PROPKEY_alarm_LastDbBackupAgeInHoursSkipDbs      = CM_NAME + ".alarm.system.if.LastDbBackupAgeInHours.skip.dbs";
	public static final String  DEFAULT_alarm_LastDbBackupAgeInHoursSkipDbs      = "(model|tempdb)";
	public static final String  PROPKEY_alarm_LastDbBackupAgeInHoursForSrv       = CM_NAME + ".alarm.system.if.LastDbBackupAgeInHours.for.srv";
	public static final String  DEFAULT_alarm_LastDbBackupAgeInHoursForSrv       = "";
	public static final String  PROPKEY_alarm_LastDbBackupAgeInHoursSkipSrv      = CM_NAME + ".alarm.system.if.LastDbBackupAgeInHours.skip.srv";
	public static final String  DEFAULT_alarm_LastDbBackupAgeInHoursSkipSrv      = "";

	public static final String  PROPKEY_alarm_LastIncDbBackupAgeInHours          = CM_NAME + ".alarm.system.if.LastIncDbBackupAgeInHours.gt";
	public static final int     DEFAULT_alarm_LastIncDbBackupAgeInHours          = 999_999; // 114 years; more or less disabled
	public static final String  PROPKEY_alarm_LastIncDbBackupAgeInHoursForDbs    = CM_NAME + ".alarm.system.if.LastIncDbBackupAgeInHours.for.dbs";
	public static final String  DEFAULT_alarm_LastIncDbBackupAgeInHoursForDbs    = "";
	public static final String  PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipDbs   = CM_NAME + ".alarm.system.if.LastIncDbBackupAgeInHours.skip.dbs";
	public static final String  DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipDbs   = "(model|tempdb)";
	public static final String  PROPKEY_alarm_LastIncDbBackupAgeInHoursForSrv    = CM_NAME + ".alarm.system.if.LastIncDbBackupAgeInHours.for.srv";
	public static final String  DEFAULT_alarm_LastIncDbBackupAgeInHoursForSrv    = "";
	public static final String  PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipSrv   = CM_NAME + ".alarm.system.if.LastIncDbBackupAgeInHours.skip.srv";
	public static final String  DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipSrv   = "";

	public static final String  PROPKEY_alarm_LastLogBackupAgeInHours            = CM_NAME + ".alarm.system.if.LastLogBackupAgeInHours.gt";
	public static final int     DEFAULT_alarm_LastLogBackupAgeInHours            = 999_999; // 114 years; more or less disabled
	public static final String  PROPKEY_alarm_LastLogBackupAgeInHoursForDbs      = CM_NAME + ".alarm.system.if.LastLogBackupAgeInHours.for.dbs";
	public static final String  DEFAULT_alarm_LastLogBackupAgeInHoursForDbs      = "";
	public static final String  PROPKEY_alarm_LastLogBackupAgeInHoursSkipDbs     = CM_NAME + ".alarm.system.if.LastLogBackupAgeInHours.skip.dbs";
	public static final String  DEFAULT_alarm_LastLogBackupAgeInHoursSkipDbs     = "(master|msdb|model|tempdb)";
	public static final String  PROPKEY_alarm_LastLogBackupAgeInHoursForSrv      = CM_NAME + ".alarm.system.if.LastLogBackupAgeInHours.for.srv";
	public static final String  DEFAULT_alarm_LastLogBackupAgeInHoursForSrv      = "";
	public static final String  PROPKEY_alarm_LastLogBackupAgeInHoursSkipSrv     = CM_NAME + ".alarm.system.if.LastLogBackupAgeInHours.skip.srv";
	public static final String  DEFAULT_alarm_LastLogBackupAgeInHoursSkipSrv     = "";

	public static final String  PROPKEY_alarm_LowDbFreeSpaceInMb                 = CM_NAME + ".alarm.system.if.LowDbFreeSpaceInMb.lt";
//	public static final String  DEFAULT_alarm_LowDbFreeSpaceInMb                 = ".*=2, tempdb=100";
	public static final String  DEFAULT_alarm_LowDbFreeSpaceInMb                 = "";

	public static final String  PROPKEY_alarm_LowLogFreeSpaceInMb                = CM_NAME + ".alarm.system.if.LowLogFreeSpaceInMb.lt";
	public static final String  DEFAULT_alarm_LowLogFreeSpaceInMb                = "";

	public static final String  PROPKEY_alarm_LowDbFreeSpaceInPct                = CM_NAME + ".alarm.system.if.LowDbFreeSpaceInPct.gt";
//	public static final String  DEFAULT_alarm_LowDbFreeSpaceInPct                = "tempdb=80";
	public static final String  DEFAULT_alarm_LowDbFreeSpaceInPct                = "";

	public static final String  PROPKEY_alarm_LowLogFreeSpaceInPct               = CM_NAME + ".alarm.system.if.LowLogFreeSpaceInPct.gt";
	public static final String  DEFAULT_alarm_LowLogFreeSpaceInPct               = "";

	public static final String  PROPKEY_alarm_LowOsDiskFreeSpaceInMb             = CM_NAME + ".alarm.system.if.LowOsDiskFreeSpaceInMb.lt";
	public static final String  DEFAULT_alarm_LowOsDiskFreeSpaceInMb             = ".*=500";

	public static final String  PROPKEY_alarm_LowOsDiskFreeSpaceInPct            = CM_NAME + ".alarm.system.if.LowOsDiskFreeSpaceInPct.gt";
	public static final String  DEFAULT_alarm_LowOsDiskFreeSpaceInPct            = ".*=95";

	// A comma separated list of databases that *must* exists, othewise ALARM. (the dbname can be a regexp, but each entry in the list must have a count of 1 after we have looped all records)
	// TODO: NOT YET IMPLEMENTED... think a bit more about this...
//	public static final String  PROPKEY_alarm_MandatoryDatabaseList              = CM_NAME + ".alarm.system.MandatoryDatabaseList";
//	public static final String  DEFAULT_alarm_MandatoryDatabaseList              = "";

	public static final String  PROPKEY_alarm_DbState                            = CM_NAME + ".alarm.system.if.state.not.in";
	public static final String  DEFAULT_alarm_DbState                            = ".*=(MULTI_USER|ONLINE)";

	public static final String  PROPKEY_alarm_QsIsOk                             = CM_NAME + ".alarm.system.if.QsIsOk.ne";
	public static final String  DEFAULT_alarm_QsIsOk                             = "YES";

	public static final String  PROPKEY_alarm_QsUsedSpaceInPct                   = CM_NAME + ".alarm.system.if.QsUsedPct.gt";
	public static final double  DEFAULT_alarm_QsUsedSpaceInPct                   = 90.0;

	public static final String  PROPKEY_alarm_QsFreeSpaceInMb                    = CM_NAME + ".alarm.system.if.QsFreeSpaceInMb.lt";
	public static final int     DEFAULT_alarm_QsFreeSpaceInMb                    = 20;

	public static final String  PROPKEY_alarm_LastGoodCheckDbDays                = CM_NAME + ".alarm.system.if.LastGoodCheckDbDays.gt";
	public static final String  DEFAULT_alarm_LastGoodCheckDbDays                = ".*=99999"; // 99_999; // Basically turned OFF

	public static final String  PROPKEY_alarm_AgMandatoryDbnames                 = CM_NAME + ".alarm.system.ag.mandatory.dbnames";
	public static final String  DEFAULT_alarm_AgMandatoryDbnames                 = "";

	public static final String  PROPKEY_alarm_AgMandatoryDbnamesSkip             = CM_NAME + ".alarm.system.ag.mandatory.dbnames.skip";
	public static final String  DEFAULT_alarm_AgMandatoryDbnamesSkip             = "";

	public static final String  PROPKEY_alarm_AgMandatoryDbnamesSkipSystem       = CM_NAME + ".alarm.system.ag.mandatory.dbnames.skip.system";
	public static final String  DEFAULT_alarm_AgMandatoryDbnamesSkipSystem       = "master, tempdb, model, msdb, SSISDB, ReportServer, ReportServerTempDB";

	public static final String  PROPKEY_alarm_DbSizeInMbDiff                     = CM_NAME + ".alarm.system.if.DbSizeInMbDiff.gt";
	public static final int     DEFAULT_alarm_DbSizeInMbDiff                     = 10; // set this to a *high* value to disable
	public static final String  PROPKEY_alarm_DbSizeInMbDiffForDbs               = CM_NAME + ".alarm.system.if.DbSizeInMbDiff.for.dbs";
	public static final String  DEFAULT_alarm_DbSizeInMbDiffForDbs               = "";
	public static final String  PROPKEY_alarm_DbSizeInMbDiffSkipDbs              = CM_NAME + ".alarm.system.if.DbSizeInMbDiff.skip.dbs";
	public static final String  DEFAULT_alarm_DbSizeInMbDiffSkipDbs              = "";
	public static final String  PROPKEY_alarm_DbSizeInMbDiffForSrv               = CM_NAME + ".alarm.system.if.DbSizeInMbDiff.for.srv";
	public static final String  DEFAULT_alarm_DbSizeInMbDiffForSrv               = "";
	public static final String  PROPKEY_alarm_DbSizeInMbDiffSkipSrv              = CM_NAME + ".alarm.system.if.DbSizeInMbDiff.skip.srv";
	public static final String  DEFAULT_alarm_DbSizeInMbDiffSkipSrv              = "";
	
	public static final String  PROPKEY_alarm_VlfCount                           = CM_NAME + ".alarm.system.if.vlf_count.gt";
	public static final int     DEFAULT_alarm_VlfCount                           = 5000;

	public static final String  PROPKEY_alarm_PvsCleanupLagInMin                 = CM_NAME + ".alarm.system.if.PvsCleanupLagInMin.gt";
	public static final int     DEFAULT_alarm_PvsCleanupLagInMin                 = 60;
	public static final String  PROPKEY_alarm_PvsCleanupLagInMinMinPvsMb         = CM_NAME + ".alarm.system.if.PvsCleanupLagInMin.minPvsSizeMb";
	public static final int     DEFAULT_alarm_PvsCleanupLagInMinMinPvsMb         = 1024;
	public static final String  PROPKEY_alarm_PvsCleanupLagInMinForDbs           = CM_NAME + ".alarm.system.if.PvsCleanupLagInMin.for.dbs";
	public static final String  DEFAULT_alarm_PvsCleanupLagInMinForDbs           = "";
	public static final String  PROPKEY_alarm_PvsCleanupLagInMinSkipDbs          = CM_NAME + ".alarm.system.if.PvsCleanupLagInMin.skip.dbs";
	public static final String  DEFAULT_alarm_PvsCleanupLagInMinSkipDbs          = "";
	public static final String  PROPKEY_alarm_PvsCleanupLagInMinForSrv           = CM_NAME + ".alarm.system.if.PvsCleanupLagInMin.for.srv";
	public static final String  DEFAULT_alarm_PvsCleanupLagInMinForSrv           = "";
	public static final String  PROPKEY_alarm_PvsCleanupLagInMinSkipSrv          = CM_NAME + ".alarm.system.if.PvsCleanupLagInMin.skip.srv";
	public static final String  DEFAULT_alarm_PvsCleanupLagInMinSkipSrv          = "";

	public static final String  PROPKEY_alarm_PvsSizeOfUsedDataPct               = CM_NAME + ".alarm.system.if.PvsSizeOfUsedDataPct.gt";
	public static final double  DEFAULT_alarm_PvsSizeOfUsedDataPct               = 30.0;
	public static final String  PROPKEY_alarm_PvsSizeOfUsedDataPctMinMb          = CM_NAME + ".alarm.system.if.PvsSizeOfUsedDataPct.minMb";
	public static final int     DEFAULT_alarm_PvsSizeOfUsedDataPctMinMb          = 1024;    // 1 GB
	public static final String  PROPKEY_alarm_PvsSizeOfUsedDataPctMaxMb          = CM_NAME + ".alarm.system.if.PvsSizeOfUsedDataPct.maxMb";
	public static final int     DEFAULT_alarm_PvsSizeOfUsedDataPctMaxMb          = 102_400; // 100 GB
	public static final String  PROPKEY_alarm_PvsSizeOfUsedDataPctForDbs         = CM_NAME + ".alarm.system.if.PvsSizeOfUsedDataPct.for.dbs";
	public static final String  DEFAULT_alarm_PvsSizeOfUsedDataPctForDbs         = "";
	public static final String  PROPKEY_alarm_PvsSizeOfUsedDataPctSkipDbs        = CM_NAME + ".alarm.system.if.PvsSizeOfUsedDataPct.skip.dbs";
	public static final String  DEFAULT_alarm_PvsSizeOfUsedDataPctSkipDbs        = "";
	public static final String  PROPKEY_alarm_PvsSizeOfUsedDataPctForSrv         = CM_NAME + ".alarm.system.if.PvsSizeOfUsedDataPct.for.srv";
	public static final String  DEFAULT_alarm_PvsSizeOfUsedDataPctForSrv         = "";
	public static final String  PROPKEY_alarm_PvsSizeOfUsedDataPctSkipSrv        = CM_NAME + ".alarm.system.if.PvsSizeOfUsedDataPct.skip.srv";
	public static final String  DEFAULT_alarm_PvsSizeOfUsedDataPctSkipSrv        = "";

	public static final String  PROPKEY_alarm_DbScopedOptions                          = CM_NAME + ".alarm.system.if.DbScopedOptions.is.changed";
	public static final boolean DEFAULT_alarm_DbScopedOptions                          = true;
	public static final String  PROPKEY_alarm_DbScopedOptionsForDbs                    = CM_NAME + ".alarm.system.if.DbScopedOptions.for.dbs";
	public static final String  DEFAULT_alarm_DbScopedOptionsForDbs                    = "";
	public static final String  PROPKEY_alarm_DbScopedOptionsSkipDbs                   = CM_NAME + ".alarm.system.if.DbScopedOptions.skip.dbs";
	public static final String  DEFAULT_alarm_DbScopedOptionsSkipDbs                   = "";
	public static final String  PROPKEY_alarm_DbScopedOptionsForSrv                    = CM_NAME + ".alarm.system.if.DbScopedOptions.for.srv";
	public static final String  DEFAULT_alarm_DbScopedOptionsForSrv                    = "";
	public static final String  PROPKEY_alarm_DbScopedOptionsSkipSrv                   = CM_NAME + ".alarm.system.if.DbScopedOptions.skip.srv";
	public static final String  DEFAULT_alarm_DbScopedOptionsSkipSrv                   = "";

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		
		CmSettingsHelper.Type isAlarmSwitch = CmSettingsHelper.Type.IS_ALARM_SWITCH;
		
		list.add(new CmSettingsHelper("OldestTranInSeconds",              isAlarmSwitch, PROPKEY_alarm_OldestTranInSeconds             , Integer.class, conf.getIntProperty   (PROPKEY_alarm_OldestTranInSeconds             , DEFAULT_alarm_OldestTranInSeconds             ), DEFAULT_alarm_OldestTranInSeconds             , "If 'OldestTranInSeconds' is greater than ## then send 'AlarmEventLongRunningTransaction'." ));
		list.add(new CmSettingsHelper("OldestTranInSeconds SkipTranName",                PROPKEY_alarm_OldestTranInSecondsSkipTranName , String .class, conf.getProperty      (PROPKEY_alarm_OldestTranInSecondsSkipTranName , DEFAULT_alarm_OldestTranInSecondsSkipTranName ), DEFAULT_alarm_OldestTranInSecondsSkipTranName , "If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranName.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("OldestTranInSeconds SkipTranProg",                PROPKEY_alarm_OldestTranInSecondsSkipTranProg , String .class, conf.getProperty      (PROPKEY_alarm_OldestTranInSecondsSkipTranProg , DEFAULT_alarm_OldestTranInSecondsSkipTranProg ), DEFAULT_alarm_OldestTranInSecondsSkipTranProg , "If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranProg.matches('regexp'))... This to remove alarms of 'SQLAgent.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("OldestTranInSeconds SkipTranUser",                PROPKEY_alarm_OldestTranInSecondsSkipTranUser , String .class, conf.getProperty      (PROPKEY_alarm_OldestTranInSecondsSkipTranUser , DEFAULT_alarm_OldestTranInSecondsSkipTranUser ), DEFAULT_alarm_OldestTranInSecondsSkipTranUser , "If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranUser.matches('regexp'))... This to remove alarms of '(user1|user2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("OldestTranInSeconds SkipTranHost",                PROPKEY_alarm_OldestTranInSecondsSkipTranHost , String .class, conf.getProperty      (PROPKEY_alarm_OldestTranInSecondsSkipTranHost , DEFAULT_alarm_OldestTranInSecondsSkipTranHost ), DEFAULT_alarm_OldestTranInSecondsSkipTranHost , "If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranHost.matches('regexp'))... This to remove alarms of '.*-prod-.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.", new RegExpInputValidator()));

//		list.add(new CmSettingsHelper("TransactionLogFull",               isAlarmSwitch, PROPKEY_alarm_TransactionLogFull              , Integer.class, conf.getIntProperty   (PROPKEY_alarm_TransactionLogFull              , DEFAULT_alarm_TransactionLogFull              ), DEFAULT_alarm_TransactionLogFull              , "If 'TransactionLogFull' is greater than ## then send 'AlarmEventFullTranLog'." ));

//		list.add(new CmSettingsHelper("LastBackupFailed",                 isAlarmSwitch, PROPKEY_alarm_LastBackupFailed                , Integer.class, conf.getIntProperty   (PROPKEY_alarm_LastBackupFailed                , DEFAULT_alarm_LastBackupFailed                ), DEFAULT_alarm_LastBackupFailed                , "If 'LastBackupFailed' is greater than ## then send 'AlarmEventLastBackupFailed'." ));

		list.add(new CmSettingsHelper("LastDbBackupAgeInHours",           isAlarmSwitch, PROPKEY_alarm_LastDbBackupAgeInHours          , Integer.class, conf.getIntProperty   (PROPKEY_alarm_LastDbBackupAgeInHours          , DEFAULT_alarm_LastDbBackupAgeInHours          ), DEFAULT_alarm_LastDbBackupAgeInHours          , "If 'LastDbBackupAgeInHours' is greater than ## then send 'AlarmEventOldBackup'." ));
		list.add(new CmSettingsHelper("LastDbBackupAgeInHours ForDbs",                   PROPKEY_alarm_LastDbBackupAgeInHoursForDbs    , String .class, conf.getProperty      (PROPKEY_alarm_LastDbBackupAgeInHoursForDbs    , DEFAULT_alarm_LastDbBackupAgeInHoursForDbs    ), DEFAULT_alarm_LastDbBackupAgeInHoursForDbs    , "If 'LastDbBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastDbBackupAgeInHours SkipDbs",                  PROPKEY_alarm_LastDbBackupAgeInHoursSkipDbs   , String .class, conf.getProperty      (PROPKEY_alarm_LastDbBackupAgeInHoursSkipDbs   , DEFAULT_alarm_LastDbBackupAgeInHoursSkipDbs   ), DEFAULT_alarm_LastDbBackupAgeInHoursSkipDbs   , "If 'LastDbBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastDbBackupAgeInHours ForSrv",                   PROPKEY_alarm_LastDbBackupAgeInHoursForSrv    , String .class, conf.getProperty      (PROPKEY_alarm_LastDbBackupAgeInHoursForSrv    , DEFAULT_alarm_LastDbBackupAgeInHoursForSrv    ), DEFAULT_alarm_LastDbBackupAgeInHoursForSrv    , "If 'LastDbBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.",   new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastDbBackupAgeInHours SkipSrv",                  PROPKEY_alarm_LastDbBackupAgeInHoursSkipSrv   , String .class, conf.getProperty      (PROPKEY_alarm_LastDbBackupAgeInHoursSkipSrv   , DEFAULT_alarm_LastDbBackupAgeInHoursSkipSrv   ), DEFAULT_alarm_LastDbBackupAgeInHoursSkipSrv   , "If 'LastDbBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                       new RegExpInputValidator()));

		list.add(new CmSettingsHelper("LastIncDbBackupAgeInHours",        isAlarmSwitch, PROPKEY_alarm_LastIncDbBackupAgeInHours       , Integer.class, conf.getIntProperty   (PROPKEY_alarm_LastIncDbBackupAgeInHours       , DEFAULT_alarm_LastIncDbBackupAgeInHours       ), DEFAULT_alarm_LastIncDbBackupAgeInHours       , "If 'LastIncDbBackupAgeInHours' is greater than ## then send 'AlarmEventOldIncrementalBackup'." ));
		list.add(new CmSettingsHelper("LastIncDbBackupAgeInHours ForDbs",                PROPKEY_alarm_LastIncDbBackupAgeInHoursForDbs , String .class, conf.getProperty      (PROPKEY_alarm_LastIncDbBackupAgeInHoursForDbs , DEFAULT_alarm_LastIncDbBackupAgeInHoursForDbs ), DEFAULT_alarm_LastIncDbBackupAgeInHoursForDbs , "If 'LastIncDbBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastIncDbBackupAgeInHours SkipDbs",               PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipDbs, String .class, conf.getProperty      (PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipDbs, DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipDbs), DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipDbs, "If 'LastIncDbBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastIncDbBackupAgeInHours ForSrv",                PROPKEY_alarm_LastIncDbBackupAgeInHoursForSrv , String .class, conf.getProperty      (PROPKEY_alarm_LastIncDbBackupAgeInHoursForSrv , DEFAULT_alarm_LastIncDbBackupAgeInHoursForSrv ), DEFAULT_alarm_LastIncDbBackupAgeInHoursForSrv , "If 'LastIncDbBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.",   new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastIncDbBackupAgeInHours SkipSrv",               PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipSrv, String .class, conf.getProperty      (PROPKEY_alarm_LastIncDbBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipSrv), DEFAULT_alarm_LastIncDbBackupAgeInHoursSkipSrv, "If 'LastIncDbBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                       new RegExpInputValidator()));

		list.add(new CmSettingsHelper("LastLogBackupAgeInHours",          isAlarmSwitch, PROPKEY_alarm_LastLogBackupAgeInHours         , Integer.class, conf.getIntProperty   (PROPKEY_alarm_LastLogBackupAgeInHours         , DEFAULT_alarm_LastLogBackupAgeInHours         ), DEFAULT_alarm_LastLogBackupAgeInHours         , "If 'LastLogBackupAgeInHours' is greater than ## then send 'AlarmEventOldBackup'." ));
		list.add(new CmSettingsHelper("LastLogBackupAgeInHours ForDbs",                  PROPKEY_alarm_LastLogBackupAgeInHoursForDbs   , String .class, conf.getProperty      (PROPKEY_alarm_LastLogBackupAgeInHoursForDbs   , DEFAULT_alarm_LastLogBackupAgeInHoursForDbs   ), DEFAULT_alarm_LastLogBackupAgeInHoursForDbs   , "If 'LastLogBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=skip-no-dbs). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastLogBackupAgeInHours SkipDbs",                 PROPKEY_alarm_LastLogBackupAgeInHoursSkipDbs  , String .class, conf.getProperty      (PROPKEY_alarm_LastLogBackupAgeInHoursSkipDbs  , DEFAULT_alarm_LastLogBackupAgeInHoursSkipDbs  ), DEFAULT_alarm_LastLogBackupAgeInHoursSkipDbs  , "If 'LastLogBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastLogBackupAgeInHours ForSrv",                  PROPKEY_alarm_LastLogBackupAgeInHoursForSrv   , String .class, conf.getProperty      (PROPKEY_alarm_LastLogBackupAgeInHoursForSrv   , DEFAULT_alarm_LastLogBackupAgeInHoursForSrv   ), DEFAULT_alarm_LastLogBackupAgeInHoursForSrv   , "If 'LastLogBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=skip-no-srv). After this rule the 'skip' rule is evaluated.",   new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastLogBackupAgeInHours SkipSrv",                 PROPKEY_alarm_LastLogBackupAgeInHoursSkipSrv  , String .class, conf.getProperty      (PROPKEY_alarm_LastLogBackupAgeInHoursSkipSrv  , DEFAULT_alarm_LastLogBackupAgeInHoursSkipSrv  ), DEFAULT_alarm_LastLogBackupAgeInHoursSkipSrv  , "If 'LastLogBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                       new RegExpInputValidator()));

		list.add(new CmSettingsHelper("LowDbFreeSpaceInMb",               isAlarmSwitch, PROPKEY_alarm_LowDbFreeSpaceInMb              , String .class, conf.getProperty      (PROPKEY_alarm_LowDbFreeSpaceInMb              , DEFAULT_alarm_LowDbFreeSpaceInMb              ), DEFAULT_alarm_LowDbFreeSpaceInMb              , "If 'LowDbFreeSpaceInMb' is greater than ## MB then send 'AlarmEventLowDbFreeSpace'. format: db1=#, db2=#, db3=#  (Note: the 'dbname' can use regexp)"     , new MapNumberValidator()));
		list.add(new CmSettingsHelper("LowLogFreeSpaceInMb",              isAlarmSwitch, PROPKEY_alarm_LowLogFreeSpaceInMb             , String .class, conf.getProperty      (PROPKEY_alarm_LowLogFreeSpaceInMb             , DEFAULT_alarm_LowLogFreeSpaceInMb             ), DEFAULT_alarm_LowLogFreeSpaceInMb             , "If 'LowLogFreeSpaceInMb' is greater than ## MB then send 'AlarmEventLowLogFreeSpace'.format: db1=#, db2=#, db3=#  (Note: the 'dbname' can use regexp)"    , new MapNumberValidator()));
		list.add(new CmSettingsHelper("LowDbFreeSpaceInPct",              isAlarmSwitch, PROPKEY_alarm_LowDbFreeSpaceInPct             , String .class, conf.getProperty      (PROPKEY_alarm_LowDbFreeSpaceInPct             , DEFAULT_alarm_LowDbFreeSpaceInPct             ), DEFAULT_alarm_LowDbFreeSpaceInPct             , "If 'LowDbFreeSpaceInPct' is less than ## Percent then send 'AlarmEventLowDbFreeSpace'.format: db1=#, db2=#, db3=#  (Note: the 'dbname' can use regexp)"   , new MapNumberValidator()));
		list.add(new CmSettingsHelper("LowLogFreeSpaceInPct",             isAlarmSwitch, PROPKEY_alarm_LowLogFreeSpaceInPct            , String .class, conf.getProperty      (PROPKEY_alarm_LowLogFreeSpaceInPct            , DEFAULT_alarm_LowLogFreeSpaceInPct            ), DEFAULT_alarm_LowLogFreeSpaceInPct            , "If 'LowLogFreeSpaceInPct' is less than ## Percent then send 'AlarmEventLowLogFreeSpace'.format: db1=#, db2=#, db3=#  (Note: the 'dbname' can use regexp)" , new MapNumberValidator())); 

		list.add(new CmSettingsHelper("LowOsDiskFreeSpaceInMb",           isAlarmSwitch, PROPKEY_alarm_LowOsDiskFreeSpaceInMb          , String .class, conf.getProperty      (PROPKEY_alarm_LowOsDiskFreeSpaceInMb          , DEFAULT_alarm_LowOsDiskFreeSpaceInMb          ), DEFAULT_alarm_LowOsDiskFreeSpaceInMb          , "If 'LogOsDiskFreeMb' or 'DataOsDiskFreeMb' is less than ## MB then send 'AlarmEventLowOsDiskFreeSpace'.format: db1=#, db2=#, db3=#  (Note: the 'dbname' can use regexp)"        , new MapNumberValidator()));
		list.add(new CmSettingsHelper("LowOsDiskFreeSpaceInPct",          isAlarmSwitch, PROPKEY_alarm_LowOsDiskFreeSpaceInPct         , String .class, conf.getProperty      (PROPKEY_alarm_LowOsDiskFreeSpaceInPct         , DEFAULT_alarm_LowOsDiskFreeSpaceInPct         ), DEFAULT_alarm_LowOsDiskFreeSpaceInPct         , "If 'LogOsDiskFreePct' or 'DataOsDiskFreePct' is less than ## Percent then send 'AlarmEventLowOsDiskFreeSpace'.format: db1=#, db2=#, db3=#  (Note: the 'dbname' can use regexp)" , new MapNumberValidator()));

//		list.add(new CmSettingsHelper("MandatoryDatabaseList",                           PROPKEY_alarm_MandatoryDatabaseList           , String .class, conf.getProperty      (PROPKEY_alarm_MandatoryDatabaseList           , DEFAULT_alarm_MandatoryDatabaseList           ), DEFAULT_alarm_MandatoryDatabaseList           , "A list of databases that needs to be present. This is a comma separated list of databases (each name can contain regex)" ));

		list.add(new CmSettingsHelper("DbState",                          isAlarmSwitch, PROPKEY_alarm_DbState                         , String .class, conf.getProperty      (PROPKEY_alarm_DbState                         , DEFAULT_alarm_DbState                         ), DEFAULT_alarm_DbState                         , "If 'user_access_desc' or 'state_desc' do NOT match the regexp then send 'AlarmEventDatabaseState'. format: db1=(MULTI_USER|RESTRICTED_USER|ONLINE|OFFLINE ), db2=(MULTI_USER|ONLINE|RESTORING)  (Note: the 'dbname' can aslo be a regexp)" , new RegExpInputValidator()));

		list.add(new CmSettingsHelper("QsIsOk",                           isAlarmSwitch, PROPKEY_alarm_QsIsOk                          , String .class, conf.getProperty      (PROPKEY_alarm_QsIsOk                          , DEFAULT_alarm_QsIsOk                          ), DEFAULT_alarm_QsIsOk                          , "If 'QsIsOk' is not 'YES' (meaning 'QsDesiredState' and 'QsActualState' do not match) then send 'AlarmEventQueryStoreUnexpectedState'. Note: This is not configurabe per database name"));
		list.add(new CmSettingsHelper("QsUsedPct",                        isAlarmSwitch, PROPKEY_alarm_QsUsedSpaceInPct                , Double .class, conf.getDoubleProperty(PROPKEY_alarm_QsUsedSpaceInPct                , DEFAULT_alarm_QsUsedSpaceInPct                ), DEFAULT_alarm_QsUsedSpaceInPct                , "If 'QsUsedSpaceInPct' more than ## Percent then send 'AlarmEventQueryStoreLowFreeSpace'. Note: This is not configurabe per database name"));
		list.add(new CmSettingsHelper("QsFreeSpaceInMb",                  isAlarmSwitch, PROPKEY_alarm_QsFreeSpaceInMb                 , Integer.class, conf.getIntProperty   (PROPKEY_alarm_QsFreeSpaceInMb                 , DEFAULT_alarm_QsFreeSpaceInMb                 ), DEFAULT_alarm_QsFreeSpaceInMb                 , "If 'QsFreeSpaceInMb' is less that ## MB then send 'AlarmEventQueryStoreLowFreeSpace'. Note: This is not configurabe per database name"));

		list.add(new CmSettingsHelper("LastGoodCheckDbDays",              isAlarmSwitch, PROPKEY_alarm_LastGoodCheckDbDays             , String .class, conf.getProperty      (PROPKEY_alarm_LastGoodCheckDbDays             , DEFAULT_alarm_LastGoodCheckDbDays             ), DEFAULT_alarm_LastGoodCheckDbDays             , "If DBCC CHECKDB hasn't been executed for X days... ('LastGoodCheckDbDays' is greater that ## DAYS) then send 'AlarmEventDbccCheckdbAge'. format: db1=#, db2=#, db3=#  (Note: the 'dbname' can use regexp)" , new MapNumberValidator()));

		list.add(new CmSettingsHelper("AgMandatoryDbnames",               isAlarmSwitch, PROPKEY_alarm_AgMandatoryDbnames              , String .class, conf.getProperty      (PROPKEY_alarm_AgMandatoryDbnames              , DEFAULT_alarm_AgMandatoryDbnames              ), DEFAULT_alarm_AgMandatoryDbnames              , "If database do NOT belong to an Availability Group and are part of this list, then send 'AlarmEventDbNotInHadr'. format: Comma Separated List (Note: the 'dbname' can use regexp)" , new RegExpInputValidator()));
		list.add(new CmSettingsHelper("AgMandatoryDbnamesSkip",           isAlarmSwitch, PROPKEY_alarm_AgMandatoryDbnamesSkip          , String .class, conf.getProperty      (PROPKEY_alarm_AgMandatoryDbnamesSkip          , DEFAULT_alarm_AgMandatoryDbnamesSkip          ), DEFAULT_alarm_AgMandatoryDbnamesSkip          , "If database do NOT belong to an Availability Group and are NOT part of this list, then send 'AlarmEventDbNotInHadr'. format: Comma Separated List (Note: the 'dbname' can use regexp)" , new RegExpInputValidator()));
		list.add(new CmSettingsHelper("AgMandatoryDbnamesSkipSystem",                    PROPKEY_alarm_AgMandatoryDbnamesSkipSystem    , String .class, conf.getProperty      (PROPKEY_alarm_AgMandatoryDbnamesSkipSystem    , DEFAULT_alarm_AgMandatoryDbnamesSkipSystem    ), DEFAULT_alarm_AgMandatoryDbnamesSkipSystem    , "A list of SQL Server System databases to NOT check for Availability Group. format: Comma Separated List (Note: the 'dbname' can use regexp)" , new RegExpInputValidator()));

		// Add alarm for Database Grow (INFO Alarm every time a database grows/shrinks)
		list.add(new CmSettingsHelper("DbSizeInMbDiff",                   isAlarmSwitch, PROPKEY_alarm_DbSizeInMbDiff                  , Integer.class, conf.getIntProperty   (PROPKEY_alarm_DbSizeInMbDiff                  , DEFAULT_alarm_DbSizeInMbDiff                  ), DEFAULT_alarm_DbSizeInMbDiff                  , "If 'DbSizeInMbDiff' is changed more than this value. (both grow and shrink sizes are respected."));
		list.add(new CmSettingsHelper("DbSizeInMbDiff ForDbs",                           PROPKEY_alarm_DbSizeInMbDiffForDbs            , String .class, conf.getProperty      (PROPKEY_alarm_DbSizeInMbDiffForDbs            , DEFAULT_alarm_DbSizeInMbDiffForDbs            ), DEFAULT_alarm_DbSizeInMbDiffForDbs            , "If 'DbSizeInMbDiff' is true; Only for the databases listed (regexp is used, blank=skip-no-dbs). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("DbSizeInMbDiff SkipDbs",                          PROPKEY_alarm_DbSizeInMbDiffSkipDbs           , String .class, conf.getProperty      (PROPKEY_alarm_DbSizeInMbDiffSkipDbs           , DEFAULT_alarm_DbSizeInMbDiffSkipDbs           ), DEFAULT_alarm_DbSizeInMbDiffSkipDbs           , "If 'DbSizeInMbDiff' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("DbSizeInMbDiff ForSrv",                           PROPKEY_alarm_DbSizeInMbDiffForSrv            , String .class, conf.getProperty      (PROPKEY_alarm_DbSizeInMbDiffForSrv            , DEFAULT_alarm_DbSizeInMbDiffForSrv            ), DEFAULT_alarm_DbSizeInMbDiffForSrv            , "If 'DbSizeInMbDiff' is true; Only for the servers listed (regexp is used, blank=skip-no-srv). After this rule the 'skip' rule is evaluated.",   new RegExpInputValidator()));
		list.add(new CmSettingsHelper("DbSizeInMbDiff SkipSrv",                          PROPKEY_alarm_DbSizeInMbDiffSkipSrv           , String .class, conf.getProperty      (PROPKEY_alarm_DbSizeInMbDiffSkipSrv           , DEFAULT_alarm_DbSizeInMbDiffSkipSrv           ), DEFAULT_alarm_DbSizeInMbDiffSkipSrv           , "If 'DbSizeInMbDiff' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                       new RegExpInputValidator()));

		list.add(new CmSettingsHelper("vlf_count",                        isAlarmSwitch, PROPKEY_alarm_VlfCount                        , Integer.class, conf.getIntProperty   (PROPKEY_alarm_VlfCount                        , DEFAULT_alarm_VlfCount                        ), DEFAULT_alarm_VlfCount                        , "If 'vlf_count' is greater than ## then send 'AlarmEventHighVirtualLogFileCount'." ));

		list.add(new CmSettingsHelper("PvsCleanupLagInMin",               isAlarmSwitch, PROPKEY_alarm_PvsCleanupLagInMin              , Integer.class, conf.getIntProperty   (PROPKEY_alarm_PvsCleanupLagInMin              , DEFAULT_alarm_PvsCleanupLagInMin              ), DEFAULT_alarm_PvsCleanupLagInMin              , "If 'PvsCleanupLagInMin' (ADR Persistent Version Store cleanup held back, in minutes) is greater than ## and 'PvsSizeInMb' is greater than 'PvsCleanupLagInMin MinPvsSizeMb' then send 'AlarmEventAdrCleanupStuck'." ));
		list.add(new CmSettingsHelper("PvsCleanupLagInMin MinPvsSizeMb",                 PROPKEY_alarm_PvsCleanupLagInMinMinPvsMb      , Integer.class, conf.getIntProperty   (PROPKEY_alarm_PvsCleanupLagInMinMinPvsMb      , DEFAULT_alarm_PvsCleanupLagInMinMinPvsMb      ), DEFAULT_alarm_PvsCleanupLagInMinMinPvsMb      , "If 'PvsCleanupLagInMin' is true; Only alarm if 'PvsSizeInMb' is greater than ## MB (no alarms for small PVS)." ));
		list.add(new CmSettingsHelper("PvsCleanupLagInMin ForDbs",                       PROPKEY_alarm_PvsCleanupLagInMinForDbs        , String .class, conf.getProperty      (PROPKEY_alarm_PvsCleanupLagInMinForDbs        , DEFAULT_alarm_PvsCleanupLagInMinForDbs        ), DEFAULT_alarm_PvsCleanupLagInMinForDbs        , "If 'PvsCleanupLagInMin' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("PvsCleanupLagInMin SkipDbs",                      PROPKEY_alarm_PvsCleanupLagInMinSkipDbs       , String .class, conf.getProperty      (PROPKEY_alarm_PvsCleanupLagInMinSkipDbs       , DEFAULT_alarm_PvsCleanupLagInMinSkipDbs       ), DEFAULT_alarm_PvsCleanupLagInMinSkipDbs       , "If 'PvsCleanupLagInMin' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("PvsCleanupLagInMin ForSrv",                       PROPKEY_alarm_PvsCleanupLagInMinForSrv        , String .class, conf.getProperty      (PROPKEY_alarm_PvsCleanupLagInMinForSrv        , DEFAULT_alarm_PvsCleanupLagInMinForSrv        ), DEFAULT_alarm_PvsCleanupLagInMinForSrv        , "If 'PvsCleanupLagInMin' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.",   new RegExpInputValidator()));
		list.add(new CmSettingsHelper("PvsCleanupLagInMin SkipSrv",                      PROPKEY_alarm_PvsCleanupLagInMinSkipSrv       , String .class, conf.getProperty      (PROPKEY_alarm_PvsCleanupLagInMinSkipSrv       , DEFAULT_alarm_PvsCleanupLagInMinSkipSrv       ), DEFAULT_alarm_PvsCleanupLagInMinSkipSrv       , "If 'PvsCleanupLagInMin' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                       new RegExpInputValidator()));

		list.add(new CmSettingsHelper("PvsSizeOfUsedDataPct",             isAlarmSwitch, PROPKEY_alarm_PvsSizeOfUsedDataPct            , Double .class, conf.getDoubleProperty(PROPKEY_alarm_PvsSizeOfUsedDataPct            , DEFAULT_alarm_PvsSizeOfUsedDataPct            ), DEFAULT_alarm_PvsSizeOfUsedDataPct            , "If 'PvsSizeInMb' (ADR Persistent Version Store) is greater than ## percent of 'DataSizeUsedInMb' (but at least 'MinMb' and at most 'MaxMb') then send 'AlarmEventAdrPvsSizeHigh'." ));
		list.add(new CmSettingsHelper("PvsSizeOfUsedDataPct MinMb",                      PROPKEY_alarm_PvsSizeOfUsedDataPctMinMb       , Integer.class, conf.getIntProperty   (PROPKEY_alarm_PvsSizeOfUsedDataPctMinMb       , DEFAULT_alarm_PvsSizeOfUsedDataPctMinMb       ), DEFAULT_alarm_PvsSizeOfUsedDataPctMinMb       , "If 'PvsSizeOfUsedDataPct' is true; The threshold is never lower than ## MB (no alarms for small databases)." ));
		list.add(new CmSettingsHelper("PvsSizeOfUsedDataPct MaxMb",                      PROPKEY_alarm_PvsSizeOfUsedDataPctMaxMb       , Integer.class, conf.getIntProperty   (PROPKEY_alarm_PvsSizeOfUsedDataPctMaxMb       , DEFAULT_alarm_PvsSizeOfUsedDataPctMaxMb       ), DEFAULT_alarm_PvsSizeOfUsedDataPctMaxMb       , "If 'PvsSizeOfUsedDataPct' is true; The threshold is never higher than ## MB (for very big databases, where the percent would be too high)." ));
		list.add(new CmSettingsHelper("PvsSizeOfUsedDataPct ForDbs",                     PROPKEY_alarm_PvsSizeOfUsedDataPctForDbs      , String .class, conf.getProperty      (PROPKEY_alarm_PvsSizeOfUsedDataPctForDbs      , DEFAULT_alarm_PvsSizeOfUsedDataPctForDbs      ), DEFAULT_alarm_PvsSizeOfUsedDataPctForDbs      , "If 'PvsSizeOfUsedDataPct' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("PvsSizeOfUsedDataPct SkipDbs",                    PROPKEY_alarm_PvsSizeOfUsedDataPctSkipDbs     , String .class, conf.getProperty      (PROPKEY_alarm_PvsSizeOfUsedDataPctSkipDbs     , DEFAULT_alarm_PvsSizeOfUsedDataPctSkipDbs     ), DEFAULT_alarm_PvsSizeOfUsedDataPctSkipDbs     , "If 'PvsSizeOfUsedDataPct' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("PvsSizeOfUsedDataPct ForSrv",                     PROPKEY_alarm_PvsSizeOfUsedDataPctForSrv      , String .class, conf.getProperty      (PROPKEY_alarm_PvsSizeOfUsedDataPctForSrv      , DEFAULT_alarm_PvsSizeOfUsedDataPctForSrv      ), DEFAULT_alarm_PvsSizeOfUsedDataPctForSrv      , "If 'PvsSizeOfUsedDataPct' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.",   new RegExpInputValidator()));
		list.add(new CmSettingsHelper("PvsSizeOfUsedDataPct SkipSrv",                    PROPKEY_alarm_PvsSizeOfUsedDataPctSkipSrv     , String .class, conf.getProperty      (PROPKEY_alarm_PvsSizeOfUsedDataPctSkipSrv     , DEFAULT_alarm_PvsSizeOfUsedDataPctSkipSrv     ), DEFAULT_alarm_PvsSizeOfUsedDataPctSkipSrv     , "If 'PvsSizeOfUsedDataPct' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                       new RegExpInputValidator()));

		list.add(new CmSettingsHelper("DbScopedOptions",                  isAlarmSwitch, PROPKEY_alarm_DbScopedOptions                 , Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_DbScopedOptions                , DEFAULT_alarm_DbScopedOptions                 ), DEFAULT_alarm_DbScopedOptions                 , "If 'db_scoped_nondefault_configs' is changed then send 'AlarmEventDatabaseOption'."));
		list.add(new CmSettingsHelper("DbScopedOptions ForDbs",                          PROPKEY_alarm_DbScopedOptionsForDbs           , String .class, conf.getProperty       (PROPKEY_alarm_DbScopedOptionsForDbs          , DEFAULT_alarm_DbScopedOptionsForDbs           ), DEFAULT_alarm_DbScopedOptionsForDbs           , "If 'db_scoped_nondefault_configs' is changed; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("DbScopedOptions SkipDbs",                         PROPKEY_alarm_DbScopedOptionsSkipDbs          , String .class, conf.getProperty       (PROPKEY_alarm_DbScopedOptionsSkipDbs         , DEFAULT_alarm_DbScopedOptionsSkipDbs          ), DEFAULT_alarm_DbScopedOptionsSkipDbs          , "If 'db_scoped_nondefault_configs' is changed; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("DbScopedOptions ForSrv",                          PROPKEY_alarm_DbScopedOptionsForSrv           , String .class, conf.getProperty       (PROPKEY_alarm_DbScopedOptionsForSrv          , DEFAULT_alarm_DbScopedOptionsForSrv           ), DEFAULT_alarm_DbScopedOptionsForSrv           , "If 'db_scoped_nondefault_configs' is changed; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.",   new RegExpInputValidator()));
		list.add(new CmSettingsHelper("DbScopedOptions SkipSrv",                         PROPKEY_alarm_DbScopedOptionsSkipSrv          , String .class, conf.getProperty       (PROPKEY_alarm_DbScopedOptionsSkipSrv         , DEFAULT_alarm_DbScopedOptionsSkipSrv          ), DEFAULT_alarm_DbScopedOptionsSkipSrv          , "If 'db_scoped_nondefault_configs' is changed; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                       new RegExpInputValidator()));

		// TODO: Possibly: Database Options, like we do in ASE (get options from SCOPED Database Options)

		return list;
	}
	
	
//	public static String getParentDir(String name)
//	{
//		File f = new File(name.trim());
//		return f.getParent();
//	}
//	public static void main(String[] args)
//	{
//		System.out.println(getParentDir("/var/opt/mssql/data/master.mdf      "));
//		System.out.println(getParentDir("/var/opt/mssql/data/mastlog.ldf     "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\tempdb.mdf    "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\templog.ldf   "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\model.mdf     "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\modellog.ldf  "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\MSDBData.mdf  "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\MSDBLog.ldf   "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\gorans.mdf    "));
//		System.out.println(getParentDir("C:\\var\\opt\\mssql\\data\\gorans_log.ldf"));
//		System.out.println(getParentDir("/var/opt/mssql/data/gorans_data2.mdf"));
//		System.out.println(getParentDir("/var/opt/mssql/data/sek_emdb.mdf    "));
//		System.out.println(getParentDir("/var/opt/mssql/data/sek_emdb_log.ldf"));
//	}

	@Override
	public List<CmHighlighterDescriptor> createHighlighterDescriptors()
	{
		List<CmHighlighterDescriptor> list = new ArrayList<>();

		// YELLOW — row has an open transaction
		list.add(new CmHighlighterDescriptor()
			.name("Oldest Open Transaction")
			.gt("OldestTranInSeconds", 0)
			.bgColor("#FFFF80"));

		// RED cell — Log size larger than Data size
		list.add(new CmHighlighterDescriptor()
			.name("Log Larger Than Data")
			.gtCol("LogSizeInMb", "DataSizeInMb")
			.scopeCell()
			.highlightColumns("LogSizeInMb")
			.bgColor("#FF6666")
			.fgColor("#fff"));

		// RED cell — VLF count high
		list.add(new CmHighlighterDescriptor()
			.name("High VLF Count")
			.ge("vlf_count", Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_VlfCount, DEFAULT_alarm_VlfCount))
			.scopeCell()
			.highlightColumns("vlf_count")
			.bgColor("#FF6666")
			.fgColor("#fff"));

		// ORANGE cell — ADR: Persistent Version Store cleanup is held back (by a transaction or an AG secondary)
		list.add(new CmHighlighterDescriptor()
			.name("PVS Cleanup Blocked (transaction)")
			.startsWith("PvsCleanupWait", "ACTIVE_")
			.scopeCell()
			.highlightColumns("PvsCleanupWait")
			.bgColor("#FFB347"));
		list.add(new CmHighlighterDescriptor()
			.name("PVS Cleanup Blocked (AG secondary)")
			.startsWith("PvsCleanupWait", "AG_SECONDARY")
			.scopeCell()
			.highlightColumns("PvsCleanupWait")
			.bgColor("#FFB347"));

		// ORANGE cell — Log usage > 80%
		list.add(new CmHighlighterDescriptor()
			.name("Log Space Warning")
			.gt("LogSizeUsedPct", 80)
			.scopeCell()
			.highlightColumns("LogSizeUsedPct")
			.bgColor("#FFB347"));

		// RED cell — Log usage > 95%
		list.add(new CmHighlighterDescriptor()
			.name("Log Space Critical")
			.gt("LogSizeUsedPct", 95)
			.scopeCell()
			.highlightColumns("LogSizeUsedPct")
			.bgColor("#FF6666")
			.fgColor("#fff")
			.priority(110));

		return list;
	}

	@Override
	public List<CmChartDescriptor> createChartDescriptors()
	{
		List<CmChartDescriptor> list = new ArrayList<>();

		list.add(new CmChartDescriptor()
			.id("log-usage")
			.title("Transaction Log Space Usage in Percent")
			.chartType(CmChartDescriptor.CHART_TYPE_STACKED_BAR)
			.splitDir(CmChartDescriptor.SPLIT_VERTICAL)
			.labelColumn("DBName")
			.valueColumns("LogSizeUsedPct")
			.seriesLabels("Log Used %")
			.barLabelColumn("LogSizeFreeInMb")
			.isPercent(true)
			.thresholdWarn(80)
			.thresholdCrit(90)
			.skipZeroRows(true));

		list.add(new CmChartDescriptor()
			.id("data-usage")
			.title("Data Space Usage in Percent")
			.chartType(CmChartDescriptor.CHART_TYPE_STACKED_BAR)
			.splitDir(CmChartDescriptor.SPLIT_VERTICAL)
			.labelColumn("DBName")
			.valueColumns("DataSizeUsedPct")
			.seriesLabels("Data Used %")
			.barLabelColumn("DataSizeFreeInMb")
			.isPercent(true)
			.thresholdWarn(80)
			.thresholdCrit(90)
			.skipZeroRows(true));

		list.add(new CmChartDescriptor()
			.id("os-disk-usage")
			.title("Operating System Disk Space Usage in Percent")
			.chartType(CmChartDescriptor.CHART_TYPE_STACKED_BAR)
			.splitDir(CmChartDescriptor.SPLIT_VERTICAL)
			.labelColumn("DataOsDisk")
			.groupByColumn("DataOsDisk")
			.groupAggFunc(CmChartDescriptor.AGG_FIRST)
			.valueColumns("DataOsDiskUsedPct")
			.seriesLabels("OS Disk Used %")
			.barLabelColumn("DataOsDiskFreeMb")
			.addExtraSource("LogOsDisk", "LogOsDiskUsedPct", "LogOsDiskFreeMb")
			.isPercent(true)
			.thresholdWarn(80)
			.thresholdCrit(90)
			.skipZeroRows(true));

		return list;
	}
}


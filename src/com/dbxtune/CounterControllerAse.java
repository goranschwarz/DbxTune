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
package com.dbxtune;

import java.lang.invoke.MethodHandles;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JDialog;
import javax.swing.JOptionPane;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cache.ExecPlanCache;
import com.dbxtune.cache.ExecPlanCacheAse;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.ase.CmActiveObjects;
import com.dbxtune.cm.ase.CmActiveStatements;
import com.dbxtune.cm.ase.CmBlocking;
import com.dbxtune.cm.ase.CmCachePools;
import com.dbxtune.cm.ase.CmChattyStatements;
import com.dbxtune.cm.ase.CmCachedObjects;
import com.dbxtune.cm.ase.CmCachedProcs;
import com.dbxtune.cm.ase.CmCachedProcsSum;
import com.dbxtune.cm.ase.CmDataCaches;
import com.dbxtune.cm.ase.CmDeadlock;
import com.dbxtune.cm.ase.CmDeviceIo;
import com.dbxtune.cm.ase.CmDeviceSegIO;
import com.dbxtune.cm.ase.CmDeviceSegUsage;
import com.dbxtune.cm.ase.CmEngines;
import com.dbxtune.cm.ase.CmErrorLog;
import com.dbxtune.cm.ase.CmExecutionTime;
import com.dbxtune.cm.ase.CmIoControllers;
import com.dbxtune.cm.ase.CmIoQueue;
import com.dbxtune.cm.ase.CmIoQueueSum;
import com.dbxtune.cm.ase.CmLockTimeout;
import com.dbxtune.cm.ase.CmLocks;
import com.dbxtune.cm.ase.CmMemoryUsage;
import com.dbxtune.cm.ase.CmMissingStats;
import com.dbxtune.cm.ase.CmObjectActivity;
import com.dbxtune.cm.ase.CmOpenDatabases;
import com.dbxtune.cm.ase.CmPCacheMemoryUsage;
import com.dbxtune.cm.ase.CmPCacheModuleUsage;
import com.dbxtune.cm.ase.CmProcCacheLoad;
import com.dbxtune.cm.ase.CmProcCallStack;
import com.dbxtune.cm.ase.CmProcElc;
import com.dbxtune.cm.ase.CmProcessActivity;
import com.dbxtune.cm.ase.CmQpMetrics;
import com.dbxtune.cm.ase.CmRaLogActivity;
import com.dbxtune.cm.ase.CmRaMemoryStat;
import com.dbxtune.cm.ase.CmRaScanners;
import com.dbxtune.cm.ase.CmRaScannersTime;
import com.dbxtune.cm.ase.CmRaSenders;
import com.dbxtune.cm.ase.CmRaStreamStats;
import com.dbxtune.cm.ase.CmRaSyncTaskStats;
import com.dbxtune.cm.ase.CmRaSysmon;
import com.dbxtune.cm.ase.CmRaTruncPoint;
import com.dbxtune.cm.ase.CmSpMonitorConfig;
import com.dbxtune.cm.ase.CmSpidCpuWait;
import com.dbxtune.cm.ase.CmSpidWait;
import com.dbxtune.cm.ase.CmSpinlockActivity;
import com.dbxtune.cm.ase.CmSpinlockSum;
import com.dbxtune.cm.ase.CmSqlDynamic;
import com.dbxtune.cm.ase.CmSqlStatement;
import com.dbxtune.cm.ase.CmSqlStatementPerDb;
import com.dbxtune.cm.ase.CmStatementCache;
import com.dbxtune.cm.ase.CmStmntCacheDetails;
import com.dbxtune.cm.ase.CmStmntCacheHistory;
import com.dbxtune.cm.ase.CmSummary;
import com.dbxtune.cm.ase.CmSysLoad;
import com.dbxtune.cm.ase.CmSysWaits;
import com.dbxtune.cm.ase.CmSysmon;
import com.dbxtune.cm.ase.CmTableCompression;
import com.dbxtune.cm.ase.CmTableStatistics;
import com.dbxtune.cm.ase.CmTempdbActivity;
import com.dbxtune.cm.ase.CmThreads;
import com.dbxtune.cm.ase.CmThresholdEvent;
import com.dbxtune.cm.ase.CmTransactions;
import com.dbxtune.cm.ase.CmWorkQueues;
import com.dbxtune.cm.ase.CmWorkerThread;
import com.dbxtune.cm.ase.ToolTipSupplierAse;
import com.dbxtune.cm.os.CmOsDiskSpace;
import com.dbxtune.cm.os.CmOsIostat;
import com.dbxtune.cm.os.CmOsMeminfo;
import com.dbxtune.cm.os.CmOsMpstat;
import com.dbxtune.cm.os.CmOsNwInfo;
import com.dbxtune.cm.os.CmOsPs;
import com.dbxtune.cm.os.CmOsUptime;
import com.dbxtune.cm.os.CmOsVmstat;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.gui.swing.GTable.ITableTooltip;
import com.dbxtune.pcs.AseBackupHistoryExtractor;
import com.dbxtune.pcs.PersistContainer;
import com.dbxtune.pcs.PersistContainer.HeaderInfo;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.pcs.PersistWriterJdbc;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.TdsConnection;
import com.dbxtune.utils.AseConnectionFactory;
import com.dbxtune.utils.AseConnectionUtils;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.ConnectionProvider;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.Ver;
import com.dbxtune.utils.propdoc.PropDoc;
import com.sybase.jdbcx.SybMessageHandler;

public class CounterControllerAse extends CounterControllerAbstract
{
	/** Log4j logging. */
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	//-------------------------------------------------------------
	// Property keys (described for the property catalog)
	//-------------------------------------------------------------
	@PropDoc(level = PropDoc.Level.UI_STATE, desc = "ASE Cluster Edition: the system view (`cluster` or `instance`) chosen on the Summary tab.")
	public static final String PROPKEY_clusterSystemView = "cluster.system_view";
	public static final String DEFAULT_clusterSystemView = "cluster";


	@PropDoc(desc = "Before the recording database rolls over: copy the backup history (`master.dbo.sysdumphist`) from ASE into the recording, for the Daily Summary Report. Needs `sp_configure 'enable dump history'`.")
	public static final String  PROPKEY_onPcsDatabaseRollover_captureBackupHistory = "AseTune.onPcsDatabaseRollover.captureBackupHistory";
	public static final boolean DEFAULT_onPcsDatabaseRollover_captureBackupHistory = true;

	@PropDoc(unit = "days", desc = "How many days of backup history are copied at rollover. -1 = all.")
	public static final String  PROPKEY_onPcsDatabaseRollover_captureBackupHistory_daysToCopy = "AseTune.onPcsDatabaseRollover.captureBackupHistory.daysToCopy";
	public static final int     DEFAULT_onPcsDatabaseRollover_captureBackupHistory_daysToCopy = 14; // -1=ALL, 1=OneDay, 2=TwoDays...


	/** is sp_configure 'capture missing statistics' set or not */
	protected boolean _config_captureMissingStatistics = false;

	/** is sp_configure 'enable metrics capture' set or not */
	protected boolean _config_enableMetricsCapture = false;
	
	/** is sp_configure 'kernel mode' set to 'process' or 'threaded'. will be false for lower versions of ASE than 15.7, and true if ASE 15.7 and sp_configure 'kernel mode' returns 'threaded' */
	protected boolean _config_threadedKernelMode = false;
	
	/** A list of roles which the connected user has */
	protected List<String> _activeRoleList = null;

	protected String _savedAseServerName = null;
	protected String _savedAseHostName   = null;


	public static final String TRANLOG_DISK_IO_TOOLTIP =
		  "Below is a table that describes how a fast or slow disk affects number of transactions per second.<br>" +
		  "The below description tries to exemplify number of transactions per seconds based on Disk IO responsiveness on the <b>LOG</b> Device.<br>" +
		  
		  "<TABLE ALIGN='left' BORDER=1 CELLSPACING=0 CELLPADDING=0 WIDTH='100%'> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TH>Device Type      </TH> <TH>Typical IOPS </TH> <TH>Typical ms/IO</TH> <TH>Xactn/Sec      </TH> </TR> " +
		  "  <!--                                    -----------------          -------------          -------------          --------------- -->" +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>RAID 6           </TD> <TD>600          </TD> <TD>10-25        </TD> <TD>40-100         </TD> </TR> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>RAID 5           </TD> <TD>800          </TD> <TD>2-6          </TD> <TD>166-500        </TD> </TR> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>RAID 0 (RAID 10) </TD> <TD>1000         </TD> <TD>1-2          </TD> <TD>500-1000       </TD> </TR> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>FC SCSI (tier 1) </TD> <TD>200-400      </TD> <TD>2-6          </TD> <TD>166-500        </TD> </TR> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>SAS SCSI (tier 2)</TD> <TD>150-200      </TD> <TD>4-8          </TD> <TD>125-250        </TD> </TR> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>SATA (tier 3)    </TD> <TD>100-150      </TD> <TD>6-10         </TD> <TD>100-166        </TD> </TR> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>SATA/SAS SSD     </TD> <TD>10000-20000  </TD> <TD>0.05-0.1     </TD> <TD>10,000-20,000  </TD> </TR> " +
		  "  <TR ALIGN='left' VALIGN='left'> <TD>PCIe SSD         </TD> <TD>100000-200000</TD> <TD>0.01-0.005   </TD> <TD>100,000-200,000</TD> </TR> " +
		  "</TABLE> " +
		  "The above table was found in the document: <br> " +
		  "http://www.sybase.com/detail?id=1091630<br>" +
		  "http://www.sybase.com/files/White_Papers/Managing-DBMS-Workloads-v1.0-WP.pdf<br>";


	/** This is a input to the SplashScreen */
	public static final int	   NUMBER_OF_PERFORMANCE_COUNTERS	= 54 + 10 + 20; 
	// 10 extra steps not for performance counters 
	// 20 extra for init time of XX seconds or so

	
	/**
	 * The default constructor
	 * @param hasGui should we create a GUI or NoGUI collection thread
	 */
	public CounterControllerAse(boolean hasGui)
	{
		super(hasGui);
	}

	/**
	 * Reset All CM's etc, this so we build new SQL statements if we connect to a different ASE version<br>
	 * Most possible called from disconnect() or similar
	 * 
	 * @param resetAllCms call reset() on all cm's
	 */
	@Override
	public void reset(boolean resetAllCms)
	{
		super.reset(resetAllCms);

		// is sp_configure 'capture missing statistics' set or not
		_config_captureMissingStatistics = false;

		// is sp_configure 'enable metrics capture' set or not
		_config_enableMetricsCapture = false;
		
		// is sp_configure 'kernel mode' is set to 'threaded'
		_config_threadedKernelMode = false;
		
		// A list of roles which the connected user has
		_activeRoleList = null;
		
		_savedAseServerName = null;
		_savedAseHostName   = null;

	}

	/**
	 * When we have a database connection, lets do some extra init this
	 * so all the CountersModel can decide what SQL to use. <br>
	 * SQL statement usually depends on what ASE Server version we monitor.
	 * 
	 * @param conn
	 * @param hasGui              is this initialized with a GUI?
	 * @param srvVersion          what is the ASE Executable version
	 * @param isClusterEnabled    is it a cluster ASE
	 * @param monTablesVersion    what version of the MDA tables should we use
	 */
	@Override
//	public void initCounters(Connection conn, boolean hasGui, long srvVersion, boolean isClusterEnabled, long monTablesVersion)
//	throws Exception
	public void initCounters(DbxConnection conn, boolean hasGui, long srvVersion, boolean isClusterEnabled, long monTablesVersion)
	throws Exception
	{
		if (isInitialized())
			return;

		if ( ! AseConnectionUtils.isConnectionOk(conn, hasGui, null))
			throw new Exception("Trying to initialize the counters with a connection this seems to be broken.");

			
		if (! isCountersCreated())
			createCounters(hasGui);
		
		_logger.info("Initializing all CM objects, using ASE server version number " + srvVersion + " (" + Ver.versionNumToStr(srvVersion) + "), isClusterEnabled=" + isClusterEnabled + " with monTables Install version " + monTablesVersion + " (" + Ver.versionNumToStr(monTablesVersion) + ").");

		// Get active ASE Roles
		//List<String> activeRoleList = AseConnectionUtils.getActiveRoles(conn);
		_activeRoleList = AseConnectionUtils.getActiveSystemRoles(conn);
		
		// Get active Monitor Configuration
		Map<String,Integer> monitorConfigMap = AseConnectionUtils.getMonitorConfigs(conn);

		// Get some specific configurations
		if (srvVersion >= Ver.ver(15,0,3,1))
			_config_captureMissingStatistics = AseConnectionUtils.getAseConfigRunValueBooleanNoEx(conn, "capture missing statistics");

		if (srvVersion >= Ver.ver(15,0,2))
			_config_enableMetricsCapture = AseConnectionUtils.getAseConfigRunValueBooleanNoEx(conn, "enable metrics capture");

		_config_threadedKernelMode = false;
		if (srvVersion >= Ver.ver(15,7))
		{
			String kernelMode = AseConnectionUtils.getAseConfigRunValueStrNoEx(conn, "kernel mode");
			_config_threadedKernelMode = "threaded".equals(kernelMode);
		}

		// set metrics_capture off
		if (_config_enableMetricsCapture)
		{
			try (Statement stmnt = conn.createStatement())
			{
				_logger.info("Disabling QP Metrics for the Monitoring Connection using 'set metrics_capture off', this to NOT log extra information about monitoring commands in tables master.dbo.sysqueryplans and master.dbo.systabstats.");
				stmnt.executeUpdate("set metrics_capture off");
			}
			catch(SQLException ex)
			{
				_logger.error("Problems executing 'set metrics_capture off'... Skipping this. Caught: " + ex);
			}
		}

		if (_config_captureMissingStatistics)
		{
			// It would be nice to turn OFF missing statistics for CURRENT SPID as well...
			// 'set capture_missing_stats off' but there is NO such commands... only the SERVER Level exists...
		}
		
		// in version 15.0.3.1 compatibility_mode was introduced, this to use 12.5.4 optimizer & exec engine
		// This will hurt performance, especially when querying sysmonitors table, so set this to off
		if (srvVersion >= Ver.ver(15,0,3,1))
			AseConnectionUtils.setCompatibilityMode(conn, false);

		// initialize all the CM's
		for (CountersModel cm : getCmList())
		{
			_logger.debug("Initializing CM named '" + cm.getName() + "', display name '" + cm.getDisplayName() + "', using ASE server version number " + srvVersion + ".");

			// set the version
			cm.setServerVersion(monTablesVersion);
			cm.setClusterEnabled(isClusterEnabled);
			
			// set the active roles, so it can be used in initSql()
			cm.setActiveServerRolesOrPermissions(_activeRoleList);

			// set the ASE Monitor Configuration, so it can be used in initSql() and elsewhere
			cm.setMonitorConfigs(monitorConfigMap);

			// Now when we are connected to a server, and properties are set in the CM, 
			// mark it as runtime initialized (or late initialization)
			// do NOT do this at the end of this method, because some of the above stuff
			// will be used by the below method calls.
			cm.setRuntimeInitialized(true);

			// Initializes SQL, use getServerVersion to check what we are connected to.
			cm.initSql(conn);

			// Use this method if we need to check anything in the database.
			// for example "deadlock pipe" may not be active...
			// If server version is below 15.0.2 statement cache info should not be VISABLE
			cm.init(conn);
			
			// Initialize graphs for the version you just connected to
			// This will simply enable/disable graphs that should not be visible for the ASE version we just connected to
			cm.initTrendGraphForVersion(monTablesVersion);
		}

		// Make some specific Cluster settings
		if (isClusterEnabled)
		{
			int systemView = AseConnectionUtils.CE_SYSTEM_VIEW_UNKNOWN;

			if (DbxTune.hasGui())
			{
				systemView = CounterController.getSummaryPanel().getClusterView();
			}
			else
			{
				String clusterView = "cluster";

				// hmmm would this be Configuration.PCS or Configuration.CONF, lets try PCS
				Configuration conf = Configuration.getInstance(Configuration.PCS);
				if (conf != null)
					clusterView = conf.getProperty(PROPKEY_clusterSystemView, clusterView);

				if (clusterView.equalsIgnoreCase("instance"))
					systemView = AseConnectionUtils.CE_SYSTEM_VIEW_INSTANCE;
				else
					systemView = AseConnectionUtils.CE_SYSTEM_VIEW_CLUSTER;
			}

			// make the setting
			AseConnectionUtils.setClusterEditionSystemView(conn, systemView);
		}
			
		setInitialized(true);
	}

	/**
	 * This will be used to create all the CountersModel objects.
	 * <p>
	 * If we are in GUI mode the graphical objects would also be 
	 * created and added to the GUI system, this so they will be showned 
	 * in the GUI before we are connected to any ASE Server.
	 *  <p>
	 * initCounters() would be called on "connect" to be able to 
	 * initialize the counter object using a specific ASE release
	 * this so we can decide what monitor tables and columns we could use.
	 */
	@Override
	public void createCounters(boolean hasGui)
	{
		if (isCountersCreated())
			return;

		_logger.info("Creating ALL CM Objects.");

		ICounterController counterController = this;
		MainFrame          guiController     = hasGui ? MainFrame.getInstance() : null;
                           
		CmSummary          .create(counterController, guiController);
                           
		// tab: Server
		CmProcessActivity  .create(counterController, guiController);
		CmSpidWait         .create(counterController, guiController);
		CmSpidCpuWait      .create(counterController, guiController);
		CmOpenDatabases    .create(counterController, guiController);
		CmTempdbActivity   .create(counterController, guiController);
		CmSysWaits         .create(counterController, guiController);
		CmExecutionTime    .create(counterController, guiController);
		CmEngines          .create(counterController, guiController);
		CmThreads          .create(counterController, guiController);
		CmSysLoad          .create(counterController, guiController);
		CmSpinlockActivity .create(counterController, guiController);
		CmSpinlockSum      .create(counterController, guiController);
		CmSysmon           .create(counterController, guiController);
		CmWorkerThread     .create(counterController, guiController);
		CmMemoryUsage      .create(counterController, guiController);
		CmErrorLog         .create(counterController, guiController);
		CmDeadlock         .create(counterController, guiController);
		CmLockTimeout      .create(counterController, guiController);
		CmThresholdEvent   .create(counterController, guiController);
		CmSpMonitorConfig  .create(counterController, guiController);
		CmWorkQueues       .create(counterController, guiController);

		// tab: Object/Access
		CmActiveStatements .create(counterController, guiController);
		CmObjectActivity   .create(counterController, guiController);
		CmSqlStatement     .create(counterController, guiController);
		CmSqlStatementPerDb.create(counterController, guiController);
		CmSqlDynamic       .create(counterController, guiController);
		CmActiveObjects    .create(counterController, guiController);
		CmProcCallStack    .create(counterController, guiController);
		CmLocks            .create(counterController, guiController);
		CmBlocking         .create(counterController, guiController);
		CmTransactions     .create(counterController, guiController);
		CmTableCompression .create(counterController, guiController);
		CmTableStatistics  .create(counterController, guiController);
		CmMissingStats     .create(counterController, guiController);
		CmQpMetrics        .create(counterController, guiController);

		// tab: Cache
		CmDataCaches       .create(counterController, guiController);
		CmCachePools       .create(counterController, guiController);
		CmProcElc          .create(counterController, guiController);
		CmCachedProcs      .create(counterController, guiController);
		CmCachedProcsSum   .create(counterController, guiController);
		CmProcCacheLoad    .create(counterController, guiController);
		CmCachedObjects    .create(counterController, guiController);
		CmPCacheModuleUsage.create(counterController, guiController);
		CmPCacheMemoryUsage.create(counterController, guiController);
		CmStatementCache   .create(counterController, guiController);
		CmStmntCacheDetails.create(counterController, guiController);
		CmChattyStatements .create(counterController, guiController);
		CmStmntCacheHistory.create(counterController, guiController);

		// tab: Disk
		CmDeviceIo         .create(counterController, guiController);
		CmIoQueueSum       .create(counterController, guiController);
		CmIoQueue          .create(counterController, guiController);
		CmIoControllers    .create(counterController, guiController);
		CmDeviceSegIO      .create(counterController, guiController);
		CmDeviceSegUsage   .create(counterController, guiController);

		// tab: RepAgent
		CmRaSenders        .create(counterController, guiController);
		CmRaLogActivity    .create(counterController, guiController);
		CmRaScanners       .create(counterController, guiController);
		CmRaScannersTime   .create(counterController, guiController);
//		CmRaSqlActivity    .create(counterController, guiController);
//		CmRaSqlMisses      .create(counterController, guiController);
		CmRaStreamStats    .create(counterController, guiController);
		CmRaSyncTaskStats  .create(counterController, guiController);
		CmRaTruncPoint     .create(counterController, guiController);
		CmRaMemoryStat     .create(counterController, guiController);
		CmRaSysmon         .create(counterController, guiController);

		// OS HOST Monitoring
		CmOsIostat         .create(counterController, guiController);
		CmOsVmstat         .create(counterController, guiController);
		CmOsMpstat         .create(counterController, guiController);
		CmOsUptime         .create(counterController, guiController);
		CmOsMeminfo        .create(counterController, guiController);
		CmOsNwInfo         .create(counterController, guiController);
		CmOsDiskSpace      .create(counterController, guiController);
		CmOsPs             .create(counterController, guiController);

		// USER DEFINED COUNTERS
		createUserDefinedCounterModels(counterController, guiController);
		createUserDefinedCounterModelHostMonitors(counterController, guiController);

		// done
		setCountersIsCreated(true);
	}


	@Override
	public PersistContainer.HeaderInfo createPcsHeaderInfo()
	{
		// Get session/head info
		String    aseServerName    = null;
		String    aseHostname      = null;
		Timestamp mainSampleTime   = null;
		Timestamp counterClearTime = null;

		// The sample time is ASE's clock in UTC (getutcdate(), from ASE 12.5.3), read as UTC: so it is the right time also when ASE runs in another time zone than the collector.
		// getdate() is ASE's local time without a zone: read as is, it is taken as the collector's local time (an ASE in UTC and a collector in UTC+1
		// put every sample 1 hour back, and DbxCentral can't find the samples at the browser's "now").
		// Only this "session sample time" is changed: the CMs' own sample time (getServerTimeCmd) stays ASE's local time, the same clock as the timestamps in the CMs (and CountersCleared).
		boolean utcSampleTime = MonTablesDictionaryManager.getInstance().getDbmsExecutableVersionNum() >= Ver.ver(12,5,3);
		String  sampleTimeSql = utcSampleTime ? "getutcdate()" : "getdate()";

		String sql = "select " + sampleTimeSql + ", @@servername, @@servername, CountersCleared='2000-01-01 00:00:00'";
		if (_activeRoleList != null && _activeRoleList.contains(AseConnectionUtils.MON_ROLE))
		{
			sql = "select " + sampleTimeSql + ", @@servername, @@servername, CountersCleared from master..monState";
			// If version is above 15.0.2 and you have 'sa_role' 
			// then: use ASE function asehostname() to get on which OSHOST the ASE is running
//			if (MonTablesDictionary.getInstance().getAseExecutableVersionNum() >= 15020)
//			if (MonTablesDictionary.getInstance().getAseExecutableVersionNum() >= 1502000)
			if (MonTablesDictionaryManager.getInstance().getDbmsExecutableVersionNum() >= Ver.ver(15,0,2))
			{
				if (_activeRoleList != null && _activeRoleList.contains(AseConnectionUtils.SA_ROLE))
					sql = "select " + sampleTimeSql + ", @@servername, asehostname(), CountersCleared from master..monState";
			}
		}

		
		try
		{
			if ( ! isMonConnected(true, true) ) // forceConnectionCheck=true, closeConnOnFailure=true
//				continue; // goto: while (_running)
				return null;
			
			// Install: message handler
			//
			// 1> select getdate(), @@servername, asehostname(), CountersCleared from master..monState
			//
			// Msg 937, Level 14, State 1:
			// Server 'SYS_ASE', Line 1 (script row 3052), Status 0, TranState 1:
			// Database 'xxx' is unavailable. It is undergoing LOAD DATABASE.
			//
			// To workaround the above error, when a ASE is undergoing 'LOAD DATABASE', install a MsgHandler
			//
			((TdsConnection)getMonConnection()).setSybMessageHandler(new SybMessageHandler()
			{
				@Override
				public SQLException messageHandler(SQLException sqle)
				{
					int    code   = sqle.getErrorCode();
					String msgStr = sqle.getMessage();
					
					// Remove any newlines etc...
					if (msgStr != null)
						msgStr = msgStr.trim();
					
					// Msg 937: Database 'xxx' is unavailable. It is undergoing LOAD DATABASE.
					// Msg 938: Database 'xxx' is unavailable. It is undergoing LOAD TRANSACTION.
					if (code == 937 || code == 938)
					{
						_logger.debug("createPcsHeaderInfo(): Discarding Msg " + code + ", Str '" + msgStr + "'.");
						
						return null; // do NOT threat this as an error... An exception will NOT be thrown to the caller
					}
					
					return sqle;
				}
			});

			
			Statement stmt = getMonConnection().createStatement();
			ResultSet rs = stmt.executeQuery(sql);
			while (rs.next())
			{
				mainSampleTime   = utcSampleTime ? rs.getTimestamp(1, Calendar.getInstance(TimeZone.getTimeZone("UTC"))) : rs.getTimestamp(1);
				aseServerName    = rs.getString(2);
				aseHostname      = rs.getString(3);
				counterClearTime = rs.getTimestamp(4);
			}
			rs.close();
		//	stmt.close();

			_savedAseServerName = aseServerName;
			_savedAseHostName   = aseHostname;

			
			// CHECK IF ASE is in SHUTDOWN mode...
			boolean aseInShutdown = false;
			SQLWarning w = stmt.getWarnings();
			while(w != null)
			{
				// Msg=6002: A SHUTDOWN command is already in progress. Please log off.
				if (w.getErrorCode() == 6002)
				{
					aseInShutdown = true;
					break;
				}
				
				w = w.getNextWarning();
			}
			if (aseInShutdown)
			{
				if (hasGui())
				{
					String msgShort = "ASE in SHUTDOWN mode...";
					String msgLong  = "The ASE Server is waiting for a SHUTDOWN, data collection is put on hold...";

					_logger.info(msgLong);
					MainFrame.getInstance().setStatus(MainFrame.ST_STATUS_FIELD, msgLong);
//					SummaryPanel.getInstance().setWatermarkText(msgShort);
					CounterController.getSummaryPanel().setWatermarkText(msgShort);
				}

				for (CountersModel cm : getCmList())
				{
					if (cm == null)
						continue;

					cm.setState(CountersModel.State.SRV_IN_SHUTDOWN);
				}

//				continue; // goto: while (_running)
				return null;
			}
			stmt.close();
		}
		catch (SQLException sqlex)
		{
			// Connection is already closed.
			if ( "JZ0C0".equals(sqlex.getSQLState()) )
			{
				boolean forceConnectionCheck = true;
				boolean closeConnOnFailure   = true;
				if ( ! isMonConnected(forceConnectionCheck, closeConnOnFailure) )
				{
					_logger.info("Problems getting basic status info in 'Counter get loop'. SQL State 'JZ0C0', which means 'Connection is already closed'. So lets start from the top." );
//					continue; // goto: while (_running)
					return null;
				}
			}
			
			mainSampleTime   = new Timestamp(System.currentTimeMillis());
			aseServerName    = _savedAseServerName;
			aseHostname      = _savedAseHostName;
			counterClearTime = new Timestamp(0);

			if (StringUtil.isNullOrBlank(aseServerName)) aseServerName = "unknown";
			if (StringUtil.isNullOrBlank(aseHostname))   aseHostname   = "unknown";
			
			_logger.warn("Problems getting basic status info in 'Counter get loop', reverting back to 'static/saved values' (mainSampleTime='" + mainSampleTime + "', aseServerName='" + aseServerName + "', aseHostname='" + aseHostname + "', counterClearTime='" + counterClearTime + "'). SQL '" + sql + "', Caught: " + sqlex.toString() );
		}
		finally
		{
			((TdsConnection)getMonConnection()).restoreSybMessageHandler();			
		}
		
		return new HeaderInfo(mainSampleTime, aseServerName, aseHostname, counterClearTime);
	}


	@Override
	public void checkServerSpecifics()
	{
		//----------------------
		// In some versions we need to check if the transaction log is full to some reasons
		// If it is full it will be truncated.
		//----------------------
		checkForFullTransLogInMaster(getMonConnection());
	}



	/**
	 *
	 * In some versions we need to do some checks before we refresh the counters
	 * <ul>
	 * <li> 15.5, 15.0.3 ESD#1, 15.0.3.ESD#2, 15.0.3.ESD#3<br>
	 *   if: sp_configure 'capture missing statistics' is true, then the sysstatistics table in
	 *       the master database will be updated on mon* tables, so the transaction log might get full<br>
	 *   <br>
	 *   CR# 581760:<br>
	 *   "capture missing statistics" will capture statistics for MDA Tables<br>
	 *   http://www-dse/cgi-bin/websql/websql.dir/QTS/bugsheet.hts?GO=GO&bugid=581760<br>
	 * </li>
	 * </ul>
	 * 
	 * @param conn a Connection to the database
	 */
	public void checkForFullTransLogInMaster(Connection conn)
	{
		if (conn == null)
			return;

		//----------------------
		// In some versions we need to do some checks before we refresh the counters
		// - 15.0.3 ESD#1, 15.0.3.ESD#2, 15.0.3.ESD#3 (fix is estimated for the 'bharani' release)
		//   if: sp_configure 'capture missing statistics' is true, then the sysstatistics table in
		//       the master database will be updated on mon* tables, so the transaction log might get full
		// CR# 581760
		// "capture missing statistics" will capture statistics for MDA Tables
		// http://www-dse/cgi-bin/websql/websql.dir/QTS/bugsheet.hts?GO=GO&bugid=581760
		//
		// Change the version check when the bug is fixed. In 16.0 it's not fixed.
		//----------------------
		try
		{
			long srvVersion = 0;
			if (MonTablesDictionaryManager.hasInstance())
				srvVersion = MonTablesDictionaryManager.getInstance().getDbmsExecutableVersionNum();

			if ( srvVersion >= Ver.ver(15,0,3,1) && srvVersion < Ver.ver(17,0) )
			{
				if (_config_captureMissingStatistics || _config_enableMetricsCapture)
				{
					_logger.debug("Checking for full transaction log in the master database.");
	
//					String sql = "select 'isLoggFull' = lct_admin('logfull', db_id('master'))," +
//					             "       'spaceLeft'  = lct_admin('logsegment_freepages', db_id('master')) " +      // Describes the free space available for a database
//					             "                    - lct_admin('reserve', 0) " +                                 // Returns the current last-chance threshold of the transaction log in the database from which the command was issued
//					             "                    - lct_admin('reserved_for_rollbacks', db_id('master'), 0) " + // Determines the number of pages reserved for rollbacks in the master database
//					             "                    - @@thresh_hysteresis";                                       // Take away hysteresis
					String sql = "select 'isLoggFull' = lct_admin('logfull', db_id('master'))," +
					             "       'spaceLeft'  = CASE WHEN lct_admin('logfull', db_id('master')) >= 1 " +
					             "                           THEN 0 " +
					             "                           ELSE   lct_admin('logsegment_freepages', db_id('master')) " +      // Describes the free space available for a database
					             "                                - lct_admin('reserve', 0) " +                                 // Returns the current last-chance threshold of the transaction log in the database from which the command was issued
					             "                                - lct_admin('reserved_for_rollbacks', db_id('master'), 0) " + // Determines the number of pages reserved for rollbacks in the master database
					             "                                - @@thresh_hysteresis" +                                      // Take away hysteresis
					             "                      END";
	
					int isLogFull = 0;
					int spaceLeft = 0;
	
					Statement stmt = conn.createStatement();
					ResultSet rs = stmt.executeQuery(sql);
					while (rs.next())
					{
						isLogFull   = rs.getInt(1);
						spaceLeft   = rs.getInt(2);
					}
					rs.close();
					stmt.close();
	
					_logger.debug("Checking for full transaction log in the master database. Results: isLogFull='" + isLogFull + "', spaceLeft='" + spaceLeft + "'.");
	
					if (isLogFull > 0  ||  spaceLeft <= 50) // 50 pages, is 100K in a 2K ASE (well int's NOT MB at least)
					{
						_logger.warn("Truncating the transaction log in the master database. Issuing SQL 'dump tran master with truncate_only'. isLogFull='" + isLogFull + "', spaceLeftInPages='" + spaceLeft + "'.");
						stmt = conn.createStatement();
						stmt.execute("dump tran master with truncate_only");
						stmt.close();
						
						if (DbxTune.hasGui())
						{
							String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date());

							JOptionPane optionPane = new JOptionPane(
									"<html>" +
									"Transaction log in the master database has been <b>truncated</b>. <br>" +
									"<br>" +
									"Space left in the master database transaction log was: spaceLeftInPages='" + spaceLeft + "'.<br>" +
									"If the transaction log in the master database becomes full, the system <i>could</i> <b>halt</b>...<br>" +
									"<br>" +
									"SQL Issued: <code>dump tran master with truncate_only</code><br>" +
									"</html>",
									JOptionPane.INFORMATION_MESSAGE);
							JDialog dialog = optionPane.createDialog(MainFrame.getInstance(), "ASE master transaction log was truncated @ " + dateStr);
							dialog.setModal(false);
							dialog.setVisible(true);
						}
					}
				}
			}
		}
		catch (SQLException e)
		{
			_logger.warn("When checking for a full transaction log in master, we got problem, but skipping this problem and continuing.", e);
		}
	}


	@Override
	public String getServerTimeCmd()
	{
		return "select getdate() \n";
	}

	@Override
	protected String getIsClosedSql()
	{
		return "select 'AseTune-check:isClosed(conn)'";
	}

	@Override
	public ITableTooltip createCmToolTipSupplier(CountersModel cm)
	{
		return new ToolTipSupplierAse(cm);
	}



	//==================================================================
	// BEGIN: Extract "things" on "Recording Database Rollover"
	//==================================================================
	@Override
	public void doLastRecordingActionBeforeDatabaseRollover(DbxConnection pcsConn)
	{
		// Store for on-demand extraction
		_lastPcsConn = pcsConn;

		String srvName = getMonConnection().getDbmsServerNameNoThrow();

		// Backup History Extraction
		backupHistoryExtractor(pcsConn, srvName);
	}

	//------------------------------------------------------------------
	// On-demand extraction: ICounterController overrides
	//------------------------------------------------------------------

	private static final Set<ExtractionType> _SUPPORTED_EXTRACTIONS =
			Collections.unmodifiableSet(EnumSet.of(ExtractionType.BACKUP_HISTORY));

	private volatile DbxConnection _lastPcsConn  = null;
	private final AtomicBoolean    _bhRunning     = new AtomicBoolean(false);
	private volatile Instant       _bhLastRun     = null;
	private volatile String        _bhLastStatus  = "never";

	@Override
	public Set<ExtractionType> getSupportedExtractionTypes()
	{
		return _SUPPORTED_EXTRACTIONS;
	}

	@Override
	public void triggerExtractionOf(ExtractionType type)
	{
		if (type != ExtractionType.BACKUP_HISTORY)
			throw new UnsupportedOperationException(
					"Extraction type " + type + " is not supported by CounterControllerAse");

		if (!_bhRunning.compareAndSet(false, true))
			throw new IllegalStateException(
					"BACKUP_HISTORY extraction is already in progress for server "
					+ getMonConnection().getDbmsServerNameNoThrow());

		DbxConnection pcsConn = _lastPcsConn;
		if (pcsConn == null && PersistentCounterHandler.hasInstance())
		{
			PersistWriterJdbc writer = PersistentCounterHandler.getInstance().getPersistWriterJdbc();
			if (writer != null)
				pcsConn = writer.getStorageConnection();
		}
		if (pcsConn == null)
		{
			_bhRunning.set(false);
			throw new IllegalStateException(
					"No PCS storage connection available for on-demand BACKUP_HISTORY extraction.");
		}

		final DbxConnection finalPcsConn = pcsConn;
		final String        srvName      = getMonConnection().getDbmsServerNameNoThrow();

		Thread t = new Thread(() ->
		{
			_bhLastStatus = "running";
			try
			{
				_logger.info("On-demand extraction started: type=BACKUP_HISTORY, server={}", srvName);
				backupHistoryExtractor(finalPcsConn, srvName);
				_bhLastRun    = Instant.now();
				_bhLastStatus = "ok";
				_logger.info("On-demand extraction completed: type=BACKUP_HISTORY, server={}", srvName);
			}
			catch (Exception ex)
			{
				_bhLastStatus = "error: " + ex.getMessage();
				_logger.warn("On-demand BACKUP_HISTORY extraction failed for server " + srvName, ex);
			}
			finally
			{
				_bhRunning.set(false);
			}
		}, "OnDemand-BACKUP_HISTORY-" + srvName);
		t.setDaemon(true);
		t.start();
	}

	@Override
	public Map<String, Object> getExtractionStatus(ExtractionType type)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		if (type == ExtractionType.BACKUP_HISTORY)
		{
			m.put("running",    _bhRunning.get());
			m.put("lastRun",    _bhLastRun != null ? _bhLastRun.toString() : null);
			m.put("lastStatus", _bhLastStatus);
		}
		else
		{
			m.put("running",    false);
			m.put("lastRun",    null);
			m.put("lastStatus", "not-supported");
		}
		return m;
	}

	//------------------------------------------------------------------
	// Backup History - Extractor
	//------------------------------------------------------------------
	private void backupHistoryExtractor(DbxConnection pcsConn, String srvName)
	{
		int daysToCopy = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_onPcsDatabaseRollover_captureBackupHistory_daysToCopy, DEFAULT_onPcsDatabaseRollover_captureBackupHistory_daysToCopy);
		
		// Check if Capture Query Store is DISABLED 
		boolean doCapture = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_onPcsDatabaseRollover_captureBackupHistory, DEFAULT_onPcsDatabaseRollover_captureBackupHistory);
		if ( ! doCapture)
		{
			_logger.info("On PCS Database Rollover: Skipping 'Capture Backup History', due to Configuration '" + PROPKEY_onPcsDatabaseRollover_captureBackupHistory + "' is set to FALSE.");
			return;
		}
		
		// Open a new connection to the monitored server
		ConnectionProp connProp = getMonConnection().getConnPropOrDefault();
		DbxConnection conn = null;
		try
		{
			_logger.info("On PCS Database Rollover: Creating a new connection to server '" + srvName + "' for extracting 'Backup History' information.");
			conn = DbxConnection.connect(null, connProp);
		}
		catch (Exception ex)
		{
			_logger.error("On PCS Database Rollover: Failed to establish a new connection to server '" + srvName + "'. SKIPPING 'Backup History' extraction.", ex);
			return;
		}

		// Check this is enabled at ASE -- sp_configure 'enable dump history' 
		if (true)
		{
			String sql = ""
					+ "SELECT dumpHistoryIsEnabled = value \n"
					+ "FROM master.dbo.syscurconfigs \n"
					+ "WHERE config = (SELECT config \n"
					+ "                FROM master.dbo.sysconfigures \n"
					+ "                WHERE name = 'enable dump history' \n"
					+ "               )"
					;
			int dumpHistoryIsEnabled = 0;
			try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
			{
				while (rs.next())
					dumpHistoryIsEnabled = rs.getInt(1);
			}
			catch (SQLException ex)
			{
				_logger.error("On PCS Database Rollover: Problems when selecting from 'master.dbo.sysdumphist' on '" + srvName + "'. SKIPPING 'Backup History' extraction.", ex);
				return;
			}
			if (dumpHistoryIsEnabled != 1)
			{
				_logger.error("On PCS Database Rollover: Configuration 'enable dump history' is NOT ENABLED on '" + srvName + "'. "
						+ "ACTION: Enable it using |sp_configure 'enable dump history', 1| and create table sysdumphist using |exec sp_dump_history create_table, @name='master.dbo.sysdumphist'|. "
						+ "SKIPPING 'Backup History' extraction.");
				return;
			}
		}

		// Check if we can do select on 'master.dbo.sysdumphist'... 
		if (true)
		{
			String sql = ""
					+ "SELECT 1 \n"
					+ "FROM master.dbo.sysdumphist \n"
					+ "WHERE 1 = 2";

			try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
			{
				while (rs.next())
					; // do not read data... we just want to check for errors
			}
			catch (SQLException ex)
			{
				_logger.error("On PCS Database Rollover: Problems when selecting from 'master.dbo.sysdumphist' on '" + srvName + "'. "
						+ "ACTION: Create table sysdumphist using |exec sp_dump_history create_table, @name='master.dbo.sysdumphist'|. "
						+ "SKIPPING 'Backup History' extraction.", ex);
				return;
			}
		}

		
		// EXTRACT
		_logger.info("On PCS Database Rollover: Extracting 'Backup History' information On server '" + srvName + "'.");
		try
		{
			AseBackupHistoryExtractor extractor = new AseBackupHistoryExtractor(daysToCopy, conn, pcsConn);
			extractor.transfer();
		}
		catch (Exception ex)
		{
			_logger.error("On PCS Database Rollover: Problems extracting 'Backup History' information from server '" + srvName + "'.", ex);
		}
		
		// Close
		if (conn != null)
		{
			_logger.info("On PCS Database Rollover: Backup History Extractor - Closing connection to server '" + srvName + "'..");
			conn.closeNoThrow();
		}
	}




	//==================================================================
	// BEGIN: NO-GUI methods
	//==================================================================
	@Override
	public DbxConnection noGuiConnect(String dbmsUsername, String dbmsPassword, String dbmsServer, String dbmsHostPortStr, String jdbcUrlOptions) throws SQLException, Exception
	{
		// get a connection
		try
		{
			// FIXME: this doesn't work for OTHER DBMS than Sybase...
			AseConnectionFactory.setUser(dbmsUsername); // Set this just for SendConnectInfo uses it
			AseConnectionFactory.setHostPort(dbmsHostPortStr);

			Properties props = new Properties();
			props.putAll(StringUtil.parseCommaStrToMap(jdbcUrlOptions, "=", ";"));
			
			// ENCRYPT_PASSWORD=true
			if ( ! props.containsKey("ENCRYPT_PASSWORD") )
			{
				props.setProperty("ENCRYPT_PASSWORD", "true");
				_logger.info("Adding jConnect JDBC connection property 'ENCRYPT_PASSWORD=true'");
			}
			
			Connection jdbcConn = AseConnectionFactory.getConnection(dbmsHostPortStr, null, dbmsUsername, dbmsPassword, Version.getAppName() + "-nogui", Version.getVersionStr(), null, props, null);
			DbxConnection conn = DbxConnection.createDbxConnection(jdbcConn);

			// set the connection props so it can be reused...
			// FIXME: This is very ASE Specific right now... it needs to be more generic for DbxTune (sqlServerTune, oracleTune, etc)
			ConnectionProp cp = new ConnectionProp();
			cp.setLoginTimeout ( 20 );
			cp.setDriverClass  ( AseConnectionFactory.getDriver() );
			cp.setUrl          ( AseConnectionFactory.getUrlTemplateBase() + AseConnectionFactory.getHostPortStr() );
//			cp.setUrlOptions   ( jdbcUrlOptions );
			cp.setUrlOptions   ( props );
			cp.setUsername     ( dbmsUsername );
			cp.setPassword     ( dbmsPassword );
			cp.setAppName      ( Version.getAppName() );
			cp.setAppVersion   ( Version.getVersionStr() );
//			cp.setHostPort     ( hosts, ports );
//			cp.setSshTunnelInfo( sshTunnelInfo );

			DbxConnection.setDefaultConnProp(cp);
			
			// ASE: 
			// XML Plan Cache... maybe it's not the perfect place to initialize this...
			ExecPlanCache.setInstance( new ExecPlanCacheAse( new ConnectionProvider()
			{
				@Override
				public DbxConnection getNewConnection(String appname)
				{
					try 
					{
						return DbxConnection.connect(null, appname);
					} 
					catch(Exception e) 
					{
						_logger.error("Problems getting a new connection. Caught: " + e, e);
						return null;
					}
				}
				
				@Override
				public DbxConnection getConnection()
				{
//					return getCounterController().getMonConnection();
					return getMonConnection();
				}
			}) );

			
			// CHECK the connection for proper configuration.
			// If failure, go and FIX
			// FIXME: implement the below "set minimal logging options"
			if ( ! AseConnectionUtils.checkForMonitorOptions(conn, dbmsUsername, false, null) )
			{
				AseConnectionUtils.setBasicAseConfigForMonitoring(conn);
			}

			// CHECK the connection for proper configuration.
			// The fix did not work, so lets get out of here
			if ( ! AseConnectionUtils.checkForMonitorOptions(conn, dbmsUsername, false, null) )
			{
				_logger.error("Problems when checking the ASE Server for 'proper monitoring configuration'.");

				// Disconnect, and get out of here...
				conn.closeNoThrow();
				
				// Have we managed to connect previously or not
				if (getMonConnection() == null)
				{
					// STOP: throw Exception() will case use to "stop/exit"
					// OR: If we know that we have connected earlier, and has pass this check... we might just want to retry... 
					//     The failure might be to insufficient resources (or whatever) on the Server side!  
					throw new Exception("Problems when checking the ASE Server for 'proper monitoring configuration'.");
				}
				else
				{
					// If we have previously been connected...
					// Then throw SQLException, which will be retried later on
					// DBMS Server may be in a strange state, where it couldn't handle the statements in: AseConnectionUtils.checkForMonitorOptions()
					throw new SQLException("Problems when checking the ASE Server for 'proper monitoring configuration'.");
				}
			}

			// Finally return the connection
			return conn;
		}
		catch (SQLException e)
		{
			String msg = AseConnectionUtils.getMessageFromSQLException(e, false); 
			_logger.error("Problems when connecting to a ASE Server. " + msg);

			// JZ00L: Login failed
			if (e.getSQLState().equals("JZ00L"))
			{
				_logger.error("Faulty PASSWORD when connecting to the server '" + dbmsServer + "' at '" + dbmsHostPortStr + "', with user '" + dbmsUsername + "', I cant recover from this... exiting...");

				// STOP: throw Exception() will case use to "stop/exit"
				throw new Exception("Faulty PASSWORD when connecting to the server '" + dbmsServer + "' at '" + dbmsHostPortStr + "', with user '" + dbmsUsername + "', I cant recover from this... exiting...");
			}
			
			_logger.info("Connection failed, right now... A new connection attempt will done soon...");
			throw e;
		}
		catch (Exception e)
		{
			_logger.error("Problems when connecting to a ASE Server. Caught: " + e);

			// STOP: throw Exception() will case use to "stop/exit"
			throw new Exception("Problems when connecting to a ASE Server. Caught: " + e, e);
		}
//		// we should never get here
//		throw new Exception("We should never get here...");
	}

	@Override
	public void noGuiConnectErrorHandler(SQLException ex, String dbmsUsername, String dbmsPassword, String dbmsServer, String dbmsHostPortStr, String jdbcUrlOptions) 
	throws Exception
	{
		// Error checking for "invalid password" or other "unrecoverable errors"
		if ("JZ00L".equals(ex.getSQLState()))
		{
			throw new Exception("The error message suggest that the wrong USER '" + dbmsUsername + "' or PASSWORD '" + dbmsPassword + "' to DBMS server '" + dbmsServer + "' was entered. This is a non-recovarable error. DBMS Error Message='" + ex.getMessage() + "'.", ex);
		}
	}
	//==================================================================
	// END: NO-GUI methods
	//==================================================================

}

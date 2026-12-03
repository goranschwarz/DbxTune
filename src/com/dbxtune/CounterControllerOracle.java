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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.oracle.CmArchiveDest;
import com.dbxtune.cm.oracle.CmBufferPool;
import com.dbxtune.cm.oracle.CmDataFiles;
import com.dbxtune.cm.oracle.CmDataGuard;
import com.dbxtune.cm.oracle.CmDeadlocks;
import com.dbxtune.cm.oracle.CmIndexUsage;
import com.dbxtune.cm.oracle.CmInvalidObjects;
import com.dbxtune.cm.oracle.CmLatch;
import com.dbxtune.cm.oracle.CmLibraryCache;
import com.dbxtune.cm.oracle.CmMemoryAdvice;
import com.dbxtune.cm.oracle.CmResourceManager;
import com.dbxtune.cm.oracle.CmServiceStats;
import com.dbxtune.cm.oracle.CmPdbs;
import com.dbxtune.cm.oracle.CmUserAccounts;
import com.dbxtune.cm.oracle.CmPgaStat;
import com.dbxtune.cm.oracle.CmSgaStat;
import com.dbxtune.cm.oracle.CmSysMetric;
import com.dbxtune.cm.oracle.CmErrorLog;
import com.dbxtune.cm.oracle.CmExecutionTime;
import com.dbxtune.cm.oracle.CmIoStatFile;
import com.dbxtune.cm.oracle.CmIoStatFunction;
import com.dbxtune.cm.oracle.CmActiveStatements;
import com.dbxtune.cm.oracle.CmLocks;
import com.dbxtune.cm.oracle.CmLongOps;
import com.dbxtune.cm.oracle.CmRecoveryArea;
import com.dbxtune.cm.oracle.CmRedoLog;
import com.dbxtune.cm.oracle.CmResourceLimit;
import com.dbxtune.cm.oracle.CmRmanBackup;
import com.dbxtune.cm.oracle.CmOpenCursors;
import com.dbxtune.cm.oracle.CmRestorePoints;
import com.dbxtune.cm.oracle.CmSchedulerJobs;
import com.dbxtune.cm.oracle.CmSegmentSize;
import com.dbxtune.cm.oracle.CmSegmentStats;
import com.dbxtune.cm.oracle.CmSessions;
import com.dbxtune.cm.oracle.CmChattyStatements;
import com.dbxtune.cm.oracle.CmSqlStats;
import com.dbxtune.cm.oracle.CmSummary;
import com.dbxtune.cm.oracle.CmSysStat;
import com.dbxtune.cm.oracle.CmSystemEvent;
import com.dbxtune.cm.oracle.CmTablespaces;
import com.dbxtune.cm.oracle.CmTempSegUsage;
import com.dbxtune.cm.oracle.CmUndoStat;
import com.dbxtune.cm.oracle.OracleCmUtils;
import com.dbxtune.cm.os.CmOsDiskSpace;
import com.dbxtune.cm.os.CmOsIostat;
import com.dbxtune.cm.os.CmOsMeminfo;
import com.dbxtune.cm.os.CmOsMpstat;
import com.dbxtune.cm.os.CmOsNwInfo;
import com.dbxtune.cm.os.CmOsPs;
import com.dbxtune.cm.os.CmOsUptime;
import com.dbxtune.cm.os.CmOsVmstat;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.pcs.OracleJobSchedulerExtractor;
import com.dbxtune.pcs.PersistContainer;
import com.dbxtune.pcs.PersistContainer.HeaderInfo;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.AseConnectionUtils;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.Ver;
import com.dbxtune.utils.propdoc.PropDoc;


public class CounterControllerOracle 
extends CounterControllerAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final int	   NUMBER_OF_PERFORMANCE_COUNTERS	= 54 + 10 + 20; 

	/**
	 * The default constructor
	 * @param hasGui should we create a GUI or NoGUI collection thread
	 */
	public CounterControllerOracle(boolean hasGui)
	{
		super(hasGui);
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

		CmSummary           .create(counterController, guiController);

		// Server
		CmSessions          .create(counterController, guiController);
		CmSystemEvent       .create(counterController, guiController);
		CmSysStat           .create(counterController, guiController);
		CmExecutionTime     .create(counterController, guiController);
		CmSysMetric         .create(counterController, guiController);
		CmResourceLimit     .create(counterController, guiController);
		CmRmanBackup        .create(counterController, guiController);
		CmErrorLog          .create(counterController, guiController);
		CmDeadlocks         .create(counterController, guiController);
		CmUserAccounts      .create(counterController, guiController);
		CmPdbs              .create(counterController, guiController);
		CmSchedulerJobs     .create(counterController, guiController);
		CmOpenCursors       .create(counterController, guiController);
		CmServiceStats      .create(counterController, guiController);
		CmResourceManager   .create(counterController, guiController);
		CmLatch             .create(counterController, guiController);
		CmDataGuard         .create(counterController, guiController);

		// Object/Access
		CmActiveStatements  .create(counterController, guiController);
		CmSqlStats          .create(counterController, guiController);
		CmChattyStatements  .create(counterController, guiController);
		CmLocks             .create(counterController, guiController);
		CmLongOps           .create(counterController, guiController);
		CmInvalidObjects    .create(counterController, guiController);
		CmSegmentStats      .create(counterController, guiController);
		CmIndexUsage        .create(counterController, guiController);

		// Cache
		CmSgaStat           .create(counterController, guiController);
		CmPgaStat           .create(counterController, guiController);
		CmBufferPool        .create(counterController, guiController);
		CmLibraryCache      .create(counterController, guiController);
		CmMemoryAdvice      .create(counterController, guiController);

		// Disk
		CmTablespaces       .create(counterController, guiController);
		CmSegmentSize       .create(counterController, guiController);
		CmDataFiles         .create(counterController, guiController);
		CmRestorePoints     .create(counterController, guiController);
		CmRecoveryArea      .create(counterController, guiController);
		CmArchiveDest       .create(counterController, guiController);
		CmRedoLog           .create(counterController, guiController);
		CmUndoStat          .create(counterController, guiController);
		CmTempSegUsage      .create(counterController, guiController);
		CmIoStatFunction    .create(counterController, guiController);
		CmIoStatFile        .create(counterController, guiController);



//		CmAdminWhoSqm       .create(counterController, guiController);
//		CmAdminWhoSqt       .create(counterController, guiController);
//		CmAdminWhoDist      .create(counterController, guiController);
//		CmAdminWhoDsi       .create(counterController, guiController);
//		CmAdminWhoRsi       .create(counterController, guiController);
//		CmAdminStats        .create(counterController, guiController);
//		CmAdminStatsRepAgent.create(counterController, guiController);
//		CmAdminStatsSqm     .create(counterController, guiController);
//		CmAdminStatsSqmr    .create(counterController, guiController);
//		CmAdminStatsSqt     .create(counterController, guiController);
//		CmAdminStatsDist    .create(counterController, guiController);
//		CmAdminStatsDsi     .create(counterController, guiController);
//		CmAdminStatsDsiExec .create(counterController, guiController);
//		CmAdminStatsDsiHq   .create(counterController, guiController);
//		CmAdminStatsAobj    .create(counterController, guiController);
//		CmAdminStatsSts     .create(counterController, guiController);
//		CmAdminStatsCm      .create(counterController, guiController);
//		CmAdminStatsServ    .create(counterController, guiController);
//		CmAdminStatsRsh     .create(counterController, guiController);
//		CmAdminStatsSync    .create(counterController, guiController);
//		CmAdminStatsSyncEle .create(counterController, guiController);
//		CmAdminStatsRsi     .create(counterController, guiController);
//		CmAdminStatsRsiUser .create(counterController, guiController);
//
//		CmAdminDiskSpace    .create(counterController, guiController);
//		CmAdminStatsBacklog .create(counterController, guiController);
//		CmDbQueueSizeInRssd .create(counterController, guiController);

		// OS HOST Monitoring
		CmOsIostat          .create(counterController, guiController);
		CmOsVmstat          .create(counterController, guiController);
		CmOsMpstat          .create(counterController, guiController);
		CmOsUptime          .create(counterController, guiController);
		CmOsMeminfo         .create(counterController, guiController);
		CmOsNwInfo          .create(counterController, guiController);
		CmOsDiskSpace       .create(counterController, guiController);
		CmOsPs              .create(counterController, guiController);

		// USER DEFINED COUNTERS
		createUserDefinedCounterModels(counterController, guiController);
		createUserDefinedCounterModelHostMonitors(counterController, guiController);

		// done
		setCountersIsCreated(true);
	}

	/**
	 * When we have a database connection, lets do some extra init this
	 * so all the CountersModel can decide what SQL to use. <br>
	 * SQL statement usually depends on what ASE Server version we monitor.
	 * 
	 * @param conn
	 * @param hasGui              is this initialized with a GUI?
	 * @param srvVersion          what is the Servers Executable version
	 * @param isClusterEnabled    is it a cluster ASE
	 * @param monTablesVersion    what version of the MDA tables should we use
	 */
	@Override
//	public void initCounters(Connection conn, boolean hasGui, long srvVersion, boolean isClusterEnabled, long monTablesVersion)
//	throws Exception
	public void initCounters(DbxConnection conn, boolean hasGui, long srvVersion, boolean isClusterEnabled, long monTablesVersion)
	throws Exception
	{
//System.out.println(">>>>>>>>>> initCounters(): hasGui="+hasGui+", srvVersion="+srvVersion+", isClusterEnabled="+isClusterEnabled+", monTablesVersion="+monTablesVersion+".");
		if (isInitialized())
			return;

		if ( ! AseConnectionUtils.isConnectionOk(conn, hasGui, null))
			throw new Exception("Trying to initialize the counters with a connection this seems to be broken.");

			
		if (! isCountersCreated())
			createCounters(hasGui);

		// Get active SQL Server Roles/Permissions
		List<String> activeServerPermissionList = conn.getActiveServerRolesOrPermissions();

		// What can this login read in the Data Dictionary and the V$ views
		//  - SELECT_CATALOG_ROLE   is a ROLE      (visible in SESSION_ROLES)
		//  - SELECT ANY DICTIONARY is a PRIVILEGE (visible in SESSION_PRIVS)
		// Any of them is enough, the CM's only reads documented V$, DBA_ and CDB_ views
		boolean hasSelectCatalogRole   = activeServerPermissionList != null && activeServerPermissionList.contains("SELECT_CATALOG_ROLE");
		boolean hasSelectAnyDictionary = false;
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery("select count(*) from SESSION_PRIVS where PRIVILEGE = 'SELECT ANY DICTIONARY'"))
		{
			while (rs.next())
				hasSelectAnyDictionary = rs.getInt(1) > 0;
		}
		catch (SQLException ex)
		{
			_logger.warn("Problems checking SESSION_PRIVS for 'SELECT ANY DICTIONARY'. Caught: " + ex);
		}

		if (hasSelectCatalogRole || hasSelectAnyDictionary)
			_logger.info("The Oracle login has: SELECT_CATALOG_ROLE=" + hasSelectCatalogRole + ", SELECT ANY DICTIONARY=" + hasSelectAnyDictionary + ".");
		else
			_logger.warn("The Oracle login has neither 'SELECT_CATALOG_ROLE' nor 'SELECT ANY DICTIONARY'. CM's that can't read their views will be DISABLED. Fix: GRANT SELECT_CATALOG_ROLE TO <user>;");

		// ORACLE LICENSE: say (in the log, at every connect) if we may use what needs an extra license from Oracle. See OracleCmUtils.getManagementPackFor()
		String licensedPacks = Configuration.getCombinedConfiguration().getProperty(OracleCmUtils.PROPKEY_licensedManagementPacks, OracleCmUtils.DEFAULT_licensedManagementPacks).trim().toUpperCase();
		if ( ! licensedPacks.equals("NONE") && ! licensedPacks.equals("DIAGNOSTIC") && ! licensedPacks.equals("DIAGNOSTIC+TUNING") )
			_logger.warn("The property '" + OracleCmUtils.PROPKEY_licensedManagementPacks + "' is '" + licensedPacks + "', which is not one of: NONE, DIAGNOSTIC, DIAGNOSTIC+TUNING. It is read as NONE.");

		for (String pack : new String[] { OracleCmUtils.PACK_DIAGNOSTIC, OracleCmUtils.PACK_TUNING })
		{
			String reason = OracleCmUtils.getManagementPackNotAllowedReason(conn, pack);
			if (reason == null)
				_logger.info("Oracle " + pack + " (needs an extra license from Oracle): ALLOWED, by the property '" + OracleCmUtils.PROPKEY_licensedManagementPacks + "=" + licensedPacks + "' and the database parameter 'control_management_pack_access'.");
			else
				_logger.info("Oracle " + pack + " (needs an extra license from Oracle): NOT used. " + reason);
		}


		_logger.info("Initializing all CM objects, using Oracle version number " + srvVersion + ". (" + Ver.versionNumToStr(srvVersion) + ")");

		// initialize all the CM's
		for (CountersModel cm : getCmList())
		{
			_logger.debug("Initializing CM named '" + cm.getName() + "', display name '" + cm.getDisplayName() + "', using Oracle version number " + srvVersion + ".");

			// set the version
			cm.setServerVersion(monTablesVersion);
			cm.setClusterEnabled(isClusterEnabled);

			// set the active roles, so it can be used in initSql()
//			cm.setActiveRoles(_activeRoleList);
			// set the active roles, so it can be used in initSql()
			cm.setActiveServerRolesOrPermissions(activeServerPermissionList);

			// set the ASE Monitor Configuration, so it can be used in initSql() and elsewhere
//			cm.setMonitorConfigs(monitorConfigMap);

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

		setInitialized(true);
	}

	@Override
	public void checkServerSpecifics()
	{
	}

	@Override
	public PersistContainer.HeaderInfo createPcsHeaderInfo()
	{
		// Get session/head info
		String    dbmsServerName   = null;
		String    dbmsHostname     = null;
		Timestamp mainSampleTime   = null;
		Timestamp counterClearTime = new Timestamp(0);

		String sql = "select current_timestamp, sys_context('USERENV','INSTANCE_NAME') as Instance, sys_context('USERENV','SERVER_HOST') as onHost from dual";

		try
		{
			if ( ! isMonConnected(true, true) ) // forceConnectionCheck=true, closeConnOnFailure=true
				return null;
				
			Statement stmt = getMonConnection().createStatement();
			ResultSet rs = stmt.executeQuery(sql);
			while (rs.next())
			{
				mainSampleTime   = rs.getTimestamp(1);
				dbmsServerName   = rs.getString(2);
				dbmsHostname     = rs.getString(3);
//				counterClearTime = rs.getTimestamp(4);
			}
			rs.close();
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
					return null;
				}
			}
			
			_logger.warn("Problems getting basic status info in 'Counter get loop', reverting back to 'static values'. SQL '" + sql + "', Caught: " + sqlex.toString() );
			mainSampleTime   = new Timestamp(System.currentTimeMillis());
			dbmsServerName   = "unknown";
			dbmsHostname     = "unknown";
			counterClearTime = new Timestamp(0);
		}
		
		return new HeaderInfo(mainSampleTime, dbmsServerName, dbmsHostname, counterClearTime);
	}

//	/**
//	 * Should the connection monitoring watchdog be started or not (ony for the GUI client)
//	 */
//	@Override
//	public boolean shouldWeStart_connectionWatchDog()
//	{
//		return false;
//	}
	
	@Override
	public String getServerTimeCmd()
	{
		return "SELECT CURRENT_TIMESTAMP FROM DUAL \n";
	}

	@Override
	protected String getIsClosedSql()
	{
		return "SELECT 'OracleTune-check:isClosed(conn)' FROM DUAL";
	}

	@Override
	public boolean isSqlBatchingSupported()
	{
		return false;
	}

	@Override
	public void setInRefresh(boolean enterRefreshMode)
	{
		try
		{
			DbxConnection dbxConn = getMonConnection();
			
			if (enterRefreshMode)
			{
				// Lets use ONE transaction for every refresh
				if (dbxConn.getAutoCommit() == true)
					dbxConn.setAutoCommit(false);
			}
			else
			{
				// When leaving refresh mode... set AutoCommit to true -- so we don't hold anything while sleeping
				if (dbxConn.getAutoCommit() == false)
					dbxConn.setAutoCommit(true);
			}
		}
		catch(SQLException e)
		{
			_logger.info("Problem when changing the Orcale Connection autocommit mode.");
		}

		super.setInRefresh(enterRefreshMode);
	}

	@Override
	public void noGuiConnectErrorHandler(SQLException ex, String dbmsUsername, String dbmsPassword, String dbmsServer, String dbmsHostPortStr, String jdbcUrlOptions) 
	throws Exception
	{
		// Error checking for "invalid password" or other "unrecoverable errors"
		// ORA-01017: invalid username/password; logon denied
		if (ex.getMessage().contains("ORA-01017"))
		{
			throw new Exception("The error message suggest that the wrong USER '" + dbmsUsername + "' or PASSWORD '" + dbmsPassword + "' to DBMS server '" + dbmsServer + "' was entered. This is a non-recovarable error. DBMS Error Message='" + ex.getMessage() + "'.", ex);
		}
	}



	//==================================================================
	// BEGIN: Extract "things" on "Recording Database Rollover"
	//==================================================================
	@PropDoc(desc = "Before the recording database rolls over: copy the log of the Oracle Scheduler jobs into the recording, for the Daily Summary Report.")
	public static final String  PROPKEY_onPcsDatabaseRollover_captureJobScheduler = "OracleTune.onPcsDatabaseRollover.captureJobScheduler";
	public static final boolean DEFAULT_onPcsDatabaseRollover_captureJobScheduler = true;

	/**
	 * Before the recording database of the day is closed (and the Daily Summary Report is made of it):
	 * copy the log of the Scheduler into it, which is what the report section 'OracleJobScheduler' is made of.
	 */
	@Override
	public void doLastRecordingActionBeforeDatabaseRollover(DbxConnection pcsConn)
	{
		String srvName = getMonConnection().getDbmsServerNameNoThrow();

		Configuration conf = Configuration.getCombinedConfiguration();
		if ( ! conf.getBooleanProperty(PROPKEY_onPcsDatabaseRollover_captureJobScheduler, DEFAULT_onPcsDatabaseRollover_captureJobScheduler) )
		{
			_logger.info("On PCS Database Rollover: Skipping 'Capture Job Scheduler', due to Configuration '" + PROPKEY_onPcsDatabaseRollover_captureJobScheduler + "' is set to FALSE.");
			return;
		}

		// A connection of its own: the collector goes on sampling with its connection meanwhile
		DbxConnection conn = null;
		try
		{
			_logger.info("On PCS Database Rollover: Creating a new connection to server '" + srvName + "' for extracting 'Job Scheduler' information.");
			conn = DbxConnection.connect(null, getMonConnection().getConnPropOrDefault());
		}
		catch (Exception ex)
		{
			_logger.error("On PCS Database Rollover: Failed to establish a new connection to server '" + srvName + "'. SKIPPING 'Job Scheduler' extraction.", ex);
			return;
		}

		try
		{
			int daysToCopy = conf.getIntProperty(OracleJobSchedulerExtractor.PROPKEY_daysToCopy, OracleJobSchedulerExtractor.DEFAULT_daysToCopy);

			OracleJobSchedulerExtractor jse = new OracleJobSchedulerExtractor(daysToCopy, conn, pcsConn);
			jse.transfer();
		}
		catch (Exception ex)
		{
			_logger.error("On PCS Database Rollover: Problems extracting 'Job Scheduler' information from server '" + srvName + "'.", ex);
		}
		finally
		{
			conn.closeNoThrow();
		}
	}
	//==================================================================
	// END: Extract "things" on "Recording Database Rollover"
	//==================================================================
}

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

/**
 * @author <a href="mailto:goran_schwarz@hotmail.com">Goran Schwarz</a>
 */
package com.dbxtune.pcs;

import java.io.File;
import java.lang.invoke.MethodHandles;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.h2.server.TcpServer;
import org.h2.tools.Server;

import com.dbxtune.CounterController;
import com.dbxtune.DbxTune;
import com.dbxtune.ICounterController;
import com.dbxtune.Version;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.internal.AlarmEventMissingH2DbFile;
import com.dbxtune.alarm.writers.AlarmWriterToPcsJdbc;
import com.dbxtune.alarm.writers.AlarmWriterToPcsJdbc.AlarmEventWrapper;
import com.dbxtune.central.pcs.H2WriterStat;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.CountersModelAppend;
import com.dbxtune.config.dbms.DbmsConfigIssue;
import com.dbxtune.config.dbms.DbmsConfigManager;
import com.dbxtune.config.dbms.DbmsConfigTextManager;
import com.dbxtune.config.dbms.IDbmsConfig;
import com.dbxtune.config.dbms.IDbmsConfigText;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionary.MonTableColumnsEntry;
import com.dbxtune.config.dict.MonTablesDictionary.MonTableEntry;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.graph.TrendGraphDataPoint;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.DailySummaryReportFactory;
import com.dbxtune.pcs.report.DsrPriority;
import com.dbxtune.pcs.report.IDailySummaryReport;
import com.dbxtune.pcs.sqlcapture.ISqlCaptureBroker;
import com.dbxtune.pcs.sqlcapture.SqlCaptureDetails;
import com.dbxtune.sql.PreparedStatementCache;
import com.dbxtune.sql.ResultSetMetaDataCached;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.ddl.DbmsDdlUtils;
import com.dbxtune.sql.ddl.model.Table;
import com.dbxtune.sql.ddl.model.TableColumn;
import com.dbxtune.utils.AseConnectionUtils;
import com.dbxtune.utils.AseUrlHelper;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.ConnectionProvider;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.central.pcs.H2CentralDbCopy3.DbType;
import com.dbxtune.central.pcs.H2DbFileUpgrader;
import com.dbxtune.utils.H2FileFormat;
import com.dbxtune.utils.H2FileFormat.OldFormatAction;
import com.dbxtune.utils.H2UrlHelper;
import com.dbxtune.utils.NetUtils;
import com.dbxtune.utils.ShutdownHandler;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.SwingUtils;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.Ver;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;


public class PersistWriterJdbc
    extends PersistWriterBase
{
    /** Log4j logging. */
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	/*---------------------------------------------------
	** DEFINITIONS
	**---------------------------------------------------
	*/
	@PropDoc(tools = "collectors", level = Level.ADVANCED, restartRequired = true, desc = "Start H2's TCP server for the recording database (so other programs can read it while it is recorded).")
	public static final String  PROPKEY_h2TcpStartServer = "h2.tcp.startServer";
	public static final boolean DEFAULT_h2TcpStartServer = true;
	@PropDoc(tools = "collectors", level = Level.ADVANCED, restartRequired = true, desc = "Start H2's web console for the recording database.")
	public static final String  PROPKEY_h2WebStartServer = "h2.web.startServer";
	public static final boolean DEFAULT_h2WebStartServer = true;
	@PropDoc(tools = "collectors", level = Level.ADVANCED, restartRequired = true, desc = "Start H2's PostgreSQL protocol server for the recording database.")
	public static final String  PROPKEY_h2PgStartServer  = "h2.pg.startServer";
	public static final boolean DEFAULT_h2PgStartServer  = true;
	@PropDoc(tools = "collectors", level = Level.ADVANCED, restartRequired = true, desc = "First port tried for H2's TCP server; the next free port is used if it is taken.")
	public static final String  PROPKEY_h2TcpPort = "h2.tcp.port";
	public static final int     DEFAULT_h2TcpPort = 19092;
	@PropDoc(tools = "collectors", level = Level.ADVANCED, restartRequired = true, desc = "First port tried for H2's web console; the next free port is used if it is taken.")
	public static final String  PROPKEY_h2WebPort = "h2.web.port";
	public static final int     DEFAULT_h2WebPort = 18082;
	@PropDoc(tools = "collectors", level = Level.ADVANCED, restartRequired = true, desc = "First port tried for H2's PostgreSQL protocol server; the next free port is used if it is taken.")
	public static final String  PROPKEY_h2PgPort  = "h2.pg.port";
	public static final int     DEFAULT_h2PgPort  = 15435;

	@PropDoc(level = Level.ADVANCED, restartRequired = true, unit = "MB", desc = "H2 database cache size (the `CACHE_SIZE` URL option), for the recording database and DbxCentral's database. Not set (-1) = H2's default. Not used when the JDBC URL already has `CACHE_SIZE`.")
	public static final String  PROPKEY_h2CacheSizeInMb = "dbxtune.h2.cacheSizeInMb";
	public static final int     DEFAULT_h2CacheSizeInMb = -1;
	@PropDoc(level = Level.ADVANCED, restartRequired = true, unit = "ms", desc = "H2 `WRITE_DELAY` URL option (how long a commit may wait before it is written to disk), for the recording database and DbxCentral's database. -1 = do not set it. Not used when the JDBC URL already has `WRITE_DELAY`.")
	public static final String  PROPKEY_h2WriteDelay = "dbxtune.h2.WRITE_DELAY";
	public static final int     DEFAULT_h2WriteDelay = 2_000;
	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Extra H2 URL options, for the recording database and DbxCentral's database. Format: `KEY1=val; KEY2=val`")
	public static final String  PROPKEY_h2UrlExtra = "dbxtune.h2.url.extra";
	public static final String  DEFAULT_h2UrlExtra = null;

	@PropDoc(level = Level.INTERNAL, desc = "Prefix of the recording writer's properties, also used for `PersistWriterJdbc.ase.option.DYNAMIC_PREPARE` and `PersistWriterJdbc.ase.option.ENABLE_BULK_LOAD` (when the recording database is ASE).")
	public static final String PROPKEY_BASE                      = "PersistWriterJdbc.";
	public static final String PROPKEY_PART_jdbcDriver           = "jdbcDriver";
	public static final String PROPKEY_PART_jdbcUrl              = "jdbcUrl";
	public static final String PROPKEY_PART_jdbcUsername         = "jdbcUser";
	public static final String PROPKEY_PART_jdbcPassword         = "jdbcPasswd";
	public static final String PROPKEY_PART_startH2NetworkServer = "startH2NetworkServer";

	@PropDoc(desc = "Recording database: JDBC driver class. Normally `org.h2.Driver` (an H2 database file).")
	public static final String PROPKEY_jdbcDriver                = "PersistWriterJdbc.jdbcDriver";

	@PropDoc(desc = "Recording database: JDBC URL. Variables like `${DBXTUNE_SAVE_DIR}`, `${SERVERNAME}` and `${DATE:format=yyyy-MM-dd;roll=true}` (a new database every day) can be used.")
	public static final String PROPKEY_jdbcUrl                   = "PersistWriterJdbc.jdbcUrl";

	@PropDoc(desc = "Recording database: user name.")
	public static final String PROPKEY_jdbcUsername              = "PersistWriterJdbc.jdbcUser";

	@PropDoc(sensitive = true, desc = "Recording database: password.")
	public static final String PROPKEY_jdbcPassword              = "PersistWriterJdbc.jdbcPasswd";

	@PropDoc(desc = "Start the H2 TCP/web server, so others (for example DbxCentral, or a GUI in offline mode) can read the recording while it is written.")
	public static final String PROPKEY_startH2NetworkServer      = "PersistWriterJdbc.startH2NetworkServer";

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Recording database: reuse (cache) the prepared statements used for the inserts instead of preparing them each time. Set to `true` automatically when the recording database is ASE with DYNAMIC_PREPARE.")
	public static final String PROPKEY_cachePreparedStatements   = "PersistWriterJdbc.cachePreparedStatements";

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Recording database: keep the connection open between samples. `false` = connect and disconnect for every sample.")
	public static final String PROPKEY_jdbcKeepConnOpen          = "PersistWriterJdbc.jdbcKeepConnOpen";

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Recording database (H2): start a new database file when the date (formatted with `PersistWriterJdbc.h2DateParseFormat`) changes. The `roll` modifier of `${DATE}` in the JDBC URL overrides it.")
	public static final String PROPKEY_h2NewDbOnDateChange       = "PersistWriterJdbc.h2NewDbOnDateChange";

	/** Prefix for: action, keepBackup, spaceFactor, spaceMarginMb, jar.format.N */
	@PropDoc(level = Level.ADVANCED, desc = "Prefix for the settings used when an old format H2 recording file is upgraded at start: `keepBackup` (keep the old file), `spaceFactor` and `spaceMarginMb` (free disk space needed for the copy).")
	public static final String PROPKEY_h2OldFormatPrefix         = "PersistWriterJdbc.h2.oldFormat.";

	@PropDoc(level = Level.ADVANCED, desc = "What to do at start when the H2 recording file has a format the current H2 can not read: `COPY_UPGRADE` = copy it into a new file in the current format (the start is delayed while copying), `ERROR` = log what to do and stop the collector.")
	public static final String PROPKEY_h2OldFormatAction         = PROPKEY_h2OldFormatPrefix + "action";
	public static final OldFormatAction DEFAULT_h2OldFormatAction = OldFormatAction.COPY_UPGRADE;
	public static final boolean DEFAULT_h2OldFormatKeepBackup     = false;

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Recording database (H2): date format (Java SimpleDateFormat) used for the date in the database file name, and when to roll over to a new file. The `format` modifier of `${DATE}` in the JDBC URL overrides it.")
	public static final String PROPKEY_h2DateParseFormat         = "PersistWriterJdbc.h2DateParseFormat";

	@PropDoc(level = Level.ADVANCED, desc = "Recording database (H2): when spillover is allowed (`PersistWriterJdbc.h2.allow.spilloverDb`) and more samples than this wait to be saved, a new (spillover) database file is created. At most once an hour.")
	public static final String PROPKEY_h2_queueSizeWarning_createNewDbThreshold = "PersistWriterJdbc.h2.queueSizeWarning.createNewDbThreshold";
	public static final int    DEFAULT_h2_queueSizeWarning_createNewDbThreshold = 40;

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Recording database: save the DDL Storage information on its own connection. `false` = use the main connection of the recording writer.")
	public static final String  PROPKEY_ddlInfoStorage_usePrivateConnection     = "PersistWriterJdbc.ddlInfoStorage.usePrivateConnection";
	public static final boolean DEFAULT_ddlInfoStorage_usePrivateConnection     = true;

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Recording database: save the SQL Capture information on its own connection. `false` = use the main connection of the recording writer.")
	public static final String  PROPKEY_sqlCaptureStorage_usePrivateConnection  = "PersistWriterJdbc.sqlCaptureStorage.usePrivateConnection";
	public static final boolean DEFAULT_sqlCaptureStorage_usePrivateConnection  = true;


	@PropDoc(level = Level.ADVANCED, desc = "Recording database (H2): the SHUTDOWN type used on the old database file at database rollover: `DEFAULT`, `IMMEDIATELY`, `COMPACT` or `DEFRAG`.")
	public static final String  PROPKEY_h2_shutdown_dueToDatabaseRollover_type       = "PersistWriterJdbc.h2.shutdown.dueToDatabaseRollover.type";
	public static final String  DEFAULT_h2_shutdown_dueToDatabaseRollover_type       = H2ShutdownType.DEFRAG.toString();

	@PropDoc(level = Level.ADVANCED, desc = "Recording database (H2): do the shutdown of the old database file (and the Daily Summary Report) at database rollover in a background thread, so the recording to the new file can start at once.")
	public static final String  PROPKEY_h2_shutdown_dueToDatabaseRollover_inBgThread = "PersistWriterJdbc.h2.shutdown.dueToDatabaseRollover.inBgThread";
	public static final boolean DEFAULT_h2_shutdown_dueToDatabaseRollover_inBgThread = true;

	@PropDoc(level = Level.ADVANCED, desc = "Recording database (not H2): create the Daily Summary Report at database rollover in a background thread.")
	public static final String  PROPKEY_dailyReport_dueToDatabaseRollover_inBgThread = "PersistWriterJdbc.dailyReport.dueToDatabaseRollover.inBgThread";
	public static final boolean DEFAULT_dailyReport_dueToDatabaseRollover_inBgThread = true;

	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Recording database (H2): allow a new (spillover) database file to be created when too many samples wait to be saved (see `PersistWriterJdbc.h2.queueSizeWarning.createNewDbThreshold`).")
	public static final String  PROPKEY_h2_allowSpilloverDb              = "PersistWriterJdbc.h2.allow.spilloverDb";
	public static final boolean DEFAULT_h2_allowSpilloverDb              = false;

	@PropDoc(level = Level.INTERNAL, desc = "Test only: simulate a full disk in the recording database. A disk full shutdown is done when the file `DbxTune.pcs.isSevereProblem.simulateDiskFull.deleteme` exists in the Java temp directory.")
	public static final String  PROPKEY_isSevereProblem_simulateDiskFull = "DbxTune.pcs.isSevereProblem.simulateDiskFull.enabled";
	public static final boolean DEFAULT_isSevereProblem_simulateDiskFull = false;
	
	@PropDoc(level = Level.ADVANCED, desc = "Recording database: save the extended description of the alarms as HTML. `false` = plain text.")
	public static final String  PROPKEY_alarms_saveAsHtml                = "PersistWriterJdbc.alarms.saveAsHtml";
	public static final boolean DEFAULT_alarms_saveAsHtml                = true;

	@PropDoc(level = Level.ADVANCED, desc = "Recording database: also save the `END-OF-SCAN` events in the alarm history table.")
	public static final String  PROPKEY_alarms_saveHistory_endOfScan     = "PersistWriterJdbc.alarms.saveHistory.endOfScan";
	public static final boolean DEFAULT_alarms_saveHistory_endOfScan     = false;
	/*---------------------------------------------------
	** class members
	**---------------------------------------------------
	*/

	// Persistent Counter CONNection
	protected DbxConnection _mainConn = null;
	private boolean _keepConnOpen = true;

	protected DbxConnection _ddlStorageConn = null;
	protected DbxConnection _sqlCaptureStorageConn = null;

	protected String _jdbcDriver = "org.h2.Driver";
	protected String _jdbcUrl    = "jdbc:h2:pcdb_yyy";
	protected String _jdbcUser   = "sa";
	protected String _jdbcPasswd = "";

	private   boolean _connStatus_inProgress = false;
	
	private   String _lastUsedUrl = null;
	private   boolean _startH2NetworkServer = false;

	protected String _name       = "PersistWriterJdbc";

	private boolean _cachePreparedStatements = false;
	protected boolean _jdbcDriverInfoHasBeenWritten = false;

	private Server _h2TcpServer = null;
	private Server _h2WebServer = null;
	private Server _h2PgServer  = null;
	private File   _h2ServiceInfoFile = null;

	private boolean _h2NewDbOnDateChange = false;
	private String  _h2LastDateChange    = null;
	private String  _h2DbDateParseFormat = "yyyy-MM-dd";

	private boolean _h2AllowSpilloverDb               = DEFAULT_h2_allowSpilloverDb; // set to FALSE... later on we can REMOVE the SPILL functionality
	private boolean _h2CreateNewSpilloverDbOnNextSave = false;
	private long    _h2NewSpilloverDbCreateTime       = 0;

	//private boolean _h2NewDbOnDateChange = true;
	//private String  _h2DbDateParseFormat = "yyyy-MM-dd_HH.mm";

	private Configuration _config    = null;
	private String        _configStr = null;

	/** just a flag that we are currently persisting, stopService() has to wait for a while */
	private boolean _inSaveSample = false;
	
	/** If the stopService() timed out, or wiatTime <= 0 */
	private boolean _shutdownWithNoWait = false;
	
	/** used is serviceStart/Stop to check if we already has done stop */
	private String _servicesStoppedByThread = null;

//	/** Only valid in startSession() method, and used to check if this is a NEW Database that was created */
//	private boolean _looksLikeNewDatabase = false;
	
	/**
	 * How are the Charts/Graphs stored in the database
	 */
	public enum GraphStorageType
	{
		/** Each data set is stored using two columns: 'label_#' and 'data_#' */
		LABEL_IN_SEPARATE_COLUMN,

		/** Each column represents a data set */
		COLUMN_NAME_IS_LABEL
	};

	/*---------------------------------------------------
	** Constructors
	**---------------------------------------------------
	*/
	public PersistWriterJdbc()
	{
	}


	/*---------------------------------------------------
	** Methods
	**---------------------------------------------------
	*/
	public GraphStorageType getGraphStorageType()
	{
//		return GraphStorageType.LABEL_IN_SEPARATE_COLUMN;
		return GraphStorageType.COLUMN_NAME_IS_LABEL;
	}

	public String getSchemaName()
	{
		return null;
	}

	protected boolean isShutdownWithNoWait()
	{
		return _shutdownWithNoWait;
	}

	/**
	 * Checks SQL Exceptions for specific errors when storing counters
	 * @return true if a severe problem
	 */
	protected boolean isSevereProblem(DbxConnection conn, SQLException e)
	{
		SQLException originException = e;

		if (e == null)
			return false;

		String localUrl = "-unknown-";
		if (conn != null)
		{
			try { localUrl = conn.getMetaData().getURL(); } catch(SQLException ignore) {}
		}
		
		boolean retCode    = false;
		boolean doShutdown = false;
		boolean dbIsFull   = false;

		//---------------------------------------------------------------
		// For TESTING: Simulate a: DiskFull-->Shutdown...
		//---------------------------------------------------------------
		boolean checkForDummyShutdown = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_isSevereProblem_simulateDiskFull, DEFAULT_isSevereProblem_simulateDiskFull);
		if (checkForDummyShutdown)
		{
			String tmpDir = System.getProperty("java.io.tmpdir", "/tmp/");
			if ( ! (tmpDir.endsWith("/") || tmpDir.endsWith("\\")) )
				tmpDir += File.separatorChar;
			
			String tmpFilename = tmpDir + "DbxTune.pcs.isSevereProblem.simulateDiskFull.deleteme";
			File probeFile1 = new File(tmpFilename);

			_logger.info("SIMULATE-DISK-FULL: checking for probe file '" + probeFile1 + "'. exists: " + probeFile1.exists() );
			if (probeFile1.exists())
			{
				_logger.info("SIMULATE-DISK-FULL: found-file('" + probeFile1 + "')... setting: doShutdown=true, dbIsFull=true, retCode=true");

				doShutdown = true;
				dbIsFull   = true;
				retCode    = true;

				_logger.info("SIMULATE-DISK-FULL: removing file('" + probeFile1 + "').");
				try { probeFile1.delete(); }
				catch(Exception ex) { _logger.error("SIMULATE-DISK-FULL: Problems removing file '" + probeFile1 + "'. Caught: " + ex);}
			}
		}

		// Loop all nested SQLExceptions
		int exLevel = 0;
		while (e != null)
		{
			exLevel++;
			int    error    = e.getErrorCode();
			String msgStr   = e.getMessage();
			String sqlState = e.getSQLState();
	
			_logger.debug("isSevereProblem(): execptionLevel='" + exLevel + "', sqlState='" + sqlState + "', error='" + error + "', msgStr='" + msgStr + "'.");

			// H2 Messages
			if ( DbUtils.DB_PROD_NAME_H2.equals(getDatabaseProductName()) || localUrl.startsWith("jdbc:h2:"))
			{				
				// database is full: 
				//   NO_DISK_SPACE_AVAILABLE = 90100
				//   IO_EXCEPTION_2 = 90031
				if (error == 90100 || error == 90031)
				{
					// Mark it for shutdown
					doShutdown = true;
					dbIsFull   = true;
					retCode    = true;
				}

				// The MVStore doesn't give the same error on "disk full"
				// Lets examine the Exception chain, and look for "There is not enough space on the disk"
				String rootCauseMsg = ExceptionUtils.getRootCauseMessage(e);
				if (    rootCauseMsg.indexOf("There is not enough space") >= 0
					 || rootCauseMsg.indexOf("No space left on device")   >= 0
				   )
				{
					// Mark it for shutdown
					doShutdown = true;
					dbIsFull   = true;
					retCode    = true;
				}
				
				// We do the below "version check" in open() ... So I don NOT think we need this here (just extra noise in the error log) 
				// and I do NOT think we will ever encounter this error AFTER we have made initial connection

//				// Message:   Unsupported database file version or invalid file header in file "C:/Users/goran/.dbxtune/dbxc/data/PROD_A1_ASE.mv.db" [90048-240]
//				// SQLState:  90048
//				// ErrorCode: 90048
//				// Trying to open an earlier DB File of H2 Version
//				if (error == 90048 || msgStr.contains("Unsupported database file version"))
//				{
//					_logger.error("============================================================================");
//					_logger.error("== The H2 Database file is probably created with an earlier version of H2 ==");
//					_logger.error("============================================================================");
//					_logger.error("== For the moment there is NO upgrade path for Collectors; Just delete *todays* recording(s) and start the collector(s) again.");
//					_logger.error("== ACTION: Delete *todays* recording(s) and start the collector again.");
//					_logger.error("============================================================================");
//					_logger.info ("Requesting a 'shutdown' since we can't continue with the old H2 database version...");
//
//					// Mark it for shutdown
//					doShutdown = true;
//					dbIsFull   = false;
//					retCode    = true;
//
////					// Stop the collector...
////					Configuration shutdownConfig = new Configuration();
////					shutdownConfig.setProperty("h2.shutdown.type", H2ShutdownType.DEFAULT.toString());  // NORMAL, IMMEDIATELY, COMPACT, DEFRAG
////
////					String reason = "Shutdown Requested from H2_UNSUPPORTED_DB_FEIL_VERSION(90048), url='" + conn.getMetaData().getURL() + "', errors='" + msgStr + "'.";
////					boolean doRestart = false;
////					ShutdownHandler.shutdown(reason, doRestart, shutdownConfig);
//				}

				// Check if it looks like a CORRUPT H2 database
				Throwable rootCauseEx = ExceptionUtils.getRootCause(e);
				if (rootCauseEx != null && rootCauseEx.getClass().getSimpleName().equals("IllegalStateException"))
				{
					_logger.error("ATTENTION: ErrorCode=" + e.getErrorCode() + ", SQLState=" + e.getSQLState() + ", ex.toString=" + e.toString() + ", rootCauseEx=" + rootCauseEx);
					_logger.error("ATTENTION: The H2 database looks CORRUPT, the rootCauseEx is 'IllegalStateException', which might indicate a corrupt database. rootCauseEx=" + rootCauseEx, rootCauseEx);
				}
				
				// The database has been closed == 90098
				// MVStore: This map is closed == 90028
				// IllegalExceptionState: Transaction is closed == 50000
				if (error == 90098 || error == 90028 || error == 50000)
				{
					// What should we do here... close the connection or what...
					// Meaning closing the connection would result in a "reopen" on next save!
					if (conn != null)
					{
						_logger.error("checking for connection errors in: 'isSevereProblem()'. Caught error=" + error + ", rootCauseMsg='" + rootCauseMsg + "'. which is mapped to 'close-connection'. A new connection will be opened on next save attempt.");
						
						try { conn.close(); }
						catch (SQLException closeEx)
						{
							_logger.error("Error when closing the Counter Storage Database Connection (in isSevereProblem()) due to original error=" + error + ", '" + msgStr + "'.", closeEx);
						}
					}
				}
			}
	
			// ASE messages
			if ( DbUtils.DB_PROD_NAME_SYBASE_ASE.equals(getDatabaseProductName()) )
			{
				// 1105: Can't allocate space for object '%.*s' in database '%.*s' because '%.*s' segment is full/has no free extents. If you ran out of space in syslogs, dump the transaction log. Otherwise, use ALTER DATABASE to increase the size of the segment.
				if (error == 1105 || (msgStr != null && msgStr.startsWith("Can't allocate space for object")) )
				{
					// Mark it for shutdown
					doShutdown = true;
					dbIsFull   = true;
					retCode    = true;
				}
			}

			e = e.getNextException();
		}

		_logger.debug("isSevereProblem(): doShutdown='" + doShutdown + "', dbIsFull='" + dbIsFull + "', retCode='" + retCode + "', isShutdownWithNoWait()='" + isShutdownWithNoWait() + "'.");

		// Actions
		if (doShutdown)
		{
			if ( ! isShutdownWithNoWait())
			{
				String extraMessage = "";
				if (dbIsFull)
					extraMessage = " (Database seems to be out of space) ";

				_logger.warn(getDatabaseProductName() + ": Severe problems " + extraMessage + "when storing Performance Counters, Marking the writes for SHUTDOWN.");
				_shutdownWithNoWait = true;

				// Then STOP the service
				// NOTE: This needs it's own Thread, otherwise it's the PersistCounterHandler thread
				//       that will issue the shutdown, meaning store() will be "put on hold"
				//       until this method call is done, and continue from that point. 
				Runnable shutdownPcs = new Runnable()
				{
					@Override
					public void run()
					{
						_logger.info("Issuing STOP on the Persistent Counter Storage Handler");
						PersistentCounterHandler.getInstance().stop(true, 0);
						PersistentCounterHandler.setInstance(null);
						
						// if we are in NO-GUI mode... should we STOP DBXTUNE or should we continue...
						if ( ! DbxTune.hasGui() )
						{
							_logger.info("Since this is a NO-GUI instance, and we have stopped the PCS hander... I see no reason to continue... So Issuing STOP on the Counter Controller also, which should stop the whole '" + Version.getAppName() + "' process.");
							ICounterController cc = CounterController.getInstance();
							cc.shutdown();
						}
					}
				};
				Thread shutdownThread = new Thread(shutdownPcs);
				shutdownThread.setDaemon(true);
				shutdownThread.setName("StopPcs");
				shutdownThread.start();

				String msg = getDatabaseProductName() + ": Severe problems " + extraMessage + "when storing Performance Counters, Disconnected from monitored server.";
				if (DbxTune.hasGui())
				{
					_logger.info(msg);

					MainFrame.getInstance().action_disconnect();
					SwingUtils.showErrorMessage("PersistWriterJdbc", msg, originException);
				}
				else
				{
					// Do we need the below... Or is the 'shutdownPcs' above good enough?

					// Stop the collector...
					Configuration shutdownConfig = new Configuration();
					shutdownConfig.setProperty("h2.shutdown.type", H2ShutdownType.DEFAULT.toString());  // NORMAL, IMMEDIATELY, COMPACT, DEFRAG

					String reason = "Shutdown Requested from isSevereProblem(), url='" + localUrl + "', errors='" + msg + "'.";
					boolean doRestart = false;
					ShutdownHandler.shutdown(reason, doRestart, shutdownConfig);
				}
			}
		}
		return retCode;
	}


	/**
	 * Called from the {@link PersistentCounterHandler#consume} as the first thing it does.
	 * 
	 * @param cont 
	 * @see PersistentCounterHandler#consume
	 */
	@Override
	public void beginOfSample(PersistContainer cont)
	{
		open(cont);
	}

	@Override
	public void endOfSample(PersistContainer cont, boolean caughtErrors)
	{
		close();
	}

	@Override
	public void startServices()
	throws Exception
	{
		_servicesStoppedByThread = null;

		if (_lastUsedUrl == null)
		{
			_logger.info("The services will be started later. After A proper database URL has been determened in the open() method.");
			return;
		}

		// Everything could NOT be done with the jdbcUrl... so here goes some special
		// start the H2 TCP Server
		if ( _jdbcDriver.equals("org.h2.Driver") && _startH2NetworkServer )
		{
			try
			{
				boolean writeDbxTuneServiceFile = false;
				String baseDir = StringUtil.getEnvVariableValue("DBXTUNE_SAVE_DIR");

				List<String> tcpSwitches = new ArrayList<>();
				List<String> webSwitches = new ArrayList<>();
				List<String> pgSwitches  = new ArrayList<>();

				boolean startTcpServer = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_h2TcpStartServer, DEFAULT_h2TcpStartServer);
				boolean startWebServer = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_h2WebStartServer, DEFAULT_h2WebStartServer);
				boolean startPgServer  = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_h2PgStartServer,  DEFAULT_h2PgStartServer);

				int     tcpBasePortNumber  = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_h2TcpPort, DEFAULT_h2TcpPort);
				int     webBasePortNumber  = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_h2WebPort, DEFAULT_h2WebPort);
				int     pgBasePortNumber   = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_h2PgPort,  DEFAULT_h2PgPort);

				tcpBasePortNumber = NetUtils.getFirstFreeLocalPortNumber(tcpBasePortNumber);
				webBasePortNumber = NetUtils.getFirstFreeLocalPortNumber(webBasePortNumber);
				pgBasePortNumber  = NetUtils.getFirstFreeLocalPortNumber(pgBasePortNumber);

				// If we couldn't get a port number... do not start that specific service
				if (tcpBasePortNumber == -1) { startTcpServer = false; _logger.warn("Could not get a valid port for H2 TCP Network Service, which wont be started."); }
				if (webBasePortNumber == -1) { startWebServer = false; _logger.warn("Could not get a valid port for H2 WEB Network Service, which wont be started."); }
				if (pgBasePortNumber  == -1) { startPgServer  = false; _logger.warn("Could not get a valid port for H2 Postgres Network Service, which wont be started."); }

				//-------------------------------------------
				// Switches to TCP server
				tcpSwitches.add("-tcpDaemon");         // Start the service thread as a daemon
				tcpSwitches.add("-tcpAllowOthers");    // Allow other that the localhost to connect
				tcpSwitches.add("-tcpPort");           // Try this port as a base, if it's bussy, H2 will grab "next" available
				tcpSwitches.add("" + tcpBasePortNumber); // Try this port as a base, if it's bussy, H2 will grab "next" available
				tcpSwitches.add("-ifExists");          // If the database file DO NOT exists, DO NOT CREATE one
				if (StringUtil.hasValue(baseDir))
				{
					tcpSwitches.add("-baseDir");
					tcpSwitches.add(baseDir);
					
					writeDbxTuneServiceFile = true;
				}
				
				//-------------------------------------------
				// Switches to WEB server
				webSwitches.add("-webDaemon");         // Start the service thread as a daemon
				webSwitches.add("-webAllowOthers");    // Allow other that the localhost to connect
				webSwitches.add("-webPort");           // Try this port as a base, if it's bussy, H2 will grab "next" available
				webSwitches.add("" + webBasePortNumber); // Try this port as a base, if it's bussy, H2 will grab "next" available
				webSwitches.add("-ifExists");          // If the database file DO NOT exists, DO NOT CREATE one
				if (StringUtil.hasValue(baseDir))
				{
					webSwitches.add("-baseDir");
					webSwitches.add(baseDir);
				}

				//-------------------------------------------
				// Switches to POSTGRES server
				pgSwitches.add("-pgDaemon");         // Start the service thread as a daemon
				pgSwitches.add("-pgAllowOthers");    // Allow other that the localhost to connect
				pgSwitches.add("-pgPort");           // Try this port as a base, if it's bussy, H2 will grab "next" available
				pgSwitches.add("" + pgBasePortNumber); // Try this port as a base, if it's bussy, H2 will grab "next" available
				pgSwitches.add("-ifExists");          // If the database file DO NOT exists, DO NOT CREATE one
				if (StringUtil.hasValue(baseDir))
				{
					pgSwitches.add("-baseDir");
					pgSwitches.add(baseDir);
				}
				
				
				//java -cp ${H2_JAR} org.h2.tools.Server -tcp -tcpAllowOthers -tcpPort ${portStart} -ifExists -baseDir ${baseDir} &

				
				if (startTcpServer)
				{
					_logger.info("Starting a H2 TCP server. Switches: " + tcpSwitches);
					_h2TcpServer = Server.createTcpServer(tcpSwitches.toArray(new String[0]));
					_h2TcpServer.start();
		
		//			_logger.info("H2 TCP server, listening on port='" + h2TcpServer.getPort() + "', url='" + h2TcpServer.getURL() + "', service='" + h2TcpServer.getService() + "'.");
					_logger.info("H2 TCP server, url='" + _h2TcpServer.getURL() + "', Status='" + _h2TcpServer.getStatus() + "'.");
				}
	
				if (startWebServer)
				{
					try
					{
						_logger.info("Starting a H2 WEB server. Switches: " + webSwitches);
						_h2WebServer = Server.createWebServer(webSwitches.toArray(new String[0]));
						_h2WebServer.start();

						_logger.info("H2 WEB server, url='" + _h2WebServer.getURL() + "', Status='" + _h2WebServer.getStatus() + "'.");
					}
					catch (Exception e)
					{
						_logger.info("H2 WEB server, failed to start, but I will continue anyway... Caught: " + e);
					}
				}

				if (startPgServer)
				{
					try
					{
						_logger.info("Starting a H2 Postgres server. Switches: " + pgSwitches);
						_h2PgServer = Server.createPgServer(pgSwitches.toArray(new String[0]));
						_h2PgServer.start();
		
						_logger.info("H2 Postgres server, url='" + _h2PgServer.getURL() + "', Status='" + _h2PgServer.getStatus() + "'.");
					}
					catch (Exception e)
					{
						_logger.info("H2 Postgres server, failed to start, but I will continue anyway... Caught: " + e);
					}
				}
				
				if (writeDbxTuneServiceFile)
				{
					Configuration conf = Configuration.getInstance(DbxTune.DBXTUNE_NOGUI_INFO_CONFIG);
					H2UrlHelper urlHelper = new H2UrlHelper(_lastUsedUrl);

					conf.setProperty("pcs.last.url", _lastUsedUrl);
					
					if (_h2TcpServer != null)
					{
						conf.setProperty("pcs.h2.tcp.port" ,_h2TcpServer.getPort());
						conf.setProperty("pcs.h2.tcp.url"  ,_h2TcpServer.getURL());
						conf.setProperty("pcs.h2.jdbc.url" ,"jdbc:h2:" + _h2TcpServer.getURL() + "/" + urlHelper.getFile().getName() );
					}
					if (_h2WebServer != null)
					{
						conf.setProperty("pcs.h2.web.port", _h2WebServer.getPort());
						conf.setProperty("pcs.h2.web.url",  _h2WebServer.getURL());
					}
					if (_h2PgServer != null)
					{
						conf.setProperty("pcs.h2.pg.port", _h2PgServer.getPort());
						conf.setProperty("pcs.h2.pg.url",  _h2PgServer.getURL());
					}
					
					conf.save(true);

//					try
//					{
//						// Create a file like: $DBXTUNE_SAVE_DIR/H2DBNAME.dbxtune
//						File f = new File(baseDir + File.separatorChar + urlHelper.getFile().getName() + ".dbxtune");
//						_logger.info("Creating DbxTune - H2 Service information file '" + f.getAbsolutePath() + "'.");
//
//						f.createNewFile();
//						f.deleteOnExit();
//						_h2ServiceInfoFile = f;
//
//						PrintStream w = new PrintStream( new FileOutputStream(f) );
//						w.println("dbxtune.pid = " + JavaUtils.getProcessId("-1"));
//						w.println("dbxtune.last.url = " + _lastUsedUrl);
//
//						if (_h2TcpServer != null)
//						{
//							w.println("h2.tcp.port = " + _h2TcpServer.getPort());
//							w.println("h2.tcp.url  = " + _h2TcpServer.getURL());
//							w.println("h2.jdbc.url = " + "jdbc:h2:" + _h2TcpServer.getURL() + "/" + urlHelper.getFile().getName() );
//						}
//						if (_h2WebServer != null)
//						{
//							w.println("h2.web.port = " + _h2WebServer.getPort());
//							w.println("h2.web.url  = " + _h2WebServer.getURL());
//						}
//						if (_h2PgServer != null)
//						{
//							w.println("h2.pg.port  = " + _h2PgServer.getPort());
//							w.println("h2.pg.url   = " + _h2PgServer.getURL());
//						}
//						w.close();
//					}
//					catch (Exception ex)
//					{
//						_logger.warn("Problems creating DbxTune H2 internal service file, continuing anyway. Caught: " + ex);
//					}
				}
			}
			catch (SQLException e) 
			{
				_logger.warn("Problem starting H2 network service", e);
			}
		}
	}

	@Override
	public void stopServices(int maxWaitTimeInMs)
	{
		stopServices_private(maxWaitTimeInMs, false, null);
	}

	private void stopServices_private(int maxWaitTimeInMs, boolean dueToDatabaseRollover, final String dailyReportServerName)
	{
		if ( _servicesStoppedByThread != null )
		{
			_logger.info("Services has already been stopped by thread '" + _servicesStoppedByThread + "'... the stopServices() will do nothing.");
			return;
		}
		_servicesStoppedByThread = Thread.currentThread().getName();

		if (maxWaitTimeInMs <= 0)
			_shutdownWithNoWait = true;

		// Wait X seconds for Current container to be persisted.
		if (_inSaveSample && maxWaitTimeInMs > 0)
		{
			int  sleepTime = 500;
//			int  maxWaitTimeInMs = 10 * 1000;
			long startTime = System.currentTimeMillis();

			_logger.info("Waiting for " + getName() + " to persist current container. Max wait time is " + maxWaitTimeInMs + " milliseconds.");
			
			while (_inSaveSample)
			{
				long waitSoFar = System.currentTimeMillis() - startTime;
				if (waitSoFar > maxWaitTimeInMs)
				{
					_logger.info("Aborting waiting for " + getName() + " to persist current container. Waited " + waitSoFar + ", now stopping the service without waiting for last persist to finish.");
					_shutdownWithNoWait = true;
					break;
				}
				if ( ! _inSaveSample)
				{
					_logger.info("Done waiting for " + getName() + " to persist current container. Waited " + waitSoFar + " until the last save was finished.");
					break;
				}
				
				try { Thread.sleep(sleepTime); }
				catch(InterruptedException e) { break; }
			}
			// Sleep just a little time if the wait time expired
			if (isShutdownWithNoWait())
			{
				try { Thread.sleep(100); }
				catch(InterruptedException ignore) { }
			}
		}

		// IF H2, make special shutdown (and DailyReport)
		if ( _jdbcUrl.startsWith("jdbc:h2:") && _mainConn != null)
		{
			// Get shutdown type from the Configuration.
//			H2ShutdownType h2ShutdownType       = H2ShutdownType.IMMEDIATELY;
			H2ShutdownType h2ShutdownType       = H2ShutdownType.DEFAULT;
			boolean        h2ShutdownInBgThread = false;  // a normal shutdown will wait for the H2 shutdown to take affect
			
			// Decide how we want to behave if it's a Database Rollover (then we might want to change it to a SHUTDOWN DEFRAG & do it in background)
			if (dueToDatabaseRollover)
			{
				_logger.info("Intention to Shutdown current H2 database due to a Database Rollover.");

				h2ShutdownInBgThread = getConfig().getBooleanProperty(PROPKEY_h2_shutdown_dueToDatabaseRollover_inBgThread, DEFAULT_h2_shutdown_dueToDatabaseRollover_inBgThread);

				// Get the configured shutdown type (into a local String, which is then parsed into a H2ShutdownType)
				String H2ShutdownTypeConf = getConfig().getProperty(PROPKEY_h2_shutdown_dueToDatabaseRollover_type, DEFAULT_h2_shutdown_dueToDatabaseRollover_type);
				try { 
					h2ShutdownType = H2ShutdownType.valueOf( H2ShutdownTypeConf ); 
				} catch(RuntimeException ex) { 
					_logger.info("Shutdown type '" + H2ShutdownTypeConf + "' is unknown value, supported values: " + StringUtil.toCommaStr(H2ShutdownType.values()) + ". ");
				}
			}

			// Create a Runnable to do the shutdown work, either with a thread (in background) or directly from this thread.
			final H2ShutdownType final_h2ShutdownType = h2ShutdownType;
			final DbxConnection  final_mainConn       = _mainConn;
			final String         h2ShutdownInBgStr    = h2ShutdownInBgThread ? "BACKGROUND" : "Foreground";
			Runnable h2ShutdownRunnable = new Runnable()
			{
				@Override
				public void run()
				{
					// Extract any "final thoughts" from the server we are monitoring
					// This can for example be:
					//   - SqlServer: Transfer portion of the Query Store in to the Recording database
					//   - Some other DBMS Vendor may have specific statistics we want to download before we "switch" to a new Recording database
					if (dueToDatabaseRollover)
					{
						// Do this in a try/catch so if we have issues: We would still continue with the "db-file-roll-over"
						try
						{
							doLastRecordingActionBeforeDatabaseRollover(final_mainConn);
						}
						catch (Exception ex)
						{
							_logger.error("Problems executing 'doLastRecordingActionBeforeDatabaseRollover', skipping this and continuing with next step...", ex);
						}
					}
					
					// Execute the Daily Report NOW
					if (dueToDatabaseRollover && StringUtil.hasValue(dailyReportServerName))
					{
						_logger.info("Producing Daily Report using a " + h2ShutdownInBgStr + " thread.");
						
						// Create a "daily" report, with:
						//  - Alarms that has happened
						//  - A summary of Performance issues that has happened the day
						//  - etc...
						// Do this in a try/catch so if we have issues: We would still continue with the "db-file-roll-over"
						try 
						{ 
							createDailySummaryReport(final_mainConn, dailyReportServerName); 
						}
						catch (Exception ex)
						{
							_logger.error("Problems creating Daily Report, skipping this and continuing with next step...", ex);
						}
					}

					_logger.info("Shutting down current H2 database using a " + h2ShutdownInBgStr + " thread.");
					h2Shutdown(final_mainConn, final_h2ShutdownType);
				}
			};
			
			// Now execute h2Shutdown "target" (in foreground or background)
			if (h2ShutdownInBgThread)
			{
				Thread h2ShutdownThread = new Thread(h2ShutdownRunnable);
				h2ShutdownThread.setName("H2DailyReportAndShutdownThread");
				h2ShutdownThread.setDaemon(false); // I don't think we should run it as a daemon...
				h2ShutdownThread.start();

				// 
				int sleepTimeSec = 5;
				_logger.info("Waiting for " + sleepTimeSec + " seconds, to let the H2 database shutdown THREAD to be started/initiated and do initial work before continuing.");
				try { Thread.sleep(sleepTimeSec * 1000); }
				catch (InterruptedException ignore) {}
			}
			else
			{
				h2ShutdownRunnable.run();
			}
			
			// Reset the current connection WITHOUT closing it
			// _mainConn.close() seems to block until the shutdown is complete, and since the connection wont be usefull after 
			// the shutdown we can just as easily "throw the handle", lets just hope that it do not give use any memory leaks
			_mainConn = null; 
		}
		// PCS - is NOT H2 -- create report, but do NOT Shutdown
		else
		{
			// Execute the Daily Report if it's a "Database Roll-over"
			if (dueToDatabaseRollover && StringUtil.hasValue(dailyReportServerName))
			{
				boolean doDailyReportInBgThread = getConfig().getBooleanProperty(PROPKEY_dailyReport_dueToDatabaseRollover_inBgThread, DEFAULT_dailyReport_dueToDatabaseRollover_inBgThread);

				// Create a Runnable to Execute the Daily Report in: Background or Foreground
				final DbxConnection  final_mainConn     = _mainConn;
				final String         dailyReportInBgStr = doDailyReportInBgThread ? "BACKGROUND" : "Foreground";
				Runnable dailyReportRunnable = new Runnable()
				{
					@Override
					public void run()
					{
						_logger.info("Producing Daily Report using a " + dailyReportInBgStr + " thread.");

						// Create a "daily" report, with:
						//  - Alarms that has happened
						//  - A summary of Performance issues that has happened the day
						//  - etc...
						// Do this in a try/catch so if we have issues: We would still continue with the "db-file-roll-over"
						try { createDailySummaryReport(final_mainConn, dailyReportServerName); }
						catch (Exception ex)
						{
							_logger.error("Problems creating Daily Report, skipping this.", ex);
						}
						
						// Close the connection AFTER the report is DONE (otherwise it will be "hanging")
						final_mainConn.closeNoThrow();
					}
				};
				
				// Now execute h2Shutdown "target" (in foreground or background)
				if (doDailyReportInBgThread)
				{
					Thread dailyReportThread = new Thread(dailyReportRunnable);
					dailyReportThread.setName("DailyReportBgThread");
					dailyReportThread.setDaemon(false); // I don't think we should run it as a daemon...
					dailyReportThread.start();

					// 
					int sleepTimeSec = 5;
					_logger.info("Waiting for " + sleepTimeSec + " seconds, to let the Daily Report THREAD to be started/initiated and do initial work before continuing.");
					try { Thread.sleep(sleepTimeSec * 1000); }
					catch (InterruptedException ignore) {}

					// Reset the current connection WITHOUT closing it
					// The DailyReport uses another reference (final_mainConn), and we do NOT want to close the connection in this method (stopServices_private)
					_mainConn = null; 
				}
				else
				{
					// execute DailyReport in foreground
					dailyReportRunnable.run();
				}
			}
		}

		// Close the connection
		if (_mainConn != null)
		{
			_mainConn.closeNoThrow();
			_mainConn = null; 
		}
		
		// Stop any other services
		if (_h2TcpServer != null)
		{
			_logger.info("Stopping H2 TCP Service. at port=" + _h2TcpServer.getPort() + ", URL: " + _h2TcpServer.getURL());
			_h2TcpServer.stop();
			_h2TcpServer = null;
		}

		if (_h2WebServer != null)
		{
			_logger.info("Stopping H2 WEB Service. at port=" + _h2WebServer.getPort() + ", URL: " + _h2WebServer.getURL());
			_h2WebServer.stop();
			_h2WebServer = null;
		}

		if (_h2PgServer != null)
		{
			_logger.info("Stopping H2 Postgres Service. at port=" + _h2PgServer.getPort() + ", URL: " + _h2PgServer.getURL());
			_h2PgServer.stop();
			_h2PgServer = null;
		}

		if (_h2ServiceInfoFile != null)
		{
			_logger.info("Deleting DbxTune - H2 Service Info File: " + _h2ServiceInfoFile.getAbsolutePath());
			_h2ServiceInfoFile.delete();
			_h2ServiceInfoFile = null;
		}
	}


	public enum H2ShutdownType
	{
		/** normal SHUTDOWN without any option. just does 'SHUTDOWN' */
		DEFAULT, 
		
		/** closes the database files without any cleanup and without compacting. */
		IMMEDIATELY, 
		
		/** fully compacts the database (re-creating the database may further reduce the database size). 
		 * If the database is closed normally (using SHUTDOWN or by closing all connections), then the database is also compacted, 
		 * but only for at most the time defined by the database setting h2.maxCompactTime (see there).*/
		COMPACT, 

		/** re-orders the pages when closing the database so that table scans are faster. 
		 * Since version ???: SHUTDOWN DEFRAG is currently equivalent to COMPACT */
		DEFRAG
	};

	/**
	 * Helper method to shutdown H2 
	 * 
	 * @param h2Conn
	 * @param shutdownType
	 */
	private void h2Shutdown(DbxConnection h2Conn, H2ShutdownType shutdownType)
	{
		if (h2Conn == null)
		{
			_logger.info("h2ShutdownCompact(): will do nothing, h2Conn was null");
			return;
		}
		
		String currentUrl = null;
		try { currentUrl = h2Conn.getMetaData().getURL(); }
		catch(SQLException ex) { _logger.warn("Problems getting current URL from the H2 Connection. Caught: " + ex); }
		
		// Try to get the FILES SIZE before we do 'shutdown compact'
		// Then after 'shutdown compact', we can compare the difference / db file shrinkage
		long dbFileSizeBefore = -1;
		File dbFile = null;
		if (currentUrl != null)
		{
			H2UrlHelper urlHelper = new H2UrlHelper(currentUrl);
			dbFile = urlHelper.getDbFile();
			if (dbFile != null)
			{
				dbFileSizeBefore = dbFile.length();
			}
			else
			{
				_logger.warn("Shutdown H2 database: Could not find the data file. Has it been deleted or what's happening here? Debug info: currentUrl='" + currentUrl + "', dbFile='" + dbFile + "'.");

				if (AlarmHandler.hasInstance())
				{
					String srvName = urlHelper.getFilename();
					if (srvName == null)
						srvName = currentUrl;					
					if (srvName == null)
						srvName = "-unknown-h2-filename-";					

					String subSystemName = "h2Shutdown";
					String message       = "It looks like the H2 Database File '" + srvName + "' do NOT exists (on h2Shutdown). Please investigate why!";
					
					AlarmEventMissingH2DbFile alarmEvent = new AlarmEventMissingH2DbFile(srvName, subSystemName, currentUrl, message);

					// Information about how to disable this alarm
					//ae.createAlarmOptionsMessage(this, "???");

					AlarmHandler.getInstance().addAlarm(alarmEvent);
				}
			}
		}

		// This statement closes all open connections to the database and closes the database. 
		// This command is usually not required, as the database is closed automatically when 
		// the last connection to it is closed.
		//
		// If no option is used, then the database is closed normally. All connections are 
		// closed, open transactions are rolled back.
		// 
		// SHUTDOWN             Normal shutdown without any options 
		// SHUTDOWN COMPACT     fully compacts the database (re-creating the database may 
		//                      further reduce the database size). If the database is closed 
		//                      normally (using SHUTDOWN or by closing all connections), then 
		//                      the database is also compacted, but only for at most the time 
		//                      defined by the database setting h2.maxCompactTime (see there).
		// SHUTDOWN IMMEDIATELY closes the database files without any cleanup and without compacting.
		// SHUTDOWN DEFRAG      re-orders the pages when closing the database so that table 
		//                      scans are faster.
		//
		// Admin rights are required to execute this command.
		long startTime = System.currentTimeMillis();
		
		String shutdownCmd = "SHUTDOWN " + shutdownType;
		if (H2ShutdownType.DEFAULT.equals(shutdownType))
			shutdownCmd = "SHUTDOWN";

		// Issue a dummy command to see if the connection is still alive
		try (Statement stmnt = h2Conn.createStatement();) {
			stmnt.execute("select 1111");
		} catch(SQLException ex) {
			_logger.error("Problem when executing DUMMY SQL 'select 1111' before " + shutdownCmd + ". SqlException: ErrorCode=" + ex.getErrorCode() + ", SQLState=" + ex.getSQLState() + ", toString=" + ex.toString());
		}

		try (Statement stmnt = h2Conn.createStatement();) 
		{
			_logger.info("Sending Command '" + shutdownCmd + "' to H2 database. (For currentUrl='" + currentUrl + "', dbFile='" + dbFile + "')");
			stmnt.execute(shutdownCmd);
			_logger.info("Shutdown H2 database using Command '" + shutdownCmd + "', took " + TimeUtils.msDiffNowToTimeStr("%?HH[:]%MM:%SS.%ms", startTime) + " (MM:SS.ms)");
		} 
		catch(SQLException ex) 
		{
			// during shutdown we would expect: ErrorCode=90121, SQLState=90121, toString=org.h2.jdbc.JdbcSQLException: Database is already closed (to disable automatic closing at VM shutdown, add ";DB_CLOSE_ON_EXIT=FALSE" to the db URL)
			if ( ex.getErrorCode() == 90121 )
				_logger.info("Shutdown H2 database using '" + shutdownCmd + "', took " + TimeUtils.msDiffNowToTimeStr("%?HH[:]%MM:%SS.%ms", startTime) + " (MM:SS.ms)");
			else
			{
				Throwable rootCauseEx  = ExceptionUtils.getRootCause(ex);
				// String    rootCauseMsg = ExceptionUtils.getRootCauseMessage(ex);

				_logger.error("Problem when shutting down H2 using command '" + shutdownCmd + "'. SqlException: ErrorCode=" + ex.getErrorCode() + ", SQLState=" + ex.getSQLState() + ", ex.toString=" + ex.toString() + ", rootCauseEx=" + rootCauseEx);
				
				// Check if the H2 database seems CORRUPT...
				// Caused by: java.lang.IllegalStateException: Reading from nio:/opt/dbxtune_data/DBXTUNE_CENTRAL_DB.mv.db failed; file length -1 read length 768 at 2026700328 [1.4.197/1]
				if (rootCauseEx != null && rootCauseEx.getClass().getSimpleName().equals("IllegalStateException"))
				{
					_logger.error("ATTENTION: The H2 database looks CORRUPT, the rootCauseEx is 'IllegalStateException', which might indicate a corrupt database. rootCauseEx=" + rootCauseEx, rootCauseEx);
				}
			}
		}
		
		// Possibly: print information about H2 DB File SIZE information before and after shutdown compress
		if (dbFileSizeBefore > 0)
		{
			long dbFileSizeAfter = dbFile.length();
			long sizeDiff = dbFileSizeAfter - dbFileSizeBefore;
			
			_logger.info("Shutdown H2 database file size info, after '" + shutdownCmd + "'. " 
					+ "DiffMb="     + String.format("%.1f", (sizeDiff        /1024.0/1024.0))
					+ ", BeforeMb=" + String.format("%.1f", (dbFileSizeBefore/1024.0/1024.0))
					+ ", AfterMb="  + String.format("%.1f", (dbFileSizeAfter /1024.0/1024.0))
					+ ", Filename='" + dbFile.getAbsolutePath()
					+ "'.");
			
			// Check if we have a ".tempFile"
			// Then it's probably 'SHUTDOWN DEFRAG' that didn't work... (and no exception was thrown)
			File shutdownTempFile = new File(dbFile.getAbsolutePath() + ".tempFile");
			if (shutdownTempFile.exists())
			{
				_logger.warn("After Shutdown H2 database using '" + shutdownCmd + "', the file '" + shutdownTempFile + "' exists. sizeMb(" + (shutdownTempFile.length()/1024/1024) + "), sizeB(" + shutdownTempFile.length() + "). This is probably due to a 'incomplete' shutdown (defrag). REMOVING THIS FILE.");
				shutdownTempFile.delete();
			}
			
			// Should we write any statistics about this...
		}

		// Close the connection (it would already be closed, due to the shutdown, but anyway...)
		try { h2Conn.close(); } catch(Exception ignore) {}
	}


	/*---------------------------------------------------
	** Methods
	**---------------------------------------------------
	*/

	@Override
	public String getName()
	{
		return _name;
	}

	@Override
	public Configuration getConfig()
	{
		if (_config == null)
			return Configuration.getCombinedConfiguration();

		return _config;
	}

	@Override
	public String getConfigStr()
	{
		return _configStr;
	}

	@Override
	public String getTargetInfo()
	{
		String info = "";

		info = "JdbcUrl='" + _lastUsedUrl + "'";
		
		return info;
	}


	@Override
	public void init(Configuration props) throws Exception
	{
		_config = props;

		String propPrefix = "PersistWriterJdbc.";
		String propname = null;

		// property: name
		propname = propPrefix + "name";
		_name = props.getProperty(propname, _name);

		// WRITE init message, jupp a little late, but I wanted to grab the _name
		_logger.info("Initializing the PersistentCounterHandler.WriterClass component named '" + _name + "'.");
		
		_jdbcDriver = props.getPropertyRaw(PROPKEY_jdbcDriver,   "");
		_jdbcUrl    = props.getPropertyRaw(PROPKEY_jdbcUrl,      "");
		_jdbcUser   = props.getPropertyRaw(PROPKEY_jdbcUsername, _jdbcUser);
		_jdbcPasswd = props.getProperty   (PROPKEY_jdbcPassword, "");
		if (_jdbcPasswd.equalsIgnoreCase("null"))
			_jdbcPasswd="";

		_cachePreparedStatements = props.getBooleanProperty(PROPKEY_cachePreparedStatements, _cachePreparedStatements);

		_keepConnOpen         = props.getBooleanProperty(PROPKEY_jdbcKeepConnOpen,     _keepConnOpen);
		_h2NewDbOnDateChange  = props.getBooleanProperty(PROPKEY_h2NewDbOnDateChange,  _h2NewDbOnDateChange);
		_h2DbDateParseFormat  = props.getPropertyRaw(    PROPKEY_h2DateParseFormat,    _h2DbDateParseFormat);
		_startH2NetworkServer = props.getBooleanProperty(PROPKEY_startH2NetworkServer, _startH2NetworkServer);
		
		_h2AllowSpilloverDb   = props.getBooleanProperty(PROPKEY_h2_allowSpilloverDb,  DEFAULT_h2_allowSpilloverDb);

		// Set _h2DbDateParseFormat, _h2NewDbOnDateChange if the URL has variable ${DATE:format=someFormat;roll=true|false}
		urlSubstitution(null, _jdbcUrl);

		// Create an instance for: Dictionary Compression 
// This is done later in: checkAndCreateTable()
//		DictCompression dcc = new DictCompression(DictCompression.DigestType.MD5);
//		DictCompression dcc = new DictCompression();
//		DictCompression.setInstance(dcc);

//		_logger.info("Configuration for PersistentCounterHandler.WriterClass component named '" + _name + "': " + configStr);
		_logger.info ("Configuration for PersistentCounterHandler.WriterClass component named '" + _name + "'.");
		_logger.info ("                  " + propPrefix + "jdbcDriver           = " + _jdbcDriver);
		_logger.info ("                  " + propPrefix + "jdbcUrl              = " + _jdbcUrl);
		_logger.info ("                  " + propPrefix + "jdbcUser             = " + _jdbcUser);
		_logger.info ("                  " + propPrefix + "jdbcPasswd           = " + "*hidden*" + ("".equals(_jdbcPasswd) ? " (no-passwd/blank)" : "") );
		_logger.debug(" *not-encrypted*  " + propPrefix + "jdbcPasswd           = " + _jdbcPasswd);
		_logger.info ("                  " + propPrefix + "jdbcKeepConnOpen     = " + _keepConnOpen);
		_logger.info ("                  " + propPrefix + "h2NewDbOnDateChange  = " + _h2NewDbOnDateChange);
		_logger.info ("                  " + propPrefix + "h2DateParseFormat    = " + _h2DbDateParseFormat);
		_logger.info ("                  " + propPrefix + "startH2NetworkServer = " + _startH2NetworkServer);
		_logger.info ("                  " + propPrefix + "cachePreparedStatements = " + _cachePreparedStatements);

//FIXME: write new configurations...

		if ("org.h2.Driver".equals(_jdbcDriver))
		{
			_configStr = 
				"jdbcDriver="            + _jdbcDriver +
				",jdbcUrl="              + _jdbcUrl +
				",jdbcUser="             + _jdbcUser +
				",jdbcKeepConnOpen="     + _keepConnOpen +
				",h2NewDbOnDateChange="  + _h2NewDbOnDateChange +
				",h2DateParseFormat="    + _h2DbDateParseFormat +
				",startH2NetworkServer=" + _startH2NetworkServer +
				"";
		}
		else
		{
			_configStr = 
				"jdbcDriver="            + _jdbcDriver +
				",jdbcUrl="              + _jdbcUrl +
				",jdbcUser="             + _jdbcUser +
				",jdbcKeepConnOpen="     + _keepConnOpen +
				"";
		}
		
		//--------------------------------
		// Check for almost "errors"
		//--------------------------------
		if (StringUtil.isNullOrBlank(_jdbcUser))
		{
			_logger.error("Initializing JDBC PCS: The property '" + PROPKEY_jdbcUsername + "' is not set, is this REALLY OK. I will allow it, but my guess is that we will FAIL to connect. jdbcUser='" + _jdbcUser + "'.");
		}

		//--------------------------------
		// Check for errors
		//--------------------------------
		if (StringUtil.isNullOrBlank(_jdbcUrl))
		{
			throw new Exception("Initializing JDBC PCS: The property '" + PROPKEY_jdbcUrl + "' is MANDATORY. jdbcUrl='" + _jdbcUrl + "'.");
		}
	}

//	@Override
//	protected void finalize() throws Throwable
//	{
//		super.finalize();
//		
//		boolean force = true;
//		boolean dueToDatabaseRollover = false;
//		String  dailyReportServerName = null;
//
//		close(force, dueToDatabaseRollover, dailyReportServerName);
//	}

	private void close(boolean force, boolean dueToDatabaseRollover, String dailyReportServerName)
	{
		if (_mainConn == null)
			return;

		if ( ! _keepConnOpen || force)
		{
			if (_ddlStorageConn != null)
			{
				try { _ddlStorageConn.close(); } catch(Exception ignore) {}
				_ddlStorageConn = null;
			}

			if (_sqlCaptureStorageConn != null)
			{
				try { _sqlCaptureStorageConn.close(); } catch(Exception ignore) {}
				_sqlCaptureStorageConn = null;
			}

//			if (_mainConn.isDatabaseProduct(DbUtils.DB_PROD_NAME_H2) && _keepConnOpen) // Do shutdown on H2 if we have _keepConnOpen=true... then the database needs to be campacted
//			{
//				h2ShutdownCompact();
//			}

			// Shutdown and stop any of the (H2) services
			stopServices_private(5000, dueToDatabaseRollover, dailyReportServerName);
			
			// Special stuff to do in case of a database roll-over
			if (dueToDatabaseRollover)
			{
				// Notify all the Counter Models that this is happening if they want to do "something"
				CounterController.getInstance().prepareForPcsDatabaseRollover();
				
				// Clear the Dictionary Compression Cache
				if (DictCompression.isEnabled())
				{
					_logger.info("Clearing digest set/values for all Dictionary Compression Cache(s)");
					DictCompression.getInstance().clear();
				}
			}
		}
	}

	@Override
	public void close()
	{
		boolean force = false;
		boolean dueToDatabaseRollover = false;
		String  dailyReportServerName = null;

		close(force, dueToDatabaseRollover, dailyReportServerName);
	}

	@Override
	public void storageQueueSizeWarning(int queueSize, int thresholdSize)
	{
		// Create a new database if the queue "backlog" is to large
		// NOTE: This only works for H2 (or other databases that has a file storage which automatically creates new databases)
		if ( _h2AllowSpilloverDb && DbUtils.isProductName(getDatabaseProductName(), DbUtils.DB_PROD_NAME_H2) )
		{
			int createNewDbThreshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_h2_queueSizeWarning_createNewDbThreshold, DEFAULT_h2_queueSizeWarning_createNewDbThreshold);
			if (queueSize > createNewDbThreshold)
			{
				long lastSpillOverCreationAgeThreshold = 60 * 60 * 1000; // 1 hour
				long lastSpillOverCreationAge = System.currentTimeMillis() - _h2NewSpilloverDbCreateTime;

//System.out.println("DEBUG: storageQueueSizeWarning() lastSpillOverCreationAge=" + lastSpillOverCreationAge + ", _h2NewSpilloverDbCreateTime=" + _h2NewSpilloverDbCreateTime);
//System.out.println("DEBUG: storageQueueSizeWarning() (lastSpillOverCreationAge < lastSpillOverCreationAgeThreshold) = " + (lastSpillOverCreationAge < lastSpillOverCreationAgeThreshold));
				if (_connStatus_inProgress)
				{
					_logger.warn("DISREGARD-REQUEST(SPILL-OVER-DB): Storage queue size is " + queueSize + ", which is above the threshold 'configuration: '" + PROPKEY_h2_queueSizeWarning_createNewDbThreshold + "=" + createNewDbThreshold + "'. BUT the connection status is already 'in progress' so a new database is created right now. Create new 'spill-over-database' request is DISREGARDED.");
				}
				else if (lastSpillOverCreationAge < lastSpillOverCreationAgeThreshold)
				{
					_logger.warn("DISREGARD-REQUEST(SPILL-OVER-DB): Storage queue size is " + queueSize + ", which is above the threshold 'configuration: '" + PROPKEY_h2_queueSizeWarning_createNewDbThreshold + "=" + createNewDbThreshold + "'. BUT the spillover database was created " + TimeUtils.msToTimeStr(lastSpillOverCreationAge) + " ago and the create-new-limit is " + TimeUtils.msToTimeStr(lastSpillOverCreationAgeThreshold) + ". Create new 'spill-over-database' request is DISREGARDED.");
				}
				else
				{
					_logger.warn("REQUEST(SPILL-OVER-DB): Storage queue size is " + queueSize + ", which is above the threshold 'configuration: '" + PROPKEY_h2_queueSizeWarning_createNewDbThreshold + "=" + createNewDbThreshold + "'. So lets resolve the situation by creating a new H2 database to store the recording. This will be done on next store iteration.");
					_h2CreateNewSpilloverDbOnNextSave = true;
				}
			}
		}
	}

	/**
	 * 
	 * @return
	 */
	private String urlSubstitution(PersistContainer cont, String inputUrl)
	{
		if (inputUrl == null) throw new RuntimeException("urlSubstitution(): inputUrl is null");

		Timestamp newDate = (cont != null) ? cont.getMainSampleTime() : new Timestamp(System.currentTimeMillis());

//		String val = "abc ${DATE:format=yyyyMMdd.HHmm; roll=true} xxx ${SERVERNAME}:${VAR_IS_UNKNOWN}";
		String val = inputUrl; 
		_logger.debug("urlSubstitution(): INPUT: inputUrl='" + val + "'.");
//System.out.println("PCS: urlSubstitution: INPUT: inputUrl='" + val + "'.");

//		Pattern compiledRegex = Pattern.compile("\\$\\{.*\\}");
		Pattern compiledRegex = Pattern.compile("\\$\\{.+\\}");
		while( compiledRegex.matcher(val).find() )
		{
			String varVal      = null;
			String varStr      = val.substring( val.indexOf("${")+2, val.indexOf("}") );
			String varName     = varStr;
			Configuration varConf = null;
//System.out.println("PCS: urlSubstitution: LOOP: varName='" + varName + "', varStr='" + varStr + "'.");
			if (varStr.indexOf(':') >= 0)
			{
				int firstColon = varStr.indexOf(':');
				varName = varStr.substring(0, firstColon);
				String varModifier = varStr.substring(firstColon + 1);
				
				try { varConf = Configuration.parse(varModifier, ";"); }
				catch (ParseException pe) 
				{
					_logger.error("Problems parsing variables in the H2 URL '" + inputUrl + "' at the variable '" + varName + "' with the modifier '" + varModifier + "'. Caught: " + pe);
				}
			}
//System.out.println("PCS: urlSubstitution: LOOP-2: varName='" + varName + "', varStr='" + varStr + "'.");

			_logger.debug("urlSubstitution(): varName='" + varName + "', varModifyer='" + varConf + "'.");
			
			if ( "DATE".equals(varName) )
			{
				// Get variable modifiers
				String  dateFormat = _h2DbDateParseFormat;
				boolean roll       = _h2NewDbOnDateChange;
				if (varConf != null)
				{
					dateFormat = varConf.getProperty(       "format", dateFormat);
					roll       = varConf.getBooleanProperty("roll",   roll);
				}

				// GET a new Date String
				varVal = new SimpleDateFormat(dateFormat).format(newDate);
				
				// if modifier changed the defaults... set the defaults to the new values
				if ( ! _h2DbDateParseFormat.equals(dateFormat))
				{
					_logger.info("Changing Property: 'h2DateParseFormat' from '" + _h2DbDateParseFormat + "' to '" + dateFormat + "'. The URL Variable '${DATE}' modifier 'format' overrides the default value.");
					_h2DbDateParseFormat = dateFormat;
				}

				if ( _h2NewDbOnDateChange != roll )
				{
					_logger.info("Changing Property: 'h2NewDbOnDateChange' from '" + _h2NewDbOnDateChange + "' to '" + roll + "'. The URL Variable '${DATE}' modifier 'roll' overrides the default value.");
					_h2NewDbOnDateChange = roll;
				}
			}
			else if ( "SERVERNAME".equals(varName) )
			{
//				varVal = AseConnectionUtils.getAseServername(conn);
				varVal = "";
				if (cont != null)
					varVal = DbxTune.stripSrvName(cont.getServerNameOrAlias());
			}
			else if ( "ASEHOSTNAME".equals(varName) || "SRVHOSTNAME".equals(varName) || "HOSTNAME".equals(varName) )
			{
//				varVal = AseConnectionUtils.getAseHostname(conn, true);
				varVal = "";
				if (cont != null)
					varVal = cont.getOnHostname();
			}
//			else if ( "ASETUNE_HOME"    .equals(varName) ) { varVal = System.getProperty("ASETUNE_HOME",     ""); }
//			else if ( "ASETUNE_SAVE_DIR".equals(varName) ) { varVal = System.getProperty("ASETUNE_SAVE_DIR", ""); }
//			else if ( "IQTUNE_HOME"     .equals(varName) ) { varVal = System.getProperty("IQTUNE_HOME",      ""); }
//			else if ( "IQTUNE_SAVE_DIR" .equals(varName) ) { varVal = System.getProperty("IQTUNE_SAVE_DIR",  ""); }
//			else if ( "RSTUNE_HOME"     .equals(varName) ) { varVal = System.getProperty("RSTUNE_HOME",      ""); }
//			else if ( "RSTUNE_SAVE_DIR" .equals(varName) ) { varVal = System.getProperty("RSTUNE_SAVE_DIR",  ""); }
//			else if ( varName != null && varName.endsWith("TUNE_SAVE_DIR")) 
//			{
//				varName = DbxTune.getInstance().getAppSaveDirEnvName();
//				varVal  = StringUtil.getEnvVariableValue(varName);
//System.out.println("PCS: urlSubstitution: varName='" + varName + "', varVal='" + varVal + "'.");
//			}
//			else if ( varName != null && varName.endsWith("TUNE_HOME")) 
//			{
//				varName = DbxTune.getInstance().getAppHomeEnvName();
//				varVal  = StringUtil.getEnvVariableValue(varName);
////System.out.println("PCS: urlSubstitution: varName='" + varName + "', varVal='" + varVal + "'.");
//			}
			else if ( varName != null && "DBXTUNE_SAVE_DIR".equals(varName)) 
			{
				varVal  = StringUtil.getEnvVariableValue("DBXTUNE_SAVE_DIR");
			}
			else if ( varName != null && "DBXTUNE_HOME".equals(varName)) 
			{
				varVal  = StringUtil.getEnvVariableValue("DBXTUNE_HOME");
			}
			else
			{
				_logger.warn("PCS: urlSubstitution(): WARNING: Unknown variable '" + varName + "', simply removing it from the output.");
				varVal = "";
				//varVal = "$" + varStr + "";
			}

			if (varVal == null)
				varVal = "";

//System.out.println("PCS: urlSubstitution(): Substituting varName '${" + varStr + "}' with value '" + varVal + "'.");
			_logger.debug("urlSubstitution(): Substituting varName '${" + varStr + "}' with value '" + varVal + "'.");

			// NOW substitute the ENVVARIABLE with a real value...
			val = val.replace("${" + varStr + "}", varVal);
		}
		_logger.debug("urlSubstitution(): AFTER: val='" + val + "'.");
		
		return val;
	}

	private String getNewH2SpillOverUrl(String lastUsedUrl)
	{
		H2UrlHelper urlHelper = new H2UrlHelper(lastUsedUrl);
		
		String currentFilename = urlHelper.getFilename();
		int spillDbId = 1;
		if (currentFilename.matches(".*-SPILL-OVER-DB-[0-9]+"))
		{
			int startPos = currentFilename.lastIndexOf("-SPILL-OVER-DB-");
			int endPos = currentFilename.length();
			if (startPos >= 0)
			{
				String filePrefix = currentFilename.substring(0, startPos);
				startPos += "-SPILL-OVER-DB-".length();

				String spillDbIdStr = currentFilename.substring(startPos, endPos);

				// Remove everything but numbers (if there are any)
				spillDbIdStr = spillDbIdStr.replaceAll("[^0-9]", "");

				// Get the new number as an INT
				spillDbId = StringUtil.parseInt(spillDbIdStr, spillDbId) + 1;
				
				// Strip off the "-SPILL-OVER-DB-" from the origin file
				currentFilename = filePrefix;
			}
		}
		currentFilename += "-SPILL-OVER-DB-" + spillDbId;
		
		String localJdbcUrl = urlHelper.getNewUrl(currentFilename);
//System.out.println("---");
//System.out.println(">>> input >>>> |" + lastUsedUrl + "|.");
//System.out.println("<<< output <<< |" + localJdbcUrl + "|.");

		return localJdbcUrl;
	}

	//	@Override
	private DbxConnection open(PersistContainer cont)
	{
		Timestamp newDate = (cont != null) ? cont.getMainSampleTime() : new Timestamp(System.currentTimeMillis());

		// Try to resolve LONG Storage Queue sizes by creating a new H2 database.
		if (_h2CreateNewSpilloverDbOnNextSave && _mainConn != null)
		{
			_logger.info("SPILL-OVER-DB: Closing the old database, a new database will be created/opened, This due to a high Storage queue... and the current H2 database does not seem to keep up...");

			boolean force = true;
			boolean dueToDatabaseRollover = false;
			String  dailyReportServerName = null;

			close(force, dueToDatabaseRollover, dailyReportServerName);
		}

		// for H2, we have a "new database option" if the "timestamp" has changed.
		if (_h2NewDbOnDateChange && _mainConn != null)
		{
			String dateStr = new SimpleDateFormat(_h2DbDateParseFormat).format(newDate);
			// If new Date or first time...
			if ( ! dateStr.equals(_h2LastDateChange) )
			{
				_lastUsedUrl = null;

//				// Create a "daily" report, with:
//				//  - Alarms that has happened
//				//  - A summary of Performance issues that has happened the day
//				//  - etc...
//				// Do this in a try/catch so if we have issues: We would still continue with the "db-file-roll-over"
//				try { createDailySummaryReport(_mainConn, cont.getServerNameOrAlias()); }
//				catch (Exception ex)
//				{
//					_logger.error("Problems creating Daily Report, skipping this.", ex);
//				}

				boolean force = true;
				boolean dueToDatabaseRollover = false;
				String  dailyReportServerName = null;

				if ( _h2LastDateChange != null)
				{
					dueToDatabaseRollover = true;
					dailyReportServerName = cont.getServerNameOrAlias();
					_logger.info("Closing the old database with ${DATE} marked as '" + _h2LastDateChange + "', a new database will be opened using ${DATE} marker '" + dateStr + "'.");
				}

				close(force, dueToDatabaseRollover, dailyReportServerName);
			}
		}

		// If we already has a valid connection, lets reuse it...
		if (_keepConnOpen && _mainConn != null)
		{
			try 
			{
				if ( ! _mainConn.isClosed() )
					return _mainConn; // return the GOOD connection

				// Try the connection (some JDBC providers the above isClosed() isn't enough)
				// do some simple select... (for H2, ASE, ASA, SQL-Server, possible more)
				// Some other databases needs to have a 'from DUAL|orSomeDummyTable', lets implement that later
				String sql = null;
				if ( DbUtils.isProductName(getDatabaseProductName(), 
						DbUtils.DB_PROD_NAME_H2, 
						DbUtils.DB_PROD_NAME_MSSQL, 
						DbUtils.DB_PROD_NAME_SYBASE_ASA, 
						DbUtils.DB_PROD_NAME_SYBASE_ASE))
				{
					sql = "select 1";
				}

				// Execute the simple select, to check if we have a good connection, then return the connection
				// if we get error: we will end up in the catch(SQLException) and later on we will try to make a new connection
				if (sql != null)
				{
					try ( Statement stmnt = _mainConn.createStatement();
					      ResultSet rs    = stmnt.executeQuery(sql) )
					{
						while (rs.next()) /* do nothing */;
					}
					
					// return the GOOD connection
					return _mainConn;
				}
			}
			catch (SQLException e) 
			{
				/* do nothing: later on we will create a new connection */
			}
		}
		
		try
		{
			_connStatus_inProgress = true;

//			Class.forName(_jdbcDriver).newInstance();

			_logger.debug("Try getConnection to counterStore");

			if (_keepConnOpen)
				_logger.info("Open a new connection to the Persistent Counter Storage. 'keep conn open=true'");

			// Get a URL which might be changed or not...
			String localJdbcUrl = _lastUsedUrl == null ? _jdbcUrl : _lastUsedUrl;

			// Look for variables in the URL and change them into runtime
			if ( localJdbcUrl.indexOf("${") >= 0)
			{
				localJdbcUrl = urlSubstitution(cont, localJdbcUrl);
				_logger.info("Found variables in the URL '" + _jdbcUrl + "', the new URL will be '" + localJdbcUrl + "'.");
				if (_h2NewDbOnDateChange)
					_logger.info("When a new ${DATE} of the format '" + _h2DbDateParseFormat + "' has been reached, a new database will be opened using that timestamp.");

				// This will be used to determine if a new DB should be opened with a new TIMESTAMP.
				String dateStr = new SimpleDateFormat(_h2DbDateParseFormat).format(newDate);
				_h2LastDateChange = dateStr;

				// Also clear what DDL's has been created, so they can be recreated.
				clearIsDdlCreatedCache();
				
				// Also clear what what DDL information that has been stored, so we can add them to the new database again
				clearDdlDetailesCache();

				// Indicate the we need to start a new session...
				setSessionStarted(false);
			}

			if (_h2CreateNewSpilloverDbOnNextSave)
			{
				// Also clear what DDL's has been created, so they can be recreated.
				clearIsDdlCreatedCache();
				
				// Also clear what what DDL information that has been stored, so we can add them to the new database again
				clearDdlDetailesCache();

				// Indicate the we need to start a new session...
				setSessionStarted(false);
			}

			// IF H2, add hard coded stuff to URL
			if ( _jdbcDriver.equals("org.h2.Driver") )  //FIXME: changeToUrl: if ( _jdbcUrl.startsWith("jdbc:h2:"))
			{
				H2UrlHelper urlHelper = new H2UrlHelper(localJdbcUrl);
				Map<String, String> urlMap = urlHelper.getUrlOptionsMap();
				if (urlMap == null)
					urlMap = new LinkedHashMap<String, String>();

				boolean change = false;

				// Database short names are converted to uppercase for the DATABASE() function, 
				// and in the CATALOG column of all database meta data methods. 
				// Setting this to "false" is experimental. 
				// When set to false, all identifier names (table names, column names) are case 
				// sensitive (except aggregate, built-in functions, data types, and keywords).
				if ( ! urlMap.containsKey("DATABASE_TO_UPPER") )
				{
					change = true;
					_logger.info("H2 URL add option: DATABASE_TO_UPPER=false");
					urlMap.put("DATABASE_TO_UPPER", "false");
				}
				// Also consider: IGNORECASE and CASE_INSENSITIVE_IDENTIFIERS

				// This is a test to see if H2 behaves better with AseTune
				// Since AseTune only *writes* to the database... we do not need to ReUseSpace (nothing gets deleted)
				// and the hope is that the function MVStore.java - freeUnusedChunks() wont get called
				// It seems to be the cleanup that causes us problem...
// This made the files *much* bigger... So I had to turn REUSE_SPACE=true (which is the default) back on again 
//				if ( ! urlMap.containsKey("REUSE_SPACE") )
//				{
//					change = true;
//					_logger.info("H2 URL add option: REUSE_SPACE=FALSE");
//					urlMap.put("REUSE_SPACE",  "FALSE");
//				}
				if ( ! urlMap.containsKey("REUSE_SPACE") )
				{
					String h2ReuseSpace = getConfig().getProperty("dbxtune.h2.REUSE_SPACE", null);
					if (h2ReuseSpace != null)
					{
						h2ReuseSpace = h2ReuseSpace.toUpperCase().trim();
						if (h2ReuseSpace.equals("TRUE") || h2ReuseSpace.equals("FALSE"))
						{
							change = true;
							_logger.info("H2 URL add option: REUSE_SPACE=" + h2ReuseSpace);
							urlMap.put("REUSE_SPACE",  h2ReuseSpace);
						}
						else
						{
							_logger.warn("H2 URL OPTION 'dbxtune.h2.reuseSpace' must be 'TRUE' or 'FALSE'. the passed option was '" + h2ReuseSpace + "'.");
						}
					}
				}
				if ( ! urlMap.containsKey("REUSE_SPACE") )
				{
					change = true;
					_logger.info("H2 URL add option: REUSE_SPACE=FALSE");
					_logger.info("#########################################################");
					_logger.info("H2, option 'REUSE_SPACE=FALSE' means that A LOT MORE disk space will be used for database storage (default is REUSE_SPACE=TRUE). But less CPU/IO will be done (due to 'DB garbage cleanup' is disabled). Note: this is a temporary workaround until H2 becomes better at this. The DB Size will be 'shrinked' (by shutdown defrag) when a database 'rollover' happens at midnight, when a new database will be created.");
					_logger.info("#########################################################");
					
					urlMap.put("REUSE_SPACE",  "FALSE");
				}

				// This property is only used when using the MVStore storage engine. How long to retain old, persisted data, in milliseconds. 
				// The default is 45000 (45 seconds), 0 means overwrite data as early as possible. 
				// It is assumed that a file system and hard disk will flush all write buffers within this time. 
				// Using a lower value might be dangerous, unless the file system and hard disk flush the buffers earlier. 
				// To manually flush the buffers, use CHECKPOINT SYNC, however please note that according to various tests this 
				// does not always work as expected depending on the operating system and hardware.
				//
				// Admin rights are required to execute this command, as it affects all connections. 
				// This command commits an open transaction in this connection. This setting is persistent. 
				// This setting can be appended to the database URL: jdbc:h2:test;RETENTION_TIME=0
				if ( ! urlMap.containsKey("RETENTION_TIME") )
				{
//					int h2RetentionTime = getConfig().getIntProperty("dbxtune.h2.RETENTION_TIME", -1); // default 10 minutes
					int h2RetentionTime = getConfig().getIntProperty("dbxtune.h2.RETENTION_TIME", 45_000); // This is the H2 DEFAULT value
//TODO: set this to 45_000 but right now we seems to have a problem so REVERT back to what we know "worked"
//					int h2RetentionTime = getConfig().getIntProperty("dbxtune.h2.RETENTION_TIME", 600_000); // default 10 minutes
					if (h2RetentionTime > -1) // set to -1 to disable this option
					{
						change = true;
						_logger.info("H2 URL add option: RETENTION_TIME=" + h2RetentionTime);
						urlMap.put("RETENTION_TIME",  Integer.toString(h2RetentionTime));
					}
				}
				

				// If we want to bump up the cache... Default is 64M per GB the JVM has
				if ( ! urlMap.containsKey("CACHE_SIZE") )
				{
					int h2CacheInMb = getConfig().getIntProperty(PROPKEY_h2CacheSizeInMb, DEFAULT_h2CacheSizeInMb);
					if (h2CacheInMb > 0)
					{
    					int h2CacheInKb = h2CacheInMb * 1024;
    					change = true;
    					_logger.info("H2 URL add option: CACHE_SIZE=" + h2CacheInKb);
    					urlMap.put("CACHE_SIZE",  h2CacheInKb + "");
					}
				}

				// The maximum time in milliseconds used to compact a database when closing.
				if ( ! urlMap.containsKey("MAX_COMPACT_TIME") )
				{
					change = true;
					_logger.info("H2 URL add option: MAX_COMPACT_TIME=2000");
					urlMap.put("MAX_COMPACT_TIME",  "2000");
				}

				// in H2 1.4 LOB Compression is done via an URL Option
				if ( ! urlMap.containsKey("COMPRESS") )
				{
					change = true;
					_logger.info("H2 URL add option: COMPRESS=TRUE");
					urlMap.put("COMPRESS",  "TRUE");
				}

				// AutoServer mode
//				if ( ! urlMap.containsKey("AUTO_SERVER") )
//				{
//					change = true;
//					_logger.info("H2 URL add option: AUTO_SERVER=TRUE");
//					urlMap.put("AUTO_SERVER",  "TRUE");
//				}

				// WRITE_DELAY mode, hopefully this will help to shorten commit time, and we don't really need the durability...
				// Maybe MVStore has some more specific options RETENTION_TIME... may be something to look at
				if ( ! urlMap.containsKey("WRITE_DELAY") )
				{
//					int h2WriteDelay = getConfig().getIntProperty("dbxtune.h2.WRITE_DELAY", -1);
					int h2WriteDelay = getConfig().getIntProperty(PROPKEY_h2WriteDelay, DEFAULT_h2WriteDelay);
//					int h2WriteDelay = getConfig().getIntProperty("dbxtune.h2.WRITE_DELAY", 30_000);
//TODO: set this to 2_000 but right now we seems to have a problem so REVERT back to what we know "worked"
					if (h2WriteDelay > -1) // set to -1 to disable this option
					{
						change = true;
						_logger.info("H2 URL add option: WRITE_DELAY=" + h2WriteDelay);
						urlMap.put("WRITE_DELAY",  h2WriteDelay + "");
					}
				}

				// Check 'dbxtune.h2.url.extra'... and get values in the format: KEY1=val; KEY2=val
				Map<String, String> h2UrlExtraMap = StringUtil.parseCommaStrToMap(getConfig().getProperty(PROPKEY_h2UrlExtra, DEFAULT_h2UrlExtra), "=", ";");
				if ( ! h2UrlExtraMap.isEmpty() )
				{
					for (Entry<String, String> entry : h2UrlExtraMap.entrySet())
					{
						change = true;
						String key = entry.getKey();
						String val = entry.getValue();
						String oldVal = urlMap.get(key);
						_logger.info("H2 URL add option: " + key + "=" + val + (oldVal == null ? "" : "  (overriding previous value: " + oldVal + ")") );
						urlMap.put(key, val);
					}
				}

				// DATABASE_EVENT_LISTENER mode
//				if ( ! urlMap.containsKey("DATABASE_EVENT_LISTENER") )
//				{
//					change = true;
//					_logger.info("H2 URL add option: DATABASE_EVENT_LISTENER=" + H2DatabaseEventListener.class.getName());
//					urlMap.put("DATABASE_EVENT_LISTENER",  "'" + H2DatabaseEventListener.class.getName() + "'");
//				}

				// DB_CLOSE_ON_EXIT = if we have our of SHUTDOWN hook thats closing H2
				boolean isShutdownHookInstalled = System.getProperty("dbxtune.isShutdownHookInstalled", "false").trim().equalsIgnoreCase("true");
				if (isShutdownHookInstalled)
				{
					if ( ! urlMap.containsKey("DB_CLOSE_ON_EXIT") )
					{
						change = true;
						_logger.info("H2 URL add option: DB_CLOSE_ON_EXIT=false  (due to isShutdownHookInstalled=" + isShutdownHookInstalled + ")");
						urlMap.put("DB_CLOSE_ON_EXIT", "FALSE");
					}
				}


				if (change)
				{
					urlHelper.setUrlOptionsMap(urlMap);
					localJdbcUrl = urlHelper.getUrl();
					
					_logger.info("Added some options to the H2 URL. New URL is '" + localJdbcUrl + "'.");
				}
			}
			
			if (_h2CreateNewSpilloverDbOnNextSave && _lastUsedUrl != null)
			{
				// Do: _h2CreateNewSpilloverDbOnNextSave = false
				// AFTER the connection has been done.
				
				String lastUsedUrl = _lastUsedUrl;

				H2UrlHelper urlHelper = new H2UrlHelper(lastUsedUrl);
				if ( ! urlHelper.isUrlTypeFile() )
				{
					_logger.error("SPILL-OVER-DB: H2 database type is not 'file'. Can't create a 'Spill over database'. Trying to reconnect to the old database (or if 'rollover' created a new database, that will be used.).");
					_h2CreateNewSpilloverDbOnNextSave = false;
				}
				else
				{
					// get a new URL for the new "spill-over-db-#"
					// The new filename would be: -SPILL-OVER-DB-#
					// and the '#' will be incremented if one already exists
					localJdbcUrl = getNewH2SpillOverUrl(lastUsedUrl);
					_logger.info("SPILL-OVER-DB: H2 'Spill-over-database' will be created using the URL='" + localJdbcUrl + "'.");

					// Set this early, but also after the connection is made, if it takes a long time to connect...
					_h2NewSpilloverDbCreateTime = System.currentTimeMillis();
				}
			}

			// If the H2 database file is written by an older H2 version: take action (before we try to open it)
			if ( _jdbcUrl.startsWith("jdbc:h2:") && ! h2OldFormatCheck(localJdbcUrl) )
				return null;

//			Connection conn = DriverManager.getConnection(localJdbcUrl, _jdbcUser, _jdbcPasswd);
//			_mainConn = DbxConnection.createDbxConnection(conn);
			// The below connection properties will be used if/when doing reConnect()
			ConnectionProp connProp = new ConnectionProp();
			connProp.setDriverClass(_jdbcDriver);
			connProp.setUsername(_jdbcUser);
			connProp.setPassword(_jdbcPasswd);
			connProp.setUrl(localJdbcUrl);
			connProp.setAppName(Version.getAppName() + "-pcsWriter");
			connProp.setAppVersion(Version.getVersionStr());

			// Now Connect
			long connectStartTime = System.currentTimeMillis();
			_mainConn = DbxConnection.connect(null, connProp);
			String connectTimeStr = TimeUtils.msDiffNowToTimeStr(connectStartTime);

			// H2: log what H2 build created the database, and WARN if it's newer than the running H2 (a downgrade)
			if (_jdbcUrl.startsWith("jdbc:h2:"))
				H2FileFormat.logCreateBuildInfo(_mainConn, localJdbcUrl);

			// Remember the last used URL (in case of H2 spill over database), the _mainConn is null at that time, so we cant use _mainConn.getConnProp().getUrl()
			_lastUsedUrl = localJdbcUrl;
			
			// Remember when we last did this so we can CANCEL any new requests to do so in the near future
			if (_h2CreateNewSpilloverDbOnNextSave)
			{
				_h2NewSpilloverDbCreateTime = System.currentTimeMillis();
				_h2CreateNewSpilloverDbOnNextSave = false;
			}
			
			_logger.info("A Database connection has been opened. connectTime='" + connectTimeStr + "', to URL '" + localJdbcUrl + "', using driver '" + _jdbcDriver + "'.");
			_logger.debug("The connection has property auto-commit set to '" + _mainConn.getAutoCommit() + "'.");

			// DDL Information Capture connection
			if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_ddlInfoStorage_usePrivateConnection, DEFAULT_ddlInfoStorage_usePrivateConnection))
			{
				String appName = Version.getAppName() + "-pcsWriterDdlInfo";
				ConnectionProp cp = new ConnectionProp(connProp);
				cp.setAppName(appName);

				_logger.info("Open a dedicated connection to store 'DDL Information' at '" + cp.getUrl() + "' with application name '" + appName + "'.");
				_ddlStorageConn = DbxConnection.connect(null, cp);
			}

			// SQL Capture connection
			if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_sqlCaptureStorage_usePrivateConnection, DEFAULT_sqlCaptureStorage_usePrivateConnection))
			{
				String appName = Version.getAppName() + "-pcsWriterSqlCap";
				ConnectionProp cp = new ConnectionProp(connProp);
				cp.setAppName(appName);

				_logger.info("Open a dedicated connection to store 'SQL Capture Information' at '" + cp.getUrl() + "' with application name '" + appName + "'.");
				_sqlCaptureStorageConn = DbxConnection.connect(null, cp);
			}

			// Write info about what JDBC driver we connects via.
			if ( ! _jdbcDriverInfoHasBeenWritten )
			{
            	_jdbcDriverInfoHasBeenWritten = true;

            	if (_logger.isDebugEnabled()) 
                {
    				_logger.debug("The following drivers have been loaded:");
    				Enumeration<Driver> drvEnum = DriverManager.getDrivers();
    				while( drvEnum.hasMoreElements() )
    				{
    					_logger.debug("    " + drvEnum.nextElement().toString());
    				}
    			}
    			
            	DatabaseMetaData dbmd = _mainConn.getMetaData();
				if (dbmd != null)
				{
					String getDriverName             = "-";
					String getDriverVersion          = "-";
					int    getDriverMajorVersion     = -1;
					int    getDriverMinorVersion     = -1;
					int    getJDBCMajorVersion       = -1;
					int    getJDBCMinorVersion       = -1;

					String getDatabaseProductName    = "-";
					String getDatabaseProductVersion = "-";
					int    getDatabaseMajorVersion   = -1;
					int    getDatabaseMinorVersion   = -1;

//					String getIdentifierQuoteString  = "\"";

					try	{ getDriverName             = dbmd.getDriverName();             } catch (Throwable ignore) {}
					try	{ getDriverVersion          = dbmd.getDriverVersion();          } catch (Throwable ignore) {}
					try	{ getDriverMajorVersion     = dbmd.getDriverMajorVersion();     } catch (Throwable ignore) {}
					try	{ getDriverMinorVersion     = dbmd.getDriverMinorVersion();     } catch (Throwable ignore) {}
					try	{ getJDBCMajorVersion       = dbmd.getJDBCMajorVersion();       } catch (Throwable ignore) {}
					try	{ getJDBCMinorVersion       = dbmd.getJDBCMinorVersion();       } catch (Throwable ignore) {}

					try	{ getDatabaseProductName    = dbmd.getDatabaseProductName();    } catch (Throwable ignore) {}
					try	{ getDatabaseProductVersion = dbmd.getDatabaseProductVersion(); } catch (Throwable ignore) {}
					try	{ getDatabaseMajorVersion   = dbmd.getDatabaseMajorVersion();   } catch (Throwable ignore) {}
					try	{ getDatabaseMinorVersion   = dbmd.getDatabaseMinorVersion();   } catch (Throwable ignore) {}

//					try	{ getIdentifierQuoteString  = dbmd.getIdentifierQuoteString();  } catch (Throwable ignore) {}

					_logger.info("Connected using JDBC driver Name='" + getDriverName
							+ "', Version='"          + getDriverVersion
							+ "', MajorVersion='"     + getDriverMajorVersion
							+ "', MinorVersion='"     + getDriverMinorVersion
							+ "', JdbcMajorVersion='" + getJDBCMajorVersion
							+ "', JdbcMinorVersion='" + getJDBCMinorVersion
							+ "'.");
					_logger.info("Connected to Database Product Name='" + getDatabaseProductName
							+ "', Version='"      + getDatabaseProductVersion
							+ "', MajorVersion='" + getDatabaseMajorVersion
							+ "', MinorVersion='" + getDatabaseMinorVersion
							+ "'.");

					// Set what type of database we are connected to.
					setDatabaseProductName(getDatabaseProductName == null ? "" : getDatabaseProductName);

//					// Get and set the QuotedIdentifier Character
//					setQuotedIdentifierChar(getIdentifierQuoteString == null ? "\"" : getIdentifierQuoteString);
				}
			}

			// if H2
			// Set some specific stuff
			if ( DbUtils.DB_PROD_NAME_H2.equals(getDatabaseProductName()) )
			{
				_logger.info("Do H2 Specific settings for the database.");
				setH2SpecificSettings(_mainConn);
				setH2SpecificSettings(_ddlStorageConn);
				setH2SpecificSettings(_sqlCaptureStorageConn);
				
				// Get H2 Configuration/Settings
				Map<String, String> configMap = getH2Settings(_mainConn);
				_logger.info("H2 Configuration/Settings: " + configMap);
				
				// Write H2 Configuration to "Service File"
				boolean writeDbxTuneServiceFile = true;
				if (writeDbxTuneServiceFile)
				{
					Configuration conf = Configuration.getInstance(DbxTune.DBXTUNE_NOGUI_INFO_CONFIG);
					if (conf.hasFileAndExists())
					{
						conf.setProperty("pcs.last.h2.config", configMap + "");
						
						conf.save(true);
					}
				}

				// instantiate a small H2 Performance Counter Collector
//				H2WriterStat h2stat = new H2WriterStat(new H2WriterStat.DbxTuneH2PerfCounterConnectionProvider());
				H2WriterStat h2stat = new H2WriterStat(new ConnectionProvider()
				{
					@Override
					public DbxConnection getConnection()
					{
						// NOTE: Will this work if the _mainConn is already in use...
						return _mainConn;
					}

					@Override
					public DbxConnection getNewConnection(String appname)
					{
						throw new RuntimeException("getNewConnection(appname): -NOT-IMPLEMENTED-");
					}
				});
				H2WriterStat.setInstance(h2stat);
			}

			// if ASE, turn off error message like: Scale error during implicit conversion of NUMERIC value '1.2920528650283813' to a NUMERIC field.
			// or fix the actual values to be more correct when creating graph data etc.
			if ( DbUtils.DB_PROD_NAME_SYBASE_ASE.equals(getDatabaseProductName()) )
			{
				_logger.info("Do Sybase ASE Specific settings for the database.");
				setAseSpecificSettings(_mainConn);
				setAseSpecificSettings(_ddlStorageConn);
				setAseSpecificSettings(_sqlCaptureStorageConn);
			}

			// GET information already stored in the DDL Details storage
			populateDdlDetailesCache();
			
			// Start any services that depended on open() to complete
			startServices();
		}
		catch (SQLException ev)
		{
			SQLException originException = ev;

			// Check for severe problems
//			isSevereProblem(_mainConn, ev); // we do this here instead...

			boolean h2IsServerAlreadyRunning = false;
			
			StringBuffer sb = new StringBuffer();
			while (ev != null)
			{
				// DATABASE_ALREADY_OPEN_1 = 90020
				if (ev.getErrorCode() == 90020)
					h2IsServerAlreadyRunning = true;

				sb.append( "\n" );
				sb.append("ErrorCode=").append( ev.getErrorCode() ).append(", ");
				sb.append("SQLState=" ).append( ev.getSQLState()  ).append(", ");
				sb.append("Message="  ).append( ev.getMessage()   );
				ev = ev.getNextException();
			}
			_logger.error("Problems when connecting to a datastore Server. " + sb.toString(), originException);
			_mainConn = closeConn(_mainConn);
			_ddlStorageConn = closeConn(_ddlStorageConn);;
			_sqlCaptureStorageConn = closeConn(_sqlCaptureStorageConn);;

			// IF H2, make special things
			if ( _jdbcDriver.equals("org.h2.Driver") && _mainConn != null)
			{
				// Try to close ALL H2 servers, many might be active due to AUTO_SERVER=true
				if (h2IsServerAlreadyRunning)
				{
					// param 1: 0 = all servers
					// param 3: 0 = SHUTDOWN_NORMAL, 1 = SHUTDOWN_FORCE
					TcpServer.stopServer(0, _jdbcPasswd, 1);
				}
			}

			// IF H2, make special things
			if (_jdbcUrl.startsWith("jdbc:h2:"))
			{
				// Message:   Unsupported database file version or invalid file header in file "C:/Users/goran/.dbxtune/dbxc/data/PROD_A1_ASE.mv.db" [90048-240]
				// SQLState:  90048
				// ErrorCode: 90048
				// Trying to open an earlier DB File of H2 Version
				// Note: normally this is caught earlier by h2OldFormatCheck(), before we try to connect
				if (originException.getErrorCode() == 90048 || originException.getMessage().contains("Unsupported database file version"))
				{
					File dbFile = new H2UrlHelper(_lastUsedUrl != null ? _lastUsedUrl : _jdbcUrl).getDbFile();
					h2OldFormatShutdown(dbFile, "Shutdown Requested from H2_UNSUPPORTED_DB_FEIL_VERSION(90048), url='" + _jdbcUrl + "', errors='" + originException.getMessage() + "'.");
				}
			}
		}
		catch (Exception ev)
		{
			_logger.error("openConnection", ev);
			_mainConn = closeConn(_mainConn);
			_ddlStorageConn = closeConn(_ddlStorageConn);;
			_sqlCaptureStorageConn = closeConn(_sqlCaptureStorageConn);;
		}
		finally
		{
			_connStatus_inProgress = false;
		}
		
		return _mainConn;
	}

	/** Set when a shutdown has been requested due to an old H2 file format (so we only request it once) */
	private boolean _h2OldFormatShutdownRequested = false;

	/**
	 * Check if the H2 database file is written by an older H2 version (that the current H2 can't read), <b>before</b> we try to open it.
	 * <p>
	 * What to do is decided by property 'PersistWriterJdbc.h2.oldFormat.action' (default COPY_UPGRADE).
	 * <ul>
	 *   <li>COPY_UPGRADE: copy the database into a new file (see {@link H2DbFileUpgrader}), if that fails: same as ERROR</li>
	 *   <li>ERROR: log and shutdown</li>
	 * </ul>
	 * Other properties: PersistWriterJdbc.h2.oldFormat.keepBackup (default false = delete the original after a successful verify),
	 * spaceFactor, spaceMarginMb, jar.format.N
	 *
	 * @return true if it's OK to continue and open the database, false if we should NOT open it
	 */
	private boolean h2OldFormatCheck(String localJdbcUrl)
	{
		H2UrlHelper urlHelper = new H2UrlHelper(localJdbcUrl);
		if ( ! urlHelper.isUrlTypeFile() )
			return true;

		File dbFile = urlHelper.getDbFile(); // null if it do not exist (a new database will be created)
		if (dbFile == null || ! H2FileFormat.needsUpgrade(dbFile))
			return true;

		_logger.warn(H2FileFormat.describe(dbFile));

		Configuration conf = Configuration.getCombinedConfiguration();
		OldFormatAction action = H2FileFormat.parseAction(conf.getProperty(PROPKEY_h2OldFormatAction), DEFAULT_h2OldFormatAction);
		String reason = "H2 database file '" + dbFile + "' has format " + H2FileFormat.readFormat(dbFile) + ", which can't be read by H2 " + H2FileFormat.getCurrentH2Version() + ".";
		switch (action)
		{
		case COPY_UPGRADE:
		{
			_logger.info("Upgrading the H2 recording '" + dbFile + "' (size " + StringUtil.bytesToHuman(dbFile.length()) + ") by copying it into a new file. The collector start is delayed while copying.");

			H2DbFileUpgrader.Options opt = H2DbFileUpgrader.Options.fromConfig(conf, PROPKEY_h2OldFormatPrefix, DEFAULT_h2OldFormatKeepBackup);
			opt.user   = _jdbcUser;
			opt.passwd = _jdbcPasswd;

			H2DbFileUpgrader.Result res = H2DbFileUpgrader.upgrade(dbFile, DbType.DBXTUNE_RECORDING, opt);
			if (res.isOk())
				return true;

			reason += " The upgrade FAILED (" + res.status + "): " + res.message;
			break;
		}

		case ERROR:
		default:
			break;
		}

		h2OldFormatShutdown(dbFile, "Shutdown Requested: " + reason);
		return false;
	}

	/**
	 * Log what to do, and request a shutdown of the collector (only once)
	 */
	private void h2OldFormatShutdown(File dbFile, String reason)
	{
		String fileStr = dbFile == null ? "-unknown-" : dbFile.getAbsolutePath();

		_logger.error("============================================================================");
		_logger.error("== The H2 Database file is created with an earlier version of H2 ==");
		_logger.error("============================================================================");
		_logger.error("== File:            " + fileStr);
		if (dbFile != null)
			_logger.error("== File format:     " + H2FileFormat.readFormat(dbFile) + ", current H2 " + H2FileFormat.getCurrentH2Version() + " reads format " + H2FileFormat.getCurrentFormatReadMin() + "-" + H2FileFormat.getCurrentFormatReadMax());
		_logger.error("== Reason:          " + reason);
		_logger.error("== Property:        " + PROPKEY_h2OldFormatAction + " (" + OldFormatAction.COPY_UPGRADE + " = upgrade automatically at start, " + OldFormatAction.ERROR + " = stop)");
		_logger.error("== ACTION: Upgrade the recording manually, and start the collector again:");
		_logger.error("==         dbxtune.sh h2upgrade -f '" + fileStr + "' -e");
		_logger.error("==     Or: Move *todays* recording away (a new recording will be started):");
		if (dbFile != null)
			_logger.error("==         mv '" + fileStr + "' '" + fileStr + ".h2fmt" + H2FileFormat.readFormat(dbFile) + ".bak'");
		_logger.error("============================================================================");

		if (_h2OldFormatShutdownRequested)
			return;
		_h2OldFormatShutdownRequested = true;

		_logger.info ("Requesting a 'shutdown' since we can't continue with the old H2 database version...");

		// Stop the collector...
		Configuration shutdownConfig = new Configuration();
		shutdownConfig.setProperty("h2.shutdown.type", H2ShutdownType.DEFAULT.toString());  // NORMAL, IMMEDIATELY, COMPACT, DEFRAG

		boolean doRestart = false;
		ShutdownHandler.shutdown(reason, doRestart, shutdownConfig);
	}

	private DbxConnection closeConn(DbxConnection conn)
	{
		if (conn == null)
			return null;

		try { conn.close(); }
		catch (Exception ignore) {}
		return null;
	}


	private void setH2SpecificSettings(DbxConnection conn)
	throws SQLException
	{
		if (conn == null)
			return;

		boolean logExtraInfo = _mainConn == conn;
		
		// Sets the size of the cache in KB (each KB being 1024 bytes) for the current database. 
		// The default value is 16384 (16 MB). The value is rounded to the next higher power 
		// of two. Depending on the virtual machine, the actual memory required may be higher.
		//dbExecSetting(conn, "SET CACHE_SIZE int", logExtraInfo);

		// Sets the compression algorithm for BLOB and CLOB data. Compression is usually slower, 
		// but needs less disk space. LZF is faster but uses more space.
		// Admin rights are required to execute this command, as it affects all connections. 
		// This command commits an open transaction. This setting is persistent.
		// SET COMPRESS_LOB { NO | LZF | DEFLATE }
//		dbExecSetting(conn, "SET COMPRESS_LOB DEFLATE", logExtraInfo); // This is NOT available in H2 Version: 2.1.x

		// Sets the default lock timeout (in milliseconds) in this database that is used for 
		// the new sessions. The default value for this setting is 1000 (one second).
		// Admin rights are required to execute this command, as it affects all connections. 
		// This command commits an open transaction. This setting is persistent.
		// SET DEFAULT LOCK_TIMEOUT int
		dbExecSetting(conn, "SET DEFAULT_LOCK_TIMEOUT 30000", logExtraInfo);

		// If IGNORECASE is enabled, text columns in newly created tables will be 
		// case-insensitive. Already existing tables are not affected. 
		// The effect of case-insensitive columns is similar to using a collation with 
		// strength PRIMARY. Case-insensitive columns are compared faster than when 
		// using a collation. String literals and parameters are however still considered 
		// case sensitive even if this option is set.
		// Admin rights are required to execute this command, as it affects all connections. 
		// This command commits an open transaction. This setting is persistent. 
		// This setting can be appended to the database URL: jdbc:h2:test;IGNORECASE=TRUE
		// SET IGNORECASE { TRUE | FALSE }
		//dbExecSetting(conn, "SET IGNORECASE TRUE", logExtraInfo);

		// Sets the transaction log mode. The values 0, 1, and 2 are supported, 
		// the default is 2. This setting affects all connections.
		// LOG 0 means the transaction log is disabled completely. It is the fastest mode, 
		//       but also the most dangerous: if the process is killed while the database is open
		//       in this mode, the data might be lost. It must only be used if this is not a 
		//       problem, for example when initially loading a database, or when running tests.
		// LOG 1 means the transaction log is enabled, but FileDescriptor.sync is disabled. 
		//       This setting is about half as fast as with LOG 0. This setting is useful if 
		//       no protection against power failure is required, but the data must be protected 
		//       against killing the process.
		// LOG 2 (the default) means the transaction log is enabled, and FileDescriptor.sync 
		//       is called for each checkpoint. This setting is about half as fast as LOG 1. 
		//       Depending on the file system, this will also protect against power failure 
		//       in the majority if cases.
		// Admin rights are required to execute this command, as it affects all connections. 
		// This command commits an open transaction. This setting is not persistent. 
		// This setting can be appended to the database URL: jdbc:h2:test;LOG=0
		// SET LOG int
		//dbExecSetting(conn, "SET LOG 1", logExtraInfo);

		// Sets the maximum size of an in-place LOB object. LOB objects larger that this size 
		// are stored in a separate file, otherwise stored directly in the database (in-place). 
		// The default max size is 1024. This setting has no effect for in-memory databases.
		// Admin rights are required to execute this command, as it affects all connections. 
		// This command commits an open transaction. This setting is persistent.
		// SET MAX_LENGTH_INPLACE_LOB int
		//dbExecSetting(conn, "SET MAX_LENGTH_INPLACE_LOB 4096", logExtraInfo);

		// Set the query timeout of the current session to the given value. The timeout is 
		// in milliseconds. All kinds of statements will throw an exception if they take 
		// longer than the given value. The default timeout is 0, meaning no timeout.
		// This command does not commit a transaction, and rollback does not affect it.
		// SET QUERY_TIMEOUT int
		dbExecSetting(conn, "SET QUERY_TIMEOUT 30000", logExtraInfo);

		// Sets the trace level for file the file or system out stream. Levels are: 0=off, 
		// 1=error, 2=info, 3=debug. The default level is 1 for file and 0 for system out. 
		// To use SLF4J, append ;TRACE_LEVEL_FILE=4 to the database URL when opening the database.
		// This setting is not persistent. Admin rights are required to execute this command, 
		// as it affects all connections. This command does not commit a transaction, 
		// and rollback does not affect it. This setting can be appended to the 
		// database URL: jdbc:h2:test;TRACE_LEVEL_SYSTEM_OUT=3
		// SET { TRACE_LEVEL_FILE | TRACE_LEVEL_SYSTEM_OUT } int
		//dbExecSetting(conn, "", logExtraInfo);

		// 
		//dbExec(conn, "", logExtraInfo);

		// MAX_MEMORY_ROWS
		// The maximum number of rows in a result set that are kept in-memory. 
		// If more rows are read, then the rows are buffered to disk. 
		// The default is 40000 per GB of available RAM.
		// 
		// Admin rights are required to execute this command, as it affects all connections. 
		// This command commits an open transaction in this connection. This setting is persistent. It has no effect for in-memory databases.
		//
		// Example: SET MAX_MEMORY_ROWS 1000
		// 
		dbExecSetting(conn, "SET MAX_MEMORY_ROWS 2500", logExtraInfo);
	}

	private Map<String, String> getH2Settings(DbxConnection conn)
	{
		Map<String, String> map = new LinkedHashMap<>();

//		String sql = "select [NAME], [VALUE] from [INFORMATION_SCHEMA].[SETTINGS] order by [NAME]";
		String sql = "select [SETTING_NAME], [SETTING_VALUE] from [INFORMATION_SCHEMA].[SETTINGS] order by [SETTING_NAME]";
		sql = conn.quotifySqlString(sql);
		
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while(rs.next())
			{
				String key = rs.getString(1);
				String val = rs.getString(2);

				if (val == null)
					val = "NULL";
				val = val.trim();
				
				map.put(key, val);
			}
		}
		catch(SQLException ex)
		{
			_logger.info("Problems getting H2 Settings/Config. Caught: " + ex);
		}
		
		return map;
	}


	private void setAseSpecificSettings(DbxConnection conn)
	throws Exception
	{
		if (conn == null)
			return;

		boolean logExtraInfo = _mainConn == conn;
		
		// for Better/other Performance: lets reconnect, using an alternate URL
		// DYNAMIC_PREPARE=true  or  ENABLE_BULK_LOAD=true
		Configuration conf = Configuration.getCombinedConfiguration();
		boolean aseDynamicPrepare = conf.getBooleanProperty(PROPKEY_BASE + "ase.option.DYNAMIC_PREPARE",  true);
		boolean aseEnableBulkLoad = conf.getBooleanProperty(PROPKEY_BASE + "ase.option.ENABLE_BULK_LOAD", false);

//		// use BULK_LOAD over DYNAMIC_PREPARE
//		if (aseEnableBulkLoad)
//			aseDynamicPrepare = false;

		if (aseDynamicPrepare || aseEnableBulkLoad)
		{
			String localJdbcUrl = conn.getConnProp().getUrl();
			AseUrlHelper urlHelper = AseUrlHelper.parseUrl(localJdbcUrl);
			Map<String, String> urlMap = urlHelper.getUrlOptionsMap();
			if (urlMap == null)
				urlMap = new LinkedHashMap<String, String>();

			boolean change = false;

			// DYNAMIC_PREPARE
			if ( aseDynamicPrepare && ! urlMap.containsKey("DYNAMIC_PREPARE") )
			{
				change = true;
				_logger.info("ASE URL add option: DYNAMIC_PREPARE=true");
				_logger.info("Setting '" + PROPKEY_cachePreparedStatements + "' to 'true' when DYNAMIC_PREPARE is enabled. This means most SQL PreparedStatements (and the server side lightweight stored procedure) in the Writer is reused. And the statements are not closed when pstmnt.close() is called.");
				
				_cachePreparedStatements = true;
				urlMap.put("DYNAMIC_PREPARE", "true");
			}

//			// ENABLE_BULK_LOAD
//			if ( aseEnableBulkLoad && ! urlMap.containsKey("ENABLE_BULK_LOAD") )
//			{
//				change = true;
//				_logger.info("ASE URL add option: ENABLE_BULK_LOAD=true");
//				urlMap.put("ENABLE_BULK_LOAD", "true");
//			}

			if (change)
			{
				urlHelper.setUrlOptionsMap(urlMap);
				localJdbcUrl = urlHelper.getUrl();
				
				_logger.info("Closing ASE connection, Now that I know It's ASE, I want to add specific URL options for load performance.");
				try { conn.close(); } catch(SQLException ignore) {}

				_logger.info("Added some options to the ASE URL. New URL is '" + localJdbcUrl + "'.");
				// Set the new URL for the connection to be made.
				conn.getConnProp().setUrl(localJdbcUrl);

				// do the connect again.
				_logger.info("Re-connecting to ASE after fixing the URL options. New URL is '" + localJdbcUrl + "'.");
//				_mainConn = DriverManager.getConnection(localJdbcUrl, _jdbcUser, _jdbcPasswd);
				conn.reConnect(null);
			}
		}
		
		// now, set various OPTIONS, using SQL statements
		_logger.debug("Connected to ASE, do some specific settings 'set arithabort numeric_truncation off'.");
		dbExecSetting(conn, "set arithabort numeric_truncation off ", logExtraInfo);

		// only 15.0 or above is supported
		long srvVersion = conn.getDbmsVersionNumber();
		if (srvVersion < Ver.ver(15,0))
		{
			String msg = "The PCS storage is ASE Version '" + Ver.versionNumToStr(srvVersion) + "', which is NOT a good idea. This since it can't handle table names longer than 30 characters and the PCS uses longer name. There for I only support ASE 15.0 or higher for the PCS storage. I recommend to use H2 database as the PCS instead (http://www.h2database.com), which is included in the " + Version.getAppName() + " package.";
			_logger.error(msg);

			boolean force = true; // Force close, will set various connections to NULL which is required by: MainFrame.getInstance().action_disconnect()
			boolean dueToDatabaseRollover = false;
			String  dailyReportServerName = null;

			close(force, dueToDatabaseRollover, dailyReportServerName);

			Exception ex =  new Exception(msg);
			{
				MainFrame.getInstance().action_disconnect();
				SwingUtils.showErrorMessage("PersistWriterJdbc", msg, ex);
			}
			throw ex;
		}

		// Get current dbname, if master, then do not allow...
		String dbname = conn.getCatalog();
		if ("master".equals(dbname))
		{
			String msg = "Current ASE Database is '" + dbname + "'. " + Version.getAppName() + " does NOT support storage off Performance Counters in the '" + dbname + "' database.";
			_logger.error(msg);

			boolean force = true; // Force close, will set various connections to NULL which is required by: MainFrame.getInstance().action_disconnect()
			boolean dueToDatabaseRollover = false;
			String  dailyReportServerName = null;

			close(force, dueToDatabaseRollover, dailyReportServerName);

			Exception ex =  new Exception(msg);
			if (DbxTune.hasGui())
			{
				MainFrame.getInstance().action_disconnect();
				SwingUtils.showErrorMessage("PersistWriterJdbc", msg, ex);
			}
			throw ex;
		}

		if (srvVersion < Ver.ver(15,0))
		{
			_logger.debug("Connected to ASE (above 15.0), do some specific settings 'set delayed_commit on'.");
			dbExecSetting(_mainConn, "set delayed_commit on ", logExtraInfo);
		}

		int asePageSize = AseConnectionUtils.getAsePageSize(_mainConn);
		if (asePageSize < 4096)
		{
			_logger.warn("The ASE Servers Page Size is '" + asePageSize + "', to the connected server version '" + Ver.versionNumToStr(srvVersion) + "', which is probably NOT a good idea. The PCS storage will use rows wider than that... which will be reported as errors. However I will let this continue. BUT you can just hope for the best.");
		}
	}


	/**
	 * Get the JDBC Connection used to store data in the database.<br>
	 * NOTE: This might be dangerous to use (especially for long running queries), since it will potentially block the Storage Thread from working (if you use the connection at the same time as the Storge Thread)
	 * @return
	 */
	public DbxConnection getStorageConnection()
	{
		return _mainConn;
	}

	/**
	 * Returns true when the writer is configured to roll to a new H2 database
	 * at each date boundary (i.e. the JDBC URL contains a rolling {@code ${DATE}} variable).
	 */
	public boolean isH2DateRolling()
	{
		return _h2NewDbOnDateChange;
	}

	/**
	 * Formats the given date using the same date-key pattern the writer uses for
	 * database file naming (e.g. {@code "2026-03-14"} or {@code "2026-03-14_06.00"}).
	 *
	 * @param  date  the date to format
	 * @return       formatted date string, or null if date rolling is not active
	 */
	public String formatDateKeyForDbRecording(java.util.Date date)
	{
		if (!_h2NewDbOnDateChange) 
			return null;

		return new SimpleDateFormat(_h2DbDateParseFormat).format(date);
	}

	/**
	 * Returns the date key of the currently open H2 database
	 * (e.g. {@code "2026-03-20"} for a daily-rolling database).
	 * Returns null when date rolling is not active or the first sample has not yet been written.
	 */
	public String getCurrentRecordingDatabaseDateKey()
	{
		return _h2LastDateChange;
	}

	/**
	 * Opens a new <em>read-only</em> DbxConnection to the H2 database file that corresponds
	 * to the given date. The caller is responsible for closing the returned connection when done.
	 * <p>
	 * Returns {@code null} when:
	 * <ul>
	 *   <li>date-based rolling is not active ({@code h2NewDbOnDateChange=false}),</li>
	 *   <li>the current database URL cannot be adapted to the requested date,</li>
	 *   <li>the target {@code .mv.db} file does not exist on disk, or</li>
	 *   <li>the JDBC connection cannot be established.</li>
	 * </ul>
	 * <p>
	 * The {@code ;ACCESS_MODE_DATA=r} option is appended to the JDBC URL to open H2 in
	 * read-only mode, preventing any accidental writes to the historical database.
	 *
	 * @param  date  the target date / sample timestamp
	 * @return       a read-only DbxConnection, or null
	 * @throws Exception if the JDBC driver cannot be loaded or the connection fails
	 */
	public DbxConnection openHistoricalConnection(java.util.Date date) throws Exception
	{
		if (!_h2NewDbOnDateChange)     return null;
		if (_h2LastDateChange == null) return null;

		// _lastUsedUrl is the fully-substituted URL (date already resolved in the string).
		// Fall back to asking the live connection's metadata if _lastUsedUrl is somehow null.
		String currentUrl = _lastUsedUrl;
		if (currentUrl == null && _mainConn != null)
		{
			try { currentUrl = _mainConn.getMetaData().getURL(); }
			catch (Exception ex) { return null; }
		}
		if (currentUrl == null) return null;

		String newDateStr = new java.text.SimpleDateFormat(_h2DbDateParseFormat).format(date);

		// Safety check: if the current date key is not in the URL, we cannot substitute it
		if (!currentUrl.contains(_h2LastDateChange))
		{
			_logger.warn("openHistoricalConnection: Cannot locate current date key '" + _h2LastDateChange
					+ "' in URL '" + currentUrl + "'. Cannot derive historical URL.");
			return null;
		}

		String histUrl = currentUrl.replace(_h2LastDateChange, newDateStr);

		// Verify the .mv.db file exists BEFORE connecting.
		// Without this check, H2 would silently CREATE a new (empty) database at that path.
		H2UrlHelper urlHelper = new H2UrlHelper(histUrl);
		java.io.File dbFile = urlHelper.getDbFile();
		if (dbFile == null || !dbFile.exists())
		{
			_logger.debug("openHistoricalConnection: H2 database file not found for dateKey='"
					+ newDateStr + "', expected file: " + dbFile);
			return null;
		}

		// Append ;ACCESS_MODE_DATA=r so H2 opens the file read-only
		String roUrl = histUrl + ";ACCESS_MODE_DATA=r";

		ConnectionProp connProp = new ConnectionProp();
		connProp.setDriverClass(_jdbcDriver);
		connProp.setUsername(_jdbcUser);
		connProp.setPassword(_jdbcPasswd);
		connProp.setUrl(roUrl);
		connProp.setAppName(Version.getAppName() + "-cmHistoricalReader");

		_logger.info("openHistoricalConnection: Opening read-only connection to historical H2 database."
				+ " dateKey='" + newDateStr + "', file='" + dbFile.getAbsolutePath() + "'");
		return DbxConnection.connect(null, connProp);
	}

	/**
	 * Returns all available H2 date-rolled database date keys, sorted newest-first.
	 * <p>
	 * Scans the directory that contains the currently-active H2 database file for
	 * sibling {@code .mv.db} files that share the same name prefix and suffix but
	 * differ only in the date-key segment.  The current (live) date key is always
	 * included in the result.
	 * <p>
	 * Returns an empty list when:
	 * <ul>
	 *   <li>date rolling is not active ({@code isH2DateRolling() == false}),</li>
	 *   <li>the current date key is not yet known (first sample not yet written), or</li>
	 *   <li>the database directory cannot be listed.</li>
	 * </ul>
	 *
	 * @return sorted (newest first) list of date key strings,
	 *         e.g. {@code ["2026-04-13", "2026-04-12", "2026-04-11"]}
	 */
	public List<String> getAvailableRecordingDatabasesDateKeys()
	{
		List<String> result = new ArrayList<>();

		if (!_h2NewDbOnDateChange)     return result;
		if (_h2LastDateChange == null) return result;

		String currentUrl = _lastUsedUrl;
		if (currentUrl == null && _mainConn != null)
		{
			try { currentUrl = _mainConn.getMetaData().getURL(); }
			catch (Exception ex) 
			{ 
				return result; 
			}
		}

		if (currentUrl == null)
			return result;
		if (!currentUrl.contains(_h2LastDateChange))
			return result;

		H2UrlHelper urlHelper = new H2UrlHelper(currentUrl);
		File dbFile = urlHelper.getDbFile();
		if (dbFile == null) 
			return result;

		File dir = dbFile.getParentFile();
		if (dir == null || !dir.isDirectory()) 
			return result;

		// Derive prefix and suffix that surround the date key in the base filename.
		// For example: "SqlServerTune_PROD_2026-04-13" with dateKey "2026-04-13"
		//   → prefix = "SqlServerTune_PROD_", suffix = ""
		String baseName = dbFile.getName();
		if      (baseName.endsWith(".mv.db")) baseName = baseName.substring(0, baseName.length() - ".mv.db".length());
		else if (baseName.endsWith(".h2.db")) baseName = baseName.substring(0, baseName.length() - ".h2.db".length());

		int dateIdx = baseName.indexOf(_h2LastDateChange);
		if (dateIdx < 0) 
			return result;

		String prefix = baseName.substring(0, dateIdx);
		String suffix = baseName.substring(dateIdx + _h2LastDateChange.length());

		File[] files = dir.listFiles();
		if (files == null) 
			return result;

		for (File f : files)
		{
			String name = f.getName();
			if (!name.endsWith(".mv.db")) 
				continue;
			String base = name.substring(0, name.length() - ".mv.db".length());
			if (!base.startsWith(prefix)) 
				continue;
			if (!suffix.isEmpty() && !base.endsWith(suffix)) 
				continue;

			String dateKey = base.substring(prefix.length(), base.length() - suffix.length());
			if (!dateKey.isEmpty())
				result.add(dateKey);
		}

		Collections.sort(result, Collections.reverseOrder());
		return result;
	}

	private boolean dbExecSetting(DbxConnection conn, String sql, boolean logInfo)
	throws SQLException
	{
		if (logInfo)
			_logger.info(getDatabaseProductName() + ": " + sql);
		return dbExec(conn, sql, true);
	}

	private boolean dbExecNoException(DbxConnection conn, String sql)
	{
		try
		{
			return dbExec(conn, sql, true);
		}
		catch (SQLException e)
		{
			return false;
		}
	}

	private boolean dbExec(DbxConnection conn, String sql)
	throws SQLException
	{
		return dbExec(conn, sql, true);
	}

	private boolean dbExec(DbxConnection conn, String sql, boolean printErrors)
	throws SQLException
	{
		if (_logger.isDebugEnabled())
		{
			_logger.debug("SEND SQL: " + sql);
		}

		try
		{
			Statement s = conn.createStatement();
			s.execute(sql);
			s.close();
		}
		catch(SQLException e)
		{
			if (printErrors)
				_logger.warn("Problems when executing sql statement: " + sql + " SqlException: ErrorCode=" + e.getErrorCode() + ", SQLState=" + e.getSQLState() + ", toString=" + e.toString());
			throw e;
		}

		return true;
	}
	
	private boolean dbDdlExec(DbxConnection conn, List<String> ddlList)
	throws SQLException
	{
		if (ddlList == null)   return false;
		if (ddlList.isEmpty()) return false;
		
		boolean ret = true;
		for (String ddl : ddlList)
		{
			if ( ! dbDdlExec(conn, ddl) )
				ret = false;
		}
		return ret;
	}
	protected boolean dbDdlExec(DbxConnection conn, String sql)
	throws SQLException
	{
		return dbDdlExec(conn, sql, null);
	}
	private boolean dbDdlExec(DbxConnection conn, String sql, String extraInfo)
	throws SQLException
	{
		if (StringUtil.hasValue(extraInfo))
		{
			_logger.info(extraInfo);
		}

		if (_logger.isDebugEnabled())
		{
			_logger.debug("SEND DDL SQL: " + sql);
		}

		try
		{
			boolean autoCommitWasChanged = false;

			if (conn.getAutoCommit() != true)
			{
				autoCommitWasChanged = true;
				
				// In ASE the above conn.getAutoCommit() does execute 'select @@tranchained' in the ASE
				// Which causes the conn.setAutoCommit(true) -> set CHAINED off
				// to fail with error: Msg 226, SET CHAINED command not allowed within multi-statement transaction
				//
				// In the JDBC documentation it says:
				// NOTE: If this method is called during a transaction, the transaction is committed.
				//
				// So it should be safe to do a commit here, that is what jConnect should have done...
				conn.commit();

				conn.setAutoCommit(true);
			}

			Statement s = conn.createStatement();
			s.setQueryTimeout(0); // Do not timeout on DDL 

			s.execute(sql);
			s.close();

			if (autoCommitWasChanged)
			{
				conn.setAutoCommit(false);
			}
		}
		catch(SQLException e)
		{
			_logger.warn("Problems when executing DDL sql statement: " + sql, e);
			isSevereProblem(conn, e);
			throw e;
		}

		return true;
	}

	/** 
	 * Check if table has been created, if not create it.
	 * @param tabId 
	 * @return True if table was created
	 * @throws SQLException
	 */
	protected boolean checkAndCreateTable(DbxConnection conn, String schemaName, int tabId)
	throws SQLException
	{
		String plainTabName          = getTableName(conn, null      , tabId, null, false);
		String schemaPrefixedTabName = getTableName(conn, schemaName, tabId, null, false);

		// Set a SQL Schema Name Prefix (if 'schemaName' was passed/assigned)
		String schemaPrefix = StringUtil.isNullOrBlank(schemaName) ? "" : "[" + schemaName + "].";

		if ( ! isDdlCreated(plainTabName) )
		{
			// Obtain a DatabaseMetaData object from our current connection        
//			DatabaseMetaData dbmd = conn.getMetaData();
	
//			ResultSet rs = dbmd.getColumns(null, null, tabName, "%");
//			boolean tabExists = rs.next();
//			rs.close();
			Set<String> colNames = DbUtils.getColumnNames(conn, schemaName, plainTabName);
			boolean tabExists = !colNames.isEmpty();

			if( tabExists )
			{
				// Check some various things.
				if (tabId == VERSION_INFO)
				{
//					_looksLikeNewDatabase = false;
					
					// FIXME: check if "VersionString" is the same as Version.getVersionStr()
					//        if not, just throw a WARNING message to the log

					// Test if Dictionary Compression should be enabled or not.
					Set<String> compTabNames = DictCompression.getCompressedTableNames(conn, schemaName, false);
					if ( ! compTabNames.isEmpty() )
					{
						_logger.info("On Startup: Found table(s) with Dictionary Compression Enabled, so it will be ENABLED for this recording. Already Dictionary Compressed Tables: " + compTabNames);
						DictCompression.setEnabled(true);
					}
					else
					{
//						boolean enableDictComp = DictCompression.isEnabledInConfiguration();
//						_logger.info("On Startup: No table(s) with Dictionary Compression Enabled was found, Setting it to '" + enableDictComp + "' based on Configuration File, using key '" + DictCompression.PROPKEY_enabled + "'.");
//						DictCompression.setEnabled(enableDictComp);
						_logger.info("On Startup: No table(s) with Dictionary Compression was found in current PCS database, so it will be DISABLED for this recording.");
						DictCompression.setEnabled(false);
					}
				}
				else if (tabId == SESSION_DBMS_CONFIG && DbmsConfigManager.hasInstance())
				{
					// A column that was made wider in a later version (for example Postgres 'CurrentValue' 1024 -> 2048): widen it in this (older) recording too,
					// otherwise the values (truncated to the new length when saved) are still too long for it
					IDbmsConfig dbmsCfg = DbmsConfigManager.getInstance();
					Table dbmsConfigTab = Table.create(conn, null, schemaName, plainTabName);
					for (int c=0; c<dbmsCfg.getColumnCount(); c++)
					{
						int        cfgLen = dbmsCfg.getSqlDataLength(c);
						TableColumn col   = dbmsConfigTab.getColumn(dbmsCfg.getColumnName(c));
						if (cfgLen > 0 && col != null && col.getColumnLength() < cfgLen)
						{
							String sql = DbmsDdlUtils.getDdlForAlterTableColumn(conn, true, schemaName, plainTabName, dbmsCfg.getColumnName(c), dbmsCfg.getSqlDataType(conn, c) + " null"); // NOTE: 'not null' is not supported at upgrades
							dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
						}
					}
				}
				else if (tabId == ALARM_ACTIVE)
				{
					// TODO: instead of upgrading like this... Create a Dictionary object instead, which we can compare with info from: DbUtils.getColumnNames(conn, null, tabName), which does: 'conn.getMetaData().getColumns(null, schemaName, tableName, "%");'
//					if ( colNames.contains("duration") and length < 80)
//						Alter table modify column [duration] varchar(80) 

					// duration: varchar(10) --> varchar(80)
					Table alarmActive = Table.create(conn, null, schemaName, plainTabName);
					TableColumn col_duration = alarmActive.getColumn("duration");
					if (col_duration != null)
					{
						if (col_duration.getColumnLength() < 80)
						{
							String sql = DbmsDdlUtils.getDdlForAlterTableColumn(conn, true, schemaName, plainTabName, "duration", "varchar(80) null"); // NOTE: 'not null' is not supported at upgrades
							dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
						}
					}

					if ( ! colNames.contains("alarmDuration"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmDuration] varchar(20) null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("fullDuration"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [fullDuration] varchar(20) null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("fullDurationAdjustmentInSec"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [fullDurationAdjustmentInSec] int null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("alarmId"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmId] varchar(40) null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("alarmOptions"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmOptions] CLOB null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("cancelDescription"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [cancelDescription] CLOB null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("alarmAction"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmAction] varchar(10) null");
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}
				}
				else if (tabId == ALARM_HISTORY)
				{
					// TODO: instead of upgrading like this... Create a Dictionary object instead, which we can compare with info from: DbUtils.getColumnNames(conn, null, tabName), which does: 'conn.getMetaData().getColumns(null, schemaName, tableName, "%");' 
//					if ( colNames.contains("duration") and length < 80)
//						Alter table modify column [duration] varchar(80) 

					// duration: varchar(10) --> varchar(80)
					Table alarmActive = Table.create(conn, null, schemaName, plainTabName);
					TableColumn col_duration = alarmActive.getColumn("duration");
					if (col_duration != null)
					{
						if (col_duration.getColumnLength() < 80)
						{
							String sql = DbmsDdlUtils.getDdlForAlterTableColumn(conn, true, schemaName, plainTabName, "duration", "varchar(80) null"); // NOTE: 'not null' is not supported at upgrades
							dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
						}
					}

					if ( ! colNames.contains("alarmDuration"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmDuration] varchar(20) null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("fullDuration"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [fullDuration] varchar(20) null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("fullDurationAdjustmentInSec"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [fullDurationAdjustmentInSec] int null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("alarmId"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmId] varchar(40) null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("alarmOptions"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmOptions] CLOB null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("cancelDescription"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [cancelDescription] CLOB null"); // NOTE: 'not null' is not supported at upgrades
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}

					if ( ! colNames.contains("alarmAction"))
					{
						String sql = conn.quotifySqlString("alter table " + schemaPrefix + "[" + plainTabName + "] add column [alarmAction] varchar(10) null");
						dbDdlExec(conn, sql, "Internal " + Version.getAppName() + " DB upgrade: Executing SQL: " + sql);
					}
				}
//				else if (tabId == RECORDING_OPTIONS)
//				{
//					// Are the Dictionary Compression enabled in an existing database or not
//					Map<String, String> recordingOptions = getRecordingOptions(conn);
//					
//					String foundConfigIn   = "unknown";
//					boolean enableDictComp = false;
//					String entry = recordingOptions.get(DictCompression.PROPKEY_enabled);
//					if (entry == null)
//					{
//						foundConfigIn  = "Configuration File, using property '" + DictCompression.PROPKEY_enabled + "'.";
//						enableDictComp = DictCompression.isEnabledInConfiguration();
//					}
//					else
//					{
//						foundConfigIn  = "Current Database Recording using option '" + DictCompression.PROPKEY_enabled + "', which was '" + entry + "'.";
//						enableDictComp = entry.equalsIgnoreCase("true");
//					}
//
//					_logger.info("On Startup: Reading '" + tabName + "' and setting Dictionary Compression to " + enableDictComp + " which was found in: " + foundConfigIn);
//					DictCompression.setEnabled(enableDictComp);
//
//					// Write the info to the database 
//					setRecordingOption(conn, DictCompression.PROPKEY_enabled, enableDictComp + "");
//				}
			}
			else // Table do NOT exist (Possibly a NEW DATABASE)
			{
				_logger.info("Creating table '" + schemaPrefixedTabName + "'.");
				getStatistics().incCreateTables();
				
				List<String> ddlList = getTableDdlString(conn, schemaName, tabId, null);
				dbDdlExec(conn, ddlList);

				String sql = getIndexDdlString(conn, schemaName, tabId, null);
				if (sql != null)
				{
					dbDdlExec(conn, sql);
				}

				// Take some extra actions for some tables
				if (tabId == VERSION_INFO)
				{
//					_looksLikeNewDatabase = true;
					
					// FIXME: check if "VersionString" is the same as Version.getVersionStr()
					//        if not, just throw a WARNING message to the log

					
					// Test if Dictionary Compression should be enabled or not.
					boolean enableDictComp = DictCompression.isEnabledInConfiguration();
					_logger.info("On Startup: It looks like it's a new PCS Database. Setting Dictionary Compression to '" + enableDictComp + "' based on Configuration File, using key '" + DictCompression.PROPKEY_enabled + "'.");
					DictCompression.setEnabled(enableDictComp);
				}
//				else if (tabId == RECORDING_OPTIONS)
//				{
//					String foundConfigIn   = "unknown";
//					boolean enableDictComp = false;
//					if (_looksLikeNewDatabase)
//					{
//						foundConfigIn  = "Configuration File, using property '" + DictCompression.PROPKEY_enabled + "'.";
//						enableDictComp = DictCompression.isEnabledInConfiguration();
//					}
//					else
//					{
//						foundConfigIn  = "This looks like an Older database recording, where Dictionary Compression wasn't introduced.";
//						enableDictComp = false;
//					}
//						
//					// If the table didn't exists... It's either a NEW Database or an OLD database recording (older version) where Dictionary Compression wasn't introduced
//					_logger.info("On Startup: The table '" + tabName + "' did NOT exist. Setting Dictionary Compression to " + enableDictComp + " which was found in: " + foundConfigIn);
//					DictCompression.setEnabled(enableDictComp);
//
//					// Write the info to the database 
//					setRecordingOption(conn, DictCompression.PROPKEY_enabled, enableDictComp + "");
//				}
			}
			
			markDdlAsCreated(schemaPrefixedTabName);

			return true;
		}
		return false;
	}

	/** 
	 * Check if table has been created, if not create it.
	 * @param tabId 
	 * @return True if table was created
	 * @throws SQLException
	 */
	private boolean checkAndCreateTable(DbxConnection conn, String schemaName, String tabName, ISqlCaptureBroker sqlCapBroker)
	throws SQLException
	{
		// Obtain a DatabaseMetaData object from our current connection        
		DatabaseMetaData dbmd = conn.getMetaData();

		// Set a SQL Schema Name Prefix (if 'schemaName' was passed/assigned)
		String schemaPrefix      = StringUtil.isNullOrBlank(schemaName) ? "" : "[" + schemaName + "].";
		String schemaPrefixPlain = StringUtil.isNullOrBlank(schemaName) ? "" : "[" + schemaName + "].";

		_logger.info("Checking table '" + schemaPrefixPlain + tabName + "' for existence.");
		boolean dropTable = sqlCapBroker.checkForDropTableDdl(conn, dbmd, schemaName, tabName);
		if (dropTable)
		{
			String sql = conn.quotifySqlString("drop table " + schemaPrefix + "[" + tabName + "]");

			_logger.info("Dropping table '" + schemaPrefixPlain + tabName + "', using sql: " + sql);
			dbDdlExec(conn, sql);

			// Remove this table from the created cache
			clearIsDdlCreatedCache(tabName);
		}


		if ( ! isDdlCreated(tabName) )
		{
			ResultSet rs = dbmd.getColumns(null, schemaName, tabName, "%");
			boolean tabExists = rs.next();
			rs.close();
	
			if( tabExists )
			{
				_logger.info("Checking table '" + schemaPrefixPlain + tabName + "' in SqlCapture for Column Names (missing columns will be created).");
				
				List <String> alterList = sqlCapBroker.checkTableDdl(conn, dbmd, schemaName, tabName);
				if (alterList != null && !alterList.isEmpty())
				{
					for (String sql : alterList)
					{
						_logger.info("Altering table '" + schemaPrefixPlain + tabName + "', using sql: " + sql);
						dbDdlExec(conn, sql);
					}
				}
			}
			else
			{
				_logger.info("Creating table '" + schemaPrefixPlain + tabName + "'.");
				getStatistics().incCreateTables();
				
				String sql = sqlCapBroker.getTableDdlString(conn, dbmd, schemaName, tabName);
				if (sql != null)
				{
					dbDdlExec(conn, sql);
				}

				List<String> list = sqlCapBroker.getIndexDdlString(conn, dbmd, schemaName, tabName);
				if (list != null && !list.isEmpty())
				{
					for (String indexDdl : list)
					{
						dbDdlExec(conn, indexDdl);
					}
				}
			}
			
			markDdlAsCreated(tabName);

			return true;
		}
		return false;
	}

	private void insertSessionParam(DbxConnection conn, Timestamp sessionsStartTime, String schemaName, String type, String key, String val)
	throws SQLException
	{
		if (type != null) type = type.trim();
		if (key  != null) key  = key .trim();
		if (val  != null) val  = val .trim();

		if (StringUtil.isNullOrBlank(key))
			return;

		try
		{
			// Get the SQL statement
			String sql = getTableInsertStr(conn, schemaName, SESSION_PARAMS, null, true);
//			PreparedStatement pst = conn.prepareStatement( sql );
			PreparedStatement pst = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);
	
			// Set values
			pst.setString(1, sessionsStartTime.toString());
			pst.setString(2, type);
			pst.setString(3, key);
			pst.setString(4, val);
	
			// EXECUTE
			pst.executeUpdate();
			pst.close();
			getStatistics().incInserts();
		}
		catch (SQLException e)
		{
			_logger.warn("Error in insertSessionParam() writing to Persistent Counter Store. insertSessionParam(sessionsStartTime='" + sessionsStartTime + "', type='" + type + "', key='" + key + "', val='" + val + "')", e);
			if (isSevereProblem(conn, e))
				throw e;
		}
	}

//	/**
//	 * Get all records from table 'MonRecordingOptions'
//	 * 
//	 * @param conn         The Connection to use
//	 * @return a Map with key, value
//	 * @throws SQLException
//	 */
//	private Map<String, String> getRecordingOptions(DbxConnection conn)
//	throws SQLException
//	{
//		Map<String, String> map = new HashMap<>();
//		
//		String tabName = getTableName(conn, RECORDING_OPTIONS, null, false);
//
//		String sql = conn.quotifySqlString("select [optionName], [optionText] from [" + tabName + "]");
//
//		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
//		{
//			while(rs.next())
//			{
//				String key = StringUtil.trim(rs.getString(1));
//				String val = StringUtil.trim(rs.getString(2));
//				
//				map.put(key, val);
//			}
//		}
//		
//		return map;
//	}
//
//	/**
//	 * Update/insert a record into table 'MonRecordingOptions'
//	 * <p>
//	 * Note: This is <b>not</b> thread secure, since it first does a select, then a insert or update (no exclusive lock is held between fetch and store)
//	 * 
//	 * @param conn         The Connection to use
//	 * @param key          key value (column name 'optionName')
//	 * @param val          value     (column name 'optionText')
//	 * @return The previous/existing value, NULL if a new row was inserted. 
//	 * 
//	 * @throws SQLException
//	 */
//	private String setRecordingOption(DbxConnection conn, String key, String val)
//	throws SQLException
//	{
//		String prevValue = null;
//		
//		String tabName = getTableName(conn, RECORDING_OPTIONS, null, false);
//
//		String sql = conn.quotifySqlString("SELECT [optionText] FROM [" + tabName + "] WHERE [optionName] = '" + key + "'");
//
//		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
//		{
//			while(rs.next())
//			{
//				prevValue = StringUtil.trim(rs.getString(1));
//			}
//		}
//
//		// INSERT
//		if (prevValue == null)
//		{
//			sql = conn.quotifySqlString("INSERT INTO [" + tabName + "]([optionName], [optionText]) VALUES('" + key + "', '" + val + "')");
//		}
//		else // UPDATE
//		{
//			sql = conn.quotifySqlString("UPDATE [" + tabName + "] SET [optionText] = '" + val + "' WHERE [optionName] = '" + key + "'");
//		}
//
//		try (Statement stmnt = conn.createStatement())
//		{
//			stmnt.executeUpdate(sql);
//		}
//		
//		return prevValue;
//	}


	/**
	 * Called from the {@link PersistentCounterHandler#consume} to start a session if it's needed.
	 * @see PersistentCounterHandler#consume
	 */
	@Override
	public void startSession(PersistContainer cont)
	{
		// Open connection to db
		open(cont);

		DbxConnection conn = _mainConn;
		if (conn == null)
		{
			_logger.error("No database connection to Persistent Storage DB.'");
			return;
		}

//		if (cont._counterObjects == null)
		if (cont.isEmpty())
		{
			_logger.error("Input parameter PersistContainer.isEmpty()==true. Can't continue startSession()...");
			return;
		}

		
		try
		{
			_logger.info("Starting a new Storage Session with the start date '" + cont._sessionStartTime + "'.");

			//
			// FIRST CHECK IF THE TABLE EXISTS, IF NOT CREATE IT
			//
//			_looksLikeNewDatabase = false; // Only valid in startSession() method
			
			String schemaName = getSchemaName();
			
			checkAndCreateTable(conn, schemaName, VERSION_INFO);
			checkAndCreateTable(conn, schemaName, SESSIONS);
			checkAndCreateTable(conn, schemaName, SESSION_PARAMS);
			checkAndCreateTable(conn, schemaName, SESSION_SAMPLES);
			checkAndCreateTable(conn, schemaName, SESSION_SAMPLE_SUM);
			checkAndCreateTable(conn, schemaName, SESSION_SAMPLE_DETAILES);
			checkAndCreateTable(conn, schemaName, SESSION_MON_TAB_DICT);
			checkAndCreateTable(conn, schemaName, SESSION_MON_TAB_COL_DICT);
			checkAndCreateTable(conn, schemaName, SESSION_DBMS_CONFIG);
			checkAndCreateTable(conn, schemaName, SESSION_DBMS_CONFIG_TEXT);
			checkAndCreateTable(conn, schemaName, SESSION_DBMS_CONFIG_ISSUES);
//			checkAndCreateTable(conn, schemaName, RECORDING_OPTIONS);
			checkAndCreateTable(conn, schemaName, KEY_VALUE_STORAGE);
			checkAndCreateTable(conn, schemaName, DDL_STORAGE);
//			checkAndCreateTable(conn, schemaName, SQL_CAPTURE_SQLTEXT);
//			checkAndCreateTable(conn, schemaName, SQL_CAPTURE_STATEMENTS);
//			checkAndCreateTable(conn, schemaName, SQL_CAPTURE_PLANS);
			checkAndCreateTable(conn, schemaName, ALARM_ACTIVE);
			checkAndCreateTable(conn, schemaName, ALARM_HISTORY);
			// Create tables for SQL Capture... they can have more (or less) tables than SQL_CAPTURE_SQLTEXT, SQL_CAPTURE_STATEMENTS, SQL_CAPTURE_PLANS
			if (PersistentCounterHandler.hasInstance())
			{
				ISqlCaptureBroker sqlCapBroker = PersistentCounterHandler.getInstance().getSqlCaptureBroker();
				if (sqlCapBroker != null)
				{
					List<String> tableNames = sqlCapBroker.getTableNames();
					for (String tabName : tableNames)
					{
						checkAndCreateTable(conn, schemaName, tabName, sqlCapBroker);
					}
				}
			}
			
			//--------------------------
			// Now fill in some data
//			String tabName = getTableName(VERSION_INFO, null, true);

//			String dbProductName = "unknown";
//			try { dbProductName = CounterController.getInstance().getMonConnection().getDatabaseProductName(); }
//			catch(Throwable t) { _logger.warn("Problems getting Database Product Name from the monitor connection. Caught: " + t); }
			
			StringBuffer sbSql = new StringBuffer();
//			sbSql.append(" insert into ").append(tabName);
			sbSql.append(getTableInsertStr(conn, schemaName, VERSION_INFO, null, false));
			sbSql.append(" values(");
			sbSql.append("  '").append(cont.getSessionStartTime() ).append("'");
			sbSql.append(", '").append(Version.getAppName()       ).append("'");
			sbSql.append(", '").append(Version.getVersionStr()    ).append("'");
			sbSql.append(", '").append(Version.getBuildStr()      ).append("'");
			sbSql.append(", '").append(Version.getSourceDate()    ).append("'");
			sbSql.append(",  ").append(Version.getSourceRev()     ).append(" ");
//			sbSql.append(", '").append(dbProductName              ).append("'");
			sbSql.append(" )");

			dbExec(conn, sbSql.toString());
			getStatistics().incInserts();


//			tabName = getTableName(SESSIONS, null, true);

			sbSql = new StringBuffer();
//			sbSql.append(" insert into ").append(tabName);
			sbSql.append(getTableInsertStr(conn, schemaName, SESSIONS, null, false));
			sbSql.append(" values('").append(cont.getSessionStartTime()).append("', '").append(cont.getServerName()).append("', 0, null)");

			dbExec(conn, sbSql.toString());
			getStatistics().incInserts();
			

			_logger.info("Storing CounterModel information in table " + getTableName(conn, schemaName, SESSION_PARAMS, null, false));
			//--------------------------------
			// LOOP ALL THE CM's and store some information
//			tabName = getTableName(SESSION_PARAMS, null, true);
			Timestamp ts = cont.getSessionStartTime();

			for (CountersModel cm : cont.getCounterObjects())
			{
				String prefix = cm.getName();

				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".name",     cm.getName());
				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".sqlInit",  cm.getSqlInit());
				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".sql",      cm.getSql());
				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".sqlClose", cm.getSqlClose());

				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".pk",       cm.getPk()==null ? null : cm.getPk().toString());
				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".diff",     Arrays.deepToString(cm.getDiffColumns()));
				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".diffDiss", Arrays.deepToString(cm.getDiffDissColumns()));
				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".pct",      Arrays.deepToString(cm.getPctColumns()));

				insertSessionParam(conn, ts, schemaName, "cm", prefix + ".graphNames",Arrays.deepToString(cm.getTrendGraphNames()));
			}

			
			// Write info about what was enabled/disabled, and various other information
			if (CounterController.hasInstance())
			{
				for (CountersModel cm : CounterController.getInstance().getCmList())
				{
					String prefix = cm.getName();

					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".cmName"                        , cm.getName());
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".isEnabled"                     , cm.isActive()        + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".problemDesc"                   , cm.getProblemDesc());
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".needSrvVersion"                , cm.getDependsOnVersion() > 0 ? cm.getDependsOnVersionStr() : "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".srvVersion"                    , cm.isRuntimeInitialized() ? cm.getServerVersionStr() : "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".postponeTime"                  , cm.getPostponeTime() + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".queryTimeout"                  , cm.getQueryTimeout() + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".negativeDiffCountersToZero"    , cm.isNegativeDiffCountersToZero() + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".persistCounters"               , cm.isPersistCountersEnabled()     + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".persistCounters.abs"           , cm.isPersistCountersAbsEnabled()  + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".persistCounters.diff"          , cm.isPersistCountersDiffEnabled() + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".persistCounters.rate"          , cm.isPersistCountersRateEnabled() + "");
					insertSessionParam(conn, ts, schemaName, "cm.info", prefix + ".persistCounters.save.unchanged", cm.isPersistCountersSaveUnchangedEnabled() + "");
				}
			}

			
			_logger.info("Storing " + Version.getAppName() + " configuration information in table " + getTableName(conn, schemaName, SESSION_PARAMS, null, false));
			//--------------------------------
			// STORE the configuration file
			Configuration conf;

			// NO-GUI: Various FILES
			if ( ! DbxTune.hasGui() )
			{
    			insertSessionParam(conn, ts, schemaName, "FILE", "LOG",       DbxTune.getInstance().getLogFileName());
    			insertSessionParam(conn, ts, schemaName, "FILE", "NOGUI-CFG", DbxTune.getInstance().getNoGuiConfigFileName());
//    			insertSessionParam(conn, ts, schemaName, "FILE", "XXX", xxxxxxxxxx);
			}
			
			// --------- SYSTEM_CONF
			conf = Configuration.getInstance(Configuration.SYSTEM_CONF);
			if (conf != null)
			{
				insertSessionParam(conn, ts, schemaName, "FILE", "SYSTEM_CONF", conf.getFilename());
				for (String key : conf.getKeys())
				{
					String val = conf.getPropertyRaw(key);

					insertSessionParam(conn, ts, schemaName, "system.config", key, val);
				}
			}

			// --------- USER_CONF
			conf = Configuration.getInstance(Configuration.USER_CONF);
			if (conf != null)
			{
				insertSessionParam(conn, ts, schemaName, "FILE", "USER_CONF", conf.getFilename());
				for (String key : conf.getKeys())
				{
					String val = conf.getPropertyRaw(key);

					insertSessionParam(conn, ts, schemaName, "user.config", key, val);
				}
			}

			// --------- USER_TEMP
			conf = Configuration.getInstance(Configuration.USER_TEMP);
			if (conf != null)
			{
				insertSessionParam(conn, ts, schemaName, "FILE", "USER_TEMP", conf.getFilename());
				for (String key : conf.getKeys())
				{
					String val = conf.getPropertyRaw(key);
	
					// Skip some key values... just because they are probably to long...
					if (key.indexOf(".gui.column.header.props") >= 0)
						continue;

					insertSessionParam(conn, ts, schemaName, "temp.config", key, val);
				}
			}

			// --------- PCS
			conf = Configuration.getInstance(Configuration.PCS);
			if (conf != null)
			{
				insertSessionParam(conn, ts, schemaName, "FILE", "PCS", conf.getFilename());
				for (String key : conf.getKeys())
				{
					String val = conf.getPropertyRaw(key);

					insertSessionParam(conn, ts, schemaName, "pcs.config", key, val);
				}
			}

			// --------- CombinedConfiguration
			conf = Configuration.getCombinedConfiguration();
			if (conf != null)
			{
				insertSessionParam(conn, ts, schemaName, "FILE", "COMBINED", conf.getFilename());
				for (String key : conf.getKeys())
				{
					String val = conf.getPropertyRaw(key);

					// Skip some key values... just because they are probably to long...
					if (key.indexOf(".gui.column.header.props") >= 0)
						continue;

					insertSessionParam(conn, ts, schemaName, "combined.config", key, val);
				}
			}

			// --------- System Properties
			Properties systemProps = System.getProperties();
			for (Object key : systemProps.keySet())
			{
				String val = systemProps.getProperty(key.toString());

				insertSessionParam(conn, ts, schemaName, "system.properties", key.toString(), val);
			}


			// Storing the MonTablesDictionary(monTables & monTableColumns), 
			// this so we can restore the proper Column ToolTip for this ASE version.
			if (MonTablesDictionaryManager.hasInstance())
				saveMonTablesDictionary(conn, MonTablesDictionaryManager.getInstance(), schemaName, cont._sessionStartTime);

			// Storing the AseConfig and AseCacheConfig
   			if (DbmsConfigManager.hasInstance())
   				saveDbmsConfig(conn, DbmsConfigManager.getInstance(), schemaName, cont._sessionStartTime); // Possibly add 'schemaName'
    
   			if (DbmsConfigTextManager.hasInstances())
   				saveDbmsConfigText(conn, schemaName, cont._sessionStartTime); // Possibly add 'schemaName'

   			if (DbmsConfigManager.hasInstance())
   				saveDbmsConfigIssues(conn, schemaName, cont._sessionStartTime);

			// Mark that this session HAS been started.
			_logger.info("Marking the session as STARTED.");
			setSessionStarted(true);
		}
		catch (SQLException e)
		{
			_logger.warn("Error when startSession() writing to Persistent Counter Store.", e);
			isSevereProblem(conn, e);
		}
//		finally 
//		{
//			_looksLikeNewDatabase = false;
//		}
		
		// Close connection to db
		close();
	}

	public void saveDbmsConfigIssues(DbxConnection conn, String schemaName, Timestamp sessionStartTime)
	{
		_logger.info("Storing Various DBMS Configuration Issues in table " + getTableName(conn, schemaName, SESSION_DBMS_CONFIG_ISSUES, null, false));

		if (conn == null)
		{
			_logger.error("No database connection to Persistent Storage DB.'");
			return;
		}

		if ( ! DbmsConfigManager.hasInstance() )
		{
			_logger.info("No DBMS Configuration Manager was avaibale in saveDbmsConfigIssues()");
			return;
		}

		if ( ! DbmsConfigManager.getInstance().hasConfigIssues() )
		{
			_logger.info("No DBMS Configuration ISSUES was found... in saveDbmsConfigIssues()");
			return;
		}

		StringBuffer sbSql = null;

		try
		{
			// START a transaction
			// This will lower number of IO's to the transaction log
			if (conn.getAutoCommit() == true)
				conn.setAutoCommit(false);

			//
			// Save all Issues
			//
			for (DbmsConfigIssue dbmsConfigIssue : DbmsConfigManager.getInstance().getConfigIssues())
			{
				_logger.info("Storing DBMS Configuration Issue with key '" + dbmsConfigIssue.getPropKey() + "' in table " + getTableName(conn, schemaName, SESSION_DBMS_CONFIG_ISSUES, null, false));

				sbSql = new StringBuffer();
				sbSql.append(getTableInsertStr(conn, schemaName, SESSION_DBMS_CONFIG_ISSUES, null, false));
				sbSql.append(" values(").append(safeStr( sessionStartTime                     )).append(" \n"); // 1
				sbSql.append("       ,").append(safeStr( dbmsConfigIssue.getSrvRestartTs()    )).append(" \n"); // 2
				sbSql.append("       ,").append(safeStr( dbmsConfigIssue.isDiscarded() ? 1:0  )).append(" \n"); // 3
				sbSql.append("       ,").append(safeStr( dbmsConfigIssue.getConfigName()      )).append(" \n"); // 4
				sbSql.append("       ,").append(safeStr( dbmsConfigIssue.getSeverity().name() )).append(" \n"); // 5
				sbSql.append("       ,").append(safeStr( dbmsConfigIssue.getDescription()     )).append(" \n"); // 6
				sbSql.append("       ,").append(safeStr( dbmsConfigIssue.getResolution()      )).append(" \n"); // 7
				sbSql.append("       ,").append(safeStr( dbmsConfigIssue.getPropKey()         )).append(" \n"); // 8
				sbSql.append("       )\n");

				dbExec(conn, sbSql.toString());
				getStatistics().incInserts();
			}

			// CLOSE the transaction
			conn.commit();
		}
		catch (SQLException e)
		{
			try 
			{
				if (conn.getAutoCommit() == true)
					conn.rollback();
			}
			catch (SQLException e2) {}

			_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sbSql.toString(), e);
			isSevereProblem(conn, e);
		}
		finally
		{
			try { conn.setAutoCommit(true); }
			catch (SQLException e2) { _logger.error("Problems when setting AutoCommit to true.", e2); }
		}
	}

	public void saveDbmsConfigText(DbxConnection conn, String schemaName, Timestamp sessionStartTime)
	{
		_logger.info("Storing Various DBMS Text Configuration in table " + getTableName(conn, schemaName, SESSION_DBMS_CONFIG_TEXT, null, false));

		if (conn == null)
		{
			_logger.error("No database connection to Persistent Storage DB.'");
			return;
		}

		if ( ! DbmsConfigTextManager.hasInstances() )
		{
			_logger.info("No DBMS Text configuration was avaibale in saveDbmsConfigText()");
			return;
		}

		StringBuffer sbSql = null;

		try
		{
			// START a transaction
			// This will lower number of IO's to the transaction log
			if (conn.getAutoCommit() == true)
				conn.setAutoCommit(false);

			//
			// Do it for all types
			//
			for (IDbmsConfigText dbmsConfigText : DbmsConfigTextManager.getInstanceList())
			{
				_logger.info("Storing DBMS Configuration Text for '" + dbmsConfigText.getName() + "' in table " + getTableName(conn, schemaName, SESSION_DBMS_CONFIG_TEXT, null, false));

				sbSql = new StringBuffer();
				sbSql.append(getTableInsertStr(conn, schemaName, SESSION_DBMS_CONFIG_TEXT, null, false));
				sbSql.append(" values('").append(sessionStartTime).append("' \n");
				sbSql.append("       ,'" + dbmsConfigText.getName() + "' \n");
				sbSql.append("       ,").append(safeStr(dbmsConfigText.getConfig()))  .append(" \n");
				sbSql.append("       )\n");

				dbExec(conn, sbSql.toString());
				getStatistics().incInserts();
			}

			// CLOSE the transaction
			conn.commit();
		}
		catch (SQLException e)
		{
			try 
			{
				if (conn.getAutoCommit() == true)
					conn.rollback();
			}
			catch (SQLException e2) {}

			_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sbSql.toString(), e);
			isSevereProblem(conn, e);
		}
		finally
		{
			try { conn.setAutoCommit(true); }
			catch (SQLException e2) { _logger.error("Problems when setting AutoCommit to true.", e2); }
		}
	}

	public void saveDbmsConfig(DbxConnection conn, IDbmsConfig dbmsCfg, String schemaName, Timestamp sessionStartTime)
	{
		_logger.info("Storing DBMS Server Configuration in table " + getTableName(conn, schemaName, SESSION_DBMS_CONFIG, null, false));

		if (conn == null)
		{
			_logger.error("No database connection to Persistent Storage DB.'");
			return;
		}
		if (dbmsCfg == null)
		{
			_logger.info("No DBMS configuration was passed to saveDbmsConfig()");
			return;
		}

		StringBuffer sbSql = null;

		try
		{
			// START a transaction
			// This will lower number of IO's to the transaction log
			if (conn.getAutoCommit() == true)
				conn.setAutoCommit(false);

			//----------------------------------------------
			// SESSION_MON_TAB_COL_DICT
//			String tabName = getTableName(SESSION_DBMS_CONFIG, null, true);

			for (int r=0; r<dbmsCfg.getRowCount(); r++)
			{
				sbSql = new StringBuffer();
//				sbSql.append(" insert into ").append(tabName).append(" \n");
				sbSql.append(getTableInsertStr(conn, schemaName, SESSION_DBMS_CONFIG, null, false));
				sbSql.append(" values('").append(sessionStartTime).append("' \n");

				for (int c=0; c<dbmsCfg.getColumnCount(); c++)
				{
					// Get value
					Object o = dbmsCfg.getValueAt(r, c);

					// if it's a string, surround it with '' or NULL (and truncate it to the column length: a too long value would stop the save of all the rows after it)
					if (o instanceof String)
						o = safeStr( (String)o, dbmsCfg.getSqlDataLength(c) );

					// ASE and ASA does not cope with true/false, so lets use 1 and 0 instead
					if (o instanceof Boolean)
						o = ((Boolean)o).booleanValue() ? "1" : "0";

					sbSql.append("        ,").append(o).append(" \n");
				}
				sbSql.append("       )\n");

				dbExec(conn, sbSql.toString());
				getStatistics().incInserts();
			}


			// CLOSE the transaction
			conn.commit();
		}
		catch (SQLException e)
		{
			try 
			{
				if (conn.getAutoCommit() == true)
					conn.rollback();
			}
			catch (SQLException e2) {}

			_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sbSql.toString(), e);
			isSevereProblem(conn, e);
		}
		finally
		{
			try { conn.setAutoCommit(true); }
			catch (SQLException e2) { _logger.error("Problems when setting AutoCommit to true.", e2); }
		}
	}



	/**
	 * Return a SQL safe string
	 * <p>
	 * if str is null, "NULL" will be returned<br>
	 * else all "'" chars will be translated into "''" 
	 * AND ' will be appended at the start/end of the string 
	 * @param str
	 * @return  input="it's a string" output="'it''s a string'"
	 */
//	public static String safeStr(String str)
//	{
//		if (str == null)
//			return "NULL";
//
//		StringBuilder sb = new StringBuilder();
//
//		// add ' around the string...
//		// and replace all ' into ''
//		sb.append("'");
//		sb.append(str.replace("'", "''"));
//		sb.append("'");
//		return sb.toString();
//	}
	public static String safeStr(Object obj)
	{
		return DbUtils.safeStr(obj);
	}
	public static String safeStr(Object obj, int maxLen)
	{
		return DbUtils.safeStr(obj, maxLen);
	}
	public static String strMaxLen(String str, int maxLen, String colName)
	{
		return StringUtil.truncate(str, maxLen, true, colName);
	}

	public void saveMonTablesDictionary(DbxConnection conn, MonTablesDictionary mtd, String schemaName, Timestamp sessionStartTime)
	{
		if ( ! mtd.isSaveMonTablesDictionaryInPcsEnabled())
		{
			_logger.info("Storing monTables & monTableColumns dictionary IS DISABLED by the MonTablesDictionary provider: " + mtd);
			return;
		}

		_logger.info("Storing monTables & monTableColumns dictionary in table " + getTableName(conn, schemaName, SESSION_MON_TAB_DICT, null, false) + " and " + getTableName(conn, schemaName, SESSION_MON_TAB_COL_DICT, null, false));
		if (conn == null)
		{
			_logger.error("No database connection to Persistent Storage DB.'");
			return;
		}

		StringBuffer sbSql = null;

		try
		{
			// START a transaction
			// This will lower number of IO's to the transaction log
			if (conn.getAutoCommit() == true)
				conn.setAutoCommit(false);

			//----------------------------------------------
			// SESSION_MON_TAB_DICT
			// SESSION_MON_TAB_COL_DICT
//			String monTabName    = getTableName(SESSION_MON_TAB_DICT,     null, true);
//			String monTabColName = getTableName(SESSION_MON_TAB_COL_DICT, null, true);

			Map<String,MonTableEntry> monTablesDictMap = mtd.getMonTablesDictionaryMap();

			for (MonTableEntry mte : monTablesDictMap.values())
			{
				mte._tableName   = StringUtil.truncate(mte._tableName  , MonTableEntry.TABLE_NAME_MAXLEN , true, null);
				mte._description = StringUtil.truncate(mte._description, MonTableEntry.DESCRIPTION_MAXLEN, true, null);

				sbSql = new StringBuffer();
//				sbSql.append(" insert into ").append(monTabName).append(" \n");
				sbSql.append(getTableInsertStr(conn, schemaName, SESSION_MON_TAB_DICT, null, false));
				sbSql.append(" values('").append(sessionStartTime).append("', \n");
				sbSql.append("         ").append(mte._tableID)    .append(", \n");
				sbSql.append("         ").append(mte._columns)    .append(", \n");
				sbSql.append("         ").append(mte._parameters) .append(", \n");
				sbSql.append("         ").append(mte._indicators) .append(", \n");
				sbSql.append("         ").append(mte._size)       .append(", \n");
				sbSql.append("         ").append(safeStr(mte._tableName))  .append(", \n");
				sbSql.append("         ").append(safeStr(mte._description)).append("\n");
				sbSql.append("       )\n");

				dbExec(conn, sbSql.toString());
				getStatistics().incInserts();

				for (MonTableColumnsEntry mtce : mte._monTableColumns.values())
				{
					mtce._tableName   = StringUtil.truncate(mtce._tableName  , MonTableColumnsEntry.TABLE_NAME_MAXLEN , true, null);
					mtce._columnName  = StringUtil.truncate(mtce._columnName , MonTableColumnsEntry.COLUMN_NAME_MAXLEN, true, null);
					mtce._typeName    = StringUtil.truncate(mtce._typeName   , MonTableColumnsEntry.TYPE_NAME_MAXLEN  , true, null);
					mtce._description = StringUtil.truncate(mtce._description, MonTableColumnsEntry.DESCRIPTION_MAXLEN, true, null);
					
					sbSql = new StringBuffer();
//					sbSql.append(" insert into ").append(monTabColName).append(" \n");
					sbSql.append(getTableInsertStr(conn, schemaName, SESSION_MON_TAB_COL_DICT, null, false));
					sbSql.append(" values('").append(sessionStartTime) .append("', \n");
					sbSql.append("         ").append(mtce._tableID)    .append(", \n");
					sbSql.append("         ").append(mtce._columnID)   .append(", \n");
					sbSql.append("         ").append(mtce._typeID)     .append(", \n");
					sbSql.append("         ").append(mtce._precision)  .append(", \n");
					sbSql.append("         ").append(mtce._scale)      .append(", \n");
					sbSql.append("         ").append(mtce._length)     .append(", \n");
					sbSql.append("         ").append(mtce._indicators) .append(", \n");
					sbSql.append("         ").append(safeStr(mtce._tableName))  .append(", \n");
					sbSql.append("         ").append(safeStr(mtce._columnName)) .append(", \n");
					sbSql.append("         ").append(safeStr(mtce._typeName))   .append(", \n");
					sbSql.append("         ").append(safeStr(mtce._description)).append(" \n");
					sbSql.append("       )\n");

					dbExec(conn, sbSql.toString());
					getStatistics().incInserts();
				}
			}


			// CLOSE the transaction
			conn.commit();
		}
		catch (SQLException e)
		{
			try 
			{
				if (conn.getAutoCommit() == true)
					conn.rollback();
			}
			catch (SQLException e2) {}

			_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sbSql.toString(), e);
			isSevereProblem(conn, e);
		}
		finally
		{
			try { conn.setAutoCommit(true); }
			catch (SQLException e2) { _logger.error("Problems when setting AutoCommit to true.", e2); }
		}
	}

	/** 
	 * Should we save "extendedDescription" and "lastExtendedDescription" using the HTML text or PLAIN text 
	 */
	protected boolean saveAlarms_saveExtendedDescriptionAsHtml()
	{
		return getConfig().getBooleanProperty(PROPKEY_alarms_saveAsHtml, DEFAULT_alarms_saveAsHtml);
	}

	/**
	 * Save any alarms
	 * 
	 * @param conn                Database connection 
	 * @param cont 
	 * @throws SQLException 
	 */
	protected void saveAlarms(DbxConnection conn, String schemaName, PersistContainer cont) 
	throws SQLException
	{
		if (cont == null)
			return;

		if ( ! AlarmWriterToPcsJdbc.hasInstance() )
			return;

		if ( ! AlarmHandler.hasInstance() )
			return;

		Timestamp sessionStartTime  = cont.getSessionStartTime();
		Timestamp sessionSampleTime = cont.getMainSampleTime();
		
		// Delete all ACTIVE alarms
		String sql = "delete from " + getTableName(conn, schemaName, ALARM_ACTIVE, null, true);
		try
		{
			int count = conn.dbExec(sql);
			getStatistics().incDeletes(count);
		}
		catch (SQLException e)
		{
			_logger.warn("Error deleting Active Alarm(s) to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sql, e);
			// throws Exception if it's a severe problem
			isSevereProblem(conn, e);
		}

		// Should we save "extendedDescription" and "lastExtendedDescription" using the HTML text or PLAIN text 
		boolean saveExtendedDescriptionAsHtml = saveAlarms_saveExtendedDescriptionAsHtml();

		// Save ACTIVE Alarms
		List<AlarmEvent> activeAlarms = cont.getAlarmList();
		if ( ! activeAlarms.isEmpty() )
		{
			for (AlarmEvent ae : activeAlarms)
			{
				// Store some info
				StringBuilder sbSql = new StringBuilder();

				try
				{
					sbSql.append(getTableInsertStr(conn, schemaName, ALARM_ACTIVE, null, false));
					sbSql.append(" values(");
					sbSql.append("  ").append(safeStr( ae.getAlarmClassAbriviated()                                         ,80  )); // "alarmClass"                  varchar(80)   null false   - 1
					sbSql.append(", ").append(safeStr( ae.getServiceType()                                                  ,80  )); // "serviceType"                 varchar(80)   null false   - 2
					sbSql.append(", ").append(safeStr( ae.getServiceName()                                                  ,80  )); // "serviceName"                 varchar(30)   null false   - 3
					sbSql.append(", ").append(safeStr( ae.getServiceInfo()                                                  ,80  )); // "serviceInfo"                 varchar(80)   null false   - 4
					sbSql.append(", ").append(safeStr( ae.getExtraInfo()                                                    ,80  )); // "extraInfo"                   varchar(80)   null false   - 5
					sbSql.append(", ").append(safeStr( ae.getCategory()                                                     ,20  )); // "category"                    varchar(20)   null false   - 6
					sbSql.append(", ").append(safeStr( ae.getSeverity()                                                     ,10  )); // "severity"                    varchar(10)   null false   - 7
					sbSql.append(", ").append(safeStr( ae.getState()                                                        ,10  )); // "state"                       varchar(10)   null false   - 8
					sbSql.append(", ").append(safeStr( ae.getAlarmId()                                                      ,40  )); // "alarmId"                     varchar(40)   null false   - 9
					sbSql.append(", ").append(safeStr( ae.getReRaiseCount()                                                      )); // "repeatCnt"                   int           null false   - 10
					sbSql.append(", ").append(safeStr( ae.getFullDuration(true)                                             ,80  )); // "duration"                    varchar(80)   null false   - 11
					sbSql.append(", ").append(safeStr( ae.getAlarmDuration()                                                ,20  )); // "alarmDuration"               varchar(10)   null false   - 12
					sbSql.append(", ").append(safeStr( ae.getFullDuration()                                                 ,20  )); // "fullDuration"                varchar(10)   null false   - 13
					sbSql.append(", ").append(safeStr( ae.getFullDurationAdjustmentInSec()                                       )); // "fullDurationAdjustmentInSec" int           null false   - 14
					sbSql.append(", ").append(safeStr( ae.getCrTime()     == -1 ? null : new Timestamp(ae.getCrTime())           )); // "createTime"                  datetime      null false   - 15
					sbSql.append(", ").append(safeStr( ae.getCancelTime() == -1 ? null : new Timestamp(ae.getCancelTime())       )); // "cancelTime"                  datetime      null true    - 16
					sbSql.append(", ").append(safeStr( ae.getTimeToLive()                                                        )); // "timeToLive"                  int           null true    - 17
					sbSql.append(", ").append(safeStr( ae.getCrossedThreshold() == null ? null : ae.getCrossedThreshold() + "",15  )); // "threshold"                   varchar(15)   null true    - 18
					sbSql.append(", ").append(safeStr( ae.getData()                                                         ,512 )); // "data"                        varchar(512)  null true    - 19
					sbSql.append(", ").append(safeStr( ae.getReRaiseData()                                                  ,512 )); // "lastData"                    varchar(512)  null true    - 20
					sbSql.append(", ").append(safeStr( ae.getDescription()                                                  ,512 )); // "description"                 varchar(512)  null false   - 21
					sbSql.append(", ").append(safeStr( ae.getReRaiseDescription()                                           ,512 )); // "lastDescription"             varchar(512)  null false   - 22
					sbSql.append(", ").append(safeStr( saveExtendedDescriptionAsHtml ? ae.getExtendedDescriptionHtml()        : ae.getExtendedDescription()        /*HTML or Normal???*/ )); // "extendedDescription"         text          null true    - 23
					sbSql.append(", ").append(safeStr( saveExtendedDescriptionAsHtml ? ae.getReRaiseExtendedDescriptionHtml() : ae.getReRaiseExtendedDescription() /*HTML or Normal???*/ )); // "lastExtendedDescription"     text          null true    - 24
					sbSql.append(", ").append(safeStr( ae.getAlarmOptions()                                                      )); // "alarmOptions"                text          null false   - 23
					sbSql.append(", ").append(safeStr( ae.getCancelDescription()                                                 )); // "cancelDescription"           text          null true    - 26
					sbSql.append(", ").append(safeStr( ae.getAction().toString()                                               )); // "alarmAction"                 varchar(10)   null true    - 27
					sbSql.append(")");

					sql = sbSql.toString();
					conn.dbExec(sql);
					getStatistics().incInserts();
				}
				catch (SQLException e)
				{
					_logger.warn("Error writing Active Alarm(s) to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sql, e);
					// throws Exception if it's a severe problem
					isSevereProblem(conn, e);
				}
			}
		}

		// Save HISTORY/EVENTS
		
		
		// Get the list... and start a new list...
//		List<AlarmEventWrapper> alarmList = AlarmWriterToPcsJdbc.getInstance().getList(true);
		List<AlarmEventWrapper> alarmList = AlarmWriterToPcsJdbc.getInstance().getList();
//		AlarmWriterToPcsJdbc.getInstance().clear();
		
		if (alarmList.isEmpty())
			return;

		// Do we want to save 'EndOfScan' events in the Alarm History log?
		boolean saveEndOfScan = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_alarms_saveHistory_endOfScan, DEFAULT_alarms_saveHistory_endOfScan);

		// Loop all the alarms and insert them into the database...
		for (AlarmEventWrapper aew : alarmList)
		{
			AlarmEvent ae = aew.getAlarmEvent();

			// Do we want to save 'EndOfScan' events in the Alarm History log?
			if (saveEndOfScan == false && "END-OF-SCAN".equals(aew.getAction()))
			{
				if (_logger.isDebugEnabled())
					_logger.debug("Discarding AlarmEvent [saveEndOfScan=" + saveEndOfScan + ", action=" + aew.getAction() + ", name=" + ae.getClass().getName() + "]: " + ae);
				continue;
			}

			try
			{
				// Check if record already exists in the History
				//    PRIMARY KEY ( [eventTime], [action], [alarmClass], [serviceType], [serviceName], [serviceInfo], [extraInfo] )
				sql = "select count(*) \n"
						+ "from " + getTableName(conn, schemaName, ALARM_HISTORY, null, true) + "\n"
						+ "where [eventTime]   = " + DbUtils.safeStr(aew.getAddDate()            ) + " \n"
						+ "  and [action]      = " + DbUtils.safeStr(aew.getAction()             ) + " \n"
						+ "  and [alarmClass]  = " + DbUtils.safeStr(ae.getAlarmClassAbriviated()) + " \n"
						+ "  and [serviceType] = " + DbUtils.safeStr(ae.getServiceType()         ) + " \n"
						+ "  and [serviceName] = " + DbUtils.safeStr(ae.getServiceName()         ) + " \n"
						+ "  and [serviceInfo] = " + DbUtils.safeStr(ae.getServiceInfo()         ) + " \n"
//						+ "  and [extraInfo]   " + (ae.getExtraInfo()==null ? "is " : "= ") + DbUtils.safeStr(ae.getExtraInfo()) + " \n" // getExtraInfo() should ENSURE that it's NOT NULL
						+ "  and [extraInfo]   = " + DbUtils.safeStr(ae.getExtraInfo()           ) + " \n"
						+ "";
				sql = conn.quotifySqlString(sql);
				
				boolean exists = false;
				try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
				{
					while(rs.next())
					{
						exists = rs.getInt(1) > 0;
					}
				}
				if (exists)
					continue;
				
				
				// Get the SQL statement
				sql = getTableInsertStr(conn, schemaName, ALARM_HISTORY, null, true);
				PreparedStatement pst = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);
		
//System.out.println("saveAlarms(): SQL=" + sql);
				// Set values
				int i=1;
				pst.setTimestamp(i++,           sessionStartTime                                                                                ); // sessionStartTime            - datetime    , Nullable = false
				pst.setTimestamp(i++,           sessionSampleTime                                                                               ); // sessionSampleTime           - datetime    , Nullable = false
				pst.setTimestamp(i++,           aew.getAddDate()                                                                                ); // eventTime                   - datetime    , Nullable = false
				pst.setString   (i++, strMaxLen(aew.getAction()                                                      ,15 ,"action"             )); // action                      - varchar(15) , Nullable = false
//				pst.setBoolean  (i++,           ae.isActive()                                                                                   ); // isActive                    - bit         , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getAlarmClassAbriviated()                                         ,80 ,"alarmClass"         )); // alarmClass                  - varchar(80) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getServiceType()                                                  ,80 ,"serviceType"        )); // serviceType                 - varchar(80) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getServiceName()                                                  ,80 ,"serviceName"        )); // serviceName                 - varchar(80) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getServiceInfo()                                                  ,80 ,"serviceInfo"        )); // serviceInfo                 - varchar(80) , Nullable = false
//				pst.setString   (i++, strMaxLen(ae.getExtraInfo() == null ? null : ae.getExtraInfo().toString()      ,80 ,"extraInfo"          )); // extraInfo                   - varchar(80) , Nullable = false 
				pst.setString   (i++, strMaxLen(ae.getExtraInfo()                                                    ,80 ,"extraInfo"          )); // extraInfo                   - varchar(80) , Nullable = false 
				pst.setString   (i++, strMaxLen(ae.getCategory() + ""                                                  ,20 ,"category"           )); // category                    - varchar(20) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getSeverity() + ""                                                  ,10 ,"severity"           )); // severity                    - varchar(10) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getState() + ""                                                     ,10 ,"state"              )); // state                       - varchar(10) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getAlarmId() + ""                                                   ,40 ,"alarmId"            )); // alarmId                     - varchar(40) , Nullable = false
				pst.setInt      (i++,           ae.getReRaiseCount()                                                                            ); // repeatCnt                   - int         , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getFullDuration(true)                                             ,80 ,"duration"           )); // duration                    - varchar(80) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getAlarmDuration()                                                ,20 ,"alarmDuration"      )); // alarmDuration               - varchar(10) , Nullable = false
				pst.setString   (i++, strMaxLen(ae.getFullDuration()                                                 ,20 ,"fullDuration"       )); // fullDuration                - varchar(10) , Nullable = false
				pst.setInt      (i++,           ae.getFullDurationAdjustmentInSec()                                                             ); // fullDurationAdjustmentInSec - int         , Nullable = false
//				pst.setTimestamp(i++,           ae.getCrTimeStr()                                                                               ); // createTime                  - datetime    , Nullable = false
//				pst.setTimestamp(i++,           ae.getCancelTimeStr()                                                                           ); // cancelTime                  - datetime    , Nullable = true 
				pst.setTimestamp(i++,           ae.getCrTime()     == -1 ? null : new Timestamp(ae.getCrTime())                                 ); // createTime                  - datetime    , Nullable = false
				pst.setTimestamp(i++,           ae.getCancelTime() == -1 ? null : new Timestamp(ae.getCancelTime())                             ); // cancelTime                  - datetime    , Nullable = true 
//				pst.setInt      (i++,           ae.getTimeToLive() == -1 ? null : ae.getTimeToLive()                                            ); // timeToLive                  - int         , Nullable = true 
				pst.setInt      (i++,           ae.getTimeToLive()                                                                              ); // timeToLive                  - int         , Nullable = true 
				pst.setString   (i++, strMaxLen(ae.getCrossedThreshold() == null ? null : ae.getCrossedThreshold() + "",15 ,"threshold"          )); // threshold                   - varchar(15) , Nullable = true 
				pst.setString   (i++, strMaxLen(ae.getData()        == null ? null : ae.getData().toString()         ,512,"data"               )); // data                        - varchar(512), Nullable = true 
				pst.setString   (i++, strMaxLen(ae.getReRaiseData() == null ? null : ae.getReRaiseData().toString()  ,512,"lastData"           )); // lastData                    - varchar(512), Nullable = true 
				pst.setString   (i++, strMaxLen(ae.getDescription()                                                  ,512,"description"        )); // description                 - varchar(512), Nullable = false
				pst.setString   (i++, strMaxLen(ae.getReRaiseDescription()                                           ,512,"lastDescription"    )); // lastDescription             - varchar(512), Nullable = false
				pst.setString   (i++, saveExtendedDescriptionAsHtml ? ae.getExtendedDescriptionHtml()        : ae.getExtendedDescription()       ); // extendedDescription        - text        , Nullable = true 
				pst.setString   (i++, saveExtendedDescriptionAsHtml ? ae.getReRaiseExtendedDescriptionHtml() : ae.getReRaiseExtendedDescription()); // lastExtendedDescription    - text        , Nullable = true 
				pst.setString   (i++, ae.getAlarmOptions()                                                                                       ); // alarmOptions               - text        , Nullable = true
				pst.setString   (i++, ae.getCancelDescription()                                                                                  ); // cancelDescription          - text        , Nullable = true
				pst.setString   (i++, ae.getAction().toString()                                                                                  ); // alarmAction                - varchar(10) , Nullable = true

				// EXECUTE
				pst.executeUpdate();
				pst.close();
				getStatistics().incInserts();
			}
			catch (SQLException ex)
			{
				_logger.warn("Error in saveAlarms() writing to Persistent Counter Store.", ex);
				if (isSevereProblem(conn, ex))
					throw ex;
			}
			catch (RuntimeException rte)
			{
				_logger.warn("Error in saveAlarms() writing to Persistent Counter Store. which is disregarded... Caught a RuntimeException=" + rte, rte);
			}
		}
		
		// Can we clear the Alarm now (when we have stored them) ????
		AlarmWriterToPcsJdbc.getInstance().clear();
	}



	@Override
	public void saveSample(PersistContainer cont)
	{
		DbxConnection conn = _mainConn;

		if (conn == null)
		{
			_logger.error("No database connection to Persistent Storage DB.'");
			return;
		}
		if (isShutdownWithNoWait())
		{
			_logger.info("Save Sample: Discard entry due to 'ShutdownWithNoWait'.");
			return;
		}

		String lq = conn.getLeftQuote();  // Note no replacement is needed, since we get it from the connection
		String rq = conn.getRightQuote(); // Note no replacement is needed, since we get it from the connection
		
		boolean checkForDummyShutdown = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_isSevereProblem_simulateDiskFull, DEFAULT_isSevereProblem_simulateDiskFull);
		if (checkForDummyShutdown)
		{
			isSevereProblem(conn, new SQLException("Dummy Exception..."));
		}
		

		Timestamp sessionStartTime  = cont.getSessionStartTime();
		Timestamp sessionSampleTime = cont.getMainSampleTime();

		String schemaName = getSchemaName();
		
		StringBuffer sbSql = null;

		try
		{
			// START a transaction
			// This will lower number of IO's to the transaction log
			if (conn.getAutoCommit() == true)
				conn.setAutoCommit(false);

			// STATUS, that we are saving right now
			_inSaveSample = true;

			// Save any alarms
			saveAlarms(conn, schemaName, cont);

			// Save counters
			if ( ! cont.getCounterObjects().isEmpty() )
			{
				//
				// INSERT THE ROW
				//
//				String tabName = getTableName(SESSION_SAMPLES, null, true);

				sbSql = new StringBuffer();
				sbSql.append(getTableInsertStr(conn, schemaName, SESSION_SAMPLES, null, false));
				sbSql.append(" values('").append(sessionStartTime).append("', '").append(sessionSampleTime).append("')");

				dbExec(conn, sbSql.toString());
				getStatistics().incInserts();

				// Increment the "counter" column and set LastSampleTime in the SESSIONS table
				String tabName = getTableName(conn, schemaName, SESSIONS, null, true);
				sbSql = new StringBuffer();
				sbSql.append(" update ").append(tabName);
				sbSql.append("    set ").append(lq).append("NumOfSamples")    .append(rq).append(" = ").append(lq).append("NumOfSamples").append(rq).append(" + 1,");
				sbSql.append("        ").append(lq).append("LastSampleTime")  .append(rq).append(" = '").append(sessionSampleTime).append("'");
				sbSql.append("  where ").append(lq).append("SessionStartTime").append(rq).append(" = '").append(sessionStartTime).append("'");

				dbExec(conn, sbSql.toString());
				getStatistics().incUpdates();

				//--------------------------------------
				// COUNTERS
				//--------------------------------------
				for (CountersModel cm : cont.getCounterObjects())
				{
					try
					{
						saveCounterData(conn, schemaName, cm, sessionStartTime, sessionSampleTime);
					}
					catch (PersistWriterSevereException ex)
					{
						throw ex;
					}
					catch (RuntimeException ex)
					{
						_logger.error("Unexpected RuntimeException in saveCounterData() for CM '" + (cm == null ? "null" : cm.getName()) + "'. Skipping this CM so remaining CMs and MonSessionSamples can still be committed.", ex);
						if (cm != null)
							cm.addCmIssue("pcs-insert", "RuntimeException in saveCounterData(): " + StringUtil.exceptionToString(ex));
					}
				}
			}
				
			// CLOSE the transaction
			conn.commit();
		}
		catch (PersistWriterSevereException e)
		{
			try
			{
				if ( ! conn.isClosed() && conn.getAutoCommit() == false )
					conn.rollback();
			}
			catch (SQLException e2) {}

			throw e;
		}
		catch (SQLException e)
		{
			try 
			{
				if ( ! conn.isClosed() && conn.getAutoCommit() == false )
					conn.rollback();
			}
			catch (SQLException e2) {}

			isSevereProblem(conn, e);
			_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sbSql.toString(), e);
		}
		finally
		{
			try
			{
				if ( ! conn.isClosed() )
					conn.setAutoCommit(true);
			}
			catch (SQLException e2) { _logger.error("Problems when setting AutoCommit to true.", e2); }

			_inSaveSample = false;
		}
	}

	protected void saveDdl(DbxConnection conn, String schemaName, int type, CountersModel cm)
	throws SQLException
	{
		ResultSet rs = null;
		String plainTabName;

		// Obtain a DatabaseMetaData object from our current connection
		DatabaseMetaData dbmd = conn.getMetaData();


		// Set a SQL Schema Name Prefix (if 'schemaName' was passed/assigned)
		String schemaPrefix      = StringUtil.isNullOrBlank(schemaName) ? "" : "[" + schemaName + "].";
		String schemaPrefixPlain = StringUtil.isNullOrBlank(schemaName) ? "" :       schemaName + ".";

		plainTabName = getTableName(conn, null, type, cm, false);

		ArrayList<String> existingCols = new ArrayList<String>();
		rs = dbmd.getColumns(null, schemaName, plainTabName, "%");
		while (rs.next())
			existingCols.add(rs.getString("COLUMN_NAME"));
		boolean tabExists = existingCols.size() > 0;
		rs.close();

		// If table exists, check for missing columns, and add missing ones
		// If table doesn't exists, create the table
		if( tabExists )
		{
			ArrayList<String> missingCols = new ArrayList<String>();
			
			// Get the CM's columns
			ResultSetMetaData rsmd = cm.getResultSetMetaData();
			
			if ( rsmd == null )
				throw new SQLException("ResultSetMetaData for CM '" + cm.getName() + "' was null.");
			if ( rsmd.getColumnCount() == 0 )
				throw new SQLException("NO Columns was found for CM '" + cm.getName() + "'.");

			// Loop and add missing cols to missingCols array
			int cols = rsmd.getColumnCount();
			for (int c=1; c<=cols; c++) 
			{
				String colName = rsmd.getColumnLabel(c);

				if (DictCompression.isEnabled() && cm.isDictionaryCompressedColumn(colName))
				{
					DictCompression dcc = DictCompression.getInstance();

					// Populate the in-memory cache if the table exists (but only for ABS, since the DIFF & RATE will use the same table)
					if (type == ABS)
					{
    					if (dcc.populateCacheForTable(conn, schemaName, cm.getName(), colName) == -1)
    					{
    						// The table did NOT exist: the column is NEW in an existing recording (it is added by the 'alter table' below), or it was added by an older
    						// version that did not create the table. Create it now, as getTableDdlString() does for a new table. Otherwise every insert of a value fails (table not found)
    						int baseJdbcType   = rsmd.getColumnType(c);
    						int baseJdbcLength = Math.max(rsmd.getColumnDisplaySize(c), rsmd.getPrecision(c));
    						dcc.createTable(conn, null, cm.getName(), colName, baseJdbcType, baseJdbcLength, true);
    					}
					}

					colName = dcc.getDigestSourceColumnName(colName);
				}

				if ( ! existingCols.contains(colName) )
					missingCols.add(colName);
			}

			// Special case for "upgrade" table (rename column: CmNewDiffRateRow --> CmRowState
			if (existingCols.contains("CmNewDiffRateRow"))
			{
				// NOTE: This alter probably only works for H2... but this is NOT a COMMON SCENARIO
				String sqlAlterTable = conn.quotifySqlString("ALTER TABLE " + schemaPrefix + "[" + plainTabName + "] ALTER COLUMN [CmNewDiffRateRow] RENAME TO [CmRowState]");

				_logger.info("Persistent Counter DB: Altering table " + StringUtil.left("'" + schemaPrefixPlain + plainTabName + "'", 37, true) + " for CounterModel '" + cm.getName() + "'. rename column 'CmNewDiffRateRow' to 'CmRowState'. using SQL: " + sqlAlterTable);

				dbDdlExec(conn, sqlAlterTable);

				getStatistics().incAlterTables();
			}
			
			// Well the storage table are missing some columns
			// Lets alter the table and add them
			if (missingCols.size() > 0)
			{
				_logger.info("Persistent Counter DB: Altering table " + StringUtil.left("'" + schemaPrefixPlain + plainTabName + "'", 37, true) + " for CounterModel '" + cm.getName() + "' The following " + missingCols.size() + " column(s) where missing '" + missingCols + "', so lets add them.");

				List<String> alterTableDdlList = getAlterTableDdlString(conn, schemaName, plainTabName, missingCols, type, cm);
				for (String sqlAlterTable : alterTableDdlList)
				{
					_logger.info("Persistent Counter DB: Altering table " + StringUtil.left("'" + schemaPrefixPlain + plainTabName + "'", 37, true) + " for CounterModel '" + cm.getName() + "'. Executing SQL: " + sqlAlterTable);

					dbDdlExec(conn, sqlAlterTable);

					getStatistics().incAlterTables();
				}
			}
		}
		else
		{
//			_logger.info("Persistent Counter DB: Creating table " + StringUtil.left("'" + schemaPrefixPlain + plainTabName + "'", 37, true) + " for CounterModel '" + cm.getName() + "'.");
			_logger.info("Persistent Counter DB: Creating table " + StringUtil.left("'" + plainTabName + "'", 37, true) + " for CounterModel " + StringUtil.left("'" + cm.getName() + "'", 26, true) + " in Schema '" + (StringUtil.isNullOrBlank(schemaName) ? "" : schemaName) + "'.");

			dbDdlExec(conn, getTableDdlString(conn, schemaName, type, cm));
			dbDdlExec(conn, getIndexDdlString(conn, schemaName, type, cm));

			getStatistics().incCreateTables();
		}

		// The CM's extra indexes (see CountersModel.getPcsExtraIndexes): on a new table, and on an existing one (collector started during the day)
		List<String[]> extraIndexes = cm.getPcsExtraIndexes(type);
		if ( ! extraIndexes.isEmpty() )
		{
			// Column lists of the indexes the table already has (any name: the DSR creates the same columns as 'ix_DSR_...')
			Map<String, List<String>> existingIx = new LinkedHashMap<>();
			if (tabExists)
			{
				try (ResultSet ixRs = dbmd.getIndexInfo(null, schemaName, plainTabName, false, true))
				{
					while (ixRs.next())
					{
						String ixName  = ixRs.getString("INDEX_NAME");
						String colName = ixRs.getString("COLUMN_NAME");
						if (ixName != null && colName != null)
							existingIx.computeIfAbsent(ixName, k -> new ArrayList<>()).add(colName); // ordered by ORDINAL_POSITION
					}
				}
			}

			for (String[] ixCols : extraIndexes)
			{
				if (existingIx.containsValue(Arrays.asList(ixCols)))
					continue;

				String ixName = plainTabName + "_ix_" + String.join("_", ixCols);
				String sql = conn.quotifySqlString("create index [" + ixName + "] on " + schemaPrefix + "[" + plainTabName + "] ([" + String.join("], [", ixCols) + "])");

				long startTime = System.currentTimeMillis();
				dbDdlExec(conn, sql);
				_logger.info("Persistent Counter DB: Created index " + StringUtil.left("'" + ixName + "'", 60, true) + " for CounterModel " + StringUtil.left("'" + cm.getName() + "'", 26, true) + " in " + (System.currentTimeMillis() - startTime) + " ms.");
			}
		}
	}
	
	@Override
	public boolean saveDdl(CountersModel cm)
  	{
		DbxConnection conn = _mainConn;

		String schemaName = getSchemaName();

		return saveDdl(conn, schemaName, cm);
  	}

	public boolean saveDdl(DbxConnection conn, String schemaName, CountersModel cm)
  	{
		if (cm == null)
		{
			_logger.debug("saveDdl: cm == null.");
			return false;
		}

		ResultSetMetaData rsmd = cm.getResultSetMetaData();
		if (rsmd == null)
		{
			_logger.debug("saveDdl: rsmd == null.");
			return false;
		}

		// Write SQL Table definition
		if (conn == null)
		{
			_logger.debug("saveDdl: conn == null.");
			return false;
		}
		if (isShutdownWithNoWait())
		{
			_logger.info("saveDdl: Discard entry for CM '" + cm.getName() + "' due to 'ShutdownWithNoWait'.");
			return false;
		}

		// Do some checks...
		try
		{
			if ( rsmd.getColumnCount() == 0 )
			{
				_logger.info("Deferring saveDdl('" + cm.getName() + "') to a later stage, reason: NO Columns was found.");
				return false;
			}
		}
		catch (SQLException ignore) { }

		if (shouldSkipDdlDueToBackoff(cm))
		{
			if (_logger.isDebugEnabled())
				_logger.debug("saveDdl: Skipping DDL retry for CM '" + cm.getName() + "' during backoff window after previous non-severe DDL failure.");
			return false;
		}
		
		
		//------------------------------
		// Write SQL table definition file
		//------------------------------
		try
		{
			saveDdl(conn, schemaName, ABS, cm);
			saveDdl(conn, schemaName, DIFF, cm);
			saveDdl(conn, schemaName, RATE, cm);
		}
		catch (SQLException e)
		{
			// dbDdlExec() already ran isSevereProblem() if the failure came from DDL execution.
			// Check closed / shutdownWithNoWait first to avoid duplicate side effects, while still
			// invoking isSevereProblem() if SQLException originated before dbDdlExec (e.g. getColumns/rsmd).
			boolean closed = false;
			try { closed = conn.isClosed(); } catch (SQLException ignore) {}
			boolean severe = isShutdownWithNoWait() || (!closed && isSevereProblem(conn, e));
			if (!closed)
			{
				try { closed = conn.isClosed(); } catch (SQLException ignore) {}
			}

			if (severe || closed)
			{
				_logger.error("Severe/connection SQLException writing DDL for CM '" + cm.getName() + "' to Persistent Counter DB (severe=" + severe + ", closed=" + closed + "). Aborting this sample for writer.", e);
				throw new PersistWriterSevereException("SQLException, Severe/connection error writing DDL for CM '" + cm.getName() + "' to Persistent Counter DB. Caught: " + e, e);
			}

			int failCount = recordDdlFailure(cm, e);
			if (failCount <= DEFAULT_DDL_FAIL_MAX_IMMEDIATE_RETRIES)
			{
				_logger.error("SQLException, Error writing DDL for CM '" + cm.getName() + "' to Persistent Counter DB (attempt " + failCount + "/" + DEFAULT_DDL_FAIL_MAX_IMMEDIATE_RETRIES
						+ "). Skipping DDL/storage for this CM so remaining CMs can still be persisted."
						+ (failCount == DEFAULT_DDL_FAIL_MAX_IMMEDIATE_RETRIES ? " Backing off retries for " + (getDdlFailBackoffMs() / 1000L) + "s (or until CM columns change)." : ""), e);
			}
			else
			{
				_logger.error("SQLException, Periodic DDL retry still failing for CM '" + cm.getName() + "' (attempt " + failCount
						+ "). Skipping this CM; next retry in " + (getDdlFailBackoffMs() / 1000L) + "s. Caught: " + e);
			}

			return false;
		}

		clearDdlFailure(cm);
		return true;
  	} // end: method

	
	/**
	 * Save the counters in the database
	 * 
	 * @param cm
	 * @param sessionStartTime
	 * @param sessionSampleTime
	 */
	private void saveCounterData(DbxConnection conn, String schemaName, CountersModel cm, Timestamp sessionStartTime, Timestamp sessionSampleTime)
	{
		if (cm == null)
		{
			_logger.debug("saveCounterData: cm == null.");
			return;
		}

//		if (cm instanceof CountersModelAppend) 
//			return;

//		if ( ! cm.hasDiffData() && ( cm.isPersistCountersDiffEnabled() || cm.isPersistCountersRateEnabled() ) )
//		{
//			_logger.info("No diffData is available, skipping writing Counters for name='" + cm.getName() + "'.");
//			return;
//		}

		if (isShutdownWithNoWait())
		{
			_logger.info("SaveCounterData: Discard entry due to 'ShutdownWithNoWait'.");
			return;
		}

		_logger.debug("Persisting Counters for CounterModel='" + cm.getName() + "'.");

		int counterType = 0;
		int absRows     = 0;
		int diffRows    = 0;
		int rateRows    = 0;
		if (cm.hasValidSampleData())
		{
			if ( ! isDdlCreated(cm) )
			{
				_logger.debug("saveCounterData: Skipping counter rows for CM '" + cm.getName() + "' because its DDL has not been created.");
			}
			else
			{
				if (cm.hasAbsData()  && cm.isPersistCountersAbsEnabled())  {counterType += 1; absRows  = save(conn, schemaName, cm, ABS,  sessionStartTime, sessionSampleTime);}
				if (cm.hasDiffData() && cm.isPersistCountersDiffEnabled()) {counterType += 2; diffRows = save(conn, schemaName, cm, DIFF, sessionStartTime, sessionSampleTime);}
				if (cm.hasRateData() && cm.isPersistCountersRateEnabled()) {counterType += 4; rateRows = save(conn, schemaName, cm, RATE, sessionStartTime, sessionSampleTime);}
			}
		}
		
		if (isShutdownWithNoWait())
		{
			_logger.info("SaveCounterData:1: Discard entry due to 'ShutdownWithNoWait'.");
			return;
		}

		int graphCount = 0;
//		if (cm.hasValidSampleData())
		if (cm.hasTrendGraphData()) // do not use hasValidSampleData()... if we do not have any DATA records for a Sample, we might have TrendGraph records 
		{
			Map<String,TrendGraphDataPoint> tgdMap = cm.getTrendGraphData();
			if (tgdMap != null)
			{
				for (Map.Entry<String,TrendGraphDataPoint> entry : tgdMap.entrySet()) 
				{
					String              key  = entry.getKey();
					TrendGraphDataPoint tgdp = entry.getValue();

					try
					{
						saveGraphData(conn, schemaName, cm, tgdp, sessionStartTime, sessionSampleTime);
						graphCount++;
					}
					catch (PersistWriterSevereException ex)
					{
						throw ex;
					}
					catch (RuntimeException ex)
					{
						_logger.error("Unexpected RuntimeException in saveGraphData() for CM '" + cm.getName() + "', graph '" + (tgdp == null ? key : tgdp.getName()) + "'. Skipping this graph and continuing.", ex);
					}
				}
			}
		}

		if (isShutdownWithNoWait())
		{
			_logger.info("saveCounterData:2: Discard entry due to 'ShutdownWithNoWait'.");
			return;
		}

		// Store some info
		String sql = "";

//		String tabName = getTableName(SESSION_SAMPLE_DETAILES, null, true);

		try
		{
			StringBuilder sbSql = new StringBuilder();
			
//			sbSql.append(" insert into ").append(tabName);
			sbSql.append(getTableInsertStr(conn, schemaName, SESSION_SAMPLE_DETAILES, null, false));
			sbSql.append(" values('").append(sessionStartTime).append("'");
			sbSql.append(", '").append(sessionSampleTime).append("'");
			sbSql.append(", '").append(cm.getName()).append("'");
			sbSql.append(", ") .append(counterType);
			sbSql.append(", ") .append(graphCount);
			sbSql.append(", ") .append(absRows);
			sbSql.append(", ") .append(diffRows);
			sbSql.append(", ") .append(rateRows);
			sbSql.append(", ") .append(cm.getSqlRefreshTime());
			sbSql.append(", ") .append(cm.getGuiRefreshTime());
			sbSql.append(", ") .append(cm.getLcRefreshTime());
			sbSql.append(", ") .append(cm.hasNonConfiguredMonitoringHappened() ? 1 : 0);
			sbSql.append(", ") .append(safeStr(cm.getNonConfiguredMonitoringMissingParams()));
			sbSql.append(", ") .append(safeStr(cm.getNonConfiguredMonitoringMessage(false)));
			sbSql.append(", ") .append(cm.isCountersCleared() ? 1 : 0);
			sbSql.append(", ") .append(cm.hasValidSampleData() ? 1 : 0);
			sbSql.append(", ") .append(cm.getSampleException() == null ? "NULL" : safeStr(cm.getSampleException().toString()));
			sbSql.append(", ") .append(safeStr(StringUtil.exceptionToString(cm.getSampleException()))); // FIXME: maybe we can store it as a serialized object... and deserialize it on retrival 
			sbSql.append(")");

			sql = sbSql.toString();
			
			dbExec(conn, sql);
			getStatistics().incInserts();
		}
		catch (SQLException e)
		{
			_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sql, e);
			isSevereProblem(conn, e);
		}


		if (isShutdownWithNoWait())
		{
			_logger.info("saveCounterData:3: Discard entry due to 'ShutdownWithNoWait'.");
			return;
		}

		// SUMMARY INFO for the whole session
		String tabName = getTableName(conn, schemaName, SESSION_SAMPLE_SUM, null, true);

		StringBuilder sbSql = new StringBuilder();
		sbSql.append(" update ").append(tabName);
		sbSql.append(" set [absSamples]  = [absSamples]  + ").append( (absRows  > 0 ? 1 : 0) ).append(", ");
		sbSql.append("     [diffSamples] = [diffSamples] + ").append( (diffRows > 0 ? 1 : 0) ).append(", ");
		sbSql.append("     [rateSamples] = [rateSamples] + ").append( (rateRows > 0 ? 1 : 0) ).append("");
		sbSql.append(" where [SessionStartTime] = '").append(sessionStartTime).append("'");
		sbSql.append("   and [CmName] = '").append(cm.getName()).append("'");

		sql = sbSql.toString();

		// replace all '[' and ']' into DBMS Vendor Specific Chars
		sql = conn.quotifySqlString(sql);

		try
		{
			Statement stmnt = conn.createStatement();
			int updCount = stmnt.executeUpdate(sql);
			
			if (updCount == 0)
			{
				StringBuilder sbSql2 = new StringBuilder();

				sbSql2.append(getTableInsertStr(conn, schemaName, SESSION_SAMPLE_SUM, null, false));
				sbSql2.append(" values('").append(sessionStartTime).append("'");
				sbSql2.append(", '").append(cm.getName()).append("', 1, 1, 1)");

				sql = sbSql2.toString();

				// replace all '[' and ']' into DBMS Vendor Specific Chars
				sql = conn.quotifySqlString(sql);
				
				updCount = stmnt.executeUpdate(sql);
				getStatistics().incInserts();
			}
			else
			{
				getStatistics().incUpdates();
			}
		}
		catch (SQLException e)
		{
			_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", SQL: " + sql, e);
			isSevereProblem(conn, e);
		}
	}

	protected int save(DbxConnection conn, String schemaName, CountersModel cm, int whatData, Timestamp sessionStartTime, Timestamp sessionSampleTime)
	{
		if (isShutdownWithNoWait())
		{
			_logger.info("saveCm: Discard entry due to 'ShutdownWithNoWait'.");
			return -1;
		}
		if (conn == null)
		{
			//_logger.error("No database connection to Persistent Storage DB.'");
			return -1;
		}
		
		Object       colObj    = null;
//		StringBuffer sqlSb     = new StringBuffer();
//		StringBuffer rowSb     = new StringBuffer();

		int    cmWhatData    = -99;
		String cmWhatDataStr = "UNKNOWN";
		if      (whatData == ABS)  { cmWhatData = CountersModel.DATA_ABS;  cmWhatDataStr = "ABS"; }
		else if (whatData == DIFF) { cmWhatData = CountersModel.DATA_DIFF; cmWhatDataStr = "DIFF"; }
		else if (whatData == RATE) { cmWhatData = CountersModel.DATA_RATE; cmWhatDataStr = "RATE"; }
		else
		{
			_logger.error("Type of data is unknown, only 'ABS', 'DIFF' and 'RATE' is handled.");
			return -1;
		}
		List<List<Object>> rows = cm.getDataCollection(cmWhatData);
		List<String>       cols = cm.getColNames(cmWhatData);

		// If it's an Append only CM, then grab just the LAST available entries (if any)
		if (cm instanceof CountersModelAppend) 
		{
			rows = ((CountersModelAppend)cm).getDataCollectionForLastRefresh();
			cols = ((CountersModelAppend)cm).getColNames(cmWhatData);
		}
		
		if (rows == null || cols == null)
		{
			_logger.error("Rows or Columns can't be null. cmWhatDataStr=" + cmWhatDataStr + ", rows='" + rows + "', cols='" + cols + "'");
			return -1;
		}

		String tabName = getTableName(conn, schemaName, whatData, cm, false);
//		String tabName = cm.getName();
//		if      (whatData == CountersModel.DATA_ABS)  tabName += "_abs";
//		else if (whatData == CountersModel.DATA_DIFF) tabName += "_diff";
//		else if (whatData == CountersModel.DATA_RATE) tabName += "_rate";
//		else
//		{
//			_logger.error("Type of data is unknown, only 'ABS', 'DIFF' and 'RATE' is handled.");
//			return -1;
//		}

		int rowsCount = rows.size();
		int colsCount = cols.size();
		
//System.out.println("Counter '" + cmWhatDataStr + "' data for CM '" + cm.getName() + "'. (rowsCount=" + rowsCount + ", colsCount=" + colsCount + ") cols=" + cols);
		if (rowsCount == 0 || colsCount == 0)
		{
			_logger.debug("Skipping Storing Counter '" + cmWhatDataStr + "' data for CM '" + cm.getName() + "'. Rowcount or column count is 0 (rowsCount=" + rowsCount + ", colsCount=" + colsCount + ")");
			return 0;
		}
		
		// First BUILD up SQL statement used for the insert
//		sqlSb.append("insert into ").append(qic).append(tabName).append(qic);
//		sqlSb.append(" values(?, ?, ?, ?");
//		for (int c=0; c<colsCount; c++)
//			sqlSb.append(", ?");
//		sqlSb.append(")");

		// Get ResultSetMeataData... This is used to truncate strings that are to long, before sending them to the PCS
		ResultSetMetaDataCached rsmd = cm.getResultSetMetaData();
		if ( rsmd != null && rsmd.getColumnCount() == 0 )
			rsmd = null;
		

		// Write information...
		if (_logger.isTraceEnabled())
		{
			_logger.trace("------------------------------ PCS-STORE [" + tabName + "]: rsmd=" + rsmd);
			if (rsmd != null)
			{
				_logger.trace(rsmd.debugPrint());
			}
			
		}
		
		String sql = "";
		DictCompression dcc = null;
		if (DictCompression.isEnabled())
		{
			dcc = DictCompression.getInstance();
		}

		String onErrorDebugInfo = "";
		boolean onErrorPrintDataInfo = Configuration.getCombinedConfiguration().getBooleanProperty("PersistWriterJdbc.save.onErrorDebugInfo", false);
//onErrorPrintDataInfo = true; // REMOVE THIS

		try
		{
			sql = getTableInsertStr(conn, schemaName, whatData, cm, true, cols);
//			PreparedStatement pstmt = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);
			PreparedStatement pstmt = null;
			try
			{
				pstmt = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);
			}
			catch (SQLException pex)
			{
				_logger.warn("Preparing to save data, failed. I will try to check for new columns and alter the table, then execute the SQL again. Failed SQL=" + sql);

				// If we FAILED to do PREPARE, it may be that new columns has been added to the CM, so lets ADD them and try again
				saveDdl(conn, schemaName, cm);
				
				// Now do Prepare again (if it still fails), the exception will be throws...
				pstmt = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);
			}

			// Skip rows where no diff counter has changed (if 'persistCounters.save.unchanged' is false)
			// Not for Append CMs: their rows are not the same as the diff rows
			boolean skipUnchangedRows = ! cm.isPersistCountersSaveUnchangedEnabled() && ! (cm instanceof CountersModelAppend);
			int     skippedRows       = 0;

			// Loop all rows, and ADD them to the Prepared Statement
			for (int r=0; r<rowsCount; r++)
			{
				onErrorDebugInfo = "";

				if (skipUnchangedRows && cm.isUnchangedRow(r))
				{
					skippedRows++;
					continue;
				}

				if (isShutdownWithNoWait())
				{
					_logger.info("saveCm:inRowLoop: Discard entry due to 'ShutdownWithNoWait'.");
					return -1;
				}

				int col = 1;
				// Add sessionStartTime as the first column
//				pstmt.setTimestamp(col++, sessionStartTime);
				pstmt.setString(col++, sessionStartTime.toString());

				// Add sessionSampleTime as the first column
//				pstmt.setTimestamp(col++, sessionSampleTime);
				pstmt.setString(col++, sessionSampleTime.toString());

				// When THIS sample was taken
				// probably the same time as parentSampleTime, but it can vary some milliseconds or so
//				pstmt.setTimestamp(col++, cm.getTimestamp());
				pstmt.setString(col++, cm.getTimestamp().toString());

				// How long the sample was for, in Milliseconds
				pstmt.setInt(col++, cm.getLastSampleInterval());

				// is-diff-or-rate row 
//				pstmt.setInt(col++, cm.isNewDeltaOrRateRow(r) ? 1 : 0);

				// set "CmRowState"
				int cmRowState = 0;

				if (cm.isNewDeltaOrRateRow(r))
					cmRowState |= CountersModel.ROW_STATE__IS_DIFF_OR_RATE_ROW; // == 1  bitwise

				if (cm.isAggregateRow(r))
					cmRowState |= CountersModel.ROW_STATE__IS_AGGREGATED_ROW; // == 2  bitwise

				pstmt.setInt(col++, cmRowState);

				
//if (r==0) System.out.println("PersistWriterJdbc: save(): tabName=" + StringUtil.left(tabName, 30) + ", getLastSampleInterval()=" + cm.getLastSampleInterval() + ", getSampleInterval()=" + cm.getSampleInterval());
				
				// loop all columns
				for (int c=0; c<colsCount; c++)
				{
					colObj           = rows.get(r).get(c);
					int jdbcDataType = rsmd.getColumnType(c + 1);

					boolean isDeltaOrPct    = false;
//					if (whatData == DIFF)
//					{
//						if ( cm.isPctColumn(c) )
//							isDeltaOrPct = true;
//					}
					if (whatData == RATE)
					{
						if ( cm.isDiffColumn(c) || cm.isPctColumn(c) )
							isDeltaOrPct = true;
					}
					// Adjust to NUMERIC JDBC DataType for RATE means that we need to use NUMERIC instead of origin data type (due to 1/10s == 0.1)
					if (isDeltaOrPct)
					{
						jdbcDataType = Types.NUMERIC;
					}

					if (onErrorPrintDataInfo || _logger.isDebugEnabled())
					{
						// Save information (about the row we are about to insert) that will be printed on Exception
						onErrorDebugInfo += "PCS.save()"
								+ ", tabName="          + StringUtil.left(tabName, 30)
								+ ", row="              + r
								+ ", col="              + (c+1)
								+ ", colName="          + StringUtil.left(rsmd.getColumnLabel(c+1),30) 
								+ ", isDeltaOrPct="     + isDeltaOrPct
								+ ", jdbcDataTypeName=" + StringUtil.left(ResultSetTableModel.getColumnJavaSqlTypeName(jdbcDataType), 30) 
								+ ", colObj.class="     + StringUtil.left((colObj == null ? "-null-" : colObj.getClass().getSimpleName()), 20) 
								+ ", colObj.val=|"      + colObj + "|"
								+ "\n";
					}

					// Timestamp is stored with appending nanoseconds etc in a strange format
					// if you are using setObject() so use setString() instead...
					if (colObj != null && colObj instanceof Timestamp)
					{
						// Also try to parse the date to see if it's ok...
						// some timestamp seems to be "corrupt"...
						Timestamp ts = (Timestamp) colObj;
						String dateStr = colObj.toString();

						Calendar cal = Calendar.getInstance();
						cal.setTime(ts);
						int year = cal.get(Calendar.YEAR);
						if (year > 9999)
						{
							String colName = cm.getColumnName(c); // cm colname starts at 0
							_logger.warn("Date problems for table '" + tabName + "', column '" + colName + "', Timestamp value '" + dateStr + "', Year seems to be out of whack, replacing this with NULL.");
							pstmt.setString(col++, null);
						}
						else
						{
							pstmt.setString(col++, dateStr);
						}
					}
					// STRING values, check if we need to truncate trailing/overflowing space. 
					else if (colObj != null && colObj instanceof String)
					{
						String str = (String)colObj;

						// TODO: instead of the cm.rsmd we can use "storageTableInfo"
						// this needs to be implemented first
						
						byte[] binaryData = null;

						// if str length is longer than column length, truncate the value...
						if (rsmd != null)
						{
							// Check if the column is a: Dictionary Compression Column
							//String colName = rsmd.getColumnLabel(c + 1);
							String colName = cols.get(c);
							if ( dcc != null && cm.isDictionaryCompressedColumn(colName))
							{
								// translate the "long" string into a "digest" (hex number), which will be inserted instead of the Real Long Value
								// At the end we need to save the DCC into the data store
								str = dcc.addToBatch(conn, cm.getName(), colName, str);
							}

							// Should we check for storage type as well???, lets skip this for now...
//							String typeDatatype = rsmd.getColumnTypeName( c + 1 );
//							if ( type.equals("char") || type.equals("varchar") )
//							int allowedLength = rsmd.getPrecision( c + 1 ); // seems to be zero for strings

							// NOTE: column in JDBC starts at 1, not 0
//							int allowedLength = rsmd.getColumnDisplaySize( c + 1 ); // getColumnDisplaySize() is used when creating the tables, so this should hopefully work
//							int allowedLength = Math.max(rsmd.getColumnDisplaySize(c+1), rsmd.getPrecision(c+1)); // getColumnDisplaySize() is used when creating the tables, so this should hopefully work
							int allowedLength = rsmd.getPrecision(c+1); // getPrecision() SHOULD work... if it's 0 (for some DBMS's, it should have been translated/fixed into a real length at an earlier step)
//							int jdbcDataType  = rsmd.getColumnType(c + 1);
//							if (jdbcDataType == Types.BINARY || jdbcDataType == Types.VARBINARY)
//								allowedLength += 2; // binary may need the extra 2 chars if it's prefixed with a 0x

							// If a hex string starts with 0x chop that off, H2 doesn't seem to like it
							// If a hex string AND the data type is "binary" then: Convert the HexString into a "byte array"
							if (str != null && (jdbcDataType == Types.BINARY || jdbcDataType == Types.VARBINARY || jdbcDataType == Types.LONGVARBINARY || jdbcDataType == Types.BLOB))
							{
//								if (str.startsWith("0x"))
//									str = str.substring("0x".length());
								// If it starts with '0x', then StringUtil.hexToBytes() will strip that off.
								binaryData = StringUtil.hexToBytes(str);
							}
							else
							{
								int dataLength = str.length();

								// If the string we are going to store in PCS is to long... Truncate it!
								if ( allowedLength > 0  &&  str != null  &&  dataLength > allowedLength )
								{
//									String colName = cols.get(c);

									// Add '...' at the end if it's a long string, or simply "chop it of" if it's a very short string.
									String truncStr = "";

									if (allowedLength <= 3)
										truncStr = str.substring(0, allowedLength);
									else
										truncStr = str.substring(0, allowedLength - 3) + "...";

									_logger.info("save(): Truncating a Overflowing String value. table='" + tabName + "', column='" + colName + "', allowedLength=" + allowedLength + ", dataLength=" + dataLength + ", newStr[" + truncStr.length() + "]='" + truncStr + "', originStr[" + str.length() + "]='" + str + "'.");

									str = truncStr;
								}
							}
						}

						// binaryData is set when: the data type is "binary"
						if (binaryData != null)
							pstmt.setBytes(col++, binaryData);
						else
							pstmt.setString(col++, str);
					}
					else
					{
						// Pass the desired jdbcDataType, which helps the JDBC Driver to make a better decision how to store the data.
						pstmt.setObject(col++, colObj, jdbcDataType);
//						pstmt.setObject(col++, colObj);
					}
				}
				
				// ADD the row to the BATCH
				pstmt.addBatch();
				getStatistics().incInserts();
			} // end: loop rows
	
			if (isShutdownWithNoWait())
			{
				_logger.info("saveCm:exexuteBatch: Discard entry due to 'ShutdownWithNoWait'.");
				return -1;
			}

			pstmt.executeBatch();
			pstmt.close();

			
			// Add any Dictionary Compressed Column VALUES to the data store 
			if (dcc != null)
				dcc.storeBatch(conn);


			return rowsCount - skippedRows;
		}
		catch (SQLException e)
		{
			_logger.warn("Error writing to Persistent Counter Store. to table name '" + tabName + "'. getErrorCode()=" + e.getErrorCode() + " SQL=" + sql, e);

			if (StringUtil.hasValue(onErrorDebugInfo))
				System.out.println(onErrorDebugInfo);

			// A PCS connection/disk problem is not the CM's fault; anything else is (MCP get_errors: cmIssues)
			if ( ! isSevereProblem(conn, e) )
				cm.addCmIssue("pcs-insert", "table '" + tabName + "', ErrorCode=" + e.getErrorCode() + ", Msg: " + e.getMessage());
			return -1;
		}
	}

	protected void saveGraphData(DbxConnection conn, String schemaName, CountersModel cm, TrendGraphDataPoint tgdp, Timestamp sessionStartTime, Timestamp sessionSampleTime)
	{
		saveGraphData(conn, getGraphStorageType(), schemaName, cm, tgdp, sessionStartTime, sessionSampleTime);
	}
	
	protected void saveGraphData(DbxConnection conn, GraphStorageType graphStorageType, String schemaName, CountersModel cm, TrendGraphDataPoint tgdp, Timestamp sessionStartTime, Timestamp sessionSampleTime)
	{
		if (cm   == null) throw new IllegalArgumentException("The passed CM can't be null");
		if (tgdp == null) throw new IllegalArgumentException("The passed TGDP can't be null");

		String plainTabName          = getTableName(conn, null      , cm, tgdp, false);
		String schemaPrefixedTabName = getTableName(conn, schemaName, cm, tgdp, false);

		if ( ! tgdp.hasData() )
		{
			_logger.debug("The graph '" + tgdp.getName() + "' has NO DATA for this sample time, so write will be skipped. TrendGraphDataPoint=" + tgdp);
			return;
		}
		if (isShutdownWithNoWait())
		{
			_logger.info("saveGraphData: Discard entry due to 'ShutdownWithNoWait'.");
			return;
		}

		StringBuilder sb = new StringBuilder();
		String tabInsStr = getGraphTableInsertStr(conn, graphStorageType, schemaName, cm, tgdp, false);
		sb.append(tabInsStr);
		sb.append(" values(");


		// Add sessionStartTime as the first column
		sb.append("'").append(sessionStartTime).append("', ");

		// Add sessionSampleTime as the first column
		sb.append("'").append(sessionSampleTime).append("', ");

		sb.append("'").append(tgdp.getDate()).append("', ");

		// loop all data
		Double[] dataArr  = tgdp.getData();
		String[] labelArr = tgdp.getLabel();
		if (dataArr  == null) throw new IllegalArgumentException("The CM '" + cm.getName() + "', graph '" + tgdp.getName() + "' has a null pointer for it's DATA array.");
		if (labelArr == null) throw new IllegalArgumentException("The CM '" + cm.getName() + "', graph '" + tgdp.getName() + "' has a null pointer for it's LABEL array.");

		if (dataArr.length != labelArr.length)
		{
			String msg = "The CM '" + cm.getName() + "', graph '" + tgdp.getName() + "' has different label/data array sizes. labelArr.length=" + labelArr.length + ", dataArr.length=" + dataArr.length + ", labelArr=[" + StringUtil.toCommaStrQuoted(labelArr) + "], dataArr=[" + StringUtil.toCommaStr(dataArr) + "].";
			_logger.warn(msg);
//			throw new IllegalArgumentException(msg);
		}
		
		if (GraphStorageType.LABEL_IN_SEPARATE_COLUMN.equals(graphStorageType))
		{
			for (int d=0; d<dataArr.length; d++)
			{
				Double data  = dataArr[d];
				String label = null;
				if (d < labelArr.length)
					label = labelArr[d];

				// Storage for Graph Tables has data type NUMERIC(16,2)
				// So if below that decimal point... but NOT ZERO, then add at least the minimum value, meaning 0.01
				if (data != null && data > 0.0 && data < 0.01) // NOTE if we change getGraphTableDdlString()/getGraphAlterTableDdlString() getDatatype(conn, Types.NUMERIC, 16, 2)  to 16, 3 ... We NEED to change this as well
					data = 0.01d;
				
				if (label == null)
					sb.append("NULL, ");
				else
				{
					// Should we check the length of label and truncate it if above ### (100 for the moment)
					// Should we do safeStr() to escape single quote as well
					sb.append("'").append(label).append("', "); 
				}

				if (data == null)
					sb.append("NULL");
				else
					sb.append(data);

				// No colSep on last column
				if ( (d+1) == dataArr.length )
					sb.append(")");
				else
					sb.append(", ");
			}
		}
		else if (GraphStorageType.COLUMN_NAME_IS_LABEL.equals(graphStorageType))
		{
			for (int d=0; d<dataArr.length; d++)
			{
				Double data  = dataArr[d];

				if (data == null)
					sb.append("NULL");
				else
					sb.append(data);

				// No colSep on last column
				if ( (d+1) == dataArr.length )
					sb.append(")");
				else
					sb.append(", ");
			}
		}
		else
		{
			throw new RuntimeException("Unhandled GraphStorageType '" + graphStorageType + "', cant continue.");
		}
		
		//--------------------
		// Send the SQL to the database.
		//--------------------

		// CHECK/Create table
		try
		{
			if ( ! isDdlCreated(schemaPrefixedTabName) )
				saveGraphDataDdl(conn, graphStorageType, schemaName, plainTabName, tgdp);
			markDdlAsCreated(schemaPrefixedTabName);
		}
		catch (SQLException e)
		{
			isSevereProblem(conn, e);
			_logger.info("Problems writing Graph '" + tgdp.getName() + "' information to table '" + schemaPrefixedTabName + "', Problems when creating the table or checked if it existed. Caught: " + e);
		}

		// Add rows...
		try
		{
			dbExec(conn, sb.toString(), false);
			getStatistics().incInserts();
		}
		catch (SQLException e)
		{
			_logger.info("Problems writing Graph '" + tgdp.getName() + "' information to table '" + schemaPrefixedTabName + "', This probably happens if series has been added to the graph, I will checking/create/alter the table and try again.");
			try
			{
				// we probably need to alter the table...
				saveGraphDataDdl(conn, graphStorageType, schemaName, plainTabName, tgdp);
				dbExec(conn, sb.toString());
				getStatistics().incInserts();
			}
			catch (SQLException e2)
			{
				isSevereProblem(conn, e2);
				_logger.warn("Error writing to Persistent Counter Store. getErrorCode()=" + e2.getErrorCode() + ", getSQLState()=" + e2.getSQLState() + ", ex.toString='" + e2.toString() + "', SQL: " + sb.toString(), e2);
			}
		}
	}

	private void saveGraphDataDdl(DbxConnection conn, GraphStorageType graphStorageType, String schemaName, String tabName, TrendGraphDataPoint tgdp)
	throws SQLException
	{
		ResultSet rs = null;

		// Set a SQL Schema Name Prefix (if 'schemaName' was passed/assigned)
		String schemaPrefixPlain = StringUtil.isNullOrBlank(schemaName) ? "" : schemaName + ".";

		// Obtain a DatabaseMetaData object from our current connection
		DatabaseMetaData dbmd = conn.getMetaData();

		// If NOT in autocommit (it means that we are in a transaction)
		// Creating tables and some other operations is NOT allowed in a transaction
		// So:
		//  - commit the transaction
		//  - do the work (create table)
		//  - start a new transaction again
		// Yes, this is a bit uggly, but lets do it anyway...
		boolean inTransaction = (conn.getAutoCommit() == false);
		try
		{
			if (inTransaction)
			{
				_logger.debug("Looks like we are in a transaction, temporary committing it, then create the table and start a new transaction.");
				conn.commit();
				conn.setAutoCommit(true);
			}
			
			rs = dbmd.getColumns(null, schemaName, tabName, "%");
			boolean tabExists = rs.next();
			rs.close();

			if( ! tabExists )
			{
//				_logger.info("Persistent Counter DB: Creating table " + StringUtil.left("'" + schemaPrefixPlain + tabName + "'", 37, true) + " for CounterModel graph '" + tgdp.getName() + "'.");
				_logger.info("Persistent Counter DB: Creating table " + StringUtil.left("'" + tabName + "'", 37, true) + " for CounterModel graph " + StringUtil.left("'" + tgdp.getName() + "'", 20, true) + " in Schema '" + (StringUtil.isNullOrBlank(schemaName) ? "" : schemaName) + "'.");

				String sqlTable = getGraphTableDdlString(conn, graphStorageType, schemaName, tabName, tgdp);
				String sqlIndex = getGraphIndexDdlString(conn, graphStorageType, schemaName, tabName, tgdp);

				dbDdlExec(conn, sqlTable);
				dbDdlExec(conn, sqlIndex);
				
				getStatistics().incCreateTables();
			}
			else // Check if we need to add any new columns
			{
				List<String> sqlAlterList = getGraphAlterTableDdlString(conn, graphStorageType, schemaName, tabName, tgdp);
				if ( ! sqlAlterList.isEmpty() )
				{
					_logger.info("Persistent Counter DB: Altering table '" + schemaPrefixPlain + tabName + "' for CounterModel graph '" + tgdp.getName() + "'. Making " + sqlAlterList.size() + " DDL Changes.");
//System.out.println("XXXXXXXXXXXXXX: " + sqlAlterList);

					for (String sqlAlterTable : sqlAlterList)
					{
						_logger.info("Persistent Counter DB: Altering table '" + schemaPrefixPlain + tabName + "' for CounterModel graph '" + tgdp.getName() + "'. Executing SQL: " + sqlAlterTable);

						dbDdlExec(conn, sqlAlterTable);

						getStatistics().incAlterTables();
					}

				}
			}
		}
		catch (SQLException e)
		{
			throw e;
		}
		finally
		{
			// Start the transaction again
			if (inTransaction)
			{
				_logger.debug("Looks like we are in a transaction. Done with creating the table, so starting a transaction again.");
				conn.setAutoCommit(false);
			}
		}
	}



	//---------------------------------------------
	// BEGIN: DDL Lookup
	//---------------------------------------------
	/** what entries has already been stored in the back-end, this so we can sort out fast if wee need to store or not */
	// TODO: maybe as HashMap<String(dbname), HasSet<String(objectName)>>, which would be faster.
	private Set<String> _ddlDetailsCache        = Collections.synchronizedSet(new HashSet<String>());
	private Set<String> _ddlDetailsDiscardCache = Collections.synchronizedSet(new HashSet<String>());

	/** internal to create the "key" to check if object has previously been stored */
	private String key(String dbname, String objectName)
	{
		if (dbname     == null) dbname     = "";
		if (objectName == null) objectName = "";

		// Make it case IN-SENSITIVE
		return dbname.toLowerCase() + ":" + objectName.toLowerCase();

		// Or if we want to have it case sensitive... which in that case should be *checked* if the DBMS is case Sensitive or case InSensitive
		//return dbname + ":" + objectName;
	}

	/** check if this DDL is stored in the DDL storage, implementer should hold all stored DDL's in a cache */
	@Override
	public boolean isDdlDetailsStored(String dbname, String objectName)
	{
//		String key = dbname + ":" + objectName;
		String key = key(dbname, objectName);
		return _ddlDetailsCache.contains(key);
	}

	@Override
	public void markDdlDetailsAsStored(String dbname, String objectName)
	{
//		String key = dbname + ":" + objectName;
		String key = key(dbname, objectName);
		_ddlDetailsCache.add(key);

//System.out.println("markDdlDetailsAsStored(): dbname='" + dbname + "', objectName=" + objectName + ", using key='" + key + "'.    TOTAL MARKED SIZE IS NOW: " + _ddlDetailsCache.size());

//System.out.println("========== markDdlDetailsAsStored() ===============================");
//System.out.println("dbname                        objectname");
//System.out.println("----------------------------- -------------------------------------");
//for (String str : _ddlDetailsCache)
//{
//	String[] sa = str.split(":");
//	System.out.println(StringUtil.left(sa[0], 30) + " " + sa[1]);
//}
//System.out.println("-------------------------------------------------------------------");
//System.out.println("Last added record: " + dbname + "." + objectName);
//System.out.println("TOTAL SIZE IS NOW: " + _ddlDetailsCache.size());
//System.out.println("-------------------------------------------------------------------");
	}

	@Override
	public boolean isDdlDetailsDiscarded(String dbname, String objectName)
	{
//		String key = dbname + ":" + objectName;
		String key = key(dbname, objectName);
		return _ddlDetailsDiscardCache.contains(key);
	}

	@Override
	public void markDdlDetailsAsDiscarded(String dbname, String objectName)
	{
//		String key = dbname + ":" + objectName;
		String key = key(dbname, objectName);
		_ddlDetailsDiscardCache.add(key);
	}

	@Override
	public void clearDdlDetailesCache()
	{
		_ddlDetailsCache       .clear();
		_ddlDetailsDiscardCache.clear();
	}

	@Override
	public void populateDdlDetailesCache()
	{
		DbxConnection conn = _mainConn;
		if (conn == null)
		{
			_logger.info("populateDdlDetailesCache(): No database connection to Persistent Storage DB.");
			return;
		}

		String schemaName = getSchemaName();

		String tabNamePlain  = getTableName(conn, null      , DDL_STORAGE, null, false);
		String tabNameQuoted = getTableName(conn, schemaName, DDL_STORAGE, null, true);

		String sql = 
			" select [dbname], [owner], [objectName] " +
			" from " + tabNameQuoted;

		// replace all '[' and ']' into DBMS Vendor Specific Chars
		sql = conn.quotifySqlString(sql);

		int rows = 0;
		try
		{
			// First CHECK IF Table EXISTS
			DatabaseMetaData dbmd = conn.getMetaData();
			ResultSet rs = dbmd.getColumns(null, schemaName, tabNamePlain, "%");
			boolean tabExists = rs.next();
			rs.close();

			if( tabExists )
			{
				Statement stmt = conn.createStatement();
				rs = stmt.executeQuery(sql);

				while (rs.next())
				{
					rows++;
					String dbname     = rs.getString(1);
					String owner      = rs.getString(2);
					String objectName = rs.getString(3);

					// Mark both the: object and the schema.object combination as "stored"
					markDdlDetailsAsStored(dbname, objectName);
					markDdlDetailsAsStored(dbname, owner + "." + objectName);
				}
				rs.close();
				stmt.close();
			}
		}
		catch (SQLException e)
		{
			// If NEW database, the "MonDdlStorage" is probably not there...
			// The SQLState from H2 is "42S02", but I if it's the same from other vendors I dont know. 
			// org.h2.jdbc.JdbcSQLException: Table "MonDdlStorage" not found; SQL statement:
			if ( ! "42S02".equals(e.getSQLState()) )
				_logger.error("Problems loading 'Stored DDL detailes'. SqlState='" + e.getSQLState() + "', sql=" + sql, e);
		}
		
		String str = "Loaded " + rows + " 'Stored DDL detailes' from the PCS database.";
		_logger.debug(str);
		
	}

	/** Get the connection used for storing DDL Information data */
	private DbxConnection getDdlDetailsStorageConnection()
	{
		boolean waitedForConnectionProgress = false;
		while (_connStatus_inProgress)
		{
			waitedForConnectionProgress = true;
			_logger.info("DDL Lookup  Storage: Connection status 'in progress'... waiting for a connection to be established.");
			try { Thread.sleep(2000); }
			catch (InterruptedException ignore) {_logger.info("interupted: waiting for connection to be established.");}
		}
		if (waitedForConnectionProgress)
		{
			_logger.info("DDL Lookup  Storage: Continuing after waiting for: Connection status 'in progress'...");
//			while ( ! isSessionStarted() )
//			{
//				_logger.info("DDL Lookup  Storage: waiting for the session to be fully started... (Storage tables might not be there yet).");
//				try { Thread.sleep(2000); }
//				catch (InterruptedException ignore) {_logger.info("interupted: waiting for isSessionStarted().");}
//			}
		}

		if (_mainConn == null)
			return null;
		
		// If a specific connection is NOT configured, lets use the MAIN 
		boolean useOwnConnection = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_ddlInfoStorage_usePrivateConnection, DEFAULT_ddlInfoStorage_usePrivateConnection);
		if ( ! useOwnConnection )
			return _mainConn;

		// Create a new Connection if one isn't connected.
		if (_ddlStorageConn == null)
		{
			// This should be done in open()
		}
		else if ( ! _ddlStorageConn.isConnectionOk() )
		{
			try 
			{
				_ddlStorageConn.reConnect(null);
			}
			catch (Exception ex)
			{
				_logger.warn("The Re-Connect to 'DDL Information Storage' failed.");
				return null;
			}
		}

		_logger.debug("Use private connection for 'DDL Information Storage'");
		return _ddlStorageConn;
	}

	private boolean printMessage(long lastTime, long limit)
	{
		return System.currentTimeMillis() - lastTime > limit;
	}
	
	private long _lastSaveDdlDetailMessageTime = 0;
	private long _lastSaveDdlDetailMessageLimit = 5000;

	/** Mark all the names this object can be asked for, so that the next request for any of them doesn't do a new lookup */
	private void markDdlDetailsAsStored(DdlDetails ddlDetails)
	{
		markDdlDetailsAsStored(ddlDetails.getSearchDbname(), ddlDetails.getObjectName());           // The objectName stripped of any schema
		markDdlDetailsAsStored(ddlDetails.getDbname(),       ddlDetails.getObjectName());           // The objectName stripped of any schema
		markDdlDetailsAsStored(ddlDetails.getSearchDbname(), ddlDetails.getSearchObjectName());     // The objectName *passed* to the DDL Lookup (may or may not have schemaName)
		markDdlDetailsAsStored(ddlDetails.getDbname(),       ddlDetails.getSchemaAndObjectName());  // The schema and object name (schemaName.objectName)
	}

	/** save DDL into "any" storage */
	@Override
	public boolean saveDdlDetails(DdlDetails ddlDetails)
	{
		if (ddlDetails == null)
			throw new RuntimeException("saveDdl(), input 'ddlDetails', can't be null.");
			
		DbxConnection conn = getDdlDetailsStorageConnection();
		if (conn == null)
		{
			if (printMessage(_lastSaveDdlDetailMessageTime, _lastSaveDdlDetailMessageLimit))
			{
				_logger.info("DDL Lookup Storage: No database connection to Persistent Storage DB.");
				_lastSaveDdlDetailMessageTime = System.currentTimeMillis();
			}
			return false;
		}

		if (isShutdownWithNoWait())
		{
			if (printMessage(_lastSaveDdlDetailMessageTime, _lastSaveDdlDetailMessageLimit))
			{
				_logger.info("DDL Lookup Storage: Discard entry due to 'ShutdownWithNoWait'.");
				_lastSaveDdlDetailMessageTime = System.currentTimeMillis();
			}
			return false;
		}

		// Check that we have started and all table has been created...
		if ( ! isSessionStarted() )
		{
			if (printMessage(_lastSaveDdlDetailMessageTime, _lastSaveDdlDetailMessageLimit))
			{
				_logger.warn("DDL Lookup Storage: Discard entry due to PCS '" + getName() + "' has not yet been fully started'. (Storage tables might not be there yet).");
				_lastSaveDdlDetailMessageTime = System.currentTimeMillis();
			}
			return false;
		}

		// check AGAIN if DDL has NOT been saved in any writer class
//		if ( isDdlDetailsStored(ddlDetails.getDbname(), ddlDetails.getObjectName()) )
		if ( isDdlDetailsStored(ddlDetails.getDbname(), ddlDetails.getSchemaAndObjectName()) )
		{
			if (ddlDetails.isPrintInfo())
				_logger.info("DEBUG: saveDdlDetails(): The DDL for dbname '" + ddlDetails.getDbname() + "', objectName '" + ddlDetails.getSchemaAndObjectName() + "' has already been stored by all the writers.");
			
//System.out.println("saveDdlDetails(): The DDL for dbname '" + ddlDetails.getDbname() + "', objectName '" + ddlDetails.getSchemaAndObjectName() + "' has already been stored by all the writers.");
			_logger.debug("saveDdlDetails(): The DDL for dbname '" + ddlDetails.getDbname() + "', objectName '" + ddlDetails.getSchemaAndObjectName() + "' has already been stored by all the writers.");

			// This lookup may have been done under another name (other 'dbname' or with/without schema), which otherwise would be looked up again and again
			markDdlDetailsAsStored(ddlDetails);
			return false;
		}
//		if ( isDdlDetailsStored(ddlDetails.getSearchDbname(), ddlDetails.getObjectName()) )
		if ( isDdlDetailsStored(ddlDetails.getSearchDbname(), ddlDetails.getSchemaAndObjectName()) )
		{
			if (ddlDetails.isPrintInfo())
				_logger.info("DEBUG: saveDdlDetails(): The DDL for searchDbname '" + ddlDetails.getSearchDbname() + "', objectName '" + ddlDetails.getSchemaAndObjectName() + "' has already been stored by all the writers.");
			
//System.out.println("saveDdlDetails(): The DDL for searchDbname '" + ddlDetails.getSearchDbname() + "', objectName '" + ddlDetails.getSchemaAndObjectName() + "' has already been stored by all the writers.");
			_logger.debug("saveDdlDetails(): The DDL for searchDbname '" + ddlDetails.getSearchDbname() + "', objectName '" + ddlDetails.getSchemaAndObjectName() + "' has already been stored by all the writers.");

			markDdlDetailsAsStored(ddlDetails);
			return false;
		}

		String schemaName = getSchemaName();

		try
		{
			if (ddlDetails.isPrintInfo())
				_logger.info("DEBUG: saveDdlDetails() SAVING " + ddlDetails.getFullObjectName());
			
			if (_logger.isDebugEnabled())
				_logger.debug("DEBUG: saveDdlDetails() SAVING " + ddlDetails.getFullObjectName());

			int rowcount;
			synchronized (conn)
			{
				String sql = getTableInsertStr(conn, schemaName, DDL_STORAGE, null, true);
//				PreparedStatement pstmt = conn.prepareStatement(sql);
//				PreparedStatement pstmt = PreparedStatementCache.getPreparedStatement(conn, sql);
				PreparedStatement pstmt = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);

				// TODO: check MetaData for length of 'dependList' column
				String dependList = StringUtil.toCommaStr(ddlDetails.getDependList());
				if (dependList.length() > 1500)
					dependList = dependList.substring(0, 1497) + "...";

				int col = 1;

				// NOTE: ddlDetails.getSearchDbname() & ddlDetails.getSearchObjectName() is/should NOT be stored
				
				pstmt.setString(col++, ddlDetails.getDbname());
				pstmt.setString(col++, ddlDetails.getOwner());
				pstmt.setString(col++, ddlDetails.getObjectName());
				pstmt.setString(col++, ddlDetails.getType());
				pstmt.setString(col++, ddlDetails.getCrdate()     == null ? null : ddlDetails.getCrdate()    .toString() );
				pstmt.setString(col++, ddlDetails.getSampleTime() == null ? null : ddlDetails.getSampleTime().toString() );
				pstmt.setString(col++, ddlDetails.getSource());
				pstmt.setString(col++, ddlDetails.getDependParent());
				pstmt.setInt   (col++, ddlDetails.getDependLevel());
				pstmt.setString(col++, dependList);
				pstmt.setString(col++, ddlDetails.getObjectText());
				pstmt.setString(col++, ddlDetails.getDependsText());
				pstmt.setString(col++, ddlDetails.getOptdiagText());
				pstmt.setString(col++, ddlDetails.getExtraInfoText());

				rowcount = pstmt.executeUpdate();
				pstmt.close();
			}

//System.out.println("PersistWriterJdb.saveDdlDetails(): rowcount=" + rowcount + ", dbname='" + ddlDetails.getDbname() + "', schema='" + ddlDetails.getOwner() + "', objectName='" + ddlDetails.getObjectName() + "', source='" + ddlDetails.getSource() + "'.");

			if (ddlDetails.isPrintInfo())
				_logger.info("DEBUG: PersistWriterJdb.saveDdlDetails(): rowcount=" + rowcount + ", dbname='" + ddlDetails.getDbname() + "', schema='" + ddlDetails.getOwner() + "', objectName='" + ddlDetails.getObjectName() + "', source='" + ddlDetails.getSource() + "'.");

			// update statistics that we have stored a DDL entry
			getStatistics().incDdlSaveCount();

			// ADD IT TO HE CACHE AS SAVED, no need to save again.
			markDdlDetailsAsStored(ddlDetails);

			return true;
		}
		catch (SQLException e)
		{
			_logger.warn("Error writing DDL Information to Persistent Counter Store. for table dbname='" + ddlDetails.getDbname() + "', objectName='" + ddlDetails.getObjectName() + "'.", e);
			isSevereProblem(conn, e);
			return false;
		}
	}

	/**
	 * Read back {@code extraInfoText} from {@code MonDdlStorage} (for example an execution plan stored under
	 * {@link PersistentCounterHandler#STATEMENT_CACHE_NAME}) so in-memory caches like {@code ExecPlanCache}
	 * can recover entries after memory purges or mid-day collector restarts without re-querying the DBMS or Cloud API.
	 * <p>
	 * Gated by the O(1) in-memory {@link #isDdlDetailsStored(String, String)} set so cache misses execute 0 SQL.
	 */
	@Override
	public String getDdlDetailsExtraInfoText(String dbname, String objectName)
	{
		if (StringUtil.isNullOrBlank(dbname) || StringUtil.isNullOrBlank(objectName))
			return null;

		// Fast O(1) gate: do not touch JDBC if this key is not in MonDdlStorage
		if ( ! isDdlDetailsStored(dbname, objectName) )
			return null;

		if (_connStatus_inProgress || isShutdownWithNoWait() || ! isSessionStarted())
			return null;

		// Prefer the private DDL storage connection to avoid contending with _mainConn
		DbxConnection conn = (_ddlStorageConn != null) ? _ddlStorageConn : _mainConn;
		if (conn == null)
			return null;

		String tabNameQuoted = getTableName(conn, getSchemaName(), DDL_STORAGE, null, true);

		// Fast PK lookup: PRIMARY KEY (dbname, owner, objectName), where statement_cache uses owner = dbname
		String sqlPk = conn.quotifySqlString(
				"select [extraInfoText] from " + tabNameQuoted
				+ " where [dbname] = ? and [owner] = ? and [objectName] = ?");

		// Fallback when owner != dbname (still uses leading PK column dbname)
		String sqlNoOwner = conn.quotifySqlString(
				"select [extraInfoText] from " + tabNameQuoted
				+ " where [dbname] = ? and [objectName] = ?");

		try
		{
			synchronized (conn)
			{
				if (conn.isClosed())
					return null;

				try (PreparedStatement pstmt = conn.prepareStatement(sqlPk))
				{
					pstmt.setString(1, dbname);
					pstmt.setString(2, dbname);
					pstmt.setString(3, objectName);
					try (ResultSet rs = pstmt.executeQuery())
					{
						if (rs.next())
						{
							String val = rs.getString(1);
							if (StringUtil.hasValue(val))
								return val;
						}
					}
				}

				try (PreparedStatement pstmt = conn.prepareStatement(sqlNoOwner))
				{
					pstmt.setString(1, dbname);
					pstmt.setString(2, objectName);
					try (ResultSet rs = pstmt.executeQuery())
					{
						if (rs.next())
						{
							String val = rs.getString(1);
							if (StringUtil.hasValue(val))
								return val;
						}
					}
				}
			}
		}
		catch (SQLException ex)
		{
			// Table not created yet (42S02) or connection closing during rollover: treat as cache miss
			if ("42S02".equals(ex.getSQLState()))
				_logger.debug("getDdlDetailsExtraInfoText(): MonDdlStorage not found yet for dbname='" + dbname + "', objectName='" + objectName + "'.");
			else
				_logger.warn("getDdlDetailsExtraInfoText(): Error reading MonDdlStorage for dbname='" + dbname + "', objectName='" + objectName + "'. Caught: " + ex.getMessage());
		}
		return null;
	}
	//---------------------------------------------
	// END: DDL Lookup
	//---------------------------------------------

	//---------------------------------------------
	// BEGIN: SQL Capture
	//---------------------------------------------
	/** Get the connection used for storing SQL Capture data */
	private DbxConnection getSqlCaptureStorageConnection()
	{
		boolean waitedForConnectionProgress = false;
		while (_connStatus_inProgress)
		{
			waitedForConnectionProgress = true;
			_logger.info("SQL Capture Storage: Connection status 'in progress'... waiting for a connection to be established.");
			try { Thread.sleep(2000); }
			catch (InterruptedException ignore) {_logger.info("interupted: waiting for connection to be established.");}
		}
		if (waitedForConnectionProgress)
		{
			_logger.info("SQL Capture Storage: Continuing after waiting for: Connection status 'in progress'...");
//			while ( ! isSessionStarted() )
//			{
//				_logger.info("SQL Capture Storage: waiting for the session to be fully started... (Storage tables might not be there yet).");
//				try { Thread.sleep(2000); }
//				catch (InterruptedException ignore) {_logger.info("interupted: waiting for isSessionStarted().");}
//			}
		}

		if (_mainConn == null)
			return null;
		
		// If a specific connection is NOT configured, lets use the MAIN 
		boolean useOwnConnection = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_sqlCaptureStorage_usePrivateConnection, DEFAULT_sqlCaptureStorage_usePrivateConnection);
		if ( ! useOwnConnection )
			return _mainConn;

		// Create a new Connection if one isn't connected.
		if (_sqlCaptureStorageConn == null)
		{
			// This should be done in open()
		}
		else if ( ! _sqlCaptureStorageConn.isConnectionOk() )
		{
			try 
			{
				_sqlCaptureStorageConn.reConnect(null);
			}
			catch (Exception ex)
			{
				_logger.warn("The Re-Connect to 'SQL Capture Storage' failed.");
				return null;
			}
		}

		_logger.debug("Use private connection for 'SQL Capture Storage'");
		return _sqlCaptureStorageConn;
	}

	private long _lastSaveSqlCaptureDetailsMessageTime = 0;
	private long _lastSaveSqlCaptureDetailsMessageLimit = 5000;

	@Override
	public void saveSqlCaptureDetails(SqlCaptureDetails sqlCaptureDetails)
	{
		if (sqlCaptureDetails == null)
			throw new RuntimeException("saveSqlCaptureDetails(), input 'ddlDesqlCaptureDetailstails', can't be null.");
			
		
		if ( ! PersistentCounterHandler.hasInstance() )
		{
			_logger.info("SQL Capture Storage: No PersistentCounterHandler has yet been installed.");
			return;
		}

		ISqlCaptureBroker sqlCaptureBroker = PersistentCounterHandler.getInstance().getSqlCaptureBroker();
		if (sqlCaptureBroker == null)
		{
			_logger.info("SQL Capture Storage: No SQL Capture Broker was specified in the PersistentCounterHandler.");
			return;
		}

		DbxConnection conn = getSqlCaptureStorageConnection();
		if (conn == null)
		{
			if (printMessage(_lastSaveSqlCaptureDetailsMessageTime, _lastSaveSqlCaptureDetailsMessageLimit))
			{
				_logger.info("SQL Capture Storage: No database connection to Persistent Storage DB.");
				_lastSaveSqlCaptureDetailsMessageTime = System.currentTimeMillis();
			}
			return;
		}

		if (isShutdownWithNoWait())
		{
			if (printMessage(_lastSaveSqlCaptureDetailsMessageTime, _lastSaveSqlCaptureDetailsMessageLimit))
			{
				_logger.info("SQL Capture Storage: Discard entry due to 'ShutdownWithNoWait'.");
				_lastSaveSqlCaptureDetailsMessageTime = System.currentTimeMillis();
			}
			return;
		}

		// Check that we have started and all table has been created...
		if ( ! isSessionStarted() )
		{
			if (printMessage(_lastSaveSqlCaptureDetailsMessageTime, _lastSaveSqlCaptureDetailsMessageLimit))
			{
				_logger.warn("SQL Capture Storage: Discard entry due to PCS '" + getName() + "' has not yet been fully started'. (Storage tables might not be there yet).");
				_lastSaveSqlCaptureDetailsMessageTime = System.currentTimeMillis();
			}
			return;
		}

		DictCompression dictComp = null;
		if (DictCompression.isEnabled())
		{
			dictComp = DictCompression.getInstance();
		}

		String schemaName = getSchemaName();

		try
		{
			// START a transaction
			// This will lower number of IO's to the transaction log
			if (conn.getAutoCommit() == true)
				conn.setAutoCommit(false);

			_logger.debug("DEBUG: saveSqlCaptureDetails() SAVING " + sqlCaptureDetails.size() + " entries in this 'batch'.");
//System.out.println("DEBUG: saveSqlCaptureDetails() SAVING " + sqlCaptureDetails.size() + " entries in this 'batch'.");

			HashMap<String, PreparedStatement> pstmntMap = new HashMap<String, PreparedStatement>();
			
			for (List<Object> row : sqlCaptureDetails.getList())
			{
				// FIRST entry in each of the lists should be the table name where to store the information.
				String tabName = (String) row.get(0);
				String sql = sqlCaptureBroker.getInsertStatement(conn, schemaName, tabName);
//System.out.println("saveSqlCaptureDetails(): tabName=|" + tabName + "|.");
//System.out.println("saveSqlCaptureDetails(): sql=|" + sql + "|.");
//System.out.println("saveSqlCaptureDetails(): row=" + row);
//if (true)
//	continue;
//System.out.println("saveSqlCaptureDetails(): tabName=|" + tabName + "|, SQL=|" + sql + "|");
				
				if (sql == null)
				{
					_logger.warn("SQL Capture Storage: Discard entry due to getInsertStatement(tabName='" + tabName + "') returned null, so we do not know how to store the information in the PCS database.");
					continue;
				}

				PreparedStatement pstmt = pstmntMap.get(tabName);
				if (pstmt == null)
				{
					pstmt = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);
					pstmntMap.put(tabName, pstmt);
				}
//				PreparedStatement pstmt = _cachePreparedStatements ? PreparedStatementCache.getPreparedStatement(conn, sql) : conn.prepareStatement(sql);

//if (tabName.equals("MonSqlCapSqlText") || tabName.equals("MonSqlCapPlans"))
//	System.out.println("saveSqlCaptureDetails(): tabName=|" + tabName + "|, TEXT=|" + row.get(row.size()-1) + "|)");
//System.out.println("\n++++++++++ tabName='" + tabName + "', SQL=" + sql);
				// Loop all columns, and SET it at the Prepared Statement
				for (int c=1; c<row.size(); c++) // Skip entry 0, where the table name is stored
				{
					Object colObj = row.get(c);
//System.out.println("saveSqlCaptureDetails(): tabName=|" + tabName + "|, setObject(parameterIndex=" + c + ", val='" + colObj + "')");
					
					if (dictComp != null && colObj != null)
					{
						Map<Integer, String> dictColCompMap = sqlCaptureBroker.getDictionaryCompressionColumnMap(schemaName, tabName);
						if (dictColCompMap != null)
						{
							String colName = dictColCompMap.get(c);
							if (colName != null)
							{
								// A bit of error checking here
								if (colObj instanceof String)
								{
									// Skip compression of empty strings
									if (StringUtil.hasValue((String)colObj))
									{
										// This returns the Digest of the Dictionary Compressed String
										// The value is added internally in the DictCompression and later stored by calling 'dictComp.storeBatch(conn)'
										String hashId = dictComp.addToBatch(conn, tabName, colName, (String)colObj);

//System.out.println("saveSqlCaptureDetails(): DictionaryCompression for table='" + tabName + "', column='" + colName + "'. received: hashId='" + hashId + "', dataValue=|" + colObj + "|.");
										if (_logger.isDebugEnabled())
											_logger.debug("saveSqlCaptureDetails(): DictionaryCompression for table='" + tabName + "', column='" + colName + "'. received: hashId='" + hashId + "', dataValue=|" + colObj + "|.");
										
										colObj = hashId;
									}
								}
								else
								{
									_logger.error("DictCompression: columnPos=" + c + ", colName='" + colName + "', is NOT a String, it is of class='" + colObj.getClass().getName() + "', value=" + colObj + ", row.size()=" + row.size() + ", rowContent=" + row + ", SQL='" + sql + "'");
								}
							}
						}
					} // end: null check
					
					pstmt.setObject(c, colObj);
				} // end: loop cols
		
				// ADD the row to the BATCH
				pstmt.addBatch();
				
				// update statistics that we have stored a SQL Capture entry
				getStatistics().incSqlCaptureEntryCount();
			}
			
			for (String key : pstmntMap.keySet())
			{
				PreparedStatement pstmt = pstmntMap.get(key);
				if (_logger.isDebugEnabled())
					_logger.debug("saveSqlCaptureDetails(): executeBatch & close for table '" + key + "'.");

				pstmt.executeBatch();
				pstmt.close();
			}

			// If the Dictionary Compression has anything to save
			if (dictComp != null)
				dictComp.storeBatch(conn);
			
			// CLOSE the transaction
			conn.commit();

			// update statistics that we have stored a SQL Capture Batch
			getStatistics().incSqlCaptureBatchCount();
		}
		catch (SQLException e)
		{
			try 
			{
				if (conn.getAutoCommit() == true)
					conn.rollback();
			}
			catch (SQLException e2) {}

			_logger.warn("Error writing SQL Capture Information to Persistent Counter Store. getErrorCode()=" + e.getErrorCode() + ", Caught: " + e, e);
			isSevereProblem(conn, e);
		}
		finally
		{
			try { conn.setAutoCommit(true); }
			catch (SQLException e2) { _logger.error("Problems when setting AutoCommit to true.", e2); }
		}
	}
	//---------------------------------------------
	// END: SQL Capture
	//---------------------------------------------
	
	
	
	//---------------------------------------------
	// BEGIN: Daily Summary Report
	//---------------------------------------------
	private void createDailySummaryReport(DbxConnection conn, String serverName)
	{
		if (conn == null)
		{
			_logger.info("Daily Summary Report was skipped, the passed Connection was null.");
			return;
		}

		if ( ! DailySummaryReportFactory.isCreateReportEnabled() )
		{
			_logger.info("Daily Summary Report is NOT Enabled, this can be enabled using property '" + DailySummaryReportFactory.PROPKEY_create + "=true'.");
			return;
		}

		if ( ! DailySummaryReportFactory.isCreateReportEnabledForServer(serverName) )
		{
			_logger.info("Daily Summary Report is NOT Enabled, for serverName '" + serverName + "'. Check property '" + DailySummaryReportFactory.PROPKEY_filter_keep_servername + "' or '" + DailySummaryReportFactory.PROPKEY_filter_skip_servername + "'.");
			return;
		}

		IDailySummaryReport report = DailySummaryReportFactory.createDailySummaryReport();
		if (report == null)
		{
			_logger.info("Daily Summary Report: create did not pass a valid report instance, skipping report creation.");
			return;
		}

		// If all collectors are running on the same machine
		// Then we want to wait for others to finish before we start
		// DsrPriority.waitforOtherDsr() -- will "queue" up the report creations based on the order of server names in the file: ${HOME}/.dbxtune/dbxc/conf/SERVER_LIST 
		boolean isDsrPriorityEnabled = DsrPriority.isEnabled(serverName);
		if (isDsrPriorityEnabled)
		{
			DsrPriority.waitforOtherDsr(serverName);
		}
		
		// Create the Daily Summary Report
		report.setConnection(conn);
		report.setServerName(serverName);
		try
		{
			long startTime = System.currentTimeMillis();
			
			// Initialize the Report, which also initialized the ReportSender
			report.init();

			// Create
			report.create();
			
			// Send the report
			// NOTE: The sender might have filters to NOT send it... 
			//       which means that if isCreateReportEnabledForServer()==true then the report will still be created and SAVED but not sent 
			report.send();

			// Save the report
			report.save();

			// remove/ old reports from the "archive"
			report.removeOldReports();

			_logger.info("Total execution time for the Daily Summary Report was: " + TimeUtils.msDiffNowToTimeStr(startTime) + "  (HH:MM:SS.ms) ");
		}
		catch(Throwable ex)
		{
			_logger.error("Problems Sending Daily Summary Report. Caught: " + ex, ex);
		}

		// Notify the DSR Priority that we are finished, so other DSR in other collectors/processes can be started! 
		if (isDsrPriorityEnabled)
		{
			DsrPriority.setStateFinnished(serverName);
		}
		
	}
	//---------------------------------------------
	// END: Daily Summary Report
	//---------------------------------------------

	//---------------------------------------------
	// BEGIN: Last Recording Action
	//---------------------------------------------
	private void doLastRecordingActionBeforeDatabaseRollover(DbxConnection recordingDbConn)
	{
		if (CounterController.hasInstance())
		{
			CounterController.getInstance().doLastRecordingActionBeforeDatabaseRollover(recordingDbConn);
		}
	}
	//---------------------------------------------
	// END: Last Recording Action
	//---------------------------------------------


	//---------------------------------------------
	// BEGIN: PCS Key Value Store
	//---------------------------------------------
	public enum PcsKeyValueStoreType
	{
		NUMBER, 
		SHORT_STR, 
		LONG_STR
	};
//	public static void saveKeyValueStore(DbxConnection pcsConn, Timestamp sessionStartTime, String keyName, Object objValue, PcsKeyValueStoreType type)
//	throws SQLException
//	{
//		String sql = PersistWriterBase.getTableInsertStr(pcsConn, null, KEY_VALUE_STORAGE, null, false);
//		try (Statement stmnt = pcsConn.createStatement())
//		{
//			// 1: SessionStartTime  Timestamp
//			// 2: KeyName           varchar(255)
//			// 3: ValueType         varchar(30)
//			// 4: ValueText         varchar(255)
//			// 5: ValueClob         CLOB
//
//			String textVal = objValue == null ? null : objValue.toString();
//			String clobVal = null;
//			
//			if (PcsKeyValueStoreType.LONG_STR.equals(type))
//			{
//				textVal = null;
//				clobVal = objValue == null ? null : objValue.toString();;
//			}
//
//			sql += "values(" 
//					+        safeStr(sessionStartTime)
//					+ ", " + safeStr(keyName)
//					+ ", " + safeStr(type)
//					+ ", " + safeStr(textVal)
//					+ ", " + safeStr(clobVal)
//					;
//			
//			stmnt.executeUpdate(sql);
//		}
//	}
	public static void saveKeyValueStore(DbxConnection pcsConn, String keyName, Object objValue, PcsKeyValueStoreType type)
	throws SQLException
	{
		saveKeyValueStore(pcsConn, null, keyName, objValue, type);
	}
	
	public static void saveKeyValueStore(DbxConnection pcsConn, Timestamp sessionStartTime, String keyName, Object objValue, PcsKeyValueStoreType type)
	throws SQLException
	{
		// Get INSERT statement
		String sql = PersistWriterBase.getTableInsertStr(pcsConn, null, KEY_VALUE_STORAGE, null, true);
		
		// Execute it
		try (PreparedStatement pstmnt = pcsConn.prepareStatement(sql))
		{
			// 1: SessionStartTime  Timestamp
			// 2: KeyName           varchar(255)
			// 3: ValueType         varchar(30)
			// 4: ValueText         varchar(255)
			// 5: ValueClob         CLOB

			String textVal = objValue == null ? null : objValue.toString();
			String clobVal = null;
			
			if (PcsKeyValueStoreType.LONG_STR.equals(type))
			{
				textVal = null;
				clobVal = objValue == null ? null : objValue.toString();;
			}

			// Just make up a timestamp
			if (sessionStartTime == null)
				sessionStartTime = new Timestamp(System.currentTimeMillis());

			pstmnt.setTimestamp(1, sessionStartTime);
			pstmnt.setString   (2, keyName);
			pstmnt.setString   (3, type + "");
			pstmnt.setString   (4, textVal);
			pstmnt.setString   (5, clobVal);

			pstmnt.executeUpdate();
		}
	}

	public static String getKeyValueStoreAsString(DbxConnection pcsConn, String keyName)
	throws SQLException
	{
		// Get table name
		String tabName = PersistWriterBase.getDictTableNameNoQuote(null, KEY_VALUE_STORAGE);

		// 1: SessionStartTime  Timestamp
		// 2: KeyName           varchar(255)
		// 3: ValueType         varchar(30)
		// 4: ValueText         varchar(255)
		// 5: ValueClob         CLOB
		String sql = pcsConn.quotifySqlString(
				  "select [ValueType], [ValueText], [ValueClob] from [" + tabName + "] \n"
				+ "where [KeyName] = " + safeStr(keyName) + " \n"
				+ "order by [SessionStartTime] desc"
				);

		String valueType = null;
		String valueText = null;
		String valueClob = null;

		int rowCount = 0;
		try (Statement stmnt = pcsConn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while(rs.next())
			{
				rowCount++;
				if (rowCount == 1)
				{
					valueType = rs.getString(1);
					valueText = rs.getString(2);
					valueClob = rs.getString(3);
				}
			}
		}
		
		if (PcsKeyValueStoreType.LONG_STR.toString().equals(valueType))
		{
			return valueClob;
		}
		return valueText;
	}

	public static int getKeyValueStoreAsInteger(DbxConnection pcsConn, String keyName, int defaultVal)
	throws SQLException
	{
		String val = getKeyValueStoreAsString(pcsConn, keyName);
		return StringUtil.parseInt(val, defaultVal);
	}

	public static double getKeyValueStoreAsLong(DbxConnection pcsConn, String keyName, long defaultVal)
	throws SQLException
	{
		String val = getKeyValueStoreAsString(pcsConn, keyName);
		return StringUtil.parseLong(val, defaultVal);
	}

	public static double getKeyValueStoreAsDouble(DbxConnection pcsConn, String keyName, double defaultVal)
	throws SQLException
	{
		String val = getKeyValueStoreAsString(pcsConn, keyName);
		return StringUtil.parseDouble(val, defaultVal);
	}
	//---------------------------------------------
	// END: PCS Key Value Store
	//---------------------------------------------


	/**
	 * Create a new DBMS Connection to the PCS Storage, based on the 'main' connections properties... 
	 * 
	 * @return
	 * @throws Exception
	 */
	public DbxConnection cloneStorageConnection(String appName)
	throws Exception
	{
		if (_mainConn == null)
			throw new Exception("No 'main PCS Connection' available that we can clone... (the service might be in the startup phase). Can't continue...");
		
		ConnectionProp connProp = new ConnectionProp(_mainConn.getConnPropOrDefault());
		
		if (StringUtil.hasValue(appName))
			connProp.setAppName(appName);
		
		return DbxConnection.connect(null, connProp);
	}
}

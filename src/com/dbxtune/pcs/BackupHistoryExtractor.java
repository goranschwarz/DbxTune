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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.pcs;

import java.lang.invoke.MethodHandles;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterControllerPostgres;
import com.dbxtune.ICounterController;
import com.dbxtune.backup.BackupCatalog;
import com.dbxtune.backup.BackupCatalog.BackupRun;
import com.dbxtune.backup.PgBackupToolReader;
import com.dbxtune.cm.CmSummaryAbstract;
import com.dbxtune.cm.CmSummaryAbstract.ServerRole;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.postgres.CmPgArchiver;
import com.dbxtune.config.dbms.DbmsConfigManager;
import com.dbxtune.config.dbms.IDbmsConfig;
import com.dbxtune.config.dbms.IDbmsConfigEntry;
import com.dbxtune.hostmon.HostMonitorConnection;
import com.dbxtune.hostmon.HostMonitorConnectionCloud;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;

/**
 * Copies the backup history that is kept outside the database into the recording database,
 * schema {@value #PCS_SCHEMA_NAME} (the same schema as the SQL Server msdb backup history):
 * <ul>
 *   <li>a managed cloud database (GCP Cloud SQL today): the cloud provider's API</li>
 *   <li>an on-prem Postgres: the backup tool found in archive_command (pgBackRest, Barman, barman-cloud, WAL-G), see {@link PgBackupToolReader}</li>
 * </ul>
 * Tables:
 * <ul>
 *   <li>{@value #TAB_STATUS} - one row: did the read work (OK / NO_ACCESS / NOT_SUPPORTED + why ...), or {@value #STATUS_ON_PREM} when there is no source</li>
 *   <li>{@value #TAB_CONFIG} - one row: backups enabled, start time, retention, point in time recovery</li>
 *   <li>{@value #TAB_RUNS}   - one row per backup in the last N days</li>
 * </ul>
 * Unlike the SQL extractors (see {@link DbmsExtractorAbstract}) the source is the cloud provider's REST API, not the monitored DBMS.
 * <p>
 * Called at the midnight rollover, on demand (DbxCentral / MCP {@code BACKUP_HISTORY}), and before a manually created DSR.
 */
public class BackupHistoryExtractor
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String EXTRACTOR_NAME  = "Backup History (cloud API / backup tool)";
	public static final String PCS_SCHEMA_NAME = "backup_history";
	public static final String TAB_STATUS      = "backup_status";
	public static final String TAB_CONFIG      = "backup_config";
	public static final String TAB_RUNS        = "backup_runs";

	/** Written to {@value #TAB_STATUS}.access_status when there is no source (not a cloud instance, and not a Postgres) */
	public static final String STATUS_ON_PREM  = "ON_PREM";

	@PropDoc(unit = "days", desc = "Backup history from a cloud API (GCP Cloud SQL) or a Postgres backup tool (pgBackRest, Barman, WAL-G): how many days are copied into the recording database (for the Daily Summary Report).")
	public static final String PROPKEY_historyDays = "BackupHistoryExtractor.history.days";
	public static final int    DEFAULT_historyDays = 30;

	/** Max pages (100 backups each) read from the API: a guard for instances with very many on-demand backups */
	private static final int MAX_PAGES = 20;

	/**
	 * The cloud host monitor connection of the collector, or null when it does not monitor a cloud instance (on-prem).
	 */
	public static HostMonitorConnectionCloud getCloudConnection(ICounterController cc)
	{
		if (cc == null)
			return null;
		HostMonitorConnection hostMonConn = cc.getHostMonConnection();
		return (hostMonConn instanceof HostMonitorConnectionCloud) ? (HostMonitorConnectionCloud) hostMonConn : null;
	}

	/** The role at the last sample of the summary, UNKNOWN when it can't be read */
	public static ServerRole getServerRole(ICounterController cc)
	{
		CmSummaryAbstract cm = cc == null ? null : cc.getSummaryCm();
		return cm == null ? ServerRole.UNKNOWN : cm.getServerRole();
	}

	/**
	 * Read the backup history from where it is kept:
	 * <ul>
	 *   <li>cloud instance: the cloud provider's API</li>
	 *   <li>Postgres (on-prem): the backup tool, found in archive_command, run on the DB host through the Host Monitor (SSH)</li>
	 * </ul>
	 * Never throws.
	 *
	 * @param cc              the collector
	 * @param cloudSinceDays  cloud: how many days to read
	 * @param cloudMaxPages   cloud: max pages of 100 backups
	 * @param pgConn          Postgres: a connection to read archive_command with (on the caller's own thread); null = the cached pg_settings (DbmsConfig)
	 * @return the history (check {@link BackupCatalog#getAccessStatus()}), or null when there is no source (on-prem MySQL / SQL Server ...)
	 */
	public static BackupCatalog fetch(ICounterController cc, int cloudSinceDays, int cloudMaxPages, DbxConnection pgConn)
	{
		HostMonitorConnectionCloud cloudConn = getCloudConnection(cc);
		if (cloudConn != null)
			return cloudConn.fetchBackupHistory(cloudSinceDays, cloudMaxPages);

		if ( ! (cc instanceof CounterControllerPostgres) || ! Configuration.getCombinedConfiguration().getBooleanProperty(PgBackupToolReader.PROPKEY_enabled, PgBackupToolReader.DEFAULT_enabled) )
			return null;

		String archiveMode    = null;
		String archiveCommand = null;
		String archiveLibrary = null;
		String walSegmentSize = null;
		if (pgConn != null)
		{
			try (Statement stmnt = pgConn.createStatement(); ResultSet rs = stmnt.executeQuery("select name, setting from pg_settings where name in ('archive_mode', 'archive_command', 'archive_library', 'wal_segment_size')"))
			{
				while (rs.next())
				{
					String name = rs.getString(1);
					String val  = rs.getString(2);
					if      ("archive_mode"   .equals(name)) archiveMode    = val;
					else if ("archive_command".equals(name)) archiveCommand = val;
					else if ("archive_library".equals(name)) archiveLibrary = val;
					else if ("wal_segment_size".equals(name)) walSegmentSize = val;
				}
			}
			catch (SQLException ex)
			{
				_logger.info("Could not read archive_command from pg_settings, using the cached DBMS configuration. Caught: " + ex);
				pgConn = null;
			}
		}
		if (pgConn == null && DbmsConfigManager.hasInstance())
		{
			IDbmsConfig conf = DbmsConfigManager.getInstance();
			archiveMode    = configValue(conf, "archive_mode");
			archiveCommand = configValue(conf, "archive_command");
			archiveLibrary = configValue(conf, "archive_library");
			walSegmentSize = configValue(conf, "wal_segment_size");
		}
		PgBackupToolReader.Detected detected = PgBackupToolReader.detect(archiveMode, archiveCommand, archiveLibrary);
		if (detected.tool == PgBackupToolReader.Tool.USER_DEFINED)
		{
			detected.walSegmentMb    = PgBackupToolReader.walSegmentSizeToMb(walSegmentSize);
			detected.lastArchivedWal = getLastArchivedWal(cc, pgConn);
		}
		return PgBackupToolReader.read(cc.getHostMonConnection(), detected);
	}

	/** pg_stat_archiver.last_archived_wal, or from the last sample of CmPgArchiver when there is no connection to use. Blank = not known */
	private static String getLastArchivedWal(ICounterController cc, DbxConnection pgConn)
	{
		if (pgConn != null)
		{
			try (Statement stmnt = pgConn.createStatement(); ResultSet rs = stmnt.executeQuery("select last_archived_wal from pg_stat_archiver"))
			{
				String wal = rs.next() ? rs.getString(1) : null;
				return wal == null ? "" : wal;
			}
			catch (SQLException ex)
			{
				_logger.info("Could not read last_archived_wal from pg_stat_archiver. Caught: " + ex);
				return "";
			}
		}
		CountersModel cm = cc.getCmByName(CmPgArchiver.CM_NAME);
		String wal = cm != null && cm.hasAbsData() && cm.getAbsRowCount() > 0 ? cm.getAbsString(0, "last_archived_wal") : null;
		return wal == null ? "" : wal;
	}

	private static String configValue(IDbmsConfig conf, String name)
	{
		IDbmsConfigEntry e = conf.getDbmsConfigEntry(name);
		return e == null ? null : e.getConfigValue();
	}

	/**
	 * Read the backup history ({@link #fetch}) and store it in the recording database.
	 * No source: only the status row ({@value #STATUS_ON_PREM}) is written, so the DSR can say why there is no history.
	 * <p>
	 * Never throws: problems are logged and written to the status table.
	 *
	 * @return the history read, or null when there is no source or when writing failed
	 */
	public static BackupCatalog extract(ICounterController cc, DbxConnection pcsConn)
	{
		long startTime = System.currentTimeMillis();

		int days = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_historyDays, DEFAULT_historyDays);
		_logger.info("[" + PCS_SCHEMA_NAME + "] Start: Transfer (last " + days + " days) of '" + EXTRACTOR_NAME + "'.");
		BackupCatalog hist = fetch(cc, days, MAX_PAGES, null);

		// A backup tool lists all backups in its retention: keep the same days as for the cloud
		if (hist != null)
		{
			long cutoff = System.currentTimeMillis() - days * 24L * 3600_000L;
			hist.getRuns().removeIf(r -> r.getTime() != null && r.getTime().getTime() < cutoff);
		}

		try
		{
			write(pcsConn, hist, getServerRole(cc));
			if (hist != null)
				_logger.info("[" + PCS_SCHEMA_NAME + "] " + hist + " was transferred to the PCS Schema '" + PCS_SCHEMA_NAME + "'. This took " + TimeUtils.msDiffNowToTimeStr(startTime) + " (HH:MM:SS.ms)");
			return hist;
		}
		catch (SQLException ex)
		{
			_logger.error("[" + PCS_SCHEMA_NAME + "] Problems writing the '" + EXTRACTOR_NAME + "' to the recording database.", ex);
			return null;
		}
	}

	/**
	 * Write (drop + create) the three tables.
	 *
	 * @param hist        null = not a cloud instance (only the status row, {@value #STATUS_ON_PREM})
	 * @param serverRole  primary or standby, when the history was read
	 */
	public static void write(DbxConnection pcsConn, BackupCatalog hist, ServerRole serverRole)
	throws SQLException
	{
		pcsConn.createSchemaIfNotExists(PCS_SCHEMA_NAME);

		String vc20  = PersistWriterBase.getDatatype(pcsConn, Types.VARCHAR, 20);
		String vc60  = PersistWriterBase.getDatatype(pcsConn, Types.VARCHAR, 60);
		String vc255 = PersistWriterBase.getDatatype(pcsConn, Types.VARCHAR, 255);
		String vc4k  = PersistWriterBase.getDatatype(pcsConn, Types.VARCHAR, 4000);
		String ts    = PersistWriterBase.getDatatype(pcsConn, Types.TIMESTAMP);
		String i     = PersistWriterBase.getDatatype(pcsConn, Types.INTEGER);
		String bi    = PersistWriterBase.getDatatype(pcsConn, Types.BIGINT);

		//------------------------------------
		// STATUS
		//------------------------------------
		recreate(pcsConn, TAB_STATUS, ""
				+ "    [extract_time]        " + ts    + " NOT NULL \n"
				+ "   ,[provider]            " + vc20  + "     NULL \n"
				+ "   ,[project_id]          " + vc255 + "     NULL \n"
				+ "   ,[instance_id]         " + vc255 + "     NULL \n"
				+ "   ,[access_status]       " + vc20  + " NOT NULL \n"
				+ "   ,[http_status]         " + i     + "     NULL \n"
				+ "   ,[message]             " + vc4k  + "     NULL \n"
				+ "   ,[required_permission] " + vc255 + "     NULL \n"
				+ "   ,[required_role]       " + vc255 + "     NULL \n"
				+ "   ,[principal]           " + vc255 + "     NULL \n"
				+ "   ,[config_message]      " + vc4k  + "     NULL \n"
				+ "   ,[tool_command]        " + vc4k  + "     NULL \n"
				+ "   ,[detected_from]       " + vc255 + "     NULL \n"
				+ "   ,[tool_problems]       " + vc4k  + "     NULL \n"
				+ "   ,[server_role]         " + vc20  + "     NULL \n"
				);
		try (PreparedStatement ps = pcsConn.prepareStatement(pcsConn.quotifySqlString("insert into [" + PCS_SCHEMA_NAME + "].[" + TAB_STATUS + "] values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")))
		{
			ps.setString(15, serverRole.name());
			if (hist == null)
			{
				ps.setTimestamp(1, new Timestamp(System.currentTimeMillis()));
				ps.setString(2, null);
				ps.setString(3, null);
				ps.setString(4, null);
				ps.setString(5, STATUS_ON_PREM);
				ps.setNull  (6, Types.INTEGER);
				ps.setString(7, "Not a managed cloud database, and not a Postgres: the backup history can only be read from a cloud provider's API or a Postgres backup tool.");
				ps.setString(8, null);
				ps.setString(9, null);
				ps.setString(10, null);
				ps.setString(11, null);
				ps.setString(12, null);
				ps.setString(13, null);
				ps.setString(14, null);
			}
			else
			{
				ps.setTimestamp(1, hist.getFetchTime());
				ps.setString(2, hist.getProvider());
				ps.setString(3, hist.getProjectId());
				ps.setString(4, cut(hist.getInstanceId(), 255));
				ps.setString(5, hist.getAccessStatus().name());
				if (hist.getHttpStatus() > 0) ps.setInt(6, hist.getHttpStatus()); else ps.setNull(6, Types.INTEGER);
				ps.setString(7, cut(hist.getMessage(), 4000));
				ps.setString(8, cut(hist.getRequiredPermission(), 255));
				ps.setString(9, cut(hist.getRequiredRole(), 255));
				ps.setString(10, hist.getPrincipal());
				ps.setString(11, cut(hist.getConfigMessage(), 4000));
				ps.setString(12, cut(hist.getToolCommand(), 4000));
				ps.setString(13, cut(hist.getDetectedFrom(), 255));
				ps.setString(14, cut(String.join("\n", hist.getToolProblems()), 4000));
			}
			ps.executeUpdate();
		}

		//------------------------------------
		// CONFIG
		//------------------------------------
		recreate(pcsConn, TAB_CONFIG, ""
				+ "    [backups_enabled]                " + i     + " NULL \n"
				+ "   ,[backup_start_time_utc]          " + vc20  + " NULL \n"
				+ "   ,[backup_location]                " + vc60  + " NULL \n"
				+ "   ,[retained_backups]               " + i     + " NULL \n"
				+ "   ,[retention_unit]                 " + vc20  + " NULL \n"
				+ "   ,[pitr_enabled]                   " + i     + " NULL \n"
				+ "   ,[transaction_log_retention_days] " + i     + " NULL \n"
				+ "   ,[binary_log_enabled]             " + i     + " NULL \n"
				);
		if (hist != null && (hist.getBackupsEnabled() != null || hist.getRetainedBackups() != null))
		{
			try (PreparedStatement ps = pcsConn.prepareStatement(pcsConn.quotifySqlString("insert into [" + PCS_SCHEMA_NAME + "].[" + TAB_CONFIG + "] values(?,?,?,?,?,?,?,?)")))
			{
				setBool(ps, 1, hist.getBackupsEnabled());
				ps.setString(2, hist.getBackupStartTime());
				ps.setString(3, hist.getBackupLocation());
				setInt (ps, 4, hist.getRetainedBackups());
				ps.setString(5, hist.getRetentionUnit());
				setBool(ps, 6, hist.getPitrEnabled());
				setInt (ps, 7, hist.getTransactionLogRetentionDays());
				setBool(ps, 8, hist.getBinaryLogEnabled());
				ps.executeUpdate();
			}
		}

		//------------------------------------
		// RUNS
		//------------------------------------
		recreate(pcsConn, TAB_RUNS, ""
				+ "    [id]                " + vc60  + "     NULL \n"
				+ "   ,[backup_type]       " + vc20  + "     NULL \n"
				+ "   ,[backup_kind]       " + vc20  + "     NULL \n"
				+ "   ,[status]            " + vc20  + "     NULL \n"
				+ "   ,[enqueued_time]     " + ts    + "     NULL \n"
				+ "   ,[window_start_time] " + ts    + "     NULL \n"
				+ "   ,[start_time]        " + ts    + "     NULL \n"
				+ "   ,[end_time]          " + ts    + "     NULL \n"
				+ "   ,[duration_sec]      " + bi    + "     NULL \n"
				+ "   ,[location]          " + vc255 + "     NULL \n"
				+ "   ,[description]       " + vc4k  + "     NULL \n"
				+ "   ,[error_code]        " + vc255 + "     NULL \n"
				+ "   ,[error_message]     " + vc4k  + "     NULL \n"
				+ "   ,[size_bytes]        " + bi    + "     NULL \n"
				+ "   ,[repo_size_bytes]   " + bi    + "     NULL \n"
				+ "   ,[wal_start]         " + vc60  + "     NULL \n"
				+ "   ,[wal_stop]          " + vc60  + "     NULL \n"
				+ "   ,[prior_id]          " + vc255 + "     NULL \n"
				+ "   ,[retention_status]  " + vc20  + "     NULL \n"
				);
		if (hist != null && ! hist.getRuns().isEmpty())
		{
			try (PreparedStatement ps = pcsConn.prepareStatement(pcsConn.quotifySqlString("insert into [" + PCS_SCHEMA_NAME + "].[" + TAB_RUNS + "] values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")))
			{
				for (BackupRun r : hist.getRuns())
				{
					ps.setString   (1,  cut(r.getId(), 60));
					ps.setString   (2,  cut(r.getType(), 20));
					ps.setString   (3,  cut(r.getBackupKind(), 20));
					ps.setString   (4,  cut(r.getStatus(), 20));
					ps.setTimestamp(5,  r.getEnqueuedTime());
					ps.setTimestamp(6,  r.getWindowStartTime());
					ps.setTimestamp(7,  r.getStartTime());
					ps.setTimestamp(8,  r.getEndTime());
					if (r.getDurationSec() >= 0) ps.setLong(9, r.getDurationSec()); else ps.setNull(9, Types.BIGINT);
					ps.setString   (10, cut(r.getLocation(), 255));
					ps.setString   (11, cut(r.getDescription(), 4000));
					ps.setString   (12, cut(r.getErrorCode(), 255));
					ps.setString   (13, cut(r.getErrorMessage(), 4000));
					setLong        (ps, 14, r.getSizeBytes());
					setLong        (ps, 15, r.getRepoSizeBytes());
					ps.setString   (16, cut(r.getWalStart(), 60));
					ps.setString   (17, cut(r.getWalStop(), 60));
					ps.setString   (18, cut(r.getPriorId(), 255));
					ps.setString   (19, cut(r.getRetentionStatus(), 20));
					ps.addBatch();
				}
				ps.executeBatch();
			}
		}
	}

	private static void recreate(DbxConnection pcsConn, String tabName, String columns)
	throws SQLException
	{
		try (Statement stmnt = pcsConn.createStatement())
		{
			if (DbUtils.checkIfTableExistsNoThrow(pcsConn, null, PCS_SCHEMA_NAME, tabName))
				stmnt.executeUpdate(pcsConn.quotifySqlString("drop table [" + PCS_SCHEMA_NAME + "].[" + tabName + "]"));

			stmnt.executeUpdate(pcsConn.quotifySqlString("create table [" + PCS_SCHEMA_NAME + "].[" + tabName + "] (\n" + columns + ")"));
		}
	}

	private static void setBool(PreparedStatement ps, int pos, Boolean val) throws SQLException
	{
		if (val == null) ps.setNull(pos, Types.INTEGER); else ps.setInt(pos, val ? 1 : 0);
	}

	private static void setInt(PreparedStatement ps, int pos, Integer val) throws SQLException
	{
		if (val == null) ps.setNull(pos, Types.INTEGER); else ps.setInt(pos, val);
	}

	private static void setLong(PreparedStatement ps, int pos, Long val) throws SQLException
	{
		if (val == null) ps.setNull(pos, Types.BIGINT); else ps.setLong(pos, val);
	}

	private static String cut(String str, int len)
	{
		return (str != null && str.length() > len) ? str.substring(0, len) : str;
	}


	//------------------------------------------------------------------
	// On-demand extraction (ExtractionType.BACKUP_HISTORY) for collectors that have no other extraction (Postgres, MySQL)
	//------------------------------------------------------------------
	/**
	 * Runs {@link BackupHistoryExtractor#extract} in a background thread on a cloned recording connection,
	 * and keeps the status that {@code ICounterController.getExtractionStatus()} returns (same shape as SQL Server's).
	 */
	public static class OnDemand
	{
		private final AtomicBoolean _running    = new AtomicBoolean(false);
		private volatile Instant    _lastRun    = null;
		private volatile String     _lastStatus = "never";

		public void trigger(ICounterController cc, String srvName)
		{
			if ( ! _running.compareAndSet(false, true) )
				throw new IllegalStateException("Extraction BACKUP_HISTORY is already in progress for server " + srvName);

			DbxConnection pcsConn = null;
			PersistWriterJdbc writer = PersistentCounterHandler.hasInstance() ? PersistentCounterHandler.getInstance().getPersistWriterJdbc() : null;
			if (writer != null)
			{
				try { pcsConn = writer.cloneStorageConnection("BACKUP_HISTORY"); }
				catch (Exception ex)
				{
					_running.set(false);
					throw new IllegalStateException("Problems cloning the PCS Writer Connection. For BACKUP_HISTORY extraction. Msg=" + ex.getMessage(), ex);
				}
			}
			if (pcsConn == null)
			{
				_running.set(false);
				throw new IllegalStateException("No PCS storage connection available for on-demand BACKUP_HISTORY extraction. "
						+ "The collector may not have completed its first recording cycle yet.");
			}

			final DbxConnection finalPcsConn = pcsConn;
			Thread t = new Thread(() ->
			{
				_lastStatus = "running";
				try
				{
					_logger.info("On-demand extraction started: type=BACKUP_HISTORY, server={}", srvName);
					BackupCatalog hist = extract(cc, finalPcsConn);
					_lastRun    = Instant.now();
					_lastStatus = (hist == null || hist.isOk()) ? "ok" : ("ok: " + hist.getAccessStatus());
					_logger.info("On-demand extraction completed: type=BACKUP_HISTORY, server={}", srvName);
				}
				catch (Exception ex)
				{
					_lastStatus = "error: " + ex.getMessage();
					_logger.warn("On-demand extraction failed: type=BACKUP_HISTORY, server=" + srvName, ex);
				}
				finally
				{
					finalPcsConn.closeNoThrow();
					_running.set(false);
				}
			}, "OnDemand-BACKUP_HISTORY-" + srvName);
			t.setDaemon(true);
			t.start();
		}

		public Map<String, Object> getStatus()
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("running",    _running.get());
			m.put("lastRun",    _lastRun != null ? _lastRun.toString() : null);
			m.put("lastStatus", _lastStatus);
			return m;
		}
	}
}

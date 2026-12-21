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

import com.dbxtune.ICounterController;
import com.dbxtune.cloud.CloudBackupHistory;
import com.dbxtune.cloud.CloudBackupHistory.BackupRun;
import com.dbxtune.hostmon.HostMonitorConnection;
import com.dbxtune.hostmon.HostMonitorConnectionCloud;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;

/**
 * Copies the backup history of a managed cloud database (GCP Cloud SQL today) into the recording database,
 * schema {@value #PCS_SCHEMA_NAME} (the same schema as the SQL Server msdb backup history).
 * <ul>
 *   <li>{@value #TAB_STATUS} - one row: did the read work (OK / NO_ACCESS / ...), or {@value #STATUS_ON_PREM} when the collector does not monitor a cloud instance</li>
 *   <li>{@value #TAB_CONFIG} - one row: backups enabled, start time, retention, point in time recovery</li>
 *   <li>{@value #TAB_RUNS}   - one row per backup in the last N days</li>
 * </ul>
 * Unlike the SQL extractors (see {@link DbmsExtractorAbstract}) the source is the cloud provider's REST API, not the monitored DBMS.
 * <p>
 * Called at the midnight rollover, on demand (DbxCentral / MCP {@code BACKUP_HISTORY}), and before a manually created DSR.
 */
public class CloudBackupHistoryExtractor
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String EXTRACTOR_NAME  = "Cloud Backup History";
	public static final String PCS_SCHEMA_NAME = "backup_history";
	public static final String TAB_STATUS      = "cloud_backup_status";
	public static final String TAB_CONFIG      = "cloud_backup_config";
	public static final String TAB_RUNS        = "cloud_backup_runs";

	/** Written to {@value #TAB_STATUS}.access_status when the collector does not monitor a cloud instance */
	public static final String STATUS_ON_PREM  = "ON_PREM";

	@PropDoc(unit = "days", desc = "Cloud databases (GCP Cloud SQL): how many days of backup history are copied into the recording database (for the Daily Summary Report).")
	public static final String PROPKEY_historyDays = "CloudBackupHistoryExtractor.history.days";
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

	/**
	 * Read the backup history from the cloud provider and store it in the recording database.
	 * Not a cloud instance: only the status row ({@value #STATUS_ON_PREM}) is written, so the DSR can say why there is no history.
	 * <p>
	 * Never throws: problems are logged and written to the status table.
	 *
	 * @return the history read, or null when on-prem or when writing failed
	 */
	public static CloudBackupHistory extract(ICounterController cc, DbxConnection pcsConn)
	{
		long startTime = System.currentTimeMillis();

		HostMonitorConnectionCloud cloudConn = getCloudConnection(cc);
		CloudBackupHistory hist = null;
		if (cloudConn != null)
		{
			int days = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_historyDays, DEFAULT_historyDays);
			_logger.info("[" + PCS_SCHEMA_NAME + "] Start: Transfer (last " + days + " days) of '" + EXTRACTOR_NAME + "' from " + cloudConn.getCloudProvider().getDisplayName() + ".");
			hist = cloudConn.fetchBackupHistory(days, MAX_PAGES);
		}

		try
		{
			write(pcsConn, hist);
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
	 * @param hist  null = not a cloud instance (only the status row, {@value #STATUS_ON_PREM})
	 */
	public static void write(DbxConnection pcsConn, CloudBackupHistory hist)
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
				);
		try (PreparedStatement ps = pcsConn.prepareStatement(pcsConn.quotifySqlString("insert into [" + PCS_SCHEMA_NAME + "].[" + TAB_STATUS + "] values(?,?,?,?,?,?,?,?,?,?,?)")))
		{
			if (hist == null)
			{
				ps.setTimestamp(1, new Timestamp(System.currentTimeMillis()));
				ps.setString(2, null);
				ps.setString(3, null);
				ps.setString(4, null);
				ps.setString(5, STATUS_ON_PREM);
				ps.setNull  (6, Types.INTEGER);
				ps.setString(7, "Not a managed cloud database: the backup history can only be read from a cloud provider's API.");
				ps.setString(8, null);
				ps.setString(9, null);
				ps.setString(10, null);
				ps.setString(11, null);
			}
			else
			{
				ps.setTimestamp(1, hist.getFetchTime());
				ps.setString(2, hist.getProvider() == null ? null : hist.getProvider().getCode());
				ps.setString(3, hist.getProjectId());
				ps.setString(4, hist.getInstanceId());
				ps.setString(5, hist.getAccessStatus().name());
				if (hist.getHttpStatus() > 0) ps.setInt(6, hist.getHttpStatus()); else ps.setNull(6, Types.INTEGER);
				ps.setString(7, cut(hist.getMessage(), 4000));
				ps.setString(8, hist.getRequiredPermission());
				ps.setString(9, hist.getRequiredRole());
				ps.setString(10, hist.getPrincipal());
				ps.setString(11, cut(hist.getConfigMessage(), 4000));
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
		if (hist != null && hist.getBackupsEnabled() != null)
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
				+ "   ,[location]          " + vc60  + "     NULL \n"
				+ "   ,[description]       " + vc4k  + "     NULL \n"
				+ "   ,[error_code]        " + vc255 + "     NULL \n"
				+ "   ,[error_message]     " + vc4k  + "     NULL \n"
				);
		if (hist != null && ! hist.getRuns().isEmpty())
		{
			try (PreparedStatement ps = pcsConn.prepareStatement(pcsConn.quotifySqlString("insert into [" + PCS_SCHEMA_NAME + "].[" + TAB_RUNS + "] values(?,?,?,?,?,?,?,?,?,?,?,?,?)")))
			{
				for (BackupRun r : hist.getRuns())
				{
					ps.setString   (1,  r.getId());
					ps.setString   (2,  r.getType());
					ps.setString   (3,  r.getBackupKind());
					ps.setString   (4,  r.getStatus());
					ps.setTimestamp(5,  r.getEnqueuedTime());
					ps.setTimestamp(6,  r.getWindowStartTime());
					ps.setTimestamp(7,  r.getStartTime());
					ps.setTimestamp(8,  r.getEndTime());
					if (r.getDurationSec() >= 0) ps.setLong(9, r.getDurationSec()); else ps.setNull(9, Types.BIGINT);
					ps.setString   (10, r.getLocation());
					ps.setString   (11, cut(r.getDescription(), 4000));
					ps.setString   (12, r.getErrorCode());
					ps.setString   (13, cut(r.getErrorMessage(), 4000));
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

	private static String cut(String str, int len)
	{
		return (str != null && str.length() > len) ? str.substring(0, len) : str;
	}


	//------------------------------------------------------------------
	// On-demand extraction (ExtractionType.BACKUP_HISTORY) for collectors that have no other extraction (Postgres, MySQL)
	//------------------------------------------------------------------
	/**
	 * Runs {@link CloudBackupHistoryExtractor#extract} in a background thread on a cloned recording connection,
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
					CloudBackupHistory hist = extract(cc, finalPcsConn);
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

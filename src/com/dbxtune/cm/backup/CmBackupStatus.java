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
package com.dbxtune.cm.backup;

import java.lang.invoke.MethodHandles;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;

import javax.naming.NameNotFoundException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterControllerPostgres;
import com.dbxtune.ICounterController;
import com.dbxtune.IGuiController;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmDescriptionProviderBase;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.AlarmEventAutoBackupDisabled;
import com.dbxtune.alarm.events.AlarmEventLastBackupFailed;
import com.dbxtune.alarm.events.AlarmEventBackupCheckFailed;
import com.dbxtune.alarm.events.AlarmEventNoRecentBackup;
import com.dbxtune.alarm.events.postgres.AlarmEventPgWalMissing;
import com.dbxtune.backup.BackupCatalog;
import com.dbxtune.backup.BackupCatalog.BackupRun;
import com.dbxtune.backup.BackupCheck;
import com.dbxtune.backup.PgBackupToolReader;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CmSettingsHelper.RegExpInputValidator;
import com.dbxtune.cm.CmSummaryAbstract.ServerRole;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.hostmon.HostMonitorConnectionCloud;
import com.dbxtune.pcs.BackupHistoryExtractor;
import com.dbxtune.pcs.report.content.BackupHistory;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;

/**
 * Newest backups, read from where the backup history is kept: one row.
 * <ul>
 *   <li>a managed cloud database (GCP Cloud SQL): the cloud provider's API (the Host Monitor connection is a {@link HostMonitorConnectionCloud})</li>
 *   <li>an on-prem Postgres: the backup tool found in archive_command (pgBackRest, Barman, barman-cloud, WAL-G) or your own script, run on the DB host through the Host Monitor (SSH)</li>
 * </ul>
 * Used by PostgresTune, MySqlTune and SqlServerTune (MySQL and SQL Server: cloud only; on-prem SQL Server has msdb in CmDatabases).
 * <p>
 * The SQL only gives the row shape (it returns no rows), the row is added in {@link #localCalculation(CounterSample)}
 * (as the cloud mode of the Postgres CmErrorLog does).
 * <p>
 * Alarms, with the same logic as LastDbBackupAgeInHours in the SQL Server CmDatabases:
 * <ul>
 *   <li>LastBackupAgeInHours     - the newest successful backup (any kind) is older than ## hours (ON by default, 26 hours: a backup every day)</li>
 *   <li>LastFullBackupAgeInHours - the newest successful FULL backup is older than ## hours (OFF by default: for weekly-full setups, for example 192)</li>
 *   <li>LastBackupFailed         - the newest backup that ended, FAILED (cloud, Barman, barman-cloud, own script: pgBackRest and WAL-G keep only complete backups)</li>
 *   <li>WalMissingCount          - WAL files are missing in the archive (own script with a WAL archive check)</li>
 *   <li>CheckFailedCount         - the backup status could not be read several times in a row (ON by default, the third time)</li>
 *   <li>BackupsDisabled          - automated backups are turned off (cloud)</li>
 * </ul>
 * On a standby (see {@link BackupCheck}) the age and BackupsDisabled alarms are not raised: a group needs one fresh backup, not one per server.
 * <p>
 * A missing IAM permission / sudo rule is NOT an alarm (it would be raised every refresh until somebody fixes it): it is in 'access_status', the log and the DSR.
 */
public class CmBackupStatus
extends CountersModel
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmBackupStatus.class.getSimpleName();
	public static final String   SHORT_NAME       = "Backup Status";
	public static final String   HTML_DESC        =
		"<html>" +
		"Newest backups, read from where the backup history is kept:<br>" +
		"<ul>" +
		"  <li>Managed cloud database (GCP Cloud SQL): the cloud provider's API.<br>" +
		"      Needs the IAM role <code>roles/cloudsql.viewer</code> (permission <code>cloudsql.backupRuns.list</code>) for the collector's GCP account.</li>" +
		"  <li>On-prem Postgres: the backup tool found in <code>archive_command</code> (pgBackRest, Barman, barman-cloud, WAL-G), or your own script (<code>PgBackupToolReader.user.command</code>),<br>" +
		"      run on the DB host through the Host Monitor (SSH) as <code>sudo -n -u postgres</code>.</li>" +
		"</ul>" +
		"Neither keeps a backup catalog in the database, so this is where the backups are seen.<br>" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_HOST_MONITOR;
	public static final String   GUI_ICON_FILE    = "images/" + CM_NAME + ".png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {CM_NAME};
	public static final String[] NEED_ROLES       = new String[] {};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final String[] PCT_COLUMNS      = new String[] {};
	public static final String[] DIFF_COLUMNS     = new String[] {};

	public static final boolean  NEGATIVE_DIFF_COUNTERS_TO_ZERO = true;
	public static final boolean  IS_SYSTEM_CM                   = true;
	public static final int      DEFAULT_POSTPONE_TIME          = 900; // 15 minutes: one Cloud SQL Admin API call / backup tool command per refresh
	public static final int      DEFAULT_QUERY_TIMEOUT          = CountersModel.DEFAULT_sqlQueryTimeout;

	@Override public int     getDefaultPostponeTime()                 { return DEFAULT_POSTPONE_TIME; }
	@Override public int     getDefaultQueryTimeout()                 { return DEFAULT_QUERY_TIMEOUT; }
	@Override public boolean getDefaultIsNegativeDiffCountersToZero() { return NEGATIVE_DIFF_COUNTERS_TO_ZERO; }
	@Override public Type    getTemplateLevel()                       { return Type.SMALL; }

	/**
	 * FACTORY  method to create the object
	 */
	public static CountersModel create(ICounterController counterController, IGuiController guiController)
	{
		if (guiController != null && guiController.hasGUI())
			guiController.splashWindowProgress("Loading: Counter Model '" + CM_NAME + "'");

		return new CmBackupStatus(counterController, guiController);
	}

	public CmBackupStatus(ICounterController counterController, IGuiController guiController)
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

		CounterSetTemplates.register(this);
	}

	/** Not a cloud instance, and not a Postgres (with the backup tool reader enabled): nothing to read */
	@Override
	public boolean isRefreshable()
	{
		boolean isCloud    = BackupHistoryExtractor.getCloudConnection(getCounterController()) != null;
		boolean isPgOnPrem = getCounterController() instanceof CounterControllerPostgres
				&& Configuration.getCombinedConfiguration().getBooleanProperty(PgBackupToolReader.PROPKEY_enabled, PgBackupToolReader.DEFAULT_enabled);
		if ( ! isCloud && ! isPgOnPrem )
			return false;

		return super.isRefreshable();
	}

	@Override
	public List<String> getPkForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		List<String> pkCols = new LinkedList<>();
		pkCols.add("instance");
		return pkCols;
	}

	/**
	 * No rows: only the shape. The row is added from the cloud API in localCalculation().
	 * The CM is used by Postgres, MySQL and SQL Server, so the date/time type (and MySQL's FROM DUAL) follow the DBMS.
	 */
	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		// Quoted aliases: Postgres folds unquoted names to lower case (and H2 to upper case), the alarms read 'LastBackupAgeInHours' etc.
		String ts   = "timestamp";
		String from = "";
		String q    = "\"";
		if (conn != null && conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_MSSQL))
		{
			ts = "datetime";
		}
		else if (conn != null && conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_MYSQL, "MariaDB"))
		{
			ts   = "datetime";
			from = "FROM DUAL \n";
			q    = "`";
		}

		return ""
			+ "-- " + CM_NAME + ": the row is fetched from the cloud provider's API (in localCalculation)\n"
			+ "SELECT \n"
			+ "     cast(NULL as varchar(255) ) AS " + q + "instance" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "provider" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "access_status" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "ServerRole" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "CheckFailedCount" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "BackupsEnabled" + q + " \n"
			+ "    ,cast(NULL as " + ts + "   ) AS " + q + "LastBackupTime" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "LastBackupAgeInHours" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "LastBackupType" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "LastBackupDurationSec" + q + " \n"
			+ "    ,cast(NULL as " + ts + "   ) AS " + q + "LastFullBackupTime" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "LastFullBackupAgeInHours" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "LastFinishedStatus" + q + " \n"
			+ "    ,cast(NULL as " + ts + "   ) AS " + q + "LastFinishedTime" + q + " \n"
			+ "    ,cast(NULL as varchar(1000)) AS " + q + "LastFinishedError" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "FailedLast24h" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "WalMissingCount" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "PitrEnabled" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "BackupStartTimeUtc" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "RetainedBackups" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "RunsRead" + q + " \n"
			+ "    ,cast(NULL as varchar(255) ) AS " + q + "principal" + q + " \n"
			+ "    ,cast(NULL as varchar(1000)) AS " + q + "message" + q + " \n"
			+ "    ,cast(NULL as varchar(1000)) AS " + q + "problems" + q + " \n"
			+ "    ,cast(NULL as varchar(1000)) AS " + q + "command" + q + " \n"
			+ from
			+ "WHERE 1 = 2 \n";
	}

	/** Last history read: also used by the alarm descriptions */
	private BackupCatalog _lastHistory;

	/** Failed checks in a row, since the collector started */
	private int           _checkFailedCount;

	/** Last check that worked: its name is kept while the checks fail (a script can't tell its name then), null = none since the collector started */
	private BackupCatalog _lastOkHistory;

	/**
	 * Count failed checks. A source that has never worked, and was only found (not configured), is not counted:
	 * it is not set up yet (no sudo rule, no IAM role, no SSH), and the Daily Summary Report says what to do.
	 */
	private void countFailedChecks(BackupCatalog hist)
	{
		if (hist.isOk())
		{
			_checkFailedCount = 0;
			_lastOkHistory    = hist;
			return;
		}
		boolean isConfigured = StringUtil.hasValue(hist.getDetectedFrom()) && hist.getDetectedFrom().startsWith("property ");
		if (_lastOkHistory != null || isConfigured)
			_checkFailedCount++;
	}

	@Override
	public void localCalculation(CounterSample newSample)
	{
		// Cloud: read enough days to see a backup older than the alarm thresholds
		Configuration conf = Configuration.getCombinedConfiguration();
		int thresholdHours = Math.max(conf.getIntProperty(PROPKEY_alarm_LastBackupAgeInHours, DEFAULT_alarm_LastBackupAgeInHours), conf.getIntProperty(PROPKEY_alarm_LastFullBackupAgeInHours, DEFAULT_alarm_LastFullBackupAgeInHours));
		int sinceDays      = Math.max(2, Math.min(35, thresholdHours / 24 + 2));

		// Postgres: archive_command is read with the collector's connection (this is the refresh thread)
		BackupCatalog hist = BackupHistoryExtractor.fetch(getCounterController(), sinceDays, 3, getCounterController().getMonConnection());
		if (hist == null)
			return;
		_lastHistory = hist;
		countFailedChecks(hist);

		String instance = hist.getInstanceDisplayName();
		if ( ! hist.isOk() && _lastOkHistory != null && Objects.equals(hist.getProvider(), _lastOkHistory.getProvider()) )
			instance = _lastOkHistory.getInstanceDisplayName();

		BackupRun lastOk   = hist.getLastSuccessful();
		BackupRun lastFull = hist.getLastSuccessfulFull();
		BackupRun lastFin  = hist.getLastFinished();

		List<Object> row = new ArrayList<>();
		row.add(StringUtil.hasValue(instance) ? instance : "-"); // instance
		row.add(hist.getProvider());         // provider
		row.add(hist.getAccessStatus().name());                                            // access_status
		row.add(BackupHistoryExtractor.getServerRole(getCounterController()).name());      // ServerRole
		row.add(_checkFailedCount);                                                        // CheckFailedCount
		row.add(toInt(hist.getBackupsEnabled()));                                          // BackupsEnabled
		row.add(lastOk == null ? null : lastOk.getTime());                                 // LastBackupTime
		row.add(hist.isOk() ? hist.getLastSuccessfulAgeInHours() : null);                  // LastBackupAgeInHours
		row.add(lastOk == null ? null : lastOk.getType() != null ? lastOk.getType() : lastOk.getBackupKind()); // LastBackupType
		row.add(lastOk == null || lastOk.getDurationSec() < 0 ? null : (int) lastOk.getDurationSec()); // LastBackupDurationSec
		row.add(lastFull == null ? null : lastFull.getTime());                             // LastFullBackupTime
		row.add(hist.isOk() ? hist.getLastSuccessfulFullAgeInHours() : null);              // LastFullBackupAgeInHours
		row.add(lastFin == null ? null : lastFin.getStatus());                             // LastFinishedStatus
		row.add(lastFin == null ? null : lastFin.getTime());                               // LastFinishedTime
		row.add(lastFin == null ? null : cut(lastFin.getErrorMessage(), 1000));            // LastFinishedError
		row.add(hist.isOk() ? hist.getFailedCount(24) : null);                             // FailedLast24h
		row.add(hist.getWalMissingCount());                                                // WalMissingCount
		row.add(toInt(hist.getPitrEnabled()));                                             // PitrEnabled
		row.add(hist.getBackupStartTime());                                                // BackupStartTimeUtc
		row.add(hist.getRetainedBackups());                                                // RetainedBackups
		row.add(hist.getRuns().size());                                                    // RunsRead
		row.add(hist.getPrincipal());                                                      // principal
		row.add(cut(StringUtil.hasValue(hist.getMessage()) ? hist.getMessage() : hist.getConfigMessage(), 1000)); // message
		row.add(cut(String.join("; ", hist.getToolProblems()), 1000));                     // problems
		row.add(cut(hist.getToolCommand(), 1000));                                         // command

		newSample.addRow(this, row);
	}

	private static Integer toInt(Boolean b)
	{
		return b == null ? null : (b ? 1 : 0);
	}

	private static String cut(String str, int len)
	{
		return (str != null && str.length() > len) ? str.substring(0, len) : str;
	}

	@Override
	public void sendAlarmRequest()
	{
		if ( ! hasAbsData() || getAbsRowCount() == 0 )
			return;

		if ( ! AlarmHandler.hasInstance() )
			return;

		AlarmHandler alarmHandler = AlarmHandler.getInstance();
		String       dbmsSrvName  = getServerName();

		for (int r = 0; r < getAbsRowCount(); r++)
		{
			// Missing, old or disabled backups: only checked on the server where backups are expected (primary / standby)
			boolean isAgeChecked = BackupCheck.isAgeCheckedFor(ServerRole.fromString(getAbsString(r, "ServerRole")));

			//-------------------------------------------------------
			// CheckFailedCount: the backup status can't be read
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("CheckFailedCount"))
			{
				int     failedThreshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_CheckFailedCount, DEFAULT_alarm_CheckFailedCount);
				Integer failedCount     = getAbsValueAsInteger(r, "CheckFailedCount");
				if (failedCount != null && failedCount > failedThreshold)
				{
					String failedInstance = getAbsString(r, "instance");
					AlarmEvent ae = new AlarmEventBackupCheckFailed(this, failedThreshold, failedInstance, getAbsString(r, "provider"), failedCount, getAbsString(r, "access_status"), getAbsString(r, "message"));
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), failedThreshold)
					{
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							setRowAsExtendedDescription(cm, alarmEvent, getRowPk());
							if (AlarmPhase.CANCEL.equals(phase))
								alarmEvent.setCancelDescription("Instance '" + failedInstance + "': the backup check works again.");
						}
					});
					ae.createAlarmOptionsMessage(this, "CheckFailedCount");
					alarmHandler.addAlarm(ae);
				}
			}

			// No access (or an API error): we do not know anything about the backups, so no NEW alarms, and the active ones stay
			// The access problem is logged and shown in the Daily Summary Report
			if ( ! BackupCatalog.AccessStatus.OK.name().equals(getAbsString(r, "access_status")) )
			{
				if (_checkFailedCount > 0) // 0 = the source is not set up: then there is nothing to wait for
					keepActiveBackupAlarms(alarmHandler, isAgeChecked);
				continue;
			}

			String  instance       = getAbsString(r, "instance");
			String  provider       = getAbsString(r, "provider");
			Double  backupsEnabled = getAbsValueAsDouble(r, "BackupsEnabled");
			boolean isDisabled     = backupsEnabled != null && backupsEnabled.intValue() == 0;

			//-------------------------------------------------------
			// BackupsDisabled
			//-------------------------------------------------------
			if (isAgeChecked && isDisabled && isSystemAlarmsForColumnEnabledAndInTimeRange("BackupsDisabled"))
			{
				boolean enabled = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_alarm_BackupsDisabled, DEFAULT_alarm_BackupsDisabled);
				if (enabled)
				{
					AlarmEvent ae = new AlarmEventAutoBackupDisabled(this, instance);
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), null)
					{
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							int rowId = setRowAsExtendedDescription(cm, alarmEvent, getRowPk());
							if (AlarmPhase.CANCEL.equals(phase))
							{
								boolean isRoleChanged = rowId != -1 && ! BackupCheck.isAgeCheckedFor(ServerRole.fromString(cm.getAbsString(rowId, "ServerRole")));
								alarmEvent.setCancelDescription("Instance '" + instance + "': automated backups are " + (isRoleChanged ? "not checked" + BackupCheck.ROLE_CHANGED_TEXT : "enabled again."));
							}
						}
					});
					ae.createAlarmOptionsMessage(this, "BackupsDisabled");
					alarmHandler.addAlarm(ae);
				}
			}

			//-------------------------------------------------------
			// LastBackupAgeInHours (same logic as LastDbBackupAgeInHours in the SQL Server CmDatabases)
			// Not when backups are disabled: 'BackupsDisabled' says that
			//-------------------------------------------------------
			if (isAgeChecked && ! isDisabled && isSystemAlarmsForColumnEnabledAndInTimeRange("LastBackupAgeInHours"))
			{
				Double val = getAbsValueAsDouble(r, "LastBackupAgeInHours");
				if (val == null)
					val = -1.0;

				int threshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastBackupAgeInHours, DEFAULT_alarm_LastBackupAgeInHours);

				// -1 = no successful backup in the days read (more days than the threshold): that is also too old
				if (val.intValue() > threshold || val.intValue() < 0)
				{
					String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastBackupAgeInHoursForSrv,  DEFAULT_alarm_LastBackupAgeInHoursForSrv);
					String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastBackupAgeInHoursSkipSrv);

					// note: this must be set to true at start, otherwise all below rules will be disabled (it "stops" processing at first doAlarm==false)
					boolean doAlarm = true;
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp))); //     matches the KEEP Srv regexp
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp))); // NO match in the SKIP Srv regexp

					if (doAlarm)
					{
						String lastBackupTime = getAbsValue(r, "LastBackupTime") + "";

						AlarmEvent ae = new AlarmEventNoRecentBackup(this, threshold, instance, provider, "", lastBackupTime, val.intValue());
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), threshold)
						{
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								int rowId = setRowAsExtendedDescription(cm, alarmEvent, getRowPk());
								if (AlarmPhase.CANCEL.equals(phase))
								{
									if (rowId != -1)
									{
										Double ageNow  = cm.getAbsValueAsDouble(rowId, "LastBackupAgeInHours");
										Object timeNow = cm.getAbsValue        (rowId, "LastBackupTime");
										String roleChanged = BackupCheck.isAgeCheckedFor(ServerRole.fromString(cm.getAbsString(rowId, "ServerRole"))) ? "" : BackupCheck.ROLE_CHANGED_TEXT;
										alarmEvent.setCancelDescription(getAlarmCancelText("Instance '" + instance + "': the last successful backup", toAlarmCancelValue(ageNow) + " hours old (" + toAlarmCancelValue(timeNow) + ")", " hours") + roleChanged);
									}
									else
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone("Instance '" + instance + "'"));
									}
								}
							}
						});
						ae.createAlarmOptionsMessage(this, "LastBackupAgeInHours");
						alarmHandler.addAlarm(ae);
					}
				}
			}

			//-------------------------------------------------------
			// LastFullBackupAgeInHours (OFF by default): for setups with a weekly full + daily diff/incr
			//-------------------------------------------------------
			int fullThreshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastFullBackupAgeInHours, DEFAULT_alarm_LastFullBackupAgeInHours);
			if (isAgeChecked && ! isDisabled && fullThreshold > 0 && isSystemAlarmsForColumnEnabledAndInTimeRange("LastFullBackupAgeInHours"))
			{
				Double val = getAbsValueAsDouble(r, "LastFullBackupAgeInHours");
				if (val == null)
					val = -1.0;

				if (val.intValue() > fullThreshold || val.intValue() < 0)
				{
					String keepSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastBackupAgeInHoursForSrv,  DEFAULT_alarm_LastBackupAgeInHoursForSrv);
					String skipSrvRegExp = Configuration.getCombinedConfiguration().getProperty(PROPKEY_alarm_LastBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastBackupAgeInHoursSkipSrv);

					boolean doAlarm = true;
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(keepSrvRegExp) ||   dbmsSrvName.matches(keepSrvRegExp)));
					doAlarm = (doAlarm && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! dbmsSrvName.matches(skipSrvRegExp)));

					if (doAlarm)
					{
						String lastFullTime = getAbsValue(r, "LastFullBackupTime") + "";

						AlarmEvent ae = new AlarmEventNoRecentBackup(this, fullThreshold, instance, provider, "full", lastFullTime, val.intValue());
						ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), fullThreshold)
						{
							@Override
							public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
							{
								int rowId = setRowAsExtendedDescription(cm, alarmEvent, getRowPk());
								if (AlarmPhase.CANCEL.equals(phase))
								{
									if (rowId != -1)
									{
										Double ageNow  = cm.getAbsValueAsDouble(rowId, "LastFullBackupAgeInHours");
										Object timeNow = cm.getAbsValue        (rowId, "LastFullBackupTime");
										String roleChanged = BackupCheck.isAgeCheckedFor(ServerRole.fromString(cm.getAbsString(rowId, "ServerRole"))) ? "" : BackupCheck.ROLE_CHANGED_TEXT;
										alarmEvent.setCancelDescription(getAlarmCancelText("Instance '" + instance + "': the last successful FULL backup", toAlarmCancelValue(ageNow) + " hours old (" + toAlarmCancelValue(timeNow) + ")", " hours") + roleChanged);
									}
									else
									{
										alarmEvent.setCancelDescription(getAlarmCancelTextGone("Instance '" + instance + "'"));
									}
								}
							}
						});
						ae.createAlarmOptionsMessage(this, "LastFullBackupAgeInHours");
						alarmHandler.addAlarm(ae);
					}
				}
			}

			//-------------------------------------------------------
			// LastBackupFailed: the newest backup that ended, failed
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LastBackupFailed"))
			{
				boolean enabled = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_alarm_LastBackupFailed, DEFAULT_alarm_LastBackupFailed);
				if (enabled && "FAILED".equalsIgnoreCase(getAbsString(r, "LastFinishedStatus")))
				{
					AlarmEvent ae = new AlarmEventLastBackupFailed(this, instance, provider, 0);
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), null)
					{
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							int rowId = setRowAsExtendedDescription(cm, alarmEvent, getRowPk());
							if (AlarmPhase.CANCEL.equals(phase))
							{
								Object status = rowId == -1 ? null : cm.getAbsValue(rowId, "LastFinishedStatus");
								alarmEvent.setCancelDescription("Instance '" + instance + "': the newest backup that ended is now " + toAlarmCancelValue(status) + ".");
							}
						}
					});
					ae.createAlarmOptionsMessage(this, "LastBackupFailed");
					alarmHandler.addAlarm(ae);
				}
			}

			//-------------------------------------------------------
			// WalMissingCount: gaps in the WAL archive (user defined script with a WAL archive check)
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("WalMissingCount"))
			{
				int     walThreshold = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_WalMissingCount, DEFAULT_alarm_WalMissingCount);
				Integer walMissing   = getAbsValueAsInteger(r, "WalMissingCount"); // null = not checked
				if (walMissing != null && walMissing > walThreshold)
				{
					AlarmEvent ae = new AlarmEventPgWalMissing(this, walThreshold, instance, walMissing, getAbsString(r, "problems"));
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), walThreshold)
					{
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							int rowId = setRowAsExtendedDescription(cm, alarmEvent, getRowPk());
							if (AlarmPhase.CANCEL.equals(phase))
							{
								if (rowId != -1)
									alarmEvent.setCancelDescription(getAlarmCancelText("Instance '" + instance + "': missing WAL files in the archive", toAlarmCancelValue(cm.getAbsValue(rowId, "WalMissingCount"))));
								else
									alarmEvent.setCancelDescription(getAlarmCancelTextGone("Instance '" + instance + "'"));
							}
						}
					});
					ae.createAlarmOptionsMessage(this, "WalMissingCount");
					alarmHandler.addAlarm(ae);
				}
			}
		}
	}

	/**
	 * Raise the active alarms about the backups again, so a failed check does not cancel them: only a check that works can tell that the problem is gone.
	 * Taken from the AlarmHandler, so it is also done for alarms from before a restart of the collector.
	 *
	 * @param isAgeChecked  false = the server is now a standby (see {@link BackupCheck}): its "old backup" alarms are not kept
	 */
	private void keepActiveBackupAlarms(AlarmHandler alarmHandler, boolean isAgeChecked)
	{
		for (AlarmEvent ae : new ArrayList<>(alarmHandler.getAlarmList()))
		{
			if ( ! getName().equals(ae.getServiceInfo()) || ! Objects.equals(getServerName(), ae.getServiceName()) )
				continue;

			// Still enabled? An alarm that is turned off goes away as usual
			boolean keep = false;
			if      (ae instanceof AlarmEventNoRecentBackup)     keep = isAgeChecked && (isSystemAlarmsForColumnEnabledAndInTimeRange("LastBackupAgeInHours") || isSystemAlarmsForColumnEnabledAndInTimeRange("LastFullBackupAgeInHours"));
			else if (ae instanceof AlarmEventLastBackupFailed)   keep = isSystemAlarmsForColumnEnabledAndInTimeRange("LastBackupFailed");
			else if (ae instanceof AlarmEventPgWalMissing)       keep = isSystemAlarmsForColumnEnabledAndInTimeRange("WalMissingCount");
			else if (ae instanceof AlarmEventAutoBackupDisabled) keep = isAgeChecked && isSystemAlarmsForColumnEnabledAndInTimeRange("BackupsDisabled");

			if (keep)
				alarmHandler.addAlarm(ae);
		}
	}

	/** Set the CM row as the alarm's extended description (not from a failed check: that row says nothing about the backups). Returns the row id, or -1 if the row is gone */
	private static int setRowAsExtendedDescription(CountersModel cm, AlarmEvent alarmEvent, String rowPk)
	{
		int rowId = cm.getAbsRowIdForPkValue(rowPk);
		if (rowId != -1 && (alarmEvent instanceof AlarmEventBackupCheckFailed || BackupCatalog.AccessStatus.OK.name().equals(cm.getAbsString(rowId, "access_status"))))
			alarmEvent.setExtendedDescription(cm.toTextTableString(DATA_ABS, rowId), cm.toHtmlTableString(DATA_ABS, rowId, true, false, false));
		return rowId;
	}

	public static final String  PROPKEY_alarm_LastBackupAgeInHours        = CM_NAME + ".alarm.system.if.LastBackupAgeInHours.gt";
	public static final int     DEFAULT_alarm_LastBackupAgeInHours        = 26; // the cloud takes one backup a day (+2 hours slack for the backup window)

	public static final String  PROPKEY_alarm_LastBackupAgeInHoursForSrv  = CM_NAME + ".alarm.system.if.LastBackupAgeInHours.for.srv";
	public static final String  DEFAULT_alarm_LastBackupAgeInHoursForSrv  = "";
	
	public static final String  PROPKEY_alarm_LastBackupAgeInHoursSkipSrv = CM_NAME + ".alarm.system.if.LastBackupAgeInHours.skip.srv";
	public static final String  DEFAULT_alarm_LastBackupAgeInHoursSkipSrv = "";

	public static final String  PROPKEY_alarm_LastFullBackupAgeInHours    = CM_NAME + ".alarm.system.if.LastFullBackupAgeInHours.gt";
	public static final int     DEFAULT_alarm_LastFullBackupAgeInHours    = 0;  // off: set it for a weekly full (for example 192 = 8 days)

	public static final String  PROPKEY_alarm_LastBackupFailed            = CM_NAME + ".alarm.system.if.LastBackupFailed";
	public static final boolean DEFAULT_alarm_LastBackupFailed            = true;

	public static final String  PROPKEY_alarm_WalMissingCount             = CM_NAME + ".alarm.system.if.WalMissingCount.gt";
	public static final int     DEFAULT_alarm_WalMissingCount             = 0;  // any missing file: a restore can't get past it

	public static final String  PROPKEY_alarm_CheckFailedCount            = CM_NAME + ".alarm.system.if.CheckFailedCount.gt";
	public static final int     DEFAULT_alarm_CheckFailedCount            = 2;  // the third failed check in a row: 30 minutes after the first one

	public static final String  PROPKEY_alarm_BackupsDisabled             = CM_NAME + ".alarm.system.if.BackupsDisabled";
	public static final boolean DEFAULT_alarm_BackupsDisabled             = true;

	/**
	 * How the backups are read. The two commands are only shown: their text is run by a shell on the DB host,
	 * so it should take more than a login to DbxCentral (or the collector's token) to change them.
	 */
	@Override
	public List<CmSettingsHelper> getLocalSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();

		if (getCounterController() instanceof CounterControllerPostgres)
		{
			list.add(new CmSettingsHelper("Read Backup Tool"   , PgBackupToolReader.PROPKEY_enabled        , Boolean.class, conf.getBooleanProperty(PgBackupToolReader.PROPKEY_enabled        , PgBackupToolReader.DEFAULT_enabled)        , PgBackupToolReader.DEFAULT_enabled        , "On-prem Postgres: read the backup history from the backup tool found in 'archive_command' (pgBackRest, Barman, barman-cloud, WAL-G), or from your own script."));
			list.add(new CmSettingsHelper("Sudo User"          , PgBackupToolReader.PROPKEY_sudoUser       , String.class , conf.getProperty       (PgBackupToolReader.PROPKEY_sudoUser       , PgBackupToolReader.DEFAULT_sudoUser)       , PgBackupToolReader.DEFAULT_sudoUser       , "On-prem Postgres: the OS user the backup tool found in 'archive_command' is run as (sudo -n -u <i>user</i>). Blank = no sudo. Not used for the two commands below, they run as written.", new CmSettingsHelper.OsUserInputValidator()));
			list.add(new CmSettingsHelper("Timeout"            , PgBackupToolReader.PROPKEY_timeoutSec     , Integer.class, conf.getIntProperty    (PgBackupToolReader.PROPKEY_timeoutSec     , PgBackupToolReader.DEFAULT_timeoutSec)     , PgBackupToolReader.DEFAULT_timeoutSec     , "On-prem Postgres: the longest the command may run, in seconds.", new CmSettingsHelper.PositiveIntegerInputValidator()));
			list.add(new CmSettingsHelper("Your Own Script"    , PgBackupToolReader.PROPKEY_userCommand    , String.class , conf.getProperty       (PgBackupToolReader.PROPKEY_userCommand    , PgBackupToolReader.DEFAULT_userCommand)    , PgBackupToolReader.DEFAULT_userCommand    , "On-prem Postgres: a script on the DB host that prints the backup history as JSON (samples in scripts/pg_backup). Can only be changed in the collector's config file.").setReadOnly(true));
			list.add(new CmSettingsHelper("Backup Tool Command", PgBackupToolReader.PROPKEY_command        , String.class , conf.getProperty       (PgBackupToolReader.PROPKEY_command        , PgBackupToolReader.DEFAULT_command)        , PgBackupToolReader.DEFAULT_command        , "On-prem Postgres: the backup tool's list command. Blank = found from 'archive_command'. Can only be changed in the collector's config file.").setReadOnly(true));
		}
		list.add(new CmSettingsHelper("History Days"           , BackupHistoryExtractor.PROPKEY_historyDays, Integer.class, conf.getIntProperty    (BackupHistoryExtractor.PROPKEY_historyDays, BackupHistoryExtractor.DEFAULT_historyDays), BackupHistoryExtractor.DEFAULT_historyDays, "How many days of backup history that are copied to the recording, for 'Backup History' in the Daily Summary Report.", new CmSettingsHelper.PositiveIntegerInputValidator()));
		list.add(new CmSettingsHelper("Check on Role"          , BackupCheck.PROPKEY_onRole                , String.class , conf.getProperty       (BackupCheck.PROPKEY_onRole                , BackupCheck.DEFAULT_onRole)                , BackupCheck.DEFAULT_onRole                , BackupCheck.DESCRIPTION_onRole, new BackupCheck.OnRoleInputValidator()));
		list.add(new CmSettingsHelper("DSR Issue ForSrv"       , BackupHistory.PROPKEY_issueForSrv         , String.class , conf.getProperty       (BackupHistory.PROPKEY_issueForSrv         , BackupHistory.DEFAULT_issueForSrv)         , BackupHistory.DEFAULT_issueForSrv         , "'Backup History' in the Daily Summary Report: only flag it (FYI/WARNING) for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("DSR Issue SkipSrv"      , BackupHistory.PROPKEY_issueSkipSrv        , String.class , conf.getProperty       (BackupHistory.PROPKEY_issueSkipSrv        , BackupHistory.DEFAULT_issueSkipSrv)        , BackupHistory.DEFAULT_issueSkipSrv        , "'Backup History' in the Daily Summary Report: never flag it (FYI/WARNING) for the servers listed (regexp is used), for example development servers without backups. The section is still in the report. Before this rule the 'for' rule is evaluated.", new RegExpInputValidator()));

		return list;
	}

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		CmSettingsHelper.Type isAlarmSwitch = CmSettingsHelper.Type.IS_ALARM_SWITCH;
		List<CmSettingsHelper> list = new ArrayList<>();

		list.add(new CmSettingsHelper("LastBackupAgeInHours",         isAlarmSwitch, PROPKEY_alarm_LastBackupAgeInHours       , Integer.class, conf.getIntProperty    (PROPKEY_alarm_LastBackupAgeInHours       , DEFAULT_alarm_LastBackupAgeInHours       ), DEFAULT_alarm_LastBackupAgeInHours       , "If 'LastBackupAgeInHours' (the newest successful backup, any kind: full, diff, incr) is greater than ## then send 'AlarmEventNoRecentBackup'. Also when no successful backup is found." ));
		list.add(new CmSettingsHelper("LastBackupAgeInHours ForSrv",                 PROPKEY_alarm_LastBackupAgeInHoursForSrv , String .class, conf.getProperty       (PROPKEY_alarm_LastBackupAgeInHoursForSrv , DEFAULT_alarm_LastBackupAgeInHoursForSrv ), DEFAULT_alarm_LastBackupAgeInHoursForSrv , "If 'LastBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastBackupAgeInHours SkipSrv",                PROPKEY_alarm_LastBackupAgeInHoursSkipSrv, String .class, conf.getProperty       (PROPKEY_alarm_LastBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastBackupAgeInHoursSkipSrv), DEFAULT_alarm_LastBackupAgeInHoursSkipSrv, "If 'LastBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastFullBackupAgeInHours",     isAlarmSwitch, PROPKEY_alarm_LastFullBackupAgeInHours   , Integer.class, conf.getIntProperty    (PROPKEY_alarm_LastFullBackupAgeInHours   , DEFAULT_alarm_LastFullBackupAgeInHours   ), DEFAULT_alarm_LastFullBackupAgeInHours   , "If 'LastFullBackupAgeInHours' (the newest successful FULL backup) is greater than ## then send 'AlarmEventNoRecentBackup'. 0 = off. For a weekly full backup, for example 192 (8 days). Uses the same for/skip srv rules as 'LastBackupAgeInHours'." ));
		list.add(new CmSettingsHelper("LastBackupFailed",             isAlarmSwitch, PROPKEY_alarm_LastBackupFailed           , Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_LastBackupFailed           , DEFAULT_alarm_LastBackupFailed           ), DEFAULT_alarm_LastBackupFailed           , "If the newest backup that ended has status FAILED then send 'AlarmEventLastBackupFailed' (cloud, Barman, barman-cloud, own script: pgBackRest and WAL-G list complete backups only)." ));
		list.add(new CmSettingsHelper("WalMissingCount",              isAlarmSwitch, PROPKEY_alarm_WalMissingCount            , Integer.class, conf.getIntProperty    (PROPKEY_alarm_WalMissingCount            , DEFAULT_alarm_WalMissingCount            ), DEFAULT_alarm_WalMissingCount            , "If 'WalMissingCount' (WAL files missing in the archive) is greater than ## then send 'AlarmEventPgWalMissing'. Only when your own script checks the WAL archive (sample: pg_backup_status.sh -a archivedir)." ));
		list.add(new CmSettingsHelper("CheckFailedCount",             isAlarmSwitch, PROPKEY_alarm_CheckFailedCount           , Integer.class, conf.getIntProperty    (PROPKEY_alarm_CheckFailedCount           , DEFAULT_alarm_CheckFailedCount           ), DEFAULT_alarm_CheckFailedCount           , "If the backup status could not be read (script missing, no permission, timeout, SSH down, API error) more than ## times in a row then send 'AlarmEventBackupCheckFailed'. Only for a command you have configured, or when the check has worked since the collector started." ));
		list.add(new CmSettingsHelper("BackupsDisabled",              isAlarmSwitch, PROPKEY_alarm_BackupsDisabled            , Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_BackupsDisabled            , DEFAULT_alarm_BackupsDisabled            ), DEFAULT_alarm_BackupsDisabled            , "If automated backups are turned off for the cloud instance then send 'AlarmEventAutoBackupDisabled'." ));

		return list;
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addTable (CM_NAME, HTML_DESC);
			mtd.addColumn(CM_NAME, "instance"                , "<html>The cloud instance <code>project:instance</code>, the pgBackRest stanza, the Barman server, the WAL-G storage, or the name from your own script</html>");
			mtd.addColumn(CM_NAME, "provider"                , "<html>Where the backups are read: GCP (cloud API), PGBACKREST, BARMAN, BARMAN_CLOUD, WALG, USER_DEFINED (your own script)</html>");
			mtd.addColumn(CM_NAME, "access_status"           , "<html>Could the backups be read?<br><code>OK</code>, <code>NO_ACCESS</code> (cloud: grant <code>roles/cloudsql.viewer</code> to 'principal'; tool: a sudo rule), <code>NOT_FOUND</code>, <code>ERROR</code>, <code>NOT_SUPPORTED</code> (no tool found: see 'message')</html>");
			mtd.addColumn(CM_NAME, "ServerRole"              , "<html>PRIMARY (also a server without a standby), STANDBY, or UNKNOWN.<br>With <code>" + BackupCheck.PROPKEY_onRole + " = primary</code> (the default) a missing or old backup is not reported on a STANDBY</html>");
			mtd.addColumn(CM_NAME, "BackupsEnabled"          , "<html>1 = automated backups are ON, 0 = OFF</html>");
			mtd.addColumn(CM_NAME, "LastBackupTime"          , "<html>When the newest SUCCESSFUL backup ended</html>");
			mtd.addColumn(CM_NAME, "LastBackupAgeInHours"    , "<html>Hours since the newest SUCCESSFUL backup ended. -1 = none found in the days read</html>");
			mtd.addColumn(CM_NAME, "LastBackupType"          , "<html>Cloud: AUTOMATED or ON_DEMAND. Tools: full, diff, incr, delta</html>");
			mtd.addColumn(CM_NAME, "LastBackupDurationSec"   , "<html>How long the newest successful backup took, in seconds</html>");
			mtd.addColumn(CM_NAME, "LastFullBackupTime"      , "<html>When the newest SUCCESSFUL FULL backup ended</html>");
			mtd.addColumn(CM_NAME, "LastFullBackupAgeInHours", "<html>Hours since the newest SUCCESSFUL FULL backup ended. -1 = none found</html>");
			mtd.addColumn(CM_NAME, "LastFinishedStatus"      , "<html>Status of the newest backup that ended: SUCCESSFUL or FAILED</html>");
			mtd.addColumn(CM_NAME, "LastFinishedTime"        , "<html>When the newest backup that ended, ended</html>");
			mtd.addColumn(CM_NAME, "LastFinishedError"       , "<html>The error message, if the newest backup that ended FAILED</html>");
			mtd.addColumn(CM_NAME, "CheckFailedCount"        , "<html>How many times in a row the backup status could not be read ('message' says why). 0 = the last check worked.<br>Not counted for a source that was only found (not configured) and has not worked since the collector started: it is not set up yet</html>");
			mtd.addColumn(CM_NAME, "FailedLast24h"           , "<html>Number of FAILED backups in the last 24 hours</html>");
			mtd.addColumn(CM_NAME, "WalMissingCount"         , "<html>WAL files missing in the archive since the newest base backup started: a restore can't get past the first one. 'problems' says which.<br>NULL = not checked: only your own script can check it (sample: <code>pg_backup_status.sh -a archivedir</code>)</html>");
			mtd.addColumn(CM_NAME, "PitrEnabled"             , "<html>1 = point in time recovery is ON (transaction logs are kept)</html>");
			mtd.addColumn(CM_NAME, "BackupStartTimeUtc"      , "<html>Start of the automated backup window (HH:MM, UTC)</html>");
			mtd.addColumn(CM_NAME, "RetainedBackups"         , "<html>How many automated backups are kept</html>");
			mtd.addColumn(CM_NAME, "RunsRead"                , "<html>Number of backups read (cloud: the last few days; tool: all in its retention)</html>");
			mtd.addColumn(CM_NAME, "principal"               , "<html>The GCP account DbxTune reads the backups as (from the credentials file, blank if not known)</html>");
			mtd.addColumn(CM_NAME, "message"                 , "<html>Why the backups (or the backup configuration) could not be read</html>");
			mtd.addColumn(CM_NAME, "problems"                , "<html>What the backup tool itself reports: pgBackRest stanza/repository status, 'barman check' items that are not OK</html>");
			mtd.addColumn(CM_NAME, "command"                 , "<html>The backup tool command that was run on the DB host (through the Host Monitor)</html>");
		}
		catch (NameNotFoundException e)
		{
			_logger.warn("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e);
		}
	}
}

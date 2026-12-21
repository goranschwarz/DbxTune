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
package com.dbxtune.cm.cloud;

import java.lang.invoke.MethodHandles;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

import javax.naming.NameNotFoundException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.ICounterController;
import com.dbxtune.IGuiController;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmDescriptionProviderBase;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.AlarmEventCloudBackupDisabled;
import com.dbxtune.alarm.events.AlarmEventCloudBackupOld;
import com.dbxtune.alarm.events.AlarmEventLastBackupFailed;
import com.dbxtune.cloud.CloudBackupHistory;
import com.dbxtune.cloud.CloudBackupHistory.BackupRun;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CmSettingsHelper.RegExpInputValidator;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.hostmon.HostMonitorConnectionCloud;
import com.dbxtune.pcs.CloudBackupHistoryExtractor;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;

/**
 * Backups of a managed cloud database instance (GCP Cloud SQL), read from the cloud provider's API: one row for the instance.
 * <p>
 * Used by PostgresTune, MySqlTune and SqlServerTune. Only active when the collector monitors a cloud instance
 * (the Host Monitor connection is a {@link HostMonitorConnectionCloud}).
 * <p>
 * The SQL only gives the row shape (it returns no rows), the row is added in {@link #localCalculation(CounterSample)}
 * (as the cloud mode of the Postgres CmErrorLog does).
 * <p>
 * Alarms, with the same logic as LastDbBackupAgeInHours in the SQL Server CmDatabases:
 * <ul>
 *   <li>LastBackupAgeInHours - the newest successful backup is older than ## hours (ON by default, 26 hours: the cloud takes a backup every day)</li>
 *   <li>LastBackupFailed     - the newest backup that ended, FAILED</li>
 *   <li>BackupsDisabled      - automated backups are turned off</li>
 * </ul>
 * A missing IAM permission is NOT an alarm (it would be raised every refresh until somebody grants the role): it is in 'access_status' and the DSR.
 */
public class CmCloudBackups
extends CountersModel
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmCloudBackups.class.getSimpleName();
	public static final String   SHORT_NAME       = "Cloud Backups";
	public static final String   HTML_DESC        =
		"<html>" +
		"Backups of the managed cloud database instance (GCP Cloud SQL), read from the cloud provider's API.<br>" +
		"Managed cloud databases keep no backup catalog in the database, so this is where the backups are seen.<br>" +
		"<br>" +
		"Only active when the collector monitors a cloud instance.<br>" +
		"Needs the IAM role <code>roles/cloudsql.viewer</code> (permission <code>cloudsql.backupRuns.list</code>) for the collector's GCP account.<br>" +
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
	public static final int      DEFAULT_POSTPONE_TIME          = 900; // 15 minutes: one Cloud SQL Admin API call per refresh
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

		return new CmCloudBackups(counterController, guiController);
	}

	public CmCloudBackups(ICounterController counterController, IGuiController guiController)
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

	/** Not a cloud instance (no cloud Host Monitor connection): nothing to read */
	@Override
	public boolean isRefreshable()
	{
		if (CloudBackupHistoryExtractor.getCloudConnection(getCounterController()) == null)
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
			+ "    ,cast(NULL as int          ) AS " + q + "BackupsEnabled" + q + " \n"
			+ "    ,cast(NULL as " + ts + "   ) AS " + q + "LastBackupTime" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "LastBackupAgeInHours" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "LastBackupType" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "LastBackupDurationSec" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "LastFinishedStatus" + q + " \n"
			+ "    ,cast(NULL as " + ts + "   ) AS " + q + "LastFinishedTime" + q + " \n"
			+ "    ,cast(NULL as varchar(1000)) AS " + q + "LastFinishedError" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "FailedLast24h" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "PitrEnabled" + q + " \n"
			+ "    ,cast(NULL as varchar(20)  ) AS " + q + "BackupStartTimeUtc" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "RetainedBackups" + q + " \n"
			+ "    ,cast(NULL as int          ) AS " + q + "RunsRead" + q + " \n"
			+ "    ,cast(NULL as varchar(255) ) AS " + q + "principal" + q + " \n"
			+ "    ,cast(NULL as varchar(1000)) AS " + q + "message" + q + " \n"
			+ from
			+ "WHERE 1 = 2 \n";
	}

	/** Last history read: also used by the alarm descriptions */
	private CloudBackupHistory _lastHistory;

	@Override
	public void localCalculation(CounterSample newSample)
	{
		HostMonitorConnectionCloud cloudConn = CloudBackupHistoryExtractor.getCloudConnection(getCounterController());
		if (cloudConn == null)
			return;

		// Read enough days to see a backup older than the alarm threshold
		int thresholdHours = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_alarm_LastBackupAgeInHours, DEFAULT_alarm_LastBackupAgeInHours);
		int sinceDays      = Math.max(2, Math.min(35, thresholdHours / 24 + 2));

		CloudBackupHistory hist = cloudConn.fetchBackupHistory(sinceDays, 3);
		_lastHistory = hist;

		BackupRun lastOk  = hist.getLastSuccessful();
		BackupRun lastFin = hist.getLastFinished();

		List<Object> row = new ArrayList<>();
		row.add(hist.getInstanceDisplayName());                                            // instance
		row.add(hist.getProvider() == null ? null : hist.getProvider().getCode());         // provider
		row.add(hist.getAccessStatus().name());                                            // access_status
		row.add(toInt(hist.getBackupsEnabled()));                                          // BackupsEnabled
		row.add(lastOk == null ? null : lastOk.getTime());                                 // LastBackupTime
		row.add(hist.isOk() ? hist.getLastSuccessfulAgeInHours() : null);                  // LastBackupAgeInHours
		row.add(lastOk == null ? null : lastOk.getType());                                 // LastBackupType
		row.add(lastOk == null || lastOk.getDurationSec() < 0 ? null : (int) lastOk.getDurationSec()); // LastBackupDurationSec
		row.add(lastFin == null ? null : lastFin.getStatus());                             // LastFinishedStatus
		row.add(lastFin == null ? null : lastFin.getTime());                               // LastFinishedTime
		row.add(lastFin == null ? null : cut(lastFin.getErrorMessage(), 1000));            // LastFinishedError
		row.add(hist.isOk() ? hist.getFailedCount(24) : null);                             // FailedLast24h
		row.add(toInt(hist.getPitrEnabled()));                                             // PitrEnabled
		row.add(hist.getBackupStartTime());                                                // BackupStartTimeUtc
		row.add(hist.getRetainedBackups());                                                // RetainedBackups
		row.add(hist.getRuns().size());                                                    // RunsRead
		row.add(hist.getPrincipal());                                                      // principal
		row.add(cut(StringUtil.hasValue(hist.getMessage()) ? hist.getMessage() : hist.getConfigMessage(), 1000)); // message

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
			// No access (or an API error): we do not know anything about the backups, so no alarms
			// The access problem is logged and shown in the Daily Summary Report
			if ( ! CloudBackupHistory.AccessStatus.OK.name().equals(getAbsString(r, "access_status")) )
				continue;

			String  instance       = getAbsString(r, "instance");
			Double  backupsEnabled = getAbsValueAsDouble(r, "BackupsEnabled");
			boolean isDisabled     = backupsEnabled != null && backupsEnabled.intValue() == 0;

			//-------------------------------------------------------
			// BackupsDisabled
			//-------------------------------------------------------
			if (isDisabled && isSystemAlarmsForColumnEnabledAndInTimeRange("BackupsDisabled"))
			{
				boolean enabled = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_alarm_BackupsDisabled, DEFAULT_alarm_BackupsDisabled);
				if (enabled)
				{
					AlarmEvent ae = new AlarmEventCloudBackupDisabled(this, instance);
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), null)
					{
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							setRowAsExtendedDescription(cm, alarmEvent, getRowPk());
							if (AlarmPhase.CANCEL.equals(phase))
								alarmEvent.setCancelDescription("Instance '" + instance + "': automated backups are enabled again.");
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
			if ( ! isDisabled && isSystemAlarmsForColumnEnabledAndInTimeRange("LastBackupAgeInHours"))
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

						AlarmEvent ae = new AlarmEventCloudBackupOld(this, threshold, instance, lastBackupTime, val.intValue());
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
										alarmEvent.setCancelDescription(getAlarmCancelText("Instance '" + instance + "': the last successful backup", toAlarmCancelValue(ageNow) + " hours old (" + toAlarmCancelValue(timeNow) + ")", " hours"));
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
			// LastBackupFailed: the newest backup that ended, failed
			//-------------------------------------------------------
			if (isSystemAlarmsForColumnEnabledAndInTimeRange("LastBackupFailed"))
			{
				boolean enabled = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_alarm_LastBackupFailed, DEFAULT_alarm_LastBackupFailed);
				if (enabled && "FAILED".equalsIgnoreCase(getAbsString(r, "LastFinishedStatus")))
				{
					AlarmEvent ae = new AlarmEventLastBackupFailed(this, instance, "Cloud", 0);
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
		}
	}

	/** Set the CM row as the alarm's extended description. Returns the row id, or -1 if the row is gone */
	private static int setRowAsExtendedDescription(CountersModel cm, AlarmEvent alarmEvent, String rowPk)
	{
		int rowId = cm.getAbsRowIdForPkValue(rowPk);
		if (rowId != -1)
			alarmEvent.setExtendedDescription(cm.toTextTableString(DATA_ABS, rowId), cm.toHtmlTableString(DATA_ABS, rowId, true, false, false));
		return rowId;
	}

	public static final String  PROPKEY_alarm_LastBackupAgeInHours        = CM_NAME + ".alarm.system.if.LastBackupAgeInHours.gt";
	public static final int     DEFAULT_alarm_LastBackupAgeInHours        = 26; // the cloud takes one backup a day (+2 hours slack for the backup window)
	public static final String  PROPKEY_alarm_LastBackupAgeInHoursForSrv  = CM_NAME + ".alarm.system.if.LastBackupAgeInHours.for.srv";
	public static final String  DEFAULT_alarm_LastBackupAgeInHoursForSrv  = "";
	public static final String  PROPKEY_alarm_LastBackupAgeInHoursSkipSrv = CM_NAME + ".alarm.system.if.LastBackupAgeInHours.skip.srv";
	public static final String  DEFAULT_alarm_LastBackupAgeInHoursSkipSrv = "";

	public static final String  PROPKEY_alarm_LastBackupFailed            = CM_NAME + ".alarm.system.if.LastBackupFailed";
	public static final boolean DEFAULT_alarm_LastBackupFailed            = true;

	public static final String  PROPKEY_alarm_BackupsDisabled             = CM_NAME + ".alarm.system.if.BackupsDisabled";
	public static final boolean DEFAULT_alarm_BackupsDisabled             = true;

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		CmSettingsHelper.Type isAlarmSwitch = CmSettingsHelper.Type.IS_ALARM_SWITCH;
		List<CmSettingsHelper> list = new ArrayList<>();

		list.add(new CmSettingsHelper("LastBackupAgeInHours",         isAlarmSwitch, PROPKEY_alarm_LastBackupAgeInHours       , Integer.class, conf.getIntProperty    (PROPKEY_alarm_LastBackupAgeInHours       , DEFAULT_alarm_LastBackupAgeInHours       ), DEFAULT_alarm_LastBackupAgeInHours       , "If 'LastBackupAgeInHours' (the newest successful cloud backup) is greater than ## then send 'AlarmEventCloudBackupOld'. Also when no successful backup is found." ));
		list.add(new CmSettingsHelper("LastBackupAgeInHours ForSrv",                 PROPKEY_alarm_LastBackupAgeInHoursForSrv , String .class, conf.getProperty       (PROPKEY_alarm_LastBackupAgeInHoursForSrv , DEFAULT_alarm_LastBackupAgeInHoursForSrv ), DEFAULT_alarm_LastBackupAgeInHoursForSrv , "If 'LastBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.", new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastBackupAgeInHours SkipSrv",                PROPKEY_alarm_LastBackupAgeInHoursSkipSrv, String .class, conf.getProperty       (PROPKEY_alarm_LastBackupAgeInHoursSkipSrv, DEFAULT_alarm_LastBackupAgeInHoursSkipSrv), DEFAULT_alarm_LastBackupAgeInHoursSkipSrv, "If 'LastBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated",                     new RegExpInputValidator()));
		list.add(new CmSettingsHelper("LastBackupFailed",             isAlarmSwitch, PROPKEY_alarm_LastBackupFailed           , Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_LastBackupFailed           , DEFAULT_alarm_LastBackupFailed           ), DEFAULT_alarm_LastBackupFailed           , "If the newest cloud backup that ended has status FAILED then send 'AlarmEventLastBackupFailed'." ));
		list.add(new CmSettingsHelper("BackupsDisabled",              isAlarmSwitch, PROPKEY_alarm_BackupsDisabled            , Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_BackupsDisabled            , DEFAULT_alarm_BackupsDisabled            ), DEFAULT_alarm_BackupsDisabled            , "If automated backups are turned off for the cloud instance then send 'AlarmEventCloudBackupDisabled'." ));

		return list;
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addTable (CM_NAME, HTML_DESC);
			mtd.addColumn(CM_NAME, "instance"             , "<html>The cloud instance: <code>project:instance</code></html>");
			mtd.addColumn(CM_NAME, "provider"             , "<html>Cloud provider: GCP (AWS, AZURE later)</html>");
			mtd.addColumn(CM_NAME, "access_status"        , "<html>Could the backups be read?<br><code>OK</code>, <code>NO_ACCESS</code> (grant <code>roles/cloudsql.viewer</code> to 'principal'), <code>NOT_FOUND</code>, <code>ERROR</code>, <code>NOT_SUPPORTED</code></html>");
			mtd.addColumn(CM_NAME, "BackupsEnabled"       , "<html>1 = automated backups are ON, 0 = OFF</html>");
			mtd.addColumn(CM_NAME, "LastBackupTime"       , "<html>When the newest SUCCESSFUL backup ended</html>");
			mtd.addColumn(CM_NAME, "LastBackupAgeInHours" , "<html>Hours since the newest SUCCESSFUL backup ended. -1 = none found in the days read</html>");
			mtd.addColumn(CM_NAME, "LastBackupType"       , "<html>AUTOMATED or ON_DEMAND</html>");
			mtd.addColumn(CM_NAME, "LastBackupDurationSec", "<html>How long the newest successful backup took, in seconds</html>");
			mtd.addColumn(CM_NAME, "LastFinishedStatus"   , "<html>Status of the newest backup that ended: SUCCESSFUL or FAILED</html>");
			mtd.addColumn(CM_NAME, "LastFinishedTime"     , "<html>When the newest backup that ended, ended</html>");
			mtd.addColumn(CM_NAME, "LastFinishedError"    , "<html>The error message, if the newest backup that ended FAILED</html>");
			mtd.addColumn(CM_NAME, "FailedLast24h"        , "<html>Number of FAILED backups in the last 24 hours</html>");
			mtd.addColumn(CM_NAME, "PitrEnabled"          , "<html>1 = point in time recovery is ON (transaction logs are kept)</html>");
			mtd.addColumn(CM_NAME, "BackupStartTimeUtc"   , "<html>Start of the automated backup window (HH:MM, UTC)</html>");
			mtd.addColumn(CM_NAME, "RetainedBackups"      , "<html>How many automated backups are kept</html>");
			mtd.addColumn(CM_NAME, "RunsRead"             , "<html>Number of backups read from the API (the last few days)</html>");
			mtd.addColumn(CM_NAME, "principal"            , "<html>The GCP account DbxTune reads the backups as (from the credentials file, blank if not known)</html>");
			mtd.addColumn(CM_NAME, "message"              , "<html>Why the backups (or the backup configuration) could not be read</html>");
		}
		catch (NameNotFoundException e)
		{
			_logger.warn("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e);
		}
	}
}

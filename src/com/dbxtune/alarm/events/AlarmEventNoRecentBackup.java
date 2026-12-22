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
package com.dbxtune.alarm.events;

import com.dbxtune.Version;
import com.dbxtune.cm.CountersModel;

/**
 * A managed cloud database instance (GCP Cloud SQL, ...) has no successful backup newer than the threshold.
 * Raised by CmBackupStatus (same logic as AlarmEventOldBackup in CmDatabases, but for the backups the cloud provider takes).
 */
public class AlarmEventNoRecentBackup
extends AlarmEvent 
{
	private static final long serialVersionUID = 1L;

	/**
	 * No successful backup in the last ## hours (from a cloud API or a backup tool, see CmBackupStatus)
	 *
	 * @param cm                The CM
	 * @param thresholdInHours  Threshold
	 * @param instance          Cloud instance 'project:instance', pgBackRest stanza, Barman server, WAL-G storage
	 * @param source            Where the backups were read: GCP, PGBACKREST, BARMAN, BARMAN_CLOUD, WALG
	 * @param backupKind        "" = any backup, "full" = full backups only (a separate alarm: it is part of extraInfo)
	 * @param lastBackupTime    When the last successful backup ended (null if none)
	 * @param ageInHours        Hours since the last successful backup ended, -1 = none found
	 */
	public AlarmEventNoRecentBackup(CountersModel cm, Number thresholdInHours, String instance, String source, String backupKind, String lastBackupTime, int ageInHours)
	{
		super(
				Version.getAppName(), // serviceType
				cm.getServerName(),   // serviceName
				cm.getName(),         // serviceInfo
				instance + (backupKind == null || backupKind.isEmpty() ? "" : " (" + backupKind + ")"), // extraInfo
				AlarmEvent.Category.OTHER,
				AlarmEvent.Severity.WARNING, 
				AlarmEvent.ServiceState.UP, 
				"Old or No " + (backupKind == null || backupKind.isEmpty() ? "" : backupKind.toUpperCase() + " ") + "Backup found for '" + cm.getServerName() + "', instance='" + instance + "', source=" + source 
						+ ", Backup Age in Hours '" + ageInHours + "'" 
						+ (ageInHours == -1 ? " (-1 means: no successful backup was found)" : "") 
						+ ", lastBackupTime='" + lastBackupTime + "'. (thresholdInHours=" + thresholdInHours + ")",
				thresholdInHours);

		// A backup is taken once a day (or week): allow the alarm to last until a new backup is seen
		setFullDurationAdjustmentInSec( thresholdInHours == null ? 0 : thresholdInHours.intValue() * 60 );

		// Set: Time To Live if postpone is enabled
		setTimeToLive(cm);

		setData(instance);
	}
}

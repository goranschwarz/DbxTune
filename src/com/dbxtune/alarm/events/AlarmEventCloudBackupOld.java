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
 * Raised by CmCloudBackups (same logic as AlarmEventOldBackup in CmDatabases, but for the backups the cloud provider takes).
 */
public class AlarmEventCloudBackupOld
extends AlarmEvent 
{
	private static final long serialVersionUID = 1L;

	/**
	 * @param cm                The CM
	 * @param thresholdInHours  Threshold
	 * @param instance          Cloud instance, for example 'project:instance'
	 * @param lastBackupTime    When the last successful backup ended (null if none)
	 * @param ageInHours        Hours since the last successful backup ended, -1 = none found in the history read
	 */
	public AlarmEventCloudBackupOld(CountersModel cm, Number thresholdInHours, String instance, String lastBackupTime, int ageInHours)
	{
		super(
				Version.getAppName(), // serviceType
				cm.getServerName(),   // serviceName
				cm.getName(),         // serviceInfo
				instance,             // extraInfo
				AlarmEvent.Category.OTHER,
				AlarmEvent.Severity.WARNING, 
				AlarmEvent.ServiceState.UP, 
				"Old or No Cloud Backup found for '" + cm.getServerName() + "', instance='" + instance + "', Backup Age in Hours '" + ageInHours + "'" 
						+ (ageInHours == -1 ? " (-1 means: no successful backup in the history read)" : "") 
						+ ", lastBackupTime='" + lastBackupTime + "'. (thresholdInHours=" + thresholdInHours + ")",
				thresholdInHours);

		// Backups are taken once a day: allow the alarm to last until a new backup is seen
		setFullDurationAdjustmentInSec( thresholdInHours == null ? 0 : thresholdInHours.intValue() * 60 );

		// Set: Time To Live if postpone is enabled
		setTimeToLive(cm);

		setData(instance);
	}
}

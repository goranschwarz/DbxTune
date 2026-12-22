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
 * The backup status could not be read several times in a row (script missing, no permission, timeout, SSH down, API error ...).
 * Nothing is known about the backups while this goes on. Raised by CmBackupStatus.
 */
public class AlarmEventBackupCheckFailed
extends AlarmEvent 
{
	private static final long serialVersionUID = 1L;

	/**
	 * @param cm           The CM
	 * @param threshold    Threshold
	 * @param instance     Name of the backup source
	 * @param provider     Cloud provider, backup tool or USER_DEFINED
	 * @param failedCount  Number of failed checks in a row
	 * @param status       BackupCatalog.AccessStatus
	 * @param message      Why it failed
	 */
	public AlarmEventBackupCheckFailed(CountersModel cm, int threshold, String instance, String provider, int failedCount, String status, String message)
	{
		super(
				Version.getAppName(), // serviceType
				cm.getServerName(),   // serviceName
				cm.getName(),         // serviceInfo
				instance,             // extraInfo
				AlarmEvent.Category.RPO,
				AlarmEvent.Severity.WARNING, 
				AlarmEvent.ServiceState.UP, 
				"The backup check has failed " + failedCount + " times in a row for Server '" + cm.getServerName() + "', instance='" + instance + "', provider='" + provider + "', so old, failed or missing backups are not seen. " + status + ": " + message + " (threshold=" + threshold + ")",
				threshold
				);

		// Set: Time To Live if postpone is enabled
		setTimeToLive(cm);

		// Set the raw data carrier
		setData("failedCount=" + failedCount + ", status=" + status);
	}
}

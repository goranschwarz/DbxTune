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
package com.dbxtune.alarm.events.postgres;

import com.dbxtune.Version;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.cm.CountersModel;

public class AlarmEventPgWalMissing
extends AlarmEvent 
{
	private static final long serialVersionUID = 1L;

	/**
	 * WAL files are missing in the WAL archive: a point in time restore stops at the first one (see CmBackupStatus)
	 *
	 * @param cm            The CM
	 * @param threshold     Threshold
	 * @param instance      Name from the backup status script
	 * @param missingCount  Number of missing files
	 * @param problems      What is missing
	 */
	public AlarmEventPgWalMissing(CountersModel cm, int threshold, String instance, int missingCount, String problems)
	{
		super(
				Version.getAppName(), // serviceType
				cm.getServerName(),   // serviceName
				cm.getName(),         // serviceInfo
				instance,             // extraInfo
				AlarmEvent.Category.RPO,
				AlarmEvent.Severity.WARNING, 
				AlarmEvent.ServiceState.UP, 
				"WAL files are missing in the archive of Server '" + cm.getServerName() + "', instance='" + instance + "', missing=" + missingCount + ". " + problems + " (threshold=" + threshold + ")",
				threshold
				);

		// Set: Time To Live if postpone is enabled
		setTimeToLive(cm);

		// Set the raw data carrier
		setData("missing=" + missingCount);
	}
}

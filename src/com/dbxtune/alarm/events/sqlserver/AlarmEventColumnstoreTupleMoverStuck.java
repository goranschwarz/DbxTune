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
package com.dbxtune.alarm.events.sqlserver;

import com.dbxtune.Version;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.cm.CountersModel;

public class AlarmEventColumnstoreTupleMoverStuck
extends AlarmEvent
{
	private static final long serialVersionUID = 1L;

	/**
	 * Alarm when a Columnstore index has CLOSED rowgroups that have waited too long for the tuple mover.
	 * <p>
	 * The tuple mover normally compresses a closed rowgroup within about 5 minutes. Until then the rows are read in row mode (slow).
	 *
	 * @param cm
	 * @param dbname
	 * @param schemaName
	 * @param tableName
	 * @param indexName
	 * @param closedRg              Number of CLOSED rowgroups (column 'ClosedRg')
	 * @param oldestClosedRgMinutes Age of the oldest CLOSED rowgroup (column 'OldestClosedRgMinutes')
	 * @param deltaStoreRows        Rows not compressed yet (column 'DeltaStoreRows')
	 * @param threshold             Threshold for 'oldestClosedRgMinutes'
	 */
	public AlarmEventColumnstoreTupleMoverStuck(CountersModel cm, String dbname, String schemaName, String tableName, String indexName, long closedRg, long oldestClosedRgMinutes, long deltaStoreRows, int threshold)
	{
		super(
				Version.getAppName(), // serviceType
				cm.getServerName(),   // serviceName
				cm.getName(),         // serviceInfo
				dbname + "." + schemaName + "." + tableName + "." + indexName, // extraInfo
				AlarmEvent.Category.OTHER,
				AlarmEvent.Severity.WARNING,
				AlarmEvent.ServiceState.UP,
				"At server '" + cm.getServerName() + "', the Columnstore index '" + indexName + "' on '" + dbname + "." + schemaName + "." + tableName + "'"
						+ " has " + closedRg + " CLOSED rowgroup(s) that the tuple mover has not compressed, the oldest has waited " + oldestClosedRgMinutes + " minutes"
						+ " (DeltaStoreRows=" + deltaStoreRows + ", threshold=" + threshold + " minutes)."
						+ " Rows in closed rowgroups are read in row mode (slow)."
						+ " What to do: check if the background tuple mover is disabled (trace flag 634) or blocked."
						+ " Manual fix: ALTER INDEX [" + indexName + "] ON [" + dbname + "].[" + schemaName + "].[" + tableName + "] REORGANIZE",
				threshold
				);

		// Set: Time To Live if postpone is enabled
		setTimeToLive(cm);

		// Set the raw data carrier
		setData("dbname='" + dbname + "', schemaName='" + schemaName + "', tableName='" + tableName + "', indexName='" + indexName + "', ClosedRg=" + closedRg + ", OldestClosedRgMinutes=" + oldestClosedRgMinutes + ", DeltaStoreRows=" + deltaStoreRows);
	}
}

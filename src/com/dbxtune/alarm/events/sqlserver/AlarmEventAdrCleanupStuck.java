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

public class AlarmEventAdrCleanupStuck
extends AlarmEvent
{
	private static final long serialVersionUID = 1L;

	/**
	 * Alarm when ADR (Accelerated Database Recovery) cleanup of the Persistent Version Store (PVS) has been held back for a long time.
	 * <p>
	 * The PVS is stored in the data files of the database, so if cleanup is held back the PVS grows until the database is full.
	 *
	 * @param cm
	 * @param dbname
	 * @param lagInMin      For how many minutes PVS cleanup has been held back (column 'PvsCleanupLagInMin')
	 * @param pvsSizeInMb   Size of the PVS (column 'PvsSizeInMb')
	 * @param cleanupWait   What holds back cleanup (column 'PvsCleanupWait')
	 * @param threshold     Threshold for 'lagInMin'
	 */
	public AlarmEventAdrCleanupStuck(CountersModel cm, String dbname, int lagInMin, double pvsSizeInMb, String cleanupWait, int threshold)
	{
		super(
				Version.getAppName(), // serviceType
				cm.getServerName(),   // serviceName
				cm.getName(),         // serviceInfo
				dbname, // extraInfo
				AlarmEvent.Category.SPACE,
				AlarmEvent.Severity.WARNING,
				AlarmEvent.ServiceState.UP,
				"At server '" + cm.getServerName() + "', ADR Persistent Version Store (PVS) cleanup for database '" + dbname + "' has been held back for " + lagInMin + " minutes"
						+ " (PvsSizeInMb=" + pvsSizeInMb + ", PvsCleanupWait='" + cleanupWait + "', threshold=" + threshold + " minutes)."
						+ " The PVS is stored in the data files of the database, it grows until cleanup can continue."
						+ getWhatToDo(cleanupWait, dbname),
				threshold
				);

		// Set: Time To Live if postpone is enabled
		setTimeToLive(cm);

		// Set the raw data carrier
		setData("dbname='" + dbname + "', PvsCleanupLagInMin=" + lagInMin + ", PvsSizeInMb=" + pvsSizeInMb + ", PvsCleanupWait='" + cleanupWait + "'");
	}

	/** A short "what to do" text for the different 'PvsCleanupWait' values */
	private static String getWhatToDo(String cleanupWait, String dbname)
	{
		String manualCleanup = " Manual cleanup: EXEC sys.sp_persistent_version_cleanup '" + dbname + "'";

		if (cleanupWait == null)                          return manualCleanup;
		if (cleanupWait.startsWith("ACTIVE_TRANSACTION")) return " What to do: end the transaction (commit, rollback or kill the spid)." + manualCleanup;
		if (cleanupWait.startsWith("ACTIVE_SNAPSHOT"))    return " What to do: end the SNAPSHOT isolation transaction (commit, rollback or kill the spid), it can be in ANY database and holds back PVS cleanup in all ADR databases." + manualCleanup;
		if (cleanupWait.startsWith("AG_SECONDARY"))       return " What to do: look for long running queries on the readable secondary replicas, they hold back cleanup on the primary." + manualCleanup;
		if (cleanupWait.startsWith("CLEANER_RUNNING"))    return " Note: the PVS cleaner has been running for a long time (SQL Server 2022+: consider the server option 'ADR cleaner thread count')." + manualCleanup;
		if (cleanupWait.startsWith("CLEANER_NOT_YET_RUN"))return " Note: the PVS cleaner has not run since SQL Server started." + manualCleanup;
		if (cleanupWait.startsWith("NOTHING"))            return " Note: the PVS cleaner has not finished for a long time (nothing seems to block it)." + manualCleanup;
		return manualCleanup;
	}
}

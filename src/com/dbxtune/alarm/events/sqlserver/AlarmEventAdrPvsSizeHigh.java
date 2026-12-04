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

public class AlarmEventAdrPvsSizeHigh
extends AlarmEvent
{
	private static final long serialVersionUID = 1L;

	/**
	 * Alarm when the ADR (Accelerated Database Recovery) Persistent Version Store (PVS) is big.
	 * <p>
	 * The threshold is a percent of the used data space, kept between a minimum and a maximum MB value,
	 * so it works both for small and very big (TB) databases.
	 *
	 * @param cm
	 * @param dbname
	 * @param pvsSizeInMb     Size of the PVS (column 'PvsSizeInMb')
	 * @param usedDataInMb    Used data space (column 'DataSizeUsedInMb')
	 * @param thresholdInMb   The effective threshold in MB (after min/max)
	 * @param thresholdDesc   Which limit decided the threshold, for example "30% of used data", "min" or "max cap; 30% would be 1536000 MB"
	 * @param cleanupWait     What holds back cleanup (column 'PvsCleanupWait')
	 */
	public AlarmEventAdrPvsSizeHigh(CountersModel cm, String dbname, double pvsSizeInMb, double usedDataInMb, double thresholdInMb, String thresholdDesc, String cleanupWait)
	{
		super(
				Version.getAppName(), // serviceType
				cm.getServerName(),   // serviceName
				cm.getName(),         // serviceInfo
				dbname, // extraInfo
				AlarmEvent.Category.SPACE,
				AlarmEvent.Severity.WARNING,
				AlarmEvent.ServiceState.UP,
				"At server '" + cm.getServerName() + "', the ADR Persistent Version Store (PVS) for database '" + dbname + "' is big."
						+ " PvsSizeInMb=" + pvsSizeInMb + " > " + thresholdInMb + " MB (" + thresholdDesc + "), DataSizeUsedInMb=" + usedDataInMb + ", PvsCleanupWait='" + cleanupWait + "'."
						+ " The PVS is stored in the data files of the database. If 'PvsCleanupWait' is not NOTHING, end what holds back cleanup."
						+ " Manual cleanup: EXEC sys.sp_persistent_version_cleanup '" + dbname + "'",
				thresholdInMb
				);

		// Set: Time To Live if postpone is enabled
		setTimeToLive(cm);

		// Set the raw data carrier
		setData("dbname='" + dbname + "', PvsSizeInMb=" + pvsSizeInMb + ", DataSizeUsedInMb=" + usedDataInMb + ", thresholdInMb=" + thresholdInMb + ", PvsCleanupWait='" + cleanupWait + "'");
	}
}

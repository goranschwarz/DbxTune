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
package com.dbxtune.hostmon;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import com.dbxtune.cloud.CloudMetricsSnapshot;
import com.dbxtune.utils.Configuration;

/**
 * Cloud implementation of {@link MonitorUpTime} (populates <code>CmOsUptime</code> from {@link CloudMetricsSnapshot}).
 * <p>
 * Computes continuous-time exponentially damped 1-minute, 5-minute, and 15-minute load averages from
 * <code>database/cpu/usage_time</code> (active CPU core-seconds per second).
 */
public class MonitorUpTimeCloud
extends MonitorUpTime
{
	private long   _lastLoadUpdateMs = 0L;
	private double _load1m           = 0.0;
	private double _load5m           = 0.0;
	private double _load15m          = 0.0;

	public MonitorUpTimeCloud()
	{
		this(-1, null);
	}

	public MonitorUpTimeCloud(int utilVersion, String utilExtraInfo)
	{
		super(utilVersion, utilExtraInfo);
	}

	@Override
	public String getModuleName()
	{
		return "MonitorUpTimeCloud";
	}

	@Override
	public String getCommand()
	{
		return "Uptime: DBMS start time (CmSummary); Cloud API: database/cpu/usage_time, database/network/connections";
	}

	@Override
	public HostMonitorMetaData createMetaData(int utilVersion, Configuration utilExtraInfo)
	{
		HostMonitorMetaData md = new HostMonitorMetaData();
		md.setTableName(getModuleName());

		md.addStrColumn ("sampleTime",           1, 1, true, 10,    "Approximately when this record was sampled");
		md.addIntColumn ("daysUp",               2, 2, true,        "Instance has been up for this amount of days + the hoursUp column");
		md.addStrColumn ("hoursUp",              3, 3, true, 10,    "Instance has been up for (daysUp) + this HH:MM description");
		md.addIntColumn ("users",                4, 4, true,        "Active network connections to the Cloud SQL instance");

		md.addStatColumn("loadAverage_1Min",     5, 5, true, 8, 2,  "Effective active CPU core usage (1 min exponentially damped average)");
		md.addStatColumn("loadAverage_5Min",     6, 6, true, 8, 2,  "Effective active CPU core usage (5 min exponentially damped average)");
		md.addStatColumn("loadAverage_15Min",    7, 7, true, 8, 2,  "Effective active CPU core usage (15 min exponentially damped average)");

		md.addIntColumn ("nproc",                8, 0, true,        "Reserved vCPUs on the Cloud SQL instance");
		md.addStatColumn("adjLoadAverage_1Min",  9, 0, true, 8, 2,  "Adjusted load average (1 min) divided by reserved vCPUs");
		md.addStatColumn("adjLoadAverage_5Min", 10, 0, true, 8, 2,  "Adjusted load average (5 min) divided by reserved vCPUs");
		md.addStatColumn("adjLoadAverage_15Min",11, 0, true, 8, 2,  "Adjusted load average (15 min) divided by reserved vCPUs");

		md.setOsCommandStreaming(false);
		return md;
	}

	@Override
	public OsTable executeAndParse()
	{
		try
		{
			HostMonitorConnection conn = getConnection();
			if (!(conn instanceof HostMonitorConnectionCloud))
				return null;

			HostMonitorConnectionCloud cloudConn = (HostMonitorConnectionCloud) conn;
			CloudMetricsSnapshot snap = cloudConn.getMetricsSnapshot();
			if (snap == null)
				return null;

			HostMonitorMetaData md = getMetaData();
			OsTable table = new OsTable(md);

			String timeStr = new SimpleDateFormat("HH:mm:ss").format(snap.getMetricTimestamp() != null ? snap.getMetricTimestamp() : new Date());
			long uptimeSec = snap.getUptimeSeconds();
			int  daysUp    = (int) (uptimeSec / 86400L);
			long remSec    = uptimeSec % 86400L;
			int  hours     = (int) (remSec / 3600L);
			int  mins      = (int) ((remSec % 3600L) / 60L);
			String hoursUp = String.format(Locale.US, "%02d:%02d", hours, mins);

			int cores = snap.getCpuReservedCores();
			double activeCores = snap.getCpuUsageTimeSecPerS();
			if (activeCores <= 0.0 && cores > 0 && snap.getCpuUtilizationPct() > 0.0)
			{
				activeCores = (snap.getCpuUtilizationPct() / 100.0) * cores;
			}

			long sampleMs = snap.getFetchTimeMs() > 0L ? snap.getFetchTimeMs() : System.currentTimeMillis();
			updateDampedLoadAverages(sampleMs, activeCores, cores);

			String load1Str  = String.format(Locale.US, "%.2f", _load1m);
			String load5Str  = String.format(Locale.US, "%.2f", _load5m);
			String load15Str = String.format(Locale.US, "%.2f", _load15m);

			String[] vals = new String[] {
				timeStr,
				Integer.toString(daysUp),
				hoursUp,
				Integer.toString(snap.getActiveConnections()),
				load1Str,
				load5Str,
				load15Str
			};

			OsTableRow row = new OsTableRow(md, vals);
			table.addRow(row);

			return table;
		}
		catch (Exception ex)
		{
			addException(ex);
			return null;
		}
	}

	private synchronized void updateDampedLoadAverages(long nowMs, double activeCores, int cores)
	{
		if (_lastLoadUpdateMs <= 0L)
		{
			_load1m = activeCores;
			// Cap initial 5m/15m seed at 1.0x vCPUs so a brief CPU spike right at collector startup
			// does not immediately trip 5m/15m sustained load average alarms before 5m/15m have elapsed
			double maxInitialSeed = cores > 0 ? Math.min(activeCores, (double) cores) : activeCores;
			_load5m  = maxInitialSeed;
			_load15m = maxInitialSeed;
			_lastLoadUpdateMs = nowMs;
			return;
		}

		long elapsedMs = nowMs - _lastLoadUpdateMs;
		if (elapsedMs <= 0L)
			return;

		double dtSec = Math.min(900.0, elapsedMs / 1000.0);
		double f1    = Math.exp(-dtSec / 60.0);
		double f5    = Math.exp(-dtSec / 300.0);
		double f15   = Math.exp(-dtSec / 900.0);

		_load1m  = _load1m  * f1  + activeCores * (1.0 - f1);
		_load5m  = _load5m  * f5  + activeCores * (1.0 - f5);
		_load15m = _load15m * f15 + activeCores * (1.0 - f15);
		_lastLoadUpdateMs = nowMs;
	}
}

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

import com.dbxtune.cloud.CloudMetricsSnapshot;
import com.dbxtune.utils.Configuration;

/**
 * Cloud implementation of {@link MonitorVmstat} (populates <code>CmOsVmstat</code> from {@link CloudMetricsSnapshot}).
 * <p>
 * Enables OS Swapping / SwapThrashing alarms and Daily Summary Report <code>CmOsVmstat_SwapInOut</code> charts on Cloud SQL.
 */
public class MonitorVmstatCloud
extends MonitorVmstat
{
	public MonitorVmstatCloud()
	{
		this(-1, null);
	}

	public MonitorVmstatCloud(int utilVersion, String utilExtraInfo)
	{
		super(utilVersion, utilExtraInfo);
	}

	@Override
	public String getModuleName()
	{
		return "MonitorVmstatCloud";
	}

	@Override
	public String getCommand()
	{
		return "Cloud API: database/swap/bytes_used, pages_swapped_in_count, pages_swapped_out_count, memory/*, disk/*_bytes_count, cpu/*";
	}

	@Override
	public HostMonitorMetaData createMetaData(int utilVersion, Configuration utilExtraInfo)
	{
		HostMonitorMetaData md = new HostMonitorMetaData();
		md.setTableName(getModuleName());

		md.addDatetimeColumn("sampleTime", 1,  0, true, "Approximately when this record was sampled");

		md.addIntColumn("procs_r",      2,  1, true, "Effective active CPU core usage (rounded from database/cpu/usage_time)");
		md.addIntColumn("procs_b",      3,  2, true, "Processes in uninterruptible sleep (0 - not exposed by Cloud SQL)");

		md.addIntColumn("memory_swpd",  4,  3, true, "Swap memory used in KB (from database/swap/bytes_used)");
		md.addIntColumn("memory_free",  5,  4, true, "Free memory in KB (from database/memory/quota - total_usage)");
		md.addIntColumn("memory_buff",  6,  5, true, "Buffer memory in KB (0 on Cloud SQL)");
		md.addIntColumn("memory_cache", 7,  6, true, "OS page cache memory in KB (from database/memory/components[Cache])");

		md.addIntColumn("swap_si",      8,  7, true, "Memory swapped in from disk in KB/s (pages_swapped_in_count/s * 4 KB; the values are pages, although the metric unit says By)");
		md.addIntColumn("swap_so",      9,  8, true, "Memory swapped out to disk in KB/s (pages_swapped_out_count/s * 4 KB; the values are pages, although the metric unit says By)");

		md.addIntColumn("io_bi",       10,  9, true, "Kilobytes read from disk per second (from database/disk/read_bytes_count)");
		md.addIntColumn("io_bo",       11, 10, true, "Kilobytes written to disk per second (from database/disk/write_bytes_count)");

		md.addIntColumn("system_in",   12, 11, true, "Interrupts per second (0 - not exposed by Cloud SQL)");
		md.addIntColumn("system_cs",   13, 12, true, "Context switches per second (0 - not exposed by Cloud SQL)");

		md.addIntColumn("cpu_us",      14, 13, true, "CPU utilization % (from database/cpu/utilization)");
		md.addIntColumn("cpu_sy",      15, 14, true, "System CPU % (0 - included in cpu_us on Cloud SQL)");
		md.addIntColumn("cpu_id",      16, 15, true, "Idle CPU % (100 - cpu_us)");
		md.addIntColumn("cpu_wa",      17, 16, true, "I/O wait CPU % (0 - not exposed by Cloud SQL)");
		md.addIntColumn("cpu_st",      18, 17, true, "Stolen CPU % (0 - not exposed by Cloud SQL)");

		md.setPercentCol("cpu_us", "cpu_sy", "cpu_id", "cpu_wa", "cpu_st");
		md.setStatusCol("sampleTime", HostMonitorMetaData.STATUS_COL_SAMPLE_TIME);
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

			int procsR   = (int) Math.round(snap.getCpuUsageTimeSecPerS());
			int memSwpd  = (int) Math.min(Integer.MAX_VALUE, snap.getSwapUsedBytes()    / 1024L);
			int memFree  = (int) Math.min(Integer.MAX_VALUE, snap.getMemoryFreeBytes()  / 1024L);
			int memCache = (int) Math.min(Integer.MAX_VALUE, snap.getMemoryCacheBytes() / 1024L);

			// Linux vmstat reports swap_si / swap_so in KB/s (4 KB per page on x86_64)
			int swapSi   = (int) Math.round(snap.getSwapPagesInPerSec()  * 4.0);
			int swapSo   = (int) Math.round(snap.getSwapPagesOutPerSec() * 4.0);

			int ioBi     = (int) Math.round(snap.getDiskReadBytesPerSec()  / 1024.0);
			int ioBo     = (int) Math.round(snap.getDiskWriteBytesPerSec() / 1024.0);

			int cpuUs    = (int) Math.round(Math.min(100.0, snap.getCpuUtilizationPct())); // can be above 100% (more than the reserved CPU)
			int cpuId    = Math.max(0, 100 - cpuUs);

			String[] vals = new String[] {
				Integer.toString(procsR),
				"0",
				Integer.toString(memSwpd),
				Integer.toString(memFree),
				"0",
				Integer.toString(memCache),
				Integer.toString(swapSi),
				Integer.toString(swapSo),
				Integer.toString(ioBi),
				Integer.toString(ioBo),
				"0",
				"0",
				Integer.toString(cpuUs),
				"0",
				Integer.toString(cpuId),
				"0",
				"0"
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
}

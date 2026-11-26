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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

import com.dbxtune.cloud.CloudMetricsSnapshot;
import com.dbxtune.utils.Configuration;

/**
 * Cloud implementation of {@link MonitorIo} (populates <code>CmOsIostat</code> from {@link CloudMetricsSnapshot}).
 */
public class MonitorIoCloud
extends MonitorIo
{
	public MonitorIoCloud()
	{
		this(-1, null);
	}

	public MonitorIoCloud(int utilVersion, String utilExtraInfo)
	{
		super(utilVersion, utilExtraInfo);
	}

	@Override
	public String getModuleName()
	{
		return "MonitorIoCloud";
	}

	@Override
	public String getCommand()
	{
		return "Cloud API: database/disk/read_ops_count, write_ops_count, read_bytes_count, write_bytes_count, provisioning/iops, provisioning/throughput";
	}

	@Override
	public HostMonitorMetaData createMetaData(int utilVersion, Configuration utilExtraInfo)
	{
		HostMonitorMetaData md = new HostMonitorMetaData();
		md.setTableName(getModuleName());

		md.addStrColumn ("device",            1,  1, false, 30,    "Disk device name (cloudsql-disk)");
		md.addIntColumn ("samples",           2,  0, true,         "Number of 'sub' sample entries for this device");
		md.addDecColumn ("totalIoPerSec",     3,  0, true, 10, 2,  "Total number of I/Os per second (readsPerSec + writesPerSec)");
		md.addDecColumn ("readPct",           4,  0, true, 10, 1,  "Percent of Reads from total I/Os (readsPerSec / totalIoPerSec * 100)");
		md.addDecColumn ("writePct",          5,  0, true, 10, 1,  "Percent of Writes from total I/Os (writesPerSec / totalIoPerSec * 100)");
		md.addDecColumn ("rrqmPerSec",        6,  2, true, 10, 2,  "Read requests merged per second (0.0 on Cloud)");
		md.addDecColumn ("wrqmPerSec",        7,  3, true, 10, 2,  "Write requests merged per second (0.0 on Cloud)");
		md.addDecColumn ("readsPerSec",       8,  4, true, 10, 2,  "Read IOPS (operations per second, from database/disk/read_ops_count)");
		md.addDecColumn ("writesPerSec",      9,  5, true, 10, 2,  "Write IOPS (operations per second, from database/disk/write_ops_count)");
		md.addDecColumn ("kbReadPerSec",     10,  6, true, 10, 2,  "Kilobytes read from disk per second (from database/disk/read_bytes_count)");
		md.addDecColumn ("kbWritePerSec",    11,  7, true, 10, 2,  "Kilobytes written to disk per second (from database/disk/write_bytes_count)");
		md.addDecColumn ("avgReadKbPerIo",   12,  0, true, 10, 1,  "Average Read KB Per IO (kbReadPerSec / readsPerSec)");
		md.addDecColumn ("avgWriteKbPerIo",  13,  0, true, 10, 1,  "Average Write KB Per IO (kbWritePerSec / writesPerSec)");
		md.addDecColumn ("avgrq-sz",         14,  8, true, 10, 2,  "Average size (in 512-byte sectors) of I/O requests");
		md.addDecColumn ("avgqu-sz",         15,  9, true, 10, 2,  "Average queue length (0.0 - not exposed by Cloud SQL)");
		md.addDecColumn ("await",            16, 10, true, 10, 2,  "Average wait time in ms (0.0 - not exposed by Cloud SQL; see CmPgIo / CmPgDatabase)");
		md.addDecColumn ("r_await",          17, 11, true, 10, 2,  "Average read wait time in ms (0.0 - not exposed by Cloud SQL; see CmPgIo / CmPgDatabase)");
		md.addDecColumn ("w_await",          18, 12, true, 10, 2,  "Average write wait time in ms (0.0 - not exposed by Cloud SQL; see CmPgIo / CmPgDatabase)");
		md.addDecColumn ("svctm",            19, 13, true, 10, 2,  "Average service time in ms (0.0 - not exposed by Cloud SQL)");
		md.addDecColumn ("utilPct",          20, 14, true,  5, 2,  "Disk Quota Utilization % (max of IOPS and Throughput vs provisioned Cloud Quota)");
		md.addStrColumn ("deviceDescription",21,  0, true, 255,    "Cloud Disk Quota details (Provisioned IOPS, Throughput, and Data Cache)");

		md.setStatusCol("samples", HostMonitorMetaData.STATUS_COL_SUB_SAMPLE);
		md.setPercentCol("readPct", "writePct", "utilPct");
		md.setPkCol("device");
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

			double rOps   = snap.getDiskReadOpsPerSec();
			double wOps   = snap.getDiskWriteOpsPerSec();
			double rBytes = snap.getDiskReadBytesPerSec();
			double wBytes = snap.getDiskWriteBytesPerSec();
			double rKb    = rBytes / 1024.0;
			double wKb    = wBytes / 1024.0;

			double totOps   = rOps + wOps;
			double totBytes = rBytes + wBytes;
			double totKb    = rKb + wKb;

			double readPct    = totOps > 0.0 ? (rOps / totOps) * 100.0 : 0.0;
			double writePct   = totOps > 0.0 ? (wOps / totOps) * 100.0 : 0.0;
			double avgReadKb  = rOps   > 0.0 ? (rKb  / rOps)           : 0.0;
			double avgWriteKb = wOps   > 0.0 ? (wKb  / wOps)           : 0.0;

			// avgrq-sz is in 512-byte sectors (1 KB = 2 sectors)
			double avgrqSz = totOps > 0.0 ? (totKb * 2.0) / totOps : 0.0;

			// Calculate utilPct as highest utilization against provisioned Cloud SQL IOPS / Throughput quotas
			double quotaUtilPct = 0.0;
			if (snap.getDiskProvisionedIops() > 0)
			{
				quotaUtilPct = Math.max(quotaUtilPct, (totOps / snap.getDiskProvisionedIops()) * 100.0);
			}
			else
			{
				if (snap.getDiskReadOpsQuota() > 0)
					quotaUtilPct = Math.max(quotaUtilPct, (rOps / snap.getDiskReadOpsQuota()) * 100.0);
				if (snap.getDiskWriteOpsQuota() > 0)
					quotaUtilPct = Math.max(quotaUtilPct, (wOps / snap.getDiskWriteOpsQuota()) * 100.0);
			}

			if (snap.getDiskProvisionedThroughputBytes() > 0)
			{
				quotaUtilPct = Math.max(quotaUtilPct, (totBytes / snap.getDiskProvisionedThroughputBytes()) * 100.0);
			}
			else
			{
				if (snap.getDiskReadBytesQuota() > 0)
					quotaUtilPct = Math.max(quotaUtilPct, (rBytes / snap.getDiskReadBytesQuota()) * 100.0);
				if (snap.getDiskWriteBytesQuota() > 0)
					quotaUtilPct = Math.max(quotaUtilPct, (wBytes / snap.getDiskWriteBytesQuota()) * 100.0);
			}
			quotaUtilPct = Math.min(100.0, quotaUtilPct);

			String[] vals = new String[] {
				"cloudsql-disk",
				"0.00",
				"0.00",
				String.format(Locale.US, "%.2f", rOps),
				String.format(Locale.US, "%.2f", wOps),
				String.format(Locale.US, "%.2f", rKb),
				String.format(Locale.US, "%.2f", wKb),
				String.format(Locale.US, "%.2f", avgrqSz),
				"0.00",
				"0.00",
				"0.00",
				"0.00",
				"0.00",
				String.format(Locale.US, "%.2f", quotaUtilPct)
			};

			OsTableRow row = new OsTableRow(md, vals);
			row.setValue( 2, Integer.valueOf(1)); // samples = 1
			row.setValue( 3, BigDecimal.valueOf(totOps)   .setScale(2, RoundingMode.HALF_EVEN));
			row.setValue( 4, BigDecimal.valueOf(readPct)  .setScale(1, RoundingMode.HALF_EVEN));
			row.setValue( 5, BigDecimal.valueOf(writePct) .setScale(1, RoundingMode.HALF_EVEN));
			row.setValue(12, BigDecimal.valueOf(avgReadKb).setScale(1, RoundingMode.HALF_EVEN));
			row.setValue(13, BigDecimal.valueOf(avgWriteKb).setScale(1, RoundingMode.HALF_EVEN));

			StringBuilder desc = new StringBuilder("Cloud SQL Disk");
			if (snap.getDiskProvisionedIops() > 0 || snap.getDiskProvisionedThroughputBytes() > 0)
			{
				desc.append(" [Provisioned=");
				if (snap.getDiskProvisionedIops() > 0)
					desc.append(snap.getDiskProvisionedIops()).append(" IOPS");
				if (snap.getDiskProvisionedThroughputBytes() > 0)
				{
					if (snap.getDiskProvisionedIops() > 0)
						desc.append(", ");
					desc.append(String.format(Locale.US, "%.0f MB/s", snap.getDiskProvisionedThroughputBytes() / (1024.0 * 1024.0)));
				}
				desc.append("]");
			}
			else if (snap.getDiskReadOpsQuota() > 0 || snap.getDiskWriteOpsQuota() > 0)
			{
				desc.append(" [ReadQuota=").append(snap.getDiskReadOpsQuota()).append(" IOPS");
				if (snap.getDiskReadBytesQuota() > 0)
					desc.append(" / ").append(String.format(Locale.US, "%.0f MB/s", snap.getDiskReadBytesQuota() / (1024.0 * 1024.0)));
				desc.append(", WriteQuota=").append(snap.getDiskWriteOpsQuota()).append(" IOPS");
				if (snap.getDiskWriteBytesQuota() > 0)
					desc.append(" / ").append(String.format(Locale.US, "%.0f MB/s", snap.getDiskWriteBytesQuota() / (1024.0 * 1024.0)));
				desc.append("]");
			}
			if (snap.getDataCacheQuotaBytes() > 0)
			{
				desc.append(String.format(Locale.US, " [DataCache=%.1f/%.1f GB]",
						snap.getDataCacheBytesUsed()  / (1024.0 * 1024.0 * 1024.0),
						snap.getDataCacheQuotaBytes() / (1024.0 * 1024.0 * 1024.0)));
			}
			row.setValue(21, desc.toString());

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

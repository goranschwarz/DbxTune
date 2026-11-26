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
package com.dbxtune.cloud;

import java.sql.Timestamp;

/**
 * Normalized snapshot of Cloud SQL / RDS / Azure DB infrastructure metrics for a single poll window.
 * <p>
 * Populated by a single batched refresh in the cloud client and consumed by:
 * <ul>
 *   <li><code>MonitorMpstatCloud</code>      (CPU utilization, active core-seconds/s &amp; reserved cores)</li>
 *   <li><code>MonitorVmstatCloud</code>      (Swap pages in/out, swap used, memory, disk KB/s, CPU)</li>
 *   <li><code>MonitorIoCloud</code>          (Disk read/write IOPS &amp; throughput vs provisioned quota)</li>
 *   <li><code>MonitorMeminfoCloud</code>     (Memory quota, usage, cache, free, swap, Enterprise Plus data cache)</li>
 *   <li><code>MonitorDiskSpaceCloud</code>   (Storage quota, total used, data, WAL, tmp, log breakdown)</li>
 *   <li><code>MonitorNwInfoCloud</code>      (Network received/transmitted bytes &amp; active connections)</li>
 *   <li><code>MonitorUpTimeCloud</code>      (Instance uptime &amp; 1m/5m/15m load averages)</li>
 *   <li><code>HostMonOsInfoConfigText</code> (Recording Information header in Daily Summary Report)</li>
 * </ul>
 */
public class CloudMetricsSnapshot
{
	private long      _fetchTimeMs                   = System.currentTimeMillis();
	private Timestamp _metricTimestamp               = new Timestamp(_fetchTimeMs);

	// Instance Metadata (from metric resource/metric labels or SQL Admin metadata)
	private String    _providerName                  = "Google Cloud SQL";
	private String    _projectId                     = "";
	private String    _region                        = "";
	private String    _instanceId                    = "";
	private String    _databaseVersion               = "";
	private String    _instanceTier                  = "";
	private String    _instanceState                 = "RUNNABLE";
	private boolean   _instanceUp                    = true;
	private Boolean   _availableForFailover          = null;
	private double    _replicaLagSec                 = -1.0;
	private double    _networkLagSec                 = -1.0;

	// CPU metrics
	private double    _cpuUtilizationPct             = 0.0;  // 0.0 - 100.0
	private int       _cpuReservedCores              = 0;    // vCPUs
	private double    _cpuUsageTimeSecPerS           = 0.0;  // core-seconds per second

	// Memory & Swap metrics (in Bytes, plus raw component % before quota resolution)
	private long      _memoryQuotaBytes              = 0L;
	private long      _memoryTotalUsageBytes         = 0L;   // usage + cache
	private long      _memoryUsageBytes              = 0L;   // active resident memory (excl. OS page cache)
	private long      _memoryCacheBytes              = 0L;   // OS page cache
	private long      _memoryFreeBytes               = 0L;   // quota - total_usage
	private double    _memoryUtilizationPct          = 0.0;  // 0.0 - 100.0
	private double    _memoryCompUsagePct            = -1.0; // deferred % from database/memory/components
	private double    _memoryCompCachePct            = -1.0;
	private double    _memoryCompFreePct             = -1.0;

	private long      _swapUsedBytes                 = 0L;   // database/swap/bytes_used
	private long      _swapFreeBytes                 = 0L;
	private double    _swapPagesInPerSec             = 0.0;  // database/swap/pages_swapped_in_count
	private double    _swapPagesOutPerSec            = 0.0;  // database/swap/pages_swapped_out_count

	// Enterprise Plus NVMe Data Cache (database/data_cache/*)
	private long      _dataCacheQuotaBytes           = 0L;
	private long      _dataCacheBytesUsed            = 0L;

	// Disk I/O metrics (Rates per second and Provisioned Quotas)
	private double    _diskReadOpsPerSec             = 0.0;
	private double    _diskWriteOpsPerSec            = 0.0;
	private double    _diskReadBytesPerSec           = 0.0;
	private double    _diskWriteBytesPerSec          = 0.0;
	private long      _diskProvisionedIops           = 0L;   // database/disk/provisioning/iops (combined pool)
	private long      _diskProvisionedThroughputBytes= 0L;   // database/disk/provisioning/throughput (combined pool)
	private long      _diskReadOpsQuota              = 0L;
	private long      _diskWriteOpsQuota             = 0L;
	private long      _diskReadBytesQuota            = 0L;
	private long      _diskWriteBytesQuota           = 0L;

	// Disk Space metrics (in Bytes)
	private long      _diskQuotaBytes                = 0L;
	private long      _diskBytesUsed                 = 0L;
	private double    _diskUtilizationPct            = 0.0;  // 0.0 - 100.0
	private long      _diskDataBytes                 = 0L;
	private long      _diskBinlogBytes               = 0L;   // WAL / binlog
	private long      _diskTmpBytes                  = 0L;
	private long      _diskLogBytes                  = 0L;   // slow_log / general_log
	private long      _diskOtherBytes                = 0L;

	// Network metrics
	private long      _netRxBytesTotal               = 0L;   // Cumulative counter or synthesized monotonic counter from rate
	private long      _netTxBytesTotal               = 0L;
	private double    _netRxBytesPerSec              = 0.0;
	private double    _netTxBytesPerSec              = 0.0;
	private int       _activeConnections             = 0;

	// Uptime
	private long      _uptimeSeconds                 = 0L;

	public long      getFetchTimeMs()                                { return _fetchTimeMs; }
	public void      setFetchTimeMs(long fetchTimeMs)                { _fetchTimeMs = fetchTimeMs; }

	public Timestamp getMetricTimestamp()                            { return _metricTimestamp; }
	public void      setMetricTimestamp(Timestamp ts)                { _metricTimestamp = ts != null ? ts : new Timestamp(System.currentTimeMillis()); }

	public String    getProviderName()                               { return _providerName; }
	public void      setProviderName(String providerName)            { _providerName = providerName != null ? providerName : ""; }

	public String    getProjectId()                                  { return _projectId; }
	public void      setProjectId(String projectId)                  { _projectId = projectId != null ? projectId : ""; }

	public String    getRegion()                                     { return _region; }
	public void      setRegion(String region)                        { _region = region != null ? region : ""; }

	public String    getInstanceId()                                 { return _instanceId; }
	public void      setInstanceId(String instanceId)                { _instanceId = instanceId != null ? instanceId : ""; }

	public String    getDatabaseVersion()                            { return _databaseVersion; }
	public void      setDatabaseVersion(String version)              { _databaseVersion = version != null ? version : ""; }

	public String    getInstanceTier()                               { return _instanceTier; }
	public void      setInstanceTier(String tier)                    { _instanceTier = tier != null ? tier : ""; }

	public String    getInstanceState()                              { return _instanceState; }
	public void      setInstanceState(String state)                  { _instanceState = state != null ? state : ""; }

	public boolean   isInstanceUp()                                  { return _instanceUp; }
	public void      setInstanceUp(boolean up)                       { _instanceUp = up; }

	public Boolean   getAvailableForFailover()                       { return _availableForFailover; }
	public void      setAvailableForFailover(Boolean avail)          { _availableForFailover = avail; }

	public double    getReplicaLagSec()                              { return _replicaLagSec; }
	public void      setReplicaLagSec(double sec)                    { _replicaLagSec = sec; }

	public double    getNetworkLagSec()                              { return _networkLagSec; }
	public void      setNetworkLagSec(double sec)                    { _networkLagSec = sec; }

	public double    getCpuUtilizationPct()                          { return _cpuUtilizationPct; }
	public void      setCpuUtilizationPct(double pct)                { _cpuUtilizationPct = Math.max(0.0, Math.min(100.0, pct)); }

	public int       getCpuReservedCores()                           { return _cpuReservedCores; }
	public void      setCpuReservedCores(int cores)                  { _cpuReservedCores = Math.max(0, cores); }

	public double    getCpuUsageTimeSecPerS()                        { return _cpuUsageTimeSecPerS; }
	public void      setCpuUsageTimeSecPerS(double val)              { _cpuUsageTimeSecPerS = Math.max(0.0, val); }

	public long      getMemoryQuotaBytes()                           { return _memoryQuotaBytes; }
	public void      setMemoryQuotaBytes(long bytes)                 { _memoryQuotaBytes = Math.max(0L, bytes); }

	public long      getMemoryTotalUsageBytes()                      { return _memoryTotalUsageBytes; }
	public void      setMemoryTotalUsageBytes(long bytes)            { _memoryTotalUsageBytes = Math.max(0L, bytes); }

	public long      getMemoryUsageBytes()                           { return _memoryUsageBytes; }
	public void      setMemoryUsageBytes(long bytes)                 { _memoryUsageBytes = Math.max(0L, bytes); }

	public long      getMemoryCacheBytes()                           { return _memoryCacheBytes; }
	public void      setMemoryCacheBytes(long bytes)                 { _memoryCacheBytes = Math.max(0L, bytes); }

	public long      getMemoryFreeBytes()                            { return _memoryFreeBytes; }
	public void      setMemoryFreeBytes(long bytes)                  { _memoryFreeBytes = Math.max(0L, bytes); }

	public double    getMemoryUtilizationPct()                       { return _memoryUtilizationPct; }
	public void      setMemoryUtilizationPct(double pct)             { _memoryUtilizationPct = Math.max(0.0, Math.min(100.0, pct)); }

	public double    getMemoryCompUsagePct()                         { return _memoryCompUsagePct; }
	public void      setMemoryCompUsagePct(double pct)               { _memoryCompUsagePct = pct; }

	public double    getMemoryCompCachePct()                         { return _memoryCompCachePct; }
	public void      setMemoryCompCachePct(double pct)               { _memoryCompCachePct = pct; }

	public double    getMemoryCompFreePct()                          { return _memoryCompFreePct; }
	public void      setMemoryCompFreePct(double pct)                { _memoryCompFreePct = pct; }

	public long      getSwapUsedBytes()                              { return _swapUsedBytes; }
	public void      setSwapUsedBytes(long bytes)                    { _swapUsedBytes = Math.max(0L, bytes); }

	public long      getSwapFreeBytes()                              { return _swapFreeBytes; }
	public void      setSwapFreeBytes(long bytes)                    { _swapFreeBytes = Math.max(0L, bytes); }

	public double    getSwapPagesInPerSec()                          { return _swapPagesInPerSec; }
	public void      setSwapPagesInPerSec(double pagesPerSec)        { _swapPagesInPerSec = Math.max(0.0, pagesPerSec); }

	public double    getSwapPagesOutPerSec()                         { return _swapPagesOutPerSec; }
	public void      setSwapPagesOutPerSec(double pagesPerSec)       { _swapPagesOutPerSec = Math.max(0.0, pagesPerSec); }

	public long      getDataCacheQuotaBytes()                        { return _dataCacheQuotaBytes; }
	public void      setDataCacheQuotaBytes(long bytes)              { _dataCacheQuotaBytes = Math.max(0L, bytes); }

	public long      getDataCacheBytesUsed()                         { return _dataCacheBytesUsed; }
	public void      setDataCacheBytesUsed(long bytes)               { _dataCacheBytesUsed = Math.max(0L, bytes); }

	public double    getDiskReadOpsPerSec()                          { return _diskReadOpsPerSec; }
	public void      setDiskReadOpsPerSec(double ops)                { _diskReadOpsPerSec = Math.max(0.0, ops); }

	public double    getDiskWriteOpsPerSec()                         { return _diskWriteOpsPerSec; }
	public void      setDiskWriteOpsPerSec(double ops)               { _diskWriteOpsPerSec = Math.max(0.0, ops); }

	public double    getDiskReadBytesPerSec()                        { return _diskReadBytesPerSec; }
	public void      setDiskReadBytesPerSec(double bytes)            { _diskReadBytesPerSec = Math.max(0.0, bytes); }

	public double    getDiskWriteBytesPerSec()                       { return _diskWriteBytesPerSec; }
	public void      setDiskWriteBytesPerSec(double bytes)           { _diskWriteBytesPerSec = Math.max(0.0, bytes); }

	public long      getDiskProvisionedIops()                        { return _diskProvisionedIops; }
	public void      setDiskProvisionedIops(long iops)               { _diskProvisionedIops = Math.max(0L, iops); }

	public long      getDiskProvisionedThroughputBytes()             { return _diskProvisionedThroughputBytes; }
	public void      setDiskProvisionedThroughputBytes(long bytes)   { _diskProvisionedThroughputBytes = Math.max(0L, bytes); }

	public long      getDiskReadOpsQuota()                           { return _diskReadOpsQuota; }
	public void      setDiskReadOpsQuota(long quota)                 { _diskReadOpsQuota = Math.max(0L, quota); }

	public long      getDiskWriteOpsQuota()                          { return _diskWriteOpsQuota; }
	public void      setDiskWriteOpsQuota(long quota)                { _diskWriteOpsQuota = Math.max(0L, quota); }

	public long      getDiskReadBytesQuota()                         { return _diskReadBytesQuota; }
	public void      setDiskReadBytesQuota(long quota)               { _diskReadBytesQuota = Math.max(0L, quota); }

	public long      getDiskWriteBytesQuota()                        { return _diskWriteBytesQuota; }
	public void      setDiskWriteBytesQuota(long quota)              { _diskWriteBytesQuota = Math.max(0L, quota); }

	public long      getDiskQuotaBytes()                             { return _diskQuotaBytes; }
	public void      setDiskQuotaBytes(long bytes)                   { _diskQuotaBytes = Math.max(0L, bytes); }

	public long      getDiskBytesUsed()                              { return _diskBytesUsed; }
	public void      setDiskBytesUsed(long bytes)                    { _diskBytesUsed = Math.max(0L, bytes); }

	public double    getDiskUtilizationPct()                         { return _diskUtilizationPct; }
	public void      setDiskUtilizationPct(double pct)                { _diskUtilizationPct = Math.max(0.0, Math.min(100.0, pct)); }

	public long      getDiskDataBytes()                              { return _diskDataBytes; }
	public void      setDiskDataBytes(long bytes)                    { _diskDataBytes = Math.max(0L, bytes); }

	public long      getDiskBinlogBytes()                            { return _diskBinlogBytes; }
	public void      setDiskBinlogBytes(long bytes)                  { _diskBinlogBytes = Math.max(0L, bytes); }

	public long      getDiskTmpBytes()                               { return _diskTmpBytes; }
	public void      setDiskTmpBytes(long bytes)                     { _diskTmpBytes = Math.max(0L, bytes); }

	public long      getDiskLogBytes()                               { return _diskLogBytes; }
	public void      setDiskLogBytes(long bytes)                     { _diskLogBytes = Math.max(0L, bytes); }

	public long      getDiskOtherBytes()                             { return _diskOtherBytes; }
	public void      setDiskOtherBytes(long bytes)                   { _diskOtherBytes = Math.max(0L, bytes); }

	public long      getNetRxBytesTotal()                            { return _netRxBytesTotal; }
	public void      setNetRxBytesTotal(long bytes)                  { _netRxBytesTotal = Math.max(0L, bytes); }

	public long      getNetTxBytesTotal()                            { return _netTxBytesTotal; }
	public void      setNetTxBytesTotal(long bytes)                  { _netTxBytesTotal = Math.max(0L, bytes); }

	public double    getNetRxBytesPerSec()                           { return _netRxBytesPerSec; }
	public void      setNetRxBytesPerSec(double bytesPerSec)         { _netRxBytesPerSec = Math.max(0.0, bytesPerSec); }

	public double    getNetTxBytesPerSec()                           { return _netTxBytesPerSec; }
	public void      setNetTxBytesPerSec(double bytesPerSec)         { _netTxBytesPerSec = Math.max(0.0, bytesPerSec); }

	public int       getActiveConnections()                          { return _activeConnections; }
	public void      setActiveConnections(int conns)                 { _activeConnections = Math.max(0, conns); }

	public long      getUptimeSeconds()                              { return _uptimeSeconds; }
	public void      setUptimeSeconds(long sec)                      { _uptimeSeconds = Math.max(0L, sec); }

	/**
	 * Finalize derived fields after all raw metrics have been parsed (independent of metric arrival order).
	 */
	public void computeDerivedFields()
	{
		// 1. Resolve deferred percentage components from database/memory/components now that _memoryQuotaBytes is known
		if (_memoryQuotaBytes > 0)
		{
			if (_memoryCacheBytes <= 0 && _memoryCompCachePct >= 0.0)
				_memoryCacheBytes = Math.round((_memoryCompCachePct / 100.0) * _memoryQuotaBytes);
			if (_memoryUsageBytes <= 0 && _memoryCompUsagePct >= 0.0)
				_memoryUsageBytes = Math.round((_memoryCompUsagePct / 100.0) * _memoryQuotaBytes);
			if (_memoryFreeBytes <= 0 && _memoryCompFreePct >= 0.0)
				_memoryFreeBytes = Math.round((_memoryCompFreePct / 100.0) * _memoryQuotaBytes);
			if (_memoryTotalUsageBytes <= 0 && _memoryUtilizationPct > 0.0)
				_memoryTotalUsageBytes = Math.round((_memoryUtilizationPct / 100.0) * _memoryQuotaBytes);
		}

		if (_memoryTotalUsageBytes <= 0 && (_memoryUsageBytes > 0 || _memoryCacheBytes > 0))
		{
			_memoryTotalUsageBytes = _memoryUsageBytes + _memoryCacheBytes;
		}
		if (_memoryCacheBytes <= 0 && _memoryUsageBytes > 0 && _memoryTotalUsageBytes > _memoryUsageBytes)
		{
			_memoryCacheBytes = _memoryTotalUsageBytes - _memoryUsageBytes;
		}
		if (_memoryUsageBytes <= 0 && _memoryTotalUsageBytes > _memoryCacheBytes)
		{
			_memoryUsageBytes = _memoryTotalUsageBytes - _memoryCacheBytes;
		}
		if (_memoryFreeBytes <= 0 && _memoryQuotaBytes > _memoryTotalUsageBytes)
		{
			_memoryFreeBytes = _memoryQuotaBytes - _memoryTotalUsageBytes;
		}

		// 2. Disk Space derived fields
		if (_diskBytesUsed <= 0 && _diskUtilizationPct > 0.0 && _diskQuotaBytes > 0)
		{
			_diskBytesUsed = Math.round((_diskUtilizationPct / 100.0) * _diskQuotaBytes);
		}
		long nonOtherBreakdown = _diskDataBytes + _diskBinlogBytes + _diskTmpBytes + _diskLogBytes;
		long totalBreakdown    = nonOtherBreakdown + _diskOtherBytes;
		if (_diskBytesUsed <= 0 && totalBreakdown > 0)
		{
			_diskBytesUsed = totalBreakdown;
		}
		if (_diskOtherBytes <= 0 && nonOtherBreakdown > 0 && _diskBytesUsed > nonOtherBreakdown)
		{
			_diskOtherBytes = _diskBytesUsed - nonOtherBreakdown;
		}

		// 3. Disk Provisioned IOPS / Throughput fallbacks
		if (_diskProvisionedIops > 0)
		{
			if (_diskReadOpsQuota <= 0)  _diskReadOpsQuota  = _diskProvisionedIops;
			if (_diskWriteOpsQuota <= 0) _diskWriteOpsQuota = _diskProvisionedIops;
		}
		if (_diskProvisionedThroughputBytes > 0)
		{
			if (_diskReadBytesQuota <= 0)  _diskReadBytesQuota  = _diskProvisionedThroughputBytes;
			if (_diskWriteBytesQuota <= 0) _diskWriteBytesQuota = _diskProvisionedThroughputBytes;
		}

		// 4. CPU cross-derivation between utilization %, reserved_cores, and usage_time (core-seconds/s)
		if (_cpuReservedCores <= 0 && _cpuUtilizationPct > 0.5 && _cpuUsageTimeSecPerS > 0.0)
		{
			int estimated = (int) Math.round(_cpuUsageTimeSecPerS / (_cpuUtilizationPct / 100.0));
			if (estimated > 0)
				_cpuReservedCores = estimated;
		}
		if (_cpuUtilizationPct <= 0.0 && _cpuUsageTimeSecPerS > 0.0 && _cpuReservedCores > 0)
		{
			_cpuUtilizationPct = Math.min(100.0, (_cpuUsageTimeSecPerS / _cpuReservedCores) * 100.0);
		}
		if (_cpuUsageTimeSecPerS <= 0.0 && _cpuUtilizationPct > 0.0 && _cpuReservedCores > 0)
		{
			_cpuUsageTimeSecPerS = (_cpuUtilizationPct / 100.0) * _cpuReservedCores;
		}
	}
}

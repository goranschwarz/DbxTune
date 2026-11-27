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
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.dbxtune.hostmon.HostMonitorConnectionCloud;
import com.dbxtune.hostmon.MonitorDiskSpace;
import com.dbxtune.hostmon.MonitorDiskSpaceCloud;
import com.dbxtune.hostmon.MonitorIo;
import com.dbxtune.hostmon.MonitorIoCloud;
import com.dbxtune.hostmon.MonitorMeminfo;
import com.dbxtune.hostmon.MonitorMeminfoCloud;
import com.dbxtune.hostmon.MonitorMpstat;
import com.dbxtune.hostmon.MonitorMpstatCloud;
import com.dbxtune.hostmon.MonitorNwInfo;
import com.dbxtune.hostmon.MonitorNwInfoCloud;
import com.dbxtune.hostmon.MonitorUpTime;
import com.dbxtune.hostmon.MonitorUpTimeCloud;
import com.dbxtune.hostmon.MonitorVmstat;
import com.dbxtune.hostmon.MonitorVmstatCloud;
import com.dbxtune.hostmon.OsTable;
import com.dbxtune.utils.Configuration;

public class GcpCloudMonitoringTest
{
	private static void assertEquals(Object expected, Object actual)
	{
		if (!Objects.equals(expected, actual))
			throw new AssertionError("Expected <" + expected + "> but was <" + actual + ">");
	}

	private static void assertEquals(double expected, double actual, double delta)
	{
		if (Math.abs(expected - actual) > delta)
			throw new AssertionError("Expected <" + expected + "> (+/- " + delta + ") but was <" + actual + ">");
	}

	private static void assertTrue(boolean condition)
	{
		if (!condition)
			throw new AssertionError("Expected true but was false");
	}

	private static void assertFalse(boolean condition)
	{
		if (condition)
			throw new AssertionError("Expected false but was true");
	}

	private static void assertNotNull(Object obj)
	{
		if (obj == null)
			throw new AssertionError("Expected non-null object");
	}

	private static void assertNull(Object obj)
	{
		if (obj != null)
			throw new AssertionError("Expected null but was <" + obj + ">");
	}

	public void testCloudConfigShorthandParsing()
	{
		// 1. Explicit URI scheme: gcp://project:region:instance
		CloudConfig cfg1 = CloudConfig.fromShorthand("gcp://my-project:europe-north1:pg-prod-01", null, "/path/to/sa.json");
		assertNotNull(cfg1);
		assertEquals(CloudProvider.GCP, cfg1.getProvider());
		assertEquals("my-project", cfg1.getProjectId());
		assertEquals("europe-north1", cfg1.getRegion());
		assertEquals("pg-prod-01", cfg1.getInstanceId());
		assertEquals("my-project:pg-prod-01", cfg1.getGcpDatabaseId());
		assertEquals("/path/to/sa.json", cfg1.getCredentialsFile());
		assertTrue(cfg1.isValid());

		// 2. Three-part shorthand: project:region:instance (no username needed)
		CloudConfig cfg2 = CloudConfig.fromShorthand("my-project:us-central1:pg-instance", null, null);
		assertNotNull(cfg2);
		assertEquals(CloudProvider.GCP, cfg2.getProvider());
		assertEquals("my-project", cfg2.getProjectId());
		assertEquals("us-central1", cfg2.getRegion());
		assertEquals("pg-instance", cfg2.getInstanceId());
		assertTrue(cfg2.isValid());

		// 3. Two-part shorthand with sshUsername = "gcp": project:instance
		CloudConfig cfg3 = CloudConfig.fromShorthand("my-project:pg-instance", "gcp", null);
		assertNotNull(cfg3);
		assertEquals(CloudProvider.GCP, cfg3.getProvider());
		assertEquals("my-project", cfg3.getProjectId());
		assertEquals("", cfg3.getRegion());
		assertEquals("pg-instance", cfg3.getInstanceId());
		assertEquals("my-project:pg-instance", cfg3.getGcpDatabaseId());
		assertTrue(cfg3.isValid());

		// 4. Non-cloud SSH hostnames should return null
		assertNull(CloudConfig.fromShorthand("192.168.1.50", "postgres", null));
		assertNull(CloudConfig.fromShorthand("dbserver.example.com:2222", "root", null));
		assertNull(CloudConfig.fromShorthand("localhost", "gorans", null));
	}

	public void testCloudConfigFromConfiguration()
	{
		Configuration conf = new Configuration();
		conf.setProperty(CloudConfig.PROPKEY_provider, "gcp");
		conf.setProperty(CloudConfig.PROPKEY_project, "conf-proj");
		conf.setProperty(CloudConfig.PROPKEY_region, "europe-west1");
		conf.setProperty(CloudConfig.PROPKEY_instance, "conf-inst");
		conf.setProperty(CloudConfig.PROPKEY_credentialsFile, "/etc/gcp/key.json");
		conf.setProperty(CloudConfig.PROPKEY_cacheTtlSec, 45);

		CloudConfig cfg = CloudConfig.fromConfiguration(conf, null, null, null);
		assertNotNull(cfg);
		assertEquals(CloudProvider.GCP, cfg.getProvider());
		assertEquals("conf-proj", cfg.getProjectId());
		assertEquals("europe-west1", cfg.getRegion());
		assertEquals("conf-inst", cfg.getInstanceId());
		assertEquals("/etc/gcp/key.json", cfg.getCredentialsFile());
		assertEquals(45000L, cfg.getCacheTtlMs());
		assertTrue(cfg.isValid());
	}

	public void testGcpLoggingClientJsonParsing() throws Exception
	{
		String jsonResponse = "{\n"
			+ "  \"entries\": [\n"
			+ "    {\n"
			+ "      \"insertId\": \"e1\",\n"
			+ "      \"timestamp\": \"2026-11-18T14:20:00.123456Z\",\n"
			+ "      \"severity\": \"ERROR\",\n"
			+ "      \"textPayload\": \"2026-11-18 14:20:00.123 UTC [4321]: [1-1] db=mydb,user=pgadmin,app=psql,client=10.1.2.3 ERROR:  42P01: relation \\\"missing_table\\\" does not exist at character 15\\nSTATEMENT:  SELECT * FROM missing_table;\"\n"
			+ "    },\n"
			+ "    {\n"
			+ "      \"insertId\": \"e2\",\n"
			+ "      \"timestamp\": \"2026-11-18T14:20:05.500000Z\",\n"
			+ "      \"severity\": \"ERROR\",\n"
			+ "      \"textPayload\": \"2026-11-18 14:20:05.500 UTC [4322]: [1-1] db=mydb,user=appuser ERROR:  duplicate key value violates unique constraint \\\"users_pkey\\\"\"\n"
			+ "    },\n"
			+ "    {\n"
			+ "      \"insertId\": \"e3\",\n"
			+ "      \"timestamp\": \"2026-11-18T14:20:05.500100Z\",\n"
			+ "      \"severity\": \"INFO\",\n"
			+ "      \"textPayload\": \"2026-11-18 14:20:05.500 UTC [4322]: [2-1] db=mydb,user=appuser DETAIL:  Key (id)=(99) already exists.\"\n"
			+ "    },\n"
			+ "    {\n"
			+ "      \"insertId\": \"e4\",\n"
			+ "      \"timestamp\": \"2026-11-18T14:20:10.000000Z\",\n"
			+ "      \"severity\": \"LOG\",\n"
			+ "      \"textPayload\": \"2026-11-18 14:20:10.000 UTC [5555]: [1-1] db=mydb,user=appuser LOG:  duration: 254.120 ms  plan:\\nQuery Text: SELECT * FROM orders WHERE customer_id = $1\\nIndex Scan using idx_orders_cust on orders  (cost=0.42..8.44 rows=1 width=64)\"\n"
			+ "    }\n"
			+ "  ]\n"
			+ "}";

		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "test-proj", "europe-north1", "test-inst", "");
		GcpLoggingClient client = new GcpLoggingClient(cfg, null);

		List<CloudLogEntry> entries = client.parseEntriesListResponse(jsonResponse);
		// e2 and e3 should be merged because e3 is a DETAIL continuation for the same PID 4322
		assertEquals(3, entries.size());

		// Check Entry 1: explicit SQLSTATE 42P01 + inline STATEMENT
		CloudLogEntry row1 = entries.get(0);
		assertEquals("pgadmin", row1.getUserName());
		assertEquals("mydb", row1.getDatabaseName());
		assertEquals(Integer.valueOf(4321), row1.getProcessId());
		assertEquals("10.1.2.3", row1.getConnectionFrom());
		assertEquals("psql", row1.getApplicationName());
		assertEquals("ERROR", row1.getErrorSeverity());
		assertEquals("42P01", row1.getSqlStateCode());
		assertTrue(row1.getMessage().contains("relation \"missing_table\" does not exist"));
		assertEquals("SELECT * FROM missing_table;", row1.getQuery());

		// Check Entry 2: inferred SQLSTATE 23505 + merged DETAIL continuation
		CloudLogEntry row2 = entries.get(1);
		assertEquals("appuser", row2.getUserName());
		assertEquals("mydb", row2.getDatabaseName());
		assertEquals(Integer.valueOf(4322), row2.getProcessId());
		assertEquals("ERROR", row2.getErrorSeverity());
		assertEquals("23505", row2.getSqlStateCode());
		assertTrue(row2.getMessage().contains("duplicate key value violates unique constraint"));
		assertEquals("Key (id)=(99) already exists.", row2.getDetail());

		// Check Entry 3: auto_explain plan entry
		CloudLogEntry row3 = entries.get(2);
		assertEquals(Integer.valueOf(5555), row3.getProcessId());
		assertEquals("LOG", row3.getErrorSeverity());
		assertEquals("00000", row3.getSqlStateCode());
		assertTrue(row3.getMessage().startsWith("duration: 254.120 ms  plan:"));
		assertTrue(row3.getMessage().contains("Query Text: SELECT * FROM orders"));
	}

	public void testCloudHostMonitorsPopulateOsTables() throws Exception
	{
		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "test-proj", "europe-north1", "test-inst", "");
		cfg.setCacheTtlSec(1);

		long baseFetchMs = 1_700_000_000_000L;
		final CloudMetricsSnapshot snapshot = new CloudMetricsSnapshot();
		snapshot.setFetchTimeMs(baseFetchMs);
		snapshot.setMetricTimestamp(Timestamp.from(Instant.now()));
		snapshot.setInstanceState("RUNNABLE");
		snapshot.setUptimeSeconds(86400L * 5 + 3660L); // 5 days, 1 hour, 1 minute
		snapshot.setCpuReservedCores(4);
		snapshot.setCpuUtilizationPct(35.0);
		snapshot.setCpuUsageTimeSecPerS(1.4);

		snapshot.setMemoryQuotaBytes(16L * 1024 * 1024 * 1024); // 16 GB
		snapshot.setMemoryUsageBytes(10L * 1024 * 1024 * 1024); // 10 GB
		snapshot.setMemoryCacheBytes(2L * 1024 * 1024 * 1024);  // 2 GB
		snapshot.setSwapUsedBytes(512L * 1024 * 1024);          // 512 MB swap used
		snapshot.setSwapPagesInPerSec(5.0);                     // 5 pages/s = 20 KB/s
		snapshot.setSwapPagesOutPerSec(2.5);                    // 2.5 pages/s = 10 KB/s
		snapshot.setDataCacheQuotaBytes(100L * 1024 * 1024 * 1024); // 100 GB Enterprise Plus Data Cache
		snapshot.setDataCacheBytesUsed(80L * 1024 * 1024 * 1024);   // 80 GB used

		snapshot.setDiskQuotaBytes(100L * 1024 * 1024 * 1024); // 100 GB
		snapshot.setDiskBytesUsed(40L * 1024 * 1024 * 1024);   // 40 GB
		snapshot.setDiskReadOpsPerSec(120.0);
		snapshot.setDiskWriteOpsPerSec(80.0);
		snapshot.setDiskReadBytesPerSec(120.0 * 16384.0);
		snapshot.setDiskWriteBytesPerSec(80.0 * 16384.0);
		snapshot.setDiskProvisionedIops(4000L);
		snapshot.setDiskProvisionedThroughputBytes(200L * 1024 * 1024); // 200 MB/s

		snapshot.setNetRxBytesTotal(1024L * 500); // 500 KB
		snapshot.setNetTxBytesTotal(1024L * 300); // 300 KB
		snapshot.setActiveConnections(42);
		snapshot.computeDerivedFields();

		// Ensure no bogus 'other' disk breakdown is synthesized when bytes_used_by_data_type was not returned
		assertEquals(0L, snapshot.getDiskOtherBytes());

		HostMonitorConnectionCloud mockConn = new HostMonitorConnectionCloud(cfg)
		{
			@Override
			public void connect()
			{
				_connected = true;
			}

			@Override
			protected CloudMetricsSnapshot fetchMetricsFromProvider()
			{
				return snapshot;
			}

			@Override
			public List<CloudLogEntry> fetchNewLogEntries()
			{
				return Collections.emptyList();
			}

			@Override
			public String testCloudConnection()
			{
				return "OK";
			}
		};
		mockConn.connect();
		assertTrue(mockConn.isConnected());
		assertEquals("Cloud-GCP", mockConn.getOsName());

		// 1. MonitorMpstatCloud (includes reservedCores and cpuUsageSecPerS)
		MonitorMpstatCloud mpstat = new MonitorMpstatCloud();
		mpstat.setConnectedToVendor(MonitorMpstat.OsVendor.Cloud);
		mpstat.setConnection(mockConn);
		mpstat.setMetaData(mpstat.createMetaData());
		assertFalse(mpstat.isOsCommandStreaming());
		OsTable mpTable = mpstat.executeAndParse();
		assertNotNull(mpTable);
		assertEquals(1, mpTable.getRowCount());
		assertEquals("all", mpTable.getValueAt(0, 2));
		assertEquals(35.0, ((Number) mpTable.getValueAt(0, 4)).doubleValue(), 0.01);
		assertEquals(65.0, ((Number) mpTable.getValueAt(0, 12)).doubleValue(), 0.01);
		assertEquals(4,    ((Number) mpTable.getValueAt(0, mpTable.findColumn("reservedCores"))).intValue());
		assertEquals(1.4,  ((Number) mpTable.getValueAt(0, mpTable.findColumn("cpuUsageSecPerS"))).doubleValue(), 0.001);

		// 2. MonitorVmstatCloud (swap_si/swap_so, memory_swpd, io_bi/io_bo, cpu_us/cpu_id)
		MonitorVmstatCloud vmstat = new MonitorVmstatCloud();
		vmstat.setConnectedToVendor(MonitorVmstat.OsVendor.Cloud);
		vmstat.setConnection(mockConn);
		vmstat.setMetaData(vmstat.createMetaData());
		assertFalse(vmstat.isOsCommandStreaming());
		OsTable vmTable = vmstat.executeAndParse();
		assertNotNull(vmTable);
		assertEquals(1, vmTable.getRowCount());
		assertEquals(512 * 1024, ((Number) vmTable.getValueAt(0, vmTable.findColumn("memory_swpd"))).intValue());
		assertEquals(20,         ((Number) vmTable.getValueAt(0, vmTable.findColumn("swap_si"))).intValue());
		assertEquals(10,         ((Number) vmTable.getValueAt(0, vmTable.findColumn("swap_so"))).intValue());
		assertEquals(35,         ((Number) vmTable.getValueAt(0, vmTable.findColumn("cpu_us"))).intValue());
		assertEquals(65,         ((Number) vmTable.getValueAt(0, vmTable.findColumn("cpu_id"))).intValue());

		// 3. MonitorIoCloud (21-col Linux-compatible layout with avgrq-sz, avgqu-sz, totalIoPerSec, readPct, writePct, provisioned utilPct)
		MonitorIoCloud iostat = new MonitorIoCloud();
		iostat.setConnectedToVendor(MonitorIo.OsVendor.Cloud);
		iostat.setConnection(mockConn);
		iostat.setMetaData(iostat.createMetaData());
		assertFalse(iostat.isOsCommandStreaming());
		OsTable ioTable = iostat.executeAndParse();
		assertNotNull(ioTable);
		assertEquals(1, ioTable.getRowCount());
		assertEquals("cloudsql-disk", ioTable.getValueAt(0, 0));
		assertTrue(ioTable.findColumn("avgrq-sz") >= 0);
		assertTrue(ioTable.findColumn("avgqu-sz") >= 0);
		// totalIoPerSec, readPct/writePct, avgRead/WriteKbPerIo: calculated by CmOsIostat.localCalculation() (as for all OS), not by the monitor
		assertTrue(ioTable.findColumn("totalIoPerSec") >= 0);
		assertNull(ioTable.getValueAt(0, ioTable.findColumn("totalIoPerSec")));
		assertEquals(120.0, ((Number) ioTable.getValueAt(0, ioTable.findColumn("readsPerSec"))).doubleValue(), 0.01);
		assertEquals(80.0,  ((Number) ioTable.getValueAt(0, ioTable.findColumn("writesPerSec"))).doubleValue(), 0.01);
		assertEquals(5.0,   ((Number) ioTable.getValueAt(0, ioTable.findColumn("utilPct"))).doubleValue(), 0.01); // 200 / 4000 IOPS = 5.0%
		String ioDesc = String.valueOf(ioTable.getValueAt(0, ioTable.findColumn("deviceDescription")));
		assertTrue(ioDesc.contains("Provisioned=4000 IOPS, 200 MB/s"));
		assertTrue(ioDesc.contains("DataCache=80.0/100.0 GB"));

		// 4. MonitorMeminfoCloud (includes SwapUsed and Enterprise Plus DataCache*)
		MonitorMeminfoCloud meminfo = new MonitorMeminfoCloud();
		meminfo.setConnectedToVendor(MonitorMeminfo.OsVendor.Cloud);
		meminfo.setConnection(mockConn);
		meminfo.setMetaData(meminfo.createMetaData());
		OsTable memTable = meminfo.executeAndParse();
		assertNotNull(memTable);
		assertEquals(10, memTable.getRowCount());
		assertEquals("MemTotal", memTable.getValueAt(0, 0));
		assertNotNull(memTable.getRowByPk("SwapUsed"));
		assertNull(memTable.getRowByPk("SwapTotal")); // Cloud SQL has no swap size: SwapTotal=SwapUsed + SwapFree=0 looked like a full swap
		assertNull(memTable.getRowByPk("SwapFree"));
		assertNotNull(memTable.getRowByPk("DataCacheTotal"));
		assertNotNull(memTable.getRowByPk("DataCacheUsed"));

		// 5. MonitorDiskSpaceCloud
		MonitorDiskSpaceCloud diskSpace = new MonitorDiskSpaceCloud();
		diskSpace.setConnectedToVendor(MonitorDiskSpace.OsVendor.Cloud);
		diskSpace.setConnection(mockConn);
		diskSpace.setMetaData(diskSpace.createMetaData());
		OsTable dfTable = diskSpace.executeAndParse();
		assertNotNull(dfTable);
		assertEquals(1, dfTable.getRowCount());
		assertEquals("cloudsql-disk", dfTable.getValueAt(0, 0));
		assertEquals("/var/lib/postgresql/data", dfTable.getValueAt(0, 8));

		// 6. MonitorNwInfoCloud
		MonitorNwInfoCloud nwInfo = new MonitorNwInfoCloud();
		nwInfo.setConnectedToVendor(MonitorNwInfo.OsVendor.Cloud);
		nwInfo.setConnection(mockConn);
		nwInfo.setMetaData(nwInfo.createMetaData());
		OsTable nwTable = nwInfo.executeAndParse();
		assertNotNull(nwTable);
		assertEquals(1, nwTable.getRowCount());
		assertEquals("cloudsql-nic0", nwTable.getValueAt(0, 0));

		// 7. MonitorUpTimeCloud (verify 1m, 5m, and 15m damped load averages diverge properly on load jump)
		MonitorUpTimeCloud upTime = new MonitorUpTimeCloud();
		upTime.setConnectedToVendor(MonitorUpTime.OsVendor.Cloud);
		upTime.setConnection(mockConn);
		upTime.setMetaData(upTime.createMetaData());
		OsTable upTable1 = upTime.executeAndParse();
		assertNotNull(upTable1);
		assertEquals(1, upTable1.getRowCount());
		assertEquals(5, ((Number) upTable1.getValueAt(0, 1)).intValue()); // 5 days
		assertEquals(1.40, ((Number) upTable1.getValueAt(0, upTable1.findColumn("loadAverage_1Min"))).doubleValue(), 0.01);
		assertEquals(1.40, ((Number) upTable1.getValueAt(0, upTable1.findColumn("loadAverage_5Min"))).doubleValue(), 0.01);
		assertEquals(1.40, ((Number) upTable1.getValueAt(0, upTable1.findColumn("loadAverage_15Min"))).doubleValue(), 0.01);

		// Advance snapshot by 60s and jump active CPU cores from 1.4 -> 3.8
		snapshot.setFetchTimeMs(baseFetchMs + 60_000L);
		snapshot.setCpuUsageTimeSecPerS(3.8);
		OsTable upTable2 = upTime.executeAndParse();
		double l1  = ((Number) upTable2.getValueAt(0, upTable2.findColumn("loadAverage_1Min"))).doubleValue();
		double l5  = ((Number) upTable2.getValueAt(0, upTable2.findColumn("loadAverage_5Min"))).doubleValue();
		double l15 = ((Number) upTable2.getValueAt(0, upTable2.findColumn("loadAverage_15Min"))).doubleValue();
		assertTrue(l1 > l5 && l5 > l15 && l15 > 1.40);

		// CPU above 100% of the reserved CPU (cpu/utilization 1.6): usr capped at 100 / idle 0, the real use stays in cpuUsageSecPerS
		snapshot.setCpuUtilizationPct(160.0);
		snapshot.setCpuUsageTimeSecPerS(6.4);
		assertEquals(160.0, snapshot.getCpuUtilizationPct(), 0.01);
		OsTable mpTable2 = mpstat.executeAndParse();
		assertEquals(100.0, ((Number) mpTable2.getValueAt(0, 4)).doubleValue(), 0.01);
		assertEquals(  0.0, ((Number) mpTable2.getValueAt(0, 12)).doubleValue(), 0.01);
		assertEquals(  6.4, ((Number) mpTable2.getValueAt(0, mpTable2.findColumn("cpuUsageSecPerS"))).doubleValue(), 0.001);
		OsTable vmTable2 = vmstat.executeAndParse();
		assertEquals(100, ((Number) vmTable2.getValueAt(0, vmTable2.findColumn("cpu_us"))).intValue());
		assertEquals(  0, ((Number) vmTable2.getValueAt(0, vmTable2.findColumn("cpu_id"))).intValue());

		// Verify offline metadata creation works for all 7 monitors
		assertNotNull(MonitorMpstat.createOfflineMetaData());
		assertNotNull(MonitorVmstat.createOfflineMetaData());
		assertNotNull(MonitorIo.createOfflineMetaData());
		assertNotNull(MonitorMeminfo.createOfflineMetaData());
		assertNotNull(MonitorDiskSpace.createOfflineMetaData());
		assertNotNull(MonitorNwInfo.createOfflineMetaData());
		assertNotNull(MonitorUpTime.createOfflineMetaData());
	}

	public void testGcpIamPostgresAuthHelpers()
	{
		assertTrue(GcpCredentialsHelper.isGcpIamUsername("dbxtune-monitor@my-project.iam"));
		assertTrue(GcpCredentialsHelper.isGcpIamUsername("dbxtune-monitor@my-project.iam.gserviceaccount.com"));
		assertFalse(GcpCredentialsHelper.isGcpIamUsername("dbxtune"));
		assertFalse(GcpCredentialsHelper.isGcpIamUsername("postgres"));

		assertEquals("dbxtune-monitor@my-project.iam",
				GcpCredentialsHelper.normalizeGcpIamPostgresUsername("dbxtune-monitor@my-project.iam.gserviceaccount.com"));
		assertEquals("dbxtune-monitor@my-project.iam",
				GcpCredentialsHelper.normalizeGcpIamPostgresUsername("dbxtune-monitor@my-project.iam"));

		// IAM user + blank password on postgresql URL -> true
		assertTrue(GcpCredentialsHelper.isGcpIamPostgresAuth("jdbc:postgresql://10.0.0.5:5432/postgres", "dbxtune-monitor@my-project.iam", ""));
		assertTrue(GcpCredentialsHelper.isGcpIamPostgresAuth("jdbc:postgresql://10.0.0.5:5432/postgres", "dbxtune-monitor@my-project.iam.gserviceaccount.com", null));
		// Explicit gcp-iam password trigger -> true
		assertTrue(GcpCredentialsHelper.isGcpIamPostgresAuth("jdbc:postgresql://10.0.0.5:5432/postgres", "custom_iam_user", "gcp-iam"));
		assertTrue(GcpCredentialsHelper.isGcpIamPostgresAuth("jdbc:postgresql://10.0.0.5:5432/postgres", "custom_iam_user", "gcp-iam:/etc/dbxtune/sa.json"));
		// Standard Postgres user with a password -> false
		assertFalse(GcpCredentialsHelper.isGcpIamPostgresAuth("jdbc:postgresql://10.0.0.5:5432/postgres", "dbxtune", "secretPass123"));
		// Non-Postgres JDBC URL -> false
		assertFalse(GcpCredentialsHelper.isGcpIamPostgresAuth("jdbc:sqlserver://10.0.0.5:1433", "dbxtune-monitor@my-project.iam", ""));

		assertEquals("/etc/dbxtune/sa.json", GcpCredentialsHelper.resolveCredentialsFile("gcp-iam:/etc/dbxtune/sa.json", null));
		// The Key File field is only used when it is a GCP credentials JSON file (a missing file or an SSH key is not): see testGcpCredentialsFileCheck()
		assertEquals("", GcpCredentialsHelper.resolveCredentialsFile("", "/etc/dbxtune/does-not-exist.json"));

		// Verify '-u gcp' auto-resolves instanceId from JDBC hostname (or -A alias when JDBC host is an IP)
		// and projectId from the IAM DBMS username!
		Configuration conf1 = new Configuration();
		conf1.setProperty("conn.dbmsUsername", "dbxtune-monitor@my-prod-project.iam");
		CloudConfig autoCfg1 = CloudConfig.fromConfiguration(conf1, "pg-orders-01.corp.internal", "gcp", null);
		assertNotNull(autoCfg1);
		assertEquals(CloudProvider.GCP, autoCfg1.getProvider());
		assertEquals("my-prod-project", autoCfg1.getProjectId());
		assertEquals("pg-orders-01", autoCfg1.getInstanceId());

		// When JDBC host is a raw IP (10.20.30.40) and -A (conn.dbmsServerAlias) is pg-orders-01:
		Configuration conf2 = new Configuration();
		conf2.setProperty("conn.dbmsUsername", "dbxtune-monitor@my-prod-project.iam");
		conf2.setProperty("conn.dbmsServerAlias", "pg-orders-01");
		CloudConfig autoCfg2 = CloudConfig.fromConfiguration(conf2, "10.20.30.40", "gcp", null);
		assertNotNull(autoCfg2);
		assertEquals("my-prod-project", autoCfg2.getProjectId());
		assertEquals("pg-orders-01", autoCfg2.getInstanceId());

		// A DNS name that is NOT the instance (Private Service Connect): the guess from the hostname must not override
		String pscHost = "team-p-shared-pg16-db-psc.sandbox.internal-maxm.se";

		// ... the explicit 'conn.hostmon.cloud.instance' wins
		Configuration conf3 = new Configuration();
		conf3.setProperty("conn.dbmsUsername", "dbxtune-monitor@mgmt-vms-02b8b9eb.iam");
		conf3.setProperty(CloudConfig.PROPKEY_project,  "sandbox-team-p-1920f585");
		conf3.setProperty(CloudConfig.PROPKEY_instance, "sandbox-team-p-shared-pg16-c7d48d");
		CloudConfig autoCfg3 = CloudConfig.fromConfiguration(conf3, pscHost, "gcp", null);
		assertEquals("sandbox-team-p-1920f585",           autoCfg3.getProjectId());
		assertEquals("sandbox-team-p-shared-pg16-c7d48d", autoCfg3.getInstanceId());

		// ... also when the hostname has a port (host:5432)
		CloudConfig autoCfg3b = CloudConfig.fromConfiguration(conf3, pscHost + ":5432", "gcp", null);
		assertEquals("sandbox-team-p-shared-pg16-c7d48d", autoCfg3b.getInstanceId());

		// ... '-A' (conn.dbmsServerAlias) is a display name: it does NOT override the name from the hostname (only a fallback when there is none, see conf2)
		Configuration conf4 = new Configuration();
		conf4.setProperty("conn.dbmsUsername", "dbxtune-monitor@mgmt-vms-02b8b9eb.iam");
		conf4.setProperty("conn.dbmsServerAlias", "GCP_test_srv_1");
		CloudConfig autoCfg4 = CloudConfig.fromConfiguration(conf4, pscHost, "gcp", null);
		assertEquals("team-p-shared-pg16-db-psc", autoCfg4.getInstanceId());

		// ... and with the explicit properties, '-A' is just the name
		conf3.setProperty("conn.dbmsServerAlias", "GCP_test_srv_1");
		CloudConfig autoCfg4b = CloudConfig.fromConfiguration(conf3, pscHost, "gcp", null);
		assertEquals("sandbox-team-p-1920f585",           autoCfg4b.getProjectId());
		assertEquals("sandbox-team-p-shared-pg16-c7d48d", autoCfg4b.getInstanceId());
		conf3.remove("conn.dbmsServerAlias");

		// ... but an instance written in the host field ('-s project:instance' or 'gcp://...') still wins over the property
		CloudConfig autoCfg5 = CloudConfig.fromConfiguration(conf3, "other-proj:other-inst", "gcp", null);
		assertEquals("other-proj", autoCfg5.getProjectId());
		assertEquals("other-inst", autoCfg5.getInstanceId());

		CloudConfig autoCfg5b = CloudConfig.fromConfiguration(conf3, "gcp://other-inst", null, null);
		assertEquals("other-inst", autoCfg5b.getInstanceId());
	}

	/** An entry that arrives late (older log time than one already read) must still be read; the overlap of two reads must not give duplicates */
	public void testGcpLoggingLateArrivalAndOverlap() throws Exception
	{
		CloudConfig cfg = CloudConfig.fromShorthand("gcp://my-project:europe-north1:pg-01", null, null);
		GcpLoggingClient client = new GcpLoggingClient(cfg, null);

		// Times after "now" (the client starts its watermark at now - 60s)
		Instant t0 = Instant.now().plusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
		String aLog = t0.plusSeconds(5).toString(), aRecv = t0.plusSeconds(6) .toString();
		String bLog = t0.plusSeconds(1).toString(), bRecv = t0.plusSeconds(20).toString();

		String read1 = "{ \"entries\": [ "
			+ "{ \"insertId\": \"a1\", \"timestamp\": \"" + aLog + "\", \"receiveTimestamp\": \"" + aRecv + "\", \"severity\": \"ERROR\", \"textPayload\": \"[100]: [1-1] db=d,user=u ERROR:  first\" } "
			+ "] }";
		List<CloudLogEntry> rows1 = client.parseEntriesListResponse(read1);
		assertEquals(1, rows1.size());
		assertEquals(Instant.parse(aRecv), client.getWatermark());

		// The next read overlaps (a1 again), and b1 arrived late: its log time is BEFORE a1, but it was received later
		String read2 = "{ \"entries\": [ "
			+ "{ \"insertId\": \"b1\", \"timestamp\": \"" + bLog + "\", \"receiveTimestamp\": \"" + bRecv + "\", \"severity\": \"ERROR\", \"textPayload\": \"[101]: [1-1] db=d,user=u ERROR:  late\" }, "
			+ "{ \"insertId\": \"a1\", \"timestamp\": \"" + aLog + "\", \"receiveTimestamp\": \"" + aRecv + "\", \"severity\": \"ERROR\", \"textPayload\": \"[100]: [1-1] db=d,user=u ERROR:  first\" } "
			+ "] }";
		List<CloudLogEntry> rows2 = client.parseEntriesListResponse(read2);
		assertEquals(1, rows2.size());                       // only the late one, not a1 again
		assertTrue(rows2.get(0).getMessage().contains("late"));
		assertEquals(Instant.parse(bRecv), client.getWatermark()); // on receive time
	}

	/** The Host Monitor 'Key File' field can hold an SSH private key: only a GCP credentials JSON file may be used as GCP credentials */
	public void testGcpCredentialsFileCheck() throws Exception
	{
		java.nio.file.Path json = java.nio.file.Files.createTempFile("dbxtune-gcp-", ".json");
		java.nio.file.Path pem  = java.nio.file.Files.createTempFile("dbxtune-ssh-", ".key");
		try
		{
			java.nio.file.Files.writeString(json, "{ \"type\": \"service_account\", \"project_id\": \"my-project\" }");
			java.nio.file.Files.writeString(pem , "-----BEGIN OPENSSH PRIVATE KEY-----\nAAAAB3NzaC1yc2E\n-----END OPENSSH PRIVATE KEY-----\n");

			assertTrue (GcpCredentialsHelper.isGcpCredentialsFile(json.toString()));
			assertFalse(GcpCredentialsHelper.isGcpCredentialsFile(pem .toString()));
			assertFalse(GcpCredentialsHelper.isGcpCredentialsFile(""));
			assertFalse(GcpCredentialsHelper.isGcpCredentialsFile(json.toString() + ".does-not-exist"));

			// An SSH key in the Key File field is not taken as the GCP credentials file
			assertEquals(""             , GcpCredentialsHelper.resolveCredentialsFile(null, pem .toString()));
			assertEquals(json.toString(), GcpCredentialsHelper.resolveCredentialsFile(null, json.toString()));

			// Loading an SSH key as credentials gives a clear message (not a JSON parse error)
			try
			{
				GcpCredentialsHelper.loadCredentialsFile(pem);
				throw new AssertionError("Expected an IOException for an SSH key file");
			}
			catch (java.io.IOException ex)
			{
				assertTrue(ex.getMessage().contains("is not a GCP credentials JSON file"));
			}
		}
		finally
		{
			java.nio.file.Files.deleteIfExists(json);
			java.nio.file.Files.deleteIfExists(pem);
		}
	}

	/** conn.dbms.cloud.iamAuth=true only applies to the monitored connection (and the same user), not to every connection with an empty password */
	public void testGcpIamAuthFlagScope() throws Exception
	{
		String url = "jdbc:postgresql://10.0.0.5:5432/postgres";
		Configuration conf = new Configuration();
		conf.setProperty(GcpCredentialsHelper.PROPKEY_dbmsIamAuth, "true");
		conf.setProperty(GcpCredentialsHelper.PROPKEY_dbmsCredentialsFile, "/does-not-exist/sa.json"); // no token: fails fast, no network
		Configuration.setInstance(Configuration.USER_TEMP, conf);
		try
		{
			// Not the monitored connection, and no monitored IAM user yet: the property does not apply
			assertFalse(GcpCredentialsHelper.isGcpIamPostgresAuth(url, "monuser", "", false));
			// The monitored connection: it applies
			assertTrue (GcpCredentialsHelper.isGcpIamPostgresAuth(url, "monuser", "", true));

			// The monitored connection logs in (no token here, but its user is remembered)
			java.util.Properties props = new java.util.Properties();
			props.setProperty("user", "monuser");
			props.setProperty("password", "");
			try { GcpCredentialsHelper.applyGcpIamPostgresAuth(url, props, null, true); }
			catch (java.sql.SQLException expected) { }

			// The collector's other connections with the same user: applies. Another user with an empty password (a PCS store...): does not
			assertTrue (GcpCredentialsHelper.isGcpIamPostgresAuth(url, "monuser", "", false));
			assertFalse(GcpCredentialsHelper.isGcpIamPostgresAuth(url, "pcsuser", "", false));
			// A password is never replaced
			assertFalse(GcpCredentialsHelper.isGcpIamPostgresAuth(url, "monuser", "secretPass123", true));
		}
		finally
		{
			conf.remove(GcpCredentialsHelper.PROPKEY_dbmsIamAuth);
			conf.remove(GcpCredentialsHelper.PROPKEY_dbmsCredentialsFile);
		}
	}

	public static void main(String[] args) throws Exception
	{
		GcpCloudMonitoringTest test = new GcpCloudMonitoringTest();
		test.testGcpHttpClientIpv6UnreachableFallbackToIpv4();
		System.out.println("PASS: testGcpHttpClientIpv6UnreachableFallbackToIpv4");
		test.testGcpLoggingRetrySurvivesNetworkBlipDuringSinkDiscovery();
		System.out.println("PASS: testGcpLoggingRetrySurvivesNetworkBlipDuringSinkDiscovery");
		test.testGcpIamAuthFlagScope();
		System.out.println("PASS: testGcpIamAuthFlagScope");
		test.testGcpConnectivityGenericSqlExecution();
		System.out.println("PASS: testGcpConnectivityGenericSqlExecution");
		test.testGcpLoggingLateArrivalAndOverlap();
		System.out.println("PASS: testGcpLoggingLateArrivalAndOverlap");
		test.testGcpLoggingCentralizedSinkRouting();
		System.out.println("PASS: testGcpLoggingCentralizedSinkRouting");
		test.testGcpCredentialsFileCheck();
		System.out.println("PASS: testGcpCredentialsFileCheck");
		test.testCloudConfigShorthandParsing();
		System.out.println("PASS: testCloudConfigShorthandParsing");
		test.testCloudConfigFromConfiguration();
		System.out.println("PASS: testCloudConfigFromConfiguration");
		test.testGcpLoggingClientJsonParsing();
		System.out.println("PASS: testGcpLoggingClientJsonParsing");
		test.testCloudHostMonitorsPopulateOsTables();
		System.out.println("PASS: testCloudHostMonitorsPopulateOsTables");
		test.testGcpMonitoringClientMetricParsingAndOrderIndependence();
		System.out.println("PASS: testGcpMonitoringClientMetricParsingAndOrderIndependence");
		test.testGcpFetchOneCallPerMetric();
		System.out.println("PASS: testGcpFetchOneCallPerMetric");
		test.testGcpSkipMetricsWithoutData();
		System.out.println("PASS: testGcpSkipMetricsWithoutData");
		test.testGcpListCloudSqlMetrics();
		System.out.println("PASS: testGcpListCloudSqlMetrics");
		test.testGcpListCloudSqlTraces();
		System.out.println("PASS: testGcpListCloudSqlTraces");
		test.testGcpIamPostgresAuthHelpers();
		System.out.println("PASS: testGcpIamPostgresAuthHelpers");
		System.out.println("ALL CLOUD MONITORING TESTS PASSED!");
	}

	/**
	 * Verify GcpHttpClient falls back from an unreachable IPv6 AAAA record ('Network is unreachable') to IPv4 A
	 * via MultiAddressSSLSocketFactory WITHOUT setting java.net.preferIPv4Stack, prefers IPv4 on subsequent
	 * connections, and self-heals back to IPv6 if IPv4 fails on an IPv6-only network.
	 */
	public void testGcpHttpClientIpv6UnreachableFallbackToIpv4() throws Exception
	{
		GcpHttpClient.resetPreferIpv4ForTests();
		assertFalse(Boolean.getBoolean("java.net.preferIPv4Stack"));

		try
		{
			final String host = "logging.googleapis.com";
			final java.net.InetAddress fakeIpv6 = java.net.InetAddress.getByAddress(host,
				new byte[] { 0x2a, 0x00, 0x14, 0x50, 0x40, 0x0f, 0x08, 0x0d, 0, 0, 0, 0, 0, 0, 0x20, 0x0a });
			final java.net.InetAddress fakeIpv4 = java.net.InetAddress.getByAddress(host,
				new byte[] { (byte) 142, (byte) 250, 74, 106 });

			final int[] ipv6Attempts  = { 0 };
			final int[] ipv4Attempts  = { 0 };
			final boolean[] allowIpv6 = { false };
			final boolean[] allowIpv4 = { true };

			GcpHttpClient.AddressResolver dualStackDns = h -> new java.net.InetAddress[] { fakeIpv6, fakeIpv4 };
			GcpHttpClient.SocketConnector connector = (addr, port, connTimeout, soTimeout) -> {
				if (addr instanceof java.net.Inet6Address)
				{
					ipv6Attempts[0]++;
					if (!allowIpv6[0])
						throw new java.net.SocketException("Network is unreachable");
				}
				else
				{
					ipv4Attempts[0]++;
					if (!allowIpv4[0])
						throw new java.net.SocketException("Network is unreachable");
				}
				return new java.net.Socket((java.net.SocketImpl) null)
				{
					@Override public java.net.InetAddress getInetAddress() { return addr; }
					@Override public int                  getPort()        { return port; }
					@Override public boolean              isConnected()    { return true; }
				};
			};

			final java.net.Socket[] lastWrappedRawSocket = { null };
			final String[]          lastWrappedSniHost   = { null };
			javax.net.ssl.SSLSocketFactory spyTlsDelegate = new javax.net.ssl.SSLSocketFactory()
			{
				@Override public String[] getDefaultCipherSuites()   { return new String[0]; }
				@Override public String[] getSupportedCipherSuites() { return new String[0]; }
				@Override
				public java.net.Socket createSocket(java.net.Socket s, String h, int p, boolean autoClose)
				{
					lastWrappedRawSocket[0] = s;
					lastWrappedSniHost[0]   = h;
					return s;
				}
				@Override public java.net.Socket createSocket(String h, int p) { throw new UnsupportedOperationException(); }
				@Override public java.net.Socket createSocket(String h, int p, java.net.InetAddress lh, int lp) { throw new UnsupportedOperationException(); }
				@Override public java.net.Socket createSocket(java.net.InetAddress h, int p) { throw new UnsupportedOperationException(); }
				@Override public java.net.Socket createSocket(java.net.InetAddress a, int p, java.net.InetAddress la, int lp) { throw new UnsupportedOperationException(); }
			};

			javax.net.ssl.SSLSocketFactory multiSsl = new GcpHttpClient.MultiAddressSSLSocketFactory(
				spyTlsDelegate, dualStackDns, connector);

			// 1. Simulate HttpsURLConnection / HttpsClient flow: createSocket() -> connect() -> createSocket(Socket, host, port, true)
			//    OS returns [IPv6, IPv4]; IPv6 fails with 'Network is unreachable' -> falls back to IPv4 in the same connect() call!
			assertFalse(GcpHttpClient.isPreferIpv4());
			java.net.Socket preTls1 = multiSsl.createSocket();
			preTls1.connect(java.net.InetSocketAddress.createUnresolved(host, 443), 5000);
			multiSsl.createSocket(preTls1, host, 443, true);

			assertEquals(1, ipv6Attempts[0]);
			assertEquals(1, ipv4Attempts[0]);
			assertEquals(fakeIpv4, lastWrappedRawSocket[0].getInetAddress());
			assertEquals(host,     lastWrappedSniHost[0]); // SNI hostname preserved (never replaced with raw IP!)
			assertTrue(GcpHttpClient.isPreferIpv4());

			// 2. Subsequent connection: because _preferIpv4 is now true, IPv4 is tried FIRST (0 extra IPv6 attempts!)
			java.net.Socket preTls2 = multiSsl.createSocket();
			preTls2.connect(java.net.InetSocketAddress.createUnresolved(host, 443), 5000);
			multiSsl.createSocket(preTls2, host, 443, true);

			assertEquals(1, ipv6Attempts[0]); // Still 1!
			assertEquals(2, ipv4Attempts[0]);
			assertEquals(fakeIpv4, lastWrappedRawSocket[0].getInetAddress());

			// 3. Self-healing on an IPv6-only network: if IPv4 fails and IPv6 succeeds, falls back to IPv6 and clears _preferIpv4
			allowIpv4[0] = false;
			allowIpv6[0] = true;
			java.net.Socket preTls3 = multiSsl.createSocket();
			preTls3.connect(java.net.InetSocketAddress.createUnresolved(host, 443), 5000);
			multiSsl.createSocket(preTls3, host, 443, true);

			assertEquals(3, ipv4Attempts[0]);
			assertEquals(2, ipv6Attempts[0]);
			assertEquals(fakeIpv6, lastWrappedRawSocket[0].getInetAddress());
			assertFalse(GcpHttpClient.isPreferIpv4());

			// 4. Verify global JVM system property was never touched
			assertFalse(Boolean.getBoolean("java.net.preferIPv4Stack"));
		}
		finally
		{
			GcpHttpClient.resetPreferIpv4ForTests();
		}
	}

	/**
	 * Reproduce the exact bug where a transient network error during the 5-minute '/sinks' retry previously poisoned
	 * '_resolvedResourceNames' with 'projects/<db-project>' (killing future 5-minute retries and throwing in CmErrorLog).
	 */
	public void testGcpLoggingRetrySurvivesNetworkBlipDuringSinkDiscovery() throws Exception
	{
		String dbProj = "sandbox-team-p-1920f585";
		String bucket = "projects/sandbox-logs-56337996/locations/europe-north1/buckets/sandbox-log-storage-fa87c726";
		String sinksJson = "{\n"
			+ "  \"sinks\": [\n"
			+ "    { \"name\": \"_Default\", \"destination\": \"logging.googleapis.com/projects/" + dbProj + "/locations/global/buckets/_Default\", \"disabled\": true },\n"
			+ "    { \"name\": \"sandbox-logging-sink\", \"destination\": \"logging.googleapis.com/" + bucket + "\" }\n"
			+ "  ]\n"
			+ "}";

		// Phase 0: initial 403 on all candidate views
		// Phase 1: transient ConnectException("Network is unreachable") on /sinks at the 5-minute retry
		// Phase 2: network recovers, still 403 on candidate views
		// Phase 3: IAM granted on views/cloudsql -> 200 OK + log entry returned!
		final int[] phase     = { 0 };
		final int[] httpCalls = { 0 };
		Instant now = Instant.now().plusSeconds(5).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
		String entriesJson = "{ \"entries\": [ { \"insertId\": \"id-1\", \"timestamp\": \"" + now + "\", \"receiveTimestamp\": \"" + now
			+ "\", \"severity\": \"ERROR\", \"textPayload\": \"[321]: [1-1] db=appdb,user=u1 ERROR:  permission check passed\" } ] }";

		GcpHttpClient mockHttp = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			httpCalls[0]++;
			if (phase[0] == 1)
				throw new java.net.ConnectException("Network is unreachable");

			if ("GET".equals(method) && url.endsWith("/sinks"))
				return new GcpHttpClient.Response(200, sinksJson);
			if ("GET".equals(method))
				return new GcpHttpClient.Response(403, "{\"error\":\"denied\"}");

			// POST entries:list (either probe pageSize=1 or live tail pageSize=1000)
			if (phase[0] == 3 && body != null && body.contains(bucket + "/views/cloudsql"))
				return new GcpHttpClient.Response(200, entriesJson);

			return new GcpHttpClient.Response(403, "{\"error\":{\"code\":403,\"status\":\"PERMISSION_DENIED\"}}");
		});

		GcpCredentialsHelper stubCreds = new GcpCredentialsHelper("")
		{
			@Override
			public synchronized String getAccessToken()
			{
				return "fake-oauth-token";
			}
		};

		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, dbProj, "europe-north1", "pg-inst-1", "");
		GcpLoggingClient client = new GcpLoggingClient(cfg, stubCreds, mockHttp);

		// 1. Initial sample: hits HTTP 403 on all candidate views -> returns empty list, does NOT cache resourceNames
		List<CloudLogEntry> s1 = client.fetchNewLogEntries();
		assertTrue(s1.isEmpty());
		assertNull(client.getResolvedResourceNamesForTest());
		int callsAfterFirst = httpCalls[0];
		assertTrue(callsAfterFirst > 0);

		// 2. Next sample during 5-minute cooldown: makes 0 HTTP calls and returns empty list
		List<CloudLogEntry> s2 = client.fetchNewLogEntries();
		assertTrue(s2.isEmpty());
		assertEquals(callsAfterFirst, httpCalls[0]);

		// 3. 5-minute retry #1 hits "Network is unreachable" on /sinks:
		//    Must NOT poison _resolvedResourceNames and must NOT throw to CmErrorLog!
		client.expireResolutionCooldownForTest();
		phase[0] = 1;
		List<CloudLogEntry> s3 = client.fetchNewLogEntries();
		assertTrue(s3.isEmpty());
		assertNull(client.getResolvedResourceNamesForTest());

		// 4. 5-minute retry #2: network is back, IAM still 403 -> still probes central bucket views and stays in retry mode
		client.expireResolutionCooldownForTest();
		phase[0] = 2;
		int callsBeforeRetry2 = httpCalls[0];
		List<CloudLogEntry> s4 = client.fetchNewLogEntries();
		assertTrue(s4.isEmpty());
		assertTrue(httpCalls[0] > callsBeforeRetry2 + 2); // queried /sinks + probed candidate views
		assertNull(client.getResolvedResourceNamesForTest());

		// 5. 5-minute retry #3: IAM granted on views/cloudsql -> auto-detected and tails logs!
		client.expireResolutionCooldownForTest();
		phase[0] = 3;
		List<CloudLogEntry> s5 = client.fetchNewLogEntries();
		assertEquals(1, s5.size());
		assertEquals(Collections.singletonList(bucket + "/views/cloudsql"), client.getResolvedResourceNamesForTest());
		assertTrue(s5.get(0).getMessage().contains("permission check passed"));
	}

	/** Centralized logging setup: '_Default' sink disabled in DB project and logs routed to a central log project/bucket */
	public void testGcpLoggingCentralizedSinkRouting()
	{
		String sinksJson = "{\n"
			+ "  \"sinks\": [\n"
			+ "    {\n"
			+ "      \"name\": \"_Default\",\n"
			+ "      \"destination\": \"logging.googleapis.com/projects/sandbox-team-p-1920f585/locations/global/buckets/_Default\",\n"
			+ "      \"disabled\": true\n"
			+ "    },\n"
			+ "    {\n"
			+ "      \"name\": \"_Required\",\n"
			+ "      \"destination\": \"logging.googleapis.com/projects/sandbox-team-p-1920f585/locations/global/buckets/_Required\"\n"
			+ "    },\n"
			+ "    {\n"
			+ "      \"name\": \"sandbox-logging-sink\",\n"
			+ "      \"destination\": \"logging.googleapis.com/projects/sandbox-logs-56337996/locations/europe-north1/buckets/sandbox-log-storage-fa87c726\"\n"
			+ "    }\n"
			+ "  ]\n"
			+ "}";

		GcpLoggingClient.SinkRoutingInfo routing = GcpLoggingClient.parseSinkRouting(sinksJson, "sandbox-team-p-1920f585");
		assertTrue(routing.defaultSinkDisabled);
		assertFalse(routing.defaultSinkExcludesPostgres);
		assertEquals(1, routing.routedDestinations.size());
		assertEquals("projects/sandbox-logs-56337996/locations/europe-north1/buckets/sandbox-log-storage-fa87c726", routing.routedDestinations.get(0));
		assertEquals("sandbox-logging-sink", routing.sinkNames.get(0));

		// Candidate views when logging.views.list is denied (empty listedViews): includes per-project, cloudsql, dbxtune, _AllLogs, _Default, and dest project
		String bucket = routing.routedDestinations.get(0);
		List<String> candidates = GcpLoggingClient.buildBucketViewCandidates(bucket, "sandbox-team-p-1920f585", Collections.emptyList());
		assertEquals(bucket + "/views/sandbox-team-p-1920f585", candidates.get(0));
		assertEquals(bucket + "/views/cloudsql",                candidates.get(1));
		assertEquals(bucket + "/views/dbxtune",                 candidates.get(2));
		assertEquals(bucket + "/views/_AllLogs",                candidates.get(3));
		assertEquals(bucket + "/views/_Default",                candidates.get(4));
		assertEquals("projects/sandbox-logs-56337996",          candidates.get(5));

		// When logging.views.list succeeds and returns a custom view name, it is included before blind fallbacks
		String viewsJson = "{ \"views\": [ { \"name\": \"" + bucket + "/views/team-p-custom\" }, { \"name\": \"" + bucket + "/views/_AllLogs\" } ] }";
		List<String> listed = GcpLoggingClient.parseBucketViews(viewsJson);
		assertEquals(2, listed.size());
		List<String> withListed = GcpLoggingClient.buildBucketViewCandidates(bucket, "sandbox-team-p-1920f585", listed);
		assertEquals(bucket + "/views/_AllLogs",      withListed.get(0));
		assertEquals(bucket + "/views/team-p-custom", withListed.get(1));

		// Normal setup where '_Default' is enabled -> defaultSinkDisabled is false
		String normalSinksJson = "{ \"sinks\": [ { \"name\": \"_Default\", \"destination\": \"logging.googleapis.com/projects/p1/locations/global/buckets/_Default\" } ] }";
		GcpLoggingClient.SinkRoutingInfo normalRouting = GcpLoggingClient.parseSinkRouting(normalSinksJson, "p1");
		assertFalse(normalRouting.defaultSinkDisabled);
		assertFalse(normalRouting.defaultSinkExcludesPostgres);

		// Explicit conn.hostmon.cloud.logResourceNames with {project} placeholder expansion
		Configuration conf = new Configuration();
		conf.setProperty(CloudConfig.PROPKEY_project,          "sandbox-team-p-1920f585");
		conf.setProperty(CloudConfig.PROPKEY_instance,         "sandbox-team-p-shared-pg16-c7d48d");
		conf.setProperty(CloudConfig.PROPKEY_logResourceNames, bucket + "/views/{project}, " + bucket + "/views/cloudsql");
		CloudConfig cfg = CloudConfig.fromConfiguration(conf, null);
		List<String> resolved = cfg.getResolvedLogResourceNames();
		assertEquals(2, resolved.size());
		assertEquals(bucket + "/views/sandbox-team-p-1920f585", resolved.get(0));
		assertEquals(bucket + "/views/cloudsql",                resolved.get(1));
	}

	/** Verify gcpconntest's executeGenericSql handles non-ResultSet commands (DO/RAISE WARNING) and multiple ResultSets */
	public void testGcpConnectivityGenericSqlExecution() throws Exception
	{
		// 1. Non-ResultSet command (like DO $$ BEGIN RAISE WARNING 'dbxtune errorlog test'; END $$;) with SQLWarning + updateCount=0 -> -1
		final int[] step1 = { 0 };
		final java.sql.SQLWarning[] warnRef = { new java.sql.SQLWarning("dbxtune errorlog test", "01000") };
		java.sql.Statement noRsStmt = (java.sql.Statement) java.lang.reflect.Proxy.newProxyInstance(
			getClass().getClassLoader(),
			new Class<?>[] { java.sql.Statement.class },
			(proxy, method, args) -> {
				String m = method.getName();
				if ("execute".equals(m))        return Boolean.FALSE;
				if ("getWarnings".equals(m))    return warnRef[0];
				if ("clearWarnings".equals(m))  { warnRef[0] = null; return null; }
				if ("getUpdateCount".equals(m)) return step1[0]++ == 0 ? 0 : -1;
				if ("getMoreResults".equals(m)) return Boolean.FALSE;
				return null;
			});

		java.io.ByteArrayOutputStream baos1 = new java.io.ByteArrayOutputStream();
		com.dbxtune.test.GcpConnectivityTest.executeGenericSql(noRsStmt, "DO $$ BEGIN RAISE WARNING 'dbxtune errorlog test'; END $$;", new java.io.PrintStream(baos1));
		String out1 = baos1.toString();
		assertTrue(out1.contains("[SQLWarning (SQLState=01000)]: dbxtune errorlog test"));
		assertTrue(out1.contains("updateCount=0"));

		// 2. Multi-statement batch: ResultSet #1 -> updateCount=3 -> ResultSet #2 -> end (-1)
		final int[] phase = { 0 };
		java.sql.ResultSetMetaData mockMeta = (java.sql.ResultSetMetaData) java.lang.reflect.Proxy.newProxyInstance(
			getClass().getClassLoader(),
			new Class<?>[] { java.sql.ResultSetMetaData.class },
			(proxy, method, args) -> {
				if ("getColumnCount".equals(method.getName())) return 1;
				if ("getColumnLabel".equals(method.getName())) return "col1";
				return null;
			});

		final boolean[] rsRead = { false, false };
		java.sql.Statement multiStmt = (java.sql.Statement) java.lang.reflect.Proxy.newProxyInstance(
			getClass().getClassLoader(),
			new Class<?>[] { java.sql.Statement.class },
			(proxy, method, args) -> {
				String m = method.getName();
				if ("execute".equals(m))        { phase[0] = 0; return Boolean.TRUE; }
				if ("getWarnings".equals(m))    return null;
				if ("clearWarnings".equals(m))  return null;
				if ("getResultSet".equals(m))
				{
					final int idx = phase[0] == 0 ? 0 : 1;
					final String val = idx == 0 ? "firstRsVal" : "secondRsVal";
					return java.lang.reflect.Proxy.newProxyInstance(
						getClass().getClassLoader(),
						new Class<?>[] { java.sql.ResultSet.class },
						(rsProxy, rsMethod, rsArgs) -> {
							String rm = rsMethod.getName();
							if ("getMetaData".equals(rm)) return mockMeta;
							if ("next".equals(rm))        { if (!rsRead[idx]) { rsRead[idx] = true; return Boolean.TRUE; } return Boolean.FALSE; }
							if ("getString".equals(rm))   return val;
							if ("close".equals(rm))       return null;
							return null;
						});
				}
				if ("getMoreResults".equals(m))
				{
					phase[0]++;
					// phase 1: updateCount=3 (hasRs=false), phase 2: ResultSet #2 (hasRs=true), phase 3: done (hasRs=false, updateCount=-1)
					return phase[0] == 2;
				}
				if ("getUpdateCount".equals(m))
				{
					return phase[0] == 1 ? 3 : -1;
				}
				return null;
			});

		java.io.ByteArrayOutputStream baos2 = new java.io.ByteArrayOutputStream();
		com.dbxtune.test.GcpConnectivityTest.executeGenericSql(multiStmt, "SELECT 'firstRsVal'; DELETE FROM t; SELECT 'secondRsVal';", new java.io.PrintStream(baos2));
		String out2 = baos2.toString();
		assertTrue(out2.contains("col1 = firstRsVal"));
		assertTrue(out2.contains("updateCount=3"));
		assertTrue(out2.contains("=== ResultSet #2 ==="));
		assertTrue(out2.contains("col1 = secondRsVal"));
	}

	/**
	 * Verify GcpMonitoringClient parses all real Cloud SQL metrics (swap, provisioning, data_cache, cpu/usage_time,
	 * slow_log breakdown, HA/replica lag) and resolves memory/components percentages even when parsed BEFORE memory/quota.
	 */
	public void testGcpMonitoringClientMetricParsingAndOrderIndependence()
	{
		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "test-proj", "europe-north1", "test-inst", "");
		GcpMonitoringClient client = new GcpMonitoringClient(cfg, null);
		CloudMetricsSnapshot snap = new CloudMetricsSnapshot();

		String interval = "\"interval\": { \"startTime\": \"2026-11-26T09:00:00Z\", \"endTime\": \"2026-11-26T09:01:00Z\" }";

		// 1. Parse memory/components BEFORE memory/quota (previously turned 62.5% into 63 bytes!)
		String memCompJson = "{ \"timeSeries\": ["
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"component\": \"Usage\" } }, \"points\": [ { " + interval + ", \"value\": { \"doubleValue\": 62.5 } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"component\": \"Cache\" } }, \"points\": [ { " + interval + ", \"value\": { \"doubleValue\": 12.5 } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"component\": \"Free\"  } }, \"points\": [ { " + interval + ", \"value\": { \"doubleValue\": 25.0 } } ] }"
			+ "] }";
		client.parseMetricResponse("cloudsql.googleapis.com/database/memory/components", memCompJson, snap);

		long quota16Gb = 16L * 1024 * 1024 * 1024;
		String memQuotaJson = "{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"" + quota16Gb + "\" } } ] } ] }";
		client.parseMetricResponse("cloudsql.googleapis.com/database/memory/quota", memQuotaJson, snap);

		// 2. Parse CPU reserved_cores + multi-series cpu/usage_time (DELTA over 60s: 90s + 30s = 120s -> 2.0 cores/s -> 50% of 4 cores)
		String coresJson = "{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"4\" } } ] } ] }";
		String usageTimeJson = "{ \"timeSeries\": ["
			+ "{ \"metricKind\": \"DELTA\", \"points\": [ { " + interval + ", \"value\": { \"doubleValue\": 90.0 } } ] },"
			+ "{ \"metricKind\": \"DELTA\", \"points\": [ { " + interval + ", \"value\": { \"doubleValue\": 30.0 } } ] }"
			+ "] }";
		client.parseMetricResponse("cloudsql.googleapis.com/database/cpu/reserved_cores", coresJson, snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/cpu/usage_time", usageTimeJson, snap);

		// 3. Parse Swap & Provisioning & Data Cache & Disk Breakdown
		client.parseMetricResponse("cloudsql.googleapis.com/database/swap/bytes_used",
			"{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"104857600\" } } ] } ] }", snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/swap/pages_swapped_in_count",
			"{ \"timeSeries\": [ { \"metricKind\": \"DELTA\", \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"600\" } } ] } ] }", snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/disk/provisioning/iops",
			"{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"12000\" } } ] } ] }", snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/disk/provisioning/throughput",
			"{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"250\" } } ] } ] }", snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/data_cache/quota",
			"{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"53687091200\" } } ] } ] }", snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/disk/bytes_used_by_data_type",
			"{ \"timeSeries\": ["
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"data_type\": \"data\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"10000000000\" } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"data_type\": \"slow_log\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"50000000\" } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"data_type\": \"other\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"20000000\" } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"data_type\": \"wal\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"3000000\" } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"data_type\": \"Archived_wal_log\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"2000000\" } } ] }"
			+ "] }", snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/available_for_failover",
			"{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"boolValue\": true } } ] } ] }", snap);
		client.parseMetricResponse("cloudsql.googleapis.com/database/replication/replica_lag",
			"{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"doubleValue\": 0.75 } } ] } ] }", snap);

		snap.computeDerivedFields();
		assertEquals(50.0,  snap.getCpuUtilizationPct(),   0.01); // derived from 2.0 / 4 cores (no cpu/utilization parsed)

		// 4. cpu/utilization is a fraction that can be above 1.0: 1.6 = 160% (was read as 1.6%)
		client.parseMetricResponse("cloudsql.googleapis.com/database/cpu/utilization",
			"{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { " + interval + ", \"value\": { \"doubleValue\": 1.6 } } ] } ] }", snap);
		assertEquals(160.0, snap.getCpuUtilizationPct(), 0.01);

		// 5. instance_state: one BOOL series per state, the TRUE one is the current state (the first series is FALSE, as seen live)
		client.parseMetricResponse("cloudsql.googleapis.com/database/instance_state", "{ \"timeSeries\": ["
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"state\": \"FAILED\" } }, \"points\": [ { " + interval + ", \"value\": { \"boolValue\": false } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"state\": \"RUNNING\" } }, \"points\": [ { " + interval + ", \"value\": { \"boolValue\": true } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"state\": \"STOPPED\" } }, \"points\": [ { " + interval + ", \"value\": { \"boolValue\": false } } ] }"
			+ "] }", snap);
		assertEquals("RUNNING", snap.getInstanceState());

		// 6. postgresql/num_backends: one series per database, the instance total is the sum
		client.parseMetricResponse("cloudsql.googleapis.com/database/postgresql/num_backends", "{ \"timeSeries\": ["
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"database\": \"cloudsqladmin\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"2\" } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"database\": \"postgres\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"12\" } } ] },"
			+ "{ \"metricKind\": \"GAUGE\", \"metric\": { \"labels\": { \"database\": \"appdb\" } }, \"points\": [ { " + interval + ", \"value\": { \"int64Value\": \"5\" } } ] }"
			+ "] }", snap);
		assertEquals(19, snap.getActiveConnections());

		assertEquals(10L * 1024 * 1024 * 1024, snap.getMemoryUsageBytes());
		assertEquals( 2L * 1024 * 1024 * 1024, snap.getMemoryCacheBytes());
		assertEquals( 4L * 1024 * 1024 * 1024, snap.getMemoryFreeBytes());
		assertEquals( 2.0,  snap.getCpuUsageTimeSecPerS(), 0.001);
		assertEquals(104857600L, snap.getSwapUsedBytes());
		assertEquals(10.0,       snap.getSwapPagesInPerSec(), 0.01); // 600 / 60s
		assertEquals(12000L,     snap.getDiskProvisionedIops());
		assertEquals(250L * 1024 * 1024, snap.getDiskProvisionedThroughputBytes()); // 250 MiB/s -> Bytes/s
		assertEquals(50L * 1024 * 1024 * 1024, snap.getDataCacheQuotaBytes());
		assertEquals(50_000_000L, snap.getDiskLogBytes());
		assertEquals(20_000_000L, snap.getDiskOtherBytes());
		assertEquals(5_000_000L,  snap.getDiskBinlogBytes()); // wal + Archived_wal_log
		assertEquals(10_075_000_000L, snap.getDiskBytesUsed());
		assertEquals(Boolean.TRUE, snap.getAvailableForFailover());
		assertEquals(0.75, snap.getReplicaLagSec(), 0.001);
	}

	/**
	 * Verify metrics without data (like data_cache/* on Enterprise, provisioning/* on PD disks) are skipped after
	 * EMPTY_METRIC_SKIP_AFTER empty answers in a row, but only while other metrics have data (instance down = skip nothing),
	 * and only the edition/setup metrics in EMPTY_METRIC_SKIPPABLE: core metrics (CPU, disk, swap, ...) are never skipped.
	 */
	public void testGcpSkipMetricsWithoutData() throws Exception
	{
		String cpuJson = "{ \"timeSeries\": [ { \"metricKind\": \"GAUGE\", \"points\": [ { \"interval\": { \"startTime\": \"2026-11-26T09:00:00Z\", \"endTime\": \"2026-11-26T09:01:00Z\" }, \"value\": { \"doubleValue\": 0.12 } } ] } ] }";
		boolean[] instanceDown = { true };
		java.util.List<String> tsUrls = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		GcpHttpClient mockHttp = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			if (url.contains("sqladmin.googleapis.com"))
				return new GcpHttpClient.Response(200, "{ \"databaseVersion\": \"POSTGRES_16\" }");
			if ( ! url.contains("/timeSeries") )
				return new GcpHttpClient.Response(200, "{}");
			String decoded = java.net.URLDecoder.decode(url, java.nio.charset.StandardCharsets.UTF_8);
			tsUrls.add(decoded);
			if ( ! instanceDown[0] && decoded.contains("database/cpu/utilization\"") )
				return new GcpHttpClient.Response(200, cpuJson);
			return new GcpHttpClient.Response(200, "{}");
		});
		GcpCredentialsHelper stubCreds = new GcpCredentialsHelper("")
		{
			@Override public synchronized String getAccessToken() { return "fake-token"; }
		};
		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "proj-1", "europe-north1", "inst-1", "");
		GcpMonitoringClient client = new GcpMonitoringClient(cfg, stubCreds, mockHttp);
		int perRound = GcpMonitoringClient.CLOUDSQL_METRICS.length - 1; // all but network/connections (Postgres)

		// 1. Instance down: no metric has data -> nothing is skipped
		for (int i = 0; i < GcpMonitoringClient.EMPTY_METRIC_SKIP_AFTER + 1; i++)
		{
			tsUrls.clear();
			client.fetchMetricsSnapshot();
			assertEquals(perRound, tsUrls.size());
		}

		// 2. Instance up, only cpu/utilization has data: after EMPTY_METRIC_SKIP_AFTER rounds only EMPTY_METRIC_SKIPPABLE are skipped
		instanceDown[0] = false;
		for (int i = 0; i < GcpMonitoringClient.EMPTY_METRIC_SKIP_AFTER; i++)
		{
			tsUrls.clear();
			client.fetchMetricsSnapshot();
			assertEquals(perRound, tsUrls.size());
		}
		tsUrls.clear();
		CloudMetricsSnapshot snap = client.fetchMetricsSnapshot();
		assertEquals(perRound - GcpMonitoringClient.EMPTY_METRIC_SKIPPABLE.size(), tsUrls.size());
		for (String skippable : GcpMonitoringClient.EMPTY_METRIC_SKIPPABLE)
			assertFalse(tsUrls.stream().anyMatch(u -> u.contains(skippable + "\"")));
		assertTrue(tsUrls.stream().anyMatch(u -> u.contains("database/cpu/usage_time\"")));          // DELTA: can be late after a start, never skipped
		assertTrue(tsUrls.stream().anyMatch(u -> u.contains("database/swap/pages_swapped_in_count\"")));
		assertTrue(tsUrls.stream().anyMatch(u -> u.contains("database/disk/read_ops_count\"")));
		assertEquals(12.0, snap.getCpuUtilizationPct(), 0.01);
	}

	/**
	 * Verify fetchMetricsSnapshot() makes exactly one timeSeries.list call per metric (GCP refuses one_of(...) with HTTP 400:
	 * "TimeSeries data are limited to a single metric per request"), with a pageSize that does not cut off multi-series metrics,
	 * and skips 'network/connections' on Postgres (MySQL / SQL Server only).
	 */
	public void testGcpFetchOneCallPerMetric() throws Exception
	{
		java.util.List<String> tsUrls = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		GcpHttpClient mockHttp = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			if (url.contains("sqladmin.googleapis.com"))
				return new GcpHttpClient.Response(200, "{ \"databaseVersion\": \"POSTGRES_16\", \"region\": \"europe-north1\", \"settings\": { \"tier\": \"db-g1-small\" } }");
			if (url.contains("/timeSeries"))
				tsUrls.add(java.net.URLDecoder.decode(url, java.nio.charset.StandardCharsets.UTF_8));
			return new GcpHttpClient.Response(200, "{}");
		});
		GcpCredentialsHelper stubCreds = new GcpCredentialsHelper("")
		{
			@Override public synchronized String getAccessToken() { return "fake-token"; }
		};
		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "proj-1", "europe-north1", "inst-1", "");
		GcpMonitoringClient client = new GcpMonitoringClient(cfg, stubCreds, mockHttp);

		client.fetchMetricsSnapshot();
		assertEquals(GcpMonitoringClient.CLOUDSQL_METRICS.length - 1, tsUrls.size()); // all but network/connections (Postgres)
		for (String url : tsUrls)
		{
			assertFalse(url.contains("one_of("));
			assertTrue(url.contains("pageSize=5000"));
			assertFalse(url.contains("database/network/connections\""));
		}
		assertTrue(tsUrls.stream().anyMatch(u -> u.contains("database/postgresql/num_backends\"")));
		assertTrue(tsUrls.stream().anyMatch(u -> u.contains("database/instance_state\"")));
	}

	/** Verify --listMetrics queries metricDescriptors and live timeSeries on the target Cloud SQL instance */
	public void testGcpListCloudSqlMetrics() throws Exception
	{
		String descriptorsJson = "{ \"metricDescriptors\": ["
			+ "{ \"type\": \"cloudsql.googleapis.com/database/cpu/usage_time\", \"metricKind\": \"DELTA\", \"valueType\": \"DOUBLE\", \"unit\": \"s{CPU}\", \"description\": \"Cumulative CPU usage time.\" },"
			+ "{ \"type\": \"cloudsql.googleapis.com/database/disk/read_ops_count\", \"metricKind\": \"DELTA\", \"valueType\": \"INT64\", \"unit\": \"1\", \"description\": \"Delta count of disk read IOs.\" }"
			+ "] }";
		String liveCpuJson = "{ \"timeSeries\": [ { \"metricKind\": \"DELTA\", \"points\": [ { \"interval\": { \"startTime\": \"2026-11-26T09:00:00Z\", \"endTime\": \"2026-11-26T09:01:00Z\" }, \"value\": { \"doubleValue\": 42.5 } } ] } ] }";

		GcpHttpClient mockHttp = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			if (url.contains("/metricDescriptors"))
				return new GcpHttpClient.Response(200, descriptorsJson);
			if (url.contains("usage_time"))
				return new GcpHttpClient.Response(200, liveCpuJson);
			return new GcpHttpClient.Response(200, "{}");
		});
		GcpCredentialsHelper stubCreds = new GcpCredentialsHelper("")
		{
			@Override public synchronized String getAccessToken() { return "fake-token"; }
		};

		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "proj-1", "europe-north1", "inst-1", "");
		GcpMonitoringClient client = new GcpMonitoringClient(cfg, stubCreds, mockHttp);

		java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
		client.listCloudSqlMetrics(new java.io.PrintStream(baos));
		String out = baos.toString();
		assertTrue(out.contains("Discovered 2 metric descriptors"));
		assertTrue(out.contains("database/cpu/usage_time"));
		assertTrue(out.contains("LIVE: 42.5000"));
		assertTrue(out.contains("database/disk/read_ops_count"));
	}

	/** Verify --listTraces inspects insightsConfig, per-query hashes, Cloud Trace v1 span trees, and HTTP 403 diagnostics */
	public void testGcpListCloudSqlTraces() throws Exception
	{
		String sqlAdminJson = "{"
			+ "\"databaseVersion\": \"POSTGRES_16\","
			+ "\"settings\": {"
			+ "  \"edition\": \"ENTERPRISE_PLUS\","
			+ "  \"tier\": \"db-perf-optimized-N-4\","
			+ "  \"insightsConfig\": {"
			+ "    \"queryInsightsEnabled\": true,"
			+ "    \"queryPlansPerMinute\": 20,"
			+ "    \"queryStringLength\": 4096,"
			+ "    \"recordApplicationTags\": true,"
			+ "    \"recordClientAddress\": true"
			+ "  }"
			+ "}"
			+ "}";

		String perQueryJson = "{ \"timeSeries\": [ {"
			+ "\"resource\": { \"type\": \"cloudsql_instance_database\", \"labels\": { \"database_id\": \"proj-1:pg-inst-1\", \"database\": \"appdb\" } },"
			+ "\"metric\":   { \"labels\": { \"query_hash\": \"d096a9f08a7c1c00\", \"user\": \"appuser\", \"querystring\": \"SELECT * FROM orders WHERE customer_id = ?\" } },"
			+ "\"points\":   [ { \"interval\": { \"startTime\": \"2026-11-26T09:00:00Z\", \"endTime\": \"2026-11-26T09:01:00Z\" }, \"value\": { \"int64Value\": \"12500\" } } ]"
			+ "} ] }";

		String tracesJson = "{ \"traces\": [ {"
			+ "\"projectId\": \"proj-1\","
			+ "\"traceId\": \"abcdef0123456789abcdef0123456789\","
			+ "\"spans\": ["
			+ "  {"
			+ "    \"spanId\": \"1001\","
			+ "    \"name\": \"SELECT orders\","
			+ "    \"kind\": \"RPC_SERVER\","
			+ "    \"startTime\": \"2026-11-26T09:00:10.000Z\","
			+ "    \"endTime\":   \"2026-11-26T09:00:10.042500Z\","
			+ "    \"labels\": { \"db.name\": \"appdb\", \"query_hash\": \"d096a9f08a7c1c00\", \"database_id\": \"proj-1:pg-inst-1\" }"
			+ "  },"
			+ "  {"
			+ "    \"spanId\": \"1002\","
			+ "    \"parentSpanId\": \"1001\","
			+ "    \"name\": \"Index Scan on orders_cust_idx\","
			+ "    \"startTime\": \"2026-11-26T09:00:10.001Z\","
			+ "    \"endTime\":   \"2026-11-26T09:00:10.041000Z\","
			+ "    \"labels\": { \"rows\": \"15\", \"shared_hit_blocks\": \"12\" }"
			+ "  }"
			+ "]"
			+ "} ] }";

		final int[] traceHttpStatus = { 200 };
		final String[] traceHttpBody = { tracesJson };
		java.util.List<String> requestedUrls = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

		GcpHttpClient mockHttp = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			requestedUrls.add(url);
			if (url.contains("sqladmin.googleapis.com"))
				return new GcpHttpClient.Response(200, sqlAdminJson);
			if (url.contains("monitoring.googleapis.com") && url.contains("perquery"))
				return new GcpHttpClient.Response(200, perQueryJson);
			if (url.contains("cloudtrace.googleapis.com"))
				return new GcpHttpClient.Response(traceHttpStatus[0], traceHttpBody[0]);
			return new GcpHttpClient.Response(200, "{}");
		});
		GcpCredentialsHelper stubCreds = new GcpCredentialsHelper("")
		{
			@Override public synchronized String getAccessToken() { return "fake-token"; }
		};

		CloudConfig cfg = new CloudConfig(CloudProvider.GCP, "proj-1", "europe-north1", "pg-inst-1", "");
		GcpTraceClient client = new GcpTraceClient(cfg, stubCreds, mockHttp);

		// 1. Happy path: 200 OK with view=COMPLETE, parent->child span tree, query_hash, and raw JSON dump
		java.io.ByteArrayOutputStream baos1 = new java.io.ByteArrayOutputStream();
		assertTrue(client.listCloudSqlTraces(5, "label:query_hash", new java.io.PrintStream(baos1)));
		String out1 = baos1.toString();
		assertTrue(requestedUrls.stream().anyMatch(u -> u.contains("cloudtrace.googleapis.com/v1/projects/proj-1/traces?view=COMPLETE") && u.contains("filter=label%3Aquery_hash")));
		assertTrue(out1.contains("queryInsightsEnabled:   true"));
		assertTrue(out1.contains("queryPlansPerMinute:    20"));
		assertTrue(out1.contains("query_hash=d096a9f08a7c1c00"));
		assertTrue(out1.contains("Trace #1: traceId=abcdef0123456789abcdef0123456789  spans=2"));
		assertTrue(out1.contains("[spanId=1001, kind=RPC_SERVER, 42.50 ms] \"SELECT orders\""));
		assertTrue(out1.contains("[spanId=1002, parent=1001, 40.00 ms] \"Index Scan on orders_cust_idx\""));
		assertTrue(out1.contains("Raw JSON Sample (1 complete trace verbatim)"));

		// 2. HTTP 403 SERVICE_DISABLED -> returns false and prints gcloud services enable hint
		traceHttpStatus[0] = 403;
		traceHttpBody[0]   = "{\"error\":{\"code\":403,\"message\":\"Cloud Trace API has not been used in project proj-1 before or it is disabled.\",\"details\":[{\"reason\":\"SERVICE_DISABLED\"}]}}";
		java.io.ByteArrayOutputStream baos2 = new java.io.ByteArrayOutputStream();
		assertFalse(client.listCloudSqlTraces(5, null, new java.io.PrintStream(baos2)));
		assertTrue(baos2.toString().contains("gcloud services enable cloudtrace.googleapis.com --project=proj-1"));

		// 3. HTTP 403 PERMISSION_DENIED -> returns false and prints roles/cloudtrace.user hint
		traceHttpBody[0] = "{\"error\":{\"code\":403,\"status\":\"PERMISSION_DENIED\",\"message\":\"Permission 'cloudtrace.traces.list' denied\"}}";
		java.io.ByteArrayOutputStream baos3 = new java.io.ByteArrayOutputStream();
		assertFalse(client.listCloudSqlTraces(5, null, new java.io.PrintStream(baos3)));
		assertTrue(baos3.toString().contains("roles/cloudtrace.user"));
	}
}

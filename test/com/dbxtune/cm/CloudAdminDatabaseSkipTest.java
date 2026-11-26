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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.cm;

import java.sql.SQLException;

import com.dbxtune.pcs.ObjectLookupQueueEntry;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.pcs.inspection.ObjectLookupInspectorMySql;
import com.dbxtune.pcs.inspection.ObjectLookupInspectorOracle;
import com.dbxtune.pcs.inspection.ObjectLookupInspectorPostgres;
import com.dbxtune.pcs.inspection.ObjectLookupInspectorSqlServer;

/**
 * Self-contained test suite verifying that managed cloud admin databases/schemas
 * (GCP Cloud SQL, AlloyDB, AWS RDS, Azure, OCI) and dynamically HBA-rejected
 * databases are skipped across catalog iterators and DDL lookup inspectors.
 */
public class CloudAdminDatabaseSkipTest
{
	private static void assertTrue(String msg, boolean cond)
	{
		if (!cond)
			throw new AssertionError("Assertion failed: " + msg);
	}

	private static void assertFalse(String msg, boolean cond)
	{
		if (cond)
			throw new AssertionError("Assertion failed (expected false): " + msg);
	}

	public static void testPostgresManagedAdminAndDynamicSkipDatabases()
	{
		CounterSampleCatalogIteratorPostgres.closeConnPool();
		try
		{
			for (String adminDb : new String[] { "cloudsqladmin", "alloydbadmin", "alloydbmetadata", "rdsadmin", "azure_maintenance", "azure_sys" })
			{
				assertTrue("Expected " + adminDb + " to be skipped", CounterSampleCatalogIteratorPostgres.isSkippedDatabase(adminDb));
				assertTrue("Expected SQL_SKIP_MANAGED_SERVICE_ADMIN_DBS to contain " + adminDb,
						CounterSampleCatalogIteratorPostgres.SQL_SKIP_MANAGED_SERVICE_ADMIN_DBS.contains("'" + adminDb + "'"));

				try
				{
					CounterSampleCatalogIteratorPostgres.getConnection(null, null, adminDb);
					throw new AssertionError("Expected getConnection to throw SQLException for skipped database: " + adminDb);
				}
				catch (SQLException expected)
				{
					assertTrue("Expected skip list message", expected.getMessage().contains("skip list"));
				}
			}

			// Templates and blank names are skipped, normal databases (including one starting with 'template_') are allowed
			assertTrue("null skipped", CounterSampleCatalogIteratorPostgres.isSkippedDatabase(null));
			assertTrue("empty skipped", CounterSampleCatalogIteratorPostgres.isSkippedDatabase(""));
			assertTrue("template0 skipped", CounterSampleCatalogIteratorPostgres.isSkippedDatabase("template0"));
			assertTrue("template1 skipped", CounterSampleCatalogIteratorPostgres.isSkippedDatabase("template1"));
			assertFalse("postgres allowed", CounterSampleCatalogIteratorPostgres.isSkippedDatabase("postgres"));
			assertFalse("app_db allowed", CounterSampleCatalogIteratorPostgres.isSkippedDatabase("app_db"));
			assertFalse("template_service allowed", CounterSampleCatalogIteratorPostgres.isSkippedDatabase("template_service"));

			// Dynamic HBA skip list is honored by both isSkippedDatabase() and getConnection()
			assertTrue("first add returns true", CounterSampleCatalogIteratorPostgres.addSkippedDatabase("hba_blocked_db"));
			assertFalse("duplicate add returns false", CounterSampleCatalogIteratorPostgres.addSkippedDatabase("hba_blocked_db"));
			assertTrue("hba_blocked_db skipped", CounterSampleCatalogIteratorPostgres.isSkippedDatabase("hba_blocked_db"));

			try
			{
				CounterSampleCatalogIteratorPostgres.getConnection(null, null, "hba_blocked_db");
				throw new AssertionError("Expected getConnection to throw SQLException for dynamically skipped database");
			}
			catch (SQLException expected)
			{
				assertTrue("Expected skip list message", expected.getMessage().contains("skip list"));
			}
		}
		finally
		{
			CounterSampleCatalogIteratorPostgres.closeConnPool();
		}
	}

	public static void testPostgresInspectorSkipsAdminAndDynamicSkipDatabases()
	{
		CounterSampleCatalogIteratorPostgres.closeConnPool();
		try
		{
			ObjectLookupInspectorPostgres inspector = new ObjectLookupInspectorPostgres();

			for (String adminDb : new String[] { "cloudsqladmin", "alloydbadmin", "alloydbmetadata", "rdsadmin", "azure_maintenance", "azure_sys" })
			{
				ObjectLookupQueueEntry entry = new ObjectLookupQueueEntry(adminDb, "public.some_table", "test", null, 0);
				assertFalse("Inspector should reject " + adminDb, inspector.allowInspection(entry));
			}

			CounterSampleCatalogIteratorPostgres.addSkippedDatabase("custom_hba_db");
			assertFalse("Inspector should reject custom_hba_db",
					inspector.allowInspection(new ObjectLookupQueueEntry("custom_hba_db", "public.orders", "test", null, 0)));

			// Normal database and statement cache entries remain allowed
			assertTrue("app_db allowed", inspector.allowInspection(new ObjectLookupQueueEntry("app_db", "public.orders", "test", null, 0)));
			ObjectLookupQueueEntry stmtEntry = new ObjectLookupQueueEntry(PersistentCounterHandler.STATEMENT_CACHE_NAME, "12345", "CmErrorLog|plan", null, 0);
			assertTrue("statement cache allowed", inspector.allowInspection(stmtEntry));
			assertTrue("statement cache marked", stmtEntry.isStatementCacheEntry());
		}
		finally
		{
			CounterSampleCatalogIteratorPostgres.closeConnPool();
		}
	}

	public static void testSqlServerOracleMySqlInspectorsSkipCloudAdminObjects()
	{
		// SQL Server
		ObjectLookupInspectorSqlServer sqlServerInspector = new ObjectLookupInspectorSqlServer();
		for (String adminDb : new String[] { "cloudsqladmin", "CLOUDSQLADMIN", "rdsadmin", "rdsadmin_ReportServer", "rdsadmin_ReportServerTempDB" })
		{
			assertTrue("Expected SQL Server admin db: " + adminDb, CounterSampleCatalogIteratorSqlServer.isManagedServiceAdminDb(adminDb));
			assertFalse("SQL Server inspector should reject table in " + adminDb,
					sqlServerInspector.allowInspection(new ObjectLookupQueueEntry(adminDb, "dbo.some_table", "test", null, 0)));
			assertFalse("SQL Server inspector should reject plan in " + adminDb,
					sqlServerInspector.allowInspection(new ObjectLookupQueueEntry(adminDb, "0x06000500", "test", null, 0)));
		}
		assertFalse("app_db not admin", CounterSampleCatalogIteratorSqlServer.isManagedServiceAdminDb("app_db"));
		assertTrue("app_db allowed", sqlServerInspector.allowInspection(new ObjectLookupQueueEntry("app_db", "dbo.orders", "test", null, 0)));

		// Oracle
		ObjectLookupInspectorOracle oracleInspector = new ObjectLookupInspectorOracle();
		assertFalse("RDSADMIN rejected", oracleInspector.allowInspection(new ObjectLookupQueueEntry("ORCL", "RDSADMIN.RDS_SYS_UTIL", "test", null, 0)));
		assertFalse("C##CLOUD$SERVICE rejected", oracleInspector.allowInspection(new ObjectLookupQueueEntry("ORCL", "C##CLOUD$SERVICE.DBMS_CLOUD", "test", null, 0)));
		assertTrue("APPUSER allowed", oracleInspector.allowInspection(new ObjectLookupQueueEntry("ORCL", "APPUSER.ORDERS", "test", null, 0)));

		// MySQL
		ObjectLookupInspectorMySql mySqlInspector = new ObjectLookupInspectorMySql();
		assertFalse("mysql_innodb_cluster_metadata rejected",
				mySqlInspector.allowInspection(new ObjectLookupQueueEntry("mysql_innodb_cluster_metadata", "clusters", "test", null, 0)));
		assertFalse("__recycle_bin__ rejected",
				mySqlInspector.allowInspection(new ObjectLookupQueueEntry("__recycle_bin__", "some_table", "test", null, 0)));
		assertTrue("app_schema allowed", mySqlInspector.allowInspection(new ObjectLookupQueueEntry("app_schema", "orders", "test", null, 0)));
	}

	public static void main(String[] args)
	{
		testPostgresManagedAdminAndDynamicSkipDatabases();
		testPostgresInspectorSkipsAdminAndDynamicSkipDatabases();
		testSqlServerOracleMySqlInspectorsSkipCloudAdminObjects();
		System.out.println("ALL CloudAdminDatabaseSkipTest checks PASSED.");
		System.exit(0);
	}
}

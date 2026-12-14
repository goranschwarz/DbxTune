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
package com.dbxtune.sql.conn.info;

import java.lang.invoke.MethodHandles;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Ver;

public class DbmsVersionInfoSqlServer
extends DbmsVersionInfo
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final long VERSION_AZURE_SQL_DB            = Ver.ver(9999, 1);
	public static final long VERSION_AZURE_SYNAPSE_ANALYTICS = Ver.ver(9999, 2);
	public static final long VERSION_AZURE_MANAGED_INSTANCE  = Ver.ver(9999, 3);

	// isAzureXxx(versionNum) -- extract only the FIRST part of the version number 9999 0# 00 YYYY MMDD
	//                                                                             ^^^^ ^^               <<<--- high part of number represents 9999=Azure, 01=DB, 02=Synapse, 03=ManagedInstance
	//                                                                                        ^^^^ ^^^^  <<<--- build day of the Azure version in: Year(4) Month(2) Day(2)
	public static boolean isAzureDb              (long versionNumber) { return ((versionNumber / 1_0000_0000L)*1_0000_0000L) == VERSION_AZURE_SQL_DB; }
	public static boolean isAzureSynapseAnalytics(long versionNumber) { return ((versionNumber / 1_0000_0000L)*1_0000_0000L) == VERSION_AZURE_SYNAPSE_ANALYTICS; }
	public static boolean isAzureManagedInstance (long versionNumber) { return ((versionNumber / 1_0000_0000L)*1_0000_0000L) == VERSION_AZURE_MANAGED_INSTANCE; }


	private Boolean _isAzureDb               = null;
	private Boolean _isAzureSynapseAnalytics = null;
	private Boolean _isAzureManagedInstance  = null;

	public DbmsVersionInfoSqlServer(DbxConnection conn)
	{
		super(conn);
		create(conn);
	}

	public DbmsVersionInfoSqlServer(long longVersion)
	{
		super(null);

		setLongVersion(longVersion);
		setAzureDb              (false);
		setAzureSynapseAnalytics(false);
		setAzureManagedInstance (false);
	}

	/**
	 * Do the work in here
	 */
	private void create(DbxConnection conn)
	{
		if (conn == null || isAnyAzure())
			return;

		// Detect managed cloud SQL Server services (GCP Cloud SQL, AWS RDS)
		// which report standard EngineEdition (Standard/Enterprise/Express) rather than Azure editions.
		String sql = ""
				+ "SELECT \n"
				+ "    is_gcp = CASE WHEN DB_ID('cloudsqladmin') IS NOT NULL OR SUSER_ID('CustomerDbRootRole') IS NOT NULL THEN 1 ELSE 0 END, \n"
				+ "    is_aws = CASE WHEN DB_ID('rdsadmin')      IS NOT NULL                                                THEN 1 ELSE 0 END \n"
				+ "";
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			if (rs.next())
			{
				_isGcpManagedDbms = (rs.getInt(1) == 1);
				_isAwsManagedDbms = (rs.getInt(2) == 1);
			}
		}
		catch (SQLException ex)
		{
			_logger.debug("Problem detecting managed cloud SQL Server (GCP Cloud SQL / AWS RDS). Caught: " + ex);
		}
	}

	public void    setAzureDb              (Boolean b) { _isAzureDb               = b; }
	public void    setAzureSynapseAnalytics(Boolean b) { _isAzureSynapseAnalytics = b; }
	public void    setAzureManagedInstance (Boolean b) { _isAzureManagedInstance  = b; }
	public void    setGcpCloudSql          (boolean b) { _isGcpManagedDbms        = b; }
	public void    setAwsRds               (boolean b) { _isAwsManagedDbms        = b; }


	public boolean  isOnPrem()                { return ! isCloudManagedDbms(); }
	public boolean  isAnyAzure()              { return (isAzureDb() || isAzureManagedInstance() || isAzureSynapseAnalytics()); }
	public boolean  isGcpCloudSql()           { return isGcpManagedDbms(); }
	public boolean  isAwsRds()                { return isAwsManagedDbms(); }

	@Override
	public boolean  isAzureManagedDbms()      { return isAnyAzure(); }

	public boolean  isAzureDb()               { return _isAzureDb               != null ? _isAzureDb               : isAzureDb              (_conn.getDbmsVersionNumber()); }
	public boolean  isAzureSynapseAnalytics() { return _isAzureSynapseAnalytics != null ? _isAzureSynapseAnalytics : isAzureSynapseAnalytics(_conn.getDbmsVersionNumber()); }
	public boolean  isAzureManagedInstance()  { return _isAzureManagedInstance  != null ? _isAzureManagedInstance  : isAzureManagedInstance (_conn.getDbmsVersionNumber()); }

	@Override
	public String toString()
	{
		return super.toString() + "[longVer=" + getLongVersion() + ", isAzureDb=" + isAzureDb() + ", isAzureSynapseAnalytics=" + isAzureSynapseAnalytics() + ", isAzureManagedInstance=" + isAzureManagedInstance() + ", isGcpCloudSql=" + isGcpCloudSql() + ", isAwsRds=" + isAwsRds() + "]";
	}
}

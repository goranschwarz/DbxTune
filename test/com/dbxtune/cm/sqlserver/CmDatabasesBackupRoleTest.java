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
package com.dbxtune.cm.sqlserver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.dbxtune.backup.BackupCheck;
import com.dbxtune.cm.CmSettingsHelper.ValidationException;
import com.dbxtune.cm.CmSummaryAbstract.ServerRole;
import com.dbxtune.utils.Configuration;

/** Old backups in an Availability Group: checked per database, on the replica where the backups are expected */
public class CmDatabasesBackupRoleTest
{
	private Configuration _savedConf;
	private Configuration _conf;

	@Before
	public void before()
	{
		_savedConf = Configuration.getInstance(Configuration.USER_TEMP);
		_conf      = new Configuration();
		Configuration.setInstance(Configuration.USER_TEMP, _conf);
	}

	@After
	public void after()
	{
		Configuration.setInstance(Configuration.USER_TEMP, _savedConf);
	}

	private static void check(String agRole, boolean full, boolean log)
	{
		ServerRole role = CmDatabases.getDatabaseRole(agRole);
		assertEquals("full, ag_role=" + agRole, full, BackupCheck.isAgeCheckedFor(role));
		assertEquals("log, ag_role="  + agRole, log , BackupCheck.isLogAgeCheckedFor(role));
	}

	@Test
	public void roleOfADatabase()
	{
		assertEquals(ServerRole.PRIMARY   , CmDatabases.getDatabaseRole("PRIMARY"));
		assertEquals(ServerRole.STANDBY   , CmDatabases.getDatabaseRole("SECONDARY"));
		assertEquals(ServerRole.STANDALONE, CmDatabases.getDatabaseRole(null));
		assertEquals(ServerRole.STANDALONE, CmDatabases.getDatabaseRole(""));
		assertEquals(ServerRole.UNKNOWN   , CmDatabases.getDatabaseRole("RESOLVING"));
	}

	@Test
	public void defaultIsPrimaryForAllBackups()
	{
		check("PRIMARY"  , true , true);
		check("SECONDARY", false, false);
		check("RESOLVING", true , true);
		check(null       , true , true);
	}

	@Test
	public void blankLogSettingFollowsTheOther()
	{
		_conf.setProperty(BackupCheck.PROPKEY_onRole, "standby");
		check("PRIMARY"  , false, false);
		check("SECONDARY", true , true);
		check(null       , true , true);

		_conf.setProperty(BackupCheck.PROPKEY_onRole_log, "not-a-role");
		check("PRIMARY"  , false, false);
	}

	@Test
	public void fullOnPrimaryAndLogOnSecondary()
	{
		_conf.setProperty(BackupCheck.PROPKEY_onRole_log, "standby");
		check("PRIMARY"  , true , false);
		check("SECONDARY", false, true);
		check(null       , true , true);
	}

	@Test
	public void anyChecksEveryReplica()
	{
		_conf.setProperty(BackupCheck.PROPKEY_onRole, "any");
		check("PRIMARY"  , true, true);
		check("SECONDARY", true, true);
	}

	@Test
	public void validators() throws Exception
	{
		assertTrue(new BackupCheck.OnRoleLogInputValidator().isValid(null, ""));
		assertTrue(new BackupCheck.OnRoleLogInputValidator().isValid(null, "Standby"));
		assertFalse(isValid(new BackupCheck.OnRoleLogInputValidator(), "secondary"));
		assertFalse(isValid(new BackupCheck.OnRoleInputValidator(), ""));
	}

	private static boolean isValid(BackupCheck.OnRoleInputValidator v, String val)
	{
		try { return v.isValid(null, val); } catch (ValidationException ex) { return false; }
	}
}

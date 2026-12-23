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
package com.dbxtune.pcs.report.content;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.StringWriter;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.dbxtune.backup.BackupCatalog;
import com.dbxtune.backup.BackupCatalog.AccessStatus;
import com.dbxtune.backup.BackupCatalog.BackupRun;
import com.dbxtune.backup.BackupCheck;
import com.dbxtune.cm.CmSettingsHelper.ValidationException;
import com.dbxtune.cm.CmSummaryAbstract.ServerRole;
import com.dbxtune.pcs.BackupHistoryExtractor;
import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;

/** Missing or old backups are only reported on the server where backups are expected (primary / standby), a failed backup always is */
public class BackupHistoryServerRoleTest
{
	private Configuration _savedConf;
	private Configuration _conf;
	private DbxConnection _conn;

	@Before
	public void before() throws Exception
	{
		_savedConf = Configuration.getInstance(Configuration.USER_TEMP);
		_conf      = new Configuration();
		Configuration.setInstance(Configuration.USER_TEMP, _conf);
		_conn = DbxConnection.createDbxConnection(DriverManager.getConnection("jdbc:h2:mem:"));
	}

	@After
	public void after() throws Exception
	{
		_conn.close();
		Configuration.setInstance(Configuration.USER_TEMP, _savedConf);
	}

	private static BackupCatalog catalog(AccessStatus access)
	{
		BackupCatalog cat = new BackupCatalog("USER_DEFINED", "", "test");
		cat.setAccess(access, 0, "the message", "", "");
		return cat;
	}

	private static BackupCatalog cloud()
	{
		BackupCatalog cat = new BackupCatalog("GCP", "proj", "inst");
		cat.setAccess(AccessStatus.OK, 200, "", "", "");
		return cat;
	}

	private static BackupCatalog add(BackupCatalog cat, String status, int ageHours)
	{
		BackupRun run = new BackupRun();
		run.setId(status + ageHours);
		run.setStatus(status);
		run.setBackupKind("full");
		run.setStartTime(new Timestamp(System.currentTimeMillis() - ageHours * 3_600_000L - 60_000));
		run.setEndTime  (new Timestamp(System.currentTimeMillis() - ageHours * 3_600_000L - 30_000));
		cat.getRuns().add(run);
		return cat;
	}

	/** Through the real recording tables */
	private BackupHistory report(BackupCatalog cat, ServerRole role) throws Exception
	{
		BackupHistoryExtractor.write(_conn, cat, role);
		return read();
	}

	private BackupHistory read()
	{
		BackupHistory entry = new BackupHistory(null, "Postgres");
		entry.create(_conn, "SRV", null, null);
		return entry;
	}

	private static String text(BackupHistory entry) throws Exception
	{
		StringWriter sw = new StringWriter();
		entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
		return sw.toString();
	}

	@Test
	public void testIsAgeChecked_roleAndSetting()
	{
		String[]    settings = { null , "primary", "standby", "any", " Standby ", "nonsense" };
		boolean[]   primary  = { true , true     , false    , true , false      , true       };
		boolean[]   standby  = { false, false    , true     , true , true       , false      };
		for (int i = 0; i < settings.length; i++)
		{
			if (settings[i] != null)
				_conf.setProperty(BackupCheck.PROPKEY_onRole, settings[i]);
			assertEquals("primary, setting=" + settings[i], primary[i], BackupCheck.isAgeCheckedFor(ServerRole.PRIMARY));
			assertEquals("standby, setting=" + settings[i], standby[i], BackupCheck.isAgeCheckedFor(ServerRole.STANDBY));
			assertTrue(BackupCheck.isAgeCheckedFor(ServerRole.STANDALONE));
			assertTrue(BackupCheck.isAgeCheckedFor(ServerRole.UNKNOWN));
		}
	}

	@Test
	public void testOldBackup() throws Exception
	{
		assertEquals(IssueLevel.WARNING, report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.PRIMARY).getIssueLevel());
		assertEquals(IssueLevel.WARNING, report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.UNKNOWN).getIssueLevel());

		BackupHistory standby = report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.STANDBY);
		assertEquals(IssueLevel.NONE, standby.getIssueLevel());
		assertEquals("", standby.getIssueReason());
		assertTrue(text(standby).contains("<b>standby</b>"));
		assertTrue(standby.getLlmDigest().contains("server role: STANDBY"));

		_conf.setProperty(BackupCheck.PROPKEY_onRole, BackupCheck.ON_STANDBY);
		assertEquals(IssueLevel.WARNING, report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.STANDBY).getIssueLevel());
		BackupHistory primary = report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.PRIMARY);
		assertEquals(IssueLevel.NONE, primary.getIssueLevel());
		assertTrue(text(primary).contains("<b>not a standby</b>"));
	}

	@Test
	public void testNoBackup_oldFullBackup_noTool() throws Exception
	{
		assertEquals(IssueLevel.WARNING, report(catalog(AccessStatus.OK), ServerRole.PRIMARY).getIssueLevel());
		assertEquals(IssueLevel.NONE,    report(catalog(AccessStatus.OK), ServerRole.STANDBY).getIssueLevel());

		_conf.setProperty("CmBackupStatus.alarm.system.if.LastFullBackupAgeInHours.gt", "50");
		assertEquals(IssueLevel.WARNING, report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.PRIMARY).getIssueLevel());
		assertEquals(IssueLevel.NONE,    report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.STANDBY).getIssueLevel());

		assertEquals(IssueLevel.FYI,     report(catalog(AccessStatus.NOT_SUPPORTED), ServerRole.PRIMARY).getIssueLevel());
		assertEquals(IssueLevel.NONE,    report(catalog(AccessStatus.NOT_SUPPORTED), ServerRole.STANDBY).getIssueLevel());
	}

	@Test
	public void testStandby_failedAndNoAccessAreStillReported() throws Exception
	{
		BackupHistory failed = report(add(catalog(AccessStatus.OK), "FAILED", 2), ServerRole.STANDBY);
		assertEquals(IssueLevel.WARNING, failed.getIssueLevel());
		assertEquals("the latest backup FAILED", failed.getIssueReason());

		assertEquals(IssueLevel.WARNING, report(catalog(AccessStatus.NO_ACCESS), ServerRole.STANDBY).getIssueLevel());
	}

	@Test
	public void testCloud_disabledBackupsAndPitr() throws Exception
	{
		for (ServerRole role : new ServerRole[] {ServerRole.PRIMARY, ServerRole.STANDBY})
		{
			boolean isPrimary = role == ServerRole.PRIMARY;

			BackupCatalog disabled = cloud();
			disabled.setBackupsEnabled(false);
			assertEquals(isPrimary ? IssueLevel.WARNING : IssueLevel.NONE, report(disabled, role).getIssueLevel());

			BackupCatalog noPitr = add(cloud(), "SUCCESSFUL", 2);
			noPitr.setBackupsEnabled(true);
			noPitr.setPitrEnabled(false);
			assertEquals(isPrimary ? IssueLevel.FYI : IssueLevel.NONE, report(noPitr, role).getIssueLevel());
		}
	}

	@Test
	public void testRecordingWithoutServerRole_isChecked() throws Exception
	{
		report(add(catalog(AccessStatus.OK), "SUCCESSFUL", 100), ServerRole.STANDBY);
		try (Statement stmnt = _conn.createStatement())
		{
			stmnt.executeUpdate(_conn.quotifySqlString("alter table [backup_history].[backup_status] drop column [server_role]"));
		}
		BackupHistory old = read();
		assertFalse(old.hasProblem());
		assertEquals(IssueLevel.WARNING, old.getIssueLevel());
	}

	@Test(expected = ValidationException.class)
	public void testValidator() throws Exception
	{
		BackupCheck.OnRoleInputValidator v = new BackupCheck.OnRoleInputValidator();
		assertTrue(v.isValid(null, "standby"));
		v.isValid(null, "secondary");
	}
}

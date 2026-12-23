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

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.content.IReportEntry.MessageType;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;

/** The 'for' and 'skip' server filters: servers known to have no backups are not flagged in the Daily Summary Report */
public class BackupHistoryIssueFilterTest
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
		exec("create schema [backup_history]");
		exec("create table [backup_history].[backup_status]([extract_time] timestamp, [provider] varchar(20), [project_id] varchar(255), [instance_id] varchar(255), "
				+ "[access_status] varchar(20), [message] varchar(4000), [required_permission] varchar(255), [required_role] varchar(255), [principal] varchar(255), "
				+ "[config_message] varchar(4000), [tool_command] varchar(4000), [detected_from] varchar(255), [tool_problems] varchar(4000))");
	}

	@After
	public void after() throws Exception
	{
		_conn.close();
		Configuration.setInstance(Configuration.USER_TEMP, _savedConf);
	}

	private void exec(String sql) throws Exception
	{
		try (Statement stmnt = _conn.createStatement())
		{
			stmnt.executeUpdate(_conn.quotifySqlString(sql));
		}
	}

	private BackupHistory create(String srvName, String accessStatus) throws Exception
	{
		exec("delete from [backup_history].[backup_status]");
		exec("insert into [backup_history].[backup_status]([extract_time], [provider], [access_status], [message]) values(current_timestamp, 'PGBACKREST', '" + accessStatus + "', 'the message')");
		BackupHistory entry = new BackupHistory(null, "Postgres");
		entry.create(_conn, srvName, null, null);
		return entry;
	}

	private static String text(BackupHistory entry) throws Exception
	{
		StringWriter sw = new StringWriter();
		entry.writeMessageText(sw, MessageType.FULL_MESSAGE);
		return sw.toString();
	}

	@Test
	public void testDefault_isFlagged() throws Exception
	{
		BackupHistory noTool = create("PG_DEV_1", "NOT_SUPPORTED");
		assertEquals(IssueLevel.FYI, noTool.getIssueLevel());
		assertFalse(noTool.getIssueReason().isEmpty());
		assertFalse(text(noTool).contains("Not flagged"));

		assertEquals(IssueLevel.WARNING, create("PG_DEV_1", "ERROR").getIssueLevel());
	}

	@Test
	public void testSkip() throws Exception
	{
		_conf.setProperty(BackupHistory.PROPKEY_issueSkipSrv, ".*_DEV_.*");

		for (String accessStatus : new String[] {"NOT_SUPPORTED", "ERROR"})
		{
			BackupHistory dev = create("PG_DEV_1", accessStatus);
			assertEquals(IssueLevel.NONE, dev.getIssueLevel());
			assertEquals("", dev.getIssueReason());
			assertTrue(dev.getLlmDigest().contains("not flagged"));
			assertTrue(text(dev).contains("Not flagged"));
			assertTrue("The section still says what was found", text(dev).contains("the message"));
		}

		assertEquals(IssueLevel.FYI,     create("PG_PROD_1", "NOT_SUPPORTED").getIssueLevel());
		assertEquals(IssueLevel.WARNING, create("PG_PROD_1", "ERROR").getIssueLevel());
	}

	@Test
	public void testFor_thenSkip() throws Exception
	{
		_conf.setProperty(BackupHistory.PROPKEY_issueForSrv, "PG_PROD_.*");
		assertEquals(IssueLevel.FYI,  create("PG_PROD_1", "NOT_SUPPORTED").getIssueLevel());
		assertEquals(IssueLevel.NONE, create("PG_DEV_1",  "NOT_SUPPORTED").getIssueLevel());

		_conf.setProperty(BackupHistory.PROPKEY_issueSkipSrv, "PG_PROD_2");
		assertEquals(IssueLevel.FYI,  create("PG_PROD_1", "NOT_SUPPORTED").getIssueLevel());
		assertEquals(IssueLevel.NONE, create("PG_PROD_2", "NOT_SUPPORTED").getIssueLevel());
	}
}

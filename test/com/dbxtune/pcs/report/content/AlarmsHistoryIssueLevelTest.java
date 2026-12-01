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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.sql.SQLException;
import java.sql.Types;

import org.h2.tools.SimpleResultSet;
import org.junit.Test;

import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.content.IReportEntry.IssueLevel;
import com.dbxtune.pcs.report.senders.ReportSenderToMail;

public class AlarmsHistoryIssueLevelTest
{
	private static ResultSetTableModel createAlarmCountRstm(Object[]... rows)
	throws SQLException
	{
		SimpleResultSet srs = new SimpleResultSet();
		srs.addColumn("severity",    Types.VARCHAR, 20, 0);
		srs.addColumn("alarmAction", Types.VARCHAR, 20, 0);
		srs.addColumn("cnt",         Types.INTEGER,  0, 0);
		for (Object[] row : rows)
			srs.addRow(row);
		return new ResultSetTableModel(srs, "test");
	}

	@Test
	public void testCountByIssueLevel_splitsErrorWarningFyi()
	throws SQLException
	{
		ResultSetTableModel rstm = createAlarmCountRstm(
				new Object[] { "ERROR",   "ALARM",  2 },
				new Object[] { "WARNING", "ALARM",  5 },
				new Object[] { "WARNING", null,     1 }, // older recordings without alarmAction -> WARNING
				new Object[] { "ERROR",   "REPORT", 3 }, // action=REPORT -> FYI regardless of severity
				new Object[] { "WARNING", "REPORT", 4 }, // action=REPORT -> FYI
				new Object[] { "INFO",    "ALARM",  7 }  // INFO -> FYI
		);

		int[] counts = AlarmsHistory.countByIssueLevel(rstm);
		assertArrayEquals(new int[] { 2, 6, 14, 0 }, counts);
	}

	@Test
	public void testCountByIssueLevel_acceptedIsNotCounted()
	throws SQLException
	{
		ResultSetTableModel rstm = createAlarmCountRstm(
				new Object[] { "INFO",    "ACCEPTED", 9 }, // accepted INFO -> ACCEPTED, not FYI
				new Object[] { "WARNING", "ACCEPTED", 2 }, // accepted WARNING -> ACCEPTED, not WARNING
				new Object[] { "WARNING", "REPORT",   1 }  // REPORT -> FYI (as before)
		);
		assertArrayEquals(new int[] { 0, 0, 1, 11 }, AlarmsHistory.countByIssueLevel(rstm));

		// Only accepted
		rstm = createAlarmCountRstm(new Object[] { "INFO", "ACCEPTED", 3 });
		assertArrayEquals(new int[] { 0, 0, 0, 3 }, AlarmsHistory.countByIssueLevel(rstm));
	}

	@Test
	public void testIssueReason_accepted()
	{
		assertEquals(
				"3 ACCEPTED alarm(s) (not counted)",
				AlarmsHistory.issueReason(new int[] { 0, 0, 0, 3 }, "raised", 3));

		assertEquals(
				"1 WARNING alarm(s) raised, 2 FYI alarm(s) (INFO, or action REPORT), 3 ACCEPTED alarm(s) (not counted)",
				AlarmsHistory.issueReason(new int[] { 0, 1, 2, 3 }, "raised", 6));

		assertEquals(
				"2 alarm cancel(s), of alarms raised before the report period, 3 ACCEPTED alarm(s) (not counted)",
				AlarmsHistory.issueReason(new int[] { 0, 0, 0, 3 }, "raised", 5));
	}

	@Test
	public void testIssueReason_warningOnlyAndCombined()
	{
		assertEquals(
				"3 WARNING alarm(s) raised",
				AlarmsHistory.issueReason(new int[] { 0, 3, 0, 0 }, "raised", 3));

		assertEquals(
				"1 ERROR + 2 WARNING alarm(s) raised, 5 FYI alarm(s) (INFO, or action REPORT)",
				AlarmsHistory.issueReason(new int[] { 1, 2, 5, 0 }, "raised", 8));

		assertEquals(
				"4 alarm cancel(s), of alarms raised before the report period",
				AlarmsHistory.issueReason(new int[] { 0, 0, 0, 0 }, "raised", 4));
	}

	@Test
	public void testEnumOrderingAndLegacyDefault()
	{
		assertTrue(IssueLevel.NONE.compareTo(IssueLevel.FYI)     < 0);
		assertTrue(IssueLevel.FYI.compareTo(IssueLevel.WARNING)  < 0);
		assertTrue(IssueLevel.WARNING.compareTo(IssueLevel.ERROR) < 0);

		ReportEntryAbstract legacyEntry = new ReportEntryAbstract(null)
		{
			@Override public boolean hasIssueToReport()                                                                { return true; }
			@Override public String  getSubject()                                                                      { return "test"; }
			@Override public boolean hasMinimalMessageText()                                                           { return false; }
			@Override public boolean hasShortMessageText()                                                             { return false; }
			@Override public void    writeMessageText(java.io.Writer w, MessageType m)                                 {}
			@Override public void    create(com.dbxtune.sql.conn.DbxConnection c, String s, com.dbxtune.utils.Configuration p, com.dbxtune.utils.Configuration l) {}
		};
		assertEquals(IssueLevel.WARNING, legacyEntry.getIssueLevel());

		assertTrue(ReportStatus.levelBadge(IssueLevel.WARNING).contains("#e8710a"));
		assertTrue(ReportStatus.levelBadge(IssueLevel.WARNING).contains("WARNING"));
		assertTrue(ReportStatus.levelBadge(IssueLevel.ERROR).contains("#dc3545"));
		assertTrue(ReportStatus.levelBadge(IssueLevel.ERROR).contains("ERROR"));

		assertEquals("Daily Report 🟠 for: ${srvName}", ReportSenderToMail.DEFAULT_subjectWarningTemplate);
		assertEquals("Daily Report 🔴 for: ${srvName}", ReportSenderToMail.DEFAULT_subjectTemplate);
		assertEquals("Daily Report ℹ️ for: ${srvName}", ReportSenderToMail.DEFAULT_subjectFyiTemplate);
		assertEquals("Daily Report ✅ for: ${srvName}", ReportSenderToMail.DEFAULT_subjectNtrTemplate);
	}
}

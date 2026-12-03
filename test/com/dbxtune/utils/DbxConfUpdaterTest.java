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
package com.dbxtune.utils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import com.dbxtune.utils.DbxConfUpdater.ChangeType;
import com.dbxtune.utils.DbxConfUpdater.MergeOptions;
import com.dbxtune.utils.DbxConfUpdater.MergeResult;
import com.dbxtune.utils.DbxConfUpdater.ParsedConfFile;

/**
 * Self-contained test suite for {@link DbxConfUpdater}.
 * Can be executed directly via {@code java com.dbxtune.utils.DbxConfUpdaterTest}.
 */
public class DbxConfUpdaterTest
{
	private static void assertEquals(Object expected, Object actual)
	{
		if (!Objects.equals(expected, actual))
			throw new AssertionError("Expected <" + expected + "> but was <" + actual + ">");
	}

	/** Replace a line of the template, and fail if it is not there (the template's format changed) */
	private static String replaceOrFail(String text, String from, String to)
	{
		assertTrue(text.contains(from), "The template should contain the line '" + from + "'");
		return text.replace(from, to);
	}

	private static void assertTrue(boolean condition, String msg)
	{
		if (!condition)
			throw new AssertionError("Assertion failed: " + msg);
	}

	private static void assertFalse(boolean condition, String msg)
	{
		if (condition)
			throw new AssertionError("Assertion failed (expected false): " + msg);
	}

	private static void assertNotNull(Object obj, String msg)
	{
		if (obj == null)
			throw new AssertionError("Expected non-null: " + msg);
	}

	// -------------------------------------------------------------------------
	// 1. Real shipped templates should already be UP_TO_DATE against themselves
	// -------------------------------------------------------------------------
	public void testFreshTemplatesAreUpToDate() throws Exception
	{
		File tplDir = new File("resources/dbxcentral/scripts/conf").getAbsoluteFile();
		assertTrue(tplDir.isDirectory(), "Template directory must exist: " + tplDir);

		// ase.GENERIC.conf vs ase.GENERIC.LARGE.conf only differ in '# Last save time:' -> must be UP_TO_DATE!
		File aseGeneric = new File(tplDir, "ase.GENERIC.conf");
		File aseLarge   = new File(tplDir, "ase.GENERIC.LARGE.conf");
		MergeResult r1 = DbxConfUpdater.mergeFiles(aseGeneric, aseLarge, new MergeOptions());
		assertTrue(r1.upToDate, "Unmodified ase.GENERIC.conf should be UP_TO_DATE against ase.GENERIC.LARGE.conf");
		assertEquals(0, r1.countChanges(ChangeType.KEPT_CUSTOM, ChangeType.UNCOMMENTED_CUSTOM,
				ChangeType.COMMENTED_BY_USER, ChangeType.INSERTED_CUSTOM, ChangeType.UNMATCHED_DEPRECATED));

		// DBX_CENTRAL.conf vs itself -> UP_TO_DATE, zero customer customizations (placeholders ignored)
		File central = new File(tplDir, "DBX_CENTRAL.conf");
		MergeResult r2 = DbxConfUpdater.mergeFiles(central, central, new MergeOptions());
		assertTrue(r2.upToDate, "Unmodified DBX_CENTRAL.conf should be UP_TO_DATE against itself");
		assertEquals(0, r2.countChanges(ChangeType.KEPT_CUSTOM, ChangeType.UNCOMMENTED_CUSTOM));
	}

	// -------------------------------------------------------------------------
	// 2. Collector upgrade: preserves custom values, uncommented props, UDCs,
	//    customer '#' comments, encrypted passwords, and flags deprecated CMs
	// -------------------------------------------------------------------------
	public void testCollectorSameTierUpgradeAndIdempotency() throws Exception
	{
		File tplFile = new File("resources/dbxcentral/scripts/conf/ase.GENERIC.LARGE.conf").getAbsoluteFile();
		String tplText = new String(Files.readAllBytes(tplFile.toPath()), StandardCharsets.UTF_8);

		// Simulate an older customized customer ase.GENERIC.conf:
		//  - Missing 'CmRaSysmon' section (simulating a newly added CM in the release)
		//  - Custom sampleTime = 60 with a customer '#' note above it
		//  - Uncommented CmProcessActivity.sample.sqlText = true
		//  - Custom alarm threshold CmProcessActivity.alarm.system.enabled.cpu = false
		//  - Custom UDC udc.MyAseCheck.sql = select @@version
		//  - Real mail settings replacing fixme@fixme.com
		//  - Real encrypted password on PersistWriterJdbc.jdbcPasswd
		//  - Commented out DailySummaryReport.create (#DailySummaryReport.create = true)
		//  - Removed/deprecated CM CmOldObsolete15.persistCounters = true
		String realEncryptedPwd = Configuration.encryptPropertyValue("PersistWriterJdbc.jdbcPasswd", "TopSecretH2!");

		String oldCustomerConf = tplText
				// Remove CmRaSysmon section to simulate a new CM added in the release template
				.replaceAll("(?s)##---- BEGIN: CmRaSysmon.*?##---- END: CmRaSysmon[^\r\n]*", "")
				// Customer note + sampleTime = 60
				.replace("offline.sampleTime = 30", "# Tuned to 60s for prod batch load\noffline.sampleTime = 60")
				// Uncommented CM setting
				.replace("#CmProcessActivity.sample.sqlText = USE_DEFAULT:false", "CmProcessActivity.sample.sqlText = true")
				// Custom real mail settings
				.replace("mail.to                        = fixme@fixme.com", "mail.to = dba-team@customer.org")
				.replace("mail.smtp.hostname             = smtp.fixme.com", "mail.smtp.hostname = mailhost.customer.org")
				// Custom encrypted password
				.replaceFirst("PersistWriterJdbc\\.jdbcPasswd = .*", "PersistWriterJdbc.jdbcPasswd = " + realEncryptedPwd)
				// Customer disabled DSR by commenting it out
				.replace("DailySummaryReport.create = true", "#DailySummaryReport.create = true")
				// Add custom alarm, UDC, and an obsolete CM at the bottom
				+ "\nCmProcessActivity.alarm.system.enabled.cpu = false\n"
				+ "udc.MyAseCheck.sql = select @@version\n"
				+ "CmOldObsolete15.persistCounters = true\n";

		Path tmpDir = Files.createTempDirectory("dbxconf_test_ase");
		try
		{
			File curFile = tmpDir.resolve("ase.GENERIC.conf").toFile();
			Files.write(curFile.toPath(), oldCustomerConf.getBytes(StandardCharsets.UTF_8));

			MergeResult res = DbxConfUpdater.mergeFiles(curFile, tplFile, new MergeOptions());
			assertFalse(res.upToDate, "Old customer config missing CmRaSysmon should need update");
			assertFalse(res.tierSwitched, "LARGE -> LARGE should not switch tier");
			assertTrue(res.addedSections.stream().anyMatch(s -> s.startsWith("CmRaSysmon")),
					"Should detect CmRaSysmon as a newly added CM section");
			assertEquals(1, res.countChanges(ChangeType.UNMATCHED_DEPRECATED));
			assertTrue(res.warnings.stream().anyMatch(w -> w.contains("CmOldObsolete15")),
					"Should warn about obsolete CmOldObsolete15");

			// Write upgraded file in-place with backup
			DbxConfUpdater.writeResult(res, curFile, true);
			assertNotNull(res.backupFile, "Backup file must be created");
			assertTrue(res.backupFile.isFile(), "Backup file must exist on disk");

			ParsedConfFile upgraded = DbxConfUpdater.parseFile(curFile);
			assertEquals("60", upgraded.getActiveValue("offline.sampleTime"));
			assertEquals("true", upgraded.getActiveValue("CmProcessActivity.sample.sqlText"));
			assertEquals("dba-team@customer.org", upgraded.getActiveValue("mail.to"));
			assertEquals("mailhost.customer.org", upgraded.getActiveValue("mail.smtp.hostname"));
			// Unedited fixme@fixme.com on mail.from stays template's fixme@fixme.com (not counted as custom)
			assertEquals("fixme@fixme.com", upgraded.getActiveValue("mail.from"));
			assertEquals(realEncryptedPwd, upgraded.getActiveValue("PersistWriterJdbc.jdbcPasswd"));
			assertEquals("false", upgraded.getActiveValue("CmProcessActivity.alarm.system.enabled.cpu"));
			assertEquals("select @@version", upgraded.getActiveValue("udc.MyAseCheck.sql"));
			assertEquals("false", upgraded.getActiveValue("CmRaSysmon.persistCounters"));
			assertFalse(upgraded.activeProps.containsKey("DailySummaryReport.create"),
					"DailySummaryReport.create was commented out by customer and must stay commented out");
			assertTrue(upgraded.commentedProps.containsKey("DailySummaryReport.create"),
					"DailySummaryReport.create must remain as a commented property");

			String upgradedRaw = new String(Files.readAllBytes(curFile.toPath()), StandardCharsets.UTF_8);
			assertTrue(upgradedRaw.contains("# Tuned to 60s for prod batch load"),
					"Customer single-'#' comment above offline.sampleTime must be preserved");

			// Check section placement: UDC should be inside User Defined Counters, alarm inside CmProcessActivity
			assertEquals("User Defined Counters", upgraded.activeProps.get("udc.MyAseCheck.sql").sectionId);
			assertEquals("CmProcessActivity", upgraded.activeProps.get("CmProcessActivity.alarm.system.enabled.cpu").sectionId);

			// IDEMPOTENCY: running merge a second time on the upgraded file must report UP_TO_DATE!
			MergeResult secondRun = DbxConfUpdater.mergeFiles(curFile, tplFile, new MergeOptions());
			assertTrue(secondRun.upToDate, "Second run on already-upgraded file MUST be UP_TO_DATE");
		}
		finally
		{
			deleteRecursively(tmpDir);
		}
	}

	// -------------------------------------------------------------------------
	// 3. Tier switch (Create new SMALL config from customized LARGE config)
	// -------------------------------------------------------------------------
	public void testCreateNewConfigWithTierSwitchLargeToSmall() throws Exception
	{
		File largeTpl = new File("resources/dbxcentral/scripts/conf/ase.GENERIC.conf").getAbsoluteFile();
		File smallTpl = new File("resources/dbxcentral/scripts/conf/ase.GENERIC.SMALL.conf").getAbsoluteFile();

		String largeText = new String(Files.readAllBytes(largeTpl.toPath()), StandardCharsets.UTF_8);
		// Customize mail, sampleTime, one CM non-persist setting, and manually flip CmSpinlockSum.persistCounters = true (default in LARGE is false)
		String customLarge = largeText
				.replace("offline.sampleTime = 30", "offline.sampleTime = 45")
				.replace("mail.to                        = fixme@fixme.com", "mail.to = alerts@corp.example")
				.replace("AlarmWriterToMail.to = fixme@fixme.com", "AlarmWriterToMail.to = alerts@corp.example")
				.replace("#CmSpidWait.postponeTime = USE_DEFAULT:0", "CmSpidWait.postponeTime = 120")
				.replace("CmSpinlockSum.persistCounters = false", "CmSpinlockSum.persistCounters = true");

		Path tmpDir = Files.createTempDirectory("dbxconf_test_tier");
		try
		{
			File curFile = tmpDir.resolve("ase.GENERIC.conf").toFile();
			File outSmall = tmpDir.resolve("ase.DEV_SMALL.conf").toFile();
			Files.write(curFile.toPath(), customLarge.getBytes(StandardCharsets.UTF_8));

			// Default tier switch: SMALL's Cm*.persistCounters win, site & non-persist CM settings carry over!
			int rc = DbxConfUpdater.runCli(new String[] {
					"-c", curFile.getAbsolutePath(),
					"-t", "SMALL",
					"-T", largeTpl.getParentFile().getAbsolutePath(),
					"-o", outSmall.getAbsolutePath()
			}, new PrintStream(new ByteArrayOutputStream()), System.err);
			assertEquals(0, rc);
			assertTrue(outSmall.isFile(), "New SMALL config file must be created");

			ParsedConfFile createdSmall = DbxConfUpdater.parseFile(outSmall);
			assertEquals("SMALL", createdSmall.getActiveValue("CounterSet.template.default"));
			// In LARGE CmProcessActivity.persistCounters is true, in SMALL it is false -> must be SMALL's false!
			assertEquals("false", createdSmall.getActiveValue("CmProcessActivity.persistCounters"));
			assertEquals("false", createdSmall.getActiveValue("CmSpinlockSum.persistCounters"));
			// Site settings & non-persist CM settings carried over!
			assertEquals("45", createdSmall.getActiveValue("offline.sampleTime"));
			assertEquals("alerts@corp.example", createdSmall.getActiveValue("mail.to"));
			assertEquals("alerts@corp.example", createdSmall.getActiveValue("AlarmWriterToMail.to"));
			assertEquals("120", createdSmall.getActiveValue("CmSpidWait.postponeTime"));

			// Also check 3-way note caught that CmSpinlockSum.persistCounters was customized in LARGE
			MergeResult checkNotes = DbxConfUpdater.mergeFiles(curFile, smallTpl, new MergeOptions());
			assertTrue(checkNotes.warnings.stream().anyMatch(w -> w.contains("CmSpinlockSum.persistCounters")),
					"Should note that CmSpinlockSum.persistCounters had been customized away from LARGE default");

			// Refuses to overwrite existing --output without --force
			int rcOverwrite = DbxConfUpdater.runCli(new String[] {
					"-c", curFile.getAbsolutePath(),
					"-t", smallTpl.getAbsolutePath(),
					"-o", outSmall.getAbsolutePath()
			}, new PrintStream(new ByteArrayOutputStream()), new PrintStream(new ByteArrayOutputStream()));
			assertEquals(1, rcOverwrite);

			// With --keep-cm-persist and --force, LARGE's persistCounters are retained
			MergeOptions keepOpt = new MergeOptions();
			keepOpt.keepCmPersist = true;
			MergeResult keepRes = DbxConfUpdater.mergeFiles(curFile, smallTpl, keepOpt);
			ParsedConfFile keepParsed = DbxConfUpdater.parseString(keepRes.getMergedContent());
			assertEquals("true", keepParsed.getActiveValue("CmProcessActivity.persistCounters"));
			assertEquals("true", keepParsed.getActiveValue("CmSpinlockSum.persistCounters"));
		}
		finally
		{
			deleteRecursively(tmpDir);
		}
	}

	// -------------------------------------------------------------------------
	// 4. DBX_CENTRAL.conf upgrade (UTF-8, new LLM & MCP sections, dynamic LLM keys)
	// -------------------------------------------------------------------------
	public void testDbxCentralUpgradeAndDynamicLlmKeys() throws Exception
	{
		File centralTpl = new File("resources/dbxcentral/scripts/conf/DBX_CENTRAL.conf").getAbsoluteFile();
		String tplText = new String(Files.readAllBytes(centralTpl.toPath()), StandardCharsets.UTF_8);

		// Simulate an older DBX_CENTRAL.conf (before MCP section existed) with customer settings:
		//  - Uncommented DbxTuneCentral.web.http.port = 8090
		//  - Real ReportSenderToMail settings
		//  - Enabled LLM + custom extra provider 'groq' (dynamic keys not in template!)
		//  - Custom unknown site property at bottom
		int mcpStart = tplText.indexOf("## BEGIN: MCP - Model Context Protocol Server");
		assertTrue(mcpStart > 0, "DBX_CENTRAL.conf should contain MCP section");
		// Cut everything from the banner line right before BEGIN: MCP
		int mcpBanner = tplText.lastIndexOf("##===", mcpStart);
		// (the template is generated by DbxCentralConfTemplateWriter: "key = value" lines)
		String preMcpCentral = tplText.substring(0, mcpBanner);
		preMcpCentral = replaceOrFail(preMcpCentral, "#DbxTuneCentral.web.http.port = 8080",             "DbxTuneCentral.web.http.port = 8090");
		preMcpCentral = replaceOrFail(preMcpCentral, "ReportSenderToMail.smtp.hostname = smtp.acme.com", "ReportSenderToMail.smtp.hostname = smtp.internal.net");
		preMcpCentral = replaceOrFail(preMcpCentral, "ReportSenderToMail.to = some_name@acme.com",       "ReportSenderToMail.to = noc@internal.net");
		preMcpCentral = replaceOrFail(preMcpCentral, "#DbxCentral.llm.enabled = false",                  "DbxCentral.llm.enabled = true");
		preMcpCentral = preMcpCentral
				+ "\nDbxCentral.llm.extraProviders=groq\n"
				+ "DbxCentral.llm.groq.type=openai\n"
				+ "DbxCentral.llm.groq.url=https://api.groq.com/openai/v1\n"
				+ "my.company.owner = Site owner — the Ops team\n"   // a non-ASCII character that must survive the merge
				+ "my.company.customTag = prod-eu-1\n";

		Path tmpDir = Files.createTempDirectory("dbxconf_test_central");
		try
		{
			File curCentral = tmpDir.resolve("DBX_CENTRAL.conf").toFile();
			Files.write(curCentral.toPath(), preMcpCentral.getBytes(StandardCharsets.UTF_8));

			MergeResult res = DbxConfUpdater.mergeFiles(curCentral, centralTpl, new MergeOptions());
			assertFalse(res.upToDate, "Pre-MCP DBX_CENTRAL.conf must need update");
			assertTrue(res.addedSections.stream().anyMatch(s -> s.contains("MCP")),
					"MCP section must be reported as newly added");

			DbxConfUpdater.writeResult(res, curCentral, true);

			String mergedStr = new String(Files.readAllBytes(curCentral.toPath()), StandardCharsets.UTF_8);
			// Verify UTF-8 em-dash from MCP section survived intact
			assertTrue(mergedStr.contains("## BEGIN: MCP - Model Context Protocol Server"), "MCP section must be present");
			assertTrue(mergedStr.contains("Enable the MCP (Model Context Protocol) server"), "MCP comments must be present");
			assertTrue(mergedStr.contains("Site owner — the Ops team"), "UTF-8 em-dash must be preserved without mojibake");

			ParsedConfFile upgraded = DbxConfUpdater.parseFile(curCentral);
			assertEquals("8090", upgraded.getActiveValue("DbxTuneCentral.web.http.port"));
			assertEquals("smtp.internal.net", upgraded.getActiveValue("ReportSenderToMail.smtp.hostname"));
			assertEquals("noc@internal.net", upgraded.getActiveValue("ReportSenderToMail.to"));
			// Unedited acme.com placeholder on ReportSenderToMail.from stays template's placeholder
			assertEquals("dbxtune@acme.com", upgraded.getActiveValue("ReportSenderToMail.from"));
			assertEquals("true", upgraded.getActiveValue("DbxCentral.llm.enabled"));
			// Dynamic groq keys routed inside LLM section!
			assertEquals("groq", upgraded.getActiveValue("DbxCentral.llm.extraProviders"));
			assertEquals("https://api.groq.com/openai/v1", upgraded.getActiveValue("DbxCentral.llm.groq.url"));
			assertTrue(upgraded.activeProps.get("DbxCentral.llm.groq.url").sectionId.contains("LLM"),
					"Dynamic DbxCentral.llm.groq.* keys should be routed into LLM section");
			// Brand new active MCP keys from template are active!
			assertEquals("false", upgraded.getActiveValue("DbxTuneCentral.mcp.enabled"));
			assertEquals("168", upgraded.getActiveValue("DbxTuneCentral.mcp.maxTimeRangeHours"));
			// Extra custom key preserved in Custom / Extra Properties section
			assertEquals("prod-eu-1", upgraded.getActiveValue("my.company.customTag"));

			// Idempotency on second run!
			MergeResult res2 = DbxConfUpdater.mergeFiles(curCentral, centralTpl, new MergeOptions());
			assertTrue(res2.upToDate, "Upgraded DBX_CENTRAL.conf must be UP_TO_DATE on second run");
		}
		finally
		{
			deleteRecursively(tmpDir);
		}
	}

	// -------------------------------------------------------------------------
	// 5. Batch --check-all and --upgrade-all (including custom-named server conf!)
	// -------------------------------------------------------------------------
	public void testBatchCheckAllAndUpgradeAll() throws Exception
	{
		File tplDir = new File("resources/dbxcentral/scripts/conf").getAbsoluteFile();
		Path tmpConfDir = Files.createTempDirectory("dbxconf_test_batch");
		try
		{
			// 1. Up-to-date postgres.GENERIC.conf
			Files.copy(new File(tplDir, "postgres.GENERIC.conf").toPath(),
					tmpConfDir.resolve("postgres.GENERIC.conf"));

			// 2. Custom-named server file 'FINANCE_SQLSRV_01.conf' (no 'sqlserver.' prefix, tier MEDIUM!)
			//    Fingerprinted via DailySummaryReportSqlServerTune + CounterSet.template.default = MEDIUM
			String sqlMed = new String(Files.readAllBytes(new File(tplDir, "sqlserver.GENERIC.MEDIUM.conf").toPath()), StandardCharsets.UTF_8);
			String outdatedSqlMed = sqlMed
					.replace("offline.sampleTime = 30", "offline.sampleTime = 15")
					.replaceAll("(?s)##---- BEGIN: CmOsPs.*?##---- END: CmOsPs[^\r\n]*", "");
			Files.write(tmpConfDir.resolve("FINANCE_SQLSRV_01.conf"), outdatedSqlMed.getBytes(StandardCharsets.UTF_8));

			// 3. Unrelated custom .conf file -> should be SKIPPED gracefully, not error
			Files.write(tmpConfDir.resolve("my_custom_notes.conf"), "foo.bar = 123\n".getBytes(StandardCharsets.UTF_8));

			// Run --check-all
			ByteArrayOutputStream checkOut = new ByteArrayOutputStream();
			int rcCheck = DbxConfUpdater.runCli(new String[] {
					"--check-all",
					"-C", tmpConfDir.toFile().getAbsolutePath(),
					"-T", tplDir.getAbsolutePath()
			}, new PrintStream(checkOut), System.err);
			assertEquals(0, rcCheck);
			String checkText = checkOut.toString();
			assertTrue(checkText.contains("NEEDS_UPDATE"), "FINANCE_SQLSRV_01.conf should be marked NEEDS_UPDATE");
			assertTrue(checkText.contains("sqlserver.GENERIC.MEDIUM.conf"), "Should auto-match sqlserver.GENERIC.MEDIUM.conf");
			assertTrue(checkText.contains("SKIPPED"), "Unrelated conf should be marked SKIPPED");

			// Run --upgrade-all
			ByteArrayOutputStream upgOut = new ByteArrayOutputStream();
			int rcUpg = DbxConfUpdater.runCli(new String[] {
					"--upgrade-all",
					"-C", tmpConfDir.toFile().getAbsolutePath(),
					"-T", tplDir.getAbsolutePath()
			}, new PrintStream(upgOut), System.err);
			assertEquals(0, rcUpg);
			assertTrue(upgOut.toString().contains("UPGRADED"), "Should upgrade outdated config");

			// Verify FINANCE_SQLSRV_01.conf kept sampleTime=15 and restored CmOsPs from sqlserver.GENERIC.MEDIUM.conf
			ParsedConfFile upgradedFin = DbxConfUpdater.parseFile(tmpConfDir.resolve("FINANCE_SQLSRV_01.conf").toFile());
			assertEquals("15", upgradedFin.getActiveValue("offline.sampleTime"));
			assertTrue(upgradedFin.sections.containsKey("CmOsPs"), "CmOsPs section must be restored from MEDIUM template");
			assertEquals("false", upgradedFin.getActiveValue("CmOsPs.persistCounters"));

			// Re-run --check-all -> 0 needs update!
			ByteArrayOutputStream checkOut2 = new ByteArrayOutputStream();
			int rcCheck2 = DbxConfUpdater.runCli(new String[] {
					"--check-all",
					"-C", tmpConfDir.toFile().getAbsolutePath(),
					"-T", tplDir.getAbsolutePath()
			}, new PrintStream(checkOut2), System.err);
			assertEquals(0, rcCheck2);
			assertTrue(checkOut2.toString().contains("Needs update: 0"), "After --upgrade-all, Needs update must be 0");
		}
		finally
		{
			deleteRecursively(tmpConfDir);
		}
	}

	private static void deleteRecursively(Path root) throws Exception
	{
		if (root == null || !Files.exists(root))
			return;
		List<Path> paths = Files.walk(root).sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList());
		for (Path p : paths)
			Files.deleteIfExists(p);
	}

	// -------------------------------------------------------------------------
	// 6. A value that is just the application default ('#key = USE_DEFAULT:value' in the template) stays commented out
	// -------------------------------------------------------------------------
	public void testDefaultValueStaysCommented() throws Exception
	{
		String tpl = ""
				+ "##---- BEGIN: CmActiveStatements -- DisplayName='Active Statements'\n"
				+ "##---- Options ----\n"
				+ "CmActiveStatements.persistCounters = true\n"
				+ "#CmActiveStatements.persistCounters.abs = USE_DEFAULT:true\n"
				+ "#CmActiveStatements.postponeTime = USE_DEFAULT:0\n"
				+ "#CmActiveStatements.queryTimeout = USE_DEFAULT:20\n"
				+ "##---- Settings ----\n"
				+ "#CmActiveStatements.sample.procCallStack = USE_DEFAULT:false\n"
				+ "#CmActiveStatements.sample.example = some-example\n"
				+ "##---- Alarms ----\n"
				+ "##---- END: CmActiveStatements -- DisplayName='Active Statements'\n";
		String cur = ""
				+ "CmActiveStatements.persistCounters = true\n"
				+ "CmActiveStatements.persistCounters.abs = true\n"          // = default            -> commented
				+ "CmActiveStatements.postponeTime = 0\n"                    // = default            -> commented
				+ "CmActiveStatements.queryTimeout = USE_DEFAULT:20\n"       // USE_DEFAULT          -> commented (as before)
				+ "CmActiveStatements.sample.procCallStack = true\n"         // not the default      -> uncommented (as before)
				+ "CmActiveStatements.sample.example = some-example\n";      // not a USE_DEFAULT hint -> uncommented (as before)

		MergeResult res = DbxConfUpdater.mergeStrings(cur, tpl, new MergeOptions());
		ParsedConfFile out = DbxConfUpdater.parseString(res.getMergedContent());

		assertFalse(out.activeProps.containsKey("CmActiveStatements.persistCounters.abs"), "default value -> commented");
		assertFalse(out.activeProps.containsKey("CmActiveStatements.postponeTime"),         "default value -> commented");
		assertFalse(out.activeProps.containsKey("CmActiveStatements.queryTimeout"),         "USE_DEFAULT -> commented");
		assertTrue(res.getMergedContent().contains("#CmActiveStatements.postponeTime = USE_DEFAULT:0"), "the template line as it is");
		assertEquals("true",         out.getActiveValue("CmActiveStatements.sample.procCallStack"));
		assertEquals("some-example", out.getActiveValue("CmActiveStatements.sample.example"));

		assertEquals(2, res.countChanges(ChangeType.DEFAULT_LEFT_COMMENTED));
		assertEquals(2, res.countChanges(ChangeType.UNCOMMENTED_CUSTOM));

		// and a second run is UP TO DATE
		assertTrue(DbxConfUpdater.mergeStrings(res.getMergedContent(), tpl, new MergeOptions()).upToDate, "second run is UP TO DATE");
	}

	public static void main(String[] args) throws Exception
	{
		DbxConfUpdaterTest t = new DbxConfUpdaterTest();
		System.out.println("Running testDefaultValueStaysCommented...");
		t.testDefaultValueStaysCommented();
		System.out.println("Running testFreshTemplatesAreUpToDate...");
		t.testFreshTemplatesAreUpToDate();
		System.out.println("Running testCollectorSameTierUpgradeAndIdempotency...");
		t.testCollectorSameTierUpgradeAndIdempotency();
		System.out.println("Running testCreateNewConfigWithTierSwitchLargeToSmall...");
		t.testCreateNewConfigWithTierSwitchLargeToSmall();
		System.out.println("Running testDbxCentralUpgradeAndDynamicLlmKeys...");
		t.testDbxCentralUpgradeAndDynamicLlmKeys();
		System.out.println("Running testBatchCheckAllAndUpgradeAll...");
		t.testBatchCheckAllAndUpgradeAll();
		System.out.println("ALL DbxConfUpdaterTest TESTS PASSED!");
	}
}

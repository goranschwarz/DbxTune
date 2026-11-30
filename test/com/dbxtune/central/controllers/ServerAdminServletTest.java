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
package com.dbxtune.central.controllers;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.dbxtune.central.pcs.objects.DbxCentralSessions;
import com.dbxtune.central.pcs.objects.ServerListFile;
import com.dbxtune.central.pcs.objects.ServerListFile.Problem;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Tests for {@link ServerListFile} and {@link ServerAdminServlet} (the "DBMS Servers" card), on temp directories only.
 * No password is saved (that would write the real password file), and no collector is started.
 * Can be executed directly via {@code java com.dbxtune.central.controllers.ServerAdminServletTest} (from the repo root: it reads the start script templates).
 */
public class ServerAdminServletTest
{
	private static final ObjectMapper OM = new ObjectMapper();

	private static void assertEquals(Object expected, Object actual)
	{
		if ( ! Objects.equals(expected, actual) )
			throw new AssertionError("Expected <" + expected + "> but was <" + actual + ">");
	}

	private static void assertTrue(boolean cond, String msg)
	{
		if ( ! cond )
			throw new AssertionError("Assertion failed: " + msg);
	}

	private static final String SERVER_LIST = ""
			+ "##===========\r\n"
			+ "## header\r\n"
			+ "##===========\r\n"
			+ "UNGROUPED_ASE    ; 1 ; Not in a group        ; ${DBXTUNE_CENTRAL_BASE}/bin/start_asetune.sh <SRVNAME>\r\n"
			+ "\r\n"
			+ "#FORMAT; GROUP; Production Servers\r\n"
			+ "prod-1a-mssql    ; 1 ; Primary production    ; ${DBXTUNE_CENTRAL_BASE}/bin/start_sqlservertune.sh <SRVNAME>\r\n"
			+ "#old-server      ; 1 ; commented out         ; ${DBXTUNE_CENTRAL_BASE}/bin/start_sqlservertune.sh <SRVNAME>\r\n"
			+ "\r\n"
			+ "#FORMAT; GROUP; Development/Test Servers\r\n"
			+ "#FORMAT; LABEL; Postgres\r\n"
			+ "dev-pg:5432      ; 0 ; Test server           ; ${DBXTUNE_CENTRAL_BASE}/bin/start_postgrestune.sh <SRVNAME> -A dev-pg -N _Dev_PG_\r\n";

	//-------------------------------------------------------------------------
	// ServerListFile
	//-------------------------------------------------------------------------
	public void testServerListFileParseAndRoundTrip() throws Exception
	{
		ServerListFile slf = ServerListFile.parse(SERVER_LIST);
		assertEquals(SERVER_LIST, slf.toText()); // CRLF and everything kept

		List<ServerListFile.Line> servers = slf.getServers();
		assertEquals(3, servers.size());
		assertEquals("UNGROUPED_ASE", servers.get(0).name);
		assertEquals(null,            servers.get(0).groupName);
		assertEquals("Production Servers", servers.get(1).groupName);
		assertEquals("dev-pg:5432",   servers.get(2).name);
		assertEquals("dev-pg",        servers.get(2).aliasName);
		assertEquals("Dev PG",        servers.get(2).displayName);
		assertEquals(false,           servers.get(2).enabled);
		assertEquals("Development/Test Servers", servers.get(2).groupName);
		assertEquals(slf.findServer("dev-pg"), slf.findServer("dev-pg:5432")); // by alias too
		assertEquals(2, slf.getGroupNames().size());
	}

	public void testServerListFileUpsert() throws Exception
	{
		// Into an existing group: after its last server row (not after the commented row)
		ServerListFile slf = ServerListFile.parse(SERVER_LIST);
		slf.upsertServer(null, ServerListFile.formatRow("prod-1b-mssql", true, "Standby; production", "${DBXTUNE_CENTRAL_BASE}/bin/start_sqlservertune.sh <SRVNAME>"), "Production Servers");
		String[] lines = slf.toText().split("\r\n");
		assertEquals("prod-1b-mssql ; 1 ; Standby\\; production ; ${DBXTUNE_CENTRAL_BASE}/bin/start_sqlservertune.sh <SRVNAME>", lines[7]);
		assertEquals("Standby; production", slf.findServer("prod-1b-mssql").description);
		assertEquals("Production Servers", slf.findServer("prod-1b-mssql").groupName);

		// No group: before the first GROUP row, after the ungrouped server
		slf = ServerListFile.parse(SERVER_LIST);
		slf.upsertServer(null, ServerListFile.formatRow("NEW_ASE", true, "x", "cmd <SRVNAME>"), "");
		assertEquals(null, slf.findServer("NEW_ASE").groupName);
		assertEquals(5, slf.findServer("NEW_ASE").lineNo);

		// A new group: at the end, with a blank line and the #FORMAT row
		slf = ServerListFile.parse(SERVER_LIST);
		slf.upsertServer(null, ServerListFile.formatRow("cloud-1", true, "x", "cmd <SRVNAME>"), "Cloud");
		assertEquals("Cloud", slf.findServer("cloud-1").groupName);
		assertTrue(slf.toText().endsWith("\r\n\r\n#FORMAT; GROUP; Cloud\r\ncloud-1 ; 1 ; x ; cmd <SRVNAME>\r\n"), "new group at the end: " + slf.toText());

		// Replace in place (same group: null = keep the place)
		slf = ServerListFile.parse(SERVER_LIST);
		int lineNo = slf.findServer("prod-1a-mssql").lineNo;
		assertTrue(slf.upsertServer("prod-1a-mssql", ServerListFile.formatRow("prod-1a-mssql", false, "changed", "cmd2 <SRVNAME>"), null) != null, "replace");
		assertEquals(lineNo, slf.findServer("prod-1a-mssql").lineNo);
		assertEquals("changed", slf.findServer("prod-1a-mssql").description);

		// Move to another group
		slf.upsertServer("prod-1a-mssql", ServerListFile.formatRow("prod-1a-mssql", true, "moved", "cmd2 <SRVNAME>"), "Development/Test Servers");
		assertEquals("Development/Test Servers", slf.findServer("prod-1a-mssql").groupName);
		assertEquals(3, slf.getServers().size());

		// Unknown original name
		assertEquals(null, slf.upsertServer("no-such-server", "x ; 1 ; y ; z", null));
	}

	public void testServerListFileSetEnabledKeepsAlignment() throws Exception
	{
		ServerListFile slf = ServerListFile.parse(SERVER_LIST);
		assertTrue(slf.setEnabled("dev-pg", true), "setEnabled by alias");
		assertEquals("dev-pg:5432      ; 1 ; Test server           ; ${DBXTUNE_CENTRAL_BASE}/bin/start_postgrestune.sh <SRVNAME> -A dev-pg -N _Dev_PG_", slf.findServer("dev-pg").raw);
		assertEquals(true, slf.findServer("dev-pg").enabled);
	}

	public void testServerListFileValidate() throws Exception
	{
		String bad = ""
				+ "SRV_A ; 1 ; a ; cmd <SRVNAME>\n"
				+ "SRV_A ; 1 ; dup ; cmd <SRVNAME>\n"            // duplicate name
				+ "SRV_B ; 1 ; only three fields\n"               // 3 fields
				+ "host\\INST ; 1 ; no alias ; cmd <SRVNAME>\n"   // needs -A (warning)
				+ "SRV_C ; 2 ; bad enabled ; cmd -x\n"            // field 2 (warning) + no <SRVNAME> (warning)
				+ "SRV_D ; 1 ; d ; cmd <SRVNAME> -A SRV_C\n";     // alias clashes with SRV_C (error)
		List<Problem> problems = ServerListFile.parse(bad).validate(null);
		long errors   = problems.stream().filter(p ->   p.error).count();
		long warnings = problems.stream().filter(p -> ! p.error).count();
		assertEquals(3L, errors);
		assertEquals(3L, warnings);
		assertTrue(ServerListFile.hasErrors(problems), "hasErrors");
		assertTrue(problems.stream().anyMatch(p -> p.error && p.lineNo == 2 && p.message.contains("already used")), "duplicate name at line 2");
		assertTrue(problems.stream().anyMatch(p -> p.error && p.lineNo == 3 && p.message.contains("4 are needed")), "3 fields at line 3");
		assertTrue(problems.stream().anyMatch(p -> ! p.error && p.lineNo == 4 && p.message.contains("-A")), "alias warning at line 4");

		assertEquals(0, ServerListFile.parse(SERVER_LIST).validate(null).size());
	}

	//-------------------------------------------------------------------------
	// ServerAdminServlet
	//-------------------------------------------------------------------------
	private static class Env
	{
		Path base, conf, bin, info, log;
		ServerAdminServlet servlet;
	}

	private static Env newEnv() throws Exception
	{
		Env e = new Env();
		e.base = Files.createTempDirectory("srvadm_test");
		e.conf = Files.createDirectories(e.base.resolve("conf"));
		e.bin  = Files.createDirectories(e.base.resolve("bin"));
		e.info = Files.createDirectories(e.base.resolve("info"));
		e.log  = Files.createDirectories(e.base.resolve("log"));
		Files.write(e.conf.resolve("SERVER_LIST"), SERVER_LIST.getBytes(StandardCharsets.UTF_8));
		Files.write(e.conf.resolve("postgres.GENERIC.conf"),       "x=1\n".getBytes(StandardCharsets.UTF_8));
		Files.write(e.conf.resolve("postgres.GENERIC.SMALL.conf"), "x=1\n".getBytes(StandardCharsets.UTF_8));
		File tplDir = new File("resources/dbxcentral/scripts").getAbsoluteFile();
		Files.copy(new File(tplDir, "start_postgrestune.sh").toPath(),  e.bin.resolve("start_postgrestune.sh"));
		Files.copy(new File(tplDir, "start_sqlservertune.sh").toPath(), e.bin.resolve("start_sqlservertune.sh"));
		e.servlet = new ServerAdminServlet(e.conf.toFile(), e.info.toFile(), e.log.toFile(), tplDir, false);
		return e;
	}

	private static JsonNode json(Map<String, Object> m) { return OM.valueToTree(m); }

	private static JsonNode spec(String json) throws Exception { return OM.readTree(json.replace('\'', '"')); }

	public void testListScriptsSwitches() throws Exception
	{
		Env e = newEnv();
		try
		{
			JsonNode list = json(e.servlet.opList());
			assertEquals("success", list.get("status").asText());
			JsonNode rows = list.get("rows");
			// group, server, group, label, server ... UNGROUPED_ASE first
			assertEquals("server", rows.get(0).get("type").asText());
			assertEquals("UNGROUPED_ASE", rows.get(0).get("name").asText());
			assertEquals("ase", rows.get(0).get("dbmsType").asText());
			assertEquals(false, rows.get(0).get("scriptExists").asBoolean()); // no start_asetune.sh in bin
			assertEquals("group", rows.get(1).get("type").asText());
			JsonNode pg = rows.get(rows.size() - 1);
			assertEquals("dev-pg:5432", pg.get("name").asText());
			assertEquals("dev-pg",      pg.get("nameOrAlias").asText());
			assertEquals("disabled",    pg.get("state").asText());
			assertEquals("existing",    pg.get("edit").get("scriptChoice").asText());
			assertEquals("start_postgrestune.sh", pg.get("edit").get("script").asText());
			assertEquals("-A",          pg.get("edit").get("switches").get(0).get("opt").asText());
			assertEquals("dev-pg",      pg.get("edit").get("switches").get(0).get("value").asText());
			assertEquals("-N",          pg.get("edit").get("switches").get(1).get("opt").asText());
			assertTrue(pg.get("commandExpanded").asText().startsWith(e.base.toFile().getAbsolutePath()), "expanded: " + pg.get("commandExpanded").asText());
			assertTrue(list.get("problems").toString().contains("does not exist"), "missing start_asetune.sh is a warning");

			JsonNode scripts = json(e.servlet.opScripts());
			JsonNode pgw = null;
			for (JsonNode w : scripts.get("wrappers"))
				if ("start_postgrestune.sh".equals(w.get("name").asText()))
					pgw = w;
			assertTrue(pgw != null, "start_postgrestune.sh is listed");
			assertEquals("postgres", pgw.get("dbmsType").asText());
			assertEquals("postgres", pgw.get("dbmsUser").asText());
			assertTrue(pgw.get("cfgFile").asText().endsWith("postgres.GENERIC.conf"), "cfgFile");
			String sw = pgw.get("switches").toString();
			for (String s : new String[] { "-n", "-U", "-S", "-u", "-L", "-R" })
				assertTrue(sw.contains("\"" + s + "\""), "wrapper sets " + s + ": " + sw);
			assertTrue(scripts.get("templates").size() >= 7, "7 templates");
			JsonNode pgType = null;
			for (JsonNode t : scripts.get("types"))
				if ("postgres".equals(t.get("key").asText()))
					pgType = t;
			assertEquals(2, pgType.get("confFiles").size());

			JsonNode switches = json(e.servlet.opSwitches()).get("switches");
			boolean foundA = false, foundLocal = false, foundP = false;
			for (JsonNode s : switches)
			{
				if ("-A".equals(s.path("short").asText()) && "--serverAlias".equals(s.path("long").asText())) foundA = true;
				if ("--localHostMon".equals(s.path("long").asText()) && s.get("short").isNull() && "--localHostMon".equals(s.path("key").asText())) foundLocal = true;
				if ("-P".equals(s.path("short").asText()))                                                 foundP = true;
			}
			assertTrue(foundA,     "-A / --serverAlias");
			assertTrue(foundLocal, "--localHostMon (long name only)");
			assertTrue( ! foundP,  "no -P (passwords go to the password file)");

			// The collector takes both -localHostMon (older rows and scripts) and --localHostMon; the edit dialog reads both as --localHostMon
			for (String form : new String[] { "-localHostMon", "--localHostMon" })
			{
				org.apache.commons.cli.CommandLine cl = new org.apache.commons.cli.DefaultParser().parse(com.dbxtune.DbxTune.buildCommandLineOptions(), new String[] { form, "-localHostMonWrapperCmd", "ssh x" });
				assertTrue(cl.hasOption("localHostMon"), "collector parses " + form);
				assertEquals("ssh x", cl.getOptionValue("localHostMonWrapperCmd"));

				ServerListFile.Line l = ServerListFile.parse("X ; 1 ; d ; ${DBXTUNE_CENTRAL_BASE}/bin/start_postgrestune.sh <SRVNAME> " + form + " -A x\n").findServer("X");
				JsonNode ed = json(e.servlet.parseCommandForEdit(l, new File(e.servlet.getBinDir(), "start_postgrestune.sh")));
				assertEquals("existing",       ed.get("scriptChoice").asText());
				assertEquals("--localHostMon", ed.get("switches").get(0).get("opt").asText());
			}

			// A long name after one dash, as the collector accepts it (a row on gorans.org): not read as -d + "isplayName"
			ServerListFile.Line my = ServerListFile.parse("my:3306 ; 1 ; d ; ${DBXTUNE_CENTRAL_BASE}/bin/start_postgrestune.sh <SRVNAME>  --serverAlias my-a -displayName _My_Test_\n").findServer("my:3306");
			JsonNode myEd = json(e.servlet.parseCommandForEdit(my, new File(e.servlet.getBinDir(), "start_postgrestune.sh")));
			assertEquals("existing",  myEd.get("scriptChoice").asText());
			assertEquals("-A",        myEd.get("switches").get(0).get("opt").asText());
			assertEquals("my-a",      myEd.get("switches").get(0).get("value").asText());
			assertEquals("-N",        myEd.get("switches").get(1).get("opt").asText());
			assertEquals("_My_Test_", myEd.get("switches").get(1).get("value").asText());
			org.apache.commons.cli.CommandLine myCl = new org.apache.commons.cli.DefaultParser().parse(com.dbxtune.DbxTune.buildCommandLineOptions(), new String[] { "-displayName", "_My_Test_" });
			assertEquals("_My_Test_", myCl.getOptionValue("displayName")); // the collector reads it the same way

			// The same in a start script: what it "sets" (-N, --localHostMon), not -d / -l
			File pgScript = new File(e.servlet.getBinDir(), "start_postgrestune.sh");
			String text = new String(Files.readAllBytes(pgScript.toPath()), StandardCharsets.ISO_8859_1);
			File longScript = new File(e.servlet.getBinDir(), "start_postgrestune_long.sh");
			Files.write(longScript.toPath(), text.replace("${extraParams}", "-displayName _x_ -localHostMon ${extraParams}").getBytes(StandardCharsets.ISO_8859_1));
			List<String> set = ServerAdminServlet.parseWrapper(longScript).switches;
			assertTrue(text.contains("${extraParams}"), "the template has ${extraParams}");
			assertTrue(set.contains("-N") && set.contains("--localHostMon") && ! set.contains("-d") && ! set.contains("-l"), "script sets: " + set);
		}
		finally
		{
			deleteRecursively(e.base);
		}
	}

	public void testBuildRowAndSave() throws Exception
	{
		Env e = newEnv();
		try
		{
			// (a) existing wrapper + -A
			JsonNode r = json(e.servlet.opBuildRow(spec("{'name':'GS-1-WIN\\\\SS_2025','description':'Win; test','group':'Production Servers','dbmsType':'sqlserver','scriptChoice':'existing','script':'start_sqlservertune.sh','switches':[{'opt':'-A','value':'GS-1-WIN__SS_2025'}]}")));
			assertEquals("GS-1-WIN\\SS_2025 ; 1 ; Win\\; test ; ${DBXTUNE_CENTRAL_BASE}/bin/start_sqlservertune.sh <SRVNAME> --serverAlias GS-1-WIN__SS_2025", r.get("row").asText());
			assertEquals(false, r.get("hasErrors").asBoolean());
			assertEquals("GS-1-WIN__SS_2025", r.get("passwordKey").asText());
			assertEquals("dbxtune", r.get("dbmsUser").asText()); // from the wrapper's dbmsUser=

			// duplicate name -> error, nothing to save
			r = json(e.servlet.opBuildRow(spec("{'name':'prod-1a-mssql','dbmsType':'sqlserver','scriptChoice':'existing','script':'start_sqlservertune.sh'}")));
			assertEquals(true, r.get("hasErrors").asBoolean());
			// ... also when the new row is placed BEFORE the existing one (no group = before the first GROUP)
			r = json(e.servlet.opBuildRow(spec("{'name':'prod-1a-mssql','group':'','dbmsType':'sqlserver','scriptChoice':'existing','script':'start_sqlservertune.sh'}")));
			assertEquals(true, r.get("hasErrors").asBoolean());
			// ... and an alias that is another server's alias
			r = json(e.servlet.opBuildRow(spec("{'name':'other-pg','dbmsType':'postgres','scriptChoice':'existing','script':'start_postgrestune.sh','switches':[{'opt':'-A','value':'dev-pg'}]}")));
			assertEquals(true, r.get("hasErrors").asBoolean());

			// (c) direct
			r = json(e.servlet.opBuildRow(spec("{'name':'pg2:5433','dbmsType':'postgres','scriptChoice':'direct','confFile':'postgres.GENERIC.SMALL.conf','dbmsUser':'dbxtune','sshUser':'gorans','switches':[{'opt':'-A','value':'pg2'}]}")));
			assertEquals("pg2:5433 ; 1 ;  ; ${DBXTUNE_HOME}/bin/postgrestune.sh --noGui ${DBXTUNE_CENTRAL_BASE}/conf/postgres.GENERIC.SMALL.conf --user dbxtune --server <SRVNAME> --sshUser gorans --logfile ${DBXTUNE_CENTRAL_BASE}/log --savedir ${DBXTUNE_CENTRAL_BASE}/data --serverAlias pg2", r.get("row").asText());
			assertEquals("pg2", r.get("passwordKey").asText());
			// The long forms are what the collector takes, and what the other readers of the row find (alias, collector name)
			String[] args = StringUtil.translateCommandline(r.get("row").asText().split(" ; ")[3].replace("${DBXTUNE_HOME}/bin/postgrestune.sh ", "").replace("<SRVNAME>", "pg2:5433"), false);
			org.apache.commons.cli.CommandLine cl = new org.apache.commons.cli.DefaultParser().parse(com.dbxtune.DbxTune.buildCommandLineOptions(), args);
			assertEquals("postgres.GENERIC.SMALL.conf", new File(cl.getOptionValue("n")).getName());
			assertEquals("dbxtune",  cl.getOptionValue("U"));
			assertEquals("pg2:5433", cl.getOptionValue("S"));
			assertEquals("gorans",   cl.getOptionValue("u"));
			assertEquals("pg2",      cl.getOptionValue("A"));
			ServerListFile.Line built = ServerListFile.parse(r.get("row").asText() + "\n").findServer("pg2:5433");
			assertEquals("pg2", built.aliasName);
			assertEquals("pg2", ServerAdminServlet.collectorName(built));
			// a switch with a value written as -name, and one without a long name kept: -D
			assertEquals(" --serverAlias a --displayName \"x y\" --localHostMon -D k=v", ServerAdminServlet.switchesToString(java.util.Arrays.asList(
					new String[] { "-A", "a" }, new String[] { "-N", "x y" }, new String[] { "--localHostMon", "" }, new String[] { "-D", "k=v" })));

			// bad input
			r = json(e.servlet.opBuildRow(spec("{'name':'x;y','dbmsType':'postgres','scriptChoice':'existing','script':'start_postgrestune.sh'}")));
			assertEquals(true, r.get("hasErrors").asBoolean());
			r = json(e.servlet.opBuildRow(spec("{'name':'x','dbmsType':'postgres','scriptChoice':'existing','script':'../../evil.sh'}")));
			assertEquals(true, r.get("hasErrors").asBoolean());

			// (b) save with a new wrapper from the template: copy made, cfgFile + dbmsUser set, row added to the group, backup made
			Map<String, Object> saved = e.servlet.opSave(spec("{'name':'pg3','description':'new','group':'Development/Test Servers','dbmsType':'postgres','scriptChoice':'template','newScriptName':'start_postgrestune_pg3.sh','confFile':'postgres.GENERIC.SMALL.conf','dbmsUser':'pgmon'}"), "test");
			assertEquals("success", saved.get("status"));
			File copy = e.bin.resolve("start_postgrestune_pg3.sh").toFile();
			assertTrue(copy.isFile(), "copy made");
			String copyText = new String(Files.readAllBytes(copy.toPath()), StandardCharsets.ISO_8859_1);
			assertTrue(copyText.contains("cfgFile=${dbxCentralBase}/conf/postgres.GENERIC.SMALL.conf"), "cfgFile set: " + copyText);
			assertTrue(copyText.contains("\ndbmsUser=pgmon"), "dbmsUser set");
			ServerListFile slf = ServerListFile.read(e.conf.resolve("SERVER_LIST").toFile());
			assertEquals("Development/Test Servers", slf.findServer("pg3").groupName);
			assertTrue(slf.toText().contains("\r\n"), "CRLF kept");
			File[] baks = e.conf.resolve("backup").toFile().listFiles((d, n) -> n.startsWith("SERVER_LIST.") && n.endsWith(".bak"));
			assertEquals(1, baks.length);

			// the same copy name again -> refused
			try
			{
				e.servlet.opSave(spec("{'name':'pg4','dbmsType':'postgres','scriptChoice':'template','newScriptName':'start_postgrestune_pg3.sh','confFile':'postgres.GENERIC.conf','dbmsUser':'x'}"), "test");
				throw new AssertionError("expected a refusal");
			}
			catch (ServerAdminServlet.UserException expected) { }

			// update: rename + move out of the group, edit data of the new row
			e.servlet.opSave(spec("{'originalName':'pg3','name':'pg3b','enabled':false,'description':'renamed','group':'','dbmsType':'postgres','scriptChoice':'existing','script':'start_postgrestune_pg3.sh'}"), "test");
			slf = ServerListFile.read(e.conf.resolve("SERVER_LIST").toFile());
			assertEquals(null, slf.findServer("pg3"));
			assertEquals(null, slf.findServer("pg3b").groupName);
			assertEquals(false, slf.findServer("pg3b").enabled);

			// setEnabled
			e.servlet.opSetEnabled("pg3b", true, "test");
			assertEquals(true, ServerListFile.read(e.conf.resolve("SERVER_LIST").toFile()).findServer("pg3b").enabled);

			// start a disabled server -> refused (nothing is started)
			try
			{
				e.servlet.opStart("dev-pg", "test");
				throw new AssertionError("expected a refusal");
			}
			catch (ServerAdminServlet.UserException expected) { assertTrue(expected.getMessage().contains("disabled"), expected.getMessage()); }
		}
		finally
		{
			deleteRecursively(e.base);
		}
	}

	/** The password goes to the password file under the key the collector uses (the alias); user.home is a temp dir here */
	public void testSavePassword() throws Exception
	{
		String oldHome = System.getProperty("user.home");
		Env e = newEnv();
		try
		{
			System.setProperty("user.home", e.base.toFile().getAbsolutePath());
			File pwFile = new File(com.dbxtune.utils.OpenSslAesUtil.getPasswordFilename());
			assertTrue(pwFile.getAbsolutePath().startsWith(e.base.toFile().getAbsolutePath()), "password file in the temp dir: " + pwFile);
			pwFile.createNewFile();

			e.servlet.opSave(spec("{'name':'pg5:5432','dbmsType':'postgres','scriptChoice':'existing','script':'start_postgrestune.sh','dbmsPassword':'s3cret-Test','switches':[{'opt':'-A','value':'pg5'}]}"), "test");
			// the wrapper's dbmsUser=postgres, the key is the alias
			assertEquals("s3cret-Test", com.dbxtune.utils.OpenSslAesUtil.readPasswdFromFile("postgres", "pg5"));
			String row = ServerListFile.read(e.conf.resolve("SERVER_LIST").toFile()).findServer("pg5").raw;
			assertTrue( ! row.contains("s3cret"), "no password in SERVER_LIST");
		}
		finally
		{
			System.setProperty("user.home", oldHome);
			deleteRecursively(e.base);
		}
	}

	/** field 1 = DUMMY_NAME, field 4 = the collector called directly with its own -S (no wrapper) */
	public void testOwnCommandWithOwnServerName() throws Exception
	{
		// the SERVER_LIST check: no <SRVNAME> + own -S + no -A -> warning; with -A -> none of that kind
		String noAlias   = "DUMMY_NAME ; 1 ; d ; /opt/dbxtune/0/bin/postgrestune.sh -n x.conf -Upgmon -Sreal-pg:5432 -L /log\n";
		String withAlias = "DUMMY_NAME ; 1 ; d ; /opt/dbxtune/0/bin/postgrestune.sh -n x.conf -Upgmon -Sreal-pg:5432 -L /log -A real-pg\n";
		List<Problem> p1 = ServerListFile.parse(noAlias).validate(null);
		assertEquals(1, p1.size());
		assertTrue( ! p1.get(0).error && p1.get(0).message.contains("Add '-A DUMMY_NAME'"), p1.get(0).message);
		assertEquals(0, ServerListFile.parse(withAlias).validate(null).size());

		// the name the collector uses for its info file (running state, Stop)
		assertEquals("real-pg:5432", ServerAdminServlet.collectorName(ServerListFile.parse(noAlias  ).findServer("DUMMY_NAME")));
		assertEquals("real-pg",      ServerAdminServlet.collectorName(ServerListFile.parse(withAlias).findServer("DUMMY_NAME")));
		assertEquals("SRV_A",        ServerAdminServlet.collectorName(ServerListFile.parse("SRV_A ; 1 ; a ; cmd <SRVNAME>\n").findServer("SRV_A")));
		assertEquals("SRV_A",        ServerAdminServlet.collectorName(ServerListFile.parse("SRV_A ; 1 ; a ; cmd -S<SRVNAME>\n").findServer("SRV_A")));

		// switch values in all forms
		assertEquals("h:1", ServerAdminServlet.switchValue("x -Sh:1 -A a", "S", "server"));
		assertEquals("h:1", ServerAdminServlet.switchValue("x -S h:1",     "S", "server"));
		assertEquals("h:1", ServerAdminServlet.switchValue("x --server h:1", "S", "server"));
		assertEquals("h:1", ServerAdminServlet.switchValue("x --server=h:1", "S", "server"));
		assertEquals(null,  ServerAdminServlet.switchValue("x -s sshhost",  "S", "server")); // -s is another switch

		// the dialog with a "command of my own": password key, test connection server and user from the command
		Env e = newEnv();
		try
		{
			JsonNode r = json(e.servlet.opBuildRow(spec("{'name':'DUMMY_NAME','scriptChoice':'custom','dbmsType':'postgres','customCommand':'/opt/dbxtune/0/bin/postgrestune.sh -n x.conf -Upgmon -Sreal-pg:5432'}")));
			assertEquals("real-pg", r.get("passwordKey").asText());   // the host of -S, as the collector does
			assertEquals("pgmon",   r.get("dbmsUser").asText());      // -U of the command
			assertTrue(r.get("problems").toString().contains("Add '-A DUMMY_NAME'"), "warning in the dialog: " + r.get("problems"));

			r = json(e.servlet.opBuildRow(spec("{'name':'DUMMY_NAME','scriptChoice':'custom','dbmsType':'postgres','customCommand':'/opt/dbxtune/0/bin/postgrestune.sh -Upgmon -Sreal-pg:5432 -A real-pg'}")));
			assertEquals("real-pg", r.get("passwordKey").asText());   // the alias
			assertEquals(false, r.get("problems").toString().contains("Add '-A"));

			ServerAdminServlet.ServerSpec s = ServerAdminServlet.specFromJson(spec("{'name':'DUMMY_NAME','scriptChoice':'custom','customCommand':'x --server <SRVNAME>.acme.com:5432'}"));
			assertEquals("DUMMY_NAME.acme.com:5432", ServerAdminServlet.connectServer(s));
			s = ServerAdminServlet.specFromJson(spec("{'name':'SRV_X','scriptChoice':'existing','script':'start_postgrestune.sh','customCommand':'x -Sother'}"));
			assertEquals("SRV_X", ServerAdminServlet.connectServer(s)); // only for the "command of my own"
		}
		finally
		{
			deleteRecursively(e.base);
		}
	}

	public void testWrapperVariableAndHelpers() throws Exception
	{
		String sh  = "#cfgFile=old\ncfgFile=${dbxCentralBase}/conf/sqlserver.GENERIC.conf\ncfgFile=second\n";
		assertEquals("#cfgFile=old\ncfgFile=${dbxCentralBase}/conf/sqlserver.GENERIC.SMALL.conf\ncfgFile=second\n",
				ServerAdminServlet.setWrapperVariable(sh, "cfgFile", "sqlserver.GENERIC.SMALL.conf", true));
		String bat = "set cfgFile=%DBXTUNE_CENTRAL_CONF%\\sqlserver.GENERIC.conf\r\nset dbmsUser=integratedSecurity\r\n";
		assertEquals("set cfgFile=%DBXTUNE_CENTRAL_CONF%\\sqlserver.GENERIC.ALL.conf\r\nset dbmsUser=sa\r\n",
				ServerAdminServlet.setWrapperVariable(ServerAdminServlet.setWrapperVariable(bat, "cfgFile", "sqlserver.GENERIC.ALL.conf", true), "dbmsUser", "sa", false));

		assertEquals("host",   ServerAdminServlet.passwordKey("host:5432", null));
		assertEquals("alias",  ServerAdminServlet.passwordKey("host:5432", "alias"));
		assertEquals("H\\I",   ServerAdminServlet.passwordKey("H\\I", null));
		assertEquals("db2",    ServerAdminServlet.typeFromCommand("${DBXTUNE_CENTRAL_BASE}/bin/start_db2tune.sh <SRVNAME>").key);
		assertEquals("postgres", ServerAdminServlet.typeFromCommand("start_postgrestune_prod.sh").key);
		assertEquals("rs",     ServerAdminServlet.typeFromCommand("C:\\x\\bin\\start_rstune.bat").key);
		assertEquals(null,     ServerAdminServlet.typeFromCommand("service DbxTune__x"));
	}

	//-------------------------------------------------------------------------
	// op=removeStep (the "Remove server" dialog): stop/wait of a collector that does not run, SERVER_LIST, files
	//-------------------------------------------------------------------------
	public void testRemoveSteps() throws Exception
	{
		Path tmp = Files.createTempDirectory("srvadm_rm");
		Path data = Files.createDirectories(tmp.resolve("data"));
		Path reports = Files.createDirectories(tmp.resolve("reports"));
		String oldSave = System.getProperty("DBXTUNE_CENTRAL_SAVE_DIR");
		String oldRep  = System.getProperty("DBXTUNE_CENTRAL_REPORTS_DIR");
		System.setProperty("DBXTUNE_CENTRAL_SAVE_DIR",    data.toString());
		System.setProperty("DBXTUNE_CENTRAL_REPORTS_DIR", reports.toString());
		Env e = newEnv();
		try
		{
			for (String f : new String[] { "dev-pg_2026-11-01.mv.db", "dev-pg_2026-11-01.trace.db", "dev-pg-other_2026-11-01.mv.db", "dev-pg_x.mv.db" })
				Files.write(data.resolve(f), new byte[0]);
			for (String f : new String[] { "dev-pg.log", "dev-pg.log.1", "dev-pg.console", "ALARM.ACTIVE.dev-pg.txt", "ALARM.LOG.dev-pg.log", "dev-pgX.log", "other.log" })
				Files.write(e.log.resolve(f), new byte[0]);
			for (String f : new String[] { "dev-pg.2026-11-01_0300.-NTR-.html", "dev-pg.2026-11-02_0300.html", "dev-pg.notes.html", "dev-pg-other.2026-11-01_0300.html" })
				Files.write(reports.resolve(f), new byte[0]);

			// not running: nothing to stop, nothing to wait for
			JsonNode r = json(e.servlet.opRemoveStep("dev-pg", "stop", "test"));
			assertEquals("OK", r.get("status").asText());
			assertTrue(r.get("message").asText().contains("not running"), r.toString());
			assertEquals("OK", json(e.servlet.opRemoveStep("dev-pg", "waitStop", "test")).get("status").asText());

			// SERVER_LIST: found by the -A alias, commented out, CRLF kept, a .bak; the 2nd time it is not there
			r = json(e.servlet.opRemoveStep("dev-pg", "serverList", "test"));
			assertEquals("OK", r.get("status").asText());
			String sl = new String(Files.readAllBytes(e.conf.resolve("SERVER_LIST")), StandardCharsets.UTF_8);
			assertTrue(sl.contains("\r\n#dev-pg:5432      ; 0 ; Test server"), sl);
			assertTrue(sl.contains("\r\nprod-1a-mssql    ; 1 ;"), "the other rows are kept: " + sl);
			assertEquals(null, ServerListFile.parse(sl).findServer("dev-pg"));
			assertTrue(Files.list(e.conf.resolve("backup")).anyMatch(p -> p.getFileName().toString().startsWith("SERVER_LIST.")), "a .bak in conf/backup");
			assertEquals("WARNING", json(e.servlet.opRemoveStep("dev-pg", "serverList", "test")).get("status").asText());

			// files: only the ones of this server
			r = json(e.servlet.opRemoveStep("dev-pg", "h2Files", "test"));
			assertEquals("OK", r.get("status").asText());
			assertEquals("[\"dev-pg_2026-11-01.mv.db\",\"dev-pg_2026-11-01.trace.db\"]", r.get("details").toString());
			assertTrue(Files.exists(data.resolve("dev-pg-other_2026-11-01.mv.db")) && Files.exists(data.resolve("dev-pg_x.mv.db")), "other H2 files kept");

			r = json(e.servlet.opRemoveStep("dev-pg", "logFiles", "test"));
			assertEquals(5, r.get("details").size());
			assertTrue(Files.exists(e.log.resolve("dev-pgX.log")) && Files.exists(e.log.resolve("other.log")), "other log files kept");

			r = json(e.servlet.opRemoveStep("dev-pg", "dsrFiles", "test"));
			assertEquals(2, r.get("details").size());
			assertTrue(Files.exists(reports.resolve("dev-pg.notes.html")) && Files.exists(reports.resolve("dev-pg-other.2026-11-01_0300.html")), "other DSR files kept");

			// nothing left: still OK
			r = json(e.servlet.opRemoveStep("dev-pg", "dsrFiles", "test"));
			assertEquals("OK", r.get("status").asText());
			assertTrue(r.get("message").asText().startsWith("No DSR files"), r.toString());

			try { e.servlet.opRemoveStep("dev-pg", "bogus", "test"); throw new AssertionError("expected a UserException"); }
			catch (ServerAdminServlet.UserException expected) {}
		}
		finally
		{
			if (oldSave == null) System.clearProperty("DBXTUNE_CENTRAL_SAVE_DIR");    else System.setProperty("DBXTUNE_CENTRAL_SAVE_DIR", oldSave);
			if (oldRep  == null) System.clearProperty("DBXTUNE_CENTRAL_REPORTS_DIR"); else System.setProperty("DBXTUNE_CENTRAL_REPORTS_DIR", oldRep);
			deleteRecursively(e.base);
			deleteRecursively(tmp);
		}
	}

	//-------------------------------------------------------------------------
	// op=list with recorded data (sessions): matched to the rows by -A alias / own -S / field 1, the rest is "recorded only"
	//-------------------------------------------------------------------------
	private static DbxCentralSessions session(String name, int status)
	{
		java.sql.Timestamp now = new java.sql.Timestamp(System.currentTimeMillis() - 120_000);
		return new DbxCentralSessions(now, status, name, null, "host", "PostgresTune", "1.0", "x", "host", 60, null, null, 10, now, "d", null, null);
	}

	public void testListWithRecordedData() throws Exception
	{
		Env e = newEnv();
		try
		{
			// a row with its own -S and no -A: recorded under the -S name
			Files.write(e.conf.resolve("SERVER_LIST"), (SERVER_LIST + "OWN_S ; 1 ; own ; /opt/x/postgrestune.sh -Sreal-pg:5432\r\n").getBytes(StandardCharsets.UTF_8));
			final List<DbxCentralSessions> sessions = java.util.Arrays.asList(
					session("dev-pg",        DbxCentralSessions.ST_DISABLED),  // the -A alias of dev-pg:5432, hidden
					session("prod-1a-mssql", 0),                               // field 1
					session("real-pg:5432",  0),                               // the -S of OWN_S
					session("elsewhere",     0));                              // no row
			ServerAdminServlet sv = new ServerAdminServlet(e.conf.toFile(), e.info.toFile(), e.log.toFile(), new File("resources/dbxcentral/scripts").getAbsoluteFile(), false)
			{
				@Override List<DbxCentralSessions> readSessions() { return sessions; }
			};
			JsonNode list = json(sv.opList());
			java.util.Map<String, JsonNode> byName = new java.util.HashMap<>();
			for (JsonNode r : list.get("rows"))
				if ("server".equals(r.get("type").asText()))
					byName.put(r.get("name").asText(), r);

			assertEquals("dev-pg",        byName.get("dev-pg:5432").get("recorded").get("name").asText());
			assertEquals(true,            byName.get("dev-pg:5432").get("recorded").get("hidden").asBoolean());
			assertEquals("prod-1a-mssql", byName.get("prod-1a-mssql").get("recorded").get("name").asText());
			assertEquals(false,           byName.get("prod-1a-mssql").get("recorded").get("hidden").asBoolean());
			assertEquals("real-pg:5432",  byName.get("OWN_S").get("recorded").get("name").asText());
			assertTrue(byName.get("UNGROUPED_ASE").get("recorded").isNull(), "no recorded data");
			assertTrue(byName.get("prod-1a-mssql").get("recorded").get("ageSec").asLong() >= 119, "age in seconds");

			assertEquals(1, list.get("recordedOnly").size());
			assertEquals("elsewhere", list.get("recordedOnly").get(0).get("name").asText());

			// no DbxCentral database (tests): no recorded data, no error
			JsonNode plain = json(e.servlet.opList());
			assertEquals(0, plain.get("recordedOnly").size());
			assertTrue(plain.get("sessionsError").isNull(), "no error without a database");

			// Remove of the data recorded under the -S name finds the row by it
			ServerListFile slf = ServerListFile.read(e.conf.resolve("SERVER_LIST").toFile());
			assertEquals("OWN_S", ServerAdminServlet.findRowOfRecorded(slf, "real-pg:5432").name);
			assertEquals("dev-pg:5432", ServerAdminServlet.findRowOfRecorded(slf, "dev-pg").name);
			assertEquals(null, ServerAdminServlet.findRowOfRecorded(slf, "elsewhere"));
		}
		finally
		{
			deleteRecursively(e.base);
		}
	}

	private static void deleteRecursively(Path root) throws Exception
	{
		if (root == null || ! Files.exists(root))
			return;
		List<Path> paths = Files.walk(root).sorted(Comparator.reverseOrder()).collect(Collectors.toList());
		for (Path p : paths)
			Files.deleteIfExists(p);
	}

	public static void main(String[] args) throws Exception
	{
		Configuration.setInstance(Configuration.SYSTEM_CONF, new Configuration());
		Configuration.setSearchOrder(Configuration.SYSTEM_CONF);

		ServerAdminServletTest t = new ServerAdminServletTest();
		System.out.println("Running testServerListFileParseAndRoundTrip...");     t.testServerListFileParseAndRoundTrip();
		System.out.println("Running testServerListFileUpsert...");                t.testServerListFileUpsert();
		System.out.println("Running testServerListFileSetEnabledKeepsAlignment..."); t.testServerListFileSetEnabledKeepsAlignment();
		System.out.println("Running testServerListFileValidate...");              t.testServerListFileValidate();
		System.out.println("Running testListScriptsSwitches...");                 t.testListScriptsSwitches();
		System.out.println("Running testBuildRowAndSave...");                     t.testBuildRowAndSave();
		System.out.println("Running testSavePassword...");                        t.testSavePassword();
		System.out.println("Running testOwnCommandWithOwnServerName...");         t.testOwnCommandWithOwnServerName();
		System.out.println("Running testWrapperVariableAndHelpers...");           t.testWrapperVariableAndHelpers();
		System.out.println("Running testRemoveSteps...");                         t.testRemoveSteps();
		System.out.println("Running testListWithRecordedData...");                t.testListWithRecordedData();
		System.out.println("ALL ServerAdminServletTest TESTS PASSED!");
	}
}

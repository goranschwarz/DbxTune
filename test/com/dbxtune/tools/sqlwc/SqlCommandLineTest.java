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
package com.dbxtune.tools.sqlwc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import com.dbxtune.gui.ConnectionProfile;
import com.dbxtune.gui.ConnectionProfileManager;
import com.dbxtune.sql.SqlBatchContext;
import com.dbxtune.sql.SqlScriptExecutor;
import com.dbxtune.sql.SqlScriptExecutorCallback;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.tools.sqlw.SqlStatementCmdSet;
import com.dbxtune.utils.AseSqlScriptReader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Self-contained headless verification harness for {@link SqlScriptExecutor},
 * {@link SqlScriptExecutorCallback}, {@link SqlCliPrompt}, {@link SqlCliFormatter},
 * {@link SqlCliMetaCommands}, {@link SqlCliRepl}, and {@link SqlCommandLine}.
 * <p>
 * Runs entirely against in-memory H2 databases and a temporary scratch directory
 * (never touches the user's real {@code ~/.dbxtune}).
 */
public class SqlCommandLineTest
{
	private static int _passed = 0;
	private static int _failed = 0;

	private static void check(String name, boolean cond)
	{
		if (cond)
		{
			_passed++;
		}
		else
		{
			_failed++;
			System.err.println("FAIL: " + name);
		}
	}

	private static void checkEquals(String name, Object expected, Object actual)
	{
		boolean eq = (expected == null) ? (actual == null) : expected.equals(actual);
		if (eq)
		{
			_passed++;
		}
		else
		{
			_failed++;
			System.err.println("FAIL: " + name + " -> expected=[" + expected + "], actual=[" + actual + "]");
		}
	}

	public static void main(String[] args) throws Exception
	{
		File tempDir = Files.createTempDirectory("sqlwc_test_").toFile();
		try
		{
			testAseSqlScriptReaderSetFile(tempDir);
			testHeadlessSqlInit();
			testScriptExecutorCoreAndCallbacks(tempDir);
			testScriptExecutorForeachDbAndPipes(tempDir);
			testPromptRendering();
			testFormatters();
			testCliEndToEnd(tempDir);
			testProfileLoadingAndConnect(tempDir);
			testInteractiveRepl();
		}
		finally
		{
			deleteRecursive(tempDir);
		}

		System.out.println("SqlCommandLineTest: passed=" + _passed + ", failed=" + _failed);
		System.exit(_failed == 0 ? 0 : 1);
	}

	private static void testAseSqlScriptReaderSetFile(File tempDir) throws Exception
	{
		File f = new File(tempDir, "reader_test.sql");
		Files.write(f.toPath(), "select 1\ngo\nselect 2\ngo\n".getBytes(StandardCharsets.UTF_8));

		AseSqlScriptReader sr = new AseSqlScriptReader(f);
		String b1 = sr.getSqlBatchString();
		String b2 = sr.getSqlBatchString();
		String b3 = sr.getSqlBatchString();
		sr.close();

		check("AseSqlScriptReader.setFile existing file reads batch 1", b1 != null && b1.trim().equals("select 1"));
		check("AseSqlScriptReader.setFile existing file reads batch 2", b2 != null && b2.trim().equals("select 2"));
		check("AseSqlScriptReader.setFile EOF is null", b3 == null);

		boolean threwFnf = false;
		try
		{
			new AseSqlScriptReader(new File(tempDir, "does_not_exist_12345.sql"));
		}
		catch (FileNotFoundException ex)
		{
			threwFnf = true;
		}
		check("AseSqlScriptReader.setFile missing file throws FileNotFoundException", threwFnf);
	}

	private static void testHeadlessSqlInit() throws Exception
	{
		String url = "jdbc:h2:mem:sqlwc_init_test;DB_CLOSE_DELAY=-1";
		ConnectionProp cp = new ConnectionProp();
		cp.setUrl(url);
		cp.setUsername("sa");
		cp.setPassword("");
		cp.setSqlInit("CREATE TABLE INIT_MARKER (id INT); INSERT INTO INIT_MARKER VALUES (42)");

		// Also verify clone() preserves sqlInit
		ConnectionProp cloned = cp.clone();
		checkEquals("ConnectionProp.clone copies sqlInit", cp.getSqlInit(), cloned.getSqlInit());

		try (DbxConnection conn = DbxConnection.connect(null, cloned))
		{
			try (java.sql.Statement st = conn.createStatement();
			     ResultSet rs = st.executeQuery("SELECT id FROM INIT_MARKER"))
			{
				check("Headless sqlInit created & populated table", rs.next() && rs.getInt(1) == 42);
			}
		}
	}

	private static void testScriptExecutorCoreAndCallbacks(File tempDir) throws Exception
	{
		String url = "jdbc:h2:mem:sqlwc_exec_test;DB_CLOSE_DELAY=-1";
		ConnectionProp cp = new ConnectionProp();
		cp.setUrl(url);
		cp.setUsername("sa");
		cp.setPassword("");

		try (DbxConnection conn = DbxConnection.connect(null, cp))
		{
			List<String> events = new ArrayList<>();
			List<Integer> values = new ArrayList<>();

			SqlScriptExecutor exec = new SqlScriptExecutor(conn)
					.setCallback(new SqlScriptExecutorCallback()
					{
						@Override public void onScriptExecuteStart() { events.add("START"); }
						@Override public void onScriptExecuteEnd(long ms, int batches, int errs) { events.add("END:" + batches + ":" + errs); }
						@Override public void onUpdateCount(SqlBatchContext ctx, int rc) { events.add("UPD:" + rc); }
						@Override public int processResultSet(SqlBatchContext ctx, int rsId, ResultSet rs) throws Exception
						{
							int c = 0;
							while (rs.next())
							{
								c++;
								values.add(rs.getInt(1));
							}
							return c;
						}
						@Override public void onErrorMessage(SqlBatchContext ctx, String msg, SQLException ex) { events.add("ERR"); }
					});

			SqlStatementCmdSet.setVariable("myNum", "77");
			String script =
					"CREATE TABLE T1 (id INT, name VARCHAR(50))\n"
					+ "go\n"
					+ "INSERT INTO T1 VALUES (1, 'alpha'), (2, 'beta'), (3, 'gamma')\n"
					+ "go\n"
					+ "-- comment only batch should be skipped\n"
					+ "go\n"
					+ "SELECT ${myNum} AS v\n"
					+ "go 2\n"
					+ "SELECT ${unsetVar:-99} AS v\n"
					+ "go\n";

			SqlScriptExecutor.ExecutionResult res = exec.execute(script);
			checkEquals("Executor batchCount", 4, res.getBatchCount());
			checkEquals("Executor errorCount", 0, res.getErrorCount());
			check("Executor events has START", events.contains("START"));
			check("Executor events has UPD:3", events.contains("UPD:3"));
			checkEquals("Executor go 2 + var + default values", "[77, 77, 99]", values.toString());

			// Continue-on-error vs abort-on-error
			events.clear();
			values.clear();
			exec.setAbortOnError(false);
			SqlScriptExecutor.ExecutionResult rCont = exec.execute("SELECT * FROM NO_SUCH_TAB\ngo\nSELECT id FROM T1 WHERE id = 1\ngo\n");
			checkEquals("Continue-on-error errorCount", 1, rCont.getErrorCount());
			checkEquals("Continue-on-error still ran batch 2", "[1]", values.toString());

			events.clear();
			values.clear();
			exec.setAbortOnError(true);
			SqlScriptExecutor.ExecutionResult rAbort = exec.execute("SELECT * FROM NO_SUCH_TAB\ngo\nSELECT id FROM T1 WHERE id = 1\ngo\n");
			checkEquals("Abort-on-error errorCount", 1, rAbort.getErrorCount());
			checkEquals("Abort-on-error skipped batch 2", "[]", values.toString());

			// Semicolon AUTO mode on H2 splits two statements terminated by ';' at end of line without go
			values.clear();
			exec.setAbortOnError(false).setSemiColonMode(SqlScriptExecutor.SemiColonMode.AUTO);
			SqlScriptExecutor.ExecutionResult rSemi = exec.execute("SELECT 10;\nSELECT 20;");
			checkEquals("Semicolon AUTO errorCount", 0, rSemi.getErrorCount());
			checkEquals("Semicolon AUTO read both result sets", "[10, 20]", values.toString());

			// Cancel stops remaining iterations of go N
			values.clear();
			final SqlScriptExecutor cancelExec = new SqlScriptExecutor(conn);
			cancelExec.setCallback(new SqlScriptExecutorCallback()
			{
				@Override public int processResultSet(SqlBatchContext ctx, int rsId, ResultSet rs) throws Exception
				{
					int c = 0;
					while (rs.next()) { c++; values.add(rs.getInt(1)); }
					if (ctx.getExecIndex() == 2)
						cancelExec.cancel();
					return c;
				}
			});
			SqlScriptExecutor.ExecutionResult rCancel = cancelExec.execute("SELECT 5\ngo 10\n");
			check("Cancel stopped multi-exec early", rCancel.isCancelled() && values.size() == 2);
		}
	}

	private static void testScriptExecutorForeachDbAndPipes(File tempDir) throws Exception
	{
		String url = "jdbc:h2:mem:sqlwc_pipe_test;DB_CLOSE_DELAY=-1";
		ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
		ByteArrayOutputStream errBuf = new ByteArrayOutputStream();

		try (SqlCliSession session = new SqlCliSession(new PrintStream(outBuf, true, "UTF-8"), new PrintStream(errBuf, true, "UTF-8")))
		{
			SqlCliSession.ConnectSpec spec = new SqlCliSession.ConnectSpec();
			spec.jdbcUrl = url;
			spec.user = "sa";
			spec.password = "";
			spec.passwordExplicitlySet = true;
			session.connect(spec, null);

			SqlCommandLine.executeSqlText(session,
					"CREATE SCHEMA DB_A\ngo\n"
					+ "CREATE TABLE DB_A.ITEMS (k VARCHAR(20))\ngo\n"
					+ "INSERT INTO DB_A.ITEMS VALUES ('from_A')\ngo\n"
					+ "CREATE SCHEMA DB_B\ngo\n"
					+ "CREATE TABLE DB_B.ITEMS (k VARCHAR(20))\ngo\n"
					+ "INSERT INTO DB_B.ITEMS VALUES ('from_B')\ngo\n",
					null);

			// Test go foreachdb DB_A:DB_B
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.CSV);
			session.setShowHeaders(false);
			int errs = SqlCommandLine.executeSqlText(session, "SELECT k, '${dbname}' FROM ITEMS\ngo foreachdb DB_A:DB_B\n", null);
			String outStr = outBuf.toString("UTF-8").trim();
			checkEquals("foreachdb errorCount", 0, errs);
			check("foreachdb saw DB_A", outStr.contains("from_A,DB_A"));
			check("foreachdb saw DB_B", outStr.contains("from_B,DB_B"));
			checkEquals("foreachdb restored original schema", "PUBLIC", session.getCurrentDb());

			// Test go | grep
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.CSV);
			session.setShowHeaders(false);
			errs = SqlCommandLine.executeSqlText(session,
					"SELECT 'keep_me' AS v UNION ALL SELECT 'drop_me' AS v\ngo | grep keep_me\n", null);
			String grepOut = outBuf.toString("UTF-8").trim();
			checkEquals("go | grep errorCount", 0, errs);
			check("go | grep kept matching row", grepOut.contains("keep_me") && !grepOut.contains("drop_me"));

			// Test go | tofile (RFC4180 CSV with overwrite + headless no-dialog error when file exists without -o)
			File exportFile = new File(tempDir, "exported.csv");
			errs = SqlCommandLine.executeSqlText(session,
					"SELECT 1 AS id, 'hello, \"world\"' AS txt\ngo | tofile -h -R -o \"" + exportFile.getAbsolutePath().replace("\\", "/") + "\"\n", null);
			checkEquals("go | tofile errorCount", 0, errs);
			check("go | tofile created file", exportFile.exists());
			String exportedContent = new String(Files.readAllBytes(exportFile.toPath()), StandardCharsets.UTF_8);
			check("go | tofile RFC4180 content", exportedContent.contains("ID,TXT") && exportedContent.contains("\"hello, \"\"world\"\"\""));

			// Second run without -o/-a must fail cleanly (headless, no JOptionPane!)
			errBuf.reset();
			errs = SqlCommandLine.executeSqlText(session,
					"SELECT 1 AS id\ngo | tofile -h -R \"" + exportFile.getAbsolutePath().replace("\\", "/") + "\"\n", null);
			check("go | tofile without -o fails cleanly in headless mode", errs > 0 && errBuf.toString("UTF-8").contains("already exists"));
		}
	}

	private static void testPromptRendering() throws Exception
	{
		ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
		ByteArrayOutputStream errBuf = new ByteArrayOutputStream();

		try (SqlCliSession session = new SqlCliSession(new PrintStream(outBuf, true, "UTF-8"), new PrintStream(errBuf, true, "UTF-8")))
		{
			checkEquals("Default disconnected prompt", "[1] (not connected).1> ", SqlCliPrompt.render(session, 1));

			SqlCliSession.ConnectSpec spec = new SqlCliSession.ConnectSpec();
			spec.jdbcUrl = "jdbc:h2:mem:sqlwc_prompt_test;DB_CLOSE_DELAY=-1";
			spec.server = "MY_SRV";
			spec.user = "sa";
			spec.password = "";
			spec.passwordExplicitlySet = true;
			session.connect(spec, null);

			checkEquals("Default sqsh connected prompt line 1", "[1] MY_SRV.PUBLIC.1> ", SqlCliPrompt.render(session, 1));
			checkEquals("Default sqsh connected prompt line 2", "[1] MY_SRV.PUBLIC.2> ", SqlCliPrompt.render(session, 2));

			session.setPrompt2Template("  ...> ");
			checkEquals("Custom prompt2 on continuation line", "  ...> ", SqlCliPrompt.render(session, 2));
			session.setPrompt2Template(null);

			// Custom prompt with DSQUERY, db, vendor, tx, custom var, and colors
			SqlStatementCmdSet.setVariable("env", "PROD");
			session.setPromptTemplate("${color:cyan}[${histnum}] ${DSQUERY}/${db}${tx} (${env}:${vendor}) ${lineno}> ${color:reset}");
			session.setUseColor(false);
			session.setAutoCommit(false);
			checkEquals("Custom prompt without color + tx=*", "[1] MY_SRV/PUBLIC* (PROD:h2) 1> ", SqlCliPrompt.render(session, 1));

			session.setUseColor(true);
			String colored = SqlCliPrompt.render(session, 1);
			check("Custom prompt with color has ANSI escape", colored.startsWith("\u001b[36m") && colored.endsWith("\u001b[0m"));

			// Switch schema -> prompt ${db} updates automatically
			session.setUseColor(false);
			session.setAutoCommit(true);
			session.setPromptTemplate(SqlCliPrompt.DEFAULT_PROMPT);
			SqlCommandLine.executeSqlText(session, "CREATE SCHEMA APP_DB\ngo\n", null);
			session.useDatabase("APP_DB");
			session.incrementHistNum();
			checkEquals("Prompt updates after \\use", "[2] MY_SRV.APP_DB.1> ", SqlCliPrompt.render(session, 1));
		}
	}

	private static void testFormatters() throws Exception
	{
		String url = "jdbc:h2:mem:sqlwc_fmt_test;DB_CLOSE_DELAY=-1";
		ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
		ByteArrayOutputStream errBuf = new ByteArrayOutputStream();

		try (SqlCliSession session = new SqlCliSession(new PrintStream(outBuf, true, "UTF-8"), new PrintStream(errBuf, true, "UTF-8")))
		{
			SqlCliSession.ConnectSpec spec = new SqlCliSession.ConnectSpec();
			spec.jdbcUrl = url;
			spec.user = "sa";
			spec.password = "";
			spec.passwordExplicitlySet = true;
			session.connect(spec, null);
			session.setRowCount(false);

			SqlCommandLine.executeSqlText(session,
					"CREATE TABLE F (id INT, note VARCHAR(100))\ngo\n"
					+ "INSERT INTO F VALUES (1, 'a, \"b\"'), (2, NULL), (3, 'line1' || CHAR(10) || 'line2')\ngo\n",
					null);

			// BOX (pure ASCII, multiline, right-aligned int)
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.BOX);
			SqlCommandLine.executeSqlText(session, "SELECT id, note FROM F ORDER BY id\ngo\n", null);
			String box = outBuf.toString("UTF-8");
			check("BOX has borders + NULL + multiline", box.contains("+----+") && box.contains("(NULL)") && box.contains("| line1") && box.contains("| line2"));

			// CSV (RFC 4180 streaming)
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.CSV);
			SqlCommandLine.executeSqlText(session, "SELECT id, note FROM F WHERE id <= 2 ORDER BY id\ngo\n", null);
			String csv = outBuf.toString("UTF-8");
			check("CSV header & RFC 4180 quoting & empty NULL", csv.contains("ID,NOTE") && csv.contains("1,\"a, \"\"b\"\"\"") && csv.contains("2,"));

			// TSV
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.TSV);
			SqlCommandLine.executeSqlText(session, "SELECT 1 AS a, 'hello' AS b\ngo\n", null);
			String tsv = outBuf.toString("UTF-8");
			check("TSV tab separated", tsv.contains("A\tB") && tsv.contains("1\thello"));

			// JSON (parseable by Jackson)
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.JSON);
			SqlCommandLine.executeSqlText(session, "SELECT id, note FROM F WHERE id <= 2 ORDER BY id\ngo\n", null);
			JsonNode jsonArr = new ObjectMapper().readTree(outBuf.toString("UTF-8"));
			check("JSON is array of 2 objects with null", jsonArr.isArray() && jsonArr.size() == 2 && jsonArr.get(1).get("NOTE").isNull());

			// JSONL (streaming NDJSON)
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.JSONL);
			SqlCommandLine.executeSqlText(session, "SELECT id, note FROM F WHERE id <= 2 ORDER BY id\ngo\n", null);
			String[] jlines = outBuf.toString("UTF-8").trim().split("\r?\n");
			checkEquals("JSONL 2 lines", 2, jlines.length);
			JsonNode jl0 = new ObjectMapper().readTree(jlines[0]);
			JsonNode jl1 = new ObjectMapper().readTree(jlines[1]);
			check("JSONL line 1 typed int & string", jl0.get("ID").asInt() == 1 && "a, \"b\"".equals(jl0.get("NOTE").asText()));
			check("JSONL line 2 null field", jl1.get("ID").asInt() == 2 && jl1.get("NOTE").isNull());

			// VERTICAL
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.VERTICAL);
			SqlCommandLine.executeSqlText(session, "SELECT 99 AS num, 'ok' AS status\ngo\n", null);
			String vert = outBuf.toString("UTF-8");
			check("VERTICAL output has columns and values", vert.contains("NUM") && vert.contains("99") && vert.contains("STATUS"));

			// MARKDOWN
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.MD);
			SqlCommandLine.executeSqlText(session, "SELECT 7 AS n, 'x|y' AS pipe_col\ngo\n", null);
			String md = outBuf.toString("UTF-8");
			check("MD escapes pipe & right-aligns numeric", md.contains("---:") && md.contains("x\\|y"));

			// HTML
			outBuf.reset();
			session.setFormat(SqlCliFormatter.Format.HTML);
			SqlCommandLine.executeSqlText(session, "SELECT 1 AS h\ngo\n", null);
			check("HTML output has table tags", outBuf.toString("UTF-8").contains("<table"));
		}
	}

	private static void testCliEndToEnd(File tempDir) throws Exception
	{
		String url = "jdbc:h2:mem:sqlwc_cli_test;DB_CLOSE_DELAY=-1";

		// --help & --version
		CliResult helpRes = runCliHelper(new String[] { "--help" }, "");
		checkEquals("--help exit 0", SqlCommandLine.EXIT_OK, helpRes.rc);
		check("--help prints usage", helpRes.out.contains("usage: sqlwc"));

		CliResult verRes = runCliHelper(new String[] { "--version" }, "");
		checkEquals("--version exit 0", SqlCommandLine.EXIT_OK, verRes.rc);
		check("--version prints SqlWC", verRes.out.contains("SqlWC"));

		// Unknown switch -> exit 2
		CliResult badOpt = runCliHelper(new String[] { "--does-not-exist" }, "");
		checkEquals("unknown option exit 2", SqlCommandLine.EXIT_USAGE, badOpt.rc);

		// Clean stdout CSV via -q
		CliResult csvRes = runCliHelper(new String[] { "-u", url, "-U", "sa", "-P", "null", "-f", "csv", "-q", "SELECT 1 AS a, 'hello' AS b" }, "");
		checkEquals("-q CSV exit 0", SqlCommandLine.EXIT_OK, csvRes.rc);
		checkEquals("-q CSV pure stdout", "A,B\n1,hello", csvRes.out.replace("\r\n", "\n").trim());
		checkEquals("-q CSV clean stderr", "", csvRes.err.trim());

		// Bad SQL -> exit 1
		CliResult errRes = runCliHelper(new String[] { "-u", url, "-U", "sa", "-P", "null", "-q", "SELECT * FROM MISSING_TBL" }, "");
		checkEquals("bad SQL exit 1", SqlCommandLine.EXIT_ERROR, errRes.rc);
		check("bad SQL error on stderr", errRes.err.contains("MISSING_TBL"));

		// Relative -i file + -V var + -o outputFile using DBXTUNE_ORIG_CWD
		File scriptFile = new File(tempDir, "my_query.sql");
		Files.write(scriptFile.toPath(),
				"CREATE TABLE REL_T (msg VARCHAR(40))\ngo\nINSERT INTO REL_T VALUES ('${msgVal}')\ngo\nSELECT msg FROM REL_T\ngo\n".getBytes(StandardCharsets.UTF_8));
		String prevOrigCwd = System.getProperty("DBXTUNE_ORIG_CWD");
		System.setProperty("DBXTUNE_ORIG_CWD", tempDir.getAbsolutePath());
		try
		{
			CliResult fileRes = runCliHelper(new String[] {
					"-u", url, "-U", "sa", "-P", "null",
					"-V", "msgVal=from_rel_file",
					"-f", "csv",
					"-i", "my_query.sql",
					"-o", "out_rel.csv"
			}, "");
			checkEquals("-i relative file exit 0", SqlCommandLine.EXIT_OK, fileRes.rc);
			File outFile = new File(tempDir, "out_rel.csv");
			check("-o relative output created in ORIG_CWD", outFile.exists());
			String outContent = new String(Files.readAllBytes(outFile.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n").trim();
			checkEquals("-o CSV content matches", "MSG\nfrom_rel_file", outContent);
		}
		finally
		{
			if (prevOrigCwd == null) System.clearProperty("DBXTUNE_ORIG_CWD");
			else System.setProperty("DBXTUNE_ORIG_CWD", prevOrigCwd);
		}

		// Piped stdin with interleaved \set, \format, \tables, \desc, \info
		String stdinScript =
				"\\set val=piped_ok\n"
				+ "\\format jsonl\n"
				+ "SELECT '${val}' AS result\n"
				+ "go\n"
				+ "\\tables REL_T\n"
				+ "\\desc REL_T\n"
				+ "\\info\n";
		CliResult pipeRes = runCliHelper(new String[] { "-u", url, "-U", "sa", "-P", "null" }, stdinScript);
		checkEquals("piped stdin exit 0", SqlCommandLine.EXIT_OK, pipeRes.rc);
		check("piped stdin ran SELECT with \\set", pipeRes.out.contains("\"RESULT\":\"piped_ok\""));
		check("piped stdin ran \\tables", pipeRes.out.contains("\"Table\":\"REL_T\""));
		check("piped stdin ran \\desc", pipeRes.out.contains("\"Column\":\"MSG\""));
		check("piped stdin ran \\info", pipeRes.out.contains("\"Property\":\"vendor\""));
	}

	private static void testProfileLoadingAndConnect(File tempDir) throws Exception
	{
		// Write a real ConnectionProfiles.xml in scratch dir using ConnectionProfile's own XML serializer
		File profFile = new File(tempDir, "ConnectionProfiles.xml");
		ConnectionProfile.JdbcEntry entry = new ConnectionProfile.JdbcEntry();
		entry._jdbcDriver       = "org.h2.Driver";
		entry._jdbcUrl          = "jdbc:h2:mem:sqlwc_prof_test;DB_CLOSE_DELAY=-1";
		entry._jdbcUsername     = "sa";
		entry._jdbcPassword     = "secret123";
		entry._jdbcSavePassword = true;

		// Create the H2 DB with password 'secret123' first so we also test real encrypted password round-trip!
		ConnectionProp initCp = new ConnectionProp();
		initCp.setUrl(entry._jdbcUrl);
		initCp.setUsername("sa");
		initCp.setPassword("secret123");
		DbxConnection keepAlive = DbxConnection.connect(null, initCp);

		String xml =
				"<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<ConnectionProfiles version=\"1.0\">\n"
				+ entry.toXml("TestH2Profile", ConnectionProfile.Type.JDBC, ConnectionProfile.SrvType.JDBC_H2)
				+ "</ConnectionProfiles>\n";
		Files.write(profFile.toPath(), xml.getBytes(StandardCharsets.UTF_8));
		check("Saved XML encrypted the password", xml.contains("encrypted:") && !xml.contains("secret123"));

		ConnectionProfileManager mgr = ConnectionProfileManager.getInstance();
		String prevFile = mgr.getFilename();
		try
		{
			mgr.setFilename(profFile.getAbsolutePath());
			ConnectionProfile loaded = SqlCliSession.lookupProfile("TestH2Profile");
			check("Loaded TestH2Profile from scratch XML", loaded != null);

			CliResult listRes = runCliHelper(new String[] { "--list-profiles", "-f", "csv" }, "");
			checkEquals("--list-profiles exit 0", SqlCommandLine.EXIT_OK, listRes.rc);
			check("--list-profiles contains TestH2Profile", listRes.out.contains("TestH2Profile"));

			CliResult connRes = runCliHelper(new String[] { "-p", "TestH2Profile", "-f", "csv", "-q", "SELECT 123 AS ok" }, "");
			checkEquals("-p profile connect exit 0", SqlCommandLine.EXIT_OK, connRes.rc);
			checkEquals("-p profile query output", "OK\n123", connRes.out.replace("\r\n", "\n").trim());
		}
		finally
		{
			try { keepAlive.close(); } catch (Throwable ignore) {}
			if (prevFile != null && new File(prevFile).exists())
				mgr.setFilename(prevFile);
		}
	}

	private static void testInteractiveRepl() throws Exception
	{
		String url = "jdbc:h2:mem:sqlwc_repl_test;DB_CLOSE_DELAY=-1";
		String replInput =
				"\\connect -u " + url + " -U sa -P null\n"
				+ "\\set prompt=\"[${histnum}] ${server}:${db}${tx}.${lineno}> \"\n"
				+ "SELECT 1 AS a\n"
				+ "UNION ALL\n"
				+ "SELECT 2 AS a\n"
				+ "go\n"
				+ "\\autocommit off\n"
				+ "\\x\n"
				+ "SELECT 42 AS answer\n"
				+ "go\n"
				+ "\\rollback\n"
				+ "\\autocommit on\n"
				+ "\\help\n"
				+ "\\quit\n";

		ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
		ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
		int rc = SqlCommandLine.runCli(
				new String[] { "--no-color" },
				new ByteArrayInputStream(replInput.getBytes(StandardCharsets.UTF_8)),
				new PrintStream(outBuf, true, "UTF-8"),
				new PrintStream(errBuf, true, "UTF-8"),
				true,
				false);

		String out = outBuf.toString("UTF-8");
		String err = errBuf.toString("UTF-8");
		checkEquals("Interactive REPL exit 0", SqlCommandLine.EXIT_OK, rc);
		check("REPL showed disconnected prompt", err.contains("[1] (not connected).1> "));
		check("REPL switched to custom sqsh prompt with lineno 1/2/3", err.contains("[1] h2:PUBLIC.1> ") && err.contains("[1] h2:PUBLIC.2> ") && err.contains("[1] h2:PUBLIC.3> "));
		check("REPL showed tx=* indicator when autocommit off", err.contains("[2] h2:PUBLIC*.1> "));
		check("REPL executed multiline query", out.contains("| 1 |") && out.contains("| 2 |"));
		check("REPL \\x vertical output worked", out.contains("ANSWER") && out.contains("42"));
		check("REPL \\help printed prompt docs", err.contains("Configurable sqsh-style Prompt"));
	}

	private static class CliResult
	{
		final int rc;
		final String out;
		final String err;
		CliResult(int rc, String out, String err) { this.rc = rc; this.out = out; this.err = err; }
	}

	private static CliResult runCliHelper(String[] args, String stdin) throws Exception
	{
		ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
		ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
		int rc = SqlCommandLine.runCli(
				args,
				new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)),
				new PrintStream(outBuf, true, "UTF-8"),
				new PrintStream(errBuf, true, "UTF-8"),
				false,
				false);
		return new CliResult(rc, outBuf.toString("UTF-8"), errBuf.toString("UTF-8"));
	}

	private static void deleteRecursive(File f)
	{
		if (f == null || !f.exists()) return;
		if (f.isDirectory())
		{
			File[] children = f.listFiles();
			if (children != null)
			{
				for (File c : children)
					deleteRecursive(c);
			}
		}
		f.delete();
	}
}

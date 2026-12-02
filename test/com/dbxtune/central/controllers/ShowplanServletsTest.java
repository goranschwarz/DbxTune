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
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.xml.sax.InputSource;

/**
 * Self-contained CLI verification test covering all six standalone Showplan Viewer servlets:
 * <ul>
 *   <li>{@link ShowplanSqlServerServlet}</li>
 *   <li>{@link ShowplanAseServlet}</li>
 *   <li>{@link ShowplanPostgresServlet}</li>
 *   <li>{@link ShowplanOracleServlet}</li>
 *   <li>{@link ShowplanMySqlServlet}</li>
 *   <li>{@link ShowplanDb2Servlet}</li>
 * </ul>
 * Verifies uniform GET/POST markup, asset load order, form fields ({@code srv}, {@code dbname},
 * {@code plan}, {@code sql}), Example Plans dropdown mount, Clear button, XSS escaping of
 * {@code </script>}, and optional inline-script dump for Node.js syntax + runtime verification.
 */
public class ShowplanServletsTest
{
	private static int _passed = 0;

	private static void check(boolean cond, String msg)
	{
		if (!cond)
			throw new AssertionError("FAIL: " + msg);
	}

	private static void runTest(String name, Runnable r)
	{
		r.run();
		_passed++;
		System.out.println("  PASS: " + name);
	}

	private static void checkCommonPage(String vendor, String html, String rendererJs, String expectedExampleMount, String expectedClearBtn, boolean isPost)
	{
		check(html.startsWith("<!DOCTYPE html>"), vendor + ": must emit <!DOCTYPE html>");
		check(html.contains("All Showplan Viewers"), vendor + ": must include All Showplan Viewers navbar link");
		check(html.contains("/scripts/dbxtune/js/dbxShowplanGraph.js"), vendor + ": must load dbxShowplanGraph.js");
		check(html.contains(rendererJs), vendor + ": must load " + rendererJs);
		check(html.indexOf("/scripts/dbxtune/js/dbxShowplanGraph.js") < html.indexOf(rendererJs), vendor + ": dbxShowplanGraph.js must load before " + rendererJs);
		check(html.contains("/scripts/dbxtune/js/dbxShowplan.js"), vendor + ": must load dbxShowplan.js");
		check(html.contains("/scripts/dbxtune/js/dbxShowplanExamples.js"), vendor + ": must load dbxShowplanExamples.js");
		check(html.indexOf("/scripts/dbxtune/js/dbxShowplan.js") < html.indexOf("/scripts/dbxtune/js/dbxShowplanExamples.js"), vendor + ": dbxShowplan.js must load before dbxShowplanExamples.js");
		check(html.contains("/scripts/dbxtune/css/dbxTableInfo.css"), vendor + ": must load dbxTableInfo.css");
		check(html.contains("/scripts/panzoom/4.6.2/panzoom.min.js"), vendor + ": must load panzoom.min.js");
		check(html.contains("id='srv'") && html.contains("id='dbname'"), vendor + ": must render srv and dbname inputs");
		check(html.contains("id='plan'") && html.contains("id='sql'"), vendor + ": must render plan and sql textareas");
		check(html.contains("id='" + expectedExampleMount + "'"), vendor + ": must include Example Plan dropdown mount " + expectedExampleMount);
		check(html.contains("id='" + expectedClearBtn + "'"), vendor + ": must include Clear button " + expectedClearBtn);
		check(html.contains("DbxShowplanExamples.initPageState("), vendor + ": must wire DbxShowplanExamples.initPageState()");
		check(html.contains("vendor:         '" + vendor + "'"), vendor + ": must pass vendor '" + vendor + "'");

		if (isPost)
		{
			check(!html.contains("'</script>"), vendor + ": unescaped </script> must never appear in POST script");
			check(html.contains("<\\/script>"), vendor + ": </script> must be JS-escaped in POST payload");
			check(html.contains("PROD_SRV_01") && html.contains("appdb"), vendor + ": POST page must embed srv and dbname");
			check(html.contains("wl_marker_123") && html.contains("v99.1") && html.contains("ctx_marker_456"), vendor + ": POST page must embed workloadData, dbmsVersion, savedContext");
		}
		else
		{
			check(html.contains("initialPost") && html.contains("null"), vendor + ": GET page must pass null initialPost");
		}
	}

	private static void testSqlServerServlet()
	{
		String getHtml  = ShowplanSqlServerServlet.createHashDrivenOutput();
		String formHtml = ShowplanSqlServerServlet.createPasteFormOutput();
		check(getHtml.equals(formHtml), "SQL Server: createPasteFormOutput() and createHashDrivenOutput() must be unified");
		checkCommonPage("sqlserver", getHtml, "/scripts/dbxtune/js/dbxShowplanSqlServer.js", "ss-showplan-examples-mount", "ss-showplan-clear-btn", false);
		check(getHtml.contains("qp.js") && getHtml.contains("dbxShowplanAnalyzer.js"), "SQL Server: must load qp.js and dbxShowplanAnalyzer.js");

		String postHtml = ShowplanSqlServerServlet.createShowplanOutput(
				"<ShowPlanXML><StmtSimple StatementText=\"SELECT '</script>'\"/></ShowPlanXML>",
				"SELECT '</script>'", "Microsoft SQL Server", "PROD_SRV_01", "appdb",
				"{\"m\":\"wl_marker_123\"}", "SQL Server v99.1", "{\"c\":\"ctx_marker_456\"}");
		checkCommonPage("sqlserver", postHtml, "/scripts/dbxtune/js/dbxShowplanSqlServer.js", "ss-showplan-examples-mount", "ss-showplan-clear-btn", true);
	}

	private static void testAseServlet()
	{
		String getHtml  = ShowplanAseServlet.createHashDrivenOutput();
		String formHtml = ShowplanAseServlet.createPasteFormOutput();
		check(getHtml.equals(formHtml), "ASE: createPasteFormOutput() and createHashDrivenOutput() must be unified");
		checkCommonPage("ase", getHtml, "/scripts/dbxtune/js/dbxShowplanAse.js", "ase-showplan-examples-mount", "ase-showplan-clear-btn", false);
		check(getHtml.contains("dbxPlanCompare.js"), "ASE: must load dbxPlanCompare.js");

		String postHtml = ShowplanAseServlet.createShowplanOutput(
				"<query><text><![CDATA[SELECT '</script>']]></text><plan><planId>42</planId></plan></query>",
				"SELECT '</script>'", "Adaptive Server Enterprise", "true", "PROD_SRV_01", "appdb",
				"{\"m\":\"wl_marker_123\"}", "ASE v99.1", "{\"c\":\"ctx_marker_456\"}", "42");
		checkCommonPage("ase", postHtml, "/scripts/dbxtune/js/dbxShowplanAse.js", "ase-showplan-examples-mount", "ase-showplan-clear-btn", true);
		check(postHtml.contains("selectedPlanId: '42'"), "ASE: POST page must preserve selectedPlanId");
	}

	private static void testPostgresServlet()
	{
		String getHtml = ShowplanPostgresServlet.createPage(null, null, null, null, null, null, null);
		checkCommonPage("postgres", getHtml, "/scripts/dbxtune/js/dbxShowplanPostgres.js", "pg-showplan-examples-mount", "pg-showplan-clear-btn", false);
		check(getHtml.contains("pev2.umd.js") && getHtml.contains("pev2.css"), "Postgres: must load PEV2 assets");

		String postHtml = ShowplanPostgresServlet.createPage(
				"[{\"Plan\":{\"Node Type\":\"Seq Scan\"},\"Query Text\":\"SELECT '</script>'\"}]",
				"SELECT '</script>'", "PROD_SRV_01", "appdb", "PG v99.1",
				"{\"m\":\"wl_marker_123\"}", "{\"c\":\"ctx_marker_456\"}");
		checkCommonPage("postgres", postHtml, "/scripts/dbxtune/js/dbxShowplanPostgres.js", "pg-showplan-examples-mount", "pg-showplan-clear-btn", true);
	}

	private static void testOracleServlet()
	{
		String getHtml = ShowplanOracleServlet.createPage(null, null, null, null, null, null, null);
		checkCommonPage("oracle", getHtml, "/scripts/dbxtune/js/dbxShowplanOracle.js", "ora-showplan-examples-mount", "ora-showplan-clear-btn", false);

		String postHtml = ShowplanOracleServlet.createPage(
				"| Id | Operation |\n|  0 | SELECT STATEMENT | -- '</script>'",
				"SELECT '</script>' FROM dual", "PROD_SRV_01", "appdb", "Oracle v99.1",
				"{\"m\":\"wl_marker_123\"}", "{\"c\":\"ctx_marker_456\"}");
		checkCommonPage("oracle", postHtml, "/scripts/dbxtune/js/dbxShowplanOracle.js", "ora-showplan-examples-mount", "ora-showplan-clear-btn", true);
	}

	private static void testMySqlServlet()
	{
		String getHtml = ShowplanMySqlServlet.createPage(null, null, null, null, null, null, null);
		checkCommonPage("mysql", getHtml, "/scripts/dbxtune/js/dbxShowplanMySql.js", "my-showplan-examples-mount", "my-showplan-clear-btn", false);

		String postHtml = ShowplanMySqlServlet.createPage(
				"{\"query_block\":{\"select_id\":1,\"comment\":\"'</script>'\"}}",
				"SELECT '</script>'", "PROD_SRV_01", "appdb", "MySQL v99.1",
				"{\"m\":\"wl_marker_123\"}", "{\"c\":\"ctx_marker_456\"}");
		checkCommonPage("mysql", postHtml, "/scripts/dbxtune/js/dbxShowplanMySql.js", "my-showplan-examples-mount", "my-showplan-clear-btn", true);
		check(postHtml.contains("dbVendor: 'MySQL'"), "MySQL: must open dialog with dbVendor 'MySQL'");
	}

	private static void testDb2Servlet()
	{
		String getHtml = ShowplanDb2Servlet.createPage(null, null, null, null, null, null, null);
		checkCommonPage("db2", getHtml, "/scripts/dbxtune/js/dbxShowplanDb2.js", "db2-showplan-examples-mount", "db2-showplan-clear-btn", false);
		check(getHtml.contains("showOracleShowplanDialog(") && getHtml.contains("dbVendor: 'DB2/'"), "Db2: must open unified showOracleShowplanDialog with dbVendor 'DB2/'");

		String postHtml = ShowplanDb2Servlet.createPage(
				"{\"planFormat\":\"db2-explain-tables-1\",\"statementText\":\"SELECT '</script>'\"}",
				"SELECT '</script>'", "PROD_SRV_01", "appdb", "Db2 v99.1",
				"{\"m\":\"wl_marker_123\"}", "{\"c\":\"ctx_marker_456\"}");
		checkCommonPage("db2", postHtml, "/scripts/dbxtune/js/dbxShowplanDb2.js", "db2-showplan-examples-mount", "db2-showplan-clear-btn", true);
	}

	private static void validateStrictXmlFiles(File xmlDir) throws Exception
	{
		DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
		dbf.setNamespaceAware(true);
		File[] files = xmlDir.listFiles((d, name) -> name.endsWith(".xml"));
		check(files != null && files.length >= 7, "Expected >= 7 XML example files to validate, got " + (files == null ? 0 : files.length));
		for (File f : files)
		{
			String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
			dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
			System.out.println("    Strict XML valid: " + f.getName());
		}
	}

	private static void dumpInlineScripts(String html, File outDir, String prefix) throws Exception
	{
		Pattern p = Pattern.compile("<script\\s*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE);
		Matcher m = p.matcher(html);
		int idx = 0;
		while (m.find())
		{
			String body = m.group(1);
			if (body != null && !body.trim().isEmpty())
			{
				idx++;
				File f = new File(outDir, prefix + "_script_" + idx + ".js");
				Files.write(f.toPath(), body.getBytes(StandardCharsets.UTF_8));
			}
		}
	}

	public static void main(String[] args) throws Exception
	{
		System.out.println("Running ShowplanServletsTest...");
		runTest("1. ShowplanSqlServerServlet GET/POST/XSS/Examples", ShowplanServletsTest::testSqlServerServlet);
		runTest("2. ShowplanAseServlet GET/POST/XSS/Examples", ShowplanServletsTest::testAseServlet);
		runTest("3. ShowplanPostgresServlet GET/POST/XSS/Examples", ShowplanServletsTest::testPostgresServlet);
		runTest("4. ShowplanOracleServlet GET/POST/XSS/Examples", ShowplanServletsTest::testOracleServlet);
		runTest("5. ShowplanMySqlServlet GET/POST/XSS/Examples", ShowplanServletsTest::testMySqlServlet);
		runTest("6. ShowplanDb2Servlet GET/POST/XSS/Examples", ShowplanServletsTest::testDb2Servlet);

		for (int i = 0; args != null && i + 1 < args.length; i += 2)
		{
			if ("--dump-scripts".equals(args[i]))
			{
				File outDir = new File(args[i + 1]);
				outDir.mkdirs();
				dumpInlineScripts(ShowplanSqlServerServlet.createHashDrivenOutput(), outDir, "ss_get");
				dumpInlineScripts(ShowplanSqlServerServlet.createShowplanOutput("<ShowPlanXML/>", "SELECT 1", "Microsoft SQL Server", "SRV1", "db1", "{\"k\":1}", "16.0", "{}"), outDir, "ss_post");
				dumpInlineScripts(ShowplanAseServlet.createHashDrivenOutput(), outDir, "ase_get");
				dumpInlineScripts(ShowplanAseServlet.createShowplanOutput("<query><plan><planId>1</planId></plan></query>", "SELECT 1", "Adaptive Server Enterprise", "true", "SRV1", "db1", "{\"k\":1}", "16.0", "{}", "1"), outDir, "ase_post");
				dumpInlineScripts(ShowplanPostgresServlet.createPage(null, null, null, null, null, null, null), outDir, "pg_get");
				dumpInlineScripts(ShowplanPostgresServlet.createPage("[{\"Plan\":{\"Node Type\":\"Seq Scan\"}}]", "SELECT 1", "SRV1", "db1", "16.4", "{\"k\":1}", "{}"), outDir, "pg_post");
				dumpInlineScripts(ShowplanOracleServlet.createPage(null, null, null, null, null, null, null), outDir, "ora_get");
				dumpInlineScripts(ShowplanOracleServlet.createPage("| Id | Operation |\n|  0 | SELECT STATEMENT |", "SELECT 1 FROM dual", "SRV1", "FREEPDB1", "19c", "{\"k\":1}", "{}"), outDir, "ora_post");
				dumpInlineScripts(ShowplanMySqlServlet.createPage(null, null, null, null, null, null, null), outDir, "my_get");
				dumpInlineScripts(ShowplanMySqlServlet.createPage("{\"query_block\":{\"select_id\":1}}", "SELECT 1", "SRV1", "mydb", "8.4", "{\"k\":1}", "{}"), outDir, "my_post");
				dumpInlineScripts(ShowplanDb2Servlet.createPage(null, null, null, null, null, null, null), outDir, "db2_get");
				dumpInlineScripts(ShowplanDb2Servlet.createPage("{\"planFormat\":\"db2-explain-tables-1\"}", "SELECT 1", "SRV1", "DB2INST1", "11.5", "{\"k\":1}", "{}"), outDir, "db2_post");
				System.out.println("Dumped inline scripts for all 6 servlets to: " + outDir.getAbsolutePath());
			}
			else if ("--validate-xml-dir".equals(args[i]))
			{
				File xmlDir = new File(args[i + 1]);
				runTest("7. Strict JAXP XML validation of all SQL Server & ASE XML examples", () -> {
					try { validateStrictXmlFiles(xmlDir); }
					catch (Exception e) { throw new RuntimeException(e); }
				});
			}
		}

		System.out.println("ALL " + _passed + " SERVLET TESTS PASSED!");
		System.exit(0);
	}
}

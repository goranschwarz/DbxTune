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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.dbxtune.pcs.report.content.ShowplanLinkBuilder;
import com.dbxtune.pcs.report.content.postgres.PostgresAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.DbUtils;

/**
 * Self-contained CLI verification test for the uniform PostgreSQL Showplan Viewer:
 * <ul>
 *   <li>{@link ShowplanPostgresServlet#createPage} (GET paste form, hash support, POST pre-fill, XSS escaping)</li>
 *   <li>{@link ShowplanIndexServlet#createIndexOutput} (links to /showplan/postgres)</li>
 *   <li>{@link ShowplanLinkBuilder#buildViewPlanLinkHtml} (PostgreSQL DSR link support)</li>
 *   <li>{@link PostgresAbstract#getTableInfoFields} against a real in-memory H2 MonDdlStorage table</li>
 * </ul>
 */
public class ShowplanPostgresTest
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

	private static void testGetPastePage()
	{
		String html = ShowplanPostgresServlet.createPage(null, null, null, null, null, null, null);
		check(html.startsWith("<!DOCTYPE html>"), "Must emit <!DOCTYPE html> standards mode");
		check(html.contains("All Showplan Viewers"), "Must include DbxCentral navbar All Showplan Viewers link");
		check(html.contains("/scripts/dbxtune/js/dbxShowplanGraph.js"), "Must load dbxShowplanGraph.js");
		check(html.contains("/scripts/dbxtune/js/dbxShowplanPostgres.js"), "Must load dbxShowplanPostgres.js");
		check(html.contains("/scripts/pev2/1.24.0/pev2.umd.js"), "Must load PEV2 JS for Use PEV2 toggle");
		check(html.contains("/scripts/pev2/1.24.0/pev2.css"), "Must load PEV2 CSS for Use PEV2 toggle");
		check(html.contains("/scripts/dbxtune/js/dbxShowplan.js"), "Must load dbxShowplan.js");
		check(html.contains("/scripts/dbxtune/css/dbxTableInfo.css"), "Must load dbxTableInfo.css");
		check(html.contains("id='srv'") && html.contains("id='dbname'"), "Must render optional Server & Database inputs");
		check(html.contains("window.location.hash"), "GET page must support #plan=... URL hash fragment");
		check(html.contains("EXPLAIN (ANALYZE, COSTS, VERBOSE, BUFFERS, SETTINGS, FORMAT JSON)"), "Must include How to get the plan card");
		check(html.indexOf("dbxShowplanGraph.js") < html.indexOf("dbxShowplanPostgres.js"), "dbxShowplanGraph.js must load before dbxShowplanPostgres.js");
	}

	private static void testPostPageAndXssEscaping()
	{
		String evilPlan = "[{\"Plan\":{\"Node Type\":\"Seq Scan\",\"Relation Name\":\"t\"},\"Query Text\":\"SELECT '</script><img src=x onerror=alert(1)>'\"}]";
		String evilSql  = "SELECT '</script><script>alert(1)</script>' FROM t";
		String html = ShowplanPostgresServlet.createPage(evilPlan, evilSql, "PROD_PG_01", "appdb", "PostgreSQL 16.4", "{\"calls\":42}", "{\"ddlContext\":\"x\"}");

		check(html.startsWith("<!DOCTYPE html>"), "POST response must emit <!DOCTYPE html>");
		check(html.contains("pgShowplanPasteShow({"), "POST response must auto-open dialog");
		check(html.contains("PROD_PG_01") && html.contains("appdb"), "POST response must preserve srv & dbname");
		check(!html.contains("'</script>"), "Unescaped </script> must never appear inside script string literals");
		check(html.contains("<\\/script>"), "Forward slashes in </script> must be JS-escaped");
	}

	private static void testShowplanIndexAndLinkBuilder()
	{
		String idxHtml = ShowplanIndexServlet.createIndexOutput();
		check(idxHtml.contains("href='/showplan/postgres'"), "ShowplanIndexServlet must link PostgreSQL to /showplan/postgres");
		check(!idxHtml.contains("/showplan/postgres.html"), "ShowplanIndexServlet must no longer link to /showplan/postgres.html");

		String linkHtml = ShowplanLinkBuilder.buildViewPlanLinkHtml(
				"https://dbx.example.org", "plan_1", "SELECT 1",
				DbUtils.DB_PROD_NAME_POSTGRES, "PG_SRV_1", "mydb");
		check(linkHtml.contains("data-path='https://dbx.example.org/showplan/postgres'"), "ShowplanLinkBuilder must map PostgreSQL to /showplan/postgres");
		check(linkHtml.contains("data-plan-id='plan_1'"), "ShowplanLinkBuilder must preserve plan id");
	}

	@SuppressWarnings("unchecked")
	private static void testPostgresGetTableInfoFields()
	{
		// ResultSetTableModel.getValueAsLong falls back to NumberFormat.getInstance() for
		// thousands-separated numbers like "250,000", so pin Locale.US for deterministic testing
		// on non-US developer machines (e.g. sv_SE where ',' is a decimal separator).
		Locale prevLocale = Locale.getDefault();
		Locale.setDefault(Locale.US);
		try (Connection raw = DriverManager.getConnection("jdbc:h2:mem:pg_tableinfo_test;DB_CLOSE_DELAY=-1", "sa", ""))
		{
			try (Statement st = raw.createStatement())
			{
				st.execute("CREATE TABLE \"MonDdlStorage\" ("
						+ "\"dbname\" VARCHAR(128), "
						+ "\"owner\" VARCHAR(128), "
						+ "\"objectName\" VARCHAR(128), "
						+ "\"type\" VARCHAR(32), "
						+ "\"crdate\" TIMESTAMP, "
						+ "\"sampleTime\" TIMESTAMP, "
						+ "\"extraInfoText\" CLOB, "
						+ "\"objectText\" CLOB, "
						+ "\"dependList\" CLOB)");
			}

			String extraInfo = ""
					+ "+------+-----------+------+------------+---------------+-----+-------------+-------------+--------------+-------------+-------------+\n"
					+ "|dbname|schema_name|table_name|row_estimate|partition_count|oid  |total_size_mb|table_size_mb|table_size_pgs|index_size_mb|toast_size_mb|\n"
					+ "+------+-----------+------+------------+---------------+-----+-------------+-------------+--------------+-------------+-------------+\n"
					+ "|appdb |public     |orders|     250,000|              0|16385|      240.500|      180.250|        23,072|       58.250|        2.000|\n"
					+ "+------+-----------+------+------------+---------------+-----+-------------+-------------+--------------+-------------+-------------+\n"
					+ "Rows 1\n"
					+ "\n"
					+ "+------+-----------+------+---------------+------------+-----+----------+-------+----------+--------------------------------------------------+--------------------+------------------------------------------------------------------------------+\n"
					+ "|dbname|schema_name|table_name|index_name     |row_estimate|oid  |size_pages|size_mb|tablespace|description                                       |index_keys          |ddl                                                                           |\n"
					+ "+------+-----------+------+---------------+------------+-----+----------+-------+----------+--------------------------------------------------+--------------------+------------------------------------------------------------------------------+\n"
					+ "|appdb |public     |orders|orders_pkey    |     250,000|16390|     3,200| 25.000|(NULL)    |unique=true, PK=true, excl=false, clustered=false |id                  |CREATE UNIQUE INDEX orders_pkey ON public.orders USING btree (id)             |\n"
					+ "|appdb |public     |orders|idx_orders_cust|     250,000|16391|     4,256| 33.250|(NULL)    |unique=false, PK=false, excl=false, clustered=false|cust_id, created_at |CREATE INDEX idx_orders_cust ON public.orders USING btree (cust_id, created_at) INCLUDE (status)|\n"
					+ "+------+-----------+------+---------------+------------+-----+----------+-------+----------+--------------------------------------------------+--------------------+------------------------------------------------------------------------------+\n"
					+ "Rows 2\n";

			try (PreparedStatement ps = raw.prepareStatement(
					"INSERT INTO \"MonDdlStorage\" VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"))
			{
				ps.setString(1, "appdb");
				ps.setString(2, "public");
				ps.setString(3, "orders");
				ps.setString(4, "r");
				ps.setTimestamp(5, Timestamp.valueOf("2026-01-01 00:00:00"));
				ps.setTimestamp(6, Timestamp.valueOf("2026-12-02 10:00:00"));
				ps.setString(7, extraInfo);
				ps.setString(8, "CREATE TABLE public.orders (id bigint PRIMARY KEY, cust_id bigint, created_at timestamptz, status text);");
				ps.setString(9, "");
				ps.executeUpdate();
			}

			DbxConnection dbxConn = DbxConnection.createDbxConnection(raw);
			Set<String> tables = new LinkedHashSet<>();
			tables.add("public.orders");
			tables.add("orders");
			tables.add("no_such_table");

			Map<String, Map<String, Object>> res = PostgresAbstract.getTableInfoFields(dbxConn, "appdb", tables);
			check(res.size() == 3, "Expected 3 entries in result map, got " + res.size());

			Map<String, Object> orders = res.get("public.orders");
			check(Boolean.TRUE.equals(orders.get("found")), "public.orders must be found");
			check(Long.valueOf(250000L).equals(orders.get("rowTotal")), "rowTotal should be 250000, got " + orders.get("rowTotal"));
			check(Double.valueOf(240.5).equals(orders.get("totalMb")), "totalMb should be 240.5, got " + orders.get("totalMb"));
			check(Double.valueOf(180.2).equals(orders.get("dataMb")), "dataMb should be 180.2 (HALF_EVEN 1dp), got " + orders.get("dataMb"));
			check(Double.valueOf(58.2).equals(orders.get("indexMb")), "indexMb should be 58.2 (HALF_EVEN 1dp), got " + orders.get("indexMb"));
			check(Double.valueOf(2.0).equals(orders.get("toastMb")), "toastMb should be 2.0, got " + orders.get("toastMb"));
			check(Integer.valueOf(2).equals(orders.get("indexCount")), "indexCount should be 2");

			List<Map<String, Object>> idxs = (List<Map<String, Object>>) orders.get("indexes");
			check(idxs != null && idxs.size() == 2, "Expected 2 indexes");
			check("orders_pkey".equals(idxs.get(0).get("indexName")), "First index should be orders_pkey");
			check("idx_orders_cust".equals(idxs.get(1).get("indexName")), "Second index should be idx_orders_cust");
			List<String> inc = (List<String>) idxs.get(1).get("includeCols");
			check(inc != null && inc.size() == 1 && "status".equals(inc.get(0)), "Second index INCLUDE col should be [status], got " + inc);

			check(Boolean.TRUE.equals(res.get("orders").get("found")), "Plain 'orders' lookup must also resolve");
			check(Boolean.FALSE.equals(res.get("no_such_table").get("found")), "Missing table must report found=false");

			// Wrong dbname filter should not match appdb's orders
			Set<String> wrongDbReq = new LinkedHashSet<>();
			wrongDbReq.add("orders");
			Map<String, Map<String, Object>> wrongDbRes = PostgresAbstract.getTableInfoFields(dbxConn, "otherdb", wrongDbReq);
			check(Boolean.FALSE.equals(wrongDbRes.get("orders").get("found")), "Wrong dbname filter must not return appdb table");
		}
		catch (Exception e)
		{
			throw new RuntimeException("H2 test failed: " + e.getMessage(), e);
		}
		finally
		{
			Locale.setDefault(prevLocale);
		}
	}

	private static void dumpInlineScripts(String html, File outDir, String prefix) throws Exception
	{
		Pattern p = Pattern.compile("<script(?:\\s+[^>]*)?>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE);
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
		System.out.println("Running ShowplanPostgresTest...");
		runTest("1. ShowplanPostgresServlet GET paste page & asset order", ShowplanPostgresTest::testGetPastePage);
		runTest("2. ShowplanPostgresServlet POST pre-fill & XSS escaping", ShowplanPostgresTest::testPostPageAndXssEscaping);
		runTest("3. ShowplanIndexServlet & ShowplanLinkBuilder PostgreSQL links", ShowplanPostgresTest::testShowplanIndexAndLinkBuilder);
		runTest("4. PostgresAbstract.getTableInfoFields() on real H2 MonDdlStorage", ShowplanPostgresTest::testPostgresGetTableInfoFields);
		if (args != null && args.length >= 2 && "--dump-html".equals(args[0]))
		{
			File outDir = new File(args[1]);
			outDir.mkdirs();
			String getHtml = ShowplanPostgresServlet.createPage(null, null, null, null, null, null, null);
			String postHtml = ShowplanPostgresServlet.createPage(
					"[{\"Plan\":{\"Node Type\":\"Seq Scan\",\"Relation Name\":\"orders\",\"Actual Total Time\":12.5,\"Actual Rows\":500,\"Actual Loops\":1,\"Plan Rows\":100,\"Total Cost\":25.0}}]",
					"SELECT * FROM public.orders WHERE status = '</script><test>'",
					"PROD_PG_01", "appdb", "PostgreSQL 16.4", "{\"calls\":42}", null);
			Files.write(new File(outDir, "pg_get.html").toPath(), getHtml.getBytes(StandardCharsets.UTF_8));
			Files.write(new File(outDir, "pg_post.html").toPath(), postHtml.getBytes(StandardCharsets.UTF_8));
			dumpInlineScripts(getHtml, outDir, "pg_get");
			dumpInlineScripts(postHtml, outDir, "pg_post");
			System.out.println("Dumped HTML & inline scripts to: " + outDir.getAbsolutePath());
		}
		System.out.println("ALL " + _passed + " JAVA TESTS PASSED!");
		System.exit(0);
	}
}

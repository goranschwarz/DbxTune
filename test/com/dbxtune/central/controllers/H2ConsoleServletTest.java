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
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;

import com.dbxtune.central.pcs.objects.DbxCentralSessions;
import com.dbxtune.utils.NetUtils;

/**
 * End-to-end tests for {@link H2ConsoleServlet} running on a real embedded Jetty server,
 * real H2 {@code WebServlet}, and a real temporary H2 database + H2 TCP server.
 * <p>
 * Run via:
 * {@code java "-Djava.awt.headless=true" "-DDBXTUNE_SAVE_DIR=<tmp>" "-Duser.home=<tmp>" -cp ... com.dbxtune.central.controllers.H2ConsoleServletTest}
 */
public class H2ConsoleServletTest
{
	private static int _passed = 0;

	private static void assertEquals(Object expected, Object actual, String msg)
	{
		if ( ! Objects.equals(expected, actual) )
			throw new AssertionError(msg + ": expected <" + expected + "> but was <" + actual + ">");
	}

	private static void assertTrue(boolean cond, String msg)
	{
		if ( ! cond )
			throw new AssertionError("Assertion failed: " + msg);
	}

	private static void pass(String name)
	{
		_passed++;
		System.out.println("  PASS: " + name);
	}

	private static String extractInputVal(String html, String fieldName)
	{
		Pattern p = Pattern.compile("<input\\b[^>]*\\bname=\"" + Pattern.quote(fieldName) + "\"[^>]*\\bvalue=\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);
		Matcher m = p.matcher(html);
		assertTrue(m.find(), "Expected input name='" + fieldName + "' in HTML");
		return m.group(1);
	}

	private static String urlEnc(String s)
	{
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	private static HttpResponse<String> httpGet(HttpClient client, String url) throws Exception
	{
		HttpRequest req = HttpRequest.newBuilder(URI.create(url)).GET().build();
		return client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	private static HttpResponse<String> httpPostForm(HttpClient client, String url, String formBody) throws Exception
	{
		HttpRequest req = HttpRequest.newBuilder(URI.create(url))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8))
				.build();
		return client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	private static String openFreshSession(HttpClient client, String baseUrl, String query) throws Exception
	{
		String url = baseUrl + "/admin/h2console/" + (query != null && !query.isEmpty() ? "?" + query : "");
		HttpResponse<String> r = httpGet(client, url);
		assertEquals(200, r.statusCode(), "GET " + url);
		String sid = H2ConsoleServlet.extractRedirectSessionId(r.body());
		assertTrue(sid != null && !sid.isEmpty(), "Expected jsessionid redirect from " + url + ", body=" + r.body());
		return sid;
	}

	private static void deleteRecursive(Path root)
	{
		if (root == null || !Files.exists(root))
			return;
		try
		{
			Files.walk(root)
					.sorted(Comparator.reverseOrder())
					.forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignore) {} });
		}
		catch (IOException ignore) {}
	}

	public static void main(String[] args) throws Exception
	{
		Path tmpRoot = Files.createTempDirectory("h2console-servlet-test-");
		Path infoDir = Files.createDirectories(tmpRoot.resolve("info"));
		Path dataDir = Files.createDirectories(tmpRoot.resolve("data"));
		Path h2PropsDir = Files.createDirectories(tmpRoot.resolve("h2props"));

		org.h2.tools.Server collectorTcp = null;
		org.h2.tools.Server centralTcp   = null;
		Server jetty = null;

		try
		{
			// 1. Create real temp H2 databases: active collector recording, older recording, and central DB
			String activeDbName  = "PROD_A1_ASE_2026-12-01";
			String olderDbName   = "PROD_A1_ASE_2026-11-30";
			String siblingDbName = "PROD_A1_ASE_2_2026-12-01";
			String stoppedOld    = "STOPPED_SRV_2026-11-29";
			String stoppedNew    = "STOPPED_SRV_2026-11-30";
			String centralDbName = "DBXTUNE_CENTRAL_DB";

			for (String db : new String[] { activeDbName, olderDbName, siblingDbName, stoppedOld, stoppedNew, centralDbName })
			{
				String fileUrl = "jdbc:h2:file:" + dataDir.resolve(db).toAbsolutePath();
				try (Connection c = DriverManager.getConnection(fileUrl, "sa", "");
				     Statement st = c.createStatement())
				{
					st.execute("CREATE TABLE IF NOT EXISTS T_CHECK (ID INT)");
				}
			}

			// 2. Start real H2 TCP servers on free local ports
			int collectorTcpPort = NetUtils.getFirstFreeLocalPortNumber(29192);
			int centralTcpPort   = NetUtils.getFirstFreeLocalPortNumber(collectorTcpPort + 1);
			assertTrue(collectorTcpPort > 0 && centralTcpPort > 0, "Expected free local ports for H2 TCP servers");

			collectorTcp = org.h2.tools.Server.createTcpServer(
					"-tcpDaemon", "-tcpPort", String.valueOf(collectorTcpPort),
					"-ifExists", "-baseDir", dataDir.toAbsolutePath().toString()).start();
			centralTcp = org.h2.tools.Server.createTcpServer(
					"-tcpDaemon", "-tcpPort", String.valueOf(centralTcpPort),
					"-ifExists", "-baseDir", dataDir.toAbsolutePath().toString()).start();

			String collectorActiveUrl = "jdbc:h2:tcp://localhost:" + collectorTcpPort + "/" + activeDbName;
			String expectedActiveUrl  = collectorActiveUrl + ";IFEXISTS=TRUE";
			String expectedCentralUrl = "jdbc:h2:tcp://localhost:" + centralTcpPort + "/" + centralDbName + ";IFEXISTS=TRUE";
			String expectedStoppedUrl = "jdbc:h2:tcp://localhost:" + centralTcpPort + "/" + stoppedNew + ";IFEXISTS=TRUE";
			String remoteUrl          = "jdbc:h2:tcp://remote-box.example.com:19092/REMOTE_SRV_2026-12-01";
			String expectedRemoteUrl  = remoteUrl + ";IFEXISTS=TRUE";

			// Write local running collector .dbxtune info file for PROD_A1_ASE
			Files.writeString(
					infoDir.resolve("PROD_A1_ASE.dbxtune"),
					"pcs.h2.jdbc.url=" + collectorActiveUrl.replace(":", "\\:") + "\n",
					StandardCharsets.UTF_8);

			// Build realistic central session list
			String localCanonicalHost = java.net.InetAddress.getLocalHost().getCanonicalHostName();
			Timestamp now = new Timestamp(System.currentTimeMillis());
			List<DbxCentralSessions> fakeSessions = new ArrayList<>();
			fakeSessions.add(new DbxCentralSessions(now, 0, "PROD_A1_ASE", "PROD_A1_ASE", "dbhost1", "AseTune", "1.0", "1",
					localCanonicalHost, 60, collectorActiveUrl, null, 10, now, "", "", null));
			fakeSessions.add(new DbxCentralSessions(now, 0, "STOPPED_SRV", "STOPPED_SRV", "dbhost2", "PostgresTune", "1.0", "1",
					localCanonicalHost, 60, "jdbc:h2:tcp://127.0.1.1:19099/STOPPED_SRV_2026-11-30", null, 10, now, "", "", null));
			fakeSessions.add(new DbxCentralSessions(now, 0, "REMOTE_SRV", "REMOTE_SRV", "dbhost3", "SqlServerTune", "1.0", "1",
					"remote-box.example.com", 60, remoteUrl, null, 10, now, "", "", null));
			fakeSessions.add(new DbxCentralSessions(now, 0, "DbxcLocalMetrics", "DbxcLocalMetrics", localCanonicalHost, "DbxCentral", "1.0", "1",
					localCanonicalHost, 60, null, null, 10, now, "", "", null));

			// 3. Mount H2ConsoleServlet on a real embedded Jetty server (ephemeral port)
			final int centralPortFinal = centralTcpPort;
			H2ConsoleServlet servlet = new H2ConsoleServlet()
			{
				private static final long serialVersionUID = 1L;
				@Override protected File getInfoDir() { return infoDir.toFile(); }
				@Override protected File getDataDir() { return dataDir.toFile(); }
				@Override protected int  getCentralH2TcpPort() { return centralPortFinal; }
				@Override protected List<DbxCentralSessions> getCentralSessions() { return fakeSessions; }
				@Override protected LoginDefaults resolveDbxCentralDefaults()
				{
					return new LoginDefaults("DbxCentral", H2_DRIVER, expectedCentralUrl, H2_DEFAULT_USER, null);
				}
			};

			jetty = new Server(0);
			ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.SESSIONS);
			ctx.setContextPath("/");
			ServletHolder holder = new ServletHolder("H2Console", servlet);
			holder.setInitParameter("webAllowOthers", "true");
			holder.setInitParameter("ifExists",       "true");
			holder.setInitParameter("properties",     h2PropsDir.toAbsolutePath().toString());
			ctx.addServlet(holder, "/admin/h2console/*");
			jetty.setHandler(ctx);
			jetty.start();

			int httpPort = ((ServerConnector) jetty.getConnectors()[0]).getLocalPort();
			String baseUrl = "http://127.0.0.1:" + httpPort;
			HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

			// --- Test 1: No trailing slash preserves query string ---
			{
				HttpResponse<String> r = httpGet(client, baseUrl + "/admin/h2console?srvName=PROD_A1_ASE");
				assertEquals(302, r.statusCode(), "Redirect without trailing slash");
				String loc = r.headers().firstValue("Location").orElse("");
				assertTrue(loc.endsWith("/admin/h2console/?srvName=PROD_A1_ASE"), "Query string preserved in Location: " + loc);
				pass("redirect without trailing slash preserves query string");
			}

			// --- Test 2: ?srvName=PROD_A1_ASE pre-fills active recording, widens inputs, populates picker ---
			String activeSid;
			{
				activeSid = openFreshSession(client, baseUrl, "srvName=PROD_A1_ASE");
				HttpResponse<String> r = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + activeSid);
				assertEquals(200, r.statusCode(), "login.jsp status");
				String html = r.body();

				assertEquals("DbxTune - PROD_A1_ASE", extractInputVal(html, "name"),   "prefilled setting name");
				assertEquals("org.h2.Driver",         extractInputVal(html, "driver"), "prefilled driver");
				assertEquals(expectedActiveUrl,       extractInputVal(html, "url"),    "prefilled JDBC URL");
				assertEquals("sa",                    extractInputVal(html, "user"),   "prefilled user");
				assertTrue(html.contains("style=\"width:520px; max-width:75vw;\""), "URL input widened");
				assertTrue(html.contains("id=\"dbx-h2-picker\""), "DbxTune Database picker present");
				assertTrue(html.contains("optgroup label=\"Current Recordings\""), "Current Recordings optgroup present");
				assertTrue(html.contains("optgroup label=\"DbxCentral\""), "DbxCentral optgroup present");
				assertTrue(html.contains("optgroup label=\"Older Recordings - PROD_A1_ASE\""), "Older Recordings optgroup present");
				assertTrue(html.contains(olderDbName), "Older recording included in picker");
				assertTrue(!html.contains(siblingDbName), "Sibling server PROD_A1_ASE_2 must NOT match PROD_A1_ASE prefix");
				// Verify older recordings optgroup does not duplicate the active recording
				int olderIdx = html.indexOf("Older Recordings - PROD_A1_ASE");
				int olderEnd = html.indexOf("</optgroup>", olderIdx);
				assertTrue(olderIdx > 0 && olderEnd > olderIdx, "Expected closing </optgroup> for Older Recordings");
				String olderSection = html.substring(olderIdx, olderEnd);
				assertTrue(!olderSection.contains(activeDbName), "Active recording must not be duplicated under Older Recordings: " + olderSection);
				assertTrue(html.contains("f.elements['name'].value="), "Picker onchange uses f.elements['name'] (not f.name)");
				pass("?srvName=PROD_A1_ASE pre-fills active recording + widened box + DbxTune picker");
			}

			// --- Test 3: Real H2 test.do + login.do + logout.do against real H2 DB ---
			{
				String form = "name=" + urlEnc("DbxTune - PROD_A1_ASE")
						+ "&driver=" + urlEnc("org.h2.Driver")
						+ "&url=" + urlEnc(expectedActiveUrl)
						+ "&user=" + urlEnc("sa")
						+ "&password=";

				HttpResponse<String> testResp = httpPostForm(client, baseUrl + "/admin/h2console/test.do?jsessionid=" + activeSid, form);
				assertEquals(200, testResp.statusCode(), "test.do status");
				assertTrue(testResp.body().contains("class=\"success\""), "test.do succeeded: " + testResp.body());
				assertEquals("DbxTune - PROD_A1_ASE", extractInputVal(testResp.body(), "name"), "test.do preserves setting name");
				assertEquals(expectedActiveUrl,       extractInputVal(testResp.body(), "url"),  "test.do preserves URL");

				HttpResponse<String> loginResp = httpPostForm(client, baseUrl + "/admin/h2console/login.do?jsessionid=" + activeSid, form);
				assertEquals(200, loginResp.statusCode(), "login.do status");
				assertTrue(loginResp.body().toLowerCase().contains("<frameset"), "login.do connected and returned frame.jsp: " + loginResp.body());

				HttpResponse<String> logoutResp = httpGet(client, baseUrl + "/admin/h2console/logout.do?jsessionid=" + activeSid);
				assertEquals(200, logoutResp.statusCode(), "logout.do status");
				pass("real H2 test.do, login.do (connect), and logout.do succeed");
			}

			// --- Test 4: Failed login.do preserves submitted fields instead of reverting to default ---
			{
				String sid = openFreshSession(client, baseUrl, "srvName=PROD_A1_ASE");
				String badUrl = "jdbc:h2:tcp://localhost:" + collectorTcpPort + "/DOES_NOT_EXIST;IFEXISTS=TRUE";
				String form = "name=" + urlEnc("My Custom Attempt")
						+ "&driver=" + urlEnc("org.h2.Driver")
						+ "&url=" + urlEnc(badUrl)
						+ "&user=" + urlEnc("customuser")
						+ "&password=wrong";

				HttpResponse<String> failResp = httpPostForm(client, baseUrl + "/admin/h2console/login.do?jsessionid=" + sid, form);
				assertEquals(200, failResp.statusCode(), "failed login.do status");
				assertTrue(failResp.body().contains("class=\"error\""), "failed login.do renders error message");
				assertEquals("My Custom Attempt", extractInputVal(failResp.body(), "name"), "failed login preserves setting name");
				assertEquals(badUrl,              extractInputVal(failResp.body(), "url"),  "failed login preserves submitted URL");
				assertEquals("customuser",        extractInputVal(failResp.body(), "user"), "failed login preserves submitted user");
				pass("failed login.do preserves submitted fields");
			}

			// --- Test 5: Switching H2 Saved Settings is NOT overridden by prefill ---
			{
				String sid = openFreshSession(client, baseUrl, "srvName=PROD_A1_ASE");
				HttpResponse<String> r1 = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sid);
				assertEquals(expectedActiveUrl, extractInputVal(r1.body(), "url"), "initial prefill active");

				// Pick another saved setting via H2's Saved Settings dropdown (index.do?setting=...)
				HttpResponse<String> rSwitch = httpGet(client, baseUrl + "/admin/h2console/index.do?jsessionid=" + sid + "&setting=" + urlEnc("Generic H2 (Embedded)"));
				assertEquals(200, rSwitch.statusCode(), "index.do setting switch status");

				HttpResponse<String> r2 = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sid);
				assertEquals("Generic H2 (Embedded)", extractInputVal(r2.body(), "name"), "switched saved setting name");
				assertTrue(!expectedActiveUrl.equals(extractInputVal(r2.body(), "url")), "switched saved setting URL must not be overridden");
				pass("switching H2 Saved Settings is not overridden");
			}

			// --- Test 6: Stopped local collector resolves newest local .mv.db via DbxCentral TCP ---
			{
				String sid = openFreshSession(client, baseUrl, "srvName=STOPPED_SRV");
				HttpResponse<String> r = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sid);
				assertEquals("DbxTune - STOPPED_SRV", extractInputVal(r.body(), "name"), "stopped local server name");
				assertEquals(expectedStoppedUrl,      extractInputVal(r.body(), "url"),  "stopped local server newest offline URL");
				pass("stopped local collector resolves newest local .mv.db via central TCP");
			}

			// --- Test 7: Remote collector uses session.getCollectorCurrentUrl() ---
			{
				String sid = openFreshSession(client, baseUrl, "srvName=REMOTE_SRV");
				HttpResponse<String> r = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sid);
				assertEquals("DbxTune - REMOTE_SRV", extractInputVal(r.body(), "name"), "remote server name");
				assertEquals(expectedRemoteUrl,      extractInputVal(r.body(), "url"),  "remote server URL");
				pass("remote collector uses collectorCurrentUrl");
			}

			// --- Test 8: No params & DbxcLocalMetrics default to DbxCentral DB ---
			{
				String sid1 = openFreshSession(client, baseUrl, "");
				HttpResponse<String> r1 = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sid1);
				assertEquals("DbxCentral",       extractInputVal(r1.body(), "name"), "default setting name");
				assertEquals(expectedCentralUrl, extractInputVal(r1.body(), "url"),  "default central DB URL");

				String sid2 = openFreshSession(client, baseUrl, "srvName=DbxcLocalMetrics");
				HttpResponse<String> r2 = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sid2);
				assertEquals("DbxCentral",       extractInputVal(r2.body(), "name"), "DbxcLocalMetrics setting name");
				assertEquals(expectedCentralUrl, extractInputVal(r2.body(), "url"),  "DbxcLocalMetrics central DB URL");
				pass("no params and DbxcLocalMetrics default to DbxCentral DB");
			}

			// --- Test 9: Explicit ?url= + XSS attribute escaping ---
			{
				String xssPayload = "jdbc:h2:tcp://host/db\"><script>alert(1)</script>";
				String sid = openFreshSession(client, baseUrl, "url=" + urlEnc(xssPayload) + "&user=" + urlEnc("sa'\"<x>"));
				HttpResponse<String> r = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sid);
				String html = r.body();
				assertTrue(!html.contains("<script>alert(1)</script>"), "XSS script tag must be escaped");
				assertTrue(html.contains("&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;"), "XSS payload properly HTML-escaped in URL value");
				assertTrue(html.contains("sa&#39;&quot;&lt;x&gt;"), "User attribute properly HTML-escaped");
				pass("explicit ?url= and XSS HTML attribute escaping");
			}

			// --- Test 10: Concurrent sessions do not interfere ---
			{
				String sidA = openFreshSession(client, baseUrl, "srvName=PROD_A1_ASE");
				String sidB = openFreshSession(client, baseUrl, "srvName=REMOTE_SRV");

				HttpResponse<String> rA = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sidA);
				HttpResponse<String> rB = httpGet(client, baseUrl + "/admin/h2console/login.jsp?jsessionid=" + sidB);

				assertEquals(expectedActiveUrl, extractInputVal(rA.body(), "url"), "session A URL intact");
				assertEquals(expectedRemoteUrl, extractInputVal(rB.body(), "url"), "session B URL intact");
				pass("concurrent sessions stay isolated");
			}

			System.out.println("ALL " + _passed + " H2ConsoleServletTest checks PASSED!");
		}
		finally
		{
			if (jetty != null)        try { jetty.stop(); } catch (Exception ignore) {}
			if (collectorTcp != null) try { collectorTcp.stop(); } catch (Exception ignore) {}
			if (centralTcp != null)   try { centralTcp.stop(); } catch (Exception ignore) {}
			deleteRecursive(tmpRoot);
		}
	}
}

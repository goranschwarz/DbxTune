/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is a family of sub-products *Tune, hence the Dbx
 *
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 ******************************************************************************/
package com.dbxtune.central.mcp;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.servlet.DispatcherType;
import javax.servlet.http.HttpServletRequest;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.controllers.MandatoryLoginFilter;
import com.dbxtune.central.controllers.OAuthProtectedResourceServlet;
import com.dbxtune.central.controllers.OAuthStubServlet;
import com.dbxtune.utils.Configuration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * End-to-end embedded Jetty test suite for DbxCentral MCP v2 (2026-07-28)
 * with dual-era v1 backward compatibility, Streamable HTTP validation,
 * tool annotations / isError / structuredContent, and OAuth security hardening.
 * <p>
 * Run directly via {@code java com.dbxtune.central.mcp.McpV2Test}.
 */
public class McpV2Test
{
	private static final ObjectMapper OM = new ObjectMapper();
	private static final String TEST_TOKEN = "test-mcp-secret-token-42";
	private static int _passed = 0;

	private static void assertEquals(Object expected, Object actual, String msg)
	{
		if (!Objects.equals(expected, actual))
			throw new AssertionError(msg + " -- expected <" + expected + "> but was <" + actual + ">");
	}

	private static void assertTrue(boolean cond, String msg)
	{
		if (!cond)
			throw new AssertionError("Assertion failed: " + msg);
	}

	private static void assertFalse(boolean cond, String msg)
	{
		if (cond)
			throw new AssertionError("Assertion failed (expected false): " + msg);
	}

	private static void pass(String name)
	{
		_passed++;
		System.out.println("  [PASS] " + name);
	}

	public static void main(String[] args) throws Exception
	{
		Path tempRoot   = Files.createTempDirectory("dbxtune-mcp-v2-test-");
		Path reportsDir = tempRoot.resolve("reports");
		Files.createDirectories(reportsDir);

		// Create sample Daily Summary Report files for tool testing (structuredContent + plain text)
		String sampleDsrHtml =
				"<html><body>"
				+ "<h5><b>Daily Summary Report for Servername: SRV_ALPHA</b></h5>"
				+ "<!-- ==================== -->\n"
				+ "<!-- Wait Statistics -->\n"
				+ "<!-- ==================== -->\n"
				+ "<div><table><tr><th>WaitType</th><th>WaitMs</th></tr>"
				+ "<tr><td>PAGEIOLATCH_SH</td><td>12345</td></tr></table></div>"
				+ "<!-- ==================== -->\n"
				+ "<!-- CPU Usage -->\n"
				+ "<!-- ==================== -->\n"
				+ "<p>Average CPU: 42%</p>"
				+ "</body></html>";
		Files.writeString(reportsDir.resolve("SRV_ALPHA.2026-12-01_0005.html"), sampleDsrHtml, StandardCharsets.UTF_8);
		Files.writeString(reportsDir.resolve("SRV_BETA.2026-12-01_0005.-NTR-.html"), "<html><body></body></html>", StandardCharsets.UTF_8);

		System.setProperty("DBXTUNE_CENTRAL_REPORTS_DIR", reportsDir.toString());

		try
		{
			testIpSpoofingAndOriginHelpers();
			testEnabledServerFlows(true);   // login.mandatory = true
			testOAuthFlowOnLoopback();      // login.mandatory = false (local loopback OAuth PKCE + RFC 9207)
			testDisabledMcpEndpoints();     // mcp.enabled = false -> 404 everywhere
			System.out.println("\nALL MCP v2 TESTS PASSED (" + _passed + " checks)");
		}
		finally
		{
			deleteRecursively(tempRoot);
		}
		System.exit(0);
	}

	private static void testIpSpoofingAndOriginHelpers()
	{
		Set<String> onlyLocal = McpController.parseHostList("127.0.0.1");
		Set<String> onlyCorp  = McpController.parseHostList("10.20.30.40");

		// External attacker spoofing X-Forwarded-For: 127.0.0.1 MUST be blocked
		HttpServletRequest spoofReq = mockReq("203.0.113.9", Map.of("X-Forwarded-For", "127.0.0.1"));
		assertFalse(McpController.isIpAllowed(spoofReq, onlyLocal), "Spoofed X-Forwarded-For from non-loopback peer must be rejected");
		assertEquals("203.0.113.9", McpController.getEffectiveClientIp(spoofReq), "Effective IP ignores X-Forwarded-For from non-loopback peer");

		// Local reverse proxy (127.0.0.1) forwarding external client 10.20.30.40
		HttpServletRequest proxiedReq = mockReq("127.0.0.1", Map.of("X-Forwarded-For", "10.20.30.40, 127.0.0.1"));
		assertFalse(McpController.isIpAllowed(proxiedReq, onlyLocal), "Proxied external client must not match 127.0.0.1 allowlist");
		assertTrue (McpController.isIpAllowed(proxiedReq, onlyCorp),  "Proxied allowlisted client must pass via local proxy");

		// Direct loopback without X-Forwarded-For
		HttpServletRequest directLoopback = mockReq("127.0.0.1", Map.of());
		assertTrue(McpController.isIpAllowed(directLoopback, onlyLocal), "Direct loopback allowed");
		HttpServletRequest directIpv6Loopback = mockReq("0:0:0:0:0:0:0:1", Map.of());
		assertTrue(McpController.isIpAllowed(directIpv6Loopback, onlyLocal), "IPv6 loopback matches 127.0.0.1 allowlist");

		pass("IP allowlist & X-Forwarded-For anti-spoofing");
	}

	private static void testEnabledServerFlows(boolean loginMandatory) throws Exception
	{
		Configuration conf = new Configuration();
		conf.setProperty(McpController.PROPKEY_enabled,          true);
		conf.setProperty(McpController.PROPKEY_apiToken,         TEST_TOKEN);
		conf.setProperty(McpController.PROPKEY_allowedHosts,     "127.0.0.1");
		conf.setProperty(McpController.PROPKEY_exposeDbmsConfig, true);
		conf.setProperty(McpController.PROPKEY_sseNotifications, false);
		conf.setProperty(DbxTuneCentral.PROPKEY_login_mandatory, loginMandatory);
		Configuration.setInstance(Configuration.SYSTEM_CONF, conf);

		Server server = startEmbeddedJetty();
		int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
		String baseUrl = "http://127.0.0.1:" + port;
		HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

		try
		{
			// 1. Auth challenge with login.mandatory=true: MandatoryLoginFilter must delegate /mcp to McpController
			{
				HttpResponse<String> r = post(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "server/discover"
				), v2Body("1", "server/discover", "{}"));
				assertEquals(401, r.statusCode(), "Missing Bearer token must return 401");
				String wwwAuth = r.headers().firstValue("WWW-Authenticate").orElse("");
				assertTrue(wwwAuth.contains("resource_metadata=\"" + baseUrl + "/.well-known/oauth-protected-resource/mcp\""),
						"401 WWW-Authenticate must include RFC 9728 resource_metadata, got: " + wwwAuth);
				pass("MandatoryLoginFilter delegation + 401 WWW-Authenticate resource_metadata");
			}

			// 2. Wrong Bearer token -> 401
			{
				HttpResponse<String> r = post(client, baseUrl + "/mcp", Map.of(
						"Authorization", "Bearer wrong-token",
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "server/discover"
				), v2Body("1", "server/discover", "{}"));
				assertEquals(401, r.statusCode(), "Invalid Bearer token must return 401");
				pass("Invalid Bearer token rejected (401)");
			}

			// 3. Origin DNS-rebinding guard (403 on evil Origin, 200 on same-origin)
			{
				HttpResponse<String> rEvil = post(client, baseUrl + "/mcp", Map.of(
						"Authorization", "Bearer " + TEST_TOKEN,
						"Origin", "https://evil.example.com",
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "server/discover"
				), v2Body("1", "server/discover", "{}"));
				assertEquals(403, rEvil.statusCode(), "Untrusted Origin must return 403");

				HttpResponse<String> rSame = post(client, baseUrl + "/mcp", Map.of(
						"Authorization", "Bearer " + TEST_TOKEN,
						"Origin", baseUrl,
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "server/discover"
				), v2Body("1", "server/discover", "{}"));
				assertEquals(200, rSame.statusCode(), "Same-origin request must succeed");
				assertEquals(baseUrl, rSame.headers().firstValue("Access-Control-Allow-Origin").orElse(""), "CORS echo");

				HttpResponse<String> rOptBad = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/mcp"))
						.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
						.header("Origin", "https://evil.example.com").build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(403, rOptBad.statusCode(), "OPTIONS with untrusted Origin must return 403");

				HttpResponse<String> rOptOk = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/mcp"))
						.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
						.header("Origin", baseUrl).build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(204, rOptOk.statusCode(), "OPTIONS with same-origin must return 204");
				pass("Origin DNS-rebinding protection & OPTIONS preflight");
			}

			// 4. MCP v2 server/discover + integer id preservation
			{
				HttpResponse<String> r = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "server/discover"
				), v2Body("42", "server/discover", "{}"));
				assertEquals(200, r.statusCode(), "server/discover HTTP 200");
				assertEquals("2026-07-28", r.headers().firstValue("MCP-Protocol-Version").orElse(""), "Response header version");

				JsonNode root = OM.readTree(r.body());
				assertTrue(root.get("id").isInt() && root.get("id").asInt() == 42, "Integer JSON-RPC id must stay integer 42, got: " + root.get("id"));
				JsonNode res = root.get("result");
				assertEquals("complete", res.path("resultType").asText(), "server/discover resultType");
				assertEquals("private",  res.path("cacheScope").asText(), "server/discover cacheScope");
				assertTrue(res.path("ttlMs").asLong() > 0, "server/discover ttlMs > 0");
				assertEquals("DbxCentral", res.path("_meta").path(McpHandler.META_SERVER_INFO).path("name").asText(), "serverInfo name");
				assertTrue(res.path("supportedVersions").isArray() && res.path("supportedVersions").get(0).asText().equals("2026-07-28"),
						"supportedVersions starts with 2026-07-28");
				pass("MCP v2 server/discover + integer id preservation");
			}

			// 5. MCP v2 tools/list: annotations, titles, schema types/enums, caching, string id preservation
			{
				HttpResponse<String> r = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "tools/list"
				), v2Body("\"req-tools-1\"", "tools/list", "{}"));
				assertEquals(200, r.statusCode(), "tools/list HTTP 200");
				JsonNode root = OM.readTree(r.body());
				assertTrue(root.get("id").isTextual() && "req-tools-1".equals(root.get("id").asText()), "String id preserved");
				JsonNode res = root.get("result");
				assertEquals("complete", res.path("resultType").asText(), "tools/list resultType");
				assertEquals("private",  res.path("cacheScope").asText(), "tools/list cacheScope");
				assertTrue(res.path("ttlMs").asLong() > 0, "tools/list ttlMs");

				JsonNode tools = res.get("tools");
				assertEquals(28, tools.size(), "All 28 tools returned when exposeDbmsConfig=true");
				int readOnlyCount = 0;
				boolean checkedActiveStmt = false;
				boolean checkedTopQueries = false;
				boolean checkedTrigger    = false;
				for (JsonNode t : tools)
				{
					assertTrue(t.hasNonNull("title") && !t.get("title").asText().isEmpty(), "Tool has title: " + t.path("name"));
					JsonNode ann = t.get("annotations");
					assertTrue(ann != null && ann.isObject(), "Tool has annotations: " + t.path("name"));
					assertFalse(ann.get("openWorldHint").asBoolean(true), "openWorldHint=false on " + t.path("name"));
					if (ann.get("readOnlyHint").asBoolean(false))
						readOnlyCount++;

					String name = t.get("name").asText();
					if ("get_active_statements".equals(name))
					{
						assertEquals("boolean", t.path("inputSchema").path("properties").path("includePlan").path("type").asText(), "includePlan boolean type");
						checkedActiveStmt = true;
					}
					else if ("get_top_queries".equals(name))
					{
						assertTrue(t.path("inputSchema").path("properties").path("rankBy").path("enum").isArray(), "rankBy has enum");
						assertEquals("integer", t.path("inputSchema").path("properties").path("topN").path("type").asText(), "topN integer type");
						checkedTopQueries = true;
					}
					else if ("trigger_query_store_extract".equals(name))
					{
						assertFalse(ann.get("readOnlyHint").asBoolean(true),    "trigger_query_store_extract readOnlyHint=false");
						assertFalse(ann.get("destructiveHint").asBoolean(true), "trigger_query_store_extract destructiveHint=false");
						assertTrue (ann.get("idempotentHint").asBoolean(false), "trigger_query_store_extract idempotentHint=true");
						checkedTrigger = true;
					}
				}
				assertEquals(27, readOnlyCount, "27 read-only tools + 1 action tool");
				assertTrue(checkedActiveStmt && checkedTopQueries && checkedTrigger, "Schema checks ran");
				pass("MCP v2 tools/list (annotations, titles, types, enums, cache hints)");
			}

			// 6. MCP v2 tools/call: structuredContent (JSON tool), plain text (DSR section), isError=true (runtime error), -32602 (unknown tool)
			{
				// 6a. JSON tool -> structuredContent + text fallback
				HttpResponse<String> rJson = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "tools/call",
						"Mcp-Name",   "list_daily_reports"
				), v2Body("10", "tools/call", "{\"name\":\"list_daily_reports\",\"arguments\":{}}"));
				assertEquals(200, rJson.statusCode(), "list_daily_reports HTTP 200");
				JsonNode resJson = OM.readTree(rJson.body()).get("result");
				assertEquals("complete", resJson.path("resultType").asText(), "tools/call resultType");
				assertFalse(resJson.path("isError").asBoolean(true), "list_daily_reports isError=false");
				assertEquals(2, resJson.path("structuredContent").path("count").asInt(), "structuredContent populated with 2 DSRs");
				assertTrue(resJson.path("content").get(0).path("text").asText().contains("SRV_ALPHA"), "TextContent fallback populated");

				// 6b. Plain text tool (DSR section) -> no structuredContent
				HttpResponse<String> rText = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "tools/call",
						"Mcp-Name",   "get_daily_report_section"
				), v2Body("11", "tools/call", "{\"name\":\"get_daily_report_section\",\"arguments\":{\"serverName\":\"SRV_ALPHA\",\"section\":\"Wait Statistics\"}}"));
				assertEquals(200, rText.statusCode(), "get_daily_report_section HTTP 200");
				JsonNode resText = OM.readTree(rText.body()).get("result");
				assertEquals("complete", resText.path("resultType").asText(), "DSR section resultType");
				assertFalse(resText.path("isError").asBoolean(true), "DSR section isError=false");
				assertFalse(resText.has("structuredContent"), "Plain text tool omits structuredContent");
				assertTrue(resText.path("content").get(0).path("text").asText().contains("PAGEIOLATCH_SH"), "Plain text section extracted");

				// 6c. Tool execution error (missing DSR / missing required tool arg) -> isError=true (NOT JSON-RPC -32602)
				HttpResponse<String> rExecErr = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "tools/call",
						"Mcp-Name",   "get_daily_report_section"
				), v2Body("12", "tools/call", "{\"name\":\"get_daily_report_section\",\"arguments\":{\"serverName\":\"NO_SUCH_SRV\"}}"));
				assertEquals(200, rExecErr.statusCode(), "Tool execution error HTTP 200");
				JsonNode execErrRoot = OM.readTree(rExecErr.body());
				assertFalse(execErrRoot.has("error"), "Domain error must be CallToolResult isError=true, not JSON-RPC error");
				assertEquals("complete", execErrRoot.path("result").path("resultType").asText(), "Error result has resultType=complete");
				assertTrue(execErrRoot.path("result").path("isError").asBoolean(false), "Domain error sets isError=true");
				assertTrue(execErrRoot.path("result").path("content").get(0).path("text").asText().contains("NO_SUCH_SRV"), "Error text actionable");

				// 6d. Unknown tool -> JSON-RPC protocol error -32602
				HttpResponse<String> rUnknown = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "tools/call",
						"Mcp-Name",   "no_such_tool"
				), v2Body("13", "tools/call", "{\"name\":\"no_such_tool\",\"arguments\":{}}"));
				assertEquals(200, rUnknown.statusCode(), "Unknown tool JSON-RPC error");
				assertEquals(-32602, OM.readTree(rUnknown.body()).path("error").path("code").asInt(), "Unknown tool -> -32602");

				pass("MCP v2 tools/call (structuredContent, plain text, isError=true vs -32602)");
			}

			// 7. MCP v2 resources/list, resources/templates/list, prompts/list, prompts/get
			{
				HttpResponse<String> rRes = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "resources/list"
				), v2Body("20", "resources/list", "{}"));
				assertEquals(200, rRes.statusCode(), "resources/list HTTP 200");
				JsonNode resNode = OM.readTree(rRes.body()).get("result");
				assertEquals("complete", resNode.path("resultType").asText(), "resources/list resultType");
				assertTrue(resNode.path("ttlMs").asLong() > 0 && "private".equals(resNode.path("cacheScope").asText()), "resources/list cache meta");

				HttpResponse<String> rTpl = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "resources/templates/list"
				), v2Body("21", "resources/templates/list", "{}"));
				assertEquals(200, rTpl.statusCode(), "resources/templates/list HTTP 200");
				JsonNode tplNode = OM.readTree(rTpl.body()).get("result");
				assertEquals("complete", tplNode.path("resultType").asText(), "resources/templates/list resultType");
				assertEquals(2, tplNode.path("resourceTemplates").size(), "2 resource templates");

				HttpResponse<String> rPrm = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "prompts/get",
						"Mcp-Name",   "diagnose_sqlserver"
				), v2Body("22", "prompts/get", "{\"name\":\"diagnose_sqlserver\",\"arguments\":{\"serverName\":\"SRV_ALPHA\"}}"));
				assertEquals(200, rPrm.statusCode(), "prompts/get HTTP 200");
				JsonNode prmNode = OM.readTree(rPrm.body()).get("result");
				assertEquals("complete", prmNode.path("resultType").asText(), "prompts/get resultType");
				assertTrue(prmNode.hasNonNull("description"), "prompts/get description");
				assertTrue(prmNode.path("messages").get(0).path("content").path("text").asText().contains("SRV_ALPHA"), "Prompt interpolated");

				pass("MCP v2 resources/list, resources/templates/list, prompts/get");
			}

			// 8. MCP v2 strict header validation (-32020), unsupported version (-32022), removed ping (404 / -32601), batch rejected (400 / -32600)
			{
				// Missing Mcp-Method
				HttpResponse<String> rNoMethod = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28"
				), v2Body("30", "tools/list", "{}"));
				assertEquals(400, rNoMethod.statusCode(), "Missing Mcp-Method -> HTTP 400");
				assertEquals(-32020, OM.readTree(rNoMethod.body()).path("error").path("code").asInt(), "Missing Mcp-Method -> -32020");

				// Mismatched Mcp-Method
				HttpResponse<String> rBadMethod = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "prompts/list"
				), v2Body("31", "tools/list", "{}"));
				assertEquals(400, rBadMethod.statusCode(), "Mismatched Mcp-Method -> HTTP 400");
				assertEquals(-32020, OM.readTree(rBadMethod.body()).path("error").path("code").asInt(), "Mismatched Mcp-Method -> -32020");

				// Missing Mcp-Name on tools/call
				HttpResponse<String> rNoName = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "tools/call"
				), v2Body("32", "tools/call", "{\"name\":\"list_servers\",\"arguments\":{}}"));
				assertEquals(400, rNoName.statusCode(), "Missing Mcp-Name on tools/call -> HTTP 400");
				assertEquals(-32020, OM.readTree(rNoName.body()).path("error").path("code").asInt(), "Missing Mcp-Name -> -32020");

				// Mismatched Mcp-Name on resources/read
				HttpResponse<String> rBadUri = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "resources/read",
						"Mcp-Name",   "dbxcentral://wrong"
				), v2Body("33", "resources/read", "{\"uri\":\"dbxcentral://servers\"}"));
				assertEquals(400, rBadUri.statusCode(), "Mismatched Mcp-Name on resources/read -> HTTP 400");
				assertEquals(-32020, OM.readTree(rBadUri.body()).path("error").path("code").asInt(), "Mismatched Mcp-Name -> -32020");

				// Missing _meta protocolVersion when v2 header is sent
				HttpResponse<String> rNoMeta = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "tools/list"
				), "{\"jsonrpc\":\"2.0\",\"id\":34,\"method\":\"tools/list\",\"params\":{}}");
				assertEquals(400, rNoMeta.statusCode(), "Missing _meta protocolVersion on v2 -> HTTP 400");
				assertEquals(-32020, OM.readTree(rNoMeta.body()).path("error").path("code").asInt(), "Missing _meta -> -32020");

				// Unsupported protocol version
				HttpResponse<String> rBadVer = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2099-01-01",
						"Mcp-Method", "tools/list"
				), "{\"jsonrpc\":\"2.0\",\"id\":35,\"method\":\"tools/list\",\"params\":{\"_meta\":{\"" + McpHandler.META_PROTOCOL_VERSION + "\":\"2099-01-01\"}}}");
				assertEquals(400, rBadVer.statusCode(), "Unsupported version -> HTTP 400");
				JsonNode badVerErr = OM.readTree(rBadVer.body()).path("error");
				assertEquals(-32022, badVerErr.path("code").asInt(), "Unsupported version -> -32022");
				assertEquals("2099-01-01", badVerErr.path("data").path("requestedVersion").asText(), "requestedVersion reported");
				assertTrue(badVerErr.path("data").path("supportedVersions").isArray(), "supportedVersions array included");

				// ping removed in v2 -> HTTP 404 + -32601
				HttpResponse<String> rPingV2 = postAuth(client, baseUrl + "/mcp", Map.of(
						"MCP-Protocol-Version", "2026-07-28",
						"Mcp-Method", "ping"
				), v2Body("36", "ping", "{}"));
				assertEquals(404, rPingV2.statusCode(), "Removed method in v2 -> HTTP 404");
				assertEquals(-32601, OM.readTree(rPingV2.body()).path("error").path("code").asInt(), "ping in v2 -> -32601");

				// Batch array -> HTTP 400 + -32600
				HttpResponse<String> rBatch = postAuth(client, baseUrl + "/mcp", Map.of(), "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}]");
				assertEquals(400, rBatch.statusCode(), "Batch request -> HTTP 400");
				assertEquals(-32600, OM.readTree(rBatch.body()).path("error").path("code").asInt(), "Batch -> -32600");

				pass("MCP v2 header validation (-32020), version check (-32022), 404 (-32601), batch rejection");
			}

			// 9. Dual-era v1 fallback: initialize, notifications/initialized (202 empty), ping, tools/list (no resultType)
			{
				HttpResponse<String> rInit = postAuth(client, baseUrl + "/mcp", Map.of(),
						"{\"jsonrpc\":\"2.0\",\"id\":100,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},\"clientInfo\":{\"name\":\"LegacyClient\",\"version\":\"1.0\"}}}");
				assertEquals(200, rInit.statusCode(), "v1 initialize HTTP 200");
				JsonNode initRes = OM.readTree(rInit.body()).get("result");
				assertEquals("2024-11-05", initRes.path("protocolVersion").asText(), "v1 negotiated 2024-11-05");
				assertFalse(initRes.has("resultType"), "v1 initialize omits v2 resultType");

				HttpResponse<String> rNotif = postAuth(client, baseUrl + "/mcp", Map.of(),
						"{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
				assertEquals(202, rNotif.statusCode(), "notifications/initialized -> HTTP 202 Accepted");
				assertEquals("", rNotif.body(), "Notification response body must be empty");

				HttpResponse<String> rPingV1 = postAuth(client, baseUrl + "/mcp", Map.of(),
						"{\"jsonrpc\":\"2.0\",\"id\":101,\"method\":\"ping\"}");
				assertEquals(200, rPingV1.statusCode(), "v1 ping HTTP 200");

				HttpResponse<String> rToolsV1 = postAuth(client, baseUrl + "/mcp", Map.of(),
						"{\"jsonrpc\":\"2.0\",\"id\":102,\"method\":\"tools/list\"}");
				assertEquals(200, rToolsV1.statusCode(), "v1 tools/list HTTP 200");
				JsonNode toolsV1 = OM.readTree(rToolsV1.body()).get("result");
				assertFalse(toolsV1.has("resultType"), "v1 tools/list omits v2 resultType");
				assertEquals(28, toolsV1.path("tools").size(), "v1 tools/list returns all 28 tools");

				pass("Dual-era MCP v1 compatibility (initialize, 202 notification, ping, tools/list)");
			}

			// 10. HTTP GET & DELETE -> 405 Method Not Allowed
			{
				HttpResponse<String> rGet = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/mcp"))
						.GET().header("Authorization", "Bearer " + TEST_TOKEN).build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(405, rGet.statusCode(), "GET /mcp -> 405 Method Not Allowed");
				assertTrue(rGet.headers().firstValue("Allow").orElse("").contains("POST"), "Allow header includes POST");

				HttpResponse<String> rDel = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/mcp"))
						.DELETE().header("Authorization", "Bearer " + TEST_TOKEN).build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(405, rDel.statusCode(), "DELETE /mcp -> 405 Method Not Allowed");

				pass("GET /mcp and DELETE /mcp return 405 Method Not Allowed");
			}

			// 11. RFC 9728 Protected Resource Metadata (path-scoped + root) + RFC 8414/9207/CIMD AS Metadata + unauthenticated OAuth authorize blocked when login.mandatory=true
			{
				HttpResponse<String> rPrmScoped = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/.well-known/oauth-protected-resource/mcp"))
						.GET().build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(200, rPrmScoped.statusCode(), "Path-scoped PRM returns 200");
				assertEquals(baseUrl + "/mcp", OM.readTree(rPrmScoped.body()).path("resource").asText(), "PRM resource matches /mcp");

				HttpResponse<String> rPrmRoot = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/.well-known/oauth-protected-resource"))
						.GET().build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(200, rPrmRoot.statusCode(), "Root PRM returns 200");

				HttpResponse<String> rAs = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/.well-known/oauth-authorization-server"))
						.GET().build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(200, rAs.statusCode(), "AS metadata returns 200");
				JsonNode asNode = OM.readTree(rAs.body());
				assertTrue(asNode.path("authorization_response_iss_parameter_supported").asBoolean(false), "RFC 9207 iss supported advertised");
				assertTrue(asNode.path("client_id_metadata_document_supported").asBoolean(false), "MCP v2 CIMD advertised");

				// Unauthenticated /oauth/authorize when login.mandatory=true MUST be rejected (no token theft!)
				HttpResponse<String> rUnauth = client.send(HttpRequest.newBuilder(URI.create(
						baseUrl + "/oauth/authorize?redirect_uri=http%3A%2F%2F127.0.0.1%3A9999%2Fcb&code_challenge=abc&code_challenge_method=S256"))
						.GET().build(), HttpResponse.BodyHandlers.ofString());
				assertEquals(401, rUnauth.statusCode(), "Unauthenticated /oauth/authorize must be blocked when login.mandatory=true");

				pass("RFC 9728 path-scoped PRM, RFC 9207/CIMD AS metadata, and login.mandatory OAuth gate");
			}
		}
		finally
		{
			server.stop();
		}
	}

	private static void testOAuthFlowOnLoopback() throws Exception
	{
		Configuration conf = new Configuration();
		conf.setProperty(McpController.PROPKEY_enabled,          true);
		conf.setProperty(McpController.PROPKEY_apiToken,         TEST_TOKEN);
		conf.setProperty(McpController.PROPKEY_allowedHosts,     "127.0.0.1");
		conf.setProperty(DbxTuneCentral.PROPKEY_login_mandatory, false);
		Configuration.setInstance(Configuration.SYSTEM_CONF, conf);

		Server server = startEmbeddedJetty();
		int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
		String baseUrl = "http://127.0.0.1:" + port;
		HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

		try
		{
			String verifier  = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
			String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
					MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
			String loopbackCb = "http://127.0.0.1:45678/callback";

			// Open redirect to evil host must be rejected (400)
			HttpResponse<String> rEvilRedir = client.send(HttpRequest.newBuilder(URI.create(
					baseUrl + "/oauth/authorize?redirect_uri=" + enc("https://evil.example.com/steal")
					+ "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256"))
					.GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(400, rEvilRedir.statusCode(), "Non-loopback redirect_uri must be rejected");

			// Missing PKCE must be rejected (400)
			HttpResponse<String> rNoPkce = client.send(HttpRequest.newBuilder(URI.create(
					baseUrl + "/oauth/authorize?redirect_uri=" + enc(loopbackCb)))
					.GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(400, rNoPkce.statusCode(), "Missing PKCE S256 must be rejected");

			// Wrong RFC 8707 resource must be rejected (400)
			HttpResponse<String> rBadRes = client.send(HttpRequest.newBuilder(URI.create(
					baseUrl + "/oauth/authorize?redirect_uri=" + enc(loopbackCb)
					+ "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256"
					+ "&resource=" + enc("https://other.example.com/mcp")))
					.GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(400, rBadRes.statusCode(), "Mismatched RFC 8707 resource must be rejected");

			// Valid authorize -> 302 with code + RFC 9207 iss + state
			HttpResponse<String> rAuth = client.send(HttpRequest.newBuilder(URI.create(
					baseUrl + "/oauth/authorize?redirect_uri=" + enc(loopbackCb)
					+ "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256"
					+ "&resource=" + enc(baseUrl + "/mcp") + "&state=xyz123"))
					.GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(302, rAuth.statusCode(), "Valid local authorize -> 302");
			String loc = rAuth.headers().firstValue("Location").orElse("");
			assertTrue(loc.startsWith(loopbackCb + "?"), "Redirect targets loopback callback: " + loc);
			assertTrue(loc.contains("iss=" + enc(baseUrl)), "RFC 9207 iss param present in redirect: " + loc);
			assertTrue(loc.contains("state=xyz123"), "state preserved");

			String code = extractQueryParam(loc, "code");
			assertTrue(code != null && !code.isEmpty(), "Authorization code extracted");

			// Token exchange WITHOUT code_verifier MUST fail (no PKCE bypass!)
			HttpResponse<String> rNoVerifier = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/oauth/token"))
					.header("Content-Type", "application/x-www-form-urlencoded")
					.POST(HttpRequest.BodyPublishers.ofString("grant_type=authorization_code&code=" + enc(code)))
					.build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(400, rNoVerifier.statusCode(), "Token exchange without code_verifier must fail");

			// Fresh code + valid PKCE S256 verifier + resource -> 200 with apiToken
			HttpResponse<String> rAuth2 = client.send(HttpRequest.newBuilder(URI.create(
					baseUrl + "/oauth/authorize?redirect_uri=" + enc(loopbackCb)
					+ "&code_challenge=" + enc(challenge) + "&code_challenge_method=S256"
					+ "&resource=" + enc(baseUrl + "/mcp")))
					.GET().build(), HttpResponse.BodyHandlers.ofString());
			String code2 = extractQueryParam(rAuth2.headers().firstValue("Location").orElse(""), "code");

			HttpResponse<String> rTok = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/oauth/token"))
					.header("Content-Type", "application/x-www-form-urlencoded")
					.POST(HttpRequest.BodyPublishers.ofString(
							"grant_type=authorization_code&code=" + enc(code2)
							+ "&code_verifier=" + enc(verifier)
							+ "&redirect_uri=" + enc(loopbackCb)
							+ "&resource=" + enc(baseUrl + "/mcp")))
					.build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(200, rTok.statusCode(), "Valid PKCE S256 token exchange -> 200");
			assertEquals(TEST_TOKEN, OM.readTree(rTok.body()).path("access_token").asText(), "Token matches configured apiToken");

			pass("OAuthStubServlet loopback-only redirect, mandatory PKCE S256, RFC 9207 iss, RFC 8707 resource");
		}
		finally
		{
			server.stop();
		}
	}

	private static void testDisabledMcpEndpoints() throws Exception
	{
		Configuration conf = new Configuration();
		conf.setProperty(McpController.PROPKEY_enabled,          false);
		conf.setProperty(McpController.PROPKEY_apiToken,         TEST_TOKEN);
		conf.setProperty(DbxTuneCentral.PROPKEY_login_mandatory, false);
		Configuration.setInstance(Configuration.SYSTEM_CONF, conf);

		Server server = startEmbeddedJetty();
		int port = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
		String baseUrl = "http://127.0.0.1:" + port;
		HttpClient client = HttpClient.newHttpClient();

		try
		{
			HttpResponse<String> r1 = postAuth(client, baseUrl + "/mcp", Map.of(), v2Body("1", "server/discover", "{}"));
			assertEquals(404, r1.statusCode(), "Disabled /mcp -> 404");

			HttpResponse<String> r2 = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/.well-known/oauth-protected-resource/mcp")).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(404, r2.statusCode(), "Disabled PRM -> 404");

			HttpResponse<String> r3 = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/.well-known/oauth-authorization-server")).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(404, r3.statusCode(), "Disabled OAuth AS stub -> 404");

			HttpResponse<String> r4 = client.send(HttpRequest.newBuilder(URI.create(baseUrl + "/oauth/authorize?redirect_uri=http://127.0.0.1/cb")).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(404, r4.statusCode(), "Disabled /oauth/authorize -> 404");

			pass("All MCP & OAuth stub endpoints return 404 when mcp.enabled=false");
		}
		finally
		{
			server.stop();
		}
	}

	// ---- Helpers ------------------------------------------------------------

	private static Server startEmbeddedJetty() throws Exception
	{
		Server server = new Server(0);
		ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.SESSIONS);
		ctx.setContextPath("/");
		ctx.addFilter(MandatoryLoginFilter.class, "/*", EnumSet.of(DispatcherType.REQUEST, DispatcherType.FORWARD));

		ServletHolder mcp = new ServletHolder("McpController", McpController.class);
		mcp.setAsyncSupported(true);
		ctx.addServlet(mcp, "/mcp");

		ServletHolder prm = new ServletHolder("OAuthProtectedResourceServlet", OAuthProtectedResourceServlet.class);
		ctx.addServlet(prm, "/.well-known/oauth-protected-resource");
		ctx.addServlet(prm, "/.well-known/oauth-protected-resource/mcp");

		ServletHolder stub = new ServletHolder("OAuthStubServlet", OAuthStubServlet.class);
		ctx.addServlet(stub, "/.well-known/oauth-authorization-server");
		ctx.addServlet(stub, "/register");
		ctx.addServlet(stub, "/oauth/authorize");
		ctx.addServlet(stub, "/oauth/token");

		server.setHandler(ctx);
		server.start();
		return server;
	}

	private static String v2Body(String idJson, String method, String paramsObjJson)
	{
		String trimmed = paramsObjJson.trim();
		String meta = "\"_meta\":{\"" + McpHandler.META_PROTOCOL_VERSION + "\":\"2026-07-28\"}";
		String paramsWithMeta = "{}".equals(trimmed)
				? "{" + meta + "}"
				: trimmed.substring(0, trimmed.length() - 1) + "," + meta + "}";
		return "{\"jsonrpc\":\"2.0\",\"id\":" + idJson + ",\"method\":\"" + method + "\",\"params\":" + paramsWithMeta + "}";
	}

	private static HttpResponse<String> postAuth(HttpClient client, String url, Map<String, String> headers, String body) throws Exception
	{
		Map<String, String> all = new HashMap<>(headers);
		all.put("Authorization", "Bearer " + TEST_TOKEN);
		return post(client, url, all, body);
	}

	private static HttpResponse<String> post(HttpClient client, String url, Map<String, String> headers, String body) throws Exception
	{
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
				.header("Content-Type", "application/json")
				.header("Accept", "application/json, text/event-stream")
				.POST(HttpRequest.BodyPublishers.ofString(body));
		for (Map.Entry<String, String> e : headers.entrySet())
			b.header(e.getKey(), e.getValue());
		return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
	}

	private static String enc(String s)
	{
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	private static String extractQueryParam(String url, String key)
	{
		int q = url.indexOf('?');
		if (q < 0) return null;
		for (String pair : url.substring(q + 1).split("&"))
		{
			String[] kv = pair.split("=", 2);
			if (kv.length == 2 && key.equals(kv[0]))
				return kv[1];
		}
		return null;
	}

	private static HttpServletRequest mockReq(String remoteAddr, Map<String, String> headers)
	{
		return (HttpServletRequest) Proxy.newProxyInstance(
				HttpServletRequest.class.getClassLoader(),
				new Class<?>[]{ HttpServletRequest.class },
				(proxy, method, args) -> {
					if ("getRemoteAddr".equals(method.getName()))
						return remoteAddr;
					if ("getHeader".equals(method.getName()) && args != null && args.length == 1)
						return headers.get(args[0]);
					return null;
				});
	}

	private static void deleteRecursively(Path dir)
	{
		try
		{
			Files.walk(dir)
					.sorted((a, b) -> b.compareTo(a))
					.forEach(p -> { try { Files.deleteIfExists(p); } catch (Exception ignored) {} });
		}
		catch (Exception ignored) {}
	}
}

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
package com.dbxtune.central.mcp;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import javax.servlet.AsyncContext;
import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * MCP (Model Context Protocol) Streamable HTTP endpoint for DbxCentral.
 * <p>
 * Supports MCP v2 ({@code 2026-07-28}, stateless core) alongside dual-era
 * backward compatibility for MCP v1 ({@code 2024-11-05} through {@code 2025-11-25}).
 * <p>
 * Endpoints:
 * <ul>
 *   <li>{@code POST /mcp} - JSON-RPC 2.0 Streamable HTTP endpoint (main MCP channel)</li>
 *   <li>{@code GET  /mcp} - Returns {@code 405 Method Not Allowed} in MCP v2 (or when SSE is disabled);
 *       optional legacy v1 SSE stream when {@code sseNotificationsEnabled=true}</li>
 *   <li>{@code DELETE /mcp} - Returns {@code 405 Method Not Allowed} (MCP v2 is stateless)</li>
 *   <li>{@code OPTIONS /mcp} - Same-origin CORS preflight</li>
 * </ul>
 * <p>
 * Enable via {@code DBX_CENTRAL.conf}:
 * <pre>
 *   DbxTuneCentral.mcp.enabled      = true
 *   DbxTuneCentral.mcp.apiToken     = your-secret-token     (or none: clients log in with a DbxCentral user, OAuth)
 *   DbxTuneCentral.mcp.allowedHosts = 127.0.0.1
 *   DbxTuneCentral.mcp.allow.anonymous = false             (true: no token/login needed, only allowedHosts)
 * </pre>
 */
public class McpController
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	/** MCP v2 JSON-RPC error code: HTTP header missing or disagrees with JSON-RPC body. */
	/** Request attribute set by checkAuth(): String[] { authType, user, client } (see McpUsageLog.AUTH_*) */
	private static final String ATTR_CALLER = "dbxtune.mcp.caller";

	public static final int JSONRPC_ERR_HEADER_MISMATCH               = -32020;

	/** MCP v2 JSON-RPC error code: requested protocol version is not supported. */
	public static final int JSONRPC_ERR_UNSUPPORTED_PROTOCOL_VERSION  = -32022;

	// -------------------------------------------------------------------------
	// Configuration property keys
	// -------------------------------------------------------------------------
	@PropDoc(tools = "central", restartRequired = true, desc = "Enable the MCP (Model Context Protocol) server at /mcp, so AI assistants can read DbxCentral's data (servers, metrics, alarms, top SQL, ...).")
	public static final String  PROPKEY_enabled            = "DbxTuneCentral.mcp.enabled";
	public static final boolean DEFAULT_enabled            = false;

	@PropDoc(tools = "central", sensitive = true, restartRequired = true, desc = "MCP: a shared token clients can send (`Authorization: Bearer <token>`), for scripts and clients without OAuth. Clients with OAuth can instead log in with a DbxCentral user (they get a token of their own). Empty = only logged-in users (see `DbxTuneCentral.mcp.allow.anonymous`).")
	public static final String  PROPKEY_apiToken           = "DbxTuneCentral.mcp.apiToken";
	public static final String  DEFAULT_apiToken           = "";

	@PropDoc(tools = "central", restartRequired = true, desc = "MCP: allow calls WITHOUT a token or login (anyone who can reach /mcp and passes `allowedHosts`). Only when no `apiToken` is set and `DbxTuneCentral.login.mandatory=false`. false = a client without a token is asked to log in with a DbxCentral user (OAuth); a client that can't do that is not let in.")
	public static final String  PROPKEY_allowAnonymous     = "DbxTuneCentral.mcp.allow.anonymous";
	public static final boolean DEFAULT_allowAnonymous     = false;

	@PropDoc(tools = "central", restartRequired = true, desc = "MCP: IP addresses that may call /mcp (comma separated), also ranges like `10.105.0.0/16` or `fd00::/8`. `*` or empty = any.")
	public static final String  PROPKEY_allowedHosts       = "DbxTuneCentral.mcp.allowedHosts";
//	public static final String  DEFAULT_allowedHosts       = "127.0.0.1";
	public static final String  DEFAULT_allowedHosts       = "*";

	@PropDoc(tools = "central", restartRequired = true, unit = "hours", desc = "MCP: the longest time range one call may ask for (protects the database from very large queries).")
	public static final String  PROPKEY_maxTimeRangeHours  = "DbxTuneCentral.mcp.maxTimeRangeHours";
	public static final int     DEFAULT_maxTimeRangeHours  = 168;

	@PropDoc(tools = "central", restartRequired = true, desc = "MCP: allow the `get_dbms_config` tool (the DBMS configuration can hold sensitive settings).")
	public static final String  PROPKEY_exposeDbmsConfig   = "DbxTuneCentral.mcp.exposeDbmsConfig";
	public static final boolean DEFAULT_exposeDbmsConfig   = true;

	@PropDoc(tools = "central", unit = "days", desc = "MCP: how long the token an MCP client gets from the OAuth login (with a DbxCentral user) is valid. Then the client asks the user to log in again.")
	public static final String  PROPKEY_oauthTokenDays     = "DbxTuneCentral.mcp.oauth.tokenDays";
	public static final int     DEFAULT_oauthTokenDays     = 90;

	@PropDoc(tools = "central", restartRequired = true, desc = "MCP: OAuth callback addresses (`redirect_uri`) that are allowed besides the user's own computer (`localhost`, `127.0.0.1`, `[::1]`), comma separated, exact match. "
	                                                       + "For MCP clients whose login returns to a web page, for example Antigravity: `https://antigravity.google/oauth-callback`. "
	                                                       + "Only add addresses of clients you trust: the login code is sent there.")
	public static final String  PROPKEY_oauthAllowedRedirectUris = "DbxTuneCentral.mcp.oauth.allowedRedirectUris";
	public static final String  DEFAULT_oauthAllowedRedirectUris = "";

	@PropDoc(tools = "central", restartRequired = true, desc = "MCP: allow clients to subscribe to alarm events (server sent events at GET /mcp).")
	public static final String  PROPKEY_sseNotifications   = "DbxTuneCentral.mcp.sseNotificationsEnabled";
	public static final boolean DEFAULT_sseNotifications   = false;

	// -------------------------------------------------------------------------
	// Runtime config (read once at servlet init)
	// -------------------------------------------------------------------------
	private boolean      _enabled;
	private String       _apiToken;
	private boolean      _allowAnonymous;
	private Set<String>  _allowedHosts;
	private int          _maxTimeRangeHours;
	private boolean      _exposeDbmsConfig;
	private boolean      _sseNotifications;

	private McpHandler   _handler;
	private ObjectMapper _om = new ObjectMapper();

	// -------------------------------------------------------------------------

	@Override
	public void init() 
	throws ServletException
	{
		Configuration conf = Configuration.getCombinedConfiguration();

		_enabled           = conf.getBooleanProperty(PROPKEY_enabled,            DEFAULT_enabled);
		_apiToken          = conf.getProperty       (PROPKEY_apiToken,           DEFAULT_apiToken);
		_allowAnonymous    = conf.getBooleanProperty(PROPKEY_allowAnonymous,     DEFAULT_allowAnonymous);
		_maxTimeRangeHours = conf.getIntProperty    (PROPKEY_maxTimeRangeHours,  DEFAULT_maxTimeRangeHours);
		_exposeDbmsConfig  = conf.getBooleanProperty(PROPKEY_exposeDbmsConfig,   DEFAULT_exposeDbmsConfig);
		_sseNotifications  = conf.getBooleanProperty(PROPKEY_sseNotifications,   DEFAULT_sseNotifications);

		String allowedHostsStr = conf.getProperty(PROPKEY_allowedHosts, DEFAULT_allowedHosts);
		_allowedHosts = parseHostList(allowedHostsStr);

		_handler = new McpHandler(_maxTimeRangeHours, _exposeDbmsConfig);

		_logger.info("McpController initialized: protocolVersions={}, enabled={}, apiTokenConfigured={}, anonymousAllowed={}, allowedHosts={}, maxTimeRangeHours={}, exposeDbmsConfig={}, sseNotifications={}",
				McpHandler.SUPPORTED_VERSIONS, _enabled, StringUtil.hasValue(_apiToken), !isAuthProtected(), _allowedHosts, _maxTimeRangeHours, _exposeDbmsConfig, _sseNotifications);
		if (_enabled && !isAuthProtected())
			_logger.warn("MCP: '" + PROPKEY_allowAnonymous + "=true': /mcp can be used WITHOUT a token or login by anyone who can reach it"
					+ (_allowedHosts.isEmpty() || _allowedHosts.contains("*") ? " (allowedHosts=* : from any address)." : " from " + _allowedHosts + "."));
	}

	// -------------------------------------------------------------------------
	// POST /mcp  - JSON-RPC 2.0 Streamable HTTP (MCP v2 + v1 dual-era)
	// -------------------------------------------------------------------------

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp) 
	throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");

		if (!checkEnabled(resp))      return;
		if (!checkOrigin(req, resp))  return;
		if (!checkIp(req, resp))      return;
		if (!checkAuth(req, resp))    return;

		String body;
		try
		{
			body = req.getReader().lines().collect(Collectors.joining("\n"));
		}
		catch (Exception e)
		{
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST, null, -32700, "Failed to read request body: " + e.getMessage(), null);
			return;
		}

		JsonNode requestNode;
		try
		{
			requestNode = _om.readTree(body);
		}
		catch (Exception e)
		{
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST, null, -32700, "Invalid JSON: " + e.getMessage(), null);
			return;
		}

		// JSON-RPC batch requests were removed in MCP 2025-06-18 and are not supported in MCP v2
		if (requestNode == null || !requestNode.isObject())
		{
			String msg = (requestNode != null && requestNode.isArray())
					? "Batch requests are not supported"
					: "Invalid JSON-RPC request: expected a JSON object";
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST, null, -32600, msg, null);
			return;
		}

		boolean  isNotification = !requestNode.has("id");
		JsonNode idNode         = isNotification ? null : requestNode.get("id");
		String   method         = (requestNode.has("method") && requestNode.get("method").isTextual())
				? requestNode.get("method").asText() : null;

		if (method == null || method.isEmpty())
		{
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, -32600, "Missing 'method' field", null);
			return;
		}

		JsonNode params;
		if (!requestNode.has("params") || requestNode.get("params").isNull())
		{
			params = _om.createObjectNode();
		}
		else
		{
			params = requestNode.get("params");
			if (!params.isObject())
			{
				sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, -32600, "Field 'params' must be a JSON object", null);
				return;
			}
		}

		// ---- Protocol version & v2 mirrored routing header checks ------------
		String headerVersion = trimOrNull(req.getHeader("MCP-Protocol-Version"));
		String headerMethod  = trimOrNull(req.getHeader("Mcp-Method"));
		String headerName    = trimOrNull(req.getHeader("Mcp-Name"));

		String metaVersion = null;
		JsonNode metaNode = params.get("_meta");
		if (metaNode != null && metaNode.isObject())
		{
			JsonNode mv = metaNode.get(McpHandler.META_PROTOCOL_VERSION);
			if (mv != null && mv.isTextual())
				metaVersion = trimOrNull(mv.asText());
		}

		if (headerVersion != null && metaVersion != null && !headerVersion.equals(metaVersion))
		{
			sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, JSONRPC_ERR_HEADER_MISMATCH,
					"Header mismatch: MCP-Protocol-Version header '" + headerVersion
					+ "' does not match params._meta['" + McpHandler.META_PROTOCOL_VERSION + "'] '" + metaVersion + "'", null);
			return;
		}

		String declaredVersion = (metaVersion != null) ? metaVersion : headerVersion;
		if (declaredVersion != null && !McpHandler.isSupportedVersion(declaredVersion))
		{
			ObjectNode errData = _om.createObjectNode();
			errData.put("requestedVersion", declaredVersion);
			ArrayNode supported = _om.createArrayNode();
			for (String v : McpHandler.SUPPORTED_VERSIONS)
				supported.add(v);
			errData.set("supportedVersions", supported);

			sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, JSONRPC_ERR_UNSUPPORTED_PROTOCOL_VERSION,
					"Unsupported MCP protocol version: '" + declaredVersion + "'. Supported versions: " + McpHandler.SUPPORTED_VERSIONS,
					errData);
			return;
		}

		String effectiveVersion;
		if (declaredVersion != null)
			effectiveVersion = declaredVersion;
		else if ("server/discover".equals(method))
			effectiveVersion = McpHandler.MCP_PROTOCOL_VERSION_V2;
		else
			effectiveVersion = McpHandler.MCP_PROTOCOL_VERSION_LEGACY_LATEST;

		boolean isV2 = McpHandler.isV2(effectiveVersion);

		// Strict MCP v2 (2026-07-28) mirrored header validation
		if (isV2)
		{
			if (headerVersion == null)
			{
				sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, JSONRPC_ERR_HEADER_MISMATCH,
						"Header mismatch: MCP-Protocol-Version header is required for protocol version " + effectiveVersion, null);
				return;
			}
			if (metaVersion == null)
			{
				sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, JSONRPC_ERR_HEADER_MISMATCH,
						"Header mismatch: params._meta['" + McpHandler.META_PROTOCOL_VERSION
						+ "'] is required and must match MCP-Protocol-Version header '" + headerVersion + "'", null);
				return;
			}
			if (headerMethod == null || !headerMethod.equals(method))
			{
				sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, JSONRPC_ERR_HEADER_MISMATCH,
						"Header mismatch: Mcp-Method header '" + headerMethod + "' does not match JSON-RPC method '" + method + "'", null);
				return;
			}

			String expectedName = null;
			boolean nameRequired = false;
			if ("tools/call".equals(method) || "prompts/get".equals(method))
			{
				nameRequired = true;
				JsonNode n = params.get("name");
				if (n != null && n.isTextual())
					expectedName = trimOrNull(n.asText());
			}
			else if ("resources/read".equals(method))
			{
				nameRequired = true;
				JsonNode u = params.get("uri");
				if (u != null && u.isTextual())
					expectedName = trimOrNull(u.asText());
			}

			if (nameRequired)
			{
				if (expectedName == null)
				{
					if (headerName != null)
					{
						sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, JSONRPC_ERR_HEADER_MISMATCH,
								"Header mismatch: Mcp-Name header '" + headerName + "' does not match missing target parameter in body", null);
						return;
					}
				}
				else if (headerName == null || !headerName.equals(expectedName))
				{
					sendError(resp, HttpServletResponse.SC_BAD_REQUEST, idNode, JSONRPC_ERR_HEADER_MISMATCH,
							"Header mismatch: Mcp-Name header '" + headerName + "' does not match body value '" + expectedName + "'", null);
					return;
				}
			}
		}

		// JSON-RPC notifications (no 'id' or notifications/*) receive 202 Accepted with an empty body
		if (isNotification || method.startsWith("notifications/"))
		{
			resp.setHeader("MCP-Protocol-Version", effectiveVersion);
			resp.setStatus(HttpServletResponse.SC_ACCEPTED);
			return;
		}

		boolean isAuthProtected = isAuthProtected();

		// The MCP usage log (Admin -> MCP Usage): only the calls that do something (not initialize, lists, ping)
		McpUsageLog.Row usage = null;
		if ("tools/call".equals(method) || "resources/read".equals(method) || "prompts/get".equals(method))
		{
			String[] caller = (String[]) req.getAttribute(ATTR_CALLER); // set by checkAuth(): authType, user, client
			usage = new McpUsageLog.Row();
			usage.callTime = System.currentTimeMillis();
			usage.authType = caller != null ? caller[0] : McpUsageLog.AUTH_ANONYMOUS;
			usage.user     = caller != null ? caller[1] : null;
			usage.client   = caller != null && caller[2] != null ? caller[2] : req.getHeader("User-Agent");
			usage.ip       = getEffectiveClientIp(req);
			usage.method   = method;
			usage.name     = trimOrNull(params.path("resources/read".equals(method) ? "uri" : "name").asText(null));
			JsonNode args  = params.get("arguments");
			if (args != null && args.isObject() && args.size() > 0)
			{
				usage.argsJson = args.toString();
				usage.srvName  = trimOrNull(args.path("serverName").asText(null));
			}
		}

		try
		{
			JsonNode result = _handler.handle(method, params, effectiveVersion, isAuthProtected);
			String respVersion = effectiveVersion;
			if ("initialize".equals(method) && result != null && result.has("protocolVersion"))
				respVersion = result.get("protocolVersion").asText(effectiveVersion);

			resp.setHeader("MCP-Protocol-Version", respVersion);
			int responseChars = writeSuccess(resp, idNode, result);

			if (usage != null)
			{
				usage.responseChars = responseChars;
				usage.status        = McpUsageLog.STATUS_OK;
				if (result != null && result.path("isError").asBoolean(false))
				{
					// A tool that failed answers with isError=true and the message as text content
					usage.status   = McpUsageLog.STATUS_TOOL_ERROR;
					usage.errorMsg = result.path("content").path(0).path("text").asText(null);
				}
			}
		}
		catch (McpHandler.McpInvalidParamsException e)
		{
			if (usage != null) { usage.status = McpUsageLog.STATUS_ERROR; usage.errorMsg = "Invalid params: " + e.getMessage(); }
			sendError(resp, HttpServletResponse.SC_OK, idNode, -32602, e.getMessage(), null);
		}
		catch (McpHandler.McpMethodNotFoundException e)
		{
			if (usage != null) { usage.status = McpUsageLog.STATUS_ERROR; usage.errorMsg = "Not found: " + e.getMessage(); }
			int httpStatus = isV2 ? HttpServletResponse.SC_NOT_FOUND : HttpServletResponse.SC_OK;
			sendError(resp, httpStatus, idNode, -32601, "Method not found: " + method, null);
		}
		catch (Exception e)
		{
			if (usage != null) { usage.status = McpUsageLog.STATUS_ERROR; usage.errorMsg = "Internal error: " + e; }
			_logger.warn("MCP internal error handling method '{}': {}", method, e.getMessage(), e);
			sendError(resp, HttpServletResponse.SC_OK, idNode, -32603, "Internal error: " + e.getMessage(), null);
		}
		finally
		{
			if (usage != null)
			{
				if (usage.status == null) // the response could not be written (client gone)
					usage.status = McpUsageLog.STATUS_ERROR;
				usage.execTimeMs = (int) (System.currentTimeMillis() - usage.callTime);
				McpUsageLog.getInstance().add(usage);
			}
		}
	}

	// -------------------------------------------------------------------------
	// GET /mcp  - 405 in MCP v2 (optional legacy v1 SSE stream when enabled)
	// -------------------------------------------------------------------------

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) 
	throws ServletException, IOException
	{
		if (!checkEnabled(resp))     return;
		if (!checkOrigin(req, resp)) return;
		if (!checkIp(req, resp))     return;
		if (!checkAuth(req, resp))   return;

		String headerVersion = trimOrNull(req.getHeader("MCP-Protocol-Version"));
		if (!_sseNotifications || McpHandler.isV2(headerVersion))
		{
			// MCP v2 (2026-07-28) removed standalone GET SSE streams; return 405 Method Not Allowed
			resp.setHeader("Allow", "POST, OPTIONS");
			resp.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED,
					"GET SSE streams are not supported on /mcp (MCP v2 is stateless). Use POST /mcp.");
			return;
		}

		resp.setContentType("text/event-stream");
		resp.setCharacterEncoding("UTF-8");
		resp.setHeader("Cache-Control", "no-cache");
		resp.setHeader("Connection", "keep-alive");
		resp.setHeader("X-Accel-Buffering", "no");

		AsyncContext async = req.startAsync();
		async.setTimeout(0); // no timeout - client controls lifetime

		ServletOutputStream out = resp.getOutputStream();

		// Send initial ping comment to confirm connection
		out.println(": DbxCentral MCP SSE connected");
		out.println();
		out.flush();

		McpSseManager.getInstance().register(async, out);
	}

	// -------------------------------------------------------------------------
	// DELETE /mcp  - 405 Method Not Allowed (MCP v2 is stateless)
	// -------------------------------------------------------------------------

	@Override
	protected void doDelete(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (!checkEnabled(resp))     return;
		if (!checkOrigin(req, resp)) return;

		resp.setHeader("Allow", "POST, OPTIONS");
		resp.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED,
				"DELETE session termination is not supported (MCP v2 is stateless).");
	}

	// -------------------------------------------------------------------------
	// OPTIONS /mcp  - Same-origin CORS preflight
	// -------------------------------------------------------------------------

	@Override
	protected void doOptions(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (!checkEnabled(resp))     return;
		if (!checkOrigin(req, resp)) return;

		resp.setHeader("Allow", "POST, OPTIONS");
		String origin = trimOrNull(req.getHeader("Origin"));
		if (origin != null)
		{
			resp.setHeader("Access-Control-Allow-Origin",  origin);
			resp.setHeader("Vary",                         "Origin");
			resp.setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
			resp.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type, Accept, MCP-Protocol-Version, Mcp-Method, Mcp-Name");
		}
		resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
	}

	// -------------------------------------------------------------------------
	// Auth & access checks
	// -------------------------------------------------------------------------

	private boolean checkEnabled(HttpServletResponse resp) 
	throws IOException
	{
		if (!_enabled)
		{
			resp.sendError(HttpServletResponse.SC_NOT_FOUND,
					"MCP endpoint is disabled. Set DbxTuneCentral.mcp.enabled=true in DBX_CENTRAL.conf to enable.");
			return false;
		}
		return true;
	}

	/**
	 * DNS rebinding protection required by MCP Streamable HTTP:
	 * non-browser clients omit {@code Origin} (allowed); when {@code Origin} is present,
	 * it must match this server's origin (or loopback when this request targets loopback).
	 */
	private boolean checkOrigin(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String origin = trimOrNull(req.getHeader("Origin"));
		if (origin == null)
			return true;

		if (!isOriginAllowed(req, origin))
		{
			_logger.warn("MCP access denied: untrusted Origin '{}' for request to '{}'", origin, buildBaseUrl(req));
			resp.sendError(HttpServletResponse.SC_FORBIDDEN, "Access denied: untrusted Origin header.");
			return false;
		}

		resp.setHeader("Access-Control-Allow-Origin", origin);
		resp.setHeader("Vary", "Origin");
		return true;
	}

	private boolean checkAuth(HttpServletRequest req, HttpServletResponse resp) 
	throws IOException
	{
		// Accepted: the shared apiToken, a user's token (from the OAuth login), or a DbxCentral login session (browser)
		String authHeader = req.getHeader("Authorization");
		String token      = (authHeader != null && authHeader.startsWith("Bearer ")) ? authHeader.substring("Bearer ".length()).trim() : null;

		// Who is calling is kept in ATTR_CALLER (authType, user, client) for the MCP usage log
		if (token != null && StringUtil.hasValue(_apiToken) && constantTimeEquals(_apiToken, token))
		{
			req.setAttribute(ATTR_CALLER, new String[] { McpUsageLog.AUTH_API_TOKEN, null, null });
			return true;
		}

		McpTokenStore.Entry tokenEntry = token == null ? null : McpTokenStore.getInstance().validate(token, getEffectiveClientIp(req));
		if (tokenEntry != null)
		{
			req.setAttribute(ATTR_CALLER, new String[] { McpUsageLog.AUTH_OAUTH, tokenEntry.user, tokenEntry.client });
			return true;
		}

		String remoteUser = req.getRemoteUser();

		// Not protected: 'allow.anonymous=true', no apiToken and no mandatory login (open, the IP allowlist only)
		if (!isAuthProtected())
		{
			req.setAttribute(ATTR_CALLER, remoteUser != null
					? new String[] { McpUsageLog.AUTH_SESSION,   remoteUser, null }
					: new String[] { McpUsageLog.AUTH_ANONYMOUS, null,       null });
			return true;
		}

		if (remoteUser != null)
		{
			req.setAttribute(ATTR_CALLER, new String[] { McpUsageLog.AUTH_SESSION, remoteUser, null });
			return true;
		}

		// 401 + where to log in: this is what starts the OAuth login in an MCP client
		String resourceMetadataUrl = buildBaseUrl(req) + "/.well-known/oauth-protected-resource/mcp";
		String challenge           = "Bearer realm=\"DbxCentral MCP\", resource_metadata=\"" + resourceMetadataUrl + "\""
		                           + (token != null ? ", error=\"invalid_token\"" : "");
		resp.setHeader("WWW-Authenticate", challenge);
		resp.sendError(HttpServletResponse.SC_UNAUTHORIZED, token == null
				? "Missing Authorization header. Expected: Bearer <token> (or log in with OAuth)"
				: "Invalid or expired token.");
		return false;
	}

	/** True when /mcp needs a token or a login: anonymous calls are not allowed (the default), an apiToken is configured, or 'login.mandatory=true' */
	private boolean isAuthProtected()
	{
		return !_allowAnonymous
				|| StringUtil.hasValue(_apiToken)
				|| Configuration.getCombinedConfiguration().getBooleanProperty(DbxTuneCentral.PROPKEY_login_mandatory, DbxTuneCentral.DEFAULT_login_mandatory);
	}

	private boolean checkIp(HttpServletRequest req, HttpServletResponse resp) 
	throws IOException
	{
		if (isIpAllowed(req, _allowedHosts))
			return true;

		String effectiveIp = getEffectiveClientIp(req);
		_logger.warn("MCP access denied from IP '{}' (remoteAddr='{}'). Not in allowedHosts: {}",
				effectiveIp, req.getRemoteAddr(), _allowedHosts);
		resp.sendError(HttpServletResponse.SC_FORBIDDEN,
				"Access denied: IP '" + effectiveIp + "' not in DbxTuneCentral.mcp.allowedHosts");
		return false;
	}

	// -------------------------------------------------------------------------
	// JSON-RPC response helpers
	// -------------------------------------------------------------------------

	/** @return the size (chars) of the result JSON, for the MCP usage log */
	private int writeSuccess(HttpServletResponse resp, JsonNode idNode, JsonNode result)
	throws IOException
	{
		ObjectNode response = _om.createObjectNode();
		response.put("jsonrpc", "2.0");
		if (idNode != null)
			response.set("id", idNode);
		else
			response.putNull("id");
		response.set("result", result);

		resp.setStatus(HttpServletResponse.SC_OK);
		String json = _om.writeValueAsString(response);
		resp.getWriter().write(json);
		return json.length();
	}

	private void sendError(HttpServletResponse resp, int httpStatus, JsonNode idNode, int code, String message, JsonNode data)
	throws IOException
	{
		ObjectNode error = _om.createObjectNode();
		error.put("code", code);
		error.put("message", message);
		if (data != null)
			error.set("data", data);

		ObjectNode response = _om.createObjectNode();
		response.put("jsonrpc", "2.0");
		if (idNode != null)
			response.set("id", idNode);
		else
			response.putNull("id");
		response.set("error", error);

		resp.setStatus(httpStatus);
		resp.getWriter().write(_om.writeValueAsString(response));
	}

	// -------------------------------------------------------------------------
	// Shared helpers (reused by OAuth servlets)
	// -------------------------------------------------------------------------

	public static Set<String> parseHostList(String csv)
	{
		if (csv == null || csv.trim().isEmpty())
			return new HashSet<>();
		Set<String> set = Arrays.stream(csv.split(","))
				.map(String::trim)
				.filter(s -> !s.isEmpty())
				.collect(Collectors.toSet());
		for (String h : set)
			if (h.contains("/") && parseCidr(h) == null)
				_logger.warn("MCP: '" + PROPKEY_allowedHosts + "': '" + h + "' is not a valid range (like 10.1.0.0/16 or fd00::/8), it matches nothing.");
		return set;
	}

	/**
	 * A range "address/prefixBits" (IPv4 or IPv6), as {address bytes, prefixBits}, or null when it isn't valid.
	 * Only IP literals are parsed (never a DNS lookup).
	 */
	private static Object[] parseCidr(String cidr)
	{
		int slash = cidr.indexOf('/');
		if (slash <= 0)
			return null;
		InetAddress addr = parseIpLiteral(cidr.substring(0, slash));
		if (addr == null)
			return null;
		int bits;
		try { bits = Integer.parseInt(cidr.substring(slash + 1).trim()); }
		catch (NumberFormatException ex) { return null; }
		if (bits < 0 || bits > addr.getAddress().length * 8)
			return null;
		return new Object[] { addr.getAddress(), bits };
	}

	/** An IPv4 or IPv6 literal (an IPv4-mapped IPv6 address becomes IPv4), or null: no DNS lookup for host names */
	private static InetAddress parseIpLiteral(String ip)
	{
		if (ip == null)
			return null;
		String s = ip.trim();
		if (s.startsWith("[") && s.endsWith("]"))
			s = s.substring(1, s.length() - 1);
		if (s.isEmpty() || !s.matches("[0-9a-fA-F:.]+") || !(s.contains(":") || s.matches("\\d{1,3}(\\.\\d{1,3}){3}")))
			return null;
		try { return InetAddress.getByName(s); }
		catch (Exception ex) { return null; }
	}

	/** The IP is in the range "address/prefixBits" */
	public static boolean isIpInCidr(String ip, String cidr)
	{
		Object[] range = parseCidr(cidr);
		InetAddress addr = parseIpLiteral(ip);
		if (range == null || addr == null)
			return false;
		byte[] net  = (byte[]) range[0];
		int    bits = (Integer) range[1];
		byte[] a    = addr.getAddress();
		if (a.length != net.length) // IPv4 vs IPv6
			return false;
		for (int i = 0; i < bits; i++)
		{
			int mask = 0x80 >> (i % 8);
			if ((a[i / 8] & mask) != (net[i / 8] & mask))
				return false;
		}
		return true;
	}

	public static boolean isLoopbackAddress(String ip)
	{
		if ("127.0.0.1".equals(ip) || "::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip) || "[::1]".equals(ip))
			return true;
		// Other spellings, like "[0:0:0:0:0:0:0:1]" (Jetty's getRemoteAddr() for IPv6) or 127.0.0.2
		InetAddress addr = parseIpLiteral(ip);
		return addr != null && addr.isLoopbackAddress();
	}

	/**
	 * Determine the effective client IP without allowing remote callers to spoof X-Forwarded-For.
	 * <p>
	 * X-Forwarded-For is only honored when the immediate peer ({@code remoteAddr}) is a trusted proxy:
	 * loopback (a local nginx/Apache), or an address/range in {@link DbxTuneCentral#PROPKEY_web_trustedProxies}
	 * (a load balancer on another machine). The header is read from the right (each proxy appends the address it
	 * got the request from): the first address that is not a trusted proxy is the client. Addresses to the left of
	 * it were sent by the client itself and can't be trusted.
	 */
	public static String getEffectiveClientIp(HttpServletRequest req)
	{
		String remoteAddr = req.getRemoteAddr();
		String forwarded  = req.getHeader("X-Forwarded-For");
		if (forwarded == null || forwarded.trim().isEmpty())
			return remoteAddr;

		Set<String> trustedProxies = getTrustedProxies();
		if (!isTrustedProxy(remoteAddr, trustedProxies))
			return remoteAddr;

		String[] hops = forwarded.split(",");
		String   ip   = remoteAddr;
		for (int i = hops.length - 1; i >= 0; i--)
		{
			String hop = hops[i].trim();
			if (hop.isEmpty())
				continue;
			ip = hop;
			if (!isTrustedProxy(hop, trustedProxies))
				break;
		}
		return ip;
	}

	private static volatile String      _trustedProxiesRaw;
	private static volatile Set<String> _trustedProxies = new HashSet<>();

	/** 'DbxTuneCentral.web.trustedProxies', parsed again only when the property changes (bad entries are logged once) */
	private static Set<String> getTrustedProxies()
	{
		String raw = Configuration.getCombinedConfiguration().getProperty(DbxTuneCentral.PROPKEY_web_trustedProxies, DbxTuneCentral.DEFAULT_web_trustedProxies);
		raw = raw == null ? "" : raw;
		if (!raw.equals(_trustedProxiesRaw))
		{
			Set<String> set = new HashSet<>();
			for (String p : raw.split(","))
			{
				p = p.trim();
				if (p.isEmpty())
					continue;
				if (p.contains("/") ? parseCidr(p) == null : parseIpLiteral(p) == null)
					_logger.warn("'" + DbxTuneCentral.PROPKEY_web_trustedProxies + "': '" + p + "' is not an IP address or a range (like 10.104.0.20 or 10.104.0.0/24), it is ignored.");
				else
					set.add(p);
			}
			_trustedProxies    = set;
			_trustedProxiesRaw = raw;
		}
		return _trustedProxies;
	}

	/** Loopback, or listed in 'DbxTuneCentral.web.trustedProxies' (an address or a range) */
	private static boolean isTrustedProxy(String ip, Set<String> trustedProxies)
	{
		if (isLoopbackAddress(ip))
			return true;
		InetAddress addr = parseIpLiteral(ip);
		if (addr == null)
			return false;
		for (String p : trustedProxies)
		{
			if (p.contains("/") ? isIpInCidr(ip, p) : addr.equals(parseIpLiteral(p)))
				return true;
		}
		return false;
	}

	public static boolean isIpAllowed(HttpServletRequest req, Set<String> allowedHosts)
	{
		if (allowedHosts == null || allowedHosts.isEmpty() || allowedHosts.contains("*"))
			return true;

		String effectiveIp = getEffectiveClientIp(req);
		if (allowedHosts.contains(effectiveIp))
			return true;

		// Ranges: "10.1.0.0/16", "fd00::/8"
		for (String h : allowedHosts)
			if (h.contains("/") && isIpInCidr(effectiveIp, h))
				return true;

		// Treat IPv4 and IPv6 loopback equivalently if any loopback address is allowlisted
		if (isLoopbackAddress(effectiveIp))
		{
			for (String h : allowedHosts)
			{
				if (isLoopbackAddress(h) || "localhost".equalsIgnoreCase(h))
					return true;
			}
		}
		return false;
	}

	public static boolean isOriginAllowed(HttpServletRequest req, String origin)
	{
		if (origin == null || origin.isEmpty())
			return true;

		String selfBase = buildBaseUrl(req);
		if (origin.equalsIgnoreCase(selfBase) || origin.equalsIgnoreCase(buildRequestBaseUrl(req))) // the public URL, or the one this request came in on
			return true;

		// Allow loopback origins only when this request itself targets loopback
		try
		{
			URI originUri = URI.create(origin);
			String originHost = originUri.getHost();
			String reqHost    = req.getServerName();
			if (originHost != null && reqHost != null
					&& isLoopbackHost(originHost) && isLoopbackHost(reqHost)
					&& ("http".equalsIgnoreCase(originUri.getScheme()) || "https".equalsIgnoreCase(originUri.getScheme())))
			{
				return true;
			}
		}
		catch (Exception ignored)
		{
			return false;
		}
		return false;
	}

	private static boolean isLoopbackHost(String host)
	{
		return "localhost".equalsIgnoreCase(host) || isLoopbackAddress(host);
	}

	public static boolean constantTimeEquals(String expected, String actual)
	{
		if (expected == null || actual == null)
			return false;
		return MessageDigest.isEqual(
				expected.getBytes(StandardCharsets.UTF_8),
				actual  .getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Build the public base URL (scheme://host[:port]), honoring reverse-proxy headers.
	 */
	/**
	 * DbxCentral's address as the clients see it (MCP resource, OAuth issuer and endpoints).
	 * <p>
	 * 'DbxCentral.public.base.url' (or the deprecated 'DbxCentral.baseUrl', like the web login) when set: behind a load balancer
	 * that ends TLS and sends no X-Forwarded-Proto, the request itself says "http" while the clients use "https",
	 * and MCP clients refuse an OAuth resource that doesn't match the URL they connected to.
	 * Else from the request (X-Forwarded-Proto/Host when a proxy sends them).
	 */
	public static String buildBaseUrl(HttpServletRequest req)
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		String baseUrl = conf.getProperty(DailySummaryReportAbstract.PROPKEY_DbxCentralPublicBaseUrl, "");
		if (StringUtil.isNullOrBlank(baseUrl))
			baseUrl = conf.getProperty(DailySummaryReportAbstract.PROPKEY_DbxCentralBaseUrl_deprecated, "");
		if (StringUtil.hasValue(baseUrl))
			return baseUrl.trim().replaceAll("/+$", "");

		return buildRequestBaseUrl(req);
	}

	/** DbxCentral's address from the request (X-Forwarded-Proto/Host when a proxy sends them) */
	private static String buildRequestBaseUrl(HttpServletRequest req)
	{
		String scheme = req.getHeader("X-Forwarded-Proto");
		if (scheme == null || scheme.isEmpty())
			scheme = req.getScheme();
		int comma = scheme.indexOf(',');
		if (comma > 0)
			scheme = scheme.substring(0, comma).trim();

		String host = req.getHeader("X-Forwarded-Host");
		if (host == null || host.isEmpty())
		{
			host = req.getServerName();
			int     port = req.getServerPort();
			boolean dflt = ("http".equalsIgnoreCase(scheme)  && port == 80)
			            || ("https".equalsIgnoreCase(scheme) && port == 443);
			if (!dflt)
				host = host + ":" + port;
		}
		else
		{
			int c = host.indexOf(',');
			if (c > 0)
				host = host.substring(0, c).trim();
		}
		return scheme + "://" + host;
	}

	private static String trimOrNull(String s)
	{
		if (s == null)
			return null;
		String t = s.trim();
		return t.isEmpty() ? null : t;
	}
}

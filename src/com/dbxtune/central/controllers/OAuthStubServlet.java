/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 ******************************************************************************/
package com.dbxtune.central.controllers;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.mcp.McpController;
import com.dbxtune.central.mcp.McpTokenStore;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Minimal OAuth 2.1 Authorization Server for MCP clients (Claude Code, Cursor, VS Code, Codex, ...)
 * that log in with an OAuth Authorization Code + PKCE (S256) flow instead of sending a static
 * {@code Authorization: Bearer <token>} header.
 * <p>
 * The user logs in with their normal DbxCentral login (password, AD, Google, ...), allows the client
 * on a consent page, and the client gets a token of its own for that user ({@link McpTokenStore}).
 * <p>
 * Endpoints:
 * <pre>
 *   GET  /.well-known/oauth-authorization-server  - AS discovery metadata (RFC 8414 + RFC 9207 + CIMD)
 *   POST /register                                - dynamic client registration (RFC 7591, loopback or allowed redirect_uris only)
 *   GET  /oauth/authorize                         - login (if needed) + the consent page
 *   POST /oauth/authorize                         - the consent page's Allow / Deny: redirects with a code (+ RFC 9207 iss)
 *   POST /oauth/token                             - verifies PKCE S256 + RFC 8707 resource; returns the user's token
 * </pre>
 * <p>
 * Security:
 * <ul>
 *   <li>Disabled (HTTP 404) unless {@code DbxTuneCentral.mcp.enabled=true}.</li>
 *   <li>Enforces {@code DbxTuneCentral.mcp.allowedHosts} using {@link McpController#isIpAllowed}.</li>
 *   <li>Authorize needs a DbxCentral login session ({@code req.getRemoteUser() != null}): not logged in = the
 *       login page, which returns to the authorize request afterwards.</li>
 *   <li>The consent is a POST with a one-time value kept in the user's HTTP session (no CSRF), the page can't be framed.</li>
 *   <li>Restricts {@code redirect_uri} to loopback callbacks ({@code localhost}/{@code 127.0.0.1}/{@code [::1]}), plus the exact
 *       addresses an admin allows in {@code DbxTuneCentral.mcp.oauth.allowedRedirectUris} (clients whose login returns to a web page).</li>
 *   <li>Requires mandatory PKCE {@code S256} verification on every token exchange.</li>
 * </ul>
 */
public class OAuthStubServlet
extends HttpServlet
{
	private static final long   serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final String SESSION_PENDING = "mcp.oauth.pending";
	private static final int    MAX_CLIENTS     = 1000;

	// In-memory auth-code store; entries expire after 5 minutes.
	private static final ConcurrentHashMap<String, CodeEntry> _codes = new ConcurrentHashMap<>();

	// Registered clients (client_id -> client_name), only to show the name on the consent page and in Admin -> Users.
	// Lost at restart: the consent page then shows the client_id.
	private static final ConcurrentHashMap<String, String> _clients = new ConcurrentHashMap<>();

	static final class CodeEntry
	{
		final String codeChallenge;   // BASE64URL(SHA256(verifier))
		final String redirectUri;
		final String resource;        // optional RFC 8707 resource indicator
		final String user;            // the DbxCentral user that allowed the client
		final String client;          // the client's name
		final long   expiresAt;

		CodeEntry(String cc, String ru, String res, String user, String client)
		{
			this.codeChallenge = cc  != null ? cc  : "";
			this.redirectUri   = ru  != null ? ru  : "";
			this.resource      = res != null ? res : "";
			this.user          = user;
			this.client        = client;
			this.expiresAt     = System.currentTimeMillis() + 5 * 60 * 1_000L;
		}
		boolean isExpired() { return System.currentTimeMillis() > expiresAt; }
	}

	/** An authorize request waiting for the user's Allow / Deny (kept in the HTTP session) */
	static final class PendingAuth
	{
		final String redirectUri;
		final String state;
		final String codeChallenge;
		final String resource;
		final String issuer;
		final String user;
		final String client;
		final long   expiresAt = System.currentTimeMillis() + 10 * 60 * 1_000L;

		PendingAuth(String redirectUri, String state, String codeChallenge, String resource, String issuer, String user, String client)
		{
			this.redirectUri   = redirectUri;
			this.state         = state;
			this.codeChallenge = codeChallenge;
			this.resource      = resource;
			this.issuer        = issuer;
			this.user          = user;
			this.client        = client;
		}
	}

	// Servlet state
	private boolean      _mcpEnabled;
	private Set<String>  _allowedHosts;
	private Set<String>  _allowedRedirectUris = new LinkedHashSet<>(); // besides loopback, exact match
	private ObjectMapper _om = new ObjectMapper();

	// -------------------------------------------------------------------------
	// Lifecycle
	// -------------------------------------------------------------------------

	@Override
	public void init()
	throws ServletException
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		_mcpEnabled   = conf.getBooleanProperty(McpController.PROPKEY_enabled,  McpController.DEFAULT_enabled);
		_allowedHosts = McpController.parseHostList(conf.getProperty(McpController.PROPKEY_allowedHosts, McpController.DEFAULT_allowedHosts));

		for (String uri : StringUtil.commaStrToList(conf.getProperty(McpController.PROPKEY_oauthAllowedRedirectUris, McpController.DEFAULT_oauthAllowedRedirectUris)))
		{
			uri = uri.trim();
			if (uri.isEmpty())
				continue;
			if (!uri.toLowerCase().startsWith("https://"))
				_logger.warn("OAuthStubServlet: '" + McpController.PROPKEY_oauthAllowedRedirectUris + "': '" + uri + "' is not https, the login code would be sent unencrypted.");
			_allowedRedirectUris.add(uri);
		}

		_logger.info("OAuthStubServlet initialized: mcpEnabled={}, allowedHosts={}, allowedRedirectUris={}", _mcpEnabled, _allowedHosts, _allowedRedirectUris);
	}

	// -------------------------------------------------------------------------
	// Routing
	// -------------------------------------------------------------------------

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (!checkAccess(req, resp))
			return;

		String uri = req.getRequestURI();
		if (uri.contains("oauth-authorization-server"))
			serveAsMetadata(req, resp);
		else if (uri.contains("/oauth/authorize"))
			handleAuthorize(req, resp);
		else
			resp.sendError(HttpServletResponse.SC_NOT_FOUND);
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (!checkAccess(req, resp))
			return;

		String uri = req.getRequestURI();
		if (uri.endsWith("/register"))
			handleRegister(req, resp);
		else if (uri.endsWith("/oauth/authorize"))
			handleConsent(req, resp);
		else if (uri.endsWith("/oauth/token"))
			handleToken(req, resp);
		else
			resp.sendError(HttpServletResponse.SC_NOT_FOUND);
	}

	/** OPTIONS pre-flight for CORS-aware clients */
	@Override
	protected void doOptions(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (!checkAccess(req, resp))
			return;
		resp.setHeader("Access-Control-Allow-Origin",  "*");
		resp.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
		resp.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type");
		resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
	}

	private boolean checkAccess(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		if (!_mcpEnabled)
		{
			resp.sendError(HttpServletResponse.SC_NOT_FOUND, "MCP endpoint is disabled.");
			return false;
		}
		if (!McpController.isIpAllowed(req, _allowedHosts))
		{
			_logger.warn("OAuthStubServlet: access denied from IP '{}' (remoteAddr='{}')",
					McpController.getEffectiveClientIp(req), req.getRemoteAddr());
			resp.sendError(HttpServletResponse.SC_FORBIDDEN, "Access denied.");
			return false;
		}
		return true;
	}

	// -------------------------------------------------------------------------
	// Handler methods
	// -------------------------------------------------------------------------

	/**
	 * GET /.well-known/oauth-authorization-server
	 * RFC 8414 + RFC 9207 + MCP v2 CIMD metadata.
	 */
	private void serveAsMetadata(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String base = McpController.buildBaseUrl(req);
		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("issuer",                                       base);
		meta.put("authorization_endpoint",                       base + "/oauth/authorize");
		meta.put("token_endpoint",                               base + "/oauth/token");
		meta.put("registration_endpoint",                        base + "/register");
		meta.put("response_types_supported",                     new String[]{ "code" });
		meta.put("grant_types_supported",                        new String[]{ "authorization_code" });
		meta.put("code_challenge_methods_supported",             new String[]{ "S256" });
		meta.put("token_endpoint_auth_methods_supported",        new String[]{ "none" });
		meta.put("authorization_response_iss_parameter_supported", true);
		meta.put("client_id_metadata_document_supported",          true);

		_logger.debug("OAuthStubServlet: serving AS metadata for issuer={}", base);
		writeJson(resp, HttpServletResponse.SC_OK, meta);
	}

	/**
	 * POST /register
	 * RFC 7591 Dynamic Client Registration (MCP v2 prefers CIMD, but most clients still register).
	 * Only loopback redirect_uris are accepted. The client_name is remembered for the consent page.
	 */
	private void handleRegister(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String body = req.getReader().lines().collect(Collectors.joining());
		String redirectUri = "";
		String clientName  = "";
		try
		{
			var node = _om.readTree(body);
			var uris = node.path("redirect_uris");
			if (uris.isArray() && uris.size() > 0)
				redirectUri = uris.get(0).asText("");
			clientName = node.path("client_name").asText("");
		}
		catch (Exception ignore)
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_client_metadata", "error_description", "Invalid JSON body"));
			return;
		}

		if (!redirectUri.isEmpty() && !isRedirectUriAllowed(redirectUri))
		{
			_logger.info("OAuthStubServlet: refused client registration of '{}', redirect_uri '{}' is not loopback and not in '{}'.", clientName, redirectUri, McpController.PROPKEY_oauthAllowedRedirectUris);
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_redirect_uri", "error_description", "Only loopback redirect_uris (localhost / 127.0.0.1 / [::1]) are permitted, or the ones an admin allows in '" + McpController.PROPKEY_oauthAllowedRedirectUris + "'."));
			return;
		}

		String clientId = "dbxcentral-mcp-" + UUID.randomUUID().toString().replace("-", "");
		if (_clients.size() >= MAX_CLIENTS)
			_clients.clear();
		_clients.put(clientId, cut(clientName, 100));

		Map<String, Object> reg = new LinkedHashMap<>();
		reg.put("client_id",                  clientId);
		reg.put("client_id_issued_at",        System.currentTimeMillis() / 1_000L);
		reg.put("client_name",                clientName);
		reg.put("redirect_uris",              redirectUri.isEmpty() ? new String[0] : new String[]{ redirectUri });
		reg.put("token_endpoint_auth_method", "none");
		reg.put("grant_types",                new String[]{ "authorization_code" });
		reg.put("response_types",             new String[]{ "code" });

		_logger.info("OAuthStubServlet: registered MCP client '{}' (client_id={}, redirect_uri={})", clientName, clientId, redirectUri);
		writeJson(resp, HttpServletResponse.SC_CREATED, reg);
	}

	/**
	 * GET /oauth/authorize
	 * Not logged in: the login page, which comes back here. Then validates the loopback redirect_uri, PKCE S256
	 * and the optional RFC 8707 resource, and shows the consent page.
	 */
	private void handleAuthorize(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		// The token is the user's: a DbxCentral login is always needed
		String user = req.getRemoteUser();
		if (user == null)
		{
			String accept = req.getHeader("Accept");
			if (accept != null && accept.contains("text/html"))
			{
				String here = req.getRequestURI() + (req.getQueryString() != null ? "?" + req.getQueryString() : "");
				resp.sendRedirect(req.getContextPath() + "/index.html?login=open&returnUrl=" + URLEncoder.encode(here, StandardCharsets.UTF_8));
			}
			else
			{
				resp.sendError(HttpServletResponse.SC_UNAUTHORIZED, "DbxCentral login session required to authorize MCP OAuth client.");
			}
			return;
		}

		String redirectUri         = req.getParameter("redirect_uri");
		String state               = req.getParameter("state");
		String codeChallenge       = req.getParameter("code_challenge");
		String codeChallengeMethod = req.getParameter("code_challenge_method");
		String resource            = req.getParameter("resource");
		String clientId            = req.getParameter("client_id");

		if (!isRedirectUriAllowed(redirectUri))
		{
			_logger.info("OAuthStubServlet: refused login for client '{}', redirect_uri '{}' is not loopback and not in '{}'.", clientId, redirectUri, McpController.PROPKEY_oauthAllowedRedirectUris);
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_request", "error_description", "redirect_uri is required and must be a loopback URI (localhost, 127.0.0.1, or [::1]), or one an admin allows in '" + McpController.PROPKEY_oauthAllowedRedirectUris + "'."));
			return;
		}

		if (StringUtil.isNullOrBlank(codeChallenge) || !"S256".equals(codeChallengeMethod))
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_request", "error_description", "PKCE with code_challenge and code_challenge_method=S256 is required."));
			return;
		}

		String issuer           = McpController.buildBaseUrl(req);
		String expectedResource = issuer + "/mcp";
		if (StringUtil.hasValue(resource) && !matchesResource(expectedResource, resource))
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_target", "error_description", "Invalid resource indicator; expected: " + expectedResource));
			return;
		}

		String client = getClientName(clientId);

		// Remember the request in the user's session, the consent page only posts back a one-time key to it
		String key = UUID.randomUUID().toString().replace("-", "");
		getPendingMap(req.getSession(true)).put(key, new PendingAuth(redirectUri, state, codeChallenge, resource, issuer, user, client));

		writeConsentPage(req, resp, key, user, client, redirectUri);
	}

	/**
	 * POST /oauth/authorize
	 * The consent page's Allow / Deny: redirects to the client's loopback callback with a code (or access_denied).
	 */
	private void handleConsent(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String       user    = req.getRemoteUser();
		HttpSession  session = req.getSession(false);
		String       key     = req.getParameter("key");
		PendingAuth  p       = (session != null && key != null) ? getPendingMap(session).remove(key) : null;

		if (p == null || user == null || !user.equals(p.user) || System.currentTimeMillis() > p.expiresAt)
		{
			resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "This login request has expired (or was already answered). Start the login again from your MCP client.");
			return;
		}

		String sep = p.redirectUri.contains("?") ? "&" : "?";
		String callback;
		if ("allow".equals(req.getParameter("decision")))
		{
			String code = UUID.randomUUID().toString().replace("-", "");
			_codes.put(code, new CodeEntry(p.codeChallenge, p.redirectUri, p.resource, p.user, p.client));

			// Purge expired codes opportunistically
			_codes.entrySet().removeIf(e -> e.getValue().isExpired());

			callback = p.redirectUri + sep + "code=" + URLEncoder.encode(code, StandardCharsets.UTF_8);
			_logger.info("OAuthStubServlet: user '{}' allowed MCP client '{}'", p.user, p.client);
		}
		else
		{
			callback = p.redirectUri + sep + "error=access_denied";
			_logger.info("OAuthStubServlet: user '{}' denied MCP client '{}'", p.user, p.client);
		}
		callback += "&iss=" + URLEncoder.encode(p.issuer, StandardCharsets.UTF_8)
		         + (p.state != null ? "&state=" + URLEncoder.encode(p.state, StandardCharsets.UTF_8) : "");

		resp.sendRedirect(callback);
	}

	/**
	 * POST /oauth/token
	 * Enforces mandatory PKCE S256 verification, redirect_uri match, and RFC 8707 resource validation,
	 * then creates a token for the user that allowed the client.
	 */
	private void handleToken(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String code         = req.getParameter("code");
		String codeVerifier = req.getParameter("code_verifier");
		String grantType    = req.getParameter("grant_type");
		String redirectUri  = req.getParameter("redirect_uri");
		String resource     = req.getParameter("resource");

		if (!"authorization_code".equals(grantType))
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "unsupported_grant_type"));
			return;
		}

		CodeEntry entry = (code != null) ? _codes.remove(code) : null;
		if (entry == null || entry.isExpired())
		{
			_logger.warn("OAuthStubServlet: token request with invalid/expired code");
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_grant", "error_description", "Unknown or expired authorization code"));
			return;
		}

		if (StringUtil.hasValue(redirectUri) && !entry.redirectUri.equals(redirectUri))
		{
			_logger.warn("OAuthStubServlet: redirect_uri mismatch on token exchange");
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_grant", "error_description", "redirect_uri mismatch"));
			return;
		}

		String expectedResource = McpController.buildBaseUrl(req) + "/mcp";
		if (StringUtil.hasValue(resource) && !matchesResource(expectedResource, resource))
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_target", "error_description", "Invalid resource indicator; expected: " + expectedResource));
			return;
		}
		if (StringUtil.hasValue(entry.resource) && StringUtil.hasValue(resource) && !matchesResource(entry.resource, resource))
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_target", "error_description", "resource does not match authorization request"));
			return;
		}

		// Mandatory PKCE S256 verification: BASE64URL(SHA-256(code_verifier)) == code_challenge
		if (StringUtil.isNullOrBlank(codeVerifier) || StringUtil.isNullOrBlank(entry.codeChallenge))
		{
			_logger.warn("OAuthStubServlet: missing PKCE code_verifier");
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_grant", "error_description", "PKCE code_verifier is required"));
			return;
		}
		try
		{
			MessageDigest sha = MessageDigest.getInstance("SHA-256");
			byte[]  hash     = sha.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
			String  computed = Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
			if (!McpController.constantTimeEquals(entry.codeChallenge, computed))
			{
				_logger.warn("OAuthStubServlet: PKCE verification failed");
				writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
						Map.of("error", "invalid_grant", "error_description", "PKCE code_verifier mismatch"));
				return;
			}
		}
		catch (NoSuchAlgorithmException e)
		{
			throw new IOException("SHA-256 unavailable", e);
		}

		String token = McpTokenStore.getInstance().issue(entry.user, entry.client);

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("access_token", token);
		result.put("token_type",   "Bearer");
		result.put("expires_in",   McpTokenStore.getTokenDays() * 86400L);

		writeJson(resp, HttpServletResponse.SC_OK, result);
	}

	// -------------------------------------------------------------------------
	// Helpers
	// -------------------------------------------------------------------------

	/** The consent page: "Allow <client> to read DbxCentral data as <user>?" */
	private void writeConsentPage(HttpServletRequest req, HttpServletResponse resp, String key, String user, String client, String redirectUri)
	throws IOException
	{
		String c = StringEscapeUtils.escapeHtml4(client);
		String u = StringEscapeUtils.escapeHtml4(user);
		String k = StringEscapeUtils.escapeHtml4(key);

		resp.setStatus(HttpServletResponse.SC_OK);
		resp.setContentType("text/html");
		resp.setCharacterEncoding("UTF-8");
		resp.setHeader("Cache-Control",           "no-store");
		resp.setHeader("X-Frame-Options",         "DENY");
		resp.setHeader("Content-Security-Policy", "frame-ancestors 'none'");

		PrintWriter out = resp.getWriter();
		out.println("<!DOCTYPE html>");
		out.println("<html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width, initial-scale=1'>");
		out.println("<title>DbxCentral - Allow MCP client</title>");
		out.println("<script src='/scripts/dbxtune/js/dbxTheme.js'></script>");
		out.println("<link rel='stylesheet' href='/scripts/bootstrap/5.3.8/css/bootstrap.min.css'>");
		out.println("</head><body class='bg-body-secondary'>");
		out.println("<div class='container' style='max-width:560px; margin-top:10vh;'>");
		out.println("<div class='card shadow-sm'><div class='card-body p-4'>");
		out.println("<h4 class='mb-3'>&#128268; Allow <b>" + c + "</b>?</h4>");
		out.println("<p><b>" + c + "</b> wants to read DbxCentral's data <b>as " + u + "</b>: servers, graphs, alarms, Top SQL, Daily Summary Reports, ...</p>");
		out.println("<ul class='small text-body-secondary'>");
		out.println("<li>Read only: nothing is changed or executed in your databases</li>");
		out.println("<li>What it reads (SQL text included) goes to the AI provider that client uses</li>");
		out.println("<li>The access is valid " + McpTokenStore.getTokenDays() + " days. An admin can take it back: Admin &rarr; Users</li>");
		if (!isLoopbackRedirectUri(redirectUri))
			out.println("<li>After Allow, the login code is sent to <b>" + StringEscapeUtils.escapeHtml4(URI.create(redirectUri).getHost()) + "</b> (allowed by your admin)</li>");
		out.println("</ul>");
		out.println("<p class='small'>Only allow it if you just started the login from your AI assistant (Claude Code, Cursor, VS Code, ...).</p>");
		out.println("<form method='post' action='" + req.getContextPath() + "/oauth/authorize' class='d-flex gap-2 justify-content-end'>");
		out.println("<input type='hidden' name='key' value='" + k + "'>");
		out.println("<button type='submit' name='decision' value='deny'  class='btn btn-outline-secondary'>Deny</button>");
		out.println("<button type='submit' name='decision' value='allow' class='btn btn-primary' autofocus>Allow</button>");
		out.println("</form>");
		out.println("</div></div></div></body></html>");
	}

	/** The name to show for a client: from its registration, the host of a CIMD client_id URL, or the client_id */
	private static String getClientName(String clientId)
	{
		if (StringUtil.isNullOrBlank(clientId))
			return "An MCP client";

		String name = _clients.get(clientId);
		if (StringUtil.hasValue(name))
			return name;

		if (clientId.startsWith("https://") || clientId.startsWith("http://"))
		{
			try { return URI.create(clientId).getHost(); }
			catch (Exception ignore) {}
		}
		return cut(clientId, 100);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, PendingAuth> getPendingMap(HttpSession session)
	{
		synchronized (session)
		{
			Map<String, PendingAuth> map = (Map<String, PendingAuth>) session.getAttribute(SESSION_PENDING);
			if (map == null)
			{
				map = new ConcurrentHashMap<>();
				session.setAttribute(SESSION_PENDING, map);
			}
			// Remove old ones (a login that was never answered)
			long now = System.currentTimeMillis();
			map.values().removeIf(p -> now > p.expiresAt);
			return map;
		}
	}

	private static String cut(String str, int maxLen)
	{
		if (str == null)
			return "";
		return str.length() <= maxLen ? str : str.substring(0, maxLen);
	}

	private void writeJson(HttpServletResponse resp, int status, Object body)
	throws IOException
	{
		resp.setStatus(status);
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		resp.setHeader("Access-Control-Allow-Origin", "*");
		_om.writeValue(resp.getOutputStream(), body);
	}

	/** A loopback callback (the user's own computer), or one of the exact addresses in DbxTuneCentral.mcp.oauth.allowedRedirectUris */
	private boolean isRedirectUriAllowed(String redirectUri)
	{
		return isLoopbackRedirectUri(redirectUri) || (redirectUri != null && _allowedRedirectUris.contains(redirectUri));
	}

	private static boolean isLoopbackRedirectUri(String redirectUri)
	{
		if (StringUtil.isNullOrBlank(redirectUri))
			return false;
		try
		{
			URI uri = URI.create(redirectUri);
			String scheme = uri.getScheme();
			String host   = uri.getHost();
			if (host == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)))
				return false;
			return "localhost".equalsIgnoreCase(host) || McpController.isLoopbackAddress(host);
		}
		catch (Exception ignored)
		{
			return false;
		}
	}

	private static boolean matchesResource(String expected, String actual)
	{
		if (expected == null || actual == null)
			return false;
		String e = expected.replaceAll("/+$", "");
		String a = actual.trim().replaceAll("/+$", "");
		return e.equalsIgnoreCase(a);
	}
}

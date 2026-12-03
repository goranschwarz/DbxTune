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
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.mcp.McpController;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Minimal OAuth 2.1 Authorization Server stub for MCP clients (e.g. {@code mcp-remote})
 * that require an OAuth Authorization Code + PKCE (S256) flow instead of sending a static
 * {@code Authorization: Bearer <token>} header directly.
 * <p>
 * Endpoints:
 * <pre>
 *   GET  /.well-known/oauth-authorization-server  - AS discovery metadata (RFC 8414 + RFC 9207 + CIMD)
 *   POST /register                                - legacy dynamic client registration (RFC 7591, loopback only)
 *   GET  /oauth/authorize                         - issues auth code with RFC 9207 iss (requires PKCE S256 + loopback redirect_uri)
 *   POST /oauth/token                             - verifies PKCE S256 + RFC 8707 resource; returns configured API token
 * </pre>
 * <p>
 * Security enforcement:
 * <ul>
 *   <li>Disabled (HTTP 404) unless {@code DbxTuneCentral.mcp.enabled=true}.</li>
 *   <li>Enforces {@code DbxTuneCentral.mcp.allowedHosts} using {@link McpController#isIpAllowed}.</li>
 *   <li>Requires an authenticated DbxCentral session ({@code req.getRemoteUser() != null}) whenever
 *       {@code DbxTuneCentral.login.mandatory=true} or for any non-loopback caller when an
 *       {@code apiToken} is configured, preventing unauthenticated callers from harvesting the token.</li>
 *   <li>Restricts {@code redirect_uri} strictly to loopback callbacks ({@code localhost}/{@code 127.0.0.1}/{@code [::1]}).</li>
 *   <li>Requires mandatory PKCE {@code S256} verification on every token exchange.</li>
 * </ul>
 */
public class OAuthStubServlet
extends HttpServlet
{
	private static final long   serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	// In-memory auth-code store; entries expire after 5 minutes.
	private static final ConcurrentHashMap<String, CodeEntry> _codes = new ConcurrentHashMap<>();

	static final class CodeEntry
	{
		final String codeChallenge;   // BASE64URL(SHA256(verifier))
		final String redirectUri;
		final String resource;        // optional RFC 8707 resource indicator
		final long   expiresAt;

		CodeEntry(String cc, String ru, String res)
		{
			this.codeChallenge = cc  != null ? cc  : "";
			this.redirectUri   = ru  != null ? ru  : "";
			this.resource      = res != null ? res : "";
			this.expiresAt     = System.currentTimeMillis() + 5 * 60 * 1_000L;
		}
		boolean isExpired() { return System.currentTimeMillis() > expiresAt; }
	}

	// Servlet state
	private boolean      _mcpEnabled;
	private String       _apiToken;
	private Set<String>  _allowedHosts;
	private ObjectMapper _om = new ObjectMapper();

	// Lifecycle

	@Override
	public void init()
	throws ServletException
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		_mcpEnabled   = conf.getBooleanProperty(McpController.PROPKEY_enabled,  McpController.DEFAULT_enabled);
		_apiToken     = conf.getProperty       (McpController.PROPKEY_apiToken, McpController.DEFAULT_apiToken);
		_allowedHosts = McpController.parseHostList(conf.getProperty(McpController.PROPKEY_allowedHosts, McpController.DEFAULT_allowedHosts));
		_logger.info("OAuthStubServlet initialized: mcpEnabled={}, apiTokenConfigured={}, allowedHosts={}",
				_mcpEnabled, StringUtil.hasValue(_apiToken), _allowedHosts);
	}

	// Routing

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

	// Handler methods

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
	 * Legacy RFC 7591 Dynamic Client Registration (deprecated in MCP v2 in favor of CIMD).
	 * Only loopback redirect_uris are accepted.
	 */
	private void handleRegister(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String body = req.getReader().lines().collect(Collectors.joining());
		String redirectUri = "";
		try
		{
			var node = _om.readTree(body);
			var uris = node.path("redirect_uris");
			if (uris.isArray() && uris.size() > 0)
				redirectUri = uris.get(0).asText("");
		}
		catch (Exception ignore)
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_client_metadata", "error_description", "Invalid JSON body"));
			return;
		}

		if (!redirectUri.isEmpty() && !isLoopbackRedirectUri(redirectUri))
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_redirect_uri", "error_description", "Only loopback redirect_uris (localhost / 127.0.0.1 / [::1]) are permitted."));
			return;
		}

		Map<String, Object> reg = new LinkedHashMap<>();
		reg.put("client_id",                  "dbxcentral-mcp-client");
		reg.put("client_id_issued_at",        System.currentTimeMillis() / 1_000L);
		reg.put("redirect_uris",              redirectUri.isEmpty() ? new String[0] : new String[]{ redirectUri });
		reg.put("token_endpoint_auth_method", "none");
		reg.put("grant_types",                new String[]{ "authorization_code" });
		reg.put("response_types",             new String[]{ "code" });

		_logger.debug("OAuthStubServlet: registered client redirect_uri={}", redirectUri);
		writeJson(resp, HttpServletResponse.SC_CREATED, reg);
	}

	/**
	 * GET /oauth/authorize
	 * Validates caller authentication, loopback redirect_uri, mandatory PKCE S256,
	 * and optional RFC 8707 resource parameter, then redirects with code + RFC 9207 iss.
	 */
	private void handleAuthorize(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		// Security gate: never hand out an auth code (exchangeable for apiToken) to unauthenticated remote callers.
		boolean loginMandatory = Configuration.getCombinedConfiguration()
				.getBooleanProperty(DbxTuneCentral.PROPKEY_login_mandatory, DbxTuneCentral.DEFAULT_login_mandatory);
		boolean directLoopback = McpController.isLoopbackAddress(req.getRemoteAddr())
				&& StringUtil.isNullOrBlank(req.getHeader("X-Forwarded-For"));

		boolean requiresLogin = loginMandatory || (StringUtil.hasValue(_apiToken) && !directLoopback);
		if (requiresLogin && req.getRemoteUser() == null)
		{
			String accept = req.getHeader("Accept");
			if (accept != null && accept.contains("text/html"))
			{
				resp.sendRedirect(req.getContextPath() + "/index.html?login=open");
			}
			else
			{
				resp.sendError(HttpServletResponse.SC_UNAUTHORIZED,
						"DbxCentral login session required to authorize MCP OAuth client.");
			}
			return;
		}

		String redirectUri         = req.getParameter("redirect_uri");
		String state               = req.getParameter("state");
		String codeChallenge       = req.getParameter("code_challenge");
		String codeChallengeMethod = req.getParameter("code_challenge_method");
		String resource            = req.getParameter("resource");

		if (!isLoopbackRedirectUri(redirectUri))
		{
			writeJson(resp, HttpServletResponse.SC_BAD_REQUEST,
					Map.of("error", "invalid_request", "error_description", "redirect_uri is required and must be a loopback URI (localhost, 127.0.0.1, or [::1])."));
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

		String code = UUID.randomUUID().toString().replace("-", "");
		_codes.put(code, new CodeEntry(codeChallenge, redirectUri, resource));

		// Purge expired codes opportunistically
		_codes.entrySet().removeIf(e -> e.getValue().isExpired());

		String sep      = redirectUri.contains("?") ? "&" : "?";
		String callback = redirectUri
				+ sep + "code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
				+ "&iss=" + URLEncoder.encode(issuer, StandardCharsets.UTF_8)
				+ (state != null ? "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8) : "");

		_logger.debug("OAuthStubServlet: authorized MCP client; redirecting to loopback callback");
		resp.sendRedirect(callback);
	}

	/**
	 * POST /oauth/token
	 * Enforces mandatory PKCE S256 verification, redirect_uri match, and RFC 8707 resource validation,
	 * then returns the configured MCP API token as the access_token.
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

		String token = StringUtil.isNullOrBlank(_apiToken) ? "no-token-configured" : _apiToken;

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("access_token", token);
		result.put("token_type",   "Bearer");
		result.put("expires_in",   86400 * 365);

		_logger.info("OAuthStubServlet: issued access_token to authenticated MCP client");
		writeJson(resp, HttpServletResponse.SC_OK, result);
	}

	// Helpers

	private void writeJson(HttpServletResponse resp, int status, Object body)
	throws IOException
	{
		resp.setStatus(status);
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		resp.setHeader("Access-Control-Allow-Origin", "*");
		_om.writeValue(resp.getOutputStream(), body);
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

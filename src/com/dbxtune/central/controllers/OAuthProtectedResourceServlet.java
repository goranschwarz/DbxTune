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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.mcp.McpController;
import com.dbxtune.utils.Configuration;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * RFC 9728 - OAuth 2.0 Protected Resource Metadata for DbxCentral's MCP endpoint.
 * <p>
 * Mapped to both:
 * <pre>
 *   GET /.well-known/oauth-protected-resource/mcp   (path-scoped, probed first by MCP v2 clients)
 *   GET /.well-known/oauth-protected-resource       (root fallback)
 * </pre>
 * <p>
 * Only serves metadata when {@code DbxTuneCentral.mcp.enabled=true} and the caller
 * satisfies {@code DbxTuneCentral.mcp.allowedHosts}.
 */
public class OAuthProtectedResourceServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private boolean      _mcpEnabled;
	private Set<String>  _allowedHosts;
	private ObjectMapper _om = new ObjectMapper();

	@Override
	public void init()
	throws ServletException
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		_mcpEnabled   = conf.getBooleanProperty(McpController.PROPKEY_enabled, McpController.DEFAULT_enabled);
		_allowedHosts = McpController.parseHostList(conf.getProperty(McpController.PROPKEY_allowedHosts, McpController.DEFAULT_allowedHosts));
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (!_mcpEnabled)
		{
			resp.sendError(HttpServletResponse.SC_NOT_FOUND, "MCP endpoint is disabled.");
			return;
		}
		if (!McpController.isIpAllowed(req, _allowedHosts))
		{
			resp.sendError(HttpServletResponse.SC_FORBIDDEN, "Access denied.");
			return;
		}

		// Build the resource URI - the MCP endpoint
		String baseUrl  = McpController.buildBaseUrl(req);
		String resource = baseUrl + "/mcp";

		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("resource",                 resource);
		meta.put("resource_name",            "DbxCentral MCP Server");
		meta.put("authorization_servers",    new String[]{ baseUrl });
		meta.put("bearer_methods_supported", new String[]{ "header" });

		_logger.debug("OAuthProtectedResourceServlet: serving metadata for resource={}", resource);

		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		resp.setHeader("Access-Control-Allow-Origin", "*");

		_om.writeValue(resp.getOutputStream(), meta);
	}

	/** OPTIONS pre-flight for CORS */
	@Override
	protected void doOptions(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (!_mcpEnabled)
		{
			resp.sendError(HttpServletResponse.SC_NOT_FOUND, "MCP endpoint is disabled.");
			return;
		}
		resp.setHeader("Access-Control-Allow-Origin",  "*");
		resp.setHeader("Access-Control-Allow-Methods", "GET, OPTIONS");
		resp.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type");
		resp.setStatus(HttpServletResponse.SC_NO_CONTENT);
	}
}

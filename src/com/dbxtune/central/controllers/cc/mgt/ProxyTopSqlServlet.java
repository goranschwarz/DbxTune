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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.central.controllers.cc.mgt;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.controllers.Helper;
import com.dbxtune.central.controllers.cc.ProxyHelper;
import com.dbxtune.utils.HtmlQueryString;

/**
 * Central-side proxy for the cross-vendor Top SQL Explorer endpoint on the collector.
 * Supports both {@code GET} and {@code POST} ({@code application/x-www-form-urlencoded}) so
 * {@code action=detail} can send large {@code sqlText} hints without hitting Jetty's 8 KB
 * HTTP request-header limit (HTTP 431).
 */
public class ProxyTopSqlServlet
extends ProxyHelper
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		proxyRequest(req, resp, false);
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		if (req.getCharacterEncoding() == null)
			req.setCharacterEncoding("UTF-8");
		proxyRequest(req, resp, true);
	}

	private void proxyRequest(HttpServletRequest req, HttpServletResponse resp, boolean preferPost)
	throws IOException
	{
		try
		{
			getSrvInfo(req);
		}
		catch (IOException ex)
		{
			_logger.warn("ProxyTopSqlServlet.getSrvInfo failed: " + ex.getMessage());
			sendJsonError(resp, HttpServletResponse.SC_NOT_FOUND, "srv-not-found", ex.getMessage());
			return;
		}

		String collectorBaseUrl = getCollectorBaseUrl();
		if (collectorBaseUrl == null)
		{
			_logger.error("ProxyTopSqlServlet: Can't find Base URL for server '" + getSrvName() + "'.");
			sendJsonError(resp, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
					"collector-offline", "Cannot determine collector URL for server: " + getSrvName());
			return;
		}

		// Collect every parameter except 'srv' so new parameters need no change here
		Map<String, String> params = new LinkedHashMap<>();
		params.put("action", Helper.getParameter(req, "action", "topSql"));
		for (String name : Collections.list(req.getParameterNames()))
		{
			if ("srv".equals(name) || "action".equals(name))
				continue;
			String val = req.getParameter(name);
			if (val != null && !val.isEmpty())
				params.put(name, val);
		}

		String endpointUrl = collectorBaseUrl + "/api/mgt/top-sql";
		String auth = getMgtAuthentication();

		try
		{
			HttpResponse<byte[]> httpResponse;
			if (preferPost)
			{
				String formBody = buildFormBody(params);
				HttpRequest.Builder postBuilder = HttpRequest.newBuilder()
						.uri(URI.create(endpointUrl))
						.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
						.POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8));
				if (auth != null && !auth.isEmpty())
					postBuilder.header("Authorization", auth);

				httpResponse = _httpClient.send(postBuilder.build(), HttpResponse.BodyHandlers.ofByteArray());

				// Rolling-upgrade fallback: if an older collector does not implement POST yet (HTTP 405), retry as safe-length GET
				if (httpResponse.statusCode() == HttpServletResponse.SC_METHOD_NOT_ALLOWED)
				{
					httpResponse = sendGetFallback(endpointUrl, params, auth, 1500);
				}
			}
			else
			{
				httpResponse = sendGetFallback(endpointUrl, params, auth, -1);
			}

			sendResult(httpResponse, resp, APPLICATION_JSON);
		}
		catch (ConnectException ex)
		{
			_logger.warn("ProxyTopSqlServlet: Collector at " + collectorBaseUrl + " is offline: " + ex.getMessage());
			sendJsonError(resp, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
					"collector-offline", "Collector at " + collectorBaseUrl + " is not reachable");
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			throw new IOException("HTTP request was interrupted for URL: " + endpointUrl, ex);
		}
	}

	private HttpResponse<byte[]> sendGetFallback(String endpointUrl, Map<String, String> params, String auth, int maxSqlTextChars)
	throws IOException, InterruptedException
	{
		HtmlQueryString qs = new HtmlQueryString(endpointUrl);
		for (Map.Entry<String, String> e : params.entrySet())
		{
			String val = e.getValue();
			if (maxSqlTextChars > 0 && "sqlText".equals(e.getKey()) && val != null && val.length() > maxSqlTextChars)
				val = val.substring(0, maxSqlTextChars);
			qs.addIfNotEmpty(e.getKey(), val);
		}
		HttpRequest.Builder getBuilder = HttpRequest.newBuilder().uri(URI.create(qs.toString())).GET();
		if (auth != null && !auth.isEmpty())
			getBuilder.header("Authorization", auth);
		return _httpClient.send(getBuilder.build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	private static String buildFormBody(Map<String, String> params)
	{
		StringBuilder sb = new StringBuilder();
		for (Map.Entry<String, String> e : params.entrySet())
		{
			if (sb.length() > 0)
				sb.append('&');
			sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8));
			sb.append('=');
			sb.append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
		}
		return sb.toString();
	}
}

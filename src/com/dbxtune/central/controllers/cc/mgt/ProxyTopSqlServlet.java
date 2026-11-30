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
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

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
 *
 * <pre>GET /api/cc/mgt/top-sql?srv=SRVNAME[&amp;action=topSql|detail]
 *                           [&amp;hours=4][&amp;startTime=...][&amp;endTime=now]
 *                           [&amp;rankBy=share|elapsed|cpu|wait|lio|pio|write|sort|compile|execs]
 *                           [&amp;aggMode=total|avg|share][&amp;dbname=...][&amp;source=auto]
 *                           [&amp;search=...][&amp;topN=50][&amp;includeActive=true][&amp;newRowsMode=auto]</pre>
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

		HtmlQueryString qs = new HtmlQueryString(collectorBaseUrl + "/api/mgt/top-sql");
		qs.add          ("action",        Helper.getParameter(req, "action",        "topSql"));
		qs.addIfNotEmpty("hours",         Helper.getParameter(req, "hours",         ""));
		qs.addIfNotEmpty("lastHours",     Helper.getParameter(req, "lastHours",     ""));
		qs.addIfNotEmpty("startTime",     Helper.getParameter(req, "startTime",     ""));
		qs.addIfNotEmpty("endTime",       Helper.getParameter(req, "endTime",       ""));
		qs.addIfNotEmpty("rankBy",        Helper.getParameter(req, "rankBy",        ""));
		qs.addIfNotEmpty("aggMode",       Helper.getParameter(req, "aggMode",       ""));
		qs.addIfNotEmpty("dbname",        Helper.getParameter(req, "dbname",        ""));
		qs.addIfNotEmpty("source",        Helper.getParameter(req, "source",        ""));
		qs.addIfNotEmpty("search",        Helper.getParameter(req, "search",        ""));
		qs.addIfNotEmpty("topN",          Helper.getParameter(req, "topN",          ""));
		qs.addIfNotEmpty("minExecs",      Helper.getParameter(req, "minExecs",      ""));
		qs.addIfNotEmpty("includeActive", Helper.getParameter(req, "includeActive", ""));
		qs.addIfNotEmpty("newRowsMode",   Helper.getParameter(req, "newRowsMode",   ""));
		qs.addIfNotEmpty("statementId",   Helper.getParameter(req, "statementId",   ""));
		qs.addIfNotEmpty("planHandle",    Helper.getParameter(req, "planHandle",    ""));
		qs.addIfNotEmpty("sqlText",       Helper.getParameter(req, "sqlText",       ""));

		String url = qs.toString();

		HttpRequest.Builder requestBuilder = HttpRequest.newBuilder().uri(URI.create(url)).GET();
		String auth = getMgtAuthentication();
		if (auth != null && !auth.isEmpty())
			requestBuilder.header("Authorization", auth);

		try
		{
			HttpResponse<byte[]> httpResponse = _httpClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofByteArray());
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
			throw new IOException("HTTP request was interrupted for URL: " + url, ex);
		}
	}
}

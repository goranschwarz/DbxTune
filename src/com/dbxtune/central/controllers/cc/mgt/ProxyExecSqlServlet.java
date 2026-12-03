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
package com.dbxtune.central.controllers.cc.mgt;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.PatternSyntaxException;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.controllers.Helper;
import com.dbxtune.central.controllers.cc.ProxyHelper;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.DbxCentralRealm;
import com.dbxtune.central.pcs.objects.DbxCentralSessions;
import com.dbxtune.sql.AdHocSqlExecutor;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * DbxCentral: /api/cc/mgt/exec-sql -- the "SQL Query Tool" (/admin/sql.html). Admin only.
 * <ul>
 *   <li>GET  - <code>{"sqlQueryTool":true, "h2Console":true, "disabledServers":["prod-1"]}</code> what is enabled (the kill switches), and the servers it can't be used for</li>
 *   <li>POST - <code>?srvName=XXX</code> body <code>{"sql":"...", "maxRows":1000, "timeout":60}</code> is forwarded to the Collector's /api/mgt/exec-sql</li>
 * </ul>
 */
public class ProxyExecSqlServlet
extends ProxyHelper
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private boolean isAdmin(HttpServletRequest req)
	{
		return req.isUserInRole(DbxCentralRealm.ROLE_ADMIN) || "admin".equals(req.getRemoteUser());
	}

	private static boolean isSqlQueryToolEnabled()
	{
		return Configuration.getCombinedConfiguration().getBooleanProperty(DbxTuneCentral.PROPKEY_admin_sqlQueryTool_enabled, DbxTuneCentral.DEFAULT_admin_sqlQueryTool_enabled);
	}

	/**
	 * Is the SQL Query Tool disabled for this server? (property: DbxTuneCentral.admin.sqlQueryTool.disabledServers, a comma separated list of regular expressions)
	 * @return the regex that matched, or null if it's NOT disabled
	 */
	private static String getDisabledServerMatch(String srvName)
	{
		String list = Configuration.getCombinedConfiguration().getProperty(DbxTuneCentral.PROPKEY_admin_sqlQueryTool_disabledServers, DbxTuneCentral.DEFAULT_admin_sqlQueryTool_disabledServers);
		for (String regex : StringUtil.commaStrToList(list, true))
		{
			try
			{
				if (srvName.matches(regex))
					return regex;
			}
			catch (PatternSyntaxException ex)
			{
				// A faulty regex can't open up a server: compare it as a plain name instead
				_logger.warn("Faulty regular expression '" + regex + "' in '" + DbxTuneCentral.PROPKEY_admin_sqlQueryTool_disabledServers + "', it's compared as a plain server name. " + ex.getDescription());
				if (srvName.equals(regex))
					return regex;
			}
		}
		return null;
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		if ( ! isAdmin(req) )
		{
			sendJsonError(resp, HttpServletResponse.SC_FORBIDDEN, "admin-required", "You need to be logged in with admin rights.");
			return;
		}

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("sqlQueryTool", isSqlQueryToolEnabled());
		result.put("h2Console"   , Configuration.getCombinedConfiguration().getBooleanProperty(DbxTuneCentral.PROPKEY_admin_h2Console_enabled, DbxTuneCentral.DEFAULT_admin_h2Console_enabled));

		// The servers it's disabled for (they are still listed in the page, but marked as disabled)
		List<String> disabledServers = new ArrayList<>();
		try
		{
			for (DbxCentralSessions s : CentralPersistReader.getInstance().getSessions(true, -1))
				if (getDisabledServerMatch(s.getServerName()) != null)
					disabledServers.add(s.getServerName());
		}
		catch (SQLException ex)
		{
			_logger.warn("SQL Query Tool: problems getting the server list. Caught: " + ex);
		}
		result.put("disabledServers", disabledServers);

		resp.setContentType(APPLICATION_JSON);
		resp.setCharacterEncoding("UTF-8");
		Helper.createObjectMapper().writeValue(resp.getWriter(), result);
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		String srvName = req.getParameter("srvName");
		if ( ! isAdmin(req) )
		{
			_logger.warn("Rejected SQL Query Tool request for server '" + (srvName == null ? null : srvName.replaceAll("[\r\n]", "_")) + "', not logged in as admin. user='" + req.getRemoteUser() + "', from host '" + req.getRemoteHost() + "'.");
			sendJsonError(resp, HttpServletResponse.SC_FORBIDDEN, "admin-required", "You need to be logged in with admin rights to use the SQL Query Tool.");
			return;
		}
		if ( ! isSqlQueryToolEnabled() )
		{
			sendJsonError(resp, HttpServletResponse.SC_FORBIDDEN, "sql-query-tool-disabled", "The SQL Query Tool is disabled in DbxCentral (" + DbxTuneCentral.PROPKEY_admin_sqlQueryTool_enabled + "=false).");
			return;
		}

		String disabledBy = srvName == null ? null : getDisabledServerMatch(srvName);
		if (disabledBy != null)
		{
			sendJsonError(resp, HttpServletResponse.SC_FORBIDDEN, "server-disabled", "The SQL Query Tool is disabled for server '" + srvName + "' in DbxCentral (" + DbxTuneCentral.PROPKEY_admin_sqlQueryTool_disabledServers + ", matched by '" + disabledBy + "').");
			return;
		}

		// The ProxyHelper keeps the collector info in fields (the servlet is a singleton), so pick them up together
		String  baseUrl;
		String  authStr;
		boolean isLocalMetrics;
		synchronized (this)
		{
			try
			{
				getSrvInfo(req);
			}
			catch (IOException ex)
			{
				sendJsonError(resp, HttpServletResponse.SC_NOT_FOUND, "collector-not-running", "No running Collector was found for server '" + srvName + "'.");
				return;
			}
			baseUrl = getCollectorBaseUrl();
			authStr = getMgtAuthentication();
			isLocalMetrics = _isLocalMetrics;
		}
		if (isLocalMetrics || baseUrl == null)
		{
			sendJsonError(resp, HttpServletResponse.SC_NOT_FOUND, "collector-not-running", "No Collector management port was found for server '" + srvName + "'.");
			return;
		}

		// Add who is asking (for the Collector's log)
		ObjectMapper om = Helper.createObjectMapper();
		ObjectNode body = (ObjectNode) om.readTree(IOUtils.toString(req.getInputStream(), StandardCharsets.UTF_8));
		body.put("dbxcUser", req.getRemoteUser());
		int timeout = body.path("timeout").asInt(AdHocSqlExecutor.DEFAULT_QUERY_TIMEOUT);

		if ( ! body.path("infoOnly").asBoolean(false) )
			_logger.info("SQL Query Tool: user '" + req.getRemoteUser() + "' from host '" + req.getRemoteHost() + "', server '" + srvName + "'" + (body.path("dbname").asText("").isBlank() ? "" : ", database '" + body.path("dbname").asText("") + "'") + " executes: "
				+ StringUtil.truncate(body.path("sql").asText("").replace('\n', ' ').replace('\r', ' '), 200, true, null));

		HttpRequest.Builder rb = HttpRequest.newBuilder()
				.uri(URI.create(baseUrl + "/api/mgt/exec-sql"))
				.header("Content-Type", "application/json")
				.header("Accept", "application/json")
				.header("Authorization", authStr)
				.POST(HttpRequest.BodyPublishers.ofByteArray(om.writeValueAsString(body).getBytes(StandardCharsets.UTF_8)));
		if (timeout > 0)
			rb.timeout(Duration.ofSeconds(timeout + 30)); // connect + several batches: the query timeout is per statement

		try
		{
			HttpResponse<byte[]> httpResponse = _httpClient.send(rb.build(), HttpResponse.BodyHandlers.ofByteArray());
			resp.setStatus(httpResponse.statusCode());
			sendResult(httpResponse, resp, APPLICATION_JSON);
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			sendJsonError(resp, HttpServletResponse.SC_GATEWAY_TIMEOUT, "interrupted", "The request to the Collector was interrupted.");
		}
		catch (IOException ex) // connect refused, HttpTimeoutException
		{
			sendJsonError(resp, HttpServletResponse.SC_BAD_GATEWAY, "collector-error", "Problems talking to the Collector for server '" + srvName + "': " + ex);
		}
	}
}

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
package com.dbxtune.mgt.controllers;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterController;
import com.dbxtune.Version;
import com.dbxtune.central.controllers.Helper;
import com.dbxtune.mgt.NoGuiManagementServer;
import com.dbxtune.sql.AdHocSqlExecutor;
import com.dbxtune.sql.JdbcUrlParser;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.ServletUtils;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Collector-side servlet: /api/mgt/exec-sql -- Execute ad-hoc SQL on the monitored DBMS (DbxCentral: Admin, SQL Query Tool)
 * <p>
 * Needs the management "Authorization" token. Runs on a NEW connection (a clone of the monitor connection), never on the one used for sampling.
 * <p>
 * POST body: <code>{"sql":"select 1", "maxRows":1000, "timeout":60, "dbxcUser":"admin"}</code><br>
 * or <code>{"infoOnly":true}</code>: only connect and return <code>{"connInfo":{...}, "databases":[...]}</code> (who/where we are connected, for the status bar; databases only for Postgres/Db2)<br>
 * Optional <code>"dbname"</code> (Postgres/Db2): connect to that database instead of the Collector's (other vendors: use 'use dbname' in the SQL)<br>
 * Returns: see {@link AdHocSqlExecutor#execute(DbxConnection, String, int, int)}, or <code>{"error":"...", "message":"..."}</code>
 * <p>
 * Can be turned off with: {@link NoGuiManagementServer#PROPKEY_NOGUI_MANAGEMENT_sqlQueryTool_enabled}
 */
public class ExecSqlServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		ServletOutputStream out = resp.getOutputStream();

		boolean isAuthorized = ServletUtils.checkBasicOrTokenAuthentication(req, resp, out);
		if ( ! isAuthorized )
			return;

		if ( ! Configuration.getCombinedConfiguration().getBooleanProperty(NoGuiManagementServer.PROPKEY_NOGUI_MANAGEMENT_sqlQueryTool_enabled, NoGuiManagementServer.DEFAULT_NOGUI_MANAGEMENT_sqlQueryTool_enabled) )
		{
			sendError(resp, out, HttpServletResponse.SC_FORBIDDEN, "sql-query-tool-disabled",
					"The SQL Query Tool is disabled at this Collector (" + NoGuiManagementServer.PROPKEY_NOGUI_MANAGEMENT_sqlQueryTool_enabled + "=false).");
			return;
		}

		JsonNode body = Helper.createObjectMapper().readTree(IOUtils.toString(req.getInputStream(), StandardCharsets.UTF_8));
		String sql      = body.path("sql"     ).asText("");
		int    maxRows  = body.path("maxRows" ).asInt(AdHocSqlExecutor.DEFAULT_MAX_ROWS);
		int    timeout  = body.path("timeout" ).asInt(AdHocSqlExecutor.DEFAULT_QUERY_TIMEOUT);
		String dbxcUser = body.path("dbxcUser").asText("-unknown-");
		boolean infoOnly = body.path("infoOnly").asBoolean(false);
		String dbname   = body.path("dbname"  ).asText("").trim(); // Postgres/Db2: connect to this database (instead of the Collector's)

		if ( ! infoOnly && StringUtil.isNullOrBlank(sql))
		{
			sendError(resp, out, HttpServletResponse.SC_BAD_REQUEST, "bad-param", "No SQL text was given.");
			return;
		}
		if (dbname.matches(".*[/?;:&=\\\\\\s].*")) // it's put in the JDBC URL: no URL/option characters (or backslash/space)
		{
			sendError(resp, out, HttpServletResponse.SC_BAD_REQUEST, "bad-param", "The database name '" + dbname + "' has characters that can't be used in a JDBC URL.");
			return;
		}
		if ( ! CounterController.hasInstance() || CounterController.getInstance().getMonConnection() == null )
		{
			sendError(resp, out, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "not-connected", "The Collector is not connected to the DBMS right now.");
			return;
		}

		if ( ! infoOnly )
			_logger.info("SQL Query Tool: user '" + dbxcUser + "' (via " + req.getRemoteAddr() + ") executes" + (dbname.isEmpty() ? "" : " in database '" + dbname + "'") + ": " + StringUtil.truncate(sql.replace('\n', ' ').replace('\r', ' '), 200, true, null));

		DbxConnection conn = null;
		try
		{
			// A copy of the Collector's connection properties (same as cloneMonConnection(), but we change a bit more)
			DbxConnection  mainConn = CounterController.getInstance().getMonConnection();
			ConnectionProp connProp = new ConnectionProp(mainConn.getConnPropOrDefault());
			String         url      = connProp.getUrl();

			// Application name, so the DBA can see these sessions (for example: PostgresTune-SqlQueryTool)
			// DbxConnection.connect() only passes the app name for ASE and SQL Server, and the Collector's options carry its OWN name for
			// Postgres (ApplicationName=PostgresTune), which the Postgres CMs use to hide the Collector's sessions: so set it here, only for this tool
			String appName = Version.getAppName() + "-SqlQueryTool";
			connProp.setAppName(appName); // ASE, SQL Server
			if      (url.startsWith("jdbc:postgresql:" )) connProp.setUrlOption("ApplicationName"     , appName);
			else if (url.startsWith("jdbc:mysql:"      )) connProp.setUrlOption("connectionAttributes", "program_name:" + appName);
			else if (url.startsWith("jdbc:mariadb:"    )) connProp.setUrlOption("connectionAttributes", "program_name:" + appName);
			else if (url.startsWith("jdbc:oracle:"     )) connProp.setUrlOption("v$session.program"   , appName);
			else if (url.startsWith("jdbc:db2:"        )) connProp.setUrlOption("clientProgramName"   , appName);

			// Postgres and Db2: the database is part of the connection (there is no 'use dbname'), so it's set in the URL
			boolean dbInUrl = mainConn.isDatabaseProduct(DbUtils.DB_PROD_NAME_POSTGRES, DbUtils.DB_PROD_NAME_DB2_LUW);
			if (dbInUrl && StringUtil.hasValue(dbname))
			{
				// Same as CounterSampleCatalogIteratorPostgres.getConnection(): another database in the URL
				JdbcUrlParser p = JdbcUrlParser.parse(url);
				String oldPath = StringUtil.nullToValue(p.getPath(), "");
				int    colon   = oldPath.indexOf(':'); // Db2: jdbc:db2://host:port/DBNAME:prop=val; -- keep the properties
				p.setPath("/" + dbname + (colon >= 0 ? oldPath.substring(colon) : ""));
				connProp.setUrl(p.toUrl());
			}

			conn = DbxConnection.connect(null, connProp);

			// Do NOT run SQL as an admin (sysadmin, superuser, DBA...), unless it's allowed for this Collector (test environments)
			// Checked on every connection: the login's rights may have changed
			if ( ! Configuration.getCombinedConfiguration().getBooleanProperty(NoGuiManagementServer.PROPKEY_NOGUI_MANAGEMENT_sqlQueryTool_allowPrivilegedLogin, NoGuiManagementServer.DEFAULT_NOGUI_MANAGEMENT_sqlQueryTool_allowPrivilegedLogin) )
			{
				String reason = AdHocSqlExecutor.getPrivilegedLoginReason(conn);
				if (reason != null)
				{
					if ( ! infoOnly )
						_logger.warn("SQL Query Tool: refused for user '" + dbxcUser + "': " + reason);
					sendError(resp, out, HttpServletResponse.SC_FORBIDDEN, "privileged-login",
							reason + " The SQL Query Tool is not allowed with an admin login. Use a Collector login without admin rights, or (test environments) set '"
							+ NoGuiManagementServer.PROPKEY_NOGUI_MANAGEMENT_sqlQueryTool_allowPrivilegedLogin + "=true' for this Collector.");
					return; // the connection is closed in finally
				}
			}

			Map<String, Object> result;
			if (infoOnly)
			{
				result = new LinkedHashMap<>();
				result.put("connInfo", AdHocSqlExecutor.getConnectionInfo(conn, mainConn.getDbmsServerNameNoThrow())); // the Collector's name is cached (Postgres: a reverse DNS lookup)

				// Postgres/Db2: what databases can be picked in the page
				if (dbInUrl)
				{
					List<String> dbList = new ArrayList<>();
					if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_POSTGRES))
					{
						try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery("select datname from pg_database where datallowconn and not datistemplate order by datname"))
						{
							while (rs.next())
								dbList.add(rs.getString(1));
						}
					}
					else // Db2: one database per connection, and no simple list of the other databases; the page lets you type a name
					{
						String cur = conn.getCatalog();
						if (StringUtil.hasValue(cur))
							dbList.add(cur.trim());
					}
					result.put("databases", dbList);
				}
			}
			else
			{
				result = AdHocSqlExecutor.execute(conn, sql, maxRows, timeout);
				result.put("connInfo", AdHocSqlExecutor.getConnectionInfo(conn, mainConn.getDbmsServerNameNoThrow())); // after the execution: 'use db' may have changed the database
			}
			result.put("srvName", CounterController.getInstance().getServerName());

			Helper.createObjectMapper().writeValue(out, result);
		}
		catch (Exception ex)
		{
			_logger.warn("SQL Query Tool: problems connecting to or executing at the DBMS. Caught: " + ex);
			sendError(resp, out, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "exec-failed", "Problems connecting to the DBMS: " + ex.getMessage());
		}
		finally
		{
			if (conn != null)
				conn.closeNoThrow();
		}
		out.flush();
		out.close();
	}

	private void sendError(HttpServletResponse resp, ServletOutputStream out, int status, String error, String message)
	throws IOException
	{
		resp.setStatus(status);
		Map<String, Object> e = new LinkedHashMap<>();
		e.put("error"  , error);
		e.put("message", message);
		Helper.createObjectMapper().writeValue(out, e);
	}
}

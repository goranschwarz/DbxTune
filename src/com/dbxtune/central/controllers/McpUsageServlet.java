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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.mcp.McpUsageLog;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.CentralPersistWriterBase;
import com.dbxtune.central.pcs.CentralPersistWriterBase.Table;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The MCP usage log (table {@code DbxCentralMcpUsage}, written by {@link McpUsageLog}) for the Admin page: MCP Usage.
 * <p>
 * {@code GET /admin/mcp-usage?op=summary|recent&hours=168[&who=][&tool=][&srv=][&status=]}
 * <ul>
 *   <li>{@code summary}: totals, and the calls per caller, per tool and per server</li>
 *   <li>{@code recent}:  the latest calls (max 500)</li>
 * </ul>
 * Filters: {@code who} = a user name, or {@code apiToken} / {@code anonymous} (calls without a user);
 * {@code tool} = tool name / resource URI / prompt name; {@code srv} = server name ({@code -} = calls without a server);
 * {@code status} = {@code ok}, or {@code failed} (toolError + error).
 */
public class McpUsageServlet extends HttpServlet
{
	private static final long   serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final int RECENT_MAX_ROWS = 500;

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");

		ObjectMapper om = Helper.createObjectMapper();
		String       op = StringUtil.nullToValue(req.getParameter("op"), "").trim();

		if (!CentralPersistReader.hasInstance())
		{
			resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
			om.writeValue(resp.getWriter(), om.createObjectNode().put("error", "Service not available."));
			return;
		}

		int  hours = Math.max(1, StringUtil.parseInt(req.getParameter("hours"), 168));
		long from  = System.currentTimeMillis() - hours * 3600_000L;

		// The filters, as a WHERE clause + its values (the same for all queries)
		String who    = trimOrNull(req.getParameter("who"));
		String tool   = trimOrNull(req.getParameter("tool"));
		String srv    = trimOrNull(req.getParameter("srv"));
		String status = trimOrNull(req.getParameter("status"));

		DbxConnection conn = null;
		try
		{
			conn = CentralPersistReader.getInstance().getConnection();
			String lq      = conn.getLeftQuote();
			String rq      = conn.getRightQuote();
			String tabName = CentralPersistWriterBase.getTableName(conn, null, Table.CENTRAL_MCP_USAGE, null, true);

			StringBuilder where  = new StringBuilder(" WHERE " + lq + "CallTime" + rq + " >= ?");
			List<Object>  values = new ArrayList<>();
			values.add(new Timestamp(from));
			if (who != null)
			{
				if (McpUsageLog.AUTH_API_TOKEN.equals(who) || McpUsageLog.AUTH_ANONYMOUS.equals(who))
					where.append(" AND " + lq + "UserName" + rq + " IS NULL AND " + lq + "AuthType" + rq + " = ?");
				else
					where.append(" AND " + lq + "UserName" + rq + " = ?");
				values.add(who);
			}
			if (tool != null)
			{
				where.append(" AND " + lq + "Name" + rq + " = ?");
				values.add(tool);
			}
			if (srv != null)
			{
				if ("-".equals(srv))
					where.append(" AND " + lq + "SrvName" + rq + " IS NULL");
				else
				{
					where.append(" AND " + lq + "SrvName" + rq + " = ?");
					values.add(srv);
				}
			}
			if ("ok".equals(status))
				where.append(" AND " + lq + "Status" + rq + " = '" + McpUsageLog.STATUS_OK + "'");
			else if ("failed".equals(status))
				where.append(" AND " + lq + "Status" + rq + " <> '" + McpUsageLog.STATUS_OK + "'");

			ObjectNode out = om.createObjectNode();
			out.put("hours",    hours);
			out.put("keepDays", McpUsageLog.getKeepDays());
			out.put("enabled",  McpUsageLog.isEnabled());

			if ("summary".equals(op))
			{
				String aggCols = "count(*)"
						+ ", sum(case when " + lq + "Status" + rq + " <> '" + McpUsageLog.STATUS_OK + "' then 1 else 0 end)"
						+ ", sum(" + lq + "ExecTimeMs" + rq + ")"
						+ ", max(" + lq + "ExecTimeMs" + rq + ")"
						+ ", sum(" + lq + "ResponseChars" + rq + ")"
						+ ", max(" + lq + "CallTime" + rq + ")";

				// Per caller (and client): merged to one row per caller here, with its clients as a list
				Map<String, ObjectNode>      byWho        = new LinkedHashMap<>();
				Map<String, TreeSet<String>> clientsByWho = new LinkedHashMap<>();
				String sql = "SELECT " + lq + "AuthType" + rq + ", " + lq + "UserName" + rq + ", " + lq + "ClientName" + rq + ", " + aggCols
						+ " FROM " + tabName + where
						+ " GROUP BY " + lq + "AuthType" + rq + ", " + lq + "UserName" + rq + ", " + lq + "ClientName" + rq;
				try (PreparedStatement pstmt = prepare(conn, sql, values); ResultSet rs = pstmt.executeQuery())
				{
					while (rs.next())
					{
						String authType = rs.getString(1);
						String user     = rs.getString(2);
						String key      = user != null ? user : authType;
						ObjectNode n = byWho.get(key);
						if (n == null)
						{
							n = om.createObjectNode();
							n.put("who",      key);
							n.put("isUser",   user != null);
							n.put("authType", authType);
							byWho.put(key, n);
							clientsByWho.put(key, new TreeSet<>());
						}
						else if (!n.path("authType").asText().contains(authType))
						{
							n.put("authType", n.path("authType").asText() + ", " + authType); // the same user by OAuth and by a browser session
						}
						if (rs.getString(3) != null)
							clientsByWho.get(key).add(rs.getString(3));
						addAgg(n, rs, 4);
					}
				}
				ArrayNode whoArr = om.createArrayNode();
				for (Map.Entry<String, ObjectNode> e : byWho.entrySet())
				{
					e.getValue().put("clients", String.join(", ", clientsByWho.get(e.getKey())));
					whoArr.add(finishAgg(e.getValue()));
				}
				out.set("byWho", sortByCalls(om, whoArr));

				// Per tool
				ArrayNode toolArr = om.createArrayNode();
				sql = "SELECT " + lq + "Method" + rq + ", " + lq + "Name" + rq + ", " + aggCols
						+ " FROM " + tabName + where
						+ " GROUP BY " + lq + "Method" + rq + ", " + lq + "Name" + rq;
				try (PreparedStatement pstmt = prepare(conn, sql, values); ResultSet rs = pstmt.executeQuery())
				{
					while (rs.next())
					{
						ObjectNode n = om.createObjectNode();
						n.put("method", rs.getString(1));
						n.put("tool",   rs.getString(2));
						addAgg(n, rs, 3);
						toolArr.add(finishAgg(n));
					}
				}
				out.set("byTool", sortByCalls(om, toolArr));

				// Per server
				ArrayNode srvArr = om.createArrayNode();
				sql = "SELECT " + lq + "SrvName" + rq + ", " + aggCols
						+ " FROM " + tabName + where
						+ " GROUP BY " + lq + "SrvName" + rq;
				try (PreparedStatement pstmt = prepare(conn, sql, values); ResultSet rs = pstmt.executeQuery())
				{
					while (rs.next())
					{
						ObjectNode n = om.createObjectNode();
						n.put("srv", rs.getString(1)); // null = a tool without a server (list_servers, get_servers_overview...)
						addAgg(n, rs, 2);
						srvArr.add(finishAgg(n));
					}
				}
				out.set("bySrv", sortByCalls(om, srvArr));

				// Totals (from the per-tool rows: every call is in exactly one)
				long calls = 0, errors = 0, sumMs = 0, maxMs = 0;
				for (int i = 0; i < toolArr.size(); i++)
				{
					ObjectNode n = (ObjectNode) toolArr.get(i);
					calls  += n.path("calls").asLong();
					errors += n.path("errors").asLong();
					sumMs  += n.path("sumMs").asLong();
					maxMs   = Math.max(maxMs, n.path("maxMs").asLong());
				}
				ObjectNode totals = om.createObjectNode();
				totals.put("calls",   calls);
				totals.put("errors",  errors);
				totals.put("callers", whoArr.size());
				totals.put("avgMs",   calls > 0 ? sumMs / calls : 0);
				totals.put("maxMs",   maxMs);
				out.set("totals", totals);
			}
			else if ("recent".equals(op))
			{
				ArrayNode arr = om.createArrayNode();
				String sql = "SELECT "
						+        lq + "CallTime"      + rq
						+ ", " + lq + "AuthType"      + rq
						+ ", " + lq + "UserName"      + rq
						+ ", " + lq + "ClientName"    + rq
						+ ", " + lq + "ClientIp"      + rq
						+ ", " + lq + "Method"        + rq
						+ ", " + lq + "Name"          + rq
						+ ", " + lq + "SrvName"       + rq
						+ ", " + lq + "ArgsJson"      + rq
						+ ", " + lq + "ExecTimeMs"    + rq
						+ ", " + lq + "ResponseChars" + rq
						+ ", " + lq + "Status"        + rq
						+ ", " + lq + "ErrorMsg"      + rq
						+ " FROM " + tabName + where
						+ " ORDER BY " + lq + "CallTime" + rq + " DESC";
				try (PreparedStatement pstmt = prepare(conn, sql, values))
				{
					pstmt.setMaxRows(RECENT_MAX_ROWS);
					try (ResultSet rs = pstmt.executeQuery())
					{
						while (rs.next())
						{
							ObjectNode n = om.createObjectNode();
							Timestamp ts = rs.getTimestamp(1);
							n.put("time",     ts != null ? ts.toString() : "");
							n.put("authType", rs.getString(2));
							n.put("user",     rs.getString(3));
							n.put("client",   rs.getString(4));
							n.put("ip",       rs.getString(5));
							n.put("method",   rs.getString(6));
							n.put("tool",     rs.getString(7));
							n.put("srv",      rs.getString(8));
							n.put("args",     rs.getString(9));
							n.put("ms",       rs.getInt(10));
							n.put("chars",    rs.getInt(11));
							n.put("status",   rs.getString(12));
							n.put("error",    rs.getString(13));
							arr.add(n);
						}
					}
				}
				out.set("calls", arr);
				out.put("maxRows", RECENT_MAX_ROWS);
			}
			else
			{
				resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
				om.writeValue(resp.getWriter(), om.createObjectNode().put("error", "Unknown op '" + op + "', expected: summary, recent"));
				return;
			}

			om.writeValue(resp.getWriter(), out);
		}
		catch (SQLException ex)
		{
			_logger.error("McpUsageServlet: database error for op='" + op + "'.", ex);
			resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
			om.writeValue(resp.getWriter(), om.createObjectNode().put("error", "Database error: " + ex.getMessage()));
		}
		finally
		{
			if (conn != null)
				CentralPersistReader.getInstance().releaseConnection(conn);
		}
	}

	private static PreparedStatement prepare(DbxConnection conn, String sql, List<Object> values)
	throws SQLException
	{
		PreparedStatement pstmt = conn.prepareStatement(sql);
		for (int i = 0; i < values.size(); i++)
			pstmt.setObject(i + 1, values.get(i));
		return pstmt;
	}

	/** Add the aggregates (count, errors, sum ms, max ms, sum chars, last call) to a row; merged when the row already has them */
	private static void addAgg(ObjectNode n, ResultSet rs, int col)
	throws SQLException
	{
		n.put("calls",  n.path("calls" ).asLong() + rs.getLong(col));
		n.put("errors", n.path("errors").asLong() + rs.getLong(col + 1));
		n.put("sumMs",  n.path("sumMs" ).asLong() + rs.getLong(col + 2));
		n.put("maxMs",  Math.max(n.path("maxMs").asLong(), rs.getLong(col + 3)));
		n.put("chars",  n.path("chars" ).asLong() + rs.getLong(col + 4));
		Timestamp last = rs.getTimestamp(col + 5);
		if (last != null && last.toString().compareTo(n.path("lastCall").asText("")) > 0)
			n.put("lastCall", last.toString());
	}

	private static ObjectNode finishAgg(ObjectNode n)
	{
		long calls = n.path("calls").asLong();
		n.put("avgMs", calls > 0 ? n.path("sumMs").asLong() / calls : 0);
		return n;
	}

	private static ArrayNode sortByCalls(ObjectMapper om, ArrayNode arr)
	{
		List<ObjectNode> list = new ArrayList<>();
		arr.forEach(n -> list.add((ObjectNode) n));
		list.sort((a, b) -> Long.compare(b.path("calls").asLong(), a.path("calls").asLong()));
		ArrayNode sorted = om.createArrayNode();
		list.forEach(sorted::add);
		return sorted;
	}

	private static String trimOrNull(String s)
	{
		if (s == null) return null;
		s = s.trim();
		return s.isEmpty() ? null : s;
	}
}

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
package com.dbxtune.central.controllers;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.postgres.PostgresDeadlock;
import com.dbxtune.cm.postgres.PostgresDeadlock.PgProcess;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * <pre>POST /api/postgres/deadlock-parse</pre>
 * Parses either:
 * <ul>
 *   <li>Pasted server log text (<code>log</code> or <code>xml</code> param, optional <code>eventTime</code> and <code>index</code>)
 *       from the Deadlock Viewer or DSR <code>view</code> link: <code>stderr</code>, Cloud SQL log, <code>jsonlog</code>,
 *       <code>csvlog</code>, or bare <code>DETAIL:</code> lines (supports multiple deadlocks in one paste).</li>
 *   <li>A structured <code>CmErrorLog</code> / <code>CmErrorLogJson</code> <code>40P01</code> row from Counter Details Row Detail
 *       (params: <code>detail</code>, <code>eventTime</code>, <code>pid</code>, <code>user</code>, <code>db</code>,
 *       <code>app</code>, <code>host</code>, <code>context</code>, <code>hint</code>, <code>query</code>, <code>message</code>).</li>
 * </ul>
 * Returns JSON consumed by <code>dbxDeadlockPostgres.js</code>.
 */
public class PostgresDeadlockParseServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		req.setCharacterEncoding("UTF-8");
		String logText      = firstNonBlank(req.getParameter("log"), req.getParameter("xml"));
		String detailParam  = req.getParameter("detail");
		String eventTimeStr = req.getParameter("eventTime");

		if (StringUtil.isNullOrBlank(logText) && StringUtil.isNullOrBlank(detailParam))
		{
			resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Parameter 'log' (or 'detail') is required.");
			return;
		}

		Timestamp eventTime = parseTimestamp(eventTimeStr);
		Map<String, Object> out = new LinkedHashMap<>();

		try
		{
			List<PostgresDeadlock> parsedList;
			if (StringUtil.hasValue(detailParam))
			{
				Integer pid  = StringUtil.hasValue(req.getParameter("pid")) ? StringUtil.parseInt(req.getParameter("pid"), 0) : null;
				String  user = req.getParameter("user");
				String  db   = req.getParameter("db");
				String  app  = req.getParameter("app");
				String  host = req.getParameter("host");
				String  ctx  = req.getParameter("context");
				String  hint = req.getParameter("hint");
				String  qry  = req.getParameter("query");
				String  msg  = req.getParameter("message");

				PostgresDeadlock single = PostgresDeadlock.parseRow(
						eventTime, pid, user, db, app, host, msg, detailParam, ctx, hint, qry, PostgresDeadlock.DEFAULT_DEADLOCK_TIMEOUT_MS);
				parsedList = Collections.singletonList(single);
			}
			else
			{
				parsedList = PostgresDeadlock.parseText(logText, eventTime);
			}

			int index = StringUtil.parseInt(req.getParameter("index"), 0);
			if (index < 0 || index >= parsedList.size())
				index = 0;

			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");

			List<Map<String, Object>> list = new ArrayList<>(parsedList.size());
			for (int i = 0; i < parsedList.size(); i++)
			{
				PostgresDeadlock dx = parsedList.get(i);
				PgProcess vx = dx.getVictim();
				Map<String, Object> e = new LinkedHashMap<>();
				e.put("index",        i);
				e.put("eventTime",    dx.eventTime == null ? null : sdf.format(dx.eventTime));
				e.put("dbName",       dx.getVictimDbName());
				e.put("victimPid",    vx == null ? null : vx.pid);
				e.put("processCount", dx.getPids().size());
				e.put("objects",      dx.getObjects());
				list.add(e);
			}

			PostgresDeadlock d = parsedList.get(index);
			PgProcess v = d.getVictim();

			out.put("eventTime",            d.eventTime == null ? null : sdf.format(d.eventTime));
			out.put("deadlockCount",        parsedList.size());
			out.put("index",                index);
			out.put("list",                 list);
			out.put("deadlockTimeoutMs",    d.deadlockTimeoutMs);
			out.put("hasMeasuredWaitTimes", d.hasMeasuredWaitTimes());

			Map<String, Object> cols = new LinkedHashMap<>();
			cols.put("EventTime",       d.eventTime == null ? null : sdf.format(d.eventTime));
			cols.put("DeadlockId",      d.getDeadlockId());
			cols.put("DbName",          d.getVictimDbName());
			cols.put("ProcessCount",    d.getPids().size());
			cols.put("VictimPid",       v == null ? null : v.pid);
			cols.put("VictimUser",      v == null ? null : v.userName);
			cols.put("VictimHost",      v == null ? null : v.host);
			cols.put("VictimApp",       v == null ? null : v.appName);
			cols.put("VictimFunction",  v == null ? null : v.getProcNameAndLine());
			cols.put("VictimStatement", v == null ? null : v.getStatement());
			cols.put("OtherPids",       d.getOtherPids());
			cols.put("OtherStatements", d.getOtherStatements());
			cols.put("Objects",         d.getObjects());
			cols.put("LockModes",       d.getLockModes());
			cols.put("TargetTypes",     d.getLockTargetTypes());
			cols.put("MaxWaitTimeMs",   (d.hasMeasuredWaitTimes() ? "" : "~") + d.getMaxWaitTimeMs());
			cols.put("ShapeKey",        d.getShapeKey());
			out.put("columns", cols);
			out.put("logText", d.toLogText());

			List<Map<String, Object>> processes = new ArrayList<>(d.processes.size());
			for (PgProcess p : d.processes)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("pid",                p.pid);
				m.put("victim",             p.victim);
				m.put("userName",           p.userName);
				m.put("dbName",             p.dbName);
				m.put("appName",            p.appName);
				m.put("host",               p.host);
				m.put("lockMode",           p.lockMode);
				m.put("waitTarget",         p.waitTarget);
				m.put("targetType",         p.targetType);
				m.put("resolvedObject",     p.resolvedObject);
				m.put("inferredTable",      p.inferredTable);
				m.put("displayTarget",      p.getDisplayTarget(false));
				m.put("displayTargetShort", p.getDisplayTarget(true));
				m.put("holdsText",          d.describeHeldLocks(p.pid, false));
				m.put("holdsTextShort",     d.describeHeldLocks(p.pid, true));
				m.put("blockedByPid",       p.blockedByPid);
				m.put("waitTimeMs",         p.waitTimeMs);
				m.put("waitTimeEstimated",  p.waitTimeEstimated);
				m.put("procName",           p.procName);
				m.put("procLine",           p.procLine);
				m.put("statement",          p.getStatement());
				m.put("clientQuery",        p.clientQuery);
				m.put("waitResourceSql",    d.getWaitResourceSql(p));
				processes.add(m);
			}
			out.put("processes", processes);
		}
		catch (Exception ex)
		{
			_logger.info("Could not parse PostgreSQL deadlock text: " + ex);
			out.clear();
			out.put("error", "Could not parse PostgreSQL deadlock report: " + ex.getMessage());
		}

		resp.setContentType("application/json; charset=UTF-8");
		resp.setCharacterEncoding("UTF-8");
		PrintWriter writer = resp.getWriter();
		new ObjectMapper().writeValue(writer, out);
		writer.flush();
	}

	private static String firstNonBlank(String a, String b)
	{
		return StringUtil.hasValue(a) ? a : (StringUtil.hasValue(b) ? b : null);
	}

	private static Timestamp parseTimestamp(String str)
	{
		if (StringUtil.isNullOrBlank(str))
			return null;
		String s = str.trim().replaceFirst("\\s+[A-Z]{2,5}$", "").replace('T', ' ');
		try { return Timestamp.valueOf(s); }
		catch (IllegalArgumentException ex) { return null; }
	}
}

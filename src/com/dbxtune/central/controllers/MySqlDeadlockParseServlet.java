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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.mysql.MySqlDeadlock;
import com.dbxtune.cm.mysql.MySqlDeadlock.MyProcess;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * <pre>POST /api/mysql/deadlock-parse</pre>
 * Parses MySQL / MariaDB InnoDB deadlock text and returns JSON consumed by <code>dbxDeadlockMySql.js</code>.
 */
public class MySqlDeadlockParseServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		req.setCharacterEncoding("UTF-8");
		String logText      = firstNonBlank(req.getParameter("log"), req.getParameter("xml"), req.getParameter("text"));
		String eventTimeStr = req.getParameter("eventTime");

		if (StringUtil.isNullOrBlank(logText))
		{
			resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Parameter 'log' is required.");
			return;
		}

		Timestamp eventTime = parseTimestamp(eventTimeStr);
		Map<String, Object> out = new LinkedHashMap<>();

		try
		{
			List<MySqlDeadlock> parsedList = MySqlDeadlock.parseText(logText, eventTime);

			int index = StringUtil.parseInt(req.getParameter("index"), 0);
			if (index < 0 || index >= parsedList.size())
				index = 0;

			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
			List<Map<String, Object>> list = new ArrayList<>(parsedList.size());
			for (int i = 0; i < parsedList.size(); i++)
			{
				MySqlDeadlock dx = parsedList.get(i);
				MyProcess vx = dx.getVictim();
				Map<String, Object> e = new LinkedHashMap<>();
				e.put("index",          i);
				e.put("eventTime",      dx.eventTime == null ? null : sdf.format(dx.eventTime));
				e.put("dbName",         dx.getVictimDbName());
				e.put("victimThreadId", vx == null ? null : vx.threadId);
				e.put("processCount",   dx.processes.size());
				e.put("objects",        dx.getObjects());
				list.add(e);
			}

			MySqlDeadlock d = parsedList.get(index);
			MyProcess v = d.getVictim();

			out.put("eventTime",     d.eventTime == null ? null : sdf.format(d.eventTime));
			out.put("deadlockCount", parsedList.size());
			out.put("index",         index);
			out.put("list",          list);

			Map<String, Object> cols = new LinkedHashMap<>();
			cols.put("EventTime",       d.eventTime == null ? null : sdf.format(d.eventTime));
			cols.put("DeadlockId",      d.getDeadlockId());
			cols.put("Schema",          d.getVictimDbName());
			cols.put("ProcessCount",    d.processes.size());
			cols.put("VictimThreadId",  v == null ? null : v.threadId);
			cols.put("VictimTrxId",     v == null ? null : v.trxId);
			cols.put("VictimUser",      v == null ? null : v.userName);
			cols.put("VictimHost",      v == null ? null : v.host);
			cols.put("VictimStatement", v == null ? null : v.statement);
			cols.put("OtherThreadIds",  d.getOtherThreadIds());
			cols.put("OtherStatements", d.getOtherStatements());
			cols.put("Tables",          d.getObjects());
			cols.put("Indexes",         d.getIndexes());
			cols.put("LockModes",       d.getLockModes());
			cols.put("MaxActiveSec",    d.getMaxActiveSec());
			cols.put("ShapeKey",        d.getShapeKey());
			out.put("columns", cols);
			out.put("logText", d.toLogText());

			List<Map<String, Object>> processes = new ArrayList<>(d.processes.size());
			for (MyProcess p : d.processes)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("txNum",              p.txNum);
				m.put("trxId",              p.trxId);
				m.put("threadId",           p.threadId);
				m.put("victim",             p.victim);
				m.put("activeSec",          p.activeSec);
				m.put("waitSec",            p.waitSec);
				m.put("userName",           p.userName);
				m.put("host",               p.host);
				m.put("dbName",             p.getDbName());
				m.put("lockMode",           p.getWaitLockMode());
				m.put("displayTarget",      p.getDisplayTarget(false));
				m.put("displayTargetShort", p.getDisplayTarget(true));
				m.put("holdsText",          d.describeHeldLocks(p, false));
				m.put("holdsTextShort",     d.describeHeldLocks(p, true));
				m.put("blockedByTxNum",     p.blockedByTxNum);
				m.put("blockedByThreadId",  p.blockedByThreadId);
				m.put("statement",          p.statement);
				m.put("decodedKeyHint",     p.waitLock == null ? null : p.waitLock.decodedKeyHint);
				m.put("waitResourceSql",    d.getWaitResourceSql(p));
				processes.add(m);
			}
			out.put("processes", processes);
		}
		catch (Exception ex)
		{
			_logger.info("Could not parse MySQL/MariaDB InnoDB deadlock text: " + ex);
			out.clear();
			out.put("error", "Could not parse InnoDB deadlock report: " + ex.getMessage());
		}

		resp.setContentType("application/json; charset=UTF-8");
		resp.setCharacterEncoding("UTF-8");
		PrintWriter writer = resp.getWriter();
		new ObjectMapper().writeValue(writer, out);
		writer.flush();
	}

	private static String firstNonBlank(String... vals)
	{
		for (String v : vals)
		{
			if (StringUtil.hasValue(v))
				return v;
		}
		return null;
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

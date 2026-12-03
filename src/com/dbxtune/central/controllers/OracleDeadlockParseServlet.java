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

import com.dbxtune.cm.oracle.OracleDeadlock;
import com.dbxtune.cm.oracle.OracleDeadlock.OraProcess;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * <pre>POST /api/oracle/deadlock-parse</pre>
 * Parses Oracle <code>ORA-00060</code> trace text and returns JSON consumed by <code>dbxDeadlockOracle.js</code>.
 */
public class OracleDeadlockParseServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		req.setCharacterEncoding("UTF-8");
		String traceText    = firstNonBlank(req.getParameter("log"), req.getParameter("xml"), req.getParameter("trace"));
		String eventTimeStr = req.getParameter("eventTime");

		if (StringUtil.isNullOrBlank(traceText))
		{
			resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Parameter 'log' is required.");
			return;
		}

		Timestamp eventTime = parseTimestamp(eventTimeStr);
		Map<String, Object> out = new LinkedHashMap<>();

		try
		{
			List<OracleDeadlock> parsedList = OracleDeadlock.parseText(traceText, eventTime);

			int index = StringUtil.parseInt(req.getParameter("index"), 0);
			if (index < 0 || index >= parsedList.size())
				index = 0;

			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
			List<Map<String, Object>> list = new ArrayList<>(parsedList.size());
			for (int i = 0; i < parsedList.size(); i++)
			{
				OracleDeadlock dx = parsedList.get(i);
				OraProcess vx = dx.getVictim();
				Map<String, Object> e = new LinkedHashMap<>();
				e.put("index",        i);
				e.put("eventTime",    dx.eventTime == null ? null : sdf.format(dx.eventTime));
				e.put("pdbName",      dx.pdbName);
				e.put("victimSid",    vx == null ? null : vx.sid);
				e.put("processCount", dx.processes.size());
				e.put("objects",      dx.getObjects());
				list.add(e);
			}

			OracleDeadlock d = parsedList.get(index);
			OraProcess v = d.getVictim();

			out.put("eventTime",            d.eventTime == null ? null : sdf.format(d.eventTime));
			out.put("pdbName",              d.pdbName);
			out.put("deadlockCount",        parsedList.size());
			out.put("index",                index);
			out.put("list",                 list);
			out.put("hasMeasuredWaitTimes", d.hasMeasuredWaitTimes());

			Map<String, Object> cols = new LinkedHashMap<>();
			cols.put("EventTime",       d.eventTime == null ? null : sdf.format(d.eventTime));
			cols.put("DeadlockId",      d.getDeadlockId());
			cols.put("PdbName",         d.pdbName);
			cols.put("DeadlockType",    d.deadlockType);
			cols.put("ProcessCount",    d.processes.size());
			cols.put("VictimSid",       v == null ? null : v.sid);
			cols.put("VictimUser",      v == null ? null : v.userName);
			cols.put("VictimMachine",   v == null ? null : v.machine);
			cols.put("VictimProgram",   v == null ? null : (StringUtil.hasValue(v.appName) ? v.appName : v.program));
			cols.put("VictimSqlId",     v == null ? null : v.sqlId);
			cols.put("VictimStatement", v == null ? null : v.statement);
			cols.put("OtherSids",       d.getOtherSids());
			cols.put("OtherStatements", d.getOtherStatements());
			cols.put("Objects",         d.getObjects());
			cols.put("LockModes",       d.getLockModes());
			cols.put("ShapeKey",        d.getShapeKey());
			out.put("columns", cols);
			out.put("logText", d.toTraceText());

			List<Map<String, Object>> processes = new ArrayList<>(d.processes.size());
			for (OraProcess p : d.processes)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("sid",                p.sid);
				m.put("serial",             p.serial);
				m.put("oraPid",             p.oraPid);
				m.put("victim",             p.victim);
				m.put("userName",           p.userName);
				m.put("machine",            p.machine);
				m.put("program",            StringUtil.hasValue(p.appName) ? p.appName : p.program);
				m.put("sqlId",              p.sqlId);
				m.put("waitResource",       p.waitResource);
				m.put("lockMode",           p.waitMode);
				m.put("rowid",              p.rowid);
				m.put("dictObjn",           p.dictObjn);
				m.put("noRowWait",          p.noRowWait);
				m.put("displayTarget",      p.getDisplayTarget(false));
				m.put("displayTargetShort", p.getDisplayTarget(true));
				m.put("holdsText",          d.describeHeldLocks(p.sid, false));
				m.put("holdsTextShort",     d.describeHeldLocks(p.sid, true));
				m.put("blockedBySid",       p.blockedBySid);
				m.put("waitTimeMs",         p.waitTimeMs);
				m.put("waitTimeEstimated",  p.waitTimeEstimated);
				m.put("statement",          p.statement);
				m.put("waitResourceSql",    d.getWaitResourceSql(p));
				processes.add(m);
			}
			out.put("processes", processes);
		}
		catch (Exception ex)
		{
			_logger.info("Could not parse Oracle ORA-00060 trace text: " + ex);
			out.clear();
			out.put("error", "Could not parse Oracle ORA-00060 trace dump: " + ex.getMessage());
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

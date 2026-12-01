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

import com.dbxtune.cm.ase.AseDeadlock;
import com.dbxtune.cm.ase.AseDeadlock.AseProcess;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * <pre>POST /api/ase/deadlock-parse</pre>
 * Parses SAP ASE deadlock text (<code>log</code>, <code>xml</code>, or <code>rowsJson</code>) and returns JSON for <code>dbxDeadlockAse.js</code>.
 */
public class AseDeadlockParseServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		req.setCharacterEncoding("UTF-8");
		String logText      = firstNonBlank(req.getParameter("log"), req.getParameter("xml"), req.getParameter("rowsJson"));
		String eventTimeStr = req.getParameter("eventTime");

		if (StringUtil.isNullOrBlank(logText))
		{
			resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Parameter 'log' (or 'rowsJson') is required.");
			return;
		}

		Timestamp eventTime = parseTimestamp(eventTimeStr);
		Map<String, Object> out = new LinkedHashMap<>();

		try
		{
			List<AseDeadlock> parsedList = AseDeadlock.parseText(logText, eventTime);

			int index = StringUtil.parseInt(req.getParameter("index"), 0);
			if (index < 0 || index >= parsedList.size())
				index = 0;

			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
			List<Map<String, Object>> list = new ArrayList<>(parsedList.size());
			for (int i = 0; i < parsedList.size(); i++)
			{
				AseDeadlock dx = parsedList.get(i);
				AseProcess vx = dx.getVictim();
				Map<String, Object> e = new LinkedHashMap<>();
				e.put("index",        i);
				e.put("deadlockId",   dx.deadlockId);
				e.put("eventTime",    dx.eventTime == null ? null : sdf.format(dx.eventTime));
				e.put("dbName",       dx.getVictimDbName());
				e.put("victimSpid",   vx == null ? null : vx.spid);
				e.put("processCount", dx.getSpids().size());
				e.put("objects",      dx.getObjects());
				list.add(e);
			}

			AseDeadlock d = parsedList.get(index);
			AseProcess v = d.getVictim();

			out.put("eventTime",            d.eventTime == null ? null : sdf.format(d.eventTime));
			out.put("deadlockId",           d.deadlockId);
			out.put("deadlockCount",        parsedList.size());
			out.put("index",                index);
			out.put("list",                 list);
			out.put("hasMeasuredWaitTimes", d.hasMeasuredWaitTimes());

			Map<String, Object> cols = new LinkedHashMap<>();
			cols.put("EventTime",       d.eventTime == null ? null : sdf.format(d.eventTime));
			cols.put("DeadlockID",      d.deadlockId > 0 ? d.deadlockId : null);
			cols.put("DeadlockKey",     d.getDeadlockIdStr());
			cols.put("DbName",          d.getVictimDbName());
			cols.put("ProcessCount",    d.getSpids().size());
			cols.put("VictimSpid",      v == null ? null : v.spid);
			cols.put("VictimKpid",      v == null || v.kpid == 0 ? null : v.kpid);
			cols.put("VictimUser",      v == null ? null : v.userName);
			cols.put("VictimHost",      v == null ? null : v.hostName);
			cols.put("VictimApp",       v == null ? null : v.appName);
			cols.put("VictimProcedure", v == null ? null : v.getProcNameAndLine());
			cols.put("VictimStatement", v == null ? null : v.getStatement());
			cols.put("OtherSpids",      d.getOtherSpids());
			cols.put("OtherProcedures", d.getOtherProcs());
			cols.put("OtherStatements", d.getOtherStatements());
			cols.put("Objects",         d.getObjects());
			cols.put("LockTypes",       d.getLockTypes());
			cols.put("MaxWaitTimeMs",   (d.hasMeasuredWaitTimes() ? "" : "~") + d.getMaxWaitTimeMs());
			cols.put("ShapeKey",        d.getShapeKey());
			out.put("columns", cols);
			out.put("logText", StringUtil.hasValue(d.rawReportText) ? d.rawReportText : d.toReportText());

			List<Map<String, Object>> processes = new ArrayList<>(d.processes.size());
			for (AseProcess p : d.processes)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("spid",               p.spid);
				m.put("kpid",               p.kpid);
				m.put("familyId",           p.familyId);
				m.put("label",              p.getLabel());
				m.put("victim",             p.victim);
				m.put("userName",           p.userName);
				m.put("dbName",             p.waitDbName);
				m.put("appName",            p.appName);
				m.put("hostName",           p.hostName);
				m.put("tranName",           p.tranName);
				m.put("command",            p.command);
				m.put("lockMode",           p.waitLockType);
				m.put("displayTarget",      p.getDisplayTarget(false));
				m.put("displayTargetShort", p.getDisplayTarget(true));
				m.put("holdsText",          d.describeHeldLocks(p.spid, false));
				m.put("holdsTextShort",     d.describeHeldLocks(p.spid, true));
				m.put("blockedBySpid",      p.blockedBySpid);
				m.put("waitTimeMs",         p.waitTimeMs);
				m.put("waitTimeEstimated",  p.waitTimeEstimated);
				m.put("procName",           p.procName);
				m.put("lineNumber",         p.lineNumber);
				m.put("statement",          p.getStatement());
				m.put("waitResourceSql",    d.getWaitResourceSql(p));
				processes.add(m);
			}
			out.put("processes", processes);
		}
		catch (Exception ex)
		{
			_logger.info("Could not parse SAP ASE deadlock text: " + ex);
			out.clear();
			out.put("error", "Could not parse SAP ASE deadlock report: " + ex.getMessage());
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
		String s = str.trim().replace('/', '-').replaceFirst("\\s+[A-Z]{2,5}$", "").replace('T', ' ');
		try { return Timestamp.valueOf(s); }
		catch (IllegalArgumentException ex) { return null; }
	}
}

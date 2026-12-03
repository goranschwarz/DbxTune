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

import com.dbxtune.cm.db2.Db2Deadlock;
import com.dbxtune.cm.db2.Db2Deadlock.Db2Participant;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * <pre>POST /api/db2/deadlock-parse</pre>
 * Parses IBM Db2 deadlock XML or <code>db2evmonfmt</code> text and returns JSON consumed by <code>dbxDeadlockDb2.js</code>.
 */
public class Db2DeadlockParseServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		req.setCharacterEncoding("UTF-8");
		String reportText   = firstNonBlank(req.getParameter("log"), req.getParameter("xml"), req.getParameter("text"));
		String eventTimeStr = req.getParameter("eventTime");

		if (StringUtil.isNullOrBlank(reportText))
		{
			resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Parameter 'log' (or 'xml') is required.");
			return;
		}

		Timestamp eventTime = parseTimestamp(eventTimeStr);
		Map<String, Object> out = new LinkedHashMap<>();

		try
		{
			List<Db2Deadlock> parsedList = Db2Deadlock.parseText(reportText, eventTime);

			int index = StringUtil.parseInt(req.getParameter("index"), 0);
			if (index < 0 || index >= parsedList.size())
				index = 0;

			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
			List<Map<String, Object>> list = new ArrayList<>(parsedList.size());
			for (int i = 0; i < parsedList.size(); i++)
			{
				Db2Deadlock dx = parsedList.get(i);
				Db2Participant vx = dx.getVictim();
				Map<String, Object> e = new LinkedHashMap<>();
				e.put("index",            i);
				e.put("eventId",          dx.eventId);
				e.put("eventTime",        dx.eventTime == null ? null : sdf.format(dx.eventTime));
				e.put("victimApplHandle", vx == null ? null : vx.applHandle);
				e.put("processCount",     dx.processes.size());
				e.put("objects",          dx.getObjects());
				list.add(e);
			}

			Db2Deadlock d = parsedList.get(index);
			Db2Participant v = d.getVictim();

			out.put("eventTime",            d.eventTime == null ? null : sdf.format(d.eventTime));
			out.put("eventId",              d.eventId);
			out.put("deadlockCount",        parsedList.size());
			out.put("index",                index);
			out.put("list",                 list);
			out.put("hasMeasuredWaitTimes", d.hasMeasuredWaitTimes());

			Map<String, Object> cols = new LinkedHashMap<>();
			cols.put("EventTime",        d.eventTime == null ? null : sdf.format(d.eventTime));
			cols.put("DeadlockId",       d.getDeadlockId());
			cols.put("Member",           d.member);
			cols.put("ProcessCount",     d.processes.size());
			cols.put("VictimApplHandle", v == null ? null : v.applHandle);
			cols.put("VictimAuthId",     v == null ? null : v.authId);
			cols.put("VictimApplName",   v == null ? null : v.applName);
			cols.put("VictimHost",       v == null ? null : v.clientHost);
			cols.put("VictimStatement",  v == null ? null : v.statement);
			cols.put("OtherHandles",     d.getOtherHandles());
			cols.put("OtherStatements",  d.getOtherStatements());
			cols.put("Tables",           d.getObjects());
			cols.put("LockModes",        d.getLockModes());
			cols.put("MaxWaitTimeMs",    (d.hasMeasuredWaitTimes() ? "" : "~") + d.getMaxWaitTimeMs());
			cols.put("ShapeKey",         d.getShapeKey());
			out.put("columns", cols);
			out.put("logText", d.toReportText());

			List<Map<String, Object>> processes = new ArrayList<>(d.processes.size());
			for (Db2Participant p : d.processes)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("participantNo",          p.participantNo);
				m.put("applHandle",             p.applHandle);
				m.put("applId",                 p.applId);
				m.put("applName",               p.applName);
				m.put("authId",                 p.authId);
				m.put("clientHost",             p.clientHost);
				m.put("victim",                 p.victim);
				m.put("lockMode",               p.lockModeRequested);
				m.put("lockObjectType",         p.lockObjectType);
				m.put("displayTarget",          p.getDisplayTarget(false));
				m.put("displayTargetShort",     p.getDisplayTarget(true));
				m.put("holdsText",              d.describeHeldLocks(p.participantNo, false));
				m.put("holdsTextShort",         d.describeHeldLocks(p.participantNo, true));
				m.put("blockedByParticipantNo", p.blockedByParticipantNo);
				m.put("blockedByApplHandle",    p.blockedByApplHandle);
				m.put("waitTimeMs",             p.waitTimeMs);
				m.put("waitTimeEstimated",      p.waitTimeEstimated);
				m.put("statement",              p.statement);
				m.put("waitResourceSql",        d.getWaitResourceSql(p));
				processes.add(m);
			}
			out.put("processes", processes);
		}
		catch (Exception ex)
		{
			_logger.info("Could not parse IBM Db2 deadlock text: " + ex);
			out.clear();
			out.put("error", "Could not parse IBM Db2 deadlock report: " + ex.getMessage());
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

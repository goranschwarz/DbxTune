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
package com.dbxtune.mgt.controllers;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.text.StringEscapeUtils;

import com.dbxtune.utils.StringUtil;

/**
 * The GUI's local web server only: hands a plan from the GUI (a click in a table) to a browser plan viewer.
 * <p>
 * The GUI puts the plan here ({@link #put}) and opens <code>/showplan/open?id=...</code>: a small page that POSTs the plan
 * to <code>/showplan/&lt;vendor&gt;</code> (the viewers take a POSTed <code>plan</code>, <code>sql</code>, <code>srv</code>,
 * <code>dbname</code>). Plans are kept in memory: 1 hour, at most 50.
 */
public class LocalPlanHandoffServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;

	private static final long KEEP_MS   = 60 * 60 * 1000L;
	private static final int  MAX_PLANS = 50;

	private static class Plan
	{
		final String vendor, plan, sql, srv, dbname;
		final long   created = System.currentTimeMillis();
		Plan(String vendor, String plan, String sql, String srv, String dbname) { this.vendor = vendor; this.plan = plan; this.sql = sql; this.srv = srv; this.dbname = dbname; }
	}

	/** id -> plan, oldest first */
	private static final Map<String, Plan> _plans = new LinkedHashMap<>();

	/**
	 * Keep a plan for the browser
	 * @param vendor  the viewer: sqlserver, ase, oracle, mysql, db2 or postgres
	 * @return the id for <code>/showplan/open?id=</code>
	 */
	public static synchronized String put(String vendor, String plan, String sql, String srv, String dbname)
	{
		long now = System.currentTimeMillis();
		for (Iterator<Plan> it = _plans.values().iterator(); it.hasNext(); )
		{
			if (now - it.next().created > KEEP_MS || _plans.size() >= MAX_PLANS)
				it.remove();
		}
		String id = UUID.randomUUID().toString();
		_plans.put(id, new Plan(vendor, plan, sql, srv, dbname));
		return id;
	}

	private static synchronized Plan get(String id)
	{
		Plan p = id == null ? null : _plans.get(id);
		return p == null || System.currentTimeMillis() - p.created > KEEP_MS ? null : p;
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		resp.setContentType("text/html; charset=UTF-8");
		resp.setCharacterEncoding("UTF-8");
		resp.setHeader("Cache-Control", "no-store");
		PrintWriter out = resp.getWriter();

		Plan p = get(req.getParameter("id"));
		if (p == null)
		{
			resp.setStatus(HttpServletResponse.SC_NOT_FOUND);
			out.println("<!DOCTYPE html><html><head><title>Plan not found</title></head><body style='font-family:sans-serif'>");
			out.println("<h3>The plan is no longer here</h3>");
			out.println("<p>Plans clicked in the GUI are kept for one hour (the 50 latest), and not after a restart. Click the plan in the GUI again.</p>");
			out.println("</body></html>");
			return;
		}

		out.println("<!DOCTYPE html><html><head><title>Opening the plan...</title></head><body style='font-family:sans-serif'>");
		out.println("<form id='f' method='post' action='/showplan/" + StringEscapeUtils.escapeHtml4(p.vendor) + "'>");
		hidden(out, "plan"  , p.plan);
		hidden(out, "sql"   , p.sql);
		hidden(out, "srv"   , p.srv);
		hidden(out, "dbname", p.dbname);
		out.println("<noscript><button type='submit'>Open the plan</button></noscript>");
		out.println("</form>");
		out.println("<p>Opening the plan...</p>");
		out.println("<script>document.getElementById('f').submit();</script>");
		out.println("</body></html>");
	}

	private static void hidden(PrintWriter out, String name, String value)
	{
		if (StringUtil.hasValue(value))
			out.println("<input type='hidden' name='" + name + "' value=\"" + StringEscapeUtils.escapeHtml4(value) + "\">");
	}
}

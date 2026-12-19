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
 * The GUI's local web server only: hands a plan or a deadlock from the GUI (a click in a table) to a browser viewer.
 * <p>
 * The GUI puts it here ({@link #put}) and opens <code>/showplan/open?id=...</code>: a small page that POSTs the fields
 * to the viewer: <code>/showplan/&lt;vendor&gt;</code> (takes <code>plan</code>, <code>sql</code>, <code>srv</code>,
 * <code>dbname</code>) or <code>/deadlock/&lt;vendor&gt;</code> (takes <code>xml</code>). Kept in memory: 1 hour, at most 50.
 */
public class LocalPlanHandoffServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;

	private static final long KEEP_MS   = 60 * 60 * 1000L;
	private static final int  MAX_PLANS = 50;

	private static class Entry
	{
		final String              viewer; // /showplan/<vendor> or /deadlock/<vendor>
		final Map<String, String> fields;
		final long                created = System.currentTimeMillis();
		Entry(String viewer, Map<String, String> fields) { this.viewer = viewer; this.fields = fields; }
	}

	/** id -> entry, oldest first */
	private static final Map<String, Entry> _entries = new LinkedHashMap<>();

	/**
	 * Keep a plan or deadlock for the browser
	 * @param viewer  the viewer page: <code>/showplan/&lt;vendor&gt;</code> or <code>/deadlock/&lt;vendor&gt;</code>
	 * @param fields  what is POSTed to it (null/blank values are left out)
	 * @return the id for <code>/showplan/open?id=</code>
	 */
	public static synchronized String put(String viewer, Map<String, String> fields)
	{
		if (viewer == null || ! viewer.matches("/(showplan|deadlock)/[a-z0-9]+"))
			throw new IllegalArgumentException("Not a viewer page: " + viewer);

		long now = System.currentTimeMillis();
		for (Iterator<Entry> it = _entries.values().iterator(); it.hasNext(); )
		{
			if (now - it.next().created > KEEP_MS || _entries.size() >= MAX_PLANS)
				it.remove();
		}
		String id = UUID.randomUUID().toString();
		_entries.put(id, new Entry(viewer, fields));
		return id;
	}

	private static synchronized Entry get(String id)
	{
		Entry e = id == null ? null : _entries.get(id);
		return e == null || System.currentTimeMillis() - e.created > KEEP_MS ? null : e;
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		resp.setContentType("text/html; charset=UTF-8");
		resp.setCharacterEncoding("UTF-8");
		resp.setHeader("Cache-Control", "no-store");
		PrintWriter out = resp.getWriter();

		Entry e = get(req.getParameter("id"));
		if (e == null)
		{
			resp.setStatus(HttpServletResponse.SC_NOT_FOUND);
			out.println("<!DOCTYPE html><html><head><title>Not found</title></head><body style='font-family:sans-serif'>");
			out.println("<h3>The plan (or deadlock) is no longer here</h3>");
			out.println("<p>What you click in the GUI is kept for one hour (the 50 latest), and not after a restart. Click it in the GUI again.</p>");
			out.println("</body></html>");
			return;
		}

		out.println("<!DOCTYPE html><html><head><title>Opening...</title></head><body style='font-family:sans-serif'>");
		out.println("<form id='f' method='post' action='" + StringEscapeUtils.escapeHtml4(e.viewer) + "'>");
		for (Map.Entry<String, String> f : e.fields.entrySet())
			hidden(out, f.getKey(), f.getValue());
		out.println("<noscript><button type='submit'>Open it</button></noscript>");
		out.println("</form>");
		out.println("<p>Opening...</p>");
		out.println("<script>document.getElementById('f').submit();</script>");
		out.println("</body></html>");
	}

	private static void hidden(PrintWriter out, String name, String value)
	{
		if (StringUtil.hasValue(value))
			out.println("<input type='hidden' name='" + StringEscapeUtils.escapeHtml4(name) + "' value=\"" + StringEscapeUtils.escapeHtml4(value) + "\">");
	}
}

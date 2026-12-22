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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.dbxtune.utils.propdoc.PropertyCatalog;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The property dictionary (what each configuration key means), only PUBLIC and ADVANCED entries.
 * <ul>
 *   <li><code>/property-catalog</code>: a page with a searchable table (optional <code>?tool=sqlserver&amp;q=postpone</code>)</li>
 *   <li><code>/api/property-catalog</code>: the same as JSON (optional <code>?tool=sqlserver</code>;
 *       <code>&amp;internal=true</code> also gives the INTERNAL keys, for the config file editor: it shows them with a disclaimer,
 *       and the tool's Counter Models as rows of kind CM)</li>
 * </ul>
 */
public class PropertyCatalogServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;

	public static final String PAGE_PATH = "/property-catalog";
	public static final String API_PATH  = "/api/property-catalog";

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		String tool = req.getParameter("tool");
		if (tool != null && tool.trim().isEmpty())
			tool = null;

		ObjectMapper om = new ObjectMapper();
		resp.setCharacterEncoding("UTF-8");
		if (API_PATH.equals(req.getServletPath()))
		{
			resp.setContentType("application/json");
			om.writeValue(resp.getWriter(), rowsFor(tool, "true".equalsIgnoreCase(req.getParameter("internal"))));
			return;
		}

		// The page has all rows (the tool dropdown filters in the browser); the rows as JSON inside a <script>: '</' must not end the script element
		String json = om.writeValueAsString(rowsFor(null, false)).replace("</", "<\\/");

		resp.setContentType("text/html");
		PrintWriter out = resp.getWriter();
		out.println("<!DOCTYPE html>");
		out.println("<html lang='en'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width, initial-scale=1'>");
		out.println("<title>DbxTune - Property Dictionary</title>");
		out.println("<script src='/scripts/dbxtune/js/dbxTheme.js'></script>");
		out.println("<link rel='stylesheet' href='/scripts/bootstrap/5.3.8/css/bootstrap.min.css'>");
		out.println("<style>");
		out.println("  body { padding: 16px; }");
		out.println("  td.key { font-family: var(--bs-font-monospace); overflow-wrap: anywhere; width: 30%; }");
		out.println("  td.desc { white-space: pre-line; }");
		out.println("  .meta { font-size: .8em; color: var(--bs-secondary-color); }");
		out.println("</style></head><body>");
		out.println("<h4>Property Dictionary <small class='text-body-secondary fs-6'>what the configuration keys mean</small></h4>");
		out.println("<p class='small text-body-secondary mb-2'>A key with <code>&lt;CM_NAME&gt;</code>, <code>&lt;PROVIDER&gt;</code>, ... is a pattern: "
				+ "the part in brackets is a name (a Counter Model, an LLM provider, ...). Only keys with a description are listed.</p>");
		out.println("<div class='d-flex flex-wrap gap-2 mb-2'>");
		out.println("  <input id='q' class='form-control form-control-sm' style='max-width:320px' placeholder='Filter keys / descriptions' autofocus>");
		out.println("  <select id='tool' class='form-select form-select-sm' style='max-width:200px'>");
		out.println("    <option value=''>All tools</option>");
		for (String t : new String[] { "ase", "sqlserver", "postgres", "oracle", "mysql", "db2", "hana", "iq", "rs", "rax", "central" })
			out.println("    <option value='" + t + "'" + (t.equals(tool) ? " selected" : "") + ">" + (t.equals("central") ? "DbxCentral" : t) + "</option>");
		out.println("  </select>");
		out.println("  <label class='small align-self-center'><input type='checkbox' id='adv' checked> Advanced</label>");
		out.println("  <span id='cnt' class='small text-body-secondary align-self-center ms-auto'></span>");
		out.println("</div>");
		out.println("<table class='table table-sm table-hover small'><thead><tr><th>Key</th><th>Description</th></tr></thead><tbody id='rows'></tbody></table>");
		out.println("<script>");
		out.println("var ROWS = " + json + ";");
		out.println("function esc(s) { return String(s == null ? '' : s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/\"/g,'&quot;'); }");
		out.println("function txt(s) { return esc(s).replace(/`([^`]+)`/g, '<code>$1</code>'); }");
		out.println("function render() {");
		out.println("  var q = document.getElementById('q').value.toLowerCase(), tool = document.getElementById('tool').value, adv = document.getElementById('adv').checked;");
		out.println("  var html = [], n = 0;");
		out.println("  ROWS.forEach(function(r) {");
		out.println("    if (tool && r.tools && r.tools.indexOf(tool) < 0 && (tool === 'central' || r.tools.indexOf('collectors') < 0)) return; // 'collectors' = every tool but DbxCentral");
		out.println("    if (!adv && r.level === 'ADVANCED') return;");
		out.println("    if (q && r.key.toLowerCase().indexOf(q) < 0 && (r.desc || '').toLowerCase().indexOf(q) < 0) return;");
		out.println("    n++;");
		out.println("    var meta = [];");
		out.println("    if (r.kind === 'ENV') meta.push('environment variable');");
		out.println("    if (r.kind === 'SYSTEM_PROPERTY') meta.push('JVM property: -D' + esc(r.key) + '=...');");
		out.println("    if (r['default'] !== undefined && !r.sensitive) meta.push('default: <code>' + esc(r['default']) + '</code>');");
		out.println("    if (r.unit) meta.push('unit: ' + esc(r.unit));");
		out.println("    if (r.tools) meta.push('tools: ' + esc(r.tools.join(', ')));");
		out.println("    if (r.since) meta.push('since ' + esc(r.since));");
		out.println("    if (r.deprecated) meta.push('<b>deprecated</b>' + (r.replacedBy ? ', use <code>' + esc(r.replacedBy) + '</code>' : ''));");
		out.println("    if (r.restartRequired) meta.push('read at start');");
		out.println("    if (r.sensitive) meta.push('secret');");
		out.println("    html.push('<tr><td class=\"key\">' + esc(r.key) + (r.level === 'ADVANCED' ? ' <span class=\"badge text-bg-secondary\">advanced</span>' : '') + '</td>'");
		out.println("      + '<td><div class=\"desc\" style=\"white-space:pre-line\">' + txt(r.desc) + '</div><div class=\"meta\">' + meta.join(' &middot; ') + '</div></td></tr>');");
		out.println("  });");
		out.println("  document.getElementById('rows').innerHTML = html.join('');");
		out.println("  document.getElementById('cnt').textContent = n + ' of ' + ROWS.length + ' keys';");
		out.println("}");
		out.println("['q','tool','adv'].forEach(function(id) { document.getElementById(id).addEventListener('input', render); document.getElementById(id).addEventListener('change', render); });");
		out.println("var p = new URLSearchParams(location.search); if (p.get('q')) document.getElementById('q').value = p.get('q');");
		out.println("render();");
		out.println("</script></body></html>");
	}

	/** The visible (PUBLIC, ADVANCED) entries for a tool (null = all), sorted by key; with internal also the INTERNAL ones (never UI_STATE) */
	private static List<Map<String, Object>> rowsFor(String tool, boolean internal)
	{
		List<PropertyCatalog.Entry> entries = new ArrayList<>(PropertyCatalog.getInstance().getAll());
		entries.sort(Comparator.comparing((PropertyCatalog.Entry e) -> e.key.toLowerCase()));
		List<Map<String, Object>> rows = new ArrayList<>();
		for (PropertyCatalog.Entry e : entries)
		{
			if ((e.isVisible() || (internal && "INTERNAL".equals(e.level))) && e.isForTool(tool))
				rows.add(e.toMap());
		}
		// The config file editor (internal) also gets the tool's Counter Models (kind CM): for <CM_NAME> and to check a CM name in a key
		if (internal)
		{
			for (PropertyCatalog.Entry e : PropertyCatalog.getInstance().getCounterModels(tool))
				rows.add(e.toMap());
		}
		return rows;
	}
}

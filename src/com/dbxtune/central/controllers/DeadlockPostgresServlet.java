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

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.text.StringEscapeUtils;

import com.dbxtune.central.controllers.HtmlStatic.PageSection;
import com.dbxtune.utils.HtmlUtils;
import com.dbxtune.utils.StringUtil;

/**
 * PostgreSQL Deadlock Viewer (Tools -> Deadlock -> Postgres):
 * <pre>GET  /deadlock/postgres                           a form to paste (or load/drop) a Postgres deadlock log
 * POST /deadlock/postgres  (log|xml, eventTime)     the same page, filled in and shown (the "view" link in the DSR)</pre>
 * Shows the interactive timeline picture (hover tooltips, step-by-step Play), SQL to look up wait resources,
 * parsed summary columns, and reconstructed log text. Drawing: dbxDeadlockPostgres.js, parsing: {@link PostgresDeadlockParseServlet}.
 */
public class DeadlockPostgresServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		writePage(resp, null, null);
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		req.setCharacterEncoding("UTF-8");
		String text = req.getParameter("log");
		if (StringUtil.isNullOrBlank(text))
			text = req.getParameter("xml"); // sent by dsrOpenLink() for data-kind='deadlock'
		writePage(resp, text, req.getParameter("eventTime"));
	}

	private static void writePage(HttpServletResponse resp, String logText, String eventTime)
	throws IOException
	{
		String[][] howTo = {
			{ "1. From <code>jsonlog</code> via SQL (PostgreSQL 15+)"
			, "When <code>log_destination</code> includes <code>jsonlog</code>. Copy the returned JSON lines (including any nearby <code>log_lock_waits</code> lines) and paste them below."
			, "-- Deadlock (40P01) and lock-wait entries from the current JSON log file\n"
			  + "WITH entries AS (\n"
			  + "    SELECT v::json AS j\n"
			  + "    FROM regexp_split_to_table(trim(pg_read_file(pg_current_logfile('jsonlog')), E'\\n'), '[\\n\\r]+') AS v\n"
			  + "    WHERE length(trim(v)) > 0\n"
			  + ")\n"
			  + "SELECT j::text AS log_json\n"
			  + "FROM entries\n"
			  + "WHERE j->>'state_code' = '40P01'\n"
			  + "   OR (j->>'error_severity' = 'LOG' AND (j->>'message') LIKE 'process % after % ms%')\n"
			  + "ORDER BY (j->>'timestamp')::timestamptz DESC\n"
			  + "LIMIT 50;"
			},
			{ "2. From the standard text log (<code>stderr</code>) via SQL (PostgreSQL 10+)"
			, "Reads the last 1 MB of the current text server log. Copy from <code>ERROR:  deadlock detected</code> down through <code>DETAIL:</code>, <code>CONTEXT:</code>, and <code>STATEMENT:</code>."
			, "-- Read the tail (last 1 MB) of the current stderr log file\n"
			  + "WITH f AS (\n"
			  + "    SELECT pg_current_logfile('stderr') AS name\n"
			  + "), s AS (\n"
			  + "    SELECT f.name, (pg_stat_file(f.name)).size AS sz FROM f WHERE f.name IS NOT NULL\n"
			  + ")\n"
			  + "SELECT pg_read_file(name, greatest(0, sz - 1048576), 1048576) AS log_tail\n"
			  + "FROM s;"
			},
			{ "3. From <code>csvlog</code> via <code>file_fdw</code> (as PostgresTune's <code>CmErrorLog</code> does)"
			, "If you have <code>pg_srv_errorlog</code> (or another <code>file_fdw</code> foreign table over your CSV log), export matching rows as CSV or copy the <code>detail</code> column."
			, "SELECT log_time, process_id, user_name, database_name, application_name,\n"
			  + "       message, detail, context, query\n"
			  + "FROM pg_srv_errorlog\n"
			  + "WHERE sql_state_code = '40P01'\n"
			  + "ORDER BY log_time DESC\n"
			  + "LIMIT 20;"
			},
			{ "4. Check deadlock counts per database (<code>pg_stat_database</code>)"
			, "Shows how many deadlocks have occurred per database since <code>stats_reset</code> (works without server file permissions)."
			, "SELECT datid, datname, deadlocks, stats_reset\n"
			  + "FROM pg_stat_database\n"
			  + "WHERE deadlocks > 0\n"
			  + "ORDER BY deadlocks DESC;"
			},
			{ "5. Recommended PostgreSQL logging settings for deadlock analysis"
			, "PostgreSQL logs <code>40P01</code> deadlocks by default (as long as <code>log_error_verbosity</code> is at least <code>default</code>). "
			  + "Enabling <code>log_lock_waits = on</code> also logs exact wait times for the surviving session(s)."
			, "ALTER SYSTEM SET log_lock_waits     = 'on';      -- logs lock waits > deadlock_timeout (exact wait ms)\n"
			  + "ALTER SYSTEM SET deadlock_timeout   = '1s';      -- default 1s\n"
			  + "ALTER SYSTEM SET log_error_verbosity = 'default'; -- 'terse' hides DETAIL!\n"
			  + "SELECT pg_reload_conf();"
			}
		};

		StringBuilder howToHtml = new StringBuilder();
		for (String[] h : howTo)
		{
			howToHtml.append("    <div class='mt-3'><b>").append(h[0]).append("</b> \n")
				.append("      <div class='text-muted' style='font-size:0.9em;'>").append(h[1]).append("</div> \n")
				.append("      <pre class='language-sql' style='margin:4px 0 0;font-size:0.8em;'><code class='language-sql'>")
				.append(StringEscapeUtils.escapeHtml4(h[2])).append("</code></pre></div> \n");
		}

		resp.setContentType("text/html; charset=UTF-8");
		resp.setCharacterEncoding("UTF-8");
		PrintWriter out = resp.getWriter();
		out.print(""
			+ "<!DOCTYPE html> \n"
			+ "<html lang='en'> \n"
			+ "<head> \n"
			+ "    <meta charset='UTF-8'> \n"
			+ "    <meta name='viewport' content='width=device-width, initial-scale=1'> \n"
			+ "    <title>DbxTune - Postgres Deadlock Viewer</title> \n"
			+ HtmlStatic.getUserDefinedContentHead()
			+ HtmlUtils.createCssLinkTag("/scripts/prism/prism-1.30.0.css")
			+ HtmlUtils.createJsScriptTag("/scripts/prism/prism-1.30.0.js")
			+ HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxDeadlockPostgres.js")
			+ HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxDeadlockExamples.js")
			+ "</head> \n"
			+ "<body> \n"
			+ HtmlStatic.getHtmlNavbar(PageSection.Tools, "", true)
			+ "<div class='container-fluid px-4 py-3' style='max-width:1100px;'> \n"
			+ "  <h2>Postgres Deadlock Viewer</h2> \n"
			+ "  <p class='text-muted'>Paste a PostgreSQL deadlock log entry (SQLSTATE <code>40P01</code>) and press Show: "
			+ "     a standard multi-line server log block (<code>ERROR: deadlock detected</code> + <code>DETAIL: Process ...</code>), "
			+ "     GCP Cloud SQL / AWS RDS log lines, <code>jsonlog</code> lines, <code>csvlog</code> rows, or bare <code>DETAIL</code> text. "
			+ "     Include nearby <code>LOG: process ... acquired ... after X ms</code> lines (from <code>log_lock_waits = on</code>) for exact wait durations.</p> \n"
			+ "  <details id='dl-howto' class='card shadow-sm mb-3'><summary class='card-header' style='cursor:pointer;'><b>How to get a deadlock report</b> (from any PostgreSQL server)</summary> \n"
			+ "  <div class='card-body' style='font-size:0.95em;'> \n"
			+ "    PostgreSQL writes deadlock details to the server log (there is no in-memory deadlock ring buffer). "
			+ "    If multiple deadlocks are pasted at once, a dropdown lets you switch between them. \n"
			+ howToHtml
			+ "  </div></details> \n"
			+ "  <div class='card shadow-sm mb-3'><div class='card-body'> \n"
			+ "    <div class='mb-2'> \n"
			+ "      <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('dl-file').click();\">&#128194; Load from File</button> \n"
			+ "      <span id='dl-examples'></span> \n"
			+ "      <input type='file' id='dl-file' accept='.log,.txt,.json,.csv' style='display:none' onchange='pgDlViewerReadFile(this.files[0]); this.value=\"\";'> \n"
			+ "      <span style='font-size:0.8em;color:#888;margin-left:6px;'>or drag &amp; drop a log file onto the text area below</span> \n"
			+ "    </div> \n"
			+ "    <textarea class='form-control mb-2' id='dl-log' rows='10' style='font-family:monospace;font-size:0.85em;' placeholder='Paste the PostgreSQL deadlock log (ERROR: deadlock detected + DETAIL: Process ... waits for ...) here...' \n"
			+ "              ondragover='event.preventDefault(); this.style.borderColor=\"#4a90d9\";' ondragleave='this.style.borderColor=\"\";' \n"
			+ "              ondrop='event.preventDefault(); this.style.borderColor=\"\"; pgDlViewerReadFile(event.dataTransfer.files && event.dataTransfer.files[0]);'></textarea> \n"
			+ "    <input type='hidden' id='dl-eventTime'> \n"
			+ "    <button type='button' class='btn btn-primary' onclick='pgDlViewerShow();'>Show</button> \n"
			+ "  </div></div> \n"
			+ "  <div id='dl-msg' class='mb-2' style='font-size:0.9em;'></div> \n"
			+ "  <div id='dl-pic' class='mb-3' style='overflow:auto;'></div> \n"
			+ "  <div id='dl-details'></div> \n"
			+ "</div> \n"
			+ "<script> \n"
			// Load Example Deadlock: fill the paste area and show it, the same as Load from File
			+ "    DbxDeadlockExamples.mountDropdown('postgres', 'dl-examples', function(ex) { \n"
			+ "        document.getElementById('dl-log').value = ex.text; document.getElementById('dl-eventTime').value = ''; pgDlViewerShow(); \n"
			+ "    }); \n"
			+ "    function pgDlViewerReadFile(file) { \n"
			+ "        if (!file) return; \n"
			+ "        var reader = new FileReader(); \n"
			+ "        reader.onload = function(e) { document.getElementById('dl-log').value = e.target.result; document.getElementById('dl-eventTime').value = ''; pgDlViewerShow(); }; \n"
			+ "        reader.readAsText(file); \n"
			+ "    } \n"
			+ "    $(function() { if (typeof Prism !== 'undefined') $('#dl-howto code.language-sql').each(function() { Prism.highlightElement(this); }); }); \n"
			+ "    function pgDlViewerShow(index) { \n"
			+ "        var txt = document.getElementById('dl-log').value; \n"
			+ "        $('#dl-msg').html(''); $('#dl-details').html(''); \n"
			+ "        if (!txt.trim()) { $('#dl-pic').html('<i>Paste a PostgreSQL deadlock log report first.</i>'); return; } \n"
			+ "        postgresDeadlockRender($('#dl-pic'), txt, document.getElementById('dl-eventTime').value, { isDark: false, index: index || 0, onParsed: function(d) { \n"
			+ "            if (d.error) return; \n"
			+ "            if (d.deadlockCount > 1) { \n"
			+ "                var s = '<label for=\"dl-pick\" class=\"me-2\">The log paste has <b>' + d.deadlockCount + '</b> deadlocks:</label>' \n"
			+ "                      + '<select id=\"dl-pick\" class=\"form-select form-select-sm d-inline-block w-auto\" style=\"max-width:100%;\" onchange=\"pgDlViewerShow(+this.value);\">'; \n"
			+ "                d.list.forEach(function(e) { \n"
			+ "                    var item = '#' + (e.index + 1) + ' - ' + (e.eventTime || '(no time)') \n"
			+ "                        + (e.dbName ? ' - ' + e.dbName : '') + ' - victim pid ' + e.victimPid + ' - ' + e.processCount + ' sessions' \n"
			+ "                        + (e.objects ? ' - ' + (e.objects.length > 80 ? e.objects.substring(0, 80) + '...' : e.objects) : ''); \n"
			+ "                    s += '<option value=\"' + e.index + '\"' + (e.index === d.index ? ' selected' : '') + '>' + escHtml(item) + '</option>'; \n"
			+ "                }); \n"
			+ "                $('#dl-msg').html(s + '</select>'); \n"
			+ "            } \n"
			+ "            var h = '<table class=\"table table-sm table-bordered\" style=\"font-size:0.85em;word-break:break-word;\"><thead class=\"table-light\"><tr><th style=\"white-space:nowrap\">Field</th><th>Value</th></tr></thead><tbody>'; \n"
			+ "            Object.keys(d.columns).forEach(function(c) { \n"
			+ "                var v = d.columns[c]; \n"
			+ "                h += '<tr><td style=\"white-space:nowrap;font-weight:bold;\">' + escHtml(c) + '</td><td>' + (v === null || v === undefined || v === '' ? '<span style=\"color:#aaa\">null</span>' \n"
			+ "                   : '<pre style=\"white-space:pre-wrap;margin:0;font-size:0.9em;\">' + escHtml(String(v)) + '</pre>') + '</td></tr>'; \n"
			+ "            }); \n"
			+ "            h += '</tbody></table>'; \n"
			+ "            var blobUrl = URL.createObjectURL(new Blob([d.logText || ''], { type: 'text/plain' })); \n"
			+ "            h += '<details open><summary><b>Deadlock Log Entry</b> &nbsp;<a download=\"pg_deadlock.log\" href=\"' + blobUrl + '\">Download .log</a></summary>' \n"
			+ "               + '<pre style=\"white-space:pre-wrap;max-height:500px;overflow:auto;font-size:0.8em;background:#f8f9fa;padding:10px;border:1px solid #dee2e6;border-radius:4px;\">' + escHtml(d.logText || '') + '</pre></details>'; \n"
			+ "            $('#dl-details').html(h); \n"
			+ "        }}); \n"
			+ "    } \n"
			+ (logText == null ? "" : ""
			+ "    document.getElementById('dl-log').value       = '" + StringEscapeUtils.escapeEcmaScript(logText) + "'; \n"
			+ "    document.getElementById('dl-eventTime').value = '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(eventTime, "")) + "'; \n"
			+ "    $(function() { pgDlViewerShow(); }); \n")
			+ "</script> \n"
			+ HtmlStatic.getJavaScriptAtEnd(true)
			+ "</body> \n"
			+ "</html> \n");
		out.flush();
	}
}

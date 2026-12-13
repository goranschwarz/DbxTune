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
 * MySQL / MariaDB InnoDB Deadlock Viewer (Tools -> Deadlock -> MySQL):
 * <pre>GET  /deadlock/mysql                         a form to paste (or load/drop) SHOW ENGINE INNODB STATUS or error_log deadlock lines
 * POST /deadlock/mysql  (log|xml, eventTime)   the same page, filled in and shown (the "view" link in the DSR)</pre>
 */
public class DeadlockMySqlServlet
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
			{ "1. From <code>SHOW ENGINE INNODB STATUS</code> (MySQL &amp; MariaDB)"
			, "Requires the <code>PROCESS</code> privilege. You can paste the entire <code>Status</code> output or just the <code>LATEST DETECTED DEADLOCK</code> section."
			, "SHOW ENGINE INNODB STATUS\\G"
			},
			{ "2. From <code>performance_schema.error_log</code> (MySQL 8.0.22+ with <code>innodb_print_all_deadlocks = ON</code>)"
			, "When <code>innodb_print_all_deadlocks = ON</code> and <code>log_error_verbosity = 3</code>, every deadlock is logged as <code>MY-012468</code> + <code>MY-012469</code>."
			, "SELECT LOGGED, ERROR_CODE, DATA\n"
			  + "FROM performance_schema.error_log\n"
			  + "WHERE ERROR_CODE IN ('MY-012468', 'MY-012469')\n"
			  + "ORDER BY LOGGED ASC;"
			},
			{ "3. Check InnoDB deadlock count &amp; enable logging of all deadlocks"
			, "Check <code>lock_deadlocks</code> in <code>information_schema.INNODB_METRICS</code> and optionally log all deadlocks to the error log."
			, "SELECT NAME, COUNT, COMMENT\n"
			  + "FROM information_schema.INNODB_METRICS\n"
			  + "WHERE NAME = 'lock_deadlocks';\n\n"
			  + "-- Optional (MySQL 8.0+): write every InnoDB deadlock to error_log\n"
			  + "SET PERSIST innodb_print_all_deadlocks = ON;\n"
			  + "SET PERSIST log_error_verbosity        = 3;"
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
			+ "    <title>DbxTune - MySQL / MariaDB Deadlock Viewer</title> \n"
			+ HtmlStatic.getUserDefinedContentHead()
			+ HtmlUtils.createCssLinkTag("/scripts/prism/prism-1.30.0.css")
			+ HtmlUtils.createJsScriptTag("/scripts/prism/prism-1.30.0.js")
			+ HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxDeadlockMySql.js")
			+ HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxDeadlockExamples.js")
			+ "</head> \n"
			+ "<body> \n"
			+ HtmlStatic.getHtmlNavbar(PageSection.Tools, "", true)
			+ "<div class='container-fluid px-4 py-3' style='max-width:1100px;'> \n"
			+ "  <h2>MySQL / MariaDB (InnoDB) Deadlock Viewer</h2> \n"
			+ "  <p class='text-muted'>Paste an InnoDB deadlock dump (Error <code>1213</code> / SQLSTATE <code>40001</code>) and press Show: "
			+ "     full <code>SHOW ENGINE INNODB STATUS</code> output, the <code>LATEST DETECTED DEADLOCK</code> section, "
			+ "     or <code>MY-012468</code> / <code>MY-012469</code> error log lines (works for both MySQL and MariaDB).</p> \n"
			+ "  <details id='dl-howto' class='card shadow-sm mb-3'><summary class='card-header' style='cursor:pointer;'><b>How to get a deadlock report</b> (from MySQL or MariaDB)</summary> \n"
			+ "  <div class='card-body' style='font-size:0.95em;'> \n"
			+ "    If multiple deadlocks are pasted from the error log, a dropdown lets you switch between them. \n"
			+ howToHtml
			+ "  </div></details> \n"
			+ "  <div class='card shadow-sm mb-3'><div class='card-body'> \n"
			+ "    <div class='mb-2'> \n"
			+ "      <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('dl-file').click();\">&#128194; Load from File</button> \n"
			+ "      <span id='dl-examples'></span> \n"
			+ "      <input type='file' id='dl-file' accept='.log,.txt,.err' style='display:none' onchange='myDlViewerReadFile(this.files[0]); this.value=\"\";'> \n"
			+ "      <span style='font-size:0.8em;color:#888;margin-left:6px;'>or drag &amp; drop a log file onto the text area below</span> \n"
			+ "    </div> \n"
			+ "    <textarea class='form-control mb-2' id='dl-log' rows='10' style='font-family:monospace;font-size:0.85em;' placeholder='Paste SHOW ENGINE INNODB STATUS (or *** (1) TRANSACTION: ... *** WE ROLL BACK TRANSACTION) here...' \n"
			+ "              ondragover='event.preventDefault(); this.style.borderColor=\"#4a90d9\";' ondragleave='this.style.borderColor=\"\";' \n"
			+ "              ondrop='event.preventDefault(); this.style.borderColor=\"\"; myDlViewerReadFile(event.dataTransfer.files && event.dataTransfer.files[0]);'></textarea> \n"
			+ "    <input type='hidden' id='dl-eventTime'> \n"
			+ "    <button type='button' class='btn btn-primary' onclick='myDlViewerShow();'>Show</button> \n"
			+ "  </div></div> \n"
			+ "  <div id='dl-msg' class='mb-2' style='font-size:0.9em;'></div> \n"
			+ "  <div id='dl-pic' class='mb-3' style='overflow:auto;'></div> \n"
			+ "  <div id='dl-details'></div> \n"
			+ "</div> \n"
			+ "<script> \n"
			// Load Example Deadlock: fill the paste area and show it, the same as Load from File
			+ "    DbxDeadlockExamples.mountDropdown('mysql', 'dl-examples', function(ex) { \n"
			+ "        document.getElementById('dl-log').value = ex.text; document.getElementById('dl-eventTime').value = ''; myDlViewerShow(); \n"
			+ "    }); \n"
			+ "    function myDlViewerReadFile(file) { \n"
			+ "        if (!file) return; \n"
			+ "        var reader = new FileReader(); \n"
			+ "        reader.onload = function(e) { document.getElementById('dl-log').value = e.target.result; document.getElementById('dl-eventTime').value = ''; myDlViewerShow(); }; \n"
			+ "        reader.readAsText(file); \n"
			+ "    } \n"
			+ "    $(function() { if (typeof Prism !== 'undefined') $('#dl-howto code.language-sql').each(function() { Prism.highlightElement(this); }); }); \n"
			+ "    function myDlViewerShow(index) { \n"
			+ "        var txt = document.getElementById('dl-log').value; \n"
			+ "        $('#dl-msg').html(''); $('#dl-details').html(''); \n"
			+ "        if (!txt.trim()) { $('#dl-pic').html('<i>Paste an InnoDB deadlock report first.</i>'); return; } \n"
			+ "        mysqlDeadlockRender($('#dl-pic'), txt, document.getElementById('dl-eventTime').value, { isDark: false, index: index || 0, onParsed: function(d) { \n"
			+ "            if (d.error) return; \n"
			+ "            if (d.deadlockCount > 1) { \n"
			+ "                var s = '<label for=\"dl-pick\" class=\"me-2\">The paste has <b>' + d.deadlockCount + '</b> deadlocks:</label>' \n"
			+ "                      + '<select id=\"dl-pick\" class=\"form-select form-select-sm d-inline-block w-auto\" style=\"max-width:100%;\" onchange=\"myDlViewerShow(+this.value);\">'; \n"
			+ "                d.list.forEach(function(e) { \n"
			+ "                    var item = '#' + (e.index + 1) + ' - ' + (e.eventTime || '(no time)') \n"
			+ "                        + (e.dbName ? ' - ' + e.dbName : '') + ' - victim thread ' + e.victimThreadId + ' - ' + e.processCount + ' transactions' \n"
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
			+ "            h += '<details open><summary><b>InnoDB Deadlock Dump</b> &nbsp;<a download=\"mysql_deadlock.log\" href=\"' + blobUrl + '\">Download .log</a></summary>' \n"
			+ "               + '<pre style=\"white-space:pre-wrap;max-height:500px;overflow:auto;font-size:0.8em;background:#f8f9fa;padding:10px;border:1px solid #dee2e6;border-radius:4px;\">' + escHtml(d.logText || '') + '</pre></details>'; \n"
			+ "            $('#dl-details').html(h); \n"
			+ "        }}); \n"
			+ "    } \n"
			+ (logText == null ? "" : ""
			+ "    document.getElementById('dl-log').value       = '" + StringEscapeUtils.escapeEcmaScript(logText) + "'; \n"
			+ "    document.getElementById('dl-eventTime').value = '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(eventTime, "")) + "'; \n"
			+ "    $(function() { myDlViewerShow(); }); \n")
			+ "</script> \n"
			+ HtmlStatic.getJavaScriptAtEnd(true)
			+ "</body> \n"
			+ "</html> \n");
		out.flush();
	}
}

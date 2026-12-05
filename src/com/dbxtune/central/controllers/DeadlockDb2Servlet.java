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
 * IBM Db2 (LUW) Deadlock Viewer (Tools -> Deadlock -> Db2):
 * <pre>GET  /deadlock/db2                         a form to paste (or load/drop) Db2 locking event XML or db2evmonfmt text
 * POST /deadlock/db2  (log|xml, eventTime)   the same page, filled in and shown (the "view" link in the DSR)</pre>
 */
public class DeadlockDb2Servlet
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

	private static void writePage(HttpServletResponse resp, String reportText, String eventTime)
	throws IOException
	{
		String[][] howTo = {
			{ "1. Extract XML from a <code>FOR LOCKING</code> unformatted event table via SQL"
			, "Replace <code>LOCKING_UE_TABLE</code> with the unformatted event table name from <code>SYSCAT.EVENTTABLES</code>."
			, "SELECT x.EVENT_TIMESTAMP, XMLSERIALIZE(x.XMLREPORT AS CLOB(2M)) AS DEADLOCK_XML\n"
			  + "FROM TABLE(EVMON_FORMAT_UE_TO_XML(NULL, FOR EACH ROW OF (\n"
			  + "    SELECT * FROM LOCKING_UE_TABLE\n"
			  + "    WHERE EVENT_TYPE = 'DEADLOCK'\n"
			  + "    ORDER BY EVENT_TIMESTAMP DESC\n"
			  + "    FETCH FIRST 20 ROWS ONLY\n"
			  + "))) AS x;"
			},
			{ "2. Or format with <code>db2evmonfmt</code> on the Db2 host"
			, "Paste the plain-text output from <code>db2evmonfmt -type LOCKING</code> directly below."
			, "java db2evmonfmt -d <DBNAME> -ue <LOCKING_UE_TABLE> -ftext -type DEADLOCK > deadlocks.txt"
			},
			{ "3. Create an active <code>FOR LOCKING</code> event monitor (so Db2Tune captures deadlocks automatically)"
			, "Without a locking event monitor, Db2 only counts deadlocks in <code>MON_GET_DATABASE</code> / <code>MON_GET_PKG_CACHE_STMT</code>."
			, "CREATE EVENT MONITOR DBXTUNE_LOCKING FOR LOCKING WRITE TO UNFORMATTED EVENT TABLE;\n"
			  + "SET EVENT MONITOR DBXTUNE_LOCKING STATE 1;\n"
			  + "UPDATE DB CFG USING MON_DEADLOCK WITHOUT_HIST;"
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
			+ "    <title>DbxTune - IBM Db2 Deadlock Viewer</title> \n"
			+ HtmlStatic.getUserDefinedContentHead()
			+ HtmlUtils.createCssLinkTag("/scripts/prism/prism-1.30.0.css")
			+ HtmlUtils.createJsScriptTag("/scripts/prism/prism-1.30.0.js")
			+ HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxDeadlockDb2.js")
			+ HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxDeadlockExamples.js")
			+ "</head> \n"
			+ "<body> \n"
			+ HtmlStatic.getHtmlNavbar(PageSection.Tools, "", true)
			+ "<div class='container-fluid px-4 py-3' style='max-width:1100px;'> \n"
			+ "  <h2>IBM Db2 (LUW) Deadlock Viewer</h2> \n"
			+ "  <p class='text-muted'>Paste an IBM Db2 deadlock report (<code>SQL0911N</code> reason code <code>2</code>) and press Show: "
			+ "     either XML from <code>EVMON_FORMAT_UE_TO_XML</code> (<code>&lt;db2_lock_event&gt;</code>) "
			+ "     or formatted text from <code>db2evmonfmt -type LOCKING</code>.</p> \n"
			+ "  <details id='dl-howto' class='card shadow-sm mb-3'><summary class='card-header' style='cursor:pointer;'><b>How to get a deadlock report</b> (from any Db2 LUW database)</summary> \n"
			+ "  <div class='card-body' style='font-size:0.95em;'> \n"
			+ "    If multiple deadlock events are pasted at once, a dropdown lets you switch between them. \n"
			+ howToHtml
			+ "  </div></details> \n"
			+ "  <div class='card shadow-sm mb-3'><div class='card-body'> \n"
			+ "    <div class='mb-2'> \n"
			+ "      <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('dl-file').click();\">&#128194; Load from File</button> \n"
			+ "      <span id='dl-examples'></span> \n"
			+ "      <input type='file' id='dl-file' accept='.xml,.txt,.log,.out' style='display:none' onchange='db2DlViewerReadFile(this.files[0]); this.value=\"\";'> \n"
			+ "      <span style='font-size:0.8em;color:#888;margin-left:6px;'>or drag &amp; drop an XML or <code>db2evmonfmt</code> file onto the text area below</span> \n"
			+ "    </div> \n"
			+ "    <textarea class='form-control mb-2' id='dl-log' rows='10' style='font-family:monospace;font-size:0.85em;' placeholder='Paste Db2 <db2_lock_event> XML or db2evmonfmt -type LOCKING output here...' \n"
			+ "              ondragover='event.preventDefault(); this.style.borderColor=\"#4a90d9\";' ondragleave='this.style.borderColor=\"\";' \n"
			+ "              ondrop='event.preventDefault(); this.style.borderColor=\"\"; db2DlViewerReadFile(event.dataTransfer.files && event.dataTransfer.files[0]);'></textarea> \n"
			+ "    <input type='hidden' id='dl-eventTime'> \n"
			+ "    <button type='button' class='btn btn-primary' onclick='db2DlViewerShow();'>Show</button> \n"
			+ "  </div></div> \n"
			+ "  <div id='dl-msg' class='mb-2' style='font-size:0.9em;'></div> \n"
			+ "  <div id='dl-pic' class='mb-3' style='overflow:auto;'></div> \n"
			+ "  <div id='dl-details'></div> \n"
			+ "</div> \n"
			+ "<script> \n"
			// Load Example Deadlock: fill the paste area and show it, the same as Load from File
			+ "    DbxDeadlockExamples.mountDropdown('db2', 'dl-examples', function(ex) { \n"
			+ "        document.getElementById('dl-log').value = ex.text; document.getElementById('dl-eventTime').value = ''; db2DlViewerShow(); \n"
			+ "    }); \n"
			+ "    function db2DlViewerReadFile(file) { \n"
			+ "        if (!file) return; \n"
			+ "        var reader = new FileReader(); \n"
			+ "        reader.onload = function(e) { document.getElementById('dl-log').value = e.target.result; document.getElementById('dl-eventTime').value = ''; db2DlViewerShow(); }; \n"
			+ "        reader.readAsText(file); \n"
			+ "    } \n"
			+ "    $(function() { if (typeof Prism !== 'undefined') $('#dl-howto code.language-sql').each(function() { Prism.highlightElement(this); }); }); \n"
			+ "    function db2DlViewerShow(index) { \n"
			+ "        var txt = document.getElementById('dl-log').value; \n"
			+ "        $('#dl-msg').html(''); $('#dl-details').html(''); \n"
			+ "        if (!txt.trim()) { $('#dl-pic').html('<i>Paste a Db2 deadlock report first.</i>'); return; } \n"
			+ "        db2DeadlockRender($('#dl-pic'), txt, document.getElementById('dl-eventTime').value, { isDark: false, index: index || 0, onParsed: function(d) { \n"
			+ "            if (d.error) return; \n"
			+ "            if (d.deadlockCount > 1) { \n"
			+ "                var s = '<label for=\"dl-pick\" class=\"me-2\">The paste has <b>' + d.deadlockCount + '</b> deadlocks:</label>' \n"
			+ "                      + '<select id=\"dl-pick\" class=\"form-select form-select-sm d-inline-block w-auto\" style=\"max-width:100%;\" onchange=\"db2DlViewerShow(+this.value);\">'; \n"
			+ "                d.list.forEach(function(e) { \n"
			+ "                    var item = '#' + (e.index + 1) + ' - ' + (e.eventTime || '(no time)') \n"
			+ "                        + ' - victim handle ' + e.victimApplHandle + ' - ' + e.processCount + ' applications' \n"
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
			+ "            var ext = (d.logText || '').trim().indexOf('<') === 0 ? 'xml' : 'txt'; \n"
			+ "            var blobUrl = URL.createObjectURL(new Blob([d.logText || ''], { type: 'text/plain' })); \n"
			+ "            h += '<details open><summary><b>Db2 Deadlock Event</b> &nbsp;<a download=\"db2_deadlock.' + ext + '\" href=\"' + blobUrl + '\">Download .' + ext + '</a></summary>' \n"
			+ "               + '<pre style=\"white-space:pre-wrap;max-height:500px;overflow:auto;font-size:0.8em;background:#f8f9fa;padding:10px;border:1px solid #dee2e6;border-radius:4px;\">' + escHtml(d.logText || '') + '</pre></details>'; \n"
			+ "            $('#dl-details').html(h); \n"
			+ "        }}); \n"
			+ "    } \n"
			+ (reportText == null ? "" : ""
			+ "    document.getElementById('dl-log').value       = '" + StringEscapeUtils.escapeEcmaScript(reportText) + "'; \n"
			+ "    document.getElementById('dl-eventTime').value = '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(eventTime, "")) + "'; \n"
			+ "    $(function() { db2DlViewerShow(); }); \n")
			+ "</script> \n"
			+ HtmlStatic.getJavaScriptAtEnd(true)
			+ "</body> \n"
			+ "</html> \n");
		out.flush();
	}
}

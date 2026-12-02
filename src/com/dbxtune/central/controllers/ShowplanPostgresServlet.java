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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.controllers.HtmlStatic.PageSection;
import com.dbxtune.utils.HtmlUtils;
import com.dbxtune.utils.StringUtil;


/**
 * The PostgreSQL Execution Plan Viewer page: {@code /showplan/postgres}.
 * <p>
 * Uniform with {@link ShowplanSqlServerServlet}, {@link ShowplanAseServlet},
 * {@link ShowplanOracleServlet} and {@link ShowplanMySqlServlet}:
 * <ul>
 *   <li>GET: DbxCentral navbar/theme + paste-or-drop form (with optional Server/Database context
 *       for live Table Information &amp; DDL-enriched LLM Advice) + URL fragment ({@code #plan=...})
 *       support + "How to get the plan" card. Opens the unified {@code showPostgresShowplanDialog()}
 *       client-side (native {@code dbxShowplanPostgres.js} renderer with a toolbar button to switch
 *       to Dalibo PEV2).</li>
 *   <li>POST: pre-fills the same paste form behind the dialog (so closing the dialog does not leave
 *       an empty page) and opens {@code showPostgresShowplanDialog()} on the posted plan. Used by
 *       Top SQL Explorer, Daily Summary Reports, Saved LLM Advice, and "Open in External Window".</li>
 * </ul>
 */
public class ShowplanPostgresServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		resp.setContentType("text/html; charset=UTF-8");
		resp.setCharacterEncoding("UTF-8");
		PrintWriter out = resp.getWriter();
		out.print(createPage(null, null, null, null, null, null, null));
		out.flush();
		out.close();
	}

	@Override
	protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException
	{
		String remoteHost = request.getRemoteHost();
		String remoteAddr = request.getRemoteAddr();
		int    remotePort = request.getRemotePort();
		String remoteUser = request.getRemoteUser();

		String plan         = request.getParameter("plan");
		String sql          = request.getParameter("sql");
		String srv          = request.getParameter("srv");
		String dbname       = request.getParameter("dbname");
		String dbmsVersion  = request.getParameter("dbmsVersion");
		String workloadData = request.getParameter("workloadData");
		String savedContext = request.getParameter("savedContext");

		if (_logger.isDebugEnabled())
			_logger.debug("/showplan/postgres: received request from: remoteHost='" + remoteHost + "', remoteAddr='" + remoteAddr + "', remotePort='" + remotePort + "', remoteUser='" + remoteUser + "'.");

		if (StringUtil.isNullOrBlank(plan))
		{
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Expecting a PostgreSQL Explain Plan as Payload, but an empty string was sent.");
			return;
		}

		String formattedOutput = createPage(plan, sql, srv, dbname, dbmsVersion, workloadData, savedContext);

		response.setContentType("text/html; charset=UTF-8");
		response.setCharacterEncoding("UTF-8");
		PrintWriter out = response.getWriter();
		out.print(formattedOutput);
		out.flush();
		out.close();
	}

	public static String createShowplanOutput(String payload)
	{
		return createPage(payload, null, null, null, null, null, null);
	}

	public static String createShowplanOutput(String payload, String sql, String dbVendor, String dbmsVersion, String savedContext)
	{
		return createPage(payload, sql, null, null, dbmsVersion, null, savedContext);
	}

	public static String createShowplanOutput(String payload, String sql, String dbVendor, String srv, String dbname, String workloadData, String dbmsVersion, String savedContext)
	{
		return createPage(payload, sql, srv, dbname, dbmsVersion, workloadData, savedContext);
	}

	/**
	 * Builds the uniform PostgreSQL Showplan Viewer page.
	 *
	 * @param plan          the EXPLAIN (FORMAT JSON) or plain-text EXPLAIN plan to open, or null for the paste form
	 * @param sql           the SQL statement this plan belongs to, or null
	 * @param srv           optional actively-monitored DbxTune server name (enables Table Information &amp; DDL-enriched LLM advice)
	 * @param dbname        optional PostgreSQL database name on {@code srv}
	 * @param dbmsVersion   recorded DBMS version string, or null
	 * @param workloadData  raw execution statistics JSON from DSR / Top SQL, or null
	 * @param savedContext  saved LLM advice context JSON, or null
	 */
	public static String createPage(String plan, String sql, String srv, String dbname, String dbmsVersion, String workloadData, String savedContext)
	{
		StringBuilder sb = new StringBuilder(12288);
		sb.append("<!DOCTYPE html> \n");
		sb.append("<html lang='en'> \n");
		sb.append(" \n");
		sb.append("<head> \n");
		sb.append("    <meta charset='UTF-8'> \n");
		sb.append("    <meta name='viewport' content='width=device-width, initial-scale=1'> \n");
		sb.append("    <title>DbxTune - PostgreSQL Showplan</title> \n");
		sb.append("    <meta http-equiv='Cache-Control' content='no-cache, no-store, must-revalidate' /> \n");
		sb.append("    <meta http-equiv='Pragma' content='no-cache' /> \n");
		sb.append("    <meta http-equiv='Expires' content='0' /> \n");
		sb.append(" \n");

		// Standard DbxCentral head (jQuery, Bootstrap 5, Font Awesome, dbxcentral.css, dbxTheme.js, navbar, login modal)
		sb.append(HtmlStatic.getUserDefinedContentHead());

		// jQuery UI (draggable/resizable dialog chrome)
		sb.append(HtmlUtils.createCssLinkTag("/scripts/jquery/ui/1.14.2/themes/smoothness/jquery-ui.css"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery-ui.min.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery.ui.touch-punch.min.js"));

		// Native DbxTune PostgreSQL renderer (shared layout/theme plumbing MUST load first)
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanGraph.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanPostgres.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/panzoom/4.6.2/panzoom.min.js"));

		// Dalibo PEV2 (loaded alongside the native renderer so the toolbar's "Use PEV2" toggle works)
		sb.append(HtmlUtils.createJsScriptTag("/scripts/vue/3.5.43/vue.global.prod.js", "https://unpkg.com/vue@3.5.43/dist/vue.global.prod.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/pev2/1.24.0/pev2.umd.js",       "https://unpkg.com/pev2@1.24.0/dist/pev2.umd.js"));
		sb.append(HtmlUtils.createCssLinkTag("/scripts/pev2/1.24.0/pev2.css",           "https://unpkg.com/pev2@1.24.0/dist/pev2.css"));

		// Table Information (DDL Storage) + LLM Optimization Advice / Prompt Preview
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxSqlTableNames.js"));
		sb.append(HtmlUtils.createCssLinkTag("/scripts/dbxtune/css/dbxTableInfo.css"));
		sb.append("    <script src='/scripts/marked/18.0.14/marked.min.js'></script> \n");
		sb.append("    <script src='/scripts/dompurify/3.4.16/purify.min.js'></script> \n");
		sb.append("    <script src='/scripts/dbxtune/js/dbxLlmAdvice.js'></script> \n");

		// SQL syntax highlighting & formatting
		sb.append(HtmlUtils.createCssLinkTag("/scripts/prism/prism-1.30.0.css"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/prism/prism-1.30.0.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/sql-formatter/15.9.0/sql-formatter.min.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxSqlFormat.js"));

		// Unified Showplan dialog (showPostgresShowplanDialog)
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplan.js"));
		sb.append("</head> \n");
		sb.append(" \n");
		sb.append("<body> \n");
		sb.append(HtmlStatic.getHtmlNavbar(PageSection.Tools, "<li class='nav-item'><a class='nav-link' href='/showplan/'>All Showplan Viewers</a></li>", true));

		// Uniform paste-and-view form (matches SQL Server / ASE / Oracle / MySQL)
		sb.append("    <div class='container-fluid px-4 py-3' style='max-width: 960px;'> \n");
		sb.append("      <h2>PostgreSQL Showplan Viewer</h2> \n");
		sb.append("      <p class='text-muted'>Paste an <code>EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)</code> or plain-text <code>EXPLAIN</code> plan below and press <b>Show Plan</b>. The plan is drawn in your browser (with a toolbar switch to PEV2) and is only sent to the server if you open Table Information or an LLM section.</p> \n");
		sb.append("      <div class='card shadow-sm'> \n");
		sb.append("        <div class='card-body'> \n");
		sb.append("          <form id='showplan-form' action='/showplan/postgres' method='post' onsubmit='pgShowplanPasteSubmit(event)'> \n");
		sb.append("            <div class='row g-2'> \n");
		sb.append("              <div class='col-md-4 mb-2'> \n");
		sb.append("                <label for='srv' class='mb-1 text-muted' style='font-size:0.85em;'>At Server Name (optional)</label> \n");
		sb.append("                <input type='text' class='form-control form-control-sm' id='srv' name='srv' list='pg-showplan-srv-datalist' placeholder='e.g. PROD_PG_01' autocomplete='off'> \n");
		sb.append("                <datalist id='pg-showplan-srv-datalist'></datalist> \n");
		sb.append("              </div> \n");
		sb.append("              <div class='col-md-4 mb-2'> \n");
		sb.append("                <label for='dbname' class='mb-1 text-muted' style='font-size:0.85em;'>Database Name (optional)</label> \n");
		sb.append("                <input type='text' class='form-control form-control-sm' id='dbname' name='dbname' placeholder='e.g. mydb'> \n");
		sb.append("              </div> \n");
		sb.append("            </div> \n");
		sb.append("            <p class='text-muted' style='font-size:0.8em;margin-top:-4px;'>Fill these in (with an actively-monitored DbxTune server) to also get per-operator table sizes, a live Table Information section, and DDL-enriched LLM advice &mdash; leave blank to just view the diagram.</p> \n");
		sb.append("            <div class='mb-2'> \n");
		sb.append("              <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('pg-showplan-file-input').click();\">&#128194; Load from File</button> \n");
		sb.append("              <input type='file' id='pg-showplan-file-input' accept='.json,.txt,.pgplan,.log,.out' style='display:none' onchange='pgShowplanPasteLoadFile(event)'> \n");
		sb.append("              <span class='text-muted' style='font-size:0.8em;margin-left:6px;'>or drag &amp; drop a file onto the text area below</span> \n");
		sb.append("            </div> \n");
		sb.append("            <textarea class='form-control mb-3' id='plan' name='plan' rows='20' wrap='off' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste PostgreSQL EXPLAIN (FORMAT JSON) or plain-text EXPLAIN output here...' oninput='pgShowplanPasteCheckSqlText()' ondragover='pgShowplanPasteDragOver(event)' ondragleave='pgShowplanPasteDragLeave(event)' ondrop='pgShowplanPasteDrop(event)'></textarea> \n");
		sb.append("            <details id='pg-showplan-sqltext-details' class='mb-3'> \n");
		sb.append("              <summary id='pg-showplan-sqltext-summary' class='text-muted' style='cursor:pointer;font-size:0.85em;'>SQL Text (optional)</summary> \n");
		sb.append("              <p class='text-muted' style='font-size:0.8em;margin-top:6px;'>Paste the SQL statement here if the plan above doesn't already include <code>Query Text</code> &mdash; enables formatted SQL display and LLM Optimization Advice.</p> \n");
		sb.append("              <textarea class='form-control' id='sql' name='sql' rows='6' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the SQL statement here (optional)...'></textarea> \n");
		sb.append("            </details> \n");
		sb.append("            <button type='submit' class='btn btn-primary'>Show Plan</button> \n");
		sb.append("            <span id='pg-showplan-paste-msg' style='margin-left:10px;font-size:0.85em;color:#b45309;'></span> \n");
		sb.append("          </form> \n");
		sb.append("        </div> \n");
		sb.append("      </div> \n");

		// How to get the plan card
		sb.append("      <div class='card shadow-sm mt-3'> \n");
		sb.append("        <div class='card-body' style='font-size:0.85em;'> \n");
		sb.append("          <h6>How to get the plan</h6> \n");
		sb.append("          <p class='mb-1'>Recommended: full actual execution statistics, buffer I/O, and non-default settings in JSON. <b>ANALYZE runs the statement</b> (wrap DML in <code>BEGIN; ... ROLLBACK;</code> if testing):</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>EXPLAIN (ANALYZE, COSTS, VERBOSE, BUFFERS, SETTINGS, FORMAT JSON)\n&lt;statement&gt;;</pre> \n");
		sb.append("          <p class='mb-1'>The plan the planner <b>would</b> use, without running the statement:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>EXPLAIN (COSTS, VERBOSE, SETTINGS, FORMAT JSON)\n&lt;statement&gt;;</pre> \n");
		sb.append("          <p class='mb-1'>Plain-text output from <code>psql</code> is also supported directly (both <code>EXPLAIN</code> and <code>EXPLAIN (ANALYZE, BUFFERS)</code>):</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>EXPLAIN (ANALYZE, BUFFERS) &lt;statement&gt;;</pre> \n");
		sb.append("          <p class='mb-1'>To automatically log slow execution plans in PostgreSQL (also picked up by PostgresTune's <code>CmErrorLog</code>):</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>shared_preload_libraries = 'auto_explain'\nauto_explain.log_min_duration = '1s'\nauto_explain.log_analyze = on\nauto_explain.log_buffers = on\nauto_explain.log_format = 'json'</pre> \n");
		sb.append("          <p class='mb-0'>PostgresTune also captures plans from <code>auto_explain</code>, GCP Cloud SQL Query Insights, and Active Statements (<code>query_plan</code>), and Top SQL Explorer / Daily Summary Reports link their plans directly here.</p> \n");
		sb.append("        </div> \n");
		sb.append("      </div> \n");
		sb.append("    </div> \n");
		sb.append(" \n");

		sb.append("    <script> \n");
		sb.append("        function pgShowplanPasteShow(meta) { \n");
		sb.append("            var plan   = document.getElementById('plan').value; \n");
		sb.append("            var sql    = document.getElementById('sql').value; \n");
		sb.append("            var srv    = document.getElementById('srv').value.trim(); \n");
		sb.append("            var dbname = document.getElementById('dbname').value.trim(); \n");
		sb.append("            var msg    = document.getElementById('pg-showplan-paste-msg'); \n");
		sb.append("            if (!plan.trim()) { msg.textContent = 'Paste a plan first.'; return; } \n");
		sb.append("            msg.textContent = ''; \n");
		sb.append("            showPostgresShowplanDialog(plan, sql, '', Object.assign({ srv: srv, dbname: dbname }, meta || {})); \n");
		sb.append("        } \n");
		sb.append("        function pgShowplanPasteSubmit(event) { \n");
		sb.append("            event.preventDefault(); \n");
		sb.append("            pgShowplanPasteShow(); \n");
		sb.append("        } \n");
		sb.append("        function pgShowplanPasteCheckSqlText() { \n");
		sb.append("            var planText = document.getElementById('plan').value; \n");
		sb.append("            var sqlText  = document.getElementById('sql').value; \n");
		sb.append("            var details  = document.getElementById('pg-showplan-sqltext-details'); \n");
		sb.append("            var summary  = document.getElementById('pg-showplan-sqltext-summary'); \n");
		sb.append("            var hasSql   = /\"Query Text\"\\s*:\\s*\"[^\"]*\\S[^\"]*\"/i.test(planText) || /^\\s*Query Text:\\s*\\S/mi.test(planText); \n");
		sb.append("            if (hasSql) { \n");
		sb.append("                summary.innerHTML = 'SQL Text (optional) &mdash; <span style=\"color:#198754;\">already found in the plan</span>'; \n");
		sb.append("            } else if (planText.trim() === '') { \n");
		sb.append("                summary.innerHTML = 'SQL Text (optional)'; \n");
		sb.append("            } else { \n");
		sb.append("                summary.innerHTML = 'SQL Text (optional) &mdash; <span style=\"color:#b45309;\">no Query Text found in the plan, consider pasting it below</span>'; \n");
		sb.append("                if (!sqlText) details.open = true; \n");
		sb.append("            } \n");
		sb.append("        } \n");
		sb.append("        function pgShowplanPasteReadFile(file) { \n");
		sb.append("            if (!file) return; \n");
		sb.append("            var reader = new FileReader(); \n");
		sb.append("            reader.onload = function(e) { document.getElementById('plan').value = e.target.result; pgShowplanPasteCheckSqlText(); }; \n");
		sb.append("            reader.readAsText(file); \n");
		sb.append("        } \n");
		sb.append("        function pgShowplanPasteLoadFile(event) { \n");
		sb.append("            pgShowplanPasteReadFile(event.target.files[0]); \n");
		sb.append("            event.target.value = ''; \n");
		sb.append("        } \n");
		sb.append("        function pgShowplanPasteDragOver(event) { \n");
		sb.append("            event.preventDefault(); \n");
		sb.append("            event.currentTarget.style.borderColor = '#4a90d9'; \n");
		sb.append("        } \n");
		sb.append("        function pgShowplanPasteDragLeave(event) { \n");
		sb.append("            event.currentTarget.style.borderColor = ''; \n");
		sb.append("        } \n");
		sb.append("        function pgShowplanPasteDrop(event) { \n");
		sb.append("            event.preventDefault(); \n");
		sb.append("            event.currentTarget.style.borderColor = ''; \n");
		sb.append("            pgShowplanPasteReadFile(event.dataTransfer.files && event.dataTransfer.files[0]); \n");
		sb.append("        } \n");
		sb.append("        fetch('/api/sessions').then(function(r) { return r.json(); }).then(function(list) { \n");
		sb.append("            var dl = document.getElementById('pg-showplan-srv-datalist'); \n");
		sb.append("            (list || []).forEach(function(entry) { \n");
		sb.append("                if (!entry || !entry.serverName) return; \n");
		sb.append("                var opt = document.createElement('option'); \n");
		sb.append("                opt.value = entry.serverName; \n");
		sb.append("                dl.appendChild(opt); \n");
		sb.append("            }); \n");
		sb.append("        }).catch(function() {}); \n");

		if (StringUtil.hasValue(plan))
		{
			// POST hand-off: pre-fill form behind dialog and open immediately
			sb.append("        document.getElementById('plan').value   = '").append(StringEscapeUtils.escapeEcmaScript(plan)).append("'; \n");
			sb.append("        document.getElementById('sql').value    = '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(sql, ""))).append("'; \n");
			sb.append("        document.getElementById('srv').value    = '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(srv, ""))).append("'; \n");
			sb.append("        document.getElementById('dbname').value = '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbname, ""))).append("'; \n");
			sb.append("        pgShowplanPasteCheckSqlText(); \n");
			sb.append("        pgShowplanPasteShow({ \n");
			sb.append("            srv:          '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(srv         , ""))).append("', \n");
			sb.append("            dbname:       '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbname      , ""))).append("', \n");
			sb.append("            dbmsVersion:  '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbmsVersion , ""))).append("', \n");
			sb.append("            workloadData: '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(workloadData, ""))).append("', \n");
			sb.append("            savedContext: '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(savedContext, ""))).append("' \n");
			sb.append("        }); \n");
		}
		else
		{
			// Hash-driven GET hand-off (#plan=...&sql=...&srv=...&dbname=...)
			sb.append("        (function () { \n");
			sb.append("            var qs = new URLSearchParams(window.location.hash.replace(/^#/, '')); \n");
			sb.append("            var p  = qs.get('plan'); \n");
			sb.append("            if (!p) return; \n");
			sb.append("            var q  = qs.get('sql') || ''; \n");
			sb.append("            var s  = qs.get('srv') || ''; \n");
			sb.append("            var db = qs.get('dbname') || ''; \n");
			sb.append("            var wl = qs.get('workloadData') || ''; \n");
			sb.append("            var dv = qs.get('dbmsVersion') || ''; \n");
			sb.append("            document.getElementById('plan').value   = p; \n");
			sb.append("            document.getElementById('sql').value    = q; \n");
			sb.append("            document.getElementById('srv').value    = s; \n");
			sb.append("            document.getElementById('dbname').value = db; \n");
			sb.append("            pgShowplanPasteCheckSqlText(); \n");
			sb.append("            pgShowplanPasteShow({ srv: s, dbname: db, workloadData: wl, dbmsVersion: dv }); \n");
			sb.append("        })(); \n");
		}

		sb.append("    </script> \n");
		sb.append(HtmlStatic.getJavaScriptAtEnd(true));
		sb.append("</body> \n");
		sb.append(" \n");
		sb.append("</html> \n");

		return sb.toString();
	}

	public static String getBody(HttpServletRequest request) throws IOException
	{
		StringBuilder sb = new StringBuilder();
		BufferedReader br = null;

		try
		{
			InputStream inputStream = request.getInputStream();
			if ( inputStream != null )
			{
				br = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
				char[] charBuffer = new char[128];
				int bytesRead = -1;
				while ((bytesRead = br.read(charBuffer)) > 0)
					sb.append(charBuffer, 0, bytesRead);
			}
			else
				sb.append("");
		}
		catch (IOException ex)
		{
			throw ex;
		}
		finally
		{
			if ( br != null )
			{
				try { br.close(); }
				catch (IOException ex) { throw ex; }
			}
		}

		return sb.toString();
	}
}

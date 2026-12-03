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


public class ShowplanSqlServerServlet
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
		out.print(createHashDrivenOutput());
		out.flush();
		out.close();
	}

	/**
	 * Uniform SQL Server Showplan Viewer page for GET (plain paste form, sessionStorage draft restore,
	 * or URL fragment {@code #plan=...&sql=...&srv=...&dbname=...}).
	 */
	public static String createHashDrivenOutput()
	{
		return createPage(null, null, null, null, null, null, null);
	}

	/**
	 * Alias for {@link #createHashDrivenOutput()} kept for binary/source compatibility.
	 */
	public static String createPasteFormOutput()
	{
		return createPage(null, null, null, null, null, null, null);
	}

	/**
	 * Take a STRING input and build up a SHOWPLAN page
	 */
	@Override
	protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException
	{
		String remoteHost = request.getRemoteHost();
		String remoteAddr = request.getRemoteAddr();
		int    remotePort = request.getRemotePort();
		String remoteUser = request.getRemoteUser();

		String plan         = request.getParameter("plan");
		String sql          = request.getParameter("sql");
		String dbVendor     = request.getParameter("dbVendor");
		String srv          = request.getParameter("srv");    // optional - enables live table-info lookups
		String dbname       = request.getParameter("dbname"); // optional - required alongside srv above
		String workloadData = request.getParameter("workloadData");
		String dbmsVersion  = request.getParameter("dbmsVersion");
		String savedContext = request.getParameter("savedContext");

		if (_logger.isDebugEnabled())
			_logger.debug("/showplan/sqlserver: received request from: remoteHost='" + remoteHost + "', remoteAddr='" + remoteAddr + "', remotePort='" + remotePort + "', remoteUser='" + remoteUser + "'.");

		String payload = plan;
		if (StringUtil.isNullOrBlank(payload))
		{
			response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Expecting a SQL Server XML Execution Plan as Payload, but an empty string was sent.");
			return;
		}

		String formattedOutput = createShowplanOutput(payload, sql, dbVendor, srv, dbname, workloadData, dbmsVersion, savedContext);

		response.setContentType("text/html; charset=UTF-8");
		response.setCharacterEncoding("UTF-8");
		PrintWriter out = response.getWriter();
		out.print(formattedOutput);
		out.flush();
		out.close();
	}


	public static String createShowplanOutput(String payload)
	{
		return createShowplanOutput(payload, null, null, null, null);
	}

	public static String createShowplanOutput(String payload, String sql, String dbVendor, String srv, String dbname)
	{
		return createShowplanOutput(payload, sql, dbVendor, srv, dbname, null, null, null);
	}

	public static String createShowplanOutput(String payload, String sql, String dbVendor, String srv, String dbname, String workloadData, String dbmsVersion, String savedContext)
	{
		return createPage(payload, sql, srv, dbname, workloadData, dbmsVersion, savedContext);
	}

	/**
	 * Builds the uniform SQL Server Showplan Viewer page (used by both GET and POST).
	 * <p>
	 * When {@code payload} is non-blank (POST from outside), all form fields ({@code plan}, {@code sql},
	 * {@code srv}, {@code dbname}) are populated behind the modal dialog and saved to {@code sessionStorage}
	 * before opening {@code showSqlServerShowplanDialog(...)}, so closing the dialog leaves all inputs intact.
	 */
	public static String createPage(String payload, String sql, String srv, String dbname, String workloadData, String dbmsVersion, String savedContext)
	{
		StringBuilder sb = new StringBuilder(12288);
		sb.append("<!DOCTYPE html> \n");
		sb.append("<html lang='en'> \n");
		sb.append(" \n");
		sb.append("<head> \n");
		sb.append("    <meta charset='UTF-8'> \n");
		sb.append("    <meta name='viewport' content='width=device-width, initial-scale=1'> \n");
		sb.append("    <title>DbxTune - SQL Server Showplan</title> \n");
		sb.append("    <meta http-equiv='Cache-Control' content='no-cache, no-store, must-revalidate' /> \n");
		sb.append("    <meta http-equiv='Pragma' content='no-cache' /> \n");
		sb.append("    <meta http-equiv='Expires' content='0' /> \n");
		sb.append(" \n");

		sb.append(HtmlStatic.getUserDefinedContentHead());
		sb.append(HtmlUtils.createCssLinkTag("/scripts/jquery/ui/1.14.2/themes/smoothness/jquery-ui.css"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery-ui.min.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery.ui.touch-punch.min.js"));

		sb.append(HtmlUtils.createJsScriptTag("/scripts/showplan/sqlserver/dist/qp.js", "https://www.dbxtune.com/sqlserver_showplan/dist/qp.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanAnalyzer.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanGraph.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanSqlServer.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/panzoom/4.6.2/panzoom.min.js"));
		sb.append(HtmlUtils.createCssLinkTag("/scripts/showplan/sqlserver/css/qp.css", "https://www.dbxtune.com/sqlserver_showplan/css/qp.css"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/chartjs/4.5.1/dist/chart.umd.min.js"));

		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxSqlTableNames.js"));
		sb.append(HtmlUtils.createCssLinkTag("/scripts/dbxtune/css/dbxTableInfo.css"));
		sb.append("    <script src='/scripts/marked/18.0.14/marked.min.js'></script> \n");
		sb.append("    <script src='/scripts/dompurify/3.4.16/purify.min.js'></script> \n");
		sb.append("    <script src='/scripts/dbxtune/js/dbxLlmAdvice.js'></script> \n");

		sb.append(HtmlUtils.createCssLinkTag("/scripts/prism/prism-1.30.0.css"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/prism/prism-1.30.0.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/sql-formatter/15.9.0/sql-formatter.min.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxSqlFormat.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplan.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanExamples.js"));
		sb.append("</head> \n");
		sb.append(" \n");
		sb.append("<body> \n");
		sb.append(HtmlStatic.getHtmlNavbar(PageSection.Tools, "<li class='nav-item'><a class='nav-link' href='/showplan/'>All Showplan Viewers</a></li>", true));

		sb.append("    <div class='container-fluid px-4 py-3' style='max-width: 960px;'> \n");
		sb.append("      <h2>SQL Server Showplan Viewer</h2> \n");
		sb.append("      <p class='text-muted'>Paste an XML execution plan below and press <b>Show Plan</b>. The plan is drawn in your browser and is only sent to the server if you open Table Information or an LLM section.</p> \n");
		sb.append("      <div class='card shadow-sm'> \n");
		sb.append("        <div class='card-body'> \n");
		sb.append("          <form id='showplan-form' action='/showplan/sqlserver' method='post'> \n");
		sb.append("            <div class='row g-2'> \n");
		sb.append("              <div class='col-md-4 mb-2'> \n");
		sb.append("                <label for='srv' class='mb-1 text-muted' style='font-size:0.85em;'>At Server Name (optional)</label> \n");
		sb.append("                <input type='text' class='form-control form-control-sm' id='srv' name='srv' list='ss-showplan-srv-datalist' placeholder='e.g. PROD_SQL_01' autocomplete='off'> \n");
		sb.append("                <datalist id='ss-showplan-srv-datalist'></datalist> \n");
		sb.append("              </div> \n");
		sb.append("              <div class='col-md-4 mb-2'> \n");
		sb.append("                <label for='dbname' class='mb-1 text-muted' style='font-size:0.85em;'>Database Name (optional)</label> \n");
		sb.append("                <input type='text' class='form-control form-control-sm' id='dbname' name='dbname' placeholder='e.g. mydb'> \n");
		sb.append("              </div> \n");
		sb.append("            </div> \n");
		sb.append("            <p class='text-muted' style='font-size:0.8em;margin-top:-4px;'>Fill these in (with an actively-monitored DbxTune server) to also get a live Table Information section and DDL-enriched LLM advice for the tables this plan touches &mdash; leave blank to just view the diagram.</p> \n");
		sb.append("            <div class='mb-2 d-flex flex-wrap align-items-center gap-1'> \n");
		sb.append("              <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('ss-showplan-file-input').click();\">&#128194; Load from File</button> \n");
		sb.append("              <input type='file' id='ss-showplan-file-input' accept='.xml,.sqlplan' style='display:none'> \n");
		sb.append("              <span id='ss-showplan-examples-mount'></span> \n");
		sb.append("              <span class='text-muted' style='font-size:0.8em;margin-left:6px;'>or drag &amp; drop a file onto the text area below</span> \n");
		sb.append("            </div> \n");
		sb.append("            <textarea class='form-control mb-3' id='plan' name='plan' rows='20' wrap='off' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the XML Showplan here...'></textarea> \n");
		sb.append("            <details id='ss-showplan-sqltext-details' class='mb-3'> \n");
		sb.append("              <summary id='ss-showplan-sqltext-summary' class='text-muted' style='cursor:pointer;font-size:0.85em;'>SQL Text (optional)</summary> \n");
		sb.append("              <p class='text-muted' style='font-size:0.8em;margin-top:6px;'>Paste the SQL statement here if the plan above doesn't already include it &mdash; enables Table Information and LLM Optimization Advice for it.</p> \n");
		sb.append("              <textarea class='form-control' id='sql' name='sql' rows='6' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the SQL statement here (optional)...'></textarea> \n");
		sb.append("            </details> \n");
		sb.append("            <button type='submit' class='btn btn-primary'>Show Plan</button> \n");
		sb.append("            <button type='button' id='ss-showplan-clear-btn' class='btn btn-outline-secondary ms-2' title='Clear all input fields and saved draft'>Clear</button> \n");
		sb.append("            <span id='ss-showplan-paste-msg' class='ms-2' style='font-size:0.85em;color:#b45309;'></span> \n");
		sb.append("          </form> \n");
		sb.append("        </div> \n");
		sb.append("      </div> \n");

		// How to get a plan
		sb.append("      <div class='card shadow-sm mt-3'> \n");
		sb.append("        <div class='card-body' style='font-size:0.85em;'> \n");
		sb.append("          <h6>How to get the plan</h6> \n");
		sb.append("          <p class='mb-1'>In <b>SSMS</b>: show the plan (Ctrl+L estimated, Ctrl+M actual), right-click it and choose <i>Show Execution Plan XML...</i> or <i>Save Execution Plan As...</i> (a <code>.sqlplan</code> file can be loaded here as it is).</p> \n");
		sb.append("          <p class='mb-1'>The plan the optimizer <b>would</b> use, without running the statement (needs the <code>SHOWPLAN</code> permission):</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>set showplan_xml on\ngo\n&lt;statement&gt;\ngo\nset showplan_xml off\ngo</pre> \n");
		sb.append("          <p class='mb-1'>The plan with what the statement really did (rows, executions, time per operator). <b>This runs the statement</b>:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>set statistics xml on\ngo\n&lt;statement&gt;\ngo\nset statistics xml off\ngo</pre> \n");
		sb.append("          <p class='mb-1'>The plan of a statement that <b>is running</b> (the session_id is in <code>sys.dm_exec_requests</code>, and in the Active Statements of SqlServerTune). Needs <code>VIEW SERVER STATE</code>:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>select qp.query_plan\n  from sys.dm_exec_requests r\n cross apply sys.dm_exec_query_plan(r.plan_handle) qp\n where r.session_id = &lt;session_id&gt;</pre> \n");
		sb.append("          <p class='mb-1'>The same statement with the rows it has produced <b>so far</b> (SQL Server 2016 SP1 and later; with lightweight profiling, which is on by default from 2019):</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>select query_plan from sys.dm_exec_query_statistics_xml(&lt;session_id&gt;)</pre> \n");
		sb.append("          <p class='mb-1'>The plan of a statement that <b>is in the plan cache</b> (it has run), for example the most expensive ones:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>select top 20 qs.total_worker_time, qs.execution_count, qp.query_plan\n  from sys.dm_exec_query_stats qs\n cross apply sys.dm_exec_query_plan(qs.plan_handle) qp\n order by qs.total_worker_time desc</pre> \n");
		sb.append("          <p class='mb-1'>From SQL Server 2019 the <b>last actual plan</b> of a cached statement is in <code>sys.dm_exec_query_plan_stats(plan_handle)</code>, when the database has <code>ALTER DATABASE SCOPED CONFIGURATION SET LAST_QUERY_PLAN_STATS = ON</code>. ");
		sb.append("And when the database has <b>Query Store</b> on, its plans are in <code>sys.query_store_plan</code> (column <code>query_plan</code>, as text: <code>cast(query_plan as xml)</code>).</p> \n");
		sb.append("          <p class='mb-0'>SqlServerTune records the plan of the running statements (the tab 'Active Statements', column <code>query_plan</code>; the actual one from <code>dm_exec_query_plan_stats</code> when that option is on), and the Daily Summary Report links its plans here ('View Execution Plan').</p> \n");
		sb.append("        </div> \n");
		sb.append("      </div> \n");
		sb.append("    </div> \n");
		sb.append(" \n");

		sb.append("    <script> \n");
		sb.append("        (function () { \n");
		sb.append("            var initialPost = ");
		if (StringUtil.hasValue(payload))
		{
			sb.append("{ \n");
			sb.append("                plan:         '").append(StringEscapeUtils.escapeEcmaScript(payload)).append("', \n");
			sb.append("                sql:          '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(sql         , ""))).append("', \n");
			sb.append("                srv:          '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(srv         , ""))).append("', \n");
			sb.append("                dbname:       '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbname      , ""))).append("', \n");
			sb.append("                workloadData: '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(workloadData, ""))).append("', \n");
			sb.append("                dbmsVersion:  '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbmsVersion , ""))).append("', \n");
			sb.append("                savedContext: '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(savedContext, ""))).append("' \n");
			sb.append("            }; \n");
		}
		else
		{
			sb.append("null; \n");
		}
		sb.append("            DbxShowplanExamples.initPageState({ \n");
		sb.append("                vendor:         'sqlserver', \n");
		sb.append("                detailsId:      'ss-showplan-sqltext-details', \n");
		sb.append("                summaryId:      'ss-showplan-sqltext-summary', \n");
		sb.append("                msgId:          'ss-showplan-paste-msg', \n");
		sb.append("                fileInputId:    'ss-showplan-file-input', \n");
		sb.append("                exampleMountId: 'ss-showplan-examples-mount', \n");
		sb.append("                srvDatalistId:  'ss-showplan-srv-datalist', \n");
		sb.append("                clearBtnId:     'ss-showplan-clear-btn', \n");
		sb.append("                hasEmbeddedSql: function (planText) { return /StatementText\\s*=\\s*\"[^\"]*\\S[^\"]*\"/i.test(planText || ''); }, \n");
		sb.append("                openDialog:     function (plan, sqlText, meta) { \n");
		sb.append("                    showSqlServerShowplanDialog(plan, sqlText, '', { \n");
		sb.append("                        srv:          (meta && meta.srv)          || '', \n");
		sb.append("                        dbname:       (meta && meta.dbname)       || '', \n");
		sb.append("                        workloadData: (meta && meta.workloadData) || '', \n");
		sb.append("                        dbmsVersion:  (meta && meta.dbmsVersion)  || '', \n");
		sb.append("                        savedContext: (meta && meta.savedContext) || '' \n");
		sb.append("                    }); \n");
		sb.append("                }, \n");
		sb.append("                initialPost:    initialPost \n");
		sb.append("            }); \n");
		sb.append("        })(); \n");
		sb.append("    </script> \n");
		sb.append(HtmlStatic.getJavaScriptAtEnd(true));
		sb.append("</body> \n");
		sb.append(" \n");
		sb.append("</html> \n");

		return sb.toString();
	}
}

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


/**
 * The Db2 Execution Plan Viewer page: <code>/showplan/db2</code> (uniform with Oracle, MySQL, Postgres, ASE and SQL Server)
 * <p>
 * The plan is the JSON that Db2Tune records (CmActiveStatements, column EXEC_PLAN: the explain tables after EXPLAIN_FROM_SECTION,
 * see Db2ExplainUtils), or the text of db2exfmt. It is parsed and drawn in the browser by <code>dbxShowplanDb2.js</code>,
 * in the unified plan dialog that <code>dbxShowplan.js</code> holds (opened with dbVendor 'DB2/').
 * <ul>
 *   <li>GET: a form to paste or drop a plan into (with optional Server/Schema context, Example Plans dropdown,
 *       URL fragment {@code #plan=...} support, and sessionStorage draft restore).</li>
 *   <li>POST (plan, sql, srv, dbname, ...): pre-fills the form behind the dialog (so closing the dialog leaves all inputs
 *       intact) and opens {@code showOracleShowplanDialog(..., { dbVendor: 'DB2/' })} immediately.</li>
 * </ul>
 */
public class ShowplanDb2Servlet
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
		String plan = request.getParameter("plan");
		String sql  = request.getParameter("sql");

		// Optional, from the links in a Daily Summary Report: where the plan came from (handed on to the LLM advice)
		String srv          = request.getParameter("srv");
		String dbname       = request.getParameter("dbname");
		String dbmsVersion  = request.getParameter("dbmsVersion");  // recorded by the Daily Summary Report
		String workloadData = request.getParameter("workloadData"); // execution statistics of the statement, from the same report
		String savedContext = request.getParameter("savedContext"); // from a saved LLM request

		if (_logger.isDebugEnabled())
			_logger.debug("/showplan/db2: received request from: remoteHost='" + request.getRemoteHost() + "', remoteAddr='" + request.getRemoteAddr() + "', remoteUser='" + request.getRemoteUser() + "'.");

		if (StringUtil.isNullOrBlank(plan))
		{
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Expecting a Db2 execution plan (the output of db2exfmt, or the JSON Db2Tune records) in the parameter 'plan', but it was empty.");
			return;
		}

		response.setContentType("text/html; charset=UTF-8");
		response.setCharacterEncoding("UTF-8");
		PrintWriter out = response.getWriter();
		out.print(createPage(plan, sql, srv, dbname, dbmsVersion, workloadData, savedContext));
		out.flush();
		out.close();
	}

	/**
	 * @param plan          the plan JSON to draw, or null: just the form
	 * @param sql           the SQL statement of the plan, or null (the plan has the statement text Db2 explained)
	 * @param srv           the DbxTune server name the plan came from, or null (a pasted plan)
	 * @param dbname        the schema of the statement, or null
	 * @param dbmsVersion   the Db2 version a report recorded, or null
	 * @param workloadData  execution statistics of the statement as a report sends them (JSON), or null
	 * @param savedContext  what a saved LLM request sent (JSON), or null
	 */
	public static String createPage(String plan, String sql, String srv, String dbname, String dbmsVersion, String workloadData, String savedContext)
	{
		String str = "" +
				"<!DOCTYPE html> \n" +
				"<html lang='en'> \n" +
				" \n" +
				"<head> \n" +
				"    <meta charset='UTF-8'> \n" +
				"    <meta name='viewport' content='width=device-width, initial-scale=1'> \n" +
				"    <title>DbxTune - Db2 Execution Plan</title> \n" +
				"    <meta http-equiv='Cache-Control' content='no-cache, no-store, must-revalidate' /> \n" +
				"    <meta http-equiv='Pragma' content='no-cache' /> \n" +
				"    <meta http-equiv='Expires' content='0' /> \n" +
				" \n" +
				// jQuery, Bootstrap, dbxcentral.css, dbxcentral.utils.js and the login wiring: as every other DbxCentral page
				HtmlStatic.getUserDefinedContentHead() +

				// jQuery UI: the dialog is draggable and resizable
				HtmlUtils.createCssLinkTag("/scripts/jquery/ui/1.14.2/themes/smoothness/jquery-ui.css") +
				HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery-ui.min.js") +
				HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery.ui.touch-punch.min.js") +

				// The renderer. dbxShowplanGraph.js is the layout code (and the colours) it shares with the other renderers, so it comes first
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanGraph.js") +
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanDb2.js") +
				HtmlUtils.createJsScriptTag("/scripts/panzoom/4.6.2/panzoom.min.js") +

				// Table Information styles + LLM Optimization Advice / LLM Prompt Preview sections of the dialog
				HtmlUtils.createCssLinkTag("/scripts/dbxtune/css/dbxTableInfo.css") +
				"    <script src='/scripts/marked/18.0.14/marked.min.js'></script> \n" +
				"    <script src='/scripts/dompurify/3.4.16/purify.min.js'></script> \n" +
				"    <script src='/scripts/dbxtune/js/dbxLlmAdvice.js'></script> \n" +

				// The SQL Text section of the dialog: syntax colours and "Format SQL"
				HtmlUtils.createCssLinkTag("/scripts/prism/prism-1.30.0.css") +
				HtmlUtils.createJsScriptTag("/scripts/prism/prism-1.30.0.js") +
				HtmlUtils.createJsScriptTag("/scripts/sql-formatter/15.9.0/sql-formatter.min.js") +
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxSqlFormat.js") +

				// The unified dialog (showOracleShowplanDialog with dbVendor 'DB2/') + shared example plans & state manager
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplan.js") +
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanExamples.js") +
				"</head> \n" +
				" \n" +
				"<body> \n" +
				HtmlStatic.getHtmlNavbar(PageSection.Tools, "<li class='nav-item'><a class='nav-link' href='/showplan/'>All Showplan Viewers</a></li>", true) +

				"    <div class='container-fluid px-4 py-3' style='max-width: 960px;'> \n" +
				"      <h2>Db2 Execution Plan Viewer</h2> \n" +
				"      <p class='text-muted'>Paste the output of <code>db2exfmt</code>, or the plan that Db2Tune recorded (the <code>EXEC_PLAN</code> column of the 'Active Statements' tab: the explain tables after <code>EXPLAIN_FROM_SECTION</code>, as JSON), and press <b>Show Plan</b>. The plan is drawn in your browser: it is only sent to the server if you open Table Information or an LLM section.</p> \n" +
				"      <div class='card shadow-sm'> \n" +
				"        <div class='card-body'> \n" +
				"          <form id='showplan-form' action='/showplan/db2' method='post'> \n" +
				"            <div class='row g-2'> \n" +
				"              <div class='col-md-4 mb-2'> \n" +
				"                <label for='srv' class='mb-1 text-muted' style='font-size:0.85em;'>At Server Name (optional)</label> \n" +
				"                <input type='text' class='form-control form-control-sm' id='srv' name='srv' list='db2-showplan-srv-datalist' placeholder='e.g. PROD_DB2_01' autocomplete='off'> \n" +
				"                <datalist id='db2-showplan-srv-datalist'></datalist> \n" +
				"              </div> \n" +
				"              <div class='col-md-4 mb-2'> \n" +
				"                <label for='dbname' class='mb-1 text-muted' style='font-size:0.85em;'>Schema Name (optional)</label> \n" +
				"                <input type='text' class='form-control form-control-sm' id='dbname' name='dbname' placeholder='e.g. DB2INST1'> \n" +
				"              </div> \n" +
				"            </div> \n" +
				"            <p class='text-muted' style='font-size:0.8em;margin-top:-4px;'>Fill these in (with an actively-monitored DbxTune server) to also get live Table Information and DDL-enriched LLM advice &mdash; leave blank to just view the diagram.</p> \n" +
				"            <div class='mb-2 d-flex flex-wrap align-items-center gap-1'> \n" +
				"              <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('db2-showplan-file-input').click();\">&#128194; Load from File</button> \n" +
				"              <input type='file' id='db2-showplan-file-input' accept='.txt,.json,.exfmt,.log,.out' style='display:none'> \n" +
				"              <span id='db2-showplan-examples-mount'></span> \n" +
				"              <span class='text-muted' style='font-size:0.8em;margin-left:6px;'>or drag &amp; drop a file onto the text area below</span> \n" +
				"            </div> \n" +
				"            <textarea class='form-control mb-3' id='plan' name='plan' rows='20' wrap='off' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the output of db2exfmt (the whole file, or just the Access Plan tree), or the plan JSON of Db2Tune ({\"planFormat\":\"db2-explain-tables-1\", ...})'></textarea> \n" +
				"            <details id='db2-showplan-sqltext-details' class='mb-3'> \n" +
				"              <summary id='db2-showplan-sqltext-summary' class='text-muted' style='cursor:pointer;font-size:0.85em;'>SQL Text (optional)</summary> \n" +
				"              <p class='text-muted' style='font-size:0.8em;margin-top:6px;'>Only needed to show another text than the one in the plan (the plan usually already has the statement Db2 explained).</p> \n" +
				"              <textarea class='form-control' id='sql' name='sql' rows='6' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the SQL statement here (optional)...'></textarea> \n" +
				"            </details> \n" +
				"            <button type='submit' class='btn btn-primary'>Show Plan</button> \n" +
				"            <button type='button' id='db2-showplan-clear-btn' class='btn btn-outline-secondary ms-2' title='Clear all input fields and saved draft'>Clear</button> \n" +
				"            <span id='db2-showplan-paste-msg' class='ms-2' style='font-size:0.85em;color:#b45309;'></span> \n" +
				"          </form> \n" +
				"        </div> \n" +
				"      </div> \n" +

				// How to get a plan
				"      <div class='card shadow-sm mt-3'> \n" +
				"        <div class='card-body' style='font-size:0.85em;'> \n" +
				"          <h6>Where the plans come from</h6> \n" +
				"          <p class='mb-1'>Db2Tune gets the plan of a statement that has run for a while (5 seconds, the tab 'Active Statements', column <code>EXEC_PLAN</code>) with <code>EXPLAIN_FROM_SECTION</code>: the plan Db2 really uses, from the package cache. "
				                     + "It needs the explain tables in the schema of the collector's login, and EXECUTE on the procedure (see <code>DbmsSetup/db2.txt</code>):</p> \n" +
				"          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>CALL SYSPROC.SYSINSTALLOBJECTS('EXPLAIN', 'C', 'USERSPACE1', '&lt;collector login&gt;');\nGRANT EXECUTE ON PROCEDURE SYSPROC.EXPLAIN_FROM_SECTION TO ROLE DBXTUNE_MON;</pre> \n" +
				"          <p class='mb-1'>The Daily Summary Report links its plans here (Top SQL: 'View Execution Plan').</p> \n" +
				"          <p class='mb-1'>Any plan can be formatted with <code>db2exfmt</code> (the whole output can be pasted: the Plan Details, the objects and the statements are read too):</p> \n" +
				"          <pre class='mb-0' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>db2 \"explain plan for &lt;statement&gt;\"\ndb2exfmt -d &lt;database&gt; -1 -o plan.txt</pre> \n" +
				"        </div> \n" +
				"      </div> \n" +
				"    </div> \n" +
				" \n" +
				"    <script> \n" +
				"        (function () { \n" +
				"            var initialPost = " + (StringUtil.hasValue(plan)
					? "{\n"
						+ "                plan:         '" + StringEscapeUtils.escapeEcmaScript(plan) + "',\n"
						+ "                sql:          '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(sql         , "")) + "',\n"
						+ "                srv:          '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(srv         , "")) + "',\n"
						+ "                dbname:       '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbname      , "")) + "',\n"
						+ "                dbmsVersion:  '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbmsVersion , "")) + "',\n"
						+ "                workloadData: '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(workloadData, "")) + "',\n"
						+ "                savedContext: '" + StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(savedContext, "")) + "'\n"
						+ "            }"
					: "null") + "; \n" +
				"            DbxShowplanExamples.initPageState({ \n" +
				"                vendor:         'db2', \n" +
				"                detailsId:      'db2-showplan-sqltext-details', \n" +
				"                summaryId:      'db2-showplan-sqltext-summary', \n" +
				"                msgId:          'db2-showplan-paste-msg', \n" +
				"                fileInputId:    'db2-showplan-file-input', \n" +
				"                exampleMountId: 'db2-showplan-examples-mount', \n" +
				"                srvDatalistId:  'db2-showplan-srv-datalist', \n" +
				"                clearBtnId:     'db2-showplan-clear-btn', \n" +
				"                hasEmbeddedSql: function (planText) { \n" +
				"                    return /\"statementText\"\\s*:\\s*\"[^\"]*\\S[^\"]*\"/i.test(planText || '') || /^\\s*Original Statement:/mi.test(planText || ''); \n" +
				"                }, \n" +
				"                openDialog:     function (planText, sqlText, meta) { \n" +
				"                    showOracleShowplanDialog(planText, sqlText, '', Object.assign({ dbVendor: 'DB2/' }, meta || {})); \n" +
				"                }, \n" +
				"                initialPost:    initialPost \n" +
				"            }); \n" +
				"        })(); \n" +
				"    </script> \n" +
				HtmlStatic.getJavaScriptAtEnd(true) +
				"</body> \n" +
				" \n" +
				"</html> \n" +
				"";
		return str;
	}
}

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
 * The Oracle Execution Plan Viewer page: <code>/showplan/oracle</code>
 * <p>
 * The plan is the TEXT that DBMS_XPLAN prints (DISPLAY_CURSOR, DISPLAY). It is parsed and drawn in
 * the browser by <code>dbxShowplanOracle.js</code>, in the dialog that <code>dbxShowplan.js</code> holds: the same
 * dialog the 'Active Statements' panel of an Oracle server opens.
 * <ul>
 *   <li>GET: a form to paste a plan into. The button opens the dialog with what was pasted, without a round trip to the server
 *       (the plan only leaves the browser when the user opens one of the LLM sections of the dialog).</li>
 *   <li>POST (plan, sql): the same page, with the dialog opened on the plan that was posted. This is how the
 *       "Open in External Window" button of the dialog hands its plan over.</li>
 * </ul>
 */
public class ShowplanOracleServlet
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

		// Optional, from "Open in External Window" of the dialog and from the links in a Daily Summary Report: where the plan came from.
		// With 'srv' the dialog can ask that server's collector for Table Information (also what the LLM is told about the tables)
		String srv          = request.getParameter("srv");
		String dbname       = request.getParameter("dbname");       // the container (PDB), can be empty
		String dbmsVersion  = request.getParameter("dbmsVersion");  // recorded by the Daily Summary Report
		String workloadData = request.getParameter("workloadData"); // execution statistics of the statement, from the same report
		String savedContext = request.getParameter("savedContext"); // from a saved LLM request

		if (_logger.isDebugEnabled())
			_logger.debug("/showplan/oracle: received request from: remoteHost='" + request.getRemoteHost() + "', remoteAddr='" + request.getRemoteAddr() + "', remoteUser='" + request.getRemoteUser() + "'.");

		if (StringUtil.isNullOrBlank(plan))
		{
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Expecting an Oracle execution plan (the text DBMS_XPLAN prints) in the parameter 'plan', but it was empty.");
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
	 * @param plan          the text of DBMS_XPLAN to open the dialog with, or null: just the form
	 * @param sql           the SQL statement of the plan, or null (DBMS_XPLAN.DISPLAY_CURSOR prints it above the plan, and that is used then)
	 * @param srv           the DbxTune server name the plan came from, or null (a pasted plan)
	 * @param dbname        the container (PDB) the statement ran in, or null
	 * @param dbmsVersion   the Oracle version a report recorded, or null (then the dialog reads it from the collector of 'srv')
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
				"    <title>DbxTune - Oracle Execution Plan</title> \n" +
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

				// The renderer. dbxShowplanGraph.js is the layout code it shares with the ASE and SQL Server renderers, so it comes first
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanGraph.js") +
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanOracle.js") +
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

				// The dialog itself: showOracleShowplanDialog() + shared example plans & state manager
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplan.js") +
				HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanExamples.js") +
				"</head> \n" +
				" \n" +
				"<body> \n" +
				HtmlStatic.getHtmlNavbar(PageSection.Tools, "<li class='nav-item'><a class='nav-link' href='/showplan/'>All Showplan Viewers</a></li>", true) +

				"    <div class='container-fluid px-4 py-3' style='max-width: 960px;'> \n" +
				"      <h2>Oracle Execution Plan Viewer</h2> \n" +
				"      <p class='text-muted'>Paste the text that <code>DBMS_XPLAN</code> prints (or a SQL Monitor report) and press <b>Show Plan</b>. The plan is drawn in your browser: it is only sent to the server if you open Table Information or one of the LLM sections of the dialog.</p> \n" +
				"      <div class='card shadow-sm'> \n" +
				"        <div class='card-body'> \n" +
				"          <form id='showplan-form' action='/showplan/oracle' method='post'> \n" +
				"            <div class='row g-2'> \n" +
				"              <div class='col-md-4 mb-2'> \n" +
				"                <label for='srv' class='mb-1 text-muted' style='font-size:0.85em;'>At Server Name (optional)</label> \n" +
				"                <input type='text' class='form-control form-control-sm' id='srv' name='srv' list='ora-showplan-srv-datalist' placeholder='e.g. PROD_ORA_01' autocomplete='off'> \n" +
				"                <datalist id='ora-showplan-srv-datalist'></datalist> \n" +
				"              </div> \n" +
				"              <div class='col-md-4 mb-2'> \n" +
				"                <label for='dbname' class='mb-1 text-muted' style='font-size:0.85em;'>Container / PDB (optional)</label> \n" +
				"                <input type='text' class='form-control form-control-sm' id='dbname' name='dbname' placeholder='e.g. FREEPDB1'> \n" +
				"              </div> \n" +
				"            </div> \n" +
				"            <p class='text-muted' style='font-size:0.8em;margin-top:-4px;'>Fill these in (with an actively-monitored DbxTune server) to also get live Table Information and DDL-enriched LLM advice &mdash; leave blank to just view the diagram.</p> \n" +
				"            <div class='mb-2 d-flex flex-wrap align-items-center gap-1'> \n" +
				"              <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('ora-showplan-file-input').click();\">&#128194; Load from File</button> \n" +
				"              <input type='file' id='ora-showplan-file-input' accept='.txt,.log,.lst,.out' style='display:none'> \n" +
				"              <span id='ora-showplan-examples-mount'></span> \n" +
				"              <span class='text-muted' style='font-size:0.8em;margin-left:6px;'>or drag &amp; drop a file onto the text area below</span> \n" +
				"            </div> \n" +
				"            <textarea class='form-control mb-3' id='plan' name='plan' rows='20' wrap='off' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the output of DBMS_XPLAN or REPORT_SQL_MONITOR here...'></textarea> \n" +
				"            <details id='ora-showplan-sqltext-details' class='mb-3'> \n" +
				"              <summary id='ora-showplan-sqltext-summary' class='text-muted' style='cursor:pointer;font-size:0.85em;'>SQL Text (optional)</summary> \n" +
				"              <p class='text-muted' style='font-size:0.8em;margin-top:6px;'>Only needed when the plan text does not hold the statement: <code>DISPLAY_CURSOR</code> and SQL Monitor print it above the plan, <code>EXPLAIN PLAN</code> + <code>DISPLAY</code> does not.</p> \n" +
				"              <textarea class='form-control' id='sql' name='sql' rows='6' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the SQL statement here (optional)...'></textarea> \n" +
				"            </details> \n" +
				"            <button type='submit' class='btn btn-primary'>Show Plan</button> \n" +
				"            <button type='button' id='ora-showplan-clear-btn' class='btn btn-outline-secondary ms-2' title='Clear all input fields and saved draft'>Clear</button> \n" +
				"            <span id='ora-showplan-paste-msg' class='ms-2' style='font-size:0.85em;color:#b45309;'></span> \n" +
				"          </form> \n" +
				"        </div> \n" +
				"      </div> \n" +

				// How to get a plan text: the question of everyone who is not an Oracle DBA
				"      <div class='card shadow-sm mt-3'> \n" +
				"        <div class='card-body' style='font-size:0.85em;'> \n" +
				"          <h6>How to get the plan text</h6> \n" +
				"          <p class='mb-1'>The plan of a statement that <b>is in the shared pool</b> (it has run, or is running). The SQL_ID is in <code>V$SESSION</code> and <code>V$SQL</code>, and in the Active Statements and SQL Statistics of OracleTune:</p> \n" +
				"          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>select * from table(DBMS_XPLAN.DISPLAY_CURSOR('&lt;sql_id&gt;', null, 'TYPICAL'));</pre> \n" +
				"          <p class='mb-1'>The plan of the statement <b>you just ran</b> in this session, with what it really did (rows, time, buffers per operation). The statement needs the hint <code>/*+ gather_plan_statistics */</code>, or the session <code>STATISTICS_LEVEL = ALL</code>; in SQL*Plus also <code>set serveroutput off</code>:</p> \n" +
				"          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>select * from table(DBMS_XPLAN.DISPLAY_CURSOR(null, null, 'ALLSTATS LAST'));</pre> \n" +
				"          <p class='mb-1'>The plan the optimizer <b>would</b> use, without running the statement:</p> \n" +
				"          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>explain plan for &lt;statement&gt;;\nselect * from table(DBMS_XPLAN.DISPLAY);</pre> \n" +
				"          <p class='mb-2 text-muted'>These need no extra license from Oracle. <code>DBMS_XPLAN.DISPLAY_AWR</code> and SQL Monitor reports do (the Diagnostics Pack and the Tuning Pack).</p> \n" +
				"          <p class='mb-1'>A <b>SQL Monitor report</b> can be pasted too, if you have one (the TEXT report, not the HTML or ACTIVE one). It is the plan of one execution with what it really did and where its time went, also while the statement is still running. <b>Only for a database that is licensed for the Tuning Pack</b>:</p> \n" +
				"          <pre class='mb-0' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>select DBMS_SQLTUNE.REPORT_SQL_MONITOR(sql_id =&gt; '&lt;sql_id&gt;', type =&gt; 'TEXT', report_level =&gt; 'ALL') from DUAL;</pre> \n" +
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
				"                vendor:         'oracle', \n" +
				"                detailsId:      'ora-showplan-sqltext-details', \n" +
				"                summaryId:      'ora-showplan-sqltext-summary', \n" +
				"                msgId:          'ora-showplan-paste-msg', \n" +
				"                fileInputId:    'ora-showplan-file-input', \n" +
				"                exampleMountId: 'ora-showplan-examples-mount', \n" +
				"                srvDatalistId:  'ora-showplan-srv-datalist', \n" +
				"                clearBtnId:     'ora-showplan-clear-btn', \n" +
				"                hasEmbeddedSql: function (planText) { \n" +
				"                    return /^\\s*(?:SQL_ID\\s+\\S|EXPLAINED SQL STATEMENT:|EXPLAIN PLAN FOR\\s|SQL Text\\s*$)/mi.test(planText || ''); \n" +
				"                }, \n" +
				"                openDialog:     function (planText, sqlText, meta) { \n" +
				"                    showOracleShowplanDialog(planText, sqlText, '', meta || {}); \n" +
				"                }, \n" +
				"                initialPost:    initialPost \n" +
				"            }); \n" +
				"        })(); \n" +
				"    </script> \n";

		str += "" +
				HtmlStatic.getJavaScriptAtEnd(true) +
				"</body> \n" +
				" \n" +
				"</html> \n" +
				"";
		return str;
	}
}

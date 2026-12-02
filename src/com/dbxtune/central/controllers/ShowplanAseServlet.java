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

import com.dbxtune.cache.XmlPlanAseUtils;
import com.dbxtune.central.controllers.HtmlStatic.PageSection;
import com.dbxtune.utils.HtmlUtils;
import com.dbxtune.utils.StringUtil;


public class ShowplanAseServlet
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
	 * Uniform ASE Showplan Viewer page for GET (plain paste form, sessionStorage draft restore,
	 * or URL fragment {@code #plan=...&sql=...&isXml=...&srv=...&dbname=...}).
	 */
	public static String createHashDrivenOutput()
	{
		return createPage(null, null, null, null, null, null, null, null, null);
	}

	/**
	 * Alias for {@link #createHashDrivenOutput()} kept for binary/source compatibility.
	 */
	public static String createPasteFormOutput()
	{
		return createPage(null, null, null, null, null, null, null, null, null);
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

		String plan           = request.getParameter("plan");
		String sql            = request.getParameter("sql");
		String dbVendor       = request.getParameter("dbVendor");
		String isXml          = request.getParameter("isXml"); // "true"/"false", or unset -> auto-detect client-side
		String srv            = request.getParameter("srv");    // optional - enables live table-info lookups
		String dbname         = request.getParameter("dbname"); // optional - required alongside srv above
		String workloadData   = request.getParameter("workloadData");
		String dbmsVersion    = request.getParameter("dbmsVersion");
		String savedContext   = request.getParameter("savedContext");
		String selectedPlanId = request.getParameter("selectedPlanId");

		if (_logger.isDebugEnabled())
			_logger.debug("/showplan/ase: received request from: remoteHost='" + remoteHost + "', remoteAddr='" + remoteAddr + "', remotePort='" + remotePort + "', remoteUser='" + remoteUser + "'.");

		String payload = plan;
		if (StringUtil.isNullOrBlank(payload))
		{
			response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Expecting an ASE Showplan (either 'show_cached_plan_in_xml' XML or classic 'sp_showplan' text) as Payload, but an empty string was sent.");
			return;
		}

		String formattedOutput = createShowplanOutput(payload, sql, dbVendor, isXml, srv, dbname, workloadData, dbmsVersion, savedContext, selectedPlanId);

		response.setContentType("text/html; charset=UTF-8");
		response.setCharacterEncoding("UTF-8");
		PrintWriter out = response.getWriter();
		out.print(formattedOutput);
		out.flush();
		out.close();
	}


	public static String createShowplanOutput(String payload)
	{
		return createShowplanOutput(payload, null, null, null, null, null);
	}

	public static String createShowplanOutput(String payload, String sql, String dbVendor, String isXml, String srv, String dbname)
	{
		return createShowplanOutput(payload, sql, dbVendor, isXml, srv, dbname, null, null, null);
	}

	public static String createShowplanOutput(String payload, String sql, String dbVendor, String isXml, String srv, String dbname, String workloadData, String dbmsVersion, String savedContext)
	{
		return createShowplanOutput(payload, sql, dbVendor, isXml, srv, dbname, workloadData, dbmsVersion, savedContext, null);
	}

	public static String createShowplanOutput(String payload, String sql, String dbVendor, String isXml, String srv, String dbname, String workloadData, String dbmsVersion, String savedContext, String selectedPlanId)
	{
		return createPage(payload, sql, isXml, srv, dbname, workloadData, dbmsVersion, savedContext, selectedPlanId);
	}

	/**
	 * Builds the uniform ASE Showplan Viewer page (used by both GET and POST).
	 * <p>
	 * When {@code payload} is non-blank (POST from outside), all form fields ({@code plan}, {@code sql},
	 * {@code srv}, {@code dbname}) are populated behind the modal dialog and saved to {@code sessionStorage}
	 * before opening {@code showAseShowplanDialog(...)}, so closing the dialog leaves all inputs intact.
	 */
	public static String createPage(String payload, String sql, String isXml, String srv, String dbname, String workloadData, String dbmsVersion, String savedContext, String selectedPlanId)
	{
		if (payload != null)
			payload = payload.trim();

		// Preserve whether SQL was explicitly supplied vs extracted from the plan itself.
		// Only fill the visible #sql textarea when SQL was explicitly supplied (otherwise
		// the SQL Text summary cleanly shows "already found in the plan"), while still passing
		// the extracted SQL into showAseShowplanDialog() when opening.
		String explicitSql  = stripHtmlWrapper(sql);
		String extractedSql = StringUtil.isNullOrBlank(explicitSql) ? stripHtmlWrapper(extractEmbeddedSqlText(payload)) : "";

		StringBuilder sb = new StringBuilder(12288);
		sb.append("<!DOCTYPE html> \n");
		sb.append("<html lang='en'> \n");
		sb.append(" \n");
		sb.append("<head> \n");
		sb.append("    <meta charset='UTF-8'> \n");
		sb.append("    <meta name='viewport' content='width=device-width, initial-scale=1'> \n");
		sb.append("    <title>DbxTune - ASE Showplan</title> \n");
		sb.append("    <meta http-equiv='Cache-Control' content='no-cache, no-store, must-revalidate' /> \n");
		sb.append("    <meta http-equiv='Pragma' content='no-cache' /> \n");
		sb.append("    <meta http-equiv='Expires' content='0' /> \n");
		sb.append(" \n");

		sb.append(HtmlStatic.getUserDefinedContentHead());
		sb.append(HtmlUtils.createCssLinkTag("/scripts/jquery/ui/1.14.2/themes/smoothness/jquery-ui.css"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery-ui.min.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/jquery/ui/1.14.2/jquery.ui.touch-punch.min.js"));

		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanGraph.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxShowplanAse.js"));
		sb.append(HtmlUtils.createJsScriptTag("/scripts/panzoom/4.6.2/panzoom.min.js"));

		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxSqlTableNames.js"));
		sb.append(HtmlUtils.createCssLinkTag("/scripts/dbxtune/css/dbxTableInfo.css"));
		sb.append("    <script src='/scripts/marked/18.0.14/marked.min.js'></script> \n");
		sb.append("    <script src='/scripts/dompurify/3.4.16/purify.min.js'></script> \n");
		sb.append("    <script src='/scripts/dbxtune/js/dbxLlmAdvice.js'></script> \n");
		sb.append(HtmlUtils.createJsScriptTag("/scripts/dbxtune/js/dbxPlanCompare.js"));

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
		sb.append("      <h2>ASE Showplan Viewer</h2> \n");
		sb.append("      <p class='text-muted'>Paste either a <code>show_cached_plan_in_xml</code> XML plan or a classic <code>sp_showplan</code> text plan below and press <b>Show Plan</b> (the format is auto-detected). The plan is drawn in your browser and is only sent to the server if you open Table Information or an LLM section.</p> \n");
		sb.append("      <div class='card shadow-sm'> \n");
		sb.append("        <div class='card-body'> \n");
		sb.append("          <form id='showplan-form' action='/showplan/ase' method='post'> \n");
		sb.append("            <div class='row g-2'> \n");
		sb.append("              <div class='col-md-4 mb-2'> \n");
		sb.append("                <label for='srv' class='mb-1 text-muted' style='font-size:0.85em;'>At Server Name (optional)</label> \n");
		sb.append("                <input type='text' class='form-control form-control-sm' id='srv' name='srv' list='ase-showplan-srv-datalist' placeholder='e.g. PROD_ASE_01' autocomplete='off'> \n");
		sb.append("                <datalist id='ase-showplan-srv-datalist'></datalist> \n");
		sb.append("              </div> \n");
		sb.append("              <div class='col-md-4 mb-2'> \n");
		sb.append("                <label for='dbname' class='mb-1 text-muted' style='font-size:0.85em;'>Database Name (optional)</label> \n");
		sb.append("                <input type='text' class='form-control form-control-sm' id='dbname' name='dbname' placeholder='e.g. mydb'> \n");
		sb.append("              </div> \n");
		sb.append("            </div> \n");
		sb.append("            <p class='text-muted' style='font-size:0.8em;margin-top:-4px;'>Fill these in (with an actively-monitored DbxTune server) to also get live table size/row-count, an index breakdown, and DDL-enriched LLM advice for the tables this plan touches &mdash; leave blank to just view the diagram.</p> \n");
		sb.append("            <div class='mb-2 d-flex flex-wrap align-items-center gap-1'> \n");
		sb.append("              <button type='button' class='btn btn-outline-secondary btn-sm' onclick=\"document.getElementById('ase-showplan-file-input').click();\">&#128194; Load from File</button> \n");
		sb.append("              <input type='file' id='ase-showplan-file-input' accept='.txt,.xml' style='display:none'> \n");
		sb.append("              <span id='ase-showplan-examples-mount'></span> \n");
		sb.append("              <span class='text-muted' style='font-size:0.8em;margin-left:6px;'>or drag &amp; drop a file onto the text area below</span> \n");
		sb.append("            </div> \n");
		sb.append("            <textarea class='form-control mb-3' id='plan' name='plan' rows='20' wrap='off' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the ASE Showplan (XML or text) here...'></textarea> \n");
		sb.append("            <details id='ase-showplan-sqltext-details' class='mb-3'> \n");
		sb.append("              <summary id='ase-showplan-sqltext-summary' class='text-muted' style='cursor:pointer;font-size:0.85em;'>SQL Text (optional)</summary> \n");
		sb.append("              <p class='text-muted' style='font-size:0.8em;margin-top:6px;'>Paste the SQL statement here if the plan above doesn't already include it &mdash; enables Table Information and LLM Optimization Advice for it.</p> \n");
		sb.append("              <textarea class='form-control' id='sql' name='sql' rows='6' spellcheck='false' style='font-family:monospace;font-size:0.8rem;' placeholder='Paste the SQL statement here (optional)...'></textarea> \n");
		sb.append("            </details> \n");
		sb.append("            <button type='submit' class='btn btn-primary'>Show Plan</button> \n");
		sb.append("            <button type='button' id='ase-showplan-clear-btn' class='btn btn-outline-secondary ms-2' title='Clear all input fields and saved draft'>Clear</button> \n");
		sb.append("            <span id='ase-showplan-paste-msg' class='ms-2' style='font-size:0.85em;color:#b45309;'></span> \n");
		sb.append("          </form> \n");
		sb.append("        </div> \n");
		sb.append("      </div> \n");

		// How to get a plan
		sb.append("      <div class='card shadow-sm mt-3'> \n");
		sb.append("        <div class='card-body' style='font-size:0.85em;'> \n");
		sb.append("          <h6>How to get the plan</h6> \n");
		sb.append("          <p class='mb-1'>The <b>XML plan</b> of a statement that is in the <b>statement cache</b> (ASE 15.7 and later). The SSQLID is in <code>monCachedStatement</code>, and in the Statement Cache Details of AseTune; <code>0</code> as plan id gives all its plans:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>select show_cached_plan_in_xml(&lt;SSQLID&gt;, 0, 0)\ngo</pre> \n");
		sb.append("          <p class='mb-1'>The XML plan of a statement <b>you run</b> in this session, with what it really did (rows, logical/physical I/O per operator). <b>This runs the statement</b>; use <code>set noexec on</code> as well to only get the plan the optimizer would use:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>set plan for show_execio_xml to message on\ngo\n&lt;statement&gt;\ngo\nselect showplan_in_xml(-1)\ngo\nset plan for show_execio_xml off\ngo</pre> \n");
		sb.append("          <p class='mb-1'>The classic <b>text showplan</b> of the statement <b>you run</b>:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>set showplan on\ngo\n&lt;statement&gt;\ngo\nset showplan off\ngo</pre> \n");
		sb.append("          <p class='mb-1'>The text showplan of a statement that <b>is running</b> in another session (the spid is in <code>sp_who</code>, and in the Active Statements of AseTune). Needs <code>sa_role</code>:</p> \n");
		sb.append("          <pre class='mb-2' style='background:var(--sp-bg-code,#f4f4f4);color:var(--sp-text,inherit);padding:6px 8px;border-radius:3px;'>sp_showplan &lt;spid&gt;, null, null, null\ngo</pre> \n");
		sb.append("          <p class='mb-0'>AseTune records both for the running statements (the tab 'Active Statements', columns <code>ShowPlanText</code> and <code>CachedPlanInXml</code>), and the Daily Summary Report links its plans here ('View Execution Plan').</p> \n");
		sb.append("        </div> \n");
		sb.append("      </div> \n");
		sb.append("    </div> \n");
		sb.append(" \n");

		sb.append("    <script> \n");
		sb.append("        (function () { \n");
		sb.append("            function extractAseEmbeddedSql(planText) { \n");
		sb.append("                if (!planText) return ''; \n");
		sb.append("                var bm = '---- BEGIN: SQL Statement Executed'; \n");
		sb.append("                var em = '---- END: SQL Statement Executed'; \n");
		sb.append("                var bi = planText.indexOf(bm); \n");
		sb.append("                if (bi >= 0) { \n");
		sb.append("                    var cs = planText.indexOf('\\n', bi); \n");
		sb.append("                    if (cs >= 0) { \n");
		sb.append("                        var ei = planText.indexOf(em, cs + 1); \n");
		sb.append("                        if (ei >= 0) return planText.substring(cs + 1, ei).trim(); \n");
		sb.append("                    } \n");
		sb.append("                } \n");
		sb.append("                var m = /<text>[\\s\\S]*?<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>[\\s\\S]*?<\\/text>/i.exec(planText); \n");
		sb.append("                if (m && m[1]) return m[1].replace(/^\\s*SQL Text:\\s*/i, '').trim(); \n");
		sb.append("                return ''; \n");
		sb.append("            } \n");
		sb.append("            var fallbackExtractedSql = '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(extractedSql, ""))).append("'; \n");
		sb.append("            var initialPost = ");
		if (StringUtil.hasValue(payload))
		{
			sb.append("{ \n");
			sb.append("                plan:           '").append(StringEscapeUtils.escapeEcmaScript(payload)).append("', \n");
			sb.append("                sql:            '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(explicitSql   , ""))).append("', \n");
			sb.append("                isXml:          ").append(StringUtil.hasValue(isXml) ? ("'" + StringEscapeUtils.escapeEcmaScript(isXml) + "'") : "null").append(", \n");
			sb.append("                srv:            '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(srv           , ""))).append("', \n");
			sb.append("                dbname:         '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbname        , ""))).append("', \n");
			sb.append("                workloadData:   '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(workloadData  , ""))).append("', \n");
			sb.append("                dbmsVersion:    '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(dbmsVersion   , ""))).append("', \n");
			sb.append("                savedContext:   '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(savedContext  , ""))).append("', \n");
			sb.append("                selectedPlanId: '").append(StringEscapeUtils.escapeEcmaScript(StringUtil.nullToValue(selectedPlanId, ""))).append("' \n");
			sb.append("            }; \n");
		}
		else
		{
			sb.append("null; \n");
		}
		sb.append("            DbxShowplanExamples.initPageState({ \n");
		sb.append("                vendor:         'ase', \n");
		sb.append("                detailsId:      'ase-showplan-sqltext-details', \n");
		sb.append("                summaryId:      'ase-showplan-sqltext-summary', \n");
		sb.append("                msgId:          'ase-showplan-paste-msg', \n");
		sb.append("                fileInputId:    'ase-showplan-file-input', \n");
		sb.append("                exampleMountId: 'ase-showplan-examples-mount', \n");
		sb.append("                srvDatalistId:  'ase-showplan-srv-datalist', \n");
		sb.append("                clearBtnId:     'ase-showplan-clear-btn', \n");
		sb.append("                hasEmbeddedSql: function (planText) { \n");
		sb.append("                    return (planText || '').indexOf('---- BEGIN: SQL Statement Executed') >= 0 || /<text>[\\s\\S]*?<!\\[CDATA\\[/i.test(planText || ''); \n");
		sb.append("                }, \n");
		sb.append("                openDialog:     function (plan, sqlText, meta) { \n");
		sb.append("                    var explicitIsXml = meta ? meta.isXml : null; \n");
		sb.append("                    var isXmlVal; \n");
		sb.append("                    if (explicitIsXml === 'true' || explicitIsXml === true) isXmlVal = true; \n");
		sb.append("                    else if (explicitIsXml === 'false' || explicitIsXml === false) isXmlVal = false; \n");
		sb.append("                    else isXmlVal = /(?:<\\?xml\\b|<query(?:\\s|>))/i.test(plan); \n");
		sb.append("                    var effectiveSql = (sqlText && sqlText.trim()) ? sqlText : (extractAseEmbeddedSql(plan) || (initialPost && plan === initialPost.plan ? fallbackExtractedSql : '')); \n");
		sb.append("                    showAseShowplanDialog(plan, effectiveSql, isXmlVal, '', { \n");
		sb.append("                        srv:            (meta && meta.srv)            || '', \n");
		sb.append("                        dbname:         (meta && meta.dbname)         || '', \n");
		sb.append("                        workloadData:   (meta && meta.workloadData)   || '', \n");
		sb.append("                        dbmsVersion:    (meta && meta.dbmsVersion)    || '', \n");
		sb.append("                        savedContext:   (meta && meta.savedContext)   || '', \n");
		sb.append("                        selectedPlanId: (meta && meta.selectedPlanId) || '' \n");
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

	/**
	 * Pulls the statement text out from between the "---- BEGIN: SQL Statement Executed ----" /
	 * "---- END: SQL Statement Executed ----" markers a classic sp_showplan text capture often
	 * carries right before its "QUERY PLAN FOR STATEMENT" tree - or null if the markers aren't
	 * present (e.g. an XML plan, or a text plan captured without them).
	 */
	private static String extractEmbeddedSqlText(String planText)
	{
		if (StringUtil.isNullOrBlank(planText))
			return null;

		String beginMarker = "---- BEGIN: SQL Statement Executed";
		String endMarker   = "---- END: SQL Statement Executed";

		int beginIdx = planText.indexOf(beginMarker);
		if (beginIdx >= 0)
		{
			int contentStart = planText.indexOf('\n', beginIdx);
			if (contentStart >= 0)
			{
				contentStart++; // skip past the newline itself
				int endIdx = planText.indexOf(endMarker, contentStart);
				if (endIdx >= 0)
				{
					String sql = planText.substring(contentStart, endIdx).trim();
					if (StringUtil.hasValue(sql))
						return sql;
				}
			}
		}

		// Also extract embedded SQL from ASE show_cached_plan_in_xml <text><![CDATA[SQL Text: ...]]></text>
		if (planText.contains("<![CDATA["))
		{
			String xmlSql = XmlPlanAseUtils.getSqlStatement(planText);
			if (StringUtil.hasValue(xmlSql))
				return xmlSql;
		}

		return null;
	}

	/**
	 * AseConnectionUtils.getShowplan() is called with addHtmlTags=true, which wraps its captured
	 * text in "&lt;html&gt;Showplan:&lt;pre&gt;...&lt;/pre&gt;&lt;/html&gt;" - that capture can end
	 * up feeding a "sql" field too (not just the plan itself), same root cause already worked around
	 * for the modal dialog's SQL Text field (_aseStripHtmlWrapper() in dbxShowplan.js). Applied here
	 * unconditionally (a no-op if the wrapper isn't present) rather than only for one of the two
	 * possible sources of {@code sql} (explicit param vs. extracted from the plan), since both are
	 * exposed to the same contamination.
	 */
	private static String stripHtmlWrapper(String text)
	{
		if (StringUtil.isNullOrBlank(text))
			return text;
		return text.replaceFirst("(?is)^.*?<pre>", "").replaceFirst("(?is)</pre>.*$", "");
	}
}

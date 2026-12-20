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
package com.dbxtune.pcs.report.content;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterController;
import com.dbxtune.central.controllers.SpaceForecastServlet;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.DictCompression;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.DailySummaryReportFactory;
import com.dbxtune.pcs.report.content.ReportChartTimeSeriesStackedBar.TopGroupCountReport;
import com.dbxtune.sql.SqlParserUtils;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.ddl.model.Index;
import com.dbxtune.sql.ddl.model.Table;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.CountingWriter;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.HtmlQueryString;
import com.dbxtune.utils.HttpUtils;
import com.dbxtune.utils.SpaceForecast;
import com.dbxtune.utils.SqlUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.SpaceForecast.SpaceForecastResult;
import com.dbxtune.utils.SpaceForecast.SpaceForecastResult.SpaceType;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;
import com.fasterxml.jackson.databind.ObjectMapper;

public abstract class ReportEntryAbstract
implements IReportEntry
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String  PROPKEY_TOP_STATEMENTS_ONLY_LIST_OBJECTS_IN_CURRENT_DATABASE = "DailySummaryReport.top.statements.onlyListObjectsInCurrentDatabase";
	public static final boolean DEFAULT_TOP_STATEMENTS_ONLY_LIST_OBJECTS_IN_CURRENT_DATABASE = true;

	public static final String  PROPKEY_TABLE_INFO_DETAILS_OPEN = "DailySummaryReport.TableInfo.details.open";
	public static final boolean DEFAULT_TABLE_INFO_DETAILS_OPEN = false;

	public static final String  PROPKEY_DSR_QUERY_TIMEOUT_IN_SEC = "DailySummaryReport.queryTimeoutInSec";
	public static final int     DEFAULT_DSR_QUERY_TIMEOUT_IN_SEC = 60 * 15; // 15 Minutes
	
	@PropDoc(level = Level.ADVANCED, unit = "characters", desc = "Table information texts (DDL, columns, sp_help like text) in the report's table details are truncated after this length. 0 = no limit.")
	public static final String  PROPKEY_DSR_DDL_MAX_LEN_TABLE   = "DailySummaryReport.ddl.maxlen.table";
	public static final int     DEFAULT_DSR_DDL_MAX_LEN_TABLE   = 8192; // the sp_help like texts (Table Info), not SQL Text. ASE + SQL Server show DDL made from it (much smaller)

	@PropDoc(level = Level.ADVANCED, unit = "characters", desc = "Trigger texts in the report's table details are truncated after this length. 0 = no limit.")
	public static final String  PROPKEY_DSR_DDL_MAX_LEN_TRIGGER = "DailySummaryReport.ddl.maxlen.trigger";
	public static final int     DEFAULT_DSR_DDL_MAX_LEN_TRIGGER = 4096;

	
	private   Exception _problemEx;
	private   String    _problemMsg;
	private   List<String> _warningMsgList;
	private   List<String> _infoMsgList;
	protected DailySummaryReportAbstract _reportingInstance;
	private   String _disabledReason; 
	
	private   MessageType _currentMessageType;

	private   long _execTime;
	private   long _execStartTime;
	private   long _execEndTime;
	
	private boolean _collapsedHeader = false;
	
	private int _dsrQueryTimeoutInSec = -1;

	public int getDdlMaxLengthTable()   { return Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_DSR_DDL_MAX_LEN_TABLE  , DEFAULT_DSR_DDL_MAX_LEN_TABLE  ); }
	public int getDdlMaxLengthTrigger()	{ return Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_DSR_DDL_MAX_LEN_TRIGGER, DEFAULT_DSR_DDL_MAX_LEN_TRIGGER); }

	@Override public void setDsrQueryTimeoutInSec(int seconds) { _dsrQueryTimeoutInSec = seconds;}
	@Override public int  getDsrQueryTimeoutInSec()            { return _dsrQueryTimeoutInSec < 0 ? getDsrQueryTimeoutInSecDefault() : _dsrQueryTimeoutInSec; }
	@Override public int  getDsrQueryTimeoutInSecDefault()     { return Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_DSR_QUERY_TIMEOUT_IN_SEC, DEFAULT_DSR_QUERY_TIMEOUT_IN_SEC); }
	
	@Override public void setExecTime(long ms) { _execTime = ms;}
	@Override public void setExecStartTime()   { _execStartTime = System.currentTimeMillis(); }
	@Override public void setExecEndTime()     { _execEndTime   = System.currentTimeMillis(); setExecTime(_execEndTime - _execStartTime); }

	@Override public long getExecTime()        { return _execTime; }
	@Override public long getExecStartTime()   { return _execStartTime; }
	@Override public long getExecEndTime()     { return _execEndTime; }

	@Override public boolean isMinimalMessageType() { return MessageType.MINIMAL_MESSAGE.equals(getCurrentMessageType()); }
	@Override public boolean isShortMessageType()   { return MessageType.SHORT_MESSAGE  .equals(getCurrentMessageType()); }
	@Override public boolean isFullMessageType()    { return MessageType.FULL_MESSAGE   .equals(getCurrentMessageType()); }
	@Override public void setCurrentMessageType(MessageType messageType) { _currentMessageType = messageType; }
	@Override public MessageType getCurrentMessageType() { return _currentMessageType; }

	@Override public boolean isCollapsedHeader() { return _collapsedHeader; }
	@Override public IReportEntry withCollapsedHeader(boolean collapsedHeader) { _collapsedHeader = collapsedHeader; return this;}
	
//	private Timestamp _reportBeginTime = null;
//	private Timestamp _reportEndTime   = null;
//	
//	public Timestamp getReportBeginTime() { return _reportBeginTime; }
//	public Timestamp getReportEndTime()   { return _reportEndTime; }
//
//	public void setReportBeginTime(Timestamp ts) { _reportBeginTime = ts; }
//	public void setReportEndTime  (Timestamp ts) { _reportEndTime   = ts; }

	public ReportEntryAbstract(DailySummaryReportAbstract reportingInstance)
	{
		_reportingInstance = reportingInstance;
	}

	public boolean hasReportingInstance()
	{
		return _reportingInstance != null;
	}

	public DailySummaryReportAbstract getReportingInstance()
	{
		return _reportingInstance;
	}

	public boolean isWindows()
	{
		return getReportingInstance().isWindows();
//		String dbmsVerStr = getReportingInstance().getDbmsVersionStr();
//		if (StringUtil.hasValue(dbmsVerStr))
//		{
//			if (dbmsVerStr.contains("Windows"))
//			{
//				return true;
//			}
//		}
//		return false;
	}

	@Override
	public boolean isEnabled()
	{
		String  key          = getIsEnabledConfigKeyName();
		boolean defaultValue = DailySummaryReportFactory.DEFAULT_isReportEntryEnabled;

		return Configuration.getCombinedConfiguration().getBooleanProperty(key, defaultValue);
	}
	@Override
	public String getIsEnabledConfigKeyName()
	{
		String key = DailySummaryReportFactory.PROPKEY_isReportEntryEnabled;

		key = key.replace("<ENTRY-NAME>", this.getClass().getSimpleName());
		
		return key;
	}
	@Override
	public boolean canBeDisabled()
	{
		return true;
	}
	
	@Override
	public String getDisabledReason()
	{
		return _disabledReason;
	}
	public void setDisabledReason(String reason)
	{
		_disabledReason = reason;
	}

//	@Override
//	public boolean hasShortMessageText()
//	{
//		return false;
//	}
//
//	@Override
//	public void writeShortMessageText(Writer w)
//	{
//	}

	public static class ReportEntryTableStringRenderer 
	implements ResultSetTableModel.TableStringRenderer
	{
		@Override
		public String tagThAttr(ResultSetTableModel rstm, int col, String colName, boolean nowrapPreferred)
		{
			String attr = ResultSetTableModel.TableStringRenderer.super.tagThAttr(rstm, col, colName, nowrapPreferred);

			if ("Sparklines".equalsIgnoreCase(colName))
			{
				// This is to make the "Sparklines" columns not to *shrink* in Outlook Mail (since it uses "Word" to render HTML)
//				attr = "class='sparkline-td'";                  // did NOT work; This class has "width: 1100;" but only for outlook "<!--[if mso]>...<![endif]-->"
//				attr = "width='1100'";                          // This is the best so far but it breaks IOS a bit, Outloook=OK, Chrome=OK, iPhone=Leaves a gap (to big for being 100% OK)
//				attr = "mso-width='1100'";                      // did NOT work at all
				attr = "style='width:1100;'";                   // BEST <<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<
//				attr = "mso-width-alt='1100'";                  // 
//				attr = "style='mso-width-alt:1100;'";           // did NOT work at all
//				attr = "<!--[if mso]>width='1100'<![endif]-->"; // This did NOT work... possibly I can try: "\n<!--[if mso]>\nwidth='1100'\n<![endif]-->\n" ... but does ALL the HTML Browsers accept that ???
//				attr = "\n"                                     // Width... but only for MS Outlook (this left some strange chars in Outlook)
//						+ "<!--[if mso]>\n"
//						+ "width='1100'\n"
//						+ "<![endif]-->\n";
			}

			return attr;
		}

		@Override
		public String tagTdAttr(ResultSetTableModel rstm, int row, int col, String colName, Object objVal, String strVal, boolean nowrapPreferred)
		{
			String attr = ResultSetTableModel.TableStringRenderer.super.tagTdAttr(rstm, row, col, colName, objVal, strVal, nowrapPreferred);

			if ("Sparklines".equalsIgnoreCase(colName))
			{
				// This is to make the "Sparklines" columns not to *shrink* in Outlook Mail (since it uses "Word" to render HTML)
//				attr = "class='sparkline-td'";                  // did NOT work; This class has "width: 1100;" but only for outlook "<!--[if mso]>...<![endif]-->"
//				attr = "width='1100'";                          // This is the best so far but it breaks IOS a bit, Outloook=OK, Chrome=OK, iPhone=Leaves a gap (to big for being 100% OK)
//				attr = "mso-width='1100'";                      // did NOT work at all
				attr = "style='width:1100;'";                   // BEST <<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<
//				attr = "mso-width-alt='1100'";                  // 
//				attr = "style='mso-width-alt:1100;'";           // did NOT work at all
//				attr = "<!--[if mso]>width='1100'<![endif]-->"; // This did NOT work... possibly I can try: "\n<!--[if mso]>\nwidth='1100'\n<![endif]-->\n" ... but does ALL the HTML Browsers accept that ???
//				attr = "\n"                                     // Width... but only for MS Outlook (this left some strange chars in Outlook)
//						+ "<!--[if mso]>\n"
//						+ "width='1100'\n"
//						+ "<![endif]-->\n";
			}

			return attr;
		}
		
		@Override
		public String cellValue(ResultSetTableModel rstm, int row, int col, String colName, Object objVal, String strVal)
		{
			return ResultSetTableModel.TableStringRenderer.super.cellValue(rstm, row, col, colName, objVal, strVal);
		}

		@Override
		public String cellToolTip(ResultSetTableModel rstm, int row, int col, String colName, Object objVal, String strVal)
		{
			if (objVal instanceof Number && objVal != null && colName != null)
			{
				if (colName.indexOf("Time") != -1 || colName.indexOf("_ms") != -1 || colName.indexOf("Ms") != -1 )
				{
					return TimeUtils.msToTimeStrDHMS(((Number)objVal).longValue());
				}
			}
			return null;
		}
	}
	
	/**
	 * Produce a String looking like '&lt;code>tab1&gt;/code&gt;, &lt;code>tab2&gt;/code&gt;, &lt;code>tab3&gt;/code&gt;'
	 * @param tableList A list of (table) names
	 * @return
	 */
	public String listToHtmlCode(Collection<String> tableList)
	{
		String out = "";
		String comma = "";
		for (String table : tableList)
		{
			out += comma + "<code>" + table + "</code>";
			comma = ", ";
		}
		return out;
	}
	/**
	 * More or less same as ResultSetTableModel.toHtmlTableString(...) but a default renderer that has column names like '*Time*', '*_ms*' or '*Ms*' a tool tip with the milliseconds transformed to HH:MM:SS.ms 
	 * @param rstm   The ResultSet to create a HTML table for
	 * @return a HTML Table 
	 */
	public String toHtmlTable(ResultSetTableModel rstm, String classNames)
	{
		if (rstm == null)
			return "";
		
		String extraClassNames = "sortable";
		if (StringUtil.hasValue(classNames))
			extraClassNames += extraClassNames + " " + classNames;
		
		// use a renderer ReportEntryTableStringRenderer
		return rstm.toHtmlTableString(extraClassNames, true, true, null, new ReportEntryTableStringRenderer());
	}

	/**
	 * More or less same as ResultSetTableModel.toHtmlTableString(...) but a default renderer that has column names like '*Time*', '*_ms*' or '*Ms*' a tool tip with the milliseconds transformed to HH:MM:SS.ms 
	 * @param rstm   The ResultSet to create a HTML table for
	 * @return a HTML Table 
	 */
	public String toHtmlTable(ResultSetTableModel rstm)
	{
		return toHtmlTable(rstm, (Map<String, String>)null);
	}
	/**
	 * More or less same as ResultSetTableModel.toHtmlTableString(...) but a default renderer that has column names like '*Time*', '*_ms*' or '*Ms*' a tool tip with the milliseconds transformed to HH:MM:SS.ms 
	 * @param rstm                 The ResultSet to create a HTML table for
	 * @param colNameValueTagMap   A Map with column names that should have special tags/values applied around the values
	 * @return a HTML Table 
	 */
	public String toHtmlTable(ResultSetTableModel rstm, Map<String, String> colNameValueTagMap)
	{
		if (rstm == null)
			return "";
		
		// use a renderer ReportEntryTableStringRenderer
		return rstm.toHtmlTableString("sortable", true, true, colNameValueTagMap, new ReportEntryTableStringRenderer());
	}

	/**
	 * For {@link IReportEntry#getLlmDigest()}: the first rows of a table as a compact text table, "col | col | ..." and one line per row.
	 * Columns that are not in the table are skipped (some tables depend on what was recorded). Only pass number and name
	 * columns: NEVER SQL text, error message texts or data values.
	 *
	 * @return the text, or null when the table is null or empty
	 */
	public static String llmDigestRows(ResultSetTableModel rstm, int maxRows, String... colNames)
	{
		if (rstm == null || rstm.getRowCount() == 0)
			return null;

		List<String> cols = new ArrayList<>();
		for (String col : colNames)
			if (rstm.findColumn(col) >= 0)
				cols.add(col);
		if (cols.isEmpty())
			return null;

		StringBuilder sb = new StringBuilder();
		sb.append(String.join(" | ", cols)).append("\n");
		int rows = Math.min(maxRows, rstm.getRowCount());
		for (int r = 0; r < rows; r++)
		{
			for (int c = 0; c < cols.size(); c++)
			{
				if (c > 0)
					sb.append(" | ");
				sb.append(llmDigestValue(rstm.getValueAsObject(r, cols.get(c))));
			}
			sb.append("\n");
		}
		if (rstm.getRowCount() > rows)
			sb.append("(").append(rstm.getRowCount() - rows).append(" more rows not shown)\n");
		return sb.toString();
	}

	/** For {@link IReportEntry#getLlmDigest()}: adds "title:" and the text (from llmDigestRows/llmDigestSeries), nothing when the text is null */
	public static void llmDigestAdd(StringBuilder sb, String title, String text)
	{
		if (StringUtil.isNullOrBlank(text))
			return;
		sb.append(title).append(":\n").append(text);
	}

	/** A value for the LLM digest: numbers rounded (1 decimal below 100), timestamps to the minute, text on one line and cut */
	public static String llmDigestValue(Object val)
	{
		if (val == null)
			return "";
		if (val instanceof byte[]) // for example a SQL Server query_hash
			return StringUtil.bytesToHex("0x", (byte[]) val);
		if (val instanceof java.util.Date)
			return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format((java.util.Date) val);
		if (val instanceof Number)
		{
			double d = ((Number) val).doubleValue();
			if (d == Math.rint(d) || Math.abs(d) >= 100)
				return Long.toString(Math.round(d));
			return Double.toString(Math.round(d * 10) / 10.0);
		}
		String str = val.toString();
		if (StringUtil.containsHtml(str)) // some tables get links/markup when they are written
			str = StringEscapeUtils.unescapeHtml4(StringUtil.stripHtml(str));
		str = str.replaceAll("\\s+", " ").replace('|', '/').trim();
		return str.length() <= 80 ? str : str.substring(0, 80) + "...";
	}

	public ResultSetTableModel createResultSetTableModel(ResultSet rs, String name, String sql)
	throws SQLException
	{
		return createResultSetTableModel(rs, name, sql, true);
	}
	public ResultSetTableModel createResultSetTableModel(ResultSet rs, String name, String sql, boolean doTruncate)
	throws SQLException
	{
		ResultSetTableModel rstm = new ResultSetTableModel(rs, name, sql);

		// Set toString format for Timestamp to "yyyy-MM-dd HH:mm:ss"
		rstm.setToStringTimestampFormat_YMD_HMS();

		// use localized numbers to easier see big numbers (for example: 12345 -> 12,345)
		rstm.setToStringNumberFormat(true);

		// Truncate *long* columns
		if (doTruncate)
		{
			int truncLongCellSize = Configuration.getCombinedConfiguration().getIntProperty(DailySummaryReportFactory.PROPKEY_maxTableCellSizeKb, DailySummaryReportFactory.DEFAULT_maxTableCellSizeKb);
			rstm.truncateColumnsWithSizeInKbOver(truncLongCellSize);
		}
		
		return rstm;
	}


	public ResultSetTableModel executeQuery(DbxConnection conn, String sql, String name)
	throws SQLException
	{
		// transform all "[" and "]" to DBMS Vendor Quoted Identifier Chars 
		sql = conn.quotifySqlString(sql);

		try ( Statement stmnt = conn.createStatement() )
		{
			// Query Timeout
			stmnt.setQueryTimeout( getDsrQueryTimeoutInSec() );

			try ( ResultSet rs = stmnt.executeQuery(sql) )
			{
				ResultSetTableModel rstm = createResultSetTableModel(rs, name, sql, false);
				
				if (_logger.isDebugEnabled())
					_logger.debug(name + "rstm.getRowCount()=" + rstm.getRowCount());
				
				return rstm;
			}
		}
	}

	public ResultSetTableModel executeQuery(DbxConnection conn, String sql, boolean onErrorCreateEmptyRstm, String name)
	{
		return executeQuery(conn, sql, onErrorCreateEmptyRstm, name, true);
	}
	public ResultSetTableModel executeQuery(DbxConnection conn, String sql, boolean onErrorCreateEmptyRstm, String name, boolean doTruncate)
	{
		// transform all "[" and "]" to DBMS Vendor Quoted Identifier Chars 
		sql = conn.quotifySqlString(sql);

		try ( Statement stmnt = conn.createStatement() )
		{
			// Query Timeout
			stmnt.setQueryTimeout( getDsrQueryTimeoutInSec() );
			
			try ( ResultSet rs = stmnt.executeQuery(sql) )
			{
				ResultSetTableModel rstm = createResultSetTableModel(rs, name, sql, doTruncate);
				
				if (_logger.isDebugEnabled())
					_logger.debug(name + "rstm.getRowCount()=" + rstm.getRowCount());
				
				return rstm;
			}
		}
		catch(SQLException ex)
		{
			setProblemException(ex);
			
			// If we get a H2 TimeoutException... Execute same SQL but with EXPLAIN to get some kind of Execution PLAN
			if (ex instanceof org.h2.jdbc.JdbcSQLTimeoutException)
			{
				String explainText = executeH2WithExplain(conn, sql, name);
				addProblemMessage(explainText);
			}

//			// If we get a SQL Server TimeoutException... Execute same SQL but with SHOWPLAN to get some kind of Execution PLAN
//			if (ex instanceof SQLServerTimeoutException)
//			{
//				String explainText = executeSqlServerWithShowplan(conn, sql, name);
//				addProblemMessage(explainText);
//			}
//			
//			// If we get a Postgres TimeoutException... Execute same SQL but with EXPLAIN to get some kind of Execution PLAN
//			if (ex instanceof PostgresTimeoutException)
//			{
//				String explainText = executePostgresWithExplain(conn, sql, name);
//				addProblemMessage(explainText);
//			}
			
			//_fullRstm = ResultSetTableModel.createEmpty(name);
			_logger.warn("Problems getting '" + name + "': " + ex + ". SQL=|" + sql + "|.");
			
			if (onErrorCreateEmptyRstm)
				return ResultSetTableModel.createEmpty(name);
			else
				return null;
		}
	}
	
	private String executeH2WithExplain(DbxConnection conn, String sql, String name)
	{
		try ( Statement stmnt = conn.createStatement() )
		{
			// Query Timeout
			stmnt.setQueryTimeout( getDsrQueryTimeoutInSec() );
			
			try ( ResultSet rs = stmnt.executeQuery( "EXPLAIN PLAN FOR " + sql) )
			{
				ResultSetTableModel rstm = createResultSetTableModel(rs, name, sql, false);

				return "<br>"
					+ "<b>H2 Execution Plan (executeH2WithExplain)</b><br>\n"
					+ "<pre>" 
					+ rstm.toAsciiTableString() 
					+ "</pre> \n";
			}
		}
		catch(SQLException ex)
		{
			return "executeH2WithExplain(): Caught: " + ex;
		}
	}
	private String executeSqlServerWithShowplan(DbxConnection conn, String sql, String name)
	{
		return "executeSqlServerWithShowplan: -NOT-YET-IMPLEMENTED-";
	}
	private String executePostgresWithExplain(DbxConnection conn, String sql, String name)
	{
		return "executePostgresWithExplain: -NOT-YET-IMPLEMENTED-";
	}

	
	@Override
	public String getEndOfReportText()
	{
		return "\n<br>\n";
		
	}

	
	@Override
	public String getMessageText()
	{
		StringWriter writer = new StringWriter();
		
		// StringWriter do not throw exception, but the interface does, do not care about the Exception 
		try { writeMessageText(writer, getCurrentMessageType()); }
		catch (IOException ignore) {}

		return writer.toString();
	}

//	//-------------------------------------------------------------------------
//	// Result Set Tables
//	//-------------------------------------------------------------------------
//	private List<ResultSetTableModel> _resulSetTableList;
//
//	public void addResultSetTable(ResultSetTableModel rstm)
//	{
//		if (_resulSetTableList == null)
//			_resulSetTableList = new ArrayList<>();
//
//		_resulSetTableList.add(rstm);
//	}
//	
//	public List<ResultSetTableModel> getResultSetTables()
//	{
//		if (_resulSetTableList == null)
//			_resulSetTableList = new ArrayList<>();
//
//		return _resulSetTableList;
//	}
//
//	public boolean hasResultSetTables()
//	{
//		if (_resulSetTableList == null)
//			return false;
//
//		return !_resulSetTableList.isEmpty();
//	}
	
	
	//-------------------------------------------------------------------------
	// PROBLEM (error) messages
	//-------------------------------------------------------------------------
	@Override
	public String getProblemText()
	{
		if ( ! hasProblem() )
			return "";

		StringBuilder sb = new StringBuilder();
		
		if (getProblemException() != null)
		{
    		Exception ex = getProblemException();
    		sb.append("<pre>").append(ex).append("</pre> \n");
    		
    		if (isPrintStacktraceEnabled())
    		{
    			sb.append("<b>Stacktrace:</b><br> \n");
    			sb.append("<pre>").append( StringUtil.exceptionToString(ex)).append("</pre> \n");
    		}
		}

		if (getProblemMsg() != null)
		{
    		sb.append(getProblemMsg());
		}
		
		return sb.toString();
	}
	
	public boolean isPrintStacktraceEnabled()
	{
		return true;
	}

	/**
	 * Checks if there are any problems... indicated by: setProblemException() or setProblemStr()
	 *  
	 * @return
	 */
	@Override
	public boolean hasProblem()
	{
		return getProblemException() != null || getProblemMsg() != null;
	}


	public void setProblemException(Exception ex)
	{
		_problemEx = ex;
	}
	public Exception getProblemException()
	{
		return _problemEx;
	}


	public void addProblemMessage(String text)
	{
		if (_problemMsg == null)
			_problemMsg = "";

		_problemMsg += text;
	}
	public void setProblemMsg(String text)
	{
		_problemMsg = text;
	}
	public String getProblemMsg()
	{
		return _problemMsg;
	}


	//-------------------------------------------------------------------------
	// WARNING messages
	//-------------------------------------------------------------------------
	public void addWarningMessage(String text)
	{
		if (_warningMsgList == null)
			_warningMsgList = new ArrayList<>();

		_warningMsgList.add(text);
	}
	@Override
	public String getWarningMsg()
	{
		if (_warningMsgList == null)
			return "";
		if (_warningMsgList.isEmpty())
			return "";

		StringBuilder sb = new StringBuilder();
		
		sb.append("<div class='dsr-warning-list'> \n");
		sb.append("<font color='#ff9900'> \n");

		sb.append("<h4>Warning Messages</h4> \n");
		sb.append("<ul> \n");
		for (String msg : _warningMsgList)
		{
			sb.append("<li>").append(msg).append("</li> \n");
		}
		sb.append("</ul> \n");
		sb.append("</font> \n");
		sb.append("</div> \n");
		
		return sb.toString();
	}
	@Override
	public boolean hasWarningMsg()
	{
		if (_warningMsgList == null)
			return false;

		return !_warningMsgList.isEmpty();
	}


	//-------------------------------------------------------------------------
	// INFO messages
	//-------------------------------------------------------------------------
	public void addInfoMessage(String text)
	{
		if (_infoMsgList == null)
			_infoMsgList = new ArrayList<>();

		_infoMsgList.add(text);
	}
	@Override
	public String getInfoMsg()
	{
		if (_infoMsgList == null)
			return "";
		if (_infoMsgList.isEmpty())
			return "";

		StringBuilder sb = new StringBuilder();
		
		sb.append("<div class='dsr-info-list'> \n");

		sb.append("<h4>Messages</h4> \n");
		sb.append("<ul> \n");
		for (String msg : _infoMsgList)
		{
			sb.append("<li>").append(msg).append("</li> \n");
		}
		sb.append("</ul> \n");
		sb.append("</div> \n");
		
		return sb.toString();
	}
	@Override
	public boolean hasInfogMsg()
	{
		if (_infoMsgList == null)
			return false;

		return !_infoMsgList.isEmpty();
	}

	
	/**
	 * Is called before method create() <br>
	 * In here we can check for various stuff like if all tables exists etc
	 * <p>
	 * To indicate a problem; call setProblem()
	 * 
	 * @param conn
	 * @return
	 */
	@Override
	public void checkForIssuesBeforeCreate(DbxConnection conn)
	{
		String[] mandatoryTables = getMandatoryTables();
		if (mandatoryTables != null)
		{
			for (int t=0; t<mandatoryTables.length; t++)
			{
				String tabEntry = mandatoryTables[t];
				String[] sa = tabEntry.split("\\."); // escape the '.' since it's a regex for "any" char
				
				String catName = null;
				String schName = null;
				String tabName = null;
				
				if (sa.length == 1)
				{
					tabName = sa[0];
				}
				if (sa.length >= 2)
				{
					schName = sa[0];
					tabName = sa[1];
				}
				if (sa.length >= 3)
				{
					catName = sa[0];
					schName = sa[1];
					tabName = sa[2];
				}
				
				if (schName == null)
					schName = getReportingInstance().getDbmsSchemaName();

				// This checks table if the table name in following order: MixedCase, then UPPER or lower (depending on the metadata)
				if ( ! DbUtils.checkIfTableExistsNoThrow(conn, catName, schName, tabName) )
				{
					catName = catName == null ? "" : catName + ".";
					schName = schName == null ? "" : schName + ".";
					String fullTabName = catName + schName + tabName;
					
					addProblemMessage("<br><font color='red'>ERROR: Creating Report Entry '" + this.getClass().getSimpleName() + "', the underlying table '" + fullTabName + "' did not exist, skipping this Report Entry.</font><br>\n");

					_logger.info("In the Report Entry '" + this.getClass().getSimpleName() + "', the table '" + fullTabName + "' did not exist.");
				}
			}
		} // end: checkTables != null
	}

	/**
	 * Get tables that we depends on in this Report<br>
	 * If we can't find them all, then this Report Entry wont be created.<br>
	 * Instead a error message will be displayed that we are missing that table.
	 * 
	 * @return a Array of tables (null = no mandatory tables). One entry in the array should look like [SchemaName.]TableName
	 */
	@Override
	public String[] getMandatoryTables()
	{
		return null;
	}

	public boolean doTableExist(DbxConnection conn, String schName, String tabName)
	{
		// Check 
		boolean tabExists = DbUtils.checkIfTableExistsNoThrow(conn, null, schName, tabName);
		if ( ! tabExists )
		{
			return false;
		}
		return true;
	}

	/**
	 * Case-insensitive set of column names of a recorded PCS table, or an empty set if the table does not exist.
	 */
	public static Set<String> getRecordedColumns(DbxConnection conn, String tabName)
	{
		Set<String> cols = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(conn.quotifySqlString("select * from [" + tabName + "] where 1 = 2")))
		{
			java.sql.ResultSetMetaData md = rs.getMetaData();
			for (int c = 1; c <= md.getColumnCount(); c++)
				cols.add(md.getColumnLabel(c).toLowerCase());
		}
		catch (SQLException ex)
		{
			_logger.debug("getRecordedColumns(): table '" + tabName + "' was not found. Caught: " + ex);
		}
		return cols;
	}

	/**
	 * Create a description of this report section<br>
	 * Column names should be described in a list.
	 * @return
	 */
	public String getSectionDescriptionHtml(ResultSetTableModel rstm, boolean addSqlText)
	{
		if (rstm == null)
			return "";
		
		StringBuilder sb = new StringBuilder();
		
		sb.append("<p>\n");

		String desc = rstm.getDescription();
		if (desc != null)
		{
			// Strip off <html> start/end
			if (desc.substring(0, 10).toLowerCase().startsWith("<html>"))
			{
				desc = desc.substring("<html>".length());
				desc = StringUtil.removeLastStr(desc, "</html>");
			}
			sb.append(desc);
		}
		
		if (rstm.hasColumnDescriptions() && rstm.getColumnNames() != null)
		{
			String  divId       = "colDesc_" + StringUtil.stripAllNonAlphaNum(rstm.getName());
			boolean showAtStart = false;

			// as: UL - Unordered List
//			String htmlContent = "<ul> \n";
//			for (String colName : rstm.getColumnNames())
//				htmlContent += "  <li><b>" + colName + "</b> - " + rstm.getColumnDescription(colName) + "</li> \n";
//			htmlContent += "</ul> \n";

			// as: HTML Table
			String htmlContent = "<table> \n";
			htmlContent += "<thead> \n";
			htmlContent += "  <tr> <th nowrap>Column Name</th> <th nowrap>Description</th> </tr> \n";
			htmlContent += "</thead> \n";
			htmlContent += "<tbody> \n";
			for (String colName : rstm.getColumnNames())
				htmlContent += "  <tr> <td nowrap><b>" + colName + "</b></td>  <td nowrap>" + rstm.getColumnDescription(colName) + "</td> </tr> \n";
			htmlContent += "</tbody> \n";
			htmlContent += "</table> \n";

			String showHideDiv = createShowHideDiv(divId, showAtStart, "Show/Hide Column(s) description...", htmlContent);
			
			sb.append( msOutlookAlternateText(showHideDiv, "Column Description", "") );
		}

		// The mail is a summary: the SQL behind a section is only in the full report
		if (addSqlText && ! isShortMessageType() && ! isMinimalMessageType())
		{
			String sqlText = rstm.getSqlText();
			if (StringUtil.hasValue(sqlText))
			{
				String  divId       = "sqlText_" + sqlText.hashCode();
				boolean showAtStart = false;

				String htmlContent = ""
						+ "<hr> \n"
						+ "<xmp> \n"
						+ sqlText
						+ "</xmp> \n"
						+ "<hr> \n"
						+ "";
				
				String showHideDiv = createShowHideDiv(divId, showAtStart, "Show/Hide SQL Text that produced this report section...", htmlContent);
				
				sb.append( msOutlookAlternateText(showHideDiv, "Show/Hide SQL Text", "") );
			}
		}

		sb.append("</p>\n");
		sb.append("\n");
		return sb.toString();
	}

	
	/**
	 * Get the CounterModel's DIFF Counters as a SQL Comment, which can be appended to the SQL Used to create report content
	 * 
	 * @param cmName   short cm name
	 * @return a string in the form: <code>-- cm='cmName', possibleDiffColumns='c1,c2,c3' \n</code>
	 */
	public String getCmDiffColumnsAsSqlComment(String cmName)
	{
		if (cmName == null)
			return "";

		String sqlComment = "";
		if (CounterController.hasInstance())
		{
			CountersModel cm = CounterController.getInstance().getCmByName(cmName);
			if (cm != null)
			{
				String[] sa = cm.getDiffColumns();
				if (sa != null)
				{
					sqlComment = "-- cm='" + cmName + "', possibleDiffColumns='" + StringUtil.toCommaStr(sa) + "' \n";
				}
			}
		}
		return sqlComment;
	}
	

//	/**
//	 * Create a html DIV with
//	 * <ul>
//	 *     <li>A CheckBox, with a ID, that is provided in the method call</li>
//	 *     <li>And a CheckBox label, also a parameter</li>
//	 *     <li>and a embedded DIV with the content parameter</li>
//	 * </ul>
//	 * @param divId
//	 * @param visibleAtStart
//	 * @param label
//	 * @param content
//	 * @return
//	 */
//	public String createShowHideDiv(String divId, boolean visibleAtStart, String label, String content)
//	{
//		StringBuilder sb = new StringBuilder();
//
//		String visibility = visibleAtStart ? "checked" : "unchecked";
//		
//		// Build the below:
//		// <div>
//		//     <input type='checkbox' id='DIVID' checked/>
//		//     <label for='DIVID'>LABEL GOES HERE</label>
//		//     <div class='hide-show'>CONTENT GOES HERE</div>
//		// </div>
//
//		sb.append("\n");
//		sb.append("<div>\n");
//		sb.append("    <input type='checkbox' id='").append(divId).append("' ").append(visibility).append("/> \n");
//		sb.append("    <label for='").append(divId).append("'>").append(label).append("</label> \n");
//		sb.append("    <div class='hide-show'>\n").append(content).append("\n    </div> \n");
//		sb.append("</div>\n");
//		sb.append("\n");
//
//		return sb.toString();
//	}
	/**
	 * Create a html "details" tag with
	 * 
	 * @param divId
	 * @param visibleAtStart
	 * @param label
	 * @param content
	 * @return
	 */
	public String createShowHideDiv(String divId, boolean visibleAtStart, String label, String content)
	{
		StringBuilder sb = new StringBuilder();

		String visibility = visibleAtStart ? "open" : "";
		
		// Build the below:
		// <details id='DIVID' [open]>
		//     <summary>LABEL GOES HERE</summary>
		//     CONTENT GOES HERE
		// </details>

		sb.append("\n");
		sb.append("<details id='").append(divId).append("' ").append(visibility).append(">\n");
		sb.append("    <summary>").append(label).append("</summary>\n");
		sb.append(content);
		sb.append("\n");
		sb.append("</details>\n");
		sb.append("\n");

		return sb.toString();
	}

	/**
	 * This adds conditional text NOT available if you are using Microsoft Outlook Mail client as a reader.
	 * 
	 * @param contentForOtherReaders   Content for other readers than Microsoft Outlook
	 * @param name                     Typical "name" of the section which will be suppressed for MS Outlook
	 * @param alternateMsoText         Alternate text for Microsoft Outlook... if NULL; A default text will be used
	 * @return
	 */
	public String msOutlookAlternateText(String contentForOtherReaders, String name, String alternateMsoText)
	{
		StringBuilder sb = new StringBuilder();
		
		if (alternateMsoText == null)
		{
			sb.append("\n");
			sb.append("<!--[if mso]>\n");
			sb.append("You are using Microsoft Outlook to read this...<br>\n");
			sb.append("'<i>").append(name).append("</i>' is NOT presented for Microsoft Outlook, <b>open the link at the top to see the '<i>").append(name).append("</i>'...</b><br>\n");
			sb.append("<![endif]-->\n");
		}
		else
		{
			sb.append("\n");
			sb.append("<!--[if mso]>\n");
			sb.append(alternateMsoText).append("<br>\n");
			sb.append("<![endif]-->\n");
		}
		
		sb.append("<!--[if !mso]><!-- -->\n");
		if (contentForOtherReaders != null)
		{
			sb.append(contentForOtherReaders);

			if ( ! contentForOtherReaders.endsWith("\n") )
				sb.append("\n");
		}
		sb.append("<!--<![endif]-->\n");
		
		return sb.toString();
	}

	/**
	 * Calculate "Duration", and set that to a String column in the form "%HH:%MM:%SS"
	 * @param rstm
	 * @param startColName      Start col
	 * @param stopColName       End col
	 * @param durationColName   Name of the column we want to set
	 */
	public void setDurationColumn(ResultSetTableModel rstm, String startColName, String stopColName, String durationColName)
	{
		int pos_StartEntry = rstm.findColumn(startColName);
		int pos_StopEntry  = rstm.findColumn(stopColName);
		int pos_Duration   = rstm.findColumn(durationColName);

		if (pos_StartEntry >= 0 && pos_StopEntry >= 0 && pos_Duration >= 0)
		{
			for (int r=0; r<rstm.getRowCount(); r++)
			{
				Timestamp FirstEntry = rstm.getValueAsTimestamp(r, pos_StartEntry);
				Timestamp LastEntry  = rstm.getValueAsTimestamp(r, pos_StopEntry);

				if (FirstEntry != null && LastEntry != null)
				{
					long durationInMs = LastEntry.getTime() - FirstEntry.getTime();
					String durationStr = TimeUtils.msToTimeStr("%HH:%MM:%SS", durationInMs);
					rstm.setValueAtWithOverride(durationStr, r, pos_Duration);
				}
			}
		}
	}


	/**
	 * Calculate "Duration", and set that to a String column in the form "%HH:%MM:%SS"
	 * @param rstm
	 * @param timeInMsColName   Name of the column that holds Time in Milliseconds
	 * @param durationColName   Name of the column we want to set
	 */
	public void setMsToHms(ResultSetTableModel rstm, String timeInMsColName, String durationColName)
	{
		int pos_timeInMs   = rstm.findColumn(timeInMsColName);
		int pos_Duration   = rstm.findColumn(durationColName);

		if (pos_timeInMs >= 0 && pos_Duration >= 0)
		{
			for (int r=0; r<rstm.getRowCount(); r++)
			{
				Long timeInMs = rstm.getValueAsLong(r, pos_timeInMs);

				if (timeInMs != null)
				{
					String durationStr = TimeUtils.msToTimeStr("%HH:%MM:%SS", timeInMs);
					rstm.setValueAtWithOverride(durationStr, r, pos_Duration);
				}
			}
		}
	}


	/**
	 * An "Info" cell: several small things stacked in ONE narrow cell instead of one column each,
	 * for example the hash code, the "Executed SQL" popup, "Copy Exec Plan" and "Skip This". Empty parts are left out.
	 */
	public static String infoCell(String... parts)
	{
		StringBuilder sb = new StringBuilder("<div style='white-space:nowrap; line-height:1.5; text-align:left;'>"); // left: a number column (hash code) is right aligned
		for (String part : parts)
		{
			if (StringUtil.hasValue(part))
				sb.append("<div style='margin-bottom:12px;'>").append(part).append("</div>"); // a blank line between the parts
		}
		return sb.append("</div>").toString();
	}

	/** One part of an "Info" cell: a small gray label (with an (i) when there is an explanation) above the value in bold. "" when the value is empty */
	public static String infoValue(String label, String explanation, Object value)
	{
		String val = value == null ? "" : value.toString();
		if (StringUtil.isNullOrBlank(val))
			return "";
		String lbl = StringUtil.hasValue(explanation) ? infoLabel(label, explanation) : "<span style='font-size:11px; color:#6b7686;'>" + label + "</span>";

		// A long id (MySQL digest, Db2 EXECUTABLE_ID: 64 chars) would make the narrow column wide: small monospace that may wrap (it is still ONE value to copy)
		if (val.length() > 24 && val.matches("[^\\s<>]+"))
			return lbl + "<br><b style='display:inline-block; max-width:24ch; white-space:normal; word-break:break-all; font-family:Consolas, \"Courier New\", monospace; font-size:11px;'>" + val + "</b>";

		return lbl + "<br><b>" + val + "</b>";
	}

	/**
	 * A link to another section that also marks the row of a statement there (the "Top SQL Overview" links to the measure sections).
	 * The section is opened if it is collapsed, the rows (in all its tables) that has <code>rowId</code> in a cell are marked, and the first one is scrolled to.
	 * Needs {@link #GOTO_ROW_JS} once in the page. Without JavaScript it is a plain link to the section.
	 *
	 * @param sectionSubject  the subject of the section (its anchor is made from it, as in the table of contents)
	 * @param linkText        the text of the link
	 * @param rowId           the id of the statement (queryid, SQL_ID, digest...): a cell with this value (digits compared without thousands separators) marks its row
	 */
	public static String sectionRowLink(String sectionSubject, String linkText, String rowId)
	{
		return "<a href='#" + StringUtil.stripAllNonAlphaNum(sectionSubject) + "' data-row-id=\"" + StringEscapeUtils.escapeHtml4(StringUtil.nullToValue(rowId, "")) + "\" "
				+ "onclick='return typeof dsrGoToRow === \"function\" ? dsrGoToRow(this) : true;'>" + linkText + "</a>";
	}

	/** The JavaScript for {@link #sectionRowLink(String, String, String)}: write it once in the page (writing it twice does no harm) */
	public static final String GOTO_ROW_JS = ""
			+ "<script>\n"
			+ "function dsrGoToRow(a)\n"
			+ "{\n"
			+ "    try {\n"
			+ "        var sec = document.getElementById(a.getAttribute('href').substring(1));\n"
			+ "        var id  = a.getAttribute('data-row-id') || '';\n"
			+ "        if (!sec || !id) return true;\n"
			+ "        // open the section if it is collapsed\n"
			+ "        sec.querySelectorAll('.collapse').forEach(function(c) { c.classList.add('show'); });\n"
			+ "        // forget the previous mark\n"
			+ "        document.querySelectorAll('tr.dsr-row-mark').forEach(function(tr) { tr.classList.remove('dsr-row-mark'); tr.style.background = ''; tr.style.outline = ''; });\n"
			+ "        // a number is shown with thousands separators (and maybe a unicode minus): compare the digits only\n"
			+ "        var digits = function(s) { return s.replace(/\\u2212/g, '-').replace(/[^0-9a-zA-Z-]/g, ''); };\n"
			+ "        var want = digits(id), first = null;\n"
			+ "        sec.querySelectorAll('td, b').forEach(function(el) {\n"
			+ "            if (el.children.length > 0 && el.tagName == 'TD') return;   // only cells with the value itself\n"
			+ "            if (digits(el.textContent) !== want) return;\n"
			+ "            var tr = el.closest('tr');\n"
			+ "            if (!tr || tr.classList.contains('dsr-row-mark')) return;\n"
			+ "            tr.classList.add('dsr-row-mark');\n"
			+ "            tr.style.background = '#fff3b0';\n"
			+ "            tr.style.outline    = '2px solid #f0ad4e';\n"
			+ "            if (!first && tr.offsetParent !== null) first = tr;   // the first one that is visible (a closed <details> hides the rest)\n"
			+ "        });\n"
			+ "        if (!first) return true;   // not found: just go to the section\n"
			+ "        history.replaceState(null, '', a.getAttribute('href'));\n"
			+ "        first.scrollIntoView({ behavior: 'smooth', block: 'center' });\n"
			+ "        return false;\n"
			+ "    } catch (e) { console.log('dsrGoToRow: ' + e); return true; }\n"
			+ "}\n"
			+ "</script>\n";

	/**
	 * An alarm value as a colour coded badge, with the same colours as DbxCentral's 'Historical Alarms' (dbxHistAlarms.js), as inline styles (the mail has no Bootstrap).
	 * Columns: action (RAISE/RE-RAISE/CANCEL), alarmAction (ALARM/REPORT), severity, state. Returns null for other columns (or no value).
	 */
	public static String alarmBadge(String colName, String value)
	{
		if (StringUtil.isNullOrBlank(value) || colName == null)
			return null;

		final String RED = "#dc3545", GREEN = "#198754", AMBER = "#ffc107", CYAN = "#0dcaf0", BLUE = "#0d6efd", GRAY = "#6c757d";
		String v  = value.trim().toUpperCase();
		String bg = null;
		switch (colName)
		{
			case "action":      bg = "RAISE".equals(v) ? RED : "CANCEL".equals(v) ? GREEN : GRAY;                                         break;
			case "alarmAction": bg = "ALARM".equals(v) ? BLUE : GRAY;                                                                    break; // REPORT = only recorded, not sent
			case "state":       bg = "UP".equals(v) ? GREEN : "AFFECTED".equals(v) ? AMBER : "DOWN".equals(v) ? RED : GRAY;               break;
			case "severity":    bg = ("ERROR".equals(v) || "CRITICAL".equals(v)) ? RED : "WARNING".equals(v) ? AMBER : "INFO".equals(v) ? CYAN : "NOTICE".equals(v) ? BLUE : GRAY; break;
			default:            return null;
		}
		String fg = (AMBER.equals(bg) || CYAN.equals(bg)) ? "#000000" : "#ffffff"; // as Bootstrap's text-bg-warning / text-bg-info
		return "<span style='display:inline-block; padding:1px 7px; border-radius:4px; font-size:85%; font-weight:600; background-color:" + bg + "; color:" + fg + ";'>"
				+ StringEscapeUtils.escapeHtml4(value) + "</span>";
	}

	/** The default renderer, plus the alarm columns as colour coded badges (see {@link #alarmBadge(String, String)}) */
	public static class AlarmBadgeTableStringRenderer
	extends ReportEntryTableStringRenderer
	{
		private boolean _tagAlarmClass;

		public AlarmBadgeTableStringRenderer()
		{
			this(false);
		}

		/**
		 * @param tagAlarmClass true: a gray REPORT tag after 'alarmClass' when 'alarmAction' is not ALARM (as the Historical Alarms dialog), and the 'alarmAction' column is not shown
		 */
		public AlarmBadgeTableStringRenderer(boolean tagAlarmClass)
		{
			_tagAlarmClass = tagAlarmClass;
		}

		@Override
		public boolean isColumnVisible(ResultSetTableModel rstm, int col, String colName)
		{
			if (_tagAlarmClass && "alarmAction".equalsIgnoreCase(colName))
				return false;
			return super.isColumnVisible(rstm, col, colName);
		}

		@Override
		public String cellValue(ResultSetTableModel rstm, int row, int col, String colName, Object objVal, String strVal)
		{
			if (_tagAlarmClass && "alarmClass".equalsIgnoreCase(colName) && rstm.hasColumnNoCase("alarmAction"))
			{
				String action = rstm.getValueAsString(row, "alarmAction", false, "");
				if (StringUtil.hasValue(action) && !"ALARM".equalsIgnoreCase(action))
					return super.cellValue(rstm, row, col, colName, objVal, strVal)
						+ " <span title='Only recorded (alarmAction=" + action + "): not sent, not an active alarm' style='display:inline-block; padding:1px 6px; border-radius:4px; font-size:75%; background-color:#6c757d; color:#ffffff;'>" + action + "</span>";
			}
			// "00:31 (MM:SS) -- Added/Adjusted 60 Seconds to the Alarm Raise Time" (see AlarmEvent.getDuration): the extra text as an (i) with the text as tooltip
			if ("duration".equalsIgnoreCase(colName) && strVal != null)
			{
				int pos = strVal.indexOf(" -- Added/Adjusted ");
				if (pos >= 0)
					return strVal.substring(0, pos) + " " + infoLabel("", strVal.substring(pos + " -- ".length()) + " (the time threshold of the alarm, so the duration is the full time the problem lasted)");
			}
			String badge = alarmBadge(colName, objVal == null ? null : objVal.toString());
			return badge != null ? badge : super.cellValue(rstm, row, col, colName, objVal, strVal);
		}
	}

	/** A small gray label with an (i): hover (or tap) shows what it means */
	public static String infoLabel(String label, String explanation)
	{
		return "<span class='dsr-info-tip' style='font-size:11px; color:#6b7686; cursor:help;' data-info=\"" + StringEscapeUtils.escapeHtml4(explanation) + "\">" + label + " &#9432;</span>";
	}

	/** The "Skip This" link (made by setSkipEntriesUrl) with an (i) that explains it. "" when there is no link */
	public static String infoSkipThis(String skipThisLink)
	{
		if (StringUtil.isNullOrBlank(skipThisLink) || "&nbsp;".equals(skipThisLink))
			return "";
		// a small button (inline styles: the mail has no Bootstrap)
		skipThisLink = skipThisLink.replace("<a ", "<a style='display:inline-block; padding:1px 8px; border:1px solid #adb5bd; border-radius:4px; font-size:11px; color:#495057; background:#f8f9fa; text-decoration:none;' ");
		return skipThisLink + " " + infoLabel("", "Skip This: opens DbxCentral (in a new tab) where you can add this entry to the 'skip set'. "
				+ "Entries in the skip set are left out of future reports, for example a statement that is known to be slow and that you can't do anything about.");
	}

	/**
	 * Create a link to DbxCentral where you can add any Skip entries
	 *
	 * @param rstm
	 * @param linkColumnName    The Column Name where we should insert the link
	 * @param skipColumnName    Column Name we should get valueString to skip
	 * @param sqlTextColumnName Column Name that contains SQL Text we want to skip (this can be null)
	 */
	public void setSkipEntriesUrl(ResultSetTableModel rstm, String linkColumnName, String skipColumnName, String sqlTextColumnName)
	{
		int pos_linkColumnName    = rstm.findColumn(linkColumnName);
		int pos_skipColumnName    = rstm.findColumn(skipColumnName);
		int pos_sqlTextColumnName = sqlTextColumnName == null ? -1 : rstm.findColumn(sqlTextColumnName);

		if (pos_linkColumnName >= 0 && pos_skipColumnName >= 0)
		{
			String dbxCentral     = getReportingInstance().getDbxCentralPublicBaseUrl();
			String srvName        = getReportingInstance().getDbmsServerName();
			String className      = this.getClass().getSimpleName();
			String entryType      = skipColumnName;

			for (int r=0; r<rstm.getRowCount(); r++)
			{
				String skipColmnValue = rstm.getValueAsString(r, pos_skipColumnName);
				String description    = "";
				String sqlTextExample = pos_sqlTextColumnName == -1 ? "" : rstm.getValueAsString(r, pos_sqlTextColumnName);
				
				if (skipColmnValue != null)
				{
					HtmlQueryString qs = new HtmlQueryString( dbxCentral + "/admin/admin.html" );
					qs.add("op",             "openDsrSkipDialog");
					qs.add("srvName",        srvName);
					qs.add("className",      className);
					qs.add("entryType",      entryType);
					qs.add("stringVal",      skipColmnValue);
					qs.add("description",    description);
					qs.add("sqlTextExample", sqlTextExample);

					String skipUrlStr = "<a href='" + qs + "' target='_blank'>Skip This</a>";

					rstm.setValueAtWithOverride(skipUrlStr, r, pos_linkColumnName);
				}
			}
		}
	}
	

	/**
	 * Get values from PCS table <code>MonSessionParams</code> where <code>ParamName</code> is equal to 'offline.sampleTime'
	 * 
	 * @param conn
	 * @return
	 */
	public static int getRecordingSampleTime(DbxConnection conn)
	{
		String val = getRecordingSessionParameter(conn, null, "offline.sampleTime");
		
		return StringUtil.parseInt(val, -1);
	}
	
	/**
	 * Get values from PCS table <code>MonSessionParams</code>
	 * 
	 * @param conn
	 * @param type           can be null, then all "types" will be searched, but lat one found will be returned.
	 * @param paramName      Name of the parameter (or content of column <code>ParamName</code>)
	 * 
	 * @return The value as a String, NULL if not found.
	 */
	public static String getRecordingSessionParameter(DbxConnection conn, String type, String paramName)
	{
		String whereType = "";
		if (StringUtil.hasValue(type))
			whereType = "  and [Type] = '" + type + "' \n";
		
		String tabName = "MonSessionParams";
		String sql = ""
			    + "select [Type], [ParamName], [ParamValue] \n"
			    + "from [" + tabName + "] \n"
			    + "where [ParamName] = '" + paramName + "' \n"
			    + whereType
			    + "";

		String paramValue = null;
		
		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement() )
		{
			// Query Timeout
			//stmnt.setQueryTimeout( getDsrQueryTimeoutInSec() );
			// Unlimited execution time
			stmnt.setQueryTimeout(0);  // We could NOT use getDsrQueryTimeoutInSec() in here since it's a Static method
			
			try ( ResultSet rs = stmnt.executeQuery(sql) )
			{
				while(rs.next())
				{
//					String type = rs.getString(1);
//					String name = rs.getString(2);
					String val  = rs.getString(3);

					paramValue = val;
				}
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting values from '" + tabName + "': " + ex);
		}

		return paramValue;
	}
	

	public String getDbxCentralLinkWithDescForGraphs(boolean addSpaceBefore, String description, String... graphList)
	{
		StringBuilder sb = new StringBuilder();

		if (addSpaceBefore)
		{
			sb.append("<br><br><br>\n");
			sb.append("<hr>\n");
		}
		sb.append("<p>\n");
		sb.append(description).append(" <br>\n");
		if (getReportingInstance().getInstanceRecordingInfo() != null)
			sb.append("<a href='").append(getDbxCentralLinkForGraphs(graphList)).append("'>Link to DbxCentral Graphs</a> which is a bit more dynamic than static images.\n");
		sb.append("</p>\n");
		
		return sb.toString();
	}
	public String getDbxCentralLinkForGraphs(String... graphList)
	{
		String dbxcLink = getReportingInstance().getDbxCentralPublicBaseUrl();
		RecordingInfo recordingInfo = getReportingInstance().getInstanceRecordingInfo();
		
		String startTime = recordingInfo.getStartTime();
		String endTime   = recordingInfo.getEndTime();
		String srvName   = getReportingInstance().getServerName();
//		String graphList = "CmSummary_aaCpuGraph,CmEngines_cpuSum,CmEngines_cpuEng,CmSysLoad_EngineRunQLengthGraph";

		if (StringUtil.hasValue(startTime)) startTime = startTime.substring(0, "YYYY-MM-DD".length()) + " 00:00";
		if (StringUtil.hasValue(endTime))   endTime   = endTime  .substring(0, "YYYY-MM-DD".length()) + " 23:59";
		
		String dbxCentralLink = dbxcLink + "/graph.html"
				+ "?subscribe=false"
				+ "&gcols=1"
				+ "&sessionName=" + srvName 
				+ "&startTime="   + startTime 
				+ "&endTime="     + endTime 
				+ "&graphList="   + StringUtil.toCommaStr(graphList, ",") // note: normal StringUtil.toCommaStr(graphList)... makes separator as ", " (with a space after the comma)
				+ "";
		
		return dbxCentralLink;
	}
	
	/**
	 * Simple wrapper method to create a ReportChartObject
	 * 
	 * @param conn             DBMS Connection
	 * @param schemaName       Name of the DBMS Schema (can be null)
	 * @param cmName           CM Name
	 * @param graphName        Graph Name
	 * @param maxValue         -1 = No Max Value
	 * @param sort             Put the most active/heaviest series first (at left side)
	 * @param skipNames        Skip some Series (CVS String) 
	 * @param graphTitle       What's on top of the Graph
	 * 
	 * @return This will always returns a ReportChartObject object
	 */
	public IReportChart createTsLineChart(DbxConnection conn, String schemaName, String cmName, String graphName, int maxValue, boolean sort, String skipNames, String graphTitle)
	{
		return new ReportChartTimeSeriesLine(this, conn, schemaName, cmName, graphName, maxValue, sort, skipNames, graphTitle);
	}
//	public IReportChart createTsLineChart(DbxConnection conn, String cmName, String graphName, int maxValue, String skipNames, String graphTitle)
//	{
//		return new ReportChartTimeSeriesLine(this, conn, cmName, graphName, maxValue, false, skipNames, graphTitle);
//	}
	
	/**
	 * Simple wrapper method to create a ReportChartObject
	 * 
	 * @param conn             DBMS Connection
	 * @param schemaName       Name of the DBMS Schema (can be null)
	 * @param cmName           CM Name
	 * @param graphName        Graph Name
	 * @param maxValue         -1 = No Max Value
	 * @param skipNames        Skip some Series (CVS String) 
	 * @param graphTitle       What's on top of the Graph
	 * 
	 * @return This will always returns a ReportChartObject object
	 */
	public IReportChart createTsStackedBarChart(DbxConnection conn, String schemaName, String cmName, String dataGroupColumn, int dataGroupMinutes, TopGroupCountReport topGroupCountReport, String dataValueColumn, Double dataDivideByValue, String keepGroups, String skipGroups, String graphTitle)
	{
		return new ReportChartTimeSeriesStackedBar(this, conn, schemaName, cmName, dataGroupColumn, dataGroupMinutes, topGroupCountReport, dataValueColumn, dataDivideByValue, keepGroups, skipGroups, graphTitle);
	}

	/**
	 * A stacked bar chart from a chart's data table (CmName_GraphName): each series summed per <code>dataGroupMinutes</code>.
	 * Good for counts of rare events, that are hard to read as a line (a "comb" of 0 and 1).
	 * <code>average</code>: the average per time slot instead of the sum (for "per second" charts).
	 * <code>skipSeries</code>: comma separated series (columns) to leave out, or null.
	 */
	public ReportChartTimeSeriesStackedBar createTsStackedBarChartFromGraph(DbxConnection conn, String schemaName, String cmName, String graphName, int dataGroupMinutes, boolean average, String skipSeries, String graphTitle)
	{
		return new ReportChartTimeSeriesStackedBar(this, conn, schemaName, cmName, graphName, dataGroupMinutes, average, skipSeries, graphTitle);
	}
	
	
	/**
	 * FIXME
	 * 
	 * @param rstm             The ResultSetTableModel that we want to fix
	 * @param conn             Connection to the Storage
	 * @param schemaName       Schema name where the Dictionary Compression tables are located (can be null)
	 * @param tabName          Base Name of the table (which in most cases are 'CmName')
	 * @param colName          Name of the column, that we want to change from 'hashId' to 'Dictionary-Compressed-Text'
	 * @return number of records that was updated...
	 */
	public int updateDictionaryCompressedColumn(ResultSetTableModel rstm, DbxConnection conn, String schemaName, String tabName, String colName, String rstmColName)
	{
		if (rstm == null)
			return 0;

		if (StringUtil.isNullOrBlank(rstmColName))
			rstmColName = colName;
		
		int rowsChanged = 0;
		// get SqlText
		int pos_colName = rstm.findColumn(rstmColName);
		if (pos_colName >= 0)
		{
			for (int r=0; r<rstm.getRowCount(); r++)
			{
				String  hashId   = rstm.getValueAsString (r, pos_colName);
				
				String query = "";
				try 
				{
					query = DictCompression.getValueForHashId(conn, schemaName, tabName, colName, hashId);
					rowsChanged++;
				} 
				catch (SQLException ex) 
				{
					query = "Problems getting Dictionary Compressed column for tabName='" + tabName + "', colName='" + colName + "', hashId='" + hashId + "'.";
				}

				// set QUERY text in the original ResultSet
				rstm.setValueAtWithOverride(query, r, pos_colName);
			}
		}
		
		return rowsChanged;
	}


	/**
	 * FIXME
	 * 
	 * @param conn
	 * @param rstm
	 * @param cmName
	 */
	public void fixDictionaryCompressedColumns(DbxConnection conn, ResultSetTableModel rstm, String cmName)
	{
		if (conn == null) return;
		if (rstm == null) return;

		// Get the list of columns ending with "$dcc$"
		List<String> dccColumns = new ArrayList<>(); 
		for (String colName : rstm.getColumnNames())
		{
			if (colName.endsWith("$dcc$"))
				dccColumns.add(colName);
		}

		// exit if no DCC columns
		if (dccColumns.isEmpty())
			return;

		// For every DCC to fix
		// - For each row in the RSTM 
		// - Get "actual" text instead of the "hash"
		// - Change the column name "strip off" the "$dcc$"
		for (String colName : dccColumns)
		{
			int replaceCount = 0;

			String originColName = colName.substring(0, colName.length() - "$dcc$".length());
			String dccTableName = cmName + "$dcc$" + originColName;
			
			for (int r=0; r<rstm.getRowCount(); r++)
			{
				int colPos = rstm.findColumn(colName);
				
				String hashId = rstm.getValueAsString(r, colName);
				String sql = conn.quotifySqlString("select [colVal] from [" + dccTableName + "] where [hashId] = '" + hashId + "'");
				
				String val = DbUtils.execQueryFirtColumnFirstRowNoThrow(conn, sql);

				if (StringUtil.hasValue(val))
				{
					rstm.setValueAtWithOverride(val, r, colPos);
					replaceCount++;
				}
			}

			// Change the "MetaData" for the column. (Column Name and Column Data Type)
			if (replaceCount > 0)
			{
				String oldColName = colName;
				String newColName = colName.substring(0, colName.length() - "$dcc$".length());

				rstm.renameColumn(oldColName, newColName);
			}
		}
	}

	/**
	 * If we have a begin/end period for this report, you want to add an extra criteria for the SQL Statement 
	 * @return
	 */
	public String getReportPeriodSqlWhere()
	{
		return getReportPeriodSqlWhere("SessionSampleTime");
	}

	/**
	 * If we have a begin/end period for this report, you want to add an extra criteria for the SQL Statement 
	 * @return
	 */
	public String getReportPeriodSqlWhere(String colname)
	{
		DailySummaryReportAbstract inst = getReportingInstance();
		
		// Most common: exit early
//		if (inst.getReportPeriodBeginTime() == null && inst.getReportPeriodEndTime() == null)
		if ( ! inst.hasReportPeriod() )
			return "";

		// we have both BEGIN and END time
		if (inst.getReportPeriodBeginTime() != null && inst.getReportPeriodEndTime() != null)
		{
			return "  AND [" + colname + "] BETWEEN '" + inst.getReportPeriodBeginTime() + "' AND '" + inst.getReportPeriodEndTime() + "' \n";
		}
		// we only have BEGIN time
		else if (inst.getReportPeriodBeginTime() != null)
		{
			return "  AND [" + colname + "] >= '" + inst.getReportPeriodBeginTime() + "' \n";
		}
		// we only have END time
		else if (inst.getReportPeriodEndTime() != null)
		{
			return "  AND [" + colname + "] <= '" + inst.getReportPeriodEndTime() + "' \n";
		}
		else
		{
			return "";
		}
	}
	public boolean hasReportPeriod()
	{
		return (getReportingInstance().getReportPeriodBeginTime() != null || getReportingInstance().getReportPeriodEndTime() != null);
	}



	//--------------------------------------------------------------------------------
	// BEGIN: Top rows
	//--------------------------------------------------------------------------------
	public String getTopRowsPropertyName()
	{
		return getClass().getSimpleName() + ".top";
	}
	public int getTopRowsDefault()
	{
//		return 20;
		return 15;
	}
	public int getTopRows()
	{
//		Configuration conf = getReportingInstance().getLocalConfig();
		Configuration conf = Configuration.getCombinedConfiguration();
		int topRows = conf.getIntProperty(getTopRowsPropertyName(), getTopRowsDefault());
		return topRows;
	}
	//--------------------------------------------------------------------------------
	// END: Top rows
	//--------------------------------------------------------------------------------

	
	//--------------------------------------------------------------------------------
	// BEGIN: DSR - Daily Summary Report methods
	//--------------------------------------------------------------------------------
	protected String getDsrSkipEntriesAsHtmlTable()
	{
		String srvName   = getReportingInstance().getDbmsServerName();
		String className = this.getClass().getSimpleName();
		
		return getReportingInstance().getDsrSkipEntriesAsHtmlTable(srvName, className);
	}

	protected Map<String, Set<String>> getDsrSkipEntries()
	{
		String srvName   = getReportingInstance().getDbmsServerName();
		String className = this.getClass().getSimpleName();
		
		_skipEntries = getReportingInstance().getDsrSkipEntries(srvName, className);
		return _skipEntries;
	}
	private Map<String, Set<String>> _skipEntries;

	protected int getDsrSkipCount()
	{
		if (_skipEntries == null)
			_skipEntries = getDsrSkipEntries();

		int cnt = 0;

		for (Set<String> entry : _skipEntries.values())
		{
			cnt += entry.size();
		}
		
		return cnt;
	}

	protected ResultSetTableModel removeSkippedEntries(ResultSetTableModel rstm, int topRows, Map<String, Set<String>> dsrSkipEntries)
	{
		ResultSetTableModel allRemovedRows = new ResultSetTableModel(rstm, rstm.getName() + "_skippedRows", false);
		
		for (Entry<String, Set<String>> entry : dsrSkipEntries.entrySet())
		{
			String             colName = entry.getKey();
			Collection<String> values  = entry.getValue();

			List<ArrayList<Object>> removedRows = rstm.removeRows(colName, values);

			//System.out.println("removeSkippedEntries(): removeCnt="+removedRows.size()+", colName='"+colName+"', values='"+values+"'.");
			//if (!removedRows.isEmpty())
			//	System.out.println("REMOVED-ROWS: "+removedRows);
			
			if ( ! removedRows.isEmpty() )
				allRemovedRows.addRows(removedRows);
		}
		
		// finally (make sure that we have no more rows than "TOP" was saying
		// these rows should NOT be part of the returned 'allRemovedRows'
		if (topRows > 0)
		{
			while(rstm.getRowCount() > topRows)
			{
				rstm.removeRow(rstm.getRowCount() - 1);
			}
		}
		
		return allRemovedRows;
	}

	protected String createSkippedEntriesReport(ResultSetTableModel skipRstm)
	{
		String dbxCentralAdminUrl = getReportingInstance().getDbxCentralPublicBaseUrl() + "/admin/admin.html";

		if (skipRstm == null)
			return "--NO-SKIPPED-ROWS (null)--<br><br> \n";
		
		if (skipRstm.getRowCount() == 0)
		{
			return "No <i>Skip</i> records was found. Skip records can be defined in DbxCentral under <a href='" + dbxCentralAdminUrl + "' target='_blank'>" + dbxCentralAdminUrl + "</a> or in the report table by pressing <i>'Skip This'</i> links in the below tables.<br> \n";
		}
		
		// Remove column 'SkipThis' or change the header and content to 'Remove This From The Skip Set'
		if (true)
		{
			skipRstm.removeColumn("SkipThis");
		}
		
		// add the content as a "hidden" section that user needs to expand to see
		StringBuilder sb = new StringBuilder();
		
		sb.append("<b>Skip Values:</b> The Skip Set contained " + getDsrSkipCount() + " entries, Record that <b>was skipped</b> was: " + skipRstm.getRowCount() + "<br> \n");
		sb.append("Note: Skip Values can be defined in DbxCentral under <a href='" + dbxCentralAdminUrl + "' target='_blank'>" + dbxCentralAdminUrl + "</a> or in the report table by pressing <i>'Skip This'</i> links in the below tables.<br> \n");

		String skipEntriesHtmlTable    = "<b>Table of the Skip Set.</b> <br>" 
		                               + getDsrSkipEntriesAsHtmlTable();

		String removedRecordsHtmlTable = "<b>Here is a Table of the " + skipRstm.getRowCount() + " skipped records.</b> <br>" 
		                               + skipRstm.toHtmlTableString("sortable");

		String htmlText = skipEntriesHtmlTable + removedRecordsHtmlTable;
		
		String showHideDiv = createShowHideDiv("skip-section", false, "Show/Hide Skipped entries...", htmlText);
		sb.append( msOutlookAlternateText(showHideDiv, "Skipped Entries", "") );
		sb.append("<br>");

		return sb.toString();
	}
	//--------------------------------------------------------------------------------
	// END: DSR - Daily Summary Report methods
	//--------------------------------------------------------------------------------
	

	@Override
	public List<ReportingIndexEntry> getReportingIndexes()
	{
		return Collections.emptyList();
	}

	@Override
	public void createReportingIndexes(DbxConnection conn)
	{
		List<ReportingIndexEntry> indexEntries = getReportingIndexes();

		// Early exit
		if (indexEntries == null)
			return;
		if (indexEntries.isEmpty())
			return;

		// Loop entries
		for (ReportingIndexEntry ie : indexEntries)
		{
			// Check if the table exists
			if ( ! DbUtils.checkIfTableExistsNoThrow(conn, null, null, ie.getTableName()) )
			{
				_logger.warn("createReportingIndexes(): The table '" + ie.getTableName() + "' does not exists.");
				continue;
			}

			String indexDdl  = "";
			try
			{
				String tableName = ie.getTableName();
				String indexName = "ix_DSR_" + tableName;
				String colNames  = "";
				String ixPostFix = "";

				// Check if index with SAME columns and order already exists
				// Get a Table entry for this table (the Table entry also holds Index information)
				boolean indexExists = false;
				Table tab = Table.create(conn, null, null, tableName);
				for (Index existingIndex : tab.getIndexes())
				{
					if (_logger.isDebugEnabled())
						_logger.debug("createReportingIndexes(): CHECKING TABLE '" + tableName + "' INDEX '" + existingIndex.getIndexName() + ", with COLUMNS: " + existingIndex.getColumnNames() + ", for matching columns of: " + ie.getIndexColumns());
					
					if (existingIndex.getColumnNames().equals(ie.getIndexColumns()))
					{
						_logger.debug("An index for table '" + tableName + "' with columns " + ie.getIndexColumns() + " already exists, skipping the create index.");
						indexExists = true;
						break;
					}
				}
				if (indexExists)
					continue;

				// Create index
				// 1: start to compose DDL
				String comma = "";
				for (String colName : ie.getIndexColumns())
				{
					colNames += comma + "[" + colName + "]";
					ixPostFix += "_" + colName.replaceAll("[^a-zA-Z0-9]", ""); // remove anything suspect chars keep only: a-z and numbers

					comma = ", ";
				}
				// add "column names" as a "postfix" at the end of the index name (there might be more than one index)
				indexName += ixPostFix;

				// Create the index
				if ( ! indexExists )
				{
					indexDdl = conn.quotifySqlString("create index [" + indexName + "] on [" + tableName + "] (" + colNames + ")");
					
					long startTime = System.currentTimeMillis();
					try (Statement stmnt = conn.createStatement())
					{
						stmnt.executeUpdate(indexDdl);
					}
					_logger.info("ReportEntry '" + getClass().getSimpleName() + "'. Created helper index to support Daily Summary Report. SQL='" + indexDdl + "' ExecTime=" + TimeUtils.msDiffNowToTimeStr(startTime));
				}
				else
				{
					// Write INFO on first "index already existed"
					if ( writeInfoOnIndexAlreadyExisted(indexName) )
						_logger.info("ReportEntry '" + getClass().getSimpleName() + "'. SKIPPED Creating helper index to support Daily Summary Report (it already exists). IndexName='" + indexName + "', SQL='" + indexDdl + "'.");
				}
			}
			catch (SQLException ex)
			{
				_logger.error("ReportEntry '" + getClass().getSimpleName() + "'. Problems creating a helper index, skipping the error and continuing... SQL=|" + indexDdl + "|.", ex);
			}
		}
	}

	public static class ReportingIndexEntry
	{
		private String _tableName;
		private List<String> _indexColumns;

		public ReportingIndexEntry(String tableName, String... columnNames)
		{
			_tableName    = tableName;
			_indexColumns = Arrays.asList(columnNames);
		}

		public String getTableName()
		{
			return _tableName;
		}

		public List<String> getIndexColumns()
		{
			if (_indexColumns == null)
				return Collections.emptyList();

			return _indexColumns;
		}
	}

	private Map<String, Integer> _writeInfoOnIndexAlreadyExisted_counter = new HashMap<>();
	public boolean writeInfoOnIndexAlreadyExisted(String indexName)
	{
		boolean doWrite = false;
		Integer cnt = _writeInfoOnIndexAlreadyExisted_counter.get(indexName);
		if (cnt == null)
		{
			doWrite = true;
			cnt = 0;
		}
		
		cnt++;
		_writeInfoOnIndexAlreadyExisted_counter.put(indexName, cnt);

		return doWrite;
	}








//	/**
//	 * Parse the passed SQL Text and extract table names<br>
//	 * Those table names we then get various information about like
//	 * <ul>
//	 *    <li>Table estimated RowCount, Size in various formats, Index Size, etc</li>
//	 *    <li>Each index will have a separate entry, also showing 'index_names', 'keys', sizes etc...</li>
//	 *    <li>Formatted SQL Text in a separate <i>hover-able</i> tool-tip or dialog pop-up</li>
//	 * </ul>
//	 * 
//	 * @param conn             Connection to the PCS -- Persistent Counter Storage
//	 * @param sqlText          The SQL Text we will parse for table names (which table names to lookup)
//	 * @param dbmsVendor       The DBMS Vendor the above SQL Text was executed in (SQL Dialect). If null or "" (a <i>standard</i> SQL type will be used)
//	 * @return                 HTML Text (table) with detailed information about the Table and Indexes used by the SQL Text
//	 */
//	public String getTableInformationFromSqlText(DbxConnection conn, String sqlText, String dbmsVendor)
//	{
//		// Possibly get from configuration
//		boolean parseSqlText = true;
//		if ( ! parseSqlText )
//			return "";
//		
//		String tableInfo = "";
//
//		// Parse the SQL Text to get all tables that are used in the Statement
//		String problemDesc = "";
//		Set<String> tableList = SqlParserUtils.getTables(sqlText);
////		List<String> tableList = Collections.emptyList();
////		try { tableList = SqlParserUtils.getTables(sqlText, true); }
////		catch (ParseException pex) { problemDesc = pex + ""; }
//
//		// Get information about ALL tables in list 'tableList' from the DDL Storage
//		Set<GenericTableInfo> tableInfoSet = getTableInformationFromMonDdlStorage(conn, tableList);
//		if (tableInfoSet.isEmpty() && StringUtil.isNullOrBlank(problemDesc))
//			problemDesc = "&emsp; &bull; No tables was found in the DDL Storage for tables: " + listToHtmlCode(tableList);
//
//		// And make it into a HTML table with various information about the table and indexes 
//		tableInfo = problemDesc + getTableInfoAsHtmlTable(tableInfoSet, tableList, true, "dsr-sub-table-tableinfo");
//
//		// Finally make up a message that will be appended to the SQL Text
//		if (StringUtil.hasValue(tableInfo))
//		{
//			// Surround with collapse div
//			tableInfo = ""
//					//+ "<!--[if !mso]><!--> \n" // BEGIN: IGNORE THIS SECTION FOR OUTLOOK
//
//					+ "\n<br>\n"
//					+ getFormattedSqlAsTooltipDiv(sqlText, dbmsVendor) + "\n"
////					+ "<br>\n"
//					+ "<details open> \n"
//					+ "<summary>Show/Hide Table information for " + tableList.size() + " table(s): " + listToHtmlCode(tableList) + "</summary> \n"
//					+ tableInfo
//					+ "</details> \n"
//
//					//+ "<!--<![endif]-->    \n" // END: IGNORE THIS SECTION FOR OUTLOOK
//					+ "";
//		}
//		
//		return tableInfo;
//	}
//
//	public static class GenericTableInfo {}
//	
////	protected abstract Set<GenericTableInfo> getTableInformationFromMonDdlStorage(DbxConnection conn, Set<String> tableList);
////	protected abstract String getTableInfoAsHtmlTable(Set<GenericTableInfo> tableInfoSet, Set<String> tableList, boolean b, String string);
//	protected abstract <T extends GenericTableInfo> Set<T> getTableInformationFromMonDdlStorage(DbxConnection conn, Set<String> tableList);
//	protected abstract <T extends GenericTableInfo> String getTableInfoAsHtmlTable(Set<T> tableInfoSet, Set<String> tableList, boolean b, String string);
	
	/**
	 * Parse the passed SQL Text and extract table names<br>
	 * Those table names we then get various information about like
	 * <ul>
	 *    <li>Table estimated RowCount, Size in various formats, Index Size, etc</li>
	 *    <li>Each index will have a separate entry, also showing 'index_names', 'keys', sizes etc...</li>
	 *    <li>Formatted SQL Text in a separate <i>hover-able</i> tool-tip or dialog pop-up</li>
	 * </ul>
	 * 
	 * NOTE: This is a wrapper for any *real* implementation, which uses: {@link #getDbmsTableInfoAsHtmlTable(DbxConnection, Set<String>, boolean, String)}
	 * 
	 * @param conn             Connection to the PCS -- Persistent Counter Storage
	 * @param currentDbname    Name of the current database we search for (This can be empty or null)
	 * @param sqlText          The SQL Text we will parse for table names (which table names to lookup)
	 * @param dbmsVendor       The DBMS Vendor the above SQL Text was executed in (SQL Dialect). If null or "" (a <i>standard</i> SQL type will be used)
	 * @return                 HTML Text (table) with detailed information about the Table and Indexes used by the SQL Text
	 */
	public String getDbmsTableInformationFromSqlText(DbxConnection conn, String currentDbname, String sqlText, String dbmsVendor)
	{
		// Possibly get from configuration
		boolean parseSqlText = true;
		if ( ! parseSqlText )
			return "";

		// Parse the SQL Text to get all tables that are used in the Statement
//		String problemDesc = "";
		Set<String> tableList = SqlParserUtils.getTables(sqlText);
//		List<String> tableList = Collections.emptyList();
//		try { tableList = SqlParserUtils.getTables(sqlText, true); }
//		catch (ParseException pex) { problemDesc = pex + ""; }

		return getDbmsTableInformationForTables(conn, currentDbname, sqlText, tableList, dbmsVendor);
	}

	/**
	 * Same as {@link #getDbmsTableInformationFromSqlText(DbxConnection, String, String, String)}, but for when we already KNOW which tables the statement uses<br>
	 * (for example Oracle: the tables are in the execution plan, so the SQL Text does not have to be parsed, and tables behind views and synonyms are found as well)
	 *
	 * @param conn             Connection to the PCS -- Persistent Counter Storage
	 * @param currentDbname    Name of the current database we search for (This can be empty or null)
	 * @param sqlText          The SQL Text (for the <i>Formatted SQL Text</i> tool-tip)
	 * @param tableList        The tables to get information about
	 * @param dbmsVendor       The DBMS Vendor the above SQL Text was executed in (SQL Dialect). If null or "" (a <i>standard</i> SQL type will be used)
	 * @return                 HTML Text (table) with detailed information about the Table and Indexes
	 */
	public String getDbmsTableInformationForTables(DbxConnection conn, String currentDbname, String sqlText, Set<String> tableList, String dbmsVendor)
	{
		String tableInfo = "";

//-------------------------------------------------
//		// Get information about ALL tables in list 'tableList' from the DDL Storage
//		Set<PgTableInfo> tableInfoSet = getTableInformationFromMonDdlStorage(conn, tableList);
//		if (tableInfoSet.isEmpty() && StringUtil.isNullOrBlank(problemDesc))
//			problemDesc = "&emsp; &bull; No tables was found in the DDL Storage for tables: " + listToHtmlCode(tableList);
//
//		// And make it into a HTML table with various information about the table and indexes 
//		tableInfo = problemDesc + getTableInfoAsHtmlTable(tableInfoSet, tableList, true, "dsr-sub-table-tableinfo");
//-------------------------------------------------
// The above calls was collapsed and put in a method 'getDbmsTableInfoAsHtmlTable' 
// which is implemented by any subclass... because I couldn't in a easy way make it Generic (or I'm to inexperienced with Java Generic's to make it work)
//-------------------------------------------------

		// Get information about ALL tables in list 'tableList' from the DDL Storage
		tableInfo = getDbmsTableInfoAsHtmlTable(conn, currentDbname, tableList, true, "dsr-sub-table-tableinfo");
		if (StringUtil.isNullOrBlank(tableInfo))
		{
			for (String tabName : tableList)
			{
				tableInfo += "&emsp; &bull; Table <code>" + tabName + "</code> was NOT found in the DDL Storage.<br>\n";
			}
		}
		
		
		// Finally make up a message that will be appended to the SQL Text
		if (StringUtil.hasValue(tableInfo))
		{
			boolean tableInfoDetailsOpen = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_TABLE_INFO_DETAILS_OPEN, DEFAULT_TABLE_INFO_DETAILS_OPEN);

			String tableInfoDetailsOpenStr = "";
			if (tableInfoDetailsOpen)
			{
				tableInfoDetailsOpenStr = " open";
			}

			// Surround with collapse div
			tableInfo = ""
					//+ "<!--[if !mso]><!--> \n" // BEGIN: IGNORE THIS SECTION FOR OUTLOOK

					+ "\n<br>\n"
					+ getFormattedSqlAsTooltipDiv(sqlText, "Hover or Click to see formatted SQL Text...", dbmsVendor) + "\n"
//					+ "<br>\n"
					+ "<details class='dsr-details-tableinfo'" + tableInfoDetailsOpenStr + "> \n"
					+ "<summary>Show/Hide Table information for " + tableList.size() + " table(s): " + listToHtmlCode(tableList) + "</summary> \n"
					+ "&nbsp; &nbsp; <a href='#' class='dsr-details-tableinfo-close-all'>Close All Table Information (like below) in the report</a> - Or set property <code>" + PROPKEY_TABLE_INFO_DETAILS_OPEN + "=true|false</code> to have the details open/closed when the report is created.<br> "
					+ tableInfo
					+ "</details> \n"

					//+ "<!--<![endif]-->    \n" // END: IGNORE THIS SECTION FOR OUTLOOK
					+ "";
		}
		
		return tableInfo;
	}

	/**
	 * Get various information from DDL Storage about table and it's indexes
	 * 
	 * @param conn
	 * @param tableList
	 * @param includeIndexInfo
	 * @param classname
	 * @return
	 */
	protected String getDbmsTableInfoAsHtmlTable(DbxConnection conn, String currentDbname, Set<String> tableList, boolean includeIndexInfo, String classname)
	{
		throw new RuntimeException("getDbmsTableInfoAsHtmlTable(DbxConnection conn, String currentDbname, Set<String> tableList, boolean includeIndexInfo, String classname) -- Must be implemented by any subclass.");
	}

	public String getFormattedSqlAsTooltipDiv(String sql, String labelText, String vendor)
	{
		return getFormattedSqlAsTooltipDiv(sql, labelText, vendor, 0);
	}

	/**
	 * The SQL Text as a tooltip (hover) and popup (click), the cell shows a 💬 and:
	 * @param showChars  0: the 'labelText'. Above 0: the start of the SQL (one line, max this many chars), 'labelText' is the hover title
	 */
	public String getFormattedSqlAsTooltipDiv(String sql, String labelText, String vendor, int showChars)
	{
		String shown = labelText;
		if (showChars > 0)
		{
			String oneLine = StringUtil.nullToValue(sql, "").replaceAll("\\s+", " ").trim();
			shown = "<code>" + StringEscapeUtils.escapeHtml4(oneLine.length() > showChars ? oneLine.substring(0, showChars) + "..." : oneLine) + "</code>";
		}

		String displayText = ""
				+ "------------------------------------------------------------------------------------------------------------------------- \n"
				+ "-- Formatted SQL Text \n"
				+ "------------------------------------------------------------------------------------------------------------------------- \n"
				+ SqlUtils.format(sql, vendor) 
				+ "\n"
				+ "\n"
				+ "\n"
				+ "------------------------------------------------------------------------------------------------------------------------- \n"
				+ "-- Origin SQL Text \n"
				+ "------------------------------------------------------------------------------------------------------------------------- \n"
				+ sql
				+ "\n"
				+ "\n"
				+ "";

		displayText = StringEscapeUtils.escapeHtml4(displayText);

		
		// Put the "Actual Executed SQL Text" as a "tooltip"
		return "<div title='" + labelText + "' "
				+ "data-bs-toggle='modal' "
				+ "data-bs-target='#dbx-view-sqltext-dialog' "
//				+ "data-objectname='" + Hashkey + "' "
				+ "data-tooltip=\""   + displayText     + "\" "
				+ ">&#x1F4AC; " + shown + "</div>"; // &#x1F4AC; ==>> symbol popup with "..."
	}

	public String getTextAsTooltipDiv(String displayText, String labelText, int maxLen)
	{
		if (StringUtil.hasValue(displayText) && maxLen > 0)
		{
			int len = displayText.length();
			if (len > maxLen)
			{
				displayText = displayText.substring(0, maxLen) 
						+ "... \n"
						+ "################################################################### \n"
						+ "## WARNING: The text was truncated after " + maxLen + " characters. \n"
						+ "################################################################### \n"
						+ "";
			}
		}

		// In a report: the text is written ONCE (the same table is often in many sections and statements), the div refers to it.
		// The full report sets 'data-tooltip' at page load, the mail has a CSS rule per text: see DailySummaryReportDefault (getTooltipTexts)
		if (hasReportingInstance() && displayText != null)
		{
			int id = getReportingInstance().getTooltipTextId(displayText);
			return "<div class='dsr-tt dsr-tt-" + id + "' data-tt='" + id + "' title='" + labelText + "' "
					+ "data-bs-toggle='modal' "
					+ "data-bs-target='#dbx-view-sqltext-dialog' "
					+ ">&#x1F4AC; " + labelText + "</div>"; // &#x1F4AC; ==>> symbol popup with "..."
		}

		displayText = StringEscapeUtils.escapeHtml4(displayText);

		// Put the "Actual Executed SQL Text" as a "tooltip"
		return "<div title='" + labelText + "' "
				+ "data-bs-toggle='modal' "
				+ "data-bs-target='#dbx-view-sqltext-dialog' "
//				+ "data-objectname='" + Hashkey + "' "
				+ "data-tooltip=\""   + displayText     + "\" "
				+ ">&#x1F4AC; " + labelText + "</div>"; // &#x1F4AC; ==>> symbol popup with "..."
	}
	

	/**
	 * Write a HTML "TH" with plain old tooltip
	 * 
	 * @param colName   Name of the column
	 * @param tooltip   tooltip (can be null)
	 * @return
	 */
	public String createHtmlTh(String colName, String tooltip)
	{
		if (StringUtil.hasValue(tooltip))
		{
			tooltip = tooltip.replace("'", "&#39;");
			return "  <th title='" + tooltip + "'>" + colName + "</th> \n";
		}

		return "  <th>" + colName + "</th> \n";
	}

	/**
	 * Write DIFF and ABS values as a "formatted String": <code><b>diffValue</b> &#9887; <i>absValue</i></code><br>
	 * If both diff and abs values are -1, the we write <code>-not-found-</code>
	 * 
	 * @param diff
	 * @param abs
	 * @return A formatted string
	 */
	public String diffAbsValues(Object diff, Object abs)
	{
		String notAvaliable = "--not-found--";
		String sepStr       = " &#9887; ";
		
		if (diff == null || abs == null)
			return notAvaliable;

		if (diff instanceof Number && abs instanceof Number)
		{
			if (((Number)diff).intValue() == -1 && ((Number)abs).intValue() == -1)
				return notAvaliable;
			
			NumberFormat nf = NumberFormat.getInstance();
			return "<b>" + nf.format(diff) + "</b>" + sepStr + "<i>" + nf.format( abs ) + "</i>";
		}
		else
		{
			return "<b>" + diff + "</b>" + sepStr + "<i>" + abs + "</i>";
		}
	}

	/**
	 * Check if status entry in the "head" report exists 
	 * @param statusKey
	 * @return if the value has previously been set or not
	 */
	@Override
	public boolean hasStatusEntry(String statusKey)
	{
		return getReportingInstance().hasStatusEntry(statusKey);
	}

	/**
	 * Set status entry in the "head" report 
	 * 
	 * @param statusKey    name of the status
	 * @return The previous value, if not previously set it will be null
	 */
	@Override
	public Object setStatusEntry(String statusKey)
	{
		return getReportingInstance().setStatusEntry(statusKey);
	}
	
	
	/**
	 * Called at start of writing a Report Entry, so we can track some statistics
	 * @param writer
	 * @param fullMessage
	 */
	@Override
	public void beginWriteEntry(Writer writer, MessageType messageType)
	{
		if (writer instanceof CountingWriter)
		{
			CountingWriter countingWriter = (CountingWriter) writer;
			
			if (MessageType.FULL_MESSAGE.equals(messageType))
			{
				_bytesWrittenAtStart_fullMessage = countingWriter.getCharsWritten();
			}
			else if (MessageType.SHORT_MESSAGE.equals(messageType))
			{
				_bytesWrittenAtStart_shortMessage = countingWriter.getCharsWritten();
			}
			else if (MessageType.MINIMAL_MESSAGE.equals(messageType))
			{
				_bytesWrittenAtStart_minimalMessage = countingWriter.getCharsWritten();
			}
			else
			{
				_logger.error("beginWriteEntry(): Unhandled messageType='" + messageType + "'.");
			}
		}
	}

	/**
	 * Called at start of writing a Report Entry, so we can track some statistics
	 * @param writer
	 * @param fullMessage
	 */
	@Override
	public void endWriteEntry(Writer writer, MessageType messageType)
	{
		if (writer instanceof CountingWriter)
		{
			CountingWriter countingWriter = (CountingWriter) writer;
			
			if (MessageType.FULL_MESSAGE.equals(messageType))
			{
				_bytesWrittenAtEnd_fullMessage = countingWriter.getCharsWritten();
				_bytesWritten_fullMessage = _bytesWrittenAtEnd_fullMessage - _bytesWrittenAtStart_fullMessage;
			}
			else if (MessageType.SHORT_MESSAGE.equals(messageType))
			{
				_bytesWrittenAtEnd_shortMessage = countingWriter.getCharsWritten();
				_bytesWritten_shortMessage = _bytesWrittenAtEnd_shortMessage - _bytesWrittenAtStart_shortMessage;
			}
			else if (MessageType.MINIMAL_MESSAGE.equals(messageType))
			{
				_bytesWrittenAtEnd_minimalMessage = countingWriter.getCharsWritten();
				_bytesWritten_minimalMessage = _bytesWrittenAtEnd_minimalMessage - _bytesWrittenAtStart_minimalMessage;
			}
			else
			{
				_logger.error("endWriteEntry(): Unhandled messageType='" + messageType + "'.");
			}
		}
	}
	private long _bytesWrittenAtStart_fullMessage;
	private long _bytesWrittenAtStart_shortMessage;
	private long _bytesWrittenAtStart_minimalMessage;
	private long _bytesWrittenAtEnd_fullMessage;
	private long _bytesWrittenAtEnd_shortMessage;
	private long _bytesWrittenAtEnd_minimalMessage;
	private long _bytesWritten_fullMessage  = -1;
	private long _bytesWritten_shortMessage = -1;
	private long _bytesWritten_minimalMessage = -1;

	@Override
	public long getCharsWrittenKb(MessageType messageType)
	{
		if (MessageType.FULL_MESSAGE.equals(messageType))
		{
			return _bytesWritten_fullMessage == -1 ? -1 : _bytesWritten_fullMessage / 1024;
		}
		else if (MessageType.SHORT_MESSAGE.equals(messageType))
		{
			return _bytesWritten_shortMessage == -1 ? -1 : _bytesWritten_shortMessage / 1024;
		}
		else if (MessageType.MINIMAL_MESSAGE.equals(messageType))
		{
			return _bytesWritten_minimalMessage == -1 ? -1 : _bytesWritten_minimalMessage / 1024;
		}
		else
		{
			_logger.error("getCharsWrittenKb(): Unhandled messageType='" + messageType + "'.");
			return -1;
		}
	}

	/**
	 * Mark with a yellow HTML label if input DIFFERS
	 * @param dbname1 
	 * @param dbname2
	 * @return
	 */
	public String markIfDifferent(String dbname1, String dbname2)
	{
		if (StringUtil.isNullOrBlank(dbname1) || StringUtil.isNullOrBlank(dbname2))
			return dbname1;
		
		if (dbname1.equals(dbname2))
			return dbname1;
		
//		return "<mark>" + dbname1 + "</mark>";
		return "<span style='background-color: yellow'>" + dbname1 + "</span>";
	}


	/**
	 * BEGIN A subsection of a report
	 * 
	 * @param w
	 * @param title
	 * @param id
	 * @throws IOException
	 */
	public void beginHtmlSubSection(Writer w, String title, String id)
	throws IOException
	{
		id = id.replace(' ', '_');

		boolean useBootstrap = true;
		if (getReportingInstance() instanceof DailySummaryReportDefault)
			useBootstrap = ((DailySummaryReportDefault)getReportingInstance()).useBootstrap();

		if (useBootstrap)
		{
			// Bootstrap "card" - BEGIN
			w.append("<!--[if !mso]><!--> \n"); // BEGIN: IGNORE THIS SECTION FOR OUTLOOK
			// Collapsible (click the header), as the report's sections: the body is in a 'collapse show' div (open from the start)
			w.append("<div id='" + id + "' class='card border-dark mb-3'>");
			w.append("<h5 class='card-header' role='tab'>");
			w.append("<a data-bs-toggle='collapse' href='#collapse_" + id + "' aria-expanded='true' aria-controls='collapse_" + id + "' class='d-block' style='color:inherit; text-decoration:none;'>");
			w.append("<i class='fa fa-chevron-down float-end'></i><b>" + title + "</b></a></h5>");
			w.append("<div id='collapse_" + id + "' class='collapse show'>");
			w.append("<div class='card-body'>");
			w.append("<!--<![endif]-->    \n"); // END: IGNORE THIS SECTION FOR OUTLOOK
		
			w.append("<!--[if mso]> \n"); // BEGIN: ONLY FOR OUTLOOK
			w.append("<br>\n");
			w.append("<h3 id='" + id + "'>" + title + "</h3> \n");
			w.append("<![endif]-->  \n"); // END: ONLY FOR OUTLOOK
		}
		else
		{
			w.append("<br>\n");
			w.append("<h3 id='" + id + "'>" + title + "</h3> \n");
		}
	}

	/**
	 * END a subsection
	 * 
	 * @param w
	 * @throws IOException
	 */
	public void endHtmlSubSection(Writer w) 
	throws IOException
	{
		boolean useBootstrap = true;
		if (getReportingInstance() instanceof DailySummaryReportDefault)
			useBootstrap = ((DailySummaryReportDefault)getReportingInstance()).useBootstrap();

		// Section FOOTER
		if (useBootstrap)
		{
			// Bootstrap "card" - END
			w.append("<!--[if !mso]><!--> \n"); // BEGIN: IGNORE THIS SECTION FOR OUTLOOK
			w.append("</div>"); // end: card-body
			w.append("</div>"); // end: collapse
			w.append("</div>"); // end: card
			w.append("<!--<![endif]-->    \n"); // END: IGNORE THIS SECTION FOR OUTLOOK
		}
	}


	public String getDbxCentralSpaceForecastUrl(String srvName, int days, int sampleMinutes, SpaceType spaceType, String outType) 
	{
		// Compose a URL
		String dbxCentral  = DailySummaryReportAbstract.getDbxCentralInternalBaseUrl();
		String baseUrl     = dbxCentral + "/api/space/forecast?srv=" + srvName + "&days=" + days + "&period=" + sampleMinutes + "&outType=" + outType;

		String url = baseUrl;
		if      (spaceType.equals(SpaceType.OS_DISK  )) { url += "&type=os";   }
		else if (spaceType.equals(SpaceType.DBMS_DATA)) { url += "&type=data"; }
		else if (spaceType.equals(SpaceType.DBMS_WAL )) { url += "&type=wal";  }
		else
		{
			throw new RuntimeException("Unhandled space type of '" + spaceType + "'.");
		}
		
		return url;
	}

	/**
	 * Makes a REST Call to DbxCentral and ...
	 * 
	 * @param url
	 * @return SpaceForecast object
	 * @throws IOException
	 * @throws InterruptedException
	 */
	public SpaceForecast dbxCentralSpaceForecastRestCall(String srvName, int days, int sampleMinutes, SpaceType spaceType) 
	throws IOException, InterruptedException
	{
		HttpClient   httpClient   = HttpClient.newHttpClient();
		ObjectMapper objectMapper = new ObjectMapper();

		// Compose a URL
		String url = getDbxCentralSpaceForecastUrl(srvName, days, sampleMinutes, spaceType, SpaceForecastServlet.OUTPUT_TYPE_JSON);
		
		// Call DbxCentral to get a JSON Report... Then translate it into a Java Object
		HttpRequest request = HttpRequest.newBuilder()
				.uri(URI.create(url))
				.header("Accept", "application/json")
				.GET()
				.build();
		
		_logger.info("Calling DbxCentral for a SpaceForecast on serverName '" + srvName + "' using url='" + url + "'.");
		HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
		String msgBody  = response.body();

		// Read the response (on error, try to "parse" the message body to extract "<title>MSG</title>" to get error message.
		int statusCode = response.statusCode();
		if (statusCode != 200)
		{
			String msgTitle = "";
			
			// Regex to get '<title>', lets use (CASE_INSENSITIVE) and over multiple rows (DOTALL)
			Pattern pattern = Pattern.compile("<title.*?>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
			Matcher matcher = pattern.matcher(msgBody);

			if (matcher.find()) 
			{
				msgTitle = matcher.group(1);
				msgTitle = msgTitle.replace("&apos;", "'").trim();
			}
			else
			{
				// <title> wasn't found... lets strip of all HTML Tags and give that as the message.
				msgTitle = msgBody.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
			}

			throw new RuntimeException("HTTP Error: statusCode=" + statusCode + " ('" + HttpUtils.httpResponceCodeToText(statusCode) + "'), url='" + url + "'. message='" + msgTitle + "'.");
		}

		// Read JSON and return an object
		SpaceForecast forcaster = objectMapper.readValue(msgBody, SpaceForecast.class);
		return forcaster;
	}
}


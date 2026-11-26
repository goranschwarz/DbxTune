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
import java.io.Writer;
import java.util.List;

import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.content.ReportEntryAbstract.ReportingIndexEntry;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;

public interface IReportEntry
{
	public enum MessageType
	{
		/** This will typically be a Abbreviated Mail Message, not holding ALL the information (for example if a Short Message even gets to big) */
		MINIMAL_MESSAGE,
		
		/** This will typically be a Mail Message, not holding ALL the information */
		SHORT_MESSAGE,
		
		/** This will typically be a HTML File/Report holding ALL information */
		FULL_MESSAGE
	};

	/** Check if current message type is MessageType.MINIMAL_MESSAGE */ 
	boolean isMinimalMessageType();

	/** Check if current message type is MessageType.SHORT_MESSAGE */ 
	boolean isShortMessageType();

	/** Check if current message type is MessageType.FULL_MESSAGE */ 
	boolean isFullMessageType();

	/** Set the current message type */
	void setCurrentMessageType(MessageType messageType);

	/** Get the current message type */
	MessageType getCurrentMessageType();
	
	/**
	 * Get Report Message as a text String
	 */
//	String getMsgAsText();

	/**
	 * Get Report Message as a HTML String (do NOT surround with HTML start/end tags)
	 */
	String getMessageText();
	
	/**
	 * Write Report Message as a HTML String (do NOT surround with HTML start/end tags)
	 */
	void writeMessageText(Writer writer, MessageType messageType) throws IOException;


	/**
	 * if we should produce any "minimal message", which can be used for sending "fallback" or "abbreviated" mail messages etc...
	 * 
	 * @return
	 */
	boolean hasMinimalMessageText();

	/**
	 * if we should produce any "short message", which can be used for sending mail messages etc...
	 * 
	 * @return
	 */
	boolean hasShortMessageText();

	/**
	 * Write "short report message", which can be used for sending mail messages etc...
	 * <p>
	 * You can write HTML text or plain text, it's: up to the implementation
	 * 
	 * @param w
	 * @throws IOException 
	 */
//	void writeShortMessageText(Writer w) throws IOException;


	/**
	 * If the ReportEntry has a problem... then print that problem.  
	 * @return
	 */
	String getProblemText();
	
	/**
	 * Text that should be appended "at the end" of each Report Entry
	 * @return
	 */
	String getEndOfReportText();
	
	/**
	 * 
	 */
	String getSubject();

	/**
	 * is this report entry/section enabled or should we skip this...
	 */
	boolean isEnabled();
	
	/** 
	 * Get the configuration 'key' name, for enable/disable this Report Entry 
	 */
	String getIsEnabledConfigKeyName();

	/**
	 * Can this Report entry be enabled/disabled (if true: then we want to write some info about this)
	 * @return
	 */
	boolean canBeDisabled();

	/**
	 * If it's disabled, print the reason for it.<br>
	 * It can for example be:
	 * <ul>
	 *   <li>This report is only supported if DBMS is running on Linux</li>
	 *   <li>This report is only supported if DBMS is running on Windows</li>
	 *   <li>This report is only supported in DBMS Version x.y or above.</li>
	 * </ul>
	 * @return (can be null). The reason Why this entry is disabled.
	 */
	String getDisabledReason();

	
	/**
	 * in what order should the ReportEntries be reported in<br>
	 * return 0 in case the order is not important (then it will be reported in the order the entries are added)
	 */
	default double getReportOrder()
	{
		return 0;
	}

	/**
	 * How much this entry has to report. The report gets the highest level of all entries:
	 * <ul>
	 *   <li>NONE    - Nothing To Report: mail subject 'Daily Report ✅ for: PROD_A1_ASE'</li>
	 *   <li>FYI     - For Your Information (INFO or REPORT alarms, design findings...): 'Daily Report ℹ️ for: PROD_A1_ASE'</li>
	 *   <li>WARNING - warning to look into (WARNING alarms, failed jobs...): 'Daily Report 🟠 for: PROD_A1_ASE'</li>
	 *   <li>ERROR   - something urgent to act on (ERROR alarms, critical findings...): 'Daily Report 🔴 for: PROD_A1_ASE'</li>
	 * </ul>
	 */
	public enum IssueLevel { NONE, FYI, WARNING, ERROR }

	/**
	 * Old style: TRUE == WARNING, FALSE == NONE (see {@link #getIssueLevel()}).<br>
	 * Override {@link #getIssueLevel()} + {@link #getIssueReason()} instead when the entry can be FYI, WARNING or ERROR.
	 */
	default boolean hasIssueToReport()
	{
		return false;
	}

	/** The level of this entry, see {@link IssueLevel} */
	default IssueLevel getIssueLevel()
	{
		return hasIssueToReport() ? IssueLevel.WARNING : IssueLevel.NONE;
	}

	/** Short text (HTML) for the "Report Status" section, why the entry has level FYI, WARNING or ERROR. eg: "2 ERROR alarms" */
	default String getIssueReason()
	{
		return "";
	}

	/**
	 * A few numbers that answer "was it a normal day?", shown in the "key facts" row at the top of the mail.
	 * Label -> value (HTML), for example "CPU busy avg / max" -> "23 % / 71 %". Empty: the entry has none.
	 */
	default java.util.Map<String, String> getKeyFacts()
	{
		return java.util.Collections.emptyMap();
	}

	/**
	 * More numbers for the "AI Analysis" digest: DailySummaryReportDefault writes it, hidden, into the full report, and
	 * DbxCentral builds an LLM prompt from it. The level, the reason and the key facts are written for EVERY entry already:
	 * this is only what the entry has on top of that, typically the top rows of its main table
	 * ({@code ReportEntryAbstract.llmDigestRows}) or the numbers of a chart ({@code ReportChartAbstract.llmDigestSeries}).
	 * <p>
	 * Numbers and names only: NEVER SQL text, error message texts or data values (they would leave the site).
	 *
	 * @return plain text (a few lines), or null when there is nothing more
	 */
	default String getLlmDigest()
	{
		return null;
	}

	/**
	 * Create Report entry with data from the database...
	 * @param conn            Connection to the DBMS which stores data
	 * @param srvName         Name of the DBMS Server Instance
	 * @param pcsSavedConf    any configuration saved in the pcs
	 * @param localConf       local configuration (same as <code>Configuration conf = Configuration.getCombinedConfiguration()</code>)

	 * @return
	 */
	void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf);

	/**
	 * Get any of the ResultSetTableModel created in the "create(...)" method
	 * 
	 * @param whatData    if the create() method generated many Results 
	 * @return
	 */
	default ResultSetTableModel getData(String whatData)
	{
		return null;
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
	void checkForIssuesBeforeCreate(DbxConnection conn);

	
	/**
	 * Get tables that we depends on in this Report<br>
	 * If we can't find them all, then this Report Entry wont be created.<br>
	 * Instead a error message will be displayed that we are missing that table.
	 * 
	 * @return a Array of tables (null = no mandatory tables). One entry in the array should look like [SchemaName.]TableName
	 */
	String[] getMandatoryTables();

	/**
	 * Checks if there are any problems... indicated by: setProblemException() or setProblemStr()
	 *  
	 * @return
	 */
	boolean hasProblem();

	boolean hasWarningMsg();
	String getWarningMsg();

	String getInfoMsg();
	boolean hasInfogMsg();

	/**
	 * Create any needed indexes for helping the report entry to execute faster
	 * @param connection
	 */
	void createReportingIndexes(DbxConnection connection);

	/**
	 * Get any index that is needed 
	 * @return
	 */
	List<ReportingIndexEntry> getReportingIndexes();

	/**
	 * Set how long it took to create/execute this report
	 * @param msDiffNow
	 */
	void setExecTime(long ms);

	/**
	 * Get how long it took to create/execute this report
	 */
	long getExecTime();

	/** Set the Start time */
	void setExecStartTime();
	
	/** Set the End time, also calculates and does: setExecTime() */
	void setExecEndTime();

	/** Get the Start time */
	long getExecStartTime();
	
	/** Get the End time */
	long getExecEndTime();
	

//	/**
//	 * Create Report entry with data from the database...
//	 * @param conn
//	 * @return
//	 */
//	ResultSetTableModel createData(DbxConnection conn);
//
//	/** 
//	 * Any exceptions when getting data?
//	 */
//	Exception getExecption();
	
	
	/**
	 * Check if status entry in the "head" report exists 
	 * @param statusKey
	 * @return if the value has previously been set or not
	 */
	boolean hasStatusEntry(String statusKey);

	/**
	 * Set status entry in the "head" report 
	 * 
	 * @param statusKey    name of the status
	 * @return The previous value, if not previously set it will be null
	 */
	Object setStatusEntry(String statusKey);
	
	/**
	 * Called at start of writing a Report Entry, so we can track some statistics
	 * @param writer
	 * @param fullMessage
	 */
	void beginWriteEntry(Writer writer, MessageType messageType);

	/**
	 * Called at start of writing a Report Entry, so we can track some statistics
	 * @param writer
	 * @param fullMessage
	 */
	void endWriteEntry(Writer writer, MessageType messageType);

	/**
	 * Get how many characters (in KB) that was written in this section
	 * 
	 * @param messageType
	 * @return Number of chars written
	 */
	long getCharsWrittenKb(MessageType messageType);
	
	/** Should we start this section with a open or closed section */
	boolean isCollapsedHeader();

	/** If we should start this section as a open or closed section */
	IReportEntry withCollapsedHeader(boolean collapsedHeader);

	/** Default DSR JDBC Query Timeout. Use as a fallback if NOT set by setDsrQueryTimeoutInSec() */
	int getDsrQueryTimeoutInSecDefault();

	/** Set JDBC Query Timeout for DSR Queries  */
	void setDsrQueryTimeoutInSec(int seconds);

	/** Get JDBC Query Timeout for DSR Queries  */
	int getDsrQueryTimeoutInSec();
}

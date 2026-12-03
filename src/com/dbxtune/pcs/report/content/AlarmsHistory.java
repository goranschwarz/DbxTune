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
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.text.StringEscapeUtils;

import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.PersistWriterBase;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

public class AlarmsHistory
extends ReportEntryAbstract
{
//	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	
	private ResultSetTableModel _summaryRstm;
	private ResultSetTableModel _shortRstm;
	private ResultSetTableModel _fullRstm;

	// One row per alarm (RAISE + its CANCEL), see pairRaiseWithCancel(). Counted on the short list
	private int                 _alarmRaised          = 0; // RAISE rows in the period
	private int                 _alarmCancelled       = 0; // ... that have a CANCEL
	private int                 _alarmActive          = 0; // ... without CANCEL, still in the active alarms table
	private int                 _alarmNoCancel        = 0; // ... without CANCEL, not active (lost at collector restart?)
	private int                 _alarmRaisedBefore    = 0; // CANCEL rows in the period, raised before the period
	private Set<String>         _activeAlarmIds       = new HashSet<>();
	private Set<String>         _activeAlarmKeys      = new HashSet<>();

	/** Above this many alarm rows the list is collapsed (the summary is shown first anyway) */
	private static final int SHORT_LIST_SHOW_MAX_ROWS = 30;
	private boolean             _hasCancelDescription = false; // column 'cancelDescription' does not exist in older recordings
	private boolean             _hasAlarmAction       = false; // column 'alarmAction' does not exist in older recordings
	@PropDoc(level = Level.PUBLIC, desc = "Alarm History: list ACCEPTED alarms (property '<AlarmEventClass>.action=accepted') one row per raise. false = only in the Summary table and the counts.")
	public static final String  PROPKEY_acceptedListEachRaise = "DailySummaryReport.AlarmHistory.accepted.listEachRaise";
	public static final boolean DEFAULT_acceptedListEachRaise = false;

	private int                 _acceptedFolded       = 0; // ACCEPTED raises left out of the per-raise list
	private int[]               _raiseCountByLevel    = new int[4]; // [0] = ERROR, [1] = WARNING, [2] = FYI, [3] = ACCEPTED, see countByIssueLevel()
//	private Exception           _problem = null;
	

	public AlarmsHistory(DailySummaryReportAbstract reportingInstance)
	{
		super(reportingInstance);
	}

	@Override
	public boolean hasMinimalMessageText()
	{
		return true;
	}

	@Override
	public boolean hasShortMessageText()
	{
		return true;
	}

//	@Override
//	public void writeShortMessageText(Writer w)
//	throws IOException
//	{
//		writeMessageText(w, false);
//	}
//
//	@Override
//	public void writeMessageText(Writer w)
//	throws IOException
//	{
//		writeMessageText(w, true);
//	}

	@Override
	public void writeMessageText(Writer sb, MessageType messageType)
	throws IOException
	{
		if (_shortRstm.getRowCount() == 0 && _acceptedFolded == 0)
		{
			sb.append("No Alarms has been reported <br> \n");
		}
		else
		{
			// Get a description of this section, and column names
			sb.append(getSectionDescriptionHtml(_shortRstm, true));
			
			// Summary first: one row per alarm and object, so 90 raises of the same alarm is 1 line
			if (_summaryRstm != null && _summaryRstm.getRowCount() > 0)
			{
				sb.append("<b>Summary:</b> one row per alarm and object (" + _summaryRstm.getRowCount() + " rows). "
						+ "Column 'alarmAction': <code>ALARM</code> = sent to the alarm writers (mail, Teams...), <code>REPORT</code> = only recorded here, "
						+ "<code>ACCEPTED</code> = only recorded here and not flagged (property '&lt;AlarmEventClass&gt;.action').<br>\n");
				sb.append(_summaryRstm.toHtmlTableString("sortable", true, true, null, new AlarmBadgeTableStringRenderer()));
				sb.append("<br>\n");
			}

			// eg: "Alarms raised in period: 21 (19 cancelled, 1 still active, 1 without CANCEL). Cancelled in period, raised before it: 2"
			String countLine = "Alarms raised in period: <b>" + _alarmRaised + "</b> (" + _alarmCancelled + " cancelled"
					+ (_alarmActive   > 0 ? ", " + _alarmActive   + " still active" : "")
					+ (_alarmNoCancel > 0 ? ", " + _alarmNoCancel + " without CANCEL " + infoLabel("", "Not in the active alarms table either: still active, or the CANCEL was lost at a collector restart") : "")
					+ ")"
					+ (_alarmRaisedBefore > 0 ? ". Cancelled in period, raised before it: <b>" + _alarmRaisedBefore + "</b>" : "");
			sb.append(countLine + "<br>\n");
			sb.append("One row per alarm: the RAISE, with Duration and Cancel Description from its CANCEL.<br>\n");
			if (_acceptedFolded > 0)
				sb.append(_acceptedFolded + " ACCEPTED raise(s) are not listed one by one: see the Summary above. "
						+ "To list them, set property <code>" + PROPKEY_acceptedListEachRaise + "=true</code>.<br>\n");
			if (_shortRstm.getRowCount() == 0)
			{
				// all raises were ACCEPTED (folded): nothing to list
			}
			else if (_shortRstm.getRowCount() <= SHORT_LIST_SHOW_MAX_ROWS)
				sb.append(_shortRstm.toHtmlTableString("sortable", true, true, null, new AlarmBadgeTableStringRenderer(true)));
			else
				sb.append( msOutlookAlternateText(createShowHideDiv("alarmHistoryShort", false, "Show/Hide all " + _shortRstm.getRowCount() + " Alarms...", _shortRstm.toHtmlTableString("sortable", true, true, null, new AlarmBadgeTableStringRenderer(true))), "Alarm History", null) );
			
//			if (isFullMessageType() && _fullRstm != null)
			if (_fullRstm != null && isFullMessageType())
			{
				// Make output more readable, in a 2 column table
				// put "xmp" tags around the data: <xmp>cellContent</xmp>, for some columns
				Map<String, String> colNameValueTagMap = null;
//				Map<String, String> colNameValueTagMap = new HashMap<>();
//				colNameValueTagMap.put("extendedDescription",     "xmp");
//				colNameValueTagMap.put("lastExtendedDescription", "xmp");
//TODO; // make formatter that are intelligent and can see if it's HTML or plain text that was stored (otherwise we wont see GRAPHS/CHARTS)
//TODO; // Should we really leave this out for SHORT message ???

				String  divId       = "alarmHistoryDetails";
				boolean showAtStart = false;
				String  htmlContent = _fullRstm.toHtmlTablesVerticalString("sortable", colNameValueTagMap);

				String showHideDiv = "<br>" + createShowHideDiv(divId, showAtStart, "Show/Hide Alarm History Details...", htmlContent);

				sb.append( msOutlookAlternateText(showHideDiv, "Alarm History Details", null) );
			}
		}
	}

	@Override
	public boolean canBeDisabled()
	{
		return false;
	}

	@Override
	public String getSubject()
	{
		return "Alarm History";
	}

	@Override
	public IssueLevel getIssueLevel()
	{
		if (_shortRstm == null || _shortRstm.getRowCount() == 0)
			return IssueLevel.NONE;

		if (_raiseCountByLevel[0] > 0) return IssueLevel.ERROR;
		if (_raiseCountByLevel[1] > 0) return IssueLevel.WARNING;
		if (_raiseCountByLevel[2] > 0) return IssueLevel.FYI;

		// Only alarms with action ACCEPTED (property '<AlarmEventClass>.action'): listed, but not flagged
		boolean allAccepted = true;
		for (int r = 0; r < _shortRstm.getRowCount(); r++)
		{
			if ( ! AlarmEvent.Action.ACCEPTED.name().equalsIgnoreCase(_shortRstm.getValueAsString(r, "alarmAction", false, "")) )
			{
				allAccepted = false;
				break;
			}
		}
		if (allAccepted)
			return IssueLevel.NONE;

		// Only CANCEL rows (raised before the period) is also FYI
		return IssueLevel.FYI;
	}

	@Override
	public String getIssueReason()
	{
		return issueReason(_raiseCountByLevel, "raised", (_shortRstm == null ? 0 : _shortRstm.getRowCount()) + _acceptedFolded);
	}

	@Override
	public java.util.Map<String, String> getKeyFacts()
	{
		int error   = _raiseCountByLevel[0];
		int warning = _raiseCountByLevel[1];
		int fyi      = _raiseCountByLevel[2];
		int accepted = _raiseCountByLevel[3];
		String detail = error > 0 && warning > 0 ? error + " ERROR, " + warning + " WARNING"
		              : error > 0                ? error + " ERROR"
		              : warning > 0              ? warning + " WARNING"
		              :                            "0 WARNING/ERROR";
		if (accepted > 0)
			detail += ", " + accepted + " ACCEPTED";
		return java.util.Map.of("Alarms raised", "<b>" + (error + warning + fyi + accepted) + "</b> <span style='color:#5d6878;'>(" + detail + ")</span>");
	}

	@Override
	public String getLlmDigest()
	{
		// extraInfo = the alarm's object (database, table, ...); NOT the description (it can hold SQL text)
		return llmDigestRows(_summaryRstm, 25, "alarmClass", "alarmAction", "severity", "extraInfo", "Count", "firstRaise", "lastRaise");
	}

	/**
	 * Count alarms per level, from rows with columns: severity, alarmAction, cnt
	 * <ul>
	 *   <li>[0] ERROR:   ERROR alarms that were sent to the alarm writers (alarmAction ALARM, or NULL/missing in older recordings)</li>
	 *   <li>[1] WARNING: WARNING (or other non-INFO/non-ERROR) alarms that were sent to the alarm writers (alarmAction ALARM, or NULL/missing)</li>
	 *   <li>[2] FYI:     INFO alarms, or alarms that were only recorded (alarmAction REPORT)</li>
	 *   <li>[3] ACCEPTED: alarms with alarmAction ACCEPTED (any severity): listed, but not counted for the Issue Level</li>
	 * </ul>
	 */
	static int[] countByIssueLevel(ResultSetTableModel rstm)
	{
		int[] count = new int[4];
		if (rstm == null)
			return count;

		for (int r = 0; r < rstm.getRowCount(); r++)
		{
			String severity = rstm.getValueAsString (r, "severity",    false, "");
			String action   = rstm.getValueAsString (r, "alarmAction", false, "");
			int    cnt      = rstm.getValueAsInteger(r, "cnt",         false, 0);

			boolean isFyi = "INFO".equalsIgnoreCase(severity) || "REPORT".equalsIgnoreCase(action);
			if (AlarmEvent.Action.ACCEPTED.name().equalsIgnoreCase(action))
				count[3] += cnt;
			else if (isFyi)
				count[2] += cnt;
			else if ("ERROR".equalsIgnoreCase(severity))
				count[0] += cnt;
			else
				count[1] += cnt;
		}
		return count;
	}

	/** eg: "1 ERROR + 2 WARNING alarm(s) raised, 5 FYI alarm(s) (INFO, or action REPORT), 3 ACCEPTED alarm(s) (not counted)" */
	static String issueReason(int[] countByLevel, String verb, int rowCount)
	{
		String accepted = countByLevel[3] > 0 ? countByLevel[3] + " ACCEPTED alarm(s) (not counted)" : "";

		if (countByLevel[0] == 0 && countByLevel[1] == 0 && countByLevel[2] == 0)
		{
			int cancelCount = rowCount - countByLevel[3];
			if (cancelCount <= 0)
				return accepted;
			return cancelCount + " alarm cancel(s), of alarms raised before the report period" + (accepted.isEmpty() ? "" : ", " + accepted);
		}

		String reason = "";
		if (countByLevel[0] > 0 && countByLevel[1] > 0)
			reason += countByLevel[0] + " ERROR + " + countByLevel[1] + " WARNING alarm(s) " + verb;
		else if (countByLevel[0] > 0)
			reason += countByLevel[0] + " ERROR alarm(s) " + verb;
		else if (countByLevel[1] > 0)
			reason += countByLevel[1] + " WARNING alarm(s) " + verb;

		if (countByLevel[2] > 0)
			reason += (reason.isEmpty() ? "" : ", ") + countByLevel[2] + " FYI alarm(s) (INFO, or action REPORT)";
		if ( ! accepted.isEmpty() )
			reason += ", " + accepted;
		return reason;
	}


	@Override
	public String[] getMandatoryTables()
	{
		String schemaName = getReportingInstance().getDbmsSchemaName();

		return new String[] { PersistWriterBase.getTableName(null, schemaName, PersistWriterBase.ALARM_HISTORY, null, false) };
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		// just to get Column names
		String schemaName = getReportingInstance().getDbmsSchemaName();
		String dummySql = "select * from " + PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.ALARM_HISTORY, null, true) + " where 1 = 2";
		ResultSetTableModel dummyRstm = executeQuery(conn, dummySql, true, "metadata");
		_hasCancelDescription = dummyRstm.hasColumnNoCase("cancelDescription");
		_hasAlarmAction       = dummyRstm.hasColumnNoCase("alarmAction");

		// Active alarms: a RAISE without CANCEL is 'Active' (in this table) or 'Active?' (not)
		ResultSetTableModel activeRstm = executeQuery(conn, "select * from " + PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.ALARM_ACTIVE, null, true), true, "Active Alarms");
		for (int r = 0; r < activeRstm.getRowCount(); r++)
		{
			if (activeRstm.hasColumnNoCase("alarmId"))
				_activeAlarmIds.add(activeRstm.getValueAsString(r, "alarmId", false, ""));
			_activeAlarmKeys.add(alarmKey(activeRstm, r));
		}

		getAlarmsHistorySummary(conn);
		getAlarmsHistoryShort(conn);
		getAlarmsHistoryFull(conn);

		// Raised alarms per severity and action: decides the Issue Level (NTR / FYI / WARNING / ERROR)
		String sql = "select [severity], " + (_hasAlarmAction ? "[alarmAction]" : "cast(null as varchar(10))") + " as [alarmAction], count(*) as [cnt] \n" +
		             "from " + PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.ALARM_HISTORY, null, true) + " \n" +
		             "where [action] = 'RAISE' \n" +
		             getReportPeriodSqlWhere("eventTime") +
		             "group by [severity]" + (_hasAlarmAction ? ", [alarmAction]" : "") + " \n";
		_raiseCountByLevel = countByIssueLevel( executeQuery(conn, sql, true, "Alarm History Count by Level") );
	}

	/** One row per alarm and object (alarmClass + serviceInfo + extraInfo): how many raises, first and last */
	public void getAlarmsHistorySummary(DbxConnection conn)
	{
		String schemaName = getReportingInstance().getDbmsSchemaName();

		// 'action': what the collector did with the alarm: ALARM = sent, REPORT = only recorded (column 'alarmAction'; older recordings have no such column = ALARM)
		String actionCol = _hasAlarmAction ? "coalesce(max([alarmAction]), 'ALARM')" : "cast('ALARM' as varchar(10))";

		// Highest severity: NOT max([severity]), as a string 'WARNING' > 'ERROR' (an alarm raised as both WARNING and ERROR showed WARNING)
		String severityCol = "case max(case [severity] when 'ERROR' then 3 when 'WARNING' then 2 when 'INFO' then 1 else 0 end) \n" +
		                     "  when 3 then 'ERROR' when 2 then 'WARNING' when 1 then 'INFO' else max([severity]) end";

		String sql = "select [alarmClass], count(*) as [Count], " + actionCol + " as [alarmAction], " + severityCol + " as [severity], [serviceInfo], [extraInfo], min([eventTime]) as [firstRaise], max([eventTime]) as [lastRaise] \n" +
		             "from " + PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.ALARM_HISTORY, null, true) + " \n" +
		             "where [action] = 'RAISE' \n" +
		             getReportPeriodSqlWhere("eventTime") +
		             "group by [alarmClass], [serviceInfo], [extraInfo] \n" +
		             "order by count(*) desc, min([eventTime])";

		_summaryRstm = executeQuery(conn, sql, true, "Alarm History Summary");
	}

	@Override
	public ResultSetTableModel getData(String whatData)
	{
		if ("summary".equals(whatData)) return _summaryRstm;
		if ("short".equals(whatData)) return _shortRstm;
		if ("full" .equals(whatData)) return _fullRstm;

		return null;
	}
	

	/**
	 * Set descriptions for the table, and the columns
	 */
	private void setSectionDescription(ResultSetTableModel rstm)
	{
		if (rstm == null)
			return;

		rstm.setDescription("This is a description of all Alarms that was raised/closed for the report period.<br>" +
				"First a <i>short</i> list will be displayed (in tabular format), one row per alarm. <br>" +
				"Second a <i>detailed</i> list will be displayed (one 2 column table for each row in the <i>short</i> list). <br>" +
				"");

//		_shortRstm.setColumnDescription(colName, desc);
	}

	/**
	 * RAISE rows in the report period, and CANCEL rows from the start of the report period (also after its end: they close alarms raised in the period).
	 * See pairRaiseWithCancel()
	 */
	private String getRaiseCancelSqlWhere()
	{
		Timestamp beginTime = getReportingInstance().getReportPeriodBeginTime();
		return "where ( ([action] = 'RAISE' \n" + getReportPeriodSqlWhere("eventTime") + "      ) \n" +
		       "     or ([action] = 'CANCEL' \n" + (beginTime == null ? "" : "  AND [eventTime] >= '" + beginTime + "' \n") + "      ) ) \n";
	}

	public void getAlarmsHistoryShort(DbxConnection conn)
	{
		String sql;
		String schemaName = getReportingInstance().getDbmsSchemaName();

		// Get Alarms
		sql = "select [action], [duration], [eventTime], [alarmClass], [serviceInfo], [extraInfo], [severity], [state], [description] \n" +
		      (_hasAlarmAction ? "    ,[alarmAction] \n" : "") + // shown as a tag after 'alarmClass
		      (_hasCancelDescription ? "    ,[cancelDescription] \n" : "") +
		      "    ,[alarmId], [serviceType], [serviceName] \n" + // only used to pair RAISE with CANCEL, removed below
		      "from " + PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.ALARM_HISTORY, null, true) + " \n" +
		      getRaiseCancelSqlWhere() +
		      "order by [eventTime]";

		_shortRstm = executeQuery(conn, sql, true, "Alarm History Short");
		int[] counts = pairRaiseWithCancel(_shortRstm);
		_alarmRaised       = counts[0];
		_alarmCancelled    = counts[1];
		_alarmActive       = counts[2];
		_alarmNoCancel     = counts[3];
		_alarmRaisedBefore = counts[4];
		_shortRstm.removeColumnNoCase("alarmId");
		_shortRstm.removeColumnNoCase("serviceType");
		_shortRstm.removeColumnNoCase("serviceName");

		// ACCEPTED alarms (property '<AlarmEventClass>.action'): only in the Summary and the counts, not one row per raise
		_acceptedFolded = 0;
		if (_hasAlarmAction && ! Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_acceptedListEachRaise, DEFAULT_acceptedListEachRaise))
			_acceptedFolded = _shortRstm.removeRows("alarmAction", List.of(AlarmEvent.Action.ACCEPTED.name())).size();

		// Describe the table
		setSectionDescription(_shortRstm);
	}

	public void getAlarmsHistoryFull(DbxConnection conn)
	{
		String sql;
		String schemaName = getReportingInstance().getDbmsSchemaName();

		// Get Alarms
		sql = "select \n" +
		      "     [action],                 \n" +
		      "     [duration],               \n" +
		      "     [eventTime],              \n" +
		      "     [alarmClass],             \n" +
		      (_hasAlarmAction ? "     [alarmAction],            \n" : "") +
		      "     [serviceType],            \n" +
		      "     [serviceName],            \n" +
		      "     [serviceInfo],            \n" +
		      "     [extraInfo],              \n" +
		      "     [category],               \n" +
		      "     [severity],               \n" +
		      "     [state],                  \n" +
		      "     [alarmId],                \n" +
		      "     [repeatCnt],              \n" +
		      "     [createTime],             \n" +
		      "     [cancelTime],             \n" +
		      "     [timeToLive],             \n" +
		      "     [threshold],              \n" +
		      "     [data],                   \n" +
		      "     [lastData],               \n" +
		      "     [description],            \n" +
		      "     [lastDescription],        \n" +
		      "     [extendedDescription],    \n" +
		      "     [lastExtendedDescription],\n" +
		      "     [alarmOptions]            \n" +
		      (_hasCancelDescription ? "    ,[cancelDescription]       \n" : "") +
		      "from " + PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.ALARM_HISTORY, null, true) + " \n" +
		      getRaiseCancelSqlWhere() +
		      "order by [eventTime]";

		// Note: Truncate any cells above 128K
		boolean truncateLongCells = true;

		_fullRstm = executeQuery(conn, sql, true, "Alarm History Full", truncateLongCells);
		pairRaiseWithCancel(_fullRstm);

		// ACCEPTED: not in the details either (as the short list)
		if (_hasAlarmAction && ! Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_acceptedListEachRaise, DEFAULT_acceptedListEachRaise))
			_fullRstm.removeRows("alarmAction", List.of(AlarmEvent.Action.ACCEPTED.name()));

		// Highlight sort column
		_shortRstm.setHighlightSortColumns("eventTime");
	}

	/** The alarm's identity: the primary key of the active alarms table (not alarmId: it changes when active alarms are not restored at collector restart) */
	private static String alarmKey(ResultSetTableModel rstm, int r)
	{
		return rstm.getValueAsString(r, "alarmClass",  false, "") + "|"
		     + rstm.getValueAsString(r, "serviceType", false, "") + "|"
		     + rstm.getValueAsString(r, "serviceName", false, "") + "|"
		     + rstm.getValueAsString(r, "serviceInfo", false, "") + "|"
		     + rstm.getValueAsString(r, "extraInfo",   false, "") + "|"
		     + rstm.getValueAsString(r, "severity",    false, "");
	}

	/**
	 * One row per alarm, as the Historical Alarms dialog in DbxCentral (dbxHistAlarms.js, _histAlarmMatchEvents):
	 * <ul>
	 *   <li>Each RAISE gets its CANCEL: same alarmId, else the nearest later CANCEL of the same alarm (see alarmKey) that has no RAISE of its own.</li>
	 *   <li>The RAISE row gets the CANCEL's 'duration' (raise to cancel, plus the alarm's time threshold), 'cancelTime' and 'cancelDescription' (at the end of 'description'). The CANCEL row is removed.</li>
	 *   <li>A RAISE without CANCEL: 'duration' is <i>Active</i> (in the active alarms table) or <i>Active?</i> (still active, or the CANCEL was lost at collector restart).</li>
	 *   <li>A CANCEL without RAISE (raised before the report period) stays as its own row. CANCELs after the report period are only used for pairing.</li>
	 * </ul>
	 * The 'cancelDescription' column is removed (it's in 'description' now).
	 *
	 * @return counts: [0] = RAISE rows, [1] = ... with CANCEL, [2] = ... still active, [3] = ... without CANCEL and not active, [4] = CANCEL rows raised before the period
	 */
	private int[] pairRaiseWithCancel(ResultSetTableModel rstm)
	{
		int[] counts = new int[5];
		if (rstm == null)
			return counts;

		boolean hasCancelDesc = rstm.hasColumnNoCase("cancelDescription");
		Timestamp periodEnd   = getReportingInstance().getReportPeriodEndTime();

		// CANCEL lookups
		Set<String>                raiseIds    = new HashSet<>();
		Map<String, Integer>       cancelById  = new HashMap<>();
		Map<String, List<Integer>> cancelByKey = new HashMap<>(); // in eventTime order
		for (int r = 0; r < rstm.getRowCount(); r++)
		{
			String alarmId = rstm.getValueAsString(r, "alarmId", false, "");
			if ("RAISE".equalsIgnoreCase(rstm.getValueAsString(r, "action", false, "")))
			{
				if (!alarmId.isEmpty())
					raiseIds.add(alarmId);
				continue;
			}
			if (!alarmId.isEmpty())
				cancelById.put(alarmId, r);
			cancelByKey.computeIfAbsent(alarmKey(rstm, r), k -> new ArrayList<>()).add(r);
		}

		boolean[] cancelUsed = new boolean[rstm.getRowCount()];
		for (int r = 0; r < rstm.getRowCount(); r++)
		{
			if (!"RAISE".equalsIgnoreCase(rstm.getValueAsString(r, "action", false, "")))
				continue;
			counts[0]++;

			String    alarmId   = rstm.getValueAsString   (r, "alarmId",   false, "");
			String    key       = alarmKey(rstm, r);
			Timestamp raiseTime = rstm.getValueAsTimestamp(r, "eventTime", false, null);
			boolean   activeId  = !alarmId.isEmpty() && _activeAlarmIds.contains(alarmId);

			// Same alarmId
			int c = alarmId.isEmpty() ? -1 : cancelById.getOrDefault(alarmId, -1);
			if (c >= 0 && (cancelUsed[c] || isBefore(rstm.getValueAsTimestamp(c, "eventTime", false, null), raiseTime)))
				c = -1;

			// Else the nearest later CANCEL of the same alarm (not while this alarmId is active, and not a CANCEL that has its own RAISE)
			if (c < 0 && !activeId)
			{
				for (int cc : cancelByKey.getOrDefault(key, List.of()))
				{
					String ccId = rstm.getValueAsString(cc, "alarmId", false, "");
					if (cancelUsed[cc] || raiseIds.contains(ccId) || isBefore(rstm.getValueAsTimestamp(cc, "eventTime", false, null), raiseTime))
						continue;
					c = cc;
					break;
				}
			}

			if (c >= 0)
			{
				counts[1]++;
				cancelUsed[c] = true;
				rstm.setValueAtWithOverride(rstm.getValueAsString(c, "duration", false, ""), r, "duration");
				if (rstm.hasColumnNoCase("cancelTime"))
					rstm.setValueAtWithOverride(rstm.getValueAsTimestamp(c, "eventTime", false, null), r, "cancelTime");
				if (hasCancelDesc)
					appendCancelDescription(rstm, r, rstm.getValueAsString(c, "cancelDescription", false, ""));
			}
			else if (activeId || _activeAlarmKeys.contains(key))
			{
				counts[2]++;
				rstm.setValueAtWithOverride("<span style='color:red; font-weight:600;'>Active</span>", r, "duration");
			}
			else
			{
				counts[3]++;
				rstm.setValueAtWithOverride("<span style='color:orange;' title='No CANCEL found: still active? or closed by collector restart'>Active?</span>", r, "duration");
			}
		}

		// CANCEL rows: paired = remove; after the report period = remove (only used for pairing); else raised before the period = keep
		for (int r = rstm.getRowCount() - 1; r >= 0; r--)
		{
			if ("RAISE".equalsIgnoreCase(rstm.getValueAsString(r, "action", false, "")))
				continue;

			if (cancelUsed[r] || (periodEnd != null && isBefore(periodEnd, rstm.getValueAsTimestamp(r, "eventTime", false, null))))
			{
				rstm.removeRow(r);
				continue;
			}
			counts[4]++;
			rstm.setValueAtWithOverride(rstm.getValueAsString(r, "duration", false, "") + "<br><i>raised before the report period</i>", r, "duration");
			if (hasCancelDesc)
				appendCancelDescription(rstm, r, rstm.getValueAsString(r, "cancelDescription", false, ""));
		}

		rstm.removeColumnNoCase("cancelDescription");
		return counts;
	}

	/** a before b (false if any is null) */
	private static boolean isBefore(Timestamp a, Timestamp b)
	{
		return a != null && b != null && a.before(b);
	}

	/** Add the 'cancelDescription' (how things looked when the alarm went away) at the end of 'description' */
	private static void appendCancelDescription(ResultSetTableModel rstm, int r, String cancelDesc)
	{
		if (cancelDesc == null || cancelDesc.isBlank())
			return;
		String desc = rstm.getValueAsString(r, "description", false, "");
		rstm.setValueAtWithOverride(desc + "<br><b>Cancel Description:</b> " + StringEscapeUtils.escapeHtml4(cancelDesc), r, "description");
	}
}

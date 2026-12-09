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
package com.dbxtune.mgt.controllers;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.dbxtune.CounterCollectorThreadNoGui;
import com.dbxtune.CounterController;
import com.dbxtune.ICounterController;
import com.dbxtune.Version;
import com.dbxtune.central.controllers.Helper;
import com.dbxtune.central.lmetrics.LocalMetricsCounterController;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.DependsOnCmPostponeException;
import com.dbxtune.cm.LostConnectionException;
import com.dbxtune.cm.NoValidRowsInSample;
import com.dbxtune.gui.GuiLogAppender;
import com.dbxtune.gui.Log4jLogRecord;
import com.dbxtune.gui.Log4jTableModel;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.utils.Memory;
import com.dbxtune.utils.ServletUtils;
import com.dbxtune.utils.StringUtil;

/**
 * GET {@code /api/mgt/errors}: what is wrong with the monitoring itself (used by DbxCentral's MCP tool 'get_errors').
 * <ul>
 *   <li>The WARN/ERROR messages this process keeps in memory ({@link GuiLogAppender}), grouped (numbers and quoted strings ignored)</li>
 *   <li>Health findings: not connected, CMs that fail / miss DBMS configuration / are slow, PCS writer behind, heap</li>
 *   <li>CM problems ({@link CountersModel#getCmIssues()}): where the CM itself may need a change (duplicate PK, PCS insert, SQL error, ...)</li>
 * </ul>
 * Parameters: action=summary|list|health|cm-issues, sinceMs=epoch-ms, level=WARN|ERROR, limit=100, includeStacktrace=false
 * <p>
 * DbxCentral calls {@link #getErrors} directly for its own process.
 */
public class ErrorsServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;

	/** Message grouping: a quoted value ('...' or "...") and a plain name (kept as is, like a CM name) */
	private static final Pattern QUOTED     = Pattern.compile("'[^']*'|\"[^\"]*\"");
	private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.$#]{0,60}");

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		ServletOutputStream out = resp.getOutputStream();

		boolean isAuthorized = ServletUtils.checkBasicOrTokenAuthentication(req, resp, out);
		if ( ! isAuthorized )
			return;

		String  action            = Helper.getParameter(req, "action", "summary");
		long    sinceMs           = StringUtil.parseLong(Helper.getParameter(req, "sinceMs", "0"), 0);
		boolean errorOnly         = "ERROR".equalsIgnoreCase(Helper.getParameter(req, "level", "WARN"));
		int     limit             = StringUtil.parseInt(Helper.getParameter(req, "limit", "100"), 100);
		boolean includeStacktrace = StringUtil.parseBoolean(Helper.getParameter(req, "includeStacktrace", "false"), false);

		Helper.createObjectMapper().writeValue(out, getErrors(action, sinceMs, errorOnly, limit, includeStacktrace));
		out.flush();
		out.close();
	}

	/**
	 * Build the answer (for this process: a Collector or DbxCentral)
	 *
	 * @param action             summary (groups + health + cmIssues), list (the messages, newest first), health, cm-issues
	 * @param sinceMs            only messages/issues after this time (0 = all that is kept)
	 * @param errorOnly          only ERROR (and FATAL), not WARN
	 * @param limit              max groups/messages
	 * @param includeStacktrace  list: add the stack trace (at most 40 lines)
	 */
	public static Map<String, Object> getErrors(String action, long sinceMs, boolean errorOnly, int limit, boolean includeStacktrace)
	{
		SimpleDateFormat tsFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		boolean doLog      = "summary".equals(action) || "list".equals(action);
		boolean doHealth   = "summary".equals(action) || "health".equals(action);
		boolean doCmIssues = "summary".equals(action) || "cm-issues".equals(action);
		if (limit <= 0)
			limit = 100;

		// In DbxCentral the CounterController (if any) is the one of the Local Metrics (DbxCentral's own host monitoring)
		ICounterController cc = CounterController.hasInstance() ? CounterController.getInstance() : null;
		boolean isCentral = cc == null || cc instanceof LocalMetricsCounterController;

		Map<String, Object> root = new LinkedHashMap<>();
		root.put("process", isCentral ? "DbxCentral" : "collector");
		if ( ! isCentral )
			root.put("srvName", cc.getServerName());
		root.put("appName", Version.getAppName());
		root.put("version", Version.getVersionStr());
		if (sinceMs > 0)
			root.put("since", tsFmt.format(new Date(sinceMs)));

		//------------------------------------------------------
		// Log messages (in memory: the last N WARN/ERROR)
		//------------------------------------------------------
		if (doLog)
		{
			Log4jTableModel tm = GuiLogAppender.getTableModel();
			List<Log4jLogRecord> records = tm == null ? Collections.emptyList() : tm.getRecordsSnapshot();

			List<Log4jLogRecord> selected = new ArrayList<>();
			int warnCount  = 0;
			int errorCount = 0;
			for (Log4jLogRecord rec : records)
			{
				if (rec.getTimeMs() < sinceMs)
					continue;
				boolean isError = rec.isSevereLevel();
				if ( ! isError && ! rec.isWarningLevel() )
					continue;
				if (errorOnly && ! isError)
					continue;
				if (isError) errorCount++; else warnCount++;
				selected.add(rec);
			}

			Map<String, Object> logInfo = new LinkedHashMap<>();
			logInfo.put("keptInMemory", records.size());
			logInfo.put("maxInMemory",  tm == null ? 0 : tm.getMaxRecords());
			if ( ! records.isEmpty() )
				logInfo.put("oldestKept", tsFmt.format(new Date(records.get(0).getTimeMs())));
			logInfo.put("warnCount",    warnCount);
			logInfo.put("errorCount",   errorCount);
			logInfo.put("note",         "Only the last " + (tm == null ? 0 : tm.getMaxRecords()) + " WARN/ERROR messages are kept in memory (lost at a restart). Older ones: the log file.");
			root.put("log", logInfo);

			if ("summary".equals(action))
			{
				// Group by: level + logger + the message without numbers and quoted values
				Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
				for (Log4jLogRecord rec : selected)
				{
					String msg = rec.getMessage() == null ? "" : rec.getMessage();
					// quoted values become '?', except plain names (like a CM name: 'CmIndexOpStat'), so the groups stay per CM/object
					String normalized = QUOTED.matcher(msg).replaceAll(mr -> {
								String q = mr.group();
								return Matcher.quoteReplacement(PLAIN_NAME.matcher(q.substring(1, q.length() - 1)).matches() ? q : q.charAt(0) + "?" + q.charAt(0));
							})
							.replaceAll("\\b0x[0-9a-fA-F]+\\b",    "#")
							.replaceAll("\\b\\d+([.:,-]\\d+)*\\b", "#");
					String pattern = normalized.length() > 300 ? normalized.substring(0, 300) + "..." : normalized;

					String level = rec.isSevereLevel() ? "ERROR" : "WARN";
					Map<String, Object> g = groups.computeIfAbsent(level + "|" + rec.getClassName() + "|" + pattern, k -> {
						Map<String, Object> m = new LinkedHashMap<>();
						m.put("level",     level);
						m.put("className", rec.getClassName());
						m.put("pattern",   pattern);
						m.put("count",     0);
						m.put("firstTime", tsFmt.format(new Date(rec.getTimeMs())));
						m.put("hasStacktrace", false);
						return m;
					});
					g.put("count",    (Integer) g.get("count") + 1);
					g.put("lastTime", tsFmt.format(new Date(rec.getTimeMs())));
					g.put("lastMessage", msg.length() > 1000 ? msg.substring(0, 1000) + "..." : msg);
					if (rec.getThrowable() != null)
						g.put("hasStacktrace", true);
				}
				List<Map<String, Object>> groupList = new ArrayList<>(groups.values());
				groupList.sort((a, b) -> Integer.compare((Integer) b.get("count"), (Integer) a.get("count")));
				root.put("groupCount", groupList.size());
				root.put("groups", groupList.size() > limit ? groupList.subList(0, limit) : groupList);
			}
			else // list: newest first
			{
				List<Map<String, Object>> messages = new ArrayList<>();
				for (int i = selected.size() - 1; i >= 0 && messages.size() < limit; i--)
				{
					Log4jLogRecord rec = selected.get(i);
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("time",       tsFmt.format(new Date(rec.getTimeMs())));
					m.put("level",      rec.isSevereLevel() ? "ERROR" : "WARN");
					m.put("threadName", rec.getThreadName());
					m.put("className",  rec.getClassName());
					m.put("message",    rec.getMessage());
					if (rec.getThrowable() != null)
					{
						m.put("exception", rec.getThrowable().toString());
						if (includeStacktrace)
						{
							String[] lines = rec.getThrownStackTraceAsString().split("\n");
							StringBuilder sb = new StringBuilder();
							for (int l = 0; l < Math.min(40, lines.length); l++)
								sb.append(lines[l]).append("\n");
							if (lines.length > 40)
								sb.append("... ").append(lines.length - 40).append(" more lines\n");
							m.put("stacktrace", sb.toString());
						}
					}
					messages.add(m);
				}
				root.put("messages", messages);
			}
		}

		//------------------------------------------------------
		// Health findings
		//------------------------------------------------------
		if (doHealth)
		{
			List<Map<String, Object>> health = new ArrayList<>();

			if (cc != null)
			{
				int intervalSec = cc.getDefaultSleepTimeInSec();

				if ( ! isCentral && ! cc.isMonConnectedStatus() )
					health.add(finding("ERROR", "not-connected", null, "Not connected to the monitored DBMS (the last connection check failed)."));

				for (CountersModel cm : cc.getCmList())
				{
					if ( ! cm.isActive() )
						continue;

					Exception ex = cm.getSampleException();
					if (ex != null && !(ex instanceof LostConnectionException) && !(ex instanceof NoValidRowsInSample) && !(ex instanceof DependsOnCmPostponeException))
						health.add(finding("WARN", "cm-sample-failed", cm.getName(), "The last sample failed: " + ex));

					if (cm.hasNonConfiguredMonitoringHappened())
						health.add(finding("WARN", "cm-missing-dbms-config", cm.getName(), "Missing DBMS configuration/permission: "
								+ cm.getNonConfiguredMonitoringMissingParams() + ". " + StringUtil.stripHtml(cm.getNonConfiguredMonitoringMessage(false))));

					long sqlMs = cm.getSqlRefreshTime();
					if (intervalSec > 0 && sqlMs > intervalSec * 1000L / 2)
						health.add(finding("WARN", "cm-slow", cm.getName(), "The SQL took " + sqlMs + " ms, more than half of the sample interval (" + intervalSec + " s). This delays the whole sample."));
				}

				if (PersistentCounterHandler.hasInstance())
				{
					PersistentCounterHandler pch = PersistentCounterHandler.getInstance();
					int  queueSize  = pch.getPcsContainerQueueSize();
					long lastSaved  = pch.getLastPersistedSampleTimeMs();
					if (queueSize > 5)
						health.add(finding("WARN", "pcs-queue", null, "The PCS writer is behind: " + queueSize + " samples are waiting to be saved."));
					if (lastSaved > 0 && intervalSec > 0 && System.currentTimeMillis() - lastSaved > Math.max(600_000L, 3L * intervalSec * 1000))
						health.add(finding("WARN", "pcs-not-saving", null, "No sample was saved since " + tsFmt.format(new Date(lastSaved)) + "."));
				}
			}

			// Memory: heap use, and if the Collector's low/out-of-memory handlers had to run (they clear caches, queues and the in-memory messages)
			long maxMb  = Memory.getMaxMemoryInKB()  / 1024;
			long leftMb = Memory.getMemoryLeftInKB() / 1024;
			int  usePct = maxMb <= 0 ? 0 : (int) ((maxMb - leftMb) * 100 / maxMb);
			Map<String, Object> memory = new LinkedHashMap<>();
			memory.put("heapMaxMb",  maxMb);
			memory.put("heapLeftMb", leftMb);
			memory.put("heapUsePct", usePct);
			if ( ! isCentral )
			{
				memory.put("lowOnMemoryCount", CounterCollectorThreadNoGui.getLowOnMemoryCount());
				memory.put("outOfMemoryCount", CounterCollectorThreadNoGui.getOutOfMemoryCount());
				if (CounterCollectorThreadNoGui.getOutOfMemoryCount() > 0 && CounterCollectorThreadNoGui.getOutOfMemoryLastTime() >= sinceMs)
					health.add(finding("ERROR", "out-of-memory", null, "Out-of-memory handling ran " + CounterCollectorThreadNoGui.getOutOfMemoryCount() + " times, last at " 
							+ tsFmt.format(new Date(CounterCollectorThreadNoGui.getOutOfMemoryLastTime())) + " (caches and the in-memory messages were cleared; the PCS queue may have been emptied = lost samples). Increase -Xmx or reduce the CMs."));
				else if (CounterCollectorThreadNoGui.getLowOnMemoryCount() > 0 && CounterCollectorThreadNoGui.getLowOnMemoryLastTime() >= sinceMs)
					health.add(finding("WARN", "low-on-memory", null, "Low-on-memory handling ran " + CounterCollectorThreadNoGui.getLowOnMemoryCount() + " times, last at " 
							+ tsFmt.format(new Date(CounterCollectorThreadNoGui.getLowOnMemoryLastTime())) + " (caches were reduced, only the newest 100 in-memory messages kept)."));
			}
			if (usePct > 85)
				health.add(finding("WARN", "heap", null, "Java heap is " + usePct + "% used (" + (maxMb - leftMb) + " of " + maxMb + " MB)."));
			root.put("memory", memory);

			root.put("health", health);
		}

		//------------------------------------------------------
		// CM problems: where the CM itself may need a change
		//------------------------------------------------------
		if (doCmIssues && cc != null)
		{
			List<Map<String, Object>> cmIssues = new ArrayList<>();
			for (CountersModel cm : cc.getCmList())
			{
				for (Map<String, Object> issue : cm.getCmIssues())
				{
					long lastTime = (Long) issue.get("lastTime");
					if (lastTime < sinceMs)
						continue;

					String kind = (String) issue.get("kind");
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("cm",         cm.getName());
					m.put("kind",       kind);
					m.put("count",      issue.get("count"));
					m.put("firstTime",  tsFmt.format(new Date((Long) issue.get("firstTime"))));
					m.put("lastTime",   tsFmt.format(new Date(lastTime)));
					m.put("lastDetail", issue.get("lastDetail"));
					switch (kind)
					{
					case "duplicate-pk": m.put("hint", "The PK does not identify a row: a column is missing from the PK (getPkForVersion), or the SQL returns the same row twice (a join)."); break;
					case "pcs-insert":   m.put("hint", "The insert into the CM's PCS table failed: the column list, a data type, a length or a NULL differs between versions or samples."); break;
					case "sql-error":    m.put("hint", "The CM's SQL failed while still connected: a column/object this DBMS version or edition does not have (needs a version check), or a missing permission."); break;
					case "timeout":      m.put("hint", "The CM's SQL timed out: the SQL is too expensive on this server, or it is blocked."); break;
					case "exception":    m.put("hint", "The CM's Java code threw: a bug in the CM (see the stack trace in lastDetail)."); break;
					}
					cmIssues.add(m);
				}
			}
			cmIssues.sort((a, b) -> Long.compare((Long) b.get("count"), (Long) a.get("count")));
			root.put("cmIssues", cmIssues);
		}

		return root;
	}

	private static Map<String, Object> finding(String severity, String check, String cmName, String message)
	{
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("severity", severity);
		m.put("check",    check);
		if (cmName != null)
			m.put("cm", cmName);
		m.put("message",  message);
		return m;
	}
}

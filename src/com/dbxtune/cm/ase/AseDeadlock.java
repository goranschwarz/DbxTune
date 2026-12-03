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
package com.dbxtune.cm.ase;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Parsed SAP ASE (Sybase) deadlock report (Msg <code>1205</code>), supporting both:
 * <ul>
 *   <li><code>master..monDeadLock</code> rows (live {@link CmDeadlock}, PCS <code>CmDeadlock_abs</code>, JSON row arrays, or tabular <code>isql</code> pastes).</li>
 *   <li>ASE errorlog deadlock blocks written when <code>sp_configure 'print deadlock information', 1</code> is enabled
 *       (<code>Deadlock Id &lt;N&gt; detected</code> ... <code>End of deadlock information.</code>, both from raw errorlog files and <code>CmErrorLog_abs</code>).</li>
 * </ul>
 */
public class AseDeadlock
{
	public static final long DEFAULT_WAIT_ESTIMATE_MS = 1000L;

	/** Optional callback to resolve numeric ASE DBID / ObjectID into names */
	public interface ObjectResolver
	{
		String resolveDbName(int dbId);
		String resolveObjectName(int dbId, long objectId);
	}

	/** One SPID (or parallel worker FamilyID/SPID/KPID) participating in an ASE deadlock */
	public static class AseProcess
	{
		public int     spid;
		public int     kpid;
		public int     familyId;
		public int     instanceId;
		public boolean victim;

		public String  userName;
		public String  appName;
		public String  hostName;
		public String  tranName;
		public String  command;

		public Integer procDbId;
		public Long    procedureId;
		public String  procName;
		public int     lineNumber;
		public int     stmtNumber;
		public int     batchId;
		public int     contextId;

		public String  sqlText;

		/** Lock type requested while waiting (e.g. "exclusive row", "exclusive page", "shared page") */
		public String  waitLockType;
		/** Lock type held on the resource another session is waiting on */
		public String  heldLockType;

		public Integer waitDbId;
		public String  waitDbName;
		public Long    waitObjectId;
		public String  waitObjectName;
		public Long    waitPageNumber;
		public Integer waitRowNumber;

		/** Blocker SPID and KPID */
		public int     blockedBySpid;
		public int     blockedByKpid;

		/** Wait duration in milliseconds (exact from monDeadLock.WaitTime; estimated when parsed from errorlog) */
		public long    waitTimeMs;
		public boolean waitTimeEstimated;

		public String getLabel()
		{
			if (familyId > 0 && familyId != spid)
				return "spid " + spid + " (fid " + familyId + ")";
			return "spid " + spid;
		}

		public String getProcNameAndLine()
		{
			if (StringUtil.isNullOrBlank(procName))
				return null;
			return procName + (lineNumber > 0 ? " (line " + lineNumber + ")" : "");
		}

		public String getStatement()
		{
			if (StringUtil.hasValue(sqlText))
				return sqlText;
			if (StringUtil.hasValue(procName) && StringUtil.hasValue(command))
				return command + " in " + getProcNameAndLine();
			if (StringUtil.hasValue(procName))
				return "EXEC " + getProcNameAndLine();
			if (StringUtil.hasValue(command))
				return command;
			return null;
		}

		public String getQualifiedWaitObject(boolean shortTable)
		{
			String obj = StringUtil.hasValue(waitObjectName) ? waitObjectName.trim() : null;
			if (obj == null && waitObjectId != null && waitObjectId > 0)
				obj = "objid=" + waitObjectId;
			if (obj == null)
				obj = "?";

			if (shortTable)
				return shortName(obj);

			if (StringUtil.hasValue(waitDbName) && !obj.startsWith(waitDbName + "."))
				return waitDbName + ".." + obj;
			if (waitDbId != null && waitDbId > 0 && !StringUtil.hasValue(waitDbName))
				return "dbid=" + waitDbId + ".." + obj;
			return obj;
		}

		public String getDisplayTarget(boolean shortTable)
		{
			String obj = getQualifiedWaitObject(shortTable);
			boolean hasPage = waitPageNumber != null && waitPageNumber > 0;
			boolean hasRow  = waitRowNumber  != null && waitRowNumber  >= 0 && waitLockType != null && waitLockType.toLowerCase(Locale.ROOT).contains("row");
			if (hasPage && hasRow)
				return obj + " (page " + waitPageNumber + ", row " + waitRowNumber + ")";
			if (hasPage)
				return obj + " (page " + waitPageNumber + ")";
			return obj;
		}
	}

	//-------------------------------------------------------------------------
	// Fields
	//-------------------------------------------------------------------------
	public int              deadlockId;
	public int              victimKpid;
	public Timestamp        eventTime;
	public List<AseProcess> processes  = new ArrayList<>();
	public String           rawReportText;

	//-------------------------------------------------------------------------
	// Regexes for ASE errorlog "print deadlock information = 1"
	//-------------------------------------------------------------------------
	private static final Pattern ASE_LOG_PREFIX = Pattern.compile(
			"^\\d{2}:\\d{4,6}:\\d{4,6}:\\d{4,6}:(\\d{4}[/-]\\d{2}[/-]\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)\\s+(?:server|kernel)\\s+(.*)$");

	private static final Pattern DL_DETECTED_PATTERN = Pattern.compile(
			"Deadlock\\s+Id\\s+(\\d+)[:\\s]+detected", Pattern.CASE_INSENSITIVE);

	private static final Pattern DL_EXECUTING_PATTERN = Pattern.compile(
			"^(?:Deadlock\\s+Id\\s+(\\d+):\\s*)?Process\\s*\\(([^\\)]+)\\)\\s+was\\s+executing\\s+a\\s+(.+?)\\s+command(?:\\s+in\\s+the\\s+procedure\\s+'([^']+)')?(?:\\s+at\\s+line\\s+(\\d+))?",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern DL_WAITING_PATTERN = Pattern.compile(
			"^(?:Deadlock\\s+Id\\s+(\\d+):\\s*)?Process\\s*\\(([^\\)]+)\\)\\s+was\\s+waiting\\s+for\\s+a\\s+'([^']+)'\\s+lock\\s+on\\s+(.+?)\\s+but\\s+process\\s*\\(([^\\)]+)\\)\\s+already\\s+held\\s+a\\s+'([^']+)'\\s+lock",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern DL_VICTIM_PATTERN = Pattern.compile(
			"^(?:Deadlock\\s+Id\\s+(\\d+):\\s*)?Process\\s*\\(([^\\)]+)\\)\\s+was\\s+chosen\\s+as\\s+the\\s+victim",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern DL_END_PATTERN = Pattern.compile(
			"End\\s+of\\s+deadlock\\s+information", Pattern.CASE_INSENSITIVE);

	private static final Pattern TARGET_ROW_PAGE_TABLE = Pattern.compile(
			"(?:row\\s+(\\d+)\\s+of\\s+)?(?:page\\s+(\\d+)\\s+of\\s+)?the\\s+'([^']+)'\\s+table\\s+in\\s+database\\s+(?:'([^']+)'(?:\\s*\\((\\d+)\\))?|(\\d+))",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern PROC_IDS_KV = Pattern.compile(
			"(Familyid|Spid|Kpid|Suid|Instanceid)\\s+(\\d+)", Pattern.CASE_INSENSITIVE);

	private static final Pattern CANONICAL_META = Pattern.compile(
			"^#\\s*DbxTune-ASE-Deadlock:\\s*(.+)$");

	//-------------------------------------------------------------------------
	// Parsing: monDeadLock rows (grouped by DeadlockID)
	//-------------------------------------------------------------------------

	/**
	 * Group raw <code>monDeadLock</code> row maps by <code>DeadlockID</code> and parse each deadlock.
	 */
	public static List<AseDeadlock> parseMonDeadLockRows(List<Map<String, Object>> rows, ObjectResolver resolver)
	{
		if (rows == null || rows.isEmpty())
			return Collections.emptyList();

		Map<Integer, List<Map<String, Object>>> byDlId = new LinkedHashMap<>();
		int syntheticId = -1;
		for (Map<String, Object> r : rows)
		{
			Integer dlId = getIntCI(r, "DeadlockID");
			if (dlId == null)
				dlId = syntheticId--;
			byDlId.computeIfAbsent(dlId, k -> new ArrayList<>()).add(r);
		}

		List<AseDeadlock> out = new ArrayList<>(byDlId.size());
		for (Map.Entry<Integer, List<Map<String, Object>>> entry : byDlId.entrySet())
		{
			AseDeadlock d = parseSingleMonDeadLockGroup(entry.getKey(), entry.getValue(), resolver);
			if (d != null && !d.processes.isEmpty())
				out.add(d);
		}
		return out;
	}

	private static AseDeadlock parseSingleMonDeadLockGroup(int deadlockId, List<Map<String, Object>> group, ObjectResolver resolver)
	{
		AseDeadlock d = new AseDeadlock();
		d.deadlockId = deadlockId > 0 ? deadlockId : 0;

		Map<String, AseProcess> byKey = new LinkedHashMap<>();

		for (Map<String, Object> row : group)
		{
			if (d.eventTime == null)
				d.eventTime = getTimestampCI(row, "ResolveTime", "EventTime", "SessionSampleTime");
			Integer vKpid = getIntCI(row, "VictimKPID");
			if (vKpid != null && vKpid != 0)
				d.victimKpid = vKpid;

			int waitSpid = nvlInt(getIntCI(row, "WaitSPID"), 0);
			int waitKpid = nvlInt(getIntCI(row, "WaitKPID"), 0);
			int waitFid  = nvlInt(getIntCI(row, "WaitFamilyID"), 0);
			int waitInst = nvlInt(getIntCI(row, "WaitInstanceID"), 0);

			int heldSpid = nvlInt(getIntCI(row, "HeldSPID"), 0);
			int heldKpid = nvlInt(getIntCI(row, "HeldKPID"), 0);
			int heldFid  = nvlInt(getIntCI(row, "HeldFamilyID"), 0);
			int heldInst = nvlInt(getIntCI(row, "HeldInstanceID"), 0);

			if (waitSpid <= 0 && heldSpid <= 0)
				continue;

			String waitKey = procKey(waitSpid, waitKpid, waitFid);
			String heldKey = procKey(heldSpid, heldKpid, heldFid);

			AseProcess waiter = byKey.computeIfAbsent(waitKey, k -> createProc(waitSpid, waitKpid, waitFid, waitInst));
			AseProcess holder = byKey.computeIfAbsent(heldKey, k -> createProc(heldSpid, heldKpid, heldFid, heldInst));

			// Populate waiter attributes
			waiter.userName          = firstNonBlank(waiter.userName, trimOrNull(getStrCI(row, "WaitUserName")));
			waiter.appName           = firstNonBlank(waiter.appName,  trimOrNull(getStrCI(row, "WaitApplName")));
			waiter.hostName          = firstNonBlank(waiter.hostName, trimOrNull(getStrCI(row, "WaitHostName")));
			waiter.tranName          = firstNonBlank(waiter.tranName, trimOrNull(getStrCI(row, "WaitTranName")));
			waiter.command           = firstNonBlank(waiter.command,  trimOrNull(getStrCI(row, "WaitCommand")));
			waiter.procName          = firstNonBlank(waiter.procName, trimOrNull(getStrCI(row, "WaitProcedureName", "WaitProcName")));
			waiter.sqlText           = firstNonBlank(waiter.sqlText,  trimOrNull(getStrCI(row, "WaitSQLText", "WaitSqlText")));
			Integer wStmt            = getIntCI(row, "WaitStmtNumber");
			if (wStmt != null && wStmt > 0 && waiter.stmtNumber <= 0)
				waiter.stmtNumber = wStmt;
			Integer wLine            = getIntCI(row, "WaitLineNumber");
			if (wLine != null && wLine > 0 && waiter.lineNumber <= 0)
				waiter.lineNumber = wLine;

			waiter.waitLockType      = trimOrNull(getStrCI(row, "WaitLockType"));
			waiter.waitDbId          = getIntCI(row, "ObjectDBID");
			waiter.waitDbName        = trimOrNull(getStrCI(row, "ObjectDBName", "DBName"));
			waiter.waitObjectId      = getLongCI(row, "ObjectID");
			waiter.waitObjectName    = trimOrNull(getStrCI(row, "ObjectName"));
			waiter.waitPageNumber    = getLongCI(row, "PageNumber");
			waiter.waitRowNumber     = getIntCI(row, "RowNumber");
			waiter.blockedBySpid     = heldSpid;
			waiter.blockedByKpid     = heldKpid;

			Long wt = getLongCI(row, "WaitTime");
			if (wt != null && wt >= 0)
			{
				waiter.waitTimeMs        = wt;
				waiter.waitTimeEstimated = false;
			}

			// Populate holder attributes
			holder.userName    = firstNonBlank(holder.userName, trimOrNull(getStrCI(row, "HeldUserName")));
			holder.appName     = firstNonBlank(holder.appName,  trimOrNull(getStrCI(row, "HeldApplName")));
			holder.hostName    = firstNonBlank(holder.hostName, trimOrNull(getStrCI(row, "HeldHostName")));
			holder.tranName    = firstNonBlank(holder.tranName, trimOrNull(getStrCI(row, "HeldTranName")));
			holder.command     = firstNonBlank(holder.command,  trimOrNull(getStrCI(row, "HeldCommand")));
			holder.procName    = firstNonBlank(holder.procName, trimOrNull(getStrCI(row, "HeldProcedureName", "HeldProcName")));
			holder.sqlText     = firstNonBlank(holder.sqlText,  trimOrNull(getStrCI(row, "HeldSQLText", "HeldSqlText")));
			holder.procDbId    = holder.procDbId    != null ? holder.procDbId    : getIntCI(row, "HeldProcDBID");
			holder.procedureId = holder.procedureId != null ? holder.procedureId : getLongCI(row, "HeldProcedureID");
			holder.heldLockType = firstNonBlank(holder.heldLockType, trimOrNull(getStrCI(row, "HeldLockType")));

			Integer hLine = getIntCI(row, "HeldLineNumber");
			if (hLine != null && hLine > 0 && holder.lineNumber <= 0)
				holder.lineNumber = hLine;
			Integer hStmt = getIntCI(row, "HeldStmtNumber");
			if (hStmt != null && hStmt > 0 && holder.stmtNumber <= 0)
				holder.stmtNumber = hStmt;
			Integer hBatch = getIntCI(row, "HeldBatchID");
			if (hBatch != null && hBatch > 0 && holder.batchId <= 0)
				holder.batchId = hBatch;
			Integer hCtx = getIntCI(row, "HeldContextID");
			if (hCtx != null && hCtx > 0 && holder.contextId <= 0)
				holder.contextId = hCtx;
		}

		// Mark victim (by VictimKPID if non-zero, else first process)
		AseProcess victim = null;
		if (d.victimKpid != 0)
		{
			for (AseProcess p : byKey.values())
			{
				if (p.kpid == d.victimKpid)
				{
					p.victim = true;
					victim   = p;
					break;
				}
			}
		}
		if (victim == null && !byKey.isEmpty())
		{
			victim = byKey.values().iterator().next();
			victim.victim = true;
		}

		if (resolver != null)
			d.resolveObjectsInList(byKey.values(), resolver);

		// Order: victim first, then remaining participants
		if (victim != null)
			d.processes.add(victim);
		for (AseProcess p : byKey.values())
		{
			if (p != victim)
				d.processes.add(p);
		}

		return d;
	}

	//-------------------------------------------------------------------------
	// Parsing: Pasted text (errorlog, canonical DbxTune report, JSON rows, or isql table)
	//-------------------------------------------------------------------------

	public static List<AseDeadlock> parseText(String text, Timestamp fallbackEventTime)
	{
		if (StringUtil.isNullOrBlank(text))
			throw new IllegalArgumentException("Paste an ASE deadlock log block ('Deadlock Id ... detected') or monDeadLock output.");

		String trimmed = text.trim();

		// 1. JSON array of monDeadLock row objects (or {"rows":[...]})
		if (trimmed.startsWith("[") || trimmed.startsWith("{"))
		{
			List<AseDeadlock> fromJson = tryParseJsonRows(trimmed, fallbackEventTime);
			if (!fromJson.isEmpty())
				return fromJson;
		}

		// 2. Canonical DbxTune ASE deadlock export (# DbxTune-ASE-Deadlock: ...)
		if (trimmed.contains("# DbxTune-ASE-Deadlock:"))
		{
			List<AseDeadlock> fromCanonical = tryParseCanonical(trimmed, fallbackEventTime);
			if (!fromCanonical.isEmpty())
				return fromCanonical;
		}

		// 3. ASE errorlog "Deadlock Id <N> detected" blocks
		if (DL_DETECTED_PATTERN.matcher(trimmed).find() || DL_WAITING_PATTERN.matcher(trimmed).find())
		{
			List<AseDeadlock> fromLog = parseErrorLogBlocks(trimmed, fallbackEventTime);
			if (!fromLog.isEmpty())
				return fromLog;
		}

		// 4. Tab- or pipe-delimited monDeadLock output (e.g. copied from isql / DbxTune table)
		List<AseDeadlock> fromTable = tryParseDelimitedMonDeadLock(trimmed, fallbackEventTime);
		if (!fromTable.isEmpty())
			return fromTable;

		throw new IllegalArgumentException("No ASE deadlock entries found. Expected 'Deadlock Id <N> detected ...' errorlog lines or 'master..monDeadLock' rows.");
	}

	private static List<AseDeadlock> parseErrorLogBlocks(String text, Timestamp fallbackEventTime)
	{
		String[] rawLines = text.split("\\r?\\n");
		List<AseDeadlock> results = new ArrayList<>();

		int currentId = 0;
		Timestamp currentTs = fallbackEventTime;
		Map<String, AseProcess> procs = new LinkedHashMap<>();
		AseProcess lastExecProc = null;
		StringBuilder currentRaw = new StringBuilder();

		for (String rawLine : rawLines)
		{
			String line = rawLine;
			Timestamp lineTs = null;

			Matcher pm = ASE_LOG_PREFIX.matcher(rawLine);
			if (pm.matches())
			{
				lineTs = parseAseTimestamp(pm.group(1));
				line   = pm.group(2);
			}
			String clean = line.trim();
			if (clean.isEmpty())
				continue;

			Matcher detM = DL_DETECTED_PATTERN.matcher(clean);
			if (detM.find())
			{
				int newId = StringUtil.parseInt(detM.group(1), 0);
				if (!procs.isEmpty() && newId != currentId && hasWaitingEdges(procs))
				{
					results.add(finishErrorLogDeadlock(currentId, currentTs, procs, currentRaw.toString()));
					procs = new LinkedHashMap<>();
					currentRaw.setLength(0);
					lastExecProc = null;
				}
				currentId = newId;
				if (lineTs != null)
					currentTs = lineTs;
				appendLine(currentRaw, rawLine);
				continue;
			}

			Matcher execM = DL_EXECUTING_PATTERN.matcher(clean);
			if (execM.find())
			{
				if (execM.group(1) != null && currentId == 0)
					currentId = StringUtil.parseInt(execM.group(1), 0);
				if (lineTs != null && currentTs == null)
					currentTs = lineTs;

				int[] ids = parseProcTuple(execM.group(2));
				String key = procKey(ids[0], ids[1], ids[2]);
				AseProcess p = procs.computeIfAbsent(key, k -> createProc(ids[0], ids[1], ids[2], ids[3]));
				p.command = trimOrNull(execM.group(3));
				if (execM.group(4) != null)
					p.procName = execM.group(4).trim();
				if (execM.group(5) != null)
					p.lineNumber = StringUtil.parseInt(execM.group(5), 0);
				lastExecProc = p;
				appendLine(currentRaw, rawLine);
				continue;
			}

			if (clean.regionMatches(true, 0, "SQL Text:", 0, 9) && lastExecProc != null)
			{
				String sql = clean.substring(9).trim();
				if (!sql.isEmpty() && !"[no text]".equalsIgnoreCase(sql))
					lastExecProc.sqlText = sql;
				appendLine(currentRaw, rawLine);
				continue;
			}
			if (clean.regionMatches(true, 0, "Subordinate SQL Text:", 0, 21) && lastExecProc != null)
			{
				String sql = clean.substring(21).trim();
				if (!sql.isEmpty() && StringUtil.isNullOrBlank(lastExecProc.sqlText))
					lastExecProc.sqlText = sql;
				appendLine(currentRaw, rawLine);
				continue;
			}
			if (clean.regionMatches(true, 0, "Executing procedure:", 0, 20) && lastExecProc != null)
			{
				String pn = clean.substring(20).trim();
				if (!pn.isEmpty() && StringUtil.isNullOrBlank(lastExecProc.procName))
					lastExecProc.procName = pn;
				appendLine(currentRaw, rawLine);
				continue;
			}

			Matcher waitM = DL_WAITING_PATTERN.matcher(clean);
			if (waitM.find())
			{
				lastExecProc = null;
				if (waitM.group(1) != null && currentId == 0)
					currentId = StringUtil.parseInt(waitM.group(1), 0);
				if (lineTs != null && currentTs == null)
					currentTs = lineTs;

				int[] wIds = parseProcTuple(waitM.group(2));
				int[] hIds = parseProcTuple(waitM.group(5));
				AseProcess waiter = lookupOrCreateBySpid(procs, wIds);
				AseProcess holder = lookupOrCreateBySpid(procs, hIds);

				waiter.waitLockType  = waitM.group(3).trim();
				waiter.blockedBySpid = holder.spid;
				waiter.blockedByKpid = holder.kpid;
				holder.heldLockType  = firstNonBlank(holder.heldLockType, waitM.group(6).trim());

				String targetDesc = waitM.group(4).trim();
				Matcher tm = TARGET_ROW_PAGE_TABLE.matcher(targetDesc);
				if (tm.find())
				{
					if (tm.group(1) != null) waiter.waitRowNumber  = StringUtil.parseInt(tm.group(1), 0);
					if (tm.group(2) != null) waiter.waitPageNumber = StringUtil.parseLong(tm.group(2), 0L);
					waiter.waitObjectName = tm.group(3).trim();
					if (tm.group(4) != null) waiter.waitDbName = tm.group(4).trim();
					String dbIdStr = tm.group(5) != null ? tm.group(5) : tm.group(6);
					if (dbIdStr != null) waiter.waitDbId = StringUtil.parseInt(dbIdStr, 0);
				}
				else
				{
					waiter.waitObjectName = targetDesc;
				}
				appendLine(currentRaw, rawLine);
				continue;
			}

			Matcher vicM = DL_VICTIM_PATTERN.matcher(clean);
			if (vicM.find())
			{
				lastExecProc = null;
				int[] vIds = parseProcTuple(vicM.group(2));
				AseProcess v = lookupOrCreateBySpid(procs, vIds);
				v.victim = true;
				if (v.kpid != 0)
					currentId = currentId; // keep
				appendLine(currentRaw, rawLine);
				if (DL_END_PATTERN.matcher(clean).find() && hasWaitingEdges(procs))
				{
					results.add(finishErrorLogDeadlock(currentId, currentTs, procs, currentRaw.toString()));
					procs = new LinkedHashMap<>();
					currentRaw.setLength(0);
					currentId = 0;
				}
				continue;
			}

			if (DL_END_PATTERN.matcher(clean).find() && hasWaitingEdges(procs))
			{
				appendLine(currentRaw, rawLine);
				results.add(finishErrorLogDeadlock(currentId, currentTs, procs, currentRaw.toString()));
				procs = new LinkedHashMap<>();
				currentRaw.setLength(0);
				currentId = 0;
				lastExecProc = null;
				continue;
			}

			if (currentRaw.length() > 0)
				appendLine(currentRaw, rawLine);
		}

		if (!procs.isEmpty() && hasWaitingEdges(procs))
			results.add(finishErrorLogDeadlock(currentId, currentTs, procs, currentRaw.toString()));

		return results;
	}

	private static boolean hasWaitingEdges(Map<String, AseProcess> procs)
	{
		for (AseProcess p : procs.values())
		{
			if (p.blockedBySpid > 0 || StringUtil.hasValue(p.waitLockType))
				return true;
		}
		return false;
	}

	private static AseDeadlock finishErrorLogDeadlock(int deadlockId, Timestamp ts, Map<String, AseProcess> procs, String raw)
	{
		AseDeadlock d = new AseDeadlock();
		d.deadlockId    = deadlockId;
		d.eventTime     = ts;
		d.rawReportText = raw.trim();

		AseProcess victim = null;
		for (AseProcess p : procs.values())
		{
			if (p.victim)
			{
				victim = p;
				break;
			}
		}
		if (victim == null && !procs.isEmpty())
		{
			victim = procs.values().iterator().next();
			victim.victim = true;
		}
		if (victim != null)
		{
			d.victimKpid = victim.kpid;
			if (victim.waitTimeMs <= 0)
			{
				victim.waitTimeMs        = DEFAULT_WAIT_ESTIMATE_MS;
				victim.waitTimeEstimated = true;
			}
			d.processes.add(victim);
		}
		for (AseProcess p : procs.values())
		{
			if (p != victim)
				d.processes.add(p);
		}
		return d;
	}

	private static List<AseDeadlock> tryParseJsonRows(String json, Timestamp fallbackTs)
	{
		try
		{
			ObjectMapper mapper = new ObjectMapper();
			JsonNode root = mapper.readTree(json);
			JsonNode arr  = root.isArray() ? root : root.get("rows");
			if (arr == null || !arr.isArray())
				return Collections.emptyList();

			List<Map<String, Object>> rows = new ArrayList<>();
			for (JsonNode n : arr)
			{
				if (!n.isObject())
					continue;
				Map<String, Object> m = new LinkedHashMap<>();
				n.fields().forEachRemaining(e -> {
					JsonNode v = e.getValue();
					if (v == null || v.isNull()) m.put(e.getKey(), null);
					else if (v.isIntegralNumber()) m.put(e.getKey(), v.longValue());
					else if (v.isNumber()) m.put(e.getKey(), v.doubleValue());
					else m.put(e.getKey(), v.asText());
				});
				rows.add(m);
			}
			List<AseDeadlock> list = parseMonDeadLockRows(rows, null);
			for (AseDeadlock d : list)
			{
				if (d.eventTime == null)
					d.eventTime = fallbackTs;
			}
			return list;
		}
		catch (Exception ignore)
		{
			return Collections.emptyList();
		}
	}

	private static List<AseDeadlock> tryParseCanonical(String text, Timestamp fallbackTs)
	{
		try
		{
			String[] blocks = text.split("(?m)(?=^#\\s*DbxTune-ASE-Deadlock:)");
			List<AseDeadlock> out = new ArrayList<>();
			ObjectMapper mapper = new ObjectMapper();
			for (String block : blocks)
			{
				String b = block.trim();
				if (b.isEmpty())
					continue;
				String firstLine = b.split("\\r?\\n", 2)[0].trim();
				Matcher m = CANONICAL_META.matcher(firstLine);
				if (!m.matches())
					continue;

				JsonNode meta = mapper.readTree(m.group(1));
				AseDeadlock d = new AseDeadlock();
				d.deadlockId    = meta.path("deadlockId").asInt(0);
				d.victimKpid    = meta.path("victimKpid").asInt(0);
				d.eventTime     = parseAnyTimestamp(meta.path("eventTime").asText(null), fallbackTs);
				d.rawReportText = b;

				JsonNode procs = meta.get("processes");
				if (procs != null && procs.isArray())
				{
					for (JsonNode pn : procs)
					{
						AseProcess p = new AseProcess();
						p.spid              = pn.path("spid").asInt(0);
						p.kpid              = pn.path("kpid").asInt(0);
						p.familyId          = pn.path("familyId").asInt(0);
						p.instanceId        = pn.path("instanceId").asInt(0);
						p.victim            = pn.path("victim").asBoolean(false);
						p.userName          = textOrNull(pn, "userName");
						p.appName           = textOrNull(pn, "appName");
						p.hostName          = textOrNull(pn, "hostName");
						p.tranName          = textOrNull(pn, "tranName");
						p.command           = textOrNull(pn, "command");
						p.procName          = textOrNull(pn, "procName");
						p.lineNumber        = pn.path("lineNumber").asInt(0);
						p.stmtNumber        = pn.path("stmtNumber").asInt(0);
						p.sqlText           = textOrNull(pn, "sqlText");
						p.waitLockType      = textOrNull(pn, "waitLockType");
						p.heldLockType      = textOrNull(pn, "heldLockType");
						p.waitDbId          = pn.hasNonNull("waitDbId") ? pn.get("waitDbId").asInt() : null;
						p.waitDbName        = textOrNull(pn, "waitDbName");
						p.waitObjectId      = pn.hasNonNull("waitObjectId") ? pn.get("waitObjectId").asLong() : null;
						p.waitObjectName    = textOrNull(pn, "waitObjectName");
						p.waitPageNumber    = pn.hasNonNull("waitPageNumber") ? pn.get("waitPageNumber").asLong() : null;
						p.waitRowNumber     = pn.hasNonNull("waitRowNumber") ? pn.get("waitRowNumber").asInt() : null;
						p.blockedBySpid     = pn.path("blockedBySpid").asInt(0);
						p.blockedByKpid     = pn.path("blockedByKpid").asInt(0);
						p.waitTimeMs        = pn.path("waitTimeMs").asLong(0L);
						p.waitTimeEstimated = pn.path("waitTimeEstimated").asBoolean(false);
						d.processes.add(p);
					}
				}
				if (!d.processes.isEmpty())
					out.add(d);
			}
			return out;
		}
		catch (Exception ignore)
		{
			return Collections.emptyList();
		}
	}

	private static List<AseDeadlock> tryParseDelimitedMonDeadLock(String text, Timestamp fallbackTs)
	{
		String[] lines = text.split("\\r?\\n");
		if (lines.length < 2)
			return Collections.emptyList();

		int headerIdx = -1;
		String delimRegex = null;
		for (int i = 0; i < Math.min(lines.length, 10); i++)
		{
			String l = lines[i].trim();
			if (l.toLowerCase(Locale.ROOT).contains("waitspid") && l.toLowerCase(Locale.ROOT).contains("heldspid"))
			{
				headerIdx = i;
				if (l.contains("\t"))      delimRegex = "\\t";
				else if (l.contains("|"))  delimRegex = "\\|";
				else                       delimRegex = "\\s{2,}";
				break;
			}
		}
		if (headerIdx < 0)
			return Collections.emptyList();

		String[] headers = lines[headerIdx].trim().replaceAll("^\\||\\|$", "").split(delimRegex);
		for (int c = 0; c < headers.length; c++)
			headers[c] = headers[c].trim();

		List<Map<String, Object>> rows = new ArrayList<>();
		for (int i = headerIdx + 1; i < lines.length; i++)
		{
			String l = lines[i].trim();
			if (l.isEmpty() || l.matches("^[-+|\\s=]+$") || l.startsWith("(") && l.endsWith("rows affected)"))
				continue;
			String[] vals = l.replaceAll("^\\||\\|$", "").split(delimRegex, -1);
			if (vals.length < 3)
				continue;
			Map<String, Object> m = new LinkedHashMap<>();
			for (int c = 0; c < headers.length && c < vals.length; c++)
			{
				String v = vals[c].trim();
				m.put(headers[c], "NULL".equalsIgnoreCase(v) || v.isEmpty() ? null : v);
			}
			rows.add(m);
		}
		List<AseDeadlock> out = parseMonDeadLockRows(rows, null);
		for (AseDeadlock d : out)
		{
			if (d.eventTime == null)
				d.eventTime = fallbackTs;
		}
		return out;
	}

	//-------------------------------------------------------------------------
	// Object resolution & Summary helpers
	//-------------------------------------------------------------------------

	public void resolveObjects(ObjectResolver resolver)
	{
		if (resolver == null)
			return;
		resolveObjectsInList(processes, resolver);
	}

	private void resolveObjectsInList(Iterable<AseProcess> list, ObjectResolver resolver)
	{
		for (AseProcess p : list)
		{
			if (StringUtil.isNullOrBlank(p.waitDbName) && p.waitDbId != null && p.waitDbId > 0)
			{
				String db = resolver.resolveDbName(p.waitDbId);
				if (StringUtil.hasValue(db))
					p.waitDbName = db;
			}
			if ((StringUtil.isNullOrBlank(p.waitObjectName) || p.waitObjectName.startsWith("objid="))
					&& p.waitDbId != null && p.waitDbId > 0 && p.waitObjectId != null && p.waitObjectId > 0)
			{
				String obj = resolver.resolveObjectName(p.waitDbId, p.waitObjectId);
				if (StringUtil.hasValue(obj))
					p.waitObjectName = obj;
			}
			if (StringUtil.isNullOrBlank(p.procName)
					&& p.procDbId != null && p.procDbId > 0 && p.procedureId != null && p.procedureId > 0)
			{
				String proc = resolver.resolveObjectName(p.procDbId, p.procedureId);
				if (StringUtil.hasValue(proc))
					p.procName = proc;
			}
		}
	}

	public AseProcess getVictim()
	{
		for (AseProcess p : processes)
		{
			if (p.victim)
				return p;
		}
		return processes.isEmpty() ? null : processes.get(0);
	}

	public String getVictimDbName()
	{
		AseProcess v = getVictim();
		if (v != null && StringUtil.hasValue(v.waitDbName))
			return v.waitDbName;
		for (AseProcess p : processes)
		{
			if (StringUtil.hasValue(p.waitDbName))
				return p.waitDbName;
		}
		if (v != null && v.waitDbId != null && v.waitDbId > 0)
			return "dbid=" + v.waitDbId;
		return null;
	}

	public List<Integer> getSpids()
	{
		List<Integer> list = new ArrayList<>(processes.size());
		for (AseProcess p : processes)
			list.add(p.spid);
		return list;
	}

	public String getOtherSpids()
	{
		Set<String> set = new LinkedHashSet<>();
		for (AseProcess p : processes)
		{
			if (!p.victim)
				set.add(String.valueOf(p.spid));
		}
		return set.isEmpty() ? null : String.join(", ", set);
	}

	public String getOtherProcs()
	{
		Set<String> set = new LinkedHashSet<>();
		for (AseProcess p : processes)
		{
			if (!p.victim && StringUtil.hasValue(p.getProcNameAndLine()))
				set.add(p.getProcNameAndLine());
		}
		return set.isEmpty() ? null : String.join(", ", set);
	}

	public String getOtherStatements()
	{
		List<String> list = new ArrayList<>();
		for (AseProcess p : processes)
		{
			if (!p.victim && StringUtil.hasValue(p.getStatement()))
				list.add("-- spid " + p.spid + "\n" + p.getStatement());
		}
		return list.isEmpty() ? null : String.join("\n\n", list);
	}

	public String getObjects()
	{
		Set<String> objs = new TreeSet<>();
		for (AseProcess p : processes)
		{
			String q = p.getQualifiedWaitObject(false);
			if (StringUtil.hasValue(q) && !"?".equals(q))
				objs.add(q);
		}
		return objs.isEmpty() ? null : String.join(", ", objs);
	}

	public String getLockTypes()
	{
		Set<String> modes = new LinkedHashSet<>();
		for (AseProcess p : processes)
		{
			if (StringUtil.hasValue(p.waitLockType))
				modes.add(p.waitLockType);
		}
		return modes.isEmpty() ? null : String.join(", ", modes);
	}

	public boolean hasMeasuredWaitTimes()
	{
		for (AseProcess p : processes)
		{
			if (p.waitTimeMs > 0 && !p.waitTimeEstimated)
				return true;
		}
		return false;
	}

	public long getMaxWaitTimeMs()
	{
		long max = 0L;
		for (AseProcess p : processes)
		{
			if (p.waitTimeMs > max)
				max = p.waitTimeMs;
		}
		return max;
	}

	public String getDeadlockIdStr()
	{
		AseProcess v = getVictim();
		String ts = eventTime == null ? "no-time" : new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS").format(eventTime);
		return (deadlockId > 0 ? "dl#" + deadlockId + "_" : "") + ts + "_spid" + (v == null ? 0 : v.spid);
	}

	/**
	 * Describe the lock(s) held by <code>spid</code> that block other participant(s) in this deadlock.
	 */
	public String describeHeldLocks(int spid, boolean shortTable)
	{
		Set<String> held = new LinkedHashSet<>();
		AseProcess self = null;
		for (AseProcess p : processes)
		{
			if (p.spid == spid)
				self = p;
			if (p.blockedBySpid == spid)
			{
				String mode = StringUtil.hasValue(self != null ? self.heldLockType : null) ? self.heldLockType : "";
				held.add((mode.isEmpty() ? "" : mode + " on ") + p.getDisplayTarget(shortTable));
			}
		}
		if (held.isEmpty() && self != null && StringUtil.hasValue(self.heldLockType))
			return "holds " + self.heldLockType;
		return held.isEmpty() ? "running" : "holds " + String.join(", ", held);
	}

	public String getShapeKey()
	{
		StringBuilder raw = new StringBuilder();
		raw.append("objs=").append(StringUtil.nullToValue(getObjects(), "")).append("|");

		List<String> modes = new ArrayList<>();
		for (AseProcess p : processes)
		{
			if (StringUtil.hasValue(p.waitLockType))
				modes.add(p.waitLockType);
		}
		Collections.sort(modes);
		raw.append("modes=").append(String.join(",", modes)).append("|");

		List<String> sigs = new ArrayList<>();
		for (AseProcess p : processes)
		{
			if (StringUtil.hasValue(p.procName))
				sigs.add("proc:" + p.procName);
			else if (StringUtil.hasValue(p.getStatement()))
				sigs.add("sql:" + normalizeSqlForShape(p.getStatement()));
		}
		Collections.sort(sigs);
		raw.append("code=").append(String.join(";", sigs));

		return sha1HexPrefix(raw.toString(), 16);
	}

	/**
	 * Generate Sybase ASE T-SQL to inspect the database/object/page/row that <code>p</code> was waiting on.
	 */
	public String getWaitResourceSql(AseProcess p)
	{
		if (p == null)
			return null;
		StringBuilder sb = new StringBuilder();
		String dbRef = StringUtil.hasValue(p.waitDbName) ? "'" + p.waitDbName.replace("'", "''") + "'"
				: (p.waitDbId != null && p.waitDbId > 0 ? String.valueOf(p.waitDbId) : null);

		sb.append("-- spid ").append(p.spid).append(" waited for ").append(nvl(p.waitLockType, "lock"))
		  .append(" on ").append(p.getDisplayTarget(false)).append("\n");

		if (p.waitDbId != null && p.waitDbId > 0 && p.waitObjectId != null && p.waitObjectId > 0)
		{
			sb.append("SELECT db_name(").append(p.waitDbId).append(") AS DbName, ")
			  .append("object_name(").append(p.waitObjectId).append(", ").append(p.waitDbId).append(") AS ObjectName\nGO\n");
		}
		if (dbRef != null && p.waitPageNumber != null && p.waitPageNumber > 0)
		{
			sb.append("-- Inspect page ").append(p.waitPageNumber)
			  .append(p.waitRowNumber != null && p.waitRowNumber >= 0 ? " (look for row " + p.waitRowNumber + ")" : "")
			  .append(" (requires sa_role / sybase_ts_role):\n")
			  .append("DBCC traceon(3604)\nGO\n")
			  .append("DBCC page(").append(dbRef).append(", ").append(p.waitPageNumber).append(", 1)\nGO");
		}
		String res = sb.toString().trim();
		return res.contains("\n") ? res : null;
	}

	public String getWaitResourceSql()
	{
		Set<String> blocks = new LinkedHashSet<>();
		for (AseProcess p : processes)
		{
			String sql = getWaitResourceSql(p);
			if (StringUtil.hasValue(sql))
				blocks.add(sql);
		}
		return blocks.isEmpty() ? null : String.join("\n\n", blocks);
	}

	/**
	 * Produce a clean, human-readable ASE deadlock report that also round-trips losslessly through {@link #parseText}.
	 */
	public String toReportText()
	{
		SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
		String ts = eventTime == null ? "" : sdf.format(eventTime);

		Map<String, Object> meta = new LinkedHashMap<>();
		meta.put("deadlockId", deadlockId);
		meta.put("victimKpid", victimKpid);
		meta.put("eventTime",  ts.isEmpty() ? null : ts);
		List<Map<String, Object>> procMeta = new ArrayList<>(processes.size());
		for (AseProcess p : processes)
		{
			Map<String, Object> pm = new LinkedHashMap<>();
			pm.put("spid",              p.spid);
			pm.put("kpid",              p.kpid);
			pm.put("familyId",          p.familyId);
			pm.put("instanceId",        p.instanceId);
			pm.put("victim",            p.victim);
			pm.put("userName",          p.userName);
			pm.put("appName",           p.appName);
			pm.put("hostName",          p.hostName);
			pm.put("tranName",          p.tranName);
			pm.put("command",           p.command);
			pm.put("procName",          p.procName);
			pm.put("lineNumber",        p.lineNumber);
			pm.put("stmtNumber",        p.stmtNumber);
			pm.put("sqlText",           p.sqlText);
			pm.put("waitLockType",      p.waitLockType);
			pm.put("heldLockType",      p.heldLockType);
			pm.put("waitDbId",          p.waitDbId);
			pm.put("waitDbName",        p.waitDbName);
			pm.put("waitObjectId",      p.waitObjectId);
			pm.put("waitObjectName",    p.waitObjectName);
			pm.put("waitPageNumber",    p.waitPageNumber);
			pm.put("waitRowNumber",     p.waitRowNumber);
			pm.put("blockedBySpid",     p.blockedBySpid);
			pm.put("blockedByKpid",     p.blockedByKpid);
			pm.put("waitTimeMs",        p.waitTimeMs);
			pm.put("waitTimeEstimated", p.waitTimeEstimated);
			procMeta.add(pm);
		}
		meta.put("processes", procMeta);

		StringBuilder sb = new StringBuilder();
		try
		{
			sb.append("# DbxTune-ASE-Deadlock: ").append(new ObjectMapper().writeValueAsString(meta)).append("\n");
		}
		catch (Exception ignore)
		{
		}

		sb.append("Deadlock Id ").append(deadlockId).append(": detected")
		  .append(ts.isEmpty() ? "" : " at " + ts).append(".\n\n");

		for (AseProcess p : processes)
		{
			sb.append("Deadlock Id ").append(deadlockId).append(": Process (Familyid ").append(p.familyId)
			  .append(", Spid ").append(p.spid).append(", Kpid ").append(p.kpid).append(")");
			if (StringUtil.hasValue(p.userName) || StringUtil.hasValue(p.appName) || StringUtil.hasValue(p.hostName))
				sb.append(" [user=").append(nvl(p.userName, "-")).append(", app=").append(nvl(p.appName, "-")).append(", host=").append(nvl(p.hostName, "-")).append("]");
			sb.append(" was executing a ").append(nvl(p.command, "SQL")).append(" command");
			if (StringUtil.hasValue(p.procName))
				sb.append(" in the procedure '").append(p.procName).append("'");
			if (p.lineNumber > 0)
				sb.append(" at line ").append(p.lineNumber);
			sb.append(".\n");
			if (StringUtil.hasValue(p.sqlText))
				sb.append("SQL Text: ").append(p.sqlText).append("\n");
		}
		sb.append("\n");

		for (AseProcess p : processes)
		{
			if (p.blockedBySpid <= 0 && StringUtil.isNullOrBlank(p.waitLockType))
				continue;
			sb.append("Deadlock Id ").append(deadlockId).append(": Process (Familyid ").append(p.familyId)
			  .append(", Spid ").append(p.spid).append(") was waiting")
			  .append(p.waitTimeMs > 0 && !p.waitTimeEstimated ? " (" + p.waitTimeMs + " ms)" : "")
			  .append(" for a '").append(nvl(p.waitLockType, "lock")).append("' lock on ")
			  .append(p.getDisplayTarget(false))
			  .append(" but process (Spid ").append(p.blockedBySpid).append(") already held a lock on it.\n");
		}

		AseProcess v = getVictim();
		if (v != null)
		{
			sb.append("\nDeadlock Id ").append(deadlockId).append(": Process (Familyid ").append(v.familyId)
			  .append(", Spid ").append(v.spid).append(", Kpid ").append(v.kpid)
			  .append(") was chosen as the victim. End of deadlock information.\n");
		}
		return sb.toString();
	}

	//-------------------------------------------------------------------------
	// Internal utilities
	//-------------------------------------------------------------------------

	private static AseProcess createProc(int spid, int kpid, int fid, int instId)
	{
		AseProcess p = new AseProcess();
		p.spid       = spid;
		p.kpid       = kpid;
		p.familyId   = fid;
		p.instanceId = instId;
		return p;
	}

	private static String procKey(int spid, int kpid, int fid)
	{
		if (kpid != 0)
			return "kpid:" + kpid;
		return "spid:" + spid + ":fid:" + fid;
	}

	private static AseProcess lookupOrCreateBySpid(Map<String, AseProcess> procs, int[] ids)
	{
		int spid = ids[0];
		int kpid = ids[1];
		int fid  = ids[2];
		for (AseProcess existing : procs.values())
		{
			if (existing.spid == spid && (fid == 0 || existing.familyId == 0 || existing.familyId == fid))
			{
				if (existing.kpid == 0 && kpid != 0) existing.kpid = kpid;
				if (existing.familyId == 0 && fid != 0) existing.familyId = fid;
				return existing;
			}
		}
		String key = procKey(spid, kpid, fid);
		return procs.computeIfAbsent(key, k -> createProc(spid, kpid, fid, ids[3]));
	}

	/** Returns {spid, kpid, familyId, instanceId} from "Familyid 0, Spid 47, Suid 1" */
	private static int[] parseProcTuple(String tuple)
	{
		int spid = 0, kpid = 0, fid = 0, inst = 0;
		if (tuple != null)
		{
			Matcher m = PROC_IDS_KV.matcher(tuple);
			while (m.find())
			{
				String k = m.group(1).toLowerCase(Locale.ROOT);
				int    v = StringUtil.parseInt(m.group(2), 0);
				if      ("spid".equals(k))       spid = v;
				else if ("kpid".equals(k))       kpid = v;
				else if ("familyid".equals(k))   fid  = v;
				else if ("instanceid".equals(k)) inst = v;
			}
		}
		return new int[] { spid, kpid, fid, inst };
	}

	private static Timestamp parseAseTimestamp(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return null;
		String norm = s.trim().replace('/', '-');
		try
		{
			if (norm.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"))
				norm += ".000";
			else if (norm.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{1,2}"))
				norm = (norm + "00").substring(0, 23);
			LocalDateTime ldt = LocalDateTime.parse(norm, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
			return Timestamp.valueOf(ldt);
		}
		catch (Exception ex)
		{
			try { return Timestamp.valueOf(norm); }
			catch (Exception ignore) { return null; }
		}
	}

	private static Timestamp parseAnyTimestamp(String s, Timestamp fallback)
	{
		Timestamp ts = parseAseTimestamp(s);
		return ts != null ? ts : fallback;
	}

	private static Object getCI(Map<String, Object> row, String... names)
	{
		if (row == null)
			return null;
		for (String name : names)
		{
			if (row.containsKey(name))
				return row.get(name);
			for (Map.Entry<String, Object> e : row.entrySet())
			{
				if (e.getKey() != null && e.getKey().equalsIgnoreCase(name))
					return e.getValue();
			}
		}
		return null;
	}

	private static String getStrCI(Map<String, Object> row, String... names)
	{
		Object v = getCI(row, names);
		return v == null ? null : v.toString();
	}

	private static Integer getIntCI(Map<String, Object> row, String... names)
	{
		Object v = getCI(row, names);
		if (v == null) return null;
		if (v instanceof Number) return ((Number) v).intValue();
		String s = v.toString().trim();
		if (s.isEmpty()) return null;
		try { return Integer.valueOf(s); }
		catch (NumberFormatException ex) { return null; }
	}

	private static Long getLongCI(Map<String, Object> row, String... names)
	{
		Object v = getCI(row, names);
		if (v == null) return null;
		if (v instanceof Number) return ((Number) v).longValue();
		String s = v.toString().trim();
		if (s.isEmpty()) return null;
		try { return Long.valueOf(s); }
		catch (NumberFormatException ex) { return null; }
	}

	private static Timestamp getTimestampCI(Map<String, Object> row, String... names)
	{
		Object v = getCI(row, names);
		if (v == null) return null;
		if (v instanceof Timestamp) return (Timestamp) v;
		return parseAseTimestamp(v.toString());
	}

	private static String textOrNull(JsonNode node, String field)
	{
		JsonNode v = node.get(field);
		if (v == null || v.isNull())
			return null;
		String s = v.asText();
		return s == null || s.isEmpty() ? null : s;
	}

	private static String shortName(String qualified)
	{
		if (qualified == null)
			return "?";
		int dot = qualified.lastIndexOf('.');
		return dot >= 0 && dot + 1 < qualified.length() ? qualified.substring(dot + 1) : qualified;
	}

	private static String normalizeSqlForShape(String sql)
	{
		if (sql == null)
			return "";
		String s = sql.replaceAll("'[^']*'", "?")
				.replaceAll("\\b\\d+\\b", "?")
				.replaceAll("\\s+", " ")
				.trim()
				.toLowerCase(Locale.ROOT);
		return s.length() > 160 ? s.substring(0, 160) : s;
	}

	private static String sha1HexPrefix(String input, int hexChars)
	{
		try
		{
			MessageDigest md = MessageDigest.getInstance("SHA-1");
			byte[] dig = md.digest(input.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder(hexChars);
			for (int i = 0; i < dig.length && sb.length() < hexChars; i++)
				sb.append(String.format("%02x", dig[i] & 0xff));
			return sb.substring(0, Math.min(hexChars, sb.length()));
		}
		catch (Exception ex)
		{
			return Integer.toHexString(input.hashCode());
		}
	}

	private static void appendLine(StringBuilder sb, String line)
	{
		if (sb.length() > 0)
			sb.append("\n");
		sb.append(line);
	}

	private static int nvlInt(Integer v, int def) { return v == null ? def : v; }
	private static String nvl(String s, String def) { return StringUtil.hasValue(s) ? s : def; }
	private static String trimOrNull(String s) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : t; }
	private static String firstNonBlank(String a, String b) { return StringUtil.hasValue(a) ? a : b; }
}

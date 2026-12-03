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
package com.dbxtune.cm.oracle;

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

/**
 * Parsed Oracle deadlock trace dump (<code>DEADLOCK DETECTED ( ORA-00060 )</code>),
 * read from <code>V$DIAG_TRACE_FILE_CONTENTS</code> or pasted from an Oracle <code>.trc</code> file.
 * <p>
 * Note on Oracle <code>ORA-00060</code> semantics: Oracle rolls back <b>only the current statement</b>
 * of the victim session - its transaction remains open and continues holding locks from earlier statements
 * until the application issues <code>ROLLBACK</code> or <code>COMMIT</code>.
 */
public class OracleDeadlock
{
	/** Oracle checks for deadlocks roughly after 3 seconds of enqueue wait */
	public static final long DEFAULT_DEADLOCK_WAIT_MS = 3000L;

	/** Optional callback to resolve Oracle <code>dictionary objn</code> (OBJECT_ID) into <code>OWNER.OBJECT_NAME</code> */
	public interface ObjectResolver
	{
		String resolveObjectName(String pdbName, long objectId);
	}

	/** One Oracle session (SID) participating in an ORA-00060 deadlock */
	public static class OraProcess
	{
		public int     sid;
		public int     serial;
		public int     oraPid;
		public String  osPid;
		public boolean victim; // "THIS session" receiving ORA-00060 (statement-level rollback; transaction stays open!)

		public String  userName;
		public String  machine;
		public String  program;
		public String  appName;
		public String  sqlId;
		public String  statement;

		/** Enqueue resource waited on, e.g. TX-000A0015-000014B2 or TM-00012A4F-00000000 */
		public String  waitResource;
		public String  waitMode;     // X, S, SX, SSX, SS, ...
		public String  heldResource;
		public String  heldMode;

		public int     blockedBySid;
		public long    waitTimeMs;
		public boolean waitTimeEstimated;

		/** From "Rows waited on:" */
		public Long    dictObjn;
		public String  resolvedObject; // OWNER.TABLE_NAME if resolved, or inferred from SQL
		public String  inferredTable;
		public String  rowid;
		public Integer fileNo;
		public Long    blockNo;
		public Integer slotNo;
		public boolean noRowWait;

		public String getEffectiveObject(boolean shortTable)
		{
			if (StringUtil.hasValue(resolvedObject))
				return shortTable ? shortName(resolvedObject) : resolvedObject;
			if (StringUtil.hasValue(inferredTable))
				return "~" + (shortTable ? shortName(inferredTable) : inferredTable);
			if (dictObjn != null && dictObjn > 0)
				return "objn=" + dictObjn;
			return null;
		}

		public String getDisplayTarget(boolean shortTable)
		{
			String resType = waitResource != null && waitResource.contains("-")
					? waitResource.substring(0, waitResource.indexOf('-'))
					: StringUtil.nullToValue(waitResource, "TX");
			String obj = getEffectiveObject(shortTable);
			if (noRowWait)
			{
				String why = "S".equalsIgnoreCase(waitMode) ? "no row (PK/Unique/FK/ITL)" : "no row";
				return resType + (obj != null ? " on " + obj : "") + " [" + why + "]";
			}
			if (StringUtil.hasValue(rowid) && !rowid.startsWith("AAAA"))
				return (obj != null ? obj : resType) + " (rowid " + rowid + ")";
			if (obj != null)
				return resType + " on " + obj;
			return StringUtil.nullToValue(waitResource, "?");
		}
	}

	//-------------------------------------------------------------------------
	// Fields
	//-------------------------------------------------------------------------
	public Timestamp        eventTime;
	public String           pdbName;
	public String           traceFileName;
	public String           deadlockType; // e.g. "Transaction Deadlock"
	public List<OraProcess> processes = new ArrayList<>();
	public String           rawTrace;

	//-------------------------------------------------------------------------
	// Regexes for Oracle .trc deadlock dumps
	//-------------------------------------------------------------------------
	// *** 2026-11-30T16:15:22.418291+01:00 (ORCLPDB1(3))  OR  *** 2026-11-30 16:15:22.418
	private static final Pattern TRACE_TS_LINE = Pattern.compile(
			"^\\*\\*\\*\\s+(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)(?:Z|[+-]\\d{2}:?\\d{2})?(?:\\s+\\(([A-Za-z0-9_$#]+)(?:\\(\\d+\\))?\\))?");

	private static final Pattern DEADLOCK_START = Pattern.compile(
			"DEADLOCK\\s+DETECTED\\s*\\(\\s*ORA-0*60\\s*\\)", Pattern.CASE_INSENSITIVE);

	private static final Pattern BRACKET_TYPE = Pattern.compile(
			"^\\[([^\\]]*Deadlock[^\\]]*)\\]$", Pattern.CASE_INSENSITIVE);

	// Standard 7-token graph line:
	// TX-000A0015-000014B2   34   142   X          36   218         X   [optional wait_secs]
	private static final Pattern GRAPH_EDGE_LINE = Pattern.compile(
			"^([A-Z]{2}-[0-9A-Fa-f]+-[0-9A-Fa-f]+(?:-[0-9A-Fa-f]+-[0-9A-Fa-f]+)?)\\s+"
			+ "(\\d+)\\s+(\\d+)\\s+([A-Za-z]+)\\s+"
			+ "(\\d+)\\s+(\\d+)\\s+([A-Za-z]+)(?:\\s+(\\d+))?\\s*$");

	private static final Pattern ROW_WAIT_OBJ_ROWID = Pattern.compile(
			"^Session\\s+(\\d+):\\s+obj\\s*-\\s*rowid\\s*=\\s*([0-9A-Fa-f]+)\\s*-\\s*([A-Za-z0-9+/=]+)",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern ROW_WAIT_NO_ROW = Pattern.compile(
			"^Session\\s+(\\d+):\\s+no\\s+row", Pattern.CASE_INSENSITIVE);

	private static final Pattern ROW_WAIT_DICT_OBJN = Pattern.compile(
			"\\(dictionary\\s+objn\\s*-\\s*(\\d+),\\s*file\\s*-\\s*(\\d+),\\s*block\\s*-\\s*(\\d+),\\s*slot\\s*-\\s*(\\d+)\\)",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern SESSION_HEADER = Pattern.compile(
			"^Session\\s+(\\d+):\\s*$", Pattern.CASE_INSENSITIVE);

	private static final Pattern SID_SER_USER_LINE = Pattern.compile(
			"sid:\\s*(\\d+)\\s+ser:\\s*(\\d+).*?user:\\s*\\d+/(\\S+)", Pattern.CASE_INSENSITIVE);

	private static final Pattern MACHINE_PROGRAM_LINE = Pattern.compile(
			"machine:\\s*(\\S+)(?:\\s+program:\\s*(.+))?$", Pattern.CASE_INSENSITIVE);

	private static final Pattern APP_NAME_LINE = Pattern.compile(
			"application\\s+name:\\s*([^,]+)", Pattern.CASE_INSENSITIVE);

	private static final Pattern THIS_SQL_HEADER = Pattern.compile(
			"Current\\s+SQL\\s+Statement\\s+for\\s+this\\s+session\\s*(?:\\(sql_id=([a-z0-9]+)\\))?",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern METADATA_OBJ_LINE = Pattern.compile(
			"^#\\s*DbxTune-ORA-ObjMap:\\s*(.+)$");

	private static final Pattern SQL_UPDATE_TABLE = Pattern.compile("\\bUPDATE\\s+([a-zA-Z0-9_.\"$#]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_DELETE_TABLE = Pattern.compile("\\bDELETE\\s+(?:FROM\\s+)?([a-zA-Z0-9_.\"$#]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_INSERT_TABLE = Pattern.compile("\\bINSERT\\s+INTO\\s+([a-zA-Z0-9_.\"$#]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_MERGE_TABLE  = Pattern.compile("\\bMERGE\\s+INTO\\s+([a-zA-Z0-9_.\"$#]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_SELECT_FOR   = Pattern.compile("\\bFROM\\s+([a-zA-Z0-9_.\"$#]+)[\\s\\S]*?\\bFOR\\s+UPDATE\\b", Pattern.CASE_INSENSITIVE);

	//-------------------------------------------------------------------------
	// Parsing Entry Point
	//-------------------------------------------------------------------------

	public static List<OracleDeadlock> parseText(String traceText, Timestamp fallbackEventTime)
	{
		if (StringUtil.isNullOrBlank(traceText))
			throw new IllegalArgumentException("Paste an Oracle ORA-00060 trace dump ('DEADLOCK DETECTED ( ORA-00060 )' ...).");

		String[] lines = traceText.split("\\r?\\n");
		List<OracleDeadlock> out = new ArrayList<>();

		// Collect any embedded DbxTune object map header comments (# DbxTune-ORA-ObjMap: 76367=APPUSER.ORDERS,...)
		Map<Long, String> embeddedObjMap = new LinkedHashMap<>();
		for (String l : lines)
		{
			Matcher mm = METADATA_OBJ_LINE.matcher(l.trim());
			if (mm.matches())
			{
				for (String pair : mm.group(1).split(","))
				{
					int eq = pair.indexOf('=');
					if (eq > 0)
					{
						long oid = StringUtil.parseLong(pair.substring(0, eq).trim(), 0L);
						String nm = pair.substring(eq + 1).trim();
						if (oid > 0 && !nm.isEmpty())
							embeddedObjMap.put(oid, nm);
					}
				}
			}
		}

		Timestamp lastSeenTs  = fallbackEventTime;
		String    lastSeenPdb = null;

		for (int i = 0; i < lines.length; i++)
		{
			String trimmed = lines[i].trim();
			Matcher tsm = TRACE_TS_LINE.matcher(trimmed);
			if (tsm.find())
			{
				Timestamp t = parseOraTimestamp(tsm.group(1));
				if (t != null)
					lastSeenTs = t;
				if (tsm.group(2) != null)
					lastSeenPdb = tsm.group(2);
				continue;
			}

			if (DEADLOCK_START.matcher(trimmed).find())
			{
				int blockEnd = findBlockEnd(lines, i + 1);
				OracleDeadlock dl = parseSingleBlock(lines, i, blockEnd, lastSeenTs, lastSeenPdb, embeddedObjMap);
				if (dl != null && !dl.processes.isEmpty())
					out.add(dl);
				i = blockEnd - 1;
			}
		}

		if (out.isEmpty())
			throw new IllegalArgumentException("No 'DEADLOCK DETECTED ( ORA-00060 )' graph found in the trace text.");

		return out;
	}

	private static int findBlockEnd(String[] lines, int fromIdx)
	{
		boolean seenThisSessionSql = false;
		for (int i = fromIdx; i < lines.length; i++)
		{
			String t = lines[i].trim();
			if (DEADLOCK_START.matcher(t).find())
				return i;
			if (THIS_SQL_HEADER.matcher(t).find())
				seenThisSessionSql = true;
			if (seenThisSessionSql && (t.startsWith("=====") || t.startsWith("Process State") || t.startsWith("----- Call Stack") || t.startsWith("END OF STMT")))
				return i + 1;
		}
		return lines.length;
	}

	private static OracleDeadlock parseSingleBlock(
			String[] lines, int startIdx, int endIdx,
			Timestamp ts, String pdb, Map<Long, String> embeddedObjMap)
	{
		OracleDeadlock d = new OracleDeadlock();
		d.eventTime = ts;
		d.pdbName   = pdb;

		StringBuilder rawBuf = new StringBuilder();
		if (ts != null)
		{
			rawBuf.append("*** ").append(new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS").format(ts));
			if (StringUtil.hasValue(pdb))
				rawBuf.append(" (").append(pdb).append(")");
			rawBuf.append("\n");
		}

		Map<Integer, OraProcess> bySid = new LinkedHashMap<>();
		Set<Integer> waitingSectionSids = new LinkedHashSet<>();
		Integer firstBlockerSid = null;

		String section = "HEADER"; // HEADER | GRAPH | ROWS | WAITING_SESS | THIS_SESS | THIS_SQL
		OraProcess curRowSess  = null;
		OraProcess curWaitSess = null;
		boolean readingWaitSql = false;
		StringBuilder sqlBuf   = new StringBuilder();
		String thisSqlId       = null;

		for (int i = startIdx; i < endIdx; i++)
		{
			String rawLine = lines[i];
			String trimmed = rawLine.trim();
			appendLine(rawBuf, rawLine);

			Matcher btm = BRACKET_TYPE.matcher(trimmed);
			if (btm.matches())
			{
				d.deadlockType = btm.group(1).trim();
				continue;
			}

			if (trimmed.equalsIgnoreCase("Deadlock graph:"))
			{
				section = "GRAPH";
				continue;
			}
			if (trimmed.equalsIgnoreCase("Rows waited on:"))
			{
				section = "ROWS";
				continue;
			}
			if (trimmed.contains("Information for waiting sessions"))
			{
				section = "WAITING_SESS";
				curWaitSess    = null;
				readingWaitSql = false;
				sqlBuf.setLength(0);
				continue;
			}
			if (trimmed.contains("End of information for waiting sessions"))
			{
				if (readingWaitSql && curWaitSess != null)
					flushSql(curWaitSess, sqlBuf);
				readingWaitSql = false;
				curWaitSess    = null;
				section        = "AFTER_WAITING";
				continue;
			}
			if (trimmed.startsWith("Information for THIS session"))
			{
				section = "THIS_SESS";
				continue;
			}
			Matcher tsm = THIS_SQL_HEADER.matcher(trimmed);
			if (tsm.find())
			{
				thisSqlId = tsm.group(1);
				section   = "THIS_SQL";
				sqlBuf.setLength(0);
				continue;
			}

			if ("GRAPH".equals(section))
			{
				Matcher gm = GRAPH_EDGE_LINE.matcher(trimmed);
				if (gm.matches())
				{
					String resName  = gm.group(1);
					int    bPid     = StringUtil.parseInt(gm.group(2), 0);
					int    bSid     = StringUtil.parseInt(gm.group(3), 0);
					String bHolds   = gm.group(4);
					int    wPid     = StringUtil.parseInt(gm.group(5), 0);
					int    wSid     = StringUtil.parseInt(gm.group(6), 0);
					String wWaits   = gm.group(7);
					Long   waitSecs = gm.group(8) != null ? StringUtil.parseLong(gm.group(8), 0L) : null;

					if (firstBlockerSid == null)
						firstBlockerSid = bSid;

					OraProcess blocker = bySid.computeIfAbsent(bSid, k -> createProc(k));
					OraProcess waiter  = bySid.computeIfAbsent(wSid, k -> createProc(k));
					if (blocker.oraPid == 0) blocker.oraPid = bPid;
					if (waiter.oraPid  == 0) waiter.oraPid  = wPid;

					blocker.heldResource = firstNonBlank(blocker.heldResource, resName);
					blocker.heldMode     = firstNonBlank(blocker.heldMode, bHolds);

					waiter.waitResource  = resName;
					waiter.waitMode      = wWaits;
					waiter.blockedBySid  = bSid;
					if (waitSecs != null && waitSecs > 0)
					{
						waiter.waitTimeMs        = waitSecs * 1000L;
						waiter.waitTimeEstimated = false;
					}

					// For TM-<hex_obj_id>-00000000 table locks, extract object_id directly from resource name!
					if (resName.startsWith("TM-") && waiter.dictObjn == null)
					{
						String[] parts = resName.split("-");
						if (parts.length >= 2)
						{
							try { waiter.dictObjn = Long.parseLong(parts[1], 16); }
							catch (NumberFormatException ignore) {}
						}
					}
				}
			}
			else if ("ROWS".equals(section))
			{
				Matcher rwm = ROW_WAIT_OBJ_ROWID.matcher(trimmed);
				if (rwm.find())
				{
					int sid = StringUtil.parseInt(rwm.group(1), 0);
					curRowSess = bySid.computeIfAbsent(sid, k -> createProc(k));
					try { curRowSess.dictObjn = Long.parseLong(rwm.group(2), 16); }
					catch (NumberFormatException ignore) {}
					curRowSess.rowid = rwm.group(3);
					continue;
				}
				Matcher nrm = ROW_WAIT_NO_ROW.matcher(trimmed);
				if (nrm.find())
				{
					int sid = StringUtil.parseInt(nrm.group(1), 0);
					curRowSess = bySid.computeIfAbsent(sid, k -> createProc(k));
					curRowSess.noRowWait = true;
					continue;
				}
				Matcher dom = ROW_WAIT_DICT_OBJN.matcher(trimmed);
				if (dom.find() && curRowSess != null)
				{
					curRowSess.dictObjn = StringUtil.parseLong(dom.group(1), 0L);
					curRowSess.fileNo   = StringUtil.parseInt(dom.group(2), 0);
					curRowSess.blockNo  = StringUtil.parseLong(dom.group(3), 0L);
					curRowSess.slotNo   = StringUtil.parseInt(dom.group(4), 0);
				}
			}
			else if ("WAITING_SESS".equals(section))
			{
				Matcher shm = SESSION_HEADER.matcher(trimmed);
				if (shm.matches())
				{
					if (readingWaitSql && curWaitSess != null)
						flushSql(curWaitSess, sqlBuf);
					readingWaitSql = false;
					int sid = StringUtil.parseInt(shm.group(1), 0);
					waitingSectionSids.add(sid);
					curWaitSess = bySid.computeIfAbsent(sid, k -> createProc(k));
					continue;
				}
				if (curWaitSess == null)
					continue;

				if (trimmed.equalsIgnoreCase("current SQL:"))
				{
					readingWaitSql = true;
					sqlBuf.setLength(0);
					continue;
				}
				if (readingWaitSql)
				{
					if (trimmed.startsWith("short stack dump:") || trimmed.startsWith("-----"))
					{
						flushSql(curWaitSess, sqlBuf);
						readingWaitSql = false;
					}
					else
					{
						appendLine(sqlBuf, rawLine.stripLeading());
					}
					continue;
				}

				Matcher ssu = SID_SER_USER_LINE.matcher(trimmed);
				if (ssu.find())
				{
					curWaitSess.serial   = StringUtil.parseInt(ssu.group(2), 0);
					curWaitSess.userName = ssu.group(3);
					continue;
				}
				Matcher mpl = MACHINE_PROGRAM_LINE.matcher(trimmed);
				if (mpl.find())
				{
					curWaitSess.machine = mpl.group(1);
					if (mpl.group(2) != null)
						curWaitSess.program = mpl.group(2).trim();
					continue;
				}
				Matcher anl = APP_NAME_LINE.matcher(trimmed);
				if (anl.find())
				{
					curWaitSess.appName = anl.group(1).trim();
				}
			}
			else if ("THIS_SQL".equals(section))
			{
				if (trimmed.startsWith("=====") || trimmed.startsWith("Process State") || trimmed.startsWith("-----") || trimmed.startsWith("END OF STMT"))
				{
					section = "DONE";
				}
				else
				{
					appendLine(sqlBuf, rawLine.stripLeading());
				}
			}
		}

		// Identify THIS session (the victim receiving ORA-00060): the graph SID NOT in waitingSectionSids (or firstBlockerSid)
		OraProcess victim = null;
		if (!waitingSectionSids.isEmpty())
		{
			for (OraProcess p : bySid.values())
			{
				if (!waitingSectionSids.contains(p.sid))
				{
					victim = p;
					break;
				}
			}
		}
		if (victim == null && firstBlockerSid != null)
			victim = bySid.get(firstBlockerSid);
		if (victim == null && !bySid.isEmpty())
			victim = bySid.values().iterator().next();

		if (victim != null)
		{
			victim.victim = true;
			victim.sqlId  = thisSqlId;
			if (sqlBuf.length() > 0 && StringUtil.isNullOrBlank(victim.statement))
				victim.statement = sqlBuf.toString().trim();
			if (victim.waitTimeMs <= 0)
			{
				victim.waitTimeMs        = DEFAULT_DEADLOCK_WAIT_MS;
				victim.waitTimeEstimated = true;
			}
		}

		for (OraProcess p : bySid.values())
		{
			if (p.dictObjn != null && embeddedObjMap.containsKey(p.dictObjn))
				p.resolvedObject = embeddedObjMap.get(p.dictObjn);
			p.inferredTable = extractTableFromSql(p.statement);
		}

		if (victim != null)
			d.processes.add(victim);
		for (OraProcess p : bySid.values())
		{
			if (p != victim)
				d.processes.add(p);
		}

		d.rawTrace = rawBuf.toString().trim();
		return d;
	}

	//-------------------------------------------------------------------------
	// Object Resolution & Summary Helpers
	//-------------------------------------------------------------------------

	public void resolveObjects(ObjectResolver resolver)
	{
		if (resolver == null)
			return;
		Map<Long, String> resolved = new LinkedHashMap<>();
		for (OraProcess p : processes)
		{
			if (p.dictObjn != null && p.dictObjn > 0 && StringUtil.isNullOrBlank(p.resolvedObject))
			{
				String name = resolver.resolveObjectName(pdbName, p.dictObjn);
				if (StringUtil.hasValue(name))
				{
					p.resolvedObject = name;
					resolved.put(p.dictObjn, name);
				}
			}
			else if (p.dictObjn != null && StringUtil.hasValue(p.resolvedObject))
			{
				resolved.put(p.dictObjn, p.resolvedObject);
			}
		}
		// Embed resolved object map at top of rawTrace so DSR .trc downloads & DbxCentral 'view' preserve object names!
		if (!resolved.isEmpty() && rawTrace != null && !rawTrace.startsWith("# DbxTune-ORA-ObjMap:"))
		{
			StringBuilder hdr = new StringBuilder("# DbxTune-ORA-ObjMap: ");
			int k = 0;
			for (Map.Entry<Long, String> e : resolved.entrySet())
			{
				if (k++ > 0) hdr.append(",");
				hdr.append(e.getKey()).append("=").append(e.getValue());
			}
			rawTrace = hdr.append("\n").append(rawTrace).toString();
		}
	}

	public OraProcess getVictim()
	{
		for (OraProcess p : processes)
		{
			if (p.victim)
				return p;
		}
		return processes.isEmpty() ? null : processes.get(0);
	}

	public List<Integer> getSids()
	{
		List<Integer> list = new ArrayList<>(processes.size());
		for (OraProcess p : processes)
			list.add(p.sid);
		return list;
	}

	public String getOtherSids()
	{
		Set<String> set = new LinkedHashSet<>();
		for (OraProcess p : processes)
		{
			if (!p.victim)
				set.add(String.valueOf(p.sid));
		}
		return set.isEmpty() ? null : String.join(", ", set);
	}

	public String getOtherStatements()
	{
		List<String> list = new ArrayList<>();
		for (OraProcess p : processes)
		{
			if (!p.victim && StringUtil.hasValue(p.statement))
				list.add("-- sid " + p.sid + (StringUtil.hasValue(p.userName) ? " (" + p.userName + ")" : "") + "\n" + p.statement);
		}
		return list.isEmpty() ? null : String.join("\n\n", list);
	}

	public String getObjects()
	{
		Set<String> objs = new TreeSet<>();
		for (OraProcess p : processes)
		{
			String eff = p.getEffectiveObject(false);
			if (StringUtil.hasValue(eff))
				objs.add(eff);
		}
		return objs.isEmpty() ? null : String.join(", ", objs);
	}

	public String getLockModes()
	{
		Set<String> modes = new LinkedHashSet<>();
		for (OraProcess p : processes)
		{
			if (StringUtil.hasValue(p.waitResource) || StringUtil.hasValue(p.waitMode))
			{
				String resType = p.waitResource != null && p.waitResource.contains("-")
						? p.waitResource.substring(0, p.waitResource.indexOf('-'))
						: "TX";
				modes.add(resType + ":" + StringUtil.nullToValue(p.waitMode, "?"));
			}
		}
		return modes.isEmpty() ? null : String.join(", ", modes);
	}

	public boolean hasMeasuredWaitTimes()
	{
		for (OraProcess p : processes)
		{
			if (p.waitTimeMs > 0 && !p.waitTimeEstimated)
				return true;
		}
		return false;
	}

	public long getMaxWaitTimeMs()
	{
		long max = 0L;
		for (OraProcess p : processes)
			max = Math.max(max, p.waitTimeMs);
		return max;
	}

	public String getDeadlockId()
	{
		OraProcess v = getVictim();
		String ts = eventTime == null ? "no-time" : new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS").format(eventTime);
		return ts + "_sid" + (v == null ? 0 : v.sid);
	}

	public String describeHeldLocks(int sid, boolean shortTable)
	{
		Set<String> held = new LinkedHashSet<>();
		OraProcess self = null;
		for (OraProcess p : processes)
		{
			if (p.sid == sid)
				self = p;
		}
		for (OraProcess p : processes)
		{
			if (p.blockedBySid == sid)
			{
				String mode = self != null && StringUtil.hasValue(self.heldMode) ? self.heldMode + " on " : "";
				held.add(mode + p.getDisplayTarget(shortTable));
			}
		}
		if (held.isEmpty() && self != null && StringUtil.hasValue(self.heldMode))
			return "holds " + self.heldMode + " (" + StringUtil.nullToValue(self.heldResource, "TX") + ")";
		return held.isEmpty() ? "tx open" : "holds " + String.join(", ", held);
	}

	public String getShapeKey()
	{
		StringBuilder raw = new StringBuilder();
		raw.append("objs=").append(StringUtil.nullToValue(getObjects(), "")).append("|");
		raw.append("modes=").append(StringUtil.nullToValue(getLockModes(), "")).append("|");

		List<String> sqls = new ArrayList<>();
		for (OraProcess p : processes)
		{
			if (StringUtil.hasValue(p.sqlId))
				sqls.add("sqlid:" + p.sqlId);
			else if (StringUtil.hasValue(p.statement))
				sqls.add("sql:" + normalizeSqlForShape(p.statement));
		}
		Collections.sort(sqls);
		raw.append("code=").append(String.join(";", sqls));

		return sha1HexPrefix(raw.toString(), 16);
	}

	public String getWaitResourceSql(OraProcess p)
	{
		if (p == null)
			return null;

		StringBuilder sb = new StringBuilder();
		sb.append("-- SID ").append(p.sid).append(" waited for ").append(StringUtil.nullToValue(p.waitMode, "lock"))
		  .append(" on ").append(p.getDisplayTarget(false));

		if (p.noRowWait)
		{
			sb.append("\n-- Note: 'no row' wait in Oracle typically indicates a Primary/Unique Key collision,")
			  .append("\n--       an unindexed Foreign Key child table lock, or an ITL (INITRANS) slot wait.");
		}
		if (p.dictObjn != null && p.dictObjn > 0 && StringUtil.isNullOrBlank(p.resolvedObject))
		{
			sb.append("\nSELECT OWNER, OBJECT_NAME, OBJECT_TYPE FROM ALL_OBJECTS WHERE OBJECT_ID = ").append(p.dictObjn).append(";");
		}
		if (StringUtil.hasValue(p.rowid) && !p.rowid.startsWith("AAAA"))
		{
			String tbl = StringUtil.hasValue(p.resolvedObject) ? p.resolvedObject
					: (StringUtil.hasValue(p.inferredTable) ? p.inferredTable : "<OWNER.TABLE_FOR_OBJN_" + p.dictObjn + ">");
			sb.append("\nSELECT * FROM ").append(tbl).append(" WHERE rowid = '").append(p.rowid).append("';");
		}

		String out = sb.toString().trim();
		return out.contains("\n") ? out : null;
	}

	public String getWaitResourceSql()
	{
		Set<String> blocks = new LinkedHashSet<>();
		for (OraProcess p : processes)
		{
			String sql = getWaitResourceSql(p);
			if (StringUtil.hasValue(sql))
				blocks.add(sql);
		}
		return blocks.isEmpty() ? null : String.join("\n\n", blocks);
	}

	public String toTraceText()
	{
		return StringUtil.nullToValue(rawTrace, "");
	}

	//-------------------------------------------------------------------------
	// Internal helpers
	//-------------------------------------------------------------------------

	private static OraProcess createProc(int sid)
	{
		OraProcess p = new OraProcess();
		p.sid = sid;
		return p;
	}

	private static void flushSql(OraProcess p, StringBuilder buf)
	{
		if (p != null && buf.length() > 0)
		{
			String s = buf.toString().trim();
			if (!s.isEmpty())
				p.statement = s;
		}
		buf.setLength(0);
	}

	private static String extractTableFromSql(String sql)
	{
		if (StringUtil.isNullOrBlank(sql))
			return null;
		String clean = sql.replaceAll("/\\*[\\s\\S]*?\\*/", " ").replaceAll("--[^\\r\\n]*", " ");
		Pattern[] pats = { SQL_UPDATE_TABLE, SQL_DELETE_TABLE, SQL_INSERT_TABLE, SQL_MERGE_TABLE, SQL_SELECT_FOR };
		for (Pattern pat : pats)
		{
			Matcher m = pat.matcher(clean);
			if (m.find())
			{
				String cand = m.group(1).replace("\"", "").trim();
				if (!cand.isEmpty() && !"DUAL".equalsIgnoreCase(cand) && !"SET".equalsIgnoreCase(cand))
					return cand;
			}
		}
		return null;
	}

	private static Timestamp parseOraTimestamp(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return null;
		String norm = s.trim().replace('T', ' ');
		int dot = norm.indexOf('.');
		if (dot > 0 && norm.length() > dot + 4)
			norm = norm.substring(0, dot + 4);
		else if (dot < 0 && norm.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"))
			norm += ".000";
		try
		{
			LocalDateTime ldt = LocalDateTime.parse(norm, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
			return Timestamp.valueOf(ldt);
		}
		catch (Exception ex)
		{
			try { return Timestamp.valueOf(norm); }
			catch (Exception ignore) { return null; }
		}
	}

	private static String shortName(String q)
	{
		if (q == null) return "?";
		int dot = q.lastIndexOf('.');
		return dot >= 0 && dot + 1 < q.length() ? q.substring(dot + 1) : q;
	}

	private static String normalizeSqlForShape(String sql)
	{
		if (sql == null) return "";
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

	private static String firstNonBlank(String a, String b)
	{
		return StringUtil.hasValue(a) ? a : b;
	}
}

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
package com.dbxtune.cm.mysql;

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
 * Parsed MySQL / MariaDB InnoDB deadlock report (Error <code>1213</code>, SQLSTATE <code>40001</code>), supporting:
 * <ul>
 *   <li><code>SHOW ENGINE INNODB STATUS</code> (full output or just the <code>LATEST DETECTED DEADLOCK</code> section, on both MySQL 5.7/8.0/8.4 and MariaDB 10.x/11.x).</li>
 *   <li>MySQL 8.0+ <code>performance_schema.error_log</code> / server error log entries (<code>MY-012468</code> + <code>MY-012469</code> when <code>innodb_print_all_deadlocks = ON</code>).</li>
 *   <li>MariaDB error log <code>InnoDB: Transactions deadlock detected</code> multi-line dumps (including multiple deadlocks in a single paste).</li>
 * </ul>
 */
public class MySqlDeadlock
{
	/** One InnoDB lock record inside HOLDS THE LOCK(S) or WAITING FOR THIS LOCK TO BE GRANTED */
	public static class InnoDbLock
	{
		public String  kind;       // RECORD LOCKS | TABLE LOCK
		public Long    spaceId;
		public Long    pageNo;
		public Integer heapNo;
		public String  indexName;
		public String  schemaName;
		public String  tableName;
		public String  lockMode;   // e.g. "X", "S", "IX", "X, gap", "X, rec but not gap", "S, insert intention"
		public String  rawDesc;
		public String  decodedKeyHint;

		public String getQualifiedTable(boolean shortTable)
		{
			if (StringUtil.isNullOrBlank(tableName))
				return "?";
			if (shortTable || StringUtil.isNullOrBlank(schemaName))
				return tableName;
			return schemaName + "." + tableName;
		}

		public String getDisplayTarget(boolean shortTable)
		{
			String tbl = getQualifiedTable(shortTable);
			String idx = StringUtil.hasValue(indexName) ? "." + indexName : "";
			String loc = (pageNo != null ? " (page " + pageNo + (heapNo != null ? ", heap " + heapNo : "") + ")" : "");
			return tbl + idx + loc;
		}
	}

	/** One InnoDB transaction (lane) participating in a MySQL / MariaDB deadlock */
	public static class MyProcess
	{
		public int              txNum;        // 1, 2, ... from "*** (N) TRANSACTION:"
		public String           trxId;        // InnoDB transaction ID (decimal or hex)
		public long             threadId;     // MySQL thread id (connection / processlist id)
		public boolean          victim;

		public long             activeSec;    // ACTIVE <N> sec
		public long             waitSec;      // waiting <N> sec (if present)
		public String           trxOperation; // e.g. "starting index read", "updating or deleting", "inserting"
		public int              lockStructs;
		public int              rowLocks;
		public int              undoEntries;

		public long             queryId;
		public String           host;
		public String           userName;
		public String           threadState;  // e.g. "updating", "statistics", "executing"
		public String           statement;

		public List<InnoDbLock> heldLocks = new ArrayList<>();
		public InnoDbLock       waitLock;
		public long             blockedByThreadId;
		public int              blockedByTxNum;

		public String getDbName()
		{
			if (waitLock != null && StringUtil.hasValue(waitLock.schemaName))
				return waitLock.schemaName;
			for (InnoDbLock l : heldLocks)
			{
				if (StringUtil.hasValue(l.schemaName))
					return l.schemaName;
			}
			return null;
		}

		public long getEffectiveActiveMs()
		{
			return Math.max(activeSec * 1000L, getEffectiveWaitMs() + 200L);
		}

		public long getEffectiveWaitMs()
		{
			if (waitSec > 0)
				return waitSec * 1000L;
			if (activeSec > 0)
				return Math.max(200L, Math.min(activeSec * 1000L, 1000L));
			return 500L;
		}

		public boolean isWaitTimeEstimated()
		{
			return waitSec <= 0;
		}

		public String getDisplayTarget(boolean shortTable)
		{
			return waitLock != null ? waitLock.getDisplayTarget(shortTable) : "?";
		}

		public String getWaitLockMode()
		{
			return waitLock != null ? waitLock.lockMode : null;
		}
	}

	//-------------------------------------------------------------------------
	// Fields
	//-------------------------------------------------------------------------
	public Timestamp       eventTime;
	public int             rolledBackTxNum;
	public List<MyProcess> processes = new ArrayList<>();
	public String          rawText;

	//-------------------------------------------------------------------------
	// Regexes for InnoDB status & error_log output
	//-------------------------------------------------------------------------
	private static final Pattern HEADER_TS_LINE = Pattern.compile(
			"^(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)(?:Z|[+-]\\d{2}:?\\d{2})?\\s+(?:0x[0-9a-fA-F]+|\\d+\\s+\\[(?:Note|Warning|Error)\\])");

	private static final Pattern LOG_LINE_PREFIX = Pattern.compile(
			"^(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:Z|[+-]\\d{2}:?\\d{2})?)\\s+\\d+\\s+\\[(?:Note|Warning|Error)\\]\\s+(?:\\[MY-\\d+\\]\\s+\\[InnoDB\\]|InnoDB:)\\s*(.*)$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern TX_HEADER = Pattern.compile(
			"^\\*\\*\\*\\s*\\((\\d+)\\)\\s*TRANSACTION:\\s*$", Pattern.CASE_INSENSITIVE);

	private static final Pattern TX_ACTIVE_LINE = Pattern.compile(
			"^TRANSACTION\\s+([0-9a-fA-Fx]+),\\s*ACTIVE(?:\\s*\\([^\\)]+\\))?\\s+(\\d+)\\s*sec(?:\\s+(.*))?$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern LOCK_WAIT_SUMMARY = Pattern.compile(
			"^(?:LOCK\\s+WAIT\\s+)?(\\d+)\\s+lock\\s+struct\\(s\\).*?(?:,\\s*(\\d+)\\s+row\\s+lock\\(s\\))?(?:,\\s*undo\\s+log\\s+entries\\s+(\\d+))?",
			Pattern.CASE_INSENSITIVE);

	// MySQL thread id 41, OS thread handle 140231987654400, query id 9812 10.0.1.15 appuser updating
	// MariaDB thread id 41, OS thread handle 0x7f..., query id 9812 localhost root Updating
	private static final Pattern THREAD_LINE = Pattern.compile(
			"^(?:MySQL|MariaDB)\\s+thread\\s+id\\s+(\\d+),\\s*OS\\s+thread\\s+handle\\s+[^,]+,\\s*query\\s+id\\s+(\\d+)(?:\\s+(.*))?$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern HOLDS_HEADER = Pattern.compile(
			"^\\*\\*\\*\\s*\\((\\d+)\\)\\s*HOLDS\\s+THE\\s+LOCK\\(S\\):\\s*$", Pattern.CASE_INSENSITIVE);

	private static final Pattern WAITING_HEADER = Pattern.compile(
			"^\\*\\*\\*\\s*\\((\\d+)\\)\\s*WAITING\\s+(?:(\\d+)\\s*SEC\\s+)?FOR\\s+THIS\\s+LOCK\\s+TO\\s+BE\\s+GRANTED:\\s*$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern ROLLBACK_LINE = Pattern.compile(
			"^\\*\\*\\*\\s*WE\\s+ROLL\\s+BACK\\s+TRANSACTION\\s*\\((\\d+)\\)", Pattern.CASE_INSENSITIVE);

	private static final Pattern RECORD_LOCK_LINE = Pattern.compile(
			"^RECORD\\s+LOCKS\\s+space\\s+id\\s+(\\d+)\\s+page\\s+no\\s+(\\d+).*?index\\s+(`[^`]+`|\\S+)\\s+of\\s+table\\s+(`[^`]+`(?:\\.`[^`]+`)?|\\S+)\\s+trx\\s+id\\s+\\S+\\s+lock[_\\s]mode\\s+(.+)$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern TABLE_LOCK_LINE = Pattern.compile(
			"^TABLE\\s+LOCK\\s+table\\s+(`[^`]+`(?:\\.`[^`]+`)?|\\S+)\\s+trx\\s+id\\s+\\S+\\s+lock\\s+mode\\s+(.+)$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern HEAP_NO_LINE = Pattern.compile(
			"heap\\s+no\\s+(\\d+)", Pattern.CASE_INSENSITIVE);

	private static final Pattern FIELD_ZERO_HEX = Pattern.compile(
			"^\\s*0:\\s+len\\s+(\\d+);\\s+hex\\s+([0-9a-fA-F]+);\\s+asc\\s*(.*?);;$");

	//-------------------------------------------------------------------------
	// Public Parsing Entry Points
	//-------------------------------------------------------------------------

	/**
	 * Extract and parse the <code>LATEST DETECTED DEADLOCK</code> section from <code>SHOW ENGINE INNODB STATUS</code>.
	 * Returns <code>null</code> if InnoDB has recorded no deadlock since startup.
	 */
	public static MySqlDeadlock parseInnoDbStatus(String statusText, Timestamp fallbackEventTime)
	{
		if (StringUtil.isNullOrBlank(statusText))
			return null;

		String section = extractLatestDeadlockSection(statusText);
		if (section == null)
			return null;

		List<MySqlDeadlock> list = parseDeadlockBlocks(section, fallbackEventTime);
		return list.isEmpty() ? null : list.get(0);
	}

	/**
	 * Parse pasted InnoDB status output, <code>MY-012468</code>/<code>MY-012469</code> error log lines,
	 * MariaDB error log deadlock dumps, or DSR <code>.log</code> exports (supporting multiple deadlocks in one paste).
	 */
	public static List<MySqlDeadlock> parseText(String text, Timestamp fallbackEventTime)
	{
		if (StringUtil.isNullOrBlank(text))
			throw new IllegalArgumentException("Paste SHOW ENGINE INNODB STATUS output or InnoDB deadlock error log lines.");

		String section = extractLatestDeadlockSection(text);
		String input   = section != null ? section : text;

		List<MySqlDeadlock> list = parseDeadlockBlocks(input, fallbackEventTime);
		if (list.isEmpty())
			throw new IllegalArgumentException("No InnoDB deadlock block ('*** (1) TRANSACTION:' ... '*** WE ROLL BACK TRANSACTION') found in the input.");
		return list;
	}

	public static String extractLatestDeadlockSection(String statusText)
	{
		if (statusText == null)
			return null;
		int idx = statusText.indexOf("LATEST DETECTED DEADLOCK");
		if (idx < 0)
			return null;

		// Skip past header dashes line after LATEST DETECTED DEADLOCK
		int start = statusText.indexOf('\n', idx);
		if (start < 0)
			return null;
		int nextNl = statusText.indexOf('\n', start + 1);
		if (nextNl > 0 && statusText.substring(start + 1, nextNl).trim().startsWith("---"))
			start = nextNl + 1;
		else
			start = start + 1;

		// End at next "------------\nTRANSACTIONS" or "--------\n" section header
		int end = statusText.indexOf("\n------------\nTRANSACTIONS", start);
		if (end < 0)
		{
			int rb = statusText.indexOf("*** WE ROLL BACK TRANSACTION", start);
			if (rb > 0)
			{
				int rbEnd = statusText.indexOf('\n', rb);
				end = rbEnd > 0 ? rbEnd : statusText.length();
			}
			else
			{
				end = statusText.length();
			}
		}
		String sub = statusText.substring(start, end).trim();
		return sub.contains("TRANSACTION") ? sub : null;
	}

	private static List<MySqlDeadlock> parseDeadlockBlocks(String text, Timestamp fallbackEventTime)
	{
		String[] rawLines = text.split("\\r?\\n");
		List<MySqlDeadlock> results = new ArrayList<>();

		Timestamp pendingTs = fallbackEventTime;
		Map<Integer, MyProcess> txMap = new LinkedHashMap<>();
		MyProcess curProc = null;
		String section = null; // "TX", "HOLDS", "WAITS"
		InnoDbLock lastLock = null;
		StringBuilder sqlBuf = new StringBuilder();
		StringBuilder rawBuf = new StringBuilder();

		for (String origLine : rawLines)
		{
			String line = origLine;
			Matcher lm = LOG_LINE_PREFIX.matcher(origLine);
			if (lm.matches())
			{
				Timestamp t = parseMyTimestamp(lm.group(1));
				if (t != null)
					pendingTs = t;
				line = lm.group(2);
			}
			String trimmed = line.trim();

			// Stop if full INNODB STATUS continues into TRANSACTIONS section
			if ("TRANSACTIONS".equals(trimmed) && !txMap.isEmpty())
			{
				flushSql(curProc, sqlBuf);
				results.add(finishDeadlock(pendingTs, 0, txMap, rawBuf.toString()));
				txMap = new LinkedHashMap<>();
				rawBuf.setLength(0);
				curProc = null;
				section = null;
				break;
			}

			Matcher hm = HEADER_TS_LINE.matcher(trimmed);
			if (hm.find() && txMap.isEmpty())
			{
				Timestamp t = parseMyTimestamp(hm.group(1));
				if (t != null)
					pendingTs = t;
				appendLine(rawBuf, origLine);
				continue;
			}

			if (trimmed.contains("Transactions deadlock detected"))
			{
				if (!txMap.isEmpty())
				{
					flushSql(curProc, sqlBuf);
					results.add(finishDeadlock(pendingTs, 0, txMap, rawBuf.toString()));
					txMap = new LinkedHashMap<>();
					rawBuf.setLength(0);
				}
				curProc = null;
				section = null;
				appendLine(rawBuf, origLine);
				continue;
			}

			Matcher txm = TX_HEADER.matcher(trimmed);
			if (txm.matches())
			{
				flushSql(curProc, sqlBuf);
				int txNum = StringUtil.parseInt(txm.group(1), 1);
				if (txNum == 1 && !txMap.isEmpty())
				{
					results.add(finishDeadlock(pendingTs, 0, txMap, rawBuf.toString()));
					txMap = new LinkedHashMap<>();
					rawBuf.setLength(0);
				}
				curProc  = txMap.computeIfAbsent(txNum, k -> createProc(k));
				section  = "TX";
				lastLock = null;
				appendLine(rawBuf, origLine);
				continue;
			}

			Matcher holdM = HOLDS_HEADER.matcher(trimmed);
			if (holdM.matches())
			{
				flushSql(curProc, sqlBuf);
				int txNum = StringUtil.parseInt(holdM.group(1), 1);
				curProc  = txMap.computeIfAbsent(txNum, k -> createProc(k));
				section  = "HOLDS";
				lastLock = null;
				appendLine(rawBuf, origLine);
				continue;
			}

			Matcher waitM = WAITING_HEADER.matcher(trimmed);
			if (waitM.matches())
			{
				flushSql(curProc, sqlBuf);
				int txNum = StringUtil.parseInt(waitM.group(1), 1);
				curProc = txMap.computeIfAbsent(txNum, k -> createProc(k));
				if (waitM.group(2) != null)
					curProc.waitSec = StringUtil.parseLong(waitM.group(2), 0L);
				section  = "WAITS";
				lastLock = null;
				appendLine(rawBuf, origLine);
				continue;
			}

			Matcher rbm = ROLLBACK_LINE.matcher(trimmed);
			if (rbm.find() && !txMap.isEmpty())
			{
				flushSql(curProc, sqlBuf);
				appendLine(rawBuf, origLine);
				int victimTx = StringUtil.parseInt(rbm.group(1), 1);
				results.add(finishDeadlock(pendingTs, victimTx, txMap, rawBuf.toString()));
				txMap = new LinkedHashMap<>();
				rawBuf.setLength(0);
				curProc  = null;
				section  = null;
				lastLock = null;
				continue;
			}

			if (curProc == null)
				continue;

			appendLine(rawBuf, origLine);

			if ("TX".equals(section))
			{
				Matcher am = TX_ACTIVE_LINE.matcher(trimmed);
				if (am.matches())
				{
					curProc.trxId        = am.group(1);
					curProc.activeSec    = StringUtil.parseLong(am.group(2), 0L);
					curProc.trxOperation = trimOrNull(am.group(3));
					continue;
				}
				if (trimmed.startsWith("mysql tables in use") || trimmed.startsWith(" Trx read view"))
					continue;

				Matcher lwm = LOCK_WAIT_SUMMARY.matcher(trimmed);
				if (lwm.find())
				{
					curProc.lockStructs = StringUtil.parseInt(lwm.group(1), 0);
					if (lwm.group(2) != null) curProc.rowLocks    = StringUtil.parseInt(lwm.group(2), 0);
					if (lwm.group(3) != null) curProc.undoEntries = StringUtil.parseInt(lwm.group(3), 0);
					continue;
				}

				Matcher thm = THREAD_LINE.matcher(trimmed);
				if (thm.matches())
				{
					curProc.threadId = StringUtil.parseLong(thm.group(1), 0L);
					curProc.queryId  = StringUtil.parseLong(thm.group(2), 0L);
					parseHostUserState(curProc, thm.group(3));
					continue;
				}

				// SQL statement lines come after the MySQL thread id line
				if (curProc.threadId > 0 && !trimmed.isEmpty())
				{
					if (sqlBuf.length() > 0)
						sqlBuf.append("\n");
					sqlBuf.append(line);
				}
			}
			else if ("HOLDS".equals(section) || "WAITS".equals(section))
			{
				InnoDbLock lk = tryParseLockLine(trimmed);
				if (lk != null)
				{
					lastLock = lk;
					if ("HOLDS".equals(section))
						curProc.heldLocks.add(lk);
					else
						curProc.waitLock = lk;
					continue;
				}

				if (lastLock != null)
				{
					Matcher hnm = HEAP_NO_LINE.matcher(trimmed);
					if (hnm.find() && lastLock.heapNo == null)
						lastLock.heapNo = StringUtil.parseInt(hnm.group(1), 0);

					Matcher fzm = FIELD_ZERO_HEX.matcher(line);
					if (fzm.matches() && lastLock.decodedKeyHint == null)
						lastLock.decodedKeyHint = decodeFieldZero(StringUtil.parseInt(fzm.group(1), 0), fzm.group(2), fzm.group(3));
				}
			}
		}

		flushSql(curProc, sqlBuf);
		if (!txMap.isEmpty())
			results.add(finishDeadlock(pendingTs, 0, txMap, rawBuf.toString()));

		return results;
	}

	private static MySqlDeadlock finishDeadlock(Timestamp ts, int victimTxNum, Map<Integer, MyProcess> txMap, String raw)
	{
		MySqlDeadlock d = new MySqlDeadlock();
		d.eventTime       = ts;
		d.rolledBackTxNum = victimTxNum;
		d.rawText         = raw.trim();

		List<MyProcess> all = new ArrayList<>(txMap.values());
		MyProcess victim = null;
		for (MyProcess p : all)
		{
			if (p.txNum == victimTxNum)
			{
				p.victim = true;
				victim   = p;
				break;
			}
		}
		if (victim == null && !all.isEmpty())
		{
			victim = all.get(all.size() - 1);
			victim.victim = true;
			d.rolledBackTxNum = victim.txNum;
		}

		// Link blocker edges
		if (all.size() == 2)
		{
			MyProcess p0 = all.get(0);
			MyProcess p1 = all.get(1);
			p0.blockedByTxNum    = p1.txNum;
			p0.blockedByThreadId = p1.threadId;
			p1.blockedByTxNum    = p0.txNum;
			p1.blockedByThreadId = p0.threadId;
		}
		else if (all.size() > 2)
		{
			for (int i = 0; i < all.size(); i++)
			{
				MyProcess waiter = all.get(i);
				MyProcess holder = findMatchingHolder(waiter, all);
				if (holder == null)
					holder = all.get((i + 1) % all.size());
				waiter.blockedByTxNum    = holder.txNum;
				waiter.blockedByThreadId = holder.threadId;
			}
		}

		// Order: victim first, then remaining in txNum order
		if (victim != null)
			d.processes.add(victim);
		for (MyProcess p : all)
		{
			if (p != victim)
				d.processes.add(p);
		}

		return d;
	}

	private static MyProcess findMatchingHolder(MyProcess waiter, List<MyProcess> all)
	{
		if (waiter.waitLock == null)
			return null;
		for (MyProcess cand : all)
		{
			if (cand == waiter)
				continue;
			for (InnoDbLock hl : cand.heldLocks)
			{
				if (waiter.waitLock.spaceId != null && waiter.waitLock.spaceId.equals(hl.spaceId)
						&& waiter.waitLock.pageNo != null && waiter.waitLock.pageNo.equals(hl.pageNo))
					return cand;
				if (StringUtil.hasValue(waiter.waitLock.tableName) && waiter.waitLock.tableName.equalsIgnoreCase(hl.tableName))
					return cand;
			}
		}
		return null;
	}

	private static InnoDbLock tryParseLockLine(String trimmed)
	{
		Matcher rm = RECORD_LOCK_LINE.matcher(trimmed);
		if (rm.matches())
		{
			InnoDbLock lk = new InnoDbLock();
			lk.kind      = "RECORD";
			lk.spaceId   = StringUtil.parseLong(rm.group(1), 0L);
			lk.pageNo    = StringUtil.parseLong(rm.group(2), 0L);
			lk.indexName = stripBackticks(rm.group(3));
			parseSchemaTable(lk, rm.group(4));
			lk.lockMode  = normalizeLockMode(rm.group(5));
			lk.rawDesc   = trimmed;
			return lk;
		}

		Matcher tm = TABLE_LOCK_LINE.matcher(trimmed);
		if (tm.matches())
		{
			InnoDbLock lk = new InnoDbLock();
			lk.kind     = "TABLE";
			parseSchemaTable(lk, tm.group(1));
			lk.lockMode = normalizeLockMode(tm.group(2));
			lk.rawDesc  = trimmed;
			return lk;
		}
		return null;
	}

	private static void parseSchemaTable(InnoDbLock lk, String rawTable)
	{
		if (rawTable == null)
			return;
		String clean = rawTable.trim();
		int dot = clean.indexOf("`.`");
		if (dot > 0)
		{
			lk.schemaName = stripBackticks(clean.substring(0, dot + 1));
			lk.tableName  = stripBackticks(clean.substring(dot + 2));
			return;
		}
		int slash = clean.indexOf('/');
		if (slash > 0)
		{
			lk.schemaName = stripBackticks(clean.substring(0, slash));
			lk.tableName  = stripBackticks(clean.substring(slash + 1));
			return;
		}
		int plainDot = clean.indexOf('.');
		if (plainDot > 0)
		{
			lk.schemaName = stripBackticks(clean.substring(0, plainDot));
			lk.tableName  = stripBackticks(clean.substring(plainDot + 1));
			return;
		}
		lk.tableName = stripBackticks(clean);
	}

	private static String normalizeLockMode(String raw)
	{
		if (raw == null)
			return null;
		String s = raw.trim().replaceAll("\\s+waiting\\s*$", "").trim();
		s = s.replace("locks rec but not gap", "(rec)")
		     .replace("locks gap before rec", "(gap)")
		     .replace("insert intention", "insert-intent");
		return s.replaceAll("\\s+", " ");
	}

	private static void parseHostUserState(MyProcess p, String tail)
	{
		if (StringUtil.isNullOrBlank(tail))
			return;
		String[] tok = tail.trim().split("\\s+", 3);
		if (tok.length == 1)
		{
			p.userName = tok[0];
		}
		else if (tok.length == 2)
		{
			p.host     = tok[0];
			p.userName = tok[1];
		}
		else
		{
			p.host        = tok[0];
			p.userName    = tok[1];
			p.threadState = tok[2];
		}
	}

	private static String decodeFieldZero(int len, String hex, String asc)
	{
		try
		{
			if ((len == 4 || len == 8) && hex.length() == len * 2)
			{
				long v = Long.parseUnsignedLong(hex, 16);
				// InnoDB flips the sign bit (0x80...) on signed integer columns so memcmp sorts signed ints
				long mask = len == 4 ? 0x80000000L : 0x8000000000000000L;
				if ((v & mask) != 0)
				{
					long signedVal = v ^ mask;
					return "0x" + hex + " (signed int=" + signedVal + ")";
				}
			}
			if (asc != null && !asc.trim().isEmpty())
				return "'" + asc.trim() + "' (0x" + hex + ")";
		}
		catch (Exception ignore)
		{
		}
		return "0x" + hex;
	}

	//-------------------------------------------------------------------------
	// Summary Getters
	//-------------------------------------------------------------------------

	public MyProcess getVictim()
	{
		for (MyProcess p : processes)
		{
			if (p.victim)
				return p;
		}
		return processes.isEmpty() ? null : processes.get(0);
	}

	public String getVictimDbName()
	{
		MyProcess v = getVictim();
		if (v != null && StringUtil.hasValue(v.getDbName()))
			return v.getDbName();
		for (MyProcess p : processes)
		{
			if (StringUtil.hasValue(p.getDbName()))
				return p.getDbName();
		}
		return null;
	}

	public List<Long> getThreadIds()
	{
		List<Long> out = new ArrayList<>(processes.size());
		for (MyProcess p : processes)
			out.add(p.threadId);
		return out;
	}

	public String getOtherThreadIds()
	{
		Set<String> set = new LinkedHashSet<>();
		for (MyProcess p : processes)
		{
			if (!p.victim)
				set.add(String.valueOf(p.threadId));
		}
		return set.isEmpty() ? null : String.join(", ", set);
	}

	public String getOtherStatements()
	{
		List<String> list = new ArrayList<>();
		for (MyProcess p : processes)
		{
			if (!p.victim && StringUtil.hasValue(p.statement))
				list.add("-- thread " + p.threadId + " (trx " + nvl(p.trxId, "?") + ")\n" + p.statement);
		}
		return list.isEmpty() ? null : String.join("\n\n", list);
	}

	public String getObjects()
	{
		Set<String> objs = new TreeSet<>();
		for (MyProcess p : processes)
		{
			if (p.waitLock != null)
			{
				String q = p.waitLock.getQualifiedTable(false);
				if (!"?".equals(q))
					objs.add(q);
			}
			for (InnoDbLock hl : p.heldLocks)
			{
				String q = hl.getQualifiedTable(false);
				if (!"?".equals(q))
					objs.add(q);
			}
		}
		return objs.isEmpty() ? null : String.join(", ", objs);
	}

	public String getIndexes()
	{
		Set<String> idxs = new LinkedHashSet<>();
		for (MyProcess p : processes)
		{
			if (p.waitLock != null && StringUtil.hasValue(p.waitLock.indexName))
				idxs.add(p.waitLock.getQualifiedTable(true) + "." + p.waitLock.indexName);
		}
		return idxs.isEmpty() ? null : String.join(", ", idxs);
	}

	public String getLockModes()
	{
		Set<String> modes = new LinkedHashSet<>();
		for (MyProcess p : processes)
		{
			if (p.waitLock != null && StringUtil.hasValue(p.waitLock.lockMode))
				modes.add(p.waitLock.lockMode);
		}
		return modes.isEmpty() ? null : String.join(", ", modes);
	}

	public long getMaxActiveSec()
	{
		long max = 0L;
		for (MyProcess p : processes)
			max = Math.max(max, p.activeSec);
		return max;
	}

	public String getDeadlockId()
	{
		MyProcess v = getVictim();
		String ts = eventTime == null ? "no-time" : new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS").format(eventTime);
		return ts + "_thd" + (v == null ? 0 : v.threadId) + "_trx" + (v == null ? "?" : nvl(v.trxId, "0"));
	}

	public String describeHeldLocks(MyProcess self, boolean shortTable)
	{
		Set<String> held = new LinkedHashSet<>();
		for (InnoDbLock hl : self.heldLocks)
			held.add((StringUtil.hasValue(hl.lockMode) ? hl.lockMode + " on " : "") + hl.getDisplayTarget(shortTable));

		// On MySQL 5.7 / MariaDB, transaction (1) often omits HOLDS THE LOCK(S); infer from who waits on self!
		if (held.isEmpty())
		{
			for (MyProcess other : processes)
			{
				if (other != self && other.blockedByTxNum == self.txNum && other.waitLock != null)
					held.add("lock on " + other.waitLock.getDisplayTarget(shortTable));
			}
		}
		return held.isEmpty() ? "ACTIVE " + self.activeSec + "s" : "holds " + String.join(", ", held);
	}

	public String getShapeKey()
	{
		StringBuilder raw = new StringBuilder();
		raw.append("objs=").append(StringUtil.nullToValue(getObjects(), "")).append("|");
		raw.append("idxs=").append(StringUtil.nullToValue(getIndexes(), "")).append("|");

		List<String> modes = new ArrayList<>();
		for (MyProcess p : processes)
		{
			if (p.waitLock != null && StringUtil.hasValue(p.waitLock.lockMode))
				modes.add(p.waitLock.lockMode);
		}
		Collections.sort(modes);
		raw.append("modes=").append(String.join(",", modes)).append("|");

		List<String> sqls = new ArrayList<>();
		for (MyProcess p : processes)
		{
			if (StringUtil.hasValue(p.statement))
				sqls.add(normalizeSqlForShape(p.statement));
		}
		Collections.sort(sqls);
		raw.append("sql=").append(String.join(";", sqls));

		return sha1HexPrefix(raw.toString(), 16);
	}

	public String getWaitResourceSql(MyProcess p)
	{
		if (p == null || p.waitLock == null || StringUtil.isNullOrBlank(p.waitLock.tableName))
			return null;

		InnoDbLock lk = p.waitLock;
		String qTable = StringUtil.hasValue(lk.schemaName)
				? "`" + lk.schemaName + "`.`" + lk.tableName + "`"
				: "`" + lk.tableName + "`";

		StringBuilder sb = new StringBuilder();
		sb.append("-- Thread ").append(p.threadId).append(" (trx ").append(nvl(p.trxId, "?")).append(") waited for ")
		  .append(nvl(lk.lockMode, "lock")).append(" on ").append(lk.getDisplayTarget(false));
		if (StringUtil.hasValue(lk.decodedKeyHint))
			sb.append(" [field 0 key: ").append(lk.decodedKeyHint).append("]");
		sb.append("\nSHOW INDEX FROM ").append(qTable).append(";");
		if (StringUtil.hasValue(lk.schemaName))
		{
			sb.append("\nSELECT ENGINE_TRANSACTION_ID, THREAD_ID, INDEX_NAME, LOCK_TYPE, LOCK_MODE, LOCK_STATUS, LOCK_DATA")
			  .append("\nFROM performance_schema.data_locks")
			  .append("\nWHERE OBJECT_SCHEMA = '").append(lk.schemaName.replace("'", "''")).append("'")
			  .append(" AND OBJECT_NAME = '").append(lk.tableName.replace("'", "''")).append("';");
		}
		return sb.toString();
	}

	public String getWaitResourceSql()
	{
		Set<String> blocks = new LinkedHashSet<>();
		for (MyProcess p : processes)
		{
			String sql = getWaitResourceSql(p);
			if (StringUtil.hasValue(sql))
				blocks.add(sql);
		}
		return blocks.isEmpty() ? null : String.join("\n\n", blocks);
	}

	public String toLogText()
	{
		if (StringUtil.hasValue(rawText))
			return rawText;
		StringBuilder sb = new StringBuilder();
		if (eventTime != null)
			sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(eventTime)).append(" 0x0\n");
		for (MyProcess p : processes)
		{
			sb.append("*** (").append(p.txNum).append(") TRANSACTION:\n")
			  .append("TRANSACTION ").append(nvl(p.trxId, "0")).append(", ACTIVE ").append(p.activeSec).append(" sec\n")
			  .append("MySQL thread id ").append(p.threadId).append(", OS thread handle 0x0, query id ").append(p.queryId)
			  .append(" ").append(nvl(p.host, "localhost")).append(" ").append(nvl(p.userName, "user")).append("\n");
			if (StringUtil.hasValue(p.statement))
				sb.append(p.statement).append("\n");
			if (p.waitLock != null && StringUtil.hasValue(p.waitLock.rawDesc))
				sb.append("*** (").append(p.txNum).append(") WAITING FOR THIS LOCK TO BE GRANTED:\n").append(p.waitLock.rawDesc).append("\n");
		}
		sb.append("*** WE ROLL BACK TRANSACTION (").append(rolledBackTxNum > 0 ? rolledBackTxNum : 1).append(")\n");
		return sb.toString();
	}

	//-------------------------------------------------------------------------
	// Internal helpers
	//-------------------------------------------------------------------------

	private static MyProcess createProc(int txNum)
	{
		MyProcess p = new MyProcess();
		p.txNum = txNum;
		return p;
	}

	private static void flushSql(MyProcess p, StringBuilder buf)
	{
		if (p != null && buf.length() > 0)
		{
			String s = buf.toString().trim();
			if (!s.isEmpty())
				p.statement = s;
		}
		buf.setLength(0);
	}

	private static Timestamp parseMyTimestamp(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return null;
		String norm = s.trim().replace('T', ' ').replaceAll("(?:Z|[+-]\\d{2}:?\\d{2})$", "").trim();
		try
		{
			if (norm.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"))
				norm += ".000";
			else if (norm.length() > 23)
				norm = norm.substring(0, 23);
			LocalDateTime ldt = LocalDateTime.parse(norm, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
			return Timestamp.valueOf(ldt);
		}
		catch (Exception ex)
		{
			try { return Timestamp.valueOf(norm); }
			catch (Exception ignore) { return null; }
		}
	}

	private static String stripBackticks(String s)
	{
		if (s == null) return null;
		return s.replace("`", "").trim();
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

	private static String nvl(String s, String def) { return StringUtil.hasValue(s) ? s : def; }
	private static String trimOrNull(String s) { if (s == null) return null; String t = s.trim(); return t.isEmpty() ? null : t; }
}

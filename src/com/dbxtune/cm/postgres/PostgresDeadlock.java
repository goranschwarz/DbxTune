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
package com.dbxtune.cm.postgres;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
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
 * Parsed PostgreSQL deadlock report (SQLSTATE <code>40P01</code>, <code>deadlock detected</code>),
 * produced by PostgreSQL's <code>DeadLockReport()</code> in <code>src/backend/storage/lmgr/deadlock.c</code>.
 * <p>
 * Supports:
 * <ul>
 *   <li>Structured rows from {@link CmErrorLog} / {@link CmErrorLogJson} / PCS <code>CmErrorLog_abs</code>.</li>
 *   <li>Pasted text in the Deadlock Viewer: standard <code>stderr</code> / Cloud SQL / RDS multi-line logs,
 *       <code>jsonlog</code> lines, <code>csvlog</code> rows, <code>.log</code> exports from the Daily Summary Report,
 *       or bare <code>DETAIL:</code> text (including multi-deadlock pastes).</li>
 *   <li>Optional enrichment with <code>log_lock_waits</code> durations (<code>acquired</code> / <code>still waiting ... after X ms</code>)
 *       and numeric OID resolution (via {@link OidResolver}).</li>
 * </ul>
 */
public class PostgresDeadlock
{
	/** Default PostgreSQL <code>deadlock_timeout</code> (1000 ms) */
	public static final long DEFAULT_DEADLOCK_TIMEOUT_MS = 1000L;

	/** Callback to resolve numeric PostgreSQL database and relation OIDs into names */
	public interface OidResolver
	{
		String resolveDbName(long dbOid);
		/** Return "schema.relname" (or "db.schema.relname"), or null if unknown */
		String resolveRelationName(long dbOid, long relOid);
	}

	/** One backend process (lane) participating in a PostgreSQL deadlock */
	public static class PgProcess
	{
		public int     pid;
		public boolean victim;
		public String  userName;
		public String  dbName;
		public String  appName;
		public String  host;

		/** Lock mode requested by this process (ShareLock, ExclusiveLock, AccessExclusiveLock, ...) */
		public String  lockMode;
		/** Raw target description after "on " and before "; blocked by process " */
		public String  waitTarget;
		/** Normalized lock target category (transaction, tuple, relation, page, advisory, object, virtualxid, ...) */
		public String  targetType;

		public Long    dbOid;
		public Long    relOid;
		public Integer pageNum;
		public Integer tupleNum;
		public Long    classOid;
		public Long    objOid;
		public Integer objSubId;

		/** Exact object name resolved from OID (e.g. "mydb.public.orders" or "public.orders"), or null */
		public String  resolvedObject;
		/** Best-effort table name extracted from this process's SQL statement when lock target has no relation OID */
		public String  inferredTable;

		/** PID holding the conflicting lock that blocks this process */
		public int     blockedByPid;

		/** Wait duration in ms (> 0 when known from log_lock_waits or estimated from deadlock_timeout) */
		public long    waitTimeMs;
		/** True when waitTimeMs is estimated from deadlock_timeout rather than measured by log_lock_waits */
		public boolean waitTimeEstimated;

		/** PL/pgSQL function/procedure name from CONTEXT (only logged by Postgres for the victim) */
		public String  procName;
		public int     procLine;

		/** Per-process SQL from "Process <pid>: <sql>" in DETAIL (falls back to clientQuery) */
		public String  statement;
		/** Top-level client SQL from STATEMENT / query column (victim only, if distinct) */
		public String  clientQuery;

		public String getStatement()
		{
			if (StringUtil.hasValue(statement))
				return statement;
			return clientQuery;
		}

		public String getProcNameAndLine()
		{
			if (procName == null)
				return null;
			return procName + (procLine > 0 ? " (line " + procLine + ")" : "");
		}

		/**
		 * Concise description of the target this process is waiting for:
		 * resolved relation name if available, otherwise raw waitTarget (+ "~table" if inferred from SQL).
		 */
		public String getDisplayTarget(boolean shortTable)
		{
			if (StringUtil.hasValue(resolvedObject))
			{
				String obj = shortTable ? shortName(resolvedObject) : resolvedObject;
				if (tupleNum != null && pageNum != null)
					return "tuple (" + pageNum + "," + tupleNum + ") on " + obj;
				if (pageNum != null)
					return "page " + pageNum + " on " + obj;
				return obj;
			}
			String base = StringUtil.hasValue(waitTarget) ? waitTarget : "?";
			if (StringUtil.hasValue(inferredTable))
			{
				String tbl = shortTable ? shortName(inferredTable) : inferredTable;
				return base + " (~" + tbl + ")";
			}
			return base;
		}
	}

	//-------------------------------------------------------------------------
	// Fields
	//-------------------------------------------------------------------------
	public Timestamp        eventTime;
	public String           eventTimeNote;
	public long             deadlockTimeoutMs = DEFAULT_DEADLOCK_TIMEOUT_MS;
	public List<PgProcess>  processes         = new ArrayList<>();
	public String           rawDetail;
	public String           rawContext;
	public String           rawHint;
	public String           rawLogText;

	//-------------------------------------------------------------------------
	// Regexes for DeadLockReport(), DescribeLockTag(), log_lock_waits, CONTEXT, and SQL table inference
	//-------------------------------------------------------------------------
	private static final Pattern EDGE_PATTERN = Pattern.compile(
			"^Process\\s+(\\d+)\\s+waits\\s+for\\s+(\\S+)\\s+on\\s+(.+?);\\s+blocked\\s+by\\s+process\\s+(\\d+)\\.?\\s*$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern PROC_SQL_PATTERN = Pattern.compile(
			"^Process\\s+(\\d+):\\s*(.*)$",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern PLPGSQL_CONTEXT_PATTERN = Pattern.compile(
			"PL/pgSQL\\s+function\\s+([^\\r\\n]+?)\\s+line\\s+(\\d+)",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern LOCK_WAIT_LOG_PATTERN = Pattern.compile(
			"process\\s+(\\d+)\\s+(still\\s+waiting\\s+for|acquired|avoided\\s+deadlock\\s+for)\\s+(\\S+)\\s+on\\s+(.+?)\\s+after\\s+([0-9.]+)\\s*ms",
			Pattern.CASE_INSENSITIVE);

	// DescribeLockTag() formats in PostgreSQL src/backend/storage/lmgr/lmgr.c
	private static final Pattern TAG_TUPLE    = Pattern.compile("^tuple\\s+\\((\\d+),\\s*(\\d+)\\)\\s+of\\s+relation\\s+(\\d+)\\s+of\\s+database\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_PAGE     = Pattern.compile("^page\\s+(\\d+)\\s+of\\s+relation\\s+(\\d+)\\s+of\\s+database\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_EXTEND   = Pattern.compile("^extension\\s+of\\s+relation\\s+(\\d+)\\s+of\\s+database\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_RELATION = Pattern.compile("^relation\\s+(\\d+)\\s+of\\s+database\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_OBJECT   = Pattern.compile("^object\\s+(\\d+)\\s+of\\s+class\\s+(\\d+)\\s+of\\s+database\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_ADVISORY = Pattern.compile("^advisory\\s+lock\\s+\\[(\\d+),\\s*(\\d+),\\s*(\\d+),\\s*(\\d+)\\]", Pattern.CASE_INSENSITIVE);
	private static final Pattern TAG_DB_ONLY  = Pattern.compile("\\bof\\s+database\\s+(\\d+)", Pattern.CASE_INSENSITIVE);

	// Log line prefixes: either (timestamp and/or [pid] prefix + SEVERITY:) or bare leading SEVERITY:
	private static final Pattern LOG_LINE_SEVERITY_PATTERN = Pattern.compile(
			"^(?:(?:(\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:\\s*[A-Z]{2,5}|\\s*[+-]\\d{2}:?\\d{2}|Z)?)\\s+(?:[^\\[]*?\\[(\\d+)\\].*?\\s+|.*?\\s+)?)"
			+ "|(?:[^\\[]*?\\[(\\d+)\\].*?\\s+)"
			+ "|\\s*)"
			+ "(ERROR|LOG|DETAIL|HINT|CONTEXT|STATEMENT|QUERY|LOCATION|WARNING|FATAL):\\s*(.*)$");

	private static final Pattern USER_DB_KV_PATTERN  = Pattern.compile("(?:user=([^,\\s]+)|db=([^,\\s]+)|app=([^,\\s]+)|host=([^,\\s]+))");
	private static final Pattern USER_AT_DB_PATTERN  = Pattern.compile("\\b([a-zA-Z0-9_.-]+)@([a-zA-Z0-9_.-]+)\\b");
	private static final Pattern METADATA_LINE       = Pattern.compile("^#\\s*DbxTune-Metadata:\\s*(.+)$");

	// Best-effort DML / SELECT ... FOR UPDATE table extraction
	private static final Pattern SQL_UPDATE_TABLE = Pattern.compile("\\bUPDATE\\s+(?:ONLY\\s+)?([a-zA-Z0-9_.\"]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_DELETE_TABLE = Pattern.compile("\\bDELETE\\s+FROM\\s+(?:ONLY\\s+)?([a-zA-Z0-9_.\"]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_INSERT_TABLE = Pattern.compile("\\bINSERT\\s+INTO\\s+([a-zA-Z0-9_.\"]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_LOCK_TABLE   = Pattern.compile("\\bLOCK\\s+(?:TABLE\\s+)?(?:ONLY\\s+)?([a-zA-Z0-9_.\"]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_ALTER_TABLE  = Pattern.compile("\\bALTER\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?(?:ONLY\\s+)?([a-zA-Z0-9_.\"]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SQL_SELECT_FOR   = Pattern.compile("\\bFROM\\s+(?:ONLY\\s+)?([a-zA-Z0-9_.\"]+)\\b[\\s\\S]*?\\bFOR\\s+(?:NO\\s+KEY\\s+)?(?:UPDATE|SHARE|KEY\\s+SHARE)\\b", Pattern.CASE_INSENSITIVE);

	private static final Set<String> SQL_STOP_WORDS = new HashSet<>(Arrays.asList(
			"select", "set", "where", "values", "only", "lateral", "unnest", "generate_series", "dual"));

	//-------------------------------------------------------------------------
	// Parsing: structured row (CmErrorLog / CmErrorLog_abs)
	//-------------------------------------------------------------------------

	/**
	 * Parse a single <code>40P01</code> row from <code>CmErrorLog</code> / <code>CmErrorLog_abs</code>.
	 */
	public static PostgresDeadlock parseRow(
			Timestamp logTime,
			Integer victimPid,
			String userName,
			String dbName,
			String appName,
			String host,
			String message,
			String detail,
			String context,
			String hint,
			String query,
			long deadlockTimeoutMs)
	{
		if (StringUtil.isNullOrBlank(detail))
			throw new IllegalArgumentException("Deadlock DETAIL is empty (check that log_error_verbosity is at least 'default').");

		PostgresDeadlock d = new PostgresDeadlock();
		d.eventTime         = logTime;
		d.deadlockTimeoutMs = deadlockTimeoutMs > 0 ? deadlockTimeoutMs : DEFAULT_DEADLOCK_TIMEOUT_MS;
		d.rawDetail         = detail.trim();
		d.rawContext        = nullIfBlank(context);
		d.rawHint           = nullIfBlank(hint);

		Map<Integer, PgProcess> byPid = new LinkedHashMap<>();
		String[] lines = detail.split("\\r?\\n");
		PgProcess currentSqlProc = null;
		StringBuilder currentSqlBuf = new StringBuilder();

		for (String rawLine : lines)
		{
			String trimmed = rawLine.trim();
			if (trimmed.isEmpty() && currentSqlProc == null)
				continue;

			Matcher em = EDGE_PATTERN.matcher(trimmed);
			if (em.matches())
			{
				flushProcSql(currentSqlProc, currentSqlBuf);
				currentSqlProc = null;

				int    pid        = parseIntSafe(em.group(1));
				String lockMode   = em.group(2).trim();
				String waitTarget = em.group(3).trim();
				int    blockerPid = parseIntSafe(em.group(4));

				PgProcess p = byPid.computeIfAbsent(pid, k -> createProc(k));
				p.lockMode     = lockMode;
				p.waitTarget   = waitTarget;
				p.blockedByPid = blockerPid;
				parseLockTarget(p, waitTarget);

				// Ensure blocker process also exists as a lane even if its edge comes later
				byPid.computeIfAbsent(blockerPid, k -> createProc(k));
				continue;
			}

			Matcher pm = PROC_SQL_PATTERN.matcher(rawLine.stripLeading());
			if (pm.matches())
			{
				int pid = parseIntSafe(pm.group(1));
				if (byPid.containsKey(pid) || byPid.isEmpty())
				{
					flushProcSql(currentSqlProc, currentSqlBuf);
					currentSqlProc = byPid.computeIfAbsent(pid, k -> createProc(k));
					currentSqlBuf.append(pm.group(2));
					continue;
				}
			}

			if (currentSqlProc != null)
			{
				if (currentSqlBuf.length() > 0)
					currentSqlBuf.append("\n");
				currentSqlBuf.append(rawLine);
			}
		}
		flushProcSql(currentSqlProc, currentSqlBuf);

		if (byPid.isEmpty())
			throw new IllegalArgumentException("No 'Process <pid> waits for ...; blocked by process <pid>' lines found in DETAIL.");

		// Identify victim: explicit victimPid from the ERROR row, else first process in DeadLockReport() (MyProc)
		int resolvedVictimPid = (victimPid != null && victimPid > 0 && byPid.containsKey(victimPid))
				? victimPid
				: byPid.keySet().iterator().next();

		PgProcess victim = byPid.get(resolvedVictimPid);
		victim.victim      = true;
		victim.userName    = nullIfBlank(userName);
		victim.dbName      = nullIfBlank(dbName);
		victim.appName     = nullIfBlank(appName);
		victim.host        = nullIfBlank(host);
		victim.clientQuery = nullIfBlank(query);
		if (StringUtil.isNullOrBlank(victim.statement) && victim.clientQuery != null)
			victim.statement = victim.clientQuery;

		if (StringUtil.hasValue(context))
		{
			Matcher cm = PLPGSQL_CONTEXT_PATTERN.matcher(context);
			if (cm.find())
			{
				victim.procName = cm.group(1).trim();
				victim.procLine = parseIntSafe(cm.group(2));
			}
		}

		// Victim always waited at least deadlock_timeout before DeadLockReport() ran
		if (victim.waitTimeMs <= 0 && d.deadlockTimeoutMs > 0)
		{
			victim.waitTimeMs        = d.deadlockTimeoutMs;
			victim.waitTimeEstimated = true;
		}

		// Extract inferred table names from SQL statements where lock target had no relation OID
		for (PgProcess p : byPid.values())
		{
			p.inferredTable = extractTargetTableFromSql(p.getStatement());
			if (p.dbName == null && victim.dbName != null)
				p.dbName = victim.dbName; // processes in a deadlock on non-shared objects are in the same database
		}

		// Order processes: victim first, then remaining in cycle/appearance order
		d.processes.add(victim);
		for (PgProcess p : byPid.values())
		{
			if (!p.victim)
				d.processes.add(p);
		}

		return d;
	}

	private static PgProcess createProc(int pid)
	{
		PgProcess p = new PgProcess();
		p.pid = pid;
		return p;
	}

	private static void flushProcSql(PgProcess proc, StringBuilder buf)
	{
		if (proc != null && buf.length() > 0)
		{
			String s = buf.toString().trim();
			if (!s.isEmpty())
				proc.statement = s;
		}
		buf.setLength(0);
	}

	private static void parseLockTarget(PgProcess p, String target)
	{
		if (StringUtil.isNullOrBlank(target))
		{
			p.targetType = "unknown";
			return;
		}
		String t = target.trim();
		Matcher m;

		if ((m = TAG_TUPLE.matcher(t)).find())
		{
			p.targetType = "tuple";
			p.pageNum    = parseIntSafe(m.group(1));
			p.tupleNum   = parseIntSafe(m.group(2));
			p.relOid     = parseLongSafe(m.group(3));
			p.dbOid      = parseLongSafe(m.group(4));
			return;
		}
		if ((m = TAG_PAGE.matcher(t)).find())
		{
			p.targetType = "page";
			p.pageNum    = parseIntSafe(m.group(1));
			p.relOid     = parseLongSafe(m.group(2));
			p.dbOid      = parseLongSafe(m.group(3));
			return;
		}
		if ((m = TAG_EXTEND.matcher(t)).find())
		{
			p.targetType = "extension";
			p.relOid     = parseLongSafe(m.group(1));
			p.dbOid      = parseLongSafe(m.group(2));
			return;
		}
		if ((m = TAG_RELATION.matcher(t)).find())
		{
			p.targetType = "relation";
			p.relOid     = parseLongSafe(m.group(1));
			p.dbOid      = parseLongSafe(m.group(2));
			return;
		}
		if ((m = TAG_OBJECT.matcher(t)).find())
		{
			p.targetType = "object";
			p.objOid     = parseLongSafe(m.group(1));
			p.classOid   = parseLongSafe(m.group(2));
			p.dbOid      = parseLongSafe(m.group(3));
			return;
		}
		if ((m = TAG_ADVISORY.matcher(t)).find())
		{
			p.targetType = "advisory";
			p.dbOid      = parseLongSafe(m.group(1));
			p.classOid   = parseLongSafe(m.group(2));
			p.objOid     = parseLongSafe(m.group(3));
			p.objSubId   = parseIntSafe(m.group(4));
			return;
		}

		String lower = t.toLowerCase(Locale.ROOT);
		if      (lower.startsWith("transaction "))       p.targetType = "transaction";
		else if (lower.startsWith("virtualxid "))        p.targetType = "virtualxid";
		else if (lower.startsWith("speculative token ")) p.targetType = "speculative_token";
		else if (lower.startsWith("remote transaction "))p.targetType = "apply_transaction";
		else
		{
			int sp = lower.indexOf(' ');
			p.targetType = sp > 0 ? lower.substring(0, sp) : lower;
		}

		Matcher dm = TAG_DB_ONLY.matcher(t);
		if (dm.find())
			p.dbOid = parseLongSafe(dm.group(1));
	}

	//-------------------------------------------------------------------------
	// Parsing: free-form text (stderr, Cloud SQL, jsonlog, csvlog, bare DETAIL)
	//-------------------------------------------------------------------------

	private static class ParsedLockWait
	{
		Timestamp logTime;
		int       pid;
		boolean   acquired;
		double    waitMs;
	}

	/**
	 * Parse one or more PostgreSQL deadlocks from pasted text (<code>jsonlog</code>, <code>csvlog</code>,
	 * <code>stderr</code> / Cloud SQL logs, DSR <code>.log</code> exports, or bare <code>DETAIL:</code> lines).
	 */
	public static List<PostgresDeadlock> parseText(String text, Timestamp fallbackEventTime)
	throws Exception
	{
		if (StringUtil.isNullOrBlank(text))
			throw new IllegalArgumentException("Empty deadlock text.");

		String trimmed = text.trim();

		// 1. JSON log lines (jsonlog)
		if (trimmed.startsWith("{"))
		{
			List<PostgresDeadlock> fromJson = tryParseJsonLines(trimmed, fallbackEventTime);
			if (!fromJson.isEmpty())
				return fromJson;
		}

		// 2. CSV log rows (csvlog) - check if text contains quoted CSV rows with ,"ERROR","40P01",
		if (trimmed.contains("\"40P01\"") || trimmed.contains(",40P01,"))
		{
			List<PostgresDeadlock> fromCsv = tryParseCsvRecords(trimmed, fallbackEventTime);
			if (!fromCsv.isEmpty())
				return fromCsv;
		}

		// 3. Standard multi-line stderr / Cloud SQL / DSR .log / bare DETAIL
		return parsePlainLogBlocks(trimmed, fallbackEventTime);
	}

	private static List<PostgresDeadlock> tryParseJsonLines(String text, Timestamp fallbackEventTime)
	{
		List<PostgresDeadlock> out = new ArrayList<>();
		List<ParsedLockWait> lockWaits = new ArrayList<>();
		ObjectMapper om = new ObjectMapper();

		for (String line : text.split("\\r?\\n"))
		{
			String ln = line.trim();
			if (!ln.startsWith("{"))
				continue;
			try
			{
				JsonNode n = om.readTree(ln);
				String sev   = jsonStr(n, "error_severity");
				String state = jsonStr(n, "state_code");
				if (state == null)
					state = jsonStr(n, "sql_state_code");
				String msg    = jsonStr(n, "message");
				String detail = jsonStr(n, "detail");
				Timestamp ts  = parseFlexibleTimestamp(jsonStr(n, "timestamp"));
				if (ts == null)
					ts = parseFlexibleTimestamp(jsonStr(n, "log_time"));

				if ("LOG".equalsIgnoreCase(sev) && msg != null)
				{
					Matcher lm = LOCK_WAIT_LOG_PATTERN.matcher(msg);
					if (lm.find())
					{
						ParsedLockWait lw = new ParsedLockWait();
						lw.logTime  = ts;
						lw.pid      = parseIntSafe(lm.group(1));
						lw.acquired = lm.group(2).toLowerCase(Locale.ROOT).startsWith("acquired");
						lw.waitMs   = parseDoubleSafe(lm.group(5));
						lockWaits.add(lw);
					}
				}
				else if ("40P01".equalsIgnoreCase(state) || (msg != null && msg.toLowerCase(Locale.ROOT).contains("deadlock detected") && detail != null))
				{
					Integer pid = n.hasNonNull("pid") ? n.get("pid").asInt()
					            : n.hasNonNull("process_id") ? n.get("process_id").asInt() : null;
					String user = firstNonBlank(jsonStr(n, "user"), jsonStr(n, "user_name"));
					String db   = firstNonBlank(jsonStr(n, "dbname"), jsonStr(n, "database_name"));
					String app  = jsonStr(n, "application_name");
					String host = firstNonBlank(jsonStr(n, "connection_from"), jsonStr(n, "remote_host"));
					String ctx  = jsonStr(n, "context");
					String hint = jsonStr(n, "hint");
					String stmt = firstNonBlank(jsonStr(n, "statement"), jsonStr(n, "query"));

					PostgresDeadlock d = parseRow(ts != null ? ts : fallbackEventTime, pid, user, db, app, host, msg, detail, ctx, hint, stmt, DEFAULT_DEADLOCK_TIMEOUT_MS);
					d.rawLogText = ln;
					out.add(d);
				}
			}
			catch (Exception ignore)
			{
				// Not valid JSON line; fall through
			}
		}

		attachLockWaits(out, lockWaits);
		return out;
	}

	private static List<PostgresDeadlock> tryParseCsvRecords(String text, Timestamp fallbackEventTime)
	{
		List<PostgresDeadlock> out = new ArrayList<>();
		List<ParsedLockWait> lockWaits = new ArrayList<>();
		List<List<String>> records = parseCsv(text);

		for (List<String> rec : records)
		{
			// Postgres csvlog has at least 22 columns:
			// 0:log_time, 1:user_name, 2:database_name, 3:process_id, 4:connection_from, ...,
			// 11:error_severity, 12:sql_state_code, 13:message, 14:detail, 15:hint, ..., 18:context, 19:query, ..., 22:application_name
			if (rec.size() < 15)
				continue;

			// Note: CmErrorLog export has sql_state_code_desc inserted at index 13! Detect by checking index 12 vs 11
			int offset = 0;
			String sev   = rec.get(11);
			String state = rec.get(12);
			if (rec.size() >= 27 && ("40P01".equals(state) || "LOG".equals(sev)) && rec.size() == 28)
				offset = 1; // CmErrorLog row with sql_state_code_desc at 13

			String msg    = rec.get(13 + offset);
			String detail = rec.get(14 + offset);
			Timestamp ts  = parseFlexibleTimestamp(rec.get(0));

			if ("LOG".equalsIgnoreCase(sev) && msg != null)
			{
				Matcher lm = LOCK_WAIT_LOG_PATTERN.matcher(msg);
				if (lm.find())
				{
					ParsedLockWait lw = new ParsedLockWait();
					lw.logTime  = ts;
					lw.pid      = parseIntSafe(lm.group(1));
					lw.acquired = lm.group(2).toLowerCase(Locale.ROOT).startsWith("acquired");
					lw.waitMs   = parseDoubleSafe(lm.group(5));
					lockWaits.add(lw);
				}
			}
			else if ("40P01".equalsIgnoreCase(state) && StringUtil.hasValue(detail))
			{
				Integer pid = parseIntSafe(rec.get(3));
				String user = rec.get(1);
				String db   = rec.get(2);
				String host = rec.get(4);
				String hint = rec.size() > 15 + offset ? rec.get(15 + offset) : null;
				String ctx  = rec.size() > 18 + offset ? rec.get(18 + offset) : null;
				String qry  = rec.size() > 19 + offset ? rec.get(19 + offset) : null;
				String app  = rec.size() > 22 + offset ? rec.get(22 + offset) : null;

				try
				{
					PostgresDeadlock d = parseRow(ts != null ? ts : fallbackEventTime, pid, user, db, app, host, msg, detail, ctx, hint, qry, DEFAULT_DEADLOCK_TIMEOUT_MS);
					out.add(d);
				}
				catch (Exception ignore) {}
			}
		}

		attachLockWaits(out, lockWaits);
		return out;
	}

	private static List<PostgresDeadlock> parsePlainLogBlocks(String text, Timestamp fallbackEventTime)
	{
		List<PostgresDeadlock> out = new ArrayList<>();
		List<ParsedLockWait> lockWaits = new ArrayList<>();
		Map<String, String> oidMetadata = new HashMap<>();
		long metadataTimeoutMs = DEFAULT_DEADLOCK_TIMEOUT_MS;

		String[] lines = text.split("\\r?\\n");

		// State for current ERROR: deadlock detected entry
		boolean   inDeadlock     = false;
		Timestamp curTime        = null;
		Integer   curPid         = null;
		String    curUser        = null;
		String    curDb          = null;
		String    curApp         = null;
		String    curHost        = null;
		String    curSection     = null;
		StringBuilder detailBuf  = new StringBuilder();
		StringBuilder hintBuf    = new StringBuilder();
		StringBuilder contextBuf = new StringBuilder();
		StringBuilder stmtBuf    = new StringBuilder();

		for (String line : lines)
		{
			Matcher mm = METADATA_LINE.matcher(line.trim());
			if (mm.matches())
			{
				for (String part : mm.group(1).split(";"))
				{
					String kv = part.trim();
					int eq = kv.indexOf('=');
					if (eq <= 0)
						continue;
					String k = kv.substring(0, eq).trim();
					String v = kv.substring(eq + 1).trim();
					if ("deadlock_timeout_ms".equals(k))
						metadataTimeoutMs = parseLongSafe(v, DEFAULT_DEADLOCK_TIMEOUT_MS);
					else if (k.startsWith("oid."))
						oidMetadata.put(k.substring(4), v);
				}
				continue;
			}

			Matcher sm = LOG_LINE_SEVERITY_PATTERN.matcher(line);
			if (sm.matches())
			{
				String tsStr   = sm.group(1);
				String pidStr  = sm.group(2) != null ? sm.group(2) : sm.group(3);
				String sev     = sm.group(4).toUpperCase(Locale.ROOT);
				String content = sm.group(5);

				if ("LOG".equals(sev))
				{
					Matcher lm = LOCK_WAIT_LOG_PATTERN.matcher(content);
					if (lm.find())
					{
						ParsedLockWait lw = new ParsedLockWait();
						lw.logTime  = parseFlexibleTimestamp(tsStr);
						lw.pid      = parseIntSafe(lm.group(1));
						lw.acquired = lm.group(2).toLowerCase(Locale.ROOT).startsWith("acquired");
						lw.waitMs   = parseDoubleSafe(lm.group(5));
						lockWaits.add(lw);
					}
					if (inDeadlock)
					{
						finishPlainDeadlock(out, curTime, fallbackEventTime, curPid, curUser, curDb, curApp, curHost, detailBuf, contextBuf, hintBuf, stmtBuf, metadataTimeoutMs);
						inDeadlock = false;
						curSection = null;
					}
					continue;
				}

				if ("ERROR".equals(sev) || "FATAL".equals(sev) || "WARNING".equals(sev))
				{
					if (inDeadlock)
					{
						finishPlainDeadlock(out, curTime, fallbackEventTime, curPid, curUser, curDb, curApp, curHost, detailBuf, contextBuf, hintBuf, stmtBuf, metadataTimeoutMs);
						inDeadlock = false;
						curSection = null;
					}
					if ("ERROR".equals(sev) && content.toLowerCase(Locale.ROOT).contains("deadlock detected"))
					{
						inDeadlock = true;
						curSection = "MESSAGE";
						curTime    = parseFlexibleTimestamp(tsStr);
						curPid     = pidStr != null ? parseIntSafe(pidStr) : null;
						curUser    = null;
						curDb      = null;
						curApp     = null;
						curHost    = null;

						int errPos = line.indexOf(sev + ":");
						String prefix = errPos > 0 ? line.substring(0, errPos) : "";
						Matcher kv = USER_DB_KV_PATTERN.matcher(prefix);
						while (kv.find())
						{
							if (kv.group(1) != null) curUser = kv.group(1);
							if (kv.group(2) != null) curDb   = kv.group(2);
							if (kv.group(3) != null) curApp  = kv.group(3);
							if (kv.group(4) != null) curHost = kv.group(4);
						}
						if (curUser == null && curDb == null)
						{
							Matcher uad = USER_AT_DB_PATTERN.matcher(prefix);
							if (uad.find())
							{
								curUser = uad.group(1);
								curDb   = uad.group(2);
							}
						}
					}
					continue;
				}

				// Continuation severities: DETAIL, HINT, CONTEXT, STATEMENT, LOCATION
				if ("DETAIL".equals(sev))
				{
					if (!inDeadlock && EDGE_PATTERN.matcher(content.trim()).matches())
					{
						inDeadlock = true;
						curTime    = parseFlexibleTimestamp(tsStr);
						curPid     = pidStr != null ? parseIntSafe(pidStr) : null;
					}
					if (inDeadlock)
					{
						curSection = "DETAIL";
						appendLine(detailBuf, content);
					}
					continue;
				}
				if (inDeadlock)
				{
					if ("HINT".equals(sev))           { curSection = "HINT";      appendLine(hintBuf,    content); continue; }
					if ("CONTEXT".equals(sev))        { curSection = "CONTEXT";   appendLine(contextBuf, content); continue; }
					if ("STATEMENT".equals(sev))      { curSection = "STATEMENT"; appendLine(stmtBuf,    content); continue; }
					if ("LOCATION".equals(sev))       { curSection = "LOCATION";  continue; }
				}
			}

			// Bare DETAIL paste (no "ERROR: deadlock detected" or "DETAIL:" prefix)
			if (!inDeadlock && EDGE_PATTERN.matcher(line.trim()).matches())
			{
				inDeadlock = true;
				curSection = "DETAIL";
				appendLine(detailBuf, line.trim());
				continue;
			}

			if (inDeadlock && curSection != null)
			{
				// Check if a second bare DETAIL block started right after Process <pid>: <sql> lines
				if ("DETAIL".equals(curSection)
						&& detailBuf.indexOf(": ") > 0
						&& EDGE_PATTERN.matcher(line.trim()).matches()
						&& hasSeenProcSqlLine(detailBuf))
				{
					finishPlainDeadlock(out, curTime, fallbackEventTime, curPid, curUser, curDb, curApp, curHost, detailBuf, contextBuf, hintBuf, stmtBuf, metadataTimeoutMs);
					curTime = null; curPid = null; curUser = null; curDb = null; curApp = null; curHost = null;
					curSection = "DETAIL";
					appendLine(detailBuf, line.trim());
					continue;
				}

				String stripped = line.startsWith("\t") ? line.substring(1) : line;
				if      ("DETAIL".equals(curSection))    appendLine(detailBuf,  stripped);
				else if ("HINT".equals(curSection))      appendLine(hintBuf,    stripped);
				else if ("CONTEXT".equals(curSection))   appendLine(contextBuf, stripped);
				else if ("STATEMENT".equals(curSection)) appendLine(stmtBuf,    stripped);
			}
		}

		if (inDeadlock)
			finishPlainDeadlock(out, curTime, fallbackEventTime, curPid, curUser, curDb, curApp, curHost, detailBuf, contextBuf, hintBuf, stmtBuf, metadataTimeoutMs);

		if (out.isEmpty())
			throw new IllegalArgumentException("No PostgreSQL deadlock found. Paste a 'deadlock detected' (40P01) server log block (including DETAIL: Process ... waits for ...), a jsonlog line, or a csvlog row.");

		attachLockWaits(out, lockWaits);

		if (!oidMetadata.isEmpty())
		{
			OidResolver metaResolver = new OidResolver()
			{
				@Override
				public String resolveDbName(long dbOid)
				{
					return oidMetadata.get(dbOid + ".0");
				}

				@Override
				public String resolveRelationName(long dbOid, long relOid)
				{
					String v = oidMetadata.get(dbOid + "." + relOid);
					return v != null ? v : oidMetadata.get("0." + relOid);
				}
			};
			for (PostgresDeadlock d : out)
				d.resolveObjects(metaResolver);
		}

		return out;
	}

	private static boolean hasSeenProcSqlLine(StringBuilder detailBuf)
	{
		for (String ln : detailBuf.toString().split("\\r?\\n"))
		{
			String s = ln.trim();
			if (!EDGE_PATTERN.matcher(s).matches() && PROC_SQL_PATTERN.matcher(s).matches())
				return true;
		}
		return false;
	}

	private static void finishPlainDeadlock(
			List<PostgresDeadlock> out,
			Timestamp curTime,
			Timestamp fallbackEventTime,
			Integer curPid,
			String curUser,
			String curDb,
			String curApp,
			String curHost,
			StringBuilder detailBuf,
			StringBuilder contextBuf,
			StringBuilder hintBuf,
			StringBuilder stmtBuf,
			long timeoutMs)
	{
		if (detailBuf.length() > 0)
		{
			try
			{
				PostgresDeadlock d = parseRow(
						curTime != null ? curTime : fallbackEventTime,
						curPid, curUser, curDb, curApp, curHost,
						"deadlock detected",
						detailBuf.toString(),
						contextBuf.toString(),
						hintBuf.toString(),
						stmtBuf.toString(),
						timeoutMs);
				out.add(d);
			}
			catch (Exception ignore) {}
		}
		detailBuf.setLength(0);
		contextBuf.setLength(0);
		hintBuf.setLength(0);
		stmtBuf.setLength(0);
	}

	private static void attachLockWaits(List<PostgresDeadlock> deadlocks, List<ParsedLockWait> lockWaits)
	{
		if (deadlocks.isEmpty() || lockWaits.isEmpty())
			return;

		for (PostgresDeadlock d : deadlocks)
		{
			for (ParsedLockWait lw : lockWaits)
			{
				if (d.eventTime != null && lw.logTime != null)
				{
					long diffMs = Math.abs(lw.logTime.getTime() - d.eventTime.getTime());
					if (diffMs > 60_000L)
						continue;
				}
				d.applyMeasuredLockWait(lw.pid, lw.waitMs, lw.acquired);
			}
		}
	}

	/**
	 * Attach a measured lock wait duration (from <code>log_lock_waits = on</code>) to a participating PID.
	 */
	public void applyMeasuredLockWait(int pid, double waitMs, boolean acquired)
	{
		long ms = Math.max(1L, Math.round(waitMs));
		for (PgProcess p : processes)
		{
			if (p.pid == pid)
			{
				if (p.waitTimeEstimated || acquired || ms > p.waitTimeMs)
				{
					p.waitTimeMs        = ms;
					p.waitTimeEstimated = false;
				}
			}
		}
	}

	/**
	 * Resolve numeric <code>dbOid</code> and <code>relOid</code> values using a catalog/PCS {@link OidResolver}.
	 */
	public void resolveObjects(OidResolver resolver)
	{
		if (resolver == null)
			return;

		for (PgProcess p : processes)
		{
			if (p.dbOid != null && p.dbOid > 0 && StringUtil.isNullOrBlank(p.dbName))
			{
				String db = resolver.resolveDbName(p.dbOid);
				if (StringUtil.hasValue(db))
					p.dbName = db;
			}
			if (p.relOid != null && p.relOid > 0 && StringUtil.isNullOrBlank(p.resolvedObject))
			{
				long dbId = p.dbOid != null ? p.dbOid : 0L;
				String rel = resolver.resolveRelationName(dbId, p.relOid);
				if (StringUtil.hasValue(rel))
				{
					if (StringUtil.hasValue(p.dbName) && rel.split("\\.").length == 2)
						p.resolvedObject = p.dbName + "." + rel;
					else
						p.resolvedObject = rel;
				}
			}
		}

		// Propagate resolved dbName to sibling processes in the same deadlock if missing
		String commonDb = getVictimDbName();
		if (StringUtil.hasValue(commonDb))
		{
			for (PgProcess p : processes)
				if (p.dbName == null)
					p.dbName = commonDb;
		}
	}

	//-------------------------------------------------------------------------
	// Accessors & Summary Helpers (matching SqlServer CmDeadlocks.Deadlock)
	//-------------------------------------------------------------------------

	public PgProcess getVictim()
	{
		for (PgProcess p : processes)
			if (p.victim)
				return p;
		return processes.isEmpty() ? null : processes.get(0);
	}

	public PgProcess getProcess(int pid)
	{
		for (PgProcess p : processes)
			if (p.pid == pid)
				return p;
		return null;
	}

	public String getVictimDbName()
	{
		PgProcess v = getVictim();
		if (v != null && StringUtil.hasValue(v.dbName))
			return v.dbName;
		for (PgProcess p : processes)
			if (StringUtil.hasValue(p.dbName))
				return p.dbName;
		return null;
	}

	/** Distinct PIDs, victim first */
	public List<Integer> getPids()
	{
		Set<Integer> set = new LinkedHashSet<>();
		PgProcess v = getVictim();
		if (v != null)
			set.add(v.pid);
		for (PgProcess p : processes)
			set.add(p.pid);
		return new ArrayList<>(set);
	}

	public String getOtherPids()
	{
		List<Integer> pids = getPids();
		PgProcess v = getVictim();
		if (v != null)
			pids.remove(Integer.valueOf(v.pid));
		return join(pids, ", ");
	}

	public String getOtherStatements()
	{
		StringBuilder sb = new StringBuilder();
		for (PgProcess p : processes)
		{
			if (p.victim || !StringUtil.hasValue(p.getStatement()))
				continue;
			sb.append(sb.length() == 0 ? "" : "\n\n").append("-- pid ").append(p.pid).append("\n").append(p.getStatement());
		}
		return sb.length() == 0 ? null : sb.toString();
	}

	/**
	 * What locks this process holds in the cycle: derived from every other process <code>W</code>
	 * that reports <code>blocked by process &lt;p.pid&gt;</code>.
	 */
	public List<PgProcess> getWaitersBlockedBy(int holderPid)
	{
		List<PgProcess> list = new ArrayList<>();
		for (PgProcess w : processes)
			if (w.blockedByPid == holderPid && w.pid != holderPid)
				list.add(w);
		return list;
	}

	/**
	 * Describe the locks held by <code>holderPid</code> (based on the waiters it blocks in the cycle).
	 */
	public String describeHeldLocks(int holderPid, boolean shortTable)
	{
		List<PgProcess> waiters = getWaitersBlockedBy(holderPid);
		if (waiters.isEmpty())
			return "running";

		Set<String> parts = new LinkedHashSet<>();
		for (PgProcess w : waiters)
		{
			parts.add(w.getDisplayTarget(shortTable));
		}
		return "holds " + join(parts, ", ");
	}

	/**
	 * Sorted distinct objects / inferred tables involved in the deadlock, e.g.
	 * <code>mydb.public.customers &lt;-&gt; mydb.public.orders</code> or <code>~customers &lt;-&gt; ~orders</code>.
	 */
	public String getObjects()
	{
		Set<String> set = new TreeSet<>();
		for (PgProcess p : processes)
		{
			if (StringUtil.hasValue(p.resolvedObject))
				set.add(p.resolvedObject);
			else if (StringUtil.hasValue(p.inferredTable))
				set.add("~" + p.inferredTable);
			else if (p.relOid != null)
				set.add("relation " + p.relOid);
		}
		if (set.isEmpty())
			return getLockTargetTypes();
		return join(set, " <-> ");
	}

	public String getLockModes()
	{
		Set<String> set = new TreeSet<>();
		for (PgProcess p : processes)
			if (StringUtil.hasValue(p.lockMode))
				set.add(p.lockMode);
		return set.isEmpty() ? null : join(set, ", ");
	}

	public String getLockTargetTypes()
	{
		Set<String> set = new TreeSet<>();
		for (PgProcess p : processes)
			if (StringUtil.hasValue(p.targetType))
				set.add(p.targetType);
		return set.isEmpty() ? null : join(set, ", ");
	}

	public long getMaxWaitTimeMs()
	{
		long max = 0;
		for (PgProcess p : processes)
			max = Math.max(max, p.waitTimeMs);
		return max;
	}

	public boolean hasMeasuredWaitTimes()
	{
		for (PgProcess p : processes)
			if (p.waitTimeMs > 0 && !p.waitTimeEstimated)
				return true;
		return false;
	}

	public String getDeadlockId()
	{
		PgProcess v = getVictim();
		return String.valueOf(eventTime) + "/" + (v == null ? "-" : v.pid);
	}

	/**
	 * Deadlocks involving the same objects/tables and normalized SQL statements get the same 16-char hex key.
	 */
	public String getShapeKey()
	{
		Set<String> who = new TreeSet<>();
		for (PgProcess p : processes)
		{
			if (StringUtil.hasValue(p.procName))
				who.add(p.procName);
			else if (StringUtil.hasValue(p.getStatement()))
				who.add(normalizeSql(p.getStatement()));
		}
		String key = getObjects() + "|" + getLockModes() + "|" + join(who, "|");
		try
		{
			byte[] md5 = MessageDigest.getInstance("MD5").digest(key.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < 8; i++)
				sb.append(String.format("%02x", md5[i]));
			return sb.toString();
		}
		catch (Exception ex)
		{
			return Integer.toHexString(key.hashCode());
		}
	}

	/**
	 * Executable PostgreSQL SQL to inspect what a process waited for (<code>regclass</code> / <code>ctid</code>),
	 * or null when the lock target is a transient transaction/virtualxid without an object OID.
	 */
	public String getWaitResourceSql(PgProcess p)
	{
		if (p == null)
			return null;

		if (p.relOid != null && p.relOid > 0)
		{
			String head = "-- pid " + p.pid + " waited for: " + p.waitTarget
					+ (StringUtil.hasValue(p.resolvedObject) ? "   (" + p.resolvedObject + ")" : "") + "\n"
					+ "-- NOTE: this is how it looks NOW; rows may have been updated or vacuumed since the deadlock.\n";

			String tableRef = null;
			if (StringUtil.hasValue(p.resolvedObject))
			{
				String[] parts = p.resolvedObject.split("\\.");
				tableRef = parts.length == 3
						? quoteIdent(parts[1]) + "." + quoteIdent(parts[2])
						: quoteQualified(p.resolvedObject);
			}

			StringBuilder sb = new StringBuilder(head);
			if (tableRef == null)
			{
				if (p.dbOid != null && p.dbOid > 0)
					sb.append("-- Connect to the database with OID ").append(p.dbOid)
					  .append(": SELECT datname FROM pg_database WHERE oid = ").append(p.dbOid).append(";\n");
				sb.append("SELECT ").append(p.relOid).append("::regclass AS relation_name;");
				if (p.tupleNum != null && p.pageNum != null)
					sb.append("\n-- Then inspect the tuple:\n-- SELECT ctid, xmin, xmax, * FROM <relation_name> WHERE ctid = '(")
					  .append(p.pageNum).append(",").append(p.tupleNum).append(")';");
				return sb.toString();
			}

			if (p.tupleNum != null && p.pageNum != null)
			{
				sb.append("SELECT ctid, xmin, xmax, * FROM ").append(tableRef)
				  .append(" WHERE ctid = '(").append(p.pageNum).append(",").append(p.tupleNum).append(")';");
				return sb.toString();
			}

			sb.append("SELECT ").append(p.relOid).append("::regclass AS relation_name;");
			return sb.toString();
		}

		if (p.objOid != null && p.classOid != null && "object".equals(p.targetType))
		{
			return "-- pid " + p.pid + " waited for: " + p.waitTarget + "\n"
					+ "SELECT pg_describe_object(" + p.classOid + ", " + p.objOid + ", " + (p.objSubId != null ? p.objSubId : 0) + ") AS object_description;";
		}

		return null;
	}

	public String getWaitResourceSql()
	{
		Set<String> set = new LinkedHashSet<>();
		for (PgProcess p : processes)
		{
			String sql = getWaitResourceSql(p);
			if (sql != null)
				set.add(sql);
		}
		return set.isEmpty() ? null : join(set, "\n\n");
	}

	/**
	 * Reconstruct a canonical PostgreSQL log snippet (including any measured <code>log_lock_waits</code> durations
	 * and resolved OIDs) suitable for saving as a <code>.log</code> file or posting to <code>/deadlock/postgres</code>.
	 */
	public String toLogText()
	{
		SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
		String ts = eventTime != null ? sdf.format(eventTime) + " " : "";
		PgProcess v = getVictim();
		String pidPart = v != null ? "[" + v.pid + "] " : "";
		StringBuilder kv = new StringBuilder();
		if (v != null)
		{
			if (StringUtil.hasValue(v.userName)) kv.append("user=").append(v.userName).append(",");
			if (StringUtil.hasValue(v.dbName))   kv.append("db=").append(v.dbName).append(",");
			if (StringUtil.hasValue(v.appName))  kv.append("app=").append(v.appName).append(",");
			if (StringUtil.hasValue(v.host))     kv.append("host=").append(v.host).append(",");
		}
		String kvPart = kv.length() > 0 ? kv.substring(0, kv.length() - 1) + " " : "";
		String prefix = ts + pidPart + kvPart;

		StringBuilder sb = new StringBuilder();
		sb.append(prefix).append("ERROR:  deadlock detected\n");
		if (StringUtil.hasValue(rawDetail))
			sb.append(prefix).append("DETAIL:  ").append(rawDetail.replace("\n", "\n\t")).append("\n");
		if (StringUtil.hasValue(rawHint))
			sb.append(prefix).append("HINT:  ").append(rawHint).append("\n");
		if (StringUtil.hasValue(rawContext))
			sb.append(prefix).append("CONTEXT:  ").append(rawContext.replace("\n", "\n\t")).append("\n");
		if (v != null && StringUtil.hasValue(v.getStatement()))
			sb.append(prefix).append("STATEMENT:  ").append(v.getStatement().replace("\n", "\n\t")).append("\n");

		// Include measured log_lock_waits lines so re-opening in the Deadlock Viewer keeps exact wait durations
		for (PgProcess p : processes)
		{
			if (p.waitTimeMs > 0 && !p.waitTimeEstimated)
			{
				sb.append(ts).append("[").append(p.pid).append("] LOG:  process ").append(p.pid)
				  .append(" acquired ").append(StringUtil.nullToValue(p.lockMode, "Lock"))
				  .append(" on ").append(StringUtil.nullToValue(p.waitTarget, "target"))
				  .append(" after ").append(p.waitTimeMs).append(".000 ms\n");
			}
		}

		// Preserve resolved OIDs and deadlock_timeout in a comment line
		List<String> meta = new ArrayList<>();
		meta.add("deadlock_timeout_ms=" + deadlockTimeoutMs);
		for (PgProcess p : processes)
		{
			if (p.relOid != null && StringUtil.hasValue(p.resolvedObject))
				meta.add("oid." + (p.dbOid != null ? p.dbOid : 0L) + "." + p.relOid + "=" + p.resolvedObject);
		}
		sb.append("# DbxTune-Metadata: ").append(join(meta, "; ")).append("\n");
		return sb.toString();
	}

	//-------------------------------------------------------------------------
	// Internal Utilities
	//-------------------------------------------------------------------------

	/** Extract target table name from DML / SELECT ... FOR UPDATE SQL (best-effort) */
	public static String extractTargetTableFromSql(String sql)
	{
		if (StringUtil.isNullOrBlank(sql))
			return null;

		String clean = stripSqlComments(sql);
		String bestTable = null;
		int    bestStart = Integer.MAX_VALUE;
		for (Pattern pat : new Pattern[] { SQL_UPDATE_TABLE, SQL_DELETE_TABLE, SQL_INSERT_TABLE, SQL_LOCK_TABLE, SQL_ALTER_TABLE, SQL_SELECT_FOR })
		{
			Matcher m = pat.matcher(clean);
			if (m.find() && m.start() < bestStart)
			{
				String raw = m.group(1).replace("\"", "").trim();
				while (raw.endsWith(",") || raw.endsWith(";"))
					raw = raw.substring(0, raw.length() - 1).trim();
				if (!raw.isEmpty() && !SQL_STOP_WORDS.contains(raw.toLowerCase(Locale.ROOT)))
				{
					bestStart = m.start();
					bestTable = raw;
				}
			}
		}
		return bestTable;
	}

	private static String stripSqlComments(String sql)
	{
		return sql.replaceAll("/\\*[\\s\\S]*?\\*/", " ").replaceAll("--[^\\r\\n]*", " ");
	}

	/** "mydb.public.orders" -> "public.orders" */
	public static String shortName(String name)
	{
		if (name == null)
			return "?";
		String[] p = name.split("\\.");
		return p.length == 3 ? p[1] + "." + p[2] : name;
	}

	private static String quoteIdent(String ident)
	{
		return "\"" + ident.replace("\"", "\"\"") + "\"";
	}

	private static String quoteQualified(String name)
	{
		StringBuilder sb = new StringBuilder();
		for (String part : name.split("\\."))
			sb.append(sb.length() == 0 ? "" : ".").append(quoteIdent(part));
		return sb.toString();
	}

	private static String normalizeSql(String sql)
	{
		String s = stripSqlComments(sql)
				.replaceAll("'[^']*'", "'?'")
				.replaceAll("\\$\\d+", "?")
				.replaceAll("\\b\\d+\\b", "?")
				.replaceAll("\\s+", " ")
				.trim();
		return s.length() > 300 ? s.substring(0, 300) : s;
	}

	private static Timestamp parseFlexibleTimestamp(String raw)
	{
		if (StringUtil.isNullOrBlank(raw))
			return null;
		String s = raw.trim();

		// Strip trailing timezone name like " UTC", " CET", " CEST", " GMT"
		s = s.replaceFirst("\\s+[A-Z]{2,5}$", "").trim();

		try
		{
			if (s.endsWith("Z") || s.matches(".*[+-]\\d{2}:?\\d{2}$"))
			{
				String iso = s.replace(' ', 'T');
				if (iso.matches(".*[+-]\\d{4}$"))
					iso = iso.substring(0, iso.length() - 2) + ":" + iso.substring(iso.length() - 2);
				OffsetDateTime odt = OffsetDateTime.parse(iso, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
				return Timestamp.valueOf(odt.toLocalDateTime());
			}
		}
		catch (Exception ignore) {}

		try
		{
			Instant inst = Instant.parse(s.replace(' ', 'T'));
			return Timestamp.valueOf(LocalDateTime.ofInstant(inst, ZoneOffset.UTC));
		}
		catch (Exception ignore) {}

		try
		{
			return Timestamp.valueOf(s.replace('T', ' '));
		}
		catch (Exception ignore) {}

		return null;
	}

	/** Minimal RFC-4180 CSV parser supporting multi-line quoted fields */
	private static List<List<String>> parseCsv(String text)
	{
		List<List<String>> rows = new ArrayList<>();
		List<String> curRow = new ArrayList<>();
		StringBuilder field = new StringBuilder();
		boolean inQuotes = false;

		for (int i = 0; i < text.length(); i++)
		{
			char ch = text.charAt(i);
			if (inQuotes)
			{
				if (ch == '"')
				{
					if (i + 1 < text.length() && text.charAt(i + 1) == '"')
					{
						field.append('"');
						i++;
					}
					else
					{
						inQuotes = false;
					}
				}
				else
				{
					field.append(ch);
				}
			}
			else
			{
				if (ch == '"')
				{
					inQuotes = true;
				}
				else if (ch == ',')
				{
					curRow.add(field.toString());
					field.setLength(0);
				}
				else if (ch == '\n' || ch == '\r')
				{
					if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n')
						i++;
					curRow.add(field.toString());
					field.setLength(0);
					if (curRow.size() > 1 || (curRow.size() == 1 && !curRow.get(0).isEmpty()))
						rows.add(curRow);
					curRow = new ArrayList<>();
				}
				else
				{
					field.append(ch);
				}
			}
		}
		if (field.length() > 0 || !curRow.isEmpty())
		{
			curRow.add(field.toString());
			rows.add(curRow);
		}
		return rows;
	}

	private static String jsonStr(JsonNode node, String field)
	{
		JsonNode v = node.get(field);
		return v == null || v.isNull() ? null : v.asText();
	}

	private static String firstNonBlank(String a, String b)
	{
		return StringUtil.hasValue(a) ? a : nullIfBlank(b);
	}

	private static String nullIfBlank(String s)
	{
		return StringUtil.hasValue(s) ? s.trim() : null;
	}

	private static void appendLine(StringBuilder sb, String line)
	{
		if (line == null)
			return;
		if (sb.length() > 0)
			sb.append("\n");
		sb.append(line);
	}

	private static int parseIntSafe(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return 0;
		try { return Integer.parseInt(s.trim()); }
		catch (NumberFormatException ex) { return 0; }
	}

	private static long parseLongSafe(String s)
	{
		return parseLongSafe(s, 0L);
	}

	private static long parseLongSafe(String s, long def)
	{
		if (StringUtil.isNullOrBlank(s))
			return def;
		try { return Long.parseLong(s.trim()); }
		catch (NumberFormatException ex) { return def; }
	}

	private static double parseDoubleSafe(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return 0.0;
		try { return Double.parseDouble(s.trim()); }
		catch (NumberFormatException ex) { return 0.0; }
	}

	private static String join(Iterable<?> list, String sep)
	{
		StringBuilder sb = new StringBuilder();
		for (Object o : list)
			sb.append(sb.length() == 0 ? "" : sep).append(o);
		return sb.toString();
	}
}

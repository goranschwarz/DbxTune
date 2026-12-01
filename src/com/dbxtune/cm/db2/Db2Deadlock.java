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
package com.dbxtune.cm.db2;

import java.io.StringReader;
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

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.dbxtune.utils.StringUtil;

/**
 * Parsed IBM Db2 (LUW) deadlock event (<code>SQL0911N</code> reason code <code>2</code>), supporting both:
 * <ul>
 *   <li>Locking event monitor XML produced by <code>EVMON_FORMAT_UE_TO_XML</code> (<code>&lt;db2_lock_event&gt;</code> / <code>&lt;deadlock_graph&gt;</code>).</li>
 *   <li><code>db2evmonfmt -type LOCKING</code> formatted text reports (including multiple deadlock events in one paste).</li>
 * </ul>
 */
public class Db2Deadlock
{
	/** Default Db2 <code>DLCHKTIME</code> (10,000 ms) */
	public static final long DEFAULT_DLCHKTIME_MS = 10_000L;

	/** One Db2 application participant in a deadlock */
	public static class Db2Participant
	{
		public int       participantNo;
		public long      applHandle;
		public String    applId;
		public String    applName;
		public String    authId;
		public String    clientHost;
		public int       member;
		public boolean   victim;

		public String    lockName;
		public String    lockObjectType;    // ROW, TABLE, KEY, ...
		public String    lockModeRequested; // X, S, NS, U, IX, SIX, ...
		public String    lockModeHeld;
		public String    tableSchema;
		public String    tableName;
		public String    tablespaceName;
		public Long      rowId;
		public Integer   dataPartitionId;

		public Timestamp waitStartTime;
		public long      waitTimeMs;
		public boolean   waitTimeEstimated;

		public int       blockedByParticipantNo;
		public long      blockedByApplHandle;

		public String    statement;

		public String getQualifiedTable(boolean shortTable)
		{
			if (StringUtil.isNullOrBlank(tableName))
				return null;
			if (shortTable || StringUtil.isNullOrBlank(tableSchema))
				return tableName;
			return tableSchema + "." + tableName;
		}

		public String getDisplayTarget(boolean shortTable)
		{
			String tbl = getQualifiedTable(shortTable);
			String type = StringUtil.hasValue(lockObjectType) ? lockObjectType : "LOCK";
			if (tbl != null)
			{
				String rid = rowId != null && rowId > 0 ? ", rid=" + rowId : "";
				return tbl + " (" + type + rid + ")";
			}
			if (StringUtil.hasValue(tablespaceName))
				return tablespaceName + " (" + type + ")";
			return StringUtil.hasValue(lockName) ? type + " " + lockName : type;
		}
	}

	//-------------------------------------------------------------------------
	// Fields
	//-------------------------------------------------------------------------
	public long                 eventId;
	public Timestamp            eventTime;
	public int                  member;
	public String               deadlockType; // LOCAL or GLOBAL (pureScale)
	public int                  rolledBackParticipantNo;
	public List<Db2Participant> processes = new ArrayList<>();
	public String               rawText;

	//-------------------------------------------------------------------------
	// Regexes for db2evmonfmt text output
	//-------------------------------------------------------------------------
	private static final Pattern XML_EVENT_BLOCK = Pattern.compile(
			"<db2_lock_event\\b[\\s\\S]*?</db2_lock_event>", Pattern.CASE_INSENSITIVE);

	private static final Pattern FMT_KV = Pattern.compile(
			"^\\s*([A-Za-z][A-Za-z0-9 /_-]+?)\\s*:\\s*(.*)$");

	private static final Pattern FMT_GRAPH_EDGE = Pattern.compile(
			"Participant\\s+No\\s+(\\d+)\\s+requesting\\s+lock\\s+(\\S+)\\s+--\\s+Held\\s+by\\s+Participant\\s+No\\s+(\\d+)",
			Pattern.CASE_INSENSITIVE);

	private static final Pattern FMT_PARTICIPANT_HDR = Pattern.compile(
			"^\\s*Participant\\s+No\\s+(\\d+)\\s*$", Pattern.CASE_INSENSITIVE);

	//-------------------------------------------------------------------------
	// Public Parsing Entry Point
	//-------------------------------------------------------------------------

	public static List<Db2Deadlock> parseText(String text, Timestamp fallbackEventTime)
	{
		if (StringUtil.isNullOrBlank(text))
			throw new IllegalArgumentException("Paste Db2 locking event XML (<db2_lock_event>) or db2evmonfmt text output.");

		String trimmed = text.trim();

		// 1. XML (<db2_lock_event> ... </db2_lock_event>)
		if (trimmed.contains("<db2_lock_event") || trimmed.startsWith("<?xml") || trimmed.startsWith("<deadlock"))
		{
			List<Db2Deadlock> xmlList = parseXmlEvents(trimmed, fallbackEventTime);
			if (!xmlList.isEmpty())
				return xmlList;
		}

		// 2. db2evmonfmt formatted text
		List<Db2Deadlock> fmtList = parseEvmonFmtText(trimmed, fallbackEventTime);
		if (!fmtList.isEmpty())
			return fmtList;

		throw new IllegalArgumentException("No Db2 DEADLOCK event found. Expected <db2_lock_event> XML or db2evmonfmt -type LOCKING output.");
	}

	//-------------------------------------------------------------------------
	// XML Parser (EVMON_FORMAT_UE_TO_XML)
	//-------------------------------------------------------------------------

	private static List<Db2Deadlock> parseXmlEvents(String xmlText, Timestamp fallbackTs)
	{
		List<String> blocks = new ArrayList<>();
		Matcher m = XML_EVENT_BLOCK.matcher(xmlText);
		while (m.find())
			blocks.add(m.group());
		if (blocks.isEmpty())
			blocks.add(xmlText);

		List<Db2Deadlock> out = new ArrayList<>();
		for (String block : blocks)
		{
			try
			{
				Db2Deadlock d = parseSingleXml(block, fallbackTs);
				if (d != null && !d.processes.isEmpty())
					out.add(d);
			}
			catch (Exception ignore)
			{
			}
		}
		return out;
	}

	private static Db2Deadlock parseSingleXml(String xml, Timestamp fallbackTs)
	throws Exception
	{
		DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
		dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		dbf.setNamespaceAware(false);
		DocumentBuilder db = dbf.newDocumentBuilder();
		Document doc = db.parse(new InputSource(new StringReader(xml)));

		Element root = doc.getDocumentElement();
		String evType = firstAttrOrChild(root, "type", "event_type");
		if (StringUtil.hasValue(evType) && !evType.toUpperCase(Locale.ROOT).contains("DEADLOCK"))
			return null;

		Db2Deadlock d = new Db2Deadlock();
		d.rawText   = xml.trim();
		d.eventId   = StringUtil.parseLong(firstAttrOrChild(root, "id", "event_id"), 0L);
		d.member    = StringUtil.parseInt(firstAttrOrChild(root, "member"), 0);
		d.eventTime = parseDb2Timestamp(firstAttrOrChild(root, "timestamp", "event_timestamp"), fallbackTs);

		Map<Integer, Db2Participant> byNo = new LinkedHashMap<>();

		// 1. Parse <deadlock_graph>
		Element graphEl = firstChildByTagCI(root, "deadlock_graph");
		if (graphEl != null)
		{
			d.deadlockType            = firstAttrOrChild(graphEl, "deadlock_type", "type");
			d.rolledBackParticipantNo = StringUtil.parseInt(firstAttrOrChild(graphEl, "rolled_back_participant_no", "rolled_back_appl_participant_no"), 0);

			NodeList gParts = graphEl.getChildNodes();
			for (int i = 0; i < gParts.getLength(); i++)
			{
				if (!(gParts.item(i) instanceof Element))
					continue;
				Element pe = (Element) gParts.item(i);
				if (!pe.getTagName().toLowerCase(Locale.ROOT).contains("participant"))
					continue;

				int pNo = StringUtil.parseInt(firstAttrOrChild(pe, "no", "participant_no"), 0);
				if (pNo <= 0)
					continue;
				Db2Participant p = byNo.computeIfAbsent(pNo, k -> createPart(k));
				long ah = StringUtil.parseLong(firstAttrOrChild(pe, "application_handle", "appl_handle"), 0L);
				if (ah > 0) p.applHandle = ah;
				int holderNo = StringUtil.parseInt(firstAttrOrChild(pe, "holding_participant_no", "holding_participant", "blocker_participant_no"), 0);
				if (holderNo > 0) p.blockedByParticipantNo = holderNo;

				Element lw = firstChildByTagCI(pe, "lock_wait");
				if (lw != null)
				{
					p.waitStartTime = parseDb2Timestamp(firstAttrOrChild(lw, "start_time", "lock_wait_start_time"), null);
					Element lor = firstChildByTagCI(lw, "lock_object_requested");
					if (lor != null)
						populateRequestedLockFromXml(p, lor);
				}
				Element objReq = firstChildByTagCI(pe, "object_requested");
				if (objReq != null)
					populateRequestedLockFromXml(p, objReq);
			}
		}

		// 2. Parse <db2_participant> sections (application details + SQL text)
		NodeList allNodes = root.getChildNodes();
		for (int i = 0; i < allNodes.getLength(); i++)
		{
			if (!(allNodes.item(i) instanceof Element))
				continue;
			Element pe = (Element) allNodes.item(i);
			String tag = pe.getTagName().toLowerCase(Locale.ROOT);
			if (!tag.equals("db2_participant") && !tag.equals("participant"))
				continue;

			int pNo = StringUtil.parseInt(firstAttrOrChild(pe, "no", "participant_no"), 0);
			if (pNo <= 0)
				continue;
			Db2Participant p = byNo.computeIfAbsent(pNo, k -> createPart(k));

			long ah = StringUtil.parseLong(firstAttrOrChild(pe, "application_handle", "appl_handle"), 0L);
			if (ah > 0) p.applHandle = ah;
			p.member = StringUtil.parseInt(firstAttrOrChild(pe, "member", "deadlock_member"), p.member);

			Element objReq = firstChildByTagCI(pe, "object_requested");
			if (objReq != null)
				populateRequestedLockFromXml(p, objReq);

			Element appDet = firstChildByTagCI(pe, "application_details");
			Element appSrc = appDet != null ? appDet : pe;
			p.applId     = firstNonBlank(p.applId,     firstAttrOrChild(appSrc, "application_id", "appl_id"));
			p.applName   = firstNonBlank(p.applName,   firstAttrOrChild(appSrc, "application_name", "appl_name"));
			p.authId     = firstNonBlank(p.authId,     firstAttrOrChild(appSrc, "auth_id", "session_auth_id"));
			p.clientHost = firstNonBlank(p.clientHost, firstAttrOrChild(appSrc, "client_hostname", "client_nname"));
			if (p.applHandle <= 0)
				p.applHandle = StringUtil.parseLong(firstAttrOrChild(appSrc, "application_handle", "appl_handle"), 0L);
			if (p.waitStartTime == null)
				p.waitStartTime = parseDb2Timestamp(firstAttrOrChild(appSrc, "lock_wait_start_time"), null);

			// SQL text from <current_activity> or <past_activities>
			String stmt = findFirstDescendantTextCI(pe, "stmt_text");
			if (StringUtil.hasValue(stmt))
				p.statement = stmt.trim();
		}

		finalizeDeadlock(d, byNo);
		return d;
	}

	private static void populateRequestedLockFromXml(Db2Participant p, Element el)
	{
		p.lockName          = firstNonBlank(p.lockName,          firstAttrOrChild(el, "lock_name"));
		p.lockObjectType    = firstNonBlank(p.lockObjectType,    firstAttrOrChild(el, "lock_object_type"));
		p.lockModeRequested = firstNonBlank(p.lockModeRequested, cleanMode(firstAttrOrChild(el, "lock_mode_requested")));
		p.lockModeHeld      = firstNonBlank(p.lockModeHeld,      cleanMode(firstAttrOrChild(el, "lock_current_mode", "lock_mode")));
		p.tableSchema       = firstNonBlank(p.tableSchema,       firstAttrOrChild(el, "table_schema"));
		p.tableName         = firstNonBlank(p.tableName,         firstAttrOrChild(el, "table_name"));
		p.tablespaceName    = firstNonBlank(p.tablespaceName,    firstAttrOrChild(el, "tablespace_name"));
		String rid = firstAttrOrChild(el, "row_id");
		if (StringUtil.hasValue(rid) && p.rowId == null)
			p.rowId = StringUtil.parseLong(rid, 0L);
	}

	//-------------------------------------------------------------------------
	// db2evmonfmt Text Parser
	//-------------------------------------------------------------------------

	private static List<Db2Deadlock> parseEvmonFmtText(String text, Timestamp fallbackTs)
	{
		String[] lines = text.split("\\r?\\n");
		List<Db2Deadlock> out = new ArrayList<>();

		Db2Deadlock cur = null;
		Map<Integer, Db2Participant> byNo = new LinkedHashMap<>();
		Db2Participant curPart = null;
		boolean readingStmt = false;
		StringBuilder stmtBuf = new StringBuilder();
		StringBuilder rawBuf  = new StringBuilder();

		for (String rawLine : lines)
		{
			String trimmed = rawLine.trim();

			Matcher gm = FMT_GRAPH_EDGE.matcher(trimmed);
			if (gm.find())
			{
				if (cur == null) cur = new Db2Deadlock();
				int pNo      = StringUtil.parseInt(gm.group(1), 0);
				String lName = gm.group(2);
				int holderNo = StringUtil.parseInt(gm.group(3), 0);
				Db2Participant p = byNo.computeIfAbsent(pNo, k -> createPart(k));
				p.lockName               = firstNonBlank(p.lockName, lName);
				p.blockedByParticipantNo = holderNo;
				appendLine(rawBuf, rawLine);
				continue;
			}

			Matcher phm = FMT_PARTICIPANT_HDR.matcher(trimmed);
			if (phm.matches())
			{
				if (readingStmt && curPart != null)
					flushStmt(curPart, stmtBuf);
				readingStmt = false;
				if (cur == null) cur = new Db2Deadlock();
				int pNo = StringUtil.parseInt(phm.group(1), 0);
				curPart = byNo.computeIfAbsent(pNo, k -> createPart(k));
				appendLine(rawBuf, rawLine);
				continue;
			}

			Matcher kvm = FMT_KV.matcher(rawLine);
			if (kvm.matches())
			{
				String key = kvm.group(1).trim().toLowerCase(Locale.ROOT);
				String val = kvm.group(2).trim();

				if ("event id".equals(key))
				{
					if (cur != null && !byNo.isEmpty())
					{
						if (readingStmt && curPart != null) flushStmt(curPart, stmtBuf);
						cur.rawText = rawBuf.toString().trim();
						finalizeDeadlock(cur, byNo);
						out.add(cur);
						byNo = new LinkedHashMap<>();
						rawBuf.setLength(0);
						curPart = null;
					}
					cur = new Db2Deadlock();
					cur.eventId = StringUtil.parseLong(val, 0L);
					readingStmt = false;
					appendLine(rawBuf, rawLine);
					continue;
				}

				if (readingStmt && curPart != null && !key.startsWith("http"))
				{
					flushStmt(curPart, stmtBuf);
					readingStmt = false;
				}

				if (cur == null)
					cur = new Db2Deadlock();

				appendLine(rawBuf, rawLine);

				if ("event type".equals(key))
				{
					if (!val.toUpperCase(Locale.ROOT).contains("DEADLOCK"))
					{
						cur = null;
						byNo.clear();
						rawBuf.setLength(0);
					}
				}
				else if ("event timestamp".equals(key))
				{
					cur.eventTime = parseDb2Timestamp(val, fallbackTs);
				}
				else if ("partition of detection".equals(key) || "member".equals(key))
				{
					cur.member = StringUtil.parseInt(val, 0);
				}
				else if (key.contains("rolled back") && key.contains("participant"))
				{
					cur.rolledBackParticipantNo = StringUtil.parseInt(val, 0);
				}
				else if (curPart != null)
				{
					if      ("application handle".equals(key))    curPart.applHandle        = StringUtil.parseLong(val, 0L);
					else if ("application id".equals(key))        curPart.applId            = nullIfNone(val);
					else if ("application name".equals(key))      curPart.applName          = nullIfNone(val);
					else if ("authentication id".equals(key))     curPart.authId            = nullIfNone(val);
					else if ("client hostname".equals(key))       curPart.clientHost        = nullIfNone(val);
					else if ("lock name".equals(key))             curPart.lockName          = nullIfNone(val);
					else if ("lock object type".equals(key))      curPart.lockObjectType    = nullIfNone(val);
					else if ("lock mode requested".equals(key))   curPart.lockModeRequested = cleanMode(val);
					else if ("lock current mode".equals(key))     curPart.lockModeHeld      = cleanMode(val);
					else if ("lock wait start time".equals(key))  curPart.waitStartTime     = parseDb2Timestamp(val, null);
					else if ("tablespace name".equals(key))       curPart.tablespaceName    = nullIfNone(val);
					else if ("table schema".equals(key))          curPart.tableSchema       = nullIfNone(val);
					else if ("table name".equals(key))            curPart.tableName         = nullIfNone(val);
					else if ("statement text".equals(key))
					{
						stmtBuf.setLength(0);
						if (!val.isEmpty())
							stmtBuf.append(val);
						readingStmt = true;
					}
				}
				continue;
			}

			if (readingStmt && curPart != null && !trimmed.startsWith("---"))
			{
				appendLine(stmtBuf, trimmed);
				appendLine(rawBuf, rawLine);
			}
			else if (cur != null)
			{
				appendLine(rawBuf, rawLine);
			}
		}

		if (cur != null && !byNo.isEmpty())
		{
			if (readingStmt && curPart != null)
				flushStmt(curPart, stmtBuf);
			if (cur.eventTime == null)
				cur.eventTime = fallbackTs;
			cur.rawText = rawBuf.toString().trim();
			finalizeDeadlock(cur, byNo);
			out.add(cur);
		}

		return out;
	}

	private static void finalizeDeadlock(Db2Deadlock d, Map<Integer, Db2Participant> byNo)
	{
		List<Db2Participant> all = new ArrayList<>(byNo.values());
		if (all.isEmpty())
			return;

		// Link cycle edges if blockedByParticipantNo was not explicit on every participant
		for (int i = 0; i < all.size(); i++)
		{
			Db2Participant p = all.get(i);
			if (p.blockedByParticipantNo <= 0 && all.size() >= 2)
				p.blockedByParticipantNo = all.get((i + 1) % all.size()).participantNo;
			Db2Participant holder = byNo.get(p.blockedByParticipantNo);
			if (holder != null)
				p.blockedByApplHandle = holder.applHandle;
		}

		// Compute waitTimeMs from (eventTime - waitStartTime)
		Db2Participant victim = null;
		for (Db2Participant p : all)
		{
			if (p.participantNo == d.rolledBackParticipantNo)
			{
				p.victim = true;
				victim   = p;
			}
			if (d.eventTime != null && p.waitStartTime != null && d.eventTime.getTime() >= p.waitStartTime.getTime())
			{
				p.waitTimeMs        = Math.max(1L, d.eventTime.getTime() - p.waitStartTime.getTime());
				p.waitTimeEstimated = false;
			}
		}

		if (victim == null)
		{
			victim = all.get(all.size() - 1);
			victim.victim = true;
			d.rolledBackParticipantNo = victim.participantNo;
		}
		if (victim.waitTimeMs <= 0)
		{
			victim.waitTimeMs        = DEFAULT_DLCHKTIME_MS;
			victim.waitTimeEstimated = true;
		}

		d.processes.add(victim);
		for (Db2Participant p : all)
		{
			if (p != victim)
				d.processes.add(p);
		}
	}

	//-------------------------------------------------------------------------
	// Summary Getters
	//-------------------------------------------------------------------------

	public Db2Participant getVictim()
	{
		for (Db2Participant p : processes)
		{
			if (p.victim)
				return p;
		}
		return processes.isEmpty() ? null : processes.get(0);
	}

	public String getOtherHandles()
	{
		Set<String> set = new LinkedHashSet<>();
		for (Db2Participant p : processes)
		{
			if (!p.victim)
				set.add(String.valueOf(p.applHandle));
		}
		return set.isEmpty() ? null : String.join(", ", set);
	}

	public String getOtherStatements()
	{
		List<String> list = new ArrayList<>();
		for (Db2Participant p : processes)
		{
			if (!p.victim && StringUtil.hasValue(p.statement))
				list.add("-- appl_handle " + p.applHandle + " (" + StringUtil.nullToValue(p.authId, "?") + ")\n" + p.statement);
		}
		return list.isEmpty() ? null : String.join("\n\n", list);
	}

	public String getObjects()
	{
		Set<String> objs = new TreeSet<>();
		for (Db2Participant p : processes)
		{
			String q = p.getQualifiedTable(false);
			if (StringUtil.hasValue(q))
				objs.add(q);
		}
		return objs.isEmpty() ? null : String.join(", ", objs);
	}

	public String getLockModes()
	{
		Set<String> modes = new LinkedHashSet<>();
		for (Db2Participant p : processes)
		{
			if (StringUtil.hasValue(p.lockModeRequested))
				modes.add((StringUtil.hasValue(p.lockObjectType) ? p.lockObjectType + ":" : "") + p.lockModeRequested);
		}
		return modes.isEmpty() ? null : String.join(", ", modes);
	}

	public boolean hasMeasuredWaitTimes()
	{
		for (Db2Participant p : processes)
		{
			if (p.waitTimeMs > 0 && !p.waitTimeEstimated)
				return true;
		}
		return false;
	}

	public long getMaxWaitTimeMs()
	{
		long max = 0L;
		for (Db2Participant p : processes)
			max = Math.max(max, p.waitTimeMs);
		return max;
	}

	public String getDeadlockId()
	{
		Db2Participant v = getVictim();
		String ts = eventTime == null ? "no-time" : new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS").format(eventTime);
		return (eventId > 0 ? "ev#" + eventId + "_" : "") + ts + "_h" + (v == null ? 0 : v.applHandle);
	}

	public String describeHeldLocks(int participantNo, boolean shortTable)
	{
		Set<String> held = new LinkedHashSet<>();
		for (Db2Participant p : processes)
		{
			if (p.blockedByParticipantNo == participantNo)
				held.add("lock on " + p.getDisplayTarget(shortTable));
		}
		return held.isEmpty() ? "UOW active" : "holds " + String.join(", ", held);
	}

	public String getShapeKey()
	{
		StringBuilder raw = new StringBuilder();
		raw.append("objs=").append(StringUtil.nullToValue(getObjects(), "")).append("|");
		raw.append("modes=").append(StringUtil.nullToValue(getLockModes(), "")).append("|");

		List<String> sqls = new ArrayList<>();
		for (Db2Participant p : processes)
		{
			if (StringUtil.hasValue(p.statement))
				sqls.add(normalizeSqlForShape(p.statement));
		}
		Collections.sort(sqls);
		raw.append("sql=").append(String.join(";", sqls));

		return sha1HexPrefix(raw.toString(), 16);
	}

	public String getWaitResourceSql(Db2Participant p)
	{
		if (p == null || StringUtil.isNullOrBlank(p.tableName))
			return null;

		String schema = StringUtil.nullToValue(p.tableSchema, "CURRENT SCHEMA");
		StringBuilder sb = new StringBuilder();
		sb.append("-- Appl handle ").append(p.applHandle).append(" waited for ")
		  .append(StringUtil.nullToValue(p.lockModeRequested, "lock")).append(" on ").append(p.getDisplayTarget(false))
		  .append("\nSELECT INDNAME, INDSCHEMA, UNIQUERULE, COLNAMES")
		  .append("\nFROM SYSCAT.INDEXES")
		  .append("\nWHERE TABSCHEMA = '").append(schema.replace("'", "''")).append("'")
		  .append(" AND TABNAME = '").append(p.tableName.replace("'", "''")).append("';");
		return sb.toString();
	}

	public String getWaitResourceSql()
	{
		Set<String> blocks = new LinkedHashSet<>();
		for (Db2Participant p : processes)
		{
			String sql = getWaitResourceSql(p);
			if (StringUtil.hasValue(sql))
				blocks.add(sql);
		}
		return blocks.isEmpty() ? null : String.join("\n\n", blocks);
	}

	public String toReportText()
	{
		return StringUtil.nullToValue(rawText, "");
	}

	//-------------------------------------------------------------------------
	// Internal helpers
	//-------------------------------------------------------------------------

	private static Db2Participant createPart(int no)
	{
		Db2Participant p = new Db2Participant();
		p.participantNo = no;
		return p;
	}

	private static void flushStmt(Db2Participant p, StringBuilder buf)
	{
		if (p != null && buf.length() > 0)
		{
			String s = buf.toString().trim();
			if (!s.isEmpty())
				p.statement = s;
		}
		buf.setLength(0);
	}

	/** Parse Db2 timestamps like "2026-11-30-17.20.15.412890" or ISO "2026-11-30T17:20:15.412890" */
	static Timestamp parseDb2Timestamp(String s, Timestamp fallback)
	{
		if (StringUtil.isNullOrBlank(s))
			return fallback;
		String norm = s.trim();
		// Convert Db2 native "YYYY-MM-DD-HH.MM.SS.ffffff" -> "YYYY-MM-DD HH:MM:SS.SSS"
		Matcher m = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})[-T ](\\d{2})[.:](\\d{2})[.:](\\d{2})(?:\\.(\\d+))?").matcher(norm);
		if (m.find())
		{
			String ms = m.group(5) == null ? "000" : (m.group(5) + "000").substring(0, 3);
			String iso = m.group(1) + " " + m.group(2) + ":" + m.group(3) + ":" + m.group(4) + "." + ms;
			try
			{
				LocalDateTime ldt = LocalDateTime.parse(iso, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
				return Timestamp.valueOf(ldt);
			}
			catch (Exception ignore)
			{
			}
		}
		try { return Timestamp.valueOf(norm.replace('T', ' ')); }
		catch (Exception ignore) { return fallback; }
	}

	private static Element firstChildByTagCI(Element parent, String tagName)
	{
		if (parent == null) return null;
		NodeList nl = parent.getChildNodes();
		for (int i = 0; i < nl.getLength(); i++)
		{
			if (nl.item(i) instanceof Element)
			{
				Element e = (Element) nl.item(i);
				if (e.getTagName().equalsIgnoreCase(tagName))
					return e;
			}
		}
		return null;
	}

	private static String firstAttrOrChild(Element el, String... names)
	{
		if (el == null) return null;
		for (String name : names)
		{
			if (el.hasAttribute(name))
			{
				String v = el.getAttribute(name).trim();
				if (!v.isEmpty()) return v;
			}
			Element c = firstChildByTagCI(el, name);
			if (c != null)
			{
				String v = c.getTextContent().trim();
				if (!v.isEmpty()) return v;
			}
		}
		return null;
	}

	private static String findFirstDescendantTextCI(Element parent, String tagName)
	{
		if (parent == null) return null;
		NodeList nl = parent.getElementsByTagName("*");
		for (int i = 0; i < nl.getLength(); i++)
		{
			Node n = nl.item(i);
			if (n instanceof Element && ((Element) n).getTagName().equalsIgnoreCase(tagName))
			{
				String t = n.getTextContent();
				if (StringUtil.hasValue(t))
					return t.trim();
			}
		}
		return null;
	}

	private static String cleanMode(String m)
	{
		if (StringUtil.isNullOrBlank(m))
			return null;
		String t = m.trim();
		if ("None".equalsIgnoreCase(t) || "N".equalsIgnoreCase(t))
			return null;
		int paren = t.indexOf('(');
		return paren > 0 ? t.substring(0, paren).trim() : t;
	}

	private static String nullIfNone(String s)
	{
		if (StringUtil.isNullOrBlank(s) || "NONE".equalsIgnoreCase(s) || "N/A".equalsIgnoreCase(s))
			return null;
		return s.trim();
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

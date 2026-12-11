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
package com.dbxtune.sql.showplan.postgres;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The "shape" of a PostgreSQL execution plan: how the plan is built (node types, join types, tables, indexes,
 * join order), without costs, row counts, timings, buffers or literal values.
 * <p>
 * Two executions of one statement with the same shape ran the same plan; another shape means the planner chose
 * another plan. Used to store one plan per shape in MonDdlStorage ({@code queryId_<shapeHash>}) and to group
 * GCP Query Insights samples by plan in the Top SQL Explorer.
 * <p>
 * Handles PostgreSQL {@code EXPLAIN (FORMAT JSON)} (a GCP stitched plan, an auto_explain JSON plan, the
 * {@code [ { "Plan": ... } ]} array form) and the text form (auto_explain {@code log_format=text}).
 * The text and JSON forms of one plan give different hashes (each is stable on its own).
 * <p>
 * Partitions: the scans under one {@code Append} / {@code Merge Append} are reduced to their distinct node
 * shapes without table/index names, so the number of partitions scanned (pruning) does not make a new shape.
 */
public class PgPlanShape
{
	private static final ObjectMapper MAPPER = new ObjectMapper();

	/** Length of the hex hash returned by {@link #shapeHash(String)} */
	public static final int HASH_LENGTH = 12;

	/** JSON node attributes that tell how the plan is built (all others are numbers or expressions) */
	private static final String[] SHAPE_ATTRS = {
		"Node Type", "Join Type", "Strategy", "Partial Mode", "Parent Relationship", "Subplan Name",
		"Scan Direction", "Operation", "Command", "Parallel Aware", "Inner Unique",
		"Schema", "Relation Name", "Alias", "Index Name", "CTE Name", "Function Name"
	};

	/** The attributes left out under an Append / Merge Append (they name the partition) */
	private static final String[] NAME_ATTRS = { "Schema", "Relation Name", "Alias", "Index Name" };

	private PgPlanShape()
	{
	}

	/**
	 * Hash of the plan shape, {@value #HASH_LENGTH} lowercase hex chars, or {@code null} if no plan was found in the text.
	 *
	 * @param planText a JSON or text plan; an auto_explain log message ({@code "duration: ... plan:\n..."}) is fine
	 */
	public static String shapeHash(String planText)
	{
		String shape = shapeString(planText);
		if (shape == null)
			return null;
		return sha1Hex(shape).substring(0, HASH_LENGTH);
	}

	/** The readable shape string the hash is made of (for tests and debugging), or {@code null} */
	public static String shapeString(String planText)
	{
		if (StringUtil.isNullOrBlank(planText))
			return null;

		int jsonStart = firstJsonStart(planText);
		if (jsonStart >= 0)
		{
			try
			{
				JsonNode root = MAPPER.readTree(planText.substring(jsonStart));
				if (root != null && root.isArray() && root.size() > 0)
					root = root.get(0);
				JsonNode plan = (root != null) ? root.get("Plan") : null;
				if (plan != null && plan.isObject())
					return jsonShape(plan, false);
			}
			catch (Exception ignore)
			{
				// not JSON after all (for example a '{' in the Query Text of a text plan): try the text form
			}
		}
		return textShape(planText);
	}

	/** Position of the JSON plan in the text: the first line that starts with '{' or '[' (auto_explain puts it after "plan:\n") */
	private static int firstJsonStart(String text)
	{
		int lineStart = 0;
		while (lineStart < text.length())
		{
			int i = lineStart;
			while (i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t'))
				i++;
			if (i < text.length() && (text.charAt(i) == '{' || text.charAt(i) == '['))
				return i;
			int nl = text.indexOf('\n', lineStart);
			if (nl < 0)
				break;
			lineStart = nl + 1;
		}
		return -1;
	}

	private static String jsonShape(JsonNode node, boolean noNames)
	{
		StringBuilder sb = new StringBuilder();
		for (String attr : SHAPE_ATTRS)
		{
			if (noNames && isNameAttr(attr))
				continue;
			JsonNode v = node.get(attr);
			if (v != null && !v.isNull() && !v.isContainerNode())
				sb.append(attr).append('=').append(v.asText()).append(';');
		}

		JsonNode children = node.get("Plans");
		if (children != null && children.isArray() && children.size() > 0)
		{
			String nodeType = node.path("Node Type").asText("");
			boolean isAppend = "Append".equals(nodeType) || "Merge Append".equals(nodeType);

			sb.append('(');
			if (isAppend)
			{
				// Distinct child shapes without names, sorted: which/how many partitions does not change the shape
				TreeSet<String> distinct = new TreeSet<>();
				for (JsonNode child : children)
					distinct.add(jsonShape(child, true));
				sb.append(String.join(",", distinct));
			}
			else
			{
				List<String> parts = new ArrayList<>(children.size());
				for (JsonNode child : children)
					parts.add(jsonShape(child, noNames));
				sb.append(String.join(",", parts));
			}
			sb.append(')');
		}
		return sb.toString();
	}

	private static boolean isNameAttr(String attr)
	{
		for (String n : NAME_ATTRS)
			if (n.equals(attr))
				return true;
		return false;
	}

	/**
	 * Text plan: the node lines are the ones with "(cost=" or "(actual" (detail lines such as "Index Cond:" have neither).
	 * Each node is its text before the first "  (" plus its indentation depth.
	 */
	private static String textShape(String planText)
	{
		StringBuilder sb = new StringBuilder();
		int count = 0;
		for (String line : planText.split("\r?\n"))
		{
			int costPos = line.indexOf("(cost=");
			int actPos  = line.indexOf("(actual");
			int cut = costPos >= 0 ? costPos : actPos;
			if (cut < 0)
				continue;

			String head = line.substring(0, cut);
			int indent = 0;
			while (indent < head.length() && (head.charAt(indent) == ' ' || head.charAt(indent) == '\t'))
				indent++;
			String node = head.trim();
			if (node.startsWith("->"))
				node = node.substring(2).trim();
			if (node.isEmpty())
				continue;

			sb.append(indent).append(':').append(node).append(';');
			count++;
		}
		return count > 0 ? sb.toString() : null;
	}

	private static String sha1Hex(String s)
	{
		try
		{
			MessageDigest md = MessageDigest.getInstance("SHA-1");
			byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder(d.length * 2);
			for (byte b : d)
				sb.append(String.format("%02x", b & 0xff));
			return sb.toString();
		}
		catch (Exception ex)
		{
			// SHA-1 is always there; keep a stable fallback anyway
			return String.format("%040x", (long) s.hashCode() & 0xffffffffL);
		}
	}
}

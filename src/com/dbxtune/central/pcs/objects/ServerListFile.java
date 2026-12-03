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
package com.dbxtune.central.pcs.objects;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.dbxtune.utils.StringUtil;

/**
 * The whole file <code>conf/SERVER_LIST</code>, line by line, so it can be changed and written back
 * with everything else untouched (comments, <code>#FORMAT; GROUP|LABEL</code> rows, blank lines, line endings, charset).
 * <p>
 * A server row is: <code>name ; 1|0 ; description ; start command</code> (see the header of the file).<br>
 * Used by the DbxCentral admin page: the server table, the "Add server" dialog and the file editor (validation before a save).
 */
public class ServerListFile
{
	public enum LineType { BLANK, COMMENT, GROUP, LABEL, SERVER }

	/** One line of the file */
	public static class Line
	{
		public LineType type;
		public String   raw;
		public int      lineNo;       // 1 based, as in an editor
		// GROUP / LABEL
		public String   formatText;
		// SERVER
		public String   name;
		public String   enabledStr;
		public boolean  enabled;
		public String   description;
		public String   command;
		public int      fieldCount;
		public String   aliasName;    // -A / --serverAlias in the command (or null)
		public String   displayName;  // -N / --displayName in the command (or null)
		public String   groupName;    // the GROUP the row is in (or null)

		/** The alias if there is one, else the name: what DbxCentral, the log files and the info file use */
		public String getNameOrAlias() { return StringUtil.hasValue(aliasName) ? aliasName : name; }
	}

	/** A problem found by {@link #validate(Function)}: an error stops a save, a warning is only shown */
	public static class Problem
	{
		public int     lineNo;
		public boolean error;
		public String  message;
		public Problem(int lineNo, boolean error, String message) { this.lineNo = lineNo; this.error = error; this.message = message; }
		@Override public String toString() { return (error ? "ERROR" : "WARNING") + " line " + lineNo + ": " + message; }
	}

	private final List<Line> _lines = new ArrayList<>();
	private Charset _charset = StandardCharsets.UTF_8;
	private String  _lineSep = System.lineSeparator();
	private boolean _endsWithNewline = true;

	private ServerListFile() {}

	/** Read the file (UTF-8, or ISO-8859-1 when it is not valid UTF-8) */
	public static ServerListFile read(File f)
	throws IOException
	{
		byte[] bytes = Files.readAllBytes(f.toPath());
		Charset cs = StandardCharsets.UTF_8;
		String text;
		try
		{
			text = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes)).toString();
		}
		catch (CharacterCodingException ex)
		{
			cs   = StandardCharsets.ISO_8859_1;
			text = new String(bytes, cs);
		}
		if (text.startsWith("﻿"))
			text = text.substring(1);

		ServerListFile slf = parse(text);
		slf._charset = cs;
		return slf;
	}

	/** Parse a text (for example the content of the editor, before it is saved) */
	public static ServerListFile parse(String text)
	{
		ServerListFile slf = new ServerListFile();
		if (text == null)
			text = "";

		slf._lineSep         = text.contains("\r\n") ? "\r\n" : "\n";
		slf._endsWithNewline = text.isEmpty() || text.endsWith("\n");

		String lf = text.replace("\r\n", "\n").replace("\r", "\n");
		if (lf.endsWith("\n"))
			lf = lf.substring(0, lf.length() - 1);

		if ( ! lf.isEmpty() || text.length() > 0 )
		{
			for (String raw : lf.split("\n", -1))
				slf._lines.add(parseLine(raw));
		}
		slf.renumber();
		return slf;
	}

	private static Line parseLine(String raw)
	{
		Line l = new Line();
		l.raw = raw;
		String line = raw.trim();

		if (line.isEmpty())
		{
			l.type = LineType.BLANK;
			return l;
		}

		if (line.startsWith("#"))
		{
			// Same rule as DbxCentralServerLayout: remove the '#' chars, then a "FORMAT;" row is a GROUP or LABEL
			String noHash = line;
			while (noHash.startsWith("#"))
				noHash = noHash.substring(1);
			if (StringUtil.startsWithIgnoreBlankIgnoreCase(noHash, "FORMAT;"))
			{
				String[] sa   = noHash.split("(?<!\\\\);");
				String   type = sa.length > 1 ? sa[1].trim() : "";
				l.formatText  = sa.length > 2 ? sa[2].replace("\\;", ";").trim() : "";
				if      ("GROUP".equalsIgnoreCase(type)) { l.type = LineType.GROUP; return l; }
				else if ("LABEL".equalsIgnoreCase(type)) { l.type = LineType.LABEL; return l; }
			}
			l.type = LineType.COMMENT;
			return l;
		}

		// Same split as DbxCentralServerDescription.getFromFile(): on ';' but NOT on '\;'
		String[] sa = line.split("(?<!\\\\);");
		l.type        = LineType.SERVER;
		l.fieldCount  = sa.length;
		l.name        = sa[0].trim();
		l.enabledStr  = sa.length > 1 ? sa[1].trim() : "";
		l.enabled     = "1".equals(l.enabledStr);
		l.description = sa.length > 2 ? sa[2].replace("\\;", ";").trim() : "";
		l.command     = sa.length > 3 ? sa[3].replace("\\;", ";").trim() : "";

		DbxCentralServerDescription d = new DbxCentralServerDescription(l.name, l.enabled, l.description, l.command);
		l.aliasName   = d.getAliasName();
		l.displayName = d.getDisplayName();
		return l;
	}

	/** Set line numbers and the GROUP each server row is in */
	private void renumber()
	{
		String group = null;
		for (int i = 0; i < _lines.size(); i++)
		{
			Line l = _lines.get(i);
			l.lineNo = i + 1;
			if (l.type == LineType.GROUP)
				group = l.formatText;
			if (l.type == LineType.SERVER)
				l.groupName = group;
		}
	}

	public List<Line> getLines() { return _lines; }

	public List<Line> getServers()
	{
		List<Line> list = new ArrayList<>();
		for (Line l : _lines)
			if (l.type == LineType.SERVER)
				list.add(l);
		return list;
	}

	public List<String> getGroupNames()
	{
		Set<String> set = new LinkedHashSet<>();
		for (Line l : _lines)
			if (l.type == LineType.GROUP)
				set.add(l.formatText);
		return new ArrayList<>(set);
	}

	/** Find a server row by its name or its alias */
	public Line findServer(String nameOrAlias)
	{
		if (StringUtil.isNullOrBlank(nameOrAlias))
			return null;
		for (Line l : _lines)
			if (l.type == LineType.SERVER && (nameOrAlias.equals(l.name) || nameOrAlias.equals(l.aliasName)))
				return l;
		return null;
	}

	/** Change only field 2 (1|0) of a server row, the rest of the row (and its alignment) is kept */
	public boolean setEnabled(String nameOrAlias, boolean enabled)
	{
		Line l = findServer(nameOrAlias);
		if (l == null)
			return false;
		Matcher m = Pattern.compile("^([^;]*;[ \\t]*)[^;\\s]*([ \\t]*;.*)$").matcher(l.raw);
		String newRaw = m.matches()
				? m.group(1) + (enabled ? "1" : "0") + m.group(2)
				: formatRow(l.name, enabled, l.description, l.command);
		_lines.set(_lines.indexOf(l), parseLine(newRaw));
		renumber();
		return true;
	}

	/**
	 * Comment out a server row (a '#' in front of it, the rest of the file is kept)
	 * @return the row before it was commented out, or null if not found
	 */
	public String commentOut(String nameOrAlias)
	{
		Line l = findServer(nameOrAlias);
		if (l == null)
			return null;
		_lines.set(_lines.indexOf(l), parseLine("#" + l.raw));
		renumber();
		return l.raw;
	}

	/** A SERVER_LIST row: <code>name ; 1 ; description ; command</code> (a ';' in the description is escaped as '\;') */
	public static String formatRow(String name, boolean enabled, String description, String command)
	{
		String desc = StringUtil.nullToValue(description, "").trim().replace(";", "\\;");
		return name.trim() + " ; " + (enabled ? "1" : "0") + " ; " + desc + " ; " + StringUtil.nullToValue(command, "").trim();
	}

	/**
	 * Add or replace a server row.
	 *
	 * @param originalName  name (or alias) of the row to replace, null = add a new row
	 * @param row           the new row (see {@link #formatRow(String, boolean, String, String)})
	 * @param groupName     the GROUP to place the row in: null = keep the current place (or the end of the file for a new row),
	 *                      "" = no group (before the first GROUP row), a name that does not exist = a new GROUP at the end of the file
	 * @return the new row, or null if originalName was given but not found
	 */
	public Line upsertServer(String originalName, String row, String groupName)
	{
		int existingIdx = -1;
		if (originalName != null)
		{
			Line existing = findServer(originalName);
			if (existing == null)
				return null;
			existingIdx = _lines.indexOf(existing);
		}

		Line newLine = parseLine(row);

		// Replace in place: same group (or no group asked for)
		if (existingIdx >= 0)
		{
			String curGroup = _lines.get(existingIdx).groupName;
			if (groupName == null || groupName.equals(StringUtil.nullToValue(curGroup, "")))
			{
				_lines.set(existingIdx, newLine);
				renumber();
				return newLine;
			}
			_lines.remove(existingIdx);
			renumber();
		}

		_lines.add(findInsertIndex(groupName), newLine);
		renumber();
		return newLine;
	}

	/** Where a new row goes for the GROUP: after the last SERVER/LABEL row of that group */
	private int findInsertIndex(String groupName)
	{
		// No group given: the end of the file
		if (groupName == null)
			return indexAfterLastContent(0, _lines.size());

		// "": no group, that is before the first GROUP row
		if (groupName.isEmpty())
		{
			int firstGroup = indexOfType(LineType.GROUP, 0);
			if (firstGroup < 0)
				return indexAfterLastContent(0, _lines.size());
			int idx = indexAfterLastServerOrLabel(0, firstGroup);
			return idx >= 0 ? idx : firstGroup;
		}

		// An existing group
		for (int i = 0; i < _lines.size(); i++)
		{
			Line l = _lines.get(i);
			if (l.type == LineType.GROUP && groupName.equalsIgnoreCase(l.formatText))
			{
				int end = indexOfType(LineType.GROUP, i + 1);
				if (end < 0)
					end = _lines.size();
				int idx = indexAfterLastServerOrLabel(i + 1, end);
				return idx >= 0 ? idx : i + 1;
			}
		}

		// A new group: at the end of the file (with a blank line before it)
		int idx = indexAfterLastContent(0, _lines.size());
		if (idx > 0 && _lines.get(idx - 1).type != LineType.BLANK)
			_lines.add(idx++, parseLine(""));
		_lines.add(idx++, parseLine("#FORMAT; GROUP; " + groupName.replace(";", "\\;")));
		return idx;
	}

	private int indexOfType(LineType type, int from)
	{
		for (int i = from; i < _lines.size(); i++)
			if (_lines.get(i).type == type)
				return i;
		return -1;
	}

	/** index after the last SERVER or LABEL row in [from, to), -1 if there is none */
	private int indexAfterLastServerOrLabel(int from, int to)
	{
		int idx = -1;
		for (int i = from; i < to; i++)
		{
			LineType t = _lines.get(i).type;
			if (t == LineType.SERVER || t == LineType.LABEL)
				idx = i + 1;
		}
		return idx;
	}

	/** index after the last non blank row in [from, to) */
	private int indexAfterLastContent(int from, int to)
	{
		int idx = from;
		for (int i = from; i < to; i++)
			if (_lines.get(i).type != LineType.BLANK)
				idx = i + 1;
		return idx;
	}

	/**
	 * Check the rows.
	 *
	 * @param scriptResolver  gives the script file of a start command (null when it can not be told, for example "service xxx").
	 *                        A file that does not exist is a warning. May be null.
	 */
	public List<Problem> validate(Function<String, File> scriptResolver)
	{
		List<Problem> list = new ArrayList<>();
		Map<String, Integer> names   = new HashMap<>();
		Map<String, Integer> aliases = new HashMap<>();

		for (Line l : _lines)
		{
			if (l.type != LineType.SERVER)
				continue;

			if (StringUtil.isNullOrBlank(l.name))
			{
				list.add(new Problem(l.lineNo, true, "The server name (field 1) is empty."));
				continue;
			}
			if (l.fieldCount < 4)
				list.add(new Problem(l.lineNo, true, "Server '" + l.name + "' has " + l.fieldCount + " field(s), 4 are needed: name ; 1|0 ; description ; start command"));
			else if (l.fieldCount > 4)
				list.add(new Problem(l.lineNo, true, "Server '" + l.name + "' has " + l.fieldCount + " fields, 4 are expected (a ';' in the description or command must be written '\\;')."));

			if ( ! "0".equals(l.enabledStr) && ! "1".equals(l.enabledStr) && l.fieldCount > 1 )
				list.add(new Problem(l.lineNo, false, "Server '" + l.name + "': field 2 should be 1 (enabled) or 0 (disabled), it is '" + l.enabledStr + "' (= disabled)."));

			Integer prev = names.put(l.name, l.lineNo);
			if (prev != null)
				list.add(new Problem(l.lineNo, true, "Server name '" + l.name + "' is already used at line " + prev + "."));

			String key = l.getNameOrAlias();
			Integer prevAlias = aliases.put(key, l.lineNo);
			if (prevAlias != null && prev == null)
				list.add(new Problem(l.lineNo, true, "The name/alias '" + key + "' is already used at line " + prevAlias + " (it names the log files, recordings and the DbxCentral schema, so it must be unique)."));

			if (StringUtil.isNullOrBlank(l.aliasName) && StringUtil.containsAny(l.name, "/", "\\", ":", ";"))
				list.add(new Problem(l.lineNo, false, "Server '" + l.name + "' has a '/', '\\' or ':' in its name: add '-A <alias>' to the start command (the alias names the log files, recordings and the DbxCentral schema)."));

			if (l.fieldCount >= 4)
			{
				if (StringUtil.isNullOrBlank(l.command))
					list.add(new Problem(l.lineNo, true, "Server '" + l.name + "' has no start command (field 4)."));
				else if ( ! l.command.contains("<SRVNAME>") && ! l.command.matches(".*(\\s-S|\\s--server[\\s=]).*") )
					list.add(new Problem(l.lineNo, false, "Server '" + l.name + "': the start command has no <SRVNAME> (and no -S), so the collector does not get the server name."));
				else if ( ! l.command.contains("<SRVNAME>") && StringUtil.isNullOrBlank(l.aliasName) )
					list.add(new Problem(l.lineNo, false, "Server '" + l.name + "': the start command has its own -S and no -A, so field 1 is not used by the collector."
							+ " DbxCentral stores its data under the name the DBMS reports, and can't match it to this row (description, group, 'no data' alarm, Remove)."
							+ " Add '-A " + l.name + "' (or another unique alias) to the command."));

				if (scriptResolver != null && StringUtil.hasValue(l.command))
				{
					File script = scriptResolver.apply(l.command);
					if (script != null && ! script.exists())
						list.add(new Problem(l.lineNo, false, "Server '" + l.name + "': the start script '" + script.getPath() + "' does not exist."));
				}
			}
		}
		return list;
	}

	public static boolean hasErrors(List<Problem> list)
	{
		for (Problem p : list)
			if (p.error)
				return true;
		return false;
	}

	/** The text, with the line endings it was read with */
	public String toText()
	{
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < _lines.size(); i++)
		{
			sb.append(_lines.get(i).raw);
			if (i < _lines.size() - 1 || _endsWithNewline)
				sb.append(_lineSep);
		}
		return sb.toString();
	}

	/** Write the file with the charset and line endings it was read with */
	public void write(File f)
	throws IOException
	{
		Files.write(f.toPath(), toText().getBytes(_charset));
	}

	public Charset getCharset() { return _charset; }
}

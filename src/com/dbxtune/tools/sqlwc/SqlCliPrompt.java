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
package com.dbxtune.tools.sqlwc;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.dbxtune.tools.sqlw.SqlStatementCmdSet;
import com.dbxtune.utils.StringUtil;

/**
 * Renders a configurable {@code sqsh}-style interactive prompt for {@code sqlwc}.
 * <p>
 * Default prompt: {@code [${histnum}] ${server}.${database}.${lineno}> }<br>
 * Default disconnected prompt: {@code [${histnum}] (not connected).${lineno}> }
 * <p>
 * Supported placeholders:
 * <ul>
 *   <li>{@code ${server}} / {@code ${DSQUERY}} - server name</li>
 *   <li>{@code ${database}} / {@code ${db}} - current database or schema</li>
 *   <li>{@code ${user}} / {@code ${username}} - connected login name</li>
 *   <li>{@code ${profile}} - saved ConnectionProfile name (empty if none)</li>
 *   <li>{@code ${vendor}} - short vendor name (ase, mssql, postgres, oracle, mysql, db2, h2, ...)</li>
 *   <li>{@code ${spid}} / {@code ${sessionId}} - DBMS session ID</li>
 *   <li>{@code ${host}} - host from JDBC URL</li>
 *   <li>{@code ${lineno}} - 1-based line number within current SQL batch</li>
 *   <li>{@code ${histnum}} - 1-based batch/command history counter</li>
 *   <li>{@code ${tx}} - {@code *} when connected with autocommit=false, else empty</li>
 *   <li>{@code ${time}} - current local time (HH:mm:ss)</li>
 *   <li>{@code ${color:<name>}} - ANSI color (green, cyan, yellow, red, blue, magenta, white, gray, bold, dim, reset); stripped when color is disabled</li>
 *   <li>Any variable set via {@code \set name=value}</li>
 * </ul>
 */
public class SqlCliPrompt
{
	public static final String DEFAULT_PROMPT              = "[${histnum}] ${server}.${database}.${lineno}> ";
	public static final String DEFAULT_DISCONNECTED_PROMPT = "[${histnum}] (not connected).${lineno}> ";

	private static final Pattern           TOKEN_PATTERN = Pattern.compile("\\$\\{([^}]+)\\}");
	private static final DateTimeFormatter TIME_FMT      = DateTimeFormatter.ofPattern("HH:mm:ss");

	public static String render(SqlCliSession session, int lineno)
	{
		String template;
		if (lineno > 1 && StringUtil.hasValue(session.getPrompt2Template()))
		{
			template = session.getPrompt2Template();
		}
		else if (!session.isConnected() && DEFAULT_PROMPT.equals(session.getPromptTemplate()))
		{
			template = DEFAULT_DISCONNECTED_PROMPT;
		}
		else
		{
			template = session.getPromptTemplate();
			if (template == null)
				template = DEFAULT_PROMPT;
		}

		return expandTemplate(template, session, lineno);
	}

	public static String expandTemplate(String template, SqlCliSession session, int lineno)
	{
		if (template == null)
			return "";

		Matcher m = TOKEN_PATTERN.matcher(template);
		StringBuffer sb = new StringBuffer();
		while (m.find())
		{
			String key = m.group(1);
			String replacement = resolveToken(key, session, lineno);
			if (replacement == null)
				replacement = m.group(0); // preserve unknown ${...} literally
			m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	private static String resolveToken(String key, SqlCliSession session, int lineno)
	{
		if (key == null)
			return "";

		if (key.startsWith("color:"))
		{
			if (!session.isUseColor())
				return "";
			return ansiColor(key.substring("color:".length()).trim().toLowerCase());
		}

		switch (key)
		{
		case "server":
		case "DSQUERY":
			if (!session.isConnected())
				return "disconnected";
			return StringUtil.hasValue(session.getServerName()) ? session.getServerName() : "-";

		case "database":
		case "db":
			if (!session.isConnected())
				return "-";
			return StringUtil.hasValue(session.getCurrentDb()) ? session.getCurrentDb() : "-";

		case "user":
		case "username":
			return session.isConnected() && StringUtil.hasValue(session.getLoginName()) ? session.getLoginName() : "";

		case "profile":
			return StringUtil.hasValue(session.getProfileName()) ? session.getProfileName() : "";

		case "vendor":
			return session.isConnected() && StringUtil.hasValue(session.getVendorShort()) ? session.getVendorShort() : "";

		case "spid":
		case "sessionId":
			return (session.isConnected() && session.getSessionId() >= 0) ? Integer.toString(session.getSessionId()) : "-";

		case "host":
			return StringUtil.hasValue(session.getHost()) ? session.getHost() : "";

		case "lineno":
			return Integer.toString(Math.max(1, lineno));

		case "histnum":
			return Integer.toString(Math.max(1, session.getHistNum()));

		case "tx":
			return (session.isConnected() && !session.isAutoCommit()) ? "*" : "";

		case "time":
			return LocalTime.now().format(TIME_FMT);

		default:
			String var = SqlStatementCmdSet.getVariable(key);
			return var; // null -> leave literal
		}
	}

	private static String ansiColor(String name)
	{
		switch (name)
		{
		case "reset":   return "\u001b[0m";
		case "bold":    return "\u001b[1m";
		case "dim":     return "\u001b[2m";
		case "red":     return "\u001b[31m";
		case "green":   return "\u001b[32m";
		case "yellow":  return "\u001b[33m";
		case "blue":    return "\u001b[34m";
		case "magenta": return "\u001b[35m";
		case "cyan":    return "\u001b[36m";
		case "white":   return "\u001b[37m";
		case "gray":
		case "grey":    return "\u001b[90m";
		default:        return "";
		}
	}
}

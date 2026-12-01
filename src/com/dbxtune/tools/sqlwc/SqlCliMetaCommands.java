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

import java.io.File;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Options;

import com.dbxtune.gui.ConnectionProfile;
import com.dbxtune.sql.AdHocSqlExecutor;
import com.dbxtune.sql.SqlScriptExecutor.SemiColonMode;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.tools.sqlw.SqlStatementCmdSet;
import com.dbxtune.utils.StringUtil;

/**
 * Handles {@code sqlwc} backslash meta-commands ({@code \connect}, {@code &#92;use}, {@code \set},
 * {@code \format}, {@code \x}, {@code \dbs}, {@code \tables}, {@code \desc}, {@code \i}, {@code \o},
 * {@code \info}, {@code \profiles}, {@code \timing}, {@code \autocommit}, {@code \help}, {@code \quit}, ...).
 */
public class SqlCliMetaCommands
{
	public enum Outcome
	{
		HANDLED,
		NOT_META_COMMAND,
		QUIT,
		RESET_BUFFER
	}

	/**
	 * Callback allowing {@code \i <file>} to run a SQL script file through the main execution pipeline.
	 */
	public interface FileRunner
	{
		int runFile(File file) throws Exception;
	}

	public static final List<String> ALL_COMMANDS = Arrays.asList(
			"\\connect", "\\c",
			"\\disconnect", "\\dc",
			"\\use",
			"\\set",
			"\\format", "\\f",
			"\\x",
			"\\timing",
			"\\rowcount",
			"\\headers",
			"\\null",
			"\\echo",
			"\\color",
			"\\semicolon",
			"\\go",
			"\\abort",
			"\\timeout",
			"\\maxrows",
			"\\autocommit",
			"\\commit",
			"\\rollback",
			"\\i",
			"\\o",
			"\\info",
			"\\profiles",
			"\\dbs",
			"\\tables",
			"\\desc",
			"\\reset",
			"\\help", "\\?",
			"\\quit", "\\exit", "\\q"
	);

	/**
	 * Returns true if the trimmed line is a {@code sqlwc} meta-command (excludes
	 * JDBC extension commands {@code \exec}, {@code \rpc}, {@code \call}, {@code \prep}
	 * which are executed by {@code SqlScriptExecutor}).
	 */
	public static boolean isMetaCommand(String line)
	{
		if (line == null)
			return false;
		String t = line.trim();
		if (!t.startsWith("\\"))
			return false;

		String cmd = firstToken(t).toLowerCase(Locale.ROOT);
		if (cmd.equals("\\exec") || cmd.equals("\\rpc") || cmd.equals("\\call") || cmd.equals("\\prep"))
			return false;

		return true;
	}

	/**
	 * Execute a single meta-command line.
	 */
	public static Outcome execute(
			String line,
			SqlCliSession session,
			SqlCliSession.PasswordPrompter prompter,
			FileRunner fileRunner)
	{
		String trimmed = (line == null) ? "" : line.trim();
		if (!isMetaCommand(trimmed))
			return Outcome.NOT_META_COMMAND;

		// Strip optional trailing semicolon on meta-commands (except \set where value may contain ';')
		String cmd = firstToken(trimmed).toLowerCase(Locale.ROOT);
		String rest = trimmed.substring(cmd.length()).trim();
		if (!cmd.equals("\\set") && rest.endsWith(";"))
			rest = rest.substring(0, rest.length() - 1).trim();

		PrintStream err = session.getErr();

		try
		{
			switch (cmd)
			{
			case "\\quit":
			case "\\exit":
			case "\\q":
				return Outcome.QUIT;

			case "\\reset":
				return Outcome.RESET_BUFFER;

			case "\\help":
			case "\\?":
				printHelp(session);
				return Outcome.HANDLED;

			case "\\connect":
			case "\\c":
				handleConnect(rest, session, prompter);
				return Outcome.HANDLED;

			case "\\disconnect":
			case "\\dc":
				session.disconnect();
				err.println("Disconnected.");
				return Outcome.HANDLED;

			case "\\use":
				if (StringUtil.isNullOrBlank(rest))
					err.println("Usage: \\use <database>");
				else
				{
					session.useDatabase(rest);
					err.println("Switched database to '" + session.getCurrentDb() + "'.");
				}
				return Outcome.HANDLED;

			case "\\set":
				handleSet(rest, session);
				return Outcome.HANDLED;

			case "\\format":
			case "\\f":
				if (StringUtil.isNullOrBlank(rest))
				{
					err.println("Current format: " + session.getEffectiveFormat().name().toLowerCase(Locale.ROOT)
							+ (session.isVerticalToggle() ? " (vertical toggle ON)" : ""));
				}
				else
				{
					SqlCliFormatter.Format f = SqlCliFormatter.Format.fromString(rest);
					session.setFormat(f);
					err.println("Output format set to: " + f.name().toLowerCase(Locale.ROOT));
				}
				return Outcome.HANDLED;

			case "\\x":
				if (StringUtil.isNullOrBlank(rest))
					session.setVerticalToggle(!session.isVerticalToggle());
				else
					session.setVerticalToggle(parseBool(rest, !session.isVerticalToggle()));
				err.println("Expanded/vertical display is " + (session.isVerticalToggle() ? "ON" : "OFF") + ".");
				return Outcome.HANDLED;

			case "\\timing":
				session.setTiming(StringUtil.isNullOrBlank(rest) ? !session.isTiming() : parseBool(rest, true));
				err.println("Timing is " + (session.isTiming() ? "ON" : "OFF") + ".");
				return Outcome.HANDLED;

			case "\\rowcount":
				session.setRowCount(StringUtil.isNullOrBlank(rest) ? !session.isRowCount() : parseBool(rest, true));
				err.println("Row count display is " + (session.isRowCount() ? "ON" : "OFF") + ".");
				return Outcome.HANDLED;

			case "\\headers":
				session.setShowHeaders(StringUtil.isNullOrBlank(rest) ? !session.isShowHeaders() : parseBool(rest, true));
				err.println("Column headers are " + (session.isShowHeaders() ? "ON" : "OFF") + ".");
				return Outcome.HANDLED;

			case "\\null":
				if (StringUtil.isNullOrBlank(rest))
					err.println("Current NULL display: '" + session.getNullDisplay() + "'");
				else
				{
					String val = stripMatchingQuotes(rest);
					session.setNullDisplay("empty".equalsIgnoreCase(val) ? "" : val);
					err.println("NULL display set to: '" + session.getNullDisplay() + "'");
				}
				return Outcome.HANDLED;

			case "\\echo":
				session.setEchoSql(StringUtil.isNullOrBlank(rest) ? !session.isEchoSql() : parseBool(rest, true));
				err.println("Echo SQL is " + (session.isEchoSql() ? "ON" : "OFF") + ".");
				return Outcome.HANDLED;

			case "\\color":
				session.setUseColor(StringUtil.isNullOrBlank(rest) ? !session.isUseColor() : parseBool(rest, true));
				err.println("ANSI color is " + (session.isUseColor() ? "ON" : "OFF") + ".");
				return Outcome.HANDLED;

			case "\\semicolon":
				if (StringUtil.isNullOrBlank(rest))
				{
					err.println("Semicolon terminator mode: " + session.getSemiColonMode());
				}
				else
				{
					SemiColonMode m = parseSemiColonMode(rest);
					session.setSemiColonMode(m);
					err.println("Semicolon terminator mode set to: " + m);
				}
				return Outcome.HANDLED;

			case "\\go":
				if (StringUtil.isNullOrBlank(rest))
					err.println("Current batch terminator: '" + session.getGoTerminator() + "'");
				else
				{
					session.setGoTerminator(rest);
					err.println("Batch terminator set to: '" + session.getGoTerminator() + "'");
				}
				return Outcome.HANDLED;

			case "\\abort":
				session.setAbortOnError(StringUtil.isNullOrBlank(rest) ? !session.isAbortOnError() : parseBool(rest, true));
				err.println("Abort on error is " + (session.isAbortOnError() ? "ON" : "OFF") + ".");
				return Outcome.HANDLED;

			case "\\timeout":
				if (StringUtil.isNullOrBlank(rest))
					err.println("Query timeout: " + session.getQueryTimeout() + "s (0=unlimited)");
				else
				{
					session.setQueryTimeout(Integer.parseInt(rest));
					err.println("Query timeout set to: " + session.getQueryTimeout() + "s");
				}
				return Outcome.HANDLED;

			case "\\maxrows":
				if (StringUtil.isNullOrBlank(rest))
					err.println("Max rows: " + session.getMaxRows() + " (0=unlimited)");
				else
				{
					session.setMaxRows(Integer.parseInt(rest));
					err.println("Max rows set to: " + session.getMaxRows());
				}
				return Outcome.HANDLED;

			case "\\autocommit":
				if (StringUtil.isNullOrBlank(rest))
				{
					session.refreshCurrentDatabase();
					err.println("AutoCommit is " + (session.isAutoCommit() ? "ON" : "OFF") + ".");
				}
				else
				{
					boolean val = parseBool(rest, true);
					session.setAutoCommit(val);
					err.println("AutoCommit set to " + (session.isAutoCommit() ? "ON" : "OFF") + ".");
				}
				return Outcome.HANDLED;

			case "\\commit":
				session.commit();
				err.println("Committed.");
				return Outcome.HANDLED;

			case "\\rollback":
				session.rollback();
				err.println("Rolled back.");
				return Outcome.HANDLED;

			case "\\i":
				if (StringUtil.isNullOrBlank(rest))
				{
					err.println("Usage: \\i <filename>");
				}
				else if (fileRunner != null)
				{
					File f = session.resolveFile(stripMatchingQuotes(rest));
					if (!f.exists())
						err.println("File not found: " + f.getAbsolutePath());
					else
						fileRunner.runFile(f);
				}
				return Outcome.HANDLED;

			case "\\o":
				if (StringUtil.isNullOrBlank(rest))
				{
					if (session.getSpoolFile() != null)
					{
						File prev = session.getSpoolFile();
						session.closeSpool();
						err.println("Closed output file: " + prev.getAbsolutePath());
					}
					else
					{
						err.println("Output is going to stdout. Use \\o <filename> to redirect.");
					}
				}
				else
				{
					session.openSpool(stripMatchingQuotes(rest));
					err.println("Spooling output to: " + session.getSpoolFile().getAbsolutePath());
				}
				return Outcome.HANDLED;

			case "\\info":
				handleInfo(session);
				return Outcome.HANDLED;

			case "\\profiles":
				handleProfiles(session);
				return Outcome.HANDLED;

			case "\\dbs":
				handleDbs(session);
				return Outcome.HANDLED;

			case "\\tables":
				handleTables(rest, session);
				return Outcome.HANDLED;

			case "\\desc":
				if (StringUtil.isNullOrBlank(rest))
					err.println("Usage: \\desc [schema.]<table>");
				else
					handleDesc(rest, session);
				return Outcome.HANDLED;

			default:
				err.println("Unknown command: " + cmd + " (type \\help for available commands)");
				return Outcome.HANDLED;
			}
		}
		catch (Exception ex)
		{
			err.println("Error (" + cmd + "): " + ex.getMessage());
			return Outcome.HANDLED;
		}
	}

	private static void handleConnect(String rest, SqlCliSession session, SqlCliSession.PasswordPrompter prompter)
	throws Exception
	{
		if (StringUtil.isNullOrBlank(rest))
		{
			session.getErr().println("Usage: \\connect -p <profile> | -t <vendor> -S <host[:port]> [-D db] | -u <jdbcUrl> [-d driver] [-U user] [-P passwd]");
			return;
		}

		String[] args = StringUtil.translateCommandline(rest, false);
		Options opts = new Options();
		opts.addOption("p", "profile", true, "ConnectionProfile name");
		opts.addOption("t", "type",    true, "Vendor type");
		opts.addOption("S", "server",  true, "Server or host:port");
		opts.addOption("D", "dbname",  true, "Database name");
		opts.addOption("u", "url",     true, "JDBC URL");
		opts.addOption("d", "driver",  true, "JDBC Driver");
		opts.addOption("U", "user",    true, "Username");
		opts.addOption("P", "passwd",  true, "Password");

		CommandLine cl = new DefaultParser().parse(opts, args);
		SqlCliSession.ConnectSpec spec = new SqlCliSession.ConnectSpec();
		if (cl.hasOption('p')) spec.profile    = cl.getOptionValue('p');
		if (cl.hasOption('t')) spec.vendorType = cl.getOptionValue('t');
		if (cl.hasOption('S')) spec.server     = cl.getOptionValue('S');
		if (cl.hasOption('D')) spec.dbname     = cl.getOptionValue('D');
		if (cl.hasOption('u')) spec.jdbcUrl    = cl.getOptionValue('u');
		if (cl.hasOption('d')) spec.jdbcDriver = cl.getOptionValue('d');
		if (cl.hasOption('U')) spec.user       = cl.getOptionValue('U');
		if (cl.hasOption('P'))
		{
			spec.password = cl.getOptionValue('P');
			spec.passwordExplicitlySet = true;
		}

		// Convenience: allow `\connect MyProfile` as shorthand for `\connect -p MyProfile`
		if (!spec.hasConnectionTarget() && cl.getArgs().length == 1)
		{
			String arg = cl.getArgs()[0];
			if (arg.startsWith("jdbc:"))
				spec.jdbcUrl = arg;
			else
				spec.profile = arg;
		}

		session.connect(spec, prompter);
		session.getErr().println("Connected to " + session.getProductName()
				+ " [" + session.getServerName() + "." + session.getCurrentDb() + "]"
				+ (StringUtil.hasValue(session.getLoginName()) ? " as " + session.getLoginName() : "")
				+ (session.getSessionId() >= 0 ? " (spid=" + session.getSessionId() + ")" : ""));
	}

	private static void handleSet(String rest, SqlCliSession session) throws Exception
	{
		if (StringUtil.isNullOrBlank(rest))
		{
			session.syncPromptVariables();
			Map<String, String> vars = SqlStatementCmdSet.getVariables();
			if (vars.isEmpty())
			{
				session.getErr().println("No variables set. Use: \\set name=value");
				return;
			}
			List<List<String>> rows = new ArrayList<>();
			for (Map.Entry<String, String> e : vars.entrySet())
				rows.add(Arrays.asList(e.getKey(), e.getValue() == null ? "" : e.getValue()));
			SqlCliFormatter.formatSimpleTable(Arrays.asList("Variable", "Value"), rows, session);
			return;
		}

		if (rest.startsWith("-u ") || rest.startsWith("--unset "))
		{
			String varName = rest.substring(rest.indexOf(' ') + 1).trim();
			String prev = SqlStatementCmdSet.removeVariable(varName);
			if ("prompt".equals(varName))
				session.setPromptTemplate(SqlCliPrompt.DEFAULT_PROMPT);
			else if ("prompt2".equals(varName))
				session.setPrompt2Template(null);
			session.getErr().println(prev != null ? "Unset variable '" + varName + "'." : "Variable '" + varName + "' was not set.");
			return;
		}

		int eq = rest.indexOf('=');
		if (eq <= 0)
		{
			// Allow `\set varName` to inspect a single variable
			String key = rest.trim();
			String val = SqlStatementCmdSet.getVariable(key);
			session.getErr().println(key + " = " + (val == null ? "(unset)" : "'" + val + "'"));
			return;
		}

		String key = rest.substring(0, eq).trim();
		String val = stripMatchingQuotes(rest.substring(eq + 1).trim());
		SqlStatementCmdSet.setVariable(key, val);

		if ("prompt".equals(key))
			session.setPromptTemplate(val);
		else if ("prompt2".equals(key))
			session.setPrompt2Template(val);

		session.getErr().println("Set " + key + " = '" + val + "'");
	}

	private static void handleInfo(SqlCliSession session) throws Exception
	{
		if (!session.isConnected())
		{
			session.getErr().println("Not connected.");
			return;
		}
		Map<String, Object> info = AdHocSqlExecutor.getConnectionInfo(session.getConnection(), session.getServerName());
		List<List<String>> rows = new ArrayList<>();
		for (Map.Entry<String, Object> e : info.entrySet())
			rows.add(Arrays.asList(e.getKey(), e.getValue() == null ? "" : e.getValue().toString()));
		if (StringUtil.hasValue(session.getProfileName()))
			rows.add(Arrays.asList("profile", session.getProfileName()));
		if (session.getConnProp() != null && StringUtil.hasValue(session.getConnProp().getUrl()))
			rows.add(Arrays.asList("url", session.getConnProp().getUrl()));
		rows.add(Arrays.asList("autoCommit", Boolean.toString(session.isAutoCommit())));
		SqlCliFormatter.formatSimpleTable(Arrays.asList("Property", "Value"), rows, session);
	}

	public static void handleProfiles(SqlCliSession session) throws Exception
	{
		List<ConnectionProfile> profiles = SqlCliSession.getSavedProfiles();
		List<List<String>> rows = new ArrayList<>();
		for (ConnectionProfile p : profiles)
		{
			if (p == null) continue;
			String url = "";
			String user = "";
			String ssh = "";
			try
			{
				ConnectionProp cp = p.getEntry().toConnectionProp();
				if (cp != null)
				{
					url  = cp.getUrl() == null ? "" : cp.getUrl();
					user = cp.getUsername() == null ? "" : cp.getUsername();
					ssh  = cp.getSshTunnelInfo() != null ? cp.getSshTunnelInfo().getSshHost() : "";
				}
			}
			catch (Throwable ex)
			{
				url = "(unresolved: " + ex.getMessage() + ")";
			}
			rows.add(Arrays.asList(p.getName(), user, url, ssh));
		}
		SqlCliFormatter.formatSimpleTable(Arrays.asList("Profile", "User", "URL", "SSH Tunnel"), rows, session);
	}

	private static void handleDbs(SqlCliSession session) throws Exception
	{
		List<String> dbs = session.listDatabases();
		List<List<String>> rows = new ArrayList<>();
		String cur = session.getCurrentDb();
		for (String db : dbs)
			rows.add(Arrays.asList(db.equalsIgnoreCase(cur) ? "*" : "", db));
		SqlCliFormatter.formatSimpleTable(Arrays.asList("Current", "Database"), rows, session);
	}

	private static void handleTables(String pattern, SqlCliSession session) throws Exception
	{
		List<List<String>> rows = session.listTables(pattern);
		SqlCliFormatter.formatSimpleTable(Arrays.asList("Catalog", "Schema", "Table", "Type", "Remarks"), rows, session);
	}

	private static void handleDesc(String tableName, SqlCliSession session) throws Exception
	{
		List<List<String>> rows = session.describeTable(tableName);
		if (rows.isEmpty())
		{
			session.getErr().println("Table not found: " + tableName);
			return;
		}
		SqlCliFormatter.formatSimpleTable(Arrays.asList("#", "Column", "Type", "Nullable", "Default"), rows, session);
	}

	private static void printHelp(SqlCliSession session)
	{
		PrintStream err = session.getErr();
		err.println("sqlwc Commands:");
		err.println("  \\connect [-p prof | -t vendor -S host[:port] | -u url] [-U user] [-P pw] [-D db]");
		err.println("  \\disconnect                   Close current connection");
		err.println("  \\use <database>               Switch database / schema");
		err.println("  \\set [-u] [name=value]        List, set, or unset ${name} variables");
		err.println("  \\format [box|table|vertical|csv|tsv|json|jsonl|md|html]");
		err.println("  \\x [on|off]                   Toggle vertical (expanded) output");
		err.println("  \\dbs                          List databases / schemas");
		err.println("  \\tables [pattern]             List tables and views");
		err.println("  \\desc [schema.]<table>        Describe table columns");
		err.println("  \\info                         Show current connection details");
		err.println("  \\profiles                     List saved ConnectionProfiles.xml entries");
		err.println("  \\i <file>                     Execute SQL script file");
		err.println("  \\o [file]                     Spool output to file (no arg closes spool)");
		err.println("  \\timing [on|off]              Show batch execution timing");
		err.println("  \\rowcount [on|off]            Show row counts");
		err.println("  \\headers [on|off]             Show column headers");
		err.println("  \\null <str|empty>             NULL display string");
		err.println("  \\semicolon [auto|on|off]      Semicolon batch terminator mode");
		err.println("  \\go <term>                    Change batch terminator (default: go)");
		err.println("  \\abort [on|off]               Abort script on first SQL error");
		err.println("  \\timeout <sec>                Statement timeout in seconds (0=none)");
		err.println("  \\maxrows <N>                  Max rows per result set (0=unlimited)");
		err.println("  \\autocommit [on|off]          View or toggle JDBC autocommit");
		err.println("  \\commit / \\rollback           Commit or roll back active transaction");
		err.println("  \\reset                        Clear current SQL input buffer");
		err.println("  \\quit / \\exit / quit / exit   Exit sqlwc");
		err.println("");
		err.println("SQL Batch Modifiers & Pipes (same as sqlw):");
		err.println("  go [N] [wait ms] [top #] [bottom #] [nodata] [rowc] [time] [psql] [prsi]");
		err.println("     [keeprs #] [skiprs #] [foreachdb [db1:db2]] [rfqi] [rnl]");
		err.println("     [| grep [-v] [-m] <re> | convert -f cs -t cs | tofile [-o|-a] [-h] [-R] <file> | bcp ... | diff ...]");
		err.println("  \\exec / \\rpc / \\call / \\prep <stmt> :(type=val [out], ...)");
		err.println("");
		err.println("Configurable sqsh-style Prompt (\\set prompt=\"...\" or --prompt):");
		err.println("  Default:       " + SqlCliPrompt.DEFAULT_PROMPT);
		err.println("  Placeholders:  ${server} ${DSQUERY} ${database} ${db} ${user} ${profile} ${vendor}");
		err.println("                 ${spid} ${host} ${lineno} ${histnum} ${tx} ${time} ${color:green|cyan|yellow|red|bold|reset}");
		err.println("  Example:       \\set prompt=\"[${histnum}] ${color:cyan}${server}.${database}${color:reset}${tx}.${lineno}> \"");
	}

	private static String firstToken(String s)
	{
		int len = s.length();
		int i = 0;
		while (i < len && !Character.isWhitespace(s.charAt(i)))
			i++;
		return s.substring(0, i);
	}

	public static boolean parseBool(String s, boolean defaultVal)
	{
		if (StringUtil.isNullOrBlank(s)) return defaultVal;
		String v = s.trim().toLowerCase(Locale.ROOT);
		if (v.equals("on") || v.equals("true") || v.equals("1") || v.equals("yes")) return true;
		if (v.equals("off") || v.equals("false") || v.equals("0") || v.equals("no")) return false;
		throw new IllegalArgumentException("Expected on/off or true/false, got: '" + s + "'");
	}

	public static SemiColonMode parseSemiColonMode(String s)
	{
		if (StringUtil.isNullOrBlank(s)) return SemiColonMode.AUTO;
		switch (s.trim().toLowerCase(Locale.ROOT))
		{
		case "on":
		case "true":
		case "1":
			return SemiColonMode.ON;
		case "off":
		case "false":
		case "0":
			return SemiColonMode.OFF;
		case "auto":
			return SemiColonMode.AUTO;
		default:
			throw new IllegalArgumentException("Expected auto, on, or off, got: '" + s + "'");
		}
	}

	private static String stripMatchingQuotes(String s)
	{
		if (s == null || s.length() < 2)
			return s;
		char first = s.charAt(0);
		char last  = s.charAt(s.length() - 1);
		if ((first == '"' && last == '"') || (first == '\'' && last == '\''))
			return s.substring(1, s.length() - 1);
		return s;
	}
}

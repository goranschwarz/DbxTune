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

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.jline.reader.Completer;
import org.jline.reader.EndOfFileException;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.UserInterruptException;
import org.jline.reader.impl.DefaultParser;
import org.jline.reader.impl.completer.StringsCompleter;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

import com.dbxtune.AppDir;
import com.dbxtune.gui.ConnectionProfile;
import com.dbxtune.sql.SqlScriptExecutor;
import com.dbxtune.sql.SqlScriptExecutor.SemiColonMode;
import com.dbxtune.utils.AseSqlScriptReader;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;

/**
 * Interactive REPL for {@code sqlwc}, powered by JLine 3 when running on a real TTY
 * (arrow-key editing, persistent history, tab completion, Ctrl-C query cancel) with a
 * clean {@link BufferedReader} fallback for non-TTY/test input streams.
 */
public class SqlCliRepl
{
	private final SqlCliSession            _session;
	private final InputStream              _in;
	private final boolean                  _useJline;
	private volatile SqlScriptExecutor     _runningExecutor;

	public SqlCliRepl(SqlCliSession session, InputStream in, boolean useJline)
	{
		_session  = session;
		_in       = in;
		_useJline = useJline;
	}

	public int run()
	{
		if (_useJline)
			return runWithJline();
		return runWithBufferedReader();
	}

	private int runWithJline()
	{
		Terminal terminal = null;
		try
		{
			terminal = TerminalBuilder.builder()
					.system(true)
					.build();

			// Ctrl-C handler: cancel running SQL query without killing sqlwc
			terminal.handle(Terminal.Signal.INT, sig -> {
				SqlScriptExecutor exec = _runningExecutor;
				if (exec != null)
				{
					_session.getErr().println("^C Cancelling statement...");
					exec.cancel();
				}
			});

			DefaultParser parser = new DefaultParser();
			parser.setEscapeChars(null);          // keep backslash commands (connect, set, etc.) verbatim
			parser.setQuoteChars(new char[0]);    // keep SQL quotes verbatim

			Completer completer = buildCompleter();

			LineReaderBuilder builder = LineReaderBuilder.builder()
					.terminal(terminal)
					.parser(parser)
					.completer(completer)
					.option(LineReader.Option.DISABLE_EVENT_EXPANSION, true);

			try
			{
				Path histFile = Paths.get(AppDir.getDbxUserHomeDir(true), ".sqlwc_history");
				builder.variable(LineReader.HISTORY_FILE, histFile);
				builder.variable(LineReader.HISTORY_SIZE, 2000);
			}
			catch (Throwable ignore) {}

			final LineReader reader = builder.build();
			SqlCliSession.PasswordPrompter prompter = promptText -> {
				try
				{
					return reader.readLine(promptText, '*');
				}
				catch (UserInterruptException | EndOfFileException ex)
				{
					return null;
				}
			};

			printWelcomeBanner();

			StringBuilder buffer = new StringBuilder();
			int lineno = 1;
			while (true)
			{
				String prompt = SqlCliPrompt.render(_session, lineno);
				String line;
				try
				{
					line = reader.readLine(prompt);
				}
				catch (UserInterruptException ex)
				{
					// Ctrl-C at prompt clears pending SQL buffer
					if (buffer.length() > 0)
					{
						buffer.setLength(0);
						lineno = 1;
						_session.getErr().println("^C (buffer cleared)");
					}
					continue;
				}
				catch (EndOfFileException ex)
				{
					break;
				}

				if (line == null)
					break;

				int action = processInteractiveLine(line, buffer, prompter);
				if (action == ACTION_QUIT)
					break;
				if (action == ACTION_RESET_LINENO)
					lineno = 1;
				else if (action == ACTION_INC_LINENO)
					lineno++;
			}
			return SqlCommandLine.EXIT_OK;
		}
		catch (Throwable ex)
		{
			_session.getErr().println("Warning: JLine terminal unavailable (" + ex.getMessage() + "), falling back to basic stdin reader.");
			return runWithBufferedReader();
		}
		finally
		{
			if (terminal != null)
			{
				try { terminal.close(); } catch (IOException ignore) {}
			}
		}
	}

	private int runWithBufferedReader()
	{
		SqlCliSession.PasswordPrompter prompter = promptText -> {
			if (System.console() != null)
			{
				char[] chars = System.console().readPassword("%s", promptText);
				return chars == null ? null : new String(chars);
			}
			return null;
		};

		printWelcomeBanner();

		BufferedReader br = new BufferedReader(new InputStreamReader(_in, StandardCharsets.UTF_8));
		StringBuilder buffer = new StringBuilder();
		int lineno = 1;
		try
		{
			while (true)
			{
				if (_session.isInteractive())
				{
					_session.getErr().print(SqlCliPrompt.render(_session, lineno));
					_session.getErr().flush();
				}
				String line = br.readLine();
				if (line == null)
				{
					// Execute any pending SQL on EOF
					if (buffer.length() > 0)
						executeBuffer(buffer.toString());
					break;
				}

				int action = processInteractiveLine(line, buffer, prompter);
				if (action == ACTION_QUIT)
					break;
				if (action == ACTION_RESET_LINENO)
					lineno = 1;
				else if (action == ACTION_INC_LINENO)
					lineno++;
			}
		}
		catch (IOException ex)
		{
			_session.getErr().println("Input error: " + ex.getMessage());
			return SqlCommandLine.EXIT_ERROR;
		}
		return SqlCommandLine.EXIT_OK;
	}

	private static final int ACTION_KEEP_LINENO  = 0;
	private static final int ACTION_INC_LINENO   = 1;
	private static final int ACTION_RESET_LINENO = 2;
	private static final int ACTION_QUIT         = 3;

	private int processInteractiveLine(String line, StringBuilder buffer, SqlCliSession.PasswordPrompter prompter)
	{
		String trimmed = line.trim();

		if (buffer.length() == 0)
		{
			if (trimmed.isEmpty())
				return ACTION_KEEP_LINENO;

			if (trimmed.equalsIgnoreCase("quit") || trimmed.equalsIgnoreCase("exit"))
				return ACTION_QUIT;

			if (trimmed.equalsIgnoreCase("reset"))
				return ACTION_RESET_LINENO;

			if (SqlCliMetaCommands.isMetaCommand(trimmed))
			{
				SqlCliMetaCommands.Outcome outcome = SqlCliMetaCommands.execute(
						trimmed, _session, prompter,
						file -> SqlCommandLine.executeFile(_session, file, prompter, exec -> _runningExecutor = exec));
				if (outcome == SqlCliMetaCommands.Outcome.QUIT)
					return ACTION_QUIT;
				if (outcome == SqlCliMetaCommands.Outcome.RESET_BUFFER)
				{
					buffer.setLength(0);
					return ACTION_RESET_LINENO;
				}
				return ACTION_RESET_LINENO;
			}
		}
		else
		{
			if (trimmed.equalsIgnoreCase("reset") || trimmed.equalsIgnoreCase("\\reset"))
			{
				buffer.setLength(0);
				_session.getErr().println("Buffer cleared.");
				return ACTION_RESET_LINENO;
			}
		}

		// Check explicit batch terminator ('go ...' or vendor alt '/')
		boolean isGoLine = AseSqlScriptReader.isTerminator(trimmed, _session.getGoTerminator(), ' ', '\t', '|', ';');
		boolean isAltSlash = "/".equals(trimmed) && isSlashTerminatorVendor();

		if (isGoLine || isAltSlash)
		{
			if (buffer.length() == 0)
				return ACTION_RESET_LINENO;

			buffer.append(line).append('\n');
			String sqlToRun = buffer.toString();
			buffer.setLength(0);
			executeBuffer(sqlToRun);
			return ACTION_RESET_LINENO;
		}

		buffer.append(line).append('\n');

		// Check semicolon auto-execute when semicolon mode is active for current vendor
		if (isSemiColonInteractiveActive() && trimmed.endsWith(";") && !looksLikeIncompleteBlock(buffer.toString()))
		{
			String sqlToRun = buffer.toString();
			buffer.setLength(0);
			executeBuffer(sqlToRun);
			return ACTION_RESET_LINENO;
		}

		return ACTION_INC_LINENO;
	}

	private void executeBuffer(String sqlText)
	{
		if (!_session.isConnected())
		{
			_session.getErr().println("Not connected. Use \\connect -p <profile> or \\connect -u <jdbcUrl> (type \\help for usage).");
			return;
		}

		SqlCommandLine.executeSqlText(_session, sqlText, exec -> _runningExecutor = exec);
		_session.refreshCurrentDatabase();
		_session.incrementHistNum();
	}

	private boolean isSlashTerminatorVendor()
	{
		return DbUtils.isProductName(_session.getProductName(),
				DbUtils.DB_PROD_NAME_ORACLE,
				DbUtils.DB_PROD_NAME_HANA,
				DbUtils.DB_PROD_NAME_DB2_LUW);
	}

	private boolean isSemiColonInteractiveActive()
	{
		SemiColonMode mode = _session.getSemiColonMode();
		if (mode == SemiColonMode.ON)  return true;
		if (mode == SemiColonMode.OFF) return false;
		if (!_session.isConnected())   return false;

		return _session.getConnection().isDatabaseProduct(
				DbUtils.DB_PROD_NAME_ORACLE,
				DbUtils.DB_PROD_NAME_POSTGRES,
				DbUtils.DB_PROD_NAME_MYSQL,
				"MariaDB",
				DbUtils.DB_PROD_NAME_DB2_LUW,
				DbUtils.DB_PROD_NAME_DB2_ZOS,
				DbUtils.DB_PROD_NAME_H2);
	}

	/**
	 * Lightweight guard so interactive semicolon mode does not fire prematurely inside
	 * PL/SQL / stored-routine / dollar-quoted blocks.
	 */
	private static boolean looksLikeIncompleteBlock(String sql)
	{
		String lower = sql.toLowerCase(Locale.ROOT).trim();
		// Dollar-quoted Postgres block: odd count of '$$' means still inside block
		int dollarCount = 0;
		int idx = 0;
		while ((idx = lower.indexOf("$$", idx)) >= 0)
		{
			dollarCount++;
			idx += 2;
		}
		if ((dollarCount % 2) == 1)
			return true;

		// PL/SQL or routine definition starting with BEGIN / DECLARE / CREATE [OR REPLACE] PROCEDURE|FUNCTION|TRIGGER
		if (lower.startsWith("begin") || lower.startsWith("declare")
				|| lower.matches("(?s)^create\\s+(or\\s+replace\\s+)?(procedure|proc|function|trigger|package)\\b.*"))
		{
			return !lower.endsWith("end;") && !lower.endsWith("end$$;");
		}
		return false;
	}

	private Completer buildCompleter()
	{
		List<String> words = new ArrayList<>(SqlCliMetaCommands.ALL_COMMANDS);
		for (SqlCliFormatter.Format f : SqlCliFormatter.Format.values())
			words.add(f.name().toLowerCase(Locale.ROOT));
		try
		{
			for (ConnectionProfile p : SqlCliSession.getSavedProfiles())
			{
				if (p != null && StringUtil.hasValue(p.getName()))
					words.add(p.getName());
			}
		}
		catch (Throwable ignore) {}
		return new StringsCompleter(words);
	}

	private void printWelcomeBanner()
	{
		if (!_session.isInteractive())
			return;
		PrintStream err = _session.getErr();
		if (_session.isConnected())
		{
			err.println("Connected to " + _session.getProductName()
					+ " [" + _session.getServerName() + "." + _session.getCurrentDb() + "]"
					+ (StringUtil.hasValue(_session.getLoginName()) ? " as " + _session.getLoginName() : "")
					+ (_session.getSessionId() >= 0 ? " (spid=" + _session.getSessionId() + ")" : ""));
		}
		else
		{
			err.println("sqlwc - DbxTune SQL Command Line (not connected). Type \\connect ... or \\help.");
		}
		err.println("Type \\help for commands, \\quit or Ctrl-D to exit.");
	}
}

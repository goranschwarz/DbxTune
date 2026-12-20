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
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;

import javax.swing.table.TableModel;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.CommandLineParser;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.appender.ConsoleAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.builder.api.AppenderComponentBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilder;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.builder.impl.BuiltConfiguration;

import com.dbxtune.AppDir;
import com.dbxtune.DebugOptions;
import com.dbxtune.NormalExitException;
import com.dbxtune.Version;
import com.dbxtune.sql.SqlBatchContext;
import com.dbxtune.sql.SqlScriptExecutor;
import com.dbxtune.sql.SqlScriptExecutorCallback;
import com.dbxtune.tools.sqlw.SqlStatementCmdSet;
import com.dbxtune.utils.AseSqlScriptReader;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbxEnvironment;
import com.dbxtune.utils.Debug;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;

/**
 * {@code sqlwc} - DbxTune headless SQL Command Line client (CLI companion to {@code sqlw}).
 * <p>
 * Supports one-shot/scripted execution ({@code -q}, {@code -i}, piped {@code stdin}) with clean
 * {@code stdout}/{@code stderr} separation and streaming CSV/TSV/JSONL output, as well as an
 * interactive JLine REPL with a configurable {@code sqsh}-style prompt.
 */
public class SqlCommandLine
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	//-------------------------------------------------------------
	// Property keys (described for the property catalog)
	//-------------------------------------------------------------
	@PropDoc(desc = "sqlwc: the prompt template (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).")
	public static final String PROPKEY_prompt = "sqlwc.prompt";

	@PropDoc(desc = "sqlwc: the prompt template for continuation lines (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).")
	public static final String PROPKEY_prompt2 = "sqlwc.prompt2";

	@PropDoc(desc = "sqlwc: the output format of result sets (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).")
	public static final String PROPKEY_format = "sqlwc.format";

	@PropDoc(desc = "sqlwc: the batch terminator, default `go` (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).")
	public static final String PROPKEY_go = "sqlwc.go";

	@PropDoc(desc = "sqlwc: how a semicolon at the end of a line is handled (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).")
	public static final String PROPKEY_semicolon = "sqlwc.semicolon";

	@PropDoc(desc = "sqlwc: the text shown for NULL values (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).")
	public static final String PROPKEY_null = "sqlwc.null";

	@PropDoc(desc = "sqlwc: print the execution time after each batch, true or false (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).")
	public static final String PROPKEY_timing = "sqlwc.timing";


	public static final int EXIT_OK    = 0;
	public static final int EXIT_ERROR = 1;
	public static final int EXIT_USAGE = 2;

	private static volatile boolean _loggingConfigured = false;

	public static void main(String[] args)
	{
		configureStderrLogging(Level.ERROR);
		int rc = runCli(args, System.in, System.out, System.err);
		System.exit(rc);
	}

	/**
	 * Testable CLI entrypoint (does not call {@link System#exit(int)}).
	 */
	public static int runCli(String[] args, InputStream in, PrintStream out, PrintStream err)
	{
		boolean stdinIsTty = (in == System.in && System.console() != null);
		return runCli(args, in, out, err, stdinIsTty, stdinIsTty);
	}

	/**
	 * Testable CLI entrypoint with explicit TTY/JLine control.
	 */
	public static int runCli(
			String[] args,
			InputStream in,
			PrintStream out,
			PrintStream err,
			boolean interactiveTty,
			boolean allowJline)
	{
		Version.setAppName(SqlCliSession.APP_NAME);
		ensureConfigurationInitialized();
		Options options = buildCommandLineOptions();

		CommandLine cmd;
		try
		{
			CommandLineParser parser = new DefaultParser();
			cmd = parser.parse(options, args == null ? new String[0] : args);
		}
		catch (ParseException pe)
		{
			printHelp(options, "Error: " + pe.getMessage(), err);
			return EXIT_USAGE;
		}

		// --help
		if (cmd.hasOption('h'))
		{
			printHelp(options, null, out);
			return EXIT_OK;
		}

		// --version
		if (cmd.hasOption('v'))
		{
			out.println(Version.getAppName() + " Version: " + Version.getVersionStr()
					+ ", Build: " + Version.getBuildStr()
					+ ", JVM: " + System.getProperty("java.version"));
			return EXIT_OK;
		}

		// Reject unexpected positional args
		if (cmd.getArgs() != null && cmd.getArgs().length > 0)
		{
			printHelp(options, "Unknown arguments: " + StringUtil.toCommaStr(cmd.getArgs()), err);
			return EXIT_USAGE;
		}

		// --debug
		DebugOptions.init();
		if (cmd.hasOption('x'))
		{
			try
			{
				applyDebugOptions(cmd.getOptionValue('x'), out);
			}
			catch (NormalExitException ex)
			{
				return EXIT_OK;
			}
		}

		try (SqlCliSession session = new SqlCliSession(out, err))
		{
			// Load optional persistent defaults (~/.dbxtune/sqlwc.properties + SQLWC_PROMPT env)
			loadUserDefaults(session);

			// Format & display options
			boolean hasQueryOrFile = cmd.hasOption('q') || cmd.hasOption('i');
			boolean willRunRepl = !hasQueryOrFile && interactiveTty;
			session.setInteractive(willRunRepl);
			session.setUseColor(willRunRepl && !cmd.hasOption("no-color"));

			if (cmd.hasOption('f'))
			{
				try
				{
					session.setFormat(SqlCliFormatter.Format.fromString(cmd.getOptionValue('f')));
				}
				catch (IllegalArgumentException ex)
				{
					err.println("Error: " + ex.getMessage());
					return EXIT_USAGE;
				}
			}

			if (cmd.hasOption('g'))          session.setGoTerminator(cmd.getOptionValue('g'));
			if (cmd.hasOption("semicolon"))  session.setSemiColonMode(SqlCliMetaCommands.parseSemiColonMode(cmd.getOptionValue("semicolon", "on")));
			if (cmd.hasOption("abort-on-error")) session.setAbortOnError(true);
			if (cmd.hasOption("no-headers")) session.setShowHeaders(false);
			if (cmd.hasOption("timing"))     session.setTiming(true);
			if (cmd.hasOption("echo-sql"))   session.setEchoSql(true);
			if (cmd.hasOption("no-color"))   session.setUseColor(false);
			if (cmd.hasOption("null"))       session.setNullDisplay(cmd.getOptionValue("null"));
			if (cmd.hasOption("rowcount"))   session.setRowCount(SqlCliMetaCommands.parseBool(cmd.getOptionValue("rowcount"), true));
			else if (session.getEffectiveFormat().isMachineFormat() || !willRunRepl)
				session.setRowCount(false);

			if (cmd.hasOption("timeout"))
			{
				try { session.setQueryTimeout(Integer.parseInt(cmd.getOptionValue("timeout"))); }
				catch (NumberFormatException ex) { err.println("Invalid --timeout value."); return EXIT_USAGE; }
			}
			if (cmd.hasOption("max-rows"))
			{
				try { session.setMaxRows(Integer.parseInt(cmd.getOptionValue("max-rows"))); }
				catch (NumberFormatException ex) { err.println("Invalid --max-rows value."); return EXIT_USAGE; }
			}

			if (cmd.hasOption("prompt"))  session.setPromptTemplate(cmd.getOptionValue("prompt"));
			if (cmd.hasOption("prompt2")) session.setPrompt2Template(cmd.getOptionValue("prompt2"));

			// -V / --var k=v (repeatable)
			if (cmd.hasOption('V'))
			{
				String[] vars = cmd.getOptionValues('V');
				if (vars != null)
				{
					for (String kv : vars)
					{
						int eq = kv.indexOf('=');
						if (eq <= 0)
						{
							err.println("Invalid -V/--var '" + kv + "'. Expected name=value.");
							return EXIT_USAGE;
						}
						String k = kv.substring(0, eq).trim();
						String v = kv.substring(eq + 1);
						SqlStatementCmdSet.setVariable(k, v);
						if ("prompt".equals(k))  session.setPromptTemplate(v);
						if ("prompt2".equals(k)) session.setPrompt2Template(v);
					}
				}
			}

			// -o / --outputFile
			if (cmd.hasOption('o'))
			{
				try
				{
					session.openSpool(cmd.getOptionValue('o'));
				}
				catch (IOException ex)
				{
					err.println("Error opening output file '" + cmd.getOptionValue('o') + "': " + ex.getMessage());
					return EXIT_ERROR;
				}
			}

			// --list-profiles
			if (cmd.hasOption("list-profiles"))
			{
				try
				{
					SqlCliMetaCommands.handleProfiles(session);
					return EXIT_OK;
				}
				catch (Exception ex)
				{
					err.println("Error listing profiles: " + ex.getMessage());
					return EXIT_ERROR;
				}
			}

			// Build connection spec
			SqlCliSession.ConnectSpec spec = new SqlCliSession.ConnectSpec();
			if (cmd.hasOption('p')) spec.profile    = cmd.getOptionValue('p');
			if (cmd.hasOption('t')) spec.vendorType = cmd.getOptionValue('t');
			if (cmd.hasOption('S')) spec.server     = cmd.getOptionValue('S');
			if (cmd.hasOption('D')) spec.dbname     = cmd.getOptionValue('D');
			if (cmd.hasOption('u')) spec.jdbcUrl    = cmd.getOptionValue('u');
			if (cmd.hasOption('d')) spec.jdbcDriver = cmd.getOptionValue('d');
			if (cmd.hasOption('U')) spec.user       = cmd.getOptionValue('U');
			if (cmd.hasOption('P'))
			{
				spec.password = cmd.getOptionValue('P');
				spec.passwordExplicitlySet = true;
			}
			// Fallback to DSQUERY only if -U was passed with no other target (isql compatibility)
			if (!spec.hasConnectionTarget() && cmd.hasOption('U'))
			{
				String dsquery = System.getenv(DbxEnvironment.DSQUERY);
				if (StringUtil.hasValue(dsquery))
					spec.server = dsquery;
			}

			SqlCliSession.PasswordPrompter prompter = interactiveTty ? (promptText -> {
				if (System.console() != null)
				{
					char[] chars = System.console().readPassword("%s", promptText);
					return chars == null ? null : new String(chars);
				}
				return null;
			}) : null;

			if (spec.hasConnectionTarget())
			{
				try
				{
					session.connect(spec, prompter);
				}
				catch (Exception ex)
				{
					err.println("Connection failed: " + ex.getMessage());
					_logger.debug("Connection failed stacktrace:", ex);
					return EXIT_USAGE;
				}
			}

			if (cmd.hasOption("autocommit") && session.isConnected())
			{
				try
				{
					session.setAutoCommit(SqlCliMetaCommands.parseBool(cmd.getOptionValue("autocommit"), true));
				}
				catch (Exception ex)
				{
					err.println("Failed to set autocommit: " + ex.getMessage());
					return EXIT_ERROR;
				}
			}

			// Mode 1: -q / --query
			if (cmd.hasOption('q'))
			{
				String sql = cmd.getOptionValue('q');
				int errors = executeScriptText(session, sql, prompter, null);
				return errors > 0 ? EXIT_ERROR : EXIT_OK;
			}

			// Mode 2: -i / --inputFile
			if (cmd.hasOption('i'))
			{
				File file = session.resolveFile(cmd.getOptionValue('i'));
				if (!file.exists())
				{
					err.println("Input file not found: " + file.getAbsolutePath());
					return EXIT_USAGE;
				}
				try
				{
					int errors = executeFile(session, file, prompter, null);
					return errors > 0 ? EXIT_ERROR : EXIT_OK;
				}
				catch (Exception ex)
				{
					err.println("Error executing file '" + file.getAbsolutePath() + "': " + ex.getMessage());
					return EXIT_ERROR;
				}
			}

			// Mode 3: Piped stdin (non-TTY)
			if (!interactiveTty)
			{
				try
				{
					String script = readAll(in);
					int errors = executeScriptText(session, script, null, null);
					return errors > 0 ? EXIT_ERROR : EXIT_OK;
				}
				catch (IOException ex)
				{
					err.println("Error reading stdin: " + ex.getMessage());
					return EXIT_ERROR;
				}
			}

			// Mode 4: Interactive REPL
			SqlCliRepl repl = new SqlCliRepl(session, in, allowJline);
			return repl.run();
		}
	}

	/**
	 * Execute a SQL script file (supports interleaved {@code \} meta-commands and {@code go}-delimited SQL).
	 *
	 * @return number of errors encountered
	 */
	public static int executeFile(
			SqlCliSession session,
			File file,
			SqlCliSession.PasswordPrompter prompter,
			Consumer<SqlScriptExecutor> activeExecutorHook)
	throws IOException
	{
		String content = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
		return executeScriptText(session, content, prompter, activeExecutorHook);
	}

	/**
	 * Execute a script string that may contain interleaved top-level {@code \} meta-commands
	 * and standard SQL batches.
	 *
	 * @return number of errors encountered
	 */
	public static int executeScriptText(
			SqlCliSession session,
			String script,
			SqlCliSession.PasswordPrompter prompter,
			Consumer<SqlScriptExecutor> activeExecutorHook)
	{
		if (StringUtil.isNullOrBlank(script))
			return 0;

		int totalErrors = 0;
		StringBuilder sqlChunk = new StringBuilder();
		String[] lines = script.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);

		for (String line : lines)
		{
			String trimmed = line.trim();
			if (SqlCliMetaCommands.isMetaCommand(trimmed))
			{
				// Flush accumulated SQL before running the meta-command
				if (StringUtil.hasValue(sqlChunk.toString()))
				{
					int errs = executeSqlText(session, sqlChunk.toString(), activeExecutorHook);
					totalErrors += errs;
					sqlChunk.setLength(0);
					if (errs > 0 && session.isAbortOnError())
						return totalErrors;
				}

				SqlCliMetaCommands.Outcome outcome = SqlCliMetaCommands.execute(
						trimmed, session, prompter,
						f -> executeFile(session, f, prompter, activeExecutorHook));
				if (outcome == SqlCliMetaCommands.Outcome.QUIT)
					return totalErrors;
			}
			else
			{
				sqlChunk.append(line).append('\n');
			}
		}

		if (StringUtil.hasValue(sqlChunk.toString()))
		{
			totalErrors += executeSqlText(session, sqlChunk.toString(), activeExecutorHook);
		}

		session.refreshCurrentDatabase();
		return totalErrors;
	}

	/**
	 * Execute pure SQL batches via {@link SqlScriptExecutor} and render results through
	 * {@link SqlCliFormatter}.
	 *
	 * @return error count
	 */
	public static int executeSqlText(
			SqlCliSession session,
			String sqlText,
			Consumer<SqlScriptExecutor> activeExecutorHook)
	{
		if (!session.isConnected())
		{
			session.getErr().println("Error: Not connected to any database.");
			return 1;
		}

		SqlScriptExecutor executor = new SqlScriptExecutor(session.getConnection())
				.setConnectionProvider(session)
				.setDbContextSwitcher(session)
				.setGoTerminator(session.getGoTerminator())
				.setSemiColonMode(session.getSemiColonMode())
				.setAbortOnError(session.isAbortOnError())
				.setQueryTimeout(session.getQueryTimeout())
				.setMaxRows(session.getMaxRows())
				.setCallback(createCallback(session));

		if (activeExecutorHook != null)
			activeExecutorHook.accept(executor);
		try
		{
			SqlScriptExecutor.ExecutionResult res = executor.execute(sqlText);
			return res.getErrorCount();
		}
		finally
		{
			if (activeExecutorHook != null)
				activeExecutorHook.accept(null);
		}
	}

	private static SqlScriptExecutorCallback createCallback(final SqlCliSession session)
	{
		return new SqlScriptExecutorCallback()
		{
			@Override
			public void onBatchExecuteStart(SqlBatchContext ctx)
			{
				if (session.isEchoSql() && !ctx.isPrintSql())
					session.getErr().println(ctx.getSqlText());
			}

			@Override
			public int processResultSet(SqlBatchContext ctx, int resultSetId, ResultSet rs)
			throws Exception
			{
				return SqlCliFormatter.formatResultSet(ctx, resultSetId, rs, session);
			}

			@Override
			public void onReadResultSetEnd(SqlBatchContext ctx, int resultSetId, int rowCount, long readTimeMs)
			{
				boolean showRc = session.isRowCount() || (ctx != null && (ctx.isRowCount() || ctx.isNoData()));
				if (showRc)
				{
					PrintStream target = session.getEffectiveFormat().isMachineFormat() ? session.getErr() : session.getOut();
					target.println("(" + rowCount + (rowCount == 1 ? " row)" : " rows)"));
				}
			}

			@Override
			public void onTableModel(SqlBatchContext ctx, TableModel tableModel)
			{
				try
				{
					SqlCliFormatter.formatTableModel(tableModel, session);
				}
				catch (IOException ex)
				{
					session.getErr().println("Error formatting table output: " + ex.getMessage());
				}
			}

			@Override
			public void onUpdateCount(SqlBatchContext ctx, int rowCount)
			{
				boolean showRc = session.isRowCount() || (ctx != null && (ctx.isRowCount() || ctx.isNoData()));
				if (showRc)
				{
					PrintStream target = session.getEffectiveFormat().isMachineFormat() ? session.getErr() : session.getOut();
					target.println("(" + rowCount + (rowCount == 1 ? " row affected)" : " rows affected)"));
				}
			}

			@Override
			public void onMessage(SqlBatchContext ctx, MessageKind kind, String text)
			{
				if (text == null)
					return;
				switch (kind)
				{
				case SENT_SQL:
					session.getErr().println("-- SQL [batch " + (ctx != null ? ctx.getBatchNumber() : 0) + "]:\n" + text);
					break;
				case FOREACHDB:
					session.getErr().println("=== " + text + " ===");
					break;
				case PRINT:
				case DBMS_OUTPUT:
				case RPC_RET_CODE:
				case RPC_OUT_PARAM:
				case PIPE:
				case INFO:
				default:
					session.getErr().println(text);
					break;
				}
			}

			@Override
			public void onWarningMessage(SqlBatchContext ctx, String formattedMsg, SQLWarning sqlw)
			{
				session.getErr().println(formattedMsg);
			}

			@Override
			public void onErrorMessage(SqlBatchContext ctx, String formattedMsg, SQLException sqlEx)
			{
				session.getErr().println(formattedMsg);
			}

			@Override
			public void onBatchExecuteEnd(SqlBatchContext ctx, long sqlExecTimeMs, long rsReadTimeMs, long totalTimeMs)
			{
				if (session.isTiming() || (ctx != null && ctx.isPrintClientTiming()))
				{
					session.getErr().println("Time: total=" + totalTimeMs + " ms (exec=" + sqlExecTimeMs + " ms, read=" + rsReadTimeMs + " ms)");
				}
			}

			@Override
			public void onCancelled(SqlBatchContext ctx)
			{
				session.getErr().println("Statement cancelled.");
			}
		};
	}

	private static void loadUserDefaults(SqlCliSession session)
	{
		try
		{
			File f = new File(AppDir.getDbxUserHomeDir(true), "sqlwc.properties");
			if (f.exists() && f.isFile())
			{
				Properties props = new Properties();
				try (FileInputStream fis = new FileInputStream(f))
				{
					props.load(fis);
				}
				String p = props.getProperty(PROPKEY_prompt);
				if (StringUtil.hasValue(p)) session.setPromptTemplate(p);
				String p2 = props.getProperty(PROPKEY_prompt2);
				if (StringUtil.hasValue(p2)) session.setPrompt2Template(p2);
				String fmt = props.getProperty(PROPKEY_format);
				if (StringUtil.hasValue(fmt))
				{
					try { session.setFormat(SqlCliFormatter.Format.fromString(fmt)); } catch (IllegalArgumentException ignore) {}
				}
				String go = props.getProperty(PROPKEY_go);
				if (StringUtil.hasValue(go)) session.setGoTerminator(go);
				String sc = props.getProperty(PROPKEY_semicolon);
				if (StringUtil.hasValue(sc))
				{
					try { session.setSemiColonMode(SqlCliMetaCommands.parseSemiColonMode(sc)); } catch (IllegalArgumentException ignore) {}
				}
				String nul = props.getProperty(PROPKEY_null);
				if (nul != null) session.setNullDisplay(nul);
				String timing = props.getProperty(PROPKEY_timing);
				if (StringUtil.hasValue(timing)) session.setTiming(Boolean.parseBoolean(timing));
			}
		}
		catch (Throwable ex)
		{
			_logger.debug("Could not load sqlwc.properties: " + ex.getMessage());
		}

		String envPrompt = System.getenv("SQLWC_PROMPT");
		if (StringUtil.hasValue(envPrompt))
			session.setPromptTemplate(envPrompt);
		String envPrompt2 = System.getenv("SQLWC_PROMPT2");
		if (StringUtil.hasValue(envPrompt2))
			session.setPrompt2Template(envPrompt2);
	}

	private static void applyDebugOptions(String cmdLineDebug, PrintStream out)
	throws NormalExitException
	{
		if (StringUtil.isNullOrBlank(cmdLineDebug))
			return;
		String[] sa = cmdLineDebug.split(",");
		for (String raw : sa)
		{
			String str = raw.trim();
			if (str.equalsIgnoreCase("list"))
			{
				out.println();
				out.println(" Option          Description");
				out.println(" --------------- -------------------------------------------------------------");
				for (Map.Entry<String, String> entry : Debug.getKnownDebugs().entrySet())
					out.println(" " + StringUtil.left(entry.getKey(), 15, true) + " " + entry.getValue());
				out.println();
				throw new NormalExitException("List of debug options");
			}
			else if (str.equalsIgnoreCase("trace"))
			{
				configureStderrLogging(Level.TRACE);
			}
			else if (str.equalsIgnoreCase("debug"))
			{
				configureStderrLogging(Level.DEBUG);
			}
			else if (str.equalsIgnoreCase("warn"))
			{
				configureStderrLogging(Level.WARN);
			}
			else if (str.equalsIgnoreCase("info"))
			{
				configureStderrLogging(Level.INFO);
			}
			else if (StringUtil.hasValue(str))
			{
				Debug.addDebug(str);
				configureStderrLogging(Level.DEBUG);
			}
		}
	}

	private static void ensureConfigurationInitialized()
	{
		if (Configuration.getInstance(Configuration.USER_TEMP) == null)
			Configuration.setInstance(Configuration.USER_TEMP, new Configuration());
		if (Configuration.getInstance(Configuration.USER_CONF) == null)
			Configuration.setInstance(Configuration.USER_CONF, new Configuration());
		if (Configuration.getInstance(Configuration.SYSTEM_CONF) == null)
			Configuration.setInstance(Configuration.SYSTEM_CONF, new Configuration());
	}

	private static void configureStderrLogging(Level level)
	{
		if (_loggingConfigured)
		{
			Configurator.setRootLevel(level);
			return;
		}
		try
		{
			ConfigurationBuilder<BuiltConfiguration> builder = ConfigurationBuilderFactory.newConfigurationBuilder();
			builder.setStatusLevel(Level.ERROR);
			builder.setConfigurationName("SqlWC");

			AppenderComponentBuilder stderrAppender = builder.newAppender("Stderr", "CONSOLE")
					.addAttribute("target", ConsoleAppender.Target.SYSTEM_ERR);
			stderrAppender.add(builder.newLayout("PatternLayout")
					.addAttribute("pattern", "%d{HH:mm:ss.SSS} %-5p %c{1} - %m%n"));
			builder.add(stderrAppender);

			builder.add(builder.newRootLogger(level).add(builder.newAppenderRef("Stderr")));
			Configurator.reconfigure(builder.build());
			_loggingConfigured = true;
		}
		catch (Throwable ignore) {}
	}

	private static String readAll(InputStream in) throws IOException
	{
		StringBuilder sb = new StringBuilder();
		BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
		String line;
		while ((line = br.readLine()) != null)
			sb.append(line).append('\n');
		return sb.toString();
	}

	private static synchronized Options buildCommandLineOptions()
	{
		Options options = new Options();

		options.addOption("h", "help",           false, "Usage information.");
		options.addOption("v", "version",        false, "Display Application and JVM Version.");
		options.addOption("x", "debug",          true,  "Debug options (debug, trace, list, or comma-separated DbxTune debug keys).");

		// Connection options
		options.addOption("p", "profile",        true,  "Connect using a saved ConnectionProfile name (~/.dbxtune/ConnectionProfiles.xml).");
		options.addOption("t", "type",           true,  "DBMS vendor shortcut: ase, sqlserver, postgres, oracle, mysql, mariadb, db2, iq, hana, h2.");
		options.addOption("S", "server",         true,  "Server name (interfaces/sql.ini) or host[:port][/service].");
		options.addOption("D", "dbname",         true,  "Database / schema name.");
		options.addOption("u", "url",            true,  "JDBC URL (alternative to -p or -t/-S).");
		options.addOption("d", "driver",         true,  "JDBC Driver class (auto-guessed from URL when omitted).");
		options.addOption("U", "user",           true,  "Username when connecting to server.");
		options.addOption("P", "passwd",         true,  "Password when connecting to server (null = empty password).");
		options.addOption(Option.builder().longOpt("list-profiles").desc("List saved ConnectionProfiles and exit.").build());

		// Execution & I/O options
		options.addOption("q", "query",          true,  "SQL statement(s) to execute and exit.");
		options.addOption("i", "inputFile",      true,  "SQL script file to execute and exit.");
		options.addOption("o", "outputFile",     true,  "Write query output to file.");
		options.addOption("f", "format",         true,  "Output format: box, table, vertical, csv, tsv, json, jsonl, md, html.");
		options.addOption("g", "go",             true,  "SQL batch terminator string (default: go).");
		options.addOption(Option.builder("V").longOpt("var").hasArg().argName("k=v").desc("Set a ${k} script variable (repeatable).").build());

		options.addOption(Option.builder().longOpt("semicolon").hasArg().optionalArg(true).argName("auto|on|off").desc("Semicolon statement splitting mode (default: auto).").build());
		options.addOption(Option.builder().longOpt("abort-on-error").desc("Stop execution on the first SQL error.").build());
		options.addOption(Option.builder().longOpt("timeout").hasArg().argName("sec").desc("Query timeout in seconds (0 = unlimited).").build());
		options.addOption(Option.builder().longOpt("max-rows").hasArg().argName("N").desc("Maximum rows per result set (0 = unlimited).").build());
		options.addOption(Option.builder().longOpt("null").hasArg().argName("str").desc("String used to display NULL values.").build());
		options.addOption(Option.builder().longOpt("no-headers").desc("Omit column headers.").build());
		options.addOption(Option.builder().longOpt("timing").desc("Print batch execution timing to stderr.").build());
		options.addOption(Option.builder().longOpt("rowcount").hasArg().argName("on|off").desc("Show or hide row counts.").build());
		options.addOption(Option.builder().longOpt("echo-sql").desc("Echo executed SQL batches to stderr.").build());
		options.addOption(Option.builder().longOpt("autocommit").hasArg().argName("on|off").desc("Initial JDBC autocommit setting.").build());
		options.addOption(Option.builder().longOpt("prompt").hasArg().argName("fmt").desc("Interactive sqsh-style prompt template.").build());
		options.addOption(Option.builder().longOpt("prompt2").hasArg().argName("fmt").desc("Continuation line prompt template.").build());
		options.addOption(Option.builder().longOpt("no-color").desc("Disable ANSI colors in prompt.").build());

		return options;
	}

	private static void printHelp(Options options, String errorStr, PrintStream target)
	{
		PrintWriter pw = new PrintWriter(target, true);
		if (StringUtil.hasValue(errorStr))
		{
			pw.println();
			pw.println(errorStr);
			pw.println();
		}

		pw.println("usage: sqlwc [-p <profile> | -t <vendor> -S <host[:port]> | -S <sybaseSrv> | -u <jdbcUrl>]");
		pw.println("             [-U <user>] [-P <passwd>] [-D <dbname>] [-d <jdbcDriver>]");
		pw.println("             [-q <sql> | -i <file>] [-o <outfile>] [-f <format>] [options]");
		pw.println();
		pw.println("Connection options:");
		pw.println("  -p,--profile <name>          Connect using a saved sqlw ConnectionProfile (incl. SSH tunnel)");
		pw.println("  -t,--type <vendor>           DBMS shortcut: ase, sqlserver, postgres, oracle, mysql, mariadb, db2, iq, hana, h2");
		pw.println("  -S,--server <srv|host:port>  Server name (interfaces/sql.ini) or host[:port][/service]");
		pw.println("  -D,--dbname <dbname>         Database / schema name");
		pw.println("  -u,--url <jdbcUrl>           Raw JDBC URL");
		pw.println("  -d,--driver <class>          JDBC driver class (auto-guessed when omitted)");
		pw.println("  -U,--user <user>             Username");
		pw.println("  -P,--passwd <passwd>         Password ('null' = empty; falls back to DBXTUNE_PASSWD, ~/.passwd.enc, TTY prompt)");
		pw.println("     --list-profiles           List saved ConnectionProfiles and exit");
		pw.println();
		pw.println("Execution & formatting options:");
		pw.println("  -q,--query <sql>             Execute SQL statement(s) and exit");
		pw.println("  -i,--inputFile <file>        Execute SQL script file and exit (or pipe SQL via stdin)");
		pw.println("  -o,--outputFile <file>       Write output to file");
		pw.println("  -f,--format <fmt>            box (default), table, vertical, csv, tsv, json, jsonl, md, html");
		pw.println("  -g,--go <term>               SQL batch terminator (default: go)");
		pw.println("  -V,--var <k=v>               Define ${k} variable (repeatable)");
		pw.println("     --semicolon [auto|on|off] Semicolon batch splitting mode (default: auto)");
		pw.println("     --abort-on-error          Stop on first SQL error (exit code 1)");
		pw.println("     --timeout <sec>           Statement timeout in seconds");
		pw.println("     --max-rows <N>            Max rows per result set");
		pw.println("     --null <str>              NULL display string");
		pw.println("     --no-headers              Suppress column headers");
		pw.println("     --timing                  Show execution timing on stderr");
		pw.println("     --rowcount <on|off>       Show or hide row counts");
		pw.println("     --echo-sql                Echo sent SQL to stderr");
		pw.println("     --autocommit <on|off>     Set JDBC autocommit on connect");
		pw.println();
		pw.println("Interactive prompt (sqsh-style):");
		pw.println("     --prompt <fmt>            Default: " + SqlCliPrompt.DEFAULT_PROMPT);
		pw.println("     --prompt2 <fmt>           Optional continuation-line prompt");
		pw.println("     --no-color                Disable ANSI colors");
		pw.println("     Placeholders: ${server} ${DSQUERY} ${database} ${db} ${user} ${profile} ${vendor}");
		pw.println("                   ${spid} ${host} ${lineno} ${histnum} ${tx} ${time} ${color:<name>}");
		pw.println();
		pw.println("General:");
		pw.println("  -h,--help                    Show this help");
		pw.println("  -v,--version                 Show version info");
		pw.println("  -x,--debug <opts>            Debug options (debug, trace, list, or DbxTune debug keys)");
		pw.flush();
	}
}

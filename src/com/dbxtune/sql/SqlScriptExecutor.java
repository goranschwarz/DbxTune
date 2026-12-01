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
package com.dbxtune.sql;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.sql.SqlScriptExecutorCallback.MessageKind;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.SqlServerConnection;
import com.dbxtune.sql.conn.TdsConnection;
import com.dbxtune.sql.pipe.IPipeCommand;
import com.dbxtune.sql.pipe.PipeCommand;
import com.dbxtune.sql.pipe.PipeCommandBcp;
import com.dbxtune.sql.pipe.PipeCommandDiff;
import com.dbxtune.sql.pipe.PipeCommandException;
import com.dbxtune.sql.pipe.PipeCommandGraph;
import com.dbxtune.sql.pipe.PipeCommandGrep;
import com.dbxtune.sql.pipe.PipeCommandToFile;
import com.dbxtune.tools.sqlw.SqlStatementCmdSet;
import com.dbxtune.tools.sqlw.SqlStatementInfo;
import com.dbxtune.tools.sqlw.msg.Message;
import com.dbxtune.utils.AseConnectionUtils;
import com.dbxtune.utils.AseSqlScriptReader;
import com.dbxtune.utils.ConnectionProvider;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.GoSyntaxException;
import com.dbxtune.utils.SqlUtils;
import com.dbxtune.utils.StringUtil;
import com.microsoft.sqlserver.jdbc.ISQLServerMessage;
import com.microsoft.sqlserver.jdbc.ISQLServerMessageHandler;
import com.microsoft.sqlserver.jdbc.SQLServerError;
import com.sybase.jdbcx.SybConnection;
import com.sybase.jdbcx.SybMessageHandler;

/**
 * Headless, callback-driven SQL script execution engine built on top of {@link AseSqlScriptReader}.
 * <p>
 * Splits SQL scripts into batches ({@code go}, vendor alternative {@code /}, optional {@code ;}),
 * handles vendor-specific server messages (Sybase TDS, SQL Server, Oracle/DB2 {@code DBMS_OUTPUT}
 * and {@code ALL_ERRORS}), {@code go} modifiers ({@code go N}, {@code wait}, {@code top},
 * {@code bottom}, {@code nodata}, {@code foreachdb}, {@code keeprs}, {@code skiprs}, {@code rfqi},
 * {@code rnl}, {@code | pipe}), {@code \set} variable substitution, {@code \exec}/\code{\call}/\code{\prep},
 * and thread-safe {@link #cancel()}.
 * <p>
 * All output is delivered via {@link SqlScriptExecutorCallback} without any Swing/AWT dependencies.
 */
public class SqlScriptExecutor
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final String REGEXP_MLC_SLC = "(?:/\\*(?:[^*]|(?:\\*+[^*/]))*\\*+/)|(?:--.*)";
	private static final int    DEFAULT_DBMS_OUTPUT_BUF_SIZE = 1_000_000;

	public enum SemiColonMode
	{
		OFF,
		ON,
		AUTO
	}

	/**
	 * Optional hook for {@code go foreachdb} so callers (such as {@code SqlCliSession})
	 * can switch databases across DBMSs that require reconnecting (Postgres, DB2) as well as
	 * those supporting {@code setCatalog}.
	 */
	public interface DbContextSwitcher
	{
		String getCurrentDb() throws SQLException;
		List<String> listDatabases() throws SQLException;
		DbxConnection switchDb(String dbName) throws SQLException;
	}

	/**
	 * Summary returned by {@link #execute(String)} / {@link #executeFile(File, Charset)}.
	 */
	public static class ExecutionResult
	{
		private final int     _batchCount;
		private final int     _errorCount;
		private final boolean _cancelled;
		private final long    _totalTimeMs;

		public ExecutionResult(int batchCount, int errorCount, boolean cancelled, long totalTimeMs)
		{
			_batchCount  = batchCount;
			_errorCount  = errorCount;
			_cancelled   = cancelled;
			_totalTimeMs = totalTimeMs;
		}

		public int     getBatchCount()  { return _batchCount; }
		public int     getErrorCount()  { return _errorCount; }
		public boolean isCancelled()    { return _cancelled; }
		public long    getTotalTimeMs() { return _totalTimeMs; }
	}

	private DbxConnection             _conn;
	private String                    _dbmsProductName = "";
	private SqlScriptExecutorCallback _callback = new SqlScriptExecutorCallback() {};
	private ConnectionProvider        _connProvider;
	private DbContextSwitcher         _dbContextSwitcher;

	private String        _goTerminator            = AseSqlScriptReader.DEFAULT_sqlBatchTerminator;
	private String        _alternativeGoTerminator = null; // null = auto per vendor
	private SemiColonMode _semiColonMode           = SemiColonMode.AUTO;
	private boolean       _execWithoutGoAtTheEnd   = true;
	private boolean       _abortOnError            = false;
	private int           _queryTimeout            = 0;
	private int           _maxRows                 = 0;
	private int           _fetchSize               = 0;
	private boolean       _sendCommentsOnly        = false;
	private boolean       _enableDbmsOutput        = true;
	private boolean       _dbmsOutputEnabledOnConn = false;
	private boolean       _substituteVariables     = true;
	private boolean       _postgresAutoRollback    = false;

	private final AtomicBoolean _cancelled = new AtomicBoolean(false);
	private volatile Statement  _activeStatement = null;

	public SqlScriptExecutor(DbxConnection conn)
	{
		setConnection(conn);
	}

	public SqlScriptExecutor(DbxConnection conn, SqlScriptExecutorCallback callback)
	{
		setConnection(conn);
		setCallback(callback);
	}

	public SqlScriptExecutor setConnection(DbxConnection conn)
	{
		if (_conn != conn)
			_dbmsOutputEnabledOnConn = false;

		_conn = conn;
		_dbmsProductName = (conn == null) ? "" : conn.getDatabaseProductNameNoThhrow("");
		return this;
	}
	public DbxConnection getConnection() { return _conn; }

	public SqlScriptExecutor setCallback(SqlScriptExecutorCallback callback)
	{
		_callback = (callback != null) ? callback : new SqlScriptExecutorCallback() {};
		return this;
	}
	public SqlScriptExecutorCallback getCallback() { return _callback; }

	public SqlScriptExecutor setConnectionProvider(ConnectionProvider provider) { _connProvider = provider; return this; }
	public SqlScriptExecutor setDbContextSwitcher(DbContextSwitcher switcher)   { _dbContextSwitcher = switcher; return this; }

	public SqlScriptExecutor setGoTerminator(String term)                  { _goTerminator = StringUtil.hasValue(term) ? term : AseSqlScriptReader.DEFAULT_sqlBatchTerminator; return this; }
	public String            getGoTerminator()                             { return _goTerminator; }
	public SqlScriptExecutor setAlternativeGoTerminator(String term)       { _alternativeGoTerminator = term; return this; }
	public SqlScriptExecutor setSemiColonMode(SemiColonMode mode)          { _semiColonMode = (mode != null) ? mode : SemiColonMode.AUTO; return this; }
	public SemiColonMode     getSemiColonMode()                            { return _semiColonMode; }
	public SqlScriptExecutor setExecWithoutGoAtTheEnd(boolean b)           { _execWithoutGoAtTheEnd = b; return this; }
	public SqlScriptExecutor setAbortOnError(boolean b)                    { _abortOnError = b; return this; }
	public boolean           isAbortOnError()                              { return _abortOnError; }
	public SqlScriptExecutor setQueryTimeout(int seconds)                  { _queryTimeout = Math.max(0, seconds); return this; }
	public int               getQueryTimeout()                             { return _queryTimeout; }
	public SqlScriptExecutor setMaxRows(int maxRows)                       { _maxRows = Math.max(0, maxRows); return this; }
	public int               getMaxRows()                                  { return _maxRows; }
	public SqlScriptExecutor setFetchSize(int fetchSize)                   { _fetchSize = Math.max(0, fetchSize); return this; }
	public SqlScriptExecutor setSendCommentsOnly(boolean b)                { _sendCommentsOnly = b; return this; }
	public SqlScriptExecutor setEnableDbmsOutput(boolean b)                { _enableDbmsOutput = b; return this; }
	public SqlScriptExecutor setSubstituteVariables(boolean b)             { _substituteVariables = b; return this; }
	public SqlScriptExecutor setPostgresAutoRollbackOnError(boolean b)     { _postgresAutoRollback = b; return this; }

	/**
	 * Thread-safe cancel of the currently executing SQL statement and remaining batches.
	 */
	public void cancel()
	{
		_cancelled.set(true);
		DbxConnection conn = _conn;
		Statement stmt = _activeStatement;

		try
		{
			if (conn instanceof SybConnection)
			{
				((SybConnection) conn).cancel();
				return;
			}
			if (conn instanceof TdsConnection)
			{
				((TdsConnection) conn).cancel();
				return;
			}
		}
		catch (Throwable ex)
		{
			_logger.debug("Connection-level cancel failed: " + ex);
		}

		if (stmt != null)
		{
			try
			{
				stmt.cancel();
			}
			catch (Throwable ex)
			{
				_logger.debug("Statement.cancel() failed: " + ex);
			}
		}
	}

	public void resetCancel()  { _cancelled.set(false); }
	public boolean isCancelled() { return _cancelled.get(); }

	public ExecutionResult executeFile(File file)
	throws IOException
	{
		return executeFile(file, StandardCharsets.UTF_8);
	}

	public ExecutionResult executeFile(File file, Charset charset)
	throws IOException
	{
		if (file == null)
			throw new IllegalArgumentException("file cannot be null");
		Charset cs = (charset != null) ? charset : StandardCharsets.UTF_8;
		String content = new String(Files.readAllBytes(file.toPath()), cs);
		return execute(content);
	}

	/**
	 * Execute a SQL script string containing one or more batches.
	 */
	public ExecutionResult execute(String sqlScript)
	{
		if (_conn == null)
			throw new IllegalStateException("No active database connection.");

		_cancelled.set(false);
		long scriptStartMs = System.currentTimeMillis();
		int batchCount = 0;
		final int[] errorCount = { 0 };
		boolean stopExecution = false;

		_callback.onScriptExecuteStart();

		// Install vendor message handlers (restored in finally)
		SybMessageHandler savedSybHandler = null;
		boolean installedSybHandler = false;
		boolean installedTdsHandler = false;
		boolean installedMsSqlHandler = false;

		final DbxConnection startConn = _conn;
		if (startConn instanceof SybConnection || startConn instanceof TdsConnection)
		{
			SybMessageHandler sybHandler = new SybMessageHandler()
			{
				@Override
				public SQLException messageHandler(SQLException sqle)
				{
					// Discard RepServer Msg 32 ("Unknown rpc received.")
					if (DbUtils.DB_PROD_NAME_SYBASE_RS.equals(_dbmsProductName) && sqle.getErrorCode() == 32)
						return null;

					if (isSeverityError(sqle))
						errorCount[0]++;

					if (_abortOnError)
						return sqle;

					return AseConnectionUtils.sqlExceptionToWarning(sqle);
				}
			};
			if (startConn instanceof SybConnection)
			{
				savedSybHandler = ((SybConnection) startConn).getSybMessageHandler();
				((SybConnection) startConn).setSybMessageHandler(sybHandler);
				installedSybHandler = true;
			}
			if (startConn instanceof TdsConnection)
			{
				((TdsConnection) startConn).setSybMessageHandler(sybHandler);
				installedTdsHandler = true;
			}
		}

		if (startConn instanceof SqlServerConnection)
		{
			ISQLServerMessageHandler msHandler = new ISQLServerMessageHandler()
			{
				@Override
				public ISQLServerMessage messageHandler(ISQLServerMessage srvMsg)
				{
					if (srvMsg instanceof SQLServerError)
					{
						errorCount[0]++;
						if (_abortOnError)
							return srvMsg;
						return ((SQLServerError) srvMsg).toSQLServerInfoMessage();
					}
					return srvMsg;
				}
			};
			((SqlServerConnection) startConn).setMessageHandler(msHandler);
			installedMsSqlHandler = true;
		}

		// Enable Oracle/DB2 DBMS_OUTPUT if requested
		enableDbmsOutputIfNeeded(_conn);

		ConnectionProvider provider = (_connProvider != null) ? _connProvider : new ConnectionProvider()
		{
			@Override public DbxConnection getConnection()    { return _conn; }
			@Override public DbxConnection getNewConnection(String appname)
			{
				try
				{
					if (_conn != null && _conn.getConnProp() != null)
					{
						com.dbxtune.sql.conn.ConnectionProp cp = _conn.getConnProp().clone();
						if (StringUtil.hasValue(appname))
							cp.setAppName(appname);
						return DbxConnection.connect(null, cp);
					}
				}
				catch (Exception ex)
				{
					_logger.warn("Unable to open secondary connection: " + ex.getMessage());
				}
				return null;
			}
		};

		AseSqlScriptReader sr = new AseSqlScriptReader(sqlScript, _execWithoutGoAtTheEnd, _goTerminator, provider);
		if (shouldEnableSemiColonHack())
			sr.setSemiColonHack(true);

		String altTerm = resolveAlternativeTerminator();
		if (StringUtil.hasValue(altTerm))
			sr.setAlternativeGoTerminator(altTerm);

		try
		{
			for (String rawBatch = sr.getSqlBatchString(); rawBatch != null; rawBatch = sr.getSqlBatchString())
			{
				if (_cancelled.get())
				{
					_callback.onCancelled(null);
					break;
				}
				if (stopExecution)
					break;

				if (StringUtil.isNullOrBlank(rawBatch))
					continue;

				String withoutComments = rawBatch.replaceAll(REGEXP_MLC_SLC, "").trim();
				if (StringUtil.isNullOrBlank(withoutComments) && !_sendCommentsOnly)
					continue;

				batchCount++;
				int batchStartLine = sr.getSqlBatchStartLine() + 1;
				int execTotal = Math.max(1, sr.getMultiExecCount());
				int multiExecWaitMs = Math.max(0, sr.getMultiExecWait());

				// Resolve foreachdb database list if requested
				boolean isForeachDb = sr.hasOption_foreachDb();
				List<String> dbList;
				String savedDbName = null;
				String savedDbVar = null;
				if (isForeachDb)
				{
					List<String> requested = sr.getOption_foreachDb();
					if (requested != null && !requested.isEmpty())
					{
						dbList = requested;
					}
					else
					{
						try
						{
							dbList = listDatabasesForForeach();
						}
						catch (SQLException ex)
						{
							errorCount[0]++;
							SqlBatchContext errCtx = new SqlBatchContext(batchCount, batchStartLine, 1, execTotal, null, rawBatch, rawBatch, sr);
							_callback.onErrorMessage(errCtx, "foreachdb failed to list databases: " + ex.getMessage(), ex);
							if (_abortOnError)
								break;
							continue;
						}
					}
					try { savedDbName = getCurrentDbForForeach(); } catch (SQLException ignore) {}
					savedDbVar = SqlStatementCmdSet.getVariable("dbname");
				}
				else
				{
					dbList = Collections.singletonList(null);
				}

				try
				{
					for (String targetDb : dbList)
					{
						if (_cancelled.get() || stopExecution)
							break;

						if (isForeachDb && StringUtil.hasValue(targetDb))
						{
							SqlBatchContext dbCtx = new SqlBatchContext(batchCount, batchStartLine, 1, execTotal, targetDb, rawBatch, rawBatch, sr);
							_callback.onMessage(dbCtx, MessageKind.FOREACHDB, "Database: " + targetDb);
							try
							{
								switchDbForForeach(targetDb);
								SqlStatementCmdSet.setVariable("dbname", targetDb);
							}
							catch (SQLException ex)
							{
								errorCount[0]++;
								_callback.onErrorMessage(dbCtx, "foreachdb failed to switch to database '" + targetDb + "': " + ex.getMessage(), ex);
								if (_abortOnError)
								{
									stopExecution = true;
									break;
								}
								continue;
							}
						}

						// Apply SQL transformations + variable substitution
						String batchSql = rawBatch;
						if (sr.hasOption_replaceFakeQuotedIdent())
							batchSql = _conn.quotifySqlString(batchSql);
						if (sr.hasOption_replaceNewlines())
							batchSql = batchSql.replace("\\n", "\n");
						if (_substituteVariables)
						{
							final SqlBatchContext varCtx = new SqlBatchContext(batchCount, batchStartLine, 1, execTotal, targetDb, batchSql, rawBatch, sr);
							batchSql = SqlStatementCmdSet.substituteVariables(
									batchSql,
									new String[] { "\\ddlgen ", "\\tabdiff ", "\\dbdiff" },
									msg -> _callback.onMessage(varCtx, MessageKind.INFO, msg));
						}

						for (int execIdx = 1; execIdx <= execTotal; execIdx++)
						{
							if (_cancelled.get())
							{
								_callback.onCancelled(new SqlBatchContext(batchCount, batchStartLine, execIdx, execTotal, targetDb, batchSql, rawBatch, sr));
								stopExecution = true;
								break;
							}

							SqlBatchContext ctx = new SqlBatchContext(batchCount, batchStartLine, execIdx, execTotal, targetDb, batchSql, rawBatch, sr);
							int batchErrors = executeSingleBatch(ctx, errorCount);
							if (batchErrors > 0 && _abortOnError)
							{
								stopExecution = true;
								break;
							}

							// Stop if connection died
							if (!AseConnectionUtils.isConnectionOk(_conn))
							{
								stopExecution = true;
								break;
							}

							if (multiExecWaitMs > 0 && execIdx < execTotal && !_cancelled.get())
							{
								if (!sleepInterruptible(multiExecWaitMs))
								{
									_callback.onCancelled(ctx);
									stopExecution = true;
									break;
								}
							}
						}
					}
				}
				finally
				{
					if (isForeachDb)
					{
						if (StringUtil.hasValue(savedDbName))
						{
							try { switchDbForForeach(savedDbName); } catch (SQLException ignore) {}
						}
						if (savedDbVar != null)
							SqlStatementCmdSet.setVariable("dbname", savedDbVar);
						else
							SqlStatementCmdSet.removeVariable("dbname");
					}
				}
			}
		}
		catch (GoSyntaxException | PipeCommandException ex)
		{
			errorCount[0]++;
			_callback.onErrorMessage(null, ex.getMessage(), new SQLException(ex.getMessage(), ex));
		}
		catch (IOException ex)
		{
			errorCount[0]++;
			_callback.onErrorMessage(null, "Error reading SQL script: " + ex.getMessage(), new SQLException(ex.getMessage(), ex));
		}
		finally
		{
			sr.close();

			if (installedSybHandler && startConn instanceof SybConnection)
				((SybConnection) startConn).setSybMessageHandler(savedSybHandler);
			if (installedTdsHandler && startConn instanceof TdsConnection)
				((TdsConnection) startConn).restoreSybMessageHandler();
			if (installedMsSqlHandler && startConn instanceof SqlServerConnection)
				((SqlServerConnection) startConn).restoreMessageHandler();
		}

		long totalMs = System.currentTimeMillis() - scriptStartMs;
		_callback.onScriptExecuteEnd(totalMs, batchCount, errorCount[0]);
		return new ExecutionResult(batchCount, errorCount[0], _cancelled.get(), totalMs);
	}

	private int executeSingleBatch(SqlBatchContext ctx, int[] totalErrorCount)
	{
		int errorsBefore = totalErrorCount[0];
		long batchStartMs = System.currentTimeMillis();
		long sqlExecMs = 0;
		long rsReadMsSum = 0;

		_callback.onBatchExecuteStart(ctx);

		if (ctx.isPrintSql())
			_callback.onMessage(ctx, MessageKind.SENT_SQL, ctx.getSqlText());

		Statement stmt = null;
		SqlStatementInfo rpcInfo = null;
		try
		{
			String sql = ctx.getSqlText();
			String trimmedNoComments = SqlUtils.removeFirstSqlComments(sql).trim();
			boolean isJdbcExt = isJdbcExtensionCommand(trimmedNoComments);

			if (isJdbcExt)
			{
				rpcInfo = new SqlStatementInfo(_conn, sql, _dbmsProductName, null);
				stmt = rpcInfo.getStatement();
			}
			else
			{
				stmt = _conn.createStatement();
			}

			_activeStatement = stmt;

			if (_queryTimeout > 0)
				stmt.setQueryTimeout(_queryTimeout);
			if (_fetchSize > 0)
			{
				try { stmt.setFetchSize(_fetchSize); } catch (SQLException ignore) {}
			}

			// Set driver-side maxRows only when no streaming endpoint pipe or bottom-N is active
			PipeCommand pipeCmd = ctx.getPipeCommand();
			boolean isEndpointPipe = isEndpointPipeCommand(pipeCmd);
			int effectiveTop = ctx.hasTopRows() ? ctx.getTopRows() : _maxRows;
			if (effectiveTop > 0 && !isEndpointPipe && !ctx.hasBottomRows() && !ctx.isNoData())
			{
				// Request +1 so callers can detect truncation if they want
				try { stmt.setMaxRows(effectiveTop + 1); } catch (SQLException ignore) {}
			}

			long execStart = System.currentTimeMillis();
			boolean hasRs = (rpcInfo != null) ? rpcInfo.execute() : stmt.execute(sql);
			sqlExecMs = System.currentTimeMillis() - execStart;

			int rsCount = 0;
			int rowsAffected = -1;

			do
			{
				drainWarnings(stmt, ctx, totalErrorCount);

				if (hasRs)
				{
					rsCount++;
					ResultSet rs = stmt.getResultSet();
					drainWarnings(stmt, ctx, totalErrorCount);
					drainWarnings(rs, ctx, totalErrorCount);

					if (rs != null)
					{
						try
						{
							if (!ctx.shouldProcessResultSet(rsCount))
							{
								// Skip per keeprs / skiprs
								rs.close();
							}
							else if (pipeCmd != null && pipeCmd.getCmd() instanceof PipeCommandGraph)
							{
								_callback.onMessage(ctx, MessageKind.INFO, "Pipe command 'graph/chart' is GUI-only; displaying result set as text.");
								rsReadMsSum += dispatchResultSet(ctx, rsCount, rs);
							}
							else if (isEndpointPipe)
							{
								rsReadMsSum += executeEndpointPipe(ctx, stmt, rs, pipeCmd);
							}
							else
							{
								rsReadMsSum += dispatchResultSet(ctx, rsCount, rs);
							}
						}
						finally
						{
							try { if (!rs.isClosed()) rs.close(); } catch (Throwable ignore) {}
						}
					}

					drainWarnings(stmt, ctx, totalErrorCount);
					rowsAffected = -1;
				}
				else
				{
					rowsAffected = stmt.getUpdateCount();
					if (rowsAffected >= 0)
						_callback.onUpdateCount(ctx, rowsAffected);
				}

				drainWarnings(stmt, ctx, totalErrorCount);
				hasRs = stmt.getMoreResults();
				drainWarnings(stmt, ctx, totalErrorCount);
			}
			while ((hasRs || rowsAffected != -1) && !_cancelled.get());

			// Handle \exec / \rpc / \call / \prep return codes, out params & Oracle REF CURSOR
			if (rpcInfo != null && !_cancelled.get())
			{
				final int[] rsIdRef = { rsCount };
				final long[] extraRsMs = { 0 };
				rpcInfo.readRpcReturnCodeAndOutputParameters(new SqlStatementInfo.RpcOutputHandler()
				{
					@Override
					public void onReturnCode(int returnStatus)
					{
						_callback.onMessage(ctx, MessageKind.RPC_RET_CODE, "Return status = " + returnStatus);
					}

					@Override
					public void onOutputParam(int paramIndex, Object value, int sqlType)
					{
						_callback.onMessage(ctx, MessageKind.RPC_OUT_PARAM, "Output parameter #" + paramIndex + " = " + (value == null ? "(NULL)" : value));
					}

					@Override
					public void onOracleRefCursor(int paramIndex, ResultSet rs) throws Exception
					{
						if (rs != null)
						{
							try
							{
								rsIdRef[0]++;
								extraRsMs[0] += dispatchResultSet(ctx, rsIdRef[0], rs);
							}
							finally
							{
								try { if (!rs.isClosed()) rs.close(); } catch (Throwable ignore) {}
							}
						}
					}
				});
				rsReadMsSum += extraRsMs[0];
			}

			drainWarnings(stmt, ctx, totalErrorCount);
			drainWarnings(_conn, ctx, totalErrorCount);
		}
		catch (SQLException ex)
		{
			if (_cancelled.get())
			{
				_callback.onCancelled(ctx);
			}
			else
			{
				totalErrorCount[0]++;
				String formatted = formatSqlExceptionChain(ex, ctx);
				_callback.onErrorMessage(ctx, formatted, ex);

				if (DbUtils.isProductName(_dbmsProductName, DbUtils.DB_PROD_NAME_ORACLE))
					drainOracleShowErrors(ctx);

				if (_postgresAutoRollback && DbUtils.isProductName(_dbmsProductName, DbUtils.DB_PROD_NAME_POSTGRES))
				{
					try { if (!_conn.getAutoCommit()) _conn.rollback(); } catch (SQLException ignore) {}
				}
			}
		}
		catch (Exception ex)
		{
			if (_cancelled.get())
			{
				_callback.onCancelled(ctx);
			}
			else
			{
				totalErrorCount[0]++;
				SQLException wrapped = (ex instanceof SQLException) ? (SQLException) ex : new SQLException(ex.getMessage(), ex);
				_callback.onErrorMessage(ctx, ex.getMessage() != null ? ex.getMessage() : ex.toString(), wrapped);
			}
		}
		finally
		{
			_activeStatement = null;
			if (stmt != null)
			{
				try { stmt.close(); } catch (Throwable ignore) {}
			}
			if (rpcInfo != null)
			{
				try { rpcInfo.close(); } catch (Throwable ignore) {}
			}
			// Always drain Oracle/DB2 DBMS_OUTPUT even if batch raised an error
			drainDbmsOutputIfNeeded(ctx);

			long totalBatchMs = System.currentTimeMillis() - batchStartMs;
			_callback.onBatchExecuteEnd(ctx, sqlExecMs, rsReadMsSum, totalBatchMs);
		}

		return totalErrorCount[0] - errorsBefore;
	}

	private long dispatchResultSet(SqlBatchContext ctx, int rsId, ResultSet rs)
	throws Exception
	{
		_callback.onReadResultSetStart(ctx, rsId);
		long t0 = System.currentTimeMillis();
		int rows = _callback.processResultSet(ctx, rsId, rs);
		long elapsed = System.currentTimeMillis() - t0;
		_callback.onReadResultSetEnd(ctx, rsId, rows, elapsed);
		return elapsed;
	}

	private long executeEndpointPipe(SqlBatchContext ctx, Statement stmt, ResultSet rs, PipeCommand pipeCmd)
	throws Exception
	{
		long t0 = System.currentTimeMillis();
		IPipeCommand cmd = pipeCmd.getCmd();
		cmd.setGuiOwner(null);

		try
		{
			cmd.doEndPoint(rs, null);
		}
		catch (Exception ex)
		{
			try { stmt.cancel(); } catch (Throwable ignore) {}
			drainPipeMessages(ctx, cmd);
			throw ex;
		}

		drainPipeMessages(ctx, cmd);

		if (cmd instanceof PipeCommandBcp)
		{
			Integer rowsInserted = (Integer) cmd.getEndPointResult(PipeCommandBcp.rowsInserted);
			if (rowsInserted != null)
				_callback.onUpdateCount(ctx, rowsInserted);

			SQLWarning bcpWarn = (SQLWarning) cmd.getEndPointResult(PipeCommandBcp.sqlWarnings);
			if (bcpWarn != null)
				emitSqlWarnings(bcpWarn, ctx, new int[] { 0 });
		}
		else if (cmd instanceof PipeCommandToFile)
		{
			Integer rowsWritten = (Integer) cmd.getEndPointResult(PipeCommandToFile.rowsWritten);
			if (rowsWritten != null)
				_callback.onUpdateCount(ctx, rowsWritten);

			String msg = (String) cmd.getEndPointResult(PipeCommandToFile.message);
			if (StringUtil.hasValue(msg))
				_callback.onMessage(ctx, MessageKind.PIPE, msg);
		}
		else if (cmd instanceof PipeCommandDiff)
		{
			PipeCommandDiff diff = (PipeCommandDiff) cmd;
			if (diff.hasDiffTableMode())
				_callback.onTableModel(ctx, diff.getDiffTableMode());
		}

		return System.currentTimeMillis() - t0;
	}

	private void drainPipeMessages(SqlBatchContext ctx, IPipeCommand cmd)
	{
		if (cmd == null || !cmd.hasMessages())
			return;
		for (Message m : cmd.getMessages())
			_callback.onMessage(ctx, MessageKind.PIPE, m.toString());
		cmd.clearMessages();
	}

	private static boolean isEndpointPipeCommand(PipeCommand pipeCmd)
	{
		if (pipeCmd == null || pipeCmd.getCmd() == null)
			return false;
		IPipeCommand c = pipeCmd.getCmd();
		return (c instanceof PipeCommandBcp)
		    || (c instanceof PipeCommandToFile)
		    || (c instanceof PipeCommandDiff);
	}

	private static boolean isJdbcExtensionCommand(String sql)
	{
		if (sql == null || !sql.startsWith("\\"))
			return false;
		return sql.startsWith("\\exec ") || sql.startsWith("\\exec\t")
		    || sql.startsWith("\\rpc ")  || sql.startsWith("\\rpc\t")
		    || sql.startsWith("\\call ") || sql.startsWith("\\call\t")
		    || sql.startsWith("\\prep ") || sql.startsWith("\\prep\t");
	}

	private boolean shouldEnableSemiColonHack()
	{
		if (_semiColonMode == SemiColonMode.ON)  return true;
		if (_semiColonMode == SemiColonMode.OFF) return false;
		// AUTO: non-T-SQL vendors where ';' naturally terminates statements
		return _conn != null && _conn.isDatabaseProduct(
				DbUtils.DB_PROD_NAME_ORACLE,
				DbUtils.DB_PROD_NAME_POSTGRES,
				DbUtils.DB_PROD_NAME_MYSQL,
				"MariaDB",
				DbUtils.DB_PROD_NAME_DB2_LUW,
				DbUtils.DB_PROD_NAME_DB2_ZOS,
				DbUtils.DB_PROD_NAME_H2);
	}

	private String resolveAlternativeTerminator()
	{
		if (_alternativeGoTerminator != null)
			return _alternativeGoTerminator;
		if (DbUtils.isProductName(_dbmsProductName, DbUtils.DB_PROD_NAME_ORACLE, DbUtils.DB_PROD_NAME_HANA, DbUtils.DB_PROD_NAME_DB2_LUW))
			return "/";
		return null;
	}

	private void drainWarnings(Statement stmt, SqlBatchContext ctx, int[] errorCount)
	{
		if (stmt == null) return;
		try
		{
			SQLWarning w = stmt.getWarnings();
			if (w != null)
			{
				emitSqlWarnings(w, ctx, errorCount);
				stmt.clearWarnings();
			}
		}
		catch (SQLException ignore) {}
	}

	private void drainWarnings(ResultSet rs, SqlBatchContext ctx, int[] errorCount)
	{
		if (rs == null) return;
		try
		{
			SQLWarning w = rs.getWarnings();
			if (w != null)
			{
				emitSqlWarnings(w, ctx, errorCount);
				rs.clearWarnings();
			}
		}
		catch (SQLException ignore) {}
	}

	private void drainWarnings(Connection conn, SqlBatchContext ctx, int[] errorCount)
	{
		if (conn == null) return;
		try
		{
			SQLWarning w = conn.getWarnings();
			if (w != null)
			{
				emitSqlWarnings(w, ctx, errorCount);
				conn.clearWarnings();
			}
		}
		catch (SQLException ignore) {}
	}

	private void emitSqlWarnings(SQLWarning w, SqlBatchContext ctx, int[] errorCount)
	{
		PipeCommand pipeCmd = (ctx != null) ? ctx.getPipeCommand() : null;

		for (SQLException sqe = w; sqe != null; sqe = sqe.getNextException())
		{
			if ("010P4".equals(sqe.getSQLState()) || "010SL".equals(sqe.getSQLState()))
				continue;

			CommonEedInfo eed = new CommonEedInfo(sqe);
			boolean isSevere = eed.hasEedInfo() && eed.getSeverity() > 10;
			String formatted = formatSingleSqlException(sqe, eed, ctx);
			if (StringUtil.isNullOrBlank(formatted))
				continue;

			// Apply PipeCommandGrep on messages if configured
			if (pipeCmd != null && pipeCmd.isGrep())
			{
				PipeCommandGrep grep = (PipeCommandGrep) pipeCmd.getCmd();
				if (grep.isValidForType(PipeCommandGrep.TYPE_MSG))
				{
					formatted = filterLinesWithGrep(formatted, grep);
					if (StringUtil.isNullOrBlank(formatted))
						continue;
				}
				if (grep.isOptX())
					formatted = "Msg " + sqe.getErrorCode() + ": " + StringUtil.removeLastNewLine(sqe.getMessage());
			}

			if (isSevere)
			{
				// Downgraded error (severity > 10) from Sybase/MSSQL message handler
				_callback.onErrorMessage(ctx, formatted, sqe);
			}
			else if (sqe.getErrorCode() == 0 && (!eed.hasEedInfo() || eed.getSeverity() <= 10))
			{
				_callback.onMessage(ctx, MessageKind.PRINT, formatted);
			}
			else
			{
				SQLWarning asWarn = (sqe instanceof SQLWarning) ? (SQLWarning) sqe : new SQLWarning(sqe.getMessage(), sqe.getSQLState(), sqe.getErrorCode());
				_callback.onWarningMessage(ctx, formatted, asWarn);
			}
		}
	}

	private String formatSqlExceptionChain(SQLException ex, SqlBatchContext ctx)
	{
		StringBuilder sb = new StringBuilder();
		for (SQLException sqe = ex; sqe != null; sqe = sqe.getNextException())
		{
			CommonEedInfo eed = new CommonEedInfo(sqe);
			String part = formatSingleSqlException(sqe, eed, ctx);
			if (StringUtil.hasValue(part))
			{
				if (sb.length() > 0)
					sb.append('\n');
				sb.append(part);
			}
		}
		return sb.toString();
	}

	private String formatSingleSqlException(SQLException sqe, CommonEedInfo eed, SqlBatchContext ctx)
	{
		String msgText = sqe.getMessage() == null ? "" : StringUtil.removeLastNewLine(sqe.getMessage());
		StringBuilder sb = new StringBuilder();

		if (eed != null && eed.hasEedInfo())
		{
			if (eed.getSeverity() > 10)
			{
				sb.append("Msg ").append(sqe.getErrorCode())
				  .append(", Level ").append(eed.getSeverity())
				  .append(", State ").append(eed.getState()).append(":\n");

				boolean first = true;
				if (StringUtil.hasValue(eed.getServerName()))
				{
					sb.append("Server '").append(eed.getServerName()).append("'");
					first = false;
				}
				if (StringUtil.hasValue(eed.getProcedureName()))
				{
					sb.append(first ? "" : ", ").append("Procedure '").append(eed.getProcedureName()).append("'");
					first = false;
				}
				sb.append(first ? "" : ", ").append("Line ").append(eed.getLineNumber());
				if (ctx != null && ctx.getBatchStartLine() > 1)
				{
					int scriptRow = ctx.getBatchStartLine() + Math.max(0, eed.getLineNumber() - 1);
					sb.append(" (script row ").append(scriptRow).append(")");
				}
				sb.append(":\n");
			}
			sb.append(msgText);
		}
		else if (sqe.getErrorCode() == 0 && sqe instanceof SQLWarning)
		{
			sb.append(msgText);
		}
		else
		{
			if (sqe.getErrorCode() != 0 || StringUtil.hasValue(sqe.getSQLState()))
			{
				sb.append("Msg ").append(sqe.getErrorCode())
				  .append(", SQLState ").append(sqe.getSQLState()).append(": ");
			}
			sb.append(msgText);
		}

		return sb.toString();
	}

	private static boolean isSeverityError(SQLException sqle)
	{
		if (sqle == null)
			return false;
		CommonEedInfo eed = new CommonEedInfo(sqle);
		if (eed.hasEedInfo())
			return eed.getSeverity() > 10;
		return !(sqle instanceof SQLWarning);
	}

	private static String filterLinesWithGrep(String text, PipeCommandGrep grep)
	{
		String regex = ".*" + grep.getConfig() + ".*";
		StringBuilder sb = new StringBuilder();
		try (Scanner sc = new Scanner(text))
		{
			while (sc.hasNextLine())
			{
				String line = sc.nextLine();
				boolean match = line.matches(regex);
				if (grep.isOptV())
					match = !match;
				if (match)
				{
					if (sb.length() > 0)
						sb.append('\n');
					sb.append(line);
				}
			}
		}
		return sb.toString();
	}

	private void enableDbmsOutputIfNeeded(DbxConnection conn)
	{
		if (!_enableDbmsOutput || _dbmsOutputEnabledOnConn || conn == null)
			return;
		if (!DbUtils.isProductName(_dbmsProductName, DbUtils.DB_PROD_NAME_ORACLE, DbUtils.DB_PROD_NAME_DB2_LUW))
			return;

		try (CallableStatement cs = conn.prepareCall("{call dbms_output.enable(?)}"))
		{
			cs.setInt(1, DEFAULT_DBMS_OUTPUT_BUF_SIZE);
			cs.execute();
			_dbmsOutputEnabledOnConn = true;
		}
		catch (Exception ex)
		{
			_logger.debug("Could not enable Oracle/DB2 DBMS_OUTPUT: " + ex.getMessage());
		}
	}

	private void drainDbmsOutputIfNeeded(SqlBatchContext ctx)
	{
		if (!_enableDbmsOutput || !_dbmsOutputEnabledOnConn || _conn == null)
			return;
		if (!DbUtils.isProductName(_dbmsProductName, DbUtils.DB_PROD_NAME_ORACLE, DbUtils.DB_PROD_NAME_DB2_LUW))
			return;

		try (CallableStatement cs = _conn.prepareCall("{call dbms_output.get_line(?,?)}"))
		{
			cs.registerOutParameter(1, java.sql.Types.VARCHAR);
			cs.registerOutParameter(2, java.sql.Types.NUMERIC);
			int status;
			do
			{
				cs.execute();
				String line = cs.getString(1);
				status = cs.getInt(2);
				if (status == 0 && line != null)
					_callback.onMessage(ctx, MessageKind.DBMS_OUTPUT, line);
			}
			while (status == 0);
		}
		catch (Exception ex)
		{
			_logger.debug("Could not drain Oracle/DB2 DBMS_OUTPUT: " + ex.getMessage());
		}
	}

	private void drainOracleShowErrors(SqlBatchContext ctx)
	{
		String sql = "select NAME, TYPE, LINE, POSITION, TEXT from USER_ERRORS order by NAME, SEQUENCE";
		try (Statement s = _conn.createStatement(); ResultSet rs = s.executeQuery(sql))
		{
			while (rs.next())
			{
				String msg = rs.getString(2) + " " + rs.getString(1)
						+ " (line " + rs.getInt(3) + ", col " + rs.getInt(4) + "): "
						+ rs.getString(5);
				_callback.onMessage(ctx, MessageKind.INFO, msg);
			}
		}
		catch (SQLException ignore) {}
	}

	private String getCurrentDbForForeach() throws SQLException
	{
		if (_dbContextSwitcher != null)
			return _dbContextSwitcher.getCurrentDb();
		return _conn.getCatalog();
	}

	private List<String> listDatabasesForForeach() throws SQLException
	{
		if (_dbContextSwitcher != null)
			return _dbContextSwitcher.listDatabases();

		List<String> list = new ArrayList<>();
		try (ResultSet rs = _conn.getMetaData().getCatalogs())
		{
			while (rs.next())
			{
				String db = rs.getString(1);
				if (StringUtil.hasValue(db))
					list.add(db.trim());
			}
		}
		return list;
	}

	private void switchDbForForeach(String dbName) throws SQLException
	{
		if (_dbContextSwitcher != null)
		{
			DbxConnection switched = _dbContextSwitcher.switchDb(dbName);
			if (switched != null && switched != _conn)
				setConnection(switched);
			return;
		}
		_conn.setCatalog(dbName);
	}

	private boolean sleepInterruptible(int waitMs)
	{
		long end = System.currentTimeMillis() + waitMs;
		while (System.currentTimeMillis() < end)
		{
			if (_cancelled.get())
				return false;
			long remain = end - System.currentTimeMillis();
			try
			{
				Thread.sleep(Math.min(100, Math.max(1, remain)));
			}
			catch (InterruptedException ex)
			{
				Thread.currentThread().interrupt();
				return false;
			}
		}
		return !_cancelled.get();
	}
}

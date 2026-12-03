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

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;

import javax.swing.table.TableModel;

/**
 * Callback interface invoked by {@link SqlScriptExecutor} as SQL batches, result sets,
 * update counts, warnings, messages, and errors are produced.
 * <p>
 * All methods have default no-op implementations so callers only need to override
 * the events they care about.
 */
public interface SqlScriptExecutorCallback
{
	public enum MessageKind
	{
		INFO,
		PRINT,
		DBMS_OUTPUT,
		PIPE,
		FOREACHDB,
		SENT_SQL,
		RPC_RET_CODE,
		RPC_OUT_PARAM
	}

	default void onScriptExecuteStart() {}
	default void onScriptExecuteEnd(long totalExecTimeMs, int batchCount, int errorCount) {}

	default void onBatchExecuteStart(SqlBatchContext ctx) {}
	default void onBatchExecuteEnd(SqlBatchContext ctx, long sqlExecTimeMs, long rsReadTimeMs, long totalTimeMs) {}

	default void onReadResultSetStart(SqlBatchContext ctx, int resultSetId) {}

	/**
	 * Process an open {@link ResultSet}. Implementations may either buffer into a
	 * {@code ResultSetTableModel} or stream directly to an output writer.
	 *
	 * @return number of rows read from {@code rs}
	 */
	default int processResultSet(SqlBatchContext ctx, int resultSetId, ResultSet rs)
	throws Exception
	{
		int count = 0;
		while (rs.next())
			count++;
		return count;
	}

	default void onReadResultSetEnd(SqlBatchContext ctx, int resultSetId, int rowCount, long readTimeMs) {}

	/**
	 * Optional callback for commands (such as {@code go | diff}) that produce an in-memory {@link TableModel}.
	 */
	default void onTableModel(SqlBatchContext ctx, TableModel tableModel) {}

	default void onUpdateCount(SqlBatchContext ctx, int rowCount) {}

	default void onMessage(SqlBatchContext ctx, MessageKind kind, String text) {}
	default void onWarningMessage(SqlBatchContext ctx, String formattedMsg, SQLWarning sqlw) {}
	default void onErrorMessage(SqlBatchContext ctx, String formattedMsg, SQLException sqlEx) {}
	default void onCancelled(SqlBatchContext ctx) {}
}

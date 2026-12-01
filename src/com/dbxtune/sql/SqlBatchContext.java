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

import java.util.Collections;
import java.util.List;

import com.dbxtune.sql.pipe.PipeCommand;
import com.dbxtune.utils.AseSqlScriptReader;

/**
 * Per-batch metadata and parsed {@code go} options passed from {@link SqlScriptExecutor}
 * to {@link SqlScriptExecutorCallback}.
 */
public class SqlBatchContext
{
	private final int           _batchNumber;
	private final int           _batchStartLine;
	private final int           _execIndex;
	private final int           _execTotal;
	private final String        _dbName;
	private final String        _sqlText;
	private final String        _originSqlText;

	private final int           _topRows;
	private final int           _bottomRows;
	private final boolean       _noData;
	private final boolean       _printSql;
	private final boolean       _printRsi;
	private final boolean       _printClientTiming;
	private final boolean       _rowCount;
	private final boolean       _asPlainText;
	private final List<Integer> _keepRs;
	private final List<Integer> _skipRs;
	private final String        _filterText;
	private final boolean       _replaceFakeQuotedIdent;
	private final boolean       _replaceNewlines;
	private final PipeCommand   _pipeCommand;

	public SqlBatchContext(
			int batchNumber,
			int batchStartLine,
			int execIndex,
			int execTotal,
			String dbName,
			String sqlText,
			String originSqlText,
			AseSqlScriptReader sr)
	{
		_batchNumber    = batchNumber;
		_batchStartLine = batchStartLine;
		_execIndex      = execIndex;
		_execTotal      = execTotal;
		_dbName         = dbName;
		_sqlText        = sqlText;
		_originSqlText  = originSqlText;

		if (sr != null)
		{
			_topRows                = sr.hasOption_topRows()                ? sr.getOption_topRows()    : -1;
			_bottomRows             = sr.hasOption_bottomRows()             ? sr.getOption_bottomRows() : -1;
			_noData                 = sr.hasOption_noData();
			_printSql               = sr.hasOption_printSql();
			_printRsi               = sr.hasOption_printRsi();
			_printClientTiming      = sr.hasOption_printClientTiming();
			_rowCount               = sr.hasOption_rowCount();
			_asPlainText            = sr.hasOption_asPlainText();
			_keepRs                 = sr.hasOption_keepRs()                 ? Collections.unmodifiableList(sr.getOption_keepRs()) : Collections.emptyList();
			_skipRs                 = sr.hasOption_skipRs()                 ? Collections.unmodifiableList(sr.getOption_skipRs()) : Collections.emptyList();
			_filterText             = sr.hasOption_filterText()             ? sr.getOption_filterText() : null;
			_replaceFakeQuotedIdent = sr.hasOption_replaceFakeQuotedIdent();
			_replaceNewlines        = sr.hasOption_replaceNewlines();
			_pipeCommand            = sr.getPipeCmd();
		}
		else
		{
			_topRows                = -1;
			_bottomRows             = -1;
			_noData                 = false;
			_printSql               = false;
			_printRsi               = false;
			_printClientTiming      = false;
			_rowCount               = false;
			_asPlainText            = false;
			_keepRs                 = Collections.emptyList();
			_skipRs                 = Collections.emptyList();
			_filterText             = null;
			_replaceFakeQuotedIdent = false;
			_replaceNewlines        = false;
			_pipeCommand            = null;
		}
	}

	public int           getBatchNumber()            { return _batchNumber; }
	public int           getBatchStartLine()         { return _batchStartLine; }
	public int           getExecIndex()              { return _execIndex; }
	public int           getExecTotal()              { return _execTotal; }
	public String        getDbName()                 { return _dbName; }
	public String        getSqlText()                { return _sqlText; }
	public String        getOriginSqlText()          { return _originSqlText; }

	public int           getTopRows()                { return _topRows; }
	public int           getBottomRows()             { return _bottomRows; }
	public boolean       hasTopRows()                { return _topRows > 0; }
	public boolean       hasBottomRows()             { return _bottomRows > 0; }
	public boolean       isNoData()                  { return _noData; }
	public boolean       isPrintSql()                { return _printSql; }
	public boolean       isPrintRsi()                { return _printRsi; }
	public boolean       isPrintClientTiming()       { return _printClientTiming; }
	public boolean       isRowCount()                { return _rowCount; }
	public boolean       isAsPlainText()             { return _asPlainText; }
	public List<Integer> getKeepRs()                 { return _keepRs; }
	public List<Integer> getSkipRs()                 { return _skipRs; }
	public String        getFilterText()             { return _filterText; }
	public boolean       isReplaceFakeQuotedIdent()  { return _replaceFakeQuotedIdent; }
	public boolean       isReplaceNewlines()         { return _replaceNewlines; }
	public PipeCommand   getPipeCommand()            { return _pipeCommand; }

	/**
	 * Determine whether 1-based result set index {@code rsId} should be processed
	 * according to {@code go keeprs} / {@code go skiprs}.
	 */
	public boolean shouldProcessResultSet(int rsId)
	{
		if (!_keepRs.isEmpty() && !_keepRs.contains(rsId))
			return false;
		if (!_skipRs.isEmpty() && _skipRs.contains(rsId))
			return false;
		return true;
	}
}

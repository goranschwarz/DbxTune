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
package com.dbxtune.pcs.report.content.sqlserver;

import java.io.IOException;
import java.io.Writer;

import com.dbxtune.cm.sqlserver.CmColumnstore;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;

/**
 * Columnstore Health: deleted rows, small rowgroups and CLOSED rowgroups that waited for the tuple mover (origin: CmColumnstore)
 */
public class SqlServerColumnstoreHealth
extends SqlServerAbstract
{
	private ResultSetTableModel _deletedRstm;
	private ResultSetTableModel _smallRgRstm;
	private ResultSetTableModel _closedRgRstm;

	private ResultSetTableModel _dbSummaryRstm;

	private int  _indexCount   = 0;      // number of columnstore indexes in the last sample
	private int  _partitionCount = 0;    // number of rows (index partitions) in the last sample
	private int  _topRows      = 20;
	private int  _deletedPct   = CmColumnstore.SUGGEST_DELETED_PCT;
	private long _minRows      = 1_000_000;
	private int  _closedMinutes = 60;     // list indexes where a CLOSED rowgroup waited longer than this
	private int  _warnMinutes  = CmColumnstore.DEFAULT_alarm_TupleMoverStuckMinutes; // above this: WARNING

	public SqlServerColumnstoreHealth(DailySummaryReportAbstract reportingInstance)
	{
		super(reportingInstance);
	}

	@Override
	public boolean hasMinimalMessageText()
	{
		return false;
	}

	@Override
	public boolean hasShortMessageText()
	{
		return false;
	}

	@Override
	public String getSubject()
	{
		return "Columnstore Health (deleted rows, small rowgroups, tuple mover; origin: CmColumnstore / dm_db_column_store_row_group_physical_stats)";
	}

	@Override
	public String[] getMandatoryTables()
	{
		return new String[] { "CmColumnstore_abs" };
	}

	@Override
	public IssueLevel getIssueLevel()
	{
		if (_closedRgRstm != null && _closedRgRstm.getRowCount() > 0)
		{
			int pos = _closedRgRstm.findColumn("OldestClosedRgMinutes_max");
			for (int r = 0; pos >= 0 && r < _closedRgRstm.getRowCount(); r++)
			{
				Object o = _closedRgRstm.getValueAsObject(r, pos);
				if (o instanceof Number && ((Number)o).longValue() > _warnMinutes)
					return IssueLevel.WARNING;
			}
			return IssueLevel.FYI;
		}
		if (rowCount(_deletedRstm) > 0 || rowCount(_smallRgRstm) > 0)
			return IssueLevel.FYI;

		return IssueLevel.NONE;
	}

	@Override
	public String getIssueReason()
	{
		StringBuilder sb = new StringBuilder();
		if (rowCount(_closedRgRstm) > 0) sb.append(rowCount(_closedRgRstm)).append(" Columnstore index(es) where the tuple mover was behind (closed rowgroups older than ").append(_closedMinutes).append(" minutes). ");
		if (rowCount(_deletedRstm)  > 0) sb.append(rowCount(_deletedRstm) ).append(" Columnstore index(es) with more than ").append(_deletedPct).append("% deleted rows. ");
		if (rowCount(_smallRgRstm)  > 0) sb.append(rowCount(_smallRgRstm) ).append(" Columnstore index(es) with mostly small rowgroups. ");
		return sb.toString().trim();
	}

	@Override
	public String getLlmDigest()
	{
		StringBuilder sb = new StringBuilder();
		llmDigestAdd(sb, "Tuple mover behind", llmDigestRows(_closedRgRstm, 10, "DbName", "TableName", "IndexName", "OldestClosedRgMinutes_max", "ClosedRg_max", "SamplesWithClosedRg"));
		llmDigestAdd(sb, "Deleted rows"      , llmDigestRows(_deletedRstm , 10, "DbName", "TableName", "IndexName", "DeletedPct", "DeletedRows", "TotalRows", "SizeInMb"));
		llmDigestAdd(sb, "Small rowgroups"   , llmDigestRows(_smallRgRstm , 10, "DbName", "TableName", "IndexName", "SmallRgCount", "CompressedRg", "AvgRowsPerCompressedRg", "TrimBulkload", "TrimDictionary", "TrimMemory"));
		return sb.length() == 0 ? null : sb.toString();
	}

	private static int rowCount(ResultSetTableModel rstm)
	{
		return rstm == null ? 0 : rstm.getRowCount();
	}

	@Override
	public void writeMessageText(Writer sb, MessageType messageType)
	throws IOException
	{
		sb.append("Columnstore indexes in the last sample: " + _indexCount + " (" + _partitionCount + " partitions)<br>\n");
		if (_partitionCount == 0 && rowCount(_closedRgRstm) == 0)
		{
			sb.append("No Columnstore indexes found. <br>\n");
			return;
		}

		// Per database overview (always shown, so the section tells what was checked even when everything is OK)
		if (rowCount(_dbSummaryRstm) > 0)
		{
			sb.append("<br>\n");
			sb.append("<b>Columnstore indexes per database</b> (last sample)<br>\n");
			sb.append(getSectionDescriptionHtml(_dbSummaryRstm, true));
			sb.append(toHtmlTable(_dbSummaryRstm));
		}

		sb.append("<br>\n");
		sb.append("<b>Tuple mover behind</b> (CLOSED rowgroups that waited longer than " + _closedMinutes + " minutes during the period)<br>\n");
		writeTable(sb, _closedRgRstm);

		sb.append("<b>Deleted rows</b> (more than " + _deletedPct + "% deleted, at least " + _minRows + " rows, last sample)<br>\n");
		writeTable(sb, _deletedRstm);

		sb.append("<b>Small rowgroups</b> (more than half of the compressed rowgroups have fewer than " + CmColumnstore.SMALL_ROWGROUP_ROWS + " rows, at least " + _minRows + " rows, last sample)<br>\n");
		writeTable(sb, _smallRgRstm);
	}

	private void writeTable(Writer sb, ResultSetTableModel rstm)
	throws IOException
	{
		if (rstm == null || rstm.getRowCount() == 0)
		{
			sb.append("<span style='color:green'>&#x2705; None</span> <br><br>\n");
			return;
		}
		sb.append(getSectionDescriptionHtml(rstm, true));
		sb.append(toHtmlTable(rstm));
		sb.append("<br>\n");
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String prefix = this.getClass().getSimpleName();
		_topRows       = getTopRows();
		_deletedPct    = localConf.getIntProperty (prefix + ".deletedPct"   , _deletedPct);
		_minRows       = localConf.getLongProperty(prefix + ".minRows"      , _minRows);
		_closedMinutes = localConf.getIntProperty (prefix + ".closedMinutes", _closedMinutes);
		_warnMinutes   = localConf.getIntProperty (CmColumnstore.PROPKEY_alarm_TupleMoverStuckMinutes, _warnMinutes);

		// Last sample in the report period (all databases are in the same sample)
		String lastSample = "(select max([SessionSampleTime]) from [CmColumnstore_abs] where 1 = 1 \n" + getReportPeriodSqlWhere() + ")";

		// Number of indexes and partitions (one row per partition) in the last sample
		ResultSetTableModel cnt = executeQuery(conn, "select count(distinct [DbName] || '.' || [SchemaName] || '.' || [TableName] || '.' || [IndexName]), count(*) from [CmColumnstore_abs] where [SessionSampleTime] = " + lastSample, false, "ColumnstoreCount");
		_indexCount     = (cnt != null && cnt.getRowCount() > 0 && cnt.getValueAsObject(0, 0) instanceof Number) ? ((Number)cnt.getValueAsObject(0, 0)).intValue() : 0;
		_partitionCount = (cnt != null && cnt.getRowCount() > 0 && cnt.getValueAsObject(0, 1) instanceof Number) ? ((Number)cnt.getValueAsObject(0, 1)).intValue() : 0;

		//---- Per database overview (last sample)
		String sql = getCmDiffColumnsAsSqlComment("CmColumnstore")
			    + "select \n"
			    + "     [DbName] \n"
			    + "    ,count(distinct [SchemaName] || '.' || [TableName])                     as [Tables] \n"
			    + "    ,count(distinct [SchemaName] || '.' || [TableName] || '.' || [IndexName]) as [Indexes] \n"
			    + "    ,count(*)                                                               as [Partitions] \n"
			    + "    ,sum([SizeInMb])                                                        as [SizeInMb] \n"
			    + "    ,sum([TotalRows])                                                       as [TotalRows] \n"
			    + "    ,sum([DeletedRows])                                                     as [DeletedRows] \n"
			    + "    ,cast(sum([DeletedRows]) * 100.0 / nullif(sum([TotalRows]), 0) as decimal(5,1)) as [DeletedPct] \n"
			    + "    ,sum([DeltaStoreRows])                                                  as [DeltaStoreRows] \n"
			    + "    ,sum([CompressedRg])                                                    as [CompressedRg] \n"
			    + "    ,sum([SmallRgCount])                                                    as [SmallRgCount] \n"
			    + "    ,sum([OpenRg])                                                          as [OpenRg] \n"
			    + "    ,sum([ClosedRg])                                                        as [ClosedRg] \n"
			    + "from [CmColumnstore_abs] \n"
			    + "where [SessionSampleTime] = " + lastSample + " \n"
			    + "group by [DbName] \n"
			    + "order by [SizeInMb] desc \n";
		_dbSummaryRstm = executeQuery(conn, sql, false, "ColumnstoreDbSummary");
		if (_dbSummaryRstm != null)
		{
			_dbSummaryRstm.setHighlightSortColumns("SizeInMb");
			_dbSummaryRstm.setDescription(
					"What was checked: all Columnstore indexes, summed per database. Details per index/partition are in CmColumnstore. <br>" +
					"<b>DeletedPct</b>, <b>SmallRgCount</b> and <b>ClosedRg</b> are the values the checks below look at (per index, not per database). <br>");
		}

		String cols = ""
			    + "     [DbName], [SchemaName], [TableName], [IndexName], [IndexType], [partition_number] \n"
			    + "    ,[SizeInMb], [TotalRows], [DeletedRows], [DeletedPct], [DeltaStoreRows] \n"
			    + "    ,[CompressedRg], [OpenRg], [ClosedRg], [TombstoneRg], [AvgRowsPerCompressedRg], [SmallRgCount] \n"
			    + "    ,[TrimBulkload], [TrimReorg], [TrimDictionary], [TrimMemory], [TrimOther] \n"
			    + "    ,[Suggestion] \n";

		//---- Deleted rows
		sql = getCmDiffColumnsAsSqlComment("CmColumnstore")
			    + "select top " + _topRows + " \n"
			    + cols
			    + "from [CmColumnstore_abs] \n"
			    + "where [SessionSampleTime] = " + lastSample + " \n"
			    + "  and [DeletedPct] >= " + _deletedPct + " \n"
			    + "  and [TotalRows]  >= " + _minRows + " \n"
			    + "order by [DeletedPct] desc \n";
		_deletedRstm = executeQuery(conn, sql, false, "ColumnstoreDeleted");
		if (_deletedRstm != null)
		{
			_deletedRstm.setHighlightSortColumns("DeletedPct");
			_deletedRstm.setDescription(
					"Deleted rows are still in the compressed segments and are read on every scan. <br>" +
					"What to do: <code>ALTER INDEX ... REORGANIZE</code> removes them from rowgroups with many deleted rows (or REBUILD the index/partition). <br>" +
					"Config: <code>" + prefix + ".deletedPct = " + _deletedPct + "</code>, <code>" + prefix + ".minRows = " + _minRows + "</code>, <code>" + getTopRowsPropertyName() + " = " + _topRows + "</code><br>");
		}

		//---- Small rowgroups
		sql = getCmDiffColumnsAsSqlComment("CmColumnstore")
			    + "select top " + _topRows + " \n"
			    + cols
			    + "from [CmColumnstore_abs] \n"
			    + "where [SessionSampleTime] = " + lastSample + " \n"
			    + "  and [CompressedRg] >= 2 \n"
			    + "  and [SmallRgCount] * 2 > [CompressedRg] \n"
			    + "  and [TotalRows]  >= " + _minRows + " \n"
			    + "order by [SmallRgCount] desc \n";
		_smallRgRstm = executeQuery(conn, sql, false, "ColumnstoreSmallRg");
		if (_smallRgRstm != null)
		{
			_smallRgRstm.setHighlightSortColumns("SmallRgCount");
			_smallRgRstm.setDescription(
					"Small rowgroups give worse compression and worse segment elimination (best is 1,048,576 rows per rowgroup). <br>" +
					"The Trim* columns tell why: " +
					"<b>TrimMemory</b> (MEMORY_LIMITATION) = more memory for the index build; " +
					"<b>TrimBulkload</b> (BULKLOAD) = load in bigger batches (at least " + CmColumnstore.SMALL_ROWGROUP_ROWS + " rows); " +
					"<b>TrimDictionary</b> (DICTIONARY_SIZE) = wide strings with many distinct values. <br>" +
					"What to do: <code>ALTER INDEX ... REORGANIZE</code> merges small rowgroups. <br>");
		}

		//---- CLOSED rowgroups (all samples in the period)
		sql = getCmDiffColumnsAsSqlComment("CmColumnstore")
			    + "select top " + _topRows + " \n"
			    + "     [DbName], [SchemaName], [TableName], [IndexName], [partition_number] \n"
			    + "    ,max([OldestClosedRgMinutes])                           as [OldestClosedRgMinutes_max] \n"
			    + "    ,max([ClosedRg])                                        as [ClosedRg_max] \n"
			    + "    ,max([DeltaStoreRows])                                  as [DeltaStoreRows_max] \n"
			    + "    ,sum(CASE WHEN [OldestClosedRgMinutes] > " + _closedMinutes + " THEN 1 ELSE 0 END) as [SamplesWithClosedRg] \n"
			    + "    ,count(*)                                               as [Samples] \n"
			    + "    ,min(CASE WHEN [OldestClosedRgMinutes] > " + _closedMinutes + " THEN [SessionSampleTime] END) as [FirstSeen] \n"
			    + "    ,max(CASE WHEN [OldestClosedRgMinutes] > " + _closedMinutes + " THEN [SessionSampleTime] END) as [LastSeen] \n"
			    + "from [CmColumnstore_abs] \n"
			    + "where 1 = 1 \n"
			    + getReportPeriodSqlWhere()
			    + "group by [DbName], [SchemaName], [TableName], [IndexName], [partition_number] \n"
			    + "having max([OldestClosedRgMinutes]) > " + _closedMinutes + " \n"
			    + "order by 6 desc \n";
		_closedRgRstm = executeQuery(conn, sql, false, "ColumnstoreClosedRg");
		if (_closedRgRstm != null)
		{
			_closedRgRstm.setHighlightSortColumns("OldestClosedRgMinutes_max");
			_closedRgRstm.setDescription(
					"CLOSED rowgroups wait for the <i>tuple mover</i> to compress them, normally within about 5 minutes. Until then the rows are read in row mode (slow). <br>" +
					"If they wait for long, the background tuple mover is behind, blocked or disabled (trace flag 634). <br>" +
					"What to do: <code>ALTER INDEX ... REORGANIZE</code> compresses them. Above " + _warnMinutes + " minutes this section is a WARNING " +
					"(same as the alarm threshold <code>" + CmColumnstore.PROPKEY_alarm_TupleMoverStuckMinutes + "</code>, the alarm itself is off by default: <code>" + CmColumnstore.PROPKEY_alarm_TupleMoverStuck + "</code>). <br>" +
					"Config: <code>" + prefix + ".closedMinutes = " + _closedMinutes + "</code><br>");
		}
	}
}

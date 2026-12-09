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
package com.dbxtune.cm.sqlserver;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import javax.naming.NameNotFoundException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.ICounterController;
import com.dbxtune.IGuiController;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmDescriptionProviderBase;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.sqlserver.AlarmEventColumnstoreTupleMoverStuck;
import com.dbxtune.cache.DbmsObjectIdCache;
import com.dbxtune.cache.DbmsObjectIdCacheSqlServer;
import com.dbxtune.cache.DbmsObjectIdCacheUtils;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSampleCatalogIteratorSqlServer;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.IgnoreSqlWarning;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbxEnvironment;
import com.dbxtune.utils.Ver;

/**
 * Health of each Columnstore index (one row per index and partition), from the rowgroups in 'sys.dm_db_column_store_row_group_physical_stats'
 *
 * @author Goran Schwarz (goran_schwarz@hotmail.com)
 */
public class CmColumnstore
extends CountersModel
{
	private static final Logger  _logger          = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmColumnstore.class.getSimpleName();
	public static final String   SHORT_NAME       = "Columnstore";
	public static final String   HTML_DESC        =
		"<html>" +
		"<p>Health of each <b>Columnstore</b> index (one row per index and partition).</p>" +
		"<p>Made from the rowgroups in <code>sys.dm_db_column_store_row_group_physical_stats</code>, added up per index and partition.</p>" +
		"<ul>" +
		"  <li><b>DeletedPct</b>: deleted rows are still in the compressed segments and are read on every scan. A high value means REORGANIZE (or REBUILD) is needed.</li>" +
		"  <li><b>ClosedRg / OldestClosedRgMinutes</b>: closed rowgroups wait for the <i>tuple mover</i> to compress them. If they stay for long, the tuple mover is behind or stuck.</li>" +
		"  <li><b>DeltaStoreRows</b>: rows that are not compressed yet (read in row mode).</li>" +
		"  <li><b>AvgRowsPerCompressedRg / SmallRgCount / Trim*</b>: rowgroup quality, best is 1,048,576 rows per rowgroup. The Trim* columns tell <i>why</i> rowgroups are small.</li>" +
		"</ul>" +
		"<p>Only SQL Server 2016 and later. Returns no rows if there are no Columnstore indexes.</p>" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_OBJECT_ACCESS;
	public static final String   GUI_ICON_FILE    = "images/" + CM_NAME + ".png";

	public static final long     NEED_SRV_VERSION = Ver.ver(2016);
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {"dm_db_column_store_row_group_physical_stats"};
	public static final String[] NEED_ROLES       = new String[] {"VIEW SERVER STATE", "CONNECT ANY DATABASE"};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final String[] PCT_COLUMNS      = new String[] {};
	public static final String[] DIFF_COLUMNS     = new String[] {
			 "TotalRowsDiff"
			,"DeletedRowsDiff"
	};

	public static final boolean  NEGATIVE_DIFF_COUNTERS_TO_ZERO = false;
	public static final boolean  IS_SYSTEM_CM                   = true;
	public static final int      DEFAULT_POSTPONE_TIME          = 15 * 60; // 15 minutes
	public static final int      DEFAULT_QUERY_TIMEOUT          = CountersModel.DEFAULT_sqlQueryTimeout;

	@Override public int     getDefaultPostponeTime()                 { return DEFAULT_POSTPONE_TIME; }
	@Override public int     getDefaultQueryTimeout()                 { return DEFAULT_QUERY_TIMEOUT; }
	@Override public boolean getDefaultIsNegativeDiffCountersToZero() { return NEGATIVE_DIFF_COUNTERS_TO_ZERO; }
	@Override public Type    getTemplateLevel()                       { return Type.MEDIUM; }

	/** A compressed rowgroup with fewer rows than this is "small" (it's also the bulk load threshold, below it rows go to the delta store) */
	public static final int      SMALL_ROWGROUP_ROWS            = 102400;

	/** Used by the 'Suggestion' column (and the Daily Report): deleted rows above this percent = REORGANIZE/REBUILD */
	public static final int      SUGGEST_DELETED_PCT            = 20;

	/**
	 * FACTORY  method to create the object
	 */
	public static CountersModel create(ICounterController counterController, IGuiController guiController)
	{
		if (guiController != null && guiController.hasGUI())
			guiController.splashWindowProgress("Loading: Counter Model '" + CM_NAME + "'");

		return new CmColumnstore(counterController, guiController);
	}

	public CmColumnstore(ICounterController counterController, IGuiController guiController)
	{
		super(counterController, guiController,
				CM_NAME, GROUP_NAME, /*sql*/null, /*pkList*/null,
				DIFF_COLUMNS, PCT_COLUMNS, MON_TABLES,
				NEED_ROLES, NEED_CONFIG, NEED_SRV_VERSION, NEED_CE_VERSION,
				NEGATIVE_DIFF_COUNTERS_TO_ZERO, IS_SYSTEM_CM, DEFAULT_POSTPONE_TIME);

		setDisplayName(SHORT_NAME);
		setDescription(HTML_DESC);

		setIconFile(GUI_ICON_FILE);

		setShowClearTime(false);

		setCounterController(counterController);
		setGuiController(guiController);

		// The DMV itself (and our aggregates) produce some SQLWarnings... lets ignore them...
		List<IgnoreSqlWarning> ignoreList = new ArrayList<>();
		ignoreList.add( new IgnoreSqlWarning(8625) ); // Msg=8625, Text=The join order has been enforced because a local join hint is used. (from inside dm_db_column_store_row_group_physical_stats)
		ignoreList.add( new IgnoreSqlWarning(8153) ); // Msg=8153, Null value is eliminated by an aggregate or other SET operation. (avg/min of CASE without ELSE)
		setIgnoreSqlWarnings(ignoreList);

		CounterSetTemplates.register(this);
	}


	//------------------------------------------------------------
	// Implementation
	//------------------------------------------------------------

	@Override
	public String[] getDependsOnConfigForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		return NEED_CONFIG;
	}

	@Override
	public List<String> getPkForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		List <String> pkCols = new LinkedList<String>();

		pkCols.add("database_id");
		pkCols.add("object_id");
		pkCols.add("index_id");
		pkCols.add("partition_number");

		return pkCols;
	}

	@Override
	public Map<String, String> getPkRewriteColumns()
	{
		return buildPkRewriteColumns(getPk(),
			"database_id", "DbName",
			"object_id",   "TableName",
			"index_id",    "IndexName");
	}

	/**
	 * Create a special CounterSample, that will iterate over all databases that we will interrogate
	 */
	@Override
	public CounterSample createCounterSample(String name, boolean negativeDiffCountersToZero, String[] diffColumns, CounterSample prevSample)
	{
		// Using DEFAULT_SKIP_DB_LIST: 'master', 'model', 'msdb', 'SSISDB', 'ReportServer', 'ReportServerTempDB'
		return new CounterSampleCatalogIteratorSqlServer(name, negativeDiffCountersToZero, diffColumns, prevSample);
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();

			String cmName = this.getName();
			mtd.addTable(cmName, HTML_DESC);

			mtd.addColumn(cmName, "DbName"                , "<html>Database name</html>");
			mtd.addColumn(cmName, "SchemaName"            , "<html>Schema name</html>");
			mtd.addColumn(cmName, "TableName"             , "<html>Table name</html>");
			mtd.addColumn(cmName, "IndexName"             , "<html>Columnstore index name</html>");
			mtd.addColumn(cmName, "IndexType"             , "<html><b>CCI</b> = Clustered Columnstore Index (the table itself)<br><b>NCCI</b> = Nonclustered Columnstore Index (on a rowstore table)</html>");
			mtd.addColumn(cmName, "database_id"           , "<html>Database ID</html>");
			mtd.addColumn(cmName, "object_id"             , "<html>Table ID</html>");
			mtd.addColumn(cmName, "index_id"              , "<html>Index ID</html>");
			mtd.addColumn(cmName, "partition_number"      , "<html>Partition number (1 = not partitioned)</html>");
			mtd.addColumn(cmName, "SizeInMb"              , "<html>Size of all rowgroups (compressed, open and closed) in MB.<br><b>Formula</b>: sum(size_in_bytes) / 1024 / 1024, tombstones not included</html>");
			mtd.addColumn(cmName, "TotalRows"             , "<html>Rows in the compressed rowgroups and the delta store.<br><b>Formula</b>: sum(total_rows) of OPEN, CLOSED and COMPRESSED rowgroups</html>");
			mtd.addColumn(cmName, "DeletedRows"           , "<html>Rows that are marked as deleted in the compressed rowgroups. They are still in the segments and are read on every scan, until REORGANIZE or REBUILD removes them.<br><b>Formula</b>: sum(deleted_rows) of COMPRESSED rowgroups</html>");
			mtd.addColumn(cmName, "DeletedPct"            , "<html>Percent of the rows in the compressed rowgroups that are deleted.<br>Above " + SUGGEST_DELETED_PCT + "%: consider <code>ALTER INDEX ... REORGANIZE</code> (or REBUILD).<br><b>Formula</b>: DeletedRows / rows in COMPRESSED rowgroups * 100</html>");
			mtd.addColumn(cmName, "DeltaStoreRows"        , "<html>Rows in the delta store (OPEN and CLOSED rowgroups), not compressed yet, they are read in row mode.</html>");
			mtd.addColumn(cmName, "CompressedRg"          , "<html>Number of COMPRESSED rowgroups</html>");
			mtd.addColumn(cmName, "OpenRg"                , "<html>Number of OPEN rowgroups (delta store that takes new rows)</html>");
			mtd.addColumn(cmName, "ClosedRg"              , "<html>Number of CLOSED rowgroups: full delta stores that wait for the <i>tuple mover</i> to compress them.<br>If they stay for long, the tuple mover is behind or stuck.</html>");
			mtd.addColumn(cmName, "TombstoneRg"           , "<html>Number of TOMBSTONE rowgroups: old delta stores that are already compressed, waiting to be removed.</html>");
			mtd.addColumn(cmName, "AvgRowsPerCompressedRg", "<html>Average rows per COMPRESSED rowgroup. Best is 1,048,576.<br>Small rowgroups give worse compression and worse segment elimination, see the Trim* columns for why.</html>");
			mtd.addColumn(cmName, "SmallRgCount"          , "<html>Number of COMPRESSED rowgroups with fewer than " + SMALL_ROWGROUP_ROWS + " rows.<br><code>ALTER INDEX ... REORGANIZE</code> merges small rowgroups.</html>");
			mtd.addColumn(cmName, "OldestClosedRgMinutes" , "<html>Age in minutes of the oldest CLOSED rowgroup (0 = no closed rowgroups).<br>The tuple mover checks every 5 minutes or so, a high value means it's behind or stuck.<br><b>Formula</b>: datediff(minute, min(isnull(closed_time, created_time)), getdate()) for CLOSED rowgroups</html>");
			mtd.addColumn(cmName, "TrimBulkload"          , "<html>Compressed rowgroups that were cut short because the bulk load batch was small (trim_reason BULKLOAD).<br>What to do: load in bigger batches (1,048,576 rows is best, at least " + SMALL_ROWGROUP_ROWS + ").</html>");
			mtd.addColumn(cmName, "TrimReorg"             , "<html>Compressed rowgroups that were cut short by a forced REORGANIZE (trim_reason REORG).</html>");
			mtd.addColumn(cmName, "TrimDictionary"        , "<html>Compressed rowgroups that were cut short because the dictionary got full (trim_reason DICTIONARY_SIZE), usually wide string columns with many distinct values.</html>");
			mtd.addColumn(cmName, "TrimMemory"            , "<html>Compressed rowgroups that were cut short because of memory pressure during the build (trim_reason MEMORY_LIMITATION).<br>What to do: give the index build more memory (memory grant / Resource Governor).</html>");
			mtd.addColumn(cmName, "TrimOther"             , "<html>Compressed rowgroups that were cut short for other reasons (RESIDUAL_ROW_GROUP, STATS_MISMATCH, SPILLOVER, AUTO_MERGE...).</html>");
			mtd.addColumn(cmName, "TotalRowsDiff"         , "<html>Same as TotalRows, as a diff/rate value (rows added per sample).</html>");
			mtd.addColumn(cmName, "DeletedRowsDiff"       , "<html>Same as DeletedRows, as a diff/rate value (rows deleted per sample).</html>");
			mtd.addColumn(cmName, "Suggestion"            , "<html>What to look at, from the values in this row: tuple mover behind, many deleted rows, small rowgroups.</html>");
		}
		catch (NameNotFoundException e)
		{
			_logger.warn("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e);
		}
	}

	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		String DbName     = "    DbName     = db_name(), \n";
		String SchemaName = "    SchemaName = (select sys.schemas.name from sys.objects WITH (READUNCOMMITTED) inner join sys.schemas WITH (READUNCOMMITTED) ON sys.schemas.schema_id = sys.objects.schema_id where sys.objects.object_id = BASE.object_id), \n";
		String TableName  = "    TableName  = (select sys.objects.name from sys.objects WITH (READUNCOMMITTED) where sys.objects.object_id = BASE.object_id), \n";
		String IndexName  = "    IndexName  = (select sys.indexes.name from sys.indexes WITH (READUNCOMMITTED) where sys.indexes.object_id = BASE.object_id and sys.indexes.index_id = BASE.index_id), \n";

		if (DbmsObjectIdCache.hasInstance() && DbmsObjectIdCache.getInstance().isBulkLoadOnStartEnabled())
		{
			DbName     = "    DbName     = convert(varchar(128), ''), /* using DbmsObjectIdCache to do DbxTune cached lookups */ \n";
			SchemaName = "    SchemaName = convert(varchar(128), ''), /* using DbmsObjectIdCache to do DbxTune cached lookups */ \n";
			TableName  = "    TableName  = convert(varchar(128), ''), /* using DbmsObjectIdCache to do DbxTune cached lookups */ \n";
			IndexName  = "    IndexName  = convert(varchar(128), ''), /* using DbmsObjectIdCache to do DbxTune cached lookups */ \n";
		}

		// state: 1=OPEN, 2=CLOSED, 3=COMPRESSED, 4=TOMBSTONE (0=INVISIBLE, being built)
		String sql = ""
			    + "-- Note: Below SQL Statement is executed in every database that is 'online', more or less like: sp_msforeachdb \n"
			    + "-- Note: To enable/disable DbxTune Cached Lookups for ObjectID to name translation is done with property '" + DbmsObjectIdCacheSqlServer.PROPKEY_BulkLoadOnStart + "=true|false'. Current Status=" + (DbmsObjectIdCache.hasInstance() && DbmsObjectIdCache.getInstance().isBulkLoadOnStartEnabled() ? "ENABLED" : "DISABLED") + " \n"
			    + "select /* ${cmCollectorName} */ \n"
			    +      DbName
			    +      SchemaName
			    +      TableName
			    +      IndexName
			    + "    IndexType  = (select convert(varchar(10), CASE WHEN sys.indexes.type = 5 THEN 'CCI' WHEN sys.indexes.type = 6 THEN 'NCCI' ELSE sys.indexes.type_desc END) from sys.indexes WITH (READUNCOMMITTED) where sys.indexes.object_id = BASE.object_id and sys.indexes.index_id = BASE.index_id), \n"
			    + "    BASE.*, \n"
			    + "    Suggestion = convert(varchar(512), '') /* filled in by localCalculation() */ \n"
			    + "from ( \n"
			    + "    select \n"
			    + "         database_id            = convert(int, db_id()) \n"
			    + "        ,object_id \n"
			    + "        ,index_id \n"
			    + "        ,partition_number \n"
			    + "        ,SizeInMb               = convert(decimal(12,1), sum(CASE WHEN state <> 4 THEN convert(bigint, size_in_bytes) ELSE 0 END) / 1048576.0) \n"
			    + "        ,TotalRows              = sum(CASE WHEN state IN (1,2,3) THEN convert(bigint, total_rows)   ELSE 0 END) \n"
			    + "        ,DeletedRows            = sum(CASE WHEN state = 3        THEN convert(bigint, deleted_rows) ELSE 0 END) \n"
			    + "        ,DeletedPct             = convert(decimal(5,1), CASE WHEN sum(CASE WHEN state = 3 THEN convert(bigint, total_rows) ELSE 0 END) = 0 THEN 0 \n"
			    + "                                       ELSE 100.0 * sum(CASE WHEN state = 3 THEN convert(bigint, deleted_rows) ELSE 0 END) / sum(CASE WHEN state = 3 THEN convert(bigint, total_rows) ELSE 0 END) END) \n"
			    + "        ,DeltaStoreRows         = sum(CASE WHEN state IN (1,2)   THEN convert(bigint, total_rows)   ELSE 0 END) \n"
			    + "        ,CompressedRg           = sum(CASE WHEN state = 3 THEN 1 ELSE 0 END) \n"
			    + "        ,OpenRg                 = sum(CASE WHEN state = 1 THEN 1 ELSE 0 END) \n"
			    + "        ,ClosedRg               = sum(CASE WHEN state = 2 THEN 1 ELSE 0 END) \n"
			    + "        ,TombstoneRg            = sum(CASE WHEN state = 4 THEN 1 ELSE 0 END) \n"
			    + "        ,AvgRowsPerCompressedRg = isnull(avg(CASE WHEN state = 3 THEN convert(bigint, total_rows) END), 0) \n"
			    + "        ,SmallRgCount           = sum(CASE WHEN state = 3 AND total_rows < " + SMALL_ROWGROUP_ROWS + " THEN 1 ELSE 0 END) \n"
			    + "        ,OldestClosedRgMinutes  = isnull(datediff(minute, min(CASE WHEN state = 2 THEN isnull(closed_time, created_time) END), getdate()), 0) \n"
			    + "        ,TrimBulkload           = sum(CASE WHEN state = 3 AND trim_reason_desc = 'BULKLOAD'          THEN 1 ELSE 0 END) \n"
			    + "        ,TrimReorg              = sum(CASE WHEN state = 3 AND trim_reason_desc = 'REORG'             THEN 1 ELSE 0 END) \n"
			    + "        ,TrimDictionary         = sum(CASE WHEN state = 3 AND trim_reason_desc = 'DICTIONARY_SIZE'   THEN 1 ELSE 0 END) \n"
			    + "        ,TrimMemory             = sum(CASE WHEN state = 3 AND trim_reason_desc = 'MEMORY_LIMITATION' THEN 1 ELSE 0 END) \n"
			    + "        ,TrimOther              = sum(CASE WHEN state = 3 AND trim_reason_desc NOT IN ('NO_TRIM', 'BULKLOAD', 'REORG', 'DICTIONARY_SIZE', 'MEMORY_LIMITATION') THEN 1 ELSE 0 END) \n"
			    + "        ,TotalRowsDiff          = sum(CASE WHEN state IN (1,2,3) THEN convert(bigint, total_rows)   ELSE 0 END) \n"
			    + "        ,DeletedRowsDiff        = sum(CASE WHEN state = 3        THEN convert(bigint, deleted_rows) ELSE 0 END) \n"
			    + "    from sys.dm_db_column_store_row_group_physical_stats \n"
			    + "    group by object_id, index_id, partition_number \n"
			    + ") BASE \n"
			    + "";

		return sql;
	}

	@Override
	public void localCalculation(CounterSample newSample)
	{
		// Resolve "database_id", "object_id", "index_id" to real names
		if (DbmsObjectIdCache.hasInstance() && DbmsObjectIdCache.getInstance().isBulkLoadOnStartEnabled())
		{
			DbmsObjectIdCacheUtils.localCalculation_DbmsObjectIdFiller(this, newSample,
					"database_id", "object_id", "index_id",             // Source columns to translate into the below columns
					"DbName", "SchemaName", "TableName", "IndexName");  // Target columns for the above source columns
		}

		// Fill in the 'Suggestion' column
		int pos_Suggestion             = newSample.findColumn("Suggestion");
		int pos_ClosedRg               = newSample.findColumn("ClosedRg");
		int pos_OldestClosedRgMinutes  = newSample.findColumn("OldestClosedRgMinutes");
		int pos_DeletedPct             = newSample.findColumn("DeletedPct");
		int pos_DeletedRows            = newSample.findColumn("DeletedRows");
		int pos_CompressedRg           = newSample.findColumn("CompressedRg");
		int pos_SmallRgCount           = newSample.findColumn("SmallRgCount");
		int pos_AvgRowsPerCompressedRg = newSample.findColumn("AvgRowsPerCompressedRg");
		int pos_TrimBulkload           = newSample.findColumn("TrimBulkload");
		int pos_TrimDictionary         = newSample.findColumn("TrimDictionary");
		int pos_TrimMemory             = newSample.findColumn("TrimMemory");

		if (pos_Suggestion < 0 || pos_ClosedRg < 0 || pos_OldestClosedRgMinutes < 0 || pos_DeletedPct < 0 || pos_DeletedRows < 0 || pos_CompressedRg < 0
				|| pos_SmallRgCount < 0 || pos_AvgRowsPerCompressedRg < 0 || pos_TrimBulkload < 0 || pos_TrimDictionary < 0 || pos_TrimMemory < 0)
			return;

		for (int r = 0; r < newSample.getRowCount(); r++)
		{
			long   closedRg               = toLong  (newSample.getValueAt(r, pos_ClosedRg));
			long   oldestClosedRgMinutes  = toLong  (newSample.getValueAt(r, pos_OldestClosedRgMinutes));
			double deletedPct             = toDouble(newSample.getValueAt(r, pos_DeletedPct));
			long   deletedRows            = toLong  (newSample.getValueAt(r, pos_DeletedRows));
			long   compressedRg           = toLong  (newSample.getValueAt(r, pos_CompressedRg));
			long   smallRgCount           = toLong  (newSample.getValueAt(r, pos_SmallRgCount));
			long   avgRowsPerCompressedRg = toLong  (newSample.getValueAt(r, pos_AvgRowsPerCompressedRg));
			long   trimBulkload           = toLong  (newSample.getValueAt(r, pos_TrimBulkload));
			long   trimDictionary         = toLong  (newSample.getValueAt(r, pos_TrimDictionary));
			long   trimMemory             = toLong  (newSample.getValueAt(r, pos_TrimMemory));

			List<String> list = new ArrayList<>();

			// The tuple mover normally compresses a CLOSED rowgroup within ~5 minutes
			if (closedRg > 0 && oldestClosedRgMinutes > 60)
				list.add("Tuple mover behind: " + closedRg + " closed rowgroup(s), oldest " + oldestClosedRgMinutes + " min (ALTER INDEX ... REORGANIZE compresses them)");

			if (deletedPct >= SUGGEST_DELETED_PCT && deletedRows > 0)
				list.add(deletedPct + "% deleted rows (ALTER INDEX ... REORGANIZE, or REBUILD)");

			// More than half of the compressed rowgroups are small
			if (compressedRg >= 2 && smallRgCount * 2 > compressedRg)
			{
				String why = "";
				long max = Math.max(trimBulkload, Math.max(trimDictionary, trimMemory));
				if      (max > 0 && max == trimMemory    ) why = ", mostly MEMORY_LIMITATION: more memory for the index build";
				else if (max > 0 && max == trimBulkload  ) why = ", mostly BULKLOAD: load in bigger batches";
				else if (max > 0 && max == trimDictionary) why = ", mostly DICTIONARY_SIZE: wide strings with many distinct values";

				list.add("Small rowgroups: " + smallRgCount + " of " + compressedRg + ", avg " + avgRowsPerCompressedRg + " rows" + why + " (REORGANIZE merges small rowgroups)");
			}

			newSample.setValueAt(String.join("; ", list), r, pos_Suggestion);
		}
	}

	private static long toLong(Object o)
	{
		return (o instanceof Number) ? ((Number)o).longValue() : 0;
	}

	private static double toDouble(Object o)
	{
		return (o instanceof Number) ? ((Number)o).doubleValue() : 0;
	}


	//------------------------------------------------------------
	// Alarms
	//------------------------------------------------------------

	@Override
	public void sendAlarmRequest()
	{
		if ( ! hasAbsData() )
			return;

		if ( ! AlarmHandler.hasInstance() )
			return;

		AlarmHandler alarmHandler = AlarmHandler.getInstance();

		CountersModel cm = this;

		boolean debugPrint = System.getProperty(DbxEnvironment.SEND_ALARM_REQUEST_DEBUG, "false").equalsIgnoreCase("true");

		//-------------------------------------------------------
		// TupleMoverStuck -- CLOSED rowgroups that has waited too long for the tuple mover (off by default)
		//-------------------------------------------------------
		Configuration conf = Configuration.getCombinedConfiguration();
		if (conf.getBooleanProperty(PROPKEY_alarm_TupleMoverStuck, DEFAULT_alarm_TupleMoverStuck) && isSystemAlarmsForColumnEnabledAndInTimeRange("TupleMoverStuck"))
		{
			int threshold = conf.getIntProperty(PROPKEY_alarm_TupleMoverStuckMinutes, DEFAULT_alarm_TupleMoverStuckMinutes);

			for (int r = 0; r < cm.getAbsRowCount(); r++)
			{
				Long oldestClosedRgMinutes = cm.getAbsValueAsLong(r, "OldestClosedRgMinutes");
				if (oldestClosedRgMinutes == null)
					continue;

				if (debugPrint || _logger.isDebugEnabled())
					System.out.println("##### sendAlarmRequest(" + cm.getName() + "): TupleMoverStuck -- pk='" + cm.getAbsPkValue(r) + "', threshold=" + threshold + ", OldestClosedRgMinutes=" + oldestClosedRgMinutes + ".");

				if (oldestClosedRgMinutes > threshold)
				{
					String dbname     = cm.getAbsString(r, "DbName");
					String schemaName = cm.getAbsString(r, "SchemaName");
					String tableName  = cm.getAbsString(r, "TableName");
					String indexName  = cm.getAbsString(r, "IndexName");
					Long   closedRg   = cm.getAbsValueAsLong(r, "ClosedRg");
					Long   deltaRows  = cm.getAbsValueAsLong(r, "DeltaStoreRows");

					AlarmEvent ae = new AlarmEventColumnstoreTupleMoverStuck(cm, dbname, schemaName, tableName, indexName,
							closedRg == null ? 0 : closedRg, oldestClosedRgMinutes, deltaRows == null ? 0 : deltaRows, threshold);

					// The below is called from AlarmHandler on: Raise, RE-RAISE & CANCEL
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(cm.getPk(), cm.getAbsPkValue(r), threshold)
					{
						// Called on RAISE/RE-RAISE/CANCEL: the row is from when it was (re)raised
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							String rowPk = getRowPk();
							int    rowId = cm.getAbsRowIdForPkValue(rowPk);

							String label = "Columnstore index '" + dbname + "." + schemaName + "." + tableName + "." + indexName + "'";

							if (rowId != -1)
							{
								// Always: (RAISE, RE-RAISE, CANCEL) - Set the extended description
								String extendedDescText = cm.toTextTableString(DATA_ABS, rowId);
								String extendedDescHtml = cm.toHtmlTableString(DATA_ABS, rowId, true, false, false);
								alarmEvent.setExtendedDescription(extendedDescText, extendedDescHtml);

								// Set CANCEL message (values that was found AFTER last raise/re-raise event)
								if (AlarmPhase.CANCEL.equals(phase))
								{
									Long lOldest   = cm.getAbsValueAsLong(rowId, "OldestClosedRgMinutes");
									Long lClosedRg = cm.getAbsValueAsLong(rowId, "ClosedRg");

									String cancelMsg = getAlarmCancelText(label + ": oldest closed rowgroup", toAlarmCancelValue(lOldest) + " minutes (ClosedRg=" + toAlarmCancelValue(lClosedRg) + ")", " minutes");
									alarmEvent.setCancelDescription(cancelMsg);
								}
							}
							else
							{
								if (AlarmPhase.CANCEL.equals(phase))
								{
									alarmEvent.setCancelDescription(getAlarmCancelTextGone(label));
								}
							}
						}
					});

					// Information about how to disable this alarm
					ae.createAlarmOptionsMessage(this, "TupleMoverStuck");

					alarmHandler.addAlarm( ae );
				}
			}
		} // end: TupleMoverStuck
	}

	public static final String  PROPKEY_alarm_TupleMoverStuck        = CM_NAME + ".alarm.system.if.TupleMoverStuck";
	public static final boolean DEFAULT_alarm_TupleMoverStuck        = false;

	public static final String  PROPKEY_alarm_TupleMoverStuckMinutes = CM_NAME + ".alarm.system.if.TupleMoverStuck.OldestClosedRgMinutes.gt";
	public static final int     DEFAULT_alarm_TupleMoverStuckMinutes = 240;

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();

		CmSettingsHelper.Type isAlarmSwitch = CmSettingsHelper.Type.IS_ALARM_SWITCH;

		list.add(new CmSettingsHelper("TupleMoverStuck",                       isAlarmSwitch, PROPKEY_alarm_TupleMoverStuck       , Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_TupleMoverStuck       , DEFAULT_alarm_TupleMoverStuck       ), DEFAULT_alarm_TupleMoverStuck       , "If a Columnstore index has a CLOSED rowgroup that has waited for the tuple mover longer than 'TupleMoverStuck OldestClosedRgMinutes', then send alarm 'AlarmEventColumnstoreTupleMoverStuck'. Off by default." ));
		list.add(new CmSettingsHelper("TupleMoverStuck OldestClosedRgMinutes",                PROPKEY_alarm_TupleMoverStuckMinutes, Integer.class, conf.getIntProperty    (PROPKEY_alarm_TupleMoverStuckMinutes, DEFAULT_alarm_TupleMoverStuckMinutes), DEFAULT_alarm_TupleMoverStuckMinutes, "If 'TupleMoverStuck' is true: the oldest CLOSED rowgroup (column 'OldestClosedRgMinutes') must be older than ## minutes. The tuple mover normally compresses a closed rowgroup within about 5 minutes." ));

		return list;
	}
}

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
package com.dbxtune.cm.postgres;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.naming.NameNotFoundException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.ICounterController;
import com.dbxtune.IGuiController;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSampleCatalogIteratorPostgres;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.cm.postgres.gui.CmPgIndexesPanel;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.gui.TabularCntrPanel;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.utils.Configuration;
import com.dbxtune.pcs.PersistWriterBase;

/**
 * @author Goran Schwarz (goran_schwarz@hotmail.com)
 */
public class CmPgIndexes
extends CountersModel
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmPgIndexes.class.getSimpleName();
	public static final String   SHORT_NAME       = "Index Info";
	public static final String   HTML_DESC        = 
		"<html>" +
		"One row for each index in the current database, showing statistics about accesses to that specific index." +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_OBJECT_ACCESS;
	public static final String   GUI_ICON_FILE    = "images/" + CM_NAME + ".png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {"pg_stat_all_indexes"};
	public static final String[] NEED_ROLES       = new String[] {};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final String[] PCT_COLUMNS      = new String[] {};
	public static final String[] DIFF_COLUMNS     = new String[] {
			"idx_scan",
			"idx_tup_read",
			"idx_tup_fetch"
	};
	
//	RS> Col# Label         JDBC Type Name         Guessed DBMS type Source Table       
//	RS> ---- ------------- ---------------------- ----------------- -------------------
//	RS> 1    relid         java.sql.Types.BIGINT  oid               pg_stat_all_indexes
//	RS> 2    indexrelid    java.sql.Types.BIGINT  oid               pg_stat_all_indexes
//	RS> 3    schemaname    java.sql.Types.VARCHAR name(2147483647)  pg_stat_all_indexes
//	RS> 4    relname       java.sql.Types.VARCHAR name(2147483647)  pg_stat_all_indexes
//	RS> 5    indexrelname  java.sql.Types.VARCHAR name(2147483647)  pg_stat_all_indexes
//	RS> 6    idx_scan      java.sql.Types.BIGINT  int8              pg_stat_all_indexes
//	RS> 7    idx_tup_read  java.sql.Types.BIGINT  int8              pg_stat_all_indexes
//	RS> 8    idx_tup_fetch java.sql.Types.BIGINT  int8              pg_stat_all_indexes
	
	public static final boolean  NEGATIVE_DIFF_COUNTERS_TO_ZERO = true;
	public static final boolean  IS_SYSTEM_CM                   = true;
	public static final int      DEFAULT_POSTPONE_TIME          = 0;
	public static final int      DEFAULT_QUERY_TIMEOUT          = CountersModel.DEFAULT_sqlQueryTimeout;

	@Override public int     getDefaultPostponeTime()                 { return DEFAULT_POSTPONE_TIME; }
	@Override public int     getDefaultQueryTimeout()                 { return DEFAULT_QUERY_TIMEOUT; }
	@Override public boolean getDefaultIsNegativeDiffCountersToZero() { return NEGATIVE_DIFF_COUNTERS_TO_ZERO; }
	@Override public Type    getTemplateLevel()                       { return Type.MEDIUM; }

	/**
	 * FACTORY  method to create the object
	 */
	public static CountersModel create(ICounterController counterController, IGuiController guiController)
	{
		if (guiController != null && guiController.hasGUI())
			guiController.splashWindowProgress("Loading: Counter Model '" + CM_NAME + "'");

		return new CmPgIndexes(counterController, guiController);
	}

	public CmPgIndexes(ICounterController counterController, IGuiController guiController)
	{
		super(counterController, guiController,
				CM_NAME, GROUP_NAME, /*sql*/null, /*pkList*/null, 
				DIFF_COLUMNS, PCT_COLUMNS, MON_TABLES, 
				NEED_ROLES, NEED_CONFIG, NEED_SRV_VERSION, NEED_CE_VERSION, 
				NEGATIVE_DIFF_COUNTERS_TO_ZERO, IS_SYSTEM_CM, DEFAULT_POSTPONE_TIME);

		setDisplayName(SHORT_NAME);
		setDescription(HTML_DESC);

		setIconFile(GUI_ICON_FILE);

		setCounterController(counterController);
		setGuiController(guiController);
		
		addTrendGraphs();
		
		CounterSetTemplates.register(this);
	}


	//------------------------------------------------------------
	// Implementation
	//------------------------------------------------------------
	private static final String  PROP_PREFIX                          = CM_NAME;

	public static final String  PROPKEY_sample_systemTables           = PROP_PREFIX + ".sample.systemTables";
	public static final boolean DEFAULT_sample_systemTables           = false;

	@Override
	protected void registerDefaultValues()
	{
		super.registerDefaultValues();

		Configuration.registerDefaultValue(PROPKEY_sample_systemTables,           DEFAULT_sample_systemTables);
	}
	
	/** Used by the: Create 'Offline Session' Wizard */
	@Override
	public List<CmSettingsHelper> getLocalSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		
		list.add(new CmSettingsHelper("Sample System Tables", PROPKEY_sample_systemTables , Boolean.class, conf.getBooleanProperty(PROPKEY_sample_systemTables  , DEFAULT_sample_systemTables  ), DEFAULT_sample_systemTables, "Sample System Tables" ));

		return list;
	}


	private void addTrendGraphs()
	{
	}

	@Override
	protected TabularCntrPanel createGui()
	{
		return new CmPgIndexesPanel(this);
	}


	@Override
	public List<String[]> getPcsExtraIndexes(int type)
	{
		// Top SQL "Table Information" reads this per table (PostgresAbstract), also on the live day: the same columns as the DSR index
		if (type == PersistWriterBase.DIFF) return Collections.singletonList(new String[] { "dbname", "schemaname", "relname", "indexrelname" });
		if (type == PersistWriterBase.ABS ) return Collections.singletonList(new String[] { "dbname", "schemaname", "relname", "indexrelname", "SessionSampleTime" });
		return Collections.emptyList();
	}

	@Override
	public List<String> getPkForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		List <String> pkCols = new LinkedList<String>();

		pkCols.add("dbname");
		pkCols.add("relid");
		pkCols.add("indexrelid");

		return pkCols;
	}

	@Override
	public Map<String, String> getPkRewriteColumns()
	{
		return buildPkRewriteColumns(getPk(),
			"relid",      "relname",
			"indexrelid", "indexrelname");
	}

	/**
	 * Create a special CounterSample, that will iterate over all databases that we will interrogate
	 */
	@Override
	public CounterSample createCounterSample(String name, boolean negativeDiffCountersToZero, String[] diffColumns, CounterSample prevSample)
	{
		List<String> fallbackDbList = Arrays.asList( new String[]{"postgres"} );
		return new CounterSampleCatalogIteratorPostgres(name, negativeDiffCountersToZero, diffColumns, prevSample, fallbackDbList);
	}

	@Override
	public String getSqlForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		String tabName = "pg_catalog.pg_stat_user_indexes";

		// Sample System Tables
		if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_sample_systemTables, DEFAULT_sample_systemTables))
		{
			tabName = "pg_catalog.pg_stat_all_indexes";
		}

		String sqlOld = "select current_database() as dbname, * from " + tabName;

		// The index size, and if it is unique / a primary key / backs a constraint: for the DSR 'Indexes that are Not Used'
		// (a unique index stops duplicates also when no query uses it). Only columns are added (as gauges: not in DIFF_COLUMNS).
		// pg_relation_size() is a file size lookup (as pg_total_relation_size() in CmPgTables), it returns NULL for an index that was just dropped.
		String sql = ""
			    + "select \n"
			    + "     current_database() as dbname \n"
			    + "    ,s.* \n"
			    + "    ,pg_relation_size(s.indexrelid) / 1024 as size_kb \n"
			    + "    ,x.indisunique  as is_unique \n"
			    + "    ,x.indisprimary as is_primary \n"
			    + "    ,exists (select 1 from pg_catalog.pg_constraint c where c.conindid = s.indexrelid and c.contype in ('p', 'u', 'x')) as is_constraint \n"
			    + "from " + tabName + " s \n"
			    + "join pg_catalog.pg_index x on x.indexrelid = s.indexrelid \n"
			    + "";

		// Dry-run the new SQL (a fork may not have the catalog columns): fall back to the old SQL
		if (conn != null && ! PostgresCmUtils.canExecute(conn, "select * from (" + sql + ") x where 1=2"))
		{
			_logger.warn(CM_NAME + ": The SQL with index size and uniqueness failed, the SQL without them is used.");
			return sqlOld;
		}
		return sql;
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		try
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			for (String tabname : new String[] {"pg_stat_user_indexes", "pg_stat_all_indexes"})
			{
				mtd.addColumn(tabname, "size_kb"      , "<html>Size of the index, in KB: <code>pg_relation_size(indexrelid) / 1024</code></html>");
				mtd.addColumn(tabname, "is_unique"    , "<html>A unique index (pg_index.indisunique): it stops duplicates, also when no query uses it.</html>");
				mtd.addColumn(tabname, "is_primary"   , "<html>The index of the primary key (pg_index.indisprimary).</html>");
				mtd.addColumn(tabname, "is_constraint", "<html>The index backs a constraint: primary key, unique or exclusion (pg_constraint.conindid). Drop the constraint, not the index.</html>");
			}
		}
		catch (NameNotFoundException e)
		{
			_logger.warn("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e);
		}
	}
}

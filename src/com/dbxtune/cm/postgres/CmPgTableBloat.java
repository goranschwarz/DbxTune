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
import java.util.List;

import javax.naming.NameNotFoundException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.ICounterController;
import com.dbxtune.IGuiController;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmDescriptionProviderBase;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.postgres.AlarmEventPgTableBloat;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CounterSample;
import com.dbxtune.cm.CounterSampleCatalogIteratorPostgres;
import com.dbxtune.cm.CounterSetTemplates;
import com.dbxtune.cm.CounterSetTemplates.Type;
import com.dbxtune.config.dict.MonTablesDictionary;
import com.dbxtune.config.dict.MonTablesDictionaryManager;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.conn.info.DbmsVersionInfo;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

/**
 * @author Goran Schwarz (goran_schwarz@hotmail.com)
 */
public class CmPgTableBloat
extends CountersModel
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());
	private static final long    serialVersionUID = 1L;

	public static final String   CM_NAME          = CmPgTableBloat.class.getSimpleName();
	public static final String   SHORT_NAME       = "Table Bloat";
	public static final String   HTML_DESC        = 
		"<html>" +
		"Show estimated BLOAT on TABLES and B-Tree INDEXES (from pg_stats + pg_class, zero heap/index disk I/O)" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_OBJECT_ACCESS;
	public static final String   GUI_ICON_FILE    = "images/" + CM_NAME + ".png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {CM_NAME};
	public static final String[] NEED_ROLES       = new String[] {};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final String[] PCT_COLUMNS      = new String[] {"bloat_pct"};
	public static final String[] DIFF_COLUMNS     = new String[] {};

	public static final boolean  NEGATIVE_DIFF_COUNTERS_TO_ZERO = true;
	public static final boolean  IS_SYSTEM_CM                   = true;
	public static final int      DEFAULT_POSTPONE_TIME          = 600; // every 10 minute (fast catalog-only query)
	public static final int      DEFAULT_QUERY_TIMEOUT          = CountersModel.DEFAULT_sqlQueryTimeout;

	@Override public int     getDefaultPostponeTime()                 { return DEFAULT_POSTPONE_TIME; }
//	@Override public int     getDefaultQueryTimeout()                 { return DEFAULT_QUERY_TIMEOUT; } // 10 seconds is the default
	@Override public int     getDefaultQueryTimeout()                 { return DEFAULT_QUERY_TIMEOUT; }
	@Override public boolean getDefaultIsNegativeDiffCountersToZero() { return NEGATIVE_DIFF_COUNTERS_TO_ZERO; }
	@Override public Type    getTemplateLevel()                       { return Type.LARGE; }

	/**
	 * FACTORY  method to create the object
	 */
	public static CountersModel create(ICounterController counterController, IGuiController guiController)
	{
		if (guiController != null && guiController.hasGUI())
			guiController.splashWindowProgress("Loading: Counter Model '" + CM_NAME + "'");

		return new CmPgTableBloat(counterController, guiController);
	}

	public CmPgTableBloat(ICounterController counterController, IGuiController guiController)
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
	
//	@Override
//	protected TabularCntrPanel createGui()
//	{
//		return new CmActiveStatementsPanel(this);
//	}
	
	@Override
	public List<String> getPkForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		List <String> pkCols = new LinkedList<String>();

		pkCols.add("dbname");
		pkCols.add("schemaname");
		pkCols.add("relation_type");
		pkCols.add("object_name");

		return pkCols;
	}

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		String name = CM_NAME;
		try 
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addTable(name, CM_NAME);
			
			mtd.addColumn(name, "dbname",           "<html>Name of the database</html>");
			mtd.addColumn(name, "schemaname",       "<html>Schema of the table/index</html>");
			mtd.addColumn(name, "tablename",        "<html>The table name (for indexes, the table the index belongs to)</html>");
			mtd.addColumn(name, "object_name",      "<html>The table name (when relation_type='table') or index name (when relation_type='index')</html>");
			mtd.addColumn(name, "relation_type",    "<html>Object type: <code>table</code> or <code>index</code> (B-Tree)</html>");
			mtd.addColumn(name, "real_size_mb",     "<html>Current size of the table (heap + TOAST) or B-Tree index in MB (from <code>pg_class.relpages</code>)</html>");
			mtd.addColumn(name, "fillfactor",       "<html>The fillfactor of the table (default 100) or B-Tree index (default 90)</html>");
			mtd.addColumn(name, "bloat_size_mb",    "<html>Estimated bloat in MB (excluding space kept on purpose by fillfactor). NULL when <code>missing_stats</code> is true.</html>");
			mtd.addColumn(name, "bloat_pct",        "<html>Estimated percentage of <code>real_size_mb</code> that is bloat. NULL when <code>missing_stats</code> is true.</html>");
			mtd.addColumn(name, "dead_tuples",      "<html>Estimated dead rows in the table (<code>pg_stat_all_tables.n_dead_tup</code>)</html>");
			mtd.addColumn(name, "last_autovacuum",  "<html>Last time the table was vacuumed by autovacuum (<code>pg_stat_all_tables.last_autovacuum</code>)</html>");
			mtd.addColumn(name, "last_autoanalyze", "<html>Last time the table was analyzed by autovacuum (<code>pg_stat_all_tables.last_autoanalyze</code>)</html>");
			mtd.addColumn(name, "reloptions",       "<html>Table/index level options, e.g. <code>autovacuum_vacuum_scale_factor=0.01</code>, <code>fillfactor=80</code> (<code>pg_class.reloptions</code>)</html>");
			mtd.addColumn(name, "missing_stats",    "<html>True when one or more columns have no statistics in <code>pg_stats</code> (<code>bloat_size_mb</code> and <code>bloat_pct</code> are then NULL).<br>"
			                                      + "<b>If every row is <code>true</code>:</b> the monitoring login is missing the <code>pg_read_all_data</code> role "
			                                      + "(<code>pg_stats</code> only shows columns the login may SELECT, and <code>pg_monitor</code> alone cannot).<br>"
			                                      + "<b>Fix (Postgres 14+):</b> <code>GRANT pg_read_all_data TO &lt;monitor_user&gt;;</code><br>"
			                                      + "If only a few rows are <code>true</code>, run <code>ANALYZE</code> on those tables (or a column has a type without statistics, e.g. <code>name</code>).</html>");
		}
		catch (NameNotFoundException e) 
		{
			_logger.warn("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e); 
		}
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
		//-----------------------------------------------------------------------------------------------------
		// Catalog-only bloat estimation for TABLES and B-Tree INDEXES (zero heap/index disk I/O).
		// Reads pg_class + pg_attribute + pg_stats + pg_stat_all_tables.
		// NOTE: pg_stats only shows columns the login may SELECT (on PG 14+: GRANT pg_read_all_data TO <user>;).
		// When statistics are missing for any column (missing_stats = true), bloat_size_mb and bloat_pct return NULL.
		//-----------------------------------------------------------------------------------------------------
		Configuration conf = Configuration.getCombinedConfiguration();
		long minSizeMb    = conf.getLongProperty(PROPKEY_minSizeMb, DEFAULT_minSizeMb);
		long minSizeBytes = Math.max(minSizeMb, 0L) * 1024L * 1024L;

		String sql = ""
			    + "WITH constants AS ( \n"
			    + "  SELECT \n"
			    + "    current_setting('block_size')::numeric AS bs, \n"
			    + "    CASE WHEN version() ~ 'mingw32|64-bit|x86_64|ppc64|ia64|amd64' THEN 8 ELSE 4 END AS ma, \n"
			    + "    24 AS page_hdr \n"
			    + "), \n"
			    + "-- 1. TABLE BLOAT CALCULATION \n"
			    + "table_stats AS ( \n"
			    + "  SELECT \n"
			    + "    tbl.oid AS relid, \n"
			    + "    ns.nspname AS schemaname, \n"
			    + "    tbl.relname AS tablename, \n"
			    + "    tbl.relname AS object_name, \n"
			    + "    'table'::varchar(10) AS relation_type, \n"
			    + "    greatest(tbl.reltuples, 0) AS reltuples, \n"
			    + "    tbl.relpages AS heappages, \n"
			    + "    coalesce(toast.relpages, 0) AS toastpages, \n"
			    + "    greatest(coalesce(toast.reltuples, 0), 0) AS toasttuples, \n"
			    + "    coalesce(substring(array_to_string(tbl.reloptions, ' ') FROM 'fillfactor=([0-9]+)')::smallint, 100) AS fillfactor, \n"
			    + "    c.bs, \n"
			    + "    c.ma, \n"
			    + "    c.page_hdr, \n"
			    + "    23 + CASE WHEN MAX(coalesce(s.null_frac, 0)) > 0 THEN (7 + count(att.attname)) / 8 ELSE 0 END AS tpl_hdr_size, \n"
			    + "    sum((1 - coalesce(s.null_frac, 0)) * coalesce(s.avg_width, 0)) AS tpl_data_size, \n"
			    + "    bool_or(att.atttypid = 'pg_catalog.name'::regtype) \n"
			    + "      OR count(att.attname) <> count(s.attname) AS missing_stats, \n"
			    + "    st.n_dead_tup AS dead_tuples, \n"
			    + "    st.last_autovacuum, \n"
			    + "    st.last_autoanalyze, \n"
			    + "    array_to_string(tbl.reloptions, ', ') AS reloptions \n"
			    + "  FROM pg_attribute AS att \n"
			    + "    CROSS JOIN constants AS c \n"
			    + "    JOIN pg_class AS tbl ON att.attrelid = tbl.oid \n"
			    + "    JOIN pg_namespace AS ns ON ns.oid = tbl.relnamespace \n"
			    + "    LEFT JOIN pg_stat_all_tables AS st ON st.relid = tbl.oid \n"
			    + "    LEFT JOIN pg_stats AS s ON s.schemaname = ns.nspname \n"
			    + "      AND s.tablename = tbl.relname AND s.inherited = false AND s.attname = att.attname \n"
			    + "    LEFT JOIN pg_class AS toast ON tbl.reltoastrelid = toast.oid \n"
			    + "  WHERE NOT att.attisdropped \n"
			    + "    AND att.attnum > 0 \n"
			    + "    AND tbl.relkind IN ('r', 'm') \n"
			    + "    AND ns.nspname NOT IN ('pg_catalog', 'information_schema', 'pg_toast') \n"
			    + "    AND ns.nspname NOT LIKE 'pg_temp_%' \n"
			    + "  GROUP BY 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 17, 18, 19, 20 \n"
			    + "), \n"
			    + "table_bloat AS ( \n"
			    + "  SELECT \n"
			    + "    schemaname, \n"
			    + "    tablename, \n"
			    + "    object_name, \n"
			    + "    relation_type, \n"
			    + "    (heappages + toastpages) AS real_pages, \n"
			    + "    ceil(reltuples / ((bs - page_hdr) * fillfactor / (tpl_size * 100.0))) + ceil(toasttuples / 4.0) AS est_pages_ff, \n"
			    + "    fillfactor, \n"
			    + "    bs, \n"
			    + "    missing_stats, \n"
			    + "    dead_tuples, \n"
			    + "    last_autovacuum, \n"
			    + "    last_autoanalyze, \n"
			    + "    reloptions \n"
			    + "  FROM ( \n"
			    + "    SELECT \n"
			    + "      *, \n"
			    + "      ( 4 + tpl_hdr_size + tpl_data_size + (2 * ma) \n"
			    + "        - CASE WHEN tpl_hdr_size % ma = 0 THEN ma ELSE tpl_hdr_size % ma END \n"
			    + "        - CASE WHEN ceil(tpl_data_size)::int % ma = 0 THEN ma ELSE ceil(tpl_data_size)::int % ma END \n"
			    + "      ) AS tpl_size \n"
			    + "    FROM table_stats \n"
			    + "  ) t \n"
			    + "), \n"
			    + "-- 2. B-TREE INDEX BLOAT CALCULATION \n"
			    + "index_stats AS ( \n"
			    + "  SELECT \n"
			    + "    ns.nspname AS schemaname, \n"
			    + "    tbl.relname AS tablename, \n"
			    + "    idx.relname AS object_name, \n"
			    + "    'index'::varchar(10) AS relation_type, \n"
			    + "    greatest(idx.reltuples, 0) AS reltuples, \n"
			    + "    idx.relpages AS real_pages, \n"
			    + "    coalesce(substring(array_to_string(idx.reloptions, ' ') FROM 'fillfactor=([0-9]+)')::smallint, 90) AS fillfactor, \n"
			    + "    c.bs, \n"
			    + "    c.ma, \n"
			    + "    c.page_hdr, \n"
			    + "    16 AS special_size, \n"
			    + "    8 AS index_tuple_hdr, \n"
			    + "    CASE WHEN max(coalesce(s_tbl.null_frac, s_idx.null_frac, 0)) = 0 \n"
			    + "         THEN 0 \n"
			    + "         ELSE (7 + count(att.attname)) / 8 \n"
			    + "    END AS null_bitmap_size, \n"
			    + "    sum((1 - coalesce(s_tbl.null_frac, s_idx.null_frac, 0)) * coalesce(s_tbl.avg_width, s_idx.avg_width, 0)) AS data_width, \n"
			    + "    bool_or(att.atttypid = 'pg_catalog.name'::regtype) \n"
			    + "      OR count(att.attname) <> count(coalesce(s_tbl.attname, s_idx.attname)) AS missing_stats, \n"
			    + "    st.n_dead_tup AS dead_tuples, \n"
			    + "    st.last_autovacuum, \n"
			    + "    st.last_autoanalyze, \n"
			    + "    array_to_string(idx.reloptions, ', ') AS reloptions \n"
			    + "  FROM pg_index AS ix \n"
			    + "    CROSS JOIN constants AS c \n"
			    + "    JOIN pg_class AS idx ON idx.oid = ix.indexrelid \n"
			    + "    JOIN pg_class AS tbl ON tbl.oid = ix.indrelid \n"
			    + "    JOIN pg_namespace AS ns ON ns.oid = idx.relnamespace \n"
			    + "    JOIN pg_am AS am ON am.oid = idx.relam \n"
			    + "    LEFT JOIN pg_stat_all_tables AS st ON st.relid = tbl.oid \n"
			    + "    JOIN pg_attribute AS att ON att.attrelid = idx.oid AND att.attnum > 0 AND NOT att.attisdropped \n"
			    + "    LEFT JOIN pg_attribute AS tbl_att ON tbl_att.attrelid = tbl.oid AND tbl_att.attnum = ix.indkey[att.attnum - 1] \n"
			    + "    LEFT JOIN pg_stats AS s_tbl ON s_tbl.schemaname = ns.nspname \n"
			    + "      AND s_tbl.tablename = tbl.relname AND s_tbl.inherited = false AND s_tbl.attname = tbl_att.attname \n"
			    + "    LEFT JOIN pg_stats AS s_idx ON ix.indkey[att.attnum - 1] = 0 AND s_idx.schemaname = ns.nspname \n"
			    + "      AND s_idx.tablename = idx.relname AND s_idx.inherited = false AND s_idx.attname = att.attname \n"
			    + "  WHERE am.amname = 'btree' \n"
			    + "    AND idx.relpages > 0 \n"
			    + "    AND ns.nspname NOT IN ('pg_catalog', 'information_schema', 'pg_toast') \n"
			    + "    AND ns.nspname NOT LIKE 'pg_temp_%' \n"
			    + "  GROUP BY 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 16, 17, 18, 19 \n"
			    + "), \n"
			    + "index_bloat AS ( \n"
			    + "  SELECT \n"
			    + "    schemaname, \n"
			    + "    tablename, \n"
			    + "    object_name, \n"
			    + "    relation_type, \n"
			    + "    real_pages, \n"
			    + "    ceil(reltuples / ((bs - page_hdr - special_size) * fillfactor / (idx_tpl_size * 100.0))) AS est_pages_ff, \n"
			    + "    fillfactor, \n"
			    + "    bs, \n"
			    + "    missing_stats, \n"
			    + "    dead_tuples, \n"
			    + "    last_autovacuum, \n"
			    + "    last_autoanalyze, \n"
			    + "    reloptions \n"
			    + "  FROM ( \n"
			    + "    SELECT \n"
			    + "      *, \n"
			    + "      ( 4 + index_tuple_hdr + null_bitmap_size + data_width + (2 * ma) \n"
			    + "        - CASE WHEN (index_tuple_hdr + null_bitmap_size) % ma = 0 THEN ma ELSE (index_tuple_hdr + null_bitmap_size) % ma END \n"
			    + "        - CASE WHEN ceil(data_width)::int % ma = 0 THEN ma ELSE ceil(data_width)::int % ma END \n"
			    + "      ) AS idx_tpl_size \n"
			    + "    FROM index_stats \n"
			    + "  ) i \n"
			    + "), \n"
			    + "combined AS ( \n"
			    + "  SELECT * FROM table_bloat \n"
			    + "  UNION ALL \n"
			    + "  SELECT * FROM index_bloat \n"
			    + ") \n"
			    + "SELECT \n"
			    + "     CAST(current_database() as varchar(256)) AS dbname \n"
			    + "    ,CAST(schemaname         as varchar(256)) AS schemaname \n"
			    + "    ,CAST(tablename          as varchar(256)) AS tablename \n"
			    + "    ,CAST(object_name        as varchar(256)) AS object_name \n"
			    + "    ,CAST(relation_type      as varchar(10))  AS relation_type \n"
			    + "    ,missing_stats \n"
			    + "    ,CAST(bs * real_pages / 1048576.0 as numeric(15,1)) AS real_size_mb \n"
			    + "    ,CAST(fillfactor as integer) AS fillfactor \n"
			    + "    ,CAST( \n"
			    + "        CASE WHEN missing_stats THEN NULL \n"
			    + "             WHEN real_pages - est_pages_ff > 0 \n"
			    + "             THEN (real_pages - est_pages_ff) * bs / 1048576.0 \n"
			    + "             ELSE 0 \n"
			    + "        END \n"
			    + "     as numeric(15,1)) AS bloat_size_mb \n"
			    + "    ,CAST( \n"
			    + "        CASE WHEN missing_stats THEN NULL \n"
			    + "             WHEN real_pages > 0 AND real_pages - est_pages_ff > 0 \n"
			    + "             THEN 100.0 * (real_pages - est_pages_ff) / real_pages::float \n"
			    + "             ELSE 0 \n"
			    + "        END \n"
			    + "     as numeric(10,1)) AS bloat_pct \n"
			    + "    ,dead_tuples \n"
			    + "    ,last_autovacuum \n"
			    + "    ,last_autoanalyze \n"
			    + "    ,CAST(reloptions as varchar(1024)) AS reloptions \n"
			    + "FROM combined \n"
			    + (minSizeBytes > 0 ? "WHERE (bs * real_pages) >= " + minSizeBytes + " \n" : "")
			    + "ORDER BY bloat_size_mb DESC NULLS LAST, real_size_mb DESC, schemaname, tablename, relation_type, object_name \n"
			    + "";

		return sql;
	}

	private void addTrendGraphs()
	{
	}

	@Override
	public void sendAlarmRequest()
	{
		if ( ! hasAbsData() )
			return;

		if ( ! AlarmHandler.hasInstance() )
			return;

		//-------------------------------------------------------
		// TableBloat: a big table with a lot of unused space (an estimate)
		//-------------------------------------------------------
		if (isSystemAlarmsForColumnEnabledAndInTimeRange("TableBloat"))
		{
			Configuration conf = Configuration.getCombinedConfiguration();
			double thresholdPct    = conf.getDoubleProperty(PROPKEY_alarm_TableBloatPct   , DEFAULT_alarm_TableBloatPct);
			double thresholdSizeMb = conf.getDoubleProperty(PROPKEY_alarm_TableBloatSizeMb, DEFAULT_alarm_TableBloatSizeMb);

			for (int r = 0; r < getAbsRowCount(); r++)
			{
				String missingStats = getAbsString(r, "missing_stats");
				if ("true".equalsIgnoreCase(missingStats) || "t".equalsIgnoreCase(missingStats) || "1".equals(missingStats))
					continue;

				Double bloatPct   = getAbsValueAsDouble(r, "bloat_pct");
				Double bloatMb    = getAbsValueAsDouble(r, "bloat_size_mb");
				Double realSizeMb = getAbsValueAsDouble(r, "real_size_mb");
				if (bloatPct == null || bloatMb == null || realSizeMb == null)
					continue;

				if (bloatPct > thresholdPct && realSizeMb > thresholdSizeMb)
				{
					String dbname       = getAbsString(r, "dbname");
					String schema       = getAbsString(r, "schemaname");
					String objectName   = findColumn("object_name")   != -1 ? getAbsString(r, "object_name")   : getAbsString(r, "tablename");
					String relationType = findColumn("relation_type") != -1 ? getAbsString(r, "relation_type") : "table";

					AlarmEvent ae = new AlarmEventPgTableBloat(this, dbname, schema, objectName, relationType, bloatPct, bloatMb, thresholdPct);
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), thresholdPct)
					{
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							if ( ! AlarmPhase.CANCEL.equals(phase) )
								return;
							String kind  = "index".equalsIgnoreCase(relationType) ? "index" : "table";
							String label = "The estimated bloat of " + kind + " '" + schema + "." + objectName + "' in database '" + dbname + "'";
							int rowId = cm.getAbsRowIdForPkValue(getRowPk());
							alarmEvent.setCancelDescription(rowId == -1 ? getAlarmCancelTextGone(label) : getAlarmCancelText(label, cm.getAbsValueAsDouble(rowId, "bloat_pct"), "%"));
						}
					});
					ae.createAlarmOptionsMessage(this, "TableBloat");
					AlarmHandler.getInstance().addAlarm(ae);
				}
			}
		}
	}

	/** Filter out tiny tables/indexes smaller than this (MB) */
	@PropDoc(level = Level.ADVANCED, unit = "MB", desc = "Minimum size (MB) of a table or B-Tree index to include in `CmPgTableBloat` (0 = include all).")
	public static final String  PROPKEY_minSizeMb              = CM_NAME + ".minSizeMb";
	public static final long    DEFAULT_minSizeMb              = 1;

	public static final String  PROPKEY_alarm_TableBloatPct    = CM_NAME + ".alarm.system.if.TableBloat.pct.gt";
	public static final double  DEFAULT_alarm_TableBloatPct    = 50;

	public static final String  PROPKEY_alarm_TableBloatSizeMb = CM_NAME + ".alarm.system.if.TableBloat.tableSizeMb.gt";
	public static final double  DEFAULT_alarm_TableBloatSizeMb = 1024;

	@Override
	public List<CmSettingsHelper> getLocalAlarmSettings()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		List<CmSettingsHelper> list = new ArrayList<>();
		
		CmSettingsHelper.Type isAlarmSwitch = CmSettingsHelper.Type.IS_ALARM_SWITCH;
		
		list.add(new CmSettingsHelper("TableBloat", isAlarmSwitch, PROPKEY_alarm_TableBloatPct   , Double.class, conf.getDoubleProperty(PROPKEY_alarm_TableBloatPct   , DEFAULT_alarm_TableBloatPct   ), DEFAULT_alarm_TableBloatPct,    "If the estimated bloat ('bloat_pct') of a table is above this percent (and the table is bigger than 'TableBloat TableSizeMb'), send 'AlarmEventPgTableBloat'." ));
		list.add(new CmSettingsHelper("TableBloat TableSizeMb"   , PROPKEY_alarm_TableBloatSizeMb, Double.class, conf.getDoubleProperty(PROPKEY_alarm_TableBloatSizeMb, DEFAULT_alarm_TableBloatSizeMb), DEFAULT_alarm_TableBloatSizeMb, "Only tables bigger than this (MB, 'real_size_mb') are checked for 'TableBloat'." ));

		return list;
	}
}

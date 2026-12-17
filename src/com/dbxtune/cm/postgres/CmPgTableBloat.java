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
import com.dbxtune.utils.Ver;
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
		"Show Table BLOAT on TABLES" +
		"</html>";

	public static final String   GROUP_NAME       = MainFrame.TCP_GROUP_OBJECT_ACCESS;
	public static final String   GUI_ICON_FILE    = "images/" + CM_NAME + ".png";

	public static final long     NEED_SRV_VERSION = 0;
	public static final long     NEED_CE_VERSION  = 0;

	public static final String[] MON_TABLES       = new String[] {CM_NAME};
	public static final String[] NEED_ROLES       = new String[] {};
	public static final String[] NEED_CONFIG      = new String[] {};

	public static final String[] PCT_COLUMNS      = new String[] {"extra_pct", "bloat_pct"};
	public static final String[] DIFF_COLUMNS     = new String[] {};

	public static final boolean  NEGATIVE_DIFF_COUNTERS_TO_ZERO = true;
	public static final boolean  IS_SYSTEM_CM                   = true;
	public static final int      DEFAULT_POSTPONE_TIME          = 3600; // every hour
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
		pkCols.add("tablename");

		return pkCols;
	}

	// RS> Col# Label         JDBC Type Name         Guessed DBMS type Source Table
	// RS> ---- ------------- ---------------------- ----------------- ------------
	// RS> 1    dbname        java.sql.Types.VARCHAR varchar(256)      -none-      
	// RS> 2    schemaname    java.sql.Types.VARCHAR varchar(256)      -none-      
	// RS> 3    tablename     java.sql.Types.VARCHAR varchar(256)      -none-      
	// RS> 4    real_size_mb  java.sql.Types.NUMERIC numeric(15,1)     -none-      
	// RS> 5    extra_size_mb java.sql.Types.NUMERIC numeric(15,1)     -none-      
	// RS> 6    extra_pct     java.sql.Types.NUMERIC numeric(10,1)     -none-      
	// RS> 7    fillfactor    java.sql.Types.INTEGER int4              -none-      
	// RS> 8    bloat_size_mb java.sql.Types.NUMERIC numeric(15,1)     -none-      
	// RS> 9    bloat_pct     java.sql.Types.NUMERIC numeric(10,1)     -none-      
	// RS> 10   is_na         java.sql.Types.BIT     bool              -none-      	

	@Override
	public void addMonTableDictForVersion(DbxConnection conn, DbmsVersionInfo versionInfo)
	{
		String name = CM_NAME;
		try 
		{
			MonTablesDictionary mtd = MonTablesDictionaryManager.getInstance();
			mtd.addTable(name, CM_NAME);
			
			mtd.addColumn(name, "dbname",         "<html>Name of the database</html>");
			mtd.addColumn(name, "schemaname",     "<html>schema of the table</html>");
			mtd.addColumn(name, "tablename",      "<html>the table name</html>");
			mtd.addColumn(name, "real_size_mb",   "<html>real size of the table in MB</html>");
			mtd.addColumn(name, "extra_size_mb",  "<html>estimated extra size in MB not used/needed in the table. This extra size is composed by the fillfactor, bloat and alignment padding spaces. NULL when <code>is_na</code> is true.</html>");
			mtd.addColumn(name, "extra_pct",      "<html>estimated percentage of the real size used by extra_size. NULL when <code>is_na</code> is true.</html>");
			mtd.addColumn(name, "fillfactor",     "<html>the fillfactor of the table</html>");
			mtd.addColumn(name, "bloat_size_mb",  "<html>estimated size in MB of the bloat without the extra space kept for the fillfactor. NULL when <code>is_na</code> is true.</html>");
			mtd.addColumn(name, "bloat_pct",      "<html>estimated percentage of the real size used by bloat_size. NULL when <code>is_na</code> is true.</html>");
			mtd.addColumn(name, "approx_bloat_pct",   "<html>MEASURED bloat in percent of the table (heap): dead rows + free space, minus the free space a fillfactor below 100 keeps on purpose.<br>From <code>pgstattuple_approx()</code> (extension pgstattuple, in this database). Empty: not measured (see bloat_source).</html>");
			mtd.addColumn(name, "approx_bloat_mb",    "<html>MEASURED bloat in MB (as approx_bloat_pct)</html>");
			mtd.addColumn(name, "approx_dead_pct",    "<html>Dead rows in percent of the table (pgstattuple_approx: dead_tuple_len)</html>");
			mtd.addColumn(name, "approx_free_pct",    "<html>Free space in percent of the table (pgstattuple_approx: approx_free_space, from the free space map for the all-visible pages)</html>");
			mtd.addColumn(name, "approx_scanned_pct", "<html>How much of the table pgstattuple_approx had to read: the pages vacuum has not marked all-visible (the rest comes from the visibility and free space maps)</html>");
			mtd.addColumn(name, "approx_table_mb",    "<html>The size of the table (heap) in MB, measured by pgstattuple_approx. <code>real_size_mb</code> is from pg_class.relpages, which only VACUUM and ANALYZE update: it can be far too small on a growing table.</html>");
			mtd.addColumn(name, "bloat_source",       "<html>Where the bloat number comes from:<ul>"
			                                        + "<li><b>pgstattuple_approx</b> - measured (use the approx_* columns)</li>"
			                                        + "<li><b>pg_stats</b> - estimated from the statistics (bloat_pct / bloat_size_mb)</li>"
			                                        + "<li><b>none</b> - neither: no pgstattuple extension (or the table is below " + Configuration.getCombinedConfiguration().getLongProperty(PROPKEY_approx_minTableMb, DEFAULT_approx_minTableMb) + " MB, or more than "
			                                        + Configuration.getCombinedConfiguration().getLongProperty(PROPKEY_approx_maxScanMb, DEFAULT_approx_maxScanMb) + " MB per table / "
			                                        + Configuration.getCombinedConfiguration().getLongProperty(PROPKEY_approx_maxTotalScanMb, DEFAULT_approx_maxTotalScanMb) + " MB total per database would have to be read), and pg_stats can't be read</li></ul>"
			                                        + "Properties: <code>" + PROPKEY_approx_minTableMb + "</code>, <code>" + PROPKEY_approx_maxScanMb + "</code>, <code>" + PROPKEY_approx_maxTotalScanMb + "</code></html>");
			mtd.addColumn(name, "is_na",          "<html>is the estimation 'Not Applicable' ? If true, the <code>pg_stats</code> estimate columns (<code>extra_*</code>, <code>bloat_*</code>) are NULL.<br>"
			                                    + "(some columns have no statistics in <code>pg_stats</code>. <b>Note</b>: pg_stats only shows the columns the login may SELECT: "
			                                    + "with a <code>pg_monitor</code> login every table is <code>true</code>. "
			                                    + "Recommended: install <code>pgstattuple</code> so <code>approx_*</code> measures bloat without reading data, or grant <code>pg_read_all_data</code> on Postgres 14+)</html>");
		}
		catch (NameNotFoundException e) 
		{
			_logger.warn("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e); 
		//	System.out.println("Problems in cm='" + CM_NAME + "', adding addMonTableDictForVersion. Caught: " + e); 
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
		// Measured bloat: pgstattuple_approx() (extension pgstattuple, 9.5+), where the estimate below can't be made.
		// The estimate reads pg_stats, which only shows the columns the login may SELECT: with a 'pg_monitor' login every table is 'is_na'.
		// pgstattuple_approx() may be executed by pg_stat_scan_tables (a part of pg_monitor) and reads only the pages the visibility map
		// does not mark all-visible (measured 2026-11-14, a 550 MB table: 6-9 ms after VACUUM, 45-69 ms with 39% of it changed, within 0.1% of pgstattuple()).
		//
		// The same SQL runs in every database, and the extension is only in some of them (and may be installed in any schema, e.g. 'public' or 'dbxtune'):
		// the function is resolved via pg_proc + pg_namespace (checking both schema USAGE and function EXECUTE) and called schema-qualified through
		// query_to_xml(), so it does not depend on search_path and degrades gracefully if the extension or schema USAGE is missing.
		// Limits: tables >= minTableMb, per-table pages it would read ((relpages - relallvisible) * block size) <= maxScanMb,
		// and cumulative scan across all tables in the database <= maxTotalScanMb (cheapest tables first); not other sessions' temp tables.
		//-----------------------------------------------------------------------------------------------------
		Configuration conf = Configuration.getCombinedConfiguration();
		long minTableMb     = conf.getLongProperty(PROPKEY_approx_minTableMb    , DEFAULT_approx_minTableMb);
		long maxScanMb      = conf.getLongProperty(PROPKEY_approx_maxScanMb     , DEFAULT_approx_maxScanMb);
		long maxTotalScanMb = conf.getLongProperty(PROPKEY_approx_maxTotalScanMb, DEFAULT_approx_maxTotalScanMb);
		long minTableBytes     = minTableMb     * 1024L * 1024L;
		long maxScanBytes      = maxScanMb      * 1024L * 1024L;
		long maxTotalScanBytes = maxTotalScanMb * 1024L * 1024L;
		boolean hasApprox = versionInfo == null || versionInfo.getLongVersion() >= Ver.ver(9,5);

		String APPROX_COLUMNS = ! hasApprox ? "" : ""
			    + "    ,CAST(100.0 * greatest(p.a_dead + p.a_free - p.a_len * (100 - fillfactor) / 100.0, 0) / nullif(p.a_len, 0) as numeric(10,1)) AS approx_bloat_pct \n"
			    + "    ,CAST(CASE WHEN p.a_len IS NOT NULL THEN greatest(p.a_dead + p.a_free - p.a_len * (100 - fillfactor) / 100.0, 0) / 1024.0 / 1024.0 END as numeric(15,1)) AS approx_bloat_mb \n" // greatest() ignores NULL: not measured would be 0
			    + "    ,CAST(100.0 * p.a_dead / nullif(p.a_len, 0) as numeric(10,1))                                                        AS approx_dead_pct \n"
			    + "    ,CAST(100.0 * p.a_free / nullif(p.a_len, 0) as numeric(10,1))                                                        AS approx_free_pct \n"
			    + "    ,CAST(p.a_scanned as numeric(10,1))                                                                                   AS approx_scanned_pct \n"
			    + "    ,CAST(p.a_len / 1024.0 / 1024.0 as numeric(15,1))                                                                    AS approx_table_mb \n" // the real size: real_size_mb is from relpages, which only VACUUM/ANALYZE update
			    + "    ,CAST(CASE WHEN p.a_len IS NOT NULL THEN 'pgstattuple_approx' WHEN NOT is_na THEN 'pg_stats' ELSE 'none' END as varchar(30)) AS bloat_source \n";

		String APPROX_S_COLS  = ! hasApprox ? "" : "        tbl.relallvisible, tbl.relpersistence, \n";
		String APPROX_S_GRP   = ! hasApprox ? "" : ",11,12";
		String APPROX_S2_COLS = ! hasApprox ? "" : ""
			    + "      ,greatest(heappages - relallvisible, 0)::numeric * bs AS approx_est_scan_bytes \n"
			    + "      ,(heappages * bs >= " + minTableBytes + " AND relpersistence <> 't' AND greatest(heappages - relallvisible, 0)::numeric * bs <= " + maxScanBytes + ") AS approx_eligible \n";
		String APPROX_S3_COLS = ! hasApprox ? "" : ""
			    + "    ,approx_eligible \n"
			    + "    ,CASE WHEN approx_eligible \n"
			    + "          THEN sum(CASE WHEN approx_eligible THEN approx_est_scan_bytes ELSE 0 END) \n"
			    + "               OVER (ORDER BY CASE WHEN approx_eligible THEN 0 ELSE 1 END, approx_est_scan_bytes ASC, tblid ASC \n"
			    + "                     ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) \n"
			    + "          ELSE NULL \n"
			    + "     END AS approx_cum_scan_bytes \n";

		String APPROX_JOIN = ! hasApprox ? "" : ""
			    + "LEFT JOIN LATERAL ( \n"
			    + "    SELECT \n"
			    + "         (xpath('//table_len/text()',         q.x))[1]::text::numeric AS a_len \n"
			    + "        ,(xpath('//dead_tuple_len/text()',    q.x))[1]::text::numeric AS a_dead \n"
			    + "        ,(xpath('//approx_free_space/text()', q.x))[1]::text::numeric AS a_free \n"
			    + "        ,(xpath('//scanned_percent/text()',   q.x))[1]::text::numeric AS a_scanned \n"
			    + "    FROM ( \n"
			    + "        SELECT query_to_xml('select table_len, dead_tuple_len, approx_free_space, scanned_percent from ' || fn.fqname || '(' || s3.tblid || ')', false, true, '') AS x \n"
			    + "        FROM ( \n"
			    + "            SELECT quote_ident(n.nspname) || '.' || quote_ident(pr.proname) AS fqname \n"
			    + "            FROM pg_proc pr \n"
			    + "            JOIN pg_namespace n ON n.oid = pr.pronamespace \n"
			    + "            WHERE pr.proname = 'pgstattuple_approx' \n"
			    + "              AND pr.pronargs = 1 \n"
			    + "              AND has_schema_privilege(n.oid, 'USAGE') \n"
			    + "              AND has_function_privilege(pr.oid, 'EXECUTE') \n"
			    + "            ORDER BY (n.nspname = 'public') DESC, n.nspname \n"
			    + "            LIMIT 1 \n"
			    + "        ) fn \n"
			    + "        WHERE s3.approx_eligible \n"
			    + "          AND s3.approx_cum_scan_bytes <= " + maxTotalScanBytes + " \n"
			    + "    ) q \n"
			    + ") p ON true \n";

		/* from: https://github.com/ioguix/pgsql-bloat-estimation */
		/* WARNING: executed with a non-superuser role, the query inspect only tables and materialized view (9.3+) you are granted to read.
		 * This query is compatible with PostgreSQL 9.0 and more
		 */
		String sql = ""
			    + "SELECT \n"
			    + "     CAST(current_database() as varchar(256)) AS dbname \n"
			    + "    ,CAST(schemaname         as varchar(256)) AS schemaname \n"
			    + "    ,CAST(tblname            as varchar(256)) AS tablename \n"
			    + "    ,CAST( bs*tblpages / 1024.0 / 1024.0 as numeric(15,1)) AS real_size_mb \n"
			    + "    ,CAST( CASE WHEN is_na THEN NULL ELSE (tblpages-est_tblpages)*bs / 1024.0 / 1024.0 END as numeric(15,1)) AS extra_size_mb \n"
			    + "    ,CAST( \n"
			    + "        CASE WHEN is_na THEN NULL \n"
			    + "             WHEN tblpages > 0 AND tblpages - est_tblpages > 0 \n"
			    + "             THEN 100 * (tblpages - est_tblpages)/tblpages::float \n"
			    + "             ELSE 0 \n"
			    + "        END \n"
			    + "     as numeric(10,1)) AS extra_pct \n"
			    + "    ,fillfactor \n"
			    + "    ,CAST( \n"
			    + "        CASE WHEN is_na THEN NULL \n"
			    + "             WHEN tblpages - est_tblpages_ff > 0 \n"
			    + "             THEN (tblpages-est_tblpages_ff)*bs / 1024.0 / 1024.0 \n"
			    + "             ELSE 0 \n"
			    + "        END \n"
			    + "     as numeric(15,1)) AS bloat_size_mb \n"
			    + "    ,CAST( \n"
			    + "        CASE WHEN is_na THEN NULL \n"
			    + "             WHEN tblpages > 0 AND tblpages - est_tblpages_ff > 0 \n"
			    + "             THEN 100 * (tblpages - est_tblpages_ff)/tblpages::float \n"
			    + "             ELSE 0 \n"
			    + "        END \n"
			    + "     as numeric(10,1)) AS bloat_pct \n"
			    + "    ,is_na \n"
			    + APPROX_COLUMNS
			    + "  -- ,(SELECT cast(array_to_string(reloptions, ', ') as varchar(1024)) FROM pg_class c WHERE c.oid = s3.tblid) AS reloptions -- Get relation options like 'autovacuum' settings \n"
			    + "  -- , tpl_hdr_size, tpl_data_size, (pst).free_percent + (pst).dead_tuple_percent AS real_frag -- (DEBUG INFO) \n"
			    + "FROM ( \n"
			    + "  SELECT ceil( reltuples / ( (bs-page_hdr)/tpl_size ) ) + ceil( toasttuples / 4 ) AS est_tblpages, \n"
			    + "    ceil( reltuples / ( (bs-page_hdr)*fillfactor/(tpl_size*100) ) ) + ceil( toasttuples / 4 ) AS est_tblpages_ff, \n"
			    + "    tblpages, fillfactor, bs, tblid, schemaname, tblname, heappages, toastpages, is_na \n"
			    + APPROX_S3_COLS
			    + "    -- , tpl_hdr_size, tpl_data_size, pgstattuple(tblid) AS pst -- (DEBUG INFO) \n"
			    + "  FROM ( \n"
			    + "    SELECT \n"
			    + "      ( 4 + tpl_hdr_size + tpl_data_size + (2*ma) \n"
			    + "        - CASE WHEN tpl_hdr_size%ma = 0 THEN ma ELSE tpl_hdr_size%ma END \n"
			    + "        - CASE WHEN ceil(tpl_data_size)::int%ma = 0 THEN ma ELSE ceil(tpl_data_size)::int%ma END \n"
			    + "      ) AS tpl_size, bs - page_hdr AS size_per_block, (heappages + toastpages) AS tblpages, heappages, \n"
			    + "      toastpages, reltuples, toasttuples, bs, page_hdr, tblid, schemaname, tblname, fillfactor, is_na \n"
			    + APPROX_S2_COLS
			    + "      -- , tpl_hdr_size, tpl_data_size \n"
			    + "    FROM ( \n"
			    + "      SELECT \n"
			    + "        tbl.oid AS tblid, ns.nspname AS schemaname, tbl.relname AS tblname, tbl.reltuples, \n"
			    + "        tbl.relpages AS heappages, coalesce(toast.relpages, 0) AS toastpages, \n"
			    + "        coalesce(toast.reltuples, 0) AS toasttuples, \n"
			    + "        coalesce(substring( \n"
			    + "          array_to_string(tbl.reloptions, ' ') \n"
			    + "          FROM 'fillfactor=([0-9]+)')::smallint, 100) AS fillfactor, \n"
			    + "        current_setting('block_size')::numeric AS bs, \n"
			    + "        CASE WHEN version()~'mingw32' OR version()~'64-bit|x86_64|ppc64|ia64|amd64' THEN 8 ELSE 4 END AS ma, \n"
			    + APPROX_S_COLS
			    + "        24 AS page_hdr, \n"
			    + "        23 + CASE WHEN MAX(coalesce(s.null_frac,0)) > 0 THEN ( 7 + count(s.attname) ) / 8 ELSE 0::int END \n"
			    + "           + CASE WHEN bool_or(att.attname = 'oid' and att.attnum < 0) THEN 4 ELSE 0 END AS tpl_hdr_size, \n"
			    + "        sum( (1-coalesce(s.null_frac, 0)) * coalesce(s.avg_width, 0) ) AS tpl_data_size, \n"
			    + "        bool_or(att.atttypid = 'pg_catalog.name'::regtype) \n"
			    + "          OR sum(CASE WHEN att.attnum > 0 THEN 1 ELSE 0 END) <> count(s.attname) AS is_na \n"
			    + "      FROM pg_attribute AS att \n"
			    + "        JOIN pg_class AS tbl ON att.attrelid = tbl.oid \n"
			    + "        JOIN pg_namespace AS ns ON ns.oid = tbl.relnamespace \n"
			    + "        LEFT JOIN pg_stats AS s ON s.schemaname=ns.nspname \n"
			    + "          AND s.tablename = tbl.relname AND s.inherited=false AND s.attname=att.attname \n"
			    + "        LEFT JOIN pg_class AS toast ON tbl.reltoastrelid = toast.oid \n"
			    + "      WHERE NOT att.attisdropped \n"
			    + "        AND tbl.relkind in ('r','m') \n"
			    + "        AND ns.nspname not in ('pg_catalog', 'information_schema') \n"
			    + "      GROUP BY 1,2,3,4,5,6,7,8,9,10" + APPROX_S_GRP + " \n"
			    + "    ) AS s \n"
			    + "  ) AS s2 \n"
			    + ") AS s3 \n"
			    + APPROX_JOIN
//			    + "-- WHERE NOT is_na \n"
//			    + "--   AND tblpages*((pst).free_percent + (pst).dead_tuple_percent)::float4/100 >= 1 \n"
			    + "WHERE schemaname not in('pg_catalog', 'information_schema') \n"
//			    + "--ORDER BY bloat_size_mb DESC \n"
			    + "ORDER BY schemaname, tblname \n"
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
				Double bloatPct   = getAbsValueAsDouble(r, "bloat_pct");
				Double bloatMb    = getAbsValueAsDouble(r, "bloat_size_mb");
				Double realSizeMb = getAbsValueAsDouble(r, "real_size_mb");

				// The measured bloat (pgstattuple_approx) when it is there, else the estimate from pg_stats
				if ("pgstattuple_approx".equals(findColumn("bloat_source") == -1 ? null : getAbsString(r, "bloat_source")))
				{
					bloatPct = getAbsValueAsDouble(r, "approx_bloat_pct");
					bloatMb  = getAbsValueAsDouble(r, "approx_bloat_mb");
				}
				else
				{
					// No estimate: some columns have no statistics in pg_stats. NOTE: pg_stats only shows the columns the login may SELECT,
					// so with a 'pg_monitor' login ALL rows are is_na, and bloat_pct is close to 100 for every table (measured 2026-11-14: a false alarm per big table)
					String isNa = getAbsString(r, "is_na");
					if ("true".equalsIgnoreCase(isNa) || "t".equalsIgnoreCase(isNa) || "1".equals(isNa))
						continue;
				}
				if (bloatPct == null || bloatMb == null || realSizeMb == null)
					continue;

				if (bloatPct > thresholdPct && realSizeMb > thresholdSizeMb)
				{
					String dbname = getAbsString(r, "dbname");
					String schema = getAbsString(r, "schemaname");
					String table  = getAbsString(r, "tablename");
					boolean measured = "pgstattuple_approx".equals(findColumn("bloat_source") == -1 ? null : getAbsString(r, "bloat_source"));
					String pctCol = measured ? "approx_bloat_pct" : "bloat_pct";

					AlarmEvent ae = new AlarmEventPgTableBloat(this, dbname, schema, table, bloatPct, bloatMb, thresholdPct);
					ae.setAlarmDescriptionProvider(this, new AlarmDescriptionProviderBase(getPk(), getAbsPkValue(r), thresholdPct)
					{
						@Override
						public void setValues(CountersModel cm, AlarmEvent alarmEvent, AlarmPhase phase)
						{
							if ( ! AlarmPhase.CANCEL.equals(phase) )
								return;
							String label = "The " + (measured ? "measured (pgstattuple_approx)" : "estimated") + " bloat of table '" + schema + "." + table + "' in database '" + dbname + "'";
							int rowId = cm.getAbsRowIdForPkValue(getRowPk());
							alarmEvent.setCancelDescription(rowId == -1 ? getAlarmCancelTextGone(label) : getAlarmCancelText(label, cm.getAbsValueAsDouble(rowId, pctCol), "%"));
						}
					});
					ae.createAlarmOptionsMessage(this, "TableBloat");
					AlarmHandler.getInstance().addAlarm(ae);
				}
			}
		}
	}

	/** Measured bloat (pgstattuple_approx): only tables of at least this size (MB). Bloat in small tables does not matter, and it bounds the cost */
	@PropDoc(level = Level.ADVANCED, unit = "MB", desc = "Measured bloat (`pgstattuple_approx()`, extension pgstattuple): only measure tables of at least this size. Smaller tables use the estimate from pg_stats.")
	public static final String  PROPKEY_approx_minTableMb      = CM_NAME + ".approx.minTableMb";
	public static final long    DEFAULT_approx_minTableMb      = 100;

	/** Measured bloat: skip a table (this sample) when it would read more than this (MB): the pages the visibility map does not mark all-visible */
	@PropDoc(level = Level.ADVANCED, unit = "MB", desc = "Measured bloat: skip a table (in this sample) when `pgstattuple_approx()` would have to read more than this (the pages the visibility map does not mark all-visible).")
	public static final String  PROPKEY_approx_maxScanMb       = CM_NAME + ".approx.maxScanMb";
	public static final long    DEFAULT_approx_maxScanMb       = 128;

	/** Measured bloat: cap the total pages pgstattuple_approx() may read per database per sample (MB), measuring the cheapest tables first */
	@PropDoc(level = Level.ADVANCED, unit = "MB", desc = "Measured bloat: cap the total amount of data (MB) `pgstattuple_approx()` may read across all tables in a database per sample (non-all-visible pages). Tables with the smallest estimated scan are measured first.")
	public static final String  PROPKEY_approx_maxTotalScanMb  = CM_NAME + ".approx.maxTotalScanMb";
	public static final long    DEFAULT_approx_maxTotalScanMb  = 256;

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

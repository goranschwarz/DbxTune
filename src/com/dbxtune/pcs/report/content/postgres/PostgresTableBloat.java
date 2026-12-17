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
package com.dbxtune.pcs.report.content.postgres;

import java.io.IOException;
import java.io.Writer;
import java.util.Set;

import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;

/**
 * The most bloated tables (estimated from the statistics, CmPgTableBloat), with the fix.
 */
public class PostgresTableBloat
extends PostgresAbstract
{
	private ResultSetTableModel _shortRstm; // null = not recorded
	private int _tableCount = -1;           // objects in the recording
	private int _naCount    = -1;           // of them without a bloat number (is_na)
	private boolean _hasSource  = false;    // older recordings (2026-11..12) with bloat_source / pgstattuple_approx
	private boolean _hasTableMb = false;    // older recordings with approx_table_mb
	private boolean _hasRelType = false;    // new recordings (tables + B-Tree indexes: relation_type, object_name)
	private long    _srvVersionNum = 0;     // server_version_num (from the recorded settings), 0 = unknown

	public PostgresTableBloat(DailySummaryReportAbstract reportingInstance)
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
		return true;
	}

	@Override
	public void writeMessageText(Writer w, MessageType messageType)
	throws IOException
	{
		if (_shortRstm == null)
		{
			w.append("<b>Table bloat was not recorded</b> (the table <code>CmPgTableBloat_abs</code> does not exist: the Counter Model CmPgTableBloat was not enabled).<br>\n");
			return;
		}

		// Objects without an estimate: say why (with a 'pg_monitor' login without pg_read_all_data it is all of them)
		String naText = "";
		if (_naCount > 0)
		{
			naText = "<b>" + _naCount + " of " + _tableCount + " objects had no bloat estimate</b> "
					+ "(some of their columns have no statistics in <code>pg_stats</code>). "
					+ (_naCount >= _tableCount * 0.9 // (nearly) all: the login cannot read pg_stats
						? "When it is (nearly) <i>all</i> objects, the monitoring login cannot see <code>pg_stats</code> (it only shows columns the login may SELECT). "
						+ "<b>Fix (Postgres 14+)</b>: <code>GRANT pg_read_all_data TO monitor_user;</code> (zero heap/index I/O catalog estimation for both tables and B-Tree indexes). "
						: "Run ANALYZE on them (or the columns have a type without statistics). ")
					+ "Objects without an estimate are not listed.<br>\n";
		}

		if (_shortRstm.getRowCount() == 0)
		{
			w.append(naText);
			if (_naCount < _tableCount * 0.9 || _tableCount <= 0)
				w.append("<b>No table had more than " + getMinBloatMb() + " MB of bloat</b> (property <code>" + getClass().getSimpleName() + ".minBloatMb</code>).<br>\n");
			return;
		}
		w.append(naText);

		w.append(getSectionDescriptionHtml(_shortRstm, true));
		w.append("Row Count: " + _shortRstm.getRowCount() + "&emsp;&emsp; To change number of <i>top</i> records, set property <code>" + getTopRowsPropertyName() + "=##</code><br>\n");
		w.append(toHtmlTable(_shortRstm));
	}

	@Override
	public String getSubject()
	{
		return "Table & Index Bloat (order by: bloat_mb, origin: CmPgTableBloat / pg_stats)";
	}

	@Override
	public boolean hasIssueToReport()
	{
		return false; // even if we found entries, do NOT indicate this as a Problem or Issue (the TableBloat alarm does that)
	}

	@Override
	public int getTopRowsDefault()
	{
		return 20;
	}

	/** Tables with less estimated bloat than this (MB) are not listed */
	private int getMinBloatMb()
	{
		return Configuration.getCombinedConfiguration().getIntProperty(getClass().getSimpleName() + ".minBloatMb", 10);
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String schema = getReportingInstance().getDbmsSchemaName();
		String where  = "where 1 = 1 " + getReportPeriodSqlWhere().trim();

		if ( ! doTableExist(conn, schema, "CmPgTableBloat_abs") )
			return;

		// Bloat of a row: pg_stats estimate (when not is_na); older recordings may also have pgstattuple_approx (bloat_source / approx_*).
		Set<String> cols = getRecordedColumns(conn, "CmPgTableBloat_abs");
		_hasSource  = cols.contains("bloat_source");
		_hasTableMb = cols.contains("approx_table_mb");
		_hasRelType = cols.contains("relation_type") && cols.contains("object_name");
		boolean hasDeadTup = cols.contains("dead_tuples");

		String mbExpr  = _hasSource
				? "case when [bloat_source] = 'pgstattuple_approx' then [approx_bloat_mb] when [is_na] = false then [bloat_size_mb] end"
				: "case when [is_na] = false then [bloat_size_mb] end";
		String pctExpr = _hasSource
				? "case when t.[bloat_source] = 'pgstattuple_approx' then t.[approx_bloat_pct] when t.[is_na] = false then t.[bloat_pct] end"
				: "case when t.[is_na] = false then t.[bloat_pct] end";
		String tMbExpr = mbExpr.replace("[", "t.[");

		String keyCols    = _hasRelType ? "[dbname], [schemaname], [relation_type], [object_name]" : "[dbname], [schemaname], [tablename]";
		String keyJoin    = _hasRelType
				? "m.[dbname] = t.[dbname] and m.[schemaname] = t.[schemaname] and m.[relation_type] = t.[relation_type] and m.[object_name] = t.[object_name]"
				: "m.[dbname] = t.[dbname] and m.[schemaname] = t.[schemaname] and m.[tablename] = t.[tablename]";
		String keyConcat  = _hasRelType
				? "[dbname] || '.' || [schemaname] || '.' || [relation_type] || '.' || [object_name]"
				: "[dbname] || '.' || [schemaname] || '.' || [tablename]";

		// When the table was last cleaned up (pg_stat_user_tables): the latest value in the period. VACUUM FULL is not in the statistics
		boolean hasVac = doTableExist(conn, schema, "CmPgTables_abs") && getRecordedColumns(conn, "CmPgTables_abs").containsAll(java.util.List.of("last_vacuum", "last_autovacuum"));
		String vacJoin = ! hasVac ? "" : ""
			    + "left outer join (select [dbname], [schemaname], [relname], max([last_vacuum]) as [last_vacuum], max([last_autovacuum]) as [last_autovacuum] \n"
			    + "      from [CmPgTables_abs] \n"
			    + "      " + where + " \n"
			    + "      group by [dbname], [schemaname], [relname] \n"
			    + "     ) v on v.[dbname] = t.[dbname] and v.[schemaname] = t.[schemaname] and v.[relname] = t.[tablename] \n";
		String vacCols = ! hasVac ? "" : ""
			    + "    ,v.[last_vacuum] \n"
			    + "    ,v.[last_autovacuum] \n"
			    + "    ,datediff('DAY', greatest(coalesce(v.[last_vacuum], v.[last_autovacuum]), coalesce(v.[last_autovacuum], v.[last_vacuum])), t.[SessionSampleTime]) as [days_since_cleanup] \n";

		// Each table/index at its last sample in the period (the CM samples every 10 minutes by default)
		String sql = ""
			    + "select top " + getTopRows() + " \n"
			    + "     t.[dbname] \n"
			    + "    ,t.[schemaname] \n"
			    + "    ,t.[tablename] \n"
			    + (_hasRelType ? ""
			    + "    ,t.[object_name] \n"
			    + "    ,t.[relation_type] \n" : "")
			    + "    ," + (_hasTableMb ? "coalesce(t.[approx_table_mb], t.[real_size_mb])" : "t.[real_size_mb]") + " as [size_mb] \n"
			    + "    ," + tMbExpr  + " as [bloat_mb] \n"
			    + "    ," + pctExpr  + " as [bloat_pct] \n"
			    + "    ,m.[bloat_mb__max] \n"
			    + (_hasSource ? ""
			    + "    ,t.[bloat_source] \n"
			    + "    ,t.[approx_dead_pct] \n"
			    + "    ,t.[approx_free_pct] \n"
			    + "    ,t.[approx_scanned_pct] \n" : "")
			    + "    ,t.[fillfactor] \n"
			    + (hasDeadTup ? "    ,t.[dead_tuples] \n" : "")
			    + vacCols
			    + "    ,cast('' as varchar(600)) as [fix_sql] \n" // filled below: the command for the server's version
			    + "    ,t.[SessionSampleTime] as [last_sample] \n"
			    + "from [CmPgTableBloat_abs] t \n"
			    + "join (select " + keyCols + ", max([SessionSampleTime]) as [last_ts], max(" + mbExpr + ") as [bloat_mb__max] \n"
			    + "      from [CmPgTableBloat_abs] \n"
			    + "      " + where + " \n"
			    + "      group by " + keyCols + " \n"
			    + "     ) m on " + keyJoin + " and m.[last_ts] = t.[SessionSampleTime] \n"
			    + vacJoin
			    + "where " + tMbExpr + " > " + getMinBloatMb() + " \n"
			    + "order by " + tMbExpr + " desc \n"
			    + "";

		// How many objects had no bloat estimate
		String cntSql = conn.quotifySqlString("select count(distinct " + keyConcat + "), count(distinct case when (" + mbExpr + ") is null then " + keyConcat + " end) from [CmPgTableBloat_abs] " + where);
		try (java.sql.Statement stmnt = conn.createStatement(); java.sql.ResultSet rs = stmnt.executeQuery(cntSql))
		{
			if (rs.next())
			{
				_tableCount = rs.getInt(1);
				_naCount    = rs.getInt(2);
			}
		}
		catch (java.sql.SQLException ex)
		{
			_tableCount = _naCount = -1;
		}

		_shortRstm = executeQuery(conn, sql, true, "PostgresTableBloat");
		_shortRstm.setHighlightSortColumns("bloat_mb");

		// The command to get the space back, for the server's version and relation type (table vs index).
		_srvVersionNum = getServerSettingLong(conn, "server_version_num", 0);
		boolean hasRepack          = _srvVersionNum >= 190000;
		boolean hasReindexConcurr  = _srvVersionNum == 0 || _srvVersionNum >= 120000;
		for (int r = 0; r < _shortRstm.getRowCount(); r++)
		{
			String relType = _hasRelType ? _shortRstm.getValueAsString(r, "relation_type") : "table";
			String objName = _hasRelType ? _shortRstm.getValueAsString(r, "object_name")   : _shortRstm.getValueAsString(r, "tablename");
			String fqObj   = PostgresAutovacuumAdvice.quoteIdent(_shortRstm.getValueAsString(r, "schemaname")) + "." + PostgresAutovacuumAdvice.quoteIdent(objName);
			String fix;
			if ("index".equalsIgnoreCase(relType))
			{
				fix = hasReindexConcurr
						? "REINDEX INDEX CONCURRENTLY " + fqObj + ";  -- rebuilds the index without blocking reads/writes"
						: "REINDEX INDEX " + fqObj + ";  -- locks writes while it runs";
			}
			else
			{
				fix = hasRepack
						? "REPACK (CONCURRENTLY) " + fqObj + ";  -- needs a primary key or replica identity index, else: REPACK " + fqObj + "; (locks the table)"
						: "VACUUM FULL " + fqObj + ";  -- locks the table while it runs (or: pg_repack -t " + fqObj + ", only a short lock)";
			}
			_shortRstm.setValueAtWithOverride(fix, r, "fix_sql");
		}

		_shortRstm.setDescription(
				"The tables and B-Tree indexes with the most estimated <b>bloat</b>: space that holds no live rows (from <code>CmPgTableBloat_abs</code>, each object at its last sample, estimated from <code>pg_stats</code> + <code>pg_class</code> with zero heap/index disk I/O).<br>" +
				"Run ANALYZE first if statistics are old. Bloat comes from updates and deletes that vacuum did not clean up in time. Vacuum makes the space reusable, but does not give it back to the OS.<br>" +
				"<b>What to do</b>:" +
				"<ul>" +
				"  <li>First fix <i>why</i>: the autovacuum advice in 'Dead Rows/Tuples', and what held vacuum back in 'Vacuum Health'. Otherwise the bloat comes back.</li>" +
				"  <li>For bloated <b>B-Tree indexes</b>: <code>REINDEX INDEX CONCURRENTLY schema.index_name;</code> (Postgres 12+, non-blocking).</li>" +
				(hasRepack
				? "  <li>For bloated <b>tables</b> (Postgres 19): <code>REPACK (CONCURRENTLY) schema.table;</code> rewrites the table <b>without blocking reads and writes</b> (only a short lock at the end), and needs space for a copy. " +
				  "      It needs a primary key or a replica identity index; without one, plain <code>REPACK schema.table;</code> (as VACUUM FULL) locks the table while it runs. The column <code>fix_sql</code> has the command.</li>"
				: "  <li>For bloated <b>tables</b>: <code>VACUUM FULL schema.table;</code> rewrites the table, but locks it (no reads or writes) while it runs, and needs space for a copy. " +
				  "      <code>pg_repack</code> (an extension) does the same with a short lock only. From Postgres 19: <code>REPACK (CONCURRENTLY)</code>, built in. The column <code>fix_sql</code> has the command.</li>") +
				"  <li>Some free space is fine (and wanted with a fillfactor below 100: room for updates on the same page).</li>" +
				"</ul>" +
				"");
		_shortRstm.setColumnDescription("dbname"            , "The database");
		_shortRstm.setColumnDescription("schemaname"        , "The schema");
		_shortRstm.setColumnDescription("tablename"         , "The table (for indexes, the parent table)");
		_shortRstm.setColumnDescription("object_name"       , "The table name or index name");
		_shortRstm.setColumnDescription("relation_type"     , "Object type: table or index (B-Tree)");
		_shortRstm.setColumnDescription("size_mb"           , "Current size of the table (heap + TOAST) or B-Tree index in MB (from pg_class.relpages)");
		_shortRstm.setColumnDescription("bloat_mb"          , "Estimated unused space, in MB, at the last sample. The free space a fillfactor below 100 keeps on purpose is not counted.");
		_shortRstm.setColumnDescription("bloat_pct"         , "Estimated bloat in percent of the object size");
		_shortRstm.setColumnDescription("bloat_mb__max"     , "The most estimated bloat during the period, in MB");
		_shortRstm.setColumnDescription("fillfactor"        , "The table's or index's fillfactor (free space left on purpose in each page)");
		_shortRstm.setColumnDescription("dead_tuples"       , "Estimated dead rows in the table (pg_stat_all_tables.n_dead_tup)");
		_shortRstm.setColumnDescription("last_vacuum"       , "The last manual VACUUM of the table (pg_stat_user_tables.last_vacuum). NOTE: VACUUM FULL is not counted, Postgres does not record when it ran. Empty = never (since the statistics were reset)");
		_shortRstm.setColumnDescription("last_autovacuum"   , "The last autovacuum of the table (pg_stat_user_tables.last_autovacuum). Empty = never (since the statistics were reset)");
		_shortRstm.setColumnDescription("days_since_cleanup", "Days from the latest of last_vacuum and last_autovacuum to the last sample: how long nothing has cleaned up the table. Empty = never vacuumed");
		_shortRstm.setColumnDescription("last_sample"       , "When the object was last sampled (CmPgTableBloat samples every 10 minutes by default)");
		_shortRstm.setColumnDescription("fix_sql"           , "The command that gives the space back (REINDEX INDEX CONCURRENTLY for indexes; REPACK (CONCURRENTLY) on PG 19+ or VACUUM FULL / pg_repack for tables). Fix the cause first (autovacuum).");
	}
}

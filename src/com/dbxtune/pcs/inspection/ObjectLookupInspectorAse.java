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
package com.dbxtune.pcs.inspection;

import java.lang.invoke.MethodHandles;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.Version;
import com.dbxtune.cache.XmlPlanAseUtils;
import com.dbxtune.cache.ExecPlanCache;
import com.dbxtune.cache.ExecPlanCacheAse;
import com.dbxtune.cm.sql.VersionInfo;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.DdlDetails;
import com.dbxtune.pcs.ObjectLookupQueueEntry;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.sql.SqlObjectName;
import com.dbxtune.sql.SqlParserUtils;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.AseConnectionUtils;
import com.dbxtune.utils.AseSqlScript;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.Ver;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

public class ObjectLookupInspectorAse
extends ObjectLookupInspectorAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(level = Level.ADVANCED, desc = "DDL Storage: when the XML plan of a statement cache entry is saved, parse its SQL text and send the tables it uses to the DDL Storage too.")
	public static final String  PROPKEY_xmlPlan_parseAndSendTables = Version.getAppName() + "." + ObjectLookupInspectorAse.class.getSimpleName() + ".xmlPlan.parse.send.tables";
	public static final boolean DEFAULT_xmlPlan_parseAndSendTables = true;

	@PropDoc(level = Level.ADVANCED, desc = "DDL Storage: when a view is looked up, parse its SQL text and send the tables it uses to the DDL Storage too.")
	public static final String  PROPKEY_view_parseAndSendTables    = Version.getAppName() + "." + ObjectLookupInspectorAse.class.getSimpleName() + ".view.parse.send.tables";
	public static final boolean DEFAULT_view_parseAndSendTables    = true;

	/** Get information about tables with plain SQL (from ASE 16.0), false = always use sp_help */
	@PropDoc(level = Level.ADVANCED, desc = "DDL Storage: get the table information with plain SQL (ASE 16.0 and above), which is cheaper for the server. `false` = always use `sp_help`.")
	public static final String  PROPKEY_table_useSql               = Version.getAppName() + "." + ObjectLookupInspectorAse.class.getSimpleName() + ".ddl.table.useSql";
	public static final boolean DEFAULT_table_useSql               = true;


	private long    _dbmsVersion = 0;

	/** Execute SQL with parameters, add the rows as a text table. No rows: nothing is added */
	private static void addSqlAsText(StringBuilder sb, Connection conn, String sql, Object... params)
	throws SQLException
	{
		try (PreparedStatement pstmt = conn.prepareStatement(sql))
		{
			pstmt.setQueryTimeout(10);
			for (int p = 0; p < params.length; p++)
			{
				if      (params[p] == null)            pstmt.setNull(p + 1, Types.VARCHAR);
				else if (params[p] instanceof Integer) pstmt.setInt(p + 1, (Integer) params[p]);
				else                                   pstmt.setString(p + 1, params[p].toString());
			}

			try (ResultSet rs = pstmt.executeQuery())
			{
				ResultSetTableModel tm = new ResultSetTableModel(rs, true, sql, sql);
				if (tm.getRowCount() > 0)
					sb.append(tm.toTableString()).append("\n");
			}
			pstmt.clearWarnings();
		}
	}

	/** One row as a text table: The position of the columns comes from the "---- ---" line, so it has to be as wide as the longest value */
	private static void addTextTable(StringBuilder sb, String[] cols, String[] values)
	{
		StringBuilder head = new StringBuilder();
		StringBuilder sep  = new StringBuilder();
		StringBuilder row  = new StringBuilder();
		for (int c = 0; c < cols.length; c++)
		{
			int width = Math.max(cols[c].length(), values[c].length());
			head.append(" ").append(StringUtil.left(cols[c], width));
			row .append(" ").append(StringUtil.left(values[c], width));
			sep .append(" ");
			for (int w = 0; w < width; w++)
				sep.append("-");
		}
		sb.append(head).append("\n").append(sep).append("\n").append(row).append("\n \n");
	}

	/**
	 * Same text as {@code sp_help} produces for a table on ASE 16.0, since the stored text is parsed and shown in several places, but with much less work for the server:
	 * Measured on 16.0 SP04: 98 ms against about 10 ms, no temporary tables (sp_help creates 19 per object, and calls sp_autoformat for every section)
	 * <p>
	 * All numbers are converted to varchar, since ResultSetTableModel.toTableString() writes a Number with digit groups, and the text is parsed.
	 * <p>
	 * Added compared to sp_help: column 'Base_type', the base type of a user datatype. A type based on nchar/nvarchar shows as char/varchar, since nothing separates them in systypes.
	 * <p>
	 * Note: Keys of an index are limited by 'keycnt', calling index_col() for all 31 possible keys was 90% of the cost. 'keycnt' is the number of keys, or one more if it includes the row id.
	 *
	 * @return The text, null if sp_help should be used: For other partition types than 'roundrobin', since the partition conditions needs licences to test. For proxy and external tables, which has their own sections in sp_help.
	 */
	public static String getTableTextUsingSql(Connection conn, String dbname, int objectId)
	throws SQLException
	{
		String D     = dbname + "..";
		String DBID  = "db_id('" + dbname + "')";
		String RR    = "(select number from master.dbo.spt_values where type = 'PN' and name = 'roundrobin')";
		String NAME  = "'" + dbname + ".' + u.name + '.' + o.name";

		//----- Things needed to decide what to write
		int    baseIndid;
		String partitionType;
		int    lockBits;
		int    lobComprLevel;
		boolean isRemote;
		boolean hasDroppedCols;
		try (PreparedStatement pstmt = conn.prepareStatement(""
				+ "select i.indid, v.name, o.sysstat2 & 57344, o.lobcomp_lvl, case when o.sysstat2 & 1024 = 1024 or o.sysstat & 2063 = 2051 then 1 else 0 end, \n"
				+ "    (select count(*) from " + D + "sysattributes a where a.object_type = 'TI' and a.object_info1 & 4096 = 4096 and a.object = o.id) \n"
				+ "from " + D + "sysobjects o, " + D + "sysindexes i, master.dbo.spt_values v \n"
				+ "where o.id = ? and i.id = o.id and i.indid <= 1 and v.type = 'PN' and v.number = isnull(i.partitiontype, " + RR + ") \n"))
		{
			pstmt.setQueryTimeout(10);
			pstmt.setInt(1, objectId);
			try (ResultSet rs = pstmt.executeQuery())
			{
				if ( ! rs.next() )
					throw new SQLException("Table with id " + objectId + " was not found in database '" + dbname + "'.");

				baseIndid      = rs.getInt(1);
				partitionType  = rs.getString(2);
				lockBits       = rs.getInt(3);
				lobComprLevel  = rs.getInt(4);
				isRemote       = rs.getInt(5) == 1;
				hasDroppedCols = rs.getInt(6) > 0;
			}
		}
		if ( ! "roundrobin".equals(partitionType) || isRemote )
			return null;

		StringBuilder sb = new StringBuilder();

		//----- Object_status: from the status bits, in the same order as sp_help
		List<String> statusList = new ArrayList<>();
		try (PreparedStatement pstmt = conn.prepareStatement(""
				+ "select isnull((select min(m.description) from master.dbo.sysmessages m where m.error = v.msgnum and isnull(m.langid, 0) = 0), v.name) \n"
				+ "from " + D + "sysobjects o, master.dbo.spt_values v, master.dbo.sysdatabases d \n"
				+ "where o.id = ? \n"
				+ "  and d.dbid = " + DBID + " \n"
				+ "  and isnull(v.msgnum, 0) != 17119 \n"
				+ "  and (   (v.type = 'O3' and v.number > 0 and v.number & o.sysstat3 = v.number) \n"
				+ "       or (v.type = 'O4' and v.number > 0 and v.number & o.sysstat4 = v.number) \n"
				+ "       or (v.type = 'O5' and v.number > 0 and v.number & o.sysstat5 = v.number) \n"
				+ "       or (v.type = 'O2' and o.type = 'U' and o.sysstat & 8192 != 0 and v.number = \n"
				+ "             case when o.sysstat2 & hextoint('0x20000000') != 0 or (o.sysstat2 & hextoint('0x80000000') = 0 and d.status4 & hextoint('0x80000000') != 0) \n"
				+ "                  then hextoint('0x20000000') else hextoint('0x80000000') end)) \n"
				+ "order by v.type, v.number \n"))
		{
			pstmt.setQueryTimeout(10);
			pstmt.setInt(1, objectId);
			try (ResultSet rs = pstmt.executeQuery())
			{
				while (rs.next())
					statusList.add(rs.getString(1));
			}
		}

		//----- Object
		addSqlAsText(sb, conn, ""
				+ "select 'Name' = o.name, 'Owner' = u.name, 'Object_type' = case o.type when 'U' then 'user table' else 'system table' end, \n"
				+ "    'Object_status' = convert(varchar(255), ?), 'Create_date' = convert(varchar(19), o.crdate, 0) \n"
				+ "from " + D + "sysobjects o, " + D + "sysusers u \n"
				+ "where o.id = ? and o.uid = u.uid \n"
				, statusList.isEmpty() ? "-- none --" : String.join(", ", statusList), objectId);

		//----- Columns
		addSqlAsText(sb, conn, ""
				+ "select 'Column_name' = c.name, \n"
				+ "    'Type' = isnull(convert(varchar(30), x.xtname), case t.usertype when 44 then 'unsigned smallint' when 45 then 'unsigned int' when 46 then 'unsigned bigint' else t.name end), \n"
				+ "    'Length' = convert(varchar(20), case when t.usertype in (24, 25) then c.length / @@ncharsize when t.type in (135, 155) then c.length / @@unicharsize else c.length end), \n"
				+ "    'In_row_Len' = convert(varchar(20), case when t.type = 174 then c.inrowlen / @@unicharsize else c.inrowlen end), \n"
				+ "    'Prec' = convert(varchar(20), c.prec), 'Scale' = convert(varchar(20), c.scale), 'Nulls' = convert(varchar(20), convert(int, c.status & 8) / 8), \n"
				+ "    'Not_compressed' = case when isnull(c.status2, 0) & 131072 != 0 then '1' else '0' end, \n"
				+ "    'Default_name' = object_name(c.cdefault, " + DBID + "), 'Rule_name' = object_name(c.domain, " + DBID + "), 'Access_Rule_name' = object_name(c.accessrule, " + DBID + "), \n"
				+ "    'Computed_Column_object' = object_name(c.computedcol, " + DBID + ") + case when c.status3 & 1 = 1 then ' (functional index key)' when c.status2 & 32 = 32 then ' (materialized)' when c.status2 & 16 = 16 then ' (virtual)' end, \n"
				+ "    'Identity' = convert(varchar(20), convert(int, c.status & 128) / 128), \n"
				+ "    'Object_storage' = case when isnull(c.status2, 0) & 262144 != 0 then 'in row' when c.xstatus is null then null when c.xstatus & 1 = 1 then 'off row' else 'in row' end, \n"
				+ "    'Encrypted' = case when isnull(c.status2, 0) & 128 != 0 then '1' else '0' end, \n"
				+ "    'Decrypt_Default_name' = case when isnull(c.status2, 0) & 4096 != 0 then (select object_name(a.object, " + DBID + ") from " + D + "sysattributes a where a.class = 25 and a.attribute = 1 and a.object_info1 = c.id and a.object_info2 = c.colid) end, \n"
				+ "    'Lob_compression_level' = convert(varchar(20), c.lobcomp_lvl), \n"
				+ "    'Base_type' = case when t.usertype >= 100 then (select b.name from " + D + "systypes b where b.usertype = (select min(b2.usertype) from " + D + "systypes b2 where b2.hierarchy = t.hierarchy and b2.usertype > 0)) end \n"
				+ "from " + D + "syscolumns c, " + D + "systypes t, " + D + "sysxtypes x \n"
				+ "where c.id = ? and c.usertype *= t.usertype and c.xtype *= x.xtid \n"
				+ "order by c.colid \n"
				, objectId);

		//----- Computed columns and function-based index keys: read here, written where sp_help writes them
		StringBuilder computedText = new StringBuilder();
		StringBuilder indexKeyText = new StringBuilder();
		try (PreparedStatement pstmt = conn.prepareStatement(""
				+ "select c.name, c.status2, c.status3, m.text, m.status \n"
				+ "from " + D + "syscolumns c, " + D + "syscomments m \n"
				+ "where c.id = ? and c.computedcol is not null and m.id = c.computedcol \n"
				+ "order by c.colid, m.colid2, m.colid \n"))
		{
			pstmt.setQueryTimeout(10);
			pstmt.setInt(1, objectId);
			try (ResultSet rs = pstmt.executeQuery())
			{
				String        lastName = null;
				boolean       isIndexKey = false;
				StringBuilder expr = new StringBuilder();
				String        property = null;
				boolean       more = rs.next();
				while (more)
				{
					lastName   = rs.getString(1);
					isIndexKey = (rs.getInt(3) & 1) == 1;
					property   = (rs.getInt(2) & 32) == 32 ? "materialized" : "virtual";
					expr.setLength(0);
					do
					{
						expr.append(rs.getString(4));
						more = rs.next();
					}
					while (more && lastName.equals(rs.getString(1)));

					// sp_help cuts the start and end of a function-based index key
					String text = expr.toString();
					if (isIndexKey)
						text = text.length() > 17 ? text.substring(4, text.length() - 13) : text;

					text = text.replaceAll("\\s*\\R\\s*", " ");
					if (isIndexKey)
					{
						addTextTable(indexKeyText, new String[] {"Internal_Index_Key_Name"}, new String[] {lastName});
						addTextTable(indexKeyText, new String[] {"Expression"}, new String[] {text});
					}
					else
					{
						addTextTable(computedText, new String[] {"Column_Name", "Property"}, new String[] {lastName, property});
						addTextTable(computedText, new String[] {"Text"}, new String[] {text});
					}
				}
			}
		}
		if (computedText.length() > 0)
			sb.append("Object has the following computed columns\n \n").append(computedText);

		//----- Attributes
		addSqlAsText(sb, conn, ""
				+ "select 'attribute_class' = convert(varchar(255), c.char_value), 'attribute' = convert(varchar(255), a.char_value), 'int_value' = convert(varchar(20), t.int_value), 'char_value' = convert(varchar(255), t.char_value), t.comments \n"
				+ "from " + D + "sysattributes t, master.dbo.sysattributes c, master.dbo.sysattributes a \n"
				+ "where t.object_type = 'T' and t.object = ? \n"
				+ "  and c.class = 0 and c.attribute = 0 and a.class = 0 and a.attribute = 1 \n"
				+ "  and t.class = c.object and t.class = a.object and t.attribute = a.object_info1 \n"
				+ "  and not (t.class = 3 and t.attribute = 0 and t.int_value = 0) \n"
				, objectId);

		//----- Indexes
		StringBuilder keys = new StringBuilder();
		for (int k = 1; k <= 31; k++)
		{
			String col = "index_col(" + NAME + ", i.indid, " + k + ")";
			String ord = "case when index_colorder(" + NAME + ", i.indid, " + k + ") = 'DESC' then ' DESC' end";
			if (k == 1) keys.append(col).append(" + ").append(ord);
			else        keys.append(" \n        + case when i.keycnt >= ").append(k).append(" and ").append(col).append(" is not null then ', ' + ").append(col).append(" + ").append(ord).append(" end");
		}

		StringBuilder indexes = new StringBuilder();
		addSqlAsText(indexes, conn, ""
				+ "select 'index_name' = i.name, \n"
				+ "    'index_keys' = convert(varchar(1024), " + keys + "), \n"
				+ "    'index_description' = case when i.indid = 1 or i.status2 & 512 = 512 then 'clustered' else 'nonclustered' end \n"
				+ "        + case when i.status & 2 = 2 then ', unique' end \n"
				+ "        + case when i.status & 64 = 64 or (i.status2 & 512 = 512 and i.status & 2 = 0) then ', allow duplicate rows' end \n"
				+ "        + case when i.status & 1 = 1 then ', ignore duplicate keys' end \n"
				+ "        + case when i.status & 4 = 4 then ', ignore duplicate rows' end \n"
				+ "        + case when i.status3 & 16384 = 16384  then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I3' and v.number = 16384) \n"
				+ "               when i.status3 & -32768 = -32768 then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I3' and v.number = -32768) \n"
				+ "               when i.status & 16384 = 16384    then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I' and v.number = 16384) end \n"
				+ "        + case when i.status3 & 512  = 512  then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I3' and v.number = 512)  end \n"
				+ "        + case when i.status3 & 1024 = 1024 then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I3' and v.number = 1024) end \n"
				+ "        + case when i.status4 & 1  = 1  then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I4' and v.number = 1)  end \n"
				+ "        + case when i.status4 & 2  = 2  then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I4' and v.number = 2)  end \n"
				+ "        + case when i.status4 & 16 = 16 then ', ' + (select v.name from master.dbo.spt_values v where v.type = 'I4' and v.number = 16) end, \n"
				+ "    'index_max_rows_per_page' = convert(varchar(20), i.maxrowsperpage), 'index_fillfactor' = convert(varchar(20), isnull(i.fill_factor, 0)), 'index_reservepagegap' = convert(varchar(20), isnull(i.res_page_gap, 0)), \n"
				+ "    'index_created' = convert(varchar(19), i.crdate, 0), \n"
				+ "    'index_local' = case when i.status3 & 256 = 256 then 'Partial Index' when i.status3 & 8 = 8 then 'Local Index' else 'Global Index' end, \n"
				+ "    'plldegree' = convert(varchar(20), isnull((select max(s.plldegree) from " + D + "systabstats s where s.id = i.id and s.indid = i.indid), 0)), \n"
				+ "    'disabled' = case when i.status4 & 512 = 512 then '1' else '0' end \n"
				+ "from " + D + "sysindexes i, " + D + "sysobjects o, " + D + "sysusers u \n"
				+ "where i.id = ? and i.indid > 0 and i.indid < 255 and o.id = i.id and u.uid = o.uid \n"
				+ "order by i.indid \n"
				, objectId);
		if (indexes.length() == 0)
		{
			sb.append("Object does not have any indexes.\n");
		}
		else
		{
			sb.append("Object has the following indexes\n \n").append(indexes);
			addSqlAsText(sb, conn, ""
					+ "select 'index_ptn_name' = p.name, 'index_ptn_seg' = s.name, \n"
					+ "    'index_ptn_comp' = case when p.indid = 1 then 'inherit from index' when p.status & 512 = 512 then 'index compressed' when p.status & 128 = 128 then 'none' else 'inherit from index' end \n"
					+ "from " + D + "syspartitions p, " + D + "syssegments s \n"
					+ "where p.id = ? and p.indid > 0 and p.indid < 255 and s.segment = p.segment \n"
					+ "order by p.indid, p.partitionid \n"
					, objectId);
		}
		if (indexKeyText.length() > 0)
			sb.append("Object has the following functional index keys\n \n").append(indexKeyText);

		//----- Keys added with sp_primarykey/sp_foreignkey/sp_commonkey
		StringBuilder keyColsObj = new StringBuilder("convert(varchar(80), col_name(k.id, k.key1, " + DBID + "))");
		StringBuilder keyColsRel = new StringBuilder("convert(varchar(80), isnull(col_name(k.depid, k.depkey1, " + DBID + "), '*'))");
		for (int k = 2; k <= 8; k++)
		{
			keyColsObj.append(" + ', ' + convert(varchar(80), isnull(col_name(k.id, k.key").append(k).append(", ").append(DBID).append("), '*'))");
			keyColsRel.append(" + ', ' + convert(varchar(80), isnull(col_name(k.depid, k.depkey").append(k).append(", ").append(DBID).append("), '*'))");
		}
		StringBuilder keysText = new StringBuilder();
		addSqlAsText(keysText, conn, ""
				+ "select 'keytype' = v.name, 'object' = object_name(k.id, " + DBID + "), 'related_object' = isnull(object_name(k.depid, " + DBID + "), '-- none --'), \n"
				+ "    'object_keys' = " + keyColsObj + ", 'related_keys' = " + keyColsRel + " \n"
				+ "from " + D + "syskeys k, master.dbo.spt_values v \n"
				+ "where (k.id = ? or k.depid = ?) and k.type = v.number and v.type = 'K' \n"
				+ "order by 2, 1, 3 \n"
				, objectId, objectId);
		sb.append(keysText.length() == 0 ? "No defined keys for this object.\n" : keysText.toString());

		//----- Partitions, always 'roundrobin' here
		addSqlAsText(sb, conn, ""
				+ "select 'name' = u.name + '.' + o.name, 'type' = 'base table', 'partition_type' = 'roundrobin', \n"
				+ "    'partitions' = convert(varchar(20), (select count(*) from " + D + "syspartitions p where p.id = o.id and p.indid = ?)), 'partition_keys' = convert(varchar(10), null) \n"
				+ "from " + D + "sysobjects o, " + D + "sysusers u \n"
				+ "where o.id = ? and u.uid = o.uid \n"
				, baseIndid, objectId);
		sb.append(" \n");
		addSqlAsText(sb, conn, ""
				+ "select 'partition_name' = case when p.indid = 1 then p.cdataptnname else p.name end, 'partition_id' = convert(varchar(20), p.partitionid), \n"
				+ "    'compression_level' = case when isnull(p.status, 0) & 128 > 0 then 'none' when isnull(p.status, 0) & 32 > 0 then 'page' when isnull(p.status, 0) & 16 > 0 then 'row' \n"
				+ "                             when o.sysstat3 & 4096 > 0 or o.sysstat3 & 8192 > 0 then 'inherit from table' else 'none' end, \n"
				+ "    'pages' = convert(varchar(20), data_pages(" + DBID + ", p.id, 0, p.partitionid)), 'row_count' = convert(varchar(20), row_count(" + DBID + ", p.id, p.partitionid)), \n"
				+ "    'segment' = (select s.name from " + D + "syssegments s where s.segment = p.segment), 'create_date' = convert(varchar(19), p.crdate, 0) \n"
				+ "from " + D + "syspartitions p, " + D + "sysobjects o \n"
				+ "where p.id = ? and p.indid = ? and o.id = p.id \n"
				+ "order by p.partitionid \n"
				, objectId, baseIndid);
		sb.append(" \n");
		sb.append(" Partition_Conditions\n --------------------\n NULL                \n \n");
		addSqlAsText(sb, conn, ""
				+ "select 'Avg_pages' = convert(varchar(20), avg(data_pages(" + DBID + ", p.id, 0, p.partitionid))), 'Max_pages' = convert(varchar(20), max(data_pages(" + DBID + ", p.id, 0, p.partitionid))), 'Min_pages' = convert(varchar(20), min(data_pages(" + DBID + ", p.id, 0, p.partitionid))), \n"
				+ "    'Ratio(Max/Avg)' = convert(varchar(20), case when avg(data_pages(" + DBID + ", p.id, 0, p.partitionid)) = 0 then 0 else convert(float, max(data_pages(" + DBID + ", p.id, 0, p.partitionid))) / avg(data_pages(" + DBID + ", p.id, 0, p.partitionid)) end), \n"
				+ "    'Ratio(Min/Avg)' = convert(varchar(20), case when avg(data_pages(" + DBID + ", p.id, 0, p.partitionid)) = 0 then 0 else convert(float, min(data_pages(" + DBID + ", p.id, 0, p.partitionid))) / avg(data_pages(" + DBID + ", p.id, 0, p.partitionid)) end) \n"
				+ "from " + D + "syspartitions p \n"
				+ "where p.id = ? and p.indid = ? \n"
				, objectId, baseIndid);

		//----- Lock scheme and table options
		sb.append("Table LOB compression level ").append(lobComprLevel).append("\n");
		if (hasDroppedCols)
			sb.append("Table has columns dropped by no datacopy method.\n");
		if (lockBits == 16384 || lockBits == 32768)
		{
			sb.append(lockBits == 16384 ? "Lock scheme Datapages\n" : "Lock scheme Datarows\n");
			sb.append("The 'ascinserts' attribute is not applicable to tables with datarow or datapage lock schemes.\n");
		}
		else if (lockBits == 0 || lockBits == 8192)
		{
			sb.append("Lock scheme Allpages\n");
			sb.append("The attribute 'exp_row_size' is not applicable to tables with allpages lock scheme.\n");
			sb.append("The attribute 'concurrency_opt_threshold' is not applicable to tables with allpages lock scheme.\n");
		}
		else
		{
			sb.append("Lock scheme Unknown or Corrupted\n");
		}
		sb.append(" \n");
		addSqlAsText(sb, conn, ""
				+ "select 'exp_row_size' = convert(varchar(20), i.exp_rowsize), 'reservepagegap' = convert(varchar(20), i.res_page_gap), 'fillfactor' = convert(varchar(20), i.fill_factor), 'max_rows_per_page' = convert(varchar(20), i.maxrowsperpage), \n"
				+ "    'identity_gap' = convert(varchar(20), isnull(i.identitygap, 0)), 'ascinserts' = case when i.status2 & 64 > 0 then '1' else '0' end \n"
				+ "from " + D + "sysindexes i \n"
				+ "where i.id = ? and i.indid <= 1 \n"
				, objectId);
		addSqlAsText(sb, conn, ""
				+ "select 'concurrency_opt_threshold' = convert(varchar(20), (select max(s.conopt_thld) from " + D + "systabstats s where s.id = o.id and s.indid <= 1)), \n"
				+ "    'optimistic_index_lock' = case when o.sysstat2 & 268435456 != 0 then '1' else '0' end, \n"
				+ "    'dealloc_first_txtpg' = case when o.sysstat2 & hextoint('0x20000000') != 0 or (o.sysstat2 & (hextoint('0x20000000') | hextoint('0x80000000')) = 0 and d.status4 & hextoint('0x80000000') != 0) then '1' \n"
				+ "                               when o.sysstat2 & hextoint('0x80000000') != 0 then '2' else '0' end, \n"
				+ "    'cached_index_root_page' = case when isnull(o.sysstat4, 0) & 64 != 0 then '1' else '0' end, \n"
				+ "    'recompile_factor' = (select a.object_cinfo from " + D + "sysattributes a where a.object = o.id and a.class = 26 and a.attribute = 4), \n"
				+ "    'plldegree' = convert(varchar(20), (select max(s.plldegree) from " + D + "systabstats s where s.id = o.id and s.indid <= 1)) \n"
				+ "from " + D + "sysobjects o, master.dbo.sysdatabases d \n"
				+ "where o.id = ? and d.dbid = " + DBID + " \n"
				, objectId);

		return sb.toString();
	}

	private static final List<Integer> skipSpDependsMessages = null;
//	private static final List<Integer> skipSpDependsMessages = Arrays.asList(0, 17462, 17463, 17464, 17465, 17466, 17467, 17468, 17469);
//	+-----+--------+------+-------------------------------------------------------------------------------------------------------------------------------------------------------------+------+--------+
//	|error|severity|dlevel|description                                                                                                                                                  |langid|sqlstate|
//	+-----+--------+------+-------------------------------------------------------------------------------------------------------------------------------------------------------------+------+--------+
//	|17461|0       |0     |Object does not exist in this database.                                                                                                                      |(NULL)|(NULL)  |
//	|17462|0       |0     |Things the object references in the current database.                                                                                                        |(NULL)|(NULL)  |
//	|17463|0       |0     |Things inside the current database that reference the object.                                                                                                |(NULL)|(NULL)  |
//	|17464|0       |0     |Object doesn't reference any object and no objects reference it.                                                                                             |(NULL)|(NULL)  |
//	|17465|0       |0     |The specified column (or all columns, if none was specified) in %1! has no dependencies on other objects, and no other object depends on any columns from it.|(NULL)|(NULL)  |
//	|17466|0       |0     |Dependent objects that reference column %1!.                                                                                                                 |(NULL)|(NULL)  |
//	|17467|0       |0     |Dependent objects that reference all columns in the table. Use sp_depends on each column to get more information.                                            |(NULL)|(NULL)  |
//	|17468|0       |0     |Columns referenced in stored procedures, views or triggers are not included in this report.                                                                  |(NULL)|(NULL)  |
//	|17469|0       |0     |Tables that reference this object:                                                                                                                           |(NULL)|(NULL)  |
//	+-----+--------+------+-------------------------------------------------------------------------------------------------------------------------------------------------------------+------+--------+


	@Override
	public boolean allowInspection(ObjectLookupQueueEntry entry)
	{
		if (entry == null)
			return false;

//		String dbname     = entry._dbname;
//		String objectName = entry._objectName;

		SqlObjectName sqlObj = new SqlObjectName(entry._objectName, DbUtils.DB_PROD_NAME_SYBASE_ASE, "\"", false, false, true);
		entry._sqlObject = sqlObj;

//		String schemaName = sqlObj.getSchemaName();
		String objectName = sqlObj.getObjectName();
		
		// Discard a bunch of entries
		if (objectName.indexOf("temp worktable") >= 0 ) return false;
		if (objectName.startsWith("#"))                 return false;
		if (objectName.startsWith("ObjId:"))            return false;
		if (objectName.startsWith("Obj="))              return false;
		if (objectName.startsWith("sys"))               return false;

		// Discard entries '*??', but allow '*ss' and '*sq'
		if (objectName.startsWith("*"))
		{
			if (objectName.startsWith("*ss"))
			{
				// set the database to be statement cache, so the PersistentCounterHandler.addDdl() can discard the entry if it's already stored
//				entry._dbname = PersistentCounterHandler.STATEMENT_CACHE_NAME;
				entry.setStatementCacheEntry(true);

				// ALLOW: Statement Cache entry 
			}
			else if (objectName.startsWith("*sq"))
			{
				// set the database to be statement cache, so the PersistentCounterHandler.addDdl() can discard the entry if it's already stored
//				entry._dbname = PersistentCounterHandler.STATEMENT_CACHE_NAME;
				entry.setStatementCacheEntry(true);

				// ALLOW: Prepared statements from ct_dynamic and/or 
				//        Java PreparedStatement, if jConnect URL has DYNAMIC_PREPARE=true
				//        *sq object was introduced in ASE Server is above 15.7.0 ESD#2
				// ---------------------------------
				// In earlier ASE Versions:
				// Format of the Dynamic SQL statement (prior to ASE 15.7.0 ESD#2) is:
				// *12345612345678_ffffff
				// *_SPID_StmntId#_??????
				// ---------------------------------
				// *      = just a prefix
				// 1-6    = SPID in decimal format
				// 7-15   = Statement ID, just a incremental counter
				// _      = separator
				// ffffff = Hexadecimal value for something, which I did not figure out (hashkey of the parsed SQL Text)
				// ---------------------------------
				// There is no way to say what SQL Statement that is behind the LW Procedure 
				// so just get out of here (return)
				// ---------------------------------------------------------------------------
				// Below is a SQL that can be used to track old Dynamic SQL statements
				// select SPID=convert(int,substring(ObjectName,2,6)), StmntId=convert(int,substring(ObjectName,8,8)), MemUsageKB
				// from master..monCachedProcedures
				// where ObjectName like '*%'
				//   and ObjectName not like '*ss%'
			}
 			else
 			{
 				// Get out, do NOT allow this lookup... it's an unknown type staring with '*'
				return false; 
 			}
		}
		
		// allow inspection
		return true;
	}

	/**
	 * When a new connection has been made, install some extra "stuff" in ASE if it doesn't already exists
	 */
	@Override
	public void onConnect(DbxConnection conn)
	{
		_dbmsVersion = conn.getDbmsVersionNumber();
		
		// Should we install Procs
		try
		{
			if (_dbmsVersion >= Ver.ver(15,7))
			{
				// do not install use: sp_showoptstats instead
			}
			else if (_dbmsVersion >= Ver.ver(15,0))
				AseConnectionUtils.checkCreateStoredProc(conn, Ver.ver(15,0),     "sybsystemprocs", "sp__optdiag", VersionInfo.SP__OPTDIAG_CRDATE, VersionInfo.class, "sp__optdiag_v1_15_0.sql", "sa_role");
			else
				AseConnectionUtils.checkCreateStoredProc(conn, Ver.ver(12,5,0,3), "sybsystemprocs", "sp__optdiag", VersionInfo.SP__OPTDIAG_CRDATE, VersionInfo.class, "sp__optdiag_v1_9_4.sql", "sa_role");
		}
		catch (Exception e)
		{
			// the checkCreateStoredProc, writes information to error log, so we don't need to do it again.
		}
		// TODO Auto-generated method stub
		
	}

	@Override
	public List<DdlDetails> doObjectInfoLookup(DbxConnection conn, ObjectLookupQueueEntry qe, PersistentCounterHandler pch)
	{
//		final String originDbname     = qe._dbname;
		final String dbname           = qe._dbname;
		      String objectName       = qe._objectName;
		final String originObjectName = qe._objectName;
		final String source           = qe._source;
		final String dependParent     = qe._dependParent;
		final int    dependLevel      = qe._dependLevel;

		// FIXME: dbname  can be a Integer
		// FIXME: objName can be a Integer
		// Do the lookup, then check _ddlCache if it has been stored.

		// Check if the input is a: Statement Cache object
		boolean isStatementCache = false;
		if (qe.isStatementCacheEntry() ||  objectName.startsWith("*ss") || objectName.startsWith("*sq") ) // *sq in ASE 15.7 esd#2, DynamicSQL can/will end up in statement cache
		{
			isStatementCache = true;
		}


		// Statement Cache objects
		if (isStatementCache)
		{
			DdlDetails entry = new DdlDetails(PersistentCounterHandler.STATEMENT_CACHE_NAME, objectName);
			entry.setCrdate( new Timestamp(System.currentTimeMillis()) );
			entry.setSource( source );
			entry.setDependLevel( dependLevel );
			entry.setOwner("ssql");
			entry.setType("SS");
			entry.setSampleTime( new Timestamp(System.currentTimeMillis()) );

			int sep = objectName.indexOf('_');
			String ssqlid = objectName.substring(3, sep);
			//haskey = objectName.substring(sep+1, objectName.length()-3);

			// Get the ExecPlanCache
			if (ExecPlanCache.hasInstance())
			{
				ExecPlanCache xmlPlanCache = ExecPlanCache.getInstance();
				if ( xmlPlanCache.isPlanCached(objectName) )
				{
					entry.setObjectText( "Xml Plan was cached, so only showing the XML Plan... fetched with: select show_cached_plan_in_xml(" + ssqlid + ", 0, 0)" ); 
					entry.setExtraInfoText( xmlPlanCache.getPlan(objectName) );
					
					// Since we got the XML info without talking to the DBMS, there is no need to sleep since we didn't produce any "load" at it... 
					entry.setSleepOption(false);
					return Arrays.asList(entry);  // <<<<<<<<<<------------<<<<<<<<<<------------<<<<<<<<<<------------
				}
			}
			
			if (_dbmsVersion < Ver.ver(15,7))
			{
				String sql = 
						"set switch on 3604 with no_info \n" +
						"dbcc prsqlcache(" + ssqlid + ", 1) "; // 1 = also prints showplan"

					try	(AseSqlScript ss = new AseSqlScript(conn, 10, false)) 
					{
						ss.setUseGlobalMsgHandler(false);
						ss.setMsgPrefix("dbcc prsqlcache:" + dbname + "." + objectName + ": ");
						
						entry.setObjectText( ss.executeSqlStr(sql, true) ); 
						pch.incDdlLookupIssue(ss.getLastSqlException());
					}
					catch (SQLException e) 
					{ 
						pch.incDdlLookupIssue(e);
						entry.setObjectText( e.toString() ); 
					}
			}
			
			if (_dbmsVersion >= Ver.ver(15,7))
			{
				//-----------------------------------------------------------
				// From Documentation on: show_cached_plan_in_xml(statement_id, plan_id, level_of_detail)
				//-----------------------------------------------------------
				// statement_id
				//			     is the object ID of the lightweight procedure (A procedure that can be created and invoked 
				//			     internally by Adaptive Server). This is the SSQLID from monCachedStatement.
				// 
				// plan_id
				//			     is the unique identifier for the plan. This is the PlanID from monCachedProcedures. 
				//			     A value of zero for plan_id displays the showplan output for all cached plans for the indicated SSQLID.
				// 
				// level_of_detail
				//			     is a value from 0 - 6 indicating the amount of detail show_cached_plan_in_xml returns (see Table 2-6). 
				//			     level_of_detail determines which sections of showplan are returned by show_cached_plan_in_xml. 
				//			     The default value is 0.
				// 
				//			     The output of show_cached_plan_in_xml includes the plan_id and these sections:
				// 
				//			         parameter - contains the parameter values used to compile the query and the parameter values 
				//			                     that caused the slowest performance. The compile parameters are indicated with the 
				//			                     <compileParameters> and </compileParameters> tags. The slowest parameter values are 
				//			                     indicated with the <execParameters> and </execParameters> tags. 
				//			                     For each parameter, show_cached_plan_in_xml displays the:
				//			                        Number
				//			                        Datatype
				//			                        Value:    values that are larger than 500 bytes and values for insert-value statements 
				//			                                  do not appear. The total memory used to store the values for all parameters 
				//			                                  is 2KB for each of the two parameter sets.
				// 
				//			         opTree    - contains the query plan and the optimizer estimates. 
				//			                     The opTree section is delineated by the <opTree> and </opTree> tags.
				// 
				//			         execTree  - contains the query plan with the lava operator details. 
				//			                     The execTree section is identified by the tags <execTree> and </execTree>.
				//
				// level_of_detail parameter opTree execTree
				// --------------- --------- ------ --------
				// 0 (the default)       YES    YES         
				// 1                     YES                
				// 2                            YES         
				// 3                                     YES
				// 4                            YES      YES
				// 5                     YES             YES
				// 6                     YES    YES      YES
				//-----------------------------------------------------------

				String sql = "select show_cached_plan_in_xml(" + ssqlid + ", 0, 0)";

				boolean rejectPlan = false;
				String xmlPlan = "";
				try
				{
					Statement stmnt = conn.createStatement();
					stmnt.setQueryTimeout(10);
					
					ResultSet rs = stmnt.executeQuery(sql);

					StringBuilder sb = new StringBuilder();
					sb.append(sql).append("\n");
					sb.append("------------------------------------------------------------------\n");
					while (rs.next())
					{
						String xmlStr = rs.getString(1); 
						sb.append(xmlStr);

						rejectPlan = ExecPlanCacheAse.rejectPlan(objectName, xmlStr);
						
						// Add it to the ExecPlanCache
						if (ExecPlanCache.hasInstance() && ! rejectPlan)
						{
							ExecPlanCache.getInstance().setPlan(objectName, xmlStr);
							xmlPlan = xmlStr;
						}
					}
					rs.close();
					stmnt.close();

					entry.setExtraInfoText( sb.toString().trim() );
				}
				catch(SQLException e)
				{
					pch.incDdlLookupIssue(e);
					String msg = "Problems getting text from Statement Cache about '" + objectName + "'. Msg=" + e.getErrorCode() + ", Text='" + e.getMessage() + "'. Caught: " + e;
					_logger.warn(msg); 
					entry.setExtraInfoText( msg );
				}
				
				// If the status of the plan is "not good enough", lets not save it... Hopefully we will get a better plan at next attempt.
				if (rejectPlan)
					return Collections.emptyList();   // <<<<<<<<<<------------<<<<<<<<<<------------<<<<<<<<<<------------
				
				// Get SQL Text from the XML Plan
				// Then parse the SQL Text, and get tables... Then send of those table to a new DDL Lookup
				if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_xmlPlan_parseAndSendTables, DEFAULT_xmlPlan_parseAndSendTables))
				{
					//Not sure if the below is ready YET, the SqlParserUtils.getTables() probably needs a bit more work...
					String sqlText = XmlPlanAseUtils.getSqlStatement(xmlPlan);
					
					// Get list of tables in the SQL Text and add them for a DDL Lookup/Store
					Set<String> tableList = SqlParserUtils.getTables(sqlText);
					for (String tableName : tableList)
						pch.addDdl(dbname, tableName, this.getClass().getSimpleName() + ".xmlPlan.sql");
				}
			}

			// Return the list of objects to be STORED in DDL Storage
			return Arrays.asList(entry);  // <<<<<<<<<<------------<<<<<<<<<<------------<<<<<<<<<<------------

		}
		else // all other objects
		{
//			// Keep a list of objects we need to work with
//			// because: if we get more than one proc/table with different owners
//			ArrayList<DdlDetails> objectList = new ArrayList<DdlDetails>();
//			
//			// Remove any "dbname" or "schemaName" from the objectName if it has any
//			// The lookup below will add entries for ALL tables with the name (if there are several tables with same name, the lookup will add ALL tables)
//			SqlObjectName sqlObjectName = new SqlObjectName(conn, objectName);
//			objectName = sqlObjectName.getObjectName();
//			
//			// get TYPE, OWNER CREATION_TIME and DBNAME where the record(s) was found 
//			String sql = ""
//					+ "declare @objectname varchar(255) \n"
//					+ "select @objectname = '" + objectName + "' \n"
//					+ "if exists (select 1 from " + dbname + ".dbo.sysobjects o, " + dbname + ".dbo.sysusers u where o.name = @objectname and o.uid = u.uid) \n"
//					+ "begin \n"
//					+ "    select o.type, u.name, o.crdate, '" + dbname + "' \n"
//					+ "    from " + dbname + ".dbo.sysobjects o, " + dbname + ".dbo.sysusers u \n"
//					+ "    where o.name = @objectname \n"
//					+ "      and o.uid = u.uid \n"
//					+ "end \n"
//					+ "else if ( substring(@objectname, 1, 3) = 'sp_' ) \n"
//					+ "begin \n"
//					+ "    select o.type, u.name, o.crdate, 'sybsystemprocs' \n"
//					+ "    from sybsystemprocs.dbo.sysobjects o, sybsystemprocs.dbo.sysusers u \n"
//					+ "    where o.name = @objectname \n"
//					+ "      and o.uid = u.uid \n"
//					+ "end \n"
//					+ "else \n"
//					+ "begin \n"
//					+ "    -- create a empty/dummy ResultSet with NO rows\n"
//					+ "    select '', '', convert(datetime, null), '' from sysobjects where id is null \n"
//					+ "end \n"
//					+ "";
//				
//			try ( Statement statement = conn.createStatement(); ResultSet rs = statement.executeQuery(sql) )
//			{
//				while(rs.next())
//				{
//					DdlDetails entry = new DdlDetails();
//					
////					entry.setDbname          ( dbname );
//					entry.setSearchDbname    ( dbname );
//					entry.setObjectName      ( objectName );
//					entry.setSearchObjectName( originObjectName ); // NOT Stored in DDL Store, used for: isDdlDetailsStored(), markDdlDetailsAsStored()
//					entry.setSource          ( source );
//					entry.setDependParent    ( dependParent );
//					entry.setDependLevel     ( dependLevel );
//					entry.setSampleTime      ( new Timestamp(System.currentTimeMillis()) );
//
//					entry.setType            ( rs.getString   (1) );
//					entry.setOwner           ( rs.getString   (2) );
//					entry.setCrdate          ( rs.getTimestamp(3) );
//					entry.setDbname          ( rs.getString   (4) );
//
//					objectList.add(entry);
//				}
//			}
//			catch (SQLException e)
//			{
//				_logger.error("Problems Getting basic information about DDL for dbname='" + dbname + "', objectName='" + objectName + "', source='" + source + "', dependLevel=" + dependLevel + ". Skipping DDL Storage of this object. Caught: " + e);
//				return null;
//			}

			// Get a list of DBMS Object we want to get information for!
			List<DdlDetails> objectList = getDbmsObjectList(conn, pch, dbname, objectName, source, dependParent, dependLevel);
			
			// The object was NOT found
			if (objectList.isEmpty())
			{
				// if the source originates from an "xmlPlan.sql" (which is parsed for tables and sent of for DDL Storage) 
				// the dbname is "unknown" and most likely "tempdb", which is faulty
				// so we might have to look in "all" databases for the objectName...
				if (source.indexOf(".xmlPlan.sql") != -1)
				{
					// Get list of all accessible databases, and try to get objects from those databases
					try
					{
						List<String> dbList = AseConnectionUtils.getDatabaseList(conn);
						for (String db : dbList)
						{
							objectList = getDbmsObjectList(conn, pch, db, objectName, source, dependParent, dependLevel);
							if ( ! objectList.isEmpty() )
								break;
						}
					}
					catch (SQLException ex)
					{
						pch.incDdlLookupIssue(ex);
						_logger.error("Problems getting database list from DBMS. Caught: " + ex, ex);
						return Collections.emptyList();   // <<<<<<<<<<------------<<<<<<<<<<------------<<<<<<<<<<------------
					}
				}

				// after all-DB-Lookup (if we did that) is still NOT FOUND, then add it to the "skip" list
				if (objectList.isEmpty())
				{
					// If the future, do NOT do lookup of this table.
					pch.markDdlDetailsAsDiscarded(dbname, originObjectName);

					_logger.info("DDL Lookup: Can't find any information (or it's a disabled trigger) for dbname='" + dbname + "', objectName='" + objectName + "', source='" + source + "', dependLevel=" + dependLevel + ". Skipping DDL Storage of this object. Also adding it to the 'discard' list.");
					return Collections.emptyList();   // <<<<<<<<<<------------<<<<<<<<<<------------<<<<<<<<<<------------
				}
			}

			// Add entries that should be stored to this list
			List<DdlDetails> returnList = new ArrayList<>();
			
			//----------------------------------------------------------------------------------
			// Do lookups of the entries found in the DBMS Dictionary
			//----------------------------------------------------------------------------------
			for (DdlDetails entry : objectList)
			{
				String type = entry.getType();

				// Type definition from ASE 15.7, manual
				//   C  - computed column
				//   D  - default
				//   DD - decrypt default
				//   F  - SQLJ function
				//   N  - partition condition
				//   P  - Transact-SQL or SQLJ procedure
				//   PP - the predicate of a privilege
				//   PR - prepare objects (created by Dynamic SQL)
				//   R  - rule
				//   RI - referential constraint
				//   S  - system table
				//   TR - trigger
				//   U  - user table
				//   V  - view
				//   XP - extended stored procedure.

				if ( "U".equals(type) || "S".equals(type) )
				{
					// This should be stored
					returnList.add(entry);
					
					//--------------------------------------------
					// Plain SQL if we can: much cheaper for the server, and has the real base type of user datatypes
					String objectText = null;
					boolean sqlFailed = false;
					if (_dbmsVersion >= Ver.ver(16,0) && Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_table_useSql, DEFAULT_table_useSql))
					{
						try
						{
							objectText = getTableTextUsingSql(conn, entry.getDbname(), entry.getObjectId());
							if (objectText != null)
								pch.incDdlMetadataSql();
						}
						catch (SQLException ex)
						{
							sqlFailed = true;
							pch.incDdlMetadataFallback();
							pch.incDdlLookupIssue(ex);
							_logger.warn("DDL Lookup. Problems Getting TABLE information using SQL, trying with 'sp_help' instead, for: " + entry.getFullObjectName() + ". Caught: " + ex);
						}
					}

					String sql;
					if (objectText != null)
					{
						entry.setObjectText( objectText );
					}
					else
					{
						if ( ! sqlFailed )
							pch.incDdlMetadataSpHelp();

						// Just do sp_help, or use ddlgen.jar to get info
						sql = "exec " + entry.getDbname() + "..sp_help '" + entry.getSchemaAndObjectName() + "' ";

						try	(AseSqlScript ss = new AseSqlScript(conn, 10, false))
						{
							ss.setUseGlobalMsgHandler(false);
							ss.setMsgPrefix("sp_help:" + entry.getFullObjectName() + ": ");

							entry.setObjectText( ss.executeSqlStr(sql, true) );
							pch.incDdlLookupIssue(ss.getLastSqlException());
						}
						catch (SQLException e)
						{
							pch.incDdlLookupIssue(e);
							entry.setObjectText( e.toString() );
						}
					}

					//--------------------------------------------
					// GET sp__optdiag
					if (pch.getConfig_doGetStatistics())
					{
						if (_dbmsVersion >= Ver.ver(15,7))
						{
							sql = "exec " + entry.getDbname() + "..sp_showoptstats '" + entry.getSchemaAndObjectName() + "' ";

							try
							{
								Statement stmnt = conn.createStatement();
								stmnt.setQueryTimeout(10);
								
								ResultSet rs = stmnt.executeQuery(sql);

								StringBuilder sb = new StringBuilder();
								sb.append(sql).append("\n");
								sb.append("------------------------------------------------------------------\n");
								while (rs.next())
								{
									sb.append(rs.getString(1));
								}
								rs.close();
								stmnt.close();

								entry.setOptdiagText( sb.toString().trim() );
							}
							catch(SQLException e)
							{
								pch.incDdlLookupIssue(e);
								String msg = "Problems getting sp_showoptstats, using sql '" + sql + "'. Msg=" + e.getErrorCode() + ", Text='" + e.getMessage() + "'. Caught: " + e;
								//_logger.warn(msg); 
								entry.setOptdiagText( msg );
							}
						}
						else
						{
							// do SP_OPTDIAG, but only on UNPARTITIONED tables
							sql="declare @partitions int \n" +
								"select @partitions = count(*) \n" +
								"from " + entry.getDbname() + "..sysobjects o, " + entry.getDbname() + "..sysusers u, " + entry.getDbname() + "..syspartitions p \n" +
								"where o.name  = '" + entry.getObjectName() + "' \n" +
								"  and u.name  = '" + entry.getOwner() + "' \n" +
								"  and o.id    = p.id \n" +
								"  and o.uid   = o.uid \n" +
								"  and p.indid = 0 \n" +
								"                  \n" +
								"if (@partitions > 1) \n" +
								"    print 'Table is partitioned, and this is not working so well with sp__optdiag, sorry.' \n" +
								"else \n" +
								"    exec " + entry.getDbname() + "..sp__optdiag '" + entry.getSchemaAndObjectName() + "' \n" +
								"";

							try	(AseSqlScript ss = new AseSqlScript(conn, 10, false)) 
							{
								ss.setUseGlobalMsgHandler(false);
								ss.setMsgPrefix("sp__optdiag:" + entry.getFullObjectName() + ": ");

								entry.setOptdiagText( ss.executeSqlStr(sql, true) ); 
								pch.incDdlLookupIssue(ss.getLastSqlException());
							} 
							catch (SQLException e) 
							{ 
								pch.incDdlLookupIssue(e);
								entry.setOptdiagText( e.toString() ); 
							}
						}
					}
		
					//--------------------------------------------
					// GET SOME OTHER STATISTICS
					sql = "exec " + entry.getDbname() + "..sp_spaceused '" + entry.getSchemaAndObjectName() + "', 1 ";  // ,1 = get details on indexes
	
					try	(AseSqlScript ss = new AseSqlScript(conn, 10, false)) 
					{
						ss.setUseGlobalMsgHandler(false);
						ss.setMsgPrefix("sp_spaceused:" + entry.getFullObjectName() + ": ");

						entry.setExtraInfoText( ss.executeSqlStr(sql, true) ); 
						pch.incDdlLookupIssue(ss.getLastSqlException());
					} 
					catch (SQLException e) 
					{ 
						pch.incDdlLookupIssue(e);
						entry.setExtraInfoText( e.toString() ); 
					}

					// TODO: more info to save
					// - datachange(table_name, partition_name, column_name)
					// - can we get some other statistics from sysstatistics
					//   like when was statistics updated for this table
					// - function: derived_stats(objnamme|id, indexname|indexid, [ptn_name|ptn_id], 'stats')
					//             stats = dpcr | data page cluster ratio
					//                     ipcr | index page cluster ratio
					//                     drcr | data row cluster ratio
					//                     lgio | large io efficiency
					//                     sput | space utilization
					//             to get Cluster Ratio etc...
					//                          SELECT name AS index_name
					//                              , indid AS index_id
					//                              , derived_stat(id, indid, 'data page cluster ratio')  AS [data page cluster ratio]
					//                              , derived_stat(id, indid, 'index page cluster ratio') AS [index page cluster ratio]
					//                              , derived_stat(id, indid, 'data row cluster ratio')   AS [data row cluster ratio]
					//                              , derived_stat(id, indid, 'large io efficiency')      AS [large io efficiency]
					//                              , derived_stat(id, indid, 'space utilization')        AS [space utilization]
					//                          FROM <dbname>.dbo.sysindexes
					//                          WHERE id = <objectid>
					// - try to calculate "if tab has a lot of unused space / fragmented"

				}

				else if (
					   "P" .equals(type) // Proecedure
				    || "TR".equals(type) // Trigger
				    || "V" .equals(type) // View
				    || "D" .equals(type) // Default
				    || "R" .equals(type) // Rule
				    || "XP".equals(type)) // eXtened Procedure
				{
					// This should be stored
					returnList.add(entry);
					
					//--------------------------------------------
					// GET OBJECT TEXT
					String sql = " select c.text "
						+ " from " + entry.getDbname() + "..sysobjects o, " + entry.getDbname() + "..syscomments c, " + entry.getDbname() + "..sysusers u \n"
						+ " where o.name = '" + entry.getObjectName() + "' \n"
						+ "   and u.name = '" + entry.getOwner()      + "' \n" 
						+ "   and o.id   = c.id \n"
						+ "   and o.uid  = u.uid \n"
						+ " order by c.number, c.colid2, c.colid ";
	
					String sqlText = "";

					try (Statement statement = conn.createStatement(); ResultSet rs = statement.executeQuery(sql) )
					{
						while(rs.next())
						{
							sqlText += rs.getString(1);
						}

						entry.setObjectText( sqlText );
					}
					catch (SQLException e)
					{
						pch.incDdlLookupIssue(e);
						entry.setObjectText( e.toString() );
					}

					//--------------------------------------------
					// if VIEW: Possibly parse the SQL statement and extract Tables, send those tables to 'DDL Storage'...
					// This so we can lookup size etc of those tables...
					// LATER: net.sf.jsqlparser.util.TablesNamesFinder didn't yet support 'create view...'
					// So we have to view with implementing this!
					if ("V".equals(type) && StringUtil.hasValue(sqlText))
					{
						if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_view_parseAndSendTables, DEFAULT_view_parseAndSendTables))
						{
							Set<String> tableList = SqlParserUtils.getTables(sqlText);
//							List<String> tableList = Collections.emptyList();
//							try
//							{
//								tableList = SqlParserUtils.getTables(sqlText, true); 
//							}
//							catch (ParseException pex) 
//							{ 
//								_logger.warn("Problems Parsing VIEW '" + entry.getObjectName() + "' to get table names. SqlText=|" + sqlText + "|. Skipping and continuing...", pex);
//							}
								
							// Post to DDL Storage, for lookup
							for (String tableName : tableList)
							{
								pch.addDdl(dbname, tableName, this.getClass().getSimpleName() + ".resolve.view");
							}

							// Add table list to the saved entry
							entry.setExtraInfoText( "TableList: " + StringUtil.toCommaStr(tableList) ); 
						}
					}
				}
				else
				{
					// Unknown type
					// DO NOT STORE --- returnList.add(entry);
					continue;
				}
	
				//--------------------------------------------
				// GET sp_depends
				if (pch.getConfig_doSpDepends())
				{
					String sql = "exec " + entry.getDbname() + "..sp_depends '" + entry.getSchemaAndObjectName() + "' "; 
					
					try	(AseSqlScript ss = new AseSqlScript(conn, 10, false)) 
					{
						ss.setUseGlobalMsgHandler(false);
						ss.setMsgPrefix("sp_depends:" + entry.getFullObjectName() + ": ");
						//ss.setSybMessageNumberDebug(true);

						entry.addDependsText( ss.executeSqlStr(sql, true) ); 
						pch.incDdlLookupIssue(ss.getLastSqlException());
					} 
					catch (SQLException e) 
					{ 
						pch.incDdlLookupIssue(e);
						entry.addDependsText( e.toString() ); 
					}
		
					if (pch.getConfig_addDependantObjectsToDdlInQueue())
					{
						sql = "exec " + entry.getDbname() + "..sp_depends '" + entry.getOwner() + "." + entry.getObjectName() + "' "; 
		
						ArrayList<String> dependList = new ArrayList<String>();
						try
						{
							Statement statement = conn.createStatement();
							ResultSet rs = statement.executeQuery(sql);
							ResultSetMetaData rsmd = rs.getMetaData();
		
							// lets search for 'object' column, in no case, if it changes...
							int object_pos = -1;
							for (int c=1; c<=rsmd.getColumnCount(); c++)
							{
								if (rsmd.getColumnLabel(c).toLowerCase().equals("object"))
								{
									object_pos = c;
									break;
								}
							}
							if (object_pos > 0)
							{
								while(rs.next())
								{
									// Get the dependent object name
									String depOnObjectName = rs.getString(object_pos);
		
									// Strip off the beginning of the string, which holds the owner
									// example: "dbo.sp_addmessage"
									int beginIndex = depOnObjectName.indexOf('.') + 1;
									if (beginIndex < 0)
										beginIndex = 0;
									String shortObjName = depOnObjectName.substring(beginIndex);

									dependList.add(shortObjName);

									// Don't add SystemProcedure/systemTables dependencies
									if ( ! shortObjName.startsWith("sp_") && ! shortObjName.startsWith("sys"))
									{
										pch.addDdl(entry.getDbname(), shortObjName, source, objectName, dependLevel + 1);
									}
								}
							}
							else
							{
								_logger.debug("When getting dependent objects using 'sp_depends', I was expecting a column named 'object'. But it wasn't found. The result set had " + rsmd.getColumnCount() + " columns. Skipping lookup for dependent object for '" + entry.getFullObjectName() + "'.");
							}
							rs.close();
							statement.close();
						}
						catch (SQLException e)
						{
							// If we didn't have any results for the table, then:
							// java.sql.SQLException: JZ0R2: No result set for this query.
							if ( ! "JZ0R2".equals(e.getSQLState()) )
							{
								pch.incDdlLookupIssue(e);
								_logger.warn("Problems getting 'sp_depends' for table '" + entry.getFullObjectName() + "'. SqlState='" + e.getSQLState() + "', Caught: " + e);
							}
						}
						if (dependList.size() > 0)
							entry.addDependList(dependList);
					}
				} // end: doSpDepends

			} // end: for (DdlDetails entry : objectList)

			// Return the list of objects to be STORED in DDL Storage
			return returnList;
			
		} // end: other objects than Statement Cache
	}

	/**
	 * SQL condition: the trigger 'o' (a sysobjects row with type 'TR') is enabled, same as sp_helptrigger (12.5 to 16.0).
	 * <ul>
	 *   <li>A trigger referenced by the table's instrig/updtrig/deltrig is disabled per action in the TABLE's sysstat2:
	 *       0x100000 = insert, 0x400000 = update, 0x200000 = delete</li>
	 *   <li>From 16.0, more triggers per action ("create trigger ... order N") are in sysconstraints:
	 *       status 0x400 = insert, 0x800 = update, 0x200 = delete, 0x1000 = disabled</li>
	 * </ul>
	 * "Enabled" = the trigger fires for at least one action. A trigger that isn't referenced from either place doesn't fire, so it's not enabled.
	 */
	private static String sqlTriggerIsEnabled(String dbname)
	{
		return ""
			+ "(   exists (select 1 from " + dbname + ".dbo.sysobjects t \n"
			+ "            where t.id = o.deltrig \n"
			+ "              and (   (t.instrig = o.id and t.sysstat2 & 1048576 = 0) \n"
			+ "                   or (t.updtrig = o.id and t.sysstat2 & 4194304 = 0) \n"
			+ "                   or (t.deltrig = o.id and t.sysstat2 & 2097152 = 0))) \n"
			+ "    or exists (select 1 from " + dbname + ".dbo.sysconstraints c \n"
			+ "               where c.constrid = o.id and c.status & 3584 != 0 and c.status & 4096 = 0) \n"
			+ ")";
	}

	private List<DdlDetails> getDbmsObjectList(DbxConnection conn, PersistentCounterHandler pch, String dbname, String objectName, String source, String dependParent, int dependLevel)
	{
		String originObjectName = objectName;

		// Keep a list of objects we need to work with
		// because: if we get more than one proc/table with different owners
		ArrayList<DdlDetails> objectList = new ArrayList<DdlDetails>();
		
		// Remove any "dbname" or "schemaName" from the objectName if it has any
		// The lookup below will add entries for ALL tables with the name (if there are several tables with same name, the lookup will add ALL tables)
		SqlObjectName sqlObjectName = new SqlObjectName(conn, objectName);
		objectName = sqlObjectName.getObjectName();

		// Save method parameter input dbname.
		String paramDbname = dbname;

		// Adjust dbname if 'objectName' is DB pre-qualified. (dbname.schema.objectName)
		if (sqlObjectName.hasCatalogName())
			dbname = sqlObjectName.getCatalogName();
		
		// get TYPE, OWNER CREATION_TIME and DBNAME where the record(s) was found 
		String sql = ""
				+ "declare @objectname varchar(255) \n"
				+ "select @objectname = '" + objectName.replace("'", "''") + "' \n"   // Trust that the DBMS will handle Case Sensitivity
				+ "if exists (select 1 from " + dbname + ".dbo.sysobjects o, " + dbname + ".dbo.sysusers u where o.name = @objectname and o.uid = u.uid) \n"
				+ "begin \n"
				+ "    select o.type \n"           // Type
				+ "          ,u.name \n"           // Schema Name
				+ "          ,o.name \n"           // Object Name
				+ "          ,o.id \n"             // ID
				+ "          ,o.crdate \n"         // Creation Date
				+ "          ,'" + dbname + "' \n" // dbname
				+ "    from " + dbname + ".dbo.sysobjects o, " + dbname + ".dbo.sysusers u \n"
				+ "    where o.name = @objectname \n"
				+ "      and o.uid = u.uid \n"
				+ "      and (o.type != 'TR' or " + sqlTriggerIsEnabled(dbname) + ") \n" // disabled triggers (for example from sp_depends) are not looked up
				+ "end \n"
				+ "else if ( substring(@objectname, 1, 3) = 'sp_' ) \n"
				+ "begin \n"
				+ "    select o.type \n"           // Type             
				+ "          ,u.name \n"           // Schema Name      
				+ "          ,o.name \n"           // Object Name      
				+ "          ,o.id \n"             // ID               
				+ "          ,o.crdate \n"         // Creation Date    
				+ "          ,'sybsystemprocs' \n" // dbname           
				+ "    from sybsystemprocs.dbo.sysobjects o, sybsystemprocs.dbo.sysusers u \n"
				+ "    where o.name = @objectname \n"
				+ "      and o.uid = u.uid \n"
				+ "end \n"
				+ "else \n"
				+ "begin \n"
				+ "    -- create a empty/dummy ResultSet with NO rows\n"
				+ "    select '', '', convert(datetime, null), '' from sysobjects where id is null \n"
				+ "end \n"
				+ "";
			
		try ( Statement statement = conn.createStatement(); ResultSet rs = statement.executeQuery(sql) )
		{
			while(rs.next())
			{
				DdlDetails entry = new DdlDetails();

				entry.setSearchDbname    ( paramDbname );
				entry.setObjectName      ( objectName );
				entry.setSearchObjectName( originObjectName ); // NOT Stored in DDL Store, used for: isDdlDetailsStored(), markDdlDetailsAsStored()
				entry.setSource          ( source );
				entry.setDependParent    ( dependParent );
				entry.setDependLevel     ( dependLevel );
				entry.setSampleTime      ( new Timestamp(System.currentTimeMillis()) );

				entry.setType            ( rs.getString   (1) );
				entry.setOwner           ( rs.getString   (2) );
				entry.setObjectName      ( rs.getString   (3) ); // Use the object name stored in the DBMS (for Sybase ASE it will always be stored as it was originally created)
				entry.setObjectId        ( rs.getInt      (4) );
				entry.setCrdate          ( rs.getTimestamp(5) );
				entry.setDbname          ( rs.getString   (6) );

				objectList.add(entry);
			}
		}
		catch (SQLException e)
		{
			pch.incDdlLookupIssue(e);
			_logger.error("Problems Getting basic information about DDL for dbname='" + dbname + "', objectName='" + objectName + "', source='" + source + "', dependLevel=" + dependLevel + ". Skipping DDL Storage of this object. Caught: " + e);
			return Collections.emptyList();
			//return null;
		}

		//-------------------------------------------------------------
		// Do some extra lookups... to get triggers for USER Tables
		// Store TRIGGER name in UserTable dependsList
		// and ADD the trigger name to the List of things that needs to be extracted
		ArrayList<DdlDetails> triggerList = null;
		for (DdlDetails lookupEntry : objectList)
		{
			if ("U".equals(lookupEntry.getType()))
			{
				// Get ENABLED TRIGGERS (disabled triggers are not looked up)
				sql = ""
						+ "    select o.name \n"           // Object Name
						+ "          ,o.id \n"             // ID
						+ "          ,o.crdate \n"         // Creation Date
						+ "    from " + dbname + ".dbo.sysobjects o \n"
						+ "    where o.deltrig = ? \n"     // "deltrig" holds "parent-objectid" for triggers (from version 16.0, we can have multiple ins/upd/del triggers)
						+ "      and o.type    = 'TR' \n"
						+ "      and " + sqlTriggerIsEnabled(dbname) + " \n"
						+ "";

				try ( PreparedStatement pstmt = conn.prepareStatement(sql) )
				{
					pstmt.setInt(1, lookupEntry.getObjectId());
					ResultSet rs = pstmt.executeQuery();
					while(rs.next())
					{
						DdlDetails addEntry = new DdlDetails();

						String    triggerName   =  rs.getString   (1);
						int       triggerObjId  =  rs.getInt      (2);
						Timestamp triggerCrDate =  rs.getTimestamp(3);
						
						addEntry.setSearchDbname    ( dbname );
						addEntry.setObjectName      ( triggerName );
						addEntry.setSearchObjectName( triggerName ); // NOT Stored in DDL Store, used for: isDdlDetailsStored(), markDdlDetailsAsStored()
						addEntry.setSource          ( source );
						addEntry.setDependParent    ( dependParent );
						addEntry.setDependLevel     ( dependLevel );
						addEntry.setSampleTime      ( new Timestamp(System.currentTimeMillis()) );

						addEntry.setType            ( "TR" );
						addEntry.setOwner           ( lookupEntry.getOwner() );
						addEntry.setObjectName      ( triggerName ); // Use the object name stored in the DBMS (for Sybase ASE it will always be stored as it was originally created)
						addEntry.setObjectId        ( triggerObjId );
						addEntry.setCrdate          ( triggerCrDate );
						addEntry.setDbname          ( dbname );

						// Add triggerName to >>>> TABLE's <<<< depends list
						lookupEntry.addDependList("TR:" + triggerName);

						if (triggerList == null)
							triggerList = new ArrayList<DdlDetails>();
						triggerList.add(addEntry);
					}
				}
				catch (SQLException e)
				{
					pch.incDdlLookupIssue(e);
					_logger.error("Problems Getting Table TRIGGER information about DDL for dbname='" + dbname + "', objectName='" + lookupEntry.getObjectName() + "'. Skipping TRIGGER information. Caught: " + e);
				}
				
				// Get VIEWS depends on this table...
				// Should we do this or NOT... (lets skip this now)
			}
		}
		if (triggerList != null)
			objectList.addAll(triggerList);

		return objectList;
	}
}

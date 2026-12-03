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

import java.lang.invoke.MethodHandles;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ForkJoinPool;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.AseSqlScriptReader;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;

/**
 * Execute "ad-hoc" SQL text (typed by an admin in DbxCentral: /admin/sql.html) and return everything as a JSON friendly Map.
 * <p>
 * The text is split into batches on 'go' (like SqlWindow), for Oracle, MySQL, MariaDB and DB2 also on ';' at the end of a line (and '/' for Oracle).<br>
 * Each batch may return several ResultSets, update counts and messages (SQL Server PRINT, ASE messages, Postgres NOTICE).
 * An error in one batch is reported and the next batch is executed.
 * <p>
 * Returns:
 * <pre>
 * {"dbmsProduct":"Microsoft SQL Server", "execTimeMs":12, "results":[
 *     {"type":"rs",    "batch":1, "columns":[{"name":"c1","type":"int"}], "rows":[["1"]], "rowCount":1, "truncated":false},
 *     {"type":"count", "batch":1, "rowCount":3},
 *     {"type":"msg",   "batch":1, "severity":"info|error", "text":"..."}
 * ]}
 * </pre>
 * Values are strings (formatted like SqlWindow) or null.
 */
public class AdHocSqlExecutor
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final int DEFAULT_MAX_ROWS      = 1000;
	public static final int DEFAULT_QUERY_TIMEOUT = 60;

	public static Map<String, Object> execute(DbxConnection conn, String sqlText, int maxRows, int queryTimeout)
	{
		if (maxRows      <= 0) maxRows      = DEFAULT_MAX_ROWS;
		if (queryTimeout <  0) queryTimeout = DEFAULT_QUERY_TIMEOUT;

		long startTime = System.currentTimeMillis();
		List<Map<String, Object>> results = new ArrayList<>();

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("dbmsProduct", conn.getDatabaseProductNameNoThhrow(""));
		out.put("results", results);

		// Oracle, MySQL and DB2 can only execute ONE statement per call, so ';' at the end of a line also ends a batch
		boolean semiColonHack = conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_ORACLE, DbUtils.DB_PROD_NAME_MYSQL, "MariaDB", DbUtils.DB_PROD_NAME_DB2_LUW, DbUtils.DB_PROD_NAME_DB2_ZOS);

		// The Collector's connection may have a socket/read timeout (seen: 60 s for SQL Server), which would stop a longer query with "Read timed out".
		// Let the query timeout decide instead (0 = no timeout), with a margin so the DBMS cancel arrives first.
		try { conn.setNetworkTimeout(ForkJoinPool.commonPool(), queryTimeout == 0 ? 0 : (queryTimeout + 30) * 1000); }
		catch (Throwable ex) { _logger.debug("Ad-hoc SQL: could not set the network timeout. Caught: " + ex); }

		AseSqlScriptReader sr = new AseSqlScriptReader(sqlText, true, "go");
		if (semiColonHack)
			sr.setSemiColonHack(true);
		if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_ORACLE))
			sr.setAlternativeGoTerminator("/");

		try
		{
			int batchNum = 0;
			for (String sql = sr.getSqlBatchString(); sql != null; sql = sr.getSqlBatchString())
			{
				if (StringUtil.isNullOrBlank(sql))
					continue;
				batchNum++;

				try (Statement stmt = conn.createStatement())
				{
					if (queryTimeout > 0)
						stmt.setQueryTimeout(queryTimeout);

					// One extra row: so we know if there are more rows than 'maxRows', without reading them all
					stmt.setMaxRows(maxRows + 1);

					boolean hasRs = stmt.execute(sql.trim());
					while (true)
					{
						addWarnings(results, batchNum, stmt.getWarnings());
						stmt.clearWarnings();

						if (hasRs)
						{
							// Note: ResultSetTableModel closes the ResultSet when it has read it
							results.add(toRsEntry(batchNum, stmt.getResultSet(), maxRows));
						}
						else
						{
							int updateCount = stmt.getUpdateCount();
							if (updateCount == -1)
								break; // no more results

							Map<String, Object> e = new LinkedHashMap<>();
							e.put("type"    , "count");
							e.put("batch"   , batchNum);
							e.put("rowCount", updateCount);
							results.add(e);
						}
						hasRs = stmt.getMoreResults();
					}
					addWarnings(results, batchNum, stmt.getWarnings());
				}
				catch (SQLException ex)
				{
					addSqlException(results, batchNum, ex);

					// Postgres: a failed statement in a transaction makes everything after it fail ("current transaction is aborted")
					try { if ( ! conn.getAutoCommit() ) conn.rollback(); } catch (SQLException ignore) {}
				}
			}
		}
		catch (Exception ex) // reading the batches (bad 'go' syntax etc)
		{
			addMsg(results, 0, "error", "Problems parsing the SQL text: " + ex.getMessage());
		}
		finally
		{
			sr.close();
		}

		out.put("execTimeMs", System.currentTimeMillis() - startTime);
		return out;
	}

	/**
	 * Who/where we are connected (for the status bar in the SQL Query Tool)
	 * <pre>
	 * {"vendor":"Microsoft SQL Server", "version":"16.00.4135", "versionLong":"Microsoft SQL Server 2022 ...", "serverName":"MSSQL22", "user":"sa", "sessionId":57, "database":"master"}
	 * </pre>
	 * Every value is optional (null if it could not be found out).
	 *
	 * @param serverName  The server name, if already known. null = ask the connection.<br>
	 *                    Note: Postgres does a reverse DNS lookup for it, which can take seconds; so pass the (cached) name of the Collector's connection.
	 */
	public static Map<String, Object> getConnectionInfo(DbxConnection conn, String serverName)
	{
		Map<String, Object> info = new LinkedHashMap<>();
		info.put("vendor"     , conn.getDatabaseProductNameNoThhrow(null));
		try { info.put("version"    , conn.getMetaData().getDatabaseProductVersion()); } catch (Throwable ex) { info.put("version"    , null); }
		try { info.put("versionLong", conn.getDbmsVersionStr()                      ); } catch (Throwable ex) { info.put("versionLong", null); }
		info.put("serverName" , serverName != null ? serverName : conn.getDbmsServerNameNoThrow());
		info.put("user"       , getLoginName(conn));
		int sessionId = conn.getDbmsSessionId();
		info.put("sessionId"  , sessionId < 0 ? null : sessionId);
		String db = null;
		try { db = conn.getCatalog(); } catch (Throwable ignore) {}
		if (StringUtil.isNullOrBlank(db)) // Oracle has no catalog, it has a schema
			try { db = conn.getSchema(); } catch (Throwable ignore) {}
		info.put("database"   , db);
		return info;
	}

	/**
	 * The login name. For SQL Server and ASE the JDBC user name is the DATABASE user (like 'dbo'), so ask for the login: suser_name()
	 */
	private static String getLoginName(DbxConnection conn)
	{
		if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_MSSQL, DbUtils.DB_PROD_NAME_SYBASE_ASE))
		{
			try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery("select suser_name()"))
			{
				if (rs.next())
					return rs.getString(1);
			}
			catch (SQLException ignore) { /* use the JDBC user name below */ }
		}
		try { return conn.getMetaData().getUserName(); } catch (Throwable ex) { return ""; }
	}

	/**
	 * Is the login of this connection an "admin" (sysadmin, superuser, DBA...)?<br>
	 * The SQL Query Tool should not run SQL as an admin (at customers the Collector should NOT use a privileged login).
	 * <p>
	 * When we can't tell (an unknown DBMS, or the check fails) we answer as if it IS an admin: better safe than sorry.
	 *
	 * @return null if it's NOT an admin, else the reason (a text for the user)
	 */
	public static String getPrivilegedLoginReason(DbxConnection conn)
	{
		String user = getLoginName(conn);

		String sql = null;
		String what;
		if      (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_MSSQL))
		{
			sql  = "select is_srvrolemember('sysadmin')"; // 1 = yes
			what = "a member of 'sysadmin'";
		}
		else if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_SYBASE_ASE))
		{
			sql  = "select case when show_role() like '%sa_role%' or show_role() like '%sso_role%' then 1 else 0 end";
			what = "has 'sa_role' or 'sso_role'";
		}
		else if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_POSTGRES))
		{
			// Superuser, or the cloud "admin" roles (AWS RDS, GCP Cloud SQL, Azure), which are not real superusers
			sql  = "select case when (select rolsuper from pg_roles where rolname = current_user) "
			     + "  or exists (select 1 from pg_roles r where r.rolname in ('rds_superuser', 'cloudsqlsuperuser', 'azure_pg_admin') and pg_has_role(current_user, r.oid, 'member')) "
			     + "then 1 else 0 end";
			what = "a superuser (or member of rds_superuser, cloudsqlsuperuser or azure_pg_admin)";
		}
		else if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_ORACLE))
		{
			sql  = "select case when user in ('SYS', 'SYSTEM') or sys_context('USERENV', 'ISDBA') = 'TRUE' "
			     + "  or exists (select 1 from session_roles where role = 'DBA') then 1 else 0 end from dual";
			what = "SYS, SYSTEM, SYSDBA or has the 'DBA' role";
		}
		else if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_MYSQL, "MariaDB"))
		{
			// GRANTEE looks like: 'user'@'host'
			sql  = "select count(*) from information_schema.USER_PRIVILEGES "
			     + "where GRANTEE = concat('''', substring_index(current_user(), '@', 1), '''@''', substring_index(current_user(), '@', -1), '''') "
			     + "  and PRIVILEGE_TYPE in ('SUPER', 'SYSTEM_USER')";
			what = "has the 'SUPER' or 'SYSTEM_USER' privilege";
		}
		else if (conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_DB2_LUW))
		{
			sql  = "select count(*) from table(sysproc.auth_list_authorities_for_authid(session_user, 'U')) a "
			     + "where a.authority in ('SYSADM', 'DBADM', 'SECADM') "
			     + "  and 'Y' in (a.d_user, a.d_group, a.d_public, a.role_user, a.role_group, a.role_public, a.d_role)";
			what = "has SYSADM, DBADM or SECADM authority";
		}
		else
		{
			return "Can't check if the login '" + user + "' is an admin for '" + conn.getDatabaseProductNameNoThhrow("this DBMS") + "', so it's treated as one.";
		}

		try (Statement stmt = conn.createStatement(); ResultSet rs = stmt.executeQuery(sql))
		{
			int isAdmin = rs.next() ? rs.getInt(1) : 1;
			if (isAdmin == 0)
				return null;
			return "The Collector's login '" + user + "' is an admin (" + what + ").";
		}
		catch (SQLException ex)
		{
			_logger.info("SQL Query Tool: could not check if the login '" + user + "' is an admin, treating it as one. SQL=" + sql + ", Caught: " + ex);
			return "Could not check if the login '" + user + "' is an admin (" + ex.getMessage() + "), so it's treated as one.";
		}
	}

	private static Map<String, Object> toRsEntry(int batchNum, ResultSet rs, int maxRows)
	throws SQLException
	{
		ResultSetTableModel rstm = new ResultSetTableModel(rs, false, "AdHocSql", null, -1, -1, false, null, null);

		int rowCount = rstm.getRowCount();
		int colCount = rstm.getColumnCount();
		boolean truncated = rowCount > maxRows;
		if (truncated)
			rowCount = maxRows;

		List<Map<String, Object>> columns = new ArrayList<>();
		for (int c = 0; c < colCount; c++)
		{
			Map<String, Object> col = new LinkedHashMap<>();
			col.put("name"   , rstm.getColumnName(c));
			col.put("type"   , rstm.getGuessedDbmsDatatype(c));
			col.put("numeric", isNumeric(rstm.getSqlType(c)));
			columns.add(col);
		}

		List<List<String>> rows = new ArrayList<>(rowCount);
		for (int r = 0; r < rowCount; r++)
		{
			List<String> row = new ArrayList<>(colCount);
			for (int c = 0; c < colCount; c++)
			{
				Object val = rstm.getValueAt(r, c, null);
				row.add(val == null ? null : rstm.toString(val)); // keep NULL as null (toString() would make it "")
			}
			rows.add(row);
		}

		Map<String, Object> e = new LinkedHashMap<>();
		e.put("type"     , "rs");
		e.put("batch"    , batchNum);
		e.put("columns"  , columns);
		e.put("rows"     , rows);
		e.put("rowCount" , rowCount);
		e.put("truncated", truncated);
		return e;
	}

	private static boolean isNumeric(int sqlType)
	{
		switch (sqlType)
		{
		case java.sql.Types.TINYINT:
		case java.sql.Types.SMALLINT:
		case java.sql.Types.INTEGER:
		case java.sql.Types.BIGINT:
		case java.sql.Types.REAL:
		case java.sql.Types.FLOAT:
		case java.sql.Types.DOUBLE:
		case java.sql.Types.NUMERIC:
		case java.sql.Types.DECIMAL:
			return true;
		default:
			return false;
		}
	}

	private static void addWarnings(List<Map<String, Object>> results, int batchNum, SQLWarning w)
	{
		for (; w != null; w = w.getNextWarning())
			addMsg(results, batchNum, "info", w.getMessage());
	}

	private static void addSqlException(List<Map<String, Object>> results, int batchNum, SQLException ex)
	{
		for (SQLException e = ex; e != null; e = e.getNextException())
		{
			String text = e.getMessage();
			if (e.getErrorCode() != 0 || StringUtil.hasValue(e.getSQLState()))
				text = "Msg " + e.getErrorCode() + ", SQLState " + e.getSQLState() + ": " + text;
			addMsg(results, batchNum, "error", text);
		}
		_logger.debug("Ad-hoc SQL batch " + batchNum + " failed: " + ex);
	}

	private static void addMsg(List<Map<String, Object>> results, int batchNum, String severity, String text)
	{
		Map<String, Object> e = new LinkedHashMap<>();
		e.put("type"    , "msg");
		e.put("batch"   , batchNum);
		e.put("severity", severity);
		e.put("text"    , text);
		results.add(e);
	}
}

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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.central.lmetrics;

import java.io.File;
import java.lang.invoke.MethodHandles;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.h2.tools.DeleteDbFiles;

import com.dbxtune.Version;
import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.pcs.PersistContainer;
import com.dbxtune.pcs.PersistWriterBase;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.H2UrlHelper;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;

/**
 * Keeps the Local Metrics (host monitoring of the DbxCentral machine) going while DbxCentral shuts down with H2 <code>SHUTDOWN DEFRAG</code> or <code>SHUTDOWN COMPACT</code>.
 * <p>
 * Such a shutdown/restart (for example the nightly {@link com.dbxtune.central.cleanup.CentralH2Defrag})
 * can take hours, and the DBX_CENTRAL database can't be written to in that time.
 * Other shutdowns are quick and do not use the spool.
 * So when such a shutdown starts, the samples (counters, graphs and alarms) are written to a small spool H2 database instead,
 * using the same {@link LocalMetricsPersistWriterJdbc} code (so the spool has the same tables as DBX_CENTRAL).
 * <p>
 * After the restart, when the first live sample has been saved, the spool rows are copied into DBX_CENTRAL
 * and the spool database files are deleted. If the copy fails, the files are kept and the copy is retried at the next start.
 */
public class LocalMetricsSpool
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(tools = "central", level = PropDoc.Level.ADVANCED, desc = "Keep the local metrics collector (host monitoring of the DbxCentral machine) running while DbxCentral shuts down with H2 'SHUTDOWN DEFRAG' or 'SHUTDOWN COMPACT' (for example the nightly defrag). Other shutdowns are quick and do not use the spool. The samples are written to a spool H2 database (DBX_CENTRAL_LOCAL_METRICS_SPOOL in the data directory) and copied into DBX_CENTRAL after the restart.")
	public static final String  PROPKEY_enabled = "localMetrics.spool.enabled";
	public static final boolean DEFAULT_enabled = true;

	public static final String SPOOL_DB_NAME = "DBX_CENTRAL_LOCAL_METRICS_SPOOL";

	private static DbxConnection                 _spoolConn;
	private static LocalMetricsPersistWriterJdbc _spoolWriter;
	private static int                           _spoolSampleCount;
	private static long                          _spoolOpenTime;
	private static boolean                       _spoolExistedAtOpen;

	/** Replay is only tried once per JVM (at the first live sample) */
	private static boolean _replayChecked = false;

	/** The spool database file, without the '.mv.db' suffix (as used in the H2 URL) */
	public static String getSpoolDbBaseName()
	{
		return DbxTuneCentral.getAppDataDir() + File.separator + SPOOL_DB_NAME;
	}

	/** Is the spool open (samples should go here, not to DBX_CENTRAL) */
	public static synchronized boolean isActive()
	{
		return _spoolConn != null;
	}

	/**
	 * Open the spool database. Called when DbxCentral starts its shutdown, before DBX_CENTRAL is closed.
	 *
	 * @param mainConnProp the connection properties for DBX_CENTRAL (the spool uses the same H2 URL options, user and password)
	 * @return true if the spool is open
	 */
	public static synchronized boolean open(ConnectionProp mainConnProp)
	{
		if (_spoolConn != null)
			return true;

		if ( ! Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_enabled, DEFAULT_enabled) )
		{
			_logger.info("Local Metrics spool is disabled (" + PROPKEY_enabled + "=false). Local Metrics will stop when DbxCentral shuts down.");
			return false;
		}
		if (mainConnProp == null || mainConnProp.getUrl() == null)
		{
			_logger.warn("Local Metrics spool: no connection properties for DBX_CENTRAL. Local Metrics will stop when DbxCentral shuts down.");
			return false;
		}

		try
		{
			ConnectionProp cp = new ConnectionProp(mainConnProp);
			cp.setUrl(getSpoolUrl(mainConnProp.getUrl()));
			cp.setAppName(Version.getAppName() + "-localMetricsSpool");

			_spoolExistedAtOpen = new File(getSpoolDbBaseName() + ".mv.db").exists(); // left by a copy that failed at the last start
			_spoolConn        = DbxConnection.connect(null, cp);
			_spoolWriter      = new LocalMetricsPersistWriterJdbc();
			_spoolSampleCount = 0;
			_spoolOpenTime    = System.currentTimeMillis();

			_logger.info("Local Metrics spool was opened. Local Metrics samples will be written to '" + cp.getUrl() + "' until DbxCentral has stopped. They will be copied into DBX_CENTRAL after the restart.");
			return true;
		}
		catch (Exception ex)
		{
			_logger.warn("Local Metrics spool: problems opening the spool database. Local Metrics will stop when DbxCentral shuts down. Caught: " + ex, ex);
			_spoolConn   = null;
			_spoolWriter = null;
			return false;
		}
	}

	/**
	 * The H2 URL for the spool: the same URL (options) as DBX_CENTRAL, but another file.<br>
	 * If DBX_CENTRAL isn't a H2 file database, a plain H2 file URL is used.
	 */
	private static String getSpoolUrl(String mainUrl)
	{
		String spoolFile = getSpoolDbBaseName();

		if (mainUrl.startsWith("jdbc:h2:"))
		{
			H2UrlHelper urlHelper = new H2UrlHelper(mainUrl);
			if (urlHelper.isUrlTypeFile() && urlHelper.getRawFileString() != null)
				return urlHelper.getNewUrl(spoolFile);
		}
		return "jdbc:h2:file:" + spoolFile + ";DB_CLOSE_ON_EXIT=FALSE";
	}

	/** Save one Local Metrics sample (counters, graphs and alarms) to the spool */
	public static synchronized void save(PersistContainer pc)
	{
		if (_spoolConn == null || pc == null || pc.isEmpty())
			return;

		_spoolWriter.saveLocalMetricsSample(_spoolConn, pc);
		_spoolSampleCount++;

		if (_logger.isDebugEnabled())
			_logger.debug("Local Metrics spool: saved sample " + _spoolSampleCount + " with sample time " + pc.getMainSampleTime());
	}

	/** Close the spool database. Waits for a save that is in progress. */
	public static synchronized void close()
	{
		if (_spoolConn == null)
			return;

		// Note: not dbExec(), it asks for the update count after the command, and the connection is closed by then
		try (Statement stmnt = _spoolConn.createStatement())
		{
			stmnt.execute("SHUTDOWN");
		}
		catch (SQLException ex)
		{
			_logger.info("Local Metrics spool: problems with SHUTDOWN of the spool database (closing the connection anyway). Caught: " + ex);
		}
		try { _spoolConn.close(); } catch (SQLException ignore) {}

		// Nothing written (a quick shutdown): remove the spool files, so the next start has nothing to do
		if (_spoolSampleCount == 0 && ! _spoolExistedAtOpen)
		{
			File dbFile = new File(getSpoolDbBaseName());
			DeleteDbFiles.execute(dbFile.getParent(), dbFile.getName(), true);
			_logger.info("Local Metrics spool was closed. No samples were written, so the spool database files were deleted.");
		}
		else
		{
			_logger.info("Local Metrics spool was closed. " + _spoolSampleCount + " samples were written in " + TimeUtils.msDiffNowToTimeStr(_spoolOpenTime) + " (HH:MM:SS.ms). They will be copied into DBX_CENTRAL after the restart.");
		}

		_spoolConn   = null;
		_spoolWriter = null;
	}

	/**
	 * If a spool database exists (from the last shutdown), copy its rows into DBX_CENTRAL and delete it.<br>
	 * Called after a live Local Metrics sample has been saved (so the tables in DBX_CENTRAL exist),
	 * by the thread that saves Local Metrics, which holds the lock for the main connection.<br>
	 * Only the first call in this JVM does anything.
	 *
	 * @param mainConn connection to DBX_CENTRAL
	 */
	public static void replayIfExists(DbxConnection mainConn)
	{
		if (_replayChecked)
			return;
		_replayChecked = true;

		if (isActive()) // the spool is used by this JVM (should not happen, the spool is opened at shutdown)
			return;

		if ( ! new File(getSpoolDbBaseName() + ".mv.db").exists() )
			return;

		ConnectionProp mainConnProp = mainConn.getConnProp();
		if (mainConnProp == null)
		{
			_logger.warn("Local Metrics spool: found the spool database '" + getSpoolDbBaseName() + ".mv.db', but there are no connection properties for DBX_CENTRAL. It will be copied at the next start.");
			return;
		}

		_logger.info("Local Metrics spool: found the spool database '" + getSpoolDbBaseName() + ".mv.db' from the last shutdown. Copying its rows into DBX_CENTRAL.");

		long startTime = System.currentTimeMillis();
		boolean ok = false;
		DbxConnection spoolConn = null;
		try
		{
			ConnectionProp cp = new ConnectionProp(mainConnProp);
			cp.setUrl(getSpoolUrl(mainConnProp.getUrl()) + ";IFEXISTS=TRUE");
			cp.setAppName(Version.getAppName() + "-localMetricsSpoolReplay");
			spoolConn = DbxConnection.connect(null, cp);

			ok = copyAllTables(spoolConn, mainConn);
		}
		catch (Exception ex)
		{
			_logger.error("Local Metrics spool: problems copying the spool database into DBX_CENTRAL. The spool database is kept, and the copy is tried again at the next start. Caught: " + ex, ex);
		}
		finally
		{
			if (spoolConn != null)
			{
				try (Statement stmnt = spoolConn.createStatement()) { stmnt.execute("SHUTDOWN"); } catch (SQLException ignore) {}
				try { spoolConn.close();            } catch (SQLException ignore) {}
			}
		}

		if (ok)
		{
			File dbFile = new File(getSpoolDbBaseName());
			DeleteDbFiles.execute(dbFile.getParent(), dbFile.getName(), true);
			_logger.info("Local Metrics spool: the copy into DBX_CENTRAL is done, and the spool database files were deleted. It took " + TimeUtils.msDiffNowToTimeStr(startTime) + " (HH:MM:SS.ms).");
		}
	}

	/**
	 * Copy all tables in the Local Metrics schema from the spool into DBX_CENTRAL.
	 * <ul>
	 *   <li>ALARM_ACTIVE is skipped: it's the "current state", which the live sample writes</li>
	 *   <li>Rows that already exist (primary key violation) are skipped, for example alarm history rows</li>
	 *   <li>A table that doesn't exist in DBX_CENTRAL is skipped (with a warning)</li>
	 *   <li>Only the columns that exist in both are copied (a graph line that is new in the spool is skipped, with a warning)</li>
	 * </ul>
	 * @return true if all tables were copied (rows already in DBX_CENTRAL count as copied)
	 */
	private static boolean copyAllTables(DbxConnection spoolConn, DbxConnection mainConn)
	throws SQLException
	{
		String schemaName      = LocalMetricsPersistWriterJdbc.LOCAL_METRICS_SCHEMA_NAME;
		String alarmActiveName = PersistWriterBase.getTableName(spoolConn, null, PersistWriterBase.ALARM_ACTIVE, null, false);

		List<String> spoolTables = getTables(spoolConn, schemaName);
		if (spoolTables.isEmpty())
		{
			_logger.info("Local Metrics spool: the spool database has no tables in schema '" + schemaName + "'. Nothing to copy.");
			return true;
		}

		boolean allOk      = true;
		int     totalRows  = 0;
		int     totalDups  = 0;
		Timestamp minTs    = null;
		Timestamp maxTs    = null;

		boolean oldAutoCommit = mainConn.getAutoCommit();
		try
		{
			mainConn.setAutoCommit(false);

			for (String tabName : spoolTables)
			{
				if (tabName.equalsIgnoreCase(alarmActiveName))
					continue;

				Set<String> mainCols = getColumns(mainConn, schemaName, tabName);
				if (mainCols.isEmpty())
				{
					// Not yet created by the live writer (for example a graph that needs 2 samples): create it like the spool has it
					createTableFromSpool(spoolConn, mainConn, schemaName, tabName);
					mainCols = getColumns(mainConn, schemaName, tabName);
				}
				if (mainCols.isEmpty())
				{
					_logger.warn("Local Metrics spool: the table '" + schemaName + "." + tabName + "' does not exist in DBX_CENTRAL. Skipping it (it is kept in the spool, and tried again at the next start).");
					allOk = false;
					continue;
				}

				// Note: quote with the connection's quote chars, not [name]: graph column names are labels, which may contain '[' or ']' (for example "C: [OS]")
				boolean copied = false;
				String selectSql = "select * from " + quoteId(spoolConn, schemaName) + "." + quoteId(spoolConn, tabName);
				try (Statement stmnt = spoolConn.createStatement(); ResultSet rs = stmnt.executeQuery(selectSql))
				{
					// Columns in both the spool and DBX_CENTRAL
					ResultSetMetaData rsmd = rs.getMetaData();
					List<Integer> colPos  = new ArrayList<>();
					List<String>  colName = new ArrayList<>();
					List<String>  skipped = new ArrayList<>();
					int sampleTimePos = -1;
					for (int c = 1; c <= rsmd.getColumnCount(); c++)
					{
						String name = rsmd.getColumnLabel(c);
						if (mainCols.contains(name))
						{
							colPos .add(c);
							colName.add(name);
							if ("SessionSampleTime".equalsIgnoreCase(name))
								sampleTimePos = c;
						}
						else
							skipped.add(name);
					}
					if ( ! skipped.isEmpty() )
						_logger.warn("Local Metrics spool: table '" + schemaName + "." + tabName + "', these columns do not exist in DBX_CENTRAL and are not copied: " + skipped);

					StringBuilder sb = new StringBuilder();
					sb.append("insert into ").append(quoteId(mainConn, schemaName)).append(".").append(quoteId(mainConn, tabName)).append(" (");
					for (int i = 0; i < colName.size(); i++)
						sb.append(i == 0 ? "" : ", ").append(quoteId(mainConn, colName.get(i)));
					sb.append(") values (");
					for (int i = 0; i < colName.size(); i++)
						sb.append(i == 0 ? "?" : ", ?");
					sb.append(")");
					String insertSql = sb.toString();

					int rows = 0;
					int dups = 0;
					try (PreparedStatement pstmnt = mainConn.prepareStatement(insertSql))
					{
						while (rs.next())
						{
							for (int i = 0; i < colPos.size(); i++)
								pstmnt.setObject(i + 1, rs.getObject(colPos.get(i)));

							try
							{
								pstmnt.executeUpdate();
								rows++;
							}
							catch (SQLException ex)
							{
								if ("23505".equals(ex.getSQLState())) // unique/primary key violation: the row is already there
									dups++;
								else
									throw ex;
							}

							if (sampleTimePos > 0)
							{
								Timestamp ts = rs.getTimestamp(sampleTimePos);
								if (ts != null && (minTs == null || ts.before(minTs))) minTs = ts;
								if (ts != null && (maxTs == null || ts.after (maxTs))) maxTs = ts;
							}
						}
					}
					mainConn.commit();
					copied = true;

					totalRows += rows;
					totalDups += dups;
					if (_logger.isDebugEnabled())
						_logger.debug("Local Metrics spool: copied table '" + schemaName + "." + tabName + "', rows=" + rows + ", alreadyExisted=" + dups);
				}
				catch (SQLException ex)
				{
					try { mainConn.rollback(); } catch (SQLException ignore) {}
					allOk = false;
					_logger.error("Local Metrics spool: problems copying table '" + schemaName + "." + tabName + "' into DBX_CENTRAL. Continuing with the next table (it is kept in the spool, and tried again at the next start). Caught: " + ex);
				}

				// Copied: remove it from the spool, so a retry (if another table failed) does not copy it again
				if (copied)
				{
					try (Statement stmnt = spoolConn.createStatement())
					{
						stmnt.execute("drop table " + quoteId(spoolConn, schemaName) + "." + quoteId(spoolConn, tabName));
					}
					catch (SQLException ex)
					{
						allOk = false; // keep the spool files: but the rows would be copied again at the next start
						_logger.warn("Local Metrics spool: problems dropping the copied table '" + schemaName + "." + tabName + "' from the spool. Caught: " + ex);
					}
				}
			}
		}
		finally
		{
			try { mainConn.setAutoCommit(oldAutoCommit); } catch (SQLException ignore) {}
		}

		_logger.info("Local Metrics spool: copied " + totalRows + " rows (" + totalDups + " already existed) from " + spoolTables.size() + " tables, sample times from '" + minTs + "' to '" + maxTs + "'." + (allOk ? "" : " Some tables had problems (see above)."));
		return allOk;
	}

	/**
	 * Create a table (and its indexes) in DBX_CENTRAL, using the DDL of the table in the spool (H2 'SCRIPT NODATA TABLE').<br>
	 * Only when both are H2. Problems are logged, the caller checks if the table exists afterwards.
	 */
	private static void createTableFromSpool(DbxConnection spoolConn, DbxConnection mainConn, String schemaName, String tabName)
	{
		String mainUrl = mainConn.getConnProp() == null ? null : mainConn.getConnProp().getUrl();
		if (mainUrl == null || ! mainUrl.startsWith("jdbc:h2:"))
			return;

		String scriptSql = "SCRIPT NODATA TABLE \"" + schemaName + "\".\"" + tabName + "\"";
		List<String> ddlList = new ArrayList<>();
		try (Statement stmnt = spoolConn.createStatement(); ResultSet rs = stmnt.executeQuery(scriptSql))
		{
			while (rs.next())
			{
				String ddl = rs.getString(1);
				String ddlUpper = ddl == null ? "" : ddl.trim().toUpperCase();
				if (    ddlUpper.startsWith("CREATE CACHED TABLE")
				     || ddlUpper.startsWith("CREATE TABLE")
				     || ddlUpper.startsWith("CREATE INDEX")
				     || ddlUpper.startsWith("CREATE UNIQUE INDEX")
				     || ddlUpper.startsWith("ALTER TABLE") )
				{
					ddlList.add(ddl);
				}
			}

			for (String ddl : ddlList)
				mainConn.dbExec(ddl);
			mainConn.commit();

			_logger.info("Local Metrics spool: created table '" + schemaName + "." + tabName + "' in DBX_CENTRAL (it was not yet created by the live writer), using the DDL from the spool: " + ddlList);
		}
		catch (SQLException ex)
		{
			try { mainConn.rollback(); } catch (SQLException ignore) {}
			_logger.warn("Local Metrics spool: problems creating table '" + schemaName + "." + tabName + "' in DBX_CENTRAL. ddlList=" + ddlList + ". Caught: " + ex);
		}
	}

	/** Quote an identifier with the connection's quote chars (a quote char in the name is doubled) */
	private static String quoteId(DbxConnection conn, String name)
	{
		String lq = conn.getLeftQuote();
		String rq = conn.getRightQuote();
		return lq + name.replace(rq, rq + rq) + rq;
	}

	/** Table names in a schema */
	private static List<String> getTables(DbxConnection conn, String schemaName)
	throws SQLException
	{
		List<String> list = new ArrayList<>();
		DatabaseMetaData md = conn.getMetaData();
		try (ResultSet rs = md.getTables(null, schemaName, "%", null))
		{
			while (rs.next())
			{
				String type = rs.getString("TABLE_TYPE");
				if (type != null && type.toUpperCase().contains("TABLE") && ! type.toUpperCase().contains("SYSTEM"))
					list.add(rs.getString("TABLE_NAME"));
			}
		}
		return list;
	}

	/** Column names of a table (empty if the table does not exist) */
	private static Set<String> getColumns(DbxConnection conn, String schemaName, String tabName)
	throws SQLException
	{
		Set<String> set = new LinkedHashSet<>();
		DatabaseMetaData md = conn.getMetaData();

		// The names are LIKE patterns: escape '_' and '%', and check the exact table name
		String esc = md.getSearchStringEscape();
		String schemaPattern = esc == null ? schemaName : schemaName.replace("_", esc + "_").replace("%", esc + "%");
		String tabPattern    = esc == null ? tabName    : tabName   .replace("_", esc + "_").replace("%", esc + "%");

		try (ResultSet rs = md.getColumns(null, schemaPattern, tabPattern, "%"))
		{
			while (rs.next())
			{
				if (tabName.equals(rs.getString("TABLE_NAME")) && schemaName.equals(rs.getString("TABLE_SCHEM")))
					set.add(rs.getString("COLUMN_NAME"));
			}
		}
		return set;
	}
}

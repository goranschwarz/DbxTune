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
package com.dbxtune.tools.sqlwc;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.gui.ConnectionProfile;
import com.dbxtune.gui.ConnectionProfileManager;
import com.dbxtune.sql.JdbcUrlParser;
import com.dbxtune.sql.SqlScriptExecutor;
import com.dbxtune.sql.SqlScriptExecutor.SemiColonMode;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.tools.sqlw.SqlStatementCmdSet;
import com.dbxtune.utils.AseConnectionFactory;
import com.dbxtune.utils.AseSqlScriptReader;
import com.dbxtune.utils.ConnectionProvider;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.JdbcDriverHelper;
import com.dbxtune.utils.OpenSslAesUtil;
import com.dbxtune.utils.StringUtil;

/**
 * Holds session state, active {@link DbxConnection}, formatting/execution preferences,
 * spool stream, and cross-DBMS connection/catalog helpers for {@code sqlwc}.
 */
public class SqlCliSession
implements ConnectionProvider, SqlScriptExecutor.DbContextSwitcher, AutoCloseable
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String APP_NAME = "SqlWC";

	/**
	 * Connection specification populated from CLI switches or {@code \connect}.
	 */
	public static class ConnectSpec
	{
		public String profile;
		public String vendorType;
		public String server;
		public String dbname;
		public String jdbcUrl;
		public String jdbcDriver;
		public String user;
		public String password;
		public boolean passwordExplicitlySet;

		public boolean hasConnectionTarget()
		{
			return StringUtil.hasValue(profile)
			    || StringUtil.hasValue(jdbcUrl)
			    || StringUtil.hasValue(server);
		}
	}

	/**
	 * Optional callback to prompt interactively for a missing password on a TTY.
	 */
	public interface PasswordPrompter
	{
		String promptPassword(String promptText);
	}

	private final PrintStream _baseOut;
	private final PrintStream _err;
	private PrintStream       _spoolOut;
	private File              _spoolFile;

	private DbxConnection     _conn;
	private ConnectionProp    _connProp;
	private String            _profileName  = "";
	private String            _vendorShort  = "";
	private String            _productName  = "";
	private String            _serverName   = "";
	private String            _currentDb    = "";
	private String            _loginName    = "";
	private String            _host         = "";
	private int               _sessionId    = -1;
	private boolean           _autoCommit   = true;

	// Runtime settings
	private SqlCliFormatter.Format _format             = SqlCliFormatter.Format.BOX;
	private boolean                _verticalToggle     = false;
	private boolean                _showHeaders        = true;
	private String                 _nullDisplay        = "(NULL)";
	private boolean                _explicitNullDisplay = false;
	private boolean                _timing             = false;
	private boolean                _rowCount           = true;
	private boolean                _echoSql            = false;
	private boolean                _abortOnError       = false;
	private SemiColonMode          _semiColonMode      = SemiColonMode.AUTO;
	private String                 _goTerminator       = AseSqlScriptReader.DEFAULT_sqlBatchTerminator;
	private int                    _queryTimeout       = 0;
	private int                    _maxRows            = 0;
	private boolean                _useColor           = false;
	private boolean                _interactive        = false;
	private String                 _promptTemplate     = SqlCliPrompt.DEFAULT_PROMPT;
	private String                 _prompt2Template    = null;
	private int                    _histNum            = 1;
	private File                   _origCwd;

	public SqlCliSession(PrintStream out, PrintStream err)
	{
		_baseOut = out;
		_err     = err;

		String origCwdProp = System.getProperty("DBXTUNE_ORIG_CWD");
		if (StringUtil.hasValue(origCwdProp))
			_origCwd = new File(origCwdProp);
		else
			_origCwd = new File(System.getProperty("user.dir", "."));
	}

	public PrintStream getOut()     { return (_spoolOut != null) ? _spoolOut : _baseOut; }
	public PrintStream getBaseOut() { return _baseOut; }
	public PrintStream getErr()     { return _err; }

	public File resolveFile(String path)
	{
		File f = new File(path);
		if (f.isAbsolute())
			return f;
		return new File(_origCwd, path);
	}

	public void openSpool(String path) throws IOException
	{
		closeSpool();
		File f = resolveFile(path);
		File parent = f.getParentFile();
		if (parent != null && !parent.exists())
			parent.mkdirs();
		_spoolOut  = new PrintStream(new FileOutputStream(f, false), true, StandardCharsets.UTF_8.name());
		_spoolFile = f;
	}

	public void closeSpool()
	{
		if (_spoolOut != null)
		{
			_spoolOut.flush();
			_spoolOut.close();
			_spoolOut  = null;
			_spoolFile = null;
		}
	}

	public File getSpoolFile() { return _spoolFile; }

	// ---- Connection state getters ----
	public boolean        isConnected()   { return _conn != null; }
	public ConnectionProp getConnProp()   { return _connProp; }
	public String         getProfileName(){ return _profileName; }
	public String         getVendorShort(){ return _vendorShort; }
	public String         getProductName(){ return _productName; }
	public String         getServerName() { return _serverName; }
	public String         getCurrentDb()  { return _currentDb; }
	public String         getLoginName()  { return _loginName; }
	public String         getHost()       { return _host; }
	public int            getSessionId()  { return _sessionId; }
	public boolean        isAutoCommit()  { return _autoCommit; }

	// ---- Settings getters / setters ----
	public SqlCliFormatter.Format getFormat()                      { return _format; }
	public SqlCliFormatter.Format getEffectiveFormat()             { return _verticalToggle ? SqlCliFormatter.Format.VERTICAL : _format; }
	public void                   setFormat(SqlCliFormatter.Format f) { _format = f; _verticalToggle = false; }

	public boolean isVerticalToggle()            { return _verticalToggle; }
	public void    setVerticalToggle(boolean b)  { _verticalToggle = b; }

	public boolean isShowHeaders()               { return _showHeaders; }
	public void    setShowHeaders(boolean b)     { _showHeaders = b; }

	public String  getNullDisplay()              { return _nullDisplay; }
	public boolean isExplicitNullDisplay()       { return _explicitNullDisplay; }
	public void    setNullDisplay(String s)      { _nullDisplay = (s == null) ? "" : s; _explicitNullDisplay = true; }

	public boolean isTiming()                    { return _timing; }
	public void    setTiming(boolean b)          { _timing = b; }

	public boolean isRowCount()                  { return _rowCount; }
	public void    setRowCount(boolean b)        { _rowCount = b; }

	public boolean isEchoSql()                   { return _echoSql; }
	public void    setEchoSql(boolean b)         { _echoSql = b; }

	public boolean isAbortOnError()              { return _abortOnError; }
	public void    setAbortOnError(boolean b)    { _abortOnError = b; }

	public SemiColonMode getSemiColonMode()            { return _semiColonMode; }
	public void          setSemiColonMode(SemiColonMode m) { _semiColonMode = (m != null) ? m : SemiColonMode.AUTO; }

	public String  getGoTerminator()             { return _goTerminator; }
	public void    setGoTerminator(String term)  { if (StringUtil.hasValue(term)) _goTerminator = term; }

	public int     getQueryTimeout()             { return _queryTimeout; }
	public void    setQueryTimeout(int sec)      { _queryTimeout = Math.max(0, sec); }

	public int     getMaxRows()                  { return _maxRows; }
	public void    setMaxRows(int max)           { _maxRows = Math.max(0, max); }

	public boolean isUseColor()                  { return _useColor; }
	public void    setUseColor(boolean b)        { _useColor = b; }

	public boolean isInteractive()               { return _interactive; }
	public void    setInteractive(boolean b)     { _interactive = b; }

	public String  getPromptTemplate()           { return _promptTemplate; }
	public void    setPromptTemplate(String p)   { _promptTemplate = StringUtil.hasValue(p) ? p : SqlCliPrompt.DEFAULT_PROMPT; }

	public String  getPrompt2Template()          { return _prompt2Template; }
	public void    setPrompt2Template(String p)  { _prompt2Template = StringUtil.hasValue(p) ? p : null; }

	public int     getHistNum()                  { return _histNum; }
	public void    incrementHistNum()            { _histNum++; }

	// ---- ConnectionProvider ----
	@Override
	public DbxConnection getConnection()
	{
		return _conn;
	}

	@Override
	public DbxConnection getNewConnection(String appname)
	{
		if (_connProp == null)
			return null;
		try
		{
			ConnectionProp cp = _connProp.clone();
			cp.setAppName(StringUtil.hasValue(appname) ? appname : APP_NAME);
			return DbxConnection.connect(null, cp);
		}
		catch (Exception ex)
		{
			_logger.warn("Unable to open secondary connection: " + ex.getMessage());
			return null;
		}
	}

	// ---- Connect / Disconnect ----
	public void connect(ConnectSpec spec, PasswordPrompter prompter)
	throws Exception
	{
		if (spec == null || !spec.hasConnectionTarget())
			throw new IllegalArgumentException("No connection target specified (-p profile, -t/-S server, or -u jdbcUrl).");

		// Ensure jConnect gets IGNORE_DONE_IN_PROC=true just like sqlw
		AseConnectionFactory.setPropertiesForAppname(APP_NAME, "IGNORE_DONE_IN_PROC", "true");

		ConnectionProp cp;
		String profileName = "";

		if (StringUtil.hasValue(spec.profile))
		{
			ConnectionProfile profile = lookupProfile(spec.profile);
			if (profile == null)
				throw new Exception("Connection profile not found: '" + spec.profile + "'. Use --list-profiles or \\profiles to list saved profiles.");

			profileName = profile.getName();
			cp = profile.getEntry().toConnectionProp();
			if (cp == null)
				throw new Exception("Connection profile '" + profileName + "' cannot be converted to ConnectionProp.");

			if (StringUtil.hasValue(spec.user))       cp.setUsername(spec.user);
			if (spec.passwordExplicitlySet)           cp.setPassword(normalizePasswordArg(spec.password));
			if (StringUtil.hasValue(spec.server))     cp.setServer(spec.server);
			if (StringUtil.hasValue(spec.dbname))     cp.setDbname(spec.dbname);
			if (StringUtil.hasValue(spec.jdbcUrl))    cp.setUrl(spec.jdbcUrl);
			if (StringUtil.hasValue(spec.jdbcDriver)) cp.setDriverClass(spec.jdbcDriver);
		}
		else
		{
			cp = new ConnectionProp();
			String url = spec.jdbcUrl;
			String driver = spec.jdbcDriver;

			if (StringUtil.isNullOrBlank(url))
			{
				if (StringUtil.hasValue(spec.vendorType))
				{
					url = buildVendorUrl(spec.vendorType, spec.server, spec.dbname);
					if (StringUtil.isNullOrBlank(driver))
						driver = guessDriverForVendor(spec.vendorType);
				}
				else if (StringUtil.hasValue(spec.server))
				{
					// Sybase/isql-style -S serverName or host:port
					String hostPort = spec.server.contains(":")
							? spec.server
							: AseConnectionFactory.getIHostPortStr(spec.server);
					if (StringUtil.isNullOrBlank(hostPort))
						throw new Exception("Cannot resolve Sybase server '" + spec.server + "' from interfaces/sql.ini. Pass host:port or -t <vendor> -S <host[:port]>.");
					url = "jdbc:sybase:Tds:" + hostPort + (StringUtil.hasValue(spec.dbname) ? "/" + spec.dbname : "");
				}
			}

			if (StringUtil.isNullOrBlank(driver) && StringUtil.hasValue(url))
				driver = JdbcDriverHelper.guessDriverForUrl(url);

			cp.setUrl(url);
			cp.setDriverClass(driver);
			cp.setServer(spec.server);
			cp.setDbname(spec.dbname);

			String user = spec.user;
			if (StringUtil.isNullOrBlank(user) && StringUtil.hasValue(spec.vendorType))
				user = defaultUserForVendor(spec.vendorType);
			if (StringUtil.isNullOrBlank(user) && !isH2Url(url))
				user = System.getProperty("user.name", "");
			cp.setUsername(user);

			if (spec.passwordExplicitlySet)
				cp.setPassword(normalizePasswordArg(spec.password));
		}

		// Apply Postgres / DB2 -D database name override into URL path
		if (StringUtil.hasValue(cp.getDbname()) && StringUtil.hasValue(cp.getUrl()))
		{
			String u = cp.getUrl();
			if (u.startsWith("jdbc:postgresql:") || u.startsWith("jdbc:db2:"))
			{
				JdbcUrlParser p = JdbcUrlParser.parse(u);
				p.setPath("/" + cp.getDbname());
				cp.setUrl(p.toUrl());
			}
		}

		// Password fallback chain (when not already provided via -P or profile)
		boolean hasPassword = spec.passwordExplicitlySet || StringUtil.hasValue(cp.getPassword());
		if (!hasPassword && !isH2Url(cp.getUrl()))
		{
			String resolved = resolvePasswordFallback(cp.getUsername(), cp.getServer(), prompter);
			if (resolved != null)
				cp.setPassword(resolved);
		}

		if (StringUtil.isNullOrBlank(cp.getAppName()))
			cp.setAppName(APP_NAME);

		DbxConnection newConn = DbxConnection.connect(null, cp);

		// Apply -D catalog switch if needed (ASE, MSSQL, MySQL, etc.)
		if (StringUtil.hasValue(cp.getDbname()))
		{
			String u = cp.getUrl();
			if (u == null || (!u.startsWith("jdbc:postgresql:") && !u.startsWith("jdbc:db2:") && !u.startsWith("jdbc:oracle:") && !u.startsWith("jdbc:h2:")))
			{
				try { newConn.setCatalog(cp.getDbname()); } catch (SQLException ignore) {}
			}
		}

		// Swap connection cleanly
		disconnect();
		_conn        = newConn;
		_connProp    = cp;
		_profileName = profileName;

		populateConnectionMetadata();
	}

	public void disconnect()
	{
		if (_conn != null)
		{
			try { _conn.close(); } catch (Throwable ignore) {}
			_conn = null;
		}
		_connProp    = null;
		_profileName = "";
		_vendorShort = "";
		_productName = "";
		_serverName  = "";
		_currentDb   = "";
		_loginName   = "";
		_host        = "";
		_sessionId   = -1;
		_autoCommit  = true;
	}

	@Override
	public void close()
	{
		disconnect();
		closeSpool();
	}

	private void populateConnectionMetadata()
	{
		_productName = _conn.getDatabaseProductNameNoThhrow("");
		_vendorShort = shortVendorName(_productName, _connProp != null ? _connProp.getUrl() : null);

		// Host from URL
		_host = "";
		if (_connProp != null && StringUtil.hasValue(_connProp.getUrl()))
		{
			try
			{
				JdbcUrlParser p = JdbcUrlParser.parse(_connProp.getUrl());
				if (StringUtil.hasValue(p.getHost()))
					_host = p.getHost();
			}
			catch (Throwable ignore) {}
		}

		// Server name (prefer DBMS name, fallback to -S / profile / host)
		String srv = null;
		if (!DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_POSTGRES, DbUtils.DB_PROD_NAME_H2))
		{
			try { srv = _conn.getDbmsServerNameNoThrow(); } catch (Throwable ignore) {}
		}
		if (StringUtil.isNullOrBlank(srv) && _connProp != null && StringUtil.hasValue(_connProp.getServer()))
			srv = _connProp.getServer();
		if (StringUtil.isNullOrBlank(srv) && StringUtil.hasValue(_profileName))
			srv = _profileName;
		if (StringUtil.isNullOrBlank(srv) && StringUtil.hasValue(_host))
			srv = _host;
		if (StringUtil.isNullOrBlank(srv))
			srv = StringUtil.hasValue(_vendorShort) ? _vendorShort : "db";
		_serverName = srv.trim();

		// Login name
		_loginName = "";
		if (_conn.isDatabaseProduct(DbUtils.DB_PROD_NAME_MSSQL, DbUtils.DB_PROD_NAME_SYBASE_ASE))
		{
			try (Statement st = _conn.createStatement(); ResultSet rs = st.executeQuery("select suser_name()"))
			{
				if (rs.next())
					_loginName = rs.getString(1);
			}
			catch (SQLException ignore) {}
		}
		if (StringUtil.isNullOrBlank(_loginName))
		{
			try { _loginName = _conn.getMetaData().getUserName(); } catch (Throwable ignore) {}
		}
		if (StringUtil.isNullOrBlank(_loginName) && _connProp != null && StringUtil.hasValue(_connProp.getUsername()))
			_loginName = _connProp.getUsername();

		// Session ID
		try { _sessionId = _conn.getDbmsSessionId(); } catch (Throwable ignore) { _sessionId = -1; }

		refreshCurrentDatabase();
	}

	/**
	 * Refresh current database/schema and autocommit flag from the live connection.
	 * Called after batch execution so the {@code sqsh} prompt reflects {@code USE <db>} immediately.
	 */
	public void refreshCurrentDatabase()
	{
		if (_conn == null)
			return;

		String db = null;
		if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_H2, DbUtils.DB_PROD_NAME_ORACLE))
		{
			try { db = _conn.getSchema(); } catch (Throwable ignore) {}
			if (StringUtil.isNullOrBlank(db))
				try { db = _conn.getCatalog(); } catch (Throwable ignore) {}
		}
		else
		{
			try { db = _conn.getCatalog(); } catch (Throwable ignore) {}
			if (StringUtil.isNullOrBlank(db))
				try { db = _conn.getSchema(); } catch (Throwable ignore) {}
		}
		if (StringUtil.hasValue(db))
			_currentDb = db.trim();

		try { _autoCommit = _conn.getAutoCommit(); } catch (Throwable ignore) {}
	}

	public void setAutoCommit(boolean autoCommit) throws SQLException
	{
		requireConnected();
		_conn.setAutoCommit(autoCommit);
		_autoCommit = _conn.getAutoCommit();
	}

	public void commit() throws SQLException
	{
		requireConnected();
		_conn.commit();
	}

	public void rollback() throws SQLException
	{
		requireConnected();
		_conn.rollback();
	}

	// ---- DbContextSwitcher (backslash-use & go foreachdb) ----
	@Override
	public DbxConnection switchDb(String dbName) throws SQLException
	{
		useDatabase(dbName);
		return _conn;
	}

	public void useDatabase(String dbName) throws SQLException
	{
		requireConnected();
		if (StringUtil.isNullOrBlank(dbName))
			throw new SQLException("Database name cannot be empty.");

		String target = dbName.trim();
		String url = (_connProp != null) ? _connProp.getUrl() : null;

		if (url != null && (url.startsWith("jdbc:postgresql:") || url.startsWith("jdbc:db2:")))
		{
			// Postgres / DB2 require a new connection with the target database in the URL path
			ConnectionProp newCp = _connProp.clone();
			JdbcUrlParser p = JdbcUrlParser.parse(url);
			p.setPath("/" + target);
			newCp.setUrl(p.toUrl());
			newCp.setDbname(target);

			try
			{
				DbxConnection newConn = DbxConnection.connect(null, newCp);
				DbxConnection oldConn = _conn;
				_conn = newConn;
				_connProp = newCp;
				try { oldConn.close(); } catch (Throwable ignore) {}
				refreshCurrentDatabase();
				return;
			}
			catch (SQLException ex)
			{
				throw ex;
			}
			catch (Exception ex)
			{
				throw new SQLException("Failed to switch database to '" + target + "': " + ex.getMessage(), ex);
			}
		}

		if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_ORACLE))
		{
			try (Statement st = _conn.createStatement())
			{
				st.execute("ALTER SESSION SET CURRENT_SCHEMA = " + target);
			}
			_currentDb = target;
			return;
		}

		if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_H2))
		{
			try (Statement st = _conn.createStatement())
			{
				st.execute("SET SCHEMA " + target);
			}
			refreshCurrentDatabase();
			return;
		}

		try
		{
			_conn.setCatalog(target);
		}
		catch (SQLException ex)
		{
			try (Statement st = _conn.createStatement())
			{
				st.execute("use " + target);
			}
		}
		refreshCurrentDatabase();
	}

	@Override
	public List<String> listDatabases() throws SQLException
	{
		requireConnected();
		List<String> list = new ArrayList<>();

		if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_POSTGRES))
		{
			try (Statement st = _conn.createStatement();
			     ResultSet rs = st.executeQuery("SELECT datname FROM pg_database WHERE datistemplate = false ORDER BY datname"))
			{
				while (rs.next())
					list.add(rs.getString(1));
				return list;
			}
		}
		if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_ORACLE))
		{
			try (Statement st = _conn.createStatement();
			     ResultSet rs = st.executeQuery("SELECT username FROM all_users ORDER BY username"))
			{
				while (rs.next())
					list.add(rs.getString(1));
				return list;
			}
		}
		if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_H2))
		{
			try (ResultSet rs = _conn.getMetaData().getSchemas())
			{
				while (rs.next())
					list.add(rs.getString("TABLE_SCHEM"));
				return list;
			}
		}

		try (ResultSet rs = _conn.getMetaData().getCatalogs())
		{
			while (rs.next())
			{
				String db = rs.getString(1);
				if (StringUtil.hasValue(db))
					list.add(db.trim());
			}
		}
		return list;
	}

	public List<List<String>> listTables(String pattern) throws SQLException
	{
		requireConnected();
		DatabaseMetaData md = _conn.getMetaData();

		String catalog = null;
		String schemaPattern = null;
		String tablePattern = StringUtil.hasValue(pattern) ? pattern.trim() : "%";

		if (tablePattern.contains("."))
		{
			int dot = tablePattern.indexOf('.');
			schemaPattern = tablePattern.substring(0, dot);
			tablePattern  = tablePattern.substring(dot + 1);
		}
		if (!tablePattern.contains("%") && !tablePattern.contains("_") && StringUtil.hasValue(pattern))
			tablePattern = "%" + tablePattern + "%";

		if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_H2))
		{
			if (schemaPattern == null)
				schemaPattern = _conn.getSchema();
			tablePattern = tablePattern.toUpperCase(Locale.ROOT);
		}
		else if (DbUtils.isProductName(_productName, DbUtils.DB_PROD_NAME_ORACLE))
		{
			if (schemaPattern == null)
				schemaPattern = StringUtil.hasValue(_currentDb) ? _currentDb.toUpperCase(Locale.ROOT) : md.getUserName();
			tablePattern = tablePattern.toUpperCase(Locale.ROOT);
		}
		else
		{
			try { catalog = _conn.getCatalog(); } catch (SQLException ignore) {}
		}

		List<List<String>> rows = new ArrayList<>();
		try (ResultSet rs = md.getTables(catalog, schemaPattern, tablePattern, new String[] { "TABLE", "VIEW" }))
		{
			while (rs.next())
			{
				rows.add(Arrays.asList(
						safeStr(rs.getString("TABLE_CAT")),
						safeStr(rs.getString("TABLE_SCHEM")),
						safeStr(rs.getString("TABLE_NAME")),
						safeStr(rs.getString("TABLE_TYPE")),
						safeStr(rs.getString("REMARKS"))
				));
			}
		}
		return rows;
	}

	public List<List<String>> describeTable(String tableName) throws SQLException
	{
		requireConnected();
		if (StringUtil.isNullOrBlank(tableName))
			throw new SQLException("Table name is required.");

		DatabaseMetaData md = _conn.getMetaData();
		String catalog = null;
		String schema  = null;
		String table   = tableName.trim();

		String[] parts = table.split("\\.");
		if (parts.length == 3)
		{
			catalog = parts[0];
			schema  = parts[1];
			table   = parts[2];
		}
		else if (parts.length == 2)
		{
			schema = parts[0];
			table  = parts[1];
		}
		else
		{
			try { catalog = _conn.getCatalog(); } catch (SQLException ignore) {}
		}

		List<List<String>> rows = readColumns(md, catalog, schema, table);
		// Retry uppercase / lowercase for case-sensitive metadata (H2, Oracle, Postgres)
		if (rows.isEmpty())
			rows = readColumns(md, catalog, schema != null ? schema.toUpperCase(Locale.ROOT) : null, table.toUpperCase(Locale.ROOT));
		if (rows.isEmpty())
			rows = readColumns(md, catalog, schema != null ? schema.toLowerCase(Locale.ROOT) : null, table.toLowerCase(Locale.ROOT));
		return rows;
	}

	private List<List<String>> readColumns(DatabaseMetaData md, String catalog, String schema, String table) throws SQLException
	{
		List<List<String>> rows = new ArrayList<>();
		try (ResultSet rs = md.getColumns(catalog, schema, table, "%"))
		{
			while (rs.next())
			{
				String typeName = safeStr(rs.getString("TYPE_NAME"));
				int colSize     = rs.getInt("COLUMN_SIZE");
				int decDigits   = rs.getInt("DECIMAL_DIGITS");
				boolean decNull = rs.wasNull();
				String sizeStr  = (colSize > 0) ? (decNull || decDigits <= 0 ? Integer.toString(colSize) : colSize + "," + decDigits) : "";
				String nullable = safeStr(rs.getString("IS_NULLABLE"));
				String defVal   = safeStr(rs.getString("COLUMN_DEF"));

				rows.add(Arrays.asList(
						Integer.toString(rs.getInt("ORDINAL_POSITION")),
						safeStr(rs.getString("COLUMN_NAME")),
						sizeStr.isEmpty() ? typeName : typeName + "(" + sizeStr + ")",
						nullable,
						defVal
				));
			}
		}
		return rows;
	}

	public static ConnectionProfile lookupProfile(String name)
	{
		if (StringUtil.isNullOrBlank(name))
			return null;

		ConnectionProfileManager mgr = ConnectionProfileManager.getInstance();
		ConnectionProfile cp = mgr.getProfile(name);
		if (cp != null)
			return cp;

		for (ConnectionProfile p : mgr.getProfiles().values())
		{
			if (p != null && name.equalsIgnoreCase(p.getName()))
				return p;
		}
		return mgr.getFirstProfileThatStartsWith(name);
	}

	public static List<ConnectionProfile> getSavedProfiles()
	{
		return new ArrayList<>(ConnectionProfileManager.getInstance().getProfiles().values());
	}

	public static String buildVendorUrl(String vendorType, String server, String dbname)
	throws IllegalArgumentException
	{
		if (StringUtil.isNullOrBlank(server))
			throw new IllegalArgumentException("Option -S <host[:port]> is required when using -t " + vendorType);

		String v = vendorType.trim().toLowerCase(Locale.ROOT);
		String hostPart = server.trim();
		String service = null;
		int slashIdx = hostPart.indexOf('/');
		if (slashIdx > 0)
		{
			service  = hostPart.substring(slashIdx + 1);
			hostPart = hostPart.substring(0, slashIdx);
		}

		String host = hostPart;
		int port = -1;
		int colonIdx = hostPart.lastIndexOf(':');
		if (colonIdx > 0)
		{
			host = hostPart.substring(0, colonIdx);
			try { port = Integer.parseInt(hostPart.substring(colonIdx + 1)); }
			catch (NumberFormatException ex) { throw new IllegalArgumentException("Invalid port in -S '" + server + "'"); }
		}

		switch (v)
		{
		case "sqlserver":
		case "mssql":
		case "sqlsrv":
			if (port < 0) port = 1433;
			return "jdbc:sqlserver://" + host + ":" + port
					+ (StringUtil.hasValue(dbname) ? ";databaseName=" + dbname : "")
					+ ";encrypt=true;trustServerCertificate=true";

		case "ase":
		case "sybase":
		case "syb":
			if (port < 0)
			{
				String hp = AseConnectionFactory.getIHostPortStr(host);
				if (StringUtil.hasValue(hp))
					return "jdbc:sybase:Tds:" + hp + (StringUtil.hasValue(dbname) ? "/" + dbname : "");
				port = 5000;
			}
			return "jdbc:sybase:Tds:" + host + ":" + port + (StringUtil.hasValue(dbname) ? "/" + dbname : "");

		case "iq":
			if (port < 0) port = 2638;
			return "jdbc:sybase:Tds:" + host + ":" + port + (StringUtil.hasValue(dbname) ? "/" + dbname : "");

		case "postgres":
		case "postgresql":
		case "pg":
			if (port < 0) port = 5432;
			return "jdbc:postgresql://" + host + ":" + port + "/" + (StringUtil.hasValue(dbname) ? dbname : "postgres");

		case "oracle":
		case "ora":
			if (port < 0) port = 1521;
			String svc = StringUtil.hasValue(service) ? service : (StringUtil.hasValue(dbname) ? dbname : "ORCL");
			return "jdbc:oracle:thin:@//" + host + ":" + port + "/" + svc;

		case "mysql":
		case "my":
			if (port < 0) port = 3306;
			return "jdbc:mysql://" + host + ":" + port + "/" + (StringUtil.hasValue(dbname) ? dbname : "");

		case "mariadb":
			if (port < 0) port = 3306;
			return "jdbc:mariadb://" + host + ":" + port + "/" + (StringUtil.hasValue(dbname) ? dbname : "");

		case "db2":
		case "db2luw":
		case "luw":
			if (port < 0) port = 50000;
			String db2Db = StringUtil.hasValue(service) ? service : (StringUtil.hasValue(dbname) ? dbname : "SAMPLE");
			return "jdbc:db2://" + host + ":" + port + "/" + db2Db;

		case "hana":
			if (port < 0) port = 30015;
			return "jdbc:sap://" + host + ":" + port + (StringUtil.hasValue(dbname) ? "/?databaseName=" + dbname : "");

		case "h2":
			if (server.startsWith("mem:") || server.startsWith("file:") || server.startsWith("tcp:"))
				return "jdbc:h2:" + server;
			if (port < 0) port = 9092;
			return "jdbc:h2:tcp://" + host + ":" + port + "/" + (StringUtil.hasValue(dbname) ? dbname : "test");

		default:
			throw new IllegalArgumentException("Unknown vendor type '" + vendorType + "'. Supported: ase, sqlserver, postgres, oracle, mysql, mariadb, db2, iq, hana, h2");
		}
	}

	private static String guessDriverForVendor(String vendorType)
	{
		switch (vendorType.trim().toLowerCase(Locale.ROOT))
		{
		case "sqlserver": case "mssql": case "sqlsrv": return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
		case "ase": case "sybase": case "syb": case "iq": return "com.sybase.jdbc42.jdbc.SybDriver";
		case "postgres": case "postgresql": case "pg": return "org.postgresql.Driver";
		case "oracle": case "ora":                     return "oracle.jdbc.OracleDriver";
		case "mysql": case "my":                       return "com.mysql.cj.jdbc.Driver";
		case "mariadb":                                return "org.mariadb.jdbc.Driver";
		case "db2": case "db2luw": case "luw":         return "com.ibm.db2.jcc.DB2Driver";
		case "hana":                                   return "com.sap.db.jdbc.Driver";
		case "h2":                                     return "org.h2.Driver";
		default:                                       return null;
		}
	}

	private static String defaultUserForVendor(String vendorType)
	{
		switch (vendorType.trim().toLowerCase(Locale.ROOT))
		{
		case "sqlserver": case "mssql": case "sqlsrv": return "sa";
		case "ase": case "sybase": case "syb":         return "sa";
		case "iq":                                     return "DBA";
		case "postgres": case "postgresql": case "pg": return "postgres";
		case "oracle": case "ora":                     return "system";
		case "mysql": case "my": case "mariadb":       return "root";
		case "db2": case "db2luw": case "luw":         return "db2inst1";
		case "hana":                                   return "SYSTEM";
		case "h2":                                     return "sa";
		default:                                       return null;
		}
	}

	private static String shortVendorName(String productName, String url)
	{
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_SYBASE_ASE)) return "ase";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_SYBASE_IQ))  return "iq";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_SYBASE_RS))  return "rs";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_MSSQL))      return "mssql";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_POSTGRES))   return "postgres";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_ORACLE))     return "oracle";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_MYSQL))      return "mysql";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_DB2_LUW, DbUtils.DB_PROD_NAME_DB2_ZOS)) return "db2";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_HANA))       return "hana";
		if (DbUtils.isProductName(productName, DbUtils.DB_PROD_NAME_H2))         return "h2";
		if (url != null && url.startsWith("jdbc:mariadb:"))                      return "mariadb";
		return StringUtil.hasValue(productName) ? productName.toLowerCase(Locale.ROOT) : "";
	}

	private static boolean isH2Url(String url)
	{
		return url != null && url.toLowerCase(Locale.ROOT).startsWith("jdbc:h2:");
	}

	private static String normalizePasswordArg(String pw)
	{
		if (pw == null || "null".equalsIgnoreCase(pw))
			return "";
		return pw;
	}

	private String resolvePasswordFallback(String user, String server, PasswordPrompter prompter)
	{
		String envPw = System.getenv("DBXTUNE_PASSWD");
		if (envPw != null)
			return envPw;

		// Check ~/.passwd.enc if it exists
		if (StringUtil.hasValue(user))
		{
			try
			{
				String pwFile = OpenSslAesUtil.getPasswordFilename();
				if (StringUtil.hasValue(pwFile) && new File(pwFile).exists())
				{
					String pw = OpenSslAesUtil.readPasswdFromFile(user, server, pwFile);
					if (pw != null)
						return pw;
				}
			}
			catch (Exception ex)
			{
				_logger.debug("Password lookup in passwd file did not match: " + ex.getMessage());
			}
		}

		if (prompter != null)
		{
			String promptLabel = "Password" + (StringUtil.hasValue(user) ? " for " + user : "") + ": ";
			String prompted = prompter.promptPassword(promptLabel);
			if (prompted != null)
				return prompted;
		}

		return "";
	}

	private void requireConnected() throws SQLException
	{
		if (_conn == null)
			throw new SQLException("Not connected. Use \\connect -p <profile> or -u <jdbcUrl>.");
	}

	private static String safeStr(String s)
	{
		return (s == null) ? "" : s;
	}

	/**
	 * Keep SqlStatementCmdSet prompt/prompt2 variables synchronized with session defaults.
	 */
	public void syncPromptVariables()
	{
		if (StringUtil.hasValue(_promptTemplate))
			SqlStatementCmdSet.setVariable("prompt", _promptTemplate);
		if (StringUtil.hasValue(_prompt2Template))
			SqlStatementCmdSet.setVariable("prompt2", _prompt2Template);
	}
}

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
package com.dbxtune.pcs;

import java.io.File;
import java.lang.invoke.MethodHandles;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.Version;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.H2UrlHelper;

/**
 * A recording opened in the GUI (<i>Connect &rarr; Load Recorded Sessions</i>), for the web servlets
 * (Top SQL Explorer in the browser without a live recording).
 * <ul>
 *   <li>Its own read-only connection (<code>;ACCESS_MODE_DATA=r</code>), not the GUI's {@link PersistReader} one.</li>
 *   <li>The other days of a daily-rolled recording: the file name's <code>yyyy-MM-dd</code> part is the date key
 *       (<code>srv_2026-12-17.mv.db</code>); no date in the name = a single database.</li>
 * </ul>
 */
public class OfflineRecording
implements RecordingFileSet
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final String  DATE_FORMAT  = "yyyy-MM-dd";
	private static final Pattern DATE_PATTERN = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

	private static OfflineRecording _instance;

	private final String         _url;        // as the GUI opened it
	private final String         _dateKey;    // null = not daily rolled
	private final ConnectionProp _connProp;   // driver, user, password
	private final DbxConnection  _conn;       // read-only
	private final String         _serverName; // from MonSessions, else the file name

	/** The recording opened in the GUI, null when there is none (or the web pages were never used with it) */
	public static synchronized OfflineRecording getInstance()
	{
		return _instance;
	}

	/** Open it for the web servlets (closes an earlier one). Called when a Top SQL Explorer menu entry is used offline. */
	public static synchronized OfflineRecording open(String driver, String url, String user, String passwd)
	throws Exception
	{
		close();
		_instance = new OfflineRecording(driver, url, user, passwd);
		return _instance;
	}

	/** Close it: the GUI disconnected from the recording */
	public static synchronized void close()
	{
		if (_instance == null)
			return;
		try { _instance._conn.close(); }
		catch (Exception ex) { _logger.info("Problems closing the offline recording connection: " + ex); }
		_logger.info("Closed the offline recording for the web pages: '" + _instance._url + "'.");
		_instance = null;
	}

	private OfflineRecording(String driver, String url, String user, String passwd)
	throws Exception
	{
		_url = url;

		_connProp = new ConnectionProp();
		_connProp.setDriverClass(driver);
		_connProp.setUsername(user);
		_connProp.setPassword(passwd);

		// The date key: the last yyyy-MM-dd in the database file name (H2 only)
		String dateKey = null;
		if (url != null && url.startsWith("jdbc:h2:"))
		{
			File dbFile = new H2UrlHelper(url).getDbFile();
			if (dbFile != null)
			{
				Matcher m = DATE_PATTERN.matcher(dbFile.getName());
				while (m.find())
					dateKey = m.group();
			}
			if (dateKey != null && ! url.contains(dateKey))
				dateKey = null;
		}
		_dateKey = dateKey;

		ConnectionProp cp = getRecordingConnectionProp();
		cp.setUrl(url.startsWith("jdbc:h2:") ? url + ";ACCESS_MODE_DATA=r" : url);
		cp.setAppName(Version.getAppName() + "-offlineWebReader");
		_conn = DbxConnection.connect(null, cp);

		String srvName = null;
		try (Statement stmt = _conn.createStatement();
		     ResultSet rs = stmt.executeQuery("select \"ServerName\" from \"MonSessions\""
		                                      + " order by \"SessionStartTime\" desc"))
		{
			if (rs.next())
				srvName = rs.getString(1);
		}
		catch (Exception ex)
		{
			_logger.info("Could not read the server name from MonSessions in the offline recording: " + ex);
		}
		if (srvName == null)
		{
			File dbFile = url.startsWith("jdbc:h2:") ? new H2UrlHelper(url).getDbFile() : null;
			srvName = dbFile == null ? "offline" : dbFile.getName().replaceAll("\\.mv\\.db$", "").replace("_" + (dateKey == null ? "" : dateKey), "");
		}
		_serverName = srvName;

		_logger.info("Opened the offline recording for the web pages: url='" + url + "', dateKey='" + _dateKey + "', serverName='" + _serverName + "'.");
	}

	/** The monitored server's name in the recording */
	public String getServerName() { return _serverName; }

	@Override public DbxConnection  getStorageConnection()               { return _conn; }
	@Override public boolean        isH2DateRolling()                    { return _dateKey != null; }
	@Override public String         getCurrentRecordingDatabaseDateKey() { return _dateKey; }
	@Override public String         getRecordingDateFormat()             { return DATE_FORMAT; }
	@Override public String         getRecordingUrl()                    { return _url; }

	@Override
	public ConnectionProp getRecordingConnectionProp()
	{
		ConnectionProp cp = new ConnectionProp();
		cp.setDriverClass(_connProp.getDriverClass());
		cp.setUsername   (_connProp.getUsername());
		cp.setPassword   (_connProp.getPassword());
		return cp;
	}
}

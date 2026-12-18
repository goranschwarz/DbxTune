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
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.logging.log4j.LogManager;

import com.dbxtune.Version;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.H2UrlHelper;

/**
 * A recording as the web servlets read it: the database now open, and the other days of a daily-rolled H2 recording
 * (<code>srv_2026-12-16.mv.db</code>, <code>srv_2026-12-17.mv.db</code>, ...).
 * <ul>
 *   <li>{@link PersistWriterJdbc}: the live recording (NO-GUI collector, or a GUI session that records)</li>
 *   <li>{@link OfflineRecording}: a recording opened in the GUI (<i>Connect &rarr; Load Recorded Sessions</i>)</li>
 * </ul>
 * {@link #getActive()} gives the one to use.
 */
public interface RecordingFileSet
{
	/** The live recording if there is one, else the offline recording opened in the GUI, else null */
	public static RecordingFileSet getActive()
	{
		if (PersistentCounterHandler.hasInstance())
		{
			PersistWriterJdbc writer = PersistentCounterHandler.getInstance().getPersistWriterJdbc();
			if (writer != null)
				return writer;
		}
		return OfflineRecording.getInstance();
	}

	/** The connection to the database now open (the live one, or the day opened offline) */
	DbxConnection getStorageConnection();

	/** True when the recording rolls to a new H2 database each day (the file name holds the date) */
	boolean isH2DateRolling();

	/** The date key of the database now open, e.g. <code>2026-03-20</code>. null when not rolling, or not yet known */
	String getCurrentRecordingDatabaseDateKey();

	/** The date format of the date key in the file names, e.g. <code>yyyy-MM-dd</code> */
	String getRecordingDateFormat();

	/** The URL of the database now open (the date already resolved) */
	String getRecordingUrl();

	/** Driver, user and password to open the other days' databases (the URL is set by the caller) */
	ConnectionProp getRecordingConnectionProp();

	/**
	 * Formats the given date using the same date-key pattern the writer uses for
	 * database file naming (e.g. {@code "2026-03-14"} or {@code "2026-03-14_06.00"}).
	 *
	 * @param  date  the date to format
	 * @return       formatted date string, or null if date rolling is not active
	 */
	default String formatDateKeyForDbRecording(java.util.Date date)
	{
		if (!isH2DateRolling()) 
			return null;

		return new SimpleDateFormat(getRecordingDateFormat()).format(date);
	}


	/**
	 * Opens a new <em>read-only</em> DbxConnection to the H2 database file that corresponds
	 * to the given date. The caller is responsible for closing the returned connection when done.
	 * <p>
	 * Returns {@code null} when:
	 * <ul>
	 *   <li>date-based rolling is not active ({@code h2NewDbOnDateChange=false}),</li>
	 *   <li>the current database URL cannot be adapted to the requested date,</li>
	 *   <li>the target {@code .mv.db} file does not exist on disk, or</li>
	 *   <li>the JDBC connection cannot be established.</li>
	 * </ul>
	 * <p>
	 * The {@code ;ACCESS_MODE_DATA=r} option is appended to the JDBC URL to open H2 in
	 * read-only mode, preventing any accidental writes to the historical database.
	 *
	 * @param  date  the target date / sample timestamp
	 * @return       a read-only DbxConnection, or null
	 * @throws Exception if the JDBC driver cannot be loaded or the connection fails
	 */
	default DbxConnection openHistoricalConnection(java.util.Date date) throws Exception
	{
		String currentKey = getCurrentRecordingDatabaseDateKey();
		if (!isH2DateRolling())     return null;
		if (currentKey == null) return null;

		// The fully-substituted URL (date already resolved in the string)
		String currentUrl = getRecordingUrl();
		if (currentUrl == null) return null;

		String newDateStr = new java.text.SimpleDateFormat(getRecordingDateFormat()).format(date);

		// Safety check: if the current date key is not in the URL, we cannot substitute it
		if (!currentUrl.contains(currentKey))
		{
			LogManager.getLogger(RecordingFileSet.class).warn("openHistoricalConnection: Cannot locate current date key '" + currentKey
					+ "' in URL '" + currentUrl + "'. Cannot derive historical URL.");
			return null;
		}

		String histUrl = currentUrl.replace(currentKey, newDateStr);

		// Verify the .mv.db file exists BEFORE connecting.
		// Without this check, H2 would silently CREATE a new (empty) database at that path.
		H2UrlHelper urlHelper = new H2UrlHelper(histUrl);
		java.io.File dbFile = urlHelper.getDbFile();
		if (dbFile == null || !dbFile.exists())
		{
			LogManager.getLogger(RecordingFileSet.class).debug("openHistoricalConnection: H2 database file not found for dateKey='"
					+ newDateStr + "', expected file: " + dbFile);
			return null;
		}

		// Append ;ACCESS_MODE_DATA=r so H2 opens the file read-only
		String roUrl = histUrl + ";ACCESS_MODE_DATA=r";

		ConnectionProp connProp = getRecordingConnectionProp();
		connProp.setUrl(roUrl);
		connProp.setAppName(Version.getAppName() + "-cmHistoricalReader");

		LogManager.getLogger(RecordingFileSet.class).info("openHistoricalConnection: Opening read-only connection to historical H2 database."
				+ " dateKey='" + newDateStr + "', file='" + dbFile.getAbsolutePath() + "'");
		return DbxConnection.connect(null, connProp);
	}

	/**
	 * Returns all available H2 date-rolled database date keys, sorted newest-first.
	 * <p>
	 * Scans the directory that contains the currently-active H2 database file for
	 * sibling {@code .mv.db} files that share the same name prefix and suffix but
	 * differ only in the date-key segment.  The current (live) date key is always
	 * included in the result.
	 * <p>
	 * Returns an empty list when:
	 * <ul>
	 *   <li>date rolling is not active ({@code isH2DateRolling() == false}),</li>
	 *   <li>the current date key is not yet known (first sample not yet written), or</li>
	 *   <li>the database directory cannot be listed.</li>
	 * </ul>
	 *
	 * @return sorted (newest first) list of date key strings,
	 *         e.g. {@code ["2026-04-13", "2026-04-12", "2026-04-11"]}
	 */
	default List<String> getAvailableRecordingDatabasesDateKeys()
	{
		List<String> result = new ArrayList<>();

		String currentKey = getCurrentRecordingDatabaseDateKey();
		if (!isH2DateRolling())     return result;
		if (currentKey == null) return result;

		String currentUrl = getRecordingUrl();

		if (currentUrl == null)
			return result;
		if (!currentUrl.contains(currentKey))
			return result;

		H2UrlHelper urlHelper = new H2UrlHelper(currentUrl);
		File dbFile = urlHelper.getDbFile();
		if (dbFile == null) 
			return result;

		File dir = dbFile.getParentFile();
		if (dir == null || !dir.isDirectory()) 
			return result;

		// Derive prefix and suffix that surround the date key in the base filename.
		// For example: "SqlServerTune_PROD_2026-04-13" with dateKey "2026-04-13"
		//   → prefix = "SqlServerTune_PROD_", suffix = ""
		String baseName = dbFile.getName();
		if      (baseName.endsWith(".mv.db")) baseName = baseName.substring(0, baseName.length() - ".mv.db".length());
		else if (baseName.endsWith(".h2.db")) baseName = baseName.substring(0, baseName.length() - ".h2.db".length());

		int dateIdx = baseName.indexOf(currentKey);
		if (dateIdx < 0) 
			return result;

		String prefix = baseName.substring(0, dateIdx);
		String suffix = baseName.substring(dateIdx + currentKey.length());

		File[] files = dir.listFiles();
		if (files == null) 
			return result;

		for (File f : files)
		{
			String name = f.getName();
			if (!name.endsWith(".mv.db")) 
				continue;
			String base = name.substring(0, name.length() - ".mv.db".length());
			if (!base.startsWith(prefix)) 
				continue;
			if (!suffix.isEmpty() && !base.endsWith(suffix)) 
				continue;

			String dateKey = base.substring(prefix.length(), base.length() - suffix.length());
			if (!dateKey.isEmpty())
				result.add(dateKey);
		}

		Collections.sort(result, Collections.reverseOrder());
		return result;
	}
}

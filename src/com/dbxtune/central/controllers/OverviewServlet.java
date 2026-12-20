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
package com.dbxtune.central.controllers;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.text.DateFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.lang3.time.DateUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.DbxTune;
import com.dbxtune.Version;
import com.dbxtune.alarm.writers.AlarmWriterToFile;
import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.cleanup.CentralH2Defrag;
import com.dbxtune.central.cleanup.CentralH2Defrag.H2StorageInfo;
import com.dbxtune.central.cleanup.DataDirectoryCleaner;
import com.dbxtune.central.controllers.ud.action.IUserDefinedAction;
import com.dbxtune.central.controllers.ud.action.UserDefinedActionManager;
import com.dbxtune.central.controllers.ud.chart.IUserDefinedChart;
import com.dbxtune.central.controllers.ud.chart.UserDefinedChartManager;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.DbxCentralRealm;
import com.dbxtune.central.pcs.objects.DbxCentralServerLayout;
import com.dbxtune.central.pcs.objects.DbxCentralSessions;
import com.dbxtune.pcs.report.DailySummaryReportDefault;
import com.dbxtune.pcs.report.DailySummaryReportFactory;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.FileUtils;
import com.dbxtune.utils.NumberUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

public class OverviewServlet extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

//	private static final String HOME_DIR    = DbxTuneCentral.getAppHomeDir();
	private static final String INFO_DIR    = DbxTuneCentral.getAppInfoDir();
	private static final String LOG_DIR     = DbxTuneCentral.getAppLogDir();
	private static final String CONF_DIR    = DbxTuneCentral.getAppConfDir();
	private static final String REPORTS_DIR = DbxTuneCentral.getAppReportsDir();
	private static final String DATA_DIR    = DbxTuneCentral.getAppDataDir();

	@PropDoc(level = Level.ADVANCED, desc = "Log file endings that get an 'Open ALL ... files in tail mode' shortcut on the Overview page's log files section: a comma separated list such as `*.console`.")
	public static final String PROPKEY_LogfilesShortcuts = "logfiles.shortcuts";
	public static final String DEFAULT_LogfilesShortcuts = "*.console";

	/** Hostname or IP that H2 clients use to reach this machine, for JDBC URLs in the Overview page. Not set: the hostname reported by the collector. */
	@PropDoc(tools = "central", desc = "Host name or IP that H2 clients use to reach this machine, in the JDBC URLs on the Overview page (the H2 port, default 9092, must be reachable). Use it when the machine's own name can't be reached, for example a cloud VM's internal name. Empty = the host name the collector reports.")
	public static final String PROPKEY_h2Hostname = "DbxCentral.h2.hostname";
	public static final String DEFAULT_h2Hostname = null;

//	public static final String  PROPKEY_enableDownloadRecordings = "OverviewServlet.enable.download.recordings";
	@PropDoc(desc = "Allow downloading recording database files from the Overview page.")
	public static final String  PROPKEY_enableDownloadRecordings = "download.recordings.enabled";
	public static final boolean DEFAULT_enableDownloadRecordings = true;
	
	public static List<String> getInfoFilesDbxTune()
	{
		String directory = INFO_DIR;

		List<String> fileNames = new ArrayList<>();
		try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(Paths.get(directory)))
		{
			for (Path path : directoryStream)
			{
				if (path.toString().endsWith(".dbxtune"))
					fileNames.add(path.toString());
			}
		}
		catch (IOException ex)
		{
			ex.printStackTrace();
		}

		// Sort the list
		Collections.sort(fileNames);
		
		return fileNames;
	}

//	private String getSrvDescription(String srvName)
//	{
//		String file = DbxTuneCentral.getAppConfDir() + "/SERVER_LIST";
//		File f = new File(file);
//
//		String description = "";
//		try
//		{
//			FileInputStream in = new FileInputStream(f);
//			BufferedReader br = new BufferedReader(new InputStreamReader(in));
//
//			String tmp;
//			while ((tmp = br.readLine()) != null)
//			{
//				if (StringUtil.hasValue(tmp))
//				{
//					if ( ! tmp.startsWith("#") )
//					{
//						String[] sa = tmp.split(";");
//						if (sa.length >= 3)
//						{
//							String name    = sa[0].trim();
//							//String enabled = sa[1].trim();
//							String desc    = sa[2].trim();
//
//							if (srvName.equals(name))
//								return desc;
//						}
//					}
//				}
//			}
//			br.close();
//			in.close();
//		}
//		catch (Exception ex)
//		{
//			return ex.toString();
//		}
//		return description;
//	}

//	private List<String> getFilesActiveAlarms()
//	{
//		String directory = LOG_DIR;
//
//		List<String> fileNames = new ArrayList<>();
//		try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(Paths.get(directory)))
//		{
//			for (Path path : directoryStream)
//			{
//				if (path.getFileName().toString().matches("ALARM\\.ACTIVE\\..*\\.txt"))
//					fileNames.add(path.toString());
//			}
//		}
//		catch (IOException ex)
//		{
//			ex.printStackTrace();
//		}
//
//		// Sort the list
//		Collections.sort(fileNames);
//		
//		return fileNames;
//	}

	private List<String> getFilesInLogDir()
	{
		String directory = LOG_DIR;

		List<String> fileNames = new ArrayList<>();
		try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(Paths.get(directory)))
		{
			for (Path path : directoryStream)
			{
				fileNames.add(path.toString());
			}
		}
		catch (IOException ex)
		{
			ex.printStackTrace();
		}

		// Sort the list
		Collections.sort(fileNames);
		
		return fileNames;
	}
	
	public static List<File> getFilesInConfDir()
	{
		String directory = CONF_DIR;

		List<File> fileNames = new ArrayList<>();
		try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(Paths.get(directory)))
		{
			for (Path path : directoryStream)
			{
				fileNames.add(path.toFile());
			}
		}
		catch (IOException ex)
		{
			ex.printStackTrace();
		}

		// Sort the list
		Collections.sort(fileNames);
		
		return fileNames;
	}
	
	public static List<String> getFilesInReportsDir()
	{
		String directory = REPORTS_DIR;

		List<String> fileNames = new ArrayList<>();
		try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(Paths.get(directory)))
		{
			for (Path path : directoryStream)
			{
				fileNames.add(path.toString());
			}
		}
		catch (IOException ex)
		{
			ex.printStackTrace();
		}

		// Sort the list
		Collections.sort(fileNames);
		
		return fileNames;
	}
	
	public enum H2DbFileType
	{
		ALL, 
		OFFLINE, 
		ACTIVE, 
		OFFLINE_AND_ACTIVE, 
		DBX_CENTRAL
	};

	private static boolean isTodayH2DbTimestamp(String name)
	{
		if (name.toUpperCase().matches(".*_[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9].MV.DB"))
		{
			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
			String dateNow = sdf.format(new Date());

			int postfixLen1  = "yyyy-MM-dd.mv.db".length();
			int postfixLen2  = ".mv.db".length();
			
			String fileTs = name.substring(name.length()-postfixLen1, name.length()-postfixLen2);

			return dateNow.equals(fileTs);
		}
		return false;
	}

//	private List<String> getFilesH2Dbs(H2DbFileType type)
	public static List<String> getFilesH2Dbs(H2DbFileType type)
	{
		String directory = DATA_DIR;

		List<String> fileNames = new ArrayList<>();
		try (DirectoryStream<Path> directoryStream = Files.newDirectoryStream(Paths.get(directory)))
		{
			for (Path path : directoryStream)
			{
				String pathStr = path.toString();
				
				if (pathStr.endsWith(".mv.db"))
				{
					String addFile = null;
					
					if      (H2DbFileType.ALL.equals(type)) 
					{
						addFile = pathStr;
					}
					else if (H2DbFileType.OFFLINE.equals(type) || H2DbFileType.ACTIVE.equals(type) || H2DbFileType.OFFLINE_AND_ACTIVE.equals(type))
					{
						if (pathStr.toUpperCase().matches(".*_[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9].MV.DB"))
						{
							if ( H2DbFileType.OFFLINE.equals(type) )
							{
								if ( ! isTodayH2DbTimestamp(pathStr) )
									addFile = pathStr;
							}
							else if ( H2DbFileType.ACTIVE.equals(type) )
							{
								if ( isTodayH2DbTimestamp(pathStr) )
									addFile = pathStr;
							}
							else if ( H2DbFileType.OFFLINE_AND_ACTIVE.equals(type) )
							{
								addFile = pathStr;
							}
						}
					}
					else if (H2DbFileType.DBX_CENTRAL.equals(type)) 
					{
						if (pathStr.indexOf("DBXTUNE_CENTRAL_DB") >= 0)
							addFile = pathStr;
					}
					
					if (StringUtil.hasValue(addFile))
						fileNames.add(addFile);
				}
			}
		}
		catch (IOException ex)
		{
			ex.printStackTrace();
		}

		// Sort the list
		Collections.sort(fileNames);
		
		return fileNames;
	}
	
	/** Replace the host in <code>jdbc:h2:tcp://host:port/dbname</code>, the port is kept. Nothing is changed if we do not have a hostname, or it's another type of URL. */
	private static String replaceH2UrlHostname(String url, String hostname)
	{
		if (url == null || StringUtil.isNullOrBlank(hostname))
			return url;

		return url.replaceFirst("^(jdbc:h2:tcp://)[^:/]+", "$1" + Matcher.quoteReplacement(hostname));
	}

	private String getDayOfWeek(String input, String format)
	{
		try
		{
			SimpleDateFormat sdf = new SimpleDateFormat(format);
			Date parsedDate = sdf.parse(input);

			DateFormat df = new SimpleDateFormat("EEEE");
			String dayOfWeek = df.format(parsedDate);

			return dayOfWeek;
		}
		catch(ParseException ex)
		{
			return "unknown";
		}
	}

	private String getActiveAlarmContent(File f) 
	throws IOException
	{
		if ( ! f.exists() )
			return "File do not exists: " + f.getAbsolutePath();

		if ( f.length() == 0 )
			return "Empty file: " + f.getAbsolutePath();

		String content = FileUtils.readFile(f, null);
		if (content != null)
			content = content.trim();
		
		return content;
	}

	private String getLastLine(File f)
	{
		if ( ! f.exists() )
			return "File do not exists: " + f.getAbsolutePath();

		if ( f.length() == 0 )
			return "Empty file: " + f.getAbsolutePath();

		try
		{
			FileInputStream in = new FileInputStream(f);
			BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));

			String strLine = null, tmp;
			while ((tmp = br.readLine()) != null)
			{
				if (StringUtil.hasValue(tmp))
					strLine = tmp;
			}
			in.close();

			if (strLine == null)
				strLine = "";

			return strLine;
		}
		catch (Exception ex)
		{
			return ex.toString();
		}
	}
	
	private String getLastLineAge(String line)
	{
//		String lastLogLineTs  = "FIXME"; //datetime.datetime.strptime( lastLogLine.split(' - ')[0], '%Y-%m-%d %H:%M:%S.%f' )
//		String lastLogLineAge = getLastLineAge(lastLogLine); //str( datetime.datetime.now() - lastLogLineTs ).split('.', 2)[0][:-3]

		if (StringUtil.isNullOrBlank(line))
			return "";

		if (line.startsWith("Empty file:") || line.startsWith("File do not exists:") )
			return "";

		try
		{
			String firstWord = line.split(" - ")[0];

			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
			Date date = sdf.parse(firstWord);

			long diff = System.currentTimeMillis() - date.getTime();
			return TimeUtils.msToTimeStr("%?DD[d ]%HH:%MM", diff);
		}
		catch(ParseException ex)
		{
			return ex.getMessage();
		}
	}

	/**
	 * Sort a list of filenames to match a given server order.
	 * The server name is derived by stripping {@code fileExt} from the end of each filename.
	 * {@code firstEntry} (if non-null) is pinned to position 0, regardless of whether it
	 * appears in {@code serverOrder}.
	 * Files with no match in {@code serverOrder} sort after all known servers.
	 *
	 * @param files        filenames to sort (not modified — a new list is returned)
	 * @param serverOrder  ordered server names (e.g. from the SERVER_LIST layout file)
	 * @param fileExt      extension to strip when deriving the server name, e.g. ".console"
	 * @param firstEntry   server name to always place first, or null for no pinning
	 * @return new sorted list
	 */
	private static List<String> sortFilesByServerOrder(List<String> files, List<String> serverOrder, String fileExt, String firstEntry)
	{
		Map<String, Integer> order = new HashMap<>();
		for (int i = 0; i < serverOrder.size(); i++)
			order.put(serverOrder.get(i), i);

		List<String> sorted = new ArrayList<>(files);
		sorted.sort(Comparator.comparingInt(fname -> {
			String srvName = (fileExt != null && fname.endsWith(fileExt))
				? fname.substring(0, fname.length() - fileExt.length())
				: fname;
			if (firstEntry != null && firstEntry.equals(srvName))
				return Integer.MIN_VALUE;
			return order.getOrDefault(srvName, Integer.MAX_VALUE);
		}));
		return sorted;
	}

	/** Number of (not disabled) servers in a SERVER_LIST layout group, sub groups included */
	private static int countLayoutServers(List<DbxCentralServerLayout> entries)
	{
		int count = 0;
		if (entries == null)
			return count;
		for (DbxCentralServerLayout e : entries)
		{
			if (e.isServerEntry() && e.getSrvSession() != null && ! e.getSrvSession().hasStatus(DbxCentralSessions.ST_DISABLED))
				count++;
			else if (e.isGroupEntry())
				count += countLayoutServers(e.getEntries());
		}
		return count;
	}

	/**
	 * Print "Collector Refresh Time" *BUTTONS*, laid out like the Landing page (index.html: readServerLayoutEntry):
	 * a group is a foldable &lt;details&gt; with a bold title and a server count, a label only breaks the line after a row of buttons. <br>
	 * Note: This is called recursively...
	 *
	 * @param out
	 * @param root
	 * @param needNewLine [0] is true when buttons were printed since the last line break (same as global_layoutNeedNewLine in index.html)
	 * @throws IOException
	 */
	private void printServerLayout_CmRefreshButtons(PrintWriter out, List<DbxCentralServerLayout> root, boolean[] needNewLine)
	throws IOException
	{
		for (DbxCentralServerLayout layoutEntry : root)
		{
			if (layoutEntry.isGroupEntry())
			{
				// <details> is a block: no line break needed before it
				needNewLine[0] = false;

				int srvCount = countLayoutServers(layoutEntry.getEntries());
				out.println("<details class='dbx-srv-group' open>");
				out.println("  <summary><b class='dbx-grp-title'>" + layoutEntry.getText() + "</b>"
					+ "&ensp;<span class='badge text-bg-secondary fw-normal'>" + srvCount + " server" + (srvCount != 1 ? "s" : "") + "</span></summary>");

				printServerLayout_CmRefreshButtons(out, layoutEntry.getEntries(), needNewLine);

				out.println("</details>");
				needNewLine[0] = false;
			}
			else if (layoutEntry.isLabelEntry())
			{
				if (needNewLine[0])
				{
					out.println("<br>");
					needNewLine[0] = false;
				}

				// An empty label only breaks the line (done above)
				if (StringUtil.hasValue(layoutEntry.getText()))
					out.println(layoutEntry.getText() + "<br>");
			}
			else if (layoutEntry.isServerEntry())
			{
				DbxCentralSessions srvEntry = layoutEntry.getSrvSession();
				if (srvEntry == null)
				{
					String info = "layoutEntry={type=" + layoutEntry.getType() + ", text=|" + layoutEntry.getText() + "|, options=" + layoutEntry.getOptions() + "}";
					_logger.warn("In printServerLayout_CmRefreshButtons(), the layoutEntry.getSrvSession() returned NULL. " + info + ". Skipping this entry and continuing.");
					continue;
				}

				// Same as the Landing page: disabled servers are not shown
				if (srvEntry.hasStatus(DbxCentralSessions.ST_DISABLED))
					continue;

				needNewLine[0] = true;

				String srvName   = srvEntry.getServerName();
				String dbxType   = "dbx-button-" + srvEntry.getProductString().toLowerCase(); // dbx-button-asetune

				// NOTE: If the below text is CHANGED, ALSO Change in method: doGet(...) --> 'CM Refresh Time'
				String link   = "/graph.html?subscribe=true&startTime=2h&sessionName=" + srvName + "&graphList=CmSummary_CmRefreshTime&gcols=1";
				String button = "<a href='" + link + "' target='_blank' class='btn btn-sm btn-primary dbx-button-image " + dbxType + " mb-2 me-2' role='button'>" + srvName + "</a>";
				
				out.println(button);
			}
			else
			{
				_logger.warn("---UNKNOWN---ENTRY: type=|" + layoutEntry.getType() + "|, text=|" + layoutEntry.getText() + "|.");
			}
		}
	}
	
	/** 'Bearer xxx' / 'Basic xxx' inside a value, for example dbxtune.management.info={"authorization":"Bearer xxx"} (the key does not say it is a secret) */
	private static final Pattern AUTH_HEADER_VALUE = Pattern.compile("(?i)\\b(Bearer|Basic)(\\s+)[^\\s\"',}]+");

	/** Begin a page section (a card). Its header folds it (dbxOverview.js). */
	private static void printSectionBegin(PrintWriter out, String divId, String sectionName)
	{
		out.println("<div class='card mb-3 dbx-sec' id='" + divId + "'> ");
		out.println("<h5 class='card-header' id='heading_" + divId + "'> ");
		out.println("  <b>" + sectionName + "</b> ");
		out.println("  <span class='badge dbx-sec-count' hidden></span> ");
		out.println("  <i class='fa fa-chevron-down chev'></i> ");
		out.println("</h5> ");
		out.println("<div class='card-body'> ");
	}

	/**
	 * End a page section. A headerText (for example '819 reports') is shown in the section header, and navCount in the section menu.
	 * Counts are only known when the content is written, so dbxOverview.js moves them into the header and the menu.
	 */
	private static void printSectionEnd(PrintWriter out, String headerText, String navCount, String badgeClass)
	{
		if (headerText != null)
			out.println("<span class='dbx-sec-count-src' hidden data-text='" + headerText + "' data-count='" + navCount + "' data-class='" + badgeClass + "'></span>");
		out.println("</div> "); // end: card-body
		out.println("</div> "); // end: card
	}

	/** The toolbar above a list of per-server blocks: Expand all / Collapse all / filter */
	private static void printBlockToolbar(PrintWriter out, String listId, String filterPlaceholder)
	{
		out.println("<div class='dbx-section-toolbar' data-list='" + listId + "'>");
		out.println("  <button type='button' class='btn btn-sm btn-outline-secondary' data-act='expand'><i class='fa fa-angles-down'></i> Expand all</button>");
		out.println("  <button type='button' class='btn btn-sm btn-outline-secondary' data-act='collapse'><i class='fa fa-angles-up'></i> Collapse all</button>");
		out.println("  <input type='text' class='form-control form-control-sm' placeholder='" + filterPlaceholder + "' data-act='filter'>");
		out.println("</div>");
	}

	/** 12.3 KB / 4.5 MB / 1.2 GB */
	private static String humanSize(long bytes)
	{
		if (bytes < 1024L * 1024)        return String.format("%.1f KB", bytes / 1024.0);
		if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
		return String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0);
	}

	/** 'HH:mm' for today, otherwise 'yyyy-MM-dd HH:mm' */
	private static String shortTs(long timeMs)
	{
		String day = new SimpleDateFormat("yyyy-MM-dd").format(new Date(timeMs));
		if (day.equals(new SimpleDateFormat("yyyy-MM-dd").format(new Date())))
			return new SimpleDateFormat("HH:mm").format(new Date(timeMs));
		return new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(timeMs));
	}

	/** Server names in the order of the landing page (serverOrder); 'first' (if not null) always first, unknown names last (by name) */
	private static List<String> sortByServerOrder(Collection<String> names, List<String> serverOrder, String first)
	{
		List<String> sorted = new ArrayList<>(names);
		sorted.sort(Comparator.comparingInt((String n) ->
		{
			if (first != null && first.equals(n))
				return -1;
			int i = serverOrder.indexOf(n);
			return i < 0 ? Integer.MAX_VALUE : i;
		}).thenComparing(String.CASE_INSENSITIVE_ORDER));
		return sorted;
	}

	/** Bootstrap colour for a Daily Summary Report status: NTR, FYI, WARN, ERROR */
	private static String dsrStatusColor(String status)
	{
		if ("NTR" .equals(status)) return "success";
		if ("FYI" .equals(status)) return "info";
		if ("WARN".equals(status)) return "warning";
		return "danger";
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) 
	throws ServletException, IOException
	{
		// Check for known input parameters
		if (Helper.hasUnKnownParameters(req, resp, "refresh", "op", "srv"))
			return;

		resp.setContentType("text/html");
		resp.setCharacterEncoding("UTF-8");
//		resp.setContentType("application/json");
//		resp.setCharacterEncoding("UTF-8");
		PrintWriter out = resp.getWriter();

		
		String refreshStr   = Helper.getParameter(req, "refresh", "0");
		String reqOperation = Helper.getParameter(req, "op"     , "");
		String reqSrvName   = Helper.getParameter(req, "srv"    , "");

		int refresh = StringUtil.parseInt(refreshStr, 0);


		String linkToolTip = "Open this recording in native/desktop DbxTune application.\nBy clicking this; a request will be sent to the first DbxTune application which you started on your local (PC) client";
		String dbxTuneGuiUrl = "http://localhost:PORT/connect-offline?url=";

		String username = System.getProperty("user.name");
		String hostname = InetAddress.getLocalHost().getHostName();
		String h2Hostname = Configuration.getCombinedConfiguration().getProperty(PROPKEY_h2Hostname, DEFAULT_h2Hostname);

		out.println("<!DOCTYPE html>"); // standards mode (Bootstrap 5 needs it; without it the window does not scroll to #links)
		out.println("<html>");
		out.println("<head>");

		out.println("<title>Server Overview</title> ");
		
		if (refresh > 0)
			out.println("<meta http-equiv='refresh' content='" + refresh + "' />");

		out.println(HtmlStatic.getOverviewHead());
		
		out.println("<style type='text/css'>");
//		out.println("  .topright { position: absolute; top: 8px; right: 16px; font-size: 14px; }"); // topright did not work with bootstrap (and navigation bar) 

		out.println("    /* The below data-tooltip is used to show Actual exected SQL Text, as a tooltip where a normalized text is in a table cell */ ");
		out.println("    [data-tooltip] { ");
		out.println("        position: relative; ");
		out.println("    } ");
		out.println();
		out.println("    /* 'tooltip' CSS settings for SQL Text... */ ");
		out.println("    [data-tooltip]:hover::before { ");
		out.println("        content: attr(data-tooltip);		 ");
//		out.println("        content: 'Click to Open Text Dialog...'; ");
		out.println("        position: absolute; ");
		out.println("        z-index: 103; ");
		out.println("        top: 20px; ");
		out.println("        left: 30px; ");
		out.println("        width: 1000px; ");
		out.println("        height: 900px; ");
//		out.println("        width: 220px; ");
		out.println("        padding: 10px; ");
		out.println("        background: #454545; ");
		out.println("        color: #fff; ");
		out.println("        font-size: 11px; ");
		out.println("        font-family: Courier; ");
		out.println("        white-space: pre-wrap; ");
		out.println("    } ");
		out.println("    [data-title]:hover::after { ");
		out.println("        content: ''; ");
		out.println("        position: absolute; ");
		out.println("        bottom: -12px; ");
		out.println("        left: 8px; ");
		out.println("        border: 8px solid transparent; ");
		out.println("        border-bottom: 8px solid #000; ");
		out.println("    } ");
		
		
		out.println("</style>");

		out.println("<link href='/scripts/prism/prism-1.30.0.css' rel='stylesheet' />");
		out.println("<link href='/scripts/dbxtune/css/dbxSideToc.css' rel='stylesheet' />");
		out.println("<link href='/scripts/dbxtune/css/dbxOverview.css' rel='stylesheet' />");
		out.println("<script src='/scripts/dbxtune/js/dbxSideToc.js'></script>");

		out.println("</head>");

		out.println("<body>");
		out.println("<script src='/scripts/prism/prism-1.30.0.js'></script> ");

		out.println(HtmlStatic.getOverviewNavbar());

		out.println("<div class='container-fluid py-3'>");
		out.println("<div class='dbx-side-layout'>"); // the menu can be hidden and resized (dbxSideToc.js/css)

		//----------------------------------------------------
		// Section menu (left, sticky). The counts are set by dbxOverview.js (from each section)
		//----------------------------------------------------
		String[][] menuSections = {
			{ "ud-content"        , "User Defined Content"   },
			{ "ud-actions"        , "User Defined Actions"   },
			{ "cm-refresh-time"   , "Collector Refresh Time" },
			{ "active"            , "Active Recordings"      },
			{ "alarms"            , "Active Alarms"          },
			{ "logfiles"          , "LOG Directory"          },
			{ "conffiles"         , "CONF Directory"         },
			{ "reportfiles"       , "REPORTS"                },
			{ "central"           , "Dbx CENTRAL database"   },
			{ "offline"           , "Offline databases"      },
			{ "active_filecontent", "Collector meta-data"    },
		};
		String osMetricsLinks = ""
			+ "<a href='graph.html?subscribe=false&startTime=4h&sessionName=DbxCentral' target='_blank'>DbxCentral (OS) Metrics</a> "
			+ "(<a href='graph.html?subscribe=false&startTime=4h&sessionName=DbxcLocalMetrics&graphList=all' target='_blank'>all graphs</a>), last 4 hours";
		String autoRefreshLink = (refresh > 0)
			? "<a class='nav-link' href='/overview'><span><i class='fa fa-rotate fa-fw'></i> Auto-refresh " + refresh + "s is <b>on</b></span><span class='small'>turn off</span></a>"
			: "<a class='nav-link' href='/overview?refresh=60'><span><i class='fa fa-rotate fa-fw'></i> Auto-refresh every 60s</span></a>";

		out.println("<button type='button' class='dbx-side-open' title='Show the section menu'>&#9776;</button>");
		out.println("<nav class='dbx-side dbx-ov-side nav flex-column' id='dbx-ov-side' aria-label='Page sections'>");
		out.println("  <div class='dbx-side-head'><h6>Sections</h6><button type='button' class='dbx-side-hide' title='Hide the section menu'>&laquo;</button></div>");
		for (String[] ms : menuSections)
			out.println("  <a class='nav-link' href='#" + ms[0] + "'>" + ms[1] + " <span class='badge' hidden></span></a>");
		out.println("  <h6>Page</h6>");
		out.println("  <a class='nav-link' href='#' id='dbx-ov-expand-all'><span><i class='fa fa-angles-down fa-fw'></i> Expand all sections</span></a>");
		out.println("  <a class='nav-link' href='#' id='dbx-ov-collapse-all'><span><i class='fa fa-angles-up fa-fw'></i> Collapse all sections</span></a>");
		out.println("  " + autoRefreshLink);
		out.println("  <a class='nav-link' href='graph.html?subscribe=false&startTime=4h&sessionName=DbxCentral' target='_blank'><span><i class='fa fa-chart-line fa-fw'></i> DbxCentral OS metrics</span></a>");
		out.println("  <a class='nav-link' href='graph.html?subscribe=false&startTime=4h&sessionName=DbxcLocalMetrics&graphList=all' target='_blank'><span><i class='fa fa-chart-line fa-fw'></i> DbxCentral OS metrics, all graphs</span></a>");
		out.println("</nav>");
		out.println("<div class='dbx-side-grip' title='Drag to change the width (double click: default width)'></div>");
		out.println("<script>dbxSideToc.init(document.currentScript.parentNode, 'dbxOverview');</script>"); // here: saved width/hidden state before it is drawn

		out.println("<main class='dbx-side-main'>");

		String ver = "Version: " + Version.getVersionStr() + ", Build: " + Version.getBuildStr();

		out.println("<div class='dbx-ov-head mb-2'>");
		out.println("  <h1>DbxTune Central - " + username + "@" + hostname + "</h1>");
		out.println("  <span class='text-body-secondary small'>Page loaded <b id='last-update-ts'>0 seconds ago</b></span>");
		out.println("  <span class='text-body-secondary small ms-auto'>" + ver + "</span>"); // right end of the line
		out.println("</div>");

		// Small screens have no section menu: a line with the links instead
		out.println("<p class='d-lg-none small'>");
		for (String[] ms : menuSections)
			out.println("  <a href='#" + ms[0] + "'>" + ms[1] + "</a> &middot; ");
		out.println("  " + osMetricsLinks + " &middot; " + (refresh > 0 ? "<a href='/overview'>turn off auto-refresh</a>" : "<a href='/overview?refresh=60'>auto-refresh every 60s</a>"));
		out.println("</p>");

		out.println("<script>");
		out.println("function toggle_visibility(id) { ");
		out.println("    var e = document.getElementById(id); ");
		out.println("    e.style.display = (e.style.display == 'block') ? 'none' : 'block'; ");
		out.println("} ");
		out.println("</script>");
		out.println("");
		out.println("");
		
/*
		out.println("");
		out.println("Auto update page");
		out.println("<select name='custom' id='auto-refresh' class='selectpicker box-shadow' onchange='autoRefresh();'>");
		out.println("  <option value='10'>10 seconds</option>");
		out.println("  <option value='20'>20 seconds</option>");
		out.println("  <option value='30'>30 seconds</option>");
		out.println("  <option value='40'>40 seconds</option>");
		out.println("  <option value='60'>60 seconds</option>");
		out.println("  <option value='Off' selected='selected'>Off</option>");
		out.println("</select>");
		out.println("");
		
		out.println("<script>");
		out.println("                                           ");
		out.println("function autoRefresh() {                   ");
		out.println("    var selectBox     = document.getElementById('auto-refresh'); ");
		out.println("    var selectedValue = selectBox.options[selectBox.selectedIndex].value; ");
		out.println("    console.log('autoRefresh(): selectedValue='+selectedValue);  ");
		out.println("    if (selectedValue !== 'Off') ");
		out.println("    { ");
		out.println("        setTimeout(autoRefresh, selectedValue*1000); ");
		out.println("        window.location.reload(); ");
		out.println("    } ");
		out.println("}                                          ");
		out.println("                                           ");
		out.println("</script>");
		out.println("");
*/

//		out.println("View online and historical performance charts for the monitored servers <a href='http://not-yet-implemented'>here</a><br>");
//		out.println("Download the native/desktop AseTune application <a href='http://not-yet-implemented'>here</a><br>");




		// -----------------------------------------------------------
		// get Config files from local *running* DbxTune collectors/servers
		HashMap<String, Configuration> srvInfoMap = new HashMap<>();
		for (String file : getInfoFilesDbxTune())
		{
			File f = new File(file);
			
			Configuration conf = new Configuration(file);
			String srvName     = f.getName().split("\\.")[0];

			srvInfoMap.put(srvName, conf);
		}

		// -----------------------------------------------------------
		// get entries from the Persist Reader
		LinkedHashMap<String, DbxCentralSessions> centralSessionMap = new LinkedHashMap<>();
		List<DbxCentralSessions> centralSessionList = new ArrayList<>();
		try
		{
			boolean onlyLast  = true;
			CentralPersistReader reader = CentralPersistReader.getInstance();
			centralSessionList = reader.getSessions( onlyLast, -1 );
			
			for (DbxCentralSessions s : centralSessionList)
				centralSessionMap.put(s.getServerName(), s);
		}
		catch(SQLException ex) 
		{
			out.println("Problems reading from PersistReader. Caught: " + ex);
		}


		// -----------------------------------------------------------
		// get entries from the Persist Reader (in the same ORDER as the "Landing page" 
		boolean orderedAsLandingPage = true;
		List<DbxCentralSessions>     orderedSessionList  = null;
		List<DbxCentralServerLayout> orderedServerLayout = null;
		if (orderedAsLandingPage)
		{

			String filename = StringUtil.hasValue(DbxTuneCentral.getAppConfDir()) ? DbxTuneCentral.getAppConfDir() + "/SERVER_LIST" : "conf/SERVER_LIST";
			File f = new File(filename);
			if (f.exists())
			{
				try 
				{
					orderedServerLayout = DbxCentralServerLayout.getFromFile(filename, CentralPersistReader.getInstance());
					orderedSessionList  = DbxCentralServerLayout.getServerSessions(orderedServerLayout);
				}
				catch (IOException ex)
				{
					_logger.warn("Problems reading file '" + f + "'. This is used to sort the 'sessions list'. Skipping this... Caught: " + ex);
				}
				catch(SQLException ex) 
				{
					out.println("Problems reading from PersistReader. Caught: " + ex);
				}
			}
			else
			{
				_logger.info("Sorting sessions will not be done. file '" + f + "' do not exist.");
			}
		}
			


		//----------------------------------------------------
		// User Defined Charts
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "User Defined Charts and Reports";
			String divId       = "ud-content";

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			
			// If no Chart was found, get instructions on HOW to create a User Defined Chart
			String templateText = UserDefinedChartManager.getInstance().getTemplateText();

			// -----------------------------------------------------------
			// Loop and print values from the Manager
			List<IUserDefinedChart> userDefinedCharts = UserDefinedChartManager.getInstance().getCharts();
			if (userDefinedCharts.isEmpty())
			{
				out.println("Below is a template how to create a User Defined Chart ");
				out.println("<a href='#' onclick=\"toggle_visibility('ud-chart-template');\">show/hide template</a> ");
				out.println("<div id='ud-chart-template' style='display:none;'>");

				out.println("<br><b>NO User Defined charts has been created.</b><br>");
				out.println("Create a file with the below content in directory: <code>" + CONF_DIR + "</code><br>");
				out.println("Name the file <code>someName.ud.content.props</code><br>");

				out.println("<hr>");
				out.println("<pre>");
				out.println(templateText);
				out.println("</pre>");
				out.println("<hr>");

				out.println("</div>");
			}
			else
			{
				out.println("<p>In here you can find various Chart(s), which is created by your organization!</p>");
				out.println("<details>");
				out.println("<summary>Column description</summary>");
				out.println("  <ul>");
				out.println("    <li><b>Name                       </b> - Name of the chart</li>");
				out.println("    <li><b>Server                     </b> - Name of the server we are collecting data from</li>");
				out.println("    <li><b>Chart Type                 </b> - Type of chart. (timeline-gantt/line/bar)</li>");
				out.println("    <li><b>Description                </b> - Description, provided by your organization.</li>");
				out.println("    <li><b>URL                        </b> - Click here to view the chart.</li>");
				out.println("    <li><b>File Name                  </b> - Source file for the Chart.</li>");
				out.println("  </ul>");
				out.println("</details>");
//				out.println("<br><hr>");
//				out.println("<h3>Active Recordings</h3>");
				out.println("<div class='dbx-table-wrap'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
				out.println("<thead>");
				out.println("  <tr>");
				out.println("    <th title='Name of the chart'>Name</th>");
				out.println("    <th title='Name of the server we are collecting data from'>Server</th>");
				out.println("    <th title='Type of chart (timeline-gantt, line, bar)'>Chart Type</th>");
				out.println("    <th title='Description, provided by your organization'>Description</th>");
				out.println("    <th title='Click here to view the chart'>URL</th>");
				out.println("    <th title='Source file for the chart'>File Name</th>");
				out.println("  </tr>");
				out.println("</thead>");
				out.println("<tbody>");

				for (IUserDefinedChart chart : UserDefinedChartManager.getInstance().getCharts())
				{
					String name        = chart.getName();
					String srvName     = chart.getDbmsServerName();
					String srvDesc     = chart.getDescription();
					String chartType   = chart.getChartType().toString();
					String url         = chart.getUrl(); // "/api/udc?name=" + name + "&srvName=" + srvName + "&startTime=-2");
					String filename    = chart.getConfigFilename();

					Path filenamePath = Paths.get(filename);
					filename = "<a href='/conf?name=" + filenamePath.getFileName() + "'>" + filename + "</a>";

					String td = chart.isValid() ? "<td>" : "<td class='text-danger-emphasis'>";

					out.println("  <tr>");
					out.println("    " + td + "<a href='" + url + "'>" + name + "</a></td>");
					out.println("    " + td + srvName + "</td>");
					out.println("    " + td + chartType + "</td>");
					out.println("    " + td + srvDesc + "</td>");
					out.println("    " + td + "<a href='" + url + "' target='_blank'><code>" + url + "</code></a></td>");
					out.println("    " + td + filename + "</td>");
					out.println("  </tr>");
					
//					String appName     = conf.getProperty("dbxtune.app.name", "-unknown-");
//					String srvName     = f.getName().split("\\.")[0];
//					String srvDesc     = getSrvDescription(srvName);
//					String refreshRate = conf.getProperty("dbxtune.refresh.rate", "-unknown-");
//					String url         = conf.getProperty("pcs.h2.jdbc.url");
//					String dbxTuneUrl  = dbxTuneGuiUrl + url;
	//
//					srvConfigMap.put(srvName, conf);
				}

				out.println("</tbody>");
				out.println("</table></div>");

			
				out.println("Below is a template how to create a User Defined Chart ");
				out.println("<a href='#' onclick=\"toggle_visibility('ud-chart-template');\">show/hide template</a> ");
				out.println("<div id='ud-chart-template' style='display:none;'>");

				out.println("<br>");
				out.println("Create a file with the below content in directory: <code>" + CONF_DIR + "</code><br>");
				out.println("Name the file <code>someName.ud.content.props</code><br>");

				out.println("<hr>");
				out.println("<pre>");
				out.println(templateText);
				out.println("</pre>");
				out.println("<hr>");

				out.println("</div>");
			}			
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, userDefinedCharts.isEmpty() ? null : userDefinedCharts.size() + "", userDefinedCharts.size() + "", "text-bg-secondary");
		}



		//----------------------------------------------------
		// User Defined Actions
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "User Defined Actions";
			String divId       = "ud-actions";

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			
			// If no Chart was found, get instructions on HOW to create a User Defined Chart
			String templateText = UserDefinedActionManager.getInstance().getTemplateText();

			// -----------------------------------------------------------
			// Loop and print values from the Manager
			List<IUserDefinedAction> userDefinedActions = UserDefinedActionManager.getInstance().getActions();
			if (userDefinedActions.isEmpty())
			{
				out.println("Below is a template how to create a User Defined Action ");
				out.println("<a href='#' onclick=\"toggle_visibility('ud-action-template');\">show/hide template</a> ");
				out.println("<div id='ud-action-template' style='display:none;'>");

				out.println("<br><b>NO User Defined Action has been created.</b><br>");
				out.println("Create a file with the below content in directory: <code>" + CONF_DIR + "</code><br>");
				out.println("Name the file <code>someName.ud.action.props</code><br>");

				out.println("<hr>");
				out.println("<pre>");
				out.println(templateText);
				out.println("</pre>");
				out.println("<hr>");

				out.println("</div>");
			}
			else
			{
				out.println("<p>In here you can find various Action(s), which is created by your organization!</p>");
				out.println("<details>");
				out.println("<summary>Column description</summary>");
				out.println("  <ul>");
				out.println("    <li><b>Name                       </b> - Name of the action</li>");
				out.println("    <li><b>Server                     </b> - Name of the server we are executing the action at</li>");
				out.println("    <li><b>Action Type                </b> - Type of action. (xxx|yyy|zzz)</li>");
				out.println("    <li><b>Description                </b> - Description, provided by your organization.</li>");
				out.println("    <li><b>Authorization              </b> - What user/role is needed to execute this Action.</li>");
//				out.println("    <li><b>URL                        </b> - Click here to view the chart.</li>");
				out.println("    <li><b>Log File Name              </b> - Log file for the Action.</li>");
				out.println("    <li><b>File Name                  </b> - Source file for the Action.</li>");
				out.println("  </ul>");
				out.println("</details>");

//				out.println("<br><hr>");
//				out.println("<h3>Active Recordings</h3>");
				out.println("<div class='dbx-table-wrap'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
				out.println("<thead>");
				out.println("  <tr>");
				out.println("    <th title='Name of the action'>Name</th>");
				out.println("    <th title='Name of the server we are executing the action at'>Server</th>");
				out.println("    <th title='Type of action. Hover the value to see the command'>Action Type</th>");
				out.println("    <th title='Description, provided by your organization'>Description</th>");
//				out.println("    <th>URL</th>");
				out.println("    <th title='What user or role is needed to execute this action'>Authorization</th>");
				out.println("    <th title='Log file for the action'>Log File Name</th>");
				out.println("    <th title='Source file for the action'>File Name</th>");
				out.println("  </tr>");
				out.println("</thead>");
				out.println("<tbody>");

				for (IUserDefinedAction udAction : UserDefinedActionManager.getInstance().getActions())
				{
					String url         = udAction.getUrl();

					String name        = udAction.getName();
//					String srvName     = udAction.getDbmsServerName();
					String srvName     = udAction.getOnServerName();
					String srvDesc     = udAction.getDescription();
					String actionType  = udAction.getActionType().toString();
//					String url         = udAction.getUrl(); // "/api/udc?name=" + name + "&srvName=" + srvName + "&startTime=-2");
					String logFilename = udAction.getLogFilename();
					String filename    = udAction.getConfigFilename();

					if (StringUtil.isNullOrBlank(logFilename))
					{
						logFilename = "-none-";
					}
					else
					{
						Path logFilenamePath = Paths.get(logFilename);
						logFilename = "<a href='/log?name=" + logFilenamePath.getFileName() + "'>" + logFilename + "</a>";
					}
					
					Path filenamePath = Paths.get(filename);
					filename = "<a href='/conf?name=" + filenamePath.getFileName() + "'>" + filename + "</a>";
					
					String auth = "";
					auth += "Roles: "   + udAction.getAuthorizedRoles();
					auth += "; Users: " + udAction.getAuthorizedUsers();
					if (udAction.getAuthorizedRoles().isEmpty() && udAction.getAuthorizedUsers().isEmpty())
					{
						auth = "-none-";
					}
					
//					String td = udAction.isValid() ? "<td>" : "<td style='color:red'>";
					String style = udAction.isValid() ? "" : "class='text-danger-emphasis'";
					String typeTt = "";
					String cmd = udAction.getCommand();
//					actionType = "<div data-bs-toggle='modal' data-bs-target='#FIXME' data-objectname='" + name + "' data-tooltip=\"" + StringEscapeUtils.escapeHtml4(sql) + "\">&#x1F4AC; " + actionType + "</div>";
					actionType = "<div data-tooltip=\"" + StringEscapeUtils.escapeHtml4(cmd) + "\">&#x1F4AC; " + actionType + "</div>";

					out.println("  <tr>");
					out.println("    <td "                       + style + ">" + "<a href='" + url + "'>" + name + "</a></td>");
					out.println("    <td "                       + style + ">" + srvName + "</td>");
					out.println("    <td title='" + typeTt + "'" + style + ">" + actionType + "</td>");
					out.println("    <td "                       + style + ">" + srvDesc + "</td>");
//					out.println("    <td "                       + style + ">" + "<a href='" + url + "' target='_blank'><code>" + url + "</code></a></td>");
					out.println("    <td "                       + style + ">" + auth + "</td>");
					out.println("    <td "                       + style + ">" + logFilename + "</td>");
					out.println("    <td "                       + style + ">" + filename + "</td>");
					out.println("  </tr>");
				}

				out.println("</tbody>");
				out.println("</table></div>");

			
				out.println("Below is a template how to create a User Defined Action ");
				out.println("<a href='#' onclick=\"toggle_visibility('ud-action-template');\">show/hide template</a> ");
				out.println("<div id='ud-action-template' style='display:none;'>");

				out.println("<br>");
				out.println("Create a file with the below content in directory: <code>" + CONF_DIR + "</code><br>");
				out.println("Name the file <code>someName.ud.action.props</code><br>");

				out.println("<hr>");
				out.println("<pre>");
				out.println(templateText);
				out.println("</pre>");
				out.println("<hr>");

				out.println("</div>");
			}
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, userDefinedActions.isEmpty() ? null : userDefinedActions.size() + "", userDefinedActions.size() + "", "text-bg-secondary");
		}



		//----------------------------------------------------
		// CM Refresh Time
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "Collector Refresh Time";
			String divId       = "cm-refresh-time";

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			out.println("<p>");
			out.println("Below is charts on <b><i>Refresh Time</i></b> for each individual DbxTune Collector<br>");
			out.println("<i>This may be used to check/enhance which CM's that may be suboptimal, and may need enhancements...<br>");
			out.println("   or how heavy DBMS Server load may impact in CM Refresh Time.</i>");
			out.println("</p>");

			// Choose what list to traverse
			List<DbxCentralSessions> sessionList = centralSessionList;
			if (orderedSessionList != null)
				sessionList = orderedSessionList;
			
			// Create "ALL" servers
			if (true)
			{
				List<String> allSrvList = new ArrayList<>();
				for (DbxCentralSessions session : sessionList)
				{
					if (session == null)
						continue;

					if (session.hasStatus(DbxCentralSessions.ST_DISABLED))
					{
						_logger.info("List Active Recording: Skipping server '" + session.getServerName() + "', due to status: DISABLED.");
						continue;
					}

					String srvName   = session.getServerName();
					allSrvList.add(srvName);
				}

				// NOTE: If the below text is CHANGED, ALSO Change in method: printServerLayout_CmRefreshButtons(...)
				String link   = "/graph.html?subscribe=true&startTime=2h&sessionName=" + StringUtil.toCommaStr(allSrvList, ",") + "&graphList=CmSummary_CmRefreshTime&gcols=1";
				String button = "<a href='" + link + "' target='_blank' class='btn btn-sm btn-primary mb-2 me-2' role='button'>ALL Servers</a>";

				out.println(button);
				out.println("<br>");
			}
			
			
			// And the "individual servers"
			if (orderedServerLayout != null)
			{
				printServerLayout_CmRefreshButtons(out, orderedServerLayout, new boolean[] {false});
			}
			else
			{
				out.println("<br>");
				out.println("<b>Individual Servers</b>");
				
				for (DbxCentralSessions session : sessionList)
				{
					if (session.hasStatus(DbxCentralSessions.ST_DISABLED))
					{
						_logger.info("List Active Recording: Skipping server '" + session.getServerName() + "', due to status: DISABLED.");
						continue;
					}
	
					String srvName   = session.getServerName();
					String dbxType   = "dbx-button-" + session.getProductString().toLowerCase(); // dbx-button-asetune
	
					// NOTE: If the below text is CHANGED, ALSO Change in method: printServerLayout_CmRefreshButtons(...)
					String link   = "/graph.html?subscribe=true&startTime=2h&sessionName=" + srvName + "&graphList=CmSummary_CmRefreshTime&gcols=1";
					String button = "<a href='" + link + "' target='_blank' class='btn btn-sm btn-primary dbx-button-image " + dbxType + " mb-2 me-2' role='button'>" + srvName + "</a>";
	
					out.println(button);
				}
			}
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, null, null, null);
		}



		//----------------------------------------------------
		// ACTIVE Recordings
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "Active Recordings";
			String divId       = "active";

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			out.println("<p>What DbxTune collectors are currently running on <b>this</b> machine.</p>");
			out.println("<details>");
			out.println("<summary>Column description</summary>");
			out.println("  <ul>");
			out.println("    <li><b>AppName                    </b> - Type of DbxTune Collector</li>");
			out.println("    <li><b>Server                     </b> - Name of the server we are collecting data from</li>");
			out.println("    <li><b>Description                </b> - Description, fetched from the <code>conf/SERVER_LIST</code> file.</li>");
			out.println("    <li><b>RefreshRate                </b> - How often does this collector fetch data</li>");
			out.println("    <li><b>Age                        </b> - How many seconds since last collection was made for this server</li>");
			out.println("    <li><b>isLocal                    </b> - If the collector is running on the Dbx Central host. (which enables us to view log files etc.)</li>");
			out.println("    <li><b>URL                        </b> - Click here to view the <b>detailed</b> recording. Note: You must have the Native DbxTune application started on your PC/Client machine.</li>");
			out.println("    <li><b>DbxTune Log File (full)    </b> - View the DbxTune log file</li>");
			out.println("    <li><b>DbxTune Log File (discard) </b> - View the DbxTune log file, but discard lines containing 'Persisting Counters using', so it's easier to <i>spot</i> issues...</li>");
			out.println("    <li><b>DbxTune Log File (free-text discard) </b> - View the DbxTune log file, but discard the text you typed in the input field</li>");
			out.println("  </ul>");
			out.println("</details>");
//			out.println("<br><hr>");
//			out.println("<h3>Active Recordings</h3>");
			out.println("<div class='dbx-table-wrap'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
			out.println("<thead>");
			out.println("  <tr>");
			out.println("    <th title='Type of DbxTune Collector'>AppName</th>");
			out.println("    <th title='Name of the server we are collecting data from'>Server</th>");
			out.println("    <th title='Description, from the conf/SERVER_LIST file'>Description</th>");
			out.println("    <th title='How often (seconds) this collector fetches data'>RefreshRate</th>");
			out.println("    <th title='Seconds since the last sample for this server (red: older than 5 sample intervals)'>Age</th>");
			out.println("    <th title='Yes if the collector runs on the Dbx Central host (then its log files can be viewed)'>IsLocal</th>");
			out.println("    <th title='Click to view the detailed recording in the native DbxTune application (it must be started on your PC)'>URL</th>");
			out.println("    <th title='View the DbxTune log file'>DbxTune Log File (full)</th>");
			out.println("    <th title='View the DbxTune log file without the lines with: Persisting Counters using'>DbxTune Log File (discard)</th>");
			out.println("    <th title='View the DbxTune log file without the lines that match the text you type (regexp), hit Enter'>DbxTune Log File (free-text discard)</th>");
			out.println("  </tr>");
			out.println("</thead>");
			out.println("<tbody>");
			
			// -----------------------------------------------------------
			// Loop and print values from the Persist Reader
			for (DbxCentralSessions session : centralSessionList)
			{
				if (session.hasStatus(DbxCentralSessions.ST_DISABLED))
				{
					_logger.info("List Active Recording: Skipping server '" + session.getServerName() + "', due to status: DISABLED.");
					continue;
				}
				
//				// If last sample is older than 24 Hours lets not present it as an active recording
//				int threshold = 3600 * 24;
//				if (session.getLastSampleAgeInSec() > threshold || session.getLastSampleAgeInSec() < 0)
//				{
//					_logger.info("List Active Recording: Skipping server '"+session.getServerName()+"', due to 'old age'. " +
//							"LastSampleAgeInSec="+session.getLastSampleAgeInSec() + " ("+TimeUtils.msToTimeStr("%HH:%MM:%SS", session.getLastSampleAgeInSec()*1000)+")" +
//							", threshold="+threshold+" seconds. ("+TimeUtils.msToTimeStr("%HH:%MM:%SS", threshold*1000)+")");
//					continue;
//				}
				
				boolean isLocalCollector = session.getCollectorIsLocal();
				
				String appName     = session.getProductString();
				String srvName     = session.getServerName();
				String srvDesc     = session.getServerDescription();
				int    refreshRate = session.getCollectorSampleInterval();
				long   refreshAge  = session.getLastSampleAgeInSec();
				String collectHost = session.getCollectorHostname();
				String collectUrl  = session.getCollectorCurrentUrl();
				String url         = "jdbc:h2:tcp://" + collectHost + ":19092/" + srvName + "_" + (new SimpleDateFormat("yyyy-MM-dd").format(new Date()) + ";IFEXISTS=TRUE");

				String logContentFull    = "NOT Local/Available";
				String logContentDiscard = "NOT Local/Available";
				String logContentFilter  = "NOT Local/Available";

				url = session.getCollectorCurrentUrl();

				if (isLocalCollector)
				{
					collectHost       = "Yes";
					logContentFull    = "<a href='/log?name=" + srvName + ".log'><code>" + srvName + ".log</code></a>";
					logContentDiscard = "<a href='/log?name=" + srvName + ".log&discard=Persisting Counters using'><code>" + srvName + ".log</code></a>";
					logContentFilter  = "<input type='text' placeholder='filter-out some text (regexp can be used), hit <enter> to search' class='search' size='80' style='border:none' onkeydown='openLogFileWithDiscard(this, \"" + srvName + ".log\")'/>";

					Configuration conf = srvInfoMap.get(srvName);
					if (conf != null)
					{
						if (conf.hasProperty("pcs.h2.jdbc.url")) // propdoc:ignore: collector info file
							url = conf.getProperty("pcs.h2.jdbc.url"); // propdoc:ignore: collector info file
					}
				}

				if (StringUtil.hasValue(collectUrl))
					url = collectUrl;

				if (isLocalCollector)
					url = replaceH2UrlHostname(url, h2Hostname);

				// set the correct link where to reach the H2 DB
				String dbxTuneUrl  = dbxTuneGuiUrl.replace(":PORT/", ":" + DbxTune.getGuiWebPort(appName) + "/") + url;
				
				String tdAttr = "";
				if (session.getLastSampleAgeInSec() > (session.getCollectorSampleInterval() * 5) )
					tdAttr = "class='table-danger'";
					
				out.println("  <tr>");
				out.println("    <td>" + appName + "</td>");
				out.println("    <td>" + srvName + "</td>");
				out.println("    <td>" + srvDesc + "</td>");
				out.println("    <td>" + refreshRate + "</td>");
				out.println("    <td " + tdAttr + ">" + refreshAge + "</td>");
				out.println("    <td>" + collectHost + "</td>");
				out.println("    <td><div title='" + linkToolTip + "'><a href='" + dbxTuneUrl + "'><code>" + url + "</code></a></div></td>");
				out.println("    <td>" + logContentFull + "</td>");
				out.println("    <td>" + logContentDiscard + "</td>");
				out.println("    <td>" + logContentFilter + "</td>");
				out.println("  </tr>");
			}
			

//			for (String file : getFilesDbxTune())
//			{
//				File f = new File(file);
//				
//				Configuration conf = new Configuration(file);
//				String appName     = conf.getProperty("dbxtune.app.name", "-unknown-");
//				String srvName     = f.getName().split("\\.")[0];
//				String srvDesc     = getSrvDescription(srvName);
//				String refreshRate = conf.getProperty("dbxtune.refresh.rate", "-unknown-");
//				String url         = conf.getProperty("pcs.h2.jdbc.url");
//				String dbxTuneUrl  = dbxTuneGuiUrl + url;
	//
//				srvConfigMap.put(srvName, conf);
//				
//				out.println("  <tr>");
//				out.println("    <td>" + appName + "</td>");
//				out.println("    <td>" + srvName + "</td>");
//				out.println("    <td>" + srvDesc + "</td>");
//				out.println("    <td>" + refreshRate + "</td>");
//				out.println("    <td><div title='" + linkToolTip + "'><a href='" + dbxTuneUrl + "'><code>" + url + "</code></a></div></td>");
//				out.println("    <td><a href='/log?name="+srvName+".log'><code>"+srvName+".log</code></a></td>");
//				out.println("    <td><a href='/log?name="+srvName+".log&discard=Persisting Counters using'><code>"+srvName+".log</code></a></td>");
//				out.println("    <td><input type='text' placeholder='filter-out some text (regexp can be used), hit <enter> to search' class='search' size='80' style='border:none' onkeydown='openLogFileWithDiscard(this, \""+srvName+".log\")'/></td>");
//				out.println("  </tr>");
//				
//			}
			out.println("</tbody>");
			out.println("</table></div>");
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			// Section header: number of servers, and how many have not sent a sample for 5 sample intervals
			int activeCount = 0;
			int lateCount   = 0;
			for (DbxCentralSessions s : centralSessionList)
			{
				if (s.hasStatus(DbxCentralSessions.ST_DISABLED))
					continue;
				activeCount++;
				if (s.getLastSampleAgeInSec() > (s.getCollectorSampleInterval() * 5))
					lateCount++;
			}
			printSectionEnd(out, activeCount + " servers" + (lateCount > 0 ? ", " + lateCount + " late" : ""), activeCount + "", lateCount > 0 ? "text-bg-danger" : "text-bg-success");
		}



		//----------------------------------------------------
		// ALARMS
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "Active Alarms";
			String divId       = "alarms";

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			out.println("<p>Here you can view Alarm Activity. Both alarms that are currently <b>Active</b>, and the <i>Alarm Log</i> to check what has happened in the past.</p>");
			out.println("<details>");
			out.println("<summary>Column description</summary>");
			out.println("  <ul>");
			out.println("    <li><b>Server             </b> - Server that's monitored</li>");
			out.println("    <li><b>Log File (history) </b> - Click <b>file</b> or <b>table</b> to view the content of the Alarm Log file. <b>file</b>=View it in a <i>raw</i> format (append <code>&discard=Text</code> to filter out <i>stuff</i>). <b>table</b>=View it in a html table, where you can sort or filter on the content. </li>");
			out.println("    <li><b>Last Update        </b> - Last date the Alarm file was updated</li>");
			out.println("    <li><b>Age(M:s)           </b> - Last date the Alarm file was updated in Minutes:Seconds, this is also a good indication that the collector process is <i>running</i> and doing checks.</li>");
			out.println("    <li><b>Alarms             </b> - Content of the Active Alarm File. 'NO ACTIVE ALARMS.' is stating that we are in a <i>good</i> state.</li>");
			out.println("    <li><b>LLL Age(H:M)       </b> - Last Log Line Age in Houres:Minutes - Just states the age of the <b>last</b> line in the Alarm Log</li>");
			out.println("    <li><b>Last Log Line      </b> - Content of the <b>last</b> Alarm Log Line</li>");
			out.println("  </ul>");
			out.println("</details>");
//			out.println("<br><hr>");
//			out.println("<h3>Active Alarms</h3>");
			out.println("<div class='dbx-table-wrap'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
			out.println("<thead>");
			out.println("  <tr>");
			out.println("    <th title='Server that is monitored (red: active alarms, green: no active alarms)'>Server</th>");
			out.println("    <th title='file = the Alarm Log file as text, table = as a table you can sort and filter, pcs = alarm history from the Dbx Central database'>Log File (history)</th>");
			out.println("    <th title='When the Active Alarm file was last updated'>Last Updated</th>");
			out.println("    <th title='Minutes:Seconds since the Active Alarm file was updated. Also shows that the collector is running and doing checks (red: too old)'>Age(M:S)</th>");
			out.println("    <th title='Content of the Active Alarm file. NO ACTIVE ALARMS = a good state'>Alarms</th>");
			out.println("    <th title='Last Log Line Age in Hours:Minutes: the age of the last line in the Alarm Log'>LLL Age(H:M)</th>");
			out.println("    <th title='Content of the last line in the Alarm Log'>Last Log Line</th>");
			out.println("  </tr>");
			out.println("</thead>");
			out.println("<tbody>");

			int alarmSrvCount = 0; // servers with active alarms, for the section header
			for (DbxCentralSessions session : centralSessionList)
			{
				if (session.hasStatus(DbxCentralSessions.ST_DISABLED))
				{
					_logger.info("List Active Recording: Skipping server '" + session.getServerName() + "', due to status: DISABLED.");
					continue;
				}

				String srvName   = session.getServerName();
				String srvTdAttr = "";
				String infoFile  = session.getCollectorInfoFile();
				
				String alarmFileActive = "";
				String alarmFileLog    = "";

				String lastUpdateTs   = "-na-";
				String lastUpdateAge  = "-na-";
				String logFileTd      = "-na-";
				String fileContent    = "-na-";
				String lastLogLine    = "-na-";
				String lastLogLineAge = "-na-";
				String luTdAttr = "";

				boolean isLocalCollector = session.getCollectorIsLocal();
				if (isLocalCollector)
				{
					Configuration infoFileConf = new Configuration(infoFile);

					System.setProperty("SERVERNAME", srvName); // will be used when resolving variables in property values
					alarmFileActive = infoFileConf.getProperty(AlarmWriterToFile.PROPKEY_activeFilename, "");
					alarmFileLog    = infoFileConf.getProperty(AlarmWriterToFile.PROPKEY_logFilename   , "");

	//System.out.println("SRV='"+srvName+"', alarmFileActive="+alarmFileActive);
	//System.out.println("SRV='"+srvName+"', alarmFileLog="+alarmFileLog);

					long refreshRate = 60;
					int  refreshRateAlarmMultiplyer = 10;

					File f_alarmFileActive = new File(alarmFileActive);
					File f_alarmFileLog    = new File(alarmFileLog);

					if (_logger.isDebugEnabled())
						_logger.debug("OverviewServlet: infoFile='" + infoFile + "'[exists=" + (new File(infoFile).exists()) + "], alarmFileActive='" + alarmFileActive + "'[exists=" + (new File(alarmFileActive).exists()) + "], alarmFileLog='" + alarmFileLog + "'[exists=" + (new File(alarmFileLog).exists()) + "].");

//					if (StringUtil.hasValue(alarmFileActive) && f_alarmFileActive.exists())
					if (StringUtil.hasValue(alarmFileActive))
					{
						lastUpdateTs   = "" + (new Timestamp(f_alarmFileActive.lastModified()));
						lastUpdateAge  = TimeUtils.msToTimeStr("%?DD[d ]%?HH[:]%MM:%SS", System.currentTimeMillis()-f_alarmFileActive.lastModified());
//						logFileTd      = "<a href='/log?name="+f_alarmFileLog.getName()+"'>file</a> <a href='/alarmLog?name="+f_alarmFileLog.getName()+"&type=CANCEL'>table</a>: "+f_alarmFileLog.getName();
						logFileTd      = "<a href='/log?name=" + f_alarmFileLog.getName() + "'>file</a> <a href='/alarmLog?name=" + f_alarmFileLog.getName() + "&type=CANCEL'>table</a> <a href='/alarmLog?name=" + srvName + "&age=7d&method=pcs'>pcs</a>: " + f_alarmFileLog.getName();
						fileContent    = getActiveAlarmContent(f_alarmFileActive);
						lastLogLine    = getLastLine(f_alarmFileLog);
						lastLogLineAge = getLastLineAge(lastLogLine);
						
						if (infoFileConf != null && infoFileConf.hasProperty("dbxtune.refresh.rate")) // propdoc:ignore: collector info file
							refreshRate = infoFileConf.getIntProperty("dbxtune.refresh.rate", 60); // propdoc:ignore: collector info file
						else
							refreshRate = session.getLastSampleAgeInSec();

						long alarmFileUpdateAgeSec = -1;
						if (session.getLastSampleTime() != null)
							alarmFileUpdateAgeSec = (System.currentTimeMillis() - session.getLastSampleTime().getTime()) / 1000;
						if (f_alarmFileActive.exists())
							alarmFileUpdateAgeSec = (System.currentTimeMillis() - f_alarmFileActive.lastModified()) / 1000;
						
						if ( alarmFileUpdateAgeSec > (refreshRate * refreshRateAlarmMultiplyer) )
							luTdAttr = "class='table-danger'";
						
						if ( ! "NO ACTIVE ALARMS.".equals(fileContent) )
						{
							srvTdAttr = "class='table-danger'"; // SOME ALARMS == red
							alarmSrvCount++;
						}
						else
							srvTdAttr = "class='table-success'"; // OK == green
					}
					else
					{
						lastUpdateTs   = "" + session.getLastSampleTime();
						lastUpdateAge  = TimeUtils.msToTimeStr("%?DD[d ]%?HH[:]%MM:%SS", System.currentTimeMillis()-session.getLastSampleTime().getTime());
						logFileTd      = "-no-active-alarm-file-";
						logFileTd      = "<a href='/alarmLog?name=" + srvName + "&age=7d&method=pcs'>pcs</a>: -no-active-alarm-file-";
						fileContent    = "-no-active-alarm-file-";
						lastLogLine    = "-no-active-alarm-file-";
						lastLogLineAge = "-no-active-alarm-file-";
						
						refreshRate = session.getLastSampleAgeInSec();

						long alarmFileUpdateAgeSec = -1;
						if (session.getLastSampleTime() != null)
							alarmFileUpdateAgeSec = (System.currentTimeMillis() - session.getLastSampleTime().getTime()) / 1000;
						if (f_alarmFileActive.exists())
							alarmFileUpdateAgeSec = (System.currentTimeMillis() - f_alarmFileActive.lastModified()) / 1000;

						if ( alarmFileUpdateAgeSec > (refreshRate * refreshRateAlarmMultiplyer) )
							luTdAttr = "class='table-danger'";
					}

					System.clearProperty("SERVERNAME");
				}
				else
				{
					lastUpdateTs   = "" + session.getLastSampleTime();
					lastUpdateAge  = TimeUtils.msToTimeStr("%?DD[d ]%?HH[:]%MM:%SS", System.currentTimeMillis()-session.getLastSampleTime().getTime());
					logFileTd      = "-remote-file-";
					logFileTd      = "<a href='/alarmLog?name=" + srvName + "&age=7d&method=pcs'>pcs</a>: -remote-file-";
					fileContent    = "-remote-file-";
					lastLogLine    = "-remote-file-";
					lastLogLineAge = "-remote-file-";
					
				}

				out.println("  <tr> ");
				out.println("    <td " + srvTdAttr + ">"      + srvName        + "</td>");
				out.println("    <td>"                    + logFileTd      + "</td>");
				out.println("    <td>"                    + lastUpdateTs   + "</td>");
				out.println("    <td " + luTdAttr + ">"       + lastUpdateAge  + "</td>");
				out.println("    <td " + srvTdAttr + "><pre>" + fileContent    + "</pre></td>");
				out.println("    <td>"                    + lastLogLineAge + "</td>");
				out.println("    <td><pre>"               + lastLogLine    + "</pre></td>");
				out.println("  </tr>");

//				out.println("  <tr> <td>1</td> <td>2</td> <td>3</td> <td>4</td> <td>5</td> <td>6</td> <td>7</td> </tr>");
			}
			
//			for (String file : getFilesActiveAlarms())
//			{
//				File f = new File(file);
//				String srvName = f.getName().split("\\.")[2];
	//
//				if ("unknown".equals(srvName))
//					continue;
	//
//				String lastUpdateTs   = "" + (new Timestamp(f.lastModified()));
//				String lastUpdateAge  = TimeUtils.msToTimeStr("%?DD[d ]%?HH[:]%MM:%SS", System.currentTimeMillis()-f.lastModified());
//				File   logFile        = new File(LOG_DIR + "/ALARM.LOG." + srvName + ".log");
////				String logFileTd      = "<a href='/alarmLog?name=ALARM.LOG." + srvName + ".log&type=CANCEL'>ALARM.LOG." + srvName + ".log</a>";
//				String logFileTd      = "<a href='/log?name=ALARM.LOG." + srvName + ".log'>file</a> <a href='/alarmLog?name=ALARM.LOG." + srvName + ".log&type=CANCEL'>table</a>: ALARM.LOG." + srvName + ".log";
//				String fileContent    = getActiveAlarmContent(f);
//				String lastLogLine    = getLastLine(logFile);
////				String lastLogLineTs  = "FIXME"; //datetime.datetime.strptime( lastLogLine.split(' - ')[0], '%Y-%m-%d %H:%M:%S.%f' )
//				String lastLogLineAge = getLastLineAge(lastLogLine); //str( datetime.datetime.now() - lastLogLineTs ).split('.', 2)[0][:-3]
	//
//				long refreshRate = 60;
//				int  refreshRateAlarmMultiplyer = 10;
//				String luTdAttr = "";
//				Configuration conf = srvInfoMap.get(srvName);
//				if (conf != null)
//				{
//					refreshRate = StringUtil.parseInt(conf.getProperty("dbxtune.refresh.rate", "60"), 60);
//				}
//				else
//				{
//					DbxCentralSessions session = centralSessionMap.get(srvName);
//					if (session != null)
//					{
//						refreshRate = session.getLastSampleAgeInSec();
//					}
//				}
//				long alarmFileUpdateAgeSec = (System.currentTimeMillis() - f.lastModified()) / 1000;
//				if ( alarmFileUpdateAgeSec > (refreshRate * refreshRateAlarmMultiplyer) )
//					luTdAttr = "class='table-danger'";
//				
//				out.println("  <tr> ");
//				out.println("    <td>"              + srvName        + "</td>");
//				out.println("    <td>"              + logFileTd      + "</td>");
//				out.println("    <td>"              + lastUpdateTs   + "</td>");
//				out.println("    <td "+luTdAttr+">" + lastUpdateAge  + "</td>");
//				out.println("    <td><pre>"         + fileContent    + "</pre></td>");
//				out.println("    <td>"              + lastLogLineAge + "</td>");
//				out.println("    <td><pre>"         + lastLogLine    + "</pre></td>");
//				out.println("  </tr>");
//			}
			out.println("</tbody>");
			out.println("</table></div>");
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, alarmSrvCount == 0 ? "no active alarms" : alarmSrvCount + " servers with alarms", alarmSrvCount + "", alarmSrvCount == 0 ? "text-bg-success" : "text-bg-danger");
		}



		//----------------------------------------------------
		// Server order for the per-server blocks below: as the landing page (SERVER_LIST), then the other servers known by Dbx Central
		//----------------------------------------------------
		List<String> serverOrder = new ArrayList<>();
		if (orderedSessionList != null)
		{
			for (DbxCentralSessions s : orderedSessionList)
				if (s != null && ! serverOrder.contains(s.getServerName()))
					serverOrder.add(s.getServerName());
		}
		for (DbxCentralSessions s : centralSessionList)
			if ( ! serverOrder.contains(s.getServerName()) )
				serverOrder.add(s.getServerName());


		//----------------------------------------------------
		// ALL files in LOG directory: one block per server (its .console, .log + rotated, ALARM.ACTIVE and ALARM.LOG files)
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "All file(s) in the LOG Directory";
			String divId       = "logfiles";

			String GROUP_CENTRAL = "DbxCentral";
			String GROUP_WEB     = "Web request logs";
			String GROUP_OTHER   = "Not monitored any more";

			// Group the files: per server, DbxCentral's own files, web request logs, and files of servers Dbx Central does not know (any more)
			Map<String, List<File>> groups = new HashMap<>();
			int fileCount = 0;
			for (String file : getFilesInLogDir())
			{
				File f = new File(file);
				if (f.isDirectory())
					continue;
				fileCount++;

				String name = f.getName();
				String group;
				if (name.startsWith("ALARM.ACTIVE.") || name.startsWith("ALARM.LOG."))
				{
					String rest = name.substring(name.indexOf('.', "ALARM.".length()) + 1); // 'srv.txt', 'srv.log', 'srv.log.1'
					int dot = rest.indexOf('.');
					group = dot > 0 ? rest.substring(0, dot) : rest;
				}
				else if (name.startsWith("DBX_CENTRAL"))
					group = GROUP_CENTRAL;
				else if (name.startsWith("DbxCentral.web.request"))
					group = GROUP_WEB;
				else
				{
					int dot = name.indexOf('.');
					group = dot > 0 ? name.substring(0, dot) : name;
				}

				if ("DbxCentral".equals(group))
					group = GROUP_CENTRAL;
				if ( ! GROUP_CENTRAL.equals(group) && ! GROUP_WEB.equals(group) && ! centralSessionMap.containsKey(group) )
					group = GROUP_OTHER;

				groups.computeIfAbsent(group, k -> new ArrayList<>()).add(f);
			}
			List<String> groupOrder = sortByServerOrder(groups.keySet(), serverOrder, GROUP_CENTRAL);
			for (String last : new String[] {GROUP_WEB, GROUP_OTHER})
				if (groupOrder.remove(last))
					groupOrder.add(last);

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			out.println("<p class='mb-1'>Files in the <i>log</i> directory <code>" + (new File(LOG_DIR)) + "</code>, one block per server: its <code>.console</code>, <code>.log</code> (+ rotated), <code>ALARM.ACTIVE</code> and <code>ALARM.LOG</code> files.</p>");
			out.println("<p class='mb-1 small text-body-secondary'>"
				+ "<b>plain</b> = all records &middot; "
				+ "<b>discard</b> = all except <code>'Persisting Counters using|Sent subscription data for server'</code> &middot; "
				+ "<b>tail</b> = the last 500 records, and <i>follow</i> the file as it grows &middot; "
				+ "<b>tail+discard</b> = both. "
				+ "To filter out other text: type it in <b>Discard Text</b> and hit <i>Enter</i>.</p>");

			// Shortcuts: open ALL files ending with '.console' (property logfiles.shortcuts) in tail mode, a new tab for each file
			List<String> shortcutLogfilesList = StringUtil.commaStrToList( Configuration.getCombinedConfiguration().getProperty(PROPKEY_LogfilesShortcuts, DEFAULT_LogfilesShortcuts) );
			if ( ! shortcutLogfilesList.isEmpty() )
			{
				out.println("<p class='mb-2 small'>");
				for (String shortcutEntry : shortcutLogfilesList)
				{
					// Strip of char '*' if name starts with "*."
					if (shortcutEntry.startsWith("*."))
						shortcutEntry = shortcutEntry.substring(1);

					// Unique JS function name per shortcut - prevents last-definition-wins when multiple shortcuts are configured
					String openFuncName = "openTailFiles_" + shortcutEntry.replaceAll("[^A-Za-z0-9]", "_");

					List<String> listOfFiles = new ArrayList<>();
					for (String file : getFilesInLogDir())
					{
						File f = new File(file);
						if ( ! f.isDirectory() && f.getName().endsWith(shortcutEntry) )
							listOfFiles.add(f.getName());
					}
					// Sort by server layout order; DBX_CENTRAL always first
					listOfFiles = sortFilesByServerOrder(listOfFiles, serverOrder, shortcutEntry, "DBX_CENTRAL");

					out.println("<a href='javascript:" + openFuncName + "()'><i class='fa fa-up-right-from-square'></i> Open ALL " + listOfFiles.size() + " '" + shortcutEntry + "' files</a> in tail mode (a new tab for each file). ");

					// Build function that will open all files in tail mode
					out.println("<script type='text/javascript'>");
					out.println("    function " + openFuncName + "() ");
					out.println("    { ");
					out.println("        var _files = [");
					for (int fi = 0; fi < listOfFiles.size(); fi++)
						out.println("            '" + listOfFiles.get(fi) + "'" + (fi < listOfFiles.size()-1 ? "," : ""));
					out.println("        ];");
					out.println("        console.log('" + openFuncName + ": opening ' + _files.length + ' file(s):', _files);");
					out.println("        if (_files.length === 0) return;");
					out.println("        // Open first file synchronously - detects popup block immediately");
					out.println("        var w = window.open('/log?name=' + _files[0] + '&tail=5000');");
					out.println("        if (!w) {");
					out.println("            alert('Pop-up blocked by browser.\\n\\nPlease allow pop-ups for this site and try again.\\n(Look for the pop-up blocked icon in the browser address bar)');");
					out.println("            return;");
					out.println("        }");
					out.println("        // Open remaining files with staggered delay to avoid server overload");
					out.println("        for (let i = 1; i < _files.length; i++)");
					out.println("            setTimeout(function() { window.open('/log?name=' + _files[i] + '&tail=5000'); }, i * 2000);");
					out.println("    } ");
					out.println("</script>");
				}
				out.println("</p>");
			}

			printBlockToolbar(out, "logfiles-list", "Filter servers...");
			out.println("<div id='logfiles-list' class='dbx-srv-list dbx-grid-log'>");

			String urlDiscardStr = "&discard=Persisting Counters using|Sent subscription data for server";
			for (String group : groupOrder)
			{
				List<File> files = groups.get(group);
				// .console, .log, rotated logs, ALARM.ACTIVE, ALARM.LOG
				files.sort(Comparator.comparingInt((File lf) ->
				{
					String n = lf.getName();
					if (n.endsWith(".console"))                         return 0;
					if (n.startsWith("ALARM.ACTIVE."))                  return 3;
					if (n.startsWith("ALARM.LOG."))                     return 4;
					if (n.endsWith(".log") && n.indexOf(".log.") < 0)   return 1;
					return 2;
				}).thenComparing(File::getName));

				long totalBytes = 0;
				long lastMod    = 0;
				File console    = null;
				for (File lf : files)
				{
					totalBytes += lf.length();
					lastMod     = Math.max(lastMod, lf.lastModified());
					if (console == null && lf.getName().endsWith(".console"))
						console = lf;
				}

				boolean isOther = GROUP_OTHER.equals(group);
				String lastWritten = (console != null)
					? "console last written <b>" + shortTs(console.lastModified()) + "</b>"
					: "last written <b>" + shortTs(lastMod) + "</b>";
				String right = "";
				if (isOther)
					right = "<span class='badge text-bg-warning' title='Files of servers that Dbx Central does not know (any more): removed or renamed servers'><i class='fa fa-broom'></i> clean-up candidates</span>";
				else if (console != null)
					right = "<a href='/log?name=" + console.getName() + "&tail=5000' onclick='event.stopPropagation()'><i class='fa fa-terminal'></i> tail console</a>";

				out.println("<details class='dbx-srv' id='log-srv-" + group.replaceAll("[^A-Za-z0-9_-]", "_") + "' data-srv='" + group.toLowerCase() + "'>");
				out.println("<summary><i class='fa fa-chevron-right chev'></i>"
					+ "<span class='srv-name'>" + group + "</span>"
					+ "<span class='meta'><b>" + files.size() + "</b> files</span>"
					+ "<span class='meta'>" + humanSize(totalBytes) + "</span>"
					+ "<span class='meta'>" + lastWritten + "</span>"
					+ "<span class='right'>" + right + "</span>"
					+ "</summary>");
				out.println("<div class='body'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
				out.println("<thead><tr>"
                    + "<th title='Click to view the file'>File</th>"
                    + "<th title='plain = all records, discard = all except: Persisting Counters using|Sent subscription data for server, tail = the last 500 records and follow the file as it grows, tail+discard = both'>View</th>"
                    + "<th class='text-end' title='File size'>Size</th>"
                    + "<th title='When the file was last written'>Last Modified</th>"
                    + "<th title='View the file without the lines that match this text (regexp), hit Enter'>Discard Text</th>"
                    + "</tr></thead>");
				out.println("<tbody>");
				for (File f : files)
				{
					String fn = f.getName();
					out.println("  <tr>");
					out.println("    <td><a href='/log?name=" + fn + "'>" + fn + "</a></td>");
					out.println("    <td class='small'>"
						+   "<a href='/log?name=" + fn + "'>plain</a>"
						+ " | <a href='/log?name=" + fn + urlDiscardStr + "'>discard</a>"
						+ " | <a href='/log?name=" + fn + "&tail=5000'>tail</a>"
						+ " | <a href='/log?name=" + fn + urlDiscardStr + "&tail=5000'>tail+discard</a></td>");
					out.println("    <td class='text-end'>" + humanSize(f.length()) + "</td>");
					out.println("    <td>" + (new Timestamp(f.lastModified())).toString().substring(0, 19) + "</td>");
					out.println("    <td><input type='text' class='form-control form-control-sm dbx-discard' placeholder='discard text (regexp), hit Enter' onkeydown='openLogFileWithDiscard(this, \"" + fn + "\")'/></td>");
					out.println("  </tr>");
				}
				out.println("</tbody></table></div>");
				out.println("</details>");
			}
			out.println("</div>"); // end: logfiles-list
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, fileCount + " files", fileCount + "", "text-bg-secondary");

			out.println("<script>");
			out.println("function openLogFileWithDiscard(element, filename) {  ");
			out.println("    if (event.key === 'Enter') { ");
			out.println("        window.open('/log?name='+filename+'&discard='+element.value, '_self')");
			out.println("    }");
			out.println("}                                                     ");
			out.println("</script>");
			out.println("");
		}


		//----------------------------------------------------
		// ALL files in CONF directory: grouped by kind
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "All file(s) in the CONF Directory";
			String divId       = "conffiles";

			String GROUP_CENTRAL   = "DbxCentral";
			String GROUP_TEMPLATES = "Collector templates";
			String GROUP_CONF      = "Other .conf files";
			String GROUP_ACTIONS   = "User Defined Actions";
			String GROUP_CONTENT   = "User Defined Content";
			String GROUP_OLD       = "Old copies / not used";

			Map<String, String> groupDesc = new LinkedHashMap<>();
			groupDesc.put(GROUP_CENTRAL  , "DBX_CENTRAL.conf, SERVER_LIST, alarm mutes, ...");
			groupDesc.put(GROUP_TEMPLATES, "*.GENERIC.conf");
			groupDesc.put(GROUP_CONF     , "*.conf");
			groupDesc.put(GROUP_ACTIONS  , "*.ud.action.props");
			groupDesc.put(GROUP_CONTENT  , "*.ud.content.props");
			groupDesc.put(GROUP_OLD      , "dated copies, .deleteme, .bak, .old, _xxx, ...");

			Map<String, List<File>> groups = new LinkedHashMap<>();
			for (String g : groupDesc.keySet())
				groups.put(g, new ArrayList<>());

			int fileCount = 0;
			for (File f : getFilesInConfDir())
			{
				if (f.isDirectory())
					continue;
				fileCount++;

				String n  = f.getName();
				String lc = n.toLowerCase();
				String group;
				if (n.matches(".*[._-][0-9]{4}-[0-9]{2}-[0-9]{2}$")
						|| lc.endsWith(".deleteme") || lc.endsWith(".xxx") || lc.endsWith("_xxx") || lc.endsWith(".bak") || lc.endsWith(".old") || lc.endsWith(".orig")
						|| (n.startsWith("SERVER_LIST") && ! n.equals("SERVER_LIST")))
					group = GROUP_OLD;
				else if (n.endsWith(".GENERIC.conf"))
					group = GROUP_TEMPLATES;
				else if (n.contains(".ud.action."))
					group = GROUP_ACTIONS;
				else if (n.contains(".ud.content."))
					group = GROUP_CONTENT;
				else if (n.endsWith(".conf") && ! n.equals("DBX_CENTRAL.conf"))
					group = GROUP_CONF;
				else
					group = GROUP_CENTRAL;

				groups.get(group).add(f);
			}

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			out.println("<p class='mb-2'>Files in the <i>conf</i> directory <code>" + (new File(CONF_DIR)) + "</code>, grouped by kind. Click a file to view it. "
				+ "To filter out some content: type it in <b>Discard Text</b> and hit <i>Enter</i>.</p>");

			printBlockToolbar(out, "conffiles-list", "Filter groups...");
			out.println("<div id='conffiles-list' class='dbx-srv-list dbx-grid-conf'>");
			for (String group : groups.keySet())
			{
				List<File> files = groups.get(group);
				if (files.isEmpty())
					continue;

				long totalBytes = 0;
				long lastMod    = 0;
				for (File f : files)
				{
					totalBytes += f.length();
					lastMod     = Math.max(lastMod, f.lastModified());
				}
				String right = GROUP_OLD.equals(group) ? "<span class='badge text-bg-warning'><i class='fa fa-broom'></i> clean-up candidates</span>" : "";

				out.println("<details class='dbx-srv' id='conf-" + group.replaceAll("[^A-Za-z0-9_-]", "_") + "' data-srv='" + group.toLowerCase() + "'>");
				out.println("<summary><i class='fa fa-chevron-right chev'></i>"
					+ "<span class='srv-name'>" + group + "</span>"
					+ "<span class='meta'><b>" + files.size() + "</b> files</span>"
					+ "<span class='meta'>" + humanSize(totalBytes) + "</span>"
					+ "<span class='meta'>" + groupDesc.get(group) + " &middot; last changed <b>" + shortTs(lastMod) + "</b></span>"
					+ "<span class='right'>" + right + "</span>"
					+ "</summary>");
				out.println("<div class='body'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
				out.println("<thead><tr>"
                    + "<th title='Click to view the file (secrets are masked, except for an admin)'>File</th>"
                    + "<th class='text-end' title='File size'>Size</th>"
                    + "<th title='When the file was last changed'>Last Modified</th>"
                    + "<th title='View the file without the lines that match this text (regexp), hit Enter'>Discard Text</th>"
                    + "</tr></thead>");
				out.println("<tbody>");
				for (File f : files)
				{
					out.println("  <tr>");
					out.println("    <td><a href='/conf?name=" + f.getName() + "'>" + f.getName() + "</a></td>");
					out.println("    <td class='text-end'>" + humanSize(f.length()) + "</td>");
					out.println("    <td>" + (new Timestamp(f.lastModified())).toString().substring(0, 19) + "</td>");
					out.println("    <td><input type='text' class='form-control form-control-sm dbx-discard' placeholder='discard text (regexp), hit Enter' onkeydown='openConfFileWithDiscard(this, \"" + f.getName() + "\")'/></td>");
					out.println("  </tr>");
				}
				out.println("</tbody></table></div>");
				out.println("</details>");
			}
			out.println("</div>"); // end: conffiles-list
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, fileCount + " files", fileCount + "", "text-bg-secondary");

			out.println("<script>");
			out.println("function openConfFileWithDiscard(element, filename) {  ");
			out.println("    if (event.key === 'Enter') { ");
			out.println("        window.open('/conf?name='+filename+'&discard='+element.value, '_self')");
			out.println("    }");
			out.println("}                                                     ");
			out.println("</script>");
			out.println("");
		}


		//----------------------------------------------------
		// ALL files in REPORTS directory: one block per server, newest report first
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "All file(s) in the REPORTS Directory";
			String divId       = "reportfiles";

			// Group the report files per server: srv.YYYY-MM-DD_HHMM[.-NTR-|.-FYI-|.-WARN-].html
			Map<String, List<File>> groups = new HashMap<>();
			int reportCount = 0;
			for (String file : getFilesInReportsDir())
			{
				File f = new File(file);
				if (f.isDirectory())
					continue;
				if (f.getName().endsWith(DailySummaryReportDefault.LLM_DIGEST_FILE_SUFFIX)) // the AI digest of a report, not a report
					continue;
				reportCount++;

				String filename = f.getName();
				int firstDot = filename.indexOf('.');
				String srvName = firstDot > 0 ? filename.substring(0, firstDot) : "-unknown-";
				groups.computeIfAbsent(srvName, k -> new ArrayList<>()).add(f);
			}
			List<String> groupOrder = sortByServerOrder(groups.keySet(), serverOrder, "DbxCentral");

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			int removeAfterDays = Configuration.getCombinedConfiguration().getIntProperty(DailySummaryReportFactory.PROPKEY_removeReportsAfterDays, DailySummaryReportFactory.DEFAULT_removeReportsAfterDays);

			out.println("<p class='mb-1'>Daily Summary Reports in the <i>reports</i> directory <code>" + (new File(REPORTS_DIR)) + "</code>, one block per server, the newest first. "
				+ "A report file is created after midnight and reflects the <b>previous</b> day. "
				+ "Reports are removed after " + removeAfterDays + " days (property <code>" + DailySummaryReportFactory.PROPKEY_removeReportsAfterDays + " = ##</code>).</p>");
			out.println("<p class='mb-2 small text-body-secondary'>"
				+ "File name: <i>srv</i>.<i>YYYY-MM-DD</i>_<i>HHMM</i>[.-NTR-|.-FYI-|.-WARN-].html &nbsp; "
				+ "<span class='badge text-bg-success'>NTR</span> Nothing To Report &nbsp; "
				+ "<span class='badge text-bg-info'>FYI</span> For Your Information (only INFO/REPORT alarms, design findings...) &nbsp; "
				+ "<span class='badge text-bg-warning'>WARN</span> Warning (WARNING alarms, failed jobs...) &nbsp; "
				+ "<span class='badge text-bg-danger'>ERROR</span> no mark in the name: there is something to act on</p>");

			printBlockToolbar(out, "reportfiles-list", "Filter servers...");
			out.println("<div id='reportfiles-list' class='dbx-srv-list dbx-grid-rep'>");
			for (String srvName : groupOrder)
			{
				List<File> files = groups.get(srvName);
				files.sort(Comparator.comparing(File::getName).reversed()); // newest first

				StringBuilder rows = new StringBuilder();
				Map<String, Integer> statusCount = new LinkedHashMap<>();
				for (String st : new String[] {"ERROR", "WARN", "FYI", "NTR"})
					statusCount.put(st, 0);
				String latestStatus = null;
				String latestDate   = "";
				String firstDate    = "";
				long   totalBytes   = 0;

				for (File f : files)
				{
					String filename   = f.getName();
					String reportDate = "";
					String reportDow  = "";
					String status     = filename.indexOf(".-NTR-") >= 0 ? "NTR" : filename.indexOf(".-FYI-") >= 0 ? "FYI" : filename.indexOf(".-WARN-") >= 0 ? "WARN" : "ERROR";

					int firstDot = filename.indexOf('.');
					int lastDot  = filename.lastIndexOf('.');
					if (firstDot >= 0 && lastDot > firstDot)
					{
						reportDate = filename.substring(firstDot+1, lastDot);

						int sep = reportDate.indexOf('_');
						if (sep >= 0)
						{
							reportDate = reportDate.substring(0, sep);
							try
							{
								// Parse the YYYY-MM-DD and subtract 1 day (it's the *actual* day that the report reflects)
								SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
								reportDate = sdf.format(DateUtils.addDays(sdf.parse(reportDate), -1));
								reportDow  = getDayOfWeek(reportDate, "yyyy-MM-dd");
							}
							catch (ParseException ex)
							{
								_logger.info("Problems parsing Report Date '" + reportDate + "'.");
							}
						}
					}

					statusCount.put(status, statusCount.get(status) + 1);
					totalBytes += f.length();
					if (latestStatus == null)
					{
						latestStatus = status;
						latestDate   = reportDate;
					}
					firstDate = reportDate;

					String jsName = filename.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "&quot;");
					rows.append("  <tr>")
						.append("<td>").append(reportDate).append("</td>")
						.append("<td>").append(reportDow).append("</td>")
						.append("<td><span class='badge text-bg-").append(dsrStatusColor(status)).append("'>").append(status).append("</span></td>")
						.append("<td><a href='/report?op=view&name=").append(filename).append("'>").append(filename).append("</a></td>")
						.append("<td class='text-end'>").append(NumberUtils.toMb(f.length(), 1)).append("</td>")
						.append("<td class='text-center'><a class='text-danger' title='Remove this report' href='/report?op=remove&name=").append(filename).append("'")
						.append(" onclick=\"return confirm('Remove report ").append(jsName).append(" ?')\"><i class='fa fa-trash-can'></i></a></td>")
						.append("</tr>\n");
				}

				StringBuilder counts = new StringBuilder();
				for (Map.Entry<String, Integer> e : statusCount.entrySet())
				{
					if (e.getValue() == 0)
						continue;
					String c = dsrStatusColor(e.getKey());
					counts.append("<span class='badge rounded-pill bg-").append(c).append("-subtle text-").append(c).append("-emphasis border border-").append(c).append("-subtle'>")
						  .append(e.getValue()).append(" ").append(e.getKey()).append("</span> ");
				}

				out.println("<details class='dbx-srv' id='dsr-srv-" + srvName + "' data-srv='" + srvName.toLowerCase() + "'>");
				out.println("<summary><i class='fa fa-chevron-right chev'></i>"
					+ "<span class='srv-name'>" + srvName + "</span>"
					+ "<span class='meta'><b>" + files.size() + "</b> reports, " + firstDate + " .. " + latestDate + "</span>"
					+ "<span class='meta'>latest: <span class='badge text-bg-" + dsrStatusColor(latestStatus) + "'>" + latestStatus + "</span></span>"
					+ "<span class='counts'>" + counts + "</span>"
					+ "<span class='meta'>" + humanSize(totalBytes) + "</span>"
					+ "<span class='right'><a href='/report?op=viewLatest&name=" + srvName + "' onclick='event.stopPropagation()'><i class='fa fa-file-lines'></i> Open latest</a></span>"
					+ "</summary>");
				out.println("<div class='body'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
				out.println("<thead><tr>"
                    + "<th title='The day the report is about (the file is created after midnight, the next day)'>Report For Date</th>"
                    + "<th title='Day of week for the report date'>Day</th>"
                    + "<th title='NTR = Nothing To Report, FYI = For Your Information, WARN = Warning, ERROR = something to act on'>Status</th>"
                    + "<th title='Click to view the report'>File</th>"
                    + "<th class='text-end' title='Report file size'>Size MB</th>"
                    + "<th class='text-center' title='Remove the report file (asks first)'>Remove</th>"
                    + "</tr></thead>");
				out.println("<tbody>");
				out.print(rows);
				out.println("</tbody></table></div>");
				out.println("</details>");
			}
			out.println("</div>"); // end: reportfiles-list
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, reportCount + " reports, " + groups.size() + " servers", reportCount + "", "text-bg-secondary");

			out.println("");
		}


		//----------------------------------------------------
		// DBX Central Databases
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "Dbx Central database";
			String divId       = "central";

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			out.println("<p>H2 Databases used by Dbx Central</p>");

			File dataDir = new File(DbxTuneCentral.getAppDataDir());
			File dataDirRes = null;
			try { dataDirRes = dataDir.toPath().toRealPath().toFile(); } catch(IOException ex) { _logger.warn("Problems resolving File->Path->File");}

//			double freeGb   = dataDir.getFreeSpace()   / 1024.0 / 1024.0 / 1024.0;
			double freeGb   = dataDir.getUsableSpace() / 1024.0 / 1024.0 / 1024.0;
//			double usableGb = dataDir.getUsableSpace() / 1024.0 / 1024.0 / 1024.0;
			double totalGb  = dataDir.getTotalSpace()  / 1024.0 / 1024.0 / 1024.0;
			double pctUsed  = 100.0 - (freeGb / totalGb * 100.0);
			
			out.println("<p>");
			out.println("File system usage at '" + dataDir + "', resolved to '" + dataDirRes + "'.<br>");
			out.println(String.format("Free = %.1f GB, Total = %.1f GB, Percent Used = %.1f %%<br>", freeGb, totalGb, pctUsed));
			out.println("</p>");
			
			H2StorageInfo h2StorageInfo = CentralH2Defrag.getH2StorageInfo();
			
			out.println("<div class='dbx-table-wrap'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
			out.println("<thead>");
			out.println("  <tr>");
			out.println("    <th title='H2 database file used by Dbx Central'>File</th>");
			out.println("    <th title='Current file size in GB'>Size GB</th>");
			out.println("    <th title='Current file size in MB'>Size MB</th>");
			out.println("    <th title='H2 storage information (from the nightly defrag)'>Saved Info</th>");
			out.println("    <th title='JDBC URL to connect to this database'>JDBC Url</th>");
			out.println("    <th title='Open the H2 web query tool for this database'>WEB Url</th>");
			out.println("  </tr>");
			out.println("</thead>");
			out.println("<tbody>");
			
			for (String file : getFilesH2Dbs(H2DbFileType.DBX_CENTRAL))
			{
				File f = new File(file);

				String dbName = f.getName().split("\\.")[0];
				
				String srvName = dbName;
				if (dbName.matches(".*_[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]"))
				{
					srvName = dbName.substring(0, dbName.length()-"_yyyy-MM-dd".length());
				}
				String collectorHostname = hostname;
				DbxCentralSessions session = centralSessionMap.get(srvName);
				if (session != null)
					collectorHostname = session.getCollectorHostname();
				if (StringUtil.hasValue(h2Hostname))
					collectorHostname = h2Hostname;

				String jdbcUrl  = "jdbc:h2:tcp://" + collectorHostname + "/" + dbName + ";IFEXISTS=TRUE;DB_CLOSE_ON_EXIT=FALSE";
				String webUrl   = "http://" + collectorHostname + ":8082" + "/login.jsp?url=" + jdbcUrl + "&driver=org.h2.Driver&user=sa";
				
				String sizeInGB = String.format("%.1f GB", f.length() / 1024.0 / 1024.0 / 1024.0);
				String sizeInMB = String.format("%.1f MB", f.length() / 1024.0 / 1024.0);
				
				out.println("  <tr>");
				out.println("    <td>" + dbName    + "</td>");
				out.println("    <td>" + sizeInGB  + "</td>");
				out.println("    <td>" + sizeInMB  + "</td>");
				out.println("    <td>" + h2StorageInfo  + "</td>");
				out.println("    <td><code>" + jdbcUrl + "</code></td>");
//				out.println("    <td><code>" + webUrl + "</code></td>");
				out.println("    <td><div title='Open a web query tool'><a href='" + webUrl + "'><code>" + webUrl + "</code></a></div></td>");
				out.println("  </tr>");
			}
			out.println("</tbody>");
			out.println("</table></div>");
			
			// Print detailes about how many MB we are consumimg per minute/hour
			if (h2StorageInfo != null)
			{
			}
			

			String fn = "";
			String urlDiscardStr = "&discard=Persisting Counters using|Sent subscription data for server";
			
			out.println("<p>");
			out.println("<br>");
			out.println("Quick links to Some Dbx Central log files.");
			out.println("<ul>");
			fn = "DBX_CENTRAL.console";                   out.println("  <li><a href='/log?name=" + fn + "'>plain</a> | <a href='/log?name=" + fn+urlDiscardStr + "'>discard</a> | <a href='/log?name=" + fn + "&tail=5000'>tail</a> | <a href='/log?name=" + fn+urlDiscardStr + "&tail=5000'>tail+discard</a> &#8680; <a href='/log?name=" + fn + "'>" + fn + "</a> </li>");
			fn = "DBX_CENTRAL.log";                       out.println("  <li><a href='/log?name=" + fn + "'>plain</a> | <a href='/log?name=" + fn+urlDiscardStr + "'>discard</a> | <a href='/log?name=" + fn + "&tail=5000'>tail</a> | <a href='/log?name=" + fn+urlDiscardStr + "&tail=5000'>tail+discard</a> &#8680; <a href='/log?name=" + fn + "'>" + fn + "</a> </li>");
			fn = "DBX_CENTRAL_H2WriterStatCronTask.log";  out.println("  <li><a href='/log?name=" + fn + "'>plain</a> | <a href='/log?name=" + fn+urlDiscardStr + "'>discard</a> | <a href='/log?name=" + fn + "&tail=5000'>tail</a> | <a href='/log?name=" + fn+urlDiscardStr + "&tail=5000'>tail+discard</a> &#8680; <a href='/log?name=" + fn + "'>" + fn + "</a> </li>");
			fn = "DBX_CENTRAL_CentralH2Defrag.log";       out.println("  <li><a href='/log?name=" + fn + "'>plain</a> | <a href='/log?name=" + fn+urlDiscardStr + "'>discard</a> | <a href='/log?name=" + fn + "&tail=5000'>tail</a> | <a href='/log?name=" + fn+urlDiscardStr + "&tail=5000'>tail+discard</a> &#8680; <a href='/log?name=" + fn + "'>" + fn + "</a> </li>");
			fn = "DBX_CENTRAL_DataDirectoryCleaner.log";  out.println("  <li><a href='/log?name=" + fn + "'>plain</a> | <a href='/log?name=" + fn+urlDiscardStr + "'>discard</a> | <a href='/log?name=" + fn + "&tail=5000'>tail</a> | <a href='/log?name=" + fn+urlDiscardStr + "&tail=5000'>tail+discard</a> &#8680; <a href='/log?name=" + fn + "'>" + fn + "</a> </li>");
			fn = "DBX_CENTRAL_CentralPcsJdbcCleaner.log"; out.println("  <li><a href='/log?name=" + fn + "'>plain</a> | <a href='/log?name=" + fn+urlDiscardStr + "'>discard</a> | <a href='/log?name=" + fn + "&tail=5000'>tail</a> | <a href='/log?name=" + fn+urlDiscardStr + "&tail=5000'>tail+discard</a> &#8680; <a href='/log?name=" + fn + "'>" + fn + "</a> </li>");
//			out.println("  <li><a href='/log?name=DBX_CENTRAL.console'>                   DBX_CENTRAL.console                   </a></li>");
//			out.println("  <li><a href='/log?name=DBX_CENTRAL.log'>                       DBX_CENTRAL.log                       </a></li>");
//			out.println("  <li><a href='/log?name=DBX_CENTRAL_CentralH2Defrag.log'>       DBX_CENTRAL_CentralH2Defrag.log       </a></li>");
//			out.println("  <li><a href='/log?name=DBX_CENTRAL_DataDirectoryCleaner.log'>  DBX_CENTRAL_DataDirectoryCleaner.log  </a></li>");
//			out.println("  <li><a href='/log?name=DBX_CENTRAL_CentralPcsJdbcCleaner.log'> DBX_CENTRAL_CentralPcsJdbcCleaner.log </a></li>");
			out.println("</ul>");
			out.println("</p>");

			fn = "DBX_CENTRAL_H2WriterStatCronTask.log";
			long numOfDays = 30;
//			String startDate = (new Timestamp(System.currentTimeMillis() - (1000*3600*24*numOfDays) )).toString().substring(0, "2019-01-01 HH:mm:ss".length());
//			String endDate   = (new Timestamp(System.currentTimeMillis())).toString().substring(0, "2019-01-01 HH:mm:ss".length());
			String startDate = TimeUtils.toStringIso8601( new Timestamp( System.currentTimeMillis() - (1000*3600*24*numOfDays) ) ).substring(0, "2019-01-01T".length()) + "00:00"; // Copy first part "YYYY-MM-DDT" then add "00:00" start of day
			String endDate   = TimeUtils.toStringIso8601( new Timestamp( System.currentTimeMillis()                            ) ).substring(0, "2019-01-01T".length()) + "23:59"; // Copy first part "YYYY-MM-DDT" then add "23:59" end of day
			out.println("<a href='/h2ws?filename=" + fn + "&startDate=" + startDate + "&endDate=" + endDate + "'>Show a Chart of H2 Read/Write Statistics for last " + numOfDays + " day</a><br>");
//			out.println("<p><br></p>");

			out.println("<br>");
			out.println("<a href='graph.html?subscribe=false&startTime=4h&sessionName=DbxcLocalMetrics&graphList=default' target='_blank'>Show Local DbxCentral (OS) Metrics <b>pre selected</b>, for last 4 hours, in new tab.</a><br>");
			out.println("<a href='graph.html?subscribe=false&startTime=4h&sessionName=DbxcLocalMetrics&graphList=all'     target='_blank'>Show Local DbxCentral (OS) Metrics <b>all graphs</b>, for last 4 hours, in new tab.</a><br>");
			out.println("<br>");
			
			
			// Print some content of the Central Database
			if (CentralPersistReader.hasInstance())
			{
				CentralPersistReader reader = CentralPersistReader.getInstance();
				DbxConnection conn = null;
				String sql = null;
				try
				{
					conn = reader.getConnection();

//					String lq = conn.getLeftQuote();  // Note no replacement is needed, since we get it from the connection
//					String rq = conn.getRightQuote(); // Note no replacement is needed, since we get it from the connection
//
//					sql = ""
//					    + "select \n"
//					    + "	   " + lq + "ServerName"    + rq + ", \n"
//					    + "	   " + lq + "OnHostname"    + rq + ", \n"
//					    + "	   " + lq + "ProductString" + rq + ", \n"
//					    + "	   min(" + lq + "SessionStartTime" + rq + ") as " + lq + "FirstSample" + rq + ", \n"
//					    + "	   max(" + lq + "LastSampleTime"   + rq + ") as " + lq + "LastSample"  + rq + ", \n"
////					    + "	   sum(" + lq + "NumOfSamples"     + rq + ") as " + lq + "NumOfSamples" + rq + ", \n" // Note this might be off/faulty after a: Data Retention Cleanup
//					    + "	   datediff(day, max(" + lq + "LastSampleTime"   + rq + "), CURRENT_TIMESTAMP)   as " + lq + "LastSampleAgeInDays" + rq + ", \n"
//					    + "	   datediff(day, min(" + lq + "SessionStartTime" + rq + "), max(" + lq + "LastSampleTime" + rq + ")) as " + lq + "NumOfDaysSampled" + rq + " \n"
//					    + "from " + lq + "DbxCentralSessions" + rq + " \n"
//					    + "group by " + lq + "ServerName" + rq + ", " + lq + "OnHostname" + rq + ", " + lq + "ProductString" + rq + " \n"
//					    + "order by 1 \n"
//					    + "";
					
					sql = ""
					    + "select \n"
					    + "    [ServerName], \n"
					    + "    [OnHostname], \n"
					    + "    [ProductString], \n"
					    + "    min([SessionStartTime]) as [FirstSample], \n"
					    + "    max([LastSampleTime])   as [LastSample], \n"
//					    + "    sum([NumOfSamples])     as [NumOfSamples], \n" // Note this might be off/faulty after a: Data Retention Cleanup
					    + "    datediff(day, max([LastSampleTime]),   CURRENT_TIMESTAMP    ) as [LastSampleAgeInDays], \n"
					    + "    datediff(day, min([SessionStartTime]), max([LastSampleTime])) as [NumOfDaysSampled] \n"
					    + "from [DbxCentralSessions] \n"
					    + "group by [ServerName], [OnHostname], [ProductString] \n"
					    + "order by 1 \n"
					    + "";

					// change '[' and ']' into DBMS specific Quoted Identifier Chars
					sql = conn.quotifySqlString(sql);
					
					try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
					{
						out.println("<p>");
						out.println("What <i>sessions</i> are stored in the Dbx Central database");
						out.println("</p>");
						
						out.println("<div class='dbx-table-wrap'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
						out.println("<thead>");
						out.println("  <tr>");
						out.println("    <th title='Server that has data in the Dbx Central database'>Server Name</th>");
						out.println("    <th title='Host the server runs on'>On Host</th>");
						out.println("    <th title='Type of DbxTune Collector'>Collector Type</th>");
						out.println("    <th title='First sample stored for this server'>First Sample</th>");
						out.println("    <th title='Last sample stored for this server'>Last Sample</th>");
//						out.println("    <th>Number Of Samples</th>");
						out.println("    <th title='Days since the last sample (red: not today)'>Last Sample Age In Days</th>");
						out.println("    <th title='Days between the first and the last sample'>Num Of Days Sampled</th>");
						out.println("  </tr>");
						out.println("</thead>");
						out.println("<tbody>");

						while (rs.next())
						{
							String luTdAttr = "";
							int lastSampleAgeInDays = rs.getInt("LastSampleAgeInDays");

							if ( lastSampleAgeInDays > 0 )
								luTdAttr = "class='table-danger'";
							
							int c=1;
							out.println("  <tr>");
							out.println("    <td>"              + rs.getString(c++) + "</td>");
							out.println("    <td>"              + rs.getString(c++) + "</td>");
							out.println("    <td>"              + rs.getString(c++) + "</td>");
							out.println("    <td>"              + rs.getString(c++) + "</td>");
							out.println("    <td>"              + rs.getString(c++) + "</td>");
//							out.println("    <td>"              + rs.getString(c++) + "</td>");
							out.println("    <td " + luTdAttr + ">" + rs.getString(c++) + "</td>");
							out.println("    <td>"              + rs.getString(c++) + "</td>");
							out.println("  </tr>");
						}

						out.println("</tbody>");
						out.println("</table></div>");
					}
				}
				catch(SQLException ex)
				{
					out.println("Problems getting session Content from Dbx Central<br>");
					out.println("SQL Issued<br>");
					out.println("<pre>" + sql + "</pre>");
					out.println("SQL Exception<br>");
					out.println("<pre>" + ex + "</pre>");
					out.println("Stacktrace<br>");
					out.println("<pre>" + StringUtil.stackTraceToString(ex) + "</pre>");
					
				}
				finally 
				{
					if (reader  != null && conn != null)
						reader.releaseConnection(conn);
				}
				
			}
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, null, null, null);
		}

		
		//----------------------------------------------------
		// OFFLINE Databases: one block per server, newest recording first
		//----------------------------------------------------
		String dsrCurrentJdbcUrl = "";
		if (true)
		{
			String sectionName = "Available offline databases";
			String divId       = "offline";

			// Group the recordings per server
			Map<String, List<File>> groups = new HashMap<>();
			int recordingCount = 0;
			for (String file : getFilesH2Dbs(H2DbFileType.OFFLINE_AND_ACTIVE))
			{
				File f = new File(file);
				String dbName  = f.getName().split("\\.")[0];
				String srvName = dbName;
				if (dbName.matches(".*_[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]"))
					srvName = dbName.substring(0, dbName.length()-"_yyyy-MM-dd".length());
				groups.computeIfAbsent(srvName, k -> new ArrayList<>()).add(f);
				recordingCount++;
			}
			List<String> groupOrder = sortByServerOrder(groups.keySet(), serverOrder, null);

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			boolean isDownloadRecordingEnabled = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_enableDownloadRecordings, DEFAULT_enableDownloadRecordings);

			out.println("<p class='mb-1'>Historical database recordings, one block per server, the newest first. "
				+ "Click <b>DSR</b> to create a Daily Summary Report, the <b>Url</b> to open it in the desktop DbxTune. "
				+ "Today's recording (probably the active one) is marked green.</p>");

			if (isDownloadRecordingEnabled)
				out.println("<p class='mb-1 small'>To download a recording, click the <b>File</b>. To disable download set property: <code>" + PROPKEY_enableDownloadRecordings + " = false</code></p>");
			else
				out.println("<p class='mb-1 small'>Download Recordings is <b>not</b> enabled. This can be enabled with property: <code>" + PROPKEY_enableDownloadRecordings + " = true</code></p>");

			out.println("<details class='small mb-1'>");
			out.println("<summary>Column description</summary>");
			out.println("  <ul>");
			out.println("    <li><b>File             </b> - Name of the database file</li>");
			out.println("    <li><b>Day              </b> - What day of the week is this recording for (just extract the YYYY-MM-DD and try to convert it into a day of week)</li>");
			out.println("    <li><b>Saved Max GB     </b> - Maximum size of the File before it was <i>compressed</i> using <code>shutdown defrag</code>, which is done with with <i>PCS H2 <b>rollover</b></i>. The value is updated by DataDirectoryCleaner.check(), when it's executed by the scheduler (default; at 23:54). This value is also the one used when calulating how much space we need for H2 databases in the next 24 hours. If the value is negative, no <i>max</i> value has yet been found/saved.</li>");
			out.println("    <li><b>File Size GB     </b> - Current File size in GB</li>");
			out.println("    <li><b>Shrink GB        </b> - Difference in SavedGB-CurrentGB, which is how much space is saved by doing 'shutdown defrag' when closing the db on 'rollover'.</li>");
			out.println("    <li><b>DSR              </b> - Click here to create a <b>Daily Summary Report</b> from this recording. Note: You can choose detailes like begin and end time for the Reporting Period.</li>");
			out.println("    <li><b>Url              </b> - Click here to view the <b>detailed</b> recording. Note: You must have the Native DbxTune application started on your PC/Client machine. Default H2 Port: 9092</li>");
			out.println("  </ul>");
			out.println("</details>");

			File dataDir = new File(DbxTuneCentral.getAppDataDir());
			File dataDirRes = null;
			try { dataDirRes = dataDir.toPath().toRealPath().toFile(); } catch(IOException ex) { _logger.warn("Problems resolving File->Path->File");}

			double freeGb   = dataDir.getUsableSpace() / 1024.0 / 1024.0 / 1024.0;
			double totalGb  = dataDir.getTotalSpace()  / 1024.0 / 1024.0 / 1024.0;
			double pctUsed  = 100.0 - (freeGb / totalGb * 100.0);

			long       sumH2RecordingsUsageMb = DataDirectoryCleaner.getH2RecodingFileSizeMb();
			BigDecimal sumH2RecordingsUsageGb = new BigDecimal( sumH2RecordingsUsageMb /1024.0 ).setScale(1, RoundingMode.HALF_EVEN);

			out.println("<p class='mb-2 small text-body-secondary'>");
			out.println("File system usage at <code>" + dataDir + "</code>, resolved to <code>" + dataDirRes + "</code>: ");
			out.println(String.format("Free = %.1f GB, Total = %.1f GB, Percent Used = %.1f %%. ", freeGb, totalGb, pctUsed));
			out.println("H2 Database Recordings: " + sumH2RecordingsUsageMb + " MB (" + sumH2RecordingsUsageGb + " GB).");
			out.println("</p>");

			// Get the same "saved file size info" as DataDirectoryCleaner
			String fileName = dataDirRes.getAbsolutePath() + File.separatorChar + Configuration.getCombinedConfiguration().getProperty(DataDirectoryCleaner.PROPKEY_savedFileInfo_filename, DataDirectoryCleaner.DEFAULT_savedFileInfo_filename);
			Configuration savedFileInfo = new Configuration(fileName);
			_logger.info("Loaded file '" + savedFileInfo.getFilename() + "' to store File Size Information, with " + savedFileInfo.size() + " entries.");

			printBlockToolbar(out, "offline-list", "Filter servers...");
			out.println("<div id='offline-list' class='dbx-srv-list dbx-grid-off'>");
			for (String srvName : groupOrder)
			{
				List<File> files = groups.get(srvName);
				files.sort(Comparator.comparing(File::getName).reversed()); // newest first

				String collectorHostname = hostname;
				String dbxTuneName       = "AseTune";
				DbxCentralSessions session = centralSessionMap.get(srvName);
				if (session != null)
				{
					collectorHostname = session.getCollectorHostname();
					dbxTuneName       = session.getProductString();
				}
				// The file is on this machine, and is served by the H2 server in DbxCentral
				if (StringUtil.hasValue(h2Hostname))
					collectorHostname = h2Hostname;

				StringBuilder rows = new StringBuilder();
				long    totalBytes   = 0;
				String  firstDay     = "";
				String  lastDay      = "";
				String  latestDsrUrl = null;
				boolean hasToday     = false;

				for (File f : files)
				{
					String dbName = f.getName().split("\\.")[0];

					String sa[] = dbName.split("_");
					String day       = sa[ sa.length - 1 ];
					String dayOfWeek = getDayOfWeek(day, "yyyy-MM-dd");

					String sizeInGB = String.format("%.1f", f.length() / 1024.0 / 1024.0 / 1024.0);

					long savedSizeInGbLong = savedFileInfo.getLongProperty(f.getName(), -1);
					String savedSizeInGB = String.format("%.1f", savedSizeInGbLong / 1024.0 / 1024.0 / 1024.0);
					String diffSizeInGB  = String.format("%.1f", (savedSizeInGbLong - f.length()) / 1024.0 / 1024.0 / 1024.0);
					if (savedSizeInGbLong < 0)
					{
						savedSizeInGB = "n/a"; // Not found in 'savedFileInfo'
						diffSizeInGB  = "n/a"; // Not found in 'savedFileInfo'
					}
					if (f.length() == savedSizeInGbLong)
						diffSizeInGB  = "none"; // not compressed at all... probably failed in compression or simply not savedFileInfo was ...

					String url        = "jdbc:h2:tcp://" + collectorHostname + "/" + dbName + ";IFEXISTS=TRUE;DB_CLOSE_ON_EXIT=FALSE";
					String dbxTuneUrl = dbxTuneGuiUrl.replace(":PORT/", ":" + DbxTune.getGuiWebPort(dbxTuneName) + "/") + url;

					String downloadH2File = "<a href='/download-recording?name=" + f.getName() + "'><i class='fa fa-download small'></i> " + dbName + "</a>";

					// If we are now allowed to download files, then just show the database / date name
					if ( ! isDownloadRecordingEnabled )
						downloadH2File = dbName;

					// The DSR is created by DbxCentral itself, so this is NOT the URL that the clients use (the file is on this machine, and is served by the H2 server in DbxCentral)
					String dsrJdbcUrl = "jdbc:h2:tcp://localhost/" + dbName + ";IFEXISTS=TRUE";

					String trClass = "";
					if (isTodayH2DbTimestamp(f.getName()))
					{
						hasToday       = true;
						downloadH2File = dbName + " <span class='badge text-bg-success'>recording</span>"; // Just the name, since "current recording" can NOT be download.
						trClass        = " class='table-success'";

						// Point the URL to the ACTIVE recording (which is on non-default port)
						if (session != null)
						{
							if (session.getCollectorCurrentUrl() != null)
							{
								url = session.getCollectorCurrentUrl();
								dsrJdbcUrl = url;
							}
							if (session.getCollectorIsLocal())
								url = replaceH2UrlHostname(url, h2Hostname);
							dbxTuneUrl = dbxTuneGuiUrl.replace(":PORT/", ":" + DbxTune.getGuiWebPort(dbxTuneName) + "/") + url;
						}
					}

					// Save this for later (the newest recording, for: /overview?op=dsr-current-srv&srv=name)
					if (reqOperation.equalsIgnoreCase("dsr-current-srv") && reqSrvName.equalsIgnoreCase(srvName) && dsrCurrentJdbcUrl.isEmpty())
						dsrCurrentJdbcUrl = dsrJdbcUrl;

					if (latestDsrUrl == null)
					{
						latestDsrUrl = dsrJdbcUrl;
						lastDay      = day;
					}
					firstDay    = day;
					totalBytes += f.length();

					String dsrUrl = "'javascript:void(0);' onclick='return dbxOpenDsrDialog(\"" + dsrJdbcUrl + "\");'";

					rows.append("  <tr").append(trClass).append(">")
						.append("<td>").append(downloadH2File).append("</td>")
						.append("<td>").append(dayOfWeek).append("</td>")
						.append("<td class='text-end'>").append(savedSizeInGB).append("</td>")
						.append("<td class='text-end'>").append(sizeInGB).append("</td>")
						.append("<td class='text-end'>").append(diffSizeInGB).append("</td>")
						.append("<td><a href=").append(dsrUrl).append("><i class='fa fa-chart-column'></i> DSR</a></td>")
						.append("<td><div title='").append(linkToolTip).append("'><a href='").append(dbxTuneUrl).append("'><code>").append(url).append("</code></a></div></td>")
						.append("</tr>\n");
				}

				String topSqlLink = "<a href='/top-sql.html?srv=" + srvName + "&hours=4' target='_blank' onclick='event.stopPropagation();'><i class='fa fa-fire'></i> Top SQL</a>";
				String dsrLink = "<a href='javascript:void(0);' onclick='event.stopPropagation(); return dbxOpenDsrDialog(\"" + latestDsrUrl + "\");'><i class='fa fa-chart-column'></i> "
					+ (hasToday ? "DSR on today's recording" : "DSR on the latest recording") + "</a>";

				out.println("<details class='dbx-srv' id='offline-srv-" + srvName + "' data-srv='" + srvName.toLowerCase() + "'>");
				out.println("<summary><i class='fa fa-chevron-right chev'></i>"
					+ "<span class='srv-name'>" + srvName + "</span>"
					+ "<span class='meta'><b>" + files.size() + "</b> recordings, " + firstDay + " .. " + lastDay + "</span>"
					+ "<span class='meta'><b>" + String.format("%.1f", totalBytes / 1024.0 / 1024.0 / 1024.0) + "</b> GB</span>"
					+ "<span>" + (hasToday ? "<span class='badge text-bg-success'><i class='fa fa-circle-dot'></i> recording today</span>" : "") + "</span>"
					+ "<span class='right'>" + topSqlLink + " &nbsp;&middot;&nbsp; " + dsrLink + "</span>"
					+ "</summary>");
				out.println("<div class='body'><table class='table table-sm table-striped table-hover align-middle dbx-table'>");
				out.println("<thead><tr>"
                    + "<th title='Name of the database file" + (isDownloadRecordingEnabled ? ", click to download it" : "") + "'>File" + (isDownloadRecordingEnabled ? " (click to download)" : "") + "</th>"
                    + "<th title='Day of week of the recording'>Day</th>"
                    + "<th class='text-end' title='Max size of the file before it was compressed (shutdown defrag at the H2 rollover). Saved by DataDirectoryCleaner (default 23:54). n/a = not saved yet'>Saved Max GB</th>"
                    + "<th class='text-end' title='Current file size in GB'>File Size GB</th>"
                    + "<th class='text-end' title='Saved Max GB - File Size GB: space saved by the shutdown defrag'>Shrink GB</th>"
                    + "<th title='Create a Daily Summary Report from this recording (you can choose begin and end time)'>DSR</th>"
                    + "<th title='Click to view the detailed recording in the native DbxTune application (it must be started on your PC). Default H2 port: 9092'>Url (desktop DbxTune)</th>"
                    + "</tr></thead>");
				out.println("<tbody>");
				out.print(rows);
				out.println("</tbody></table></div>");
				out.println("</details>");
			}
			out.println("</div>"); // end: offline-list
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, recordingCount + " recordings, " + groups.size() + " servers", recordingCount + "", "text-bg-secondary");

		} // end: OFFLINE Databases


		//----------------------------------------------------
		// ACTIVE Recordings (file content): one block per collector, secrets masked (unless an admin)
		//----------------------------------------------------
		if (true)
		{
			String sectionName = "Active Recordings, full meta-data file content";
			String divId       = "active_filecontent";

			// Same rule as /conf (DbxTuneConfServlet): only a logged in admin sees the real secrets
			boolean showSecretsToAdmin = Configuration.getCombinedConfiguration().getBooleanProperty(DbxTuneConfServlet.PROPKEY_showSecretsToAdmin, DbxTuneConfServlet.DEFAULT_showSecretsToAdmin);
			boolean isAdmin            = req.isUserInRole(DbxCentralRealm.ROLE_ADMIN) || "admin".equals(req.getRemoteUser());
			boolean showSecrets        = isAdmin && showSecretsToAdmin;

			Map<String, String> infoFileBySrv = new HashMap<>();
			for (String file : getInfoFilesDbxTune())
				infoFileBySrv.put(new File(file).getName().split("\\.")[0], file);
			List<String> srvOrder = sortByServerOrder(infoFileBySrv.keySet(), serverOrder, null);

			printSectionBegin(out, divId, sectionName);

			//-------------------------------
			// BEGIN - CONTENT
			//-------------------------------
			out.println("<p class='mb-1'>When a DbxTune collector starts it writes an <i>information</i> file with various content, this file is deleted when the collector stops. So this is also <i>proof</i> that the collector <i>lives</i>. "
				+ "This section lists the content of those files.</p>");
			if (showSecrets)
				out.println("<div class='alert alert-warning py-1 px-2 small d-inline-block'><b>Secrets are shown</b> because you are logged in as admin. Other users see tokens and passwords masked. "
					+ "To mask them for admins too, set <code>" + DbxTuneConfServlet.PROPKEY_showSecretsToAdmin + " = false</code> in DBX_CENTRAL.conf.</div>");
			else
				out.println("<div class='alert alert-info py-1 px-2 small d-inline-block'><b>Secrets are masked.</b> Tokens and passwords are shown as <code>" + DbxTuneConfServlet.SECRET_MASK + "</code> (an admin can see them, the same as for <code>/conf</code>).</div>");

			printBlockToolbar(out, "active_filecontent-list", "Filter servers...");
			out.println("<div id='active_filecontent-list' class='dbx-srv-list dbx-grid-meta'>");
			for (String srvName : srvOrder)
			{
				String file = infoFileBySrv.get(srvName);
				File   f    = new File(file);

				Configuration conf = srvInfoMap.get(srvName);
				if (conf == null)
					conf = new Configuration(file);

				String appName     = conf.getProperty("dbxtune.app.name"    , "-unknown-"); // propdoc:ignore: collector info file
				String startTime   = conf.getProperty("dbxtune.startTime"   , ""); // propdoc:ignore: collector info file
				String pid         = conf.getProperty("dbxtune.pid"         , ""); // propdoc:ignore: collector info file
				String refreshRate = conf.getProperty("dbxtune.refresh.rate", ""); // propdoc:ignore: collector info file

				String started = "";
				if (startTime.length() >= 19)
				{
					started = "started <b>" + startTime.substring(0, 16) + "</b>";
					try
					{
						long upMin = (System.currentTimeMillis() - new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(startTime.substring(0, 19)).getTime()) / 1000 / 60;
						started += " (up " + (upMin >= 1440 ? (upMin / 1440) + "d " : "") + ((upMin % 1440) / 60) + "h " + (upMin % 60) + "m)";
					}
					catch (ParseException ignore) {}
				}

				String fileContent = FileUtils.readFile(f, null);
				StringBuilder content = new StringBuilder();
				if (fileContent != null)
				{
					// remove some backslashes '\' for readability (and so the secret patterns below can see 'access_token=...')
					fileContent = fileContent.replace("\\\\", "\\");
					fileContent = fileContent.replace("\\:", ":");
					fileContent = fileContent.replace("\\=", "=");

					for (String line : fileContent.split("\\r?\\n", -1))
					{
						if ( ! showSecrets )
						{
							line = DbxTuneConfServlet.maskSecrets(line);
							line = AUTH_HEADER_VALUE.matcher(line).replaceAll("$1$2" + DbxTuneConfServlet.SECRET_MASK);
						}
						content.append(StringEscapeUtils.escapeHtml4(line)).append("\n");
					}
				}

				out.println("<details class='dbx-srv' id='meta-srv-" + srvName + "' data-srv='" + srvName.toLowerCase() + "'>");
				out.println("<summary><i class='fa fa-chevron-right chev'></i>"
					+ "<span class='srv-name'>" + srvName + "</span>"
					+ "<span><span class='badge text-bg-secondary'>" + appName + "</span></span>"
					+ "<span class='meta'>" + started + "</span>"
					+ "<span class='meta'>" + (StringUtil.hasValue(pid) ? "pid <b>" + pid + "</b>" : "") + "</span>"
					+ "<span class='meta'>" + (StringUtil.hasValue(refreshRate) ? "refresh <b>" + refreshRate + "s</b>" : "") + "</span>"
					+ "</summary>");
				out.println("<div class='body'>");
				out.println("<div class='small text-body-secondary mb-1'>Content of file: <code>" + file + "</code></div>");
				out.println("<pre><code class='language-properties line-numbers'>" + content + "</code></pre>");
				out.println("</div>");
				out.println("</details>");
			}
			out.println("</div>"); // end: active_filecontent-list
			//-------------------------------
			// END - CONTENT
			//-------------------------------
			printSectionEnd(out, srvOrder.size() + " collectors", srvOrder.size() + "", "text-bg-secondary");

		} // end: ACTIVE Recordings (file content)


		out.println("</main>");
		out.println("</div>"); // end: dbx-side-layout
		out.println("</div>"); // end: container-fluid

		// Write Daily Summary HTML & JavaScript
		out.println(getHtmlForDailySummaryReportDialog());
		
		// Write some JavaScript code
		out.println(HtmlStatic.getJavaScriptAtEnd(true));

		// Section menu, folding, deep links, remembered open blocks
		out.println("<script src='/scripts/dbxtune/js/dbxOverview.js'></script>");

		// Actions for specific operations
		if (reqOperation.equalsIgnoreCase("dsr-current-srv") && StringUtil.hasValue(reqSrvName))
		{
			out.println("");
			out.println("<script>");
//			out.println("document.addEventListener('load', function()");   // or possibly use: document.addEventListener('DOMContentLoaded', function() {});
			out.println("document.addEventListener('DOMContentLoaded', function()");   // or possibly use: document.addEventListener('DOMContentLoaded', function() {});
			out.println("{");
			out.println("    console.log('on-load[DOMContentLoaded] ::: reqSrvName=|" + reqSrvName + "|'); ");
			out.println("");
			out.println("    var element = document.getElementById('offline-srv-" + reqSrvName + "'); ");
			out.println("    if (element === null) ");
			out.println("        element = document.getElementById('offline'); ");
			out.println("    if (element.tagName === 'DETAILS') element.open = true; ");
			out.println("    element.scrollIntoView(); ");
			out.println("");
			out.println("    dbxOpenDsrDialog('" + dsrCurrentJdbcUrl + "');");
			out.println("});");			
			out.println("</script>");
			out.println("");
		}

		out.println("</body>");
		out.println("</html>");
		out.flush();
		out.close();

	} // end: doGet

	
	private static String getHtmlForDailySummaryReportDialog()
	{
//		return "FIXME";

		StringBuilder sb = new StringBuilder(1024);
		
		sb.append("	<!-- Modal: DSR Daily Summary Report dialog -->																					\n");
		sb.append("	<div class='modal fade' id='dbx-dsr-dialog' tabindex='-1' role='dialog' aria-labelledby='dbx-dsr-dialog' aria-hidden='true'>	\n");
		sb.append("		<div class='modal-dialog modal-dialog-centered modal-lg' role='document'>													\n");
		sb.append("		<div class='modal-content'>																									\n");
		sb.append("			<div class='modal-header'>																								\n");
		sb.append("			<h5 class='modal-title' id='dbx-dsr-dialog-title'>Create a Daily Summary Report - (With Time Bounderies)</h5>			\n");
		sb.append("			<button type='button' class='btn-close' data-bs-dismiss='modal' aria-label='Close'>											\n");
		sb.append("			</button>																												\n");
		sb.append("			</div>																													\n");
		sb.append("			<div class='modal-body'>																								\n");
//		sb.append("				<ul>																												\n");
//		sb.append("					<li>Action: Describe me 1</li>																					\n");
//		sb.append("					<li>Action: Describe me 2</li>																					\n");
//		sb.append("				</ul>																												\n");
		sb.append("				<form>																													\n");
		sb.append("					<div class='row g-2'>																								\n");
		sb.append("						<label for='dbx-dsr-dbname'>Recording DB Name (full URL or H2 DB name))</label>									\n");
		sb.append("						<input  id='dbx-dsr-dbname' type='text' class='form-control is-valid' placeholder='dbname' required>			\n");
		sb.append("					</div>																												\n");
		sb.append("					<div class='row g-2'>																								\n");
		sb.append("						<div class='col-md-4 mb-3'>																						\n");
//		sb.append("						<div class='col-auto'>																							\n");
		sb.append("							<label for='dbx-dsr-username-txt'>DB User Name</label>														\n");
		sb.append("							<input  id='dbx-dsr-username-txt' type='text' class='form-control is-valid' placeholder='Username, sa is default' />	\n");
		sb.append("						</div>																											\n");
		sb.append("						<div class='col-md-4 mb-3'>																						\n");
//		sb.append("						<div class='col-auto'>																							\n");
		sb.append("							<label for='dbx-dsr-password-txt'>DB Password</label>														\n");
		sb.append("							<input  id='dbx-dsr-password-txt' type='password' class='form-control is-valid' placeholder='Password, blank is default' />	\n");
		sb.append("						</div>																											\n");
		sb.append("					</div>																											\n");
		sb.append("					<div class='row g-2'>																								\n");
		sb.append("						<div class='col-md-4 mb-3'>																						\n");
//		sb.append("						<div class='col-auto'>																							\n");
		sb.append("							<label for='dbx-dsr-begin-time'>Report Begin Time</label>													\n");
		sb.append("							<input  id='dbx-dsr-begin-time' type='text' class='form-control is-valid' placeholder='HH:mm (or blank)' pattern='^([0-1]?[0-9]|2[0-3]):[0-5][0-9]$' title='Must be HH:MM, where HH=00-23 and MM=00-59'/>	\n");
		sb.append("							<div class='invalid-feedback'>Must be HH:MM, where HH=00-23 and MM=00-59</div>								\n");
		sb.append("						</div>																											\n");
		sb.append("						<div class='col-md-4 mb-3'>																						\n");
//		sb.append("						<div class='col-auto'>																							\n");
		sb.append("							<label for='dbx-dsr-end-time'>Report End Time</label>														\n");
		sb.append("							<input  id='dbx-dsr-end-time' type='text' class='form-control is-valid' placeholder='HH:mm (or blank)' pattern='^([0-1]?[0-9]|2[0-3]):[0-5][0-9]$' title='Must be HH:MM, where HH=00-23 and MM=00-59' />	\n");
		sb.append("							<div class='invalid-feedback'>Must be HH:MM, where HH=00-23 and MM=00-59</div>								\n");
		sb.append("						</div>																											\n");
		sb.append("					</div>																											\n");
		sb.append("				</form>																												\n");
		sb.append("				<div id='dbx-dsr-progress-div' class='progress'>																	\n");
		sb.append("					<div id='dbx-dsr-progress-bar' class='progress-bar progress-bar-striped active' role='progressbar' aria-valuenow='0' aria-valuemin='0' aria-valuemax='100' style='width:0%; min-width:25px'>	\n");
		sb.append("					0%																												\n");
		sb.append("					</div>																											\n");
		sb.append("				</div>																												\n");
		sb.append("				<div id='dbx-dsr-progress-txt'>																						\n");
		sb.append("				</div>																												\n");
//		sb.append("				<br>																												\n");
//		sb.append("				<table id='dbx-dsr-filter-table'																					\n"); 
//		sb.append("					class='table-responsive' 																						\n");
//		sb.append("					data-show-columns='false' 																						\n");
//		sb.append("					data-paging='false' 																							\n");
//		sb.append("					data-filtering='true'																							\n"); 
//		sb.append("					data-filter-control='true' 																						\n");
//		sb.append("					data-click-to-select='false'																					\n");
//		sb.append("					data-sorting='true'																								\n");
//		sb.append("					data-checkbox-header='true'																						\n");
//		sb.append("					data-maintain-selected='true'																					\n");
//		sb.append("					data-ignore-click-to-select-on=scrollToDisableCheckRow()>														\n");
//		sb.append("					<thead>																											\n");
//		sb.append("						<tr>																										\n");
//		sb.append("							<th data-field='visible'   data-checkbox='true'></th>													\n");
//		sb.append("							<th data-field='cm'        data-filter-control='input'  data-sortable='true'>Counter Model</th>			\n");
//		sb.append("							<th data-field='desc'      data-filter-control='input'  data-sortable='true'>Description</th>			\n");
//		sb.append("						</tr>																										\n");
//		sb.append("					</thead>																										\n");
//		sb.append("					<tbody>																											\n");
//		sb.append("						<tr> 																										\n");
//		sb.append("							<td class='bs-checkbox '><input data-index='0' name='btSelectItem' type='checkbox'></td>				\n");
//		sb.append("							<td>dummy-1</td> 																						\n");
//		sb.append("							<td>dummy-2</td> 																						\n");
//		sb.append("						</tr>																										\n");
//		sb.append("					</tbody>          																								\n");      
//		sb.append("				</table>																											\n");
		sb.append("			</div>																													\n");
		sb.append("			<div class='modal-footer d-flex w-100'>																								\n");
//		sb.append("				<div class='d-flex w-100'>																							\n");
//		sb.append("\n");
//		sb.append("					<!-- Left justified... everything before 'me-auto' -->															\n");
//		sb.append("					<button type='button' class='btn btn-primary ms-2'    id='dbx-dsr-dialog-open'>Open Report in New Tab</button>	\n");
//		sb.append("					<button type='button' class='btn btn-primary me-auto' id='dbx-dsr-dialog-save'>Save Report to Local File...</button> \n");
//		sb.append("\n");
//		sb.append("					<!-- Right justified... everything after 'me-auto' -->															\n");
//		sb.append("					<button type='button' class='btn btn-primary ms-2' id='dbx-dsr-dialog-ok'>Create</button>						\n");
//		sb.append("					<button type='button' class='btn btn-default ms-2' data-bs-dismiss='modal'>Close</button>							\n");
//		sb.append("				</div>																												\n");
		sb.append("				<!-- Left justified... everything before 'me-auto' -->																\n");
		sb.append("				<div>\n");
		sb.append("					<button type='button' class='btn btn-primary' id='dbx-dsr-dialog-open'>Open Report in New Tab</button> 			\n");
		sb.append("					<button type='button' class='btn btn-primary' id='dbx-dsr-dialog-save'>Save Report to Local File...</button>	\n");
		sb.append("				</div> 																												\n");
		sb.append("\n");
		sb.append("				<!-- spacer pushes following buttons to the right --> \n");
		sb.append("				<div class='me-auto'></div>																							\n");
		sb.append("\n");
		sb.append("				<!-- Right justified... everything after 'me-auto' -->																\n");
		sb.append("				<div>																												\n");
		sb.append("					<button type='button' class='btn btn-primary' id='dbx-dsr-dialog-ok'>Create</button> 							\n");
		sb.append("					<button type='button' class='btn btn-secondary' data-bs-dismiss='modal'>Close</button> 							\n");
		sb.append("				</div> 																												\n");
		sb.append("			</div>																													\n");
		sb.append("		</div>																														\n");
		sb.append("		</div>																														\n");
		sb.append("	</div>  																														\n");
		sb.append("	<!-- -->																														\n");
		sb.append("\n");
		sb.append("\n");
		sb.append("\n");



//				<button id="dbx-filter"              class="btn btn-outline-light mx-2 my-0 my-sm-0" type="button">Filter</button>

		sb.append("<script>																												\n");
//		sb.append("	// Install functions for button: dbx-filter																			\n");
//		sb.append("	$('#dbx-filter').click( function() 																					\n");
//		sb.append("	{																													\n");
//		sb.append("		dbxOpenDsrDialog();																								\n");
//		sb.append("	});																													\n");
		sb.append("																														\n");
		sb.append("	$('#dbx-dsr-dialog').on('show.bs.modal', function () {																\n");
		sb.append("		$(this).find('.modal-body').css({																				\n");
		sb.append("			'max-height':'100%'																							\n");
		sb.append("		});																												\n");
		sb.append("		$('#dbx-dsr-dialog-open').prop('disabled', true);																\n");
		sb.append("		$('#dbx-dsr-dialog-save').prop('disabled', true);																\n");
		sb.append("	});																													\n");
		
//		sb.append("	// Example starter JavaScript for disabling form submissions if there are invalid fields							\n");
//		sb.append("	(function() {																										\n");
//		sb.append("	  'use strict';																										\n");
//        sb.append("																														\n");
//		sb.append("	  window.addEventListener('load', function() {																		\n");
//		sb.append("	    var form = document.getElementById('needs-validation');															\n");
//		sb.append("	    form.addEventListener('submit', function(event) {																\n");
//		sb.append("	      if (form.checkValidity() === false) {																			\n");
//		sb.append("	        event.preventDefault();																						\n");
//		sb.append("	        event.stopPropagation();																					\n");
//		sb.append("	      }																												\n");
//		sb.append("	      form.classList.add('was-validated');																			\n");
//		sb.append("	    }, false);																										\n");
//		sb.append("	  }, false);																										\n");
//		sb.append("	})();																												\n");
		
		sb.append("																														\n");
		sb.append("	// What should happen when we click OK in the dialog																\n");
		sb.append("	$('#dbx-dsr-dialog-ok').click( function() 																			\n");
		sb.append("	{																													\n");
		sb.append("		$('#dbx-dsr-dialog-ok')  .prop('disabled', true);																\n");
		sb.append("		$('#dbx-dsr-dialog-open').prop('disabled', true);																\n");
		sb.append("		$('#dbx-dsr-dialog-save').prop('disabled', true);																\n");
		sb.append("																														\n");
		sb.append("		// Show progress field																							\n");
		sb.append("		$('#dbx-dsr-progress-div').show();																				\n");
		sb.append("		$('#dbx-dsr-progress-bar').css('width', '0%');																	\n");
		sb.append("		$('#dbx-dsr-progress-bar').html('0%');																			\n");
		sb.append("																														\n");
		sb.append("		// build the URL params																							\n");
		sb.append("		var dsrDbname    = $('#dbx-dsr-dbname').val();																	\n");
		sb.append("		var dsrUsername  = $('#dbx-dsr-username-txt').val();															\n");
		sb.append("		var dsrPassword  = $('#dbx-dsr-password-txt').val();															\n");
		sb.append("		var dsrBeginTime = $('#dbx-dsr-begin-time').val();																\n");
		sb.append("		var dsrEndTime   = $('#dbx-dsr-end-time').val();																\n");
		sb.append("																														\n");
//		sb.append("		console.log('dsrDbname    = |' + dsrDbname + '|');																\n");
//		sb.append("		console.log('dsrUsername  = |' + dsrUsername + '|');															\n");
//		sb.append("		console.log('dsrPassword  = |' + dsrPassword + '|');															\n");
//		sb.append("		console.log('dsrBeginTime = |' + dsrBeginTime + '|');															\n");
//		sb.append("		console.log('dsrEndTime   = |' + dsrEndTime + '|');																\n");
//		sb.append("																														\n");
		sb.append("		if (dsrDbname)    { dsrDbname    = '&dbname='    + dsrDbname;    }												\n");
		sb.append("		if (dsrUsername)  { dsrUsername  = '&username='  + dsrUsername;  }												\n");
		sb.append("		if (dsrPassword)  { dsrPassword  = '&password='  + dsrPassword;  }												\n");
		sb.append("		if (dsrBeginTime) { dsrBeginTime = '&beginTime=' + dsrBeginTime; }												\n");
		sb.append("		if (dsrEndTime)   { dsrEndTime   = '&endTime='   + dsrEndTime;   }												\n");
		sb.append("																														\n");
		sb.append("		// create the event source																						\n");
		sb.append("		var fullUrl = encodeURI('/api/dsr?op=get' + dsrDbname + dsrUsername + dsrPassword + dsrBeginTime + dsrEndTime);	\n");
		sb.append("		console.log('EventSource - FullURL: ' + fullUrl);																\n");
		sb.append("		var sse = new EventSource(fullUrl);																				\n");
		sb.append("																														\n");
		sb.append("		// set initial progress text																					\n");
		sb.append("		$('#dbx-dsr-progress-txt').text('Requested a DSR request. URL: ' + fullUrl);									\n");
		sb.append("																														\n");
		sb.append("		// ---------------------------------------------------------													\n");
		sb.append("		// PROGRESS																										\n");
		sb.append("		// ---------------------------------------------------------													\n");
		sb.append("		sse.addEventListener('progress', function(event) 																\n");
		sb.append("		{																												\n");
		sb.append("			console.log('ON-PROGRESS: ' + event, event);																\n");
		sb.append("																														\n");
		sb.append("			// data expected to be in JSON-format, so parse 															\n");
		sb.append("			var data = JSON.parse(event.data);																			\n");
		sb.append("																														\n");
		sb.append("			$('#dbx-dsr-progress-txt').css('color', 'black');															\n");
		sb.append("			$('#dbx-dsr-progress-txt').text(data.progressText);															\n");
		sb.append("																														\n");
		sb.append("			var pct = data.percentDone;																					\n");
		sb.append("			if (data.state === 'AFTER')																					\n");
		sb.append("			{																											\n");
		sb.append("				$('#dbx-dsr-progress-bar').css('width', pct+'%');														\n");
		sb.append("				$('#dbx-dsr-progress-bar').html(pct+'%');																\n");
		sb.append("			}																											\n");
		sb.append("																														\n");
		sb.append("			// update status								 															\n");
		sb.append("			if (data.state === 'AFTER' && pct === 100)																	\n");
		sb.append("			{																											\n");
		sb.append("				$('#dbx-dsr-progress-txt').text('The Report is being saved at the server... then a new tab will be opened!');	\n");
		sb.append("			}																											\n");
		sb.append("		});																												\n");
		sb.append("																														\n");
		sb.append("		// ---------------------------------------------------------													\n");
		sb.append("		// COMPLETE																										\n");
		sb.append("		// ---------------------------------------------------------													\n");
		sb.append("		sse.addEventListener('complete', function(event) 																\n");
		sb.append("		{																												\n");
		sb.append("			console.log('ON-COMPLETE: ' + event, event);																\n");
		sb.append("																														\n");
		sb.append("			// data expected to be in JSON-format, so parse 															\n");
		sb.append("			var data = JSON.parse(event.data);																			\n");
		sb.append("																														\n");
		sb.append("			// close the connection to server																			\n");
		sb.append("			sse.close();																								\n");
		sb.append("																														\n");
		sb.append("			$('#dbx-dsr-progress-txt').css('color', 'black');															\n");
		sb.append("			$('#dbx-dsr-progress-txt').text('Report is complete...');													\n");
		sb.append("			$('#dbx-dsr-dialog-ok')  .prop('disabled', false);															\n");
		sb.append("			$('#dbx-dsr-dialog-open').prop('disabled', false);															\n");
		sb.append("			$('#dbx-dsr-dialog-save').prop('disabled', false);															\n");
		sb.append("			$('#dbx-dsr-progress-div').hide();																			\n");
		sb.append("																														\n");
		sb.append("			// The server has saved the report as a file, and gives us a NORMAL URL to it.								\n");
		sb.append("			// NOTE: Earlier we transferred the full report content and made a 'blob:' URL of it,						\n");
		sb.append("			//       but browsers refuses to open 'blob:' URL's in a new tab.											\n");
		sb.append("			var dsrReportUrl   = data.reportUrl;																		\n");
		sb.append("			var dsrDownloadUrl = data.downloadUrl;																		\n");
		sb.append("																														\n");
		sb.append("			// Button: Open in New Tab  --  '.off()' so we do NOT stack handlers when several reports are created		\n");
		sb.append("			$('#dbx-dsr-dialog-open').off('click.dsr').on('click.dsr', function() {										\n");
		sb.append("				window.open(dsrReportUrl, '_blank');																	\n");
		sb.append("			});																											\n");
		sb.append("																														\n");
		sb.append("			// Button: Save Report to Local File...  --  the server sets 'Content-Disposition: attachment'				\n");
		sb.append("			$('#dbx-dsr-dialog-save').off('click.dsr').on('click.dsr', function() {										\n");
		sb.append("				var link = document.createElement('a');																	\n");
		sb.append("				link.href     = dsrDownloadUrl;																			\n");
		sb.append("				link.download = data.filename;   // filename for download												\n");
		sb.append("				document.body.appendChild(link);																		\n");
		sb.append("				link.click();																							\n");
		sb.append("				document.body.removeChild(link);																		\n");
		sb.append("			});																											\n");
		sb.append("																														\n");
		sb.append("			// Open the report in a new tab																				\n");
		sb.append("			var newDsrTab = window.open(dsrReportUrl, '_blank');														\n");
		sb.append("			if (newDsrTab)																								\n");
		sb.append("			{																											\n");
		sb.append("				$('#dbx-dsr-progress-txt').css('color', 'black');														\n");
		sb.append("				$('#dbx-dsr-progress-txt').text('A New tab with the Report has been opened... If not press: \"Open Report in New Tab\"'); \n");
		sb.append("			}																											\n");
		sb.append("			else																										\n");
		sb.append("			{																											\n");
		sb.append("				$('#dbx-dsr-progress-txt').css('color', 'red');															\n");
		sb.append("				$('#dbx-dsr-progress-txt').text('The Report is ready, but the browser blocked the pop-up. Press \"Open Report in New Tab\" to view it.'); \n");
		sb.append("			}																											\n");
		sb.append("																														\n");
//		sb.append("			// Hide the dialog																							\n");
//		sb.append("			$('#dbx-dsr-dialog').modal('hide');																			\n");
		sb.append("		});																												\n");
		sb.append("																														\n");
//		sb.append("		// handle incoming messages																						\n");
//		sb.append("		sse.onmessage = function(event) 																				\n");
//		sb.append("		{																												\n");
//		sb.append("			console.log('ON-MESSAGE: ' + event, event);																	\n");
//		sb.append("																														\n");
//		sb.append("			$('#dbx-dsr-progress-txt').css('color', 'black');															\n");
//		sb.append("																														\n");
//		sb.append("			if (event.type == 'message') 																				\n");
//		sb.append("			{																											\n");
//		sb.append("				// data expected to be in JSON-format, so parse 														\n");
//		sb.append("				var data = JSON.parse(event.data);																		\n");
//		sb.append("																														\n");
//		sb.append("				if (data.hasOwnProperty('complete'))																	\n");
//		sb.append("				{																										\n");
//		sb.append("					// close the connection so browser does not keep connecting											\n");
//		sb.append("					sse.close();																						\n");
//		sb.append("																														\n");
//		sb.append("					$('#dbx-dsr-progress-txt').text('Report is complete...');											\n");
//		sb.append("																														\n");
//		sb.append("					var newDsrTab = window.open('','_blank');															\n");
//		sb.append("					newDsrTab.document.write(data.complete);															\n");
//		sb.append("																														\n");
//		sb.append("					$('#dbx-dsr-progress-txt').text('A New tab with the Daily Summary Report has been opened.');		\n");
//		sb.append("					$('#dbx-dsr-progress-div').hide();																	\n");
//		sb.append("																														\n");
////		sb.append("					// Hide the dialog																					\n");
////		sb.append("					$('#dbx-dsr-dialog').modal('hide');																	\n");
//		sb.append("				}																										\n");
//		sb.append("				// otherwise, it's a progress update so just update progress bar										\n");
//		sb.append("				else 																									\n");
//		sb.append("				{																										\n");
//		sb.append("					$('#dbx-dsr-progress-txt').text(data.progressText);													\n");
//		sb.append("																														\n");
//		sb.append("					var pct = data.percentDone;																			\n");
//		sb.append("					if (data.state === 'AFTER')																			\n");
//		sb.append("					{																									\n");
//		sb.append("						$('#dbx-dsr-progress-bar').css('width', pct+'%');												\n");
//		sb.append("						$('#dbx-dsr-progress-bar').html(pct+'%');														\n");
//		sb.append("					}																									\n");
//		sb.append("																														\n");
//		sb.append("					// update status								 													\n");
//		sb.append("					if (data.state === 'AFTER' && pct === 100)															\n");
//		sb.append("					{																									\n");
//		sb.append("						$('#dbx-dsr-progress-txt').text('Report Content will now be transferred... This may take time, then a new tab will be opened!');	\n");
//		sb.append("					}																									\n");
//		sb.append("				}																										\n");
//		sb.append("			}																											\n");
//		sb.append("			else						 																				\n");
//		sb.append("			{																											\n");
//		sb.append("				$('#dbx-dsr-progress-txt').text('Unhandled event type: ' + event.type);									\n");
//		sb.append("				$('#dbx-dsr-progress-txt').css('color', 'red');															\n");
//		sb.append("			}																											\n");
//		sb.append("		};																												\n");
		sb.append("		// ---------------------------------------------------------													\n");
		sb.append("		// ERROR																										\n");
		sb.append("		// NOTE: This is called both for errors sent by the server (which has 'event.data')								\n");
		sb.append("		//       and for connection level errors (which do NOT have 'event.data')										\n");
		sb.append("		// ---------------------------------------------------------													\n");
		sb.append("		sse.addEventListener('error', function(event) 																	\n");
		sb.append("		{																												\n");
		sb.append("			console.log('ON-ERROR: ', event);																			\n");
		sb.append("																														\n");
		sb.append("			sse.close();																								\n");
		sb.append("																														\n");
		sb.append("			$('#dbx-dsr-progress-div').hide();																			\n");
		sb.append("			$('#dbx-dsr-dialog-ok').prop('disabled', false);															\n");
		sb.append("																														\n");
		sb.append("			$('#dbx-dsr-progress-txt').css('color', 'red');																\n");
		sb.append("			$('#dbx-dsr-progress-txt').text('ERROR: ' + (event.data ? event.data : 'Lost the connection to the server.'));	\n");
		sb.append("		});																												\n");

//		sb.append("		var selectedRecords = $('#dbx-dsr-filter-table').bootstrapTable('getSelections');								\n");
//		sb.append("																														\n");
//		sb.append("		// hide ALL graphs																								\n");
//		sb.append("		for(let i=0; i<_graphMap.length; i++)																			\n");
//		sb.append("		{																												\n");
//		sb.append("			const dbxGraph = _graphMap[i];																				\n");
//		sb.append("			var x = document.getElementById(dbxGraph.getFullName());													\n");
//		sb.append("			x.style.display = 'none';																					\n");
//		sb.append("			// console.log('HIDE: x='+x, x);																			\n");
//		sb.append("		}																												\n");
//		sb.append("		// show marked ones ALL graphs																					\n");
//		sb.append("		for (let i = 0; i < selectedRecords.length; i++)																\n"); 
//		sb.append("		{																												\n");
//		sb.append("			const record = selectedRecords[i];																			\n");
//		sb.append("			var x = document.getElementById(record.fullName);															\n");
//		sb.append("			x.style.display = 'block';																					\n");
//		sb.append("			// console.log('SHOW: x='+x, x);																			\n");
//		sb.append("		}																												\n");
		sb.append("	});																													\n");

		sb.append("\n");
		sb.append("\n");
		sb.append("\n");

		sb.append("	function dbxOpenDsrDialog(dbname)																					\n");
		sb.append("	{																													\n");
		sb.append("		console.log('dbxOpenDsrDialog(dbname='+dbname+')');																\n");
		sb.append("																														\n");
//		sb.append("		// loop all available graphs and add it to the table in the dialog												\n");
//		sb.append("		if (_filterDialogContentArr.length === 0)																		\n");
//		sb.append("		{																												\n");
//		sb.append("			for(let i=0; i<_graphMap.length; i++)																		\n");
//		sb.append("			{																											\n");
//		sb.append("				const dbxGraph = _graphMap[i];																			\n");
//		sb.append("																														\n");
//		sb.append("				var row = {																								\n");
//		sb.append("					'visible'   : true,																					\n");
//		sb.append("					'desc'      : dbxGraph.getGraphLabel(),																\n");
//		sb.append("					'type'      : dbxGraph.getGraphCategory(),															\n");
//		sb.append("					'cm'        : dbxGraph.getCmName(),																	\n");
//		sb.append("					'graphName' : dbxGraph.getGraphName(),																\n");
//		sb.append("					'fullName'  : dbxGraph.getFullName(),																\n");
//		sb.append("				};																										\n");
//		sb.append("				_filterDialogContentArr.push(row);																		\n");
//		sb.append("			}																											\n");
//		sb.append("																														\n");
//		sb.append("			$('#dbx-dsr-filter-table').bootstrapTable({data: _filterDialogContentArr});									\n");
//		sb.append("		}																												\n");
		sb.append("																														\n");
		sb.append("		// set some fields																								\n");
		sb.append("		$('#dbx-dsr-dbname').val(dbname);																				\n");
		sb.append("																														\n");
		sb.append("		// Hide progress field																							\n");
		sb.append("		$('#dbx-dsr-progress-div').hide();																				\n");
		sb.append("		$('#dbx-dsr-progress-txt').text('');																			\n");
		sb.append("																														\n");
		sb.append("		// Show the dialog																								\n");
		sb.append("		$('#dbx-dsr-dialog').modal('show');																				\n");
		sb.append("																														\n");
		sb.append("		return false;																									\n");
		sb.append("	}																													\n");

		sb.append("</script>																											\n");
		
		sb.append("\n");
		sb.append("\n");
		sb.append("\n");

		return sb.toString();
	}
}

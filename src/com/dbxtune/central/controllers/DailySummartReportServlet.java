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

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.ExtractionType;
import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.pcs.MonRecordingInfo;
import com.dbxtune.pcs.PersistReader;
import com.dbxtune.pcs.PersistWriterBase;
import com.dbxtune.pcs.PersistWriterJdbc.H2ShutdownType;
import com.dbxtune.pcs.report.DailySummaryReportFactory;
import com.dbxtune.pcs.report.IDailySummaryReport;
import com.dbxtune.pcs.report.IProgressReporter;
import com.dbxtune.pcs.report.IProgressReporter.State;
import com.dbxtune.pcs.report.content.DailySummaryReportContent;
import com.dbxtune.pcs.report.content.IReportEntry;
import com.dbxtune.sql.conn.ConnectionProp;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.ShutdownHandler;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;

public class DailySummartReportServlet extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	/** Used as ContentType for Server Sent Events */
	public static final String TEXT_EVENT_STREAM = "text/event-stream";

	/** Sub directory (below the 'reports' directory) where "on demand" created reports are stored, so a browser can view them using a normal URL */
	public static final String DSR_TMP_SUBDIR = "tmp-dsr";

	/** How many hours do we keep "on demand" created reports in the DSR_TMP_SUBDIR, before they are removed */
	@PropDoc(level = Level.ADVANCED, unit = "hours", desc = "How long a Daily Summary Report created on demand from the web page is kept before it is removed.")
	public static final String  PROPKEY_tmpReportKeepHours = "DailySummaryReportServlet.tmp.report.keep.hours";
	public static final int     DEFAULT_tmpReportKeepHours = 24;

	/** Used to make the report "id" (filename) hard to guess */
	private static final SecureRandom _random = new SecureRandom();


	private void printHelp(ServletOutputStream out, String msg) 
	throws IOException
	{
		out.println("<html>");
		out.println("<body>");
		if (msg != null)
		{
			out.println("<br>");
			out.println("<b>" + msg + "</b><br>");
		}

		out.println("<br>");
		out.println("Available commands: /api/sdr?op=name<br>");
		
		out.println("<table border=1 cellpadding=1>");
		out.println("  <tr> <th> Operation Name            </th> <th> Description </th> </tr>");
		out.println("  <tr> <td> list                      </td> <td> Get name of Summary items </td> </tr>");
		out.println("  <tr> <td> get                       </td> <td> xxx </td> </tr>");
		out.println("  <tr> <td>    items                  </td> <td> xxx </td> </tr>");
		out.println("  <tr> <td>    begin-time             </td> <td> xxx </td> </tr>");
		out.println("  <tr> <td>    end-time               </td> <td> xxx </td> </tr>");
		out.println("  <tr> <td> view                      </td> <td> View a previously created report, params: id=#reportId#[&amp;download=true] </td> </tr>");
		out.println("</table>");
		out.println("");

		out.println("</body>");
		out.println("</html>");
		out.flush();
		
		out.close();
		return;
	}
	
	private DbxConnection connect(String  jdbcUrl, String jdbcUser, String  jdbcPass)
	throws Exception
	{
		DbxConnection conn = null;

		String dbxCollector = null;
		String reportSrvName  = null;

		if (jdbcPass == null)
			jdbcPass = "";

		ConnectionProp cp = new ConnectionProp();
		cp.setUrl(jdbcUrl);
		cp.setUsername(jdbcUser);
		cp.setPassword(jdbcPass);

		try
		{
			conn = DbxConnection.connect(null, cp);

			// - Check if it's a PCS database
			// - get DbxTune TYPE (AseTune, RsTune, SqlServerTune, etc...)
			// - get Server Name
			// - get start/first sample Timestamp
			// - get   end/last  sample Timestamp
			if ( ! PersistReader.isOfflineDb(conn) )
				throw new Exception("This do NOT look like a DbxTune recording... can't continue.");

			MonRecordingInfo monRecordingInfo = PersistReader.getMonRecordingInfo(conn, null);
//			MonVersionInfo   monVersionInfo   = PersistReader.getMonVersionInfo(conn, null);

			dbxCollector  = monRecordingInfo.getRecDbxAppName();
			reportSrvName = monRecordingInfo.getDbmsServerName();

			return conn;
		}
		catch (SQLException ex)
		{
			// IF H2, make special things
			if (jdbcUrl.startsWith("jdbc:h2:"))
			{
				// Message:   Unsupported database file version or invalid file header in file "C:/Users/goran/.dbxtune/dbxc/data/PROD_A1_ASE.mv.db" [90048-240]
				// SQLState:  90048
				// ErrorCode: 90048
				// Trying to open an earlier DB File of H2 Version
				if (ex.getErrorCode() == 90048 || ex.getMessage().contains("Unsupported database file version"))
				{
					_logger.error("=================================================================================");
					_logger.error("== DSR: The H2 Database file is probably created with an earlier version of H2 ==");
					_logger.error("=================================================================================");
					_logger.error("== For the moment there is NO upgrade path for Collector databases.");
					_logger.error("== WORKAROUND: ");
					_logger.error("==  * Start a H2 Server with the old H2 Version (on the dbxcentral server).");
					_logger.error("==    java -cp /path_to_dbxtune_software/lib/h2-olderVersion.jar org.h2.tools.Server -tcp -tcpPort #### -tcpAllowOthers -baseDir /path_to_dbxtune_data/.dbxtune/dbxc/data/");
					_logger.error("==  * Connect to THAT server and create the DSR.");
					_logger.error("==    jdbc:h2:tcp:####//dbxtune.acme.com/SERVERNAME_YYYY-MM-DD;IFEXISTS=TRUE");
					_logger.error("=================================================================================");
				}
				String exStr = ""
						+ "=================================================================================\n"
						+ "== DSR: The H2 Database file is probably created with an earlier version of H2 ==\n"
						+ "=================================================================================\n"
						+ "== For the moment there is NO upgrade path for Collector databases.\n"
						+ "== WORKAROUND: \n"
						+ "==  * Start a H2 Server with the old H2 Version (on the dbxcentral server).\n"
						+ "==    java -cp /path_to_dbxtune_software/lib/h2-olderVersion.jar org.h2.tools.Server -tcp -tcpPort #### -tcpAllowOthers -baseDir /path_to_dbxtune_data/.dbxtune/dbxc/data/\n"
						+ "==  * Connect to THAT server and create the DSR.\n"
						+ "==    jdbc:h2:tcp:####//dbxtune.acme.com/SERVERNAME_YYYY-MM-DD;IFEXISTS=TRUE\n"
						+ "=================================================================================\n"
						;
				throw new Exception(exStr);
			}
			throw ex;
		}
	}

//	@Override
//	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
//	{
//		String currentUsername = "-no-principal-";
//
//		Principal principal = req.getUserPrincipal();
//		if (principal != null)
//			currentUsername = principal.getName();
//
//		ServletOutputStream out = resp.getOutputStream();
//		resp.setContentType("text/html");
//		resp.setCharacterEncoding("UTF-8");
////		resp.setContentType("application/json");
////		resp.setCharacterEncoding("UTF-8");
//		out.println("Hello Dummy Servlet: currentUsername='"+currentUsername+"', getRemoteUser()='"+req.getRemoteUser()+"'.");
//		out.flush();
//		out.close();
//	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) 
	throws ServletException, IOException
	{
//		ServletOutputStream out = resp.getOutputStream();
//		resp.setContentType("text/html");
//		resp.setCharacterEncoding("UTF-8");
//		resp.setContentType("application/json");
//		resp.setCharacterEncoding("UTF-8");

		String inputOp   = req.getParameter("op");
//		String inputName = req.getParameter("name");
//		
//		_logger.info("input: op = '"+inputOp+"'.");
//
//		if (StringUtil.isNullOrBlank(inputOp))
//			throw new ServletException("No input parameter named 'op'.");

		if ("help".equals(inputOp))
		{
			resp.setContentType("text/html");
			resp.setCharacterEncoding("UTF-8");

			ServletOutputStream out = resp.getOutputStream();
			printHelp(out, null);
			return;
		}
		else if ("list".equals(inputOp))
		{
//			resp.setContentType("text/html");
			resp.setContentType("application/json");
			resp.setCharacterEncoding("UTF-8");
			
			String jdbcUrl  = AdminServlet.getParameter(req, "dbname",   "").trim();
			String jdbcUser = AdminServlet.getParameter(req, "username", "sa").trim();
			String jdbcPass = AdminServlet.getParameter(req, "password", "").trim();

			try (IDailySummaryReport report = createReport(resp, jdbcUrl, jdbcUser, jdbcPass, false))
			{

				Map<String, String> reportNames = new LinkedHashMap<>();
				for (IReportEntry entry : report.getReportEntries())
				{
					reportNames.put(entry.getClass().getSimpleName(), entry.getSubject());
				}
				//return reportNames;

				String payload = new Gson().toJson(reportNames);

				ServletOutputStream out = resp.getOutputStream();
				out.println(payload);

				out.flush();
				out.close();				
			}
			catch (Exception ex)
			{
				resp.sendError(500, ex.getMessage());
			}
			return;
		}
		else if ("get".equals(inputOp))
		{
			// Remove any old "on demand" reports, so we do not fill up the disk
			removeOldTmpReports();

			try
			{
				resp.setContentType(TEXT_EVENT_STREAM); // "text/event-stream";
				resp.setCharacterEncoding("UTF-8");

				String jdbcUrl      = AdminServlet.getParameter(req, "dbname",    "")  .trim();
				String jdbcUser     = AdminServlet.getParameter(req, "username",  "sa").trim();
				String jdbcPass     = AdminServlet.getParameter(req, "password",  "")  .trim();
				String beginTimeStr = AdminServlet.getParameter(req, "beginTime", "")  .trim();
				String endTimeStr   = AdminServlet.getParameter(req, "endTime",   "")  .trim();

				LocalTime beginTime = null;
				LocalTime endTime   = null;
				if (StringUtil.hasValue(beginTimeStr)) beginTime = LocalTime.parse(beginTimeStr);
				if (StringUtil.hasValue(  endTimeStr))   endTime = LocalTime.parse(endTimeStr);

				try (IDailySummaryReport report = createReport(resp, jdbcUrl, jdbcUser, jdbcPass, true))
				{
					// Set a "Report Progress" object
					report.setProgressReporter(new IProgressReporter()
					{
						@Override
						public boolean setProgress(IProgressReporter.State state, IReportEntry entry, String msg, int guessedPercentDone)
						{
							String prefix = "";
							if (IProgressReporter.State.BEFORE.equals(state)) prefix = "Create: ";
							if (IProgressReporter.State.AFTER .equals(state)) prefix = "Done: ";

//							System.out.println("DailySummaryReport.setProgress(status='"+msg+"', guessedPercentDone="+guessedPercentDone+")");
							msg = prefix + entry.getClass().getSimpleName() + " --- " + entry.getSubject();

							try
							{
								Map<String, Object> params = new HashMap<>();
								params.put("state"       , state.toString());
								params.put("progressText", msg);
								params.put("percentDone" , guessedPercentDone);
								String json = new ObjectMapper().writeValueAsString(params);

								writeSseEvent(resp, "progress", json);
							}
							catch (Exception ex)
							{
								_logger.error("Problems sending 'status' request via Server Sent Events", ex);
							}
							
							return true;
						}
					});

					if (beginTime != null) report.setReportPeriodBeginTime(beginTime.getHour(), beginTime.getMinute());
					if (  endTime != null) report.setReportPeriodEndTime  (  endTime.getHour(),   endTime.getMinute());

					// Create & and Send the report
					report.create();

					// Save the report as a file in the "tmp-dsr" directory, then send a *normal* URL to the browser.
					// NOTE: Do NOT send the report content itself (it may be hundreds of MB), the earlier implementation did:
					//       getReportAsHtml() -> serialize-to-JSON-string -> writeSseEvent() -> JS Blob -> window.open('blob:...')
					//       ... which used a lot of memory, and the browser refused to open the 'blob:' URL in a new tab.
					DailySummaryReportContent content = report.getReportContent();

					String reportId  = createReportId(jdbcUrl);
					File reportFile  = new File(getTmpReportDir(), reportId);

					content.saveReportAsFile(reportFile);
					_logger.info("Created 'on demand' Daily Summary Report file '" + reportFile + "', size=" + reportFile.length() + " bytes.");

					String reportUrl = req.getContextPath() + "/api/dsr?op=view&id=" + reportId;

					// Construct "complete" message
					Map<String, Object> params = new HashMap<>();
					params.put("reportUrl"  , reportUrl);
					params.put("downloadUrl", reportUrl + "&download=true");
					params.put("filename"   , reportId);
					params.put("sizeKb"     , reportFile.length() / 1024);
					String completeJson = new ObjectMapper().writeValueAsString(params);

					// Send "complete" message
					writeSseEvent(resp, "complete", completeJson);

					PrintWriter writer = resp.getWriter();
					writer.flush();
					writer.close();
				} // end: auto-close
			}
			catch (Exception ex)
			{
				_logger.error("Problems doGet(): op='" + inputOp + "', message=" + ex.getMessage(), ex);

				// Send "complete" message
				writeSseEvent(resp, "error", ex.getMessage());

				// sendError do not work...
				//resp.sendError(500, ex.getMessage());
			}
			return;
		}
		else if ("view".equals(inputOp))
		{
			String  id       = AdminServlet.getParameter(req, "id",       "")     .trim();
			boolean download = "true".equalsIgnoreCase( AdminServlet.getParameter(req, "download", "false").trim() );

			// The 'id' is the *filename* of a report in the "tmp-dsr" directory.
			// Only allow a strict set of characters, so we can NOT be tricked into serving files outside of that directory.
			if ( ! id.matches("[A-Za-z0-9._-]+\\.html") )
			{
				_logger.warn("DSR: Invalid report id '" + id + "' from '" + req.getRemoteAddr() + "'.");
				resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid report id.");
				return;
			}

			File tmpDir     = getTmpReportDir();
			File reportFile = new File(tmpDir, id);

			// Belt and braces: the file MUST be located directly in the "tmp-dsr" directory
			if ( ! tmpDir.getCanonicalFile().equals(reportFile.getCanonicalFile().getParentFile()) )
			{
				_logger.warn("DSR: Report id '" + id + "' resolved to '" + reportFile.getCanonicalPath() + "', which is outside of '" + tmpDir.getCanonicalPath() + "'.");
				resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid report id.");
				return;
			}

			if ( ! reportFile.exists() )
			{
				int keepHours = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_tmpReportKeepHours, DEFAULT_tmpReportKeepHours);

				resp.setStatus(HttpServletResponse.SC_NOT_FOUND);
				resp.setContentType("text/html; charset=UTF-8");

				PrintWriter out = resp.getWriter();
				out.println("<html><body>");
				out.println("<h3>Sorry, this Daily Summary Report is no longer available.</h3>");
				out.println("'On demand' created reports are temporary, and are removed after " + keepHours + " hours.<br>");
				out.println("Please create the report again.<br>");
				out.println("</body></html>");
				out.flush();
				return;
			}

			resp.setContentType("text/html; charset=UTF-8");
			resp.setContentLengthLong(reportFile.length());
			resp.setHeader("Cache-Control", "private, max-age=300");
			if (download)
				resp.setHeader("Content-Disposition", "attachment; filename=\"" + id + "\"");

			// Stream the file (it may be BIG, so do NOT read it into a String)
			try (OutputStream out = resp.getOutputStream())
			{
				Files.copy(reportFile.toPath(), out);
				out.flush();
			}
			return;
		}
		else if ("getConfig".equals(inputOp))
		{
		}
		else if ("setConfig".equals(inputOp))
		{
		}
		else 
		{
			resp.setContentType("text/html");
//			resp.setContentType("application/json");
			resp.setCharacterEncoding("UTF-8");

			ServletOutputStream out = resp.getOutputStream();
			printHelp(out, "No operation named '" + inputOp + "'.");
			return;
			//throw new ServletException("No operation named '"+inputOp+"'.");
		}
		
//		out.println("Not yet implemented...");
//		out.flush();
//		out.close();
	}

	/**
	 * Get the directory where "on demand" created Daily Summary Reports are stored.
	 * <p>
	 * The directory is created if it does not exist.
	 */
	public static File getTmpReportDir()
	{
		File dir = new File(DbxTuneCentral.getAppReportsDir(), DSR_TMP_SUBDIR);

		if ( ! dir.exists() )
		{
			if (dir.mkdirs())
				_logger.info("Created directory '" + dir + "', which is used for 'on demand' created Daily Summary Reports.");
			else
				_logger.warn("Problems creating directory '" + dir + "', which is used for 'on demand' created Daily Summary Reports.");
		}

		return dir;
	}

	/**
	 * Remove "on demand" created reports that are older than {@link #PROPKEY_tmpReportKeepHours} hours.
	 */
	private void removeOldTmpReports()
	{
		try
		{
			File[] files = getTmpReportDir().listFiles();
			if (files == null)
				return;

			int  keepHours = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_tmpReportKeepHours, DEFAULT_tmpReportKeepHours);
			long maxAgeMs  = keepHours * 3600L * 1000L;
			long now       = System.currentTimeMillis();

			for (File f : files)
			{
				if (f.isFile() && f.getName().endsWith(".html") && (now - f.lastModified()) > maxAgeMs)
				{
					if (f.delete())
						_logger.info("Removed old temporary Daily Summary Report file '" + f + "'.");
					else
						_logger.warn("Problems removing old temporary Daily Summary Report file '" + f + "'.");
				}
			}
		}
		catch (Exception ex)
		{
			_logger.warn("Problems removing old temporary Daily Summary Report files. Skipping this. Caught: " + ex, ex);
		}
	}

	/**
	 * Create a *safe* and unique filename, which is also used as the "id" when we view/download the report.
	 * <p>
	 * Example: <code>jdbc:h2:tcp://host:19095/GORAN_UB3_DS_2026-09-02;IFEXISTS=TRUE</code><br>
	 * becomes: <code>GORAN_UB3_DS_2026-09-02_2026-09-02_141233_a1b2c3d4.html</code>
	 */
	private static String createReportId(String jdbcUrl)
	{
		String name = jdbcUrl == null ? "" : jdbcUrl;

		// Strip any JDBC options: ";IFEXISTS=TRUE;DB_CLOSE_ON_EXIT=FALSE"
		int semiPos = name.indexOf(';');
		if (semiPos >= 0)
			name = name.substring(0, semiPos);

		// Get the LAST part of the URL/path, which is the DB Name
		name = name.replace('\\', '/');
		int slashPos = name.lastIndexOf('/');
		if (slashPos >= 0)
			name = name.substring(slashPos + 1);

		if (name.endsWith(".mv.db"))
			name = name.substring(0, name.length() - ".mv.db".length());

		// Only allow "safe" characters in the filename
		name = name.replaceAll("[^A-Za-z0-9._-]", "_");

		if (StringUtil.isNullOrBlank(name))
			name = "dsr";

		if (name.length() > 100)
			name = name.substring(0, 100);

		String ts   = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss"));
		String rand = String.format("%08x", _random.nextInt());

		return name + "_" + ts + "_tmp_" + rand + ".html";
	}

	private IDailySummaryReport createReport(HttpServletResponse resp, String jdbcUrl, String jdbcUser, String jdbcPass, boolean extractOnCollectorFirst)
	throws Exception
	{
//		if (StringUtil.isNullOrBlank(jdbcUrl))
//		{
//			String filename = "SYB_SEK_MXGT60_2020-10-01.mv.db";
//			
//			String H2DB_FILE_TEMPLATE = "jdbc:h2:file:${filename};IFEXISTS=TRUE";
//			String tmpUrl = H2DB_FILE_TEMPLATE.replace("${filename}", filename.replace(".mv.db", ""));
//
//			jdbcUrl = tmpUrl;
//		}
		// If it's a FILENAME, then see it as a H2 dbfile
		if (StringUtil.hasValue(jdbcUrl) && !jdbcUrl.startsWith("jdbc:"))
		{
			String filename = jdbcUrl;
			
			String H2DB_FILE_TEMPLATE = "jdbc:h2:file:${filename};IFEXISTS=TRUE";
			String tmpUrl = H2DB_FILE_TEMPLATE.replace("${filename}", filename.replace(".mv.db", ""));

			jdbcUrl = tmpUrl;
		}
		
		// Send progress (if we are connected with a Server Sent Event stream */
		if (resp.getContentType() != null && resp.getContentType().indexOf(TEXT_EVENT_STREAM) != -1)
		{
			Map<String, Object> params = new HashMap<>();
			params.put("state"       , State.BEFORE.toString());
			params.put("progressText", "Connecting to URL: " + jdbcUrl);
			params.put("percentDone" , 0);
			String json = new ObjectMapper().writeValueAsString(params);

			// Send "complete" message
			writeSseEvent(resp, "progress", json);			
		}
		
		DbxConnection conn = connect(jdbcUrl, jdbcUser, jdbcPass);
		
		MonRecordingInfo monRecordingInfo = PersistReader.getMonRecordingInfo(conn, null);
//		MonVersionInfo   monVersionInfo   = PersistReader.getMonVersionInfo(conn, null);

		String dbxCollector  = monRecordingInfo.getRecDbxAppName();
		String reportSrvName = monRecordingInfo.getDbmsServerName();

		// The current recording of a running collector: let the collector extract what it normally extracts at midnight (Backup History)
		if (extractOnCollectorFirst)
			extractOnCollectorBeforeReport(resp, conn, reportSrvName);

		System.getProperties().setProperty(DailySummaryReportFactory.PROPKEY_reportClassname, "com.dbxtune.pcs.report.DailySummaryReport" + dbxCollector);
		System.getProperties().setProperty(DailySummaryReportFactory.PROPKEY_senderClassname, "com.dbxtune.pcs.report.senders.ReportSenderNoOp");

		IDailySummaryReport report = DailySummaryReportFactory.createDailySummaryReport();
		if (report == null)
		{
//			System.out.println("Daily Summary Report: create did not pass a valid report instance, skipping report creation.");
//			return;
			throw new Exception("Daily Summary Report: create did not pass a valid report instance, skipping report creation.");
		}
		
		
		report.setConnection(conn);
		report.setServerName(reportSrvName);

//		if (_params._beginTimeHour > 0 || _params._beginTimeMinute > 0) report.setReportPeriodBeginTime(_params._beginTimeHour, _params._beginTimeMinute);
//		if (_params._endTimeHour   > 0 || _params._endTimeMinute   > 0) report.setReportPeriodEndTime  (_params._endTimeHour  , _params._endTimeMinute);

		// Initialize the Report, which also initialized the ReportSender
		report.init();

		return report;
	}

	/** How old the newest sample may be, for the recording to count as the collector's CURRENT recording */
	private static final long CURRENT_RECORDING_MAX_AGE_MS = 15 * 60 * 1000L;

	/** How long we wait for the collector's extraction before the report is created anyway (with the data already stored) */
	private static final long EXTRACT_WAIT_MAX_MS = 60 * 1000L;

	/**
	 * Before a manually created report: if the recording is the CURRENT recording of a collector that is running,
	 * ask the collector to run the extractions it normally does at midnight (today: BACKUP_HISTORY), and wait for them.
	 * <p>
	 * Never throws: a collector that is offline, an older recording, a collector that does not support it, or a timeout,
	 * just means the report is created with the data that is already stored.
	 */
	private void extractOnCollectorBeforeReport(HttpServletResponse resp, DbxConnection conn, String srvName)
	{
		ExtractionType type = ExtractionType.BACKUP_HISTORY;
		try
		{
			// Is this the current recording? (the collector writes to it now)
			String tabName = PersistWriterBase.getTableName(conn, null, PersistWriterBase.SESSION_SAMPLES, null, true);
			Timestamp lastSample = null;
			try (Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(conn.quotifySqlString("select max([SessionSampleTime]) from " + tabName)))
			{
				while (rs.next())
					lastSample = rs.getTimestamp(1);
			}
			if (lastSample == null || System.currentTimeMillis() - lastSample.getTime() > CURRENT_RECORDING_MAX_AGE_MS)
			{
				_logger.info("Manual DSR for '" + srvName + "': not the current recording (last sample " + lastSample + "), no extraction on the collector.");
				return;
			}

			// Find the collector's management endpoint (the info file the collector writes when it starts)
			String baseUrl = null;
			String auth    = null;
			for (String file : OverviewServlet.getInfoFilesDbxTune())
			{
				String fSrvName = new File(file).getName().split("\\.")[0];
				if ( ! fSrvName.equals(srvName) )
					continue;

				Configuration conf = new Configuration(file);
				String host = conf.getProperty   ("dbxtune.management.host", null); // propdoc:ignore: collector info file
				int    port = conf.getIntProperty("dbxtune.management.port", -1);   // propdoc:ignore: collector info file
				String info = conf.getProperty   ("dbxtune.management.info", null); // propdoc:ignore: collector info file
				if (host != null && port != -1)
					baseUrl = "http://" + host + ":" + port;
				if (StringUtil.hasValue(info))
				{
					try { auth = new ObjectMapper().readTree(info).path("authorization").asText(null); }
					catch (Exception ignore) {}
				}
				break;
			}
			if (baseUrl == null)
			{
				_logger.info("Manual DSR for '" + srvName + "': no running collector found (no info file with a management endpoint), no extraction on the collector.");
				return;
			}

			sendProgress(resp, "Extracting " + type + " on the collector for '" + srvName + "'...");

			HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
			String     url    = baseUrl + "/api/mgt/query-store?action=extract&type=" + type.name();

			HttpRequest.Builder post = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).POST(HttpRequest.BodyPublishers.noBody());
			if (StringUtil.hasValue(auth))
				post.header("Authorization", auth);

			HttpResponse<String> postResp = client.send(post.build(), HttpResponse.BodyHandlers.ofString());
			if (postResp.statusCode() != 200 && postResp.statusCode() != 409) // 409: already running, wait for it
			{
				// 400 'not-supported': this collector has no such extraction
				_logger.info("Manual DSR for '" + srvName + "': the collector did not start the " + type + " extraction (HTTP " + postResp.statusCode() + "): " + postResp.body());
				return;
			}

			// Wait for it
			String statusUrl = baseUrl + "/api/mgt/query-store?action=extractStatus&type=" + type.name();
			long   startTime = System.currentTimeMillis();
			while (System.currentTimeMillis() - startTime < EXTRACT_WAIT_MAX_MS)
			{
				Thread.sleep(1000);

				HttpRequest.Builder get = HttpRequest.newBuilder(URI.create(statusUrl)).timeout(Duration.ofSeconds(10)).GET();
				if (StringUtil.hasValue(auth))
					get.header("Authorization", auth);

				HttpResponse<String> getResp = client.send(get.build(), HttpResponse.BodyHandlers.ofString());
				if (getResp.statusCode() != 200)
					break;

				JsonNode status = new ObjectMapper().readTree(getResp.body());
				if ( ! status.path("running").asBoolean(false) )
				{
					_logger.info("Manual DSR for '" + srvName + "': the " + type + " extraction on the collector is done, status='" + status.path("lastStatus").asText("") + "'.");
					sendProgress(resp, "Extracting " + type + " on the collector: " + status.path("lastStatus").asText("done"));
					return;
				}
			}
			_logger.warn("Manual DSR for '" + srvName + "': the " + type + " extraction on the collector did not finish in " + (EXTRACT_WAIT_MAX_MS/1000) + " seconds. The report is created with the data stored so far.");
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
		}
		catch (Exception ex)
		{
			_logger.warn("Manual DSR for '" + srvName + "': problems running the " + type + " extraction on the collector, the report is created with the data stored so far. Caught: " + ex);
		}
	}

	/** Send a progress line (if we are connected with a Server Sent Event stream) */
	private void sendProgress(HttpServletResponse resp, String text)
	{
		if (resp.getContentType() == null || resp.getContentType().indexOf(TEXT_EVENT_STREAM) == -1)
			return;
		try
		{
			Map<String, Object> params = new HashMap<>();
			params.put("state"       , State.BEFORE.toString());
			params.put("progressText", text);
			params.put("percentDone" , 0);
			writeSseEvent(resp, "progress", new ObjectMapper().writeValueAsString(params));
		}
		catch (Exception ex)
		{
			_logger.debug("Problems sending a progress event: " + ex);
		}
	}

	/**
	 * Write a single server-sent event to the response stream for the given event and message.
	 * 
	 * @param resp     The response to write to
	 * @param event    The event to write
	 * @param data     The message data to include
	 * 
	 * @throws IOException  If an I/O error occurs
	 */
	protected void writeSseEvent(HttpServletResponse resp, String event, String data)
	throws IOException 
	{
		// get the writer to send text responses
		PrintWriter writer = resp.getWriter();

		// write the event type (make sure to include the double newline)
//		writer.write("event: " + event + "\n\n");
		writer.write("event: " + event + "\n");
//System.out.println("SSE-EVENT: " + event);

		// write the actual data
		// this could be simple text or could be JSON-encoded text that the client then decodes
		// NOTE: A 'data:' entry can NOT contain any new-lines, so a multi-line message must be written
		//       as several 'data:' entries (the browser joins them back together, using '\n')
		if (data == null)
			data = "";

		for (String line : data.split("\r\n|\r|\n", -1))
		{
			writer.write("data: " + line + "\n");
		}
		writer.write("\n");
//System.out.println("SSE-DATA: " + message);

		// flush the buffers to make sure the container sends the bytes
		writer.flush();
		resp.flushBuffer();
	}
}

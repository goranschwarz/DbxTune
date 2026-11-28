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
import java.lang.invoke.MethodHandles;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.ServletOutputStream;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.cleanup.DataDirectoryCleaner;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.central.pcs.objects.DbxCentralSessions;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.PlatformUtils;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.ObjectMapper;

public class AdminServlet extends HttpServlet
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static String getParameter(HttpServletRequest req, String name, String defaultVal)
	{
		String val = req.getParameter(name);
		if (val == null)
			val = defaultVal;
		return val;
	}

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
		out.println("Available commands: /admin?op=name<br>");
		
		out.println("<table border=1 cellpadding=1>");
		out.println("  <tr> <th> Operation Name            </th> <th> Description </th> </tr>");
		out.println("  <tr> <td> disableServer             </td> <td> Disable a DBMS Server from the system.    </td> </tr>");
		out.println("  <tr> <td> refreshCc                 </td> <td> Send a 'refresh' message to name=srvName  </td> </tr>");
		out.println("  <tr> <td> restartCc                 </td> <td> Send a 'restart' message to name=srvName  </td> </tr>");
		out.println("  <tr> <td> ddc|DataDirectoryCleaner  </td> <td> Execute a 'Data Directory Cleanup'.       </td> </tr>");
		out.println("</table>");
		out.println("");

		out.println("</body>");
		out.println("</html>");
		out.flush();
		
		out.close();
		return;
	}
	
	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		resp.setContentType("text/html");
		resp.setCharacterEncoding("UTF-8");
//		resp.setContentType("application/json");
//		resp.setCharacterEncoding("UTF-8");
		ServletOutputStream out = resp.getOutputStream();

		String inputOp   = req.getParameter("op");
		String inputName = req.getParameter("name");
		
		_logger.info("input: op = '" + inputOp + "'.");

		if (StringUtil.isNullOrBlank(inputOp))
			throw new ServletException("No input parameter named 'op'.");

		if ("help".equals(inputOp))
		{
			printHelp(out, null);
			return;
		}
		else if ("restartCc".equals(inputOp))
		{
			if (StringUtil.isNullOrBlank(inputName))
				throw new ServletException("No input parameter named 'name'.");

			// TODO: get management port for the CounterCollector Service, and send: http://localhost:8900/api/mgt/restart
			out.println("<html>");
			out.println("<body>");
			out.println("<h1>restartCc: -NOT-YET-IMMPLEMENTED-</h1>");
			out.println("</body>");
			out.println("</html>");
			out.flush();
			
			out.close();
			return;
		}
		else if ("DataDirectoryCleaner".equals(inputOp) || "ddc".equals(inputOp))
		{
			out.println("<html>");
			out.println("<body>");
			out.println(" - START: DataDirectoryCleaner<br>");
			out.flush();
			
			DataDirectoryCleaner t = new DataDirectoryCleaner();
			t.execute(null);

			out.println(" - END: DataDirectoryCleaner<br>");
			out.println("</body>");
			out.println("</html>");
			out.flush();
			
			out.close();
			return;
		}
		else if ("clearActiveAlarms".equals(inputOp))
		{
			if (StringUtil.isNullOrBlank(inputName))
				throw new ServletException("No input parameter named 'name'.");

			ActionObject ao = clearActiveAlarmsForServer(inputName);

			ObjectMapper om = Helper.createObjectMapper();
			String payload = om.writeValueAsString(ao);
			
			out.println(payload);
			
			out.flush();
			out.close();
			return;
		}
		else if ("DUMMY-SIMULATE-OutOfMemoryError".equals(inputOp))
		{
			throw new RuntimeException("DUMMY-SIMULATE-OutOfMemoryError");
		}
		else 
		{
			printHelp(out, "No operation named '" + inputOp + "'.");
			return;
			//throw new ServletException("No operation named '"+inputOp+"'.");
		}
	}


	/**
	 * Enable or Disable a Server<br>
	 * @param name
	 * 
	 * @return A ActionObject that can be converted to a JSON object with what we have done
	 */
	private ActionObject enableOrDisableManagedServer(String name, boolean disable)
	{
		ActionObject ao = new ActionObject();

		CentralPersistReader reader = CentralPersistReader.getInstance();

		// DISABLE
		if (disable)
		{
			try
			{
				reader.sessionStatusSet(name, DbxCentralSessions.ST_DISABLED);
				ao.add("DISABLE", new ActionType(ActionStatus.SUCCESS, "Disabled server '" + name + "'."));
			} 
			catch (SQLException e) 
			{
				ao.add("DISABLE", new ActionType(ActionStatus.FAIL, "Problems Disabling server '" + name + "'. Caught: " + e));
			}
		}
		else
		{
			try
			{
				reader.sessionStatusUnSet(name, DbxCentralSessions.ST_DISABLED);
				ao.add("ENABLE", new ActionType(ActionStatus.SUCCESS, "Enable server '" + name + "'."));
			} 
			catch (SQLException e) 
			{
				ao.add("ENABLE", new ActionType(ActionStatus.FAIL, "Problems Enabling server '" + name + "'. Caught: " + e));
			}
		}

		return ao;
	}
	
	
	
	/**
	 * Clear Active Alarms for a Specific Server in DbxCentral<br>
	 * @param name
	 * 
	 * @return A ActionObject that can be converted to a JSON object with what we have done
	 */
	private ActionObject clearActiveAlarmsForServer(String name)
	{
		ActionObject ao = new ActionObject();

		CentralPersistReader reader = CentralPersistReader.getInstance();

		try
		{
			int rowsDeleted = reader.clearAlarmsAllActive(name);
			ao.add("REMOVE-ACTIVE-ALARMS", new ActionType(ActionStatus.SUCCESS, "Removed " + rowsDeleted + " Active Alarm(s) for server '" + name + "'."));
		} 
		catch (SQLException e) 
		{
			ao.add("REMOVE-ACTIVE-ALARMS", new ActionType(ActionStatus.FAIL, "Problems removing Active Alarm(s) for server '" + name + "'. Caught: " + e));
		}

		return ao;
	}
	
	
	
	
	
	
	/** kill the collector (pid from its info file), also used by ServerAdminServlet */
	static int stopCollector(String serverName)
	throws Exception
	{
		String directory = DbxTuneCentral.getAppInfoDir();

		// Check if the file exists
		File f = new File(directory + "/" + serverName + ".dbxtune");
		if ( ! f.exists() )
			throw new Exception("The controller file '" + f.getAbsolutePath() + "' didn't exists, so the PID is unknown");

		// Read the file
		Configuration conf = new Configuration(f.getAbsolutePath());
		conf.load();
		
		// Get the PID
		int pid = conf.getIntProperty("dbxtune.pid", -1);
		if (pid == -1)
			throw new Exception("Can't find a PID ");
		
		// Possibly if we want to check that it runs on same server
//		String tcpPort = conf.getProperty("pcs.h2.tcp.url", null);

		// KILL the PID
		//throw new Exception("stopCollector() -- Not yet implemented.");
		
		List<String> cmd = new ArrayList<>();
//		String cmd = "kill " + pid;
		if (PlatformUtils.isWindows())
		{
			cmd.add("taskkill");
			cmd.add("/F");
			cmd.add("/PID");
			cmd.add(pid + "");
		}
		else
		{
			cmd.add("kill");
			cmd.add(pid + "");
		}
			

		Process process = new ProcessBuilder(cmd).start();
		int exitCode = process.waitFor();

		if (exitCode != 0)
			throw new Exception("Expected return code 0 when issuing command '" + cmd + "'. Actual return code was " + exitCode);
		
		return pid;
	}

	public enum ActionStatus
	{
		SUCCESS,
		FAIL
	};
	@JsonPropertyOrder(value = {"status", "message"}, alphabetic = true)
	public static class ActionType
	{
		private ActionStatus _status;
		private String       _message;
		
		public String getStatus() { return _status.toString(); }
		public String getMessage() { return _message; }

		ActionType(ActionStatus status, String message) 
		{
			_status  = status;
			_message = message;
		}
	};
	/**
	 * Object to hold actions that was made during
	 */
	private static class ActionObject
	{
		private Map<String, ActionType> _map = new LinkedHashMap<>();

		public void add(String action, ActionType status)
		{
			_map.put(action, status);
		}
		
		public Map<String, ActionType> getActions()
		{
			return _map;
		}
	}
}

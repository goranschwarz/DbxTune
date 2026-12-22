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
package com.dbxtune.mgt.controllers;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.dbxtune.CounterController;
import com.dbxtune.Version;
import com.dbxtune.pcs.OfflineRecording;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The GUI's local web server: answers the few calls the web pages make to DbxCentral itself, so the pages
 * (Top SQL Explorer, the plan viewers) work without DbxCentral. Mapped to:
 * <ul>
 *   <li>{@code /login-check}: "logged in" as the OS user, plus {@code localMode} (the pages hide DbxCentral-only links)</li>
 *   <li>{@code /api/sessions}: one server, the one this GUI monitors</li>
 *   <li>{@code /api/graphs}: no graphs (the Server Load card needs DbxCentral's graph data)</li>
 *   <li>{@code /api/llm/config}: LLM/AI Advice is off (its settings live in DbxCentral)</li>
 *   <li>{@code /api/login/config}, {@code /api/login/providers}: no login options (asked by the login modal of the plan viewers)</li>
 * </ul>
 */
public class LocalModeServlet
extends HttpServlet
{
	private static final long serialVersionUID = 1L;

	@Override
	protected void doGet(HttpServletRequest request, HttpServletResponse response)
	throws ServletException, IOException
	{
		String path = request.getServletPath();

		Object result;

		if ("/login-check".equals(path))
		{
			String user = System.getProperty("user.name", "local");

			Map<String, Object> m = new LinkedHashMap<>();
			m.put("isLoggedIn"   , true);
			m.put("asUserName"   , user);
			m.put("displayName"  , user + " (" + Version.getAppName() + " local)");
			m.put("isAdmin"      , false);
			m.put("localMode"    , true);
			m.put("appName"      , Version.getAppName());
			m.put("serverName"   , getServerName());
			m.put("recordingMode", PersistentCounterHandler.hasInstance() ? "live" : OfflineRecording.getInstance() != null ? "offline" : "none");
			result = m;

			// as DbxCentral's LoginCheckServlet: the JavaScript does JSON.parse() on the text
			response.setContentType("text/html;charset=UTF-8");
			response.getWriter().print(new ObjectMapper().writeValueAsString(result));
			return;
		}
		else if ("/api/sessions".equals(path))
		{
			List<Map<String, Object>> list = new ArrayList<>();
			String srvName = getServerName();
			if (StringUtil.hasValue(srvName))
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("serverName"   , srvName);
				m.put("productString", Version.getAppName());
				list.add(m);
			}
			result = list;
		}
		else if ("/api/graphs".equals(path))
		{
			result = new ArrayList<>();
		}
		else if ("/api/llm/config".equals(path))
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("enabled", false);
			result = m;
		}
		else if ("/api/login/config".equals(path))
		{
			// the login modal (loaded by the plan viewer pages): no login options here, the access token is the login
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("mandatory"      , false);
			m.put("requireApproval", false);
			m.put("oauthEnabled"   , false);
			result = m;
		}
		else if ("/api/login/providers".equals(path))
		{
			result = new ArrayList<>();
		}
		else
		{
			response.sendError(HttpServletResponse.SC_NOT_FOUND);
			return;
		}

		response.setContentType("application/json;charset=UTF-8");
		response.setHeader("Cache-Control", "no-store");
		new ObjectMapper().writeValue(response.getOutputStream(), result);
	}

	/** Name of the server the GUI monitors (null until the first sample), or the one in the recording opened offline */
	private static String getServerName()
	{
		if ( ! PersistentCounterHandler.hasInstance() && OfflineRecording.getInstance() != null )
			return OfflineRecording.getInstance().getServerName();
		if ( ! CounterController.hasInstance() )
			return null;
		return CounterController.getInstance().getServerName();
	}
}

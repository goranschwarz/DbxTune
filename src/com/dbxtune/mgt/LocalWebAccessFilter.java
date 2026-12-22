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
package com.dbxtune.mgt;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.lang3.RandomStringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.Version;

/**
 * Access check of the GUI's local web server (Top SQL Explorer etc. in the browser, without DbxCentral).
 * <p>
 * A request is let through when it has the cookie {@value #COOKIE_NAME} with the access token, or the header
 * {@code Authorization: Bearer <access token>}. The token is made when the GUI starts the web server, lives in memory
 * only, and is valid until the GUI exits.
 * <p>
 * {@code /local-login} gives the cookie:
 * <ul>
 *   <li>{@code GET /local-login?t=<code>}: a one-time code (from the GUI's menu: valid once, for 10 minutes)</li>
 *   <li>{@code GET /local-login}: a small page where the access token is pasted; {@code POST /local-login} checks it</li>
 * </ul>
 */
public class LocalWebAccessFilter
implements Filter
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String COOKIE_NAME = "dbxtune_local";

	/** How long a one-time login code is valid */
	private static final long LOGIN_CODE_VALID_MS = 10 * 60 * 1000;

	/** The access token: valid until the GUI exits. Made at class load, never written anywhere */
	private static final String _accessToken = RandomStringUtils.secure().nextAlphanumeric(32);

	/** One-time login codes and when they expire */
	private static final Map<String, Long> _loginCodes = new ConcurrentHashMap<>();

	/** The access token (shown in the GUI, so it can be typed into a browser on another machine) */
	public static String getAccessToken()
	{
		return _accessToken;
	}

	/** A new one-time login code: {@code /local-login?t=<code>} sets the cookie and goes to the page */
	public static String newLoginCode()
	{
		long now = System.currentTimeMillis();
		for (Iterator<Map.Entry<String, Long>> it = _loginCodes.entrySet().iterator(); it.hasNext(); )
		{
			if (it.next().getValue() < now)
				it.remove();
		}

		String code = RandomStringUtils.secure().nextAlphanumeric(24);
		_loginCodes.put(code, now + LOGIN_CODE_VALID_MS);
		return code;
	}

	@Override
	public void init(FilterConfig filterConfig)
	{
	}

	@Override
	public void destroy()
	{
	}

	@Override
	public void doFilter(ServletRequest req, ServletResponse resp, FilterChain chain)
	throws IOException, ServletException
	{
		HttpServletRequest  request  = (HttpServletRequest)  req;
		HttpServletResponse response = (HttpServletResponse) resp;

		String path = request.getRequestURI();

		//---------------------------------------
		// /local-login: one-time code, or the token page
		//---------------------------------------
		if ("/local-login".equals(path))
		{
			String next = request.getParameter("next");
			if (next == null || !next.startsWith("/") || next.startsWith("//"))
				next = "/top-sql.html";

			String code  = request.getParameter("t");
			String token = "POST".equals(request.getMethod()) ? request.getParameter("token") : null;

			boolean ok = false;
			if (code != null)
			{
				Long expires = _loginCodes.remove(code); // once only
				ok = expires != null && expires >= System.currentTimeMillis();
			}
			else if (token != null)
			{
				ok = secretEquals(_accessToken, token.trim());
			}

			if (ok)
			{
				_logger.info("Local web server: browser logged in from '" + request.getRemoteAddr() + "'.");

				// Written as a header: Servlet 3.1's Cookie has no SameSite (the token is alphanumeric, no quoting needed)
				response.addHeader("Set-Cookie", COOKIE_NAME + "=" + _accessToken + "; Path=/; HttpOnly; SameSite=Strict");

				response.sendRedirect(next);
				return;
			}

			if (code != null || token != null)
				_logger.warn("Local web server: a failed login from '" + request.getRemoteAddr() + "' (" + (code != null ? "expired or used link" : "wrong access token") + ").");

			writeLoginPage(response, next, code != null ? "This link was already used or has expired." : token != null ? "Wrong access token." : null);
			return;
		}

		//---------------------------------------
		// Everything else: cookie or Bearer token
		//---------------------------------------
		boolean ok = false;

		Cookie[] cookies = request.getCookies();
		if (cookies != null)
		{
			for (Cookie c : cookies)
			{
				if (COOKIE_NAME.equals(c.getName()) && secretEquals(_accessToken, c.getValue()))
					ok = true;
			}
		}

		String authHeader = request.getHeader("Authorization");
		if (!ok && authHeader != null && authHeader.startsWith("Bearer "))
			ok = secretEquals(_accessToken, authHeader.substring("Bearer ".length()).trim());

		if (ok)
		{
			chain.doFilter(req, resp);
			return;
		}

		// Not allowed: the API gets a JSON 401, a page goes to the login page
		if (path.startsWith("/api/") || "/login-check".equals(path))
		{
			response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
			response.setContentType("application/json;charset=UTF-8");
			response.getWriter().println("{\"error\":\"not-authorized\",\"message\":\"Open the page from the " + Version.getAppName() + " menu, or log in with the access token at /local-login\"}");
			return;
		}

		String query = request.getQueryString();
		String next  = path + (query == null ? "" : "?" + query);
		response.sendRedirect("/local-login?next=" + java.net.URLEncoder.encode(next, "UTF-8"));
	}

	private static void writeLoginPage(HttpServletResponse response, String next, String error)
	throws IOException
	{
		response.setStatus(error == null ? HttpServletResponse.SC_OK : HttpServletResponse.SC_UNAUTHORIZED);
		response.setContentType("text/html;charset=UTF-8");
		response.setHeader("Cache-Control", "no-store");

		String app = Version.getAppName();
		PrintWriter out = response.getWriter();
		out.println("<!DOCTYPE html>");
		out.println("<html><head><meta charset='utf-8'><title>" + app + " - local web</title>");
		out.println("<style>");
		out.println("body { font-family: system-ui, Segoe UI, Arial, sans-serif; background: #f4f5f7; margin: 0; }");
		out.println(".box { max-width: 460px; margin: 12vh auto; background: #fff; border: 1px solid #ddd; border-radius: 8px; padding: 24px 28px; }");
		out.println("h1 { font-size: 20px; margin: 0 0 12px 0; }");
		out.println("p { color: #444; font-size: 14px; line-height: 1.45; }");
		out.println("input[type=password] { width: 100%; box-sizing: border-box; padding: 8px; font-size: 14px; margin: 6px 0 14px 0; }");
		out.println("button { padding: 8px 18px; font-size: 14px; }");
		out.println(".err { color: #b02a37; font-weight: 600; }");
		out.println("</style></head><body><div class='box'>");
		out.println("<h1>" + app + " - local web</h1>");
		if (error != null)
			out.println("<p class='err'>" + error + "</p>");
		out.println("<p>Open the page from " + app + " (<i>Tools &rarr; Top SQL Explorer (in browser)</i>), or paste the access token shown in "
				+ app + " (<i>Tools &rarr; Web server address and token</i>).</p>");
		out.println("<form method='post' action='/local-login'>");
		out.println("<input type='hidden' name='next' value='" + escapeHtml(next) + "'>");
		out.println("<label for='token'>Access token</label>");
		out.println("<input type='password' id='token' name='token' autocomplete='off' autofocus>");
		out.println("<button type='submit'>Log in</button>");
		out.println("</form></div></body></html>");
	}

	private static String escapeHtml(String s)
	{
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;").replace("\"", "&quot;");
	}

	/** Constant-time compare (no timing hints about the token) */
	private static boolean secretEquals(String expected, String given)
	{
		if (expected == null || given == null)
			return false;
		return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
	}
}

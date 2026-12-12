/*******************************************************************************
 * Copyright (C) 2010-2025 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is a family of sub-products *Tune, hence the Dbx
 * Here are some of the tools: AseTune, IqTune, RsTune, RaxTune, HanaTune,
 *          SqlServerTune, PostgresTune, MySqlTune, DbxTunePcsCorrelate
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

import java.io.IOException;
import java.io.StringReader;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CmSettingsHelper.InputValidator;
import com.dbxtune.cm.CmSettingsHelper.ValidationException;
import com.dbxtune.utils.propdoc.PropertyCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Checks the values of a config file, for the Config Files editor (admin only: it is under /admin/).<br>
 * <code>POST /admin/property-validate {"tool":"ase", "text":"..."}</code> -&gt; <code>[{"line":12, "key":"x", "value":"y", "error":"..."}]</code> (line from 0)
 * <p>
 * The values are read as the collectors read them (java.util.Properties: escapes such as <code>\\d</code>, continuation lines),
 * and checked with the collectors' own checks: the data type ({@link CmSettingsHelper.InputValidatorBasic}) and the setting's
 * validator from the property dictionary (RegExpInputValidator, UrlInputValidator, CronTimeRangeInputValidator, ...).
 * Not checked: unknown keys (the editor marks those), empty values, <code>USE_DEFAULT:</code> and <code>${VAR}</code> values.
 */
public class PropertyValidateServlet
extends HttpServlet
{
	private static final long   serialVersionUID = 1L;
	private static final Logger _logger          = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String PATH = "/admin/property-validate";

	private static final int MAX_TEXT_LENGTH = 8 * 1024 * 1024;

	/** validator class name -&gt; an instance (empty: it can not be created here, for example it needs its alarm writer) */
	private static final Map<String, Optional<InputValidator>> _validators = new ConcurrentHashMap<>();

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		ObjectMapper om = new ObjectMapper();
		JsonNode body = om.readTree(req.getReader());
		String tool = body.path("tool").asText("");
		String text = body.path("text").asText("");
		if (text.length() > MAX_TEXT_LENGTH)
		{
			resp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "The text is larger than " + MAX_TEXT_LENGTH + " characters.");
			return;
		}
		resp.setCharacterEncoding("UTF-8");
		resp.setContentType("application/json");
		om.writeValue(resp.getWriter(), validate(text, tool.isEmpty() ? null : tool));
	}

	/** The values in a config file text that the collector would not accept: [{line (from 0), key, value, error}] */
	public static List<Map<String, Object>> validate(String text, String tool)
	{
		PropertyCatalog pc = PropertyCatalog.getInstance();
		List<Map<String, Object>> problems = new ArrayList<>();
		String[] lines = text.split("\r?\n", -1);
		for (int i = 0; i < lines.length; i++)
		{
			int    start   = i;
			String trimmed = lines[i].trim();
			if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!"))
				continue;

			// A logical line: the lines that end with an odd number of '\' continue on the next line
			StringBuilder logical = new StringBuilder(lines[i]);
			while (endsWithContinuation(lines[i]) && i + 1 < lines.length)
				logical.append('\n').append(lines[++i]);

			Properties p = new Properties();
			try { p.load(new StringReader(logical.toString())); }
			catch (IOException | IllegalArgumentException ex) { continue; }   // a malformed \\uXXXX: not a value we can check
			if (p.size() != 1)
				continue;

			String key   = p.stringPropertyNames().iterator().next();
			String value = p.getProperty(key);
			String error = check(pc.lookupAnyLevel(key, tool), key, value);
			if (error != null)
			{
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("line",  start);
				m.put("key",   key);
				m.put("value", value);
				m.put("error", error);
				problems.add(m);
			}
		}
		return problems;
	}

	/** null = OK (or not checked), otherwise what the collector would say about the value */
	static String check(PropertyCatalog.Entry e, String key, String value)
	{
		if (e == null)
			return null;
		String val = value.trim();   // as Configuration.getProperty()
		if (val.isEmpty() || val.startsWith("USE_DEFAULT") || val.contains("${"))
			return null;

		Class<?> type = typeClass(e.type);
		try
		{
			CmSettingsHelper sh = new CmSettingsHelper(key, type == null ? String.class : type, val, null);
			if (type != null)
				new CmSettingsHelper.InputValidatorBasic().isValid(sh, val);
			InputValidator validator = validator(e.validator);
			if (validator != null)
				validator.isValid(sh, val);
			return null;
		}
		catch (ValidationException ex)
		{
			return ex.getMessage();
		}
		catch (RuntimeException ex)
		{
			// The check itself failed: do not blame the value
			_logger.debug("Checking the value of '" + key + "' with '" + e.validator + "' failed: " + ex, ex);
			return null;
		}
	}

	/** true if the line ends with an odd number of '\' (the value continues on the next line) */
	private static boolean endsWithContinuation(String line)
	{
		int n = 0;
		for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--)
			n++;
		return n % 2 == 1;
	}

	/** The dictionary's type ("int", "Integer", "java.lang.Double", ...) as the class InputValidatorBasic checks, null = not checked */
	private static Class<?> typeClass(String type)
	{
		if (type == null)
			return null;
		switch (type.replace("java.lang.", ""))
		{
			case "int":     case "Integer": return Integer.class;
			case "long":    case "Long":    return Long.class;
			case "double":  case "Double":  return Double.class;
			case "float":   case "Float":   return Float.class;
			case "short":   case "Short":   return Short.class;
			case "boolean": case "Boolean": return Boolean.class;
			default:                        return null;
		}
	}

	/** An instance of the validator class (a no-argument constructor), null if there is none or it can not be created */
	private static InputValidator validator(String className)
	{
		if (className == null)
			return null;
		return _validators.computeIfAbsent(className, cn ->
		{
			try
			{
				Class<?> clazz = Class.forName(cn);
				if ( ! InputValidator.class.isAssignableFrom(clazz) )
					return Optional.empty();
				Constructor<?> ctor = clazz.getDeclaredConstructor();
				ctor.setAccessible(true);   // some are private nested classes (AlarmWriterToSyslog)
				return Optional.of((InputValidator) ctor.newInstance());
			}
			catch (ReflectiveOperationException | LinkageError | RuntimeException ex)
			{
				_logger.debug("The value validator '" + cn + "' can not be created here (it is skipped): " + ex);
				return Optional.empty();
			}
		}).orElse(null);
	}
}

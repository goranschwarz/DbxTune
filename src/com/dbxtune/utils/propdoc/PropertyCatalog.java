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
package com.dbxtune.utils.propdoc;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.invoke.MethodHandles;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The property dictionary: what a property key means.
 * <p>
 * Read once (lazily) from the class path:
 * <ul>
 *   <li><code>META-INF/dbxtune/propdoc.jsonl</code> - written by javac from the {@link PropDoc} annotations (PropDocProcessor)</li>
 *   <li><code>com/dbxtune/utils/propdoc/propdoc_cm.jsonl</code> - the CM / AlarmWriter / ... options (CmSettingsHelper), collected with <code>--propCatalogNoGui</code></li>
 *   <li><code>com/dbxtune/utils/propdoc/propdoc_since.properties</code> - the date each key first showed up (from the git history)</li>
 * </ul>
 * A key can be looked up exactly, or match a pattern entry (<code>&lt;CM_NAME&gt;.postponeTime</code>).
 * A key can have one entry per tool (ase, sqlserver, ...), when the text differs between tools.
 * <p>
 * Entries with level INTERNAL or UI_STATE are kept (so the coverage report knows them), but {@link #lookup(String, String)} never returns them.
 */
public class PropertyCatalog
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public static final String RES_PROPDOC = "META-INF/dbxtune/propdoc.jsonl";
	public static final String RES_CM      = "com/dbxtune/utils/propdoc/propdoc_cm.jsonl";
	public static final String RES_SINCE   = "com/dbxtune/utils/propdoc/propdoc_since.properties";

	/** The collector tools (DbxCentral is "central") */
	private static final String[] TOOLS = { "ase", "sqlserver", "postgres", "oracle", "mysql", "db2", "hana", "iq", "rs", "rax" };

	/** A "tool" for every collector, but not DbxCentral: a key only the collectors read (written by PropDocProcessor / PropCatalogHarvest) */
	public static final String COLLECTORS = "collectors";
	/** DbxCentral's tool name */
	public static final String CENTRAL    = "central";

	/** One described key (or key pattern), for one or more tools */
	public static class Entry
	{
		public String       key;
		public String       level = "PUBLIC";
		public String       kind  = "PROPERTY";
		public Set<String>  tools = new LinkedHashSet<>(); // empty = all tools (DbxCentral too), "collectors" = all collector tools
		public String       desc;
		public String       type;
		public String       defaultValue;
		public boolean      sensitive;
		public String       unit;
		public String       since;
		public boolean      restartRequired;
		public List<String> related = new ArrayList<>();
		/** An old key, still read (replacedBy: the key to use instead, null = none) */
		public boolean      deprecated;
		public String       replacedBy;
		public String       src;
		public String       validator;   // the class that checks a value (CmSettingsHelper.RegExpInputValidator, ...), null = only the type
		/** A PROPKEY_ constant without a @PropDoc (listed by the processor: INTERNAL, but its default is known) */
		public boolean      undocumented;

		Pattern _pattern; // null when the key has no <PLACEHOLDER>

		public boolean isPattern()  { return _pattern != null; }
		public boolean isVisible()  { return "PUBLIC".equals(level) || "ADVANCED".equals(level); }
		public boolean isForTool(String tool) { return tools.isEmpty() || tool == null || tools.contains(tool) || isForCollectorTool(tool); }
		/** "collectors" and a collector tool (not DbxCentral) */
		boolean isForCollectorTool(String tool) { return tool != null && ! CENTRAL.equals(tool) && tools.contains(COLLECTORS); }
		/** A default Configuration may use: a property, from a DEFAULT_ constant (src = class name) or a CM option (src = "CM:...") */
		public boolean hasConfigDefault()
		{
			return defaultValue != null && "PROPERTY".equals(kind) && src != null && (src.startsWith("com.") || src.startsWith("CM:"));
		}

		/** A map for JSON output (only what the UI needs) */
		public Map<String, Object> toMap()
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("key", key);
			m.put("level", level);
			if ( ! "PROPERTY".equals(kind) ) m.put("kind", kind);
			if ( ! tools.isEmpty() )         m.put("tools", tools);
			m.put("desc", desc);
			if (type         != null) m.put("type", type);
			if (validator    != null) m.put("check", validator.replaceAll(".*[.$]", "").replace("InputValidator", "").replace("Validator", ""));   // RegExp, Url, Json, CronTimeRange, ...
			if (defaultValue != null && ! sensitive) m.put("default", defaultValue); // a secret's default is not shown
			if (sensitive)            m.put("sensitive", true);
			if (unit         != null) m.put("unit", unit);
			if (since        != null) m.put("since", since);
			if (restartRequired)      m.put("restartRequired", true);
			if ( ! related.isEmpty() ) m.put("related", related);
			if (deprecated)           m.put("deprecated", true);
			if (replacedBy   != null) m.put("replacedBy", replacedBy);
			return m;
		}
	}

	private static PropertyCatalog _instance;

	/** The catalog read from the class path (read at first call) */
	public static synchronized PropertyCatalog getInstance()
	{
		if (_instance == null)
		{
			PropertyCatalog pc = new PropertyCatalog();
			pc.loadFromClassPath();
			_instance = pc;
		}
		return _instance;
	}

	/** exact key -> entries (one per tool group) */
	private final Map<String, List<Entry>> _exact   = new LinkedHashMap<>();
	/** pattern entries, the most specific (longest literal part) first */
	private final List<Entry>              _patterns = new ArrayList<>();
	/** The Counter Models of the tools (kind CM, key = the CM name, desc = its display name): not keys, kept apart from them */
	private final List<Entry>              _cms      = new ArrayList<>();
	/** class name -> its class level @PropDoc */
	private final Map<String, Entry>       _classDocs = new LinkedHashMap<>();
	/** The key of a class level @PropDoc line */
	public static final String CLASS_KEY_PREFIX = "#class#";

	/** key -> date (YYYY-MM-DD) */
	private final Properties               _since   = new Properties();

	/** For tests: an empty catalog, filled with {@link #addJsonLine(String)} */
	public PropertyCatalog()
	{
	}

	private void loadFromClassPath()
	{
		ClassLoader cl = PropertyCatalog.class.getClassLoader();
		long startTime = System.currentTimeMillis();
		try
		{
			try (InputStream is = cl.getResourceAsStream(RES_SINCE))
			{
				if (is != null)
					_since.load(is);
			}
			// The CM options first: a @PropDoc text for the same key and tool replaces it
			readLines(cl, RES_CM);
			readLines(cl, RES_PROPDOC);
		}
		catch (IOException ex)
		{
			_logger.warn("Problems reading the property catalog. Caught: " + ex);
		}
		_logger.info("Property catalog: " + size() + " entries read in " + (System.currentTimeMillis() - startTime) + " ms.");
	}

	private void readLines(ClassLoader cl, String res)
	throws IOException
	{
		Enumeration<URL> urls = cl.getResources(res);
		while (urls.hasMoreElements())
		{
			URL url = urls.nextElement();
			try (BufferedReader br = new BufferedReader(new InputStreamReader(url.openStream(), StandardCharsets.UTF_8)))
			{
				String line;
				while ((line = br.readLine()) != null)
				{
					if ( ! line.trim().isEmpty() )
						addJsonLine(line);
				}
			}
		}
	}

	private static final ObjectMapper _om = new ObjectMapper();

	/** Add one entry (a line in the propdoc.jsonl format) */
	public void addJsonLine(String line)
	{
		try
		{
			JsonNode n = _om.readTree(line);
			Entry e = new Entry();
			// A CM name line from the harvest: {"cm":"CmXxx","tools":[...],"desc":"display name"}
			if (n.has("cm"))
			{
				e.key   = text(n, "cm");
				e.kind  = "CM";
				e.level = "INTERNAL";
				e.desc  = text(n, "desc");
				for (JsonNode t : n.path("tools")) e.tools.add(t.asText());
				_cms.add(e);
				return;
			}
			e.key             = text(n, "key");
			e.level           = n.has("level") ? text(n, "level") : "PUBLIC";
			e.kind            = n.has("kind")  ? text(n, "kind")  : "PROPERTY";
			e.desc            = text(n, "desc");
			e.type            = text(n, "type");
			e.validator       = text(n, "validator");
			e.defaultValue    = text(n, "default");
			e.sensitive       = n.path("sensitive").asBoolean(false) || isSecretKeyName(e.key); // the harvested writer settings have no 'sensitive'
			e.unit            = text(n, "unit");
			e.since           = text(n, "since");
			e.restartRequired = n.path("restartRequired").asBoolean(false);
			e.deprecated      = n.path("deprecated").asBoolean(false);
			e.replacedBy      = text(n, "replacedBy");
			e.src             = text(n, "src");
			e.undocumented    = n.path("undocumented").asBoolean(false);
			for (JsonNode t : n.path("tools"))   e.tools  .add(t.asText());
			for (JsonNode r : n.path("related")) e.related.add(r.asText());
			add(e);
		}
		catch (IOException ex)
		{
			_logger.warn("Property catalog: skipping a bad line '" + line + "'. Caught: " + ex);
		}
	}

	private static String text(JsonNode n, String field)
	{
		JsonNode v = n.get(field);
		return (v == null || v.isNull()) ? null : v.asText();
	}

	// The last part of a property key (after the last '.') that holds a secret. Only the END of it: 'maxTokens' and
	// 'PasswordExpiresInDays' are not secrets.
	private static final Pattern SECRET_KEY_END = Pattern.compile("(?i).*(password|passwd|pwd|secret|apikey|api_key|apitoken|token|bearer|basic|privatekey|accesskey|authorization|extraheaders)");
	// An extra HTTP header of a REST/Slack alarm writer or an HTTP/InfluxDB persist writer: 'xxx.header.1' = 'Authorization: Bearer ...'
	private static final Pattern HEADER_KEY_END = Pattern.compile("(?i).*\\.header\\.[0-9]+");

	/**
	 * Is this property key a secret (password, API key, token, client secret, ...)? The catalog's 'sensitive' (also for a
	 * key that matches a pattern, like <code>DbxCentral.llm.&lt;PROVIDER&gt;.apiKey</code>) or the name: see {@link #isSecretKeyName(String)}.
	 */
	public static boolean isSecretKey(String key)
	{
		if (isSecretKeyName(key))
			return true;
		Entry e = getInstance().lookupAnyLevel(key, null);
		return e != null && e.sensitive;
	}

	/**
	 * Is this property key a secret by its name? Only the end of the key's last part is checked: 'mail.smtp.password' and
	 * 'DbxCentral.llm.foundry.clientSecret' are, 'maxTokens' is not. An extra HTTP header ('AlarmWriterToRest.header.1') is
	 * too: it is how an 'Authorization: ...' header is configured.
	 */
	public static boolean isSecretKeyName(String key)
	{
		if (key == null)
			return false;
		return SECRET_KEY_END.matcher(key.substring(key.lastIndexOf('.') + 1)).matches() || isHttpHeaderKey(key);
	}

	/** An extra HTTP header: 'xxx.header.1' (the value is 'Name: value') */
	public static boolean isHttpHeaderKey(String key)
	{
		return key != null && HEADER_KEY_END.matcher(key).matches();
	}

	/** A name part in a key: &lt;CM_NAME&gt; or {CLASSNAME} (the PCS writers use {KEY} and {CLASSNAME}) */
	private static final Pattern PLACEHOLDER = Pattern.compile("<[A-Za-z_]+>|\\{[A-Za-z_]+\\}");

	/** Add an entry; an existing entry for the same key and the same tools is replaced */
	public void add(Entry e)
	{
		if (e.key == null || e.key.isEmpty())
			return;

		// A class level @PropDoc ("#class#com.dbxtune.xxx"): for the coverage report
		if (e.key.startsWith(CLASS_KEY_PREFIX))
		{
			_classDocs.put(e.key.substring(CLASS_KEY_PREFIX.length()), e);
			return;
		}

		if (PLACEHOLDER.matcher(e.key).find())
		{
			e._pattern = toPattern(e.key);
			_patterns.removeIf(x -> x.key.equals(e.key) && x.tools.equals(e.tools));
			_patterns.add(e);
			_patterns.sort((a, b) -> Integer.compare(literalLength(b.key), literalLength(a.key)));
		}
		else
		{
			List<Entry> list = _exact.computeIfAbsent(e.key, k -> new ArrayList<>());
			// An undocumented line never replaces a described entry (a harvested CM text, or a @PropDoc in another class)
			if (e.undocumented && list.stream().anyMatch(x -> x.tools.equals(e.tools) && ! x.undocumented))
				return;
			list.removeIf(x -> x.tools.equals(e.tools));
			list.add(e);
		}
	}

	/** "&lt;CM_NAME&gt;.postponeTime" -> regex "[^.]+\.postponeTime" (a placeholder never spans a dot, except the last one) */
	static Pattern toPattern(String key)
	{
		StringBuilder sb = new StringBuilder();
		Matcher m = PLACEHOLDER.matcher(key);
		int last = 0;
		while (m.find())
		{
			sb.append(Pattern.quote(key.substring(last, m.start())));
			// the placeholder at the very end may hold dots (a column name, a file name, ...)
			sb.append(m.end() == key.length() ? ".+" : "[^.]+");
			last = m.end();
		}
		sb.append(Pattern.quote(key.substring(last)));
		return Pattern.compile(sb.toString());
	}

	private static int literalLength(String key)
	{
		return PLACEHOLDER.matcher(key).replaceAll("").length();
	}

	/**
	 * What does this key mean?
	 *
	 * @param key   The property key, as it is written in the .conf file
	 * @param tool  ase, sqlserver, postgres, ..., central (null = any tool)
	 * @return The entry, or null if the key is unknown (or INTERNAL / UI_STATE)
	 */
	public Entry lookup(String key, String tool)
	{
		Entry e = lookupAnyLevel(key, tool);
		return (e != null && e.isVisible()) ? e : null;
	}

	/** Same as {@link #lookup(String, String)}, but also INTERNAL and UI_STATE entries (for the coverage report) */
	public Entry lookupAnyLevel(String key, String tool)
	{
		if (key == null)
			return null;

		Entry e = bestForTool(_exact.get(key), tool);
		// An undocumented exact entry (a PROPKEY_ without @PropDoc) does not hide a pattern that describes the key
		if (e == null || e.undocumented)
		{
			Entry exact = e;
			List<Entry> matching = new ArrayList<>();
			for (Entry p : _patterns)
			{
				if (p._pattern.matcher(key).matches())
					matching.add(p);
			}
			e = bestForTool(matching, tool); // _patterns is sorted: the most specific pattern first
			if (e == null)
				e = exact;
		}
		if (e != null && e.since == null)
			e.since = _since.getProperty(e.key);
		return e;
	}

	/**
	 * The default value of a property, used by Configuration when a key has no value and no registered default.
	 * <p>
	 * Only exact keys (a pattern like <code>&lt;CM_NAME&gt;.postponeTime</code> has a different default per CM) and only
	 * properties (not environment variables or -D). With no tool, a default is only returned if all tools agree on it.
	 * <p>
	 * Only defaults that are the same on every machine: a <code>DEFAULT_xxx</code> constant (from @PropDoc) or a CM option.
	 * The harvested writer / report defaults (AlarmWriter, PersistWriter, ReportSender, DailySummaryReport) can be computed
	 * from the machine that ran the harvest (a port, a host name), so they are only shown, not used.
	 *
	 * @return The default, or null if the dictionary doesn't know one
	 */
	public String getDefault(String key, String tool)
	{
		List<Entry> list = (key == null) ? null : _exact.get(key);
		if (list == null || list.isEmpty())
			return null;
		if (tool != null)
		{
			Entry e = bestForTool(list, tool);
			return (e != null && e.hasConfigDefault()) ? e.defaultValue : null;
		}
		String def = null;
		for (Entry e : list)
		{
			if ( ! e.hasConfigDefault() )
				return null;
			if (def != null && ! def.equals(e.defaultValue))
				return null;
			def = e.defaultValue;
		}
		return def;
	}

	/** A described entry before an undocumented one (a PROPKEY_ without @PropDoc), then {@link #bestForToolInList(List, String)} */
	private static Entry bestForTool(List<Entry> list, String tool)
	{
		if (list == null || list.isEmpty())
			return null;
		List<Entry> described = new ArrayList<>();
		for (Entry e : list)
			if ( ! e.undocumented )
				described.add(e);
		Entry e = bestForToolInList(described, tool);
		return e != null ? e : bestForToolInList(list, tool);
	}

	/** An entry for this tool first, then one for all collectors (not for DbxCentral), then one for all tools, then (tool == null) the first one */
	private static Entry bestForToolInList(List<Entry> list, String tool)
	{
		if (list == null || list.isEmpty())
			return null;
		if (tool != null)
		{
			for (Entry e : list) if (e.tools.contains(tool))         return e;
			for (Entry e : list) if (e.isForCollectorTool(tool))     return e;
			for (Entry e : list) if (e.tools.isEmpty())              return e;
			return null;
		}
		for (Entry e : list) if (e.tools.isEmpty()) return e;
		return list.get(0);
	}

	/** All entries (any level), exact keys first, then the patterns */
	public List<Entry> getAll()
	{
		List<Entry> all = new ArrayList<>();
		for (List<Entry> list : _exact.values())
			all.addAll(list);
		all.addAll(_patterns);
		for (Entry e : all)
		{
			if (e.since == null)
				e.since = _since.getProperty(e.key);
		}
		return Collections.unmodifiableList(all);
	}

	/**
	 * The Counter Models of a tool, also those without settings of their own (for <code>&lt;CM_NAME&gt;</code> in the config file editor)
	 * @param tool  ase, sqlserver, ..., central (null = all)
	 * @return entries of kind CM: key = the CM name, desc = its display name; sorted by name
	 */
	public List<Entry> getCounterModels(String tool)
	{
		Map<String, Entry> byName = new TreeMap<>();
		for (Entry e : _cms)
		{
			if (e.isForTool(tool))
				byName.putIfAbsent(e.key, e);
		}
		return new ArrayList<>(byName.values());
	}

	public int size()
	{
		int cnt = _patterns.size();
		for (List<Entry> list : _exact.values())
			cnt += list.size();
		return cnt;
	}

	/** The class level @PropDoc of a class (or of the class it is nested in), null if none */
	public Entry getClassDoc(String className)
	{
		for (String name = className; name != null; name = name.contains("$") ? name.substring(0, name.lastIndexOf('$')) : null)
		{
			Entry e = _classDocs.get(name.replace('$', '.'));
			if (e != null)
				return e;
		}
		return null;
	}

	/** The date a key first showed up (from propdoc_since.properties), null if not known */
	public String getSince(String key)
	{
		return _since.getProperty(key);
	}

	/**
	 * The tool name used by the catalog for a template / .conf file name:
	 * <code>sqlserver.GENERIC.conf</code> and <code>sqlserver.GENERIC.ALL.conf</code> -> sqlserver,
	 * <code>DBX_CENTRAL.conf</code> -> central. null if not known.
	 */
	public static String toolFromFileName(String filename)
	{
		if (filename == null)
			return null;
		String name = filename.replace('\\', '/');
		name = name.substring(name.lastIndexOf('/') + 1).toLowerCase();
		if (name.startsWith("dbx_central"))
			return "central";
		String first = name.split("\\.")[0];
		for (String t : TOOLS)
		{
			if (first.equals(t))
				return t;
		}
		return null;
	}

	/** The tool name used by the catalog for an application name: SqlServerTune -> sqlserver, DbxTuneCentral -> central */
	public static String toolFromAppName(String appName)
	{
		if (appName == null)
			return null;
		String a = appName.toLowerCase();
		if (a.contains("central"))
			return "central";
		if (a.endsWith("tune"))
			a = a.substring(0, a.length() - "tune".length());
		if (a.equals("mariadb"))
			return "mysql";
		// Only the known tools ("DbxTune", before a tool has set its name, is none of them)
		return Arrays.asList(TOOLS).contains(a) ? a : null;
	}
}

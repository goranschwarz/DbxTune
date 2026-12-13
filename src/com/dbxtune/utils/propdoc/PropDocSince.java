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
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Fills <code>propdoc_since.properties</code>: the date each catalog key first showed up.
 * <p>
 * Only keys that are not yet in the file are looked up (so a normal build does nothing, or reads the git history once).
 * One pass over <code>git log -p</code> (oldest first) of the Java sources and the GENERIC templates; the date of
 * the first commit that adds a line with the key is used. Keys built at runtime (<code>CmXxx.sample.showplan</code>)
 * fall back to the first time their "part" (<code>sample.showplan</code>) was added.
 * A key that is not found (not committed yet, or no git) gets today's date: the build that first sees it.
 * <p>
 * Usage: <code>PropDocSince &lt;since-file&gt; &lt;catalog jsonl file&gt;...</code> (run from the repo root, ant target <code>propdoc-since</code>)
 */
public class PropDocSince
{
	public static void main(String[] args)
	throws Exception
	{
		if (args.length < 2)
		{
			System.out.println("Usage: PropDocSince <since-file> <catalog jsonl file>...");
			System.exit(1);
		}
		File sinceFile = new File(args[0]);

		Properties since = new Properties();
		if (sinceFile.exists())
		{
			try (InputStream is = Files.newInputStream(sinceFile.toPath()))
			{
				since.load(is);
			}
		}

		// Keys in the catalog without a date
		ObjectMapper om = new ObjectMapper();
		Set<String> missing = new LinkedHashSet<>();
		for (int i = 1; i < args.length; i++)
		{
			File f = new File(args[i]);
			if ( ! f.exists() )
				continue;
			for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8))
			{
				if (line.trim().isEmpty())
					continue;
				String key = om.readTree(line).path("key").asText(null);
				// A class level @PropDoc marker ("#class#com.dbxtune.xxx") is not a key
				if (key == null || key.startsWith(PropertyCatalog.CLASS_KEY_PREFIX))
					continue;
				if ( ! since.containsKey(key) )
					missing.add(key);
			}
		}

		if (missing.isEmpty())
		{
			System.out.println("PropDocSince: all " + since.size() + " keys have a date, nothing to do.");
			return;
		}

		// The tokens to look for: the key itself, and its "part" (for keys built at runtime / patterns)
		Map<String, String> firstSeen = new HashMap<>();
		Map<String, String[]> tokensForKey = new HashMap<>();
		for (String key : missing)
		{
			String[] tokens = tokens(key);
			tokensForKey.put(key, tokens);
			for (String t : tokens)
				firstSeen.put(t, null);
		}

		int commits = scanGitHistory(firstSeen);

		String today = LocalDate.now().toString();
		int fromGit = 0;
		for (String key : missing)
		{
			String date = null;
			for (String t : tokensForKey.get(key))
			{
				date = firstSeen.get(t);
				if (date != null)
					break;
			}
			if (date != null)
				fromGit++;
			since.setProperty(key, date != null ? date : today);
		}

		// Write sorted (Properties.store() is not sorted)
		StringBuilder sb = new StringBuilder();
		sb.append("# The date each property key first showed up (from the git history, or the build that first saw it).\n");
		sb.append("# Written by com.dbxtune.utils.propdoc.PropDocSince (ant propdoc-since): only missing keys are added, edit a date by hand if it is wrong.\n");
		for (Map.Entry<String, String> e : new TreeMap<String, String>(toMap(since)).entrySet())
			sb.append(escapeKey(e.getKey())).append('=').append(e.getValue()).append('\n');
		try (OutputStream os = Files.newOutputStream(sinceFile.toPath()))
		{
			os.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
		}
		System.out.println("PropDocSince: " + missing.size() + " new key(s): " + fromGit + " dated from the git history (" + commits + " commits read), "
				+ (missing.size() - fromGit) + " set to today (" + today + "). Written to '" + sinceFile + "'.");
	}

	private static final Pattern PLACEHOLDER = Pattern.compile("<[A-Za-z_]+>|\\{[A-Za-z_]+\\}"); // same as PropertyCatalog

	/** "CmActiveStatements.sample.showplan" -> [CmActiveStatements.sample.showplan, sample.showplan]; "a.b.c.d" -> [a.b.c.d, b.c.d, c.d]; "&lt;CM_NAME&gt;.postponeTime" -> [postponeTime] */
	static String[] tokens(String key)
	{
		List<String> list = new ArrayList<>();
		if (PLACEHOLDER.matcher(key).find())
		{
			// the longest literal part between the placeholders
			String best = "";
			for (String part : PLACEHOLDER.split(key))
			{
				part = trimDots(part);
				if (part.length() > best.length())
					best = part;
			}
			// the part AND its suffixes ("ObjectLookupInspectorAse.ddl.table.useSql", "ddl.table.useSql"), as for a plain key
			if ( ! best.isEmpty() )
				list.addAll(java.util.Arrays.asList(tokens(best)));
		}
		else
		{
			// The key, then the parts of it that the code puts after a name built at runtime
			// ("CmXxx" + ".sample.showplan", "<AlarmWriterName>" + ".filter.keep.alarmClass"), as long as 2 words are left
			list.add(key);
			String rest = key;
			int dot;
			while ((dot = rest.indexOf('.')) > 0 && rest.indexOf('.', dot + 1) > 0)
			{
				rest = rest.substring(dot + 1);
				list.add(rest);
			}
		}
		return list.toArray(new String[0]);
	}

	private static String trimDots(String s)
	{
		int b = 0, e = s.length();
		while (b < e && s.charAt(b) == '.') b++;
		while (e > b && s.charAt(e - 1) == '.') e--;
		return s.substring(b, e);
	}

	/** Words with dots ("a.b.c", "CmXxx.sample.showplan") on an added line */
	private static final Pattern TOKEN = Pattern.compile("[A-Za-z_][A-Za-z0-9_\\-]*(\\.[A-Za-z0-9_\\-]+)*");

	/**
	 * One pass over the history (oldest first): the date of the first added line that holds each token.
	 * @return number of commits read, -1 if git could not be used
	 */
	private static int scanGitHistory(Map<String, String> firstSeen)
	{
		int commits = 0;
		int left = firstSeen.size();
		Process p = null;
		try
		{
			ProcessBuilder pb = new ProcessBuilder("git", "log", "--reverse", "--date=short", "--format=@@C %ad", "-p", "-U0", "--no-renames",
					"--", "src/*.java", "resources/dbxcentral/scripts/conf");
			pb.redirectErrorStream(true);
			p = pb.start();
			try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.ISO_8859_1)))
			{
				String date = null;
				String line;
				while ((line = br.readLine()) != null)
				{
					if (line.startsWith("@@C "))
					{
						date = line.substring(4).trim();
						commits++;
						continue;
					}
					if (date == null || left == 0 || line.length() < 2 || line.charAt(0) != '+' || line.startsWith("+++"))
						continue;

					Matcher m = TOKEN.matcher(line);
					while (m.find())
					{
						String t = m.group();
						if (firstSeen.containsKey(t) && firstSeen.get(t) == null)
						{
							firstSeen.put(t, date);
							left--;
						}
					}
				}
			}
			p.waitFor(60, TimeUnit.SECONDS);
			return commits;
		}
		catch (IOException | InterruptedException ex)
		{
			System.out.println("PropDocSince: could not read the git history (" + ex + "), new keys get today's date.");
			return -1;
		}
		finally
		{
			if (p != null)
				p.destroy();
		}
	}

	private static Map<String, String> toMap(Properties p)
	{
		Map<String, String> m = new HashMap<>();
		for (String k : p.stringPropertyNames())
			m.put(k, p.getProperty(k));
		return m;
	}

	/** A properties file key: escape what Properties.load() would read differently */
	private static String escapeKey(String k)
	{
		StringBuilder sb = new StringBuilder();
		for (char c : k.toCharArray())
		{
			if (c == '=' || c == ':' || c == ' ' || c == '#' || c == '!' || c == '\\')
				sb.append('\\');
			sb.append(c);
		}
		return sb.toString();
	}
}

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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Coverage report: which keys in the GENERIC templates (and DBX_CENTRAL.conf) have no description in the property catalog.
 * <p>
 * Prints a count per template file and the keys without a description (keys that are only in a
 * "newer" file are listed first, they are the ones a user sees as "new in template").
 * Never fails: it is a report, a warning at the most.
 * <p>
 * Usage: <code>PropDocCoverage [template-dir] [-v]</code> (default dir: resources/dbxcentral/scripts/conf; -v lists every missing key)
 */
public class PropDocCoverage
{
	private static final Pattern KEY_LINE = Pattern.compile("^\\s*#?\\s*([A-Za-z_][A-Za-z0-9_.\\-]*)\\s*=");

	public static void main(String[] args)
	throws Exception
	{
		File dir = new File("resources/dbxcentral/scripts/conf");
		boolean verbose = false;
		for (String a : args)
		{
			if ("-v".equals(a)) verbose = true;
			else                dir = new File(a);
		}

		PropertyCatalog pc = PropertyCatalog.getInstance();

		File[] files = dir.listFiles((d, n) -> n.endsWith(".conf"));
		if (files == null || files.length == 0)
		{
			System.out.println("PropDocCoverage: no .conf files in '" + dir + "'.");
			return;
		}
		java.util.Arrays.sort(files);

		// missing key -> tools (or file names) it is in
		Map<String, TreeSet<String>> missingAll = new TreeMap<>();
		int totalKeys = 0, totalDocumented = 0;

		System.out.println("Property catalog coverage of the templates in '" + dir + "' (catalog: " + pc.size() + " entries)");
		if (verbose)
			System.out.println(String.format("  %-32s %6s %10s %8s", "Template", "Keys", "Described", "Percent"));
		for (File f : files)
		{
			String tool = PropertyCatalog.toolFromFileName(f.getName());
			TreeSet<String> keys = new TreeSet<>();
			for (String line : Files.readAllLines(f.toPath(), StandardCharsets.ISO_8859_1))
			{
				// '##' lines are comments, not keys (but '#key = value' is a commented-out key)
				if (line.trim().startsWith("##"))
					continue;
				Matcher m = KEY_LINE.matcher(line);
				if (m.find())
					keys.add(m.group(1));
			}
			int documented = 0;
			for (String key : keys)
			{
				PropertyCatalog.Entry e = pc.lookupAnyLevel(key, tool);
				if (e != null)
					documented++;
				else
					missingAll.computeIfAbsent(key, k -> new TreeSet<>()).add(tool != null ? tool : f.getName());
			}
			totalKeys += keys.size();
			totalDocumented += documented;
			if (verbose)
				System.out.println(String.format("  %-32s %6d %10d %7.1f%%", f.getName(), keys.size(), documented, keys.isEmpty() ? 100.0 : 100.0 * documented / keys.size()));
		}
		System.out.println(String.format("  %-32s %6d keys, %d described (%.1f%%), in %d files", "TOTAL", totalKeys, totalDocumented, totalKeys == 0 ? 100.0 : 100.0 * totalDocumented / totalKeys, files.length));
		System.out.println("  Distinct keys without a description: " + missingAll.size());

		if (missingAll.isEmpty())
			return;

		// Group by the first word (the CM / writer / module), so the list is readable
		Map<String, List<String>> byPrefix = new TreeMap<>();
		for (String key : missingAll.keySet())
		{
			int dot = key.indexOf('.');
			byPrefix.computeIfAbsent(dot > 0 ? key.substring(0, dot) : key, k -> new ArrayList<>()).add(key);
		}
		System.out.println();
		System.out.println("Keys without a description, per first word" + (verbose ? "" : " (use -v to list them all)") + ":");
		for (Map.Entry<String, List<String>> e : byPrefix.entrySet())
		{
			System.out.println(String.format("  %-40s %4d", e.getKey(), e.getValue().size()));
			if (verbose)
			{
				for (String key : e.getValue())
					System.out.println("      " + key + "    [" + String.join(", ", missingAll.get(key)) + "]");
			}
		}
	}
}

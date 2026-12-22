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
import java.nio.file.Path;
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
 * With <code>-classes &lt;dir&gt;</code> also every <code>PROPKEY_xxx</code> constant in the compiled classes: described,
 * handled by a class level @PropDoc (UI_STATE / INTERNAL), or missing (per package).
 * <p>
 * With <code>-src &lt;dir&gt;</code> also the keys written as a plain string in the source, like <code>conf.getProperty("xxx.yyy", ...)</code>:
 * they have no <code>PROPKEY_</code> constant, so the other checks never see them (test programs in <code>com.dbxtune.test</code> are skipped).
 * A read that is not DbxTune configuration (a collector info file, a test main, ...) is skipped when the line has the marker
 * <code>// propdoc:ignore &lt;reason&gt;</code>.
 * <p>
 * Every key without a description is printed as a TODO (with where it is), the goal is 0.
 * <p>
 * Usage: <code>PropDocCoverage [template-dir] [-classes dir] [-src dir] [-v]</code> (default dir: resources/dbxcentral/scripts/conf; -v adds a line per template file)
 */
public class PropDocCoverage
{
	private static final Pattern KEY_LINE = Pattern.compile("^\\s*#?\\s*([A-Za-z_][A-Za-z0-9_.\\-]*)\\s*=");

	public static void main(String[] args)
	throws Exception
	{
		File dir = new File("resources/dbxcentral/scripts/conf");
		File classesDir = null;
		File srcDir = null;
		boolean verbose = false;
		for (int i = 0; i < args.length; i++)
		{
			String a = args[i];
			if      ("-v".equals(a))                                verbose = true;
			else if ("-classes".equals(a) && i + 1 < args.length)   classesDir = new File(args[++i]);
			else if ("-src".equals(a)     && i + 1 < args.length)   srcDir     = new File(args[++i]);
			else if ( ! a.trim().isEmpty() )                         dir = new File(a);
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
				if (e != null && ! e.undocumented)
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
		System.out.println("  TODO (distinct keys without a description): " + missingAll.size());

		if ( ! missingAll.isEmpty() )
			printMissingTemplateKeys(missingAll);

		if (classesDir != null)
			constantsCoverage(pc, classesDir);

		if (srcDir != null)
			literalKeysCoverage(pc, srcDir);

		// Loading the classes may have started threads (static initializers)
		System.exit(0);
	}

	private static void printMissingTemplateKeys(Map<String, TreeSet<String>> missingAll)
	{
		// Group by the first word (the CM / writer / module), so the list is readable
		Map<String, List<String>> byPrefix = new TreeMap<>();
		for (String key : missingAll.keySet())
		{
			int dot = key.indexOf('.');
			byPrefix.computeIfAbsent(dot > 0 ? key.substring(0, dot) : key, k -> new ArrayList<>()).add(key);
		}
		System.out.println();
		System.out.println("TODO: template keys without a description, per first word:");
		for (Map.Entry<String, List<String>> e : byPrefix.entrySet())
		{
			System.out.println(String.format("  %-40s %4d", e.getKey(), e.getValue().size()));
			for (String key : e.getValue())
				System.out.println("      TODO: " + key + "    [" + String.join(", ", missingAll.get(key)) + "]");
		}
	}

	private static final String[] TOOLS = { null, "ase", "sqlserver", "postgres", "oracle", "mysql", "db2", "hana", "iq", "rs", "rax", "central" };

	/** Described = an entry for the key (any tool, or a pattern) that is not just "undocumented" */
	private static boolean isDescribed(PropertyCatalog pc, String key)
	{
		for (String tool : TOOLS)
		{
			// The key, or a "part" key under a prefix like "<CM_NAME>." (CountersModel.PROPKEY_persistCounters_abs = "persistCounters.abs")
			for (String k : new String[] { key, "CmX." + key })
			{
				PropertyCatalog.Entry e = pc.lookupAnyLevel(k, tool);
				if (e != null && ! e.undocumented)
					return true;
			}
		}
		return false;
	}

	/**
	 * Every static String PROPKEY_xxx in the compiled classes (the value read with reflection, so CM keys like
	 * <code>CM_NAME + ".xxx"</code> are known too). Skipped: PROPKEY_PART_xxx and values without a dot (parts of keys).
	 */
	private static void constantsCoverage(PropertyCatalog pc, File classesDir)
	throws Exception
	{
		Path root = classesDir.toPath();
		List<Path> classFiles = new ArrayList<>();
		try (java.util.stream.Stream<Path> st = Files.walk(root.resolve("com/dbxtune")))
		{
			st.filter(p -> p.toString().endsWith(".class")).forEach(classFiles::add);
		}
		java.util.Collections.sort(classFiles);

		// package -> [total, described, byClass, missing]
		Map<String, int[]> perPkg = new TreeMap<>();
		Map<String, List<String>> missingPerPkg = new TreeMap<>();
		int total = 0, described = 0, byClass = 0;
		for (Path p : classFiles)
		{
			String className = root.relativize(p).toString().replace(File.separatorChar, '.').replace('/', '.');
			className = className.substring(0, className.length() - ".class".length());
			java.lang.reflect.Field[] fields;
			try { fields = Class.forName(className, false, PropDocCoverage.class.getClassLoader()).getDeclaredFields(); }
			catch (Throwable t) { continue; }

			for (java.lang.reflect.Field f : fields)
			{
				String name = f.getName();
				if ( ! name.startsWith("PROPKEY_") || name.startsWith("PROPKEY_PART_") || f.getType() != String.class || ! java.lang.reflect.Modifier.isStatic(f.getModifiers()) )
					continue;
				String key;
				try { f.setAccessible(true); key = (String) f.get(null); }
				catch (Throwable t) { continue; }
				if (key == null || key.indexOf('.') < 0)
					continue;

				String pkg = className.substring(0, className.lastIndexOf('.'));
				pkg = pkg.startsWith("com.dbxtune.") ? pkg.substring("com.dbxtune.".length()) : pkg;
				int[] cnt = perPkg.computeIfAbsent(pkg, k -> new int[3]);
				cnt[0]++; total++;
				if (isDescribed(pc, key))                   { cnt[1]++; described++; }
				else if (pc.getClassDoc(className) != null) { cnt[2]++; byClass++; }
				else missingPerPkg.computeIfAbsent(pkg, k -> new ArrayList<>()).add(className.substring(className.lastIndexOf('.') + 1) + "." + name + " = " + key);
			}
		}

		int missing = total - described - byClass;
		System.out.println();
		System.out.println(String.format("PROPKEY_ constants: %d, described %d (%.1f%%), handled by a class level @PropDoc %d, TODO %d",
				total, described, total == 0 ? 100.0 : 100.0 * described / total, byClass, missing));
		if (missing == 0)
			return;
		System.out.println(String.format("  %-40s %6s %6s", "Package", "Total", "Missing"));
		for (Map.Entry<String, int[]> e : perPkg.entrySet())
		{
			List<String> miss = missingPerPkg.get(e.getKey());
			if (miss == null)
				continue;
			System.out.println(String.format("  %-40s %6d %6d", e.getKey(), e.getValue()[0], miss.size()));
			for (String m : miss)
				System.out.println("      TODO: " + m);
		}
	}

	/** A key as a plain string in a property read: <code>getProperty("a.b"</code>, <code>getIntProperty("a.b"</code>, <code>hasProperty("a.b"</code>, ... */
	private static final Pattern LITERAL_KEY = Pattern.compile("\\b(?:get\\w*Property\\w*|hasProperty)\\s*\\(\\s*\"([A-Za-z][\\w\\-]*(?:\\.[\\w\\-]+)+)\"");
	/** On a line that reads a key which is not DbxTune configuration (a collector info file, a test main, ...): the line is skipped */
	private static final String IGNORE_MARKER = "propdoc:ignore";
	/** JVM / library system properties, not ours */
	private static final String[] FOREIGN_PREFIXES = { "java.", "javax.", "jdk.", "sun.", "com.sun.", "os.", "user.", "file.", "line.", "path.", "http.", "https.", "log4j" };

	/**
	 * Every key written as a plain string in a property read in the source (not a <code>PROPKEY_</code> constant): described,
	 * handled by a class level @PropDoc (UI_STATE / INTERNAL), or missing (per package). Commented out lines are skipped.
	 */
	private static void literalKeysCoverage(PropertyCatalog pc, File srcDir)
	throws Exception
	{
		Path root = srcDir.toPath();
		List<Path> javaFiles = new ArrayList<>();
		try (java.util.stream.Stream<Path> st = Files.walk(root.resolve("com/dbxtune")))
		{
			st.filter(p -> p.toString().endsWith(".java")).forEach(javaFiles::add);
		}
		java.util.Collections.sort(javaFiles);

		// package -> key -> "Class:line" (every place it is read)
		Map<String, Map<String, List<String>>> missingPerPkg = new TreeMap<>();
		TreeSet<String> allKeys = new TreeSet<>(), described = new TreeSet<>(), byClass = new TreeSet<>();
		int ignored = 0;
		for (Path p : javaFiles)
		{
			String className = root.relativize(p).toString().replace(File.separatorChar, '.').replace('/', '.');
			className = className.substring(0, className.length() - ".java".length());
			if (className.startsWith("com.dbxtune.test."))
				continue;
			String pkg = className.substring(0, className.lastIndexOf('.'));
			pkg = pkg.startsWith("com.dbxtune.") ? pkg.substring("com.dbxtune.".length()) : pkg;
			String simpleName = className.substring(className.lastIndexOf('.') + 1);

			List<String> lines = Files.readAllLines(p, StandardCharsets.ISO_8859_1); // only ASCII is matched
			for (int l = 0; l < lines.size(); l++)
			{
				String line = lines.get(l).trim();
				if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*"))
					continue;
				if (line.contains(IGNORE_MARKER))
				{
					ignored++;
					continue;
				}
				Matcher m = LITERAL_KEY.matcher(line);
				while (m.find())
				{
					String key = m.group(1);
					if (java.util.Arrays.stream(FOREIGN_PREFIXES).anyMatch(key::startsWith))
						continue;
					allKeys.add(key);
					if (isDescribed(pc, key))                    described.add(key);
					else if (pc.getClassDoc(className) != null)  byClass.add(key);
					else missingPerPkg.computeIfAbsent(pkg, k -> new TreeMap<>()).computeIfAbsent(key, k -> new ArrayList<>()).add(simpleName + ".java:" + (l + 1));
				}
			}
		}

		int missing = (int) missingPerPkg.values().stream().flatMap(x -> x.keySet().stream()).distinct().count();
		System.out.println();
		System.out.println(String.format("Keys as plain strings in the source: %d, described %d, handled by a class level @PropDoc %d, TODO %d (reads skipped by '%s': %d)",
				allKeys.size(), described.size(), byClass.size(), missing, IGNORE_MARKER, ignored));
		if (missing == 0)
			return;
		System.out.println(String.format("  %-40s %6s", "Package", "Missing"));
		for (Map.Entry<String, Map<String, List<String>>> e : missingPerPkg.entrySet())
		{
			System.out.println(String.format("  %-40s %6d", e.getKey(), e.getValue().size()));
			for (Map.Entry<String, List<String>> k : e.getValue().entrySet())
				System.out.println("      TODO: " + k.getKey() + "    [" + String.join(", ", k.getValue()) + "]");
		}
	}
}

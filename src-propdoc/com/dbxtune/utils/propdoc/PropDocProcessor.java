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
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Filer;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

/**
 * Runs inside <code>javac</code> (found through META-INF/services in <code>lib/dbxtune-propdoc.jar</code>).
 * <p>
 * Writes one JSON object per line to <code>META-INF/dbxtune/propdoc.jsonl</code> in the class output, for every field
 * annotated with {@link PropDoc}. An incremental compile only sees the classes it compiles, so the lines of the
 * other classes are kept from the existing file: the lines of every class compiled now are replaced.
 */
@SupportedAnnotationTypes("*")
public class PropDocProcessor
extends AbstractProcessor
{
	public static final String OUTPUT_FILE = "META-INF/dbxtune/propdoc.jsonl";

	/** Top level classes compiled in this javac run: their old lines are dropped */
	private final Set<String> _compiledClasses = new HashSet<>();

	/** Lines written by this run: "class#field" -> json */
	private final TreeMap<String, String> _lines = new TreeMap<>();

	@Override
	public SourceVersion getSupportedSourceVersion()
	{
		return SourceVersion.latestSupported();
	}

	@Override
	public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv)
	{
		for (Element e : roundEnv.getRootElements())
		{
			if (e instanceof TypeElement)
				_compiledClasses.add(((TypeElement) e).getQualifiedName().toString());
		}

		// One @PropDoc, or several (javac wraps them in a @PropDocs)
		Set<Element> annotated = new HashSet<>();
		annotated.addAll(roundEnv.getElementsAnnotatedWith(PropDoc.class));
		annotated.addAll(roundEnv.getElementsAnnotatedWith(PropDocs.class));
		for (Element e : annotated)
		{
			if (e.getKind() != ElementKind.FIELD)
				continue;
			VariableElement field = (VariableElement) e;
			PropDoc[] docs = field.getAnnotationsByType(PropDoc.class);
			for (int i = 0; i < docs.length; i++)
			{
				String json = toJson(field, docs[i]);
				if (json != null)
					_lines.put(topLevelClassName(field) + "#" + field.getSimpleName() + "#" + i, json);
			}
		}

		if (roundEnv.processingOver())
			writeFile();

		// Do not claim the annotations ("*"), other processors may want them
		return false;
	}

	private String toJson(VariableElement field, PropDoc pd)
	{
		TypeElement owner = (TypeElement) field.getEnclosingElement();

		// The key: annotation key(), else prefix() + the String constant
		String key = pd.key();
		if (key.isEmpty())
		{
			Object val = field.getConstantValue();
			if ( ! (val instanceof String) )
			{
				processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
						"@PropDoc on a field that is not a String constant, and no key(): skipped", field);
				return null;
			}
			key = pd.prefix() + val;
		}

		// The default: the DEFAULT_xxx constant next to PROPKEY_xxx
		String type = null;
		Object defVal = null;
		String fieldName = field.getSimpleName().toString();
		if (fieldName.startsWith("PROPKEY_"))
		{
			String defName = "DEFAULT_" + fieldName.substring("PROPKEY_".length());
			for (Element sibling : owner.getEnclosedElements())
			{
				if (sibling.getKind() == ElementKind.FIELD && sibling.getSimpleName().contentEquals(defName))
				{
					VariableElement defField = (VariableElement) sibling;
					type   = simpleTypeName(defField.asType().toString());
					defVal = defField.getConstantValue();
					break;
				}
			}
		}

		String[] tools = pd.tools().length > 0 ? pd.tools() : toolsFromPackage(packageName(owner));

		StringBuilder sb = new StringBuilder();
		sb.append('{');
		sb.append("\"key\":").append(q(key));
		sb.append(",\"level\":").append(q(pd.level().name()));
		if (pd.kind() != PropDoc.Kind.PROPERTY) sb.append(",\"kind\":").append(q(pd.kind().name()));
		if (tools.length > 0)                   sb.append(",\"tools\":").append(arr(tools));
		// The default is also kept for INTERNAL keys: Configuration uses it when the key has no value
		if (type != null)                       sb.append(",\"type\":").append(q(type));
		if (defVal != null)                     sb.append(",\"default\":").append(q(String.valueOf(defVal)));

		// An INTERNAL key is listed (the coverage report knows it is handled), but its description is not published
		if (pd.level() != PropDoc.Level.INTERNAL)
		{
			sb.append(",\"desc\":").append(q(pd.desc()));
			if (pd.sensitive())                sb.append(",\"sensitive\":true");
			if ( ! pd.unit().isEmpty() )       sb.append(",\"unit\":").append(q(pd.unit()));
			if ( ! pd.since().isEmpty() )      sb.append(",\"since\":").append(q(pd.since()));
			if (pd.restartRequired())          sb.append(",\"restartRequired\":true");
			if (pd.related().length > 0)       sb.append(",\"related\":").append(arr(pd.related()));
		}
		sb.append(",\"src\":").append(q(topLevelClassName(field)));
		sb.append('}');
		return sb.toString();
	}

	/** Read the existing file (lines of classes not compiled now are kept), add this run's lines, write it */
	private void writeFile()
	{
		Filer filer = processingEnv.getFiler();
		List<String> kept = new ArrayList<>();
		try
		{
			FileObject existing = filer.getResource(StandardLocation.CLASS_OUTPUT, "", OUTPUT_FILE);
			try (BufferedReader br = new BufferedReader(new InputStreamReader(existing.openInputStream(), StandardCharsets.UTF_8)))
			{
				String line;
				while ((line = br.readLine()) != null)
				{
					if (line.trim().isEmpty())
						continue;
					String src = srcOf(line);
					if (src == null || ! _compiledClasses.contains(src))
						kept.add(line);
				}
			}
		}
		catch (IOException | IllegalArgumentException ignore)
		{
			// No existing file (first or clean compile)
		}
		catch (RuntimeException ex)
		{
			// Some compilers (Eclipse) may not support reading CLASS_OUTPUT: the file then only has the classes compiled now
			processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING, "PropDocProcessor: could not read the existing " + OUTPUT_FILE + " (a full/clean build writes it complete): " + ex);
		}

		// Nothing compiled that has, or had, a @PropDoc: leave the file as it is
		if (_lines.isEmpty() && kept.isEmpty() && _compiledClasses.isEmpty())
			return;

		TreeMap<String, String> all = new TreeMap<>();
		for (String line : kept)
			all.put(srcOf(line) + "#" + keyOf(line), line);
		for (String line : _lines.values())
			all.put(srcOf(line) + "#" + keyOf(line), line);

		try
		{
			FileObject fo = filer.createResource(StandardLocation.CLASS_OUTPUT, "", OUTPUT_FILE);
			try (Writer w = fo.openWriter())
			{
				for (String line : all.values())
					w.write(line + "\n");
			}
		}
		catch (IOException ex)
		{
			processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING, "PropDocProcessor: could not write " + OUTPUT_FILE + ": " + ex);
		}
	}

	//--------------------------------------------------------------------------
	// helpers
	//--------------------------------------------------------------------------

	/** com.dbxtune.cm.sqlserver.xxx -> [sqlserver], com.dbxtune.central.xxx -> [central], other -> [] (all tools) */
	static String[] toolsFromPackage(String pkg)
	{
		List<String> vendors = Arrays.asList("ase", "sqlserver", "postgres", "oracle", "mysql", "db2", "hana", "iq", "rs", "rax");
		String cmPrefix = "com.dbxtune.cm.";
		if (pkg.startsWith(cmPrefix))
		{
			String vendor = pkg.substring(cmPrefix.length()).split("\\.")[0];
			if (vendors.contains(vendor))
				return new String[] { vendor };
		}
		if (pkg.equals("com.dbxtune.central") || pkg.startsWith("com.dbxtune.central."))
			return new String[] { "central" };
		return new String[0];
	}

	private static String packageName(Element e)
	{
		while (e != null && ! (e instanceof PackageElement))
			e = e.getEnclosingElement();
		return e == null ? "" : ((PackageElement) e).getQualifiedName().toString();
	}

	private static String topLevelClassName(Element e)
	{
		Element top = e;
		while (top.getEnclosingElement() != null && ! (top.getEnclosingElement() instanceof PackageElement))
			top = top.getEnclosingElement();
		if (top instanceof VariableElement) // field directly in a top level class
			top = top.getEnclosingElement();
		return ((TypeElement) top).getQualifiedName().toString();
	}

	private static String simpleTypeName(String t)
	{
		if ("java.lang.String".equals(t))
			return "String";
		return t;
	}

	/** The value of "src" in one of our own lines (written by toJson, so the format is known) */
	static String srcOf(String line)
	{
		return valueOf(line, "\"src\":\"");
	}

	static String keyOf(String line)
	{
		return valueOf(line, "{\"key\":\"");
	}

	private static String valueOf(String line, String start)
	{
		int s = line.indexOf(start);
		if (s < 0)
			return null;
		s += start.length();
		StringBuilder sb = new StringBuilder();
		for (int i = s; i < line.length(); i++)
		{
			char c = line.charAt(i);
			if (c == '\\' && i + 1 < line.length()) { sb.append(line.charAt(++i)); continue; }
			if (c == '"') return sb.toString();
			sb.append(c);
		}
		return null;
	}

	static String q(String s)
	{
		StringBuilder sb = new StringBuilder(s.length() + 2);
		sb.append('"');
		for (int i = 0; i < s.length(); i++)
		{
			char c = s.charAt(i);
			switch (c)
			{
				case '"':  sb.append("\\\""); break;
				case '\\': sb.append("\\\\"); break;
				case '\n': sb.append("\\n");  break;
				case '\r': sb.append("\\r");  break;
				case '\t': sb.append("\\t");  break;
				default:
					if (c < 0x20 || c > 0x7e)
						sb.append(String.format("\\u%04x", (int) c));
					else
						sb.append(c);
			}
		}
		sb.append('"');
		return sb.toString();
	}

	private static String arr(String[] a)
	{
		StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < a.length; i++)
			sb.append(i == 0 ? "" : ",").append(q(a[i]));
		return sb.append(']').toString();
	}
}

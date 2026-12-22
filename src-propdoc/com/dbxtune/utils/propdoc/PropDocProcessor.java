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
			if (e.getKind() != ElementKind.FIELD) // a class level @PropDoc is handled below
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

		// Every PROPKEY_xxx constant WITHOUT a @PropDoc: listed as undocumented (or with the class level @PropDoc)
		for (Element e : roundEnv.getRootElements())
		{
			if (e instanceof TypeElement)
				addUndocumented((TypeElement) e);
		}

		if (roundEnv.processingOver())
		{
			if (_skippedNoTrees > 0)
				processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE,
						"PropDocProcessor: " + _skippedNoTrees + " @PropDoc key(s) built at runtime (like CM_NAME + \".x\") were skipped: this compiler has no javac Tree API. The ant build (javac) includes them.");
			writeFile();
		}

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
			String val = keyValue(field);
			if (val == null)
			{
				// Without javac's Tree API (Eclipse's compiler) a key built at runtime (CM_NAME + ".x") can't be worked out:
				// expected, the ant build (javac) has them. With javac it is a real problem: warn.
				if (trees() == null)
					_skippedNoTrees++;
				else
					processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
							"@PropDoc on a field whose value can't be worked out at compile time, and no key(): skipped", field);
				return null;
			}
			key = pd.prefix() + val;
		}

		// The default: the DEFAULT_xxx constant next to PROPKEY_xxx
		String[] typeAndDefault = typeAndDefault(field);
		String type   = typeAndDefault[0];
		Object defVal = typeAndDefault[1];

		String[] tools = pd.tools().length > 0 ? pd.tools() : toolsFor(owner);

		StringBuilder sb = new StringBuilder();
		sb.append('{');
		sb.append("\"key\":").append(q(key));
		sb.append(",\"level\":").append(q(pd.level().name()));
		if (pd.kind() != PropDoc.Kind.PROPERTY) sb.append(",\"kind\":").append(q(pd.kind().name()));
		if (tools.length > 0)                   sb.append(",\"tools\":").append(arr(tools));
		// The default is also kept for INTERNAL keys: Configuration uses it when the key has no value
		if (type != null)                       sb.append(",\"type\":").append(q(type));
		if (defVal != null)                     sb.append(",\"default\":").append(q(String.valueOf(defVal)));

		// Also for an INTERNAL key: the catalog hides it (lookup, docs, the dictionary page), only the .conf editor asks for it (with a disclaimer)
		sb.append(",\"desc\":").append(q(pd.desc()));
		if (pd.sensitive())                sb.append(",\"sensitive\":true");
		if ( ! pd.unit().isEmpty() )       sb.append(",\"unit\":").append(q(pd.unit()));
		if ( ! pd.since().isEmpty() )      sb.append(",\"since\":").append(q(pd.since()));
		if (pd.restartRequired())          sb.append(",\"restartRequired\":true");
		if (pd.related().length > 0)       sb.append(",\"related\":").append(arr(pd.related()));
		if (pd.deprecated() || ! pd.replacedBy().isEmpty()) sb.append(",\"deprecated\":true");
		if ( ! pd.replacedBy().isEmpty() ) sb.append(",\"replacedBy\":").append(q(pd.replacedBy()));
		sb.append(",\"src\":").append(q(topLevelClassName(field)));
		sb.append('}');
		return sb.toString();
	}

	//--------------------------------------------------------------------------
	// The value of a String field that is not a compile time constant
	//--------------------------------------------------------------------------

	/** javac's Tree API (null in a compiler without it, Eclipse: then only constants are known) */
	private com.sun.source.util.Trees _trees;
	private boolean _treesTried;
	/** @PropDoc keys skipped because the compiler has no Tree API (Eclipse): one NOTE at the end, not a warning per field */
	private int _skippedNoTrees;

	private com.sun.source.util.Trees trees()
	{
		if ( ! _treesTried )
		{
			_treesTried = true;
			try { _trees = com.sun.source.util.Trees.instance(processingEnv); }
			catch (Throwable ignore) { _trees = null; }
		}
		return _trees;
	}

	/**
	 * The value of a String field: the constant, or the field's initializer when it is built from string literals,
	 * <code>+</code>, other such fields and <code>X.class.getSimpleName()</code>. The usual CM key is
	 * <code>CM_NAME + ".sample.xxx"</code> with <code>CM_NAME = CmXxx.class.getSimpleName()</code>.
	 * @return null if it can't be worked out
	 */
	private String keyValue(VariableElement field)
	{
		return fieldValue(field, 0);
	}

	private String fieldValue(VariableElement field, int depth)
	{
		Object c = field.getConstantValue();
		if (c instanceof String)
			return (String) c;
		if (depth > 5 || trees() == null || ! field.getModifiers().contains(javax.lang.model.element.Modifier.FINAL))
			return null;
		try
		{
			com.sun.source.util.TreePath path = _trees.getPath(field);
			if (path == null || ! (path.getLeaf() instanceof com.sun.source.tree.VariableTree))
				return null;
			com.sun.source.tree.ExpressionTree init = ((com.sun.source.tree.VariableTree) path.getLeaf()).getInitializer();
			return init == null ? null : eval(new com.sun.source.util.TreePath(path, init), depth);
		}
		catch (RuntimeException ex)
		{
			return null;
		}
	}

	private String eval(com.sun.source.util.TreePath path, int depth)
	{
		com.sun.source.tree.Tree t = path.getLeaf();
		switch (t.getKind())
		{
			case STRING_LITERAL:
				return (String) ((com.sun.source.tree.LiteralTree) t).getValue();

			case PARENTHESIZED:
				return eval(new com.sun.source.util.TreePath(path, ((com.sun.source.tree.ParenthesizedTree) t).getExpression()), depth);

			case PLUS:
			{
				com.sun.source.tree.BinaryTree b = (com.sun.source.tree.BinaryTree) t;
				String l = eval(new com.sun.source.util.TreePath(path, b.getLeftOperand()),  depth);
				String r = eval(new com.sun.source.util.TreePath(path, b.getRightOperand()), depth);
				return (l == null || r == null) ? null : l + r;
			}

			case IDENTIFIER:
			case MEMBER_SELECT:
			{
				Element e = _trees.getElement(path);
				return (e instanceof VariableElement) ? fieldValue((VariableElement) e, depth + 1) : null;
			}

			case METHOD_INVOCATION:
			{
				// X.class.getSimpleName()
				com.sun.source.tree.MethodInvocationTree mi = (com.sun.source.tree.MethodInvocationTree) t;
				if ( ! mi.getArguments().isEmpty() || ! (mi.getMethodSelect() instanceof com.sun.source.tree.MemberSelectTree) )
					return null;
				com.sun.source.tree.MemberSelectTree ms = (com.sun.source.tree.MemberSelectTree) mi.getMethodSelect();

				// Version.getAppName() -> "<APP_NAME>" (known at runtime only: the key becomes a pattern, AseTune.xxx, SqlServerTune.xxx, ...)
				if (ms.getIdentifier().contentEquals("getAppName") && ms.getExpression().toString().endsWith("Version"))
					return "<APP_NAME>";

				if ( ! ms.getIdentifier().contentEquals("getSimpleName") || ! (ms.getExpression() instanceof com.sun.source.tree.MemberSelectTree) )
					return null;
				com.sun.source.tree.MemberSelectTree cls = (com.sun.source.tree.MemberSelectTree) ms.getExpression();
				if ( ! cls.getIdentifier().contentEquals("class") )
					return null;
				Element e = _trees.getElement(new com.sun.source.util.TreePath(new com.sun.source.util.TreePath(path, ms), cls.getExpression()));
				return (e instanceof TypeElement) ? e.getSimpleName().toString() : null;
			}

			default:
				return null;
		}
	}

	/** The type and value of the DEFAULT_xxx constant next to a PROPKEY_xxx field: { type, value } (nulls if none, or not a constant) */
	private static String[] typeAndDefault(VariableElement field)
	{
		String fieldName = field.getSimpleName().toString();
		if (fieldName.startsWith("PROPKEY_"))
		{
			String defName = "DEFAULT_" + fieldName.substring("PROPKEY_".length());
			for (Element sibling : field.getEnclosingElement().getEnclosedElements())
			{
				if (sibling.getKind() == ElementKind.FIELD && sibling.getSimpleName().contentEquals(defName))
				{
					VariableElement defField = (VariableElement) sibling;
					Object val = defField.getConstantValue();
					return new String[] { simpleTypeName(defField.asType().toString()), val == null ? null : String.valueOf(val) };
				}
			}
		}
		return new String[] { null, null };
	}

	/**
	 * A class (and its nested classes): every <code>PROPKEY_xxx</code> String constant without a @PropDoc becomes a line
	 * <ul>
	 *   <li>with the class level @PropDoc (level, desc, tools), if the class has one</li>
	 *   <li>otherwise INTERNAL + <code>"undocumented":true</code> (never shown; the coverage report lists it; Configuration knows its default)</li>
	 * </ul>
	 * A class level @PropDoc also writes a line <code>"#class#&lt;name&gt;"</code>, so the coverage report knows the class
	 * when its keys are not constants (<code>CM_NAME + ".xxx"</code>).
	 * Skipped: <code>PROPKEY_PART_xxx</code> and values without a dot (parts of a key, not a key).
	 */
	private void addUndocumented(TypeElement type)
	{
		PropDoc classDoc = type.getAnnotation(PropDoc.class);
		String top = topLevelClassName(type);
		String typeName = type.getQualifiedName().toString();

		if (classDoc != null)
		{
			String[] tools = classDoc.tools().length > 0 ? classDoc.tools() : toolsFor(type);
			StringBuilder sb = new StringBuilder();
			sb.append("{\"key\":").append(q("#class#" + typeName));
			sb.append(",\"level\":").append(q(classDoc.level().name()));
			if (tools.length > 0) sb.append(",\"tools\":").append(arr(tools));
			sb.append(",\"desc\":").append(q(classDoc.desc()));
			sb.append(",\"src\":").append(q(top));
			sb.append('}');
			_lines.put(top + "#class#" + typeName, sb.toString());
		}

		for (Element member : type.getEnclosedElements())
		{
			if (member instanceof TypeElement)
			{
				addUndocumented((TypeElement) member);
				continue;
			}
			if (member.getKind() != ElementKind.FIELD)
				continue;
			String fieldName = member.getSimpleName().toString();
			if ( ! fieldName.startsWith("PROPKEY_") || fieldName.startsWith("PROPKEY_PART_") )
				continue;
			if (member.getAnnotationsByType(PropDoc.class).length > 0)
				continue;
			VariableElement field = (VariableElement) member;
			String val = keyValue(field);
			if (val == null || val.indexOf('.') < 0)
				continue;

			String[] typeAndDefault = typeAndDefault(field);
			String[] tools = (classDoc != null && classDoc.tools().length > 0) ? classDoc.tools() : toolsFor(type);

			StringBuilder sb = new StringBuilder();
			sb.append("{\"key\":").append(q(val));
			sb.append(",\"level\":").append(q(classDoc != null ? classDoc.level().name() : PropDoc.Level.INTERNAL.name()));
			if (tools.length > 0)            sb.append(",\"tools\":").append(arr(tools));
			if (classDoc == null)            sb.append(",\"undocumented\":true");
			if (typeAndDefault[0] != null)   sb.append(",\"type\":").append(q(typeAndDefault[0]));
			if (typeAndDefault[1] != null)   sb.append(",\"default\":").append(q(typeAndDefault[1]));
			sb.append(",\"src\":").append(q(top));
			sb.append('}');
			_lines.put(top + "#" + typeName + "." + fieldName + "#u", sb.toString());
		}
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

	/** The tools of a class: {@link #toolsFor(String, String)} with its package and top level class name */
	private static String[] toolsFor(Element e)
	{
		String top = topLevelClassName(e);
		return toolsFor(packageName(e), top.substring(top.lastIndexOf('.') + 1));
	}

	/** Every collector tool, but not DbxCentral (PropertyCatalog.COLLECTORS) */
	static final String COLLECTORS = "collectors";

	/** Classes whose keys only a collector reads (a key read by DbxCentral too: @PropDoc(tools = {"collectors", "central"})) */
	private static final List<String> COLLECTOR_ONLY_CLASSES = Arrays.asList(
		"com.dbxtune.CounterCollectorThreadNoGui",
		"com.dbxtune.CounterController",
		"com.dbxtune.RefreshStatusNoGui",
		"com.dbxtune.mgt.NoGuiManagementServer",
		"com.dbxtune.mgt.CollectorRegistrationPusher",
		"com.dbxtune.pcs.PersistWriterToHttpJson",
		"com.dbxtune.pcs.PersistWriterToInfluxDb",
		"com.dbxtune.pcs.PersistWriterToDbxCentral",
		"com.dbxtune.pcs.InMemoryCounterHandler",
		"com.dbxtune.cm.CounterSetTemplates",
		"com.dbxtune.cm.CmSummaryAbstract",
		"com.dbxtune.ssh.SshConnection");

	private static final List<String> VENDORS =Arrays.asList("ase", "sqlserver", "postgres", "oracle", "mysql", "db2", "hana", "iq", "rs", "rax");

	/** A class name prefix (CounterControllerSqlServer: suffix) -> tool; only these long names are used as a suffix */
	private static final String[][] CLASS_VENDORS = {
		{ "SqlServer", "sqlserver" }, { "Postgres", "postgres" }, { "Oracle", "oracle" }, { "MySql", "mysql" }, { "MariaDb", "mysql" },
		{ "Db2", "db2" }, { "Hana", "hana" }, { "Ase", "ase" },
	};
	/** Only as a prefix (short, so a suffix would match ordinary words) */
	private static final String[][] CLASS_VENDORS_PREFIX_ONLY = { { "Rax", "rax" }, { "Rs", "rs" }, { "Iq", "iq" } };

	/**
	 * The tools a key belongs to, when the @PropDoc doesn't say:
	 * <ul>
	 *   <li>a vendor part in the package: <code>com.dbxtune.cm.sqlserver</code>, <code>com.dbxtune.pcs.report.content.ase</code> -> that vendor</li>
	 *   <li><code>com.dbxtune.central...</code> -> central</li>
	 *   <li>a vendor in the class name: <code>CounterControllerSqlServer</code>, <code>Db2Config</code>, <code>ExecPlanCachePostgres</code> -> that vendor.
	 *       Not in <code>com.dbxtune.utils</code>, <code>com.dbxtune.sql</code> and <code>com.dbxtune.tools</code>: those classes are shared
	 *       (AseConnectionFactory is also used by RsTune, IqTune, ...)</li>
	 *   <li>a collector-only class (COLLECTOR_ONLY_CLASSES, <code>com.dbxtune.cloud</code>, <code>com.dbxtune.cache</code>) -> collectors</li>
	 *   <li>otherwise none: all tools (DbxCentral too)</li>
	 * </ul>
	 */
	static String[] toolsFor(String pkg, String simpleClassName)
	{
		if (pkg.equals("com.dbxtune.central") || pkg.startsWith("com.dbxtune.central."))
			return new String[] { "central" };
		if (pkg.startsWith("com.dbxtune."))
		{
			for (String part : pkg.split("\\."))
			{
				if (VENDORS.contains(part))
					return new String[] { part };
			}
		}
		boolean shared = pkg.equals("com.dbxtune.utils") || pkg.startsWith("com.dbxtune.utils.")
		              || pkg.equals("com.dbxtune.sql")   || pkg.startsWith("com.dbxtune.sql.")
		              || pkg.equals("com.dbxtune.tools") || pkg.startsWith("com.dbxtune.tools.");
		if ( ! shared && simpleClassName != null )
		{
			for (String[] v : CLASS_VENDORS)
			{
				if (startsWithWord(simpleClassName, v[0]) || (simpleClassName.endsWith(v[0]) && simpleClassName.length() > v[0].length()))
					return new String[] { v[1] };
			}
			for (String[] v : CLASS_VENDORS_PREFIX_ONLY)
			{
				if (startsWithWord(simpleClassName, v[0]))
					return new String[] { v[1] };
			}
		}
		// Read by the collectors only (not by DbxCentral, whose local metrics use PersistWriterJdbc, PersistentCounterHandler, CounterControllerAbstract, ...)
		if (pkg.equals("com.dbxtune.cloud") || pkg.equals("com.dbxtune.cache") || COLLECTOR_ONLY_CLASSES.contains(pkg + "." + simpleClassName))
			return new String[] { COLLECTORS };
		return new String[0];
	}

	/** "SqlServerConfig" starts with the word "SqlServer" (the next char is upper case); "Assert" does not start with "Ase" */
	private static boolean startsWithWord(String name, String word)
	{
		return name.startsWith(word) && name.length() > word.length() && Character.isUpperCase(name.charAt(word.length()));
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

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
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * Self-contained tests for {@link PropertyCatalog}, {@link PropDocProcessor} and {@link PropDocSince}.
 * Run: {@code java -cp build;lib/*;lib/dbxtune-propdoc.jar;test-classes com.dbxtune.utils.propdoc.PropertyCatalogTest [scratch-dir]}
 * <p>
 * The processor test compiles small classes with the JDK compiler into a scratch directory
 * (default: java.io.tmpdir), so it needs a JDK and lib/dbxtune-propdoc.jar.
 */
public class PropertyCatalogTest
{
	private static int _passed = 0;

	private static void assertEquals(Object expected, Object actual, String msg)
	{
		if (!Objects.equals(expected, actual))
			throw new AssertionError(msg + ": expected <" + expected + "> but was <" + actual + ">");
		_passed++;
	}

	private static void assertTrue(boolean condition, String msg)
	{
		if (!condition)
			throw new AssertionError("Assertion failed: " + msg);
		_passed++;
	}

	public static void main(String[] args)
	throws Exception
	{
		File scratch = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir"), "PropertyCatalogTest");

		testLookup();
		testToolNames();
		testSinceTokens();
		testDefaults();
		testProcessor(scratch);
		testClassPathCatalog();
		testConfigurationDefaults();

		System.out.println("OK: PropertyCatalogTest, " + _passed + " checks passed.");
		System.exit(0);
	}

	private static void testLookup()
	{
		PropertyCatalog pc = new PropertyCatalog();
		pc.addJsonLine("{\"key\":\"<CM_NAME>.postponeTime\",\"level\":\"PUBLIC\",\"desc\":\"pattern postpone\"}");
		pc.addJsonLine("{\"key\":\"CmSummary.postponeTime\",\"level\":\"PUBLIC\",\"desc\":\"exact postpone\"}");
		pc.addJsonLine("{\"key\":\"<CM_NAME>.alarm.system.enabled.<COL_NAME>\",\"level\":\"ADVANCED\",\"desc\":\"alarm switch\"}");
		pc.addJsonLine("{\"key\":\"<CM_NAME>.alarm.system.enabled.<COL_NAME>.timeRange.cron\",\"level\":\"ADVANCED\",\"desc\":\"alarm cron\"}");
		pc.addJsonLine("{\"key\":\"CmActiveStatements.sample.showplan\",\"tools\":[\"ase\"],\"desc\":\"ase showplan\"}");
		pc.addJsonLine("{\"key\":\"CmActiveStatements.sample.showplan\",\"tools\":[\"sqlserver\",\"postgres\"],\"desc\":\"sqlserver showplan\"}");
		pc.addJsonLine("{\"key\":\"x.secret\",\"level\":\"INTERNAL\"}");
		pc.addJsonLine("{\"key\":\"x.window.width\",\"level\":\"UI_STATE\",\"desc\":\"width\"}");
		pc.addJsonLine("{\"key\":\"all.tools\",\"desc\":\"for all\"}");
		pc.addJsonLine("this is not json"); // skipped with a warning
		pc.addJsonLine("{\"key\":\"conn.only\",\"tools\":[\"collectors\"],\"desc\":\"collectors only\"}");
		pc.addJsonLine("{\"key\":\"reg.token\",\"tools\":[\"collectors\",\"central\"],\"desc\":\"both\"}");
		pc.addJsonLine("{\"key\":\"{CLASSNAME}.{KEY}.url\",\"desc\":\"curly pattern\"}");
		pc.addJsonLine("{\"key\":\"Pick.x\",\"tools\":[\"ase\"],\"desc\":\"pick ase\"}");
		pc.addJsonLine("{\"key\":\"Pick.x\",\"tools\":[\"collectors\"],\"desc\":\"pick collectors\"}");
		pc.addJsonLine("{\"key\":\"Pick.x\",\"desc\":\"pick all\"}");

		assertEquals("exact postpone",   pc.lookup("CmSummary.postponeTime", null).desc,         "exact before pattern");
		assertEquals("pattern postpone", pc.lookup("CmActiveStatements.postponeTime", null).desc, "pattern");
		assertTrue(pc.lookup("a.b.postponeTime", null) == null,                                   "a placeholder in the middle does not span a dot");
		assertEquals("alarm switch", pc.lookup("CmSummary.alarm.system.enabled.LockWaits", "ase").desc, "last placeholder");
		assertEquals("alarm cron",   pc.lookup("CmSummary.alarm.system.enabled.LockWaits.timeRange.cron", "ase").desc, "the most specific pattern wins");

		assertEquals("ase showplan",       pc.lookup("CmActiveStatements.sample.showplan", "ase").desc,       "per tool: ase");
		assertEquals("sqlserver showplan", pc.lookup("CmActiveStatements.sample.showplan", "postgres").desc,  "per tool: postgres");
		assertTrue(pc.lookup("CmActiveStatements.sample.showplan", "oracle") == null,                         "per tool: not for oracle");
		assertTrue(pc.lookup("CmActiveStatements.sample.showplan", null) != null,                             "no tool: any entry");
		assertEquals("for all", pc.lookup("all.tools", "oracle").desc, "no tools = all tools");

		assertTrue(pc.lookup("x.secret", null) == null,           "INTERNAL is not returned");
		assertTrue(pc.lookupAnyLevel("x.secret", null) != null,   "INTERNAL is known");
		assertTrue(pc.lookup("x.window.width", null) == null,     "UI_STATE is not returned");
		assertTrue(pc.lookup("no.such.key", null) == null,        "unknown key");

		// "collectors" = every collector tool, not DbxCentral
		assertEquals("collectors only", pc.lookup("conn.only", "oracle").desc, "collectors: a collector tool");
		assertTrue(pc.lookup("conn.only", "central") == null,                  "collectors: not for central");
		assertTrue(pc.lookup("conn.only", null) != null,                       "collectors: no tool = any");
		assertTrue(pc.lookup("reg.token", "central") != null && pc.lookup("reg.token", "rs") != null, "collectors + central: both");
		assertEquals("pick ase",        pc.lookup("Pick.x", "ase").desc,       "best: own tool first");
		assertEquals("pick collectors", pc.lookup("Pick.x", "db2").desc,       "best: then collectors");
		assertEquals("pick all",        pc.lookup("Pick.x", "central").desc,   "best: then all tools");
		assertTrue(  pc.lookup("Pick.x", "db2").isForTool("db2") && ! pc.lookup("Pick.x", "db2").isForTool("central"), "isForTool: collectors");
		assertEquals("curly pattern", pc.lookup("PersistWriterToHttpJson.Splunk.url", null).desc, "{CLASSNAME}.{KEY} is a pattern");
		assertEquals(15, pc.size(), "size (the bad line is skipped)");

		// Same key and tools: replaced (a @PropDoc text replaces a harvested one)
		pc.addJsonLine("{\"key\":\"all.tools\",\"desc\":\"for all v2\"}");
		assertEquals("for all v2", pc.lookup("all.tools", null).desc, "replaced");
		assertEquals(15, pc.size(), "size after replace");

		// A secret's default is not in the JSON for the UI
		pc.addJsonLine("{\"key\":\"x.password\",\"sensitive\":true,\"default\":\"s3cret\",\"desc\":\"pwd\"}");
		assertTrue( ! pc.lookup("x.password", null).toMap().containsKey("default"), "toMap: no default for a secret");

		// CM name lines (harvest): kept apart from the keys, per tool
		int before = pc.size();
		pc.addJsonLine("{\"cm\":\"CmNoSettings\",\"tools\":[\"ase\"],\"desc\":\"No settings\"}");
		pc.addJsonLine("{\"cm\":\"CmOsVmstat\",\"desc\":\"OS vmstat\"}");
		assertEquals(before, pc.size(), "CM names: not keys");
		assertEquals(null, pc.lookupAnyLevel("CmNoSettings", "ase"), "CM names: no lookup");
		assertEquals(2, pc.getCounterModels("ase").size(),     "CM names: ase has its own + the host monitor CM");
		assertEquals(1, pc.getCounterModels("central").size(), "CM names: DbxCentral only the host monitor CM");
		assertEquals("CM", pc.getCounterModels("ase").get(0).toMap().get("kind"), "CM names: kind CM in the API");

		// The processor's tool rules (PropDocProcessor.toolsFor)
		assertEquals("[sqlserver]",  Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune",              "CounterControllerSqlServer")), "toolsFor: class name suffix");
		assertEquals("[db2]",        Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune.config.dbms", "Db2Config")),                  "toolsFor: class name prefix");
		assertEquals("[ase]",        Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune.pcs.report.content.ase", "AseDbSize")),       "toolsFor: package part");
		assertEquals("[postgres]",   Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune.cache",       "ExecPlanCachePostgres")),      "toolsFor: vendor before collectors");
		assertEquals("[collectors]", Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune.cache",       "ExecPlanCache")),              "toolsFor: collector package");
		assertEquals("[collectors]", Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune",             "CounterCollectorThreadNoGui")), "toolsFor: collector class");
		assertEquals("[]",           Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune.utils",       "AseConnectionFactory")),       "toolsFor: shared utils stay all");
		assertEquals("[]",           Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune.pcs",         "PersistWriterJdbc")),          "toolsFor: DbxCentral's local metrics use it");
		assertEquals("[central]",    Arrays.toString(PropDocProcessor.toolsFor("com.dbxtune.central.pcs", "CentralPersistWriterJdbc")),   "toolsFor: central");
	}

	/** PropertyCatalog.getDefault(): per tool, only exact keys, only "config defaults" (DEFAULT_ constant or CM option) */
	private static void testDefaults()
	{
		PropertyCatalog pc = new PropertyCatalog();
		pc.addJsonLine("{\"key\":\"CmSummary.x\",\"tools\":[\"ase\",\"sqlserver\"],\"default\":\"60\",\"src\":\"CM:CmSummary\"}");
		pc.addJsonLine("{\"key\":\"CmSummary.x\",\"tools\":[\"postgres\"],\"default\":\"3600\",\"src\":\"CM:CmSummary\"}");
		pc.addJsonLine("{\"key\":\"a.const\",\"default\":\"42\",\"src\":\"com.dbxtune.A\"}");
		pc.addJsonLine("{\"key\":\"<CM_NAME>.postponeTime\",\"default\":\"0\",\"src\":\"com.dbxtune.cm.CountersModel\"}");
		pc.addJsonLine("{\"key\":\"Writer.url\",\"default\":\"http://localhost:80/x\",\"src\":\"PersistWriter:PersistWriterToHttpJson\"}");
		pc.addJsonLine("{\"key\":\"ENV_X\",\"kind\":\"ENV\",\"default\":\"1\",\"src\":\"com.dbxtune.utils.DbxEnvironment\"}");

		assertEquals("60",   pc.getDefault("CmSummary.x", "ase"),      "default: ase");
		assertEquals("3600", pc.getDefault("CmSummary.x", "postgres"), "default: postgres has its own");
		assertEquals(null,   pc.getDefault("CmSummary.x", "oracle"),   "default: not for oracle");
		assertEquals(null,   pc.getDefault("CmSummary.x", null),       "default: no tool + tools disagree = none");
		assertEquals("42",   pc.getDefault("a.const", null),           "default: DEFAULT_ constant, all tools");
		assertEquals("42",   pc.getDefault("a.const", "oracle"),       "default: all-tools entry for a tool");
		assertEquals(null,   pc.getDefault("CmWho.postponeTime", "ase"), "default: never from a pattern");
		assertEquals(null,   pc.getDefault("Writer.url", null),        "default: a harvested writer default is only shown");
		assertTrue(pc.lookup("Writer.url", null).defaultValue != null, "default: ... but it is shown");
		assertEquals(null,   pc.getDefault("ENV_X", null),             "default: not for an environment variable");
		assertEquals(null,   pc.getDefault("no.such.key", null),       "default: unknown key");

		assertEquals(null,   PropertyCatalog.toolFromAppName("DbxTune"), "app: DbxTune (no tool yet) = none");
	}

	/** Configuration: file value -> registered default -> dictionary default -> the caller's default (needs build/ on the class path) */
	private static void testConfigurationDefaults()
	{
		String retentionKey = "dbxtune.h2.RETENTION_TIME"; // CentralPersistWriterJdbc, DEFAULT 45000, central only
		String oldTranKey   = "CmSummary.alarm.system.if.oldestOpenTranInSec.gt"; // ase 60, postgres 3600 (CM option)
		String saveAppName  = com.dbxtune.Version.getAppName();
		try
		{
			com.dbxtune.Version.setAppName("DbxTuneCentral");
			com.dbxtune.utils.Configuration conf = new com.dbxtune.utils.Configuration();
			assertEquals(45000, conf.getIntProperty(retentionKey, 999), "conf: dictionary default wins over the caller's");
			assertEquals("45000", conf.getProperty(retentionKey),        "conf: dictionary default, no caller default");
			assertTrue( ! conf.hasProperty(retentionKey),                  "conf: hasProperty ignores the dictionary default");
			assertEquals("xyz", conf.getProperty("no.such.key.in.dict", "xyz"), "conf: unknown key -> the caller's default");
			assertEquals(null, conf.getProperty("no.such.key.in.dict"),  "conf: unknown key, no caller default -> null");
			assertEquals(null, conf.getProperty("PersistWriterToHttpJson.url", null), "conf: harvested writer default is not used");

			conf.setProperty(retentionKey, "1234");
			assertEquals(1234, conf.getIntProperty(retentionKey, 999),   "conf: the file value wins");
			assertTrue(conf.hasProperty(retentionKey),                     "conf: hasProperty with a file value");
			conf.remove(retentionKey);

			com.dbxtune.utils.Configuration.registerDefaultValue(retentionKey, 777);
			assertEquals(777, conf.getIntProperty(retentionKey, 999),    "conf: a registered default wins over the dictionary");
			com.dbxtune.utils.Configuration.removeAllRegisterDefaultValues();

			conf.setProperty(retentionKey, com.dbxtune.utils.Configuration.USE_DEFAULT_PREFIX + "555");
			assertEquals("45000", conf.getProperty(retentionKey),        "conf: USE_DEFAULT: -> the dictionary default");
			conf.remove(retentionKey);

			com.dbxtune.Version.setAppName("PostgresTune");
			assertEquals(3600, conf.getIntProperty(oldTranKey, 1),       "conf: per tool (postgres)");
			assertEquals(null, conf.getProperty(retentionKey),           "conf: a central key is not for postgres");
			com.dbxtune.Version.setAppName("AseTune");
			assertEquals(60,   conf.getIntProperty(oldTranKey, 1),       "conf: per tool (ase), cache follows the app name");
		}
		finally
		{
			com.dbxtune.Version.setAppName(saveAppName);
		}
	}

	private static void testToolNames()
	{
		assertEquals("sqlserver", PropertyCatalog.toolFromFileName("sqlserver.GENERIC.conf"),                     "file: sqlserver");
		assertEquals("ase",       PropertyCatalog.toolFromFileName("/x/y/ase.GENERIC.ALL.conf"),                  "file: ase");
		assertEquals("central",   PropertyCatalog.toolFromFileName("C:\\dbxc\\conf\\DBX_CENTRAL.conf"),            "file: central");
		assertEquals(null,        PropertyCatalog.toolFromFileName("PROD_A1_ASE.conf"),                           "file: unknown");
		assertEquals("sqlserver", PropertyCatalog.toolFromAppName("SqlServerTune"),  "app: SqlServerTune");
		assertEquals("central",   PropertyCatalog.toolFromAppName("DbxTuneCentral"), "app: DbxTuneCentral");
		assertEquals("ase",       PropertyCatalog.toolFromAppName("AseTune"),        "app: AseTune");
	}

	private static void testSinceTokens()
	{
		assertEquals(Arrays.asList("CmX.sample.showplan", "sample.showplan"), Arrays.asList(PropDocSince.tokens("CmX.sample.showplan")), "tokens: CM key");
		assertEquals(Arrays.asList("postponeTime"),                           Arrays.asList(PropDocSince.tokens("<CM_NAME>.postponeTime")), "tokens: pattern");
		assertEquals(Arrays.asList("a.b"),                                    Arrays.asList(PropDocSince.tokens("a.b")), "tokens: 2 words");
		assertEquals(Arrays.asList("ObjectLookupInspectorAse.ddl.table.useSql", "ddl.table.useSql", "table.useSql"),
		             Arrays.asList(PropDocSince.tokens("<APP_NAME>.ObjectLookupInspectorAse.ddl.table.useSql")), "tokens: pattern, the literal part and its suffixes");
	}

	/** Compile with the processor: entries, defaults, INTERNAL, prefix, and the merge on an incremental compile */
	private static void testProcessor(File scratch)
	throws Exception
	{
		JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
		if (javac == null)
		{
			System.out.println("SKIPPED: testProcessor (no JDK compiler)");
			return;
		}
		deleteDir(scratch);
		File srcA = new File(scratch, "src/com/dbxtune/cm/sqlserver/PdA.java");
		File srcB = new File(scratch, "src/pdtest/PdB.java");
		File out  = new File(scratch, "out");
		srcA.getParentFile().mkdirs();
		srcB.getParentFile().mkdirs();
		out.mkdirs();

		write(srcA, "package com.dbxtune.cm.sqlserver;\n"
				+ "import com.dbxtune.utils.propdoc.PropDoc;\n"
				+ "public class PdA {\n"
				+ "  @PropDoc(desc = \"Seconds \\\"between\\\" samples\", unit = \"seconds\")\n"
				+ "  public static final String PROPKEY_sampleTime = \"offline.sampleTime\";\n"
				+ "  public static final int    DEFAULT_sampleTime = 30;\n"
				+ "  @PropDoc(desc = \"part\", prefix = \"<CM_NAME>.\")\n"
				+ "  public static final String PROPKEY_postpone = \"postponeTime\";\n"
				+ "  @PropDoc(desc = \"secret text\", level = PropDoc.Level.INTERNAL)\n"
				+ "  public static final String PROPKEY_secret = \"x.secret\";\n"
				+ "  public static final String DEFAULT_secret = \"abc\";\n"
				+ "  @PropDoc(prefix = \"llm.<PROVIDER>.\", desc = \"provider max tokens\")\n"
				+ "  @PropDoc(prefix = \"llm.<PROVIDER>.<MODEL>.\", desc = \"model max tokens\")\n"
				+ "  public static final String PROPKEY_PART_maxTokens = \"maxTokens\";\n"
				+ "  public static final String PROPKEY_plain = \"a.plain\";\n"        // no @PropDoc: undocumented, with its default
				+ "  public static final int    DEFAULT_plain = 5;\n"
				+ "  public static final String PROPKEY_PART_other = \"x.part\";\n"   // a part: skipped
				+ "  public static final String PROPKEY_nodot = \"nodot\";\n"         // no dot: skipped
				+ "  @PropDoc(level = PropDoc.Level.UI_STATE, desc = \"gui state\")\n"
				+ "  public static class Inner {\n"
				+ "    public static final String PROPKEY_width = \"c.window.width\";\n"
				+ "    public static final int    DEFAULT_width = 800;\n"
				+ "  }\n"
				+ "}\n");
		write(srcB, "package pdtest;\n"
				+ "import com.dbxtune.utils.propdoc.PropDoc;\n"
				+ "public class PdB {\n"
				+ "  @PropDoc(desc = \"B key\", sensitive = true)\n"
				+ "  public static final String PROPKEY_pw = \"b.password\";\n"
				+ "}\n");

		String processorJar = findProcessorJar();
		int rc = javac.run(null, null, null, "-proc:full", "-processorpath", processorJar, "-cp", processorJar, "-d", out.getPath(), srcA.getPath(), srcB.getPath());
		assertEquals(0, rc, "javac rc (full)");

		File jsonl = new File(out, PropDocProcessor.OUTPUT_FILE);
		PropertyCatalog pc = load(jsonl);
		PropertyCatalog.Entry e = pc.lookup("offline.sampleTime", "sqlserver");
		assertTrue(e != null, "offline.sampleTime written");
		assertEquals("Seconds \"between\" samples", e.desc, "desc with quotes");
		assertEquals("30",      e.defaultValue, "default from DEFAULT_xxx");
		assertEquals("int",     e.type,         "type from DEFAULT_xxx");
		assertEquals("seconds", e.unit,         "unit");
		assertTrue(e.tools.contains("sqlserver"), "tools from the package");
		assertTrue(pc.lookup("CmWho.postponeTime", "sqlserver") != null, "prefix <CM_NAME>.");
		assertTrue(pc.lookupAnyLevel("x.secret", null) != null, "INTERNAL listed");
		String text = new String(Files.readAllBytes(jsonl.toPath()), StandardCharsets.UTF_8);
		assertTrue(text.contains("secret text"), "INTERNAL: the desc is in the file (the config file editor shows it, with a disclaimer)");
		assertTrue(pc.lookup("x.secret", null) == null, "INTERNAL: still hidden from lookup()");
		assertEquals("abc", pc.getDefault("x.secret", "sqlserver"), "INTERNAL: the default is kept (Configuration uses it)");
		assertTrue(pc.lookup("b.password", null).sensitive, "sensitive");
		assertEquals("provider max tokens", pc.lookup("llm.claude.maxTokens", null).desc,       "repeated @PropDoc: 1st");
		assertEquals("model max tokens",    pc.lookup("llm.vertex.opus-high.maxTokens", null).desc, "repeated @PropDoc: 2nd (more specific pattern)");

		PropertyCatalog.Entry plain = pc.lookupAnyLevel("a.plain", "sqlserver");
		assertTrue(plain != null && plain.undocumented && "INTERNAL".equals(plain.level), "undocumented PROPKEY_ listed as INTERNAL");
		assertTrue(pc.lookup("a.plain", "sqlserver") == null,      "undocumented: never shown");
		assertEquals("5", pc.getDefault("a.plain", "sqlserver"),   "undocumented: the default is known");
		assertTrue(pc.lookupAnyLevel("x.part", null) == null,      "PROPKEY_PART_: skipped");
		assertTrue(pc.lookupAnyLevel("nodot", null) == null,       "a value without a dot: skipped");
		PropertyCatalog.Entry width = pc.lookupAnyLevel("c.window.width", null);
		assertTrue(width != null && ! width.undocumented && "UI_STATE".equals(width.level), "class level @PropDoc: UI_STATE, not undocumented");
		assertEquals("800", pc.getDefault("c.window.width", "sqlserver"), "class level: the default is known");
		assertTrue(pc.getClassDoc("com.dbxtune.cm.sqlserver.PdA$Inner") != null, "class level: getClassDoc (nested, $ name)");
		assertTrue(pc.getClassDoc("com.dbxtune.cm.sqlserver.PdA") == null,       "class level: not on the outer class");

		// An undocumented line never replaces a described entry, and a described one wins in lookups
		PropertyCatalog pc2 = new PropertyCatalog();
		pc2.addJsonLine("{\"key\":\"m.k\",\"tools\":[\"central\"],\"desc\":\"described\",\"src\":\"com.x.A\"}");
		pc2.addJsonLine("{\"key\":\"m.k\",\"tools\":[\"central\"],\"level\":\"INTERNAL\",\"undocumented\":true,\"src\":\"com.x.B\"}");
		assertEquals("described", pc2.lookup("m.k", "central").desc, "undocumented does not replace a described entry");
		pc2.addJsonLine("{\"key\":\"m.all\",\"desc\":\"for all\",\"src\":\"com.x.MailUtil\"}");
		pc2.addJsonLine("{\"key\":\"m.all\",\"tools\":[\"central\"],\"level\":\"INTERNAL\",\"undocumented\":true,\"src\":\"com.x.B\"}");
		assertEquals("for all", pc2.lookup("m.all", "central").desc, "a described all-tools entry wins over an undocumented tool entry");

		// Incremental: compile only B (changed); A's lines must stay
		write(srcB, new String(Files.readAllBytes(srcB.toPath()), StandardCharsets.UTF_8).replace("B key", "B key v2"));
		rc = javac.run(null, null, null, "-proc:full", "-processorpath", processorJar, "-cp", processorJar + File.pathSeparator + out.getPath(), "-d", out.getPath(), srcB.getPath());
		assertEquals(0, rc, "javac rc (incremental)");
		pc = load(jsonl);
		assertEquals("B key v2", pc.lookup("b.password", null).desc, "incremental: B replaced");
		assertTrue(pc.lookup("offline.sampleTime", null) != null,   "incremental: A kept");

		// Incremental: the annotation removed from B -> its line is gone
		write(srcB, "package pdtest;\npublic class PdB {\n  public static final String PROPKEY_pw = \"b.password\";\n}\n");
		rc = javac.run(null, null, null, "-proc:full", "-processorpath", processorJar, "-cp", processorJar + File.pathSeparator + out.getPath(), "-d", out.getPath(), srcB.getPath());
		assertEquals(0, rc, "javac rc (annotation removed)");
		pc = load(jsonl);
		assertTrue(pc.lookup("b.password", null) == null,         "removed annotation: line gone");
		assertTrue(pc.lookup("offline.sampleTime", null) != null, "removed annotation: A kept");

		deleteDir(scratch);
	}

	/** The real catalog on the class path (needs build/ from 'ant compile' and the committed propdoc_cm.jsonl) */
	private static void testClassPathCatalog()
	{
		PropertyCatalog pc = PropertyCatalog.getInstance();
		assertTrue(pc.size() > 500, "class path catalog has entries: " + pc.size());

		PropertyCatalog.Entry e = pc.lookup("AlarmWriterToMail.smtp.hostname", "sqlserver");
		assertTrue(e != null && e.desc != null && ! e.desc.isEmpty(), "harvested AlarmWriterToMail.smtp.hostname");

		// The tool scopes in the real catalog
		assertTrue(pc.lookup("AlarmWriterToMail.smtp.hostname", "central") != null,    "real: alarm writers are for DbxCentral too");
		assertTrue(pc.lookup("PersistWriterToDbxCentral.url", "central") == null,       "real: harvested persist writer = collectors");
		assertTrue(pc.lookup("PersistWriterToDbxCentral.url", "postgres") != null,      "real: ... for a collector");
		assertTrue(pc.lookup("conn.dbmsDisplayName", "central") == null,                "real: CounterCollectorThreadNoGui = collectors");
		assertTrue(pc.lookup("DbxTune.central.registration.token", "central") != null
		        && pc.lookup("DbxTune.central.registration.token", "ase") != null,      "real: the registration token is for both");
		assertTrue(pc.lookup("PersistentCounterHandler.WriterClass", "central") != null, "real: DbxCentral's local metrics use PersistentCounterHandler");
		assertTrue(pc.lookup("CounterControllerSqlServer.deadlock.blitzLock.force", "ase") == null, "real: CounterControllerSqlServer = sqlserver");
		assertTrue(e.since != null && e.since.matches("\\d{4}-\\d{2}-\\d{2}"), "since date: " + (e == null ? null : e.since));

		List<PropertyCatalog.Entry> all = pc.getAll();
		for (PropertyCatalog.Entry x : all)
		{
			if (x.isVisible() && (x.desc == null || x.desc.isEmpty()))
				throw new AssertionError("visible entry without a description: " + x.key);
		}
		_passed++;
	}

	private static String findProcessorJar()
	{
		for (String p : System.getProperty("java.class.path").split(File.pathSeparator))
		{
			if (p.endsWith("dbxtune-propdoc.jar"))
				return p;
		}
		File f = new File("lib/dbxtune-propdoc.jar");
		if (f.exists())
			return f.getPath();
		throw new RuntimeException("lib/dbxtune-propdoc.jar not found (run from the repo root, or put it on the class path)");
	}

	private static PropertyCatalog load(File jsonl)
	throws Exception
	{
		PropertyCatalog pc = new PropertyCatalog();
		for (String line : Files.readAllLines(jsonl.toPath(), StandardCharsets.UTF_8))
		{
			if ( ! line.trim().isEmpty() )
				pc.addJsonLine(line);
		}
		return pc;
	}

	private static void write(File f, String s)
	throws Exception
	{
		Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8));
	}

	private static void deleteDir(File dir)
	{
		File[] files = dir.listFiles();
		if (files != null)
			for (File f : files)
				deleteDir(f);
		dir.delete();
	}
}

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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.dbxtune.CounterController;
import com.dbxtune.Version;
import com.dbxtune.alarm.writers.IAlarmWriter;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.pcs.PersistWriterToDbxCentral;
import com.dbxtune.pcs.PersistWriterToHttpJson;
import com.dbxtune.pcs.PersistWriterToInfluxDb;
import com.dbxtune.pcs.report.DailySummaryReportFactory;
import com.dbxtune.pcs.report.senders.ReportSenderToMail;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Collects the descriptions that already exist in {@link CmSettingsHelper} lists (CM options, CM alarms,
 * AlarmWriters, the Daily Summary Report sender, the PCS writers) into <code>propdoc_cm.jsonl</code>.
 * <p>
 * Two steps (see the ant target <code>propdoc-cm</code>):
 * <ol>
 *   <li><code>XxxTune --propCatalogNoGui &lt;file&gt;</code>: one JVM per tool creates its CMs without a connection
 *       (as <code>--cfgWizardNoGui</code> does) and calls {@link #writeToolFile(String)}</li>
 *   <li><code>java com.dbxtune.utils.propdoc.PropCatalogHarvest &lt;out&gt; &lt;tool file&gt;...</code> merges them:
 *       the same key with the same text in several tools becomes one entry</li>
 * </ol>
 */
public class PropCatalogHarvest
{
	private static final ObjectMapper _om = new ObjectMapper();

	/**
	 * Write one JSON line per setting of this tool (the CMs must already be created).
	 * @return number of entries written
	 */
	public static int writeToolFile(String filename)
	throws IOException
	{
		String tool = PropertyCatalog.toolFromAppName(Version.getAppName());

		// key -> line (the first one wins: a CM can list the same key twice)
		Map<String, ObjectNode> entries = new TreeMap<>();
		// Every CM of the tool, also those without settings of their own: {"cm":"CmXxx","tools":[...],"desc":"display name"} (for <CM_NAME> in the config file editor)
		Map<String, ObjectNode> cms = new TreeMap<>();

		for (CountersModel cm : CounterController.getInstance().getCmList())
		{
			String src = "CM:" + cm.getName();
			// The host monitor CMs (CmOsXxx) are the same in every tool, and DbxCentral has them too (DBX_CENTRAL.conf): for all tools
			String cmTool = cm.getClass().getName().startsWith("com.dbxtune.cm.os.") ? null : tool;
			if (cm.getName() != null && ! cms.containsKey(cm.getName()))
			{
				ObjectNode n = _om.createObjectNode();
				n.put("cm", cm.getName());
				if (cmTool != null)
					n.putArray("tools").add(cmTool);
				n.put("desc", toPlainText(cm.getDisplayName()));
				cms.put(cm.getName(), n);
			}
			try { add(entries, cm.getLocalSettings(),      cmTool, src, "PUBLIC");   } catch (RuntimeException ex) { System.out.println("WARNING: " + src + ".getLocalSettings(): "      + ex); }
			try { add(entries, cm.getLocalAlarmSettings(), cmTool, src, "ADVANCED"); } catch (RuntimeException ex) { System.out.println("WARNING: " + src + ".getLocalAlarmSettings(): " + ex); }
		}

		// Not tool specific, but written by every tool (the merge makes them "all tools" when the text is the same)
		for (Class<?> clazz : new org.reflections.Reflections("com.dbxtune.alarm.writers").getSubTypesOf(IAlarmWriter.class))
		{
			if (clazz.isInterface() || java.lang.reflect.Modifier.isAbstract(clazz.getModifiers()))
				continue;
			String src = "AlarmWriter:" + clazz.getSimpleName();
			try
			{
				IAlarmWriter writer = (IAlarmWriter) clazz.getDeclaredConstructor().newInstance();
				add(entries, writer.getAvailableSettings(), null, src, "PUBLIC");
				add(entries, writer.getAvailableFilters(),  null, src, "PUBLIC");
			}
			catch (Exception | LinkageError ex) { System.out.println("WARNING: " + src + ": " + ex); }
		}
		try { add(entries, DailySummaryReportFactory      .getAvailableSettings(), null, "DailySummaryReport",                    "PUBLIC"); } catch (Exception ex) { System.out.println("WARNING: DailySummaryReportFactory: " + ex); }
		try { add(entries, new ReportSenderToMail()       .getAvailableSettings(), null, "ReportSender:ReportSenderToMail",       "PUBLIC"); } catch (Exception ex) { System.out.println("WARNING: ReportSenderToMail: "        + ex); }
		try { add(entries, new PersistWriterToDbxCentral().getAvailableSettings(), PropertyCatalog.COLLECTORS, "PersistWriter:PersistWriterToDbxCentral", "PUBLIC"); } catch (Exception ex) { System.out.println("WARNING: PersistWriterToDbxCentral: " + ex); }
		try { add(entries, new PersistWriterToHttpJson()  .getAvailableSettings(), PropertyCatalog.COLLECTORS, "PersistWriter:PersistWriterToHttpJson",   "PUBLIC"); } catch (Exception ex) { System.out.println("WARNING: PersistWriterToHttpJson: "   + ex); }
		try { add(entries, new PersistWriterToInfluxDb()  .getAvailableSettings(), PropertyCatalog.COLLECTORS, "PersistWriter:PersistWriterToInfluxDb",   "PUBLIC"); } catch (Exception ex) { System.out.println("WARNING: PersistWriterToInfluxDb: "   + ex); }

		StringBuilder sb = new StringBuilder();
		for (ObjectNode n : entries.values())
			sb.append(_om.writeValueAsString(n)).append('\n');
		for (ObjectNode n : cms.values())
			sb.append(_om.writeValueAsString(n)).append('\n');
		Files.write(new File(filename).toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
		return entries.size();
	}

	private static void add(Map<String, ObjectNode> entries, List<CmSettingsHelper> list, String tool, String src, String level)
	{
		if (list == null)
			return;

		String home = System.getProperty("user.home");
		for (CmSettingsHelper sh : list)
		{
			String key = sh.getPropName();
			if (key == null || key.trim().isEmpty() || entries.containsKey(key))
				continue;

			String desc = toPlainText(sh.getDescription());
			if (desc.isEmpty())
				desc = toPlainText(sh.getName());
			if (desc.isEmpty())
				continue;

			// Writers (and CmOsXxx) are for all tools, but some texts name the tool ("starting SqlServerTune with -D..."): one text for all
			if ((tool == null || PropertyCatalog.COLLECTORS.equals(tool)) && Version.getAppName() != null)
				desc = desc.replace(Version.getAppName(), "XxxTune");

			ObjectNode n = _om.createObjectNode();
			n.put("key", key);
			n.put("level", level);
			if (tool != null)
				n.putArray("tools").add(tool);
			n.put("desc", desc);
			if (sh.getDataType() != null)
				n.put("type", sh.getDataType().getSimpleName());
			// The check of a value (RegExpInputValidator, ...): DbxCentral's config file editor runs the same class (the type check is InputValidatorBasic)
			if (sh.getInputValidator() != null && ! (sh.getInputValidator() instanceof CmSettingsHelper.InputValidatorBasic))
				n.put("validator", sh.getInputValidator().getClass().getName());

			// A default that holds a path of the machine that ran the harvest does not belong in the catalog
			String def = sh.getDefaultValue();
			if (def != null && ! (home != null && def.contains(home)) && ! def.contains(System.getProperty("java.io.tmpdir", "\u0000")))
				n.put("default", def);

			n.put("src", src);
			entries.put(key, n);
		}
	}

	/** The CmSettingsHelper texts are often Swing HTML: make them plain text (line breaks are kept as \n) */
	static String toPlainText(String str)
	{
		if (str == null)
			return "";
		String s = str.trim();

		// Only a Swing HTML text is stripped: a plain text may mention a tag ("if the content starts with <html>")
		if (s.regionMatches(true, 0, "<html>", 0, 6))
		{
			// <pre> blocks keep their lines; elsewhere a newline in the HTML source is just a space
			StringBuilder sb = new StringBuilder();
			java.util.regex.Matcher pre = java.util.regex.Pattern.compile("(?is)<pre>(.*?)</pre>").matcher(s);
			int last = 0;
			while (pre.find())
			{
				sb.append(s.substring(last, pre.start()).replaceAll("\\s*[\\r\\n]+\\s*", " "));
				sb.append('\n').append(pre.group(1).replace("\r", "").replace("\n", "\u0001")).append('\n');
				last = pre.end();
			}
			sb.append(s.substring(last).replaceAll("\\s*[\\r\\n]+\\s*", " "));
			s = sb.toString();

			s = s.replaceAll("(?i)<code>(.*?)</code>", "`$1`");
			s = s.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)<li\\b[^>]*>", "\n- ").replaceAll("(?i)</?(p|ul|ol|tr|div|h[1-6])\\b[^>]*>", "\n");
			s = StringUtil.stripHtml(s);
			s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
		}
		s = s.replace("\r", "");
		s = s.replaceAll("[ \\t]+", " ");          // spaces, not newlines (a <pre> keeps its indent: \u0001 below)
		s = s.replaceAll(" *\\n *", "\n");         // no spaces around a newline
		s = s.replaceAll("\\n{2,}", "\n");         // no empty lines
		s = s.replace('\u0001', '\n');
		return s.trim();
	}

	/**
	 * Merge the tool files into one file.
	 * <p>
	 * Per key: tools with the same text share one entry (their "tools" are joined). Entries without "tools"
	 * (AlarmWriters, report sender, PCS writers: for all tools) with the same text become one entry.
	 * The CM name lines (<code>{"cm":...}</code>) are merged the same way and written last.
	 *
	 * @param args out-file tool-file...
	 */
	public static void main(String[] args)
	throws IOException
	{
		if (args.length < 2)
		{
			System.out.println("Usage: PropCatalogHarvest <out-file> <tool-file>...");
			System.exit(1);
		}

		// key -> desc -> merged node (tools are added)
		Map<String, Map<String, ObjectNode>> merged = new TreeMap<>();
		int toolFiles = 0;
		for (int i = 1; i < args.length; i++)
		{
			File f = new File(args[i]);
			if ( ! f.exists() )
			{
				System.out.println("WARNING: no file '" + f + "' (that tool failed?), skipped.");
				continue;
			}
			toolFiles++;
			for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8))
			{
				if (line.trim().isEmpty())
					continue;
				ObjectNode n = (ObjectNode) _om.readTree(line);
				// A CM name line ({"cm":...}): one line per name and display name, the tools joined (the "~cm~" key sorts them after the keys)
				String key  = n.has("cm") ? "~cm~" + n.get("cm").asText() : n.get("key").asText();
				// Tools share an entry only when the text AND the default (and type) are the same (CmSummary has another default in Postgres)
				String desc = n.get("desc").asText() + "\u0000" + n.path("default").asText("<none>") + "\u0000" + n.path("type").asText("");
				Map<String, ObjectNode> byDesc = merged.computeIfAbsent(key, k -> new LinkedHashMap<>());
				ObjectNode existing = byDesc.get(desc);
				if (existing == null)
				{
					byDesc.put(desc, n);
				}
				else if (n.has("tools"))
				{
					Set<String> tools = new LinkedHashSet<>();
					for (JsonNode t : existing.path("tools")) tools.add(t.asText());
					for (JsonNode t : n.path("tools"))        tools.add(t.asText());
					ArrayNode arr = existing.putArray("tools");
					tools.forEach(arr::add);
				}
			}
		}

		List<String> out = new ArrayList<>();
		for (Map<String, ObjectNode> byDesc : merged.values())
		{
			for (ObjectNode n : byDesc.values())
				out.add(_om.writeValueAsString(n));
		}
		Files.write(new File(args[0]).toPath(), (String.join("\n", out) + "\n").getBytes(StandardCharsets.UTF_8));
		System.out.println("PropCatalogHarvest: " + out.size() + " entries from " + toolFiles + " tool file(s) written to '" + args[0] + "'.");
	}
}

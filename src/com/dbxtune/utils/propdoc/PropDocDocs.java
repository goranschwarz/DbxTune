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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Writes the property documentation from the property dictionary ({@link PropertyCatalog}):
 * <ul>
 *   <li><code>&lt;out-dir&gt;/dbxtune_properties.html</code> - one self-contained page: search, tool selector, advanced on/off</li>
 *   <li><code>&lt;out-dir&gt;/properties/*.md</code> - one Markdown file per tool (renders on GitHub), and a README.md index</li>
 * </ul>
 * Only PUBLIC and ADVANCED entries (INTERNAL, UI_STATE and undocumented keys are left out).
 * <p>
 * Usage: <code>PropDocDocs &lt;out-dir&gt;</code> (ant propdoc-docs, part of ant dist)
 */
public class PropDocDocs
{
	/** Tool name -> what it is called in the docs ("" = for every tool) */
	private static final Map<String, String> TOOLS = new LinkedHashMap<>();
	static
	{
		TOOLS.put("all",       "All tools (common)");
		TOOLS.put("collectors", "All collectors (not DbxCentral)");
		TOOLS.put("central",   "DbxCentral");
		TOOLS.put("ase",       "AseTune (Sybase/SAP ASE)");
		TOOLS.put("sqlserver", "SqlServerTune (Microsoft SQL Server)");
		TOOLS.put("postgres",  "PostgresTune (PostgreSQL)");
		TOOLS.put("oracle",    "OracleTune (Oracle)");
		TOOLS.put("mysql",     "MySqlTune (MySQL / MariaDB)");
		TOOLS.put("db2",       "Db2Tune (IBM Db2 LUW)");
		TOOLS.put("hana",      "HanaTune (SAP HANA)");
		TOOLS.put("iq",        "IqTune (SAP IQ)");
		TOOLS.put("rs",        "RsTune (SAP Replication Server)");
		TOOLS.put("rax",       "RaxTune (SAP Replication Agent)");
	}

	private static final Map<String, String> KINDS = new LinkedHashMap<>();
	static
	{
		KINDS.put("PROPERTY",        "Configuration properties (.conf / .properties files)");
		KINDS.put("CMDLINE",         "Command line switches kept as properties");
		KINDS.put("SYSTEM_PROPERTY", "Java system properties (-Dkey=value)");
		KINDS.put("ENV",             "Environment variables");
	}

	public static void main(String[] args)
	throws Exception
	{
		if (args.length < 1)
		{
			System.out.println("Usage: PropDocDocs <out-dir>");
			System.exit(1);
		}
		File outDir = new File(args[0]);
		File mdDir  = new File(outDir, "properties");
		mdDir.mkdirs();

		List<PropertyCatalog.Entry> entries = new ArrayList<>();
		for (PropertyCatalog.Entry e : PropertyCatalog.getInstance().getAll())
		{
			if (e.isVisible() && ! e.undocumented && e.desc != null && ! e.desc.trim().isEmpty())
				entries.add(e);
		}
		entries.sort((a, b) -> a.key.compareToIgnoreCase(b.key));

		// Markdown: one file per tool
		StringBuilder index = new StringBuilder();
		index.append("# DbxTune configuration properties\n\n");
		index.append("Generated from the property dictionary (the `@PropDoc` descriptions in the source code) by `ant propdoc-docs`. Do not edit.\n");
		index.append("The same information, searchable: [dbxtune_properties.html](../dbxtune_properties.html), and in DbxCentral at `/property-catalog`.\n\n");
		index.append("| Tool | Properties |\n|---|---:|\n");
		for (Map.Entry<String, String> t : TOOLS.entrySet())
		{
			List<PropertyCatalog.Entry> forTool = new ArrayList<>();
			for (PropertyCatalog.Entry e : entries)
			{
				boolean common = e.tools.isEmpty();
				if ("all".equals(t.getKey()) ? common : e.tools.contains(t.getKey()))
					forTool.add(e);
			}
			if (forTool.isEmpty())
				continue;
			String file = "PROPERTIES_" + t.getKey() + ".md";
			Files.write(new File(mdDir, file).toPath(), markdown(t.getValue(), t.getKey(), forTool).getBytes(StandardCharsets.UTF_8));
			index.append("| [").append(t.getValue()).append("](").append(file).append(") | ").append(forTool.size()).append(" |\n");
		}
		Files.write(new File(mdDir, "README.md").toPath(), index.toString().getBytes(StandardCharsets.UTF_8));

		// HTML: one page, the entries as JSON
		Files.write(new File(outDir, "dbxtune_properties.html").toPath(), html(entries).getBytes(StandardCharsets.UTF_8));

		System.out.println("PropDocDocs: " + entries.size() + " properties written to '" + outDir + "' (dbxtune_properties.html and properties/*.md).");
	}

	//--------------------------------------------------------------------------
	// Markdown
	//--------------------------------------------------------------------------
	private static String markdown(String title, String tool, List<PropertyCatalog.Entry> entries)
	{
		StringBuilder sb = new StringBuilder();
		sb.append("# ").append(title).append(" - properties\n\n");
		sb.append("Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  \n");
		sb.append("[All tools](README.md)");
		if ( ! "all".equals(tool) )
			sb.append(" · [Properties common to all tools](PROPERTIES_all.md)");
		if ( ! "all".equals(tool) && ! "central".equals(tool) && ! "collectors".equals(tool) )
			sb.append(" · [Properties for all collectors](PROPERTIES_collectors.md)");
		sb.append("\n\n");
		sb.append("`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.\n\n");

		for (Map.Entry<String, String> kind : KINDS.entrySet())
		{
			// first word of the key -> entries
			Map<String, List<PropertyCatalog.Entry>> groups = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			for (PropertyCatalog.Entry e : entries)
			{
				if (kind.getKey().equals(e.kind))
					groups.computeIfAbsent(group(e), k -> new ArrayList<>()).add(e);
			}
			if (groups.isEmpty())
				continue;

			sb.append("## ").append(kind.getValue()).append("\n\n");
			for (Map.Entry<String, List<PropertyCatalog.Entry>> g : groups.entrySet())
			{
				sb.append("### ").append(mdEsc(g.getKey())).append("\n\n");
				sb.append("| Property | Default | Description |\n|---|---|---|\n");
				for (PropertyCatalog.Entry e : g.getValue())
				{
					sb.append("| `").append(e.key.replace("|", "\\|")).append("`");
					if ("ADVANCED".equals(e.level)) sb.append("<br>**ADVANCED**");
					sb.append(" | ").append(mdDefault(e));
					sb.append(" | ").append(mdEsc(e.desc).replace("\n", "<br>"));
					sb.append(mdNotes(e));
					sb.append(" |\n");
				}
				sb.append("\n");
			}
		}
		return sb.toString();
	}

	private static String mdDefault(PropertyCatalog.Entry e)
	{
		if (e.sensitive || e.defaultValue == null || e.defaultValue.isEmpty())
			return "";
		return "`" + e.defaultValue.replace("|", "\\|").replace("`", "'") + "`" + (e.unit != null && ! e.unit.isEmpty() ? " " + e.unit : "");
	}

	private static String mdNotes(PropertyCatalog.Entry e)
	{
		List<String> notes = new ArrayList<>();
		if (e.unit != null && ! e.unit.isEmpty() && (e.defaultValue == null || e.defaultValue.isEmpty())) notes.add("unit: " + e.unit);
		if (e.deprecated)      notes.add(e.replacedBy != null ? "deprecated, use `" + e.replacedBy + "`" : "deprecated");
		if (e.restartRequired) notes.add("restart required");
		if (e.sensitive)       notes.add("secret");
		if (e.since != null)   notes.add("since " + e.since);
		return notes.isEmpty() ? "" : "<br>*" + String.join(", ", notes) + "*";
	}

	/** Plain text for a table cell: | would break the table, < > outside `code` would be read as HTML (inside `code` they are shown as they are) */
	private static String mdEsc(String s)
	{
		String[] parts = s.replace("|", "\\|").split("`", -1);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < parts.length; i++)
		{
			if (i > 0)
				sb.append('`');
			// even parts are text, odd parts are inside `code`
			sb.append(i % 2 == 0 ? parts[i].replace("<", "&lt;").replace(">", "&gt;") : parts[i]);
		}
		return sb.toString();
	}

	/** The group of a key: its first word ("CmSummary", "AlarmWriterToMail", "DbxCentral"), a placeholder -> "Any Counter Model" etc */
	static String group(PropertyCatalog.Entry e)
	{
		String key = e.key;
		int dot = key.indexOf('.');
		String first = dot > 0 ? key.substring(0, dot) : key;
		if (first.equals("<CM_NAME>") || first.equals("<CMNAME>"))
			return "Any Counter Model (<CM_NAME>)";
		if (first.equals("<AlarmWriterName>"))
			return "Any Alarm Writer (<AlarmWriterName>)";
		if (first.startsWith("<") || first.startsWith("{"))
			return "Other (" + first + ")";
		return first;
	}

	//--------------------------------------------------------------------------
	// HTML
	//--------------------------------------------------------------------------
	private static String html(List<PropertyCatalog.Entry> entries)
	throws Exception
	{
		List<Map<String, Object>> rows = new ArrayList<>();
		for (PropertyCatalog.Entry e : entries)
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("k", e.key);
			m.put("g", group(e));
			m.put("l", e.level);
			m.put("n", e.kind);
			m.put("t", new ArrayList<>(e.tools));
			m.put("d", e.desc);
			if ( ! e.sensitive && e.defaultValue != null && ! e.defaultValue.isEmpty()) m.put("v", e.defaultValue);
			if (e.unit != null && ! e.unit.isEmpty()) m.put("u", e.unit);
			if (e.since != null) m.put("s", e.since);
			if (e.restartRequired) m.put("r", true);
			if (e.sensitive) m.put("x", true);
			if (e.deprecated) m.put("o", e.replacedBy != null ? e.replacedBy : "");
			rows.add(m);
		}
		// "</" inside a <script> would end it
		String json = new ObjectMapper().writeValueAsString(rows).replace("</", "<\\/");
		String tools = new ObjectMapper().writeValueAsString(TOOLS).replace("</", "<\\/");
		String kinds = new ObjectMapper().writeValueAsString(KINDS).replace("</", "<\\/");

		return HTML_TEMPLATE
				.replace("@@COUNT@@", Integer.toString(entries.size()))
				.replace("@@TOOLS@@", tools)
				.replace("@@KINDS@@", kinds)
				.replace("@@DATA@@",  json);
	}

	private static final String HTML_TEMPLATE = String.join("\n",
		"<!doctype html>",
		"<html lang='en'>",
		"<head>",
		"<meta charset='utf-8'>",
		"<meta name='viewport' content='width=device-width, initial-scale=1'>",
		"<title>DbxTune Properties</title>",
		"<style>",
		":root { --bg:#ffffff; --fg:#1f2328; --muted:#656d76; --line:#d0d7de; --head:#f6f8fa; --code:#eff1f3; --adv:#9a6700; --acc:#0969da; }",
		"@media (prefers-color-scheme: dark) { :root { --bg:#0d1117; --fg:#e6edf3; --muted:#8d96a0; --line:#30363d; --head:#161b22; --code:#262c36; --adv:#d29922; --acc:#4493f8; } }",
		"* { box-sizing:border-box; }",
		"body { margin:0; background:var(--bg); color:var(--fg); font:14px/1.5 -apple-system,'Segoe UI',Helvetica,Arial,sans-serif; }",
		"header { position:sticky; top:0; z-index:1; background:var(--head); border-bottom:1px solid var(--line); padding:12px 16px; }",
		"h1 { font-size:18px; margin:0 0 8px; }",
		".bar { display:flex; flex-wrap:wrap; gap:8px 16px; align-items:center; }",
		".bar input[type=search] { flex:1 1 260px; padding:6px 10px; border:1px solid var(--line); border-radius:6px; background:var(--bg); color:var(--fg); font-size:14px; }",
		".bar select { padding:6px; border:1px solid var(--line); border-radius:6px; background:var(--bg); color:var(--fg); }",
		".muted { color:var(--muted); font-size:12px; }",
		"main { padding:8px 16px 40px; max-width:1300px; }",
		"h2 { font-size:17px; margin:24px 0 4px; padding-bottom:4px; border-bottom:1px solid var(--line); }",
		"h3 { font-size:15px; margin:18px 0 6px; }",
		".p { padding:8px 0; border-bottom:1px solid var(--line); }",
		".k { font-family:ui-monospace,SFMono-Regular,Consolas,monospace; font-weight:600; word-break:break-all; }",
		"code { font-family:ui-monospace,SFMono-Regular,Consolas,monospace; background:var(--code); padding:0 4px; border-radius:4px; font-size:13px; }",
		".d { margin:2px 0 0; white-space:pre-wrap; }",
		".meta { font-size:12px; color:var(--muted); }",
		".meta b { color:var(--fg); font-weight:600; }",
		".tag { display:inline-block; font-size:11px; padding:0 6px; border:1px solid var(--adv); color:var(--adv); border-radius:10px; margin-left:6px; vertical-align:1px; }",
		"a { color:var(--acc); }",
		"</style>",
		"</head>",
		"<body>",
		"<header>",
		"<h1>DbxTune configuration properties</h1>",
		"<div class='bar'>",
		"<input type='search' id='q' placeholder='Search key or description...' autofocus>",
		"<select id='tool'></select>",
		"<label><input type='checkbox' id='adv' checked> include ADVANCED</label>",
		"<span class='muted' id='cnt'></span>",
		"</div>",
		"<div class='muted'>Generated from the property dictionary (@@COUNT@@ properties). <code>&lt;CM_NAME&gt;</code> and similar parts of a key are placeholders.</div>",
		"</header>",
		"<main id='out'></main>",
		"<script>",
		"const DATA  = @@DATA@@;",
		"const TOOLS = @@TOOLS@@;",
		"const KINDS = @@KINDS@@;",
		"const sel = document.getElementById('tool');",
		"sel.add(new Option('Every tool', ''));",
		"for (const [k, v] of Object.entries(TOOLS)) if (k !== 'all') sel.add(new Option(v, k));",
		"function esc(s) { return s.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;'); }",
		"function fmt(s) { return esc(s).replace(/`([^`]+)`/g, '<code>$1</code>'); }",
		"function render() {",
		"  const q = document.getElementById('q').value.trim().toLowerCase();",
		"  const tool = sel.value, adv = document.getElementById('adv').checked;",
		"  const rows = DATA.filter(e => (adv || e.l !== 'ADVANCED')",
		"    && (!tool || e.t.length === 0 || e.t.includes(tool) || (tool !== 'central' && tool !== 'collectors' && e.t.includes('collectors')))",
		"    && (!q || e.k.toLowerCase().includes(q) || e.d.toLowerCase().includes(q)));",
		"  let html = '';",
		"  for (const [kind, kindTitle] of Object.entries(KINDS)) {",
		"    const byGroup = new Map();",
		"    for (const e of rows) if (e.n === kind) { if (!byGroup.has(e.g)) byGroup.set(e.g, []); byGroup.get(e.g).push(e); }",
		"    if (byGroup.size === 0) continue;",
		"    html += '<h2>' + esc(kindTitle) + '</h2>';",
		"    for (const g of [...byGroup.keys()].sort((a, b) => a.localeCompare(b, undefined, {sensitivity:'base'}))) {",
		"      html += '<h3>' + esc(g) + '</h3>';",
		"      for (const e of byGroup.get(g)) {",
		"        const meta = [];",
		"        if (e.v !== undefined) meta.push('default: <b>' + esc(e.v) + '</b>' + (e.u ? ' ' + esc(e.u) : ''));",
		"        else if (e.u) meta.push('unit: ' + esc(e.u));",
		"        meta.push(e.t.length ? 'tools: ' + e.t.map(t => esc(t)).join(', ') : 'all tools');",
		"        if (e.o !== undefined) meta.push('<b>deprecated</b>' + (e.o ? ', use <span class=\"k\">' + esc(e.o) + '</span>' : ''));",
		"        if (e.r) meta.push('restart required');",
		"        if (e.x) meta.push('secret');",
		"        if (e.s) meta.push('since ' + esc(e.s));",
		"        html += '<div class=\"p\"><span class=\"k\">' + esc(e.k) + '</span>' + (e.l === 'ADVANCED' ? '<span class=\"tag\">ADVANCED</span>' : '')",
		"              + '<div class=\"d\">' + fmt(e.d) + '</div><div class=\"meta\">' + meta.join(' &middot; ') + '</div></div>';",
		"      }",
		"    }",
		"  }",
		"  document.getElementById('out').innerHTML = html || '<p class=\"muted\">No property matches.</p>';",
		"  document.getElementById('cnt').textContent = rows.length + ' of ' + DATA.length;",
		"}",
		"for (const id of ['q', 'tool', 'adv']) document.getElementById(id).addEventListener('input', render);",
		"render();",
		"</script>",
		"</body>",
		"</html>",
		"");
}

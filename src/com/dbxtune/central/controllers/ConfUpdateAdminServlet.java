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
package com.dbxtune.central.controllers;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.central.pcs.DbxCentralRealm;
import com.dbxtune.central.pcs.objects.ServerListFile;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbxConfUpdater;
import com.dbxtune.utils.DbxConfUpdater.ChangeType;
import com.dbxtune.utils.DbxConfUpdater.KeyChange;
import com.dbxtune.utils.DbxConfUpdater.MergeOptions;
import com.dbxtune.utils.DbxConfUpdater.MergeResult;
import com.dbxtune.utils.PlatformUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropertyCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Admin-only servlet backing the "Config Files" card on {@code /admin/admin.html}.
 * Mapped to {@code /admin/conf-update}, protected by the {@code /admin/*} security constraint.
 * <p>
 * Operations ({@code op} parameter):
 * <ul>
 *   <li>{@code GET  ?op=list}          - list all {@code *.conf} files in {@code CONF_DIR} (with cached template check &amp; backups) + shipped templates</li>
 *   <li>{@code GET|POST ?op=preview}   - dry-run merge returning {@link MergeResult} metadata + {@code currentText}, {@code templateText}, {@code mergedText}</li>
 *   <li>{@code POST ?op=apply}         - upgrade an existing {@code .conf} in-place or create a new {@code .conf} file (supports optional manual {@code editedContent})</li>
 *   <li>{@code POST ?op=upgradeAll}    - batch upgrade all outdated {@code *.conf} files in {@code CONF_DIR} (with {@code .bak} backups)</li>
 *   <li>{@code GET  ?op=backupContent} - read a {@code .bak} file alongside current file for visual diffing</li>
 *   <li>{@code POST ?op=restoreBackup} - restore a {@code .bak} file (saving a {@code .pre-restore.bak} safety backup first)</li>
 * </ul>
 * Plain text files (no template merge): {@code conf/SERVER_LIST}, the start wrappers {@code bin/start_*.sh|bat}
 * and a {@code conf/<name>.conf} edited as it is ("Edit" in the Config Files card)
 * (listed as {@code plainFiles} by {@code op=list}, opened from the "DBMS Servers" card):
 * <ul>
 *   <li>{@code GET  ?op=plainRead&file=conf/SERVER_LIST}  - the text + its shipped template (start scripts) + backups</li>
 *   <li>{@code GET  ?op=plainBackup&file=..&backup=..}    - the text of one {@code .bak}</li>
 *   <li>{@code POST ?op=plainWrite}                       - save (timestamped {@code .bak} first, refused if the file changed since it was read,
 *                                                         SERVER_LIST is validated first, every save is logged)</li>
 * </ul>
 */
public class ConfUpdateAdminServlet
extends HttpServlet
{
	private static final long   serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final Pattern SAFE_CONF_FILENAME = Pattern.compile("^[A-Za-z0-9_.-]+\\.conf$");

	private static final ConcurrentHashMap<String, CachedSummary> _summaryCache = new ConcurrentHashMap<>();

	private static class CachedSummary
	{
		final long                confMtime;
		final long                confLength;
		final String              tplPath;
		final long                tplMtime;
		final long                tplLength;
		final Map<String, Object> summary;

		CachedSummary(long confMtime, long confLength, String tplPath, long tplMtime, long tplLength, Map<String, Object> summary)
		{
			this.confMtime  = confMtime;
			this.confLength = confLength;
			this.tplPath    = tplPath;
			this.tplMtime   = tplMtime;
			this.tplLength  = tplLength;
			this.summary    = summary;
		}

		boolean matches(File confFile, File tplFile)
		{
			if (confFile.lastModified() != confMtime || confFile.length() != confLength)
				return false;
			String tp = tplFile != null ? tplFile.getAbsolutePath() : "";
			long   tm = tplFile != null ? tplFile.lastModified()    : -1L;
			long   tl = tplFile != null ? tplFile.length()          : -1L;
			return tp.equals(tplPath) && tm == tplMtime && tl == tplLength;
		}
	}

	public static void clearCache()
	{
		_summaryCache.clear();
	}

	private final File _confDirOverride;
	private final File _templateDirOverride;

	public ConfUpdateAdminServlet()
	{
		this(null, null);
	}

	/** Package-private constructor for unit testing against isolated temp directories */
	ConfUpdateAdminServlet(File confDirOverride, File templateDirOverride)
	{
		_confDirOverride     = confDirOverride;
		_templateDirOverride = templateDirOverride;
	}

	private File resolveConfDir()
	{
		if (_confDirOverride != null)
			return _confDirOverride.getAbsoluteFile();
		String appConf = DbxTuneCentral.getAppConfDir();
		if (StringUtil.hasValue(appConf))
			return new File(appConf).getAbsoluteFile();
		return DbxConfUpdater.resolveDefaultConfDir();
	}

	private File resolveTemplateDir()
	{
		if (_templateDirOverride != null)
			return _templateDirOverride.getAbsoluteFile();
		return DbxConfUpdater.resolveDefaultTemplateDir();
	}

	private static boolean isAdmin(HttpServletRequest req)
	{
		return req.isUserInRole(DbxCentralRealm.ROLE_ADMIN) || "admin".equals(req.getRemoteUser());
	}

	private static boolean shouldShowSecrets()
	{
		return Configuration.getCombinedConfiguration().getBooleanProperty(
				DbxTuneConfServlet.PROPKEY_showSecretsToAdmin,
				DbxTuneConfServlet.DEFAULT_showSecretsToAdmin);
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		ObjectMapper om = Helper.createObjectMapper();

		if (!isAdmin(req))
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_FORBIDDEN, "Admin role required.");
			return;
		}

		String op = StringUtil.nullToValue(req.getParameter("op"), "list").trim();
		try
		{
			switch (op)
			{
				case "list":          handleList         (req, resp, om); break;
				case "preview":       handlePreview      (req, resp, om, null); break;
				case "backupContent": handleBackupContent(req, resp, om); break;
				case "plainRead":     handlePlainRead    (req, resp, om); break;
				case "plainBackup":   handlePlainBackup  (req, resp, om); break;
				default:
					sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Unknown GET operation: '" + op + "'.");
					break;
			}
		}
		catch (Exception ex)
		{
			_logger.error("ConfUpdateAdminServlet GET op='" + op + "' failed.", ex);
			sendErrorJson(resp, om, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex.getMessage());
		}
	}

	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp)
	throws ServletException, IOException
	{
		resp.setContentType("application/json");
		resp.setCharacterEncoding("UTF-8");
		ObjectMapper om = Helper.createObjectMapper();

		if (!isAdmin(req))
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_FORBIDDEN, "Admin role required.");
			return;
		}

		String bodyStr = IOUtils.toString(req.getInputStream(), StandardCharsets.UTF_8);
		JsonNode body  = StringUtil.hasValue(bodyStr) ? om.readTree(bodyStr) : null;

		String op = req.getParameter("op");
		if (StringUtil.isNullOrBlank(op) && body != null && body.hasNonNull("op"))
			op = body.get("op").asText();
		op = StringUtil.nullToValue(op, "").trim();

		try
		{
			switch (op)
			{
				case "preview":       handlePreview      (req, resp, om, body); break;
				case "apply":         handleApply        (req, resp, om, body); break;
				case "upgradeAll":    handleUpgradeAll   (req, resp, om, body); break;
				case "restoreBackup": handleRestoreBackup(req, resp, om, body); break;
				case "plainWrite":    handlePlainWrite   (req, resp, om, body); break;
				case "secretLines":   handleSecretLines  (req, resp, om, body); break;
				case "encryptLines":  handleEncryptLines (req, resp, om, body); break;
				case "encryptValue":  handleEncryptValue (req, resp, om, body); break;
				default:
					sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Unknown POST operation: '" + op + "'.");
					break;
			}
		}
		catch (Exception ex)
		{
			_logger.error("ConfUpdateAdminServlet POST op='" + op + "' failed.", ex);
			sendErrorJson(resp, om, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, ex.getMessage());
		}
	}

	// -------------------------------------------------------------------------
	// op = list
	// -------------------------------------------------------------------------

	private void handleList(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om)
	throws IOException
	{
		File confDir     = resolveConfDir();
		File templateDir = resolveTemplateDir();

		if ("true".equalsIgnoreCase(req.getParameter("refresh")))
			clearCache();

		List<Map<String, Object>> fileEntries = new ArrayList<>();
		if (confDir.isDirectory())
		{
			File[] confFiles = confDir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".conf") && new File(d, name).isFile());
			if (confFiles != null)
			{
				Arrays.sort(confFiles, (a, b) -> {
					if (a.getName().equalsIgnoreCase("DBX_CENTRAL.conf")) return -1;
					if (b.getName().equalsIgnoreCase("DBX_CENTRAL.conf")) return 1;
					return a.getName().compareToIgnoreCase(b.getName());
				});

				for (File cf : confFiles)
				{
					Map<String, Object> item = new LinkedHashMap<>(getOrComputeFileSummary(cf, templateDir));
					item.put("backups", listBackupsFor(confDir, cf.getName()));
					fileEntries.add(item);
				}
			}
		}

		List<Map<String, Object>> templateEntries = listShippedTemplates(templateDir);

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",      "success");
		out.put("confDir",     confDir.getAbsolutePath());
		out.put("templateDir", templateDir.getAbsolutePath());
		out.put("showSecrets", shouldShowSecrets());
		out.put("files",       fileEntries);
		out.put("templates",   templateEntries);
		out.put("plainFiles",  listPlainFiles());

		om.writeValue(resp.getWriter(), out);
	}

	private Map<String, Object> getOrComputeFileSummary(File cf, File templateDir)
	{
		String cacheKey = cf.getAbsolutePath();
		try
		{
			File tpl = templateDir.isDirectory() ? DbxConfUpdater.autoDetectTemplate(cf, templateDir) : null;
			CachedSummary cached = _summaryCache.get(cacheKey);
			if (cached != null && cached.matches(cf, tpl))
				return cached.summary;

			Map<String, Object> m = new LinkedHashMap<>();
			m.put("name",            cf.getName());
			m.put("path",            cf.getAbsolutePath());   // the web page shows it as a tooltip
			m.put("size",            cf.length());
			m.put("lastModified",    formatTs(cf.lastModified()));
			m.put("matchedTemplate", tpl != null ? tpl.getName() : null);
			m.put("matchedTemplatePath", tpl != null ? tpl.getAbsolutePath() : null);

			if (tpl == null)
			{
				m.put("currentTier",             null);
				m.put("templateTier",            null);
				m.put("status",                  "SKIPPED");
				m.put("customCount",             0);
				m.put("addedSectionsCount",      0);
				m.put("addedActiveKeysCount",    0);
				m.put("addedCommentedKeysCount", 0);
				m.put("warningsCount",           0);
			}
			else
			{
				MergeOptions opt = new MergeOptions();
				opt.templateDisplayName = tpl.getName();
				MergeResult res = DbxConfUpdater.mergeFiles(cf, tpl, opt);

				int customCount = res.countChanges(
						ChangeType.KEPT_CUSTOM,
						ChangeType.UNCOMMENTED_CUSTOM,
						ChangeType.COMMENTED_BY_USER,
						ChangeType.INSERTED_CUSTOM);

				m.put("currentTier",             res.currentTier);
				m.put("templateTier",            res.templateTier);
				m.put("status",                  res.upToDate ? "UP_TO_DATE" : "NEEDS_UPDATE");
				m.put("customCount",             customCount);
				m.put("addedSectionsCount",      res.addedSections.size());
				m.put("addedActiveKeysCount",    res.countChanges(ChangeType.ADDED_ACTIVE_KEY));
				m.put("addedCommentedKeysCount", res.countChanges(ChangeType.ADDED_COMMENTED_KEY));
				m.put("warningsCount",           res.warnings.size());
				m.put("warnings",                res.warnings); // the texts, for the tooltip in the list
			}

			String tplPath = tpl != null ? tpl.getAbsolutePath() : "";
			long   tplMod  = tpl != null ? tpl.lastModified()    : -1L;
			long   tplLen  = tpl != null ? tpl.length()          : -1L;
			_summaryCache.put(cacheKey, new CachedSummary(cf.lastModified(), cf.length(), tplPath, tplMod, tplLen, m));
			return m;
		}
		catch (Exception ex)
		{
			Map<String, Object> err = new LinkedHashMap<>();
			err.put("name",            cf.getName());
			err.put("path",            cf.getAbsolutePath());
			err.put("size",            cf.length());
			err.put("lastModified",    formatTs(cf.lastModified()));
			err.put("matchedTemplate", null);
			err.put("status",          "ERROR");
			err.put("error",           ex.getMessage());
			return err;
		}
	}

	private static List<Map<String, Object>> listBackupsFor(File confDir, String confName)
	{
		List<FileLoc> found = new ArrayList<>();
		String prefix = confName + ".";

		File backupSubDir = new File(confDir, "backup");
		if (backupSubDir.isDirectory())
		{
			File[] baks = backupSubDir.listFiles((d, n) -> n.startsWith(prefix) && n.toLowerCase(Locale.ROOT).endsWith(".bak"));
			if (baks != null)
			{
				for (File b : baks)
					if (b.isFile())
						found.add(new FileLoc(b, "backup"));
			}
		}

		File[] rootBaks = confDir.listFiles((d, n) -> n.startsWith(prefix) && n.toLowerCase(Locale.ROOT).endsWith(".bak"));
		if (rootBaks != null)
		{
			for (File b : rootBaks)
				if (b.isFile())
					found.add(new FileLoc(b, "conf"));
		}

		found.sort((a, b) -> {
			int cmp = Long.compare(b.file.lastModified(), a.file.lastModified());
			return cmp != 0 ? cmp : b.file.getName().compareTo(a.file.getName());
		});

		List<Map<String, Object>> list = new ArrayList<>(found.size());
		for (FileLoc fl : found)
		{
			Map<String, Object> bm = new LinkedHashMap<>();
			bm.put("name",         fl.file.getName());
			bm.put("path",         fl.file.getAbsolutePath());
			bm.put("location",     fl.location);
			bm.put("size",         fl.file.length());
			bm.put("lastModified", formatTs(fl.file.lastModified()));
			list.add(bm);
		}
		return list;
	}

	private static class FileLoc
	{
		final File   file;
		final String location;
		FileLoc(File file, String location) { this.file = file; this.location = location; }
	}

	private static List<Map<String, Object>> listShippedTemplates(File templateDir)
	{
		List<Map<String, Object>> out = new ArrayList<>();
		if (templateDir == null || !templateDir.isDirectory())
			return out;

		File[] files = templateDir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".conf") && new File(d, name).isFile());
		if (files == null)
			return out;

		Arrays.sort(files, Comparator
				.comparingInt((File f) -> templateSortGroupRank(f.getName()))
				.thenComparing(f -> templateGroupName(f.getName()))
				.thenComparingInt(f -> templateTierRank(f.getName()))
				.thenComparing(f -> f.getName().toLowerCase(Locale.ROOT)));

		for (File f : files)
		{
			String name  = f.getName();
			String group = templateGroupName(name);
			String tier  = extractTierFromTemplateName(name);

			Map<String, Object> m = new LinkedHashMap<>();
			m.put("name",  name);
			m.put("path",  f.getAbsolutePath());
			m.put("group", group);
			m.put("tier",  tier);
			m.put("size",  f.length());
			out.add(m);
		}
		return out;
	}

	private static int templateSortGroupRank(String name)
	{
		return name.equalsIgnoreCase("DBX_CENTRAL.conf") ? 0 : 1;
	}

	private static String templateGroupName(String name)
	{
		if (name.equalsIgnoreCase("DBX_CENTRAL.conf"))
			return "DbxCentral";
		int dot = name.indexOf('.');
		return dot > 0 ? name.substring(0, dot).toLowerCase(Locale.ROOT) : "Other";
	}

	private static String extractTierFromTemplateName(String name)
	{
		String upper = name.toUpperCase(Locale.ROOT);
		if (upper.endsWith(".GENERIC.SMALL.CONF"))  return "SMALL";
		if (upper.endsWith(".GENERIC.MEDIUM.CONF")) return "MEDIUM";
		if (upper.endsWith(".GENERIC.LARGE.CONF"))  return "LARGE";
		if (upper.endsWith(".GENERIC.ALL.CONF"))    return "ALL";
		if (upper.endsWith(".GENERIC.CONF"))        return "LARGE (default)";
		return null;
	}

	private static int templateTierRank(String name)
	{
		String upper = name.toUpperCase(Locale.ROOT);
		if (upper.endsWith(".GENERIC.CONF"))        return 0;
		if (upper.endsWith(".GENERIC.SMALL.CONF"))  return 1;
		if (upper.endsWith(".GENERIC.MEDIUM.CONF")) return 2;
		if (upper.endsWith(".GENERIC.LARGE.CONF"))  return 3;
		if (upper.endsWith(".GENERIC.ALL.CONF"))    return 4;
		return 5;
	}

	// -------------------------------------------------------------------------
	// op = preview
	// -------------------------------------------------------------------------

	private void handlePreview(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		File confDir     = resolveConfDir();
		File templateDir = resolveTemplateDir();

		String  currentName    = getParamOrJson(req, body, "current",       null);
		String  templateName   = getParamOrJson(req, body, "template",      null);
		boolean keepCmPersist  = getBoolParamOrJson(req, body, "keepCmPersist",  false);
		boolean resetCmPersist = getBoolParamOrJson(req, body, "resetCmPersist", false);

		File currentFile = null;
		if (StringUtil.hasValue(currentName))
		{
			currentFile = resolveDirectFileInDir(confDir, currentName.trim());
			if (currentFile == null || !currentFile.isFile())
			{
				sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid or non-existent current config file: '" + currentName + "'.");
				return;
			}
		}

		File templateFile = resolveTemplateParameter(templateName, currentFile, templateDir);
		if (templateFile == null || !templateFile.isFile())
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST,
					StringUtil.hasValue(templateName)
							? "Invalid or non-existent template file: '" + templateName + "'."
							: "Could not auto-detect a matching template. Please select a template.");
			return;
		}

		MergeOptions mergeOpt = new MergeOptions();
		mergeOpt.keepCmPersist       = keepCmPersist;
		mergeOpt.resetCmPersist      = resetCmPersist;
		mergeOpt.templateDisplayName = templateFile.getName();

		MergeResult res = DbxConfUpdater.mergeFiles(currentFile, templateFile, mergeOpt);

		boolean showSecrets = shouldShowSecrets();
		MaskedContent curText = currentFile != null ? readAndMaskText(currentFile, showSecrets) : new MaskedContent("", 0);
		MaskedContent tplText = readAndMaskText(templateFile, showSecrets);
		MaskedContent mrgText = maskMultiLineText(String.join("\n", res.mergedLines) + (res.mergedLines.isEmpty() ? "" : "\n"), showSecrets);

		int totalSecrets = curText.secretLineCount + tplText.secretLineCount + mrgText.secretLineCount;
		boolean secretsMasked   = !showSecrets && totalSecrets > 0;
		boolean allowInlineEdit = showSecrets || totalSecrets == 0;

		Map<String, Object> counts = new LinkedHashMap<>();
		counts.put("keptCustom",         res.countChanges(ChangeType.KEPT_CUSTOM));
		counts.put("uncommentedCustom",  res.countChanges(ChangeType.UNCOMMENTED_CUSTOM));
		counts.put("commentedByUser",    res.countChanges(ChangeType.COMMENTED_BY_USER));
		counts.put("defaultLeftCommented", res.countChanges(ChangeType.DEFAULT_LEFT_COMMENTED));
		counts.put("insertedCustom",     res.countChanges(ChangeType.INSERTED_CUSTOM));
		counts.put("deprecatedCm",       res.countChanges(ChangeType.UNMATCHED_DEPRECATED));
		counts.put("tierPresetApplied",  res.countChanges(ChangeType.TIER_PRESET_APPLIED));
		counts.put("addedSections",      res.addedSections.size());
		counts.put("addedActiveKeys",    res.countChanges(ChangeType.ADDED_ACTIVE_KEY));
		counts.put("addedCommentedKeys", res.countChanges(ChangeType.ADDED_COMMENTED_KEY));

		List<Map<String, Object>> changeList = new ArrayList<>(res.changes.size());
		for (KeyChange kc : res.changes)
		{
			Map<String, Object> cm = new LinkedHashMap<>();
			cm.put("type",          kc.type.name());
			cm.put("key",           kc.key);
			cm.put("currentValue",  showSecrets ? kc.currentValue  : maskKeyValueForJson(kc.key, kc.currentValue));
			cm.put("templateValue", showSecrets ? kc.templateValue : maskKeyValueForJson(kc.key, kc.templateValue));
			cm.put("detail",        kc.detail);
			changeList.add(cm);
		}

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",          "success");
		out.put("currentFile",     currentFile != null ? currentFile.getName() : null);
		out.put("templateFile",    templateFile.getName());
		out.put("currentTier",     res.currentTier);
		out.put("templateTier",    res.templateTier);
		out.put("tierSwitched",    res.tierSwitched);
		out.put("upToDate",        res.upToDate);
		out.put("showSecrets",     showSecrets);
		out.put("secretsMasked",   secretsMasked);
		out.put("allowInlineEdit", allowInlineEdit);
		out.put("counts",          counts);
		out.put("addedSections",   res.addedSections);
		out.put("warnings",        res.warnings);
		out.put("changes",         changeList);
		out.put("currentText",     curText.text);
		out.put("templateText",    tplText.text);
		out.put("mergedText",      mrgText.text);
		out.put("propDocs",        propDocsFor(PropertyCatalog.toolFromFileName(templateFile.getName()), curText.text, tplText.text));

		om.writeValue(resp.getWriter(), out);
	}

	/** A key on a line: 'key = value' or '#key = value' (the key may hold &lt;placeholders&gt;) */
	private static final Pattern CONF_KEY_LINE = Pattern.compile("^\\s*#?\\s*([A-Za-z_][A-Za-z0-9_.<>{}$\\-]*)\\s*[=:]");

	/**
	 * What the keys in these texts mean (from the property catalog): key -> {desc, level, since, default, unit, sensitive, ...}.
	 * Only keys the catalog knows (and that are PUBLIC or ADVANCED) are in the map.
	 *
	 * @param tool   ase, sqlserver, ..., central (null = any tool)
	 * @param texts  .conf file contents (active and commented-out keys are both looked up)
	 */
	static Map<String, Object> propDocsFor(String tool, String... texts)
	{
		Map<String, Object> docs = new LinkedHashMap<>();
		PropertyCatalog pc = PropertyCatalog.getInstance();
		for (String text : texts)
		{
			if (text == null)
				continue;
			for (String line : text.split("\n"))
			{
				java.util.regex.Matcher m = CONF_KEY_LINE.matcher(line);
				if ( ! m.find() )
					continue;
				String key = m.group(1);
				if (docs.containsKey(key))
					continue;
				PropertyCatalog.Entry e = pc.lookup(key, tool);
				if (e != null)
					docs.put(key, e.toMap());
			}
		}
		return docs;
	}

	// -------------------------------------------------------------------------
	// op = apply (upgrade existing or create new config file)
	// -------------------------------------------------------------------------

	private void handleApply(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		File confDir     = resolveConfDir();
		File templateDir = resolveTemplateDir();

		String  mode           = getParamOrJson(req, body, "mode",          "upgrade").trim().toLowerCase(Locale.ROOT);
		String  currentName    = getParamOrJson(req, body, "current",       null);
		String  templateName   = getParamOrJson(req, body, "template",      null);
		String  outputName     = getParamOrJson(req, body, "output",        null);
		String  editedContent  = getParamOrJson(req, body, "editedContent", null);
		boolean keepCmPersist  = getBoolParamOrJson(req, body, "keepCmPersist",  false);
		boolean resetCmPersist = getBoolParamOrJson(req, body, "resetCmPersist", false);
		boolean createBackup   = getBoolParamOrJson(req, body, "backup",         true);
		boolean force          = getBoolParamOrJson(req, body, "force",          false);

		if (!"upgrade".equals(mode) && !"create".equals(mode))
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid mode '" + mode + "'. Expected 'upgrade' or 'create'.");
			return;
		}

		File currentFile = null;
		if (StringUtil.hasValue(currentName))
		{
			currentFile = resolveDirectFileInDir(confDir, currentName.trim());
			if (currentFile == null || !currentFile.isFile())
			{
				sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid or non-existent current config file: '" + currentName + "'.");
				return;
			}
		}

		if ("upgrade".equals(mode) && currentFile == null)
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Parameter 'current' is required in upgrade mode.");
			return;
		}

		File templateFile = resolveTemplateParameter(templateName, currentFile, templateDir);
		if (templateFile == null || !templateFile.isFile())
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Valid template file is required.");
			return;
		}

		File targetFile;
		if ("create".equals(mode))
		{
			if (StringUtil.isNullOrBlank(outputName))
			{
				sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "New filename ('output') is required in create mode.");
				return;
			}
			String cleanOut = outputName.trim();
			if (!SAFE_CONF_FILENAME.matcher(cleanOut).matches())
			{
				sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST,
						"Invalid output filename '" + cleanOut + "'. Must contain only letters, digits, '.', '_', '-' and end with '.conf'.");
				return;
			}
			if (!confDir.exists())
				confDir.mkdirs();
			targetFile = resolveDirectFileInDir(confDir, cleanOut);
			if (targetFile == null)
			{
				sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid output path.");
				return;
			}
			if (targetFile.exists() && !force)
			{
				sendErrorJson(resp, om, HttpServletResponse.SC_CONFLICT,
						"Config file '" + cleanOut + "' already exists. Check 'Overwrite if exists' to replace it.");
				return;
			}
		}
		else
		{
			targetFile = currentFile;
		}

		MergeOptions mergeOpt = new MergeOptions();
		mergeOpt.keepCmPersist       = keepCmPersist;
		mergeOpt.resetCmPersist      = resetCmPersist;
		mergeOpt.templateDisplayName = templateFile.getName();

		MergeResult res = DbxConfUpdater.mergeFiles(currentFile, templateFile, mergeOpt);

		boolean showSecrets = shouldShowSecrets();
		if (editedContent != null)
		{
			// Prevent masked secrets ('********') from ever overwriting real values when showSecretsToAdmin=false
			int secretCount = countSecretsIn(currentFile, templateFile, res.mergedLines);
			if (!showSecrets && (secretCount > 0 || editedContent.contains(DbxTuneConfServlet.SECRET_MASK)))
			{
				sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST,
						"Manual text editing is disabled when '" + DbxTuneConfServlet.PROPKEY_showSecretsToAdmin + " = false' so masked secrets cannot overwrite real values.");
				return;
			}

			File backupFile = null;
			if (createBackup && targetFile.isFile())
				backupFile = createTimestampedBackup(targetFile, "bak");

			String normalized = normalizeLineSeparator(editedContent, res.lineSeparator);
			if (!normalized.isEmpty() && !normalized.endsWith(res.lineSeparator))
				normalized += res.lineSeparator;
			Files.write(targetFile.toPath(), normalized.getBytes(res.charset));
			res.outputFile = targetFile;
			res.backupFile = backupFile;
		}
		else
		{
			boolean inPlaceUpgrade = "upgrade".equals(mode);
			if (inPlaceUpgrade && res.upToDate && !force)
			{
				Map<String, Object> noop = new LinkedHashMap<>();
				noop.put("status",     "success");
				noop.put("upToDate",   true);
				noop.put("outputFile", targetFile.getName());
				noop.put("backupFile", null);
				noop.put("message",    "'" + targetFile.getName() + "' is already up to date (nothing written).");
				om.writeValue(resp.getWriter(), noop);
				return;
			}

			DbxConfUpdater.writeResult(res, targetFile, createBackup && targetFile.isFile());
		}

		clearCache();

		String actor = "user '" + req.getRemoteUser() + "' from '" + req.getRemoteAddr() + "'";
		_logger.info("ConfUpdateAdminServlet: " + mode.toUpperCase(Locale.ROOT) + " '" + targetFile.getName()
				+ "' from template '" + templateFile.getName() + "'"
				+ (currentFile != null ? " (current='" + currentFile.getName() + "')" : "")
				+ (editedContent != null ? " [with manual edits]" : "")
				+ (res.backupFile != null ? ", backup='" + res.backupFile.getName() + "'" : "")
				+ " by " + actor + ".");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",     "success");
		out.put("mode",       mode);
		out.put("outputFile", targetFile.getName());
		out.put("backupFile", res.backupFile != null ? res.backupFile.getName() : null);
		out.put("message",    ("create".equals(mode) ? "Created '" : "Upgraded '") + targetFile.getName() + "'"
				+ (res.backupFile != null ? " (backup saved as backup/" + res.backupFile.getName() + ")." : "."));
		om.writeValue(resp.getWriter(), out);
	}

	// -------------------------------------------------------------------------
	// op = upgradeAll
	// -------------------------------------------------------------------------

	private void handleUpgradeAll(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		File confDir     = resolveConfDir();
		File templateDir = resolveTemplateDir();
		boolean createBackup = getBoolParamOrJson(req, body, "backup", true);

		if (!confDir.isDirectory() || !templateDir.isDirectory())
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Configuration or template directory does not exist.");
			return;
		}

		File[] confFiles = confDir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".conf") && new File(d, name).isFile());
		List<Map<String, Object>> upgraded = new ArrayList<>();
		int upToDateCount = 0;
		int skippedCount  = 0;

		if (confFiles != null)
		{
			Arrays.sort(confFiles, Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT)));
			for (File cf : confFiles)
			{
				File tpl = DbxConfUpdater.autoDetectTemplate(cf, templateDir);
				if (tpl == null)
				{
					skippedCount++;
					continue;
				}

				MergeOptions opt = new MergeOptions();
				opt.templateDisplayName = tpl.getName();
				MergeResult res = DbxConfUpdater.mergeFiles(cf, tpl, opt);
				if (res.upToDate)
				{
					upToDateCount++;
					continue;
				}

				DbxConfUpdater.writeResult(res, cf, createBackup);
				Map<String, Object> item = new LinkedHashMap<>();
				item.put("name",       cf.getName());
				item.put("template",   tpl.getName());
				item.put("backupFile", res.backupFile != null ? res.backupFile.getName() : null);
				upgraded.add(item);
			}
		}

		clearCache();

		String actor = "user '" + req.getRemoteUser() + "' from '" + req.getRemoteAddr() + "'";
		_logger.info("ConfUpdateAdminServlet: UPGRADE_ALL upgraded " + upgraded.size() + " file(s) in '" + confDir + "' by " + actor + ".");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",        "success");
		out.put("upgradedCount", upgraded.size());
		out.put("upToDateCount", upToDateCount);
		out.put("skippedCount",  skippedCount);
		out.put("upgraded",      upgraded);
		out.put("message",       upgraded.isEmpty()
				? "All matched config files are already up to date."
				: "Upgraded " + upgraded.size() + " config file(s)" + (createBackup ? " (backups created in conf/backup/)." : "."));
		om.writeValue(resp.getWriter(), out);
	}

	// -------------------------------------------------------------------------
	// op = backupContent & op = restoreBackup
	// -------------------------------------------------------------------------

	private void handleBackupContent(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om)
	throws IOException
	{
		File confDir    = resolveConfDir();
		String fileName = req.getParameter("file");
		String bakName  = req.getParameter("backup");
		String location = StringUtil.nullToValue(req.getParameter("location"), "backup").trim();

		File confFile = resolveDirectFileInDir(confDir, fileName);
		File bakFile  = resolveBackupFile(confDir, fileName, bakName, location);
		if (confFile == null || !confFile.isFile() || bakFile == null || !bakFile.isFile())
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid config file or backup file.");
			return;
		}

		boolean showSecrets = shouldShowSecrets();
		MaskedContent curText = readAndMaskText(confFile, showSecrets);
		MaskedContent bakText = readAndMaskText(bakFile,  showSecrets);

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",        "success");
		out.put("file",          confFile.getName());
		out.put("filePath",      confFile.getAbsolutePath());
		out.put("backup",        bakFile.getName());
		out.put("backupPath",    bakFile.getAbsolutePath());
		out.put("location",      location);
		out.put("secretsMasked", !showSecrets && (curText.secretLineCount + bakText.secretLineCount > 0));
		out.put("currentText",   curText.text);
		out.put("backupText",    bakText.text);
		om.writeValue(resp.getWriter(), out);
	}

	private void handleRestoreBackup(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		File confDir    = resolveConfDir();
		String fileName = getParamOrJson(req, body, "file",     null);
		String bakName  = getParamOrJson(req, body, "backup",   null);
		String location = getParamOrJson(req, body, "location", "backup");

		File confFile = resolveDirectFileInDir(confDir, fileName);
		File bakFile  = resolveBackupFile(confDir, fileName, bakName, location);
		if (confFile == null || !confFile.isFile() || bakFile == null || !bakFile.isFile())
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid config file or backup file.");
			return;
		}

		File safetyBak = createTimestampedBackup(confFile, "pre-restore.bak");
		Files.copy(bakFile.toPath(), confFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
		clearCache();

		String actor = "user '" + req.getRemoteUser() + "' from '" + req.getRemoteAddr() + "'";
		_logger.info("ConfUpdateAdminServlet: RESTORE_BACKUP restored '" + confFile.getName() + "' from '" + bakFile.getName()
				+ "' (safetyBackup='" + safetyBak.getName() + "') by " + actor + ".");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",       "success");
		out.put("file",         confFile.getName());
		out.put("restoredFrom", bakFile.getName());
		out.put("safetyBackup", safetyBak.getName());
		out.put("message",      "Restored '" + confFile.getName() + "' from '" + bakFile.getName()
				+ "' (previous file backed up as backup/" + safetyBak.getName() + ").");
		om.writeValue(resp.getWriter(), out);
	}

	// -------------------------------------------------------------------------
	// Plain text files: conf/SERVER_LIST and bin/start_*.sh|bat
	// -------------------------------------------------------------------------

	private static final Pattern SAFE_START_SCRIPT = Pattern.compile("^start_[A-Za-z0-9_.-]+\\.(sh|bat)$");

	/** ${DBXTUNE_CENTRAL_BASE}/bin, next to the conf dir */
	private File resolveBinDir()
	{
		return new File(resolveConfDir().getParentFile(), "bin");
	}

	/** Only 'conf/SERVER_LIST', 'conf/<name>.conf' and 'bin/start_*.sh|bat' (no other paths) */
	private File resolvePlainFile(String id)
	{
		if (StringUtil.isNullOrBlank(id))
			return null;
		String clean = id.trim();
		if ("conf/SERVER_LIST".equals(clean))
			return new File(resolveConfDir(), "SERVER_LIST");
		if (clean.startsWith("conf/"))
		{
			String name = clean.substring("conf/".length());
			return SAFE_CONF_FILENAME.matcher(name).matches() ? resolveDirectFileInDir(resolveConfDir(), name) : null;
		}
		if (clean.startsWith("bin/"))
		{
			String name = clean.substring("bin/".length());
			if ( ! SAFE_START_SCRIPT.matcher(name).matches() || name.startsWith("start_ALL") )
				return null;
			return resolveDirectFileInDir(resolveBinDir(), name);
		}
		return null;
	}

	/**
	 * The shipped template of a start script: same name, else start_<type>tune.<ext> (a copy like start_sqlservertune_prod.sh).
	 * A .conf: the release template it matches (as the Config Files table shows it).
	 */
	private File resolvePlainTemplate(File f)
	{
		File tplConfDir = resolveTemplateDir();
		if (f.getName().endsWith(".conf"))
		{
			try { return tplConfDir != null && tplConfDir.isDirectory() ? DbxConfUpdater.autoDetectTemplate(f, tplConfDir) : null; }
			catch (Exception ex) { return null; }
		}
		File scriptsDir = tplConfDir != null ? tplConfDir.getParentFile() : null;
		if (scriptsDir == null || ! f.getName().startsWith("start_"))
			return null;
		File same = new File(scriptsDir, f.getName());
		if (same.isFile())
			return same;
		ServerAdminServlet.DbmsType t = ServerAdminServlet.typeFromCommand(f.getName());
		if (t == null)
			return null;
		String ext = f.getName().substring(f.getName().lastIndexOf('.'));
		File byType = new File(scriptsDir, t.templateBase() + ext);
		return byType.isFile() ? byType : null;
	}

	private List<Map<String, Object>> listPlainFiles()
	{
		List<File> files = new ArrayList<>();
		File sl = new File(resolveConfDir(), "SERVER_LIST");
		if (sl.isFile())
			files.add(sl);
		File[] scripts = resolveBinDir().listFiles((d, n) -> SAFE_START_SCRIPT.matcher(n).matches() && ! n.startsWith("start_ALL") && new File(d, n).isFile());
		if (scripts != null)
		{
			Arrays.sort(scripts, Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT)));
			files.addAll(Arrays.asList(scripts));
		}

		List<Map<String, Object>> list = new ArrayList<>();
		for (File f : files)
		{
			boolean isServerList = "SERVER_LIST".equals(f.getName());
			File    tpl          = isServerList ? null : resolvePlainTemplate(f);
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id",           (isServerList ? "conf/" : "bin/") + f.getName());
			m.put("name",         f.getName());
			m.put("path",         f.getAbsolutePath());
			m.put("kind",         isServerList ? "serverlist" : (f.getName().endsWith(".bat") ? "bat" : "sh"));
			m.put("size",         f.length());
			m.put("lastModified", formatTs(f.lastModified()));
			m.put("template",     tpl != null ? tpl.getName() : null);
			m.put("templatePath", tpl != null ? tpl.getAbsolutePath() : null);
			m.put("backups",      listBackupsFor(f.getParentFile(), f.getName()));
			list.add(m);
		}
		return list;
	}

	private void handlePlainRead(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om)
	throws IOException
	{
		String id = req.getParameter("file");
		File   f  = resolvePlainFile(id);
		if (f == null || ! f.isFile())
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid or non-existent file: '" + id + "'.");
			return;
		}

		boolean       showSecrets = shouldShowSecrets();
		MaskedContent cur         = readAndMaskText(f, showSecrets);
		File          tpl         = "SERVER_LIST".equals(f.getName()) ? null : resolvePlainTemplate(f);
		MaskedContent tplText     = tpl != null ? readAndMaskText(tpl, showSecrets) : null;
		boolean       masked      = ! showSecrets && cur.secretLineCount > 0;

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",           "success");
		out.put("file",             id.trim());
		out.put("name",             f.getName());
		out.put("path",             f.getAbsolutePath());
		out.put("kind",             "SERVER_LIST".equals(f.getName()) ? "serverlist" : f.getName().endsWith(".conf") ? "conf" : (f.getName().endsWith(".bat") ? "bat" : "sh"));
		out.put("text",             cur.text);
		out.put("lastModifiedMs",   f.lastModified());
		out.put("lastModified",     formatTs(f.lastModified()));
		out.put("templateName",     tpl != null ? tpl.getName() : null);
		out.put("templatePath",     tpl != null ? tpl.getAbsolutePath() : null);
		out.put("templateText",     tplText != null ? tplText.text : null);
		if (f.getName().endsWith(".conf"))
			out.put("propDocs",     propDocsFor(PropertyCatalog.toolFromFileName(tpl != null ? tpl.getName() : f.getName()), cur.text, tplText != null ? tplText.text : null));
		out.put("backups",          listBackupsFor(f.getParentFile(), f.getName()));
		out.put("secretsMasked",    masked);
		out.put("readOnly",         masked);
		om.writeValue(resp.getWriter(), out);
	}

	private void handlePlainBackup(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om)
	throws IOException
	{
		String id       = req.getParameter("file");
		String bakName  = req.getParameter("backup");
		String location = StringUtil.nullToValue(req.getParameter("location"), "backup").trim();

		File f   = resolvePlainFile(id);
		File bak = f != null ? resolveBackupFile(f.getParentFile(), f.getName(), bakName, location) : null;
		if (f == null || bak == null || ! bak.isFile())
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid file or backup file.");
			return;
		}

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",     "success");
		out.put("file",       id.trim());
		out.put("backup",     bak.getName());
		out.put("backupText", readAndMaskText(bak, shouldShowSecrets()).text);
		om.writeValue(resp.getWriter(), out);
	}

	private void handlePlainWrite(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		String id       = getParamOrJson(req, body, "file",    null);
		String content  = getParamOrJson(req, body, "content", null);
		long   expected = body != null && body.hasNonNull("expectedLastModifiedMs") ? body.get("expectedLastModifiedMs").asLong() : -1;

		File f = resolvePlainFile(id);
		if (f == null || ! f.isFile() || content == null)
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Invalid or non-existent file: '" + id + "' (or no content).");
			return;
		}

		// Changed by someone else (or by the "Add server" dialog) since it was read
		if (expected > 0 && f.lastModified() != expected)
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_CONFLICT,
					"'" + f.getName() + "' was changed on disk (" + formatTs(f.lastModified()) + ") after you opened it. Reload it (your edits are lost), or copy your edits first.");
			return;
		}

		// Prevent masked secrets ('********') from ever overwriting real values
		if ( ! shouldShowSecrets() && content.contains(DbxTuneConfServlet.SECRET_MASK) )
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST,
					"Saving is disabled when '" + DbxTuneConfServlet.PROPKEY_showSecretsToAdmin + " = false' and the file has masked secrets.");
			return;
		}

		List<Map<String, Object>> problemsJson = new ArrayList<>();
		String actor = "user '" + req.getRemoteUser() + "' from '" + req.getRemoteAddr() + "'";

		// A .conf file: every 'encrypted:' value must decrypt with its own key (checked on the editor's text: its line numbers),
		// then encrypt the plain text secrets (the editor's "Encrypt them and save")
		int encryptedCount = 0;
		if (f.getName().endsWith(".conf"))
		{
			for (SecretLine sl : findSecretLines(content))
			{
				if ( ! "badEncrypted".equals(sl.state) )
					continue;
				Map<String, Object> pm = new LinkedHashMap<>();
				pm.put("lineNo",  sl.line + 1);
				pm.put("error",   true);
				pm.put("message", sl.reason);
				problemsJson.add(pm);
			}
			if ( ! problemsJson.isEmpty() )
			{
				resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
				Map<String, Object> err = new LinkedHashMap<>();
				err.put("status",   "FAILED");
				err.put("message",  "An encrypted value does not decrypt, nothing was saved.");
				err.put("problems", problemsJson);
				om.writeValue(resp.getWriter(), err);
				return;
			}
			if (body != null && body.path("encryptSecrets").asBoolean(false))
			{
				List<Map<String, Object>> reps = encryptSecretLines(content, null);
				content        = applyLineReplacements(content, reps);
				encryptedCount = reps.size();
				if (encryptedCount > 0)
					_logger.info("ConfUpdateAdminServlet: " + encryptedCount + " secret value(s) encrypted in '" + f.getName() + "' on save by " + actor + ".");
			}
		}

		if ("SERVER_LIST".equals(f.getName()))
		{
			ServerAdminServlet sa = new ServerAdminServlet(resolveConfDir(), null, null, null, PlatformUtils.isWindows());
			List<ServerListFile.Problem> problems = ServerListFile.parse(content).validate(sa::resolveScript);
			for (ServerListFile.Problem p : problems)
			{
				Map<String, Object> pm = new LinkedHashMap<>();
				pm.put("lineNo",  p.lineNo);
				pm.put("error",   p.error);
				pm.put("message", p.message);
				problemsJson.add(pm);
			}
			if (ServerListFile.hasErrors(problems))
			{
				resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
				Map<String, Object> err = new LinkedHashMap<>();
				err.put("status",   "FAILED");
				err.put("message",  "SERVER_LIST has errors, nothing was saved.");
				err.put("problems", problemsJson);
				om.writeValue(resp.getWriter(), err);
				return;
			}
		}

		// Keep the line endings of the file
		byte[] oldBytes = Files.readAllBytes(f.toPath());
		String oldText  = decodeUtf8OrLatin1(oldBytes);
		String lineSep  = oldText.contains("\r\n") ? "\r\n" : "\n";
		String newText  = normalizeLineSeparator(content, lineSep);
		if ( ! newText.isEmpty() && ! newText.endsWith(lineSep) )
			newText += lineSep;
		Charset cs = oldText.equals(new String(oldBytes, StandardCharsets.UTF_8)) ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1;

		File bak = createTimestampedBackup(f, "bak");
		Files.write(f.toPath(), newText.getBytes(cs)); // an existing file keeps its permissions (the 'x' of a .sh)

		_logger.info("ConfUpdateAdminServlet: SAVE '" + f.getAbsolutePath() + "' (size " + oldBytes.length + " -> " + f.length() + ", backup '" + bak.getName() + "') by " + actor + ".");

		if ("SERVER_LIST".equals(f.getName()) && PlatformUtils.isWindows() && _confDirOverride == null) // not from unit tests
			ServerAdminServlet.notifyStarterReload();

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",         "success");
		out.put("file",           id.trim());
		out.put("lastModifiedMs", f.lastModified());
		out.put("backupFile",     bak.getName());
		out.put("problems",       problemsJson);
		out.put("encrypted",      encryptedCount);
		out.put("message",        "Saved '" + f.getName() + "' (backup: backup/" + bak.getName() + ")."
				+ (encryptedCount > 0 ? " " + encryptedCount + " secret value(s) encrypted." : ""));
		om.writeValue(resp.getWriter(), out);
	}

	// -------------------------------------------------------------------------
	// Secrets in a .conf file: op = secretLines / encryptLines / encryptValue (and the check in plainWrite)
	// 'encrypted:' = hidden, not secure: the key is in the source. Values are never logged or sent back in plain text.
	// -------------------------------------------------------------------------

	/** A property whose key is a secret ({@link PropertyCatalog#isSecretKey(String)}), not commented out */
	private static class SecretLine
	{
		int    line;      // 0 based: the key's line
		int    endLine;   // the last line of the value (a value continued with '\' at the end of the line)
		String key;
		String state;     // plain | encrypted | badEncrypted | skipped (empty, ${ENV}, prop:, oscmd:, gcp-iam, ...)
		String reason;    // skipped: why it can not be encrypted, badEncrypted: the error
		String prefix;    // the line up to the value: '   key = '
		String value;     // the value as Configuration reads it (escapes resolved, continued lines joined)
	}

	// A property line (not a comment): indent, key, separator ('=', ':' or white space), value
	private static final Pattern SECRET_PROP_LINE = Pattern.compile("^(\\s*)([^=:\\s#!\\\\][^=:\\s\\\\]*)(\\s*[=:]\\s*|\\s+)(.*)$");

	private static boolean continuesOnNextLine(String line)
	{
		int n = 0;
		for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--)
			n++;
		return n % 2 == 1;
	}

	/** The secret properties of a .conf text: what is plain text (can be encrypted), encrypted, encrypted for another key, or can not be encrypted */
	private static List<SecretLine> findSecretLines(String text)
	{
		List<SecretLine> list  = new ArrayList<>();
		String[]         lines = text.split("\\r?\\n", -1);
		for (int i = 0; i < lines.length; i++)
		{
			String t = lines[i];
			if (t.trim().isEmpty() || t.trim().startsWith("#") || t.trim().startsWith("!"))
				continue;   // a comment does not continue on the next line
			int end = i;
			while (continuesOnNextLine(lines[end]) && end + 1 < lines.length)
				end++;
			int start = i;
			i = end;   // the next key is after the value's last line

			Matcher m = SECRET_PROP_LINE.matcher(t);
			if ( ! m.matches() || ! PropertyCatalog.isSecretKey(m.group(2)) )
				continue;

			// The value as Configuration (a java.util.Properties) reads it
			Properties p = new Properties();
			try { p.load(new StringReader(String.join("\n", Arrays.copyOfRange(lines, start, end + 1)))); }
			catch (IOException | IllegalArgumentException ex) { continue; }   // a bad unicode escape
			if (p.size() != 1)
				continue;
			String key = p.stringPropertyNames().iterator().next();

			SecretLine sl = new SecretLine();
			sl.line    = start;
			sl.endLine = end;
			sl.key     = key;
			sl.prefix  = m.group(1) + m.group(2) + m.group(3);
			sl.value   = p.getProperty(key, "");
			if (Configuration.isEncryptedValue(sl.value.trim()))
			{
				String dec = null;
				try { dec = Configuration.decryptPropertyValue(key, sl.value.trim()); } catch (RuntimeException ignore) {}
				// A wrong key: decrypt() returns null (bad padding), and in the rare case it passes, control characters
				boolean ok = dec != null && ! dec.chars().anyMatch(c -> c < 0x20 && c != '\t');
				sl.state  = ok ? "encrypted" : "badEncrypted";
				sl.reason = ok ? null : "'" + key + "': the encrypted value does not decrypt with this key (encrypted for another key, a renamed key, or cut off). Type the value again.";
			}
			else
			{
				sl.reason = Configuration.getNotEncryptableReason(sl.value);
				sl.state  = sl.reason == null ? "plain" : "skipped";
			}
			list.add(sl);
		}
		return list;
	}

	/**
	 * The lines that encrypt the plain text secrets: [{ line, endLine, text }] (text = the new line, 'key = encrypted:...')
	 * @param onlyLines  the key lines (0 based) to encrypt, null = all plain text secrets
	 */
	private static List<Map<String, Object>> encryptSecretLines(String text, List<Integer> onlyLines)
	{
		List<Map<String, Object>> reps = new ArrayList<>();
		for (SecretLine sl : findSecretLines(text))
		{
			if ( ! "plain".equals(sl.state) || (onlyLines != null && ! onlyLines.contains(sl.line)) )
				continue;
			Map<String, Object> r = new LinkedHashMap<>();
			r.put("line",    sl.line);
			r.put("endLine", sl.endLine);
			r.put("key",     sl.key);
			r.put("text",    sl.prefix + Configuration.encryptPropertyValue(sl.key, sl.value));
			reps.add(r);
		}
		return reps;
	}

	/** The text with the replacements of {@link #encryptSecretLines(String, List)} (lines separated by '\n') */
	private static String applyLineReplacements(String text, List<Map<String, Object>> reps)
	{
		if (reps.isEmpty())
			return text;
		List<String> lines = new ArrayList<>(Arrays.asList(text.split("\\r?\\n", -1)));
		for (int i = reps.size() - 1; i >= 0; i--)   // from the end: the line numbers before stay right
		{
			Map<String, Object> r = reps.get(i);
			int from = (Integer) r.get("line"), to = (Integer) r.get("endLine");
			for (int l = to; l > from; l--)
				lines.remove(l);
			lines.set(from, (String) r.get("text"));
		}
		return String.join("\n", lines);
	}

	/** op=secretLines { text }: the secret properties of the editor's text (no values): for the editor's marks and its "Encrypt secrets" button */
	private void handleSecretLines(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		String text = body != null ? body.path("text").asText("") : "";
		List<Map<String, Object>> lines = new ArrayList<>();
		for (SecretLine sl : findSecretLines(text))
		{
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("line",    sl.line);
			m.put("endLine", sl.endLine);
			m.put("key",     sl.key);
			m.put("state",   sl.state);
			if (sl.reason != null)
				m.put("reason", sl.reason);
			lines.add(m);
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status", "success");
		out.put("lines",  lines);
		om.writeValue(resp.getWriter(), out);
	}

	/** op=encryptLines { text, lines: [0 based key lines] (none = all) }: the new lines, the editor puts them in (one undo step) */
	private void handleEncryptLines(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		String        text  = body != null ? body.path("text").asText("") : "";
		List<Integer> only  = null;
		if (body != null && body.has("lines") && body.get("lines").isArray())
		{
			only = new ArrayList<>();
			for (JsonNode n : body.get("lines"))
				only.add(n.asInt());
		}
		List<Map<String, Object>> reps = encryptSecretLines(text, only);
		if ( ! reps.isEmpty() )
			_logger.info("ConfUpdateAdminServlet: " + reps.size() + " secret value(s) encrypted in the editor by user '" + req.getRemoteUser() + "' from '" + req.getRemoteAddr() + "'.");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status",       "success");
		out.put("replacements", reps);
		om.writeValue(resp.getWriter(), out);
	}

	/** op=encryptValue { key, value }: 'encrypted:...' for a value typed in the editor's password prompt */
	private void handleEncryptValue(HttpServletRequest req, HttpServletResponse resp, ObjectMapper om, JsonNode body)
	throws IOException
	{
		String key   = body != null ? body.path("key"  ).asText("").trim() : "";
		String value = body != null ? body.path("value").asText("")        : "";
		String why   = key.isEmpty() ? "No key." : Configuration.getNotEncryptableReason(value);
		if (why != null)
		{
			sendErrorJson(resp, om, HttpServletResponse.SC_BAD_REQUEST, "Not encrypted: " + why);
			return;
		}
		_logger.info("ConfUpdateAdminServlet: the value of '" + key + "' encrypted in the editor by user '" + req.getRemoteUser() + "' from '" + req.getRemoteAddr() + "'.");

		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status", "success");
		out.put("value",  Configuration.encryptPropertyValue(key, value));
		om.writeValue(resp.getWriter(), out);
	}

	// -------------------------------------------------------------------------
	// Security, path validation & secret masking helpers
	// -------------------------------------------------------------------------

	/**
	 * Resolve a direct child file inside {@code dir} (no subdirectories, no '..' traversal).
	 */
	private static File resolveDirectFileInDir(File dir, String name)
	{
		if (dir == null || StringUtil.isNullOrBlank(name))
			return null;
		String trimmed = name.trim();
		if (trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains(".."))
			return null;
		File resolved = Helper.getFileInsideDir(dir.getAbsolutePath(), trimmed);
		if (resolved == null)
			return null;
		return resolved;
	}

	private static File resolveBackupFile(File confDir, String confName, String bakName, String location)
	{
		if (StringUtil.isNullOrBlank(confName) || StringUtil.isNullOrBlank(bakName))
			return null;
		String cleanConf = confName.trim();
		String cleanBak  = bakName.trim();
		if (!cleanBak.startsWith(cleanConf + ".") || !cleanBak.toLowerCase(Locale.ROOT).endsWith(".bak"))
			return null;

		File baseDir = "conf".equalsIgnoreCase(location) ? confDir : new File(confDir, "backup");
		return resolveDirectFileInDir(baseDir, cleanBak);
	}

	private static File resolveTemplateParameter(String templateParam, File currentFile, File templateDir)
	throws IOException
	{
		if (templateDir == null || !templateDir.isDirectory())
			return null;

		if (StringUtil.isNullOrBlank(templateParam))
			return currentFile != null ? DbxConfUpdater.autoDetectTemplate(currentFile, templateDir) : null;

		String clean = templateParam.trim();
		// Reject any path separator so callers can only pick templates inside templateDir
		if (clean.contains("/") || clean.contains("\\") || clean.contains(".."))
			return null;

		File directInTpl = resolveDirectFileInDir(templateDir, clean);
		if (directInTpl != null && directInTpl.isFile())
			return directInTpl;

		// Allow tier shorthand SMALL|MEDIUM|LARGE|ALL when currentFile identifies DBMS
		try
		{
			File resolved = DbxConfUpdater.resolveTemplateArg(clean, currentFile, templateDir);
			if (resolved != null && Helper.getFileInsideDir(templateDir.getAbsolutePath(), resolved.getName()) != null)
				return resolved;
		}
		catch (IOException ignore)
		{
		}
		return null;
	}

	/** A copy in 'backup/' next to the file: name.yyyy-MM-dd_HHmmss_SSS.suffix (also used by ServerAdminServlet) */
	static File createTimestampedBackup(File targetFile, String suffix)
	throws IOException
	{
		File parent    = targetFile.getAbsoluteFile().getParentFile();
		File backupDir = new File(parent, "backup");
		if (!backupDir.exists())
			backupDir.mkdirs();
		File destDir = backupDir.isDirectory() ? backupDir : parent;

		String ts  = new SimpleDateFormat("yyyy-MM-dd_HHmmss_SSS").format(new Date());
		File   bak = new File(destDir, targetFile.getName() + "." + ts + "." + suffix);
		Files.copy(targetFile.toPath(), bak.toPath(), StandardCopyOption.REPLACE_EXISTING);
		return bak;
	}

	private static class MaskedContent
	{
		final String text;
		final int    secretLineCount;
		MaskedContent(String text, int secretLineCount)
		{
			this.text            = text;
			this.secretLineCount = secretLineCount;
		}
	}

	private static MaskedContent readAndMaskText(File f, boolean showSecrets)
	throws IOException
	{
		byte[] bytes = Files.readAllBytes(f.toPath());
		String decoded = decodeUtf8OrLatin1(bytes);
		// Normalize CRLF -> LF for clean client-side jsdiff rendering
		String lfText = decoded.replace("\r\n", "\n").replace("\r", "\n");
		return maskMultiLineText(lfText, showSecrets);
	}

	private static MaskedContent maskMultiLineText(String lfText, boolean showSecrets)
	{
		if (lfText == null || lfText.isEmpty())
			return new MaskedContent("", 0);

		boolean trailingNl = lfText.endsWith("\n");
		String[] rawLines = lfText.split("\n", -1);
		int limit = trailingNl ? rawLines.length - 1 : rawLines.length;

		StringBuilder sb = new StringBuilder(lfText.length());
		int secretCount = 0;
		for (int i = 0; i < limit; i++)
		{
			String line   = rawLines[i];
			String masked = DbxTuneConfServlet.maskSecrets(line);
			if (!masked.equals(line))
				secretCount++;
			sb.append(showSecrets ? line : masked);
			if (i < limit - 1 || trailingNl)
				sb.append('\n');
		}
		return new MaskedContent(sb.toString(), secretCount);
	}

	private static int countSecretsIn(File curFile, File tplFile, List<String> mergedLines)
	throws IOException
	{
		int cnt = 0;
		if (curFile != null && curFile.isFile())
			cnt += readAndMaskText(curFile, true).secretLineCount;
		if (tplFile != null && tplFile.isFile())
			cnt += readAndMaskText(tplFile, true).secretLineCount;
		if (mergedLines != null)
		{
			for (String l : mergedLines)
				if (!DbxTuneConfServlet.maskSecrets(l).equals(l))
					cnt++;
		}
		return cnt;
	}

	private static String maskKeyValueForJson(String key, String value)
	{
		if (value == null)
			return null;
		String probe  = (key != null ? key : "x") + " = " + value;
		String masked = DbxTuneConfServlet.maskSecrets(probe);
		int eq = masked.indexOf('=');
		return eq >= 0 ? masked.substring(eq + 1).trim() : masked;
	}

	private static String decodeUtf8OrLatin1(byte[] bytes)
	{
		int offset = 0;
		if (bytes.length >= 3
				&& (bytes[0] & 0xFF) == 0xEF
				&& (bytes[1] & 0xFF) == 0xBB
				&& (bytes[2] & 0xFF) == 0xBF)
		{
			offset = 3;
		}
		try
		{
			CharBuffer cb = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset));
			return cb.toString();
		}
		catch (CharacterCodingException ex)
		{
			return new String(bytes, offset, bytes.length - offset, Charset.forName("ISO-8859-1"));
		}
	}

	private static String normalizeLineSeparator(String text, String lineSep)
	{
		String lf = text.replace("\r\n", "\n").replace("\r", "\n");
		return "\r\n".equals(lineSep) ? lf.replace("\n", "\r\n") : lf;
	}

	private static String getParamOrJson(HttpServletRequest req, JsonNode body, String name, String defaultVal)
	{
		String qp = Helper.getParameter(req, name);
		if (qp != null)
			return qp;
		if (body != null && body.hasNonNull(name))
			return body.get(name).asText();
		return defaultVal;
	}

	private static boolean getBoolParamOrJson(HttpServletRequest req, JsonNode body, String name, boolean defaultVal)
	{
		String qp = Helper.getParameter(req, name);
		if (qp != null)
			return "true".equalsIgnoreCase(qp.trim()) || "1".equals(qp.trim()) || "yes".equalsIgnoreCase(qp.trim());
		if (body != null && body.hasNonNull(name))
		{
			JsonNode n = body.get(name);
			return n.isBoolean() ? n.booleanValue() : "true".equalsIgnoreCase(n.asText().trim());
		}
		return defaultVal;
	}

	private static String formatTs(long millis)
	{
		return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(millis));
	}

	private static void sendErrorJson(HttpServletResponse resp, ObjectMapper om, int httpStatus, String message)
	throws IOException
	{
		resp.setStatus(httpStatus);
		Map<String, Object> err = new LinkedHashMap<>();
		err.put("status",  "FAILED");
		err.put("message", message != null ? message : "Unexpected error");
		om.writeValue(resp.getWriter(), err);
	}
}

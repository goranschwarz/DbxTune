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
package com.dbxtune.utils;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringReader;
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
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;

/**
 * Utility to upgrade an existing customer configuration file (e.g. {@code ~/.dbxtune/dbxc/conf/ase.GENERIC.conf}
 * or {@code DBX_CENTRAL.conf}) or create a new configuration file from a shipped release template
 * (e.g. {@code resources/dbxcentral/scripts/conf/ase.GENERIC.LARGE.conf} or {@code SMALL}).
 * <p>
 * Design ("Template-First"):
 * <ul>
 *   <li>Uses the target {@code template} file verbatim as the output skeleton so 100% of new comments,
 *       sections, CounterModels ({@code Cm*}), and {@code #... = USE_DEFAULT:...} hints are included.</li>
 *   <li>Extracts effective customer customizations from {@code current} (skipping unedited placeholders
 *       such as {@code fixme@fixme.com}, {@code smtp.acme.com}, {@code USE_DEFAULT:...}, and semantically
 *       identical {@code encrypted:...} values) and replays them onto the template.</li>
 *   <li>When switching collector template tiers (e.g. {@code LARGE} &rarr; {@code SMALL}), adopts the new
 *       template's {@code CounterSet.template.default} and {@code Cm*.persistCounters} preset by default
 *       while carrying over site/environment settings ({@code mail.*}, {@code PCS}, {@code Alarm*},
 *       {@code DSR}, {@code udc.*}, and non-persist CM settings/alarms).</li>
 *   <li>Routes dynamic customer keys not present in the template into the matching section anchor.</li>
 * </ul>
 */
public class DbxConfUpdater
{
	public static final String PROPKEY_TEMPLATE_DEFAULT = "CounterSet.template.default";
	public static final String UPDATED_BY_PREFIX        = "Updated by dbxConfUpdate:";

	private static final Set<String> KNOWN_TIERS = new LinkedHashSet<>(Arrays.asList("SMALL", "MEDIUM", "LARGE", "ALL"));
	private static final Set<String> KNOWN_DBMS  = new LinkedHashSet<>(Arrays.asList("ase", "db2", "mysql", "oracle", "postgres", "rs", "sqlserver"));

	/** Single '#' or '!' commented property slot: e.g. '#CmXxx.postponeTime = USE_DEFAULT:0' or '#DbxCentral.llm.enabled=false' */
	private static final Pattern COMMENTED_PROP_PATTERN = Pattern.compile("^\\s*[#!](?![#!=-])\\s*([A-Za-z][A-Za-z0-9_.-]*\\.[A-Za-z0-9_.-]*)\\s*([=:])(.*)$");

	/** Section BEGIN / END markers in WizardOffline collector configs and DBX_CENTRAL.conf */
	private static final Pattern BEGIN_SECTION_PATTERN  = Pattern.compile("^\\s*#+[-=]*\\s*BEGIN:\\s*(.+?)\\s*$");
	private static final Pattern END_SECTION_PATTERN    = Pattern.compile("^\\s*#+[-=]*\\s*END:\\s*(.+?)\\s*$");
	private static final Pattern CM_SUBSECTION_PATTERN  = Pattern.compile("^\\s*##----\\s*(Options|Settings|Alarms)\\s*----\\s*$");

	/** Header metadata lines ignored when checking whether a file is already up to date */
	private static final Pattern IGNORED_META_LINE      = Pattern.compile("^\\s*#+\\s*(Last save time:|Updated by dbxConfUpdate:).*$");

	/** Placeholder angle-bracket values such as '<Anthropic API key>' or '<GCP project id>' */
	private static final Pattern ANGLE_PLACEHOLDER      = Pattern.compile("^<[^<>]+>$");

	// -------------------------------------------------------------------------
	// Public model classes
	// -------------------------------------------------------------------------

	public enum ChangeType
	{
		/** Active key in both current and template; customer's modified value preserved */
		KEPT_CUSTOM,
		/** Active key in current matched a commented '#key = ...' slot in template; uncommented with customer's value */
		UNCOMMENTED_CUSTOM,
		/** Key was active in template, but commented out in current; kept commented out */
		COMMENTED_BY_USER,
		/** Active key in current has the value of the template's '#key = USE_DEFAULT:value' hint; the template line is kept (commented out) */
		DEFAULT_LEFT_COMMENTED,
		/** Active key in current does not exist in template; inserted into matching section */
		INSERTED_CUSTOM,
		/** Active key in current belongs to a CounterModel not present in collector template */
		UNMATCHED_DEPRECATED,
		/** CounterSet.template.default or Cm*.persistCounters updated to match new template tier */
		TIER_PRESET_APPLIED,
		/** Brand-new active key from template (did not exist in current) */
		ADDED_ACTIVE_KEY,
		/** Brand-new commented property slot from template (did not exist in current) */
		ADDED_COMMENTED_KEY
	}

	public static class KeyChange
	{
		public final ChangeType type;
		public final String     key;
		public final String     currentValue;
		public final String     templateValue;
		public final String     detail;

		public KeyChange(ChangeType type, String key, String currentValue, String templateValue, String detail)
		{
			this.type          = type;
			this.key           = key;
			this.currentValue  = currentValue;
			this.templateValue = templateValue;
			this.detail        = detail;
		}

		@Override
		public String toString()
		{
			return type + "[" + key + ": cur='" + currentValue + "', tpl='" + templateValue + "'"
					+ (detail != null && !detail.isEmpty() ? ", " + detail : "") + "]";
		}
	}

	public static class MergeOptions
	{
		/** Keep current's Cm*.persistCounters even when switching template tiers (e.g. LARGE -> SMALL) */
		public boolean keepCmPersist       = false;
		/** Reset Cm*.persistCounters to template's preset even when staying on the same tier */
		public boolean resetCmPersist      = false;
		/** Add/update '# Updated by dbxConfUpdate: ...' header line */
		public boolean addUpdateHeaderNote = true;
		/** Optional label for the template shown in header/notes */
		public String  templateDisplayName = null;
		/** Optional shipped template matching current's old tier (for 3-way tier-switch notes) */
		public File    oldTierTemplateFile = null;
	}

	public static class MergeResult
	{
		public List<String>    mergedLines     = new ArrayList<>();
		public Charset         charset         = StandardCharsets.UTF_8;
		public String          lineSeparator   = System.lineSeparator();
		public boolean         hasUtf8Bom      = false;
		public boolean         upToDate        = false;
		public String          currentTier     = null;
		public String          templateTier    = null;
		public boolean         tierSwitched    = false;
		public List<String>    addedSections   = new ArrayList<>();
		public List<KeyChange> changes         = new ArrayList<>();
		public List<String>    warnings        = new ArrayList<>();
		public File            outputFile      = null;
		public File            backupFile      = null;

		public List<KeyChange> getChanges(ChangeType... types)
		{
			Set<ChangeType> filter = new LinkedHashSet<>(Arrays.asList(types));
			return changes.stream().filter(c -> filter.contains(c.type)).collect(Collectors.toList());
		}

		public int countChanges(ChangeType... types)
		{
			return getChanges(types).size();
		}

		public String getMergedContent()
		{
			String body = String.join(lineSeparator, mergedLines);
			if (!mergedLines.isEmpty())
				body += lineSeparator;
			return (hasUtf8Bom ? "\uFEFF" : "") + body;
		}
	}

	// -------------------------------------------------------------------------
	// Internal AST for parsed configuration files
	// -------------------------------------------------------------------------

	enum EntryKind
	{
		BLANK,
		DOC_COMMENT,
		COMMENTED_PROP,
		ACTIVE_PROP
	}

	static class ConfEntry
	{
		EntryKind    kind;
		List<String> rawLines = new ArrayList<>();
		String       key;
		String       parsedValue;
		boolean      isUseDefault;
		String       sectionId;
		String       subSection;
		List<String> attachedUserComments = new ArrayList<>();
	}

	static class ParsedConfFile
	{
		File                        sourceFile;
		Charset                     charset       = StandardCharsets.UTF_8;
		String                      lineSeparator = System.lineSeparator();
		boolean                     hasUtf8Bom    = false;
		boolean                     trailingNewline = true;
		List<String>                physicalLines = new ArrayList<>();
		List<ConfEntry>             entries       = new ArrayList<>();
		Map<String, ConfEntry>      activeProps   = new LinkedHashMap<>();
		Map<String, ConfEntry>      commentedProps = new LinkedHashMap<>();
		/** Normalized sectionId -> original section title */
		Map<String, String>         sections      = new LinkedHashMap<>();
		boolean                     isCollectorWizardFormat = false;

		String getActiveValue(String key)
		{
			ConfEntry e = activeProps.get(key);
			return e != null ? e.parsedValue : null;
		}

		boolean hasKeyAnywhere(String key)
		{
			return activeProps.containsKey(key) || commentedProps.containsKey(key);
		}
	}

	// -------------------------------------------------------------------------
	// File reading & parsing
	// -------------------------------------------------------------------------

	static ParsedConfFile parseFile(File file) throws IOException
	{
		byte[] bytes = Files.readAllBytes(file.toPath());
		ParsedConfFile parsed = parseBytes(bytes);
		parsed.sourceFile = file;
		return parsed;
	}

	public static ParsedConfFile parseString(String content)
	{
		ParsedConfFile parsed = parseBytes(content.getBytes(StandardCharsets.UTF_8));
		return parsed;
	}

	static ParsedConfFile parseBytes(byte[] bytes)
	{
		ParsedConfFile result = new ParsedConfFile();

		int offset = 0;
		if (bytes.length >= 3
				&& (bytes[0] & 0xFF) == 0xEF
				&& (bytes[1] & 0xFF) == 0xBB
				&& (bytes[2] & 0xFF) == 0xBF)
		{
			result.hasUtf8Bom = true;
			offset = 3;
		}

		String decoded;
		try
		{
			CharBuffer cb = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset));
			decoded = cb.toString();
			result.charset = StandardCharsets.UTF_8;
		}
		catch (CharacterCodingException ex)
		{
			decoded = new String(bytes, offset, bytes.length - offset, StandardCharsets.ISO_8859_1);
			result.charset = StandardCharsets.ISO_8859_1;
		}

		// Detect dominant line ending
		int crlfCount = 0;
		int lfOnlyCount = 0;
		for (int i = 0; i < decoded.length(); i++)
		{
			if (decoded.charAt(i) == '\n')
			{
				if (i > 0 && decoded.charAt(i - 1) == '\r')
					crlfCount++;
				else
					lfOnlyCount++;
			}
		}
		if (crlfCount > 0 || lfOnlyCount > 0)
			result.lineSeparator = (crlfCount >= lfOnlyCount) ? "\r\n" : "\n";

		result.trailingNewline = decoded.isEmpty() || decoded.endsWith("\n");

		// Split into physical lines without discarding trailing blank lines inside body
		List<String> lines = splitLines(decoded);
		result.physicalLines = lines;

		// Parse into logical entries
		String currentSectionId = null;
		String currentSubSection = null;
		boolean pastInitialBanner = false;
		List<String> pendingSingleHashComments = new ArrayList<>();

		int i = 0;
		while (i < lines.size())
		{
			String line = lines.get(i);
			String trimmed = line.trim();

			if (trimmed.isEmpty())
			{
				pastInitialBanner = true;
				pendingSingleHashComments.clear();
				ConfEntry e = new ConfEntry();
				e.kind = EntryKind.BLANK;
				e.rawLines.add(line);
				e.sectionId = currentSectionId;
				e.subSection = currentSubSection;
				result.entries.add(e);
				i++;
				continue;
			}

			// Check section BEGIN / END / subsection markers
			Matcher beginM = BEGIN_SECTION_PATTERN.matcher(line);
			if (beginM.matches())
			{
				String rawTitle = beginM.group(1).trim();
				String secId = normalizeSectionId(rawTitle);
				currentSectionId = secId;
				currentSubSection = null;
				result.sections.put(secId, rawTitle);
				if (line.trim().startsWith("##---- BEGIN:"))
					result.isCollectorWizardFormat = true;

				pendingSingleHashComments.clear();
				ConfEntry e = new ConfEntry();
				e.kind = EntryKind.DOC_COMMENT;
				e.rawLines.add(line);
				e.sectionId = currentSectionId;
				result.entries.add(e);
				i++;
				continue;
			}

			Matcher endM = END_SECTION_PATTERN.matcher(line);
			if (endM.matches())
			{
				pendingSingleHashComments.clear();
				ConfEntry e = new ConfEntry();
				e.kind = EntryKind.DOC_COMMENT;
				e.rawLines.add(line);
				e.sectionId = currentSectionId;
				e.subSection = currentSubSection;
				result.entries.add(e);
				currentSectionId = null;
				currentSubSection = null;
				i++;
				continue;
			}

			Matcher subM = CM_SUBSECTION_PATTERN.matcher(line);
			if (subM.matches())
			{
				currentSubSection = subM.group(1);
				pendingSingleHashComments.clear();
				ConfEntry e = new ConfEntry();
				e.kind = EntryKind.DOC_COMMENT;
				e.rawLines.add(line);
				e.sectionId = currentSectionId;
				e.subSection = currentSubSection;
				result.entries.add(e);
				i++;
				continue;
			}

			// Comment line?
			if (trimmed.charAt(0) == '#' || trimmed.charAt(0) == '!')
			{
				// Check if it is a single-'#' commented property slot
				Matcher cmProp = COMMENTED_PROP_PATTERN.matcher(line);
				if (cmProp.matches())
				{
					pendingSingleHashComments.clear();
					String uncommented = line.replaceFirst("^(\\s*)[#!]+\\s*", "$1");
					String[] kv = parseSinglePropEntry(Collections.singletonList(uncommented));
					if (kv != null)
					{
						ConfEntry e = new ConfEntry();
						e.kind = EntryKind.COMMENTED_PROP;
						e.rawLines.add(line);
						e.key = kv[0];
						e.parsedValue = kv[1];
						e.isUseDefault = isUseDefaultValue(kv[1]);
						e.sectionId = currentSectionId;
						e.subSection = currentSubSection;
						result.entries.add(e);
						result.commentedProps.putIfAbsent(e.key, e);
						i++;
						continue;
					}
				}

				// Doc comment or customer inline note
				ConfEntry e = new ConfEntry();
				e.kind = EntryKind.DOC_COMMENT;
				e.rawLines.add(line);
				e.sectionId = currentSectionId;
				e.subSection = currentSubSection;
				result.entries.add(e);

				if (isCustomerInlineCommentCandidate(trimmed, pastInitialBanner))
					pendingSingleHashComments.add(line);
				else
					pendingSingleHashComments.clear();

				i++;
				continue;
			}

			// Active property (possibly multi-line with trailing '\')
			pastInitialBanner = true;
			List<String> propLines = new ArrayList<>();
			propLines.add(line);
			while (hasTrailingContinuationBackslash(propLines.get(propLines.size() - 1)) && (i + 1) < lines.size())
			{
				i++;
				propLines.add(lines.get(i));
			}

			String[] kv = parseSinglePropEntry(propLines);
			ConfEntry e = new ConfEntry();
			e.rawLines.addAll(propLines);
			e.sectionId = currentSectionId;
			e.subSection = currentSubSection;
			if (kv != null && !kv[0].isEmpty())
			{
				e.kind = EntryKind.ACTIVE_PROP;
				e.key = kv[0];
				e.parsedValue = kv[1];
				e.isUseDefault = isUseDefaultValue(kv[1]);
				if (!pendingSingleHashComments.isEmpty())
				{
					e.attachedUserComments.addAll(pendingSingleHashComments);
				}
				// Last active occurrence wins (matches java.util.Properties)
				result.activeProps.put(e.key, e);
			}
			else
			{
				e.kind = EntryKind.DOC_COMMENT;
			}
			pendingSingleHashComments.clear();
			result.entries.add(e);
			i++;
		}

		return result;
	}

	private static List<String> splitLines(String text)
	{
		List<String> lines = new ArrayList<>();
		if (text.isEmpty())
			return lines;

		int start = 0;
		int len = text.length();
		for (int i = 0; i < len; i++)
		{
			char c = text.charAt(i);
			if (c == '\n')
			{
				int end = (i > start && text.charAt(i - 1) == '\r') ? i - 1 : i;
				lines.add(text.substring(start, end));
				start = i + 1;
			}
		}
		if (start < len)
		{
			lines.add(text.substring(start));
		}
		return lines;
	}

	private static boolean hasTrailingContinuationBackslash(String line)
	{
		int count = 0;
		for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--)
			count++;
		return (count % 2) == 1;
	}

	private static String[] parseSinglePropEntry(List<String> propLines)
	{
		String joined = String.join("\n", propLines);
		Properties p = new Properties();
		try
		{
			p.load(new StringReader(joined));
		}
		catch (Exception ex)
		{
			// Fallback manual split if malformed unicode escape exists in user file
			int sepIdx = findSeparatorIndex(propLines.get(0));
			if (sepIdx > 0)
			{
				String k = propLines.get(0).substring(0, sepIdx).trim();
				String v = propLines.get(0).substring(findValueStart(propLines.get(0)));
				return new String[] { k, v };
			}
			return null;
		}
		if (p.isEmpty())
			return null;
		String key = p.stringPropertyNames().iterator().next();
		return new String[] { key, p.getProperty(key, "") };
	}

	private static boolean isCustomerInlineCommentCandidate(String trimmedComment, boolean pastInitialBanner)
	{
		if (!pastInitialBanner)
			return false;
		// Banner/doc comments in templates always start with '##', '#==', '#--', or ignored meta lines
		if (trimmedComment.startsWith("##") || trimmedComment.startsWith("#=") || trimmedComment.startsWith("#-"))
			return false;
		if (IGNORED_META_LINE.matcher(trimmedComment).matches())
			return false;
		return trimmedComment.startsWith("#");
	}

	static String normalizeSectionId(String rawBeginTitle)
	{
		String t = rawBeginTitle.trim();
		// Collector CM sections look like: "CmProcessActivity -- DisplayName='Processes' -- TabGroup='Server'"
		if (t.startsWith("Cm"))
		{
			int spaceOrDash = t.indexOf(' ');
			if (spaceOrDash > 0)
				return t.substring(0, spaceOrDash).trim();
		}
		// Strip trailing '---' or '===' if any
		t = t.replaceAll("[-=]+\\s*$", "").trim();
		return t;
	}

	// -------------------------------------------------------------------------
	// Placeholder & value comparison helpers
	// -------------------------------------------------------------------------

	/** The value of a 'USE_DEFAULT:value' hint (the application default), null if it isn't one (or a bare 'USE_DEFAULT') */
	static String useDefaultHintValue(String parsedValue)
	{
		if (parsedValue == null)
			return null;
		String t = parsedValue.trim();
		return t.startsWith(Configuration.USE_DEFAULT_PREFIX) ? t.substring(Configuration.USE_DEFAULT_PREFIX.length()).trim() : null;
	}

	static boolean isUseDefaultValue(String parsedValue)
	{
		if (parsedValue == null)
			return false;
		String t = parsedValue.trim();
		return t.startsWith(Configuration.USE_DEFAULT_PREFIX) || t.equals("USE_DEFAULT");
	}

	public static boolean isPlaceholderValue(String key, String parsedValue)
	{
		if (parsedValue == null)
			return false;
		String t = parsedValue.trim();
		if (t.isEmpty())
			return false;

		String lower = t.toLowerCase(Locale.ROOT);
		if (lower.contains("fixme.com") || lower.contains("acme.com"))
			return true;

		if (t.equals("xxx")
				|| t.equals("###")
				|| t.equals("{true|false}")
				|| t.equals("*secret*")
				|| t.equals("**secret**")
				|| t.equals("your-secret-token-here"))
		{
			return true;
		}

		if (ANGLE_PLACEHOLDER.matcher(t).matches())
			return true;

		return false;
	}

	static boolean valuesSemanticallyEqual(String key, String valA, String valB)
	{
		if (Objects.equals(valA, valB))
			return true;
		if (valA == null || valB == null)
			return false;

		String trimA = valA.trim();
		String trimB = valB.trim();
		if (trimA.equals(trimB))
			return true;

		// Compare encrypted values by decrypted plaintext (e.g. differently salted empty H2 passwords)
		if (Configuration.isEncryptedValue(trimA) || Configuration.isEncryptedValue(trimB))
		{
			try
			{
				String decA = Configuration.isEncryptedValue(trimA) ? Configuration.decryptPropertyValue(key, trimA) : trimA;
				String decB = Configuration.isEncryptedValue(trimB) ? Configuration.decryptPropertyValue(key, trimB) : trimB;
				if (decA != null && decB != null && decA.equals(decB))
					return true;
			}
			catch (Exception ignore)
			{
				// Fall through to raw inequality
			}
		}

		return false;
	}

	static boolean isCmPersistCountersKey(String key)
	{
		if (key == null || !key.startsWith("Cm") || !key.endsWith(".persistCounters"))
			return false;
		// Match 'CmXxx.persistCounters' only (NOT CmXxx.persistCounters.abs/diff/rate)
		int firstDot = key.indexOf('.');
		int lastDot  = key.lastIndexOf('.');
		return firstDot > 2 && firstDot == lastDot;
	}

	static boolean isTierPresetKey(String key)
	{
		return PROPKEY_TEMPLATE_DEFAULT.equals(key) || isCmPersistCountersKey(key);
	}

	// -------------------------------------------------------------------------
	// Merge / Create Engine
	// -------------------------------------------------------------------------

	/**
	 * Merge {@code currentFile} (nullable for pure create-from-template) with {@code templateFile}.
	 */
	public static MergeResult mergeFiles(File currentFile, File templateFile, MergeOptions options)
	throws IOException
	{
		if (templateFile == null || !templateFile.isFile())
			throw new IOException("Template file does not exist: " + templateFile);

		MergeOptions opt = options != null ? options : new MergeOptions();
		if (opt.templateDisplayName == null)
			opt.templateDisplayName = templateFile.getName();

		ParsedConfFile tpl = parseFile(templateFile);
		ParsedConfFile cur = (currentFile != null && currentFile.isFile()) ? parseFile(currentFile) : null;

		// Auto-locate oldTierTemplateFile in templateFile's directory when switching tiers if not already supplied
		if (cur != null && opt.oldTierTemplateFile == null && templateFile.getParentFile() != null)
		{
			String curTier = cur.getActiveValue(PROPKEY_TEMPLATE_DEFAULT);
			String tplTier = tpl.getActiveValue(PROPKEY_TEMPLATE_DEFAULT);
			if (curTier != null && tplTier != null && !curTier.trim().equalsIgnoreCase(tplTier.trim()))
			{
				String dbms = detectDbmsPrefix(currentFile, cur);
				if (dbms == null)
					dbms = detectDbmsPrefix(templateFile, tpl);
				if (dbms != null)
				{
					File candidate = new File(templateFile.getParentFile(), dbms + ".GENERIC." + curTier.trim().toUpperCase(Locale.ROOT) + ".conf");
					if (candidate.isFile())
						opt.oldTierTemplateFile = candidate;
				}
			}
		}

		return mergeParsed(cur, tpl, opt);
	}

	public static MergeResult mergeStrings(String currentContent, String templateContent, MergeOptions options)
	{
		ParsedConfFile cur = currentContent != null ? parseString(currentContent) : null;
		ParsedConfFile tpl = parseString(templateContent);
		return mergeParsed(cur, tpl, options != null ? options : new MergeOptions());
	}

	static MergeResult mergeParsed(ParsedConfFile cur, ParsedConfFile tpl, MergeOptions opt)
	{
		MergeResult res = new MergeResult();
		res.charset       = (cur != null && cur.charset == StandardCharsets.ISO_8859_1 && tpl.charset == StandardCharsets.UTF_8)
				? StandardCharsets.UTF_8
				: tpl.charset;
		res.lineSeparator = cur != null ? cur.lineSeparator : tpl.lineSeparator;
		res.hasUtf8Bom    = cur != null ? cur.hasUtf8Bom    : tpl.hasUtf8Bom;

		// Pure template copy (create without current file)
		if (cur == null)
		{
			List<String> outLines = new ArrayList<>(tpl.physicalLines);
			if (opt.addUpdateHeaderNote)
				injectUpdatedHeaderNote(outLines, tpl.isCollectorWizardFormat, opt.templateDisplayName);
			res.mergedLines  = outLines;
			res.templateTier = trimOrNull(tpl.getActiveValue(PROPKEY_TEMPLATE_DEFAULT));
			res.upToDate     = false;
			return res;
		}

		res.currentTier  = trimOrNull(cur.getActiveValue(PROPKEY_TEMPLATE_DEFAULT));
		res.templateTier = trimOrNull(tpl.getActiveValue(PROPKEY_TEMPLATE_DEFAULT));
		res.tierSwitched = (res.currentTier != null && res.templateTier != null
				&& !res.currentTier.equalsIgnoreCase(res.templateTier));

		boolean applyTemplateTierPreset = opt.resetCmPersist || (res.tierSwitched && !opt.keepCmPersist);

		// Optional 3-way baseline for old tier so we can warn if customer had customized a CM's persistCounters
		ParsedConfFile oldTierBaseline = null;
		if (res.tierSwitched && !opt.keepCmPersist && opt.oldTierTemplateFile != null && opt.oldTierTemplateFile.isFile())
		{
			try { oldTierBaseline = parseFile(opt.oldTierTemplateFile); }
			catch (IOException ignore) {}
		}

		// Record newly added sections in template that did not exist in current
		for (Map.Entry<String, String> sec : tpl.sections.entrySet())
		{
			if (!cur.sections.containsKey(sec.getKey()))
				res.addedSections.add(sec.getValue());
		}

		// Track which active keys from current have been handled via in-place template slots
		Set<String> handledCurrentActiveKeys = new LinkedHashSet<>();

		// Build output entry-by-entry from template, tracking section insertion anchors
		List<List<String>> entryOutputs = new ArrayList<>(tpl.entries.size());
		Map<String, Integer> sectionEndIndex       = new LinkedHashMap<>();
		Map<String, Integer> cmSettingsInsertIndex = new LinkedHashMap<>();
		Map<String, Integer> cmAlarmsInsertIndex   = new LinkedHashMap<>();
		int fallbackMailEndIndex = -1;

		for (int idx = 0; idx < tpl.entries.size(); idx++)
		{
			ConfEntry te = tpl.entries.get(idx);
			List<String> rendered = new ArrayList<>(te.rawLines);

			// Track section anchors for routing dynamic keys later
			if (te.kind == EntryKind.DOC_COMMENT && !te.rawLines.isEmpty())
			{
				String raw = te.rawLines.get(0);
				Matcher endM = END_SECTION_PATTERN.matcher(raw);
				if (endM.matches() && te.sectionId != null)
				{
					sectionEndIndex.put(te.sectionId, idx);
					if (te.sectionId.startsWith("Cm"))
					{
						cmAlarmsInsertIndex.putIfAbsent(te.sectionId, idx);
					}
				}
				Matcher subM = CM_SUBSECTION_PATTERN.matcher(raw);
				if (subM.matches() && te.sectionId != null && "Alarms".equals(subM.group(1)))
				{
					cmSettingsInsertIndex.put(te.sectionId, idx);
				}
			}

			if (te.key != null && te.key.startsWith("mail."))
				fallbackMailEndIndex = idx;

			if (te.kind == EntryKind.ACTIVE_PROP)
			{
				String key = te.key;
				ConfEntry ceActive = cur.activeProps.get(key);

				if (ceActive != null)
				{
					handledCurrentActiveKeys.add(key);

					if (applyTemplateTierPreset && isTierPresetKey(key))
					{
						// Let template's tier preset win
						if (!valuesSemanticallyEqual(key, ceActive.parsedValue, te.parsedValue))
						{
							res.changes.add(new KeyChange(ChangeType.TIER_PRESET_APPLIED, key, ceActive.parsedValue, te.parsedValue,
									"template tier '" + res.templateTier + "' preset applied"));

							if (oldTierBaseline != null && isCmPersistCountersKey(key))
							{
								String oldDefault = oldTierBaseline.getActiveValue(key);
								if (oldDefault != null && !valuesSemanticallyEqual(key, ceActive.parsedValue, oldDefault))
								{
									res.warnings.add("Note: '" + key + "' was customized to '" + ceActive.parsedValue
											+ "' in current (" + res.currentTier + " default was '" + oldDefault
											+ "'), now set to '" + te.parsedValue + "' for " + res.templateTier
											+ " (use --keep-cm-persist to retain old CM persist flags).");
								}
							}
						}
					}
					else if (ceActive.isUseDefault || isPlaceholderValue(key, ceActive.parsedValue))
					{
						// Unedited placeholder/default in current -> keep template's line
					}
					else if (valuesSemanticallyEqual(key, ceActive.parsedValue, te.parsedValue))
					{
						// Same value -> keep template's line, but preserve any attached customer '#' comment
						rendered = prependUserCommentsIfMissing(tpl, idx, ceActive.attachedUserComments, rendered);
					}
					else
					{
						// Customer customized this active property!
						rendered = replaceValueInTemplateActiveLine(te.rawLines, ceActive.rawLines);
						rendered = prependUserCommentsIfMissing(tpl, idx, ceActive.attachedUserComments, rendered);
						res.changes.add(new KeyChange(ChangeType.KEPT_CUSTOM, key, ceActive.parsedValue, te.parsedValue, null));
					}
				}
				else
				{
					// Not active in current. Was it explicitly commented out in current?
					ConfEntry ceCommented = cur.commentedProps.get(key);
					if (ceCommented != null
							&& !ceCommented.isUseDefault
							&& !isPlaceholderValue(key, ceCommented.parsedValue)
							&& !(applyTemplateTierPreset && isTierPresetKey(key)))
					{
						rendered = commentOutTemplateLines(te.rawLines);
						res.changes.add(new KeyChange(ChangeType.COMMENTED_BY_USER, key,
								"#" + ceCommented.parsedValue, te.parsedValue, "commented out in current -> kept commented"));
					}
					else if (!cur.hasKeyAnywhere(key))
					{
						res.changes.add(new KeyChange(ChangeType.ADDED_ACTIVE_KEY, key, null, te.parsedValue, "new active key from template"));
					}
				}
			}
			else if (te.kind == EntryKind.COMMENTED_PROP)
			{
				String key = te.key;
				ConfEntry ceActive = cur.activeProps.get(key);

				if (ceActive != null)
				{
					handledCurrentActiveKeys.add(key);

					String defaultValue = useDefaultHintValue(te.parsedValue);
					if (!ceActive.isUseDefault && !isPlaceholderValue(key, ceActive.parsedValue)
							&& defaultValue != null && valuesSemanticallyEqual(key, ceActive.parsedValue, defaultValue))
					{
						// Same as the application default -> keep the template's commented line (it follows the default in later releases)
						res.changes.add(new KeyChange(ChangeType.DEFAULT_LEFT_COMMENTED, key, ceActive.parsedValue, te.parsedValue,
								"same as the default -> left commented out"));
					}
					else if (!ceActive.isUseDefault && !isPlaceholderValue(key, ceActive.parsedValue))
					{
						rendered = uncommentAndSetTemplateLine(te.rawLines.get(0), ceActive.rawLines);
						rendered = prependUserCommentsIfMissing(tpl, idx, ceActive.attachedUserComments, rendered);
						res.changes.add(new KeyChange(ChangeType.UNCOMMENTED_CUSTOM, key, ceActive.parsedValue, te.parsedValue,
								"uncommented from template"));
					}
				}
				else if (!cur.hasKeyAnywhere(key))
				{
					res.changes.add(new KeyChange(ChangeType.ADDED_COMMENTED_KEY, key, null, te.parsedValue, "new commented option in template"));
				}
			}

			entryOutputs.add(rendered);
		}

		// Route remaining active keys from current that do not exist anywhere in template
		Map<Integer, List<String>> insertionsBeforeEntry = new LinkedHashMap<>();
		Map<Integer, List<String>> insertionsAfterEntry  = new LinkedHashMap<>();
		List<String> appendedExtraSectionLines           = new ArrayList<>();

		for (Map.Entry<String, ConfEntry> entry : cur.activeProps.entrySet())
		{
			String key = entry.getKey();
			if (handledCurrentActiveKeys.contains(key))
				continue;

			ConfEntry ce = entry.getValue();
			if (ce.isUseDefault || isPlaceholderValue(key, ce.parsedValue))
				continue;

			if (applyTemplateTierPreset && isTierPresetKey(key))
				continue;

			List<String> linesToInsert = new ArrayList<>();
			linesToInsert.addAll(ce.attachedUserComments);
			linesToInsert.addAll(ce.rawLines);

			RouteTarget target = findRouteTarget(key, tpl, sectionEndIndex, cmSettingsInsertIndex, cmAlarmsInsertIndex, fallbackMailEndIndex);
			if (target.isDeprecatedCm)
			{
				String cmName = key.substring(0, key.indexOf('.'));
				String warn = "CounterModel '" + cmName + "' (key '" + key + "') does not exist in template"
						+ (opt.templateDisplayName != null ? " '" + opt.templateDisplayName + "'" : "") + ".";
				res.warnings.add(warn);
				linesToInsert.add(0, "## NOTE: CounterModel '" + cmName + "' was not found in the template (deprecated or other DBMS?)");
				res.changes.add(new KeyChange(ChangeType.UNMATCHED_DEPRECATED, key, ce.parsedValue, null, target.sectionLabel));
			}
			else
			{
				res.changes.add(new KeyChange(ChangeType.INSERTED_CUSTOM, key, ce.parsedValue, null, "routed to " + target.sectionLabel));
			}

			if (target.beforeEntryIdx >= 0)
			{
				insertionsBeforeEntry.computeIfAbsent(target.beforeEntryIdx, k -> new ArrayList<>()).addAll(linesToInsert);
			}
			else if (target.afterEntryIdx >= 0)
			{
				insertionsAfterEntry.computeIfAbsent(target.afterEntryIdx, k -> new ArrayList<>()).addAll(linesToInsert);
			}
			else
			{
				appendedExtraSectionLines.addAll(linesToInsert);
			}
		}

		// Flatten all rendered entries + routed insertions
		List<String> finalLines = new ArrayList<>(tpl.physicalLines.size() + 32);
		for (int idx = 0; idx < entryOutputs.size(); idx++)
		{
			List<String> before = insertionsBeforeEntry.get(idx);
			if (before != null)
				finalLines.addAll(before);

			finalLines.addAll(entryOutputs.get(idx));

			List<String> after = insertionsAfterEntry.get(idx);
			if (after != null)
				finalLines.addAll(after);
		}

		if (!appendedExtraSectionLines.isEmpty())
		{
			if (!finalLines.isEmpty() && !finalLines.get(finalLines.size() - 1).trim().isEmpty())
				finalLines.add("");
			finalLines.add("");
			finalLines.add("##================================================================================");
			finalLines.add("## BEGIN: Custom / Extra Properties");
			finalLines.add("##--------------------------------------------------------------------------------");
			finalLines.addAll(appendedExtraSectionLines);
			finalLines.add("##--------------------------------------------------------------------------------");
			finalLines.add("## END: Custom / Extra Properties");
			finalLines.add("##================================================================================");
		}

		// Determine if current is already meaningfully identical to finalLines (ignoring header timestamps)
		res.upToDate = isMeaningfullyEqual(cur.physicalLines, finalLines);

		if (opt.addUpdateHeaderNote)
		{
			injectUpdatedHeaderNote(finalLines, tpl.isCollectorWizardFormat, opt.templateDisplayName);
		}

		res.mergedLines = finalLines;
		return res;
	}

	// -------------------------------------------------------------------------
	// Routing dynamic keys into template sections
	// -------------------------------------------------------------------------

	private static class RouteTarget
	{
		int     beforeEntryIdx = -1;
		int     afterEntryIdx  = -1;
		String  sectionLabel   = "Custom / Extra Properties";
		boolean isDeprecatedCm = false;
	}

	private static RouteTarget findRouteTarget(
			String key,
			ParsedConfFile tpl,
			Map<String, Integer> sectionEndIndex,
			Map<String, Integer> cmSettingsInsertIndex,
			Map<String, Integer> cmAlarmsInsertIndex,
			int fallbackMailEndIndex)
	{
		RouteTarget rt = new RouteTarget();

		// 1. Collector / OS CounterModels: Cm<Name>.*
		if (key.startsWith("Cm") && key.indexOf('.') > 2)
		{
			String cmName = key.substring(0, key.indexOf('.'));
			if (sectionEndIndex.containsKey(cmName))
			{
				if (key.startsWith(cmName + ".alarm.") && cmAlarmsInsertIndex.containsKey(cmName))
				{
					rt.beforeEntryIdx = cmAlarmsInsertIndex.get(cmName);
					rt.sectionLabel   = cmName + " (Alarms)";
					return rt;
				}
				if (cmSettingsInsertIndex.containsKey(cmName))
				{
					rt.beforeEntryIdx = cmSettingsInsertIndex.get(cmName);
					rt.sectionLabel   = cmName + " (Settings)";
					return rt;
				}
				rt.beforeEntryIdx = sectionEndIndex.get(cmName);
				rt.sectionLabel   = cmName;
				return rt;
			}

			// In DBX_CENTRAL.conf, CmOs* belongs to 'Local OS Monitoring of DbxCentral host'
			Integer localOsEnd = findSectionEndContaining(sectionEndIndex, "Local OS Monitoring");
			if (localOsEnd != null && cmName.startsWith("CmOs"))
			{
				rt.beforeEntryIdx = localOsEnd;
				rt.sectionLabel   = "Local OS Monitoring of DbxCentral host";
				return rt;
			}

			// In a collector config (has Cm* sections), an unknown Cm* is deprecated or from another DBMS
			if (tpl.isCollectorWizardFormat)
			{
				rt.isDeprecatedCm = true;
				Integer otherEnd = findSectionEndContaining(sectionEndIndex, "Other stuff not covered");
				if (otherEnd != null)
				{
					rt.beforeEntryIdx = otherEnd;
					rt.sectionLabel   = "Other stuff (unmatched CounterModel '" + cmName + "')";
					return rt;
				}
			}
		}

		// 2. Connection settings
		if (key.startsWith("conn.ssh") || key.startsWith("conn.ssk"))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "OS Monitoring");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "OS Monitoring Connection"; return rt; }
		}
		else if (key.startsWith("conn."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "DBMS");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "DBMS Connection"; return rt; }
		}

		// 3. User Defined Counters
		if (key.startsWith("udc.") || key.startsWith("hostmon.udc."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "User Defined Counters");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "User Defined Counters"; return rt; }
		}

		// 4. PCS
		if (key.startsWith("PersistentCounterHandler.") || key.startsWith("PersistWriter")
				|| key.startsWith("CentralPcsWriterHandler.") || key.startsWith("CentralPersistWriter")
				|| key.startsWith("dbxtune.h2."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "PCS -");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "PCS"; return rt; }
		}

		// 5. Fallback Mail
		if (key.startsWith("mail."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "Fallback mail");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "Fallback mail Properties"; return rt; }
			if (fallbackMailEndIndex >= 0) { rt.afterEntryIdx = fallbackMailEndIndex; rt.sectionLabel = "Fallback mail"; return rt; }
		}

		// 6. Alarms
		if (key.startsWith("AlarmHandler.") || key.startsWith("AlarmWriter"))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "Alarm");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "Alarm Handler"; return rt; }
		}

		// 7. Daily Summary Report
		if (key.startsWith("DailySummaryReport.") || key.startsWith("CentralDailyReportSender.") || key.startsWith("ReportSender"))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "DSR");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "Daily Summary Report"; return rt; }
		}

		// 8. DBX_CENTRAL.conf sections: Cleanup, Mandatory Login, OAuth2, LLM, MCP
		if (key.startsWith("DataDirectoryCleaner.") || key.startsWith("CentralPcsJdbcCleaner.") || key.startsWith("CentralH2Defrag."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "Cleanup");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "Cleanup"; return rt; }
		}
		if (key.startsWith("DbxTuneCentral.login.") || key.startsWith("DbxTuneCentral.conf."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "Mandatory Login");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "Mandatory Login"; return rt; }
		}
		if (key.startsWith("DbxCentral.login.") || key.equals("DbxCentral.baseUrl"))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "OAuth2");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "OAuth2 / External Login Providers"; return rt; }
		}
		if (key.startsWith("DbxCentral.llm."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "LLM");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "LLM - SQL Optimization Advice"; return rt; }
		}
		if (key.startsWith("DbxTuneCentral.mcp."))
		{
			Integer end = findSectionEndContaining(sectionEndIndex, "MCP");
			if (end != null) { rt.beforeEntryIdx = end; rt.sectionLabel = "MCP - Model Context Protocol Server"; return rt; }
		}

		// 9. Collector 'Other stuff not covered in above sections'
		Integer otherEnd = findSectionEndContaining(sectionEndIndex, "Other stuff not covered");
		if (otherEnd != null)
		{
			rt.beforeEntryIdx = otherEnd;
			rt.sectionLabel   = "Other stuff not covered in above sections";
			return rt;
		}

		// 10. Existing 'Custom / Extra Properties' block if present, else append block at EOF
		Integer customEnd = findSectionEndContaining(sectionEndIndex, "Custom / Extra Properties");
		if (customEnd != null)
		{
			rt.beforeEntryIdx = customEnd;
			rt.sectionLabel   = "Custom / Extra Properties";
			return rt;
		}

		return rt;
	}

	private static Integer findSectionEndContaining(Map<String, Integer> sectionEndIndex, String needle)
	{
		String lowerNeedle = needle.toLowerCase(Locale.ROOT);
		for (Map.Entry<String, Integer> e : sectionEndIndex.entrySet())
		{
			if (e.getKey().toLowerCase(Locale.ROOT).contains(lowerNeedle))
				return e.getValue();
		}
		return null;
	}

	// -------------------------------------------------------------------------
	// Line-level editing helpers
	// -------------------------------------------------------------------------

	private static List<String> replaceValueInTemplateActiveLine(List<String> tplRawLines, List<String> curRawLines)
	{
		String tplFirst = tplRawLines.get(0);
		String prefix = extractKeyAndSeparatorPrefix(tplFirst);
		List<String> curValLines = extractRawValueLines(curRawLines);

		List<String> out = new ArrayList<>(curValLines.size());
		out.add(prefix + curValLines.get(0));
		for (int i = 1; i < curValLines.size(); i++)
			out.add(curValLines.get(i));
		return out;
	}

	private static List<String> uncommentAndSetTemplateLine(String commentedTplLine, List<String> curRawLines)
	{
		String uncommented = commentedTplLine.replaceFirst("^(\\s*)[#!]+\\s*", "$1");
		String prefix = extractKeyAndSeparatorPrefix(uncommented);
		List<String> curValLines = extractRawValueLines(curRawLines);

		List<String> out = new ArrayList<>(curValLines.size());
		out.add(prefix + curValLines.get(0));
		for (int i = 1; i < curValLines.size(); i++)
			out.add(curValLines.get(i));
		return out;
	}

	private static List<String> commentOutTemplateLines(List<String> tplRawLines)
	{
		List<String> out = new ArrayList<>(tplRawLines.size());
		for (String line : tplRawLines)
			out.add("#" + line);
		return out;
	}

	private static List<String> prependUserCommentsIfMissing(
			ParsedConfFile tpl,
			int tplEntryIdx,
			List<String> userComments,
			List<String> renderedPropLines)
	{
		if (userComments == null || userComments.isEmpty())
			return renderedPropLines;

		// Check if the immediately preceding lines in template already match userComments
		Set<String> precedingTrimmed = new LinkedHashSet<>();
		for (int p = tplEntryIdx - 1; p >= 0 && p >= tplEntryIdx - (userComments.size() + 2); p--)
		{
			ConfEntry prev = tpl.entries.get(p);
			if (prev.kind != EntryKind.DOC_COMMENT)
				break;
			for (String rl : prev.rawLines)
				precedingTrimmed.add(rl.trim());
		}

		List<String> out = new ArrayList<>(userComments.size() + renderedPropLines.size());
		for (String uc : userComments)
		{
			if (!precedingTrimmed.contains(uc.trim()))
				out.add(uc);
		}
		out.addAll(renderedPropLines);
		return out;
	}

	private static List<String> extractRawValueLines(List<String> rawPropLines)
	{
		List<String> out = new ArrayList<>(rawPropLines.size());
		String first = rawPropLines.get(0);
		int valStart = findValueStart(first);
		out.add(first.substring(valStart));
		for (int i = 1; i < rawPropLines.size(); i++)
			out.add(rawPropLines.get(i));
		return out;
	}

	private static String extractKeyAndSeparatorPrefix(String propLine)
	{
		int valStart = findValueStart(propLine);
		String prefix = propLine.substring(0, valStart);
		// If line was 'key =' (empty value with no trailing space), add a single space after '=' when key had ' ='
		if ((prefix.endsWith("=") || prefix.endsWith(":"))
				&& prefix.length() >= 2
				&& Character.isWhitespace(prefix.charAt(prefix.length() - 2)))
		{
			prefix = prefix + " ";
		}
		return prefix;
	}

	static int findSeparatorIndex(String line)
	{
		int i = 0;
		int len = line.length();
		while (i < len && Character.isWhitespace(line.charAt(i))) i++;
		while (i < len)
		{
			char c = line.charAt(i);
			if (c == '\\' && i + 1 < len) { i += 2; continue; }
			if (c == '=' || c == ':' || Character.isWhitespace(c)) return i;
			i++;
		}
		return -1;
	}

	static int findValueStart(String line)
	{
		int i = 0;
		int len = line.length();
		while (i < len && Character.isWhitespace(line.charAt(i))) i++;
		while (i < len)
		{
			char c = line.charAt(i);
			if (c == '\\' && i + 1 < len) { i += 2; continue; }
			if (c == '=' || c == ':' || Character.isWhitespace(c)) break;
			i++;
		}
		while (i < len && Character.isWhitespace(line.charAt(i))) i++;
		if (i < len && (line.charAt(i) == '=' || line.charAt(i) == ':'))
		{
			i++;
			while (i < len && Character.isWhitespace(line.charAt(i))) i++;
		}
		return i;
	}

	private static boolean isMeaningfullyEqual(List<String> linesA, List<String> linesB)
	{
		List<String> normA = normalizeForUpToDateComparison(linesA);
		List<String> normB = normalizeForUpToDateComparison(linesB);
		return normA.equals(normB);
	}

	private static List<String> normalizeForUpToDateComparison(List<String> lines)
	{
		List<String> out = new ArrayList<>(lines.size());
		for (String line : lines)
		{
			if (IGNORED_META_LINE.matcher(line).matches())
				continue;
			out.add(line);
		}
		// Trim trailing blank lines so minor EOF newline differences don't cause false churn
		while (!out.isEmpty() && out.get(out.size() - 1).trim().isEmpty())
			out.remove(out.size() - 1);
		return out;
	}

	private static void injectUpdatedHeaderNote(List<String> lines, boolean isCollectorFormat, String templateDisplayName)
	{
		String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
		String tplPart = (templateDisplayName != null && !templateDisplayName.isEmpty())
				? " (from template: " + templateDisplayName + ")"
				: "";
		String noteLine = (isCollectorFormat ? "# " : "## ") + UPDATED_BY_PREFIX + " " + ts + tplPart;

		// Remove any existing Updated by dbxConfUpdate line in header (first 25 lines)
		int limit = Math.min(lines.size(), 25);
		for (int i = 0; i < limit; i++)
		{
			if (lines.get(i).contains(UPDATED_BY_PREFIX))
			{
				lines.set(i, noteLine);
				return;
			}
		}

		// Collector format: insert right after '# Last save time: ...'
		for (int i = 0; i < limit; i++)
		{
			if (lines.get(i).trim().startsWith("# Last save time:"))
			{
				lines.add(i + 1, noteLine);
				return;
			}
		}

		// DBX_CENTRAL.conf format: insert before closing '##===' of top banner
		if (!lines.isEmpty() && lines.get(0).trim().startsWith("##==="))
		{
			for (int i = 1; i < Math.min(lines.size(), 10); i++)
			{
				if (lines.get(i).trim().startsWith("##==="))
				{
					lines.add(i, noteLine);
					return;
				}
			}
		}

		lines.add(0, noteLine);
	}

	private static String trimOrNull(String s)
	{
		return s == null ? null : s.trim();
	}

	// -------------------------------------------------------------------------
	// Auto-discovery of directories & matching templates
	// -------------------------------------------------------------------------

	public static File resolveDefaultConfDir()
	{
		String[] envCandidates = {
				System.getProperty(DbxEnvironment.DBXTUNE_CONF_DIR),
				System.getenv(DbxEnvironment.DBXTUNE_CONF_DIR),
				System.getProperty(DbxEnvironment.DBXTUNE_CENTRAL_CONF_DIR),
				System.getenv(DbxEnvironment.DBXTUNE_CENTRAL_CONF_DIR)
		};
		for (String c : envCandidates)
		{
			if (c != null && !c.trim().isEmpty())
				return new File(c.trim()).getAbsoluteFile();
		}
		String centralBase = System.getenv(DbxEnvironment.DBXTUNE_CENTRAL_BASE);
		if (centralBase != null && !centralBase.trim().isEmpty())
			return new File(centralBase.trim(), "conf").getAbsoluteFile();

		return new File(System.getProperty("user.home") + File.separator + ".dbxtune" + File.separator + "dbxc" + File.separator + "conf").getAbsoluteFile();
	}

	public static File resolveDefaultTemplateDir()
	{
		String[] homeCandidates = {
				System.getProperty(DbxEnvironment.DBXTUNE_HOME),
				System.getenv(DbxEnvironment.DBXTUNE_HOME),
				"."
		};
		for (String h : homeCandidates)
		{
			if (h == null || h.trim().isEmpty())
				continue;
			File dir = new File(h.trim(), "resources" + File.separator + "dbxcentral" + File.separator + "scripts" + File.separator + "conf");
			if (dir.isDirectory())
				return dir.getAbsoluteFile();
		}
		File fallback = new File(System.getProperty("user.home") + File.separator + "dbxtune" + File.separator + "0"
				+ File.separator + "resources" + File.separator + "dbxcentral" + File.separator + "scripts" + File.separator + "conf");
		return fallback.getAbsoluteFile();
	}

	/**
	 * Resolve a user-supplied {@code --template} argument:
	 * <ul>
	 *   <li>Direct path to an existing file (e.g. {@code resources/dbxcentral/scripts/conf/ase.GENERIC.LARGE.conf})</li>
	 *   <li>Template filename in {@code templateDir} (e.g. {@code ase.GENERIC.SMALL.conf} or {@code DBX_CENTRAL.conf})</li>
	 *   <li>Tier shorthand {@code SMALL|MEDIUM|LARGE|ALL} when {@code currentFile} identifies the DBMS (e.g. {@code -t SMALL})</li>
	 * </ul>
	 */
	public static File resolveTemplateArg(String templateArg, File currentFile, File templateDir)
	throws IOException
	{
		if (templateArg == null || templateArg.trim().isEmpty())
			return autoDetectTemplate(currentFile, templateDir);

		String arg = templateArg.trim();
		File direct = new File(arg);
		if (direct.isFile())
			return direct.getAbsoluteFile();

		if (templateDir != null && templateDir.isDirectory())
		{
			File inTplDir = new File(templateDir, arg);
			if (inTplDir.isFile())
				return inTplDir.getAbsoluteFile();

			if (!arg.endsWith(".conf"))
			{
				File withConf = new File(templateDir, arg + ".conf");
				if (withConf.isFile())
					return withConf.getAbsoluteFile();
			}

			// Tier shorthand: SMALL | MEDIUM | LARGE | ALL
			String upper = arg.toUpperCase(Locale.ROOT);
			if (KNOWN_TIERS.contains(upper) && currentFile != null && currentFile.isFile())
			{
				ParsedConfFile cur = parseFile(currentFile);
				String dbms = detectDbmsPrefix(currentFile, cur);
				if (dbms != null)
				{
					File tierFile = new File(templateDir, dbms + ".GENERIC." + upper + ".conf");
					if (tierFile.isFile())
						return tierFile.getAbsoluteFile();
				}
			}
		}

		throw new IOException("Could not find template '" + templateArg + "'"
				+ (templateDir != null ? " (checked directly and in '" + templateDir + "')" : "") + ".");
	}

	/**
	 * Automatically match an existing customer {@code .conf} file to its shipped template in {@code templateDir}.
	 * Returns {@code null} if the file cannot be matched to a known DbxTune / DbxCentral template.
	 */
	public static File autoDetectTemplate(File currentFile, File templateDir) throws IOException
	{
		if (currentFile == null || !currentFile.isFile() || templateDir == null || !templateDir.isDirectory())
			return null;

		String name = currentFile.getName();
		if (name.equalsIgnoreCase("DBX_CENTRAL.conf"))
		{
			File f = new File(templateDir, "DBX_CENTRAL.conf");
			return f.isFile() ? f.getAbsoluteFile() : null;
		}

		ParsedConfFile cur = parseFile(currentFile);

		// Check if content is a renamed DBX_CENTRAL.conf
		if (cur.hasKeyAnywhere("CentralPcsWriterHandler.WriterClass")
				|| cur.hasKeyAnywhere("CentralPersistWriterJdbc.url")
				|| cur.hasKeyAnywhere("DbxTuneCentral.web.http.port"))
		{
			File f = new File(templateDir, "DBX_CENTRAL.conf");
			return f.isFile() ? f.getAbsoluteFile() : null;
		}

		String dbms = detectDbmsPrefix(currentFile, cur);
		if (dbms == null)
			return null;

		String tier = trimOrNull(cur.getActiveValue(PROPKEY_TEMPLATE_DEFAULT));
		if (tier != null)
		{
			String upperTier = tier.toUpperCase(Locale.ROOT);
			if (KNOWN_TIERS.contains(upperTier))
			{
				// If file is literally '<dbms>.GENERIC.conf' and tier is LARGE, prefer '<dbms>.GENERIC.conf'
				if (name.equalsIgnoreCase(dbms + ".GENERIC.conf") && "LARGE".equals(upperTier))
				{
					File generic = new File(templateDir, dbms + ".GENERIC.conf");
					if (generic.isFile())
						return generic.getAbsoluteFile();
				}
				File tierFile = new File(templateDir, dbms + ".GENERIC." + upperTier + ".conf");
				if (tierFile.isFile())
					return tierFile.getAbsoluteFile();
			}
		}

		File genericFallback = new File(templateDir, dbms + ".GENERIC.conf");
		return genericFallback.isFile() ? genericFallback.getAbsoluteFile() : null;
	}

	static String detectDbmsPrefix(File file, ParsedConfFile parsed)
	{
		if (file != null)
		{
			String name = file.getName().toLowerCase(Locale.ROOT);
			int dot = name.indexOf('.');
			if (dot > 0)
			{
				String prefix = name.substring(0, dot);
				if (prefix.endsWith("tune") && prefix.length() > 4)
					prefix = prefix.substring(0, prefix.length() - 4);
				if (KNOWN_DBMS.contains(prefix))
					return prefix;
			}
		}

		if (parsed != null)
		{
			// Fingerprint via DailySummaryReport.report.classname (present active or commented in all 7 collector templates)
			ConfEntry dsrClass = parsed.activeProps.get("DailySummaryReport.report.classname");
			if (dsrClass == null)
				dsrClass = parsed.commentedProps.get("DailySummaryReport.report.classname");
			if (dsrClass != null && dsrClass.parsedValue != null)
			{
				String v = dsrClass.parsedValue.toLowerCase(Locale.ROOT);
				if (v.contains("dailysummaryreportasetune"))       return "ase";
				if (v.contains("dailysummaryreportdb2tune"))       return "db2";
				if (v.contains("dailysummaryreportmysqltune"))     return "mysql";
				if (v.contains("dailysummaryreportoracletune"))    return "oracle";
				if (v.contains("dailysummaryreportpostgrestune"))  return "postgres";
				if (v.contains("dailysummaryreportrstune"))        return "rs";
				if (v.contains("dailysummaryreportsqlservertune")) return "sqlserver";
			}

			// Fallback via vendor-distinctive CM sections
			if (parsed.sections.containsKey("CmEngines")     || parsed.sections.containsKey("CmSpidWait"))       return "ase";
			if (parsed.sections.containsKey("CmPgActivity")  || parsed.sections.containsKey("CmPgDatabase"))     return "postgres";
			if (parsed.sections.containsKey("CmSchedulers")  || parsed.sections.containsKey("CmWaitStats"))      return "sqlserver";
			if (parsed.sections.containsKey("CmSysStat")     || parsed.sections.containsKey("CmSessionWait"))    return "oracle";
			if (parsed.sections.containsKey("CmGlobalStatus")|| parsed.sections.containsKey("CmInnodbBpStats")) return "mysql";
			if (parsed.sections.containsKey("CmMonGetInstance"))                                                 return "db2";
			if (parsed.sections.containsKey("CmAdminWho"))                                                       return "rs";
		}

		return null;
	}

	// -------------------------------------------------------------------------
	// File writing & backup helpers
	// -------------------------------------------------------------------------

	public static File writeResult(MergeResult result, File targetFile, boolean createBackupIfOverwriting)
	throws IOException
	{
		File absTarget = targetFile.getAbsoluteFile();
		File parent = absTarget.getParentFile();
		if (parent != null && !parent.exists())
			parent.mkdirs();

		if (createBackupIfOverwriting && absTarget.isFile())
		{
			String ts = new SimpleDateFormat("yyyy-MM-dd_HHmmss").format(new Date());
			File backupDir = new File(parent, "backup");
			if (!backupDir.exists())
				backupDir.mkdirs();
			File destDir = backupDir.isDirectory() ? backupDir : parent;
			File bak = new File(destDir, absTarget.getName() + "." + ts + ".bak");
			Files.copy(absTarget.toPath(), bak.toPath(), StandardCopyOption.REPLACE_EXISTING);
			result.backupFile = bak;
		}

		byte[] encoded = result.getMergedContent().getBytes(result.charset);
		Files.write(absTarget.toPath(), encoded);
		result.outputFile = absTarget;
		return absTarget;
	}

	// -------------------------------------------------------------------------
	// Reporting / CLI formatting
	// -------------------------------------------------------------------------

	public static void printSingleSummary(PrintStream out, File currentFile, File templateFile, File targetFile, MergeResult res, boolean showDetails, boolean dryRun)
	{
		out.println("================================================================================");
		if (currentFile == null)
			out.println(" Mode     : CREATE NEW (from template)");
		else if (targetFile != null && !targetFile.getAbsoluteFile().equals(currentFile.getAbsoluteFile()))
			out.println(" Mode     : CREATE NEW (seeded with settings from current config)");
		else
			out.println(" Mode     : UPGRADE" + (dryRun ? " (DRY RUN)" : ""));

		if (currentFile != null)
			out.println(" Current  : " + currentFile.getAbsolutePath());
		out.println(" Template : " + templateFile.getAbsolutePath());
		if (targetFile != null)
			out.println(" Output   : " + targetFile.getAbsolutePath());
		if (res.currentTier != null || res.templateTier != null)
		{
			out.println(" Tier     : " + (res.currentTier != null ? res.currentTier : "-")
					+ " -> " + (res.templateTier != null ? res.templateTier : "-")
					+ (res.tierSwitched ? " (TIER SWITCHED)" : ""));
		}
		out.println("--------------------------------------------------------------------------------");

		int kept        = res.countChanges(ChangeType.KEPT_CUSTOM);
		int uncommented = res.countChanges(ChangeType.UNCOMMENTED_CUSTOM);
		int commented   = res.countChanges(ChangeType.COMMENTED_BY_USER);
		int inserted    = res.countChanges(ChangeType.INSERTED_CUSTOM);
		int deprecated  = res.countChanges(ChangeType.UNMATCHED_DEPRECATED);
		int tierPresets = res.countChanges(ChangeType.TIER_PRESET_APPLIED);
		int addedActive = res.countChanges(ChangeType.ADDED_ACTIVE_KEY);
		int addedComm   = res.countChanges(ChangeType.ADDED_COMMENTED_KEY);
		int defaults    = res.countChanges(ChangeType.DEFAULT_LEFT_COMMENTED);

		if (currentFile != null)
		{
			out.println(String.format(" Customer settings preserved : %d  (modified=%d, uncommented=%d, commented-out=%d, custom-keys=%d)",
					kept + uncommented + commented + inserted, kept, uncommented, commented, inserted));
			out.println(String.format(" New from release template   : %d sections/CMs, %d active keys, %d commented options",
					res.addedSections.size(), addedActive, addedComm));
			if (tierPresets > 0)
				out.println(String.format(" Template tier presets       : %d key(s) set to '%s' preset", tierPresets, res.templateTier));
			if (deprecated > 0)
				out.println(String.format(" Unmatched / deprecated keys : %d key(s) (preserved with NOTE)", deprecated));
			if (defaults > 0)
				out.println(String.format(" Same as the default         : %d key(s) left commented out (they follow the application default)", defaults));
		}

		if (!res.addedSections.isEmpty())
		{
			out.println("");
			out.println(" New Sections / CounterModels from template (" + res.addedSections.size() + "):");
			for (String sec : res.addedSections)
				out.println("   + " + sec);
		}

		if (showDetails && !res.changes.isEmpty())
		{
			printChangeGroup(out, "Preserved customer values", res.getChanges(ChangeType.KEPT_CUSTOM, ChangeType.UNCOMMENTED_CUSTOM));
			printChangeGroup(out, "Kept commented out (disabled in current)", res.getChanges(ChangeType.COMMENTED_BY_USER));
			printChangeGroup(out, "Same as the default (left commented out)", res.getChanges(ChangeType.DEFAULT_LEFT_COMMENTED));
			printChangeGroup(out, "Inserted custom/dynamic keys", res.getChanges(ChangeType.INSERTED_CUSTOM));
			printChangeGroup(out, "Template tier preset changes", res.getChanges(ChangeType.TIER_PRESET_APPLIED));
			printChangeGroup(out, "New active keys from template", res.getChanges(ChangeType.ADDED_ACTIVE_KEY));
			printChangeGroup(out, "Unmatched / deprecated keys", res.getChanges(ChangeType.UNMATCHED_DEPRECATED));
		}

		if (!res.warnings.isEmpty())
		{
			out.println("");
			out.println(" Warnings / Notes:");
			for (String w : res.warnings)
				out.println("   ! " + w);
		}

		out.println("--------------------------------------------------------------------------------");
		if (currentFile != null && targetFile != null && targetFile.getAbsoluteFile().equals(currentFile.getAbsoluteFile()) && res.upToDate && res.outputFile == null)
		{
			out.println(" Status   : UP_TO_DATE (no changes needed)");
		}
		else if (res.outputFile != null)
		{
			if (res.backupFile != null)
				out.println(" Backup   : " + res.backupFile.getAbsolutePath());
			out.println(" Status   : WRITTEN -> " + res.outputFile.getAbsolutePath());
		}
		else
		{
			out.println(" Status   : " + (res.upToDate ? "UP_TO_DATE" : "CHANGES_READY") + " (dry run - nothing written)");
		}
		out.println("================================================================================");
	}

	private static void printChangeGroup(PrintStream out, String title, List<KeyChange> list)
	{
		if (list.isEmpty())
			return;
		out.println("");
		out.println(" " + title + " (" + list.size() + "):");
		for (KeyChange kc : list)
		{
			String curDisp = maskIfSecret(kc.key, kc.currentValue);
			String tplDisp = maskIfSecret(kc.key, kc.templateValue);
			if (kc.type == ChangeType.INSERTED_CUSTOM || kc.type == ChangeType.UNMATCHED_DEPRECATED)
				out.println(String.format("   * %-48s = %s   [%s]", kc.key, curDisp, kc.detail));
			else if (kc.type == ChangeType.ADDED_ACTIVE_KEY)
				out.println(String.format("   + %-48s = %s", kc.key, tplDisp));
			else if (kc.type == ChangeType.TIER_PRESET_APPLIED)
				out.println(String.format("   ~ %-48s : %s -> %s", kc.key, curDisp, tplDisp));
			else
				out.println(String.format("   * %-48s = %s   (template: %s)", kc.key, curDisp, tplDisp));
		}
	}

	private static String maskIfSecret(String key, String val)
	{
		if (val == null)
			return "-";
		if (Configuration.isEncryptedValue(val.trim()))
			return "encrypted:********";
		String lowerKey = key != null ? key.toLowerCase(Locale.ROOT) : "";
		if (lowerKey.endsWith("password") || lowerKey.endsWith("passwd") || lowerKey.endsWith("pwd")
				|| lowerKey.endsWith("secret") || lowerKey.endsWith("apikey") || lowerKey.endsWith("apitoken")
				|| lowerKey.endsWith("token"))
		{
			return val.isEmpty() ? "" : "********";
		}
		return val;
	}

	// -------------------------------------------------------------------------
	// Command-Line Interface (main / runCli)
	// -------------------------------------------------------------------------

	public static Options buildCommandLineOptions()
	{
		Options options = new Options();
		options.addOption(Option.builder("h").longOpt("help"            ).hasArg(false).build());
		options.addOption(Option.builder("c").longOpt("current"         ).hasArg(true ).build());
		options.addOption(Option.builder("t").longOpt("template"        ).hasArg(true ).build());
		options.addOption(Option.builder("o").longOpt("output"          ).hasArg(true ).build());
		options.addOption(Option.builder("u").longOpt("upgrade"         ).hasArg(false).build());
		options.addOption(Option.builder()   .longOpt("check-all"       ).hasArg(false).build());
		options.addOption(Option.builder()   .longOpt("upgrade-all"     ).hasArg(false).build());
		options.addOption(Option.builder("C").longOpt("confdir"         ).hasArg(true ).build());
		options.addOption(Option.builder("T").longOpt("templatedir"     ).hasArg(true ).build());
		options.addOption(Option.builder("n").longOpt("dry-run"         ).hasArg(false).build());
		options.addOption(Option.builder("d").longOpt("diff"            ).hasArg(false).build());
		options.addOption(Option.builder()   .longOpt("keep-cm-persist" ).hasArg(false).build());
		options.addOption(Option.builder()   .longOpt("reset-cm-persist").hasArg(false).build());
		options.addOption(Option.builder()   .longOpt("no-backup"       ).hasArg(false).build());
		options.addOption(Option.builder("f").longOpt("force"           ).hasArg(false).build());
		return options;
	}

	public static void printHelp(PrintStream ps, String errorMsg)
	{
		PrintWriter pw = new PrintWriter(ps, true);
		if (errorMsg != null && !errorMsg.isEmpty())
		{
			pw.println("");
			pw.println("ERROR: " + errorMsg);
		}
		pw.println("");
		pw.println("Usage:");
		pw.println("  dbxConfUpdate --upgrade [-c] <current.conf> [-t <template.conf>] [-d] [--no-backup]");
		pw.println("  dbxConfUpdate -c <current.conf> -t <template.conf> -o <new.conf> [--keep-cm-persist]");
		pw.println("  dbxConfUpdate -t <template.conf> -o <new.conf>");
		pw.println("  dbxConfUpdate --check-all   [-C <confDir>] [-T <templateDir>] [-d]");
		pw.println("  dbxConfUpdate --upgrade-all [-C <confDir>] [-T <templateDir>] [--no-backup]");
		pw.println("");
		pw.println("Upgrade an existing DbxTune / DbxCentral config file in ~/.dbxtune/dbxc/conf/ or create a new");
		pw.println("config file from a shipped release template while preserving customer customizations.");
		pw.println("");
		pw.println("Options:");
		pw.println("  -h, --help                Show this help message.");
		pw.println("  -c, --current <file>      Existing customer config file (e.g. ~/.dbxtune/dbxc/conf/ase.GENERIC.conf).");
		pw.println("                            Can also be passed as a positional argument.");
		pw.println("  -t, --template <file|lvl> Template file path, filename in templateDir (e.g. ase.GENERIC.SMALL.conf),");
		pw.println("                            or tier level SMALL|MEDIUM|LARGE|ALL. Auto-detected when omitted.");
		pw.println("  -o, --output <file>       Write merged/created config to a NEW file (refuses to overwrite unless -f).");
		pw.println("  -u, --upgrade             Upgrade the --current file in-place (creates a timestamped .bak backup).");
		pw.println("      --check-all           Dry-run check of all *.conf files in --confdir against --templatedir.");
		pw.println("      --upgrade-all         Upgrade all outdated *.conf files in --confdir (creates .bak backups).");
		pw.println("  -C, --confdir <dir>       Customer config directory (default: ${DBXTUNE_CONF_DIR} or ~/.dbxtune/dbxc/conf).");
		pw.println("  -T, --templatedir <dir>   Shipped template directory (default: ${DBXTUNE_HOME}/resources/dbxcentral/scripts/conf).");
		pw.println("  -n, --dry-run             Preview what would change without writing any files.");
		pw.println("  -d, --diff                Show detailed per-property change breakdown.");
		pw.println("      --keep-cm-persist     When switching template tiers (e.g. LARGE -> SMALL), keep current's");
		pw.println("                            Cm*.persistCounters values instead of applying the new tier's preset.");
		pw.println("      --reset-cm-persist    Reset Cm*.persistCounters to the template's preset even on the same tier.");
		pw.println("      --no-backup           Skip creating a timestamped backup file when upgrading in-place.");
		pw.println("  -f, --force               Allow --output to overwrite an existing file, or rewrite even if UP_TO_DATE.");
		pw.println("");
		pw.println("Examples:");
		pw.println("  # Preview upgrade of ase.GENERIC.conf (dry run with property diff):");
		pw.println("  dbxConfUpdate.sh -c ~/.dbxtune/dbxc/conf/ase.GENERIC.conf -d");
		pw.println("");
		pw.println("  # Upgrade ase.GENERIC.conf and DBX_CENTRAL.conf in-place:");
		pw.println("  dbxConfUpdate.sh --upgrade ~/.dbxtune/dbxc/conf/ase.GENERIC.conf");
		pw.println("  dbxConfUpdate.sh --upgrade ~/.dbxtune/dbxc/conf/DBX_CENTRAL.conf");
		pw.println("");
		pw.println("  # Create a new SMALL config file seeded with mail/PCS/alarm settings from ase.GENERIC.conf:");
		pw.println("  dbxConfUpdate.sh -c ~/.dbxtune/dbxc/conf/ase.GENERIC.conf -t ase.GENERIC.SMALL.conf -o ~/.dbxtune/dbxc/conf/ase.DEV_SMALL.conf");
		pw.println("");
		pw.println("  # Check or upgrade all config files in ~/.dbxtune/dbxc/conf/ after installing a new release:");
		pw.println("  dbxConfUpdate.sh --check-all");
		pw.println("  dbxConfUpdate.sh --upgrade-all");
		pw.println("");
		pw.flush();
	}

	/**
	 * Execute CLI logic and return process exit code (0 = success, 1 = error).
	 */
	public static int runCli(String[] args, PrintStream out, PrintStream err)
	{
		if (args == null || args.length == 0)
		{
			printHelp(out, null);
			return 0;
		}

		Options options = buildCommandLineOptions();
		CommandLine cmd;
		try
		{
			cmd = new DefaultParser().parse(options, args);
		}
		catch (ParseException ex)
		{
			printHelp(err, ex.getMessage());
			return 1;
		}

		if (cmd.hasOption('h'))
		{
			printHelp(out, null);
			return 0;
		}

		File confDir     = cmd.hasOption('C') ? new File(cmd.getOptionValue('C')).getAbsoluteFile() : resolveDefaultConfDir();
		File templateDir = cmd.hasOption('T') ? new File(cmd.getOptionValue('T')).getAbsoluteFile() : resolveDefaultTemplateDir();

		boolean checkAll   = cmd.hasOption("check-all");
		boolean upgradeAll = cmd.hasOption("upgrade-all");
		boolean dryRun     = cmd.hasOption('n') || checkAll;
		boolean showDiff   = cmd.hasOption('d');
		boolean keepBak    = !cmd.hasOption("no-backup");
		boolean force      = cmd.hasOption('f');

		MergeOptions mergeOpt = new MergeOptions();
		mergeOpt.keepCmPersist  = cmd.hasOption("keep-cm-persist");
		mergeOpt.resetCmPersist = cmd.hasOption("reset-cm-persist");

		// Batch mode: --check-all / --upgrade-all
		if (checkAll || upgradeAll)
		{
			if (!cmd.getArgList().isEmpty())
			{
				printHelp(err, "Unexpected positional arguments with --check-all / --upgrade-all: " + cmd.getArgList());
				return 1;
			}
			return runBatchMode(confDir, templateDir, upgradeAll && !cmd.hasOption('n'), showDiff, keepBak, force, mergeOpt, out, err);
		}

		// Single-file mode
		List<String> posArgs = cmd.getArgList();
		if (posArgs.size() > 1 || (posArgs.size() == 1 && cmd.hasOption('c')))
		{
			printHelp(err, "Too many file arguments: " + posArgs);
			return 1;
		}

		String currentArg  = cmd.hasOption('c') ? cmd.getOptionValue('c') : (posArgs.size() == 1 ? posArgs.get(0) : null);
		String templateArg = cmd.getOptionValue('t');
		String outputArg   = cmd.getOptionValue('o');
		boolean upgradeInPlace = cmd.hasOption('u');

		if (currentArg == null && templateArg == null)
		{
			printHelp(err, "Specify --current <file>, --template <file>, --check-all, or --upgrade-all.");
			return 1;
		}
		if (upgradeInPlace && outputArg != null)
		{
			printHelp(err, "Cannot combine --upgrade (in-place) and --output <newFile>.");
			return 1;
		}
		if (upgradeInPlace && currentArg == null)
		{
			printHelp(err, "--upgrade requires a target config file (via -c <file> or positional argument, or use --upgrade-all).");
			return 1;
		}

		File currentFile = null;
		if (currentArg != null)
		{
			currentFile = resolveCurrentFileArg(currentArg, confDir);
			if (!currentFile.isFile())
			{
				err.println("ERROR: Current config file does not exist: " + currentFile.getAbsolutePath());
				return 1;
			}
		}

		File templateFile;
		try
		{
			templateFile = resolveTemplateArg(templateArg, currentFile, templateDir);
		}
		catch (IOException ex)
		{
			err.println("ERROR: " + ex.getMessage());
			return 1;
		}
		if (templateFile == null || !templateFile.isFile())
		{
			err.println("ERROR: Could not auto-detect matching template for '"
					+ (currentFile != null ? currentFile.getName() : "") + "' in '" + templateDir + "'. Specify -t <template>.");
			return 1;
		}

		File targetFile = null;
		boolean willWrite = false;
		if (outputArg != null)
		{
			targetFile = resolveOutputFileArg(outputArg, confDir);
			if (targetFile.exists() && !force)
			{
				err.println("ERROR: Output file already exists: " + targetFile.getAbsolutePath()
						+ " (use --force to overwrite, or --upgrade to update an existing file in-place).");
				return 1;
			}
			willWrite = !dryRun;
		}
		else if (upgradeInPlace)
		{
			targetFile = currentFile;
			willWrite  = !dryRun;
		}
		else
		{
			// Neither -u nor -o specified -> safe preview (dry run)
			targetFile = currentFile;
			willWrite  = false;
			dryRun     = true;
		}

		try
		{
			MergeResult res = mergeFiles(currentFile, templateFile, mergeOpt);

			if (willWrite && targetFile != null)
			{
				boolean inPlaceSameFile = (currentFile != null && targetFile.getAbsoluteFile().equals(currentFile.getAbsoluteFile()));
				if (!inPlaceSameFile || !res.upToDate || force)
				{
					writeResult(res, targetFile, keepBak && targetFile.isFile());
				}
			}

			printSingleSummary(out, currentFile, templateFile, targetFile, res, showDiff || dryRun, !willWrite);

			if (!willWrite && !cmd.hasOption('n') && outputArg == null && !upgradeInPlace && currentFile != null)
			{
				out.println("Tip: Add '--upgrade' to update '" + currentFile.getName() + "' in-place, or '-o <newFile>' to create a new file.");
			}
			return 0;
		}
		catch (IOException ex)
		{
			err.println("ERROR: " + ex.getMessage());
			return 1;
		}
	}

	private static int runBatchMode(
			File confDir,
			File templateDir,
			boolean executeUpgrade,
			boolean showDiff,
			boolean keepBak,
			boolean force,
			MergeOptions baseOpt,
			PrintStream out,
			PrintStream err)
	{
		if (!confDir.isDirectory())
		{
			err.println("ERROR: Config directory does not exist: " + confDir.getAbsolutePath());
			return 1;
		}
		if (!templateDir.isDirectory())
		{
			err.println("ERROR: Template directory does not exist: " + templateDir.getAbsolutePath());
			return 1;
		}

		File[] files = confDir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".conf"));
		if (files == null || files.length == 0)
		{
			out.println("No *.conf files found in: " + confDir.getAbsolutePath());
			return 0;
		}
		Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

		out.println("================================================================================================================");
		out.println(" DbxConfUpdate Batch " + (executeUpgrade ? "UPGRADE" : "CHECK (dry run)"));
		out.println(" Conf Dir     : " + confDir.getAbsolutePath());
		out.println(" Template Dir : " + templateDir.getAbsolutePath());
		out.println("----------------------------------------------------------------------------------------------------------------");
		out.println(String.format(" %-32s %-28s %-14s %s", "Config File", "Matched Template", "Status", "Details"));
		out.println("----------------------------------------------------------------------------------------------------------------");

		int upToDateCount = 0;
		int needsUpdateCount = 0;
		int upgradedCount = 0;
		int skippedCount = 0;
		int errorCount = 0;

		for (File f : files)
		{
			try
			{
				File tpl = autoDetectTemplate(f, templateDir);
				if (tpl == null)
				{
					skippedCount++;
					out.println(String.format(" %-32s %-28s %-14s %s",
							f.getName(), "-", "SKIPPED", "no matching shipped template (use -c/-t manually)"));
					continue;
				}

				MergeOptions opt = new MergeOptions();
				opt.keepCmPersist       = baseOpt.keepCmPersist;
				opt.resetCmPersist      = baseOpt.resetCmPersist;
				opt.addUpdateHeaderNote = baseOpt.addUpdateHeaderNote;
				opt.templateDisplayName = tpl.getName();

				MergeResult res = mergeFiles(f, tpl, opt);
				int customKept = res.countChanges(ChangeType.KEPT_CUSTOM, ChangeType.UNCOMMENTED_CUSTOM,
						ChangeType.COMMENTED_BY_USER, ChangeType.INSERTED_CUSTOM);
				int newAct = res.countChanges(ChangeType.ADDED_ACTIVE_KEY);
				int newCom = res.countChanges(ChangeType.ADDED_COMMENTED_KEY);
				String detail = String.format("custom=%d, +sections=%d, +keys=%d (+commented=%d)%s",
						customKept, res.addedSections.size(), newAct, newCom,
						res.warnings.isEmpty() ? "" : ", warnings=" + res.warnings.size());

				if (res.upToDate && !force)
				{
					upToDateCount++;
					out.println(String.format(" %-32s %-28s %-14s %s",
							f.getName(), tpl.getName(), "UP_TO_DATE", "custom=" + customKept));
				}
				else if (executeUpgrade)
				{
					writeResult(res, f, keepBak);
					upgradedCount++;
					out.println(String.format(" %-32s %-28s %-14s %s",
							f.getName(), tpl.getName(), "UPGRADED", detail));
				}
				else
				{
					needsUpdateCount++;
					out.println(String.format(" %-32s %-28s %-14s %s",
							f.getName(), tpl.getName(), "NEEDS_UPDATE", detail));
				}

				if (showDiff && (!res.upToDate || force))
				{
					printSingleSummary(out, f, tpl, f, res, true, !executeUpgrade);
				}
			}
			catch (Exception ex)
			{
				errorCount++;
				out.println(String.format(" %-32s %-28s %-14s %s",
						f.getName(), "-", "ERROR", ex.getMessage()));
			}
		}

		out.println("----------------------------------------------------------------------------------------------------------------");
		if (executeUpgrade)
		{
			out.println(String.format(" Total: %d | Upgraded: %d | Already up-to-date: %d | Skipped: %d | Errors: %d",
					files.length, upgradedCount, upToDateCount, skippedCount, errorCount));
		}
		else
		{
			out.println(String.format(" Total: %d | Needs update: %d | Up-to-date: %d | Skipped: %d | Errors: %d",
					files.length, needsUpdateCount, upToDateCount, skippedCount, errorCount));
			if (needsUpdateCount > 0)
				out.println(" Run with '--upgrade-all' to upgrade all outdated config files (timestamped backups are created automatically).");
		}
		out.println("================================================================================================================");

		return errorCount > 0 ? 1 : 0;
	}

	private static File resolveCurrentFileArg(String arg, File confDir)
	{
		File f = new File(arg);
		if (f.isFile() || f.isAbsolute() || arg.contains("/") || arg.contains("\\"))
			return f.getAbsoluteFile();
		if (confDir != null)
		{
			File inConf = new File(confDir, arg);
			if (inConf.isFile())
				return inConf.getAbsoluteFile();
		}
		return f.getAbsoluteFile();
	}

	private static File resolveOutputFileArg(String arg, File confDir)
	{
		File f = new File(arg);
		if (f.isAbsolute() || arg.contains("/") || arg.contains("\\"))
			return f.getAbsoluteFile();
		// If bare filename is passed and CWD is not writable/intended, only resolve to CWD (standard CLI expectation)
		return f.getAbsoluteFile();
	}

	public static void main(String[] args)
	{
		int rc = runCli(args, System.out, System.err);
		System.exit(rc);
	}
}

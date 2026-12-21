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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.pcs.report.content;

import java.lang.invoke.MethodHandles;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.TimeUtils;

/**
 * Exclude rules for the Top SQL sections of the Daily Summary Report: named rules in the configuration
 * that pick statements by their SQL text, and either <b>sum</b> them into one row per rule, or <b>discard</b> them.
 * <pre>
 *   &lt;prefix&gt;&lt;name&gt;.sqlRegex = ^\s*COPY\b         (required: a rule without it is ignored)
 *   &lt;prefix&gt;&lt;name&gt;.mode     = sum | discard        (default: sum)
 * </pre>
 * The rules are tried in name order, the first one that matches wins (a statement is never in two rules).
 * The regex is case insensitive and is searched for in the text (use ^ to match from the start).
 * <p>
 * The report entry reads the statements of the period, calls {@link #classify} for each of them,
 * uses {@link Rule#getIds()} in its SQL, and writes {@link #toHtml()} so the reader knows what was taken away.
 */
public class TopSqlExcludeRules
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public enum Mode { SUM, DISCARD }

	/** One named rule, and what it matched in the report period */
	public static class Rule
	{
		private String  _name;
		private String  _regex;
		private Mode    _mode;
		private Pattern _pattern;   // null when the rule is skipped (see _error)
		private String  _error;     // why the rule is skipped

		private Set<String> _ids = new LinkedHashSet<>(); // the ids (Postgres: queryid) of the statements it matched
		private long   _calls;
		private double _time;
		private List<Object[]> _samples = new ArrayList<>(); // {Double time, String text}: the statements with the most time, at most MAX_SAMPLES

		public String      getName()    { return _name; }
		public String      getRegex()   { return _regex; }
		public Mode        getMode()    { return _mode; }
		public boolean     isSum()      { return Mode.SUM.equals(_mode); }
		public boolean     isValid()    { return _pattern != null; }
		public String      getError()   { return _error; }
		public Set<String> getIds()     { return _ids; }
		public long        getCalls()   { return _calls; }
		public double      getTime()    { return _time; }

		/** The SQL text of the statements with the most time (at most 3), on one line and shortened */
		public List<String> getSamples()
		{
			List<String> list = new ArrayList<>();
			for (Object[] s : _samples)
				list.add((String) s[1]);
			return list;
		}
	}

	private static final int MAX_SAMPLES    = 3;
	private static final int MAX_SAMPLE_LEN = 150;

	/** How the example regex is written in a properties file (a backslash is an escape there: it must be written twice) */
	public static final String REGEX_EXAMPLE_IN_PROPS = "^\\\\s*COPY\\\\b";

	private String     _propPrefix;
	private List<Rule> _rules = new ArrayList<>();
	private long       _callsAll; // all the statements in the period (also those not matched), for the "% of all" text
	private double     _timeAll;

	/**
	 * Read the rules from the configuration
	 * @param propPrefix for example <code>PostgresTopSql.exclude.</code>
	 */
	public static TopSqlExcludeRules parse(Configuration conf, String propPrefix)
	{
		TopSqlExcludeRules rules = new TopSqlExcludeRules();
		rules._propPrefix = propPrefix;

		// The rule names, sorted: the rules are tried in name order
		// (not getUniqueSubKeys(): in the combined configuration it does not see system properties, -Dkey=val, getKeys() does)
		java.util.TreeSet<String> names = new java.util.TreeSet<>();
		for (String key : conf.getKeys(propPrefix))
		{
			int end = key.indexOf('.', propPrefix.length());
			names.add(end < 0 ? key.substring(propPrefix.length()) : key.substring(propPrefix.length(), end));
		}

		for (String name : names)
		{
			Rule r = new Rule();
			r._name  = name;
			r._regex = conf.getProperty(propPrefix + name + ".sqlRegex", "").trim();

			String mode = conf.getProperty(propPrefix + name + ".mode", "sum").trim();
			if      ("sum"    .equalsIgnoreCase(mode)) r._mode = Mode.SUM;
			else if ("discard".equalsIgnoreCase(mode)) r._mode = Mode.DISCARD;
			else
			{
				r._mode = Mode.SUM;
				_logger.warn("Top SQL exclude rule '" + name + "': unknown mode '" + mode + "' in property '" + propPrefix + name + ".mode' (use: sum or discard). Using 'sum'.");
			}

			if (StringUtil.isNullOrBlank(r._regex))
			{
				r._error = "no <code>" + propPrefix + name + ".sqlRegex</code>";
				_logger.warn("Top SQL exclude rule '" + name + "': property '" + propPrefix + name + ".sqlRegex' is missing. The rule is skipped.");
			}
			else
			{
				try
				{
					r._pattern = Pattern.compile(r._regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
				}
				catch (PatternSyntaxException ex)
				{
					r._error = "the regex does not compile: " + ex.getDescription() + " (near index " + ex.getIndex() + ")";
					_logger.warn("Top SQL exclude rule '" + name + "': the regex in '" + propPrefix + name + ".sqlRegex' does not compile. The rule is skipped. " + ex.getMessage());
				}
			}
			rules._rules.add(r);
		}
		return rules;
	}

	/** No rules are configured: the report is as without this */
	public boolean isEmpty() { return _rules.isEmpty(); }

	/** The rules, in the order they are tried */
	public List<Rule> getRules() { return _rules; }

	/** The rule with this name, or null */
	public Rule getRule(String name)
	{
		for (Rule r : _rules)
		{
			if (r._name.equals(name))
				return r;
		}
		return null;
	}

	/** The rule (sum or discard) that the statement is in, or null */
	public Rule getRuleFor(String id)
	{
		for (Rule r : _rules)
		{
			if (r._ids.contains(id))
				return r;
		}
		return null;
	}

	/** The sum rules, in order (the summed rows are numbered by their place here) */
	public List<Rule> getSumRules()
	{
		List<Rule> list = new ArrayList<>();
		for (Rule r : _rules)
		{
			if (r.isValid() && r.isSum() && ! r._ids.isEmpty())
				list.add(r);
		}
		return list;
	}

	/** All the ids that are discarded */
	public Set<String> getDiscardIds()
	{
		Set<String> set = new LinkedHashSet<>();
		for (Rule r : _rules)
		{
			if (r.isValid() && ! r.isSum())
				set.addAll(r._ids);
		}
		return set;
	}

	/** Did any rule match any statement? (no: the SQL does not need to change) */
	public boolean hasMatches()
	{
		for (Rule r : _rules)
		{
			if ( ! r._ids.isEmpty() )
				return true;
		}
		return false;
	}

	/**
	 * Check one statement of the period against the rules (the first rule that matches gets it), and count it in the totals.
	 * @return the rule it is in, or null
	 */
	public Rule classify(String id, String sqlText, long calls, double time)
	{
		_callsAll += calls;
		_timeAll  += time;

		if (sqlText == null)
			return null;

		for (Rule r : _rules)
		{
			if (r.isValid() && r._pattern.matcher(sqlText).find())
			{
				r._ids.add(id);
				r._calls += calls;
				r._time  += time;

				// Keep the statements with the most time as examples (on one line, shortened)
				String text = sqlText.replaceAll("\\s+", " ").trim();
				if (text.length() > MAX_SAMPLE_LEN)
					text = text.substring(0, MAX_SAMPLE_LEN) + " ...";
				r._samples.add(new Object[] {time, text});
				r._samples.sort((a, b) -> Double.compare((Double) b[0], (Double) a[0]));
				if (r._samples.size() > MAX_SAMPLES)
					r._samples.remove(MAX_SAMPLES);
				return r;
			}
		}
		return null;
	}

	/** One rule as text: "backup (sum): 412 statements, 1,240 calls, 0:02:10 = 38.0% of all the statements' time" */
	private String ruleText(Rule r, boolean html)
	{
		NumberFormat nf = NumberFormat.getInstance();
		String name = html ? "<b>" + StringEscapeUtils.escapeHtml4(r._name) + "</b>" : r._name;
		String mode = r.isSum() ? "sum" : "discard";

		if ( ! r.isValid() )
			return name + ": " + (html ? "<span style='color:red;'>skipped, " + r._error + "</span>" : "skipped, " + r._error.replaceAll("<[^>]*>", ""));

		String timePct = _timeAll  <= 0 ? "0" : String.format("%.1f", 100.0 * r._time  / _timeAll);
		String regex   = html ? " <code>" + StringEscapeUtils.escapeHtml4(r._regex) + "</code>" : "";
		String what    = r._ids.isEmpty() ? "no statements"
				: nf.format(r._ids.size()) + " statement" + (r._ids.size() == 1 ? "" : "s") + ", " + nf.format(r._calls) + " calls, time " + TimeUtils.msToTimeStrDHMS((long) r._time) + " = " + timePct + "% of all the statements' time";

		if ( ! html )
			return name + " (" + mode + ", " + what + ")";

		String where = r._ids.isEmpty() ? ""
				: r.isSum() ? " &mdash; summed into one row: <i>(excluded)</i> / <i>" + StringEscapeUtils.escapeHtml4(r._name) + "</i>"
				            : " &mdash; not in the tables";

		// Nothing matched and no backslash in the regex: was it written "^\s*COPY\b" in a properties file? There the backslash is an escape, "\s" is read as "s"
		String hint = "";
		if (r._ids.isEmpty() && ! r._regex.contains("\\"))
			hint = " <span style='color:#c2410c;'>(if you used a backslash, like <code>\\s</code> or <code>\\b</code>: in a properties file it must be written twice, for example <code>"
					+ _propPrefix + StringEscapeUtils.escapeHtml4(r._name) + ".sqlRegex = " + REGEX_EXAMPLE_IN_PROPS + "</code>, else <code>\\s</code> is read as <code>s</code>)</span>";

		// Examples: the statements with the most time
		StringBuilder samples = new StringBuilder();
		for (String sample : r.getSamples())
			samples.append("<br>\n &emsp; &emsp; &emsp; e.g. <code>").append(StringEscapeUtils.escapeHtml4(sample)).append("</code>");

		return name + " (" + mode + ")" + regex + ": " + what + where + hint + samples;
	}

	/** The notice for the full report: every rule, what it matched and where it went */
	public String toHtml()
	{
		if (isEmpty())
			return "";

		StringBuilder sb = new StringBuilder();
		sb.append("<b>Exclude rules</b>: statements picked by their SQL text are summed into one row, or left out of the tables below "
				+ "(properties <code>").append(_propPrefix).append("&lt;name&gt;.sqlRegex</code> and <code>")
		  .append(_propPrefix).append("&lt;name&gt;.mode = sum|discard</code>; remove a rule's properties to see its statements one by one again):<br>\n");
		for (Rule r : _rules)
			sb.append(" &emsp; &bull; ").append(ruleText(r, true)).append("<br>\n");
		sb.append("<br>\n");
		return sb.toString();
	}

	/** One line for the mail */
	public String toShortHtml()
	{
		if (isEmpty())
			return "";

		List<String> parts = new ArrayList<>();
		for (Rule r : _rules)
			parts.add(StringEscapeUtils.escapeHtml4(ruleText(r, false)));
		return "<i>Exclude rules: " + String.join("; ", parts) + ". See the full report for details.</i><br>\n";
	}
}

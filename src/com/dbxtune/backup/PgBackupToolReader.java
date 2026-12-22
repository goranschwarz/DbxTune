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
package com.dbxtune.backup;

import java.lang.invoke.MethodHandles;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.backup.BackupCatalog.AccessStatus;
import com.dbxtune.backup.BackupCatalog.BackupRun;
import com.dbxtune.hostmon.HostMonitorConnection;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Backup history of an on-prem Postgres, read from the backup tool's own catalog:
 * <ul>
 *   <li><b>pgBackRest</b>: <code>pgbackrest --stanza=X --output=json info</code></li>
 *   <li><b>Barman</b>: <code>ssh barman@host 'barman -f json list-backups SRV; barman -f json check SRV'</code></li>
 *   <li><b>barman-cloud</b>: <code>barman-cloud-backup-list --format json URL SRV</code></li>
 *   <li><b>WAL-G</b>: <code>wal-g backup-list --json --detail</code></li>
 * </ul>
 * The tool and its options are found in <code>archive_command</code> (the command that already sends the WAL to the same repository),
 * or given with {@value #PROPKEY_command}. The command runs on the DB host through the Host Monitor connection (SSH),
 * as the <code>postgres</code> OS user (<code>sudo -n -u postgres</code>), like the tool itself runs.
 */
public class PgBackupToolReader
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final ObjectMapper MAPPER = new ObjectMapper();

	public enum Tool
	{
		PGBACKREST, BARMAN, BARMAN_CLOUD, WALG,
		/** A site's own script ({@value #PROPKEY_userCommand}), see {@link PgBackupToolReader#parseUserDefined} for the JSON it prints */
		USER_DEFINED
	}

	@PropDoc(tools = { "postgres" }, desc = "Postgres on-prem: your own script that prints the backup history as JSON, for backups that are not made with pgBackRest, Barman, barman-cloud or WAL-G. Exit code 0 = the JSON is valid (also when a backup has failed), not 0 = the check itself failed and the output says why. Samples and the JSON format: resources/dbxcentral/scripts/pg_backup. Runs on the DB host through the Host Monitor connection, as written (no sudo is added). Used before 'PgBackupToolReader.command' and 'archive_command'.")
	public static final String  PROPKEY_userCommand    = "PgBackupToolReader.user.command";
	public static final String  DEFAULT_userCommand    = "";

	@PropDoc(tools = { "postgres" }, desc = "Postgres on-prem: the command that lists the backups as JSON (pgbackrest ... info, barman -f json list-backups, barman-cloud-backup-list --format json, wal-g backup-list --json --detail). Blank = found from 'archive_command'. Runs on the DB host through the Host Monitor connection, as written (no sudo is added).")
	public static final String  PROPKEY_command        = "PgBackupToolReader.command";
	public static final String  DEFAULT_command        = "";

	@PropDoc(tools = { "postgres" }, desc = "Postgres on-prem: the OS user the backup tool runs as (the command found from 'archive_command' is run with 'sudo -n -u <user>'). Blank = no sudo. Not used when the Host Monitor already logs in as this user.")
	public static final String  PROPKEY_sudoUser       = "PgBackupToolReader.sudo.user";
	public static final String  DEFAULT_sudoUser       = "postgres";

	@PropDoc(tools = { "postgres" }, unit = "seconds", desc = "Postgres on-prem: the longest a backup tool's list command may run (pgBackRest/WAL-G on object storage and Barman over ssh can be slow).")
	public static final String  PROPKEY_timeoutSec     = "PgBackupToolReader.timeout.seconds";
	public static final int     DEFAULT_timeoutSec     = 60;

	@PropDoc(tools = { "postgres" }, desc = "Postgres on-prem: read the backup history from the backup tool (pgBackRest, Barman, barman-cloud, WAL-G) found in 'archive_command'.")
	public static final String  PROPKEY_enabled        = "PgBackupToolReader.enabled";
	public static final boolean DEFAULT_enabled        = true;

	static final String RC_MARKER    = "#DBXTUNE-RC=";
	static final String SPLIT_MARKER = "#DBXTUNE-SPLIT#";

	/** What {@link #detect} found: a tool + the command to run, or the reason there is none */
	public static class Detected
	{
		public Tool   tool;
		public String command      = "";  // without sudo/timeout
		public String instance     = "";  // stanza / Barman server / WAL-G storage
		public String detectedFrom = "";  // "archive_command", "property ..."
		public String reason       = "";  // set when tool == null
		public String lastArchivedWal = ""; // pg_stat_archiver.last_archived_wal, read BEFORE the command is run: that file must be in the archive
		public int    walSegmentMb = 0;     // the server's wal_segment_size, 0 = not known
		public String otherTools   = "";  // more than one tool in archive_command: the ones not read

		public boolean isFound() { return tool != null; }

		@Override public String toString() { return "Detected[tool=" + tool + ", instance=" + instance + ", command=" + command + ", reason=" + reason + "]"; }
	}

	//--------------------------------------------------------------------------------------------
	// Detect
	//--------------------------------------------------------------------------------------------

	/**
	 * Find the backup tool.
	 * @param archiveMode     pg_settings 'archive_mode' (off/on/always), null = unknown
	 * @param archiveCommand  pg_settings 'archive_command'
	 * @param archiveLibrary  pg_settings 'archive_library' (PG 15+), null if not there
	 */
	public static Detected detect(String archiveMode, String archiveCommand, String archiveLibrary)
	{
		Detected d = new Detected();

		String userCommand = Configuration.getCombinedConfiguration().getProperty(PROPKEY_userCommand, DEFAULT_userCommand);
		if (StringUtil.hasValue(userCommand))
		{
			d.tool         = Tool.USER_DEFINED;
			d.command      = userCommand.trim();
			d.instance     = basename(userScript(d.command)); // the JSON may give a better 'name'
			d.detectedFrom = "property " + PROPKEY_userCommand;
			return d;
		}

		String override = Configuration.getCombinedConfiguration().getProperty(PROPKEY_command, DEFAULT_command);
		if (StringUtil.hasValue(override))
		{
			d.command      = override.trim();
			d.detectedFrom = "property " + PROPKEY_command;
			d.tool         = toolFromCommandText(d.command);
			if (d.tool == null)
				d.reason = "The command in property '" + PROPKEY_command + "' is not one of: pgbackrest, barman, barman-cloud-backup-list, wal-g. For your own script, use property '" + PROPKEY_userCommand + "'.";
			else
				d.instance = instanceFromCommandText(d.tool, d.command);
			return d;
		}

		d.detectedFrom = "archive_command";
		if ("off".equalsIgnoreCase(archiveMode))
		{
			d.reason = "WAL archiving is off (archive_mode = off), so no backup tool can be found from 'archive_command'. "
					+ "A backup tool that only streams WAL (for example Barman with streaming_archiver) can be given with property '" + PROPKEY_command + "'.";
			return d;
		}
		if (StringUtil.isNullOrBlank(archiveCommand) || "(disabled)".equals(archiveCommand))
		{
			d.reason = StringUtil.hasValue(archiveLibrary)
					? "WAL is archived with archive_library = '" + archiveLibrary + "', not with a backup tool's command. Set property '" + PROPKEY_command + "' to the tool's list command."
					: "archive_command is empty, so no backup tool can be found. Set property '" + PROPKEY_command + "' to the tool's list command.";
			return d;
		}

		List<Detected> found = new ArrayList<>();
		for (String segment : archiveCommand.split("&&|\\|\\||;"))
		{
			Detected one = detectSegment(tokenize(segment.trim()));
			if (one != null)
				found.add(one);
		}

		if (found.isEmpty())
		{
			d.reason = "No known backup tool (pgbackrest, barman-wal-archive, barman-cloud-wal-archive, wal-g, rsync to a Barman 'incoming' directory) in archive_command: " + archiveCommand
					+ ". If the backups are made with your own script: set property '" + PROPKEY_userCommand + "' to a script that prints the backup history.";
			return d;
		}

		Detected first = found.get(0);
		first.detectedFrom = "archive_command";
		for (int i = 1; i < found.size(); i++)
			first.otherTools += (first.otherTools.isEmpty() ? "" : ", ") + found.get(i).tool;
		return first;
	}

	/** One archive_command part, for example <code>envdir /etc/wal-g.d/env wal-g wal-push %p</code> */
	private static Detected detectSegment(List<String> tok)
	{
		for (int i = 0; i < tok.size(); i++)
		{
			String base = basename(tok.get(i));

			//---- pgBackRest: [VAR=x] pgbackrest [--opt=val] archive-push [--opt=val] %p
			if ("pgbackrest".equals(base) && tok.contains("archive-push"))
			{
				Detected d = new Detected();
				d.tool = Tool.PGBACKREST;
				List<String> cmd = new ArrayList<>(tok.subList(0, i + 1));
				for (int j = i + 1; j < tok.size(); j++)
				{
					String t = tok.get(j);
					if (t.startsWith("--stanza="))
						d.instance = t.substring("--stanza=".length());
					if (t.equals("--stanza") && j + 1 < tok.size())
					{
						d.instance = tok.get(j + 1);
						cmd.add("--stanza=" + d.instance);
						j++;
						continue;
					}
					if (t.startsWith("--"))
						cmd.add(t);
				}
				cmd.add("--output=json");
				cmd.add("info");
				d.command = join(cmd);
				return d;
			}

			//---- Barman: barman-wal-archive [opts] BARMAN_HOST SERVER_NAME %p
			if ("barman-wal-archive".equals(base))
			{
				String user = "barman", port = null, config = null;
				List<String> pos = new ArrayList<>();
				for (int j = i + 1; j < tok.size(); j++)
				{
					String t = tok.get(j);
					if      ((t.equals("-U") || t.equals("--user"))   && j + 1 < tok.size()) user   = tok.get(++j);
					else if (t.startsWith("--user="))                                       user   = t.substring(7);
					else if ( t.equals("--port")                       && j + 1 < tok.size()) port   = tok.get(++j);
					else if (t.startsWith("--port="))                                       port   = t.substring(7);
					else if ((t.equals("-c") || t.equals("--config")) && j + 1 < tok.size()) config = tok.get(++j);
					else if (t.startsWith("--config="))                                     config = t.substring(9);
					else if (t.startsWith("-"))                                             { /* compression, test, ... */ }
					else                                                                    pos.add(t);
				}
				if (pos.size() < 2)
					return null;
				Detected d = new Detected();
				d.tool     = Tool.BARMAN;
				d.instance = pos.get(1);
				d.command  = barmanCommand(user, pos.get(0), port, config, d.instance);
				return d;
			}

			//---- Barman with rsync: rsync -a %p barman@host:/var/lib/barman/SRV/incoming/%f
			if ("rsync".equals(base))
			{
				for (String t : tok)
				{
					Matcher m = RSYNC_BARMAN.matcher(t);
					if (m.find())
					{
						Detected d = new Detected();
						d.tool     = Tool.BARMAN;
						d.instance = m.group(3);
						d.command  = barmanCommand(m.group(1) != null ? m.group(1) : "barman", m.group(2), null, null, d.instance);
						return d;
					}
				}
			}

			//---- barman-cloud: barman-cloud-wal-archive [opts] DESTINATION_URL SERVER_NAME [WAL_PATH]
			if ("barman-cloud-wal-archive".equals(base))
			{
				List<String> keep = new ArrayList<>();
				List<String> pos  = new ArrayList<>();
				for (int j = i + 1; j < tok.size(); j++)
				{
					String t   = tok.get(j);
					String opt = t.contains("=") ? t.substring(0, t.indexOf('=')) : t;
					if (BARMAN_CLOUD_KEEP_OPTS.contains(opt))
					{
						keep.add(t);
						if (!t.contains("=") && j + 1 < tok.size())
							keep.add(tok.get(++j));
					}
					else if (BARMAN_CLOUD_DROP_OPTS_WITH_VALUE.contains(opt))
					{
						if (!t.contains("="))
							j++;
					}
					else if (t.startsWith("-"))           { /* compression, test, ... (no value) */ }
					else if (!t.contains("%p"))           pos.add(t);
				}
				if (pos.size() < 2)
					return null;
				List<String> cmd = new ArrayList<>(tok.subList(0, i));
				cmd.add(tok.get(i).replace("barman-cloud-wal-archive", "barman-cloud-backup-list"));
				cmd.add("--format");
				cmd.add("json");
				cmd.addAll(keep);
				cmd.add(pos.get(0));
				cmd.add(pos.get(1));
				Detected d = new Detected();
				d.tool     = Tool.BARMAN_CLOUD;
				d.instance = pos.get(1);
				d.command  = join(cmd);
				return d;
			}

			//---- WAL-G: [envdir DIR | VAR=x ...] wal-g [--config=..] wal-push %p
			if ("wal-g".equals(base))
			{
				int push = tok.indexOf("wal-push");
				if (push < 0)
					return null;
				List<String> cmd = new ArrayList<>(tok.subList(0, push));
				cmd.add("backup-list");
				cmd.add("--json");
				cmd.add("--detail");
				Detected d = new Detected();
				d.tool     = Tool.WALG;
				d.command  = join(cmd);
				d.instance = "wal-g";
				for (String t : tok)
				{
					if (t.matches("WALG_[A-Z0-9_]*PREFIX=.*"))  d.instance = t.substring(t.indexOf('=') + 1);
					else if (t.startsWith("--config="))         d.instance = t.substring(9);
				}
				if ("wal-g".equals(d.instance) && i >= 2 && "envdir".equals(basename(tok.get(i - 2))))
					d.instance = tok.get(i - 1);
				return d;
			}
		}
		return null;
	}

	private static final Pattern      RSYNC_BARMAN                      = Pattern.compile("^(?:([^@\\s]+)@)?([^:\\s]+):.*/([^/]+)/incoming/?(%f)?$");
	private static final List<String> BARMAN_CLOUD_KEEP_OPTS            = List.of("--cloud-provider", "--endpoint-url", "-P", "--aws-profile", "--profile", "--read-timeout", "--credential", "--azure-credential");
	private static final List<String> BARMAN_CLOUD_DROP_OPTS_WITH_VALUE = List.of("--kms-key-name", "-e", "--encryption", "--tags", "--history-tags", "--encryption-scope", "--sse-kms-key-id", "--max-archive-size", "--min-chunk-size", "--max-bandwidth");

	private static String barmanCommand(String user, String host, String port, String config, String server)
	{
		String barman = "barman" + (config != null ? " -c " + config : "");
		return "ssh -o BatchMode=yes -o ConnectTimeout=10" + (port != null ? " -p " + port : "") + " " + user + "@" + host
				+ " '" + barman + " -f json list-backups " + server + "; echo \"" + SPLIT_MARKER + "\"; " + barman + " -f json check " + server + "'";
	}

	private static Tool toolFromCommandText(String cmd)
	{
		if (cmd.contains("pgbackrest"))               return Tool.PGBACKREST;
		if (cmd.contains("barman-cloud-backup-list")) return Tool.BARMAN_CLOUD;
		if (cmd.contains("barman"))                   return Tool.BARMAN;
		if (cmd.contains("wal-g"))                    return Tool.WALG;
		return null;
	}

	private static String instanceFromCommandText(Tool tool, String cmd)
	{
		List<String> tok = tokenize(cmd.replace(";", " ; "));
		switch (tool)
		{
		case PGBACKREST:
			for (String t : tok)
				if (t.startsWith("--stanza="))
					return t.substring(9);
			return "";
		case BARMAN:
			// the remote part may be quoted: tokenize it again
			for (String t : new ArrayList<>(tok))
				if (t.contains("list-backups"))
					tok = tokenize(t.replace(";", " ; "));
			int idx = tok.indexOf("list-backups");
			return idx >= 0 && idx + 1 < tok.size() ? tok.get(idx + 1) : "";
		case BARMAN_CLOUD:
			return tok.isEmpty() ? "" : tok.get(tok.size() - 1);
		default:
			return "wal-g";
		}
	}

	//--------------------------------------------------------------------------------------------
	// Run
	//--------------------------------------------------------------------------------------------

	/**
	 * Run the tool's list command on the DB host and parse it. Never throws: problems are in {@link BackupCatalog#getAccessStatus()}.
	 */
	public static BackupCatalog read(HostMonitorConnection hostMonConn, Detected d)
	{
		BackupCatalog cat = new BackupCatalog(d.isFound() ? d.tool.name() : null, "", d.instance);
		cat.setDetectedFrom(d.detectedFrom);

		if ( ! d.isFound() )
		{
			cat.setAccess(AccessStatus.NOT_SUPPORTED, 0, d.reason, "", "");
			return cat;
		}
		if (hostMonConn == null || ! hostMonConn.isConnected())
		{
			cat.setToolCommand(d.command);
			cat.setAccess(AccessStatus.NOT_SUPPORTED, 0, "No Host Monitor connection (SSH) to the DB host, so the " + d.tool + " command can't be run. Give the collector an OS login for the DB host (Host Monitor).", "", "");
			return cat;
		}

		Configuration conf = Configuration.getCombinedConfiguration();
		String sudoUser = conf.getProperty(PROPKEY_sudoUser, DEFAULT_sudoUser);
		int    timeout  = conf.getIntProperty(PROPKEY_timeoutSec, DEFAULT_timeoutSec);

		boolean useSudo = "archive_command".equals(d.detectedFrom) && StringUtil.hasValue(sudoUser) && ! sudoUser.equals(hostMonConn.getUsername());
		if (useSudo)
		{
			// Also when the value comes from a config file: it becomes a part of the OS command
			try { new CmSettingsHelper.OsUserInputValidator().isValid(null, sudoUser); }
			catch (CmSettingsHelper.ValidationException ex)
			{
				cat.setAccess(AccessStatus.ERROR, 0, "Property '" + PROPKEY_sudoUser + "': " + ex.getMessage(), "", "");
				return cat;
			}
		}
		String  runCmd  = (useSudo ? "sudo -n -u " + sudoUser + " " : "") + d.command;
		cat.setToolCommand(runCmd);

		// 'cd /': sudo keeps the login's current directory (its home), which the tool's user often can not enter (envdir fails on it)
		String osCmd = "cd / && timeout " + timeout + " " + runCmd + " 2>&1; echo \"" + RC_MARKER + "$?\"";
		String out;
		try
		{
			out = hostMonConn.execCommandOutputAsStr(osCmd);
		}
		catch (Exception ex)
		{
			cat.setAccess(AccessStatus.ERROR, 0, "Executing '" + runCmd + "' on the DB host failed: " + ex.getMessage(), "", "");
			return cat;
		}

		parseOutput(cat, d.tool, out, useSudo ? sudoUser : null, hostMonConn.getUsername(), timeout);

		checkWalArchive(cat, d.lastArchivedWal, d.walSegmentMb);

		if (StringUtil.hasValue(d.otherTools))
			addInfo(cat, "archive_command also sends WAL to " + d.otherTools + " (only " + d.tool + " is read here)");

		if ( ! cat.isOk() )
			_logger.warn("The backup history from " + d.tool + " could not be read (" + cat.getAccessStatus() + "): " + cat.getMessage() + " Command: " + runCmd);
		return cat;
	}

	/** Parse the output of the command built by {@link #read}: tool output (stdout + stderr) and the exit code marker */
	static void parseOutput(BackupCatalog cat, Tool tool, String out, String sudoUser, String hostMonUser, int timeout)
	{
		if (out == null)
			out = "";
		int rc = -1; // no marker: the login ended before the command did (for example an OS user without a login shell)
		int rcPos = out.lastIndexOf(RC_MARKER);
		if (rcPos >= 0)
		{
			rc  = StringUtil.parseInt(out.substring(rcPos + RC_MARKER.length()).trim(), 0);
			out = out.substring(0, rcPos);
		}

		// The script's contract: not 0 = the check itself failed (whatever it printed)
		if (tool == Tool.USER_DEFINED && rc != 0)
		{
			setAccessFromText(cat, tool, out.trim(), rc, sudoUser, hostMonUser, timeout);
			return;
		}

		int    split = tool == Tool.BARMAN ? out.indexOf(SPLIT_MARKER) : -1;
		String json  = extractJson(split >= 0 ? out.substring(0, split) : out);
		if (json == null)
		{
			setAccessFromText(cat, tool, out.trim(), rc, sudoUser, hostMonUser, timeout);
			return;
		}

		try
		{
			switch (tool)
			{
			case PGBACKREST:   parsePgBackRest (cat, json); break;
			case BARMAN:       parseBarman     (cat, json, split >= 0 ? extractJson(out.substring(split + SPLIT_MARKER.length())) : null); break;
			case BARMAN_CLOUD: parseBarmanCloud(cat, json); break;
			case WALG:         parseWalG       (cat, json); break;
			case USER_DEFINED: parseUserDefined(cat, json); break;
			}
		}
		catch (Exception ex)
		{
			cat.setAccess(AccessStatus.ERROR, 0, "Could not parse the " + tool + " output: " + ex.getMessage() + ". Output: " + cut(out.trim(), 500), "", "");
		}
	}

	/** No JSON in the output: say why, with the fix */
	static void setAccessFromText(BackupCatalog cat, Tool tool, String text, int rc, String sudoUser, String hostMonUser, int timeout)
	{
		String bin      = tool == Tool.PGBACKREST ? "pgbackrest" : tool == Tool.WALG ? "wal-g" : tool == Tool.BARMAN_CLOUD ? "barman-cloud-backup-list" : "ssh";
		String runAs    = sudoUser == null ? DEFAULT_sudoUser : sudoUser;
		String sudoRule = hostMonUser + " ALL=(" + runAs + ") NOPASSWD: /usr/bin/" + bin;
		String msg      = cut(text, 1000);
		String toRead   = "read the " + tool + " repository as '" + runAs + "'";
		if (tool == Tool.USER_DEFINED)
		{
			bin      = userScript(cat.getToolCommand());
			sudoRule = hostMonUser + " ALL=(" + runAs + ") NOPASSWD: " + bin;
			toRead   = "run '" + bin + "' (or read what it reads)";
			if (rc == 0)
				msg = "The script ended with exit code 0, but printed no JSON" + (StringUtil.hasValue(msg) ? ": " + msg : "");
		}

		if (rc == 124)
			cat.setAccess(AccessStatus.ERROR, rc, tool + " did not answer within " + timeout + " seconds (property " + PROPKEY_timeoutSec + "). " + msg, "", "");
		else if (text.contains("a password is required") || text.contains("is not allowed to execute") || text.contains("not in the sudoers") || text.contains("may not run sudo"))
			cat.setAccess(AccessStatus.NO_ACCESS, rc, msg, "sudo -u " + runAs + " " + bin, sudoRule);
		else if (text.contains("Permission denied") || text.contains("permission denied"))
			cat.setAccess(AccessStatus.NO_ACCESS, rc, msg, toRead, sudoRule);
		else if (rc == 127 || text.contains("command not found") || text.contains("No such file"))
			cat.setAccess(AccessStatus.NOT_FOUND, rc, msg, "", "");
		else
			cat.setAccess(AccessStatus.ERROR, rc, StringUtil.isNullOrBlank(msg) ? (rc < 0 ? "No output, and the command did not end normally" : "No output, exit code " + rc) : msg, "", "");
	}

	/** The JSON document in the output (tools may print log lines before it, for example WAL-G 'INFO: ...' on stderr) */
	static String extractJson(String out)
	{
		if (out == null)
			return null;
		int start = -1;
		int pos   = 0;
		for (String line : out.split("\n", -1))
		{
			String t = line.trim();
			if (t.startsWith("[") || t.startsWith("{"))
			{
				start = pos + line.indexOf(t.charAt(0));
				break;
			}
			pos += line.length() + 1;
		}
		if (start < 0)
			return null;
		int end = Math.max(out.lastIndexOf(']'), out.lastIndexOf('}'));
		return end > start ? out.substring(start, end + 1) : null;
	}

	//--------------------------------------------------------------------------------------------
	// Parse (one per tool)
	//--------------------------------------------------------------------------------------------

	/** <code>pgbackrest --output=json info</code>: an array of stanzas */
	static void parsePgBackRest(BackupCatalog cat, String json) throws Exception
	{
		JsonNode root   = MAPPER.readTree(json);
		JsonNode stanza = null;
		for (JsonNode s : root)
		{
			if (stanza == null || s.path("name").asText().equals(cat.getInstanceId()))
				stanza = s;
		}
		if (stanza == null)
		{
			cat.setAccess(AccessStatus.NOT_FOUND, 0, "pgBackRest has no stanza" + (StringUtil.hasValue(cat.getInstanceId()) ? " '" + cat.getInstanceId() + "'" : ""), "", "");
			return;
		}
		String name = stanza.path("name").asText();
		if (StringUtil.isNullOrBlank(cat.getInstanceId()))
			cat.setInstanceId(name);

		int    code = stanza.path("status").path("code").asInt(0);
		String smsg = stanza.path("status").path("message").asText("");
		// For code 99 the stanza message is just 'other': the repository status has the real text
		for (JsonNode repo : stanza.path("repo"))
		{
			int rcode = repo.path("status").path("code").asInt(0);
			if (rcode == 0)
				continue;
			String rmsg = repo.path("status").path("message").asText("");
			if (code == 99 || "other".equals(smsg))
				smsg = rmsg;
			else if (rcode != code)
				cat.getToolProblems().add("repo" + repo.path("key").asText("") + ": " + rmsg);
		}
		if (code == 1 || code == 3)
		{
			cat.setAccess(AccessStatus.NOT_FOUND, 0, "pgBackRest stanza '" + name + "': " + smsg + " (status code " + code + ")", "", "");
			return;
		}
		if (code == 99 && smsg.contains("Permission denied"))
		{
			cat.setAccess(AccessStatus.NO_ACCESS, 0, "pgBackRest stanza '" + name + "': " + smsg, "read the pgBackRest repository", "Run pgbackrest as the repository owner (property " + PROPKEY_sudoUser + ")");
			return;
		}
		if (code != 0 && code != 2) // 2 = no valid backups: the (empty) history says that
			cat.getToolProblems().add("stanza '" + name + "': " + smsg + " (status code " + code + ")");
		JsonNode arch = stanza.path("archive");
		if (arch.size() > 0)
		{
			JsonNode last = arch.get(arch.size() - 1);
			addInfo(cat, "WAL archive in the repository: " + last.path("min").asText("") + " - " + last.path("max").asText("") + " (" + last.path("id").asText("") + ")");
			cat.setPitrEnabled(true);
		}
		if (stanza.path("status").path("lock").path("backup").path("held").asBoolean(false))
			addInfo(cat, "a backup was running when this was read");

		for (JsonNode b : stanza.path("backup"))
		{
			BackupRun r = new BackupRun();
			r.setId           (b.path("label").asText());
			r.setBackupKind   (b.path("type").asText());   // full, diff, incr
			r.setStatus       ("SUCCESSFUL");              // only complete backups are in the catalog
			r.setStartTime    (epoch(b.path("timestamp").path("start")));
			r.setEndTime      (epoch(b.path("timestamp").path("stop")));
			r.setSizeBytes    (longOrNull(b.path("info").path("size")));
			r.setRepoSizeBytes(longOrNull(b.path("info").path("repository").path("delta")));
			r.setWalStart     (textOrNull(b.path("archive").path("start")));
			r.setWalStop      (textOrNull(b.path("archive").path("stop")));
			r.setPriorId      (textOrNull(b.path("prior")));
			r.setLocation     ("repo" + b.path("database").path("repo-key").asText(""));
			if (b.path("error").asBoolean(false))
			{
				r.setErrorCode   ("BACKUP_ERRORS");
				r.setErrorMessage("pgBackRest found errors while copying (for example page checksum errors): see 'pgbackrest info --set=" + r.getId() + "'");
			}
			cat.getRuns().add(r);
		}
		sortNewestFirst(cat);
	}

	/** <code>barman -f json list-backups SRV</code> (+ <code>barman -f json check SRV</code>) */
	static void parseBarman(BackupCatalog cat, String listJson, String checkJson) throws Exception
	{
		JsonNode root = MAPPER.readTree(listJson);
		JsonNode list = root.path(cat.getInstanceId());
		if (list.isMissingNode())
		{
			Iterator<Map.Entry<String, JsonNode>> it = root.fields();
			if (it.hasNext())
			{
				Map.Entry<String, JsonNode> e = it.next();
				cat.setInstanceId(e.getKey());
				list = e.getValue();
			}
		}
		for (JsonNode b : list)
		{
			BackupRun r = new BackupRun();
			String status = b.path("status").asText("");
			r.setId             (b.path("backup_id").asText());
			r.setBackupKind     (textOrNull(b.path("backup_type")));     // full, incremental, rsync, snapshot
			r.setStatus         ("DONE".equals(status) ? "SUCCESSFUL" : status);
			r.setStartTime      (epoch(b.path("begin_time_timestamp")));
			r.setEndTime        (epoch(b.path("end_time_timestamp")));
			r.setSizeBytes      (longOrNull(b.path("size_bytes")));
			r.setRetentionStatus(textOrNull(b.path("retention_status")));
			r.setDescription    (textOrNull(b.path("backup_name")));
			// 'list-backups' has no begin time, but the id is the start time in the Barman host's local time (as the 'end_time' text):
			// the difference between the two is the duration, whatever time zone the Barman host is in
			if (r.getStartTime() == null && r.getEndTime() != null)
			{
				Timestamp idTime  = barmanIdTime(r.getId());
				Timestamp endText = anyTime(b.path("end_time").asText(null)); // ctime text: taken as UTC, like the id
				if (idTime != null && endText != null && endText.getTime() >= idTime.getTime())
					r.setStartTime(new Timestamp(r.getEndTime().getTime() - (endText.getTime() - idTime.getTime())));
			}
			if (r.getEndTime() == null && r.getStartTime() == null)
				r.setEnqueuedTime(barmanIdTime(r.getId()));            // a FAILED backup has no times: the id is its start time (Barman host time, read as UTC)
			cat.getRuns().add(r);
		}

		if (checkJson != null)
		{
			JsonNode checks = MAPPER.readTree(checkJson).path(cat.getInstanceId());
			Iterator<Map.Entry<String, JsonNode>> it = checks.fields();
			while (it.hasNext())
			{
				Map.Entry<String, JsonNode> e = it.next();
				String status = e.getValue().path("status").asText("OK");
				String hint   = e.getValue().path("hint").asText("");
				if ( ! "OK".equalsIgnoreCase(status) )
					cat.getToolProblems().add("barman check " + e.getKey() + ": " + status + (StringUtil.hasValue(hint) ? " (" + hint + ")" : ""));
			}
		}
		sortNewestFirst(cat);
	}

	/** <code>barman-cloud-backup-list --format json URL SRV</code>: <code>{"backups_list":[...]}</code> */
	static void parseBarmanCloud(BackupCatalog cat, String json) throws Exception
	{
		JsonNode root = MAPPER.readTree(json);
		JsonNode list = root.has("backups_list") ? root.path("backups_list") : root;
		for (JsonNode b : list)
		{
			BackupRun r = new BackupRun();
			String status = b.path("status").asText("");
			r.setId          (b.path("backup_id").asText());
			r.setBackupKind  (textOrNull(b.path("backup_type")));
			r.setStatus      ("DONE".equals(status) ? "SUCCESSFUL" : status);
			r.setStartTime   (b.has("begin_time_timestamp") ? epoch(b.path("begin_time_timestamp")) : anyTime(b.path("begin_time").asText(null)));
			r.setEndTime     (b.has("end_time_timestamp")   ? epoch(b.path("end_time_timestamp"))   : anyTime(b.path("end_time").asText(null)));
			r.setSizeBytes   (longOrNull(b.path("size")));
			r.setWalStart    (textOrNull(b.path("begin_wal")));
			r.setWalStop     (textOrNull(b.path("end_wal")));
			r.setDescription (textOrNull(b.path("backup_name")));
			r.setErrorMessage(textOrNull(b.path("error")));
			if (r.getEndTime() == null && r.getStartTime() == null)
				r.setEnqueuedTime(barmanIdTime(r.getId()));
			cat.getRuns().add(r);
		}
		sortNewestFirst(cat);
	}

	/** <code>wal-g backup-list --json --detail</code>: an array of backups (complete ones only) */
	static void parseWalG(BackupCatalog cat, String json) throws Exception
	{
		for (JsonNode b : MAPPER.readTree(json))
		{
			BackupRun r = new BackupRun();
			String name = b.path("backup_name").asText();
			r.setId           (name);
			r.setStatus       ("SUCCESSFUL");
			r.setStartTime    (anyTime(b.path("start_time").asText(null)));
			r.setEndTime      (anyTime(b.path("finish_time").asText(b.path("time").asText(null))));
			r.setSizeBytes    (longOrNull(b.path("uncompressed_size")));
			r.setRepoSizeBytes(longOrNull(b.path("compressed_size")));
			r.setWalStart     (textOrNull(b.path("wal_file_name")));
			r.setLocation     (textOrNull(b.path("storage_name")));
			int d = name.indexOf("_D_");
			r.setBackupKind   (d >= 0 ? "delta" : "full");
			r.setPriorId      (d >= 0 ? "base_" + name.substring(d + 3) : null);
			if (b.path("is_permanent").asBoolean(false))
				r.setDescription("permanent");
			cat.getRuns().add(r);
		}
		sortNewestFirst(cat);
	}

	//--------------------------------------------------------------------------------------------
	// Helpers
	//--------------------------------------------------------------------------------------------

	/**
	 * A site's own script. Only <code>backups[].status</code> and <code>backups[].end_time</code> are needed:
	 * <pre>
	 * { "name": "pg_basebackup nightly",
	 *   "info": "free text",
	 *   "problems": [ "free text, shown as a WARNING" ],
	 *   "wal_archive": { "location": "/archive", "oldest": "...", "newest": "...", "checked_from": "...", "count": 100, "incomplete": 0, "segment_mb": 16,
	 *                    "missing_count": 1, "missing": [ "000000010000000000000017" ] },
	 *   "backups": [
	 *     { "status": "SUCCESSFUL", "end_time": "2026-12-22T01:12:30+01:00", "start_time": "...", "id": "...", "kind": "full",
	 *       "size_bytes": 1, "repo_size_bytes": 1, "location": "...", "error": "...", "description": "...", "wal_start": "...", "wal_stop": "..." } ] }
	 * </pre>
	 * What can't be used (no status, a time that can't be read, ...) is reported as a problem: a silently dropped backup would only show up as a wrong age.
	 */
	static void parseUserDefined(BackupCatalog cat, String json) throws Exception
	{
		JsonNode root    = MAPPER.readTree(json);
		JsonNode backups = root.isArray() ? root : root.path("backups");
		if ( ! backups.isArray() )
		{
			cat.setAccess(AccessStatus.ERROR, 0, "The JSON from the script has no 'backups' array. Output: " + cut(json, 500), "", "");
			return;
		}

		if (StringUtil.hasValue(textOrNull(root.path("name"))))
			cat.setInstanceId(cut(root.path("name").asText(), 255));
		if (StringUtil.hasValue(textOrNull(root.path("info"))))
			addInfo(cat, root.path("info").asText());

		JsonNode problems = root.path("problems");
		if (problems.isTextual() && StringUtil.hasValue(problems.asText()))
			cat.getToolProblems().add(problems.asText());
		for (JsonNode p : problems)
			if (StringUtil.hasValue(p.asText()))
				cat.getToolProblems().add(p.asText());

		parseWalArchive(cat, root.path("wal_archive"));

		int cnt = 0;
		for (JsonNode b : backups)
		{
			cnt++;
			BackupRun r = new BackupRun();
			r.setId           (textOrNull(b.path("id")));
			r.setBackupKind   (textOrNull(b.path("kind")));    // none = a full backup
			r.setSizeBytes    (longOrNull(b.path("size_bytes")));
			r.setRepoSizeBytes(longOrNull(b.path("repo_size_bytes")));
			r.setLocation     (textOrNull(b.path("location")));
			r.setDescription  (textOrNull(b.path("description")));
			r.setErrorMessage (textOrNull(b.path("error")));
			r.setWalStart     (textOrNull(b.path("wal_start")));
			r.setWalStop      (textOrNull(b.path("wal_stop")));

			String what = "backup " + (StringUtil.hasValue(r.getId()) ? "'" + r.getId() + "'" : "number " + cnt);

			r.setStatus(userStatus(textOrNull(b.path("status"))));
			if (r.getStatus() == null)
				cat.getToolProblems().add(what + ": no 'status' in the JSON, so it is not counted");

			r.setStartTime(userTime(cat, what, "start_time", b.path("start_time")));
			r.setEndTime  (userTime(cat, what, "end_time",   b.path("end_time")));
			if (r.getEndTime() == null && (r.isSuccessful() || r.isFailed()) && ! b.hasNonNull("end_time"))
				cat.getToolProblems().add(what + ": no 'end_time' in the JSON, so " + (r.getStartTime() == null ? "it is not counted" : "'start_time' is used for its age"));

			cat.getRuns().add(r);
		}
		sortNewestFirst(cat);
	}

	/** The optional WAL archive check: the script looks for gaps, here it gets its texts and the count for the alarm */
	private static void parseWalArchive(BackupCatalog cat, JsonNode wal)
	{
		if ( ! wal.isObject() )
			return;

		String  oldest   = textOrNull(wal.path("oldest"));
		String  newest   = textOrNull(wal.path("newest"));
		String  location = textOrNull(wal.path("location"));
		String  from     = textOrNull(wal.path("checked_from"));
		Long    missing  = longOrNull(wal.path("missing_count"));
		int     segMb    = wal.path("segment_mb").asInt(16);
		String  where    = "the WAL archive" + (location == null ? "" : " " + location);

		List<String> list = new ArrayList<>();
		for (JsonNode m : wal.path("missing"))
			list.add(m.asText());
		if (missing == null && wal.path("missing").isArray())
			missing = (long) list.size();

		if (newest == null)
			addInfo(cat, "There are no WAL files in " + where);
		else
			addInfo(cat, "In " + where + ": " + oldest + " - " + newest + (wal.hasNonNull("count") ? " (" + wal.path("count").asLong() + " files)" : "") + (from == null ? "" : ", checked from " + from));

		int incomplete = wal.path("incomplete").asInt(0);
		if (missing != null && missing > 0)
			cat.getToolProblems().add(missing + WAL_MISSING_TEXT + where + ": " + String.join(", ", list)
					+ (incomplete > 0 ? " (" + incomplete + " file(s) are there, but not complete: the copy failed)" : "")
					+ ". A restore can't get past the first one: take a new base backup");
		else if (incomplete > 0)
			cat.getToolProblems().add(incomplete + " file(s) in " + where + " are not complete: the copy failed");

		cat.setWalArchive(newest, segMb > 0 ? segMb : 16, missing == null ? Integer.valueOf(0) : Integer.valueOf((int) Math.min(Integer.MAX_VALUE, missing)));
	}

	/**
	 * Check what the script says about the WAL archive with what Postgres knows.
	 * <ul>
	 *   <li>Segment size: with the wrong one the script sees gaps that are not there, so its count is not used</li>
	 *   <li>Last archived file: must be in the archive. If not, archive_command returns 0 without having stored the file</li>
	 * </ul>
	 * @param lastArchivedWal  pg_stat_archiver.last_archived_wal from before the script was run (blank = not known)
	 * @param walSegmentMb     the server's wal_segment_size (0 = not known)
	 */
	static void checkWalArchive(BackupCatalog cat, String lastArchivedWal, int walSegmentMb)
	{
		if ( ! cat.isOk() || cat.getWalMissingCount() == null )
			return;

		if (walSegmentMb > 0 && walSegmentMb != cat.getWalSegmentMb())
		{
			cat.getToolProblems().removeIf(p -> p.contains(WAL_MISSING_TEXT));
			cat.getToolProblems().add("The WAL archive was checked with a WAL segment size of " + cat.getWalSegmentMb() + " MB, but the server uses " + walSegmentMb + " MB, so the check is not used. Add '-s " + walSegmentMb + "' to the script's parameters");
			cat.setWalArchive(cat.getWalArchiveNewest(), walSegmentMb, null);
			return;
		}

		if (lastArchivedWal == null || ! lastArchivedWal.matches("[0-9A-F]{24}.*") )
			return;

		String last   = lastArchivedWal.substring(0, 24);  // can also be '<wal>.<offset>.backup'
		String newest = cat.getWalArchiveNewest();
		if (newest.compareTo(last) >= 0)
			return;

		long behind = 1;
		if (newest.length() == 24 && newest.substring(0, 8).equals(last.substring(0, 8)))
			behind = walPosition(last, cat.getWalSegmentMb()) - walPosition(newest, cat.getWalSegmentMb());

		cat.getToolProblems().add("Postgres has archived " + last + ", but the newest WAL file in the archive is " + (newest.isEmpty() ? "(none)" : newest)
				+ ". Check that archive_command returns an error when the file can't be stored, and that the right directory is checked");
		cat.setWalArchive(newest, cat.getWalSegmentMb(), (int) Math.min(Integer.MAX_VALUE, cat.getWalMissingCount() + behind));
	}

	private static final String WAL_MISSING_TEXT = " WAL file(s) are missing in ";

	/** wal_segment_size as pg_settings has it: bytes (PG 11+), number of 8 kB pages (older), or with a unit (16MB, 1GB). 0 = not known */
	public static int walSegmentSizeToMb(String setting)
	{
		if (StringUtil.isNullOrBlank(setting))
			return 0;
		String s = setting.trim().toUpperCase(Locale.ENGLISH);
		if (s.endsWith("GB")) return StringUtil.parseInt(s.replace("GB", "").trim(), 0) * 1024;
		if (s.endsWith("MB")) return StringUtil.parseInt(s.replace("MB", "").trim(), 0);
		long val = StringUtil.parseLong(s, 0);
		return (int) (val >= 1024 * 1024 ? val / (1024 * 1024) : val * 8 / 1024);
	}

	private static long walPosition(String wal, int segmentMb)
	{
		return Long.parseLong(wal.substring(8, 16), 16) * (4096 / segmentMb) + Long.parseLong(wal.substring(16, 24), 16);
	}

	/** The usual words for the two statuses that matter, anything else (RUNNING, ...) as it is. Null when there is none */
	private static String userStatus(String str)
	{
		if (StringUtil.isNullOrBlank(str))
			return null;
		String s = str.trim().toUpperCase(Locale.ENGLISH);
		switch (s)
		{
		case "SUCCESSFUL": case "SUCCESS": case "SUCCEEDED": case "OK": case "DONE": case "COMPLETED":
			return "SUCCESSFUL";
		case "FAILED": case "FAILURE": case "FAIL": case "ERROR":
			return "FAILED";
		default:
			return s;
		}
	}

	/** ISO-8601 with a time zone (+01:00, +0100, Z) or epoch seconds. Null when there is none, and (with a problem added) when it can't be used */
	private static Timestamp userTime(BackupCatalog cat, String what, String field, JsonNode n)
	{
		if (n.isMissingNode() || n.isNull() || StringUtil.isNullOrBlank(n.asText()))
			return null;

		String    str = n.asText().trim();
		Timestamp ts;
		if (str.matches("\\d{9,11}"))
		{
			ts = epoch(n);
		}
		else
		{
			ts = anyTime(str.replaceFirst("(:\\d{2}(?:\\.\\d+)?)\\s*([+-]\\d{2}):?(\\d{2})?$", "$1$2:$3").replaceFirst("([+-]\\d{2}):$", "$1:00")); // +0100 and +01 -> +01:00
			if (ts != null && ! str.matches(".*(?:[Zz]|:\\d{2}(?:\\.\\d+)?\\s*[+-]\\d{2}(?::?\\d{2})?)$"))
				cat.getToolProblems().add(what + ": '" + field + "' has no time zone (" + str + "), it is read as UTC. Use for example: date +%Y-%m-%dT%H:%M:%S%z");
		}
		if (ts == null)
		{
			cat.getToolProblems().add(what + ": can't read '" + field + "' (" + str + "). Use for example: date +%Y-%m-%dT%H:%M:%S%z");
			return null;
		}
		// A time in the future would hide that the backups have stopped (allow some clock difference)
		if (ts.getTime() > cat.getFetchTime().getTime() + 10 * 60_000L)
		{
			cat.getToolProblems().add(what + ": '" + field + "' is in the future (" + str + "), so it is not used. Check the clock and the time zone");
			return null;
		}
		return ts;
	}

	/** The script in a user command: <code>sudo -n -u postgres /x/y.sh -a</code> -> <code>/x/y.sh</code> */
	private static String userScript(String cmd)
	{
		List<String> tok = tokenize(cmd);
		for (int i = 0; i < tok.size(); i++)
		{
			String t = tok.get(i);
			if ((t.equals("-u") || t.equals("-g")) && i + 1 < tok.size()) i++;                       // sudo -u USER
			else if (basename(t).equals("sudo") || t.startsWith("-") || t.matches("[A-Za-z_]\\w*=.*")) { /* skip */ }
			else return t;
		}
		return cmd;
	}

	/** Information (not a problem) for the report: kept in the 'config message' */
	private static void addInfo(BackupCatalog cat, String text)
	{
		cat.setConfigMessage(StringUtil.isNullOrBlank(cat.getConfigMessage()) ? text : cat.getConfigMessage() + "; " + text);
	}

	private static void sortNewestFirst(BackupCatalog cat)
	{
		cat.getRuns().sort((a, b) -> {
			Timestamp ta = a.getTime(), tb = b.getTime();
			if (ta == null && tb == null) return 0;
			if (ta == null) return 1;
			if (tb == null) return -1;
			return tb.compareTo(ta);
		});
	}

	private static Timestamp epoch(JsonNode n)
	{
		if (n == null || n.isMissingNode() || n.isNull())
			return null;
		long sec = n.isNumber() ? n.asLong() : StringUtil.parseLong(n.asText(), -1);
		return sec > 0 ? new Timestamp(sec * 1000) : null;
	}

	/** ISO-8601 (offset or Z), "yyyy-MM-dd HH:mm:ss[.ffffff][+00:00]", or ctime "Mon Dec 21 23:08:47 2026" (taken as UTC) */
	static Timestamp anyTime(String s)
	{
		if (StringUtil.isNullOrBlank(s))
			return null;
		s = s.trim();
		try { return Timestamp.from(OffsetDateTime.parse(s).toInstant()); }                     catch (Exception ignore) {}
		try { return Timestamp.from(Instant.parse(s)); }                                        catch (Exception ignore) {}
		try { return Timestamp.from(OffsetDateTime.parse(s.replace(' ', 'T')).toInstant()); }   catch (Exception ignore) {}
		try { return Timestamp.from(LocalDateTime.parse(s.replace(' ', 'T')).toInstant(ZoneOffset.UTC)); } catch (Exception ignore) {}
		try { return Timestamp.from(LocalDateTime.parse(s.replaceAll("\\s+", " "), DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy", Locale.ENGLISH)).toInstant(ZoneOffset.UTC)); } catch (Exception ignore) {}
		return null;
	}

	/** Barman backup ids are the start time: 20261221T230842 (Barman host time, taken as UTC) */
	private static Timestamp barmanIdTime(String id)
	{
		try { return id == null ? null : Timestamp.from(LocalDateTime.parse(id, DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")).toInstant(ZoneOffset.UTC)); }
		catch (Exception ignore) { return null; }
	}

	private static Long longOrNull(JsonNode n)
	{
		if (n == null || n.isMissingNode() || n.isNull())
			return null;
		if (n.isNumber())
			return n.asLong();
		long v = StringUtil.parseLong(n.asText(), Long.MIN_VALUE);
		return v == Long.MIN_VALUE ? null : v;
	}

	private static String textOrNull(JsonNode n)
	{
		if (n == null || n.isMissingNode() || n.isNull())
			return null;
		String s = n.asText();
		return StringUtil.isNullOrBlank(s) || "-".equals(s) ? null : s;
	}

	private static String cut(String str, int len)
	{
		return (str != null && str.length() > len) ? str.substring(0, len) + "..." : str;
	}

	private static String basename(String path)
	{
		int i = path.lastIndexOf('/');
		return i >= 0 ? path.substring(i + 1) : path;
	}

	private static String join(List<String> tok)
	{
		StringBuilder sb = new StringBuilder();
		for (String t : tok)
		{
			if (sb.length() > 0)
				sb.append(' ');
			sb.append(t.matches("[A-Za-z0-9_./:=@,+%-]+") ? t : "'" + t.replace("'", "'\\''") + "'");
		}
		return sb.toString();
	}

	/** Split a shell command into words: whitespace, single and double quotes, backslash escapes (no variables) */
	static List<String> tokenize(String cmd)
	{
		List<String>  out    = new ArrayList<>();
		StringBuilder cur    = new StringBuilder();
		boolean       inWord = false;
		char          quote  = 0;
		for (int i = 0; i < cmd.length(); i++)
		{
			char c = cmd.charAt(i);
			if (quote != 0)
			{
				if (c == quote) quote = 0;
				else            cur.append(c);
			}
			else if (c == '\'' || c == '"')               { quote = c; inWord = true; }
			else if (c == '\\' && i + 1 < cmd.length())   { cur.append(cmd.charAt(++i)); inWord = true; }
			else if (Character.isWhitespace(c))
			{
				if (inWord) { out.add(cur.toString()); cur.setLength(0); inWord = false; }
			}
			else                                          { cur.append(c); inWord = true; }
		}
		if (inWord)
			out.add(cur.toString());
		return out;
	}
}

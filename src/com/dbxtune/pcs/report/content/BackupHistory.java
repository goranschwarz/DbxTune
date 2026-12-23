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

import java.io.IOException;
import java.io.Writer;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

import com.dbxtune.backup.BackupCatalog.AccessStatus;
import com.dbxtune.backup.BackupCheck;
import com.dbxtune.backup.PgBackupToolReader;
import com.dbxtune.cm.CmSummaryAbstract.ServerRole;
import com.dbxtune.cm.backup.CmBackupStatus;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.gui.ResultSetTableModel.TableStringRenderer;
import com.dbxtune.pcs.BackupHistoryExtractor;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;

/**
 * Backup history kept outside the database, from the tables {@link BackupHistoryExtractor} writes:
 * <ul>
 *   <li>a managed cloud database (GCP Cloud SQL): read from the cloud provider's API</li>
 *   <li>an on-prem Postgres: read from the backup tool (pgBackRest, Barman, barman-cloud, WAL-G)</li>
 * </ul>
 * Where it is shown:
 * <ul>
 *   <li>Postgres and MySQL: its own section, always shown. Without a source it says why there is no history.</li>
 *   <li>SQL Server: part of the msdb 'Backup History' section, only for a cloud instance (see SqlServerBackupHistory).</li>
 * </ul>
 * Not able to read the history (missing IAM role / sudo rule): says what to grant, as a WARNING.
 * <p>
 * Servers that are known to have no backups (development ...): {@link #PROPKEY_issueSkipSrv}, the section is still there but never FYI/WARNING.<br>
 * On a standby, missing or old backups are not reported either, see {@link BackupCheck}.
 */
public class BackupHistory
extends ReportEntryAbstract
{
	@PropDoc(desc = "Backup History in the Daily Summary Report: only flag it (FYI/WARNING) for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.")
	public static final String  PROPKEY_issueForSrv  = "DailySummaryReport.BackupHistory.issue.for.srv";
	public static final String  DEFAULT_issueForSrv  = "";

	@PropDoc(desc = "Backup History in the Daily Summary Report: never flag it (FYI/WARNING) for the servers listed (regexp is used), for example development servers without backups. The section is still in the report. Before this rule the 'for' rule is evaluated.")
	public static final String  PROPKEY_issueSkipSrv = "DailySummaryReport.BackupHistory.issue.skip.srv";
	public static final String  DEFAULT_issueSkipSrv = "";

	/** What the recording holds */
	private enum State
	{
		/** No tables: not extracted (older recording, or the extraction did not run) */
		NOT_EXTRACTED,
		/** No source: not a cloud instance and not a Postgres */
		ON_PREM,
		/** Postgres, but no backup tool could be used (why: in 'message') */
		NO_TOOL,
		/** Read from a cloud API or a backup tool (the access status says if it worked) */
		SOURCE
	}

	private final String _dbmsName;

	private State               _state = State.NOT_EXTRACTED;
	private ResultSetTableModel _statusRstm;
	private ResultSetTableModel _configRstm;
	private ResultSetTableModel _runsRstm;

	// From the status/config/runs tables
	private String    _accessStatus  = "";
	private String    _provider      = "";
	private boolean   _isTool        = false;
	private String    _instance      = "";
	private String    _toolCommand   = "";
	private String    _detectedFrom  = "";
	private String    _infoMessage   = "";
	private Timestamp _extractTime;
	private Timestamp _lastOkTime;
	private String    _lastOkType    = "";
	private long      _lastOkDurSec  = -1;
	private int       _lastOkAgeHours = -1;
	private Timestamp _lastFullTime;
	private int       _lastFullAgeHours = -1;
	private String    _lastFinStatus = "";
	private Timestamp _lastFinTime;
	private String    _lastFinError  = "";
	private int       _failedCount   = 0;
	private Integer   _backupsEnabled;
	private Integer   _pitrEnabled;

	private final List<String> _problems = new ArrayList<>(); // WARNING level, HTML

	/** false = this server is not flagged, see {@link #PROPKEY_issueForSrv} and {@link #PROPKEY_issueSkipSrv} */
	private boolean _flagIssues = true;

	private ServerRole _serverRole = ServerRole.UNKNOWN;

	/** false = backups are not expected on this server (a standby): a missing, old or disabled backup is not reported, see {@link BackupCheck} */
	private boolean _isAgeChecked = true;

	/**
	 * @param reportingInstance  The report
	 * @param dbmsName           Used in the texts, for example "Postgres"
	 */
	public BackupHistory(DailySummaryReportAbstract reportingInstance, String dbmsName)
	{
		super(reportingInstance);
		_dbmsName = dbmsName;
	}

	@Override public boolean hasMinimalMessageText() { return false; }
	@Override public boolean hasShortMessageText()   { return false; }
	@Override public String[] getMandatoryTables()   { return null; }

	@Override
	public String getSubject()
	{
		return "Backup History";
	}

	/** The recording has backup data from a cloud API or a backup tool. Used by SqlServerBackupHistory (only ever cloud there) */
	public boolean isCloud()
	{
		return _state == State.SOURCE;
	}

	@Override
	public IssueLevel getIssueLevel()
	{
		return _flagIssues ? getFoundIssueLevel() : IssueLevel.NONE;
	}

	/** Should this server be flagged (FYI/WARNING), according to the 'for' and 'skip' properties */
	static boolean isIssueEnabledForServer(String srvName)
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		String keepSrvRegExp = conf.getProperty(PROPKEY_issueForSrv,  DEFAULT_issueForSrv);
		String skipSrvRegExp = conf.getProperty(PROPKEY_issueSkipSrv, DEFAULT_issueSkipSrv);
		String name          = StringUtil.nullToValue(srvName, "");

		return (StringUtil.isNullOrBlank(keepSrvRegExp) ||   name.matches(keepSrvRegExp))  //     matches the KEEP Srv regexp
		    && (StringUtil.isNullOrBlank(skipSrvRegExp) || ! name.matches(skipSrvRegExp)); // NO match in the SKIP Srv regexp
	}

	/** What was found, also when this server is not flagged */
	private IssueLevel getFoundIssueLevel()
	{
		if (_state == State.NO_TOOL)
			return _isAgeChecked ? IssueLevel.FYI : IssueLevel.NONE;
		if (_state != State.SOURCE)
			return IssueLevel.NONE;
		if ( ! _problems.isEmpty() )
			return IssueLevel.WARNING;
		if (_isAgeChecked && ! _isTool && Integer.valueOf(0).equals(_pitrEnabled))
			return IssueLevel.FYI;
		return IssueLevel.NONE;
	}

	@Override
	public String getIssueReason()
	{
		if ( ! _flagIssues )
			return "";
		if (_state == State.NO_TOOL)
			return "no backup tool could be read (the backup history is not known)";
		if (_state != State.SOURCE)
			return "";
		String from = _isTool ? sourceName() : "cloud";
		if (AccessStatus.NO_ACCESS.name().equals(_accessStatus))
			return "cannot read the " + from + " backup history (" + (_isTool ? "sudo rule / permission" : "missing IAM role") + ")";
		if ( ! AccessStatus.OK.name().equals(_accessStatus) )
			return "cannot read the " + from + " backup history (" + _accessStatus + ")";
		if (_isAgeChecked && Integer.valueOf(0).equals(_backupsEnabled))
			return "automated backups are disabled";
		if (_isAgeChecked && _lastOkAgeHours < 0)
			return "no successful backup found";
		if ("FAILED".equalsIgnoreCase(_lastFinStatus))
			return "the latest backup FAILED";
		if ( ! _problems.isEmpty() )
			return _problems.size() == 1 ? StringUtil.stripHtml(_problems.get(0)) : "the backups need attention (" + _problems.size() + " problems)";
		if (_isAgeChecked && ! _isTool && Integer.valueOf(0).equals(_pitrEnabled))
			return "point in time recovery is off";
		return "";
	}

	@Override
	public String getLlmDigest()
	{
		String footer = _flagIssues ? "" : "\nnot flagged: configured so for this server, missing or old backups are expected";
		if (_serverRole != ServerRole.UNKNOWN)
			footer += "\nserver role: " + _serverRole + (_isAgeChecked ? "" : " (missing or old backups are not reported for this role: the backups are taken on another server in the group)");
		if (_state == State.NO_TOOL)
			return "backup history: not available, " + StringUtil.stripHtml(_infoMessage) + footer;
		if (_state != State.SOURCE)
			return null;
		return "source: " + _provider + (_isTool ? " (backup tool)" : " (cloud API)")
				+ "\naccess: " + _accessStatus
				+ "\nlast successful backup age hours: " + _lastOkAgeHours
				+ "\nlast successful full backup age hours: " + _lastFullAgeHours
				+ "\nlatest finished backup status: " + _lastFinStatus
				+ "\nfailed backups in period: " + _failedCount
				+ (_isTool ? "" : "\nbackups enabled: " + _backupsEnabled + ", pitr enabled: " + _pitrEnabled)
				+ (_problems.isEmpty() ? "" : "\nproblems: " + StringUtil.stripHtml(String.join(" | ", _problems)))
				+ footer;
	}

	/** pgBackRest, Barman ... for texts */
	private String sourceName()
	{
		switch (_provider)
		{
		case "PGBACKREST":   return "pgBackRest";
		case "BARMAN":       return "Barman";
		case "BARMAN_CLOUD": return "barman-cloud";
		case "WALG":         return "WAL-G";
		case "USER_DEFINED": return "user defined script";
		default:             return _provider;
		}
	}

	private boolean isUserDefined()
	{
		return "USER_DEFINED".equals(_provider);
	}

	@Override
	public void writeMessageText(Writer sb, MessageType messageType)
	throws IOException
	{
		int days = Configuration.getCombinedConfiguration().getIntProperty(BackupHistoryExtractor.PROPKEY_historyDays, BackupHistoryExtractor.DEFAULT_historyDays);

		if ( ! _flagIssues && getFoundIssueLevel() != IssueLevel.NONE )
			sb.append("<p><i>Not flagged as FYI/WARNING for this server, due to property <code>" + PROPKEY_issueForSrv + "</code> or <code>" + PROPKEY_issueSkipSrv + "</code>.</i></p>\n");

		if ( ! _isAgeChecked && (_state == State.NO_TOOL || _state == State.SOURCE) )
			sb.append("<p>This server " + (_serverRole == ServerRole.STANDBY ? "is a <b>standby</b>" : "is <b>not a standby</b>") + ": a missing or old backup is not reported here, "
					+ "but on the " + (_serverRole == ServerRole.STANDBY ? "primary" : "standby") + " (property <code>" + BackupCheck.PROPKEY_onRole + " = " + BackupCheck.getOnRole() + "</code>). A failed backup is still reported.</p>\n");

		if (_state == State.ON_PREM)
		{
			sb.append("<p>The backup history is <b>not available</b> for an on-prem " + _dbmsName + ": " + _dbmsName + " keeps no backup catalog in the database.<br>\n");
			sb.append("It is shown for managed cloud databases (GCP Cloud SQL, read from the cloud provider's API), "
					+ "and for Postgres when a backup tool (pgBackRest, Barman, WAL-G) or your own script is used.</p>\n");
			return;
		}
		if (_state == State.NOT_EXTRACTED)
		{
			sb.append("<p>No backup history in this recording: it is extracted at midnight, and before a manually created report when the collector is running.<br>\n");
			sb.append("Older recordings (made before this was added) have none. The reason can probably be found in the collector's errorlog.</p>\n");
			return;
		}
		if (_state == State.NO_TOOL)
		{
			sb.append("<p>" + _dbmsName + " keeps no backup catalog in the database, so DbxTune reads the backup tool's catalog (pgBackRest, Barman, barman-cloud, WAL-G). "
					+ "<b>No backup tool could be read</b>:</p>\n");
			sb.append("<div style='border:1px solid #bce8f1; background-color:#f4fafd; padding:6px 10px; margin:6px 0;'>" + esc(_infoMessage) + "</div>\n");
			if (StringUtil.hasValue(_toolCommand))
				sb.append("<p>Command: <code>" + esc(_toolCommand) + "</code></p>\n");
			sb.append("<p><i>The tool is found from <code>archive_command</code>. Another command can be given with <code>" + PgBackupToolReader.PROPKEY_command + " = ...</code>, "
					+ "your own script with <code>" + PgBackupToolReader.PROPKEY_userCommand + " = ...</code> (samples in <code>resources/dbxcentral/scripts/pg_backup</code>), "
					+ "and this can be turned off with <code>" + PgBackupToolReader.PROPKEY_enabled + " = false</code>.");
			if (_flagIssues && _isAgeChecked)
				sb.append("<br>\nNo backups on this server, and that is OK (a development server)? Then it does not have to be flagged: <code>" + PROPKEY_issueSkipSrv + " = <i>regexp for the server name</i></code>");
			sb.append("</i></p>\n");
			return;
		}

		//------------------------------------
		// Cloud API or backup tool
		//------------------------------------
		if (_isTool)
			sb.append("<p>Read with <b>" + esc(sourceName()) + "</b>, " + ("PGBACKREST".equals(_provider) ? "stanza" : "BARMAN".equals(_provider) || "BARMAN_CLOUD".equals(_provider) ? "server" : isUserDefined() ? "named" : _instance.startsWith("/") ? "settings" : "storage")
					+ " <b>" + esc(_instance) + "</b>, at " + fmt(_extractTime) + " (found from " + esc(_detectedFrom) + ").<br>\n"
					+ "<span style='font-size:smaller;'>Command: <code>" + esc(_toolCommand) + "</code></span></p>\n");
		else
			sb.append("<p>Instance <b>" + esc(_instance) + "</b>, read from the cloud provider's API at " + fmt(_extractTime) + ".</p>\n");

		// Problems (WARNING)
		if ( ! _problems.isEmpty() )
		{
			sb.append("<div style='border:1px solid #d9534f; background-color:#fdf2f2; padding:6px 10px; margin:6px 0;'>\n");
			for (String p : _problems)
				sb.append("<div style='color:#a94442;'>" + p + "</div>\n");
			sb.append("</div>\n");
		}

		if ( ! AccessStatus.OK.name().equals(_accessStatus) )
			return;

		// Last successful backup
		if (_lastOkTime != null)
		{
			sb.append("<p>Last successful backup: <b>" + fmt(_lastOkTime) + "</b> (" + _lastOkAgeHours + " hours before the extraction)"
					+ (StringUtil.hasValue(_lastOkType) ? ", " + esc(_lastOkType) : "")
					+ (_lastOkDurSec >= 0 ? ", took " + (_lastOkDurSec / 60) + "m " + (_lastOkDurSec % 60) + "s" : "")
					+ ".<br>\n");
			if (_isTool && _lastFullTime != null && ! _lastFullTime.equals(_lastOkTime))
				sb.append("Last successful full backup: <b>" + fmt(_lastFullTime) + "</b> (" + _lastFullAgeHours + " hours before the extraction).<br>\n");
			if ( ! _isTool || isUserDefined() || "BARMAN".equals(_provider) || "BARMAN_CLOUD".equals(_provider) )
				sb.append("Failed backups in the period: " + (_failedCount > 0 ? "<b style='color:red;'>" + _failedCount + "</b>" : "0") + ".");
			else
				sb.append("<i>" + esc(sourceName()) + " keeps only complete backups in its catalog: a failed backup is seen as a missing (old) backup.</i>");
			sb.append("</p>\n");
		}

		// Information (archive range, other tools, ...)
		if (StringUtil.hasValue(_infoMessage))
			sb.append("<p>" + esc(_infoMessage) + "</p>\n");

		// Configuration (cloud)
		if (_configRstm != null && ! _configRstm.isEmpty())
		{
			sb.append("<p>Backup configuration:</p>\n");
			sb.append(toHtmlTable(_configRstm));
			if (Integer.valueOf(0).equals(_pitrEnabled))
				sb.append("<p><i>Point in time recovery is off: the instance can only be restored to a backup, not to a point in time.</i></p>\n");
		}

		// Runs
		sb.append("<p>Backups of the last " + days + " days (" + (_runsRstm == null ? 0 : _runsRstm.getRowCount()) + "), newest first. "
				+ "Change the number of days with property: <code>" + BackupHistoryExtractor.PROPKEY_historyDays + " = ##</code></p>\n");
		if (_runsRstm != null && ! _runsRstm.isEmpty())
			sb.append(_runsRstm.toHtmlTableString("sortable", true, true, null, _runsRenderer));

		sb.append("<p><i>The alarm for an old backup is set with <code>" + CmBackupStatus.PROPKEY_alarm_LastBackupAgeInHours + " = ##</code> (hours, default " + CmBackupStatus.DEFAULT_alarm_LastBackupAgeInHours + ")"
				+ (_isTool ? ", for full backups with <code>" + CmBackupStatus.PROPKEY_alarm_LastFullBackupAgeInHours + " = ##</code> (default " + CmBackupStatus.DEFAULT_alarm_LastFullBackupAgeInHours + " = off)" : "")
				+ ". This report uses the same numbers.</i></p>\n");
	}

	/** FAILED rows in red, other non-successful rows blue */
	private TableStringRenderer _runsRenderer = new ReportEntryTableStringRenderer()
	{
		@Override
		public String tagTrAttr(ResultSetTableModel rstm, int row)
		{
			String status = rstm.getValueAsString(row, "status", true, "");
			if ("FAILED".equalsIgnoreCase(status))
				return "style='color:red;'";
			if ( ! "SUCCESSFUL".equalsIgnoreCase(status) )
				return "style='color:DodgerBlue;'";
			if (rstm.hasColumnNoCase("error_code") && StringUtil.hasValue(rstm.getValueAsString(row, "error_code", true, "")))
				return "style='color:DarkOrange;'";
			return super.tagTrAttr(rstm, row);
		}
	};

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String schema = BackupHistoryExtractor.PCS_SCHEMA_NAME;

		_flagIssues = isIssueEnabledForServer(srvName);

		if ( ! DbUtils.checkIfTableExistsNoThrow(conn, null, schema, BackupHistoryExtractor.TAB_STATUS) )
		{
			_state = State.NOT_EXTRACTED;
			return;
		}

		_statusRstm = executeQuery(conn, "select * from [" + schema + "].[" + BackupHistoryExtractor.TAB_STATUS + "]", true, "BackupStatus");
		if (_statusRstm == null || _statusRstm.isEmpty())
		{
			_state = State.NOT_EXTRACTED;
			return;
		}

		_accessStatus = _statusRstm.getValueAsString(0, "access_status", true, "");
		if (BackupHistoryExtractor.STATUS_ON_PREM.equals(_accessStatus))
		{
			_state = State.ON_PREM;
			return;
		}

		// Not in recordings from before the column was added: UNKNOWN = checked
		_serverRole   = ServerRole.fromString(_statusRstm.hasColumnNoCase("server_role") ? _statusRstm.getValueAsString(0, "server_role", false, "") : "");
		_isAgeChecked = BackupCheck.isAgeCheckedFor(_serverRole);

		String projectId = _statusRstm.getValueAsString(0, "project_id",  true, "");
		_provider     = _statusRstm.getValueAsString(0, "provider",       true, "");
		_isTool       = StringUtil.isNullOrBlank(projectId);
		_instance     = _isTool ? _statusRstm.getValueAsString(0, "instance_id", true, "") : projectId + ":" + _statusRstm.getValueAsString(0, "instance_id", true, "");
		_extractTime  = _statusRstm.getValueAsTimestamp(0, "extract_time", true, null);
		_toolCommand  = _statusRstm.getValueAsString(0, "tool_command",   true, "");
		_detectedFrom = _statusRstm.getValueAsString(0, "detected_from",  true, "");
		_infoMessage  = _statusRstm.getValueAsString(0, "config_message", true, "");

		// Postgres without a usable backup tool (none in archive_command, no Host Monitor ...)
		if (AccessStatus.NOT_SUPPORTED.name().equals(_accessStatus) && _isTool)
		{
			_state       = State.NO_TOOL;
			_infoMessage = _statusRstm.getValueAsString(0, "message", true, "");
			return;
		}

		_state = State.SOURCE;

		if ( ! AccessStatus.OK.name().equals(_accessStatus) )
		{
			String principal  = _statusRstm.getValueAsString(0, "principal",           true, "");
			String permission = _statusRstm.getValueAsString(0, "required_permission", true, "");
			String role       = _statusRstm.getValueAsString(0, "required_role",       true, "");
			String message    = _statusRstm.getValueAsString(0, "message",             true, "");

			if (AccessStatus.NO_ACCESS.name().equals(_accessStatus) && isUserDefined())
			{
				_problems.add("<b>DbxTune cannot read the backup history</b>: the Host Monitor's OS login can not " + esc(permission) + ".<br>"
						+ "Give that login read and execute permission, or add a sudo rule on the DB host (<code>visudo -f /etc/sudoers.d/dbxtune</code>) "
						+ "and start the command in <code>" + PgBackupToolReader.PROPKEY_userCommand + "</code> with <code>sudo -n -u " + PgBackupToolReader.DEFAULT_sudoUser + "</code>:<br>"
						+ "<code>" + esc(role) + "</code><br>"
						+ "<span style='font-size:smaller;'>Answer: " + esc(message) + "</span>");
			}
			else if (AccessStatus.NO_ACCESS.name().equals(_accessStatus) && _isTool)
			{
				_problems.add("<b>DbxTune cannot read the " + esc(sourceName()) + " backup history</b>: the Host Monitor's OS login can not " + esc(permission) + ".<br>"
						+ "The command runs as the user that owns the repository (property <code>" + PgBackupToolReader.PROPKEY_sudoUser + "</code>, default <code>" + PgBackupToolReader.DEFAULT_sudoUser + "</code>). "
						+ "Add a sudo rule on the DB host (<code>visudo -f /etc/sudoers.d/dbxtune</code>, use the tool's real path):<br>"
						+ "<code>" + esc(role) + "</code><br>"
						+ "<span style='font-size:smaller;'>Answer: " + esc(message) + "</span>");
			}
			else if (AccessStatus.NO_ACCESS.name().equals(_accessStatus))
			{
				String who    = StringUtil.hasValue(principal) ? "<code>" + esc(principal) + "</code>" : "the collector's GCP account";
				String member = StringUtil.hasValue(principal) ? "serviceAccount:" + principal : "serviceAccount:&lt;SA_EMAIL&gt;";
				String project = StringUtil.hasValue(projectId) ? projectId : "<PROJECT_ID>";
				_problems.add("<b>DbxTune cannot read the backup history</b>: " + who + " lacks the permission <code>" + esc(permission) + "</code>.<br>"
						+ "Grant the role <code>" + esc(role) + "</code> on project <code>" + esc(project) + "</code>:<br>"
						+ "<code>gcloud projects add-iam-policy-binding " + esc(project) + " --member=\"" + member + "\" --role=\"" + esc(role) + "\"</code><br>"
						+ "<span style='font-size:smaller;'>API answer: " + esc(message) + "</span>");
			}
			else
			{
				_problems.add("<b>DbxTune could not read the backup history</b> (" + esc(_accessStatus) + "): " + esc(message));
			}
			return;
		}

		// What the tool itself reports (pgBackRest stanza status, 'barman check' items that are not OK)
		String toolProblems = _statusRstm.getValueAsString(0, "tool_problems", true, "");
		if (StringUtil.hasValue(toolProblems))
		{
			for (String line : toolProblems.split("\n"))
				if (StringUtil.hasValue(line))
					_problems.add(esc(sourceName()) + ": " + esc(line));
		}

		// Config (cloud)
		_configRstm = executeQuery(conn, "select * from [" + schema + "].[" + BackupHistoryExtractor.TAB_CONFIG + "]", true, "BackupConfig");
		if (_configRstm != null && ! _configRstm.isEmpty())
		{
			_backupsEnabled = toInteger(_configRstm.getValueAsString(0, "backups_enabled", true, ""));
			_pitrEnabled    = toInteger(_configRstm.getValueAsString(0, "pitr_enabled",    true, ""));

			// MySQL only (binary log = point in time recovery)
			if (StringUtil.isNullOrBlank(_configRstm.getValueAsString(0, "binary_log_enabled", true, "")))
				_configRstm.removeColumnNoCase("binary_log_enabled");
		}

		// Runs (newest first): the columns the source has
		String cols = _isTool
				? "[status], [backup_kind], [id], [start_time], [end_time], [duration_sec], "
					+ "cast([size_bytes] / 1048576 as bigint) as [size_mb], cast([repo_size_bytes] / 1048576 as bigint) as [repo_size_mb], "
					+ "[wal_start], [wal_stop], [prior_id], [retention_status], [location], [error_code], [error_message], [description], [backup_type], [enqueued_time]"
				: "[status], [backup_type], [backup_kind], [start_time], [end_time], [duration_sec], [location], [error_code], [error_message], [description], [window_start_time], [id]";
		_runsRstm = executeQuery(conn, ""
				+ "select " + cols + " \n"
				+ "from [" + schema + "].[" + BackupHistoryExtractor.TAB_RUNS + "] \n"
				+ "order by coalesce([end_time], [start_time], [enqueued_time]) desc", true, "BackupRuns");
		if (_runsRstm != null)
		{
			for (int r = 0; r < _runsRstm.getRowCount(); r++)
			{
				String    status = _runsRstm.getValueAsString   (r, "status",     true, "");
				Timestamp end    = _runsRstm.getValueAsTimestamp(r, "end_time",   true, null);
				Timestamp start  = _runsRstm.getValueAsTimestamp(r, "start_time", true, null);
				Timestamp when   = end != null ? end : start;
				if ("FAILED".equalsIgnoreCase(status))
					_failedCount++;
				if (when == null)
				{
					// A failed Barman backup has no times (its id is the start time): it is still the newest that "ended"
					if ("FAILED".equalsIgnoreCase(status) && _isTool && _runsRstm.hasColumnNoCase("enqueued_time"))
						when = _runsRstm.getValueAsTimestamp(r, "enqueued_time", true, null);
					if (when == null)
						continue;
				}

				String kind = _runsRstm.getValueAsString(r, "backup_kind", true, "");
				if ("SUCCESSFUL".equalsIgnoreCase(status) && (_lastOkTime == null || when.after(_lastOkTime)))
				{
					_lastOkTime   = when;
					_lastOkType   = _isTool ? kind : _runsRstm.getValueAsString(r, "backup_type", true, "");
					_lastOkDurSec = _runsRstm.getValueAsLong(r, "duration_sec", true, -1L);
				}
				boolean isFull = StringUtil.isNullOrBlank(kind) || "full".equalsIgnoreCase(kind) || "SNAPSHOT".equalsIgnoreCase(kind) || "PHYSICAL".equalsIgnoreCase(kind);
				if ("SUCCESSFUL".equalsIgnoreCase(status) && isFull && (_lastFullTime == null || when.after(_lastFullTime)))
					_lastFullTime = when;
				if (("SUCCESSFUL".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status)) && (_lastFinTime == null || when.after(_lastFinTime)))
				{
					_lastFinTime   = when;
					_lastFinStatus = status;
					_lastFinError  = _runsRstm.getValueAsString(r, "error_message", true, "");
				}
			}
			// helper column for the failed-Barman case: not shown
			if (_isTool)
			{
				_runsRstm.removeColumnNoCase("enqueued_time");

				// Each tool fills its own columns (pgBackRest: no error/retention, Barman: no WAL/prior ...): hide the empty ones
				List<String> emptyCols = new ArrayList<>();
				for (int c = 0; c < _runsRstm.getColumnCount(); c++)
				{
					boolean empty = true;
					for (int r = 0; r < _runsRstm.getRowCount() && empty; r++)
						empty = _runsRstm.getValueAt(r, c, null) == null || StringUtil.isNullOrBlank(String.valueOf(_runsRstm.getValueAt(r, c, null)));
					if (empty)
						emptyCols.add(_runsRstm.getColumnName(c));
				}
				for (String col : emptyCols)
					_runsRstm.removeColumnNoCase(col);
			}
		}

		long refTime = _extractTime != null ? _extractTime.getTime() : System.currentTimeMillis();
		_lastOkAgeHours   = _lastOkTime   == null ? -1 : (int) Math.max(0, (refTime - _lastOkTime  .getTime()) / 3_600_000L);
		_lastFullAgeHours = _lastFullTime == null ? -1 : (int) Math.max(0, (refTime - _lastFullTime.getTime()) / 3_600_000L);

		// Problems: the same rules as the CmBackupStatus alarms
		Configuration conf = Configuration.getCombinedConfiguration();
		int thresholdHours     = conf.getIntProperty(CmBackupStatus.PROPKEY_alarm_LastBackupAgeInHours,     CmBackupStatus.DEFAULT_alarm_LastBackupAgeInHours);
		int fullThresholdHours = conf.getIntProperty(CmBackupStatus.PROPKEY_alarm_LastFullBackupAgeInHours, CmBackupStatus.DEFAULT_alarm_LastFullBackupAgeInHours);
		if ( ! _isAgeChecked )
		{
			// Backups are taken on another server in the group: only a failed one is a problem here
		}
		else if (Integer.valueOf(0).equals(_backupsEnabled))
		{
			_problems.add("<b>Automated backups are DISABLED</b> for this instance.");
		}
		else if (_lastOkAgeHours < 0)
		{
			_problems.add("<b>No successful backup</b> was found in the backup history.");
		}
		else if (_lastOkAgeHours > thresholdHours)
		{
			_problems.add("<b>The last successful backup is " + _lastOkAgeHours + " hours old</b> (threshold " + thresholdHours + " hours), it ended " + fmt(_lastOkTime) + ".");
		}
		if (_isAgeChecked && fullThresholdHours > 0 && _lastOkAgeHours >= 0 && (_lastFullAgeHours < 0 || _lastFullAgeHours > fullThresholdHours))
		{
			_problems.add(_lastFullAgeHours < 0
					? "<b>No successful FULL backup</b> was found in the backup history."
					: "<b>The last successful FULL backup is " + _lastFullAgeHours + " hours old</b> (threshold " + fullThresholdHours + " hours), it ended " + fmt(_lastFullTime) + ".");
		}
		if ("FAILED".equalsIgnoreCase(_lastFinStatus))
		{
			_problems.add("<b>The latest backup FAILED</b> (" + fmt(_lastFinTime) + ")" + (StringUtil.hasValue(_lastFinError) ? ": " + esc(_lastFinError) : ""));
		}
	}

	private static Integer toInteger(String str)
	{
		try { return StringUtil.hasValue(str) ? Integer.valueOf(str.trim()) : null; }
		catch (NumberFormatException ex) { return null; }
	}

	private static String fmt(Timestamp ts)
	{
		if (ts == null)
			return "-";
		String s = ts.toString();
		int dot = s.lastIndexOf('.');
		return dot > 0 ? s.substring(0, dot) : s;
	}

	private static String esc(String str)
	{
		if (str == null)
			return "";
		return str.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
	}
}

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

import com.dbxtune.cloud.CloudBackupHistory.AccessStatus;
import com.dbxtune.cm.cloud.CmCloudBackups;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.gui.ResultSetTableModel.TableStringRenderer;
import com.dbxtune.pcs.CloudBackupHistoryExtractor;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.StringUtil;

/**
 * Backup history of a managed cloud database (GCP Cloud SQL), from the tables {@link CloudBackupHistoryExtractor} writes.
 * <ul>
 *   <li>Postgres and MySQL: its own section, always shown. On-prem it says why there is no history (the DBMS keeps no backup catalog).</li>
 *   <li>SQL Server: part of the msdb 'Backup History' section, only for a cloud instance (see SqlServerBackupHistory).</li>
 * </ul>
 * Not able to read the history (missing IAM role): says what to grant, as a WARNING.
 */
public class CloudBackupHistory
extends ReportEntryAbstract
{
	/** What the recording holds */
	private enum State { NOT_EXTRACTED, ON_PREM, CLOUD }

	private final String _dbmsName;

	private State               _state = State.NOT_EXTRACTED;
	private ResultSetTableModel _statusRstm;
	private ResultSetTableModel _configRstm;
	private ResultSetTableModel _runsRstm;

	// From the status/config/runs tables
	private String    _accessStatus  = "";
	private String    _instance      = "";
	private Timestamp _extractTime;
	private Timestamp _lastOkTime;
	private String    _lastOkType    = "";
	private long      _lastOkDurSec  = -1;
	private int       _lastOkAgeHours = -1;
	private String    _lastFinStatus = "";
	private Timestamp _lastFinTime;
	private String    _lastFinError  = "";
	private int       _failedCount   = 0;
	private Integer   _backupsEnabled;
	private Integer   _pitrEnabled;

	private final List<String> _problems = new ArrayList<>(); // WARNING level, HTML

	/**
	 * @param reportingInstance  The report
	 * @param dbmsName           Used in the on-prem text, for example "Postgres"
	 */
	public CloudBackupHistory(DailySummaryReportAbstract reportingInstance, String dbmsName)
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
		return "Backup History (Cloud)";
	}

	/** The recording has cloud backup data (it is a managed cloud instance). Used by SqlServerBackupHistory */
	public boolean isCloud()
	{
		return _state == State.CLOUD;
	}

	@Override
	public IssueLevel getIssueLevel()
	{
		if (_state != State.CLOUD)
			return IssueLevel.NONE;
		if ( ! _problems.isEmpty() )
			return IssueLevel.WARNING;
		if (Integer.valueOf(0).equals(_pitrEnabled))
			return IssueLevel.FYI;
		return IssueLevel.NONE;
	}

	@Override
	public String getIssueReason()
	{
		if (_state != State.CLOUD)
			return "";
		if (AccessStatus.NO_ACCESS.name().equals(_accessStatus))
			return "cannot read the cloud backup history (missing IAM role)";
		if ( ! AccessStatus.OK.name().equals(_accessStatus) )
			return "cannot read the cloud backup history (" + _accessStatus + ")";
		if (Integer.valueOf(0).equals(_backupsEnabled))
			return "automated backups are disabled";
		if (_lastOkAgeHours < 0)
			return "no successful backup found";
		if ("FAILED".equalsIgnoreCase(_lastFinStatus))
			return "the latest backup FAILED";
		if ( ! _problems.isEmpty() )
			return "the last successful backup is " + _lastOkAgeHours + " hours old";
		if (Integer.valueOf(0).equals(_pitrEnabled))
			return "point in time recovery is off";
		return "";
	}

	@Override
	public String getLlmDigest()
	{
		if (_state != State.CLOUD)
			return null;
		return "access: " + _accessStatus
				+ "\nlast successful backup age hours: " + _lastOkAgeHours
				+ "\nlatest finished backup status: " + _lastFinStatus
				+ "\nfailed backups in period: " + _failedCount
				+ "\nbackups enabled: " + _backupsEnabled + ", pitr enabled: " + _pitrEnabled;
	}

	@Override
	public void writeMessageText(Writer sb, MessageType messageType)
	throws IOException
	{
		int days = Configuration.getCombinedConfiguration().getIntProperty(CloudBackupHistoryExtractor.PROPKEY_historyDays, CloudBackupHistoryExtractor.DEFAULT_historyDays);

		if (_state == State.ON_PREM)
		{
			sb.append("<p>The backup history is <b>not available</b> for an on-prem " + _dbmsName + ": " + _dbmsName + " keeps no backup catalog in the database.<br>\n");
			sb.append("It is shown for managed cloud databases (GCP Cloud SQL), where it is read from the cloud provider's API.</p>\n");
			return;
		}
		if (_state == State.NOT_EXTRACTED)
		{
			sb.append("<p>No backup history in this recording: it is extracted at midnight, and before a manually created report when the collector is running.<br>\n");
			sb.append("Older recordings (made before this was added) have none. The reason can probably be found in the collector's errorlog.</p>\n");
			return;
		}

		//------------------------------------
		// Cloud
		//------------------------------------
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
			sb.append("Failed backups in the period: " + (_failedCount > 0 ? "<b style='color:red;'>" + _failedCount + "</b>" : "0") + ".</p>\n");
		}

		// Configuration
		if (_configRstm != null && ! _configRstm.isEmpty())
		{
			sb.append("<p>Backup configuration:</p>\n");
			sb.append(toHtmlTable(_configRstm));
			if (Integer.valueOf(0).equals(_pitrEnabled))
				sb.append("<p><i>Point in time recovery is off: the instance can only be restored to a backup, not to a point in time.</i></p>\n");
		}

		// Runs
		sb.append("<p>Backups of the last " + days + " days (" + (_runsRstm == null ? 0 : _runsRstm.getRowCount()) + "), newest first. "
				+ "Change the number of days with property: <code>" + CloudBackupHistoryExtractor.PROPKEY_historyDays + " = ##</code></p>\n");
		if (_runsRstm != null && ! _runsRstm.isEmpty())
			sb.append(_runsRstm.toHtmlTableString("sortable", true, true, null, _runsRenderer));

		sb.append("<p><i>The alarm for an old backup is set with <code>" + CmCloudBackups.PROPKEY_alarm_LastBackupAgeInHours + " = ##</code> (hours, default " + CmCloudBackups.DEFAULT_alarm_LastBackupAgeInHours + "). "
				+ "This report uses the same number.</i></p>\n");
	}

	/** FAILED rows in red */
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
			return super.tagTrAttr(rstm, row);
		}
	};

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String schema = CloudBackupHistoryExtractor.PCS_SCHEMA_NAME;

		if ( ! DbUtils.checkIfTableExistsNoThrow(conn, null, schema, CloudBackupHistoryExtractor.TAB_STATUS) )
		{
			_state = State.NOT_EXTRACTED;
			return;
		}

		_statusRstm = executeQuery(conn, "select * from [" + schema + "].[" + CloudBackupHistoryExtractor.TAB_STATUS + "]", true, "CloudBackupStatus");
		if (_statusRstm == null || _statusRstm.isEmpty())
		{
			_state = State.NOT_EXTRACTED;
			return;
		}

		_accessStatus = _statusRstm.getValueAsString(0, "access_status", true, "");
		if (CloudBackupHistoryExtractor.STATUS_ON_PREM.equals(_accessStatus))
		{
			_state = State.ON_PREM;
			return;
		}

		_state       = State.CLOUD;
		_instance    = _statusRstm.getValueAsString(0, "project_id", true, "") + ":" + _statusRstm.getValueAsString(0, "instance_id", true, "");
		_extractTime = _statusRstm.getValueAsTimestamp(0, "extract_time", true, null);

		if ( ! AccessStatus.OK.name().equals(_accessStatus) )
		{
			String principal  = _statusRstm.getValueAsString(0, "principal",           true, "");
			String permission = _statusRstm.getValueAsString(0, "required_permission", true, "");
			String role       = _statusRstm.getValueAsString(0, "required_role",       true, "");
			String message    = _statusRstm.getValueAsString(0, "message",             true, "");
			String project    = _statusRstm.getValueAsString(0, "project_id",          true, "<PROJECT_ID>");

			if (AccessStatus.NO_ACCESS.name().equals(_accessStatus))
			{
				String who = StringUtil.hasValue(principal) ? "<code>" + esc(principal) + "</code>" : "the collector's GCP account";
				String member = StringUtil.hasValue(principal) ? "serviceAccount:" + principal : "serviceAccount:&lt;SA_EMAIL&gt;";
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

		// Config
		_configRstm = executeQuery(conn, "select * from [" + schema + "].[" + CloudBackupHistoryExtractor.TAB_CONFIG + "]", true, "CloudBackupConfig");
		if (_configRstm != null && ! _configRstm.isEmpty())
		{
			_backupsEnabled = toInteger(_configRstm.getValueAsString(0, "backups_enabled", true, ""));
			_pitrEnabled    = toInteger(_configRstm.getValueAsString(0, "pitr_enabled",    true, ""));

			// MySQL only (binary log = point in time recovery)
			if (StringUtil.isNullOrBlank(_configRstm.getValueAsString(0, "binary_log_enabled", true, "")))
				_configRstm.removeColumnNoCase("binary_log_enabled");
		}

		// Runs (newest first)
		_runsRstm = executeQuery(conn, ""
				+ "select [status], [backup_type], [backup_kind], [start_time], [end_time], [duration_sec], [location], [error_code], [error_message], [description], [window_start_time], [id] \n"
				+ "from [" + schema + "].[" + CloudBackupHistoryExtractor.TAB_RUNS + "] \n"
				+ "order by [enqueued_time] desc", true, "CloudBackupRuns");
		if (_runsRstm != null)
		{
			for (int r = 0; r < _runsRstm.getRowCount(); r++)
			{
				String    status = _runsRstm.getValueAsString   (r, "status",     true, "");
				Timestamp end    = _runsRstm.getValueAsTimestamp(r, "end_time",   true, null);
				Timestamp start  = _runsRstm.getValueAsTimestamp(r, "start_time", true, null);
				Timestamp when   = end != null ? end : start;
				if (when == null)
					continue;

				if ("FAILED".equalsIgnoreCase(status))
					_failedCount++;

				if ("SUCCESSFUL".equalsIgnoreCase(status) && (_lastOkTime == null || when.after(_lastOkTime)))
				{
					_lastOkTime   = when;
					_lastOkType   = _runsRstm.getValueAsString (r, "backup_type", true, "");
					_lastOkDurSec = _runsRstm.getValueAsLong   (r, "duration_sec", true, -1L);
				}
				if (("SUCCESSFUL".equalsIgnoreCase(status) || "FAILED".equalsIgnoreCase(status)) && (_lastFinTime == null || when.after(_lastFinTime)))
				{
					_lastFinTime   = when;
					_lastFinStatus = status;
					_lastFinError  = _runsRstm.getValueAsString(r, "error_message", true, "");
				}
			}
		}

		long refTime = _extractTime != null ? _extractTime.getTime() : System.currentTimeMillis();
		_lastOkAgeHours = _lastOkTime == null ? -1 : (int) Math.max(0, (refTime - _lastOkTime.getTime()) / 3_600_000L);

		// Problems: the same rules as the CmCloudBackups alarms
		int thresholdHours = Configuration.getCombinedConfiguration().getIntProperty(CmCloudBackups.PROPKEY_alarm_LastBackupAgeInHours, CmCloudBackups.DEFAULT_alarm_LastBackupAgeInHours);
		if (Integer.valueOf(0).equals(_backupsEnabled))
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

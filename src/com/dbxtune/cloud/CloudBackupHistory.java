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
package com.dbxtune.cloud;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;

/**
 * Backup history and backup configuration of a managed cloud database instance, read from the cloud provider's
 * control plane (GCP Cloud SQL Admin API today; AWS RDS / Azure later).
 * <p>
 * Managed cloud databases keep no backup catalog inside the database, so this is the only place the history exists.
 * When the read fails (typically a missing IAM permission) {@link #getAccessStatus()} says why, and the runs list is empty.
 */
public class CloudBackupHistory
{
	public enum AccessStatus
	{
		/** The backup runs were read */
		OK,
		/** HTTP 401/403: the account lacks the permission ({@link #getRequiredPermission()}, {@link #getRequiredRole()}) */
		NO_ACCESS,
		/** HTTP 404: no such project/instance */
		NOT_FOUND,
		/** Anything else (network, 5xx, parse error) */
		ERROR,
		/** The cloud provider is not (yet) supported */
		NOT_SUPPORTED
	}

	/** One backup (GCP: a BackupRun) */
	public static class BackupRun
	{
		private String    _id;
		private String    _type;          // AUTOMATED, ON_DEMAND
		private String    _backupKind;    // SNAPSHOT, PHYSICAL
		private String    _status;        // SUCCESSFUL, FAILED, RUNNING, ENQUEUED, OVERDUE, SKIPPED, DELETED, ...
		private Timestamp _enqueuedTime;
		private Timestamp _windowStartTime;
		private Timestamp _startTime;
		private Timestamp _endTime;
		private String    _location;
		private String    _description;
		private String    _errorCode;
		private String    _errorMessage;

		public String    getId()              { return _id; }
		public String    getType()            { return _type; }
		public String    getBackupKind()      { return _backupKind; }
		public String    getStatus()          { return _status; }
		public Timestamp getEnqueuedTime()    { return _enqueuedTime; }
		public Timestamp getWindowStartTime() { return _windowStartTime; }
		public Timestamp getStartTime()       { return _startTime; }
		public Timestamp getEndTime()         { return _endTime; }
		public String    getLocation()        { return _location; }
		public String    getDescription()     { return _description; }
		public String    getErrorCode()       { return _errorCode; }
		public String    getErrorMessage()    { return _errorMessage; }

		public void setId             (String    v) { _id              = v; }
		public void setType           (String    v) { _type            = v; }
		public void setBackupKind     (String    v) { _backupKind      = v; }
		public void setStatus         (String    v) { _status          = v; }
		public void setEnqueuedTime   (Timestamp v) { _enqueuedTime    = v; }
		public void setWindowStartTime(Timestamp v) { _windowStartTime = v; }
		public void setStartTime      (Timestamp v) { _startTime       = v; }
		public void setEndTime        (Timestamp v) { _endTime         = v; }
		public void setLocation       (String    v) { _location        = v; }
		public void setDescription    (String    v) { _description     = v; }
		public void setErrorCode      (String    v) { _errorCode       = v; }
		public void setErrorMessage   (String    v) { _errorMessage    = v; }

		public boolean isSuccessful() { return "SUCCESSFUL".equalsIgnoreCase(_status); }
		public boolean isFailed()     { return "FAILED"    .equalsIgnoreCase(_status); }

		/** Duration in seconds, or -1 if not finished */
		public long getDurationSec()
		{
			if (_startTime == null || _endTime == null)
				return -1;
			return Math.max(0, (_endTime.getTime() - _startTime.getTime()) / 1000);
		}

		/** The time used for "when": end, else start, else enqueued */
		public Timestamp getTime()
		{
			if (_endTime   != null) return _endTime;
			if (_startTime != null) return _startTime;
			return _enqueuedTime;
		}
	}

	private CloudProvider   _provider;
	private String          _projectId          = "";
	private String          _instanceId         = "";
	private String          _principal          = "";
	private Timestamp       _fetchTime          = new Timestamp(System.currentTimeMillis());

	private AccessStatus    _accessStatus       = AccessStatus.OK;
	private int             _httpStatus         = 0;
	private String          _message            = "";
	private String          _requiredPermission = "";
	private String          _requiredRole       = "";

	// Backup configuration (null = not known, for example the instance read failed)
	private Boolean         _backupsEnabled;
	private String          _backupStartTime;               // "HH:MM" UTC
	private String          _backupLocation;
	private Integer         _retainedBackups;
	private String          _retentionUnit;
	private Boolean         _pitrEnabled;
	private Integer         _transactionLogRetentionDays;
	private Boolean         _binaryLogEnabled;              // MySQL point in time recovery
	private String          _configMessage      = "";       // why the configuration is not known

	private List<BackupRun> _runs               = new ArrayList<>();

	public CloudBackupHistory(CloudProvider provider, String projectId, String instanceId)
	{
		_provider   = provider;
		_projectId  = projectId  != null ? projectId  : "";
		_instanceId = instanceId != null ? instanceId : "";
	}

	public CloudProvider   getProvider()                    { return _provider; }
	public String          getProjectId()                   { return _projectId; }
	public String          getInstanceId()                  { return _instanceId; }
	public String          getPrincipal()                   { return _principal; }
	public Timestamp       getFetchTime()                   { return _fetchTime; }
	public AccessStatus    getAccessStatus()                { return _accessStatus; }
	public int             getHttpStatus()                  { return _httpStatus; }
	public String          getMessage()                     { return _message; }
	public String          getRequiredPermission()          { return _requiredPermission; }
	public String          getRequiredRole()                { return _requiredRole; }
	public Boolean         getBackupsEnabled()              { return _backupsEnabled; }
	public String          getBackupStartTime()             { return _backupStartTime; }
	public String          getBackupLocation()              { return _backupLocation; }
	public Integer         getRetainedBackups()             { return _retainedBackups; }
	public String          getRetentionUnit()               { return _retentionUnit; }
	public Boolean         getPitrEnabled()                 { return _pitrEnabled; }
	public Integer         getTransactionLogRetentionDays() { return _transactionLogRetentionDays; }
	public Boolean         getBinaryLogEnabled()            { return _binaryLogEnabled; }
	public String          getConfigMessage()               { return _configMessage; }
	public List<BackupRun> getRuns()                        { return _runs; }

	public void setPrincipal                  (String       v) { _principal                   = v != null ? v : ""; }
	public void setBackupsEnabled             (Boolean      v) { _backupsEnabled              = v; }
	public void setBackupStartTime            (String       v) { _backupStartTime             = v; }
	public void setBackupLocation             (String       v) { _backupLocation              = v; }
	public void setRetainedBackups            (Integer      v) { _retainedBackups             = v; }
	public void setRetentionUnit              (String       v) { _retentionUnit               = v; }
	public void setPitrEnabled                (Boolean      v) { _pitrEnabled                 = v; }
	public void setTransactionLogRetentionDays(Integer      v) { _transactionLogRetentionDays = v; }
	public void setBinaryLogEnabled           (Boolean      v) { _binaryLogEnabled            = v; }
	public void setConfigMessage              (String       v) { _configMessage               = v != null ? v : ""; }

	/** Set the outcome of the read */
	public void setAccess(AccessStatus status, int httpStatus, String message, String requiredPermission, String requiredRole)
	{
		_accessStatus       = status;
		_httpStatus         = httpStatus;
		_message            = message            != null ? message            : "";
		_requiredPermission = requiredPermission != null ? requiredPermission : "";
		_requiredRole       = requiredRole       != null ? requiredRole       : "";
	}

	public boolean isOk()       { return _accessStatus == AccessStatus.OK; }
	public boolean isNoAccess() { return _accessStatus == AccessStatus.NO_ACCESS; }

	/** Newest SUCCESSFUL backup, or null */
	public BackupRun getLastSuccessful()
	{
		BackupRun last = null;
		for (BackupRun r : _runs)
		{
			if (r.isSuccessful() && r.getTime() != null && (last == null || r.getTime().after(last.getTime())))
				last = r;
		}
		return last;
	}

	/** Newest backup that has ended (SUCCESSFUL or FAILED), or null. Used for "did the latest backup fail?" */
	public BackupRun getLastFinished()
	{
		BackupRun last = null;
		for (BackupRun r : _runs)
		{
			if ((r.isSuccessful() || r.isFailed()) && r.getTime() != null && (last == null || r.getTime().after(last.getTime())))
				last = r;
		}
		return last;
	}

	/** Hours since the newest successful backup ended, or -1 if none was found */
	public int getLastSuccessfulAgeInHours()
	{
		BackupRun last = getLastSuccessful();
		if (last == null)
			return -1;
		return (int) Math.max(0, (_fetchTime.getTime() - last.getTime().getTime()) / 3_600_000L);
	}

	/** Number of FAILED backups that ended in the last <code>hours</code> hours */
	public int getFailedCount(int hours)
	{
		long since = _fetchTime.getTime() - hours * 3_600_000L;
		int cnt = 0;
		for (BackupRun r : _runs)
		{
			if (r.isFailed() && r.getTime() != null && r.getTime().getTime() >= since)
				cnt++;
		}
		return cnt;
	}

	/** Instance as written in messages: <code>project:instance</code> */
	public String getInstanceDisplayName()
	{
		return _projectId + ":" + _instanceId;
	}

	@Override
	public String toString()
	{
		return "CloudBackupHistory[" + _provider + " " + getInstanceDisplayName() + ", access=" + _accessStatus
				+ (_httpStatus > 0 ? ", http=" + _httpStatus : "") + ", runs=" + _runs.size()
				+ ", lastSuccessfulAgeHours=" + getLastSuccessfulAgeInHours() + "]";
	}
}

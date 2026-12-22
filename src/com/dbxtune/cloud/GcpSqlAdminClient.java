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

import java.lang.invoke.MethodHandles;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.backup.BackupCatalog;
import com.dbxtune.backup.BackupCatalog.AccessStatus;
import com.dbxtune.backup.BackupCatalog.BackupRun;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads the backup history (BackupRuns) and the backup configuration of a GCP Cloud SQL instance (Postgres, MySQL and SQL Server)
 * from the Cloud SQL Admin API.
 * <p>
 * Needs <code>cloudsql.backupRuns.list</code> and <code>cloudsql.instances.get</code>, both in <code>roles/cloudsql.viewer</code>.
 * A missing permission is not thrown: it is returned as {@link AccessStatus#NO_ACCESS} so the caller (DSR, CM) can say what to grant.
 */
public class GcpSqlAdminClient
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static final String SQLADMIN_BASE_URL = "https://sqladmin.googleapis.com/v1/projects/";

	public static final String REQUIRED_PERMISSION_RUNS     = "cloudsql.backupRuns.list";
	public static final String REQUIRED_PERMISSION_INSTANCE = "cloudsql.instances.get";
	public static final String REQUIRED_ROLE                = "roles/cloudsql.viewer";

	private static final int PAGE_SIZE = 100;

	private final CloudConfig          _config;
	private final GcpCredentialsHelper _credentialsHelper;
	private final GcpHttpClient        _httpClient;

	public GcpSqlAdminClient(CloudConfig config, GcpCredentialsHelper credentialsHelper)
	{
		this(config, credentialsHelper, new GcpHttpClient(Duration.ofSeconds(10)));
	}

	GcpSqlAdminClient(CloudConfig config, GcpCredentialsHelper credentialsHelper, GcpHttpClient httpClient)
	{
		_config            = config;
		_credentialsHelper = credentialsHelper;
		_httpClient        = httpClient;
	}

	/**
	 * Read the backup configuration and the backups of the last <code>sinceDays</code> days (newest first).
	 *
	 * @param sinceDays  Stop paging when the backups are older than this (they come newest first)
	 * @param maxPages   Max number of pages (of 100 backups) to read; a guard for instances with very many on-demand backups
	 * @return Never null; see {@link BackupCatalog#getAccessStatus()}
	 */
	public BackupCatalog fetchBackupHistory(int sinceDays, int maxPages)
	{
		String project  = _config.getProjectId();
		String instance = _config.getInstanceId();

		BackupCatalog hist = new BackupCatalog(CloudProvider.GCP.getCode(), project, instance);
		hist.setPrincipal(GcpCredentialsHelper.detectPrincipalFromFile(_config.getCredentialsFile()));

		String token;
		try
		{
			token = _credentialsHelper.getAccessToken();
		}
		catch (Exception ex)
		{
			hist.setAccess(AccessStatus.ERROR, 0, "Could not get a GCP access token: " + ex.getMessage(), "", "");
			return hist;
		}

		String instanceUrl = SQLADMIN_BASE_URL + encode(project) + "/instances/" + encode(instance);

		//----------------------------------------
		// Backup runs (decides the access status)
		//----------------------------------------
		long   cutoffMs  = System.currentTimeMillis() - Math.max(1, sinceDays) * 24L * 3_600_000L;
		String pageToken = "";
		for (int page = 0; page < Math.max(1, maxPages); page++)
		{
			String url = instanceUrl + "/backupRuns?maxResults=" + PAGE_SIZE + (StringUtil.hasValue(pageToken) ? "&pageToken=" + encode(pageToken) : "");
			try
			{
				GcpHttpClient.Response resp = _httpClient.get(url, token, Duration.ofSeconds(20));
				if (resp.statusCode() != 200)
				{
					setAccessFromError(hist, resp, REQUIRED_PERMISSION_RUNS);
					return hist; // no point in reading the config: the section shows the access problem
				}

				JsonNode root = MAPPER.readTree(resp.body());
				boolean reachedCutoff = false;
				for (JsonNode item : root.path("items"))
				{
					BackupRun run = parseBackupRun(item);
					if (run.getTime() != null && run.getTime().getTime() < cutoffMs)
					{
						reachedCutoff = true;
						continue;
					}
					hist.getRuns().add(run);
				}

				pageToken = root.path("nextPageToken").asText("");
				if (reachedCutoff || StringUtil.isNullOrBlank(pageToken))
					break;
			}
			catch (Exception ex)
			{
				hist.setAccess(AccessStatus.ERROR, 0, "Reading the Cloud SQL backup runs failed: " + ex, REQUIRED_PERMISSION_RUNS, REQUIRED_ROLE);
				return hist;
			}
		}

		//----------------------------------------
		// Backup configuration (optional: the runs are what matters)
		//----------------------------------------
		try
		{
			GcpHttpClient.Response resp = _httpClient.get(instanceUrl, token, Duration.ofSeconds(15));
			if (resp.statusCode() == 200)
			{
				parseBackupConfiguration(hist, MAPPER.readTree(resp.body()));
			}
			else
			{
				hist.setConfigMessage("HTTP " + resp.statusCode() + " reading the instance (needs " + REQUIRED_PERMISSION_INSTANCE + "): " + getErrorMessage(resp.body()));
			}
		}
		catch (Exception ex)
		{
			hist.setConfigMessage("Reading the instance failed: " + ex);
		}

		return hist;
	}

	/** Package-private for tests */
	static BackupRun parseBackupRun(JsonNode item)
	{
		BackupRun r = new BackupRun();
		r.setId             (item.path("id")             .asText(""));
		r.setType           (item.path("type")           .asText(""));
		r.setBackupKind     (item.path("backupKind")     .asText(""));
		r.setStatus         (item.path("status")         .asText(""));
		r.setEnqueuedTime   (parseTime(item.path("enqueuedTime")   .asText("")));
		r.setWindowStartTime(parseTime(item.path("windowStartTime").asText("")));
		r.setStartTime      (parseTime(item.path("startTime")      .asText("")));
		r.setEndTime        (parseTime(item.path("endTime")        .asText("")));
		r.setLocation       (item.path("location")       .asText(""));
		r.setDescription    (item.path("description")    .asText(""));

		JsonNode err = item.path("error");
		if ( ! err.isMissingNode() )
		{
			r.setErrorCode   (err.path("code")   .asText(""));
			r.setErrorMessage(err.path("message").asText(""));
		}
		return r;
	}

	/** Package-private for tests */
	static void parseBackupConfiguration(BackupCatalog hist, JsonNode instanceRoot)
	{
		JsonNode bc = instanceRoot.path("settings").path("backupConfiguration");
		if (bc.isMissingNode())
		{
			hist.setConfigMessage("The instance has no backupConfiguration.");
			return;
		}

		hist.setBackupsEnabled (bc.path("enabled").asBoolean(false));
		hist.setBackupStartTime(bc.path("startTime").asText(""));
		hist.setBackupLocation (bc.path("location") .asText(""));
		// MySQL: point in time recovery is the binary log ('binaryLogEnabled'), Postgres/SQL Server: 'pointInTimeRecoveryEnabled'
		boolean binlog = bc.path("binaryLogEnabled").asBoolean(false);
		hist.setPitrEnabled    (bc.path("pointInTimeRecoveryEnabled").asBoolean(false) || binlog);
		if (bc.has("binaryLogEnabled"))
			hist.setBinaryLogEnabled(binlog);
		if (bc.has("transactionLogRetentionDays"))
			hist.setTransactionLogRetentionDays(bc.path("transactionLogRetentionDays").asInt());

		JsonNode rs = bc.path("backupRetentionSettings");
		if ( ! rs.isMissingNode() )
		{
			if (rs.has("retainedBackups"))
				hist.setRetainedBackups(rs.path("retainedBackups").asInt());
			hist.setRetentionUnit(rs.path("retentionUnit").asText(""));
		}
	}

	/** Map a non-200 answer to an access status. Package-private for tests */
	static void setAccessFromError(BackupCatalog hist, GcpHttpClient.Response resp, String permission)
	{
		int    code = resp.statusCode();
		String msg  = getErrorMessage(resp.body());

		if (code == 401 || code == 403)
		{
			hist.setAccess(AccessStatus.NO_ACCESS, code, msg, permission, REQUIRED_ROLE);
			_logger.warn("Cloud SQL backup history: no access to '" + hist.getInstanceDisplayName() + "' (HTTP " + code + ": " + msg + "). "
					+ "Grant '" + REQUIRED_ROLE + "' (permission '" + permission + "') to "
					+ (StringUtil.hasValue(hist.getPrincipal()) ? "'" + hist.getPrincipal() + "'" : "the collector's GCP account")
					+ " on project '" + hist.getProjectId() + "'.");
		}
		else if (code == 404)
		{
			hist.setAccess(AccessStatus.NOT_FOUND, code, msg, "", "");
		}
		else
		{
			hist.setAccess(AccessStatus.ERROR, code, msg, permission, REQUIRED_ROLE);
		}
	}

	/** The 'error.message' of a Google API error body, else the body itself (cut) */
	static String getErrorMessage(String body)
	{
		if (StringUtil.isNullOrBlank(body))
			return "";
		try
		{
			JsonNode err = MAPPER.readTree(body).path("error");
			if (err.isObject())
			{
				String m = err.path("message").asText("");
				String s = err.path("status") .asText("");
				if (StringUtil.hasValue(m))
					return StringUtil.hasValue(s) ? (s + ": " + m) : m;
			}
			if (err.isTextual())
				return err.asText();
		}
		catch (Exception ignore) {}

		return body.length() > 300 ? body.substring(0, 300) + "..." : body;
	}

	/** RFC 3339 time ("2026-12-20T02:13:45.123Z") to a Timestamp, null if blank or unparsable */
	static Timestamp parseTime(String str)
	{
		if (StringUtil.isNullOrBlank(str))
			return null;
		try
		{
			return Timestamp.from(OffsetDateTime.parse(str).toInstant());
		}
		catch (Exception ex)
		{
			return null;
		}
	}

	private static String encode(String s)
	{
		return URLEncoder.encode(s != null ? s : "", StandardCharsets.UTF_8);
	}
}

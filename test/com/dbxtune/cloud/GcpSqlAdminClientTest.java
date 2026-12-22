/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 ******************************************************************************/
package com.dbxtune.cloud;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.dbxtune.backup.BackupCatalog;
import com.dbxtune.backup.BackupCatalog.AccessStatus;

/**
 * Cloud SQL Admin API backup history (GcpSqlAdminClient + BackupCatalog), with a mocked HTTP client.
 * Run: java -cp ... com.dbxtune.cloud.GcpSqlAdminClientTest
 */
public class GcpSqlAdminClientTest
{
	private static void assertEquals(Object expected, Object actual, String what)
	{
		if (!Objects.equals(expected, actual))
			throw new AssertionError(what + ": expected <" + expected + "> but was <" + actual + ">");
	}

	private static void assertTrue(boolean cond, String what)
	{
		if (!cond)
			throw new AssertionError(what);
	}

	private static GcpCredentialsHelper stubCreds()
	{
		return new GcpCredentialsHelper("")
		{
			@Override
			public synchronized String getAccessToken()
			{
				return "fake-oauth-token";
			}
		};
	}

	private static CloudConfig config()
	{
		CloudConfig cfg = new CloudConfig();
		cfg.setProjectId("my-proj");
		cfg.setInstanceId("pg-orders-01");
		return cfg;
	}

	private static String run(String id, String status, Instant start, Instant end, String type, String error)
	{
		return "{ \"kind\":\"sql#backupRun\", \"id\":\"" + id + "\", \"status\":\"" + status + "\", \"type\":\"" + type + "\", \"backupKind\":\"SNAPSHOT\""
				+ ", \"enqueuedTime\":\"" + start + "\", \"startTime\":\"" + start + "\""
				+ (end != null ? ", \"endTime\":\"" + end + "\"" : "")
				+ ", \"windowStartTime\":\"" + start + "\", \"location\":\"eu\""
				+ (error != null ? ", \"error\":{\"kind\":\"sql#operationError\",\"code\":\"BACKUP_FAILED\",\"message\":\"" + error + "\"}" : "")
				+ " }";
	}

	/** OK: two pages, the second has a backup older than 'sinceDays' (paging stops), config read */
	public void testOkPagingAndConfig() throws Exception
	{
		Instant now = Instant.now();
		Instant h3  = now.minusSeconds(3 * 3600);
		Instant h27 = now.minusSeconds(27 * 3600);
		Instant d40 = now.minusSeconds(40L * 24 * 3600);

		String page1 = "{ \"items\": [ " 
				+ run("3", "FAILED",     h3,  h3.plusSeconds(60),   "AUTOMATED", "disk full") + ","
				+ run("2", "SUCCESSFUL", h27, h27.plusSeconds(200), "AUTOMATED", null)
				+ " ], \"nextPageToken\": \"tok-2\" }";
		String page2 = "{ \"items\": [ "
				+ run("1", "SUCCESSFUL", d40, d40.plusSeconds(100), "ON_DEMAND", null)
				+ " ], \"nextPageToken\": \"tok-3\" }";
		String instance = "{ \"settings\": { \"backupConfiguration\": { \"enabled\": true, \"startTime\": \"02:00\", \"pointInTimeRecoveryEnabled\": false, "
				+ "\"transactionLogRetentionDays\": 7, \"backupRetentionSettings\": { \"retentionUnit\": \"COUNT\", \"retainedBackups\": 7 } } } }";

		List<String> urls = new ArrayList<>();
		GcpHttpClient http = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			urls.add(url);
			assertEquals("fake-oauth-token", token, "bearer token");
			if (url.contains("/backupRuns") && url.contains("pageToken=tok-2")) return new GcpHttpClient.Response(200, page2);
			if (url.contains("/backupRuns"))                                   return new GcpHttpClient.Response(200, page1);
			if (url.endsWith("/instances/pg-orders-01"))                       return new GcpHttpClient.Response(200, instance);
			return new GcpHttpClient.Response(500, "unexpected " + url);
		});

		BackupCatalog hist = new GcpSqlAdminClient(config(), stubCreds(), http).fetchBackupHistory(30, 20);

		assertEquals(AccessStatus.OK, hist.getAccessStatus(), "access");
		assertEquals(3, urls.size(), "calls: page1, page2 (cut-off reached, no page3), instance");
		assertTrue(urls.get(0).startsWith("https://sqladmin.googleapis.com/v1/projects/my-proj/instances/pg-orders-01/backupRuns?maxResults="), "runs url: " + urls.get(0));
		assertEquals(2, hist.getRuns().size(), "runs within 30 days");
		assertEquals("2", hist.getLastSuccessful().getId(), "last successful");
		assertEquals("3", hist.getLastFinished().getId(), "last finished");
		assertEquals("disk full", hist.getLastFinished().getErrorMessage(), "error message");
		assertEquals(26, hist.getLastSuccessfulAgeInHours(), "age (ended 27h - 200s ago = 26.9h, whole hours)");
		assertEquals(1, hist.getFailedCount(24), "failed last 24h");
		assertEquals(200L, hist.getRuns().get(1).getDurationSec(), "duration");
		assertEquals(Boolean.TRUE,  hist.getBackupsEnabled(), "enabled");
		assertEquals(Boolean.FALSE, hist.getPitrEnabled(), "pitr");
		assertEquals(Integer.valueOf(7), hist.getRetainedBackups(), "retained");
		assertEquals("02:00", hist.getBackupStartTime(), "start time");
	}

	/** 403 on backupRuns: NO_ACCESS with the role to grant; the instance is not read */
	public void testNoAccess() throws Exception
	{
		List<String> urls = new ArrayList<>();
		GcpHttpClient http = GcpHttpClient.forTesting((method, url, token, body, timeout) -> {
			urls.add(url);
			return new GcpHttpClient.Response(403, "{ \"error\": { \"code\": 403, \"message\": \"The client is not authorized to make this request.\", \"status\": \"PERMISSION_DENIED\" } }");
		});

		BackupCatalog hist = new GcpSqlAdminClient(config(), stubCreds(), http).fetchBackupHistory(30, 20);

		assertEquals(AccessStatus.NO_ACCESS, hist.getAccessStatus(), "access");
		assertEquals(403, hist.getHttpStatus(), "http");
		assertEquals("roles/cloudsql.viewer", hist.getRequiredRole(), "role");
		assertEquals("cloudsql.backupRuns.list", hist.getRequiredPermission(), "permission");
		assertEquals("PERMISSION_DENIED: The client is not authorized to make this request.", hist.getMessage(), "message");
		assertEquals(1, urls.size(), "only one call");
		assertEquals(-1, hist.getLastSuccessfulAgeInHours(), "no age");
	}

	/** 404 / 500 / token failure */
	public void testOtherErrors() throws Exception
	{
		GcpHttpClient h404 = GcpHttpClient.forTesting((m, u, t, b, to) -> new GcpHttpClient.Response(404, "{\"error\":{\"message\":\"The Cloud SQL instance does not exist.\"}}"));
		assertEquals(AccessStatus.NOT_FOUND, new GcpSqlAdminClient(config(), stubCreds(), h404).fetchBackupHistory(2, 1).getAccessStatus(), "404");

		GcpHttpClient h500 = GcpHttpClient.forTesting((m, u, t, b, to) -> new GcpHttpClient.Response(503, "backend down"));
		BackupCatalog hist = new GcpSqlAdminClient(config(), stubCreds(), h500).fetchBackupHistory(2, 1);
		assertEquals(AccessStatus.ERROR, hist.getAccessStatus(), "503");
		assertEquals("backend down", hist.getMessage(), "503 message");

		GcpHttpClient hEx = GcpHttpClient.forTesting((m, u, t, b, to) -> { throw new java.net.ConnectException("Network is unreachable"); });
		assertEquals(AccessStatus.ERROR, new GcpSqlAdminClient(config(), stubCreds(), hEx).fetchBackupHistory(2, 1).getAccessStatus(), "network");

		GcpCredentialsHelper badCreds = new GcpCredentialsHelper("") { @Override public synchronized String getAccessToken() throws java.io.IOException { throw new java.io.IOException("no ADC"); } };
		hist = new GcpSqlAdminClient(config(), badCreds, h500).fetchBackupHistory(2, 1);
		assertEquals(AccessStatus.ERROR, hist.getAccessStatus(), "token");
		assertTrue(hist.getMessage().contains("no ADC"), "token message");
	}

	/** Runs OK, the instance read is denied: the history is still OK, the config is unknown with a reason */
	public void testConfigDenied() throws Exception
	{
		Instant h5 = Instant.now().minusSeconds(5 * 3600);
		GcpHttpClient http = GcpHttpClient.forTesting((m, url, t, b, to) -> url.contains("/backupRuns")
				? new GcpHttpClient.Response(200, "{ \"items\": [ " + run("9", "SUCCESSFUL", h5, h5.plusSeconds(10), "AUTOMATED", null) + " ] }")
				: new GcpHttpClient.Response(403, "{\"error\":{\"message\":\"denied\"}}"));

		BackupCatalog hist = new GcpSqlAdminClient(config(), stubCreds(), http).fetchBackupHistory(2, 1);
		assertEquals(AccessStatus.OK, hist.getAccessStatus(), "access");
		assertEquals(null, hist.getBackupsEnabled(), "config unknown");
		assertTrue(hist.getConfigMessage().contains("HTTP 403") && hist.getConfigMessage().contains("cloudsql.instances.get"), "config message: " + hist.getConfigMessage());
		assertEquals(4, hist.getLastSuccessfulAgeInHours(), "age (ended 5h - 10s ago)");
	}

	/** MySQL: point in time recovery = the binary log */
	public void testMySqlBinlogIsPitr() throws Exception
	{
		BackupCatalog hist = new BackupCatalog(CloudProvider.GCP.getCode(), "p", "i");
		GcpSqlAdminClient.parseBackupConfiguration(hist, new com.fasterxml.jackson.databind.ObjectMapper().readTree(
				"{ \"settings\": { \"backupConfiguration\": { \"enabled\": true, \"binaryLogEnabled\": true } } }"));
		assertEquals(Boolean.TRUE, hist.getPitrEnabled(),      "pitr via binlog");
		assertEquals(Boolean.TRUE, hist.getBinaryLogEnabled(), "binlog");
	}

	/** The principal for the "grant to" message */
	public void testPrincipalFromFile() throws Exception
	{
		java.nio.file.Path f = java.nio.file.Files.createTempFile("sa", ".json");
		java.nio.file.Files.writeString(f, "{\"type\":\"service_account\",\"client_email\":\"dbxtune-monitor@p.iam.gserviceaccount.com\"}");
		assertEquals("dbxtune-monitor@p.iam.gserviceaccount.com", GcpCredentialsHelper.detectPrincipalFromFile(f.toString()), "service account");

		java.nio.file.Files.writeString(f, "{\"type\":\"impersonated_service_account\",\"service_account_impersonation_url\":\"https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/imp@p.iam.gserviceaccount.com:generateAccessToken\"}");
		assertEquals("imp@p.iam.gserviceaccount.com", GcpCredentialsHelper.detectPrincipalFromFile(f.toString()), "impersonated");

		assertEquals("", GcpCredentialsHelper.detectPrincipalFromFile(""), "blank");
		java.nio.file.Files.delete(f);
	}

	public static void main(String[] args) throws Exception
	{
		GcpSqlAdminClientTest t = new GcpSqlAdminClientTest();
		t.testOkPagingAndConfig(); System.out.println("PASS: testOkPagingAndConfig");
		t.testNoAccess();          System.out.println("PASS: testNoAccess");
		t.testOtherErrors();       System.out.println("PASS: testOtherErrors");
		t.testConfigDenied();      System.out.println("PASS: testConfigDenied");
		t.testPrincipalFromFile(); System.out.println("PASS: testPrincipalFromFile");
		t.testMySqlBinlogIsPitr(); System.out.println("PASS: testMySqlBinlogIsPitr");
	}
}

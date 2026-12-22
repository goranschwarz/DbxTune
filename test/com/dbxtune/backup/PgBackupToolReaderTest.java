/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 ******************************************************************************/
package com.dbxtune.backup;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Objects;

import com.dbxtune.backup.BackupCatalog.AccessStatus;
import com.dbxtune.backup.BackupCatalog.BackupRun;
import com.dbxtune.backup.PgBackupToolReader.Detected;
import com.dbxtune.backup.PgBackupToolReader.Tool;
import com.dbxtune.utils.Configuration;

/**
 * PgBackupToolReader: archive_command detection and the JSON of pgBackRest 2.60, Barman 3.21 and WAL-G 3.0.10
 * (samples in ./samples, taken from real installs in a Docker test container 2026-12-21; barman-cloud is a hand-written sample).
 * <p>
 * Run: java -cp ... com.dbxtune.backup.PgBackupToolReaderTest [samplesDir]
 */
public class PgBackupToolReaderTest
{
	private static Path _samples = Paths.get("test/com/dbxtune/backup/samples");
	private static int  _checks  = 0;

	private static void assertEquals(Object expected, Object actual, String what)
	{
		_checks++;
		if (!Objects.equals(expected, actual))
			throw new AssertionError(what + ": expected <" + expected + "> but was <" + actual + ">");
	}

	private static void assertTrue(boolean cond, String what)
	{
		_checks++;
		if (!cond)
			throw new AssertionError(what);
	}

	private static String sample(String name) throws Exception
	{
		return new String(Files.readAllBytes(_samples.resolve(name)), StandardCharsets.UTF_8);
	}

	//------------------------------------------------------------------------------------------
	public void testDetect()
	{
		// The test container: three tools in one archive_command -> the first is read, the others are named
		Detected d = PgBackupToolReader.detect("on", "pgbackrest --stanza=main archive-push %p && barman-wal-archive localhost pg %p && envdir /etc/wal-g.d/env wal-g wal-push %p", null);
		assertEquals(Tool.PGBACKREST, d.tool, "combined: tool");
		assertEquals("main", d.instance, "combined: stanza");
		assertEquals("pgbackrest --stanza=main --output=json info", d.command, "combined: command");
		assertEquals("BARMAN, WALG", d.otherTools, "combined: other tools");

		d = PgBackupToolReader.detect("on", "pgbackrest --config=/etc/pgbackrest/pg1.conf --stanza demo archive-push %p", null);
		assertEquals("pgbackrest --config=/etc/pgbackrest/pg1.conf --stanza=demo --output=json info", d.command, "pgbackrest: options kept");
		assertEquals("demo", d.instance, "pgbackrest: '--stanza demo'");

		d = PgBackupToolReader.detect("on", "barman-wal-archive -U backup --port 2222 -z bkhost pg17 %p", null);
		assertEquals(Tool.BARMAN, d.tool, "barman: tool");
		assertEquals("pg17", d.instance, "barman: server");
		assertEquals("ssh -o BatchMode=yes -o ConnectTimeout=10 -p 2222 backup@bkhost 'barman -f json list-backups pg17; echo \"#DBXTUNE-SPLIT#\"; barman -f json check pg17'", d.command, "barman: command");

		d = PgBackupToolReader.detect("on", "rsync -a %p barman@bk1:/var/lib/barman/main-db/incoming/%f", null);
		assertEquals(Tool.BARMAN, d.tool, "rsync: tool");
		assertEquals("main-db", d.instance, "rsync: server");
		assertTrue(d.command.contains(" barman@bk1 "), "rsync: host " + d.command);

		d = PgBackupToolReader.detect("on", "barman-cloud-wal-archive --cloud-provider aws-s3 --endpoint-url https://minio:9000 -z --tags a,b -P prod s3://bk/pg pg17 %p", null);
		assertEquals(Tool.BARMAN_CLOUD, d.tool, "barman-cloud: tool");
		assertEquals("barman-cloud-backup-list --format json --cloud-provider aws-s3 --endpoint-url https://minio:9000 -P prod s3://bk/pg pg17", d.command, "barman-cloud: command");

		d = PgBackupToolReader.detect("on", "envdir /etc/wal-g.d/env wal-g wal-push %p", null);
		assertEquals(Tool.WALG, d.tool, "wal-g: tool");
		assertEquals("envdir /etc/wal-g.d/env wal-g backup-list --json --detail", d.command, "wal-g: env prefix kept");
		assertEquals("/etc/wal-g.d/env", d.instance, "wal-g: instance = envdir");

		d = PgBackupToolReader.detect("on", "WALG_S3_PREFIX=s3://bk/pg /usr/local/bin/wal-g --config=/etc/walg.yaml wal-push %p", null);
		assertEquals("WALG_S3_PREFIX=s3://bk/pg /usr/local/bin/wal-g --config=/etc/walg.yaml backup-list --json --detail", d.command, "wal-g: VAR= + --config");

		d = PgBackupToolReader.detect("off", "", null);
		assertTrue(!d.isFound() && d.reason.contains("archive_mode = off"), "archive_mode off");
		d = PgBackupToolReader.detect("on", "", "basic_archive");
		assertTrue(!d.isFound() && d.reason.contains("archive_library"), "archive_library");
		d = PgBackupToolReader.detect("on", "cp %p /mnt/archive/%f", null);
		assertTrue(!d.isFound() && d.reason.contains("No known backup tool"), "cp");

		// The property wins over archive_command, and no sudo is added (see read())
		Configuration.getInstance(Configuration.USER_TEMP).setProperty(PgBackupToolReader.PROPKEY_command, "ssh barman@bk2 \"barman -f json list-backups srv9\"");
		d = PgBackupToolReader.detect("on", "pgbackrest --stanza=main archive-push %p", null);
		assertEquals(Tool.BARMAN, d.tool, "property: tool");
		assertEquals("srv9", d.instance, "property: server");
		assertTrue(d.detectedFrom.startsWith("property"), "property: detectedFrom");
		Configuration.getInstance(Configuration.USER_TEMP).setProperty(PgBackupToolReader.PROPKEY_command, "");
	}

	//------------------------------------------------------------------------------------------
	public void testPgBackRest() throws Exception
	{
		BackupCatalog cat = new BackupCatalog("PGBACKREST", "", "main");
		PgBackupToolReader.parseOutput(cat, Tool.PGBACKREST, sample("pgbackrest_info.json") + "\n#DBXTUNE-RC=0\n", "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.OK, cat.getAccessStatus(), "access");
		assertEquals(3, cat.getRuns().size(), "runs");
		BackupRun newest = cat.getRuns().get(0);
		assertEquals("incr", newest.getBackupKind(), "newest kind");
		assertEquals("20261221-230823F_20261221-230833I", newest.getId(), "newest label");
		assertEquals("20261221-230823F_20261221-230830D", newest.getPriorId(), "prior");
		assertEquals(3L, newest.getDurationSec(), "duration");
		assertEquals(107676742L, newest.getSizeBytes(), "size");
		assertEquals("20261221-230823F", cat.getLastSuccessfulFull().getId(), "last full");
		assertEquals("00000001000000000000000A", cat.getRuns().get(2).getWalStart(), "wal start");
		assertTrue(cat.getConfigMessage().contains("000000010000000000000008 - 00000001000000000000001A"), "archive range: " + cat.getConfigMessage());
		assertEquals(0, cat.getToolProblems().size(), "no problems");

		cat = new BackupCatalog("PGBACKREST", "", "nope");
		PgBackupToolReader.parseOutput(cat, Tool.PGBACKREST, sample("pgbackrest_info_missing_stanza.json"), "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.NOT_FOUND, cat.getAccessStatus(), "missing stanza");
		assertTrue(cat.getMessage().contains("missing stanza path"), "missing stanza msg: " + cat.getMessage());

		// Run without sudo as an OS user that can't read the repository
		cat = new BackupCatalog("PGBACKREST", "", "main");
		PgBackupToolReader.parseOutput(cat, Tool.PGBACKREST, sample("pgbackrest_info_permission_denied.json"), null, "dbxmon", 60);
		assertEquals(AccessStatus.NO_ACCESS, cat.getAccessStatus(), "permission denied");
		assertTrue(cat.getMessage().contains("Permission denied"), "permission msg: " + cat.getMessage());
	}

	//------------------------------------------------------------------------------------------
	public void testBarman() throws Exception
	{
		String out = sample("barman_list_backups.json") + "\n" + PgBackupToolReader.SPLIT_MARKER + "\n" + sample("barman_check.json") + "\n#DBXTUNE-RC=1\n";
		BackupCatalog cat = new BackupCatalog("BARMAN", "", "pg");
		PgBackupToolReader.parseOutput(cat, Tool.BARMAN, out, "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.OK, cat.getAccessStatus(), "access (barman check exit 1 is fine)");
		assertEquals(2, cat.getRuns().size(), "runs");
		BackupRun failed = cat.getRuns().get(0);
		assertEquals("FAILED", failed.getStatus(), "newest is the FAILED one (time from its id)");
		assertEquals("20261221T230856", failed.getId(), "failed id");
		assertEquals("SUCCESSFUL", cat.getRuns().get(1).getStatus(), "DONE -> SUCCESSFUL");
		assertEquals(144049173L, cat.getRuns().get(1).getSizeBytes(), "size");
		// No begin time in the list: start = end - (end text - id), both in the Barman host's local time: 5 seconds
		assertEquals(1797894527_000L - 5_000L, cat.getRuns().get(1).getStartTime().getTime(), "start time from the id");
		assertEquals(5L, cat.getRuns().get(1).getDurationSec(), "duration");
		assertEquals("20261221T230856", cat.getLastFinished().getId(), "last finished = the failed one");
		assertEquals("20261221T230842", cat.getLastSuccessful().getId(), "last successful");
		assertTrue(cat.getToolProblems().stream().anyMatch(p -> p.contains("failed_backups") && p.contains("there are 1 failed backups")), "check problems: " + cat.getToolProblems());
		assertEquals(1, cat.getToolProblems().size(), "only the FAILED check");
	}

	//------------------------------------------------------------------------------------------
	public void testBarmanCloud() throws Exception
	{
		// Hand-written from the barman-cloud docs: not checked against a real install
		String json = "{\"backups_list\": ["
				+ "{\"backup_id\":\"20261220T010000\",\"backup_name\":\"nightly\",\"status\":\"DONE\",\"begin_time\":\"Sun Dec 20 01:00:00 2026\",\"end_time\":\"Sun Dec 20 01:05:30 2026\",\"begin_wal\":\"0000000100000000000000A1\",\"end_wal\":\"0000000100000000000000A2\"},"
				+ "{\"backup_id\":\"20261221T010000\",\"status\":\"FAILED\",\"error\":\"failure uploading data (connection timeout)\"}"
				+ "]}";
		BackupCatalog cat = new BackupCatalog("BARMAN_CLOUD", "", "pg17");
		PgBackupToolReader.parseOutput(cat, Tool.BARMAN_CLOUD, json + "\n#DBXTUNE-RC=0", "postgres", "dbxmon", 60);
		assertEquals(2, cat.getRuns().size(), "runs");
		assertEquals("FAILED", cat.getRuns().get(0).getStatus(), "newest failed");
		assertEquals("failure uploading data (connection timeout)", cat.getRuns().get(0).getErrorMessage(), "error");
		assertEquals(330L, cat.getRuns().get(1).getDurationSec(), "ctime parse + duration");
		assertEquals("nightly", cat.getRuns().get(1).getDescription(), "name");
	}

	//------------------------------------------------------------------------------------------
	public void testWalG() throws Exception
	{
		// stderr is merged: WAL-G's 'INFO:' log line comes before the JSON
		String out = "INFO: 2026/12/21 23:09:19.124496 List backups from storages: [default]\n" + sample("walg_backup_list.json") + "\n#DBXTUNE-RC=0\n";
		BackupCatalog cat = new BackupCatalog("WALG", "", "/etc/wal-g.d/env");
		PgBackupToolReader.parseOutput(cat, Tool.WALG, out, "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.OK, cat.getAccessStatus(), "access");
		assertEquals(2, cat.getRuns().size(), "runs");
		BackupRun delta = cat.getRuns().get(0);
		assertEquals("delta", delta.getBackupKind(), "delta");
		assertEquals("base_00000001000000000000000F", delta.getPriorId(), "delta prior");
		assertEquals(857113L, delta.getRepoSizeBytes(), "compressed");
		assertEquals("full", cat.getRuns().get(1).getBackupKind(), "full");
		assertEquals(2L, cat.getRuns().get(1).getDurationSec(), "duration");

		cat = new BackupCatalog("WALG", "", "x");
		PgBackupToolReader.parseOutput(cat, Tool.WALG, "INFO: ... List backups from storages: [default]\n[]\n#DBXTUNE-RC=0\n", "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.OK, cat.getAccessStatus(), "empty storage is OK");
		assertEquals(-1, cat.getLastSuccessfulAgeInHours(), "no backups");
	}

	//------------------------------------------------------------------------------------------
	private static BackupCatalog user(String out)
	{
		BackupCatalog cat = new BackupCatalog("USER_DEFINED", "", "pg_backup_status.sh");
		cat.setToolCommand("sudo -n -u postgres /home/postgres/admin/bin/pg_backup_status.sh -n x");
		PgBackupToolReader.parseOutput(cat, Tool.USER_DEFINED, out, null, "dbxmon", 60);
		return cat;
	}

	public void testUserDefined()
	{
		// The property wins over a known tool in archive_command
		Configuration conf = Configuration.getInstance(Configuration.USER_TEMP);
		conf.setProperty(PgBackupToolReader.PROPKEY_userCommand, "sudo -n -u postgres /home/postgres/admin/bin/pg_backup_status.sh -n x");
		Detected d = PgBackupToolReader.detect("on", "pgbackrest --stanza=main archive-push %p", null);
		assertEquals(Tool.USER_DEFINED, d.tool, "user: tool");
		assertEquals("pg_backup_status.sh", d.instance, "user: instance = the script");
		conf.setProperty(PgBackupToolReader.PROPKEY_userCommand, "");
		d = PgBackupToolReader.detect("on", "/home/postgres/admin/bin/pg_wal_archive.sh \"%p\" \"%f\"", null);
		assertTrue(!d.isFound() && d.reason.contains(PgBackupToolReader.PROPKEY_userCommand), "own archive script: says which property to set");

		// All fields + all time formats are the same second
		BackupCatalog cat = user("{\"name\":\"nightly\",\"info\":\"i1\",\"problems\":[\"disk 92%\"],\"backups\":["
				+ "{\"id\":\"a\",\"status\":\"ok\",\"kind\":\"full\",\"start_time\":\"2026-12-21T01:00:00+01:00\",\"end_time\":\"2026-12-21T01:10:00+0100\",\"size_bytes\":123,\"location\":\"/b/a\"},"
				+ "{\"id\":\"b\",\"status\":\"SUCCESSFUL\",\"end_time\":\"2026-12-21T00:10:00Z\"},"
				+ "{\"id\":\"c\",\"status\":\"done\",\"end_time\":\"2026-12-21 01:10:00 +01\"},"
				+ "{\"id\":\"d\",\"status\":\"success\",\"end_time\":" + Instant.parse("2026-12-21T00:10:00Z").getEpochSecond() + "},"
				+ "{\"id\":\"e\",\"status\":\"failed\",\"end_time\":\"2026-12-21T02:00:00.5+01:00\",\"error\":\"disk full\"}"
				+ "]}\n#DBXTUNE-RC=0\n");
		assertEquals(AccessStatus.OK, cat.getAccessStatus(), "user: access");
		assertEquals("nightly", cat.getInstanceId(), "user: name");
		assertEquals("i1", cat.getConfigMessage(), "user: info");
		assertEquals("[disk 92%]", cat.getToolProblems().toString(), "user: only its own problem");
		assertEquals(5, cat.getRuns().size(), "user: runs");
		for (BackupRun r : cat.getRuns())
			if ( ! "e".equals(r.getId()) )
				assertEquals(Instant.parse("2026-12-21T00:10:00Z").toEpochMilli(), r.getEndTime().getTime(), "user: end_time of " + r.getId());
		assertEquals("e", cat.getLastFinished().getId(), "user: newest is the failed one");
		assertEquals("disk full", cat.getLastFinished().getErrorMessage(), "user: error");
		assertTrue(cat.getLastFinished().isFailed(), "user: failed -> FAILED");

		// What can't be used is said, not dropped
		cat = user("[{\"id\":\"n\",\"end_time\":\"2026-12-21T01:00:00Z\"},"                               // no status
				+ "{\"id\":\"z\",\"status\":\"OK\",\"end_time\":\"2026-12-20 01:00:00\"},"                 // no zone: UTC
				+ "{\"id\":\"g\",\"status\":\"OK\",\"end_time\":\"yesterday\"},"
				+ "{\"id\":\"f\",\"status\":\"OK\",\"end_time\":\"2099-01-01T00:00:00Z\"},"               // must not hide an old backup
				+ "{\"id\":\"m\",\"status\":\"OK\"},"
				+ "{\"id\":\"r\",\"status\":\"running\",\"start_time\":\"2026-12-21T01:00:00Z\"}]\n#DBXTUNE-RC=0");
		assertEquals(5, cat.getToolProblems().size(), "user: problems " + cat.getToolProblems());
		assertEquals("z", cat.getLastSuccessful().getId(), "user: last successful is the one that can be used");

		cat = user("{\"backups\":[]}\n#DBXTUNE-RC=0");
		assertTrue(cat.isOk() && cat.getLastSuccessfulAgeInHours() == -1, "user: no backups = OK + none found (alarm)");

		// Exit code not 0 = the check failed, also when it printed JSON
		cat = user("{\"backups\":[]}\n#DBXTUNE-RC=2\n");
		assertEquals(AccessStatus.ERROR, cat.getAccessStatus(), "user: exit code 2");
		cat = user("This account is currently not available.\n");
		assertTrue(cat.getAccessStatus() == AccessStatus.ERROR && cat.getMessage().startsWith("This account"), "user: the command never ran " + cat.getMessage());
		cat = user("hello\n#DBXTUNE-RC=0\n");
		assertTrue(cat.getAccessStatus() == AccessStatus.ERROR && cat.getMessage().contains("printed no JSON"), "user: no JSON " + cat.getMessage());
		cat = user("{\"x\":1}\n#DBXTUNE-RC=0\n");
		assertTrue(cat.getMessage().contains("no 'backups' array"), "user: no backups array");
		cat = user("timeout: failed to run command: Permission denied\n#DBXTUNE-RC=126\n");
		assertEquals(AccessStatus.NO_ACCESS, cat.getAccessStatus(), "user: permission");
		assertEquals("dbxmon ALL=(postgres) NOPASSWD: /home/postgres/admin/bin/pg_backup_status.sh", cat.getRequiredRole(), "user: sudoers line has the script");
	}

	//------------------------------------------------------------------------------------------
	private static BackupCatalog wal(String walJson)
	{
		return user("{\"backups\":[],\"wal_archive\":" + walJson + "}\n#DBXTUNE-RC=0\n");
	}

	public void testWalArchive()
	{
		String ok   = "{\"location\":\"/arch\",\"segment_mb\":16,\"count\":5,\"incomplete\":0,\"oldest\":\"00000001000000A2000000FD\",\"newest\":\"00000001000000A300000001\",\"checked_from\":\"00000001000000A2000000FD\",\"missing_count\":0,\"missing\":[]}";
		String gap  = "{\"location\":\"/arch\",\"segment_mb\":16,\"count\":4,\"incomplete\":1,\"oldest\":\"00000001000000A2000000FD\",\"newest\":\"00000001000000A300000001\",\"missing_count\":2,\"missing\":[\"00000001000000A2000000FE - 00000001000000A2000000FF (2 files)\"]}";

		assertEquals(null, user("{\"backups\":[]}\n#DBXTUNE-RC=0").getWalMissingCount(), "wal: not checked = null");

		BackupCatalog cat = wal(ok);
		PgBackupToolReader.checkWalArchive(cat, "00000001000000A300000001", 16);
		assertEquals(0, cat.getWalMissingCount(), "wal: nothing missing");
		assertEquals(0, cat.getToolProblems().size(), "wal: no problems " + cat.getToolProblems());
		assertTrue(cat.getConfigMessage().contains("/arch: 00000001000000A2000000FD - 00000001000000A300000001 (5 files)"), "wal: range " + cat.getConfigMessage());

		cat = wal(gap);
		assertEquals(2, cat.getWalMissingCount(), "wal: missing");
		assertTrue(cat.getToolProblems().get(0).contains("(2 files)") && cat.getToolProblems().get(0).contains("not complete"), "wal: which " + cat.getToolProblems());

		// Newer in the archive than what was read from Postgres before: fine. The other way: archive_command lies
		cat = wal(ok);
		PgBackupToolReader.checkWalArchive(cat, "00000001000000A2000000FF", 0);
		assertEquals(0, cat.getWalMissingCount(), "wal: archive is newer");
		PgBackupToolReader.checkWalArchive(cat, "00000001000000A300000004.00000028.backup", 16);
		assertEquals(3, cat.getWalMissingCount(), "wal: 3 behind");
		assertTrue(cat.getToolProblems().get(0).contains("Postgres has archived 00000001000000A300000004"), "wal: behind text");
		cat = wal(ok);
		PgBackupToolReader.checkWalArchive(cat, "00000002.history", 16);
		assertEquals(0, cat.getWalMissingCount(), "wal: a history file says nothing");
		cat = wal("{\"location\":\"/arch\",\"segment_mb\":16,\"count\":0,\"incomplete\":0}");
		PgBackupToolReader.checkWalArchive(cat, "00000001000000A300000004", 16);
		assertEquals(1, cat.getWalMissingCount(), "wal: empty archive, but Postgres has archived");

		// The wrong segment size: no alarm for gaps that are not there
		cat = wal(gap);
		PgBackupToolReader.checkWalArchive(cat, "00000001000000A300000001", 64);
		assertEquals(null, cat.getWalMissingCount(), "wal: wrong segment size = not checked");
		assertTrue(cat.getToolProblems().size() == 1 && cat.getToolProblems().get(0).contains("-s 64"), "wal: says what to add " + cat.getToolProblems());

		assertEquals("16 16 64 1024 16 0", PgBackupToolReader.walSegmentSizeToMb("16777216") + " " + PgBackupToolReader.walSegmentSizeToMb("2048") + " " + PgBackupToolReader.walSegmentSizeToMb("64MB") + " "
				+ PgBackupToolReader.walSegmentSizeToMb("1GB") + " " + PgBackupToolReader.walSegmentSizeToMb(" 16MB ") + " " + PgBackupToolReader.walSegmentSizeToMb(null), "wal_segment_size");
	}

	//------------------------------------------------------------------------------------------
	public void testErrors()
	{
		BackupCatalog cat = new BackupCatalog("PGBACKREST", "", "main");
		PgBackupToolReader.parseOutput(cat, Tool.PGBACKREST, "sudo: a password is required\n#DBXTUNE-RC=1\n", "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.NO_ACCESS, cat.getAccessStatus(), "sudo");
		assertEquals("dbxmon ALL=(postgres) NOPASSWD: /usr/bin/pgbackrest", cat.getRequiredRole(), "sudoers line");

		cat = new BackupCatalog("WALG", "", "x");
		PgBackupToolReader.parseOutput(cat, Tool.WALG, "bash: line 1: wal-g: command not found\n#DBXTUNE-RC=127\n", null, "postgres", 60);
		assertEquals(AccessStatus.NOT_FOUND, cat.getAccessStatus(), "not found");

		cat = new BackupCatalog("BARMAN", "", "pg");
		PgBackupToolReader.parseOutput(cat, Tool.BARMAN, "#DBXTUNE-RC=124\n", "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.ERROR, cat.getAccessStatus(), "timeout");
		assertTrue(cat.getMessage().contains("60 seconds"), "timeout msg");

		cat = new BackupCatalog("BARMAN", "", "pg");
		PgBackupToolReader.parseOutput(cat, Tool.BARMAN, "barman@bk1: Permission denied (publickey,password).\n#DBXTUNE-RC=255\n", "postgres", "dbxmon", 60);
		assertEquals(AccessStatus.NO_ACCESS, cat.getAccessStatus(), "ssh key");

		// Not connected / not found -> NOT_SUPPORTED with the reason
		cat = PgBackupToolReader.read(null, PgBackupToolReader.detect("on", "envdir /e wal-g wal-push %p", null));
		assertEquals(AccessStatus.NOT_SUPPORTED, cat.getAccessStatus(), "no host monitor");
		assertTrue(cat.getMessage().contains("Host Monitor"), "no host monitor msg");
		cat = PgBackupToolReader.read(null, PgBackupToolReader.detect("off", null, null));
		assertEquals(AccessStatus.NOT_SUPPORTED, cat.getAccessStatus(), "archive off");
	}

	public static void main(String[] args) throws Exception
	{
		if (args.length > 0)
			_samples = Paths.get(args[0]);
		Configuration.setInstance(Configuration.USER_TEMP, new Configuration());

		PgBackupToolReaderTest t = new PgBackupToolReaderTest();
		t.testDetect();      System.out.println("PASS: testDetect");
		t.testPgBackRest();  System.out.println("PASS: testPgBackRest");
		t.testBarman();      System.out.println("PASS: testBarman");
		t.testBarmanCloud(); System.out.println("PASS: testBarmanCloud");
		t.testWalG();        System.out.println("PASS: testWalG");
		t.testUserDefined(); System.out.println("PASS: testUserDefined");
		t.testWalArchive();  System.out.println("PASS: testWalArchive");
		t.testErrors();      System.out.println("PASS: testErrors");
		System.out.println("ALL PASSED (" + _checks + " checks)");
	}
}

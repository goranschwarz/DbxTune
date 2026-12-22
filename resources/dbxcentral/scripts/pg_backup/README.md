# Postgres backups made with your own script

Postgres keeps no backup history in the database. For pgBackRest, Barman, barman-cloud and WAL-G, PostgresTune reads the tool's own
catalog. For anything else (`pg_basebackup`, storage snapshots, ...) you can give it a script that prints the history as JSON.

It is used by the `CmBackupStatus` alarms (old backup, failed backup) and by *Backup History* in the Daily Summary Report.

| File | |
|---|---|
| `pg_backup_run.sh` | Wrapper: runs your backup command and writes the outcome (ok or failed) to a history file |
| `pg_backup_status.sh` | Prints the history file as JSON: this is what DbxTune runs |
| `pg_backup_status_remote.sh` | Instead of the two above, when the backups are stored on another host: lists the files there with ssh, and finds the `pg_basebackup` backups and missing WAL files |

These are samples: copy them to the **DBMS host** (not needed on the collector host), and change them as you like.

## Set it up

1. Copy both scripts to the DBMS host, for example to `/home/postgres/admin/bin`, and `chmod 755` them.
2. Put the wrapper in front of the backup command:
   ```
   pg_backup_run.sh -l /backup/20261222 -- pg_basebackup -D /backup/20261222 -Ft -z -X stream -c fast
   ```
3. Test it as the OS user the **Host Monitor** logs in with. It should print JSON, and `echo $?` should say 0:
   ```
   /home/postgres/admin/bin/pg_backup_status.sh; echo $?
   ```
   *Permission denied*? Home directories are often closed for others. Either put the scripts and the history file where that user can read
   them, or run it with sudo: `visudo -f /etc/sudoers.d/dbxtune`
   ```
   <osuser> ALL=(postgres) NOPASSWD: /home/postgres/admin/bin/pg_backup_status.sh
   ```
4. In the PostgresTune configuration (the command runs as written, so add sudo if you need it):
   ```
   PgBackupToolReader.user.command = sudo -n -u postgres /home/postgres/admin/bin/pg_backup_status.sh
   ```

## What your script must print

You do not need the samples: any script (or program) works, as long as it follows this.

| Rule | |
|---|---|
| **Runs every 15 minutes** | It must only *look*, not start a backup. See *How often it runs* |
| **Exit code 0** | The JSON is valid. *Also when a backup has failed, or WAL files are missing*: that is in the JSON |
| **Exit code not 0** | The check itself failed. What the script printed is shown as the reason, the JSON is not read. The third time in a row raises an alarm |
| **Output** | One JSON document and nothing else (stderr is read too) |
| **Time** | At most `PgBackupToolReader.timeout.seconds` (60) |
| **Two at the same time** | Must work: a Daily Summary Report can start one while another is running |

The smallest possible output:
```json
{ "backups": [ { "status": "SUCCESSFUL", "end_time": "2026-12-22T01:12:30+0100" } ] }
```

Everything:
```json
{
  "name": "pg_basebackup nightly",
  "info": "free text",
  "problems": [ "The backup disk is 92% full" ],
  "backups": [
    { "id": "20261222_010000", "status": "SUCCESSFUL", "kind": "full",
      "start_time": "2026-12-22T01:00:00+0100", "end_time": "2026-12-22T01:12:30+0100",
      "size_bytes": 107866391, "location": "/backup/20261222" },
    { "id": "20261221_010000", "status": "FAILED",
      "end_time": "2026-12-21T01:00:09+0100", "error": "No space left on device" }
  ],
  "wal_archive": {
    "location": "/archive", "count": 238, "segment_mb": 16,
    "oldest": "00000001000000A200000003", "newest": "00000001000000A2000000F1", "checked_from": "00000001000000A200000011",
    "missing_count": 1, "missing": [ "00000001000000A200000017" ], "incomplete": 0
  }
}
```

**Top level**

| Field | Needed | |
|---|---|---|
| `backups` | **Yes** | The backups you know about, in any order: at least the newest successful one, better the last 30 days. `[]` = none, which raises the alarm for a missing backup |
| `name` | | Shown as the name of the backup. Default: the script's file name. Keep it the same: alarms are identified by it |
| `info` | | Free text for the report |
| `problems` | | Your own checks, one text each: a WARNING in the report, no alarm |
| `wal_archive` | | The WAL archive, if you check it |

**Each entry in `backups`**

| Field | Needed | |
|---|---|---|
| `status` | **Yes** | `SUCCESSFUL` or `FAILED` (also `OK`, `SUCCESS`, `DONE`, `ERROR` ...). Anything else, like `RUNNING`, is shown but not counted |
| `end_time` | **Yes** | With a time zone: `date +%Y-%m-%dT%H:%M:%S%z`, or epoch seconds. Without a time zone it is read as UTC |
| `start_time` | | Same format. Gives the duration |
| `kind` | | `full`, `diff`, `incr` ... Not given = full |
| `error` | | Why it failed |
| `id`, `location`, `description` | | Text |
| `size_bytes`, `repo_size_bytes` | | Size of the backup, and what it takes on disk (compressed) |
| `wal_start`, `wal_stop` | | First and last WAL file of the backup |

**`wal_archive`**

| Field | Needed | |
|---|---|---|
| `missing_count` | **Yes** | How many WAL files are missing. More than 0 raises an alarm |
| `newest` | **Yes** | Newest WAL file in the archive, only the 24 characters. Compared with what Postgres says it has archived |
| `missing` | | Which ones, as text (at most 10 or so): `"...17"` or `"...17 - ...19 (3 files)"` |
| `oldest`, `checked_from`, `count`, `location` | | Shown in the report |
| `incomplete` | | Files that are there, but with the wrong size. Count them in `missing_count` too |
| `segment_mb` | | The WAL segment size you counted with. Default 16. If the server uses another one, the check is not used |

Leave out the whole `wal_archive` if you do not check it: `"missing_count": 0` says that you have looked.

Do not check the age of the backup in the script, DbxTune does: `CmBackupStatus.alarm.system.if.LastBackupAgeInHours.gt` (26 hours).

## If the check itself fails

The script is missing, may not run, hangs, prints no JSON, or SSH is down: then nothing is known about the backups. The third failed check
in a row (30 minutes after the first) raises `AlarmEventBackupCheckFailed`: `CmBackupStatus.alarm.system.if.CheckFailedCount.gt` (2).
Alarms that were already active, like a missing WAL file, stay until a check works again.

## How often it runs

- **Every 15 minutes**, by `CmBackupStatus`: this is what raises the alarms. Change it with
  `CmBackupStatus.postponeTime = 3600` (seconds).
- **At midnight, and before a manually created Daily Summary Report**: for the report.

Often is good here. Postgres keeps an archived WAL file in `pg_wal` until it is recycled, so a file that is missing in the archive can sometimes
still be copied from there, if you hear about it in time. If your check is slow (tape, object storage, a remote host), let cron run it
into a file and give DbxTune a script that prints the file. It should then exit with 1 if the file is too old.

## WAL archiving

**Did `archive_command` fail?** Nothing to set up: Postgres counts the failures in `pg_stat_archiver`, and `CmPgArchiver` raises an alarm
for them. The command only has to exit with something else than 0 when it fails.

**Are the files really there?** Point the sample `pg_backup_status.sh` at the archive directory with `-a`:
```
PgBackupToolReader.user.command = sudo -n -u postgres /home/postgres/admin/bin/pg_backup_status.sh -a /archive
```
- It looks for gaps from the start of the newest base backup to the newest file. A restore can't get past a missing file.
- Files with the wrong size (the copy did not finish) count as missing. For compressed files only 0 bytes can be seen.
- DbxTune compares with `pg_stat_archiver`: a file Postgres has archived must be in the archive. If not, `archive_command` returns 0 without
  having stored it.
- Missing files raise `AlarmEventPgWalMissing` (`CmBackupStatus.alarm.system.if.WalMissingCount.gt`, default 0). A new base backup clears it,
  since the check then starts from there.

It only looks at the file names and sizes, not inside the files. The archive must be readable as a directory on the DBMS host, with the original
WAL names (`.gz`, `.zst`, ... at the end is fine). Only a restore test shows that a backup really works.

The start of the newest base backup is found from the small `<wal>.<offset>.backup` file that Postgres archives for each one. If your
`archive_command` skips those, the check starts from the oldest file instead.

### If you write your own archive_command

`cp` leaves a half file when the disk gets full. Postgres then tries again, so *"the file exists, skip it"* must not return 0 for that half file.
Copy to another name and rename it when it is complete:
```bash
src="$1"; dest="/archive/$2"      # archive_command = '/path/pg_wal_archive.sh "%p" "%f"'
if [ -f "$dest" ]
then
	cmp -s "$src" "$dest" || { echo "ERROR: '$dest' already exists with other content" >&2; exit 1; }
else
	cp "$src" "$dest.tmp" && mv "$dest.tmp" "$dest" || exit 1
fi
```

# PostgresTune (PostgreSQL) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### AlarmEventPgInsufficientResources

| Property | Default | Description |
|---|---|---|
| `AlarmEventPgInsufficientResources.timeToLive.seconds`<br>**ADVANCED** | `1800` seconds | How long an alarm for a Postgres Insufficient Resources error (SQLSTATE class 53, from the error log, a one time event) is kept active (not canceled) after it was raised.<br>*since 2024-01-26* |

### AlarmEventPgInternalError

| Property | Default | Description |
|---|---|---|
| `AlarmEventPgInternalError.timeToLive.seconds`<br>**ADVANCED** | `1800` seconds | How long an alarm for a Postgres Internal Error (SQLSTATE class XX, from the error log, a one time event) is kept active (not canceled) after it was raised.<br>*since 2024-01-26* |

### AlarmEventPgSystemError

| Property | Default | Description |
|---|---|---|
| `AlarmEventPgSystemError.timeToLive.seconds`<br>**ADVANCED** | `1800` seconds | How long an alarm for a Postgres System Error (SQLSTATE class 58, from the error log, a one time event) is kept active (not canceled) after it was raised.<br>*since 2024-01-26* |

### BackupCheck

| Property | Default | Description |
|---|---|---|
| `BackupCheck.onRole` | `primary` | Servers with a standby: on which server a missing or old backup is reported (alarms and the Daily Summary Report). 'primary' = not on a standby, 'standby' = only on a standby (backups are taken there; do not use it for a server without a standby), 'any' = on every server. Follows the current role, also after a failover. SQL Server: the role of each database in its Availability Group, a database outside a group is always checked. A failed backup is always reported.<br>*since 2026-12-23* |

### BackupHistoryExtractor

| Property | Default | Description |
|---|---|---|
| `BackupHistoryExtractor.history.days` | `30` | How many days of backup history that are copied to the recording, for 'Backup History' in the Daily Summary Report.<br>*since 2026-12-22* |

### CmActiveStatements

| Property | Default | Description |
|---|---|---|
| `CmActiveStatements.alarm.system.if.HoldingAdvisoryLocksWhileWaitForClientInputInSec.gt`<br>**ADVANCED** | `1200` | If Client 'idle in transaction' and is Holding Advisory Locks at DBMS and 'stmnt_start_sec' is greater than ## seconds then send 'AlarmEventHoldingLocksWhileWaitForClientInput'.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.HoldingXLocksWhileWaitForClientInputInSec.gt`<br>**ADVANCED** | `600` | If Client 'idle in transaction' and is Holding Exclusive Locks at DBMS and 'stmnt_start_sec' is greater than ## seconds then send 'AlarmEventHoldingLocksWhileWaitForClientInput'.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.gt`<br>**ADVANCED** | `60` | If 'ImBlockingOthersMaxTimeInSec' is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.OpenXactInSec.gt`<br>**ADVANCED** | `3600` | If any SPID's has an Open Transaction for more than ## seconds, then send alarm 'AlarmEventLongRunningTransaction'.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.OpenXactInSec.skip.backendType`<br>**ADVANCED** | `^(walsender)` | If 'StatementExecInSec' is true; Discard 'backend_type' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.OpenXactInSec.skip.cmd`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'query' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.OpenXactInSec.skip.dbname`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'datname' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.OpenXactInSec.skip.login`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'usename' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If any SPID's has been executed a single SQL Statement for more than ## seconds, then send alarm 'AlarmEventLongRunningStatement'.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.backendType`<br>**ADVANCED** | `^(walsender)` | If 'StatementExecInSec' is true; Discard 'backend_type' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.cmd`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'query' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.dbname`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'datname' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.login`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'usename' listed (regexp is used).<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.mandatory.contentList.forColName.application_name`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'application_name' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.mandatory.contentList.forColName.application_name.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.mandatory.contentList.forColName.application_name.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.mandatory.contentList.forColName.usename`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'usename' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.mandatory.contentList.forColName.usename.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.mandatory.contentList.forColName.usename.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-11-14* |
| `CmActiveStatements.sample.pidLocks` | `true` | Do 'select &lt;i&gt;someCols&lt;/i&gt; from pg_locks where pid = ?' on every row in the table. This will help us to diagnose what the current SQL statement is locking.<br>*since 2026-10-22* |

### CmBackupStatus

| Property | Default | Description |
|---|---|---|
| `CmBackupStatus.alarm.system.if.BackupsDisabled`<br>**ADVANCED** | `true` | If automated backups are turned off for the cloud instance then send 'AlarmEventAutoBackupDisabled'.<br>*since 2026-12-21* |
| `CmBackupStatus.alarm.system.if.CheckFailedCount.gt`<br>**ADVANCED** | `2` | If the backup status could not be read (script missing, no permission, timeout, SSH down, API error) more than ## times in a row then send 'AlarmEventBackupCheckFailed'. Only for a command you have configured, or when the check has worked since the collector started.<br>*since 2026-12-22* |
| `CmBackupStatus.alarm.system.if.LastBackupAgeInHours.for.srv`<br>**ADVANCED** |  | If 'LastBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-21* |
| `CmBackupStatus.alarm.system.if.LastBackupAgeInHours.gt`<br>**ADVANCED** | `26` | If 'LastBackupAgeInHours' (the newest successful backup, any kind: full, diff, incr) is greater than ## then send 'AlarmEventNoRecentBackup'. Also when no successful backup is found.<br>*since 2026-12-21* |
| `CmBackupStatus.alarm.system.if.LastBackupAgeInHours.skip.srv`<br>**ADVANCED** |  | If 'LastBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-12-21* |
| `CmBackupStatus.alarm.system.if.LastBackupFailed`<br>**ADVANCED** | `true` | If the newest backup that ended has status FAILED then send 'AlarmEventLastBackupFailed' (cloud, Barman, barman-cloud, own script: pgBackRest and WAL-G list complete backups only).<br>*since 2026-12-21* |
| `CmBackupStatus.alarm.system.if.LastFullBackupAgeInHours.gt`<br>**ADVANCED** | `0` | If 'LastFullBackupAgeInHours' (the newest successful FULL backup) is greater than ## then send 'AlarmEventNoRecentBackup'. 0 = off. For a weekly full backup, for example 192 (8 days). Uses the same for/skip srv rules as 'LastBackupAgeInHours'.<br>*since 2026-12-22* |
| `CmBackupStatus.alarm.system.if.WalMissingCount.gt`<br>**ADVANCED** | `0` | If 'WalMissingCount' (WAL files missing in the archive) is greater than ## then send 'AlarmEventPgWalMissing'. Only when your own script checks the WAL archive (sample: pg_backup_status.sh -a archivedir).<br>*since 2026-12-22* |

### CmErrorLog

| Property | Default | Description |
|---|---|---|
| `CmErrorLog.alarm.system.on.AlterSystem`<br>**ADVANCED** | `true` | If we see 'ALTER SYSTEM SET ...' , send 'AlarmEventConfigChanges'.<br>*since 2026-11-14* |
| `CmErrorLog.alarm.system.on.Deadlocks`<br>**ADVANCED** | `true` | On Error Codes 40P01='deadlock_detected': send 'AlarmEventPgDeadlock'.<br>*since 2026-11-14* |
| `CmErrorLog.alarm.system.on.InsufficientResources`<br>**ADVANCED** | `true` | On Error Codes 53000='insufficient_resources', 53100='disk_full', 53200='out_of_memory', 53300='too_many_connections', 53400='configuration_limit_exceeded': send 'AlarmEventPgInsufficientResources'.<br>*since 2026-11-14* |
| `CmErrorLog.alarm.system.on.InternalErrors`<br>**ADVANCED** | `true` | On Error Codes XX000='internal_error', XX001='data_corrupted', XX002='index_corrupted': send 'AlarmEventPgInternalError'.<br>*since 2026-11-14* |
| `CmErrorLog.alarm.system.on.SystemErrors`<br>**ADVANCED** | `true` | On Error Codes 58000='system_error', 58030='io_error', 58P01='undefined_file', 58P02='duplicate_file': send 'AlarmEventPgSystemError'.<br>*since 2026-11-14* |
| `CmErrorLog.sample.json.over.csv`<br>**ADVANCED** | `false` | When Postgres writes both a CSV and a JSON log (`log_destination` has `csvlog` and `jsonlog`): read the JSON log. false = read the CSV log. Decided when the Counter Model is initialized.<br>*since 2024-03-15* |

### CmErrorLogJson

| Property | Default | Description |
|---|---|---|
| `CmErrorLogJson.alarm.system.on.AlterSystem`<br>**ADVANCED** | `true` | Alarm when an `ALTER SYSTEM SET ...` is seen in the log: send AlarmEventConfigChanges. `false` = no alarm.<br>*since 2024-01-26* |
| `CmErrorLogJson.alarm.system.on.Deadlocks`<br>**ADVANCED** | `true` | Alarm on error code 40P01 'deadlock_detected': send AlarmEventPgDeadlock. `false` = no alarm.<br>*since 2024-01-26* |
| `CmErrorLogJson.alarm.system.on.InsufficientResources`<br>**ADVANCED** | `true` | Alarm on error codes 53000 'insufficient_resources', 53100 'disk_full', 53200 'out_of_memory', 53300 'too_many_connections', 53400 'configuration_limit_exceeded': send AlarmEventPgInsufficientResources. `false` = no alarm.<br>*since 2024-01-26* |
| `CmErrorLogJson.alarm.system.on.InternalErrors`<br>**ADVANCED** | `true` | Alarm on error codes XX000 'internal_error', XX001 'data_corrupted', XX002 'index_corrupted': send AlarmEventPgInternalError. `false` = no alarm.<br>*since 2024-01-26* |
| `CmErrorLogJson.alarm.system.on.SystemErrors`<br>**ADVANCED** | `true` | Alarm on error codes 58000 'system_error', 58030 'io_error', 58P01 'undefined_file', 58P02 'duplicate_file': send AlarmEventPgSystemError. `false` = no alarm.<br>*since 2024-01-26* |

### CmPgActivity

| Property | Default | Description |
|---|---|---|
| `CmPgActivity.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If any SPID's has been executed a single SQL Statement for more than ## seconds, then send alarm 'AlarmEventLongRunningStatement'.<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.if.StatementExecInSec.override`<br>**ADVANCED** | `false` | if 'PgActiveStatements' is enabled, then THAT Alarm will hold more information (Like locks etc)... so we don't need to fire this one... BUT if you still want it to be fired here, set this to TRUE.<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.if.StatementExecInSec.skip.backendType`<br>**ADVANCED** | `^(walsender)` | If 'StatementExecInSec' is true; Discard 'backend_type' listed (regexp is used).<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.if.StatementExecInSec.skip.cmd`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'query' listed (regexp is used).<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.if.StatementExecInSec.skip.dbname`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'datname' listed (regexp is used).<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.if.StatementExecInSec.skip.login`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard 'usename' listed (regexp is used).<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.mandatory.contentList.forColName.application_name`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'application_name' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.mandatory.contentList.forColName.application_name.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.mandatory.contentList.forColName.application_name.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.mandatory.contentList.forColName.usename`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'usename' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.mandatory.contentList.forColName.usename.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-11-14* |
| `CmPgActivity.alarm.system.mandatory.contentList.forColName.usename.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-11-14* |
| `CmPgActivity.sample.sslInfo` | `false` | Include SSL information about client connections.<br>*since 2026-11-15* |

### CmPgArchiver

| Property | Default | Description |
|---|---|---|
| `CmPgArchiver.alarm.system.if.archived_mb_last_hour.gt`<br>**ADVANCED** | `10240` | If 'archived_mb_last_hour' is greater than ## MB then send 'AlarmEventPgArchiveRate'.<br>*since 2026-11-14* |
| `CmPgArchiver.alarm.system.if.failed_count.gt`<br>**ADVANCED** | `0` | If 'diff.failed_count' is greater than ## then send 'AlarmEventPgArchiveError'.<br>*since 2026-11-14* |
| `CmPgArchiver.alarm.system.if.last_archived_in_seconds.gt`<br>**ADVANCED** | `2147483647` | If 'last_archived_in_seconds' is greater than ## then send 'AlarmEventPgArchiveError'.<br>*since 2026-11-14* |

### CmPgBgWriter

| Property | Default | Description |
|---|---|---|
| `CmPgBgWriter.alarm.system.if.CheckpointsRequested.minCount`<br>**ADVANCED** | `3` | ... and at least this many requested checkpoints in the last hour.<br>*since 2026-11-14* |
| `CmPgBgWriter.alarm.system.if.CheckpointsRequested.pct.gt`<br>**ADVANCED** | `20.0` | If more than this percent of the checkpoints in the last hour were requested (the WAL reached max_wal_size), send 'AlarmEventPgCheckpointsRequested'.<br>*since 2026-11-14* |

### CmPgBufferCacheDet

| Property | Default | Description |
|---|---|---|
| `CmPgBufferCacheDet.sample.topRows` | `false` | Get only first # rows (select top # ...) true or false<br>*since 2026-11-15* |
| `CmPgBufferCacheDet.sample.topRows.count` | `5000` | Get only first # rows (select top # ...), number of rows<br>*since 2026-11-15* |

### CmPgDatabase

| Property | Default | Description |
|---|---|---|
| `CmPgDatabase.alarm.system.if.checksum_failures_diff.gt`<br>**ADVANCED** | `0` | If 'checksum_failures_diff' is greater than this value, send 'AlarmEventPgChecksumFailure'.<br>*since 2026-11-14* |
| `CmPgDatabase.alarm.system.if.Deadlocks.gt`<br>**ADVANCED** | `0` | If 'deadlocks' of a database in a sample is greater than this value, send 'AlarmEventDeadlock'.<br>*since 2026-11-14* |
| `CmPgDatabase.alarm.system.if.free_connections.lt`<br>**ADVANCED** | `25` | If 'free_connections' is less than this value, send 'AlarmEventConfigResourceIsLow'.<br>*since 2026-11-14* |
| `CmPgDatabase.alarm.system.if.IdleInTransaction.sessions.gte`<br>**ADVANCED** | `5.0` | If this many sessions (or more) in a database are 'idle in transaction' for more than 60 seconds right now (column idle_in_xact_sessions), send 'AlarmEventPgIdleInTransaction'.<br>*since 2026-11-14* |
| `CmPgDatabase.alarm.system.if.TempUsage.mbPerMinute.gt`<br>**ADVANCED** | `1024.0` | If a database writes more MB of temporary files per minute than this value, send 'AlarmEventPgTempUsage'.<br>*since 2026-11-14* |
| `CmPgDatabase.alarm.system.if.XidWraparound.gt`<br>**ADVANCED** | `1000000000` | If 'datfrozenxid_age' or 'datminmxid_age' of a database is greater than this value, send 'AlarmEventPgXidWraparound' (Postgres stops accepting writes at about 2.1 billion).<br>*since 2026-11-14* |
| `CmPgDatabase.SlideTimeInSec` | `900` | Set number of seconds the 'slide window time' will keep 'tup_fetched' and 'tup_returned' for.<br>*since 2026-11-15* |

### CmPgIndexes

| Property | Default | Description |
|---|---|---|
| `CmPgIndexes.sample.systemTables` | `false` | Sample System Tables<br>*since 2018-07-05* |

### CmPgIndexesIo

| Property | Default | Description |
|---|---|---|
| `CmPgIndexesIo.sample.systemTables` | `false` | Sample System Tables<br>*since 2018-07-05* |

### CmPgPidWait

| Property | Default | Description |
|---|---|---|
| `CmPgPidWait.sample.clientRead` | `false` | Show wait event 'ClientRead', when the server is waiting for input from client.<br>*since 2026-11-15* |
| `CmPgPidWait.sample.systemThreads` | `true` | Show System PID's that executes in Postgres.<br>Note: Filter out where 'datname' is NULL.<br>*since 2026-11-15* |

### CmPgReplication

| Property | Default | Description |
|---|---|---|
| `CmPgReplication.alarm.system.if.reply_time_seconds.gt`<br>**ADVANCED** | `1800` | If 'reply_time_seconds' is greater than this value, send 'AlarmEventPgReplicationAge'.<br>*since 2026-11-14* |
| `CmPgReplication.alarm.system.if.total_lag_kb.gt`<br>**ADVANCED** | `102400` | If 'total_lag_kb' is greater than this value, send 'AlarmEventPgReplicationLag'.<br>*since 2026-11-14* |
| `CmPgReplication.update.primary` | `true` | Update Active Instance<br>*since 2026-11-15* |
| `CmPgReplication.update.primary.intervalInSec` | `300` | Update Active Instance, Every X second.<br>*since 2026-11-15* |

### CmPgRepSlots

| Property | Default | Description |
|---|---|---|
| `CmPgRepSlots.alarm.system.if.lag_kb.gt`<br>**ADVANCED** | `102400` | If 'lag_kb' is greater than this value, send 'AlarmEventPgReplicationLag'.<br>*since 2026-11-14* |
| `CmPgRepSlots.alarm.system.if.SlotInactive.minutes.gt`<br>**ADVANCED** | `60` | If a slot has been inactive for more than this many minutes, send 'AlarmEventPgReplicationSlot' (17: from inactive_since, before 17: since this collector first saw it inactive).<br>*since 2026-11-14* |
| `CmPgRepSlots.alarm.system.if.SlotWalStatus`<br>**ADVANCED** | `true` | If 'wal_status' of a slot is 'unreserved' or 'lost' (Postgres 13 and above), send 'AlarmEventPgReplicationSlot'.<br>*since 2026-11-14* |

### CmPgSequencesIo

| Property | Default | Description |
|---|---|---|
| `CmPgSequencesIo.sample.systemTables` | `false` | Sample System Tables<br>*since 2018-07-05* |

### CmPgSrvWait

| Property | Default | Description |
|---|---|---|
| `CmPgSrvWait.reset.profile.above.rows` | `10000` | When the pg_wait_sampling profile has more rows than this, reset it (it keeps every session that ever existed, and reading it costs more and more server CPU). Needs: GRANT EXECUTE ON FUNCTION pg_wait_sampling_reset_profile(). 0 = never reset.<br>*since 2026-11-15* |

### CmPgStatements

| Property | Default | Description |
|---|---|---|
| `CmPgStatements.ddlStore.parse.send.tables`<br>**ADVANCED** | `true` | Parse the SQL text of the top statements (by total time) and send the tables they use to the DDL Storage, so their DDL is saved in the recording.<br>*since 2026-11-29* |
| `CmPgStatements.ddlStore.parse.send.tables.top.total_time.rowcount`<br>**ADVANCED** | `10` rows | When `CmPgStatements.ddlStore.parse.send.tables` is true: how many of the top statements (sorted by total time in this sample) are parsed for table names.<br>*since 2022-03-05* |
| `CmPgStatements.if.missing.pg_stat_statements.createExtension`<br>**ADVANCED** | `true` | If the view `pg_stat_statements` is missing: try `CREATE EXTENSION pg_stat_statements` (works only if you are allowed to, and the library is in `shared_preload_libraries`). Used by CmPgStatements and CmPgStatementsSumDb.<br>*since 2021-04-01* |
| `CmPgStatements.sample.total_time.gt` | `1000` | Sample 'total_time' above<br>*since 2026-11-15* |

### CmPgStatementsSumDb

| Property | Default | Description |
|---|---|---|
| `CmPgStatementsSumDb.exclude.dbxtune`<br>**ADVANCED** | `true` | Exclude the statements of the users that PostgresTune is connected as (not when it connects as `postgres`, or when there is only one user in the DBMS).<br>*since 2022-09-05* |

### CmPgSubscription

| Property | Default | Description |
|---|---|---|
| `CmPgSubscription.alarm.system.if.SubscriptionErrors.gt`<br>**ADVANCED** | `0` | If a subscription got more than this number of new apply + table/sequence synchronization errors since the previous sample, send 'AlarmEventPgSubscriptionError'.<br>*since 2026-11-14* |

### CmPgTableBloat

| Property | Default | Description |
|---|---|---|
| `CmPgTableBloat.alarm.system.if.TableBloat.pct.gt`<br>**ADVANCED** | `50.0` | If the estimated bloat ('bloat_pct') of a table is above this percent (and the table is bigger than 'TableBloat TableSizeMb'), send 'AlarmEventPgTableBloat'.<br>*since 2026-11-14* |
| `CmPgTableBloat.alarm.system.if.TableBloat.tableSizeMb.gt`<br>**ADVANCED** | `1024.0` | Only tables bigger than this (MB, 'real_size_mb') are checked for 'TableBloat'.<br>*since 2026-11-14* |
| `CmPgTableBloat.minSizeMb`<br>**ADVANCED** | `1` MB | Minimum size (MB) of a table or B-Tree index to include in `CmPgTableBloat` (0 = include all).<br>*since 2026-12-17* |

### CmPgTables

| Property | Default | Description |
|---|---|---|
| `CmPgTables.sample.systemTables` | `false` | Sample System Tables<br>*since 2018-07-05* |

### CmPgTablesIo

| Property | Default | Description |
|---|---|---|
| `CmPgTablesIo.sample.systemTables` | `false` | Sample System Tables<br>*since 2018-07-05* |

### CmPgWaitSampling

| Property | Default | Description |
|---|---|---|
| `CmPgWaitSampling.disable.onSlowRefresh.count`<br>**ADVANCED** | `5` count | Disable CmPgSrvWait or CmPgPidWait after this many slow refreshes in a row (see `CmPgWaitSampling.disable.onSlowRefresh.ms`). Typically the login can't reset the pg_wait_sampling profile, so it only grows. It is enabled again at the next recording database rollover. 0 = never disable.<br>*since 2026-12-23* |
| `CmPgWaitSampling.disable.onSlowRefresh.ms`<br>**ADVANCED** | `2000` ms | A refresh of CmPgSrvWait or CmPgPidWait is slow when its SQL takes longer than this. A query timeout is always slow. Used by `CmPgWaitSampling.disable.onSlowRefresh.count`.<br>*since 2026-12-23* |
| `CmPgWaitSampling.if.missing.pg_wait_sampling_profile.createExtension`<br>**ADVANCED** | `true` | If the view `pg_wait_sampling_profile` is missing: try `CREATE EXTENSION pg_wait_sampling` (works only if you are allowed to, and the library is in `shared_preload_libraries`). Used by CmPgPidWait and CmPgSrvWait.<br>*since 2024-01-26* |

### CmPgWal

| Property | Default | Description |
|---|---|---|
| `CmPgWal.alarm.system.if.pg_waldir_total_size_mb.gt`<br>**ADVANCED** | `32768` | If 'pg_waldir_total_size_mb' is greater than or equal to this value (MB), send 'AlarmEventPgWalSizeHigh'. (The old name '...pg_waldir_total_size_mb.lt' is also read)<br>*since 2026-11-14* |
| `CmPgWal.alarm.system.if.pg_waldir_total_size_mb.lt`<br>**ADVANCED** |  | Old (misnamed) key of `CmPgWal.alarm.system.if.pg_waldir_total_size_mb.gt`: only read when the new key is not set, so existing configurations keep working.<br>*unit: MB, since 2024-05-29* |

### CmPgWalReceiver

| Property | Default | Description |
|---|---|---|
| `CmPgWalReceiver.alarm.system.if.ReplayDelay.sec.gt`<br>**ADVANCED** | `300` | If the standby applies the WAL more than this number of seconds late ('replay_delay_sec'), send 'AlarmEventPgStandbyLag'. (Only when it is behind in two samples in a row: an idle primary is not a delay)<br>*since 2026-11-14* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.blocking_lock_count.gt`<br>**ADVANCED** | `0` | If 'BlockingLockCount' is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.blocking_lock_count.minWaitTimeSec`<br>**ADVANCED** | `60.0` | If 'BlockingLockCount' is true; then we can filter on 'blocking_lock_wait_in_sec' (only if Postgres is version 14 or above)<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'version' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.gt`<br>**ADVANCED** | `3600` | If 'oldestOpenTranInSec' is greater than ## then send 'AlarmEventLongRunningTransaction'.<br>*since 2018-07-05* |
| `CmSummary.alarm.system.if.oldestStatementInSec.gt`<br>**ADVANCED** | `10800` | If 'oldestStatementInSec' is greater than ## then send 'AlarmEventLongRunningStatement'.<br>*since 2026-11-14* |
| `CmSummary.alarm.system.if.RoleChange`<br>**ADVANCED** | `true` | If the server switched between primary and standby since the previous sample (pg_is_in_recovery() changed), send 'AlarmEventPgRoleChange'.<br>*since 2026-11-14* |
| `CmSummary.getBlockingLockCount`<br>**ADVANCED** | `true` | Get the column blocking_lock_count (number of not granted locks in `pg_locks`) on every sample. Used by the blocking lock graph and alarm.<br>*since 2022-11-26* |

### CounterControllerPostgres

| Property | Default | Description |
|---|---|---|
| `CounterControllerPostgres.ipToHostCache.ttl.ms`<br>**ADVANCED** | `600000` ms | How long the host name of the Postgres server (DNS lookup of `inet_server_addr()`) is cached before it is looked up again.<br>*restart required, since 2022-11-26* |

### CounterSampleCatalogIteratorPostgres

| Property | Default | Description |
|---|---|---|
| `CounterSampleCatalogIteratorPostgres.pool.validateWhenIdleSec`<br>**ADVANCED** | `120` | Per-database connections (Table Info, Index Info, ... are read in every database): check that a pooled connection is alive (a round trip) only when it was unused this many seconds. Between samples it is used every sample interval, so normally there is no check; a connection that fails anyway is replaced and the database read once more. 0 = check at every use (as before), which costs 2 round trips per database and sample.<br>*since 2026-12-21* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.BackupHistory.issue.for.srv` |  | 'Backup History' in the Daily Summary Report: only flag it (FYI/WARNING) for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.BackupHistory.issue.skip.srv` |  | 'Backup History' in the Daily Summary Report: never flag it (FYI/WARNING) for the servers listed (regexp is used), for example development servers without backups. The section is still in the report. Before this rule the 'for' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.Postgres.Autovacuum.bigTableRows`<br>**ADVANCED** | `1000000` rows | Daily Summary Report, Postgres autovacuum advice: tables with at least this many live rows are 'big', the only ones checked for too high scale factors and for an upcoming forced (anti-wraparound) vacuum.<br>*since 2026-11-14* |
| `DailySummaryReport.Postgres.Autovacuum.freezeWarnPct`<br>**ADVANCED** | `50` percent | Daily Summary Report, Postgres autovacuum advice: warn for a big table when its transaction id (or multixact) age reaches this percent of `autovacuum_freeze_max_age` (or `autovacuum_multixact_freeze_max_age`).<br>*since 2026-11-14* |
| `DailySummaryReport.Postgres.Autovacuum.pctSamplesAboveTrigger`<br>**ADVANCED** | `25` percent | Daily Summary Report, Postgres autovacuum advice: a table counts as 'autovacuum not keeping up' or 'stale statistics' when its dead rows (or changed rows) were above autovacuum's start point in at least this percent of the samples.<br>*since 2026-11-14* |
| `DailySummaryReport.PostgresSrvWaitStats.samplePeriodInminutes` | `10` minutes | Daily Summary Report, Postgres wait statistics: the charts sum the wait time into periods of this many minutes.<br>*since 2024-01-26* |
| `DailySummaryReport.PostgresSrvWaitStats.top.count` | `20` | Daily Summary Report, Postgres wait statistics: number of wait events in the top list for the whole period.<br>*since 2024-01-26* |

### ExecPlanCachePostgres

| Property | Default | Description |
|---|---|---|
| `ExecPlanCachePostgres.cloudPlanLookup.enabled`<br>**ADVANCED** | `true` | Postgres plan cache: when a query_id is missing from both memory and MonDdlStorage, fetch sampled execution plans asynchronously from the configured Cloud provider API (for example GCP Cloud SQL Query Insights / Cloud Trace).<br>*since 2026-12-02* |
| `ExecPlanCachePostgres.cloudPlanLookup.initialLookbackSec`<br>**ADVANCED** | `900` seconds | Postgres plan cache: lookback window used on the very first batched Cloud API plan poll.<br>*since 2026-12-02* |
| `ExecPlanCachePostgres.cloudPlanLookup.negativeCacheTtlSec`<br>**ADVANCED** | `300` seconds | Postgres plan cache: how long to suppress repeated Cloud API lookups for a query_id that had no sampled plan in the latest batch.<br>*since 2026-12-02* |
| `ExecPlanCachePostgres.cloudPlanLookup.pollIntervalSec`<br>**ADVANCED** | `60` seconds | Postgres plan cache: minimum seconds between batched Cloud API plan polls.<br>*since 2026-12-02* |
| `ExecPlanCachePostgres.monDdlStorage.lookup.enabled`<br>**ADVANCED** | `true` | Postgres plan cache: when a query_id is not in memory (for example after a low-memory purge or restart), try to reload the plan from MonDdlStorage.<br>*since 2026-12-02* |
| `ExecPlanCachePostgres.planShapes.maxPerQueryId`<br>**ADVANCED** | `50` | Postgres plan cache: max number of different plan shapes stored in MonDdlStorage per query_id and day (the first plan as 'queryId', each other shape as 'queryId_shapeHash'). Protects against a statement whose plan keeps changing (or one plan per partition).<br>*since 2026-12-11* |

### Other (&lt;APP_NAME&gt;)

| Property | Default | Description |
|---|---|---|
| `<APP_NAME>.ObjectLookupInspectorPostgres.cursor.parse.send.tables`<br>**ADVANCED** | `true` | DDL Storage: when a cursor (pg_cursors) is looked up, parse its SQL statement and send the tables it uses to the DDL Storage too.<br>*since 2023-05-17* |
| `<APP_NAME>.ObjectLookupInspectorPostgres.function.parse.send.tables`<br>**ADVANCED** | `true` | DDL Storage: when a function or procedure is looked up, parse its source and send the tables it uses to the DDL Storage too.<br>*since 2023-01-20* |
| `<APP_NAME>.ObjectLookupInspectorPostgres.view.parse.send.tables`<br>**ADVANCED** | `true` | DDL Storage: when a view is looked up, parse its SQL text and send the tables it uses to the DDL Storage too.<br>*since 2022-03-05* |
| `<APP_NAME>.onMonConnect.set.dbms.option.`<br>**ADVANCED** |  | Prefix (starts with the application name) for Postgres session options set on each monitor connection: `PostgresTune.onMonConnect.set.dbms.option.work_mem=256MB` runs `SET SESSION work_mem = '256MB'`. `DEFAULT` = the server default, `noop` = not set. Built in: `work_mem` and `temp_buffers` = 128MB.<br>*since 2022-02-07* |

### PgBackupToolReader

| Property | Default | Description |
|---|---|---|
| `PgBackupToolReader.command` |  | Postgres on-prem: the command that lists the backups as JSON (pgbackrest ... info, barman -f json list-backups, barman-cloud-backup-list --format json, wal-g backup-list --json --detail). Blank = found from 'archive_command'. Runs on the DB host through the Host Monitor connection, as written (no sudo is added).<br>*since 2026-12-22* |
| `PgBackupToolReader.enabled` | `true` | Postgres on-prem: read the backup history from the backup tool (pgBackRest, Barman, barman-cloud, WAL-G) found in 'archive_command'.<br>*since 2026-12-22* |
| `PgBackupToolReader.sudo.user` | `postgres` | Postgres on-prem: the OS user the backup tool runs as (the command found from 'archive_command' is run with 'sudo -n -u &lt;user&gt;'). Blank = no sudo. Not used when the Host Monitor already logs in as this user.<br>*since 2026-12-22* |
| `PgBackupToolReader.timeout.seconds` | `60` seconds | Postgres on-prem: the longest a backup tool's list command may run (pgBackRest/WAL-G on object storage and Barman over ssh can be slow).<br>*since 2026-12-22* |
| `PgBackupToolReader.user.command` |  | Postgres on-prem: your own script that prints the backup history as JSON, for backups that are not made with pgBackRest, Barman, barman-cloud or WAL-G. Exit code 0 = the JSON is valid (also when a backup has failed), not 0 = the check itself failed and the output says why. Samples and the JSON format: resources/dbxcentral/scripts/pg_backup. Runs on the DB host through the Host Monitor connection, as written (no sudo is added). Used before 'PgBackupToolReader.command' and 'archive_command'.<br>*since 2026-12-22* |

### PostgresChattyStatements

| Property | Default | Description |
|---|---|---|
| `PostgresChattyStatements.roundTripMs`<br>**ADVANCED** | `0.3` ms | Daily Summary Report, Postgres chatty statements: the assumed cost of one client round trip, used for the estimated round trip time (calls * this).<br>*since 2026-11-08* |

### PostgresTopSql

| Property | Default | Description |
|---|---|---|
| `PostgresTopSql.exclude.<name>.mode` | `sum` | Daily Summary Report, Postgres top SQL: what exclude rule `<name>` (see `PostgresTopSql.exclude.<name>.sqlRegex`) does with its statements. `sum`: they are summed into one row per rule (database `(excluded)`, user = the rule name), ranked like any other statement, so their load is still visible. `discard`: they are left out (the section headers still say how many, and their share of the time).<br>*since 2026-12-20* |
| `PostgresTopSql.exclude.<name>.sqlRegex` |  | Daily Summary Report, Postgres top SQL: exclude rule `<name>` (any name without dots, for example `backup`): a regex that picks statements by their SQL text, for example `^\\s*COPY\\b` for pg_dump's COPY statements (in a properties file a backslash is written twice: a single `\s` is read as `s`). Case insensitive, searched for in the text (use `^` to match from the start). Rules are tried in name order, the first match wins. What happens to the statements is set by `PostgresTopSql.exclude.<name>.mode`. Each section lists the rules and how much they matched. The rules are also used in the Error Log section's table of logged slow statements (log_min_duration_statement / auto_explain).<br>*since 2026-12-20* |
| `PostgresTopSql.skip.dbname.csv` |  | Daily Summary Report, Postgres top SQL: comma separated database names whose statements are left out. Empty = none skipped.<br>*since 2022-02-07* |
| `PostgresTopSql.skip.username.csv` |  | Daily Summary Report, Postgres top SQL: comma separated user names whose statements are left out. Empty = none skipped.<br>*since 2022-02-07* |

### PostgresTune

| Property | Default | Description |
|---|---|---|
| `PostgresTune.objectIdCahe.bulkLoadOnStart`<br>**ADVANCED** | `true` | Load the object id to name cache for all databases when the collector connects, instead of looking up each id the first time it is needed.<br>*since 2022-11-26* |


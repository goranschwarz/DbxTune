# MySqlTune (MySQL / MariaDB) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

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
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.gt`<br>**ADVANCED** | `180` | If a connection has an open transaction ('HasOpenTxn' is Y), its Command is Sleep (it waits for the client) and 'TimeInStateSec' is greater than ## seconds then send 'AlarmEventHoldingLocksWhileWaitForClientInput'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.gt`<br>**ADVANCED** | `60` | If 'BlockingOthersMaxSec' is greater than ## seconds (and the connection is not blocked itself) then send 'AlarmEventMyBlockingSession'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If a statement is running and 'ExecTimeInSec' is greater than ## seconds then send 'AlarmEventMyLongRunningStatement'.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.program`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Skip connections where 'ProgramName' matches this regexp.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.user`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Skip connections where 'UserName' matches this regexp.<br>*since 2026-10-22* |
| `CmActiveStatements.sample.execPlan` | `true` | Get the execution plan (EXPLAIN FORMAT=JSON FOR CONNECTION) of statements that has run for a while. NOTE: this needs ALL global privileges for the login, otherwise it is turned off at the first try (with an INFO message in the log).<br>*since 2026-10-11* |
| `CmActiveStatements.sample.execPlan.minExecTimeInSec` | `5` | Only get the execution plan for statements that has run for more than ## seconds.<br>*since 2026-10-11* |
| `CmActiveStatements.sample.pidLocks` | `true` | Get the locks (row locks and metadata locks) of the connections that block others, or are blocked (the column 'PidLocks').<br>*since 2026-10-22* |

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

### CmChattyStatements

| Property | Default | Description |
|---|---|---|
| `CmChattyStatements.roundTripMs` | `0.3` | Estimated cost in milliseconds of one client/server round trip, used for column 'EstRoundTripMs' (executions * this value).<br>*since 2026-11-09* |
| `CmChattyStatements.sample.maxRowsExamined` | `100` | Only statements that examine at most ## rows per execution (average since the statement came into the digest table).<br>*since 2026-11-09* |
| `CmChattyStatements.sample.resyncMinutes` | `60` | Read ALL cheap statements (not only the ones executed since the previous sample) every ## minutes, and forget statements that are gone from the digest table.<br>*since 2026-11-09* |
| `CmChattyStatements.sample.topRows` | `20` | Keep the top ## statements by executions in this sample, and the top ## by rows sent in this sample.<br>*since 2026-11-09* |

### CmDeadlocks

| Property | Default | Description |
|---|---|---|
| `CmDeadlocks.alarm.system.on.Deadlocks`<br>**ADVANCED** | `true` | When new InnoDB deadlocks are captured, send 'AlarmEventDeadlock' with timeline image.<br>*since 2024-01-26* |
| `CmDeadlocks.sample.firstReadMinutes` | `15` | On first connect, keep LATEST DETECTED DEADLOCK if it occurred within the last ## minutes.<br>*since 2026-11-15* |
| `CmDeadlocks.sample.pendingReadSeconds` | `60` | Read SHOW ENGINE INNODB STATUS for ## seconds after lock_deadlocks increases.<br>*since 2026-11-15* |

### CmErrorLog

| Property | Default | Description |
|---|---|---|
| `CmErrorLog.alarm.system.on.Deadlock`<br>**ADVANCED** | `true` | On a deadlock (MY-012468), send 'AlarmEventErrorLogEntry' with severity WARNING. Only written if innodb_print_all_deadlocks=ON and log_error_verbosity=3.<br>*since 2026-10-12* |
| `CmErrorLog.alarm.system.on.Error`<br>**ADVANCED** | `true` | On any other message with Prio 'Error', send 'AlarmEventErrorLogEntry' with severity WARNING.<br>*since 2026-10-22* |
| `CmErrorLog.alarm.system.on.Error.skip.regex`<br>**ADVANCED** |  | If 'Error' is true; Skip it if the error code (MY-######) or the message matches this regexp. Empty = skip nothing.<br>*since 2026-10-22* |
| `CmErrorLog.alarm.system.on.ReplicationError`<br>**ADVANCED** | `true` | On a message with Prio 'Error' from replication (Subsystem 'Repl'), send 'AlarmEventErrorLogEntry' with severity WARNING.<br>*since 2026-10-22* |
| `CmErrorLog.sample.firstSample.hours` | `24` | The first sample (and the first after a reconnect) gets the error log for the last ## hours. After that: only what is new since the previous sample.<br>*since 2026-10-12* |

### CmReplication

| Property | Default | Description |
|---|---|---|
| `CmReplication.alarm.system.if.ApplyLagSec.gt`<br>**ADVANCED** | `300` | If 'ApplyLagSec' is greater than ## seconds (+ 'DesiredDelaySec' for a delayed replica) then send 'AlarmEventMyReplicationLag'.<br>*since 2026-10-22* |
| `CmReplication.alarm.system.if.IoThread.isNotRunning`<br>**ADVANCED** | `true` | If 'IoThread' (the receiver) is not ON (OFF or CONNECTING) then send 'AlarmEventMyReplicationStopped'. Severity ERROR if it stopped with an error, else WARNING.<br>*since 2026-10-22* |
| `CmReplication.alarm.system.if.SqlThread.isNotRunning`<br>**ADVANCED** | `true` | If 'SqlThread' (the applier) is not ON then send 'AlarmEventMyReplicationStopped'. Severity ERROR if it stopped with an error, else WARNING.<br>*since 2026-10-22* |

### CmSessionActivity

| Property | Default | Description |
|---|---|---|
| `CmSessionActivity.alarm.system.if.ChattySession.gt`<br>**ADVANCED** | `100.0` | If any session sends more than ## statements per second (column 'Questions') with few rows read each, for several samples in a row, then send alarm 'AlarmEventChattySession'. This is often an application doing N+1 (one tiny query per row of another query). It can also be a busy normal session (a connection pool, a queue consumer): confirm N+1 in the Daily Summary Report section 'Possible N+1 / Chatty Statements', which matches the repeated statement to the statement whose rows drive it.<br>*since 2026-11-09* |
| `CmSessionActivity.alarm.system.if.ChattySession.maxReadsPerRequest`<br>**ADVANCED** | `10.0` | If 'ChattySession' is true; Only if the session reads fewer than ## rows (HandlerReads) per statement (many cheap statements, not a batch job doing real work).<br>*since 2026-11-09* |
| `CmSessionActivity.alarm.system.if.ChattySession.samples`<br>**ADVANCED** | `3` | If 'ChattySession' is true; The session must be above the threshold in ## samples in a row.<br>*since 2026-11-09* |
| `CmSessionActivity.alarm.system.if.ChattySession.skip.program`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard PROGRAM_NAMEs listed (regexp is used). DbxTune's own session is always discarded.<br>*since 2026-11-09* |
| `CmSessionActivity.alarm.system.if.ChattySession.skip.user`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard USERs listed (regexp is used).<br>*since 2026-11-09* |

### CmStatements

| Property | Default | Description |
|---|---|---|
| `CmStatements.ddlStore.topRows` | `20` | In every sample: store information about the tables (columns, indexes and how they are used, sizes) that the ## statements with most time since the previous sample uses (statements on MySQL's own tables are not counted). The Daily Summary Report shows it with the statement. 0 = do not store.<br>*since 2026-10-23* |
| `CmStatements.sample.lastXminutes` | `30` | Only get the statements that has run in the last ## minutes (LAST_SEEN). 0 = all statements.<br>*since 2026-10-22* |
| `CmStatements.sample.querySampleText` | `true` | Get QUERY_SAMPLE_TEXT: an example of the statement, with the values (literals) it had. Set to false if the statements can have values that should not be stored.<br>*since 2026-10-22* |
| `CmStatements.sample.topRows` | `1000` | Only get the ## statements with most time (SUM_TIMER_WAIT since the server started, or since the digest table was truncated). 0 = all.<br>*since 2026-10-22* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.blocking_lock_count.gt`<br>**ADVANCED** | `0` | If 'COUNT_BLOCKING_WAIT' (number of sessions that waits for a row lock or a metadata lock) is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.blocking_lock_count.minWaitTimeSec`<br>**ADVANCED** | `60.0` | If 'BlockingLockCount' is true; then 'MAX_BLOCKING_WAIT_IN_SEC' (the session that has waited the longest) must also be greater than ## seconds.<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'version' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.gt`<br>**ADVANCED** | `1800` | If 'OLDEST_OPEN_TRAN_IN_SEC' is greater than ## seconds then send 'AlarmEventMyLongRunningTransaction'.<br>*since 2018-07-05* |

### CmSysDiskIo

| Property | Default | Description |
|---|---|---|
| `CmSysDiskIo.sample.latencyInMs`<br>**ADVANCED** | `true` | Divide the latency columns of `sys.x$io_global_by_file_by_latency` by 1,000,000 instead of showing the raw picosecond values. false = raw values.<br>*since 2018-07-05* |

### CmSysIndexStats

| Property | Default | Description |
|---|---|---|
| `CmSysIndexStats.sample.topRows` | `1000` | Only keep the ## most active indexes (by select+insert+update+delete latency since the server started). 0 = all indexes.<br>*since 2026-10-22* |

### CmSysSession

| Property | Default | Description |
|---|---|---|
| `CmSysSession.alarm.system.mandatory.contentList.forColName.program_name`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'program_name' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-29* |
| `CmSysSession.alarm.system.mandatory.contentList.forColName.program_name.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmSysSession.alarm.system.mandatory.contentList.forColName.program_name.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |
| `CmSysSession.alarm.system.mandatory.contentList.forColName.user`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'user' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-29* |
| `CmSysSession.alarm.system.mandatory.contentList.forColName.user.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmSysSession.alarm.system.mandatory.contentList.forColName.user.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |

### CmSysTableStats

| Property | Default | Description |
|---|---|---|
| `CmSysTableStats.ddlStore.topRows` | `10` | In every sample: store information about the ## tables with most total_latency, rows_fetched and io_read since the previous sample (columns, indexes and how they are used, sizes). A table is only stored once per recording. The Daily Summary Report shows it. 0 = do not store.<br>*since 2026-10-23* |
| `CmSysTableStats.sample.topRows` | `500` | Only keep the ## most active tables (by total_latency since the server started). 0 = all tables.<br>*since 2026-10-22* |

### CmTableSize

| Property | Default | Description |
|---|---|---|
| `CmTableSize.sample.topRows` | `200` | Only get the ## largest tables. 0 = all.<br>*since 2026-10-22* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.BackupHistory.issue.for.srv` |  | 'Backup History' in the Daily Summary Report: only flag it (FYI/WARNING) for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.BackupHistory.issue.skip.srv` |  | 'Backup History' in the Daily Summary Report: never flag it (FYI/WARNING) for the servers listed (regexp is used), for example development servers without backups. The section is still in the report. Before this rule the 'for' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.MySqlLongRunningStmnts.minBlockingInSec` | `10` seconds | Daily Summary Report, MySQL long running statements: list connections that blocked others (row or metadata locks, the root cause) for at least this long.<br>*since 2026-10-22* |
| `DailySummaryReport.MySqlLongRunningStmnts.minExecTimeInSec` | `10` seconds | Daily Summary Report, MySQL long running statements: list statements that ran for at least this long.<br>*since 2026-10-22* |
| `DailySummaryReport.MySqlLongRunningStmnts.minIdleTxnInSec` | `60` seconds | Daily Summary Report, MySQL long running statements: list transactions that were open at least this long while the connection did nothing.<br>*since 2026-10-22* |
| `DailySummaryReport.MySqlWaitStats.samplePeriodInminutes` | `10` minutes | Daily Summary Report, MySQL wait statistics: the chart sums the wait time per wait class into periods of this many minutes.<br>*since 2026-10-22* |

### MySqlChattyStatements

| Property | Default | Description |
|---|---|---|
| `MySqlChattyStatements.nplusone.skip.systemStmt`<br>**ADVANCED** | `true` | Daily Summary Report, MySQL chatty statements: statements with `IS_SYSTEM_STMT = Y` (MySQL's or DbxTune's own SQL) are listed but not taken as N+1. `false` = they are taken as N+1 too.<br>*since 2026-11-09* |

### MySqlConfig

| Property | Default | Description |
|---|---|---|
| `MySqlConfig.nonDefault.always`<br>**ADVANCED** | `basedir, datadir, socket, mysqlx_socket, pid_file, secure_file_priv, log_error, plugin_dir, tmpdir, lc_messages_dir, character_sets_dir, general_log_file, slow_query_log_file` | Comma separated list of MySQL variables that the installation must set (paths and files): they are never marked NonDefault.<br>*since 2026-10-22* |
| `MySqlConfig.nonDefault.skipWhenSetAtRuntime`<br>**ADVANCED** | `autocommit, character_set_client, character_set_connection, character_set_results, collation_connection, foreign_key_checks, unique_checks, sql_log_bin, sql_select_limit, net_read_timeout, net_write_timeout, transaction_isolation, transaction_read_only, time_zone` | Comma separated list of MySQL variables that clients and drivers set for their own session: when one of them is set at runtime it is not marked NonDefault.<br>*since 2026-10-22* |


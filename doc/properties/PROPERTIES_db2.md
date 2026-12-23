# Db2Tune (IBM Db2 LUW) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### BackupCheck

| Property | Default | Description |
|---|---|---|
| `BackupCheck.onRole` | `primary` | Servers with a standby: on which server a missing or old backup is reported (alarms and the Daily Summary Report). 'primary' = not on a standby, 'standby' = only on a standby (backups are taken there; do not use it for a server without a standby), 'any' = on every server. Follows the current role, also after a failover. SQL Server: the role of each database in its Availability Group, a database outside a group is always checked. A failed backup is always reported.<br>*since 2026-12-23* |

### CmActiveStatements

| Property | Default | Description |
|---|---|---|
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.gt`<br>**ADVANCED** | `180` | If a connection has an open unit of work with locks (UOW_STATE is UOWWAIT and NUM_LOCKS_HELD &gt; 0), and 'CLIENT_IDLE_SEC' is greater than ## seconds then send 'AlarmEventHoldingLocksWhileWaitForClientInput'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.gt`<br>**ADVANCED** | `60` | If 'BLOCKING_OTHERS_MAX_SEC' is greater than ## seconds (and the connection is not blocked itself) then send 'AlarmEventDb2BlockingSession'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If a statement is executing and 'EXEC_TIME_SEC' is greater than ## seconds then send 'AlarmEventDb2LongRunningStatement'.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.program`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Skip connections where 'APPLICATION_NAME' matches this regexp.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.user`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Skip connections where 'SESSION_AUTH_ID' matches this regexp.<br>*since 2026-10-22* |
| `CmActiveStatements.sample.applLocks` | `true` | Get the locks of the connections that block others, or are blocked (the column 'APPL_LOCKS').<br>*since 2026-11-15* |
| `CmActiveStatements.sample.execPlan` | `true` | Get the execution plan (EXPLAIN_FROM_SECTION) of statements that has run for a while. NOTE: this needs the explain tables and EXECUTE on SYSPROC.EXPLAIN_FROM_SECTION, otherwise it is turned off at the first try (with an INFO message in the log).<br>*since 2026-10-11* |
| `CmActiveStatements.sample.execPlan.minExecTimeInSec` | `5` | Only get the execution plan for statements that has run for more than ## seconds.<br>*since 2026-10-11* |
| `CmActiveStatements.sample.lastSqlText` | `true` | For a connection with an open unit of work that is not executing anything: get the text of its last statement from the package cache.<br>*since 2026-11-15* |

### CmBackups

| Property | Default | Description |
|---|---|---|
| `CmBackups.alarm.system.if.LAST_GOOD_AGE_HOURS.gt`<br>**ADVANCED** | `36` | If the newest good database backup (full, incremental or delta) is older than ## hours, or if there is no good database backup at all, then send 'AlarmEventOldBackup'.<br>*since 2026-10-23* |
| `CmBackups.alarm.system.if.LAST_STATUS.isFailed`<br>**ADVANCED** | `true` | If the newest database backup (of any kind) FAILED, then send 'AlarmEventLastBackupFailed'.<br>*since 2026-10-23* |

### CmChattyStatements

| Property | Default | Description |
|---|---|---|
| `CmChattyStatements.roundTripMs` | `0.3` | Estimated cost in milliseconds of one client/server round trip, used for column 'EstRoundTripMs' (executions * this value).<br>*since 2026-11-09* |
| `CmChattyStatements.sample.maxLogicalReads` | `100` | Only statements with at most ## buffer pool logical reads per execution (average since the statement came into the package cache).<br>*since 2026-11-15* |
| `CmChattyStatements.sample.resyncMinutes` | `60` | Read ALL cheap statements (not only the ones updated since the previous sample) every ## minutes, and forget statements that are gone from the package cache.<br>*since 2026-11-09* |
| `CmChattyStatements.sample.topRows` | `20` | Keep the top ## statements by executions in this sample, and the top ## by rows returned in this sample.<br>*since 2026-11-09* |

### CmDeadlocks

| Property | Default | Description |
|---|---|---|
| `CmDeadlocks.alarm.system.on.Deadlocks`<br>**ADVANCED** | `true` | When new deadlocks are read from the FOR LOCKING event monitor, send 'AlarmEventDeadlock' with timeline image.<br>*since 2024-01-26* |
| `CmDeadlocks.sample.firstReadMinutes` | `15` | On first connect, keep deadlock events from the last ## minutes.<br>*since 2026-11-15* |
| `CmDeadlocks.sample.pendingReadSeconds` | `120` | Poll the locking UE table for ## seconds after CmSummary.DEADLOCKS increases.<br>*since 2026-11-15* |

### CmErrorLog

| Property | Default | Description |
|---|---|---|
| `CmErrorLog.alarm.system.on.Error`<br>**ADVANCED** | `true` | On a message with severity C (Critical, severity ERROR) or E (Error, severity WARNING) for this database or the whole instance, send 'AlarmEventErrorLogEntry'.<br>*since 2026-10-22* |
| `CmErrorLog.alarm.system.on.Error.skip.regex`<br>**ADVANCED** |  | If 'Error' is true; Skip it if the message id (ADM####x) or the message matches this regexp. Empty = skip nothing.<br>*since 2026-10-22* |
| `CmErrorLog.sample.firstSample.hours` | `24` | The first sample (and the first after a reconnect) gets the notification log for the last ## hours. After that: only what is new since the previous sample.<br>*since 2026-10-12* |

### CmHadr

| Property | Default | Description |
|---|---|---|
| `CmHadr.alarm.system.if.HADR_CONNECT_STATUS.notConnected`<br>**ADVANCED** | `true` | If HADR_CONNECT_STATUS is not CONNECTED (on the primary) then send 'AlarmEventDb2Hadr'.<br>*since 2026-10-23* |
| `CmHadr.alarm.system.if.HADR_STATE.notPeer`<br>**ADVANCED** | `true` | If the standby is connected but HADR_STATE is not PEER (and HADR_SYNCMODE is not SUPERASYNC) then send 'AlarmEventDb2Hadr'.<br>*since 2026-10-23* |
| `CmHadr.alarm.system.if.HEARTBEAT_MISSED.gt`<br>**ADVANCED** | `1` | If more than ## heartbeats were missed in the sample (the diff of HEARTBEAT_MISSED) then send 'AlarmEventDb2Hadr'.<br>*since 2026-10-23* |
| `CmHadr.alarm.system.if.REPLAY_LAG_SEC.gt`<br>**ADVANCED** | `300` | If REPLAY_LAG_SEC (minus the configured STANDBY_REPLAY_DELAY) is greater than ## seconds then send 'AlarmEventDb2Hadr'.<br>*since 2026-10-23* |

### CmMonGetConnection

| Property | Default | Description |
|---|---|---|
| `CmMonGetConnection.alarm.system.if.ChattySession.gt`<br>**ADVANCED** | `100.0` | If any connection sends more than ## statements per second (column 'DYNAMIC_SQL_STMTS', the same unit as the other vendors) with few logical reads each, for several samples in a row, then send alarm 'AlarmEventChattySession'. This is often an application doing N+1 (one tiny query per row of another query). It can also be a busy normal session (a connection pool, a queue consumer): confirm N+1 in the Daily Summary Report section 'Possible N+1 / Chatty Statements', which matches the repeated statement to the statement whose rows drive it.<br>*since 2026-11-08* |
| `CmMonGetConnection.alarm.system.if.ChattySession.maxReadsPerRequest`<br>**ADVANCED** | `10.0` | If 'ChattySession' is true; Only if the connection does fewer than ## logical reads (BP_LOGICAL_READS) per statement (many cheap statements, not a batch job doing real work).<br>*since 2026-11-08* |
| `CmMonGetConnection.alarm.system.if.ChattySession.samples`<br>**ADVANCED** | `3` | If 'ChattySession' is true; The connection must be above the threshold in ## samples in a row.<br>*since 2026-11-08* |
| `CmMonGetConnection.alarm.system.if.ChattySession.skip.applName`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard APPLICATION_NAMEs listed (regexp is used). DbxTune's own connections are always discarded.<br>*since 2026-11-08* |
| `CmMonGetConnection.alarm.system.if.ChattySession.skip.authId`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard SESSION_AUTH_IDs listed (regexp is used).<br>*since 2026-11-08* |

### CmMonGetIndex

| Property | Default | Description |
|---|---|---|
| `CmMonGetIndex.sample.topRows` | `1000` | Only keep the ## most used indexes (by logical reads since the database was activated). 0 = all.<br>*since 2026-10-23* |

### CmMonGetTable

| Property | Default | Description |
|---|---|---|
| `CmMonGetTable.sample.topRows` | `500` | Only keep the ## most active tables (by rows read + inserted + updated + deleted since the database was activated). 0 = all.<br>*since 2026-10-23* |

### CmStatements

| Property | Default | Description |
|---|---|---|
| `CmStatements.ddlStore.topRows` | `20` | In every sample: store information about the tables (columns, indexes and how they are used, sizes) that the ## statements with most execution time since the previous sample uses (statements on Db2's own tables are not counted). The Daily Summary Report shows it with the statement. 0 = do not store.<br>*since 2026-10-23* |
| `CmStatements.sample.lastXminutes` | `30` | Only get the statements that has run in the last ## minutes (LAST_METRICS_UPDATE). 0 = all statements.<br>*since 2026-10-22* |
| `CmStatements.sample.stmtText` | `true` | Get STMT_TEXT. Static SQL and statements without parameter markers have the values in the text: set to false if they should not be stored.<br>*since 2026-10-24* |
| `CmStatements.sample.topRows` | `1000` | Only get the ## statements with most execution time (STMT_EXEC_TIME, since the statement came into the package cache). 0 = all.<br>*since 2026-10-22* |

### CmStoragePaths

| Property | Default | Description |
|---|---|---|
| `CmStoragePaths.alarm.system.if.FS_USED_PCT.gt`<br>**ADVANCED** | `90.0` | If 'FS_USED_PCT' (how full the file system of a storage path or a container is) is greater than ## percent then send 'AlarmEventLowOsDiskFreeSpace' (one per file system).<br>*since 2026-10-23* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.blocking_lock_count.gt`<br>**ADVANCED** | `0` | If 'LOCK_WAITERS' (number of applications that waits for a lock) is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.blocking_lock_count.minWaitTimeSec`<br>**ADVANCED** | `60.0` | If 'BlockingLockCount' is true; then 'MAX_LOCK_WAIT_SEC' (the application that has waited the longest) must also be greater than ## seconds.<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'VERSION' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |
| `CmSummary.alarm.system.if.DeadlockCount.gt`<br>**ADVANCED** | `0` | If 'DEADLOCKS' in a sample is greater than ## (and CmDeadlocks is not active), send 'AlarmEventDeadlock'.<br>*since 2026-12-01* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.gt`<br>**ADVANCED** | `1800` | If 'OLDEST_OPEN_TRAN_IN_SEC' is greater than ## seconds then send 'AlarmEventLongRunningTransaction'.<br>*since 2018-07-05* |

### CmTableSize

| Property | Default | Description |
|---|---|---|
| `CmTableSize.alarm.system.on.TableNotUsable`<br>**ADVANCED** | `true` | If a table has a PROBLEM (REORG PENDING, SET INTEGRITY PENDING, LOAD PENDING, NOT AVAILABLE...) then send 'AlarmEventDb2TableNotUsable'.<br>*since 2026-10-23* |
| `CmTableSize.alarm.system.on.TableNotUsable.skip.regex`<br>**ADVANCED** |  | A table with a PROBLEM (REORG PENDING, SET INTEGRITY PENDING, LOAD PENDING...) sends 'AlarmEventDb2TableNotUsable'. Skip the tables where 'schema.table' matches this regexp. Empty = skip nothing.<br>*since 2026-10-23* |
| `CmTableSize.sample.topRows` | `200` | Only get the ## biggest tables (the tables with a problem are always included). 0 = all.<br>*since 2026-10-22* |

### CmTableSpace

| Property | Default | Description |
|---|---|---|
| `CmTableSpace.alarm.system.if.TBSP_STATE.skip.regex`<br>**ADVANCED** | `.*_IN_PROGRESS.*` | If 'TBSP_STATE' is not NORMAL, then send 'AlarmEventDb2TablespaceState'. States that match this regular expression are skipped (by default: things that are going on and end by themselves, like REORG_IN_PROGRESS).<br>*since 2026-10-23* |
| `CmTableSpace.alarm.system.if.USED_PCT.gt`<br>**ADVANCED** | `90` | If a table space that can NOT grow (CAN_GROW is NO) has 'USED_PCT' above ## percent, or one that grows up to MAXSIZE has 'USED_PCT_OF_MAX' above ## percent, then send 'AlarmEventLowDbFreeSpace'. A table space with automatic storage or AUTORESIZE YES (CAN_GROW=YES) never raises this: see the tab 'Storage Paths'.<br>*since 2026-10-23* |

### CmTransactionLog

| Property | Default | Description |
|---|---|---|
| `CmTransactionLog.alarm.system.if.ARCHIVE_METHOD_STATUS.isFailing`<br>**ADVANCED** | `true` | If 'ARCHIVE_METHOD1_STATUS' or 'ARCHIVE_METHOD2_STATUS' is 0 (the last archive attempt failed) then send 'AlarmEventDb2LogArchiveFailed'.<br>*since 2026-10-23* |
| `CmTransactionLog.alarm.system.if.LOG_USED_PCT.gt`<br>**ADVANCED** | `80` | If 'LOG_USED_PCT' is greater than ## percent then send 'AlarmEventLowLogFreeSpace'. The alarm tells who holds the oldest transaction (at 100% all changes fail with SQL0964C).<br>*since 2026-10-23* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.Db2LongRunningStmnts.minBlockingInSec` | `10` seconds | Daily Summary Report, Db2 long running statements: list connections that blocked others (the root cause) for at least this long.<br>*since 2026-10-24* |
| `DailySummaryReport.Db2LongRunningStmnts.minExecTimeInSec` | `10` seconds | Daily Summary Report, Db2 long running statements: list statements that ran for at least this long.<br>*since 2026-10-24* |
| `DailySummaryReport.Db2LongRunningStmnts.minIdleTxnInSec` | `60` seconds | Daily Summary Report, Db2 long running statements: list idle open transactions (a unit of work holding locks while the connection waits for the client) that waited at least this long.<br>*since 2026-10-24* |
| `DailySummaryReport.Db2TimeSpent.samplePeriodInminutes` | `10` minutes | Daily Summary Report, Db2 time spent: the chart sums the time per metric into periods of this many minutes.<br>*since 2026-10-24* |

### Db2ChattyStatements

| Property | Default | Description |
|---|---|---|
| `Db2ChattyStatements.nplusone.skip.systemStmt`<br>**ADVANCED** | `true` | Daily Summary Report, Db2 chatty statements: statements with `IS_SYSTEM_STMT = Y` (Db2's or DbxTune's own SQL) are listed but not taken as N+1. `false` = they are taken as N+1 too.<br>*since 2026-11-08* |

### Db2Config

| Property | Default | Description |
|---|---|---|
| `Db2Config.check.maxDaysSinceBackup` | `7` days | Config check: warn when a database has had no good backup for more than this many days.<br>*since 2026-10-23* |
| `Db2Config.check.minTotalLogMb` | `1024` MB | Config check: report an issue when the total transaction log of a database (primary + secondary log files) is smaller than this.<br>*since 2026-10-23* |
| `Db2Config.nonDefault.registry.installation`<br>**ADVANCED** | `DB2COMM, DB2SYSTEM, DB2INSTPROF, DB2INSTDEF, DB2ADMINSERVER, DB2PATH, DB2_FED_LIBPATH, DB2AUTOSTART` | Comma separated list of Db2 registry variables that the installation sets: they are never marked NonDefault.<br>*since 2026-10-23* |


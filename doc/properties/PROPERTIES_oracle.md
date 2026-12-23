# OracleTune (Oracle) - properties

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
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.gt`<br>**ADVANCED** | `180` | If a session has an open transaction ('HasOpenTxn' is Y), is INACTIVE (it waits for the client) and 'ExecTimeInSec' is greater than ## seconds then send 'AlarmEventHoldingLocksWhileWaitForClientInput'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.gt`<br>**ADVANCED** | `60` | If 'BlockingOthersMaxSec' is greater than ## seconds (and the session is not blocked itself) then send 'AlarmEventOraBlockingSession'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If a session is ACTIVE and 'ExecTimeInSec' is greater than ## seconds then send 'AlarmEventOraLongRunningStatement'.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.module`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Skip sessions where 'MODULE' matches this regexp.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.program`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Skip sessions where 'PROGRAM' matches this regexp.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.username`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Skip sessions where 'USERNAME' matches this regexp.<br>*since 2026-10-11* |
| `CmActiveStatements.sample.execPlan` | `true` | Get the execution plan for active statements, using DBMS_XPLAN.DISPLAY_CURSOR (with run-time statistics, Peeked Binds, and the bind values in V$SQL_BIND_CAPTURE). A plan is only fetched once (they are cached), and max 5 new plans per sample.<br>*since 2026-10-11* |
| `CmActiveStatements.sample.execPlan.minExecTimeInSec` | `5` | Only get the execution plan for statements that has been executing for at least this number of seconds.<br>*since 2026-10-11* |
| `CmActiveStatements.sample.sessionDetails` | `true` | Get 'RowWaitRowid', 'PlsqlEntryObject', 'PlsqlCurrentObject', 'PgaUsedMb', 'TempUsedMb' and 'LongOpsInfo' for every session in the table (two statements per sample).<br>*since 2026-10-13* |
| `CmActiveStatements.sample.sidLocks` | `true` | Get the locks of every session in the table, from V$LOCK (one statement per sample, for all of them, and only when some session has an open transaction or is blocked). This fills 'SidLocks', 'SidLockCount' and the locks in 'BlockedSidsInfo'.<br>*since 2026-10-13* |
| `CmActiveStatements.sample.sidWaits` | `true` | Get what every session in the table has waited for, from V$SESSION_EVENT, V$SESSION_WAIT_HISTORY and V$SESS_TIME_MODEL (three statements per sample). This fills 'SidWaitInfo'.<br>*since 2026-10-13* |
| `CmActiveStatements.sample.sqlMonitor` | `true` | Get the SQL Monitor report (DBMS_SQLTUNE.REPORT_SQL_MONITOR) of the statements that has been executing for a while, max 3 per sample. This fills 'SqlMonitorReport'. NOTE: SQL Monitoring is a part of the Oracle TUNING PACK, which is an extra-cost license. So this is ONLY done when the property 'OracleTune.licensed.management.packs=DIAGNOSTIC+TUNING' is set (the default is NONE), and the database parameter 'control_management_pack_access' allows it.<br>*since 2026-10-13* |
| `CmActiveStatements.sample.sqlMonitor.minExecTimeInSec` | `10` | Only get the SQL Monitor report for statements that has been executing for at least this number of seconds. (Oracle starts to monitor a statement when it has used 5 seconds of CPU or I/O time, or when it runs in parallel.)<br>*since 2026-10-13* |

### CmArchiveDest

| Property | Default | Description |
|---|---|---|
| `CmArchiveDest.alarm.system.if.Status.in`<br>**ADVANCED** | `(ERROR\|DISABLED\|FULL\|BAD PARAM)` | If 'STATUS' matches this regexp then send 'AlarmEventOraArchiveDestError' (severity ERROR if the destination is MANDATORY, otherwise WARNING).<br>*since 2026-10-12* |

### CmChattyStatements

| Property | Default | Description |
|---|---|---|
| `CmChattyStatements.roundTripMs` | `0.3` | Estimated cost in milliseconds of one client/server round trip, used for column 'EstRoundTripMs' (executions * this value).<br>*since 2026-11-09* |
| `CmChattyStatements.sample.maxLogicalReads` | `100` | Only statements with at most ## BUFFER_GETS (logical reads) per execution (average since the statement was loaded).<br>*since 2026-11-15* |
| `CmChattyStatements.sample.resyncMinutes` | `60` | Read ALL cheap statements (not only the ones active since the previous sample) every ## minutes, and forget statements that are gone from V$SQLSTATS.<br>*since 2026-11-09* |
| `CmChattyStatements.sample.topRows` | `20` | Keep the top ## statements by executions in this sample, and the top ## by rows in this sample.<br>*since 2026-11-09* |

### CmDataFiles

| Property | Default | Description |
|---|---|---|
| `CmDataFiles.alarm.system.if.BackupModeInHours.gt`<br>**ADVANCED** | `12.0` | If 'BACKUP_MODE_HOURS' is greater than ##.# hours then send 'AlarmEventOraDataFileProblem'.<br>*since 2026-10-12* |
| `CmDataFiles.alarm.system.if.CorruptBlocks.gt`<br>**ADVANCED** | `0` | If 'CORRUPT_BLOCKS' is greater than ## then send 'AlarmEventOraDataFileProblem'.<br>*since 2026-10-12* |
| `CmDataFiles.alarm.system.if.NeedsRecovery`<br>**ADVANCED** | `true` | If 'NEEDS_RECOVERY' is YES, or 'FILE_ERROR' has a value (other than 'OFFLINE NORMAL'), then send 'AlarmEventOraDataFileProblem'.<br>*since 2026-10-12* |
| `CmDataFiles.alarm.system.if.Status.notIn`<br>**ADVANCED** | `(ONLINE\|SYSTEM)` | If 'STATUS' does NOT match this regexp then send 'AlarmEventOraDataFileProblem'.<br>*since 2026-10-12* |
| `CmDataFiles.alarm.system.skip.tablespaces`<br>**ADVANCED** |  | Skip files where 'TABLESPACE_NAME' (in a CDB also 'container:TABLESPACE_NAME') matches this regexp. For example a tablespace that is offline on purpose.<br>*since 2026-10-12* |

### CmDataGuard

| Property | Default | Description |
|---|---|---|
| `CmDataGuard.alarm.system.if.ApplyLagInSec.gt`<br>**ADVANCED** | `900.0` | If 'APPLY_LAG_SEC' is greater than ## seconds then send 'AlarmEventOraDataGuard'.<br>*since 2026-10-12* |
| `CmDataGuard.alarm.system.if.GapSequences.gt`<br>**ADVANCED** | `5` | If 'TRANSPORT_SEQ_GAP' or 'APPLY_SEQ_GAP' is greater than ## log sequences then send 'AlarmEventOraDataGuard'.<br>*since 2026-10-12* |
| `CmDataGuard.alarm.system.if.GapStatus.in`<br>**ADVANCED** | `(.*UNRESOLVABLE.*)` | If 'StandbyDestError' is on; also send the alarm if 'GAP_STATUS' matches this regexp.<br>*since 2026-10-12* |
| `CmDataGuard.alarm.system.if.Status.in`<br>**ADVANCED** | `(ERROR\|DISABLED\|FULL\|BAD PARAM)` | If 'STATUS' matches this regexp (or 'GAP_STATUS' matches the one below) then send 'AlarmEventOraDataGuard'.<br>*since 2026-10-12* |
| `CmDataGuard.alarm.system.if.TransportLagInSec.gt`<br>**ADVANCED** | `300.0` | If 'TRANSPORT_LAG_SEC' is greater than ## seconds then send 'AlarmEventOraDataGuard'.<br>*since 2026-10-12* |
| `CmDataGuard.alarm.system.untested.enabled`<br>**ADVANCED** | `false` | The alarms below has NOT been tested against a real standby database (only with made up rows). They are all OFF until this is set to true. Look at the numbers in the tab first: are they right for your standby?<br>*since 2026-10-12* |

### CmDeadlocks

| Property | Default | Description |
|---|---|---|
| `CmDeadlocks.alarm.system.on.Deadlocks`<br>**ADVANCED** | `true` | On ORA-00060 trace capture, send 'AlarmEventDeadlock' with timeline image (replaces CmErrorLog's plain-text ORA-00060 alarm).<br>*since 2024-01-26* |
| `CmDeadlocks.sample.firstReadMinutes` | `15` | On first connect, keep ORA-00060 traces from the last ## minutes (without firing alarms for old deadlocks).<br>*since 2026-11-15* |

### CmErrorLog

| Property | Default | Description |
|---|---|---|
| `CmErrorLog.alarm.system.on.Deadlock`<br>**ADVANCED** | `true` | On ORA-00060 (Deadlock detected), send 'AlarmEventErrorLogEntry' with severity WARNING.<br>*since 2026-10-12* |
| `CmErrorLog.alarm.system.on.InternalError`<br>**ADVANCED** | `true` | On an incident (MESSAGE_TYPE is INCIDENT_ERROR), or when the message matches the regexp below, send 'AlarmEventErrorLogEntry' with severity ERROR.<br>*since 2026-10-12* |
| `CmErrorLog.alarm.system.on.InternalError.regex`<br>**ADVANCED** | `ORA-0*(600\|603\|7445)(?![0-9])` | If 'InternalError' is true; The message is an internal error if it matches this regexp. (the first group must be the error number)<br>*since 2026-10-12* |
| `CmErrorLog.alarm.system.on.InternalError.skip.regex`<br>**ADVANCED** | `ORA[- ]0*(700\|800)(?![0-9])` | If 'InternalError' is true; Skip it if the message or PROBLEM_KEY matches this regexp. Default is the 'soft' errors ORA-00700 and ORA-00800.<br>*since 2026-10-12* |
| `CmErrorLog.alarm.system.on.MaxProcessesOrSessions`<br>**ADVANCED** | `true` | On ORA-00020 (maximum number of processes exceeded) or ORA-00018 (maximum number of sessions exceeded), send 'AlarmEventConfigResourceIsUsedUp'.<br>*since 2026-10-12* |
| `CmErrorLog.alarm.system.on.OraError`<br>**ADVANCED** | `true` | When the message matches the regexp below, send 'AlarmEventErrorLogEntry' with severity WARNING.<br>*since 2026-10-12* |
| `CmErrorLog.alarm.system.on.OraError.regex`<br>**ADVANCED** | `ORA-0*(1555\|4030\|4031\|4036\|1578\|376\|1113\|1114\|1115\|1122\|1157\|257\|16014\|16038\|19809\|19815\|165[2-5]\|1688\|30036\|1092\|47[0-9]\|27072\|27102\|2730[0-3])(?![0-9])` | If 'OraError' is true; The ORA- errors to send an alarm for. (the first group must be the error number)<br>*since 2026-10-12* |
| `CmErrorLog.sample.firstSample.hours` | `24` | The first sample (and the first after a reconnect) gets the alert log for the last ## hours. After that: only what is new since the previous sample.<br>*since 2026-10-12* |
| `CmErrorLog.sample.slowQuery.postponeTime` | `3600` | If reading the alert log is slow (see above), only read it every ## seconds.<br>*since 2026-10-12* |
| `CmErrorLog.sample.slowQuery.thresholdInMs` | `2000` | If reading the alert log takes longer than ## milliseconds, the 'Postpone Time' is changed to the value below (to not put load on the DBMS).<br>*since 2026-10-12* |

### CmIndexUsage

| Property | Default | Description |
|---|---|---|
| `CmIndexUsage.sample.topRows` | `500` | Only get the ## biggest indexes (this to limit how much is fetched and stored on systems with many indexes).<br>*since 2026-10-12* |

### CmInvalidObjects

| Property | Default | Description |
|---|---|---|
| `CmInvalidObjects.alarm.system.if.InvalidObjects.gt`<br>**ADVANCED** | `999999` | If a schema has more than ## INVALID objects of a type then send 'AlarmEventOraInvalidObjects'. The default (999999) means: never.<br>*since 2026-10-12* |
| `CmInvalidObjects.alarm.system.if.UnusableIndexes.gt`<br>**ADVANCED** | `0` | If a schema has more than ## UNUSABLE indexes (or index partitions) then send 'AlarmEventOraInvalidObjects'.<br>*since 2026-10-12* |
| `CmInvalidObjects.alarm.system.skip.owner`<br>**ADVANCED** | `(SYS\|SYSTEM\|PUBLIC\|XDB\|MDSYS\|CTXSYS\|ORDSYS\|ORDDATA\|ORDPLUGINS\|OLAPSYS\|WMSYS\|LBACSYS\|DVSYS\|DVF\|GSMADMIN_INTERNAL\|APPQOSSYS\|OJVMSYS\|AUDSYS\|DBSNMP\|DBSFWUSER\|OUTLN\|EXFSYS\|SI_INFORMTN_SCHEMA\|FLOWS_FILES\|APEX_.*\|GGSYS\|SYSMAN)` | For both alarms: skip schemas where 'OWNER' matches this regexp. The default is the schemas that comes with Oracle.<br>*since 2026-10-12* |

### CmLongOps

| Property | Default | Description |
|---|---|---|
| `CmLongOps.sample.staleMinutes` | `10` | Do not show operations that has not been updated for ## minutes. (an operation that was interrupted stays in V$SESSION_LONGOPS as 'not finished')<br>*since 2026-10-12* |

### CmOpenCursors

| Property | Default | Description |
|---|---|---|
| `CmOpenCursors.alarm.system.if.UsedPct.gt`<br>**ADVANCED** | `90.0` | If 'USED_PCT' (open cursors in percent of the parameter 'open_cursors') is greater than ##.# for any session then send 'AlarmEventConfigResourceIsLow'. One alarm per container, for the session that is closest to the limit.<br>*since 2026-10-12* |
| `CmOpenCursors.sample.topRows` | `20` | Only get the ## sessions that has most cursors open.<br>*since 2026-10-12* |

### CmPdbs

| Property | Default | Description |
|---|---|---|
| `CmPdbs.alarm.system.if.OpenMode.in`<br>**ADVANCED** | `(MOUNTED\|MIGRATE)` | If 'OPEN_MODE' matches this regexp, or if 'RESTRICTED' is YES, then send 'AlarmEventOraPdbNotOpen'. Only on a PRIMARY database.<br>*since 2026-10-12* |
| `CmPdbs.alarm.system.if.OpenMode.skip.names`<br>**ADVANCED** | `(PDB.SEED)` | If 'PdbNotOpen' is true; Skip containers where 'NAME' matches this regexp. Example: (PDB.SEED\|TEST.*)<br>*since 2026-10-12* |

### CmRecoveryArea

| Property | Default | Description |
|---|---|---|
| `CmRecoveryArea.alarm.system.if.NetUsedPct.gt`<br>**ADVANCED** | `85.0` | If 'NET_USED_PCT' (used - reclaimable) is greater than ##.# Percent then send 'AlarmEventOraRecoveryAreaLowFreeSpace'.<br>*since 2026-10-12* |

### CmRedoLog

| Property | Default | Description |
|---|---|---|
| `CmRedoLog.alarm.system.if.AllLogsWaitingForArchiveInSec.gt`<br>**ADVANCED** | `60` | In ARCHIVELOG mode: if ALL redo log groups except the current one have been waiting to be archived for more than ## seconds (the archiver is stuck) then send 'AlarmEventOraRedoLogProblem'.<br>*since 2026-10-12* |
| `CmRedoLog.alarm.system.if.LogMember.is.INVALID`<br>**ADVANCED** | `true` | If 'INVALID_MEMBERS' is above 0 (a redo log file that Oracle can not use) then send 'AlarmEventOraRedoLogProblem'. Severity ERROR if all members of the group are invalid, otherwise WARNING.<br>*since 2026-10-12* |

### CmResourceLimit

| Property | Default | Description |
|---|---|---|
| `CmResourceLimit.alarm.system.if.UsedPct.gt`<br>**ADVANCED** | `90.0` | If 'USED_PCT' is greater than ##.# Percent then send 'AlarmEventConfigResourceIsLow'.<br>*since 2026-10-12* |
| `CmResourceLimit.alarm.system.if.UsedPct.resourceNames`<br>**ADVANCED** | `(processes\|sessions)` | If 'UsedPct' is true; Only check resources where 'RESOURCE_NAME' matches this regexp.<br>*since 2026-10-12* |

### CmRestorePoints

| Property | Default | Description |
|---|---|---|
| `CmRestorePoints.alarm.system.if.GuaranteedRestorePointAgeInHours.gt`<br>**ADVANCED** | `48.0` | If 'GUARANTEED' is YES and 'AGE_HOURS' is greater than ##.# hours then send 'AlarmEventOraRestorePointOld'. A guaranteed restore point keeps flashback logs until it is dropped, and fills the recovery area.<br>*since 2026-10-12* |

### CmRmanBackup

| Property | Default | Description |
|---|---|---|
| `CmRmanBackup.alarm.system.if.LastBackup.is.FAILED`<br>**ADVANCED** | `true` | If the newest finished RMAN job of any 'INPUT_TYPE' has STATUS 'FAILED' or 'COMPLETED WITH ERRORS' then send 'AlarmEventOraLastBackupFailed'. (jobs older than 'CmRmanBackup.sample.days' days are not checked)<br>*since 2026-10-12* |
| `CmRmanBackup.alarm.system.if.LastDbBackupAgeInHours.gt`<br>**ADVANCED** | `36` | If the last successful RMAN database backup is older than ## hours (or if there is none) then send 'AlarmEventOraOldBackup'. No alarm if the database has no RMAN backup jobs at all.<br>*since 2026-10-12* |
| `CmRmanBackup.alarm.system.if.LastDbBackupAgeInHours.inputTypes`<br>**ADVANCED** | `DB (FULL\|INCR)` | If 'LastDbBackupAgeInHours' is true; What counts as a database backup: 'INPUT_TYPE' must match this regexp. To only accept full backups: 'DB FULL'<br>*since 2026-10-12* |
| `CmRmanBackup.sample.days` | `7` | Show the RMAN backup jobs that started in the last ## days. (the last successful job, and the last finished job, of every type is always shown)<br>*since 2026-10-12* |

### CmSchedulerJobs

| Property | Default | Description |
|---|---|---|
| `CmSchedulerJobs.alarm.system.if.JobFailed.ageInHours.lt`<br>**ADVANCED** | `24` | If 'LAST_RUN_STATUS' is FAILED, and 'LAST_RUN_AGE_HOURS' is less than ## hours, then send 'AlarmEventOraJobFailed'. The alarm goes away when a later run succeeds, or when the failed run is older than this.<br>*since 2026-10-12* |
| `CmSchedulerJobs.alarm.system.if.State.in`<br>**ADVANCED** | `(BROKEN\|FAILED\|CHAIN_STALLED)` | If 'STATE' matches this regexp then send 'AlarmEventOraJobFailed': the job will not run again until someone fixes it.<br>*since 2026-10-12* |
| `CmSchedulerJobs.alarm.system.skip.jobs`<br>**ADVANCED** | `(SYS.BSLN_MAINTAIN_STATS_JOB)` | Skip jobs where 'OWNER.JOB_NAME' (in a CDB also 'container:OWNER.JOB_NAME') matches this regexp. Default is a job that comes with Oracle, and that fails every week on a plain 11.2 installation.<br>*since 2026-10-12* |
| `CmSchedulerJobs.sample.runDetailsDays` | `31` | How many days back in the log of the Scheduler (DBA_SCHEDULER_JOB_RUN_DETAILS) to look for the last run of a job. A lower value is faster on a system where the jobs run very often.<br>*since 2026-10-12* |

### CmSegmentSize

| Property | Default | Description |
|---|---|---|
| `CmSegmentSize.sample.topRows` | `200` | Only get the ## biggest segments (this to limit how much is fetched and stored on systems with many segments).<br>*since 2026-10-12* |

### CmSegmentStats

| Property | Default | Description |
|---|---|---|
| `CmSegmentStats.ddlStore.topRows` | `10` | In every sample: store information about the tables (columns, statistics, indexes, sizes) of the ## segments with most LOGICAL_READS, PHYSICAL_READS, DB_BLOCK_CHANGES and ROW_LOCK_WAITS since the previous sample (a table is only stored once per recording). The Daily Summary Report shows it under 'Top Tables and Indexes'. 0 = do not store.<br>*since 2026-10-14* |
| `CmSegmentStats.sample.topRows` | `500` | Only get the ## segments that has most reads and writes: LOGICAL_READS + PHYSICAL_READS + PHYSICAL_WRITES since the instance was started (this to limit how much is fetched and stored on systems with many segments). On top of that, the 100 segments with most waits are always fetched: ROW_LOCK_WAITS + ITL_WAITS + BUFFER_BUSY_WAITS.<br>*since 2026-10-12* |

### CmSessions

| Property | Default | Description |
|---|---|---|
| `CmSessions.alarm.system.if.ChattySession.gt`<br>**ADVANCED** | `100.0` | If any session sends more than ## statements per second (the smaller of the columns 'ROUNDTRIPS' and 'EXECUTIONS': a session fetching many rows has many round trips, a PL/SQL loop many executions; the same unit as the other vendors) with few logical reads each, for several samples in a row, then send alarm 'AlarmEventChattySession'. This is often an application doing N+1 (one tiny query per row of another query). It can also be a busy normal session (a connection pool, a queue consumer): confirm N+1 in the Daily Summary Report section 'Possible N+1 / Chatty Statements', which matches the repeated statement to the statement whose rows drive it.<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.maxReadsPerRequest`<br>**ADVANCED** | `10.0` | If 'ChattySession' is true; Only if the session does fewer than ## logical reads per statement (many cheap statements, not a batch job doing real work).<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.samples`<br>**ADVANCED** | `3` | If 'ChattySession' is true; The session must be above the threshold in ## samples in a row.<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.skip.program`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard PROGRAMs listed (regexp is used). DbxTune's own connections are always discarded.<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.skip.username`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard USERNAMEs listed (regexp is used).<br>*since 2026-11-08* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.OSUSER`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'OSUSER' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.OSUSER.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.OSUSER.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.PROGRAM`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'PROGRAM' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.PROGRAM.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.PROGRAM.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.USERNAME`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'USERNAME' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.USERNAME.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-06-20* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.USERNAME.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-06-20* |

### CmSqlStats

| Property | Default | Description |
|---|---|---|
| `CmSqlStats.ddlStore.topRows` | `20` | In every sample: store the execution plan, and information about the tables it uses, for the ## statements with most ELAPSED_TIME since the previous sample (a plan and a table is only stored once per recording). 0 = do not store.<br>*since 2026-10-13* |
| `CmSqlStats.sample.afterPrevSample` | `false` | Only show executions that has accured after the previous sample.<br>Note: Diff calculations will only be accurate if a row/record is present in previous samples.<br>If previous record was not present diff counters will be the same as the absolute value, and rate is simply calculated by taking the diff counter divided by sample time<br>*since 2026-06-20* |
| `CmSqlStats.sample.extraWhereClause` | `BUFFER_GETS > 100` | Add extra where clause to the query that fetches information.<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>*since 2026-06-20* |
| `CmSqlStats.sample.lastXminutes` | `true` | Only show executions that has accured at the last X minutes (default is 10 minutes).<br>Note: This will just restrict number or rows a bit, It's probably better than 'Show only SQL executed since last sample time' but same rules applies.<br>Note: Number of minutes can be changed using the property: `CmSqlStats.sample.lastXminutes.time`<br>*since 2026-06-20* |
| `CmSqlStats.sample.lastXminutes.time` | `30` | Number of minutes to show if this is enabled (default is 10 minutes).<br>*since 2026-06-20* |
| `CmSqlStats.sample.topRows` | `1000` | Only get the ## statements that has most BUFFER_GETS (this to limit how much is fetched and stored on systems with many statements).<br>*since 2026-10-11* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.blocking_lock_count.gt`<br>**ADVANCED** | `0` | If 'COUNT_BLOCKING_WAIT' (number of sessions that are blocked by another session) is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.blocking_lock_count.minWaitTimeSec`<br>**ADVANCED** | `60.0` | If 'BlockingLockCount' is true; then 'MAX_BLOCKING_WAIT_IN_SEC' (the session that has been blocked the longest) must also be greater than ## seconds.<br>*since 2026-10-11* |
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'VERSION' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.gt`<br>**ADVANCED** | `1800` | If 'OLDEST_OPEN_TRAN_IN_SEC' is greater than ## seconds then send 'AlarmEventLongRunningTransaction'.<br>*since 2018-07-05* |

### CmTablespaces

| Property | Default | Description |
|---|---|---|
| `CmTablespaces.alarm.system.if.FreeMb.lt`<br>**ADVANCED** |  | If 'FREE_MB' is less than ## MB then send 'AlarmEventOraTablespaceLowFreeSpace'. format: tablespace1=#, tablespace2=#, .*=# (Note: the 'tablespace' can use regexp, in a CDB also 'pdbName:tablespace', and the FIRST entry that matches is used)<br>*since 2026-10-11* |
| `CmTablespaces.alarm.system.if.UsedPct.gt`<br>**ADVANCED** | `.*=95` | If 'USED_PCT' is greater than ##.# Percent then send 'AlarmEventOraTablespaceLowFreeSpace'. format: tablespace1=#, tablespace2=#, .*=# (Note: the 'tablespace' can use regexp, in a CDB also 'pdbName:tablespace', and the FIRST entry that matches is used)<br>*since 2026-10-11* |
| `CmTablespaces.alarm.system.skip.contents`<br>**ADVANCED** | `(TEMPORARY\|UNDO)` | Skip tablespaces where 'CONTENTS' matches this regexp (TEMPORARY and UNDO tablespaces are normally full, the space is reused when needed).<br>*since 2026-10-11* |

### CmTempSegUsage

| Property | Default | Description |
|---|---|---|
| `CmTempSegUsage.alarm.system.if.TempInUsePct.gt`<br>**ADVANCED** | `90.0` | If 'IN_USE_PCT' of a temporary tablespace (what is in use right now, in percent of how big it can get) is greater than ##.# Percent then send 'AlarmEventOraTablespaceLowFreeSpace'.<br>*since 2026-10-12* |

### CmUndoStat

| Property | Default | Description |
|---|---|---|
| `CmUndoStat.sample.hours` | `1` | Show the 10 minute periods of V$UNDOSTAT that started in the last ## hours. (Oracle keeps 4 days)<br>*since 2026-10-12* |

### CmUserAccounts

| Property | Default | Description |
|---|---|---|
| `CmUserAccounts.alarm.system.if.AccountStatus.is.LOCKED_TIMED`<br>**ADVANCED** | `true` | If 'ACCOUNT_STATUS' has LOCKED(TIMED) (the account was locked by too many failed logins) then send 'AlarmEventOraAccountProblem'.<br>*since 2026-10-12* |
| `CmUserAccounts.alarm.system.if.PasswordExpiresInDays.lt`<br>**ADVANCED** | `14` | If 'EXPIRES_IN_DAYS' is less than ## days, for an account that a DBA has not locked (so not for LOCKED, but for OPEN, EXPIRED(GRACE), EXPIRED and LOCKED(TIMED)), then send 'AlarmEventOraAccountProblem'.<br>*since 2026-10-12* |
| `CmUserAccounts.alarm.system.skip.username`<br>**ADVANCED** | `(SYS)` | For both alarms: skip accounts where 'USERNAME' matches this regexp. Example: (SYS\|DBSNMP\|APP_.*)<br>*since 2026-10-12* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.OracleWaitStats.samplePeriodInminutes` | `10` minutes | Daily Summary Report, Oracle wait statistics: the chart sums the user sessions' wait time per wait class into periods of this many minutes.<br>*since 2026-10-12* |

### OracleChattyStatements

| Property | Default | Description |
|---|---|---|
| `OracleChattyStatements.nplusone.skip.parsingSchema`<br>**ADVANCED** | `SYS` | Daily Summary Report, Oracle chatty statements: statements parsed by a schema matching this regexp (mostly Oracle's own recursive SQL) are listed but not taken as N+1. Empty = none skipped.<br>*since 2026-11-08* |

### OracleConfig

| Property | Default | Description |
|---|---|---|
| `OracleConfig.check.auditTrail.sizeInMb.gt` | `1024` MB | Config check: report an issue when the audit trail (`SYS.AUD$`, `SYS.FGA_LOG$` and the `AUDSYS` schema) is larger than this.<br>*since 2026-10-12* |
| `OracleConfig.nonDefault.always`<br>**ADVANCED** | `control_files, compatible, diagnostic_dest, audit_file_dest, dispatchers, local_listener, undo_tablespace, enable_pluggable_database, db_recovery_file_dest, db_recovery_file_dest_size, log_archive_dest_1` | Comma separated list of Oracle parameters that the installer (DBCA) sets: they are never marked NonDefault.<br>*since 2026-10-16* |

### OracleJobSchedulerExtractor

| Property | Default | Description |
|---|---|---|
| `OracleJobSchedulerExtractor.daysToCopy` | `30` days | Job Scheduler: how many days of the Oracle Scheduler job log (runs, errors) are copied into the recording at database rollover (and by the Job Scheduler report). Less than 1 = the default.<br>*since 2026-10-13* |

### OracleTune

| Property | Default | Description |
|---|---|---|
| `OracleTune.licensed.management.packs` | `NONE` | The Oracle management packs your organization has a license for: `NONE`, `DIAGNOSTIC` or `DIAGNOSTIC+TUNING` (same values as the parameter `control_management_pack_access`, anything else = `NONE`). Views and packages of a pack (ASH, AWR, ...) are only used when both this property and the database parameter allow it.<br>*since 2026-10-12* |
| `OracleTune.onPcsDatabaseRollover.captureJobScheduler` | `true` | Before the recording database rolls over: copy the log of the Oracle Scheduler jobs into the recording, for the Daily Summary Report.<br>*since 2026-10-13* |


# AseTune (Sybase/SAP ASE) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### Any Counter Model (&lt;CM_NAME&gt;)

| Property | Default | Description |
|---|---|---|
| `<CM_NAME>.nonConfiguredMonitoringAllowed`<br>**ADVANCED** |  | Sample the Counter Model even when the ASE configuration it needs (for example 'enable monitoring') is not set (some columns are then empty or zero).<br>*since 2013-06-28* |

### AseDbSize

| Property | Default | Description |
|---|---|---|
| `AseDbSize.alarm.DaysToFull.data.error` | `7` days | Daily Summary Report, database space forecast: a database whose DATA is predicted to be full within this many days is CRITICAL, and an alarm is raised (see `AseDbSize.alarm.DaysToFull.enable`).<br>*since 2026-03-14* |
| `AseDbSize.alarm.DaysToFull.data.warning` | `14` days | Daily Summary Report, database space forecast: a database whose DATA is predicted to be full within this many days is marked WARNING in the report (no alarm).<br>*since 2026-03-14* |
| `AseDbSize.alarm.DaysToFull.enable` | `true` | Daily Summary Report, database space forecast: raise an alarm for each database predicted to be full within the CRITICAL days. `false` = only shown in the report.<br>*since 2026-03-14* |
| `AseDbSize.alarm.DaysToFull.log.error` | `7` days | Daily Summary Report, database space forecast: a database whose LOG is predicted to be full within this many days is CRITICAL, and an alarm is raised (see `AseDbSize.alarm.DaysToFull.enable`).<br>*since 2026-03-14* |
| `AseDbSize.alarm.DaysToFull.log.warning` | `14` days | Daily Summary Report, database space forecast: a database whose LOG is predicted to be full within this many days is marked WARNING in the report (no alarm).<br>*since 2026-03-14* |
| `AseDbSize.alarm.DaysToFull.skip.dbnames` |  | Daily Summary Report, database space forecast: comma separated database names (regexp allowed) that never raise a space full alarm. Empty = none skipped.<br>*since 2026-03-14* |
| `AseDbSize.dbxCentral.DaysToFull.days`<br>**ADVANCED** | `30` days | Daily Summary Report, database space forecast: days of history DbxCentral uses for the prediction. If DbxCentral can't be reached, the local recording (about 24 hours) is used.<br>*since 2026-03-14* |
| `AseDbSize.dbxCentral.DaysToFull.sampleMinutes`<br>**ADVANCED** | `60` minutes | Daily Summary Report, database space forecast: DbxCentral downsamples the history into buckets of this many minutes for the prediction.<br>*since 2026-03-14* |

### AseErrorInfo

| Property | Default | Description |
|---|---|---|
| `AseErrorInfo.skip.ErrorCountAbove` | `100` | Daily Summary Report, SQL Errors: do not list the SQL Text of an error number that happened more times than this.<br>*since 2019-07-01* |
| `AseErrorInfo.skip.errors` |  | Daily Summary Report, SQL Errors: error numbers to leave out (comma separated, like `2601, 2627`).<br>*since 2019-06-19* |

### AseTopSlowNormalizedSql

| Property | Default | Description |
|---|---|---|
| `AseTopSlowNormalizedSql.showplan.maxLinks`<br>**ADVANCED** | `10` | Daily Summary Report, top slow normalized SQL: max number of View Execution Plan links shown per normalized statement.<br>*since 2026-09-04* |

### AseTune

| Property | Default | Description |
|---|---|---|
| `AseTune.onPcsDatabaseRollover.captureBackupHistory` | `true` | Before the recording database rolls over: copy the backup history (`master.dbo.sysdumphist`) from ASE into the recording, for the Daily Summary Report. Needs `sp_configure 'enable dump history'`.<br>*since 2026-03-14* |
| `AseTune.onPcsDatabaseRollover.captureBackupHistory.daysToCopy` | `14` days | How many days of backup history are copied at rollover. -1 = all.<br>*since 2026-03-14* |

### BackupCheck

| Property | Default | Description |
|---|---|---|
| `BackupCheck.onRole` | `primary` | Servers with a standby: on which server a missing or old backup is reported (alarms and the Daily Summary Report). 'primary' = not on a standby, 'standby' = only on a standby (backups are taken there; do not use it for a server without a standby), 'any' = on every server. Follows the current role, also after a failover. SQL Server: the role of each database in its Availability Group, a database outside a group is always checked. A failed backup is always reported.<br>*since 2026-12-23* |
| `BackupCheck.onRole.log` |  | Same as 'Check Backups on Role', but for transaction log backups: 'primary', 'standby' or 'any'. Blank = same as 'Check Backups on Role'.<br>*since 2026-12-23* |

### CmActiveStatements

| Property | Default | Description |
|---|---|---|
| `CmActiveStatements.alarm.system.if.BlockingOthersMaxTimeInSec.gt`<br>**ADVANCED** | `60` | If 'BlockingOthersMaxTimeInSec' is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2019-10-06* |
| `CmActiveStatements.alarm.system.if.BlockingOthersMaxTimeInSec.skip.Application`<br>**ADVANCED** |  | If 'BlockingOthersMaxTimeInSec' is true; then we can filter out transaction names using a Regular expression... if (tranProg.matches('regexp'))... This to remove alarms of 'SQLAgent.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-04-10* |
| `CmActiveStatements.alarm.system.if.BlockingOthersMaxTimeInSec.skip.Command`<br>**ADVANCED** | `^(DUMP DATABASE\|DUMP TRANSACTION).*` | If 'BlockingOthersMaxTimeInSec' is true; then we can filter out transaction names using a Regular expression... if (tranName.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-04-10* |
| `CmActiveStatements.alarm.system.if.BlockingOthersMaxTimeInSec.skip.dbname`<br>**ADVANCED** |  | If 'BlockingOthersMaxTimeInSec' is true; then we can filter out transaction names using a Regular expression... if (dbname .matches('regexp'))... This to remove alarms of '(db1\|db2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-06-09* |
| `CmActiveStatements.alarm.system.if.BlockingOthersMaxTimeInSec.skip.HostName`<br>**ADVANCED** |  | If 'BlockingOthersMaxTimeInSec' is true; then we can filter out transaction names using a Regular expression... if (tranHost.matches('regexp'))... This to remove alarms of '.*-prod-.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-04-10* |
| `CmActiveStatements.alarm.system.if.BlockingOthersMaxTimeInSec.skip.SrvUserName`<br>**ADVANCED** |  | If 'BlockingOthersMaxTimeInSec' is true; then we can filter out transaction names using a Regular expression... if (tranUser.matches('regexp'))... This to remove alarms of '(user1\|user2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-04-10* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If 'ExecTimeInMs/1000' is greater than ## then send 'AlarmEventLongRunningStatement'.<br>*since 2026-10-11* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.Application`<br>**ADVANCED** |  | If 'ExecTimeInMs/1000' is true; then we can filter out transaction names using a Regular expression... if (tranProg.matches('regexp'))... This to remove alarms of 'SQLAgent.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-06-09* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.Command`<br>**ADVANCED** | `^(DUMP DATABASE\|DUMP TRANSACTION\|LOAD DATABASE).*` | If 'ExecTimeInMs/1000' is true; then we can filter out transaction names using a Regular expression... if (tranName.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-06-09* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.dbname`<br>**ADVANCED** |  | If 'ExecTimeInMs/1000' is true; then we can filter out transaction names using a Regular expression... if (dbname .matches('regexp'))... This to remove alarms of '(db1\|db2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2026-11-14* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.HostName`<br>**ADVANCED** |  | If 'ExecTimeInMs/1000' is true; then we can filter out transaction names using a Regular expression... if (tranHost.matches('regexp'))... This to remove alarms of '.*-prod-.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-06-09* |
| `CmActiveStatements.alarm.system.if.StatementExecInSec.skip.SrvUserName`<br>**ADVANCED** |  | If 'ExecTimeInMs/1000' is true; then we can filter out transaction names using a Regular expression... if (tranUser.matches('regexp'))... This to remove alarms of '(user1\|user2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-06-09* |
| `CmActiveStatements.sample.cachedPlanInXml` | `false` | Do 'select show_cached_plan_in_xml(planid, 0, 0)' on every row in the table.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.dbccSqltext` | `false` | Do 'dbcc sqltext(spid)' on every row in the table.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.dbccStacktrace` | `false` | Do 'dbcc stacktrace(spid)' on every row in the table.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.holdingLocks` | `true` | Include SPID's that holds locks even if that are not active in the server.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.holdingLocks.gt.SecondsWaiting` | `0` | Include SPID's that holds locks even if that are not active in the server, AND has been idle for more than X seconds. Set this to -1 to see even shorter idle times.<br>*since 2026-11-15* |
| `CmActiveStatements.sample.lastKnownSqlText` | `true` | Try to get Last Known SQL Text, NOTE: Recording Must be enabled<br>*since 2026-11-15* |
| `CmActiveStatements.sample.monSqltext` | `true` | Do 'select SQLText from monProcessSQLText where SPID=spid' on every row in the table.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.procCallStack` | `false` | Do 'select * from monProcessProcedures where SPID=spid' on every row in the table.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.showplan` | `true` | Do 'sp_showplan spid' on every row in the table.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.spidLocks` | `true` | Do 'select &lt;i&gt;someCols&lt;/i&gt; from syslockinfo where spid = ?' on every row in the table. This will help us to diagnose what the current SQL statement is locking.<br>*since 2026-11-15* |

### CmCachedObjects

| Property | Default | Description |
|---|---|---|
| `CmCachedObjects.sample.topRows` | `false` | Get only first # rows (select top # ...) true or false<br>*since 2018-07-05* |
| `CmCachedObjects.sample.topRows.count` | `2000` | Get only first # rows (select top # ...), number of rows<br>*since 2018-07-05* |

### CmCachedProcs

| Property | Default | Description |
|---|---|---|
| `CmCachedProcs.sample.dynamicSqlObjects` | `false` | Normally you will find Dynamic SQL Statements entries in the StatementCache Details Collector, but you can also enable it here.<br>*since 2026-11-15* |
| `CmCachedProcs.sample.statementCacheObjects` | `false` | Normally you will find Statement Cache entries in the StatementCache Details Collector, but you can also enable it here.<br>*since 2026-11-15* |

### CmCachedProcsSum

| Property | Default | Description |
|---|---|---|
| `CmCachedProcsSum.sample.dynamicSqlObjects` | `false` | Normally you will find Dynamic SQL Statements entries in the StatementCache Details Collector, but you can also enable it here.<br>*since 2026-11-15* |
| `CmCachedProcsSum.sample.statementCacheObjects` | `false` | Normally you will find Statement Cache entries in the StatementCache Details Collector, but you can also enable it here.<br>*since 2026-11-15* |

### CmCachePools

| Property | Default | Description |
|---|---|---|
| `CmCachePools.CacheHitRateTo100PctOnZeroReads` | `true` | When LogicalReads is Zero, set CacheHitRate to 100% instead of 0%<br>*since 2018-07-05* |
| `CmCachePools.CacheSlideTimeInSec` | `900` | Set number of seconds the 'slide window time' will keep 'PagesRead' for.<br>*since 2018-07-05* |

### CmChattyStatements

| Property | Default | Description |
|---|---|---|
| `CmChattyStatements.roundTripMs` | `0.3` | Estimated cost in milliseconds of one client/server round trip, used for column 'EstRoundTripMs' (executions * this value).<br>*since 2026-11-09* |
| `CmChattyStatements.sample.maxLogicalReads` | `100` | Only statements with 'AvgLIO' (average logical reads per execution) at or below this value.<br>*since 2026-11-15* |
| `CmChattyStatements.sample.resyncMinutes` | `60` | Read ALL cheap statements (not only the ones used since the previous sample) every ## minutes, and forget entries that are gone from the statement cache.<br>*since 2026-11-09* |
| `CmChattyStatements.sample.topRows` | `20` | Keep the top ## statements by executions in this sample, and the top ## by rows in this sample.<br>*since 2026-11-09* |

### CmDataCaches

| Property | Default | Description |
|---|---|---|
| `CmDataCaches.alarm.system.if.DefaultDataCacheSizeInMb.lt`<br>**ADVANCED** | `10` | If Size 'default data cache' is less than ### MB then send 'AlarmEventXxx'.<br>*since 2018-11-27* |

### CmDeadlock

| Property | Default | Description |
|---|---|---|
| `CmDeadlock.alarm.system.on.Deadlocks`<br>**ADVANCED** | `true` | When new deadlocks are captured in master..monDeadLock, send 'AlarmEventDeadlock' with timeline image.<br>*since 2024-01-26* |
| `CmDeadlock.sample.firstReadMinutes` | `15` | On first connect, capture deadlocks resolved within the last ## minutes (without firing alarms for old deadlocks).<br>*since 2026-11-15* |
| `CmDeadlock.sample.maxRowsPerSample` | `1000` | Save at most ## monDeadLock rows per sample.<br>*since 2026-11-15* |
| `CmDeadlock.sample.pendingReadSeconds` | `120` | Poll master..monDeadLock for ## seconds after CmSummary.NumDeadlocks increases.<br>*since 2026-11-15* |

### CmEngines

| Property | Default | Description |
|---|---|---|
| `CmEngines.alarm.system.if.CPUTime.gt`<br>**ADVANCED** | `90` | If 'CPUTime' is greater than ## then send 'AlarmEventHighCpuUtilization'.<br>*since 2017-10-30* |
| `CmEngines.collapse.IoCpuTime_to_IdleCpuTime` | `true` | This option is only available in ASE 15.7 or higer and you are running in threaded kernel mode.<br>- When ASE is runing in threaded kernel mode IO operations are processed by the IO Thread (multiple ones can be configured).<br>In this case discarding `IOCPUTime` would make sense... (or actually Collapse `IOCPUTime` into `IdleCPUTime`)<br>To view how efficient the IO Thread is, you can look in Performance Counter 'IO Controllers', 'Threads(ThreadType=DiskController, columns=*Ticks)' or 'Devices'.<br>- When ASE is runing in process kernel mode, or in releases earlier than 15.7, IO operations are processed by the `engine` which issued the IO Operation.<br>Then the column `IOCPUTime` is vital information for checking if a specific engine is doing IO's<br>This option simply moves the `IOCPUTime` column into the `IdleCPUTime`, and also sets `IOCPUTime` to `-1`.<br>Below is description of ASE ChangeRequest CR# 757246<br>Lot of customer is logging cases and say sp_sysmon show high IO Busy or some of the tools seem <br>to sum up USER, SYSTEM, IO BUSY as Engine busy which get very wrong. <br><br>This is clear from the manual how this work so this is not a documentation bug but it is very confusing to use <br>word Busy for a Engine that is idling. <br>http://infocenter.sybase.com/help/index.jsp?topic=/com.sybase.infocenter.dc00842.1570/html/spsysmon/X68954.htm<br><br>When sp_sysmon samples the counters (by default, every 100 milliseconds), each engine indicates what it is currently doing. <br>sp_sysmon reports how busy engines are, distinguishing between user and system tasks: <br> * 'User Busy' � user tasks, for example, user connections.<br> * 'System Busy' � internal tasks, for example, the housekeeper.<br> <br>For example, if executing a task, the engine reports 'CPU Busy'; or, if idling, the engine reports 'Idle'. <br>Engines are counted as 'I/O Busy' if Adaptive Server has any I/O outstanding and the engine is idle. <br>If there is one I/O outstanding and three engines sitting idle, each engine is counted as 'I/O Busy'.<br>*since 2018-07-05* |

### CmErrorLog

| Property | Default | Description |
|---|---|---|
| `CmErrorLog.alarm.system.errorNumber.skip.list`<br>**ADVANCED** | `1621` | Skip errors number in this list, that is if Severity is above that rule. format(comma separated list of numbers): 123, 321, 231<br>*since 2018-11-28* |
| `CmErrorLog.alarm.system.if.Severity.gt`<br>**ADVANCED** | `16` | If 'Severity' is greater than ## then send 'AlarmEventErrorLogEntry'.<br>*since 2018-11-27* |
| `CmErrorLog.alarm.system.on.BackgroundMessage`<br>**ADVANCED** | `true` | On messages starting with 'background task message:', send 'AlarmEventBackgroundMessage'.<br>*since 2022-05-13* |
| `CmErrorLog.alarm.system.on.BackgroundMessage.keep.regex`<br>**ADVANCED** |  | Keep messages in 'Background Message', That contains this RegEx. After this rule the 'skip' rule is evaluated. (blank=disables this rule).<br>*since 2025-10-05* |
| `CmErrorLog.alarm.system.on.BackgroundMessage.skip.regex`<br>**ADVANCED** |  | Skip messages in 'Background Message', That contains this RegEx. Before this rule the 'keep' rule is evaluated. (blank=disables this rule).<br>*since 2025-10-05* |
| `CmErrorLog.alarm.system.on.ConfigChanges`<br>**ADVANCED** | `true` | On error log message 'The configuration option '.*' has been changed', send 'AlarmEventConfigChanges'.<br>*since 2019-04-07* |
| `CmErrorLog.alarm.system.on.ProcessInfected`<br>**ADVANCED** | `true` | On error log message 'Current process .* infected with signal', send 'AlarmEventProcessInfected'.<br>*since 2019-04-07* |
| `CmErrorLog.alarm.system.on.ProcessStackTrace`<br>**ADVANCED** | `true` | On error log message 'end of stack trace, spid .*, kpid .*, suid .*', send 'AlarmEventProcessStackTrace'.<br>*since 2021-07-06* |
| `CmErrorLog.alarm.system.on.ProcessTimesliceError`<br>**ADVANCED** | `true` | On error log message 'timeslice .*, current process infected at', send 'AlarmEventProcessTimeSliceError'.<br>*since 2021-07-06* |
| `CmErrorLog.alarm.system.on.TransactionLogFull`<br>**ADVANCED** | `true` | On Error 7413, send 'AlarmEventFullTranLog'.<br>*since 2018-11-27* |
| `CmErrorLog.alarm.system.on.UserConnections`<br>**ADVANCED** | `true` | On Error 1601, send 'AlarmEventConfigResourceIsUsedUp'.<br>*since 2018-11-27* |

### CmLocks

| Property | Default | Description |
|---|---|---|
| `CmLocks.sample.extraWhereClause` |  | Add extra where clause to the query that fetches information for Locks<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>Examples:<br>- Only users with the login 'sa'<br>`SPID in (select spid from master..sysprocesses where suser_name(suid) = 'sa') `<br>- Only with programs that has logged in via 'isql'<br>`SPID in (select spid from master..sysprocesses where program_name = 'isql') `<br>- Only with clients that has logged in from the host 'host99'<br>`SPID in (select spid from master..sysprocesses where hostname = 'host99') `<br>- Only with clients that has logged in from the IP address '192.168.0.1'<br>`SPID in (select spid from master..sysprocesses where ipaddr = '192.168.0.123') `<br>- Only with clients that has logged in to ASE in the last 60 seconds<br>`SPID in (select spid from master..sysprocesses where datediff(ss,loggedindatetime,getdate())<br>*since 2018-07-05* |

### CmObjectActivity

| Property | Default | Description |
|---|---|---|
| `CmObjectActivity.disable.TabRowCount.onTimeoutException`<br>**ADVANCED** | `true` | On a query timeout: first reset the query timeout to its default, and if it still times out, turn off `CmObjectActivity.sample.TabRowCount` (saved in the temp config) so the CM can still be sampled. It is turned on again at the next recording database rollover.<br>*since 2013-02-25* |
| `CmObjectActivity.sample.ObjectName`<br>**ADVANCED** | `false` | Debug/trace: resolve ObjectName with `object_name(ObjectID, DBID)` and show 'ObjId=&lt;id&gt;' when it can't be resolved, instead of the monitor table's ObjectName.<br>*since 2013-02-25* |
| `CmObjectActivity.sample.systemTables` | `false` | Sample ASE System Tables, dbcc traceon(3650)<br>*since 2018-07-05* |
| `CmObjectActivity.sample.TabRowCount` | `true` | Sample Table Row Count using ASE functions row_count() and data_pages()<br>*since 2018-07-05* |
| `CmObjectActivity.sample.tempdb.workTables` | `true` | Sample 'work tables' used in tempdb. (from monProcessObject)<br>*since 2026-11-15* |
| `CmObjectActivity.sample.topRows` | `false` | Get only first # rows (select top # ...) true or false<br>*since 2018-07-05* |
| `CmObjectActivity.sample.topRows.count` | `500` | Get only first # rows (select top # ...), number of rows<br>*since 2018-07-05* |

### CmOpenDatabases

| Property | Default | Description |
|---|---|---|
| `CmOpenDatabases.alarm.system.if.DBOptions.for.dbs`<br>**ADVANCED** |  | If 'DBOptions' is changed; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2022-09-20* |
| `CmOpenDatabases.alarm.system.if.DBOptions.for.srv`<br>**ADVANCED** |  | If 'DBOptions' is changed; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2022-09-20* |
| `CmOpenDatabases.alarm.system.if.DBOptions.is.changed`<br>**ADVANCED** | `true` | If 'DBOptions' is changed then send 'AlarmEventDatabaseOption'.<br>*since 2022-09-20* |
| `CmOpenDatabases.alarm.system.if.DBOptions.skip.dbs`<br>**ADVANCED** |  | If 'DBOptions' is changed; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2022-09-20* |
| `CmOpenDatabases.alarm.system.if.DBOptions.skip.srv`<br>**ADVANCED** |  | If 'DBOptions' is changed; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2022-09-20* |
| `CmOpenDatabases.alarm.system.if.LastBackupFailed.gt`<br>**ADVANCED** | `0` | If 'LastBackupFailed' is greater than ## then send 'AlarmEventLastBackupFailed'.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastBackupFailed.useDumpHistory`<br>**ADVANCED** | `true` | If 'LastBackupFailed' is true; read the newest DB and TRAN dump in 'master.dbo.sysdumphist' (if 'enable dump history' is on and the table exists) to know which kind of dump failed, and with what error. Otherwise the kind is guessed from monOpenDatabases.<br>*since 2026-12-09* |
| `CmOpenDatabases.alarm.system.if.LastDbBackupAgeInHours.for.dbs`<br>**ADVANCED** |  | If 'LastDbBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastDbBackupAgeInHours.for.srv`<br>**ADVANCED** |  | If 'LastDbBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastDbBackupAgeInHours.gt`<br>**ADVANCED** | `999999` | If 'LastDbBackupAgeInHours' is greater than ## then send 'AlarmEventOldBackup'.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastDbBackupAgeInHours.skip.dbs`<br>**ADVANCED** | `(model\|tempdb)` | If 'LastDbBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastDbBackupAgeInHours.skip.srv`<br>**ADVANCED** |  | If 'LastDbBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastLogBackupAgeInHours.for.dbs`<br>**ADVANCED** |  | If 'LastLogBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=skip-no-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastLogBackupAgeInHours.for.srv`<br>**ADVANCED** |  | If 'LastLogBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=skip-no-srv). After this rule the 'skip' rule is evaluated.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastLogBackupAgeInHours.gt`<br>**ADVANCED** | `999999` | If 'LastLogBackupAgeInHours' is greater than ## then send 'AlarmEventOldBackup'.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastLogBackupAgeInHours.skip.dbs`<br>**ADVANCED** | `(master\|model\|tempdb)` | If 'LastLogBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LastLogBackupAgeInHours.skip.srv`<br>**ADVANCED** |  | If 'LastLogBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LowDbFreeSpaceInMb.lt`<br>**ADVANCED** | `.*=2, tempdb=100` | If 'LowDbFreeSpaceInMb' is greater than ## then send 'AlarmEventLowDbFreeSpace'. format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LowDbFreeSpaceInPct.gt`<br>**ADVANCED** | `tempdb=80` | If 'LowDbFreeSpaceInPct' is less than ## Percent then send 'AlarmEventLowDbFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LowLogFreeSpaceInMb.lt`<br>**ADVANCED** |  | If 'LowLogFreeSpaceInMb' is greater than ## then send 'AlarmEventLowLogFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.LowLogFreeSpaceInPct.gt`<br>**ADVANCED** |  | If 'LowLogFreeSpaceInPct' is less than ## Percent then send 'AlarmEventLowLogFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.OldestTranInSeconds.gt`<br>**ADVANCED** | `60` | If 'OldestTranInSeconds' is greater than ## then send 'AlarmEventLongRunningTransaction'.<br>*since 2018-07-05* |
| `CmOpenDatabases.alarm.system.if.OldestTranInSeconds.skip.tranHost`<br>**ADVANCED** |  | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranHost.matches('regexp'))... This to remove alarms of '.*-prod-.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-02-14* |
| `CmOpenDatabases.alarm.system.if.OldestTranInSeconds.skip.tranName`<br>**ADVANCED** | `^(DUMP \|\$dmpxact).*` | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranName.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2017-10-30* |
| `CmOpenDatabases.alarm.system.if.OldestTranInSeconds.skip.tranProg`<br>**ADVANCED** |  | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranProg.matches('regexp'))... This to remove alarms of 'SQLAgent.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-02-14* |
| `CmOpenDatabases.alarm.system.if.OldestTranInSeconds.skip.tranUser`<br>**ADVANCED** |  | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranUser.matches('regexp'))... This to remove alarms of '(user1\|user2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-02-14* |
| `CmOpenDatabases.alarm.system.if.TransactionLogFull.gt`<br>**ADVANCED** | `0` | If 'TransactionLogFull' is greater than ## then send 'AlarmEventFullTranLog'.<br>*since 2017-10-30* |
| `CmOpenDatabases.disable.spaceusage.onTimeoutException`<br>**ADVANCED** | `true` | On a query timeout: first reset the query timeout to its default, and if it still times out, turn off `CmOpenDatabases.sample.spaceusage` (saved in the temp config) so the CM can still be sampled.<br>*since 2016-11-06* |
| `CmOpenDatabases.sample.locks` | `true` | For the SPID with the oldest open transaction in a database: also get a summary of the locks it holds (from syslocks).<br>*since 2020-03-06* |
| `CmOpenDatabases.sample.monSqltext` | `true` | Get SQL Text (from monProcessSQLText) on on SPID's that has an open transaction<br>*since 2026-11-15* |
| `CmOpenDatabases.sample.showplan` | `true` | Get sp_showplan on on SPID's that has an open transaction.<br>*since 2026-11-15* |
| `CmOpenDatabases.sample.spaceusage` | `false` | Execute spaceusage(dbid) on every sample. Only in ASE 16.0 and above.<br>*since 2018-07-05* |

### CmPCacheModuleUsage

| Property | Default | Description |
|---|---|---|
| `CmPCacheModuleUsage.alarm.system.if.StatementCacheUsagePct.gt`<br>**ADVANCED** | `120` | If 'StatementCacheUsagePct' is greater than ### Percent (example above 120% == something is wrong) then send 'AlarmEventStatementCacheAboveConfig'.<br>*since 2018-07-05* |

### CmProcessActivity

| Property | Default | Description |
|---|---|---|
| `CmProcessActivity.alarm.system.if.ChattySession.gt`<br>**ADVANCED** | `100.0` | If any SPID sends more than ## SQL Batches per second (column 'BatchIdDiff') with few logical reads each, for several samples in a row, then send alarm 'AlarmEventChattySession'. This is often an application doing N+1 (one tiny query per row of another query). It can also be a busy normal session (a connection pool, a queue consumer): confirm N+1 in the Daily Summary Report section 'Possible N+1 / Chatty Statements', which matches the repeated statement to the statement whose rows drive it.<br>*since 2026-11-08* |
| `CmProcessActivity.alarm.system.if.ChattySession.maxReadsPerBatch`<br>**ADVANCED** | `10.0` | If 'ChattySession' is true; Only if the session does fewer than ## logical reads per SQL Batch (many cheap requests, not a batch job doing real work).<br>*since 2026-11-08* |
| `CmProcessActivity.alarm.system.if.ChattySession.samples`<br>**ADVANCED** | `3` | If 'ChattySession' is true; The session must be above the threshold in ## samples in a row.<br>*since 2026-11-08* |
| `CmProcessActivity.alarm.system.if.ChattySession.skip.application`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard Applications listed (regexp is used). DbxTune's own connections are always discarded.<br>*since 2026-11-08* |
| `CmProcessActivity.alarm.system.if.ChattySession.skip.login`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard Logins listed (regexp is used).<br>*since 2026-11-08* |
| `CmProcessActivity.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If any SPID's has been executed a single SQL Statement for more than ## seconds, then send alarm 'AlarmEventLongRunningStatement'.<br>*since 2021-01-15* |
| `CmProcessActivity.alarm.system.if.StatementExecInSec.skip.cmd`<br>**ADVANCED** | `^(DUMP \|LOAD ).*` | If 'StatementExecInSec' is true; Discard Commands listed (regexp is used).<br>*since 2021-01-15* |
| `CmProcessActivity.alarm.system.if.StatementExecInSec.skip.dbname`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard databases listed (regexp is used).<br>*since 2021-01-15* |
| `CmProcessActivity.alarm.system.if.StatementExecInSec.skip.login`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard Logins listed (regexp is used).<br>*since 2021-01-15* |
| `CmProcessActivity.alarm.system.if.StatementExecInSec.skip.tranName`<br>**ADVANCED** | `^(DUMP \|\$dmpxact).*` | If 'StatementExecInSec' is true; Discard TranName listed (regexp is used).<br>*since 2021-01-15* |
| `CmProcessActivity.alarm.system.mandatory.contentList.forColName.Application`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'Application' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2022-11-28* |
| `CmProcessActivity.alarm.system.mandatory.contentList.forColName.Application.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmProcessActivity.alarm.system.mandatory.contentList.forColName.Application.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |
| `CmProcessActivity.alarm.system.mandatory.contentList.forColName.Login`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'Login' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-29* |
| `CmProcessActivity.alarm.system.mandatory.contentList.forColName.Login.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmProcessActivity.alarm.system.mandatory.contentList.forColName.Login.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |
| `CmProcessActivity.sample.lastKnownSqlText` | `false` | Try to get Last Known SQL Text, NOTE: Recording Must be enabled<br>*since 2026-11-15* |
| `CmProcessActivity.sample.lastKnownSqlText.all` | `false` | if 'get Last Known SQL Text' is enabled, we can choose to get more than just the last SQL Text...<br>*since 2026-11-15* |
| `CmProcessActivity.sample.sqlText` | `false` | Get SQL Text for SPID's that are active<br>Using ASE Function query_text(spid) but only if WaitEventID != 250 'waiting for input from the network'.<br>Note: This functionality is only available in ASE 16 and above.<br>*since 2018-07-05* |
| `CmProcessActivity.sample.systemThreads` | `true` | Sample System SPID's that executes in the ASE Server.<br>Note: This is not a filter, you will have to wait for next sample time for this option to take effect.<br>*since 2018-07-05* |
| `CmProcessActivity.summaryGraph.discardDbxTune` | `true` | Do not include values where Application name starts with 'AseTune' in the Summary Graphs.<br>*since 2018-07-05* |

### CmQpMetrics

| Property | Default | Description |
|---|---|---|
| `CmQpMetrics.onSample.flush` | `false` | Execute sp_metrics 'flush' on every refresh.<br>*since 2018-07-05* |
| `CmQpMetrics.sample.filter` | `lio_avg > 100 and elap_max > 10` | Send extra where clauses to restrict ResultSet<br>*since 2018-07-05* |

### CmSpidCpuWait

| Property | Default | Description |
|---|---|---|
| `CmSpidCpuWait.sample.dbccSqltext` | `false` | Do 'dbcc sqltext(spid)' on every row in the table.<br>This will help us to diagnose what SQL the client sent to the server.<br>Note: Role 'sybase_ts_role' is needed.<br>*since 2018-07-05* |
| `CmSpidCpuWait.sample.dbccStacktrace` | `false` | do 'dbcc stacktrace(spid)' on every row in the table.<br>This will help us to diagnose what peace of code the ASE Server is currently executing.<br>Note: Role 'sybase_ts_role' is needed.<br>*since 2018-07-05* |
| `CmSpidCpuWait.sample.extraWhereClause` |  | Add extra where clause to the query that fetches information for SPID's<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>Examples:<br>- Only users with the login 'sa'<br>`A.SPID in (select spid from master..sysprocesses where suser_name(suid) = 'sa') `<br>- Same as above, but in a more efficent way<br>`suser_name(A.ServerUserID) = 'sa' `<br>- Only with programs that has logged in via 'isql'<br>`A.SPID in (select spid from master..sysprocesses where program_name = 'isql') `<br>- Only with clients that has logged in from the host 'host99'<br>`A.SPID in (select spid from master..sysprocesses where hostname = 'host99') `<br>- Only with clients that has logged in from the IP address '192.168.0.1'<br>`A.SPID in (select spid from master..sysprocesses where ipaddr = '192.168.0.123') `<br>- Only with clients that has logged in to ASE in the last 60 seconds<br>`A.SPID in (select spid from master..sysprocesses where datediff(ss,loggedindatetime,getdate())<br>*since 2018-07-05* |
| `CmSpidCpuWait.sample.freezeMda` | `true` | Freeze MDA Counters while querying the MDA tables in this Performance Counter.<br>This will stop MDA counter updates during the freeze period so that data from multiple tables will be 'in sync'.<br>The negative side effect of this is that some counter incrementation wont happen while executing the SQL Statement that fetches data.<br>Note: This only works on ASE Version 12.5.4 or higher, and you need to have 'sa_role' as well.<br>*since 2018-07-05* |
| `CmSpidCpuWait.sample.monSqltext` | `false` | Do 'select SQLText from monProcessSQLText where SPID=spid' on every row in the table.<br>This will help us to diagnose what SQL the client sent to the server.<br>*since 2018-07-05* |
| `CmSpidCpuWait.sample.procCallStack` | `false` | Do 'select * from monProcessProcedures where SPID=spid.<br>This will help us to diagnose what stored procedure called before we ended up here.<br>*since 2018-07-05* |
| `CmSpidCpuWait.sample.showplan` | `false` | Do 'sp_showplan spid' on every row in the table.<br>This will help us to diagnose if the current SQL statement is doing something funky.<br>*since 2026-11-15* |
| `CmSpidCpuWait.sample.systemSpids` | `true` | Include system SPID's<br>*since 2018-07-05* |

### CmSpidWait

| Property | Default | Description |
|---|---|---|
| `CmSpidWait.sample.extraWhereClause` |  | Add extra where clause to the query that fetches WaitTime for SPID's<br>To check initial SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>Examples:<br>- Only users with the login 'sa'<br>`SPID in (select spid from master..sysprocesses where suser_name(suid) = 'sa') `<br>- Same as above, but in a more efficent way (only in ASE 15.0.2 ESD#5 or higher)<br>`suser_name(ServerUserID) = 'sa' `<br>- Only with programs that has logged in via 'isql'<br>`SPID in (select spid from master..sysprocesses where program_name = 'isql') `<br>- Only with clients that has logged in from the host 'host99'<br>`SPID in (select spid from master..sysprocesses where hostname = 'host99') `<br>- Only with clients that has logged in from the IP address '192.168.0.1'<br>`SPID in (select spid from master..sysprocesses where ipaddr = '192.168.0.123') `<br>- Only with clients that has logged in to ASE in the last 60 seconds<br>`SPID in (select spid from master..sysprocesses where datediff(ss,loggedindatetime,getdate()) < 60)`<br>*since 2018-07-05* |
| `CmSpidWait.trendGraph.dataSource` | `WaitTimePerWait` | What column should be the source WaitTime, Waits, WaitTimePerWait<br>*since 2018-07-05* |
| `CmSpidWait.trendGraph.skipSystemThreads` | `true` | Skip System SPID's from beeing in ThrendGraph<br>*since 2018-07-05* |
| `CmSpidWait.trendGraph.skipUserNameList` |  | Skip specific users from beeing in ThrendGraph<br>*since 2018-07-05* |
| `CmSpidWait.trendGraph.skipWaitClassList` |  | Skip specific Event Clases from beeing in ThrendGraph<br>*since 2018-07-05* |
| `CmSpidWait.trendGraph.skipWaitIdList` | `250, 260` | Skip specific WaitEventID's from beeing in ThrendGraph<br>*since 2018-07-05* |

### CmSpinlockActivity

| Property | Default | Description |
|---|---|---|
| `CmSpinlockActivity.sample.SpinlockSlotID` | `true` | Select statistics for each individual Spinlock Instance (SpinlockSlotID).<br>If this is not selected, all Instances of a Spinlock name will be grouped and presented as one row. (number of instances for each spinlock is presented)<br>*since 2018-07-05* |

### CmSpinlockSum

| Property | Default | Description |
|---|---|---|
| `CmSpinlockSum.sample.fglockspins` | `false` | Include or Exclude rows with fields_name 'fglockspins' in the calculation.<br>Note 1: In ASE Cluster Edition there are a lot of those fields, and if we do average calculations over thousands of records, the contention on individual instances will not show anyway...<br>Note 2: The field 'fglockspins' has to do with lock promotion (pageLock to tableLock, or rowLock to tableLock) if I'm correct...<br>Note 3: Test the difference in performance when Include or Exclude this specific counter.<br>Note 4: This option is only applicable if you are connected to a ASE Cluster Edition.<br>*since 2018-07-05* |
| `CmSpinlockSum.sample.reset.after` | `false` | Clear counters after we have sampled data from master..syscounters.<br>Note: If sp_sysmon is executed at the same time, this will probably mess up Spinlock Contention Calculations for sp_sysmon.<br>Executes: DBCC monitor('clear', 'spinlock_s', 'on').<br>*since 2018-07-05* |

### CmSpMonitorConfig

| Property | Default | Description |
|---|---|---|
| `CmSpMonitorConfig.alarm.system.if.NumberOfLocksPct.gt`<br>**ADVANCED** | `90` | If 'NumberOfLocksPct' is greater than ## Percent then send 'AlarmEvent...'.<br>*since 2018-11-27* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfOpenDatabasesPct.gt`<br>**ADVANCED** | `95` | If 'NumberOfOpenDatabasesPct' is greater than ## Percent then send 'AlarmEvent...'.<br>*since 2018-11-27* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfOpenIndexes.ReuseDiff.gt`<br>**ADVANCED** | `10` | If 'NumberOfOpenIndexes.Reuse_cnt.diff' is greater than ## for a sample period then send 'AlarmEvent...'.<br>*since 2025-10-05* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfOpenIndexesPct.gt`<br>**ADVANCED** | `90` | If 'NumberOfOpenIndexesPct' is greater than ## Percent then send 'AlarmEvent...'.<br>*since 2018-11-27* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfOpenObjects.ReuseDiff.gt`<br>**ADVANCED** | `10` | If 'NumberOfOpenObjects.Reuse_cnt.diff' is greater than ## for a sample period then send 'AlarmEvent...'.<br>*since 2025-10-05* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfOpenObjectsPct.gt`<br>**ADVANCED** | `90` | If 'NumberOfOpenObjectsPct' is greater than ## Percent then send 'AlarmEvent...'.<br>*since 2018-11-27* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfOpenPartitions.ReuseDiff.gt`<br>**ADVANCED** | `10` | If 'NumberOfOpenPartitions.Reuse_cnt.diff' is greater than ## for a sample period then send 'AlarmEvent...'.<br>*since 2025-10-05* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfOpenPartitionsPct.gt`<br>**ADVANCED** | `90` | If 'NumberOfOpenPartitionsPct' is greater than ## Percent then send 'AlarmEvent...'.<br>*since 2018-11-27* |
| `CmSpMonitorConfig.alarm.system.if.NumberOfUserConnectionsPct.gt`<br>**ADVANCED** | `90` | If 'NumberOfUserConnectionsPct' is greater than ## Percent then send 'AlarmEvent...'.<br>*since 2018-11-27* |
| `CmSpMonitorConfig.alarm.system.if.ProcedureCacheUsagePct.gt`<br>**ADVANCED** | `80` | If 'ProcedureCacheUsagePct' is greater than ## Percent then send 'AlarmEventProcedureCacheLowOnMemory'.<br>*since 2018-07-05* |

### CmSqlStatement

| Property | Default | Description |
|---|---|---|
| `CmSqlStatement.alarm.system.if.errorCount.gt`<br>**ADVANCED** | `20` | If 'errorCount' is greater than ## per second then send 'AlarmEventErrorMsgRate'.<br>*since 2020-11-03* |
| `CmSqlStatement.alarm.system.if.errorCount.skipMsgNumberCsv`<br>**ADVANCED** |  | If 'errorCount' is true: Discard Msg Numbers (use a comma separated list of numbers).<br>*since 2024-10-08* |
| `CmSqlStatement.alarm.system.if.errorNumber`<br>**ADVANCED** | `701=0, 713=0, 971=5, 1105=0, 1204=0, 1205=5` | If 'DiffErrorCount' for 'ErrorMsg' is greater than ## then send 'AlarmEventClientErrorMsg'.format: 1105=#, 1205=#, 1234=# (check sysmessages for descriptions)<br>*since 2020-11-03* |
| `CmSqlStatement.alarm.system.if.SqlCapture.lastUpdate.ageInSec.gt`<br>**ADVANCED** | `600` | If 'SQL Capture Thread' hasn't been updated it's statistics in ## seconds then send 'AlarmEventSqlCaptureOldData'.<br>*since 2020-11-03* |

### CmStatementCache

| Property | Default | Description |
|---|---|---|
| `CmStatementCache.alarm.system.if.CacheHitPct.lt`<br>**ADVANCED** | `25` | If 'CacheHitPct' is less than ## then send 'AlarmEventConfigResourceIsLow'.<br>*since 2020-02-09* |

### CmStmntCacheDetails

| Property | Default | Description |
|---|---|---|
| `CmStmntCacheDetails.sample.metricsCountGtZero` | `true` | Modifies the SQL statement to include/exclude `MetricsCount > 0` to the where clause.<br>Note: This is not a filter, you will have to wait for next sample time for this option to take effect.<br>Note: In some releases MetricsCount that is 0 will generate some strange values in date fields (LastUsedDate, LastRecompiledDate, CachedDate).<br>*since 2018-07-05* |
| `CmStmntCacheDetails.sample.showplan` | `false` | Get Showplan assosiated with the Cached Statement.<br>Note: This is not a filter, you will have to wait for next sample time for this option to take effect.<br>*since 2018-07-05* |
| `CmStmntCacheDetails.sample.sqlText` | `false` | Get SQL Text (using: show_cached_text(SSQLID)) associated with the Cached Statement.<br>Note: This is not a filter, you will have to wait for next sample time for this option to take effect.<br>*since 2018-07-05* |
| `CmStmntCacheDetails.sample.xmlPlan` | `false` | ONLY ON ASE 15.7 and above<br>Get XML Plan (using: show_cached_plan_in_xml(SSQLID, 0)) associated with the Cached Statement.<br>Note: Try uncheck 'Get Showplan' if not the whole XML is displayed.<br>This is not a filter, you will have to wait for next sample time for this option to take effect.<br>*since 2018-07-05* |
| `CmStmntCacheDetails.sample.xmlPlan.levelOfDetail` | `0` | ONLY ON ASE 15.7 and above<br>Get XML Plan (using: show_cached_plan_in_xml(SSQLID, 0, )) This is a number which is level-of-details<br>Note: Check ASE Manual function show_cached_plan_in_xml() for more information.<br>*since 2018-07-05* |
| `CmStmntCacheDetails.xmlPlan.bulkThreshold`<br>**ADVANCED** | `200` rows | When XML plans are sampled: if more than this many statements are missing in the XML plan cache, all plans are fetched in one bulk call instead of one call per statement.<br>*since 2016-07-02* |

### CmStmntCacheHistory

| Property | Default | Description |
|---|---|---|
| `CmStmntCacheHistory.sample.top`<br>**ADVANCED** | `1000` rows | Max number of rows (`SELECT TOP n`) returned by the statement cache history query (statements grouped by creation date and hour, newest first).<br>*since 2022-04-10* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'srvVersion' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |
| `CmSummary.alarm.system.if.fullTranslogCount.gt`<br>**ADVANCED** | `0` | If 'fullTranslogCount' is greater than ## then send 'AlarmEventFullTranLog'.<br>*since 2017-10-30* |
| `CmSummary.alarm.system.if.IoCPUTime.gt`<br>**ADVANCED** | `95.0` | If 'IoCPUTime' (io cpu-ticks) is greater than ## then send 'AlarmEventHighCpuUtilization'. Note: for ASE 15.7 or above, in threaded-kernel-mode. IO counter is incremented a bit faulty (all engines get IO ticks, while the IO-Controller-thread does the IO. This is CR# 757246)<br>*since 2017-10-30* |
| `CmSummary.alarm.system.if.LockWaits.gt`<br>**ADVANCED** | `5` | If 'LockWaits' is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2017-10-30* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.gt`<br>**ADVANCED** | `60` | If 'oldestOpenTranInSec' is greater than ## then send 'AlarmEventLongRunningTransaction'.<br>*since 2018-07-05* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.skip.tranName`<br>**ADVANCED** | `^(DUMP \|\$dmpxact).*` | If 'oldestOpenTranInSec' is true; then we can filter out transaction names using a Regular expression... if (tranName.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2018-07-05* |
| `CmSummary.alarm.system.if.TotalCPUTime.gt`<br>**ADVANCED** | `99.9` | If 'TotalCPUTime' (user+io cpu-ticks) is greater than ## then send 'AlarmEventHighCpuUtilization'.<br>*since 2017-10-30* |
| `CmSummary.alarm.system.if.UserCPUTime.gt`<br>**ADVANCED** | `80.0` | If 'UserCPUTime' (user cpu-ticks) is greater than ## then send 'AlarmEventHighCpuUtilization'.<br>*since 2017-10-30* |
| `CmSummary.oldestOpenTranInSecThreshold` | `10` seconds | When the oldest open transaction (from syslogshold) is older than this, CmOpenDatabases is refreshed in the same sample (even if it is not scheduled). Also shown in the column oldestOpenTranInSecThreshold.<br>*since 2026-11-29* |
| `CmSummary.sample.lockCount`<br>**ADVANCED** | `true` | Get the column LockCount (`select count(*) from master..syslocks`) on every sample. false = LockCount is -1.<br>*since 2016-07-02* |

### CmSysLoad

| Property | Default | Description |
|---|---|---|
| `CmSysLoad.alarm.system.if.RunQueueLengthAvg15min.gt`<br>**ADVANCED** | `1.5` | If 'RunQueueLength: Avg_15min' is greater than ## then send 'AlarmEventRunQueueLength'.<br>*since 2017-10-30* |
| `CmSysLoad.alarm.system.if.RunQueueLengthAvg1min.gt`<br>**ADVANCED** | `3.0` | If 'RunQueueLength: Avg_1min' is greater than ## then send 'AlarmEventRunQueueLength'.<br>*since 2017-10-30* |
| `CmSysLoad.alarm.system.if.RunQueueLengthAvg5min.gt`<br>**ADVANCED** | `2.0` | If 'RunQueueLength: Avg_5min' is greater than ## then send 'AlarmEventRunQueueLength'.<br>*since 2017-10-30* |

### CmSysWaits

| Property | Default | Description |
|---|---|---|
| `CmSysWaits.trendGraph.dataSource` | `WaitTimePerWait` | What column should be the source WaitTime, Waits, WaitTimePerWait<br>*since 2018-07-05* |
| `CmSysWaits.trendGraph.skipWaitClassList` |  | Skip specific Event Clases from beeing in ThrendGraph<br>*since 2018-07-05* |
| `CmSysWaits.trendGraph.skipWaitIdList` | `250, 260` | Skip specific WaitEventID's from beeing in ThrendGraph<br>*since 2018-07-05* |

### CmTableStatistics

| Property | Default | Description |
|---|---|---|
| `CmTableStatistics.disable.spaceUsage.onTimeoutException`<br>**ADVANCED** | `true` | On a query timeout: first reset the query timeout to its default, and if it still times out, turn off `CmTableStatistics.sample.spaceUsage` (saved in the temp config) so the CM can still be sampled.<br>*since 2016-07-02* |
| `CmTableStatistics.sample.minPageLimit` | `true` | Sample table that has X number of pages or more<br>*since 2018-07-05* |
| `CmTableStatistics.sample.minPageLimit.count` | `1000` | Table must have more pages than this to be included<br>*since 2018-07-05* |
| `CmTableStatistics.sample.partitions` | `false` | Sample statistics on a partition level, not summarized at the table level<br>*since 2018-07-05* |
| `CmTableStatistics.sample.spaceUsage` | `false` | Sample Table Space Usage with ASE functions data_pages() and reserved_pages()<br>*since 2018-07-05* |
| `CmTableStatistics.sample.systemTables` | `false` | Include ASE System Tables.<br>*since 2018-07-05* |

### CmTransactions

| Property | Default | Description |
|---|---|---|
| `CmTransactions.alarm.system.if.state[Detached].ageInSec.gt`<br>**ADVANCED** | `120` | If 'state' is in 'Detached' and '' is greater than X seconds, send 'AlarmEvent'.<br>*since 2018-07-05* |

### completionProvider

| Property | Default | Description |
|---|---|---|
| `completionProvider.setChoicesWindowSize.height`<br>**ADVANCED** | `600` | SQL code completion: height of the completion list.<br>*since 2016-07-02* |
| `completionProvider.setChoicesWindowSize.width`<br>**ADVANCED** | `600` | SQL code completion: width of the completion list.<br>*since 2016-07-02* |
| `completionProvider.setDescriptionWindowSize.height`<br>**ADVANCED** | `600` | SQL code completion: height of the description window.<br>*since 2016-07-02* |
| `completionProvider.setDescriptionWindowSize.width`<br>**ADVANCED** | `600` | SQL code completion: width of the description window.<br>*since 2016-07-02* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.AseStmntCacheHistory.top.rows` | `50` rows | Daily Summary Report, Statement Cache history: number of rows shown in the table.<br>*since 2025-10-05* |
| `DailySummaryReport.AseWaitStats.samplePeriodInminutes` | `10` minutes | Daily Summary Report, wait statistics: the charts sum the wait time into periods of this many minutes.<br>*since 2020-11-03* |
| `DailySummaryReport.AseWaitStats.top.count` | `20` | Daily Summary Report, wait statistics: number of wait events in the top list for the whole period.<br>*since 2020-11-03* |

### ExecPlanCacheAse

| Property | Default | Description |
|---|---|---|
| `ExecPlanCacheAse.writeRejectTimeThreshold`<br>**ADVANCED** | `3600000` ms | How often the warning about rejected ASE plans (`<planStatus> not executed </planStatus>`) is written to the log.<br>*since 2018-07-05* |

### OsIoStatSlowIo

| Property | Default | Description |
|---|---|---|
| `OsIoStatSlowIo.above.AvgServ_ms` | `50` ms | Daily Summary Report, slow device IO: only list samples where the device's average service time (`AvgServ_ms` in `CmDeviceIo_rate`) is above this.<br>*since 2019-09-05* |
| `OsIoStatSlowIo.above.TotalIOs` | `2` | Daily Summary Report, slow device IO: only list samples where the device did more than this many IOs per second (`TotalIOs` in `CmDeviceIo_rate`).<br>*since 2019-09-05* |

### Other (&lt;APP_NAME&gt;)

| Property | Default | Description |
|---|---|---|
| `<APP_NAME>.ObjectLookupInspectorAse.ddl.table.useSql`<br>**ADVANCED** | `true` | DDL Storage: get the table information with plain SQL (ASE 16.0 and above), which is cheaper for the server. `false` = always use `sp_help`.<br>*since 2026-11-05* |
| `<APP_NAME>.ObjectLookupInspectorAse.view.parse.send.tables`<br>**ADVANCED** | `true` | DDL Storage: when a view is looked up, parse its SQL text and send the tables it uses to the DDL Storage too.<br>*since 2022-03-05* |
| `<APP_NAME>.ObjectLookupInspectorAse.xmlPlan.parse.send.tables`<br>**ADVANCED** | `true` | DDL Storage: when the XML plan of a statement cache entry is saved, parse its SQL text and send the tables it uses to the DDL Storage too.<br>*since 2022-03-05* |

### PersistentCounterHandler

| Property | Default | Description |
|---|---|---|
| `PersistentCounterHandler.sqlCapture.ase.batchIdEntry.keepCount`<br>**ADVANCED** | `20` | SQL Capture (ASE): how many of the latest batches (SQL text and plan) are kept in memory per session, so a statement can still find its SQL text.<br>*restart required, since 2020-11-03* |
| `PersistentCounterHandler.sqlCapture.ase.onStatementError.sqlText.queueSize`<br>**ADVANCED** | `30` | SQL Capture (ASE): how many of the latest statements that ended with an error are kept in memory, to be shown in the alarms of CmSqlStatement.<br>*restart required, since 2025-10-05* |
| `PersistentCounterHandler.sqlCapture.ase.spidInfo.sample`<br>**ADVANCED** | `true` | SQL Capture (ASE): also sample information about the active sessions (monProcess: login, application, ...), saved with the captured statements.<br>*since 2021-01-15* |
| `PersistentCounterHandler.sqlCapture.ase.spidWaitInfo.sample`<br>**ADVANCED** | `true` | SQL Capture (ASE): also sample the wait events (monProcessWaits) of the active sessions. Only used when `PersistentCounterHandler.sqlCapture.ase.spidInfo.sample` is `true`.<br>*since 2021-01-15* |
| `PersistentCounterHandler.sqlCapture.ase.sqlText.shortLength`<br>**ADVANCED** | `768` characters | SQL Capture (ASE): length of the start of the SQL text used for the short length and short hash code columns (to group statements that start the same).<br>*restart required, since 2020-11-03* |
| `PersistentCounterHandler.sqlCapture.ase.sqlTextAndPlan.overflowMsgTimeThreshold`<br>**ADVANCED** | `3600000` ms | SQL Capture (ASE): how often a warning is written to the log when a statement, SQL text or plan text pipe was full when read (the ASE `pipe max messages` configuration may be too low).<br>*restart required, since 2018-07-05* |
| `PersistentCounterHandler.sqlCapture.ase.sqlTextAndPlan.removeUnusedSlotsThresholdInSeconds`<br>**ADVANCED** | `300` seconds | SQL Capture (ASE): how often the cached SQL and plan text of sessions that no longer exist in ASE (logged out) are removed from memory.<br>*restart required, since 2020-11-03* |
| `PersistentCounterHandler.sqlCapture.ase.sqlTextAndPlan.storeNormalizedSqlText`<br>**ADVANCED** | `true` | SQL Capture (ASE): also save a normalized version of the SQL text (constants replaced), so equal statements can be grouped. The tables found while normalizing are sent to the DDL Storage.<br>*since 2018-07-05* |
| `PersistentCounterHandler.sqlCapture.ase.statisticsReportEveryXSecond`<br>**ADVANCED** | `600` seconds | SQL Capture (ASE): how often SQL Capture statistics (added SQL text, normalize counts, ...) are written to the log.<br>*restart required, since 2020-11-03* |
| `PersistentCounterHandler.sqlCapture.connCheckPeriod`<br>**ADVANCED** | `300000` ms | SQL Capture: how often the capture connection to the DBMS is checked (and reconnected).<br>*since 2018-11-27* |
| `PersistentCounterHandler.sqlCapture.doPlanText` | `false` | SQL Capture: also save the query plans (monSysPlanText). Can be a lot of data.<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.doSqlCaptureAndStore` | `false` | SQL Capture: save the executed SQL statements (from monSysStatement, monSysSQLText and monSysPlanText) in the recording. Needs the ASE 'statement pipe' configuration.<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.doSqlText` | `true` | SQL Capture: also save the SQL text of the statements (monSysSQLText).<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.doStatementInfo` | `true` | SQL Capture: also save the statement statistics (monSysStatement: execution time, reads, CPU, ...).<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.saveStatement.gt.execTime` | `-1` ms | SQL Capture: only save statements that ran longer than this (and are above the other 'saveStatement.gt' limits). Statements with an error are always saved. -1 = save all.<br>*since 2017-10-30* |
| `PersistentCounterHandler.sqlCapture.saveStatement.gt.logicalReads` | `-1` pages | SQL Capture: only save statements with more logical reads than this (and above the other 'saveStatement.gt' limits). -1 = save all.<br>*since 2017-10-30* |
| `PersistentCounterHandler.sqlCapture.saveStatement.gt.physicalReads` | `-1` pages | SQL Capture: only save statements with more physical reads than this (and above the other 'saveStatement.gt' limits). -1 = save all.<br>*since 2017-10-30* |
| `PersistentCounterHandler.sqlCapture.saveStatement.where.clause`<br>**ADVANCED** |  | SQL Capture: an extra SQL where clause for the statements to save (empty = no extra filter).<br>*since 2017-10-30* |
| `PersistentCounterHandler.sqlCapture.sendDdlForLookup` | `true` | SQL Capture: send the procedures and statement cache entries of the saved statements to the DDL Storage, so their definition is saved too.<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.sendDdlForLookup.gt.execTime` | `-1` ms | SQL Capture: only send objects to the DDL Storage for statements that ran longer than this. -1 = always.<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.sendDdlForLookup.gt.logicalReads` | `-1` pages | SQL Capture: only send objects to the DDL Storage for statements with more logical reads than this. -1 = always.<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.sendDdlForLookup.gt.physicalReads` | `-1` pages | SQL Capture: only send objects to the DDL Storage for statements with more physical reads than this. -1 = always.<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.sleepTimeInMs` | `1000` ms | SQL Capture: how often the statement pipes are read. The pipes have a fixed size: when they are read too seldom, statements are lost.<br>*since 2016-07-02* |

### SqlCapture

| Property | Default | Description |
|---|---|---|
| `SqlCapture.ase.config.plan_text_pipe_active`<br>**ADVANCED** | `0` | SQL Capture (ASE): the lowest wanted value of the ASE configuration `plan text pipe active` (0 = plans are not needed). When lower, a warning is written, and it is changed when the no-GUI collector runs with `--reconfigure`.<br>*since 2018-07-05* |
| `SqlCapture.ase.config.plan_text_pipe_max_messages`<br>**ADVANCED** | `0` | SQL Capture (ASE): the lowest wanted value of the ASE configuration `plan text pipe max messages`. When lower, a warning is written, and it is changed when the no-GUI collector runs with `--reconfigure`.<br>*since 2018-07-05* |
| `SqlCapture.ase.config.sql_text_pipe_active`<br>**ADVANCED** | `1` | SQL Capture (ASE): the lowest wanted value of the ASE configuration `sql text pipe active`. When lower, a warning is written, and it is changed when the no-GUI collector runs with `--reconfigure`.<br>*since 2018-07-05* |
| `SqlCapture.ase.config.sql_text_pipe_max_messages`<br>**ADVANCED** | `1000` | SQL Capture (ASE): the lowest wanted value of the ASE configuration `sql text pipe max messages`. When lower, a warning is written, and it is changed when the no-GUI collector runs with `--reconfigure`.<br>*since 2018-07-05* |
| `SqlCapture.ase.config.statement_pipe_active`<br>**ADVANCED** | `1` | SQL Capture (ASE): the lowest wanted value of the ASE configuration `statement pipe active`. When lower, a warning is written, and it is changed when the no-GUI collector runs with `--reconfigure`.<br>*since 2018-07-05* |
| `SqlCapture.ase.config.statement_pipe_max_messages`<br>**ADVANCED** | `5000` | SQL Capture (ASE): the lowest wanted value of the ASE configuration `statement pipe max messages`. When lower, a warning is written, and it is changed when the no-GUI collector runs with `--reconfigure`.<br>*since 2018-07-05* |

## Environment variables

### DSQUERY

| Property | Default | Description |
|---|---|---|
| `DSQUERY` |  | The default Sybase server name (used when no server is given).<br>*since 2011-09-08* |

### SYBASE

| Property | Default | Description |
|---|---|---|
| `SYBASE` |  | Where the Sybase client software is installed (its interfaces file / sql.ini is used to look up server names).<br>*since 2011-08-25* |


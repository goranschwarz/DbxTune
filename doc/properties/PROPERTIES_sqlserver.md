# SqlServerTune (Microsoft SQL Server) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### BackupCheck

| Property | Default | Description |
|---|---|---|
| `BackupCheck.onRole` | `primary` | Servers with a standby: on which server a missing or old backup is reported (alarms and the Daily Summary Report). 'primary' = not on a standby, 'standby' = only on a standby (backups are taken there; do not use it for a server without a standby), 'any' = on every server. Follows the current role, also after a failover. SQL Server: the role of each database in its Availability Group, a database outside a group is always checked. A failed backup is always reported.<br>*since 2026-12-23* |
| `BackupCheck.onRole.log` |  | Same as 'Check Backups on Role', but for transaction log backups: 'primary', 'standby' or 'any'. Blank = same as 'Check Backups on Role'.<br>*since 2026-12-23* |

### BackupHistoryExtractor

| Property | Default | Description |
|---|---|---|
| `BackupHistoryExtractor.history.days` | `30` | How many days of backup history that are copied to the recording, for 'Backup History' in the Daily Summary Report.<br>*since 2026-12-22* |

### CmActiveStatements

| Property | Default | Description |
|---|---|---|
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.exclusiveLocksOnly`<br>**ADVANCED** | `true` | Only send Alarm AlarmEventHoldingLocksWhileWaitForClientInput, if we are holding any Exlusive Locks<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.gt`<br>**ADVANCED** | `180` | If Client is HOLDING-LOCKS at DBMS and 'ExecTimeInMs' is greater than ## seconds then send 'AlarmEventHoldingLocksWhileWaitForClientInput'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.skip.dbname`<br>**ADVANCED** |  | If 'HoldingLocksWhileWaitForClientInputInSec' is true; then we can filter out database names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '(db1\|db2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.skip.hostname`<br>**ADVANCED** |  | If 'HoldingLocksWhileWaitForClientInputInSec' is true; then we can filter out host names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '.*(dev\|test).*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.skip.procname`<br>**ADVANCED** |  | If 'HoldingLocksWhileWaitForClientInputInSec' is true; then we can filter out procedure names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '(proc1\|proc2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.skip.progname`<br>**ADVANCED** | `Report Server` | If 'HoldingLocksWhileWaitForClientInputInSec' is true; then we can filter out program names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of 'Report Server' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.HoldingLocksWhileWaitForClientInputInSec.skip.username`<br>**ADVANCED** |  | If 'HoldingLocksWhileWaitForClientInputInSec' is true; then we can filter out user names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '(user1\|user2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.gt`<br>**ADVANCED** | `60` | If 'ImBlockingOthersMaxTimeInSec' is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.skip.dbname`<br>**ADVANCED** |  | If 'ImBlockingOthersMaxTimeInSec' is true; then we can filter out database names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '(db1\|db2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.skip.hostname`<br>**ADVANCED** |  | If 'ImBlockingOthersMaxTimeInSec' is true; then we can filter out host names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '.*(dev\|test).*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.skip.procname`<br>**ADVANCED** |  | If 'ImBlockingOthersMaxTimeInSec' is true; then we can filter out procedure names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '(proc1\|proc2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.skip.progname`<br>**ADVANCED** | `Report Server` | If 'ImBlockingOthersMaxTimeInSec' is true; then we can filter out program names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of 'Report Server' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.ImBlockingOthersMaxTimeInSec.skip.username`<br>**ADVANCED** |  | If 'ImBlockingOthersMaxTimeInSec' is true; then we can filter out user names using a Regular expression... if (name.matches('regexp'))... This to remove alarms of '(user1\|user2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2024-03-15* |
| `CmActiveStatements.alarm.system.if.TempdbUsageMb.gt`<br>**ADVANCED** | `16384` | If 'TempdbUsageMb' is greater than ## then send 'AlarmEventExtensiveUsage'.<br>*since 2023-12-11* |
| `CmActiveStatements.alarm.system.if.TempdbUsageMb.internal.gt`<br>**ADVANCED** | `16384` | If 'TempdbUsageMb' and 'TempdbUsageMbInternal ' is greater than ## then send 'AlarmEventExtensiveUsage'.<br>*since 2026-06-20* |
| `CmActiveStatements.alarm.system.if.TempdbUsageMb.user.gt`<br>**ADVANCED** | `16384` | If 'TempdbUsageMb' and 'TempdbUsageMbUser' is greater than ## then send 'AlarmEventExtensiveUsage'.<br>*since 2026-06-20* |
| `CmActiveStatements.sample.BLOCKER` | `true` | Also sample the sessions that block others but are not active or already listed as holding locks (for example a sleeping session that holds an application lock): the BLOCKER section of the SQL.<br>*since 2024-07-02* |
| `CmActiveStatements.sample.holdingLocks` | `true` | Include SPID's that holds locks even if that are not active in the server.<br>*since 2018-07-05* |
| `CmActiveStatements.sample.liveQueryPlan` | `true` | Also get LIVE queryplan<br>*since 2026-11-15* |
| `CmActiveStatements.sample.monSqltext` | `true` | Also get SQL Text<br>*since 2018-07-05* |
| `CmActiveStatements.sample.showplan` | `true` | Also get queryplan<br>*since 2018-07-05* |
| `CmActiveStatements.sample.spidInputBuffer` | `true` | Get info from sys.dm_exec_input_buffer. This will help us to diagnose what SQL Text the client sent to SQL Server<br>*since 2026-11-15* |
| `CmActiveStatements.sample.spidLocks` | `true` | Do 'select &lt;i&gt;someCols&lt;/i&gt; from syslockinfo where spid = ?' on every row in the table. This will help us to diagnose what the current SQL statement is locking.<br>*since 2026-11-15* |
| `CmActiveStatements.sample.spidWaits` | `true` | Get info from CmSpidWait/dm_exec_session_wait_stats. This will help us to diagnose in detail what we have been waiting on since the last sample. NOTE: CmSpidWait needs to be enabled<br>*since 2026-11-15* |
| `CmActiveStatements.sample.stmntRunTimeOpInfo` | `true` | Get info from sys.dm_exec_query_profiles. This will help see how many Percent a Statement has been executed.<br>*since 2026-11-15* |
| `CmActiveStatements.sample.systemSpids` | `true` | Sample System SPID's<br>*since 2026-11-15* |

### CmAlwaysOn

| Property | Default | Description |
|---|---|---|
| `CmAlwaysOn.alarm.system.if.LogSendQueueSizeInMb.gt`<br>**ADVANCED** | `20` | If 'LogSendQueueSizeKb' is greater than ## (in MB) then send 'AlarmEventAgLogSendQueueSize'.<br>*since 2020-05-14* |
| `CmAlwaysOn.alarm.system.if.SecondaryCommitTimeLagInSeconds.gt`<br>**ADVANCED** | `900` | If 'SecondaryCommitTimeLag' is greater than ### Seconds, for any entry where 'locality' is 'REMOTE' and this is the PRIMARY server, then send 'AlarmEventAgSecondaryCommitTimeLag'.<br>*since 2020-05-14* |
| `CmAlwaysOn.alarm.system.on.BagPercentSkewed`<br>**ADVANCED** | `true` | if 'basic_features' is true and 'ag_name' group by PREFIX (chars before '_' or '-'), then ALL 'role_desc' should be the same in the LogicalGroup if this is not 100%. Which means: That some database(s) (within the logical group) is PRIMARY at the wrong location, which might be considdered as a 'SPLIT-BRAIN' but on a *logical level*. Send 'AlarmEventBagRolsPercentSkewed'.<br>*since 2020-05-14* |
| `CmAlwaysOn.alarm.system.on.RoleChange`<br>**ADVANCED** | `true` | When 'role_desc' changes, send 'AlarmEventAgRoleChange'.<br>*since 2020-05-14* |
| `CmAlwaysOn.alarm.system.on.SplitBrain`<br>**ADVANCED** | `true` | if 'Sample Live Remote Data' is enabled and 'role_desc' is 'PRIMARY' at both sides... send 'AlarmEventAgSplitBrain'.<br>*since 2020-05-14* |
| `CmAlwaysOn.alarm.system.on.UnExpectedState`<br>**ADVANCED** | `true` | When any of the columns 'xxx', 'yyy', 'zzz' contains an 'UnExpected State', send 'AlarmEventAgUnexpectedState'.<br>*since 2020-05-14* |
| `CmAlwaysOn.sample.live.remoteData` | `true` | Fetch Live Data from SECONDARY Server, so we can check for 'SPLIT-BRAIN' (role PRIMARY in more than one instance) or similar issues.<br>*since 2026-11-15* |
| `CmAlwaysOn.sample.live.remoteData.perfCounters`<br>**ADVANCED** | `true` | Fetch live Performance Counters from the SECONDARY servers, so remote performance counters can be evaluated on the local side. Also needs `CmAlwaysOn.sample.live.remoteData`.<br>*since 2026-11-29* |
| `CmAlwaysOn.update.primary` | `true` | Update Active DB<br>*since 2026-11-15* |
| `CmAlwaysOn.update.primary.intervalInSec` | `300` | Update Active DB, Every X second.<br>*since 2026-11-15* |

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
| `CmChattyStatements.sample.maxLogicalReads` | `100` | Only statements with 'last_logical_reads' at or below this value (CmExecQueryStats collects the ones above 100).<br>*since 2026-11-15* |
| `CmChattyStatements.sample.resyncMinutes` | `60` | Read ALL cheap statements (not only the ones executed since the previous sample) every ## minutes, and forget plans that are gone from the plan cache.<br>*since 2026-11-09* |
| `CmChattyStatements.sample.topRows` | `20` | Keep the top ## statements by executions in this sample, and the top ## by rows in this sample.<br>*since 2026-11-09* |

### CmColumnstore

| Property | Default | Description |
|---|---|---|
| `CmColumnstore.alarm.system.if.TupleMoverStuck`<br>**ADVANCED** | `false` | If a Columnstore index has a CLOSED rowgroup that has waited for the tuple mover longer than 'TupleMoverStuck OldestClosedRgMinutes', then send alarm 'AlarmEventColumnstoreTupleMoverStuck'. Off by default.<br>*since 2026-12-09* |
| `CmColumnstore.alarm.system.if.TupleMoverStuck.OldestClosedRgMinutes.gt`<br>**ADVANCED** | `240` | If 'TupleMoverStuck' is true: the oldest CLOSED rowgroup (column 'OldestClosedRgMinutes') must be older than ## minutes. The tuple mover normally compresses a closed rowgroup within about 5 minutes.<br>*since 2026-12-09* |

### CmDatabases

| Property | Default | Description |
|---|---|---|
| `CmDatabases.alarm.system.ag.mandatory.dbnames`<br>**ADVANCED** |  | If database do NOT belong to an Availability Group and are part of this list, then send 'AlarmEventDbNotInHadr'. format: Comma Separated List (Note: the 'dbname' can use regexp)<br>*since 2022-05-13* |
| `CmDatabases.alarm.system.ag.mandatory.dbnames.skip`<br>**ADVANCED** |  | If database do NOT belong to an Availability Group and are NOT part of this list, then send 'AlarmEventDbNotInHadr'. format: Comma Separated List (Note: the 'dbname' can use regexp)<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.ag.mandatory.dbnames.skip.system`<br>**ADVANCED** | `master, tempdb, model, msdb, SSISDB, ReportServer, ReportServerTempDB` | A list of SQL Server System databases to NOT check for Availability Group. format: Comma Separated List (Note: the 'dbname' can use regexp)<br>*since 2022-05-13* |
| `CmDatabases.alarm.system.if.DbScopedOptions.for.dbs`<br>**ADVANCED** |  | If 'db_scoped_nondefault_configs' is changed; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2025-11-30* |
| `CmDatabases.alarm.system.if.DbScopedOptions.for.srv`<br>**ADVANCED** |  | If 'db_scoped_nondefault_configs' is changed; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2025-11-30* |
| `CmDatabases.alarm.system.if.DbScopedOptions.is.changed`<br>**ADVANCED** | `true` | If 'db_scoped_nondefault_configs' is changed then send 'AlarmEventDatabaseOption'.<br>*since 2025-11-30* |
| `CmDatabases.alarm.system.if.DbScopedOptions.skip.dbs`<br>**ADVANCED** |  | If 'db_scoped_nondefault_configs' is changed; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2025-11-30* |
| `CmDatabases.alarm.system.if.DbScopedOptions.skip.srv`<br>**ADVANCED** |  | If 'db_scoped_nondefault_configs' is changed; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2025-11-30* |
| `CmDatabases.alarm.system.if.DbSizeInMbDiff.for.dbs`<br>**ADVANCED** |  | If 'DbSizeInMbDiff' is true; Only for the databases listed (regexp is used, blank=skip-no-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2022-10-14* |
| `CmDatabases.alarm.system.if.DbSizeInMbDiff.for.srv`<br>**ADVANCED** |  | If 'DbSizeInMbDiff' is true; Only for the servers listed (regexp is used, blank=skip-no-srv). After this rule the 'skip' rule is evaluated.<br>*since 2022-10-14* |
| `CmDatabases.alarm.system.if.DbSizeInMbDiff.gt`<br>**ADVANCED** | `10` | If 'DbSizeInMbDiff' is changed more than this value. (both grow and shrink sizes are respected.<br>*since 2022-10-14* |
| `CmDatabases.alarm.system.if.DbSizeInMbDiff.skip.dbs`<br>**ADVANCED** |  | If 'DbSizeInMbDiff' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2022-10-14* |
| `CmDatabases.alarm.system.if.DbSizeInMbDiff.skip.srv`<br>**ADVANCED** |  | If 'DbSizeInMbDiff' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2022-10-14* |
| `CmDatabases.alarm.system.if.LastDbBackupAgeInHours.for.dbs`<br>**ADVANCED** |  | If 'LastDbBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.LastDbBackupAgeInHours.for.srv`<br>**ADVANCED** |  | If 'LastDbBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.LastDbBackupAgeInHours.gt`<br>**ADVANCED** | `999999` | If 'LastDbBackupAgeInHours' is greater than ## then send 'AlarmEventOldBackup'.<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.LastDbBackupAgeInHours.skip.dbs`<br>**ADVANCED** | `(model\|tempdb)` | If 'LastDbBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LastDbBackupAgeInHours.skip.srv`<br>**ADVANCED** |  | If 'LastDbBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LastGoodCheckDbDays.gt`<br>**ADVANCED** | `.*=99999` | If DBCC CHECKDB hasn't been executed for X days... ('LastGoodCheckDbDays' is greater that ## DAYS) then send 'AlarmEventDbccCheckdbAge'. format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2021-12-14* |
| `CmDatabases.alarm.system.if.LastIncDbBackupAgeInHours.for.dbs`<br>**ADVANCED** |  | If 'LastIncDbBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2022-05-13* |
| `CmDatabases.alarm.system.if.LastIncDbBackupAgeInHours.for.srv`<br>**ADVANCED** |  | If 'LastIncDbBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2022-05-13* |
| `CmDatabases.alarm.system.if.LastIncDbBackupAgeInHours.gt`<br>**ADVANCED** | `999999` | If 'LastIncDbBackupAgeInHours' is greater than ## then send 'AlarmEventOldIncrementalBackup'.<br>*since 2022-05-13* |
| `CmDatabases.alarm.system.if.LastIncDbBackupAgeInHours.skip.dbs`<br>**ADVANCED** | `(model\|tempdb)` | If 'LastIncDbBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2022-05-13* |
| `CmDatabases.alarm.system.if.LastIncDbBackupAgeInHours.skip.srv`<br>**ADVANCED** |  | If 'LastIncDbBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2022-05-13* |
| `CmDatabases.alarm.system.if.LastLogBackupAgeInHours.for.dbs`<br>**ADVANCED** |  | If 'LastLogBackupAgeInHours' is true; Only for the databases listed (regexp is used, blank=skip-no-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LastLogBackupAgeInHours.for.srv`<br>**ADVANCED** |  | If 'LastLogBackupAgeInHours' is true; Only for the servers listed (regexp is used, blank=skip-no-srv). After this rule the 'skip' rule is evaluated.<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.LastLogBackupAgeInHours.gt`<br>**ADVANCED** | `999999` | If 'LastLogBackupAgeInHours' is greater than ## then send 'AlarmEventOldBackup'.<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.LastLogBackupAgeInHours.skip.dbs`<br>**ADVANCED** | `(master\|msdb\|model\|tempdb)` | If 'LastLogBackupAgeInHours' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.LastLogBackupAgeInHours.skip.srv`<br>**ADVANCED** |  | If 'LastLogBackupAgeInHours' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LowDbFreeSpaceInMb.lt`<br>**ADVANCED** |  | If 'LowDbFreeSpaceInMb' is greater than ## MB then send 'AlarmEventLowDbFreeSpace'. format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LowDbFreeSpaceInPct.gt`<br>**ADVANCED** |  | If 'LowDbFreeSpaceInPct' is less than ## Percent then send 'AlarmEventLowDbFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LowLogFreeSpaceInMb.lt`<br>**ADVANCED** |  | If 'LowLogFreeSpaceInMb' is greater than ## MB then send 'AlarmEventLowLogFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LowLogFreeSpaceInPct.gt`<br>**ADVANCED** |  | If 'LowLogFreeSpaceInPct' is less than ## Percent then send 'AlarmEventLowLogFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2018-07-05* |
| `CmDatabases.alarm.system.if.LowOsDiskFreeSpaceInMb.lt`<br>**ADVANCED** | `.*=500` | If 'LogOsDiskFreeMb' or 'DataOsDiskFreeMb' is less than ## MB then send 'AlarmEventLowOsDiskFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2019-05-09* |
| `CmDatabases.alarm.system.if.LowOsDiskFreeSpaceInPct.gt`<br>**ADVANCED** | `.*=95` | If 'LogOsDiskFreePct' or 'DataOsDiskFreePct' is less than ## Percent then send 'AlarmEventLowOsDiskFreeSpace'.format: db1=#, db2=#, db3=# (Note: the 'dbname' can use regexp)<br>*since 2019-05-09* |
| `CmDatabases.alarm.system.if.OldestTranInSeconds.gt`<br>**ADVANCED** | `60` | If 'OldestTranInSeconds' is greater than ## then send 'AlarmEventLongRunningTransaction'.<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.OldestTranInSeconds.skip.tranHost`<br>**ADVANCED** |  | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranHost.matches('regexp'))... This to remove alarms of '.*-prod-.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-02-14* |
| `CmDatabases.alarm.system.if.OldestTranInSeconds.skip.tranName`<br>**ADVANCED** |  | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranName.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2017-10-30* |
| `CmDatabases.alarm.system.if.OldestTranInSeconds.skip.tranProg`<br>**ADVANCED** |  | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranProg.matches('regexp'))... This to remove alarms of 'SQLAgent.*' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2022-11-28* |
| `CmDatabases.alarm.system.if.OldestTranInSeconds.skip.tranUser`<br>**ADVANCED** |  | If 'OldestTranInSeconds' is true; then we can filter out transaction names using a Regular expression... if (tranUser.matches('regexp'))... This to remove alarms of '(user1\|user2)' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-02-14* |
| `CmDatabases.alarm.system.if.PvsCleanupLagInMin.for.dbs`<br>**ADVANCED** |  | If 'PvsCleanupLagInMin' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsCleanupLagInMin.for.srv`<br>**ADVANCED** |  | If 'PvsCleanupLagInMin' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsCleanupLagInMin.gt`<br>**ADVANCED** | `60` | If 'PvsCleanupLagInMin' (ADR Persistent Version Store cleanup held back, in minutes) is greater than ## and 'PvsSizeInMb' is greater than 'PvsCleanupLagInMin MinPvsSizeMb' then send 'AlarmEventAdrCleanupStuck'.<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsCleanupLagInMin.minPvsSizeMb`<br>**ADVANCED** | `1024` | If 'PvsCleanupLagInMin' is true; Only alarm if 'PvsSizeInMb' is greater than ## MB (no alarms for small PVS).<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsCleanupLagInMin.skip.dbs`<br>**ADVANCED** |  | If 'PvsCleanupLagInMin' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsCleanupLagInMin.skip.srv`<br>**ADVANCED** |  | If 'PvsCleanupLagInMin' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsSizeOfUsedDataPct.for.dbs`<br>**ADVANCED** |  | If 'PvsSizeOfUsedDataPct' is true; Only for the databases listed (regexp is used, blank=for-all-dbs). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsSizeOfUsedDataPct.for.srv`<br>**ADVANCED** |  | If 'PvsSizeOfUsedDataPct' is true; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsSizeOfUsedDataPct.gt`<br>**ADVANCED** | `30.0` | If 'PvsSizeInMb' (ADR Persistent Version Store) is greater than ## percent of 'DataSizeUsedInMb' (but at least 'MinMb' and at most 'MaxMb') then send 'AlarmEventAdrPvsSizeHigh'.<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsSizeOfUsedDataPct.maxMb`<br>**ADVANCED** | `102400` | If 'PvsSizeOfUsedDataPct' is true; The threshold is never higher than ## MB (for very big databases, where the percent would be too high).<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsSizeOfUsedDataPct.minMb`<br>**ADVANCED** | `1024` | If 'PvsSizeOfUsedDataPct' is true; The threshold is never lower than ## MB (no alarms for small databases).<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsSizeOfUsedDataPct.skip.dbs`<br>**ADVANCED** |  | If 'PvsSizeOfUsedDataPct' is true; Discard databases listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.PvsSizeOfUsedDataPct.skip.srv`<br>**ADVANCED** |  | If 'PvsSizeOfUsedDataPct' is true; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-12-04* |
| `CmDatabases.alarm.system.if.QsFreeSpaceInMb.lt`<br>**ADVANCED** | `20` | If 'QsFreeSpaceInMb' is less that ## MB then send 'AlarmEventQueryStoreLowFreeSpace'. Note: This is not configurabe per database name<br>*since 2021-02-14* |
| `CmDatabases.alarm.system.if.QsIsOk.ne`<br>**ADVANCED** | `YES` | If 'QsIsOk' is not 'YES' (meaning 'QsDesiredState' and 'QsActualState' do not match) then send 'AlarmEventQueryStoreUnexpectedState'. Note: This is not configurabe per database name<br>*since 2021-02-14* |
| `CmDatabases.alarm.system.if.QsUsedPct.gt`<br>**ADVANCED** | `90.0` | If 'QsUsedSpaceInPct' more than ## Percent then send 'AlarmEventQueryStoreLowFreeSpace'. Note: This is not configurabe per database name<br>*since 2021-02-14* |
| `CmDatabases.alarm.system.if.state.not.in`<br>**ADVANCED** | `.*=(MULTI_USER\|ONLINE)` | If 'user_access_desc' or 'state_desc' do NOT match the regexp then send 'AlarmEventDatabaseState'. format: db1=(MULTI_USER\|RESTRICTED_USER\|ONLINE\|OFFLINE ), db2=(MULTI_USER\|ONLINE\|RESTORING) (Note: the 'dbname' can aslo be a regexp)<br>*since 2020-05-14* |
| `CmDatabases.alarm.system.if.vlf_count.gt`<br>**ADVANCED** | `5000` | If 'vlf_count' is greater than ## then send 'AlarmEventHighVirtualLogFileCount'.<br>*since 2025-10-05* |
| `CmDatabases.sample.locks` | `true` | For the SPID with the oldest open transaction in a database: also get a summary of the locks it holds.<br>*since 2020-03-06* |
| `CmDatabases.sample.monSqltext` | `true` | Get SQL Text (from monProcessSQLText) on on SPID's that has an open transaction<br>*since 2022-11-28* |
| `CmDatabases.sample.showplan` | `true` | Get sp_showplan on on SPID's that has an open transaction.<br>*since 2022-11-28* |
| `CmDatabases.sql.use.recompile.database_query_store_options` | `false` | When composing SQL for 'database_query_store_options' use OPTION (RECOMPILE)<br>*since 2026-12-15* |

### CmDeadlocks

| Property | Default | Description |
|---|---|---|
| `CmDeadlocks.sample.firstReadMinutes` | `15` | The first read (no previous read to continue from) keeps deadlocks from the last ## minutes.<br>*since 2026-11-15* |
| `CmDeadlocks.sample.maxErrors` | `3` | After ## failed or timed out reads in a row, this CM is turned off (enable it again to retry).<br>*since 2026-11-15* |
| `CmDeadlocks.sample.maxRowsPerSample` | `500` | Save at most ## deadlocks per sample (the rest are only counted in the log).<br>*since 2026-11-15* |
| `CmDeadlocks.sample.pendingReadSeconds` | `300` | Read for ## seconds after the deadlock counter went up (Extended Events writes the events to file with a delay).<br>*since 2026-11-15* |

### CmErrorLog

| Property | Default | Description |
|---|---|---|
| `CmErrorLog.alarm.system.errorNumber.skip.list`<br>**ADVANCED** | `4014, 17810, 17832, 17836` | Skip errors number in this list, that is if Severity is above that rule. format(comma separated list of numbers): 123, 321, 231<br>*since 2018-11-28* |
| `CmErrorLog.alarm.system.if.Severity.gt`<br>**ADVANCED** | `16` | If 'Severity' is greater than ## then send 'AlarmEventErrorLogEntry'.<br>*since 2018-11-27* |
| `CmErrorLog.alarm.system.on.ConfigChanges`<br>**ADVANCED** | `true` | On error log message 'The configuration option '.*' has been changed', send 'AlarmEventConfigChanges'.<br>*since 2019-04-07* |
| `CmErrorLog.alarm.system.on.LastBackupFailed`<br>**ADVANCED** | `true` | On error log message 'Msg=3041. BACKUP failed to complete the command ...', send 'AlarmEventLastDbBackupFailed' or 'AlarmEventLastWalBackupFailed' or 'AlarmEventLastBackupFailed'.<br>*since 2026-08-12* |
| `CmErrorLog.alarm.system.on.LastBackupFailed.ttl.minutes`<br>**ADVANCED** | `30` | On 'LastBackupFailed', how many minutes should the alarm be active for<br>*since 2026-08-12* |
| `CmErrorLog.alarm.system.on.LongIoRequests`<br>**ADVANCED** | `true` | On error log message 'I/O requests taking longer than 15 seconds to complete', send 'AlarmEventErrorLogEntry'.<br>*since 2020-05-14* |
| `CmErrorLog.alarm.system.on.PageErrorReadRetry`<br>**ADVANCED** | `true` | On Error 825, send 'AlarmEventErrorLogEntry'. Note that this is 'only' severity 10... Hence: We are *UPPGRADING* it to a more severe error<br>*since 2020-05-14* |
| `CmErrorLog.alarm.system.on.StackDump`<br>**ADVANCED** | `true` | On error log message '**Dump thread - ', collect the dump text and send 'AlarmEventStackDump'.<br>*since 2021-05-12* |
| `CmErrorLog.alarm.system.on.TransactionLogFull`<br>**ADVANCED** | `true` | On Error 9002, send 'AlarmEventFullTranLog'.<br>*since 2018-11-27* |
| `CmErrorLog.alarm.system.on.UserConnections`<br>**ADVANCED** | `true` | On Error 17300 or 17809, send 'AlarmEventConfigResourceIsUsedUp'.<br>*since 2018-11-27* |

### CmExecFunctionStats

| Property | Default | Description |
|---|---|---|
| `CmExecFunctionStats.sample.afterPrevSample` | `false` | Only show executions that has accured after the previous sample.<br>Note: Diff calculations will only be accurate if a row/record is present in previous samples.<br>If previous record was not present diff counters will be the same as the absolute value, and rate is simply calculated by taking the diff counter divided by sample time<br>*since 2026-11-15* |
| `CmExecFunctionStats.sample.extraWhereClause` |  | Add extra where clause to the query that fetches information.<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>*since 2026-11-15* |
| `CmExecFunctionStats.sample.lastXminutes` | `true` | Only show executions that has accured at the last X minutes (default is 10 minutes).<br>Note: This will just restrict number or rows a bit, It's probably better than 'Show only SQL executed since last sample time' but same rules applies.<br>Note: Number of minutes can be changed using the property: `CmExecFunctionStats.sample.lastXminutes.time`<br>*since 2026-11-15* |
| `CmExecFunctionStats.sample.lastXminutes.time` | `1500` | Number of minutes to show if this is enabled (default is 30 minutes).<br>*since 2026-11-15* |

### CmExecProcedureStats

| Property | Default | Description |
|---|---|---|
| `CmExecProcedureStats.sample.afterPrevSample` | `false` | Only show executions that has accured after the previous sample.<br>Note: Diff calculations will only be accurate if a row/record is present in previous samples.<br>If previous record was not present diff counters will be the same as the absolute value, and rate is simply calculated by taking the diff counter divided by sample time<br>*since 2026-11-15* |
| `CmExecProcedureStats.sample.extraWhereClause` |  | Add extra where clause to the query that fetches information.<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>*since 2026-11-15* |
| `CmExecProcedureStats.sample.lastXminutes` | `true` | Only show executions that has accured at the last X minutes (default is 10 minutes).<br>Note: This will just restrict number or rows a bit, It's probably better than 'Show only SQL executed since last sample time' but same rules applies.<br>Note: Number of minutes can be changed using the property: `CmExecProcedureStats.sample.lastXminutes.time`<br>*since 2026-11-15* |
| `CmExecProcedureStats.sample.lastXminutes.time` | `1500` | Number of minutes to show if this is enabled (default is 30 minutes).<br>*since 2026-11-15* |
| `CmExecProcedureStats.sample.tempProcSqlText` | `true` | Get the SQL Text of temporary procedures (#name in tempdb), from `sys.dm_exec_sql_text(sql_handle)`.<br>Other procedures get their text from the DDL Storage, which can't look up a temporary procedure (it belongs to a session, and may be gone).<br>Turn it off if it uses too much resources (many temporary procedures). The column SqlText is then always NULL.<br>*since 2026-12-16* |

### CmExecQueryStatPerDb

| Property | Default | Description |
|---|---|---|
| `CmExecQueryStatPerDb.disable.cm.onTimeoutException`<br>**ADVANCED** | `true` | Disable this Counter Model when it gets more than `CmExecQueryStatPerDb.disable.cm.onTimeoutException.gt.count` query timeouts in sequence. It is enabled again at the next recording database rollover.<br>*since 2026-11-29* |
| `CmExecQueryStatPerDb.disable.cm.onTimeoutException.gt.count`<br>**ADVANCED** | `10` count | When `CmExecQueryStatPerDb.disable.cm.onTimeoutException` is true: disable the Counter Model after more than this many query timeouts in sequence.<br>*since 2026-11-29* |
| `CmExecQueryStatPerDb.sample.ms.resourcedb` | `false` | Sample information about dbid=32767 (Microsoft System Resource DB). https://learn.microsoft.com/en-us/sql/relational-databases/databases/resource-database<br>*since 2023-01-20* |

### CmExecQueryStats

| Property | Default | Description |
|---|---|---|
| `CmExecQueryStats.sample.afterPrevSample` | `false` | Only show executions that has accured after the previous sample.<br>Note: Diff calculations will only be accurate if a row/record is present in previous samples.<br>If previous record was not present diff counters will be the same as the absolute value, and rate is simply calculated by taking the diff counter divided by sample time<br>*since 2018-07-05* |
| `CmExecQueryStats.sample.extraWhereClause` | `qs.max_logical_reads > 100` | Add extra where clause to the query that fetches information.<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>*since 2018-07-05* |
| `CmExecQueryStats.sample.lastXminutes` | `true` | Only show executions that has accured at the last X minutes (default is 60 minutes).<br>Note: This will just restrict number or rows a bit, It's probably better than 'Show only SQL executed since last sample time' but same rules applies.<br>Note: A statement that was idle for longer than X minutes, and is executed again, is counted as one execution (the 'last_xxx' values).<br>Note: Number of minutes can be changed using the property: `CmExecQueryStats.sample.lastXminutes.time`<br>*since 2018-07-05* |
| `CmExecQueryStats.sample.lastXminutes.time` | `60` | Number of minutes to show if this is enabled (default is 60 minutes).<br>A longer time = more rows in every sample (more memory, and more rows saved).<br>*since 2018-07-05* |

### CmExecTriggerStats

| Property | Default | Description |
|---|---|---|
| `CmExecTriggerStats.sample.afterPrevSample` | `false` | Only show executions that has accured after the previous sample.<br>Note: Diff calculations will only be accurate if a row/record is present in previous samples.<br>If previous record was not present diff counters will be the same as the absolute value, and rate is simply calculated by taking the diff counter divided by sample time<br>*since 2026-11-15* |
| `CmExecTriggerStats.sample.extraWhereClause` |  | Add extra where clause to the query that fetches information.<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>*since 2026-11-15* |
| `CmExecTriggerStats.sample.lastXminutes` | `true` | Only show executions that has accured at the last X minutes (default is 10 minutes).<br>Note: This will just restrict number or rows a bit, It's probably better than 'Show only SQL executed since last sample time' but same rules applies.<br>Note: Number of minutes can be changed using the property: `CmExecTriggerStats.sample.lastXminutes.time`<br>*since 2026-11-15* |
| `CmExecTriggerStats.sample.lastXminutes.time` | `1500` | Number of minutes to show if this is enabled (default is 30 minutes).<br>*since 2026-11-15* |

### CmIndexPhysical

| Property | Default | Description |
|---|---|---|
| `CmIndexPhysical.sample.minPageCount` | `1` | How many data pages should the table have to be included.<br>*since 2026-11-15* |
| `CmIndexPhysical.sample.mode` | `'SAMPLED'` | Parameter 5 to the function 'dm_db_index_physical_stats' (valid values are DEFAULT, 'LIMITED', 'SAMPLED' or 'DETAILED').<br>*since 2026-11-15* |

### CmJobScheduler

| Property | Default | Description |
|---|---|---|
| `CmJobScheduler.alarm.system.if.status.eq.FAILED_LAST_RUN`<br>**ADVANCED** | `true` | If 'status' is 'FAILED_LAST_RUN' send Alarm.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.FAILED_LAST_RUN.for.jobName`<br>**ADVANCED** |  | If 'FAILED_LAST_RUN'; Only for the JobName listed (regexp is used, blank=for-all-jobs). After this rule the 'skip' rule is evaluated.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.FAILED_LAST_RUN.for.srv`<br>**ADVANCED** |  | If 'FAILED_LAST_RUN'; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.FAILED_LAST_RUN.skip.jobName`<br>**ADVANCED** |  | If 'FAILED_LAST_RUN'; Discard JobName listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.FAILED_LAST_RUN.skip.srv`<br>**ADVANCED** |  | If 'FAILED_LAST_RUN'; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.MISSED`<br>**ADVANCED** | `true` | If 'status' is 'MISSED' send Alarm.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.MISSED.for.jobName`<br>**ADVANCED** |  | If 'MISSED'; Only for the JobName listed (regexp is used, blank=for-all-jobs). After this rule the 'skip' rule is evaluated.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.MISSED.for.srv`<br>**ADVANCED** |  | If 'MISSED'; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.MISSED.skip.jobName`<br>**ADVANCED** |  | If 'MISSED'; Discard JobName listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.MISSED.skip.srv`<br>**ADVANCED** |  | If 'MISSED'; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.RUNNING_LONG`<br>**ADVANCED** | `true` | If 'status' is 'RUNNING_LONG' send Alarm.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.RUNNING_LONG.for.jobName`<br>**ADVANCED** |  | If 'RUNNING_LONG'; Only for the JobName listed (regexp is used, blank=for-all-jobs). After this rule the 'skip' rule is evaluated.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.RUNNING_LONG.for.srv`<br>**ADVANCED** |  | If 'RUNNING_LONG'; Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.RUNNING_LONG.min.runtime.seconds`<br>**ADVANCED** | `120` | If 'RUNNING_LONG'; Only send Alarm if the job has been running for at least this many seconds (0 = no minimum). The 'status' column still shows 'RUNNING_LONG'.<br>*since 2026-12-15* |
| `CmJobScheduler.alarm.system.if.status.eq.RUNNING_LONG.skip.jobName`<br>**ADVANCED** |  | If 'RUNNING_LONG'; Discard JobName listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-05-29* |
| `CmJobScheduler.alarm.system.if.status.eq.RUNNING_LONG.skip.srv`<br>**ADVANCED** |  | If 'RUNNING_LONG'; Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2026-05-29* |
| `CmJobScheduler.when.status.FAILED_LAST_RUN.force.normal.html.table`<br>**ADVANCED** | `false` | Show the last run errors of a failed job as one normal HTML table also without a GUI. false = without a GUI one small table per row (easier to read in alarm mails on a phone).<br>*since 2026-05-29* |
| `CmJobScheduler.when.status.FAILED_LAST_RUN.get.errors` | `true` | For a job with status FAILED_LAST_RUN: get the error messages of the last run from msdb and put them in the column extra_info (cached per job and run).<br>*since 2026-05-29* |

### CmMemoryClerks

| Property | Default | Description |
|---|---|---|
| `CmMemoryClerks.alarm.system.if.USERSTORE_TOKENPERM.gt`<br>**ADVANCED** | `2048` | If 'SizeMB' for type='USERSTORE_TOKENPERM', name='TokenAndPermUserStore' is greater than ## then send 'AlarmEventMemoryClerkWarning'.<br>*since 2024-10-08* |

### CmMemoryGrants

| Property | Default | Description |
|---|---|---|
| `CmMemoryGrants.sample.liveQueryPlan` | `true` | Also get LIVE queryplan<br>*since 2026-11-15* |
| `CmMemoryGrants.sample.queryPlan` | `true` | Also get queryplan<br>*since 2026-11-15* |
| `CmMemoryGrants.sample.sqlText` | `true` | Also get SQL Text<br>*since 2026-11-15* |

### CmMemoryGrantsSum

| Property | Default | Description |
|---|---|---|
| `CmMemoryGrantsSum.alarm.system.if.sum.waiter_count.gt`<br>**ADVANCED** | `0` | If 'waiter_count' in the SUM row is greater than ## then send 'AlarmEventMemoryGrantWait'.<br>*since 2023-01-20* |

### CmOpenTransactions

| Property | Default | Description |
|---|---|---|
| `CmOpenTransactions.sample.spidLocks` | `true` | Do 'select &lt;i&gt;someCols&lt;/i&gt; from syslockinfo where spid = ?' on every row in the table. This will help us to diagnose what the current SQL statement is locking.<br>*since 2026-11-15* |

### CmOptimizer

| Property | Default | Description |
|---|---|---|
| `CmOptimizer.graph.OptimizerStatKeys.csv`<br>**ADVANCED** |  | Comma separated list of the optimizer counters shown as lines in the graph 'Optimizer Statistics by Type per Second'.<br>*since 2024-10-08* |
| `CmOptimizer.nonPctCounters.csv`<br>**ADVANCED** |  | Comma separated list of counters (from `sys.dm_exec_query_optimizer_info`) that get no percent value in the column pct (their value is not a count of optimizations).<br>*since 2024-10-08* |

### CmPerfCounters

| Property | Default | Description |
|---|---|---|
| `CmPerfCounters.alarm.system.if.FreeListStalls.gt`<br>**ADVANCED** | `0.5` | If 'Free list stalls/sec' is greater than 0.5 then send 'AlarmEventPerfCounterWarning'.<br>*since 2020-11-03* |
| `CmPerfCounters.alarm.system.if.FreeListStalls.raise.delay`<br>**ADVANCED** | `120` | If 'Free list stalls/sec' is true and has been so for 2 minutes then proceed with the Alarm Raise.<br>*since 2021-02-22* |
| `CmPerfCounters.alarm.system.if.LazyWrites.gt`<br>**ADVANCED** | `20.0` | If 'Lazy writes/sec' is greater than 20 then send 'AlarmEventPerfCounterWarning'.<br>*since 2021-02-22* |
| `CmPerfCounters.alarm.system.if.LazyWrites.raise.delay`<br>**ADVANCED** | `180` | If 'Lazy writes/sec' is true and has been so for 3 minutes then proceed with the Alarm Raise.<br>*since 2021-02-22* |
| `CmPerfCounters.alarm.system.if.LiteralSql.compilations.gt`<br>**ADVANCED** | `5.0` | Only look for 'LiteralSql' (scan the plan cache) when 'SQL Compilations/sec' is greater than ##.<br>*since 2026-11-07* |
| `CmPerfCounters.alarm.system.if.LiteralSql.planCount.gt`<br>**ADVANCED** | `50` | If more than ## plans with the same 'query_hash' (statements that only differ in their literals) was created since the previous sample then send 'AlarmEventLiteralSql'.<br>*since 2026-11-07* |
| `CmPerfCounters.alarm.system.if.LiteralSql.sqlText.maxLen`<br>**ADVANCED** | `2048` | If 'LiteralSql' is true; Max length of the example SQL Text (the statements often differ at the end, in the WHERE clause). The full text is in the extended description; the alarm description (max 512 chars) holds the start and the end of it.<br>*since 2026-11-16* |
| `CmPerfCounters.alarm.system.if.LiteralSql.sqlText.removeNewLines`<br>**ADVANCED** | `true` | If 'LiteralSql' is true; Replace newlines in the example SQL Text with a space.<br>*since 2026-11-16* |
| `CmPerfCounters.LiteralSql.lookup.disable.timeMs`<br>**ADVANCED** | `5000` ms | The 'LiteralSql' check scans the plan cache: if that lookup takes longer than this, the check is disabled until the collector is restarted. Also used as the query timeout of the lookup.<br>*since 2026-11-07* |
| `CmPerfCounters.LiteralSql.lookup.warn.timeMs`<br>**ADVANCED** | `500` ms | The 'LiteralSql' check scans the plan cache: log an info message when that lookup takes longer than this.<br>*since 2026-11-07* |

### CmPlanCacheHistory

| Property | Default | Description |
|---|---|---|
| `CmPlanCacheHistory.sample.top`<br>**ADVANCED** | `1000` rows | Max number of rows (`SELECT TOP n`) returned by the plan cache history query (plans grouped by creation date and hour).<br>*since 2022-04-10* |

### CmSessions

| Property | Default | Description |
|---|---|---|
| `CmSessions.alarm.system.if.ChattySession.gt`<br>**ADVANCED** | `100.0` | If any session sends more than ## requests per second with few logical reads each, for several samples in a row, then send alarm 'AlarmEventChattySession'. SQL Server has no request counter per session, so this counts the network packets the server receives (column 'net_bytes_received', which is packets, not bytes): a tiny request is one packet, a request bigger than the packet size is several, a server side cursor is one per fetch (that is chatty too), bulk loads are skipped. This is often an application doing N+1 (one tiny query per row of another query). It can also be a busy normal session (a connection pool, a queue consumer): confirm N+1 in the Daily Summary Report section 'Possible N+1 / Chatty Statements', which matches the repeated statement to the statement whose rows drive it.<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.maxReadsPerRequest`<br>**ADVANCED** | `10.0` | If 'ChattySession' is true; Only if the session does fewer than ## logical reads per request (many cheap requests, not a batch job doing real work). Not used when unknown: on a pooled connection sp_reset_connection sets the session's logical reads to 0.<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.samples`<br>**ADVANCED** | `3` | If 'ChattySession' is true; The session must be above the threshold in ## samples in a row.<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.skip.login`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard Logins listed (regexp is used).<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.ChattySession.skip.program`<br>**ADVANCED** |  | If 'ChattySession' is true; Discard ProgramNames listed (regexp is used). DbxTune's own connections are always discarded.<br>*since 2026-11-08* |
| `CmSessions.alarm.system.if.EndpointType.is.DAC`<br>**ADVANCED** | `true` | If any user is connected via the DAC (Dedicated Admin Connection), then send alarm 'AlarmEventDacInUse'.<br>*since 2021-02-14* |
| `CmSessions.alarm.system.if.StatementExecInSec.gt`<br>**ADVANCED** | `10800` | If any SPID's has been executed a single SQL Statement for more than ## seconds, then send alarm 'AlarmEventLongRunningStatement'.<br>*since 2021-01-15* |
| `CmSessions.alarm.system.if.StatementExecInSec.skip.cmd`<br>**ADVANCED** | `^(BACKUP \|RESTORE ).*` | If 'StatementExecInSec' is true; Discard Commands listed (regexp is used).<br>*since 2021-01-15* |
| `CmSessions.alarm.system.if.StatementExecInSec.skip.dbname`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard databases listed (regexp is used).<br>*since 2021-01-15* |
| `CmSessions.alarm.system.if.StatementExecInSec.skip.login`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard Logins listed (regexp is used).<br>*since 2021-01-15* |
| `CmSessions.alarm.system.if.StatementExecInSec.skip.progName`<br>**ADVANCED** | `(TdService)` | If 'StatementExecInSec' is true; Discard ProgramName listed (regexp is used).<br>*since 2025-10-05* |
| `CmSessions.alarm.system.if.StatementExecInSec.skip.tranName`<br>**ADVANCED** |  | If 'StatementExecInSec' is true; Discard TranName listed (regexp is used).<br>*since 2021-01-15* |
| `CmSessions.alarm.system.if.WaitInfo`<br>**ADVANCED** | `false` | If any users has 'WaitInfo', then send alarm 'AlarmEventDebugWaitInfo' for debugging purposes.<br>*since 2022-12-08* |
| `CmSessions.alarm.system.if.WaitInfo.maxCount.gt`<br>**ADVANCED** | `2` | If 'WaitInfo' is enabled 'maxCount' must be above ##.<br>*since 2022-12-08* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.login_name`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'login_name' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-29* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.login_name.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.login_name.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.program_name`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'program_name' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-29* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.program_name.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmSessions.alarm.system.mandatory.contentList.forColName.program_name.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |
| `CmSessions.onWaitResource.getPageInfo`<br>**ADVANCED** | `true` | When a session waits on a PAGE resource: look up which object and index the page belongs to (`sys.dm_db_page_info` from SQL Server 2019, otherwise `dbcc page`). Turned off for the connection if it is not permitted.<br>*since 2023-02-19* |
| `CmSessions.onWaitResource.KEY.getLockedTableData`<br>**ADVANCED** | `true` | When a session waits on a KEY lock: read the locked row (`SELECT ... (NOLOCK) WHERE %%lockres%% = ...`) and show it in the wait resource info. Needs SELECT permission on the table.<br>*since 2023-02-19* |

### CmSpidWait

| Property | Default | Description |
|---|---|---|
| `CmSpidWait.sample.extraWhereClause` |  | Add extra where clause to the query that fetches data rows for SPID's<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>Examples:<br>- Only users with the login 'sa'<br>`session_id in (select spid from sys.sysprocesses where loginame = 'sa') `<br>- Only with programs that has logged in via 'xxx'<br>`session_id in (select spid from sys.sysprocesses where program_name = 'xxx') `<br>- Only with clients that has logged in from the host 'host99'<br>`session_id in (select spid from sys.sysprocesses where hostname = 'host99') `<br>- Only with clients that has logged in from the IP address '192.168.0.123'<br>`session_id in (select session_id from sys.dm_exec_connections where client_net_address = '192.168.0.123') `<br>- Only with clients that has logged in to ASE in the last 60 seconds<br>`session_id in (select spid from sys.sysprocesses where datediff(ss,login_time,getdate()) < 60)`<br>*since 2018-07-05* |
| `CmSpidWait.trendGraph.skipWaitTypeList` |  | Skip specific 'wait_type' from beeing in ThrendGraph<br>*since 2022-11-28* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.availableWorkers.lt`<br>**ADVANCED** | `25` | If 'availableWorkers' is LESS than ## then send 'AlarmEventLowOnWorkerThreads'.<br>*since 2023-08-18* |
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'srvVersion' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |
| `CmSummary.alarm.system.if.deadlockCount.gt`<br>**ADVANCED** | `0.0` | If 'DeadlockCount' (Number of Deadlocks in last sample) is greater than ## then send 'AlarmEventDeadlockAlarm'.<br>*since 2023-10-18* |
| `CmSummary.alarm.system.if.deadlockCount.movingAverageInMinutes`<br>**ADVANCED** | `10` | Number of minutes for a Moving Average, when calculating above 'DeadlockCount'. 0=No-Moving-Average (just use the last sampled counter value<br>*since 2023-10-18* |
| `CmSummary.alarm.system.if.deadlockCount.waitForDetails.maxSeconds`<br>**ADVANCED** | `180` | Hold the first raise of 'DeadlockCount' for up to ## seconds, until CmDeadlocks has the details (objects, statements, timeline picture): SQL Server writes them to 'system_health' up to 2 minutes after the counter. 0 = raise at once (without details). Not used when CmDeadlocks is not active.<br>*since 2026-11-16* |
| `CmSummary.alarm.system.if.LockWaits.gt`<br>**ADVANCED** | `5` | If 'LockWaits' (number of spid's that has waited more than the threshold) is greater than ## then send 'AlarmEventBlockingLockAlarm'.<br>*since 2017-10-30* |
| `CmSummary.alarm.system.if.LockWaits.threshold.seconds`<br>**ADVANCED** | `30` | Number of seconds before we start to count 'LockWaits', which makes it a threshold input to when 'LockWaits' will fire.<br>*since 2021-05-12* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.gt`<br>**ADVANCED** | `60` | If 'oldestOpenTranInSec' is greater than ## then send 'AlarmEventLongRunningTransaction'.<br>*since 2018-07-05* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.skip.cmd`<br>**ADVANCED** |  | If 'oldestOpenTranInSec' is true; then we can filter out transaction names using a Regular expression... if (cmd.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-05-12* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.skip.dbname`<br>**ADVANCED** |  | If 'oldestOpenTranInSec' is true; then we can filter out transaction names using a Regular expression... if (dbname.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-05-12* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.skip.login`<br>**ADVANCED** |  | If 'oldestOpenTranInSec' is true; then we can filter out transaction names using a Regular expression... if (login.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-05-12* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.skip.tranName`<br>**ADVANCED** |  | If 'oldestOpenTranInSec' is true; then we can filter out transaction names using a Regular expression... if (tranName.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2018-07-05* |
| `CmSummary.alarm.system.if.oldestOpenTranInSec.skip.waitType`<br>**ADVANCED** | `(BROKER_RECEIVE_WAITFOR)` | If 'oldestOpenTranInSec' is true; then we can filter out transaction names using a Regular expression... if (waitType.matches('regexp'))... This to remove alarms of 'DUMP DATABASE' or similar. A good place to test your regexp is 'http://www.regexplanet.com/advanced/java/index.html'.<br>*since 2021-05-12* |
| `CmSummary.alarm.system.if.requestsWaitingForWorkers.gt`<br>**ADVANCED** | `0` | If 'requestsWaitingForWorkers' is greater than ## then send 'AlarmEventOutOfWorkerThreads'.<br>*since 2023-08-18* |
| `CmSummary.alarm.system.if.suspectPageCount.gt`<br>**ADVANCED** | `0` | If 'suspectPageCount' (number of records in 'msdb.dbo.suspect_pages') is greater than ## then send 'AlarmEventSuspectPages'.<br>*since 2022-11-26* |
| `CmSummary.alarm.system.sqlAgent.expected.status`<br>**ADVANCED** | `(Running\|unknown:.*)` | If 'sql_agent_status' is not in the regex; then send 'AlarmEventSqlAgentStatus'.<br>*since 2025-10-05* |
| `CmSummary.oldestOpenTran.discard.tempdb`<br>**ADVANCED** | `false` | Ignore transactions in tempdb when the oldest open transaction (oldestOpenTranInSec) is calculated.<br>*since 2021-04-23* |
| `CmSummary.sample.rootBlockerSpids`<br>**ADVANCED** | `true` | When there are lock waits: also get the list of root blocker SPIDs (the sessions at the head of the blocking chains).<br>*since 2023-10-06* |
| `CmSummary.sample.tempdb.spid.usage`<br>**ADVANCED** | `true` | Get the tempdb space usage per session on every sample (needs VIEW SERVER STATE). It is used by other Counter Models to show tempdb usage per SPID.<br>*since 2022-11-26* |
| `CmSummary.suspectPageCount.enabled`<br>**ADVANCED** | `true` | Get the columns suspectPageCount and suspectPageErrors from `msdb.dbo.suspect_pages` (not on Azure SQL Database). false = they are -1.<br>*since 2022-11-26* |

### CmTempdbSpidUsage

| Property | Default | Description |
|---|---|---|
| `CmTempdbSpidUsage.alarm.system.if.TotalUsageMb_abs.gt`<br>**ADVANCED** | `20480` | If any SPID's is using TotalUsageMb_abs more than #### MB, then send alarm 'AlarmEventTempdbSpidUsage'.<br>*since 2022-04-10* |
| `CmTempdbSpidUsage.alarm.system.if.TotalUsageMb_abs.skip.login`<br>**ADVANCED** |  | If 'TotalUsageMb_abs' is true; Discard Logins listed (regexp is used).<br>*since 2022-04-10* |
| `CmTempdbSpidUsage.alarm.system.if.TotalUsageMb_abs.skip.program_name`<br>**ADVANCED** |  | If 'TotalUsageMb_abs' is true; Discard program_name's listed (regexp is used).<br>*since 2022-04-10* |
| `CmTempdbSpidUsage.sample.sqlText` | `false` | Sample last executed SQL Text from the client.<br>Note: This may NOT be the SQL Statement that is responsible for the tempdb usage, it's just the lastest SQL text executed by the session_id.<br>*since 2026-11-15* |
| `CmTempdbSpidUsage.sample.systemThreads` | `true` | Sample System SPID's that executes in the SQL Server.<br>Note: This is not a filter, you will have to wait for next sample time for this option to take effect.<br>*since 2018-07-05* |
| `CmTempdbSpidUsage.sample.TotalUsageMb.min` | `1.0` | Sample only records with 'TotalUsageMb' above this amount of MB<br>*since 2026-11-15* |

### CmWaitStats

| Property | Default | Description |
|---|---|---|
| `CmWaitStats.alarm.system.if.wait_time_ms.RESOURCE_SEMAPHORE.gt`<br>**ADVANCED** | `20000` | If 'wait_time_ms' for 'RESOURCE_SEMAPHORE' is greater than ## then send 'AlarmEventToxicWait'.<br>*since 2023-08-18* |
| `CmWaitStats.alarm.system.if.wait_time_ms.THREADPOOL.gt`<br>**ADVANCED** | `20000` | If 'wait_time_ms' for 'THREADPOOL' is greater than ## then send 'AlarmEventToxicWait'.<br>*since 2023-08-18* |
| `CmWaitStats.local.graph.skip.set`<br>**ADVANCED** |  | Comma separated list of wait types that are not shown in the Counter Model's local graph (the column SkipInLocalGraphs, also changed from the table in the GUI).<br>*restart required, since 2019-04-18* |
| `CmWaitStats.sql.skip.filter.enabled`<br>**ADVANCED** | `true` | Leave out the default skip list of wait types (benign/idle waits) already in the SQL (`wait_type NOT IN (...)`). false = all wait types are fetched.<br>*since 2019-04-18* |
| `CmWaitStats.trend.graph.skip.set`<br>**ADVANCED** |  | Comma separated list of wait types that are not included in the trend graphs (the column SkipInTrendGraphs, also changed from the table in the GUI).<br>*restart required, since 2019-04-18* |

### CmWaitStatsPerDb

| Property | Default | Description |
|---|---|---|
| `CmWaitStatsPerDb.sample.extraWhereClause` |  | Add extra where clause to the query that fetches data rows for SPID's<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>Examples:<br>- Only users with the login 'sa'<br>`session_id in (select spid from sys.sysprocesses where loginame = 'sa') `<br>- Only with programs that has logged in via 'xxx'<br>`session_id in (select spid from sys.sysprocesses where program_name = 'xxx') `<br>- Only with clients that has logged in from the host 'host99'<br>`session_id in (select spid from sys.sysprocesses where hostname = 'host99') `<br>- Only with clients that has logged in from the IP address '192.168.0.123'<br>`session_id in (select session_id from sys.dm_exec_connections where client_net_address = '192.168.0.123') `<br>- Only with clients that has logged in to ASE in the last 60 seconds<br>`session_id in (select spid from sys.sysprocesses where datediff(ss,login_time,getdate()) < 60)`<br>*since 2026-11-15* |

### CmWho

| Property | Default | Description |
|---|---|---|
| `CmWho.alarm.system.mandatory.contentList.forColName.loginame`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'loginame' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-29* |
| `CmWho.alarm.system.mandatory.contentList.forColName.loginame.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmWho.alarm.system.mandatory.contentList.forColName.loginame.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |
| `CmWho.alarm.system.mandatory.contentList.forColName.program_name`<br>**ADVANCED** |  | If any of the specified 'names/values' in the list is missing from the column 'program_name' then send alarm 'AlarmEventMissingMandatoryContent'.<br>*since 2026-11-29* |
| `CmWho.alarm.system.mandatory.contentList.forColName.program_name.for.srv`<br>**ADVANCED** |  | Only for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-03-14* |
| `CmWho.alarm.system.mandatory.contentList.forColName.program_name.skip.srv`<br>**ADVANCED** |  | Discard servers listed (regexp is used). Before this rule the 'for/keep' rule is evaluated.<br>*since 2026-03-14* |
| `CmWho.sample.systemThreads` | `false` | Sample System SPID's that executes in the ASE Server.<br>Note: This is not a filter, you will have to wait for next sample time for this option to take effect.<br>*since 2018-07-05* |

### CmWhoIsActive

| Property | Default | Description |
|---|---|---|
| `CmWhoIsActive.sample.additionalInfo` | `false` | `@get_additional_info = 1 `<br>Get additional non-performance-related information about the session or request:<br>&emsp;text_size, language, date_format, date_first, quoted_identifier, arithabort, ansi_null_dflt_on, ansi_defaults, ansi_warnings, ansi_padding, ansi_nulls, concat_null_yields_null, transaction_isolation_level, lock_timeout, deadlock_priority, row_count, command_type<br>If a SQL Agent job is running, an subnode called agent_info will be populated with some or all of the following:<br>&emsp; job_id, job_name, step_id, step_name, msdb_query_error (in the event of an error)<br>If @get_task_info is set to 2 and a lock wait is detected, a subnode called block_info will be populated with some or all of the following:<br>&emsp; lock_type, database_name, object_id, file_id, hobt_id, applock_hash, metadata_resource, metadata_class_id, object_name, schema_name<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.blockLeaders` | `false` | `@find_block_leaders = 1 `<br>Walk the blocking chain and count the number of total SPIDs blocked all the way down by a given session. Also enables task_info Level 1, if @get_task_info is set to 0<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.locks` | `false` | `@get_locks = 1 `<br>Gets associated locks for each request, aggregated in an XML format<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.memoryInfo` | `false` | `@get_memory_info = 1 `<br>Get additional information related to workspace memory: requested_memory, granted_memory, max_used_memory, and memory_info.<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.outerCommand` | `false` | `@get_outer_command = 1 `<br>Get the associated outer ad hoc query or stored procedure call, if available<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.plans` | `false` | `@get_plans = 1 `<br>Get associated query plans for running tasks, if available<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.sleepingSpids` | `false` | `@show_sleeping_spids = 2 `<br>true = 'pulls all sleeping SPIDs'<br>false = 'pulls only those sleeping SPIDs that also have an open transaction'<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.systemThreads` | `false` | `@show_system_spids = 1 `<br>Retrieve data about system sessions<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.taskInfo` | `false` | `@get_task_info = 2 `<br>true = 'pulls all available task-based metrics, including: number of active tasks, current wait stats, physical I/O, context switches, and blocker information',<br>false = 'a lightweight mode that pulls the top non-CXPACKET wait, giving preference to blockers'<br>*since 2026-11-15* |
| `CmWhoIsActive.sample.transactionInfo` | `false` | `@get_transaction_info = 1 `<br>Enables pulling transaction log write info, transaction duration, and the implicit_transaction identification column<br>*since 2026-11-15* |

### CounterControllerSqlServer

| Property | Default | Description |
|---|---|---|
| `CounterControllerSqlServer.deadlock.blitzLock.force`<br>**ADVANCED** | `false` | At rollover: run `sp_BlitzLock` to report the deadlocks of the period, also when CmDeadlocks already saves them in the recording.<br>*since 2026-11-15* |
| `CounterControllerSqlServer.disable.LastQueryPlanStats`<br>**ADVANCED** |  | SQL Server 2019 and later: do not use Actual-Query-Plans (trace flag 2451 or `LAST_QUERY_PLAN_STATS`), get the estimated plans from `sys.dm_exec_query_plan` instead.<br>*since 2021-02-14* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.BackupHistory.issue.for.srv` |  | 'Backup History' in the Daily Summary Report: only flag it (FYI/WARNING) for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.BackupHistory.issue.skip.srv` |  | 'Backup History' in the Daily Summary Report: never flag it (FYI/WARNING) for the servers listed (regexp is used), for example development servers without backups. The section is still in the report. Before this rule the 'for' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.IndexAnalysis.unused.minDays` | `7` days | Daily Summary Report, index analysis: indexes are only reported as unused when the usage counters cover at least this many days (server running time, counter or index age), else they say too little.<br>*since 2026-11-05* |
| `DailySummaryReport.SqlServerJobScheduler.skip.msg.numbers.csv` | `50000` | Daily Summary Report, SQL Server Agent jobs: comma separated TSQL error numbers that are left out of the job steps with errors or warnings. Empty = none skipped.<br>*since 2024-11-25* |
| `DailySummaryReport.SqlServerJobScheduler.skip.severity.below` | `10` | Daily Summary Report, SQL Server Agent jobs: TSQL job step messages with a severity below this are left out of the job steps with errors or warnings. 0 = none skipped.<br>*since 2024-11-25* |
| `DailySummaryReport.SqlServerJobScheduler.timeline.gantt.bucket.size.in.minutes`<br>**ADVANCED** | `5` minutes | Daily Summary Report, SQL Server Agent jobs: bucket size of the mini Gantt chart that shows when each job ran during the last 24 hours.<br>*restart required, since 2026-06-30* |
| `DailySummaryReport.SqlServerLiteralSql.minPlanCount` | `10` | Literal SQL section (SQL Server): list a query_hash when it had at least this many plans in one sample (or a LiteralSql alarm).<br>*since 2026-12-01* |
| `DailySummaryReport.SqlServerPlanCacheHistory.top.rows` | `50` rows | Daily Summary Report, SQL Server plan cache history: number of rows shown in the table.<br>*since 2022-04-10* |
| `DailySummaryReport.SqlServerWaitStats.samplePeriodInminutes` | `10` minutes | Daily Summary Report, SQL Server wait statistics: the charts sum the wait time into periods of this many minutes.<br>*since 2020-11-03* |
| `DailySummaryReport.SqlServerWaitStats.selected.wait_types` | `ASYNC_NETWORK_IO, LCK_M_S, LCK_M_U, LCK_M_IX, LCK_M_X, LATCH_SH, LATCH_EX, PAGEIOLATCH_SH, PAGEIOLATCH_EX, PAGELATCH_SH, PAGELATCH_EX, SOS_SCHEDULER_YIELD, ASYNC_IO_COMPLETION, WRITELOG, TDC, OLEDB, RESOURCE_SEMAPHORE` | Daily Summary Report, SQL Server wait statistics: comma separated wait types shown in the pre-selected wait types chart.<br>*since 2020-11-03* |
| `DailySummaryReport.SqlServerWaitStats.top.count` | `20` | Daily Summary Report, SQL Server wait statistics: number of wait types in the top list for the whole period.<br>*since 2020-11-03* |

### DbmsConfig

| Property | Default | Description |
|---|---|---|
| `DbmsConfig.SpBlitz.param.checkServerInfo`<br>**ADVANCED** | `1` | DBMS Config, sp_Blitz: the `@CheckServerInfo` parameter (1 = also list server information).<br>*since 2023-08-18* |
| `DbmsConfig.SpBlitz.param.CheckUserDatabaseObjects`<br>**ADVANCED** | `0` | DBMS Config, sp_Blitz: the `@CheckUserDatabaseObjects` parameter (1 = also check the objects in the user databases: slower).<br>*since 2023-08-18* |

### DbmsConfigIssue

| Property | Default | Description |
|---|---|---|
| `DbmsConfigIssue.memory.warning.threshold.gt.percentOfPhysicalMemory` | `95.0` percent | Config check: `max server memory (MB)` above this percent of the physical memory is reported as probably too high.<br>*since 2022-04-10* |
| `DbmsConfigIssue.memory.warning.threshold.lt.percentOfPhysicalMemory` | `70.0` percent | Config check: `max server memory (MB)` below this percent of the physical memory is reported as probably too low.<br>*since 2022-04-10* |
| `DbmsConfigIssue.version.days` | `1095` days | Config check: warn when the build date of the SQL Server version (from `@@version`) is older than this many days (install a later Cumulative Update).<br>*since 2022-05-13* |

### OsIoStatSlowIo

| Property | Default | Description |
|---|---|---|
| `OsIoStatSlowIo.above.AvgServ_ms` | `50` ms | Daily Summary Report, slow database file IO: only list samples where the file's average service time (`AvgServ_ms` in `CmDeviceIo_rate`) is above this.<br>*since 2019-09-05* |
| `OsIoStatSlowIo.above.TotalIOs` | `2` | Daily Summary Report, slow database file IO: only list samples where the file did more than this many IOs per second (`TotalIOs` in `CmDeviceIo_rate`).<br>*since 2019-09-05* |

### Other (&lt;APP_NAME&gt;)

| Property | Default | Description |
|---|---|---|
| `<APP_NAME>.ObjectLookupInspectorSqlServer.view.parse.send.tables`<br>**ADVANCED** | `true` | DDL Storage: when a view is looked up, parse its SQL text and send the tables it uses to the DDL Storage too.<br>*since 2022-03-05* |
| `<APP_NAME>.ObjectLookupInspectorSqlServer.xmlPlan.parse.send.tables`<br>**ADVANCED** | `true` | DDL Storage: when the XML plan of a statement is saved, parse its SQL text and send the tables it uses to the DDL Storage too.<br>*since 2022-03-05* |

### SqlServerDbSize

| Property | Default | Description |
|---|---|---|
| `SqlServerDbSize.alarm.DaysToFull.data.error` | `7` days | Daily Summary Report, database space forecast: a database whose DATA is predicted to be full within this many days is CRITICAL, and an alarm is raised (see `SqlServerDbSize.alarm.DaysToFull.enable`).<br>*since 2026-03-14* |
| `SqlServerDbSize.alarm.DaysToFull.data.warning` | `14` days | Daily Summary Report, database space forecast: a database whose DATA is predicted to be full within this many days is marked WARNING in the report (no alarm).<br>*since 2026-03-14* |
| `SqlServerDbSize.alarm.DaysToFull.enable` | `false` | Daily Summary Report, database space forecast: raise an alarm for each database predicted to be full within the CRITICAL days. `false` = only shown in the report.<br>*since 2026-03-14* |
| `SqlServerDbSize.alarm.DaysToFull.log.error` | `7` days | Daily Summary Report, database space forecast: a database whose LOG is predicted to be full within this many days is CRITICAL, and an alarm is raised (see `SqlServerDbSize.alarm.DaysToFull.enable`).<br>*since 2026-03-14* |
| `SqlServerDbSize.alarm.DaysToFull.log.warning` | `14` days | Daily Summary Report, database space forecast: a database whose LOG is predicted to be full within this many days is marked WARNING in the report (no alarm).<br>*since 2026-03-14* |
| `SqlServerDbSize.alarm.DaysToFull.skip.dbnames` |  | Daily Summary Report, database space forecast: comma separated database names (regexp allowed) that never raise a space full alarm. Empty = none skipped.<br>*since 2026-03-14* |
| `SqlServerDbSize.dbxCentral.DaysToFull.days`<br>**ADVANCED** | `30` days | Daily Summary Report, database space forecast: days of history DbxCentral uses for the prediction. If DbxCentral can't be reached, the local recording (about 24 hours) is used.<br>*since 2026-03-14* |
| `SqlServerDbSize.dbxCentral.DaysToFull.sampleMinutes`<br>**ADVANCED** | `60` minutes | Daily Summary Report, database space forecast: DbxCentral downsamples the history into buckets of this many minutes for the prediction.<br>*since 2026-03-14* |

### SqlServerJobSchedulerExtractor

| Property | Default | Description |
|---|---|---|
| `SqlServerJobSchedulerExtractor.outliers.calc.historical.days` | `30` days | SQL Server Job Scheduler (Daily Summary Report): how many days of the msdb job history are used for the average and standard deviation when job step outliers (steps that ran longer than normal) are found.<br>*since 2024-11-25* |
| `SqlServerJobSchedulerExtractor.overview.calc.historical.days` | `30` days | SQL Server Job Scheduler (Daily Summary Report): the historical columns of the job overview (averages and counts) are based on this many days of the msdb job history.<br>*since 2024-11-25* |
| `SqlServerJobSchedulerExtractor.search.errorMessage` | `ERROR-MSG: ` | SQL Server Job Scheduler (Daily Summary Report): job steps whose message contains this text are shown as WARNING in the errors section. Empty = no search.<br>*since 2024-11-25* |

### SqlServerJobSchedulerTimeline

| Property | Default | Description |
|---|---|---|
| `SqlServerJobSchedulerTimeline.refreshTime.default`<br>**ADVANCED** | `0` seconds | Default auto refresh interval of the SQL Server Job Scheduler timeline page when the URL has no `refresh`. 0 = no auto refresh.<br>*since 2025-02-08* |
| `SqlServerJobSchedulerTimeline.startTime.default`<br>**ADVANCED** | `-2h` | Default `startTime` of the SQL Server Job Scheduler timeline page when the URL has none, for example `-2h`, `TODAY`, `-1d` or an absolute timestamp.<br>*since 2025-02-08* |

### SqlServerQueryStoreDdlExtractor

| Property | Default | Description |
|---|---|---|
| `SqlServerQueryStoreDdlExtractor.cron`<br>**ADVANCED** | `35 23 * * *` | SQL Server Query Store DDL Extractor (no-GUI collector): cron schedule for the job that reads the top SQL statements from the Query Store of each database, and sends their tables to the DDL Storage.<br>*restart required, since 2022-04-10* |
| `SqlServerQueryStoreDdlExtractor.start`<br>**ADVANCED** | `true` | SqlServerTune: start the job that reads the top SQL statements from the Query Store and sends their tables to the DDL Storage (when, see `SqlServerQueryStoreDdlExtractor.cron`).<br>*restart required, since 2022-04-10* |
| `SqlServerQueryStoreDdlExtractor.top.count`<br>**ADVANCED** | `40` | SQL Server Query Store DDL Extractor: how many of the top SQL statements (per sort column: executions, duration, CPU, I/O, ...) in each database are examined for table names.<br>*since 2022-04-10* |

### SqlServerTune

| Property | Default | Description |
|---|---|---|
| `SqlServerTune.CmAny.context_info_str.enable`<br>**ADVANCED** | `true` | Add the column context_info_str (the binary `context_info` of the session as a string) in the session/statement Counter Models. Turn off if it causes problems.<br>*since 2023-05-17* |
| `SqlServerTune.CmAny.resolve.sqlAgent.programName.enable`<br>**ADVANCED** | `true` | Replace the SQL Agent job/step ids in program_name ('SQLAgent - TSQL JobStep (Job 0x... : Step n)') with the job and step names.<br>*since 2023-11-02* |
| `SqlServerTune.jdbc.socketTimeout`<br>**ADVANCED** | `60000` ms | JDBC `socketTimeout` of the collector's connection to SQL Server: a query that gets no answer for this long fails (instead of hanging the collector).<br>*since 2018-07-05* |
| `SqlServerTune.nogui.autoEnable.traceflag.lastQueryPlanStats`<br>**ADVANCED** | `false` | No-GUI, SQL Server 2019 and later: when neither trace flag 2451 nor `LAST_QUERY_PLAN_STATS` is enabled, run `dbcc traceon(2451, -1)` at connect to get Actual-Query-Plans (lost when SQL Server restarts).<br>*since 2021-10-08* |
| `SqlServerTune.nogui.autoEnable.traceflag.liveQueryPlans`<br>**ADVANCED** | `false` | No-GUI, SQL Server 2016 SP1 up to 2019: when trace flag 7412 is missing, run `dbcc traceon(7412, -1)` at connect to get Live-Query-Plans of other sessions (lost when SQL Server restarts).<br>*since 2021-10-08* |
| `SqlServerTune.nogui.onConnect.enable.conn.prop.encrypt`<br>**ADVANCED** | `true` | No-GUI: add `encrypt=true` to the JDBC URL options when connecting to SQL Server, unless `encrypt` is already given.<br>*since 2022-11-27* |
| `SqlServerTune.nogui.onConnect.enable.conn.prop.trustServerCertificate`<br>**ADVANCED** | `true` | No-GUI: add `trustServerCertificate=true` to the JDBC URL options when connecting to SQL Server, unless `trustServerCertificate` is already given.<br>*since 2022-11-27* |
| `SqlServerTune.objectIdCahe.bulkLoadOnStart`<br>**ADVANCED** | `true` | Load the object id to name cache for all databases when the collector connects. The Counter Models CmIndexUsage, CmIndexOpStat, CmIndexPhysical and CmTableSize then get the names from the cache instead of resolving them in their SQL.<br>*since 2021-09-26* |
| `SqlServerTune.objectIdCahe.lockTimeout`<br>**ADVANCED** | `1000` ms | `SET LOCK_TIMEOUT` on the connection used by the object id cache, so its lookups do not wait long for locks.<br>*since 2021-09-26* |
| `SqlServerTune.onConnect.setNetworkTimeout.ms`<br>**ADVANCED** | `60000` ms | JDBC network timeout set on the monitor connection at connect: a call that waits longer than this for the server is aborted. 0 or less = not set.<br>*since 2023-08-18* |
| `SqlServerTune.onPcsDatabaseRollover.captureBackupHistory` | `true` | Before the recording database rolls over: copy the backup history (msdb) into the recording, for the Daily Summary Report.<br>*since 2026-03-14* |
| `SqlServerTune.onPcsDatabaseRollover.captureBackupHistory.daysToCopy` | `14` days | How many days of backup history are copied at rollover. -1 = all.<br>*since 2026-03-14* |
| `SqlServerTune.onPcsDatabaseRollover.captureJobScheduler` | `true` | Before the recording database rolls over: copy the SQL Agent job history into the recording, for the Daily Summary Report.<br>*since 2024-11-25* |
| `SqlServerTune.onPcsDatabaseRollover.captureJobScheduler.daysToCopy` | `1` days | How many days of SQL Agent job history are copied at rollover. -1 = all.<br>*since 2024-11-25* |
| `SqlServerTune.onPcsDatabaseRollover.captureQueryStore` | `true` | Before the recording database rolls over: copy the Query Store data of each database that has Query Store enabled into the recording, for the Daily Summary Report.<br>*since 2021-02-14* |
| `SqlServerTune.onPcsDatabaseRollover.captureQueryStore.daysToCopy` | `1` days | How many days of Query Store data are copied at rollover. -1 = all.<br>*since 2021-02-14* |
| `SqlServerTune.onPcsDatabaseRollover.captureQueryStore.skipServer`<br>**ADVANCED** |  | Regular expression of server names whose Query Store should not be copied at rollover. Empty = no server is skipped.<br>*since 2021-02-14* |
| `SqlServerTune.onRefresh.setDirtyReads`<br>**ADVANCED** | `true` | Before each sample: `SET TRANSACTION ISOLATION LEVEL READ UNCOMMITTED` on the monitor connection, so the collector's queries are not blocked by locks.<br>*since 2020-11-03* |
| `SqlServerTune.onRefresh.setLockTimeout`<br>**ADVANCED** | `false` | Before each sample: `SET LOCK_TIMEOUT` (`SqlServerTune.onRefresh.setLockTimeout.ms`) on the monitor connection, so a blocked query gives up instead of waiting.<br>*since 2021-02-14* |
| `SqlServerTune.onRefresh.setLockTimeout.ms`<br>**ADVANCED** | `3000` ms | The lock timeout used when `SqlServerTune.onRefresh.setLockTimeout` is true.<br>*since 2021-02-14* |

### SqlServerUtils

| Property | Default | Description |
|---|---|---|
| `SqlServerUtils.getLockSummaryForSpid.timeout.seconds`<br>**ADVANCED** | `3` seconds | Query timeout for the lock summary of a session (the locks it holds and the sessions waiting for it), used by the blocking details.<br>*since 2024-07-02* |


# RsTune (SAP Replication Server) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### CmAdminDiskSpace

| Property | Default | Description |
|---|---|---|
| `CmAdminDiskSpace.alarm.system.if.SpaceFreeSegs.lt`<br>**ADVANCED** | `2048` | If 'SpaceFreeSegs' is LESS than #### ,send send 'AlarmEventRsSdUsage'.<br>*since 2018-07-05* |
| `CmAdminDiskSpace.alarm.system.if.SpaceUsedPct.lt`<br>**ADVANCED** | `70` | If 'SpaceUsedPct' is LESS than ##, send send 'AlarmEventRsSdUsage'.<br>*since 2018-07-05* |
| `CmAdminDiskSpace.alarm.system.if.SpaceUsedSegs.gt`<br>**ADVANCED** | `8192` | If 'SpaceUsedSegs' is GREATER than ####, send 'AlarmEventRsSdUsage'.<br>*since 2018-07-05* |

### CmAdminStats

| Property | Default | Description |
|---|---|---|
| `CmAdminStats.sample.reset.after` | `false` | Clear counters after we have sampled data from RepServer.<br>Executes: admin statistics, 'RESET'<br>*since 2018-07-05* |

### CmDbQueueSizeInRssd

| Property | Default | Description |
|---|---|---|
| `CmDbQueueSizeInRssd.alarm.system.if.size.gt`<br>**ADVANCED** | `8192` | If 'size' is GREATER than ####, send 'AlarmEventRsDbQueueSize'.<br>*since 2018-07-05* |

### CmRsMemory

| Property | Default | Description |
|---|---|---|
| `CmRsMemory.alarm.system.if.InMemoryControl`<br>**ADVANCED** | `true` | If any module is in Memory Control. column 'Object(State)' contains '.*(Ctrl)', send 'AlarmEventRsInMemoryControl'.<br>*since 2022-02-07* |
| `CmRsMemory.alarm.system.if.MemoryUsedPct.1.gt`<br>**ADVANCED** | `60` | If 'MemoryUsedPct' is GREATER than ## pct, send 'AlarmEventRsMemoryUsage'.<br>*since 2018-07-05* |
| `CmRsMemory.alarm.system.if.MemoryUsedPct.2.gt`<br>**ADVANCED** | `70` | If 'MemoryUsedPct' is GREATER than ## pct, send 'AlarmEventRsMemoryUsage'.<br>*since 2018-07-05* |
| `CmRsMemory.alarm.system.if.MemoryUsedPct.3.gt`<br>**ADVANCED** | `80` | If 'MemoryUsedPct' is GREATER than ## pct, send 'AlarmEventRsMemoryUsage'.<br>*since 2018-07-05* |
| `CmRsMemory.alarm.system.if.MemoryUsedPct.4.gt`<br>**ADVANCED** | `90` | If 'MemoryUsedPct' is GREATER than ## pct, send 'AlarmEventRsMemoryUsage'.<br>*since 2018-07-05* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'rsVersion' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |

### CmWsRepLatency

| Property | Default | Description |
|---|---|---|
| `CmWsRepLatency.alarm.system.if.ActiveState.ne`<br>**ADVANCED** | `Active/` | If 'ActiveState' does NOT match the regexp send 'AlarmEventRsWsState'.<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.if.ApplyAgeInMinutes.for.logicalName`<br>**ADVANCED** |  | If 'ApplyAgeInMinutes' is true; Only for the LogicalName listed (regexp is used, blank=for-all). After this rule the 'skip' rule is evaluated.<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.if.ApplyAgeInMinutes.gt`<br>**ADVANCED** | `20` | If 'ApplyAgeInMinutes' is greater than ## then send 'AlarmEventRsReplicationAge'.<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.if.ApplyAgeInMinutes.skip.logicalName`<br>**ADVANCED** |  | If 'ApplyAgeInMinutes' is true; Discard LogicalName listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.if.DataAgeInMinutes.for.logicalName`<br>**ADVANCED** |  | If 'DataAgeInMinutes' is true; Only for the LogicalName listed (regexp is used, blank=for-all). After this rule the 'skip' rule is evaluated.<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.if.DataAgeInMinutes.gt`<br>**ADVANCED** | `60` | If 'DataAgeInMinutes' is greater than ## then send 'AlarmEventRsReplicationAge'.<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.if.DataAgeInMinutes.skip.logicalName`<br>**ADVANCED** |  | If 'DataAgeInMinutes' is true; Discard LogicalName listed (regexp is used). Before this rule the 'for/keep' rule is evaluated<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.if.StandbyState.ne`<br>**ADVANCED** | `Active/` | If 'StandbyState' does NOT match the regexp send 'AlarmEventRsWsState'.<br>*since 2018-07-05* |
| `CmWsRepLatency.alarm.system.MandatoryLogicalConnections.list`<br>**ADVANCED** | `ALL` | Logical Connection names that MUST be present, if not send 'AlarmEventRsMissingLogicalConnection'. This can be a comma separated list of Logical Connection Names. If config is 'ALL', it means: Remember ALL present logical connections. if any are dropped: raise alarm. To reset this 'in-memory' list, restart RsTune (or create the file '${tmpdir}/RsTune.reset.saved.MandatoryLogicalConnections').<br>*since 2021-04-10* |
| `CmWsRepLatency.update.active` | `true` | Update Active DB<br>*since 2018-07-05* |
| `CmWsRepLatency.update.active.intervalInSec` | `300` | Update Active DB, Every X second.<br>*since 2018-07-05* |
| `CmWsRepLatency.update.maxWaitTimeMs` | `500` | Sleep X milliseconds between the update and the select (so data have time to replicate)<br>*since 2018-07-05* |

## Environment variables

### DSQUERY

| Property | Default | Description |
|---|---|---|
| `DSQUERY` |  | The default Sybase server name (used when no server is given).<br>*since 2011-09-08* |

### SYBASE

| Property | Default | Description |
|---|---|---|
| `SYBASE` |  | Where the Sybase client software is installed (its interfaces file / sql.ini is used to look up server names).<br>*since 2011-08-25* |


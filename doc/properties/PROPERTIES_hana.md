# HanaTune (SAP HANA) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### CmPlanCacheDetails

| Property | Default | Description |
|---|---|---|
| `CmPlanCacheDetails.sample.afterPrevSample` | `false` | Only show executions that has accured after the previous sample.<br>Note: Diff calculations will only be accurate if a row/record is present in previous samples.<br>If previous record was not present diff counters will be the same as the absolute value, and rate is simply calculated by taking the diff counter divided by sample time<br>*since 2015-03-31* |
| `CmPlanCacheDetails.sample.extraWhereClause` |  | Add extra where clause to the query that fetches information.<br>To check SQL statement that are used: Right click on the 'tab', and choose 'Properties'<br>Examples:<br>- Only users with the login 'sa'<br>`S.SESSION_USER_NAME = 'SYSTEM' `<br>- Only for some specific SCHEMA<br>`S.SCHEMA_NAME = 'SOME_NAME' `<br>- Only for some specific Table<br>`S.ACCESSED_TABLE_NAMES like '%TABLE1%' `<br>- Only for some specific SQL Statemets<br>`S.STATEMENT_STRING like '%SOME_STRING%' `<br>*since 2011-12-11* |
| `CmPlanCacheDetails.sample.lastXminutes` | `true` | Only show executions that has accured at the last X minutes (default is 10 minutes).<br>Note: This will just restrict number or rows a bit, It's probably better than 'Show only SQL executed since last sample time' but same rules applies.<br>Note: Number of minutes can be changed using the property: `CmPlanCacheDetails.sample.lastXminutes.time`<br>*since 2015-06-23* |
| `CmPlanCacheDetails.sample.lastXminutes.time` | `10` | Number of minutes to show if this is enabled (default is 10 minutes).<br>*since 2015-06-23* |

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'VERSION' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |


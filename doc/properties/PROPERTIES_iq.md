# IqTune (SAP IQ) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md) · [Properties for all collectors](PROPERTIES_collectors.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### CmSummary

| Property | Default | Description |
|---|---|---|
| `CmSummary.alarm.system.if.dbmsVersionString.changed`<br>**ADVANCED** | `true` | If 'atAtVersion' string was changed, then send 'AlarmEventDbmsVersionString'.<br>*since 2024-10-08* |

## Environment variables

### DSQUERY

| Property | Default | Description |
|---|---|---|
| `DSQUERY` |  | The default Sybase server name (used when no server is given).<br>*since 2011-09-08* |

### SYBASE

| Property | Default | Description |
|---|---|---|
| `SYBASE` |  | Where the Sybase client software is installed (its interfaces file / sql.ini is used to look up server names).<br>*since 2011-08-25* |


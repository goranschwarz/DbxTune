# All collectors (not DbxCentral) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### conn

| Property | Default | Description |
|---|---|---|
| `conn.dbms.cloud.credentialsFile` |  | GCP credentials JSON file used for IAM database authentication to the monitored Postgres. Blank = the cloud host monitor's credentials file (`conn.hostmon.cloud.credentialsFile`), else Application Default Credentials.<br>*since 2026-11-20* |
| `conn.dbms.cloud.iamAuth` |  | Log in to the monitored Postgres (GCP Cloud SQL) with IAM database authentication: when the password is empty (or `iam`/`gcp-iam`), a GCP OAuth2 access token is used as the password.<br>*since 2026-11-20* |
| `conn.dbmsDisplayName` |  | The name DbxCentral shows on the server's button on the start page. Same as the command line switch `-N, --displayName`.<br>*since 2023-01-20* |
| `conn.dbmsHost` |  | The DBMS host name (with `conn.dbmsPort`). Normally the command line switch `-S, --server host:port`.<br>*since 2018-07-05* |
| `conn.dbmsHostPort` |  | The DBMS host and port as `host:port` (several: `host1:port1,host2:port2`). Normally the command line switch `-S, --server`.<br>*since 2018-07-05* |
| `conn.dbmsName` |  | The DBMS server name (as in the interfaces file / sql.ini for ASE). Normally the command line switch `-S, --server`.<br>*since 2018-07-05* |
| `conn.dbmsPassword` |  | The DBMS password. Normally not set: the password is read from `${HOME}/.passwd.enc` (maintained with dbxPassword.sh / dbxPassword.bat), or the command line switch `-P, --passwd`.<br>*secret, since 2018-07-05* |
| `conn.dbmsPort` |  | The DBMS port number (with `conn.dbmsHost`).<br>*since 2018-07-05* |
| `conn.dbmsServerAlias` |  | An alternate name for the server, used in the recording and in DbxCentral instead of the host name. Same as the command line switch `-A, --serverAlias`.<br>*since 2018-07-05* |
| `conn.dbmsUsername` |  | The DBMS user the collector logs in with. Normally the command line switch `-U, --user`.<br>*since 2018-07-05* |
| `conn.hostmon.cloud.cacheTtlSec`<br>**ADVANCED** | `30` seconds | How long a cloud host monitoring snapshot (metrics fetched from the cloud provider) is reused before it is fetched again.<br>*restart required, since 2026-11-20* |
| `conn.hostmon.cloud.credentialsFile` |  | GCP credentials JSON file (service account, gcloud ADC, ...) used for Cloud Monitoring and Cloud Logging. Blank = Application Default Credentials.<br>*restart required, since 2026-11-20* |
| `conn.hostmon.cloud.instance` |  | Cloud instance id of the monitored database instance, or a shorthand like `project:region:instance` or `project:instance`.<br>*restart required, since 2026-11-20* |
| `conn.hostmon.cloud.logFilter`<br>**ADVANCED** |  | Extra Cloud Logging filter expression, added with `AND (...)` to the filter that reads the Postgres error log of the instance.<br>*restart required, since 2026-11-20* |
| `conn.hostmon.cloud.logResourceNames`<br>**ADVANCED** |  | Cloud Logging resource names to read the error log from (comma separated), for example a central log view `projects/<p>/locations/<region>/buckets/<b>/views/<v>`. `{project}`, `{region}` and `{instance}` are replaced. Blank = auto-detect.<br>*restart required, since 2026-11-26* |
| `conn.hostmon.cloud.maxLogRowsPerSample`<br>**ADVANCED** | `500` rows | Max number of cloud error log entries read per sample.<br>*restart required, since 2026-11-20* |
| `conn.hostmon.cloud.project` |  | Cloud project id of the monitored database instance (GCP). Blank = taken from the credentials file, an IAM user name (`sa@project.iam`) or the environment.<br>*restart required, since 2026-11-20* |
| `conn.hostmon.cloud.provider` | `GCP` | Cloud provider for cloud host monitoring and the cloud error log: `GCP` (Google Cloud SQL), `AWS` (Amazon RDS / Aurora) or `AZURE` (Azure Database).<br>*restart required, since 2026-11-20* |
| `conn.hostmon.cloud.region` |  | Cloud region of the monitored database instance, for example `europe-north1`. Optional.<br>*restart required, since 2026-11-20* |
| `conn.hostmon.local` |  | Run the host monitor commands on this machine, not over SSH (the collector runs on the DBMS host). Normally the command line switch `--localHostMon`.<br>*since 2023-02-04* |
| `conn.hostmon.local.wrapper.cmd` |  | With `conn.hostmon.local`: a command that wraps the local host monitor commands (like `sudo -u user` or a container exec). Normally the command line switch `--localHostMonWrapperCmd`.<br>*since 2023-02-04* |
| `conn.jdbcUrlOptions`<br>**ADVANCED** |  | Extra options added to the JDBC URL of the DBMS connection.<br>*since 2018-07-05* |
| `conn.sshHostname` |  | Host Monitoring (SSH): the host to connect to. Normally the command line switch `-s, --sshServer`. Not set, but a user is: the DBMS host is used.<br>*since 2011-08-25* |
| `conn.sshKeyFile` |  | Host Monitoring (SSH): a private key file to log in with, instead of a password. Same as the command line switch `-k, --sshKeyFile`.<br>*since 2018-11-01* |
| `conn.sshPassword` |  | Host Monitoring (SSH): the password. Normally not set: read from `${HOME}/.passwd.enc` (dbxPassword.sh / dbxPassword.bat), or the command line switch `-p, --sshPasswd`.<br>*secret, since 2011-08-25* |
| `conn.sshPort` |  | Host Monitoring (SSH): the port (default 22).<br>*since 2011-08-25* |
| `conn.sshUsername` |  | Host Monitoring (OS counters, with SSH): the user to log in with. Normally the command line switch `-u, --sshUser`.<br>*since 2011-08-25* |

### CounterSet

| Property | Default | Description |
|---|---|---|
| `CounterSet.template.default` | `NOT_SET` | The template level (SMALL, MEDIUM, LARGE, ALL) this file was made for. A Counter Model that is not in this file (for example one added in a newer release) is recorded when it is part of this level.<br>*since 2026-06-20* |

### DbmsObjectIdCache

| Property | Default | Description |
|---|---|---|
| `DbmsObjectIdCache.dbms.lookup.notFound.call.createObject`<br>**ADVANCED** | `false` | When an object id has not been found `DbmsObjectIdCache.dbms.lookup.notFound.threshold` times: cache a placeholder (`-unknown-object-`) for it instead of returning nothing.<br>*since 2022-11-26* |
| `DbmsObjectIdCache.dbms.lookup.notFound.threshold`<br>**ADVANCED** | `5` | How many times an object id that is not found in the DBMS is looked up again. After that the DBMS is not asked again for that id.<br>*since 2022-11-26* |
| `DbmsObjectIdCache.lowOnMememory.removePct`<br>**ADVANCED** | `20` percent | When the JVM is low on memory: remove this percent of the entries in the DBMS object id cache (object id to name lookups).<br>*since 2021-02-22* |

### DbxTune

| Property | Default | Description |
|---|---|---|
| `DbxTune.central.registration.token`<br>**ADVANCED** |  | Shared token the collectors use to authenticate to DbxCentral (collector registration, fetching active alarms and the server group). Must be the same on DbxCentral and on all collectors; change it from the built-in default.<br>*secret, since 2026-03-23* |
| `DbxTune.central.url` |  | Base URL of DbxCentral, for example `http://dbxcentral:8080`. When set (and not localhost) the collector pushes its info file to DbxCentral at startup, so DbxCentral can find and manage it. Blank = no push.<br>*since 2026-03-23* |
| `DbxTune.nogui.management.http.auth.token`<br>**ADVANCED** |  | Authorization value of the collector's management HTTP server (published in the collector's info file). Blank = a random token is generated at each start.<br>*restart required, secret, since 2023-12-11* |
| `DbxTune.nogui.management.http.listener.address`<br>**ADVANCED** | `127.0.0.1` | Address the collector's management HTTP server listens on. `127.0.0.1` = local connections only (DbxCentral on the same host), `0.0.0.0` = all network interfaces.<br>*restart required, since 2023-12-11* |
| `DbxTune.nogui.management.http.listener.port`<br>**ADVANCED** | `8900` | First port the collector's management HTTP server tries; if it is busy the next ports are tried. 0 = any free port.<br>*restart required, since 2023-12-11* |
| `DbxTune.nogui.management.sqlQueryTool.allowPrivilegedLogin` | `false` | Allow DbxCentral's SQL Query Tool also when the collector's DBMS login is privileged (sysadmin, superuser, DBA, ...). Off by default, a collector should not use a privileged login.<br>*since 2026-11-27* |
| `DbxTune.nogui.management.sqlQueryTool.enabled` | `true` | Allow DbxCentral's SQL Query Tool to run ad-hoc SQL on the monitored DBMS through this collector (`/api/mgt/exec-sql`). false = turned off.<br>*since 2026-11-27* |
| `DbxTune.nogui.management.start`<br>**ADVANCED** | `true` | Start the collector's management HTTP server (REST API under `/api/mgt/...`), used by DbxCentral to read and change the collector's configuration, restart it, run reports, etc.<br>*restart required, since 2023-12-11* |

### ExecPlanCache

| Property | Default | Description |
|---|---|---|
| `ExecPlanCache.lowOnMememory.removeAgeInMinutes`<br>**ADVANCED** | `60` minutes | When the JVM is low on memory: remove the execution plans in the plan cache that have not been used for this many minutes.<br>*since 2021-12-14* |

### h2

| Property | Default | Description |
|---|---|---|
| `h2.pg.port`<br>**ADVANCED** | `15435` | First port tried for H2's PostgreSQL protocol server; the next free port is used if it is taken.<br>*restart required, since 2017-10-30* |
| `h2.pg.startServer`<br>**ADVANCED** | `true` | Start H2's PostgreSQL protocol server for the recording database.<br>*restart required, since 2017-10-30* |
| `h2.tcp.port`<br>**ADVANCED** | `19092` | First port tried for H2's TCP server; the next free port is used if it is taken.<br>*restart required, since 2017-10-30* |
| `h2.tcp.startServer`<br>**ADVANCED** | `true` | Start H2's TCP server for the recording database (so other programs can read it while it is recorded).<br>*restart required, since 2017-10-30* |
| `h2.web.port`<br>**ADVANCED** | `18082` | First port tried for H2's web console; the next free port is used if it is taken.<br>*restart required, since 2017-10-30* |
| `h2.web.startServer`<br>**ADVANCED** | `true` | Start H2's web console for the recording database.<br>*restart required, since 2017-10-30* |

### hostmon

| Property | Default | Description |
|---|---|---|
| `hostmon.udc.<UDC_NAME>.addDatetimeColumn.<COL_NAME>`<br>**ADVANCED** |  | User Defined Host Monitor Counter: a date/time column `<COL_NAME>`. Its value: `{sqlColumnNumber=N, parseColumnNumber=N, isNullable=true\|false, description=text}` (sqlColumnNumber = the column's position in the table, parseColumnNumber = the field in the command's output line, 0 = none).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.addIntColumn.<COL_NAME>` |  | User Defined Host Monitor Counter: an integer column `<COL_NAME>`. Its value: `{sqlColumnNumber=N, parseColumnNumber=N, isNullable=true\|false, description=text}` (sqlColumnNumber = the column's position in the table, parseColumnNumber = the field in the command's output line, 0 = none).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.addStatColumn.<COL_NAME>` |  | User Defined Host Monitor Counter: a number column `<COL_NAME>` that is part of the average / sum calculation (numeric). Its value: `{sqlColumnNumber=N, parseColumnNumber=N, isNullable=true\|false, description=text, precision=10, scale=1}` (sqlColumnNumber = the column's position in the table, parseColumnNumber = the field in the command's output line, 0 = none).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.addStrColumn.<COL_NAME>` |  | User Defined Host Monitor Counter: a text column `<COL_NAME>`. Its value: `{sqlColumnNumber=N, parseColumnNumber=N, isNullable=true\|false, description=text, length=N}` (sqlColumnNumber = the column's position in the table, parseColumnNumber = the field in the command's output line, 0 = none).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.allowRows.<COL_NAME>`<br>**ADVANCED** |  | User Defined Host Monitor Counter: only keep the output lines where column `<COL_NAME>` matches this regular expression.<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.description` |  | User Defined Host Monitor Counter: what it shows (the tab's tooltip).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.displayName` |  | User Defined Host Monitor Counter: the name shown on the tab and in DbxCentral (default: the name).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph` |  | User Defined Host Monitor Counter: true = add a graph (see `graph.type` and `graph.data.*`).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.data.cols` |  | User Defined Host Monitor Counter graph: comma separated columns to draw (as many as in `graph.data.methods`).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.data.labels` |  | User Defined Host Monitor Counter graph: comma separated names of the lines (as many as in `graph.data.cols`; default: the column names).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.data.methods` |  | User Defined Host Monitor Counter graph: how each column in `graph.data.cols` is calculated, comma separated, one per column.<br>`byCol`: absMax, absMin, absAvg, absAvgGtZero, absSum and the same with diff / rate (for example `rateSum` = the rate of all rows added together).<br>`byRow`: absVal, diffVal or rateVal.<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.label` |  | User Defined Host Monitor Counter graph: the title of the graph (default: the counter name + ` Graph`).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.menuLabel`<br>**ADVANCED** |  | User Defined Host Monitor Counter graph: the text in the GUI's graph menu (default: the label).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.name`<br>**ADVANCED** |  | User Defined Host Monitor Counter graph: its internal name (default: the counter name + `Graph`).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.props`<br>**ADVANCED** |  | User Defined Host Monitor Counter graph: a JSON text with graph settings (axis scaling, labels).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.graph.type` |  | User Defined Host Monitor Counter graph: `byCol` = one line per column in `graph.data.cols` (the rows summed, averaged, ...); `byRow` = one line per row (only the first column in `graph.data.cols` is used).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.osCommand` |  | User Defined Host Monitor Counter: the OS command to run (mandatory), for example `iostat -xdzk 1`; each output line is split into fields (see `setParseRegexp`). Read when the collector starts: restart it after a change.<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.osCommand.isStreaming` |  | User Defined Host Monitor Counter: true = the command keeps running and writes a new block every interval (like `iostat 1`); false = it is run again at every sample (like `ls`).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.setParseRegexp`<br>**ADVANCED** |  | User Defined Host Monitor Counter: the regular expression that splits an output line into fields (default: white space).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.setPercentColumns`<br>**ADVANCED** |  | User Defined Host Monitor Counter: comma separated columns that are percentages.<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.setPkColumns` |  | User Defined Host Monitor Counter: comma separated columns that make a row unique (default: no primary key).<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.setSubSampleColumn`<br>**ADVANCED** |  | User Defined Host Monitor Counter: a column that gets the number of output lines the average / sum is based on.<br>*since 2011-08-25* |
| `hostmon.udc.<UDC_NAME>.skipRows.<COL_NAME>`<br>**ADVANCED** |  | User Defined Host Monitor Counter: skip the output lines where column `<COL_NAME>` matches this regular expression (for example `Device:` = the repeated header line of `iostat`).<br>*since 2011-08-25* |

### InMemoryCounterHandler

| Property | Default | Description |
|---|---|---|
| `InMemoryCounterHandler.history` | `600` seconds | How long the samples are kept in memory, for the GUI to move back in time (the timeline slider). Set from the GUI and saved in the user temp file.<br>*since 2011-08-25* |
| `InMemoryCounterHandler.warnQueueSizeThresh`<br>**ADVANCED** | `2` | Write a warning in the log when more samples than this wait to be added to the in-memory history.<br>*restart required, since 2011-08-25* |

### no

| Property | Default | Description |
|---|---|---|
| `no.gui.do.java.gc.after.refresh`<br>**ADVANCED** | `true` | No-GUI collector: run a Java garbage collection (System.gc) after each sample. The GUI setting MainFrame doJavaGcAfterRefresh also turns it on.<br>*since 2022-02-07* |
| `no.gui.hostmon.connect.alarm.thresholdInSec` | `300` seconds | No-GUI collector: raise the alarm AlarmEventHostMonitorConnectionDown when the host monitoring (SSH) connection has been down for more than this many seconds. A negative value disables the alarm.<br>*since 2026-09-30* |
| `no.gui.hostmon.windows.onConnect.executeCommand`<br>**ADVANCED** | `taskkill /f /fi "USERNAME eq %USERNAME%" /im typeperf.exe` | No-GUI collector, host monitoring of a Windows server over SSH: an OS command run on that server at each SSH connect, to kill old `typeperf` processes the SSH server left behind. Empty = run nothing.<br>*since 2025-02-08* |

### offline

| Property | Default | Description |
|---|---|---|
| `offline.sampleTime` |  | Seconds between each sample (the sample interval). Same as the command line switch `-i, --interval`.<br>*unit: seconds, since 2011-08-25* |
| `offline.startRecordingAtTime` |  | Deferred start of a no-GUI recording: wait until this time of day (`HH` or `HH:MM`, 24 hour clock) before the collector starts. Set by the command line switch `-e\|--enable`.<br>*restart required, since 2012-04-19* |

### Other ({CLASSNAME})

| Property | Default | Description |
|---|---|---|
| `{CLASSNAME}.config.keys`<br>**ADVANCED** |  | HTTP JSON writer: a comma separated list of extra destination names (`{KEY}`), each with its own `{CLASSNAME}.{KEY}.*` settings. The first destination (DbxCentral) uses the keys without `{KEY}`.<br>*restart required, since 2023-05-17* |
| `{CLASSNAME}.{KEY}.error.in-memory.queue.size`<br>**ADVANCED** | `10` | HTTP JSON writer: how many failed messages are kept in memory for a resend (the oldest is removed). Only used when `error.saveToDisk` is `false`.<br>*restart required, since 2018-11-01* |
| `{CLASSNAME}.{KEY}.error.saveToDisk`<br>**ADVANCED** | `true` | HTTP JSON writer: when a send fails, save the JSON message to a file and send it later. `false` = keep it in an in-memory queue.<br>*restart required, since 2018-11-01* |
| `{CLASSNAME}.{KEY}.error.saveToDisk.discard.after.days`<br>**ADVANCED** | `1` days | HTTP JSON writer: saved failed messages older than this are removed without being sent.<br>*restart required, since 2018-11-01* |
| `{CLASSNAME}.{KEY}.error.saveToDisk.path`<br>**ADVANCED** |  | HTTP JSON writer: directory where failed JSON messages are saved. Default: `<java.io.tmpdir>/DbxTune/<writer class name>`.<br>*restart required, since 2018-11-01* |
| `{CLASSNAME}.{KEY}.error.saveToDisk.success.sleep.time.ms`<br>**ADVANCED** | `2000` ms | HTTP JSON writer: when saved messages are resent and the receiver has a queue, sleep this long (times the number of times the queue was too long) between files, so the receiver is not overloaded.<br>*restart required, since 2018-11-01* |
| `{CLASSNAME}.{KEY}.error.sendAlarm`<br>**ADVANCED** | `true` | Send an alarm (AlarmEventHttpDestinationDown) when nothing could be sent to this destination for `error.sendAlarm.thresholdInSec` seconds. `false` = no alarm.<br>*since 2019-02-08* |
| `{CLASSNAME}.{KEY}.error.sendAlarm.thresholdInSec`<br>**ADVANCED** | `10800` seconds | HTTP JSON writer: raise an alarm (AlarmEventHttpDestinationDown) when the destination can not be reached and the last successful send is older than this.<br>*restart required, since 2019-02-08* |
| `{CLASSNAME}.{KEY}.header.1`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 1 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.2`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 2 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.3`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 3 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.4`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 4 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.5`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 5 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.6`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 6 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.7`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 7 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.8`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 8 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.header.9`<br>**ADVANCED** |  | HTTP JSON writer: extra HTTP header 9 added to each request, as `Name: value` (for example `Authorization: ...`). Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.send.alarm.extendedDescAsHtml`<br>**ADVANCED** | `true` | HTTP JSON writer: send the extended description of the alarms as HTML. `false` = plain text.<br>*restart required, since 2020-03-08* |
| `{CLASSNAME}.{KEY}.send.counters`<br>**ADVANCED** | `CmActiveStatements=adrc` | HTTP JSON writer: which Counter Models to send counter data for: `CmName1, CmName2=adr, ...` where a=absolute, d=diff, r=rate, j=JDBC meta data, c=CM meta data. `all` or `*` = all, `none` or empty = none.<br>*restart required, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.send.graphs`<br>**ADVANCED** | `all` | HTTP JSON writer: which Counter Models to send graph data for: `CmName1, CmName2`. `all` or `*` = all, `none` or empty = none.<br>*restart required, since 2018-07-05* |
| `{CLASSNAME}.{KEY}.url` |  | HTTP JSON writer: URL the JSON messages are sent to with HTTP POST. For DbxCentral: `http://host:port/api/pcs/receiver`.<br>*restart required, since 2026-11-29* |

### PersistWriterToDbxCentral

| Property | Default | Description |
|---|---|---|
| `PersistWriterToDbxCentral.error.in-memory.queue.size` | `10` | If we use type='http'. If send errors, in memory queue size for resend (Only valid if 'errorSaveToDisk' is false)<br>*since 2018-11-01* |
| `PersistWriterToDbxCentral.error.saveToDisk` | `true` | If we use type='http'. If send errors, save the JSON message to DISK and retry later.)<br>*since 2018-11-01* |
| `PersistWriterToDbxCentral.error.saveToDisk.discard.after.days` | `1` | If we use type='http'. How many days should we save the files.<br>*since 2018-11-01* |
| `PersistWriterToDbxCentral.error.saveToDisk.path` |  | If we use type='http'. Path where to save JSON messages on send errors<br>*since 2018-11-01* |
| `PersistWriterToDbxCentral.error.saveToDisk.success.sleep.time.ms` | `2000` | If we use type='http'. After a recovered file has been sent, sleep for a while so we do not overflow the central server with messages.<br>*since 2018-11-01* |
| `PersistWriterToDbxCentral.error.sendAlarm` | `true` | If we use type='http'. If send errors, Send Alarm.)<br>*since 2019-02-08* |
| `PersistWriterToDbxCentral.error.sendAlarm.thresholdInSec` | `10800` | If we use type='http'. If send errors, Send Alarm, but only after X Seconds.)<br>*since 2019-02-08* |
| `PersistWriterToDbxCentral.header.1` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.2` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.3` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.4` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.5` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.6` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.7` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.8` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.header.9` |  | If we use type='http'. Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToDbxCentral.send.alarm.extendedDescAsHtml` | `true` | If we have alarms in the Counter Collector, Send the 'Alarm Extended Descriptions' in HTML.)<br>*since 2020-03-08* |
| `PersistWriterToDbxCentral.send.counters` | `CmActiveStatements=adrc` | Send Performance Counters data. CmName of counters to send. '*' or 'all' means all CM's. '' or 'none' means do not send any. Example: 'CmName1, CmName2=adr, CmName3=r' Note: 'adrjc' can be specified where a=AbsoluteCounters, d=DiffCounters, r=RateCounters, j=JdbcMetaData, c=CounterModelMetaData. Default is 'adrc'.<br>*since 2018-07-05* |
| `PersistWriterToDbxCentral.send.graphs` | `all` | Send Graph/Chart data. CmName of counters to send. '*' or 'all' means all CM's. '' or 'none' means do not send any. Example: 'CmName1, CmName2'<br>*since 2018-07-05* |
| `PersistWriterToDbxCentral.url` | `http://localhost:80/api/pcs/receiver` | If we use type='http'. URL to use when issuing the HTTP POST request<br>*since 2023-05-17* |
| `PersistWriterToDbxCentral.write.type.file.dir` | `${tmpDir}/DbxTune/DbxCentral/file_receiver` | If we use type='file'. This is the directory where the files are stored.<br>*since 2023-05-17* |
| `PersistWriterToDbxCentral.writer.type` | `http` | How should we write the messages to DbxCentral. 'file' or 'http'. file = 'Write to local file, which would be picked up by DbxCentral', http= 'Send via a HTTP/REST call to DbxCentral'<br>*since 2023-05-17* |

### PersistWriterToHttpJson

| Property | Default | Description |
|---|---|---|
| `PersistWriterToHttpJson.error.in-memory.queue.size` | `10` | If send errors, in memory queue size for resend (Only valid if 'errorSaveToDisk' is false)<br>*since 2018-11-01* |
| `PersistWriterToHttpJson.error.saveToDisk` | `true` | If send errors, save the JSON message to DISK and retry later.)<br>*since 2018-11-01* |
| `PersistWriterToHttpJson.error.saveToDisk.discard.after.days` | `1` | How many days should we save the files.<br>*since 2018-11-01* |
| `PersistWriterToHttpJson.error.saveToDisk.path` |  | Path where to save JSON messages on send errors<br>*since 2018-11-01* |
| `PersistWriterToHttpJson.error.saveToDisk.success.sleep.time.ms` | `2000` | After a recovered file has been sent, sleep for a while so we do not overflow the central server with messages.<br>*since 2018-11-01* |
| `PersistWriterToHttpJson.error.sendAlarm` | `true` | If send errors, Send Alarm.)<br>*since 2019-02-08* |
| `PersistWriterToHttpJson.error.sendAlarm.thresholdInSec` | `10800` | If send errors, Send Alarm, but only after X Seconds.)<br>*since 2019-02-08* |
| `PersistWriterToHttpJson.header.1` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.2` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.3` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.4` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.5` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.6` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.7` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.8` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.header.9` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToHttpJson.send.alarm.extendedDescAsHtml` | `true` | If we have alarms in the Counter Collector, Send the 'Alarm Extended Descriptions' in HTML.)<br>*since 2020-03-08* |
| `PersistWriterToHttpJson.send.counters` | `CmActiveStatements=adrc` | Send Performance Counters data. CmName of counters to send. '*' or 'all' means all CM's. '' or 'none' means do not send any. Example: 'CmName1, CmName2=adr, CmName3=r' Note: 'adrjc' can be specified where a=AbsoluteCounters, d=DiffCounters, r=RateCounters, j=JdbcMetaData, c=CounterModelMetaData. Default is 'adrc'.<br>*since 2022-05-28* |
| `PersistWriterToHttpJson.send.graphs` | `all` | Send Graph/Chart data. CmName of counters to send. '*' or 'all' means all CM's. '' or 'none' means do not send any. Example: 'CmName1, CmName2'<br>*since 2022-05-28* |
| `PersistWriterToHttpJson.url` | `http://localhost:80/api/pcs/receiver` | URL to use when issuing the HTTP POST request<br>*since 2018-07-05* |

### PersistWriterToInfluxDb

| Property | Default | Description |
|---|---|---|
| `PersistWriterToInfluxDb.addGraphMetaDataAsTags` | `false` | Add Graph/Chart MetaData (like GraphLabel, etc) as InfluxDB Tags<br>*since 2026-11-29* |
| `PersistWriterToInfluxDb.config.keys`<br>**ADVANCED** |  | InfluxDB writer: a comma separated list of extra destination names (`{KEY}`), each with its own `PersistWriterToInfluxDb.{KEY}.*` settings. The first destination uses the keys without `{KEY}`.<br>*restart required, since 2020-02-09* |
| `PersistWriterToInfluxDb.error.in-memory.queue.size` | `10` | If send errors, in memory queue size for resend (Only valid if 'errorSaveToDisk' is false)<br>*since 2018-11-01* |
| `PersistWriterToInfluxDb.error.saveToDisk` | `true` | If send errors, save the Msg message to DISK and retry later.)<br>*since 2018-11-01* |
| `PersistWriterToInfluxDb.error.saveToDisk.discard.after.days` | `1` | How many days should we save the files.<br>*since 2018-11-01* |
| `PersistWriterToInfluxDb.error.saveToDisk.path` |  | Path where to save Msg messages on send errors<br>*since 2018-11-01* |
| `PersistWriterToInfluxDb.error.saveToDisk.success.sleep.time.ms` | `2000` | After a recovered file has been sent, sleep for a while so we do not overflow the central server with messages.<br>*since 2018-11-01* |
| `PersistWriterToInfluxDb.error.sendAlarm` | `true` | If send errors, Send Alarm.)<br>*since 2019-02-08* |
| `PersistWriterToInfluxDb.error.sendAlarm.thresholdInSec` | `3600` | If send errors, Send Alarm, but only after X Seconds.)<br>*since 2019-02-08* |
| `PersistWriterToInfluxDb.header.1` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.2` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.3` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.4` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.5` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.6` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.7` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.8` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.header.9` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.password` |  | Password when connecting<br>*secret, since 2026-11-29* |
| `PersistWriterToInfluxDb.url` | `http://localhost:8086` | URL to use when issuing the HTTP POST request<br>*since 2020-02-09* |
| `PersistWriterToInfluxDb.username` |  | Username when connecting<br>*since 2026-11-29* |
| `PersistWriterToInfluxDb.{KEY}.addGraphMetaDataAsTags`<br>**ADVANCED** | `false` | InfluxDB writer: add the graph meta data (label, category, percentGraph, visibleAtStart, props) as tags on each measurement.<br>*restart required, since 2026-11-29* |
| `PersistWriterToInfluxDb.{KEY}.error.in-memory.queue.size`<br>**ADVANCED** | `10` | InfluxDB writer: how many failed messages are kept in memory for a resend (the oldest is removed). Only used when `error.saveToDisk` is `false`.<br>*restart required, since 2018-11-01* |
| `PersistWriterToInfluxDb.{KEY}.error.saveToDisk`<br>**ADVANCED** | `true` | InfluxDB writer: when a send fails, save the message to a file and send it later. `false` = keep it in an in-memory queue.<br>*restart required, since 2018-11-01* |
| `PersistWriterToInfluxDb.{KEY}.error.saveToDisk.discard.after.days`<br>**ADVANCED** | `1` days | InfluxDB writer: saved failed messages older than this are removed without being sent.<br>*restart required, since 2018-11-01* |
| `PersistWriterToInfluxDb.{KEY}.error.saveToDisk.path`<br>**ADVANCED** |  | InfluxDB writer: directory where failed messages are saved. Default: `<java.io.tmpdir>/DbxTune/PersistWriterToInfluxDb`.<br>*restart required, since 2018-11-01* |
| `PersistWriterToInfluxDb.{KEY}.error.saveToDisk.success.sleep.time.ms`<br>**ADVANCED** | `2000` ms | InfluxDB writer: when saved messages are resent and the receiver has a queue, sleep this long between files, so the receiver is not overloaded.<br>*restart required, since 2018-11-01* |
| `PersistWriterToInfluxDb.{KEY}.error.sendAlarm`<br>**ADVANCED** | `true` | Send an alarm (AlarmEventHttpDestinationDown) when nothing could be sent to this destination for `error.sendAlarm.thresholdInSec` seconds. `false` = no alarm.<br>*since 2019-02-08* |
| `PersistWriterToInfluxDb.{KEY}.error.sendAlarm.thresholdInSec`<br>**ADVANCED** | `3600` seconds | InfluxDB writer: raise an alarm (AlarmEventHttpDestinationDown) when the destination can not be reached and the last successful send is older than this.<br>*restart required, since 2019-02-08* |
| `PersistWriterToInfluxDb.{KEY}.header.1`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 1 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.2`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 2 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.3`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 3 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.4`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 4 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.5`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 5 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.6`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 6 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.7`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 7 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.8`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 8 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.header.9`<br>**ADVANCED** |  | InfluxDB writer: extra HTTP header 9 added to each request, as `Name: value`. Empty = not added.<br>*restart required, secret, since 2018-07-05* |
| `PersistWriterToInfluxDb.{KEY}.password` |  | InfluxDB writer: password for HTTP Basic Authentication.<br>*restart required, secret, since 2026-11-29* |
| `PersistWriterToInfluxDb.{KEY}.url` | `http://localhost:8086` | InfluxDB writer: base URL of the InfluxDB server, for example `http://host:8086`. The data is written to `/write` into a database named after the monitored server.<br>*restart required, since 2026-11-29* |
| `PersistWriterToInfluxDb.{KEY}.username` |  | InfluxDB writer: user name for HTTP Basic Authentication. Empty = no authentication.<br>*restart required, since 2026-11-29* |

### RefreshStatusNoGui

| Property | Default | Description |
|---|---|---|
| `RefreshStatusNoGui.push.enabled`<br>**ADVANCED** | `true` | No-GUI: push what the collector is refreshing to DbxCentral when a sample takes long, so the graph page can show it.<br>*restart required, since 2026-10-09* |
| `RefreshStatusNoGui.push.thresholdSec`<br>**ADVANCED** | `5` seconds | Push the refresh status to DbxCentral only when the current sample has been running longer than this.<br>*since 2026-10-09* |

### SqlAgentJobInfoCache

| Property | Default | Description |
|---|---|---|
| `SqlAgentJobInfoCache.refresh.interval.minutes`<br>**ADVANCED** | `240` minutes | How often the cache of SQL Agent jobs and job steps (names) is refreshed.<br>*since 2023-11-02* |

### SshConnection

| Property | Default | Description |
|---|---|---|
| `SshConnection.channel.connect.timeout.seconds`<br>**ADVANCED** | `30` seconds | How long to wait for the SSH server to confirm a new channel (each command opens one). 0 = wait forever.<br>*since 2026-10-05* |
| `SshConnection.connection.timeout.seconds`<br>**ADVANCED** | `10` seconds | Timeout when connecting to the SSH server. 0 = no timeout set.<br>*since 2026-11-29* |
| `SshConnection.enable.old.ssh-rsa.algorithm`<br>**ADVANCED** | `true` | Also offer the old `ssh-rsa` and `ssh-dss` algorithms (host key and public key) when connecting, so older SSH servers can be reached.<br>*since 2023-02-19* |
| `SshConnection.logging.enable`<br>**ADVANCED** | `false` | Log everything the SSH library (JSch) writes, at all levels. For troubleshooting SSH connections.<br>*since 2022-11-26* |
| `SshConnection.trust.DbxUserInfo.object`<br>**ADVANCED** | `false` | Without a GUI (or without a `known_hosts` file): true = let the internal user info object answer the SSH host key questions, false = connect with `StrictHostKeyChecking=no`.<br>*since 2023-10-06* |

### udc

| Property | Default | Description |
|---|---|---|
| `udc.<UDC_NAME>.description` |  | User Defined Counter: what it shows (the tab's tooltip).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.diff` |  | User Defined Counter: comma separated columns that are counters (they only grow): for these the difference and the rate per second are calculated.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.displayName` |  | User Defined Counter: the name shown on the tab and in DbxCentral (default: the name).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph` |  | User Defined Counter: true = add a graph (see `graph.type` and `graph.data.*`).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph.data.cols` |  | User Defined Counter graph: comma separated columns to draw (as many as in `graph.data.methods`).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph.data.labels` |  | User Defined Counter graph: comma separated names of the lines (as many as in `graph.data.cols`; default: the column names).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph.data.methods` |  | User Defined Counter graph: how each column in `graph.data.cols` is calculated, comma separated, one per column.<br>`byCol`: absMax, absMin, absAvg, absAvgGtZero, absSum and the same with diff / rate (for example `rateSum` = the rate of all rows added together).<br>`byRow`: absVal, diffVal or rateVal.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph.label` |  | User Defined Counter graph: the title of the graph (default: the counter name + ` Graph`).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph.menuLabel`<br>**ADVANCED** |  | User Defined Counter graph: the text in the GUI's graph menu (default: the label).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph.name`<br>**ADVANCED** |  | User Defined Counter graph: its internal name (default: the counter name + `Graph`).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.graph.props`<br>**ADVANCED** |  | User Defined Counter graph: a JSON text with graph settings (axis scaling, labels).<br>*since 2019-06-19* |
| `udc.<UDC_NAME>.graph.type` |  | User Defined Counter graph: `byCol` = one line per column in `graph.data.cols` (the rows summed, averaged, ...); `byRow` = one line per row (only the first column in `graph.data.cols` is used).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.name` |  | User Defined Counter: its name, the same as `<UDC_NAME>` in the key (mandatory). At most 20 letters and digits, and it can not start with `Cm` (the built-in Counter Models): start it with `Udc`. The User Defined Counters are read when the collector starts: restart it after a change.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.needCeVersion`<br>**ADVANCED** |  | User Defined Counter: the lowest ASE Cluster Edition version (as one number) the counter needs.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.needConfig`<br>**ADVANCED** |  | User Defined Counter: comma separated DBMS configurations that must be on, otherwise the counter is not sampled.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.needRole`<br>**ADVANCED** |  | User Defined Counter: comma separated roles the login must have, otherwise the counter is not sampled.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.needVersion`<br>**ADVANCED** |  | User Defined Counter: the lowest DBMS version (as one number) the counter needs, otherwise it is not sampled.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.negativeDiffCountersToZero` |  | User Defined Counter: a counter that is lower than in the previous sample (it was reset in the DBMS) gives a negative difference: true = show it as zero instead.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.pct`<br>**ADVANCED** |  | User Defined Counter: comma separated columns that are percentages (they must also be in `diff`).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.pk` |  | User Defined Counter: the primary key, comma separated column names that make a row unique (mandatory). Used to find the same row in the previous sample for the difference / rate. (The old `pkPos` is no longer supported.)<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.sql` |  | User Defined Counter: the SQL that is run at every sample (mandatory), one row per primary key (`pk`).<br>A SQL on several lines: start the value with `\` and each line with `\` (that keeps the indent), end each line but the last with `\n\`, for example:<br>`udc.UdcX.sql = \`<br>`\    select a, b \n\`<br>`\    from t`<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.sql.<VERSION>`<br>**ADVANCED** |  | User Defined Counter: a SQL for DBMS version `<VERSION>` and later (instead of `sql`); the highest version that the server has is used. `<VERSION>` is the version as one number.<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.sqlClose`<br>**ADVANCED** |  | User Defined Counter: a SQL that is run when the counter is closed (to clean up what `sqlInit` made).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.sqlInit`<br>**ADVANCED** |  | User Defined Counter: a SQL that is run once, before the first sample (for example to create a helper object).<br>*since 2011-08-25* |
| `udc.<UDC_NAME>.toolTipMonTables`<br>**ADVANCED** |  | User Defined Counter: comma separated monitor tables whose column descriptions are used as tooltips for the columns.<br>*since 2011-08-25* |


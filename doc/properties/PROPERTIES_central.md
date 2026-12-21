# DbxCentral - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md) · [Properties common to all tools](PROPERTIES_all.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### AlarmFormatter

| Property | Default | Description |
|---|---|---|
| `AlarmFormatter.hosts.allowed`<br>**ADVANCED** |  | Who may call `/api/alarm/formatter`: a comma separated list of regular expressions matched against the caller's IP address. Empty = everybody.<br>*since 2023-05-17* |
| `AlarmFormatter.template`<br>**ADVANCED** |  | Template for the message that `/api/alarm/formatter` makes from a JSON alarm. Empty = the mail body template `AlarmWriterToMail.msg.body.template`.<br>*since 2023-05-17* |

### authorized

| Property | Default | Description |
|---|---|---|
| `authorized.roles` |  | In a user defined action file (`*.ud.action.props`): comma separated list of roles allowed to run the action (`admin` can always run it). One of `authorized.roles` or `authorized.users` is mandatory.<br>*since 2026-03-14* |
| `authorized.users` |  | In a user defined action file (`*.ud.action.props`): comma separated list of user names; when set, a user with one of the `authorized.roles` must also be in this list to run the action.<br>*since 2026-03-14* |

### CentralDailyReportSender

| Property | Default | Description |
|---|---|---|
| `CentralDailyReportSender.cron` | `58 23 * * *` | When the Daily Summary Reports are sent: a cron expression (minute hour day-of-month month day-of-week). Default 23:58 every day.<br>*restart required, since 2019-02-08* |
| `CentralDailyReportSender.log.file.pattern`<br>**ADVANCED** | `%d - %-5p - %-30c{1} - %m%n` | Log4j pattern for this job's own log file.<br>*restart required, since 2019-02-08* |
| `CentralDailyReportSender.start` | `true` | Start the job that sends the Daily Summary Reports (at the time in `CentralDailyReportSender.cron`).<br>*restart required, since 2019-02-08* |

### CentralH2Defrag

| Property | Default | Description |
|---|---|---|
| `CentralH2Defrag.cron` | `0 4 * * *` | When DbxCentral's H2 database is compacted: a cron expression. DbxCentral does not take new samples while it runs (it can take an hour or more). Default 04:00 every day.<br>*restart required, since 2018-07-05* |
| `CentralH2Defrag.log.file.pattern`<br>**ADVANCED** | `%d - %-5p - %-30c{1} - %m%n` | Log4j pattern for this job's own log file.<br>*restart required, since 2018-07-05* |
| `CentralH2Defrag.start` | `true` | Start the job that compacts (defragments) DbxCentral's H2 database, to give unused disk space back.<br>*restart required, since 2018-07-05* |
| `CentralH2Defrag.threshold.mb`<br>**ADVANCED** | `4096` MB | The compaction job only compacts the database when its file has grown by at least this much since the size was last saved.<br>*since 2018-11-01* |

### CentralPcsDirectoryReceiver

| Property | Default | Description |
|---|---|---|
| `CentralPcsDirectoryReceiver.checkDir.intervalMinutes`<br>**ADVANCED** | `5` | If the directory receiver did not start (the directory `CentralPcsDirectoryReceiver.storage.dir` did not exist when DbxCentral started, for example since /tmp was emptied at a reboot), check this often (in minutes) if the directory has been created, and then start the receiver. 0 = do not check.<br>*restart required, since 2026-12-20* |
| `CentralPcsDirectoryReceiver.forceStart`<br>**ADVANCED** | `false` | Start the directory receiver (`CentralPcsDirectoryReceiver.storage.dir`) even if the directory does not exist. false = it only starts when the directory exists.<br>*restart required, since 2023-05-17* |
| `CentralPcsDirectoryReceiver.storage.dir`<br>**ADVANCED** | `${tmpDir}/DbxTune/DbxCentral/file_receiver` | Directory where collectors on the same machine can drop their samples as `*.json` files instead of sending them over HTTP; DbxCentral reads and stores them. `${tmpDir}` = the Java temp directory.<br>*restart required, since 2023-05-17* |

### CentralPcsDropEmptyColumns

| Property | Default | Description |
|---|---|---|
| `CentralPcsDropEmptyColumns.cron`<br>**ADVANCED** | `00 01 1 Feb,May,Aug,Nov *` | When the empty columns are dropped: a cron expression. Default 01:00 on the first day of Feb, May, Aug and Nov.<br>*restart required, since 2025-10-05* |
| `CentralPcsDropEmptyColumns.dryRun`<br>**ADVANCED** | `false` | Only log the `ALTER TABLE ... DROP COLUMN` statements, drop nothing (for testing).<br>*restart required, since 2025-10-05* |
| `CentralPcsDropEmptyColumns.log.file.pattern`<br>**ADVANCED** | `%d - %-5p - %m%n` | Log4j pattern for this job's own log file.<br>*restart required, since 2025-10-05* |
| `CentralPcsDropEmptyColumns.start`<br>**ADVANCED** | `true` | Start the job that drops columns holding only NULL values from all tables in DbxCentral's database (at the time in `CentralPcsDropEmptyColumns.cron`).<br>*restart required, since 2025-10-05* |

### CentralPcsJdbcCleaner

| Property | Default | Description |
|---|---|---|
| `CentralPcsJdbcCleaner.cron` | `30 23 * * 0` | When old data is removed from DbxCentral's database: a cron expression. Default 23:30 every Sunday.<br>*restart required, since 2018-07-05* |
| `CentralPcsJdbcCleaner.dryRun`<br>**ADVANCED** | `false` | Only log what would be removed, remove nothing (for testing).<br>*since 2018-07-05* |
| `CentralPcsJdbcCleaner.history.cm.keep.days`<br>**ADVANCED** | `30` days | How many days the Counter Model details (the rows behind the graphs) are kept.<br>*since 2023-06-28* |
| `CentralPcsJdbcCleaner.keep.days` | `427` days | How many days of graph data DbxCentral keeps. Default 427 days (14 months, so last year's 'end of year' is still there).<br>*since 2018-07-05* |
| `CentralPcsJdbcCleaner.localMetrics.cm.keep.days`<br>**ADVANCED** | `30` days | How many days the Counter Model details of DbxCentral's own machine (local metrics) are kept.<br>*since 2023-05-17* |
| `CentralPcsJdbcCleaner.log.file.pattern`<br>**ADVANCED** | `%d - %-5p - %m%n` | Log4j pattern for this job's own log file.<br>*since 2018-07-05* |
| `CentralPcsJdbcCleaner.sessionsSampleDetails.cm.keep.days`<br>**ADVANCED** | `30` days | How many days the per sample details (what each collector sent) are kept.<br>*since 2024-05-29* |
| `CentralPcsJdbcCleaner.start` | `true` | Start the job that removes old data from DbxCentral's database (older than `CentralPcsJdbcCleaner.keep.days`).<br>*restart required, since 2018-07-05* |

### CentralPcsReceiver

| Property | Default | Description |
|---|---|---|
| `CentralPcsReceiver.hosts.allowed`<br>**ADVANCED** |  | Which collectors may send samples to DbxCentral (`/api/pcs/receiver`, `/api/pcs/refresh-status`): a comma separated list of regular expressions matched against the caller's IP address. Empty = everybody.<br>*since 2019-01-06* |

### CentralPcsWriterHandler

| Property | Default | Description |
|---|---|---|
| `CentralPcsWriterHandler.localMetrics.doCapture`<br>**ADVANCED** | `true` | Store the metrics DbxCentral collects about its own machine (the local metrics collector) in DbxCentral's database.<br>*restart required, since 2023-05-17* |
| `CentralPcsWriterHandler.warnQueueSizeThresh`<br>**ADVANCED** | `2` | Write a warning in the log when more received samples than this wait to be saved (the database is too slow).<br>*since 2018-07-05* |
| `CentralPcsWriterHandler.WriterClass` |  | Where DbxCentral saves the samples it receives: writer classes, comma separated. Normally `com.dbxtune.central.pcs.CentralPersistWriterJdbc`.<br>*restart required, since 2018-07-05* |

### CentralPersistReader

| Property | Default | Description |
|---|---|---|
| `CentralPersistReader.getGraphData.removeSeriesWhenAllRowsAreNull`<br>**ADVANCED** | `true` | Graphs: leave out a series (line) whose values are all NULL in the period.<br>*since 2022-11-26* |
| `CentralPersistReader.server.list.sort`<br>**ADVANCED** | `true` | List the servers in the order of the `SERVER_LIST` file (servers not in the file come last). false = the order they are found in DbxCentral's database.<br>*since 2019-02-08* |

### CentralPersistWriterJdbc

| Property | Default | Description |
|---|---|---|
| `CentralPersistWriterJdbc.alarm.events.store` | `RAISE, CANCEL` | Which alarm events from the collectors are saved in DbxCentral's database: a comma separated list of RAISE, RE-RAISE, CANCEL.<br>*since 2018-07-05* |
| `CentralPersistWriterJdbc.driver` | `org.h2.Driver` | DbxCentral's database: JDBC driver class (normally `org.h2.Driver`).<br>*restart required, since 2018-07-05* |
| `CentralPersistWriterJdbc.h2.cleanup.threshold.mb`<br>**ADVANCED** | `250` MB | When the free disk space in the data directory is below this, the oldest recording files are removed at once (the DataDirectoryCleaner job), without waiting for its schedule.<br>*since 2018-11-01* |
| `CentralPersistWriterJdbc.password` |  | DbxCentral's database: password.<br>*restart required, secret, since 2018-07-05* |
| `CentralPersistWriterJdbc.save.history.for.CmActiveStatements`<br>**ADVANCED** | `true` | Keep every received sample of `CmActiveStatements` in a history table, not only the last one, so active statements can be looked at back in time.<br>*since 2023-06-28* |
| `CentralPersistWriterJdbc.save.SESSION_SAMPLE_DETAILS`<br>**ADVANCED** | `true` | Save details about each received sample (Counter Model, number of rows and graphs) in DbxCentral's database.<br>*since 2018-11-01* |
| `CentralPersistWriterJdbc.url` | `jdbc:h2:file:${DBXTUNE_SAVE_DIR}/DBXTUNE_CENTRAL_DB` | DbxCentral's database: JDBC URL. `${DBXTUNE_SAVE_DIR}` can be used.<br>*restart required, since 2018-07-05* |
| `CentralPersistWriterJdbc.username` | `sa` | DbxCentral's database: user name.<br>*restart required, since 2018-07-05* |

### collector

| Property | Default | Description |
|---|---|---|
| `collector.stop.timeout`<br>**ADVANCED** | `65000` ms | Restart/stop of a collector from the server admin page: how long to wait for the collector to stop.<br>*since 2021-03-02* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.priority.file.writer.cron`<br>**ADVANCED** | `59 23 * * *` | When the Daily Summary Report priority file is written: a cron expression. Default 23:59 every day.<br>*restart required, since 2023-10-06* |
| `DailySummaryReport.priority.file.writer.start`<br>**ADVANCED** | `true` | Start the job that writes the Daily Summary Report priority file (the servers in `SERVER_LIST`), which makes the collectors create their reports one at a time in that order.<br>*restart required, since 2023-10-06* |

### DailySummaryReportServlet

| Property | Default | Description |
|---|---|---|
| `DailySummaryReportServlet.tmp.report.keep.hours`<br>**ADVANCED** | `24` hours | How long a Daily Summary Report created on demand from the web page is kept before it is removed.<br>*since 2026-09-04* |

### DataDirectoryCleaner

| Property | Default | Description |
|---|---|---|
| `DataDirectoryCleaner.cron` | `54 23 * * *` | When the data directory is checked: a cron expression. Default 23:54 every day (just before the recordings roll over to a new day).<br>*restart required, since 2018-07-05* |
| `DataDirectoryCleaner.dryRun`<br>**ADVANCED** | `false` | Only log what would be removed, remove nothing (for testing).<br>*since 2018-07-05* |
| `DataDirectoryCleaner.log.file.pattern`<br>**ADVANCED** | `%d - %-5p - %m%n` | Log4j pattern for this job's own log file.<br>*since 2018-07-05* |
| `DataDirectoryCleaner.max.historical.space.usage.GB` | `-1` GB | Also remove the oldest recording files when all of them together use more than this. -1 = no limit.<br>*since 2019-01-26* |
| `DataDirectoryCleaner.max.historical.space.usage.pct` | `94.0` percent | Also remove the oldest recording files when the file system is fuller than this. -1 = no limit.<br>*since 2024-10-08* |
| `DataDirectoryCleaner.multiply.factor` | `1.2` | Free space to keep, as a factor of the largest day of recordings: the oldest recording files are removed until there is room for this many days. 1.2 = 1.2 days.<br>*since 2018-07-05* |
| `DataDirectoryCleaner.print.space.info`<br>**ADVANCED** | `true` | Write the space usage of the data directory (per server and per day) to the log.<br>*since 2018-07-05* |
| `DataDirectoryCleaner.start` | `true` | Start the job that removes old recording databases (H2 files) from the data directory when the disk is filling up.<br>*restart required, since 2018-07-05* |

### dbms

| Property | Default | Description |
|---|---|---|
| `dbms.dbname` |  | In a user defined chart file (`*.ud.content.props`): the database name, replaces `${dbname}` in `dbms.url`. `FROM_FILENAME` = taken from the file name (field 3).<br>*since 2020-11-03* |
| `dbms.password` |  | In a user defined chart file (`*.ud.content.props`): the password for `dbms.username`. Not set = read from the encrypted password file for the user and `dbms.servername`.<br>*secret, since 2020-11-03* |
| `dbms.servername` |  | In a user defined chart file (`*.ud.content.props`): the DBMS server name, replaces `${srvName}` / `${servername}` in `dbms.url` and is used for the password file and the Sybase interfaces file lookup. `FROM_FILENAME` = taken from the file name (field 2).<br>*since 2020-11-03* |
| `dbms.sql` |  | In a user defined chart file (`*.ud.content.props`): the SQL that fetches the chart's data (mandatory).<br>*since 2020-11-03* |
| `dbms.url` |  | In a user defined chart file (`*.ud.content.props`): the JDBC URL to connect to (mandatory). Can hold `${srvName}`, `${servername}`, `${dbname}`, `${ifile-hostname}` and `${ifile-port}`.<br>*since 2020-11-03* |
| `dbms.username` |  | In a user defined chart file (`*.ud.content.props`): the user name to log in to the DBMS with (mandatory).<br>*since 2020-11-03* |

### DbxCentral

| Property | Default | Description |
|---|---|---|
| `DbxCentral.baseUrl`<br>**ADVANCED** |  | The old name of `DbxCentral.public.base.url`, still read by the OAuth login redirect and the MCP address when `DbxCentral.public.base.url` is not set. DbxCentral logs a warning at start when it is set.<br>*deprecated, use `DbxCentral.public.base.url`, since 2026-04-09* |
| `DbxCentral.h2.hostname` |  | Host name or IP that H2 clients use to reach this machine, in the JDBC URLs on the Overview page (the H2 port, default 9092, must be reachable). Use it when the machine's own name can't be reached, for example a cloud VM's internal name. Empty = the host name the collector reports.<br>*since 2026-11-04* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.extraBody` |  | LLM Optimization Advice: JSON merged into the request body for this model (after the provider's `extraBody`), for example `{"output_config":{"effort":"high"}}`.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.extraHeaders` |  | LLM Optimization Advice: extra HTTP headers (a JSON object) for this model.<br>*secret, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.format` |  | LLM Optimization Advice: the API format of this model (see the provider's `format`).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.label` |  | LLM Optimization Advice: the model's text in the dropdown (default: its name).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.maxTokens` |  | LLM Optimization Advice: the most tokens an answer from this model may use (thinking included). Raise it for high/max effort.<br>*unit: tokens, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.model` |  | LLM Optimization Advice: the model id behind a short name of your own (so the same model can be offered several times with different settings).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.stream` |  | LLM Optimization Advice: stream the answers of this model (see the provider's `stream`).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.<MODEL>.timeout` |  | LLM Optimization Advice: the timeout for this model (see the provider's `timeout`).<br>*unit: seconds, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.apiKey` |  | LLM Optimization Advice: the provider's API key (Claude: console.anthropic.com, OpenAI: platform.openai.com, Gemini: aistudio.google.com; Bedrock and Foundry: an API key instead of cloud credentials).<br>*secret, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.authHeader` |  | LLM Optimization Advice, OpenAI type: the HTTP header for the API key. `Authorization` (default) sends `Bearer <key>`; any other header gets the key as it is (Azure OpenAI: `api-key`).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.authorityHost` |  | LLM Optimization Advice, Microsoft Foundry: the Entra ID login host, only for sovereign clouds. Not set: env AZURE_AUTHORITY_HOST, else the public cloud.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.claudeWorkspaceId` |  | LLM Optimization Advice, Google Cloud: use 'Claude Models on Google Cloud (Anthropic managed)' instead of Vertex AI for the claude models: your workspace id.<br>*since 2026-10-31* |
| `DbxCentral.llm.<PROVIDER>.clientId` |  | LLM Optimization Advice, Microsoft Foundry: the client id of the service principal, or of a user assigned managed identity. Not set: env AZURE_CLIENT_ID.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.clientSecret` |  | LLM Optimization Advice, Microsoft Foundry: the client secret of the service principal. Not set: env AZURE_CLIENT_SECRET.<br>*secret, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.credentialsFile` |  | LLM Optimization Advice, Google Vertex AI: a credentials file (service account key, gcloud login, Workload Identity Federation config). Not set: Google Application Default Credentials.<br>*since 2026-10-31* |
| `DbxCentral.llm.<PROVIDER>.displayName` |  | LLM Optimization Advice: the provider's name in the model dropdown.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.extraBody` |  | LLM Optimization Advice: JSON that is merged into every request body just before it is sent (objects are merged, other values replace, null removes). For new parameters of new models, for example 'effort'.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.extraHeaders` |  | LLM Optimization Advice: a JSON object with extra (or replacing) HTTP headers for every request. Never logged. `${ENV_VAR}` can be used for secrets.<br>*secret, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.format` |  | LLM Optimization Advice: Google Cloud and Bedrock only, for model ids that do not follow today's naming. vertex: `anthropic` or `gemini`; bedrock: `messages` or `converse`.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.maxTokens` |  | LLM Optimization Advice: the most tokens an answer may use (thinking included), for all models of the provider. Default 16000. The answer is cut where it is hit.<br>*unit: tokens, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.model` |  | LLM Optimization Advice: the models offered in the dropdown, comma separated (the first is the provider's default, unless `DbxCentral.llm.model.default` names another one). A name is the model id, unless `<name>.model` is set: then it is a short name of your own, with its own settings.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.profile` |  | LLM Optimization Advice, Amazon Bedrock: a named AWS profile (in ~/.aws) to log in with. Not set: the standard AWS credential chain.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.projectId` |  | LLM Optimization Advice, Google Vertex AI: the GCP project id (the models are billed to it).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.region` |  | LLM Optimization Advice: the cloud region. Amazon Bedrock: an AWS region, for example `us-east-1`. Google Vertex AI: `global` (recommended), `us`, `eu` or a region like `us-east5`.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.resource` |  | LLM Optimization Advice, Microsoft Foundry: the Foundry resource name (or set the full `url` instead).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.stream` |  | LLM Optimization Advice: stream the answer, so the user sees what the model is doing while waiting (default true). false for a gateway/proxy without streaming.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.tenantId` |  | LLM Optimization Advice, Microsoft Foundry: the tenant id of the service principal (without an apiKey). Not set: env AZURE_TENANT_ID.<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.timeout` |  | LLM Optimization Advice: a streamed answer is stopped after this long WITHOUT new content (default 300); an answer that is not streamed after this long in total (default 600). For all models of the provider.<br>*unit: seconds, since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.type` |  | LLM Optimization Advice: for an extra provider (`DbxCentral.llm.extraProviders`): which built-in type it is (claude, openai, gemini, vertex, bedrock, foundry, ollama).<br>*since 2026-07-12* |
| `DbxCentral.llm.<PROVIDER>.url` |  | LLM Optimization Advice: replaces the provider's endpoint, for a company gateway or proxy, or a private endpoint (AWS VPC endpoint, GCP Private Service Connect, Azure Private Link). Ollama: the server, for example `http://localhost:11434`.<br>*since 2026-07-12* |
| `DbxCentral.llm.allowAnonymous` | `false` | LLM Optimization Advice: allow users that are not logged in to ask (the AI provider may cost money per request).<br>*since 2026-07-09* |
| `DbxCentral.llm.enabled` | `false` | Enable 'LLM Optimization Advice': ask an AI model (Claude, OpenAI, Gemini, ...) about a SQL statement or plan from the DSR and the Active Statements pages. Off by default.<br>*since 2026-07-09* |
| `DbxCentral.llm.extraProviders` |  | LLM Optimization Advice: more providers (comma separated names of your own) for services that speak the same API as a built-in one (Mistral, DeepSeek, a company gateway, ...). Each one is configured like a built-in provider under its own name, plus `DbxCentral.llm.<name>.type`.<br>*since 2026-10-31* |
| `DbxCentral.llm.log.keep.days` | `90` days | LLM Optimization Advice: remove saved questions/answers older than this. 0 or less = never remove.<br>*since 2026-10-04* |
| `DbxCentral.llm.log.save` | `true` | LLM Optimization Advice: save each question and answer as an HTML file (the link under each answer, to share it).<br>*since 2026-10-04* |
| `DbxCentral.llm.model.default` |  | LLM Optimization Advice: the model used by default, a name or model id from a `DbxCentral.llm.<PROVIDER>.model` list. The first configured provider that has it becomes the default provider (`DbxCentral.llm.provider` still chooses when several have it). Empty = the first model of the default provider.<br>*since 2026-12-07* |
| `DbxCentral.llm.provider` |  | LLM Optimization Advice: the provider used by default (claude, openai, gemini, vertex, bedrock, foundry, ollama, or a name from `DbxCentral.llm.extraProviders`). Empty = the first one that is configured.<br>*since 2026-07-09* |
| `DbxCentral.llm.serverContext` | `true` | LLM Optimization Advice: send the server's configuration and hardware (from its collector) with the question, so the advice fits the server.<br>*since 2026-11-01* |
| `DbxCentral.login.entra.clientId` |  | Log in with Microsoft: the Application (client) ID of the app registration in Entra ID.<br>*since 2026-04-09* |
| `DbxCentral.login.entra.clientSecret` |  | Log in with Microsoft: the client secret value of the app registration.<br>*secret, since 2026-04-09* |
| `DbxCentral.login.entra.enabled` |  | Show 'Log in with Microsoft' (Entra ID / Azure AD) on the login page.<br>*since 2026-04-09* |
| `DbxCentral.login.entra.tenantId` |  | Log in with Microsoft: the Directory (tenant) ID, or `common` for any Microsoft account.<br>*since 2026-04-09* |
| `DbxCentral.login.google.clientId` |  | Log in with Google: the OAuth 2.0 Client ID (Google Cloud console).<br>*since 2026-04-09* |
| `DbxCentral.login.google.clientSecret` |  | Log in with Google: the OAuth 2.0 Client Secret.<br>*secret, since 2026-04-09* |
| `DbxCentral.login.google.enabled` |  | Show 'Log in with Google' on the login page.<br>*since 2026-04-09* |
| `DbxCentral.management.http.auth.token`<br>**ADVANCED** |  | Token for the management REST API (`Authorization` header). Empty = a random token is generated at each start (written to the info file).<br>*restart required, secret, since 2025-10-05* |

### DbxCentralLocalMetrics

| Property | Default | Description |
|---|---|---|
| `DbxCentralLocalMetrics.CmOsUptime.alarm.disabled.at.startup.for.x.minutes`<br>**ADVANCED** | `10` minutes | DbxCentral's local metrics: no load average alarms (`CmOsUptime`) this long after DbxCentral starts, since starting all collectors gives a high load.<br>*restart required, since 2023-10-06* |

### DbxCentralRealm

| Property | Default | Description |
|---|---|---|
| `DbxCentralRealm.user.admin.fallback`<br>**ADVANCED** |  | Password of the `admin` user while it is not stored in DbxCentral's database (normally this machine's IP address), used when the IP address can't be found.<br>*secret, since 2019-01-26* |

### DbxTune

| Property | Default | Description |
|---|---|---|
| `DbxTune.central.registration.token`<br>**ADVANCED** |  | Shared token the collectors use to authenticate to DbxCentral (collector registration, fetching active alarms and the server group). Must be the same on DbxCentral and on all collectors; change it from the built-in default.<br>*secret, since 2026-03-23* |
| `dbxtune.h2.RETENTION_TIME`<br>**ADVANCED** | `45000` ms | H2 option RETENTION_TIME added to DbxCentral's database URL: how long H2 keeps old, already written data before it reuses the space. -1 = not added (H2 default).<br>*restart required, since 2019-04-07* |
| `dbxtune.h2.REUSE_SPACE`<br>**ADVANCED** |  | H2 option REUSE_SPACE (TRUE/FALSE) added to DbxCentral's database URL. Empty = the H2 default.<br>*restart required, since 2019-04-07* |

### DbxTuneCentral

| Property | Default | Description |
|---|---|---|
| `DbxTuneCentral.admin.h2Console.enabled` | `true` | Allow the H2 Console in DbxCentral's web server (/admin/h2console/, admins only).<br>*restart required, since 2026-11-27* |
| `DbxTuneCentral.admin.sqlQueryTool.disabledServers` |  | SQL Query Tool: servers it can NOT be used for. A comma separated list of regular expressions for the server name (they are listed, but disabled).<br>*since 2026-11-27* |
| `DbxTuneCentral.admin.sqlQueryTool.enabled` | `true` | Allow the admin 'SQL Query Tool' (/admin/sql.html), which sends SQL to a monitored DBMS through its collector. false = turned off for everybody.<br>*since 2026-11-27* |
| `DbxTuneCentral.conf.showSecretsToAdmin` | `true` | The config file pages mask secrets (passwords, API keys, tokens, secrets in URLs). true = a logged in admin sees the real values; false = masked for admins too (the real values are then only in the files).<br>*since 2026-10-31* |
| `DbxTuneCentral.h2.oldFormat.action`<br>**ADVANCED** |  | At startup, when DbxCentral's H2 database file is written by an older H2 version: `COPY_UPGRADE` = copy it into a new file with the current H2 format, `ERROR` = log an error and stop.<br>*restart required, since 2026-09-27* |
| `DbxTuneCentral.h2.oldFormat.keepBackup`<br>**ADVANCED** | `true` | After an upgrade of DbxCentral's H2 database file (`DbxTuneCentral.h2.oldFormat.action`): keep the original file as a backup. false = it is deleted after the new file has been verified.<br>*restart required, since 2026-11-29* |
| `DbxTuneCentral.login.mandatory` | `false` | Everybody must log in: all pages and APIs are blocked for a user that is not logged in, except the login page, OAuth, the health check and the collectors' receiver (see `DbxTuneCentral.login.whitelist.extra`).<br>*restart required, since 2026-06-22* |
| `DbxTuneCentral.login.newAccount.notifyEmail` |  | Mail address(es) that get a mail when a new account asks for access (comma separated). Empty = all admins that have a mail address.<br>*since 2026-06-22* |
| `DbxTuneCentral.login.newAccount.requireApproval` | `-1` | Must an admin approve a new account (self registered or from OAuth) before it can log in? `true`, `false` (approved at once, role USER), or `-1` = the same as `DbxTuneCentral.login.mandatory`.<br>*since 2026-06-22* |
| `DbxTuneCentral.login.whitelist.extra` |  | When login is mandatory: more URL paths (prefixes, comma separated) that are open without a login, for example `/my/custom/api`.<br>*restart required, since 2026-06-22* |
| `DbxTuneCentral.mcp.allow.anonymous` | `false` | MCP: allow calls WITHOUT a token or login (anyone who can reach /mcp and passes `allowedHosts`). Only when no `apiToken` is set and `DbxTuneCentral.login.mandatory=false`. false = a client without a token is asked to log in with a DbxCentral user (OAuth); a client that can't do that is not let in.<br>*restart required, since 2026-12-07* |
| `DbxTuneCentral.mcp.allowedHosts` | `*` | MCP: IP addresses that may call /mcp (comma separated), also ranges like `10.105.0.0/16` or `fd00::/8`. `*` or empty = any.<br>*restart required, since 2026-04-17* |
| `DbxTuneCentral.mcp.apiToken` |  | MCP: a shared token clients can send (`Authorization: Bearer <token>`), for scripts and clients without OAuth. Clients with OAuth can instead log in with a DbxCentral user (they get a token of their own). Empty = only logged-in users (see `DbxTuneCentral.mcp.allow.anonymous`).<br>*restart required, secret, since 2026-04-17* |
| `DbxTuneCentral.mcp.enabled` | `false` | Enable the MCP (Model Context Protocol) server at /mcp, so AI assistants can read DbxCentral's data (servers, metrics, alarms, top SQL, ...).<br>*restart required, since 2026-04-17* |
| `DbxTuneCentral.mcp.exposeDbmsConfig` | `true` | MCP: allow the `get_dbms_config` tool (the DBMS configuration can hold sensitive settings).<br>*restart required, since 2026-04-17* |
| `DbxTuneCentral.mcp.maxTimeRangeHours` | `168` hours | MCP: the longest time range one call may ask for (protects the database from very large queries).<br>*restart required, since 2026-04-17* |
| `DbxTuneCentral.mcp.oauth.allowedRedirectUris` |  | MCP: OAuth callback addresses (`redirect_uri`) that are allowed besides the user's own computer (`localhost`, `127.0.0.1`, `[::1]`), comma separated, exact match. For MCP clients whose login returns to a web page, for example Antigravity: `https://antigravity.google/oauth-callback`. Only add addresses of clients you trust: the login code is sent there.<br>*restart required, since 2026-12-07* |
| `DbxTuneCentral.mcp.oauth.tokenDays` | `90` days | MCP: how long the token an MCP client gets from the OAuth login (with a DbxCentral user) is valid. Then the client asks the user to log in again.<br>*since 2026-12-07* |
| `DbxTuneCentral.mcp.sseNotificationsEnabled` | `false` | MCP: allow clients to subscribe to alarm events (server sent events at GET /mcp).<br>*restart required, since 2026-04-17* |
| `DbxTuneCentral.mcp.usage.enabled` | `true` | MCP: log every MCP call (tool, resource, prompt) in the DbxCentral database (table `DbxCentralMcpUsage`): who, which client, which tool and server, how long, OK or error. Shown on the Admin page: MCP Usage.<br>*since 2026-12-09* |
| `DbxTuneCentral.mcp.usage.keepDays` | `90` | MCP: keep the MCP usage log (table `DbxCentralMcpUsage`) this many days. Older rows are removed by the nightly cleanup (`CentralPcsJdbcCleaner`). 0 = keep all.<br>*since 2026-12-09* |
| `DbxTuneCentral.shutdown.maxWaitTime`<br>**ADVANCED** | `180000` ms | At shutdown: how long to wait for the database to close cleanly. A database that is not closed cleanly can take hours to open at the next start.<br>*since 2023-06-28* |
| `DbxTuneCentral.start.localMetricsCollector`<br>**ADVANCED** | `true` | Collect metrics of the DbxCentral machine itself (CPU, memory, disk: the host monitor Counter Models).<br>*since 2023-05-17* |
| `DbxTuneCentral.starter.url`<br>**ADVANCED** | `http://localhost:8055` | URL of the DbxStarter service (Windows): when it is reachable, the server admin page asks it to start the collectors.<br>*since 2026-11-28* |
| `DbxTuneCentral.web.createRequestLog`<br>**ADVANCED** | `true` | Write a log file of all web requests (DbxCentral.web.request.&lt;date&gt;.log).<br>*since 2023-07-03* |
| `DbxTuneCentral.web.createRequestLog.retainDays`<br>**ADVANCED** | `7` days | How many days the web request log files are kept.<br>*since 2023-07-03* |
| `DbxTuneCentral.web.http.port` | `8080` | DbxCentral's web server port (HTTP) on Linux/Unix. The collectors send their samples to this port too.<br>*restart required, since 2025-11-30* |
| `DbxTuneCentral.web.http.port.windows` | `80` | DbxCentral's web server port (HTTP) on Windows. The collectors send their samples to this port too.<br>*restart required, since 2025-11-30* |
| `DbxTuneCentral.web.https.port` | `8443` | DbxCentral's web server port for HTTPS on Linux/Unix (used when a certificate is configured).<br>*restart required, since 2025-11-30* |
| `DbxTuneCentral.web.https.port.windows` | `443` | DbxCentral's web server port for HTTPS on Windows (used when a certificate is configured).<br>*restart required, since 2025-11-30* |
| `DbxTuneCentral.web.trustedProxies` |  | Reverse proxies / load balancers in front of DbxCentral (IPs or ranges like 10.104.0.0/24, comma separated) whose `X-Forwarded-For` header is trusted, so the real client IP is used (MCP usage log, MCP token 'last used from', `DbxTuneCentral.mcp.allowedHosts`). The client is the right-most address in the header that is not a trusted proxy. Localhost is always trusted. Empty = only localhost.<br>*since 2026-12-09* |

### download

| Property | Default | Description |
|---|---|---|
| `download.recordings.enabled` | `true` | Allow downloading recording database files from the Overview page.<br>*since 2023-05-17* |

### dsr

| Property | Default | Description |
|---|---|---|
| `dsr.reporting.period.days`<br>**ADVANCED** | `0` days | DbxCentral's own Daily Summary Report: how many days before today the period starts (0 = today).<br>*since 2023-05-17* |
| `dsr.reporting.period.end.hour`<br>**ADVANCED** | `23` | DbxCentral's own Daily Summary Report: the hour (0-23) the period ends (today).<br>*since 2023-05-17* |
| `dsr.reporting.period.end.minute`<br>**ADVANCED** | `59` | DbxCentral's own Daily Summary Report: the minute (0-59) the period ends.<br>*since 2023-05-17* |
| `dsr.reporting.period.set`<br>**ADVANCED** | `true` | DbxCentral's own Daily Summary Report (of the DbxCentral machine): set the report period with the `dsr.reporting.period.*` settings. false = the report's own default period.<br>*since 2023-05-17* |
| `dsr.reporting.period.start.hour`<br>**ADVANCED** | `0` | DbxCentral's own Daily Summary Report: the hour (0-23) the period starts.<br>*since 2023-05-17* |
| `dsr.reporting.period.start.minute`<br>**ADVANCED** | `0` | DbxCentral's own Daily Summary Report: the minute (0-59) the period starts.<br>*since 2023-05-17* |

### h2

| Property | Default | Description |
|---|---|---|
| `h2.pg.port`<br>**ADVANCED** | `5435` | First port tried for H2's PostgreSQL protocol server; the next free port is used if it is taken.<br>*restart required, since 2017-10-30* |
| `h2.pg.startServer`<br>**ADVANCED** | `true` | Start H2's PostgreSQL protocol server for DbxCentral's database.<br>*restart required, since 2017-10-30* |
| `h2.tcp.port`<br>**ADVANCED** | `9092` | First port tried for H2's TCP server; the next free port is used if it is taken.<br>*restart required, since 2017-10-30* |
| `h2.tcp.startServer`<br>**ADVANCED** | `true` | Start H2's TCP server for DbxCentral's database (so other programs can read it while DbxCentral runs).<br>*restart required, since 2017-10-30* |
| `h2.web.port`<br>**ADVANCED** | `8082` | First port tried for H2's web console; the next free port is used if it is taken.<br>*restart required, since 2017-10-30* |
| `h2.web.startServer`<br>**ADVANCED** | `true` | Start H2's web console for DbxCentral's database.<br>*restart required, since 2017-10-30* |

### H2WriterStat

| Property | Default | Description |
|---|---|---|
| `H2WriterStat.alarm.disabled.at.startup.for.x.minutes`<br>**ADVANCED** | `10` minutes | No OS load average alarms from the H2 writer statistics this long after the process started.<br>*since 2026-03-14* |
| `H2WriterStat.alarm.osLoadAverage.15m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverage` when the 15 minute OS load average is above this value. 99 = practically off.<br>*since 2019-04-18* |
| `H2WriterStat.alarm.osLoadAverage.1m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverage` when the 1 minute OS load average is above this value. 99 = practically off.<br>*since 2019-04-18* |
| `H2WriterStat.alarm.osLoadAverage.30m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverage` when the 30 minute OS load average is above this value. 99 = practically off.<br>*since 2019-04-25* |
| `H2WriterStat.alarm.osLoadAverage.5m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverage` when the 5 minute OS load average is above this value. 99 = practically off.<br>*since 2019-04-18* |
| `H2WriterStat.alarm.osLoadAverage.60m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverage` when the 60 minute OS load average is above this value. 99 = practically off.<br>*since 2019-04-25* |
| `H2WriterStat.alarm.osLoadAverage.adjusted.15m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverageAdjusted` when the 15 minute OS load average divided by the number of CPUs is above this value. 99 = practically off.<br>*since 2019-04-25* |
| `H2WriterStat.alarm.osLoadAverage.adjusted.1m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverageAdjusted` when the 1 minute OS load average divided by the number of CPUs is above this value. 99 = practically off.<br>*since 2019-04-25* |
| `H2WriterStat.alarm.osLoadAverage.adjusted.30m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverageAdjusted` when the 30 minute OS load average divided by the number of CPUs is above this value. 99 = practically off.<br>*since 2019-04-25* |
| `H2WriterStat.alarm.osLoadAverage.adjusted.5m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverageAdjusted` when the 5 minute OS load average divided by the number of CPUs is above this value. 99 = practically off.<br>*since 2019-04-25* |
| `H2WriterStat.alarm.osLoadAverage.adjusted.60m.gt`<br>**ADVANCED** |  | Alarm `AlarmEventOsLoadAverageAdjusted` when the 60 minute OS load average divided by the number of CPUs is above this value.<br>*since 2019-04-25* |
| `H2WriterStat.sample.osLoadAverage`<br>**ADVANCED** | `true` | Sample the OS load average with the H2 writer statistics (and raise the `H2WriterStat.alarm.osLoadAverage.*` alarms). false = no load average and no alarms.<br>*restart required, since 2019-04-18* |

### H2WriterStatCronTask

| Property | Default | Description |
|---|---|---|
| `H2WriterStatCronTask.cron`<br>**ADVANCED** | `9,19,29,39,49,59 0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23 * * *` | When the H2 statistics are logged: a cron expression. Default every 10 minutes (at minute 9, 19, 29, 39, 49 and 59).<br>*restart required, since 2019-04-07* |
| `H2WriterStatCronTask.log.file.pattern`<br>**ADVANCED** | `%d - %-5p - %-30c{1} - %m%n` | Log4j pattern for this job's own log file.<br>*restart required, since 2019-04-07* |
| `H2WriterStatCronTask.sampleTimeFormat`<br>**ADVANCED** | `%HH:%MM:%SS.%ms` | Format of the time since the previous sample (`sampleTime`) in the H2 statistics log line, for example `%HH:%MM:%SS.%ms`.<br>*restart required, since 2019-04-07* |
| `H2WriterStatCronTask.start`<br>**ADVANCED** | `true` | Start the job that logs H2 statistics for DbxCentral's database (file reads/writes, size, OS load average) to its own log file, and checks the OS load average alarms.<br>*restart required, since 2019-04-07* |

### localMetrics

| Property | Default | Description |
|---|---|---|
| `localMetrics.sampleTime`<br>**ADVANCED** | `60` seconds | How often DbxCentral samples the metrics of its own machine (the local metrics collector, `DbxTuneCentral.start.localMetricsCollector`).<br>*restart required, since 2023-05-17* |
| `localMetrics.spool.enabled`<br>**ADVANCED** | `true` | Keep the local metrics collector (host monitoring of the DbxCentral machine) running while DbxCentral shuts down with H2 'SHUTDOWN DEFRAG' or 'SHUTDOWN COMPACT' (for example the nightly defrag). Other shutdowns are quick and do not use the spool. The samples are written to a spool H2 database (DBX_CENTRAL_LOCAL_METRICS_SPOOL in the data directory) and copied into DBX_CENTRAL after the restart.<br>*since 2026-12-21* |

### logfiles

| Property | Default | Description |
|---|---|---|
| `logfiles.shortcuts`<br>**ADVANCED** | `*.console` | Log file endings that get an 'Open ALL ... files in tail mode' shortcut on the Overview page's log files section: a comma separated list such as `*.console`.<br>*since 2021-07-12* |

### mail

| Property | Default | Description |
|---|---|---|
| `mail.cc` |  | In a user defined action file (`*.ud.action.props`): comma separated list of mail addresses that get a copy of the mail sent when the action has been executed.<br>*since 2026-03-14* |

### ReceiverAlarmCheck

| Property | Default | Description |
|---|---|---|
| `ReceiverAlarmCheck.alarm.interval.multiplier`<br>**ADVANCED** | `120` | A collector has stopped sending when nothing was received for its sample interval times this value (120 = 1 hour with a 30 second sample interval).<br>*since 2019-02-08* |
| `ReceiverAlarmCheck.check.sleep.time.inSeconds`<br>**ADVANCED** | `30` seconds | How often DbxCentral checks that every collector still sends samples (alarm `AlarmEventDbxCollectorNoData` when one has stopped).<br>*restart required, since 2019-02-08* |
| `ReceiverAlarmCheck.skip.servers.not.in.SERVER_LIST`<br>**ADVANCED** | `true` | Only check collectors whose server is in the `SERVER_LIST` file. false = check every enabled server that has sent data to DbxCentral.<br>*since 2026-03-14* |

### startTime

| Property | Default | Description |
|---|---|---|
| `startTime.default` | `-2` | In a user defined chart file (`*.ud.content.props`), timeline chart: the start time used when the URL has no `startTime` parameter: `TODAY`, `WEEK`, `-#h`/`d`/`w`/`m` back from now, `#` hours, or a date. Default `-2` (2 hours back).<br>*since 2020-11-03* |

## Java system properties (-Dkey=value)

### DBXTUNE_CENTRAL_DATA_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_DATA_DIR`<br>**ADVANCED** |  | DbxCentral: the same as DBXTUNE_CENTRAL_SAVE_DIR (wins over it and DBXTUNE_DATA_DIR).<br>*restart required, since 2018-07-05* |

### DBXTUNE_CENTRAL_HOME

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_HOME` |  | DbxCentral: where the software is (default: DBXTUNE_HOME).<br>*restart required, since 2018-07-05* |

### DBXTUNE_CENTRAL_INFO_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_INFO_DIR` |  | DbxCentral: where it reads the collectors' info files. Default: DBXTUNE_INFO_DIR, else `<DBXTUNE_USER_HOME>/info`.<br>*restart required, since 2018-07-05* |

### DBXTUNE_CENTRAL_LOG_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_LOG_DIR` |  | DbxCentral: where its log files are. Default: DBXTUNE_LOG_DIR, else `<DBXTUNE_USER_HOME>/dbxc/log`.<br>*restart required, since 2018-07-05* |

### DBXTUNE_CENTRAL_REPORTS_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_REPORTS_DIR` |  | DbxCentral: where the Daily Summary Reports are saved. Default: DBXTUNE_REPORTS_DIR, else `<DBXTUNE_USER_HOME>/dbxc/reports`.<br>*restart required, since 2019-06-19* |

### DBXTUNE_CENTRAL_SAVE_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_SAVE_DIR` |  | DbxCentral: where its database and the recordings are. Default: DBXTUNE_SAVE_DIR, else `<DBXTUNE_USER_HOME>/dbxc/data`.<br>*restart required, since 2018-07-05* |

### DBXTUNE_CENTRAL_WEB_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_WEB_DIR`<br>**ADVANCED** |  | DbxCentral: where the web pages are served from. Default: `<DBXTUNE_CENTRAL_HOME>/resources/WebContent`.<br>*restart required, since 2018-07-05* |

### DBXTUNE_DATA_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_DATA_DIR`<br>**ADVANCED** |  | DbxCentral: the same as DBXTUNE_CENTRAL_SAVE_DIR (wins over it).<br>*restart required, since 2018-07-05* |

## Environment variables

### DBXTUNE_CENTRAL_BASE

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_BASE` |  | DbxCentral: its base directory (with conf/, data/, log/); used to find DbxCentral's configuration directory.<br>*restart required, since 2018-07-05* |

### DBXTUNE_CENTRAL_CONF_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CENTRAL_CONF_DIR` |  | DbxCentral: where its configuration files are (DBX_CENTRAL.conf, the collectors' .conf files, SERVER_LIST). Default: `<DBXTUNE_USER_HOME>/dbxc/conf`.<br>*restart required, since 2018-07-05* |


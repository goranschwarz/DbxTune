# All tools (common) - properties

Generated from the property dictionary by `ant propdoc-docs`. Do not edit: change the `@PropDoc` text at the `PROPKEY_` constant instead.  
[All tools](README.md)

`<CM_NAME>`, `<COL_NAME>` and similar parts of a key are placeholders. **ADVANCED** = an expert / tuning setting.

## Configuration properties (.conf / .properties files)

### AlarmEventErrorLogEntry

| Property | Default | Description |
|---|---|---|
| `AlarmEventErrorLogEntry.timeToLive.seconds`<br>**ADVANCED** | `1800` seconds | How long an alarm for an error log entry (a one time event) is kept active (not canceled) after it was raised.<br>*since 2018-11-27* |

### AlarmEventMissingH2DbFile

| Property | Default | Description |
|---|---|---|
| `AlarmEventMissingH2DbFile.timeToLive.seconds`<br>**ADVANCED** | `1800` seconds | How long the alarm for a missing H2 database file (a one time event) is kept active (not canceled) after it was raised.<br>*since 2025-11-30* |

### AlarmHandler

| Property | Default | Description |
|---|---|---|
| `AlarmHandler.enable` | `true` | Check alarms (the system defined and user defined alarms of the Counter Models) and send them with the alarm writers in `AlarmHandler.WriterClass`.<br>*since 2017-10-30* |
| `AlarmHandler.persist.alarms.gui.enabled`<br>**ADVANCED** | `false` | GUI mode: save the active alarms to a file (`AlarmHandler.persist.alarms.gui.filename`), so they can be canceled (and are not raised again) after a restart.<br>*restart required, since 2026-05-29* |
| `AlarmHandler.persist.alarms.gui.filename`<br>**ADVANCED** |  | GUI mode: the file where the active alarms are saved between restarts, when `AlarmHandler.persist.alarms.gui.enabled` is true.<br>*restart required, since 2026-05-29* |
| `AlarmHandler.persist.alarms.nogui.enabled`<br>**ADVANCED** | `true` | No-GUI (collector) mode: save the active alarms to a file (`AlarmHandler.persist.alarms.nogui.filename`), so they can be canceled (and are not raised again, muted alarms stay muted) after a restart.<br>*restart required, since 2026-05-29* |
| `AlarmHandler.persist.alarms.nogui.filename`<br>**ADVANCED** |  | No-GUI (collector) mode: the file where the active alarms are saved between restarts. `<SRVNAME>` is replaced with the server name.<br>*restart required, since 2026-05-29* |
| `AlarmHandler.WriterClass` |  | Where alarms are sent: a comma separated list of alarm writer classes, for example `com.dbxtune.alarm.writers.AlarmWriterToMail, com.dbxtune.alarm.writers.AlarmWriterToFile`. Each writer has its own settings (`AlarmWriterToMail.*`, ...).<br>*since 2017-10-30* |

### AlarmWriterToFile

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToFile.active.filename` | `${HOME}/.dbxtune/dbxc/log/ALARM.ACTIVE.${SERVERNAME:-unknown}.txt` | A file where ACTIVE alarms are written to on every 'end-of-scan'. Note starting XxxTune with -DKEYNAME1=xxx will enable you to use ${KEYNAME1} in the setting value. Note2: ${SERVERNAME} variable is set after a successfull DBMS Connection has been made.<br>*since 2017-10-30* |
| `AlarmWriterToFile.active.msg.template` | `${StringUtil.format('%-30s %-30s %-30s %-60s %-10s %-10s %-10s %8.8s %s', 'AlarmClassAbriviated', 'ServerName', 'CmName', 'ExtraInfo', 'Category', 'Severity', 'State', 'Duration', 'Description')}
${StringUtils.repeat('-', 30)} ${StringUtils.repeat('-', 30)} ${StringUtils.repeat('-', 30)} ${StringUtils.repeat('-', 60)} ${StringUtils.repeat('-', 10)} ${StringUtils.repeat('-', 10)} ${StringUtils.repeat('-', 10)} ${StringUtils.repeat('-', 8)} ${StringUtils.repeat('-', 80)}
<#list activeAlarmList as alarm>
${StringUtil.format('%-30s %-30s %-30s %-60s %-10s %-10s %-10s %8.8s %s', alarm.alarmClassAbriviated, alarm.serviceName, alarm.serviceInfo, alarm.extraInfo, alarm.category, alarm.severity, alarm.state, alarm.getFullDuration(true), alarm.description)}
</#list>` | Template for what should be written to the ACTIVE filename<br>*since 2017-10-30* |
| `AlarmWriterToFile.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToFile.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToFile.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToFile.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToFile.log.filename` | `${HOME}/.dbxtune/dbxc/log/ALARM.LOG.${SERVERNAME:-unknown}.log` | Write all alarms that is raised/canceled to this file. Note starting XxxTune with -DKEYNAME1=xxx will enable you to use ${KEYNAME1} in the setting value. Note2: ${SERVERNAME} variable is set after a successfull DBMS Connection has been made.<br>*since 2017-10-30* |
| `AlarmWriterToFile.log.maxBackupIndex` | `3` | Log 'rollover' (when log file reaches #MB start a new log file). Save maximum # number of files.<br>*since 2017-10-30* |
| `AlarmWriterToFile.log.maxFileSizeInMb` | `10` | How many MB can the log file be.<br>*since 2017-10-30* |
| `AlarmWriterToFile.log.msg.template` | `${StringUtil.format('%-23s - %-10s - %-40s - %-30s - %-30s - %-30s - %-10s - %-10s - %-10s - %8.8s - %s', crTimeStr, type, alarmClass, serviceName, serviceInfo, extraInfo, category, severity, state, duration, description)}` | Template for what should be written to the LOG filename<br>*since 2017-10-30* |

### AlarmWriterToMail

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToMail.activeAlarms.summary.cacheSec` | `60` | Reuse the list fetched from DbxCentral for this many seconds.<br>This is what makes an 'alarm storm' (many alarms in the same scan) do one call to DbxCentral instead of one per alarm.<br>*since 2026-09-08* |
| `AlarmWriterToMail.activeAlarms.summary.enabled` | `true` | Append a summary of all currently active alarms to the message.<br>The alarms for this Collector come from the local AlarmHandler (real time), all other servers are fetched from DbxCentral (and are therefore only as fresh as their last delivery to DbxCentral).<br>*since 2026-09-08* |
| `AlarmWriterToMail.activeAlarms.summary.group` | `same` | Which servers to include in the summary.<br>- `same` = only servers in the same GROUP as this server. DbxCentral resolves this from the '#FORMAT; GROUP; ...' lines in its `conf/SERVER_LIST` file, so it automatically follows any changes made there.<br>- `all` = every server DbxCentral knows about.<br>- Anything else = one or several explicit group name(s), comma separated. Example: `Production Servers`<br>*since 2026-09-08* |
| `AlarmWriterToMail.activeAlarms.summary.maxRows` | `25` | Max number of servers listed in the summary (each server followed by one bullet per distinct alarm name). Any servers above this are collapsed into a single 'and N more server(s)' line. (The property is still named 'maxRows' for backward compatibility.)<br>*since 2026-09-08* |
| `AlarmWriterToMail.activeAlarms.summary.onActions` | `RAISE,CANCEL` | Which message types that should carry the summary. Comma separated.<br>Valid values: `RAISE`, `RE-RAISE`, `CANCEL`<br>*since 2026-09-08* |
| `AlarmWriterToMail.activeAlarms.summary.skipMuted` | `true` | Discard alarms that are currently muted in DbxCentral.<br>*since 2026-09-08* |
| `AlarmWriterToMail.activeAlarms.summary.timeoutSec` | `10` | Connect/request timeout when fetching the active alarms from DbxCentral. If it fails, the message is still sent, just without the other servers.<br>*since 2026-09-08* |
| `AlarmWriterToMail.activeAlarms.summary.url` |  | Base URL to DbxCentral, used to fetch the active alarms for the other servers, eg: `http://dbxcentral:8080`<br>If left blank, 'DbxCentral.public.base.url' is used. If that is also blank, the summary will only hold alarms from this Collector.<br>*since 2026-09-08* |
| `AlarmWriterToMail.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToMail.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToMail.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToMail.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2022-11-28* |
| `AlarmWriterToMail.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToMail.from` |  | What should be the senders email address<br>*since 2017-10-30* |
| `AlarmWriterToMail.msg.body.template` | `<#if type == 'CANCEL'>
    <#assign bannerColor = '#198754'  badge = 'RESOLVED'  what = 'Alarm resolved'>
<#elseif severity == 'ERROR'>
    <#assign bannerColor = '#dc3545'  badge = severity    what = 'Alarm raised'>
<#elseif severity == 'WARNING'>
    <#assign bannerColor = '#e8710a'  badge = severity    what = 'Alarm raised'>
<#else>
    <#assign bannerColor = '#0d6efd'  badge = severity    what = 'Alarm raised'>
</#if>
<#if type == 'RE-RAISE'>
    <#assign what = 'Alarm still active (re-raised ${reRaiseCount} times)'>
</#if>
<#macro row label>
    <tr><td style='padding:3px 16px 3px 0; color:#5d6878; white-space:nowrap; vertical-align:top;'>${label}</td><td style='padding:3px 0; vertical-align:top;'><#nested></td></tr><#t>
</#macro>
<#assign muted = 'color:#8a94a3;'>
<#assign heading = 'font-size:15px; font-weight:600; border-left:4px solid #8a94a3; padding-left:8px;'>
<#assign box = 'margin-top:8px; padding:10px 12px; background:#f6f7f9; border:1px solid #e3e7ee; border-radius:5px; font-size:13px; overflow-x:auto;'>
<html>
<body style='margin:0; padding:0 10px; background:#ffffff;'>
<table role='presentation' width='100%' cellpadding='0' cellspacing='0' style='border-collapse:collapse; font-family:"Segoe UI", Arial, Helvetica, sans-serif; font-size:14px; color:#1d2430;'>
<tr><td style='background:${bannerColor}; padding:14px 18px; color:#ffffff;'>
  <table role='presentation' width='100%' cellpadding='0' cellspacing='0' style='border-collapse:collapse;'><tr>
    <td style='color:#ffffff; vertical-align:top;'>
      <div style='font-size:12px; letter-spacing:1px; text-transform:uppercase;'>${what} &middot; ${Version.getAppName()}</div>
      <div style='font-size:21px; font-weight:600; margin-top:2px;'>${serverDisplayName} &middot; ${alarmClassAbriviated}</div>
      <div style='font-size:13px; margin-top:2px;'><#if extraInfo?has_content>${extraInfo} &nbsp;&middot;&nbsp; </#if><#if type == 'CANCEL'>was ${severity} &middot; lasted ${fullDuration}<#else>raised ${crTimeStr}</#if></div>
    </td>
    <td align='right' style='vertical-align:top; white-space:nowrap;'><span style='display:inline-block; background:#ffffff; color:${bannerColor}; font-weight:700; font-size:13px; padding:4px 10px; border-radius:4px;'>${badge}</span></td>
  </tr></table>
</td></tr>
<#if type == 'CANCEL' && cancelDescription?has_content>
<tr><td style='padding:14px 18px 2px; font-size:15px;'><b>At cancel:</b> ${cancelDescription}</td></tr>
<tr><td style='padding:6px 18px 2px; font-size:13px; color:#5d6878;'><b>Was:</b> ${description}</td></tr>
<#else>
<tr><td style='padding:14px 18px 2px; font-size:15px;'>${description}</td></tr>
</#if>
<#if dbxCentralUrl?has_content && dbxCentralUrl != '-unknown-'>
<tr><td style='padding:12px 18px 2px;'>
  <table role='presentation' cellpadding='0' cellspacing='0' style='border-collapse:collapse;'><tr>
    <td style='background:#1d2430; border-radius:5px;'><a href='${dbxCentralUrl}' style='display:inline-block; padding:8px 14px; color:#ffffff; text-decoration:none; font-weight:600; font-size:13px;'>View the period in DbxCentral</a></td>
  </tr></table>
</td></tr>
</#if>
<tr><td style='padding:14px 18px 2px;'>
  <table role='presentation' cellpadding='0' cellspacing='0' style='border-collapse:collapse; font-size:13px;'>
    <@row 'Server'><b>${serverDisplayName}</b></@row>
    <@row 'Alarm'>${alarmClassAbriviated} &nbsp;<span style='${muted}'>(${severity}, category ${category}, state ${state})</span></@row>
<#if extraInfo?has_content>
    <@row 'Object'>${extraInfo}</@row>
</#if>
    <@row 'Collector'><span style='font-family:Consolas, "Courier New", monospace; font-size:12px;'>${serviceInfo}</span></@row>
    <@row 'Raised'>${crTimeStr}</@row>
<#if type == 'RE-RAISE'>
    <@row 'Re-raised'>${reRaiseTimeStr} &nbsp;<span style='${muted}'>&middot; active for ${duration}</span></@row>
</#if>
<#if type == 'CANCEL'>
    <@row 'Resolved'>${cancelTimeStr} &nbsp;<span style='${muted}'>&middot; lasted ${duration}</span></@row>
</#if>
<#if activeAlarmCount?has_content && activeAlarmCount != '-1'>
    <@row 'Active alarms'>${activeAlarmCount}</@row>
</#if>
  </table>
</td></tr>
<#if activeAlarmsSummaryHtml?has_content>
<tr><td style='padding:16px 18px 2px;'>
${activeAlarmsSummaryHtml}
</td></tr>
</#if>
<#if extendedDescription?has_content>
<tr><td style='padding:16px 18px 2px;'>
  <div style='${heading}'><#if type != 'CANCEL'>Details<#elseif extendedDescriptionAtCancel>Details at cancel<#else>Details when raised</#if></div>
  <div style='${box}'>${extendedDescription}</div>
</td></tr>
</#if>
<#if type == 'CANCEL' && !extendedDescriptionAtCancel && (reRaiseDescription?has_content \|\| reRaiseExtendedDescription?has_content)>
<tr><td style='padding:16px 18px 2px;'>
  <div style='${heading}'>Last known before it was resolved</div>
<#if reRaiseDescription?has_content>
  <div style='margin-top:8px; font-size:13px;'>${reRaiseDescription}</div>
</#if>
<#if reRaiseExtendedDescription?has_content>
  <div style='${box}'>${reRaiseExtendedDescription}</div>
</#if>
</td></tr>
</#if>
<tr><td style='padding:16px 18px 18px; font-size:12px; color:#5d6878; border-top:1px solid #edf0f4;'>
<#if dbxCentralBaseUrl?has_content>
  To change this alarm (threshold, severity, time range, turn it off): <a href='${dbxCentralBaseUrl}/config.html?srvName=${serviceName}&cm=${serviceInfo}' style='color:#2b5fb8;'>open the alarm settings in DbxCentral</a>.
<#else>
  To change this alarm (threshold, severity, time range, turn it off): see the alarm settings of <span style='font-family:Consolas, monospace;'>${serviceInfo}</span> in the collector's configuration.
</#if>
</td></tr>
</table>
</body>
</html>
` | What content should we send (Note: this is a template, if the content starts with &lt;html&gt; then it will try to send the mail as a HTML mail.)<br>*since 2017-10-30* |
| `AlarmWriterToMail.msg.body.template.default.html` | `true` | If 'AlarmWriterToMail.msg.body.template' is not specified, then use a HTML Template as the default.<br>*since 2018-11-01* |
| `AlarmWriterToMail.msg.subject.template` | `<#if type == 'CANCEL'>CANCEL ✅: ${serverDisplayName} - ${alarmClassAbriviated} - ${extraInfo} - lasted ${fullDuration}<#else>${type} <#if severity == 'ERROR'>🔴<#elseif severity == 'WARNING'>⚠️<#else>ℹ️</#if>: ${serverDisplayName} - ${alarmClassAbriviated} - ${extraInfo}</#if>` | What should be the subject (Note: this is a template)<br>*since 2017-10-30* |
| `AlarmWriterToMail.smpt.password`<br>**ADVANCED** |  | The old (misspelled) name of `AlarmWriterToMail.smtp.password`, still read when that one is not set.<br>*deprecated, use `AlarmWriterToMail.smtp.password`, secret, since 2017-10-30* |
| `AlarmWriterToMail.smpt.port`<br>**ADVANCED** |  | The old (misspelled) name of `AlarmWriterToMail.smtp.port`, still read when that one is not set.<br>*deprecated, use `AlarmWriterToMail.smtp.port`, since 2017-10-30* |
| `AlarmWriterToMail.smtp.connect.timeout` | `-1` | Set the socket connection timeout value in milliseconds. (-1 = use the default)<br>*since 2017-10-30* |
| `AlarmWriterToMail.smtp.hostname` |  | Name of the host that holds the smtp server<br>*since 2017-10-30* |
| `AlarmWriterToMail.smtp.password` |  | If the SMTP server reuires you to login (default: is not to logon)<br>*secret, since 2023-01-20* |
| `AlarmWriterToMail.smtp.port` | `-1` | What port number is the SMTP server on (-1 = use the default)<br>*since 2023-01-20* |
| `AlarmWriterToMail.smtp.username` |  | If the SMTP server reuires you to login (default: is not to logon)<br>*since 2017-10-30* |
| `AlarmWriterToMail.ssl.port` | `-1` | What port number is the SSL-SMTP server on (-1 = use the default)<br>*since 2017-10-30* |
| `AlarmWriterToMail.ssl.use` | `false` | Sets whether SSL/TLS encryption should be enabled for the SMTP transport upon connection (SMTPS/POPS)<br>*since 2017-10-30* |
| `AlarmWriterToMail.start.tls` | `false` | Set required STARTTLS encryption.<br>*since 2019-02-08* |
| `AlarmWriterToMail.to` |  | Who gets the mail. Either a comma separated list of mail addresses (everybody gets every alarm), or a JSON array of rules, for example:<br>[<br> {"name":"DBA", "serverName":"PROD_.*", "to":"dba@acme.com"},<br> {"name":"ERP team", "serverName":"PROD_ERP", "alarmName":"(FullTranLog\|SrvDown)",<br> "severity":"ERROR", "to":"erp@acme.com", "cc":"erp-lead@acme.com"},<br> {"fallback":true, "to":"dba@acme.com"}<br>]<br>A rule matches when ALL its conditions match (regexp, full match, same as the filters). The conditions:<br>- `serverName`, `alarmName`, `category`, `severity`, `state`<br>- `serverGroup`: the DbxCentral group of the server<br>- `action`: RAISE or CANCEL<br>- `time`: a cron, checked on the time the alarm was raised (a leading `!` means NOT within)<br>Other keys: `to`, `cc`, `name`, `enabled` (true/false), `comment`.<br>Several rules match: the recipients of ALL of them are combined. A `fallback` rule is only used when no other rule matched.<br>Skip alarms for some people (the filters `AlarmWriterToMail.filter.*` are checked BEFORE the rules, and skip an alarm for everybody). Example: the Analytics team gets all alarms of its servers, even INFO; everyone else gets all servers, but no INFO:<br>[<br> {"name":"Analytics", "serverName":"ANALYTICS_.*", "to":"analytics@acme.com"},<br> {"name":"Everyone", "serverName":".*", "severity":"(?!INFO).*", "to":"everyone@acme.com"}<br>]<br>Notes: a `fallback` rule gets the alarms that no rule matched (here the INFO alarms of other servers), so give it the same `severity` or leave it out. `(?!INFO).*` means everything but INFO; `WARNING\|ERROR` would also skip `UNKNOWN`. For a DbxCentral group use `serverGroup` instead of `serverName`.<br>A faulty rule (unknown key, bad regexp or cron) is ignored, and logged as an ERROR. The other rules still work.<br>Daily Summary Report: rules with an alarm condition (alarmName, category, severity, state, action, time) are skipped.<br>Tip: in a configuration file a long value can be split over several lines, end each line (except the last) with a backslash.<br>*since 2017-10-30* |

### AlarmWriterToNagiosNsca

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToNagiosNsca.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToNagiosNsca.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToNagiosNsca.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToNagiosNsca.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosNsca.hostname` |  | Name of the nagios host<br>*since 2017-10-30* |
| `AlarmWriterToNagiosNsca.msg.template` | `${description} (${extraInfo})` | What content should we send (Note: this is a template)<br>*since 2017-10-30* |
| `AlarmWriterToNagiosNsca.password` |  | Username if authentication is required<br>*secret, since 2017-10-30* |
| `AlarmWriterToNagiosNsca.port` | `5667` | port number<br>*since 2017-10-30* |
| `AlarmWriterToNagiosNsca.timeout.connect` | `-1` | Connection Timeout (-1 = use the default)<br>*since 2017-10-30* |
| `AlarmWriterToNagiosNsca.timeout.responce` | `-1` | Responce Timeout (-1 = use the default)<br>*since 2017-10-30* |

### AlarmWriterToNagiosRest

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToNagiosRest.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToNagiosRest.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToNagiosRest.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToNagiosRest.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToNagiosRest.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |

### AlarmWriterToRest

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToRest.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToRest.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToRest.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToRest.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToRest.header.1` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.2` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.3` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.4` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.5` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.6` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.7` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.8` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.header.9` |  | Extra header values that you want to add the the HTTP Header. Like: Authorization: ...<br>*secret, since 2017-10-30* |
| `AlarmWriterToRest.isReRaiseEnabled` | `false` | If the Alarm Hander should send an event every time it receives an event. or if it should just be called on RAISE and CANCEL<br>*since 2017-10-30* |
| `AlarmWriterToRest.json.template` | `{"type":"${type}","alarmEvent":{"alarmClass":"${alarmClass}","serviceType":"${serviceType}","serviceName":"${serviceName}","serviceInfo":"${serviceInfo}","extraInfo":"${extraInfo}","category":"${category}","severity":"${severity}","state":"${state}","data":"${data}","description":"${description}"}}` | JSON Template to POST. Note: all ${somValue} will be replaced with runtime values.<br>*since 2017-10-30* |
| `AlarmWriterToRest.url` |  | URL to use when issuing the HTTP POST request<br>*since 2017-10-30* |

### AlarmWriterToSlack

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToSlack.activeAlarms.summary.cacheSec` | `60` | Reuse the list fetched from DbxCentral for this many seconds.<br>This is what makes an 'alarm storm' (many alarms in the same scan) do one call to DbxCentral instead of one per alarm.<br>*since 2026-09-08* |
| `AlarmWriterToSlack.activeAlarms.summary.enabled` | `true` | Append a summary of all currently active alarms to the message.<br>The alarms for this Collector come from the local AlarmHandler (real time), all other servers are fetched from DbxCentral (and are therefore only as fresh as their last delivery to DbxCentral).<br>*since 2026-09-08* |
| `AlarmWriterToSlack.activeAlarms.summary.group` | `same` | Which servers to include in the summary.<br>- `same` = only servers in the same GROUP as this server. DbxCentral resolves this from the '#FORMAT; GROUP; ...' lines in its `conf/SERVER_LIST` file, so it automatically follows any changes made there.<br>- `all` = every server DbxCentral knows about.<br>- Anything else = one or several explicit group name(s), comma separated. Example: `Production Servers`<br>*since 2026-09-08* |
| `AlarmWriterToSlack.activeAlarms.summary.maxRows` | `25` | Max number of servers listed in the summary (each server followed by one bullet per distinct alarm name). Any servers above this are collapsed into a single 'and N more server(s)' line. (The property is still named 'maxRows' for backward compatibility.)<br>*since 2026-09-08* |
| `AlarmWriterToSlack.activeAlarms.summary.onActions` | `RAISE,CANCEL` | Which message types that should carry the summary. Comma separated.<br>Valid values: `RAISE`, `RE-RAISE`, `CANCEL`<br>*since 2026-09-08* |
| `AlarmWriterToSlack.activeAlarms.summary.skipMuted` | `true` | Discard alarms that are currently muted in DbxCentral.<br>*since 2026-09-08* |
| `AlarmWriterToSlack.activeAlarms.summary.timeoutSec` | `10` | Connect/request timeout when fetching the active alarms from DbxCentral. If it fails, the message is still sent, just without the other servers.<br>*since 2026-09-08* |
| `AlarmWriterToSlack.activeAlarms.summary.url` |  | Base URL to DbxCentral, used to fetch the active alarms for the other servers, eg: `http://dbxcentral:8080`<br>If left blank, 'DbxCentral.public.base.url' is used. If that is also blank, the summary will only hold alarms from this Collector.<br>*since 2026-09-08* |
| `AlarmWriterToSlack.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToSlack.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSlack.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSlack.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSlack.isReRaiseEnabled` | `false` | If the Alarm Hander should send an event every time it receives an event. or if it should just be called on RAISE and CANCEL<br>*since 2018-11-27* |
| `AlarmWriterToSlack.msg.attachments` |  | Only for a text msg-template (the default Block Kit template is a whole JSON message, it does not use this).<br>If you want to add Slack attachments... See: https://api.slack.com/incoming-webhooks<br>The value of this field will be injected in the following JSON `{"text": "${msg-template}", "attachments": `your-content-goes-here `}`<br>Note: The input text is validated as a JSON text<br>*since 2018-11-27* |
| `AlarmWriterToSlack.msg.template` | `{
  "text": "${slackFallback}",
  "attachments": [ {
    "color": "${slackColor}",
    "blocks": [
      { "type": "header", "text": { "type": "plain_text", "emoji": true, "text": "${slackIcon} ${slackBadge} · ${serverDisplayName} · ${alarmClassAbriviated}" } }
<#if type == 'CANCEL'>
     ,{ "type": "context", "elements": [ { "type": "mrkdwn", "text": "${slackObject} · was ${severity} · lasted ${fullDuration}" } ] }
<#if hasCancelDescription>
     ,{ "type": "section", "text": { "type": "mrkdwn", "text": "*At cancel:* ${slackCancelDescription}" } }
</#if>
<#else>
     ,{ "type": "section", "text": { "type": "mrkdwn", "text": "${slackDescription}" } }
     ,{ "type": "section", "fields": [
          { "type": "mrkdwn", "text": "*Object*\n${slackObject}" },
          { "type": "mrkdwn", "text": "*Raised*\n${crTimeStr}" },
          { "type": "mrkdwn", "text": "*Category / State*\n${category} / ${state}" },
          { "type": "mrkdwn", "text": "*Active alarms*\n${slackActiveCount}" }
        ] }
<#if hasDetails>
     ,{ "type": "section", "text": { "type": "mrkdwn", "text": "'''${slackDetails}'''" } }
</#if>
</#if>
<#if hasActiveSummary>
     ,{ "type": "section", "text": { "type": "mrkdwn", "text": "'''${slackActiveSummary}'''" } }
</#if>
<#if hasPeriodUrl \|\| hasSettingsUrl>
     ,{ "type": "actions", "elements": [
<#if hasPeriodUrl>
          { "type": "button", "style": "primary", "text": { "type": "plain_text", "text": "View period in DbxCentral" }, "url": "${slackPeriodUrl}" }<#if hasSettingsUrl>,</#if>
</#if>
<#if hasSettingsUrl>
          { "type": "button", "text": { "type": "plain_text", "text": "Alarm settings" }, "url": "${slackSettingsUrl}" }
</#if>
        ] }
</#if>
     ,{ "type": "context", "elements": [ { "type": "mrkdwn", "text": "${Version.getAppName()} · collector ${serviceInfo}" } ] }
    ]
  } ]
}
` | Message Template to send to Slack. Note: all ${somValue} will be replaced with runtime values.<br>*since 2018-11-27* |
| `AlarmWriterToSlack.msg.template.default.blocks`<br>**ADVANCED** | `true` | Which default message template is used when `AlarmWriterToSlack.msg.template` is not set: true = a Slack Block Kit message (JSON), false = the old text message.<br>*restart required, since 2026-11-21* |
| `AlarmWriterToSlack.url` |  | URL to use when issuing the HTTP POST request, typically 'https://hooks.slack.com/services/T00000000/B00000000/XXXXXXXXXXXXXXXXXXXXXXXX'<br>Setting this up in Slack: https://api.slack.com/incoming-webhooks<br>*since 2018-11-27* |

### AlarmWriterToSmsViaSnpp

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToSmsViaSnpp.callerIdentifier` |  | If you want a specififc 'caller id' to be used by the SNPP Service<br>*since 2017-10-30* |
| `AlarmWriterToSmsViaSnpp.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToSmsViaSnpp.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSmsViaSnpp.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSmsViaSnpp.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSmsViaSnpp.hostname` |  | Hostname where the SNPP Service is located<br>*since 2017-10-30* |
| `AlarmWriterToSmsViaSnpp.msg.template` | `${type}: ${alarmClassAbriviated} - ${serviceName} - ${extraInfo} - ${state} - ${severity} - ${category} - ${description}` | Content to send... Note: this is a template where variables will be filled in at runtime.<br>*since 2017-10-30* |
| `AlarmWriterToSmsViaSnpp.pager` |  | If you want a specififc 'pager' to be used by the SNPP Service<br>*since 2017-10-30* |
| `AlarmWriterToSmsViaSnpp.password` |  | If you need to login with a user/password to the SNPP Service<br>*secret, since 2017-10-30* |
| `AlarmWriterToSmsViaSnpp.port` | `-1` | Port number where the SNPP Service is located<br>*since 2017-10-30* |
| `AlarmWriterToSmsViaSnpp.subject` |  | If you want to set a specific 'subject' to be used by the SNPP Service<br>*since 2017-10-30* |
| `AlarmWriterToSmsViaSnpp.username` |  | If you need to login with a user/password to the SNPP Service<br>*since 2017-10-30* |

### AlarmWriterToStdout

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToStdout.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToStdout.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToStdout.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToStdout.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToStdout.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |

### AlarmWriterToSunMcFile

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToSunMcFile.filename` |  | The file where active alarms are written to.<br>*since 2017-10-30* |
| `AlarmWriterToSunMcFile.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToSunMcFile.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSunMcFile.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSunMcFile.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSunMcFile.map.class.Xxx` |  | FIXME<br>*since 2017-10-30* |

### AlarmWriterToSyslog

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToSyslog.cancel.msg.template` | `${type} (${duration}); ${alarmClass}; ${serviceInfo}; ${extraInfo}; ${description}` | CANCEL Message Template to POST. Note: all ${somValue} will be replaced with runtime values.<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToSyslog.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSyslog.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToSyslog.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToSyslog.hostname` | `localhost` | Name of the host that holds the syslog server<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.network.protocol` | `TCP` | What network protocol should be used to send the message to the syslog server (TCP or UDP)<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.port` | `514` | port number for the syslog server<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.raise.msg.template` | `${type}; ${alarmClass}; ${serviceInfo}; ${extraInfo}; ${description}` | RAISE Message Template to POST. Note: all ${somValue} will be replaced with runtime values.<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.rfc` | `5424` | What RFC (syslog message standard) do you want to use. (3164 or 5424)<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.rfc.5424.send.structured.data` | `false` | if RFC 5424: Send Structured Data to the syslog server<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.rfc.5424.ssl` | `false` | if TCP: Should we use SSL when talking to the syslog server<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.tcp.connection.timeout` | `500` | if TCP: Timeout value when connectiong to the syslog server<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.tcp.max.retry` | `2` | if TCP: Max number of retries...<br>*since 2017-10-30* |
| `AlarmWriterToSyslog.tcp.postfix` | `\n` | if TCP: Terminate the message string with this characters. Note: you need to specify &lt;CR&gt; as \r and &lt;NL&gt; as \n<br>*since 2017-10-30* |

### AlarmWriterToTeams

| Property | Default | Description |
|---|---|---|
| `AlarmWriterToTeams.activeAlarms.summary.cacheSec` | `60` | Reuse the list fetched from DbxCentral for this many seconds.<br>This is what makes an 'alarm storm' (many alarms in the same scan) do one call to DbxCentral instead of one per alarm.<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.enabled` | `true` | Append a summary of all currently active alarms to the message.<br>The alarms for this Collector come from the local AlarmHandler (real time), all other servers are fetched from DbxCentral (and are therefore only as fresh as their last delivery to DbxCentral).<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.group` | `same` | Which servers to include in the summary.<br>- `same` = only servers in the same GROUP as this server. DbxCentral resolves this from the '#FORMAT; GROUP; ...' lines in its `conf/SERVER_LIST` file, so it automatically follows any changes made there.<br>- `all` = every server DbxCentral knows about.<br>- Anything else = one or several explicit group name(s), comma separated. Example: `Production Servers`<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.maxCardSizeKb` | `25` | Microsoft Teams rejects Adaptive Cards above roughly 28 KB.<br>If the Card ends up bigger than this, the summary is re-rendered in a terser form (dropping the 'extraInfo' and just counting, eg `LowDbFreeSpace x3`), and as a last resort dropped entirely. The alarm itself is never dropped.<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.maxRows` | `25` | Max number of servers listed in the summary (each server followed by one bullet per distinct alarm name). Any servers above this are collapsed into a single 'and N more server(s)' line. (The property is still named 'maxRows' for backward compatibility.)<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.onActions` | `RAISE,CANCEL` | Which message types that should carry the summary. Comma separated.<br>Valid values: `RAISE`, `RE-RAISE`, `CANCEL`<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.skipMuted` | `true` | Discard alarms that are currently muted in DbxCentral.<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.timeoutSec` | `10` | Connect/request timeout when fetching the active alarms from DbxCentral. If it fails, the message is still sent, just without the other servers.<br>*since 2026-09-08* |
| `AlarmWriterToTeams.activeAlarms.summary.url` |  | Base URL to DbxCentral, used to fetch the active alarms for the other servers, eg: `http://dbxcentral:8080`<br>If left blank, 'DbxCentral.public.base.url' is used. If that is also blank, the summary will only hold alarms from this Collector.<br>*since 2026-09-08* |
| `AlarmWriterToTeams.card.template` | `{
  "type": "message",
  "summary": "${type} - ${serverDisplayName} - ${alarmClassAbriviated}",
  "attachments": [
    {
      "contentType": "application/vnd.microsoft.card.adaptive",
      "content": {
        "$schema": "http://adaptivecards.io/schemas/adaptive-card.json",
        "type": "AdaptiveCard",
        "version": "1.4",
        "previewText": "${type} - ${serverDisplayName} - ${alarmClassAbriviated}",
        "body": [

          {
            "type": "Container", "style": "${cardStyle}", "bleed": true,
            "items": [
              { "type": "TextBlock", "text": "${statusIcon} ${statusText}", "weight": "Bolder", "size": "Medium", "color": "${statusColor}", "wrap": true },
              { "type": "TextBlock", "text": "${serverDisplayName} \u00b7 ${alarmClassAbriviated}", "weight": "Bolder", "size": "Large", "wrap": true, "spacing": "Small" },
              { "type": "TextBlock", "text": "${cardTitle}", "isSubtle": true, "size": "Small", "wrap": true, "spacing": "None" }
            ]
          }

<#if hasCardDescription>
         ,{ "type": "TextBlock", "text": "${cardDescription}", "wrap": true, "spacing": "Medium" }
</#if>
<#if type == 'CANCEL'>
         ,{ "type": "TextBlock", "text": "Was ${severity} \u00b7 lasted ${fullDuration} \u00b7 resolved ${cancelTimeShort}", "isSubtle": true, "size": "Small", "wrap": true, "spacing": "Small" }
<#if hasCancelDescription>
         ,{ "type": "TextBlock", "text": "${cancelDescription}", "wrap": true, "spacing": "Small" }
</#if>
<#elseif type == 'RE-RAISE'>
         ,{ "type": "TextBlock", "text": "Active for ${fullDuration} \u00b7 re-raised ${reRaiseCount} times \u00b7 first raised ${crTimeShort}", "isSubtle": true, "size": "Small", "wrap": true, "spacing": "Small" }
<#else>
         ,{ "type": "TextBlock", "text": "Raised ${crTimeShort}", "isSubtle": true, "size": "Small", "wrap": true, "spacing": "Small" }
</#if>
<#if hasActiveAlarmsSummary && (activeAlarmsSummaryCount == 0)>
         ,{ "type": "TextBlock", "text": "No other active alarms", "isSubtle": true, "size": "Small", "wrap": true, "spacing": "Medium" }
</#if>
        ]
<#if type != 'CANCEL' \|\| (activeAlarmsSummaryCount > 0) \|\| hasDbxCentralUrl>
       ,"actions": [
<#assign sep = ''>
<#if type != 'CANCEL'>
          ${sep}{
            "type": "Action.ShowCard",
            "title": "Details",
            "card": {
              "type": "AdaptiveCard",
              "body": [
                {
                  "type": "FactSet",
                  "facts": [
                    { "title": "Type",         "value": "${type}" },
                    { "title": "Server",       "value": "${serviceName}" },
                    { "title": "Alarm",        "value": "${alarmClassAbriviated}" },
                    { "title": "Collector",    "value": "${serviceInfo}" },
                    { "title": "Category",     "value": "${category}" },
                    { "title": "Severity",     "value": "${severity}" },
                    { "title": "State",        "value": "${state}" }
<#if hasExtraInfo>
                   ,{ "title": "Info",         "value": "${extraInfo}" }
</#if>
                   ,{ "title": "Raise Time",   "value": "${crTimeStr}" }
<#if type == 'RE-RAISE'>
                   ,{ "title": "ReRaise Time", "value": "${reRaiseTimeStr}" }
</#if>
                   ,{ "title": "Active Cnt",   "value": "${activeAlarmCount}" }
                  ]
                }
<#if hasExtendedDescription && extendedDescriptionLength < 1024>
               ,{ "type": "TextBlock", "text": "${extendedDescription}", "wrap": true, "isSubtle": true, "fontType": "Monospace", "spacing": "Small" }
<#elseif hasExtendedDescription>
               ,{ "type": "TextBlock", "text": "Extended description left out (${extendedDescriptionLength} characters)<#if hasDbxCentralUrl> - see DbxCentral</#if>", "wrap": true, "isSubtle": true, "size": "Small", "spacing": "Small" }
</#if>
              ]
            }
          }
<#assign sep = ','>
</#if>
<#if (activeAlarmsSummaryCount > 0)>
          ${sep}{
            "type": "Action.ShowCard",
            "title": "Active alarms (${activeAlarmsSummaryCount})",
            "card": {
              "type": "AdaptiveCard",
              "body": [ ${activeAlarmsSummaryTeamsItems} ]
            }
          }
<#assign sep = ','>
</#if>
<#if hasDbxCentralUrl>
          ${sep}{ "type": "Action.OpenUrl", "title": "View in DbxCentral", "url": "${dbxCentralUrl}" }
</#if>
        ]
</#if>
      }
    }
  ]
}
` | FreeMarker template producing the complete Teams message: a `{"type":"message", "attachments":[...]}` envelope holding an Adaptive Card. Change it to change the layout of the card. Tip: design the card at `https://adaptivecards.io/designer` (host app: Microsoft Teams) and paste it in.<br>Escaping: all the standard variables (`${description}`, `${serviceName}`, ...) are already JSON escaped, so just write `"text": "${description}"`. If you loop over raw objects (`activeAlarmList`, `activeAlarmsSummaryServers`) use `${Json.str(value)}`.<br>Card specific variables: `${cardTitle}` and `${cardDescription}` (the results of 'title-template' and 'desc-template'), `${cardStyle}` (good/attention/warning/accent), `${statusIcon}`, `${statusText}` and `${statusColor}` (an emoji, eg 'ERROR - NEW ALARM' / 'STILL ACTIVE - WARNING' / 'RESOLVED', and a TextBlock colour), `${crTimeShort}`, `${reRaiseTimeShort}` and `${cancelTimeShort}` (just 'HH:mm' when it happened today, else 'yyyy-MM-dd HH:mm', empty when not set; the full times are still in `${crTimeStr}` etc), `hasCardDescription`, `hasExtendedDescription`, `hasExtraInfo`, `hasDbxCentralUrl`, `hasCancelDescription` (booleans for `<#if>`), `extendedDescriptionLength` (the length of the extended description BEFORE escaping; when it is 1024 characters or more the built-in card shows a short 'left out' line instead), `${activeAlarmsSummaryTeams}` (the Active Alarms Summary as ready made body elements, WITH a leading comma), `${activeAlarmsSummaryTeamsItems}` (the same WITHOUT the leading comma, for the body of an Action.ShowCard or the items of a Container), `hasActiveAlarmsSummary` and `activeAlarmsSummaryCount`, and `activeAlarmsSummaryServers` (the same summary as objects: `srvName`, `alarms`, `severities` (one per alarm line), `more`).<br>Safety: if the template fails or produces invalid JSON, the built-in default card is sent instead and an ERROR is written to the log - an alarm is never lost because of the template.<br>NOTE: this is rendered by FreeMarker inside DbxTune, so the designer's own templating expressions (`${$root.xxx}`) are not supported: FreeMarker reads them as its own `${...}`, and the template does not parse. Use the variables above.<br>*since 2026-09-15* |
| `AlarmWriterToTeams.desc.template` | `${description}` | Description Template used in the body of the Card. Note: all ${somValue} will be replaced with runtime values.<br>*since 2026-09-04* |
| `AlarmWriterToTeams.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime` | `false` | Always Send Alarm On Errors That Affects UpTime. which is if the AlarmEvent has: Severity=ERROR and ServiceState=AFFECTED<br>*since 2019-10-06* |
| `AlarmWriterToTeams.filter.keep.alarmClass` |  | Only for the 'AlarmClass' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.keep.category` |  | Only for the 'Category' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.keep.serverGroup` |  | Only for servers in the DbxCentral 'ServerGroup' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToTeams.filter.keep.serverName` |  | Only for the 'ServerName' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.keep.severity` |  | Only for the 'Severity' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.keep.state` |  | Only for the 'State' listed (regexp is used, blank=not-used). After this rule the 'skip' rule is evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.skip.alarmClass` |  | Discard 'AlarmClass' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.skip.category` |  | Discard 'Category' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR, RPO. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.skip.serverGroup` |  | Discard servers in the DbxCentral 'ServerGroup' listed (regexp is used). Before this rule the 'keep' rules are evaluated. The group is the '#FORMAT; GROUP; name' this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also changes this filter. Not within any group = empty string. If the group is not known (DbxCentral not reachable since startup, or not configured) this filter is not applied and the alarm is sent. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2026-09-15* |
| `AlarmWriterToTeams.filter.skip.serverName` |  | Discard 'ServerName' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.skip.severity` |  | Discard 'Severity' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: INFO, WARNING, ERROR. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.filter.skip.state` |  | Discard 'State' listed (regexp is used). Before this rule the 'keep' rules are evaluated. Example values: UP, AFFECTED, DOWN. Regexp test page: http://www.regexplanet.com/advanced/java/index.html<br>*since 2018-07-05* |
| `AlarmWriterToTeams.isReRaiseEnabled` | `false` | If the Alarm Hander should send an event every time it receives an event. or if it should just be called on RAISE and CANCEL<br>*since 2026-09-04* |
| `AlarmWriterToTeams.route.1.groupRegex` |  | Route rule #1: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-1-url' instead of the default 'URL'.<br>If 'route-1-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.1.regex` |  | Route rule #1: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-1-url' instead of the default 'URL'.<br>If 'route-1-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.1.url` |  | The Channel Webhook URL to use when route rule #1 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.2.groupRegex` |  | Route rule #2: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-2-url' instead of the default 'URL'.<br>If 'route-2-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.2.regex` |  | Route rule #2: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-2-url' instead of the default 'URL'.<br>If 'route-2-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.2.url` |  | The Channel Webhook URL to use when route rule #2 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.3.groupRegex` |  | Route rule #3: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-3-url' instead of the default 'URL'.<br>If 'route-3-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.3.regex` |  | Route rule #3: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-3-url' instead of the default 'URL'.<br>If 'route-3-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.3.url` |  | The Channel Webhook URL to use when route rule #3 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.4.groupRegex` |  | Route rule #4: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-4-url' instead of the default 'URL'.<br>If 'route-4-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.4.regex` |  | Route rule #4: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-4-url' instead of the default 'URL'.<br>If 'route-4-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.4.url` |  | The Channel Webhook URL to use when route rule #4 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.5.groupRegex` |  | Route rule #5: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-5-url' instead of the default 'URL'.<br>If 'route-5-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.5.regex` |  | Route rule #5: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-5-url' instead of the default 'URL'.<br>If 'route-5-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.5.url` |  | The Channel Webhook URL to use when route rule #5 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.6.groupRegex` |  | Route rule #6: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-6-url' instead of the default 'URL'.<br>If 'route-6-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.6.regex` |  | Route rule #6: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-6-url' instead of the default 'URL'.<br>If 'route-6-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.6.url` |  | The Channel Webhook URL to use when route rule #6 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.7.groupRegex` |  | Route rule #7: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-7-url' instead of the default 'URL'.<br>If 'route-7-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.7.regex` |  | Route rule #7: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-7-url' instead of the default 'URL'.<br>If 'route-7-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.7.url` |  | The Channel Webhook URL to use when route rule #7 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.8.groupRegex` |  | Route rule #8: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-8-url' instead of the default 'URL'.<br>If 'route-8-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.8.regex` |  | Route rule #8: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-8-url' instead of the default 'URL'.<br>If 'route-8-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.8.url` |  | The Channel Webhook URL to use when route rule #8 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.9.groupRegex` |  | Route rule #9: If the DbxCentral server group matches this regexp (full-string match), the message is sent to 'route-9-url' instead of the default 'URL'.<br>If 'route-9-regex' is also set, BOTH must match.<br>The group is the `#FORMAT; GROUP; name` this server is in, in DbxCentral's SERVER_LIST file (the overview page layout), so moving a server to another group there also moves its alarms to another channel.<br>A server that is not within any group, or whose group is not known (DbxCentral not reachable since startup, or not configured), never matches, so the next rule or the default 'URL' is used.<br>Example: `Sybase.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.9.regex` |  | Route rule #9: If the AlarmEvent's ServerName matches this regexp (full-string match, same as the filter rules above), the message is sent to 'route-9-url' instead of the default 'URL'.<br>If 'route-9-groupRegex' is also set, BOTH must match.<br>Rules are evaluated in order route-1 -&gt; route-9, first match wins. Leave both blank to disable this rule.<br>Example: `prod.*`<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.9.url` |  | The Channel Webhook URL to use when route rule #9 matches.<br>*since 2026-11-29* |
| `AlarmWriterToTeams.route.<N>.groupRegex` |  | Route rule `<N>` (1-9): if the server's DbxCentral server group (from DbxCentral's `SERVER_LIST`) matches this regexp, the message is sent to `AlarmWriterToTeams.route.<N>.url`. A server without a known group never matches.<br>*since 2026-09-04* |
| `AlarmWriterToTeams.route.<N>.regex` |  | Route rule `<N>` (1-9): if the alarm's server name matches this regexp, the message is sent to `AlarmWriterToTeams.route.<N>.url` instead of the default URL. If `groupRegex` is also set both must match; rules are checked in order, first match wins.<br>*since 2026-09-04* |
| `AlarmWriterToTeams.route.<N>.url` |  | Route rule `<N>` (1-9): the Teams channel webhook URL used when the rule matches.<br>*since 2026-09-04* |
| `AlarmWriterToTeams.title.template` | `Alarm message from ${Version.getAppName()}` | Title Template used at the top of the Card. Note: all ${somValue} will be replaced with runtime values.<br>*since 2026-09-04* |
| `AlarmWriterToTeams.url` |  | URL to use when issuing the HTTP POST request. This is the URL you get when creating a Power Automate Workflow using the trigger 'When a Teams webhook request is received'.<br>Setting this up in Teams: In Teams, go to a Channel -&gt; Workflows -&gt; 'Post to a channel when a webhook request is received'<br>This is used as the default/fallback Channel URL if none of the 'route-N' rules below matches the ServerName.<br>*since 2026-09-04* |

### Any Alarm Writer (&lt;AlarmWriterName&gt;)

| Property | Default | Description |
|---|---|---|
| `<AlarmWriterName>.activeAlarms.summary.cacheSec`<br>**ADVANCED** | `60` seconds | How long the active alarms fetched from DbxCentral are reused, so an alarm storm makes one call to DbxCentral instead of one per alarm.<br>*since 2026-09-08* |
| `<AlarmWriterName>.activeAlarms.summary.enabled` | `true` | Append a summary of all currently active alarms to the messages this alarm writer sends. Alarms of this collector come from the local AlarmHandler, alarms of the other servers are fetched from DbxCentral.<br>*since 2026-09-08* |
| `<AlarmWriterName>.activeAlarms.summary.group` | `same` | Which servers the active alarms summary includes: `same` = servers in the same DbxCentral group as this server (from DbxCentral's `SERVER_LIST`), `all` = every server DbxCentral knows, anything else = one or more group names, comma separated.<br>*since 2026-09-08* |
| `<AlarmWriterName>.activeAlarms.summary.maxRows`<br>**ADVANCED** | `25` rows | Max number of servers listed in the active alarms summary (each followed by one line per distinct alarm). More servers are collapsed into a single 'and N more server(s)' line.<br>*since 2026-09-08* |
| `<AlarmWriterName>.activeAlarms.summary.onActions` | `RAISE,CANCEL` | Which message types carry the active alarms summary: a comma separated list of `RAISE`, `RE-RAISE`, `CANCEL`.<br>*since 2026-09-08* |
| `<AlarmWriterName>.activeAlarms.summary.skipMuted`<br>**ADVANCED** | `true` | Leave out alarms that are muted in DbxCentral from the active alarms summary.<br>*since 2026-09-08* |
| `<AlarmWriterName>.activeAlarms.summary.timeoutSec`<br>**ADVANCED** | `10` seconds | Connect/request timeout when fetching the active alarms from DbxCentral. On failure the message is still sent, just without the other servers.<br>*since 2026-09-08* |
| `<AlarmWriterName>.activeAlarms.summary.url` |  | Base URL to DbxCentral, used to fetch the active alarms of the other servers for the summary, for example `http://dbxcentral:8080`. Blank = the collector's DbxCentral URL is used; if there is none, the summary only holds alarms from this collector.<br>*since 2026-09-08* |
| `<AlarmWriterName>.filter.alwaysSendAlarmOnErrorsThatAffectsUpTime`<br>**ADVANCED** | `false` | Alarm writer filter: send alarms that affect up time (`Severity=ERROR` and `ServiceState=AFFECTED`) even when one of the other filters would drop them.<br>*since 2019-10-06* |
| `<AlarmWriterName>.filter.keep.alarmClass` |  | Alarm writer filter: only send alarms whose alarm class (for example `AlarmEventLongRunningStatement`) matches this regexp. Blank = not used. The skip rule is evaluated after this rule.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.keep.category` |  | Alarm writer filter: only send alarms whose category matches this regexp, for example `CPU`, `DOWN`, `SPACE`, `SRV_CONFIG`, `LOCK`, `HADR`, `RPO`. Blank = not used.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.keep.serverGroup` |  | Alarm writer filter: only send alarms for servers in a DbxCentral server group matching this regexp. Blank = not used. If the group is not known (DbxCentral not reachable) the alarm is sent.<br>*since 2026-09-15* |
| `<AlarmWriterName>.filter.keep.serverName` |  | Alarm writer filter: only send alarms for servers whose name matches this regexp. Blank = not used. The skip rule is evaluated after this rule.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.keep.severity` |  | Alarm writer filter: only send alarms whose severity matches this regexp (`INFO`, `WARNING`, `ERROR`). Blank = not used.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.keep.state` |  | Alarm writer filter: only send alarms whose service state matches this regexp (`UP`, `AFFECTED`, `DOWN`). Blank = not used.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.skip.alarmClass` |  | Alarm writer filter: discard alarms whose alarm class matches this regexp. Blank = not used. The keep rule is evaluated before this rule.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.skip.category` |  | Alarm writer filter: discard alarms whose category matches this regexp, for example `CPU`, `DOWN`, `SPACE`, `SRV_CONFIG`, `LOCK`, `HADR`, `RPO`. Blank = not used.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.skip.serverGroup` |  | Alarm writer filter: discard alarms for servers in a DbxCentral server group matching this regexp. Blank = not used. If the group is not known (DbxCentral not reachable) the alarm is sent.<br>*since 2026-09-15* |
| `<AlarmWriterName>.filter.skip.serverName` |  | Alarm writer filter: discard alarms for servers whose name matches this regexp. Blank = not used. The keep rule is evaluated before this rule.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.skip.severity` |  | Alarm writer filter: discard alarms whose severity matches this regexp (`INFO`, `WARNING`, `ERROR`). Blank = not used.<br>*since 2018-07-05* |
| `<AlarmWriterName>.filter.skip.state` |  | Alarm writer filter: discard alarms whose service state matches this regexp (`UP`, `AFFECTED`, `DOWN`). Blank = not used.<br>*since 2018-07-05* |

### Any Counter Model (&lt;CM_NAME&gt;)

| Property | Default | Description |
|---|---|---|
| `<CM_NAME>.alarm.system.mandatory.contentList.forColName.<COL_NAME>` |  | A comma separated list of values that must exist in column `<COL_NAME>` of Counter Model `<CM_NAME>`. If any of them is missing, the alarm `AlarmEventMissingMandatoryContent` is sent. Empty = no check.<br>*since 2019-11-09* |
| `<CM_NAME>.alarm.system.mandatory.contentList.forColName.<COL_NAME>.for.srv` |  | The mandatory content check of `<CM_NAME>` / `<COL_NAME>` is only done for the servers whose name matches this regexp (blank = all servers). After this rule the skip rule is evaluated.<br>*since 2019-11-09* |
| `<CM_NAME>.alarm.system.mandatory.contentList.forColName.<COL_NAME>.skip.srv` |  | The mandatory content check of `<CM_NAME>` / `<COL_NAME>` is not done for the servers whose name matches this regexp. Before this rule the for/keep rule is evaluated.<br>*since 2019-11-09* |
| `<CM_NAME>.negativeDiffCountersToZero`<br>**ADVANCED** |  | A counter that is lower than in the previous sample (it was reset in the DBMS) gives a negative difference: true = show it as zero instead.<br>*since 2011-08-25* |
| `<CM_NAME>.persistCounters` |  | Save (record) the counters of this Counter Model in the recording database (PCS), so they can be viewed later and sent to DbxCentral. Which values are saved: see `persistCounters.abs`, `.diff` and `.rate`.<br>*since 2011-08-25* |
| `<CM_NAME>.persistCounters.abs`<br>**ADVANCED** |  | When the Counter Model is saved (`persistCounters = true`): save the absolute values (the values as the DBMS reports them).<br>*since 2011-08-25* |
| `<CM_NAME>.persistCounters.diff`<br>**ADVANCED** |  | When the Counter Model is saved (`persistCounters = true`): save the difference values (this sample minus the previous sample).<br>*since 2011-08-25* |
| `<CM_NAME>.persistCounters.rate`<br>**ADVANCED** |  | When the Counter Model is saved (`persistCounters = true`): save the rate values (the difference per second).<br>*since 2011-08-25* |
| `<CM_NAME>.persistCounters.save.unchanged`<br>**ADVANCED** |  | When the Counter Model is saved (`persistCounters = true`): also save rows where all difference counters are zero (nothing happened since the previous sample). false = less storage (for example `CmExecQueryStats`, where most rows in the plan cache are not executed in every sample), but a row is then only in the recording for the samples where it changed: viewing a sample in a recording does not show the unchanged rows, and 'first/last seen' means first/last active. Sums of the difference values (Daily Summary Report, Top SQL Explorer) are the same. Only the difference counters are compared, not other columns.<br>*since 2026-12-17* |
| `<CM_NAME>.postponeIsEnabled`<br>**ADVANCED** | `true` | Use the postpone time (`postponeTime`) or not: false = sample on every sample interval, without changing the postpone time.<br>*since 2017-10-30* |
| `<CM_NAME>.postponeTime` | `0` seconds | Sample this Counter Model at most every N seconds (it skips the samples in between). 0 = on every sample. Example: `600` = every 10 minutes, `86400` = once a day (in the GUI field you can also write `10m` or `24h`). Used for heavy queries that do not need to run on every sample.<br>*since 2011-08-25* |
| `<CM_NAME>.queryTimeout` |  | How long to wait for the DBMS to deliver the result of this Counter Model's query before it is cancelled. Empty = the Counter Model's default.<br>*unit: seconds, since 2011-08-25* |
| `<CM_NAME>.sampleDataIsPaused`<br>**ADVANCED** |  | Pause the data collection of this Counter Model (it is not sampled until it is set back to false).<br>*since 2011-08-25* |
| `<CMNAME>.alarm.enabled`<br>**ADVANCED** | `true` | Check alarms for this Counter Model at all (both the system defined and the user defined alarms).<br>*since 2017-10-30* |
| `<CMNAME>.alarm.system.enabled`<br>**ADVANCED** | `true` | Check the system defined alarms of this Counter Model (the `<CM_NAME>.alarm.system.if.*` settings).<br>*since 2017-10-30* |
| `<CMNAME>.alarm.system.enabled.<COLNAME>`<br>**ADVANCED** | `true` | Enable or disable one system defined alarm of this Counter Model (the name after `enabled.` is the alarm / column it checks).<br>*since 2017-10-30* |
| `<CMNAME>.alarm.system.enabled.<COLNAME>.timeRange.cron`<br>**ADVANCED** | `* * * * *` | When this alarm is checked: a cron expression (minute hour day-of-month month day-of-week). `* * * * *` = always. A leading `!` means NOT within, example: `!* 22-23 * * *` = not between 22:00 and 23:59.<br>*since 2017-10-30* |
| `<CMNAME>.alarm.userdefined.enabled`<br>**ADVANCED** | `true` | Check the user defined alarms of this Counter Model (alarms written as Java source in `resources/alarm-handler-src`).<br>*since 2017-10-30* |

### AseConnection

| Property | Default | Description |
|---|---|---|
| `AseConnection.getTableExtraInfo.getIndexTypeInfo`<br>**ADVANCED** | `true` | Extra table information (the table tooltip in the SQL code completion): run `sp_helpindex` to get the index descriptions.<br>*since 2020-02-09* |
| `AseConnection.getTableExtraInfo.useSpSpaceused`<br>**ADVANCED** | `true` | Extra table information (the table tooltip in the SQL code completion): run `sp_spaceused` to get the table and index sizes.<br>*since 2017-10-30* |

### AseConnectionFactory

| Property | Default | Description |
|---|---|---|
| `AseConnectionFactory.emulateMultipleQueryRowSupport`<br>**ADVANCED** | `true` | ASE: when the URL has several `host:port` (like an interfaces entry with several query rows), try them one by one until a connect works. Also read as a -D property.<br>*since 2011-08-25* |
| `AseConnectionFactory.loginTimeout`<br>**ADVANCED** | `10` seconds | Login timeout (`DriverManager.setLoginTimeout`) when connecting with AseConnectionFactory.<br>*since 2011-08-25* |

### AseConnectionUtil

| Property | Default | Description |
|---|---|---|
| `AseConnectionUtil.getObjectText.show_cached_plan_in_xml.level_of_detail`<br>**ADVANCED** | `0` | ASE: the `level_of_detail` argument (0-6) to `show_cached_plan_in_xml()` when a cached plan is fetched.<br>*since 2016-07-02* |

### AseConnectionUtils

| Property | Default | Description |
|---|---|---|
| `AseConnectionUtils.getShowplan.useLongOption`<br>**ADVANCED** | `true` | ASE 16 and later: call `sp_showplan` with the `'long'` option.<br>*since 2018-07-05* |

### AseStmntCacheBloatDetect

| Property | Default | Description |
|---|---|---|
| `AseStmntCacheBloatDetect.duplicateThreshold`<br>**ADVANCED** | `10` | ASE statement cache bloat check: report a normalized statement when it is in the statement cache at least this many times.<br>*since 2025-10-05* |
| `AseStmntCacheBloatDetect.printAvgStat`<br>**ADVANCED** | `false` | ASE statement cache bloat check: also print average statistics per statement.<br>*since 2025-10-05* |
| `AseStmntCacheBloatDetect.printTotalStat`<br>**ADVANCED** | `false` | ASE statement cache bloat check: also print total statistics per statement.<br>*since 2025-10-05* |

### BackupCheck

| Property | Default | Description |
|---|---|---|
| `BackupCheck.onRole` | `primary` | Servers with a standby: on which server a missing or old backup is reported (alarms and the Daily Summary Report). `primary` = not on a standby, `standby` = only on a standby (backups are taken there; do not use it for a server without a standby), `any` = on every server. Follows the current role, also after a failover. SQL Server: the role of each database in its Availability Group, a database outside a group is always checked. A failed backup is always reported.<br>*since 2026-12-23* |
| `BackupCheck.onRole.log` |  | Same as `BackupCheck.onRole`, but for transaction log backups. For example when full backups are taken on the primary, and log backups on a secondary. Blank = same as `BackupCheck.onRole`.<br>*since 2026-12-23* |

### BackupHistoryExtractor

| Property | Default | Description |
|---|---|---|
| `BackupHistoryExtractor.history.days` | `30` days | Backup history from a cloud API (GCP Cloud SQL) or a Postgres backup tool (pgBackRest, Barman, WAL-G): how many days are copied into the recording database (for the Daily Summary Report).<br>*since 2026-12-22* |

### cm

| Property | Default | Description |
|---|---|---|
| `cm.replaceCollectorName`<br>**ADVANCED** | `true` | Replace `${cmCollectorName}` in the CM SQL with `<APP_NAME>:<CM_NAME>`, so the collector's statements can be identified in the DBMS. Can be set per CM with `cm.<CM_NAME>.replaceCollectorName`.<br>*since 2022-02-07* |
| `cm.sqlCapture.sqlPrefix.use`<br>**ADVANCED** | `true` | Same as `cm.sqlPrefix.use`, but for the SQL Capture statements only (when `cm.sqlPrefix.use` is true).<br>*since 2020-11-03* |
| `cm.sqlPrefix.use`<br>**ADVANCED** | `true` | Put the comment `/* <APP_NAME>:<CM_NAME> */` first in the CM SQL, so the collector's statements can be identified in the DBMS. Can be set per CM with `cm.<CM_NAME>.sqlPrefix.use`.<br>*since 2020-11-03* |

### CmOsDiskSpace

| Property | Default | Description |
|---|---|---|
| `CmOsDiskSpace.alarm.system.if.Available-MB.lt`<br>**ADVANCED** | `.*=10` | If 'Available-MB' is less than ## then send 'AlarmEventLowOsDiskFreeSpace'. format: mountPoint1=#, mountPoint2=#, mountPoint3=# (Note: the 'mountPoint' can use regexp)<br>*since 2018-07-05* |
| `CmOsDiskSpace.alarm.system.if.UsedPct.gt`<br>**ADVANCED** | `.*=95.0` | If 'UsedPct' is greater than ##.# Percent then send 'AlarmEventLowOsDiskFreeSpace'.format: mountPoint1=#, mountPoint2=#, mountPoint3=# (Note: the 'mountPoint' can use regexp)<br>*since 2018-07-05* |
| `CmOsDiskSpace.alarm.system.skip.MountNameRegex`<br>**ADVANCED** | `(/cdrom\|/dummy)` | Skip entries where 'MountedOn' mathing this regexp<br>*since 2026-06-20* |
| `CmOsDiskSpace.alarm.system.skip.SizeBelowMb`<br>**ADVANCED** | `512` | Skip entries where 'Size-MB' is less than this value.<br>*since 2026-06-20* |

### CmOsIostat

| Property | Default | Description |
|---|---|---|
| `CmOsIostat.alarm.system.if.utilPct.gt`<br>**ADVANCED** | `95.0` | If 'utilPct' is greater than ## then send 'AlarmEventOsDiskUtilPct'.<br>*since 2026-06-20* |
| `CmOsIostat.alarm.system.if.utilPct.keep.device`<br>**ADVANCED** |  | If 'utilPct' is true; Only for the devices listed (regexp is used, blank=for-all-devices). After this rule the 'skip' rule is evaluated.<br>*since 2026-06-20* |
| `CmOsIostat.alarm.system.if.utilPct.raiseDelayInMinutes`<br>**ADVANCED** | `15` | If 'utilPct' is true; Number of minutes the 'utilPct' has to be over before we Raise the Alarm<br>*since 2026-06-20* |
| `CmOsIostat.alarm.system.if.utilPct.skip.device`<br>**ADVANCED** |  | If 'utilPct' is true; Discard devices listed (regexp is used). Before this rule the 'keep' rule is evaluated<br>*since 2026-06-20* |
| `CmOsIostat.exclude.devices` | `false` | Enable/Disable: Exclude devices by name<br>*since 2018-11-01* |
| `CmOsIostat.exclude.devices.regexp` | `sd[a-z]` | If Exclude is enabled (true), this is the regular expression to use when testing device names.<br>*since 2018-11-01* |
| `CmOsIostat.linux.opt.N` | `false` | Add Switch -N to iostat 'Display the registered device mapper names for any device mapper devices'. NOTE: Linux Only<br>*since 2018-11-01* |

### CmOsMeminfo

| Property | Default | Description |
|---|---|---|
| `CmOsMeminfo.alarm.system.commitCharge.avgMinutes`<br>**ADVANCED** | `30` | Parameter to 'CommitCharge': Number of minutes the moving average is calculated over (the value must be above/below the threshold for about this long).<br>*since 2026-10-08* |
| `CmOsMeminfo.alarm.system.if.commitCharge.headroomMb.lt`<br>**ADVANCED** | `1024` | Parameter to 'CommitCharge': Also send 'AlarmEventOsCommitChargeHigh' if 'Commit Limit' - 'Committed Bytes' is less than ## MB ('CommitCharge AvgMinutes' minute average). Both checks are OR:ed, the first one reached raises the alarm, so this check can only make the alarm fire EARLIER. Mostly useful on smaller machines, where the 'CommitCharge' percent leaves very little headroom (98% of 20 GB = 0.4 GB). To alarm on headroom only (for example on very large machines), set 'CommitCharge' to 0. 0 = disabled.<br>*since 2026-10-08* |
| `CmOsMeminfo.alarm.system.if.commitCharge.pct.gt`<br>**ADVANCED** | `98.0` | If '% Committed Bytes In Use' is greater than ## ('CommitCharge AvgMinutes' minute average), then send 'AlarmEventOsCommitChargeHigh'. When 'Committed Bytes' reaches 'Commit Limit' (RAM + Page Files) memory allocations FAIL. This check is OR:ed with 'CommitCharge HeadroomMb'. 0 = disable this check (use only 'CommitCharge HeadroomMb'). NOTE: This Alarm is only on Windows.<br>*since 2026-10-08* |
| `CmOsMeminfo.alarm.system.if.swap.gt`<br>**ADVANCED** | `5000` | If 'Pages Input/sec' or 'Pages Output/sec' is greater than ## (15 minute average), then send 'AlarmEventOsSwapping'. NOTE: This Alarm is only on Windows. (for Unix/Linux see 'CmOsVmstat')<br>*since 2026-06-20* |
| `CmOsMeminfo.alarm.system.if.swap.thrashing.gt`<br>**ADVANCED** | `500` | If 'Pages Input/sec' AND 'Pages Output/sec' is greater than ## (15 minute average), then send 'AlarmEventOsSwapThrashing'. NOTE: This Alarm is only on Windows. (for Unix/Linux see 'CmOsVmstat')<br>*since 2026-06-20* |
| `CmOsMeminfo.alarm.system.swap.maxCap.multiplier`<br>**ADVANCED** | `1.5` | Parameter to 'Swapping', which sets a top limit (max cap), values above this does only count as the 'maxCap' value. so if the 'theshold' is set to 5000 and 'MaxCap Multiplier' is '1.5' The MaxCap will be 7500...<br>*since 2026-06-20* |
| `CmOsMeminfo.alarm.system.swap.thrashing.maxCap.multiplier`<br>**ADVANCED** | `2.0` | Parameter to 'SwapThrashing', which sets a top limit (max cap), values above this does only count as the 'maxCap' value. so if the 'theshold' is set to 500 and 'MaxCap Multiplier' is '2.0' The MaxCap will be 1000...<br>*since 2026-06-20* |

### CmOsMpstat

| Property | Default | Description |
|---|---|---|
| `CmOsMpstat.alarm.system.if.cpu.usage.error.gt`<br>**ADVANCED** | `99.0` | If 'CpuUsage' is GREATER than ##.# ,send 'AlarmEventHighCpuUtilization(ERROR)'.<br>*since 2026-06-20* |
| `CmOsMpstat.alarm.system.if.CpuUsageError.raise.delay.minutes`<br>**ADVANCED** | `30` | If 'CpuUsageError' is true and has been so for ## minutes then proceed with the Alarm Raise.<br>*since 2026-10-05* |
| `CmOsMpstat.alarm.system.if.CpuUsageInfo.gt`<br>**ADVANCED** | `90.0` | If 'CpuUsage' is GREATER than ##.#, send 'AlarmEventHighCpuUtilization(INFO)'.<br>*since 2026-06-20* |
| `CmOsMpstat.alarm.system.if.CpuUsageInfo.raise.delay.minutes`<br>**ADVANCED** | `60` | If 'CpuUsageInfo' is true and has been so for ## minutes then proceed with the Alarm Raise.<br>*since 2026-06-20* |
| `CmOsMpstat.alarm.system.if.CpuUsageWarning.gt`<br>**ADVANCED** | `95.0` | If 'CpuUsage' is GREATER than ##.#, send 'AlarmEventHighCpuUtilization(WARNING)'.<br>*since 2026-06-20* |
| `CmOsMpstat.alarm.system.if.CpuUsageWarning.raise.delay.minutes`<br>**ADVANCED** | `30` | If 'CpuUsageWarning' is true and has been so for ## minutes then proceed with the Alarm Raise.<br>*since 2026-06-20* |

### CmOsPs

| Property | Default | Description |
|---|---|---|
| `CmOsPs.linux.use.sudo`<br>**ADVANCED** | `false` | Linux: run the remote process collector script with `sudo`, so the /proc/PID/io counters of other users' processes can be read. Needs a sudoers entry for the script on the remote host.<br>*since 2026-06-20* |
| `CmOsPs.min.cpu.pct.usage`<br>**ADVANCED** | `0.1` percent | Linux (the /proc based process monitor): only keep processes that use more than this percent CPU.<br>*since 2026-06-20* |
| `CmOsPs.top` | `-1` | Number of top rows.<br>*since 2026-06-20* |

### CmOsUptime

| Property | Default | Description |
|---|---|---|
| `CmOsUptime.alarm.system.if.adjLoadAverage_15Min.gt`<br>**ADVANCED** | `3.0` | If 'adjLoadAverage_15Min' is greater than ## then send 'AlarmEventOsLoadAverage'.<br>*since 2018-07-05* |
| `CmOsUptime.alarm.system.if.adjLoadAverage_1Min.gt`<br>**ADVANCED** | `99.0` | If 'adjLoadAverage_1Min' is greater than ## then send 'AlarmEventOsLoadAverage'.<br>*since 2018-07-05* |
| `CmOsUptime.alarm.system.if.adjLoadAverage_5Min.gt`<br>**ADVANCED** | `99.0` | If 'adjLoadAverage_5Min' is greater than ## then send 'AlarmEventOsLoadAverage'.<br>*since 2018-07-05* |

### CmOsVmstat

| Property | Default | Description |
|---|---|---|
| `CmOsVmstat.alarm.system.if.swap.gt`<br>**ADVANCED** | `5000` | If 'swap-in' or 'swap-out' is greater than ## (15 minute average), then send 'AlarmEventOsSwapping'. NOTE: This Alarm is only on Linux/Unix. (for Windows see 'CmOsMeminfo')<br>*since 2026-06-20* |
| `CmOsVmstat.alarm.system.if.swap.thrashing.gt`<br>**ADVANCED** | `500` | If 'swap-in' AND 'swap-out' is greater than ## (15 minute average), then send 'AlarmEventOsSwapThrashing'. NOTE: This Alarm is only on Linux/Unix. (for Windows see 'CmOsMeminfo')<br>*since 2026-06-20* |
| `CmOsVmstat.alarm.system.swap.maxCap.multiplier`<br>**ADVANCED** | `1.5` | Parameter to 'Swapping', which sets a top limit (max cap), values above this does only count as the 'maxCap' value. so if the 'theshold' is set to 5000 and 'MaxCap Multiplier' is '1.5' The MaxCap will be 7500...<br>*since 2026-06-20* |
| `CmOsVmstat.alarm.system.swap.thrashing.maxCap.multiplier`<br>**ADVANCED** | `2.0` | Parameter to 'SwapThrashing', which sets a top limit (max cap), values above this does only count as the 'maxCap' value. so if the 'theshold' is set to 500 and 'MaxCap Multiplier' is '2.0' The MaxCap will be 1000...<br>*since 2026-06-20* |

### CmRefreshInfo

| Property | Default | Description |
|---|---|---|
| `CmRefreshInfo.print.graph.CmSummary_CmRefreshTime`<br>**ADVANCED** | `true` | Daily Summary Report, CM refresh section: include the graph `CmSummary` CM refresh time.<br>*since 2024-10-10* |
| `CmRefreshInfo.print.graph.MonSessionSampleDetailes`<br>**ADVANCED** | `false` | Daily Summary Report, CM refresh section: include the graph of the refresh time per CM from `MonSessionSampleDetailes`.<br>*since 2024-10-10* |

### CounterCollector

| Property | Default | Description |
|---|---|---|
| `CounterCollector.cmDemandRefreshSleepTime`<br>**ADVANCED** | `3` seconds | While a Counter Model has asked for a refresh on demand and has not been refreshed: sleep this long between samples instead of the normal sample time.<br>*restart required, since 2016-11-06* |
| `CounterCollector.cmDemandRefreshSleepTime.forMaxTimeInSec`<br>**ADVANCED** | `300` seconds | For how long the shorter sleep time (`CounterCollector.cmDemandRefreshSleepTime`) may be used; after that the normal sample time is used again.<br>*restart required, since 2019-06-26* |

### CounterController

| Property | Default | Description |
|---|---|---|
| `CounterController.isClosed.timeout`<br>**ADVANCED** | `3` seconds | Query timeout for the SQL that checks if the monitor connection is still alive.<br>*since 2016-11-06* |

### CounterModel

| Property | Default | Description |
|---|---|---|
| `CounterModel.ase.error.2714.action.threshold`<br>**ADVANCED** | `5` count | ASE: after this many 'Msg 2714, There is already an object named #xxx' errors in a Counter Model, the DBMS connection is marked to be re-connected.<br>*restart required, since 2017-10-30* |

### CounterSample

| Property | Default | Description |
|---|---|---|
| `CounterSample.ResultsSet.getObject`<br>**ADVANCED** | `false` | Backward compatibility: read every column with `ResultSet.getObject()` instead of the type specific get methods. Only if a JDBC driver returns wrong values.<br>*since 2015-03-17* |

### DailySummaryReport

| Property | Default | Description |
|---|---|---|
| `DailySummaryReport.AlarmHistory.accepted.listEachRaise` | `false` | Alarm History: list ACCEPTED alarms (property '&lt;AlarmEventClass&gt;.action=accepted') one row per raise. false = only in the Summary table and the counts.<br>*since 2026-12-01* |
| `DailySummaryReport.BackupHistory.issue.for.srv` |  | Backup History in the Daily Summary Report: only flag it (FYI/WARNING) for the servers listed (regexp is used, blank=for-all-srv). After this rule the 'skip' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.BackupHistory.issue.skip.srv` |  | Backup History in the Daily Summary Report: never flag it (FYI/WARNING) for the servers listed (regexp is used), for example development servers without backups. The section is still in the report. Before this rule the 'for' rule is evaluated.<br>*since 2026-12-23* |
| `DailySummaryReport.chart.image.jpeg.quality`<br>**ADVANCED** | `0.75` | JPEG quality of the XChart chart images, 0.0 - 1.0: higher is sharper but makes a bigger report.<br>*since 2026-11-21* |
| `DailySummaryReport.chart.image.renderer`<br>**ADVANCED** | `xchart` | How the report's chart images are drawn: `xchart` (the newer look) or `jfreechart` (the old look). The interactive Chart.js charts in the full report are not affected.<br>*since 2026-11-21* |
| `DailySummaryReport.chartJs.maxPoints`<br>**ADVANCED** | `1500` points | Max data points per series in the full report's Chart.js charts; more points are downsampled (min and max per bucket, so peaks stay). 0 = all points.<br>*since 2026-11-20* |
| `DailySummaryReport.create` | `false` | Create a Daily Summary Report when the recording database rolls over to a new day (normally at midnight).<br>*since 2018-11-01* |
| `DailySummaryReport.ddl.maxlen.table`<br>**ADVANCED** | `8192` characters | Table information texts (DDL, columns, sp_help like text) in the report's table details are truncated after this length. 0 = no limit.<br>*since 2026-09-04* |
| `DailySummaryReport.ddl.maxlen.trigger`<br>**ADVANCED** | `4096` characters | Trigger texts in the report's table details are truncated after this length. 0 = no limit.<br>*since 2026-09-04* |
| `DailySummaryReport.filter.keep.serverName` |  | Only create the report for server names that match this regexp (empty = all servers).<br>*since 2018-11-01* |
| `DailySummaryReport.filter.skip.serverName` |  | Do NOT create the report for server names that match this regexp (empty = skip none).<br>*since 2018-11-01* |
| `DailySummaryReport.IndexAnalysis.unused.minDays` | `7` days | Daily Summary Report, index analysis (all DBMS types): indexes are only reported as unused when the usage counters cover at least this many days (server running time, counter or index age), else they say too little.<br>*since 2026-11-05* |
| `DailySummaryReport.llm.digest.enabled` | `true` | Write an LLM digest (numbers and names, no SQL text) into the full report, and add the `LLM/AI Analysis` button that opens DbxCentral's AI review of the report. `false` = neither.<br>*since 2026-11-21* |
| `DailySummaryReport.llm.digest.section.maxChars`<br>**ADVANCED** | `4000` characters | Max size of the data of one report section in the LLM digest.<br>*since 2026-11-21* |
| `DailySummaryReport.llm.digest.total.maxChars`<br>**ADVANCED** | `40000` characters | Max size of the whole LLM digest: sections that do not fit (most important first) are only listed as dropped.<br>*since 2026-11-21* |
| `DailySummaryReport.maxTableCellSizeKb` | `128` | Longer table cells (eg SQL text) are truncated to this size.<br>*since 2019-06-25* |
| `DailySummaryReport.NPlusOne.fyi` | `true` | Chatty Statements (all DBMS): N+1 statements set the section's Issue Level to FYI. false = they are still marked and listed, but not flagged (a known pattern you live with).<br>*since 2026-12-01* |
| `DailySummaryReport.NPlusOne.parent.maxExecPerParentRow`<br>**ADVANCED** | `1.5` | N+1 parent search: the highest accepted ratio of child executions per parent row (about 1.0 for a real N+1).<br>*since 2026-11-08* |
| `DailySummaryReport.NPlusOne.parent.maxFitError`<br>**ADVANCED** | `0.15` | N+1 parent search: the highest accepted error of the proportional fit (child executions = ratio * parent rows, summed over all samples); 0 = exactly proportional.<br>*since 2026-11-08* |
| `DailySummaryReport.NPlusOne.parent.minCorrelation`<br>**ADVANCED** | `0.9` | N+1 parent search: the minimum Pearson correlation between the child's executions per sample and a candidate parent's rows per sample (0.0 - 1.0).<br>*since 2026-11-08* |
| `DailySummaryReport.NPlusOne.parent.minExecPerParentExec`<br>**ADVANCED** | `2.0` | N+1 parent search: the minimum child executions per parent execution (the N). Statements that only run together in one transaction have 1.0.<br>*since 2026-11-08* |
| `DailySummaryReport.NPlusOne.parent.minExecPerParentRow`<br>**ADVANCED** | `0.5` | N+1 parent search: the lowest accepted ratio of child executions per parent row (about 1.0 for a real N+1).<br>*since 2026-11-08* |
| `DailySummaryReport.NPlusOne.parent.minSamples`<br>**ADVANCED** | `4` samples | N+1 parent search: the minimum number of samples (or Query Store intervals) where both the child executed and the parent returned rows.<br>*since 2026-11-08* |
| `DailySummaryReport.OsCpuUsageOverview.topCpuProcessCount.byName` | `30` rows | Daily Summary Report, OS CPU usage: number of rows in the top CPU consuming processes table, grouped by process name.<br>*since 2025-02-08* |
| `DailySummaryReport.OsCpuUsageOverview.topCpuProcessCount.byPid` | `60` rows | Daily Summary Report, OS CPU usage: number of rows in the top CPU consuming processes table, per process id.<br>*since 2025-02-08* |
| `DailySummaryReport.plans.compress`<br>**ADVANCED** | `true` | Write the execution plans in the report gzip'ed and base64 encoded (the browser unpacks them when the page loads), which makes the report much smaller. `false` = plain text.<br>*since 2026-11-20* |
| `DailySummaryReport.priority.core.count.parallel.factor`<br>**ADVANCED** | `0.5` | How many Daily Summary Reports may be created at the same time on this host: CPU core count times this factor (at least 1). Read by DbxCentral when it writes the priority file (each night).<br>*since 2023-10-06* |
| `DailySummaryReport.priority.disabled.servername.regex` |  | Server names (regexp) that do not wait for a slot.<br>*since 2023-10-06* |
| `DailySummaryReport.priority.enabled` | `true` | Wait for a free slot before creating the report, so not all collectors on this host create their reports at the same time.<br>*since 2023-10-06* |
| `DailySummaryReport.priority.file`<br>**ADVANCED** | `${tmpDir}/DbxTune/DbxCentral/DailySummaryReport.priority` | The shared priority file DbxCentral writes and the collectors on this host use to take turns creating their Daily Summary Reports; `${tmpDir}` = the Java temp directory. Must be the same for DbxCentral and all collectors.<br>*since 2023-10-06* |
| `DailySummaryReport.priority.max.wait.time.minutes` | `60` | Create the report anyway after waiting this long for a free slot.<br>*since 2023-10-06* |
| `DailySummaryReport.priority.sleep.time.seconds`<br>**ADVANCED** | `10` seconds | How long a collector sleeps between checks of the priority file while it waits for a free slot to create its Daily Summary Report.<br>*since 2023-10-06* |
| `DailySummaryReport.queryTimeoutInSec` | `900` | Timeout for each query against the recording database while creating the report.<br>*since 2025-12-21* |
| `DailySummaryReport.remove.after.days` | `60` | Saved reports older than this number of days are removed.<br>*since 2019-06-19* |
| `DailySummaryReport.report.classname`<br>**ADVANCED** |  | Daily Summary Report: the class that creates the report (one per tool, the default is right for the tool).<br>*since 2018-11-01* |
| `DailySummaryReport.report.entry.enabled.<ENTRY-NAME>` | `true` | Enable or disable one report section: `<ENTRY-NAME>` is the section's class name, for example `DailySummaryReport.report.entry.enabled.AseTopCmStmntCacheDetails=false`.<br>*since 2026-11-29* |
| `DailySummaryReport.report.entry.enabled.printExecTime.fullMessage`<br>**ADVANCED** | `true` | Daily Summary Report: add the section with the time it took to create each report section (full report).<br>*since 2022-03-05* |
| `DailySummaryReport.report.entry.enabled.printExecTime.shortMessage`<br>**ADVANCED** | `true` | Daily Summary Report: add the section with the time it took to create each report section (short mail message).<br>*since 2022-03-05* |
| `DailySummaryReport.report.html.headFile`<br>**ADVANCED** |  | File with a custom HTML `<head>` section (CSS etc) used instead of the built-in one in the report; `${DBMS_SERVER_NAME}` in it is replaced with the server name. Empty = built-in head.<br>*since 2019-07-04* |
| `DailySummaryReport.ReportChartAbstract.writeAsHtmlInlineImage.imgType`<br>**ADVANCED** | `jpeg` | Daily Summary Report: image format of the charts embedded in the report (mail): `jpeg` (smaller) or `png` (sharper).<br>*since 2026-03-14* |
| `DailySummaryReport.save` | `true` | Save the report as a file (DbxCentral lists the saved reports).<br>*since 2019-06-19* |
| `DailySummaryReport.save.dir` |  | Where the report files are saved.<br>*since 2019-06-19* |
| `DailySummaryReport.sender.classname` | `com.dbxtune.pcs.report.senders.ReportSenderToMail` | Daily Summary Report: how the report is sent. `com.dbxtune.pcs.report.senders.ReportSenderToMail` = by mail (its settings are `ReportSenderToMail.*`).<br>*since 2018-11-01* |
| `DailySummaryReport.TableInfo.details.open` | `false` | Show the table information details open (true) or closed (false) in the report.<br>*since 2025-10-05* |
| `DailySummaryReport.top.statements.onlyListObjectsInCurrentDatabase` | `true` | In the Top SQL sections, only list the objects of the statement's current database.<br>*since 2024-10-08* |

### DbxCentral

| Property | Default | Description |
|---|---|---|
| `DbxCentral.internal.base.url`<br>**ADVANCED** |  | Base URL (like `http://dbxtune-vm.acme.internal:8080`) the Daily Summary Report and the LLM client use to call DbxCentral's REST API (skip entries, space forecasts, LLM config). Empty = built from `PersistWriterToHttpJson.url`, or this host and DbxCentral's web port.<br>*since 2026-03-14* |
| `DbxCentral.public.base.url` |  | The address users open DbxCentral with (like `https://dbxtune.acme.com`). Set it when DbxCentral runs behind a load balancer or proxy, or when the host name the collectors see is not the one users use. Used for the links in the Daily Summary Report, `${dbxCentralUrl}` in the Alarm Writer templates, the active alarms summary of the Alarm Writers, the OAuth login redirect and the MCP address. Empty = built from the host DbxCentral runs on (or from the web request).<br>*since 2026-03-14* |

### DbxCentralServerGroup

| Property | Default | Description |
|---|---|---|
| `DbxCentralServerGroup.refreshSec`<br>**ADVANCED** | `300` seconds | How long the collector reuses its DbxCentral server group (used by the alarm writers' `serverGroup` filters, Teams routes and `${serverGroup}`) before asking DbxCentral again.<br>*since 2026-09-15* |
| `DbxCentralServerGroup.retrySec`<br>**ADVANCED** | `60` seconds | When DbxCentral did not answer the server group lookup, wait this long before the next try (the last known group is kept).<br>*since 2026-09-15* |
| `DbxCentralServerGroup.timeoutSec`<br>**ADVANCED** | `5` seconds | Connect/request timeout when asking DbxCentral for this collector's server group.<br>*since 2026-09-15* |

### DbxDatabaseMetaDataSqlServer

| Property | Default | Description |
|---|---|---|
| `DbxDatabaseMetaDataSqlServer.useOriginImpementation.getIndexInfo`<br>**ADVANCED** | `false` | Use the JDBC driver's own `getIndexInfo()` instead of DbxTune's version, which also shows columnstore indexes.<br>*since 2024-11-25* |

### DbxTune

| Property | Default | Description |
|---|---|---|
| `DbxTune.gui.http.listener.port`<br>**ADVANCED** |  | Swing GUI: port of the local HTTP listener, that a DbxCentral page can send commands to. Default: one port per tool (AseTune 6904, SqlServerTune 6908, PostgresTune 6909, ...).<br>*restart required, since 2018-07-05* |
| `dbxtune.h2.cacheSizeInMb`<br>**ADVANCED** | `-1` MB | H2 database cache size (the `CACHE_SIZE` URL option), for the recording database and DbxCentral's database. Not set (-1) = H2's default. Not used when the JDBC URL already has `CACHE_SIZE`.<br>*restart required, since 2017-10-30* |
| `dbxtune.h2.url.extra`<br>**ADVANCED** |  | Extra H2 URL options, for the recording database and DbxCentral's database. Format: `KEY1=val; KEY2=val`<br>*restart required, since 2019-11-09* |
| `dbxtune.h2.WRITE_DELAY`<br>**ADVANCED** | `2000` ms | H2 `WRITE_DELAY` URL option (how long a commit may wait before it is written to disk), for the recording database and DbxCentral's database. -1 = do not set it. Not used when the JDBC URL already has `WRITE_DELAY`.<br>*restart required, since 2019-04-07* |
| `dbxtune.print.cm.refresh.time`<br>**ADVANCED** | `true` | After each sample: write how long the Counter Model refreshes took to the log (total, the slowest and a list sorted by time).<br>*since 2024-10-08* |

### DictCompression

| Property | Default | Description |
|---|---|---|
| `DictCompression.digest.type`<br>**ADVANCED** |  | Dictionary Compression: hash algorithm used to make the id of a stored value: `MD5`, `SHA1` or `SHA256`.<br>*restart required, since 2020-06-23* |
| `DictCompression.enabled`<br>**ADVANCED** | `true` | Dictionary Compression: store long, repeated column values (like SQL text) only once in the recording database and refer to them by a hash id. Only used when a new recording database is created; an existing database keeps its setting.<br>*since 2020-06-23* |
| `DictCompression.statistics.printTimeInSec`<br>**ADVANCED** | `900` seconds | Dictionary Compression: how often statistics (saved space, lookups, reuse) are written to the log, when there is activity.<br>*restart required, since 2020-06-23* |

### DiffTableModel

| Property | Default | Description |
|---|---|---|
| `DiffTableModel.color.fg.pk`<br>**ADVANCED** | `blue` | HTML color of the primary key values in the data diff result table.<br>*restart required, since 2019-04-07* |

### DiskForecast

| Property | Default | Description |
|---|---|---|
| `DiskForecast.anomalyZScoreThreshold`<br>**ADVANCED** |  | Space forecast: z-score (standard deviations) above which the latest sample is an anomaly compared to the trend line.<br>*restart required, since 2026-03-14* |
| `DiskForecast.cleanupJumpMbThreshold`<br>**ADVANCED** |  | Space forecast: an increase of free space larger than this between two samples is a cleanup (two or more = a saw-tooth pattern).<br>*unit: MB, restart required, since 2026-03-14* |
| `DiskForecast.criticalThresholdDays`<br>**ADVANCED** |  | Space forecast engine: a time until full below this is classified CRITICAL.<br>*unit: days, restart required, since 2026-03-14* |
| `DiskForecast.dipNeighborDropFactor`<br>**ADVANCED** |  | Space forecast: a sample is a temporary dip when it is more than this times `DiskForecast.cleanupJumpMbThreshold` below the average of its neighbours.<br>*restart required, since 2026-03-14* |
| `DiskForecast.minSamples`<br>**ADVANCED** |  | Space forecast: a disk or database with fewer samples than this gets no forecast.<br>*restart required, since 2026-03-14* |
| `DiskForecast.rollingWindowSize`<br>**ADVANCED** |  | Space forecast: number of samples in each of the two windows (first and last) whose slopes are compared to compute the growth acceleration.<br>*restart required, since 2026-03-14* |
| `DiskForecast.sample.days`<br>**ADVANCED** |  | Space forecast: how many days of history are read.<br>*unit: days, restart required, since 2026-03-14* |
| `DiskForecast.staleThresholdHours`<br>**ADVANCED** |  | Space forecast: a disk or database with no samples in this many hours is left out.<br>*unit: hours, restart required, since 2026-03-14* |
| `DiskForecast.warningThresholdDays`<br>**ADVANCED** |  | Space forecast engine: a time until full below this is classified WARNING.<br>*unit: days, restart required, since 2026-03-14* |
| `DiskForecast.zeroValueThresholdMb`<br>**ADVANCED** |  | Space forecast: samples with free space at or below this (offline or invalid readings) are left out.<br>*unit: MB, restart required, since 2026-03-14* |

### GTableFilter

| Property | Default | Description |
|---|---|---|
| `GTableFilter.where.useRegExpForStringIn_EQ_NEQ`<br>**ADVANCED** | `false` | Table filter: treat the value as a regular expression also for the `=` and `!=` operators on strings.<br>*since 2016-11-07* |

### hostmon

| Property | Default | Description |
|---|---|---|
| `hostmon.MonitorDiskSpace.skip.efivarfs.devices` | `true` | Host monitor, disk space (`df`): leave out the `efivarfs` file system (the UEFI variables).<br>*since 2026-03-14* |
| `hostmon.MonitorDiskSpace.skip.loop.devices` | `true` | Host monitor, disk space (`df`): leave out the loop devices (`/dev/loop*`).<br>*since 2023-10-20* |
| `hostmon.MonitorDiskSpace.skip.mountedOn.boot` | `true` | Host monitor, disk space (`df`): leave out the file systems mounted below `/boot/`.<br>*since 2026-03-14* |
| `hostmon.MonitorDiskSpace.skip.mountedOn.sys` | `true` | Host monitor, disk space (`df`): leave out the file systems mounted below `/sys/`.<br>*since 2026-03-14* |
| `hostmon.MonitorDiskSpace.skip.sizeMb.lt` | `500` MB | Host monitor, disk space (`df`): leave out the file systems smaller than this. 0 = list all.<br>*since 2026-03-14* |
| `hostmon.MonitorDiskSpace.skip.tmpfs.devices` | `true` | Host monitor, disk space (`df`): leave out the `tmpfs` and `devtmpfs` file systems.<br>*since 2023-10-20* |
| `hostmon.MonitorIo.skipLoopDevices` | `true` | Host monitor, disk IO on Linux (`iostat`): leave out the loop devices (`loop*`).<br>*since 2021-10-08* |

### HostMonitor

| Property | Default | Description |
|---|---|---|
| `HostMonitor.executeAndParse.timeout.seconds`<br>**ADVANCED** | `30` seconds | Max time a non-streaming host monitor OS command may run, after that the sample is abandoned. 0 = wait forever.<br>*since 2026-10-05* |
| `HostMonitor.windows.powershell.session.enabled`<br>**ADVANCED** | `true` | Windows host monitoring: run the non-streaming PowerShell scripts in one long lived PowerShell session per connection, instead of starting a new `powershell` for every execution.<br>*since 2026-10-10* |
| `HostMonitor.windows.powershell.session.start.timeout.seconds`<br>**ADVANCED** | `20` seconds | Windows host monitoring: max time to wait for the PowerShell session to start and answer the first command.<br>*since 2026-10-10* |
| `HostMonitor.windows.ssh.requestPty`<br>**ADVANCED** | `auto` | Windows host monitoring: request a PTY over SSH for streaming commands (typeperf). `auto` = only on Windows build 17763 (Server 2019) or later, `true` = always, `false` = never.<br>*since 2026-10-05* |
| `HostMonitor.windows.typeperf.cmd.path`<br>**ADVANCED** |  | Windows host monitoring: directory prefix put in front of `typeperf` (include the trailing path separator). Blank = `typeperf` is found in the PATH.<br>*since 2025-10-05* |
| `HostMonitor.windows.typeperf.stop.after.x.hours`<br>**ADVANCED** | `8` hours | Windows host monitoring: `typeperf` stops by itself after this many hours (its `-sc` sample count), so orphan processes do not live forever. 0 = never stop.<br>*since 2026-05-29* |

### HostMonitorConnectionLocalOsCmdWrapper

| Property | Default | Description |
|---|---|---|
| `HostMonitorConnectionLocalOsCmdWrapper.writeCommandToFile`<br>**ADVANCED** | `true` | Host monitoring through a local wrapper command: write the OS command to a temp file, that the wrapper command can use as `${hostMonCmdFile}`.<br>*since 2023-02-04* |
| `HostMonitorConnectionLocalOsCmdWrapper.writeCommandToStdin`<br>**ADVANCED** | `true` | Host monitoring through a local wrapper command: send the OS command on the standard input of the wrapper command.<br>*since 2023-02-04* |

### log4j

| Property | Default | Description |
|---|---|---|
| `log4j.logger.`<br>**ADVANCED** |  | Prefix of a saved log level: `log4j.logger.<loggerName>=DEBUG` (`ROOT` = the root logger). Written when a log level is changed and saved, and set again at startup.<br>*since 2026-11-29* |

### mail

| Property | Default | Description |
|---|---|---|
| `mail.from` |  | Default sender address for all mails (used when the sender's own setting is empty).<br>*since 2026-03-14* |
| `mail.smtp.connect.timeout` |  | Default for all mails: SMTP connect timeout (used when the sender's own setting is empty). -1 = the default.<br>*unit: seconds, since 2026-03-14* |
| `mail.smtp.hostname` |  | Default SMTP server for all mails. A mail sender (AlarmWriterToMail, ReportSenderToMail, DbxCentral) uses its own setting, and this one when its own is empty.<br>*since 2026-03-14* |
| `mail.smtp.password` |  | Default SMTP password for all mails (used when the sender's own setting is empty).<br>*secret, since 2026-03-14* |
| `mail.smtp.port` |  | Default SMTP port for all mails (used when the sender's own setting is empty). -1 = the standard port.<br>*since 2026-03-14* |
| `mail.smtp.username` |  | Default SMTP user for all mails (used when the sender's own setting is empty).<br>*since 2026-03-14* |
| `mail.ssl.port` |  | Default SSL port for all mails (used when the sender's own setting is empty). -1 = the standard port.<br>*since 2026-03-14* |
| `mail.ssl.use` |  | Default for all mails: connect with SSL (used when the sender's own setting is empty).<br>*since 2026-03-14* |
| `mail.start.tls` |  | Default for all mails: use STARTTLS (used when the sender's own setting is empty).<br>*since 2026-03-14* |
| `mail.start.tls.required` |  | Default for all mails: require STARTTLS, fail if the server does not offer it (for example Office 365).<br>*since 2026-11-15* |
| `mail.to` |  | Default recipient(s) for all mails (used when the sender's own setting is empty), comma separated.<br>*since 2026-03-14* |

### NormalizerCompiler

| Property | Default | Description |
|---|---|---|
| `NormalizerCompiler.packet.base.name`<br>**ADVANCED** |  | Java package name of the user defined SQL normalizer classes in `NormalizerCompiler.source.dir`. Default: the application name in lower case.<br>*restart required, since 2021-01-15* |
| `NormalizerCompiler.source.dir`<br>**ADVANCED** | `${DBXTUNE_NORMALIZER_SOURCE_DIR:-}/resources/normalizer-src` | Directory with user defined SQL normalizer classes (`.java` source) that are compiled at startup. `${DBXTUNE_NORMALIZER_SOURCE_DIR}` defaults to DbxTune's user home directory.<br>*restart required, since 2021-01-15* |

### offline

| Property | Default | Description |
|---|---|---|
| `offline.configuration.fix`<br>**ADVANCED** | `false` | No-GUI (collector) mode: when a DBMS configuration that a CM needs is not set, try to set it (needs the rights to change the configuration, for example sa_role in ASE).<br>*since 2011-08-25* |

### OpenSslAesUtil

| Property | Default | Description |
|---|---|---|
| `OpenSslAesUtil.readPasswdFromFile.encyption.password`<br>**ADVANCED** |  | The pass phrase that the password file (`OpenSslAesUtil.readPasswdFromFile.filename`) is encrypted with. When not set, a built-in pass phrase is used.<br>*secret, since 2017-10-30* |
| `OpenSslAesUtil.readPasswdFromFile.filename`<br>**ADVANCED** |  | The encrypted password file that passwords are read from. Default: `${HOME}/.passwd.enc`.<br>*since 2017-10-30* |

### OsIoStatOverview

| Property | Default | Description |
|---|---|---|
| `OsIoStatOverview.skip.device.names` | `sd` | Daily Summary Report, OS disk IO overview: comma separated device name prefixes that are left out (for example `sd` skips `sda`, `sdb`...). Empty = all devices.<br>*since 2019-09-05* |

### OsIoStatSlowIo

| Property | Default | Description |
|---|---|---|
| `OsIoStatSlowIo.above.await` | `50` ms | Daily Summary Report, OS slow disk IO: only list samples where the device's wait time (`await`, or `r_await + w_await`; Windows: `Avg. Disk sec/Transfer`) is above this.<br>*since 2019-09-05* |
| `OsIoStatSlowIo.above.total_ios` | `2` | Daily Summary Report, OS slow disk IO: only list samples where the device did more than this many reads or writes per second.<br>*since 2019-09-05* |
| `OsIoStatSlowIo.skip.device.names` | `sd` | Daily Summary Report, OS slow disk IO: comma separated device name prefixes that are left out (for example `sd` skips `sda`, `sdb`...). Empty = all devices.<br>*since 2019-09-05* |

### OsSpaceUsageOverview

| Property | Default | Description |
|---|---|---|
| `OsSpaceUsageOverview.alarm.DaysToDiskFull.enable` | `true` | Daily Summary Report, OS disk space forecast: raise an alarm for each file system predicted to be full within the CRITICAL days. `false` = only shown in the report.<br>*since 2026-03-14* |
| `OsSpaceUsageOverview.alarm.DaysToDiskFull.error` | `7` days | Daily Summary Report, OS disk space forecast: a file system predicted to be full within this many days is CRITICAL, and an alarm is raised (see `OsSpaceUsageOverview.alarm.DaysToDiskFull.enable`).<br>*since 2026-03-14* |
| `OsSpaceUsageOverview.alarm.DaysToDiskFull.skip.names` |  | Daily Summary Report, OS disk space forecast: comma separated mount points (regexp allowed) that never raise a disk full alarm. Empty = none skipped.<br>*since 2026-03-14* |
| `OsSpaceUsageOverview.alarm.DaysToDiskFull.warning` | `14` days | Daily Summary Report, OS disk space forecast: a file system predicted to be full within this many days is marked WARNING in the report (no alarm).<br>*since 2026-03-14* |
| `OsSpaceUsageOverview.dbxCentral.DaysToDiskFull.days`<br>**ADVANCED** | `30` days | Daily Summary Report, OS disk space forecast: days of history DbxCentral uses for the prediction. If DbxCentral can't be reached, the local recording (about 24 hours) is used.<br>*since 2026-03-14* |
| `OsSpaceUsageOverview.dbxCentral.DaysToDiskFull.sampleMinutes`<br>**ADVANCED** | `60` minutes | Daily Summary Report, OS disk space forecast: DbxCentral downsamples the history into buckets of this many minutes for the prediction.<br>*since 2026-03-14* |

### Other (&lt;AlarmEventClass&gt;)

| Property | Default | Description |
|---|---|---|
| `<AlarmEventClass>.action` |  | What to do with the alarms of one alarm class (the class name, for example `AlarmEventLiteralSql`, `AlarmEventChattySession`, `AlarmEventLongRunningTransaction`). `ALARM` = send it to all alarm writers (mail, Teams, ...); `REPORT` = only record it (alarm history, DbxCentral, Daily Summary Report: flagged as FYI, whatever the severity); `ACCEPTED` = as REPORT, but the Daily Summary Report lists it without flagging it, so it no longer turns the report from NTR into FYI (a known finding you live with); `LOG` = only a WARNING in the errorlog. Default: `ALARM`, but `REPORT` for the design findings `AlarmEventLiteralSql` and `AlarmEventChattySession`. Read when the alarm is raised and stored with it: alarms already recorded keep their action.<br>*since 2026-11-16* |
| `<AlarmEventClass>.category` |  | Change the category of the alarms of one alarm class (the class name): `OTHER`, `INTERNAL`, `CPU`, `DOWN`, `SPACE`, `SRV_CONFIG`, `LOCK`, `HADR` or `RPO`. Alarm writers can keep or skip alarms per category (`<AlarmWriterName>.filter.keep.category`, `<AlarmWriterName>.filter.skip.category`). Default: the category the alarm class sets.<br>*since 2026-05-29* |
| `<AlarmEventClass>.raise.delay` | `0` seconds | Wait this many seconds before an alarm of this class (the class name) is raised: if it is cancelled within that time it is never raised (filters out short peaks, for example CPU). 0 = raise at once. Default: what the alarm class sets (most: 0).<br>*since 2018-07-05* |
| `<AlarmEventClass>.severity` |  | Change the severity of the alarms of one alarm class (the class name, for example `AlarmEventLongRunningTransaction`): `INFO`, `WARNING` or `ERROR`. An alarm writer can skip INFO alarms (`<AlarmWriterName>.filter.skip.severity`), and the Daily Summary Report flags a sent alarm (action ALARM) by its severity: INFO = FYI, WARNING = WARNING, ERROR = ERROR (an alarm that is only recorded, action REPORT, is always FYI; to keep an alarm without flagging the report, use `<AlarmEventClass>.action=ACCEPTED`). Default: the severity the alarm class sets.<br>*since 2026-05-29* |

### pcs

| Property | Default | Description |
|---|---|---|
| `pcs.read.checkForNewSessions`<br>**ADVANCED** | `false` | Offline view: keep checking the recording for new sessions, while it is still written by a collector.<br>*since 2011-08-25* |

### PersistentCounterHandler

| Property | Default | Description |
|---|---|---|
| `PersistentCounterHandler.ddl.addDependantObjectsToDdlInQueue` | `true` | DDL Storage: also look up the objects that a looked up object uses (for example the tables a procedure reads).<br>*since 2011-12-20* |
| `PersistentCounterHandler.ddl.afterDdlLookupSleepTimeInMs`<br>**ADVANCED** | `250` ms | DDL Storage: pause between two lookups, to keep the extra load on the DBMS low.<br>*since 2011-12-20* |
| `PersistentCounterHandler.ddl.connCheckPeriod`<br>**ADVANCED** | `300000` ms | DDL Storage: how often the lookup connection to the DBMS is checked (and reconnected).<br>*since 2018-11-27* |
| `PersistentCounterHandler.ddl.doDdlLookupAndStore` | `true` | DDL Storage: look up the definition (DDL, size, indexes) of the objects seen in the samples (tables, procedures, statement cache entries) and save it in the recording.<br>*since 2011-12-20* |
| `PersistentCounterHandler.ddl.doGetStatistics`<br>**ADVANCED** | `false` | DDL Storage: also get the optimizer statistics of the looked up tables.<br>*since 2022-03-05* |
| `PersistentCounterHandler.ddl.doSpDepends`<br>**ADVANCED** | `false` | DDL Storage: also save what a looked up object depends on (sp_depends).<br>*since 2022-02-07* |
| `PersistentCounterHandler.ddl.enabledForDatabaseObjects` | `true` | DDL Storage: look up database objects (tables, views, procedures, ...).<br>*since 2019-06-19* |
| `PersistentCounterHandler.ddl.enabledForStatementCache` | `true` | DDL Storage: look up statement cache entries (their SQL text and query plan).<br>*since 2019-06-19* |
| `PersistentCounterHandler.ddl.statistics.print.daily`<br>**ADVANCED** | `true` | DDL Storage: write lookup statistics (counts, times) to the log once a day.<br>*since 2026-11-04* |
| `PersistentCounterHandler.ddl.statistics.print.hourly`<br>**ADVANCED** | `true` | DDL Storage: write lookup statistics (counts, times) to the log every hour.<br>*since 2026-11-04* |
| `PersistentCounterHandler.ddl.warnDdlInputQueueSizeThresh`<br>**ADVANCED** | `100` | DDL Storage: write a warning in the log when more objects than this wait to be looked up.<br>*since 2011-12-20* |
| `PersistentCounterHandler.ddl.warnDdlStoreQueueSizeThresh`<br>**ADVANCED** | `100` | DDL Storage: write a warning in the log when more looked up objects than this wait to be saved.<br>*since 2011-12-20* |
| `PersistentCounterHandler.sqlCapture.clearBeforeFirstPoll`<br>**ADVANCED** | `true` | SQL Capture (ASE): discard what is already in the statement pipes (monSysStatement, monSysSQLText, monSysPlanText) at the first poll, so old statements from before the start are not saved.<br>*since 2016-07-02* |
| `PersistentCounterHandler.sqlCapture.isNonConfiguredMonitoringAllowed`<br>**ADVANCED** | `true` | SQL Capture (ASE): keep capturing even when some monitoring configuration is missing; the ASE messages about it (Msg 12052, 12036) are ignored. `false` = those messages are raised as errors.<br>*since 2017-10-30* |
| `PersistentCounterHandler.sqlCapture.warnStoreQueueSizeThresh`<br>**ADVANCED** | `5000` | SQL Capture: the GUI status bar shows the number of captured entries that wait to be saved in red when it is above this.<br>*since 2016-07-02* |
| `PersistentCounterHandler.warnQueueSizeThresh`<br>**ADVANCED** | `2` | Write a warning in the log when more samples than this wait to be saved in the recording (the recording database is too slow).<br>*since 2011-08-25* |
| `PersistentCounterHandler.WriterClass` |  | Where the recorded samples are written: a comma separated list of writer classes. Example: `com.dbxtune.pcs.PersistWriterJdbc` (the local recording database) and `com.dbxtune.pcs.PersistWriterToDbxCentral` (send to DbxCentral).<br>*since 2011-08-25* |

### PersistWriterJdbc

| Property | Default | Description |
|---|---|---|
| `PersistWriterJdbc.alarms.saveAsHtml`<br>**ADVANCED** | `true` | Recording database: save the extended description of the alarms as HTML. `false` = plain text.<br>*since 2023-05-17* |
| `PersistWriterJdbc.alarms.saveHistory.endOfScan`<br>**ADVANCED** | `false` | Recording database: also save the `END-OF-SCAN` events in the alarm history table.<br>*since 2023-05-17* |
| `PersistWriterJdbc.cachePreparedStatements`<br>**ADVANCED** |  | Recording database: reuse (cache) the prepared statements used for the inserts instead of preparing them each time. Set to `true` automatically when the recording database is ASE with DYNAMIC_PREPARE.<br>*restart required, since 2012-05-07* |
| `PersistWriterJdbc.dailyReport.dueToDatabaseRollover.inBgThread`<br>**ADVANCED** | `true` | Recording database (not H2): create the Daily Summary Report at database rollover in a background thread.<br>*since 2020-02-09* |
| `PersistWriterJdbc.ddlInfoStorage.usePrivateConnection`<br>**ADVANCED** | `true` | Recording database: save the DDL Storage information on its own connection. `false` = use the main connection of the recording writer.<br>*restart required, since 2016-07-02* |
| `PersistWriterJdbc.h2.allow.spilloverDb`<br>**ADVANCED** | `false` | Recording database (H2): allow a new (spillover) database file to be created when too many samples wait to be saved (see `PersistWriterJdbc.h2.queueSizeWarning.createNewDbThreshold`).<br>*restart required, since 2019-09-05* |
| `PersistWriterJdbc.h2.oldFormat.`<br>**ADVANCED** |  | Prefix for the settings used when an old format H2 recording file is upgraded at start: `keepBackup` (keep the old file), `spaceFactor` and `spaceMarginMb` (free disk space needed for the copy).<br>*since 2026-11-29* |
| `PersistWriterJdbc.h2.oldFormat.action`<br>**ADVANCED** |  | What to do at start when the H2 recording file has a format the current H2 can not read: `COPY_UPGRADE` = copy it into a new file in the current format (the start is delayed while copying), `ERROR` = log what to do and stop the collector.<br>*since 2026-09-27* |
| `PersistWriterJdbc.h2.queueSizeWarning.createNewDbThreshold`<br>**ADVANCED** | `40` | Recording database (H2): when spillover is allowed (`PersistWriterJdbc.h2.allow.spilloverDb`) and more samples than this wait to be saved, a new (spillover) database file is created. At most once an hour.<br>*since 2016-07-02* |
| `PersistWriterJdbc.h2.shutdown.dueToDatabaseRollover.inBgThread`<br>**ADVANCED** | `true` | Recording database (H2): do the shutdown of the old database file (and the Daily Summary Report) at database rollover in a background thread, so the recording to the new file can start at once.<br>*since 2019-09-05* |
| `PersistWriterJdbc.h2.shutdown.dueToDatabaseRollover.type`<br>**ADVANCED** |  | Recording database (H2): the SHUTDOWN type used on the old database file at database rollover: `DEFAULT`, `IMMEDIATELY`, `COMPACT` or `DEFRAG`.<br>*since 2019-09-05* |
| `PersistWriterJdbc.h2DateParseFormat`<br>**ADVANCED** |  | Recording database (H2): date format (Java SimpleDateFormat) used for the date in the database file name, and when to roll over to a new file. The `format` modifier of `${DATE}` in the JDBC URL overrides it.<br>*restart required, since 2011-08-25* |
| `PersistWriterJdbc.h2NewDbOnDateChange`<br>**ADVANCED** |  | Recording database (H2): start a new database file when the date (formatted with `PersistWriterJdbc.h2DateParseFormat`) changes. The `roll` modifier of `${DATE}` in the JDBC URL overrides it.<br>*restart required, since 2011-08-25* |
| `PersistWriterJdbc.jdbcDriver` |  | Recording database: JDBC driver class. Normally `org.h2.Driver` (an H2 database file).<br>*since 2011-08-25* |
| `PersistWriterJdbc.jdbcKeepConnOpen`<br>**ADVANCED** |  | Recording database: keep the connection open between samples. `false` = connect and disconnect for every sample.<br>*restart required, since 2011-12-20* |
| `PersistWriterJdbc.jdbcPasswd` |  | Recording database: password.<br>*secret, since 2011-08-25* |
| `PersistWriterJdbc.jdbcUrl` |  | Recording database: JDBC URL. Variables like `${DBXTUNE_SAVE_DIR}`, `${SERVERNAME}` and `${DATE:format=yyyy-MM-dd;roll=true}` (a new database every day) can be used.<br>*since 2011-08-25* |
| `PersistWriterJdbc.jdbcUser` |  | Recording database: user name.<br>*since 2011-08-25* |
| `PersistWriterJdbc.sqlCaptureStorage.usePrivateConnection`<br>**ADVANCED** | `true` | Recording database: save the SQL Capture information on its own connection. `false` = use the main connection of the recording writer.<br>*restart required, since 2016-07-02* |
| `PersistWriterJdbc.startH2NetworkServer` |  | Start the H2 TCP/web server, so others (for example DbxCentral, or a GUI in offline mode) can read the recording while it is written.<br>*since 2011-08-25* |

### PipeCommandBcp

| Property | Default | Description |
|---|---|---|
| `PipeCommandBcp.slowBcp.DYNAMIC_PREPARE`<br>**ADVANCED** | `true` | SQL Window bcp to ASE with slow bcp: use the jConnect URL option `DYNAMIC_PREPARE=true` instead of `ENABLE_BULK_LOAD=true`.<br>*since 2015-01-04* |

### ReportSenderToMail

| Property | Default | Description |
|---|---|---|
| `ReportSenderToMail.attachHtmlContent` | `true` | Attach the content as a HTML file (might be easier to open/read)<br>*since 2019-09-05* |
| `ReportSenderToMail.attachHtmlContent.maxSizeMb` | `30` | Only attach HTML file if the file size is below this value in MB (some receivers do not allow large messages)<br>*since 2019-09-05* |
| `ReportSenderToMail.attachHtmlContent.nothingToReport` | `false` | Attach the full report also when there is Nothing To Report (NTR).<br>*since 2026-11-20* |
| `ReportSenderToMail.attachHtmlContent.zip.gt.mb` | `0` | If the Attached HTML content is greater than XX MB, then ZIP it before it's sent. 0 = always zip.<br>*since 2022-02-07* |
| `ReportSenderToMail.from` |  | What should be the senders email address<br>*since 2018-11-01* |
| `ReportSenderToMail.msg.subject.fyi.template` | `Daily Report ℹ️ for: ${srvName}` | What should be the subject, when FYI=For Your Information (only INFO/REPORT alarms, design findings...) (Note: this is a template)<br>*since 2026-11-20* |
| `ReportSenderToMail.msg.subject.nothingToReport.template` | `Daily Report ✅ for: ${srvName}` | What should be the subject, when NTR=Nothing To Report (Note: this is a template)<br>*since 2018-11-01* |
| `ReportSenderToMail.msg.subject.template` | `Daily Report 🔴 for: ${srvName}` | What should be the subject, when ERROR (something to act on) (Note: this is a template)<br>*since 2018-11-01* |
| `ReportSenderToMail.msg.subject.warning.template` | `Daily Report 🟠 for: ${srvName}` | What should be the subject, when WARNING (WARNING alarms, failed jobs...) (Note: this is a template)<br>*since 2026-11-26* |
| `ReportSenderToMail.send.fyi` | `true` | Send email when the report is FYI (For Your Information).<br>*since 2026-11-20* |
| `ReportSenderToMail.send.nothingToReport` | `true` | Send email even when there is Nothing To Report (NTR).<br>*since 2018-11-01* |
| `ReportSenderToMail.send.warning` | `true` | Send email when the report is WARNING.<br>*since 2026-11-26* |
| `ReportSenderToMail.smpt.password`<br>**ADVANCED** |  | The old (misspelled) name of `ReportSenderToMail.smtp.password`, still read when that one is not set.<br>*deprecated, use `ReportSenderToMail.smtp.password`, secret, since 2018-11-01* |
| `ReportSenderToMail.smpt.port`<br>**ADVANCED** |  | The old (misspelled) name of `ReportSenderToMail.smtp.port`, still read when that one is not set.<br>*deprecated, use `ReportSenderToMail.smtp.port`, since 2018-11-01* |
| `ReportSenderToMail.smtp.connect.timeout` | `-1` | Set the socket connection timeout value in milliseconds. (-1 = use the default)<br>*since 2018-11-01* |
| `ReportSenderToMail.smtp.hostname` |  | Name of the host that holds the smtp server<br>*since 2018-11-01* |
| `ReportSenderToMail.smtp.password` |  | If the SMTP server reuires you to login (default: is not to logon)<br>*secret, since 2023-01-20* |
| `ReportSenderToMail.smtp.port` | `-1` | What port number is the SMTP server on (-1 = use the default)<br>*since 2023-01-20* |
| `ReportSenderToMail.smtp.username` |  | If the SMTP server reuires you to login (default: is not to logon)<br>*since 2018-11-01* |
| `ReportSenderToMail.ssl.port` | `-1` | What port number is the SSL-SMTP server on (-1 = use the default)<br>*since 2018-11-01* |
| `ReportSenderToMail.ssl.use` | `false` | Sets whether SSL/TLS encryption should be enabled for the SMTP transport upon connection (SMTPS/POPS)<br>*since 2018-11-01* |
| `ReportSenderToMail.start.tls` | `false` | Set required STARTTLS encryption.<br>*since 2021-07-06* |
| `ReportSenderToMail.to` |  | Who gets the mail. Either a comma separated list of mail addresses (everybody gets every alarm), or a JSON array of rules, for example:<br>[<br> {"name":"DBA", "serverName":"PROD_.*", "to":"dba@acme.com"},<br> {"name":"ERP team", "serverName":"PROD_ERP", "alarmName":"(FullTranLog\|SrvDown)",<br> "severity":"ERROR", "to":"erp@acme.com", "cc":"erp-lead@acme.com"},<br> {"fallback":true, "to":"dba@acme.com"}<br>]<br>A rule matches when ALL its conditions match (regexp, full match, same as the filters). The conditions:<br>- `serverName`, `alarmName`, `category`, `severity`, `state`<br>- `serverGroup`: the DbxCentral group of the server<br>- `action`: RAISE or CANCEL<br>- `time`: a cron, checked on the time the alarm was raised (a leading `!` means NOT within)<br>Other keys: `to`, `cc`, `name`, `enabled` (true/false), `comment`.<br>Several rules match: the recipients of ALL of them are combined. A `fallback` rule is only used when no other rule matched.<br>Skip alarms for some people (the filters `AlarmWriterToMail.filter.*` are checked BEFORE the rules, and skip an alarm for everybody). Example: the Analytics team gets all alarms of its servers, even INFO; everyone else gets all servers, but no INFO:<br>[<br> {"name":"Analytics", "serverName":"ANALYTICS_.*", "to":"analytics@acme.com"},<br> {"name":"Everyone", "serverName":".*", "severity":"(?!INFO).*", "to":"everyone@acme.com"}<br>]<br>Notes: a `fallback` rule gets the alarms that no rule matched (here the INFO alarms of other servers), so give it the same `severity` or leave it out. `(?!INFO).*` means everything but INFO; `WARNING\|ERROR` would also skip `UNKNOWN`. For a DbxCentral group use `serverGroup` instead of `serverName`.<br>A faulty rule (unknown key, bad regexp or cron) is ignored, and logged as an ERROR. The other rules still work.<br>Daily Summary Report: rules with an alarm condition (alarmName, category, severity, state, action, time) are skipped.<br>Tip: in a configuration file a long value can be split over several lines, end each line (except the last) with a backslash.<br>*since 2018-11-01* |

### ResultSetMetaDataViewDialog

| Property | Default | Description |
|---|---|---|
| `ResultSetMetaDataViewDialog.color.altered`<br>**ADVANCED** |  | ResultSet meta data dialog: colour of the cells that were changed (a colour name or `r,g,b`). Default: light yellow.<br>*since 2020-02-09* |

### ShutdownHandler

| Property | Default | Description |
|---|---|---|
| `ShutdownHandler.maxWaitTime`<br>**ADVANCED** | `120000` ms | How long the JVM shutdown hook waits for the shutdown work to finish.<br>*restart required, since 2018-07-05* |

### SpaceForecast

| Property | Default | Description |
|---|---|---|
| `SpaceForecast.criticalThresholdHours`<br>**ADVANCED** |  | Space forecast report: a time until full (also for the temporary dips) below this is critical. The Daily Summary Report sets its own value.<br>*unit: hours, restart required, since 2026-03-14* |
| `SpaceForecast.sparklineChartWidth`<br>**ADVANCED** |  | Space forecast report: width of the sparkline charts.<br>*unit: pixels, restart required, since 2026-03-14* |
| `SpaceForecast.tmpDipsMinThreshold`<br>**ADVANCED** |  | Space forecast report: the lowest free space during a temporary dip (backups, temp files) is marked red when it is below this.<br>*unit: MB, restart required, since 2026-03-14* |
| `SpaceForecast.warningThresholdHours`<br>**ADVANCED** |  | Space forecast report: a time until full (also for the temporary dips) below this is a warning. The Daily Summary Report sets its own value.<br>*unit: hours, restart required, since 2026-03-14* |

### SpaceFullPredictor

| Property | Default | Description |
|---|---|---|
| `SpaceFullPredictor.createSparkLines`<br>**ADVANCED** |  | Space full prediction report: add sparkline charts of the used and free size.<br>*restart required, since 2026-03-14* |
| `SpaceFullPredictor.criticalThresholdHours`<br>**ADVANCED** |  | Space full prediction: a time until full below this is critical. The Daily Summary Report may set its own value.<br>*unit: hours, restart required, since 2026-03-14* |
| `SpaceFullPredictor.formatMbLessThanMbUsingOneDecimal`<br>**ADVANCED** |  | Space full prediction report: MB values below this are shown with one decimal, others with none.<br>*unit: MB, restart required, since 2026-03-14* |
| `SpaceFullPredictor.hoursOfHistory`<br>**ADVANCED** |  | Space full prediction: how many hours of history are read. -1 = all samples in the recording.<br>*unit: hours, restart required, since 2026-03-14* |
| `SpaceFullPredictor.percentileFilter`<br>**ADVANCED** |  | Space full prediction: for each hour, the used size at this percentile of the samples goes into the growth regression (smooths out daily peaks).<br>*unit: percent, restart required, since 2026-03-14* |
| `SpaceFullPredictor.sparkLine.groupDataByMinutes`<br>**ADVANCED** |  | Space full prediction report: the samples are grouped into periods of this many minutes in the sparklines.<br>*unit: minutes, restart required, since 2026-03-14* |
| `SpaceFullPredictor.warningThresholdHours`<br>**ADVANCED** |  | Space full prediction: a time until full below this is a warning. The Daily Summary Report may set its own value.<br>*unit: hours, restart required, since 2026-03-14* |

### SparklineHelper

| Property | Default | Description |
|---|---|---|
| `SparklineHelper.doNotShowZeroValues`<br>**ADVANCED** | `false` | Daily Summary Report sparklines (mini charts): do not draw the zero values (they are left out of the line).<br>*since 2021-01-15* |
| `SparklineHelper.getSparclineData.timeout`<br>**ADVANCED** | `600` seconds | Query timeout for the query that fetches the sparkline (mini chart) data from the recording database.<br>*since 2023-10-06* |

### SqlServer

| Property | Default | Description |
|---|---|---|
| `SqlServer.jobMessageFormatter.profile.`<br>**ADVANCED** |  | Settings of a job message profile: `<name>.trigger` (regex that activates it), `<name>.subsystems`, `<name>.skipBuiltIn`, `<name>.rules` (rule names, in order) and `<name>.rule.<ruleName>` (`regex=replacement`).<br>*restart required, since 2026-11-29* |
| `SqlServer.jobMessageFormatter.profiles`<br>**ADVANCED** |  | Comma separated list of user defined profiles that reformat SQL Agent job step messages. Each profile is set with `SqlServer.jobMessageFormatter.profile.<name>.*`.<br>*restart required, since 2026-06-26* |

### SqlServerConnection

| Property | Default | Description |
|---|---|---|
| `SqlServerConnection.getTableExtraInfo.getIndexTypeInfo`<br>**ADVANCED** | `true` | Extra table information (the table tooltip in the SQL code completion): get index details (usage, operational stats and sizes from the DMVs).<br>*since 2020-02-09* |

### sqlwc

| Property | Default | Description |
|---|---|---|
| `sqlwc.format` |  | sqlwc: the output format of result sets (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).<br>*since 2026-12-01* |
| `sqlwc.go` |  | sqlwc: the batch terminator, default `go` (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).<br>*since 2026-12-01* |
| `sqlwc.null` |  | sqlwc: the text shown for NULL values (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).<br>*since 2026-12-01* |
| `sqlwc.prompt` |  | sqlwc: the prompt template (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).<br>*since 2026-12-01* |
| `sqlwc.prompt2` |  | sqlwc: the prompt template for continuation lines (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).<br>*since 2026-12-01* |
| `sqlwc.semicolon` |  | sqlwc: how a semicolon at the end of a line is handled (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).<br>*since 2026-12-01* |
| `sqlwc.timing` |  | sqlwc: print the execution time after each batch, true or false (read from `${DBXTUNE_USER_HOME}/sqlwc.properties`).<br>*since 2026-12-01* |

### StatementFixerManager

| Property | Default | Description |
|---|---|---|
| `StatementFixerManager.remove.list`<br>**ADVANCED** |  | SQL text normalization: the built-in statement fixers (applied before a statement is parsed) to turn off, by name (comma separated). `all` = turn them all off.<br>*since 2021-01-15* |

### table

| Property | Default | Description |
|---|---|---|
| `table.setSelectionBackground`<br>**ADVANCED** | `true` | CM tables: use the colour from `table.setSelectionBackground.r/.g/.b` for selected rows (false = the Look and Feel colour).<br>*since 2011-08-25* |
| `table.setSelectionBackground.b`<br>**ADVANCED** | `191` | CM tables: blue part (0-255) of the selected rows colour.<br>*since 2011-08-25* |
| `table.setSelectionBackground.g`<br>**ADVANCED** | `180` | CM tables: green part (0-255) of the selected rows colour.<br>*since 2011-08-25* |
| `table.setSelectionBackground.r`<br>**ADVANCED** | `178` | CM tables: red part (0-255) of the selected rows colour.<br>*since 2011-08-25* |

### TabularCntrPanel

| Property | Default | Description |
|---|---|---|
| `TabularCntrPanel.table.graph.percent`<br>**ADVANCED** | `true` | CM tables: draw a small bar in percent columns.<br>*since 2012-04-11* |

### TemplateEditor

| Property | Default | Description |
|---|---|---|
| `TemplateEditor.setChoicesWindowSize.height`<br>**ADVANCED** | `600` | Alarm template editor: height of the code completion list.<br>*since 2017-10-30* |
| `TemplateEditor.setChoicesWindowSize.width`<br>**ADVANCED** | `200` | Alarm template editor: width of the code completion list.<br>*since 2017-10-30* |
| `TemplateEditor.setDescriptionWindowSize.height`<br>**ADVANCED** | `600` | Alarm template editor: height of the code completion description window.<br>*since 2017-10-30* |
| `TemplateEditor.setDescriptionWindowSize.width`<br>**ADVANCED** | `600` | Alarm template editor: width of the code completion description window.<br>*since 2017-10-30* |

### toHtmlTableString

| Property | Default | Description |
|---|---|---|
| `toHtmlTableString.xml`<br>**ADVANCED** | `TO_ESCAPED_TEXT` | How a cell with XML is written in HTML tables (reports, alarm mails): `TO_ESCAPED_TEXT` = as escaped text in a `<pre>` block, any other value = as is.<br>*since 2021-04-23* |

### TopSqlServlet

| Property | Default | Description |
|---|---|---|
| `TopSqlServlet.sampleSql.max`<br>**ADVANCED** | `3` | Top SQL Explorer, Postgres Statement Inspector: how many 'Sample SQL Text' entries (real executions of the statement, from the auto_explain plans' Query Text or CmActiveStatements) are returned, newest first. 0 = none (the section is not shown).<br>*since 2026-12-21* |
| `TopSqlServlet.sampleSql.variants.max`<br>**ADVANCED** | `50` | Top SQL Explorer, SQL Server Plan Cache and Query Store: how many literal SQL variants (the other texts of the statement's query_hash, as CmExecQueryStats or the Query Store recorded them, most executions first) the 'Sample SQL Text' also shows. 0 = none.<br>*since 2026-12-21* |

### TrendGraph

| Property | Default | Description |
|---|---|---|
| `TrendGraph.setShowAntialiasingMenu`<br>**ADVANCED** | `true` | Swing GUI graphs: show the antialiasing entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowAxisFormatterMenu`<br>**ADVANCED** | `false` | Swing GUI graphs: show the axis formatter entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowAxisXMenu`<br>**ADVANCED** | `false` | Swing GUI graphs: show the X axis entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowAxisYMenu`<br>**ADVANCED** | `false` | Swing GUI graphs: show the Y axis entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowChartBackgroundMenu`<br>**ADVANCED** | `true` | Swing GUI graphs: show the chart background entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowChartForegroundMenu`<br>**ADVANCED** | `true` | Swing GUI graphs: show the chart foreground entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowGridMenu`<br>**ADVANCED** | `true` | Swing GUI graphs: show the grid entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowHighlightMenu`<br>**ADVANCED** | `false` | Swing GUI graphs: show the highlight entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowPrintMenu`<br>**ADVANCED** | `true` | Swing GUI graphs: show the print entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowSaveMenu`<br>**ADVANCED** | `false` | Swing GUI graphs: show the save entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.setShowToolTipMenu`<br>**ADVANCED** | `false` | Swing GUI graphs: show the tooltip entry in the graph's right click menu.<br>*since 2018-11-27* |
| `TrendGraph.showToolTip`<br>**ADVANCED** | `false` | Swing GUI graphs: show a tooltip with the values when the mouse is over a graph.<br>*since 2011-08-25* |

### UserDefinedAlarmHandler

| Property | Default | Description |
|---|---|---|
| `UserDefinedAlarmHandler.fallback.class.name`<br>**ADVANCED** |  | User Defined Alarm class used for a Counter Model that has no class of its own (full class name, in `UserDefinedAlarmHandler.source.dir`).<br>*restart required, since 2017-10-30* |
| `UserDefinedAlarmHandler.packet.base.name`<br>**ADVANCED** |  | Java package of the User Defined Alarm classes: the class for a Counter Model is `<package>.<CmName>`, found in the matching subdirectory of `UserDefinedAlarmHandler.source.dir`. Default is the application name in lower case.<br>*restart required, since 2017-10-30* |
| `UserDefinedAlarmHandler.source.dir`<br>**ADVANCED** | `${DBXTUNE_UD_ALARM_SOURCE_DIR:-}/resources/alarm-handler-src` | Directory with the Java source files of the User Defined Alarms (compiled at runtime). Environment variables are resolved; `DBXTUNE_UD_ALARM_SOURCE_DIR` defaults to the DbxTune user home directory.<br>*restart required, since 2017-10-30* |

### UserDefinedNormalizerManager

| Property | Default | Description |
|---|---|---|
| `UserDefinedNormalizerManager.remove.list`<br>**ADVANCED** |  | SQL text normalization: the built-in normalizers (for statements the parser can't handle) to turn off, by name (comma separated). `all` = turn them all off.<br>*since 2021-01-15* |

### utf8Length

| Property | Default | Description |
|---|---|---|
| `utf8Length.hasIssues.color`<br>**ADVANCED** |  | SQL Window `\utf8len`: colour of the issue count columns (a colour name or `r,g,b`). Default: orange.<br>*since 2020-02-09* |
| `utf8Length.maxUtf8Len.color`<br>**ADVANCED** |  | SQL Window `\utf8len`: colour of the max UTF-8 length columns (a colour name or `r,g,b`). Default: yellow.<br>*since 2020-02-09* |

## Java system properties (-Dkey=value)

### CONFIG_FILE_NAME

| Property | Default | Description |
|---|---|---|
| `CONFIG_FILE_NAME`<br>**ADVANCED** |  | Use this file name instead of the tool's normal configuration file (conf/dbxtune.properties).<br>*restart required, since 2011-08-25* |

### dbxtune

| Property | Default | Description |
|---|---|---|
| `dbxtune.sql.pretty.print.cmd`<br>**ADVANCED** | `SqlFormatter` | The external SQL pretty print program (in `dbxtune.sql.pretty.print.dir`).<br>*since 2017-10-30* |
| `dbxtune.sql.pretty.print.dir`<br>**ADVANCED** |  | The directory of the external SQL pretty print program. Default: `${DBXTUNE_HOME}/resources/bin`<br>*since 2017-10-30* |
| `dbxtune.sql.pretty.print.switches`<br>**ADVANCED** | `/ae` | Command line switches for the external SQL pretty print program.<br>*since 2017-10-30* |

### DBXTUNE_INFO_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_INFO_DIR` |  | Where a running collector writes its info file (management port, token), which DbxCentral reads. Default: `<DBXTUNE_USER_HOME>/info`.<br>*restart required, since 2018-07-05* |

### DBXTUNE_LOG_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_LOG_DIR` |  | Where the log files are written. Default: `<DBXTUNE_USER_HOME>/log` (DbxCentral: `<DBXTUNE_USER_HOME>/dbxc/log`).<br>*restart required, since 2018-07-05* |

### DBXTUNE_REPORTS_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_REPORTS_DIR` |  | Where the Daily Summary Reports are saved. Default: `<DBXTUNE_USER_HOME>/dbxc/reports`.<br>*restart required, since 2019-06-19* |

### DBXTUNE_USER_HOME

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_USER_HOME` |  | DbxTune's own directory for the user (conf, log, data, info, resources). Default: `${HOME}/.dbxtune`.<br>*restart required, since 2025-10-05* |

### interfaces

| Property | Default | Description |
|---|---|---|
| `interfaces.file`<br>**ADVANCED** |  | The Sybase interfaces file (sql.ini on Windows) to read ASE/RS/IQ server names from. Normally set by the program from the connection dialog or `$SYBASE`.<br>*since 2011-08-25* |

### RSyntaxTextArea

| Property | Default | Description |
|---|---|---|
| `RSyntaxTextArea.charsAllowedInWords`<br>**ADVANCED** | `_` | Text editors: characters (besides letters and digits) that are part of a word, when you double click or search for whole words.<br>*since 2017-10-30* |

### SQLW_HOME

| Property | Default | Description |
|---|---|---|
| `SQLW_HOME` |  | Where SqlWindow (sqlw) is installed. Set by the sqlw start script.<br>*restart required, since 2012-01-04* |

### SwingUtils

| Property | Default | Description |
|---|---|---|
| `SwingUtils.hiDpiScale`<br>**ADVANCED** |  | Swing GUI: force a HiDPI scale factor (like `2.0` for 200%) instead of the one the screen reports.<br>*since 2016-07-02* |

### TMP_CONFIG_FILE_NAME

| Property | Default | Description |
|---|---|---|
| `TMP_CONFIG_FILE_NAME`<br>**ADVANCED** |  | Use this file name instead of the tool's normal file for saved GUI settings (window sizes, last used values).<br>*restart required, since 2011-08-25* |

### USER_CONFIG_FILE_NAME

| Property | Default | Description |
|---|---|---|
| `USER_CONFIG_FILE_NAME`<br>**ADVANCED** |  | Use this file name instead of the tool's normal user configuration file.<br>*restart required, since 2011-08-25* |

## Environment variables

### DBXTUNE_CONF_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_CONF_DIR` |  | Where the configuration files are. Default: `<DBXTUNE_USER_HOME>/conf` (DbxCentral: `<DBXTUNE_USER_HOME>/dbxc/conf`).<br>*restart required, since 2018-07-05* |

### DBXTUNE_DRYRUN

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_DRYRUN`<br>**ADVANCED** |  | `1` or `true`: only print the java command line that would be run (with the marker `DBXTUNE_DRYRUN_CMD: `), do not start java. DbxCentral's server administration uses it to show a start command.<br>*since 2026-11-29* |

### DBXTUNE_ENABLE_JFR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_ENABLE_JFR`<br>**ADVANCED** |  | A number greater than 0: start the JVM with Java Flight Recorder enabled (then use `jcmd <pid> JFR.start ...`). Only bin/dbxtune.sh (Linux / Unix).<br>*since 2026-12-12* |

### DBXTUNE_HOME

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_HOME` |  | Where DbxTune is installed (the directory with bin/, lib/ and resources/). Set by the start scripts; also read as a -D property.<br>*restart required, since 2015-03-31* |

### DBXTUNE_JAVA_HOME

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_JAVA_HOME` |  | Where the Java to use is installed (its bin/ is put first in the PATH). Default: JAVA_HOME, else the java in the PATH.<br>*restart required, since 2026-12-12* |

### DBXTUNE_JVM_GC_PARAMS

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_JVM_GC_PARAMS`<br>**ADVANCED** |  | Garbage collector switches for the JVM, for example `-XX:+UseG1GC`. Default: none.<br>*restart required, since 2017-10-30* |

### DBXTUNE_JVM_MEMORY_PARAMS

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_JVM_MEMORY_PARAMS` |  | The JVM memory switches for the collector / DbxCentral, for example `-Xmx4096m -Xms64m`. Default: `-Xmx2048m -Xms64m` (dbxtune.bat: `-Xmx4096m -Xms64m`). Can also be stored in the DBXTUNE_JVM_PARAMETER_FILE.<br>*restart required, since 2017-10-30* |

### DBXTUNE_JVM_PARAMETER_FILE

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_JVM_PARAMETER_FILE` |  | A file with JVM parameters (memory and so on) that the start script reads; the GUI can open it for editing. Default: `${HOME}/.dbxtune/.dbxtune_jvm_settings.properties` (SqlWindow: `.sqlw_jvm_settings.properties`).<br>*since 2017-10-30* |

### DBXTUNE_JVM_PARAMS

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_JVM_PARAMS`<br>**ADVANCED** |  | Other JVM switches; replaces the default `-XX:-UseGCOverheadLimit`. Only bin/dbxtune.sh (Linux / Unix).<br>*restart required, since 2026-12-12* |

### DBXTUNE_JVM_SWITCHES

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_JVM_SWITCHES` |  | Extra switches added to the java command line, typically `-Dkey=value` properties, for example `-Dnogui.password.print=true`. Only bin/dbxtune.sh (Linux / Unix); on Windows use the collector switch `-Dkey=value`.<br>*restart required, since 2026-12-12* |

### DBXTUNE_QUIET

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_QUIET`<br>**ADVANCED** |  | `1` or `true`: the launcher does not print its start messages.<br>*since 2026-12-12* |

### DBXTUNE_SAVE_DIR

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_SAVE_DIR` |  | Where the recording databases (H2 files) are saved. Default: `<DBXTUNE_USER_HOME>/data` (DbxCentral: `<DBXTUNE_USER_HOME>/dbxc/data`). Can be used as `${DBXTUNE_SAVE_DIR}` in a JDBC URL.<br>*restart required, since 2015-03-31* |

### DBXTUNE_USER_ENV_FILE

| Property | Default | Description |
|---|---|---|
| `DBXTUNE_USER_ENV_FILE` |  | A file the launcher reads first, to set environment variables for all tools. Default: `${HOME}/.dbxtune/DBXTUNE.env` (Windows: `%USERPROFILE%\.dbxtune\DBXTUNE.env.bat`).<br>*since 2026-12-12* |

### SQLW_CLONE_CONNECT_PROPS

| Property | Default | Description |
|---|---|---|
| `SQLW_CLONE_CONNECT_PROPS`<br>**ADVANCED** |  | SqlWindow: connection properties for a new window that is a clone of another (set when a window is cloned).<br>*since 2013-05-17* |


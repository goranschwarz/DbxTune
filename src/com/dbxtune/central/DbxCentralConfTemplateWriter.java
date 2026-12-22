/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is a family of sub-products *Tune, hence the Dbx
 * Here are some of the tools: AseTune, IqTune, RsTune, RaxTune, HanaTune,
 *          SqlServerTune, PostgresTune, MySqlTune, MariaDbTune, Db2Tune, ...
 *
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.central;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.writers.AlarmWriterToFile;
import com.dbxtune.alarm.writers.AlarmWriterToMail;
import com.dbxtune.central.cleanup.CentralDailyReportSender;
import com.dbxtune.central.cleanup.CentralH2Defrag;
import com.dbxtune.central.cleanup.CentralPcsJdbcCleaner;
import com.dbxtune.central.cleanup.DataDirectoryCleaner;
import com.dbxtune.central.controllers.DbxTuneConfServlet;
import com.dbxtune.central.controllers.OverviewServlet;
import com.dbxtune.central.llm.LlmAdviceLog;
import com.dbxtune.central.llm.LlmClientAbstract;
import com.dbxtune.central.llm.LlmClientBedrock;
import com.dbxtune.central.llm.LlmClientFoundry;
import com.dbxtune.central.llm.LlmClientOpenAi;
import com.dbxtune.central.llm.LlmClientRegistry;
import com.dbxtune.central.llm.LlmClientVertex;
import com.dbxtune.central.llm.LlmServerContextBuilder;
import com.dbxtune.central.mcp.McpController;
import com.dbxtune.central.mcp.McpUsageLog;
import com.dbxtune.central.oauth.EntraIdOAuthProvider;
import com.dbxtune.central.oauth.GoogleOAuthProvider;
import com.dbxtune.central.pcs.CentralPcsWriterHandler;
import com.dbxtune.central.pcs.CentralPersistWriterJdbc;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.DailySummaryReportFactory;
import com.dbxtune.pcs.report.senders.ReportSenderToMail;
import com.dbxtune.utils.MailUtil;
import com.dbxtune.utils.propdoc.PropertyCatalog;

/**
 * Writes the template <code>resources/dbxcentral/scripts/conf/DBX_CENTRAL.conf</code>.
 * <p>
 * The sections, their intro text, the order of the keys and the values the template wants are here (in code).
 * The text above each key (what it means) and its default come from the property dictionary ({@link PropertyCatalog}),
 * so a description is only maintained in one place: at the PROPKEY_ constant.
 * <ul>
 *   <li><code>set(KEY, value)</code>     - an active line: <code>key = value</code></li>
 *   <li><code>example(KEY, value)</code> - a commented line: <code>#key = value</code> (value null = the default)</li>
 * </ul>
 * After writing, the PUBLIC keys of DbxCentral that are not in the file are printed (add them here, or leave them out on purpose).
 * <p>
 * Usage: <code>DbxCentralConfTemplateWriter &lt;out-file&gt;</code> (ant propdoc-templates)
 */
public class DbxCentralConfTemplateWriter
{
	private static final int    WIDTH = 120;
	/** No line break when the rest of the paragraph ends within this many characters after WIDTH (no short tail lines) */
	private static final int    SLACK = 30;
	private static final String TOOL  = "central";

	private final PropertyCatalog _pc = PropertyCatalog.getInstance();
	private final List<String>    _out = new ArrayList<>();
	/** Keys written (to find the ones that are not) */
	private final Set<String>     _written = new LinkedHashSet<>();
	/** A pattern (LLM provider keys, CM alarm cron) is described once: the first time it is used */
	private final Set<String>     _describedPatterns = new TreeSet<>();

	public static void main(String[] args)
	throws Exception
	{
		if (args.length < 1)
		{
			System.out.println("Usage: DbxCentralConfTemplateWriter <out-file>");
			System.exit(1);
		}
		DbxCentralConfTemplateWriter w = new DbxCentralConfTemplateWriter();
		w.writeTemplate();
		Files.write(new File(args[0]).toPath(), (String.join("\n", w._out) + "\n").getBytes(StandardCharsets.UTF_8));
		System.out.println("DbxCentralConfTemplateWriter: " + w._written.size() + " keys written to '" + args[0] + "'.");
		w.printNotWritten();
		System.exit(0);
	}

	//--------------------------------------------------------------------------
	// The template
	//--------------------------------------------------------------------------
	private void writeTemplate()
	{
		section("DBX_CENTRAL.conf",
				"A template or starting point for DBX Central Configuration",
				"Generated from the property dictionary: change the texts at the PROPKEY_ constants, the layout in DbxCentralConfTemplateWriter.");

		section("DbxCentral Web ports",
				" - On Windows the port are at the lower (normal) range.",
				" - On Linux/Unix ordinary users can't start on ports below 1024",
				"   So on Linux use the firewall to redirect from port 80 to 8080",
				"Note: for HTTPS to work files 'cert.pem' and 'key.pem' need to be present in directory ${DBXTUNE_CENTRAL_CONF_DIR}/ssl");
		example(DbxTuneCentral.PROPKEY_WEB_PORT,               "8080");
		example(DbxTuneCentral.PROPKEY_WEB_SSL_PORT,           "8443");
		example(DbxTuneCentral.PROPKEY_WEB_PORT_WINDOWS,       "80");
		example(DbxTuneCentral.PROPKEY_WEB_SSL_PORT_WINDOWS,   "443");
		blank();

		section("Public URL for DBX Central",
				"This can be used if DbxCentral physical hostname is not the same as the PUBLIC name",
				"Possibly if it's behind some Proxy Server or load balancer etc...");
		example(DailySummaryReportAbstract.PROPKEY_DbxCentralPublicBaseUrl, "http://dbxtune.acme.com");
		blank();
		example(DbxTuneCentral.PROPKEY_web_trustedProxies, "10.104.0.20");
		blank();

		section("Hostname or IP that H2 clients use to reach this machine",
				"Not the same as the public URL above, which may be a Proxy Server that only handles HTTP");
		example(OverviewServlet.PROPKEY_h2Hostname, "dbxtune-vm.acme.com");
		blank();

		section("Fallback mail configuration if you don't want to specify it *everywhere*");
		example(MailUtil.FALLBACK_PREFIX + MailUtil.MailConfig.SUFFIX_TO,        "some_name@acme.com");
		example(MailUtil.FALLBACK_PREFIX + MailUtil.MailConfig.SUFFIX_FROM,      "some_name@acme.com");
		example(MailUtil.FALLBACK_PREFIX + MailUtil.MailConfig.SUFFIX_SMTP_HOST, "smtp.acme.com");
		example(MailUtil.FALLBACK_PREFIX + MailUtil.MailConfig.SUFFIX_START_TLS, "true");
		example(MailUtil.FALLBACK_PREFIX + MailUtil.MailConfig.SUFFIX_SMTP_PORT, "587");
		example(MailUtil.FALLBACK_PREFIX + MailUtil.MailConfig.SUFFIX_USERNAME,  "some_name@acme.com");
		example(MailUtil.FALLBACK_PREFIX + MailUtil.MailConfig.SUFFIX_PASSWORD,  "*secret*");
		blank();

		begin("Alarms specific");
		example(AlarmHandler.PROPKEY_WriterClass, "com.dbxtune.alarm.writers.AlarmWriterToFile, com.dbxtune.alarm.writers.AlarmWriterToMail");
		example(AlarmHandler.PROPKEY_enable,      "true");
		text("", "TO FILE");
		example(AlarmWriterToFile.PROPKEY_activeFilename, "${HOME}/.dbxtune/dbxc/log/ALARM.ACTIVE.DbxCentral.txt");
		example(AlarmWriterToFile.PROPKEY_logFilename,    "${HOME}/.dbxtune/dbxc/log/ALARM.LOG.DbxCentral.log");
		text("", "TO MAIL");
		example(AlarmWriterToMail.PROPKEY_from,         "some_name@acme.com");
		example(AlarmWriterToMail.PROPKEY_smtpHostname, "smtp.acme.com");
		example(AlarmWriterToMail.PROPKEY_username,     "some_name@acme.com");
		example(AlarmWriterToMail.PROPKEY_password,     "*secret*");
		example(AlarmWriterToMail.PROPKEY_to,           "some_receiver@acme.com");
		end("Alarms specific");

		begin("DSR -- Daily Summary Report (for DbxCentral Local OS Monitoring)");
		set    (DailySummaryReportFactory.PROPKEY_create,          "true");
		example(DailySummaryReportFactory.PROPKEY_senderClassname, "com.dbxtune.pcs.report.senders.ReportSenderToMail");
		example(CentralDailyReportSender.PROPKEY_start,            null);
		example(CentralDailyReportSender.PROPKEY_cron,             "57 23 * * *");
		text("", "Properties for the Mail sender...");
		set    (ReportSenderToMail.PROPKEY_smtpHostname, "smtp.acme.com");
		set    (ReportSenderToMail.PROPKEY_from,         "dbxtune@acme.com");
		set    (ReportSenderToMail.PROPKEY_to,           "some_name@acme.com");
		example(ReportSenderToMail.PROPKEY_startTls,     "true");
		example(ReportSenderToMail.PROPKEY_smtpPort,     "587");
		example(ReportSenderToMail.PROPKEY_username,     "dbxtune@acme.com");
		example(ReportSenderToMail.PROPKEY_password,     "*secret*");
		end("DSR -- Daily Summary Report (for DbxCentral Local OS Monitoring)");

		begin("PCS - Persistent Counter Storage");
		set    (CentralPcsWriterHandler.PROPKEY_WriterClass,                  "com.dbxtune.central.pcs.CentralPersistWriterJdbc");
		set    (CentralPersistWriterJdbc.PROPKEY_JDBC_DRIVER,                 "org.h2.Driver");
		set    (CentralPersistWriterJdbc.PROPKEY_JDBC_URL,                    "jdbc:h2:file:${DBXTUNE_SAVE_DIR}/DBXTUNE_CENTRAL_DB");
		set    (CentralPersistWriterJdbc.PROPKEY_JDBC_USERNAME,               "sa");
		set    (CentralPersistWriterJdbc.PROPKEY_JDBC_PASSWORD,               "");
		set    (CentralPersistWriterJdbc.PROPKEY_SAVE_SESSION_SAMPLE_DETAILS, "false");
		set    (CentralPersistWriterJdbc.PROPKEY_ALARM_EVENTS_STORE,          "RAISE, CANCEL");
		set    (CentralPcsWriterHandler.PROPKEY_warnQueueSizeThresh,          "2");
		text("", "Special H2 options");
		example(CentralPersistWriterJdbc.PROPKEY_H2_REUSE_SPACE,              "FALSE");
		example(CentralPersistWriterJdbc.PROPKEY_H2_RETENTION_TIME,           "600000");
		end("PCS - Persistent Counter Storage");

		begin("Cleanup");
		sub("H2 Database file cleanup");
		set    (DataDirectoryCleaner.PROPKEY_start,            "true");
		set    (DataDirectoryCleaner.PROPKEY_cron,             "54 23 * * *");
		example(DataDirectoryCleaner.PROPKEY_multiplyFactor,   "2.0");
		set    (DataDirectoryCleaner.PROPKEY_printSpaceInfo,   "true");
		set    (DataDirectoryCleaner.PROPKEY_LOG_FILE_PATTERN, "%d - %-5p - %m%n");
		set    (DataDirectoryCleaner.PROPKEY_dryRun,           "false");
		sub("Central Persistent Counter Store cleanup", "Retention period for saved data");
		set    (CentralPcsJdbcCleaner.PROPKEY_start,            "true");
		set    (CentralPcsJdbcCleaner.PROPKEY_cron,             "30 23 * * 0");
		set    (CentralPcsJdbcCleaner.PROPKEY_keepDays,         "USE_DEFAULT: 427");
		set    (CentralPcsJdbcCleaner.PROPKEY_LOG_FILE_PATTERN, "%d - %-5p - %m%n");
		set    (CentralPcsJdbcCleaner.PROPKEY_dryRun,           "false");
		sub("Cleanup/reuse space in DbxCentral H2 database");
		example(CentralH2Defrag.PROPKEY_start, null);
		example(CentralH2Defrag.PROPKEY_cron, "0 4 * * *");
		end("Cleanup");

		section("Max size for H2 historical recordings",
				"If DbxCentral and the DbxTune collectors are co-located on the same host, and we want to specify how many GB the DbxTune recordings can use",
				"Default algorithm for deleting old recordings are:",
				" - when we start to run out of space, then delete oldest recordings. (we need to have space for 2 days of recordings)");
		example(DataDirectoryCleaner.PROPKEY_maxHistoricalSpaceUsageInGb, "500");
		example(DataDirectoryCleaner.PROPKEY_maxHistoricalSpaceUsageInPct, null);
		blank();

		begin("Local OS Monitoring of DbxCentral host",
				"info: entry '!* 0 * * *' means: Alarms is NOT allowed 'at 0 hour'.",
				"note: at midnight we start Daily Summary Reports, and compression of H2 databases (so here we WILL have a higher load than normal)");
		example("CmOsUptime.alarm.system.enabled.adjLoadAverage_1Min.timeRange.cron",  "!* 0 * * *");
		example("CmOsUptime.alarm.system.enabled.adjLoadAverage_5Min.timeRange.cron",  "!* 0 * * *");
		example("CmOsUptime.alarm.system.enabled.adjLoadAverage_15Min.timeRange.cron", "!* 0 * * *");
		example("CmOsVmstat.alarm.system.enabled.swappInOut.timeRange.cron",           "!* 0 * * *");
		example("CmOsMeminfo.alarm.system.enabled.swapping.timeRange.cron",            "!* 0 * * *");
		end("Local OS Monitoring of DbxCentral host");

		begin("Mandatory Login",
				"  When enabled, ALL unauthenticated requests are blocked (except the built-in",
				"  whitelist: login page, OAuth flows, /api/healthcheck, /api/pcs/receiver, etc.)");
		example(DbxTuneCentral.PROPKEY_login_mandatory,                 "false");
		example(DbxTuneCentral.PROPKEY_login_whitelist_extra,           "/my/custom/api");
		example(DbxTuneCentral.PROPKEY_login_newAccount_notifyEmail,    "some_mail@acme.com");
		example(DbxTuneCentral.PROPKEY_login_newAccount_requireApproval, "-1");
		example(DbxTuneConfServlet.PROPKEY_showSecretsToAdmin,          "true");
		end("Mandatory Login");

		begin("Admin tools in the web UI");
		example(DbxTuneCentral.PROPKEY_admin_h2Console_enabled,              null);
		example(DbxTuneCentral.PROPKEY_admin_sqlQueryTool_enabled,           null);
		example(DbxTuneCentral.PROPKEY_admin_sqlQueryTool_disabledServers,   null);
		example(OverviewServlet.PROPKEY_enableDownloadRecordings,            null);
		end("Admin tools in the web UI");

		begin("OAuth2 / External Login Providers",
				"Uncomment and fill in to enable each provider.",
				"The redirect URI registered in the provider's app must be:",
				"  https://<your-host>/oauth/callback");
		sub("Microsoft Entra ID (Azure AD)",
				"1. Azure portal -> App registrations -> New registration",
				"2. Redirect URI: https://<your-host>/oauth/callback",
				"3. Certificates & secrets -> New client secret",
				"4. API permissions: openid, email, profile (delegated, Microsoft Graph)");
		example(EntraIdOAuthProvider.PROPKEY_ENABLED,       "true");
		example(EntraIdOAuthProvider.PROPKEY_CLIENT_ID,     "<Application (client) ID>");
		example(EntraIdOAuthProvider.PROPKEY_CLIENT_SECRET, "<Client secret value>");
		example(EntraIdOAuthProvider.PROPKEY_TENANT_ID,     "<Directory (tenant) ID>   # or \"common\" for multi-tenant");
		sub("Google",
				"1. Google Cloud Console -> APIs & Services -> Credentials -> Create OAuth 2.0 client ID",
				"2. Authorized redirect URI: https://<your-host>/oauth/callback",
				"3. OAuth consent screen: add scopes email and profile");
		example(GoogleOAuthProvider.PROPKEY_ENABLED,       "true");
		example(GoogleOAuthProvider.PROPKEY_CLIENT_ID,     "<OAuth 2.0 Client ID>");
		example(GoogleOAuthProvider.PROPKEY_CLIENT_SECRET, "<OAuth 2.0 Client Secret>");
		end("OAuth2 / External Login Providers");

		writeLlmSection();

		begin("MCP - Model Context Protocol Server",
				"  Allows AI assistants (Claude, Cursor, etc.) to connect to DbxCentral and analyze",
				"  database performance data via natural language.",
				"  Supports MCP v2 (2026-07-28, stateless Streamable HTTP) with dual-era v1 fallback.",
				"",
				"  Client config (e.g. Claude Desktop claude_desktop_config.json):",
				"  {",
				"    \"mcpServers\": {",
				"      \"dbxcentral\": {",
				"        \"url\": \"http://your-host:8080/mcp\",",
				"        \"headers\": { \"Authorization\": \"Bearer your-secret-token\" }",
				"      }",
				"    }",
				"  }",
				"",
				"  Or without a token in the client: clients with OAuth (Claude Code, Cursor, VS Code, Codex, ...)",
				"  log in with a DbxCentral user in the browser, and get a token of their own (Admin -> Users: revoke).",
				"",
				"  Available MCP tools:",
				"    list_servers, list_metrics, get_metric_data, get_performance_summary,",
				"    get_wait_stats, get_blocking_info, get_top_queries, get_active_statements,",
				"    get_memory_analysis, get_io_analysis, get_tempdb_usage,",
				"    get_active_alarms, get_alarm_history, get_dbms_config (if enabled below)");
		set    (McpController.PROPKEY_enabled,           "false");
		example(McpController.PROPKEY_apiToken,          "your-secret-token-here");
		set    (McpController.PROPKEY_allowAnonymous,    "false");
		set    (McpController.PROPKEY_allowedHosts,      "127.0.0.1");
		set    (McpController.PROPKEY_maxTimeRangeHours, "168");
		set    (McpController.PROPKEY_exposeDbmsConfig,  "false");
		set    (McpController.PROPKEY_oauthTokenDays,    "90");
		example(McpController.PROPKEY_oauthAllowedRedirectUris, "https://antigravity.google/oauth-callback");
		set    (McpController.PROPKEY_sseNotifications,  "false");
		set    (McpUsageLog.PROPKEY_enabled,         "true");
		set    (McpUsageLog.PROPKEY_keepDays,        "90");
		end("MCP - Model Context Protocol Server");
	}

	/** The LLM section: the general settings, then the providers (their keys are patterns: described once) */
	private void writeLlmSection()
	{
		begin("LLM - SQL Optimization Advice",
				"  Lets the Daily Summary Report, the Active Statements web dialog, and the",
				"  Showplan viewer send a SQL statement (plus its DDL/index/stats and,",
				"  where available, its execution plan) to an LLM and show back an",
				"  optimization suggestion. Configure at least one provider below.",
				"",
				"  API keys (and the other passwords and tokens) can be stored encrypted",
				"  instead of in plain text: edit the file in DbxCentral (Admin, Config",
				"  Files) and press 'Encrypt secrets', or answer 'Encrypt them and save'.",
				"  The value is then \"encrypted:...\". Encrypted = hidden, not secure:",
				"  the file's permissions are the real protection.");
		example(LlmClientRegistry.PROPKEY_ENABLED,          "false");
		example(LlmClientRegistry.PROPKEY_DEFAULT_PROVIDER, "claude");
		example(LlmClientRegistry.PROPKEY_DEFAULT_MODEL,    "claude-opus-5-5");
		example(LlmClientRegistry.PROPKEY_ALLOW_ANONYMOUS,  "false");
		example(LlmServerContextBuilder.PROPKEY_ENABLED,    "true");
		example(LlmAdviceLog.PROPKEY_save,                  "true");
		example(LlmAdviceLog.PROPKEY_keepDays,              "90");

		sub("Models and model settings - the same for every provider",
				"'model' is a comma separated list: all are offered in the dropdown, the first is the provider's default",
				"(unless 'DbxCentral.llm.model.default' names another one).",
				"    DbxCentral.llm.claude.model=claude-opus-5-5, claude-sonnet-5-5",
				"",
				"A name in the list is the model id, unless '<provider>.<name>.model' is set: then the name is your own",
				"short name (letters, digits, - and _) and that setting holds the model id. That way a model can get its own",
				"settings, and the same model can be offered more than once with different settings:",
				"    DbxCentral.llm.claude.model=opus, opus-max, claude-sonnet-5-5",
				"    DbxCentral.llm.claude.opus.model=claude-opus-5-5",
				"    DbxCentral.llm.claude.opus.label=Opus 5.5 (high effort)",
				"    DbxCentral.llm.claude.opus.extraBody={\"output_config\":{\"effort\":\"high\"}}",
				"",
				"Settings for a model: 'DbxCentral.llm.<provider>.<name>.<setting>'. The same settings WITHOUT the name",
				"('DbxCentral.llm.<provider>.<setting>') apply to all models of the provider (a model's own setting wins).",
				"Every provider also has 'displayName' (the dropdown group) and 'url' (replaces the endpoint: a company",
				"gateway or proxy, or a private endpoint: AWS VPC endpoint, GCP Private Service Connect, Azure Private Link).",
				"Settings are read on every request: a change needs no restart.");
		for (String part : new String[] { LlmClientAbstract.PROPKEY_PART_label, LlmClientAbstract.PROPKEY_PART_extraBody, LlmClientAbstract.PROPKEY_PART_extraHeaders,
		                                  LlmClientAbstract.PROPKEY_PART_maxTokens, LlmClientAbstract.PROPKEY_PART_timeout, LlmClientAbstract.PROPKEY_PART_stream,
		                                  LlmClientAbstract.PROPKEY_PART_format })
			describeOnly(llm("<PROVIDER>", "<MODEL>", part), "DbxCentral.llm.<provider>.<name>." + part);

		sub("Claude (Anthropic)", "Get an API key at https://console.anthropic.com/");
		example(llm("claude", LlmClientAbstract.PROPKEY_PART_apiKey), "<Anthropic API key>");
		example(llm("claude", LlmClientAbstract.PROPKEY_PART_model),  "claude-opus-5-5, claude-sonnet-5-5");
		example(llm("claude", LlmClientAbstract.PROPKEY_PART_url),    "https://api.anthropic.com");

		sub("ChatGPT (OpenAI) - and every server with the same API: company LLM gateways (LiteLLM, ...),",
				"Azure OpenAI (v1 API), vLLM, LM Studio, Mistral, DeepSeek, Groq, OpenRouter, ...",
				"Get an API key at https://platform.openai.com/");
		example(llm("openai", LlmClientAbstract.PROPKEY_PART_apiKey),    "<OpenAI API key>");
		example(llm("openai", LlmClientAbstract.PROPKEY_PART_model),     "gpt-4o");
		example(llm("openai", LlmClientAbstract.PROPKEY_PART_url),       "https://api.openai.com/v1");
		example(llm("openai", LlmClientOpenAi.PROPKEY_PART_authHeader),  "Authorization");
		example(llm("openai", LlmClientAbstract.PROPKEY_PART_extraBody), "{\"response_format\":null}");

		sub("Gemini (Google AI Studio)", "Get an API key at https://aistudio.google.com/");
		example(llm("gemini", LlmClientAbstract.PROPKEY_PART_apiKey), "<Google AI Studio API key>");
		example(llm("gemini", LlmClientAbstract.PROPKEY_PART_model),  "gemini-2.0-flash");

		sub("Google Cloud: Vertex AI / Model Garden - Claude and Gemini models, billed to your GCP project",
				"Needs the Agent Platform API enabled, the models enabled in Model Garden, and the IAM role",
				"'Agent Platform User' (roles/aiplatform.user) for the identity below.");
		example(llm("vertex", LlmClientVertex.PROPKEY_PART_projectId),         "<GCP project id>");
		example(llm("vertex", LlmClientAbstract.PROPKEY_PART_region),          "global");
		example(llm("vertex", LlmClientVertex.PROPKEY_PART_credentialsFile),   "/path/to/credentials.json");
		example(llm("vertex", LlmClientVertex.PROPKEY_PART_claudeWorkspaceId), "<workspace id>");
		text("", "Example: Claude Opus 5.5 twice in the dropdown, with different 'effort' (own short names + '.model' = the model id;",
				"'extraBody' is merged into the request; thinking tokens count against 'maxTokens', so raise it for 'max')");
		example(llm("vertex", LlmClientAbstract.PROPKEY_PART_model), "opus-high, opus-max, claude-sonnet-5-5, gemini-2.5-pro");
		for (String[] m : new String[][] { { "opus-high", "high", "64000", "1200" }, { "opus-max", "max", "128000", "2400" } })
		{
			blank();
			example(llm("vertex", m[0], LlmClientAbstract.PROPKEY_PART_model),     "claude-opus-5-5");
			example(llm("vertex", m[0], LlmClientAbstract.PROPKEY_PART_label),     "Claude Opus 5.5 (" + m[1] + " effort)");
			example(llm("vertex", m[0], LlmClientAbstract.PROPKEY_PART_maxTokens), m[2]);
			example(llm("vertex", m[0], LlmClientAbstract.PROPKEY_PART_timeout),   m[3]);
			example(llm("vertex", m[0], LlmClientAbstract.PROPKEY_PART_extraBody), "{\"output_config\":{\"effort\":\"" + m[1] + "\"}}");
		}

		sub("Amazon Bedrock - anthropic.* = Claude (Messages API), any other model id = the Converse API (inference",
				"profiles like global.anthropic.claude-opus-4-6-v1, meta.*, amazon.nova-*, ARNs, ...)");
		example(llm("bedrock", LlmClientAbstract.PROPKEY_PART_region), "us-east-1");
		example(llm("bedrock", LlmClientAbstract.PROPKEY_PART_model),  "anthropic.claude-opus-5-5, anthropic.claude-sonnet-5-5");
		example(llm("bedrock", LlmClientBedrock.PROPKEY_PART_profile), "<AWS profile name>");
		example(llm("bedrock", LlmClientAbstract.PROPKEY_PART_apiKey), "<Bedrock API key>");

		sub("Microsoft Foundry (Azure) - Claude deployments, billed through the Azure Marketplace",
				"(other Azure models: use the 'openai' type with the Azure OpenAI v1 URL)");
		example(llm("foundry", LlmClientFoundry.PROPKEY_PART_resource),      "<Foundry resource name>");
		example(llm("foundry", LlmClientAbstract.PROPKEY_PART_url),          "https://<resource>.services.ai.azure.com/anthropic");
		example(llm("foundry", LlmClientAbstract.PROPKEY_PART_model),        "claude-opus-5-5");
		example(llm("foundry", LlmClientAbstract.PROPKEY_PART_apiKey),       "<Foundry API key>");
		example(llm("foundry", LlmClientFoundry.PROPKEY_PART_tenantId),      "<tenant id>");
		example(llm("foundry", LlmClientFoundry.PROPKEY_PART_clientId),      "<client id>");
		example(llm("foundry", LlmClientFoundry.PROPKEY_PART_clientSecret),  "<client secret>");
		example(llm("foundry", LlmClientFoundry.PROPKEY_PART_authorityHost), "https://login.microsoftonline.com");

		sub("Ollama (local) - no API key needed, useful if you don't want SQL/DDL",
				"text leaving your network. Requires Ollama running with a model pulled.");
		example(llm("ollama", LlmClientAbstract.PROPKEY_PART_url),   "http://localhost:11434");
		example(llm("ollama", LlmClientAbstract.PROPKEY_PART_model), "llama3");

		sub("Extra providers: more providers of one of the types above, for services that speak the same API",
				"(Mistral, DeepSeek, Groq, OpenRouter, a company gateway, a second Azure resource, ...).",
				"A comma separated list of names of your own; each is configured like the type it is, under its own name.");
		example(LlmClientRegistry.PROPKEY_EXTRA_PROVIDERS, "mistral");
		example(llm("mistral", LlmClientAbstract.PROPKEY_PART_type),        "openai");
		example(llm("mistral", LlmClientAbstract.PROPKEY_PART_displayName), "Mistral");
		example(llm("mistral", LlmClientAbstract.PROPKEY_PART_url),         "https://api.mistral.ai/v1");
		example(llm("mistral", LlmClientAbstract.PROPKEY_PART_apiKey),      "<Mistral API key>");
		example(llm("mistral", LlmClientAbstract.PROPKEY_PART_model),       "mistral-large-latest");
		end("LLM - SQL Optimization Advice");
	}

	private static String llm(String provider, String part)
	{
		return LlmClientAbstract.PROPKEY_PREFIX + provider + "." + part;
	}

	private static String llm(String provider, String model, String part)
	{
		return LlmClientAbstract.PROPKEY_PREFIX + provider + "." + model + "." + part;
	}

	//--------------------------------------------------------------------------
	// Layout helpers
	//--------------------------------------------------------------------------
	private static final String EQ_LINE   = "##=====================================================";
	private static final String DASH_LINE = "##-----------------------------------------------------";

	/** A block: ##===, the title and intro lines, ##=== */
	private void section(String title, String... intro)
	{
		emptyLines(2);
		_out.add(EQ_LINE);
		_out.add("## " + title);
		for (String s : intro)
			_out.add(s.isEmpty() ? "##" : "## " + s);
		_out.add(EQ_LINE);
	}

	/** A BEGIN block (closed with {@link #end(String)}) */
	private void begin(String title, String... intro)
	{
		emptyLines(2);
		_out.add(EQ_LINE);
		_out.add("## BEGIN: " + title);
		for (String s : intro)
			_out.add(s.isEmpty() ? "##" : "## " + s);
		_out.add(DASH_LINE);
	}

	private void end(String title)
	{
		_out.add(DASH_LINE);
		_out.add("## END: " + title);
		_out.add(EQ_LINE);
	}

	/** At least this many empty lines at the end (none at the start of the file) */
	private void emptyLines(int count)
	{
		if (_out.isEmpty())
			return;
		int have = 0;
		for (int i = _out.size() - 1; i >= 0 && _out.get(i).isEmpty(); i--)
			have++;
		for (int i = have; i < count; i++)
			_out.add("");
	}

	/** A sub header inside a BEGIN block */
	private void sub(String title, String... intro)
	{
		_out.add("");
		_out.add(DASH_LINE);
		_out.add("## " + title);
		for (String s : intro)
			_out.add(s.isEmpty() ? "##" : "## " + s);
		_out.add(DASH_LINE);
	}

	/** Free comment lines ("" = an empty line, without ##) */
	private void text(String... lines)
	{
		for (String s : lines)
			_out.add(s.isEmpty() ? "" : "## " + s);
	}

	private void blank()
	{
		_out.add("");
	}

	/** An active line: <code>key = value</code>, with its description above */
	private void set(String key, String value)
	{
		describe(key);
		_out.add(key + " = " + value);
		_written.add(key);
	}

	/** A commented line: <code>#key = value</code> (null = the dictionary's default), with its description above */
	private void example(String key, String value)
	{
		PropertyCatalog.Entry e = describe(key);
		if (value == null)
			value = (e != null && e.defaultValue != null) ? e.defaultValue : "";
		_out.add("#" + key + " = " + value);
		_written.add(key);
	}

	/** Only the description of a key (a pattern): no key line */
	private void describeOnly(String key, String shownAs)
	{
		PropertyCatalog.Entry e = _pc.lookupAnyLevel(key, TOOL);
		if (e == null || e.desc == null)
			return;
		_out.add("");
		wrap(shownAs + ": " + e.desc, defaultNote(e));
		if (e.isPattern())
			_describedPatterns.add(e.key);
	}

	/**
	 * The description from the dictionary, as ## lines, with "[default: x unit]" (a blank line before it).
	 * A pattern entry is only described the first time.
	 */
	private PropertyCatalog.Entry describe(String key)
	{
		PropertyCatalog.Entry e = _pc.lookupAnyLevel(key, TOOL);
		if (e == null || e.undocumented || e.desc == null || e.desc.isEmpty())
		{
			_out.add("");
			return e;
		}
		if (e.isPattern() && ! _describedPatterns.add(e.key))
			return e;

		_out.add("");
		wrap(e.desc, defaultNote(e));
		return e;
	}

	private static String defaultNote(PropertyCatalog.Entry e)
	{
		if (e.defaultValue == null || e.defaultValue.isEmpty() || e.sensitive)
			return "";
		return "[default: " + e.defaultValue + (e.unit != null && ! e.unit.isEmpty() ? " " + e.unit : "") + "]";
	}

	/**
	 * Word wrap at WIDTH, each line prefixed with "## " (a newline in the text is kept), but no break when the rest of the
	 * paragraph ends within SLACK characters after WIDTH. The note (the default) is on a line of its own.
	 */
	private void wrap(String text, String note)
	{
		for (String para : text.split("\n"))
		{
			String[] words = para.trim().split(" +");
			StringBuilder line = new StringBuilder("##");
			for (int w = 0; w < words.length; w++)
			{
				String word = words[w];
				if (line.length() > 2 && line.length() + 1 + word.length() > WIDTH)
				{
					int restLen = String.join(" ", Arrays.copyOfRange(words, w, words.length)).length();
					if (line.length() + 1 + restLen > WIDTH + SLACK)
					{
						_out.add(line.toString());
						line = new StringBuilder("##");
					}
				}
				line.append(' ').append(word);
			}
			_out.add(line.toString());
		}
		if ( ! note.isEmpty() )
			_out.add("## " + note);
	}

	/** DbxCentral's PUBLIC keys that the template does not have (printed: add them above, or leave them out on purpose) */
	private void printNotWritten()
	{
		Set<String> missing = new TreeSet<>();
		for (PropertyCatalog.Entry e : _pc.getAll())
		{
			if (e.isPattern() || e.undocumented || ! "PUBLIC".equals(e.level) || ! e.tools.contains(TOOL) || _written.contains(e.key))
				continue;
			// Environment variables, and the keys of user defined action/chart files (*.ud.*.props) do not belong here
			if ( ! "PROPERTY".equals(e.kind) || (e.src != null && e.src.contains(".controllers.ud.")) )
				continue;
			missing.add(e.key + "    (" + e.src + ")");
		}
		if (missing.isEmpty())
			return;
		System.out.println("DbxCentral PUBLIC keys that are NOT in the template (" + missing.size() + "):");
		for (String m : missing)
			System.out.println("    " + m);
	}
}

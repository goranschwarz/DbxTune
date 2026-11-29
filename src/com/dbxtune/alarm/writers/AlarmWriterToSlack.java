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
package com.dbxtune.alarm.writers;

import java.io.IOException;
import java.io.StringWriter;
import java.lang.invoke.MethodHandles;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.central.DbxTuneCentral;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CmSettingsHelper.TemplateInputValidator;
import com.dbxtune.cm.CmSettingsHelper.JsonInputValidator;
import com.dbxtune.cm.CmSettingsHelper.Type;
import com.dbxtune.cm.CmSettingsHelper.UrlInputValidator;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.HttpUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonWriter;

public class AlarmWriterToSlack
extends AlarmWriterAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	public boolean isCallReRaiseEnabled()
	{
		return _isReRaiseEnabled;
	}

	@Override
	public void raise(AlarmEvent alarmEvent)
	{
		sendMessage(ACTION_RAISE, alarmEvent);
	}

	@Override
	public void reRaise(AlarmEvent alarmEvent)
	{
		sendMessage(ACTION_RE_RAISE, alarmEvent);
	}

	@Override
	public void cancel(AlarmEvent alarmEvent)
	{
		sendMessage(ACTION_CANCEL, alarmEvent);
	}

//	/** 
//	 * take the keyVal <code>"Accept: application/json"</code><br> and parse into <code>key="Accept", val="application/json"</code> 
//	 * @throws exception if it can't find any ':' char in the keyVal string 
//	 */
//	private void addHeader(HttpURLConnection conn, String keyVal)
//	throws Exception
//	{
//		if (StringUtil.isNullOrBlank(keyVal))
//			return;
//
//		int firstColonPos = keyVal.indexOf(':');
//		if (firstColonPos == -1)
//			throw new Exception("Problem parsing the value '"+keyVal+"', can't find any ':' in it.");
//		
//		String key = keyVal.substring(0, firstColonPos);
//		String val = keyVal.substring(firstColonPos+1).trim();
//
//		conn.addRequestProperty(key, val);
//	}

	/** true: the template is a whole Slack message in JSON (Block Kit). false: a text message, sent as {"text": ...} */
	static boolean isJsonTemplate(String template)
	{
		return template != null && template.trim().startsWith("{");
	}

	/** Slack text: escape &amp; &lt; &gt; (Slack's own markup), then cut to 'maxLen' (Slack: max 3000 chars in a text block), then JSON escape */
	private static String slackJsonText(String value, int maxLen)
	{
		String str = StringUtil.nullToValue(value, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		if (str.length() > maxLen)
			str = str.substring(0, maxLen) + "\n... (cut, " + str.length() + " chars)";
		return TemplateJson.esc(str);
	}

	/**
	 * Render a JSON (Block Kit) template. Every standard variable is made Slack + JSON safe by the translation map,
	 * and the values the default template needs are prepared here (color, icon, texts cut to Slack's limits, link URLs),
	 * so the template never has to cut or escape anything itself. An unescaped quote would make Slack reject the message, and the alarm is lost.
	 */
	private String createSlackJsonMessage(String template, String action, AlarmEvent alarmEvent, List<AlarmEvent> activeAlarmList, String summaryText, String dbxCentralBaseUrl)
	{
		Map<String, String> tr = new LinkedHashMap<>();
		tr.put("&", "&amp;");
		tr.put("<", "&lt;");
		tr.put(">", "&gt;");
		tr.putAll(TemplateJson.createTranslationMap());

		boolean isCancel = ACTION_CANCEL.equals(action);
		String  severity = StringUtil.nullToValue("" + alarmEvent.getSeverity(), "");
		String  color = isCancel ? "#198754" : "ERROR".equals(severity) ? "#dc3545" : "WARNING".equals(severity) ? "#e8710a" : "#0d6efd";
		String  icon  = isCancel ? ":white_check_mark:" : "ERROR".equals(severity) ? ":red_circle:" : "WARNING".equals(severity) ? ":large_orange_circle:" : ":large_blue_circle:";

		String periodUrl   = StringUtil.nullToValue(alarmEvent.getDbxCentralUrl(), "").replace(" ", "%20"); // Slack rejects a button URL with spaces
		String settingsUrl = StringUtil.hasValue(dbxCentralBaseUrl)
				? dbxCentralBaseUrl + "/config.html?srvName=" + java.net.URLEncoder.encode(StringUtil.nullToValue(alarmEvent.getServiceName(), ""), java.nio.charset.StandardCharsets.UTF_8)
				                    + "&cm=" + java.net.URLEncoder.encode(StringUtil.nullToValue(alarmEvent.getServiceInfo(), ""), java.nio.charset.StandardCharsets.UTF_8)
				: "";
		String fallback = (isCancel ? "[RESOLVED] " : "[" + severity + "] " + action + ": ") + alarmEvent.getServiceName() + " - " + alarmEvent.getAlarmClassAbriviated()
				+ (StringUtil.hasValue(alarmEvent.getExtraInfo() + "") && alarmEvent.getExtraInfo() != null ? " - " + alarmEvent.getExtraInfo() : "");
		String activeCount = alarmEvent.getActiveAlarmCount() < 0 ? "-" : "" + alarmEvent.getActiveAlarmCount();

		Map<String, Object> extra = new LinkedHashMap<>();
		extra.put("slackColor"            , color);
		extra.put("slackIcon"             , icon);
		extra.put("slackBadge"            , isCancel ? "RESOLVED" : severity);
		extra.put("slackFallback"         , slackJsonText(fallback, 300));
		extra.put("slackDescription"      , slackJsonText(alarmEvent.getDescription()      , 2900));
		extra.put("slackCancelDescription", slackJsonText(alarmEvent.getCancelDescription(), 2900));
		extra.put("slackDetails"          , slackJsonText(alarmEvent.getExtendedDescription(), 2800));
		extra.put("slackActiveSummary"    , slackJsonText(summaryText, 2800));
		extra.put("slackObject"           , slackJsonText(alarmEvent.getExtraInfo() == null ? "-" : "" + alarmEvent.getExtraInfo(), 500));
		extra.put("slackActiveCount"      , activeCount);
		extra.put("slackPeriodUrl"        , TemplateJson.esc(periodUrl));
		extra.put("slackSettingsUrl"      , TemplateJson.esc(settingsUrl));
		extra.put("hasCancelDescription"  , StringUtil.hasValue(alarmEvent.getCancelDescription()));
		extra.put("hasDetails"            , StringUtil.hasValue(alarmEvent.getExtendedDescription()));
		extra.put("hasActiveSummary"      , StringUtil.hasValue(summaryText));
		extra.put("hasPeriodUrl"          , periodUrl.startsWith("http"));
		extra.put("hasSettingsUrl"        , settingsUrl.startsWith("http"));

		return WriterUtils.createMessageFromTemplate(action, alarmEvent, activeAlarmList, template, true, tr, dbxCentralBaseUrl, null, null, extra);
	}

	/** The Template Editor's preview: a JSON template is rendered exactly like a real message, and must be valid JSON */
	@Override
	public String createTemplatePreview(String propKey, String template, String action, AlarmEvent exampleEvent, List<AlarmEvent> exampleAlarms, Configuration conf)
	throws Exception
	{
		if ( ! PROPKEY_msgTemplate.equals(propKey) || ! isJsonTemplate(template) )
			return super.createTemplatePreview(propKey, template, action, exampleEvent, exampleAlarms, conf);

		ActiveAlarmSummary.Result exampleSummary = ActiveAlarmSummary.createExampleResult(exampleAlarms);
		String summaryText = ActiveAlarmSummary.toText(exampleSummary, DEFAULT_summaryGroup, DEFAULT_summaryMaxRows, true);
		String json = createSlackJsonMessage(template, action, exampleEvent, exampleAlarms, summaryText, "http://DUMMY-dbxtune:" + DbxTuneCentral.getWebHttpPort());
		JsonParser.parseString(json); // throws if the template does not produce valid JSON
		return json;
	}

	private String createSlackJsonContent(String msg)
	{
		try
		{
			StringWriter sw = new StringWriter();
			JsonWriter w = new JsonWriter(sw);

			w.beginObject();

			w.name("text").value(msg);

			w.name("mrkdwn").value(true);
			
			// If we have got any "attachements" write the "raw" JSON String
			if (StringUtil.hasValue(_slackAttachments))
			{
				w.name("attachments");
				w.jsonValue(_slackAttachments);
			}
			
//			w.name("alarmEvent");
//			w.beginObject();
//				w.name("alarmClass")  .value("${alarmClass}");
//				w.name("serviceType") .value("${serviceType}");
//				w.name("serviceName") .value("${serviceName}");
//				w.name("serviceInfo") .value("${serviceInfo}");
//				w.name("extraInfo")   .value("${extraInfo}");
//				w.name("category")    .value("${category}");
//				w.name("severity")    .value("${severity}");
//				w.name("state")       .value("${state}");
//				w.name("data")        .value("${data}");
//				w.name("description") .value("${description}");
//			w.endObject();

			w.endObject();

			w.close();
			return sw.toString();
		}
		catch(IOException ex)
		{
			ex.toString();
			return "" + ex;
		}
	}
	
	/**
	 * Here is where the send happens
	 * @param action
	 * @param alarmEvent
	 */
	/**
	 * Render the Slack message text from its template.
	 * <p>
	 * The Active Alarms Summary is fetched ONCE here and handed to the template as
	 * <code>${activeAlarmsSummaryText}</code>, so the template decides where it goes.
	 */
	String createSlackTextMessage(String action, AlarmEvent alarmEvent)
	{
		// A JSON template (Block Kit, the default) is the whole message, see createSlackJsonMessage()
		if (isJsonTemplate(_msgTemplate))
		{
			ActiveAlarmSummary.Result summary = getActiveAlarmSummary(action, alarmEvent);
			String summaryText = ActiveAlarmSummary.toText(summary, getActiveAlarmSummaryGroup(), getActiveAlarmSummaryMaxRows(), true);
			return createSlackJsonMessage(_msgTemplate, action, alarmEvent, WriterUtils.getActiveAlarmList(), summaryText, getDbxCentralUrl());
		}

		// Slack do not like some chars, so we need to translate
		Map<String, String> translationMap = new HashMap<>();
		translationMap.put("&", "&amp;");
		translationMap.put("<", "&lt;");
		translationMap.put(">", "&gt;");

		// NOTE: the summary has to go through the same translationMap as everything else,
		//       otherwise a server name or extraInfo holding & < > would break the message.
		//       It is put in the template model directly, so it does NOT get escaped for us.
		ActiveAlarmSummary.Result summary = getActiveAlarmSummary(action, alarmEvent);
		String summaryText = ActiveAlarmSummary.toText(summary, getActiveAlarmSummaryGroup(), getActiveAlarmSummaryMaxRows(), true);
		summaryText = StringUtil.toStr(summaryText, translationMap);

		// replace variables in the template with runtime variables
		return WriterUtils.createMessageFromTemplate(action, alarmEvent, WriterUtils.getActiveAlarmList(), _msgTemplate, true, translationMap, null, null, summaryText);
	}

	private void sendMessage(String action, AlarmEvent alarmEvent)
	{
		String slackTextMessage = createSlackTextMessage(action, alarmEvent);
		String jsonMessage      = isJsonTemplate(_msgTemplate) ? slackTextMessage : createSlackJsonContent(slackTextMessage); // a JSON template is the whole message

//System.out.println("SEND-JSON-SLACK-Message: " + jsonMessage);
		if (_logger.isDebugEnabled())
			_logger.debug("SEND-JSON-SLACK-Message: " + jsonMessage);

		try
		{
			HttpRequest request = HttpRequest.newBuilder()
					.uri(URI.create(_url))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(jsonMessage))
					.build();

			HttpResponse<String> response = _httpClient.send(request, HttpResponse.BodyHandlers.ofString());

			// Check responce
			int responceCode = response.statusCode();
			if ( responceCode >= 203) // see 'https://httpstatuses.com/' for http codes... or at the bottom of this source code
			{
				throw new Exception("Failed : HTTP error code : " + responceCode);
			}
			else
			{
				_logger.info("Responce code " + responceCode + " (" + HttpUtils.httpResponceCodeToText(responceCode) + "). From URL '" + _url + "'. Sent JSON content: " + jsonMessage);
			}

			// Read responce and print the output...
			for (String output : response.body().split("\n"))
			{
				_logger.info("Responce from server: " + output);
				_logger.debug("Responce from server: " + output);
			}
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			_logger.error("Problems sending REST call to '" + _url + "'. Caught: " + ex, ex);
		}
		catch (Exception ex)
		{
			_logger.error("Problems sending REST call to '" + _url + "'. Caught: " + ex , ex);
		}
	}
	
	@Override
	public String getDescription()
	{
		return "Write Alarms Messages to a Slack Channel (done via: Slack Webhooks)";
	}

	@Override
	public List<CmSettingsHelper> getAvailableSettings()
	{
		ArrayList<CmSettingsHelper> list = new ArrayList<>();
		
		Configuration conf = Configuration.getCombinedConfiguration();

		list.add( new CmSettingsHelper("URL",           Type.MANDATORY, PROPKEY_url,              String .class, conf.getProperty       (PROPKEY_url,              DEFAULT_url),              DEFAULT_url,              "<html>URL to use when issuing the HTTP POST request, typically 'https://hooks.slack.com/services/T00000000/B00000000/XXXXXXXXXXXXXXXXXXXXXXXX'<br>Setting this up in Slack: https://api.slack.com/incoming-webhooks</html>", new UrlInputValidator()));
		// Active Alarms Summary: the settings live in AlarmWriterAbstract, so every writer shares them.
		// Put ${activeAlarmsSummaryText} in the msg-template below to place it.
		list.addAll( getActiveAlarmSummarySettings() );

		list.add( new CmSettingsHelper("msg-template",  Type.MANDATORY, PROPKEY_msgTemplate,      String .class, conf.getProperty       (PROPKEY_msgTemplate,      DEFAULT_msgTemplate),      DEFAULT_msgTemplate,      "Message Template to send to Slack. Note: all ${somValue} will be replaced with runtime values.", new TemplateInputValidator(this)));
		list.add( new CmSettingsHelper("isReRaiseEnabled",              PROPKEY_isReRaiseEnabled, Boolean.class, conf.getBooleanProperty(PROPKEY_isReRaiseEnabled, DEFAULT_isReRaiseEnabled), DEFAULT_isReRaiseEnabled, "If the Alarm Hander should send an event every time it receives an event. or if it should just be called on RAISE and CANCEL"));
//		list.add( new CmSettingsHelper("slack-attachments",             PROPKEY_slackAttachments, String .class, conf.getProperty       (PROPKEY_slackAttachments, DEFAULT_slackAttachments), DEFAULT_slackAttachments, "<html>If you want to add Slack attachments... See: https://api.slack.com/incoming-webhooks<br>This will be the <i>raw</i> JSON text after <code>\"attachments\": </code><b><i>your-content-goes-here</i></b><br>Note: The input text is validated as a JSON text</html>", new JsonInputValidator()));
		list.add( new CmSettingsHelper("slack-attachments",             PROPKEY_slackAttachments, String .class, conf.getProperty       (PROPKEY_slackAttachments, DEFAULT_slackAttachments), DEFAULT_slackAttachments, "<html>Only for a <b>text</b> msg-template (the default Block Kit template is a whole JSON message, it does not use this).<br>If you want to add Slack attachments... See: https://api.slack.com/incoming-webhooks<br>The value of this field will be <i>injected</i> in the following JSON <code>{\"text\": \"${msg-template}\", \"attachments\": </code><b><i>your-content-goes-here</i></b> <code>}</code><br>Note: The input text is validated as a JSON text</html>", new JsonInputValidator()));

		list.add( new CmSettingsHelper("DbxCentralUrl",                 PROPKEY_dbxCentralUrl,    String .class, conf.getProperty       (PROPKEY_dbxCentralUrl   , DEFAULT_dbxCentralUrl   ), DEFAULT_dbxCentralUrl   , "Where is the DbxCentral located, if you want your template/messages to include it using ${dbxCentralUrl}", new UrlInputValidator()));

//		list.add( new CmSettingsHelper("http-header-1",                 PROPKEY_header1,          String .class, conf.getProperty       (PROPKEY_header1,          DEFAULT_header1),          DEFAULT_header1,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-2",                 PROPKEY_header2,          String .class, conf.getProperty       (PROPKEY_header2,          DEFAULT_header2),          DEFAULT_header2,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-3",                 PROPKEY_header3,          String .class, conf.getProperty       (PROPKEY_header3,          DEFAULT_header3),          DEFAULT_header3,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-4",                 PROPKEY_header4,          String .class, conf.getProperty       (PROPKEY_header4,          DEFAULT_header4),          DEFAULT_header4,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-5",                 PROPKEY_header5,          String .class, conf.getProperty       (PROPKEY_header5,          DEFAULT_header5),          DEFAULT_header5,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-6",                 PROPKEY_header6,          String .class, conf.getProperty       (PROPKEY_header6,          DEFAULT_header6),          DEFAULT_header6,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-7",                 PROPKEY_header7,          String .class, conf.getProperty       (PROPKEY_header7,          DEFAULT_header7),          DEFAULT_header7,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-8",                 PROPKEY_header8,          String .class, conf.getProperty       (PROPKEY_header8,          DEFAULT_header8),          DEFAULT_header8,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));
//		list.add( new CmSettingsHelper("http-header-9",                 PROPKEY_header9,          String .class, conf.getProperty       (PROPKEY_header9,          DEFAULT_header9),          DEFAULT_header9,          "Extra header values that you want to add the the HTTP Header. Like: Authorization: ..."));

		return list;
	}

	//-------------------------------------------------------
	// class members
	//-------------------------------------------------------
	private HttpClient _httpClient = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private String  _url              = "";
	private String  _msgTemplate      = "";
	private String  _slackAttachments = "";
//	private String  _header_1     = "";
//	private String  _header_2     = "";
//	private String  _header_3     = "";
//	private String  _header_4     = "";
//	private String  _header_5     = "";
//	private String  _header_6     = "";
//	private String  _header_7     = "";
//	private String  _header_8     = "";
//	private String  _header_9     = "";
	
	private boolean _isReRaiseEnabled = false;
	
	//-------------------------------------------------------

	@Override
	public void init(Configuration conf) throws Exception
	{
		super.init(conf);

		_logger.info("Initializing the AlarmWriter component named '" + getName() + "'.");

		_url              = conf.getProperty       (PROPKEY_url,              DEFAULT_url);
		_msgTemplate      = conf.getProperty       (PROPKEY_msgTemplate,      DEFAULT_msgTemplate);
		_isReRaiseEnabled = conf.getBooleanProperty(PROPKEY_isReRaiseEnabled, DEFAULT_isReRaiseEnabled);
		_slackAttachments = conf.getProperty       (PROPKEY_slackAttachments, DEFAULT_slackAttachments);

//		_header_1         = conf.getProperty       (PROPKEY_header1,          DEFAULT_header1);
//		_header_2         = conf.getProperty       (PROPKEY_header2,          DEFAULT_header2);
//		_header_3         = conf.getProperty       (PROPKEY_header3,          DEFAULT_header3);
//		_header_4         = conf.getProperty       (PROPKEY_header4,          DEFAULT_header4);
//		_header_5         = conf.getProperty       (PROPKEY_header5,          DEFAULT_header5);
//		_header_6         = conf.getProperty       (PROPKEY_header6,          DEFAULT_header6);
//		_header_7         = conf.getProperty       (PROPKEY_header7,          DEFAULT_header7);
//		_header_8         = conf.getProperty       (PROPKEY_header8,          DEFAULT_header8);
//		_header_9         = conf.getProperty       (PROPKEY_header9,          DEFAULT_header9);
		
		//------------------------------------------
		// Check for mandatory parameters
		//------------------------------------------
		if ( StringUtil.isNullOrBlank(_url) )         throw new Exception("The property '" + PROPKEY_url         + "' is mandatory for the AlarmWriter named '" + getName() + "'.");
		if ( StringUtil.isNullOrBlank(_msgTemplate) ) throw new Exception("The property '" + PROPKEY_msgTemplate + "' is mandatory for the AlarmWriter named '" + getName() + "'.");


		//------------------------------------------
		// Check for valid configuration
		//------------------------------------------
		// Check if the URL seems to be OK...
		try 
		{ 
			new URL(_url); 
		}
		catch(MalformedURLException ex) 
		{ 
			throw new Exception("The URL '" + _url + "' seems to be malformed. Caught: " + ex, ex); 
		}
	}

	@Override
	public void printConfig()
	{
		int spaces = 35;
		_logger.info("Configuration for Alarm Writer Module: " + getName());
		_logger.info("    " + StringUtil.left(PROPKEY_url,              spaces) + ": " + _url);
		_logger.info("    " + StringUtil.left(PROPKEY_msgTemplate,      spaces) + ": " + _msgTemplate);

		printActiveAlarmSummaryConfig();
		_logger.info("    " + StringUtil.left(PROPKEY_isReRaiseEnabled, spaces) + ": " + _isReRaiseEnabled);
		_logger.info("    " + StringUtil.left(PROPKEY_slackAttachments, spaces) + ": " + _slackAttachments);

//		_logger.info("    " + StringUtil.left(PROPKEY_header1,          spaces) + ": " + _header_1);
//		_logger.info("    " + StringUtil.left(PROPKEY_header2,          spaces) + ": " + _header_2);
//		_logger.info("    " + StringUtil.left(PROPKEY_header3,          spaces) + ": " + _header_3);
//		_logger.info("    " + StringUtil.left(PROPKEY_header4,          spaces) + ": " + _header_4);
//		_logger.info("    " + StringUtil.left(PROPKEY_header5,          spaces) + ": " + _header_5);
//		_logger.info("    " + StringUtil.left(PROPKEY_header6,          spaces) + ": " + _header_6);
//		_logger.info("    " + StringUtil.left(PROPKEY_header7,          spaces) + ": " + _header_7);
//		_logger.info("    " + StringUtil.left(PROPKEY_header8,          spaces) + ": " + _header_8);
//		_logger.info("    " + StringUtil.left(PROPKEY_header9,          spaces) + ": " + _header_9);
	}

	public static final String  PROPKEY_url              = "AlarmWriterToSlack.url";
	public static final String  DEFAULT_url              = null;
                                                     
	public static final String  PROPKEY_msgTemplate      = "AlarmWriterToSlack.msg.template";
	public static final String  DEFAULT_msgTemplate      = createMsgTemplate();

	/** The default template: true = a Block Kit message (JSON), false = the old text message */
	@PropDoc(level = Level.ADVANCED, restartRequired = true, desc = "Which default message template is used when `AlarmWriterToSlack.msg.template` is not set: true = a Slack Block Kit message (JSON), false = the old text message.")
	public static final String  PROPKEY_msgTemplateUseBlocks = "AlarmWriterToSlack.msg.template.default.blocks";
	public static final boolean DEFAULT_msgTemplateUseBlocks = true;

	public static final String  PROPKEY_isReRaiseEnabled = "AlarmWriterToSlack.isReRaiseEnabled";
	public static final boolean DEFAULT_isReRaiseEnabled = false;

	public static final String  PROPKEY_slackAttachments = "AlarmWriterToSlack.msg.attachments";
	public static final String  DEFAULT_slackAttachments = "";

//	public static final String  PROPKEY_header1          = "AlarmWriterToSlack.header.1";
//	public static final String  DEFAULT_header1          = null;
//                                                         
//	public static final String  PROPKEY_header2          = "AlarmWriterToSlack.header.2";
//	public static final String  DEFAULT_header2          = null;
//                                                         
//	public static final String  PROPKEY_header3          = "AlarmWriterToSlack.header.3";
//	public static final String  DEFAULT_header3          = null;
//                                                         
//	public static final String  PROPKEY_header4          = "AlarmWriterToSlack.header.4";
//	public static final String  DEFAULT_header4          = null;
//                                                         
//	public static final String  PROPKEY_header5          = "AlarmWriterToSlack.header.5";
//	public static final String  DEFAULT_header5          = null;
//                                                         
//	public static final String  PROPKEY_header6          = "AlarmWriterToSlack.header.6";
//	public static final String  DEFAULT_header6          = null;
//                                                         
//	public static final String  PROPKEY_header7          = "AlarmWriterToSlack.header.7";
//	public static final String  DEFAULT_header7          = null;
//                                                         
//	public static final String  PROPKEY_header8          = "AlarmWriterToSlack.header.8";
//	public static final String  DEFAULT_header8          = null;
//                                                         
//	public static final String  PROPKEY_header9          = "AlarmWriterToSlack.header.9";
//	public static final String  DEFAULT_header9          = null;

	public static String createMsgTemplate()
	{
		return Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_msgTemplateUseBlocks, DEFAULT_msgTemplateUseBlocks)
				? createBlockKitTemplate()
				: createTextMsgBodyTemplate();
	}

	/**
	 * A Slack Block Kit message (in an attachment, for the colored bar): header with severity, server and alarm, the description,
	 * fields, buttons to DbxCentral. The slack* values are prepared (escaped, cut) in createSlackJsonMessage().
	 */
	public static String createBlockKitTemplate()
	{
		return ""
			+ "{\n"
			+ "  \"text\": \"${slackFallback}\",\n"
			+ "  \"attachments\": [ {\n"
			+ "    \"color\": \"${slackColor}\",\n"
			+ "    \"blocks\": [\n"
			+ "      { \"type\": \"header\", \"text\": { \"type\": \"plain_text\", \"emoji\": true, \"text\": \"${slackIcon} ${slackBadge} \u00b7 ${serverDisplayName} \u00b7 ${alarmClassAbriviated}\" } }\n"
			+ "<#if type == 'CANCEL'>\n"
			+ "     ,{ \"type\": \"context\", \"elements\": [ { \"type\": \"mrkdwn\", \"text\": \"${slackObject} \u00b7 was ${severity} \u00b7 lasted ${fullDuration}\" } ] }\n"
			+ "<#if hasCancelDescription>\n"
			+ "     ,{ \"type\": \"section\", \"text\": { \"type\": \"mrkdwn\", \"text\": \"*At cancel:* ${slackCancelDescription}\" } }\n"
			+ "</#if>\n"
			+ "<#else>\n"
			+ "     ,{ \"type\": \"section\", \"text\": { \"type\": \"mrkdwn\", \"text\": \"${slackDescription}\" } }\n"
			+ "     ,{ \"type\": \"section\", \"fields\": [\n"
			+ "          { \"type\": \"mrkdwn\", \"text\": \"*Object*\\n${slackObject}\" },\n"
			+ "          { \"type\": \"mrkdwn\", \"text\": \"*Raised*\\n${crTimeStr}\" },\n"
			+ "          { \"type\": \"mrkdwn\", \"text\": \"*Category / State*\\n${category} / ${state}\" },\n"
			+ "          { \"type\": \"mrkdwn\", \"text\": \"*Active alarms*\\n${slackActiveCount}\" }\n"
			+ "        ] }\n"
			+ "<#if hasDetails>\n"
			+ "     ,{ \"type\": \"section\", \"text\": { \"type\": \"mrkdwn\", \"text\": \"```${slackDetails}```\" } }\n"
			+ "</#if>\n"
			+ "</#if>\n"
			+ "<#if hasActiveSummary>\n"
			+ "     ,{ \"type\": \"section\", \"text\": { \"type\": \"mrkdwn\", \"text\": \"```${slackActiveSummary}```\" } }\n"
			+ "</#if>\n"
			+ "<#if hasPeriodUrl || hasSettingsUrl>\n"
			+ "     ,{ \"type\": \"actions\", \"elements\": [\n"
			+ "<#if hasPeriodUrl>\n"
			+ "          { \"type\": \"button\", \"style\": \"primary\", \"text\": { \"type\": \"plain_text\", \"text\": \"View period in DbxCentral\" }, \"url\": \"${slackPeriodUrl}\" }<#if hasSettingsUrl>,</#if>\n"
			+ "</#if>\n"
			+ "<#if hasSettingsUrl>\n"
			+ "          { \"type\": \"button\", \"text\": { \"type\": \"plain_text\", \"text\": \"Alarm settings\" }, \"url\": \"${slackSettingsUrl}\" }\n"
			+ "</#if>\n"
			+ "        ] }\n"
			+ "</#if>\n"
			+ "     ,{ \"type\": \"context\", \"elements\": [ { \"type\": \"mrkdwn\", \"text\": \"${Version.getAppName()} \u00b7 collector ${serviceInfo}\" } ] }\n"
			+ "    ]\n"
			+ "  } ]\n"
			+ "}\n"
			;
	}

	public static String createTextMsgBodyTemplate()
	{
		return ""
			+ "*Alarm message from ${Version.getAppName()}*\n"
			+ "\n"
			+ "`Type:      ` *${type}*\n"
			+ "<#if type == 'CANCEL' || type == 'RE-RAISE'>"
			+ "`Duration:  ` ${duration} (MM:SS)\n" 
			+ "</#if>\n"
			+ "`Active Cnt:` *${activeAlarmCount}*\n"
			
			+ "\n"
			+ "`Server:    ` *${serviceName}*\n"
			+ "`Alarm:     ` *${alarmClassAbriviated}*\n"
			+ "`Collector: ` ${serviceInfo}\n"
			+ "\n"
			+ "`Category:  ` ${category}\n"
			+ "`Severity:  ` ${severity}\n"
			+ "`State:     ` ${state}\n"
//			+ "`Alarm Id:  ` ${alarmId}\n"
			+ "\n"
			+ "`Info:      ` ${extraInfo}\n"
			+ "`Raise Time:` ${crTimeStr}\n"
			
			+ "<#if type == 'RE-RAISE'>"
			+ "`ReRaiseTime:` ${reRaiseTimeStr}\n" 
			+ "</#if>\n"
			
			+ "<#if type == 'CANCEL'>"
			+ "`Cancel Time:` ${cancelTimeStr}\n" 
			+ "</#if>\n"

			+ "`View Period:` ${dbxCentralUrl}\n"
			
			+ "\n"
			+ "*Alarm description*\n"
			+ ">${description}\n"
			+ "\n"

			// Only on CANCEL -- how things look when the alarm went away (if the alarm sets it)
			+ "<#if type == 'CANCEL' && cancelDescription?has_content>\n"
			+ "*At cancel*\n"
			+ ">${cancelDescription}\n"
			+ "\n"
			+ "</#if>\n"
			+ "<#if extendedDescription?has_content>\n"
			+ "*Extended description*\n"
			+ "```\n"
			+ "${extendedDescription}\n"
			+ "```\n"
			+ "</#if>\n"

			// Summary of what is STILL ACTIVE. Empty string when the summary is turned off.
			// Inside a code block, so the server/alarm columns stay aligned in Slack.
			+ "<#if activeAlarmsSummaryText?has_content>\n"
			+ "\n"
			+ "```\n"
			+ "${activeAlarmsSummaryText}"
			+ "```\n"
			+ "</#if>\n"
			.trim();
	}
}

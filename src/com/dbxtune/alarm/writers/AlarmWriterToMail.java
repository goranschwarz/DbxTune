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

import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.mail.HtmlEmail;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CmSettingsHelper.TemplateInputValidator;
import com.dbxtune.cm.CmSettingsHelper.MailRoutingInputValidator;
import com.dbxtune.cm.CmSettingsHelper.Type;
import com.dbxtune.cm.CmSettingsHelper.UrlInputValidator;
import com.dbxtune.pcs.report.senders.MailHelper;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;

public class AlarmWriterToMail
extends AlarmWriterAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	public String getDescription()
	{
		return "Send all Raise and Cancel Alarm Events to any user(s) via SMTP mail.";
	}

	@Override
	public boolean isCallReRaiseEnabled()
	{
		return false;
	}

	@Override
	public void raise(AlarmEvent alarmEvent)
	{
		sendMessage(ACTION_RAISE, alarmEvent);
	}

	@Override
	public void reRaise(AlarmEvent alarmEvent)
	{
		// no implementation
	}

	@Override
	public void cancel(AlarmEvent alarmEvent)
	{
		sendMessage(ACTION_CANCEL, alarmEvent);
	}

	/**
	 * Here is where the send happens
	 * @param action
	 * @param alarmEvent
	 */
	/** Render the mail SUBJECT from its template. */
	String createMsgSubject(String action, AlarmEvent alarmEvent)
	{
		return WriterUtils.createMessageFromTemplate(action, alarmEvent, WriterUtils.getActiveAlarmList(), _subjectTemplate, true, null, getDbxCentralUrl(), null, null);
	}

	/**
	 * Render the mail BODY from its template.
	 * <p>
	 * The Active Alarms Summary is fetched ONCE here and handed to the template as
	 * <code>${activeAlarmsSummaryHtml}</code> / <code>${activeAlarmsSummaryText}</code>, so the
	 * template decides where it goes. Both are "" when the summary is turned off, which means an
	 * existing/customized template stays valid either way.
	 */
	String createMsgBody(String action, AlarmEvent alarmEvent)
	{
		ActiveAlarmSummary.Result summary = getActiveAlarmSummary(action, alarmEvent);
		String summaryHtml = ActiveAlarmSummary.toHtml(summary, getActiveAlarmSummaryGroup(), getActiveAlarmSummaryMaxRows(), true);
		String summaryText = ActiveAlarmSummary.toText(summary, getActiveAlarmSummaryGroup(), getActiveAlarmSummaryMaxRows(), true);

		// HTML template: the alarm's HTML details, made readable in a mail (see toMailHtml)
		Map<String, Object> extraContext = null;
		if (StringUtils.containsIgnoreCase(_msgBodyTemplate, "<html>"))
		{
			extraContext = new HashMap<>();
			extraContext.put("extendedDescription",        toMailHtml(alarmEvent.getExtendedDescriptionHtml()));
			extraContext.put("reRaiseExtendedDescription", toMailHtml(alarmEvent.getReRaiseExtendedDescriptionHtml()));
		}

		return WriterUtils.createMessageFromTemplate(action, alarmEvent, WriterUtils.getActiveAlarmList(), _msgBodyTemplate, true, null, getDbxCentralUrl(), summaryHtml, summaryText, extraContext);
	}

	// mso-para-margin:0 on the cells: Outlook (Word) gives the text in every cell the table's margin as paragraph space (3pt + 7.5pt: rows ~33px instead of ~19px).
	// It is last in the style: toMailHtml() checks for cells whose style starts with "padding".
	private static final String MAIL_TABLE = "border-collapse:collapse; font-size:12px; background:#ffffff; margin:4px 0 10px;";
	private static final String MAIL_NAME  = "padding:2px 10px 2px 6px; border:1px solid #e3e7ee; background:#f6f7f9; color:#5d6878; white-space:nowrap; vertical-align:top; mso-para-margin:0;";
	private static final String MAIL_TD    = "padding:2px 8px; border:1px solid #e3e7ee; vertical-align:top; mso-para-margin:0;";
	private static final String MAIL_TH    = "padding:3px 8px; border:1px solid #d5dbe5; background:#eef2f8; color:#1d2430; text-align:left; white-space:nowrap; mso-para-margin:0;";
	private static final String MAIL_PRE   = "margin:4px 0; padding:6px 8px; background:#ffffff; border:1px solid #e3e7ee; border-radius:4px; font-family:Consolas, \"Courier New\", monospace; font-size:11px; white-space:pre-wrap;";

	/**
	 * Make an alarm's HTML details readable in a mail, with inline styles only (Outlook, Gmail and iPhone Mail have no shared CSS):
	 * <ul>
	 *   <li>tables: thin light borders and a small font, instead of <code>border=1</code> and a fixed 1200px width</li>
	 *   <li>name/value tables: the name cell gray, the value may wrap (long SQL text no longer makes the mail very wide)</li>
	 *   <li>header cells light blue, SQL text (pre) in a white box that wraps</li>
	 *   <li>plan trees (ul) with a small indent per level (40px per level makes a deep plan 2000px wide)</li>
	 *   <li>SQL Server temp table names without the padding: '#snapshot_____..._00000003C2BB' -&gt; '#snapshot'</li>
	 * </ul>
	 */
	public static String toMailHtml(String html)
	{
		// No details: AlarmEvent.getExtendedDescriptionHtml() then gives "<pre>null</pre>" (or "<pre></pre>"), the mail shows no Details box for ""
		if (StringUtil.isNullOrBlank(html) || html.trim().matches("(?i)<pre>\\s*(null)?\\s*</pre>"))
			return "";

		String h = html;
		h = h.replaceAll("(?i)\\s*style='width:\\s*\\d{3,}px;'", "");
		h = h.replaceAll("(?i)<table\\b[^>]*>", "<table cellpadding='0' cellspacing='0' style='" + MAIL_TABLE + "'>");
		h = h.replaceAll("(?is)<td nowrap>\\s*<b>(.*?)</b>(&nbsp;)?\\s*</td>", "<td style='" + MAIL_NAME + "'>$1</td>"); // the name cell in name/value tables
		h = h.replaceAll("(?i)<td nowrap>", "<td style='" + MAIL_TD + "'>");                                             // the value cell: may wrap
		h = h.replaceAll("(?i)<td style='(?!padding)", "<td style='" + MAIL_TD + " ");                                   // keep their own style (for example align)
		h = h.replaceAll("(?i)<td(?![^>]*style=)([^>]*)>", "<td$1 style='" + MAIL_TD + "'>");
		h = h.replaceAll("(?i)<th(?![^>]*style=)([^>]*)>", "<th$1 style='" + MAIL_TH + "'>");
		h = h.replaceAll("(?i)<pre\\b[^>]*>", "<pre style='" + MAIL_PRE.replace("\"", "&quot;") + "'>");
		h = h.replaceAll("(?i)<ul>", "<ul style='margin:0; padding-left:14px;'>");
		h = h.replaceAll("(#\\w+?)_{8,}[0-9A-Fa-f]{12}\\b", "$1");
		return h;
	}

	private void sendMessage(String action, AlarmEvent alarmEvent)
	{
		// Get server name from the Alarm
		String serverName = alarmEvent.getServiceName();

		// Who gets the mail (the rules in PROPKEY_to are read on every send, so changes apply at the next alarm)
		MailHelper.Recipients recipients = MailHelper.getRecipients(serverName, alarmEvent, action, PROPKEY_to, _to);
		List<String> toList = recipients.getTo();
		List<String> ccList = recipients.getCc();

		if (recipients.isEmpty())
		{
			String toPropVal = ", property: " + PROPKEY_to + "=" + Configuration.getCombinedConfiguration().getProperty(PROPKEY_to, _to);

			_logger.info("Canceling sending '" + action + "' Alarm '" + alarmEvent.getAlarmClassAbriviated() + "' for server '" + serverName + "' due to NO mail recipients. toList=" + toList + toPropVal);
			return;
		}

		// replace variables in the template with runtime variables
		String msgSubject = createMsgSubject(action, alarmEvent);
		String msgBody    = createMsgBody   (action, alarmEvent);

		int msgBodySizeKb = msgBody == null ? 0 : msgBody.length() / 1024;

		try
		{
			HtmlEmail email = new HtmlEmail();

			email.setHostName(_smtpHostname);

			// Charset
			email.setCharset(StandardCharsets.UTF_8.name());
			
			// Connection timeout
			if (_smtpConnectTimeout >= 0)
				email.setSocketConnectionTimeout( Duration.ofSeconds(_smtpConnectTimeout) );

			// SMTP PORT
			if (_smtpPort >= 0)
				email.setSmtpPort(_smtpPort);

			// USE SSL
			if (_useSsl)
				email.setSSLOnConnect(_useSsl);

			// SSL PORT
			if (_sslPort >= 0)
				email.setSslSmtpPort(_sslPort + ""); // Hmm why is this a String parameter?

			// START TLS
			if (_startTls)
				email.setStartTLSEnabled(_startTls);
			
			// AUTHENTICATION
			if (StringUtil.hasValue(_username))
				email.setAuthentication(_username, _password);
			
			// add TO
//			for (String to : _toList)
			for (String to : toList)
				email.addTo(to);

			// add CC
			for (String cc : ccList)
				email.addCc(cc);

			// FROM
//			email.setFrom(_from);
			String fromMailAddress = StringUtil.parseMailFromAddress_getEmailAddress(_from);
			String fromDisplayName = StringUtil.parseMailFromAddress_getDisplayName (_from);
			email.setFrom(fromMailAddress, fromDisplayName);

			// SUBJECT
			email.setSubject(msgSubject);

			// CONTENT HTMP or PLAIN
			if (StringUtils.startsWithIgnoreCase(msgBody.trim(), "<html>"))
				email.setHtmlMsg(msgBody);
			else
				email.setTextMsg(msgBody);
			
			// SEND
			email.send();

			_logger.info("Sent mail message: msgBodySizeKb=" + msgBodySizeKb + ", host='" + _smtpHostname + "', to='" + toList + "'" + (ccList.isEmpty() ? "" : ", cc='" + ccList + "'") + ", subject='" + msgSubject + "', for server name '" + serverName + "'" + (recipients.getMatchedRules().isEmpty() ? "" : ", rules=" + recipients.getMatchedRules()) + ".");
		}
		catch (Exception ex)
		{
			_logger.error("Problems sending mail (msgBodySizeKb=" + msgBodySizeKb + ", host='" + _smtpHostname + "', to='" + toList + "'" + (ccList.isEmpty() ? "" : ", cc='" + ccList + "'") + ", subject='" + msgSubject + "', for server name '" + serverName + "').", ex);
		}
	}

//	/**
//	 * Get mail address based on the ServerName 
//	 * 
//	 * @param srvName    name of the DBMS Server Name where the Alarm originates from
//	 * @param parseStr   string to parse... [SrvNameRegExp=]xxx@acme.com
//	 * @return 
//	 * <ul>
//	 *   <li>mail address to recipient</li>
//	 *   <li>or "" (blank) if no srvName is matching</li>
//	 * </ul> 
//	 * @throws RuntimeException
//	 */
//	public static String getMailAddressForServerName(String srvName, String parseStr)
//	throws RuntimeException
//	{
//		if (StringUtil.isNullOrBlank(srvName))
//			throw new RuntimeException("In method 'getMailAddressForServerName()', srvName was null or blank, which wasn't expected. srvName='" + srvName + "', parseStr='" + parseStr + "'.");
//
//		if (StringUtil.isNullOrBlank(parseStr))
//			throw new RuntimeException("In method 'getMailAddressForServerName()', parseStr was null or blank, which wasn't expected. srvName='" + srvName + "', parseStr='" + parseStr + "'.");
//
//		// Parse the 'parseStr' 
//		// TO entry can look like this: [SrvNameRegExp=]xxx@acme.com
//		if (parseStr.contains("="))
//		{
//			String regEx = StringUtils.trim( StringUtils.substringBefore(parseStr, "=") );
//			String addr  = StringUtils.trim( StringUtils.substringAfter (parseStr, "=") );
//			
//			// Return the mail address if the regex is true
//			// or "" if it do NOT match
//			if (srvName.matches(regEx))
//				return addr; // match: return mail address
//			else
//				return "";   // not for this server
//		}
//
//		// If we didn't find any "=" char in the input then simply return the input, which hopefully is an email address
//		return parseStr;
//	}
//
//	/**
//	 * Here is where the send happens
//	 * @param action
//	 * @param alarmEvent
//	 */
//	private void sendMessage(String action, AlarmEvent alarmEvent)
//	{
//		String srvName = alarmEvent.getServiceName();
//
//		// TO list entry can look like this: [SrvNameRegExp=]xxx@acme.com
//		// where the SrvNameRegExp dictates if we should send mail for this serverName to the email address
//
//		// replace variables in the template with runtime variables
//		String msgSubject = WriterUtils.createMessageFromTemplate(action, alarmEvent, _subjectTemplate, true, null, getDbxCentralUrl());
//		String msgBody    = WriterUtils.createMessageFromTemplate(action, alarmEvent, _msgBodyTemplate, true, null, getDbxCentralUrl());
//
//		int msgBodySizeKb = msgBody == null ? 0 : msgBody.length() / 1024;
//
//		try
//		{
//			HtmlEmail email = new HtmlEmail();
//
//			email.setHostName(_smtpHostname);
//
//			// Charset
//			email.setCharset(StandardCharsets.UTF_8.name());
//			
//			// Connection timeout
//			if (_smtpConnectTimeout >= 0)
//				email.setSocketConnectionTimeout(_smtpConnectTimeout);
//
//			// SMTP PORT
//			if (_smtpPort >= 0)
//				email.setSmtpPort(_smtpPort);
//
//			// USE SSL
//			if (_useSsl)
//				email.setSSLOnConnect(_useSsl);
//
//			// SSL PORT
//			if (_sslPort >= 0)
//				email.setSslSmtpPort(_sslPort+""); // Hmm why is this a String parameter?
//
//			// START TLS
//			if (_startTls)
//				email.setStartTLSEnabled(_startTls);
//			
//			// AUTHENTICATION
//			if (StringUtil.hasValue(_username))
//				email.setAuthentication(_username, _password);
//			
//			// add TO
//			for (String to : _toList)
//			{
//				String mailAddress = AlarmWriterToMail.getMailAddressForServerName(srvName, to);
//				if (StringUtil.hasValue(mailAddress))
//					email.addTo(mailAddress);
//			}
//
//			// add CC
//			for (String cc : _ccList)
//			{
//				String mailAddress = AlarmWriterToMail.getMailAddressForServerName(srvName, cc);
//				if (StringUtil.hasValue(mailAddress))
//					email.addCc(mailAddress);
//			}
//
//			// FROM & SUBJECT
//			email.setFrom(_from);
//			email.setSubject(msgSubject);
//
//			// CONTENT HTMP or PLAIN
//			if (StringUtils.startsWithIgnoreCase(msgBody.trim(), "<html>"))
//				email.setHtmlMsg(msgBody);
//			else
//				email.setTextMsg(msgBody);
//			
//			// SEND if we got any recipients for this server
//			if ( email.getToAddresses().isEmpty() )
//			{
//				_logger.info("Skipping send mail due to 'no recipients' for ServerName '" + srvName + "'. to='" + _to + "', cc='" + _cc + "', subject='" + msgSubject + "'.");
//			}
//			else
//			{
//				// SEND
//				email.send();
//
//				_logger.info("Sent mail message: msgBodySizeKb="+msgBodySizeKb+", host='"+_smtpHostname+"', to='"+email.getToAddresses()+"', cc='"+email.getCcAddresses()+"', subject='"+msgSubject+"'.");
//			}
//		}
//		catch (Exception ex)
//		{
//			_logger.error("Problems sending mail (msgBodySizeKb="+msgBodySizeKb+", host='"+_smtpHostname+"', to='"+_to+"', cc='"+_cc+"', subject='"+msgSubject+"').", ex);
//		}
//	}

	@Override
	public List<CmSettingsHelper> getAvailableSettings()
	{
		ArrayList<CmSettingsHelper> list = new ArrayList<>();
		
		Configuration conf = Configuration.getCombinedConfiguration();

		list.add( new CmSettingsHelper("hostname",         Type.MANDATORY, PROPKEY_smtpHostname,           String .class, conf.getProperty       (PROPKEY_smtpHostname          , DEFAULT_smtpHostname          ), DEFAULT_smtpHostname          , "Name of the host that holds the smtp server"));
//		list.add( new CmSettingsHelper("to",               Type.MANDATORY, PROPKEY_to,                     String .class, conf.getProperty       (PROPKEY_to                    , DEFAULT_to                    ), DEFAULT_to                    , "To what mail adresses should we send the mail (if several ones, just comma separate them)"));
//		list.add( new CmSettingsHelper("to",               Type.MANDATORY, PROPKEY_to,                     String .class, conf.getProperty       (PROPKEY_to                    , DEFAULT_to                    ), DEFAULT_to                    , "To what mail adresses should we send the mail (if several ones, just comma separate them). Note: this can be configured to filter on <i>serverName</i>, in the property <code>" + PROPKEY_to + "=[ {#serverName#:#xxx#, #to#:#user1@acme.com, user2@acme.com#}, {#serverName#:#yyy#, #to#:#user1@acme.com#}, {#serverName#:#zzz#, #to#:#user3@acme.com#} ]</code>".replace('#', '"') ));
		list.add( new CmSettingsHelper("to",               Type.MANDATORY, PROPKEY_to,                     String .class, conf.getProperty       (PROPKEY_to                    , DEFAULT_to                    ), DEFAULT_to                    , MAIL_ROUTING_HELP, new MailRoutingInputValidator() ));
		list.add( new CmSettingsHelper("from",             Type.MANDATORY, PROPKEY_from,                   String .class, conf.getProperty       (PROPKEY_from                  , DEFAULT_from                  ), DEFAULT_from                  , "What should be the senders email address"));
		list.add( new CmSettingsHelper("Subject-Template",                 PROPKEY_subjectTemplate,        String .class, conf.getProperty       (PROPKEY_subjectTemplate       , DEFAULT_subjectTemplate       ), DEFAULT_subjectTemplate       , "What should be the subject (Note: this is a template)", new TemplateInputValidator(this)));
		list.add( new CmSettingsHelper("Msg-Template",                     PROPKEY_msgBodyTemplate,        String .class, conf.getProperty       (PROPKEY_msgBodyTemplate       , DEFAULT_msgBodyTemplate       ), DEFAULT_msgBodyTemplate       , "What content should we send (Note: this is a template, if the content starts with <html> then it will try to send the mail as a HTML mail.)", new TemplateInputValidator(this)));
		list.add( new CmSettingsHelper("Msg-Template-Use-HTML",            PROPKEY_msgBodyTemplateUseHtml, Boolean.class, conf.getBooleanProperty(PROPKEY_msgBodyTemplateUseHtml, DEFAULT_msgBodyTemplateUseHtml), DEFAULT_msgBodyTemplateUseHtml, "If '" + PROPKEY_msgBodyTemplate + "' is not specified, then use a HTML Template as the default."));

		list.add( new CmSettingsHelper("username",                         PROPKEY_username,               String .class, conf.getProperty       (PROPKEY_username              , DEFAULT_username              ), DEFAULT_username              , "If the SMTP server reuires you to login (default: is not to logon)"));
		list.add( new CmSettingsHelper("password",                         PROPKEY_password,               String .class, conf.getProperty       (PROPKEY_password              , DEFAULT_password              ), DEFAULT_password              , "If the SMTP server reuires you to login (default: is not to logon)"));
//		list.add( new CmSettingsHelper("cc",                               PROPKEY_cc,                     String .class, conf.getProperty       (PROPKEY_cc                    , DEFAULT_cc                    ), DEFAULT_cc                    , "To what CC mail adresses should we send the mail (if several ones, just comma separate them)"));
		list.add( new CmSettingsHelper("smtp-port",                        PROPKEY_smtpPort,               Integer.class, conf.getIntProperty    (PROPKEY_smtpPort              , DEFAULT_smtpPort              ), DEFAULT_smtpPort              , "What port number is the SMTP server on (-1 = use the default)"));
		list.add( new CmSettingsHelper("ssl-port",                         PROPKEY_sslPort,                Integer.class, conf.getIntProperty    (PROPKEY_sslPort               , DEFAULT_sslPort               ), DEFAULT_sslPort               , "What port number is the SSL-SMTP server on (-1 = use the default)"));
		list.add( new CmSettingsHelper("use-ssl",                          PROPKEY_useSsl,                 Boolean.class, conf.getBooleanProperty(PROPKEY_useSsl                , DEFAULT_useSsl                ), DEFAULT_useSsl                , "Sets whether SSL/TLS encryption should be enabled for the SMTP transport upon connection (SMTPS/POPS)"));
		list.add( new CmSettingsHelper("start-tls",                        PROPKEY_startTls,               Boolean.class, conf.getBooleanProperty(PROPKEY_startTls              , DEFAULT_startTls              ), DEFAULT_startTls              , "Set required STARTTLS encryption. "));
		list.add( new CmSettingsHelper("connection-timeout",               PROPKEY_connectionTimeout,      Integer.class, conf.getIntProperty    (PROPKEY_connectionTimeout     , DEFAULT_connectionTimeout     ), DEFAULT_connectionTimeout     , "Set the socket connection timeout value in milliseconds. (-1 = use the default)"));

		// Active Alarms Summary: the settings live in AlarmWriterAbstract, so every writer shares them.
		// Put ${activeAlarmsSummaryHtml} (or ${activeAlarmsSummaryText}) in the Msg-Template to place it.
		list.addAll( getActiveAlarmSummarySettings() );

		list.add( new CmSettingsHelper("DbxCentralUrl",                    PROPKEY_dbxCentralUrl,          String .class, conf.getProperty       (PROPKEY_dbxCentralUrl         , DEFAULT_dbxCentralUrl         ), DEFAULT_dbxCentralUrl         , "Where is the DbxCentral located, if you want your template/messages to include it using ${dbxCentralUrl}", new UrlInputValidator()));

		return list;
	}

	//-------------------------------------------------------
	// class members
	//-------------------------------------------------------
	private String  _smtpHostname           = "";
	private String  _to                     = "";
	private String  _from                   = "";
	private String  _subjectTemplate        = "";
	private String  _msgBodyTemplate        = "";
	private boolean _msgBodyTemplateUseHtml = DEFAULT_msgBodyTemplateUseHtml;
                                         
	private String  _username               = "";
	private String  _password               = "";
//	private String  _cc                     = "";
	private int     _smtpPort               = -1;
	private int     _sslPort                = -1;
	private boolean _useSsl                 = DEFAULT_useSsl;
	private boolean _startTls               = DEFAULT_startTls;
	private int     _smtpConnectTimeout     = -1;

//	private List<String> _toList     = new ArrayList<>();
//	private List<String> _ccList     = new ArrayList<>();
	//-------------------------------------------------------

	@Override
	public void init(Configuration conf) throws Exception
	{
		super.init(conf);

		_logger.info("Initializing the AlarmWriter component named '" + getName() + "'.");

		_smtpHostname           = conf.getProperty       (PROPKEY_smtpHostname,           DEFAULT_smtpHostname);
		_to                     = conf.getProperty       (PROPKEY_to,                     DEFAULT_to);

		// Faulty rules are not fatal (the others still work), but they should be seen
		for (String err : MailHelper.parse(_to).getErrors())
			_logger.error("AlarmWriter '" + getName() + "', property '" + PROPKEY_to + "': " + err);
//		_cc                     = conf.getProperty       (PROPKEY_cc,                     DEFAULT_cc);
		_from                   = conf.getProperty       (PROPKEY_from,                   DEFAULT_from);
		_subjectTemplate        = conf.getProperty       (PROPKEY_subjectTemplate,        DEFAULT_subjectTemplate);
		_msgBodyTemplate        = conf.getProperty       (PROPKEY_msgBodyTemplate,        DEFAULT_msgBodyTemplate);
		_msgBodyTemplateUseHtml = conf.getBooleanProperty(PROPKEY_msgBodyTemplateUseHtml, DEFAULT_msgBodyTemplateUseHtml);
                            
		_username               = conf.getProperty       (PROPKEY_username,               DEFAULT_username);
		_password               = conf.getProperty       (PROPKEY_password,               DEFAULT_password);
		_smtpPort               = conf.getIntProperty    (PROPKEY_smtpPort,               DEFAULT_smtpPort);
		_sslPort                = conf.getIntProperty    (PROPKEY_sslPort,                DEFAULT_sslPort);
		_useSsl                 = conf.getBooleanProperty(PROPKEY_useSsl,                 DEFAULT_useSsl);
		_startTls               = conf.getBooleanProperty(PROPKEY_startTls,               DEFAULT_startTls);
		_smtpConnectTimeout     = conf.getIntProperty    (PROPKEY_connectionTimeout,      DEFAULT_connectionTimeout);

		// Fix for backward Compatibility: both properties below was named as 'smpt' instead of 'smtp' (so if not found in the 'smtp' go back and check for the *faulty* property)
		if (StringUtil.isNullOrBlank(_password)) _password = conf.getProperty   (PROPKEY_oldName_password, _password);
		if (_smtpPort == DEFAULT_smtpPort)       _smtpPort = conf.getIntProperty(PROPKEY_oldName_smtpPort, _smtpPort);

		
		//------------------------------------------
		// Check for mandatory parameters
		//------------------------------------------
		if ( StringUtil.isNullOrBlank(_smtpHostname   ) ) throw new Exception("The property '" + PROPKEY_smtpHostname    + "' is mandatory for the AlarmWriter named '" + getName() + "'.");
		if ( StringUtil.isNullOrBlank(_to             ) ) throw new Exception("The property '" + PROPKEY_to              + "' is mandatory for the AlarmWriter named '" + getName() + "'.");
		if ( StringUtil.isNullOrBlank(_from           ) ) throw new Exception("The property '" + PROPKEY_from            + "' is mandatory for the AlarmWriter named '" + getName() + "'.");
		if ( StringUtil.isNullOrBlank(_subjectTemplate) ) throw new Exception("The property '" + PROPKEY_subjectTemplate + "' is mandatory for the AlarmWriter named '" + getName() + "'.");
		if ( StringUtil.isNullOrBlank(_msgBodyTemplate) ) throw new Exception("The property '" + PROPKEY_msgBodyTemplate + "' is mandatory for the AlarmWriter named '" + getName() + "'.");

		// Parse the 'to string' into a list
//		_toList = StringUtil.parseCommaStrToList(_to);
		
//		if (StringUtil.hasValue(_cc))
//			_ccList = StringUtil.parseCommaStrToList(_cc);

		//------------------------------------------
		// Check for valid configuration
		//------------------------------------------
	}

	@Override
	public void printConfig()
	{
		int spaces = 45;
		_logger.info("Configuration for Alarm Writer Module: " + getName());
		_logger.info("    " + StringUtil.left(PROPKEY_smtpHostname          , spaces) + ": " + _smtpHostname);
		_logger.info("    " + StringUtil.left(PROPKEY_to                    , spaces) + ": " + _to);
		MailHelper.Rules rules = MailHelper.parse(_to);
		if (rules.getJsonError() != null)
			_logger.info("    " + StringUtil.left("", spaces) + "  <<-- " + rules.getJsonError());
		for (MailHelper.Rule rule : rules.getRules())
			_logger.info("    " + StringUtil.left("", spaces) + "  rule " + rule.describe());
		_logger.info("    " + StringUtil.left(PROPKEY_from                  , spaces) + ": " + _from);
		_logger.info("    " + StringUtil.left(PROPKEY_subjectTemplate       , spaces) + ": " + _subjectTemplate);
		_logger.info("    " + StringUtil.left(PROPKEY_msgBodyTemplate       , spaces) + ": " + _msgBodyTemplate);
		_logger.info("    " + StringUtil.left(PROPKEY_msgBodyTemplateUseHtml, spaces) + ": " + _msgBodyTemplateUseHtml);

		_logger.info("    " + StringUtil.left(PROPKEY_username              , spaces) + ": " + _username);
		_logger.info("    " + StringUtil.left(PROPKEY_password              , spaces) + ": " + (_logger.isDebugEnabled() ? _password : "*secret*") );
//		_logger.info("    " + StringUtil.left(PROPKEY_cc                    , spaces) + ": " + _cc);
		_logger.info("    " + StringUtil.left(PROPKEY_smtpPort              , spaces) + ": " + _smtpPort);
		_logger.info("    " + StringUtil.left(PROPKEY_sslPort               , spaces) + ": " + _sslPort);
		_logger.info("    " + StringUtil.left(PROPKEY_useSsl                , spaces) + ": " + _useSsl);
		_logger.info("    " + StringUtil.left(PROPKEY_startTls              , spaces) + ": " + _startTls);
		_logger.info("    " + StringUtil.left(PROPKEY_connectionTimeout     , spaces) + ": " + _smtpConnectTimeout);

		printActiveAlarmSummaryConfig();
	}


	public static final String  PROPKEY_smtpHostname           = "AlarmWriterToMail.smtp.hostname";
	public static final String  DEFAULT_smtpHostname           = "";
                                                               
	public static final String  PROPKEY_to                     = "AlarmWriterToMail.to";
	public static final String  DEFAULT_to                     = "";

	/** Help text for a 'to' property that takes MailHelper rules (also used by ReportSenderToMail) */
	public static final String  MAIL_ROUTING_HELP              = ("<html><b>Who gets the mail.</b> Either a comma separated list of mail addresses (everybody gets every alarm), or a JSON array of <i>rules</i>, for example:"
			+ "<pre>"
			+ "[\n"
			+ "  {#name#:#DBA#,      #serverName#:#PROD_.*#,  #to#:#dba@acme.com#},\n"
			+ "  {#name#:#ERP team#, #serverName#:#PROD_ERP#, #alarmName#:#(FullTranLog|SrvDown)#,\n"
			+ "   #severity#:#ERROR#, #to#:#erp@acme.com#, #cc#:#erp-lead@acme.com#},\n"
			+ "  {#fallback#:true,   #to#:#dba@acme.com#}\n"
			+ "]"
			+ "</pre>"
			+ "<b>A rule matches</b> when ALL its conditions match (regexp, full match, same as the filters). The conditions:"
			+ "<ul>"
			+ "<li><code>serverName</code>, <code>alarmName</code>, <code>category</code>, <code>severity</code>, <code>state</code></li>"
			+ "<li><code>serverGroup</code>: the DbxCentral group of the server</li>"
			+ "<li><code>action</code>: RAISE or CANCEL</li>"
			+ "<li><code>time</code>: a cron, checked on the time the alarm was raised (a leading <code>!</code> means NOT within)</li>"
			+ "</ul>"
			+ "Other keys: <code>to</code>, <code>cc</code>, <code>name</code>, <code>enabled</code> (true/false), <code>comment</code>.<br><br>"
			+ "<b>Several rules match:</b> the recipients of ALL of them are combined. A <code>fallback</code> rule is only used when no other rule matched.<br><br>"
			+ "<b>Skip alarms for some people</b> (the filters <code>AlarmWriterToMail.filter.*</code> are checked BEFORE the rules, and skip an alarm for everybody). "
			+ "Example: the Analytics team gets all alarms of its servers, even INFO; everyone else gets all servers, but no INFO:"
			+ "<pre>"
			+ "[\n"
			+ "  {#name#:#Analytics#, #serverName#:#ANALYTICS_.*#, #to#:#analytics@acme.com#},\n"
			+ "  {#name#:#Everyone#,  #serverName#:#.*#, #severity#:#(?!INFO).*#, #to#:#everyone@acme.com#}\n"
			+ "]"
			+ "</pre>"
			+ "Notes: a <code>fallback</code> rule gets the alarms that no rule matched (here the INFO alarms of other servers), so give it the same "
			+ "<code>severity</code> or leave it out. <code>(?!INFO).*</code> means everything but INFO; <code>WARNING|ERROR</code> would also skip <code>UNKNOWN</code>. "
			+ "For a DbxCentral group use <code>serverGroup</code> instead of <code>serverName</code>.<br><br>"
			+ "<b>A faulty rule</b> (unknown key, bad regexp or cron) is ignored, and logged as an ERROR. The other rules still work.<br>"
			+ "<b>Daily Summary Report:</b> rules with an alarm condition (alarmName, category, severity, state, action, time) are skipped.<br>"
			+ "<b>Tip:</b> in a configuration file a long value can be split over several lines, end each line (except the last) with a backslash."
			+ "</html>").replace('#', '"');
	                                                           
	public static final String  PROPKEY_from                   = "AlarmWriterToMail.from";
	public static final String  DEFAULT_from                   = "";
	                                                           
	public static final String  PROPKEY_subjectTemplate        = "AlarmWriterToMail.msg.subject.template";
//	public static final String  DEFAULT_subjectTemplate        = "${type}: ${serviceName} - ${severity} - ${alarmClassAbriviated} - ${extraInfo}";
//	public static final String  DEFAULT_subjectTemplate        = "${type}: ${serverDisplayName} - ${severity} - ${alarmClassAbriviated} - ${extraInfo}";
//	public static final String  DEFAULT_subjectTemplate        = "#if( $type == 'CANCEL' )[RESOLVED] ${serverDisplayName} - ${alarmClassAbriviated} - ${extraInfo} - lasted ${fullDuration}#else[${severity}] ${type}: ${serverDisplayName} - ${alarmClassAbriviated} - ${extraInfo}#end";
	// RAISE/RE-RAISE/CANCEL first (as before), then an icon: INFO=ℹ️, WARNING=⚠️, ERROR=red circle, CANCEL=✅
	public static final String  DEFAULT_subjectTemplate        = "<#if type == 'CANCEL'>CANCEL ✅: ${serverDisplayName} - ${alarmClassAbriviated} - ${extraInfo} - lasted ${fullDuration}"
	                                                           + "<#else>${type} <#if severity == 'ERROR'>🔴<#elseif severity == 'WARNING'>⚠️<#else>ℹ️</#if>: ${serverDisplayName} - ${alarmClassAbriviated} - ${extraInfo}</#if>";
	                                                           
	public static final String  PROPKEY_msgBodyTemplate        = "AlarmWriterToMail.msg.body.template";
	public static final String  DEFAULT_msgBodyTemplate        = createMsgBodyTemplate();

	public static final String  PROPKEY_msgBodyTemplateUseHtml = "AlarmWriterToMail.msg.body.template.default.html";
	public static final boolean DEFAULT_msgBodyTemplateUseHtml = true;

	
	public static final String  PROPKEY_username               = "AlarmWriterToMail.smtp.username";
	public static final String  DEFAULT_username               = "";
                                                               
	public static final String  PROPKEY_password               = "AlarmWriterToMail.smtp.password";
	public static final String  DEFAULT_password               = "";
                                                               
//	public static final String  PROPKEY_cc                     = "AlarmWriterToMail.cc";
//	public static final String  DEFAULT_cc                     = "";
                                                               
	public static final String  PROPKEY_smtpPort               = "AlarmWriterToMail.smtp.port";
	public static final int     DEFAULT_smtpPort               = -1;

	// The old (misspelled) names: still read when the 'smtp' key is not set
	@PropDoc(level = PropDoc.Level.ADVANCED, sensitive = true, desc = "The old (misspelled) name of `AlarmWriterToMail.smtp.password`, still read when that one is not set.", replacedBy = "AlarmWriterToMail.smtp.password")
	public static final String  PROPKEY_oldName_password       = "AlarmWriterToMail.smpt.password";

	@PropDoc(level = PropDoc.Level.ADVANCED, desc = "The old (misspelled) name of `AlarmWriterToMail.smtp.port`, still read when that one is not set.", replacedBy = "AlarmWriterToMail.smtp.port")
	public static final String  PROPKEY_oldName_smtpPort       = "AlarmWriterToMail.smpt.port";
                                                               
	public static final String  PROPKEY_sslPort                = "AlarmWriterToMail.ssl.port";
	public static final int     DEFAULT_sslPort                = -1;
                                                               
	public static final String  PROPKEY_useSsl                 = "AlarmWriterToMail.ssl.use";
	public static final boolean DEFAULT_useSsl                 = false;
                                                               
	public static final String  PROPKEY_startTls               = "AlarmWriterToMail.start.tls";
	public static final boolean DEFAULT_startTls               = false;
                                                               
	public static final String  PROPKEY_connectionTimeout      = "AlarmWriterToMail.smtp.connect.timeout";
	public static final int     DEFAULT_connectionTimeout      = -1;
	
	public static String createMsgBodyTemplate()
	{
		boolean useHtmlTemplate = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_msgBodyTemplateUseHtml, DEFAULT_msgBodyTemplateUseHtml);
		if (useHtmlTemplate)
			return createHtmlMsgBodyTemplate();
		else
			return createTextMsgBodyTemplate();
	}
	
//	public static String createTextMsgBodyTemplate()
//	{
//		return ""
//			+ "Type:     ${type}  (${duration})\n"
//			+ "\n"
//			+ "Server:   ${serviceName}\n"
//			+ "Alarm:    ${alarmClassAbriviated}\n"
//			+ "\n"
//			+ "Category: ${category}\n"
//			+ "Severity: ${severity}\n"
//			+ "State:    ${state}\n"
//			+ "\n"
//			+ "Info:     ${extraInfo}\n"
//			+ "Time:     ${crTimeStr}\n"
//			+ "\n"
//			+ "${description}\n"
//			+ "\n"
//			+ "${extendedDescription}\n"
//			;
//	}
	public static String createTextMsgBodyTemplate()
	{
		return ""
			+ "Type:      ${type}  (${duration})\n"
			+ "\n"
//			+ "Server:    ${serviceName}\n"
			+ "Server:    ${serverDisplayName}\n"
			+ "Alarm:     ${alarmClassAbriviated}\n"
			+ "Collector: ${serviceInfo}\n"
			+ "\n"
			+ "Category:  ${category}\n"
			+ "Severity:  ${severity}\n"
			+ "State:     ${state}\n"
			+ "\n"
			+ "Info:      ${extraInfo}\n"
			+ "Time:      ${crTimeStr}\n"
			+ "\n"
			+ "\n"
			+ "Alarm description:\n"
			+ "==================================================================\n"
			+ "${description}\n"
			+ "------------------------------------------------------------------\n"

			// Only on CANCEL -- how things look when the alarm went away (if the alarm sets it)
			+ "<#if type == 'CANCEL' && cancelDescription?has_content>\n"
			+ "\n"
			+ "At cancel:\n"
			+ "==================================================================\n"
			+ "${cancelDescription}\n"
			+ "------------------------------------------------------------------\n"
			+ "</#if>\n"

			// Summary of what is STILL ACTIVE, before the details (as in the HTML mail). Empty string when the summary is turned off.
			+ "<#if activeAlarmsSummaryText?has_content>\n"
			+ "\n"
			+ "\n"
			+ "${activeAlarmsSummaryText}\n"
			+ "</#if>\n"

			+ "<#if extendedDescription?has_content>\n"
			+ "\n"
			+ "\n"
			+ "Extended description:\n"
			+ "==================================================================\n"
			+ "${extendedDescription}\n"
			+ "------------------------------------------------------------------\n"
			+ "</#if>\n"
			;
	}
	public static String createHtmlMsgBodyTemplate()
	{
		// Tables and inline styles only (no <style>, no flexbox): Outlook (Word), Gmail and iPhone Mail show it the same way.
		// The look follows the Daily Summary Report mail: a banner in the severity color (CANCEL green), the description first, a short field list.
		return ""
			// Banner color, badge and headline, from type + severity (lines that only hold <#...> tags print nothing)
			+ "<#if type == 'CANCEL'>\n"
			+ "    <#assign bannerColor = '#198754'  badge = 'RESOLVED'  what = 'Alarm resolved'>\n"
			+ "<#elseif severity == 'ERROR'>\n"
			+ "    <#assign bannerColor = '#dc3545'  badge = severity    what = 'Alarm raised'>\n"
			+ "<#elseif severity == 'WARNING'>\n"
			+ "    <#assign bannerColor = '#e8710a'  badge = severity    what = 'Alarm raised'>\n"
			+ "<#else>\n"
			+ "    <#assign bannerColor = '#0d6efd'  badge = severity    what = 'Alarm raised'>\n"
			+ "</#if>\n"
			+ "<#if type == 'RE-RAISE'>\n"
			+ "    <#assign what = 'Alarm still active (re-raised ${reRaiseCount} times)'>\n"
			+ "</#if>\n"
			// One row in the field list: <@row 'Label'>value</@row>   (<#t>: no extra line break around the row)
			+ "<#macro row label>\n"
			+ "    <tr><td style='padding:3px 16px 3px 0; color:#5d6878; white-space:nowrap; vertical-align:top;'>${label}</td><td style='padding:3px 0; vertical-align:top;'><#nested></td></tr><#t>\n"
			+ "</#macro>\n"
			+ "<#assign muted = 'color:#8a94a3;'>\n"
			+ "<#assign heading = 'font-size:15px; font-weight:600; border-left:4px solid #8a94a3; padding-left:8px;'>\n"
			+ "<#assign box = 'margin-top:8px; padding:10px 12px; background:#f6f7f9; border:1px solid #e3e7ee; border-radius:5px; font-size:13px; overflow-x:auto;'>\n"
			+ "<html>\n"
			+ "<body style='margin:0; padding:0 10px; background:#ffffff;'>\n"
			+ "<table role='presentation' width='100%' cellpadding='0' cellspacing='0' style='border-collapse:collapse; font-family:\"Segoe UI\", Arial, Helvetica, sans-serif; font-size:14px; color:#1d2430;'>\n"

			// Banner
			+ "<tr><td style='background:${bannerColor}; padding:14px 18px; color:#ffffff;'>\n"
			+ "  <table role='presentation' width='100%' cellpadding='0' cellspacing='0' style='border-collapse:collapse;'><tr>\n"
			+ "    <td style='color:#ffffff; vertical-align:top;'>\n"
			+ "      <div style='font-size:12px; letter-spacing:1px; text-transform:uppercase;'>${what} &middot; ${Version.getAppName()}</div>\n"
			+ "      <div style='font-size:21px; font-weight:600; margin-top:2px;'>${serverDisplayName} &middot; ${alarmClassAbriviated}</div>\n"
			+ "      <div style='font-size:13px; margin-top:2px;'><#if extraInfo?has_content>${extraInfo} &nbsp;&middot;&nbsp; </#if><#if type == 'CANCEL'>was ${severity} &middot; lasted ${fullDuration}<#else>raised ${crTimeStr}</#if></div>\n"
			+ "    </td>\n"
			+ "    <td align='right' style='vertical-align:top; white-space:nowrap;'><span style='display:inline-block; background:#ffffff; color:${bannerColor}; font-weight:700; font-size:13px; padding:4px 10px; border-radius:4px;'>${badge}</span></td>\n"
			+ "  </tr></table>\n"
			+ "</td></tr>\n"

			// The description first (on CANCEL: how it looks now, if the alarm says so)
			+ "<#if type == 'CANCEL' && cancelDescription?has_content>\n"
			+ "<tr><td style='padding:14px 18px 2px; font-size:15px;'><b>At cancel:</b> ${cancelDescription}</td></tr>\n"
			+ "<tr><td style='padding:6px 18px 2px; font-size:13px; color:#5d6878;'><b>Was:</b> ${description}</td></tr>\n"
			+ "<#else>\n"
			+ "<tr><td style='padding:14px 18px 2px; font-size:15px;'>${description}</td></tr>\n"
			+ "</#if>\n"

			// Button to the period in DbxCentral
			+ "<#if dbxCentralUrl?has_content && dbxCentralUrl != '-unknown-'>\n"
			+ "<tr><td style='padding:12px 18px 2px;'>\n"
			+ "  <table role='presentation' cellpadding='0' cellspacing='0' style='border-collapse:collapse;'><tr>\n"
			+ "    <td style='background:#1d2430; border-radius:5px;'><a href='${dbxCentralUrl}' style='display:inline-block; padding:8px 14px; color:#ffffff; text-decoration:none; font-weight:600; font-size:13px;'>View the period in DbxCentral</a></td>\n"
			+ "  </tr></table>\n"
			+ "</td></tr>\n"
			+ "</#if>\n"

			// Short field list
			+ "<tr><td style='padding:14px 18px 2px;'>\n"
			+ "  <table role='presentation' cellpadding='0' cellspacing='0' style='border-collapse:collapse; font-size:13px;'>\n"
			+ "    <@row 'Server'><b>${serverDisplayName}</b></@row>\n"
			+ "    <@row 'Alarm'>${alarmClassAbriviated} &nbsp;<span style='${muted}'>(${severity}, category ${category}, state ${state})</span></@row>\n"
			+ "<#if extraInfo?has_content>\n"
			+ "    <@row 'Object'>${extraInfo}</@row>\n"
			+ "</#if>\n"
			+ "    <@row 'Collector'><span style='font-family:Consolas, \"Courier New\", monospace; font-size:12px;'>${serviceInfo}</span></@row>\n"
			+ "    <@row 'Raised'>${crTimeStr}</@row>\n"
			+ "<#if type == 'RE-RAISE'>\n"
			+ "    <@row 'Re-raised'>${reRaiseTimeStr} &nbsp;<span style='${muted}'>&middot; active for ${duration}</span></@row>\n"
			+ "</#if>\n"
			+ "<#if type == 'CANCEL'>\n"
			+ "    <@row 'Resolved'>${cancelTimeStr} &nbsp;<span style='${muted}'>&middot; lasted ${duration}</span></@row>\n"
			+ "</#if>\n"
			+ "<#if activeAlarmCount?has_content && activeAlarmCount != '-1'>\n"
			+ "    <@row 'Active alarms'>${activeAlarmCount}</@row>\n"
			+ "</#if>\n"
			+ "  </table>\n"
			+ "</td></tr>\n"

			// Summary of what is STILL ACTIVE (a table), before the details: it is short, the details can be long. Empty string when the summary is turned off.
			+ "<#if activeAlarmsSummaryHtml?has_content>\n"
			+ "<tr><td style='padding:16px 18px 2px;'>\n"
			+ "${activeAlarmsSummaryHtml}\n"
			+ "</td></tr>\n"
			+ "</#if>\n"

			// Details (the extended description, already HTML). On CANCEL: say if they are from the cancel or from the raise
			+ "<#if extendedDescription?has_content>\n"
			+ "<tr><td style='padding:16px 18px 2px;'>\n"
			+ "  <div style='${heading}'><#if type != 'CANCEL'>Details<#elseif extendedDescriptionAtCancel>Details at cancel<#else>Details when raised</#if></div>\n"
			+ "  <div style='${box}'>${extendedDescription}</div>\n"
			+ "</td></tr>\n"
			+ "</#if>\n"

			// Only on CANCEL, when the details above are from the raise: the last known description(s) (from the last re-raise)
			// (when the details were set at cancel, the last re-raise is the same picture one sample earlier: not shown)
			+ "<#if type == 'CANCEL' && !extendedDescriptionAtCancel && (reRaiseDescription?has_content || reRaiseExtendedDescription?has_content)>\n"
			+ "<tr><td style='padding:16px 18px 2px;'>\n"
			+ "  <div style='${heading}'>Last known before it was resolved</div>\n"
			+ "<#if reRaiseDescription?has_content>\n"
			+ "  <div style='margin-top:8px; font-size:13px;'>${reRaiseDescription}</div>\n"
			+ "</#if>\n"
			+ "<#if reRaiseExtendedDescription?has_content>\n"
			+ "  <div style='${box}'>${reRaiseExtendedDescription}</div>\n"
			+ "</#if>\n"
			+ "</td></tr>\n"
			+ "</#if>\n"

			// How to change the alarm: one line with a link to the alarm settings in DbxCentral (was a wide table of all options)
			+ "<tr><td style='padding:16px 18px 18px; font-size:12px; color:#5d6878; border-top:1px solid #edf0f4;'>\n"
			+ "<#if dbxCentralBaseUrl?has_content>\n"
			+ "  To change this alarm (threshold, severity, time range, turn it off): <a href='${dbxCentralBaseUrl}/config.html?srvName=${serviceName}&cm=${serviceInfo}' style='color:#2b5fb8;'>open the alarm settings in DbxCentral</a>.\n"
			+ "<#else>\n"
			+ "  To change this alarm (threshold, severity, time range, turn it off): see the alarm settings of <span style='font-family:Consolas, monospace;'>${serviceInfo}</span> in the collector's configuration.\n"
			+ "</#if>\n"
			+ "</td></tr>\n"

			+ "</table>\n"
			+ "</body>\n"
			+ "</html>\n"
			;
	}
}

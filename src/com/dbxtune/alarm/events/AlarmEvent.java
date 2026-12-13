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
package com.dbxtune.alarm.events;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.invoke.MethodHandles;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.alarm.writers.AlarmWriterAbstract;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;


public class AlarmEvent
extends Throwable
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private static final long serialVersionUID = 1L;

//	public static final String PROPKEY_AlarmDbxCentralBaseUrl = "alarm.dbxCentral.base.url";
//	public static final String DEFAULT_AlarmDbxCentralBaseUrl = ""; // NO DEFAULT
	
	public static String SERVICE_TYPE_GENERIC   = "GENERIC"; // probably only used in: AlarmEventCommunicationTimeout
	public static String SERVICE_TYPE_ASE       = "ASE";
	public static String SERVICE_TYPE_RS        = "REPSERVER";
	public static String SERVICE_TYPE_WSPEER    = "WS-PEER";
//	public static String SERVICE_TYPE_ORACLE    = "ORACLE";
//	public static String SERVICE_TYPE_SQLSERVER = "SQLSERVER";
//	public static String SERVICE_TYPE_POSTGRES  = "POSTGRES";

	public enum Severity
	{
		UNKNOWN, 
		
		/**
		 * Informational message <br>
		 * This is typically something that we do not care about
		 */
		INFO, 

		/**
		 * Warning message <br>
		 */
		WARNING, 

		/**
		 * Error message <br>
		 */
		ERROR
	};

	@PropDoc(desc = "What to do with the alarms of one alarm class (the class name, for example `AlarmEventLiteralSql`, `AlarmEventChattySession`, `AlarmEventLongRunningTransaction`). "
			+ "`ALARM` = send it to all alarm writers (mail, Teams, ...); `REPORT` = only record it (alarm history, DbxCentral, Daily Summary Report: flagged as FYI, whatever the severity); "
			+ "`ACCEPTED` = as REPORT, but the Daily Summary Report lists it without flagging it, so it no longer turns the report from NTR into FYI (a known finding you live with); "
			+ "`LOG` = only a WARNING in the errorlog. "
			+ "Default: `ALARM`, but `REPORT` for the design findings `AlarmEventLiteralSql` and `AlarmEventChattySession`. "
			+ "Read when the alarm is raised and stored with it: alarms already recorded keep their action.")
	public static final String PROPKEY_action = "<AlarmEventClass>.action";

	@PropDoc(desc = "Change the severity of the alarms of one alarm class (the class name, for example `AlarmEventLongRunningTransaction`): `INFO`, `WARNING` or `ERROR`. "
			+ "An alarm writer can skip INFO alarms (`<AlarmWriterName>.filter.skip.severity`), and the Daily Summary Report flags a sent alarm (action ALARM) by its severity: INFO = FYI, WARNING = WARNING, ERROR = ERROR "
			+ "(an alarm that is only recorded, action REPORT, is always FYI; to keep an alarm without flagging the report, use `<AlarmEventClass>.action=ACCEPTED`). Default: the severity the alarm class sets.")
	public static final String PROPKEY_severity = "<AlarmEventClass>.severity";

	@PropDoc(desc = "Change the category of the alarms of one alarm class (the class name): `OTHER`, `INTERNAL`, `CPU`, `DOWN`, `SPACE`, `SRV_CONFIG`, `LOCK`, `HADR` or `RPO`. "
			+ "Alarm writers can keep or skip alarms per category (`<AlarmWriterName>.filter.keep.category`, `<AlarmWriterName>.filter.skip.category`). Default: the category the alarm class sets.")
	public static final String PROPKEY_category = "<AlarmEventClass>.category";

	@PropDoc(unit = "seconds", desc = "Wait this many seconds before an alarm of this class (the class name) is raised: if it is cancelled within that time it is never raised "
			+ "(filters out short peaks, for example CPU). 0 = raise at once. Default: what the alarm class sets (most: 0).")
	public static final String PROPKEY_raiseDelay = "<AlarmEventClass>.raise.delay";

	/**
	 * What to do with an alarm of this class, property '&lt;AlarmEventClass&gt;.action' (eg 'AlarmEventChattySession.action=alarm')
	 */
	public enum Action
	{
		/** Send it to all alarm writers (mail, Teams, ...), the alarm history and the errorlog (as always) */
		ALARM,

		/** Only record it: alarm history (DbxCentral, Daily Summary Report) and the errorlog, no mail/Teams/... */
		REPORT,

		/** As REPORT (only recorded, not sent), but the Daily Summary Report lists it without flagging it (no FYI): a known finding you have accepted */
		ACCEPTED,

		/** Only a WARNING line in the errorlog */
		LOG
	};

	/**
	 * The default action for this alarm class: ALARM.<br>
	 * Override it in alarms that should only be recorded by default (design findings to fix in the code, not incidents to act on now), eg AlarmEventChattySession.
	 */
	public Action getDefaultAction()
	{
		return Action.ALARM;
	}

	/**
	 * The action for this alarm: property '&lt;AlarmEventClass&gt;.action', else {@link #getDefaultAction()}.<br>
	 * Read on every call, so a changed property is used at once. It is stored with the alarm (column 'alarmAction'), so DbxCentral and the Daily Summary Report show what was done.
	 */
	public Action getAction()
	{
		String prop = PROPKEY_action.replace("<AlarmEventClass>", getClass().getSimpleName());
		String val  = Configuration.getCombinedConfiguration().getProperty(prop, null);
		if (StringUtil.hasValue(val))
		{
			try { return Action.valueOf(val.trim().toUpperCase()); }
			catch (IllegalArgumentException e) { _logger.error("Problems parsing Action value '" + val + "' for the property '" + prop + "'. known values: " + StringUtil.toCommaStr(Action.values()) + ". Using the default."); }
		}
		return getDefaultAction();
	}

//	public static final int SEVERITY_UNKNOWN  = -1;
//	public static final int SEVERITY_INFO     = 0;
//	public static final int SEVERITY_WARNING  = 1;
//	public static final int SEVERITY_ERROR    = 2;
	
	public enum ServiceState
	{
		UNKNOWN, 
		
		/**
		 * UP <br>
		 * System is up and running, typically for a WARNING message
		 */
		UP, 
		
		/**
		 * AFFECTED <br>
		 * System is up and running, but some users <b>might</b> be affected, like BlockingLocks etc... 
		 */
		AFFECTED, 
		
		/**
		 * DOWN <br>
		 * System is down, all users are probably affected... 
		 */
		DOWN
	};
//	public static final int STATE_SERVICE_IS_UNKNOWN  = -1;
//	public static final int STATE_SERVICE_IS_UP       = 0;
//	public static final int STATE_SERVICE_IS_AFFECTED = 1;
//	public static final int STATE_SERVICE_IS_DOWN     = 2;

	public enum Category
	{
		/** Usnspecified */
		OTHER, 
		
		/** Only used for internal alarms etc */
		INTERNAL, 
		
		/** CPU Resources */
		CPU, 

		/** Some part is down */
		DOWN, 

		/** SPACE Utilization */
		SPACE, 

		/** Server Configuration */
		SRV_CONFIG, 

		/** LOCK */
		LOCK,

		/** HADR */
		HADR,

		/** RPO - Recovery Point Objective */
		RPO,
	};
	
	public static final int DEFAULT_raiseDelay = 0;

//	private static SimpleDateFormat _dateFormater = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
	
	protected String       _serviceType            = ""; // Typically the JDBC Connection.metadata.getProductName
	protected String       _serviceName            = ""; // Typically the servername
	protected String       _serviceInfo            = ""; 
//	protected Object       _extraInfo              = ""; // Why should this be Object...
	protected String       _extraInfo              = "";
	protected Category     _category               = Category.OTHER;
//	protected Category     _categoryDefault        = Category.OTHER;
	protected Severity     _severity               = Severity.INFO;
	protected ServiceState _state                  = ServiceState.UP;

	//think more about how to implement this... and how it should be configurable (property AlarmEventName.raiseDelay=### or parameter to the AlarmEvent - then configurable for every creator of the AlarmEvent)
//	protected int          _raiseDelayInSec        = 0; // Delay or Postpone a initial raise with X seconds... meaning that a cancel can within the timeframe = That the Alarm will be irrelevant/canceled/not-raised
	protected int          _raiseDelayInSec        = DEFAULT_raiseDelay; // wait with the raise event until X number of seconds has passed (usabe for CPU events or other "peak" things that happends, which we might want to filter out)  
//	protected int          _raiseDelayInSecDefault = 0;

	protected Severity     _originSeverity         = _severity;
	protected int          _originRaiseDelayInSec  = _raiseDelayInSec;
	
	protected String       _description             = "";
	protected String       _reRaiseDesc             = "";
	protected String       _cancelDesc              = ""; // Only filled in at CANCEL (by an AlarmDescriptionProvider): how things look when the alarm went away
	protected String       _extendedDesc            = "";
	protected String       _extendedDescHtml        = "";
	protected String       _reRaiseExtendedDesc     = "";
	protected String       _reRaiseExtendedDescHtml = "";
	protected Object       _data                    = null;
	protected Object       _reRaiseData             = null;

	// Sets the values (extended description etc) from the CURRENT data in the CM, at RAISE/RE-RAISE/CANCEL (see setAlarmDescriptionProvider())
	// NOTE: transient, since the active alarms are serialized to disk (AlarmHandler.saveAlarms), and we do not want CM's in there
	private transient AlarmDescriptionProvider _descProvider   = null;
	private transient CountersModel            _descProviderCm = null;

	// This will be created at "RAISE" (on "RE-RAISE" or "CANCEL" it will keep it's original UUID)
	protected UUID         _alarmUuid               = null;

//	protected long         _initialCrTime       = -1;
	protected int          _reRaiseCount        = 0;
	protected long         _reRaiseTime         = -1;
	protected long         _crTime              = -1;
	protected String       _crTimeStr           = "";
	protected long         _cancelTime          = -1;
	protected String       _cancelTimeStr       = "";
	protected int          _timeToLive          = -1; // Time To Live in Milliseconds

	protected Number       _crossedThreshold    = null;
	
	private int            _fullDurationAdjustmentInSec = 0;

	protected int          _activeAlarmCount    = -1;

	/** How many Active Alarms to we have in the AlarmHandler */
	public int  getActiveAlarmCount()          { return _activeAlarmCount; }
	public void setActiveAlarmCount(int count) { _activeAlarmCount = count; }

	public UUID getAlarmId()            { return _alarmUuid; }
	public void setAlarmId(String uuid) { _alarmUuid = UUID.fromString(uuid); }
	public void setAlarmId(UUID uuid)   { _alarmUuid = uuid; }

	/** 
	 * Get URL to view the current Alarm Period in DbxCentral
	 * @return a URL String
	 */
	public String getDbxCentralUrl()
	{
		long m1  = 60 * 1000; // 1 minutes in milliseconds. 
		long m5  = 5  * m1;   // 5 minutes in milliseconds. 
		long m15 = 15 * m1;   // 15 minutes in milliseconds. 

//		String dbxCentralBaseUrl = Configuration.getCombinedConfiguration().getProperty(PROPKEY_AlarmDbxCentralBaseUrl, DEFAULT_AlarmDbxCentralBaseUrl);

		String srvName           = private_getServerName();
		String startTime         = TimeUtils.toStringYmdHms(getCrTime() - m15); 
		String endTime           = TimeUtils.toStringYmdHms(getCrTime() + m15);
		String markTime          = TimeUtils.toStringYmdHms(getCrTime());
		String markStartTime     = TimeUtils.toStringYmdHms(getCrTime());
		String markEndTime       = TimeUtils.toStringYmdHms(getCrTime() + m5); // Well add at least 5 minute... to endTime (cancel will OVERRIDE) 

		// Typically in: CANCEL
		if ( ! isActive() )
		{
			endTime     = TimeUtils.toStringYmdHms(getCancelTime() + m15);
			markEndTime = TimeUtils.toStringYmdHms(getCancelTime());
		}

//		// Base URL
//		if (StringUtil.isNullOrBlank(dbxCentralBaseUrl))
//		{
//			dbxCentralBaseUrl = DailySummaryReportAbstract.getDbxCentralPublicBaseUrl();
//		}
		String dbxCentralBaseUrl = DailySummaryReportAbstract.getDbxCentralPublicBaseUrl();
		
		// Or should we "remove": 'markStartTime' and 'markEndTime' if the Alarm is ACTIVE ???
		
		String url = ""
				+ dbxCentralBaseUrl + "/graph.html"
				+ "?subscribe=false"
				+ "&sessionName="   + srvName
				+ "&startTime="     + startTime
				+ "&endTime="       + endTime
				+ "&markTime="      + markTime
				+ "&markStartTime=" + markStartTime
				+ "&markEndTime="   + markEndTime
				;

		return url;
	}
	private String private_getServerName()
	{
		// TODO: The the collectors ServerName from somewhere else than 'getServiceName()', ServiceName may NOT hold the server (for instance in RepServer WS, it holds the LDS.dbname)
		String srvName = getServiceName();
		return srvName;
	}
	
	/**
	 * If Writer/Sender should <b>always</b> send this alarm<br>
	 * The the "filter" functionality will be discarded/short-circuited 
	 * 
	 * @return true if we should always send, false if we should look at the "filter" settings.
	 */
	public boolean alwaysSend()
	{
		return false;
	}

	/**
	 * If it's an Alarm Raised, where we know that it's a "One Shot" Alarm that we don't need that a "check" has to be done
	 * How long the Alarms will live is dictated by TimeToLive before it can be cancelled
	 * <p>
	 * This method is primarily used by AlarmHandler.checkForCancelations()
	 * 
	 * @return 
	 */
	public boolean isAlwaysCancelable()
	{
		return false;
	}
	
	public boolean hasTimeToLive()        { return _timeToLive > 0; }
	public boolean hasTimeToLiveExpired()
	{
		if (_timeToLive <= 0)
			return true;

		long time = Math.max(getCrTime(), getReRaiseTime());
		return (System.currentTimeMillis() - time) > _timeToLive;
	}
	public long   getCrTime()                    { return _crTime; }
	public String getCrTimeStr()                 { return _crTimeStr; }
	public String getCrTimeIso8601()             { return TimeUtils.toStringIso8601(_crTime); }
	public long   getCrAgeInMs()                 
	{
		if (_cancelTime == -1)
			return System.currentTimeMillis() -_crTime;
		else
			return _cancelTime - _crTime;
	}

	public int  getRaiseDelayInSec()            { return _raiseDelayInSec; }  
	public void setRaiseDelayInSec(int sec)     { _raiseDelayInSec = sec;  }  
	public int  getRaiseDelayInMinutes()        { return _raiseDelayInSec / 60; }  
	public void setRaiseDelayInMinutes(int min) { _raiseDelayInSec = min * 60;  }  
	public boolean hasRaiseDelay()              { return _raiseDelayInSec > 0; }
	public boolean hasRaiseDelayExpired()
	{
		if (_raiseDelayInSec <= 0)
			return true;
		
		long msSinceCreation = (System.currentTimeMillis() - _crTime);
		return msSinceCreation > (_raiseDelayInSec * 1000);
	}
	
	public long   getReRaiseTime()        { return _reRaiseTime; }
	public String getReRaiseTimeStr()     { return _reRaiseTime <= 0 ? null : TimeUtils.toString(_reRaiseTime); }
	public String getReRaiseTimeIso8601() { return _reRaiseTime <= 0 ? null : TimeUtils.toStringIso8601(_reRaiseTime); }
	public void   setReRaiseTime()        { _reRaiseTime = System.currentTimeMillis(); }


	public long   getCancelTime()                { return _cancelTime; }
	public String getCancelTimeStr()             { return _cancelTimeStr; }
	public String getCancelTimeIso8601()         { return _cancelTime == -1 ? null : TimeUtils.toStringIso8601(_cancelTime); }
	public boolean isActive()                    { return _cancelTime == -1; }

	/** Get Time To Live in Milliseconds */
	public int  getTimeToLive()                  { return _timeToLive; }
	/** Set Time To Live in Milliseconds */
	public void setTimeToLive(int ttl)           { _timeToLive = ttl; }
	/** Set Time To Live in Milliseconds */
	public void setTimeToLive(long ttl)          { _timeToLive = (int)ttl; }

	public void setTimeToLive(CountersModel cm)
	{
		int ttl = -1;
		
		if (cm.getPostponeTime() > 0 && cm.isPostponeEnabled() )
		{
			int postponeTime = cm.getPostponeTime(); 
			if (postponeTime < 1000)
				postponeTime = postponeTime * 1000;

			// Get last sample interval, if not found: get the default sleep time... if the numbers are negative turn them into positive...
			int sampleInterval = (int)cm.getLastSampleInterval();
			if (sampleInterval <= 0)
				sampleInterval = cm.getCounterController().getDefaultSleepTimeInSec();
			if (sampleInterval < 1000)
				sampleInterval = sampleInterval * 1000;
			sampleInterval = Math.abs( sampleInterval ); 
			
			ttl = postponeTime + sampleInterval;
		}

		// If the CM is in the DEMAND list... then it's going to be refreshed on "next" try
		// But NOT for a one-shot external request (REST/Web UI "force refresh"), then the postpone time still applies
		if (cm.getCounterController().isCmInDemandRefreshList(cm.getName()) && ! cm.getCounterController().isCmInDemandRefreshListExternalOnly(cm.getName()))
			ttl = -1;

		setTimeToLive( ttl );
	}
	
	public String       getServiceType()                    { return _serviceType; }
	public String       getServiceName()                    { return _serviceName; }
	public String       getServiceInfo()                    { return _serviceInfo; }
//	public Object       getExtraInfo()                      { return _extraInfo; }
	public String       getExtraInfo()                      { return _extraInfo == null ? "" : _extraInfo; } // Return "" if NULL, since extraInfo is part of PrimaryKey in SQL PCS Storage
	public Category     getCategory()                       { return _category; }
	public Severity     getSeverity()                       { return _severity; }
	public ServiceState getState()                          { return _state; }
                                                            
	public String       getDescription()                    { return !hasRaiseDelay() ? _description : _description + " [raiseDelay=" + getRaiseDelayInSec() + "]"; }
	public String       getReRaiseDescription()             { return _reRaiseDesc; }
	/** Short text about how things look when the alarm was CANCELLED (set by an AlarmDescriptionProvider). "" if not set (null in alarm files written by older versions) */
	public String       getCancelDescription()              { return _cancelDesc == null ? "" : _cancelDesc; }
	public String       getExtendedDescription()            { return _extendedDesc; }
//	public String       getExtendedDescriptionHtml()        { return StringUtil.hasValue(_extendedDescHtml) ? _extendedDescHtml : StringUtil.toHtmlString(_extendedDesc); }
	public String       getExtendedDescriptionHtml()        { return StringUtil.hasValue(_extendedDescHtml) ? _extendedDescHtml : "<pre>" + _extendedDesc + "</pre>"; }
	public String       getReRaiseExtendedDescription()     { return _reRaiseExtendedDesc; }
//	public String       getReRaiseExtendedDescriptionHtml() { return StringUtil.hasValue(_reRaiseExtendedDescHtml) ? _reRaiseExtendedDescHtml : StringUtil.toHtmlString(_reRaiseExtendedDesc); }
	public String       getReRaiseExtendedDescriptionHtml() { return StringUtil.hasValue(_reRaiseExtendedDescHtml) ? _reRaiseExtendedDescHtml : "<pre>" + _reRaiseExtendedDesc + "</pre>"; }
	public Object       getData()                           { return _data; }
	public Object       getReRaiseData()                    { return _reRaiseData; }

//	public Category     getCategoryDefault()                { return _categoryDefault; }
//	public int          getRaiseDelayInSecDefault()         { return _raiseDelayInSecDefault; }

	public void         setDescription(String desc)                             { _description         = desc; }
	public void         setReRaiseDescription(String desc)                      { _reRaiseDesc         = desc; }
	public void         setCancelDescription(String desc)                       { _cancelDesc          = desc; }
	public void         setExtendedDescription(String desc, String html)        { _extendedDesc        = desc; _extendedDescHtml        = html; }
	public void         setReRaiseExtendedDescription(String desc, String html) { _reRaiseExtendedDesc = desc; _reRaiseExtendedDescHtml = html; }
	public void         setData(Object data)                                    { _data                = data; }
	public void         setReRaiseData(Object data)                             { _reRaiseData         = data; }

	/**
	 * Set a provider that sets the values of this alarm (extended description etc) from the <b>current</b> data in the CM.
	 * <p>
	 * The AlarmHandler calls it at RAISE, RE-RAISE and CANCEL. At CANCEL the CM holds the data from the sample where the alarm went away.
	 * See {@link AlarmDescriptionProvider} for details.
	 *
	 * @param cm        The CM that is passed to the provider (can be null)
	 * @param provider  The provider (null = no provider)
	 */
	public void setAlarmDescriptionProvider(CountersModel cm, AlarmDescriptionProvider provider)
	{
		_descProviderCm = cm;
		_descProvider   = provider;
	}

	/** @return The provider, null if none. Always null for an alarm restored from disk, until it is re-raised (it is not serialized). */
	public AlarmDescriptionProvider getAlarmDescriptionProvider()   { return _descProvider; }

	/** @return The CM passed to setAlarmDescriptionProvider() */
	public CountersModel            getAlarmDescriptionProviderCm() { return _descProviderCm; }

	/**
	 * Called by the AlarmHandler: if this alarm has a provider, let it set the values for this phase.<br>
	 * Never throws: a problem in the provider must never stop the alarm from being sent.
	 */
	public void callAlarmDescriptionProvider(AlarmDescriptionProvider.AlarmPhase phase)
	{
		if (_descProvider == null)
			return;

		String extDescBefore     = _extendedDesc;
		String extDescHtmlBefore = _extendedDescHtml;
		try
		{
			_descProvider.setValues(_descProviderCm, this, phase);
		}
		catch (Throwable t)
		{
			_logger.warn("Problems in the AlarmDescriptionProvider at " + phase + " for Alarm '" + getAlarmClassAbriviated() + "'. The alarm will still be sent. " + getMessage() + ". Caught: " + t, t);
		}

		// The CANCEL message shows these as the details "at cancel" (otherwise they are from when the alarm was raised)
		if (AlarmDescriptionProvider.AlarmPhase.CANCEL.equals(phase))
			_extendedDescSetAtCancel = !java.util.Objects.equals(extDescBefore, _extendedDesc) || !java.util.Objects.equals(extDescHtmlBefore, _extendedDescHtml);
	}

	/** true if the AlarmDescriptionProvider set new details (extended description) at CANCEL: they show how it looks when the alarm went away */
	private boolean _extendedDescSetAtCancel = false;

	/** true if the details (extended description) are from the CANCEL (not from when the alarm was raised). Not a bean getter: not written to JSON. */
	public boolean extendedDescriptionSetAtCancel()
	{
		return _extendedDescSetAtCancel;
	}

	

	public Number getCrossedThreshold()
	{
		return _crossedThreshold;
	}
	public void setCrossedThreshold(Number threshold)
	{
		_crossedThreshold = threshold;
	}


	/**
	 * If the alarm is Raised X seconds after the actual "incident" has happened, due to a high time threshold, this will adjust the "Full Duration" field.
	 * <p>
	 * For example: This may be used when a "long running transaction/statement" or similar has crossed a "time" threshold<br>
	 * If the Alarm is Raised after 30 minutes (threshold is 30 minutes), and then canceled 5 minutes later
	 * <ul>
	 *   <li>The <b>Alarm Duration</b> will be 5 minutes</li>
	 *   <li>But the <b>Full Duration</b> will be 35 minutes</li>
	 * </ul>
	 * <p>
	 * So setting this value will help the person that reads the Alarm to see the "real" duration without <i>thinking</i> 
	 * 
	 * @param seconds
	 */
	public void setFullDurationAdjustmentInSec(int seconds)
	{
		_fullDurationAdjustmentInSec = seconds;
	}
	/** get value set by: {@link #setFullDurationAdjustmentInSec()} */
	public int getFullDurationAdjustmentInSec()
	{
		return _fullDurationAdjustmentInSec;
	}
	/** if setFullDurationAdjustmentInSec() is NOT zero */
	public boolean hasFullDurationAdjustment()
	{
		return _fullDurationAdjustmentInSec != 0;
	}
	
	/** 
	 * For how long has this Alarm been active. <br>
	 * If {@link #setFullDurationAdjustmentInSec()} has NOT been set it will simply call {@link #getDuration()}<br>
	 * Otherwise it will add the "Full Duration Adjustment In Seconds" to the Duration Time.
	 * <p>
	 * it will be displayed as "[HH:]MM:SS" where hours only will be displayed if the alarm has been active for over an hour 
	 */ 
	public String getFullDuration()
	{
		return getFullDuration(false);
	}
	/** 
	 * For how long has this Alarm been active. <br>
	 * If {@link #setFullDurationAdjustmentInSec()} has NOT been set it will simply call {@link #getDuration()}<br>
	 * Otherwise it will add the "Full Duration Adjustment In Seconds" to the Duration Time.
	 * <p>
	 * it will be displayed as "[HH:]MM:SS" where hours only will be displayed if the alarm has been active for over an hour
	 * 
	 * @param addExtraInfo    Adds some extra information to the output: (MM:SS)  and the Number of seconds it was adjusted with  
	 */ 
	public String getFullDuration(boolean addExtraInfo)
	{
		// Get Alarm Creation time in ms
		long ageInMs = getCrAgeInMs();

		// Add "adjustment"
		if ( hasFullDurationAdjustment() )
			ageInMs += getFullDurationAdjustmentInSec() * 1000;

		// Format the MS to a more readable
		String retStr = TimeUtils.msToTimeStr("%?HH[:]%MM:%SS", ageInMs);

		// Add a 'HH:MM:SS' or 'MM:SS' description
		String timeDesc = (ageInMs > 3600 * 1000) ? "HH:MM:SS" : "MM:SS";
		retStr += " (" + timeDesc + ")"; 

		// Add some more info
		if (addExtraInfo && hasFullDurationAdjustment())
		{
			retStr += " -- Added/Adjusted " + getFullDurationAdjustmentInSec() + " Seconds to the Alarm Raise Time"; 
		}

		return retStr; 
	}

//	/** 
//	 * For how long has this Alarm been active. it will be displayed as "[HH:]MM:SS" where hours only will be displayed if the alarm has been active for over an hour 
//	 */ 
//	public String getDuration()
//	{ 
//		return getAlarmDuration(); 
//	}

	/** 
	 * For how long has this Alarm been active. it will be displayed as "[HH:]MM:SS" where hours only will be displayed if the alarm has been active for over an hour 
	 */ 
	public String getAlarmDuration()
	{
		long ageInMs = getCrAgeInMs();

		// Format the MS to a more readable
		String retStr = TimeUtils.msToTimeStr("%?HH[:]%MM:%SS", ageInMs);

		// Add a 'HH:MM:SS' or 'MM:SS' description
		String timeDesc = (ageInMs > 3600 * 1000) ? "HH:MM:SS" : "MM:SS";
		retStr += " (" + timeDesc + ")"; 

		return retStr;
	}

	
	public void markCancel()
	{
		_cancelTime    = System.currentTimeMillis();
//		_cancelTimeStr = _dateFormater.format(new Date(_cancelTime));
		_cancelTimeStr = TimeUtils.toString(_cancelTime);
	}

//	public String getAlarmClassNameShort()
//	{
//		String alarmClass = this.getClass().getName();
//		return alarmClass.substring( alarmClass.lastIndexOf('.')+1 );
//	}
	public String getAlarmClass()
	{
		return this.getClass().getSimpleName();
	}
	/** SAme as getAlarmClass(), but it removes "AlarmEvent" from the name */
	public String getAlarmClassAbriviated()
	{
		return this.getClass().getSimpleName().replace("AlarmEvent", "");
	}


//	public AlarmEvent(String serviceType, String serviceName, String serviceInfo, Object extraInfo, int severity, int state, String desc) 
//	{
//		// This will provide us with a stacktrace if we want to look at that later...
//		super();
//
//		_serviceType  = (serviceType == null) ? "" : serviceType;
//		_serviceName  = (serviceName == null) ? "" : serviceName;
//		_serviceInfo  = (serviceInfo == null) ? "" : serviceInfo;
//		_extraInfo    = (extraInfo   == null) ? "" : extraInfo;
//		_severity     = severity;
//		_state        = state;
//		_description  = (desc        == null) ? "" : desc;;
//	}
	public AlarmEvent(String serviceType, String serviceName, String serviceInfo, Object extraInfo, Category category, Severity severity, ServiceState state, String desc, Number crossedThreshold) 
	{
		// This will provide us with a stacktrace if we want to look at that later...
		super();

		_crTime       = System.currentTimeMillis();
//		_crTimeStr    = _dateFormater.format(new Date(_crTime));
		_crTimeStr    = TimeUtils.toString(_crTime);
		_timeToLive   = -1;

		_serviceType  = (serviceType == null) ? "" : serviceType;
		_serviceName  = (serviceName == null) ? "" : serviceName;
		_serviceInfo  = (serviceInfo == null) ? "" : serviceInfo;
		_extraInfo    = (extraInfo   == null) ? "" : extraInfo.toString();
		_category     = category;
		_severity     = severity;
		_state        = state;
		_description  = (desc        == null) ? "" : desc;;
		
		_crossedThreshold = crossedThreshold;

		_category     = category;
//		_categoryDefault         = category; // Set default values so we can check for changes/overrides later on
//		_raiseDelayInSecDefault  = 0;        // Set default values so we can check for changes/overrides later on
		
		// Get UserDefined: 'severity' properties
		_originSeverity = _severity;
		_severity = getDefaultProperty_severity();

		// Get UserDefined: 'category' properties
		_category = getDefaultProperty_category();

		// Get UserDefined: 'raiseDelay' properties
		_raiseDelayInSec = getDefaultProperty_raiseDelay();
		
		// Assign a ID for the Alarm (possibly use Time Based UUID instead of random) 
		_alarmUuid = UUID.randomUUID();
	}

	/** get default property for 'severity', override this to set any new default that is class specific, or use property 'className.severity=SeverityEnumStr' */
	protected Severity getDefaultProperty_severity()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		
		String udSeverityProp = PROPKEY_severity.replace("<AlarmEventClass>", getClass().getSimpleName());
		String udSeverity     = conf.getProperty(udSeverityProp, null);
		if (StringUtil.hasValue(udSeverity))
		{
			if (_logger.isDebugEnabled())
				_logger.debug(getAlarmClassAbriviated() + ": Overriding/Reading default value of '" + _severity + "' for 'Severity' using property '" + udSeverityProp + "' with value '" + udSeverity + "'. for: " + this.getMessage());

			try {
				return Severity.valueOf(udSeverity);
			} catch (IllegalArgumentException e) {
				_logger.error("Problems parsing Severity Value '" + udSeverity + "' for the property '" + udSeverityProp + "'. known values: " + StringUtil.toCommaStr(Severity.values()) + ". Caught: " + e);
			}
		}
		return _severity;
	}

	/** get default property for 'category', override this to set any new default that is class specific, or use property 'className.category=CategoryEnumStr' */
	protected Category getDefaultProperty_category()
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		
		String udCategoryProp = PROPKEY_category.replace("<AlarmEventClass>", getClass().getSimpleName());
		String udCategory     = conf.getProperty(udCategoryProp, null);
		if (StringUtil.hasValue(udCategory))
		{
			if (_logger.isDebugEnabled())
				_logger.debug(getAlarmClassAbriviated() + ": Overriding/Reading default value of '" + _category + "' for 'category' using property '" + udCategoryProp + "' with value '" + udCategory + "'. for: " + this.getMessage());

			try {
				return Category.valueOf(udCategory);
			} catch (IllegalArgumentException e) {
				_logger.error("Problems parsing Category Value '" + udCategory + "' for the property '" + udCategoryProp + "'. known values: " + StringUtil.toCommaStr(Category.values()) + ". Caught: " + e);
			}
		}
		return _category;
	}

	/** get default property for 'raiseDelay', override this to set any new default that is class specific, or use property 'className.raise.delay=seconds' */
	protected int getDefaultProperty_raiseDelay()
	{
		Configuration conf = Configuration.getCombinedConfiguration();

		String udRaiseDelayInSecProp = PROPKEY_raiseDelay.replace("<AlarmEventClass>", getClass().getSimpleName());
		int    udRaiseDelayInSec     = conf.getIntProperty(udRaiseDelayInSecProp, -1);
		if (udRaiseDelayInSec != -1)
		{
			if (_logger.isDebugEnabled())
				_logger.debug(getAlarmClassAbriviated() + ": Overriding/Reading default value of '" + _raiseDelayInSec + "' for 'raiseDelayInSec' using property '" + udRaiseDelayInSecProp + "' with value '" + udRaiseDelayInSec + "'. for: " + this.getMessage());

			return udRaiseDelayInSec;
		}
		return _raiseDelayInSec;
	}
	
	/**
	 * This could be good for Short TEXT Messages etc...<br>
	 * <pre>
	 * yyyy-MM-dd HH:mm:ss.SSS - AseTune - SERVERNAME - module - INFO - UP - AlarmType - message
	 * </pre>
	 * @return
	 */
	public String getShortMessage()
	{
		return getCrTimeStr() 
				+ " - " + getServiceType()  // AseTune
				+ " - " + getServiceName()  // servername
				+ " - " + getExtraInfo()    // ...
				+ " - " + getCategory()     // ...
				+ " - " + getSeverity()     // INFO/WARNING/ERROR
				+ " - " + getState()        // UP/AFFECTED/DOWN
				+ " - " + getAlarmClassAbriviated()  // SrvDown/RunQueueLength/OsLoadAverage/RunningTransaction/HighCpuUtilization/FullTranLog/BlockingLock/...
				+ " - " + getDescription()
				;
	}

	@Override
	public String toString()
	{
		SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss.SSS");
		String alarmClass    = this.getClass().getSimpleName();
		String crTime        = sdf.format(new Date(_crTime));
//		String initialCrTime = "-none-";
//		if (_initialCrTime > 0)
//			initialCrTime = sdf.format(new Date(_initialCrTime));

		String duration = TimeUtils.msToTimeStr("%MM:%SS.%ms", getCrAgeInMs() );

		return "AlarmEvent: class=" + StringUtil.left("'" + alarmClass        + "',", 40)
			+ " serviceType="       + StringUtil.left("'" + _serviceType      + "',", 15)
			+ " serviceName="       + StringUtil.left("'" + _serviceName      + "',", 40)
			+ " serviceInfo="       + StringUtil.left("'" + _serviceInfo      + "',", 20)
			+ " extraInfo="         + StringUtil.left("'" + _extraInfo        + "',", 30)
			+ " category="          + StringUtil.left("'" + _category         + "',", 10)
			+ " severity="          + StringUtil.left("'" + _severity         + "',", 10)
			+ " state="             + StringUtil.left("'" + _state            + "',", 25)
			+ " repeatCnt="         + StringUtil.left("'" + _reRaiseCount     + "',", 3+3)
			+ " duration="          + StringUtil.left("'" + duration          + "',", 9+3)
//			+ " initialCrTime="     + StringUtil.left("'" + initialCrTime     + "',", 12+3)
			+ " crTime="            + StringUtil.left("'" + crTime            + "',", 12+3)
			+ " timeToLive="        + StringUtil.left("'" + _timeToLive       + "',", 5+3)
			+ " description: "      + getDescription();
	}
	
	@Override
	public String getMessage()
	{
		SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss.SSS");
		String alarmClass    = this.getClass().getSimpleName();
		String crTime        = sdf.format(new Date(_crTime));

		String duration = TimeUtils.msToTimeStr("%MM:%SS.%ms", getCrAgeInMs() );

		return "AlarmEvent: class=" + "'" + alarmClass        + "',"
			+ " serviceType="       + "'" + _serviceType      + "',"
			+ " serviceName="       + "'" + _serviceName      + "',"
			+ " serviceInfo="       + "'" + _serviceInfo      + "',"
			+ " extraInfo="         + "'" + _extraInfo        + "',"
			+ " category="          + "'" + _category         + "',"
			+ " severity="          + "'" + _severity         + "',"
			+ " state="             + "'" + _state            + "',"
			+ " repeatCnt="         + "'" + _reRaiseCount     + "',"
			+ " duration="          + "'" + duration          + "',"
			+ " crTime="            + "'" + crTime            + "',"
			+ " timeToLive="        + "'" + _timeToLive       + "',"
			+ " description: "      + getDescription();
	}
	
//	public static String severityToString(int severity)
//	{
//		switch (severity)
//		{
//		case SEVERITY_UNKNOWN:   return "UNKNOWN";
//		case SEVERITY_INFO:      return "INFO";
//		case SEVERITY_WARNING:   return "WARNING";
//		case SEVERITY_ERROR:     return "ERROR";
//		}
//		return "UNKNOWN-severity-id-" + severity;
//	}
//	
//	public static String stateToString(int state)
//	{
//		switch (state)
//		{
//		case STATE_SERVICE_IS_UNKNOWN:  return "SERVICE_IS_UNKNOWN";
//		case STATE_SERVICE_IS_UP:       return "SERVICE_IS_UP";
//		case STATE_SERVICE_IS_DOWN:     return "SERVICE_IS_DOWN";
//		case STATE_SERVICE_IS_AFFECTED: return "SERVICE_IS_AFFECTED";
//		}
//		return "UNKNOWN-state-id-" + state;
//	}
	
//	public void setRaiseRepeatValues(AlarmEvent existing)
//	{
//		if (existing == null)
//			return;
//
//		// increment counter
//		_raiseRepeatCount = existing._raiseRepeatCount + 1;
//
//		// set the initial CreationTime
//		_initialCrTime = (existing._initialCrTime > 0 ? existing._initialCrTime : existing._crTime);
//	}

//	private String getDisableAlarmMessage(String status, String job_name, String dbmsSrvName)
//	{
//		String msg = ""
//				+ "Totaly disable alarms for CM '" + CM_NAME + "': "             + replaceCmAndColName(PROPKEY_ALARM_isSystemAlarmsEnabled             , status) + "=false" + "\n"
//				+ "Totaly disable alarms for '" + status + "' on all servers: "  + replaceCmAndColName(PROPKEY_ALARM_isSystemAlarmsForColumnEnabled    , status) + "=false" + "\n"
//				+ "Alarm should only be enabled on specific time: "              + replaceCmAndColName(PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, status) + "=_crontab_str_" + "\n"
//				+ "Disable ALL '" + status + "' for this servers: "              + PROPKEY_alarm_RUNNING_LONG_SkipSrv     + "=(" + dbmsSrvName + "|someOtherSrv)" + "\n"
//				+ "Disable job_name='" + job_name + "' on ALL servers: "         + DEFAULT_alarm_RUNNING_LONG_SkipJobName + "=(" + job_name    + "|some other job name)" + "\n"
//				+ "Allow ALL '" + status + "' but only on this servers: "        + PROPKEY_alarm_RUNNING_LONG_ForSrv      + "=(" + dbmsSrvName + "|someOtherSrv)" + "\n"
//				+ "Allow job_name='" + job_name + "' but only on this servers: " + PROPKEY_alarm_RUNNING_LONG_ForJobName  + "=(" + job_name    + "|some other job name)" + "\n"
//				;
//
//		return msg;
//	}
	public String getAlarmOptions()
	{
		return _alarmOptions;
	}
	public void setAlarmOptions(String alarmOptions)
	{
		_alarmOptions = alarmOptions;
	}
	private String _alarmOptions = "";
	public String createAlarmOptionsMessage(CountersModel cm, String firedAlarmName)
	{
		if (StringUtil.isNullOrBlank(firedAlarmName))
			return "";

		if (cm == null)
			return "";

		// Place all alarms that starts with the name in this list: so "SomeName", "SomeName Option1", "SomeName Option2" will be in this list.
		List<CmSettingsHelper> list = new ArrayList<>();

		if ("ALL".equals(firedAlarmName))
		{
			list.addAll(cm.getLocalAlarmSettings());
		}
		else
		{
			List<CmSettingsHelper> allAlarms = cm.getLocalAlarmSettings();
			for (CmSettingsHelper sh : allAlarms)
			{
				String name = sh.getName();
				
				if (name.equals(firedAlarmName) || name.startsWith(firedAlarmName + " "))
					list.add(sh);
			}
		}

		if (list.isEmpty())
			return "";

		Configuration conf = Configuration.getCombinedConfiguration();

//		String propKeyCmEnabled       = cm.replaceCmName      (CountersModel.PROPKEY_ALARM_isSystemAlarmsEnabled                             );
		String propKeyAlarmEnabled    = cm.replaceCmAndColName(CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnEnabled    , firedAlarmName);
		String propKeyAlarmTimeRange  = cm.replaceCmAndColName(CountersModel.PROPKEY_ALARM_isSystemAlarmsForColumnInTimeRange, firedAlarmName);
		String propKeySeverity        = PROPKEY_severity  .replace("<AlarmEventClass>", getClass().getSimpleName());
		String propKeyRaiseDelayInSec = PROPKEY_raiseDelay.replace("<AlarmEventClass>", getClass().getSimpleName());

//		String propDefCmEnabled       = "" + CountersModel.DEFAULT_ALARM_isAlarmsEnabled;
		String propDefAlarmEnabled    = "" + CountersModel.DEFAULT_ALARM_isSystemAlarmsEnabled;
		String propDefAlarmTimeRange  = "" + CountersModel.DEFAULT_ALARM_isSystemAlarmsForColumnInTimeRange;
		
//		String propValCmEnabled       = conf.getProperty(propKeyCmEnabled);
		String propValAlarmEnabled    = conf.getProperty(propKeyAlarmEnabled);
		String propValAlarmTimeRange  = conf.getProperty(propKeyAlarmTimeRange);

		StringBuilder sb = new StringBuilder();

		// Table with extra styling to be used by both Mail Clients (Outlook and ios Mail) and Bootstrap for the Web Browser
		sb.append("<table border='1' cellpadding='3' class='table table-sm table-bordered table-hover alarm-disable-message'> \n");
		sb.append("<thead class='table-light'> \n");
		sb.append("  <tr bgcolor='#e9ecef' style='background-color:#e9ecef;'> \n");
		sb.append("    <th style='background-color:#e9ecef;'>Name</th> \n");
		sb.append("    <th style='background-color:#e9ecef;'>Value</th> \n");
		sb.append("    <th style='background-color:#e9ecef;'>Default</th> \n");
		sb.append("    <th style='background-color:#e9ecef;'>Property</th> \n");
		sb.append("    <th style='background-color:#e9ecef;'>Description</th> \n");
		sb.append("  </tr> \n");
		sb.append("</thead> \n");

		sb.append("<tbody> \n");
		// Add Static members
		//                         Name                  Value                  Default Value                Property                Description
		//                         -------------------   ---------------------  ---------------------        ---------------------   ---------------------------------------------------------
//		addAlarmOptionTableRow(sb, "isAlarmEnabledAtCm", propValCmEnabled     , propDefCmEnabled           , propKeyCmEnabled      , "Enable/Disable ALL alarm(s) for this CM");
		addAlarmOptionTableRow(sb, "isAlarmEnabled"    , propValAlarmEnabled  , propDefAlarmEnabled        , propKeyAlarmEnabled   , "Enable/Disable This Alarm.");
		addAlarmOptionTableRow(sb, "timeRangeCron"     , propValAlarmTimeRange, propDefAlarmTimeRange      , propKeyAlarmTimeRange , "At what time the alarm can fire.");
		addAlarmOptionTableRow(sb, "Severity"          , _severity        + "", _originSeverity        + "", propKeySeverity       , "Change the Severity {INFO|WARNING|ERROR} of this alarm.  INFO msg can be filtetered out by the writer");
		addAlarmOptionTableRow(sb, "RaiseDelay"        , _raiseDelayInSec + "", _originRaiseDelayInSec + "", propKeyRaiseDelayInSec, "Change the Raise Delay of this alarm. Can be used to delay the Raise for a while");
		addAlarmOptionTableRow(sb, "Action"            , getAction()      + "", getDefaultAction() + "", PROPKEY_action.replace("<AlarmEventClass>", getClass().getSimpleName()), "What to do with this alarm {ALARM|REPORT|ACCEPTED|LOG}. ALARM=send to all alarm writers (mail, Teams...), REPORT=only record it (alarm history, DbxCentral, Daily Summary Report), ACCEPTED=as REPORT, but the Daily Summary Report does not flag it (a known finding you live with), LOG=only a WARNING in the errorlog");

		// Add a "separator"
		sb.append("<tr> <td nowrap colspan='5'>").append("<b>&emsp;&emsp;&emsp;&lt;&lt;&lt; Below: Alarm Specific Settings &gt;&gt;&gt;</b>").append("</td> </tr> \n");

		// Add Alarm specifics
		for (CmSettingsHelper entry : list)
		{
			addAlarmOptionTableRow(sb, entry.getName(), entry.getStringValue(), entry.getDefaultValue(), entry.getPropName(), entry.getDescription());
		}
		
		// What Configuration file are we using (ReadOnly/Shared and SAVE)
		if (Configuration.hasInstance(Configuration.PCS) || Configuration.hasInstance(Configuration.NOGUI_SAVE))
		{
			sb.append("<tr> <td nowrap colspan='5'>").append("<b>&emsp;&emsp;&emsp;&lt;&lt;&lt; Below: Known Configuration Files &gt;&gt;&gt;</b>").append("</td> </tr> \n");
			
			if (Configuration.hasInstance(Configuration.PCS))
			{
				String filename = Configuration.getInstance(Configuration.PCS).getFilename();
				if (StringUtil.hasValue(filename))
					sb.append("<tr> <td>NO-GUI <b>Read</b> Config</td> <td nowrap colspan='4'>").append("<code>").append(filename).append("</code>").append("</td> </tr> \n");
			}

			if (Configuration.hasInstance(Configuration.NOGUI_SAVE))
			{
				String filename = Configuration.getInstance(Configuration.NOGUI_SAVE).getFilename();
				if (StringUtil.hasValue(filename))
					sb.append("<tr> <td>NO-GUI <b>Save</b> Config</td> <td nowrap colspan='4'>").append("<code>").append(filename).append("</code>").append("</td> </tr> \n");
			}
		}

		sb.append("</tbody> \n");
		sb.append("</table> \n");

//		// What Configuration file are we using (ReadOnly/Shared and SAVE)
//		if (Configuration.hasInstance(Configuration.PCS) || Configuration.hasInstance(Configuration.NOGUI_SAVE))
//		{
//			sb.append("<br> \n");
//			sb.append("<b>Known Configuration Files:</b><br> \n");
//			
//			if (Configuration.hasInstance(Configuration.PCS))
//			{
//				String filename = Configuration.getInstance(Configuration.PCS).getFilename();
//				sb.append("&emsp;&bull; Using NO-GUI <b>Read</b> Config file: <code>").append(filename).append("</code> <br> \n");
//			}
//			if (Configuration.hasInstance(Configuration.NOGUI_SAVE))
//			{
//				String filename = Configuration.getInstance(Configuration.NOGUI_SAVE).getFilename();
//				sb.append("&emsp;&bull; Using NO-GUI <b>Save</b> Config file: <code>").append(filename).append("</code> <br> \n");
//			}
//		}

		// Add a Link to the Web UI
		String dbxCentralBaseUrl = AlarmWriterAbstract.static_getDbxCentralUrl();
		sb.append("<br>\n");
		sb.append("<a href='").append(dbxCentralBaseUrl).append("/config.html")
			.append("?srvName=").append(_serviceName)
			.append("&cm=")     .append(cm.getName())
			.append("&alarm=")  .append(firedAlarmName)
			.append("&param=")  .append(firedAlarmName)
			.append("' target='_blank'>Open Web UI to Change Alarms</a>\n");
		
		String htmlTable = sb.toString();
		
		setAlarmOptions(htmlTable);

		return getAlarmOptions();
	}
	private void addAlarmOptionTableRow(StringBuilder sb, String name, String value, String defaultVal, String propName, String desc)
	{
		// Escape some chars... Note: Some browsers will still print: |it&apos;s| instead of |it's| 
		if (desc != null)
		{
//			desc = desc.replace("'" , "&#39;");
			desc = desc.replace("'" , "&apos;");
			desc = desc.replace("\"", "&quot;");
			desc = desc.replace("&" , "&amp;");
			desc = desc.replace("<" , "&lt;");
			desc = desc.replace(">" , "&gt;");
		}

		sb.append("<tr>");
		sb.append("<td nowrap title='" + desc + "'>").append(name      ).append("</td>");
		sb.append("<td nowrap>")                     .append(value     ).append("</td>");
		sb.append("<td nowrap>")                     .append(defaultVal).append("</td>");
		sb.append("<td nowrap><code>")               .append(propName  ).append("</code></td>");
		sb.append("<td nowrap>")                     .append(desc      ).append("</td>");
		sb.append("</tr> \n");
	}
	

	
	public void incrementReRaiseCount()
	{
		// increment counter
		_reRaiseCount++;
	}
	public int getReRaiseCount()
	{
		return _reRaiseCount;
	}
	public void setReRaiseCount(int count)
	{
		// increment counter
		_reRaiseCount = count;
	}

	public String stackTraceToString(Throwable t) 
	{
		StringWriter writer = new StringWriter();
		t.printStackTrace(new PrintWriter(writer));
		return writer.toString();
	}

	// hashCode() is generated with Eclipse
	@Override
	public int hashCode()
	{
		final int prime = 31;
		int result = 1;
		result = prime * result + ((_serviceType == null) ? 0 : _serviceType.hashCode());
		result = prime * result + ((_serviceName == null) ? 0 : _serviceName.hashCode());
		result = prime * result + ((_serviceInfo == null) ? 0 : _serviceInfo.hashCode());
		result = prime * result + ((_extraInfo   == null) ? 0 : _extraInfo  .hashCode());
		result = prime * result + ((_category    == null) ? 0 : _category   .hashCode());
		result = prime * result + ((_severity    == null) ? 0 : _severity   .hashCode());
		result = prime * result + ((_state       == null) ? 0 : _state      .hashCode());
		return result;
	}

	// equals() is generated with Eclipse
	@Override
	public boolean equals(Object obj)
	{
		if ( this == obj )
			return true;

		if ( obj == null )
			return false;

		if ( getClass() != obj.getClass() )
			return false;

		AlarmEvent other = (AlarmEvent) obj;

		// _serviceType
		if ( _serviceType == null )
		{
			if ( other._serviceType != null )
				return false;
		}
		else if ( !_serviceType.equals(other._serviceType) )
			return false;

		// _serviceName
		if ( _serviceName == null )
		{
			if ( other._serviceName != null )
				return false;
		}
		else if ( !_serviceName.equals(other._serviceName) )
			return false;

		// _serviceInfo
		if ( _serviceInfo == null )
		{
			if ( other._serviceInfo != null )
				return false;
		}
		else if ( !_serviceInfo.equals(other._serviceInfo) )
			return false;

		// _extraInfo
		if ( _extraInfo == null )
		{
			if ( other._extraInfo != null )
				return false;
		}
		else if ( !_extraInfo.equals(other._extraInfo) )
			return false;

		// _category
		if ( _category != other._category )
			return false;

		// _severity
		if ( _severity != other._severity )
			return false;

		// _state
		if ( _state != other._state )
			return false;

		return true;
	}

//	@Override
//	public boolean equals(Object obj) 
//	{
//		if (this == obj)
//			return true;
//
//		if (obj instanceof AlarmEvent) 
//		{
//			AlarmEvent ae = (AlarmEvent) obj;
//
//			if (   this._serviceType.equals(ae._serviceType) 
//			    && this._serviceName.equals(ae._serviceName)
//			    && this._serviceInfo.equals(ae._serviceInfo)
//			    && this._extraInfo  .equals(ae._extraInfo)
//			    && this._severity   .equals(ae._severity)
//			    && this._state      .equals(ae._state)
//			   )
//			{
//				return true;
//			}
//			else
//			{
//				return false;
//			}
//		}
//		return false;
//	}
	
//	/**
//	 * get id of AlarmEvent by calculating hash for individual elements, hash that and return a String<br>
//	 * This could for example be used externally to check for ID's of alarms (but for the moment it do NOT include TIME... so lets think more)
//	 * <p>
//	 * NOTE: NOT YET TESTED, so use with caution
//	 */
//	public String getHashId()
//	{
//		ByteBuffer byteBuffer = ByteBuffer.allocate(32); // 4 bytes per field, so 32 bytes covers 8 fields
//		byteBuffer.putInt(Objects.hashCode(_serviceType));
//		byteBuffer.putInt(Objects.hashCode(_serviceName));
//		byteBuffer.putInt(Objects.hashCode(_serviceInfo));
//		byteBuffer.putInt(Objects.hashCode(_extraInfo));
//		byteBuffer.putInt(Objects.hashCode(_category));
//		byteBuffer.putInt(Objects.hashCode(_severity));
//		byteBuffer.putInt(Objects.hashCode(_state));
//		byteBuffer.putInt(Objects.hashCode(null)); // reserved for future field typicall _crDate or similar to make it unique
//		
////		super.setId(DigestUtils.sha512Hex(byteBuffer.array())); 
//		String hashId = DigestUtils.sha512Hex(byteBuffer.array()); 
//		byteBuffer.clear();
//		
//		return hashId;
//	}
	
}

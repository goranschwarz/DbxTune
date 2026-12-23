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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.cm;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;

import com.dbxtune.ICounterController;
import com.dbxtune.IGuiController;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.AlarmEventDbmsVersionString;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.graph.TrendGraphDataPoint;
import com.dbxtune.graph.TrendGraphDataPoint.LabelType;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;

public abstract class CmSummaryAbstract
extends CountersModel
{
	private static final long serialVersionUID = 1L;

	/** Role in a replicated setup (HADR, streaming replication, ...) */
	public enum ServerRole
	{
		/** Not a standby. Also a server without any standby, where the DBMS does not tell the difference */
		PRIMARY,
		/** Standby / replica: gets its changes from another server */
		STANDBY,
		/** Known to have no standby */
		STANDALONE,
		/** Could not be read, or this DBMS (or version) is not supported */
		UNKNOWN;

		/** null, blank or something else = UNKNOWN */
		public static ServerRole fromString(String str)
		{
			for (ServerRole role : values())
				if (role.name().equalsIgnoreCase(str))
					return role;
			return UNKNOWN;
		}
	}

	/**
	 * The role at the last sample, so it follows a failover (the DbmsVersionInfo is only read at connect).
	 * Override it where the summary has the role.
	 */
	public ServerRole getServerRole()
	{
		return ServerRole.UNKNOWN;
	}

	/**
	 * The Summary CM is ALWAYS refreshed (all implementations override isRefreshable() to return true), so it is always active.
	 * <p>
	 * Without this it reported false (and was shown as "disabled" in the web UI) when the NoGui config file has
	 * 'CmSummary.persistCounters=false', since CounterCollectorThreadNoGui calls setActive(false) on all such CM's at startup.
	 */
	@Override
	public boolean isActive()
	{
		return true;
	}

	/**
	 * The Summary CM is ALWAYS saved to the recording database (PCS).
	 * <p>
	 * In NO-GUI mode it already was (it is always refreshed, and every refreshed CM is added to the PersistContainer),
	 * but this reported false, so the web UI showed "Not saved" when the NoGui config file has
	 * 'CmSummary.persistCounters=USE_DEFAULT:false' (the default was false for all CM's). In GUI mode
	 * (CounterCollectorThreadGui) this decides if the Summary is recorded, so there the Summary is now always recorded.
	 */
	@Override
	public boolean isPersistCountersEnabled()
	{
		return true;
	}

	@Override
	public boolean getDefaultIsPersistCountersEnabled()
	{
		return true;
	}

	/**
	 * @param name                        Name of the Counter Model
	 * @param groupName                   Name of the Group this counter belongs to, can be null
	 * @param sql                         SQL Used to grab a sample from the counter data
	 * @param pkList                      A list of columns that will be used during diff calculations to lookup values in previous samples
	 * @param diffColumns                 Columns to do diff calculations on
	 * @param pctColumns                  Columns that is to be considered as Percent calculated columns, (they still need to be apart of diffColumns)
	 * @param monTables                   What monitor tables are accessed in this query, used for TOOLTIP lookups
	 * @param dependsOnRole               Needs following role(s)
	 * @param dependsOnConfig             Check that these configurations are above 0
	 * @param dependsOnVersion            What version of ASE do we need to sample for this CounterModel
	 * @param dependsOnCeVersion          What version of ASE-CE do we need to sample for this CounterModel
	 * @param negativeDiffCountersToZero  if diff calculations is negative, reset the counter to zero.
	 * @param systemCm                    Is this a system CM
	 * @param defaultPostponeTime         default postpone time
	 */
	public CmSummaryAbstract
	(
			ICounterController counterController,
			IGuiController     guiController,
			String       name,
			String       groupName,
			String       sql,
			List<String> pkList,
			String[]     diffColumns,
			String[]     pctColumns,
			String[]     monTables,
			String[]     dependsOnRole,
			String[]     dependsOnConfig,
			long         dependsOnVersion,
			long         dependsOnCeVersion,
			boolean      negativeDiffCountersToZero,
			boolean      systemCm,
			int          defaultPostponeTime
	)
	{
		super(counterController, guiController, name, groupName, sql, pkList, diffColumns, pctColumns, monTables, dependsOnRole, dependsOnConfig, dependsOnVersion, dependsOnCeVersion, negativeDiffCountersToZero, systemCm, defaultPostponeTime);

//		addPostRefreshTrendGraphs(); // This needs to be done later... after the 'guiController' has been assigned (which is done in the CmSummary's constructor)
	}

	public static final String GRAPH_NAME_CM_REFRESH_TIME = "CmRefreshTime";
	
	protected void addPostRefreshTrendGraphs()
	{
		addTrendGraph(GRAPH_NAME_CM_REFRESH_TIME,
			"Counter Model Refresh Time in milliseconds", 	                                // Menu CheckBox text
			"Counter Model Refresh Time in milliseconds (Summary)", // Label 
			TrendGraphDataPoint.createGraphProps(TrendGraphDataPoint.Y_AXIS_SCALE_LABELS_MILLISEC, CentralPersistReader.SampleType.MAX_OVER_SAMPLES),
			null, 
			LabelType.Dynamic,
			TrendGraphDataPoint.Category.OTHER,
			false, // is Percent Graph
			false, // visible at start
			0,     // graph is valid from Server Version. 0 = All Versions; >0 = Valid from this version and above 
			-1);   // minimum height
	}

	public void postAllRefreshUpdateGraphData(LinkedHashMap<String, CountersModel> refreshedCms)
	{
		TrendGraphDataPoint cmRefrshTimeTgdp = getTrendGraphData(GRAPH_NAME_CM_REFRESH_TIME);

		if (cmRefrshTimeTgdp != null)
		{
			// Should we use 'refreshedCms' or should we try to figure out some other way (meaning: some CM's are not always refreshed due to postpone, and should they still be reported...) 
			// We could "remember" all CM names that has ever been refreshed and add 0 for the ones that was NOT in the "refreshedCms"... But then we need to clear that cache on "disconnect"
			// For the moment: just go with "refreshedCms" if that is passed...
			
			Collection<CountersModel> cmList = refreshedCms != null ? refreshedCms.values() : getCounterController().getCmList();

			// get number of "slots" we should allocate for: 'data' and 'labels'
			int slotCount = 0;
			for (CountersModel cm : cmList)
			{
				if ( cm == null )
					continue;

				if ( ! cm.isActive() )
					continue;
				
//				if ( ! cm.refresh() )
//					continue;
				
				slotCount++;
			}

			// Add ONE slot for "Total"
			slotCount++;
			long totalMs = 0;
			
			
			Double[] data  = new Double[ slotCount ];
			String[] label = new String[ slotCount ];

			int i = 1; // Start at 1, saving Slot[0] for 'Total'
			for (CountersModel cm : cmList)
			{
				if ( cm == null )
					continue;

				if ( ! cm.isActive() )
					continue;

				long refreshTimeMs = cm.getSqlRefreshTime() + cm.getLcRefreshTime();

				label[i] = cm.getName();
				data [i] = Double.valueOf(refreshTimeMs);

				totalMs += refreshTimeMs;
				i++;
			}

			// Add "Total" at slot[0]
			label[0] = "Total";
			data [0] = Double.valueOf(totalMs);

			// Set the values
			cmRefrshTimeTgdp.setDataPoint(this.getTimestamp(), label, data);
		}
	}
	

	//-------------------------------------------------------------------------
	//-- DBMS start time
	//-------------------------------------------------------------------------

	/**
	 * Name of the column that holds the time the DBMS was started, null if this Summary does not have one.<br>
	 * Override this in the DBMS specific CmSummary.
	 */
	protected String getDbmsStartTimeColumnName()
	{
		return null;
	}

	/**
	 * When the DBMS was started, from the last sample of this CM.
	 * <p>
	 * Used for example when the alarm 'SrvDown' is cancelled, to tell if the DBMS was restarted or not.
	 *
	 * @return null if not known (this DBMS has no such column, or there is no data)
	 */
	public Timestamp getDbmsStartTime()
	{
		String colName = getDbmsStartTimeColumnName();
		if (colName == null || ! hasAbsData())
			return null;

		return getAbsValueAsTimestamp(0, colName, (Timestamp) null);
	}


	//-------------------------------------------------------------------------
	//-- Below is stuff for: sendAlarmRequest()
	//-------------------------------------------------------------------------

	/** simple member to save the DBMS version string, so we can check for changes... NOTE: this should be cleared from: reset() */
	private String _lastVersionString = ""; 
	
	@Override
	public void reset()
	{
		super.reset();
		_lastVersionString = "";
	}

	/** Alarm property name */
	public static final String  PROPKEY_alarm_DbmsVersionStringChanged = "CmSummary.alarm.system.if.dbmsVersionString.changed";
	public static final boolean DEFAULT_alarm_DbmsVersionStringChanged = true;

	/**
	 * 
	 * @param colName   Name of the column that holds the DBMS Version String
	 */
	protected void doAlarmIfDbmsVersionStringWasChanged(String colName)
	{
		if (StringUtil.isNullOrBlank(colName))
			throw new RuntimeException("doAlarmIfDbmsVersionStringWasChanged(): colName='" + colName + "'. It cant be empty...");

		if (isSystemAlarmsForColumnEnabledAndInTimeRange("DbmsVersionStringChanged"))
		{
			boolean isCheckEnabled = Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_alarm_DbmsVersionStringChanged, DEFAULT_alarm_DbmsVersionStringChanged);
			if (isCheckEnabled)
			{
				String currentVersionString = getAbsString(0, colName, true, "");
				String tmpLastVersionString = _lastVersionString;

				// SQL Server / Azure SQL... Only keep first line of @@version
				if (currentVersionString != null)
				{
					currentVersionString = currentVersionString.trim();
					if (currentVersionString.startsWith("Microsoft SQL "))
					{
						int firstNewline = currentVersionString.indexOf('\n');
						if (firstNewline != -1)
							currentVersionString = currentVersionString.substring(0, firstNewline).trim();
					}
				}

				// Alarm when the version string is DIFFERENT from the previous sample (not on the first sample: there is nothing to compare with)
				// NOTE: The old code only remembered the version when it already had one (so it never did), and it compared with equals() (which would alarm on every sample)
				boolean doAlarm = false;
				if (StringUtil.hasValue(currentVersionString))
				{
					if (StringUtil.hasValue(_lastVersionString) && ! currentVersionString.equals(_lastVersionString))
						doAlarm = true;

					_lastVersionString = currentVersionString;
				}

				if (doAlarm)
				{
					AlarmEvent ae = new AlarmEventDbmsVersionString(this, tmpLastVersionString, currentVersionString);

					// Information about how to disable this alarm
					ae.createAlarmOptionsMessage(this, "DbmsVersionStringChanged");

					AlarmHandler.getInstance().addAlarm( ae );
				}
			}
		}
	}

	/**
	 * Add "DbmsVersionStringChanged" alarm to the list of known alarms
	 * 
	 * @param list        The list to which we want to add it to (in null, then a new List will be created and returned, hence the caller needs to read the returned list)
	 * @param colName     Name of the column name where 'DBMS Version String' is located
	 * @return
	 */
	public List<CmSettingsHelper> addAlarmSettings_DbmsVersionStringChanged(List<CmSettingsHelper> list, String colName)
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		// If the input list is NOT passed, then create a new one (note the caller needs to read the *returned* list...
		if (list == null)
			list = new ArrayList<>();
		
		list.add(new CmSettingsHelper("DbmsVersionStringChanged", CmSettingsHelper.Type.IS_ALARM_SWITCH, PROPKEY_alarm_DbmsVersionStringChanged, Boolean.class, conf.getBooleanProperty(PROPKEY_alarm_DbmsVersionStringChanged, DEFAULT_alarm_DbmsVersionStringChanged), DEFAULT_alarm_DbmsVersionStringChanged, "If '" + colName + "' string was changed, then send 'AlarmEventDbmsVersionString'." ));

		return list;
	}
}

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
import java.util.ArrayList;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.Version;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.utils.Configuration;


public class AlarmWriterToApplicationLog 
extends AlarmWriterAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	/*---------------------------------------------------
	** PRIVATE Methods
	**---------------------------------------------------
	*/

	/*---------------------------------------------------
	** IAlarmWriter Methods
	**---------------------------------------------------
	*/
	@Override public boolean isCallReRaiseEnabled() { return false; }
	@Override public void    printConfig() {}
	@Override public void    printFilterConfig() {}
	@Override public boolean doAlarm(AlarmEvent ae) { return true; }
	@Override public List<CmSettingsHelper> getAvailableFilters() { return new ArrayList<CmSettingsHelper>(); }

	@Override
	public String getDescription()
	{
		return "Internally used to write to the application log of " + Version.getAppName();
	}
	
	@Override
	public void init(Configuration conf) 
	throws Exception 
	{
		super.init(conf);

		_logger.info("Initializing the AlarmHandler.AlarmWriter component named '" + getName() + "'.");
	}

	@Override
	public List<CmSettingsHelper> getAvailableSettings()
	{
		ArrayList<CmSettingsHelper> list = new ArrayList<>();
		return list;
	}

	@Override
	public void raise(AlarmEvent alarmEvent) 
	{
		if (alarmEvent == null)
			return;

		// '<AlarmEventClass>.action': say why no mail/Teams/... came
		switch (alarmEvent.getAction())
		{
			case LOG:    _logger.warn("AlarmHandler: -----RAISE-----: (action=LOG: only logged, not sent and not in the alarm history) " + alarmEvent.getMessage()); break;
			case REPORT: _logger.info("AlarmHandler: -----RAISE-----: (action=REPORT: only in the alarm history and the Daily Summary Report, not sent) " + alarmEvent.getMessage()); break;
			case ACCEPTED: _logger.info("AlarmHandler: -----RAISE-----: (action=ACCEPTED: only in the alarm history and the Daily Summary Report (not flagged), not sent) " + alarmEvent.getMessage()); break;
			default:     _logger.info("AlarmHandler: -----RAISE-----: " + alarmEvent.getMessage());
		}
	}

	@Override
	public void reRaise(AlarmEvent alarmEvent) 
	{
		if (alarmEvent == null)
			return;
		_logger.info("AlarmHandler: -----RE-RAISE--: " + alarmEvent.getMessage());
	}

	/**
	 * A alarm has been canceled by the AlarmHandler
	 */
	@Override
	public void cancel(AlarmEvent alarmEvent) 
	{
		if (alarmEvent == null)
			return;

		switch (alarmEvent.getAction())
		{
			case LOG:    _logger.warn("AlarmHandler: -----CANCEL-----: (action=LOG: only logged, not sent and not in the alarm history) " + alarmEvent.getMessage()); break;
			case REPORT: _logger.info("AlarmHandler: -----CANCEL-----: (action=REPORT: only in the alarm history and the Daily Summary Report, not sent) " + alarmEvent.getMessage()); break;
			case ACCEPTED: _logger.info("AlarmHandler: -----CANCEL-----: (action=ACCEPTED: only in the alarm history and the Daily Summary Report (not flagged), not sent) " + alarmEvent.getMessage()); break;
			default:     _logger.info("AlarmHandler: -----CANCEL-----: " + alarmEvent.getMessage());
		}
	}

	@Override 
	public void endOfScan(List<AlarmEvent> activeAlarms) 
	{
	}
}

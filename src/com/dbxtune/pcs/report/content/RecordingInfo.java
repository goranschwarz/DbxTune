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
package com.dbxtune.pcs.report.content;

import java.io.IOException;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.Version;
import com.dbxtune.alarm.AlarmHandler;
import com.dbxtune.alarm.events.AlarmEvent;
import com.dbxtune.alarm.events.AlarmEventDbmsVersionString;
import com.dbxtune.config.dbms.HostMonOsInfoConfigText;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.PersistWriterBase;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.NumberUtils;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.TimeUtils;

public class RecordingInfo
extends ReportEntryAbstract
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private Timestamp _startTimeTs = null;
	private Timestamp _endTimeTs   = null;
	private String    _startTime   = null;
	private String    _endTime     = null;
	private String    _duration    = null;
	private String    _startDay    = null;

	private Exception _problem     = null;

	private String    _dbmsVersionString;
	private String    _dbmsVersionStringMin;
	private String    _dbmsVersionStringMax;
	private Timestamp _dbmsVersionStringChangeTime;
	private String    _dbmsServerName;
	private String    _dbmsDisplayName;
	private String    _dbmsStartTimeStr;
	private String    _dbmsStartTimeInDaysStr;

	private Map<String, String> _dbmsOtherInfoMap;
	
	private String _reportVersion    = Version.getAppName() + ", Version: " + Version.getVersionStr() + ", Build: " + Version.getBuildStr();
	private String _recordingVersion = null;
	
	private int    _recordingSampleTime = -1;

	private String _osCoreInfo   = "";
	private String _osMemoryInfo = "";

	/** Normalized 'Key: value' pairs from ConfigText 'HostMonOsInfo' (empty if not recorded) */
	private Map<String, String> _hostMonOsInfo = new LinkedHashMap<>();

	private boolean _isHostMonitoringEnabled = false;
	private String  _hostMonitorHostname;

	private String _dbxSampleTimeInSec = "";
	private String _dbxCfgFile         = "";
	private String _dbxLogFile         = "";
	private String _dbxCmInfo          = "";
	private String _dbxCfgInfo         = "";

	public RecordingInfo(DailySummaryReportAbstract reportingInstance)
	{
		super(reportingInstance);
	}

	public Timestamp getStartTimeTs()         { return _startTimeTs; } 
	public Timestamp getEndTimeTs()           { return _endTimeTs; } 
	public String    getStartTime()           { return _startTime; } 
	public String    getEndTime()             { return _endTime; } 
	public String    getDuration()            { return _duration; } 
	public String    getStartDay()            { return _startDay; } 
	public String    getDbmsVersionString()   { return _dbmsVersionString; } 
	public String    getDbmsServerName()      { return _dbmsServerName; } 
	public String    getDbmsDisplayName()     { return _dbmsDisplayName; } 
	
	public String    getOsCoreInfo()             { return _osCoreInfo; }
	public String    getOsMemoryInfo()           { return _osMemoryInfo; }
	public String    getHostMonitorHostname()    { return _hostMonitorHostname; }
	public boolean   isHostMonitoringEnabled()   { return _isHostMonitoringEnabled; }

	public String    getDbxSampleTimeInSec()     { return _dbxSampleTimeInSec; }
	public String    getDbxCfgFile()             { return _dbxCfgFile; }
	public String    getDbxLogFile()             { return _dbxLogFile; }
	public String    getDbxCmInfo()              { return _dbxCmInfo; }
	public String    getDbxCfgInfo()             { return _dbxCfgInfo; }

	@Override
	public boolean hasMinimalMessageText()
	{
		return true;
	}

	@Override
	public boolean hasShortMessageText()
	{
		return true;
	}

//	@Override
//	public void writeShortMessageText(Writer w)
//	throws IOException
//	{
//		writeMessageText(w);
//	}

	@Override
	public void writeMessageText(Writer sb, MessageType messageType)
	throws IOException
	{
		String blankTableRow = "  <tr> <td>&nbsp;</td> <td>&nbsp;</td> <td>&nbsp;</td> </tr>\n";
		String tdBullet      = "<td>&emsp;&bull;&nbsp;</td>";    // Bull
//		String tdBullet      = "<td>&emsp;&rArr;&nbsp;</td>";    // rightwards double arrow
//		String tdBullet      = "<td>&emsp;&#9679;&nbsp;</td>";   // BLACK CIRCLE
//		String tdBullet      = "<td>&emsp;&#10063;&nbsp;</td>";  // LOWER RIGHT DROP-SHADOWED WHITE SQUARE
		
		if (_startTime == null)
		{
			sb.append("Can't get start/end time <br>\n");
		}
		else
		{
			sb.append("<style type='text/css'>         \n");
			sb.append("    table.recording-info td     \n");
			sb.append("    {                           \n");
			sb.append("         border-width: 0px;     \n");
			sb.append("         padding: 1px;          \n");
			sb.append("    }                           \n");
			sb.append("    table.recording-info tr:nth-child(even) \n");
			sb.append("    {                           \n");
//			sb.append("         background-color: white !important; \n");
			sb.append("         background-color: transparent; \n");
			sb.append("    }                           \n");
			sb.append("</style> \n");

			sb.append("<br>\n");

			sb.append("<table class='recording-info'>\n");

			sb.append("  <tr> " + tdBullet + " <td><b>Recording was Made Using:   </b></td> <td>" + _recordingVersion      + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>The Report is Produced by : </b></td> <td>" + _reportVersion         + "</td> </tr>\n");
			if (getReportingInstance().hasReportPeriod())
			{
				sb.append(blankTableRow);
				sb.append("  <tr> " + tdBullet + " <td><b>Report Period Begin Time: </b></td> <td>" + getReportingInstance().getReportPeriodBeginTime() + "</td> </tr>\n");
				sb.append("  <tr> " + tdBullet + " <td><b>Report Period End Time    </b></td> <td>" + getReportingInstance().getReportPeriodEndTime()   + "</td> </tr>\n");
				sb.append("  <tr> " + tdBullet + " <td><b>Report Period Duration:   </b></td> <td>" + getReportingInstance().getReportPeriodDuration()  + "</td> </tr>\n");
			}
			else
			{
				sb.append(blankTableRow);
				sb.append("  <tr> " + tdBullet + " <td><b>Report Period: </b></td> <td> Full day</td> </tr>\n");
			}
			sb.append(blankTableRow);
			sb.append("  <tr> " + tdBullet + " <td><b>Recording Start Day:        </b></td> <td>" + _startDay               + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Recording Start Date:       </b></td> <td>" + _startTime              + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Recording End  Date:        </b></td> <td>" + _endTime                + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Recording Duration:         </b></td> <td>" + _duration               + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Recording Sample Time:      </b></td> <td>" + _recordingSampleTime    + "</td> </tr>\n");

			sb.append(blankTableRow);
			sb.append("  <tr> " + tdBullet + " <td><b>DBMS Server Name:           </b></td> <td>" + _dbmsServerName         + "</td> </tr>\n");
			if (StringUtil.hasValue(_dbmsDisplayName))
				sb.append("  <tr> " + tdBullet + " <td><b>DBMS Display Name:      </b></td> <td>" + _dbmsDisplayName        + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>DBMS Version String:        </b></td> <td>" + _dbmsVersionString      + "</td> </tr>\n");

			// If the version String was changed during the recording...
			// So we experienced an UPGRADE... Lets make a notice about that...
			if (_dbmsVersionStringChangeTime != null)
			{
				sb.append(blankTableRow);
				sb.append("  <tr> " + tdBullet + " <td bgcolor='red'><b>DBMS Version String CHANGE Time: </b></td> <td>" + _dbmsVersionStringChangeTime + "</td> </tr>\n");
				sb.append("  <tr> " + tdBullet + " <td bgcolor='red'><b>DBMS MIN Version String:         </b></td> <td>" + _dbmsVersionStringMin        + "</td> </tr>\n");
				sb.append("  <tr> " + tdBullet + " <td bgcolor='red'><b>DBMS MAX Version String:         </b></td> <td>" + _dbmsVersionStringMax        + "</td> </tr>\n");
				
				// Also send alarm about this
				if (AlarmHandler.hasInstance())
				{
					AlarmEvent ae = new AlarmEventDbmsVersionString(_dbmsServerName, "DSR:" + this.getClass().getSimpleName(), _dbmsVersionStringMin, _dbmsVersionStringMax);

					// Information about how to disable this alarm
					//ae.createAlarmOptionsMessage(this, "???");

					AlarmHandler.getInstance().addAlarm(ae);
				}
			}
			
			sb.append(blankTableRow);
   			sb.append("  <tr> " + tdBullet + " <td><b>DBMS Last Restart at Time:  </b></td> <td>" + _dbmsStartTimeStr       + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>DBMS Last Restart in Days:  </b></td> <td>" + _dbmsStartTimeInDaysStr + "</td> </tr>\n");

			if (_dbmsOtherInfoMap != null && !_dbmsOtherInfoMap.isEmpty())
			{
				sb.append(blankTableRow);
				for (Entry<String, String> entry : _dbmsOtherInfoMap.entrySet())
				{
		   			sb.append("  <tr> " + tdBullet + " <td><b>" + entry.getKey() + ":  </b></td> <td>" + entry.getValue()   + "</td> </tr>\n");
				}
			}

			// Exact OS info from Host Monitoring (ConfigText 'HostMonOsInfo')
			if ( ! _hostMonOsInfo.isEmpty() )
			{
				String osName  = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_OS_NAME       , "");
				String osVer   = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_OS_VERSION    , "");
				String kernel  = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_KERNEL_BUILD  , "");
				String arch    = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_ARCHITECTURE  , "");
				String hw      = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_HARDWARE      , "");
				String virt    = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_VIRTUALIZATION, "");
				String cpu     = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_CPU_MODEL     , "");
				String sockets = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_CPU_SOCKETS   , "");
				String cores   = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_CPU_CORES     , "");
				String threads = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_CPU_THREADS   , "");
				String memory  = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_MEMORY_TOTAL  , "");
				String boot    = _hostMonOsInfo.getOrDefault(HostMonOsInfoConfigText.KEY_LAST_BOOT     , "");

				// 'Ubuntu 22.04.4 LTS' already holds '22.04', so only add the version when it's not part of the name
				String osStr  = Stream.of(osName, osName.contains(osVer) ? "" : osVer, kernel.isEmpty() ? "" : "kernel/build " + kernel, arch)
						.filter(StringUtil::hasValue).collect(Collectors.joining(", "));
				String hwStr  = Stream.of(hw, virt.isEmpty() || "none".equals(virt) ? "" : "virtualization: " + virt)
						.filter(StringUtil::hasValue).collect(Collectors.joining(", "));
				String cpuStr = Stream.of(cpu,
						sockets.isEmpty() ? "" : "sockets=" + sockets,
						cores  .isEmpty() ? "" : "cores="   + cores,
						threads.isEmpty() ? "" : "threads=" + threads)
						.filter(StringUtil::hasValue).collect(Collectors.joining(", "));

				sb.append(blankTableRow);
				sb.append("  <tr> " + tdBullet + " <td><b>Operating System:         </b></td> <td>" + osStr  + "</td> </tr>\n");
				if (StringUtil.hasValue(hwStr))         sb.append("  <tr> " + tdBullet + " <td><b>OS Hardware:              </b></td> <td>" + hwStr  + "</td> </tr>\n");
				if (StringUtil.hasValue(cpuStr))        sb.append("  <tr> " + tdBullet + " <td><b>OS CPU:                   </b></td> <td>" + cpuStr + "</td> </tr>\n");
				if (StringUtil.hasValue(memory))        sb.append("  <tr> " + tdBullet + " <td><b>OS Memory:                </b></td> <td>" + memory + "</td> </tr>\n");
				if (StringUtil.hasValue(boot))          sb.append("  <tr> " + tdBullet + " <td><b>OS Last Boot:             </b></td> <td>" + boot   + "</td> </tr>\n");
			}

			// OS info: CORE Count, MEMORY ...
			if (StringUtil.hasValue(_osCoreInfo) || StringUtil.hasValue(_osMemoryInfo))
			{
				if (StringUtil.hasValue(_dbmsDisplayName) && _dbmsDisplayName.contains("SQL Server"))
				{
					sb.append(blankTableRow);
					sb.append("  <tr> " + tdBullet + " <td><b>OS Core Info:            </b></td> <td>" + _osCoreInfo   + "</td> </tr>\n");
					sb.append("  <tr> " + tdBullet + " <td><b>OS Memory Info:          </b></td> <td>" + _osMemoryInfo + "</td> </tr>\n");
				}
				else
				{
					sb.append(blankTableRow);
					sb.append("  <tr> " + tdBullet + " <td><b>OS Core Count:            </b></td> <td>" + _osCoreInfo   + "</td> </tr>\n");
					sb.append("  <tr> " + tdBullet + " <td><b>OS Physical Memory:       </b></td> <td>" + _osMemoryInfo + "</td> </tr>\n");
				}
			}

			// Host monitoring
			sb.append(blankTableRow);
			sb.append("  <tr> " + tdBullet + " <td><b>Host Monitoring was Enabled:  </b></td> <td>" + _isHostMonitoringEnabled + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Host Monitoring hostname:     </b></td> <td>" + _hostMonitorHostname     + "</td> </tr>\n");

			// Collector Configuration 
			sb.append(blankTableRow);
			sb.append("  <tr> " + tdBullet + " <td><b>Sample Period in Seconds:     </b></td> <td>" + getDbxSampleTimeInSec()  + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Config File:                  </b></td> <td>" + getDbxCfgFile()          + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Log File:                     </b></td> <td>" + getDbxLogFile()          + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Counter Information:          </b></td> <td>" + getDbxCmInfo()           + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Counter Config:               </b></td> <td>" + getDbxCfgInfo()          + "</td> </tr>\n");

			// Java Version Info
			sb.append(blankTableRow);
			sb.append("  <tr> " + tdBullet + " <td><b>Java Version:                 </b></td> <td>" + System.getProperty("java.version")      + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Java Vendor:                  </b></td> <td>" + System.getProperty("java.vendor")       + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Java Home:                    </b></td> <td>" + System.getProperty("java.home")         + "</td> </tr>\n");
			sb.append("  <tr> " + tdBullet + " <td><b>Java Version Date:            </b></td> <td>" + System.getProperty("java.version.date") + "</td> </tr>\n");

			sb.append("</table>\n");
			
			
			// Get if HostMonitoring is enabled/disabled
			//  * if disabled: Write info on how to enable it
			//  * if Windows: write additional info on how to:
			//                - install SSH
			//                - create user 'dbxtune' or other user (with correct permissions)
			//                - test the above
			if ( ! _isHostMonitoringEnabled )
			{
				sb.append("<br> \n");
				sb.append("<b><i>Note:</i></b> Host monitoring is <b>not</b> enabled. If you want to get a closer look on various Operating System Counters, please enable it... see below.<br> \n");
				sb.append("The following commands is used to monitor the Operating System <i>(on Linux/Unix)</i> <br> \n");
				sb.append("<ul> \n");
				sb.append("  <li><code>mpstat</code            - For CPU activity</li> \n");
				sb.append("  <li><code>iostat</code            - For Disk activity</li> \n");
				sb.append("  <li><code>uptime</code            - For 'Average Load' or 'Average Run Queue Length' </li> \n");
				sb.append("  <li><code>vmstat</code            - For Swapping and CPU activity</li> \n");
				sb.append("  <li><code>df</code                - For Disk Usage</li> \n");
				sb.append("  <li><code>cat /proc/meminfo</code - For Memory Information</li> \n");
				sb.append("  <li><code>cat /proc/net/dev</code - For Network Activity</li> \n");
				sb.append("</ul> \n");
				sb.append("<br> \n");
				sb.append("To enable this functionality, do the following: \n");
				sb.append("In the start <i>wrapper</i> command/shellscript, found in <code>~/.dbxtune/dbxc/bin/start_<i>xxx</i>tune.sh</code> \n");
				sb.append("<ul> \n");
				sb.append("  <li>Specify switch <code>-u<i>osUsername</i></code> </li> \n");
				sb.append("  <li>Set the password using: <code>~/.dbxtune/dbxc/bin/dbxPassword.sh set -U<i>osUsername</i> -P<i>theSecretPasswd</i> -S<i>serverName</i></code></li> \n");
				sb.append("</ul> \n");
				sb.append("And enable desired Counter Models you want to collect in the config file: <code>~/.dbxtune/dbxc/conf/someName.conf</code> \n");
				sb.append("<ul> \n");
				sb.append("  <li><code>CmOsMpstat.persistCounters=true    </code></li> \n");
				sb.append("  <li><code>CmOsIostat.persistCounters=true    </code></li> \n");
				sb.append("  <li><code>CmOsUptime.persistCounters=true    </code></li> \n");
				sb.append("  <li><code>CmOsVmstat.persistCounters=true    </code>  <i> ## Note: This is <b>not</b> supported for Windows.</i> And do <b>NOT</b> add this comment in the config file!!!</li> \n");
				sb.append("  <li><code>CmOsDiskSpace.persistCounters=true </code></li> \n");
				sb.append("  <li><code>CmOsMeminfo.persistCounters=true   </code></li> \n");
				sb.append("  <li><code>CmOsNwInfo.persistCounters=true    </code></li> \n");
				sb.append("  <li><code>CmOsPs.persistCounters=true        </code></li> \n");
				sb.append("</ul> \n");
				sb.append("<br> \n");

				if (StringUtil.hasValue(_dbmsVersionString) && _dbmsVersionString.toLowerCase().contains("windows"))
				{
					sb.append("It looks like the DBMS is running on Windows ? <br> \n");
					sb.append("<i>&emsp; This asumption was made since the DBMS version string contained 'Windows'. DBMS Version String: '" + _dbmsVersionString + "'</i> <br> \n");
					sb.append("If this asumption is <b>correct</b>, then if you want to do host monitoring, you need to do the following on the Windows host where the DBMS is running on: \n");
					sb.append("<ul> \n");
					sb.append("  <li>Install a SSH (Secure Shell) on Windows. <br> \n");
					sb.append("  Here is a link how to do that <a href='https://docs.microsoft.com/en-us/windows-server/administration/openssh/openssh_install_firstuse'>https://docs.microsoft.com/en-us/windows-server/administration/openssh/openssh_install_firstuse</a>\n");
					sb.append("  </li>\n");

					sb.append("  <li>Create a user on the machine (Local or Active Directory user), below is an example of adding a Local user called 'dbxtune' <br>\n");
					sb.append("  <code>net user /add dbxtune someSecretPassword</code> <br> \n");
					sb.append("  </li> \n");

					sb.append("  <li>And grant some Authorizations to the above user, se example below<br> \n");
					sb.append("  <code>net localgroup \"Performance Log Users\" dbxtune /add</code> <br> \n");
					sb.append("  <code>net localgroup \"Distributed COM Users\" dbxtune /add</code> <br> \n");
					sb.append("  Or the below for becoming a <i>Local Admin</i> <br> \n");
					sb.append("  <code>net localgroup administrators dbxtune /add</code> <br> \n");
					sb.append("  </li> \n");
					sb.append("</ul> \n");

					sb.append("To test if the above works, you can open a DOS promt as user <i>dbxtune</i> and issue the below commands: \n");
					sb.append("<ul> \n");
					sb.append("  <li><code>typeperf -si 2 \"\\Memory\\*\"</code></li>\n");
					sb.append("  <li><code>powershell \"gwmi win32_logicaldisk | Format-Table\"</code></li>\n");
					sb.append("</ul> \n");

					sb.append("As a final test, you can test <i>end-to-end</i> by: \n");
					sb.append("<ul> \n");
					sb.append("  <li><code>ssh dbxtune@hostname-where-sqlserver-is-running.com</code></li>\n");
					sb.append("  <li>Then execute the two commands from the previous test section.</li>\n");
					sb.append("</ul> \n");
					sb.append("<br> \n");
				}
			}
		}
	}

	@Override
	public boolean canBeDisabled()
	{
		return false;
	}

	@Override
	public String getSubject()
	{
		return "Recording Information";
	}

	@Override
	public java.util.Map<String, String> getKeyFacts()
	{
		if (_duration == null)
			return java.util.Collections.emptyMap();
		return java.util.Map.of("Recorded", "<b>" + _duration + "</b>");
	}

	@Override
	public boolean hasIssueToReport()
	{
		return false;
	}

	@Override
	public String[] getMandatoryTables()
	{
		String schemaName = getReportingInstance().getDbmsSchemaName();

		return new String[] { PersistWriterBase.getTableName(null, schemaName, PersistWriterBase.SESSION_SAMPLES, null, false) };
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		String sql;
		String schemaName = getReportingInstance().getDbmsSchemaName();

		if (hasReportingInstance())
		{
			DailySummaryReportAbstract dsr = getReportingInstance();
			_dbmsVersionString      = dsr.getDbmsVersionStr();
			_dbmsVersionStringMin   = dsr.getDbmsVersionStrMin();
			_dbmsVersionStringMax   = dsr.getDbmsVersionStrMax();
			_dbmsVersionStringChangeTime = dsr.getDbmsVersionStrChangeTime();
			_dbmsServerName         = dsr.getDbmsServerName();
			_dbmsStartTimeStr       = dsr.getDbmsStartTime()       == null ? "-unknown-" : dsr.getDbmsStartTime().toString();
			_dbmsStartTimeInDaysStr = dsr.getDbmsStartTimeInDays()     < 0 ? "-unknown-" : dsr.getDbmsStartTimeInDays() + "";
			_dbmsOtherInfoMap       = dsr.getDbmsOtherInfoMap();
			_recordingVersion       = dsr.getRecDbxAppName() + ", Version: " + dsr.getRecDbxVersionStr() + ", Build: " + dsr.getRecDbxBuildStr();

			if (dsr.getReportContent() != null)
				_dbmsDisplayName = dsr.getReportContent().getDisplayOrServerName();
		}
		
		//-----------------------------------------
		// Get "sample time" for the recording
		//-----------------------------------------
		_recordingSampleTime = StringUtil.parseInt(getRecordingSessionParameter(conn, null, "offline.sampleTime"), -1);
		//_recordingSampleTime = getRecordingSampleTime(conn);

		//-----------------------------------------
		// Get Host Monitoring HOSTNAME
		//-----------------------------------------
		_hostMonitorHostname = getRecordingSessionParameter(conn, null, "conn.sshHostname");

		//-----------------------------------------
		// OS CoreCound & MemoryInfo
		//-----------------------------------------
		_osCoreInfo   = getOsCoreInfo(conn);
		_osMemoryInfo = getOsMemoryInfo(conn);

		//-----------------------------------------
		// Exact OS info (distribution/version/build, hardware, CPU, memory) from Host Monitoring
		//-----------------------------------------
		_hostMonOsInfo = getHostMonOsInfo(conn);

		//-----------------------------------------
		// Get/Check if Host Monitoring was enabled
		//-----------------------------------------
		_isHostMonitoringEnabled = isHostMonitoringEnabled(conn);

		//-----------------------------------------
		// Get info: 
		//-----------------------------------------
		setDbxInfo(conn);

		//-----------------------------------------
		// Start/end time for the recording
		//-----------------------------------------
		sql = "select min([SessionSampleTime]), max([SessionSampleTime]) \n" +
		      "from " + PersistWriterBase.getTableName(conn, schemaName, PersistWriterBase.SESSION_SAMPLES, null, true) + " \n";

		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement() )
		{
			// Unlimited execution time
			stmnt.setQueryTimeout(0);
			try ( ResultSet rs = stmnt.executeQuery(sql) )
			{
				while (rs.next())
				{
					Timestamp startTime = rs.getTimestamp(1);
					Timestamp endTime   = rs.getTimestamp(2);
					
					_startTimeTs = startTime;
					_endTimeTs   = endTime;

					if (startTime != null && endTime != null)
					{
						_startTime = TimeUtils.toStringYmdHms(startTime);
						_endTime   = TimeUtils.toStringYmdHms(endTime);
//						_duration  = TimeUtils.msToTimeStr("%HH:%MM:%SS", endTime.getTime() - startTime.getTime() );
						_duration  = TimeUtils.msToTimeStrDHMS(endTime.getTime() - startTime.getTime() );
						_startDay  = startTime.toLocalDateTime().getDayOfWeek().name();
					}
				}
			}
		}
		catch(SQLException ex)
		{
			_problem = ex;

			_logger.warn("Problems getting: '" + getSubject() + "', Caught: " + ex);
		}
	}

	private boolean isHostMonitoringEnabled(DbxConnection conn)
	{
		// Check if any of the tables exists... exit as soon as you find a table
		if (doTableExist(conn, null, "CmOsDiskSpace_abs")) return true;
		if (doTableExist(conn, null, "CmOsIostat_abs"   )) return true;
		if (doTableExist(conn, null, "CmOsMeminfo_abs"  )) return true;
		if (doTableExist(conn, null, "CmOsMpstat_abs"   )) return true;
		if (doTableExist(conn, null, "CmOsNwInfo_abs"   )) return true;
		if (doTableExist(conn, null, "CmOsUptime_abs"   )) return true;
		if (doTableExist(conn, null, "CmOsVmstat_abs"   )) return true;
		
		return false;
	}

	/**
	 * Get OS Memory Information (and SQL Server specifics, is available)
	 * @param conn A Connection the the PCS Storage
	 * @return A String with various information
	 */
	private String getOsMemoryInfo(DbxConnection conn)
	{
		// Get SQL Server info
		String sqlServerInfo = "";
		{
			Map<String, String> sysInfo = getSqlServerConfig_SysInfo(conn);
			if (sysInfo != null && !sysInfo.isEmpty())
			{
				long   physical_memory_kb       = StringUtil.parseLong(sysInfo.get("physical_memory_kb"), 0);
				long   cfg_max_server_memory_MB = StringUtil.parseLong(sysInfo.get("max server memory (MB)"), 0);
				String sql_memory_model_desc    = sysInfo.get("sql_memory_model_desc");

				double physical_memory_mb = NumberUtils.round((physical_memory_kb / 1024.0)         , 1);
				double physical_memory_gb = NumberUtils.round((physical_memory_kb / 1024.0 / 1024.0), 1);

				sqlServerInfo = "dm_os_sys_info: physical_memory_GB=" + physical_memory_gb + ", physical_memory_MB=" + physical_memory_mb + ", sql_memory_model_desc=" + sql_memory_model_desc + ", SrvConfig: 'max server memory (MB)'=" + cfg_max_server_memory_MB;
//				if ( isWindows() )
//				{
//					sqlServerInfo += "<br><b>Note:</b> dm_os_sys_info.physical_memory_XX is <i>in my experiance</i> only 80% of the real physical memory on Windows.";
//				}
			}
		}

		// NOT SQL-Server and on Windows ... NOT Supported
		if (isWindows() && StringUtil.isNullOrBlank(sqlServerInfo))
		{
			return "Physical Memory on Windows is not supported right now, sorry. (only supported for SQL Server)";
			// We could "possibly" get it from "CmOsMeminfo_abs" but I couldn't work out the columns to use...
			// I tried: [Available Bytes], [Committed Bytes] and [Commit Limit] but couldn't work out the details... 
			//     and ([Available Bytes] + [Committed Bytes]) / 1024.0 / 1024.0  looks like the "closest"
			// So lets do that at a later stage... 
		}

		// On Linux Only -- Get OS info
		String linuxInfo = "";
		if ( ! isWindows() )
		{
			if ( ! doTableExist(conn, null, "CmOsMeminfo_abs"  ) )
			{
				_logger.info("getOsMemoryInfo(): No PCS Table 'CmOsMeminfo_abs' was found.");
				linuxInfo = "No PCS Table 'CmOsMeminfo_abs' was found.";
			}
			else
			{
				String schemaNamePrefix = getReportingInstance().getDbmsSchemaNameSqlPrefix();

				long memTotalKb = -1;
				String sql = ""
					    + "select [used] as [MemTotalKb] \n"
					    + "from " + schemaNamePrefix + "[CmOsMeminfo_abs] \n"
					    + "where [memoryType] = 'MemTotal' \n"
					    + "  and [SessionSampleTime] = (select max([SessionSampleTime]) from " + schemaNamePrefix + "[CmOsMeminfo_abs]) \n"
					    + "";

				sql = conn.quotifySqlString(sql);
				try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
				{
					while (rs.next())
					{
						memTotalKb = rs.getLong(1);
					}
				}
				catch(SQLException ex)
				{
					_logger.warn("Problems getting: 'getOsMemoryInfo()', Caught: " + ex);
					memTotalKb = -1;
				}
				
				if (memTotalKb > 0)
				{
					double memTotalMb = NumberUtils.round((memTotalKb / 1024.0)         , 1);
					double memTotalGb = NumberUtils.round((memTotalKb / 1024.0 / 1024.0), 1);
					linuxInfo = memTotalMb + " MB, " + memTotalGb + " GB";
				}
			}
		}

		// Decide what to output
		String output = "";

		if (StringUtil.hasValue(linuxInfo))
			output += "OsInfo: " + linuxInfo;

		if (StringUtil.hasValue(sqlServerInfo))
		{
			if (StringUtil.hasValue(output))
				output += "<br>";

			output += "SqlServerInfo: " + sqlServerInfo;
		}
		
		return output;
	}

	/**
	 * Get OS Core/CPU Information (and SQL Server specifics, is available)
	 * @param conn A Connection the the PCS Storage
	 * @return A String with various information
	 */
	private String getOsCoreInfo(DbxConnection conn)
	{
		// Get SQL Server info
		String sqlServerInfo = "";
		if (StringUtil.hasValue(_dbmsVersionString) && _dbmsVersionString.contains("SQL Server"))
		{
			Map<String, String> sysInfo = getSqlServerConfig_SysInfo(conn);
			if (sysInfo != null && !sysInfo.isEmpty())
			{
				String cpu_count                 = "cpu_count="                 + sysInfo.get("cpu_count");
				String hyperthread_ratio         = "hyperthread_ratio="         + sysInfo.get("hyperthread_ratio");
				String socket_count              = "socket_count="              + sysInfo.get("socket_count");
				String cores_per_socket          = "cores_per_socket="          + sysInfo.get("cores_per_socket");
				String numa_node_count           = "numa_node_count="           + sysInfo.get("numa_node_count");
				String virtual_machine_type_desc = "virtual_machine_type_desc=" + sysInfo.get("virtual_machine_type_desc");
				
				sqlServerInfo = "dm_os_sys_info: " + StringUtil.toCommaStr(cpu_count, hyperthread_ratio, socket_count, cores_per_socket, numa_node_count, virtual_machine_type_desc);
			}
		}

		// Get OS info
		String osInfo = "";
		if ( ! doTableExist(conn, null, "CmOsMpstat_abs"  ) )
		{
			_logger.info("getOsCoreInfo(): No PCS Table 'CmOsMpstat_abs' was found.");
			osInfo = "No PCS Table 'CmOsMpstat_abs' was found.";
		}
		else
		{
			String schemaNamePrefix = getReportingInstance().getDbmsSchemaNameSqlPrefix();

			int coreCount = -1;
			String sql = "";
			
			// LINUX
			sql = ""
				+ "select count(*) as [CoreCount] \n"
				+ "from " + schemaNamePrefix + "[CmOsMpstat_abs] \n"
				+ "where [CPU] != 'all'  \n"
				+ "  and [SessionSampleTime] = (select max([SessionSampleTime]) from " + schemaNamePrefix + "[CmOsMpstat_abs])";
			
			// Windows
			if (isWindows())
			{
				sql = "select count(*) as [CoreCount] \n"
				    + "from " + schemaNamePrefix + "[CmOsMpstat_abs] \n"
				    + "where [Instance] != '_Total' \n"
				    + "  and [SessionSampleTime] = (select max([SessionSampleTime]) from " + schemaNamePrefix + "[CmOsMpstat_abs]) \n"
				    + "";
			}

			sql = conn.quotifySqlString(sql);
			try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
			{
				while (rs.next())
				{
					coreCount = rs.getInt(1);
				}
			}
			catch(SQLException ex)
			{
				_logger.warn("Problems getting: 'getOsCoreInfo()', Caught: " + ex);
				coreCount = -1;
			}
			
			if (coreCount > 0)
				osInfo = "coreCount=" + coreCount;
		}


		// Decide what to output
		String output = "";

		if (StringUtil.hasValue(osInfo))
			output += "OsInfo: " + osInfo;

		if (StringUtil.hasValue(sqlServerInfo))
		{
			if (StringUtil.hasValue(output))
				output += "<br>";

			output += "SqlServerInfo: " + sqlServerInfo;
		}
		
		return output;
	}
	
	/**
	 * Get the exact OS information, stored by ConfigText 'HostMonOsInfo' (latest recording session that has it)
	 * @param conn A Connection the the PCS Storage
	 * @return A Map with the normalized 'Key: value' pairs, empty if not recorded (Host Monitoring not enabled, or an older recording)
	 */
	private Map<String, String> getHostMonOsInfo(DbxConnection conn)
	{
		String schemaNamePrefix = getReportingInstance().getDbmsSchemaNameSqlPrefix();

		String sql = ""
			+ "select [configText] \n"
			+ "from " + schemaNamePrefix + "[MonSessionDbmsConfigText] \n"
			+ "where [configName] = '" + HostMonOsInfoConfigText.CONFIG_NAME + "' \n"
		    + "  and [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionDbmsConfigText] where [configName] = '" + HostMonOsInfoConfigText.CONFIG_NAME + "') \n"
			+ "";

		String configText = null;
		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
				configText = rs.getString(1);
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'getHostMonOsInfo()', Caught: " + ex);
		}

		return HostMonOsInfoConfigText.parseKeyValues(configText);
	}

	/**
	 * Get SQL Server information from the PCS Config subsystem (all available columns as a Map from sys.dm_os_sys_info)
	 * @param conn A Connection the the PCS Storage
	 * @return A Map with various information
	 */
	private Map<String, String> getSqlServerConfig_SysInfo(DbxConnection conn)
	{
		Map<String, String> sqlServerSysInfoMap = new LinkedHashMap<>();
		String sqlServerSysInfo = null;

		String schemaNamePrefix = getReportingInstance().getDbmsSchemaNameSqlPrefix();

		String sql = ""
			+ "select [configText] \n"
			+ "from " + schemaNamePrefix + "[MonSessionDbmsConfigText] \n"
			+ "where [configName] = 'SqlServerSysInfo' \n"
		    + "  and [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionDbmsConfigText]) \n"
			+ "";
				
		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				sqlServerSysInfo = rs.getString(1);
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'getSqlServerConfig_SysInfo()', Caught: " + ex);
			sqlServerSysInfo = null;
		}

		if (sqlServerSysInfo != null)
		{
			ResultSetTableModel rstm = ResultSetTableModel.parseTextTable(sqlServerSysInfo);
			for (int c=0; c<rstm.getColumnCount(); c++)
			{
				String colName = rstm.getColumnName(c);
				String colval  = rstm.getValueAsString(0, c);
				
				sqlServerSysInfoMap.put(colName, colval);
			} 

			// Can we also get 'max server memory (MB)' from config...
			sql = ""
					+ "select [Name], [RunValue] \n"
					+ "from " + schemaNamePrefix + "[MonSessionDbmsConfig] \n"
					+ "where [Name] = 'max server memory (MB)' \n"
				    + "  and [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionDbmsConfig]) \n"
					+ "";

			sql = conn.quotifySqlString(sql);
			try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
			{
				while (rs.next())
				{
					String colName = rs.getString(1);
					String colval  = rs.getString(2);
					
					sqlServerSysInfoMap.put(colName, colval);
				}
			}
			catch(SQLException ex)
			{
				_logger.warn("Problems getting: 'getSqlServerConfig_SysInfo()::sp_config_values', Caught: " + ex);
			}
		}
		
		return sqlServerSysInfoMap;
	}

	/**
	 * Get and SET various information about the DBX Recording
	 * @param conn
	 */
	private void setDbxInfo(DbxConnection conn)
	{
		// This will set:
		//  * _dbxCfgFile
		//  * _dbxLogFile
		//  * _dbxCmInfo
		//  * _dbxCfgInfo
		
		String sql = "";
		String schemaNamePrefix = getReportingInstance().getDbmsSchemaNameSqlPrefix();


		//-----------------------------------
		// Sample Time In Seconds
		//-----------------------------------
		_dbxSampleTimeInSec = "-empty-";

		sql = ""
			+ "select [ParamValue] \n"
			+ "from " + schemaNamePrefix + "[MonSessionParams] \n"
			+ "where [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionParams]) \n"
		    + "  and [Type]      = 'pcs.config' \n"
		    + "  and [ParamName] = 'offline.sampleTime' \n"
			+ "";
				
		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				_dbxSampleTimeInSec = rs.getString(1);
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'MonSessionParams' - 'pcs.config:offline.sampleTime', Caught: " + ex);
			_dbxSampleTimeInSec = "-exception- " + ex;
		}


		//-----------------------------------
		// CFG FILE
		//-----------------------------------
		_dbxCfgFile = "-empty-";

		sql = ""
			+ "select [ParamValue] \n"
			+ "from " + schemaNamePrefix + "[MonSessionParams] \n"
			+ "where [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionParams]) \n"
		    + "  and [Type]      = 'FILE' \n"
		    + "  and [ParamName] = 'NOGUI-CFG' \n"
			+ "";
				
		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				_dbxCfgFile = rs.getString(1);
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'MonSessionParams' - 'FILE:NOGUI-CFG', Caught: " + ex);
			_dbxCfgFile = "-exception- " + ex;
		}


		//-----------------------------------
		// LOG FILE
		//-----------------------------------
		_dbxLogFile = "-empty-";

		sql = ""
			+ "select [ParamValue] \n"
			+ "from " + schemaNamePrefix + "[MonSessionParams] \n"
			+ "where [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionParams]) \n"
		    + "  and [Type]      = 'FILE' \n"
		    + "  and [ParamName] = 'LOG' \n"
			+ "";
				
		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				_dbxLogFile = rs.getString(1);
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'MonSessionParams' - 'FILE:LOG', Caught: " + ex);
			_dbxLogFile = "-exception- " + ex;
		}


		//-----------------------------------
		// CM INFO
		//-----------------------------------
		_dbxCmInfo = "-empty-";

		// Get 'cm.info'
		sql = ""
			+ "select [ParamName], [ParamValue] \n"
			+ "from " + schemaNamePrefix + "[MonSessionParams] \n"
			+ "where [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionParams]) \n"
		    + "  and [Type] = 'cm.info' \n"
			+ "";

//		Configuration cmInfo = new Configuration();
		Map<String, String> cmInfo = new LinkedHashMap<>();
		Set<String> cmNames = new LinkedHashSet<>();

		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				String paramName  = rs.getString(1);
				String paramValue = rs.getString(2);

				String cmName = StringUtils.substringBefore(paramName, ".");
				cmNames.add(cmName);
				
				// Skip Passwords.
				if (paramValue != null && (paramValue.endsWith("Password") || paramValue.endsWith("Passwd")))
					continue;
				
				cmInfo.put(paramName, paramValue);
			}
			_dbxCmInfo = "cm.info: cmNames=" + cmNames.size() + ", cmInfoRows=" + cmInfo.size();
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'MonSessionParams' - 'cm.info', Caught: " + ex);
			_dbxCmInfo = "-exception- " + ex;
		}

		// Get How many Samples each CM has
		sql = ""
		    + "select \n"
		    + "    [CmName] \n"
		    + "    ,sum([absSamples])  as [absSamples] \n"
		    + "    ,sum([diffSamples]) as [diffSamples] \n"
		    + "    ,sum([rateSamples]) as [rateSamples] \n"
		    + "from [MonSessionSampleSum] \n"
		    + "group by [CmName] \n"
		    + "order by [CmName] \n"
		    + "";

		//  CmName  [abs, diff, rate]
		Map<String, Integer[]> cmSampleSum = new HashMap<>();

		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				String cmName      = rs.getString(1);
				int    absSamples  = rs.getInt   (2);
				int    diffSamples = rs.getInt   (3);
				int    rateSamples = rs.getInt   (4);

				cmSampleSum.put(cmName, new Integer[] {absSamples, diffSamples, rateSamples});
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'MonSessionSampleSum', Caught: " + ex);
		}
		
		
		// Build a HTML Table with What CM's that are enabled...
		if ( ! cmInfo.isEmpty() )
		{
			ResultSetTableModel rstm = ResultSetTableModel.createEmpty("cmInfo");

			rstm.addColumn("CM Name"                        , 0, Types.VARCHAR, "varchar", "varchar(255)", 255, 0, "", String.class);
			rstm.addColumn("Enabled"                        , 1, Types.VARCHAR, "varchar", "varchar(255)", 255, 0, "", String.class);
			rstm.addColumn("Postpone Time"                  , 2, Types.VARCHAR, "varchar", "varchar(255)", 255, 0, "", String.class);
			rstm.addColumn("Query Timeout"                  , 3, Types.VARCHAR, "varchar", "varchar(255)", 255, 0, "", String.class);
			rstm.addColumn("Reset Negative Counters to Zero", 4, Types.VARCHAR, "varchar", "varchar(255)", 255, 0, "", String.class);
			rstm.addColumn("Abs Samples"                    , 5, Types.INTEGER, "int"    , "int"         , 12 , 0, "", Integer.class);
			rstm.addColumn("Diff Samples"                   , 6, Types.INTEGER, "int"    , "int"         , 12 , 0, "", Integer.class);
			rstm.addColumn("Rate Samples"                   , 7, Types.INTEGER, "int"    , "int"         , 12 , 0, "", Integer.class);
			rstm.addColumn("Disabled Reason"                , 8, Types.VARCHAR, "varchar", "varchar(512)", 512, 0, "", String.class);
			
			for (String cmName : cmNames)
			{
				boolean isEnabled                  = StringUtil.parseBoolean(cmInfo.getOrDefault(cmName + ".isEnabled"                 , "false"));
				String  problemDesc                =                         cmInfo.getOrDefault(cmName + ".problemDesc"               , "");
				String  postponeTime               =                         cmInfo.getOrDefault(cmName + ".postponeTime"              , "");
				String  queryTimeout               =                         cmInfo.getOrDefault(cmName + ".queryTimeout"              , "");
				String  negativeDiffCountersToZero =                         cmInfo.getOrDefault(cmName + ".negativeDiffCountersToZero", "");
				
				// Get Sample from the Map which we populated earlier
				int absSamples  = -1;
				int diffSamples = -1;
				int rateSamples = -1;
				Integer[] sampleCntArr = cmSampleSum.get(cmName);
				if (sampleCntArr != null && sampleCntArr.length >= 3)
				{
					absSamples  = sampleCntArr[0];
					diffSamples = sampleCntArr[1];
					rateSamples = sampleCntArr[2];
				}

				if ("CmSummary".equals(cmName))
					isEnabled = true;

				String isEnabledStr = isEnabled ? "<font color='green'>yes</font>" : "<font color='red'>-no-</font>";
				String reasonHtml   = (!isEnabled && StringUtil.hasValue(problemDesc))
						? problemDesc.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>")
						: "";

				ArrayList<Object> row = new ArrayList<>();
				/* col:0 */ row.add(cmName);
				/* col:1 */ row.add(isEnabledStr);
				/* col:2 */ row.add(postponeTime);
				/* col:3 */ row.add(queryTimeout);
				/* col:4 */ row.add(negativeDiffCountersToZero);
				/* col:5 */ row.add(absSamples);
				/* col:6 */ row.add(diffSamples);
				/* col:7 */ row.add(rateSamples);
				/* col:8 */ row.add(reasonHtml);

				rstm.addRow(row);
			}
			String htmlTable = rstm.toHtmlTableString("sortable table-hover cmInfo-table");

			String showHideDiv = createShowHideDiv("", false, "Show/Hide", htmlTable);

			String tmp = msOutlookAlternateText(showHideDiv, "CM Info", "NOT presented in Microsoft Outlook...");
			
			_dbxCmInfo = tmp;
		}


		//-----------------------------------
		// PCS Config
		//-----------------------------------
		_dbxCfgInfo = "-empty-";

		sql = ""
				+ "select [ParamName], [ParamValue] \n"
				+ "from " + schemaNamePrefix + "[MonSessionParams] \n"
				+ "where [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionParams]) \n"
			    + "  and [Type] = 'pcs.config' \n"
				+ "";
					
//		Configuration pcsConfig = new Configuration();
		Map<String, String> pcsConfig = new LinkedHashMap<>();

		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				String paramName  = rs.getString(1);
				String paramValue = rs.getString(2);

				// Skip Passwords.
				if (paramValue != null && (paramValue.endsWith("Password") || paramValue.endsWith("Passwd")))
					continue;
				
				pcsConfig.put(paramName, paramValue);
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'MonSessionParams' - 'pcs.config', Caught: " + ex);
			_dbxCfgInfo = "-exception- " + ex;
		}


		// ALSO Get some SYSTEM properties
		sql = ""
				+ "select [ParamName], [ParamValue] \n"
				+ "from " + schemaNamePrefix + "[MonSessionParams] \n"
				+ "where [SessionStartTime] = (select max([SessionStartTime]) from " + schemaNamePrefix + "[MonSessionParams]) \n"
			    + "  and [Type] = 'system.properties' \n"
				+ "";
					
		sql = conn.quotifySqlString(sql);
		try ( Statement stmnt = conn.createStatement(); ResultSet rs = stmnt.executeQuery(sql))
		{
			while (rs.next())
			{
				String paramName  = rs.getString(1);
				String paramValue = rs.getString(2);

				if (StringUtil.isNullOrBlank(paramValue))
					continue;

				// only SOME keys
				if (   paramName.startsWith("DBXTUNE")
					|| paramName.startsWith("JVM")
					|| paramName.startsWith("h2.")
				    || StringUtil.equalsAny(paramName, "USER", "HOME", "HOSTNAME", "JAVA_HOME", "os.name", "os.arch", "os.version")
				   )
				{
					pcsConfig.put(paramName, paramValue);
				}
			}
		}
		catch(SQLException ex)
		{
			_logger.warn("Problems getting: 'MonSessionParams' - 'system.properties', Caught: " + ex);
//			_dbxCfgInfo = "-unknown-";
		}

		// Build a HTML Table with all Key/values
		if ( ! pcsConfig.isEmpty() )
		{
			ResultSetTableModel rstm = ResultSetTableModel.createEmpty("cmConfig");

			rstm.addColumn("Key"  , 0, Types.VARCHAR, "varchar", "varchar(255)", 255, 0, "", String.class);
			rstm.addColumn("Value", 1, Types.VARCHAR, "varchar", "varchar(255)", 255, 0, "", String.class);
			
			for (Entry<String, String> e : pcsConfig.entrySet())
			{
				ArrayList<Object> row = new ArrayList<>();
				
				row.add(e.getKey());
				row.add(e.getValue());

				rstm.addRow(row);
			}
			String htmlTable = rstm.toHtmlTableString("sortable table-hover cmConfig-table");

			String showHideDiv = createShowHideDiv("", false, "Show/Hide", htmlTable);

			String tmp = msOutlookAlternateText(showHideDiv, "CM Info", "NOT presented in Microsoft Outlook...");
			
			_dbxCfgInfo = tmp;
		}
	}
}


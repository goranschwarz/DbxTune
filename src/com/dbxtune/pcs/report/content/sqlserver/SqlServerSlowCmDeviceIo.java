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
package com.dbxtune.pcs.report.content.sqlserver;

import java.io.IOException;
import java.io.Writer;

import com.dbxtune.cm.sqlserver.CmDeviceIo;
import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.content.IReportChart;
import com.dbxtune.pcs.report.content.os.OsIoStatSlowIo;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.propdoc.PropDoc;

public class SqlServerSlowCmDeviceIo 
extends SqlServerAbstract
{
//	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	private ResultSetTableModel _shortRstm;

	public SqlServerSlowCmDeviceIo(DailySummaryReportAbstract reportingInstance)
	{
		super(reportingInstance);
	}

	@Override
	public boolean hasMinimalMessageText()
	{
		return false;
	}

	@Override
	public boolean hasShortMessageText()
	{
		return false;
	}

//	@Override
//	public void writeShortMessageText(Writer w)
//	throws IOException
//	{
//	}

	@Override
	public void writeMessageText(Writer sb, MessageType messageType)
	throws IOException
	{
		sb.append(getSectionDescriptionHtml(_shortRstm, true));

		sb.append("Row Count: " + _shortRstm.getRowCount() + "<br>\n");
		sb.append(toHtmlTable(_shortRstm));

		if (_CmDeviceIo_IoRW != null)
		{
			sb.append(getDbxCentralLinkWithDescForGraphs(true, "Below are Graphs/Charts with various information that can help you decide how the IO Subsystem is handling the load.",
					"CmDeviceIo_IoRW",
					"CmDeviceIo_SvcTimeRW",
					"CmDeviceIo_SvcTimeR",
					"CmDeviceIo_SvcTimeW"
					));

			_CmDeviceIo_IoRW             .writeHtmlContent(sb, null, null);
			_CmDeviceIo_SvcTimeRW_noLimit.writeHtmlContent(sb, null, null);
			_CmDeviceIo_SvcTimeRW        .writeHtmlContent(sb, null, null);
			_CmDeviceIo_SvcTimeR         .writeHtmlContent(sb, null, null);
			_CmDeviceIo_SvcTimeW         .writeHtmlContent(sb, null, null);
		}
	}

	@Override
	public String getSubject()
	{
		return "Slow Device IO, or Long Wait Time for IO (order by: SampleTime, origin: CmDeviceIo_rate / monDeviceIO)";
	}

	@Override
	public boolean hasIssueToReport()
	{
		return false; // even if we found entries, do NOT indicate this as a Problem or Issue
	}


	@PropDoc(desc = "Daily Summary Report, slow database file IO: only list samples where the file did more than this many IOs per second (`TotalIOs` in `CmDeviceIo_rate`).")
	public static final String PROPKEY_ABOVE_TOTAL_IOS    = OsIoStatSlowIo.class.getSimpleName() + ".above.TotalIOs";
	public static final int    DEFAULT_ABOVE_TOTAL_IOS    = 2;

	@PropDoc(unit = "ms", desc = "Daily Summary Report, slow database file IO: only list samples where the file's average service time (`AvgServ_ms` in `CmDeviceIo_rate`) is above this.")
	public static final String PROPKEY_ABOVE_SERVICE_TIME = OsIoStatSlowIo.class.getSimpleName() + ".above.AvgServ_ms";
	public static final int    DEFAULT_ABOVE_SERVICE_TIME = 50;

	int _aboveTotalIos    = DEFAULT_ABOVE_TOTAL_IOS;
	int _aboveServiceTime = DEFAULT_ABOVE_SERVICE_TIME;

	@Override
	public String[] getMandatoryTables()
	{
		return new String[] { "CmDeviceIo_rate" };
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{
		_aboveTotalIos    = localConf.getIntProperty(PROPKEY_ABOVE_TOTAL_IOS,    DEFAULT_ABOVE_TOTAL_IOS);
		_aboveServiceTime = localConf.getIntProperty(PROPKEY_ABOVE_SERVICE_TIME, DEFAULT_ABOVE_SERVICE_TIME);

		 // just to get Column names
		String dummySql = "select * from [CmDeviceIo_rate] where 1 = 2";
		ResultSetTableModel dummyRstm = executeQuery(conn, dummySql, false, "metadata");
		if (dummyRstm == null)
		{
			String msg = "Table 'CmDeviceIo_rate' did not exist. So Performance Counters for this hasn't been sampled during this period.";

			//addMessage(msg);
			setProblemException(new Exception(msg));

			_shortRstm = ResultSetTableModel.createEmpty("slow_CmDeviceIo");
			return;
		}

		String sql = "select * \n"
				+ "from [CmDeviceIo_rate] \n"
				+ "where [AvgServ_ms] > " + _aboveServiceTime + " \n"
				+ "  and [TotalIOs]   > " + _aboveTotalIos    + " \n"
				+ getReportPeriodSqlWhere()
			    + "";
		
		_shortRstm = executeQuery(conn, sql, false, "slow_CmDeviceIo");
		if (_shortRstm == null)
		{
			_shortRstm = ResultSetTableModel.createEmpty("slow_CmDeviceIo");
			return;
		}
		else
		{
			_shortRstm.removeColumnNoCase("SessionStartTime");
			_shortRstm.removeColumnNoCase("SessionSampleTime");
			_shortRstm.removeColumnNoCase("CmNewDiffRateRow");  // This was changed into "CmRowState"
			_shortRstm.removeColumnNoCase("CmRowState");

//			_shortRstm.setColumnOrder("aaa", "bbb", "ccc", "ddd", "eee");

			// Highlight sort column
			_shortRstm.setHighlightSortColumns("CmSampleTime");

			// Describe the table
			setSectionDescription(_shortRstm);

			
			String schema = getReportingInstance().getDbmsSchemaName();

			int maxValue = 10;
			_CmDeviceIo_IoRW              = createTsLineChart(conn, schema, CmDeviceIo.CM_NAME, CmDeviceIo.GRAPH_NAME_RW_DISK_IO,      -1,       true, null, "Number of Disk Operations (Read+Write), per Second and Device (Disk->Devices)");
			_CmDeviceIo_SvcTimeRW_noLimit = createTsLineChart(conn, schema, CmDeviceIo.CM_NAME, CmDeviceIo.GRAPH_NAME_RW_SERVICE_TIME, -1,       true, null, "Device IO Service Time (Read+Write) in Milliseconds, per Device (Disk->Devices) [with NO max value]");
			_CmDeviceIo_SvcTimeRW         = createTsLineChart(conn, schema, CmDeviceIo.CM_NAME, CmDeviceIo.GRAPH_NAME_RW_SERVICE_TIME, maxValue, true, null, "Device IO Service Time (Read+Write) in Milliseconds, per Device (Disk->Devices) [with max value=" + maxValue + "]");
			_CmDeviceIo_SvcTimeR          = createTsLineChart(conn, schema, CmDeviceIo.CM_NAME, CmDeviceIo.GRAPH_NAME_R_SERVICE_TIME,  maxValue, true, null, "Device IO Service Time (Read) in Milliseconds, per Device (Disk->Devices) [with max value=" + maxValue + "]");
			_CmDeviceIo_SvcTimeW          = createTsLineChart(conn, schema, CmDeviceIo.CM_NAME, CmDeviceIo.GRAPH_NAME_W_SERVICE_TIME,  maxValue, true, null, "Device IO Service Time (Write) in Milliseconds, per Device (Disk->Devices) [with max value=" + maxValue + "]");
		}
	}
	private IReportChart _CmDeviceIo_IoRW;
	private IReportChart _CmDeviceIo_SvcTimeRW_noLimit;
	private IReportChart _CmDeviceIo_SvcTimeRW;
	private IReportChart _CmDeviceIo_SvcTimeR;
	private IReportChart _CmDeviceIo_SvcTimeW;

	
	/**
	 * Set descriptions for the table, and the columns
	 */
	private void setSectionDescription(ResultSetTableModel rstm)
	{
		if (rstm == null)
			return;
		
		// Section description
		rstm.setDescription(
				"Slow Device access, or slow device <i>service time</i> (ordered by: sample time) <br>" +
				"<br>" +
				"What devices (at what time) have undelaying storage <i>problems/issues</i>... manifested as long access time<br>" +
				"<br>" +
				"Thresholds:<br>" +
				"&emsp;&bull; <code>" + PROPKEY_ABOVE_SERVICE_TIME + "</code> = " + _aboveServiceTime + " <br>" +
				"&emsp;&bull; <code>" + PROPKEY_ABOVE_TOTAL_IOS    + "</code> = " + _aboveTotalIos    + " <br>" +
				"<br>" +
				"SqlServer Source table is 'dm_io_virtual_file_stats'. <br>" +
				"PCS Source table is 'CmDeviceIo_rate'. (PCS = Persistent Counter Store) <br>" +
				"<br>" +
				"The report simply lists what times <i>service times</i> was above a threshold. (" + _aboveServiceTime + ") <br>" +
				"");
	}
}

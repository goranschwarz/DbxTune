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
package com.dbxtune.pcs.report.content.postgres;

import java.io.IOException;
import java.io.Writer;

import com.dbxtune.cm.postgres.CmPgIo;
import com.dbxtune.pcs.report.DailySummaryReportAbstract;
import com.dbxtune.pcs.report.content.IReportChart;
import com.dbxtune.pcs.report.content.ReportChartTimeSeriesLine;
import com.dbxtune.pcs.report.content.ase.AseAbstract;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;

public class PostgresSrvIoStats 
extends AseAbstract
{
//	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	public PostgresSrvIoStats(DailySummaryReportAbstract reportingInstance)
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
		return true;
	}

//	@Override
//	public void writeShortMessageText(Writer w)
//	throws IOException
//	{
//		writeMessageText(w);
//	}

	@Override
	public void writeMessageText(Writer w, MessageType messageType)
	throws IOException
	{
		w.append("IO Statistics for the full day (origin: CmPgIo / pg_stat_io) <br>");
		w.append("See what backend systems are causing IO's and if they are using the buffer pools/caches in a good manner<br>");
		w.append("<br>");
		w.append("Postgres Source table is 'pg_stat_io'. <br>");
		w.append("PCS Source table is 'CmPgIo_diff'. (PCS = Persistent Counter Store) <br>");

//		w.append(getDbxCentralLinkWithDescForGraphs(false, "Below are IO Statistics on the Server level.",
//				"CmPgIo_SrvWaitTypeMs",
//				"CmPgIo_SrvWaitMs"
//				));

		if (_CmPgIo_IoCacheHitNormalPct != null) _CmPgIo_IoCacheHitNormalPct.writeHtmlContent(w, null, null);
		if (_CmPgIo_IoCacheHitAllPct    != null) _CmPgIo_IoCacheHitAllPct   .writeHtmlContent(w, null, null);

		if (_CmPgIo_IoHits              != null) _CmPgIo_IoHits             .writeHtmlContent(w, null, null);
		if (_CmPgIo_IoEvections         != null) _CmPgIo_IoEvections        .writeHtmlContent(w, null, null);
		if (_CmPgIo_IoReuses            != null) _CmPgIo_IoReuses           .writeHtmlContent(w, null, null);

		if (_CmPgIo_IoReads             != null) _CmPgIo_IoReads            .writeHtmlContent(w, null, null);
		if (_CmPgIo_IoReadTime          != null) _CmPgIo_IoReadTime         .writeHtmlContent(w, null, null);

		if (_CmPgIo_IoWrites            != null) _CmPgIo_IoWrites           .writeHtmlContent(w, null, null);
		if (_CmPgIo_IoWriteTime         != null) _CmPgIo_IoWriteTime        .writeHtmlContent(w, null, null);

		if (_CmPgIo_IoWritebacks        != null) _CmPgIo_IoWritebacks       .writeHtmlContent(w, null, null);
		if (_CmPgIo_IoWritebackTime     != null) _CmPgIo_IoWritebackTime    .writeHtmlContent(w, null, null);

		if (_CmPgIo_IoExtends           != null) _CmPgIo_IoExtends          .writeHtmlContent(w, null, null);
		if (_CmPgIo_IoExtendTime        != null) _CmPgIo_IoExtendTime       .writeHtmlContent(w, null, null);

		if (_CmPgIo_IoFsyncs            != null) _CmPgIo_IoFsyncs           .writeHtmlContent(w, null, null);
		if (_CmPgIo_IoFsyncTime         != null) _CmPgIo_IoFsyncTime        .writeHtmlContent(w, null, null);
		
		// NOTE: We could also add a normal HTML Table with "sparklines" (mini graphs) in each of the value fields...
	}

	@Override
	public String getSubject()
	{
		return "IO Statistics for the full day (origin: CmPgIo / pg_stat_io)";
	}

	@Override
	public boolean hasIssueToReport()
	{
		return false; // even if we found entries, do NOT indicate this as a Problem or Issue
	}

	@Override
	public String[] getMandatoryTables()
	{
		return new String[] { "CmPgIo_diff" };
	}

	@Override
	public void create(DbxConnection conn, String srvName, Configuration pcsSavedConf, Configuration localConf)
	{

		String schema = getReportingInstance().getDbmsSchemaName();
		int    m      = 10; // minutes per bar
		String SN     = CmPgIo.SHORT_NAME;

		// Percent and ms per operation: lines. A 0 is "no operations in the sample" (older collectors sent 0 for no value), the line spans it
		_CmPgIo_IoCacheHitNormalPct = lineChart(conn, schema, CmPgIo.GRAPH_NAME_CACHE_HIT_NORMAL_PCT, 100, "Buffer 'Cache Hit' By 'Client Table Access' in Percent (" + SN + ")");
		_CmPgIo_IoCacheHitAllPct    = lineChart(conn, schema, CmPgIo.GRAPH_NAME_CACHE_HIT_ALL_PCT,    100, "Buffer 'Cache Hit' By 'backend_type:object:context' in Percent (" + SN + ")");

		// per Second: stacked bars, average per 10 minutes, one part per 'backend_type:object:context' (the "_Total" is the bar height)
		_CmPgIo_IoHits              = barChart (conn, schema, CmPgIo.GRAPH_NAME_HITS,      m, "Buffer 'Hits' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");
		_CmPgIo_IoEvections         = barChart (conn, schema, CmPgIo.GRAPH_NAME_EVICTIONS, m, "Buffer 'Evictions' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");
		_CmPgIo_IoReuses            = barChart (conn, schema, CmPgIo.GRAPH_NAME_REUSES,    m, "Buffer 'Reuses' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");

		_CmPgIo_IoReads             = barChart (conn, schema, CmPgIo.GRAPH_NAME_READS,          m,  "IO 'Reads' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");
		_CmPgIo_IoReadTime          = lineChart(conn, schema, CmPgIo.GRAPH_NAME_READ_TIME,      -1, "IO 'Read Time' in ms By 'backend_type:object:context' per Operation (" + SN + ")");

		_CmPgIo_IoWrites            = barChart (conn, schema, CmPgIo.GRAPH_NAME_WRITES,         m,  "IO 'Writes' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");
		_CmPgIo_IoWriteTime         = lineChart(conn, schema, CmPgIo.GRAPH_NAME_WRITE_TIME,     -1, "IO 'Write Time' in ms By 'backend_type:object:context' per Operation (" + SN + ")");

		_CmPgIo_IoWritebacks        = barChart (conn, schema, CmPgIo.GRAPH_NAME_WRITEBACKS,     m,  "IO 'Writebacks' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");
		_CmPgIo_IoWritebackTime     = lineChart(conn, schema, CmPgIo.GRAPH_NAME_WRITEBACK_TIME, -1, "IO 'Writeback Time' in ms By 'backend_type:object:context' per Operation (" + SN + ")");

		_CmPgIo_IoExtends           = barChart (conn, schema, CmPgIo.GRAPH_NAME_EXTENDS,        m,  "IO 'Extends' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");
		_CmPgIo_IoExtendTime        = lineChart(conn, schema, CmPgIo.GRAPH_NAME_EXTEND_TIME,    -1, "IO 'Extend Time' in ms By 'backend_type:object:context' per Operation (" + SN + ")");

		_CmPgIo_IoFsyncs            = barChart (conn, schema, CmPgIo.GRAPH_NAME_FSYNCS,         m,  "IO 'FSyncs' By 'backend_type:object:context' per Second, average per " + m + " minutes (" + SN + ")");
		_CmPgIo_IoFsyncTime         = lineChart(conn, schema, CmPgIo.GRAPH_NAME_FSYNC_TIME,     -1, "IO 'FSync Time' in ms By 'backend_type:object:context' per Operation (" + SN + ")");
	}

	private IReportChart barChart(DbxConnection conn, String schema, String graphName, int minutes, String title)
	{
		if ( ! doTableExist(conn, schema, CmPgIo.CM_NAME + "_" + graphName) )
			return null;
		return createTsStackedBarChartFromGraph(conn, schema, CmPgIo.CM_NAME, graphName, minutes, true, "_Total", title);
	}

	private IReportChart lineChart(DbxConnection conn, String schema, String graphName, int maxValue, String title)
	{
		if ( ! doTableExist(conn, schema, CmPgIo.CM_NAME + "_" + graphName) )
			return null;
		return new ReportChartTimeSeriesLine(this, conn, schema, CmPgIo.CM_NAME, graphName, maxValue, true, null, true, title);
	}

	private IReportChart _CmPgIo_IoCacheHitNormalPct;
	private IReportChart _CmPgIo_IoCacheHitAllPct;

	private IReportChart _CmPgIo_IoHits         ;
	private IReportChart _CmPgIo_IoEvections    ;
	private IReportChart _CmPgIo_IoReuses       ;
	
	private IReportChart _CmPgIo_IoReads        ;
	private IReportChart _CmPgIo_IoReadTime     ;
	
	private IReportChart _CmPgIo_IoWrites       ;
	private IReportChart _CmPgIo_IoWriteTime    ;
	
	private IReportChart _CmPgIo_IoWritebacks   ;
	private IReportChart _CmPgIo_IoWritebackTime;
	
	private IReportChart _CmPgIo_IoExtends      ;
	private IReportChart _CmPgIo_IoExtendTime   ;
	
	private IReportChart _CmPgIo_IoFsyncs       ;
	private IReportChart _CmPgIo_IoFsyncTime    ;
}

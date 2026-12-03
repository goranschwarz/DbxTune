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

import org.jfree.chart.JFreeChart;
import org.jfree.data.general.Dataset;

public interface IReportChart
{

	JFreeChart getChart();

	Dataset getDataset();

	ReportEntryAbstract getReportEntry();

	String getGraphTitle();

	String getProblem();

	/** true if all values in the chart are 0 (or near zero) */
	boolean isAllDataValuesNearZero();

	Exception getException();

	IReportChart create();

	String getHtmlContent(String preText, String postText);

	void writeHtmlContent(Writer writer, String preText, String postText) throws IOException;
	void writeHtmlContent(Writer writer, String preText, String postText, String allDataValuesNearZeroTest) throws IOException;

	int getDefaultQueryTimeout();

	String getPreComment();

	String getPostComment();

}

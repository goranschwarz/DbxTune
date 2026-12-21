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

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.TimeZone;

import javax.imageio.ImageIO;
import javax.imageio.IIOImage;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.spi.IIORegistry;

import java.util.Set;

import org.apache.commons.codec.binary.Base64OutputStream;
import org.apache.commons.io.output.WriterOutputStream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jfree.chart.ChartRenderingInfo;
import org.jfree.chart.ChartUtils;
import org.jfree.chart.JFreeChart;
import org.jfree.data.category.DefaultCategoryDataset;
import org.jfree.data.category.CategoryDataset;
import org.jfree.data.general.Dataset;
import org.jfree.data.time.RegularTimePeriod;
import org.jfree.data.time.TimeSeries;
import org.jfree.data.time.TimeSeriesCollection;
import org.jfree.data.time.TimeSeriesDataItem;
import org.knowm.xchart.CategoryChart;
import org.knowm.xchart.CategoryChartBuilder;
import org.knowm.xchart.CategorySeries;
import org.knowm.xchart.XYChart;
import org.knowm.xchart.XYChartBuilder;
import org.knowm.xchart.XYSeries;
import org.knowm.xchart.style.AxesChartStyler;
import org.knowm.xchart.style.CategoryStyler;
import org.knowm.xchart.style.Styler;
import org.knowm.xchart.style.XYStyler;
import org.knowm.xchart.style.markers.SeriesMarkers;

import com.dbxtune.graph.TrendGraphColors;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

public abstract class ReportChartAbstract implements IReportChart
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(level = Level.ADVANCED, desc = "Daily Summary Report: image format of the charts embedded in the report (mail): `jpeg` (smaller) or `png` (sharper).")
	public static final String PROPKEY_inlineImageType = "DailySummaryReport.ReportChartAbstract.writeAsHtmlInlineImage.imgType";
	public static final String DEFAULT_inlineImageType = "jpeg";

	public enum ChartType
	{
		LINE, 
		STACKED_BAR
	};
	
//	public final static String SQL_WHERE_PREFIX = "SQL-WHERE:";
	public final static String SKIP_COLNAME_WITH_VALUE_ABOVE = "SKIP_COLNAME_WITH_VALUE_ABOVE:";
	
	public final static int CHART_HEIGHT_100 = 300;  // 100%
	public final static int CHART_WIDTH_100  = 1900; // 100%
	public final static int CHART_HEIGHT_90  = 270;  // 90%
	public final static int CHART_WIDTH_90   = 1710; // 80%
	public final static int CHART_HEIGHT_80  = 240;  // 80%
	public final static int CHART_WIDTH_80   = 1500; // 80% 
	public final static int CHART_HEIGHT_70  = 210;  // 70%
	public final static int CHART_WIDTH_70   = 1330; // 70%
	public final static int CHART_HEIGHT_60  = 180;  // 60%
	public final static int CHART_WIDTH_60   = 1130; // 60%
	public final static int CHART_HEIGHT_50  = 150;  // 50%
	public final static int CHART_WIDTH_50   = 950;  // 50%

//	public final static int CHART_HEIGHT_FULL_MSG = CHART_HEIGHT_80;
//	public final static int CHART_WIDTH_FULL_MSG  = CHART_WIDTH_80; 
//
//	public final static int CHART_HEIGHT_SHORT_MSG = CHART_HEIGHT_80;
//	public final static int CHART_WIDTH_SHORT_MSG  = CHART_WIDTH_80; 

	public final static int CHART_HEIGHT_FULL_MSG = CHART_HEIGHT_80;
	public final static int CHART_WIDTH_FULL_MSG  = CHART_WIDTH_80; 

	public final static int CHART_HEIGHT_SHORT_MSG = 190; // the mail: drawn at the size it is shown (no Chart.js there). The full report keeps the canvas size, so the page does not jump
	public final static int CHART_WIDTH_SHORT_MSG  = 780;

	/** The chart images: "xchart" (default, the newer look) or "jfreechart" (the old look). Chart.js in the full report is not affected */
	@PropDoc(level = Level.ADVANCED, desc = "How the report's chart images are drawn: `xchart` (the newer look) or `jfreechart` (the old look). The interactive Chart.js charts in the full report are not affected.")
	public static final String PROPKEY_IMAGE_RENDERER     = "DailySummaryReport.chart.image.renderer";
	public static final String DEFAULT_IMAGE_RENDERER     = "xchart";

	/** JPEG quality of the XChart images (0.0 - 1.0) */
	@PropDoc(level = Level.ADVANCED, desc = "JPEG quality of the XChart chart images, 0.0 - 1.0: higher is sharper but makes a bigger report.")
	public static final String PROPKEY_IMAGE_JPEG_QUALITY = "DailySummaryReport.chart.image.jpeg.quality";
	public static final double DEFAULT_IMAGE_JPEG_QUALITY = 0.75;

	/** Serie colors: the XChart images AND the Chart.js charts, so the image and the interactive chart look the same */
	/** Colors for the Postgres server log severities: the bad ones stand out, LOG (most messages, harmless) is light gray */
	public static final Map<String, Color> SEVERITY_COLORS = Map.of(
			// different hue AND lightness per level, so they can be told apart (also side by side in a small bar)
			"PANIC",   new Color(0x7e22ce), // purple
			"FATAL",   new Color(0xdc2626), // red
			"ERROR",   new Color(0xfb923c), // light orange
			"WARNING", new Color(0xfacc15), // yellow
			"LOG",     new Color(0xc4cbd4));

	/** Fixed colors per series name (null = the DSR_COLORS in series order) */
	private Map<String, Color> _seriesColors;

	/** Give some series a fixed color (for example {@link #SEVERITY_COLORS}), the others get the DSR_COLORS in series order. Returns this. */
	public ReportChartAbstract setSeriesColors(Map<String, Color> seriesColors)
	{
		_seriesColors = seriesColors;
		return this;
	}

	/** The color of a series: its fixed color, or the DSR_COLORS in series order */
	protected Color seriesColor(Object name, int index)
	{
		Color c = _seriesColors == null || name == null ? null : _seriesColors.get(name.toString());
		return c != null ? c : DSR_COLORS[index % DSR_COLORS.length];
	}

	public static final Color[] DSR_COLORS = {
		new Color(0x2563eb), new Color(0xea580c), new Color(0x16a34a), new Color(0x9333ea), new Color(0xdc2626),
		new Color(0x0891b2), new Color(0xca8a04), new Color(0x64748b), new Color(0xdb2777), new Color(0x65a30d),
		new Color(0x4f46e5), new Color(0x0d9488), new Color(0xb45309), new Color(0x7c3aed), new Color(0x475569) };

	/** Max data points per serie in the full report's Chart.js charts; more points are downsampled (MIN and MAX per bucket). 0 = off (all points) */
	@PropDoc(level = Level.ADVANCED, unit = "points", desc = "Max data points per series in the full report's Chart.js charts; more points are downsampled (min and max per bucket, so peaks stay). 0 = all points.")
	public static final String PROPKEY_CHARTJS_MAX_POINTS = "DailySummaryReport.chartJs.maxPoints";
	public static final int    DEFAULT_CHARTJS_MAX_POINTS = CHART_WIDTH_FULL_MSG; // about one point per pixel
	
	
	private JFreeChart _chart;
	private Dataset    _dataset;

	protected double   _minDataValue = 0d;
	protected double   _maxDataValue = 0d;
	protected boolean  _hasMinMaxDataValue = false;


	private String     _problem;
	private Exception  _exception;
	private int        _defaultQueryTimeout = 0; 

	private String     _preComment;
	private String     _postComment;

	
	private ReportEntryAbstract _reportEntry;
	private DbxConnection _conn;
	private String        _schemaName;
	private ChartType     _chartType;
	private String        _cmName;
	private String        _graphName;
	private String        _graphTitle;
	private int           _maxValue;
	protected boolean     _isSorted;
	private String        _chartId;  // used to create 
	private static long   _chartIdCounter = 0; // incremented in the constructor for every creation.
	
	@Override public JFreeChart          getChart()               { return _chart;               }
	@Override public Dataset             getDataset()             { return _dataset;             }
	@Override public ReportEntryAbstract getReportEntry()         { return _reportEntry;         }
	          public DbxConnection       getConnection()          { return _conn;                }
	          public String              getSchemaName()          { return _schemaName;          }
	          public ChartType           getChartType()           { return _chartType;           }
	          public String              getCmName()              { return _cmName;              }
	          public String              getGraphName()           { return _graphName;           }
	@Override public String              getGraphTitle()          { return _graphTitle;          }
	@Override public String              getProblem()             { return _problem;             }
	@Override public Exception           getException()           { return _exception;           }
	@Override public int                 getDefaultQueryTimeout() { return _defaultQueryTimeout; }
	@Override public String              getPreComment()          { return _preComment;          }
	@Override public String              getPostComment()         { return _postComment;         }

	public String getSchemaNameSqlPrefix()
	{
		if (StringUtil.isNullOrBlank(_schemaName))
			return "";

		if (_conn == null)
			return "[" + _schemaName + "]."; 
		
		return _conn.getLeftQuote() + _schemaName + _conn.getRightQuote() + "."; 
	}
	
	public void setChart              (JFreeChart          chart      ) { _chart               = chart;       }
	public void setDataset            (Dataset             dataset    ) { _dataset             = dataset;     }
	public void setReportEntry        (ReportEntryAbstract reportEntry) { _reportEntry         = reportEntry; }
	public void setConnection         (DbxConnection       conn       ) { _conn                = conn;        }
	public void setSchemaName         (String              schemaName ) { _schemaName          = schemaName;  }
	public void setChartType          (ChartType           chartType  ) { _chartType           = chartType;   }
	public void setCmName             (String              cmName     ) { _cmName              = cmName;      }
	public void setGraphName          (String              graphName  ) { _graphName           = graphName;   }
	public void setGraphTitle         (String              graphTitle ) { _graphTitle          = graphTitle;  }
	public void setProblem            (String              problem    ) { _problem             = problem;     }
	public void setException          (Exception           ex         ) { _exception           = ex;          }
	public void setDefaultQueryTimeout(int                 seconds    ) { _defaultQueryTimeout = seconds;     }
	public void setPreComment         (String              preComment ) { _preComment          = preComment;  }
	public void setPostComment        (String              postComment) { _postComment         = postComment; }

	public ReportChartAbstract(ReportEntryAbstract reportEntry, DbxConnection conn, String schemaName, ChartType chartType, String cmName, String graphName, String graphTitle, int maxValue, boolean sorted)
	{
		_reportEntry     = reportEntry;
		_conn            = conn;
		_schemaName      = schemaName;
		_chartType       = chartType;
		_cmName          = cmName;
		_graphName       = graphName; 
		_graphTitle      = graphTitle;
		_maxValue        = maxValue;
		_isSorted        = sorted;
		
		_chartIdCounter++;
		_chartId         = _cmName + "_" + _chartIdCounter;
	}

	@Override
	public IReportChart create()
	{
		try
		{
			// Create the dataset
			setDataset(createDataset());
				
			// Create the graph/chart
			if (getDataset() != null)
			{
				setChart(createChart());
			}
		}
		catch (RuntimeException rte)
		{
			setProblem("Problems creating ReportChartObject, Caught: " + rte);
			setException(rte);

			_logger.warn("Problems creating ReportChartObject, caught RuntimeException.", rte);
		}

		return this;
	}

	protected int getJsChartSizeHeight()
	{
		return CHART_HEIGHT_FULL_MSG;
	}
	
	protected int getJsChartSizeWidth()
	{
		return CHART_WIDTH_FULL_MSG;
	}

	protected int getImageSizeHeight()
	{
//		return CHART_HEIGHT_FULL_MSG;
		if (getReportEntry() != null)
		{
			if (getReportEntry().isFullMessageType())
				return CHART_HEIGHT_FULL_MSG;
			
			if (getReportEntry().isShortMessageType())
				return CHART_HEIGHT_SHORT_MSG;
		}

		return CHART_HEIGHT_FULL_MSG;
	}
	
	protected int getImageSizeWidth()
	{
//		return CHART_WIDTH_FULL_MSG;
		if (getReportEntry() != null)
		{
			if (getReportEntry().isFullMessageType())
				return CHART_WIDTH_FULL_MSG;
			
			if (getReportEntry().isShortMessageType())
				return CHART_WIDTH_SHORT_MSG;
		}

		return CHART_WIDTH_FULL_MSG;
	}

	/**
	 * Can be called when creating data set to indicate what value is the min/max value in the data set<br>
	 * This can then be used to check "things" when creating the renders
	 * 
	 * @param dataValue  The value which we will do: <code>Math.min()</code> and <code>Math.max()</code> on
	 */
	public void setDatasetMinMaxValue(Double dataValue)
	{
		if (dataValue == null)
			return;

		_hasMinMaxDataValue = true;

		_minDataValue = Math.min(_minDataValue, dataValue.doubleValue());
		_maxDataValue = Math.max(_maxDataValue, dataValue.doubleValue());
	}
	/** For the mail's key facts: "avg / max" of the FIRST serie of a time series chart, for example "23 % / 71 %". null when there is no data */
	public static String avgMaxOfFirstSerie(IReportChart chart, String unit)
	{
		if (chart == null || ! (chart.getDataset() instanceof TimeSeriesCollection))
			return null;
		TimeSeriesCollection tsc = (TimeSeriesCollection) chart.getDataset();
		if (tsc.getSeriesCount() == 0 || tsc.getSeries(0).getItemCount() == 0)
			return null;

		TimeSeries ts = tsc.getSeries(0);
		double sum = 0, max = 0;
		int    cnt = 0;
		for (int i = 0; i < ts.getItemCount(); i++)
		{
			Number val = ts.getValue(i);
			if (val == null)
				continue;
			sum += val.doubleValue();
			max  = Math.max(max, val.doubleValue());
			cnt++;
		}
		if (cnt == 0)
			return null;
		return Math.round(sum / cnt) + unit + " / " + Math.round(max) + unit;
	}

	/**
	 * For {@link IReportEntry#getLlmDigest()}: the numbers of a chart, one line per series, the 'maxSeries' series with the highest total first.
	 * <ul>
	 *   <li>A time series (line) chart: avg, p95, max and the time of the max (a level, like CPU %)</li>
	 *   <li>A stacked bar chart (one bar per interval): the total of the day, avg and max per interval, and the interval of the max (an amount, like wait seconds)</li>
	 * </ul>
	 *
	 * @return the text, or null when the chart has no data
	 */
	public static String llmDigestSeries(IReportChart chart, int maxSeries, String unit)
	{
		if (chart == null)
			return null;
		Dataset dataset = chart.getDataset();

		// One entry per series that has data: name -> the values and the time (label) of each
		List<String>       names  = new ArrayList<>();
		List<List<Double>> values = new ArrayList<>();
		List<List<Object>> times  = new ArrayList<>();
		boolean isLine = dataset instanceof TimeSeriesCollection;
		if (isLine)
		{
			TimeSeriesCollection tsc = (TimeSeriesCollection) dataset;
			for (int s = 0; s < tsc.getSeriesCount(); s++)
			{
				TimeSeries ts = tsc.getSeries(s);
				List<Double> v = new ArrayList<>();
				List<Object> t = new ArrayList<>();
				for (int i = 0; i < ts.getItemCount(); i++)
					if (ts.getValue(i) != null) { v.add(ts.getValue(i).doubleValue()); t.add(ts.getTimePeriod(i).getStart()); }
				names.add(String.valueOf(ts.getKey())); values.add(v); times.add(t);
			}
		}
		else if (dataset instanceof CategoryDataset)
		{
			CategoryDataset cd = (CategoryDataset) dataset;
			for (int r = 0; r < cd.getRowCount(); r++)
			{
				List<Double> v = new ArrayList<>();
				List<Object> t = new ArrayList<>();
				for (int c = 0; c < cd.getColumnCount(); c++)
					if (cd.getValue(r, c) != null) { v.add(cd.getValue(r, c).doubleValue()); t.add(cd.getColumnKey(c)); }
				names.add(String.valueOf(cd.getRowKey(r))); values.add(v); times.add(t);
			}
		}
		else
		{
			return null;
		}

		// One row per series: name, sum, avg, p95, max, time of max
		List<Object[]> rows = new ArrayList<>();
		for (int s = 0; s < names.size(); s++)
		{
			List<Double> v = values.get(s);
			if (v.isEmpty())
				continue;
			double sum = 0, max = -Double.MAX_VALUE;
			Object maxAt = null;
			for (int i = 0; i < v.size(); i++)
			{
				sum += v.get(i);
				if (v.get(i) > max) { max = v.get(i); maxAt = times.get(s).get(i); }
			}
			List<Double> sorted = new ArrayList<>(v);
			Collections.sort(sorted);
			double p95 = sorted.get((int) Math.max(0, Math.min(sorted.size() - 1, Math.ceil(sorted.size() * 0.95) - 1)));
			rows.add(new Object[] { names.get(s), sum, sum / v.size(), p95, max, maxAt });
		}
		if (rows.isEmpty())
			return null;
		rows.sort((a, b) -> Double.compare((Double) b[1], (Double) a[1]));

		String u = StringUtil.hasValue(unit) ? " (" + unit.trim() + ")" : "";
		StringBuilder sb = new StringBuilder();
		if (isLine)
			sb.append("series | avg").append(u).append(" | p95").append(u).append(" | max").append(u).append(" | max at\n");
		else
			sb.append("series | total").append(u).append(" | avg per interval | max per interval | max at\n");
		for (int r = 0; r < Math.min(maxSeries, rows.size()); r++)
		{
			Object[] row = rows.get(r);
			sb.append(ReportEntryAbstract.llmDigestValue(row[0])).append(" | ")
			  .append(ReportEntryAbstract.llmDigestValue(isLine ? row[2] : row[1])).append(" | ")
			  .append(ReportEntryAbstract.llmDigestValue(isLine ? row[3] : row[2])).append(" | ")
			  .append(ReportEntryAbstract.llmDigestValue(row[4])).append(" | ")
			  .append(ReportEntryAbstract.llmDigestValue(row[5])).append("\n");
		}
		if (rows.size() > maxSeries)
			sb.append("(").append(rows.size() - maxSeries).append(" smaller series not shown)\n");
		return sb.toString();
	}

	public Double getDatasetMinValue() { return _minDataValue; }
	public Double getDatasetMaxValue() { return _maxDataValue; }
	
	public boolean isAllDataValuesNearZero()
	{
		// If method setDatasetMinMaxValue() wasn't called, then we dont know that min/max values, so return false
		if (_hasMinMaxDataValue == false)
			return false;

		double minVal = 0.0001;
		double maxVal = 0.0001;

//System.out.println("isAllDataValuesNearZero(): <<<<< " + ((getDatasetMinValue() >minVal && getDatasetMaxValue() < maxVal) || (getDatasetMinValue() == 0d && getDatasetMaxValue() == 0d)) + ", min=" + getDatasetMinValue() + ", max=" + getDatasetMaxValue());

		if (getDatasetMinValue() == 0d && getDatasetMaxValue() == 0d)
			return true;

		if (getDatasetMinValue() > minVal && getDatasetMaxValue() < maxVal)
			return true;

		return false;
	}

	/**
	 * 
	 * @return
	 */
	protected abstract JFreeChart createChart();

	/**
	 * 
	 * @return
	 */
	protected abstract Dataset createDataset();
	
	@Override
	public String getHtmlContent(String preText, String postText)
	{
		StringWriter writer = new StringWriter();
		
		// StringWriter do not throw exception, but the interface does, do not care about the Exception 
		try { writeHtmlContent(writer, preText, postText); }
		catch (IOException ignore) {}

		return writer.toString();
	}

	
//	@Override
//	public String getHtmlContent(String preText, String postText)
//	{
//		StringBuilder sb = new StringBuilder();
//
//		// Any PROBLEMS... return at the end of this block
//		if (StringUtil.hasValue(_problem))
//		{
//			sb.append(_problem);
//			sb.append("<br>\n");
//
//			if (_exception != null)
//			{
//				sb.append("<b>Exception:</b> ").append(_exception.toString()).append("<br>\n");
//				sb.append("<pre>");
//				sb.append(StringUtil.exceptionToString(_exception));
//				sb.append("</pre>");
//			}
//
//			return sb.toString();
//		}
//
//
//		// Pre Text
//		if (StringUtil.hasValue(preText))
//		{
//			sb.append(preText);
//			sb.append("<br>\n");
//		}
//		if (StringUtil.hasValue(getPreComment()))
//		{
//			sb.append(getPreComment());
//			sb.append("<br>\n");
//		}
//
//		// CHART
//		sb.append("<br>\n");
//		sb.append(toHtmlInlineImage());
//		sb.append("<br>\n");
//
//		// Post Text
//		if (StringUtil.hasValue(postText))
//		{
//			sb.append(postText);
//			sb.append("<br>\n");
//		}
//		if (StringUtil.hasValue(getPostComment()))
//		{
//			sb.append(getPostComment());
//			sb.append("<br>\n");
//		}
//
//		return sb.toString();
//	}

	
	public String toHtmlInlineImage()
	{
		StringWriter writer = new StringWriter();
		
		// StringWriter do not throw exception, but the interface does, do not care about the Exception 
		try { writeAsHtmlInlineImage(writer); }
		catch (IOException ignore) {}

		return writer.toString();
	}
	
//	public String toHtmlInlineImage()
//	{
//		if (_chart == null)
//		{
//			return "<b>Chart object is NULL... in ReportChartObject.toHtmlInlineImage()</b> <br> \n";
//		}
//		
//		try
//		{
////			OutputStream out = new FileOutputStream("c:/tmp/xxx.png");
//			ByteArrayOutputStream bo = new ByteArrayOutputStream();
//			Base64OutputStream b64o = new Base64OutputStream(bo, true);
//
//			// writeChartAsPNG produces the same size with compression="default" (just using with, height), compression=0 and compression=9
//			// So no difference here... 
//			int     width       = 1900;
//			int     height      = 300;
//			boolean encodeAlpha = false;
//			int     compression = 0;
////			ChartUtils.writeChartAsPNG(b64o, _chart, 2048, 300);
//			ChartUtils.writeChartAsPNG(b64o, _chart, width, height, encodeAlpha, compression);
////			ChartUtils.writeChartAsJPEG(b64o, _chart, width, height);
//
//			String base64Str = new String(bo.toByteArray());
//
////			String htmlStr = "<img width='" + width + "' height='" + height + "' src='data:image/png;base64," + base64Str + "'>";
//			String htmlStr = "<img width='" + width + "' height='" + height + "' src='data:image/jpeg;base64," + base64Str + "'>";
//			return htmlStr;
//		}
//		catch (IOException ex)
//		{
//			_exception = ex;
//			_problem = ex.toString();
//
//			return "";
//		}
//	}


	@Override
	public void writeHtmlContent(Writer sb, String preText, String postText)
	throws IOException
	{
		writeHtmlContent(sb, preText, postText, null);
	}

	@Override
	public void writeHtmlContent(Writer sb, String preText, String postText, String allDataValuesNearZeroTest)
	throws IOException
	{
//		StringBuilder sb = new StringBuilder();

		// Any PROBLEMS... return at the end of this block
		if (StringUtil.hasValue(_problem))
		{
			sb.append(_problem);
			sb.append("<br>\n");

			if (_exception != null)
			{
				sb.append("<b>Exception:</b> ").append(_exception.toString()).append("<br>\n");
				sb.append("<pre>");
				sb.append(StringUtil.exceptionToString(_exception));
				sb.append("</pre>");
			}

			return;
		}

		// If everything in the graph is NEAR ZERO... Print this instead
		if (isAllDataValuesNearZero() && StringUtil.hasValue(allDataValuesNearZeroTest))
		{
			sb.append("<p style='color:green;'>").append(allDataValuesNearZeroTest).append("</p>\n");
			sb.append("<br>\n");
			return;
		}

		// Pre Text
		if (StringUtil.hasValue(preText))
		{
			sb.append(preText);
			sb.append("<br>\n");
		}
		if (StringUtil.hasValue(getPreComment()))
		{
			sb.append(getPreComment());
			sb.append("<br>\n");
		}

		// CHART
		sb.append("<br>\n");
		//sb.append(toHtmlInlineImage());
		writeAsHtmlInlineImage(sb);           // Write as <img id='img_" + _cmName + _graphTitle + "' src='data:image/png;base64,...>
		// Mail: no Chart.js (mail readers do not run JavaScript, they show the image above), it was ~50% of a chart's size in the mail
		boolean isMail = getReportEntry() != null && (getReportEntry().isShortMessageType() || getReportEntry().isMinimalMessageType());
		if ( ! isMail )
			writeAsChartJs(sb);               // Write as <canvas id='canvas_" + _cmName + _graphTitle + "'>...</div>
		sb.append("<br>\n");

		if (_isSorted)
		{
			sb.append("<b>Note:</b> The above chart is sorted by summary of all values in each series (most active serie is first).");
			sb.append("<br>\n");
		}

		// Post Text
		if (StringUtil.hasValue(postText))
		{
			sb.append(postText);
			sb.append("<br>\n");
		}
		if (StringUtil.hasValue(getPostComment()))
		{
			sb.append(getPostComment());
			sb.append("<br>\n");
		}
	}

	public void writeAsChartJs(Writer writer)
	throws IOException
	{
		// Only write this once (keep the status field in the "head" report)
		if (getReportEntry().hasStatusEntry("chartJs_writeOnce") == false)
		{
			getReportEntry().setStatusEntry("chartJs_writeOnce");

			String name = "chartJs";
			String label = "Initializing Chart Info : "; // The extra space before ":" to align with "spark-line" a bit better 
			String topPx = "50px";
			
			writer.append("\n");
			writer.append("\n");
			writer.append("<div id='" + name + "-progress-div' style='display:none'> \n");
			writer.append("  <label for='" + name + "-progress-bar'>" + label + "</label> \n");
			writer.append("  <progress id='" + name + "-progress-bar' max='100' style='height: 20px; width:50%;'></progress> \n");
			writer.append("  <button id='" + name + "-stop-progress-but' onclick='stopChartInit()' type='button' class='btn btn-primary btn-sm'>Stop</button> \n");
			writer.append("</div>\n");

			writer.append("\n");
			writer.append("<script type='text/javascript'>\n");
			writer.append("\n");
			writer.append("    // The charts in this report, and their configs. \n");
			writer.append("    // NOTE: 'chartJsListToLoad' is NOT a work queue any more -- it is the list of \n");
			writer.append("    //       charts to OBSERVE. Each chart is created on demand, when it is about \n");
			writer.append("    //       to be scrolled into view. \n");
			writer.append("    const chartJsListToLoad  = []; \n");
			writer.append("    const chartJsListCreated = []; \n");
			writer.append("      var chartJsListMax     = 0; \n");
			writer.append("    const chartJsConfMap     = new Map(); \n");
			writer.append("\n");
			writer.append("    // Charts waiting to be created (tagName), and the tag each observed <img> belongs to \n");
			writer.append("    const chartJsRenderQueue = []; \n");
			writer.append("    const chartJsElemTagMap  = new WeakMap(); \n");
			writer.append("      var chartJsObserver    = null; \n");
			writer.append("      var chartJsBusy        = false; \n");
			writer.append("      var chartJsBurstDone   = 0; \n");
			writer.append("      var chartJsProgressTimer = null; \n");
			writer.append("\n");

			writer.append("    // function called when pressing 'Stop' button right next to the progress bar \n");
			writer.append("    function stopChartInit() \n");
			writer.append("    { \n");
			writer.append("        console.log('-stopChartInit-');  \n");
			writer.append("        while (chartJsRenderQueue.length !== 0) \n");
			writer.append("            chartJsRenderQueue.shift(); \n");
			writer.append("\n");
			writer.append("        // Really stop: without disconnecting, the next scroll would just start it again \n");
			writer.append("        if (chartJsObserver) \n");
			writer.append("        { \n");
			writer.append("            chartJsObserver.disconnect(); \n");
			writer.append("            chartJsObserver = null; \n");
			writer.append("        } \n");
			writer.append("    } \n");
			writer.append("\n");

			writer.append("    // Create ONE chart, and swap the static image for the interactive canvas \n");
			writer.append("    function drawChart(tagName) \n");
			writer.append("    { \n");
			writer.append("        var config  = chartJsConfMap.get(tagName); \n");
			writer.append("        var ctx     = document.getElementById('canvas_' + tagName).getContext('2d'); \n");
			writer.append("        var chartjs = new Chart(ctx, config); \n");
			writer.append("        chartJsListCreated.push(chartjs); \n");
			writer.append("\n");
			writer.append("        // The canvas takes exactly the image's place, so the page does not jump: Chart.js makes the canvas 'display:block' (one line taller: the <br> after it gets a line of its own), \n");
			writer.append("        // and the image has 'vertical-align:middle' (Bootstrap), the canvas 'baseline' (4px taller) \n");
			writer.append("        chartjs.canvas.style.display       = 'inline'; \n");
			writer.append("        chartjs.canvas.style.verticalAlign = 'middle'; \n");
			writer.append("\n");
			writer.append("        // HIDE the image, and SHOW the chart! \n");
			writer.append("        document.getElementById('img_'       + tagName).style.display = 'none'; \n");   // hide
			// 'inline', not 'block': the canvas then sits on the same line as the image did (with the <br> after it)
			writer.append("        document.getElementById('div_chart_' + tagName).style.display = 'inline'; \n");  // show
			writer.append("    } \n");
			writer.append("\n");

			writer.append("    // Pump: create one queued chart per tick, so the page stays responsive while scrolling \n");
			writer.append("    function loadNextChart() \n");
			writer.append("    { \n");
			writer.append("        // Nothing left in this burst; hide the progressbar and go idle \n");
			writer.append("        if (chartJsRenderQueue.length === 0) \n");
			writer.append("        { \n");
			writer.append("            console.log('-end-of-" + name + "-to-load-');  \n");
			writer.append("            chartJsBusy      = false; \n");
			writer.append("            chartJsBurstDone = 0; \n");
			writer.append("            hideChartProgressBar(); \n");
			writer.append("            return; \n");
			writer.append("        } \n");
			writer.append("\n");
			writer.append("        var pctLoaded = chartJsBurstDone / (chartJsBurstDone + chartJsRenderQueue.length) * 100; \n");
			writer.append("        document.getElementById('" + name + "-progress-bar').value = pctLoaded; \n");
			writer.append("\n");
			writer.append("        var tagName = chartJsRenderQueue.shift(); \n");
			writer.append("        console.log('-creating-chart: ' + tagName);  \n");
			writer.append("        drawChart(tagName); \n");
			writer.append("        chartJsBurstDone++; \n");
			writer.append("\n");
			writer.append("        setTimeout(loadNextChart, 0); \n");
			writer.append("    } \n");
			writer.append("\n");

			writer.append("    // IntersectionObserver callback: queue up whatever just came into view \n");
			writer.append("    function onChartVisible(entries) \n");
			writer.append("    { \n");
			writer.append("        for (var i = 0; i < entries.length; i++) \n");
			writer.append("        { \n");
			writer.append("            if ( ! entries[i].isIntersecting) \n");
			writer.append("                continue; \n");
			writer.append("\n");
			writer.append("            // create each chart once, then stop watching its image \n");
			writer.append("            if (chartJsObserver) \n");
			writer.append("                chartJsObserver.unobserve(entries[i].target); \n");
			writer.append("            chartJsRenderQueue.push(chartJsElemTagMap.get(entries[i].target)); \n");
			writer.append("        } \n");
			writer.append("\n");
			writer.append("        if (chartJsRenderQueue.length !== 0 && ! chartJsBusy) \n");
			writer.append("        { \n");
			writer.append("            chartJsBusy = true; \n");
			writer.append("            showChartProgressBar(); \n");
			writer.append("            loadNextChart(); \n");
			writer.append("        } \n");
			writer.append("    } \n");
			writer.append("\n");

			writer.append("    // Only SHOW the progress row if this burst lasts long enough to be worth reporting. \n");
			writer.append("    // Since charts are now created on demand, most bursts are one or two charts and \n");
			writer.append("    // last a few hundred ms -- showing the row for those only makes it flicker while scrolling. \n");
			writer.append("    function showChartProgressBar() \n");
			writer.append("    { \n");
			writer.append("        if (chartJsProgressTimer === null)  \n");
			writer.append("            chartJsProgressTimer = setTimeout(showChartProgressBarNow, 500);  \n");
			writer.append("    } \n");
			writer.append("\n");
			writer.append("    function hideChartProgressBar() \n");
			writer.append("    { \n");
			writer.append("        if (chartJsProgressTimer !== null)  \n");
			writer.append("        { \n");
			writer.append("            clearTimeout(chartJsProgressTimer);  \n");
			writer.append("            chartJsProgressTimer = null;  \n");
			writer.append("        } \n");
			writer.append("        document.getElementById('" + name + "-progress-div').style.display = 'none'; \n");   // hide
			writer.append("    } \n");
			writer.append("\n");
			writer.append("    function showChartProgressBarNow() \n");
			writer.append("    { \n");
			writer.append("        chartJsProgressTimer = null;  \n");
			writer.append("        var div = document.getElementById('" + name + "-progress-div'); \n");
			writer.append("        div.style.display = 'block'; \n");  // show
			writer.append("\n");
			writer.append("        // if possible move the div into the 'progress-area' or add some attributes to it. \n");
			writer.append("        if (div.parentNode && div.parentNode.id === 'progress-area') \n");
			writer.append("            return; \n");
			writer.append("        if (document.getElementById('progress-area')) \n");
			writer.append("        { \n");
			writer.append("            console.log('Moving div: " + name + "-progress-div --to--> div: progress-area');  \n");
			writer.append("            $('#" + name + "-progress-div').detach().appendTo('#progress-area'); \n");
			writer.append("        } \n");
			writer.append("        else \n");
			writer.append("        { \n");
			writer.append("            console.log('Cant find div: progress-area. instead; Setting some css options for div: " + name + "-progress-div');  \n");
			writer.append("            $('#" + name + "-progress-div').css({'position':'fixed', 'background-color':'white', 'top':'" + topPx + "', 'left':'20px', 'width':'100%'}); \n");
			writer.append("        } \n");
			writer.append("    } \n");
			writer.append("\n");

			writer.append("    // Set up lazy loading: observe each chart's static image, create the real chart when it \n");
			writer.append("    // nears the viewport. \n");
			writer.append("    // NOTE: we observe 'img_<tag>' and NOT 'div_chart_<tag>' -- the latter starts as \n");
			writer.append("    //       display:none, and IntersectionObserver never reports a display:none element. \n");
			writer.append("    //       The image is the server rendered PNG of the very same chart, so until the real \n");
			writer.append("    //       chart is created the reader sees the correct picture anyway (just not interactive). \n");
			writer.append("    function initChartLazyLoad() \n");
			writer.append("    { \n");
			writer.append("        var i, tagName, img; \n");
			writer.append("\n");
			writer.append("        // Debug: URL option 'charts=image' keeps the server rendered images (no Chart.js), 'charts=js' (default) = Chart.js \n");
			writer.append("        if (new URLSearchParams(window.location.search).get('charts') === 'image') \n");
			writer.append("        { \n");
			writer.append("            console.log('URL option charts=image: showing the images, no Chart.js charts.'); \n");
			writer.append("            return; \n");
			writer.append("        } \n");
			writer.append("\n");
			writer.append("        // No IntersectionObserver (old browser / some mail readers): behave like before \n");
			writer.append("        if (typeof IntersectionObserver === 'undefined') \n");
			writer.append("        { \n");
			writer.append("            console.log('No IntersectionObserver: creating ALL charts up front.'); \n");
			writer.append("            for (i = 0; i < chartJsListToLoad.length; i++) \n");
			writer.append("                drawChart(chartJsListToLoad[i]); \n");
			writer.append("            return; \n");
			writer.append("        } \n");
			writer.append("\n");
			writer.append("        // 600px: start creating just BEFORE it is scrolled into view \n");
			writer.append("        chartJsObserver = new IntersectionObserver(onChartVisible, { rootMargin: '600px 0px' }); \n");
			writer.append("\n");
			writer.append("        for (i = 0; i < chartJsListToLoad.length; i++) \n");
			writer.append("        { \n");
			writer.append("            tagName = chartJsListToLoad[i]; \n");
			writer.append("            img     = document.getElementById('img_' + tagName); \n");
			writer.append("\n");
			writer.append("            // No image to hang the observer on -- fall back to creating it right away \n");
			writer.append("            if ( ! img) \n");
			writer.append("            { \n");
			writer.append("                chartJsRenderQueue.push(tagName); \n");
			writer.append("                continue; \n");
			writer.append("            } \n");
			writer.append("\n");
			writer.append("            chartJsElemTagMap.set(img, tagName); \n");
			writer.append("            chartJsObserver.observe(img); \n");
			writer.append("            chartJsListMax++; \n");
			writer.append("        } \n");
			writer.append("        console.log('-chartjs-lazy-load-armed- observed=' + chartJsListMax + ', charts=' + chartJsListToLoad.length); \n");
			writer.append("\n");
			writer.append("        // anything without an image still needs drawing \n");
			writer.append("        if (chartJsRenderQueue.length !== 0 && ! chartJsBusy) \n");
			writer.append("        { \n");
			writer.append("            chartJsBusy = true; \n");
			writer.append("            showChartProgressBar(); \n");
			writer.append("            loadNextChart(); \n");
			writer.append("        } \n");
			writer.append("    } \n");
			writer.append("\n");
			writer.append("    // Chart time labels are written as: first epoch ms + the deltas (ms) to the previous label; and only once for charts with the same labels \n");
			writer.append("    function dsrTsDecode(start, deltas) \n");
			writer.append("    { \n");
			writer.append("        var arr = [start], ts = start; \n");
			writer.append("        for (var i = 0; i < deltas.length; i++) \n");
			writer.append("            arr.push(ts += deltas[i]); \n");
			writer.append("        return arr; \n");
			writer.append("    } \n");
			writer.append("\n");
			writer.append("    // Arm the lazy loader at page load \n");
			writer.append("    document.addEventListener('DOMContentLoaded', function() \n");
			writer.append("    { \n");
			writer.append("        initChartLazyLoad(); \n");
			writer.append("    }); \n");
			writer.append("\n");
			writer.append("\n");
			writer.append("    const chartAreaBackgroundPlugin = {                                                               \n");
			writer.append("        id: 'chartAreaBackgroundPlugin',                                                            \n");
			writer.append("        beforeDraw: function (chart, args, options) {                                               \n");
//			writer.append("            console.log('beforeDraw', chart, args, options);                                        \n");
			writer.append("            var ctx = chart.ctx;                                                                    \n");
			writer.append("            var chartArea = chart.chartArea;                                                        \n");
			writer.append("                                                                                                    \n");
			writer.append("            ctx.save();                                                                             \n");
//			writer.append("            ctx.fillStyle = 'rgba(251, 85, 85, 0.4)';                                               \n"); // Pink
			writer.append("            ctx.fillStyle = options.bgColor;                                                        \n");
			writer.append("            ctx.fillRect(chartArea.left, chartArea.top, chartArea.right - chartArea.left, chartArea.bottom - chartArea.top); \n");
			writer.append("            ctx.restore();                                                                          \n");
			writer.append("        }                                                                                           \n");
			writer.append("    };                                                                                              \n");
			writer.append("\n");
			writer.append("</script>\n");
			writer.append("\n");
			writer.append("\n");
			
			// reference/call the above using:
			// var config = {
			//     ...
			//     options: { 
			//         plugins: { 
			//             chartAreaBackgroundPlugin: { 
			//                 bgColor: 'rgba(191, 191, 191, 0.4)', 
			//             },
			//         },
			//     },
			//     plugins: [ chartAreaBackgroundPlugin ]
			// }
		}

		if (ChartType.LINE.equals(_chartType))
		{
			writeAsChartJsLineChart(writer);
		}
		else if (ChartType.STACKED_BAR.equals(_chartType))
		{
			writeAsChartJsStackedBarChart(writer);
		}
		else
		{
			throw new RuntimeException("Unhandled ChartType '" + _chartType + "'.");
		}
	}


	/**
	 * @param labelsJs  The JavaScript for the x axis labels: an array, or the name of a 'const' declared in 'preJs'
	 * @param preJs     JavaScript written before the chart options (can be ""), for example the shared time labels
	 */
	private void writeAsChartJsHtmlAndJsCode(Writer writer, ChartType chartType, String labelsJs, String preJs, LinkedHashMap<String, List<Number>> seriesDataVal)
	throws IOException
	{
		String tagName    = _chartId;
		String chartLabel = _graphTitle.replace("'", "\\'"); // escape single-quote[']

		String type = null;
		if      (ChartType.LINE       .equals(chartType)) type = "line";
		else if (ChartType.STACKED_BAR.equals(chartType)) type = "bar";
		else throw new IllegalArgumentException("chartType '" + chartType + "' is not supported.");
		
		int width  = getJsChartSizeWidth();
		int height = getJsChartSizeHeight();

		// If we have a lot of "labels", the chart area will shrink, so make it slightly bigger here
		height = chartJsCanvasHeight(width, height, seriesDataVal.keySet());
		
		// Write the HTML part, with values from: getDataset()
		writer.append("\n");
		writer.append("\n");
		writer.append("<div id='div_chart_" + tagName + "' style='display:none'>\n");
		writer.append("<canvas id='canvas_" + tagName + "' width='" + width + "' height='" + height + "'></canvas> \n");
		writer.append("</div>\n");

		// Write the JavaScript part... which will hide the IMAGE and show the ChartJS object
		writer.append("\n");
		writer.append("\n");
		writer.append("<script type='text/javascript'>\n");
		
		writer.append(preJs);
		if (ChartType.LINE.equals(chartType)) // Helpers for line charts (declared once)
		{
			// The null values (no value in that sample) are left out of the data: Chart.js only spans "spanGaps: <ms>" over points that are NOT in the data (a null point always breaks the line)
			writer.append("if (typeof dsrDropNullPoints === 'undefined') { \n");
			writer.append("    var dsrDropNullPoints = function(cfg) { \n");
			writer.append("        const lbl = cfg.data.labels; \n");
			writer.append("        cfg.data.datasets.forEach(ds => { ds.data = ds.data.map((y, i) => ({ x: lbl[i], y: y })).filter(p => p.y != null); }); \n");
			writer.append("    }; \n");
			// Point radius: 2 for a value without another value within 10 minutes (no line is drawn to it), else 0
			writer.append("    var dsrIsolatedPointRadius = function(ctx) { \n");
			writer.append("        const d = ctx.dataset.data, i = ctx.dataIndex, xs = ctx.chart.scales.x; \n");
			writer.append("        if (ctx.type !== 'data' || !xs || !d[i]) return 0; \n");
			writer.append("        const t = xs.parse(d[i].x), near = j => j >= 0 && j < d.length && Math.abs(xs.parse(d[j].x) - t) <= 600000; \n");
			writer.append("        return (near(i - 1) || near(i + 1)) ? 0 : 2; \n");
			writer.append("    }; \n");
			writer.append("} \n");
		}
		writer.append("// Create option and a ChartJS object \n");
		writer.append("const options_" + tagName + " = { \n");
//		writer.append("const options = { \n");

		writer.append("    type: '" + type + "', \n");

		writer.append("    data: \n");
		writer.append("    { \n");
		writer.append("        labels: " + labelsJs + ", \n");
		writer.append("        datasets: [ \n");

		int cnt = 0;
		for (Entry<String, List<Number>> entry : seriesDataVal.entrySet())
		{
			Color color = seriesColor(entry.getKey(), cnt);
			String newColor = "'rgb(" + color.getRed() + ", " + color.getGreen() + ", " + color.getBlue() + ")'";
			String label = entry.getKey().replace("\\", "\\\\").replace("'", "\\'"); // Replace any backslash with 2 backslash (\ -> \\) and (' -> \')
			
			writer.append("            { \n");
			writer.append("                label: '" + label + "', \n");    // The label for the dataset which appears in the legend and tooltips
			// Compact numbers: '0' not '0.0', '12' not '12.0', no space after the comma (most values in a chart are 0)
			writer.append("                data: [");
			int i = 0;
			for (Number num : entry.getValue())
			{
				if (i++ > 0)
					writer.append(',');
				String str = (num == null) ? "null" : num.toString();
				if (str.endsWith(".0"))
					str = str.substring(0, str.length() - 2);
				writer.append(str);
			}
			writer.append("], \n");
			// The same look as the XChart image (createXChartImage): the first serie a bit thicker, with a light filled area under it
			if (ChartType.LINE.equals(chartType))
			{
				writer.append("                borderWidth: " + (cnt == 0 ? "1.6" : "1.2") + ", \n"); // The width of the line in pixels.
				writer.append("                pointRadius: dsrIsolatedPointRadius, \n"); // No points, except a value with no other value within 10 minutes (no line is drawn to it)
				writer.append("                pointHitRadius: 5, \n");                  // The pixel size of the non-displayed point that reacts to mouse events.
				writer.append("                fill: " + (cnt == 0 ? "'origin'" : "false") + ", \n"); // How to fill the area under the line.
				writer.append("                borderColor: " + newColor + ", \n");      // The color of the line.
				if (cnt == 0)
					newColor = "'rgba(" + color.getRed() + ", " + color.getGreen() + ", " + color.getBlue() + ", 0.16)'";
			}
			writer.append("                backgroundColor: " + newColor + ", \n");  // The fill color under the line.
			writer.append("            }, \n");
			cnt++;
		}
		writer.append("        ] \n");
		writer.append("    }, \n");

		writer.append("    options: { \n");
		writer.append("        responsive: false, \n");
		writer.append("        maintainAspectRatio: true, \n");
		if (ChartType.LINE.equals(chartType)) // null = no value in that sample (left out of the data, see dsrDropNullPoints): draw the line across it (a line with a gap at every other point is invisible), but not across more than 10 minutes without values
			writer.append("        spanGaps: 600000, \n");
		writer.append("        plugins: { \n");
		writer.append("            title: { \n");
		writer.append("                display: true, \n");
		writer.append("                position: 'top', \n");
		writer.append("                font: { size: 13, weight: 'bold' }, \n");
		writer.append("                color: '#3a4556', \n");
		writer.append("                text: '" + chartLabel + "', \n");
		writer.append("            }, \n");
		writer.append("            legend: { \n");
		writer.append("                position: 'bottom', \n");
		writer.append("                labels: { \n");
		writer.append("                    boxWidth: 10, \n");
		writer.append("                    boxHeight: 10, \n");
		writer.append("                    font: { size: 11 }, \n");
		writer.append("                    color: '#3a4556', \n");
		if (ChartType.LINE.equals(chartType)) // a solid box in the line color (not the light fill of the first serie)
			writer.append("                    generateLabels: function(chart) { return Chart.defaults.plugins.legend.labels.generateLabels(chart).map(function(l) { l.fillStyle = l.strokeStyle; l.lineWidth = 0; return l; }); }, \n");
		writer.append("                } \n");
		writer.append("            }, \n");
		writer.append("        }, \n"); // end: plugins
		writer.append("        scales: { \n");
		writer.append("            x: { \n");
		if (ChartType.STACKED_BAR.equals(chartType))
		{
			writer.append("                stacked: true, \n");
		}
		writer.append("                type: 'time', \n");
//		writer.append("                distribution: 'linear', \n");
		writer.append("                time: { \n");
//		writer.append("                    tooltipFormat: 'DD T', \n");
		writer.append("                    unit: 'hour', \n");
//		writer.append("                    parser: 'YYYY-MM-DDTHH:mm:ss.SSSSSSZ', \n");
		writer.append("                    stepSize: 1, \n");
		writer.append("                    tooltipFormat: 'YYYY-MM-DD (dddd) HH:mm:ss', \n");
		writer.append("                    displayFormats: { \n");
		writer.append("                        millisecond: 'HH:mm:ss', \n");
		writer.append("                        second: 'HH:mm:ss', \n");
		writer.append("                        minute: 'HH:mm:ss', \n");
		writer.append("                        hour:   'HH:mm', \n");
		writer.append("                    } \n");
		writer.append("                }, \n");
		writer.append("                grid: { display: false }, \n");
		writer.append("                ticks: { color: '#6b7686', font: { size: 11 } }, \n");
		writer.append("            }, \n"); // end: x
		writer.append("            y: { \n");
		if (ChartType.STACKED_BAR.equals(chartType))
		{
			writer.append("                stacked: true, \n");
		}
		if (_maxValue > 0)
		{
    		writer.append("                suggestedMax: " + _maxValue + ", \n");
    		writer.append("                suggestedMin: 0, \n");
		}
		writer.append("                beginAtZero: true, \n");
		writer.append("                grid: { \n");
		writer.append("                    color: '#e5e9f0', \n");
		writer.append("                }, \n");
		writer.append("                border: { display: false }, \n");
		writer.append("                ticks: { color: '#6b7686', font: { size: 11 } }, \n");
		writer.append("            }, \n"); // end: y
		writer.append("        }, \n"); // end: scales
		writer.append("    }, \n"); // end: options
		writer.append("} \n"); // end: var options_xxx
		if (ChartType.LINE.equals(chartType))
			writer.append("dsrDropNullPoints(options_" + tagName + "); \n");

		// Push the 'tagName' to a list, which later will be pulled to create the ChartJS Object
		writer.append("chartJsListToLoad.push('" + tagName + "') \n");
		writer.append("chartJsConfMap.set('" + tagName + "', options_" + tagName + "); \n");
		
//		writer.append("var ctx_" + tagName + " = document.getElementById('canvas_" + tagName + "').getContext('2d'); \n");
//		writer.append("var chartjs_" + tagName + " = new Chart(ctx_" + tagName + ", options_" + tagName + "); \n");
//		writer.append("\n");
//
//		writer.append("// disable the image \n");
//		writer.append("document.getElementById('img_"       + tagName + "').style.display = 'none'; \n");   // hide
//		writer.append("document.getElementById('div_chart_" + tagName + "').style.display = 'block'; \n");  // show

		writer.append("</script>\n");
	}

	/**
	 * STACKED BAR CHART
	 * 
	 * @param writer
	 * @throws IOException
	 */
	@SuppressWarnings("rawtypes")
	public void writeAsChartJsStackedBarChart(Writer writer)
	throws IOException
	{
		// Extract "data" from the "data set"
		LinkedHashMap<String, List<Number>> seriesDataVal = new LinkedHashMap<>();
		List<String> dataTs = new ArrayList<>();
		
		Dataset dataset = getDataset();
		if (dataset instanceof DefaultCategoryDataset)
		{
			DefaultCategoryDataset catDataset = (DefaultCategoryDataset) dataset;

			// Columns - contains the Timestamps
			for (int c=0; c<catDataset.getColumnCount(); c++)
			{
				Comparable colKey = catDataset.getColumnKey(c);
				dataTs.add("'" + colKey + "'");

				//System.out.println("CCCCCCCCCCCCCCC[" + c + "]: colKey=|" + colKey + "|.");
			}

			// Rows - contains the "series" (or the different parts of each bar... the: waitType1, waitType2, waitType3...
			for (int r=0; r<catDataset.getRowCount(); r++)
			{
				Comparable rowKey = catDataset.getRowKey(r);
				//System.out.println("RRRRRRRRRRRRRRR[" + r + "]: colKey=|" + rowKey + "|.");

				List<Number> dataVal = new ArrayList<>();
				seriesDataVal.put(rowKey.toString(), dataVal);

				for (int c=0; c<catDataset.getColumnCount(); c++)
				{
					Comparable colKey = catDataset.getColumnKey(c);

					Number val = catDataset.getValue(rowKey, colKey);
					dataVal.add(val);
				}
			}
		}

		// Write the HTML and JavaScript code
		writeAsChartJsHtmlAndJsCode(writer, ChartType.STACKED_BAR, "[" + StringUtil.toCommaStr(dataTs) + "]", "", seriesDataVal);
	}

	/**
	 * LINE CHART
	 * 
	 * @param writer
	 * @throws IOException
	 */
	public void writeAsChartJsLineChart(Writer writer)
	throws IOException
	{
		// Problem in here might be that the series are not equal in "size/timeSamples" and "dataPoints"
		// The ChartJs object will be created as:
		// ------------------------------------------------------
		// type: 'line', 
		// data: 
		// { 
		//     labels: ['21:01', '21:02', '21:03', '21:04', '21:05', '21:06', '21:07', '21:08', '21:09', ...], 
		//     datasets: [ 
		//         { 
		//             label: 'serie-1', 
		//             data: [1, 2, 3, 4, 5, 6, 7, 8, 9, ...], // where value 1=represents->21:01 
		//             ...
		//         }, { 
		//             label: 'serie-2', 
		//             data: [null, null, null, 4, 5, 6, 7, 8, 9, ...],  // missing dataPoints for: 21:01, 21:02, 21:03
		//             ...
		//         }, { 
		//             label: 'serie-3', 
		//             data: [null, 2, 3, 4, 5, 6, null, null, null, ...],   // missing dataPoints for: 21:01 and 21:07, 21:08, 21:09
		//             ...
		//     ] 
		// }, 
		// ------------------------------------------------------
		// in above example:
		//    - "serie-2" is missing 3 "time-stamps" at the beginning 
		//    - "serie-3" is missing 1 "time-stamps" at the beginning and 3 at the end
		// We need to "adjust" the input to put the "data point" in the correct "time slot"
		// meaning we need to:
		//    - check first/last time entry in each series
		//    - Check that all series is of same size
		// If we have an issue we need to:
		//    - "shuffle" around data a bit
		//
		// Here is what I do, at the end (it's not perfect, but good enough):
		//    - use the "biggest" time-series (as a outer loop)
		//    - then "insert" data-points at "start" for each series until it has the same size as the "biggest" time-series 
		// After the "fix":
		//    - Do post/sanity checking, and if we find issues, just write WARNING messages about it (so we can fix it if cases like that arises)
		// ------------------------------------------------------
		
		Dataset dataset = getDataset();
		if (dataset instanceof TimeSeriesCollection)
		{
			TimeSeriesCollection tsDataset = (TimeSeriesCollection) dataset;

			if (tsDataset.getSeriesCount() <= 0)
			{
				_logger.warn(">>>>>>>>>> writeAsChartJsLineChart(): dataset does NOT have any series. cmName='" + _cmName + "', graphName='" + _graphName + "', graphTitle='" + _graphTitle + "'.");
				return;
			}
			
			// Extract "data" from the "data set" into the below Map's
			LinkedHashMap<String, List<Long>>   seriesDataTs  = new LinkedHashMap<>();
			LinkedHashMap<String, List<Number>> seriesDataVal = new LinkedHashMap<>();
			List<Long> dataTsMaxSerie = null;

			// Loop all series and fill: above Map's
			for (int s=0; s<tsDataset.getSeriesCount(); s++)
			{
				TimeSeries timeSeries = tsDataset.getSeries(s);

				List<Long>   dataTs  = new ArrayList<>();
				List<Number> dataVal = new ArrayList<>();

				seriesDataTs .put(timeSeries.getKey().toString(), dataTs);
				seriesDataVal.put(timeSeries.getKey().toString(), dataVal);

				for (int i=0; i<timeSeries.getItemCount(); i++)
				{
					TimeSeriesDataItem dataItem   = timeSeries.getDataItem(i);
					RegularTimePeriod  dataPeriod = dataItem.getPeriod();
					Number             dataValue  = dataItem.getValue();
					
					dataTs .add( dataPeriod.getFirstMillisecond() );
					dataVal.add( dataValue );
				}

				// Remember the **largest** TimeStamp series, first stage (protecting from null's)
				if (dataTsMaxSerie == null)
					dataTsMaxSerie = dataTs;

				// Remember the **largest** TimeStamp series
				if (dataTs.size() > dataTsMaxSerie.size())
					dataTsMaxSerie = dataTs;
			}

			// If we have "size issues" -- which I'm describing at the "top" of this method
			// - Adjust "data points" position (for now: only padding at start)
			for (Entry<String, List<Number>> entry : seriesDataVal.entrySet())
			{
				String       sName = entry.getKey();
				List<Long>   sTs   = seriesDataTs.get(sName);
				List<Number> sData = entry.getValue();

				// if: current serie has less entries, then "pad" the start with "null" values
				if (sData.size() < dataTsMaxSerie.size())
				{
//					if (_logger.isDebugEnabled())
//						_logger.debug(">>>>>>>>>> writeAsChartJsLineChart(): PADDING >>Start<< with " + (dataTsMaxSerie.size() - sData.size()) + " 'null' entries. cmName='" + _cmName + "', graphName='" + _graphName + "', serieName='" + sName + "', graphTitle='" + _graphTitle + "'.");

					Number defaultDataValue = 0;
					fillMissingEntriesForSerie(sName, dataTsMaxSerie, sTs, sData, defaultDataValue);
//					while(sData.size() < dataTsMaxSerie.size())
//						sData.add(0, null);
				}
			}
			
			// Sanity check (only print warning messages and continue)
			//   - all series should have the same size
			//   - all series "last" TS should be the same
			for (String sName : seriesDataVal.keySet())
			{
				int  xValCnt = dataTsMaxSerie.size();
				long xLastTs = dataTsMaxSerie.get(dataTsMaxSerie.size()-1); // get LAST entry

				int  sValCnt = seriesDataVal.get(sName).size();
				long sLastTs = seriesDataTs .get(sName).get(seriesDataTs.get(sName).size()-1); // get LAST entry

				if (xValCnt != sValCnt)
					_logger.warn(">>>>>>>>>> writeAsChartJsLineChart(): SANITY-CHECK[SIZE] - xValCnt=" + xValCnt + ", sValCnt=" + sValCnt + ". cmName='" + _cmName + "', graphName='" + _graphName + "', serieName='" + sName + "', graphTitle='" + _graphTitle + "'.");

				if (xLastTs != sLastTs)
					_logger.warn(">>>>>>>>>> writeAsChartJsLineChart(): SANITY-CHECK[LAST-TS] - xLastTs=" + xLastTs + ":[" + TimeUtils.toStringIso8601(xLastTs) + "], sLastTs=" + sLastTs + ":[" + TimeUtils.toStringIso8601(sLastTs) + "]. Data points might be placed in the wrong 'slot' at the timeline. cmName='" + _cmName + "', graphName='" + _graphName + "', serieName='" + sName + "', graphTitle='" + _graphTitle + "'.");
			}
			
			// Downsample: more points than pixels only makes the report bigger. Per bucket keep the MIN and the MAX of each serie (in time order), so peaks are still there
			// NOTE: Only the Chart.js data, the image is made from the full data set
			int maxPoints = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_CHARTJS_MAX_POINTS, DEFAULT_CHARTJS_MAX_POINTS);
			int pointCnt  = dataTsMaxSerie.size();
			boolean sameSize = true;
			for (List<Number> sData : seriesDataVal.values())
				sameSize = sameSize && sData.size() == pointCnt;

			if (maxPoints > 1 && pointCnt > maxPoints && sameSize)
			{
				int bucketCnt = maxPoints / 2;
				List<Long> newTs = new ArrayList<>();
				LinkedHashMap<String, List<Number>> newVal = new LinkedHashMap<>();
				for (String sName : seriesDataVal.keySet())
					newVal.put(sName, new ArrayList<>());

				for (int b = 0; b < bucketCnt; b++)
				{
					int from = (int) ((long) b       * pointCnt / bucketCnt);
					int to   = (int) ((long) (b + 1) * pointCnt / bucketCnt); // exclusive
					if (to <= from)
						continue;

					boolean onePoint = (to - from) == 1;
					newTs.add(dataTsMaxSerie.get(from));
					if ( ! onePoint )
						newTs.add(dataTsMaxSerie.get(to - 1));

					for (Entry<String, List<Number>> entry : seriesDataVal.entrySet())
					{
						List<Number> sData = entry.getValue();
						List<Number> nData = newVal.get(entry.getKey());

						int minPos = -1, maxPos = -1;
						for (int p = from; p < to; p++)
						{
							Number val = sData.get(p);
							if (val == null)
								continue;
							if (minPos == -1 || val.doubleValue() < sData.get(minPos).doubleValue()) minPos = p;
							if (maxPos == -1 || val.doubleValue() > sData.get(maxPos).doubleValue()) maxPos = p;
						}

						if (onePoint)
						{
							nData.add(sData.get(from));
						}
						else if (minPos == -1) // only nulls in this bucket
						{
							nData.add(null);
							nData.add(null);
						}
						else
						{
							nData.add(sData.get(Math.min(minPos, maxPos)));
							nData.add(sData.get(Math.max(minPos, maxPos)));
						}
					}
				}
				dataTsMaxSerie = newTs;
				seriesDataVal  = newVal;
			}

			// Time labels: first epoch ms + the deltas, decoded by dsrTsDecode(), see writeAsChartJs().
			// Charts with the same time labels (often all charts from the same CM) share ONE array, declared at the first chart
			StringBuilder tsJs = new StringBuilder("dsrTsDecode(").append(dataTsMaxSerie.get(0)).append(", [");
			for (int i = 1; i < dataTsMaxSerie.size(); i++)
				tsJs.append(i > 1 ? "," : "").append(dataTsMaxSerie.get(i) - dataTsMaxSerie.get(i - 1));
			tsJs.append("])");

			String statusKey = "chartJs_timeLabels:" + tsJs;
			String varName   = (String) getReportEntry().getReportingInstance().getStatusEntry(statusKey);
			String preJs     = "";
			if (varName == null)
			{
				varName = "dsrTs_" + _chartId;
				getReportEntry().getReportingInstance().setStatusEntry(statusKey, varName);
				preJs = "const " + varName + " = " + tsJs + "; \n";
			}

			// Write the HTML and JavaScript code (slice: each chart gets its own copy of the shared array)
			writeAsChartJsHtmlAndJsCode(writer, ChartType.LINE, varName + ".slice()", preJs, seriesDataVal);
		}
		else
		{
			String datasetClassName = (dataset == null) ? "" : dataset.getClass().getName();
			_logger.warn(">>>>>>>>>> writeAsChartJsLineChart(): dataset is NOT instanceof 'TimeSeriesCollection', it is '" + datasetClassName + "' . cmName='" + _cmName + "', graphName='" + _graphName + "', graphTitle='" + _graphTitle + "'.");
		}
	}

	/**
	 * Fill a series with data "null" values where the  
	 * @param serieName        Just for debugging
	 * @param templateTsList   The "template" TimeStamp List which we want to use as the "solution" (or how the adjusted lists *should* look like)
	 * @param tsList
	 * @param dataList
	 * @param defaultDataValue What data value to insert on the "missing" TimeStamp position
	 */
	private static void fillMissingEntriesForSerie(String serieName, List<Long> templateTsList, List<Long> tsList, List<Number> dataList, Number defaultDataValue)
	{
		if (templateTsList == null) throw new RuntimeException("fillMissingEntriesForSerie: templateTsList can't be null");
		if (tsList         == null) throw new RuntimeException("fillMissingEntriesForSerie: tsList can't be null");
		if (dataList       == null) throw new RuntimeException("fillMissingEntriesForSerie: dataList can't be null");

		for (int p=0; p<templateTsList.size(); p++)
		{
			Long   templateTs = templateTsList.get(p);
			Long   sTs        = tsList.size() <= p ? Long.MAX_VALUE : tsList.get(p); // if "tsList" is smaller, then assume a HIGHT TimeStamp
//			Number sData      = dataList      .get(p);

			if (templateTs < sTs)
			{
				if (_logger.isDebugEnabled())
					_logger.debug("fillMissingEntriesForSerie: serieName='" + serieName + "', inserting defaultDataValue='" + defaultDataValue + "' at pos=" + p + ". templateTs=" + templateTs + " (" + TimeUtils.toString(templateTs) + "), sTs=" + sTs + " (" + TimeUtils.toString(sTs) + ")");

				tsList  .add(p, templateTs);
				dataList.add(p, defaultDataValue);
			}
		}
		
		if (_logger.isDebugEnabled())
			_logger.debug("fillMissingEntriesForSerie: serieName='" + serieName + "', templateTsList.size=" + templateTsList.size() + ", tsList.size=" + tsList.size() + ", dataList.size=" + dataList.size());
	}


//	public static void main(String[] args)
//	{
//		String       testSerie;
//		List<Long>   templateTsList;
//		List<Long>   tsList;
//		List<Number> dataList;
//
//		// Test-1 -----------------------------------------------
//		testSerie      = "test-1";
//		templateTsList = new ArrayList<>(Arrays.asList(new Long[]{1L, 2L, 3L}));
//		tsList         = new ArrayList<>(Arrays.asList(new Long[]{    2L, 3L}));
//		dataList       = new ArrayList<>(Arrays.asList(new Long[]{    2L, 3L}));
//		
//		fillMissingEntriesForSerie(testSerie, templateTsList, tsList, dataList, null);
//		System.out.println(testSerie + ": templateTsList=" + templateTsList + ", tsList=" + tsList + ", dataList=" + dataList);
//
//		// Test-2 -----------------------------------------------
//		testSerie      = "test-2";
//		templateTsList = new ArrayList<>(Arrays.asList(new Long[]{1L, 2L, 3L}));
//		tsList         = new ArrayList<>(Arrays.asList(new Long[]{    2L}));
//		dataList       = new ArrayList<>(Arrays.asList(new Long[]{    2L}));
//		
//		fillMissingEntriesForSerie(testSerie, templateTsList, tsList, dataList, null);
//		System.out.println(testSerie + ": templateTsList=" + templateTsList + ", tsList=" + tsList + ", dataList=" + dataList);
//
//		// Test-2 -----------------------------------------------
//		testSerie      = "test-3";
//		templateTsList = new ArrayList<>(Arrays.asList(new Long[]{1L, 2L, 3L}));
//		tsList         = new ArrayList<>(Arrays.asList(new Long[]{}));
//		dataList       = new ArrayList<>(Arrays.asList(new Long[]{}));
//		
//		fillMissingEntriesForSerie(testSerie, templateTsList, tsList, dataList, null);
//		System.out.println(testSerie + ": templateTsList=" + templateTsList + ", tsList=" + tsList + ", dataList=" + dataList);
//
//	}

	/**
	 * The chart image drawn with XChart, from the same dataset as the JFreeChart image and the Chart.js chart.
	 * Line charts (TimeSeriesCollection) and stacked bar charts (CategoryDataset). null: not drawn (caller uses JFreeChart)
	 */
	/**
	 * Height of the Chart.js canvas: a lot of legend labels makes the chart area shrink, so it gets a bit taller.
	 * The full report's image uses the same height: Chart.js replaces the image, and the page must not jump.
	 */
	private static int chartJsCanvasHeight(int width, int height, java.util.Collection<String> seriesLabels)
	{
		int legendLabelPixWidthSum = 0;
		for (String str : seriesLabels)
			legendLabelPixWidthSum += str.length() * 5; // lets assume that every char is approximately 5 pixel wide (for simplicity)
		double guessedLegendRows = Math.ceil(legendLabelPixWidthSum / width);
		if (guessedLegendRows > 1)
			height += guessedLegendRows * 17; // Assume every Legend row takes approximately 17px
		return height;
	}

	/** The serie names of the dataset (the legend), the same as the Chart.js chart gets */
	private List<String> getSerieNames()
	{
		List<String> names = new ArrayList<>();
		Dataset dataset = getDataset();
		if (dataset instanceof TimeSeriesCollection)
			for (int s = 0; s < ((TimeSeriesCollection) dataset).getSeriesCount(); s++)
				names.add(((TimeSeriesCollection) dataset).getSeries(s).getKey().toString());
		if (dataset instanceof CategoryDataset)
			for (int r = 0; r < ((CategoryDataset) dataset).getRowCount(); r++)
				names.add(((CategoryDataset) dataset).getRowKey(r).toString());
		return names;
	}

	/** Width of one legend item: the 10px color box, a gap, the name, and the space to the next item */
	private static int legendItemWidth(java.awt.FontMetrics fm, String name)
	{
		return 10 + 5 + fm.stringWidth(name) + 14;
	}

	/**
	 * @param height     the height without legend rows
	 * @param growHeight true: the image gets taller for each legend row more than one (the mail). false: exactly this height
	 */
	private BufferedImage createXChartImage(int width, int height, boolean growHeight)
	{
		Dataset dataset = getDataset();
		try
		{
			Font titleFont = new Font("SansSerif", Font.BOLD,  12);
			Font smallFont = new Font("SansSerif", Font.PLAIN, 11);
			Color text  = new Color(0x3a4556);
			Color muted = new Color(0x6b7686);
			Color grid  = new Color(0xe5e9f0);

			// The title must fit (XChart centers it and cuts both ends): drop the "(origin)" part, then cut with "..."
			java.awt.FontMetrics titleFm = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics().getFontMetrics(titleFont);
			String title = StringUtil.nullToValue(_graphTitle, "");
			if (titleFm.stringWidth(title) > width - 20 && title.indexOf(" (") > 0)
				title = title.substring(0, title.indexOf(" ("));
			while (titleFm.stringWidth(title + "...") > width - 20 && title.length() > 10)
				title = title.substring(0, title.length() - 1);
			if ( ! title.equals(StringUtil.nullToValue(_graphTitle, "")) && ! _graphTitle.startsWith(title + " (") )
				title = title + "...";

			// The legend is drawn here (not by XChart): small 10x10 color boxes like Chart.js, for both line and bar charts.
			// XChart draws a thin line sample for a line serie (hard to see the color) and a big box for a bar serie.
			// Lay it out in rows: legendRows = the start index of each row
			java.awt.FontMetrics legendFm = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics().getFontMetrics(smallFont);
			List<String>  legendNames = getSerieNames();
			List<Integer> legendRows  = new ArrayList<>();
			int legendRowWidth = 0;
			for (int i = 0; i < legendNames.size(); i++)
			{
				int itemWidth = legendItemWidth(legendFm, legendNames.get(i));
				if (i == 0 || legendRowWidth + itemWidth > width - 20) { legendRows.add(i); legendRowWidth = 0; }
				legendRowWidth += itemWidth;
			}
			int legendRowHeight = legendFm.getHeight() + 4;
			int legendHeight    = legendRows.size() * legendRowHeight + 8;

			// Mail: one more legend row = a taller image, so the plot keeps its height
			if (growHeight && legendRows.size() > 1)
				height += (legendRows.size() - 1) * legendRowHeight;
			int chartHeight = height - legendHeight; // XChart draws the title, axes and plot in this, the legend goes below

			org.knowm.xchart.internal.chartpart.Chart<?, ?> chart;
			if (dataset instanceof TimeSeriesCollection)
			{
				TimeSeriesCollection tsc = (TimeSeriesCollection) dataset;
				if (tsc.getSeriesCount() == 0)
					return null;

				XYChart xy = new XYChartBuilder().width(width).height(chartHeight).title(title).build();
				long   minTs = Long.MAX_VALUE, maxTs = Long.MIN_VALUE;
				double minVal = 0;
				for (int s = 0; s < tsc.getSeriesCount(); s++)
				{
					TimeSeries ts = tsc.getSeries(s);
					List<Date>   xs = new ArrayList<>();
					List<Double> ys = new ArrayList<>();
					for (int i = 0; i < ts.getItemCount(); i++)
					{
						Number val = ts.getValue(i);
						if (val == null)
							continue;
						long ms = ts.getTimePeriod(i).getFirstMillisecond();
						ms += TimeZone.getDefault().getOffset(ms); // local wall-clock time, the axis is shown as UTC (see below)
						xs.add(new Date(ms));
						ys.add(val.doubleValue());
						minTs  = Math.min(minTs, ms);
						maxTs  = Math.max(maxTs, ms);
						minVal = Math.min(minVal, val.doubleValue());
					}
					if (xs.isEmpty())
						continue;
					XYSeries serie = xy.addSeries(ts.getKey().toString(), xs, ys);
					serie.setMarker(SeriesMarkers.NONE);
					serie.setLineWidth(s == 0 ? 1.6f : 1.2f);
					serie.setLineColor(seriesColor(ts.getKey(), s));
					if (s == 0) // the first serie as a light filled area
					{
						serie.setXYSeriesRenderStyle(XYSeries.XYSeriesRenderStyle.Area);
						Color c = seriesColor(ts.getKey(), 0);
						serie.setFillColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 40));
					}
				}
				if (minTs == Long.MAX_VALUE)
					return null;

				XYStyler st = xy.getStyler();
				st.setDatePattern("HH:mm");
				st.setTimezone(TimeZone.getTimeZone("UTC")); // the points are local wall-clock time (see above): ticks on local whole hours
				st.setXAxisMin((double) minTs);
				st.setXAxisMax((double) maxTs);
				st.setPlotContentSize(1.0); // the default 0.92 leaves ~4% (about 1 hour) empty on each side, with a "23:00" tick to the left of the data
				// Y range a bit outside the ticks: with PlotContentSize 1.0 XChart shows no label for a tick ON the edge (the "0" and the "100")
				double dataMax = getDatasetMaxValue() == null ? 0 : getDatasetMaxValue();
				if (isAllDataValuesNearZero()) { st.setYAxisMin(-1.05); st.setYAxisMax(1.05); }
				else if (_maxValue > 0)        { st.setYAxisMin(-_maxValue * 0.015); st.setYAxisMax(_maxValue * 1.015); }
				else if (minVal >= 0)          { st.setYAxisMin(-dataMax  * 0.015); st.setYAxisMax(dataMax  * 1.04); }
				st.setPlotGridVerticalLinesVisible(false);
				chart = xy;
			}
			else if (dataset instanceof CategoryDataset)
			{
				CategoryDataset cd = (CategoryDataset) dataset;
				if (cd.getRowCount() == 0 || cd.getColumnCount() == 0)
					return null;

				CategoryChart cc = new CategoryChartBuilder().width(width).height(chartHeight).title(title).build();
				SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm");
				List<String> categories = new ArrayList<>();
				for (int c = 0; c < cd.getColumnCount(); c++)
				{
					Object key = cd.getColumnKey(c);
					categories.add(key instanceof Date ? hhmm.format((Date) key) : String.valueOf(key));
				}
				for (int r = 0; r < cd.getRowCount(); r++)
				{
					List<Double> vals = new ArrayList<>();
					for (int c = 0; c < cd.getColumnCount(); c++)
					{
						Number val = cd.getValue(r, c);
						vals.add(val == null ? 0.0 : val.doubleValue());
					}
					CategorySeries serie = cc.addSeries(cd.getRowKey(r).toString(), categories, vals);
					serie.setFillColor(seriesColor(cd.getRowKey(r), r));
				}
				CategoryStyler st = cc.getStyler();
				st.setStacked(true);
				st.setOverlapped(false);
				st.setAvailableSpaceFill(0.9);
				st.setXAxisMaxLabelCount(13); // about every 2 hours on a full day
				st.setPlotGridVerticalLinesVisible(false);
				chart = cc;
			}
			else
			{
				return null;
			}

			// The same look for both chart types
			AxesChartStyler st = (AxesChartStyler) chart.getStyler(); // XYStyler and CategoryStyler both are
			st.setChartBackgroundColor(Color.WHITE);
			st.setPlotBackgroundColor(Color.WHITE);
			st.setPlotBorderVisible(false);
			st.setPlotGridLinesColor(grid);
			st.setChartTitleFont(titleFont);
			st.setChartTitleBoxVisible(false);
			st.setChartFontColor(text);
			st.setLegendVisible(false); // drawn below (small color boxes, like Chart.js)
			// Y axis: "600,000" like Chart.js (XChart's own pattern turns big numbers into "5E5")
			java.text.DecimalFormat yFmt = new java.text.DecimalFormat("#,##0.##", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US));
			st.setyAxisTickLabelsFormattingFunction(v -> yFmt.format(v));
			st.setAxisTickLabelsFont(smallFont);
			st.setAxisTickLabelsColor(muted);
			st.setAxisTicksLineVisible(false);
			st.setAxisTicksMarksVisible(false); // no small "-" between the axis labels and the plot (Chart.js has none)
			st.setPlotTicksMarksVisible(false);
			st.setSeriesColors(DSR_COLORS);
			st.setAntiAlias(true);

			BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
			Graphics2D g = img.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setColor(Color.WHITE);
			g.fillRect(0, 0, width, height);
			chart.paint(g, width, chartHeight);

			// The legend: centered rows of [color box] name
			g.setFont(smallFont);
			for (int r = 0; r < legendRows.size(); r++)
			{
				int from = legendRows.get(r);
				int to   = r + 1 < legendRows.size() ? legendRows.get(r + 1) : legendNames.size();
				int rowWidth = 0;
				for (int i = from; i < to; i++)
					rowWidth += legendItemWidth(legendFm, legendNames.get(i));
				int x = Math.max(4, (width - rowWidth) / 2);
				int y = chartHeight + 2 + r * legendRowHeight;
				for (int i = from; i < to; i++)
				{
					g.setColor(seriesColor(legendNames.get(i), i));
					g.fillRect(x, y + (legendRowHeight - 10) / 2, 10, 10);
					g.setColor(text);
					g.drawString(legendNames.get(i), x + 15, y + (legendRowHeight - legendFm.getHeight()) / 2 + legendFm.getAscent());
					x += legendItemWidth(legendFm, legendNames.get(i));
				}
			}
			g.dispose();
			return img;
		}
		catch (RuntimeException ex)
		{
			_logger.warn("createXChartImage(): Problems drawing the chart with XChart, using JFreeChart instead. cmName='" + _cmName + "', graphName='" + _graphName + "'. Caught: " + ex, ex);
			return null;
		}
	}

	public void writeAsHtmlInlineImage(Writer writer)
	throws IOException
	{
		if (_chart == null)
		{
			writer.append("<b>Chart object is NULL... in ReportChartObject.toHtmlInlineImage()</b> <br> \n");
			return;
		}

		// If we use AutoClose here, the underlying Writer is also closed...
		// try (Base64OutputStream base64out = new Base64OutputStream(new WriterOutputStream(writer, StandardCharsets.UTF_8), true);)
		try 
		{
			WriterOutputStream wos = new WriterOutputStream(writer, StandardCharsets.UTF_8);
			Base64OutputStream base64out = new Base64OutputStream(wos, true);

			// writeChartAsPNG produces the same size with compression="default" (just using with, height), compression=0 and compression=9
			// So no difference here... 
			int     width       = getImageSizeWidth();
			int     height      = getImageSizeHeight();
			boolean encodeAlpha = false;
			int     compression = 0;
//			String  tagName     = _cmName + "_" + _graphName;
			String  tagName     = _chartId;
			// Mail: shrink to the mail's width. NOT in the full report: there Chart.js replaces the image with a canvas of the same fixed size, a shrunk image would make the page jump
			boolean isMail       = getReportEntry() != null && (getReportEntry().isShortMessageType() || getReportEntry().isMinimalMessageType());
			String  imgStyle     = isMail ? " style='max-width:100%; height:auto;'" : "";

			// XChart (default): the newer look, drawn at the size it is shown. JFreeChart (below) when the property says so, or for a dataset XChart doesn't draw
			if ("xchart".equalsIgnoreCase(Configuration.getCombinedConfiguration().getProperty(PROPKEY_IMAGE_RENDERER, DEFAULT_IMAGE_RENDERER)))
			{
				BufferedImage img = isMail ? createXChartImage(width, height, true)
				                           : createXChartImage(width, chartJsCanvasHeight(width, height, getSerieNames()), false);
				if (img != null)
				{
					float quality = (float) Configuration.getCombinedConfiguration().getDoubleProperty(PROPKEY_IMAGE_JPEG_QUALITY, DEFAULT_IMAGE_JPEG_QUALITY);
					ByteArrayOutputStream jpg = new ByteArrayOutputStream();
					ImageWriter iw = ImageIO.getImageWritersByFormatName("jpeg").next();
					ImageWriteParam param = iw.getDefaultWriteParam();
					param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
					param.setCompressionQuality(quality);
					try (ImageOutputStream ios = ImageIO.createImageOutputStream(jpg))
					{
						iw.setOutput(ios);
						iw.write(null, new IIOImage(img, null, null), param);
					}
					iw.dispose();

					writer.append("<img id='img_" + tagName + "' width='" + img.getWidth() + "' height='" + img.getHeight() + "'" + imgStyle + " src='data:image/jpeg;base64,");
					writer.append(Base64.getEncoder().encodeToString(jpg.toByteArray()));
					writer.append("'>");
					return;
				}
			}

			// Choose only one of the below... it will use the FIRST that is true
//			String imgType = "png";
			String imgType = DEFAULT_inlineImageType;
//			String imgType = "webp"; // This did't really work at least using TwelveMonkeys_ImageIO version: 3.13.1

			// If we want to change from a configuration...
			imgType = Configuration.getCombinedConfiguration().getProperty(PROPKEY_inlineImageType, imgType);
			
			if ("png".equalsIgnoreCase(imgType))
			{
				// Write the HTML Meta data
				writer.append("<img id='img_" + tagName + "' width='" + width + "' height='" + height + "'" + imgStyle + " src='data:image/png;base64,");

				// Write the Base64 representation of the image
				writeChartAsPNG(base64out, _chart, width, height, encodeAlpha, compression);

				// Write the HTML end tag
				writer.append("'>");
			}
			else if ("jpeg".equalsIgnoreCase(imgType))
			{
				// Write the HTML Meta data
				writer.append("<img id='img_" + tagName + "' width='" + width + "' height='" + height + "'" + imgStyle + " src='data:image/jpeg;base64,");
				
//				float   jpgQuality  = 0.0f; // A compression quality setting of 0.0 is most genericallyinterpreted as "high compression is important," while a setting of1.0 is most generically interpreted as "high image quality isimportant." 
				float   jpgQuality  = 0.5f; // A compression quality setting of 0.0 is most genericallyinterpreted as "high compression is important," while a setting of1.0 is most generically interpreted as "high image quality isimportant." 
				ChartRenderingInfo renderInfo = null;
//				ChartRenderingInfo renderInfo = new ChartRenderingInfo();
//				renderInfo.
				
				// Write the Base64 representation of the image
//				ChartUtils.writeChartAsJPEG(base64out, _chart, width, height);
				ChartUtils.writeChartAsJPEG(base64out, jpgQuality, _chart, width, height, renderInfo);

				// Write the HTML end tag
				writer.append("'>");
			}
			else if ("webp".equalsIgnoreCase(imgType))
			{
				// Render chart to BufferedImage
				BufferedImage bufferedImage = _chart.createBufferedImage(width, height);

//if (ImageIO_scanForPlugins)
//{
//	IIORegistry registry = IIORegistry.getDefaultInstance();
////	registry.registerServiceProvider(new com.twelvemonkeys.imageio.plugins.webp.WebPImageWriterSpi());
//	registry.registerServiceProvider("com.twelvemonkeys.imageio.plugins.webp.WebPImageWriterSpi");
//	
//	ImageIO.scanForPlugins();
//	ImageIO_scanForPlugins = false;
//
//	String[] writers = ImageIO.getWriterFormatNames();
//	System.out.println("writeAsHtmlInlineImage(): Available ImageIO formats: " + java.util.Arrays.toString(writers));
//}
				// Encode as WebP into a byte array
				// NOTE: This needs to have a "driver" for "webp" in the classpath
				ByteArrayOutputStream baos = new ByteArrayOutputStream();
				ImageIO.write(bufferedImage, "webp", baos);
				
				// Write inline HTML img tag with base64 WebP
				writer.append("<img id='img_" + tagName + "' width='" + width + "' height='" + height + "' src='data:image/webp;base64,");
				writer.append(Base64.getEncoder().encodeToString(baos.toByteArray()));
				writer.append("'>");
			}
			else
			{
				throw new RuntimeException("writeAsHtmlInlineImage(): Not any immageType specified...");
			}
			
			// We can't close them, because then the underlying Writer will be closed
			base64out.flush();
			wos.flush();
		}
		catch (IOException ex)
		{
			_logger.error("writeAsHtmlInlineImage(): Problems writing image. Caught: " + ex, ex);
			_exception = ex;
			_problem = ex.toString();
		}
	}
//private static boolean ImageIO_scanForPlugins = true;

//	//------------------------------------
//	// BEGIN: debugging size of written chars/bytes for ...
//	//------------------------------------
//	private long _writerStartPoint = -1;
//	private long setWriterStartPoint(Writer writer)
//	{
//		if (writer instanceof CountingWriter)
//		{
//			CountingWriter cw = (CountingWriter) writer;
//			_writerStartPoint = cw.getCharsWritten();
//			return _writerStartPoint;
//		}
//		_writerStartPoint = -1;
//		return _writerStartPoint;
//	}
//	private long getWritenChars(Writer writer)
//	{
//		if (_writerStartPoint == -1)
//			return -1;
//
//		if (writer instanceof CountingWriter)
//		{
//			CountingWriter cw = (CountingWriter) writer;
//			long nowAt = cw.getCharsWritten();
//			return nowAt - _writerStartPoint;
//		}
//
//		return -1;
//	}
//	//------------------------------------
//	// END: debugging size of written chars/bytes for ...
//	//------------------------------------

	/**
	 * Writes a chart to an output stream in PNG format.
	 *
	 * @param out  the output stream ({@code null} not permitted).
	 * @param chart  the chart ({@code null} not permitted).
	 * @param width  the image width.
	 * @param height  the image height.
	 * @param encodeAlpha  encode alpha?
     * @param compression  the compression level (0-9).
     *
     * @throws IOException if there are any I/O errors.
     */
	public static void writeChartAsPNG(OutputStream out, JFreeChart chart, int width, int height, boolean encodeAlpha, int compression)
	throws IOException 
	{
		ChartUtils.writeChartAsPNG(out, chart, width, height, encodeAlpha, compression);

//		BufferedImage chartImage = chart.createBufferedImage(width, height, BufferedImage.TYPE_INT_ARGB, null);
//        new PngEncoder()
//        	.withBufferedImage(chartImage)
//        	.toStream(out);

//		try( ImageOutputStream imageOut = ImageIO.createImageOutputStream(out) )
//		{
//			BufferedImage      image    = chart.createBufferedImage(width, height, BufferedImage.TYPE_INT_ARGB, null);
//			IIOMetadata        metadata = null;
//			ImageTypeSpecifier type     = ImageTypeSpecifier.createFromRenderedImage(image);
//			ImageWriter        writer   = ImageIO.getImageWriters(type, "png").next();
//
//			ImageWriteParam param = writer.getDefaultWriteParam();
//			if (param.canWriteCompressed()) 
//			{
//				param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
//				param.setCompressionQuality(0.0f);
//			}
//
//			writer.setOutput(imageOut);
//			writer.write(null, new IIOImage(image, null, metadata), param);
//			writer.dispose();
//		}
//		catch(Exception ex)
//		{
//ex.printStackTrace();
//System.out.println("USING NORMAL 'ChartUtils.writeChartAsPNG' instead!");
//			ChartUtils.writeChartAsPNG(out, chart, width, height, encodeAlpha, compression);
//		}
	}

	public static void writeChartAsPNG_notWorking_TYPE_BYTE_INDEXED(OutputStream writer, JFreeChart chart, int width, int height, boolean encodeAlpha, int compression)
	throws IOException 
	{
		try 
		{
			// Create indexed image (TYPE_BYTE_INDEXED = max 256 colors).
			// This minimizes raw-data with approx 60-70% compared to standard PNG.
			BufferedImage bufferedImage = chart.createBufferedImage(width, height, BufferedImage.TYPE_BYTE_INDEXED, null);

			// Create the streams
//			WriterOutputStream wos = new WriterOutputStream(writer, StandardCharsets.UTF_8);
			// Base64OutputStream adds line-breaks as standard, set lineLength=0 if you want a single long line
			Base64OutputStream base64out = new Base64OutputStream(writer, true, 0, null);

//			String idAttr = (htmlId != null && !htmlId.isEmpty()) ? "id='" + htmlId + "' " : "";
//			writer.append("<img ").append(idAttr)
//				.append("width='").append(String.valueOf(chartWidth))
//				.append("' height='").append(String.valueOf(charHeight))
//				.append("' src='data:image/png;base64,");

			// Use ImageIO directly instead of ChartUtils to write the indexed image
			ImageIO.write(bufferedImage, "png", base64out);

//			writer.append("'>");

			// NOTE: do NOT close the streams here, since it will close the 'writer'
			base64out.flush();
			writer.flush();
		} 
		catch (IOException ex) 
		{
			throw ex;
		}
	}
	
	//----------------------------------------------------------
	// Below are code for creating Graph/Chart images that can be included in the HTML Report
	//----------------------------------------------------------
}

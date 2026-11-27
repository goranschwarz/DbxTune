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
import java.awt.Desktop;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.sql.Timestamp;
import java.text.NumberFormat;
import java.util.Random;

import org.apache.commons.codec.binary.Base64OutputStream;
import org.jfree.chart.ChartPanel;
import org.jfree.chart.ChartUtils;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.annotations.XYTextAnnotation;
import org.jfree.chart.axis.DateAxis;
import org.jfree.chart.axis.DateTickUnit;
import org.jfree.chart.axis.DateTickUnitType;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.axis.ValueAxis;
import org.jfree.chart.event.AnnotationChangeListener;
import org.jfree.chart.plot.PlotRenderingInfo;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.xy.StandardXYBarPainter;
import org.jfree.chart.renderer.xy.StandardXYItemRenderer;
import org.jfree.chart.renderer.xy.XYBarRenderer;
import org.jfree.chart.ui.ApplicationFrame;
import org.jfree.chart.ui.RectangleInsets;
import org.jfree.data.Range;
import org.jfree.data.time.Minute;
import org.jfree.data.time.SimpleTimePeriod;
import org.jfree.data.time.TimePeriodValues;
import org.jfree.data.time.TimePeriodValuesCollection;
import org.jfree.data.time.TimeSeries;
import org.jfree.data.time.TimeSeriesCollection;
import org.jfree.ui.RefineryUtilities;

import com.dbxtune.pcs.report.content.SparklineHelper.SparklineResult;
import com.dbxtune.pcs.report.content.SparklineHelper.SparklineResultType;

public class SparklineJfreeChart
{
	/** Default sparkline line color: matches the primary blue in ReportChartAbstract.DSR_COLORS (#2563eb) */
	public static final Color DEFAULT_LINE_COLOR = ReportChartAbstract.DSR_COLORS[0];

	private JFreeChart _chart;
	private SparklineResult _data;
	private SparklineResultType _type; 
	private int _indicatorDecimalPoints; 
	
//	public static String create(SparklineResult data)
//	{
//		return create(data, SparklineResultType.MAX);
//	}
	/**
	 * Create a <b>small</b> chart... a Sparkline...
	 * 
	 * @param data                        Data...
	 * @param type                        Min/Max for the Indicator text
	 * @param indicatorDecimalPoints      Number of decimal points for the Indicator value (-1 = Do not show the Indicator Text) 
	 * @return
	 */
	public static String create(SparklineResult data, SparklineResultType type, int indicatorDecimalPoints)
	{
		SparklineJfreeChart chart = new SparklineJfreeChart(data, type, indicatorDecimalPoints);
		return chart.toHtmlInlineImage();
	}
	public static String create(SparklineResult data, SparklineResultType type, int indicatorDecimalPoints, int imgWidth, int imgHeight)
	{
		SparklineJfreeChart chart = new SparklineJfreeChart(data, type, indicatorDecimalPoints);
		return chart.toHtmlInlineImage(imgWidth, imgHeight);
	}

	/**
	 * Create a <b>small</b> chart... a Sparkline...
	 * 
	 * @param data                        Data...
	 * @param type                        Min/Max for the Indicator text
	 * @param indicatorDecimalPoints      Number of decimal points for the Indicator value (-1 = Do not show the Indicator Text) 
	 * @return
	 */
	private SparklineJfreeChart() {}

	/**
	 * Create a 24h bar/block chart spanning a fixed time range (typically midnight→midnight).<br>
	 * Each execution is rendered as a filled horizontal block: x-start = ts, x-end = ts + duration.
	 * <p>
	 * Unlike the regular sparkline, the x-axis is <b>fixed</b> so that bar positions reflect
	 * actual time-of-day regardless of how many executions are present.
	 *
	 * @param data          Sparkline data (beginTs = start of execution, values = duration in seconds)
	 * @param dayStart      Start of the fixed x-axis range (typically 00:00:00 of the day)
	 * @param dayEnd        End   of the fixed x-axis range (typically 00:00:00 of the next day)
	 * @param bucketMinutes Bucket size in minutes — used as minimum bar width so even instant jobs are visible
	 * @param numBuckets    Total number of buckets — used as the PNG image width (1 px per bucket)
	 * @return Inline HTML {@code <img>} tag with a base64-encoded PNG
	 */
	public static String create24hGanttChart(SparklineResult data, Timestamp dayStart, Timestamp dayEnd, int bucketMinutes, int numBuckets)
	{
		long minBarWidthMs = bucketMinutes * 60_000L;

		TimePeriodValues series = new TimePeriodValues("Executions");
		for (int i = 0; i < data.beginTs.size(); i++)
		{
			Timestamp begin = data.beginTs.get(i);
			Number    sec   = data.values.get(i);

			long beginMs    = begin.getTime();
			long durationMs = (sec == null ? 0 : sec.longValue() * 1000L);
			long endMs      = beginMs + Math.max(durationMs, minBarWidthMs);

			// Clamp to day boundary
			endMs = Math.min(endMs, dayEnd.getTime());

			series.add(new SimpleTimePeriod(beginMs, endMs), 1.0);
		}

		TimePeriodValuesCollection dataset = new TimePeriodValuesCollection(series);

		Color transparent = new Color(0, 0, 0, 0);
		Color barColor    = new Color(70, 130, 180); // SteelBlue

		DateAxis x = new DateAxis();
		x.setRange(new java.util.Date(dayStart.getTime()), new java.util.Date(dayEnd.getTime()));
		x.setTickLabelsVisible(false);
		x.setTickMarksVisible(false);
		x.setAxisLineVisible(false);
		x.setNegativeArrowVisible(false);
		x.setPositiveArrowVisible(false);
		x.setVisible(false);

		NumberAxis y = new NumberAxis();
		y.setRange(new Range(0, 1.2));
		y.setTickLabelsVisible(false);
		y.setTickMarksVisible(false);
		y.setAxisLineVisible(false);
		y.setNegativeArrowVisible(false);
		y.setPositiveArrowVisible(false);
		y.setVisible(false);

		XYBarRenderer renderer = new XYBarRenderer(0.1);
		renderer.setBarPainter(new StandardXYBarPainter()); // solid fill, no gradient
		renderer.setShadowVisible(false);
		renderer.setDrawBarOutline(false);
		renderer.setSeriesPaint(0, barColor);

		XYPlot plot = new XYPlot(dataset, x, y, renderer);
		plot.setInsets(new RectangleInsets(-1, -1, 1, 0));
		plot.setDomainGridlinesVisible(false);
		plot.setDomainCrosshairVisible(false);
		plot.setRangeGridlinesVisible(false);
		plot.setRangeCrosshairVisible(false);
		plot.setBackgroundPaint(transparent);

		JFreeChart chart = new JFreeChart(null, JFreeChart.DEFAULT_TITLE_FONT, plot, false);
		chart.setBorderVisible(false);
		chart.setBackgroundPaint(transparent);

		SparklineJfreeChart wrapper = new SparklineJfreeChart();
		wrapper._chart = chart;
		return wrapper.toHtmlInlineImage(numBuckets, 19);
	}


	public SparklineJfreeChart(SparklineResult data, SparklineResultType type, int indicatorDecimalPoints)
	{
		_indicatorDecimalPoints = indicatorDecimalPoints;
		_type = type;
		_data = data;
		init();
//		init_test();
	}

	public void init()
	{
		TimeSeriesCollection dataSet = new TimeSeriesCollection();
		TimeSeries data = new TimeSeries("Sparkline");

		boolean allValuesAreZero = true;
		
		// Add data here
		for (int i=0; i<_data.values.size(); i++)
		{
//			Integer   val = _data.values.get(i);
			Number    val = _data.values.get(i);
			Timestamp bts = _data.beginTs.get(i);
			
			if (val != null && val.doubleValue() != 0d)
				allValuesAreZero = false;
			
//			data.add(new Minute(bts), val);
			data.addOrUpdate(new Minute(bts), val);
		}

		dataSet.addSeries(data);

		Color transparent = new Color(0, 0, 0, 0);
		
		// The sparkline is created by setting a bunch of the visible 
		// properties on the domain, range axis and the XYPlot 
		// to false
		DateAxis x = new DateAxis();
		x.setTickUnit(new DateTickUnit(DateTickUnitType.MONTH, 1));
		x.setTickLabelsVisible(false);
		x.setTickMarksVisible(false);
		x.setAxisLineVisible(false);
		x.setNegativeArrowVisible(false);
		x.setPositiveArrowVisible(false);
		x.setVisible(false);
		x.setAxisLinePaint(DEFAULT_LINE_COLOR);

		NumberAxis y = new NumberAxis();
		y.setTickLabelsVisible(false);
		y.setTickMarksVisible(false);
		y.setAxisLineVisible(false);
		y.setNegativeArrowVisible(false);
		y.setPositiveArrowVisible(false);
		y.setVisible(false);
		if (allValuesAreZero)
			y.setRange(new Range(0,1)); // So '0' do not end up in the middle of the chart
		y.setAutoRange(true);
		y.setAutoRangeIncludesZero(false);
		
		
		XYPlot plot = new XYPlot();
//		plot.setInsets(new RectangleInsets(-1, -1, 0, 0));
		plot.setInsets(new RectangleInsets(-1, -1, 1, 0)); // Bottom[param:3]=1 -->> to address a MS Office rendering issue 
//		plot.setBackgroundPaint(Color.WHITE);  // This is the background color on the line/chart area (the outside is set on the "_chart" object at the end
		plot.setDataset(dataSet);
		plot.setDomainAxis(x);
		plot.setDomainGridlinesVisible(false);
		plot.setDomainCrosshairVisible(false);
		plot.setRangeGridlinesVisible(false);
		plot.setRangeCrosshairVisible(false);
		plot.setRangeAxis(y);
		StandardXYItemRenderer renderer = new StandardXYItemRenderer(StandardXYItemRenderer.LINES);
		renderer.setSeriesPaint(0, DEFAULT_LINE_COLOR);
		plot.setRenderer(renderer);

		if (_indicatorDecimalPoints > 0)
		{
			if (SparklineResultType.MIN.equals(_type))
			{
				// Print the MIN Data value in the "Top left corner"
				plot.addAnnotation(new MinXYAnnotation(_data.getIndicatorValue(), _indicatorDecimalPoints));
			}
			else
			{
				// Print the MAX Data value in the "Top left corner"
				plot.addAnnotation(new MaxXYAnnotation(_data.getIndicatorValue(), _indicatorDecimalPoints));
			}
		}

		_chart = new JFreeChart(
				null,
				JFreeChart.DEFAULT_TITLE_FONT,
				plot, false
				);
		_chart.setBorderVisible(false);

		// Set background to transparent
		_chart.setBackgroundPaint(transparent);
		_chart.getPlot().setBackgroundPaint(transparent);

		// Background color is normally Gray, when we set inserts[bottom=1], the non filled area gets "gray", so this fixes that
//		_chart.setBackgroundPaint(Color.WHITE); // White DID NOT work... But Yellow / Blue etc works, I dint know what the issue is? 
//		_chart.setBackgroundPaint(CHART_BG_COLOR);
	}
//	public final static Color CHART_BG_COLOR = Color.CYAN; // CYAN becomes "some other" color...
//	public final static Color CHART_BG_COLOR = new Color(254, 254, 254, 0); // (white transparent) WHITE DID NOT WORK, so doing an "almost" white .. this did NOT Work either...
//	public final static Color CHART_BG_COLOR = new Color(254, 254, 254, 255); // (white transparent) WHITE DID NOT WORK, so doing an "almost" white .. this did NOT Work either...
//	public final static Color CHART_BG_COLOR = new Color(0, 0, 0, 0); // (black transparent) WHITE DID NOT WORK, so doing an "almost" white .. this did NOT Work either...

	public void init_test()
	{
		TimeSeriesCollection dataSet = new TimeSeriesCollection();
//		Day day = new Day();
//		TimeSeries data = new TimeSeries("Sparkline", day.getClass());
		TimeSeries data = new TimeSeries("Sparkline");

//		// XXX add real data here
//		Random r = new Random();
//		Calendar c = Calendar.getInstance();
//		for(int i = 0; i < 100; i++) 
//		{
//			int val = r.nextInt(100);
//			if(val < 50)
//				val += 50;
//			c.add(Calendar.DATE, 7);
//			Date date = c.getTime();
//			data.add(new Day(date), val);
//		}
		
//		SimpleDateFormat sdf_HM  = new SimpleDateFormat("HH:mm");
//		SimpleDateFormat sdf_YMD = new SimpleDateFormat("yyyy-MM-dd");
//		String tooltip = sdf_HM.format(bts) + " - " + sdf_HM.format(ets) + " @ [" + sdf_YMD.format(bts) + "]";

		Number maxValue = -99999;
		for (int i=0; i<_data.values.size(); i++)
		{
//			Integer   val = _data.values.get(i);
			Number    val = _data.values.get(i);
			Timestamp bts = _data.beginTs.get(i);
			
			data.add(new Minute(bts), val);
			
			maxValue = Math.max(maxValue.doubleValue(), val.doubleValue());
		}

		dataSet.addSeries(data);

		// The sparkline is created by setting a bunch of the visible 
		// properties on the domain, range axis and the XYPlot 
		// to false
		DateAxis x = new DateAxis();
		x.setTickUnit(new DateTickUnit(DateTickUnitType.MONTH, 1));
		x.setTickLabelsVisible(false);
		x.setTickMarksVisible(false);
		x.setAxisLineVisible(false);
		x.setNegativeArrowVisible(false);
		x.setPositiveArrowVisible(false);
		x.setVisible(false);

		NumberAxis y = new NumberAxis();
		y.setTickLabelsVisible(false);
		y.setTickMarksVisible(false);
		y.setAxisLineVisible(false);
		y.setNegativeArrowVisible(false);
		y.setPositiveArrowVisible(false);
		y.setVisible(false);
		
//		y.setTickLabelFont(new Font("Tahoma", Font.PLAIN, 8));
//		y.setTickLabelFont(y.getTickLabelFont().deriveFont(8f));
//		y.setRange(0,33);
//		y.setFixedAutoRange(33d);
//		y.setTickMarkPaint(Color.cyan);
//		y.setLabelPaint(Color.cyan);
//		y.setTickLabelPaint(Color.cyan);
		
//		Range rangeData = y.getRange();
//		rangeData = new Range(rangeData.getLowerBound(),rangeData.getUpperBound());
//		y.setRange(rangeData);

		XYPlot plot = new XYPlot();
		plot.setInsets(new RectangleInsets(-1, -1, 0, 0));
		plot.setDataset(dataSet);
		plot.setDomainAxis(x);
		plot.setDomainGridlinesVisible(false);
		plot.setDomainCrosshairVisible(false);
		plot.setRangeGridlinesVisible(false);
		plot.setRangeCrosshairVisible(false);
		plot.setRangeAxis(y);
		StandardXYItemRenderer renderer = new StandardXYItemRenderer(StandardXYItemRenderer.LINES);
		renderer.setSeriesPaint(0, DEFAULT_LINE_COLOR);
		plot.setRenderer(renderer);

////		XYTextAnnotation annotation = new XYTextAnnotation("Hello!", 10.0, 10.0);
//		XYTextAnnotation annotation = new XYTextAnnotation("Hello!", 0.58, 0.52);
//		annotation.setFont(new Font("Tahoma", Font.PLAIN, 8));
////	    XYTitleAnnotation annotation = new XYTitleAnnotation(10d, 10d, new TextTitle("xxxxxxxxxx"));
//		plot.addAnnotation(annotation);

//		TextLine tl = new TextLine("xxxxxxxxxx");
		
		
//	    plot.setBackgroundPaint(Color.lightGray);
//		plot.getRenderer().set

//	    final Marker start = new ValueMarker(3400000.0);
//	    start.setPaint(Color.blue);
//	    start.setLabel("Max Value");
////	    start.setLabelAnchor(RectangleAnchor.BOTTOM_LEFT);
////	    start.setLabelTextAnchor(TextAnchor.TOP_LEFT);
//	    start.setLabelAnchor(RectangleAnchor.TOP_LEFT);
//	    start.setLabelTextAnchor(TextAnchor.TOP_LEFT);
//	    plot.addRangeMarker(start);

//		LegendTitle lt = new LegendTitle(plot);
//		lt.setItemFont(new Font("Tahoma", Font.PLAIN, 8));
////		lt.setBackgroundPaint(new Color(200, 200, 255, 100));
//		lt.setFrame(new BlockBorder(Color.white));
////		lt.setPosition(RectangleEdge.BOTTOM);
////		XYTitleAnnotation ta = new XYTitleAnnotation(0.98, 0.02, lt,RectangleAnchor.BOTTOM_RIGHT);
//		XYTitleAnnotation ta = new XYTitleAnnotation(0.08, 0.90, lt,RectangleAnchor.BOTTOM_RIGHT);
//		plot.addAnnotation(ta);

//		TextTitle tt = new TextTitle("This is\na multiline text\nto demonstrate the wrapping");
//		tt.setTextAlignment(HorizontalAlignment.LEFT);
//		AreaTitleAnnotation ata = new AreaTitleAnnotation(tt);
//		XYTextAnnotation
//		ata.setAnnotationInsets(new RectangleInsets(10, 10, 10, 10));
//		ata.setAnnotationAnchor(RectangleAnchor.TOP_LEFT);
//		plot.addAnnotation(ata);		

//		XYTextAnnotation an = new XYTextAnnotation("Hello!", 0.58, 0.52);
//		plot.addAnnotation(an);

		plot.addAnnotation(new MaxXYAnnotation(maxValue, 1));
		
		
		_chart = new JFreeChart(
				null,
				JFreeChart.DEFAULT_TITLE_FONT,
				plot, false
				);
		_chart.setBorderVisible(false);

//		TextTitle chartinfo = new TextTitle( "Chart Info" );
//		chartinfo.setPosition( TextTitle.BOTTOM ); // position the title below X axis
//		chartinfo.setHorizontalAlignment( TextTitle.LEFT ); // set the horizontal alignment
//		_chart.addSubtitle( chartinfo ); // Here chart is the instance of JFreeChart
		
		
//		try {
//			ChartUtils.saveChartAsPNG(
//					new File("c:\\tmp\\sparkline.png"),
//					_chart,
//					100,
//					30
//					);
//		} catch(IOException e) {
//			System.err.println("Failed to render chart as png: " + e.getMessage());
//			e.printStackTrace();
//		}
	}

	/**
	 * Simple Annotation to Draw a MAX value on the TOP LEFT of the chart
	 */
	private class MinXYAnnotation extends XYTextAnnotation
	{
		private static final long serialVersionUID = 1L;

		private int _indicatorDecimalPoints;
		private Number _minNumber;
		private String _str;
		private Font _font = new Font("Tahoma", Font.PLAIN, 9);

		public MinXYAnnotation(Number minNumber, int indicatorDecimalPoints)
		{
			super("dummy", 0, 0);
			
			_indicatorDecimalPoints = indicatorDecimalPoints;
			_minNumber = minNumber;

			if (_minNumber == null)
			{
				_str = "Min: -";
			}
			else
			{
				NumberFormat nf = NumberFormat.getInstance();
				nf.setMaximumFractionDigits(_indicatorDecimalPoints);

				_str = "Min: " + nf.format(_minNumber);
			}
		}
		
		@Override
		public void removeChangeListener(AnnotationChangeListener listener)
		{
		}
		
		@Override
		public void addChangeListener(AnnotationChangeListener listener)
		{
		}
		
		@Override
		public void draw(Graphics2D g2, XYPlot plot, Rectangle2D dataArea, ValueAxis domainAxis, ValueAxis rangeAxis, int rendererIndex, PlotRenderingInfo info)
		{
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setFont(_font);
			g2.setColor(Color.DARK_GRAY);
			g2.drawString(_str, 2, 7);
		}
	};
	
	/**
	 * Simple Annotation to Draw a MAX value on the TOP LEFT of the chart
	 */
	private class MaxXYAnnotation extends XYTextAnnotation
	{
		private static final long serialVersionUID = 1L;

		private int _indicatorDecimalPoints;
		private Number _maxNumber;
		private String _str;
		private Font _font = new Font("Tahoma", Font.PLAIN, 9);

		public MaxXYAnnotation(Number maxNumber, int indicatorDecimalPoints)
		{
			super("dummy", 0, 0);

			_indicatorDecimalPoints = indicatorDecimalPoints;
			_maxNumber = maxNumber;

			if (_maxNumber == null)
			{
				_str = "Max: -";
			}
			else
			{
				NumberFormat nf = NumberFormat.getInstance();
				nf.setMaximumFractionDigits(_indicatorDecimalPoints);

				_str = "Max: " + nf.format(_maxNumber);
			}
		}
		
		@Override
		public void removeChangeListener(AnnotationChangeListener listener)
		{
		}
		
		@Override
		public void addChangeListener(AnnotationChangeListener listener)
		{
		}
		
		@Override
		public void draw(Graphics2D g2, XYPlot plot, Rectangle2D dataArea, ValueAxis domainAxis, ValueAxis rangeAxis, int rendererIndex, PlotRenderingInfo info)
		{
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setFont(_font);
			g2.setColor(Color.DARK_GRAY);
			g2.drawString(_str, 2, 7);
		}
	};
	
	public String toHtmlInlineImage()
	{
		return toHtmlInlineImage(350, 19);
	}
	public String toHtmlInlineImage(int imgWidth, int imgHeight)
	{
		if (imgWidth  <= 0) imgWidth = 350;
		if (imgHeight <= 0) imgHeight = 19;

		if (_chart == null)
		{
			return "<b>Chart object is NULL... in SparklineJfreeChart.toHtmlInlineImage()</b> <br> \n";
		}
		
		try
		{
//			OutputStream out = new FileOutputStream("c:/tmp/xxx.png");
			ByteArrayOutputStream bo = new ByteArrayOutputStream();
			Base64OutputStream b64o = new Base64OutputStream(bo, true);

			// writeChartAsPNG produces the same size with compression="default" (just using with, height), compression=0 and compression=9
			// So no difference here... 
			int     width         = imgWidth;
//			int     height        = 18; //30;
			int     height        = imgHeight; //30;
//			int     paddingBottom = 2;
			boolean encodeAlpha   = false;
			int     compression   = 0;
//			ChartUtils.writeChartAsPNG(b64o, _chart, 2048, 300);
//			ChartUtils.writeChartAsPNG(b64o, _chart, width, height, encodeAlpha, compression);
			ReportChartAbstract.writeChartAsPNG(b64o, _chart, width, height, encodeAlpha, compression);
//			ChartUtils.writeChartAsJPEG(b64o, _chart, width, height);

			String base64Str = new String(bo.toByteArray());

			String htmlStr = "<img width='" + width + "' height='" + height + "' src='data:image/png;base64," + base64Str + "'>";
//			String htmlStr = "<img width='" + width + "' height='" + (height+paddingBottom) + "' style='padding-bottom:" + paddingBottom + "px' src='data:image/png;base64," + base64Str + "'>"; // // padding-bottom:1px -->> to address a MS Office rendering issue
			
//			String htmlStr = "<img width='" + width + "' height='" + height + "' src='data:image/jpeg;base64," + base64Str + "'>";
			return htmlStr;
		}
		catch (IOException ex)
		{
//			_exception = ex;
//			_problem = ex.toString();

			return ex.toString();
		}
	}
	
	
	private static class DummyWindow 
	extends ApplicationFrame
	{
		private static final long serialVersionUID = 1L;

		public DummyWindow(String title, SparklineJfreeChart chart)
		{
			super(title);

			ChartPanel panel = new ChartPanel(chart._chart);
			panel.setFillZoomRectangle(true);
			panel.setMouseWheelEnabled(true);
			
			panel.setPreferredSize(new java.awt.Dimension(500, 270));
			setContentPane(panel);
		}
	}

	@SuppressWarnings("deprecation")
	public static void main(String[] args)
	{
		
		// save to a file in PNG format
		try
		{
			Random r = new Random();
			
			SparklineResult data = new SparklineResult(SparklineResultType.MAX);
			for (int i = 0; i < 100; i++)
			{
				data.beginTs.add(new Timestamp(2020, 11, 24, 13, i, 0, 0));
				
				int val = i;
				val = r.nextInt(50);
				data.values .add(val);
			}
			
			
			SparklineJfreeChart chart = new SparklineJfreeChart(data, SparklineResultType.MAX, 1);
			//return chart.toHtmlInlineImage();

			boolean doWindow = false;
			boolean doFile   = true;

			if (doWindow)
			{
				DummyWindow dummyWindow = new DummyWindow("Dummy Window", chart);
				dummyWindow.pack();
				RefineryUtilities.centerFrameOnScreen(dummyWindow);
				dummyWindow.setVisible(true);
			}

			if (doFile)
			{
				File outFile = new File("c:\\tmp\\Sparky.png");
				ChartUtils.saveChartAsPNG(outFile, chart._chart, 350, 18);

				if ( Desktop.isDesktopSupported() )
				{
					Desktop desktop = Desktop.getDesktop();
					if ( desktop.isSupported(Desktop.Action.BROWSE) )
					{
						try
						{
							desktop.browse(outFile.toURI());
						}
						catch (Exception ex)
						{
							System.out.println("Problems Open the file in a Web Browser. URL '" + outFile.toURI() + "'.");
						}
					}
				}
			}
		}
		catch (IOException e)
		{
			e.printStackTrace();
		}
		
	}
}

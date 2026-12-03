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
package com.dbxtune.tools.sqlwc;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import com.dbxtune.gui.ResultSetTableModel;
import com.dbxtune.sql.SqlBatchContext;
import com.dbxtune.sql.pipe.PipeCommand;
import com.dbxtune.sql.pipe.PipeCommandConvert;
import com.dbxtune.sql.pipe.PipeCommandGrep;
import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;

/**
 * Pure-headless ResultSet and TableModel formatters for {@code sqlwc}.
 * <p>
 * Streams {@code csv}, {@code tsv}, and {@code jsonl} directly from JDBC {@link ResultSet}
 * in constant memory; buffers {@code box}, {@code table}, {@code vertical}, {@code json},
 * {@code md}, and {@code html} via {@link ResultSetTableModel} (with zero Swing/JTable usage).
 */
public class SqlCliFormatter
{
	public enum Format
	{
		BOX,
		TABLE,
		VERTICAL,
		CSV,
		TSV,
		JSON,
		JSONL,
		MD,
		HTML;

		public boolean isMachineFormat()
		{
			return this == CSV || this == TSV || this == JSON || this == JSONL || this == HTML;
		}

		public boolean isStreamingFormat()
		{
			return this == CSV || this == TSV || this == JSONL;
		}

		public static Format fromString(String str)
		{
			if (StringUtil.isNullOrBlank(str))
				throw new IllegalArgumentException("Format cannot be empty.");

			switch (str.trim().toLowerCase(Locale.ROOT))
			{
			case "box":
			case "ascii":
				return BOX;
			case "table":
			case "isql":
			case "plain":
				return TABLE;
			case "vertical":
			case "vert":
			case "x":
			case "extended":
				return VERTICAL;
			case "csv":
				return CSV;
			case "tsv":
			case "tab":
				return TSV;
			case "json":
				return JSON;
			case "jsonl":
			case "ndjson":
				return JSONL;
			case "md":
			case "markdown":
				return MD;
			case "html":
				return HTML;
			default:
				throw new IllegalArgumentException("Unknown format '" + str + "'. Supported: box, table, vertical, csv, tsv, json, jsonl, md, html");
			}
		}
	}

	private static final JsonFactory JSON_FACTORY = new JsonFactory();

	/**
	 * Read and format a live JDBC {@link ResultSet}.
	 *
	 * @return number of rows emitted (or drained when {@code nodata})
	 */
	public static int formatResultSet(SqlBatchContext ctx, int rsId, ResultSet rs, SqlCliSession session)
	throws Exception
	{
		Format fmt = session.getEffectiveFormat();
		if (ctx != null && ctx.isAsPlainText() && fmt == Format.BOX)
			fmt = Format.TABLE;

		int limitRows = -1;
		if (ctx != null && ctx.hasTopRows())
			limitRows = ctx.getTopRows();
		else if (session.getMaxRows() > 0)
			limitRows = session.getMaxRows();

		int bottomRows = (ctx != null && ctx.hasBottomRows()) ? ctx.getBottomRows() : -1;
		boolean noData = (ctx != null && ctx.isNoData());
		PipeCommand pipeCmd = (ctx != null) ? ctx.getPipeCommand() : null;

		if (ctx != null && ctx.isPrintRsi())
		{
			PrintStream infoTarget = fmt.isMachineFormat() ? session.getErr() : session.getOut();
			infoTarget.println(ResultSetTableModel.getResultSetInfo(rs.getMetaData()));
		}

		// Constant-memory streaming path for csv / tsv / jsonl (when bottom-N is not requested)
		if (fmt.isStreamingFormat() && bottomRows <= 0)
		{
			return streamResultSet(rs, fmt, limitRows, noData, pipeCmd, session);
		}

		// Buffered path via ResultSetTableModel
		ResultSetTableModel rstm = new ResultSetTableModel(
				rs,
				false,
				"sqlwc",
				ctx != null ? ctx.getSqlText() : null,
				limitRows,
				bottomRows,
				noData,
				pipeCmd,
				null);

		if (!noData)
		{
			formatResultSetTableModel(rstm, fmt, session);
		}

		if (rstm.wasAbortedAfterXRows())
		{
			session.getErr().println("Note: ResultSet truncated after " + rstm.getAbortedAfterXRows() + " rows.");
		}
		if (rstm.wasBottomApplied())
		{
			session.getErr().println("Note: Kept last " + rstm.getRowCount() + " rows (discarded " + rstm.getBottomXRowsDiscarded() + " earlier rows).");
		}

		return noData ? rstm.getReadCount() : rstm.getRowCount();
	}

	private static int streamResultSet(
			ResultSet rs,
			Format fmt,
			int limitRows,
			boolean noData,
			PipeCommand pipeCmd,
			SqlCliSession session)
	throws Exception
	{
		ResultSetMetaData md = rs.getMetaData();
		int colCount = md.getColumnCount();

		String[] colNames = new String[colCount];
		int[] colTypes = new int[colCount];
		for (int c = 1; c <= colCount; c++)
		{
			String label = md.getColumnLabel(c);
			colNames[c - 1] = StringUtil.hasValue(label) ? label : md.getColumnName(c);
			colTypes[c - 1] = md.getColumnType(c);
		}

		PipeCommandConvert convertCmd = (pipeCmd != null && pipeCmd.getCmd() instanceof PipeCommandConvert)
				? (PipeCommandConvert) pipeCmd.getCmd() : null;
		PipeCommandGrep grepCmd = (pipeCmd != null && pipeCmd.isGrep())
				? (PipeCommandGrep) pipeCmd.getCmd() : null;
		boolean grepOnRs = (grepCmd != null && grepCmd.isValidForType(PipeCommandGrep.TYPE_RESULTSET));
		String grepRegex = grepOnRs ? (".*" + grepCmd.getConfig() + ".*") : null;

		PrintStream out = session.getOut();
		String nullCsv = session.isExplicitNullDisplay() ? session.getNullDisplay() : "";

		int emitted = 0;
		int read = 0;
		boolean truncated = false;

		if (noData)
		{
			while (rs.next())
				read++;
			return read;
		}

		if (fmt == Format.CSV || fmt == Format.TSV)
		{
			CSVFormat csvFmt = (fmt == Format.CSV) ? CSVFormat.RFC4180 : CSVFormat.TDF;
			CSVPrinter printer = new CSVPrinter(out, csvFmt);

			if (session.isShowHeaders())
			{
				printer.printRecord((Object[]) colNames);
			}

			Object[] record = new Object[colCount];
			while (rs.next())
			{
				read++;
				if (limitRows > 0 && emitted >= limitRows)
				{
					truncated = true;
					break;
				}

				StringBuilder grepLine = grepOnRs ? new StringBuilder() : null;
				for (int c = 1; c <= colCount; c++)
				{
					Object val = readColumnValue(rs, c, colTypes[c - 1]);
					if (val instanceof String && convertCmd != null)
						val = convertCmd.convert(read, c, (String) val);

					String str = (val == null) ? nullCsv : formatScalarValue(val);
					record[c - 1] = str;
					if (grepLine != null)
					{
						if (c > 1) grepLine.append(' ');
						grepLine.append(str);
					}
				}

				if (grepOnRs && !matchesGrep(grepLine.toString(), grepRegex, grepCmd.isOptV()))
					continue;

				printer.printRecord(record);
				emitted++;
			}
			printer.flush();
		}
		else if (fmt == Format.JSONL)
		{
			OutputStreamWriter osw = new OutputStreamWriter(out, StandardCharsets.UTF_8);
			JsonGenerator gen = JSON_FACTORY.createGenerator(osw);
			gen.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);

			Object[] vals = new Object[colCount];
			while (rs.next())
			{
				read++;
				if (limitRows > 0 && emitted >= limitRows)
				{
					truncated = true;
					break;
				}

				StringBuilder grepLine = grepOnRs ? new StringBuilder() : null;
				for (int c = 1; c <= colCount; c++)
				{
					Object val = readColumnValue(rs, c, colTypes[c - 1]);
					if (val instanceof String && convertCmd != null)
						val = convertCmd.convert(read, c, (String) val);
					vals[c - 1] = val;
					if (grepLine != null)
					{
						if (c > 1) grepLine.append(' ');
						grepLine.append(val == null ? "" : formatScalarValue(val));
					}
				}

				if (grepOnRs && !matchesGrep(grepLine.toString(), grepRegex, grepCmd.isOptV()))
					continue;

				gen.writeStartObject();
				for (int c = 0; c < colCount; c++)
					writeJsonField(gen, colNames[c], vals[c]);
				gen.writeEndObject();
				gen.writeRaw('\n');
				emitted++;
			}
			gen.flush();
			osw.flush();
		}

		if (truncated)
			session.getErr().println("Note: ResultSet truncated after " + limitRows + " rows.");

		return emitted;
	}

	private static Object readColumnValue(ResultSet rs, int colIndex, int sqlType) throws SQLException
	{
		switch (sqlType)
		{
		case Types.BINARY:
		case Types.VARBINARY:
		case Types.LONGVARBINARY:
		case Types.BLOB:
			byte[] bytes = rs.getBytes(colIndex);
			return (bytes == null) ? null : StringUtil.bytesToHex("0x", bytes, false);
		default:
			return rs.getObject(colIndex);
		}
	}

	private static String formatScalarValue(Object val)
	{
		if (val == null)
			return "";
		if (val instanceof byte[])
			return StringUtil.bytesToHex("0x", (byte[]) val, false);
		return val.toString();
	}

	private static boolean matchesGrep(String line, String regex, boolean invert)
	{
		boolean match = line.matches(regex);
		return invert ? !match : match;
	}

	private static void writeJsonField(JsonGenerator gen, String name, Object val) throws IOException
	{
		if (val == null)
		{
			gen.writeNullField(name);
		}
		else if (val instanceof Boolean)
		{
			gen.writeBooleanField(name, (Boolean) val);
		}
		else if (val instanceof Integer)
		{
			gen.writeNumberField(name, (Integer) val);
		}
		else if (val instanceof Long)
		{
			gen.writeNumberField(name, (Long) val);
		}
		else if (val instanceof Short)
		{
			gen.writeNumberField(name, ((Short) val).intValue());
		}
		else if (val instanceof Byte)
		{
			gen.writeNumberField(name, ((Byte) val).intValue());
		}
		else if (val instanceof BigDecimal)
		{
			gen.writeNumberField(name, (BigDecimal) val);
		}
		else if (val instanceof Double)
		{
			double d = (Double) val;
			if (Double.isFinite(d)) gen.writeNumberField(name, d);
			else gen.writeStringField(name, Double.toString(d));
		}
		else if (val instanceof Float)
		{
			float f = (Float) val;
			if (Float.isFinite(f)) gen.writeNumberField(name, f);
			else gen.writeStringField(name, Float.toString(f));
		}
		else
		{
			gen.writeStringField(name, formatScalarValue(val));
		}
	}

	private static void formatResultSetTableModel(ResultSetTableModel rstm, Format fmt, SqlCliSession session)
	throws IOException
	{
		PrintStream out = session.getOut();
		switch (fmt)
		{
		case BOX:
			renderBox(rstm, out, session.isShowHeaders(), session.getNullDisplay(), extractNumericFlags(rstm));
			break;
		case TABLE:
			out.print(rstm.toTableString());
			break;
		case VERTICAL:
			out.print(rstm.toTablesVerticalString());
			break;
		case JSON:
			out.println(rstm.toJson(false, true, true));
			break;
		case MD:
			renderMarkdown(rstm, out, session.isShowHeaders(), session.getNullDisplay(), extractNumericFlags(rstm));
			break;
		case HTML:
			out.println(rstm.toHtmlTableString(null));
			break;
		case CSV:
		case TSV:
		case JSONL:
			// Fallback when bottomRows > 0 forced buffering
			formatTableModel(rstm, session);
			break;
		}
	}

	/**
	 * Format any generic {@link TableModel} (e.g. from {@code go | diff} or meta-commands)
	 * using the session's active format.
	 */
	public static void formatTableModel(TableModel tm, SqlCliSession session)
	throws IOException
	{
		if (tm == null)
			return;

		Format fmt = session.getEffectiveFormat();
		PrintStream out = session.getOut();
		boolean[] numericCols = extractNumericFlags(tm);

		switch (fmt)
		{
		case BOX:
			renderBox(tm, out, session.isShowHeaders(), session.getNullDisplay(), numericCols);
			break;
		case TABLE:
			renderPlainTable(tm, out, session.isShowHeaders(), session.getNullDisplay(), numericCols);
			break;
		case VERTICAL:
			renderVertical(tm, out, session.getNullDisplay());
			break;
		case MD:
			renderMarkdown(tm, out, session.isShowHeaders(), session.getNullDisplay(), numericCols);
			break;
		case CSV:
		case TSV:
			renderDelimited(tm, out, fmt == Format.CSV ? CSVFormat.RFC4180 : CSVFormat.TDF,
					session.isShowHeaders(), session.isExplicitNullDisplay() ? session.getNullDisplay() : "");
			break;
		case JSON:
			renderJsonArray(tm, out, true);
			break;
		case JSONL:
			renderJsonLines(tm, out);
			break;
		case HTML:
			renderHtml(tm, out, session.getNullDisplay());
			break;
		}
	}

	/**
	 * Convenience helper for meta-commands ({@code \dbs}, {@code \tables}, {@code \desc}, {@code \profiles}, {@code \set}).
	 */
	public static void formatSimpleTable(List<String> headers, List<List<String>> rows, SqlCliSession session)
	throws IOException
	{
		DefaultTableModel dtm = new DefaultTableModel();
		for (String h : headers)
			dtm.addColumn(h);
		for (List<String> row : rows)
			dtm.addRow(row.toArray());
		formatTableModel(dtm, session);
	}

	private static boolean[] extractNumericFlags(TableModel tm)
	{
		int cols = tm.getColumnCount();
		boolean[] flags = new boolean[cols];
		if (tm instanceof ResultSetTableModel)
		{
			ResultSetTableModel rstm = (ResultSetTableModel) tm;
			for (int c = 0; c < cols; c++)
				flags[c] = isNumericSqlType(rstm.getSqlType(c));
		}
		else
		{
			for (int c = 0; c < cols; c++)
			{
				Class<?> cls = tm.getColumnClass(c);
				flags[c] = (cls != null && Number.class.isAssignableFrom(cls));
			}
		}
		return flags;
	}

	private static boolean isNumericSqlType(int sqlType)
	{
		switch (sqlType)
		{
		case Types.TINYINT:
		case Types.SMALLINT:
		case Types.INTEGER:
		case Types.BIGINT:
		case Types.REAL:
		case Types.FLOAT:
		case Types.DOUBLE:
		case Types.NUMERIC:
		case Types.DECIMAL:
			return true;
		default:
			return false;
		}
	}

	private static String cellText(TableModel tm, int row, int col, String nullDisplay)
	{
		Object val = (tm instanceof ResultSetTableModel)
				? ((ResultSetTableModel) tm).getValueAt(row, col, null)
				: tm.getValueAt(row, col);
		if (val == null)
			return nullDisplay;
		if (tm instanceof ResultSetTableModel)
			return ((ResultSetTableModel) tm).toString(val);
		return formatScalarValue(val);
	}

	/**
	 * Pure-Java ASCII {@code +---+---+} box table renderer (zero Swing/JTable usage).
	 * Supports multi-line cell values and numeric right-alignment.
	 */
	public static void renderBox(TableModel tm, PrintStream out, boolean showHeaders, String nullDisplay, boolean[] numericCols)
	{
		int colCount = tm.getColumnCount();
		int rowCount = tm.getRowCount();
		if (colCount == 0)
			return;

		String[] headers = new String[colCount];
		int[] widths = new int[colCount];
		for (int c = 0; c < colCount; c++)
		{
			headers[c] = tm.getColumnName(c) == null ? "" : tm.getColumnName(c);
			widths[c] = showHeaders ? headers[c].length() : 0;
		}

		// Split every cell into lines to compute exact widths
		List<String[][]> renderedRows = new ArrayList<>(rowCount);
		for (int r = 0; r < rowCount; r++)
		{
			String[][] rowCells = new String[colCount][];
			for (int c = 0; c < colCount; c++)
			{
				String txt = cellText(tm, r, c, nullDisplay).replace("\r\n", "\n").replace("\r", "\n");
				String[] lines = txt.split("\n", -1);
				rowCells[c] = lines;
				for (String line : lines)
				{
					if (line.length() > widths[c])
						widths[c] = line.length();
				}
			}
			renderedRows.add(rowCells);
		}

		String sep = buildBoxSeparator(widths);
		out.println(sep);
		if (showHeaders)
		{
			StringBuilder hb = new StringBuilder();
			hb.append('|');
			for (int c = 0; c < colCount; c++)
			{
				hb.append(' ');
				hb.append(padRight(headers[c], widths[c]));
				hb.append(" |");
			}
			out.println(hb.toString());
			out.println(sep);
		}

		for (String[][] rowCells : renderedRows)
		{
			int maxLines = 1;
			for (int c = 0; c < colCount; c++)
			{
				if (rowCells[c].length > maxLines)
					maxLines = rowCells[c].length;
			}
			for (int lineIdx = 0; lineIdx < maxLines; lineIdx++)
			{
				StringBuilder rb = new StringBuilder();
				rb.append('|');
				for (int c = 0; c < colCount; c++)
				{
					String part = (lineIdx < rowCells[c].length) ? rowCells[c][lineIdx] : "";
					rb.append(' ');
					boolean rightAlign = (numericCols != null && c < numericCols.length && numericCols[c]);
					rb.append(rightAlign ? padLeft(part, widths[c]) : padRight(part, widths[c]));
					rb.append(" |");
				}
				out.println(rb.toString());
			}
		}
		out.println(sep);
	}

	private static String buildBoxSeparator(int[] widths)
	{
		StringBuilder sb = new StringBuilder();
		sb.append('+');
		for (int w : widths)
		{
			for (int i = 0; i < w + 2; i++)
				sb.append('-');
			sb.append('+');
		}
		return sb.toString();
	}

	private static void renderPlainTable(TableModel tm, PrintStream out, boolean showHeaders, String nullDisplay, boolean[] numericCols)
	{
		int colCount = tm.getColumnCount();
		int rowCount = tm.getRowCount();
		if (colCount == 0)
			return;

		String[] headers = new String[colCount];
		int[] widths = new int[colCount];
		for (int c = 0; c < colCount; c++)
		{
			headers[c] = tm.getColumnName(c) == null ? "" : tm.getColumnName(c);
			widths[c] = headers[c].length();
		}

		String[][] cells = new String[rowCount][colCount];
		for (int r = 0; r < rowCount; r++)
		{
			for (int c = 0; c < colCount; c++)
			{
				String txt = cellText(tm, r, c, nullDisplay).replace("\r\n", " ").replace('\n', ' ');
				cells[r][c] = txt;
				if (txt.length() > widths[c])
					widths[c] = txt.length();
			}
		}

		if (showHeaders)
		{
			StringBuilder hb = new StringBuilder();
			StringBuilder db = new StringBuilder();
			for (int c = 0; c < colCount; c++)
			{
				if (c > 0) { hb.append(' '); db.append(' '); }
				hb.append(padRight(headers[c], widths[c]));
				for (int i = 0; i < widths[c]; i++) db.append('-');
			}
			out.println(hb.toString());
			out.println(db.toString());
		}

		for (int r = 0; r < rowCount; r++)
		{
			StringBuilder rb = new StringBuilder();
			for (int c = 0; c < colCount; c++)
			{
				if (c > 0) rb.append(' ');
				boolean rightAlign = (numericCols != null && c < numericCols.length && numericCols[c]);
				rb.append(rightAlign ? padLeft(cells[r][c], widths[c]) : padRight(cells[r][c], widths[c]));
			}
			out.println(rb.toString());
		}
	}

	private static void renderVertical(TableModel tm, PrintStream out, String nullDisplay)
	{
		int colCount = tm.getColumnCount();
		int rowCount = tm.getRowCount();
		if (colCount == 0)
			return;

		int maxColLen = 0;
		for (int c = 0; c < colCount; c++)
		{
			String h = tm.getColumnName(c) == null ? "" : tm.getColumnName(c);
			if (h.length() > maxColLen)
				maxColLen = h.length();
		}

		for (int r = 0; r < rowCount; r++)
		{
			out.println("-[ RECORD " + (r + 1) + " ]-------------------------");
			for (int c = 0; c < colCount; c++)
			{
				String h = tm.getColumnName(c) == null ? "" : tm.getColumnName(c);
				String v = cellText(tm, r, c, nullDisplay);
				out.println(padRight(h, maxColLen) + " | " + v);
			}
		}
	}

	public static void renderMarkdown(TableModel tm, PrintStream out, boolean showHeaders, String nullDisplay, boolean[] numericCols)
	{
		int colCount = tm.getColumnCount();
		int rowCount = tm.getRowCount();
		if (colCount == 0)
			return;

		if (showHeaders)
		{
			StringBuilder hb = new StringBuilder("|");
			StringBuilder sb = new StringBuilder("|");
			for (int c = 0; c < colCount; c++)
			{
				String h = escapeMarkdown(tm.getColumnName(c) == null ? "" : tm.getColumnName(c));
				hb.append(' ').append(h).append(" |");
				boolean rightAlign = (numericCols != null && c < numericCols.length && numericCols[c]);
				sb.append(rightAlign ? " ---: |" : " --- |");
			}
			out.println(hb.toString());
			out.println(sb.toString());
		}

		for (int r = 0; r < rowCount; r++)
		{
			StringBuilder rb = new StringBuilder("|");
			for (int c = 0; c < colCount; c++)
			{
				String v = escapeMarkdown(cellText(tm, r, c, nullDisplay));
				rb.append(' ').append(v).append(" |");
			}
			out.println(rb.toString());
		}
	}

	private static String escapeMarkdown(String s)
	{
		return s.replace("|", "\\|").replace("\r\n", "<br>").replace("\n", "<br>").replace("\r", "<br>");
	}

	private static void renderDelimited(TableModel tm, PrintStream out, CSVFormat fmt, boolean showHeaders, String nullDisplay)
	throws IOException
	{
		int colCount = tm.getColumnCount();
		int rowCount = tm.getRowCount();
		CSVPrinter printer = new CSVPrinter(out, fmt);
		if (showHeaders)
		{
			Object[] h = new Object[colCount];
			for (int c = 0; c < colCount; c++)
				h[c] = tm.getColumnName(c);
			printer.printRecord(h);
		}
		Object[] row = new Object[colCount];
		for (int r = 0; r < rowCount; r++)
		{
			for (int c = 0; c < colCount; c++)
				row[c] = cellText(tm, r, c, nullDisplay);
			printer.printRecord(row);
		}
		printer.flush();
	}

	private static void renderJsonArray(TableModel tm, PrintStream out, boolean pretty) throws IOException
	{
		StringWriter sw = new StringWriter();
		try (JsonGenerator gen = JSON_FACTORY.createGenerator(sw))
		{
			if (pretty)
				gen.useDefaultPrettyPrinter();
			gen.writeStartArray();
			int colCount = tm.getColumnCount();
			int rowCount = tm.getRowCount();
			for (int r = 0; r < rowCount; r++)
			{
				gen.writeStartObject();
				for (int c = 0; c < colCount; c++)
				{
					Object val = (tm instanceof ResultSetTableModel)
							? ((ResultSetTableModel) tm).getValueAt(r, c, null)
							: tm.getValueAt(r, c);
					writeJsonField(gen, tm.getColumnName(c), val);
				}
				gen.writeEndObject();
			}
			gen.writeEndArray();
		}
		out.println(sw.toString());
	}

	private static void renderJsonLines(TableModel tm, PrintStream out) throws IOException
	{
		OutputStreamWriter osw = new OutputStreamWriter(out, StandardCharsets.UTF_8);
		JsonGenerator gen = JSON_FACTORY.createGenerator(osw);
		gen.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
		int colCount = tm.getColumnCount();
		int rowCount = tm.getRowCount();
		for (int r = 0; r < rowCount; r++)
		{
			gen.writeStartObject();
			for (int c = 0; c < colCount; c++)
			{
				Object val = (tm instanceof ResultSetTableModel)
						? ((ResultSetTableModel) tm).getValueAt(r, c, null)
						: tm.getValueAt(r, c);
				writeJsonField(gen, tm.getColumnName(c), val);
			}
			gen.writeEndObject();
			gen.writeRaw('\n');
		}
		gen.flush();
		osw.flush();
	}

	private static void renderHtml(TableModel tm, PrintStream out, String nullDisplay)
	{
		int colCount = tm.getColumnCount();
		int rowCount = tm.getRowCount();
		out.println("<table>");
		out.print("<thead><tr>");
		for (int c = 0; c < colCount; c++)
			out.print("<th>" + escapeHtml(tm.getColumnName(c)) + "</th>");
		out.println("</tr></thead>");
		out.println("<tbody>");
		for (int r = 0; r < rowCount; r++)
		{
			out.print("<tr>");
			for (int c = 0; c < colCount; c++)
				out.print("<td>" + escapeHtml(cellText(tm, r, c, nullDisplay)) + "</td>");
			out.println("</tr>");
		}
		out.println("</tbody></table>");
	}

	private static String escapeHtml(String s)
	{
		if (s == null) return "";
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
	}

	private static String padRight(String s, int width)
	{
		if (s.length() >= width) return s;
		StringBuilder sb = new StringBuilder(width);
		sb.append(s);
		for (int i = s.length(); i < width; i++) sb.append(' ');
		return sb.toString();
	}

	private static String padLeft(String s, int width)
	{
		if (s.length() >= width) return s;
		StringBuilder sb = new StringBuilder(width);
		for (int i = s.length(); i < width; i++) sb.append(' ');
		sb.append(s);
		return sb.toString();
	}
}

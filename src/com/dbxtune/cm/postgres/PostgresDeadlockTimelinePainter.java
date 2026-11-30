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
package com.dbxtune.cm.postgres;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.image.BufferedImage;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.dbxtune.cm.postgres.PostgresDeadlock.PgProcess;
import com.dbxtune.cm.sqlserver.SqlServerDeadlockTimelinePainter;
import com.dbxtune.utils.StringUtil;

/**
 * Draws a PostgreSQL deadlock (SQLSTATE <code>40P01</code>) as a swimlane timeline PNG,
 * matching the visual design of {@link SqlServerDeadlockTimelinePainter}:
 * <pre>
 *  pid 12345  [ holds transaction 67889 (~customers) ][ waits ShareLock on transaction 67890 (~orders) (~1.00 s) ]| aborted (40P01)
 *  pid 12346     [ holds transaction 67890 (~orders)    ][ waits ShareLock on transaction 67889 (~customers)    ]|[ continues ]
 *             tran / lock held ...             wait start ...                                            detected
 * </pre>
 * Arrows go from each waiting backend to the backend holding the lock it is blocked on.
 */
public class PostgresDeadlockTimelinePainter
{
	private static final int WIDTH        = 960;
	private static final int MARGIN       = 14;
	private static final int LABEL_W      = 170;  // left column with pid/app/user
	private static final int AFTER_W      = 125;  // after the detection line
	private static final int LANE_H       = 34;
	private static final int LANE_GAP     = 26;
	private static final int HEADER_H     = 34;
	private static final int MAX_LANES    = 8;

	private static final Color BG          = Color.WHITE;
	private static final Color TEXT        = new Color(0x2C, 0x2C, 0x2A);
	private static final Color TEXT_MUTED  = new Color(0x5F, 0x5E, 0x5A);
	private static final Color HOLD_FILL   = new Color(0xE1, 0xF5, 0xEE);
	private static final Color HOLD_LINE   = new Color(0x0F, 0x6E, 0x56);
	private static final Color HOLD_TEXT   = new Color(0x08, 0x50, 0x41);
	private static final Color WAIT_FILL   = new Color(0xFC, 0xEB, 0xEB);
	private static final Color WAIT_LINE   = new Color(0xA3, 0x2D, 0x2D);
	private static final Color WAIT_TEXT   = new Color(0x79, 0x1F, 0x1F);
	private static final Color ARROW       = new Color(0xE2, 0x4B, 0x4A);
	private static final Color AXIS        = new Color(0x88, 0x87, 0x80);

	private static final Font  FONT        = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
	private static final Font  FONT_BOLD   = new Font(Font.SANS_SERIF, Font.BOLD,  13);
	private static final Font  FONT_SMALL  = new Font(Font.SANS_SERIF, Font.PLAIN, 11);
	private static final Font  FONT_MONO   = new Font(Font.MONOSPACED, Font.PLAIN, 11);

	private static class Lane
	{
		PgProcess proc;
		int       y;
		int       xStart;
		int       xWait;
		long      sortWaitMs; // synthetic or real ms before detection for column ordering
		String    tickLabel;  // null if wait duration was neither measured nor deadlock_timeout-estimated
	}

	/**
	 * Create an HTML <code>&lt;img&gt;</code> tag with the timeline picture as a base64 indexed PNG.
	 * @param d      The parsed Postgres deadlock
	 * @param count  How many deadlocks share this shape (shown in the header if &gt; 1)
	 */
	public static String toHtmlImg(PostgresDeadlock d, int count)
	{
		try
		{
			BufferedImage img = paint(d, count);
			byte[] png = SqlServerDeadlockTimelinePainter.toPng(img);
			return "<img width='" + img.getWidth() + "' height='" + img.getHeight() + "' src='data:image/png;base64," + Base64.getEncoder().encodeToString(png) + "'>";
		}
		catch (Exception ex)
		{
			return "<i>Could not draw the deadlock: " + ex + "</i>";
		}
	}

	public static BufferedImage paint(PostgresDeadlock d, int count)
	{
		List<PgProcess> procs = d.processes.size() > MAX_LANES ? d.processes.subList(0, MAX_LANES) : d.processes;
		List<Lane> lanes = new ArrayList<>(procs.size());

		long baseTimeout = d.deadlockTimeoutMs > 0 ? d.deadlockTimeoutMs : PostgresDeadlock.DEFAULT_DEADLOCK_TIMEOUT_MS;
		int unmeasuredIdx = 0;
		for (int i = 0; i < procs.size(); i++)
		{
			PgProcess p = procs.get(i);
			Lane l = new Lane();
			l.proc = p;
			if (p.waitTimeMs > 0)
			{
				l.sortWaitMs = p.waitTimeMs;
				l.tickLabel  = (p.waitTimeEstimated ? "~-" : "-") + formatMs(p.waitTimeMs);
			}
			else
			{
				// Unmeasured non-victim wait: started waiting after the victim's deadlock_timeout timer began (< baseTimeout)
				unmeasuredIdx++;
				long step = Math.max(50L, baseTimeout / (procs.size() + 1));
				l.sortWaitMs = Math.max(50L, baseTimeout - unmeasuredIdx * step);
				l.tickLabel  = null;
			}
			lanes.add(l);
		}

		int plotX0  = MARGIN + LABEL_W;
		int detectX = WIDTH - MARGIN - AFTER_W;
		int plotW   = detectX - plotX0;

		// Build ordered sequence slots: first the "holds" starts, then the "waits" starts (earliest wait first = largest sortWaitMs)
		// Using roughly 45%-55% of the plot width for holds vs waits so both bars have room for readable text
		int holdZoneW = (int) (plotW * 0.46);
		int waitZoneX = plotX0 + holdZoneW;
		int waitZoneW = detectX - waitZoneX;

		// Distinct wait moments ordered from earliest (largest sortWaitMs) to latest (smallest sortWaitMs)
		TreeMap<Long, String> waitMomentsDesc = new TreeMap<>((a, b) -> Long.compare(b, a));
		for (Lane l : lanes)
		{
			String prev = waitMomentsDesc.get(l.sortWaitMs);
			if (prev == null && l.tickLabel != null)
				waitMomentsDesc.put(l.sortWaitMs, l.tickLabel);
			else if (!waitMomentsDesc.containsKey(l.sortWaitMs))
				waitMomentsDesc.put(l.sortWaitMs, null);
		}

		Map<Long, Integer> waitMomentX = new LinkedHashMap<>();
		int mCount = Math.max(1, waitMomentsDesc.size());
		int mIdx = 0;
		for (Long ms : waitMomentsDesc.keySet())
		{
			int x = waitZoneX + (int) (waitZoneW * (mIdx / (double) (mCount + 0.6)));
			waitMomentX.put(ms, x);
			mIdx++;
		}

		for (int i = 0; i < lanes.size(); i++)
		{
			Lane l = lanes.get(i);
			int stagger = lanes.size() <= 1 ? 0 : Math.min(24 * i, holdZoneW / 3);
			l.xStart = plotX0 + stagger;
			l.xWait  = waitMomentX.getOrDefault(l.sortWaitMs, waitZoneX);
			if (l.xWait < l.xStart + 60)
				l.xWait = Math.min(detectX - 40, l.xStart + 60);
		}

		// Statement and lock-edge lines below the swimlanes
		List<String> stmtLines = new ArrayList<>();
		for (Lane l : lanes)
		{
			PgProcess p = l.proc;
			String proc = p.getProcNameAndLine();
			String stmt = p.getStatement() == null ? "" : p.getStatement().replaceAll("\\s+", " ").trim();
			stmtLines.add("pid " + p.pid + (p.victim ? " (victim)" : "") + ": " + (proc == null ? "" : proc + ": ") + stmt);
		}
		for (Lane l : lanes)
		{
			PgProcess p = l.proc;
			if (StringUtil.hasValue(p.waitTarget))
			{
				stmtLines.add("lock: pid " + p.pid + " waits for " + nvl(p.lockMode, "Lock") + " on " + p.getDisplayTarget(false)
						+ " -> blocked by pid " + p.blockedByPid);
			}
		}

		int lanesTop = MARGIN + HEADER_H;
		int axisY    = lanesTop + lanes.size() * (LANE_H + LANE_GAP) - LANE_GAP + 16;
		int stmtTop  = axisY + 40;
		int height   = stmtTop + stmtLines.size() * 16 + 30;

		BufferedImage img = new BufferedImage(WIDTH, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		try
		{
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,      RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setColor(BG);
			g.fillRect(0, 0, WIDTH, height);

			// Header
			SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
			String header = (d.eventTime == null ? "" : sdf.format(d.eventTime) + "   ")
					+ (d.getVictimDbName() == null ? "" : "database " + d.getVictimDbName() + "   ")
					+ (d.getLockModes() == null ? "" : d.getLockModes() + "   ")
					+ (count > 1 ? count + " deadlocks like this" : "");
			g.setFont(FONT_BOLD);
			g.setColor(TEXT);
			g.drawString(fit(g, header, WIDTH - 2 * MARGIN), MARGIN, MARGIN + 14);

			// Lanes
			Map<Integer, Lane> laneByPid = new LinkedHashMap<>();
			for (int i = 0; i < lanes.size(); i++)
			{
				Lane l = lanes.get(i);
				PgProcess p = l.proc;
				l.y = lanesTop + i * (LANE_H + LANE_GAP);
				laneByPid.put(p.pid, l);

				// Left label
				g.setFont(FONT_BOLD);
				g.setColor(TEXT);
				g.drawString("pid " + p.pid, MARGIN, l.y + 14);
				g.setFont(FONT_SMALL);
				g.setColor(p.victim ? WAIT_LINE : TEXT_MUTED);
				String who = firstNonEmpty(p.appName, p.userName, "");
				String sub = (p.victim ? "victim  " : "") + who;
				g.drawString(fit(g, sub, LABEL_W - 10), MARGIN, l.y + 29);

				// Holds bar
				String holdsTxt = d.describeHeldLocks(p.pid, true);
				drawBar(g, l.xStart, l.y, l.xWait - l.xStart, holdsTxt, HOLD_FILL, HOLD_LINE, HOLD_TEXT, false);

				// Waits bar (every participant in DeadLockReport is waiting on a lock at detection time)
				String waitDur = p.waitTimeMs > 0
						? "  (" + (p.waitTimeEstimated ? "~" : "") + formatMs(p.waitTimeMs) + ")"
						: "";
				String waitsTxt = "waits " + (p.lockMode == null ? "" : p.lockMode + " ") + "on " + p.getDisplayTarget(true) + waitDur;
				drawBar(g, l.xWait, l.y, detectX - l.xWait, waitsTxt, WAIT_FILL, WAIT_LINE, WAIT_TEXT, true);

				// After detection
				if (p.victim)
				{
					g.setFont(FONT);
					g.setColor(WAIT_LINE);
					g.drawString("aborted (40P01)", detectX + 8, l.y + LANE_H / 2 + 5);
				}
				else
				{
					drawBar(g, detectX, l.y, AFTER_W - 10, "continues", HOLD_FILL, HOLD_LINE, HOLD_TEXT, false);
				}
			}

			// Dependency arrows: waiting lane -> blocker lane's "holds" bar
			int arrowNo = 0;
			for (Lane from : lanes)
			{
				if (from.proc.blockedByPid <= 0 || from.proc.blockedByPid == from.proc.pid)
					continue;
				Lane to = laneByPid.get(from.proc.blockedByPid);
				if (to == null)
					continue;

				int fromX = from.xWait + Math.min(40 + (arrowNo % 4) * 18, Math.max(10, (detectX - from.xWait) / 2));
				int toX   = Math.max(to.xStart + 14, to.xWait - 20 - (arrowNo % 4) * 14);
				int fromY = to.y > from.y ? from.y + LANE_H : from.y;
				int toY   = to.y > from.y ? to.y            : to.y + LANE_H;
				drawArrow(g, fromX, fromY, toX, toY);
				arrowNo++;
			}

			// Detection vertical dashed line
			Stroke old = g.getStroke();
			g.setColor(AXIS);
			g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {4f, 4f}, 0f));
			g.drawLine(detectX, lanesTop - 8, detectX, axisY);
			g.setStroke(old);

			// Axis with wait start ticks
			g.setColor(AXIS);
			g.drawLine(plotX0, axisY, detectX + AFTER_W - 10, axisY);
			g.setFont(FONT_SMALL);
			int lastLabelEnd = Integer.MIN_VALUE;
			for (Map.Entry<Long, Integer> e : waitMomentX.entrySet())
			{
				int x = e.getValue();
				g.setColor(AXIS);
				g.drawLine(x, axisY - 4, x, axisY + 4);
				String lbl = waitMomentsDesc.get(e.getKey());
				if (lbl != null)
				{
					int w = g.getFontMetrics().stringWidth(lbl);
					if (x - w / 2 > lastLabelEnd + 6)
					{
						g.setColor(TEXT_MUTED);
						g.drawString(lbl, x - w / 2, axisY + 18);
						lastLabelEnd = x + w / 2;
					}
				}
			}

			g.setColor(TEXT);
			String detLbl = "detected" + (d.eventTime == null ? "" : " " + new SimpleDateFormat("HH:mm:ss.SSS").format(d.eventTime));
			int detW = g.getFontMetrics().stringWidth(detLbl);
			g.drawString(detLbl, Math.min(detectX - detW / 2, WIDTH - MARGIN - detW), axisY + 18);

			// Statements & lock edges
			g.setFont(FONT_MONO);
			g.setColor(TEXT);
			for (int i = 0; i < stmtLines.size(); i++)
				g.drawString(fit(g, stmtLines.get(i), WIDTH - 2 * MARGIN), MARGIN, stmtTop + i * 16);

			// Legend
			g.setFont(FONT_SMALL);
			g.setColor(TEXT_MUTED);
			String legend = d.hasMeasuredWaitTimes()
					? "Sequence timeline (~table = inferred from SQL; measured wait times from log_lock_waits). Red = waiting for lock. Arrow = blocked by session."
					: "Sequence timeline (~time = deadlock_timeout estimate, ~table = inferred from SQL; enable log_lock_waits = on for exact wait times). Arrow = blocked by.";
			g.drawString(fit(g, legend, WIDTH - 2 * MARGIN), MARGIN, height - 10);
		}
		finally
		{
			g.dispose();
		}
		return img;
	}

	private static void drawBar(Graphics2D g, int x, int y, int w, String text, Color fill, Color line, Color textColor, boolean dashed)
	{
		if (w < 2)
			w = 2;
		g.setColor(fill);
		g.fillRoundRect(x, y, w, LANE_H, 6, 6);
		Stroke old = g.getStroke();
		if (dashed)
			g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {4f, 3f}, 0f));
		g.setColor(line);
		g.drawRoundRect(x, y, w, LANE_H, 6, 6);
		g.setStroke(old);

		g.setFont(FONT);
		String t = fit(g, text, w - 10);
		if (t.isEmpty())
			return;
		g.setColor(textColor);
		g.drawString(t, x + 6, y + LANE_H / 2 + 5);
	}

	private static void drawArrow(Graphics2D g, int x1, int y1, int x2, int y2)
	{
		g.setColor(ARROW);
		Stroke old = g.getStroke();
		g.setStroke(new BasicStroke(1.6f));
		g.drawLine(x1, y1, x2, y2);
		g.setStroke(old);

		double ang = Math.atan2(y2 - y1, x2 - x1);
		int len = 9;
		Polygon head = new Polygon();
		head.addPoint(x2, y2);
		head.addPoint((int) (x2 - len * Math.cos(ang - Math.PI / 7)), (int) (y2 - len * Math.sin(ang - Math.PI / 7)));
		head.addPoint((int) (x2 - len * Math.cos(ang + Math.PI / 7)), (int) (y2 - len * Math.sin(ang + Math.PI / 7)));
		g.fillPolygon(head);
	}

	private static String fit(Graphics2D g, String text, int width)
	{
		if (text == null)
			return "";
		FontMetrics fm = g.getFontMetrics();
		if (fm.stringWidth(text) <= width)
			return text;
		String ell = "...";
		for (int len = text.length() - 1; len > 3; len--)
		{
			String t = text.substring(0, len) + ell;
			if (fm.stringWidth(t) <= width)
				return t;
		}
		return "";
	}

	static String formatMs(long ms)
	{
		if (ms < 1000)       return ms + " ms";
		if (ms < 10_000)     return String.format(Locale.ROOT, "%.2f s", ms / 1000.0);
		if (ms < 60_000)     return String.format(Locale.ROOT, "%.1f s", ms / 1000.0);
		if (ms < 3_600_000)  return (ms / 60_000) + " min " + ((ms % 60_000) / 1000) + " s";
		return (ms / 3_600_000) + " h " + ((ms % 3_600_000) / 60_000) + " min";
	}

	private static String firstNonEmpty(String a, String b, String def)
	{
		if (StringUtil.hasValue(a)) return a;
		if (StringUtil.hasValue(b)) return b;
		return def;
	}

	private static String nvl(String s, String def)
	{
		return s == null ? def : s;
	}
}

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
package com.dbxtune.cm.postgres;

import java.lang.invoke.MethodHandles;
import java.sql.SQLException;
import java.sql.Timestamp;

import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.cm.CountersModel;
import com.dbxtune.config.dbms.DbmsConfigIssue;
import com.dbxtune.gui.MainFrame;
import com.dbxtune.gui.TabularCntrPanel;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.DbUtils;
import com.dbxtune.utils.TimeUtils;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

/**
 * Keeps the cost of reading <code>pg_wait_sampling_profile</code> under control. One instance per CM (CmPgSrvWait and CmPgPidWait).
 * <p>
 * The profile keeps a row per (pid, event[, queryid]) for EVERY session that ever existed (nothing removes them), and every read copies the whole profile.<br>
 * Measured on Postgres 17 (2026-11-13): ~0.5 ms per 1000 rows, 68000 rows after 2 minutes of 'pgbench -C' (99.99% of them were gone pids).
 * <ul>
 *   <li>{@link #beforeRefresh(DbxConnection)}: reset the profile when it has too many rows, or when the previous refresh was slow</li>
 *   <li>{@link #afterRefresh(DbxConnection)}:  disable the CM after too many slow refreshes in a row (typically: the login is not allowed to reset the profile)</li>
 *   <li>{@link #enableAfterRollover()}:        a new recording database: try again</li>
 * </ul>
 */
public class PgWaitSamplingGuard
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(level = Level.ADVANCED, unit = "count", desc = "Disable CmPgSrvWait or CmPgPidWait after this many slow refreshes in a row (see `CmPgWaitSampling.disable.onSlowRefresh.ms`). Typically the login can't reset the pg_wait_sampling profile, so it only grows. It is enabled again at the next recording database rollover. 0 = never disable.")
	public static final String  PROPKEY_disable_onSlowRefresh_count = "CmPgWaitSampling.disable.onSlowRefresh.count";
	public static final int     DEFAULT_disable_onSlowRefresh_count = 5;

	@PropDoc(level = Level.ADVANCED, unit = "ms", desc = "A refresh of CmPgSrvWait or CmPgPidWait is slow when its SQL takes longer than this. A query timeout is always slow. Used by `CmPgWaitSampling.disable.onSlowRefresh.count`.")
	public static final String  PROPKEY_disable_onSlowRefresh_ms    = "CmPgWaitSampling.disable.onSlowRefresh.ms";
	public static final long    DEFAULT_disable_onSlowRefresh_ms    = 2_000;

	/** Start of 'PropertyName' in the recording table MonSessionDbmsConfigIssues (then the CM name). Read by the DSR: PostgresSrvWaitStats */
	public static final String  ISSUE_KEY_PREFIX = "CmPgWaitSampling.disabled.";

	private static final String RESET_SQL = "select pg_wait_sampling_reset_profile()";
	private static final String GRANT_SQL = "GRANT EXECUTE ON FUNCTION pg_wait_sampling_reset_profile() TO <user>;";

	/** How often the rows are counted when CmPgSrvWait (which gets the number for free) is not used */
	private static final long   COUNT_ROWS_EVERY_MS = 10 * 60 * 1000;

	private final CountersModel _cm;

	private long    _profileRows        = 0;     // last known number of rows in the profile
	private long    _lastCountRowsTime  = 0;     // see COUNT_ROWS_EVERY_MS
	private int     _slowCount          = 0;     // slow refreshes in a row
	private boolean _resetDoneWhileSlow = false; // the profile was reset during the current row of slow refreshes
	private boolean _noPrivilegeLogged  = false;
	private boolean _disabledByMe       = false;

	public PgWaitSamplingGuard(CountersModel cm)
	{
		_cm = cm;
	}

	/** The number of rows in the profile, if the CM gets it in its own SQL */
	public void setProfileRows(long rows)
	{
		_profileRows = rows;
	}

	/**
	 * Reset the profile if it is too big, or if the previous refresh was slow (after a timeout the number of rows is unknown).
	 * One sample is lost (the negative difference is made 0).
	 */
	public void beforeRefresh(DbxConnection conn)
	{
		long aboveRows = getResetAboveRows();
		if (aboveRows <= 0)
			return;

		// Only CmPgSrvWait has the number of rows in its SQL. When that CM is not used: count them now and then (as expensive as a refresh)
		CountersModel srvWait = _cm.getCounterController().getCmByName(CmPgSrvWait.CM_NAME);
		if (_cm != srvWait && (srvWait == null || ! srvWait.isActive()) && _slowCount == 0 && System.currentTimeMillis() - _lastCountRowsTime > COUNT_ROWS_EVERY_MS)
		{
			_lastCountRowsTime = System.currentTimeMillis();
			String rows = PostgresCmUtils.getFirstString(conn, "select count(*) from pg_wait_sampling_profile");
			_profileRows = rows == null ? 0 : Long.parseLong(rows);
		}

		boolean tooBig = _profileRows > aboveRows;
		boolean slow   = _slowCount > 0 && ! _resetDoneWhileSlow;
		if ( ! tooBig && ! slow )
			return;

		String why = tooBig ? "has " + _profileRows + " rows (above " + CmPgSrvWait.PROPKEY_resetProfileAboveRows + "=" + aboveRows + ")" : "was slow to read";

		// Checked every time: the GRANT may be done while we are running
		if ( ! canReset(conn) )
		{
			if ( ! _noPrivilegeLogged )
				_logger.info(_cm.getName() + ": The pg_wait_sampling profile " + why + ". It keeps every session that ever existed, and reading it costs more and more server CPU, "
						+ "but the login can't reset it. Fix: " + GRANT_SQL + " (or set '" + CmPgSrvWait.PROPKEY_resetProfileAboveRows + "=0' to not try)");
			_noPrivilegeLogged = true;
		}
		else if (PostgresCmUtils.canExecute(conn, RESET_SQL))
		{
			_logger.info(_cm.getName() + ": The pg_wait_sampling profile " + why + ", it was RESET. The wait counts of this sample are 0.");
			_noPrivilegeLogged  = false;
			_resetDoneWhileSlow = _slowCount > 0;
		}
		else
		{
			_logger.warn(_cm.getName() + ": Problems resetting the pg_wait_sampling profile with '" + RESET_SQL + "'.");
		}
		_profileRows = 0; // do not try again until the next sample says it is too big
	}

	/** Count the slow refreshes, and disable the CM when there are too many in a row */
	public void afterRefresh(DbxConnection conn)
	{
		Configuration conf = Configuration.getCombinedConfiguration();
		long slowMs   = conf.getLongProperty(PROPKEY_disable_onSlowRefresh_ms   , DEFAULT_disable_onSlowRefresh_ms);
		int  maxCount = conf.getIntProperty (PROPKEY_disable_onSlowRefresh_count, DEFAULT_disable_onSlowRefresh_count);

		long      refreshMs = _cm.getSqlRefreshTime();
		Exception ex        = _cm.getSampleException();
		boolean   isTimeout = ex instanceof SQLException && DbUtils.isQueryTimeout((SQLException) ex);

		if ( ! isTimeout && refreshMs <= slowMs )
		{
			_slowCount          = 0;
			_resetDoneWhileSlow = false;
			return;
		}

		_slowCount++;
		if (maxCount <= 0 || _slowCount < maxCount)
			return;

		// DISABLE
		String msg = "Disabled at " + TimeUtils.toString(System.currentTimeMillis()) + ", since reading pg_wait_sampling_profile was too slow " + _slowCount + " times in a row "
				+ "(the last one: " + (isTimeout ? "query timeout after " : "") + refreshMs + " ms, the limit is " + slowMs + " ms). ";
		String fix;
		if (getResetAboveRows() <= 0)
		{
			msg += "The profile keeps every session that ever existed, and it is never reset, since '" + CmPgSrvWait.PROPKEY_resetProfileAboveRows + "=0'.";
			fix  = "Remove '" + CmPgSrvWait.PROPKEY_resetProfileAboveRows + "=0' from the configuration, and: " + GRANT_SQL;
		}
		else if ( ! canReset(conn) )
		{
			msg += "The profile keeps every session that ever existed, and the login is not allowed to reset it.";
			fix  = GRANT_SQL;
		}
		else if (_resetDoneWhileSlow)
		{
			msg += "It was slow even after a reset of the profile, so the size of the profile is not the reason.";
			fix  = "Check the load on the server, or raise '" + PROPKEY_disable_onSlowRefresh_ms + "'.";
		}
		else
		{
			msg += "The profile was not reset.";
			fix  = "As a superuser: " + RESET_SQL + ";";
		}
		String nextTry = " It is enabled again at the next recording database rollover, or when the collector is restarted.";

		_logger.warn("CM='" + _cm.getName() + "'. DISABLE this CM. " + msg + " Fix: " + fix + nextTry + " This can be changed with '" + PROPKEY_disable_onSlowRefresh_count + "' and '" + PROPKEY_disable_onSlowRefresh_ms + "'.");

		PostgresCmUtils.setInactive(_cm, msg + nextTry, fix);
		_disabledByMe = true;
		_cm.addCmIssue("disabled-slow", msg + " Fix: " + fix);

		// Into the recording, for the Daily Summary Report
		if (PersistentCounterHandler.hasInstance())
			PersistentCounterHandler.getInstance().addDbmsConfigIssue(new DbmsConfigIssue((Timestamp) null, ISSUE_KEY_PREFIX + _cm.getName(), _cm.getName(), DbmsConfigIssue.Severity.WARNING, msg, fix));

		// Show a popup, if we are in GUI mode
		if (_cm.getGuiController() != null && _cm.getGuiController().hasGUI())
		{
			String html = "<html>" + (msg + nextTry + "\n\nFix: " + fix).replace("<", "&lt;").replace(">", "&gt;").replace(". ", ".<br>").replace("\n", "<br>") + "</html>";
			SwingUtilities.invokeLater(() ->
			{
				JDialog dialog = new JOptionPane(html, JOptionPane.WARNING_MESSAGE).createDialog(MainFrame.getInstance(), "Disabled CM '" + _cm.getName() + "'");
				dialog.setModal(false);
				dialog.setVisible(true);
			});
		}
	}

	/** A new recording database: try again, but only if it was disabled by {@link #afterRefresh(DbxConnection)} */
	public void enableAfterRollover()
	{
		if ( ! _disabledByMe )
			return;

		_disabledByMe       = false;
		_slowCount          = 0;
		_resetDoneWhileSlow = false;
		_noPrivilegeLogged  = false;
		if (_cm.isActive())
			return;

		_cm.setActive(true, null);

		TabularCntrPanel tcp = _cm.getTabPanel();
		if (tcp != null)
			tcp.setToolTipText(_cm.getDescription());

		_logger.info("CM='" + _cm.getName() + "'. Re-enable this CM (it was disabled due to slow refreshes), since a new recording database is used.");
	}

	private static long getResetAboveRows()
	{
		return Configuration.getCombinedConfiguration().getLongProperty(CmPgSrvWait.PROPKEY_resetProfileAboveRows, CmPgSrvWait.DEFAULT_resetProfileAboveRows);
	}

	/** Not part of pg_monitor, it needs its own GRANT */
	private static boolean canReset(DbxConnection conn)
	{
		return "t".equals(PostgresCmUtils.getFirstString(conn, "select has_function_privilege('pg_wait_sampling_reset_profile()', 'EXECUTE')"));
	}
}

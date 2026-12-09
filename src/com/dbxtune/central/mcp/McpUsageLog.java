/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 *
 * This file is part of DbxTune
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 ******************************************************************************/
package com.dbxtune.central.mcp;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.central.pcs.CentralPcsWriterHandler;
import com.dbxtune.central.pcs.CentralPersistWriterJdbc;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.propdoc.PropDoc;

/**
 * The MCP usage log: one row per MCP call (tools/call, resources/read, prompts/get), in the DbxCentral database
 * table {@code DbxCentralMcpUsage}. Shown on the Admin page (MCP Usage).
 * <p>
 * An MCP call never waits for the database: {@link #add(Row)} only keeps the row in memory. A background thread
 * writes the rows every 10 seconds (or at once when 100 are waiting). When a write fails (the database is busy,
 * for example the nightly H2 compaction) the rows are kept and written later; at most {@link #MAX_ROWS_IN_MEMORY}.
 * <p>
 * Rows older than {@link #PROPKEY_keepDays} are removed by the nightly {@code CentralPcsJdbcCleaner}.
 */
public class McpUsageLog
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(tools = "central", desc = "MCP: log every MCP call (tool, resource, prompt) in the DbxCentral database (table `DbxCentralMcpUsage`): who, which client, which tool and server, how long, OK or error. Shown on the Admin page: MCP Usage.")
	public static final String  PROPKEY_enabled  = "DbxTuneCentral.mcp.usage.enabled";
	public static final boolean DEFAULT_enabled  = true;

	@PropDoc(tools = "central", desc = "MCP: keep the MCP usage log (table `DbxCentralMcpUsage`) this many days. Older rows are removed by the nightly cleanup (`CentralPcsJdbcCleaner`). 0 = keep all.")
	public static final String  PROPKEY_keepDays = "DbxTuneCentral.mcp.usage.keepDays";
	public static final int     DEFAULT_keepDays = 90;

	public static final String AUTH_OAUTH     = "oauth";
	public static final String AUTH_API_TOKEN = "apiToken";
	public static final String AUTH_SESSION   = "session";
	public static final String AUTH_ANONYMOUS = "anonymous";

	public static final String STATUS_OK         = "ok";
	public static final String STATUS_TOOL_ERROR = "toolError";
	public static final String STATUS_ERROR      = "error";

	private static final int  WRITE_BATCH_SIZE   = 100;     // write at once when this many rows are waiting
	private static final long WRITE_INTERVAL_SEC = 10;      // else write every 10 seconds
	private static final int  MAX_ROWS_IN_MEMORY = 20_000;  // database gone for long: drop the oldest rows

	/** One MCP call */
	public static class Row
	{
		public long   callTime;
		public String authType;
		public String user;
		public String client;
		public String ip;
		public String method;
		public String name;
		public String srvName;
		public String argsJson;
		public int    execTimeMs;
		public int    responseChars;
		public String status;
		public String errorMsg;
	}

	private static final McpUsageLog _instance = new McpUsageLog();
	public static McpUsageLog getInstance() { return _instance; }

	private final List<Row> _rows = new ArrayList<>();
	private ScheduledExecutorService _writer;
	private boolean _writeQueued;
	private boolean _droppedWarned;

	private McpUsageLog()
	{
	}

	public static boolean isEnabled() { return Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_enabled,  DEFAULT_enabled); }
	public static int     getKeepDays() { return Configuration.getCombinedConfiguration().getIntProperty (PROPKEY_keepDays, DEFAULT_keepDays); }

	/** Keep one call, it is written to the database a bit later (never waits for the database) */
	public synchronized void add(Row row)
	{
		if (row == null || !isEnabled())
			return;

		if (_writer == null)
		{
			_writer = Executors.newSingleThreadScheduledExecutor(r -> {
				Thread t = new Thread(r, "McpUsageLogWriter");
				t.setDaemon(true);
				return t;
			});
			_writer.scheduleWithFixedDelay(this::write, WRITE_INTERVAL_SEC, WRITE_INTERVAL_SEC, TimeUnit.SECONDS);
		}

		_rows.add(row);

		if (_rows.size() > MAX_ROWS_IN_MEMORY)
		{
			_rows.remove(0);
			if (!_droppedWarned)
				_logger.warn("MCP usage log: more than {} rows could not be written to the database, dropping the oldest.", MAX_ROWS_IN_MEMORY);
			_droppedWarned = true;
		}

		if (_rows.size() >= WRITE_BATCH_SIZE && !_writeQueued)
		{
			_writeQueued = true;
			_writer.execute(this::write);
		}
	}

	/** Write the waiting rows (the writer thread). On failure the rows are put back and written next time. */
	private void write()
	{
		List<Row> batch;
		synchronized (this)
		{
			_writeQueued = false;
			if (_rows.isEmpty())
				return;
			batch = new ArrayList<>(_rows);
			_rows.clear();
		}

		CentralPersistWriterJdbc writer = CentralPcsWriterHandler.hasInstance() ? CentralPcsWriterHandler.getInstance().getJdbcWriter() : null;
		try
		{
			if (writer == null)
				throw new IllegalStateException("The DbxCentral database writer is not started");

			writer.insertMcpUsage(batch);
			_droppedWarned = false;
		}
		catch (Exception ex)
		{
			// Database busy (the nightly compaction?) or gone: put the rows back (first), write them later
			synchronized (this)
			{
				_rows.addAll(0, batch);
				while (_rows.size() > MAX_ROWS_IN_MEMORY)
					_rows.remove(0);
			}
			_logger.warn("MCP usage log: could not write {} row(s) to the database, trying again in {} seconds. Caught: {}", batch.size(), WRITE_INTERVAL_SEC, ex.toString());
		}
	}
}

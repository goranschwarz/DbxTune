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
package com.dbxtune.central.controllers.cc.mgt;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterController;
import com.dbxtune.ICounterController;
import com.dbxtune.cm.CmChartDescriptor;
import com.dbxtune.cm.CmHighlighterDescriptor;
import com.dbxtune.cm.CountersModel;
import com.dbxtune.central.controllers.cc.ProxyHelper;
import com.dbxtune.utils.HtmlQueryString;
import com.dbxtune.central.pcs.CentralPersistReader;
import com.dbxtune.gui.swing.ColumnHeaderPropsEntry;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Central-side proxy: GET /api/cc/mgt/cm/data?srv=SRVNAME&cm=CmName&time=YYYY-MM-DD HH:mm:ss&type=abs|diff|rate
 * <p>
 * Forwards the request to the collector's /api/mgt/cm/data endpoint and
 * returns the JSON response to the browser.
 */
public class ProxyCmDataServlet
extends ProxyHelper
{
	private static final long serialVersionUID = 1L;
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException
	{
		try
		{
			getSrvInfo(req);
		}
		catch (IOException ex)
		{
			_logger.warn("ProxyCmDataServlet.getSrvInfo failed: " + ex.getMessage());
			sendJsonError(resp, HttpServletResponse.SC_NOT_FOUND, "srv-not-found", ex.getMessage());
			return;
		}

		if (_isLocalMetrics)
		{
			serveLocalMetrics(req, resp);
			return;
		}

		String collectorBaseUrl = getCollectorBaseUrl();
		if (collectorBaseUrl == null)
		{
			_logger.error("ProxyCmDataServlet: Can't find Base URL for server '" + getSrvName() + "'.");
			sendJsonError(resp, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
					"collector-offline", "Cannot determine collector URL for server: " + getSrvName());
			return;
		}

		String cmName     = req.getParameter("cm")      != null ? req.getParameter("cm")      : "";
		String timeParam  = req.getParameter("time")    != null ? req.getParameter("time")    : "";
		String typeParam  = req.getParameter("type")    != null ? req.getParameter("type")    : "abs";
		String showAllParam = req.getParameter("showAll") != null ? req.getParameter("showAll") : "false";

		HtmlQueryString qs = new HtmlQueryString(collectorBaseUrl + "/api/mgt/cm/data");
		qs.add("cm",      cmName);
		qs.add("time",    timeParam);
		qs.add("type",    typeParam);
		qs.add("showAll", showAllParam);
		String url = qs.toString();

		HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
				.uri(URI.create(url))
				.GET();

		String auth = getMgtAuthentication();
		if (auth != null && !auth.isEmpty())
			requestBuilder.header("Authorization", auth);

		HttpRequest request = requestBuilder.build();

		try
		{
			HttpResponse<byte[]> httpResponse = _httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
			sendResult(httpResponse, resp, APPLICATION_JSON);
		}
		catch (ConnectException ex)
		{
			_logger.warn("ProxyCmDataServlet: Collector at " + collectorBaseUrl + " is offline: " + ex.getMessage());
			sendJsonError(resp, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
					"collector-offline", "Collector at " + collectorBaseUrl + " is not reachable");
		}
		catch (InterruptedException ex)
		{
			Thread.currentThread().interrupt();
			throw new IOException("HTTP request was interrupted for URL: " + url, ex);
		}
	}



	// -----------------------------------------------------------------------
	// Local-metrics path (DbxcLocalMetrics / DbxCentral self-monitoring)
	// -----------------------------------------------------------------------

	private void serveLocalMetrics(HttpServletRequest req, HttpServletResponse resp)
	throws IOException
	{
		String cmName    = req.getParameter("cm")   != null ? req.getParameter("cm")   : "";
		String timeParam = req.getParameter("time") != null ? req.getParameter("time") : "";
		String typeParam = req.getParameter("type") != null ? req.getParameter("type") : "abs";

		if (cmName.isEmpty())
		{
			sendJsonError(resp, HttpServletResponse.SC_BAD_REQUEST, "missing-cm-param", "Parameter 'cm' is required");
			return;
		}

		Timestamp requested;
		try
		{
			requested = Timestamp.valueOf(timeParam.trim());
		}
		catch (IllegalArgumentException ex)
		{
			sendJsonError(resp, HttpServletResponse.SC_BAD_REQUEST, "bad-time-param", timeParam);
			return;
		}

		if (!CentralPersistReader.hasInstance())
		{
			sendJsonError(resp, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "no-reader", "CentralPersistReader not available");
			return;
		}

		CentralPersistReader.LocalMetricsCmDataResult result;
		try
		{
			result = CentralPersistReader.getInstance().getLocalMetricsCmDataNearTime(cmName, requested, 60, typeParam);
		}
		catch (SQLException ex)
		{
			_logger.error("ProxyCmDataServlet.serveLocalMetrics: DB error for CM '{}': {}", cmName, ex.getMessage(), ex);
			sendJsonError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "db-error", "Database error reading local metrics");
			return;
		}

		// Table doesn't exist or no data in window — tell JS to fall back to abs (or return diagnostic metadata for abs)
		if (result == null)
		{
			if (!"abs".equalsIgnoreCase(typeParam))
			{
				sendJsonError(resp, HttpServletResponse.SC_NOT_FOUND, "table-not-found", "No " + typeParam + " counters for CM: " + cmName);
			}
			else
			{
				Map<String, Object> noData = new LinkedHashMap<>();
				noData.put("error",         "no-data-in-window");
				noData.put("message",       "No local metrics data near requested time for CM: " + cmName);
				noData.put("cmName",        cmName);
				noData.put("type",          typeParam);
				noData.put("requestedTime", timeParam);
				if (CounterController.hasInstance())
				{
					CountersModel cmMeta = CounterController.getInstance().getCmByName(cmName);
					if (cmMeta != null)
					{
						if (cmMeta.getDisplayName() != null) noData.put("displayName",      cmMeta.getDisplayName());
						if (cmMeta.getDescription() != null) noData.put("description",      cmMeta.getDescription());
						noData.put("isActive",         cmMeta.isActive());
						noData.put("isPersistEnabled", cmMeta.isPersistCountersEnabled());
						noData.put("isPaused",         cmMeta.isDataPollingPaused());
						String pd = cmMeta.getProblemDesc();
						if (pd != null && !pd.trim().isEmpty())
							noData.put("problemDesc", pd);
					}
				}
				resp.setStatus(HttpServletResponse.SC_OK);
				resp.setContentType(APPLICATION_JSON);
				resp.setCharacterEncoding("UTF-8");
				new ObjectMapper().writeValue(resp.getOutputStream(), noData);
			}
			return;
		}

		// ---- Enrich with CounterController metadata (same strategy as real CmDataServlet) ----
		List<String>  diffColumns            = new ArrayList<>();
		List<String>  pctColumns             = new ArrayList<>();
		List<String>  pkColumns              = new ArrayList<>();
		List<String>  stickyColumns          = new ArrayList<>();
		Map<String, String> pkRewrite        = new LinkedHashMap<>();
		List<String>  tooltips               = new ArrayList<>(result.columns.size());
		String        description            = null;
		List<CmChartDescriptor>       chartDescriptors       = null;
		List<CmHighlighterDescriptor> highlighterDescriptors = null;
		List<Map<String, Object>>     preferredColumnOrder   = null;

		if (CounterController.hasInstance())
		{
			ICounterController cc     = CounterController.getInstance();
			CountersModel      cmMeta = cc.getCmByName(cmName);

			if (cmMeta != null)
			{
				// --- Diff / Pct columns ---
				// Strategy A: String[] getters (regular CMs)
				Set<String> diffSet = new HashSet<>();
				Set<String> pctSet  = new HashSet<>();
				if (cmMeta.getDiffColumns() != null)
					for (String d : cmMeta.getDiffColumns()) diffSet.add(d);
				if (cmMeta.getPctColumns() != null)
					for (String p : cmMeta.getPctColumns()) pctSet.add(p);

				// Strategy B fallback: polymorphic per-column methods (HostMonitor CMs)
				if (diffSet.isEmpty() && pctSet.isEmpty())
				{
					try
					{
						List<String> cmColNames = cmMeta.getColNames(CountersModel.DATA_ABS);
						if (cmColNames != null)
						{
							for (int ci = 0; ci < cmColNames.size(); ci++)
							{
								String cn = cmColNames.get(ci);
								try { if (cmMeta.isDiffColumn(ci)) diffSet.add(cn); } catch (Exception ignored) {}
								try { if (cmMeta.isPctColumn(ci))  pctSet.add(cn);  } catch (Exception ignored) {}
							}
						}
					}
					catch (Exception ignored) {}
				}

				// Intersect with actual returned columns
				for (String col : result.columns)
				{
					if (diffSet.contains(col)) diffColumns.add(col);
					if (pctSet.contains(col))  pctColumns.add(col);
				}

				// --- Primary Key columns (used by the UI to show PK values in the row tooltip) ---
				Set<String> pkSet = new HashSet<>();
				if (cmMeta.getPk() != null)
					for (String p : cmMeta.getPk()) pkSet.add(p);
				for (String col : result.columns)
					if (pkSet.contains(col)) pkColumns.add(col);

				// --- Explicit sticky columns (e.g. CmErrorLog timestamp column across DBMS vendors) ---
				List<String> cmSticky = cmMeta.getStickyColumns();
				if (cmSticky != null && !cmSticky.isEmpty())
				{
					Set<String> stickySetLc = new HashSet<>();
					for (String sc : cmSticky)
						if (sc != null) stickySetLc.add(sc.toLowerCase());
					for (String col : result.columns)
						if (col != null && stickySetLc.contains(col.toLowerCase()))
							stickyColumns.add(col);
				}

				// --- PK rewrite: raw PK column -> friendlier column already present in the
				// row (e.g. DBID -> DBName), so the UI can show readable names in the tooltip
				// and sticky DisplayPK columns.
				Map<String, String> rewriteCols = null;
				try { rewriteCols = cmMeta.resolvePkRewriteColumns(result.columns); } catch (Exception ignored) {}
				if (rewriteCols != null)
				{
					Set<String> colSet = new HashSet<>(result.columns);
					for (Map.Entry<String, String> e : rewriteCols.entrySet())
						if (pkSet.contains(e.getKey()) && colSet.contains(e.getValue()))
							pkRewrite.put(e.getKey(), e.getValue());
				}

				// --- Tooltips ---
				for (String col : result.columns)
				{
					String tt = null;
					try { tt = cmMeta.getToolTipTextOnTableColumnHeader(col); } catch (Exception ignored) {}
					if (tt == null || tt.trim().isEmpty())
					{
						try { tt = cmMeta.getLocalToolTipTextOnTableColumnHeader(col); } catch (Exception ignored) {}
					}
					tooltips.add(tt);
				}

				// --- Descriptors ---
				description            = cmMeta.getDescription();
				chartDescriptors       = cmMeta.getChartDescriptors();
				highlighterDescriptors = cmMeta.getHighlighterDescriptors();

				// --- Preferred column order ---
				LinkedHashMap<String, ColumnHeaderPropsEntry> prefCols = cmMeta.getPreferredColumnProps();
				if (prefCols != null && !prefCols.isEmpty())
				{
					preferredColumnOrder = new ArrayList<>();
					for (ColumnHeaderPropsEntry e : prefCols.values())
					{
						Map<String, Object> entry = new LinkedHashMap<>();
						entry.put("columnName", e.getColumnName());
						entry.put("viewPos",    e.getViewPos());
						entry.put("visible",    e.isVisible());
						preferredColumnOrder.add(entry);
					}
				}
			}
		}
		// Pad tooltips so it is always parallel to columns
		while (tooltips.size() < result.columns.size()) tooltips.add(null);

		// Build and send response
		ObjectMapper om = new ObjectMapper();
		Map<String, Object> response = new LinkedHashMap<>();
		response.put("cmName",       cmName);
		response.put("type",         typeParam);
		response.put("resolvedTime", result.resolvedTime.toString());
		response.put("rowCount",     result.rows.size());
		response.put("columns",      result.columns);
		response.put("rows",         result.rows);
		response.put("diffColumns",  diffColumns);
		response.put("pctColumns",   pctColumns);
		response.put("pkColumns",    pkColumns);
		response.put("pkRewrite",    pkRewrite);
		if (!stickyColumns.isEmpty()) response.put("stickyColumns", stickyColumns);
		response.put("isNumeric",    result.isNumeric);
		response.put("tooltips",     tooltips);
		if (description            != null) response.put("description",            description);
		if (chartDescriptors       != null) response.put("chartDescriptors",       chartDescriptors);
		if (highlighterDescriptors != null) response.put("highlighterDescriptors", highlighterDescriptors);
		if (preferredColumnOrder   != null) response.put("preferredColumnOrder",   preferredColumnOrder);

		resp.setContentType(APPLICATION_JSON);
		resp.setCharacterEncoding("UTF-8");
		om.writeValue(resp.getOutputStream(), response);
	}
}

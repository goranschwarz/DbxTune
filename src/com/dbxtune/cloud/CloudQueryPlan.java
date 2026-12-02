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
package com.dbxtune.cloud;

import java.time.Instant;

import com.dbxtune.utils.StringUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Immutable execution plan retrieved from a Cloud provider telemetry API
 * (for example GCP Cloud SQL Query Insights via Cloud Trace v1).
 */
public class CloudQueryPlan
{
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final String  _queryId;
	private final String  _queryHash;
	private final String  _normalizedSql;
	private final String  _planText;
	private final String  _source;
	private final String  _traceId;
	private final Instant _capturedAt;
	private final double  _executionTimeMs;

	public CloudQueryPlan(
			String  queryId,
			String  queryHash,
			String  normalizedSql,
			String  planText,
			String  source,
			String  traceId,
			Instant capturedAt,
			double  executionTimeMs)
	{
		_queryId         = queryId       != null ? queryId.trim()       : "";
		_queryHash       = queryHash     != null ? queryHash.trim()     : "";
		_normalizedSql   = normalizedSql != null ? normalizedSql.trim() : "";
		_planText        = planText      != null ? planText             : "";
		_source          = StringUtil.hasValue(source) ? source.trim()  : "CloudQueryInsights";
		_traceId         = traceId       != null ? traceId.trim()       : "";
		_capturedAt      = capturedAt;
		_executionTimeMs = executionTimeMs;
	}

	/** Explicit PostgreSQL signed int64 query_id if present in the cloud payload (may be empty if only queryHash/SQL was present). */
	public String  getQueryId()         { return _queryId; }

	/** Raw provider query hash (for example 16-char hex or decimal query_hash from Cloud SQL Query Insights). */
	public String  getQueryHash()       { return _queryHash; }

	/** Normalized SQL text associated with this execution plan, if available. */
	public String  getNormalizedSql()   { return _normalizedSql; }

	/** Stitched execution plan payload (PostgreSQL EXPLAIN FORMAT JSON object compatible with PEV2). */
	public String  getPlanText()        { return _planText; }

	/** Short source label stored in MonDdlStorage.source (for example "GcpQueryInsights"). */
	public String  getSource()          { return _source; }

	/** Provider trace or sample identifier for diagnostics. */
	public String  getTraceId()         { return _traceId; }

	/** Timestamp when the execution plan sample was captured, or null if unknown. */
	public Instant getCapturedAt()      { return _capturedAt; }

	/** Total execution time in milliseconds, or negative if unknown. */
	public double  getExecutionTimeMs() { return _executionTimeMs; }

	/**
	 * Return a copy of this plan with {@code queryId} (and optional {@code sqlFallback}) attached
	 * and stamped into the JSON plan's {@code "Query Identifier"} / {@code "Query Text"} fields
	 * if they were missing, so PEV2 and {@code dbxShowplan.js} display them cleanly.
	 */
	public CloudQueryPlan withResolvedMetadata(String resolvedQueryId, String sqlFallback)
	{
		String finalQueryId = StringUtil.hasValue(resolvedQueryId) ? resolvedQueryId.trim() : _queryId;
		String finalSql     = StringUtil.hasValue(_normalizedSql)  ? _normalizedSql         : (sqlFallback != null ? sqlFallback.trim() : "");
		String updatedPlan  = injectJsonMetadata(_planText, finalQueryId, finalSql);

		return new CloudQueryPlan(finalQueryId, _queryHash, finalSql, updatedPlan, _source, _traceId, _capturedAt, _executionTimeMs);
	}

	private static String injectJsonMetadata(String planText, String queryId, String sqlText)
	{
		if (StringUtil.isNullOrBlank(planText))
			return planText;

		String trimmed = planText.trim();
		if (!trimmed.startsWith("{"))
			return planText;

		try
		{
			JsonNode root = MAPPER.readTree(trimmed);
			if (!root.isObject())
				return planText;

			ObjectNode obj = (ObjectNode) root;
			boolean changed = false;

			if (StringUtil.hasValue(queryId) && !obj.has("Query Identifier"))
			{
				try
				{
					obj.put("Query Identifier", Long.parseLong(queryId));
				}
				catch (NumberFormatException nfe)
				{
					obj.put("Query Identifier", queryId);
				}
				changed = true;
			}
			if (StringUtil.hasValue(sqlText) && !obj.has("Query Text"))
			{
				obj.put("Query Text", sqlText);
				changed = true;
			}

			if (!changed)
				return planText;

			return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(obj);
		}
		catch (Exception ignore)
		{
			return planText;
		}
	}

	@Override
	public String toString()
	{
		return "CloudQueryPlan[source=" + _source
			+ ", queryId=" + _queryId
			+ ", queryHash=" + _queryHash
			+ ", traceId=" + _traceId
			+ ", execMs=" + _executionTimeMs
			+ ", planLen=" + _planText.length()
			+ "]";
	}
}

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

import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Vendor-agnostic contract for fetching sampled execution plans from a managed Cloud DBMS telemetry API
 * (for example GCP Cloud SQL Query Insights via Cloud Trace v1, and in the future AWS RDS Performance Insights
 * or Azure Query Performance Insight).
 * <p>
 * Designed around batched time-window pulls rather than per-{@code query_id} HTTP calls so collectors stay
 * well within Cloud API rate limits and never stall CM sample loops.
 */
public interface CloudQueryPlanProvider
{
	/** Short source identifier stored in {@code MonDdlStorage.source} (for example {@code "GcpQueryInsights"}). */
	String getSourceName();

	/**
	 * Returns {@code true} when the provider is configured and eligible for polling (for example valid project/instance
	 * and not permanently disabled after an HTTP 403 SERVICE_DISABLED / PERMISSION_DENIED response).
	 */
	boolean isAvailable();

	/**
	 * Fetch sampled execution plans captured in {@code [since, until]} in a batched API call.
	 *
	 * @param since inclusive start of the poll window (UTC)
	 * @param until inclusive end of the poll window (UTC)
	 * @return list of parsed execution plans (never {@code null})
	 * @throws IOException on transport or authentication error
	 */
	List<CloudQueryPlan> fetchRecentPlans(Instant since, Instant until) throws IOException;

	/**
	 * The provider's own ids of the statement with this SQL text, seen in {@code [since, until]} (for the Top SQL Explorer, on the fly).
	 * <p>
	 * The provider has its own statement id (GCP Query Insights: {@code query_hash}, "Query ID" in the GCP Console),
	 * NOT the {@code queryid} of pg_stat_statements, so a statement is found by its normalized SQL text.
	 *
	 * @param dbname prefer the ids seen in this database (null or blank = any database)
	 * @return the ids (never {@code null}); empty if not found or not supported
	 * @throws IOException on transport or authentication error
	 */
	default List<String> findQueryIdsBySql(String sqlText, String dbname, Instant since, Instant until) throws IOException
	{
		return Collections.emptyList();
	}

	/**
	 * Fetch the sampled execution plans of ONE statement in {@code [since, until]}, by the provider's own id
	 * (from {@link #findQueryIdsBySql}).
	 *
	 * @param maxSamples stop after this many plans
	 * @return the plans, in no particular order (never {@code null}); empty if not supported
	 * @throws IOException on transport or authentication error
	 */
	default List<CloudQueryPlan> fetchPlansForQueryId(String cloudQueryId, Instant since, Instant until, int maxSamples) throws IOException
	{
		return Collections.emptyList();
	}

	/** How far back the provider keeps sampled plans (for example 30 days for GCP Cloud Trace), or {@code null} if unknown. */
	default java.time.Duration getRetention()
	{
		return null;
	}

	/**
	 * Optional correlation bridge returning {@code query_hash -> normalized_sql} observed in the same time window
	 * (for example from Cloud Monitoring {@code database/postgresql/insights/perquery/execution_time}),
	 * used when trace spans carry {@code query_hash} without embedding the SQL text.
	 */
	default Map<String, String> fetchRecentQueryHashToSqlMap(Instant since, Instant until)
	{
		return Collections.emptyMap();
	}
}

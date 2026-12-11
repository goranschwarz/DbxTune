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
package com.dbxtune.cache;

import java.lang.invoke.MethodHandles;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dbxtune.CounterController;
import com.dbxtune.cloud.CloudQueryPlan;
import com.dbxtune.cloud.CloudQueryPlanProvider;
import com.dbxtune.cloud.GcpTracePlanStitcher;
import com.dbxtune.hostmon.HostMonitorConnection;
import com.dbxtune.hostmon.HostMonitorConnectionCloud;
import com.dbxtune.pcs.PersistentCounterHandler;
import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.showplan.postgres.PgPlanShape;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.ConnectionProvider;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Level;

/**
 * PostgreSQL execution-plan cache implementing a 3-tier lookup pipeline:
 * <ol>
 *   <li><b>L1 ({@link ExecPlanCache} RAM):</b> O(1) in-memory map populated by {@code CmErrorLog} ({@code auto_explain}),
 *       L2 reloads, and L3 cloud polls. Can be purged by {@link #lowOnMemoryHandler()} / {@link #outOfMemoryHandler()}.</li>
 *   <li><b>L2 ({@code MonDdlStorage} in PCS H2/JDBC):</b> Gated by an O(1) in-memory {@code isDdlDetailsStored} check
 *       (0 SQL on miss); transparently reloads plans evicted from RAM or present from earlier today after a collector
 *       restart without re-calling the Cloud API.</li>
 *   <li><b>L3 (Cloud Provider API, e.g. GCP Cloud SQL Query Insights via Cloud Trace):</b> Non-blocking, rate-limited
 *       batched pull on a single background daemon thread. Every matched plan is stored in <b>both</b>
 *       {@code MonDdlStorage} and L1 {@link ExecPlanCache}.</li>
 * </ol>
 */
public class ExecPlanCachePostgres
extends ExecPlanCache
{
	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(level = Level.ADVANCED, desc = "Postgres plan cache: when a query_id is not in memory (for example after a low-memory purge or restart), try to reload the plan from MonDdlStorage.")
	public static final String  PROPKEY_monDdlStorage_lookupEnabled      = "ExecPlanCachePostgres.monDdlStorage.lookup.enabled";
	public static final boolean DEFAULT_monDdlStorage_lookupEnabled      = true;

	@PropDoc(level = Level.ADVANCED, desc = "Postgres plan cache: when a query_id is missing from both memory and MonDdlStorage, fetch sampled execution plans asynchronously from the configured Cloud provider API (for example GCP Cloud SQL Query Insights / Cloud Trace).")
	public static final String  PROPKEY_cloudPlanLookup_enabled          = "ExecPlanCachePostgres.cloudPlanLookup.enabled";
	public static final boolean DEFAULT_cloudPlanLookup_enabled          = true;

	@PropDoc(level = Level.ADVANCED, unit = "seconds", desc = "Postgres plan cache: minimum seconds between batched Cloud API plan polls.")
	public static final String  PROPKEY_cloudPlanLookup_pollIntervalSec  = "ExecPlanCachePostgres.cloudPlanLookup.pollIntervalSec";
	public static final int     DEFAULT_cloudPlanLookup_pollIntervalSec  = 60;

	@PropDoc(level = Level.ADVANCED, unit = "seconds", desc = "Postgres plan cache: lookback window used on the very first batched Cloud API plan poll.")
	public static final String  PROPKEY_cloudPlanLookup_initialLookbackSec = "ExecPlanCachePostgres.cloudPlanLookup.initialLookbackSec";
	public static final int     DEFAULT_cloudPlanLookup_initialLookbackSec = 900;

	@PropDoc(level = Level.ADVANCED, unit = "seconds", desc = "Postgres plan cache: how long to suppress repeated Cloud API lookups for a query_id that had no sampled plan in the latest batch.")
	public static final String  PROPKEY_cloudPlanLookup_negativeCacheTtlSec = "ExecPlanCachePostgres.cloudPlanLookup.negativeCacheTtlSec";
	public static final int     DEFAULT_cloudPlanLookup_negativeCacheTtlSec = 300;

	@PropDoc(level = Level.ADVANCED, desc = "Postgres plan cache: max number of different plan shapes stored in MonDdlStorage per query_id and day (the first plan as 'queryId', each other shape as 'queryId_shapeHash'). Protects against a statement whose plan keeps changing (or one plan per partition).")
	public static final String  PROPKEY_planShapes_maxPerQueryId = "ExecPlanCachePostgres.planShapes.maxPerQueryId";
	public static final int     DEFAULT_planShapes_maxPerQueryId = 50;

	/** Prefix used when re-persisting an L1 cached plan after a midnight H2 PCS database rollover. */
	public static final String SOURCE_EXEC_PLAN_CACHE = "ExecPlanCache";

	/** Overlap applied to incremental Cloud Trace poll windows to tolerate ingestion lag. */
	private static final long POLL_OVERLAP_SEC = 30L;

	/** Hard upper bounds for auxiliary maps so memory usage stays strictly bounded. */
	private static final int MAX_SQL_HINT_ENTRIES    = 2000;
	private static final int MAX_STAGED_PLAN_ENTRIES = 500;
	private static final int MAX_NEGATIVE_ENTRIES    = 4000;
	private static final int MAX_SHAPE_ENTRIES       = 4000;

	/**
	 * Lightweight bridge to PCS {@code MonDdlStorage} (defaulting to {@link PersistentCounterHandler#getInstance()},
	 * injectable for self-contained unit tests).
	 */
	public interface DdlStorageBridge
	{
		boolean isPlanStored(String queryId);
		String  readPlan(String queryId);
		void    storePlan(String queryId, String source, String planText);
	}

	private static final DdlStorageBridge DEFAULT_DDL_BRIDGE = new DdlStorageBridge()
	{
		@Override
		public boolean isPlanStored(String queryId)
		{
			if (!PersistentCounterHandler.hasInstance())
				return false;
			return PersistentCounterHandler.getInstance().isDdlDetailsStoredInJdbc(PersistentCounterHandler.STATEMENT_CACHE_NAME, queryId);
		}

		@Override
		public String readPlan(String queryId)
		{
			if (!PersistentCounterHandler.hasInstance())
				return null;
			return PersistentCounterHandler.getInstance().getDdlDetailsExtraInfoText(PersistentCounterHandler.STATEMENT_CACHE_NAME, queryId);
		}

		@Override
		public void storePlan(String queryId, String source, String planText)
		{
			if (!PersistentCounterHandler.hasInstance())
				return;
			String srcPrefix = StringUtil.hasValue(source) ? source.trim() : SOURCE_EXEC_PLAN_CACHE;
			PersistentCounterHandler.getInstance().addDdl(PersistentCounterHandler.STATEMENT_CACHE_NAME, queryId, srcPrefix + "|" + planText);
		}
	};

	private volatile DdlStorageBridge                 _ddlStorage            = DEFAULT_DDL_BRIDGE;
	private volatile Supplier<CloudQueryPlanProvider> _cloudProviderSupplier = ExecPlanCachePostgres::resolveDefaultCloudProvider;

	/** Bounded hint maps (queryId <-> SQL) populated by CmPgStatements / CmActiveStatements. */
	private final ConcurrentHashMap<String, String> _queryIdToRawSql  = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, String> _normSqlToQueryId = new ConcurrentHashMap<>();

	/** Bounded staging cache for recent cloud plans whose PostgreSQL query_id has not been requested yet. */
	private final ConcurrentHashMap<String, CloudQueryPlan> _stagedPlansByHash    = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, CloudQueryPlan> _stagedPlansByNormSql = new ConcurrentHashMap<>();

	/** Pending query_ids waiting for the next batched cloud poll, plus negative-cache expiration timestamps. */
	private final Set<String>                     _pendingQueryIds     = ConcurrentHashMap.newKeySet();
	private final ConcurrentHashMap<String, Long> _negativeCacheUntil  = new ConcurrentHashMap<>();

	/** Plan shapes stored in MonDdlStorage per query_id today (see storePlanPerShape), and the query_ids that hit the cap. */
	private final ConcurrentHashMap<String, Set<String>> _storedShapes = new ConcurrentHashMap<>();
	private final Set<String>                             _shapeCapHit  = ConcurrentHashMap.newKeySet();
	private volatile LocalDate                            _storedShapesDay = null;

	private final AtomicBoolean _pollInFlight = new AtomicBoolean(false);
	private final AtomicBoolean _closed       = new AtomicBoolean(false);

	private volatile long    _lastPollEndMs         = 0L;
	private volatile Instant _lastPollWindowEnd     = null;
	private volatile int     _consecutivePollErrors = 0;

	private volatile ExecutorService _cloudPollExecutor;

	// Lightweight diagnostics counters
	private final AtomicLong _statL2DdlHits          = new AtomicLong(0);
	private final AtomicLong _statStagingHits        = new AtomicLong(0);
	private final AtomicLong _statL3CloudPolls       = new AtomicLong(0);
	private final AtomicLong _statL3CloudPlansStored = new AtomicLong(0);
	private final AtomicLong _statRolloverRepersists = new AtomicLong(0);
	private final AtomicLong _statNewShapesStored    = new AtomicLong(0);

	public ExecPlanCachePostgres(ConnectionProvider connProvider)
	{
		super(connProvider);
	}

	/** Inject a custom {@link DdlStorageBridge} (for unit tests). */
	public void setDdlStorageBridge(DdlStorageBridge bridge)
	{
		_ddlStorage = (bridge != null) ? bridge : DEFAULT_DDL_BRIDGE;
	}

	/** Inject a specific {@link CloudQueryPlanProvider} (or {@code null} to restore automatic HostMon discovery). */
	public void setCloudQueryPlanProvider(CloudQueryPlanProvider provider)
	{
		if (provider == null)
			_cloudProviderSupplier = ExecPlanCachePostgres::resolveDefaultCloudProvider;
		else
			_cloudProviderSupplier = () -> provider;
	}

	/** The Cloud plan provider of this collector (GCP Query Insights), or null when the host monitor is not a cloud one */
	public static CloudQueryPlanProvider resolveDefaultCloudProvider()
	{
		if (!CounterController.hasInstance())
			return null;
		HostMonitorConnection hm = CounterController.getInstance().getHostMonConnection();
		if (hm instanceof HostMonitorConnectionCloud)
			return ((HostMonitorConnectionCloud) hm).getQueryPlanProvider();
		return null;
	}

	@Override
	protected boolean needsDbmsConnection()
	{
		// Postgres plan lookups read local MonDdlStorage and/or Cloud HTTP APIs -- never need an extra PG JDBC connection
		return false;
	}

	/**
	 * Register a known {@code (queryId, sqlText)} pair (for example from {@code CmPgStatements} or
	 * {@code CmActiveStatements}) so Cloud Query Insights plans can be correlated by normalized SQL text
	 * if the cloud {@code query_hash} does not directly match PostgreSQL's {@code queryid}, and so stitched
	 * plans carry SQL text even when a trace omits it.
	 */
	public void registerQueryText(String queryId, String sqlText)
	{
		if (StringUtil.isNullOrBlank(queryId) || "0".equals(queryId.trim()) || StringUtil.isNullOrBlank(sqlText))
			return;

		String qid = queryId.trim();
		if (_queryIdToRawSql.size() >= MAX_SQL_HINT_ENTRIES && !_queryIdToRawSql.containsKey(qid))
		{
			_queryIdToRawSql.clear();
			_normSqlToQueryId.clear();
		}
		_queryIdToRawSql.put(qid, sqlText);

		String norm = GcpTracePlanStitcher.normalizeSqlForMatching(sqlText);
		if (StringUtil.hasValue(norm))
			_normSqlToQueryId.put(norm, qid);
	}

	/**
	 * Proactively request a plan lookup (L1 -> L2 -> async L3) for a top statement (for example from
	 * {@code CmPgStatements}) without blocking the caller. Registers {@code sqlText} for fallback correlation.
	 */
	public void ensurePlanAsync(String queryId, String sqlText)
	{
		if (StringUtil.isNullOrBlank(queryId) || "0".equals(queryId.trim()))
			return;

		String qid = queryId.trim();
		if (StringUtil.hasValue(sqlText))
			registerQueryText(qid, sqlText);

		// L1 hit? (also handles midnight rollover re-persist if needed)
		if (isPlanCached(qid))
		{
			// Trigger L1 rollover re-persist check via getPlan only if MonDdlStorage doesn't have it yet
			if (!_ddlStorage.isPlanStored(qid))
				getPlan(qid);

			// Keep polling on the poll interval: a later sample may be a plan of another shape
			triggerCloudPollIfDue();
			return;
		}

		// L2 already stored in MonDdlStorage? The on-demand L2 reload serves it; keep polling for other plan shapes
		if (_ddlStorage.isPlanStored(qid))
		{
			triggerCloudPollIfDue();
			return;
		}

		// Check staging cache first (may already be fetched from an earlier cloud batch)
		String staged = promoteStagedPlan(qid);
		if (StringUtil.hasValue(staged))
		{
			setPlan(qid, staged);
			return;
		}

		// Otherwise enqueue for the next async batched cloud poll
		enqueueCloudLookupIfEligible(qid);
	}

	@Override
	protected void onCacheHit(String planName, int planId, String xmlText)
	{
		if (StringUtil.isNullOrBlank(planName) || StringUtil.isNullOrBlank(xmlText))
			return;

		// Midnight H2 rollover guard: O(1) check. If today's fresh MonDdlStorage does not yet have this plan,
		// persist it so Top SQL Explorer and today's Daily Summary Report have it.
		try
		{
			if (!_ddlStorage.isPlanStored(planName))
			{
				String src = detectSourceFromPlan(xmlText);
				_ddlStorage.storePlan(planName, src, xmlText);
				_statRolloverRepersists.incrementAndGet();
			}
		}
		catch (Throwable t)
		{
			_logger.debug("onCacheHit(): rollover re-persist check skipped for queryId='" + planName + "': " + t.getMessage());
		}
	}

	@Override
	protected String getPlan(DbxConnection conn, String planName, int planId)
	{
		if (StringUtil.isNullOrBlank(planName) || "0".equals(planName.trim()))
			return null;

		String queryId = planName.trim();

		// -----------------------------------------------------------------
		// L2: Try MonDdlStorage (recovers after lowOnMemory/OOM purge or restart)
		// -----------------------------------------------------------------
		boolean l2Enabled = Configuration.getCombinedConfiguration().getBooleanProperty(propKey(PROPKEY_monDdlStorage_lookupEnabled), DEFAULT_monDdlStorage_lookupEnabled);
		if (l2Enabled)
		{
			try
			{
				if (_ddlStorage.isPlanStored(queryId))
				{
					String storedPlan = _ddlStorage.readPlan(queryId);
					if (StringUtil.hasValue(storedPlan))
					{
						_statL2DdlHits.incrementAndGet();
						return storedPlan;
					}
				}
			}
			catch (Throwable t)
			{
				_logger.debug("getPlan(): L2 MonDdlStorage lookup failed for queryId='" + queryId + "': " + t.getMessage());
			}
		}

		// -----------------------------------------------------------------
		// L2.5: Check bounded staging cache from an earlier Cloud batch poll
		// -----------------------------------------------------------------
		String staged = promoteStagedPlan(queryId);
		if (StringUtil.hasValue(staged))
			return staged;

		// -----------------------------------------------------------------
		// L3: Enqueue non-blocking async batched lookup via Cloud provider API
		// -----------------------------------------------------------------
		enqueueCloudLookupIfEligible(queryId);
		return null;
	}

	@Override
	protected void getPlanBulk(DbxConnection conn, List<String> list)
	{
		if (list == null || list.isEmpty())
			return;
		for (String queryId : list)
			ensurePlanAsync(queryId, null);
	}

	/**
	 * Execute one batched Cloud API poll synchronously (used by the background daemon worker and directly by unit tests).
	 *
	 * @param forceIgnoreCooldown if {@code true}, skips the {@code pollIntervalSec} cooldown check (useful in tests)
	 * @return number of plans stored into {@code MonDdlStorage} + L1 {@code ExecPlanCache} during this poll
	 */
	public int runCloudPlanPollNow(boolean forceIgnoreCooldown)
	{
		if (_closed.get())
			return 0;

		Configuration conf = Configuration.getCombinedConfiguration();
		if (!conf.getBooleanProperty(propKey(PROPKEY_cloudPlanLookup_enabled), DEFAULT_cloudPlanLookup_enabled))
			return 0;

		CloudQueryPlanProvider provider = getCloudProviderSafe();
		if (provider == null || !provider.isAvailable())
			return 0;

		long nowMs = System.currentTimeMillis();
		int pollIntervalSec = Math.max(10, conf.getIntProperty(propKey(PROPKEY_cloudPlanLookup_pollIntervalSec), DEFAULT_cloudPlanLookup_pollIntervalSec));
		long effectiveCooldownMs = pollIntervalSec * 1000L * Math.min(8, 1 << Math.min(3, _consecutivePollErrors));

		if (!forceIgnoreCooldown && _lastPollEndMs > 0 && (nowMs - _lastPollEndMs) < effectiveCooldownMs)
			return 0;

		if (!_pollInFlight.compareAndSet(false, true))
			return 0;

		int storedCount = 0;
		try
		{
			Instant until = Instant.now();
			Instant since;
			if (_lastPollWindowEnd == null)
			{
				int lookbackSec = Math.max(60, conf.getIntProperty(propKey(PROPKEY_cloudPlanLookup_initialLookbackSec), DEFAULT_cloudPlanLookup_initialLookbackSec));
				since = until.minusSeconds(lookbackSec);
			}
			else
			{
				since = _lastPollWindowEnd.minusSeconds(POLL_OVERLAP_SEC);
				if (!since.isBefore(until))
					since = until.minusSeconds(POLL_OVERLAP_SEC);
			}

			// Snapshot the pending query_ids before polling
			Set<String> pendingSnapshot = new HashSet<>(_pendingQueryIds);
			// Also include all known query_ids from _queryIdToRawSql for hash correlation
			Set<String> allKnownQueryIds = new HashSet<>(pendingSnapshot);
			allKnownQueryIds.addAll(_queryIdToRawSql.keySet());

			Map<String, String> hashKeyToKnownQueryId = buildHashLookupIndex(allKnownQueryIds);

			_statL3CloudPolls.incrementAndGet();
			List<CloudQueryPlan> fetched = provider.fetchRecentPlans(since, until);
			_consecutivePollErrors = 0;
			_lastPollWindowEnd = until;

			if (fetched != null && !fetched.isEmpty())
			{
				// Prefer the slowest (most complete / informative) sample when multiple traces exist for the same query
				fetched.sort((a, b) -> Double.compare(b.getExecutionTimeMs(), a.getExecutionTimeMs()));

				// Check if any plan needs Monitoring's query_hash -> querystring bridge
				Map<String, String> hashToSqlBridge = null;
				boolean needsBridge = false;
				for (CloudQueryPlan p : fetched)
				{
					if (StringUtil.isNullOrBlank(p.getQueryId())
						&& StringUtil.isNullOrBlank(p.getNormalizedSql())
						&& StringUtil.hasValue(p.getQueryHash()))
					{
						String canonHash = GcpTracePlanStitcher.canonicalizeQueryHash(p.getQueryHash());
						if (!hashKeyToKnownQueryId.containsKey(canonHash))
						{
							needsBridge = true;
							break;
						}
					}
				}
				if (needsBridge)
				{
					hashToSqlBridge = provider.fetchRecentQueryHashToSqlMap(since, until);
				}

				for (CloudQueryPlan p : fetched)
				{
					String planSql = p.getNormalizedSql();
					if (StringUtil.isNullOrBlank(planSql) && hashToSqlBridge != null && StringUtil.hasValue(p.getQueryHash()))
					{
						String bridged = hashToSqlBridge.get(GcpTracePlanStitcher.canonicalizeQueryHash(p.getQueryHash()));
						if (StringUtil.hasValue(bridged))
							planSql = bridged;
					}

					String resolvedQueryId = resolveQueryIdForPlan(p, planSql, hashKeyToKnownQueryId);
					if (StringUtil.hasValue(resolvedQueryId))
					{
						if (storeResolvedPlan(resolvedQueryId, p, planSql))
							storedCount++;
						pendingSnapshot.remove(resolvedQueryId);
						_pendingQueryIds.remove(resolvedQueryId);
						_negativeCacheUntil.remove(resolvedQueryId);
					}
					else
					{
						// Stage for future query_id arrivals (without polluting MonDdlStorage with unverified keys)
						CloudQueryPlan enriched = StringUtil.hasValue(planSql) && StringUtil.isNullOrBlank(p.getNormalizedSql())
							? p.withResolvedMetadata("", planSql)
							: p;
						stageUnmatchedPlan(enriched);
					}
				}
			}

			// Mark remaining pending query_ids that were not found in this batch in the negative cache
			int negTtlSec = Math.max(30, conf.getIntProperty(propKey(PROPKEY_cloudPlanLookup_negativeCacheTtlSec), DEFAULT_cloudPlanLookup_negativeCacheTtlSec));
			long negUntil = System.currentTimeMillis() + (negTtlSec * 1000L);
			if (_negativeCacheUntil.size() >= MAX_NEGATIVE_ENTRIES)
				_negativeCacheUntil.clear();
			for (String missedQid : pendingSnapshot)
			{
				_pendingQueryIds.remove(missedQid);
				_negativeCacheUntil.put(missedQid, negUntil);
			}

			if (storedCount > 0)
			{
				_logger.info("ExecPlanCachePostgres: stored " + storedCount + " execution plan(s) from "
					+ provider.getSourceName() + " into MonDdlStorage and ExecPlanCache.");
			}
		}
		catch (Exception ex)
		{
			_consecutivePollErrors++;
			_logger.warn("ExecPlanCachePostgres: batched Cloud plan poll failed (attempt #" + _consecutivePollErrors + "): " + ex.getMessage());
		}
		finally
		{
			_lastPollEndMs = System.currentTimeMillis();
			_pollInFlight.set(false);
		}
		return storedCount;
	}

	private void enqueueCloudLookupIfEligible(String queryId)
	{
		if (_closed.get())
			return;

		Configuration conf = Configuration.getCombinedConfiguration();
		if (!conf.getBooleanProperty(propKey(PROPKEY_cloudPlanLookup_enabled), DEFAULT_cloudPlanLookup_enabled))
			return;

		CloudQueryPlanProvider provider = getCloudProviderSafe();
		if (provider == null || !provider.isAvailable())
			return;

		long now = System.currentTimeMillis();
		Long negUntil = _negativeCacheUntil.get(queryId);
		if (negUntil != null && now < negUntil.longValue())
			return;

		_pendingQueryIds.add(queryId);
		triggerCloudPollIfDue();
	}

	/**
	 * Start a batched Cloud poll in the background if the poll interval has passed.
	 * Also called for query_ids that already have a plan: each poll can bring a plan of a new shape (see storePlanPerShape).
	 */
	private void triggerCloudPollIfDue()
	{
		if (_closed.get())
			return;

		Configuration conf = Configuration.getCombinedConfiguration();
		if (!conf.getBooleanProperty(propKey(PROPKEY_cloudPlanLookup_enabled), DEFAULT_cloudPlanLookup_enabled))
			return;

		CloudQueryPlanProvider provider = getCloudProviderSafe();
		if (provider == null || !provider.isAvailable())
			return;

		long now = System.currentTimeMillis();
		int pollIntervalSec = Math.max(10, conf.getIntProperty(propKey(PROPKEY_cloudPlanLookup_pollIntervalSec), DEFAULT_cloudPlanLookup_pollIntervalSec));
		long effectiveCooldownMs = pollIntervalSec * 1000L * Math.min(8, 1 << Math.min(3, _consecutivePollErrors));
		if (_lastPollEndMs > 0 && (now - _lastPollEndMs) < effectiveCooldownMs)
			return;

		if (_pollInFlight.get())
			return;

		ExecutorService exec = getOrCreateCloudPollExecutor();
		if (exec != null && !exec.isShutdown())
		{
			exec.submit(() -> runCloudPlanPollNow(false));
		}
	}

	private String promoteStagedPlan(String queryId)
	{
		CloudQueryPlan matched = null;

		// 1. Try matching by canonical signed/unsigned/hex hash keys
		for (String key : GcpTracePlanStitcher.canonicalLookupKeysForPgQueryId(queryId))
		{
			matched = _stagedPlansByHash.remove(key);
			if (matched != null)
				break;
		}

		// 2. Fallback: try matching by normalized SQL text (exact or prefix-aware for 1024-byte truncated normalized_query)
		String rawSql = _queryIdToRawSql.get(queryId);
		if (matched == null && StringUtil.hasValue(rawSql))
		{
			String normSql = GcpTracePlanStitcher.normalizeSqlForMatching(rawSql);
			if (StringUtil.hasValue(normSql))
			{
				matched = _stagedPlansByNormSql.remove(normSql);
				if (matched == null)
				{
					for (Map.Entry<String, CloudQueryPlan> e : _stagedPlansByNormSql.entrySet())
					{
						if (GcpTracePlanStitcher.normalizedSqlMatches(normSql, e.getKey()))
						{
							matched = _stagedPlansByNormSql.remove(e.getKey());
							break;
						}
					}
				}
			}
		}

		if (matched == null)
			return null;

		_statStagingHits.incrementAndGet();
		CloudQueryPlan resolved = matched.withResolvedMetadata(queryId, rawSql);
		try
		{
			storePlanPerShape(queryId, resolved.getSource(), resolved.getPlanText());
		}
		catch (Throwable t)
		{
			_logger.debug("promoteStagedPlan(): MonDdlStorage store skipped for queryId='" + queryId + "': " + t.getMessage());
		}
		_statL3CloudPlansStored.incrementAndGet();
		_pendingQueryIds.remove(queryId);
		_negativeCacheUntil.remove(queryId);
		return resolved.getPlanText();
	}

	/**
	 * Store a plan in MonDdlStorage, one plan per plan shape and query_id:
	 * the first plan as {@code queryId} (as before, so all readers of that key work as today),
	 * each plan of another shape as {@code queryId_<shapeHash>} (the Top SQL Explorer finds both with {@code queryId_%}).
	 * At most {@link #PROPKEY_planShapes_maxPerQueryId} shapes per query_id and day.
	 * <p>
	 * Used by the Cloud plan poll (GCP Query Insights) and by CmErrorLog (auto_explain).
	 *
	 * @return true if the plan was stored (a new query_id or a new shape)
	 */
	public boolean storePlanPerShape(String queryId, String source, String planText)
	{
		if (StringUtil.isNullOrBlank(queryId) || StringUtil.isNullOrBlank(planText))
			return false;

		String qid   = queryId.trim();
		String shape = PgPlanShape.shapeHash(planText);

		// A new day = a new MonDdlStorage (midnight rollover): start over with the shapes
		LocalDate today = LocalDate.now();
		if (!today.equals(_storedShapesDay))
		{
			_storedShapes.clear();
			_shapeCapHit.clear();
			_storedShapesDay = today;
		}

		Set<String> shapes = shapesFor(qid);
		synchronized (shapes)
		{
			// Nothing stored for the query_id today: store it under the plain key
			// (the shapes set covers the plans queued but not yet written: the store is asynchronous)
			if (shapes.isEmpty() && !_ddlStorage.isPlanStored(qid))
			{
				_ddlStorage.storePlan(qid, source, planText);
				if (shape != null)
					shapes.add(shape);
				return true;
			}

			// Not a readable plan: keep the old behaviour (first plan only)
			if (shape == null)
				return false;

			// After a restart: learn the shape of the plan stored under the plain key (1 PK lookup, once per query_id)
			if (shapes.isEmpty())
			{
				String storedShape = PgPlanShape.shapeHash(_ddlStorage.readPlan(qid));
				if (storedShape != null)
					shapes.add(storedShape);
			}
			if (shapes.contains(shape))
				return false;

			String shapeKey = qid + "_" + shape;
			if (_ddlStorage.isPlanStored(shapeKey))
			{
				shapes.add(shape);
				return false;
			}

			int maxShapes = Configuration.getCombinedConfiguration().getIntProperty(propKey(PROPKEY_planShapes_maxPerQueryId), DEFAULT_planShapes_maxPerQueryId);
			if (shapes.size() >= maxShapes)
			{
				if (_shapeCapHit.add(qid))
					_logger.info("ExecPlanCachePostgres: query_id '" + qid + "' has " + shapes.size() + " different plan shapes today; no more are stored for it today (property '" + PROPKEY_planShapes_maxPerQueryId + "' = " + maxShapes + ").");
				return false;
			}

			_ddlStorage.storePlan(shapeKey, source, planText);
			shapes.add(shape);
			_statNewShapesStored.incrementAndGet();
			if (_logger.isDebugEnabled())
				_logger.debug("storePlanPerShape(): new plan shape '" + shape + "' for query_id '" + qid + "' stored as '" + shapeKey + "' (source=" + source + ").");
			return true;
		}
	}

	private Set<String> shapesFor(String queryId)
	{
		if (_storedShapes.size() >= MAX_SHAPE_ENTRIES && !_storedShapes.containsKey(queryId))
			_storedShapes.clear(); // re-learned from MonDdlStorage on the next plan for each query_id
		return _storedShapes.computeIfAbsent(queryId, k -> ConcurrentHashMap.newKeySet());
	}

	private boolean storeResolvedPlan(String queryId, CloudQueryPlan plan, String sqlFallback)
	{
		if (StringUtil.isNullOrBlank(queryId) || plan == null || StringUtil.isNullOrBlank(plan.getPlanText()))
			return false;

		String rawSql = StringUtil.hasValue(sqlFallback) ? sqlFallback : _queryIdToRawSql.get(queryId);
		CloudQueryPlan resolved = plan.withResolvedMetadata(queryId, rawSql);

		// Persist to MonDdlStorage (a new query_id or a new plan shape) AND populate L1 ExecPlanCache
		boolean storedAny = false;
		try
		{
			storedAny = storePlanPerShape(queryId, resolved.getSource(), resolved.getPlanText());
		}
		catch (Throwable t)
		{
			_logger.debug("storeResolvedPlan(): MonDdlStorage store failed for queryId='" + queryId + "': " + t.getMessage());
		}

		// Do not overwrite an existing L1 plan (which may be a richer auto_explain plan)
		if (!isPlanCached(queryId))
		{
			setPlan(queryId, resolved.getPlanText());
			storedAny = true;
		}

		if (storedAny)
			_statL3CloudPlansStored.incrementAndGet();
		return storedAny;
	}

	private String resolveQueryIdForPlan(CloudQueryPlan plan, String effectiveSql, Map<String, String> hashKeyToKnownQueryId)
	{
		// 1. Explicit PostgreSQL signed query_id in the trace payload
		if (StringUtil.hasValue(plan.getQueryId()) && !"0".equals(plan.getQueryId()))
			return plan.getQueryId();

		// 2. Match provider query_hash against all known/pending PostgreSQL query_ids (signed / unsigned / 16-char hex)
		if (StringUtil.hasValue(plan.getQueryHash()))
		{
			String canonHash = GcpTracePlanStitcher.canonicalizeQueryHash(plan.getQueryHash());
			String matchedQid = hashKeyToKnownQueryId.get(canonHash);
			if (StringUtil.hasValue(matchedQid))
				return matchedQid;
		}

		// 3. Fallback: match normalized SQL text against known (queryId -> query) hints from CmPgStatements / CmActiveStatements
		//    (exact match first, then prefix match for Cloud SQL normalized_query truncated at queryStringLength=1024)
		if (StringUtil.hasValue(effectiveSql))
		{
			String normSql = GcpTracePlanStitcher.normalizeSqlForMatching(effectiveSql);
			if (StringUtil.hasValue(normSql))
			{
				String matchedQid = _normSqlToQueryId.get(normSql);
				if (StringUtil.hasValue(matchedQid))
					return matchedQid;

				for (Map.Entry<String, String> e : _normSqlToQueryId.entrySet())
				{
					if (GcpTracePlanStitcher.normalizedSqlMatches(e.getKey(), normSql))
						return e.getValue();
				}
			}
		}

		return null;
	}

	private void stageUnmatchedPlan(CloudQueryPlan plan)
	{
		if (plan == null || StringUtil.isNullOrBlank(plan.getPlanText()))
			return;

		if (StringUtil.hasValue(plan.getQueryHash()))
		{
			if (_stagedPlansByHash.size() >= MAX_STAGED_PLAN_ENTRIES)
				_stagedPlansByHash.clear();
			String canonHash = GcpTracePlanStitcher.canonicalizeQueryHash(plan.getQueryHash());
			if (StringUtil.hasValue(canonHash))
				_stagedPlansByHash.put(canonHash, plan);
		}
		if (StringUtil.hasValue(plan.getNormalizedSql()))
		{
			if (_stagedPlansByNormSql.size() >= MAX_STAGED_PLAN_ENTRIES)
				_stagedPlansByNormSql.clear();
			String normSql = GcpTracePlanStitcher.normalizeSqlForMatching(plan.getNormalizedSql());
			if (StringUtil.hasValue(normSql))
				_stagedPlansByNormSql.put(normSql, plan);
		}
	}

	private static Map<String, String> buildHashLookupIndex(Set<String> queryIds)
	{
		Map<String, String> map = new HashMap<>(queryIds.size() * 3);
		for (String qid : queryIds)
		{
			for (String key : GcpTracePlanStitcher.canonicalLookupKeysForPgQueryId(qid))
				map.putIfAbsent(key, qid);
		}
		return map;
	}

	private static String detectSourceFromPlan(String planText)
	{
		if (planText != null && planText.contains("GCP Cloud SQL Query Insights"))
			return GcpTracePlanStitcher.SOURCE_NAME;
		return SOURCE_EXEC_PLAN_CACHE;
	}

	private CloudQueryPlanProvider getCloudProviderSafe()
	{
		Supplier<CloudQueryPlanProvider> s = _cloudProviderSupplier;
		if (s == null)
			return null;
		try
		{
			return s.get();
		}
		catch (Throwable t)
		{
			_logger.debug("getCloudProviderSafe(): " + t.getMessage());
			return null;
		}
	}

	private synchronized ExecutorService getOrCreateCloudPollExecutor()
	{
		if (_closed.get())
			return null;
		if (_cloudPollExecutor == null || _cloudPollExecutor.isShutdown())
		{
			_cloudPollExecutor = Executors.newSingleThreadExecutor(r -> {
				Thread t = new Thread(r, "ExecPlanCachePostgres-CloudPoll");
				t.setDaemon(true);
				return t;
			});
		}
		return _cloudPollExecutor;
	}

	@Override
	public void lowOnMemoryHandler()
	{
		super.lowOnMemoryHandler();
		// Release auxiliary staging and expired negative-cache entries under memory pressure
		_stagedPlansByHash.clear();
		_stagedPlansByNormSql.clear();
		long now = System.currentTimeMillis();
		_negativeCacheUntil.entrySet().removeIf(e -> now >= e.getValue().longValue());
	}

	@Override
	public void outOfMemoryHandler()
	{
		super.outOfMemoryHandler();
		_stagedPlansByHash.clear();
		_stagedPlansByNormSql.clear();
		_negativeCacheUntil.clear();
		_pendingQueryIds.clear();
		_queryIdToRawSql.clear();
		_normSqlToQueryId.clear();
	}

	@Override
	public void close()
	{
		_closed.set(true);
		ExecutorService exec = _cloudPollExecutor;
		if (exec != null)
		{
			exec.shutdownNow();
			_cloudPollExecutor = null;
		}
		super.close();
	}

	@Override
	public void printStatistics()
	{
		super.printStatistics();
		_logger.info("ExecPlanCachePostgres Extended Statistics: L2DdlHits=" + _statL2DdlHits.get()
			+ ", StagingHits=" + _statStagingHits.get()
			+ ", L3CloudPolls=" + _statL3CloudPolls.get()
			+ ", L3CloudPlansStored=" + _statL3CloudPlansStored.get()
			+ ", RolloverRepersists=" + _statRolloverRepersists.get()
			+ ", NewShapesStored=" + _statNewShapesStored.get()
			+ ", StagedByHash=" + _stagedPlansByHash.size()
			+ ", NegativeCache=" + _negativeCacheUntil.size());
	}

	public long    getStatL2DdlHits()          { return _statL2DdlHits.get(); }
	public long    getStatStagingHits()        { return _statStagingHits.get(); }
	public long    getStatL3CloudPolls()       { return _statL3CloudPolls.get(); }
	public long    getStatL3CloudPlansStored() { return _statL3CloudPlansStored.get(); }
	public long    getStatRolloverRepersists() { return _statRolloverRepersists.get(); }
	public long    getStatNewShapesStored()    { return _statNewShapesStored.get(); }
	public boolean isPollInFlight()            { return _pollInFlight.get(); }
}

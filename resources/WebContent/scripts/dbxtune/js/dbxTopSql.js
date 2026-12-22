/**
 * dbxTopSql.js -- Cross-Vendor Top SQL Explorer ("Top SQL for Last X Hours")
 *
 * Works in two mount modes:
 *   1. Standalone full page (/top-sql.html) -> DbxTopSql.initPage('#tsq-app')
 *   2. Floating panel on graph.html         -> topSqlToggle() / topSqlClose()
 *
 * Talks to /api/cc/mgt/top-sql (ProxyTopSqlServlet -> Collector TopSqlServlet).
 */
var DbxTopSql = (function () {
	'use strict';

	var ANGLES = [
		{
			id: 'share', label: '\u2605 Overview (Max Share)', short: 'Max Share', isTime: false,
			tip: 'Weight-free overview (same concept as Daily Summary Report Top SQL Overview): ranks each statement by its LARGEST percentage share across all metrics (Elapsed, CPU, Wait, Logical IO, Physical IO, Writes, Sorts/Temp, Compilations, Executions). Surfaces queries dominating disk reads, spills, or compiles even if their elapsed time is small.'
		},
		{
			id: 'elapsed', label: 'Elapsed Time', short: 'Elapsed', isTime: true,
			tip: 'Wall-clock execution duration (CPU + Wait/Lock + I/O time) spent in the statement during the selected window.'
		},
		{
			id: 'cpu', label: 'CPU Time', short: 'CPU', isTime: true,
			tip: 'Active CPU / worker time consumed by the statement during the selected window.'
		},
		{
			id: 'wait', label: 'Wait / Lock', short: 'Wait', isTime: true,
			tip: 'Time spent waiting (locks, latches, disk I/O waits, or estimated Elapsed minus CPU when per-statement wait counters are not exposed by the DBMS).'
		},
		{
			id: 'lio', label: 'Logical IO', short: 'Logical IO', isTime: false,
			tip: 'Logical buffer cache reads (pages / shared blocks / buffer gets, or rows examined on MySQL).'
		},
		{
			id: 'pio', label: 'Physical IO', short: 'Phys IO', isTime: false,
			tip: 'Physical disk reads (pages / blocks read from storage outside the buffer cache).'
		},
		{
			id: 'write', label: 'Writes / WAL', short: 'Writes', isTime: false,
			tip: 'Pages dirtied/modified, direct writes, WAL volume, or rows modified by the statement.'
		},
		{
			id: 'sort', label: 'Sorts & Temp', short: 'Sort/Temp', isTime: false,
			tip: 'Sorting and temporary workspace usage (Tempdb spills, temp blocks read/written, worktables, sort overflows, temp disk tables, or plan memory).'
		},
		{
			id: 'compile', label: 'Compilations', short: 'Compiles', isTime: false,
			tip: 'Query compilations, re-optimizations, parse calls, or statement preparation count/time.'
		},
		{
			id: 'execs', label: 'Executions', short: 'Execs', isTime: false,
			tip: 'Total number of executions / calls in the window (useful for spotting chatty N+1 query patterns).'
		},
		{
			id: 'regressed', label: 'Regressed', short: 'Regressed', isTime: true,
			tip: 'Slower per execution than in the Compare period, ranked by the extra time: (avg now - avg then) * executions now. Only statements with enough executions in both periods.'
		},
		{
			id: 'new', label: 'New', short: 'New', isTime: true,
			tip: 'Statements that ran now but not at all in the compare period (a new release, a new report, or SQL that changed its text), ranked by elapsed time.'
		},
		{
			id: 'gone', label: 'Gone', short: 'Gone', isTime: true,
			tip: 'The compare period\'s top 20 statements (by elapsed time) that did not run at all now (a job that did not run, removed code, or SQL that changed its text: then it is often Gone + New).'
		},
		{
			id: 'planchange', label: 'Plan Changes', short: 'Plan chg', isTime: true,
			tip: 'Statements that got a new execution plan during the period, ranked by how much slower the new plan is: (avg after - avg before) * executions after. The change is marked on the timeline.'
		},
		{
			id: 'chatty', label: 'Chatty / N+1', short: 'Chatty', isTime: false,
			tip: 'Cheap statements that run very often (one network round trip each), ranked by executions. N+1: a statement that runs once per row another statement returns (the parent), as in the Daily Summary Report.'
		}
	];

	/** The tabs that need a compare period (in the "Compare to" group) */
	var CMP_ANGLES = ['regressed', 'new', 'gone'];

	var CMP_TIP = 'Compare the current Period against the same time window yesterday, last week, or any Custom Date/Time (using the same duration as the active Period).\n'
		+ 'Applies to every tab: shows "then" under Avg / Exec (red when 2x or more slower), and draws the dashed line on the timeline (the selected statement\'s avg per execution then).\n'
		+ 'Regressed / New / Gone list what changed. Clicking one of them while "none" compares with yesterday.';

	var PERIOD_GROUPS = [
		{
			group: 'Recent (Minutes / Hours)',
			items: [
				{ key: 'h:0.25', hours: 0.25, label: 'Last 15 min' },
				{ key: 'h:0.5',  hours: 0.5,  label: 'Last 30 min' },
				{ key: 'h:1',    hours: 1,    label: 'Last 1 hour' },
				{ key: 'h:2',    hours: 2,    label: 'Last 2 hours' },
				{ key: 'h:4',    hours: 4,    label: 'Last 4 hours' },
				{ key: 'h:6',    hours: 6,    label: 'Last 6 hours' },
				{ key: 'h:8',    hours: 8,    label: 'Last 8 hours' },
				{ key: 'h:12',   hours: 12,   label: 'Last 12 hours' },
				{ key: 'h:24',   hours: 24,   label: 'Last 24 hours (1d)' }
			]
		},
		{
			group: 'Multi-Day (Stitched PCS)',
			items: [
				{ key: 'h:48',  hours: 48,   label: 'Last 2 days (48h)' },
				{ key: 'h:72',  hours: 72,   label: 'Last 3 days (72h)' },
				{ key: 'h:120', hours: 120,  label: 'Last 5 days' },
				{ key: 'h:168', hours: 168,  label: 'Last 7 days' },
				{ key: 'h:336', hours: 336,  label: 'Last 14 days' },
				{ key: 'h:720', hours: 720,  label: 'Last 30 days' },
				{ key: 'all',   hours: null, label: 'All Available Recordings' }
			]
		},
		{
			group: 'Calendar & Custom',
			items: [
				{ key: 'today',     hours: null, label: 'Today (00:00 -> now)' },
				{ key: 'yesterday', hours: null, label: 'Yesterday (00:00 -> 23:59)' },
				{ key: 'custom',    hours: null, label: 'Custom Range...' }
			]
		}
	];

	function pad2(n) { return n < 10 ? '0' + n : String(n); }

	/** A remembered setting of this browser (localStorage can be missing or throw: then the default) */
	function loadPref(key, def) {
		try { var v = window.localStorage.getItem(key); return v === null ? def : v; } catch (e) { return def; }
	}
	function savePref(key, val) {
		try { window.localStorage.setItem(key, val); } catch (e) { /* not remembered */ }
	}

	// The Filter popover: users / excludeUsers / figure conditions are sent to the collector (the figures are theirs only),
	// object and "only" are applied to the loaded rows. One string form for the URL and the remembered setting.
	// A figure condition: { agg: 'total'|'avg', m: metric (an angle id or 'rows'), op: '>'|'<', v: number in the stored unit, null = not typed yet }
	function emptyFilter() { return { dbs: [], xdbs: [], users: [], xusers: [], obj: '', objNot: false, only: [], inflight: 'show', conds: [] }; }
	var COND_METRICS = ['elapsed', 'cpu', 'wait', 'lio', 'pio', 'write', 'sort', 'compile', 'execs', 'rows'];
	var COND_TOTAL_ONLY = ['execs', 'rows'];
	function condStr(c) { return c.agg + '.' + c.m + c.op + c.v; }
	function condParse(t) {
		var x = /^(total|avg)\.([a-z]+)([<>])(-?[0-9.]+)$/.exec(String(t || '').trim().toLowerCase());
		if (!x || COND_METRICS.indexOf(x[2]) < 0 || isNaN(parseFloat(x[4]))) return null;
		if (x[1] === 'avg' && COND_TOTAL_ONLY.indexOf(x[2]) >= 0) return null;
		return { agg: x[1], m: x[2], op: x[3], v: parseFloat(x[4]) };
	}
	/** The conditions that have a value (a new row is not used until it has one) */
	function activeConds(f) { return f.conds.filter(function (c) { return c.v != null; }); }
	function csvList(v) { return String(v || '').split(',').map(function (x) { return x.trim(); }).filter(function (x) { return x; }); }
	/** @param get function(name) -> string|null (URLSearchParams.get or an object lookup) */
	function filterFromParams(get) {
		var f = emptyFilter();
		f.dbs    = csvList(get('dbs'));
		f.xdbs   = csvList(get('xdbs'));
		var oldDb = String(get('dbname') || '').trim(); // the old single "only this database" (links, remembered settings)
		if (oldDb && oldDb.toUpperCase() !== 'ALL' && f.dbs.indexOf(oldDb) < 0) f.dbs.push(oldDb);
		f.users  = csvList(get('users'));
		f.xusers = csvList(get('xusers'));
		var o = String(get('obj') || '');
		f.objNot = o.charAt(0) === '!';
		f.obj    = f.objNot ? o.slice(1) : o;
		var only = csvList(get('only'));
		f.only   = only.filter(function (x) { return ['planchg', 'literal'].indexOf(x) >= 0; });
		// Running now (CmActiveStatements): show (default) | hide (not read) | only; 'only=inflight' is the old "Only: in-flight"
		f.inflight = only.indexOf('inflight') >= 0 ? 'only' : String(get('inflight') || '') === 'hide' ? 'hide' : 'show';
		f.conds  = csvList(get('cond')).map(condParse).filter(function (c) { return c; });
		var minEx = Math.max(0, parseInt(get('minExecs'), 10) || 0); // the old "Min executions" (links, remembered settings)
		if (minEx > 0 && !f.conds.some(function (c) { return c.m === 'execs'; })) f.conds.push({ agg: 'total', m: 'execs', op: '>', v: minEx - 1 });
		return f;
	}
	/** @param set function(name, value): only the filters that are set */
	function filterToParams(f, set) {
		if (f.dbs.length)    set('dbs',    f.dbs.join(','));
		if (f.xdbs.length)   set('xdbs',   f.xdbs.join(','));
		if (f.users.length)  set('users',  f.users.join(','));
		if (f.xusers.length) set('xusers', f.xusers.join(','));
		if (f.obj)           set('obj',    (f.objNot ? '!' : '') + f.obj);
		var only = f.only.concat(f.inflight === 'only' ? ['inflight'] : []);
		if (only.length)     set('only',   only.join(','));
		if (f.inflight === 'hide') set('inflight', 'hide');
		if (activeConds(f).length) set('cond', activeConds(f).map(condStr).join(','));
	}
	/** The remembered filter of one server (users are per server) */
	function loadFilterPref(srv) {
		try {
			var o = JSON.parse(loadPref('tsq.filter.' + (srv || ''), '{}')) || {};
			return filterFromParams(function (k) { return o[k] == null ? null : String(o[k]); });
		} catch (e) { return emptyFilter(); }
	}
	function saveFilterPref(srv, f) {
		var o = {};
		filterToParams(f, function (k, v) { o[k] = v; });
		savePref('tsq.filter.' + (srv || ''), JSON.stringify(o));
	}

	function fmtLocalTs(d) {
		return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate())
			+ ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes()) + ':' + pad2(d.getSeconds());
	}

	function toDatetimeLocalVal(tsStr) {
		if (!tsStr || tsStr === 'now') {
			var now = new Date();
			return now.getFullYear() + '-' + pad2(now.getMonth() + 1) + '-' + pad2(now.getDate())
				+ 'T' + pad2(now.getHours()) + ':' + pad2(now.getMinutes());
		}
		var norm = String(tsStr).trim().replace(' ', 'T');
		if (norm.length >= 16) return norm.slice(0, 16);
		if (norm.length === 10) return norm + 'T00:00';
		return norm;
	}

	function fromDatetimeLocalVal(inpVal, isEnd) {
		if (!inpVal) return '';
		var s = String(inpVal).trim().replace('T', ' ');
		if (s.length === 16) s += isEnd ? ':59' : ':00';
		return s;
	}

	function fmtCompactExecs(v) {
		var n = Math.round(Number(v) || 0);
		if (n <= 0) return '';
		if (n >= 1e6) return (n / 1e6).toFixed(1) + 'Mx';
		if (n >= 1e3) return (n / 1e3).toFixed(n >= 1e4 ? 0 : 1) + 'Kx';
		return n + 'x';
	}

	/**
	 * A SQL Server temporary object's name with the middle of the padding SQL Server adds cut out (the suffix tells the sessions apart):
	 * "#sqlserver_memory_utilization_____ ... _____0000CFDD" -> "#sqlserver_memory_utilization___...___0000CFDD" (other names as they are)
	 */
	function shortObjName(s) {
		return String(s === null || s === undefined ? '' : s).replace(/^(#.+?)_{10,}([0-9A-Fa-f]{6,16})$/, '$1___...___$2');
	}

	function esc(s) {
		if (s === null || s === undefined) return '';
		return String(s)
			.replace(/&/g, '&amp;')
			.replace(/</g, '&lt;')
			.replace(/>/g, '&gt;')
			.replace(/"/g, '&quot;')
			.replace(/'/g, '&#39;');
	}

	function fmtDurationMs(ms) {
		var n = Number(ms) || 0;
		if (n <= 0) return '0 ms';
		if (n < 1000) return n.toFixed(n < 10 ? 2 : 1) + ' ms';
		var sec = n / 1000;
		if (sec < 60) return sec.toFixed(2) + ' s';
		var m = Math.floor(sec / 60);
		var s = (sec % 60).toFixed(1);
		if (m < 60) return m + 'm ' + s + 's';
		var h = Math.floor(m / 60);
		var rm = m % 60;
		return h + 'h ' + rm + 'm';
	}

	/** Tooltip of a SQL Server statement with several texts (variants) of one query_hash: what literal SQL is and how to fix it */
	function literalSqlTip(r, minVariants) {
		var qs = r.queryIds && r.queryIds.length; // Query Store: exact; Plan Cache: the busiest day file (a distinct count can't be added over days)
		return (qs ? '' : 'At least ') + fmtCount(r.variantCount) + ' different SQL texts with this query_hash in the window'
			+ (qs ? ' (one query_id each)' : ' (one sql_handle each)') + ': the same statement with different constants.\n'
			+ 'All numbers are for the variants together.\n'
			+ (r.literalSql
				? 'Literal SQL (at least ' + (minVariants || 10) + ' variants, as the Daily Summary Report): every variant is compiled and cached on its own.\n'
					+ 'Fix: use parameters in the application (sp_executesql / prepared statements), or ALTER DATABASE ... SET PARAMETERIZATION FORCED, or a plan guide.'
				: 'Below the Literal SQL threshold (' + (minVariants || 10) + ' variants, as the Daily Summary Report).');
	}

	function fmtCount(v) {
		var n = Number(v) || 0;
		if (Math.abs(n) >= 1e9) return (n / 1e9).toFixed(2) + 'B';
		if (Math.abs(n) >= 1e6) return (n / 1e6).toFixed(2) + 'M';
		if (Math.abs(n) >= 1e4) return (n / 1e3).toFixed(1) + 'K';
		return Math.round(n).toLocaleString();
	}

	/** 2 significant digits, for the small "how much of the server" numbers: 0.0015, 0.080, 1.4, 23 */
	function fmtSig2(v) {
		var n = Number(v) || 0;
		if (n <= 0) return '0';
		if (n >= 10) return String(Math.round(n));
		if (n < 0.000001) return '< 0.000001';
		return n.toFixed(1 - Math.floor(Math.log10(n)));
	}

	/** A percent with 2 significant digits: 0.080%, 0.15%, 23% */
	function fmtSmallPct(p) {
		return Number(p) > 0 && Number(p) < 0.001 ? '< 0.001%' : fmtSig2(p) + '%';
	}

	/** A time range's length for the texts: "45 min", "1 h", "24 h", "3h 20m" */
	function fmtWindowLen(ms) {
		var h = ms / 3600000;
		if (h < 1) return Math.max(1, Math.round(ms / 60000)) + ' min';
		if (Math.abs(h - Math.round(h)) < 0.02) return Math.round(h) + ' h';
		return fmtDurationMs(ms);
	}

	/**
	 * The time the top-sql answer's totals are summed over, in ms: the selected range, cut to the recorded samples
	 * (coverageStartTime .. coverageEndTime) so "last 24 h" with 3 h recorded is 3 h; 0 = not known
	 */
	function windowMsOf(d) {
		function ms(ts) {
			if (!ts) return 0;
			if (ts === 'now') return Date.now();
			var t = new Date(String(ts).trim().replace(' ', 'T')).getTime();
			return isNaN(t) ? 0 : t;
		}
		if (!d) return 0;
		var s = ms(d.startTime), e = ms(d.endTime), cs = ms(d.coverageStartTime), ce = ms(d.coverageEndTime);
		if (cs) s = s ? Math.max(s, cs) : cs;
		if (ce) e = e ? Math.min(e, ce) : ce;
		return s && e > s ? e - s : 0;
	}

	/**
	 * How much of the window a statement's totals used, for a feel of its weight on the server: Elapsed as average active
	 * sessions (elapsed / window), CPU as CPUs busy on average (cpu / window) and, with a CPU count, as % of the host's CPU
	 * capacity (cpu / (window x CPUs)). null = the window is not known.
	 */
	function windowUsage(d, row, cpuCount) {
		var w = windowMsOf(d);
		if (!w || !row) return null;
		var win  = fmtWindowLen(w);
		var aas  = (Number(row.elapsedMs) || 0) / w;
		var busy = (Number(row.cpuMs) || 0) / w;
		var cpus = Number(cpuCount) > 0 ? Number(cpuCount) : 0;
		return {
			win:         win,
			cpus:        cpus,
			elapsedText: fmtSmallPct(aas * 100) + ' of the ' + win + ' window = ' + fmtSig2(aas) + ' average active sessions',
			aasShort:    fmtSmallPct(aas * 100) + ' of the ' + win + ' window, ' + fmtSig2(aas) + ' avg active sessions',
			cpuCapText:  cpus ? fmtSmallPct(100 * busy / cpus) + ' of the host\'s CPU capacity (' + cpus + ' CPUs x ' + win + ')' : '',
			cpuCapShort: cpus ? fmtSmallPct(100 * busy / cpus) + ' of ' + cpus + ' CPUs' : '',
			cpuBusyText: fmtSig2(busy) + ' CPUs busy on average'
		};
	}

	/** A size in bytes: "512 KB", "964 MB", "1.24 GB" */
	function fmtBytes(bytes) {
		var b = Number(bytes) || 0;
		if (Math.abs(b) >= 1073741824 * 1024) return (b / (1073741824 * 1024)).toFixed(2) + ' TB';
		if (Math.abs(b) >= 1073741824) return (b / 1073741824).toFixed(2) + ' GB';
		if (Math.abs(b) >= 1048576 * 10) return Math.round(b / 1048576).toLocaleString() + ' MB';
		if (Math.abs(b) >= 1048576) return (b / 1048576).toFixed(1) + ' MB';
		if (Math.abs(b) >= 1024) return (b / 1024).toFixed(1) + ' KB';
		return Math.round(b) + ' B';
	}

	/**
	 * "123.4K (964 MB)" when the angle counts pages (pg = { bytes: page size, angles: [...], minAngles: [...] } from the response), else just the text.
	 * An angle in minAngles counts I/Os that can be several pages (ASE large I/O): "(>= 964 MB)".
	 */
	function withMb(text, pages, angleId, pg) {
		if (!pg || !pg.bytes || !Array.isArray(pg.angles) || pg.angles.indexOf(angleId) < 0) return text;
		if (!(Number(pages) > 0)) return text;
		var atLeast = Array.isArray(pg.minAngles) && pg.minAngles.indexOf(angleId) >= 0;
		return text + ' (' + (atLeast ? '≥ ' : '') + fmtBytes((Number(pages) || 0) * pg.bytes) + ')';
	}

	/** Vendor-specific DSR label for the Rows KPI card */
	var ROWS_LABELS = {
		sqlserver: 'Rows',
		postgres:  'Rows Returned',
		ase:       'Rows Affected',
		oracle:    'Rows Processed',
		mysql:     'Rows Sent',
		db2:       'Rows Returned',
		hana:      'Result Records'
	};

	/**
	 * Server Load card: the DbxCentral graphs it can show next to the SQL Activity Timeline
	 * (which graphs a server has: /api/graphs, the values: /api/graph/data).
	 *  - os:       host monitor graphs (all vendors), preferred when the server records them
	 *  - <vendor>: the DBMS graphs, keyed like state.data.vendor (as ROWS_LABELS)
	 * An item:
	 *  - id, label, unit, color
	 *  - cm, graph:   CM and graph name; graph may be an array = the first one the server records (Linux vs Windows)
	 *  - series:      series labels to draw (those that exist); none of them there (or no list) = all series
	 *  - combine:     'max' | 'sum' = fold the drawn series into one line (per device / per database graphs)
	 *  - agg:         'avg' | 'max' = how the samples inside one Top SQL bucket are combined
	 *  - isCpu:       a CPU % graph (gets the Statement CPU lines)
	 *  - hostCpu:     the host's CPU (all cores): the Statement CPU lines as % of the host's cores go on these
	 *  - dbmsCpuPct:  % of the CPUs the DBMS sees: gets those lines too when the count is the DBMS's own (no Host Monitoring)
	 *  - def:         in the default selection: only OS CPU (space), more with Metrics
	 *  - cpuFallback: shown instead of OS CPU when the server has no OS counters
	 * Graph names and series labels checked against the CM sources and real servers 2026-12-05.
	 */
	var SERVER_LOAD_CATALOG = {
		os: [
			{ id: 'osCpu',    cm: 'CmOsMpstat', graph: 'MpSum',                             label: 'OS CPU usage',          unit: '%',     color: '#0f766e', series: ['TotalPct (usr + sys + iowait)', '% Processor Time'], agg: 'avg', isCpu: true, hostCpu: true, def: true },
			{ id: 'osIoWait', cm: 'CmOsMpstat', graph: 'MpSum',                             label: 'OS CPU iowait',         unit: '%',     color: '#14b8a6', series: ['iowaitPct'], agg: 'avg' },
			{ id: 'osLoad',   cm: 'CmOsUptime', graph: ['AdjLoadAverage', 'WinLoadAverage'], label: 'OS load / run queue',   unit: '',      color: '#0891b2', series: ['adjLoadAverage_1Min', 'Processor Queue Length'], agg: 'avg' },
			{ id: 'osMem',    cm: 'CmOsMeminfo', graph: 'MemAvailable',                     label: 'OS available memory',   unit: 'MB',    color: '#64748b', series: ['MemAvailable in MB'], agg: 'avg' },
			{ id: 'osDisk',   cm: 'CmOsIostat', graph: 'IoBusyPct',                         label: 'OS disk busy (busiest)', unit: '%',    color: '#6366f1', series: ['_Total'], combine: 'max', agg: 'max' }
		],
		ase: [
			{ id: 'aseCpu',   cm: 'CmSummary', graph: 'aaCpuGraph',         label: 'ASE CPU (@@cpu_busy + @@cpu_io)', unit: '%',   color: '#b45309', series: ['System+User CPU (@@cpu_busy + @@cpu_io)'], agg: 'avg', isCpu: true, cpuFallback: true },
			{ id: 'aseEng',   cm: 'CmEngines', graph: 'cpuSum',             label: 'ASE engine CPU',          unit: '%',   color: '#d97706', series: ['System+User CPU'], agg: 'avg', isCpu: true },
			{ id: 'aseLR',    cm: 'CmSummary', graph: 'LogicalReadGraph',   label: 'Logical reads',           unit: '/s',  color: '#2563eb', series: ['LogicalReads'], agg: 'avg' },
			{ id: 'asePIO',   cm: 'CmSummary', graph: 'IoRwGraph',          label: 'Physical reads / writes', unit: '/s',  color: '#1d4ed8', series: ['PhysicalReads', 'PhysicalWrites'], agg: 'avg' },
			{ id: 'aseTran',  cm: 'CmSummary', graph: 'TransGraph',         label: 'Transactions',            unit: '/s',  color: '#059669', series: ['Transactions'], agg: 'avg' },
			{ id: 'aseBlk',   cm: 'CmSummary', graph: 'BlockingLocksGraph', label: 'Blocking locks',          unit: '',    color: '#dc2626', series: ['Blocking Locks'], agg: 'max' },
			{ id: 'aseConn',  cm: 'CmSummary', graph: 'ConnectionsGraph',   label: 'User connections',        unit: '',    color: '#7c3aed', series: ['UserConnections (abs)'], agg: 'max' },
			{ id: 'aseTmp',   cm: 'CmSummary', graph: 'TempdbAccessGraph',  label: 'Tempdb objects / work tables', unit: '/s', color: '#a16207', agg: 'avg' }
		],
		sqlserver: [
			{ id: 'mssCpu',   cm: 'CmSummary', graph: 'aaCpuGraph',          label: 'SQL Server CPU (@@cpu_busy + @@cpu_io)', unit: '%', color: '#b45309', series: ['System+User CPU (@@cpu_busy + @@cpu_io)'], agg: 'avg', isCpu: true, dbmsCpuPct: true, cpuFallback: true },
			{ id: 'mssWfc',   cm: 'CmSummary', graph: 'WtWaitingForCpu',     label: 'Workers waiting for CPU', unit: '',   color: '#d97706', series: ['workersWaitingForCPU'], agg: 'max' },
			{ id: 'mssBlk',   cm: 'CmSummary', graph: 'BlockingLocksGraph',  label: 'Blocking locks',          unit: '',   color: '#dc2626', series: ['Blocking Locks'], agg: 'max' },
			{ id: 'mssWfw',   cm: 'CmSummary', graph: 'TasksWaitForWorkers', label: 'Requests waiting for workers', unit: '', color: '#ea580c', series: ['requestsWaitingForWorkers'], agg: 'max' },
			{ id: 'mssWrk',   cm: 'CmSummary', graph: 'WorkersThreadUsage',  label: 'Worker threads (used / allocated)', unit: '', color: '#9333ea', series: ['usedWorkers', 'allocatedWorkers'], agg: 'max' },
			{ id: 'mssMem',   cm: 'CmSummary', graph: 'MemoryPressure',      label: 'Memory pressure signals', unit: '',   color: '#64748b', agg: 'max' },
			{ id: 'mssConn',  cm: 'CmSummary', graph: 'ConnectionsGraph',    label: 'User connections',        unit: '',   color: '#7c3aed', series: ['UserConnections (abs)'], agg: 'max' },
			{ id: 'mssMaxEx', cm: 'CmSummary', graph: 'MaxSqlExecTimeInSec', label: 'Longest running SQL',     unit: 's',  color: '#be123c', agg: 'max' }
		],
		postgres: [
			{ id: 'pgCommit', cm: 'CmPgDatabase', graph: 'Commits',        label: 'Commits (all DBs)',       unit: '/s', color: '#059669', series: ['ALL-DBs'], agg: 'avg' },
			{ id: 'pgReads',  cm: 'CmPgDatabase', graph: 'TotalReads',     label: 'Block reads (all DBs)',   unit: '/s', color: '#2563eb', series: ['ALL-DBs'], agg: 'avg' },
			{ id: 'pgOldX',   cm: 'CmSummary',    graph: 'oldestXactInSec', label: 'Oldest open transaction', unit: 's',  color: '#d97706', series: ['oldest_xact_start_in_sec'], agg: 'max' },
			{ id: 'pgBlk',    cm: 'CmSummary',    graph: 'blkLockCount',   label: 'Blocking locks',          unit: '',   color: '#dc2626', series: ['blocking_lock_count'], agg: 'max' },
			{ id: 'pgBlkW',   cm: 'CmSummary',    graph: 'blkMaxWaitTime', label: 'Longest lock wait',       unit: 's',  color: '#b91c1c', series: ['blocking_lock_wait_in_sec'], agg: 'max' },
			{ id: 'pgConn',   cm: 'CmPgDatabase', graph: 'ConnectionsSum', label: 'Backends',                unit: '',   color: '#7c3aed', series: ['numbackends'], agg: 'max' }
		],
		oracle: [
			{ id: 'oraAas',   cm: 'CmSummary', graph: 'AasGraph',           label: 'Average active sessions', unit: '',    color: '#d97706', series: ['Active Sessions [DB time]', 'On CPU [DB CPU]'], agg: 'avg' },
			{ id: 'oraHost',  cm: 'CmSummary', graph: 'HostCpuGraph',       label: 'Host CPU (V$OSSTAT)',     unit: '%',   color: '#b45309', series: ['Total (User + System + IO Wait)'], agg: 'avg', isCpu: true, hostCpu: true, cpuFallback: true },
			{ id: 'oraPhys',  cm: 'CmSummary', graph: 'ReadsGraph',         label: 'Physical reads / writes', unit: '/s',  color: '#1d4ed8', series: ['Physical Reads', 'Physical Writes'], agg: 'avg' },
			{ id: 'oraLR',    cm: 'CmSummary', graph: 'ReadsGraph',         label: 'Logical reads',           unit: '/s',  color: '#2563eb', series: ['Logical Reads'], agg: 'avg' },
			{ id: 'oraBlk',   cm: 'CmSummary', graph: 'BlockingLocksGraph', label: 'Blocking locks',          unit: '',    color: '#dc2626', series: ['Blocking Locks'], agg: 'max' },
			{ id: 'oraCalls', cm: 'CmSummary', graph: 'CallsGraph',         label: 'User calls / executions', unit: '/s',  color: '#059669', series: ['User Calls', 'Executions'], agg: 'avg' },
			{ id: 'oraParse', cm: 'CmSummary', graph: 'ParseGraph',         label: 'Parses (total / hard)',   unit: '/s',  color: '#9333ea', series: ['Total', 'Hard'], agg: 'avg' },
			{ id: 'oraRedo',  cm: 'CmSummary', graph: 'RedoGraph',          label: 'Redo',                    unit: 'KB/s', color: '#64748b', series: ['Redo KB'], agg: 'avg' }
		],
		mysql: [
			{ id: 'myQ',      cm: 'CmSummary', graph: 'StatementsGraph',    label: 'Questions',               unit: '/s',  color: '#059669', series: ['Questions'], agg: 'avg' },
			{ id: 'myRun',    cm: 'CmSummary', graph: 'ConnectionsGraph',   label: 'Threads running',         unit: '',    color: '#d97706', series: ['Threads_running'], agg: 'max' },
			{ id: 'myBlk',    cm: 'CmSummary', graph: 'BlockingLocksGraph', label: 'Lock waits (row / metadata)', unit: '', color: '#dc2626', series: ['Row Lock Waits', 'Metadata Lock Waits'], agg: 'max' },
			{ id: 'myPhys',   cm: 'CmSummary', graph: 'ReadsGraph',         label: 'Physical reads',          unit: '/s',  color: '#1d4ed8', series: ['Physical Reads'], agg: 'avg' },
			{ id: 'myLR',     cm: 'CmSummary', graph: 'ReadsGraph',         label: 'Logical reads',           unit: '/s',  color: '#2563eb', series: ['Logical Reads'], agg: 'avg' },
			{ id: 'myTran',   cm: 'CmSummary', graph: 'TransGraph',         label: 'Commits / rollbacks',     unit: '/s',  color: '#16a34a', series: ['Commits', 'Rollbacks'], agg: 'avg' },
			{ id: 'myHist',   cm: 'CmSummary', graph: 'HistoryListGraph',   label: 'InnoDB history list',     unit: '',    color: '#64748b', series: ['History List Length'], agg: 'max' }
		],
		db2: [
			{ id: 'db2Cpu',   cm: 'CmSummary', graph: 'CpuGraph',           label: 'Db2 CPU',                 unit: 's',   color: '#b45309', series: ['CPU Seconds'], agg: 'avg', cpuFallback: true },
			{ id: 'db2Phys',  cm: 'CmSummary', graph: 'ReadsGraph',         label: 'Physical reads',          unit: '/s',  color: '#1d4ed8', series: ['Physical Reads'], agg: 'avg' },
			{ id: 'db2LR',    cm: 'CmSummary', graph: 'ReadsGraph',         label: 'Logical reads',           unit: '/s',  color: '#2563eb', series: ['Logical Reads'], agg: 'avg' },
			{ id: 'db2Blk',   cm: 'CmSummary', graph: 'BlockingLocksGraph', label: 'Lock waiters',            unit: '',    color: '#dc2626', series: ['Lock Waiters'], agg: 'max' },
			{ id: 'db2Wait',  cm: 'CmSummary', graph: 'WaitPctGraph',       label: 'Wait time',               unit: '%',   color: '#e08b00', series: ['Wait Pct'], agg: 'avg' },
			{ id: 'db2Tran',  cm: 'CmSummary', graph: 'TransGraph',         label: 'Commits / rollbacks',     unit: '/s',  color: '#16a34a', series: ['Commits', 'Rollbacks'], agg: 'avg' },
			{ id: 'db2Sort',  cm: 'CmSummary', graph: 'SortsGraph',         label: 'Sorts / sort overflows',  unit: '/s',  color: '#9333ea', series: ['Sorts', 'Sort Overflows'], agg: 'avg' }
		],
		hana: [] // HanaTune's CmSummary has no load graphs yet: OS graphs only
	};

	/**
	 * The Server Load items for one vendor (OS items first), each with what the server records:
	 *  - recorded:  the server has the graph
	 *  - graphName: the graph to read (the first recorded one when item.graph is a list)
	 * graphs = Map "CmName/graphName" -> the /api/graphs entry (graphLabel, graphCategory, percentGraph), null = not known
	 * (yet): then nothing is recorded.
	 */
	function serverLoadItems(vendor, graphs) {
		var items = SERVER_LOAD_CATALOG.os.concat(SERVER_LOAD_CATALOG[vendor] || []);
		// graphs picked with "More graphs..." (id 'g:CmName/graphName'), remembered with the vendor's other choices
		var palette = ['#0ea5e9', '#e11d48', '#65a30d', '#c026d3', '#ea580c', '#0d9488', '#4f46e5', '#a16207'];
		String(loadPref('tsq.srvLoad.metrics.' + vendor, '') || '').split(',').filter(function (id) { return id.indexOf('g:') === 0; }).forEach(function (id, i) {
			var key  = id.substring(2), slash = key.indexOf('/');
			var info = graphs && typeof graphs.get === 'function' ? graphs.get(key) : null;
			var lbl  = info && info.graphLabel ? String(info.graphLabel) : key;
			items.push({ id: id, cm: key.substring(0, slash), graph: key.substring(slash + 1), custom: true,
				label: lbl.length > 46 ? lbl.substring(0, 44) + '...' : lbl, unit: info && info.percentGraph ? '%' : '',
				color: palette[i % palette.length], agg: 'avg' });
		});
		return items.map(function (it) {
			var names = Array.isArray(it.graph) ? it.graph : [it.graph];
			var found = null;
			for (var i = 0; i < names.length && graphs; i++) {
				if (graphs.has(it.cm + '/' + names[i])) { found = names[i]; break; }
			}
			var r = Object.assign({}, it);
			r.os        = it.custom ? it.cm.indexOf('CmOs') === 0 : SERVER_LOAD_CATALOG.os.indexOf(it) >= 0;
			r.recorded  = !!found;
			r.graphName = found || names[0];
			return r;
		});
	}

	/** The Server Load metrics the user chose for a vendor (localStorage), else the default items; unknown ids are dropped */
	function serverLoadChosenIds(vendor, items) {
		var saved = loadPref('tsq.srvLoad.metrics.' + vendor, null);
		if (saved === null)
			return items.filter(function (it) { return it.def; }).map(function (it) { return it.id; });
		return saved.split(',').filter(function (id) {
			return items.some(function (it) { return it.id === id; });
		});
	}

	/**
	 * The Server Load metrics to show for a vendor: the remembered choice (localStorage, per vendor),
	 * else the default items; OS CPU is swapped for the vendor's DBMS CPU when the server has no OS CPU.
	 * Returns { ids: [...], fallback: item|null } - fallback = the DBMS CPU item shown instead of OS CPU.
	 * ids are in the order they were picked in (the charts' order, numbered in the Metrics menu).
	 */
	function serverLoadSelection(vendor, items) {
		var byId = {};
		items.forEach(function (it) { byId[it.id] = it; });
		var ids = serverLoadChosenIds(vendor, items);

		var fallback = null;
		var osCpu = byId.osCpu;
		if (osCpu && !osCpu.recorded && ids.indexOf('osCpu') >= 0) {
			items.forEach(function (it) { if (!fallback && it.cpuFallback && it.recorded) fallback = it; });
			if (!fallback) items.forEach(function (it) { if (!fallback && !it.os && !it.custom && it.recorded) fallback = it; });
			ids = ids.filter(function (id) { return id !== 'osCpu'; });
			if (fallback && ids.indexOf(fallback.id) < 0) ids.unshift(fallback.id);
		}
		return {
			ids:      ids.filter(function (id) { return byId[id].recorded; }),
			fallback: fallback
		};
	}

	/**
	 * Descriptions for every Top SQL statement source across vendors:
	 *  - from: origin DBMS view/pipe/extension and PCS recording table
	 *  - desc: short explanation of how it works (thresholds, normalization/grouping, caveats)
	 */
	var SOURCE_META = {
		'ase:sqlcap': {
			from: 'ASE MDA statement pipes (monSysStatement, monSysSQLText, monSysPlanText) -> PCS MonSqlCapStatements',
			desc: 'Continuously captures individual finished SQL executions above the collector\'s configured thresholds (typically > 500 ms elapsed time or logical/physical read limits; faster statements below the threshold are not saved). Normalizes SQL text by replacing literal constants with ?, grouping many literal statements of the same shape into 1 aggregated statement (NormJavaSqlHashCode), along with wait info and plans.'
		},
		'ase:cache': {
			from: 'ASE MDA master..monCachedStatement (Statement Cache) -> PCS CmStmntCacheDetails_diff',
			desc: 'Periodically samples and diffs cumulative counters for all statements in the ASE statement cache (auto-parameterized ad-hoc SQL and dynamic SQL *ss/*sq), grouped by Hashkey. Captures fast sub-millisecond high-frequency statements that SQL Capture filters out, though stored procedure bodies and statements not cached or evicted from the statement cache are not included.'
		},
		'sqlserver:cache': {
			from: 'SQL Server DMV sys.dm_exec_query_stats (Plan Cache) -> PCS CmExecQueryStats_diff',
			desc: 'Periodically samples and diffs per-statement execution counters (elapsed, CPU, reads, writes, spills, memory grants) from the SQL Server plan cache, grouped by query_hash so queries of the same shape roll up across plans. Captures fast and frequent statements subject to the collector filter (default: last_logical_reads > 100); counters are lost if a plan is evicted or cleared from cache.'
		},
		'sqlserver:procs': {
			from: 'SQL Server DMV sys.dm_exec_procedure_stats -> PCS CmExecProcedureStats_diff',
			desc: 'Periodically samples and diffs cumulative execution counters at the stored-procedure level, grouped by object_name. Shows total elapsed, CPU, reads, writes, and executions per procedure rather than splitting work into individual SQL statements inside the procedure.'
		},
		'sqlserver:querystore': {
			from: 'SQL Server Query Store (sys.query_store_runtime_stats / plan / wait_stats) -> PCS qs:<db> schemas',
			desc: 'Persisted inside each Query Store-enabled database across plan-cache evictions and restarts, aggregated into fixed time intervals (typically 15-60 min). Tracks every query (query_id) and plan (plan_id) with plan-change history, forced plans, aborted executions, tempdb/log usage, and true per-statement wait categories. Extracted at daily PCS rollover or on demand via "Extract Query Store Now".'
		},
		'postgres:pgss': {
			from: 'PostgreSQL pg_stat_statements extension -> PCS CmPgStatements_diff',
			desc: 'Periodically samples and diffs normalized statements across all databases (literal constants replaced with $1, $2, ...), grouped by queryid. Captures calls, total/plan time, shared/temp blocks, WAL volume, rows, and block I/O wait timing (when track_io_timing = on). Does not record CPU time.'
		},
		'oracle:sqlstats': {
			from: 'Oracle V$SQLSTATS (Shared Pool) -> PCS CmSqlStats_diff',
			desc: 'Periodically samples and diffs cumulative cursor counters from the Oracle Shared Pool, grouped by SQL_ID across child cursors. Includes elapsed, CPU, four wait classes (User I/O, Application, Concurrency, Cluster), buffer gets, disk reads, direct writes, parse calls, and fetches.'
		},
		'mysql:digest': {
			from: 'MySQL / MariaDB Performance Schema events_statements_summary_by_digest -> PCS CmStatements_diff',
			desc: 'Periodically samples and diffs normalized statement digests (literal constants replaced with ?), grouped by DIGEST. Captures latency, lock wait, rows examined/affected/sent, temporary tables and disk spills, sorts, full table scans, and errors.'
		},
		'db2:pkgcache': {
			from: 'IBM Db2 MON_GET_PKG_CACHE_STMT (Package Cache) -> PCS CmStatements_diff',
			desc: 'Periodically samples and diffs dynamic and static SQL counters from the Db2 package cache, grouped by EXECUTABLE_ID. Covers elapsed, CPU, wait breakdown (lock, pool read, direct read, log disk), buffer pool reads/writes, sort overflows, and rows read/returned.'
		},
		'hana:plancache': {
			from: 'SAP HANA M_SQL_PLAN_CACHE -> PCS CmPlanCacheDetails_diff',
			desc: 'Periodically samples and diffs cached SQL plan counters from the HANA plan cache, grouped by STATEMENT_HASH. Captures executions, total/cursor duration, lock wait time, preparations, plan memory, and accessed tables.'
		},
		'active:active': {
			from: 'Periodic snapshots of currently executing sessions -> PCS CmActiveStatements_abs',
			desc: 'Fallback source built from point-in-time snapshots of active queries running at each collector sample. Catches long-running or blocked statements when no statement-cache counter is available, though short statements finishing between samples may not be captured.'
		}
	};

	function getSourceMeta(vendorKey, sourceId, fallbackLabel) {
		var v = String(vendorKey || '').toLowerCase();
		var id = String(sourceId || '').toLowerCase();
		var entry = (v && id) ? SOURCE_META[v + ':' + id] : null;
		if (!entry && id) {
			var keys = Object.keys(SOURCE_META);
			for (var i = 0; i < keys.length; i++) {
				if (keys[i].slice(keys[i].indexOf(':') + 1) === id) {
					entry = SOURCE_META[keys[i]];
					break;
				}
			}
		}
		if (!entry) return null;
		return {
			title: fallbackLabel || sourceId || '',
			from:  entry.from,
			desc:  entry.desc
		};
	}

	/**
	 * DSR-aligned catalog for vendor-specific extra metrics:
	 *  - label:      clean human label
	 *  - fmt:        'dur' (ms) | 'bytes' (v * mult) | 'count' | 'dec2' | 'str'
	 *  - mult:       byte multiplier when fmt === 'bytes'
	 *  - tip:        hover description
	 *  - hideInGrid: true for internal helper sums (e.g. dopSum/dopWeighted) shown via derived KPIs
	 *  - waitDetail: true for wait breakdown columns moved into the Wait Statistics table when present
	 *  - noPerExec:  true for max/avg/status metrics that should not be divided by execution count
	 */
	var EXTRA_META = {
		// SQL Server Plan Cache & Query Store
		grantKb:          { label: 'Memory Grant',       fmt: 'bytes', mult: 1024,    tip: 'Total memory grant allocated across executions (KB/MB)' },
		usedGrantKb:      { label: 'Used Grant',         fmt: 'bytes', mult: 1024,    tip: 'Total memory grant actually used across executions (KB/MB)' },
		idealGrantKb:     { label: 'Ideal Grant',        fmt: 'bytes', mult: 1024,    tip: 'Total ideal memory grant estimated by the optimizer (KB/MB)' },
		tempdbMb:         { label: 'Tempdb Space',       fmt: 'bytes', mult: 1048576, tip: 'Total tempdb workspace used across executions (Query Store 2017+)' },
		grantMb:          { label: 'Max Grant Memory',   fmt: 'bytes', mult: 1048576, tip: 'Total query_max_used_memory across executions (Query Store)' },
		logMb:            { label: 'Log Bytes (WAL)',    fmt: 'bytes', mult: 1048576, tip: 'Transaction log (WAL) generated by the executions (Query Store 2017+). Not part of Logical Writes, which counts data pages only' },
		avgDop:           { label: 'Avg DOP',            fmt: 'dec2',  noPerExec: true, tip: 'Execution-weighted average Degree of Parallelism' },
		clrMs:            { label: 'CLR Time',           fmt: 'dur',                  tip: 'Total time spent inside SQL CLR routines' },
		physIoOps:        { label: 'Phys I/O Ops',       fmt: 'count',                tip: 'Total physical I/O read operations (distinct from 8 KB page count; Query Store 2017+)' },
		abortedExecs:     { label: 'Aborted Execs',      fmt: 'count', noPerExec: true, tip: 'Executions terminated by client cancellation, timeout, or exception (Query Store)' },
		colstoreReads:    { label: 'Colstore Seg Reads', fmt: 'count',                tip: 'Columnstore segments read' },
		colstoreSkips:    { label: 'Colstore Seg Skips', fmt: 'count',                tip: 'Columnstore segments skipped by rowgroup elimination' },
		forcedPlan:       { label: 'Forced Plan',        fmt: 'str',   noPerExec: true, tip: 'Query Store has a forced execution plan for this query' },
		queryHash:        { label: 'Query Hash',         fmt: 'str',   noPerExec: true, tip: 'SQL Server query_hash linking Query Store to Plan Cache' },
		objtype:          { label: 'Plan Cache Type',    fmt: 'str',   noPerExec: true, hideInGrid: true, tip: 'SQL Server sys.dm_exec_cached_plans.objtype (shown in the header and the object badge)' },
		dopSum:           { label: 'DOP Sum',            fmt: 'count', hideInGrid: true },
		dopWeighted:      { label: 'DOP Weighted',       fmt: 'count', hideInGrid: true },
		waitOtherMs:      { label: 'Wait (Other)',       fmt: 'dur',   hideInGrid: true },
		waitParallelMs:   { label: 'Wait (Parallelism)', fmt: 'dur',   hideInGrid: true },

		// PostgreSQL (pg_stat_statements)
		sharedBlksWritten:{ label: 'Shared Blks Written',fmt: 'count',                tip: 'Shared blocks directly written to disk by backend (outside checkpointer/bgwriter)' },
		tempBlksRead:     { label: 'Temp Blks Read',     fmt: 'count',                tip: 'Temporary blocks read back from disk (sorts/hash spills)' },
		walBytes:         { label: 'WAL Volume',         fmt: 'bytes', mult: 1,       tip: 'Total Write-Ahead Log (WAL) bytes generated (PG 13+)' },
		walRecords:       { label: 'WAL Records',        fmt: 'count',                tip: 'Total WAL records generated (PG 13+)' },
		walFpi:           { label: 'WAL Full Page Img',  fmt: 'count',                tip: 'Total WAL Full Page Images written after checkpoints (PG 13+)' },
		walBuffersFull:   { label: 'WAL Buffers Full',   fmt: 'count',                tip: 'Times WAL buffers filled up forcing a write (PG 18+)' },
		genericPlans:     { label: 'Generic Plans',      fmt: 'count',                tip: 'Executions using a cached generic plan (PG 19+)' },
		customPlans:      { label: 'Custom Plans',       fmt: 'count',                tip: 'Executions re-planned with custom parameter values (PG 19+)' },
		parallelWorkers:  { label: 'Parallel Workers',   fmt: 'count',                tip: 'Parallel worker processes launched (PG 18+)' },
		jitTimeMs:        { label: 'JIT Time',           fmt: 'dur',                  tip: 'Total LLVM JIT compilation time (generation + inlining + optimization + emission; PG 15+)' },
		blkReadMs:        { label: 'Block Read I/O',     fmt: 'dur',   waitDetail: true, tip: 'Time spent reading shared blocks from storage (track_io_timing = on)' },
		blkWriteMs:       { label: 'Block Write I/O',    fmt: 'dur',   waitDetail: true, tip: 'Time spent writing shared blocks to storage (track_io_timing = on)' },
		tempBlkIoMs:      { label: 'Temp Block I/O',     fmt: 'dur',   waitDetail: true, tip: 'Time spent reading/writing temp blocks (PG 15+, track_io_timing = on)' },
		localBlkIoMs:     { label: 'Local Block I/O',    fmt: 'dur',   waitDetail: true, tip: 'Time spent reading/writing local temp-table blocks (track_io_timing = on)' },

		// SAP ASE (SQL Capture & Statement Cache)
		memUsageKb:       { label: 'Memory Usage',       fmt: 'bytes', mult: 1024,    tip: 'Total procedure/query memory usage across captured executions (MonSqlCapStatements)' },
		workTables:       { label: 'Worktables',         fmt: 'count',                tip: 'Worktables created during query execution' },
		lockWaitMs:       { label: 'Lock Wait',          fmt: 'dur',   waitDetail: true, tip: 'Time spent waiting on locks' },
		lockWaits:        { label: 'Lock Waits',         fmt: 'count',                tip: 'Number of lock waits encountered' },
		sortTimeMs:       { label: 'Sort Time',          fmt: 'dur',                  tip: 'Total time spent sorting (ASE Statement Cache)' },
		sortSpills:       { label: 'Sort Spills',        fmt: 'count',                tip: 'Number of sorts that spilled to disk (ASE Statement Cache)' },
		maxScanRows:      { label: 'Max Scan Rows',      fmt: 'count', noPerExec: true, tip: 'Peak rows scanned in a single execution (ASE Statement Cache)' },
		maxQualReadRows:  { label: 'Max Qual Read Rows', fmt: 'count', noPerExec: true, tip: 'Peak qualifying read rows in a single execution (ASE Statement Cache)' },
		maxQualWriteRows: { label: 'Max Qual Write Rows',fmt: 'count', noPerExec: true, tip: 'Peak qualifying write rows in a single execution (ASE Statement Cache)' },
		scanRows:         { label: 'Scan Rows',          fmt: 'count', hideInGrid: true }, // shown via the 'Scan Rows / Qual Row' card
		qualReadRows:     { label: 'Qual Read Rows',     fmt: 'count', hideInGrid: true },
		qualWriteRows:    { label: 'Qual Write Rows',    fmt: 'count', hideInGrid: true },

		// Oracle (V$SQLSTATS)
		userIoWaitMs:     { label: 'User I/O Wait',      fmt: 'dur',   waitDetail: true, tip: 'Oracle User I/O wait class time' },
		appWaitMs:        { label: 'Application Wait',   fmt: 'dur',   waitDetail: true, tip: 'Oracle Application wait class time (TX/TM row & table locks)' },
		concWaitMs:       { label: 'Concurrency Wait',   fmt: 'dur',   waitDetail: true, tip: 'Oracle Concurrency wait class time (latches, mutexes, buffer busy)' },
		clusterWaitMs:    { label: 'Cluster Wait',       fmt: 'dur',   waitDetail: true, tip: 'Oracle RAC Cluster wait class time (gc cr / gc current)' },
		plsqlMs:          { label: 'PL/SQL Exec Time',   fmt: 'dur',                  tip: 'Time spent executing PL/SQL called by this SQL' },
		pxServers:        { label: 'PX Servers',         fmt: 'count',                tip: 'Total Parallel Execution (PX) server executions' },
		physReadBytes:    { label: 'Physical Read',      fmt: 'bytes', mult: 1,       tip: 'Total physical bytes read from storage (PHYSICAL_READ_BYTES)' },
		physWriteBytes:   { label: 'Physical Write',     fmt: 'bytes', mult: 1,       tip: 'Total physical bytes written to storage (PHYSICAL_WRITE_BYTES)' },
		fetches:          { label: 'Fetches',            fmt: 'count',                tip: 'Total fetch calls performed' },
		loads:            { label: 'Hard Loads',         fmt: 'count',                tip: 'Times the cursor was loaded or reloaded into the shared pool' },
		invalidations:    { label: 'Invalidations',      fmt: 'count',                tip: 'Times the cursor was invalidated in the shared pool' },

		// MySQL / MariaDB (events_statements_summary_by_digest)
		tmpTables:        { label: 'Tmp Tables',         fmt: 'count',                tip: 'Internal temporary tables created in memory or on disk' },
		tmpDiskTables:    { label: 'Tmp Disk Tables',    fmt: 'count',                tip: 'Internal temporary tables spilled to disk' },
		sortMergePasses:  { label: 'Sort Merge Passes',  fmt: 'count',                tip: 'External merge sort passes performed on disk' },
		sortRows:         { label: 'Sort Rows',          fmt: 'count',                tip: 'Total rows sorted' },
		noIndexUsed:      { label: 'No Index Used',      fmt: 'count',                tip: 'Executions that scanned tables without using an index' },
		noGoodIndexUsed:  { label: 'No Good Index',      fmt: 'count',                tip: 'Executions where the optimizer found no good index' },
		fullScans:        { label: 'Full Scans',         fmt: 'count',                tip: 'Executions performing a full scan of the first table' },
		fullJoins:        { label: 'Full Joins',         fmt: 'count',                tip: 'Joins performed without indexes' },
		errors:           { label: 'Errors',             fmt: 'count',                tip: 'Executions that produced an SQL error' },
		warnings:         { label: 'Warnings',           fmt: 'count',                tip: 'Executions that produced SQL warnings' },
		maxTimeMs:        { label: 'Max Exec Time',      fmt: 'dur',   noPerExec: true, tip: 'Slowest single execution latency observed in the period' },
		q95Ms:            { label: 'p95 Latency',        fmt: 'dur',   noPerExec: true, tip: '95th percentile execution latency (MySQL 8.0+)' },
		q99Ms:            { label: 'p99 Latency',        fmt: 'dur',   noPerExec: true, tip: '99th percentile execution latency (MySQL 8.0+)' },
		maxMemoryMb:      { label: 'Max Memory',         fmt: 'bytes', mult: 1048576, noPerExec: true, tip: 'Peak memory used by the statement digest (MySQL 8.0.31+)' },

		// IBM Db2 LUW (MON_GET_PKG_CACHE_STMT)
		rowsRead:         { label: 'Rows Read',          fmt: 'count',                tip: 'Total rows read from tables/indexes (compare against Rows Returned)' },
		sortOverflows:    { label: 'Sort Overflows',     fmt: 'count',                tip: 'Sorts that overflowed sortheap and spilled to temp tablespace' },
		poolReadMs:       { label: 'Pool Read Wait',     fmt: 'dur',   waitDetail: true, tip: 'Time waiting for buffer pool synchronous reads' },
		directReadMs:     { label: 'Direct Read Wait',   fmt: 'dur',   waitDetail: true, tip: 'Time waiting for direct reads (LOB/LONG/columnar)' },
		logDiskWaitMs:    { label: 'Log Disk Wait',      fmt: 'dur',   waitDetail: true, tip: 'Time waiting for transaction log disk writes' },
		lockTimeouts:     { label: 'Lock Timeouts',      fmt: 'count',                tip: 'Number of lock timeout errors' },
		deadlocks:        { label: 'Deadlocks',          fmt: 'count',                tip: 'Number of deadlocks involving this statement' },
		lockEscals:       { label: 'Lock Escalations',   fmt: 'count',                tip: 'Times row locks escalated to table locks' },
		execErrors:       { label: 'Exec Errors',        fmt: 'count',                tip: 'Executions that ended with an SQL error' },
		maxExecMs:        { label: 'Max Exec Time',      fmt: 'dur',   noPerExec: true, tip: 'Peak sample execution time recorded' },
		maxPrepTimeMs:    { label: 'Max Prep Time',      fmt: 'dur',   noPerExec: true, tip: 'Longest SQL compilation/prepare time observed' },
		isolation:        { label: 'Isolation',          fmt: 'str',   noPerExec: true, tip: 'Effective Db2 isolation level (CS, RR, RS, UR)' },

		// SAP HANA (M_SQL_PLAN_CACHE)
		cursorMs:         { label: 'Cursor Duration',    fmt: 'dur',                  tip: 'Total cursor open-to-close duration' },
		lockWaitCount:    { label: 'Lock Waits',         fmt: 'count',                tip: 'Number of lock wait occurrences' },
		metaCacheMisses:  { label: 'Meta Cache Misses',  fmt: 'count',                tip: 'Metadata cache misses during statement preparation' },
		maxPlanMemoryKb:  { label: 'Max Plan Memory',    fmt: 'bytes', mult: 1024, noPerExec: true, tip: 'Largest cached plan memory footprint observed' },
		accessedTables:   { label: 'Accessed Tables',    fmt: 'str',   noPerExec: true, tip: 'Tables accessed by this cached plan' },
		tableTypes:       { label: 'Table Types',        fmt: 'str',   noPerExec: true, tip: 'HANA storage types (COLUMN / ROW)' }
	};

	function getExtraMeta(ek) {
		if (EXTRA_META[ek]) return EXTRA_META[ek];
		// Readable fallback for any future extra key
		var nice = String(ek || '').replace(/([A-Z])/g, ' $1').replace(/^./, function (c) { return c.toUpperCase(); });
		var isDur = /Ms$/.test(ek);
		return { label: nice, fmt: isDur ? 'dur' : 'count', tip: 'Vendor metric: ' + ek };
	}

	function fmtExtraVal(ek, v) {
		var m = getExtraMeta(ek);
		if (typeof v !== 'number') return String(v);
		if (m.fmt === 'dur')   return fmtDurationMs(v);
		if (m.fmt === 'bytes') return fmtBytes(v * (m.mult || 1));
		if (m.fmt === 'dec2')  return Math.floor(v) !== v ? v.toFixed(2) : String(v);
		return fmtCount(v);
	}

	function sanitizeSqlCommentVal(v) {
		return String(v === undefined || v === null ? '' : v)
			.replace(/\*\//g, '* /')
			.replace(/[\r\n]+/g, ' ')
			.trim();
	}

	function buildInlineParamComment(p, isPositional) {
		if (!p) return '';
		var parts = [];
		if (p.compile !== undefined && p.compile !== null && String(p.compile).trim() !== '') {
			parts.push('compile=' + sanitizeSqlCommentVal(p.compile));
		}
		if (p.runtime !== undefined && p.runtime !== null && String(p.runtime).trim() !== '') {
			parts.push('runtime=' + sanitizeSqlCommentVal(p.runtime));
		}
		if (!parts.length) return '';
		var tag = isPositional ? 'PreparedStatementParam' : 'Param';
		return ' /** ' + tag + ': ' + parts.join(', ') + ' **/';
	}

	/**
	 * Walks SQL text with a lightweight lexer (skipping single-quoted strings, quoted identifiers,
	 * and line/block comments) and annotates parameter placeholders inline with compile/runtime
	 * values extracted from the captured execution plan:
	 *  1. Named/numbered placeholders matched first (`@P0`, `@1`, `@custId`, `@@@V0_VCHAR1`, `:1`, `:SYS_B_0`, `$1`):
	 *     `<token> /** Param: compile=XXX, runtime=YYY **\/` (protects Postgres JSONB `?` operators)
	 *  2. Positional `?` placeholders (when no named placeholders matched, e.g. JDBC/ODBC/ASE dynamic SQL):
	 *     `? /** PreparedStatementParam: compile=XXX, runtime=YYY **\/`
	 */
	function annotateSqlWithParams(sql, planParams) {
		if (!sql || !Array.isArray(planParams) || planParams.length === 0) return sql;

		// Scan tokens safely outside strings, quoted identifiers, and SQL comments
		function scanSql(src, onToken) {
			var n = src.length;
			var i = 0;
			var out = '';
			while (i < n) {
				var ch = src[i];
				var nx = i + 1 < n ? src[i + 1] : '';

				// Line comment: -- ... \n
				if (ch === '-' && nx === '-') {
					var nl = src.indexOf('\n', i + 2);
					var end = nl < 0 ? n : nl + 1;
					out += src.slice(i, end);
					i = end;
					continue;
				}
				// Block comment: /* ... */
				if (ch === '/' && nx === '*') {
					var ce = src.indexOf('*/', i + 2);
					var endC = ce < 0 ? n : ce + 2;
					out += src.slice(i, endC);
					i = endC;
					continue;
				}
				// Single-quoted string literal ('' escape)
				if (ch === '\'') {
					var j = i + 1;
					while (j < n) {
						if (src[j] === '\'') {
							if (j + 1 < n && src[j + 1] === '\'') { j += 2; continue; }
							j++;
							break;
						}
						j++;
					}
					out += src.slice(i, j);
					i = j;
					continue;
				}
				// Double-quoted identifier ("..." with "" escape)
				if (ch === '"') {
					var jd = i + 1;
					while (jd < n) {
						if (src[jd] === '"') {
							if (jd + 1 < n && src[jd + 1] === '"') { jd += 2; continue; }
							jd++;
							break;
						}
						jd++;
					}
					out += src.slice(i, jd);
					i = jd;
					continue;
				}
				// Bracketed identifier [...]
				if (ch === '[') {
					var jb = src.indexOf(']', i + 1);
					var endB = jb < 0 ? n : jb + 1;
					out += src.slice(i, endB);
					i = endB;
					continue;
				}
				// Backtick identifier `...`
				if (ch === '`') {
					var jk = src.indexOf('`', i + 1);
					var endK = jk < 0 ? n : jk + 1;
					out += src.slice(i, endK);
					i = endK;
					continue;
				}

				var res = onToken(src, i);
				if (res) {
					out += res.text;
					i = res.nextIdx;
				} else {
					out += ch;
					i++;
				}
			}
			return out;
		}

		// 1. First try matching explicit named/numbered placeholders (@P0, @1, @custId, @@@V0_VCHAR1, :1, :SYS_B_0, $1)
		var byName = {};
		planParams.forEach(function (p, idx) {
			var pos = Number(p.pos) || (idx + 1);
			if (p.name) byName[String(p.name).trim().toLowerCase()] = p;
			if (!byName[':' + pos]) byName[':' + pos] = p;
			if (!byName['$' + pos]) byName['$' + pos] = p;
		});

		// Skip leading sp_executesql parameter declaration list: "(@P0 nvarchar(40), @P1 int) SELECT ..."
		var bodyOffset = 0;
		var leadTrim = sql.match(/^\s*\(\s*@/);
		if (leadTrim) {
			var depth = 0;
			var inQ = false;
			for (var k = sql.indexOf('('); k < sql.length; k++) {
				var c = sql[k];
				if (c === '\'') inQ = !inQ;
				else if (!inQ) {
					if (c === '(') depth++;
					else if (c === ')') {
						depth--;
						if (depth === 0) { bodyOffset = k + 1; break; }
					}
				}
			}
		}

		var head = bodyOffset > 0 ? sql.slice(0, bodyOffset) : '';
		var body = bodyOffset > 0 ? sql.slice(bodyOffset)    : sql;
		var namedMatches = 0;

		var annotatedBody = scanSql(body, function (src, idx) {
			var ch = src[idx];
			if (ch !== '@' && ch !== ':' && ch !== '$') return null;
			var prev = idx > 0 ? src[idx - 1] : '';
			// Avoid Postgres type casts (::int), emails, or mid-identifier chars
			if (ch === ':' && (prev === ':' || src[idx + 1] === ':' || /[\w$]/.test(prev))) return null;
			if (ch === '@' && /[\w@]/.test(prev)) return null;
			if (ch === '$' && /[\w$]/.test(prev)) return null;

			var j = idx + 1;
			if (ch === '@') {
				while (j < src.length && src[j] === '@') j++; // ASE @@@V0_VCHAR1
			}
			var startName = j;
			while (j < src.length && /[\w$#]/.test(src[j])) j++;
			if (j === startName) return null;

			var tok = src.slice(idx, j);
			var p = byName[tok.toLowerCase()];
			if (!p) return null;
			namedMatches++;
			var cmt = buildInlineParamComment(p, false);
			return { text: tok + cmt, nextIdx: j };
		});

		if (namedMatches > 0) {
			return head + annotatedBody;
		}

		// 2. Otherwise match positional '?' placeholders (JDBC/ODBC PreparedStatement, ASE dynamic SQL, etc.)
		var byPos = {};
		planParams.forEach(function (p, idx) {
			var pos = Number(p.pos) || (idx + 1);
			if (!byPos[pos]) byPos[pos] = p;
		});
		var qIdx = 0;
		return scanSql(sql, function (src, idx) {
			if (src[idx] !== '?') return null;
			qIdx++;
			var p = byPos[qIdx] || planParams[qIdx - 1];
			var cmt = buildInlineParamComment(p, true);
			return { text: '?' + cmt, nextIdx: idx + 1 };
		});
	}

	function fmtEpochEnd(epochMs, bucketSec) {
		var d = new Date((Number(epochMs) || 0) + (Number(bucketSec) || 300) * 1000);
		var pad = function (x) { return x < 10 ? '0' + x : String(x); };
		return pad(d.getHours()) + ':' + pad(d.getMinutes());
	}

	function fmtAngleCell(row, angleId, aggMode, pg) {
		if (angleId === 'regressed') {
			return '+' + fmtDurationMs(row.extraTimeMs) + (row.deltaAvgX ? ' (' + Number(row.deltaAvgX).toFixed(1) + 'x / exec)' : '');
		}
		if (angleId === 'new' || angleId === 'gone') return fmtDurationMs(row.elapsedMs);
		if (angleId === 'planchange') {
			var pcs = Array.isArray(row.planChanges) ? row.planChanges : [];
			var w = null;
			pcs.forEach(function (c) { if (!w || (c.avgAfterMs - c.avgBeforeMs) * c.execsAfter > (w.avgAfterMs - w.avgBeforeMs) * w.execsAfter) w = c; });
			return w ? fmtDurationMs(w.avgBeforeMs) + ' \u2192 ' + fmtDurationMs(w.avgAfterMs) : '';
		}
		if (angleId === 'share') {
			return (Number(row.maxSharePct) || 0).toFixed(1) + '% (' + (row.maxShareAngle || 'elapsed') + ')';
		}
		if (aggMode === 'share') {
			var pk = 'pct' + angleId.charAt(0).toUpperCase() + angleId.slice(1);
			if (angleId === 'lio') pk = 'pctLio';
			if (angleId === 'pio') pk = 'pctPio';
			return (Number(row[pk]) || 0).toFixed(1) + '%';
		}
		if (aggMode === 'avg' && angleId !== 'execs' && angleId !== 'compile') {
			if (angleId === 'elapsed') return fmtDurationMs(row.avgElapsedMs);
			if (angleId === 'cpu')     return fmtDurationMs(row.avgCpuMs);
			if (angleId === 'wait')    return fmtDurationMs(row.avgWaitMs);
			if (angleId === 'lio')     return withMb(fmtCount(row.avgLio),    row.avgLio,    'lio',   pg);
			if (angleId === 'pio')     return withMb(fmtCount(row.avgPio),    row.avgPio,    'pio',   pg);
			if (angleId === 'write')   return withMb(fmtCount(row.avgWrites), row.avgWrites, 'write', pg);
			if (angleId === 'sort')    return withMb(Number(row.avgSortSpill || 0).toFixed(1), row.avgSortSpill, 'sort', pg);
		}
		if (angleId === 'elapsed') return fmtDurationMs(row.elapsedMs);
		if (angleId === 'cpu')     return fmtDurationMs(row.cpuMs);
		if (angleId === 'wait')    return fmtDurationMs(row.waitMs);
		if (angleId === 'lio')     return withMb(fmtCount(row.lio),       row.lio,       'lio',   pg);
		if (angleId === 'pio')     return withMb(fmtCount(row.pio),       row.pio,       'pio',   pg);
		if (angleId === 'write')   return withMb(fmtCount(row.writes),    row.writes,    'write', pg);
		if (angleId === 'sort')    return withMb(fmtCount(row.sortSpill), row.sortSpill, 'sort',  pg);
		if (angleId === 'compile') {
			return (row.compileCount > 0)
				? fmtCount(row.compileCount)
				: fmtDurationMs(row.compileMs);
		}
		if (angleId === 'execs')   return fmtCount(row.execs);
		return '';
	}

	function rawSortMetric(row, angleId, aggMode) {
		if (angleId === 'share') return Number(row.maxSharePct) || 0;
		if (angleId === 'regressed') return Number(row.extraTimeMs) || 0;
		if (angleId === 'new' || angleId === 'gone') return Number(row.elapsedMs) || 0;
		if (angleId === 'planchange') {
			var best = -Infinity;
			(row.planChanges || []).forEach(function (c) { best = Math.max(best, (Number(c.avgAfterMs) - Number(c.avgBeforeMs)) * (Number(c.execsAfter) || 0)); });
			return best === -Infinity ? 0 : best;
		}
		if (aggMode === 'share') {
			var map = {
				elapsed: row.pctElapsed, cpu: row.pctCpu, wait: row.pctWait,
				lio: row.pctLio, pio: row.pctPio, write: row.pctWrite,
				sort: row.pctSort, compile: row.pctCompile, execs: row.pctExecs
			};
			return Number(map[angleId]) || 0;
		}
		if (aggMode === 'avg' && angleId !== 'execs' && angleId !== 'compile') {
			var amap = {
				elapsed: row.avgElapsedMs, cpu: row.avgCpuMs, wait: row.avgWaitMs,
				lio: row.avgLio, pio: row.avgPio, write: row.avgWrites, sort: row.avgSortSpill
			};
			return Number(amap[angleId]) || 0;
		}
		var tmap = {
			elapsed: row.elapsedMs, cpu: row.cpuMs, wait: row.waitMs,
			lio: row.lio, pio: row.pio, write: row.writes, sort: row.sortSpill,
			compile: (row.compileCount > 0 ? row.compileCount : row.compileMs),
			execs: row.execs
		};
		return Number(tmap[angleId]) || 0;
	}

	function sparkFallbackSvg(vals, fullWidth) {
		if (!Array.isArray(vals) || vals.length === 0) return '';
		var max = 0;
		for (var i = 0; i < vals.length; i++) {
			if (vals[i] > max) max = vals[i];
		}
		if (max <= 0) max = 1;
		var w = fullWidth ? 168 : 84;
		var n = vals.length;
		var pts = [];
		for (var j = 0; j < n; j++) {
			var x = n === 1 ? (w / 2) : (2 + (j / (n - 1)) * (w - 4));
			var y = 19 - (vals[j] / max) * 15;
			pts.push(x.toFixed(1) + ',' + y.toFixed(1));
		}
		if (fullWidth) {
			return '<svg viewBox="0 0 ' + w + ' 21" preserveAspectRatio="none" style="width:100%;height:21px;display:block;" aria-hidden="true">'
				+ '<polyline fill="none" stroke="var(--tsq-io)" stroke-width="1.7" points="' + pts.join(' ') + '"/>'
				+ '</svg>';
		}
		return '<svg width="84" height="21" aria-hidden="true">'
			+ '<polyline fill="none" stroke="var(--tsq-io)" stroke-width="1.7" points="' + pts.join(' ') + '"/>'
			+ '</svg>';
	}

	function heatClass(pct) {
		var p = Number(pct) || 0;
		if (p >= 50) return 'tsq-heat-5';
		if (p >= 30) return 'tsq-heat-4';
		if (p >= 15) return 'tsq-heat-3';
		if (p >= 5)  return 'tsq-heat-2';
		if (p >= 1)  return 'tsq-heat-1';
		return '';
	}

	function postToShowplan(vendorKey, planText, sqlText, dbVendor, srv, dbname, extraFields) {
		var routeMap = {
			sqlserver: '/showplan/sqlserver',
			postgres:  '/showplan/postgres',
			ase:       '/showplan/ase',
			oracle:    '/showplan/oracle',
			mysql:     '/showplan/mysql',
			db2:       '/showplan/db2'
		};
		var url = routeMap[vendorKey];
		if (!url) return false;

		var form = document.createElement('form');
		form.method        = 'POST';
		form.action        = url;
		form.target        = '_blank';
		form.acceptCharset = 'UTF-8';
		form.style.display = 'none';

		var fields = {
			plan:     planText || '',
			sql:      sqlText  || '',
			dbVendor: dbVendor || '',
			srv:      srv      || '',
			dbname:   dbname   || ''
		};
		if (extraFields && typeof extraFields === 'object') {
			Object.keys(extraFields).forEach(function (ek) {
				if (extraFields[ek]) fields[ek] = String(extraFields[ek]);
			});
		}
		Object.keys(fields).forEach(function (k) {
			var inp = document.createElement('input');
			inp.type  = 'hidden';
			inp.name  = k;
			inp.value = fields[k];
			form.appendChild(inp);
		});
		document.body.appendChild(form);
		form.submit();
		document.body.removeChild(form);
		return true;
	}

	function sqlDialectForVendor(v) {
		if (v === 'sqlserver' || v === 'ase') return 'tsql';
		if (v === 'postgres') return 'postgresql';
		if (v === 'oracle')   return 'plsql';
		if (v === 'mysql')    return 'mysql';
		if (v === 'db2')      return 'db2';
		return 'sql';
	}

	var _tsqTableInfoTipBound = false;
	// Table info: plain text in data-tooltip. Wait Statistics: data-tooltip-html, HTML that the server builds from our own static texts (wait event dictionaries).
	var TSQ_HOVER_TIP_SELECTOR = '.tsq-tableinfo-wrap [data-tooltip], .tsq-wait-section [data-tooltip-html]';
	function ensureTableInfoHoverTip() {
		if (_tsqTableInfoTipBound || typeof document === 'undefined') return;
		_tsqTableInfoTipBound = true;
		var tip = null;

		function hide() {
			if (tip) tip.style.display = 'none';
		}

		function place(ev) {
			if (!tip || tip.style.display === 'none') return;
			var pad = 12;
			var x = ev.clientX + 14;
			var y = ev.clientY + 14;
			var w = tip.offsetWidth  || 420;
			var h = tip.offsetHeight || 200;
			if (x + w + pad > window.innerWidth)  x = Math.max(pad, ev.clientX - w - 14);
			if (y + h + pad > window.innerHeight) y = Math.max(pad, window.innerHeight - h - pad);
			tip.style.left = x + 'px';
			tip.style.top  = y + 'px';
		}

		document.addEventListener('mouseover', function (ev) {
			var target = ev.target && ev.target.closest ? ev.target.closest(TSQ_HOVER_TIP_SELECTOR) : null;
			if (!target) return;
			var html = target.getAttribute('data-tooltip-html');
			var txt  = html ? null : target.getAttribute('data-tooltip');
			if (!html && !txt) return;
			if (!tip) {
				tip = document.createElement('div');
				document.body.appendChild(tip);
			}
			tip.className = 'tsq-tableinfo-tip' + (html ? ' tsq-tip-html' : '');
			if (html) tip.innerHTML = html;
			else      tip.textContent = txt;
			tip.style.display = 'block';
			place(ev);
		});
		document.addEventListener('mousemove', function (ev) {
			if (!tip || tip.style.display === 'none') return;
			var target = ev.target && ev.target.closest ? ev.target.closest(TSQ_HOVER_TIP_SELECTOR) : null;
			if (!target) { hide(); return; }
			place(ev);
		});
		document.addEventListener('mouseout', function (ev) {
			var target = ev.target && ev.target.closest ? ev.target.closest(TSQ_HOVER_TIP_SELECTOR) : null;
			if (target && (!ev.relatedTarget || !target.contains(ev.relatedTarget))) hide();
		});
		document.addEventListener('scroll', hide, true);
	}

	/**
	 * Per-vendor waits that start UNCHECKED by default in Wait Statistics so idle,
	 * sleep, or parallel thread-coordination waits do not swamp Share %.
	 * Users can toggle any wait row on/off; only diffs from these defaults are
	 * persisted per vendor in localStorage (`tsq.waitFilterOverrides`).
	 */
	var DEFAULT_EXCLUDED_WAITS = {
		ase: {
			ids: {
				250: 'SPID idle time waiting for incoming network data from the client',
				260: 'Intentional WAITFOR DELAY/TIME sleep (not a server bottleneck)',
				178: 'Idle network listener waiting for client connection requests',
				179: 'Idle network handler waiting while no network I/O is required'
			},
			names: {}
		},
		sqlserver: {
			ids: {
				16: 'SQL Server Parallelism waits (CXPACKET / CXCONSUMER / exchange) accumulate across worker threads and often mask the true bottleneck',
				11: 'Idle / background sleep waits (SLEEP_*, LAZYWRITER_SLEEP, CHECKPOINT_QUEUE, etc.)',
				18: 'Intentional User Wait (WAITFOR / WAIT_FOR_RESULTS / BROKER_RECEIVE_WAITFOR)'
			},
			names: {
				'parallelism': 'SQL Server Parallelism waits (CXPACKET / CXCONSUMER / exchange) accumulate across worker threads and often mask the true bottleneck',
				'idle':        'Idle / background sleep waits (SLEEP_*, LAZYWRITER_SLEEP, CHECKPOINT_QUEUE, etc.)',
				'user wait':   'Intentional User Wait (WAITFOR / WAIT_FOR_RESULTS / BROKER_RECEIVE_WAITFOR)'
			}
		},
		oracle: {
			ids: {},
			names: {
				'idle':                        'Oracle Idle wait class',
				'sql*net message from client': 'Idle wait for next request from client',
				'px idle wait':                'Parallel execution slave idle wait',
				'px deq: execution msg':       'Parallel execution coordination wait',
				'px deq: table q normal':      'Parallel execution table queue wait',
				'px deq credit: send blkd':    'Parallel execution flow-control wait'
			},
			classes: {
				'idle': 'Oracle Idle wait class'
			}
		},
		postgres: {
			ids: {},
			names: {
				'clientread':              'Idle wait for next query from client',
				'activity':                'Background process idle activity loop',
				'idle':                    'Idle wait',
				'ipc:parallelfinish':      'Parallel worker finish coordination wait',
				'ipc:executegather':       'Parallel Gather coordination wait',
				'ipc:messagequeuereceive': 'Parallel worker message queue wait'
			},
			classes: {
				'activity': 'Background process idle activity loop',
				'idle':     'Idle wait'
			}
		},
		db2: {
			ids: {},
			names: {
				'client idle wait':          'Idle wait for next request from client',
				'client_idle_wait_time':     'Idle wait for next request from client',
				'uow_client_idle_wait_time': 'Idle wait between statements in unit of work'
			}
		},
		mysql: {
			ids: {},
			names: {
				'idle':                                 'Idle wait for next request from client',
				'wait/io/socket/sql/client_connection': 'Idle socket wait for client request'
			}
		},
		hana: {
			ids: {},
			names: {
				'idle':        'Idle wait',
				'networkread': 'Idle network read wait for client input'
			}
		}
	};

	function extractAseWaitId(w) {
		if (!w) return -1;
		if (w.waitCategoryId !== undefined && w.waitCategoryId !== null && w.waitCategoryId !== '' && Number(w.waitCategoryId) >= 0) {
			return Number(w.waitCategoryId);
		}
		var m = /^\[(\d+)\]/.exec(String(w.category || '').trim());
		return m ? Number(m[1]) : -1;
	}

	function getWaitItemKey(vendorKey, w) {
		if (!w) return '';
		var vk      = String(vendorKey || '').toLowerCase();
		var normCat = String(w.category || '').trim().toLowerCase();
		if (vk === 'ase') {
			var aseId = extractAseWaitId(w);
			if (aseId >= 0) return 'id:' + aseId;
			return 'cat:' + normCat;
		}
		if (vk === 'sqlserver') {
			if (w.isParallel) return 'cat:parallelism';
			if (normCat && !/^category\s+\d+$/.test(normCat)) return 'cat:' + normCat;
			if (w.waitCategoryId !== undefined && w.waitCategoryId !== null && w.waitCategoryId !== '' && Number(w.waitCategoryId) >= 0) {
				return 'id:' + Number(w.waitCategoryId);
			}
		}
		return 'cat:' + normCat;
	}

	function getDefaultExcludedReason(vendorKey, w) {
		if (!w) return '';
		var vk  = String(vendorKey || '').toLowerCase();
		var cfg = DEFAULT_EXCLUDED_WAITS[vk];
		if (!cfg) return '';
		if (vk === 'ase') {
			var aseId = extractAseWaitId(w);
			if (aseId >= 0 && cfg.ids && cfg.ids[aseId]) return cfg.ids[aseId];
		}
		if (vk === 'sqlserver' && w.isParallel && cfg.names && cfg.names.parallelism) {
			return cfg.names.parallelism;
		}
		if (w.waitCategoryId !== undefined && w.waitCategoryId !== null && w.waitCategoryId !== '') {
			var cid = Number(w.waitCategoryId);
			if (cid >= 0 && cfg.ids && cfg.ids[cid]) return cfg.ids[cid];
		}
		var normCat = String(w.category || '').trim().toLowerCase();
		if (normCat && cfg.names && cfg.names[normCat]) return cfg.names[normCat];
		var normCls = String(w.waitClass || '').trim().toLowerCase();
		if (normCls && cfg.classes && cfg.classes[normCls]) return cfg.classes[normCls];
		return '';
	}

	function loadWaitOverrides() {
		var raw = loadPref('tsq.waitFilterOverrides', '');
		if (raw) {
			try {
				var parsed = JSON.parse(raw);
				if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
					return parsed;
				}
			} catch (e) { /* fall through */ }
		}
		// One-time migration from legacy ASE [250] boolean pref
		var legacy250 = loadPref('tsq.includeAseWait250', '');
		if (legacy250 === 'true') {
			return { ase: { 'id:250': true } };
		}
		return {};
	}

	function saveWaitOverrides(overrides) {
		try {
			var cleaned = {};
			if (overrides && typeof overrides === 'object') {
				Object.keys(overrides).forEach(function (vk) {
					var vm = overrides[vk];
					if (!vm || typeof vm !== 'object') return;
					var sub = {};
					var hasAny = false;
					Object.keys(vm).forEach(function (k) {
						if (typeof vm[k] === 'boolean') {
							sub[k] = vm[k];
							hasAny = true;
						}
					});
					if (hasAny) cleaned[vk] = sub;
				});
			}
			savePref('tsq.waitFilterOverrides', JSON.stringify(cleaned));
		} catch (e) { /* ignore */ }
	}

	function applyWaitOverride(overrides, vendorKey, waitKey, checked, defaultIncluded) {
		var vk = String(vendorKey || '').toLowerCase();
		if (!vk || !waitKey || !overrides) return;
		if (!overrides[vk] || typeof overrides[vk] !== 'object') {
			overrides[vk] = {};
		}
		if (checked === defaultIncluded) {
			delete overrides[vk][waitKey];
			if (Object.keys(overrides[vk]).length === 0) {
				delete overrides[vk];
			}
		} else {
			overrides[vk][waitKey] = !!checked;
		}
	}

	/**
	 * Computes the display & filtered model for Wait Statistics:
	 *  - Keeps ALL rows in order (so unchecked rows stay visible and can be re-checked)
	 *  - Recomputes Share % across ONLY the included (checked) rows to sum to 100%
	 *  - Tracks excluded names, counts, and whether any row differs from vendor defaults
	 */
	function computeWaitStatsView(rawWs, vendorKey, waitOverrides) {
		if (!Array.isArray(rawWs) || rawWs.length === 0) {
			return {
				rows: [], includedRows: [], includedCount: 0, excludedCount: 0,
				includedTotalMs: 0, allTotalMs: 0, excludedNames: [], hasCustomOverrides: false
			};
		}
		var vk = String(vendorKey || '').toLowerCase();
		var vm = (waitOverrides && typeof waitOverrides === 'object') ? waitOverrides[vk] : null;

		var includedTotalMs = 0;
		var allTotalMs      = 0;
		var hasCustomOnRows = false;
		var prelim = rawWs.map(function (w, idx) {
			var ms        = Math.max(0, Number(w.waitMs) || 0);
			var waitKey   = getWaitItemKey(vk, w);
			var defReason = getDefaultExcludedReason(vk, w);
			var defInc    = !defReason;
			var hasOvr    = !!(vm && typeof vm[waitKey] === 'boolean');
			var included  = hasOvr ? vm[waitKey] : defInc;
			if (included !== defInc) hasCustomOnRows = true;
			allTotalMs += ms;
			if (included) includedTotalMs += ms;
			return {
				raw: w,
				rawIdx: idx,
				waitKey: waitKey,
				defaultExcludedReason: defReason,
				defaultIncluded: defInc,
				included: included,
				waitMs: ms
			};
		});

		var rows          = [];
		var includedRows  = [];
		var excludedNames = [];
		prelim.forEach(function (item) {
			var pct = (item.included && includedTotalMs > 0)
				? Math.round((1000 * item.waitMs) / includedTotalMs) / 10
				: 0;
			var rowObj = Object.assign({}, item.raw, {
				rawIdx: item.rawIdx,
				waitKey: item.waitKey,
				defaultExcludedReason: item.defaultExcludedReason,
				defaultIncluded: item.defaultIncluded,
				included: item.included,
				pct: pct
			});
			rows.push(rowObj);
			if (item.included) {
				includedRows.push(rowObj);
			} else {
				excludedNames.push(String(item.raw.category || item.waitKey));
			}
		});

		return {
			rows: rows,
			includedRows: includedRows,
			includedCount: includedRows.length,
			excludedCount: excludedNames.length,
			includedTotalMs: includedTotalMs,
			allTotalMs: allTotalMs,
			excludedNames: excludedNames,
			hasCustomOverrides: hasCustomOnRows
		};
	}

	/**
	 * Builds the structured workloadData object ({begin, intervalMin, rows}) consumed by
	 * dbxLlmAdvice.buildWorkloadProfile() as well as Showplan's POSTed workloadData field,
	 * capturing every relevant metric, share %, plan breakdown, and per-bucket sparkSeries
	 * from the current Top SQL Explorer view.
	 */
	function buildWorkloadDataObject(data, row, viewCtx, detail) {
		if (!row) return null;
		data    = data    || {};
		viewCtx = viewCtx || {};
		detail  = detail  || null;

		var tl = Array.isArray(data.timeline) ? data.timeline : [];
		var beginStr = (tl.length > 0 && tl[0].ts) ? String(tl[0].ts).slice(0, 16) : String(data.startTime || '').slice(0, 16);
		var intervalMin = Math.max(1, Math.round((Number(data.bucketSec) || 600) / 60));
		var angleLabels = data.angleLabels || {};
		var unitNotes   = data.unitNotes   || {};
		var supAngles   = Array.isArray(data.supportedAngles) ? data.supportedAngles : [];
		var seriesMap   = (row.sparkSeries && typeof row.sparkSeries === 'object') ? row.sparkSeries : {};

		function angleTitle(id, fallback) {
			return angleLabels[id] || fallback || id;
		}
		function toCsv(arr) {
			return (Array.isArray(arr) && arr.length > 0) ? arr.join(',') : '';
		}
		function hasNonZero(arr) {
			if (!Array.isArray(arr)) return false;
			for (var i = 0; i < arr.length; i++) {
				if ((Number(arr[i]) || 0) !== 0) return true;
			}
			return false;
		}

		var rows = [];

		// 1. Window, Source & Current View context
		var winDesc = (data.startTime || '') + ' -> ' + (data.endTime || '')
			+ (data.sourceTable ? ' (source: ' + data.sourceTable + ')' : '');
		if (data.coverageComplete === false && data.coverageNote) {
			winDesc += ' [' + data.coverageNote + ']';
		}
		rows.push({ k: 'Window', n: winDesc });

		var viewParts = [];
		if (viewCtx.rankAngleLabel) viewParts.push('Ranked by ' + viewCtx.rankAngleLabel + ' (' + (viewCtx.aggModeLabel || data.aggMode || 'total') + ')');
		if (viewCtx.rankPos > 0)    viewParts.push('Rank #' + viewCtx.rankPos + ' of ' + (data.totalMatched || viewCtx.totalRows || '?') + ' matched statements');
		if (viewCtx.filterDesc)     viewParts.push('Filter: ' + viewCtx.filterDesc);
		if (viewParts.length) {
			rows.push({ k: 'Current View', n: viewParts.join('; ') });
		}

		// 2. Statement Identity, Parent Procedure/Object & Badges
		var idParts = [];
		if (row.statementId)  idParts.push((data.idLabel || 'ID') + '=' + row.statementId);
		if (row.dbname)       idParts.push('Database=' + row.dbname);
		if (row.schemaOrUser) idParts.push('User/Schema=' + row.schemaOrUser);
		if (row.objectName)   idParts.push('Parent Procedure/Object=' + row.objectName);
		if (row.firstSeen || row.lastSeen) {
			idParts.push('Seen=' + (row.firstSeen || '?') + ' .. ' + (row.lastSeen || '?') + ' (' + (row.sampleCount || 0) + ' samples)');
		}
		var flags = [];
		if (row.inFlight)         flags.push('IN-FLIGHT (currently executing)');
		if (row.newlyCompiled)    flags.push('Newly compiled in window');
		if (row.planRegressed)    flags.push('PLAN REGRESSION DETECTED (>=2x avg latency spread across plans)');
		if ((row.planCount || 1) > 1) flags.push(row.planCount + ' distinct execution plans observed');
		if (flags.length) idParts.push('Flags: ' + flags.join(', '));
		if (idParts.length) {
			rows.push({ k: 'Statement Context', n: idParts.join(' | ') });
		}

		// 3. Multi-Angle Workload Share (%) & CPU/Wait Split
		var cpuPct  = row.elapsedMs > 0 ? Math.min(100, Math.round((row.cpuMs / row.elapsedMs) * 100)) : 0;
		var waitPct = Math.max(0, 100 - cpuPct);
		var shareParts = [
			'Max Share ' + Number(row.maxSharePct || 0).toFixed(1) + '% (' + (row.maxShareAngle || 'elapsed') + ')',
			'Elapsed ' + Number(row.pctElapsed || 0).toFixed(1) + '%',
			'CPU ' + Number(row.pctCpu || 0).toFixed(1) + '%',
			angleTitle('wait', 'Wait') + ' ' + Number(row.pctWait || 0).toFixed(1) + '%'
		];
		if (Number(row.pctLio)     > 0) shareParts.push(angleTitle('lio', 'Logical IO') + ' ' + Number(row.pctLio).toFixed(1) + '%');
		if (Number(row.pctPio)     > 0) shareParts.push(angleTitle('pio', 'Physical IO') + ' ' + Number(row.pctPio).toFixed(1) + '%');
		if (Number(row.pctWrite)   > 0) shareParts.push(angleTitle('write', 'Writes') + ' ' + Number(row.pctWrite).toFixed(1) + '%');
		if (Number(row.pctSort)    > 0) shareParts.push(angleTitle('sort', 'Temp/Sorts') + ' ' + Number(row.pctSort).toFixed(1) + '%');
		if (Number(row.pctCompile) > 0) shareParts.push(angleTitle('compile', 'Compiles') + ' ' + Number(row.pctCompile).toFixed(1) + '%');
		if (Number(row.pctExecs)   > 0) shareParts.push('Executions ' + Number(row.pctExecs).toFixed(1) + '%');
		shareParts.push('Statement elapsed split: CPU ' + cpuPct + '% vs Wait ' + waitPct + '%');
		rows.push({ k: 'Workload Share (% of all SQL)', n: shareParts.join(', ') });

		// 3b. How much of the window / the host's CPUs the statement used (a feel for its weight on the server)
		var winUse = windowUsage(data, row, viewCtx && viewCtx.cpuCount);
		if (winUse) {
			rows.push({ k: 'Share of Window / Host CPU', n: 'Elapsed: ' + winUse.elapsedText
				+ (supAngles.length === 0 || supAngles.indexOf('cpu') >= 0
					? '; CPU: ' + (winUse.cpuCapText ? winUse.cpuCapText + ' = ' : '') + winUse.cpuBusyText + (winUse.cpus ? '' : ' (CPU count not known)')
					: '') });
		}

		// 4. Overall Server SQL Activity in Window (so LLM sees server-wide CPU vs Wait vs IO pressure)
		if (tl.length > 0) {
			var totSrvCpu = 0, totSrvWait = 0, totSrvPio = 0, totSrvEx = 0;
			for (var ti = 0; ti < tl.length; ti++) {
				totSrvCpu  += Number(tl[ti].cpuMs)  || 0;
				totSrvWait += Number(tl[ti].waitMs) || 0;
				totSrvPio  += Number(tl[ti].pio)    || 0;
				totSrvEx   += Number(tl[ti].execs)  || 0;
			}
			var srvSplitTot = Math.max(0.001, totSrvCpu + totSrvWait);
			rows.push({
				k: 'Server SQL Totals in Window',
				n: 'CPU ' + fmtDurationMs(totSrvCpu) + ' (' + Math.round((totSrvCpu / srvSplitTot) * 100) + '%), '
					+ 'Wait/Lock ' + fmtDurationMs(totSrvWait) + ' (' + Math.round((totSrvWait / srvSplitTot) * 100) + '%), '
					+ 'Physical IO ' + fmtCount(totSrvPio) + ', Total Executions ' + fmtCount(totSrvEx)
			});
		}

		// 5. Observed Plans Breakdown (especially important when multiple plans exist)
		if (Array.isArray(row.plans) && row.plans.length > 0) {
			var pDescs = row.plans.map(function (p) {
				var avgL = p.execs > 0 ? fmtCount(p.lio / p.execs) : fmtCount(p.lio);
				return p.planId + ' [execs=' + fmtCount(p.execs)
					+ ', avgElapsed=' + fmtDurationMs(p.avgElapsedMs)
					+ ', totalCpu=' + fmtDurationMs(p.cpuMs)
					+ ', avgLio=' + avgL
					+ (p.lastSeen ? ', lastSeen=' + p.lastSeen : '') + ']';
			});
			rows.push({
				k: 'Observed Plans (' + row.plans.length + (row.planRegressed ? ', REGRESSED' : '') + ')',
				n: pDescs.join(' ; ')
			});
		}

		// 6. Core Metrics + Per-Bucket Time Series
		rows.push({
			k: 'Executions',
			t: fmtCount(row.execs),
			a: '',
			u: 'execs',
			v: toCsv(seriesMap.execs || row.sparkExecs)
		});
		rows.push({
			k: 'Elapsed Time',
			c: 'elapsedMs',
			t: fmtDurationMs(row.elapsedMs) + ' (' + Number(row.pctElapsed || 0).toFixed(1) + '% share)',
			a: fmtDurationMs(row.avgElapsedMs),
			u: 'ms',
			v: toCsv(seriesMap.elapsed || row.sparkElapsedMs)
		});
		if (hasNonZero(seriesMap.avgElapsed || row.sparkAvgMs)) {
			rows.push({
				k: 'Avg Latency per Execution',
				c: 'avgElapsedMs',
				t: 'n/a',
				a: fmtDurationMs(row.avgElapsedMs),
				u: 'ms',
				v: toCsv(seriesMap.avgElapsed || row.sparkAvgMs)
			});
		}
		if (supAngles.length === 0 || supAngles.indexOf('cpu') >= 0) {
			rows.push({
				k: 'CPU Time',
				c: 'cpuMs',
				t: fmtDurationMs(row.cpuMs) + ' (' + Number(row.pctCpu || 0).toFixed(1) + '% share)',
				a: fmtDurationMs(row.avgCpuMs),
				u: 'ms',
				v: toCsv(seriesMap.cpu)
			});
		}
		if (supAngles.length === 0 || supAngles.indexOf('wait') >= 0) {
			rows.push({
				k: angleTitle('wait', 'Wait / Lock Time'),
				c: 'waitMs',
				t: fmtDurationMs(row.waitMs) + ' (' + Number(row.pctWait || 0).toFixed(1) + '% share)',
				a: fmtDurationMs(row.avgWaitMs),
				u: 'ms',
				v: toCsv(seriesMap.wait)
			});
		}
		if ((Number(row.lio) || 0) > 0 || hasNonZero(seriesMap.lio)) {
			var lioUnit = unitNotes.lio || '';
			rows.push({
				k: angleTitle('lio', 'Logical IO'),
				c: lioUnit || 'lio',
				t: fmtCount(row.lio) + ' (' + Number(row.pctLio || 0).toFixed(1) + '% share)',
				a: fmtCount(row.avgLio),
				u: lioUnit,
				v: toCsv(seriesMap.lio)
			});
		}
		if ((Number(row.pio) || 0) > 0 || hasNonZero(seriesMap.pio)) {
			var pioUnit = unitNotes.pio || '';
			rows.push({
				k: angleTitle('pio', 'Physical IO'),
				c: pioUnit || 'pio',
				t: fmtCount(row.pio) + ' (' + Number(row.pctPio || 0).toFixed(1) + '% share)',
				a: fmtCount(row.avgPio),
				u: pioUnit,
				v: toCsv(seriesMap.pio)
			});
		}
		if ((Number(row.writes) || 0) > 0 || hasNonZero(seriesMap.write)) {
			var wrUnit = unitNotes.write || '';
			rows.push({
				k: angleTitle('write', 'Writes / WAL'),
				c: wrUnit || 'writes',
				t: fmtCount(row.writes) + ' (' + Number(row.pctWrite || 0).toFixed(1) + '% share)',
				a: fmtCount(row.avgWrites),
				u: wrUnit,
				v: toCsv(seriesMap.write)
			});
		}
		if ((Number(row.sortSpill) || 0) > 0 || hasNonZero(seriesMap.sort)) {
			var stUnit = unitNotes.sort || '';
			rows.push({
				k: angleTitle('sort', 'Sorts / Tempdb Spills'),
				c: stUnit || 'sortSpill',
				t: fmtCount(row.sortSpill) + ' (' + Number(row.pctSort || 0).toFixed(1) + '% share)',
				a: Number(row.avgSortSpill || 0).toFixed(1),
				u: stUnit,
				v: toCsv(seriesMap.sort)
			});
		}
		if ((Number(row.compileCount) || 0) > 0 || (Number(row.compileMs) || 0) > 0 || hasNonZero(seriesMap.compile)) {
			var useCnt = (Number(row.compileCount) || 0) > 0;
			rows.push({
				k: angleTitle('compile', 'Compilations'),
				c: useCnt ? 'compileCount' : 'compileMs',
				t: (useCnt ? fmtCount(row.compileCount) : fmtDurationMs(row.compileMs))
					+ ((Number(row.compileCount) > 0 && Number(row.compileMs) > 0) ? ' (plan time ' + fmtDurationMs(row.compileMs) + ')' : ''),
				a: '',
				u: useCnt ? 'compiles' : 'ms',
				v: toCsv(seriesMap.compile)
			});
		}
		if ((Number(row.rows) || 0) > 0 || hasNonZero(seriesMap.rows)) {
			var rowsLbl = ROWS_LABELS[data.vendor] || 'Rows Processed / Returned';
			rows.push({
				k: rowsLbl,
				c: 'rows',
				t: fmtCount(row.rows),
				a: fmtCount(row.avgRows),
				u: 'rows',
				v: hasNonZero(seriesMap.rows) ? toCsv(seriesMap.rows) : ''
			});
		}

		// 7. Per-Statement Wait Statistics Breakdown (SQL Server Query Store, Oracle, Db2, ASE, Postgres I/O)
		var rawWaitStats = (Array.isArray(row.waitStats) && row.waitStats.length > 0)
			? row.waitStats
			: ((detail && Array.isArray(detail.waitStats) && detail.waitStats.length > 0) ? detail.waitStats : []);
		var effWaitSrc     = row.waitStatsSource || (detail && detail.waitStatsSource) || '';
		var effWaitVendor  = (data && data.vendor) || (detail && detail.vendor) || '';
		var isAseSpidWaits = effWaitSrc.indexOf('MonSqlCapWaitInfo') >= 0;
		var waitView       = computeWaitStatsView(rawWaitStats, effWaitVendor, viewCtx && viewCtx.waitOverrides);
		var effWaitStats   = waitView.includedRows;
		if (effWaitStats.length > 0) {
			var wDescs = effWaitStats.slice(0, 12).map(function (w) {
				return w.category
					+ ' (' + Number(w.pct || 0).toFixed(1) + '%, total=' + fmtDurationMs(w.waitMs)
					+ ', avg=' + fmtDurationMs(w.avgWaitMs)
					+ (Number(w.maxWaitMs) > 0 ? ', max=' + fmtDurationMs(w.maxWaitMs) : '')
					+ (Number(w.waitCount) > 0 ? ', waits=' + fmtCount(w.waitCount) : '') + ')';
			});
			var wsLabel = 'Wait Statistics' + (effWaitSrc ? ' [' + effWaitSrc + ']' : '');
			var wsNotes = [];
			if (isAseSpidWaits) {
				wsNotes.push('SPID-level +/-1s approx; be skeptical, may include unrelated waits');
			}
			if (waitView.excludedNames.length > 0) {
				wsNotes.push('excluded: ' + waitView.excludedNames.join(', '));
			}
			if (wsNotes.length > 0) {
				wsLabel += ' (' + wsNotes.join('; ') + ')';
			}
			rows.push({
				k: wsLabel,
				n: wDescs.join(' ; ')
			});
		}

		// 8. Execution Plan Parameters (compile / runtime values when available)
		var pParams = (detail && Array.isArray(detail.planParams)) ? detail.planParams : [];
		if (pParams.length > 0) {
			var ppStrs = pParams.slice(0, 20).map(function (p) {
				var nm = p.name || ('#' + p.pos);
				var vals = [];
				if (p.compile) vals.push('compile=' + p.compile);
				if (p.runtime) vals.push('runtime=' + p.runtime);
				return nm + (p.dataType ? '(' + p.dataType + ')' : '') + ': ' + vals.join(', ');
			});
			rows.push({ k: 'Plan Parameters', n: ppStrs.join(' ; ') });
		}

		// 8b. Sample SQL Text: one real execution with literal values (the SQL text is normalized)
		var smpText = (detail && Array.isArray(detail.sampleSql) && detail.sampleSql.length > 0) ? detail.sampleSql[0].text
			: ((row.sampleText && row.sampleText.trim() !== (row.sqlText || '').trim()) ? row.sampleText : '');
		if (smpText) {
			rows.push({ k: 'Sample SQL Text (one real execution, literal values)', n: String(smpText).replace(/\s+/g, ' ').trim().substring(0, 4000) });
		}

		// 9. Vendor-Specific Extra Metrics from the Current View (clean DSR labels)
		if (row.extras && typeof row.extras === 'object') {
			var grantKb = Number(row.extras.grantKb) || 0;
			var usedKb  = Number(row.extras.usedGrantKb) || 0;
			if (grantKb > 0 && usedKb >= 0) {
				var grantPct = Math.round((usedKb / grantKb) * 100);
				var avgGrantKb = (Number(row.execs) || 0) > 0 ? Math.round(grantKb / Number(row.execs)) : Math.round(grantKb);
				var avgUsedKb  = (Number(row.execs) || 0) > 0 ? Math.round(usedKb  / Number(row.execs)) : Math.round(usedKb);
				rows.push({
					k: 'Memory Grant Efficiency',
					n: 'Used ' + fmtCount(usedKb) + ' KB of ' + fmtCount(grantKb) + ' KB total granted (' + grantPct + '% utilized; avg ' + fmtCount(avgUsedKb) + ' KB used / ' + fmtCount(avgGrantKb) + ' KB granted per exec)'
				});
			}

			Object.keys(row.extras).forEach(function (ek) {
				var meta = getExtraMeta(ek);
				if (meta.hideInGrid) return;
				if (meta.waitDetail && rawWaitStats.length > 0) return;
				var ev = row.extras[ek];
				if (ev === 0 || ev === '' || ev === null || typeof ev === 'undefined') return;
				if (typeof ev === 'number') {
					var sArr  = seriesMap['extra:' + ek];
					var disp  = fmtExtraVal(ek, ev);
					var perEx = (!meta.noPerExec && (Number(row.execs) || 0) > 0)
						? fmtExtraVal(ek, ev / Number(row.execs))
						: (ek === 'avgDop' ? disp : '');
					var unit  = meta.fmt === 'dur' ? 'ms' : (meta.fmt === 'bytes' ? 'bytes' : '');
					rows.push({
						k: meta.label,
						c: ek,
						t: ek === 'avgDop' ? 'n/a' : disp,
						a: perEx,
						u: unit,
						v: hasNonZero(sArr) ? toCsv(sArr) : ''
					});
				} else {
					rows.push({ k: meta.label, n: String(ev) });
				}
			});
		}

		return {
			begin:       beginStr,
			intervalMin: intervalMin,
			rows:        rows
		};
	}

	function buildWorkloadProfileText(data, row, viewCtx, detail) {
		var wlObj = buildWorkloadDataObject(data, row, viewCtx, detail);
		if (!wlObj) return '';
		if (typeof dbxLlmAdvice !== 'undefined' && typeof dbxLlmAdvice.buildWorkloadProfile === 'function') {
			var built = dbxLlmAdvice.buildWorkloadProfile(wlObj);
			if (built) return built;
		}
		return wlObj.rows.map(function (r) {
			if (r.n) return r.k + ': ' + r.n;
			return r.k + ': Total ' + (r.t || '-') + (r.a ? ', Avg/exec ' + r.a : '');
		}).join('\n');
	}

	/**
	 * Reads current server and time context from graph.html (live, custom range, or History View sample).
	 */
	function resolveGraphPageContext() {
		var srv = '';
		if (typeof _serverList !== 'undefined' && Array.isArray(_serverList) && _serverList.length > 0) {
			srv = _serverList[0];
		}
		var sp = new URLSearchParams(window.location.search);
		if (!srv) {
			var sl = sp.get('sessionName') || sp.get('serverList') || sp.get('srv') || '';
			srv = sl.split(',')[0].trim();
		}

		var rawStart = (typeof getParameter === 'function' ? getParameter('startTime', '') : '') || sp.get('startTime') || '2h';
		var rawEnd   = (typeof getParameter === 'function' ? getParameter('endTime',   '') : '') || sp.get('endTime')   || '';

		// Parse relative window hours (e.g. '2h', '4h', '30m')
		var spanHours = 2;
		var mRel = String(rawStart).trim().match(/^-?(\d+(?:\.\d+)?)([mhd])$/i);
		if (mRel) {
			var num = parseFloat(mRel[1]);
			var unit = mRel[2].toLowerCase();
			spanHours = unit === 'm' ? (num / 60.0) : unit === 'd' ? (num * 24.0) : num;
		}

		// 1) History View active on graph.html -> anchor endTime to _historySampleTs!
		if (typeof isHistoryViewActive === 'function' && isHistoryViewActive()
				&& typeof _historySampleTs === 'string' && _historySampleTs.trim() !== '') {
			var endTsStr = _historySampleTs.trim();
			var parsedEnd = Date.parse(endTsStr.replace(' ', 'T'));
			if (!isNaN(parsedEnd)) {
				var startEpoch = parsedEnd - Math.round(spanHours * 3600 * 1000);
				var d = new Date(startEpoch);
				var pad = function (n) { return n < 10 ? '0' + n : String(n); };
				var compStart = d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate())
					+ ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds());
				return { srv: srv, hours: null, startTime: compStart, endTime: endTsStr };
			}
			return { srv: srv, hours: null, startTime: '-' + spanHours + 'h', endTime: endTsStr };
		}

		// 2) Explicit custom start/end timestamps in graph.html URL
		if (!mRel && rawStart) {
			return {
				srv:       srv,
				hours:     null,
				startTime: rawStart,
				endTime:   rawEnd || (typeof _lastLiveSampleTs === 'string' && _lastLiveSampleTs ? _lastLiveSampleTs : 'now')
			};
		}

		// 3) Live relative window (e.g. startTime=2h or 4h)
		if (rawEnd) {
			return { srv: srv, hours: null, startTime: '-' + spanHours + 'h', endTime: rawEnd };
		}
		return { srv: srv, hours: spanHours, startTime: '', endTime: '' };
	}

	function showHelpModal(hostRoot) {
		var existing = document.getElementById('tsq-help-modal');
		if (existing) {
			existing.remove();
			return;
		}
		var isDark = (document.documentElement.getAttribute('data-theme') === 'dark')
			|| (hostRoot && hostRoot.getAttribute('data-tsq-theme') === 'dark');

		var wrap = document.createElement('div');
		wrap.id = 'tsq-help-modal';
		wrap.className = 'tsq-root tsq-help-backdrop';
		if (isDark) wrap.setAttribute('data-tsq-theme', 'dark');

		wrap.innerHTML = ''
			+ '<div class="tsq-help-dialog" role="dialog" aria-modal="true" aria-label="Top SQL Explorer Help">'
			+   '<div class="tsq-help-header">'
			+     '<strong><i class="fa fa-question-circle"></i> How Top SQL Explorer Works</strong>'
			+     '<button type="button" class="tsq-btn" id="tsq-help-close">Close</button>'
			+   '</div>'
			+   '<div class="tsq-help-body">'
			+     '<h6>1. What This Tool Does</h6>'
			+     '<p>Top SQL Explorer aggregates captured SQL statement metrics directly from the collector\'s Persistent Counter Storage (PCS) over any chosen <b>Period</b> (from 15 minutes up to 30 days, Today/Yesterday, or any <b>Custom Range</b>). When a time window crosses midnight (<code>00:00</code>), the collector automatically opens each day\'s PCS recording database and stitches the numbers and timeline together (marked as a dashed <b>PCS Day Rollover</b> line). If part of the requested period has no PCS recording, available data is shown along with an amber coverage note and shaded timeline region.</p>'
			+     '<h6>2. Views &amp; Timeline Execution Markers</h6>'
			+     '<p><b>View</b> (on the <i>Show / View / Filter</i> line above the angle tabs):</p>'
			+     '<ul>'
			+       '<li><b>Workbench</b>: Interactive two-pane layout. Hover any bar in the <b>SQL Activity Timeline</b> for exact CPU/Wait/IO numbers, or drag across bars to zoom into a spike. <b>Clicking any SQL statement row marks every time bucket on the timeline where that statement executed</b> (violet highlight + execution count callout like <code>42x</code>, plus per-bucket selected SQL stats in the bar tooltip; click the purple <code>Selected: ...</code> pill in the timeline header to toggle the highlight, or click the selected row again to unselect it).</li>'
			+       '<li><b>Share Matrix</b>: Weight-free overview table (same principle as the Daily Summary Report\'s <i>Top SQL Overview</i>). Each column shows the statement\'s <b>percentage share of all captured SQL work</b> in that dimension. Click any column header to sort by that angle, or click a row to open it in the Workbench.</li>'
			+     '</ul>'
			+     '<h6>Server Load: what the server was doing at the same time</h6>'
			+     '<ul>'
			+       '<li><b>Where</b>: the <b>Server Load</b> card above the SQL Activity Timeline (collapse it with the arrow in its header; <b>Hide</b> in its header replaces it with a thin bar, where <b>Show</b> brings it back). It shows graphs DbxCentral recorded for the server, on exactly the same time buckets as the timeline: a spike in one lines up with the other.</li>'
			+       '<li><b>Metrics</b>: choose the graphs (remembered per DBMS vendor). By default only one graph is shown, the host CPU (to save space): add more here. <b>More graphs...</b> at the bottom lists every other graph DbxCentral records for the server (by category, with a filter); a picked graph shows under <i>Other graphs</i> and is removed again by unticking it. OS graphs (CPU, I/O wait, load average, available memory, disk busy) are used when the server has Host Monitoring; otherwise OS CPU is replaced by the DBMS\'s own CPU graph (a warning says so). Greyed graphs are not recorded for this server. Each chart is badged <span class="tsq-sl-badge tsq-sl-badge-os">OS</span> or <span class="tsq-sl-badge tsq-sl-badge-dbms">DBMS</span>; <b>graph.html</b> opens the same graphs for the period.</li>'
			+       '<li><b>Statement CPU</b> (the <i>dotted</i> lines on the CPU charts; hover the button for a short version): the <b>green</b> line is the CPU time of <b>all</b> captured SQL per time bucket (the green CPU part of the SQL Activity Timeline bars), the <b>violet</b> line that of the <b>selected</b> statement only. Both come from the recorded statement statistics, not from the CPU counter of the DBMS engine. When the CPU count of the host is known (Host Monitoring records CPU usage per core; without it the CPU count the DBMS reports: Oracle V$OSSTAT NUM_CPUS, SQL Server scheduler_count, also on the SQL Server CPU chart), they are drawn as <b>% of the host CPU capacity</b> (CPU seconds / (bucket seconds * CPUs)) on the host CPU charts, on the same 0-100 % axis: the gap between the host CPU and the green line is CPU used by something else (SQL still running or below the top-N cut-off, DBMS background work, the OS, other programs), and the violet line shows how much of the host the selected statement used. Without the CPU count they are drawn paler, as a <b>relative shape, not %</b>, on all CPU charts: the busiest bucket at 80 % of the chart height, so only <i>when</i> they go up and down can be compared with the CPU line, not their height (the tooltip then shows CPU seconds). The CPU of a statement is counted when it finishes, so a long statement can show above the host CPU in one bucket. The tooltip shows the values. <i>Dashed</i> lines are the 2nd and 3rd series of a graph (e.g. allocated next to used worker threads), named with a line sample in the chart title.</li>'
			+       '<li><b>Linked to the timeline</b>: hovering a chart marks the same bucket everywhere and adds the metric values to the tooltip, the selected SQL\'s buckets are shaded (when it ran in less than 60 % of them), and dragging across a chart zooms like on the timeline.</li>'
			+       '<li><b>Layout</b>: <i>Stacked</i> (one chart per metric, &#x2715; on a chart removes it) or <i>Overlay</i> (one chart: % graphs on 0-100 %, the others each on 0 to its own maximum). Rates and % are averaged per bucket; counts and peaks (disk busy, blocking locks, connections, waiting workers, oldest transaction...) show the bucket\'s maximum.</li>'
			+       '<li><b>Resolution</b>: <i>Avg</i> (one value per bucket, as above: on long periods a short spike is evened out, a 1-minute 100 % CPU spike in a 30-minute bucket shows as a few %), <i>Peaks</i> (the average line plus a light band up to the highest sample in each bucket: a spike is seen at any period length, but not exactly when in the bucket) or <i>Full</i> (the default: every recorded sample on the time axis, as in graph.html: the exact time and shape of each spike; on periods over about 33 hours the highest sample per few minutes). Peaks and Full show <i>avg &uarr;peak</i> in the chart and both in the tooltip; Full also the sample at the mouse (dashed line). The SQL timeline stays per bucket: to see which statements ran in a spike, drag across it to zoom in. In Full the Statement CPU lines are not shown (they are per bucket). One spike can raise the scale of a count graph.</li>'
			+     '</ul>'
			+     '<h6>3. Aggregation Modes: Total vs. Avg / Exec vs. % Share</h6>'
			+     '<p><b>Show</b> (the <i>Show / View / Filter</i> line above the angle tabs):</p>'
			+     '<ul>'
			+       '<li><b>Total</b>: Ranks and displays the sum across all executions in the window &mdash; best for finding what consumed the most overall server capacity.</li>'
			+       '<li><b>Avg / Exec</b>: Divides each metric by execution count &mdash; best for spotting slow individual executions that ran only a few times.</li>'
			+       '<li><b>% Share</b>: Displays each statement\'s percentage of the window total for the selected angle.</li>'
			+     '</ul>'
			+     '<h6>4. Active In-Flight SQL &amp; New Rows Handling</h6>'
			+     '<ul>'
			+       '<li><b>Running now</b> (Filter &rarr; Only statements: <i>Show</i> / <i>Hide</i> / <i>Only</i>): Plan-cache views (<code>dm_exec_query_stats</code>, <code>pg_stat_statements</code>, etc.) only update after an execution finishes. <i>Show</i> (the default) also merges currently running statements from <code>CmActiveStatements</code> (badged <span class="tsq-badge tsq-badge-err">IN-FLIGHT</span>) so stuck runaway queries are never missed; <i>Hide</i> leaves them out (not read at all); <i>Only</i> shows only them.</li>'
			+       '<li><b>Literal SQL (SQL Server)</b>: the same statement with different constants (<code>where id = 1</code>, <code>where id = 10</code> ...) has one text per variant but one <code>query_hash</code>. The Plan Cache source is one row per <code>query_hash</code>; in Query Store each text has its own <code>query_id</code>, and <b>Group literal variants</b> (on by default) makes it one row per <code>query_hash</code> too. A <span class="tsq-badge">N variants</span> badge shows how many texts a row holds; at the Daily Summary Report\'s threshold (<code>DailySummaryReport.SqlServerLiteralSql.minPlanCount</code>, 10) it says <span class="tsq-badge tsq-badge-warn">Literal SQL</span>. Note: SQL Server already parameterizes simple statements itself (they are one text with <code>@1</code>); with <i>optimize for ad hoc workloads</i> a variant\'s first run is only a plan stub without statistics; and the collector\'s filter (<code>CmExecQueryStats.sample.extraWhereClause</code>) can leave out cheap variants. Query Store has the first runs too, but its capture mode AUTO (the default) leaves out rare, cheap statements.</li>'
			+       '<li><b>New Rows (Auto / Strict Diff / Include All)</b>: When a cached plan appears for the first time in a PCS diff sample, its raw DBMS counters hold cumulative totals since the plan was compiled. <b>Strict Diff</b> skips all first-seen rows; <b>Auto</b> (recommended) keeps first-seen rows only when their compile/first-seen timestamp falls inside the sample window (essential for ad-hoc, Data Warehouse, and <code>RECOMPILE</code> queries, badged <span class="tsq-badge">new</span>) while excluding old cached plans; <b>Include All</b> includes every diff row.</li>'
			+       '<li><b>Filter</b> (the line above the angle tabs): Database (click once for <i>only this one</i>, again for <i>not this one</i>, again for off; several can be picked), user (Postgres; SQL Server procedures: schema; HANA): click a user once for <i>only this one</i>, again for <i>not this one</i>, again for off; Hide DbxTune SQL; procedure / package contains / does not contain (where the source records one); only statements with plan changes or Literal SQL; running now: show / hide / only; Figures: conditions such as <i>Avg Elapsed Time &gt; 500 ms</i> or <i>Total Logical IO &gt; 1M</i> (times in ms or 2s / 1.5min, counts with K / M / G, pages also as MB). Database, user, DbxTune SQL and Figures are done by the collector, so the figures are of those statements only (the shares of Figures stay of all statements). Each active filter is a button: click it to change it, &times; to remove it. They are in the URL; users and the others are remembered per server.</li>'
			+       '<li><b>Hide DbxTune SQL</b> (in the Filter, off by default): leaves out the SQL DbxTune itself runs to monitor the server (statements with a comment like <code>/* SqlServerTune:CmDatabases */</code>).</li>'
			+     '</ul>'
			+     '<h6>Compare to: compare with an earlier period</h6>'
			+     '<ul>'
			+       '<li><b>Where</b>: at the end of the tab row, <b>Compare to [none / same time yesterday / same time last week / Custom Date/Time...]</b>, followed by the <b>Regressed</b>, <b>New</b> and <b>Gone</b> tabs. Clicking one of the three tabs while it is <i>none</i> compares with yesterday. The choice is kept in the URL (<code>&amp;compare=1d</code>, <code>7d</code>, or <code>compare=custom&amp;cmpStartTime=...</code>).</li>'
			+       '<li><b>The compare period</b> is the same window length moved back 1 day, 7 days, or starting at any <b>Custom Date/Time</b> you pick (the end time is automatically calculated to match the active Period\'s exact duration). The timeline header shows both windows.</li>'
			+       '<li><b>On every tab</b>: <i>Avg / Exec</i> also shows <i>then</i> (red when 2x or more slower), statements that did not run then get a <span class="tsq-badge">not then</span> badge, and the timeline draws the selected statement\'s average per execution now (solid) and then (dashed).</li>'
			+       '<li><b>Regressed</b>: at least 1.2x slower per execution than then (with at least 10 executions in both periods), ranked by the extra time: (avg now - avg then) * executions now.</li>'
			+       '<li><b>New</b>: ran now but not at all then (a new release, a new report, or SQL that changed its text), ranked by elapsed time.</li>'
			+       '<li><b>Gone</b>: the compare period\'s top 20 statements by elapsed time that did not run at all now (a job that did not run, removed code, or SQL that changed its text: then it is often one Gone and one New).</li>'
			+       '<li><b>How statements are matched</b>: by the statement id: <code>query_hash</code> (SQL Server), <code>SQL_ID</code> (Oracle), <code>queryid</code> (Postgres), the digest (MySQL), <code>Hashkey</code> (ASE).</li>'
			+       '<li><b>Watch out</b>: most statement CMs record only the top statements per sample, so a small statement that was in the top list in only one of the periods can show up as New or Gone. And if the compare period has no recording (the collector was down), everything looks New.</li>'
			+     '</ul>'
			+     '<h6>Statement Inspector: Source-Aware KPIs, Wait Statistics &amp; Plan Parameters</h6>'
			+     '<ul>'
			+       '<li><b>Source-Aware KPIs</b>: The Inspector displays only KPIs supported by the selected DBMS &amp; source (aligned with the Daily Summary Report), including CPU/Wait/Rows sparklines and derived ratios (SQL Server CPU Efficiency &amp; Memory Grant Used %, PostgreSQL Cache Hit % &amp; Reads/Row, ASE LIO/Row, Oracle Buffer Gets/Row, MySQL Examined/Sent, Db2 Rows Read/Returned).</li>'
			+       '<li><b>Per-Statement Wait Statistics</b>: Shown automatically when the source records per-statement wait categories: <b>SQL Server Query Store</b> (<code>query_store_wait_stats</code> with Other vs Parallelism split), <b>Oracle</b> (4 <code>V$SQLSTATS</code> wait classes), <b>IBM Db2</b> (Lock, Pool Read, Direct Read, Log Disk), <b>SAP ASE</b> (SQL Capture <code>MonSqlCapWaitInfo</code> SPID-level +/-1s approximation -- read skeptically; &amp; Statement Cache Lock Waits), and <b>PostgreSQL</b> (block I/O wait timing when <code>track_io_timing = on</code>). Each wait row has a checkbox to include or exclude it and immediately recalculate <b>Share %</b> (kept in sync with LLM prompts and HTML export). Benign idle/sleep/parallelism waits start unchecked by default (e.g. ASE <code>[250]</code>/<code>[260]</code>, SQL Server <code>Parallelism</code>/<code>Idle</code>/<code>User Wait</code>); overrides are remembered per DBMS with a <b>Reset defaults</b> button.</li>'
			+       '<li><b>Sample SQL Text</b> (PostgreSQL, MySQL, SQL Server, ASE Statement Cache): the SQL Text is normalized (literals are <code>$n</code> / <code>?</code> / <code>@@@V0_INT</code>), or one of the literal variants; this foldable section shows real executions with their literal values. PostgreSQL: the <code>Query Text</code> of an auto_explain plan, else the statement as <code>CmActiveStatements</code> saw it running (same <code>query_id</code>, PostgreSQL 14+). MySQL: <code>QUERY_SAMPLE_TEXT</code>. SQL Server: <code>CmActiveStatements</code> with the same <code>query_hash</code> (recorded by SqlServerTune versions from December 2026 on), and the literal SQL variants (the other texts of the <code>query_hash</code>: Plan Cache as <code>CmExecQueryStats</code> recorded them, Query Store one <code>query_id</code> each; most executions first, with their own executions and average time). ASE: <code>CmActiveStatements</code> running the cached statement (<code>*ss..._&lt;Hashkey&gt;ss*</code>). Bind parameters (<code>$1</code>, <code>$2</code>...) stay as they are unless the plan logged their values (PostgreSQL 16+ <code>auto_explain.log_parameter_max_length</code>; Param Values).</li>'
			+       '<li><b>Inline SQL Parameter Values</b>: When a captured execution plan contains compile or runtime parameter values (SQL Server <code>ParameterList</code>, ASE <code>compileParameters</code>/<code>execParameters</code>, Oracle <code>Peeked Binds</code>, PostgreSQL <code>Query Parameters</code>), <code>?</code> and named placeholders in SQL Text are annotated inline (e.g. <code>? /** PreparedStatementParam: compile=..., runtime=... **/</code>; toggle via the <b>Param Values</b> checkbox).</li>'
			+       '<li><b>Plan Compare (SAP ASE &amp; SQL Server)</b>: When multiple execution plans are captured for a statement, each plan is automatically fingerprinted with a shape letter (<code>[A]</code>, <code>[B]</code>, ...) and a verdict badge (<code>Same structure</code>, <code>estimates differ</code>, or <code>N distinct shapes</code>). Click <b>Compare</b> to inspect timing/<code>PreQueryTime</code>, table/index access changes, operator tree diffs, compile parameters, or send both plans to <b>Compare with LLM</b>.</li>'
			+     '</ul>'
			+     '<h6>More views</h6>'
			+     '<ul>'
			+       '<li><b>Plan Changes</b>: a statement that got a new execution plan in the period, ranked by how much slower the new plan is. The change is marked on the timeline (red = slower). Needs a recorded plan id (SQL Server, SAP ASE SQL Capture, Oracle, HANA).</li>'
			+       '<li><b>Plan Samples</b>: when a statement ran with 2+ plans, the Statement Inspector shows when each plan ran and how fast it was: one dot per time bucket and plan (SAP ASE SQL Capture: one dot per captured execution), coloured by plan shape letter, with plan changes as dashed lines. Click a dot to select that plan (plan list, Observed Plans, Param Values and LLM Advice follow), view it, or compare it with another plan. Click a plan above the chart to hide/show it. Postgres on GCP Cloud SQL: one dot per GCP Query Insights plan sample, also for one plan shape (folded by default); click a dot to view the plan of that sample.</li>'
			+       '<li><b>Plan Samples, Postgres on GCP Cloud SQL</b>: the Query Insights plan samples of the statement in the period are fetched from GCP (Cloud Trace keeps them 30 days) and merged with the stored plans by plan shape (the same plan with other costs or row counts is one shape). One dot per sample (elapsed time only), the grey line is the pg_stat_statements average of all executions. The collector also stores each new plan shape it sees (max 50 per statement and day, <code>ExecPlanCachePostgres.planShapes.maxPerQueryId</code>).</li>'
			+       '<li><b>Chatty / N+1</b>: cheap statements that run very often, ranked by executions, with the <i>N+1 parent</i> (the statement whose returned rows each cause one execution), as in the Daily Summary Report.</li>'
			+       '<li><b>Graphs</b>: opens graph.html for the period (or for when the selected statement ran), +/- 15 minutes, the period marked.</li>'
			+     '</ul>'
			+     '<h6>5. Per-Vendor PCS Data Sources</h6>'
			+     '<ul>'
			+       '<li><b>SQL Server</b>: <code>CmExecQueryStats_diff</code> (Plan Cache), <code>CmExecProcedureStats_diff</code> (Procedures), or <b>Query Store (<code>qs:&lt;db&gt;</code>)</b> (with one-click <b>Extract Query Store Now</b> when today\'s live recording has not rolled over yet) + XML plans and DDL from <code>MonDdlStorage</code> / <code>query_store_plan</code>.</li>'
			+       '<li><b>PostgreSQL</b>: <code>CmPgStatements_diff</code> (<code>pg_stat_statements</code>) + PEV2 plans.</li>'
			+       '<li><b>Sybase ASE</b>: <code>MonSqlCapStatements</code> (continuous SQL Capture, when enabled) or <code>CmStmntCacheDetails_diff</code> (Statement Cache) + <code>optdiag</code> plans in <code>MonDdlStorage</code>.</li>'
			+       '<li><b>Oracle</b>: <code>CmSqlStats_diff</code> (<code>V$SQLSTATS</code> with Wait Class breakdown) + <code>DBMS_XPLAN</code>.</li>'
			+       '<li><b>MySQL / MariaDB</b>: <code>CmStatements_diff</code> (<code>events_statements_summary_by_digest</code>) + JSON Explain.</li>'
			+       '<li><b>Db2</b>: <code>CmStatements_diff</code> (<code>MON_GET_PKG_CACHE_STMT</code>) + Db2 Explain.</li>'
			+       '<li><b>SAP HANA</b>: <code>CmPlanCacheDetails_diff</code> (<code>M_SQL_PLAN_CACHE</code>).</li>'
			+     '</ul>'
			+   '</div>'
			+ '</div>';

		document.body.appendChild(wrap);
		wrap.addEventListener('click', function (ev) {
			if (ev.target === wrap || ev.target.id === 'tsq-help-close') {
				wrap.remove();
			}
		});
	}

	// =========================================================================
	// Explorer Instance
	// =========================================================================

	function createInstance(opts) {
		var mountEl = typeof opts.container === 'string'
			? document.querySelector(opts.container)
			: opts.container;
		if (!mountEl) return null;

		var isPanel = opts.mode === 'panel';
		var uid = 'tsq_' + Math.random().toString(36).slice(2, 8);

		var initHours = opts.hours || 4;
		var initPKey  = opts.periodKey || (opts.startTime ? 'custom' : ('h:' + initHours));

		var state = {
			sessions:          [],
			srv:               opts.srv         || '',
			hours:             initHours,
			useDaysParam:      !!opts.useDaysParam,
			periodKey:         initPKey,
			customStart:       opts.startTime   || '',
			customEnd:         opts.endTime     || '',
			offlineSpanPending: !!opts.offlineSpan, // no period in the URL: an offline recording opens on its own days (applyOfflineSpan)
			allRefined:        false,
			viewMode:          opts.viewMode    || 'workbench', // workbench | matrix
			rankBy:            opts.rankBy      || 'share',
			aggMode:           opts.aggMode     || 'total',
			source:            opts.source      || 'auto',
			search:            opts.search      || '',
			topN:              opts.topN        || 25,
			newRowsMode:       opts.newRowsMode || 'auto',
			sqlExpanded:       loadPref('tsq.sqlExpanded',   'false') === 'true', // the inspectors' SQL text shown in full (else 260px, scrollable)
			tableInfoOpen:     loadPref('tsq.tableInfoOpen', 'false') === 'true', // Table Information unfolded (folded by default)
			sampleSqlOpen:     loadPref('tsq.sampleSqlOpen', 'false') === 'true', // Sample SQL Text unfolded (folded by default)
			ddlExpanded:       loadPref('tsq.ddlExpanded',   'false') === 'true', // Table Information's plain-text DDL shown in full (else 220px, scrollable)
			excludeOwnSql:     loadPref('tsq.excludeOwnSql', 'false') === 'true', // true: DbxTune's own monitoring SQL ("/* SqlServerTune:CmXxx */") is left out (shown by default)
			groupVariants:     (opts.groupVariants || loadPref('tsq.groupVariants', 'true')) !== 'false', // SQL Server Query Store: one row per query_hash (literal SQL variants together)
			filt:              opts.filter || loadFilterPref(opts.srv),   // the Filter popover (see emptyFilter): the URL's, else this server's remembered one
			filtReload:        false,                                     // a collector filter (users, figures...) changed while the popover was open
			fltOpen:           {},                                        // the open (not folded) sections of the Filter popover
			compare:           opts.compare  || 'none', // none | 1d | 7d | custom: compare with 1d/7d ago or custom start time (equal duration)
			cmpStart:          opts.cmpStart || '',
			chatty:            null,   // the result of action=chatty (the Chatty / N+1 tab)
			confirmLong:       '',     // the window (start|end) the user OK'd reading although it is over 7 days
			busyRetries:       0,      // retries after "busy" (another Top SQL request runs on the collector)
			highlightSelected: true,
			qsExtracting:      false,
			qsExtractMsg:      '',
			loading:           false,
			fetchSeq:          0,
			busyTimer:         null,
			error:             null,
			data:              null,
			selectedKey:       null,
			userClearedSelection: false,
			detailCache:       {},
			detailPromises:    {},
			detailAttempted:   {},
			unsampledFetchRunning: false, // fetchPlansForUnsampledSql()
			detailLoading:     false,
			cloudPlansCache:   {},                                       // Postgres on GCP: Query Insights plan samples per statement and window
			cloudPlansAttempted: {},
			cloudSampleCache:  {},                                       // Postgres on GCP: one sample with its own plan text, per trace id (the clicked dot)
			selectedPlanIdx:   {},
			sampleSqlIdx:      {}, // Sample SQL Text: the shown sample per statement (detailKey -> index)
			planAnalysisCache: {},
			planSampleSel:     {},                                       // Plan Samples chart: the clicked dot per statement { planId, t }
			psHidden:          {},                                       // Plan Samples chart: plan ids hidden with the legend
			psMetric:          loadPref('tsq.ps.metric', 'avg'),
			psMode:            loadPref('tsq.ps.mode',   'exec'),        // exec | bucket (ASE SQL Capture only)
			psLog:             loadPref('tsq.ps.psLog',  '0') === '1',
			psSize:            loadPref('tsq.ps.psSize', '1') === '1',
			psResizeObs:       null,
			psOpen:            loadPref('tsq.ps.open', '1') === '1',     // Plan Samples card expanded
			psOpenGcp1:        loadPref('tsq.ps.openGcp1', '0') === '1', // ... Postgres on GCP with one plan shape: folded by default (its own choice)
			planChangesOpen:   loadPref('tsq.planChangesOpen', ''),      // '' = auto (open for up to 3 changes), '1' / '0' = last toggle
			formatSql:         true,
			formatObjectSql:   loadPref('tsq.formatObjectSql', 'false') === 'true', // object source (CREATE PROCEDURE, VIEW, TRIGGER, ...): its own layout, not formatted by default
			annotateParams:    loadPref('tsq.annotateParams', 'true') !== 'false',
			waitOverrides:     loadWaitOverrides(),
			llmEnabled:        false,
			brushDrag:         null,
			// Server Load card: graphs = Set of "CmName/graphName" the server records (/api/graphs);
			// data[itemId] = { loading } | { error } | { lines: [{ label, values per timeline bucket }] } for the window winKey
			srvLoad:           { srv: '', graphs: null, winKey: '', data: {}, peak: {}, full: {}, fetches: {}, hoverT: null }
		};

		if (typeof dbxLlmAdvice !== 'undefined' && typeof dbxLlmAdvice.isEnabled === 'function') {
			dbxLlmAdvice.isEnabled().then(function (en) {
				state.llmEnabled = !!en;
				if (state.rankBy === 'chatty') renderChattyTable(); else renderInspector();
			});
		}

		mountEl.classList.add('tsq-root');
		if (isPanel) mountEl.classList.add('tsq-panel-mode');

		mountEl.innerHTML = ''
			+ '<div id="' + uid + '_busy" class="tsq-busy-spinner" style="visibility:hidden;" aria-hidden="true"></div>'
			+ '<div id="' + uid + '_srcTip" class="tsq-src-tip" role="tooltip" style="display:none;"></div>'
			+ '<div class="tsq-container">'
			+   '<div class="tsq-card">'
			+     '<div class="tsq-toolbar-row">'
			+       '<div class="tsq-ctrl-group">'
			+         '<span class="tsq-label" title="Monitored DBMS collector instance to query">Server:</span>'
			+         '<select id="' + uid + '_srv" class="tsq-select" title="Choose which monitored DBMS server to analyze"></select>'
			+         '<span id="' + uid + '_srcWrap" style="display:none;" class="tsq-ctrl-group">'
			+           '<span class="tsq-label" title="Choose PCS statement source table">Source:</span>'
			+           '<span class="tsq-src-dd">'
			+             '<button type="button" id="' + uid + '_srcBtn" class="tsq-select tsq-src-btn" aria-haspopup="listbox" aria-expanded="false">'
			+               '<span id="' + uid + '_srcBtnLbl"></span>'
			+               '<span class="tsq-src-caret" aria-hidden="true">&#9662;</span>'
			+             '</button>'
			+             '<div id="' + uid + '_srcMenu" class="tsq-src-menu" role="listbox" style="display:none;"></div>'
			+           '</span>'
			+         '</span>'
			+         '<span class="tsq-label" title="Time window to aggregate across PCS recording databases">Period:</span>'
			+         '<select id="' + uid + '_period" class="tsq-select" title="Choose a relative time window (15m up to 30d), All Available Recordings, Today/Yesterday, or Custom Range... (URL also supports ?days=N or ?days=all)"></select>'
			+         '<span id="' + uid + '_customWrap" class="tsq-custom-range-bar" style="display:none;" title="Custom start and end timestamp window">'
			+           '<span class="tsq-label" style="font-size:11px;">From:</span>'
			+           '<input type="datetime-local" id="' + uid + '_dtFrom" class="tsq-input" step="60" style="padding:2px 5px;height:25px;" title="Start date and time">'
			+           '<span class="tsq-label" style="font-size:11px;">To:</span>'
			+           '<input type="datetime-local" id="' + uid + '_dtTo" class="tsq-input" step="60" style="padding:2px 5px;height:25px;" title="End date and time">'
			+           '<button type="button" id="' + uid + '_dtNow" class="tsq-btn" style="height:25px;padding:1px 6px;" title="Set the To field to the current date/time (click Apply to load)">Now</button>'
			+           '<button type="button" id="' + uid + '_dtApply" class="tsq-btn tsq-btn-primary" style="height:25px;padding:1px 8px;" title="Apply custom start and end timestamps">Apply</button>'
			+         '</span>'
			+         '<button type="button" id="' + uid + '_refresh" class="tsq-btn" title="Re-query the collector for the selected server and time window"><i class="fa fa-refresh"></i> Refresh</button>'
			+         (isPanel ? '<button type="button" id="' + uid + '_syncGraph" class="tsq-btn" title="Sync Server and Time Window from the currently visible graph.html charts / History View sample"><i class="fa fa-arrows-h"></i> Graph Range</button>' : '')
			+       '</div>'
			+       '<div class="tsq-ctrl-group">'
			+         '<label class="tsq-btn" id="' + uid + '_grpVarWrap" style="display:none;" title="Literal SQL: the same statement with different constants (where id = 1, where id = 10 ...) gets one query_id per text in Query Store, but they all have the same query_hash.\nChecked: one row per query_hash, its numbers are all variants together (the query_ids are listed in the Inspector).\nUnchecked: one row per query_id.">'
			+           '<input type="checkbox" id="' + uid + '_grpVar"' + (state.groupVariants ? ' checked' : '') + '> Group literal variants'
			+         '</label>'
			+         '<select id="' + uid + '_newrows" class="tsq-select" title="Controls how first-seen rows in PCS _diff tables are handled:\n- Auto (Recommended): Skips old cached statements seen for the first time, but INCLUDES statements compiled inside this window (needed for ad-hoc / DW / RECOMPILE queries).\n- Strict Diff: Skips all first-seen rows (only counts deltas between 2+ samples).\n- Include All: Includes every row in _diff tables.">'
			+           '<option value="auto" title="Include first-seen rows only if newly compiled inside the window; skip old cached plans">New Rows: Auto</option>'
			+           '<option value="strict" title="Only include rows diffed across at least two samples (CmRowState diff flag = 0)">New Rows: Strict Diff</option>'
			+           '<option value="all" title="Include all rows in _diff tables regardless of first-seen state">New Rows: Include All</option>'
			+         '</select>'
			+         '<button type="button" id="' + uid + '_export"  class="tsq-btn" title="Download a self-contained HTML report of the current Top SQL table and SQL texts"><i class="fa fa-download"></i> Export HTML</button>'
			+         '<button type="button" id="' + uid + '_help"    class="tsq-btn" title="Open Help guide explaining how Top SQL Explorer, views, angles, and options work"><i class="fa fa-question-circle"></i> Help</button>'
			+       '</div>'
			+     '</div>'
			+     '<div id="' + uid + '_prov" class="tsq-provenance"></div>'
			+     '<div id="' + uid + '_banners"></div>'
			+   '</div>'
			+   '<div id="' + uid + '_slCard" class="tsq-card tsq-sl-card" style="display:none;">'
			+     '<div id="' + uid + '_slHead" class="tsq-toolbar-row tsq-sl-head">'
			+       '<div class="tsq-ctrl-group">'
			+         '<button type="button" id="' + uid + '_slFold" class="tsq-sl-fold" aria-expanded="true" title="Collapse / expand the Server Load charts"><i class="fa fa-chevron-down"></i></button>'
			+         '<strong title="Server load from the DbxCentral graphs (OS counters when the server has them, else the DBMS\'s own), on the same time buckets as the SQL Activity Timeline below">Server Load</strong>'
			+         '<span id="' + uid + '_slSub" class="tsq-sl-sub"></span>'
			+       '</div>'
			+       '<div class="tsq-ctrl-group tsq-sl-ctrls">'
			+         '<button type="button" id="' + uid + '_slMetrics" class="tsq-btn" aria-haspopup="listbox" aria-expanded="false" title="Choose the graphs to show (remembered per DBMS vendor)"><i class="fa fa-line-chart"></i> <span>Metrics (<span id="' + uid + '_slCnt">0</span>)</span> <span class="tsq-src-caret" aria-hidden="true">&#9662;</span></button>'
			+         '<div id="' + uid + '_slMenu" class="tsq-src-menu tsq-sl-menu" role="listbox" aria-multiselectable="true"></div>'
			+         '<span class="tsq-label">Layout:</span>'
			+         '<div class="tsq-seg">'
			+           '<button type="button" id="' + uid + '_slLyStack" class="tsq-seg-btn" title="One small chart per metric">Stacked</button>'
			+           '<button type="button" id="' + uid + '_slLyOver"  class="tsq-seg-btn" title="All metrics in one chart: % graphs on 0-100 %, the others each on 0 to its own maximum">Overlay</button>'
			+         '</div>'
			+         '<span class="tsq-label">Resolution:</span>'
			+         '<div class="tsq-seg">'
			+           '<button type="button" id="' + uid + '_slResAvg"  class="tsq-seg-btn" title="One value per time bucket: the average (the maximum for count and peak graphs). Short spikes are evened out.">Avg</button>'
			+           '<button type="button" id="' + uid + '_slResPeak" class="tsq-seg-btn" title="The bucket average as a line, plus a light band up to the highest sample in each bucket: shows that a bucket had a spike, at any period length">Peaks</button>'
			+           '<button type="button" id="' + uid + '_slResFull" class="tsq-seg-btn" title="Every recorded sample on the time axis, like graph.html: the exact time and shape of each spike (on long periods: the highest sample per few minutes). Hover and tooltip stay per bucket; the Statement CPU lines are per bucket and not shown here.">Full</button>'
			+         '</div>'
			+         '<label id="' + uid + '_slSqlCpuLbl" class="tsq-btn tsq-sl-cpubtn"><input type="checkbox" id="' + uid + '_slSqlCpu"> Statement CPU</label>'
			+         '<a id="' + uid + '_slGraphs" class="tsq-btn" target="_blank" rel="noopener" title="Open these graphs in graph.html for this period"><i class="fa fa-external-link"></i> graph.html</a>'
			+         '<button type="button" id="' + uid + '_slHide" class="tsq-btn" title="Hide the Server Load charts (a thin bar with a Show button stays in their place; remembered)"><i class="fa fa-eye-slash"></i> Hide</button>'
			+       '</div>'
			+     '</div>'
			+     '<div id="' + uid + '_slBody" class="tsq-sl-body"></div>'
			+     '<div id="' + uid + '_slTip" class="tsq-tl-tooltip"></div>'
			+   '</div>'
			+   '<div id="' + uid + '_slHidden" class="tsq-sl-hidden" style="display:none;">'
			+     '<i class="fa fa-area-chart"></i> <b>Server Load</b> (hidden): OS and DBMS graphs on the same time axis as the SQL Activity Timeline'
			+     '<button type="button" id="' + uid + '_slUnhide" class="tsq-btn" title="Show the Server Load charts again (remembered)"><i class="fa fa-eye"></i> Show</button>'
			+   '</div>'
			+   '<div id="' + uid + '_tlCard" class="tsq-card">'
			+     '<div class="tsq-toolbar-row">'
			+       '<div class="tsq-ctrl-group">'
			+         '<strong title="Stacked SQL activity per time bucket across the window. Hover any bar for exact numbers, click a SQL row below to mark where it ran, or drag across bars to zoom into a spike.">SQL Activity Timeline</strong>'
			+         '<span id="' + uid + '_rangeBadge" class="tsq-badge tsq-mono" title="Active start and end timestamp window"></span>'
			+         '<button type="button" id="' + uid + '_resetZoom" class="tsq-btn tsq-btn-primary" style="display:none;height:24px;padding:1px 9px;" title="Clear custom time zoom and return to the preset Last X Hours window"><i class="fa fa-search-minus"></i> Reset Zoom</button>'
			+         '<span id="' + uid + '_selMark" style="display:none;"></span>'
			+         '<a id="' + uid + '_tlGraphs" class="tsq-btn" target="_blank" rel="noopener" style="height:24px;padding:1px 9px;" title="Open the graphs (graph.html) for this period (+/- 15 minutes, the period marked)"><i class="fa fa-line-chart"></i> Graphs</a>'
			+       '</div>'
			+       '<div class="tsq-ctrl-group" style="font-size:11.5px;color:var(--tsq-muted);">'
			+         '<span title="Active CPU time in bucket"><span class="tsq-legend-dot tsq-dot-cpu"></span>CPU</span>'
			+         '<span title="Wait / Lock time in bucket"><span class="tsq-legend-dot tsq-dot-wait"></span>Wait / Lock</span>'
			+         '<span title="Physical disk reads in bucket"><span class="tsq-legend-dot tsq-dot-io"></span>Phys IO</span>'
			+         '<span title="Buckets where the currently selected SQL statement executed (with execution count)"><span class="tsq-legend-dot tsq-dot-sel"></span>Selected SQL</span>'
			+         '<span class="tsq-mono" title="Vertical dashed line marks where the collector rolled over to a new daily PCS recording file">| Dashed = PCS Day Rollover</span>'
			+       '</div>'
			+     '</div>'
			+     '<div class="tsq-timeline-wrap">'
			+       '<canvas id="' + uid + '_canvas" class="tsq-timeline-canvas"></canvas>'
			+       '<div id="' + uid + '_tlTip" class="tsq-tl-tooltip"></div>'
			+     '</div>'
			+   '</div>'
			+   '<div class="tsq-fbar">'
			+     '<span class="tsq-label" title="How the figures of the list are shown">Show:</span>'
			+     '<div class="tsq-seg">'
			+       '<button type="button" data-agg="total" class="tsq-seg-btn tsq-agg-btn' + (state.aggMode === 'total' ? ' active' : '') + '" title="Total mode: Rank and display cumulative sums across all executions in the time window (shows what consumed the most overall server resources)">Total</button>'
			+       '<button type="button" data-agg="avg"   class="tsq-seg-btn tsq-agg-btn' + (state.aggMode === 'avg' ? ' active' : '') + '" title="Avg / Exec mode: Rank and display average cost per single execution (Total divided by Executions - finds slow individual calls)">Avg / Exec</button>'
			+       '<button type="button" data-agg="share" class="tsq-seg-btn tsq-agg-btn' + (state.aggMode === 'share' ? ' active' : '') + '" title="% Share mode: Display each statement\'s percentage share (0-100%) of all captured SQL activity in the selected angle">% Share</button>'
			+     '</div>'
			+     '<span class="tsq-label" title="How the statements are laid out">View:</span>'
			+     '<div class="tsq-seg">'
			+       '<button type="button" id="' + uid + '_vwWb"  class="tsq-seg-btn active" title="Interactive Workbench: Timeline spike brush + ranked Top SQL list on the left + full Statement Inspector (SQL, plans, DDL, LLM advice) on the right">Workbench</button>'
			+       '<button type="button" id="' + uid + '_vwMat" class="tsq-seg-btn" title="Multi-Angle Share Matrix: Heatmap table showing each statement\'s % share across ALL metrics side-by-side (Elapsed, CPU, Wait, IO, Sorts, Compiles, Execs)">Share Matrix</button>'
			+     '</div>'
			+     '<span class="tsq-flt-grp">' // Filter + its chips: wrap as one group
			+     '<button type="button" id="' + uid + '_fltBtn" class="tsq-btn" aria-haspopup="dialog" aria-expanded="false" title="Filter the statements: database, user (only / not), DbxTune\'s own SQL, procedure / package, plan changed / Literal SQL, running now (show / hide / only), figures"><i class="fa fa-filter"></i> Filter<span id="' + uid + '_fltCnt" class="tsq-flt-cnt"></span></button>'
			+     '<div id="' + uid + '_fltPop" class="tsq-src-menu tsq-flt-pop" role="dialog" aria-label="Filter"></div>'
			+     '<span id="' + uid + '_fltChips" class="tsq-flt-chips"></span>'
			+     '</span>'
			+   '</div>'
			+   '<div id="' + uid + '_angles" class="tsq-angle-bar"></div>'
			+   '<div id="' + uid + '_wbView" class="tsq-workbench-grid">'
			+     '<div class="tsq-card" style="padding:0;overflow:hidden;">'
			+       '<div class="tsq-toolbar-row" style="padding:8px 10px;border-bottom:1px solid var(--tsq-border);">'
			+         '<strong id="' + uid + '_tblTitle">Top SQL Statements</strong>'
			+         '<span id="' + uid + '_listSrc" class="tsq-list-src" style="display:none;"></span>'
			+         '<div class="tsq-ctrl-group">'
			+           '<input type="text" id="' + uid + '_search" class="tsq-input" style="width:210px;" placeholder="Filter SQL, table, ID... (! = NOT)" title="' + esc('Instant client-side filter matching SQL text, statement hash/ID, database, procedure/object name, or schema/user (case-insensitive \'contains\').\n\n'
				+ '  a|b      a OR b\n'
				+ '  ^a       starts with a (the SQL text after leading blanks, comments and \'(\')\n'
				+ '  !...     NOT: hide what matches the rest\n\n'
				+ 'Examples:\n'
				+ '  !^select                              hide SELECTs\n'
				+ '  !^insert|^update|^delete|^merge       hide INSERT / UPDATE / DELETE / MERGE\n'
				+ '  ^select|^with                         only SELECTs (also the ones that start with a CTE: WITH)\n'
				+ '  orders|customer                       either word anywhere\n'
				+ '  !sys.                                 hide what contains \'sys.\' (catalog queries)') + '">'
			+           '<select id="' + uid + '_topn" class="tsq-select" title="Maximum number of top statements to return from the collector">'
			+             '<option value="10"'  + (state.topN === 10  ? ' selected' : '') + '>Top 10</option>'
			+             '<option value="25"'  + (state.topN === 25  ? ' selected' : '') + '>Top 25</option>'
			+             '<option value="50"'  + (state.topN === 50  ? ' selected' : '') + '>Top 50</option>'
			+             '<option value="100"' + (state.topN === 100 ? ' selected' : '') + '>Top 100</option>'
			+             '<option value="250"' + (state.topN === 250 ? ' selected' : '') + '>Top 250</option>'
			+           '</select>'
			+         '</div>'
			+       '</div>'
			+       '<div class="tsq-table-wrap">'
			+         '<table class="tsq-table tsq-wb-table">'
			+           '<thead>'
			+             '<tr>'
			+               '<th title="Rank order">#</th>'
			+               '<th title="Statement identifier, database, badges (multiple plans, plan regression, in-flight, newly compiled), and SQL text preview">Statement</th>'
			+               '<th id="' + uid + '_colMetric" title="Value for the currently selected Ranking Angle and Aggregation Mode">Metric</th>'
			+               '<th style="text-align:right;" title="Total execution / call count in the selected time window">Execs</th>'
			+               '<th style="text-align:right;" title="Average elapsed duration per single execution (Total Elapsed / Execs), whatever the Ranking Angle">Avg Elapsed</th>'
			+               '<th title="Average elapsed latency per time bucket across the window (hover sparkline for exact per-bucket timestamp, latency, and execution count)">Trend (Avg Elap)</th>'
			+             '</tr>'
			+           '</thead>'
			+           '<tbody id="' + uid + '_tbody"></tbody>'
			+         '</table>'
			+       '</div>'
			+     '</div>'
			+     '<div id="' + uid + '_inspector" class="tsq-card"></div>'
			+   '</div>'
			+   '<div id="' + uid + '_matView" class="tsq-card" style="display:none;padding:0;overflow:hidden;">'
			+     '<div class="tsq-toolbar-row" style="padding:8px 12px;border-bottom:1px solid var(--tsq-border);">'
			+       '<div><strong>Multi-Angle Workload Share Matrix</strong> <span style="color:var(--tsq-muted);">(each cell = % share of server total in that angle; click header to sort, click row to inspect)</span></div>'
			+     '</div>'
			+     '<div class="tsq-table-wrap">'
			+       '<table class="tsq-table">'
			+         '<thead><tr id="' + uid + '_matHead"></tr></thead>'
			+         '<tbody id="' + uid + '_matBody"></tbody>'
			+       '</table>'
			+     '</div>'
			+   '</div>'
			+ '</div>';

		function el(suffix) { return document.getElementById(uid + '_' + suffix); }

		function resolvePresetPeriodKey(hoursVal) {
			var h = Number(hoursVal) || 4;
			for (var g = 0; g < PERIOD_GROUPS.length; g++) {
				var items = PERIOD_GROUPS[g].items;
				for (var i = 0; i < items.length; i++) {
					if (items[i].hours !== null && Math.abs(items[i].hours - h) < 0.001) {
						return items[i].key;
					}
				}
			}
			return null;
		}

		function parseTsLocalMs(tsStr) {
			if (!tsStr || tsStr === 'now') return Date.now();
			var d = new Date(String(tsStr).trim().replace(' ', 'T'));
			return isNaN(d.getTime()) ? 0 : d.getTime();
		}

		function computeAvailableBounds(d) {
			if (!d) return { start: '', end: '', dayCount: 0, oldestDay: '', newestDay: '', hasLive: false };
			var avail = Array.isArray(d.availableDays) ? d.availableDays.filter(Boolean).slice().sort() : [];
			var oldestDay = avail.length > 0 ? avail[0] : '';
			var newestDay = avail.length > 0 ? avail[avail.length - 1] : '';
			var todayStr  = fmtLocalTs(new Date()).slice(0, 10);
			var hasLive   = (Array.isArray(d.resolvedDays) && d.resolvedDays.some(function (x) { return x && x.live; }))
				|| (newestDay !== '' && newestDay === todayStr);

			var start = '';
			if (oldestDay) {
				if (d.coverageStartTime && d.coverageStartTime.slice(0, 10) === oldestDay) {
					start = d.coverageStartTime;
				} else {
					start = oldestDay + ' 00:00:00';
				}
			} else if (d.coverageStartTime) {
				start = d.coverageStartTime;
			}

			var end = 'now';
			if (!hasLive) {
				if (newestDay && d.coverageEndTime && d.coverageEndTime.slice(0, 10) === newestDay) {
					end = d.coverageEndTime;
				} else if (newestDay) {
					end = newestDay + ' 23:59:59';
				} else if (d.coverageEndTime) {
					end = d.coverageEndTime;
				}
			}

			return {
				start:     start,
				end:       end,
				dayCount:  avail.length,
				oldestDay: oldestDay,
				newestDay: newestDay,
				hasLive:   hasLive
			};
		}

		function activeMeta() {
			return (state.rankBy === 'chatty' && state.chatty) ? state.chatty : (state.data || state.chatty);
		}

		function applyAllAvailableFromData(d) {
			var b = computeAvailableBounds(d);
			if (!b.start) return false;
			state.periodKey   = 'all';
			state.allRefined  = !!(d && d.coverageStartTime && (!b.oldestDay || d.coverageStartTime.slice(0, 10) === b.oldestDay));
			state.customStart = b.start;
			state.customEnd   = b.end || 'now';
			state.confirmLong = state.customStart + '|' + state.customEnd + '||';
			if (el('resetZoom')) el('resetZoom').style.display = '';
			renderPeriodControls();
			fetchTopSql();
			return true;
		}

		function renderPeriodControls() {
			var sel = el('period');
			if (!sel) return;

			var matchedKey;
			if (state.periodKey === 'all') {
				matchedKey = 'all';
			} else if (state.customStart) {
				matchedKey = (state.periodKey === 'today' || state.periodKey === 'yesterday') ? state.periodKey : 'custom';
			} else {
				matchedKey = resolvePresetPeriodKey(state.hours);
			}

			var extraOpt = '';
			if (!state.customStart && state.periodKey !== 'all' && !matchedKey) {
				matchedKey = 'h:' + state.hours;
				var dExact = state.hours / 24;
				var extraLbl = (state.hours >= 24 && Math.abs(dExact - Math.round(dExact)) < 0.001)
					? ('Last ' + Math.round(dExact) + (Math.round(dExact) === 1 ? ' day' : ' days') + ' (' + state.hours + 'h)')
					: ((state.useDaysParam && state.hours >= 24)
						? ('Last ' + (Math.round(dExact * 100) / 100) + ' days')
						: ('Last ' + state.hours + 'h'));
				extraOpt = '<option value="' + esc(matchedKey) + '">' + esc(extraLbl) + '</option>';
			}

			sel.innerHTML = extraOpt + PERIOD_GROUPS.map(function (grp) {
				return '<optgroup label="' + esc(grp.group) + '">'
					+ grp.items.map(function (it) {
						return '<option value="' + esc(it.key) + '">' + esc(it.label) + '</option>';
					}).join('')
					+ '</optgroup>';
			}).join('');

			sel.value = matchedKey || 'h:4';
			state.periodKey = sel.value;

			var showCustomInputs = (state.periodKey === 'custom');
			var cw = el('customWrap');
			if (cw) {
				cw.style.display = showCustomInputs ? 'inline-flex' : 'none';
				if (showCustomInputs) {
					var now = new Date();
					var defStart = state.customStart || fmtLocalTs(new Date(now.getTime() - (state.hours || 4) * 3600000));
					var defEnd   = (state.customEnd && state.customEnd !== 'now') ? state.customEnd : fmtLocalTs(now);
					if (el('dtFrom')) el('dtFrom').value = toDatetimeLocalVal(defStart);
					if (el('dtTo'))   el('dtTo').value   = toDatetimeLocalVal(defEnd);
				}
			}
		}

		function appendWindowUrlParams(params) {
			if (state.periodKey === 'all') {
				params.set('days', 'all');
			} else if (state.customStart) {
				params.set('startTime', state.customStart);
				if (state.customEnd) params.set('endTime', state.customEnd);
			} else if (state.useDaysParam || (state.hours >= 48 && Math.abs((state.hours / 24) - Math.round(state.hours / 24)) < 0.001)) {
				var dVal = Math.round((state.hours / 24) * 100) / 100;
				params.set('days', String(dVal));
			} else {
				params.set('hours', String(state.hours));
			}
		}

		function syncUrlIfPage() {
			if (isPanel || !window.history || !window.history.replaceState) return;
			var params = new URLSearchParams();
			if (state.srv) params.set('srv', state.srv);
			appendWindowUrlParams(params);
			params.set('rankBy',  state.rankBy);
			params.set('aggMode', state.aggMode);
			if (state.viewMode !== 'workbench') params.set('view', state.viewMode);
			if (state.source && state.source !== 'auto') params.set('source', state.source);
			if (!state.groupVariants) params.set('groupVariants', 'false');
			filterToParams(state.filt, function (k, v) { params.set(k, v); });
			if (state.compare !== 'none') {
				if (state.compare !== 'custom' || state.cmpStart) params.set('compare', state.compare);
				if (state.compare === 'custom' && state.cmpStart) params.set('cmpStartTime', state.cmpStart);
			}
			window.history.replaceState(null, '', window.location.pathname + '?' + params.toString());
		}

		function loadSessions(cb) {
			fetch('/api/sessions', { credentials: 'same-origin' })
				.then(function (r) { return r.json(); })
				.then(function (list) {
					if (!Array.isArray(list)) list = [];
					state.sessions = list.filter(function (s) {
						return s && s.serverName && s.productString !== 'DbxCentral';
					});
					var srvSel = el('srv');
					srvSel.innerHTML = state.sessions.map(function (s) {
						var label = s.serverName + (s.productString ? ' (' + s.productString.replace(/Tune$/, '') + ')' : '');
						return '<option value="' + esc(s.serverName) + '">' + esc(label) + '</option>';
					}).join('');

					if (!state.srv && state.sessions.length > 0) {
						state.srv = state.sessions[0].serverName;
					}
					if (state.srv) srvSel.value = state.srv;
					if (cb) cb();
				})
				.catch(function (err) {
					state.error = 'Failed to load server list: ' + err.message;
					renderBody();
				});
		}

		/**
		 * Server Load card: which graphs the server records in DbxCentral (once per server).
		 */
		function loadServerLoadGraphs() {
			if (!state.srv || state.srvLoad.srv === state.srv) return;
			var srv = state.srv;
			state.srvLoad = { srv: srv, graphs: null, winKey: '', data: {}, peak: {}, full: {}, fetches: {}, hoverT: null, cores: undefined };
			fetch('/api/graphs?sessionName=' + encodeURIComponent(srv), { credentials: 'same-origin' })
				.then(function (r) { return r.ok ? r.json() : []; })
				.then(function (list) {
					if (state.srvLoad.srv !== srv) return; // the server was changed meanwhile
					state.srvLoad.graphs = new Map((Array.isArray(list) ? list : []).map(function (g) { return [g.cmName + '/' + g.graphName, g]; }));
					renderServerLoad();
				})
				.catch(function () {
					if (state.srvLoad.srv !== srv) return;
					state.srvLoad.graphs = new Map(); // no graphs: the card says so
					renderServerLoad();
				});
		}

		/**
		 * The Server Load card: header (sub line, layout, metric count, graph.html link) and one row per metric.
		 * Hidden until Top SQL data (its vendor) is there, and when the user closed it. The charts: drawServerLoad().
		 */
		function renderServerLoad() {
			var card = el('slCard');
			if (!card) return;
			var vendor = state.data && state.data.vendor;
			var open   = loadPref('tsq.srvLoad.visible', 'true') !== 'false';
			card.style.display = (vendor && open) ? '' : 'none';
			el('slHidden').style.display = (vendor && !open) ? '' : 'none'; // hidden: a thin bar instead, so it never just disappears
			if (!vendor || !open) { closeServerLoadMenu(); return; }

			var folded = loadPref('tsq.srvLoad.folded', 'false') === 'true';
			card.classList.toggle('tsq-sl-folded', folded);
			el('slFold').setAttribute('aria-expanded', String(!folded));
			var overlay = loadPref('tsq.srvLoad.layout', 'stack') === 'overlay';
			el('slLyStack').classList.toggle('active', !overlay);
			el('slLyOver').classList.toggle('active', overlay);
			el('slSqlCpu').checked = loadPref('tsq.srvLoad.sqlCpu', 'false') === 'true';
			var res = serverLoadRes();
			el('slResAvg').classList.toggle('active', res === 'avg');
			el('slResPeak').classList.toggle('active', res === 'peaks');
			el('slResFull').classList.toggle('active', res === 'full');
			el('slSqlCpu').disabled = res === 'full'; // per bucket: not next to the raw samples
			el('slSqlCpuLbl').classList.toggle('tsq-sl-off', res === 'full');

			var graphs = state.srvLoad.graphs;
			var items  = serverLoadItems(vendor, graphs);
			var sel    = serverLoadSelection(vendor, items);
			var shown  = sel.ids.map(function (id) { return items.filter(function (it) { return it.id === id; })[0]; });
			el('slCnt').textContent = shown.length;

			var sub;
			if (!graphs)
				sub = 'Reading the graph list from DbxCentral...';
			else if (graphs.size === 0)
				sub = '<span class="tsq-sl-warn"><i class="fa fa-exclamation-triangle"></i> DbxCentral has no graphs for this server</span>';
			else if (folded)
				sub = shown.length ? esc(shown.map(function (it) { return it.label; }).join(', ')) : 'no metrics chosen';
			else if (sel.fallback)
				sub = '<span class="tsq-sl-warn"><i class="fa fa-exclamation-triangle"></i> No OS counters recorded for this server: showing <b>' + esc(sel.fallback.label) + '</b> instead of OS CPU</span>';
			else
				sub = 'same time axis as the SQL Activity Timeline below';
			if (graphs && graphs.size && !folded && res !== 'avg' && state.data.timeline && state.data.timeline.length) {
				var fullStep = serverLoadFullStep();
				sub += ' &middot; ' + (res === 'peaks' ? 'line = bucket average, band = up to the highest sample'
					: fullStep ? 'highest sample per ' + fullStep + ' min (long period)' : 'every recorded sample');
			}
			el('slSub').innerHTML = sub;

			var url = graphsUrl(state.data.startTime, state.data.endTime);
			if (url && shown.length)
				url += '&graphList=' + encodeURIComponent(shown.map(function (it) { return it.cm + '_' + it.graphName; }).join(','));
			el('slGraphs').href = url || '/graph.html';

			var body = el('slBody');
			if (!graphs || graphs.size === 0) {
				body.innerHTML = '';
			} else if (!shown.length) {
				body.innerHTML = '<div class="tsq-sl-empty">No metrics chosen: pick some with <b>Metrics</b>.</div>';
			} else {
				if (!folded && Array.isArray(state.data.timeline) && state.data.timeline.length) fetchServerLoad(shown);
				var sqlLine = el('slSqlCpu').checked && res !== 'full';
				var colCpu  = getComputedStyle(mountEl).getPropertyValue('--tsq-cpu').trim() || '#198754';
				var rows = overlay ? [shown] : shown.map(function (it) { return [it]; });
				var anySqlLine = !overlay && sqlLine && shown.some(serverLoadSqlCpuOn);
				var cores      = serverLoadCores();
				var colSel     = getComputedStyle(mountEl).getPropertyValue('--tsq-sel').trim() || '#7c3aed';
				var hasSel     = !!serverLoadSelectedCpu();
				var sqlKeyTxt  = '<span class="tsq-sl-key">' + serverLoadSwatch(colCpu, '1.5 3') + 'All SQL CPU' + (cores ? ' (% of ' + cores + (cores === 1 ? ' CPU' : ' CPUs') + ')' : ' (relative shape, not %)') + '</span>'
					+ (hasSel ? ' <span class="tsq-sl-key">' + serverLoadSwatch(colSel, '1.5 3') + 'Selected SQL CPU</span>' : '');
				body.innerHTML = rows.map(function (group) {
					return '<div class="tsq-sl-row">'
						+   '<div class="tsq-sl-title">' + group.map(function (it) {
								// a graph with several series: which line is which (1st solid, the others dashed)
								var d = state.srvLoad.data[it.id];
								var series = !overlay && d && d.lines && d.lines.length > 1
									? ' ' + d.lines.slice(0, 3).map(function (ln, li) {
										return '<span class="tsq-sl-key">' + serverLoadSwatch(it.color, li === 0 ? '' : '4 3') + esc(ln.label) + '</span>';
									}).join(' ') + (d.lines.length > 3 ? ' <span class="tsq-sl-key">(+' + (d.lines.length - 3) + ')</span>' : '')
									: '';
								return '<span><span class="tsq-sl-dot" style="background:' + it.color + ';"></span> ' + esc(it.label)
									+ ' <span class="tsq-sl-badge ' + (it.os ? 'tsq-sl-badge-os">OS' : 'tsq-sl-badge-dbms">DBMS') + '</span>'
									+ series
									+ (!overlay && sqlLine && serverLoadSqlCpuOn(it) ? ' ' + sqlKeyTxt : '')
									+ serverLoadStatusHtml(it) + '</span>';
							}).join(' &nbsp; ') + '</div>'
						+   (overlay ? '' : '<button type="button" class="tsq-sl-remove" data-id="' + esc(group[0].id) + '" title="Remove this metric (add it again with Metrics)"><i class="fa fa-times"></i></button>')
						+   '<canvas data-ids="' + esc(group.map(function (it) { return it.id; }).join(',')) + '" style="height:' + (overlay ? 200 : 78) + 'px;"></canvas>'
						+ '</div>';
				}).join('')
				+ (anySqlLine
					? '<div class="tsq-sl-note">' + serverLoadSwatch(colCpu, '1.5 3') + '<b>Statement CPU</b>: the CPU time of <b>all</b> captured SQL (green dotted) '
						+ (hasSel ? 'and of the <b>selected</b> statement (violet dotted) ' : '')
						+ (cores ? 'as % of the host CPU capacity (' + cores + (cores === 1 ? ' CPU' : ' CPUs') + (serverLoadCoresFrom() ? ', from ' + esc(serverLoadCoresFrom()) : '') + '). The gap up to the CPU line = CPU not used by the Top SQL. '
						         : 'as a <b>relative shape, not %</b>: the CPU count of the host is not known, so the busiest bucket is drawn at 80 % of the chart '
						         + 'height and the others in proportion. Compare <i>when</i> it goes up and down with the CPU line, not <i>how high</i> it is. ')
						+ 'Hover the <b>Statement CPU</b> button for how to read it. Dashed lines = the 2nd and 3rd series of a graph.</div>'
					: '');
			}
			if (isServerLoadMenuOpen()) renderServerLoadMenu();
			drawServerLoad();
		}

		/** The selected statement's CPU ms per bucket (null = none selected, or it has no CPU) */
		function serverLoadSelectedCpu() {
			var row = state.highlightSelected ? getSelectedRow() : null;
			var cpu = row && row.sparkSeries && Array.isArray(row.sparkSeries.cpu) ? row.sparkSeries.cpu.map(function (v) { return Number(v) || 0; }) : null;
			return cpu && cpu.some(function (v) { return v > 0; }) ? cpu : null;
		}

		/**
		 * The host's CPU count: from the per-core OS graph (Host Monitoring), else as the DBMS itself sees it (the top-sql
		 * answer's dbmsCpuCount: Oracle V$OSSTAT NUM_CPUS, SQL Server scheduler_count); 0 = not known
		 */
		function serverLoadCores() {
			if (state.srvLoad.cores > 0) return state.srvLoad.cores;
			return state.data && Number(state.data.dbmsCpuCount) > 0 ? Number(state.data.dbmsCpuCount) : 0;
		}

		/** Where serverLoadCores() comes from, for the texts: '' = Host Monitoring (or not known) */
		function serverLoadCoresFrom() { return state.srvLoad.cores > 0 || !serverLoadCores() ? '' : String(state.data.dbmsCpuCountFrom || 'the DBMS'); }

		/** windowUsage() of a row with this page's window and CPU count, and the tooltip line saying where the CPU count is from */
		function rowWindowUsage(row) {
			var u = windowUsage(state.data, row, serverLoadCores());
			if (u) u.cpuCountNote = u.cpus ? 'CPU count: ' + (serverLoadCoresFrom() || 'Host Monitoring') : '(CPU count not known: no Host Monitoring recorded)';
			return u;
		}

		/**
		 * The Statement CPU lines: with the OS core count = % of the host's CPU capacity, on the host CPU charts only (the DBMS
		 * CPU graphs are % of its engines/schedulers, not of the host); with the DBMS's own count also on the DBMS CPU chart
		 * that is % of the same CPUs (dbmsCpuPct); without a count = its shape only, on all CPU charts.
		 */
		function serverLoadSqlCpuOn(it) {
			if (!it.isCpu) return false;
			if (state.srvLoad.cores > 0) return !!it.hostCpu;
			return serverLoadCores() ? !!(it.hostCpu || it.dbmsCpuPct) : true;
		}

		/** A short line sample for the legends: dash '' = solid, '4 3' = dashed (2nd+ series), '1.5 3' = dotted (SQL CPU) */
		function serverLoadSwatch(color, dash) {
			return '<svg class="tsq-sl-swatch" width="18" height="8" aria-hidden="true"><line x1="0" y1="4" x2="18" y2="4" stroke="' + color + '" stroke-width="2"'
				+ (dash ? ' stroke-dasharray="' + dash + '"' : '') + '/></svg>';
		}

		function isServerLoadMenuOpen() { return !!el('slMenu') && el('slMenu').style.display === 'block'; }

		/** Show/hide the card: Hide in its header, Show in the thin bar that replaces it; remembered */
		function setServerLoadVisible(on) {
			savePref('tsq.srvLoad.visible', String(on));
			renderServerLoad();
			if (on) el('slCard').scrollIntoView({ block: 'nearest' });
		}

		function closeServerLoadMenu() {
			if (!el('slMenu')) return;
			el('slMenu').style.display = 'none';
			el('slMetrics').setAttribute('aria-expanded', 'false');
		}

		/** The Metrics dropdown: OS graphs, then the vendor's; greyed = the server does not record it */
		function renderServerLoadMenu() {
			var vendor = state.data && state.data.vendor;
			if (!vendor) return;
			var items = serverLoadItems(vendor, state.srvLoad.graphs);
			var sel   = serverLoadSelection(vendor, items);
			var vName = { ase: 'SAP ASE', sqlserver: 'SQL Server', postgres: 'Postgres', oracle: 'Oracle', mysql: 'MySQL', db2: 'Db2', hana: 'SAP HANA' }[vendor] || vendor;

			function itemHtml(it) {
				// chosen: its place among the charts, in the order the metrics were picked in (1 = top)
				var ord = sel.ids.indexOf(it.id) + 1, on = ord > 0;
				return '<button type="button" class="tsq-sl-item" role="option" data-id="' + esc(it.id) + '"'
					+ ' aria-selected="' + on + '"' + (it.recorded ? '' : ' aria-disabled="true"')
					+ ' title="' + esc((on ? 'Chart ' + ord + ' of ' + sel.ids.length + ' (charts are in the order they were picked in). ' : '')
						+ (it.recorded ? it.cm + ' / ' + it.graphName : 'Not recorded for this server')) + '">'
					+   '<span class="tsq-sl-item-chk">' + (on ? '<span class="tsq-sl-item-ord">' + ord + '</span>' : '') + '</span>'
					+   '<span class="tsq-sl-dot" style="background:' + it.color + ';"></span>'
					+   esc(it.label)
					+   ' <span class="tsq-sl-badge ' + (it.os ? 'tsq-sl-badge-os">OS' : 'tsq-sl-badge-dbms">DBMS') + '</span>'
					+   '<span class="tsq-sl-item-src">' + esc(it.recorded ? it.cm + ' / ' + it.graphName : 'not recorded') + '</span>'
					+ '</button>';
			}
			if (state.srvLoad.picker) { renderServerLoadPicker(vendor, items); return; }
			var os     = items.filter(function (it) { return it.os && !it.custom; });
			var dbms   = items.filter(function (it) { return !it.os && !it.custom; });
			var custom = items.filter(function (it) { return it.custom; });
			el('slMenu').innerHTML =
				  '<div class="tsq-sl-menu-h">Operating system (preferred when recorded)</div>' + os.map(itemHtml).join('')
				+ (dbms.length ? '<div class="tsq-sl-menu-h">' + esc(vName) + ' (DBMS counters)</div>' + dbms.map(itemHtml).join('') : '')
				+ (custom.length ? '<div class="tsq-sl-menu-h">Other graphs (picked with More graphs)</div>' + custom.map(itemHtml).join('') : '')
				+ '<button type="button" class="tsq-sl-item tsq-sl-more" data-act="more" title="Pick any other graph DbxCentral records for this server">'
				+   '<span class="tsq-sl-item-chk"><i class="fa fa-plus"></i></span>More graphs... <span class="tsq-sl-item-src">all ' + (state.srvLoad.graphs ? state.srvLoad.graphs.size : 0) + ' recorded graphs</span></button>'
				+ '<div class="tsq-sl-menu-foot">'
				+   '<button type="button" class="tsq-btn" data-act="default">Reset to ' + esc(vName) + ' default</button>'
				+   '<button type="button" class="tsq-btn" data-act="clear">Clear</button>'
				+   '<span class="tsq-sl-sub">The numbers = the chart order (the order picked in). Remembered per DBMS vendor in this browser.</span>'
				+ '</div>';
		}

		/** "More graphs...": every graph DbxCentral records for the server (not in the lists above), by category, with a filter */
		function renderServerLoadPicker(vendor, items) {
			var have = {};
			items.forEach(function (it) { if (it.recorded) have[it.cm + '/' + it.graphName] = it; });
			var chosen = serverLoadSelection(vendor, items).ids;
			var flt    = (state.srvLoad.pickerFilter || '').toLowerCase();
			var byCat  = {};
			(state.srvLoad.graphs ? Array.from(state.srvLoad.graphs.values()) : []).forEach(function (g) {
				var key = g.cmName + '/' + g.graphName;
				var it  = have[key];
				if (it && !it.custom) return; // in the lists already
				var txt = (g.graphLabel || '') + ' ' + key;
				if (flt && txt.toLowerCase().indexOf(flt) < 0) return;
				(byCat[g.graphCategory || 'OTHER'] = byCat[g.graphCategory || 'OTHER'] || []).push(g);
			});
			var cats = Object.keys(byCat).sort();
			el('slMenu').innerHTML =
				  '<div class="tsq-sl-picker-top">'
				+   '<button type="button" class="tsq-btn" data-act="back"><i class="fa fa-arrow-left"></i> Back</button>'
				+   '<input type="search" class="tsq-sl-picker-flt" placeholder="Filter graphs..." value="' + esc(state.srvLoad.pickerFilter || '') + '">'
				+ '</div>'
				+ (cats.length ? cats.map(function (c) {
					return '<div class="tsq-sl-menu-h">' + esc(c) + '</div>' + byCat[c].map(function (g) {
						var id = 'g:' + g.cmName + '/' + g.graphName, on = chosen.indexOf(id) >= 0;
						return '<button type="button" class="tsq-sl-item" role="option" data-id="' + esc(id) + '" aria-selected="' + on + '" title="' + esc((g.graphLabel || g.graphName) + ' - ' + g.cmName + ' / ' + g.graphName) + '">'
							+ '<span class="tsq-sl-item-chk">' + (on ? '<i class="fa fa-check"></i>' : '') + '</span>'
							+ '<span class="tsq-sl-pick-lbl">' + esc(g.graphLabel || g.graphName) + '</span></button>';
					}).join('');
				}).join('') : '<div class="tsq-sl-empty">No graph matches the filter.</div>');
			var inp = el('slMenu').querySelector('.tsq-sl-picker-flt');
			inp.addEventListener('input', function () {
				state.srvLoad.pickerFilter = inp.value;
				var pos = inp.selectionStart;
				renderServerLoadMenu();
				var again = el('slMenu').querySelector('.tsq-sl-picker-flt');
				again.focus();
				again.setSelectionRange(pos, pos);
			});
		}

		/** Metrics dropdown click: tick/untick a metric (or reset/clear/More graphs/Back) and remember it for the vendor */
		function onServerLoadMenuClick(ev) {
			var vendor = state.data && state.data.vendor;
			var t = ev.target.closest('[data-id],[data-act]');
			if (!vendor || !t || t.getAttribute('aria-disabled') === 'true') return;
			var key = 'tsq.srvLoad.metrics.' + vendor;
			var act = t.getAttribute('data-act');
			if (act === 'more' || act === 'back') {
				state.srvLoad.picker = act === 'more';
				state.srvLoad.pickerFilter = '';
				renderServerLoadMenu();
				var menu = el('slMenu'), r = el('slMetrics').getBoundingClientRect(); // the picker is wider: keep it on the screen
				menu.style.left = Math.round(Math.max(8, Math.min(r.left, window.innerWidth - menu.offsetWidth - 8))) + 'px';
				if (act === 'more') menu.querySelector('.tsq-sl-picker-flt').focus();
				return;
			} else if (act === 'default') {
				try { window.localStorage.removeItem(key); } catch (e) { /* not remembered */ }
			} else if (act === 'clear') {
				savePref(key, '');
			} else {
				toggleServerLoadMetric(t.getAttribute('data-id'));
				return;
			}
			renderServerLoad();
		}

		/** Show / hide one Server Load metric and remember it for the vendor (the dropdown and a row's remove button) */
		function toggleServerLoadMetric(id) {
			var vendor = state.data && state.data.vendor;
			if (!vendor) return;
			var items = serverLoadItems(vendor, state.srvLoad.graphs);
			var ids   = serverLoadChosenIds(vendor, items);
			var sel   = serverLoadSelection(vendor, items);
			if (sel.ids.indexOf(id) >= 0) {
				// shown -> off; the DBMS CPU shown instead of OS CPU also takes OS CPU with it
				var isFallback = !!sel.fallback && sel.fallback.id === id;
				ids = ids.filter(function (x) { return x !== id && !(isFallback && x === 'osCpu'); });
				if (id.indexOf('g:') === 0 && !state.srvLoad.picker) ids = ids.filter(function (x) { return x !== id; });
			} else if (ids.indexOf(id) < 0) {
				ids.push(id);
			}
			savePref('tsq.srvLoad.metrics.' + vendor, ids.join(','));
			renderServerLoad();
		}

		/**
		 * Read the graph data of the shown Server Load metrics for the Top SQL window (only what is not read yet).
		 * DbxCentral averages (MAX for agg 'max' items) over spans of a quarter bucket, at least 1 minute; the spans start
		 * at its first sample, not on the bucket boundaries, so foldServerLoad() puts them into the timeline buckets here.
		 * Items of the same graph and agg share one request. When it arrives: state.srvLoad.data[id], then renderServerLoad().
		 */
		function fetchServerLoad(shown) {
			var buckets  = state.data.timeline;
			var bucketMs = (Number(state.data.bucketSec) || 300) * 1000;
			var winKey   = state.srv + '|' + buckets[0].epochMs + '|' + buckets.length + '|' + bucketMs;
			if (state.srvLoad.winKey !== winKey) {
				state.srvLoad.winKey  = winKey;
				state.srvLoad.data    = {};
				state.srvLoad.peak    = {};
				state.srvLoad.full    = {};
				state.srvLoad.fetches = {};
			}
			var minutes = Math.max(1, Math.floor(bucketMs / 60000 / 4));
			var start   = fmtLocalTs(new Date(buckets[0].epochMs));
			var end     = fmtLocalTs(new Date(buckets[buckets.length - 1].epochMs + bucketMs));

			// the host's CPU count, for the Statement CPU lines in % (once per server): the c-0, c-1, ... series of the per-core OS graph
			if (state.srvLoad.cores === undefined) {
				var srv = state.srv;
				if (!(state.srvLoad.graphs && state.srvLoad.graphs.has('CmOsMpstat/MpCpu'))) {
					state.srvLoad.cores = 0;
				} else {
					state.srvLoad.cores = null; // reading
					fetch('/api/graph/data?sessionName=' + encodeURIComponent(srv) + '&cmName=CmOsMpstat&graphName=MpCpu'
						+ '&startTime=' + encodeURIComponent(start) + '&endTime=' + encodeURIComponent(end)
						+ '&sampleType=MAX_OVER_MINUTES&sampleValue=' + Math.max(1, Math.floor(bucketMs / 60000)), { credentials: 'same-origin' })
						.then(function (r) { return r.ok ? r.json() : []; })
						.then(function (list) {
							var n = 0;
							(Array.isArray(list) ? list : []).forEach(function (row) {
								n = Math.max(n, Object.keys(row.data || {}).filter(function (k) { return /^c-\d+$/.test(k); }).length);
							});
							if (state.srvLoad.srv !== srv) return;
							var coresBefore = serverLoadCores();
							state.srvLoad.cores = n;
							renderServerLoad();
							// the CPU Time texts in the list and the inspector show "% of the host's CPU capacity" with this count
							if (serverLoadCores() !== coresBefore && state.viewMode === 'workbench' && state.rankBy !== 'chatty' && state.rankBy !== 'gone') {
								renderWorkbenchTable(getVisibleRows());
								renderInspector();
							}
						})
						.catch(function () { if (state.srvLoad.srv === srv) { state.srvLoad.cores = 0; renderServerLoad(); } });
				}
			}

			// one read into one of the caches (data = bucket average, peak = bucket max, full = the samples); same URL = one request
			function read(cache, it, sampleType, sampleValue, toEntry) {
				if (cache[it.id]) return; // read (or being read)
				cache[it.id] = { loading: true };
				var url = '/api/graph/data?sessionName=' + encodeURIComponent(state.srv)
					+ '&cmName='      + encodeURIComponent(it.cm)
					+ '&graphName='   + encodeURIComponent(it.graphName)
					+ '&startTime='   + encodeURIComponent(start)
					+ '&endTime='     + encodeURIComponent(end)
					+ '&sampleType='  + sampleType
					+ (sampleValue ? '&sampleValue=' + sampleValue : '');
				if (!state.srvLoad.fetches[url]) {
					state.srvLoad.fetches[url] = fetch(url, { credentials: 'same-origin' })
						.then(function (r) {
							if (!r.ok) throw new Error('HTTP ' + r.status);
							return r.json();
						});
				}
				state.srvLoad.fetches[url]
					.then(function (list) {
						if (state.srvLoad.winKey !== winKey) return; // another window meanwhile
						cache[it.id] = toEntry(Array.isArray(list) ? list : []);
						renderServerLoad();
					})
					.catch(function (err) {
						if (state.srvLoad.winKey !== winKey) return;
						cache[it.id] = { error: err.message || String(err) };
						renderServerLoad();
					});
			}

			var res      = serverLoadRes();
			var fullStep = serverLoadFullStep();
			shown.forEach(function (it) {
				read(state.srvLoad.data, it, it.agg === 'max' ? 'MAX_OVER_MINUTES' : 'AVG_OVER_MINUTES', minutes, function (list) {
					return { lines: foldServerLoad(it, list, buckets, bucketMs) };
				});
				if (res === 'peaks') // the highest sample per bucket: MAX over the same spans
					read(state.srvLoad.peak, it, 'MAX_OVER_MINUTES', minutes, function (list) {
						return { lines: serverLoadBucketMax(serverLoadSeries(it, list), buckets, bucketMs) };
					});
				if (res === 'full') { // every sample; on long periods MAX per few minutes (about 2000 points)
					read(state.srvLoad.full, it, fullStep ? 'MAX_OVER_MINUTES' : 'ALL', fullStep, function (list) {
						var series = serverLoadSeries(it, list);
						return { series: series, peak: serverLoadBucketMax(series, buckets, bucketMs), stepMs: serverLoadMedianStep(series) };
					});
				}
			});
		}

		/** The Server Load resolution: 'avg' (one value per bucket) | 'peaks' (+ band up to the bucket max) | 'full' (the samples, default) */
		function serverLoadRes() {
			var r = loadPref('tsq.srvLoad.res', 'full');
			return r === 'avg' || r === 'peaks' ? r : 'full';
		}

		/** Full resolution: 0 = read every sample (periods up to about 33 hours), else MAX over this many minutes (about 2000 points) */
		function serverLoadFullStep() {
			var tl = state.data && state.data.timeline;
			if (!Array.isArray(tl) || !tl.length) return 0;
			var spanMin = tl.length * (Number(state.data.bucketSec) || 300) / 60;
			return spanMin <= 2000 ? 0 : Math.ceil(spanMin / 2000);
		}

		/** The series names of an item that the graph data has: the item's series that exist, else all */
		function serverLoadLabels(it, list) {
			var have = {};
			list.forEach(function (d) { Object.keys(d.data || {}).forEach(function (l) { have[l] = true; }); });
			var labels = (it.series || []).filter(function (l) { return have[l]; });
			return labels.length ? labels : Object.keys(have);
		}

		/**
		 * Graph samples -> the drawn series as points [[epochMs, value], ...]: the same series (and names) as
		 * foldServerLoad(), folded into one per sample when the item says combine 'max' | 'sum'. At most 6.
		 */
		function serverLoadSeries(it, list) {
			var labels = serverLoadLabels(it, list);
			var lines  = labels.map(function (label) { return { label: label, pts: [] }; });
			var folded = (it.combine && labels.length > 1) ? { label: (it.combine === 'max' ? 'busiest of ' : 'sum of ') + labels.length, pts: [] } : null;
			list.forEach(function (d) {
				var t = Date.parse(d.sessionSampleTime);
				if (!isFinite(t)) return;
				var acc = null;
				labels.forEach(function (label, li) {
					var v = d.data ? d.data[label] : null;
					if (v === null || v === undefined || !isFinite(v)) return;
					if (folded) acc = (acc === null) ? v : (it.combine === 'max' ? Math.max(acc, v) : acc + v);
					else lines[li].pts.push([t, v]);
				});
				if (folded && acc !== null) folded.pts.push([t, acc]);
			});
			return (folded ? [folded] : lines).slice(0, 6);
		}

		/** Sample series -> the highest value per timeline bucket (null = no sample), as foldServerLoad() lines */
		function serverLoadBucketMax(series, buckets, bucketMs) {
			var n = buckets.length, t0 = buckets[0].epochMs;
			return series.map(function (s) {
				var max = new Array(n).fill(null);
				s.pts.forEach(function (p) {
					var i = Math.floor((p[0] - t0) / bucketMs);
					if (i >= 0 && i < n && (max[i] === null || p[1] > max[i])) max[i] = p[1];
				});
				return { label: s.label, values: max };
			});
		}

		/** The usual time between two samples (median), to see gaps (a stopped collector) in the Full resolution line */
		function serverLoadMedianStep(series) {
			var pts = series.length ? series[0].pts : [];
			var d = [];
			for (var i = 1; i < pts.length; i++) d.push(pts[i][0] - pts[i - 1][0]);
			d.sort(function (a, b) { return a - b; });
			return d.length ? d[Math.floor(d.length / 2)] : 60000;
		}

		/**
		 * The periods without samples of an item, as [fromMs, toMs], the same as the drawn line breaks: Full = more than
		 * 3 usual sample steps (at least 90 s) between two samples, or before the first / after the last; else = empty
		 * buckets. Not after now. [] when the item has no values at all.
		 */
		function serverLoadGaps(id, buckets, bucketMs) {
			var n = buckets.length, t0 = buckets[0].epochMs, gaps = [];
			var tEnd = Math.min(t0 + n * bucketMs, Date.now());
			var full = serverLoadRes() === 'full' ? state.srvLoad.full[id] : null;
			if (full && full.series && full.series[0]) {
				var pts = full.series[0].pts, gapMs = Math.max(3 * full.stepMs, 90000);
				if (!pts.length) return gaps;
				if (pts[0][0] - t0 > gapMs) gaps.push([t0, pts[0][0]]);
				for (var i = 1; i < pts.length; i++)
					if (pts[i][0] - pts[i - 1][0] > gapMs) gaps.push([pts[i - 1][0], pts[i][0]]);
				if (tEnd - pts[pts.length - 1][0] > gapMs) gaps.push([pts[pts.length - 1][0], tEnd]);
				return gaps;
			}
			var d = state.srvLoad.data[id];
			if (!d || !d.lines || !d.lines.length) return gaps;
			var has = buckets.map(function (b, i) {
				return t0 + i * bucketMs >= tEnd || d.lines.some(function (ln) { return ln.values[i] !== null; });
			});
			if (!d.lines.some(function (ln) { return ln.values.some(function (v) { return v !== null; }); })) return gaps;
			for (var k = 0; k < n; k++) {
				if (has[k]) continue;
				var j = k;
				while (j + 1 < n && !has[j + 1]) j++;
				gaps.push([t0 + k * bucketMs, Math.min(t0 + (j + 1) * bucketMs, tEnd)]);
				k = j;
			}
			return gaps;
		}

		/** A gap for the tooltip: "04:02 - 04:47 (45 min)", with the date when it is not the same day */
		function fmtServerLoadGap(g) {
			var a = new Date(g[0]), b = new Date(g[1]);
			var day = function (d) { return d.getFullYear() + '-' + ('0' + (d.getMonth() + 1)).slice(-2) + '-' + ('0' + d.getDate()).slice(-2) + ' '; };
			var sameDay = a.toDateString() === b.toDateString();
			var min = Math.round((g[1] - g[0]) / 60000);
			return (sameDay ? '' : day(a)) + a.toTimeString().slice(0, 5) + ' - ' + (sameDay ? '' : day(b)) + b.toTimeString().slice(0, 5)
				+ ' (' + (min < 120 ? min + ' min' : (min / 60).toFixed(1) + ' h') + ')';
		}

		/** The bucket maxima of an item for the current resolution (null = Avg, or not read yet) */
		function serverLoadPeak(id) {
			var res = serverLoadRes();
			var d = res === 'peaks' ? state.srvLoad.peak[id] : res === 'full' ? state.srvLoad.full[id] : null;
			return d ? (d.lines || d.peak || null) : null;
		}

		/**
		 * Graph samples -> one value per timeline bucket (null = no sample in that bucket), per drawn series:
		 * the item's series that exist (else all), averaged (or MAX for agg 'max') per bucket,
		 * folded into one line when the item says combine 'max' | 'sum'. At most 6 lines.
		 */
		function foldServerLoad(it, list, buckets, bucketMs) {
			var n = buckets.length, t0 = buckets[0].epochMs;
			var labels = serverLoadLabels(it, list);

			var lines = labels.map(function (label) {
				var sum = new Array(n).fill(0), cnt = new Array(n).fill(0), max = new Array(n).fill(null);
				list.forEach(function (d) {
					var i = Math.floor((Date.parse(d.sessionSampleTime) - t0) / bucketMs);
					var v = d.data ? d.data[label] : null;
					if (!(i >= 0 && i < n) || v === null || v === undefined || !isFinite(v)) return;
					sum[i] += v;
					cnt[i]++;
					if (max[i] === null || v > max[i]) max[i] = v;
				});
				return {
					label:  label,
					values: cnt.map(function (c, i) { return c ? (it.agg === 'max' ? max[i] : sum[i] / c) : null; })
				};
			});

			if (it.combine && lines.length > 1) {
				var folded = new Array(n).fill(null);
				lines.forEach(function (ln) {
					ln.values.forEach(function (v, i) {
						if (v === null) return;
						folded[i] = (folded[i] === null) ? v : (it.combine === 'max' ? Math.max(folded[i], v) : folded[i] + v);
					});
				});
				lines = [{ label: it.combine === 'max' ? 'busiest of ' + lines.length : 'sum of ' + lines.length, values: folded }];
			}
			return lines.slice(0, 6);
		}

		/** A row's read state, shown after its title: reading / no data / error ('' when there are values) */
		function serverLoadStatusHtml(it) {
			var d = state.srvLoad.data && state.srvLoad.data[it.id];
			if (!d || d.loading)
				return ' <span class="tsq-sl-status"><i class="fa fa-spinner fa-spin"></i> reading...</span>';
			if (d.error)
				return ' <span class="tsq-sl-status tsq-sl-warn" title="' + esc(d.error) + '"><i class="fa fa-exclamation-triangle"></i> could not read the graph data</span>';
			var any = d.lines.some(function (ln) { return ln.values.some(function (v) { return v !== null; }); });
			if (!any) return ' <span class="tsq-sl-status">no data in DbxCentral for this period</span>';
			// Peaks / Full: their own read (until then the bucket average is drawn)
			var res = serverLoadRes();
			var x = res === 'peaks' ? state.srvLoad.peak[it.id] : res === 'full' ? state.srvLoad.full[it.id] : null;
			if (x && x.loading)
				return ' <span class="tsq-sl-status"><i class="fa fa-spinner fa-spin"></i> reading ' + (res === 'full' ? 'the samples' : 'the peaks') + '...</span>';
			if (x && x.error)
				return ' <span class="tsq-sl-status tsq-sl-warn" title="' + esc(x.error) + '"><i class="fa fa-exclamation-triangle"></i> could not read ' + (res === 'full' ? 'the samples' : 'the peaks') + ': showing the average</span>';
			return '';
		}

		/** A Server Load value: 2 decimals under 1, 1 under 100, then compact counts ("12.3K") */
		function fmtLoadValue(v) {
			var a = Math.abs(v);
			if (a < 1)   return v.toFixed(2);
			if (a < 100) return v.toFixed(1);
			return fmtCount(v);
		}

		/**
		 * Draw the Server Load charts: the bucket x positions are the SQL Activity Timeline's (slot i = i * W/n, no
		 * gutter), so a spike lines up with the bars below. Per item its first series is a filled line, more series
		 * are dashed; empty buckets break the line. % items are scaled 0..100, the others 0..their max rounded up.
		 * Stacked: one canvas per item, with the SQL CPU (timeline) as a dotted line on CPU items when switched on.
		 * Overlay: one canvas, every item on its own scale. hoverIdx: the bucket under the mouse (-1 = none).
		 * Resolution Peaks: + a band from the first series up to the highest sample of each bucket. Full: the samples
		 * on the time axis instead of the bucket line (until they are read: the bucket line), no SQL CPU lines.
		 */
		function drawServerLoad(hoverIdx) {
			var body = el('slBody');
			if (!body || !body.offsetParent || !state.data || !Array.isArray(state.data.timeline)) return;
			var buckets = state.data.timeline, n = buckets.length;
			if (!n) return;
			if (hoverIdx === undefined) hoverIdx = -1;

			var cs      = getComputedStyle(mountEl);
			var colMute = cs.getPropertyValue('--tsq-muted').trim()   || '#777';
			var colGrid = cs.getPropertyValue('--tsq-sl-grid').trim() || '#eef0f3';
			var colCpu  = cs.getPropertyValue('--tsq-cpu').trim()     || '#198754';
			var colFg   = cs.getPropertyValue('--tsq-fg').trim()      || '#1f2328';
			var colBase = cs.getPropertyValue('--tsq-sl-base').trim() || '#9aa3ad';
			var colCard = cs.getPropertyValue('--tsq-card').trim()    || '#ffffff';
			var overlay = loadPref('tsq.srvLoad.layout', 'stack') === 'overlay';
			var res     = serverLoadRes();
			var sqlLine = loadPref('tsq.srvLoad.sqlCpu', 'false') === 'true' && res !== 'full';
			var byId = {};
			serverLoadItems(state.data.vendor, state.srvLoad.graphs).forEach(function (it) { byId[it.id] = it; });

			var sqlCpu = buckets.map(function (b) { return Number(b.cpuMs) || 0; });
			var sqlMax = Math.max.apply(null, sqlCpu);
			var sqlCores = serverLoadCores();
			var sqlBucketMs = (Number(state.data.bucketSec) || 300) * 1000;

			// the buckets where the selected SQL ran, shaded as in the timeline: only when it ran in < 60 % of them
			var selRow = state.highlightSelected ? getSelectedRow() : null;
			var selRan = buckets.map(function (b, i) {
				return !!selRow && ((Number((selRow.sparkExecs || [])[i]) || 0) > 0 || (Number((selRow.sparkElapsedMs || [])[i]) || 0) > 0);
			});
			var selCnt = selRan.filter(Boolean).length;
			var shadeSel = selCnt > 0 && selCnt < n * 0.6;
			var colSelBg = cs.getPropertyValue('--tsq-sel-bg').trim() || 'rgba(124, 58, 237, 0.14)';
			var colIo    = cs.getPropertyValue('--tsq-io').trim()     || '#0d6efd';
			var colSel   = cs.getPropertyValue('--tsq-sel').trim()    || '#7c3aed';
			// the selected statement's CPU per bucket (its sparkSeries.cpu), on the same scale as all SQL
			var selCpu = serverLoadSelectedCpu();

			body.querySelectorAll('canvas[data-ids]').forEach(function (canvas) {
				var rect = canvas.getBoundingClientRect();
				if (rect.width <= 0 || rect.height <= 0) return;
				var dpr = window.devicePixelRatio || 1;
				canvas.width  = Math.round(rect.width * dpr);
				canvas.height = Math.round(rect.height * dpr);
				var ctx = canvas.getContext('2d');
				ctx.scale(dpr, dpr);
				var W = rect.width, H = rect.height, slotW = W / n;
				var titleEl = canvas.parentNode.querySelector('.tsq-sl-title');
				var padT = (titleEl ? titleEl.offsetHeight : 14) + 4, padB = 3;
				var plotH = Math.max(10, H - padT - padB);
				ctx.clearRect(0, 0, W, H);

				var items = canvas.getAttribute('data-ids').split(',')
					.map(function (id) { return byId[id]; })
					.filter(function (it) { var d = it && state.srvLoad.data[it.id]; return d && d.lines; });

				// selected SQL, hover column (not while brushing, as the timeline), grid (top / middle, dotted quarters),
				// the 0 line darker (low values are read from it), the periods without samples hatched
				if (shadeSel) {
					ctx.fillStyle = colSelBg;
					selRan.forEach(function (ran, i) { if (ran) ctx.fillRect(i * slotW, padT, slotW, plotH); });
				}
				if (hoverIdx >= 0 && hoverIdx < n && !state.brushDrag) {
					ctx.fillStyle = 'rgba(128, 140, 160, 0.16)';
					ctx.fillRect(hoverIdx * slotW, padT, slotW, plotH);
				}
				ctx.save();
				ctx.lineWidth = 1;
				[0, 0.25, 0.5, 0.75, 1].forEach(function (f) {
					var gy = Math.round(padT + plotH * f) + 0.5;
					ctx.strokeStyle = f === 1 ? colBase : colGrid;
					ctx.setLineDash(f === 0.25 || f === 0.75 ? [2, 3] : []);
					ctx.beginPath(); ctx.moveTo(0, gy); ctx.lineTo(W, gy); ctx.stroke();
				});
				if (items.length) {
					var gapT0 = buckets[0].epochMs, gapSpan = n * sqlBucketMs;
					ctx.strokeStyle = colMute;
					ctx.globalAlpha = 0.35;
					serverLoadGaps(items[0].id, buckets, sqlBucketMs).forEach(function (g) {
						var gx0 = (g[0] - gapT0) / gapSpan * W, gx1 = (g[1] - gapT0) / gapSpan * W;
						ctx.save();
						ctx.beginPath(); ctx.rect(gx0, padT, gx1 - gx0, plotH); ctx.clip();
						for (var hx0 = gx0 - plotH; hx0 < gx1; hx0 += 5) {
							ctx.beginPath(); ctx.moveTo(hx0, padT + plotH); ctx.lineTo(hx0 + plotH, padT); ctx.stroke();
						}
						ctx.restore();
					});
				}
				ctx.restore();

				function scaleOf(it) {
					var mx = 0;
					state.srvLoad.data[it.id].lines.concat(serverLoadPeak(it.id) || []).forEach(function (ln) {
						ln.values.forEach(function (v) { if (v !== null && v > mx) mx = v; });
					});
					if (it.unit === '%' && mx <= 100) return 100;
					if (!(mx > 0)) return 1;
					var p = Math.pow(10, Math.floor(Math.log10(mx))); // round up to 1, 2, 2.5, 5 or 10 x 10^k
					return [1, 2, 2.5, 5, 10].map(function (f) { return f * p; }).filter(function (s) { return s >= mx; })[0];
				}
				function line(values, scale, color, dash, width, fill) {
					var ys = values.map(function (v) { return v === null ? null : padT + plotH - (Math.min(v, scale) / scale) * plotH; });
					ctx.save();
					ctx.strokeStyle = color;
					ctx.fillStyle   = color;
					ctx.lineWidth   = width;
					ctx.setLineDash(dash);
					for (var i = 0; i < n; i++) { // one stretch of non-empty buckets at a time
						if (ys[i] === null) continue;
						var j = i;
						while (j + 1 < n && ys[j + 1] !== null) j++;
						var x0 = i * slotW + slotW / 2;
						if (j === i) {
							ctx.beginPath(); ctx.arc(x0, ys[i], 1.6, 0, Math.PI * 2); ctx.fill();
						} else {
							ctx.beginPath();
							for (var k = i; k <= j; k++) ctx.lineTo(k * slotW + slotW / 2, ys[k]);
							ctx.stroke();
							if (fill) {
								ctx.lineTo(j * slotW + slotW / 2, padT + plotH);
								ctx.lineTo(x0, padT + plotH);
								ctx.closePath();
								ctx.globalAlpha = 0.13;
								ctx.fill();
								ctx.globalAlpha = 1;
							}
						}
						i = j;
					}
					ctx.restore();
				}
				// Peaks: a light band from the bucket average (lo) up to the bucket's highest sample (hi), hi as a thin dotted line
				function band(lo, hi, scale, color) {
					var y = function (v) { return padT + plotH - (Math.min(v, scale) / scale) * plotH; };
					var ok = function (i) { return lo[i] !== null && hi[i] !== null && hi[i] !== undefined; };
					ctx.save();
					ctx.fillStyle = color;
					ctx.globalAlpha = 0.22;
					for (var i = 0; i < n; i++) {
						if (!ok(i)) continue;
						var j = i;
						while (j + 1 < n && ok(j + 1)) j++;
						ctx.beginPath();
						for (var k = i; k <= j; k++) ctx.lineTo(k * slotW + slotW / 2, y(hi[k]));
						for (k = j; k >= i; k--) ctx.lineTo(k * slotW + slotW / 2, y(lo[k]));
						if (j === i) { ctx.lineTo(i * slotW + slotW / 2 + 1, y(lo[i])); ctx.lineTo(i * slotW + slotW / 2 + 1, y(hi[i])); }
						ctx.closePath();
						ctx.fill();
						i = j;
					}
					ctx.restore();
					line(hi, scale, color, [2, 2], 0.8, false);
				}
				// Full: the samples on the time axis (x = time, the same axis as the buckets); a gap > 3 samples breaks the line.
				// fill: a light area down to 0 under each stretch (as the bucket line)
				function samples(pts, stepMs, scale, color, dash, width, fill) {
					var t0 = buckets[0].epochMs, spanMs = n * sqlBucketMs, gapMs = Math.max(3 * stepMs, 90000);
					var xOf = function (t) { return (t - t0) / spanMs * W; };
					var yOf = function (v) { return padT + plotH - (Math.min(v, scale) / scale) * plotH; };
					var runs = [], run = null;
					for (var i = 0; i < pts.length; i++) {
						if (i === 0 || pts[i][0] - pts[i - 1][0] > gapMs) runs.push(run = []);
						run.push(pts[i]);
					}
					ctx.save();
					ctx.strokeStyle = color;
					ctx.fillStyle   = color;
					ctx.lineWidth   = width;
					ctx.lineJoin    = 'round';
					ctx.setLineDash(dash);
					runs.forEach(function (r) {
						if (r.length === 1) {
							ctx.beginPath(); ctx.arc(xOf(r[0][0]), yOf(r[0][1]), 1.6, 0, Math.PI * 2); ctx.fill();
							return;
						}
						ctx.beginPath();
						r.forEach(function (p) { ctx.lineTo(xOf(p[0]), yOf(p[1])); });
						ctx.stroke();
						if (fill) {
							ctx.lineTo(xOf(r[r.length - 1][0]), padT + plotH);
							ctx.lineTo(xOf(r[0][0]), padT + plotH);
							ctx.closePath();
							ctx.globalAlpha = 0.13;
							ctx.fill();
							ctx.globalAlpha = 1;
						}
					});
					ctx.restore();
				}

				var scaleTxt = '', midTxt = '', valueTxt = [];
				items.forEach(function (it) {
					var lines = state.srvLoad.data[it.id].lines;
					var scale = scaleOf(it);
					var peak  = serverLoadPeak(it.id);
					var full  = res === 'full' ? state.srvLoad.full[it.id] : null;
					if (full && full.series) {
						full.series.forEach(function (s, li) {
							samples(s.pts, full.stepMs, scale, it.color, li === 0 ? [] : [4, 3], li === 0 ? 1.3 : 1.1, li === 0 && !overlay);
						});
					} else {
						if (peak && peak[0] && lines[0]) band(lines[0].values, peak[0].values, scale, it.color);
						lines.forEach(function (ln, li) {
							line(ln.values, scale, it.color, li === 0 ? [] : [4, 3], li === 0 ? 1.6 : 1.2, li === 0 && !overlay);
						});
					}
					if (!overlay) {
						scaleTxt = fmtLoadValue(scale) + (it.unit ? ' ' + it.unit : '');
						midTxt   = Number.isInteger(scale / 2) ? String(scale / 2) : fmtLoadValue(scale / 2);
						if (sqlLine && sqlMax > 0 && serverLoadSqlCpuOn(it)) {
							// with the core count: % of the host's CPU capacity, on its 0-100 % axis (a long statement's CPU,
							// counted when it ends, can go above: cut at the top); without: the shape, all SQL at most 80 % high
							var toY = function (v) { return sqlCores ? Math.min(v / (sqlBucketMs * sqlCores) * 100, scale) : v / sqlMax * scale * 0.8; };
							ctx.save();
							if (!sqlCores) ctx.globalAlpha = 0.5; // relative shape only: paler, it is not a % value
							line(sqlCpu.map(toY), scale, colCpu, [1.5, 3], 1.8, false);
							if (selCpu) line(selCpu.map(toY), scale, colSel, [1.5, 3], 2, false);
							ctx.restore();
						}
						// the values, without the series names: the title names them with a line sample, in this order (at most 3, all in the tooltip)
						var pick = function (values) { return hoverIdx >= 0 ? values[hoverIdx] : values.reduce(function (m, x) { return x !== null && (m === null || x > m) ? x : m; }, null); };
						var vals = lines.slice(0, 3).map(function (ln, li) {
							var v  = pick(ln.values);
							var pv = peak && peak[li] ? pick(peak[li].values) : null; // Peaks / Full: and the highest sample
							return (v === null || v === undefined ? '-' : fmtLoadValue(v)) + (pv === null || pv === undefined ? '' : ' \u2191' + fmtLoadValue(pv));
						});
						valueTxt.push(vals.join(' / ') + (it.unit ? ' ' + it.unit : ''));
					}
				});

				// scale (left: the top under its grid line, the middle and 0 above theirs, with a halo over the lines)
				// and value: max, or at the hovered bucket (right, above the plot)
				ctx.font = '10px Consolas, monospace';
				ctx.fillStyle = colMute;
				ctx.save();
				ctx.strokeStyle = colCard;
				ctx.lineWidth = 3;
				ctx.lineJoin = 'round';
				var axisTxt = [[overlay ? '% graphs 0-100 %, others 0-their max' : scaleTxt, padT + 11], ['0', padT + plotH - 2]];
				if (midTxt && plotH >= 40) axisTxt.push([midTxt, padT + plotH / 2 - 2]);
				axisTxt.forEach(function (a) { ctx.strokeText(a[0], 3, a[1]); ctx.fillText(a[0], 3, a[1]); });
				ctx.restore();
				if (valueTxt.length) {
					var txt = (hoverIdx >= 0 ? (buckets[hoverIdx].label || '') + '  ' : 'max  ') + valueTxt.join('  ');
					ctx.font = '11px Consolas, monospace';
					ctx.textAlign = 'right';
					ctx.fillStyle = hoverIdx >= 0 ? colFg : colMute;
					ctx.fillText(txt, W - 4, padT - 5);
					ctx.textAlign = 'left';
				}

				// Full: the exact time under the mouse
				if (res === 'full' && hoverIdx >= 0 && state.srvLoad.hoverT !== null && !state.brushDrag) {
					var hx = Math.round((state.srvLoad.hoverT - buckets[0].epochMs) / (n * sqlBucketMs) * W) + 0.5;
					ctx.save();
					ctx.strokeStyle = colFg;
					ctx.globalAlpha = 0.55;
					ctx.setLineDash([3, 3]);
					ctx.beginPath(); ctx.moveTo(hx, padT); ctx.lineTo(hx, padT + plotH); ctx.stroke();
					ctx.restore();
				}

				// the brush (drag to zoom), as in the timeline
				if (state.brushDrag) {
					ctx.strokeStyle = colIo;
					ctx.lineWidth = 1.5;
					ctx.strokeRect(state.brushDrag[0] * slotW + 0.5, padT, (state.brushDrag[1] - state.brushDrag[0] + 1) * slotW - 1, plotH);
				}
			});
		}

		function setBusyUI(isBusy) {
			if (state.busyTimer) {
				clearTimeout(state.busyTimer);
				state.busyTimer = null;
			}
			var busyEl = el('busy');
			var refIcon = el('refresh') ? el('refresh').querySelector('i') : null;
			var wbEl  = el('wbView');
			var matEl = el('matView');
			var tlEl  = el('tlCard');

			if (isBusy) {
				if (refIcon) refIcon.classList.add('fa-spin');
				state.busyTimer = setTimeout(function () {
					if (busyEl) busyEl.style.visibility = 'visible';
					if (state.data) {
						if (wbEl)  wbEl.classList.add('tsq-loading-dim');
						if (matEl) matEl.classList.add('tsq-loading-dim');
						if (tlEl)  tlEl.classList.add('tsq-loading-dim');
					}
				}, 25);
			} else {
				if (busyEl) busyEl.style.visibility = 'hidden';
				if (refIcon) refIcon.classList.remove('fa-spin');
				if (wbEl)  wbEl.classList.remove('tsq-loading-dim');
				if (matEl) matEl.classList.remove('tsq-loading-dim');
				if (tlEl)  tlEl.classList.remove('tsq-loading-dim');
			}
		}

		function prepareWindowQueryParams(qs) {
			var isColdAllProbe = false;
			var meta = activeMeta();
			if (state.periodKey === 'all' && !state.customStart) {
				if (meta && Array.isArray(meta.availableDays) && meta.availableDays.length > 0) {
					var knownB = computeAvailableBounds(meta);
					if (knownB.start) {
						state.customStart = knownB.start;
						state.customEnd   = knownB.end || 'now';
					}
				}
			}
			if (state.periodKey === 'all' && !state.customStart) {
				isColdAllProbe = true;
				qs.set('days',  'all');
				qs.set('hours', '1');
			} else if (state.customStart) {
				qs.set('startTime', state.customStart);
				qs.set('endTime',   state.customEnd || 'now');
			} else {
				qs.set('hours', String(state.hours || 4));
			}
			var windowKey = (qs.get('startTime') || '') + '|' + (qs.get('endTime') || '') + '|' + (qs.get('hours') || '') + '|' + (qs.get('days') || '');
			if (state.confirmLong === windowKey) qs.set('confirmLong', 'true');
			return { isColdAllProbe: isColdAllProbe, windowKey: windowKey };
		}

		function handleAllProbeOrConfirm(json, winInfo, retryFn) {
			if (json && !json.error && state.periodKey === 'all') {
				if (winInfo.isColdAllProbe && !json.allAvailableResolved) {
					var probeB = computeAvailableBounds(json);
					if (probeB.start) {
						state.customStart = probeB.start;
						state.customEnd   = probeB.end || 'now';
						state.allRefined  = !!(json.coverageStartTime && (!probeB.oldestDay || json.coverageStartTime.slice(0, 10) === probeB.oldestDay));
						state.confirmLong = state.customStart + '|' + state.customEnd + '||';
						if (el('resetZoom')) el('resetZoom').style.display = '';
						retryFn();
						return true;
					}
				} else if (!state.allRefined && json.coverageComplete === false && json.coverageStartTime && state.customStart) {
					if (parseTsLocalMs(json.coverageStartTime) > parseTsLocalMs(state.customStart) + 60000) {
						state.allRefined  = true;
						state.customStart = json.coverageStartTime;
						state.confirmLong = state.customStart + '|' + state.customEnd + '||';
						retryFn();
						return true;
					}
				}
			}
			// Over 7 days: read it only when the user says so (it can take a while on the collector)
			if (json && json.error === 'confirm-long') {
				if (window.confirm('The period is longer than 7 days.' + '\n' + 'Reading it can take a while on the collector.' + '\n\n' + 'Read it anyway?')) {
					state.confirmLong = winInfo.windowKey;
					retryFn();
					return true;
				}
			}
			return false;
		}

		/**
		 * A recording opened offline in the GUI and no period in the URL: show the recording's own days instead of
		 * "the last 4 hours from now" (at most its last 7 days: longer asks for a confirm). Once: the user's choices win after.
		 * Called after the first response and when /login-check lands ('dbx-local-mode' event): they come in any order.
		 */
		function applyOfflineSpan() {
			var d = state.data;
			if (!state.offlineSpanPending || !d || !(window.dbxLocalMode && window.dbxLocalMode.recordingMode === 'offline')) return false;
			state.offlineSpanPending = false;
			var avail = Array.isArray(d.availableDays) ? d.availableDays.filter(Boolean).slice().sort() : [];
			if (avail.length === 0) return false;
			var newest   = avail[avail.length - 1];
			var weekFrom = fmtLocalTs(new Date(parseTsLocalMs(newest + ' 00:00:00') - 6 * 86400000)).slice(0, 10);
			state.periodKey   = 'custom';
			state.customStart = (avail[0] < weekFrom ? weekFrom : avail[0]) + ' 00:00:00';
			state.customEnd   = newest + ' 23:59:59';
			if (el('resetZoom')) el('resetZoom').style.display = '';
			renderPeriodControls();
			fetchTopSql();
			return true;
		}

		function fetchTopSql() {
			if (!state.srv) {
				renderBody();
				return;
			}
			loadServerLoadGraphs();
			if (state.rankBy === 'chatty') {
				fetchChatty();
				return;
			}
			syncUrlIfPage();
			var mySeq = ++state.fetchSeq;
			state.loading         = true;
			state.error           = null;
			state.detailAttempted = {};
			Object.keys(state.detailCache).forEach(function (k) {
				if (state.detailCache[k] && state.detailCache[k].error) delete state.detailCache[k];
			});
			setBusyUI(true);
			renderProvenance();
			if (!state.data) {
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">Aggregating SQL statements across PCS recording(s)...</td></tr>';
			}

			var qs = new URLSearchParams();
			qs.set('srv',           state.srv);
			qs.set('action',        'topSql');
			qs.set('rankBy',        state.rankBy === 'gone' ? 'elapsed' : state.rankBy); // 'gone' is a list in the response
			qs.set('aggMode',       state.aggMode);
			if (state.compare !== 'none') {
				if (state.compare === 'custom') {
					if (state.cmpStart) {
						qs.set('compare',      'custom');
						qs.set('cmpStartTime', state.cmpStart);
					}
				} else {
					qs.set('compare', state.compare);
				}
			}
			qs.set('topN',          String(state.topN));
			qs.set('includeActive', String(state.filt.inflight !== 'hide')); // Filter -> Running now: Hide = not read
			qs.set('newRowsMode',   state.newRowsMode);
			qs.set('excludeOwnSql', String(state.excludeOwnSql));
			if (!state.groupVariants) qs.set('groupVariants', 'false');
			if (state.filt.users.length)  qs.set('users',        state.filt.users.join(','));
			if (state.filt.xusers.length) qs.set('excludeUsers', state.filt.xusers.join(','));
			if (activeConds(state.filt).length) qs.set('cond', activeConds(state.filt).map(condStr).join(','));
			if (state.filt.dbs.length)  qs.set('databases',        state.filt.dbs.join(','));
			if (state.filt.xdbs.length) qs.set('excludeDatabases', state.filt.xdbs.join(','));
			if (state.source && state.source !== 'auto') qs.set('source', state.source);
			var winInfo = prepareWindowQueryParams(qs);

			fetch('/api/cc/mgt/top-sql?' + qs.toString(), { credentials: 'same-origin' })
				.then(function (r) { return r.json(); })
				.then(function (json) {
					if (mySeq !== state.fetchSeq) return;
					if (handleAllProbeOrConfirm(json, winInfo, fetchTopSql)) return;
					// Another Top SQL request runs on the collector: try again a few times
					if (json && json.error === 'busy' && state.busyRetries < 5) {
						state.busyRetries++;
						setTimeout(function () { if (mySeq === state.fetchSeq) fetchTopSql(); }, 3000);
						return;
					}
					state.busyRetries = 0;
					state.loading = false;
					setBusyUI(false);
					if (json && json.error) {
						state.error = json.message || json.error;
						state.data  = null;
					} else {
						state.data = json;
						if (applyOfflineSpan()) return;
						// Not recorded for this DBMS (e.g. the remembered angle of another vendor): the Overview instead
						if (Array.isArray(json.supportedAngles) && state.rankBy !== 'share' && CMP_ANGLES.indexOf(state.rankBy) < 0 && json.supportedAngles.indexOf(state.rankBy) < 0) {
							state.rankBy = 'share';
							fetchTopSql();
							return;
						}
						populateDynamicDropdowns(json);
					}
					renderFilterUi();
					renderBody();
				})
				.catch(function (err) {
					if (mySeq !== state.fetchSeq) return;
					state.loading = false;
					setBusyUI(false);
					state.error   = 'Request failed: ' + err.message;
					renderBody();
				});
		}

		/** The Chatty / N+1 tab: action=chatty (CmChattyStatements, as the DSR's Chatty Statements section) */
		function fetchChatty() {
			syncUrlIfPage();
			var mySeq = ++state.fetchSeq;
			state.loading         = true;
			state.error           = null;
			state.detailAttempted = {};
			Object.keys(state.detailCache).forEach(function (k) {
				if (state.detailCache[k] && state.detailCache[k].error) delete state.detailCache[k];
			});
			setBusyUI(true);
			renderProvenance();
			if (!state.chatty) {
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">Reading chatty / N+1 statements across PCS recording(s)...</td></tr>';
			}

			var qs = new URLSearchParams();
			qs.set('srv',           state.srv);
			qs.set('action',        'chatty');
			qs.set('topN',          String(state.topN));
			qs.set('excludeOwnSql', String(state.excludeOwnSql));
			if (state.filt.users.length)  qs.set('users',        state.filt.users.join(','));
			if (state.filt.xusers.length) qs.set('excludeUsers', state.filt.xusers.join(','));
			if (state.filt.dbs.length)  qs.set('databases',        state.filt.dbs.join(','));
			if (state.filt.xdbs.length) qs.set('excludeDatabases', state.filt.xdbs.join(','));
			if (state.source && state.source !== 'auto') qs.set('source', state.source);
			var winInfo = prepareWindowQueryParams(qs);

			fetch('/api/cc/mgt/top-sql?' + qs.toString(), { credentials: 'same-origin' })
				.then(function (r) { return r.json(); })
				.then(function (json) {
					if (mySeq !== state.fetchSeq) return;
					if (handleAllProbeOrConfirm(json, winInfo, fetchChatty)) return;
					if (json && json.error === 'busy' && state.busyRetries < 5) {
						state.busyRetries++;
						setTimeout(function () { if (mySeq === state.fetchSeq) fetchChatty(); }, 3000);
						return;
					}
					state.busyRetries = 0;
					state.loading = false;
					setBusyUI(false);
					if (json && json.error) {
						state.chatty = null;
						state.error  = json.message || json.error;
					} else {
						state.chatty = json;
						populateDynamicDropdowns(json);
					}
					renderBody();
				})
				.catch(function (err) {
					if (mySeq !== state.fetchSeq) return;
					state.loading = false;
					setBusyUI(false);
					state.error = 'Request failed: ' + err.message;
					renderBody();
				});
		}

		/** graph.html for a period, padded 15 minutes on each side, the period itself marked (as the alarm links) */
		function graphsUrl(startTs, endTs) {
			var s0 = new Date(String(startTs).replace(' ', 'T'));
			var e0 = new Date(String(endTs).replace(' ', 'T'));
			if (isNaN(s0.getTime()) || isNaN(e0.getTime())) return '';
			var pad = 15 * 60 * 1000;
			var q = new URLSearchParams();
			q.set('subscribe',     'false');
			q.set('sessionName',   state.srv);
			q.set('startTime',     fmtLocalTs(new Date(s0.getTime() - pad)));
			q.set('endTime',       fmtLocalTs(new Date(e0.getTime() + pad)));
			q.set('markStartTime', fmtLocalTs(s0));
			q.set('markEndTime',   fmtLocalTs(e0));
			return '/graph.html?' + q.toString();
		}

		/** Is the Inspector's plan-change list open: as last toggled in this browser, else open for up to 3 changes */
		function planChangesOpen(count) {
			if (state.planChangesOpen === '1') return true;
			if (state.planChangesOpen === '0') return false;
			return count <= 3;
		}

		/** The worst plan change of a statement (the most extra time), null if none */
		function worstPlanChange(row) {
			var list = Array.isArray(row.planChanges) ? row.planChanges : [];
			var worst = null, worstScore = -Infinity;
			list.forEach(function (c) {
				var sc = (Number(c.avgAfterMs) - Number(c.avgBeforeMs)) * (Number(c.execsAfter) || 0);
				if (sc > worstScore) { worstScore = sc; worst = c; }
			});
			return worst ? { change: worst, score: worstScore } : null;
		}

		/** The table header labels (the Chatty and Gone tabs show other columns) */
		function setTableHeaders(labels) {
			var ths = el('tbody').parentNode.querySelectorAll('thead th');
			labels.forEach(function (l, i) { if (ths[i] && l !== null) ths[i].textContent = l; });
		}

		/** Size the standalone page table container to fit up to 25 rows without internal vertical scrolling */
		var MAX_VISIBLE_TABLE_ROWS = 25;
		function applyTableWrapMaxHeight(tbodyEl) {
			if (!tbodyEl) return;
			var table = tbodyEl.parentNode;
			var wrap  = table ? table.parentNode : null;
			if (!wrap || !wrap.classList || !wrap.classList.contains('tsq-table-wrap')) return;
			var trs = tbodyEl.querySelectorAll('tr[data-rk], tr[data-mkey]');
			if (trs.length <= MAX_VISIBLE_TABLE_ROWS) {
				wrap.style.maxHeight = 'none';
				return;
			}
			var tblTop = table.getBoundingClientRect().top;
			var rowBot = trs[MAX_VISIBLE_TABLE_ROWS - 1].getBoundingClientRect().bottom;
			var h = Math.ceil(rowBot - tblTop);
			if (h > 100) {
				var hScrollBar = (wrap.scrollWidth > wrap.clientWidth) ? Math.max(0, wrap.offsetHeight - wrap.clientHeight) : 0;
				wrap.style.maxHeight = (h + hScrollBar + 2) + 'px';
			} else {
				wrap.style.maxHeight = '';
			}
		}

		function populateDynamicDropdowns(data) {
			if (!data) return;
			// "Group literal variants": only SQL Server's Query Store has one row per text (query_id); the Plan Cache is grouped by query_hash anyway
			var grpWrap = el('grpVarWrap');
			if (grpWrap) grpWrap.style.display = (data.vendor === 'sqlserver' && data.selectedSource === 'querystore') ? '' : 'none';
			var srcs = Array.isArray(data.availableSources) ? data.availableSources : [];
			var srcWrap = el('srcWrap');
			var srcBtn  = el('srcBtn');
			var srcLbl  = el('srcBtnLbl');
			var srcMenu = el('srcMenu');
			closeSourceMenu();
			if (srcs.length > 1 && srcBtn && srcMenu) {
				var curId = data.selectedSource || srcs[0].id;
				var curVendor = data.vendor || '';
				var curObj = srcs.find(function (s) { return s.id === curId; }) || srcs[0];
				srcWrap.style.display = 'inline-flex';
				srcBtn.setAttribute('data-src-vendor', curVendor);
				srcBtn.setAttribute('data-src-id',     curObj.id);
				srcBtn.setAttribute('data-src-label',  curObj.label);
				if (srcLbl) srcLbl.textContent = curObj.label;

				srcMenu.innerHTML = srcs.map(function (s) {
					var isSel = (s.id === curObj.id);
					var meta = getSourceMeta(curVendor, s.id, s.label);
					return '<button type="button" class="tsq-src-item' + (isSel ? ' active' : '') + '"'
						+ ' role="option" aria-selected="' + (isSel ? 'true' : 'false') + '"'
						+ ' data-src-vendor="' + esc(curVendor) + '"'
						+ ' data-src-id="' + esc(s.id) + '"'
						+ ' data-src-label="' + esc(s.label) + '">'
						+   '<span class="tsq-src-item-main">'
						+     '<span class="tsq-src-item-chk">' + (isSel ? '<i class="fa fa-check"></i>' : '') + '</span>'
						+     '<span>' + esc(s.label) + '</span>'
						+   '</span>'
						+   (meta ? '<i class="fa fa-info-circle tsq-src-item-info" aria-hidden="true"></i>' : '')
						+ '</button>';
				}).join('');

				srcMenu.querySelectorAll('.tsq-src-item').forEach(function (item) {
					var onShow = function () {
						showSourceTip(item, item.getAttribute('data-src-vendor'), item.getAttribute('data-src-id'), item.getAttribute('data-src-label'), srcMenu);
					};
					item.addEventListener('mouseenter', onShow);
					item.addEventListener('focus', onShow);
					item.addEventListener('click', function (ev) {
						ev.stopPropagation();
						var chosen = item.getAttribute('data-src-id');
						closeSourceMenu();
						if (chosen && chosen !== curObj.id) {
							state.source      = chosen;
							state.selectedKey = null;
							state.userClearedSelection = false;
							fetchTopSql();
						}
					});
				});
			} else {
				srcWrap.style.display = 'none';
			}
		}

		function showSourceTip(anchorEl, vendorKey, srcId, srcLabel, alignBesideEl) {
			var tip = el('srcTip');
			if (!tip || !anchorEl) return;
			var meta = getSourceMeta(vendorKey, srcId, srcLabel);
			if (!meta) {
				tip.style.display = 'none';
				return;
			}
			placeTip(anchorEl, ''
				+ '<div class="tsq-src-tip-title">' + esc(meta.title) + '</div>'
				+ '<div class="tsq-src-tip-from"><strong>From:</strong> ' + esc(meta.from) + '</div>'
				+ '<div class="tsq-src-tip-desc">' + esc(meta.desc) + '</div>', alignBesideEl);
		}

		/** Show the (Source) tip with this HTML below the anchor (above when no room), or beside alignBesideEl */
		function placeTip(anchorEl, html, alignBesideEl) {
			var tip = el('srcTip');
			tip.innerHTML = html;
			tip.style.display = 'block';

			var pad = 8;
			var aRect = anchorEl.getBoundingClientRect();
			var tipW  = tip.offsetWidth  || 360;
			var tipH  = tip.offsetHeight || 110;
			var left, top;

			if (alignBesideEl) {
				var mRect = alignBesideEl.getBoundingClientRect();
				if (mRect.right + 8 + tipW + pad <= window.innerWidth) {
					left = mRect.right + 8;
					top  = aRect.top - 4;
				} else if (mRect.left - 8 - tipW >= pad) {
					left = mRect.left - 8 - tipW;
					top  = aRect.top - 4;
				} else {
					left = Math.max(pad, Math.min(mRect.left, window.innerWidth - tipW - pad));
					top  = mRect.bottom + 6;
				}
			} else {
				left = Math.max(pad, Math.min(aRect.left, window.innerWidth - tipW - pad));
				top  = aRect.bottom + 6;
				if (top + tipH + pad > window.innerHeight && aRect.top - tipH - 6 >= pad) {
					top = aRect.top - tipH - 6;
				}
			}
			top = Math.max(pad, Math.min(top, window.innerHeight - tipH - pad));
			tip.style.left = Math.round(left) + 'px';
			tip.style.top  = Math.round(top)  + 'px';
		}

		/** The Statement CPU button's tip: what the two dotted lines are, where the numbers come from, how to read them */
		function showStatementCpuTip(anchorEl) {
			var cores = serverLoadCores();
			var sel   = state.highlightSelected ? getSelectedRow() : null;
			placeTip(anchorEl, ''
				+ '<div class="tsq-src-tip-title">Statement CPU: the CPU time of the captured SQL</div>'
				+ '<div class="tsq-src-tip-from"><strong>From:</strong> the recorded statement statistics of the selected Source '
				+   '(the same numbers as the green CPU part of the SQL Activity Timeline bars), not the CPU counter of the DBMS engine</div>'
				+ '<div class="tsq-src-tip-desc">'
				+   '<b>Green dotted</b> = all captured SQL statements in each time bucket.<br>'
				+   '<b>Violet dotted</b> = the <b>selected</b> statement only (click a row in Top SQL Ranked by)'
				+     (sel ? '' : ' - no statement is selected now') + '.<br><br>'
				+   (cores
					? 'Drawn as <b>% of the host CPU capacity</b> (' + cores + (cores === 1 ? ' CPU' : ' CPUs') + (serverLoadCoresFrom() ? ', as the DBMS sees it: ' + esc(serverLoadCoresFrom()) : ', from Host Monitoring')
					+ '): CPU seconds / (bucket seconds * CPUs), on the same 0-100 % axis as the CPU chart. '
					: 'The CPU count of the host is not known, so the lines are a paler <b>relative shape, not %</b>: the busiest bucket is drawn at '
					+ '80 % of the chart height. Compare <i>when</i> they go up and down with the CPU line, not how high they are. ')
				+   '<br><br><b>How to use it</b><br>'
				+   '- Green close to the OS CPU: the CPU is spent on SQL. Tune the statements at the top of the list.<br>'
				+   '- A big gap between the OS CPU and green: something else uses the CPU (SQL still running or below the top-N cut-off, '
				+     'DBMS background work such as checkpoints or GC, the OS, other programs on the host).<br>'
				+   '- Violet following the OS CPU peaks: the selected statement causes them. Its share of the host is the violet value in the tooltip.<br><br>'
				+   '<i>Note:</i> a statement\'s CPU is counted when it finishes, so a long statement can show as a spike (even above the host CPU) in the bucket where it ended.'
				+ '</div>', null);
		}

		function hideSourceTip() {
			var tip = el('srcTip');
			if (tip) tip.style.display = 'none';
		}

		/** The Source in the list header: the Source dropdown's label (also with one source only), "Plan Cache (CmExecQueryStats_diff)" -> short "Plan Cache" */
		function listSourceLabel() {
			var d = activeMeta();
			if (!d) return '';
			var srcs = Array.isArray(d.availableSources) ? d.availableSources : [];
			var cur  = srcs.find(function (s) { return s.id === d.selectedSource; }) || srcs[0];
			return (cur && cur.label) || d.sourceTable || '';
		}

		/** Show (Workbench list) or hide (Chatty, Gone) "Source: <short name>" in the list header */
		function renderListSource(show) {
			var span = el('listSrc');
			if (!span) return;
			var full = show ? listSourceLabel() : '';
			if (!full) { span.style.display = 'none'; return; }
			var cut = full.indexOf(' (');
			span.innerHTML = 'Source: <b>' + esc(cut > 0 ? full.slice(0, cut) : full) + '</b> <i class="fa fa-info-circle" aria-hidden="true"></i>';
			span.style.display = '';
		}

		/** The list header's Source tip: the Source dropdown's tip + where the ranking metric is read from */
		function showListSourceTip(anchorEl) {
			var d = activeMeta();
			if (!d) return;
			var full = listSourceLabel();
			var meta = getSourceMeta(d.vendor, d.selectedSource, full);
			var cols = d.angleSources && d.angleSources[state.rankBy];
			placeTip(anchorEl, ''
				+ '<div class="tsq-src-tip-title">' + esc(full) + '</div>'
				+ (meta ? '<div class="tsq-src-tip-from"><strong>From:</strong> ' + esc(meta.from) + '</div>' : '')
				+ (cols ? '<div class="tsq-src-tip-metric"><strong>' + esc(getAngleLabel(state.rankBy)) + ':</strong> ' + esc(cols) + '</div>' : '')
				+ (meta ? '<div class="tsq-src-tip-desc">' + esc(meta.desc) + '</div>' : ''), null);
		}

		function isSourceMenuOpen() {
			var menu = el('srcMenu');
			return !!(menu && menu.style.display !== 'none');
		}

		function openSourceMenu() {
			var btn  = el('srcBtn');
			var menu = el('srcMenu');
			if (!btn || !menu) return;
			hideSourceTip();
			menu.style.display = 'block';
			btn.setAttribute('aria-expanded', 'true');

			var pad = 8;
			var bRect = btn.getBoundingClientRect();
			var mW = Math.max(bRect.width, menu.offsetWidth || 260);
			var mH = menu.offsetHeight || 80;
			menu.style.minWidth = Math.round(bRect.width) + 'px';
			var left = Math.max(pad, Math.min(bRect.left, window.innerWidth - mW - pad));
			var top  = bRect.bottom + 2;
			if (top + mH + pad > window.innerHeight && bRect.top - mH - 2 >= pad) {
				top = bRect.top - mH - 2;
			}
			menu.style.left = Math.round(left) + 'px';
			menu.style.top  = Math.round(top)  + 'px';
		}

		function closeSourceMenu() {
			var btn  = el('srcBtn');
			var menu = el('srcMenu');
			if (menu) menu.style.display = 'none';
			if (btn)  btn.setAttribute('aria-expanded', 'false');
			hideSourceTip();
		}

		/**
		 * The list's filter box: case-insensitive "contains"; 'a|b' = a OR b; '^a' = starts with a (SQL text: after leading
		 * blanks, comments and '('); a leading '!' = NOT the whole, e.g. '!^insert|^update|^delete'. null: no filter
		 */
		function parseSearch(text) {
			var s = String(text || '').trim().toLowerCase();
			var not = s.charAt(0) === '!';
			if (not) s = s.slice(1).trim();
			var terms = s.split('|').map(function (t) {
				t = t.trim();
				return (t.charAt(0) === '^') ? { start: true, t: t.slice(1).trim() } : { start: false, t: t };
			}).filter(function (x) { return x.t; });
			return terms.length ? { not: not, terms: terms } : null;
		}

		/** true: the row passes the parseSearch() filter; fields: its texts, exact: values that must match a term exactly (Query Store query_ids) */
		function searchHit(ps, fields, exact) {
			if (!ps) return true;
			var hit = ps.terms.some(function (x) {
				var inField = fields.some(function (f) {
					if (!f) return false;
					var v = String(f).toLowerCase();
					return x.start ? v.replace(/^(\s+|\/\*[\s\S]*?\*\/|--[^\n]*\n?|\()+/, '').indexOf(x.t) === 0 : v.indexOf(x.t) >= 0;
				});
				return inField || (!x.start && Array.isArray(exact) && exact.map(String).indexOf(x.t) >= 0);
			});
			return hit !== ps.not;
		}

		function getVisibleRows() {
			if (!state.data || !Array.isArray(state.data.statements)) return [];
			var ps = parseSearch(state.search);
			var f = state.filt, fObj = f.obj.trim().toLowerCase(), objUsed = state.data.objectFilterSupported !== false;
			var rows = state.data.statements.filter(function (r) {
				// the Filter popover's row filters (users and min executions are done by the collector)
				if (fObj && objUsed && ((String(r.objectName || '').toLowerCase().indexOf(fObj) >= 0) === f.objNot)) return false;
				if (f.only.indexOf('planchg')  >= 0 && !r.hasMultiplePlans) return false;
				if (f.only.indexOf('literal')  >= 0 && !r.literalSql)       return false;
				if (f.inflight === 'only' && !r.inFlight)                    return false;
				// a query_id of a query_hash group (literal SQL): exact
				return searchHit(ps, [r.statementId, r.dbname, r.objectName, r.schemaOrUser, r.sqlText], r.queryIds);
			});
			rows.sort(function (a, b) {
				var diff = rawSortMetric(b, state.rankBy, state.aggMode) - rawSortMetric(a, state.rankBy, state.aggMode);
				if (diff !== 0) return diff;
				return (Number(b.elapsedMs) || 0) - (Number(a.elapsedMs) || 0);
			});
			return rows;
		}

		function getAngleLabel(angleId) {
			var meta = activeMeta();
			var custom = meta && meta.angleLabels && meta.angleLabels[angleId];
			if (custom) return custom;
			var found = ANGLES.find(function (a) { return a.id === angleId; });
			return found ? found.label : angleId;
		}

		function getAngleTip(angleObj) {
			var base = angleObj.tip || '';
			var meta = activeMeta();
			var unitNote = meta && meta.unitNotes && meta.unitNotes[angleObj.id];
			var srcCols  = meta && meta.angleSources && meta.angleSources[angleObj.id];
			return base + (unitNote ? ' (Unit: ' + unitNote + ')' : '') + (srcCols ? '\n\nSource: ' + srcCols : '');
		}

		function renderProvenance() {
			var pEl = el('prov');
			if (state.error) {
				pEl.innerHTML = '<span style="color:var(--tsq-err-fg);"><i class="fa fa-exclamation-triangle"></i> ' + esc(state.error) + '</span>';
				return;
			}
			var d = activeMeta();
			if (!d) {
				pEl.innerHTML = '<span>Select a server to inspect Top SQL statements.</span>';
				return;
			}
			var days = Array.isArray(d.resolvedDays) ? d.resolvedDays : [];
			var daySummary = days.map(function (x) {
				return esc(x.dateKey) + (x.live ? '<span class="tsq-live-only"> (live)</span>' : '') + esc(' [' + fmtCount(x.rowsScanned || 0) + ' rows]');
			}).join(' + ');
			el('rangeBadge').textContent = (d.startTime || '') + ' -> ' + (d.endTime || '')
				+ (d.compare ? '  vs  ' + d.compare.startTime + ' -> ' + d.compare.endTime : '');
			if (el('tlGraphs')) el('tlGraphs').href = graphsUrl(d.startTime, d.endTime);

			var fullPageParams = new URLSearchParams();
			fullPageParams.set('srv', state.srv);
			appendWindowUrlParams(fullPageParams);
			fullPageParams.set('rankBy', state.rankBy);

			var provSrcLabel = d.sourceTable || '';
			if (Array.isArray(d.availableSources)) {
				var matchedSrc = d.availableSources.find(function (s) { return s.id === d.selectedSource; });
				if (matchedSrc && matchedSrc.label) provSrcLabel = matchedSrc.label;
			}
			var hasProvSrcMeta = !!getSourceMeta(d.vendor, d.selectedSource, provSrcLabel);

			pEl.innerHTML = ''
				+ '<div><span id="' + uid + '_provSrc"' + (hasProvSrcMeta ? ' class="tsq-src-prov"' : '') + '><strong>Source:</strong> <code class="tsq-mono">' + esc(d.sourceTable || '') + '</code></span>'
				+   (daySummary ? ' &middot; <strong title="Daily PCS recording files scanned and stitched across the time range">PCS DBs:</strong> <span class="tsq-mono">' + daySummary + '</span>' : '')
				+ '</div>'
				+ '<div><strong title="Total distinct SQL statements with activity in the window">Matched:</strong> ' + fmtCount(d.totalMatched || 0)
				+   (d.pageSizeBytes ? ' &middot; <span title="' + esc(d.pageSizeNote || '') + '"><strong>Page size:</strong> ' + esc(fmtBytes(d.pageSizeBytes)) + '</span>' : '')
				+   (d.inFlightMerged ? ' &middot; <span class="tsq-badge tsq-badge-err" title="Currently executing statements merged from CmActiveStatements">' + d.inFlightMerged + ' in-flight</span>' : '')
				+   (isPanel ? ' &middot; <a href="/top-sql.html?' + esc(fullPageParams.toString()) + '" target="_blank" style="color:var(--tsq-link);" title="Open this server and time range in the standalone Top SQL Explorer page">Open Full Page &#x2197;</a>' : '')
				+ '</div>';

			var provSrcEl = el('provSrc');
			if (provSrcEl && hasProvSrcMeta) {
				provSrcEl.addEventListener('mouseenter', function () {
					if (!isSourceMenuOpen()) showSourceTip(provSrcEl, d.vendor, d.selectedSource, provSrcLabel, null);
				});
				provSrcEl.addEventListener('mouseleave', function () {
					if (!isSourceMenuOpen()) hideSourceTip();
				});
			}
		}

		function renderBanners() {
			var bEl = el('banners');
			if (!bEl) return;
			var d = activeMeta();
			if (!d || state.error) {
				bEl.innerHTML = '';
				return;
			}
			var html = '';

			// 1. Recording period coverage warning / note + one-click "Load All Available" button
			if (d.coverageComplete === false && d.coverageNote) {
				var avail = Array.isArray(d.availableDays) ? d.availableDays : [];
				var latestDay = avail.length > 0 ? avail[0] : '';
				var bounds = computeAvailableBounds(d);
				var alreadyAtAllBounds = !d.noRecordingForRange
					&& bounds.start && d.startTime
					&& Math.abs(parseTsLocalMs(d.startTime) - parseTsLocalMs(bounds.start)) < 120000;

				var actionBtns = '';
				if (bounds.start && !alreadyAtAllBounds) {
					var spanDesc = bounds.dayCount > 0
						? (bounds.dayCount + (bounds.dayCount === 1 ? ' day: ' : ' days: ')
							+ (bounds.dayCount === 1 ? bounds.oldestDay : (bounds.oldestDay + ' -> ' + (bounds.hasLive ? 'now' : bounds.newestDay))))
						: (bounds.start.slice(0, 16) + ' -> ' + (bounds.end === 'now' ? 'now' : bounds.end.slice(0, 16)));
					actionBtns += '<button type="button" id="' + uid + '_loadAllAvail" class="tsq-btn tsq-btn-primary" style="height:24px;padding:1px 9px;white-space:nowrap;" '
						+ 'title="Set the time window to span all available PCS recording data (' + esc(bounds.start) + ' -> ' + esc(bounds.end) + ') so you do not have to calculate hours manually">'
						+ '<i class="fa fa-calendar-check-o"></i> Load All Available (' + esc(spanDesc) + ')'
						+ '</button>';
				}
				if (d.noRecordingForRange && latestDay && bounds.dayCount > 1) {
					actionBtns += '<button type="button" id="' + uid + '_jumpAvail" class="tsq-btn" style="height:24px;padding:1px 8px;white-space:nowrap;" '
						+ 'title="Switch Custom Range to only the latest available PCS recording date (' + esc(latestDay) + ')">'
						+ 'Latest Day (' + esc(latestDay) + ')'
						+ '</button>';
				}

				html += '<div class="tsq-banner tsq-banner-warn">'
					+ '<div><i class="fa fa-exclamation-circle"></i> <strong>Recording Coverage Note:</strong> ' + esc(d.coverageNote) + '</div>'
					+ (actionBtns ? '<div class="tsq-ctrl-group" style="flex-shrink:0;">' + actionBtns + '</div>' : '')
					+ '</div>';
			}

			// 2. SQL Server Query Store live extraction helper
			if (d.selectedSource === 'querystore' && (d.liveDayMissingQueryStore || d.qsSchemasFound === 0 || state.qsExtracting || state.qsExtractMsg)) {
				var qsMsg = state.qsExtracting
					? '<i class="fa fa-spinner fa-spin"></i> <strong>Extracting SQL Server Query Store into PCS...</strong> ' + esc(state.qsExtractMsg || 'This usually takes 30-120 seconds.')
					: (state.qsExtractMsg
						? esc(state.qsExtractMsg)
						: '<i class="fa fa-database"></i> <strong>Query Store Snapshot:</strong> '
						  + (d.qsSchemasFound === 0
							? 'No extracted Query Store schemas (<code>qs:&lt;db&gt;</code>) were found in PCS for this period (normally extracted automatically at midnight rollover).'
							: '<span class="tsq-live-only">Today\'s live PCS recording does not have a Query Store snapshot yet (showing historical rollover snapshot(s) only).</span>'
							  + '<span class="tsq-offline-only">This recording has no Query Store snapshot for its last day (it is copied in at the midnight rollover, or on request while the collector runs).</span>'));
				html += '<div class="tsq-banner tsq-banner-info">'
					+ '<div>' + qsMsg + '</div>'
					+ '<button type="button" id="' + uid + '_qsExtractBtn" class="tsq-btn tsq-btn-primary tsq-live-only" style="height:25px;padding:1px 9px;" '
					+   (state.qsExtracting ? 'disabled ' : '')
					+   'title="Trigger an on-demand Query Store extraction from the live SQL Server into today\'s PCS recording">'
					+   '<i class="fa fa-bolt"></i> ' + (state.qsExtracting ? 'Extracting...' : 'Extract Query Store Now')
					+ '</button>'
					+ '</div>';
			}

			bEl.innerHTML = html;

			var loadAllBtn = el('loadAllAvail');
			if (loadAllBtn) {
				loadAllBtn.addEventListener('click', function () {
					applyAllAvailableFromData(d);
				});
			}

			var jumpBtn = el('jumpAvail');
			if (jumpBtn && Array.isArray(d.availableDays) && d.availableDays.length > 0) {
				jumpBtn.addEventListener('click', function () {
					var day = d.availableDays[0];
					state.periodKey   = 'custom';
					state.customStart = day + ' 00:00:00';
					state.customEnd   = day + ' 23:59:59';
					el('resetZoom').style.display = '';
					renderPeriodControls();
					fetchTopSql();
				});
			}

			var qsBtn = el('qsExtractBtn');
			if (qsBtn) {
				qsBtn.addEventListener('click', function () {
					triggerQueryStoreExtract();
				});
			}
		}

		function triggerQueryStoreExtract() {
			if (!state.srv || state.qsExtracting) return;
			state.qsExtracting = true;
			state.qsExtractMsg = 'Starting background Query Store extraction on collector...';
			renderBanners();

			var url = '/api/cc/mgt/query-store?srv=' + encodeURIComponent(state.srv) + '&action=extract&type=QUERY_STORE';
			fetch(url, { method: 'POST', credentials: 'same-origin' })
				.then(function (r) { return r.json(); })
				.then(function (res) {
					if (res && res.error && res.error !== 'conflict') {
						state.qsExtracting = false;
						state.qsExtractMsg = 'Query Store extract failed: ' + (res.message || res.error);
						renderBanners();
						return;
					}
					pollQueryStoreExtractStatus();
				})
				.catch(function (err) {
					state.qsExtracting = false;
					state.qsExtractMsg = 'Query Store extract request failed: ' + err.message;
					renderBanners();
				});
		}

		function pollQueryStoreExtractStatus() {
			if (!state.qsExtracting) return;
			var statusUrl = '/api/cc/mgt/query-store?srv=' + encodeURIComponent(state.srv) + '&action=extractStatus&type=QUERY_STORE';
			fetch(statusUrl, { credentials: 'same-origin' })
				.then(function (r) { return r.json(); })
				.then(function (st) {
					if (st && st.running) {
						state.qsExtractMsg = st.lastStatus ? ('Status: ' + st.lastStatus) : 'Copying Query Store tables into PCS...';
						renderBanners();
						setTimeout(pollQueryStoreExtractStatus, 2000);
					} else {
						state.qsExtracting = false;
						state.qsExtractMsg = '';
						fetchTopSql();
					}
				})
				.catch(function () {
					state.qsExtracting = false;
					state.qsExtractMsg = '';
					fetchTopSql();
				});
		}

		/** The page size of the IO counters ({ bytes, angles, note }), null when they are not pages (MySQL rows, HANA) */
		function pageInfo() {
			var d = state.data || state.chatty;
			return (d && d.pageSizeBytes) ? { bytes: d.pageSizeBytes, angles: d.pageAngles || [], minAngles: d.pageAnglesMin || [], note: d.pageSizeNote || '' } : null;
		}

		/** "plans", or for ASE's statement cache "cached copies" (SSQLID is not a plan hash) */
		function planLabel() {
			var d = state.data || state.chatty;
			return (d && d.planLabel) || 'plans';
		}

		/**
		 * The text is an object's source (CREATE/ALTER PROCEDURE, FUNCTION, TRIGGER, VIEW, PACKAGE, ...), for example a SQL Server
		 * procedure from the DDL Storage: it has the author's own layout, so it is formatted by its own option (state.formatObjectSql)
		 */
		var OBJECT_SOURCE_RE = /^\s*(?:(?:--[^\n]*\n|\/\*[\s\S]*?\*\/)\s*)*(?:create|alter)\s+(?:or\s+(?:alter|replace)\s+)?(?:definer\s*=\s*\S+\s+)?(?:proc|procedure|function|trigger|view|package|type|event)\b/i;
		function isObjectSource(sql) {
			return !!sql && OBJECT_SOURCE_RE.test(sql.substring(0, 4000)); // the head is enough (leading comments + CREATE ...)
		}

		function formatSqlForDisplay(rawSql, vendor) {
			var sql = rawSql || '-- No SQL text recorded --';
			var warning = '';
			var isObject = isObjectSource(sql);
			var doFormat = isObject ? state.formatObjectSql : (state.formatSql && !sql.startsWith('--'));
			if (doFormat && (window.dbxSqlFormat || window.sqlFormatter)) {
				var lang = sqlDialectForVendor(vendor || 'sql');
				var opts = { paramTypes: { positional: true } };
				try {
					sql = window.dbxSqlFormat
						? window.dbxSqlFormat.format(sql, lang, opts)
						: window.sqlFormatter.format(sql, { language: lang, tabWidth: 4, keywordCase: 'upper', paramTypes: { positional: true } });
				} catch (err) {
					warning = 'SQL formatter skipped (captured SQL is truncated or contains vendor syntax); showing raw text.';
				}
			}
			return { text: sql, warning: warning, isObject: isObject };
		}

		/**
		 * The SQL preview of the statement tables (rows = what the table shows; tr data-rk or data-mkey = row.key):
		 * hover = the whole statement, formatted (Format SQL) and highlighted, in a tooltip;
		 * the open button = the SQL Text dialog (dbxSqlText.js: Format, Copy). A click on the row still selects it.
		 */
		var _sqlTip = null, _sqlTipTimer = null;
		var SQL_TIP_MAX_LINES = 60;
		function hideSqlTip() {
			clearTimeout(_sqlTipTimer);
			if (_sqlTip) _sqlTip.style.display = 'none';
		}
		function placeSqlTip(ev) {
			if (!_sqlTip || _sqlTip.style.display === 'none') return;
			var x = ev.clientX + 14, y = ev.clientY + 14;
			var w = _sqlTip.offsetWidth, h = _sqlTip.offsetHeight;
			if (x + w + 12 > window.innerWidth)  x = Math.max(12, ev.clientX - w - 14);
			if (y + h + 12 > window.innerHeight) y = Math.max(12, window.innerHeight - h - 12);
			_sqlTip.style.left = x + 'px';
			_sqlTip.style.top  = y + 'px';
		}
		function wireSqlPreviews(tbody, rows) {
			var vendorKey = (state.data && state.data.vendor) || (state.chatty && state.chatty.vendor) || '';
			var byKey = {};
			rows.forEach(function (r) { byKey[r.key] = r; });
			if (!_sqlTip) {
				_sqlTip = document.createElement('div');
				_sqlTip.className = 'tsq-tableinfo-tip tsq-sql-tip';
				document.body.appendChild(_sqlTip);
				document.addEventListener('scroll',    hideSqlTip, true);
				document.addEventListener('mousedown', hideSqlTip, true); // a click re-renders the table: no mouseleave
			}
			tbody.querySelectorAll('.tsq-sql-preview').forEach(function (div) {
				var tr  = div.closest('tr');
				var r   = tr && byKey[tr.getAttribute('data-rk') || tr.getAttribute('data-mkey')];
				var sql = r && (r.sqlText || r.sqlTextPreview);
				if (!sql) return;
				div.removeAttribute('title');

				if (window.dbxSqlText) {
					var btn = document.createElement('button');
					btn.type      = 'button';
					btn.className = 'tsq-sql-open';
					btn.title     = 'Open the SQL text in a dialog (Format, Copy)';
					btn.innerHTML = '<i class="fa fa-up-right-from-square"></i>';
					btn.addEventListener('click', function (ev) {
						ev.stopPropagation(); // not the row's select
						hideSqlTip();
						window.dbxSqlText.open({
							text:    sql,
							title:   'SQL Text - ' + r.statementId + (r.dbname ? ' (' + r.dbname + ')' : ''),
							dialect: sqlDialectForVendor(vendorKey),
							format:  isObjectSource(sql) ? state.formatObjectSql : state.formatSql,
							opener:  btn
						});
					});
					div.insertBefore(btn, div.firstChild);
				}

				var mx = 0, my = 0; // the mouse, where the delayed tooltip shows
				div.addEventListener('mouseenter', function (ev) {
					clearTimeout(_sqlTipTimer);
					mx = ev.clientX; my = ev.clientY;
					_sqlTipTimer = setTimeout(function () { // a short delay: no flicker when the mouse moves down the list
						var lines = (sql.length > 50000 ? sql : formatSqlForDisplay(sql, vendorKey).text).split('\n');
						var more  = lines.length - SQL_TIP_MAX_LINES;
						var text  = (more > 0 ? lines.slice(0, SQL_TIP_MAX_LINES) : lines).join('\n');
						var code  = (window.Prism && Prism.languages.sql) ? Prism.highlight(text, Prism.languages.sql, 'sql') : esc(text);
						_sqlTip.innerHTML = '<code class="language-sql">' + code + '</code>'
							+ '<div class="tsq-tip-src">' + (more > 0 ? '... ' + more + ' more lines. ' : '')
							+ (window.dbxSqlText ? 'The <i class="fa fa-up-right-from-square"></i> button opens it in a dialog (Format, Copy)' : '') + '</div>';
						_sqlTip.style.display = 'block';
						placeSqlTip({ clientX: mx, clientY: my });
					}, 300);
				});
				div.addEventListener('mousemove',  function (ev) { mx = ev.clientX; my = ev.clientY; placeSqlTip(ev); });
				div.addEventListener('mouseleave', hideSqlTip);
			});
		}

		function getActivePeriodSpanMs() {
			if (state.customStart) {
				var s = parseTsLocalMs(state.customStart);
				var e = parseTsLocalMs(state.customEnd || 'now');
				if (s > 0 && e > s) return Math.max(60000, e - s);
			}
			if (state.data && state.data.startTime && state.data.endTime && (state.periodKey === 'all' || state.customStart)) {
				var ds = parseTsLocalMs(state.data.startTime);
				var de = parseTsLocalMs(state.data.endTime);
				if (ds > 0 && de > ds) return Math.max(60000, de - ds);
			}
			return Math.max(60000, Math.round((Number(state.hours) || 4) * 3600000));
		}

		function fmtCompactSpan(ms) {
			var min = Math.max(1, Math.round(ms / 60000));
			if (min < 60) return min + 'm';
			if (min % 1440 === 0) return (min / 1440) + 'd';
			var hrs = Math.floor(min / 60);
			var rm  = min % 60;
			if (hrs >= 48 && rm === 0) return Math.round(hrs / 24) + 'd';
			return rm === 0 ? (hrs + 'h') : (hrs + 'h ' + rm + 'm');
		}

		function defaultCmpStartTs() {
			var spanMs = getActivePeriodSpanMs();
			var curStartMs = 0;
			if (state.customStart) curStartMs = parseTsLocalMs(state.customStart);
			else if (state.data && state.data.startTime) curStartMs = parseTsLocalMs(state.data.startTime);
			if (!curStartMs) curStartMs = Date.now() - spanMs;
			return fmtLocalTs(new Date(curStartMs - 86400000));
		}

		function fmtCmpSpanPreview(dtLocalVal) {
			var startStr = fromDatetimeLocalVal(dtLocalVal, false);
			var sMs = parseTsLocalMs(startStr);
			var spanMs = getActivePeriodSpanMs();
			if (!sMs) return '(' + fmtCompactSpan(spanMs) + ')';
			var eStr = fmtLocalTs(new Date(sMs + spanMs));
			var sameDay = eStr.slice(0, 10) === startStr.slice(0, 10);
			var endShort = sameDay ? eStr.slice(11, 16) : eStr.slice(5, 16);
			return '\u2192 ' + endShort + ' (' + fmtCompactSpan(spanMs) + ')';
		}

		function renderAngles() {
			var meta = activeMeta();
			var sup = (meta && Array.isArray(meta.supportedAngles))
				? meta.supportedAngles
				: ANGLES.map(function (a) { return a.id; });

			var notes = Object.assign({}, (meta && meta.angleNotes) || {});
			sup = sup.slice();
			if (sup.indexOf('chatty') < 0) sup.push('chatty');
			el('angles').innerHTML = ANGLES.filter(function (a) {
				if (CMP_ANGLES.indexOf(a.id) >= 0) return false; // in the "Compare to" group
				return sup.indexOf(a.id) >= 0 || notes[a.id];
			}).map(function (a) {
				var lbl = a.id === 'share' ? a.label : getAngleLabel(a.id);
				if (sup.indexOf(a.id) < 0) // not recorded for this DBMS: shown, with the reason
					return '<button type="button" aria-disabled="true" title="' + esc(notes[a.id]) + '" class="tsq-angle-pill tsq-angle-na">' + esc(lbl) + '</button>';
				return '<button type="button" data-angle="' + a.id + '" title="' + esc(getAngleTip(a)) + '" class="tsq-angle-pill' + (state.rankBy === a.id ? ' active' : '') + '">'
					+ esc(lbl) + '</button>';
			}).join('') + compareGroupHtml();

			el('angles').querySelectorAll('button[data-angle]').forEach(function (btn) {
				btn.addEventListener('click', function () {
					state.rankBy = btn.getAttribute('data-angle');
					if (CMP_ANGLES.indexOf(state.rankBy) < 0) savePref('tsq.rankBy', state.rankBy); // graph.html opens on it next time
					if ((state.rankBy === 'chatty' || state.rankBy === 'gone') && state.viewMode === 'matrix') {
						state.viewMode = 'workbench';
						if (el('vwWb'))  el('vwWb').classList.toggle('active', true);
						if (el('vwMat')) el('vwMat').classList.toggle('active', false);
					}
					// Regressed / New / Gone need a compare period: without one, compare with yesterday
					if (CMP_ANGLES.indexOf(state.rankBy) >= 0 && state.compare === 'none')
						state.compare = '1d';
					if (CMP_ANGLES.indexOf(state.rankBy) >= 0 && state.compare === 'custom' && !state.cmpStart) {
						state.cmpStart = defaultCmpStartTs();
					}
					fetchTopSql();
				});
			});

			el('cmp').addEventListener('change', function () {
				state.compare = el('cmp').value;
				if (state.compare === 'none' && CMP_ANGLES.indexOf(state.rankBy) >= 0)
					state.rankBy = 'share';
				if (state.compare === 'custom') {
					if (!state.cmpStart) state.cmpStart = defaultCmpStartTs();
					renderAngles();
					var inp = el('cmpFrom');
					if (inp) inp.focus();
					return;
				}
				fetchTopSql();
			});

			var cmpFrom = el('cmpFrom');
			var cmpSpan = el('cmpSpan');
			var cmpApply = el('cmpApply');
			if (cmpFrom) {
				var applyCustomCmp = function () {
					var val = fromDatetimeLocalVal(cmpFrom.value, false);
					if (!val) return;
					state.compare  = 'custom';
					state.cmpStart = val;
					fetchTopSql();
				};
				cmpFrom.addEventListener('input', function () {
					if (cmpSpan) cmpSpan.textContent = fmtCmpSpanPreview(cmpFrom.value);
				});
				cmpFrom.addEventListener('keydown', function (ev) {
					if (ev.key === 'Enter') {
						ev.preventDefault();
						applyCustomCmp();
					}
				});
				if (cmpApply) cmpApply.addEventListener('click', applyCustomCmp);
			}
		}

		/**
		 * "Compare to [none | yesterday | last week | Custom Date/Time...]: Regressed | New | Gone".
		 * The compare period applies to every tab ("then" under Avg / Exec, the dashed line on the timeline),
		 * while the three tabs list what changed. Custom Date/Time automatically uses the active Period's length.
		 */
		function compareGroupHtml() {
			var c = state.compare;
			var opt = function (v, l) { return '<option value="' + v + '"' + (c === v ? ' selected' : '') + '>' + l + '</option>'; };
			var tabs = CMP_ANGLES.map(function (id) {
				var a = ANGLES.find(function (x) { return x.id === id; });
				return '<button type="button" data-angle="' + id + '" title="' + esc(a.tip + (c === 'none' ? ' (Click: compares with the same time yesterday.)' : '')) + '"'
					+ ' class="tsq-angle-pill' + (state.rankBy === id ? ' active' : '') + '">' + esc(a.label) + '</button>';
			}).join('');
			var customHtml = '';
			if (c === 'custom') {
				var dtVal = toDatetimeLocalVal(state.cmpStart || defaultCmpStartTs());
				customHtml = '<span id="' + uid + '_cmpCustom" class="tsq-cmp-custom">'
					+ '<input type="datetime-local" id="' + uid + '_cmpFrom" class="tsq-input tsq-cmp-dt" step="60" value="' + esc(dtVal) + '" title="Start date/time of the Compare period (end time automatically matches the active Period duration)">'
					+ '<span id="' + uid + '_cmpSpan" class="tsq-cmp-span" title="Computed Compare end time using the same duration as the currently selected Period">' + esc(fmtCmpSpanPreview(dtVal)) + '</span>'
					+ '<button type="button" id="' + uid + '_cmpApply" class="tsq-btn tsq-btn-primary tsq-cmp-apply" title="Apply custom Compare start date/time">Apply</button>'
					+ '</span>';
			}
			return '<span class="tsq-cmp-group' + (c !== 'none' ? ' active' : '') + '" title="' + esc(CMP_TIP) + '">'
				+   '<span class="tsq-label">Compare to</span>'
				+   '<select id="' + uid + '_cmp" class="tsq-select tsq-cmp-select" title="' + esc(CMP_TIP) + '">'
				+     opt('none', 'none')
				+     opt('1d', 'same time yesterday')
				+     opt('7d', 'same time last week')
				+     opt('custom', 'Custom Date/Time...')
				+   '</select>'
				+   customHtml
				+   tabs
				+ '</span>';
		}

		function initJquerySparklines(rows) {
			if (!window.jQuery || !jQuery.fn || typeof jQuery.fn.sparkline !== 'function') return;
			var buckets = (state.data && Array.isArray(state.data.timeline)) ? state.data.timeline : [];
			var bucketSec = (state.data && state.data.bucketSec) ? state.data.bucketSec : 300;
			var cs = getComputedStyle(mountEl);
			var lineCol = cs.getPropertyValue('--tsq-io').trim() || '#0d6efd';

			var rowByKey = {};
			rows.forEach(function (r) { rowByKey[r.key] = r; });

			el('tbody').querySelectorAll('.tsq-jq-spark').forEach(function (node) {
				var rk = node.getAttribute('data-rk');
				var r  = rowByKey[rk];
				if (!r) return;
				var avgVals  = Array.isArray(r.sparkAvgMs)     ? r.sparkAvgMs     : [];
				var elapVals = Array.isArray(r.sparkElapsedMs) ? r.sparkElapsedMs : [];
				var execVals = Array.isArray(r.sparkExecs)     ? r.sparkExecs     : [];
				var vals = avgVals.length ? avgVals : elapVals;
				if (!vals.length) return;

				jQuery(node).empty().sparkline(vals, {
					type:          'line',
					width:         '88px',
					height:        '20px',
					lineColor:     lineCol,
					fillColor:     'rgba(56, 139, 253, 0.14)',
					lineWidth:     1.6,
					spotColor:     false,
					minSpotColor:  false,
					maxSpotColor:  '#d9534f',
					chartRangeMin: 0,
					nullValue:     0,
					tooltipFormatter: function (sp, options, fields) {
						var f = (fields && typeof fields === 'object' && !Array.isArray(fields)) ? fields : (fields && fields[0]);
						if (!f) return '';
						var idx = f.offset || 0;
						var b   = buckets[idx];
						var rangeStr = b
							? (b.ts.slice(0, 16) + ' -> ' + fmtEpochEnd(b.epochMs, bucketSec))
							: ('Bucket #' + (idx + 1));
						var avgV  = avgVals[idx]  || 0;
						var elapV = elapVals[idx] || 0;
						var execV = execVals[idx] || 0;
						return '<div style="padding:3px 5px;line-height:1.45;">'
							+ '<div style="color:#ffd700;font-weight:600;margin-bottom:3px;">' + esc(rangeStr) + '</div>'
							+ '<div>Avg / Exec: <b>' + esc(fmtDurationMs(avgV)) + '</b></div>'
							+ '<div>Total Time: <b>' + esc(fmtDurationMs(elapV)) + '</b></div>'
							+ '<div>Executions: <b>' + esc(fmtCount(execV)) + '</b></div>'
							+ '</div>';
					}
				});
			});
		}

		function getSelectedRow() {
			if (!state.data || !Array.isArray(state.data.statements) || !state.selectedKey) return null;
			return state.data.statements.find(function (r) { return r.key === state.selectedKey; }) || null;
		}

		function renderTimelineSelectionBadge() {
			var markEl = el('selMark');
			if (!markEl) return;
			var sel = getSelectedRow();
			var buckets = (state.data && Array.isArray(state.data.timeline)) ? state.data.timeline : [];
			if (!sel || !buckets.length) {
				markEl.style.display = 'none';
				markEl.innerHTML = '';
				return;
			}
			var exArr = Array.isArray(sel.sparkExecs)     ? sel.sparkExecs     : [];
			var elArr = Array.isArray(sel.sparkElapsedMs) ? sel.sparkElapsedMs : [];
			var activeBuckets = 0;
			for (var i = 0; i < buckets.length; i++) {
				if ((Number(exArr[i]) || 0) > 0 || (Number(elArr[i]) || 0) > 0) activeBuckets++;
			}
			markEl.style.display = 'inline-flex';
			var cls = 'tsq-sel-pill' + (state.highlightSelected ? '' : ' tsq-sel-pill-off');
			markEl.innerHTML = '<span class="' + cls + '" id="' + uid + '_selPillBtn" title="Click to toggle timeline execution markers for the selected SQL statement (' + esc(sel.statementId) + ')">'
				+ '<span class="tsq-legend-dot tsq-dot-sel"></span>'
				+ '<span class="tsq-mono">' + esc(shortObjName(sel.statementId)) + '</span>'
				+ '<span style="font-weight:400;">(' + fmtCount(sel.execs || 0) + ' execs in ' + activeBuckets + '/' + buckets.length + ' buckets'
				+ (state.highlightSelected ? '' : ' - markers off') + ')</span>'
				+ '</span>';
			var btn = el('selPillBtn');
			if (btn) {
				btn.addEventListener('click', function () {
					state.highlightSelected = !state.highlightSelected;
					renderTimelineSelectionBadge();
					drawTimeline();
				});
			}
		}

		function renderBody() {
			renderProvenance();
			renderBanners();
			renderAngles();

			// Disable New Rows _diff selector when Query Store interval tables are active
			var nrSel = el('newrows');
			if (nrSel) {
				var metaSrc = activeMeta();
				var isQs = !!(metaSrc && metaSrc.selectedSource === 'querystore');
				nrSel.disabled = isQs;
				nrSel.style.opacity = isQs ? '0.55' : '1';
			}

			if ((state.rankBy === 'chatty' || state.rankBy === 'gone') && state.viewMode === 'matrix') {
				state.viewMode = 'workbench';
				if (el('vwWb'))  el('vwWb').classList.toggle('active', true);
				if (el('vwMat')) el('vwMat').classList.toggle('active', false);
			}

			el('wbView').style.display  = state.viewMode === 'workbench' ? '' : 'none';
			el('matView').style.display = state.viewMode === 'matrix'    ? '' : 'none';

			var rows = getVisibleRows();
			if (rows.length > 0 && !state.userClearedSelection && !rows.some(function (r) { return r.key === state.selectedKey; })) {
				state.selectedKey = rows[0].key;
			} else if (rows.length === 0 && state.rankBy !== 'chatty' && state.rankBy !== 'gone') {
				state.selectedKey = null;
			}

			renderTimelineSelectionBadge();
			drawTimeline();
			renderServerLoad();

			if (state.rankBy === 'chatty' || state.rankBy === 'gone') {
				el('wbView').style.display  = '';
				el('matView').style.display = 'none';
				if (state.rankBy === 'chatty') renderChattyTable(); else renderGoneTable();
				return;
			}
			setTableHeaders(['#', 'Statement', null, 'Execs', 'Avg Elapsed', 'Trend (Avg Elap)']);

			if (state.viewMode === 'workbench') {
				renderWorkbenchTable(rows);
				renderInspector();
			} else {
				renderMatrix(rows);
			}
			fetchPlansForUnsampledSql(rows);
		}

		/**
		 * ASE: rows with "-- SQL text not sampled ...": load their plans in the background, one at a time,
		 * so applySqlTextFromPlan() (in fetchDetail) can show the SQL text from the plan without a click.
		 * The details are cached, so clicking such a row later needs no new request.
		 */
		function fetchPlansForUnsampledSql(rows) {
			if (state.unsampledFetchRunning) return;
			var srv = state.srv;
			var todo = rows.filter(function (r) {
				var k = srv + '|' + (r.dbname || '') + '|' + r.statementId;
				return String(r.sqlText || '').indexOf('-- SQL text not sampled') === 0
					&& !state.detailCache[k] && !state.detailPromises[k] && !state.detailAttempted[k];
			});
			if (!todo.length) return;
			state.unsampledFetchRunning = true;
			(function next() {
				var r = todo.shift();
				if (!r || state.srv !== srv) { state.unsampledFetchRunning = false; return; }
				var k = srv + '|' + (r.dbname || '') + '|' + r.statementId;
				if (state.detailCache[k] || state.detailPromises[k]) { next(); return; }
				state.detailAttempted[k] = true;
				fetchDetail(r, k, true).then(next, next);
			})();
		}

		/**
		 * One SQL text box of an inspector (Workbench, Chatty, Gone): title, optional "Param Values" toggle
		 * (when execution plan parameters exist), "Format SQL" (one setting for all boxes), Copy, and the SQL.
		 * fmt is formatSqlForDisplay()'s result. Wire it with wireSqlBox(key, ...) once the HTML is in the page.
		 */
		function sqlBoxHtml(key, title, fmt, withFormat, paramsInfo) {
			var paramChkHtml = '';
			if (paramsInfo && paramsInfo.count > 0) {
				var pTip = 'Annotate ? / @param / :bind placeholders inline with compile/runtime parameter values from the captured execution plan'
					+ (paramsInfo.modes ? ' (' + paramsInfo.modes + ')' : '');
				paramChkHtml = '<label style="cursor:pointer;font-size:11.5px;color:var(--tsq-muted);" title="' + esc(pTip) + '">'
					+ '<input type="checkbox" id="' + uid + '_' + key + 'Params" ' + (state.annotateParams ? 'checked' : '') + '> Param Values (' + paramsInfo.count + ')</label>';
			}
			return '<div style="margin-top:8px;">'
				+   '<div class="tsq-toolbar-row" style="margin-bottom:4px;">'
				+     '<strong style="color:var(--tsq-muted);">' + esc(title) + '</strong>'
				+     '<div class="tsq-ctrl-group">'
				+       paramChkHtml
				+       (withFormat && fmt.isObject
						? '<label style="cursor:pointer;font-size:11.5px;color:var(--tsq-muted);" title="Pretty-print the source of a procedure, function, trigger, view, ... with sql-formatter (off by default: the source keeps its own layout)"><input type="checkbox" id="' + uid + '_' + key + 'Fmt" ' + (state.formatObjectSql ? 'checked' : '') + '> Format Object Source</label>'
						: withFormat
						? '<label style="cursor:pointer;font-size:11.5px;color:var(--tsq-muted);" title="Pretty-print SQL text with sql-formatter"><input type="checkbox" id="' + uid + '_' + key + 'Fmt" ' + (state.formatSql ? 'checked' : '') + '> Format SQL</label>'
						: '')
				+       '<button type="button" id="' + uid + '_' + key + 'Copy" class="tsq-btn" style="height:23px;padding:1px 7px;" title="Copy SQL text to clipboard">Copy</button>'
				+     '</div>'
				+   '</div>'
				+   (fmt.warning ? '<div style="font-size:11px;color:var(--tsq-warn-fg);margin-bottom:4px;">' + esc(fmt.warning) + '</div>' : '')
				+   '<pre class="tsq-sql-box" id="' + uid + '_' + key + 'Box"><code id="' + uid + '_' + key + 'Code" class="language-sql">' + esc(fmt.text) + '</code></pre>'
				+   '<div class="tsq-size-bar"><button type="button" id="' + uid + '_' + key + 'Size" class="tsq-size-btn" style="display:none;"></button></div>'
				+ '</div>';
		}

		/** A sqlBoxHtml() box: Prism highlighting, Param Values + Format SQL checkboxes (call rerender) and Copy button */
		function wireSqlBox(key, fmt, rerender) {
			var code = el(key + 'Code');
			if (code && typeof Prism !== 'undefined') {
				try { Prism.highlightElement(code); } catch (ignored) {}
			}
			var pChk = el(key + 'Params');
			if (pChk) {
				pChk.addEventListener('change', function () {
					state.annotateParams = pChk.checked;
					savePref('tsq.annotateParams', String(state.annotateParams));
					rerender();
				});
			}
			var chk = el(key + 'Fmt');
			if (chk) {
				chk.addEventListener('change', function () {
					if (fmt.isObject) {
						state.formatObjectSql = chk.checked;
						savePref('tsq.formatObjectSql', String(state.formatObjectSql));
					} else {
						state.formatSql = chk.checked;
					}
					rerender();
				});
			}
			wireCopy(el(key + 'Copy'), fmt.text);

			// Expand: the whole SQL text instead of 260px with a scroll bar (one setting for all the SQL boxes, remembered)
			var box = el(key + 'Box'), sizeBtn = el(key + 'Size');
			if (box && sizeBtn) {
				var refreshSize = function () {
					box.style.maxHeight = state.sqlExpanded ? 'none' : '';
					sizeBtn.textContent = state.sqlExpanded ? 'Collapse' : 'Expand';
					sizeBtn.style.display = (state.sqlExpanded || box.scrollHeight > box.clientHeight + 2) ? '' : 'none';
				};
				sizeBtn.addEventListener('click', function () {
					state.sqlExpanded = !state.sqlExpanded;
					savePref('tsq.sqlExpanded', String(state.sqlExpanded));
					rerender();
				});
				refreshSize();
			}
		}

		/** A Copy button: copies the text to the clipboard and says "Copied!" for a moment */
		function wireCopy(btn, text) {
			if (!btn) return;
			var label = btn.textContent;
			btn.addEventListener('click', function (ev) {
				ev.preventDefault();
				ev.stopPropagation();
				if (!navigator.clipboard) return;
				navigator.clipboard.writeText(text);
				btn.textContent = 'Copied!';
				setTimeout(function () { btn.textContent = label; }, 1200);
			});
		}

		/** An inspector with buildTableInfoSectionHtml() in the page: the hover tips, Prism on the DDL, and Copy DDL */
		function wireTableInfo(detail) {
			ensureTableInfoHoverTip();
			var tiWrap = el('tiWrap');
			if (tiWrap && typeof Prism !== 'undefined' && typeof Prism.highlightAllUnder === 'function') {
				try { Prism.highlightAllUnder(tiWrap); } catch (ignored) {}
			}
			if (detail && detail.ddlContext)
				wireCopy(el('copyDdl'), detail.ddlContext);

			// Expand: the whole plain-text DDL instead of 220px with a scroll bar (remembered); checked again when the section is unfolded
			var ddlBox = el('ddlBox'), ddlSize = el('ddlSize'), ddlDetails = el('ddlDetails');
			if (ddlBox && ddlSize) {
				var refreshDdlSize = function () {
					ddlBox.style.maxHeight = state.ddlExpanded ? 'none' : '220px';
					ddlSize.textContent = state.ddlExpanded ? 'Collapse' : 'Expand';
					ddlSize.style.display = (state.ddlExpanded || ddlBox.scrollHeight > ddlBox.clientHeight + 2) ? '' : 'none';
				};
				ddlSize.addEventListener('click', function () {
					state.ddlExpanded = !state.ddlExpanded;
					savePref('tsq.ddlExpanded', String(state.ddlExpanded));
					refreshDdlSize();
				});
				if (ddlDetails) ddlDetails.addEventListener('toggle', refreshDdlSize);
				var tiOuter = ddlBox.closest('details.tsq-ti-details');
				if (tiOuter) tiOuter.addEventListener('toggle', refreshDdlSize);
				refreshDdlSize();
			}

			var ti = el('inspector').querySelector('details.tsq-ti-details');
			if (ti) {
				ti.addEventListener('toggle', function () {
					state.tableInfoOpen = ti.open;
					savePref('tsq.tableInfoOpen', String(ti.open));
				});
			}
		}

		/**
		 * LLM Advice / Prompt for a statement (Workbench and Chatty): waits for its detail (plans + table DDL), then opens dbxLlmAdvice.
		 * extra: { workloadData, workloadProfile, dbVendor, dbmsVersion, sampleTime, origin }
		 */
		function openLlmAdvice(sel, detailKey, detail, extra, isPreview) {
			if (typeof dbxLlmAdvice === 'undefined') return;
			var ready = (detail && !detail.error) ? Promise.resolve(detail) : (state.detailPromises[detailKey] || fetchDetail(sel, detailKey));
			ready.then(function (resolved) {
				var d       = resolved || {};
				var dPlans  = Array.isArray(d.plans)        ? d.plans        : [];
				var dParsed = Array.isArray(d.parsedTables) ? d.parsedTables : [];
				var ddlNote = '';
				if (!d.ddlContext) {
					ddlNote = dParsed.length === 0
						? 'No user tables were parsed from this SQL statement (system views and #temp tables are excluded from DDL Storage).'
						: ('Referenced table(s) [' + dParsed.join(', ') + '] were not found in MonDdlStorage for this recording.');
				}
				var sampTs = extra.sampleTime || '';
				var pIdx = (typeof extra.planIdx === 'number' && extra.planIdx >= 0 && extra.planIdx < dPlans.length) ? extra.planIdx : 0;
				dbxLlmAdvice.open({
					sql:             sel.sqlText || sel.sqlTextPreview || '',
					plan:            dPlans.length > 0 ? dPlans[pIdx].planText : '',
					ddlContext:      d.ddlContext ? d.ddlContext : undefined,
					_ddlContextNote: ddlNote,
					workloadData:    extra.workloadData || undefined,
					workloadProfile: extra.workloadProfile,
					dbVendor:        extra.dbVendor || '',
					dbmsVersion:     d.dbmsVersion || extra.dbmsVersion || undefined,
					srv:             state.srv,
					dbname:          sel.dbname || '',
					sampleTime:      sampTs || undefined,
					ts:              sampTs || undefined,
					origin:          extra.origin,
					preview:         !!isPreview
				});
			});
		}

		/** The Chatty / N+1 tab: ranked by executions, the N+1 parent in the Statement cell; the inspector shows both SQL texts + DDL + LLM Advice */
		function renderChattyTable() {
			var c = state.chatty;
			setTableHeaders(['#', 'Statement', 'Est. Round Trips', 'Execs', 'Avg / Exec', 'Rows / Exec']);
			el('tblTitle').textContent = 'Chatty Statements (' + (c && c.statements ? c.statements.length : 0) + ')'
				+ (c && c.nPlusOneCount ? ' \u00b7 ' + c.nPlusOneCount + ' N+1' : '');
			renderListSource(false);
			if (state.error || !c) {
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">' + esc(state.error || (state.loading ? 'Reading chatty statements...' : 'No data')) + '</td></tr>';
				applyTableWrapMaxHeight(el('tbody'));
				el('inspector').innerHTML = '';
				return;
			}
			if (!c.supported) {
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">' + esc(c.note || 'Not recorded for this DBMS') + '</td></tr>';
				applyTableWrapMaxHeight(el('tbody'));
				el('inspector').innerHTML = '';
				return;
			}
			var ps = parseSearch(state.search), q = !!ps;
			var rows = (c.statements || []).filter(function (r) {
				var np = r.nPlusOne || {};
				return searchHit(ps, [r.statementId, r.dbname, r.sqlText, np.parentStatementId, np.parentSqlText]);
			});
			if (!rows.length) {
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">' + esc(q ? 'No chatty statements matched the filter.' : 'No chatty statements in this period.') + '</td></tr>';
				applyTableWrapMaxHeight(el('tbody'));
				el('inspector').innerHTML = '';
				return;
			}
			if (!state.userClearedSelection && !rows.some(function (r) { return r.key === state.selectedKey; })) state.selectedKey = rows[0].key;
			var maxRt = 0.0001;
			rows.forEach(function (r) { maxRt = Math.max(maxRt, Number(r.estRoundTripMs) || 0); });
			el('tbody').innerHTML = rows.map(function (r, i) {
				var np = r.nPlusOne;
				var wPct = Math.max(3, Math.round((Number(r.estRoundTripMs) || 0) / maxRt * 100));
				return '<tr data-rk="' + esc(r.key) + '" class="' + (r.key === state.selectedKey ? 'tsq-row-selected' : '') + '" style="cursor:pointer;">'
					+ '<td class="tsq-mono" style="color:var(--tsq-muted);">' + (i + 1) + '</td>'
					+ '<td>'
					+   '<div style="display:flex;flex-wrap:wrap;align-items:center;gap:5px;margin-bottom:2px;">'
					+     '<span class="tsq-mono" style="font-weight:600;">' + esc(r.statementId) + '</span>'
					+     (r.dbname ? '<span class="tsq-badge">' + esc(r.dbname) + '</span>' : '')
					+     (np ? '<span class="tsq-badge tsq-badge-warn" title="Runs once per row the parent returns: ' + esc(np.execPerParentRow) + ' executions per parent row, ' + esc(np.execPerParentExec) + ' per parent execution (correlation ' + esc(np.correlation) + ')">N+1 of ' + esc(np.parentStatementId) + '</span>' : '')
					+   '</div>'
					+   '<div class="tsq-sql-preview" title="' + esc(r.sqlTextPreview) + '">' + esc(r.sqlTextPreview || '-- No SQL Text --') + '</div>'
					+ '</td>'
					+ '<td class="tsq-tabular"><div style="font-weight:600;" title="Executions * the round trip time of one call">' + fmtDurationMs(r.estRoundTripMs) + '</div>'
					+   '<div class="tsq-bar-track"><div class="tsq-bar-fill" style="width:' + wPct + '%;"></div></div></td>'
					+ '<td class="tsq-tabular tsq-mono" style="text-align:right;" title="Max ' + esc(r.execPerSecMax) + ' executions per second">' + fmtCount(r.execs) + '</td>'
					+ '<td class="tsq-tabular tsq-mono" style="text-align:right;">' + esc(Number(r.avgElapsedUs).toFixed(0)) + ' \u00b5s</td>'
					+ '<td class="tsq-tabular tsq-mono" style="text-align:right;">' + esc(r.rowsPerExec) + '</td>'
					+ '</tr>';
			}).join('');
			wireSqlPreviews(el('tbody'), rows);
			applyTableWrapMaxHeight(el('tbody'));
			el('tbody').querySelectorAll('tr[data-rk]').forEach(function (tr) {
				tr.addEventListener('click', function () {
					var clickedKey = tr.getAttribute('data-rk');
					if (state.selectedKey === clickedKey) {
						state.selectedKey = null;
						state.userClearedSelection = true;
					} else {
						state.selectedKey = clickedKey;
						state.userClearedSelection = false;
						var selRow = rows.find(function (r) { return r.key === state.selectedKey; });
						if (selRow) {
							var dk = state.srv + '|' + (selRow.dbname || '') + '|chatty:' + selRow.statementId;
							if (!state.detailCache[dk] || state.detailCache[dk].error) {
								delete state.detailCache[dk];
								delete state.detailAttempted[dk];
							}
						}
					}
					renderChattyTable();
				});
			});

			var sel = rows.find(function (r) { return r.key === state.selectedKey; });
			if (!sel) {
				el('inspector').innerHTML = '<div class="tsq-empty">Select a statement to inspect its SQL text, N+1 details, table DDL, and optimization advice.</div>';
				return;
			}
			var np = sel.nPlusOne;
			var vendorKey = (c && c.vendor) || (state.data && state.data.vendor) || '';
			var childFmt  = formatSqlForDisplay(sel.sqlText || sel.sqlTextPreview || '-- No SQL text recorded --', vendorKey);
			var parentFmt = np ? formatSqlForDisplay(np.parentSqlText || '-- No SQL text recorded --', vendorKey) : null;

			var detailKey = state.srv + '|' + (sel.dbname || '') + '|chatty:' + sel.statementId;
			var detail    = state.detailCache[detailKey];
			if (!detail && !state.detailLoading && !state.detailAttempted[detailKey]) {
				state.detailAttempted[detailKey] = true;
				fetchDetail(sel, detailKey);
			}

			var chattyParams = (detail && Array.isArray(detail.planParams)) ? detail.planParams : [];
			var chattyParamsInfo = summarizePlanParams(chattyParams);
			if (state.annotateParams && chattyParams.length > 0 && childFmt.text) {
				childFmt = { text: annotateSqlWithParams(childFmt.text, chattyParams), warning: childFmt.warning, isObject: childFmt.isObject };
			}

			var llmBtnsHtml = ''
				+ (state.llmEnabled
					? '<button type="button" id="' + uid + '_chattyLlmAdv" class="tsq-btn tsq-btn-primary" title="Ask an AI/LLM model to eliminate this chatty / N+1 query pattern using batching, JOIN, or IN (...) rewrite"><i class="fa fa-magic"></i> LLM Advice</button>'
					: '')
				+ (typeof dbxLlmAdvice !== 'undefined'
					? '<button type="button" id="' + uid + '_chattyLlmPrev" class="tsq-btn" title="Preview and copy the full N+1 / chatty SQL optimization prompt (Child SQL + Parent SQL + Table/Index DDL + Workload stats)"><i class="fa fa-file-text-o"></i> Prompt</button>'
					: '');

			el('inspector').innerHTML = ''
				+ '<div style="display:flex;flex-wrap:wrap;align-items:flex-start;justify-content:space-between;gap:8px;padding-bottom:8px;border-bottom:1px solid var(--tsq-border);">'
				+   '<div>'
				+     '<div class="tsq-mono" style="font-weight:700;font-size:13.5px;">' + esc(sel.statementId) + '</div>'
				+     '<div style="color:var(--tsq-muted);font-size:11.5px;">'
				+       (sel.dbname ? 'DB: <strong>' + esc(sel.dbname) + '</strong> &middot; ' : '')
				+       fmtCount(sel.execs) + ' executions (max ' + esc(sel.execPerSecMax) + ' / sec) &middot; '
				+       esc(sel.rowsPerExec) + ' rows / exec &middot; seen ' + esc((sel.firstSeen || '').slice(5, 16)) + ' - ' + esc((sel.lastSeen || '').slice(5, 16))
				+     '</div>'
				+   '</div>'
				+   '<div class="tsq-ctrl-group">' + llmBtnsHtml
				+     (sel.firstSeen && sel.lastSeen ? '<a class="tsq-btn" target="_blank" rel="noopener" href="' + esc(graphsUrl(sel.firstSeen, sel.lastSeen)) + '" title="Open the graphs (graph.html) for when this statement ran (+/- 15 minutes, the period marked)"><i class="fa fa-line-chart"></i> Graphs</a>' : '')
				+   '</div>'
				+ '</div>'
				+ (np
					? '<div class="tsq-banner tsq-banner-warn" style="margin-top:8px;margin-bottom:8px;"><div><strong>N+1:</strong> runs once per row that <code>' + esc(np.parentStatementId) + '</code> returns ('
						+ esc(np.execPerParentRow) + ' executions per parent row, ' + esc(np.execPerParentExec) + ' per parent execution, correlation ' + esc(np.correlation) + ').'
						+ ' Fetch the rows in one statement instead: a JOIN with the parent, a <code>WHERE key IN (...)</code> list, or the ORM\'s eager / batch fetching.</div></div>'
					: '')
				+ sqlBoxHtml('chattySql', 'SQL Text', childFmt, true, chattyParamsInfo)
				+ (np ? sqlBoxHtml('chattyParent', 'Parent SQL Text (' + np.parentStatementId + ')', parentFmt, false) : '')
				+ buildTableInfoSectionHtml(uid, detail, state.detailLoading && !detail);

			wireSqlBox('chattySql', childFmt, renderChattyTable);
			if (np) wireSqlBox('chattyParent', parentFmt, renderChattyTable);
			wireTableInfo(detail);

			/** The workload profile of a chatty statement (and its N+1 parent) for the LLM */
			function chattyProfile() {
				var lines   = [];
				lines.push('### Chatty / N+1 Statement Profile (Top SQL Explorer)');
				lines.push('- Time Window: `' + (c.startTime || '') + '` -> `' + (c.endTime || '') + '`');
				lines.push('- Child Statement ID: `' + (sel.statementId || '') + '`' + (sel.dbname ? (' (Database: `' + sel.dbname + '`)') : ''));
				lines.push('- Executions: **' + fmtCount(sel.execs) + '** (Peak rate: **' + (sel.execPerSecMax || 0) + ' execs/sec**)');
				lines.push('- Avg Latency / Call: **' + Number(sel.avgElapsedUs || 0).toFixed(0) + ' us** | Rows / Exec: **' + (sel.rowsPerExec || 0) + '**');
				lines.push('- Estimated Client Round-Trip Overhead: **' + fmtDurationMs(sel.estRoundTripMs) + '**');
				if (np) {
					lines.push('');
					lines.push('### Detected N+1 Parent Correlation');
					lines.push('- Parent Statement ID: `' + (np.parentStatementId || '') + '`');
					lines.push('- Correlation: `' + (np.correlation || '') + '` (**' + (np.execPerParentRow || '') + ' child execs per parent row**, **' + (np.execPerParentExec || '') + ' per parent execution**)');
					if (np.parentSqlText) {
						lines.push('- Parent SQL Text:');
						lines.push('```sql');
						lines.push(np.parentSqlText);
						lines.push('```');
					}
					lines.push('- Optimization Goal: Eliminate the N+1 round-trip loop (e.g. rewrite into a single `JOIN`, `WHERE key IN (...)` batch, TVP/array parameter, or ORM eager/batch fetch) and verify supporting indexes.');
				}
				return lines.join('\n');
			}

			function launchChattyLlm(isPreview) {
				openLlmAdvice(sel, detailKey, detail, {
					workloadProfile: chattyProfile(),
					dbVendor:        (c && c.dbVendor) || (state.data && state.data.dbVendor) || '',
					dbmsVersion:     (c && c.dbmsVersion) || (state.data && state.data.dbmsVersion) || '',
					sampleTime:      (c && c.endTime) || (state.data && (state.data.coverageEndTime || state.data.endTime)) || '',
					origin:          'Top SQL Explorer (Chatty / N+1)'
				}, isPreview);
			}

			if (el('chattyLlmAdv'))  el('chattyLlmAdv').addEventListener('click',  function () { launchChattyLlm(false); });
			if (el('chattyLlmPrev')) el('chattyLlmPrev').addEventListener('click', function () { launchChattyLlm(true);  });
		}

		/** The Gone tab: the compare period's top statements that did not run in this period */
		function renderGoneTable() {
			var d = state.data;
			var ps = parseSearch(state.search), q = !!ps;
			var rows = ((d && Array.isArray(d.gone)) ? d.gone : []).filter(function (r) {
				return searchHit(ps, [r.statementId, r.dbname, r.sqlText || r.sqlTextPreview]);
			});
			setTableHeaders(['#', 'Statement', 'Elapsed (then)', 'Execs (then)', 'Avg / Exec', 'Last Seen']);
			el('tblTitle').textContent = 'Gone: in the Compare period, not now (' + rows.length + ')';
			renderListSource(false);
			if (!rows.length) {
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">' + esc(state.error || (q ? 'No gone statements matched the filter.' : 'No statement of the Compare period is missing now.')) + '</td></tr>';
				applyTableWrapMaxHeight(el('tbody'));
				el('inspector').innerHTML = '';
				return;
			}
			if (!state.userClearedSelection && !rows.some(function (r) { return r.key === state.selectedKey; })) state.selectedKey = rows[0].key;
			el('tbody').innerHTML = rows.map(function (r, i) {
				return '<tr data-rk="' + esc(r.key) + '" class="' + (r.key === state.selectedKey ? 'tsq-row-selected' : '') + '" style="cursor:pointer;">'
					+ '<td class="tsq-mono" style="color:var(--tsq-muted);">' + (i + 1) + '</td>'
					+ '<td><div class="tsq-mono" style="font-weight:600;">' + esc(r.statementId) + (r.dbname ? ' <span class="tsq-badge">' + esc(r.dbname) + '</span>' : '') + '</div>'
					+   '<div class="tsq-sql-preview" title="' + esc(r.sqlTextPreview) + '">' + esc(r.sqlTextPreview || '-- No SQL Text --') + '</div></td>'
					+ '<td class="tsq-tabular" style="font-weight:600;">' + fmtDurationMs(r.elapsedMs) + '</td>'
					+ '<td class="tsq-tabular tsq-mono" style="text-align:right;">' + fmtCount(r.execs) + '</td>'
					+ '<td class="tsq-tabular tsq-mono" style="text-align:right;">' + fmtDurationMs(r.avgElapsedMs) + '</td>'
					+ '<td class="tsq-mono">' + esc(r.lastSeen || '') + '</td>'
					+ '</tr>';
			}).join('');
			wireSqlPreviews(el('tbody'), rows);
			applyTableWrapMaxHeight(el('tbody'));
			el('tbody').querySelectorAll('tr[data-rk]').forEach(function (tr) {
				tr.addEventListener('click', function () {
					var clickedKey = tr.getAttribute('data-rk');
					if (state.selectedKey === clickedKey) {
						state.selectedKey = null;
						state.userClearedSelection = true;
					} else {
						state.selectedKey = clickedKey;
						state.userClearedSelection = false;
					}
					renderGoneTable();
				});
			});
			var sel = rows.find(function (r) { return r.key === state.selectedKey; });
			if (!sel) {
				el('inspector').innerHTML = '<div class="tsq-empty">Select a statement to inspect its SQL text and Compare period details.</div>';
				return;
			}
			var goneFmt = formatSqlForDisplay(sel.sqlText || sel.sqlTextPreview || '-- No SQL text recorded --', d ? d.vendor : '');
			var cmpGraphsHref = (d && d.compare) ? graphsUrl(d.compare.startTime, d.compare.endTime) : '';
			el('inspector').innerHTML = ''
				+ '<div style="display:flex;flex-wrap:wrap;align-items:flex-start;justify-content:space-between;gap:8px;padding-bottom:8px;border-bottom:1px solid var(--tsq-border);">'
				+   '<div>'
				+     '<div class="tsq-mono" style="font-weight:700;font-size:13.5px;">' + esc(sel.statementId) + '</div>'
				+     '<div style="color:var(--tsq-muted);font-size:11.5px;">'
				+       (sel.dbname ? 'DB: <strong>' + esc(sel.dbname) + '</strong> &middot; ' : '')
				+       'Ran ' + fmtCount(sel.execs) + ' times for ' + fmtDurationMs(sel.elapsedMs)
				+       ' in the Compare period (' + esc(d.compare.startTime) + ' - ' + esc(d.compare.endTime) + '), last seen ' + esc(sel.lastSeen) + ', not at all now.'
				+     '</div>'
				+   '</div>'
				+   (cmpGraphsHref ? '<a class="tsq-btn" target="_blank" rel="noopener" href="' + esc(cmpGraphsHref) + '" title="Open the graphs (graph.html) for the Compare period"><i class="fa fa-line-chart"></i> Graphs (then)</a>' : '')
				+ '</div>'
				+ sqlBoxHtml('goneSql', 'SQL Text', goneFmt, true);

			wireSqlBox('goneSql', goneFmt, renderGoneTable);
		}

		function renderWorkbenchTable(rows) {
			var angleLbl = getAngleLabel(state.rankBy);
			el('colMetric').textContent = angleLbl + (state.aggMode === 'avg' && state.rankBy !== 'share' ? ' / Exec' : '');
			var angleObj = ANGLES.find(function (a) { return a.id === state.rankBy; });
			el('colMetric').title = angleObj ? getAngleTip(angleObj) : '';
			el('tblTitle').textContent  = 'Top SQL Ranked by ' + angleLbl + ' (' + rows.length + ')';
			renderListSource(true);

			if (state.error) {
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">' + esc(state.error) + '</td></tr>';
				applyTableWrapMaxHeight(el('tbody'));
				return;
			}
			if (!rows.length) {
				var emptyMsg = {
					regressed:  'Nothing is 1.2x or more slower per execution than in the compare period (statements with at least 10 executions in both periods).',
					'new':      'Every statement that ran now also ran in the compare period.',
					planchange: 'No statement got a new execution plan in this period.'
				}[state.rankBy] || 'No SQL statements matched this time window and filter.';
				el('tbody').innerHTML = '<tr><td colspan="6" class="tsq-empty">' + esc(emptyMsg) + '</td></tr>';
				applyTableWrapMaxHeight(el('tbody'));
				return;
			}

			var maxVal = 0.0001;
			rows.forEach(function (r) {
				var v = rawSortMetric(r, state.rankBy, state.aggMode);
				if (v > maxVal) maxVal = v;
			});

			var hasJqSpark = !!(window.jQuery && jQuery.fn && typeof jQuery.fn.sparkline === 'function');

			el('tbody').innerHTML = rows.map(function (r, i) {
				var v    = rawSortMetric(r, state.rankBy, state.aggMode);
				var wPct = Math.max(3, Math.min(100, Math.round((v / maxVal) * 100)));
				var isSel = r.key === state.selectedKey;
				var sparkVals = r.sparkAvgMs || r.sparkElapsedMs || [];

				// Small note right in the metric cell: the per-exec value in Total mode, the total in Avg / Exec mode
				// The size in MB only in its tooltip, the cell is narrow.
				var note = '', noteTip = '';
				var isAvg = state.aggMode === 'avg';
				if (['elapsed', 'cpu', 'wait', 'lio', 'pio', 'write', 'sort'].indexOf(state.rankBy) >= 0 && Number(r.execs) > 0
					&& (isAvg || state.aggMode === 'total')) {
					var other = fmtAngleCell(r, state.rankBy, isAvg ? 'total' : 'avg', pageInfo()); // e.g. "1,253 (9.8 MB)"
					noteTip = (isAvg ? 'Total: ' : 'Per execution: ') + other;
					note    = isAvg ? 'total ' + other.replace(/ \(.*\)$/, '') : other.replace(/ \(.*\)$/, '') + ' / exec';
				}

				// Elapsed / CPU: tooltip on the value with how much of the window (and of the host's CPUs) the totals used
				var valTip = '';
				var u = (state.rankBy === 'elapsed' || state.rankBy === 'cpu') ? rowWindowUsage(r) : null;
				if (u) {
					var isEl  = state.rankBy === 'elapsed';
					var nEx   = Number(r.execs) || 0;
					valTip = getAngleLabel(state.rankBy) + ': ' + fmtDurationMs(isEl ? r.elapsedMs : r.cpuMs)
						+ (nEx > 0 ? ' (' + fmtDurationMs(isEl ? r.avgElapsedMs : r.avgCpuMs) + ' / exec, ' + fmtCount(nEx) + (nEx === 1 ? ' execution)' : ' executions)') : '')
						+ (isEl
							? '\n' + u.elapsedText
								+ '\n' + Number(r.pctElapsed || 0).toFixed(1) + '% of all SQL elapsed time in the window'
								+ '\n\nAverage active sessions: on average, this many sessions were running this statement.'
								+ '\n1.0 = one session ran it all the time (can be more than 1 when sessions run it at the same time).'
							: (u.cpuCapText ? '\n' + u.cpuCapText + '\n= ' : '\n') + u.cpuBusyText
								+ '\n' + Number(r.pctCpu || 0).toFixed(1) + '% of all SQL CPU time in the window'
								+ '\n\n' + u.cpuCountNote);
				}

				return '<tr data-rk="' + esc(r.key) + '" class="' + (isSel ? 'tsq-row-selected' : '') + '" style="cursor:pointer;">'
					+ '<td class="tsq-mono" style="color:var(--tsq-muted);">' + (i + 1) + '</td>'
					+ '<td>'
					+   '<div style="display:flex;flex-wrap:wrap;align-items:center;gap:5px;margin-bottom:2px;">'
					+     '<span class="tsq-mono tsq-name-wrap" style="font-weight:600;" title="Statement ID / Hash: ' + esc(r.statementId) + '">' + esc(shortObjName(r.statementId)) + '</span>'
					+     (r.dbname ? '<span class="tsq-badge" title="Database / Container / Schema">' + esc(r.dbname) + '</span>' : '')
					+     (r.objectName ? '<span class="tsq-badge tsq-mono tsq-name-wrap tsq-obj-src" data-rk="' + esc(r.key) + '" style="cursor:pointer;" title="' + (r.extras && r.extras.objtype ? esc(r.extras.objtype) + ' (plan cache type)' : 'Procedure / Package / Cached Object Name') + ': ' + esc(r.objectName) + '\n(click: show its source)">' + esc(shortObjName(r.objectName)) + '</span>' : '')
					+     (r.hasMultiplePlans ? '<span class="tsq-badge tsq-badge-warn" title="' + r.planCount + ' distinct ' + esc(planLabel()) + ' seen in this window' + (r.planRegressed ? ' (2x+ latency regression detected between plans!)' : '') + (Number(r.storedPlanCount) > 1 ? ' (' + r.storedPlanCount + ' cached plans stored in MonDdlStorage)' : '') + '">' + r.planCount + ' ' + esc(planLabel()) + (r.planRegressed ? '!' : '') + '</span>' : '')
					+     (!r.hasMultiplePlans && Number(r.storedPlanCount) > 1 ? '<span class="tsq-badge tsq-badge-warn" title="' + r.storedPlanCount + ' cached execution plans stored in MonDdlStorage for this statement (click row to pick a plan)">' + r.storedPlanCount + ' cached plans</span>' : '')
					+     (Number(r.variantCount) > 1
							? '<span class="tsq-badge' + (r.literalSql ? ' tsq-badge-warn' : '') + '" title="' + esc(literalSqlTip(r, state.data && state.data.literalSqlMin)) + '">'
								+ (r.literalSql ? 'Literal SQL: ' : '') + fmtCount(r.variantCount) + ' variants</span>'
							: '')
					+     (r.inFlight ? '<span class="tsq-badge tsq-badge-err" title="Statement is actively executing right now (captured from CmActiveStatements)">IN-FLIGHT</span>' : '')
					+     (r.newlyCompiled && !r.inFlight ? '<span class="tsq-badge" title="First-seen statement compiled inside this time window">new</span>' : '')
					+     (Array.isArray(r.planChanges) && r.planChanges.length ? (function () {
							var w = worstPlanChange(r).change;
							return '<span class="tsq-badge ' + (w.slower ? 'tsq-badge-err' : 'tsq-badge-warn') + '" title="New plan ' + esc(w.toPlan) + ' at ' + esc(fmtLocalTs(new Date(w.epochMs)).slice(11, 16)) + ': avg ' + esc(fmtDurationMs(w.avgBeforeMs)) + ' \u2192 ' + esc(fmtDurationMs(w.avgAfterMs)) + ' per execution">plan changed' + (w.slower ? ' \u2191' : '') + '</span>';
						})() : '')
					+     (state.data && state.data.compare && r.cmpFound === false && !r.inFlight ? '<span class="tsq-badge" title="Did not run in the Compare period">not then</span>' : '')
					+   '</div>'
					+   '<div class="tsq-sql-preview" title="' + esc(r.sqlTextPreview) + '">' + esc(r.sqlTextPreview || '-- No SQL Text --') + '</div>'
					+ '</td>'
					+ '<td class="tsq-tabular">'
					+   '<div style="font-weight:600;"' + (valTip ? ' title="' + esc(valTip) + '"' : '') + '>' + (note ? '<span class="tsq-cell-note" title="' + esc(noteTip) + '">' + esc(note) + '</span>' : '') + esc(fmtAngleCell(r, state.rankBy, state.aggMode, pageInfo())) + '</div>'
					+   '<div class="tsq-bar-track"><div class="tsq-bar-fill" style="width:' + wPct + '%;"></div></div>'
					+ '</td>'
					+ '<td class="tsq-tabular tsq-mono" style="text-align:right;">' + fmtCount(r.execs) + '</td>'
					+ '<td class="tsq-tabular tsq-mono" style="text-align:right;">' + fmtDurationMs(r.avgElapsedMs)
					+   (r.cmp ? '<div class="tsq-then' + (Number(r.deltaAvgX) >= 2 ? ' tsq-then-worse' : '') + '" title="Avg per execution in the Compare period, and now vs then">then ' + fmtDurationMs(r.cmp.avgElapsedMs) + (r.deltaAvgX ? ' \u00b7 ' + Number(r.deltaAvgX).toFixed(1) + 'x' : '') + '</div>' : '')
					+ '</td>'
					+ '<td><span class="tsq-jq-spark" data-rk="' + esc(r.key) + '">' + (hasJqSpark ? '' : sparkFallbackSvg(sparkVals)) + '</span></td>'
					+ '</tr>';
			}).join('');
			wireSqlPreviews(el('tbody'), rows);

			initJquerySparklines(rows);
			applyTableWrapMaxHeight(el('tbody'));

			// The object badge (procedure, function, ...): its source from the DDL Storage, or why there is none
			el('tbody').querySelectorAll('.tsq-obj-src').forEach(function (badge) {
				badge.addEventListener('click', function (ev) {
					ev.stopPropagation(); // not the row's select
					var r = rows.find(function (x) { return x.key === badge.getAttribute('data-rk'); });
					if (!r || !window.dbxSqlText) return;
					var qs = new URLSearchParams();
					qs.set('srv', state.srv || '');
					qs.set('action', 'objectSource');
					qs.set('objectName', r.objectName);
					if (r.dbname)       qs.set('dbname', r.dbname);
					if (r.schemaOrUser) qs.set('owner',  r.schemaOrUser);
					if (state.customStart) { qs.set('startTime', state.customStart); qs.set('endTime', state.customEnd || 'now'); }
					else                   { qs.set('hours', String(state.hours || 4)); }
					var vendorKey = (state.data && state.data.vendor) || '';
					badge.style.opacity = '0.5';
					fetch('/api/cc/mgt/top-sql?' + qs.toString(), { credentials: 'same-origin' })
						.then(function (resp) { return resp.json().catch(function () { return { message: 'HTTP ' + resp.status }; }); })
						.then(function (j) {
							var full = j.objectName || r.objectName, shortName = shortObjName(full); // temp procs: '#name___...___0000CFDD'
							var name = (j.owner ? j.owner + '.' : '') + shortName + (j.dbname ? ' (' + j.dbname + ')' : '');
							var text = j.found
								? j.text
								: '-- No source found for ' + name + '\n--\n-- ' + String(j.reason || j.message || j.error || 'Unknown reason').split(full).join(shortName);
							window.dbxSqlText.open({
								text:    text,
								title:   'Object Source - ' + name + (j.found && j.from ? ' [' + j.from + (j.sampleTime ? ', ' + String(j.sampleTime).substring(0, 19) : '') + ']' : ''),
								dialect: sqlDialectForVendor(vendorKey),
								format:  j.found ? state.formatObjectSql : false,
								opener:  badge
							});
						})
						.catch(function (err) {
							window.dbxSqlText.open({ text: '-- Could not read the source of ' + r.objectName + ': ' + err, title: 'Object Source - ' + r.objectName, opener: badge });
						})
						.then(function () { badge.style.opacity = ''; });
				});
			});

			el('tbody').querySelectorAll('tr[data-rk]').forEach(function (tr) {
				tr.addEventListener('click', function () {
					var clickedKey = tr.getAttribute('data-rk');
					if (state.selectedKey === clickedKey) {
						state.selectedKey = null;
						state.userClearedSelection = true;
					} else {
						state.selectedKey = clickedKey;
						state.userClearedSelection = false;
						var selRow = rows.find(function (r) { return r.key === state.selectedKey; });
						if (selRow) {
							var dk = state.srv + '|' + (selRow.dbname || '') + '|' + selRow.statementId;
							if (!state.detailCache[dk] || state.detailCache[dk].error) {
								delete state.detailCache[dk];
								delete state.detailAttempted[dk];
							}
						}
					}
					renderWorkbenchTable(rows);
					renderInspector();
					renderTimelineSelectionBadge();
					drawTimeline();
				});
			});
		}

		function summarizePlanParams(planParams) {
			if (!Array.isArray(planParams) || !planParams.length) return null;
			var hasC = false, hasR = false, cnt = 0;
			planParams.forEach(function (p) {
				var c = p && p.compile !== undefined && p.compile !== null && String(p.compile).trim() !== '';
				var r = p && p.runtime !== undefined && p.runtime !== null && String(p.runtime).trim() !== '';
				if (c) hasC = true;
				if (r) hasR = true;
				if (c || r) cnt++;
			});
			if (!cnt) return null;
			var modes = hasC && hasR ? 'compile + runtime' : (hasC ? 'compile' : 'runtime');
			return { count: cnt, modes: modes };
		}

		/**
		 * Extra KPI card for Writes / WAL when recorded by the DBMS (Logical IO, Physical IO, and Sorts & Temp
		 * combine page counts + byte sizes directly on their own cards via withMb()).
		 */
		function writeCardHtml(sel, seriesMap) {
			var sup = (state.data && Array.isArray(state.data.supportedAngles)) ? state.data.supportedAngles : [];
			if (sup.indexOf('write') < 0) return '';
			var pg     = pageInfo();
			var valStr = withMb(fmtCount(sel.writes), sel.writes, 'write', pg);
			var avgStr = withMb(fmtCount(sel.avgWrites), sel.avgWrites, 'write', pg);
			var unit   = state.data.unitNotes    && state.data.unitNotes.write;
			var tip    = 'Total ' + getAngleLabel('write') + ' (' + avgStr + ' / exec)' + (unit ? '. Unit: ' + unit : '') + (pg && pg.note ? '. ' + pg.note : '');
			return kvCardHtml(getAngleLabel('write'), valStr, tip, 'write', 'count', seriesMap.write, null, avgStr + ' / exec');
		}

		/**
		 * One KPI card of the inspector. subStr: small line under the value (the per-exec value of a total, or the total of an average).
		 * The card of the selected Ranking Angle is highlighted (Elapsed: the Avg Elapsed card).
		 */
		function kvCardHtml(label, valStr, tip, sparkKey, sparkFmt, seriesVals, byteMult, subStr) {
			var isSel = !!sparkKey && (sparkKey === state.rankBy || (sparkKey === 'avgElapsed' && state.rankBy === 'elapsed'));

			// "Source:" line: where the collector reads the metric from (CM table, DBMS view, column(s))
			var srcs  = (state.data && state.data.angleSources) || {};
			var xsrcs = (state.data && state.data.extraSources) || {};
			var src   = !sparkKey ? ''
				: sparkKey.indexOf('extra:') === 0 ? (xsrcs[sparkKey.slice(6)] || '')
				: sparkKey === 'avgElapsed' ? (srcs.elapsed ? srcs.elapsed + ', divided by ' + String(srcs.execs || 'the executions').replace(/^[^:]*: /, '') : '')
				: (srcs[sparkKey] || '');
			tip = (tip || label) + (src && String(tip || '').indexOf('\nSource:') < 0 ? '\n\nSource: ' + src : '');
			var hasJqSpark = !!(window.jQuery && jQuery.fn && typeof jQuery.fn.sparkline === 'function');
			var fmtMode = (sparkFmt === true) ? 'dur' : (sparkFmt === false || !sparkFmt ? 'count' : String(sparkFmt));
			var sparkHtml = '';
			if (sparkKey && Array.isArray(seriesVals) && seriesVals.length > 0) {
				sparkHtml = '<div class="tsq-kv-spark">'
					+ '<span class="tsq-insp-spark" data-skey="' + esc(sparkKey) + '" data-slabel="' + esc(label)
					+ '" data-sfmt="' + esc(fmtMode) + '"'
					+ (byteMult ? ' data-smult="' + esc(String(byteMult)) + '"' : '') + '>'
					+ (hasJqSpark ? '' : sparkFallbackSvg(seriesVals, true))
					+ '</span></div>';
			}
			return '<div class="tsq-kv-box' + (isSel ? ' tsq-kv-sel' : '') + '">'
				+ '<div class="tsq-kv-head" title="' + esc(tip || label) + '">'
				+   '<div class="tsq-kv-label">' + esc(label) + '</div>'
				+   '<div class="tsq-kv-val tsq-tabular">' + esc(valStr) + '</div>'
				+ '</div>'
				+ (subStr ? '<div class="tsq-kv-sub tsq-tabular" title="' + esc(tip || label) + '">' + esc(subStr) + '</div>' : '')
				+ sparkHtml
				+ '</div>';
		}

		function initInspectorSparklines(sel, detail) {
			if (!sel || !window.jQuery || !jQuery.fn || typeof jQuery.fn.sparkline !== 'function') return;
			var box = el('inspector');
			if (!box) return;
			var buckets   = (state.data && Array.isArray(state.data.timeline)) ? state.data.timeline : [];
			var bucketSec = (state.data && state.data.bucketSec) ? state.data.bucketSec : 300;
			var execArr   = Array.isArray(sel.sparkExecs) ? sel.sparkExecs : [];
			var seriesMap = (sel.sparkSeries && typeof sel.sparkSeries === 'object') ? sel.sparkSeries : {};
			var pgI       = pageInfo();

			var cs      = getComputedStyle(mountEl);
			var lineCol = cs.getPropertyValue('--tsq-io').trim() || '#0d6efd';
			var waitCol = cs.getPropertyValue('--tsq-wait').trim() || '#f0ad4e';

			box.querySelectorAll('.tsq-insp-spark').forEach(function (node) {
				var sKey   = node.getAttribute('data-skey')   || '';
				var sLabel = node.getAttribute('data-slabel') || sKey;
				var sFmt   = node.getAttribute('data-sfmt')   || 'count';
				var sMult  = Number(node.getAttribute('data-smult')) || 1;
				var isDur  = sFmt === 'dur';
				var isByte = sFmt === 'bytes';
				var vals   = seriesMap[sKey];
				if (!Array.isArray(vals)) {
					if (sKey === 'execs')      vals = sel.sparkExecs;
					if (sKey === 'avgElapsed') vals = sel.sparkAvgMs;
				}
				if (!Array.isArray(vals) || !vals.length) return;

				var wrapW = (node.parentElement && node.parentElement.clientWidth) || node.clientWidth || 168;
				var sparkW = Math.max(96, Math.floor(wrapW)) + 'px';

				jQuery(node).empty().sparkline(vals, {
					type:          'line',
					width:         sparkW,
					height:        '22px',
					lineColor:     sKey === 'wait' ? waitCol : lineCol,
					fillColor:     sKey === 'wait' ? 'rgba(240, 173, 78, 0.16)' : 'rgba(56, 139, 253, 0.14)',
					lineWidth:     1.5,
					spotColor:     false,
					minSpotColor:  false,
					maxSpotColor:  '#d9534f',
					chartRangeMin: 0,
					nullValue:     0,
					tooltipFormatter: function (sp, options, fields) {
						var f = (fields && typeof fields === 'object' && !Array.isArray(fields)) ? fields : (fields && fields[0]);
						if (!f) return '';
						var idx = f.offset || 0;
						var b   = buckets[idx];
						var rangeStr = b
							? (b.ts.slice(0, 16) + ' -> ' + fmtEpochEnd(b.epochMs, bucketSec))
							: ('Bucket #' + (idx + 1));
						var v   = Number(vals[idx])    || 0;
						var exV = Number(execArr[idx]) || 0;
						var fmtV;
						if (isDur) {
							fmtV = fmtDurationMs(v);
						} else if (isByte) {
							fmtV = fmtBytes(v * sMult);
						} else {
							var rawFmtV = (Math.abs(v) < 100 && Math.floor(v) !== v) ? v.toFixed(2) : Math.round(v).toLocaleString();
							fmtV = withMb(rawFmtV, v, sKey, pgI);
						}
						var perExecStr = '';
						if (!isDur && sKey !== 'execs' && sKey !== 'extra:avgDop' && exV > 0 && v > 0) {
							var pe = v / exV;
							var peStr = isByte ? fmtBytes(pe * sMult) : withMb(pe < 10 ? pe.toFixed(1) : Math.round(pe).toLocaleString(), pe, sKey, pgI);
							perExecStr = ' <span style="opacity:0.8;">(' + esc(peStr) + '/exec)</span>';
						}
						return '<div style="padding:3px 5px;line-height:1.45;">'
							+ '<div style="color:#ffd700;font-weight:600;margin-bottom:3px;">' + esc(rangeStr) + '</div>'
							+ '<div>' + esc(sLabel) + ': <b>' + esc(fmtV) + '</b>' + perExecStr + '</div>'
							+ (sKey !== 'execs' ? '<div>Executions: <b>' + esc(Math.round(exV).toLocaleString()) + '</b></div>' : '')
							+ '</div>';
					}
				});
			});

			// Per-wait-category sparklines inside the Wait Statistics panel (1:1 with rawWaits rows)
			var rawWaits = (Array.isArray(sel.waitStats) && sel.waitStats.length > 0)
				? sel.waitStats
				: ((detail && Array.isArray(detail.waitStats) && detail.waitStats.length > 0) ? detail.waitStats : []);
			if (rawWaits.length > 0) {
				box.querySelectorAll('.tsq-wait-spark').forEach(function (node) {
					var wIdx = Number(node.getAttribute('data-widx'));
					var w    = rawWaits[wIdx];
					if (!w || !Array.isArray(w.sparkMs) || !w.sparkMs.length) return;
					var wColor = w.isParallel ? (cs.getPropertyValue('--tsq-sel').trim() || '#8957e5') : waitCol;
					jQuery(node).empty().sparkline(w.sparkMs, {
						type:          'line',
						width:         '84px',
						height:        '18px',
						lineColor:     wColor,
						fillColor:     w.isParallel ? 'rgba(137, 87, 229, 0.16)' : 'rgba(240, 173, 78, 0.16)',
						lineWidth:     1.5,
						spotColor:     false,
						minSpotColor:  false,
						maxSpotColor:  '#d9534f',
						chartRangeMin: 0,
						nullValue:     0,
						tooltipFormatter: function (sp, options, fields) {
							var f = (fields && typeof fields === 'object' && !Array.isArray(fields)) ? fields : (fields && fields[0]);
							if (!f) return '';
							var idx = f.offset || 0;
							var b   = buckets[idx];
							var rangeStr = b
								? (b.ts.slice(0, 16) + ' -> ' + fmtEpochEnd(b.epochMs, bucketSec))
								: ('Bucket #' + (idx + 1));
							var mv = Number(w.sparkMs[idx]) || 0;
							return '<div style="padding:3px 5px;line-height:1.45;">'
								+ '<div style="color:#ffd700;font-weight:600;margin-bottom:3px;">' + esc(rangeStr) + '</div>'
								+ '<div>' + esc(w.category) + ': <b>' + esc(fmtDurationMs(mv)) + '</b></div>'
								+ '</div>';
						}
					});
				});
			}
		}

		/**
		 * Builds the per-statement Wait Statistics breakdown panel (SQL Server Query Store,
		 * Oracle V$SQLSTATS, IBM Db2 Package Cache, SAP ASE SQL Capture / Statement Cache,
		 * PostgreSQL Block I/O).
		 */
		function waitStatsHelpTooltip(vendorKey, selectedSource, wsSrc) {
			var chkHint = ' Use the checkboxes before each wait name to include or exclude categories and recalculate Share %.';
			if ((vendorKey === 'ase' && selectedSource === 'sqlcap') || (wsSrc && wsSrc.indexOf('MonSqlCapWaitInfo') >= 0)) {
				return 'Where this comes from: SAP ASE monSysStatement (MonSqlCapStatements) does NOT record per-statement WaitEventIDs. '
					+ 'These wait statistics are correlated from MonSqlCapWaitInfo at the SPID/KPID level within +/-1s of execution -- '
					+ 'so they can include all sorts of other waits on that SPID that are NOT valid for this SQL statement '
					+ '(other statements in the batch, idle client waits like [250], etc.). '
					+ 'Be skeptical when reading or using these numbers; treat them as rough guidance only.' + chkHint;
			}
			if (vendorKey === 'sqlserver' && selectedSource === 'querystore') {
				return 'Per-plan wait categories captured directly by SQL Server Query Store (sys.query_store_wait_stats). '
					+ 'Parallelism, Idle, and User Wait start unchecked by default so they do not swamp Share %.' + chkHint;
			}
			if (vendorKey === 'oracle') {
				return 'Per-statement wait classes recorded natively by Oracle V$SQLSTATS (User I/O, Application/Locks, Concurrency, Cluster).' + chkHint;
			}
			if (vendorKey === 'db2') {
				return 'Per-statement wait times recorded natively by IBM Db2 MON_GET_PKG_CACHE_STMT (Lock Wait, Pool Read, Direct Read, Log Disk).' + chkHint;
			}
			if (vendorKey === 'postgres') {
				return 'Per-statement block I/O wait times from pg_stat_statements (requires track_io_timing = on; does not include lock waits).' + chkHint;
			}
			if (vendorKey === 'ase' && selectedSource === 'cache') {
				return 'Statement Cache (monCachedStatement) lock wait time (LockWaitTimeDiff) vs remaining estimated wait (Elapsed - CPU).' + chkHint;
			}
			return 'Wait breakdown recorded for this statement in the selected time window.' + chkHint;
		}

		function waitStatsSectionHtml(sel, detail, vendorKey, selectedSource) {
			var isAseSqlCap = (vendorKey === 'ase' && selectedSource === 'sqlcap');
			var rawWs  = (Array.isArray(sel.waitStats) && sel.waitStats.length > 0)
				? sel.waitStats
				: ((detail && Array.isArray(detail.waitStats) && detail.waitStats.length > 0) ? detail.waitStats : []);
			var wsSrc  = sel.waitStatsSource || (detail && detail.waitStatsSource) || '';
			var wsNote = sel.waitStatsNote   || (detail && detail.waitStatsNote)   || '';
			var isAseSpidWaits = isAseSqlCap || wsSrc.indexOf('MonSqlCapWaitInfo') >= 0;
			var helpTip = waitStatsHelpTooltip(vendorKey, selectedSource, wsSrc);
			var titleHtml = '<strong title="' + esc(helpTip) + '" style="cursor:help;"><i class="fa fa-clock-o"></i> Wait Statistics '
				+ '<i class="fa fa-question-circle" style="color:var(--tsq-muted);font-size:11.5px;"></i></strong>';

			if (rawWs.length === 0) {
				if (isAseSqlCap && state.detailLoading && !detail) {
					return '<div class="tsq-wait-section">'
						+ '<div class="tsq-wait-head">' + titleHtml
						+ '<span style="color:var(--tsq-muted);font-size:11px;"><i class="fa fa-spinner fa-spin"></i> Loading MonSqlCapWaitInfo...</span></div>'
						+ '</div>';
				}
				if (wsNote) {
					return '<div class="tsq-wait-section">'
						+ '<div class="tsq-wait-head">' + titleHtml
						+ (wsSrc ? '<span class="tsq-badge" title="' + esc(helpTip) + '">' + esc(wsSrc) + '</span>' : '')
						+ '</div>'
						+ '<div class="tsq-wait-note">' + esc(wsNote) + '</div>'
						+ '</div>';
				}
				return '';
			}

			var wsView   = computeWaitStatsView(rawWs, vendorKey, state.waitOverrides);
			var ws       = wsView.rows;
			var hasSpark = ws.some(function (w) { return Array.isArray(w.sparkMs) && w.sparkMs.length > 0; });
			var hasMax   = ws.some(function (w) { return Number(w.maxWaitMs) > 0; });
			var hasCnt   = ws.some(function (w) { return Number(w.waitCount) > 0; });
			var avgIsPerWait = isAseSpidWaits;
			var hasJqSpark = !!(window.jQuery && jQuery.fn && typeof jQuery.fn.sparkline === 'function');

			// Header right controls: SQL Server DSR Other vs Parallelism split chip + excluded badge + Reset defaults button
			var rightParts = [];
			var ex = sel.extras || {};
			if (Number(ex.waitParallelMs) > 0) {
				rightParts.push(
					'<span class="tsq-badge" title="DSR Parallelism split: wait_category != 16 (Other) vs wait_category = 16 (Parallelism)">'
					+ 'Other: <strong>' + esc(fmtDurationMs(ex.waitOtherMs || 0)) + '</strong>'
					+ ' &middot; Parallelism: <strong>' + esc(fmtDurationMs(ex.waitParallelMs)) + '</strong>'
					+ '</span>'
				);
			}
			if (wsView.excludedCount > 0) {
				rightParts.push(
					'<span class="tsq-badge" title="Excluded from Share %, LLM prompt, and HTML export: ' + esc(wsView.excludedNames.join(', ')) + '">'
					+ wsView.excludedCount + ' excluded</span>'
				);
			}
			if (wsView.hasCustomOverrides) {
				rightParts.push(
					'<button type="button" id="' + uid + '_waitReset" class="tsq-btn tsq-btn-xs" '
					+ 'title="Restore default Wait Statistics checkboxes for this DBMS">Reset defaults</button>'
				);
			}
			var headRightHtml = rightParts.length > 0
				? '<div class="tsq-wait-head-right">' + rightParts.join('') + '</div>'
				: '';

			var rowsHtml = ws.map(function (w) {
				var isInc = !!w.included;
				var pct   = isInc ? Math.max(0, Math.min(100, Number(w.pct) || 0)) : 0;
				var chkTip = w.defaultExcludedReason
					? ('Excluded by default: ' + w.defaultExcludedReason + '. '
						+ (isInc ? 'Uncheck to exclude from Share %, LLM prompt, and HTML export.' : 'Check to include in Share %, LLM prompt, and HTML export.'))
					: (isInc
						? 'Uncheck to exclude from Share %, LLM prompt, and HTML export.'
						: 'Check to include in Share %, LLM prompt, and HTML export.');
				var showParBadge = !!(w.isParallel && String(w.category || '').trim().toLowerCase() !== 'parallelism');
				var shareCellHtml = isInc
					? '<div class="tsq-wait-bar-wrap" title="' + pct.toFixed(1) + '% of checked statement wait time">'
						+ '<div class="tsq-wait-bar-track"><div class="tsq-wait-bar-fill' + (w.isParallel ? ' tsq-wait-bar-par' : '') + '" style="width:' + pct + '%;"></div></div>'
						+ '<span class="tsq-mono" style="min-width:40px;text-align:right;">' + pct.toFixed(1) + '%</span>'
						+ '</div>'
					: '<div class="tsq-wait-bar-wrap" title="Excluded from Share % calculation (check the box to include)">'
						+ '<div class="tsq-wait-bar-track"></div>'
						+ '<span class="tsq-mono tsq-wait-excl-pct" style="min-width:40px;text-align:right;">-</span>'
						+ '</div>';
				return '<tr class="tsq-tabular' + (isInc ? '' : ' tsq-wait-row-excluded') + '">'
					+ '<td>'
					+   '<div class="tsq-wait-name-cell">'
					+     '<input type="checkbox" class="tsq-wait-chk" data-wkey="' + esc(w.waitKey) + '" ' + (isInc ? 'checked ' : '') + 'title="' + esc(chkTip) + '">'
					+     '<div class="tsq-wait-name-body"' + (w.description ? ' data-tooltip-html="' + esc(w.description) + '"' : '') + '>'
					+       '<strong' + (w.description ? ' class="tsq-wait-has-tip"' : '') + '>' + esc(w.category) + '</strong>'
					+       (showParBadge ? ' <span class="tsq-badge" title="SQL Server Query Store wait_category = 16 (CXPACKET / CXCONSUMER / exchange waits)">Parallelism</span>' : '')
					+       (w.waitClass ? '<span class="tsq-wait-class">' + esc(w.waitClass) + '</span>' : '')
					+     '</div>'
					+   '</div>'
					+ '</td>'
					+ '<td>' + shareCellHtml + '</td>'
					+ (hasSpark
						? '<td>' + (Array.isArray(w.sparkMs) && w.sparkMs.length > 0
							? '<span class="tsq-wait-spark" data-widx="' + w.rawIdx + '">' + (hasJqSpark ? '' : sparkFallbackSvg(w.sparkMs)) + '</span>'
							: '<span style="color:var(--tsq-muted);">-</span>') + '</td>'
						: '')
					+ '<td class="tsq-mono" style="text-align:right;font-weight:600;">' + esc(fmtDurationMs(w.waitMs)) + '</td>'
					+ '<td class="tsq-mono" style="text-align:right;">' + esc(fmtDurationMs(w.avgWaitMs)) + '</td>'
					+ (hasMax ? '<td class="tsq-mono" style="text-align:right;">' + (Number(w.maxWaitMs) > 0 ? esc(fmtDurationMs(w.maxWaitMs)) : '-') + '</td>' : '')
					+ (hasCnt ? '<td class="tsq-mono" style="text-align:right;">' + (Number(w.waitCount) > 0 ? esc(fmtCount(w.waitCount)) : '-') + '</td>' : '')
					+ '</tr>';
			}).join('');

			var allExcludedNote = wsView.includedCount === 0
				? '<div class="tsq-wait-note">All recorded wait categories are currently unchecked (excluded from Share %). Check one or more boxes above to include them.</div>'
				: '';

			return '<div class="tsq-wait-section">'
				+ '<div class="tsq-wait-head">'
				+   '<div style="display:flex;flex-wrap:wrap;align-items:center;gap:6px;">'
				+     titleHtml
				+     (wsSrc ? '<span class="tsq-badge" title="' + esc(helpTip) + '">' + esc(wsSrc) + '</span>' : '')
				+   '</div>'
				+   headRightHtml
				+ '</div>'
				+ '<div style="overflow-x:auto;">'
				+   '<table class="tsq-wait-table">'
				+     '<thead><tr>'
				+       '<th><div class="tsq-wait-name-cell">'
				+         '<input type="checkbox" id="' + uid + '_waitAll" class="tsq-wait-chk" ' + (wsView.excludedCount === 0 ? 'checked ' : '') + 'title="Toggle all wait categories in this table">'
				+         '<span>Wait Category</span>'
				+       '</div></th>'
				+       '<th>Share</th>'
				+       (hasSpark ? '<th>Trend</th>' : '')
				+       '<th style="text-align:right;">Total Wait</th>'
				+       '<th style="text-align:right;">' + (avgIsPerWait ? 'Avg / Wait' : 'Avg / Exec') + '</th>'
				+       (hasMax ? '<th style="text-align:right;">Max</th>' : '')
				+       (hasCnt ? '<th style="text-align:right;">Waits</th>' : '')
				+     '</tr></thead>'
				+     '<tbody>' + rowsHtml + '</tbody>'
				+   '</table>'
				+ '</div>'
				+ allExcludedNote
				+ (wsNote ? '<div class="tsq-wait-note">' + esc(wsNote) + '</div>' : '')
				+ '</div>';
		}

		function renderInspector() {
			var box = el('inspector');
			if (!box) return;
			var rows = getVisibleRows();
			var sel = rows.find(function (r) { return r.key === state.selectedKey; });
			if (!sel) {
				box.innerHTML = '<div class="tsq-empty">Select a statement to inspect its SQL text, execution plans, table DDL, and optimization advice.</div>';
				return;
			}

			var detailKey = state.srv + '|' + (sel.dbname || '') + '|' + sel.statementId;
			var detail = state.detailCache[detailKey];
			if (!detail && !state.detailLoading && !state.detailAttempted[detailKey]) {
				state.detailAttempted[detailKey] = true;
				fetchDetail(sel, detailKey);
			}
			if (applySqlTextFromPlan(sel, detail)) renderWorkbenchTable(rows);

			var vendorKey   = state.data ? (state.data.vendor || '') : '';
			var selectedSrc = state.data ? (state.data.selectedSource || '') : '';
			var supAngles   = (state.data && Array.isArray(state.data.supportedAngles)) ? state.data.supportedAngles : [];
			var hasAngle    = function (a) { return supAngles.length === 0 || supAngles.indexOf(a) >= 0; };
			var pg          = pageInfo();
			var seriesMap   = (sel.sparkSeries && typeof sel.sparkSeries === 'object') ? sel.sparkSeries : {};
			var ex          = (sel.extras && typeof sel.extras === 'object') ? sel.extras : {};

			// How much of the window (and of the host's CPUs) the statement used, and its share of all SQL
			var winUse     = rowWindowUsage(sel);
			var elapPctTxt = '(' + (winUse ? winUse.aasShort + ' &middot; ' : '') + esc(String(sel.pctElapsed)) + '% of all SQL)';

			// Split bar: CPU vs Wait when CPU is recorded; Elapsed vs Wait when CPU is not recorded (Postgres/HANA/older MySQL)
			var cpuSupported = hasAngle('cpu');
			var splitBarHtml = '';
			if (cpuSupported) {
				var avgDopVal = Number(ex.avgDop) || 1;
				var isPar     = avgDopVal > 1.05 || (sel.elapsedMs > 0 && sel.cpuMs > sel.elapsedMs * 1.05);
				var cpuPct    = sel.elapsedMs > 0 ? Math.min(100, Math.round((sel.cpuMs / sel.elapsedMs) * 100)) : 0;
				var waitPct   = Math.max(0, 100 - cpuPct);
				var splitTip  = 'CPU: ' + fmtDurationMs(sel.cpuMs) + ' (' + cpuPct + '%) | ' + getAngleLabel('wait') + ': ' + fmtDurationMs(sel.waitMs) + ' (' + waitPct + '%)'
					+ (isPar ? '. Parallel query (Avg DOP ' + avgDopVal.toFixed(1) + '): CPU is summed across threads and can exceed wall-clock Elapsed.' : '');
				splitBarHtml = ''
					+ '<div style="margin-top:8px;" title="' + esc(splitTip) + '">'
					+   '<div style="display:flex;justify-content:space-between;font-size:11.5px;margin-bottom:3px;">'
					+     '<span><strong>Elapsed: ' + fmtDurationMs(sel.elapsedMs) + '</strong> ' + elapPctTxt + '</span>'
					+     '<span class="tsq-tabular" style="color:var(--tsq-muted);">CPU ' + fmtDurationMs(sel.cpuMs) + ' (' + cpuPct + '%) &middot; ' + esc(getAngleLabel('wait')) + ' ' + fmtDurationMs(sel.waitMs) + ' (' + waitPct + '%)'
					+       (isPar ? ' &middot; DOP ' + avgDopVal.toFixed(1) : '') + '</span>'
					+   '</div>'
					+   '<div class="tsq-split-bar">'
					+     '<div class="tsq-split-cpu"  style="width:' + cpuPct + '%;"></div>'
					+     '<div class="tsq-split-wait" style="width:' + waitPct + '%;"></div>'
					+   '</div>'
					+ '</div>';
			} else {
				var wOfElap = (sel.elapsedMs > 0 && sel.waitMs > 0) ? Math.min(100, Math.round((sel.waitMs / sel.elapsedMs) * 100)) : 0;
				var wLbl    = getAngleLabel('wait');
				var nonCpuTip = 'Elapsed: ' + fmtDurationMs(sel.elapsedMs) + ' | ' + wLbl + ': ' + fmtDurationMs(sel.waitMs) + ' (' + wOfElap + '% of elapsed; CPU time is not recorded by this source)';
				splitBarHtml = ''
					+ '<div style="margin-top:8px;" title="' + esc(nonCpuTip) + '">'
					+   '<div style="display:flex;justify-content:space-between;font-size:11.5px;margin-bottom:3px;">'
					+     '<span><strong>Elapsed: ' + fmtDurationMs(sel.elapsedMs) + '</strong> ' + elapPctTxt + '</span>'
					+     '<span class="tsq-tabular" style="color:var(--tsq-muted);">' + esc(wLbl) + ' ' + fmtDurationMs(sel.waitMs)
					+       (sel.waitMs > 0 ? ' (' + wOfElap + '% of elapsed)' : '') + ' &middot; CPU n/a</span>'
					+   '</div>'
					+   '<div class="tsq-split-bar">'
					+     '<div class="tsq-split-wait" style="width:' + wOfElap + '%;"></div>'
					+     '<div class="tsq-split-elapsed" style="width:' + Math.max(0, 100 - wOfElap) + '%;"></div>'
					+   '</div>'
					+ '</div>';
			}

			// Source-aware DSR-aligned KPI cards
			var cardsHtml = '';
			cardsHtml += kvCardHtml('Executions', fmtCount(sel.execs), 'Total executions in window (' + Number(sel.pctExecs || 0).toFixed(1) + '% of all SQL executions)', 'execs', 'count', seriesMap.execs || sel.sparkExecs);
			cardsHtml += kvCardHtml('Avg Elapsed', fmtDurationMs(sel.avgElapsedMs), 'Average elapsed time per execution (total: ' + fmtDurationMs(sel.elapsedMs) + ')', 'avgElapsed', 'dur', seriesMap.avgElapsed || sel.sparkAvgMs, null, 'total ' + fmtDurationMs(sel.elapsedMs));

			if (cpuSupported) {
				cardsHtml += kvCardHtml('CPU Time', fmtDurationMs(sel.cpuMs),
					'Total CPU / worker time (' + fmtDurationMs(sel.avgCpuMs) + ' / exec, ' + Number(sel.pctCpu || 0).toFixed(1) + '% of all SQL)'
						+ (winUse ? '\n' + (winUse.cpuCapText ? winUse.cpuCapText + ' = ' : '') + winUse.cpuBusyText + '\n' + winUse.cpuCountNote : ''),
					'cpu', 'dur', seriesMap.cpu, null,
					fmtDurationMs(sel.avgCpuMs) + ' / exec' + (winUse ? ' \u00b7 ' + (winUse.cpuCapShort || winUse.cpuBusyText.replace(' on average', '')) : ''));
			}
			if (hasAngle('wait')) {
				var wUnitNote = (state.data && state.data.unitNotes && state.data.unitNotes.wait) ? ('. ' + state.data.unitNotes.wait) : '';
				cardsHtml += kvCardHtml(getAngleLabel('wait'), fmtDurationMs(sel.waitMs), 'Total ' + getAngleLabel('wait') + ' (' + fmtDurationMs(sel.avgWaitMs) + ' / exec, ' + Number(sel.pctWait || 0).toFixed(1) + '% of all SQL)' + wUnitNote, 'wait', 'dur', seriesMap.wait, null, fmtDurationMs(sel.avgWaitMs) + ' / exec');
			}
			if (hasAngle('lio')) {
				cardsHtml += kvCardHtml(getAngleLabel('lio'), withMb(fmtCount(sel.lio), sel.lio, 'lio', pg),
					'Total ' + getAngleLabel('lio') + ' (' + withMb(fmtCount(sel.avgLio), sel.avgLio, 'lio', pg) + ' / exec)'
					+ (pg && pg.angles.indexOf('lio') >= 0 ? '. A logical read is one page access in the cache: the same page read again counts again, so the size is page accesses * page size (the volume the statement scanned), not the size of its data.' : ''),
					'lio', 'count', seriesMap.lio, null, withMb(fmtCount(sel.avgLio), sel.avgLio, 'lio', pg) + ' / exec');
			}
			if (hasAngle('pio')) {
				cardsHtml += kvCardHtml(getAngleLabel('pio'), withMb(fmtCount(sel.pio), sel.pio, 'pio', pg),
					'Total ' + getAngleLabel('pio') + ' (' + withMb(fmtCount(sel.avgPio), sel.avgPio, 'pio', pg) + ' / exec)'
					+ (pg && pg.minAngles.indexOf('pio') >= 0 ? '. Physical I/Os, not pages: a large I/O reads up to 8 pages, so the size (I/Os * page size) is the least.' : ''),
					'pio', 'count', seriesMap.pio, null, withMb(fmtCount(sel.avgPio), sel.avgPio, 'pio', pg) + ' / exec');
			}
			cardsHtml += writeCardHtml(sel, seriesMap);
			if (selectedSrc === 'querystore' && ex.logMb != null) { // sent (also 0) when Query Store has avg_log_bytes_used (2017+)
				// Writes are pages dirtied in the buffer pool; the transaction log volume is a card (and sparkline) of its own
				var logMeta = getExtraMeta('logMb');
				cardsHtml += kvCardHtml(logMeta.label, fmtExtraVal('logMb', Number(ex.logMb)), logMeta.tip, 'extra:logMb', logMeta.fmt, seriesMap['extra:logMb'], logMeta.mult,
					Number(sel.execs) > 0 ? fmtExtraVal('logMb', Number(ex.logMb) / Number(sel.execs)) + ' / exec' : '');
			}
			if (hasAngle('sort')) {
				cardsHtml += kvCardHtml(getAngleLabel('sort'), withMb(fmtCount(sel.sortSpill), sel.sortSpill, 'sort', pg),
					'Total ' + getAngleLabel('sort') + ' (' + withMb(fmtCount(sel.avgSortSpill), sel.avgSortSpill, 'sort', pg) + ' / exec)',
					'sort', 'count', seriesMap.sort, null, withMb(fmtCount(sel.avgSortSpill), sel.avgSortSpill, 'sort', pg) + ' / exec');
			}
			if (hasAngle('compile')) {
				var compIsDur = sel.compileCount <= 0 && sel.compileMs > 0;
				var compTip   = 'Total ' + getAngleLabel('compile')
					+ (sel.compileCount > 0 && sel.compileMs > 0 ? ' (compile/plan time: ' + fmtDurationMs(sel.compileMs) + ')' : '');
				cardsHtml += kvCardHtml(getAngleLabel('compile'),
					(sel.compileCount > 0 ? fmtCount(sel.compileCount) : fmtDurationMs(sel.compileMs)),
					compTip, 'compile', compIsDur ? 'dur' : 'count', seriesMap.compile);
			}

			// Rows card (only for sources that record rows -- not SQL Server procs or ASE statement cache)
			var supportsRows = !(vendorKey === 'sqlserver' && selectedSrc === 'procs')
				&& !(vendorKey === 'ase' && selectedSrc === 'cache')
				&& vendorKey !== 'active';
			if (supportsRows) {
				var rLbl = ROWS_LABELS[vendorKey] || 'Rows';
				cardsHtml += kvCardHtml(rLbl, fmtCount(sel.rows), 'Total ' + rLbl + ' (' + fmtCount(sel.avgRows) + ' / exec)', 'rows', 'count', seriesMap.rows, null, fmtCount(sel.avgRows) + ' / exec');
			}

			// Derived DSR ratio KPIs per vendor / source. srcOf: the column(s) of a metric, for their "Source: computed: ..." line
			var srcOf = function (k) {
				var t = ((state.data && state.data.angleSources) || {})[k] || ((state.data && state.data.extraSources) || {})[k];
				return t ? t.replace(/^[^:]*: /, '') : k;
			};
			var srcTable = String(((state.data && state.data.angleSources) || {}).lio || ((state.data && state.data.angleSources) || {}).elapsed || '').replace(/: .*$/, '');
			if (vendorKey === 'sqlserver' && (selectedSrc === 'cache' || selectedSrc === 'querystore')) {
				if (sel.elapsedMs > 0 && sel.cpuMs > 0) {
					var effDop = Math.max(1, Number(ex.avgDop) || 1);
					var effPct = Math.min(100, (100.0 * sel.cpuMs) / (effDop * sel.elapsedMs));
					cardsHtml += kvCardHtml('CPU Efficiency', effPct.toFixed(1) + '%',
						'DSR CPU efficiency = CPU / (AvgDOP * Elapsed). Near 100% = CPU-bound; low % = waiting on I/O, locks, or parallel thread skew (Avg DOP: ' + effDop.toFixed(2) + ').'
						+ '\n\nSource: computed from ' + srcTable + ': (' + srcOf('cpu') + ') / ((' + srcOf(selectedSrc === 'querystore' ? 'dopWeighted' : 'dopSum') + ') / executions x (' + srcOf('elapsed') + '))');
				}
				if (Number(ex.grantKb) > 0) {
					var gKb = Number(ex.grantKb), uKb = Number(ex.usedGrantKb) || 0, iKb = Number(ex.idealGrantKb) || 0;
					var usedPct = Math.round((100.0 * uKb) / gKb);
					var wastedKb = Math.max(0, gKb - uKb);
					cardsHtml += kvCardHtml('Grant Used %', usedPct + '%',
						'Used ' + fmtBytes(uKb * 1024) + ' of ' + fmtBytes(gKb * 1024) + ' granted (wasted: ' + fmtBytes(wastedKb * 1024)
						+ (iKb > 0 ? ', ideal: ' + fmtBytes(iKb * 1024) : '') + ')'
						+ '\n\nSource: computed from ' + srcTable + ': ' + srcOf('usedGrantKb') + ' / ' + srcOf('grantKb'));
				}
				if (Number(sel.rows) > 0 && Number(sel.lio) > 0) {
					cardsHtml += kvCardHtml('LIO / Row', withMb((sel.lio / sel.rows).toFixed(1), sel.lio / sel.rows, 'lio', pg),
						'Logical reads (8 KB pages) per row returned. SQL Server has no "rows read" counter per statement, so pages per returned row is the closest to how much is filtered out:'
						+ ' a high value means many pages are read for each row returned (a scan, or an index that is not selective). Actual execution plans show it per operator ("Actual Rows Read" vs "Actual Rows").'
						+ '\n\nSource: computed from ' + srcTable + ': (' + srcOf('lio') + ') / (' + srcOf('rows') + ')');
				}
			} else if (vendorKey === 'postgres') {
				var totPgReads = (Number(sel.lio) || 0) + (Number(sel.pio) || 0);
				if (totPgReads > 0) {
					var hitPct = (100.0 * (Number(sel.lio) || 0)) / totPgReads;
					cardsHtml += kvCardHtml('Cache Hit %', hitPct.toFixed(1) + '%',
						'PostgreSQL shared_buffers hit ratio = shared_blks_hit / (shared_blks_hit + shared_blks_read) (same as PostgresTopSql DSR).'
						+ '\n\nSource: computed from ' + srcTable + ': shared_blks_hit / (shared_blks_hit + shared_blks_read)');
					cardsHtml += kvCardHtml('Total Reads', withMb(fmtCount(totPgReads), totPgReads, 'lio', pg),
						'shared_blks_hit + shared_blks_read (' + withMb(fmtCount(totPgReads / Math.max(1, sel.execs)), totPgReads / Math.max(1, sel.execs), 'lio', pg) + ' / exec)'
						+ '\n\nSource: computed from ' + srcTable + ': shared_blks_hit + shared_blks_read',
						null, null, null, null, withMb(fmtCount(totPgReads / Math.max(1, sel.execs)), totPgReads / Math.max(1, sel.execs), 'lio', pg) + ' / exec');
					if (Number(sel.rows) > 0) {
						cardsHtml += kvCardHtml('Reads / Row', withMb((totPgReads / sel.rows).toFixed(1), totPgReads / sel.rows, 'lio', pg),
							'Blocks read (shared_blks_hit + shared_blks_read) per row returned (rows), the DSR index efficiency indicator.'
							+ ' pg_stat_statements has no "rows read" counter, so blocks per returned row is the closest to how much is filtered out:'
							+ ' a high value means many blocks are read for each row returned (a scan, or an index that is not selective).'
							+ '\n\nSource: computed from ' + srcTable + ': (shared_blks_hit + shared_blks_read) / ' + srcOf('rows'));
					}
				}
			} else if (vendorKey === 'ase' && selectedSrc === 'sqlcap' && Number(sel.rows) > 0 && Number(sel.lio) > 0) {
				cardsHtml += kvCardHtml('LIO / Row', withMb((sel.lio / sel.rows).toFixed(1), sel.lio / sel.rows, 'lio', pg),
					'Logical reads per row affected (LogicalReadsPerRowsAffected in AseTopSlowNormalizedSql DSR).'
					+ '\n\nSource: computed from ' + srcTable + ': ' + srcOf('lio') + ' / ' + srcOf('rows'));
			} else if (vendorKey === 'ase' && selectedSrc === 'cache' && Number(ex.scanRows) > 0 && Number(sel.execs) > 0) {
				// How much is filtered out: rows scanned vs rows that qualified (WHERE clause), per execution
				var aseQual  = Math.max(Number(ex.qualReadRows) || 0, Number(ex.qualWriteRows) || 0); // not +: an UPDATE counts the same rows as read and write rows
				var aseExecs = Number(sel.execs);
				var aseFmt   = function (v) { return v >= 100 ? fmtCount(Math.round(v)) : v.toFixed(1); };
				cardsHtml += kvCardHtml('Scan Rows / Qual Row', aseQual > 0 ? aseFmt(Number(ex.scanRows) / aseQual) : 'none qualified',
					'Rows scanned for each row that qualified (passed the WHERE clause). The higher, the more rows are read and thrown away (missing or non-selective index).'
					+ '\nPer execution: ' + aseFmt(Number(ex.scanRows) / aseExecs) + ' rows scanned, '
					+ aseFmt((Number(ex.qualReadRows) || 0) / aseExecs) + ' qualifying read rows, ' + aseFmt((Number(ex.qualWriteRows) || 0) / aseExecs) + ' qualifying write rows'
					+ (aseQual > 0 ? ' (' + Math.min(100, 100 * aseQual / Number(ex.scanRows)).toFixed(1) + '% of the scanned rows qualified)' : '')
					+ '\n\nSource: monCachedStatement.AvgScanRows / max(AvgQualifyingReadRows, AvgQualifyingWriteRows) (CmStmntCacheDetails).'
					+ ' These are averages since the statement was cached; they are weighted by the executions in this window, so the figures are estimates.',
					null, null, null, null, aseFmt(Number(ex.scanRows) / aseExecs) + ' scanned / exec');
			} else if (vendorKey === 'oracle' && Number(sel.rows) > 0 && Number(sel.lio) > 0) {
				cardsHtml += kvCardHtml('Buffer Gets / Row', withMb((sel.lio / sel.rows).toFixed(1), sel.lio / sel.rows, 'lio', pg),
					'Buffer gets per row processed (high ratio indicates missing or non-selective indexes).'
					+ '\n\nSource: computed from ' + srcTable + ': ' + srcOf('lio') + ' / ' + srcOf('rows'));
			} else if (vendorKey === 'mysql' && Number(sel.rows) > 0 && Number(sel.lio) > 0) {
				cardsHtml += kvCardHtml('Examined / Sent', (sel.lio / sel.rows).toFixed(1),
					'Rows examined per row sent (high ratio indicates full scans or weak index selectivity).'
					+ '\n\nSource: computed from ' + srcTable + ': ' + srcOf('lio') + ' / ' + srcOf('rows'));
			} else if (vendorKey === 'db2' && Number(sel.rows) > 0 && Number(ex.rowsRead) > 0) {
				cardsHtml += kvCardHtml('Rows Read / Ret', (Number(ex.rowsRead) / sel.rows).toFixed(1),
					'Rows read per row returned (high ratio indicates table/index scans filtering out most rows).'
					+ '\n\nSource: computed from ' + srcTable + ': ' + srcOf('rowsRead') + ' / ' + srcOf('rows'));
			}

			// Formatted vendor extra cards (no truncation, hide internal helpers & wait breakdown columns shown in Wait Statistics)
			var hasWaitBreakdown = (Array.isArray(sel.waitStats) && sel.waitStats.length > 0)
				|| (detail && Array.isArray(detail.waitStats) && detail.waitStats.length > 0);
			var extrasHtml = '';
			Object.keys(ex).forEach(function (k) {
				var meta = getExtraMeta(k);
				if (meta.hideInGrid) return;
				if (meta.waitDetail && hasWaitBreakdown) return;
				if (k === 'logMb' && selectedSrc === 'querystore') return; // a core card, right after Logical Writes
				var v = ex[k];
				if (v === 0 || v === '' || v === null || typeof v === 'undefined') return;
				var isNum = typeof v === 'number';
				var sKey  = isNum ? ('extra:' + k) : '';
				var valDisp = isNum ? withMb(fmtExtraVal(k, v), v, sKey, pg) : fmtExtraVal(k, v); // blocks (Postgres) show MB too
				var tip = meta.tip || ('Vendor metric: ' + meta.label);
				var strSrc = !isNum && state.data && state.data.extraSources && state.data.extraSources[k]; // text extras have no spark key, so kvCardHtml cannot find their source
				if (strSrc) tip += '\n\nSource: ' + strSrc;
				var perExec = '';
				if (isNum && !meta.noPerExec && Number(sel.execs) > 0) {
					perExec = withMb(fmtExtraVal(k, v / Number(sel.execs)), v / Number(sel.execs), sKey, pg) + ' / exec';
					tip += ' (' + perExec + ')';
				}
				extrasHtml += kvCardHtml(meta.label, valDisp, tip, sKey, meta.fmt, seriesMap[sKey], meta.mult, perExec);
			});

			var storedPlans  = (detail && Array.isArray(detail.plans)) ? detail.plans : [];
			var obsPlans     = Array.isArray(sel.plans) ? sel.plans : [];
			var canShowplanPage = ['sqlserver', 'postgres', 'ase', 'oracle', 'mysql', 'db2'].indexOf(vendorKey) >= 0;

			// Postgres on GCP Cloud SQL: the Query Insights plan samples of this statement in the window (fetched after the detail),
			// merged with the stored plans (MonDdlStorage 'queryid' / 'queryid_<shape>') by plan shape: one plan per shape,
			// one dot per sample in the Plan Samples chart
			var pgCloudKey = detailKey + '|' + (state.customStart ? state.customStart + '~' + (state.customEnd || 'now') : 'h' + (state.hours || 4));
			var pgCloud    = vendorKey === 'postgres' ? state.cloudPlansCache[pgCloudKey] : null;
			var pgCloudLoading = false;
			if (vendorKey === 'postgres' && state.data && state.data.cloudPlansSupported && detail && !detail.error && /^-?\d+$/.test(String(sel.statementId || '')) && !pgCloud) {
				pgCloudLoading = true;
				if (!state.cloudPlansAttempted[pgCloudKey]) {
					state.cloudPlansAttempted[pgCloudKey] = true;
					fetchCloudPlans(sel, pgCloudKey);
				}
			}
			var pgCloudMode = false;
			if (pgCloud && pgCloud.available && Array.isArray(pgCloud.plans) && pgCloud.plans.length > 0) {
				var pgShapes = {}, pgOrder = [];
				storedPlans = storedPlans.map(function (sp) {
					if (!sp || !sp.shapeHash) return sp;
					var h = String(sp.shapeHash);
					if (!pgShapes[h]) { pgShapes[h] = { stored: true, src: sp.source, firstMs: Date.parse(String(sp.sampleTime || '').replace(' ', 'T')) || 0 }; pgOrder.push(h); }
					return Object.assign({}, sp, { planId: 'pgshape:' + h, pgSource: 'DDL Storage (from ' + planSourceName(sp.source) + ')' });
				});
				pgCloud.plans.forEach(function (cp) {
					var h = String(cp.shapeHash);
					if (!pgShapes[h]) {
						pgShapes[h] = { stored: false };
						pgOrder.push(h);
						storedPlans.push({ planKey: 'GCP sample ' + h, planId: 'pgshape:' + h, source: pgCloud.source || 'GcpQueryInsights', pgSource: planSourceName(pgCloud.source) + ' (fetched now)', pgLive: true,
							sampleTime: fmtLocalTs(new Date(Number(cp.lastSeen))), planText: cp.planText, shapeHash: h });
					}
					pgShapes[h].cloud = cp;
				});
				obsPlans = pgOrder.map(function (h) {
					var cp = pgShapes[h].cloud;
					var t0 = cp ? Number(cp.firstSeen) : pgShapes[h].firstMs, t1 = cp ? Number(cp.lastSeen) : pgShapes[h].firstMs;
					return { planId: 'pgshape:' + h, execs: cp ? Number(cp.samples) : 0, avgElapsedMs: cp ? Number(cp.avgMs) : 0, lio: 0,
						firstSeen: t0 ? fmtLocalTs(new Date(t0)) : '', lastSeen: t1 ? fmtLocalTs(new Date(t1)) : '', series: [],
						pgSamples: true, pgSource: pgShapes[h].stored
							? 'DDL Storage (from ' + planSourceName(pgShapes[h].src) + ')' + (cp ? ' + ' + planSourceName(pgCloud.source) + ' (fetched now)' : '')
							: planSourceName(pgCloud.source) + ' (fetched now)' };
				});
				pgCloudMode = true;
			}

			// SQL Server: the QueryPlanHash values inside each stored plan XML. A recompile inside a procedure
			// keeps the plan_handle but gets a new query_plan_hash, and MonDdlStorage holds only one XML per
			// plan_handle - so an observed plan whose hash is not in that XML has no stored plan text.
			var storedPlanHashes = storedPlans.map(function (sp) {
				var set = {};
				if (vendorKey === 'sqlserver' && sp && typeof sp.planText === 'string') {
					var re = /QueryPlanHash="(0x[0-9a-f]+)"/gi, m;
					while ((m = re.exec(sp.planText)) !== null) set[m[1].toLowerCase()] = true;
				}
				return set;
			});

			function matchStoredPlanIdx(obsP) {
				if (!obsP || !storedPlans.length) return -1;
				var pid = obsP.planId     ? String(obsP.planId).trim().toLowerCase()     : '';
				var ph  = obsP.planHandle ? String(obsP.planHandle).trim().toLowerCase() : '';
				var pidPad10 = /^\d+$/.test(pid) ? ('0000000000' + pid).slice(-10) : '';
				var pidIsHash = /^0x[0-9a-f]+$/.test(pid);
				for (var i = 0; i < storedPlans.length; i++) {
					if (pidIsHash && Object.keys(storedPlanHashes[i]).length > 0) {
						if (storedPlanHashes[i][pid]) return i;
						continue; // same plan_handle is not enough: this XML is another plan (hash)
					}
					var sp = storedPlans[i] || {};
					var spId   = sp.planId         ? String(sp.planId).trim().toLowerCase()         : '';
					var spKey  = sp.planKey        ? String(sp.planKey).trim().toLowerCase()        : '';
					var spSsql = sp.ssqlObjectName ? String(sp.ssqlObjectName).trim().toLowerCase() : '';
					if (pid && spId && pid === spId) return i;
					if (ph  && spKey && (spKey === ph || spKey.indexOf(ph + '_') === 0)) return i;
					if (ph  && spSsql && spSsql === ph) return i;
					if (pid && spKey && (spKey === pid || spKey.indexOf('plan_id=' + pid) >= 0 || spKey.indexOf('planid=' + pid) >= 0 || spKey.indexOf('_' + pid) >= 0)) return i;
					if (pidPad10 && spSsql && (spSsql.indexOf('*ss' + pidPad10 + '_') === 0 || spSsql.indexOf('*sq' + pidPad10 + '_') === 0)) return i;
				}
				return -1;
			}

			function findMatchedObsForStoredIdx(idx) {
				for (var j = 0; j < obsPlans.length; j++) {
					if (matchStoredPlanIdx(obsPlans[j]) === idx) return obsPlans[j];
				}
				return null;
			}

			var planAnalysis = null;
			var canComparePlans = storedPlans.length > 1
				&& (vendorKey === 'ase' || vendorKey === 'sqlserver')
				&& typeof window.DbxPlanCompare !== 'undefined'
				&& typeof window.DbxPlanCompare.analyzePlans === 'function';
			if (canComparePlans) {
				var cachedPa = state.planAnalysisCache[detailKey];
				if (cachedPa && cachedPa.planCount === storedPlans.length && cachedPa.vendorKey === vendorKey) {
					planAnalysis = cachedPa.analysis;
				} else {
					try {
						var compareEntries = storedPlans.map(function (sp, idx) {
							var mObs = findMatchedObsForStoredIdx(idx);
							return {
								planText:   sp && sp.planText ? sp.planText : '',
								planId:     sp && sp.planId   ? sp.planId   : '',
								planKey:    sp && sp.planKey  ? sp.planKey  : '',
								source:     sp && sp.source   ? sp.source   : '',
								sampleTime: sp && sp.sampleTime ? sp.sampleTime : '',
								obsAvgMs:   mObs ? mObs.avgElapsedMs : null,
								obsExecs:   mObs ? mObs.execs        : null,
								obsAvgLio:  (mObs && mObs.execs > 0) ? (mObs.lio / mObs.execs) : null,
								queryHash:  sel.statementId || '',
								sqlText:    sel.sqlText || ''
							};
						});
						planAnalysis = window.DbxPlanCompare.analyzePlans(vendorKey, compareEntries);
						state.planAnalysisCache[detailKey] = { vendorKey: vendorKey, planCount: storedPlans.length, analysis: planAnalysis };
					} catch (pcErr) {
						planAnalysis = null;
					}
				}
			}

			function formatStoredPlanLabel(sp, idx, total) {
				var key = (sp && sp.planKey) ? String(sp.planKey) : ('Plan ' + (idx + 1));
				// Shorten long hex handles (e.g. 0x05000700... -> 0x05000700..abcd)
				if (/^0x[0-9a-f]{18,}$/i.test(key)) {
					key = key.slice(0, 12) + '..' + key.slice(-4);
				}
				var shapeTag = (planAnalysis && planAnalysis.plans && planAnalysis.plans[idx] && planAnalysis.plans[idx].shapeLetter)
					? ('[' + planAnalysis.plans[idx].shapeLetter + '] ')
					: '';
				// Enrich with observed avg latency & execs if matched to an observed plan row
				var matchedObs = findMatchedObsForStoredIdx(idx);
				var extraParts = [];
				if (matchedObs && matchedObs.pgSamples) {
					if (matchedObs.execs > 0) extraParts.push(fmtCount(matchedObs.execs) + ' GCP samples, avg ' + fmtDurationMs(matchedObs.avgElapsedMs));
					extraParts.push(matchedObs.pgSource);
				} else if (matchedObs) {
					extraParts.push('avg ' + fmtDurationMs(matchedObs.avgElapsedMs));
					extraParts.push(fmtCount(matchedObs.execs) + 'x');
				} else if (sp && (typeof sp.avgTimeMs === 'number' || typeof sp.execCount === 'number')) {
					if (typeof sp.avgTimeMs === 'number' && sp.avgTimeMs >= 0) extraParts.push('cached avg ' + fmtDurationMs(sp.avgTimeMs));
					if (typeof sp.execCount === 'number' && sp.execCount >= 0) extraParts.push(fmtCount(sp.execCount) + 'x');
				} else if (sp && sp.sampleTime) {
					extraParts.push(String(sp.sampleTime).slice(5, 16));
					if (vendorKey === 'postgres' && sp.source) extraParts.push('DDL Storage, from ' + planSourceName(sp.source));
				}
				return 'Plan ' + (idx + 1) + '/' + total + ' ' + shapeTag + key + (extraParts.length ? ' (' + extraParts.join(', ') + ')' : '');
			}

			if (planAnalysis && planAnalysis.plans) {
				for (var pai = 0; pai < planAnalysis.plans.length; pai++) {
					if (planAnalysis.plans[pai]) {
						planAnalysis.plans[pai].label = formatStoredPlanLabel(storedPlans[pai], pai, storedPlans.length);
					}
				}
			}

			var activePlanIdx = 0;
			if (storedPlans.length > 0) {
				var savedIdx = Number(state.selectedPlanIdx[detailKey]);
				if (!isNaN(savedIdx) && savedIdx >= 0 && savedIdx < storedPlans.length) {
					activePlanIdx = savedIdx;
				}
			}
			var activeStoredPlan = storedPlans.length > 0 ? storedPlans[activePlanIdx] : null;
			var activeDetail = detail;
			if (detail && activeStoredPlan && Array.isArray(activeStoredPlan.planParams) && activeStoredPlan.planParams.length > 0) {
				activeDetail = Object.assign({}, detail, { planParams: activeStoredPlan.planParams });
			}

			// SQL Text formatting + inline parameter annotation from the currently selected execution plan
			var rawSqlText = sel.sqlText || sel.sqlTextPreview || '-- No SQL text recorded --';
			var sqlFmtObj  = formatSqlForDisplay(rawSqlText, vendorKey || 'sql');
			var planParams = (activeStoredPlan && Array.isArray(activeStoredPlan.planParams))
				? activeStoredPlan.planParams
				: ((detail && Array.isArray(detail.planParams)) ? detail.planParams : []);
			var paramsInfo = summarizePlanParams(planParams);
			if (state.annotateParams && planParams.length > 0 && sqlFmtObj.text && !sqlFmtObj.text.startsWith('--')) {
				sqlFmtObj = { text: annotateSqlWithParams(sqlFmtObj.text, planParams), warning: sqlFmtObj.warning, isObject: sqlFmtObj.isObject };
			}
			// Sample SQL Text: real executions with their literal values (the SQL Text above is normalized: '?' / $n)
			// MySQL: QuerySampleText of the digest; Postgres: auto_explain 'Query Text' or CmActiveStatements (detail.sampleSql)
			var sqlSamples = [];
			if (vendorKey === 'mysql' && sel.sampleText && sel.sampleText.trim() && sel.sampleText.trim() !== (sel.sqlText || '').trim())
				sqlSamples.push({ text: sel.sampleText, source: 'QuerySampleText', sampleTime: '' });
			if (detail && Array.isArray(detail.sampleSql))
				sqlSamples = sqlSamples.concat(detail.sampleSql);
			var sampleIdx = Math.min(Math.max(Number(state.sampleSqlIdx[detailKey]) || 0, 0), Math.max(sqlSamples.length - 1, 0));
			var sqlSample = sqlSamples.length > 0 ? sqlSamples[sampleIdx] : null;
			var sampleSqlFmt = null, sampleParamsInfo = null;
			if (sqlSample) {
				sampleSqlFmt = formatSqlForDisplay(sqlSample.text, vendorKey || 'sql');
				var sParams = Array.isArray(sqlSample.planParams) ? sqlSample.planParams : [];
				sampleParamsInfo = summarizePlanParams(sParams);
				if (state.annotateParams && sParams.length > 0 && sampleSqlFmt.text && !sampleSqlFmt.text.startsWith('--'))
					sampleSqlFmt = { text: annotateSqlWithParams(sampleSqlFmt.text, sParams), warning: sampleSqlFmt.warning, isObject: sampleSqlFmt.isObject };
				if (sqlSample.truncated)
					sampleSqlFmt.warning = (sampleSqlFmt.warning ? sampleSqlFmt.warning + ' ' : '')
						+ 'The text is probably cut: pg_stat_activity keeps track_activity_query_size bytes (default 1024).';
			}
			var sampleSqlHint = (detail && detail.sampleSqlHint) ? detail.sampleSqlHint : '';
			var sampleSqlPending = !sqlSample && !!(detail && detail.sampleSqlPending); // action=sampleSql is still looking

			/** Sample SQL Text: a foldable section (folded by default, remembered), the summary says where the sample is from; 2+ samples: prev / next */
			function sampleSqlSectionHtml() {
				if (!sqlSample && !sampleSqlHint && !sampleSqlPending) return '';
				var info = sqlSample
					? 'from ' + sqlSample.source + (sqlSample.sampleTime ? ', ' + (sqlSample.execs != null ? 'last ' : '') + sqlSample.sampleTime : '')
						+ (sqlSample.execs != null ? ', ' + fmtCount(sqlSample.execs) + ' execs' + (sqlSample.avgMs != null ? ', avg ' + fmtDurationMs(sqlSample.avgMs) : '') : '')
					: (sampleSqlPending ? 'looking in CmActiveStatements...' : 'none found');
				var nav = sqlSamples.length > 1
					? '<span style="margin-left:auto;display:inline-flex;align-items:center;gap:4px;font-weight:400;">'
						+ '<button type="button" id="' + uid + '_samplePrev" class="tsq-btn" style="height:21px;padding:0 6px;" title="Previous sample"><i class="fa fa-chevron-left"></i></button>'
						+ '<span class="tsq-mono">' + (sampleIdx + 1) + ' / ' + sqlSamples.length + '</span>'
						+ '<button type="button" id="' + uid + '_sampleNext" class="tsq-btn" style="height:21px;padding:0 6px;" title="Next sample"><i class="fa fa-chevron-right"></i></button>'
						+ '</span>'
					: '';
				var tip = 'One real execution of this statement, with its literal values (the SQL Text above is normalized: literals are ? or $n). '
					+ 'Other executions may have had other values. Bind parameters ($1, $2...) are values the application sent separately: '
					+ 'they are only known when an auto_explain plan logged them (Param Values).';
				return '<details class="tsq-ti-details" id="' + uid + '_sampleSqlDetails"' + (state.sampleSqlOpen ? ' open' : '') + '>'
					+ '<summary class="tsq-ti-summary" title="' + esc(tip) + '">'
					+   '<i class="fa ' + (sampleSqlPending ? 'fa-spinner fa-spin' : 'fa-eye') + '" style="color:var(--tsq-muted);"></i> Sample SQL Text '
					+   '<span style="font-weight:400;color:var(--tsq-muted);">' + esc(info) + '</span>'
					+   nav
					+ '</summary>'
					+ '<div class="tsq-ti-body">'
					+   (sqlSample
						? sqlBoxHtml('sampleSql', '', sampleSqlFmt, true, sampleParamsInfo)
						: '<span style="color:var(--tsq-muted);">' + esc(sampleSqlPending ? 'Looking for real executions of this statement in CmActiveStatements...' : sampleSqlHint) + '</span>')
					+ '</div>'
					+ '</details>';
			}

			/** Sample SQL Text: remember folded / unfolded, prev / next (without folding), the Expand button once it is visible */
			function wireSampleSql() {
				var d = el('sampleSqlDetails');
				if (!d) return;
				d.addEventListener('toggle', function () {
					state.sampleSqlOpen = d.open;
					savePref('tsq.sampleSqlOpen', String(d.open));
					var box = el('sampleSqlBox'), sizeBtn = el('sampleSqlSize');
					if (d.open && box && sizeBtn && !state.sqlExpanded)
						sizeBtn.style.display = box.scrollHeight > box.clientHeight + 2 ? '' : 'none';
				});
				[['samplePrev', -1], ['sampleNext', 1]].forEach(function (b) {
					var btn = el(b[0]);
					if (!btn) return;
					btn.addEventListener('click', function (ev) {
						ev.preventDefault();
						ev.stopPropagation();
						state.sampleSqlIdx[detailKey] = (sampleIdx + b[1] + sqlSamples.length) % sqlSamples.length;
						renderInspector();
					});
				});
			}

			var waitStatsHtml = waitStatsSectionHtml(sel, detail, vendorKey, selectedSrc);

			// Plan Samples chart (2+ plans): when each plan ran and how fast it was.
			// One dot per time bucket and plan; ASE SQL Capture: one dot per captured execution (detail.executions).
			// Not gated on planChangeSupported: ASE's statement cache has no plan hash, but its cached copies (SSQLID) can still run at different speeds.
			// One plan with captured executions (ASE SQL Capture): shown too, as the run time of each execution (no bucket series for 1 plan).
			var psExecs = (detail && Array.isArray(detail.executions)) ? detail.executions : [];
			if (pgCloudMode) psExecs = pgCloud.executions.map(function (e) { return [Number(e.startMs), Number(e.elapsedMs), 0, 0, e.planId, e.traceId || '', e.cloudQueryId || '']; }); // Postgres on GCP: one dot per Query Insights sample
			var psSingle = obsPlans.length === 1 && !pgCloudMode && psExecs.length > 0;
			// Postgres on GCP: drawn for one plan shape too (folded by default), so the samples can be checked against GCP Query Insights
			var psGcp1  = pgCloudMode && obsPlans.length === 1 && psExecs.length > 0;
			var psOpen  = psGcp1 ? state.psOpenGcp1 : state.psOpen;
			var psShow  = psSingle || psGcp1 || (obsPlans.length > 1
				&& (psExecs.length > 0 || obsPlans.some(function (p) { return Array.isArray(p.series) && p.series.length > 0; })));
			var psSel   = state.planSampleSel[detailKey] || null; // the clicked dot: { planId, t }
			var psSelPlanId = psSel ? psSel.planId : null;
			if (!psSelPlanId && storedPlans.length > 1) {
				var psActObs = findMatchedObsForStoredIdx(activePlanIdx);
				if (psActObs) psSelPlanId = String(psActObs.planId);
			}
			// Per plan: the Plan Compare shape letter ([A], [B]...) and its colour; the same shape under another plan id gets
			// its own tag (A2, A3...) and marker (square, diamond, triangle), so the plans can still be told apart.
			// Without a plan analysis (fewer than 2 stored plans) the letters are just the order the plans first ran in.
			var PS_COLORS = ['#3b7ddd', '#e8590c', '#2f9e44', '#ae3ec9', '#0c8599', '#e03131', '#b08900', '#5c7cfa', '#d6336c', '#20c997'];
			var psPlans = [];
			if (psShow) {
				var psUsed = {}, psSeq = 0;
				obsPlans.slice().sort(function (a, b) { return String(a.firstSeen || '').localeCompare(String(b.firstSeen || '')); })
					.forEach(function (p) {
						var sIdx   = matchStoredPlanIdx(p);
						var letter = planAnalysis && planAnalysis.plans
							? ((sIdx >= 0 && planAnalysis.plans[sIdx] && planAnalysis.plans[sIdx].shapeLetter) || '?')
							: String.fromCharCode(65 + (psSeq++ % 26));
						var known  = letter !== '?';
						var dup    = psUsed[letter] || 0;
						psPlans.push({
							obs:    p,
							id:     String(p.planId),
							sIdx:   sIdx,
							letter: letter,
							tag:    letter + (known && dup > 0 ? String(dup + 1) : ''),
							color:  known ? PS_COLORS[(letter.charCodeAt(0) - 65) % PS_COLORS.length] : 'var(--tsq-muted)',
							marker: ['circle', 'square', 'diamond', 'triangle'][dup % 4]
						});
						psUsed[letter] = dup + 1;
					});
			}
			var psExecMode = psShow && psExecs.length > 0 && (pgCloudMode || psSingle || state.psMode !== 'bucket');
			var planSamplesHtml = '';
			if (psShow) {
				var psMetrics = pgCloudMode
					? [['avg', 'Elapsed', 'Elapsed time of the sampled execution (GCP gives no CPU or reads per sample)']]
					: [['avg', 'Avg Elapsed', 'Elapsed time per execution'], ['cpu', 'Avg CPU', 'CPU time per execution'], ['lio', 'Avg LIO', 'Logical reads per execution']]
						.concat(psExecMode ? [] : [['execs', 'Execs', 'Executions per time bucket']]);
				var psMetric = psMetrics.some(function (m) { return m[0] === state.psMetric; }) ? state.psMetric : 'avg';
				var psBucketMin = Math.round(((state.data && Number(state.data.bucketSec)) || 300) / 60);
				planSamplesHtml = ''
					+ '<div class="tsq-ps">'
					+   '<div class="tsq-ps-head">'
					+     '<div><button type="button" class="tsq-ps-toggle" data-ps-toggle="1" aria-expanded="' + (psOpen ? 'true' : 'false') + '" title="Show/hide the Plan Samples chart (remembered in this browser' + (psGcp1 ? ', for one plan shape on its own' : '') + ')">'
					+       '<i class="fa fa-caret-' + (psOpen ? 'down' : 'right') + '"></i> Plan Samples</button> '
					+       '<span style="color:var(--tsq-muted);font-size:11.5px;">(' + (pgCloudMode ? fmtCount(psExecs.length) + ' sample' + (psExecs.length === 1 ? '' : 's') + ' &middot; ' + psPlans.length + ' plan shape' + (psPlans.length === 1 ? '' : 's') : psSingle ? '1 plan' : psPlans.length + ' ' + esc(planLabel())) + ' &middot; one dot per '
					+         (pgCloudMode ? 'GCP Query Insights plan sample' + (pgCloud.truncated ? ', the first ' + psExecs.length + ' only' : '') : psExecMode ? 'captured execution' : psBucketMin + ' min bucket and plan') + ')</span></div>'
					+     (!psOpen ? '' : '<div class="tsq-ctrl-group">'
					+       (psExecs.length > 0 && !pgCloudMode && !psSingle
							? '<div class="tsq-seg">'
								+ '<button type="button" class="tsq-seg-btn' + (psExecMode ? ' active' : '') + '" data-ps-mode="exec" title="One dot per captured execution (SQL Capture)">Executions</button>'
								+ '<button type="button" class="tsq-seg-btn' + (psExecMode ? '' : ' active') + '" data-ps-mode="bucket" title="One dot per time bucket and plan: the average of the executions in it">Buckets</button>'
								+ '</div>'
							: '')
					+       '<div class="tsq-seg">' + psMetrics.map(function (m) {
								return '<button type="button" class="tsq-seg-btn' + (m[0] === psMetric ? ' active' : '') + '" data-ps-metric="' + m[0] + '" title="' + esc(m[2]) + '">' + m[1] + '</button>';
							}).join('') + '</div>'
					+       '<label class="tsq-ps-cb" title="Logarithmic y axis: for when one plan is many times slower than the other"><input type="checkbox" data-ps-opt="psLog"' + (state.psLog ? ' checked' : '') + '> Log</label>'
					+       (psExecMode ? '' : '<label class="tsq-ps-cb" title="Dot size by the number of executions in the bucket"><input type="checkbox" data-ps-opt="psSize"' + (state.psSize ? ' checked' : '') + '> Size by execs</label>')
					+     '</div>')
					+   '</div>'
					+   (!psOpen ? '' : '<div class="tsq-ps-legend">' + psPlans.map(function (pp) {
							var avgMs = Number(pp.obs.avgElapsedMs) || 0;
							return '<span class="tsq-ps-chip' + (state.psHidden[pp.id] ? ' off' : '') + (pp.id === psSelPlanId ? ' sel' : '') + '" data-ps-plan="' + esc(pp.id) + '" title="Click to hide/show this plan in the chart'
									+ (pp.letter === '?' ? ' (no execution plan text was captured, so it has no shape letter)' : (pp.tag !== pp.letter ? ' (the same plan shape as [' + esc(pp.letter) + '], another plan id)' : '')) + '">'
								+ '<span class="tsq-ps-mark ' + pp.marker + '" style="background:' + pp.color + ';"></span>'
								+ '<b>[' + esc(pp.tag) + ']</b> <span class="tsq-mono">' + esc(pp.id) + '</span> '
								+ '<span style="color:var(--tsq-muted);">' + fmtCount(pp.obs.execs) + (pp.obs.pgSamples ? ' samples' + (pp.obs.execs > 0 ? ', avg ' + fmtDurationMs(avgMs) : '') + ' &middot; ' + esc(pp.obs.pgSource) : ' execs, avg ' + fmtDurationMs(avgMs)) + '</span>'
								+ '</span>';
						}).join('')
						+ (pgCloudMode && Array.isArray(seriesMap.avgElapsed) && seriesMap.avgElapsed.length
							? '<span class="tsq-ps-chip' + (state.psHidden.__pgavg ? ' off' : '') + '" data-ps-plan="__pgavg" title="The average elapsed time per execution of all executions (pg_stat_statements) per time bucket: the samples are only a few of them. Click to hide/show.">'
								+ '<span class="tsq-ps-mark" style="background:var(--tsq-muted);border-radius:0;height:3px;"></span> pg_stat_statements avg</span>'
							: '')
						+ '</div>'
					+   '<div class="tsq-ps-chart" id="' + uid + '_psChart"></div>'
					+   '<div id="' + uid + '_psTip" class="tsq-tl-tooltip"></div>'
					+   '<div class="tsq-ps-sel" id="' + uid + '_psSel"></div>')
					+ '</div>';
			} else if (pgCloudLoading) {
				planSamplesHtml = '<div class="tsq-ps" style="color:var(--tsq-muted);font-size:11.5px;"><i class="fa fa-spinner fa-spin"></i> Loading GCP Query Insights plan samples...</div>';
			} else if (detail || pgCloud) { // while the detail loads, its executions are not known yet: no reason line
				// No chart: a folded, greyed Plan Samples line that says why (the same place for every vendor and source)
				var psNoReason = '', psNoTitle = 'There is nothing to draw in the Plan Samples chart for this statement';
				if (pgCloud && pgCloud.available) {
					// GCP answered, but no chart: not found, no sample in the period, or all samples are one plan shape
					var pgFound = Array.isArray(pgCloud.cloudQueryIds) && pgCloud.cloudQueryIds.length > 0;
					psNoTitle  = 'Plan samples from GCP Cloud SQL Query Insights (it samples a few plans per minute for the whole instance, kept 30 days)';
					psNoReason = !pgFound
						? 'GCP Query Insights: this statement was not found in the period.'
						: 'GCP Query Insights: no plan samples of this statement in the period.';
				} else if (pgCloud && !pgCloud.available && pgCloud.reason && pgCloud.shown !== false && !/^No cloud plan source/.test(pgCloud.reason)) {
					psNoTitle  = 'Plan samples from GCP Cloud SQL Query Insights';
					psNoReason = 'GCP plan samples: ' + pgCloud.reason;
				} else if (obsPlans.length === 0) {
					var psSrcHasPlans = !!(state.data && Array.isArray(state.data.statements)
						&& state.data.statements.some(function (s) { return Array.isArray(s.plans) && s.plans.length > 0; }));
					psNoReason = psSrcHasPlans
						? 'No execution plan id was recorded for this statement.'
						: 'This source records no plan id per statement, so its plans can\'t be told apart.';
				} else if (obsPlans.length === 1) {
					psNoReason = 'Only 1 ' + (planLabel() === 'cached copies' ? 'cached copy' : 'plan') + ' in this window: the Avg Elapsed / CPU / LIO cards above show its trend.';
				} else {
					psNoReason = 'No time data was recorded for the ' + planLabel() + ' of this statement in this window.';
				}
				planSamplesHtml = '<div class="tsq-ps tsq-ps-empty" title="' + esc(psNoTitle) + '">'
					+ '<span class="tsq-ps-toggle"><i class="fa fa-caret-right"></i> Plan Samples</span> '
					+ '<span style="font-size:11.5px;">' + esc(psNoReason) + '</span>'
					+ '</div>';
			}

			// GCP has its own statement id ("Query ID" in the GCP Console), not the pg queryid: say which one was used
			if (pgCloud && pgCloud.available) {
				var pgIds = Array.isArray(pgCloud.cloudQueryIds) ? pgCloud.cloudQueryIds : [];
				planSamplesHtml += '<div class="tsq-ps-ids" style="color:var(--tsq-muted);font-size:11px;margin-top:2px;"'
					+ ' title="GCP Query Insights has its own Query ID (query_hash), not the queryid of pg_stat_statements. DbxTune finds it by the statement\'s SQL text.">'
					+ (pgIds.length
						? 'GCP Query ID' + (pgIds.length > 1 ? 's' : '') + ': <b>' + pgIds.map(esc).join('</b>, <b>') + '</b> (found by SQL text; pg queryid ' + esc(sel.statementId) + ')'
						: 'Looked up by SQL text: GCP has its own Query ID, not the pg queryid ' + esc(sel.statementId) + '.')
					+ '</div>';
			}

			var plansTableHtml = '';
			if (obsPlans.length > 1) {
				var anyObsMatched = canShowplanPage && obsPlans.some(function (p) { return matchStoredPlanIdx(p) >= 0; });
				plansTableHtml = ''
					+ '<div style="margin-top:8px;">'
					+   '<div style="font-weight:600;margin-bottom:4px;">'
					+     'Observed ' + esc(planLabel().charAt(0).toUpperCase() + planLabel().slice(1)) + ' in Window (' + obsPlans.length + ')'
					+     (sel.planRegressed ? ' <span class="tsq-badge tsq-badge-warn" title="Slowest plan average latency is at least 2x slower than fastest plan">Plan Regression Detected</span>' : '')
					+   '</div>'
					+   '<table class="tsq-table">'
					+     '<thead><tr><th>Plan ID</th><th style="text-align:right;"' + (pgCloudMode ? ' title="GCP Query Insights plan samples in the window"' : '') + '>' + (pgCloudMode ? 'Samples' : 'Execs') + '</th><th style="text-align:right;">Avg Elapsed</th><th style="text-align:right;">Avg LIO</th><th>First Seen</th><th>Last Seen</th>'
					+       (anyObsMatched ? '<th style="text-align:right;">Showplan</th>' : '') + '</tr></thead>'
					+     '<tbody>'
					+       obsPlans.map(function (p) {
								var avgL = p.pgSamples ? '-' : p.execs > 0 ? fmtCount(p.lio / p.execs) : fmtCount(p.lio);
								var mIdx = anyObsMatched ? matchStoredPlanIdx(p) : -1;
								var isSelPlan = psSel ? (String(p.planId) === psSelPlanId) : (storedPlans.length > 1 && mIdx === activePlanIdx);
								return '<tr class="tsq-tabular' + (isSelPlan ? ' tsq-row-selected' : '') + '">'
									+ '<td class="tsq-mono">' + esc(p.planId) + '</td>'
									+ '<td style="text-align:right;">' + fmtCount(p.execs) + '</td>'
									+ '<td style="text-align:right;font-weight:600;">' + fmtDurationMs(p.avgElapsedMs) + '</td>'
									+ '<td style="text-align:right;">' + avgL + '</td>'
									+ '<td class="tsq-mono">' + esc((p.firstSeen || '').slice(11)) + '</td>'
									+ '<td class="tsq-mono">' + esc((p.lastSeen || '').slice(11)) + '</td>'
									+ (anyObsMatched
										? '<td style="text-align:right;">'
											+ (mIdx >= 0
												? '<button type="button" class="tsq-btn tsq-btn-xs" data-open-plan-idx="' + mIdx + '" title="Open this specific execution plan in DbxCentral\'s graphical Showplan viewer (use Compare to see two plans side-by-side)"><i class="fa fa-sitemap"></i> View</button>'
												: '<span style="color:var(--tsq-muted);font-size:10.5px;" title="No execution plan text was captured for this plan">-</span>')
											+ '</td>'
										: '')
									+ '</tr>';
							}).join('')
					+     '</tbody>'
					+   '</table>'
					+ '</div>';
			}

			var isDetailLoading = Boolean(state.detailPromises[detailKey]) || (state.detailLoading && !detail);
			var isQueryStoreSrc = (vendorKey === 'sqlserver' && selectedSrc === 'querystore');
			var planActionsHtml = '';
			if (isDetailLoading && !detail) {
				planActionsHtml = '<span style="color:var(--tsq-muted);"><i class="fa fa-spinner fa-spin"></i> '
					+ (isQueryStoreSrc ? 'Loading Query Store plan...' : 'Checking MonDdlStorage...')
					+ '</span>';
			} else if (detail && detail.error) {
				var detErrMsg = detail.message || detail.error || 'Unknown error';
				planActionsHtml = '<span class="tsq-badge tsq-badge-warn" title="' + esc('Plan & DDL lookup failed: ' + detErrMsg) + '"><i class="fa fa-exclamation-triangle"></i> Plan lookup failed</span>'
					+ '<button type="button" id="' + uid + '_retryDetail" class="tsq-btn tsq-btn-xs" title="Retry fetching execution plan and table DDL"><i class="fa fa-refresh"></i> Retry</button>';
			} else if (storedPlans.length === 1 && canShowplanPage) {
				var sp0Src = (storedPlans[0] && storedPlans[0].source) ? (' from ' + storedPlans[0].source) : '';
				planActionsHtml = '<button type="button" id="' + uid + '_openPlan" class="tsq-btn" title="Open the captured execution plan' + esc(sp0Src) + ' in DbxCentral\'s graphical Showplan viewer"><i class="fa fa-sitemap"></i> View Execution Plan</button>';
				if (vendorKey === 'postgres' && storedPlans[0]) {
					var sp0 = storedPlans[0];
					planActionsHtml += ' <span style="color:var(--tsq-muted);font-size:11.5px;">'
						+ (sp0.pgLive
							? 'from ' + esc(planSourceName(sp0.source)) + ' (fetched now)'
							: 'from DDL Storage' + (sp0.sampleTime ? ' (stored ' + esc(String(sp0.sampleTime).slice(0, 16)) + ')' : '') + ', captured by ' + esc(planSourceName(sp0.source)))
						+ '</span>';
				}
			} else if (storedPlans.length > 1 && canShowplanPage) {
				var compareControlsHtml = '';
				if (planAnalysis && planAnalysis.validCount >= 2) {
					var vBadgeCls = planAnalysis.verdictLevel === 'warn' ? 'tsq-badge tsq-badge-warn' : 'tsq-badge';
					var vBadgeStyle = planAnalysis.verdictLevel === 'info' ? ' style="border-color:var(--tsq-accent,#0d6efd);color:var(--tsq-accent,#0d6efd);"' : '';
					compareControlsHtml = '<span class="' + vBadgeCls + '"' + vBadgeStyle + ' title="' + esc(planAnalysis.verdictTip || planAnalysis.verdictLabel) + '">'
						+ esc(planAnalysis.verdictLabel) + '</span>'
						+ '<button type="button" id="' + uid + '_comparePlans" class="tsq-btn" title="Compare two captured execution plans side-by-side (structure, timing/PreQueryTime, table/index access, operator tree, compile parameters, and LLM compare)"><i class="fa fa-columns"></i> Compare</button>';
				}
				planActionsHtml = '<select id="' + uid + '_planSel" class="tsq-select tsq-plan-select" title="Choose which captured execution plan to inspect (also switches inline SQL Param Values and LLM Advice to the selected plan)">'
					+ storedPlans.map(function (sp, idx) {
						return '<option value="' + idx + '"' + (idx === activePlanIdx ? ' selected' : '') + '>'
							+ esc(formatStoredPlanLabel(sp, idx, storedPlans.length)) + '</option>';
					}).join('')
					+ '</select>'
					+ '<button type="button" id="' + uid + '_openPlan" class="tsq-btn" title="Open the selected execution plan in DbxCentral\'s graphical Showplan viewer"><i class="fa fa-sitemap"></i> View Plan</button>'
					+ compareControlsHtml;
			} else if (detail && storedPlans.length === 0) {
				var noPlanTip = isQueryStoreSrc
					? 'No execution plan XML was stored in Query Store (or MonDdlStorage) for this statement in the selected window'
					: (vendorKey === 'ase' && selectedSrc === 'sqlcap')
						? 'No execution plan was found for this statement: no cached XML plan in MonDdlStorage, no SQL Capture plan text (monSysPlanText), and no sp_showplan/XML plan in Active Statements while it ran'
						: 'No execution plan was captured in MonDdlStorage for this statement during the recording';
				planActionsHtml = '<span class="tsq-badge" title="' + esc(noPlanTip) + '">No Stored Plan</span>';
			}

			// SQL Server: more plans observed than captured (e.g. a recompile inside a procedure keeps the plan_handle,
			// and only one plan XML per plan_handle is stored) -> say so, otherwise a missing Compare looks like a bug
			if (vendorKey === 'sqlserver' && canShowplanPage && storedPlans.length > 0 && obsPlans.length > 1) {
				var capturedObsCnt = obsPlans.filter(function (p) { return matchStoredPlanIdx(p) >= 0; }).length;
				if (capturedObsCnt < obsPlans.length) {
					var hasQsSrc = !isQueryStoreSrc && state.data && Array.isArray(state.data.availableSources)
						&& state.data.availableSources.some(function (s) { return s && s.id === 'querystore'; });
					var notCapTip = 'Only ' + capturedObsCnt + ' of the ' + obsPlans.length + ' plans seen in this window have a captured execution plan (XML), so not all of them can be viewed or compared.'
						+ ' The plan list comes from the counters (query_plan_hash); the plan XML is captured separately, only for the top statements at sample time,'
						+ ' and only one per plan_handle (a recompile inside a procedure keeps the plan_handle).'
						+ (hasQsSrc ? ' Query Store keeps every plan: switch Source to Query Store to view and compare them.' : '');
					planActionsHtml += '<span class="tsq-badge tsq-badge-warn" title="' + esc(notCapTip) + '">'
						+ capturedObsCnt + ' of ' + obsPlans.length + ' plans captured' + (hasQsSrc ? ' &middot; see Query Store' : '') + '</span>';
				}
			}

			var llmBtnsHtml = ''
				+ (state.llmEnabled
					? '<button type="button" id="' + uid + '_llmAdv" class="tsq-btn tsq-btn-primary" title="Ask an AI/LLM model for SQL indexing and query rewrite advice using the captured SQL, plan, DDL, and workload profile"><i class="fa fa-magic"></i> LLM Advice</button>'
					: '')
				+ (typeof dbxLlmAdvice !== 'undefined'
					? '<button type="button" id="' + uid + '_llmPrev" class="tsq-btn" title="Preview and copy the full optimization prompt (SQL + Plan + Table/Index DDL + Workload stats) to paste into any external AI chat"><i class="fa fa-file-text-o"></i> Prompt</button>'
					: '');

			box.innerHTML = ''
				+ '<div style="display:flex;flex-wrap:wrap;align-items:flex-start;justify-content:space-between;gap:8px;padding-bottom:8px;border-bottom:1px solid var(--tsq-border);">'
				+   '<div>'
				+     '<div class="tsq-mono tsq-name-wrap" style="font-weight:700;font-size:13.5px;" title="Statement identifier (' + esc(state.data ? state.data.idLabel : 'ID') + '): ' + esc(sel.statementId) + '">' + esc(shortObjName(sel.statementId)) + '</div>'
				+     '<div style="color:var(--tsq-muted);font-size:11.5px;">'
				+       (sel.dbname ? 'DB: <strong>' + esc(sel.dbname) + '</strong> &middot; ' : '')
				+       (sel.schemaOrUser ? 'User/Schema: <code>' + esc(sel.schemaOrUser) + '</code> &middot; ' : '')
				+       (sel.extras && sel.extras.objtype ? '<span title="Plan cache type (sys.dm_exec_cached_plans.objtype): Proc, Trigger, ... = a statement in that object. Prepared = parameterized: sp_executesql, a client prepared statement, a statement SQL Server parameterized itself, and dynamic SQL from a procedure (it can\'t be told apart). Adhoc = not parameterized">Type: <code>' + esc(sel.extras.objtype) + '</code></span> &middot; ' : '')
				+       'Seen: <span class="tsq-mono">' + esc((sel.firstSeen || '').slice(11)) + ' - ' + esc((sel.lastSeen || '').slice(11)) + '</span>'
				+     '</div>'
				+   '</div>'
				+   '<div class="tsq-ctrl-group">' + planActionsHtml + llmBtnsHtml
				+     (sel.firstSeen && sel.lastSeen ? '<a class="tsq-btn" target="_blank" rel="noopener" href="' + esc(graphsUrl(sel.firstSeen, sel.lastSeen)) + '" title="Open the graphs (graph.html) for when this statement ran (+/- 15 minutes, the period marked)"><i class="fa fa-line-chart"></i> Graphs</a>' : '')
				+   '</div>'
				+ '</div>'
				+ splitBarHtml
				+ (sel.cmp
					? '<div class="tsq-then-line" title="The same statement in the Compare period">Then (' + esc(state.data.compare.startTime.slice(5, 16)) + ' - ' + esc(state.data.compare.endTime.slice(11, 16)) + '): '
						+ fmtCount(sel.cmp.execs) + ' execs, avg ' + fmtDurationMs(sel.cmp.avgElapsedMs)
						+ (hasAngle('lio') ? ', ' + fmtCount(sel.cmp.avgLio) + ' ' + esc(getAngleLabel('lio')) + ' / exec' : '')
						+ (sel.deltaAvgX ? ' &middot; now <strong class="' + (Number(sel.deltaAvgX) >= 2 ? 'tsq-then-worse' : '') + '">' + Number(sel.deltaAvgX).toFixed(1) + 'x</strong> per exec' : '')
						+ (Number(sel.extraTimeMs) > 0 ? ', <strong>+' + fmtDurationMs(sel.extraTimeMs) + '</strong> extra time' : '')
						+ '</div>'
					: (state.data && state.data.compare && !sel.inFlight ? '<div class="tsq-then-line">Did not run in the Compare period.</div>' : ''))
				+ ((sel.planChanges || []).length
					? '<details class="tsq-then-line tsq-pc-list" id="' + uid + '_pcList"' + (planChangesOpen(sel.planChanges.length) ? ' open' : '') + '>'
						+ '<summary title="Click to show/hide the plan changes (remembered in this browser)"><i class="fa fa-random"></i> <strong>' + sel.planChanges.length + ' plan change' + (sel.planChanges.length === 1 ? '' : 's') + '</strong>'
						+ (function () {
							var slower = sel.planChanges.filter(function (c) { return c.slower; }).length;
							return slower ? ' (<span class="tsq-then-worse">' + slower + ' slower</span>)' : '';
						})()
						+ '</summary>'
						+ sel.planChanges.map(function (c) {
						return '<div><i class="fa fa-random"></i> ' + esc(fmtLocalTs(new Date(c.epochMs)).slice(5, 16)) + ': plan <code>' + esc(c.fromPlan) + '</code> \u2192 <code>' + esc(c.toPlan) + '</code>, avg '
							+ fmtDurationMs(c.avgBeforeMs) + ' \u2192 <strong class="' + (c.slower ? 'tsq-then-worse' : '') + '">' + fmtDurationMs(c.avgAfterMs) + '</strong> (' + fmtCount(c.execsAfter) + ' execs after)</div>';
					}).join('') + '</details>'
					: '')
				+ '<div class="tsq-kv-grid tsq-tabular" style="margin-top:8px;">'
				+   cardsHtml
				+   extrasHtml
				+ '</div>'
				+ waitStatsHtml
				+ planSamplesHtml
				+ plansTableHtml
				+ (Number(sel.variantCount) > 1
					? '<div class="tsq-variants-note" title="' + esc(literalSqlTip(sel, state.data && state.data.literalSqlMin)) + '"><i class="fa fa-clone"></i> '
						+ 'One of ' + (state.data && state.data.selectedSource === 'querystore' ? '' : 'at least ') + fmtCount(sel.variantCount)
						+ ' text variants of this query_hash' + (sel.literalSql ? ' (literal SQL)' : '') + ': the numbers are for all of them.'
						+ (Array.isArray(sel.queryIds) && sel.queryIds.length
							? ' <span class="tsq-mono">query_id ' + esc(sel.queryIds.slice(0, 10).join(', ')) + (Number(sel.variantCount) > 10 ? ' and ' + fmtCount(Number(sel.variantCount) - 10) + ' more' : '') + '</span>'
							: '')
						+ '</div>'
					: '')
				+ sqlBoxHtml('mainSql', 'SQL Text', sqlFmtObj, true, paramsInfo)
				+ sampleSqlSectionHtml()
				+ buildTableInfoSectionHtml(uid, detail, state.detailLoading && !detail);

			wireSqlBox('mainSql', sqlFmtObj, renderInspector);
			if (sampleSqlFmt) wireSqlBox('sampleSql', sampleSqlFmt, renderInspector);
			wireSampleSql();
			wireTableInfo(detail);
			initInspectorSparklines(sel, detail);
			var pcList = el('pcList');
			// remember the user's click only: 'toggle' also fires when a list is rendered open (few changes), that is not a choice
			if (pcList) pcList.querySelector('summary').addEventListener('click', function () { state.planChangesOpen = pcList.open ? '0' : '1'; savePref('tsq.planChangesOpen', state.planChangesOpen); });
			if (psShow) wirePlanSamples();
			else if (state.psResizeObs) { state.psResizeObs.disconnect(); state.psResizeObs = null; }

			/** The Plan Samples chart: inline SVG sized to the Inspector width (redrawn when it changes), hover tooltip, click = select that plan */
			function wirePlanSamples() {
				box.querySelectorAll('[data-ps-toggle]').forEach(function (b) {
					b.addEventListener('click', function () {
						if (psGcp1) { state.psOpenGcp1 = !state.psOpenGcp1; savePref('tsq.ps.openGcp1', state.psOpenGcp1 ? '1' : '0'); }
						else        { state.psOpen     = !state.psOpen;     savePref('tsq.ps.open',     state.psOpen     ? '1' : '0'); }
						renderInspector();
					});
				});
				var host = el('psChart'), tip = el('psTip'), selBox = el('psSel');
				if (!host) return; // collapsed
				var tl       = (state.data && Array.isArray(state.data.timeline)) ? state.data.timeline : [];
				var bucketMs = ((state.data && Number(state.data.bucketSec)) || 300) * 1000;
				var noPlan   = { id: '', letter: '?', tag: '?', color: 'var(--tsq-muted)', marker: 'circle', sIdx: -1, obs: null };
				var byId = {};
				psPlans.forEach(function (pp) { byId[pp.id] = pp; });

				var pts = [];
				if (psExecMode) {
					psExecs.forEach(function (e) {
						pts.push({ t: Number(e[0]), pp: byId[String(e[4])] || noPlan, execs: 1, avg: Number(e[1]) || 0, cpu: Number(e[2]) || 0, lio: Number(e[3]) || 0, trace: e[5] || '', cloudQid: e[6] || '' });
					});
				} else {
					psPlans.forEach(function (pp) {
						(pp.obs.series || []).forEach(function (s) {
							var b = tl[s[0]], ex = Number(s[1]) || 0;
							if (!b || ex <= 0) return;
							pts.push({ t: Number(b.epochMs) + bucketMs / 2, bStart: Number(b.epochMs), pp: pp, execs: ex,
								avg: (Number(s[2]) || 0) / ex, cpu: (Number(s[3]) || 0) / ex, lio: (Number(s[4]) || 0) / ex });
						});
					});
				}
				function val(p)    { return psMetric === 'cpu' ? p.cpu : psMetric === 'lio' ? p.lio : psMetric === 'execs' ? p.execs : p.avg; }
				function fmtVal(v) { return (psMetric === 'avg' || psMetric === 'cpu') ? fmtDurationMs(v) : fmtCount(v); }
				function isHidden(p) { return !!state.psHidden[p.pp.id]; }
				function hhmm(ms)  { var d = new Date(ms); return pad2(d.getHours()) + ':' + pad2(d.getMinutes()); }

				var selIdx = -1;
				if (psSel) pts.forEach(function (p, i) { if (p.pp.id === psSel.planId && (psSel.trace ? p.trace === psSel.trace : Math.abs(p.t - psSel.t) < 1000)) selIdx = i; });

				// x axis: the time the statement ran (+ a bucket or 5% on each side), not the whole window: a statement that
				// ran for 10 minutes of a day would be one pile of dots
				var winT0 = tl.length ? Number(tl[0].epochMs) : -Infinity, winT1 = tl.length ? Number(tl[tl.length - 1].epochMs) + bucketMs : Infinity;
				var t0 = Infinity, t1 = -Infinity;
				pts.forEach(function (p) { if (p.t < t0) t0 = p.t; if (p.t > t1) t1 = p.t; });
				(Array.isArray(sel.planChanges) ? sel.planChanges : []).forEach(function (c) { var ct = Number(c.epochMs); if (ct < t0) t0 = ct; if (ct > t1) t1 = ct; });
				if (!isFinite(t0)) { t0 = winT0; t1 = winT1; }
				var xPad = Math.max(psExecMode ? 60000 : bucketMs, (t1 - t0) * 0.05);
				t0 = Math.max(winT0, t0 - xPad);
				t1 = Math.min(winT1, t1 + xPad);
				if (!(t1 > t0)) { t0 -= 60000; t1 += 60000; }

				var lastW = -1;
				function draw() {
					var W = Math.max(320, Math.floor(host.clientWidth || 600));
					if (W === lastW) return;
					lastW = W;
					var H = 165, L = 60, R = 12, T = 18, B = 22, plotH = H - T - B;
					var vis = pts.filter(function (p) { return !isHidden(p); });
					var vals = vis.map(val).filter(function (v) { return v > 0; });
					// Postgres on GCP: the pg_stat_statements average per bucket (all executions) as a grey line behind the samples
					var avgLine = [];
					if (pgCloudMode && !state.psHidden.__pgavg && Array.isArray(seriesMap.avgElapsed)) {
						seriesMap.avgElapsed.forEach(function (v, bi) {
							var b = tl[bi], t = b ? Number(b.epochMs) + bucketMs / 2 : NaN, n = Number(v) || 0;
							if (b && n > 0 && t >= t0 && t <= t1) avgLine.push([t, n]);
						});
						avgLine.forEach(function (q) { vals.push(q[1]); });
					}
					var maxV = vals.length ? Math.max.apply(null, vals) : 1;
					var minV = vals.length ? Math.min.apply(null, vals) : 1;
					var lo, hi;
					if (state.psLog) { lo = Math.pow(10, Math.floor(Math.log10(minV))); hi = Math.pow(10, Math.ceil(Math.log10(maxV * 1.05))); if (hi <= lo) hi = lo * 10; }
					else             { lo = 0; hi = maxV * 1.12; }
					function x(t) { return L + (t - t0) / (t1 - t0) * (W - L - R); }
					function y(v) {
						if (state.psLog) return T + (1 - (Math.log10(Math.max(v, lo)) - Math.log10(lo)) / (Math.log10(hi) - Math.log10(lo))) * plotH;
						return T + (1 - v / hi) * plotH;
					}
					var s = '<svg width="' + W + '" height="' + H + '" viewBox="0 0 ' + W + ' ' + H + '" role="img" aria-label="Plan samples: ' + esc(psMetrics.filter(function (m) { return m[0] === psMetric; })[0][2]) + ' over time, per plan">';
					// y grid + labels
					var ticks = [];
					if (state.psLog) { for (var v = lo; v <= hi * 1.0001; v *= 10) ticks.push(v); }
					else             { for (var k = 0; k <= 4; k++) ticks.push(hi / 1.12 * k / 4); }
					ticks.forEach(function (v) {
						s += '<line x1="' + L + '" x2="' + (W - R) + '" y1="' + y(v).toFixed(1) + '" y2="' + y(v).toFixed(1) + '" stroke="var(--tsq-border)" stroke-opacity=".6"/>'
							+ '<text x="' + (L - 6) + '" y="' + (y(v) + 4).toFixed(1) + '" text-anchor="end" font-size="10.5" fill="var(--tsq-muted)">' + esc(fmtVal(v)) + '</text>';
					});
					// x ticks: a "round" step giving roughly one label per 90px
					var stepMin = [1, 2, 5, 10, 15, 30, 60, 120, 180, 360, 720, 1440].filter(function (m) { return (t1 - t0) / (m * 60000) <= (W - L - R) / 90; })[0] || 1440;
					var stepMs = stepMin * 60000, tzOff = new Date(t0).getTimezoneOffset() * 60000;
					for (var tt = Math.ceil((t0 - tzOff) / stepMs) * stepMs + tzOff; tt <= t1; tt += stepMs) {
						var d = new Date(tt);
						var lbl = (stepMin >= 1440 || (d.getHours() === 0 && d.getMinutes() === 0 && (t1 - t0) > 86400000)) ? (pad2(d.getMonth() + 1) + '-' + pad2(d.getDate())) : hhmm(tt);
						s += '<line x1="' + x(tt).toFixed(1) + '" x2="' + x(tt).toFixed(1) + '" y1="' + (H - B) + '" y2="' + (H - B + 4) + '" stroke="var(--tsq-border)"/>'
							+ '<text x="' + x(tt).toFixed(1) + '" y="' + (H - 6) + '" text-anchor="middle" font-size="10.5" fill="var(--tsq-muted)">' + lbl + '</text>';
					}
					s += '<line x1="' + L + '" x2="' + (W - R) + '" y1="' + (H - B) + '" y2="' + (H - B) + '" stroke="var(--tsq-border)"/>';
					if (avgLine.length) {
						s += '<polyline fill="none" stroke="var(--tsq-muted)" stroke-opacity=".7" stroke-width="1.6" points="'
							+ avgLine.map(function (q) { return x(q[0]).toFixed(1) + ',' + y(q[1]).toFixed(1); }).join(' ') + '"><title>pg_stat_statements avg elapsed per execution (all executions, per bucket)</title></polyline>';
					}
					// plan changes (as on the timeline): red = the new plan is slower
					(Array.isArray(sel.planChanges) ? sel.planChanges : []).forEach(function (c, ci) {
						var cx = x(Number(c.epochMs));
						if (!(cx >= L && cx <= W - R)) return;
						var col = c.slower ? 'var(--tsq-err-fg)' : 'var(--tsq-muted)';
						var fromL = (byId[String(c.fromPlan)] || noPlan).tag, toL = (byId[String(c.toPlan)] || noPlan).tag;
						var right = cx < W - 170;
						var cText = fromL + '→' + toL + ' ' + fmtDurationMs(c.avgBeforeMs) + ' → ' + fmtDurationMs(c.avgAfterMs);
						// the label only for the changes of the selected plan (with many changes all labels overlap); hover shows it for all
						var labelIt = !!psSelPlanId && (String(c.fromPlan) === psSelPlanId || String(c.toPlan) === psSelPlanId);
						s += '<line x1="' + cx.toFixed(1) + '" x2="' + cx.toFixed(1) + '" y1="' + T + '" y2="' + (H - B) + '" stroke="' + col + '" stroke-dasharray="4 3" stroke-width="1.4"/>'
							+ '<line x1="' + cx.toFixed(1) + '" x2="' + cx.toFixed(1) + '" y1="' + T + '" y2="' + (H - B) + '" stroke="transparent" stroke-width="7"><title>'
							+ esc('Plan change ' + fmtLocalTs(new Date(Number(c.epochMs))).slice(11, 16) + ': ' + cText) + '</title></line>'
							+ (labelIt ? '<text x="' + (cx + (right ? 4 : -4)).toFixed(1) + '" y="' + (T - 5 + (ci % 2) * 11) + '" text-anchor="' + (right ? 'start' : 'end') + '" font-size="10.5" fill="' + col + '">' + esc(cText) + '</text>' : '');
					});
					// the clicked dot's time
					if (selIdx >= 0 && !isHidden(pts[selIdx]))
						s += '<line x1="' + x(pts[selIdx].t).toFixed(1) + '" x2="' + x(pts[selIdx].t).toFixed(1) + '" y1="' + T + '" y2="' + (H - B) + '" stroke="var(--tsq-sel)" stroke-dasharray="2 3"/>';
					// dots: the selected plan last (on top) and stronger
					var maxEx = Math.max.apply(null, pts.map(function (p) { return p.execs; }).concat([1]));
					var order = pts.map(function (p, i) { return i; }).filter(function (i) { return !isHidden(pts[i]); });
					order.sort(function (a, b) { return (pts[a].pp.id === psSelPlanId ? 1 : 0) - (pts[b].pp.id === psSelPlanId ? 1 : 0); });
					order.forEach(function (i) {
						var p = pts[i], pp = p.pp, cx = x(p.t), cy = y(val(p));
						var r = psExecMode ? 3.5 : (state.psSize ? 3 + 6 * Math.sqrt(p.execs / maxEx) : 4.5);
						var strong = !psSelPlanId || pp.id === psSelPlanId;
						var attrs = ' class="tsq-ps-pt" data-i="' + i + '" fill="' + pp.color + '" fill-opacity="' + (strong ? '.6' : '.25') + '" stroke="' + pp.color + '" stroke-opacity="' + (strong ? '1' : '.45') + '" stroke-width="1.2"';
						if (pp.marker === 'square')
							s += '<rect' + attrs + ' x="' + (cx - r * 0.9).toFixed(1) + '" y="' + (cy - r * 0.9).toFixed(1) + '" width="' + (1.8 * r).toFixed(1) + '" height="' + (1.8 * r).toFixed(1) + '"/>';
						else if (pp.marker === 'diamond')
							s += '<polygon' + attrs + ' points="' + [[cx, cy - r * 1.25], [cx + r * 1.25, cy], [cx, cy + r * 1.25], [cx - r * 1.25, cy]].map(function (q) { return q[0].toFixed(1) + ',' + q[1].toFixed(1); }).join(' ') + '"/>';
						else if (pp.marker === 'triangle')
							s += '<polygon' + attrs + ' points="' + [[cx, cy - r * 1.3], [cx + r * 1.2, cy + r * 0.9], [cx - r * 1.2, cy + r * 0.9]].map(function (q) { return q[0].toFixed(1) + ',' + q[1].toFixed(1); }).join(' ') + '"/>';
						else
							s += '<circle' + attrs + ' cx="' + cx.toFixed(1) + '" cy="' + cy.toFixed(1) + '" r="' + r.toFixed(1) + '"/>';
						if (i === selIdx)
							s += '<circle cx="' + cx.toFixed(1) + '" cy="' + cy.toFixed(1) + '" r="' + (r + 4.5).toFixed(1) + '" fill="none" stroke="var(--tsq-sel)" stroke-width="2.2" pointer-events="none"/>';
					});
					if (!vis.length)
						s += '<text x="' + ((L + W - R) / 2) + '" y="' + (T + plotH / 2) + '" text-anchor="middle" font-size="12" fill="var(--tsq-muted)">All plans are hidden: click a plan above to show it</text>';
					host.innerHTML = s + '</svg>';
				}

				function pointText(p) {
					var pp = p.pp;
					return '<div style="font-weight:700;color:#ffd700;margin-bottom:3px;">[' + esc(pp.tag) + '] ' + esc(pp.id || 'no plan id recorded') + '</div>'
						+ (pgCloudMode
							? 'GCP sample at ' + esc(fmtLocalTs(new Date(p.t)).slice(11, 19)) + '<br>Elapsed ' + fmtDurationMs(p.avg)
						: psExecMode
							? 'Execution at ' + esc(fmtLocalTs(new Date(p.t)).slice(11, 19)) + '<br>Elapsed ' + fmtDurationMs(p.avg) + ' &middot; CPU ' + fmtDurationMs(p.cpu) + ' &middot; LIO ' + fmtCount(p.lio)
							: esc(hhmm(p.bStart)) + ' - ' + esc(hhmm(p.bStart + bucketMs)) + '<br>' + fmtCount(p.execs) + ' execs &middot; avg ' + fmtDurationMs(p.avg)
								+ ' &middot; CPU ' + fmtDurationMs(p.cpu) + ' &middot; LIO ' + fmtCount(p.lio))
						+ (pp.id ? '<br><i style="opacity:.8;">' + (pgCloudMode && p.trace ? 'click to see the plan of this sample' : 'click to select this plan') + '</i>' : '');
				}
				host.addEventListener('mousemove', function (ev) {
					var t = ev.target.closest ? ev.target.closest('.tsq-ps-pt') : null;
					if (!t || !tip) { if (tip) tip.style.display = 'none'; return; }
					var wrap = host.parentNode.getBoundingClientRect();
					tip.innerHTML = pointText(pts[Number(t.getAttribute('data-i'))]);
					tip.style.display = 'block';
					var left = ev.clientX - wrap.left + 14;
					if (left + tip.offsetWidth > wrap.width) left = Math.max(0, ev.clientX - wrap.left - tip.offsetWidth - 14);
					tip.style.left = left + 'px';
					tip.style.top  = (ev.clientY - wrap.top + 14) + 'px';
				});
				host.addEventListener('mouseleave', function () { if (tip) tip.style.display = 'none'; });
				host.addEventListener('click', function (ev) {
					var t = ev.target.closest ? ev.target.closest('.tsq-ps-pt') : null;
					if (!t) return;
					var p = pts[Number(t.getAttribute('data-i'))];
					if (!p || !p.pp.id) return;
					state.planSampleSel[detailKey] = { planId: p.pp.id, t: p.t, trace: p.trace || '' };
					if (p.pp.sIdx >= 0) state.selectedPlanIdx[detailKey] = p.pp.sIdx;
					renderInspector();
				});

				// the selected dot: its values + View Plan / Compare (the pair preselected) / Graphs at that time
				if (selBox) {
					if (!psSel) {
						selBox.innerHTML = '<span style="color:var(--tsq-muted);">' + (pgCloudMode
							? 'Click a dot to see the plan of that GCP sample (its own actual times and rows, as GCP Query Insights shows it).'
							: 'Click a dot to select that plan (plan list, Observed Plans, Param Values and LLM Advice follow). Dashed line = plan change.') + '</span>';
					} else {
						var sp = selIdx >= 0 ? pts[selIdx] : null;
						var spp = byId[psSel.planId] || noPlan;
						var other = psPlans.filter(function (q) { return q.sIdx >= 0 && q.id !== spp.id && q.letter !== spp.letter; })[0]
							|| psPlans.filter(function (q) { return q.sIdx >= 0 && q.id !== spp.id; })[0];
						var canCmp = planAnalysis && planAnalysis.validCount >= 2 && spp.sIdx >= 0 && other && typeof window.DbxPlanCompare !== 'undefined';
						var gStart = sp ? (psExecMode ? sp.t - 60000 : sp.bStart) : 0, gEnd = sp ? (psExecMode ? sp.t + 60000 : sp.bStart + bucketMs) : 0;
						// Postgres on GCP: the clicked sample's own plan (actual times and rows of that execution), as GCP Query Insights shows it
						var gcpTrace = pgCloudMode && sp && sp.trace ? sp.trace : '';
						var gcpSample = gcpTrace ? state.cloudSampleCache[gcpTrace] : null;
						if (gcpTrace && !gcpSample) {
							state.cloudSampleCache[gcpTrace] = gcpSample = { loading: true };
							fetchCloudSample(sel, gcpTrace);
						}
						selBox.innerHTML = ''
							+ '<div class="tsq-ps-sel-head">'
							+   '<div><b style="color:' + spp.color + ';">[' + esc(spp.tag) + ']</b> <span class="tsq-mono">' + esc(spp.id) + '</span>'
							+     (sp ? ' &middot; ' + (psExecMode ? (pgCloudMode ? 'GCP sample at <b>' : 'execution at <b>') + esc(fmtLocalTs(new Date(sp.t)).slice(11, 19)) + '</b>' : 'bucket <b>' + esc(hhmm(sp.bStart)) + ' - ' + esc(hhmm(sp.bStart + bucketMs)) + '</b>') : '')
							+     (sp ? ': ' + (psExecMode ? 'elapsed ' : fmtCount(sp.execs) + ' execs, avg ') + fmtDurationMs(sp.avg) + (pgCloudMode ? '' : ', CPU ' + fmtDurationMs(sp.cpu) + ', LIO ' + fmtCount(sp.lio)) : '')
							+   '</div>'
							+   '<div class="tsq-ctrl-group">'
							+     (gcpTrace
									? (gcpSample.loading ? '<span style="color:var(--tsq-muted);"><i class="fa fa-spinner fa-spin"></i> Loading the sample plan...</span>'
										: gcpSample.available ? '<button type="button" class="tsq-btn tsq-btn-xs" data-ps-act="sample" title="Open the plan of this GCP sample (its own actual times and rows) in the graphical Showplan viewer"><i class="fa fa-sitemap"></i> View Sample Plan</button>'
										: '<span class="tsq-badge" title="' + esc(gcpSample.reason || '') + '">No Sample Plan</span>')
									: '')
							+     (gcpTrace ? '' : spp.sIdx >= 0 && canShowplanPage ? '<button type="button" class="tsq-btn tsq-btn-xs" data-ps-act="view" title="Open this plan in the graphical Showplan viewer"><i class="fa fa-sitemap"></i> View Plan</button>' : '<span class="tsq-badge" title="No execution plan text was captured for this plan">No Stored Plan</span>')
							+     (canCmp ? '<button type="button" class="tsq-btn tsq-btn-xs" data-ps-act="cmp" title="Compare this plan with another captured plan side-by-side"><i class="fa fa-columns"></i> Compare [' + esc(spp.tag) + '] with [' + esc(other.tag) + ']</button>' : '')
							+     (sp ? '<a class="tsq-btn tsq-btn-xs" target="_blank" rel="noopener" href="' + esc(graphsUrl(fmtLocalTs(new Date(gStart)), fmtLocalTs(new Date(gEnd)))) + '" title="Open the graphs (graph.html) around this time (+/- 15 minutes, the period marked)"><i class="fa fa-line-chart"></i> Graphs at ' + esc(hhmm(sp.t)) + '</a>' : '')
							+     '<button type="button" class="tsq-btn tsq-btn-xs" data-ps-act="clear" title="Clear the selected dot">&times; Clear</button>'
							+   '</div>'
							+ '</div>'
							+ (gcpTrace
								? '<div style="color:var(--tsq-muted);font-size:11.5px;margin-top:3px;">GCP Query ID <span class="tsq-mono">' + esc(sp.cloudQid || gcpSample.cloudQueryId || '') + '</span>'
									+ ' &middot; trace <span class="tsq-mono">' + esc(gcpTrace) + '</span>'
									+ ' <button type="button" class="tsq-btn tsq-btn-xs" data-ps-act="copytrace" title="Copy the trace id (to find this sample in the GCP Console: Query Insights or Trace Explorer)"><i class="fa fa-copy"></i></button></div>'
								: '');
						selBox.querySelectorAll('[data-ps-act]').forEach(function (b) {
							b.addEventListener('click', function () {
								var act = b.getAttribute('data-ps-act');
								if (act === 'view')  openStoredPlanAt(spp.sIdx);
								if (act === 'sample' && gcpSample && gcpSample.planText)
									openStoredPlanAt(-1, { planId: spp.id, planText: gcpSample.planText });
								if (act === 'copytrace' && navigator.clipboard) navigator.clipboard.writeText(gcpTrace);
								if (act === 'cmp')   openPlanCompare([spp.sIdx, other.sIdx]);
								if (act === 'clear') { delete state.planSampleSel[detailKey]; renderInspector(); }
							});
						});
					}
				}

				// the controls above the chart (remembered in this browser)
				box.querySelectorAll('[data-ps-mode]').forEach(function (b) {
					b.addEventListener('click', function () { state.psMode = b.getAttribute('data-ps-mode'); savePref('tsq.ps.mode', state.psMode); delete state.planSampleSel[detailKey]; renderInspector(); });
				});
				box.querySelectorAll('[data-ps-metric]').forEach(function (b) {
					b.addEventListener('click', function () { state.psMetric = b.getAttribute('data-ps-metric'); savePref('tsq.ps.metric', state.psMetric); renderInspector(); });
				});
				box.querySelectorAll('[data-ps-opt]').forEach(function (cb) {
					cb.addEventListener('change', function () { var k = cb.getAttribute('data-ps-opt'); state[k] = cb.checked; savePref('tsq.ps.' + k, cb.checked ? '1' : '0'); renderInspector(); });
				});
				box.querySelectorAll('[data-ps-plan]').forEach(function (c) {
					c.addEventListener('click', function () { var id = c.getAttribute('data-ps-plan'); state.psHidden[id] = !state.psHidden[id]; renderInspector(); });
				});

				draw();
				if (state.psResizeObs) state.psResizeObs.disconnect();
				if (typeof ResizeObserver !== 'undefined') {
					state.psResizeObs = new ResizeObserver(function () { if (host.isConnected) draw(); });
					state.psResizeObs.observe(host);
				}
			}

			function currentViewContext() {
				var idx = rows.indexOf(sel);
				var aggLabels = { total: 'Total', avg: 'Avg / Exec', share: '% Share' };
				return {
					rankPos:           idx >= 0 ? (idx + 1) : 0,
					totalRows:         rows.length,
					rankAngleLabel:    getAngleLabel(state.rankBy),
					aggModeLabel:      aggLabels[state.aggMode] || state.aggMode,
					filterDesc:     filterChips().map(function (c) { return c.label; }).join('; '),
					waitOverrides:  state.waitOverrides,
					cpuCount:       serverLoadCores()
				};
			}

			function resolveSampleTime() {
				if (!state.data) return '';
				return state.data.coverageEndTime || state.data.endTime || '';
			}

			/** @param plan optional: open this plan ({ planId, planText }) instead of storedPlans[pIdx] (a GCP sample's own plan) */
			function openStoredPlanAt(pIdx, plan) {
				if (!plan && !storedPlans.length) return;
				var idx = (typeof pIdx === 'number' && pIdx >= 0 && pIdx < storedPlans.length) ? pIdx : 0;
				var sp  = plan || storedPlans[idx];
				var detForPlan = (detail && sp && Array.isArray(sp.planParams) && sp.planParams.length > 0)
					? Object.assign({}, detail, { planParams: sp.planParams })
					: detail;
				var wlObj = buildWorkloadDataObject(state.data || {}, sel, currentViewContext(), detForPlan);
				var dbmsVer = (detail && detail.dbmsVersion) || (state.data && state.data.dbmsVersion) || '';

				// graph.html has the Showplan dialogs (dbxShowplan.js): open it there, like Active Statements does.
				// MySQL / Db2 (no dialog) and the stand-alone top-sql.html: the viewer in a new tab.
				var dlgFn = {
					sqlserver: window.showSqlServerShowplanDialog,
					ase:       window.showAseShowplanDialog,
					oracle:    window.showOracleShowplanDialog,
					postgres:  window.showPostgresShowplanDialog
				}[vendorKey];
				if (typeof dlgFn === 'function') {
					var dlgLabel = 'Top SQL Explorer — ' + (sel.statementId || '');
					var dlgMeta  = {
						srv:            state.srv,
						dbname:         sel.dbname || '',
						ts:             resolveSampleTime(),
						dbVendor:       state.data ? state.data.dbVendor : '',
						dbmsVersion:    dbmsVer,
						workloadData:   wlObj ? JSON.stringify(wlObj) : '',
						selectedPlanId: (sp && sp.planId) ? String(sp.planId) : ''
					};
					if (vendorKey === 'ase')
						dlgFn(sp.planText, sel.sqlText || '', null, dlgLabel, dlgMeta); // isXml null: detected from the text
					else
						dlgFn(sp.planText, sel.sqlText || '', dlgLabel, dlgMeta);
					return;
				}

				postToShowplan(
					vendorKey,
					sp.planText,
					sel.sqlText || '',
					state.data ? state.data.dbVendor : '',
					state.srv,
					sel.dbname || '',
					{
						workloadData:   wlObj ? JSON.stringify(wlObj) : '',
						dbmsVersion:    dbmsVer,
						ts:             resolveSampleTime(),
						selectedPlanId: (sp && sp.planId) ? String(sp.planId) : ''
					}
				);
			}

			// Wire generic Wait Statistics per-row checkboxes, master toggle, and Reset defaults
			var wireRawWaits = (Array.isArray(sel.waitStats) && sel.waitStats.length > 0)
				? sel.waitStats
				: ((detail && Array.isArray(detail.waitStats) && detail.waitStats.length > 0) ? detail.waitStats : []);
			if (wireRawWaits.length > 0) {
				ensureTableInfoHoverTip(); // the wait name tooltips
				var wireWaitView = computeWaitStatsView(wireRawWaits, vendorKey, state.waitOverrides);
				var waitRowByKey = {};
				wireWaitView.rows.forEach(function (wr) { waitRowByKey[wr.waitKey] = wr; });

				var waitAllChk = el('waitAll');
				if (waitAllChk) {
					waitAllChk.indeterminate = (wireWaitView.includedCount > 0 && wireWaitView.excludedCount > 0);
					waitAllChk.addEventListener('change', function () {
						var targetChecked = !!waitAllChk.checked;
						wireWaitView.rows.forEach(function (wr) {
							applyWaitOverride(state.waitOverrides, vendorKey, wr.waitKey, targetChecked, wr.defaultIncluded);
						});
						saveWaitOverrides(state.waitOverrides);
						renderInspector();
					});
				}

				box.querySelectorAll('.tsq-wait-chk[data-wkey]').forEach(function (chk) {
					chk.addEventListener('change', function () {
						var wk = chk.getAttribute('data-wkey');
						var wr = waitRowByKey[wk];
						if (!wr) return;
						applyWaitOverride(state.waitOverrides, vendorKey, wk, !!chk.checked, wr.defaultIncluded);
						saveWaitOverrides(state.waitOverrides);
						renderInspector();
					});
				});

				var waitResetBtn = el('waitReset');
				if (waitResetBtn) {
					waitResetBtn.addEventListener('click', function () {
						var vk = String(vendorKey || '').toLowerCase();
						if (vk && state.waitOverrides[vk]) {
							delete state.waitOverrides[vk];
						}
						saveWaitOverrides(state.waitOverrides);
						renderInspector();
					});
				}
			}

			var retryDetBtn = el('retryDetail');
			if (retryDetBtn) {
				retryDetBtn.addEventListener('click', function () {
					delete state.detailCache[detailKey];
					delete state.detailAttempted[detailKey];
					delete state.planAnalysisCache[detailKey];
					fetchDetail(sel, detailKey);
					renderInspector();
				});
			}

			var planSel = el('planSel');
			if (planSel) {
				planSel.addEventListener('change', function () {
					state.selectedPlanIdx[detailKey] = Number(planSel.value) || 0;
					delete state.planSampleSel[detailKey]; // the Plan Samples chart follows the list
					renderInspector();
				});
			}

			var openPlanBtn = el('openPlan');
			if (openPlanBtn && storedPlans.length > 0) {
				openPlanBtn.addEventListener('click', function () {
					openStoredPlanAt(activePlanIdx);
				});
			}

			/** Plan Compare dialog; initialPair = the two stored plan indexes to show first (else its own default) */
			function openPlanCompare(initialPair) {
					window.DbxPlanCompare.openModal({
						initialPair:     initialPair,
						vendor:          vendorKey,
						analysis:        planAnalysis,
						title:           'Compare Execution Plans \u2014 ' + (sel.statementId || ''),
						subtitle:        [state.srv, sel.dbname].filter(Boolean).join(' / '),
						sqlText:         sel.sqlText || sel.sqlTextPreview || '',
						srv:             state.srv,
						dbname:          sel.dbname || '',
						dbVendor:        state.data ? state.data.dbVendor : '',
						dbmsVersion:     (detail && detail.dbmsVersion) || (state.data && state.data.dbmsVersion) || '',
						sampleTime:      resolveSampleTime(),
						ddlContext:      (detail && detail.ddlContext) ? detail.ddlContext : undefined,
						workloadData:    buildWorkloadDataObject(state.data || {}, sel, currentViewContext(), activeDetail),
						workloadProfile: buildWorkloadProfileText(state.data || {}, sel, currentViewContext(), activeDetail),
						origin:          'Top SQL Explorer',
						llmEnabled:      state.llmEnabled
					});
			}
			var comparePlansBtn = el('comparePlans');
			if (comparePlansBtn && planAnalysis && planAnalysis.validCount >= 2 && typeof window.DbxPlanCompare !== 'undefined') {
				comparePlansBtn.addEventListener('click', function () { openPlanCompare(undefined); });
			}

			box.querySelectorAll('button[data-open-plan-idx]').forEach(function (btn) {
				btn.addEventListener('click', function () {
					var idx = Number(btn.getAttribute('data-open-plan-idx'));
					if (!isNaN(idx) && idx >= 0 && idx < storedPlans.length) {
						state.selectedPlanIdx[detailKey] = idx;
						delete state.planSampleSel[detailKey];
						openStoredPlanAt(idx);
					}
				});
			});

			function launchLlm(isPreview) {
				openLlmAdvice(sel, detailKey, activeDetail, {
					planIdx:         activePlanIdx,
					workloadData:    buildWorkloadDataObject(state.data || {}, sel, currentViewContext(), activeDetail),
					workloadProfile: buildWorkloadProfileText(state.data || {}, sel, currentViewContext(), activeDetail),
					dbVendor:        state.data ? state.data.dbVendor : '',
					dbmsVersion:     state.data ? state.data.dbmsVersion : '',
					sampleTime:      resolveSampleTime(),
					origin:          'Top SQL Explorer'
				}, isPreview);
			}

			var advBtn  = el('llmAdv');
			var prevBtn = el('llmPrev');
			if (advBtn)  advBtn.addEventListener('click',  function () { launchLlm(false); });
			if (prevBtn) prevBtn.addEventListener('click', function () { launchLlm(true);  });
		}

		function buildTableInfoSectionHtml(prefixUid, detail, isLoading) {
			if (isLoading) {
				return '<details class="tsq-ti-details"' + (state.tableInfoOpen ? ' open' : '') + '>'
					+ '<summary class="tsq-ti-summary" title="Table, index, rowcount, size, and statistics captured in MonDdlStorage">'
					+   '<i class="fa fa-table" style="color:var(--tsq-muted);"></i> Table Information '
					+   '<span style="font-weight:400;color:var(--tsq-muted);"><i class="fa fa-spinner fa-spin"></i> loading...</span>'
					+ '</summary>'
					+ '<div class="tsq-ti-body" style="color:var(--tsq-muted);">Loading table, index, and statistics information from DDL Storage...</div>'
					+ '</details>';
			}

			var hasError      = !!(detail && detail.error);
			var parsedTables  = (detail && Array.isArray(detail.parsedTables)) ? detail.parsedTables : [];
			var storedTables  = (detail && Array.isArray(detail.tables))       ? detail.tables       : [];
			var tableInfoHtml = (detail && detail.tableInfoHtml) ? String(detail.tableInfoHtml) : '';
			var ddlContext    = (detail && detail.ddlContext)    ? String(detail.ddlContext)    : '';
			var hasInfo       = !!(tableInfoHtml || ddlContext);

			var badgeText = hasError
				? 'lookup failed'
				: (hasInfo
					? ((storedTables.length || parsedTables.length) + ' table' + ((storedTables.length || parsedTables.length) === 1 ? '' : 's'))
					: (parsedTables.length > 0 ? ('0 of ' + parsedTables.length + ' in DDL Storage') : 'none'));

			var bodyHtml = '';
			if (hasError) {
				bodyHtml = '<div style="color:var(--tsq-warn-fg);font-style:italic;">Detail lookup failed: ' + esc(detail.message || detail.error) + '</div>';
			} else if (hasInfo) {
				if (parsedTables.length > 0) {
					bodyHtml += '<div style="font-size:11px;color:var(--tsq-muted);margin-bottom:6px;">Referenced tables: '
						+ parsedTables.map(function (t) { return '<code>' + esc(t) + '</code>'; }).join(', ')
						+ '</div>';
				}
				if (tableInfoHtml) {
					bodyHtml += '<div id="' + prefixUid + '_tiWrap" class="tsq-tableinfo-wrap">' + tableInfoHtml + '</div>';
				}
				if (ddlContext) {
					bodyHtml += '<details id="' + prefixUid + '_ddlDetails" class="tsq-ddl-details" style="margin-top:6px;"' + (tableInfoHtml ? '' : ' open') + '>'
						+ '<summary style="cursor:pointer;font-size:11px;font-weight:600;color:var(--tsq-link);">'
						+   'Plain-text DDL &amp; Index Context (sent to LLM) '
						+   '<button type="button" id="' + prefixUid + '_copyDdl" class="tsq-btn" style="height:20px;padding:0 6px;margin-left:6px;font-size:10.5px;">Copy DDL</button>'
						+ '</summary>'
						+ '<pre id="' + prefixUid + '_ddlBox" class="tsq-sql-box tsq-ddl-box" style="margin-top:4px;max-height:' + (state.ddlExpanded ? 'none' : '220px') + ';">' + esc(ddlContext) + '</pre>'
						+ '<div class="tsq-size-bar"><button type="button" id="' + prefixUid + '_ddlSize" class="tsq-size-btn" style="display:none;"></button></div>'
						+ '</details>';
				}
			} else if (parsedTables.length > 0) {
				bodyHtml = '<div style="color:var(--tsq-muted);font-style:italic;">Referenced table(s) '
					+ parsedTables.map(function (t) { return '<code>' + esc(t) + '</code>'; }).join(', ')
					+ ' were not found in <code>MonDdlStorage</code> for this recording window.</div>';
			} else {
				bodyHtml = '<div style="color:var(--tsq-muted);font-style:italic;">No user tables were referenced in this SQL text (system catalog views and <code>#temp</code> tables are excluded from DDL Storage).</div>';
			}

			return '<details class="tsq-ti-details"' + (state.tableInfoOpen ? ' open' : '') + '>'
				+ '<summary class="tsq-ti-summary" title="Table, index, rowcount, size, and statistics captured in MonDdlStorage (also sent to Prompt and LLM Advice)">'
				+   '<i class="fa fa-table" style="color:var(--tsq-link);"></i> Table Information '
				+   '<span class="tsq-badge">' + esc(badgeText) + '</span>'
				+ '</summary>'
				+ '<div class="tsq-ti-body">' + (hasInfo && !hasError ? '<div class="tsq-ti-fit">' + bodyHtml + '</div>' : bodyHtml) + '</div>'
				+ '</details>';
		}

		function renderActiveInspector() {
			if (state.rankBy === 'chatty') renderChattyTable();
			else if (state.rankBy === 'gone') renderGoneTable();
			else renderInspector();
		}

		/** Where a stored plan came from (MonDdlStorage 'source'), in words: "GcpQueryInsights" -> "GCP Query Insights" */
		function planSourceName(src) {
			var s = String(src || '');
			if (s === 'GcpQueryInsights') return 'GCP Query Insights';
			if (s === 'CmErrorLog')       return 'auto_explain (server log)';
			if (s === 'ExecPlanCache')    return 'DbxTune plan cache';
			return s || 'unknown source';
		}

		/**
		 * Sample SQL Text from CmActiveStatements (action=sampleSql): its own request after the detail (the plans and tables are not held up by it).
		 * The answer goes into the detail itself (sampleSql, sampleSqlHint), then re-render
		 */
		function fetchSampleSql(detail, detailParams) {
			fetch('/api/cc/mgt/top-sql?srv=' + encodeURIComponent(state.srv || '') + '&action=sampleSql', {
				method:      'POST',
				credentials: 'same-origin',
				headers:     { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
				body:        detailParams.toString()
			})
				.then(function (r) { return r.json().catch(function () { return { error: 'http-' + r.status, message: 'HTTP ' + r.status }; }); })
				.then(function (json) {
					if (json && !json.error) {
						detail.sampleSql     = Array.isArray(json.sampleSql) ? json.sampleSql : [];
						detail.sampleSqlHint = json.sampleSqlHint || '';
					} else {
						detail.sampleSqlHint = 'No sample: the lookup failed (' + ((json && (json.message || json.error)) || 'no answer') + ').';
					}
				})
				.catch(function (err) {
					detail.sampleSqlHint = 'No sample: the lookup failed (' + ((err && err.message) || 'network error') + ').';
				})
				.then(function () {
					delete detail.sampleSqlPending;
					renderActiveInspector();
				});
		}

		/** Postgres on GCP Cloud SQL: the Query Insights plan samples of one statement in the window (action=cloudPlans), then re-render */
		function fetchCloudPlans(sel, cacheKey) {
			var qs = new URLSearchParams();
			qs.set('srv', state.srv || '');
			qs.set('action', 'cloudPlans');
			qs.set('statementId', sel.statementId || '');
			// GCP has its own statement id (not the pg queryid): the collector finds it by the SQL text
			// (GCP keeps 1024 chars of it; a longer text matches by prefix)
			qs.set('sqlText', String(sel.sqlText || '').slice(0, 1500));
			if (sel.dbname) qs.set('dbname', sel.dbname);
			if (state.customStart) {
				qs.set('startTime', state.customStart);
				qs.set('endTime',   state.customEnd || 'now');
			} else {
				qs.set('hours', String(state.hours || 4));
			}
			fetch('/api/cc/mgt/top-sql?' + qs.toString(), { credentials: 'same-origin' })
				.then(function (r) { return r.json().catch(function () { return { available: false, reason: 'HTTP ' + r.status }; }); })
				.then(function (json) {
					if (!json || typeof json !== 'object') json = { available: false, reason: 'No answer' };
					if (json.error) json = { available: false, reason: json.message || json.error, shown: false }; // an older collector without the action: say nothing
					state.cloudPlansCache[cacheKey] = json;
					renderActiveInspector();
				})
				.catch(function (err) {
					state.cloudPlansCache[cacheKey] = { available: false, reason: (err && err.message) ? err.message : 'Network error' };
					renderActiveInspector();
				});
		}

		/** Postgres on GCP: one Query Insights sample with its own plan text (action=cloudPlanSample), then re-render */
		function fetchCloudSample(sel, traceId) {
			var qs = new URLSearchParams();
			qs.set('srv', state.srv || '');
			qs.set('action', 'cloudPlanSample');
			qs.set('traceId', traceId);
			qs.set('statementId', sel.statementId || '');
			qs.set('sqlText', String(sel.sqlText || '').slice(0, 1500)); // to fetch the samples again when the collector no longer has them
			if (sel.dbname) qs.set('dbname', sel.dbname);
			if (state.customStart) {
				qs.set('startTime', state.customStart);
				qs.set('endTime',   state.customEnd || 'now');
			} else {
				qs.set('hours', String(state.hours || 4));
			}
			fetch('/api/cc/mgt/top-sql?' + qs.toString(), { credentials: 'same-origin' })
				.then(function (r) { return r.json().catch(function () { return { available: false, reason: 'HTTP ' + r.status }; }); })
				.then(function (json) {
					if (!json || typeof json !== 'object') json = { available: false, reason: 'No answer' };
					if (json.error) json = { available: false, reason: json.message || json.error };
					state.cloudSampleCache[traceId] = json;
					renderActiveInspector();
				})
				.catch(function (err) {
					state.cloudSampleCache[traceId] = { available: false, reason: (err && err.message) ? err.message : 'Network error' };
					renderActiveInspector();
				});
		}

		/**
		 * ASE: "-- SQL text not sampled ..." - take the SQL text from the first loaded XML plan that has one
		 * (<text><![CDATA[SQL Text: ...]]></text>), so the table and the inspector show the statement.
		 * Returns true when sel was changed.
		 */
		function applySqlTextFromPlan(sel, detail) {
			if (!sel || !detail || !Array.isArray(detail.plans)) return false;
			if (String(sel.sqlText || '').indexOf('-- SQL text not sampled') !== 0) return false;
			if (typeof AseShowplan === 'undefined' || !AseShowplan.extractSqlText) return false;
			for (var i = 0; i < detail.plans.length; i++) {
				var sql = detail.plans[i] ? AseShowplan.extractSqlText(detail.plans[i].planText) : '';
				if (!sql) continue;
				var preview = sql.replace(/\s+/g, ' ').trim();
				sel.sqlText        = sql;
				sel.sqlTextPreview = preview.length > 400 ? preview.slice(0, 400) + '...' : preview; // as TopSqlServlet's SQL_PREVIEW_MAX_LEN
				return true;
			}
			return false;
		}

		/** @param background true: loaded for another row than the selected one (fetchPlansForUnsampledSql) */
		function fetchDetail(sel, cacheKey, background) {
			if (state.detailPromises[cacheKey]) return state.detailPromises[cacheKey];
			// background: redraw the inspector only when the selected row still waits for its detail (it is not fetched while another is loading)
			function renderAfterLoad() {
				var cur = background ? getVisibleRows().find(function (r) { return r.key === state.selectedKey; }) : null;
				if (!background || !cur || cur === sel || !state.detailCache[state.srv + '|' + (cur.dbname || '') + '|' + cur.statementId])
					renderActiveInspector();
			}
			state.detailLoading = true;
			var meta = activeMeta();
			var bodyParams = new URLSearchParams();
			bodyParams.set('statementId', sel.statementId || '');
			var activeSrc = (meta && meta.selectedSource) ? meta.selectedSource : state.source;
			if (activeSrc && activeSrc !== 'auto') bodyParams.set('source', activeSrc);
			if (sel.dbname) bodyParams.set('dbname', sel.dbname);
			var handles = [];
			if (sel.planHandle) handles.push(sel.planHandle);
			if (Array.isArray(sel.plans)) {
				sel.plans.forEach(function (p) {
					if (p && p.planHandle && handles.indexOf(p.planHandle) < 0 && handles.length < 10) {
						handles.push(p.planHandle);
					}
				});
			}
			if (handles.length > 0) bodyParams.set('planHandle', handles.join(','));
			// SQL Server Query Store, one row per query_hash: its query_ids, for the plan and text lookups
			if (Array.isArray(sel.queryIds) && sel.queryIds.length > 0) bodyParams.set('queryIds', sel.queryIds.join(','));
			if (sel.objectName) bodyParams.set('objectName', sel.objectName);
			var combinedSql = sel.sqlText || '';
			if (sel.nPlusOne && sel.nPlusOne.parentSqlText) {
				combinedSql = combinedSql ? (combinedSql + '\n;\n' + sel.nPlusOne.parentSqlText) : sel.nPlusOne.parentSqlText;
			}
			if (combinedSql) bodyParams.set('sqlText', combinedSql.slice(0, 8000));
			if (state.customStart) {
				bodyParams.set('startTime', state.customStart);
				bodyParams.set('endTime',   state.customEnd || 'now');
			} else {
				bodyParams.set('hours', String(state.hours || 4));
			}

			// Send as POST (application/x-www-form-urlencoded) so large sqlText hints never exceed
			// Jetty's 8 KB HTTP request-header limit (HTTP 431). Keep srv & action in the URL for
			// readable access/DevTools logs.
			var postUrl = '/api/cc/mgt/top-sql?srv=' + encodeURIComponent(state.srv || '') + '&action=detail';

			function parseDetailResponse(r) {
				return r.text().then(function (txt) {
					var json = null;
					try { json = txt ? JSON.parse(txt) : null; } catch (_e) {}
					if (json && typeof json === 'object') {
						if (!r.ok && !json.error) {
							json.error   = 'http-' + r.status;
							json.message = json.message || ('HTTP ' + r.status + (r.statusText ? ' ' + r.statusText : ''));
						}
						return json;
					}
					return {
						plans:   [],
						tables:  [],
						error:   'http-' + r.status,
						message: 'HTTP ' + r.status + (r.statusText ? ' ' + r.statusText : '')
					};
				});
			}

			function buildSafeGetUrl() {
				var getQs = new URLSearchParams();
				getQs.set('srv',    state.srv || '');
				getQs.set('action', 'detail');
				bodyParams.forEach(function (val, key) {
					// Cap sqlText to 1200 chars in GET fallback so the URL-encoded header stays well under 8 KB
					getQs.set(key, (key === 'sqlText' && val.length > 1200) ? val.slice(0, 1200) : val);
				});
				return '/api/cc/mgt/top-sql?' + getQs.toString();
			}

			function attempt(retryCount, useGetFallback) {
				var fetchPromise = useGetFallback
					? fetch(buildSafeGetUrl(), { credentials: 'same-origin' })
					: fetch(postUrl, {
						method:      'POST',
						credentials: 'same-origin',
						headers:     { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8' },
						body:        bodyParams.toString()
					});

				return fetchPromise
					.then(function (r) {
						// Rolling-upgrade fallback: older DbxCentral without ProxyTopSqlServlet.doPost returns 405
						if (!useGetFallback && r.status === 405) {
							return attempt(retryCount, true);
						}
						return parseDetailResponse(r).then(function (json) {
							if (json && json.error === 'busy' && retryCount < 2) {
								return new Promise(function (resolve) {
									setTimeout(function () { resolve(attempt(retryCount + 1, useGetFallback)); }, 1500);
								});
							}
							delete state.detailPromises[cacheKey];
							state.detailLoading = Object.keys(state.detailPromises).length > 0;
							if (json && json.error) {
								var errRes = { plans: [], tables: [], error: json.error, message: json.message || json.error };
								state.detailCache[cacheKey] = errRes;
								renderAfterLoad();
								return errRes;
							}
							var res = json || { plans: [], tables: [] };
							state.detailCache[cacheKey] = res;
							if (res.sampleSqlPending) fetchSampleSql(res, bodyParams);
							if (applySqlTextFromPlan(sel, res) && state.rankBy !== 'chatty' && state.rankBy !== 'gone') {
								if (state.viewMode === 'workbench') renderWorkbenchTable(getVisibleRows());
								else renderMatrix(getVisibleRows());
							}
							renderAfterLoad();
							return res;
						});
					})
					.catch(function (err) {
						delete state.detailPromises[cacheKey];
						state.detailLoading = Object.keys(state.detailPromises).length > 0;
						var fallback = { plans: [], tables: [], error: 'network-error', message: (err && err.message) ? err.message : 'Network error' };
						state.detailCache[cacheKey] = fallback;
						renderAfterLoad();
						return fallback;
					});
			}

			var p = attempt(0, false);
			state.detailPromises[cacheKey] = p;
			return p;
		}

		function renderMatrix(rows) {
			var pctField = {
				elapsed: 'pctElapsed', cpu: 'pctCpu', wait: 'pctWait',
				lio: 'pctLio', pio: 'pctPio', write: 'pctWrite',
				sort: 'pctSort', compile: 'pctCompile', execs: 'pctExecs'
			};
			var sup = (state.data && Array.isArray(state.data.supportedAngles))
				? state.data.supportedAngles
				: ANGLES.map(function (a) { return a.id; });
			var dimCols = ANGLES.filter(function (a) { return a.id !== 'share' && Boolean(pctField[a.id]) && sup.indexOf(a.id) >= 0; });
			var shareObj = ANGLES[0];

			el('matHead').innerHTML = ''
				+ '<th title="Statement ID, Database, and SQL preview (click any row to inspect in Workbench)">Statement</th>'
				+ '<th style="text-align:right;cursor:pointer;" data-mcol="share" title="' + esc(shareObj.tip) + '">' + (state.rankBy === 'share' ? '<u>Max Share %</u>' : 'Max Share %') + '</th>'
				+ dimCols.map(function (c) {
					var active = state.rankBy === c.id;
					return '<th style="text-align:right;cursor:pointer;" data-mcol="' + c.id + '" title="Click to sort by ' + esc(getAngleLabel(c.id)) + ' share %. ' + esc(getAngleTip(c)) + '">'
						+ (active ? '<u>' + esc(c.short) + ' %</u>' : esc(c.short) + ' %')
						+ '</th>';
				}).join('')
				+ '<th style="text-align:right;" title="Total elapsed duration in window">Elapsed</th>'
				+ '<th style="text-align:right;" title="Total executions in window">Execs</th>';

			el('matHead').querySelectorAll('th[data-mcol]').forEach(function (th) {
				th.addEventListener('click', function () {
					state.rankBy = th.getAttribute('data-mcol');
					savePref('tsq.rankBy', state.rankBy); // graph.html opens on it next time
					fetchTopSql();
				});
			});

			if (!rows.length) {
				el('matBody').innerHTML = '<tr><td colspan="' + (dimCols.length + 4) + '" class="tsq-empty">No statements matched.</td></tr>';
				applyTableWrapMaxHeight(el('matBody'));
				return;
			}

			el('matBody').innerHTML = rows.map(function (r) {
				return '<tr data-mkey="' + esc(r.key) + '" class="tsq-tabular" style="cursor:pointer;" title="Click to inspect this statement in Workbench view">'
					+ '<td>'
					+   '<div class="tsq-mono tsq-name-wrap" style="font-weight:600;">' + esc(shortObjName(r.statementId))
					+     (r.dbname ? ' <span class="tsq-badge">' + esc(r.dbname) + '</span>' : '')
					+   '</div>'
					+   '<div class="tsq-sql-preview" title="' + esc(r.sqlTextPreview) + '">' + esc(r.sqlTextPreview) + '</div>'
					+ '</td>'
					+ '<td style="text-align:right;font-weight:700;" title="Largest share across all dimensions (' + esc(r.maxShareAngle) + ')">' + Number(r.maxSharePct || 0).toFixed(1) + '%</td>'
					+ dimCols.map(function (c) {
						var p = Number(r[pctField[c.id]] || 0);
						var isTop = Math.abs(p - Number(r.maxSharePct || 0)) < 0.06 && p > 0;
						return '<td class="' + heatClass(p) + '" style="text-align:right;' + (isTop ? 'font-weight:700;' : '') + '" title="' + esc(getAngleLabel(c.id)) + ': ' + esc(fmtAngleCell(r, c.id, 'total', pageInfo())) + ' (' + p.toFixed(1) + '% of all SQL)">'
							+ p.toFixed(1) + '%'
							+ '</td>';
					}).join('')
					+ '<td class="tsq-mono" style="text-align:right;">' + fmtDurationMs(r.elapsedMs) + '</td>'
					+ '<td class="tsq-mono" style="text-align:right;">' + fmtCount(r.execs) + '</td>'
					+ '</tr>';
			}).join('');
			wireSqlPreviews(el('matBody'), rows);
			applyTableWrapMaxHeight(el('matBody'));

			el('matBody').querySelectorAll('tr[data-mkey]').forEach(function (tr) {
				tr.addEventListener('click', function () {
					state.selectedKey = tr.getAttribute('data-mkey');
					state.userClearedSelection = false;
					setViewMode('workbench');
				});
			});
		}

		// =====================================================================
		// Timeline Canvas, Hover Tooltip & Drag-to-Zoom Spike Brush
		// =====================================================================

		function drawRoundRect(ctx, x, y, w, h, r) {
			var rad = Math.min(r, w / 2, h / 2);
			ctx.beginPath();
			ctx.moveTo(x + rad, y);
			ctx.arcTo(x + w, y, x + w, y + h, rad);
			ctx.arcTo(x + w, y + h, x, y + h, rad);
			ctx.arcTo(x, y + h, x, y, rad);
			ctx.arcTo(x, y, x + w, y, rad);
			ctx.closePath();
		}

		function drawTimeline(hoverIdx) {
			drawServerLoad(hoverIdx); // same buckets: hover, brush and selected SQL are shown there too
			var canvas = el('canvas');
			if (!canvas || !canvas.offsetParent) return;
			var rect = canvas.getBoundingClientRect();
			if (rect.width <= 0 || rect.height <= 0) return;

			var dpr = window.devicePixelRatio || 1;
			canvas.width  = Math.round(rect.width * dpr);
			canvas.height = Math.round(rect.height * dpr);
			var ctx = canvas.getContext('2d');
			ctx.scale(dpr, dpr);

			var cs       = getComputedStyle(mountEl);
			var colCpu   = cs.getPropertyValue('--tsq-cpu').trim()    || '#198754';
			var colWait  = cs.getPropertyValue('--tsq-wait').trim()   || '#e08b00';
			var colIo    = cs.getPropertyValue('--tsq-io').trim()     || '#0d6efd';
			var colSel   = cs.getPropertyValue('--tsq-sel').trim()    || '#7c3aed';
			var colSelBg = cs.getPropertyValue('--tsq-sel-bg').trim() || 'rgba(124, 58, 237, 0.14)';
			var colMute  = cs.getPropertyValue('--tsq-muted').trim()  || '#777';
			var isDark   = (document.documentElement.getAttribute('data-theme') === 'dark')
				|| (mountEl.getAttribute('data-tsq-theme') === 'dark');

			var W = rect.width, H = rect.height;
			ctx.clearRect(0, 0, W, H);

			var buckets = (state.data && Array.isArray(state.data.timeline)) ? state.data.timeline : [];
			if (!buckets.length) return;

			var selRow = state.highlightSelected ? getSelectedRow() : null;
			var selExecArr = (selRow && Array.isArray(selRow.sparkExecs))     ? selRow.sparkExecs     : null;
			var selElapArr = (selRow && Array.isArray(selRow.sparkElapsedMs)) ? selRow.sparkElapsedMs : null;

			var n = buckets.length;
			var slotW = W / n;
			var padT   = selRow ? 20 : 8;
			var stripH = selRow ? 24 : 0;
			var padB   = 18;
			var plotH  = Math.max(24, H - padT - stripH - padB);

			var maxTime = 1, maxPio = 1;
			buckets.forEach(function (b) {
				var st = (Number(b.cpuMs) || 0) + (Number(b.waitMs) || 0);
				if (st > maxTime) maxTime = st;
				if ((Number(b.pio) || 0) > maxPio) maxPio = Number(b.pio);
			});

			// Analyze selected statement distribution across buckets (for adaptive strip + peak pillows)
			var selActiveCnt = 0, maxSelEx = 0, minPosEx = Infinity, sumSelEx = 0;
			if (selRow) {
				for (var si = 0; si < n; si++) {
					var exV = selExecArr ? (Number(selExecArr[si]) || 0) : 0;
					var elV = selElapArr ? (Number(selElapArr[si]) || 0) : 0;
					var effV = exV > 0 ? exV : (elV > 0 ? 1 : 0);
					if (effV > 0) {
						selActiveCnt++;
						sumSelEx += effV;
						if (effV > maxSelEx) maxSelEx = effV;
						if (effV < minPosEx) minPosEx = effV;
					}
				}
			}
			if (maxSelEx <= 0) maxSelEx = 1;
			if (!isFinite(minPosEx)) minPosEx = 1;
			var hasDistinctSpikes = maxSelEx > minPosEx * 1.35;

			// Draw shaded regions for contiguous unrecorded bucket spans
			var unrecStart = -1;
			for (var u = 0; u <= n; u++) {
				var isUnrec = (u < n) && !!buckets[u].unrecorded;
				if (isUnrec && unrecStart < 0) {
					unrecStart = u;
				} else if (!isUnrec && unrecStart >= 0) {
					var ux = unrecStart * slotW;
					var uw = (u - unrecStart) * slotW;
					ctx.save();
					ctx.fillStyle = 'rgba(128, 136, 148, 0.11)';
					ctx.fillRect(ux, padT, uw, H - padT - padB);
					ctx.strokeStyle = 'rgba(128, 136, 148, 0.22)';
					ctx.lineWidth = 1;
					ctx.beginPath();
					for (var hx = ux - (H - padB); hx < ux + uw; hx += 12) {
						ctx.moveTo(Math.max(ux, hx), Math.max(padT, ux - hx + padT));
						ctx.lineTo(Math.min(ux + uw, hx + (H - padB)), Math.min(H - padB, (ux + uw) - hx + padT));
					}
					ctx.stroke();
					if (uw >= 110) {
						ctx.fillStyle = colMute;
						ctx.font = 'italic 10.5px Segoe UI, Arial, sans-serif';
						ctx.textAlign = 'center';
						ctx.fillText('No PCS recording', ux + uw / 2, padT + plotH / 2);
						ctx.textAlign = 'left';
					}
					ctx.restore();
					unrecStart = -1;
				}
			}

			// 1. Main stacked CPU / Wait / Phys IO bars (kept clean -- no full-height purple column boxes)
			var labelEvery = Math.max(1, Math.ceil(n / 10));
			buckets.forEach(function (b, i) {
				var x  = i * slotW + 1;
				var bw = Math.max(1.8, slotW - 2);
				var inDrag = !state.brushDrag || (i >= state.brushDrag[0] && i <= state.brushDrag[1]);

				var sEx = selExecArr ? (Number(selExecArr[i]) || 0) : 0;
				var sEl = selElapArr ? (Number(selElapArr[i]) || 0) : 0;
				var selRan = !!selRow && (sEx > 0 || sEl > 0);

				if (hoverIdx === i && !state.brushDrag) {
					ctx.fillStyle = 'rgba(128, 140, 160, 0.16)';
					ctx.fillRect(i * slotW, padT, slotW, H - padT - padB);
				}

				if (state.brushDrag) {
					ctx.globalAlpha = inDrag ? 0.92 : 0.22;
				} else if (selRow && selActiveCnt < n * 0.6) {
					// Gently dim non-executing buckets only when query is bursty/sparse
					ctx.globalAlpha = selRan ? 0.94 : 0.36;
				} else {
					ctx.globalAlpha = 0.92;
				}

				var hCpu  = ((Number(b.cpuMs)  || 0) / maxTime) * (plotH * 0.82);
				var hWait = ((Number(b.waitMs) || 0) / maxTime) * (plotH * 0.82);
				var hPio  = ((Number(b.pio)    || 0) / maxPio)  * (plotH * 0.16);

				var y = padT + plotH - hCpu;
				ctx.fillStyle = colCpu;
				ctx.fillRect(x, y, bw, hCpu);

				y -= hWait;
				ctx.fillStyle = colWait;
				ctx.fillRect(x, y, bw, hWait);

				if (hPio > 0.5) {
					y -= hPio;
					ctx.fillStyle = colIo;
					ctx.fillRect(x, y, bw, hPio);
				}

				ctx.globalAlpha = 1;

				if (b.rollover) {
					ctx.save();
					ctx.strokeStyle = colMute;
					ctx.setLineDash([3, 3]);
					ctx.beginPath();
					ctx.moveTo(i * slotW, padT);
					ctx.lineTo(i * slotW, H - padB);
					ctx.stroke();
					ctx.restore();
				}
				// The selected statement got a new plan in this bucket: a solid marker (red when the new plan is slower)
				var pcHere = selRow && Array.isArray(selRow.planChanges) ? selRow.planChanges.filter(function (c) { return c.bucketIdx === i; }) : [];
				if (pcHere.length) {
					var slower = pcHere.some(function (c) { return c.slower; });
					ctx.save();
					ctx.strokeStyle = slower ? '#e5534b' : '#d29922';
					ctx.lineWidth = 2;
					ctx.beginPath();
					ctx.moveTo(i * slotW + 1, padT);
					ctx.lineTo(i * slotW + 1, H - padB);
					ctx.stroke();
					ctx.fillStyle = ctx.strokeStyle;
					ctx.font = 'bold 10px Consolas, monospace';
					ctx.fillText('plan', i * slotW + 4, padT + 22);
					ctx.restore();
				}
				if (i % labelEvery === 0) {
					ctx.fillStyle = colMute;
					ctx.font = '10px Consolas, monospace';
					ctx.fillText(b.label || '', x, H - 4);
				}
			});

			// 1b. The selected statement's avg per execution now (solid) and in the Compare period (dashed), on their own scale
			if (selRow && Array.isArray(selRow.cmpSparkAvgMs) && Array.isArray(selRow.sparkAvgMs)) {
				var nowA = selRow.sparkAvgMs, thenA = selRow.cmpSparkAvgMs, mx = 0;
				nowA .forEach(function (v) { mx = Math.max(mx, Number(v) || 0); });
				thenA.forEach(function (v) { mx = Math.max(mx, Number(v) || 0); });
				if (mx > 0) {
					var drawAvg = function (arr, dash, color) {
						ctx.save();
						ctx.strokeStyle = color;
						ctx.lineWidth = 1.5;
						ctx.setLineDash(dash);
						ctx.beginPath();
						var started = false;
						arr.forEach(function (v, j) {
							var val = Number(v) || 0;
							if (val <= 0) { started = false; return; }
							var px = j * slotW + slotW / 2, py = padT + plotH - (val / mx) * (plotH * 0.8);
							if (!started) { ctx.moveTo(px, py); started = true; } else ctx.lineTo(px, py);
						});
						ctx.stroke();
						ctx.restore();
					};
					drawAvg(thenA, [4, 3], colMute);
					drawAvg(nowA,  [],     '#a371f7');
				}
			}

			// 2. Dedicated bottom mini Execution Strip + top Pillow Badges on peaks / bursts / hover
			if (selRow && selActiveCnt > 0 && !state.brushDrag) {
				var sy = padT + plotH + 3;
				var sh = stripH - 5;
				ctx.save();
				ctx.fillStyle = colSelBg;
				ctx.fillRect(0, sy, W, sh);
				ctx.strokeStyle = isDark ? 'rgba(179, 146, 240, 0.25)' : 'rgba(124, 58, 237, 0.22)';
				ctx.lineWidth = 1;
				ctx.beginPath();
				ctx.moveTo(0, sy - 1.5);
				ctx.lineTo(W, sy - 1.5);
				ctx.stroke();

				var cands = [];
				for (var bi = 0; bi < n; bi++) {
					var bxEx = selExecArr ? (Number(selExecArr[bi]) || 0) : 0;
					var bxEl = selElapArr ? (Number(selElapArr[bi]) || 0) : 0;
					var effEx = bxEx > 0 ? bxEx : (bxEl > 0 ? 1 : 0);
					if (effEx <= 0) continue;

					var mx = bi * slotW + 1;
					var mw = Math.max(1.8, slotW - 2);
					var ratio = Math.max(0.22, effEx / maxSelEx);
					var bh = ratio * (sh - 2);
					var isPeak = hasDistinctSpikes && (effEx >= maxSelEx * 0.65);
					var isHov  = (hoverIdx === bi);

					ctx.fillStyle = colSel;
					ctx.globalAlpha = (isPeak || isHov) ? 0.96 : (0.35 + ratio * 0.55);
					drawRoundRect(ctx, mx, sy + sh - bh, mw, bh, 1.8);
					ctx.fill();
					ctx.globalAlpha = 1;

					if (isHov || selActiveCnt <= 20 || isPeak) {
						cands.push({
							cx:       bi * slotW + slotW / 2,
							text:     bxEx > 0 ? fmtCompactExecs(bxEx) : 'in-flight',
							solid:    isPeak || isHov,
							priority: (isHov ? 1e15 : 0) + effEx
						});
					}
				}

				// If query ran uniformly in >20 buckets with no spike (e.g. steady 24x in 144/145 buckets)
				// and nothing is hovered, show a single calm summary pillow instead of 40 identical labels
				if (cands.length === 0 && selActiveCnt > 20) {
					var avgPerActive = Math.round(sumSelEx / selActiveCnt);
					cands.push({
						cx:       W / 2,
						text:     '~' + fmtCompactExecs(avgPerActive) + ' / bucket',
						solid:    false,
						priority: 1
					});
				}

				cands.sort(function (a, b) { return b.priority - a.priority; });
				var placed = [];
				ctx.font = 'bold 9.5px Consolas, monospace';
				cands.forEach(function (c) {
					var tw = ctx.measureText(c.text).width + 10;
					var lx = Math.max(tw / 2 + 2, Math.min(W - tw / 2 - 2, c.cx));
					var x0 = lx - tw / 2 - 3;
					var x1 = lx + tw / 2 + 3;
					if (placed.some(function (box) { return !(x1 < box[0] || x0 > box[1]); })) return;
					placed.push([x0, x1]);

					drawRoundRect(ctx, lx - tw / 2, 2, tw, 15, 4);
					ctx.fillStyle = c.solid
						? colSel
						: (isDark ? 'rgba(179, 146, 240, 0.24)' : 'rgba(124, 58, 237, 0.14)');
					ctx.fill();
					if (!c.solid) {
						ctx.strokeStyle = isDark ? 'rgba(179, 146, 240, 0.5)' : 'rgba(124, 58, 237, 0.4)';
						ctx.lineWidth = 0.9;
						ctx.stroke();
					}
					ctx.fillStyle = c.solid ? '#ffffff' : (isDark ? '#ede9fe' : '#5b21b6');
					ctx.textAlign = 'center';
					ctx.textBaseline = 'middle';
					ctx.fillText(c.text, lx, 9.5);
				});
				ctx.textAlign = 'left';
				ctx.textBaseline = 'alphabetic';
				ctx.restore();
			}

			if (state.brushDrag) {
				var bx = state.brushDrag[0] * slotW;
				var bw2 = (state.brushDrag[1] - state.brushDrag[0] + 1) * slotW;
				ctx.strokeStyle = colIo;
				ctx.lineWidth = 1.5;
				ctx.strokeRect(bx + 0.5, padT, bw2 - 1, H - padT - padB);
			}
		}

		/**
		 * The bucket tooltip: in the timeline (tip = its own, at the top of the timeline) or on the Server Load card
		 * (tip = the card's, next to the mouse). Both list the Server Load values of that bucket too.
		 */
		function showTimelineTooltip(ev, idx, tip) {
			tip = tip || el('tlTip');
			var onTimeline = (tip === el('tlTip'));
			var buckets = (state.data && state.data.timeline) || [];
			if (!tip || idx < 0 || idx >= buckets.length) {
				if (tip) tip.style.display = 'none';
				return;
			}
			var b = buckets[idx];
			var sec = (state.data && state.data.bucketSec) ? state.data.bucketSec : 300;
			var cpuMs  = Number(b.cpuMs)  || 0;
			var waitMs = Number(b.waitMs) || 0;
			var totMs  = (Number(b.elapsedMs) || (cpuMs + waitMs));
			var denom  = Math.max(cpuMs + waitMs, 0.001);
			var cpuPct = (cpuMs + waitMs) > 0 ? Math.round((cpuMs / denom) * 100) : 0;
			var wtPct  = (cpuMs + waitMs) > 0 ? (100 - cpuPct) : 0;

			var wrapRect = (onTimeline ? el('canvas') : el('slCard')).getBoundingClientRect();
			var relY = ev.clientY - wrapRect.top;
			var selRow = getSelectedRow();
			var hoveringExecStrip = onTimeline && !!selRow && state.highlightSelected && (relY >= wrapRect.height - 18 - 25);

			var headerHtml = '<div style="font-weight:700;color:#ffd700;margin-bottom:3px;">'
				+   esc((b.ts || '').slice(0, 16)) + ' -> ' + esc(fmtEpochEnd(b.epochMs, sec))
				+   ' (' + Math.round(sec / 60) + 'm)'
				+   (b.rollover ? ' &middot; <span style="color:#6cb6ff;">PCS Day Rollover</span>' : '')
				+ '</div>'
				+ (b.unrecorded ? '<div style="color:#ffd866;margin-bottom:3px;">No PCS recording covers this bucket</div>' : '');

			var bucketTotalsHtml = ''
				+ '<div>Total SQL Time: <b>' + esc(fmtDurationMs(totMs)) + '</b></div>'
				+ '<div><span class="tsq-legend-dot tsq-dot-cpu"></span>CPU Time: <b>' + esc(fmtDurationMs(cpuMs)) + '</b> (' + cpuPct + '%)</div>'
				+ '<div><span class="tsq-legend-dot tsq-dot-wait"></span>Wait / Lock: <b>' + esc(fmtDurationMs(waitMs)) + '</b> (' + wtPct + '%)</div>'
				+ '<div><span class="tsq-legend-dot tsq-dot-io"></span>Phys IO: <b>' + esc(withMb(fmtCount(b.pio || 0), b.pio, 'pio', pageInfo())) + '</b> &middot; LIO: <b>' + esc(withMb(fmtCount(b.lio || 0), b.lio, 'lio', pageInfo())) + '</b></div>'
				+ '<div>Bucket Executions: <b>' + esc(Math.round(Number(b.execs) || 0).toLocaleString()) + '</b></div>';

			var selHtml = '';
			if (selRow) {
				var sEx = (Array.isArray(selRow.sparkExecs)     ? Number(selRow.sparkExecs[idx])     : 0) || 0;
				var sEl = (Array.isArray(selRow.sparkElapsedMs) ? Number(selRow.sparkElapsedMs[idx]) : 0) || 0;
				var sAvg = sEx > 0 ? (sEl / sEx) : sEl;
				var bShare = totMs > 0 && sEl > 0 ? Math.min(100, (sEl / totMs) * 100).toFixed(1) : '0.0';
				var totStmtEx = Number(selRow.execs) || 0;
				(selRow.planChanges || []).filter(function (c) { return c.bucketIdx === idx; }).forEach(function (c) {
					selHtml += '<div style="color:' + (c.slower ? '#ff7b72' : '#e3b341') + ';">New plan ' + esc(c.toPlan) + ' (was ' + esc(c.fromPlan) + '): avg ' + esc(fmtDurationMs(c.avgBeforeMs)) + ' \u2192 ' + esc(fmtDurationMs(c.avgAfterMs)) + '</div>';
				});
				if (Array.isArray(selRow.cmpSparkAvgMs)) {
					var tEx = Array.isArray(selRow.cmpSparkExecs) ? Number(selRow.cmpSparkExecs[idx]) || 0 : 0;
					selHtml += '<div style="color:#8b949e;">Same bucket in the Compare period: ' + (tEx > 0 ? 'avg ' + esc(fmtDurationMs(selRow.cmpSparkAvgMs[idx])) + ' (' + esc(fmtCount(tEx)) + ' execs)' : 'did not run') + '</div>';
				}
				var exShare = (totStmtEx > 0 && sEx > 0) ? (' (' + ((sEx / totStmtEx) * 100).toFixed(1) + '% of SQL\'s ' + Math.round(totStmtEx).toLocaleString() + ' execs)') : '';
				selHtml = '<div style="' + (hoveringExecStrip ? 'margin-bottom:5px;padding-bottom:5px;border-bottom:1px solid rgba(255,255,255,0.18);' : 'margin-top:5px;padding-top:5px;border-top:1px solid rgba(255,255,255,0.18);') + '">'
					+ '<div style="color:#c4b5fd;font-weight:700;"><span class="tsq-legend-dot tsq-dot-sel"></span>Selected SQL: ' + esc(shortObjName(selRow.statementId)) + '</div>'
					+ ((sEx > 0 || sEl > 0)
						? ('<div>Executions: <b>' + esc(Math.round(sEx).toLocaleString()) + '</b>' + esc(exShare) + '</div>'
						   + '<div>Elapsed: <b>' + esc(fmtDurationMs(sEl)) + '</b> (' + bShare + '% of bucket &middot; Avg ' + esc(fmtDurationMs(sAvg)) + ')</div>')
						: '<div style="opacity:0.75;">0 executions in this bucket</div>')
					+ '</div>';
			}

			tip.innerHTML = headerHtml + (hoveringExecStrip ? (selHtml + bucketTotalsHtml) : (bucketTotalsHtml + selHtml))
				+ serverLoadTooltipHtml(idx);

			tip.style.display = 'block';
			var tipW = tip.offsetWidth || 245;
			var relX = ev.clientX - wrapRect.left;
			var leftPx = (relX + tipW + 24 < wrapRect.width) ? (relX + 14) : Math.max(4, relX - tipW - 14);
			tip.style.left = leftPx + 'px';
			if (!onTimeline) { // below the mouse, or above it when it would leave the card
				var tipH = tip.offsetHeight || 120;
				tip.style.top = Math.round((relY + 16 + tipH < wrapRect.height) ? relY + 16 : Math.max(0, relY - tipH - 10)) + 'px';
			}
		}

		/** The Server Load values of one bucket for the bucket tooltip ('' when the card is not shown or has no values) */
		function serverLoadTooltipHtml(idx) {
			var card = el('slCard');
			if (!card || card.style.display === 'none' || !state.data || !state.srvLoad.data) return '';
			var items = serverLoadItems(state.data.vendor, state.srvLoad.graphs);
			var sel   = serverLoadSelection(state.data.vendor, items);
			var html  = '';
			var res   = serverLoadRes();
			var hoverT = state.srvLoad.hoverT;
			var fmtV  = function (v, it) { return v === null || v === undefined ? '-' : esc(fmtLoadValue(v)) + (it.unit ? ' ' + esc(it.unit) : ''); };
			sel.ids.forEach(function (id) {
				var it = items.filter(function (x) { return x.id === id; })[0];
				var d  = state.srvLoad.data[id];
				if (!it || !d || !d.lines) return;
				var peak = serverLoadPeak(id);
				var full = res === 'full' ? state.srvLoad.full[id] : null;
				var vals = d.lines.map(function (ln, li) {
					var txt = (d.lines.length > 1 ? esc(ln.label) + ' ' : '') + '<b>' + fmtV(ln.values[idx], it) + '</b>';
					if (peak && peak[li]) txt += ' avg, <b>' + fmtV(peak[li].values[idx], it) + '</b> peak';
					// Full: the sample nearest to the mouse
					var s = full && full.series && full.series[li];
					if (s && hoverT !== null && s.pts.length) {
						var lo = 0, hi = s.pts.length - 1;
						while (lo < hi) { var mid = (lo + hi) >> 1; if (s.pts[mid][0] < hoverT) lo = mid + 1; else hi = mid; }
						var p = (lo > 0 && Math.abs(s.pts[lo - 1][0] - hoverT) < Math.abs(s.pts[lo][0] - hoverT)) ? s.pts[lo - 1] : s.pts[lo];
						if (Math.abs(p[0] - hoverT) <= Math.max(full.stepMs, 60000))
							txt += ' <span style="opacity:0.75;">(' + esc(new Date(p[0]).toTimeString().slice(0, 8)) + ': ' + fmtV(p[1], it) + ')</span>';
					}
					return txt;
				});
				html += '<div><span class="tsq-legend-dot" style="background:' + it.color + ';"></span>' + esc(it.label) + ': ' + vals.join(', ') + '</div>';
				// the mouse in a hatched period: no samples there (a stopped collector, no contact with DbxCentral, ...)
				if (hoverT !== null) {
					var gap = serverLoadGaps(id, state.data.timeline, (Number(state.data.bucketSec) || 300) * 1000)
						.filter(function (g) { return g[0] <= hoverT && hoverT <= g[1]; })[0];
					if (gap) html += '<div style="opacity:0.85;padding-left:14px;">no samples ' + esc(fmtServerLoadGap(gap)) + '</div>';
				}
			});
			var cores = serverLoadCores(), b = state.data.timeline && state.data.timeline[idx];
			if (html && !cores && b && el('slSqlCpu').checked) {
				html += '<div>All SQL CPU: <b>' + esc(fmtLoadValue((Number(b.cpuMs) || 0) / 1000)) + ' s</b> in the bucket (CPU count not known: no %)</div>';
				var selCpu0 = serverLoadSelectedCpu();
				if (selCpu0) html += '<div>Selected SQL CPU: <b>' + esc(fmtLoadValue(selCpu0[idx] / 1000)) + ' s</b></div>';
			}
			if (html && cores && b) {
				var pct = (Number(b.cpuMs) || 0) / ((Number(state.data.bucketSec) || 300) * 1000 * cores) * 100;
				html += '<div>All SQL CPU: <b>' + esc(fmtLoadValue(pct)) + ' %</b> of ' + cores + (cores === 1 ? ' CPU' : ' CPUs') + '</div>';
				var selCpu = serverLoadSelectedCpu();
				if (selCpu) html += '<div>Selected SQL CPU: <b>' + esc(fmtLoadValue(selCpu[idx] / ((Number(state.data.bucketSec) || 300) * 1000 * cores) * 100)) + ' %</b> of ' + cores + (cores === 1 ? ' CPU' : ' CPUs') + '</div>';
			}
			return html
				? '<div style="margin-top:5px;padding-top:5px;border-top:1px solid rgba(255,255,255,0.18);">'
				+   '<div style="color:#5eead4;font-weight:700;">Server Load</div>' + html + '</div>'
				: '';
		}

		/**
		 * The mouse on the SQL Activity Timeline and on the Server Load charts (the same bucket axis): hover = that
		 * bucket marked in all of them + a tooltip next to the mouse, drag = brush, release = zoom to the brushed buckets.
		 * The Server Load canvases are made again on every render: their events are taken on the card body.
		 */
		function bindTimelineBrush() {
			var tlCanvas = el('canvas');
			var tlTip    = el('tlTip');
			var slBody   = el('slBody'); // null in panel mode
			var slTip    = el('slTip');
			var dragCanvas = null, startIdx = 0;

			function bucketAt(ev, canvas) {
				var buckets = (state.data && state.data.timeline) || [];
				var r = canvas.getBoundingClientRect();
				if (!buckets.length || r.width <= 0) return -1; // (a chart made again during the drag)
				var x = Math.max(0, Math.min(r.width - 1, ev.clientX - r.left));
				return Math.floor((x / r.width) * buckets.length);
			}
			function hideTips() {
				if (tlTip) tlTip.style.display = 'none';
				if (slTip) slTip.style.display = 'none';
			}
			function hover(ev, canvas, tip) {
				if (dragCanvas) return;
				var idx = bucketAt(ev, canvas);
				// the exact time under the mouse (Server Load, Full resolution: cursor line + nearest sample in the tooltip)
				var buckets = (state.data && state.data.timeline) || [], r = canvas.getBoundingClientRect();
				state.srvLoad.hoverT = (idx >= 0 && r.width > 0)
					? buckets[0].epochMs + Math.max(0, Math.min(1, (ev.clientX - r.left) / r.width)) * buckets.length * (Number(state.data.bucketSec) || 300) * 1000
					: null;
				drawTimeline(idx);
				showTimelineTooltip(ev, idx, tip);
			}
			function leave() {
				state.srvLoad.hoverT = null;
				hideTips();
				if (!dragCanvas) drawTimeline(-1);
			}
			function down(ev, canvas) {
				var idx = bucketAt(ev, canvas);
				if (idx < 0) return;
				dragCanvas = canvas;
				startIdx = idx;
				state.brushDrag = [idx, idx];
				hideTips();
				drawTimeline();
			}

			tlCanvas.addEventListener('mousemove',  function (ev) { hover(ev, tlCanvas, tlTip); });
			tlCanvas.addEventListener('mouseleave', leave);
			tlCanvas.addEventListener('mousedown',  function (ev) { down(ev, tlCanvas); });
			if (slBody) {
				slBody.addEventListener('mousemove',  function (ev) { if (ev.target.tagName === 'CANVAS') hover(ev, ev.target, slTip); });
				slBody.addEventListener('mouseleave', leave);
				slBody.addEventListener('mousedown',  function (ev) { if (ev.target.tagName === 'CANVAS') down(ev, ev.target); });
			}

			window.addEventListener('mousemove', function (ev) {
				if (!dragCanvas) return;
				var cur = bucketAt(ev, dragCanvas);
				if (cur < 0) return;
				state.brushDrag = [Math.min(startIdx, cur), Math.max(startIdx, cur)];
				drawTimeline();
			});

			window.addEventListener('mouseup', function () {
				if (!dragCanvas) return;
				dragCanvas = null;
				var buckets = (state.data && state.data.timeline) || [];
				if (state.brushDrag && buckets.length > 0) {
					var b0 = buckets[state.brushDrag[0]];
					var b1 = buckets[state.brushDrag[1]];
					var sec = (state.data && state.data.bucketSec) ? state.data.bucketSec : 300;
					state.brushDrag = null;
					if (b0 && b1) {
						state.periodKey   = 'custom';
						state.customStart = b0.ts;
						var endEpoch = (b1.epochMs || 0) + (sec * 1000);
						state.customEnd = fmtLocalTs(new Date(endEpoch));
						el('resetZoom').style.display = '';
						renderPeriodControls();
						fetchTopSql();
					}
				}
			});
		}

		// =====================================================================
		// Standalone HTML Export
		// =====================================================================

		function exportStandaloneHtml() {
			if (!state.data) return;
			var rows = getVisibleRows();
			var d = state.data;
			var title = 'Top SQL Report - ' + state.srv + ' (' + (d.startTime || '') + ' to ' + (d.endTime || '') + ')';
			var html = '<!DOCTYPE html><html><head><meta charset="utf-8"><title>' + esc(title) + '</title>'
				+ '<style>'
				+ 'body{font-family:Segoe UI,Arial,sans-serif;margin:20px;color:#1f2328;background:#f6f8fa;font-size:13px;}'
				+ '.card{background:#fff;border:1px solid #d0d7de;border-radius:6px;padding:14px;margin-bottom:12px;}'
				+ 'table{width:100%;border-collapse:collapse;font-size:12px;}'
				+ 'th,td{border-bottom:1px solid #e5e8ec;padding:6px 8px;text-align:left;}'
				+ 'th{background:#f3f5f8;}'
				+ 'pre{background:#f6f8fa;border:1px solid #d0d7de;border-radius:4px;padding:8px;white-space:pre-wrap;font-size:12px;}'
				+ '</style></head><body>'
				+ '<div class="card"><h2>' + esc(title) + '</h2>'
				+ '<div><b>Vendor:</b> ' + esc(d.dbVendor || d.appName || '') + ' &middot; <b>Source:</b> ' + esc(d.sourceTable || '')
				+ ' &middot; <b>Ranked by:</b> ' + esc(getAngleLabel(state.rankBy)) + ' (' + esc(state.aggMode) + ')</div>'
				+ (filterChips().length ? '<div><b>Filter:</b> ' + esc(filterChips().map(function (c) { return c.label; }).join('; ')) + '</div>' : '')
				+ '</div>'
				+ '<div class="card"><table><thead><tr><th>#</th><th>Statement ID</th><th>DB</th><th>' + esc(getAngleLabel(state.rankBy)) + '</th><th>Execs</th><th>Avg Elapsed</th><th>Max Share</th></tr></thead><tbody>'
				+ rows.map(function (r, idx) {
					return '<tr><td>' + (idx + 1) + '</td><td><code>' + esc(r.statementId) + '</code></td><td>' + esc(r.dbname) + '</td>'
						+ '<td><b>' + esc(fmtAngleCell(r, state.rankBy, state.aggMode, pageInfo())) + '</b></td>'
						+ '<td>' + fmtCount(r.execs) + '</td><td>' + fmtDurationMs(r.avgElapsedMs) + '</td>'
						+ '<td>' + Number(r.maxSharePct || 0).toFixed(1) + '% (' + esc(r.maxShareAngle) + ')</td></tr>';
				}).join('')
				+ '</tbody></table></div>'
				+ rows.slice(0, 15).map(function (r, idx) {
					var supA = Array.isArray(d.supportedAngles) ? d.supportedAngles : [];
					var stats = ['Elapsed: ' + fmtDurationMs(r.elapsedMs)];
					if (supA.indexOf('cpu')  >= 0) stats.push('CPU: ' + fmtDurationMs(r.cpuMs));
					if (supA.indexOf('wait') >= 0) stats.push(getAngleLabel('wait') + ': ' + fmtDurationMs(r.waitMs));
					if (supA.indexOf('lio')  >= 0) stats.push(getAngleLabel('lio') + ': ' + fmtCount(r.lio));
					if (supA.indexOf('pio')  >= 0) stats.push(getAngleLabel('pio') + ': ' + fmtCount(r.pio));
					var wsLine = '';
					var expDet = state.detailCache[state.srv + '|' + (r.dbname || '') + '|' + r.statementId];
					var rawExpWs = (Array.isArray(r.waitStats) && r.waitStats.length > 0)
						? r.waitStats
						: ((expDet && Array.isArray(expDet.waitStats) && expDet.waitStats.length > 0) ? expDet.waitStats : []);
					var expView = computeWaitStatsView(rawExpWs, d.vendor, state.waitOverrides);
					var expWs   = expView.includedRows;
					if (expWs.length > 0) {
						wsLine = '<div style="margin-top:4px;font-size:11.5px;color:#57606a;"><b>Wait Stats:</b> '
							+ expWs.slice(0, 6).map(function (w) {
								return esc(w.category) + ' ' + Number(w.pct || 0).toFixed(1) + '% (' + esc(fmtDurationMs(w.waitMs)) + ')';
							}).join(' &middot; ')
							+ (expView.excludedNames.length > 0 ? ' <span style="color:#8b949e;">(excluded: ' + esc(expView.excludedNames.join(', ')) + ')</span>' : '')
							+ '</div>';
					}
					return '<div class="card"><b>#' + (idx + 1) + ' ' + esc(r.statementId) + '</b> (' + esc(r.dbname || '-') + ') &mdash; '
						+ esc(stats.join(', '))
						+ wsLine
						+ '<pre>' + esc(r.sqlText || r.sqlTextPreview || '') + '</pre></div>';
				}).join('')
				+ '</body></html>';

			var blob = new Blob([html], { type: 'text/html;charset=utf-8' });
			var a = document.createElement('a');
			a.href = URL.createObjectURL(blob);
			a.download = 'TopSql_' + state.srv + '_' + new Date().toISOString().slice(0, 16).replace(/[:T]/g, '-') + '.html';
			document.body.appendChild(a);
			a.click();
			document.body.removeChild(a);
		}

		// =====================================================================
		// Event Wiring
		// =====================================================================

		function setViewMode(m) {
			state.viewMode = m;
			el('vwWb').classList.toggle('active',  m === 'workbench');
			el('vwMat').classList.toggle('active', m === 'matrix');
			if (m === 'matrix' && (state.rankBy === 'chatty' || state.rankBy === 'gone')) {
				state.rankBy = 'share';
				if (!state.data) {
					fetchTopSql();
					return;
				}
			}
			syncUrlIfPage();
			renderBody();
		}

		el('srv').addEventListener('change', function () {
			closeSourceMenu();
			state.srv             = el('srv').value;
			state.filt            = loadFilterPref(state.srv);
			renderFilterUi();
			state.source          = 'auto';
			state.selectedKey     = null;
			state.userClearedSelection = false;
			state.data            = null;
			state.chatty          = null;
			state.detailAttempted = {};
			if (state.periodKey === 'all') {
				state.customStart = '';
				state.customEnd   = '';
				state.allRefined  = false;
			}
			fetchTopSql();
		});

		(function wireSourceDropdown() {
			var btn  = el('srcBtn');
			var menu = el('srcMenu');
			if (!btn || !menu) return;

			btn.addEventListener('click', function (ev) {
				ev.stopPropagation();
				if (isSourceMenuOpen()) closeSourceMenu();
				else openSourceMenu();
			});
			btn.addEventListener('mouseenter', function () {
				if (!isSourceMenuOpen()) {
					showSourceTip(btn, btn.getAttribute('data-src-vendor'), btn.getAttribute('data-src-id'), btn.getAttribute('data-src-label'), null);
				}
			});
			btn.addEventListener('mouseleave', function () {
				if (!isSourceMenuOpen()) hideSourceTip();
			});
			menu.addEventListener('mouseleave', function () {
				hideSourceTip();
			});
			btn.addEventListener('keydown', function (ev) {
				if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') {
					ev.preventDefault();
					if (!isSourceMenuOpen()) openSourceMenu();
					var items = menu.querySelectorAll('.tsq-src-item');
					if (items.length) items[ev.key === 'ArrowDown' ? 0 : items.length - 1].focus();
				} else if (ev.key === 'Escape' && isSourceMenuOpen()) {
					ev.preventDefault();
					closeSourceMenu();
				}
			});
			menu.addEventListener('keydown', function (ev) {
				var items = Array.prototype.slice.call(menu.querySelectorAll('.tsq-src-item'));
				var idx = items.indexOf(document.activeElement);
				if (ev.key === 'Escape') {
					ev.preventDefault();
					closeSourceMenu();
					btn.focus();
				} else if (ev.key === 'ArrowDown' && items.length) {
					ev.preventDefault();
					items[(idx + 1) % items.length].focus();
				} else if (ev.key === 'ArrowUp' && items.length) {
					ev.preventDefault();
					items[(idx - 1 + items.length) % items.length].focus();
				}
			});
			document.addEventListener('mousedown', function (ev) {
				if (!isSourceMenuOpen()) return;
				if (btn.contains(ev.target) || menu.contains(ev.target)) return;
				closeSourceMenu();
			});
			window.addEventListener('scroll', function (ev) {
				if (isSourceMenuOpen() && ev.target && menu.contains(ev.target)) return;
				if (isSourceMenuOpen()) closeSourceMenu();
				else hideSourceTip();
			}, true);
		})();

		// Server Load card
		if (el('slCard')) (function () {
			el('slHide').addEventListener('click', function () { setServerLoadVisible(false); });
			el('slUnhide').addEventListener('click', function () { setServerLoadVisible(true); });

			el('slFold').addEventListener('click', function () {
				savePref('tsq.srvLoad.folded', String(!el('slCard').classList.contains('tsq-sl-folded')));
				closeServerLoadMenu();
				renderServerLoad();
			});
			el('slLyStack').addEventListener('click', function () { savePref('tsq.srvLoad.layout', 'stack');   renderServerLoad(); });
			el('slLyOver').addEventListener('click',  function () { savePref('tsq.srvLoad.layout', 'overlay'); renderServerLoad(); });
			el('slResAvg').addEventListener('click',  function () { savePref('tsq.srvLoad.res', 'avg');   renderServerLoad(); });
			el('slResPeak').addEventListener('click', function () { savePref('tsq.srvLoad.res', 'peaks'); renderServerLoad(); });
			el('slResFull').addEventListener('click', function () { savePref('tsq.srvLoad.res', 'full');  renderServerLoad(); });
			el('slSqlCpu').addEventListener('change', function () { savePref('tsq.srvLoad.sqlCpu', String(el('slSqlCpu').checked)); renderServerLoad(); });
			el('slSqlCpuLbl').addEventListener('mouseenter', function () { showStatementCpuTip(el('slSqlCpuLbl')); });
			el('slSqlCpuLbl').addEventListener('mouseleave', function () { if (!isSourceMenuOpen()) hideSourceTip(); });

			var btn = el('slMetrics'), menu = el('slMenu');
			btn.addEventListener('click', function () {
				if (isServerLoadMenuOpen()) { closeServerLoadMenu(); return; }
				state.srvLoad.picker = false;
				renderServerLoadMenu();
				menu.style.display = 'block';
				btn.setAttribute('aria-expanded', 'true');
				var pad = 8, r = btn.getBoundingClientRect();
				menu.style.left = Math.round(Math.max(pad, Math.min(r.left, window.innerWidth - menu.offsetWidth - pad))) + 'px';
				menu.style.top  = Math.round(r.bottom + 2) + 'px';
			});
			menu.addEventListener('click', onServerLoadMenuClick);
			el('slBody').addEventListener('click', function (ev) {
				var rm = ev.target.closest('.tsq-sl-remove');
				if (rm) toggleServerLoadMetric(rm.getAttribute('data-id'));
			});
			document.addEventListener('mousedown', function (ev) {
				if (isServerLoadMenuOpen() && !btn.contains(ev.target) && !menu.contains(ev.target)) closeServerLoadMenu();
			});
			document.addEventListener('keydown', function (ev) {
				if (ev.key === 'Escape' && isServerLoadMenuOpen()) { closeServerLoadMenu(); btn.focus(); }
			});
			window.addEventListener('scroll', function (ev) {
				if (isServerLoadMenuOpen() && !(ev.target && menu.contains(ev.target))) closeServerLoadMenu();
			}, true);
		})();

		el('period').addEventListener('change', function () {
			var pKey = el('period').value;
			state.periodKey = pKey;

			if (pKey === 'all') {
				state.allRefined  = false;
				state.customStart = '';
				state.customEnd   = '';
				var activeD = activeMeta();
				if (activeD && applyAllAvailableFromData(activeD)) {
					return;
				}
				el('resetZoom').style.display = '';
				renderPeriodControls();
				fetchTopSql();
				return;
			}

			if (pKey === 'custom') {
				var cw = el('customWrap');
				if (cw) {
					cw.style.display = 'inline-flex';
					var now = new Date();
					var startDef = state.customStart || (state.data && state.data.startTime) || fmtLocalTs(new Date(now.getTime() - (state.hours || 4) * 3600000));
					var endDef   = (state.customEnd && state.customEnd !== 'now') ? state.customEnd : ((state.data && state.data.endTime) || fmtLocalTs(now));
					if (el('dtFrom')) el('dtFrom').value = toDatetimeLocalVal(startDef);
					if (el('dtTo'))   el('dtTo').value   = toDatetimeLocalVal(endDef);
				}
				return;
			}

			if (pKey === 'today') {
				var nowT = new Date();
				var startToday = new Date(nowT.getFullYear(), nowT.getMonth(), nowT.getDate(), 0, 0, 0);
				state.customStart = fmtLocalTs(startToday);
				state.customEnd   = 'now';
				el('resetZoom').style.display = '';
				renderPeriodControls();
				fetchTopSql();
				return;
			}

			if (pKey === 'yesterday') {
				var nowY = new Date();
				var yStart = new Date(nowY.getFullYear(), nowY.getMonth(), nowY.getDate() - 1, 0, 0, 0);
				var yEnd   = new Date(nowY.getFullYear(), nowY.getMonth(), nowY.getDate() - 1, 23, 59, 59);
				state.customStart = fmtLocalTs(yStart);
				state.customEnd   = fmtLocalTs(yEnd);
				el('resetZoom').style.display = '';
				renderPeriodControls();
				fetchTopSql();
				return;
			}

			if (pKey.indexOf('h:') === 0) {
				var newHrs = Number(pKey.slice(2)) || 4;
				state.hours        = newHrs;
				state.useDaysParam = (newHrs >= 48 && Math.abs((newHrs / 24) - Math.round(newHrs / 24)) < 0.001);
				state.customStart  = '';
				state.customEnd    = '';
				state.allRefined   = false;
				el('resetZoom').style.display = 'none';
				renderPeriodControls();
				fetchTopSql();
			}
		});

		// Shortcut button next to To field ONLY updates the To input value; Apply submits
		el('dtNow').addEventListener('click', function () {
			if (el('dtTo')) el('dtTo').value = toDatetimeLocalVal(fmtLocalTs(new Date()));
		});

		el('dtApply').addEventListener('click', function () {
			var fVal = fromDatetimeLocalVal(el('dtFrom') ? el('dtFrom').value : '', false);
			var tVal = fromDatetimeLocalVal(el('dtTo')   ? el('dtTo').value   : '', true);
			if (!fVal) return;
			state.periodKey   = 'custom';
			state.customStart = fVal;
			state.customEnd   = tVal || 'now';
			el('resetZoom').style.display = '';
			fetchTopSql();
		});

		el('vwWb').addEventListener('click',  function () { setViewMode('workbench'); });
		el('vwMat').addEventListener('click', function () { setViewMode('matrix');    });

		mountEl.querySelectorAll('.tsq-agg-btn').forEach(function (b) {
			b.addEventListener('click', function () {
				state.aggMode = b.getAttribute('data-agg');
				mountEl.querySelectorAll('.tsq-agg-btn').forEach(function (x) {
					x.classList.toggle('active', x.getAttribute('data-agg') === state.aggMode);
				});
				fetchTopSql();
			});
		});

		el('grpVar').addEventListener('change', function () {
			state.groupVariants = el('grpVar').checked;
			savePref('tsq.groupVariants', String(state.groupVariants));
			fetchTopSql();
		});

		el('newrows').addEventListener('change', function () {
			state.newRowsMode = el('newrows').value;
			fetchTopSql();
		});

		el('topn').addEventListener('change', function () {
			state.topN = Number(el('topn').value) || 25;
			fetchTopSql();
		});

		// ---- Filter bar + popover (just above the angle tabs) -----------------------------------
		function filterUserLabel() {
			var d = state.data;
			return d && d.vendor === 'sqlserver' ? 'Schema' : 'User';
		}
		function objFilterReason() {
			var d = state.data;
			if (!d || d.objectFilterSupported !== false) return '';
			return 'not recorded by ' + (d.dbVendor || d.vendor || 'this source') + (d.selectedSource ? ' (' + d.selectedSource + ')' : '');
		}
		/** The active filters as chips: { key, label, exclude, off (kept, but this source does not use it), sec (the popover section) } */
		function filterChips() {
			var f = state.filt, out = [], d = state.data;
			var usersOff = !!d && d.userFilterSupported === false;
			if (f.dbs.length)        out.push({ key: 'dbs',    sec: 'db',   label: 'Database: ' + f.dbs.join(', ') });
			if (f.xdbs.length)       out.push({ key: 'xdbs',   sec: 'db',   label: 'Database NOT: ' + f.xdbs.join(', '), exclude: true });
			if (f.users.length)      out.push({ key: 'users',  sec: 'user', label: filterUserLabel() + ': ' + f.users.join(', '), off: usersOff });
			if (f.xusers.length)     out.push({ key: 'xusers', sec: 'user', label: filterUserLabel() + ' NOT: ' + f.xusers.join(', '), exclude: true, off: usersOff });
			if (state.excludeOwnSql) out.push({ key: 'own',    sec: 'own',  label: 'Hide DbxTune SQL', exclude: true });
			if (f.obj)               out.push({ key: 'obj',    sec: 'obj',  label: 'Procedure / package ' + (f.objNot ? 'NOT ' : '') + 'contains: ' + f.obj, exclude: f.objNot, off: !!objFilterReason() });
			var onlyLbl = { planchg: 'Plan changed', literal: 'Literal SQL' };
			f.only.forEach(function (o) { out.push({ key: 'only:' + o, sec: 'only', label: 'Only: ' + onlyLbl[o] }); });
			if (f.inflight === 'only') out.push({ key: 'inflight', sec: 'only', label: 'Only: In-flight' });
			if (f.inflight === 'hide') out.push({ key: 'inflight', sec: 'only', label: 'In-flight: hidden', exclude: true });
			var unused = (d && Array.isArray(d.condUnused)) ? d.condUnused : [];
			f.conds.forEach(function (c, i) {
				if (c.v == null) return;
				out.push({ key: 'cond:' + i, sec: 'fig', cond: i, num: true, label: condLabel(c), off: unused.indexOf(condStr(c)) >= 0 });
			});
			return out;
		}
		function condMetricLabel(m) {
			var d = state.data;
			return m === 'rows' ? ((d && ROWS_LABELS[d.vendor]) || 'Rows') : getAngleLabel(m);
		}
		function condIsTime(m) { var a = ANGLES.find(function (x) { return x.id === m; }); return !!(a && a.isTime); }
		function condIsPages(m) { var pg = pageInfo(); return !!(pg && pg.angles.indexOf(m) >= 0); }
		/** The metric is recorded by the current source (unknown before the first answer: all are) */
		function condRecorded(m) {
			var d = state.data;
			if (!d || m === 'execs') return true;
			if (m === 'rows') return d.rowsRecorded !== false;
			return !Array.isArray(d.supportedAngles) || d.supportedAngles.indexOf(m) >= 0;
		}
		function condValText(c) {
			if (condIsTime(c.m)) return c.v < 1000 ? (Math.round(c.v * 100) / 100) + ' ms' : fmtDurationMs(c.v);
			return withMb(fmtCount(c.v), c.v, c.m, pageInfo());
		}
		function condLabel(c) {
			return (COND_TOTAL_ONLY.indexOf(c.m) >= 0 ? '' : (c.agg === 'avg' ? 'Avg ' : 'Total ')) + condMetricLabel(c.m) + ' ' + c.op + ' ' + condValText(c);
		}
		/** The value as it is shown in the input (short, and typed back the same) */
		function condInputText(c) {
			if (c.v == null) return '';
			var v = c.v;
			if (condIsTime(c.m)) return (v >= 1000 && v % 1000 === 0) ? (v / 1000) + 's' : String(v);
			if (v >= 1e9 && v % 1e9 === 0) return (v / 1e9) + 'G';
			if (v >= 1e6 && v % 1e6 === 0) return (v / 1e6) + 'M';
			if (v >= 1e3 && v % 1e3 === 0) return (v / 1e3) + 'K';
			return String(v);
		}
		/** What the user typed -> the stored unit (ms, pages, count); null = not a value. Times: ms s min h; counts: K M G; pages also KB MB GB */
		function condParseInput(text, m) {
			var x = /^([0-9]*[.,]?[0-9]+)\s*([a-z]*)$/.exec(String(text || '').trim().toLowerCase());
			if (!x) return null;
			var n = parseFloat(x[1].replace(',', '.')), u = x[2];
			if (condIsTime(m)) {
				var tm = { '': 1, ms: 1, s: 1000, sec: 1000, m: 60000, min: 60000, h: 3600000 };
				return tm[u] == null ? null : n * tm[u];
			}
			var cm = { '': 1, k: 1e3, m: 1e6, g: 1e9 };
			if (cm[u] != null) return n * cm[u];
			var pg = pageInfo(), bm = { kb: 1024, mb: 1048576, gb: 1073741824 };
			if (bm[u] != null && condIsPages(m) && pg && pg.bytes) return Math.round(n * bm[u] / pg.bytes);
			return null;
		}
		function renderFilterUi() {
			var chips = filterChips();
			var cnt = el('fltCnt'), box = el('fltChips');
			var used = chips.filter(function (c) { return !c.off; }).length;
			if (cnt) cnt.textContent = used ? ' (' + used + ')' : '';
			if (el('fltBtn')) el('fltBtn').classList.toggle('active', used > 0);
			if (!box) return;
			box.innerHTML = !chips.length
				? '<span class="tsq-flt-none">No filter: all statements of the period</span>'
				: chips.map(function (c) {
					return '<span class="tsq-flt-chip' + (c.exclude ? ' exc' : '') + (c.num ? ' num' : '') + (c.off ? ' off' : '') + '" data-sec="' + c.sec + '"' + (c.cond != null ? ' data-cond="' + c.cond + '"' : '') + ' title="' + (c.off ? 'Not used by this source (kept for the sources that have it). ' : '') + 'Click to change it in the Filter popover">'
						+ esc(c.label)
						+ '<button type="button" data-chip="' + esc(c.key) + '" title="Remove this filter">&times;</button></span>';
				}).join('')
				+ (chips.length > 1 ? '<button type="button" class="tsq-flt-clear" data-chip="__all" title="Remove all filters">Clear all</button>' : '');
		}
		/** A filter changed: remember it, URL; reload = a collector filter (database, users, DbxTune SQL, min executions) */
		function filterChanged(reload) {
			saveFilterPref(state.srv, state.filt);
			savePref('tsq.excludeOwnSql', String(state.excludeOwnSql));
			renderFilterUi();
			if (reload) {
				if (isFilterPopOpen()) { state.filtReload = true; return; } // when the popover closes
				fetchTopSql();
			} else {
				syncUrlIfPage();
				renderBody();
			}
		}
		function isFilterPopOpen() { var p = el('fltPop'); return !!p && p.style.display === 'block'; }
		function renderFilterPop() {
			var pop = el('fltPop'), f = state.filt, d = state.data || {};
			// Database: the same clicks as the users (only / not / off), by executions
			var dbx = d.databaseExecs || {};
			var dbs = (Array.isArray(d.databases) ? d.databases.slice() : []);
			// a chosen database that is not in the period any more is still listed (so it can be removed)
			f.dbs.concat(f.xdbs).forEach(function (x) { if (dbs.indexOf(x) < 0) dbs.push(x); });
			dbs.sort(function (a, b) { return (dbx[b] || 0) - (dbx[a] || 0) || a.localeCompare(b); });
			var dq = (pop.getAttribute('data-dq') || '').toLowerCase();
			var dbHtml = '<div class="tsq-flt-hint">Click: only this one, again: not this one, again: off (the shares are of the databases left)</div>'
				+ (dbs.length > 10 ? '<input type="text" class="tsq-input tsq-flt-uq" data-f="dq" placeholder="Find database..." value="' + esc(dq) + '">' : '')
				+ '<div class="tsq-flt-users">'
				+ (dbs.length === 0 ? '<span class="tsq-flt-hint">' + (state.data ? 'No database recorded in the period.' : 'Loading...') + '</span>' : '')
				+ dbs.filter(function (x) { return !dq || x.toLowerCase().indexOf(dq) >= 0; }).map(function (x) {
					var st = f.dbs.indexOf(x) >= 0 ? 'inc' : f.xdbs.indexOf(x) >= 0 ? 'exc' : '';
					return '<button type="button" class="tsq-flt-u ' + st + '" data-db="' + esc(x) + '" title="' + (st === 'inc' ? 'Only this one (click: not this one)' : st === 'exc' ? 'Not this one (click: off)' : 'Click: only this one') + '">'
						+ '<span class="tsq-flt-mark">' + (st === 'inc' ? '&#10003;' : st === 'exc' ? '&#10007;' : '') + '</span>'
						+ '<span class="tsq-flt-name">' + esc(x) + '</span>'
						+ '<span class="tsq-flt-hint">' + (dbx[x] ? fmtCount(dbx[x]) + ' execs' : '') + '</span></button>';
				}).join('')
				+ '</div>';
			// Users
			var users = Array.isArray(d.users) ? d.users.slice() : [];
			// a chosen user that is not in the period any more is still listed (so it can be removed)
			f.users.concat(f.xusers).forEach(function (u) { if (!users.some(function (x) { return x.name === u; })) users.push({ name: u, execs: 0 }); });
			var uq = (pop.getAttribute('data-uq') || '').toLowerCase();
			var userHtml = (d.userFilterSupported === false
					? '<span class="tsq-flt-hint">Not recorded by ' + esc(d.dbVendor || d.vendor || 'this source') + (d.selectedSource ? ' (' + esc(d.selectedSource) + ')' : '') + '</span>'
					: '<div class="tsq-flt-hint">Click: only this one, again: not this one, again: off</div>'
						+ (users.length > 10 ? '<input type="text" class="tsq-input tsq-flt-uq" data-f="uq" placeholder="Find ' + esc(filterUserLabel().toLowerCase()) + '..." value="' + esc(uq) + '">' : '')
						+ '<div class="tsq-flt-users">'
						+ (users.length === 0 ? '<span class="tsq-flt-hint">' + (state.data ? 'No ' + esc(filterUserLabel().toLowerCase()) + ' recorded in the period.' : 'Loading...') + '</span>' : '')
						+ users.filter(function (u) { return !uq || u.name.toLowerCase().indexOf(uq) >= 0; }).map(function (u) {
							var st = f.users.indexOf(u.name) >= 0 ? 'inc' : f.xusers.indexOf(u.name) >= 0 ? 'exc' : '';
							return '<button type="button" class="tsq-flt-u ' + st + '" data-u="' + esc(u.name) + '" title="' + (st === 'inc' ? 'Only this one (click: not this one)' : st === 'exc' ? 'Not this one (click: off)' : 'Click: only this one') + '">'
								+ '<span class="tsq-flt-mark">' + (st === 'inc' ? '&#10003;' : st === 'exc' ? '&#10007;' : '') + '</span>'
								+ '<span class="tsq-flt-name">' + esc(u.name) + '</span>'
								+ '<span class="tsq-flt-hint">' + (u.execs ? fmtCount(u.execs) + ' execs' : '') + '</span></button>';
						}).join('')
						+ '</div>');
			// Procedure / package (only where the source records one)
			var objWhy = objFilterReason();
			var objHtml = '<div class="tsq-flt-row"><select class="tsq-select" data-f="objNot"' + (objWhy ? ' disabled' : '') + '><option value="0"' + (f.objNot ? '' : ' selected') + '>contains</option><option value="1"' + (f.objNot ? ' selected' : '') + '>does not contain</option></select>'
				+ '<input type="text" class="tsq-input" data-f="obj" value="' + esc(f.obj) + '" placeholder="procedure / package"' + (objWhy ? ' disabled' : '') + '></div>';
			// Figures: one row per condition
			var figHtml = f.conds.map(function (c, i) {
				var totOnly = COND_TOTAL_ONLY.indexOf(c.m) >= 0;
				return '<div class="tsq-flt-cond" data-i="' + i + '">'
					+ '<select class="tsq-select" data-c="m" title="The figure">' + COND_METRICS.map(function (m) {
						var rec = condRecorded(m);
						return '<option value="' + m + '"' + (m === c.m ? ' selected' : '') + (rec || m === c.m ? '' : ' disabled') + '>' + esc(condMetricLabel(m)) + (rec ? '' : ' (not recorded)') + '</option>';
					}).join('') + '</select>'
					+ '<span class="tsq-flt-seg"><button type="button" data-c="agg" data-v="total" class="' + (c.agg === 'total' || totOnly ? 'on' : '') + '" title="The sum over the period">Total</button>'
					+   '<button type="button" data-c="agg" data-v="avg" class="' + (c.agg === 'avg' && !totOnly ? 'on' : '') + '"' + (totOnly ? ' disabled title="Only a total"' : ' title="Per execution"') + '>Avg</button></span>'
					+ '<select class="tsq-select" data-c="op"><option value=">"' + (c.op === '>' ? ' selected' : '') + '>&gt;</option><option value="<"' + (c.op === '<' ? ' selected' : '') + '>&lt;</option></select>'
					+ '<input type="text" class="tsq-input" data-c="v" value="' + esc(condInputText(c)) + '" placeholder="value" title="' + (condIsTime(c.m) ? 'ms, or with a unit: 2s, 1.5min, 1h' : 'A count, or with K / M / G' + (condIsPages(c.m) ? ', or a size: 500MB, 2GB' : '')) + '">'
					+ '<span class="tsq-flt-unit">' + (condIsTime(c.m) ? 'ms' : condIsPages(c.m) ? 'pages' : '') + '</span>'
					+ '<button type="button" class="tsq-flt-rm" data-c="rm" title="Remove this condition">&times;</button>'
					+ '</div>';
			}).join('')
				+ '<div class="tsq-flt-row"><button type="button" class="tsq-flt-add" data-act="addc">+ Add condition</button><span class="tsq-flt-hint">all must be true; the shares stay of all statements</span></div>';
			var onlyLbl = { planchg: 'plan changes', literal: 'Literal SQL' };
			var onlySum = f.only.map(function (o) { return onlyLbl[o]; }).concat(f.inflight === 'only' ? ['in-flight'] : f.inflight === 'hide' ? ['in-flight hidden'] : []);
			var inflTip = { show: 'Statements still running (CmActiveStatements) are added, with an IN-FLIGHT badge', hide: 'Statements still running are not read', only: 'Only the statements still running' };
			var nUsed = activeConds(f).length;
			var secs = [
				{ id: 'db',   title: 'Database', sum: (f.dbs.length || f.xdbs.length) ? [f.dbs.length ? 'only ' + f.dbs.join(', ') : '', f.xdbs.length ? 'not ' + f.xdbs.join(', ') : ''].filter(Boolean).join('; ') : 'all', body: dbHtml },
				{ id: 'user', title: filterUserLabel(), dis: d.userFilterSupported === false, sum: d.userFilterSupported === false ? 'not recorded' : (f.users.length || f.xusers.length) ? [f.users.length ? 'only ' + f.users.join(', ') : '', f.xusers.length ? 'not ' + f.xusers.join(', ') : ''].filter(Boolean).join('; ') : 'all', body: userHtml },
				{ id: 'own',  title: 'DbxTune SQL', sum: state.excludeOwnSql ? 'hidden' : 'shown', body:
					'<label class="tsq-flt-cb"><input type="checkbox" data-f="own"' + (state.excludeOwnSql ? ' checked' : '') + '> Hide the SQL DbxTune itself runs to monitor the server <span class="tsq-flt-hint">(statements with a comment like /* ' + esc(d.appName || 'SqlServerTune') + ':CmXxx */)</span></label>' },
				{ id: 'obj',  title: 'Procedure / package', dis: !!objWhy, sum: objWhy || (f.obj ? (f.objNot ? 'does not contain ' : 'contains ') + f.obj : '—'), body: objHtml },
				{ id: 'only', title: 'Only statements', sum: onlySum.length ? onlySum.join(', ') : '—', body:
					[['planchg', 'with plan changes (2+ plans)'], ['literal', 'with Literal SQL', d.vendor === 'sqlserver']]
						.filter(function (o) { return o[2] !== false; })
						.map(function (o) { return '<label class="tsq-flt-cb"><input type="checkbox" data-only="' + o[0] + '"' + (f.only.indexOf(o[0]) >= 0 ? ' checked' : '') + '> ' + o[1] + '</label>'; }).join('')
					+ '<div class="tsq-flt-row" style="align-items:center;margin-top:4px;">Running now (in-flight): <span class="tsq-flt-seg">'
					+ ['show', 'hide', 'only'].map(function (v) {
						return '<button type="button" data-infl="' + v + '" class="' + (f.inflight === v ? 'on' : '') + '" title="' + inflTip[v] + '">' + v.charAt(0).toUpperCase() + v.slice(1) + '</button>';
					}).join('') + '</span></div>'
					+ '<div class="tsq-flt-hint">' + inflTip[f.inflight] + (f.inflight === 'hide' ? '' : ' (plan-cache figures only change when an execution ends)') + '</div>' },
				{ id: 'fig',  title: 'Figures', sum: nUsed ? nUsed + ' condition' + (nUsed > 1 ? 's' : '') : '—', body: figHtml }
			];
			pop.innerHTML = secs.map(function (x) {
				var open = !!state.fltOpen[x.id];
				return '<div class="tsq-flt-sec' + (open ? ' open' : '') + '" data-sec="' + x.id + '">'
					+ '<div class="tsq-flt-h tsq-flt-fold' + (x.dis ? ' tsq-flt-dis' : '') + '" data-fold="' + x.id + '" title="' + (open ? 'Fold' : 'Open') + '">'
					+   '<span class="tsq-flt-caret">' + (open ? '&#9662;' : '&#9656;') + '</span> ' + esc(x.title)
					+   ' <span class="tsq-flt-sum">' + esc(x.sum) + '</span></div>'
					+ (open ? '<div class="tsq-flt-body">' + x.body + '</div>' : '')
					+ '</div>';
			}).join('')
				+ '<div class="tsq-flt-foot"><span class="tsq-flt-hint">Database, ' + esc(filterUserLabel()) + ', DbxTune SQL, Figures and hiding running statements: the collector re-reads the period when this closes. The others filter the rows shown (the top ' + state.topN + ').</span>'
				+   '<span><button type="button" class="tsq-btn tsq-btn-xs" data-act="clear">Clear all</button> <button type="button" class="tsq-btn tsq-btn-xs tsq-btn-primary" data-act="close">Close</button></span></div>';
			}
		/** @param sec optional: open, scroll to and mark that section (a chip was clicked); condIdx: that condition row of Figures */
		function openFilterPop(sec, condIdx) {
			var btn = el('fltBtn'), pop = el('fltPop'), f = state.filt;
			pop.setAttribute('data-uq', '');
			pop.setAttribute('data-dq', '');
			// the sections with a filter are open, the others folded (one line with their value)
			state.fltOpen = { db: !!(f.dbs.length || f.xdbs.length), user: !!(f.users.length || f.xusers.length), own: state.excludeOwnSql, obj: !!f.obj, only: f.only.length > 0 || f.inflight !== 'show', fig: f.conds.length > 0 };
			if (sec) state.fltOpen[sec] = true;
			renderFilterPop();
			pop.style.display = 'block';
			btn.setAttribute('aria-expanded', 'true');
			var pad = 8, r = btn.getBoundingClientRect();
			pop.style.left = Math.round(Math.max(pad, Math.min(r.left, window.innerWidth - pop.offsetWidth - pad))) + 'px';
			var top = r.bottom + 2;
			if (top + pop.offsetHeight > window.innerHeight - pad && r.top - pop.offsetHeight - 2 >= pad) top = r.top - pop.offsetHeight - 2; // no room below: above the button
			pop.style.top = Math.round(top) + 'px';
			var s = sec ? pop.querySelector(condIdx != null ? '.tsq-flt-cond[data-i="' + condIdx + '"]' : '[data-sec="' + sec + '"]') : null;
			if (s) {
				s.scrollIntoView({ block: 'nearest' });
				s.classList.add('tsq-flt-hl');
				setTimeout(function () { s.classList.remove('tsq-flt-hl'); }, 1200);
			}
		}
		function closeFilterPop() {
			var pop = el('fltPop');
			if (!isFilterPopOpen()) return;
			pop.style.display = 'none';
			el('fltBtn').setAttribute('aria-expanded', 'false');
			if (state.filtReload) { state.filtReload = false; fetchTopSql(); }
		}
		(function () {
			var btn = el('fltBtn'), pop = el('fltPop');
			btn.addEventListener('click', function () { if (isFilterPopOpen()) closeFilterPop(); else openFilterPop(); });
			pop.addEventListener('click', function (ev) {
				var f = state.filt;
				var dbb = ev.target.closest('[data-db]');
				if (dbb) { // off -> only -> not -> off
					var dn = dbb.getAttribute('data-db');
					if (f.dbs.indexOf(dn) >= 0)       { f.dbs.splice(f.dbs.indexOf(dn), 1); f.xdbs.push(dn); }
					else if (f.xdbs.indexOf(dn) >= 0) { f.xdbs.splice(f.xdbs.indexOf(dn), 1); }
					else                              { f.dbs.push(dn); }
					renderFilterPop();
					filterChanged(true);
					return;
				}
				var ub = ev.target.closest('[data-u]');
				if (ub) { // off -> only -> not -> off
					var u = ub.getAttribute('data-u');
					if (f.users.indexOf(u) >= 0)       { f.users.splice(f.users.indexOf(u), 1); f.xusers.push(u); }
					else if (f.xusers.indexOf(u) >= 0) { f.xusers.splice(f.xusers.indexOf(u), 1); }
					else                               { f.users.push(u); }
					renderFilterPop();
					filterChanged(true);
					return;
				}
				var ib = ev.target.closest('[data-infl]');
				if (ib) { // Show <-> Only: the rows shown; to or from Hide: the collector reads them or not
					var nInfl = ib.getAttribute('data-infl'), wasHide = f.inflight === 'hide';
					f.inflight = nInfl;
					renderFilterPop();
					filterChanged(wasHide !== (nInfl === 'hide'));
					return;
				}
				var fb = ev.target.closest('[data-fold]');
				if (fb) {
					var fid = fb.getAttribute('data-fold');
					state.fltOpen[fid] = !state.fltOpen[fid];
					renderFilterPop();
					return;
				}
				var cb = ev.target.closest('.tsq-flt-cond [data-c]');
				if (cb && (cb.getAttribute('data-c') === 'agg' || cb.getAttribute('data-c') === 'rm')) {
					var ci = parseInt(cb.closest('.tsq-flt-cond').getAttribute('data-i'), 10), cc = f.conds[ci];
					if (cb.getAttribute('data-c') === 'rm') f.conds.splice(ci, 1);
					else cc.agg = cb.getAttribute('data-v');
					renderFilterPop();
					filterChanged(cc.v != null);
					return;
				}
				var ab = ev.target.closest('[data-act]');
				if (ab && ab.getAttribute('data-act') === 'addc') {
					f.conds.push({ agg: 'avg', m: 'elapsed', op: '>', v: null });
					renderFilterPop();
					var rowsEl = pop.querySelectorAll('.tsq-flt-cond [data-c="v"]');
					if (rowsEl.length) rowsEl[rowsEl.length - 1].focus();
					return;
				}
				if (ab && ab.getAttribute('data-act') === 'close') closeFilterPop();
				if (ab && ab.getAttribute('data-act') === 'clear') {
					var srvSide = f.dbs.length || f.xdbs.length || f.users.length || f.xusers.length || activeConds(f).length || state.excludeOwnSql || f.inflight === 'hide';
					state.filt = emptyFilter();
					state.excludeOwnSql = false;
					renderFilterPop();
					filterChanged(srvSide);
				}
			});
			pop.addEventListener('change', function (ev) {
				var t = ev.target, f = state.filt, k = t.getAttribute('data-f');
				var crow = t.closest('.tsq-flt-cond');
				if (crow) {
					var c = f.conds[parseInt(crow.getAttribute('data-i'), 10)], was = c.v != null, kc = t.getAttribute('data-c');
					if (kc === 'm') {
						var wasTime = condIsTime(c.m);
						c.m = t.value;
						if (COND_TOTAL_ONLY.indexOf(c.m) >= 0) c.agg = 'total';
						if (wasTime !== condIsTime(c.m)) c.v = null; // ms <-> a count: the number means something else
					} else if (kc === 'op') {
						c.op = t.value;
					} else if (kc === 'v') {
						var nv = t.value.trim() === '' ? null : condParseInput(t.value, c.m);
						if (t.value.trim() !== '' && nv == null) { t.classList.add('tsq-flt-bad'); t.title = 'Not a value: ' + (condIsTime(c.m) ? '500, 2s, 1.5min, 1h' : '1000, 10K, 1M' + (condIsPages(c.m) ? ', 500MB' : '')); return; }
						c.v = nv;
					}
					renderFilterPop();
					filterChanged(was || c.v != null);
					return;
				}
				if (t.hasAttribute('data-only')) {
					var o = t.getAttribute('data-only');
					f.only = f.only.filter(function (x) { return x !== o; });
					if (t.checked) f.only.push(o);
					filterChanged(false);
				} else if (k === 'objNot') {
					f.objNot = t.value === '1';
					filterChanged(false);
				} else if (k === 'own') {
					state.excludeOwnSql = t.checked;
					filterChanged(true);
				}
			});
			pop.addEventListener('input', function (ev) {
				var t = ev.target;
				if (t.getAttribute('data-f') === 'obj') { state.filt.obj = t.value; filterChanged(false); }
				if (t.getAttribute('data-f') === 'uq' || t.getAttribute('data-f') === 'dq') {
					pop.setAttribute('data-' + t.getAttribute('data-f'), t.value);
					var pos = t.selectionStart;
					renderFilterPop();
					var nq = pop.querySelector('[data-f="' + t.getAttribute('data-f') + '"]');
					if (nq) { nq.focus(); nq.setSelectionRange(pos, pos); }
				}
			});
			el('fltChips').addEventListener('click', function (ev) {
				var b = ev.target.closest('[data-chip]');
				if (!b) { // the chip itself: open the popover at its section
					var c = ev.target.closest('.tsq-flt-chip');
					if (c) openFilterPop(c.getAttribute('data-sec'), c.hasAttribute('data-cond') ? c.getAttribute('data-cond') : null);
					return;
				}
				var k = b.getAttribute('data-chip'), f = state.filt, reload = false;
				if (k === '__all')          { reload = f.dbs.length || f.xdbs.length || f.users.length || f.xusers.length || activeConds(f).length || state.excludeOwnSql || f.inflight === 'hide'; state.filt = emptyFilter(); state.excludeOwnSql = false; }
				else if (k === 'dbs')       { f.dbs  = []; reload = true; }
				else if (k === 'xdbs')      { f.xdbs = []; reload = true; }
				else if (k === 'own')       { state.excludeOwnSql = false; reload = true; }
				else if (k === 'users')     { f.users  = []; reload = true; }
				else if (k === 'xusers')    { f.xusers = []; reload = true; }
				else if (k.indexOf('cond:') === 0) { f.conds.splice(parseInt(k.slice(5), 10), 1); reload = true; }
				else if (k === 'obj')       { f.obj = ''; f.objNot = false; }
				else if (k === 'inflight')  { reload = f.inflight === 'hide'; f.inflight = 'show'; }
				else if (k.indexOf('only:') === 0) { var o = k.slice(5); f.only = f.only.filter(function (x) { return x !== o; }); }
				if (isFilterPopOpen()) renderFilterPop();
				filterChanged(!!reload);
			});
			document.addEventListener('mousedown', function (ev) {
				if (isFilterPopOpen() && !btn.contains(ev.target) && !pop.contains(ev.target) && !el('fltChips').contains(ev.target)) closeFilterPop();
			});
			document.addEventListener('keydown', function (ev) {
				if (ev.key === 'Escape' && isFilterPopOpen()) { closeFilterPop(); btn.focus(); }
			});
			renderFilterUi();
		})();

		el('search').addEventListener('input', function () {
			state.search = el('search').value;
			renderBody();
		});

		el('listSrc').addEventListener('mouseenter', function () { if (!isSourceMenuOpen()) showListSourceTip(el('listSrc')); });
		el('listSrc').addEventListener('mouseleave', function () { if (!isSourceMenuOpen()) hideSourceTip(); });

		el('refresh').addEventListener('click', function () { fetchTopSql(); });
		document.addEventListener('dbx-local-mode', function () { applyOfflineSpan(); }); // /login-check came after the first response
		el('export').addEventListener('click',  function () { exportStandaloneHtml(); });
		el('help').addEventListener('click',    function () { showHelpModal(mountEl); });

		el('resetZoom').addEventListener('click', function () {
			state.periodKey   = 'h:' + (state.hours || 4);
			state.customStart = '';
			state.customEnd   = '';
			el('resetZoom').style.display = 'none';
			renderPeriodControls();
			fetchTopSql();
		});

		var syncGraphBtn = el('syncGraph');
		if (syncGraphBtn) {
			syncGraphBtn.addEventListener('click', function () {
				var gCtx = resolveGraphPageContext();
				if (gCtx.srv && gCtx.srv !== state.srv) {
					state.srv = gCtx.srv;
					if (el('srv')) el('srv').value = gCtx.srv;
				}
				if (gCtx.startTime) {
					state.periodKey   = 'custom';
					state.customStart = gCtx.startTime;
					state.customEnd   = gCtx.endTime || 'now';
					el('resetZoom').style.display = '';
				} else if (gCtx.hours) {
					state.hours       = gCtx.hours;
					state.periodKey   = 'h:' + gCtx.hours;
					state.customStart = '';
					state.customEnd   = '';
					el('resetZoom').style.display = 'none';
				}
				renderPeriodControls();
				fetchTopSql();
			});
		}

		bindTimelineBrush();
		renderPeriodControls();
		setViewMode(state.viewMode);

		window.addEventListener('resize', function () {
			closeSourceMenu();
			closeServerLoadMenu();
			drawTimeline();
			applyTableWrapMaxHeight(state.viewMode === 'matrix' ? el('matBody') : el('tbody'));
			var rows = getVisibleRows();
			var sel  = rows.find(function (r) { return r.key === state.selectedKey; });
			if (sel) {
				var dk = state.srv + '|' + (sel.dbname || '') + '|' + sel.statementId;
				initInspectorSparklines(sel, state.detailCache[dk]);
			}
		});
		if (typeof DbxTheme !== 'undefined' && typeof DbxTheme.onChange === 'function') {
			DbxTheme.onChange(function () {
				drawTimeline();
				renderWorkbenchTable(getVisibleRows());
				renderInspector();
			});
		}

		loadSessions(function () {
			if (state.customStart || state.periodKey === 'all') el('resetZoom').style.display = '';
			fetchTopSql();
		});

		return {
			refresh: fetchTopSql,
			redraw:  function () { drawTimeline(); },
			/** Closes an open dropdown (Server Load metrics, Source); true when one was open (ESC: one layer per keypress) */
			closePopup: function () {
				if (isServerLoadMenuOpen()) { closeServerLoadMenu(); return true; }
				if (isSourceMenuOpen())     { closeSourceMenu();     return true; }
				return false;
			},
			applyGraphContext: function (gCtx) {
				if (!gCtx) return;
				if (gCtx.srv && gCtx.srv !== state.srv) {
					state.srv = gCtx.srv;
					if (el('srv')) el('srv').value = gCtx.srv;
				}
				if (gCtx.startTime) {
					state.periodKey   = 'custom';
					state.customStart = gCtx.startTime;
					state.customEnd   = gCtx.endTime || 'now';
					el('resetZoom').style.display = '';
				} else if (gCtx.hours) {
					state.hours       = gCtx.hours;
					state.periodKey   = 'h:' + gCtx.hours;
					state.customStart = '';
					state.customEnd   = '';
					el('resetZoom').style.display = 'none';
				}
				renderPeriodControls();
				fetchTopSql();
			}
		};
	}

	// =========================================================================
	// Standalone Page Initializer (/top-sql.html)
	// =========================================================================

	function initPage(selector) {
		var sp       = new URLSearchParams(window.location.search);
		var rawDays  = (sp.get('days') || sp.get('lastDays') || '').trim();
		var rawHours = (sp.get('hours') || sp.get('lastHours') || '').trim();
		var rawPer   = (sp.get('period') || '').trim().toLowerCase();
		var isAll    = rawDays.toLowerCase() === 'all' || rawHours.toLowerCase() === 'all' || rawPer === 'all';
		var daysNum  = (!isAll && rawDays) ? Number(rawDays) : 0;
		var hoursVal = (daysNum > 0) ? (daysNum * 24) : (rawHours ? Number(rawHours) : 4);
		if (!hoursVal || isNaN(hoursVal) || hoursVal <= 0) hoursVal = 4;

		return createInstance({
			container:    selector || '#tsq-app',
			mode:         'page',
			srv:          sp.get('srv')       || '',
			hours:        hoursVal,
			useDaysParam: daysNum > 0,
			periodKey:    isAll ? 'all' : '',
			offlineSpan:  !rawDays && !rawHours && !rawPer && !sp.get('startTime'),
			startTime:    sp.get('startTime') || '',
			endTime:      sp.get('endTime')   || '',
			rankBy:       sp.get('rankBy')    || 'share',
			aggMode:      sp.get('aggMode')   || 'total',
			viewMode:     sp.get('view')      || 'workbench',
			source:       sp.get('source')       || 'auto',
			groupVariants: sp.get('groupVariants') || '',
			filter:       ['dbs', 'xdbs', 'dbname', 'users', 'xusers', 'obj', 'only', 'inflight', 'cond', 'minExecs'].some(function (k) { return sp.has(k); }) ? filterFromParams(function (k) { return sp.get(k); }) : null,
			compare:      sp.get('compare')      || 'none',
			cmpStart:     sp.get('cmpStartTime') || ''
		});
	}

	// =========================================================================
	// Floating Panel & Tools Link Integration on graph.html
	// =========================================================================

	var _panelInst = null;
	var _panelInitDone = false;

	function initGraphPanelIfPresent() {
		var panel = document.getElementById('top-sql-panel');
		if (!panel || _panelInitDone) return;
		_panelInitDone = true;

		if (typeof DbxTheme !== 'undefined' && typeof DbxTheme.panelMode === 'function') {
			DbxTheme.panelMode({
				key:   'topSql',
				mount: '#top-sql-theme',
				apply: function (eff) {
					panel.setAttribute('data-tsq-theme', eff);
					var body = document.getElementById('top-sql-body');
					if (body) body.setAttribute('data-tsq-theme', eff);
					if (_panelInst) _panelInst.redraw();
				}
			});
		}

		// Size and position in % of the browser window, so resizing the browser resizes and moves the panel with it.
		// Remembered per screen resolution (normal size + full screen on/off).
		var geomKey = 'tsq.panel.geom.' + screen.width + 'x' + screen.height;
		var geom = null;
		try { geom = JSON.parse(localStorage.getItem(geomKey) || 'null'); } catch (e) { geom = null; }
		function toPct(px, total) { return Math.round(px / total * 10000) / 100; }
		function pctGeom(left, top, width, height) {
			var vw = document.documentElement.clientWidth;  // what % of a position:fixed element is of (no scrollbar)
			var vh = document.documentElement.clientHeight;
			var w = Math.min(toPct(width,  vw), 100);
			var h = Math.min(toPct(height, vh), 100);
			return { left: Math.max(0, Math.min(toPct(left, vw), Math.round((100 - w) * 100) / 100)), width:  w,
			         top:  Math.max(0, Math.min(toPct(top,  vh), Math.round((100 - h) * 100) / 100)), height: h };
		}
		function applyGeom() {
			panel.style.left   = geom.left   + '%';
			panel.style.top    = geom.top    + '%';
			panel.style.width  = geom.width  + '%';
			panel.style.height = geom.height + '%';
		}
		if (geom && geom.width > 0 && geom.height > 0) {
			if (geom.unit !== '%') { // saved in pixels (before 2026-12-08)
				var full0 = geom.full;
				geom = pctGeom(geom.left, geom.top, geom.width, geom.height);
				geom.full = full0;
				geom.unit = '%';
			}
			applyGeom();
		}
		function saveGeom() {
			var full = panel.classList.contains('tsq-panel-full');
			var g = full && geom ? geom : pctGeom(panel.offsetLeft, panel.offsetTop, panel.offsetWidth, panel.offsetHeight);
			geom = { left: g.left, top: g.top, width: g.width, height: g.height, full: full, unit: '%' };
			try { localStorage.setItem(geomKey, JSON.stringify(geom)); } catch (e) { /* private mode */ }
			if (!full) applyGeom(); // jQuery UI drag/resize leaves pixels: back to %
		}

		var hasJqUi = !!(window.jQuery && jQuery.fn && jQuery.fn.draggable && jQuery.fn.resizable);
		if (hasJqUi) {
			jQuery(panel).draggable({ handle: '#top-sql-header', containment: 'window', cancel: 'button, a, input, select, #top-sql-theme', stop: saveGeom })
				.resizable({
					handles:   'n, e, s, w, ne, se, sw, nw',
					minWidth:  680,
					minHeight: 380,
					stop: function () { saveGeom(); if (_panelInst) _panelInst.redraw(); }
				});
		}

		// Full screen: the header button, or a double-click on the header
		setPanelFull = function (on) {
			if (!geom || !geom.full) saveGeom(); // keep the normal size to come back to
			panel.classList.toggle('tsq-panel-full', on);
			if (hasJqUi) {
				jQuery(panel).draggable(on ? 'disable' : 'enable');
				jQuery(panel).resizable(on ? 'disable' : 'enable');
			}
			var btn = document.getElementById('top-sql-max');
			if (btn) {
				btn.querySelector('i').className = on ? 'fa fa-compress' : 'fa fa-expand';
				btn.title = on ? 'Normal size (or double-click the header)' : 'Full screen (or double-click the header)';
			}
			saveGeom();
			if (_panelInst) _panelInst.redraw();
		};
		document.getElementById('top-sql-header').addEventListener('dblclick', function (ev) {
			if (ev.target.closest('button, a, input, select, #top-sql-theme')) return;
			setPanelFull(!panel.classList.contains('tsq-panel-full'));
		});
		if (geom && geom.full) setPanelFull(true);
	}

	var setPanelFull = function () {};

	function toggleGraphPanelFull() {
		var panel = document.getElementById('top-sql-panel');
		if (panel) setPanelFull(!panel.classList.contains('tsq-panel-full'));
	}

	function toggleGraphPanel() {
		var panel = document.getElementById('top-sql-panel');
		if (!panel) return;
		initGraphPanelIfPresent();

		var isOpen = panel.style.display === 'flex';
		if (isOpen) {
			panel.style.display = 'none';
			return;
		}
		panel.style.display = 'flex';
		if (window.dbxNextTopZ) panel.style.zIndex = dbxNextTopZ(); // on top of the other graph.html panels
		var gCtx = resolveGraphPageContext();
		if (!_panelInst) {
			_panelInst = createInstance({
				container: '#top-sql-body',
				mode:      'panel',
				rankBy:    loadPref('tsq.rankBy', 'share'), // the last used angle (Elapsed Time, CPU Time...)
				srv:       gCtx.srv,
				hours:     gCtx.hours || 4,
				startTime: gCtx.startTime || '',
				endTime:   gCtx.endTime   || ''
			});
		} else {
			_panelInst.applyGraphContext(gCtx);
		}
	}

	function closeGraphPanel() {
		var panel = document.getElementById('top-sql-panel');
		if (panel) panel.style.display = 'none';
	}

	/** ESC on graph.html (dbxShowplan.js _initGlobalEscClose): the Help dialog, then an open dropdown, then the panel */
	function escCloseGraphPanel() {
		var help = document.getElementById('tsq-help-modal');
		if (help) { help.remove(); return; }
		if (_panelInst && _panelInst.closePopup()) return;
		closeGraphPanel();
	}

	function buildGraphPageTopSqlUrl() {
		var gCtx = resolveGraphPageContext();
		var qs = new URLSearchParams();
		if (gCtx.srv) qs.set('srv', gCtx.srv);
		if (gCtx.startTime) {
			qs.set('startTime', gCtx.startTime);
			if (gCtx.endTime) qs.set('endTime', gCtx.endTime);
		} else if (gCtx.hours) {
			qs.set('hours', String(gCtx.hours));
		}
		return '/top-sql.html?' + qs.toString();
	}

	return {
		createInstance:          createInstance,
		initPage:                initPage,
		toggleGraphPanel:        toggleGraphPanel,
		closeGraphPanel:         closeGraphPanel,
		escCloseGraphPanel:      escCloseGraphPanel,
		toggleGraphPanelFull:    toggleGraphPanelFull,
		buildGraphPageTopSqlUrl: buildGraphPageTopSqlUrl
	};
})();

window.topSqlToggle = function () { DbxTopSql.toggleGraphPanel(); };
window.topSqlClose  = function () { DbxTopSql.closeGraphPanel();  };
window.topSqlFullScreen = function () { DbxTopSql.toggleGraphPanelFull(); };
window.openTopSqlFromGraphPage = function (ev) {
	var url = DbxTopSql.buildGraphPageTopSqlUrl();
	if (ev && ev.currentTarget && ev.currentTarget.tagName === 'A') {
		ev.currentTarget.href = url;
	}
	return true;
};

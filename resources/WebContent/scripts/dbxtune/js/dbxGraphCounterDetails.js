/** dbxGraphCounterDetails.js — Counter Details panel for graph.html */
// CM Detail Panel state
var _cmSrvName      = null;
var _cmGraphSrvName = null;  // server of the graph last clicked -- used when the panel is opened via its button
var _cmTimestamp    = null;
var _cmGroup        = null;
var _cmName         = null;
var _cmType         = 'rate';
var _cmHideZero     = false;  // hide rows where all diff/rate values are 0
var _cmShowAll      = false;  // Append CMs: show all records from session start
var _cmListData     = null;
var _cmNoDataRetryDone = false;  // true after one auto-retry for the timing-race case
var _cmCurrentData      = null;   // last fetched data result (for re-filtering without re-fetching)
var _cmFilter           = '';     // current filter string
var _cmPostponeInterval = null;   // setInterval handle for live postpone countdown
var _cmPostponeFallback = false;  // true during the one-shot retry with lastSampleMs
var _cmForceRequestedKey = null;  // 'srv|cm|lastSampleMs' for which "Force collect" was requested
var _cmDismissedConfigWarnings = {}; // 'srv|cm' -> true when user dismissed the configWarnings banner for this session
var _cmRenderedRun       = null;  // {key:'srv|cm|type', lastRunMs} of the rendered data, ONLY when it was the CM's latest sample (see _cmCanSkipLiveLoad)
var _cmForceNowPoll      = null;  // setInterval handle: after "Collect now", poll until the new sample is stored
var _scrPfx = screen.width + 'x' + screen.height + '_'; // screen-size prefix for size/position localStorage keys
var _cmTrendCache   = null;  // cached /api/graphs response (all graphs for this server)
var _cmSplitInstance = null; // current Split.js instance (destroyed + recreated on layout change)
var _cmSplitDir      = null; // 'horizontal' | 'vertical' | null (no split) — the layout _cmSplitInstance was built for
var _cmSplitLoadedCm = null; // cmName the current split layout/table-wrap sizing was last reset for
// True while cmDetailRenderFiltered() is programmatically restoring scroll position — the scroll-save
// listener ignores 'scroll' events while this is set, see cmDetailRenderFiltered()/cmDetailToggle().
var _cmRestoringScroll = false;
// Monotonically increasing token — lets a cmDetailLoadData() async callback detect that a
// newer call has since superseded it (see cmDetailLoadData()) so a slow/stale response
// (e.g. the postpone-fallback double round-trip) can never clobber a newer render.
var _cmDataLoadSeq = 0;
// Same idea, one layer up: guards cmDetailLoadList()'s '/api/cc/mgt/cm/list' response (the
// history-slider path calls this on every move) so an old, slow list response can't rebuild
// the tabs and kick off a stale cmDetailLoadData() call after a newer slider move already has.
var _cmListLoadSeq = 0;
// Guards the scroll-save debounce/retry in cmDetailToggle() — see its comment for why a plain
// clearTimeout() isn't enough once the debounced save can reschedule itself (retry-on-restore).
var _cmScrollEventSeq = 0;

// --- Scroll save/restore debug logging -------------------------------------------------
// Off by default. Enable from the browser console (persists across reloads):
//   localStorage.setItem('cmScrollDebug', '1')
// then reload the page and reproduce. Every line is prefixed "[cmScroll]" — filter the
// DevTools console on that string. Disable with: localStorage.removeItem('cmScrollDebug')
var _cmScrollDebug = (function() { try { return localStorage.getItem('cmScrollDebug') === '1'; } catch(e) { return false; } }());
function _cmDbg() {
	if (!_cmScrollDebug) return;
	var args = Array.prototype.slice.call(arguments);
	args.unshift('[cmScroll ' + performance.now().toFixed(1) + 'ms]');
	console.log.apply(console, args);
}

// Both cmDetailLoadList() and cmDetailLoadData() empty #cm-detail-table to show a blank/loading
// state before their fetch even starts. That shrinks the scrollable content inside
// #cm-detail-table-wrap down to ~nothing, so the browser immediately snaps its scrollLeft/scrollTop
// back to 0 — a REAL scroll change, so it fires a genuine native 'scroll' event, same as if the user
// had scrolled there themselves. Without a guard, the scroll-save listener has no way to tell this
// apart from an actual user scroll: it debounces and persists "0" to localStorage ~200ms later,
// silently overwriting whatever real position was saved — invisible on this render (since the very
// next one restores from now-corrupted "0"), which is exactly the "snaps back to the first column"
// symptom. This reuses the same _cmRestoringScroll flag the real data-restore already guards itself
// with, just for this earlier "clear to loading" moment instead of the later "restore real data" one.
// Column-header tooltips live in #cm-detail-panel, OUTSIDE the table. Replacing the table's content while
// one is shown (e.g. the "clear to loading" at every refresh) removes its trigger <th>, and nothing can
// hide it any more - it stays on screen for good. So EVERY replacement of #cm-detail-table must call this first.
function _cmDisposeTableTooltips() {
	$('#cm-detail-table th[data-bs-toggle="tooltip"]').tooltip('dispose');
}

function _cmClearTableForLoading() {
	_cmSetTableHtmlGuarded('');
}

// Same hazard, general form: replacing #cm-detail-table's content with *anything* (a status
// message, a retry button, an error) can shrink/grow the scrollable area enough to make the
// browser snap scrollLeft/scrollTop, firing a real 'scroll' event the save listener can't tell
// apart from a genuine user scroll. Guard every such replacement, not just the "loading" case.
function _cmSetTableHtmlGuarded(html) {
	_cmRestoringScroll = true;
	_cmDisposeTableTooltips();
	$('#cm-detail-table').html(html);
	_cmDbg('_cmSetTableHtmlGuarded: set table html, guarding scroll for 60ms');
	setTimeout(function() { _cmRestoringScroll = false; }, 60);
}
var _cmSort         = { col: -1, stage: 0 }; // sort state for current CM: stage 0=original 1=desc 2=asc
var _cmSortMap      = {};                    // per-CM sort state, keyed by cmName — survives tab switching
var _cmFilterMap    = {};                    // per-CM filter text (session only, not persisted to localStorage)
var _cmFilterTimer  = null;                  // pending debounced filter apply (see cmDetailApplyFilterDebounced)
var _CM_FILTER_DEBOUNCE_MS = 500;
var _cmFilterApplySeq = 0;                   // bumped per cmDetailApplyFilter(), so only the latest deferred render runs
var _cmDetailClickRows = null;               // {columns, tooltips, rows, rowMetas, aggRows, isNumeric, rawColumns, rawTooltips, isUnpivot} — row store for selection, detail modal & context menu
var _cmSelectedRowMap  = {};                 // per-CM marked row descriptor: { pkKey, pkOccur, modelRowIdx, sampleKey, rowSig, naturalKey, unpivotCol }
var _cmSelectedColMap  = {};                 // per-CM last clicked column name (for Copy Cell / cell outline)
var _cmColLayoutCache  = {};                 // per-CM column layout { widths:{col:px}, hidden:{col:true}, order:[col...], pinUpTo:col } -- localStorage 'cmDetail-colLayout-<cm>', see _cmColLayout()
var _cmColSuppressClickUntil = 0;            // header click (= sort) is ignored until this time: set by a column resize or a header drag
// Auto-open restore: fire once on the first live/slider tick after page load
var _cmAutoOpenChecked = false;
// Pending CM to select after the panel opens (set by cmDetailOpenWithCm)
var _cmPendingOpenCm = null;
// Sticky "last viewed" — persisted to localStorage so re-opening after reload returns to the same tab
var _cmLastGroup    = (function(){ try { return localStorage.getItem('cmDetail-lastGroup') || null; } catch(e) { return null; } }());
var _cmLastCm       = (function(){ try { return localStorage.getItem('cmDetail-lastCm')    || null; } catch(e) { return null; } }());
var _cmLastCmPerGroup = (function(){ try { return JSON.parse(localStorage.getItem('cmDetail-lastCmPerGroup') || '{}'); } catch(e) { return {}; } }());

//-----------------------------------------------------------
// CM DETAIL PANEL
//-----------------------------------------------------------

/**
 * Move the panel vertically so its header (the drag handle) is on screen and below the sticky navbar.
 * The saved geometry (dbx.geom.pct.cm-detail-panel) may put it off-screen, e.g. after the window
 * got smaller, or if it was dragged under the navbar -- then it could not be moved back.
 * Horizontal position is left alone: the panel may be wider than the window / hang off the left or
 * right edge on purpose (drag it sideways to reach the resize handles). Only if the header is
 * completely out of reach sideways is it pulled back, just enough to leave a grabbable strip.
 */
function cmDetailEnsureHeaderVisible()
{
	var panel  = document.getElementById('cm-detail-panel');
	var header = document.getElementById('cm-detail-header');
	if (!panel || !header || !$(panel).is(':visible')) return;

	var GRAB_PX = 100; // min width of header that must stay inside the window to be draggable

	var nav    = document.querySelector('nav.navbar');
	var minTop = nav ? Math.max(0, nav.getBoundingClientRect().bottom) : 0;
	var maxTop = window.innerHeight - header.offsetHeight;

	var rect = panel.getBoundingClientRect();
	var top  = Math.max(minTop, Math.min(rect.top, maxTop));
	var left = rect.left;
	if (rect.right < GRAB_PX)                     left += GRAB_PX - rect.right;              // off to the left
	if (rect.left  > window.innerWidth - GRAB_PX) left  = window.innerWidth - GRAB_PX;       // off to the right

	if (top  !== rect.top)  panel.style.top  = top  + 'px';
	if (left !== rect.left) panel.style.left = left + 'px';
}
$(window).on('resize', function() {
	if ($('#cm-detail-panel').is(':visible')) {
		cmDetailEnsureHeaderVisible();
		_cmUpdateStickyColOffsets();
	}
});

function cmDetailLoadList(srvName, timestamp)
{
	if (!srvName || !timestamp) return;

	// Claim this as the newest in-flight list load — see _cmListLoadSeq above. A history-slider
	// drag that lands on several distinct timestamps in quick succession fires one of these per
	// move; without this guard, whichever response happens to arrive last wins regardless of
	// which move it belongs to, and can rebuild the tabs / re-fetch CM data for a stale timestamp
	// after a newer move's own (correct) render already completed — including its scroll restore.
	var myListSeq = ++_cmListLoadSeq;
	_cmDbg('cmDetailLoadList ENTER', 'srv=' + srvName, 'ts=' + timestamp, 'myListSeq=' + myListSeq);

	// Normalize timestamp to "yyyy-MM-dd HH:mm:ss" — handles ISO strings, JS Date strings, moment objects
	timestamp = moment(timestamp).format("YYYY-MM-DD HH:mm:ss");

	_cmSrvName   = srvName;
	_cmTimestamp = timestamp;

	var $panel = $('#cm-detail-panel');
	var wasHidden = !$panel.is(':visible');
	$panel.css('display', 'flex');
	if (wasHidden) cmDetailEnsureHeaderVisible();
	$('#cm-detail-srv').text('[' + srvName + ']');
	$('#cm-detail-ts').text('@ ' + timestamp);
	$('#cm-detail-loading').show();
	_cmClearTableForLoading();

	$.ajax({
		url: '/api/cc/mgt/cm/list',
		data: { srv: srvName, time: timestamp },
		dataType: 'text',
		success: function(data) {
			if (myListSeq !== _cmListLoadSeq) {
				_cmDbg('cmDetailLoadList SUCCESS but STALE, dropping', 'myListSeq=' + myListSeq, 'current=' + _cmListLoadSeq, 'ts=' + timestamp);
				return; // superseded by a newer list load
			}
			_cmDbg('cmDetailLoadList SUCCESS, proceeding', 'myListSeq=' + myListSeq, 'ts=' + timestamp);
			$('#cm-detail-loading').hide();
			try {
				var r = JSON.parse(data);
				if (r.error) { cmDetailShowMsg(r.message || r.error); return; }
				_cmListData = r;
				// Use the exact SessionSampleTime the server resolved (ms-precision match from MonSessionSampleDetailes)
				if (r.resolvedTime) {
					_cmTimestampMs = r.resolvedTime;                        // full precision for << >> nav
					_cmTimestamp   = r.resolvedTime.substring(0, 19);       // truncated for display / other APIs
					$('#cm-detail-ts').text('@ ' + _cmTimestamp);
				}
				_cmDbg('cmDetailLoadList resolved', 'resolvedTime=' + r.resolvedTime, '-> calling cmDetailRenderGroups');
				// Pre-fetch trend graph cache (async, non-blocking)
				_cmTrendEnsureCache(function() { cmTrendGraphsUpdateButton(); });
				cmDetailRenderGroups(r.groups);
				// Update << / >> button titles with actual prev/next sample timestamps
				_cmNavUpdateButtonTitles();
			} catch(ex) { cmDetailShowMsg('Parse error: ' + ex); }
		},
		error: function(xhr) {
			if (myListSeq !== _cmListLoadSeq) {
				_cmDbg('cmDetailLoadList ERROR but STALE, dropping', 'myListSeq=' + myListSeq);
				return;
			}
			$('#cm-detail-loading').hide();
			cmDetailShowMsg('HTTP ' + xhr.status + ': ' + xhr.responseText);
		}
	});
}

function cmDetailRenderGroups(groups)
{
	var $gt = $('#cm-group-tabs').empty();
	if (!groups || !groups.length) { cmDetailShowMsg('No groups'); return; }

	// Auto-select: prefer last viewed group (if still present), otherwise first non-Other group with data
	var groupNames = groups.map(function(g) { return g.groupName; });
	var selGroup;
	if (_cmLastGroup && groupNames.indexOf(_cmLastGroup) >= 0) {
		selGroup = _cmLastGroup;
	} else {
		// First pass: first group with data that isn't 'Other'
		selGroup = null;
		for (var i = 0; i < groups.length; i++) {
			if (groups[i].groupName !== 'Other' && groups[i].cms.some(function(c) { return c.hasData; })) {
				selGroup = groups[i].groupName; break;
			}
		}
		// Second pass: allow 'Other' if nothing else has data
		if (!selGroup) {
			for (var i = 0; i < groups.length; i++) {
				if (groups[i].cms.some(function(c) { return c.hasData; })) { selGroup = groups[i].groupName; break; }
			}
		}
		if (!selGroup) selGroup = groups[0].groupName;
	}

	groups.forEach(function(g) {
		var li = $('<li class="nav-item cm-tab-' + _cmTabState(g.cms) + '"></li>').attr('data-group-name', g.groupName);
		var a  = $('<a class="nav-link' + (g.groupName === selGroup ? ' active' : '') + '" href="#"></a>');
		if (g.groupIcon)
			a.append(cmMakeIcon(g.groupIcon));
		// The CMs without a group end up in 'Other' (CmListServlet). That is only CmSummary: then call the tab 'Summary' (the name used in the code stays 'Other')
		var isOnlySummary = g.groupName === 'Other' && g.cms.length > 0 && g.cms.every(function(c) { return c.cmName === 'CmSummary'; });
		a.append(document.createTextNode(isOnlySummary ? 'Summary' : g.groupName));
		a.on('click', (function(gn) { return function(e) { e.preventDefault(); cmDetailSelectGroup(gn); }; })(g.groupName));
		li.append(a);
		$gt.append(li);
	});

	// If a specific CM was requested (via openCounterDetails URL param), find its group and override selection.
	// _cmPendingOpenCm is deliberately left set here (not cleared) -- cmDetailRenderCms() below is what
	// actually picks the selected CM tab, and it must see this to give it priority over the sticky
	// per-group/global "last viewed CM" localStorage preferences. It clears it once applied.
	if (_cmPendingOpenCm && _cmPendingOpenCm !== '1') {
		for (var i = 0; i < groups.length; i++) {
			var found = groups[i].cms.some(function(c) { return c.cmName === _cmPendingOpenCm; });
			if (found) {
				selGroup = groups[i].groupName;
				break;
			}
		}
	}

	_cmGroup = selGroup;
	_cmLastGroup = selGroup;
	try { localStorage.setItem('cmDetail-lastGroup', selGroup); } catch(e) {}
	// Update active tab highlight to match the (possibly overridden) group
	$('#cm-group-tabs .nav-link').removeClass('active');
	$('#cm-group-tabs li[data-group-name="' + selGroup + '"] .nav-link').addClass('active');
	var selGroupData = null;
	for (var i = 0; i < groups.length; i++) {
		if (groups[i].groupName === selGroup) { selGroupData = groups[i]; break; }
	}
	if (selGroupData) cmDetailRenderCms(selGroupData.cms);
}

/**
 * Load and apply all per-CM preferences (type, hide-zero, filter) when
 * switching to a new CM.  Updates globals + DOM controls so the subsequent
 * cmDetailLoadData call picks up the right type and the rendered table uses
 * the right filter/hide-zero state.
 */
function _cmApplyPrefsForCm(cmName)
{
	// Sort: in-memory map first (survives slider ticks), then localStorage (survives page reload)
	_cmSort = _cmSortMap[cmName] || { col: -1, stage: 0 };
	if (_cmSort.col < 0) {
		try {
			var ss = JSON.parse(localStorage.getItem('cmDetail-sort-' + cmName) || 'null');
			if (ss && ss.col >= 0 && ss.stage > 0) {
				_cmSort = { col: ss.col, stage: ss.stage };
				_cmSortMap[cmName] = { col: _cmSort.col, stage: _cmSort.stage }; // warm the map
			}
		} catch(e) {}
	}

	// Abs/Diff/Rate — persisted per CM in localStorage, default 'rate'
	var cmInfo = cmDetailFindCmInfo(cmName);
	var isAppendCm = !!(cmInfo && cmInfo.isAppend);

	if (isAppendCm) {
		// Append CMs only have ABS data — lock type to abs and hide diff/rate
		_cmType = 'abs';
		$('#cm-detail-type-abs').prop('checked', true);
		$('#cm-detail-counter-type').hide();
		$('#cm-detail-append-bar').css('display', 'flex');
		// Restore "show all" state from localStorage — default is ON
		var savedShowAll = null;
		try { savedShowAll = localStorage.getItem('cmDetail-showAll-' + cmName); } catch(e) {}
		_cmShowAll = savedShowAll !== '0';  // default true; only false if explicitly saved as '0'
		$('#cm-detail-show-all').prop('checked', _cmShowAll);
	} else {
		// Regular CM — show diff/rate controls, hide the append bar
		$('#cm-detail-counter-type').show();
		$('#cm-detail-append-bar').hide();
		_cmShowAll = false;
		$('#cm-detail-show-all').prop('checked', false);
		var savedType = null;
		try { savedType = localStorage.getItem('cmDetail-type-' + cmName); } catch(e) {}
		_cmType = savedType || 'rate';
		$('#cm-detail-type-' + _cmType).prop('checked', true);
		// Re-enable Diff/Rate buttons — the data response will disable them again if this CM has no diff columns.
		// Without this, the disabled state from a previous abs-only CM bleeds into the next CM.
		$('#cm-detail-type-diff').prop('disabled', false).attr('title', 'Delta values \u2014 the difference between this sample and the previous one. Displayed in blue.');
		$('#cm-detail-type-rate').prop('disabled', false).attr('title', 'Rate per second \u2014 the delta divided by the elapsed time between samples, giving a per-second rate. Displayed in blue.');
		$('#cm-detail-label-diff, #cm-detail-label-rate').css('text-decoration', 'none');
	}

	// Hide Unchanged — persisted per CM in localStorage, default false
	var savedHz = null;
	try { savedHz = localStorage.getItem('cmDetail-hideZero-' + cmName); } catch(e) {}
	_cmHideZero = savedHz === '1';
	$('#cm-detail-hide-zero').prop('checked', _cmHideZero);

	// Filter text — session-only per CM (not in localStorage)
	_cmFilter = _cmFilterMap[cmName] || '';
	$('#cm-detail-filter-input').val(_cmFilter);
}

/**
 * Shared options for all CM-tab Bootstrap tooltips.
 */
var _cmTabTooltipOpts = {
	container:   'body',
	html:        true,
	placement:   'bottom',
	trigger:     'hover',
	delay:       { show: 600, hide: 150 },
	customClass: 'cm-tab-tooltip',
	title: function() { return _cmTabStatusTooltipNote($(this).closest('li').attr('data-cm-name')) + ($(this).data('cmTabTooltip') || ''); }
};

/** Synthesize a version reason when problemDesc is empty (e.g. older recordings before problemDesc was saved to MonSessionParams). */
function _cmSynthesizeProblemDesc(info)
{
	if (!info) return '';
	var pd = String(info.problemDesc || '').trim();
	if (!pd && info.isActive === false && info.needSrvVersion) {
		pd = 'This info is only available in DBMS Version ' + info.needSrvVersion + ' or later'
			+ (info.srvVersion ? ' (connected server is ' + info.srvVersion + ').' : '.');
	}
	return pd;
}

/** Format a collector problemDesc safely as HTML, highlighting any trailing 'Fix: ...' line in a <code> block. */
function _cmFormatProblemHtml(problemDesc)
{
	var raw = String(problemDesc || '').trim()
		.replace(/^\s*<html>\s*/i, '').replace(/\s*<\/html>\s*$/i, '').trim();
	if (!raw) return '';
	var fixIdx = raw.indexOf('\nFix: ');
	var mainPart = fixIdx >= 0 ? raw.substring(0, fixIdx).trim() : raw;
	var fixPart  = fixIdx >= 0 ? raw.substring(fixIdx + 6).trim() : '';
	var html = escHtml(mainPart).replace(/\n/g, '<br>');
	if (fixPart) {
		html += '<div style="margin-top:5px;"><b>Fix:</b> <code>' + escHtml(fixPart).replace(/\n/g, '<br>') + '</code></div>';
	}
	return html;
}

/**
 * The sticky column headers sit just below the sticky info bar (#cm-detail-sticky-top): '--cm-sticky-h' = its height.
 * That height changes after the render too (the colour legend wraps onto more lines when the panel gets narrower,
 * a warning banner is closed), so a ResizeObserver keeps it up to date. Call after every render of the info bar.
 */
var _cmStickyTopObserver = null;
function _cmTrackStickyTopHeight()
{
	var tblEl = document.getElementById('cm-detail-table');
	var topEl = document.getElementById('cm-detail-sticky-top');
	if (!tblEl) return;
	var apply = function() { tblEl.style.setProperty('--cm-sticky-h', (topEl ? topEl.offsetHeight : 0) + 'px'); };
	apply();
	if (!window.ResizeObserver) return;
	if (!_cmStickyTopObserver) _cmStickyTopObserver = new ResizeObserver(function() { _cmStickyTopObserver._apply(); });
	_cmStickyTopObserver.disconnect();
	_cmStickyTopObserver._apply = apply;
	if (topEl) _cmStickyTopObserver.observe(topEl);
}

function _cmDismissConfigWarning(key, btnEl)
{
	if (key) _cmDismissedConfigWarnings[key] = true;
	var $banner = $(btnEl).closest('.cm-config-warning-banner');
	$banner.remove();
	_cmTrackStickyTopHeight();
}

function _cmBuildConfigWarningsBannerHtml(srvName, cmName, warnings, forCard)
{
	if (!Array.isArray(warnings) || warnings.length === 0) return '';
	var list = [];
	for (var i = 0; i < warnings.length; i++) {
		var w = String(warnings[i] || '').trim();
		if (w) list.push(w);
	}
	if (list.length === 0) return '';

	var dismissKey = (srvName || '') + '|' + (cmName || '');
	if (_cmDismissedConfigWarnings[dismissKey]) return '';

	var safeKeyJs = dismissKey.replace(/\\/g, '\\\\').replace(/'/g, "\\'");
	var itemsHtml = '';
	for (var j = 0; j < list.length; j++) {
		itemsHtml += '<div' + (j > 0 ? ' style="margin-top:5px;padding-top:5px;border-top:1px solid rgba(217,119,6,0.3);"' : '') + '>'
			+ _cmFormatProblemHtml(list[j]) + '</div>';
	}
	var marginCls = forCard ? 'mt-2' : 'mb-1';
	return '<div class="py-1 px-2 ' + marginCls + ' cm-status-amber cm-config-warning-banner" style="font-size:0.84em;border-radius:4px;border:1px solid #f59e0b;border-left:4px solid #d97706;">'
		+ '<div style="display:flex;justify-content:space-between;align-items:flex-start;gap:8px;">'
		+ '<div><strong>&#9888; Configuration notice</strong>' + itemsHtml + '</div>'
		+ '<button type="button" title="Dismiss for this session"'
		+ ' style="background:none;border:none;color:inherit;opacity:0.75;font-size:1.15em;line-height:1;padding:0 2px;cursor:pointer;"'
		+ ' onclick="_cmDismissConfigWarning(\'' + safeKeyJs + '\', this);">&times;</button>'
		+ '</div></div>';
}

// Dynamic status header at the top of a CM tab's hover tooltip (error / disabled / postponed).
// Computed at hover time so it tracks live refreshes without rebuilding cached descriptions.
function _cmTabStatusTooltipNote(cmName)
{
	var c = cmName ? cmDetailFindCmInfo(cmName) : null;
	if (!c) return '';

	var note = '';
	if (_cmHasError(c)) {
		if (_cmIsTimeoutDisabled(c)) {
			note = '<div style="font-weight:normal;color:#fbbf24;"><b>&#9888; Auto-disabled (Timeouts):</b> '
				+ _cmFormatProblemHtml(c.problemDesc) + '</div>';
		} else {
			var exc = c.exceptionMsg || c.lastExceptionMsg || '';
			note = '<div style="font-weight:normal;color:#fbbf24;"><b>&#9888; Collection problem:</b> '
				+ escHtml(exc) + '</div>';
		}
	} else if (_cmIsDisabled(c)) {
		if (c.isPaused) {
			note = '<div style="font-weight:normal;"><b>&#9208; Paused:</b> Data polling is paused for this counter.</div>';
		} else if (_cmIsConfigDisabled(c)) {
			note = '<div style="font-weight:normal;"><b>&#9208; Disabled in configuration:</b> Counter persistence is turned off (<code>'
				+ escHtml(c.cmName) + '.persistCounters = false</code>). Right-click &rarr; Properties to inspect or enable.</div>';
		} else {
			var pd = _cmSynthesizeProblemDesc(c) || 'Server prerequisite not met.';
			note = '<div style="font-weight:normal;"><b>&#8856; Not available on this server:</b><br>'
				+ _cmFormatProblemHtml(pd) + '</div>';
		}
	} else if (_cmIsPostponedNoData(c)) {
		note = '<div style="font-weight:normal"><b>&#9201; Postponed:</b> sampled every '
			+ $('<span>').text(_cmFmtDuration(c.postponeTime)).html()
			+ ' &mdash; no data in <i>this</i> sample, but other samples hold data.</div>';
	} else if (Array.isArray(c.configWarnings) && c.configWarnings.length > 0) {
		note = '<div style="font-weight:normal;color:#fbbf24;"><b>&#9888; Configuration notice:</b> '
			+ _cmFormatProblemHtml(c.configWarnings[0])
			+ (c.configWarnings.length > 1 ? '<div style="margin-top:3px;opacity:0.85;">(+' + (c.configWarnings.length - 1) + ' more)</div>' : '')
			+ '</div>';
	}

	return note ? (note + '<hr style="margin:5px 0">') : '';
}

/**
 * Build tooltip inner HTML from a description string and an array of
 * CmHighlighterDescriptor objects.  Either argument may be null/undefined.
 */
function _cmBuildTooltipHtml(desc, hls)
{
	var parts = [];

	// --- Description ---
	var d = (desc || '').trim();
	if (d) {
		d = d.replace(/^\s*<html>\s*/i, '').replace(/\s*<\/html>\s*$/i, '');
		parts.push('<div style="font-weight:normal">' + d + '</div>');
	}

	// --- Color legend ---
	if (hls && hls.length) {
		var rows = '';
		for (var i = 0; i < hls.length; i++) {
			var h    = hls[i];
			var bg   = h.bgColor || '#eeeeee';
			var fg   = h.fgColor || '#000000';
			var name = $('<span>').text(h.name || h.column || '').html();
			var sc   = (h.scope === 'CELL') ? ' <small style="opacity:0.7">(cell)</small>' : '';
			rows += '<tr>'
				+ '<td style="width:14px;height:12px;min-width:14px;background:' + bg + ';color:' + fg
				+     ';border:1px solid rgba(0,0,0,0.25);border-radius:2px">&nbsp;</td>'
				+ '<td style="padding-left:6px;white-space:nowrap">' + name + sc + '</td>'
				+ '</tr>';
		}
		parts.push('<hr style="margin:5px 0"><b>Color Legend:</b>'
			+ '<table style="margin-top:3px;border-spacing:0 2px">' + rows + '</table>');
	}

	return parts.join('');
}

/**
 * Update (or set) the tooltip for a specific CM tab.
 * Called from the data-load callback so the legend is always current.
 */
function _cmSetTabTooltip(cmName, desc, hls)
{
	var $a = $('#cm-name-tabs li[data-cm-name="' + cmName + '"] .nav-link');
	if (!$a.length) return;
	var html = _cmBuildTooltipHtml(desc, hls);
	$a.data('cmTabTooltip', html);
	// Init if not already initialised (e.g. description was empty on list load); a no-op when it exists
	bootstrap.Tooltip.getOrCreateInstance($a[0], _cmTabTooltipOpts);
}

function cmDetailRenderCms(cms)
{
	// Dispose existing tooltips before clearing the DOM — prevents orphaned tooltip divs
	$('#cm-name-tabs .nav-link').tooltip('dispose');
	var $ct = $('#cm-name-tabs').empty();
	if (!cms || !cms.length) { cmDetailShowMsg('No CMs in this group'); return; }

	// Auto-select: a pending URL-forced CM (openCounterDetails/cd param) always wins -- it must override
	// the sticky per-group/global "last viewed CM" preferences below, otherwise a previously-visited CM
	// in this group silently shadows what the URL asked for. Falls back to: per-group last CM, then
	// global last CM, then first CM with data.
	var cmNames = cms.map(function(c) { return c.cmName; });
	var forcedCm = (_cmPendingOpenCm && _cmPendingOpenCm !== '1' && cmNames.indexOf(_cmPendingOpenCm) >= 0) ? _cmPendingOpenCm : null;
	var perGroupCm = _cmGroup && _cmLastCmPerGroup[_cmGroup];
	var selCm = forcedCm
		? forcedCm
		: (perGroupCm && cmNames.indexOf(perGroupCm) >= 0)
			? perGroupCm
			: (_cmLastCm && cmNames.indexOf(_cmLastCm) >= 0)
				? _cmLastCm
				: cms[0].cmName;
	if (forcedCm) {
		_cmLastCm = forcedCm;
		_cmPendingOpenCm = null;
	}
	if (selCm === cms[0].cmName && !(_cmLastCm && cmNames.indexOf(_cmLastCm) >= 0)) {
		// No last-CM match — fall back to first CM with data
		for (var i = 0; i < cms.length; i++) {
			if (cms[i].hasData) { selCm = cms[i].cmName; break; }
		}
	}

	cms.forEach(function(c) {
		var tabClass = 'nav-item cm-tab-' + _cmTabState([c]);
		if (_cmIsDisabled(c))               tabClass += ' cm-tab-disabled';
		var li = $('<li class="' + tabClass + '"></li>').attr('data-cm-name', c.cmName);
		var a  = $('<a class="nav-link' + (c.cmName === selCm ? ' active' : '') + '" href="#"></a>');
		if (c.iconFile)
			a.append(cmMakeIcon(c.iconFile));
		a.append(document.createTextNode(c.displayName));
		a.on('click', (function(cn) { return function(e) { e.preventDefault(); cmDetailSelectCm(cn); }; })(c.cmName));
		// Right-click → context menu with "Properties…"
		a.on('contextmenu', (function(cn) { return function(e) { e.preventDefault(); _cmShowContextMenu(e, cn); }; })(c.cmName));
		// Store initial tooltip content (description from list; legend filled in on data load)
		a.data('cmTabTooltip', _cmBuildTooltipHtml(c.description, c.highlighterDescriptors));
		li.append(a);
		$ct.append(li);
	});

	// Initialise Bootstrap tooltips on all CM tabs using shared options.
	// Using a title callback avoids HTML-escaping issues with the title attribute.
	$('#cm-name-tabs .nav-link').tooltip(_cmTabTooltipOpts);

	if (_cmName && _cmName !== selCm) {
		_cmFilterCancelPending();          // keep text typed within the debounce window
		_cmSortMap[_cmName]  = _cmSort;   // save sort for previous CM
		_cmFilterMap[_cmName] = _cmFilter; // save filter for previous CM
	}
	_cmApplyPrefsForCm(selCm);  // restore sort / type / hide-zero / filter
	_cmName  = selCm;
	_cmLastCm = selCm;
	try { localStorage.setItem('cmDetail-lastCm', selCm); } catch(e) {}
	if (_cmGroup) {
		_cmLastCmPerGroup[_cmGroup] = selCm;
		try { localStorage.setItem('cmDetail-lastCmPerGroup', JSON.stringify(_cmLastCmPerGroup)); } catch(e) {}
	}
	cmTrendGraphsUpdateButton();
	cmDetailLoadData(_cmSrvName, selCm, _cmTimestamp, _cmType);
}

function cmDetailSelectGroup(groupName)
{
	_cmGroup = groupName;
	_cmLastGroup = groupName;
	try { localStorage.setItem('cmDetail-lastGroup', groupName); } catch(e) {}
	$('#cm-group-tabs .nav-link').removeClass('active');
	$('#cm-group-tabs li[data-group-name="' + groupName + '"] .nav-link').addClass('active');
	if (!_cmListData) return;
	var g = null;
	for (var i = 0; i < _cmListData.groups.length; i++) {
		if (_cmListData.groups[i].groupName === groupName) { g = _cmListData.groups[i]; break; }
	}
	if (g) cmDetailRenderCms(g.cms);
}

function cmDetailSelectCm(cmName)
{
	if (_cmName !== cmName) {
		if (_cmName) {
			_cmFilterCancelPending();          // keep text typed within the debounce window
			_cmSortMap[_cmName]  = _cmSort;   // save sort for the tab we're leaving
			_cmFilterMap[_cmName] = _cmFilter; // save filter for the tab we're leaving
		}
		_cmApplyPrefsForCm(cmName);  // restore sort / type / hide-zero / filter
	}
	_cmName = cmName;
	_cmLastCm = cmName;
	try { localStorage.setItem('cmDetail-lastCm', cmName); } catch(e) {}
	if (_cmGroup) {
		_cmLastCmPerGroup[_cmGroup] = cmName;
		try { localStorage.setItem('cmDetail-lastCmPerGroup', JSON.stringify(_cmLastCmPerGroup)); } catch(e) {}
	}
	// Toggle active class only — no need to re-render the whole tab list
	$('#cm-name-tabs .nav-link').removeClass('active');
	$('#cm-name-tabs li[data-cm-name="' + cmName + '"] .nav-link').addClass('active');
	cmTrendGraphsUpdateButton();
	_cmNavUpdateButtonTitles();
	cmDetailLoadData(_cmSrvName, cmName, _cmTimestamp, _cmType);
}

function cmDetailShowAllChanged()
{
	_cmShowAll = document.getElementById('cm-detail-show-all').checked;
	if (_cmName) try { localStorage.setItem('cmDetail-showAll-' + _cmName, _cmShowAll ? '1' : '0'); } catch(e) {}
	if (_cmSrvName && _cmName && _cmTimestamp)
		cmDetailLoadData(_cmSrvName, _cmName, _cmTimestamp, _cmType);
}

function cmDetailTypeChanged(type)
{
	_cmType = type;
	// Persist per-CM so switching tabs and reloading restores the right type
	if (_cmName) try { localStorage.setItem('cmDetail-type-' + _cmName, type); } catch(e) {}
	if (_cmSrvName && _cmName && _cmTimestamp)
		cmDetailLoadData(_cmSrvName, _cmName, _cmTimestamp, _cmType);
}

//-----------------------------------------------------------
// UNPIVOT
//
// A CM without a Primary Key holds ONE row (for example the Summary CM). As a normal table that is one very wide row:
// you have to scroll sideways, and you only see ONE of Absolute / Delta / Rate at a time.
// Unpivot shows that row "on its side": one line per column, with the Absolute, Delta and Rate value next to each other.
//   Column       Absolute   Delta   Rate/s   Description
//   USER_CALLS    382 652       3      0.3   ...
//   EXECUTIONS  2 409 047     196     19.4   ...
// It is a checkbox in the type bar (only shown for such a CM), remembered in the browser, default on.
//-----------------------------------------------------------
function _cmUnpivotIsCandidate(r)
{
	return (!r.pkColumns || r.pkColumns.length === 0) && !r.isAppend && r.rows && r.rows.length === 1;
}

function _cmUnpivotIsOn()
{
	var on = true;
	try { on = localStorage.getItem('cmDetail-unpivot') !== '0'; } catch(e) {}
	$('#cm-detail-unpivot').prop('checked', on);
	return on;
}

function cmDetailUnpivotChanged()
{
	try { localStorage.setItem('cmDetail-unpivot', document.getElementById('cm-detail-unpivot').checked ? '1' : '0'); } catch(e) {}
	if (_cmSrvName && _cmName && _cmTimestamp)
		cmDetailLoadData(_cmSrvName, _cmName, _cmTimestamp, _cmType);
}

function _cmStickyPkIsOn()
{
	var on = true;
	try { on = localStorage.getItem('cmDetail-stickyPk') !== '0'; } catch(e) {}
	$('#cm-detail-sticky-pk').prop('checked', on);
	return on;
}

function cmDetailStickyPkChanged()
{
	var on = !!(document.getElementById('cm-detail-sticky-pk') && document.getElementById('cm-detail-sticky-pk').checked);
	try { localStorage.setItem('cmDetail-stickyPk', on ? '1' : '0'); } catch(e) {}
	if (_cmCurrentData)
		cmDetailRenderFiltered(_cmCurrentData, _cmFilter);
}

/**
 * We have the row for ONE counter type (r): get the same sample for the two other types, then render.
 * A type that has no data (no diff/rate table, or the first sample) is simply left empty.
 */
function _cmUnpivotLoad(srvName, cmName, timestamp, type, r, mySeq)
{
	var byType = { abs: null, diff: null, rate: null };
	byType[type] = r;

	var otherTypes = ['abs', 'diff', 'rate'].filter(function(t) { return t !== type; });
	var pending    = otherTypes.length;
	otherTypes.forEach(function(t) {
		$.ajax({
			url: '/api/cc/mgt/cm/data',
			data: { srv: srvName, cm: cmName, time: timestamp, type: t, showAll: 'false' },
			dataType: 'json',
			success: function(o) {
				if (o && !o.error && o.rows && o.rows.length === 1) byType[t] = o;
			},
			complete: function() {
				if (--pending > 0) return;
				if (mySeq !== _cmDataLoadSeq) return;   // a newer cmDetailLoadData() has started: drop this one
				r._unpivot = byType;
				cmDetailRenderTable(r);
			}
		});
	});
}

function _cmUnpivotRender(r, filter)
{
	var u = r._unpivot;
	$('#cm-detail-sticky-pk-bar').hide();

	// The value of a column in the ONE row of a response. Matched on the column NAME: 'r' may have got its columns reordered (preferredColumnOrder)
	function valueOf(resp, colName) {
		if (!resp || !resp.columns || !resp.rows || !resp.rows[0]) return undefined;
		var idx = resp.columns.indexOf(colName);
		return idx < 0 ? undefined : resp.rows[0][idx];
	}

	var diffSet = {};
	if (r.diffColumns) r.diffColumns.forEach(function(dc) { diffSet[dc.toLowerCase()] = true; });
	var pctSet = {};
	if (r.pctColumns) r.pctColumns.forEach(function(pc) { pctSet[pc.toLowerCase()] = true; });

	// One line per column. The same filter box as the normal table, on the columns: Column, Absolute, Delta, Rate
	var lineColumns = ['Column', 'Absolute', 'Delta', 'Rate'];
	var lineMeta    = new Map();   // line (the array that is filtered) -> what we need to render it
	var hasDesc     = false;       // the 'Description' column is only there when at least one column has a description
	var lines       = (r.columns || []).map(function(colName, i) {
		var isDiff = !!diffSet[colName.toLowerCase()];
		var line   = [colName, valueOf(u.abs, colName), isDiff ? valueOf(u.diff, colName) : null, isDiff ? valueOf(u.rate, colName) : null];
		// The description is the column tooltip, as plain text (some are HTML)
		var tt     = (r.tooltips && r.tooltips[i]) ? r.tooltips[i] : '';
		var desc   = tt ? $('<div>').html(tt.replace(/<br\s*\/?>/gi, ' ')).text().replace(/\s+/g, ' ').trim() : '';
		if (desc) hasDesc = true;
		lineMeta.set(line, { isDiff: isDiff, isPct: !!pctSet[colName.toLowerCase()], isNumeric: !!(r.isNumeric && r.isNumeric[i]), desc: desc });
		return line;
	});

	filter = (filter || '').trim();
	var result      = applyRowFilter(lines, lineColumns, filter);
	var shownLines  = result.filteredRows;
	var filterError = result.filterError;

	// Hide unchanged: only the counters (the Delta columns) that did change in this sample
	_cmHideZero = document.getElementById('cm-detail-hide-zero') ? document.getElementById('cm-detail-hide-zero').checked : false;
	if (_cmHideZero) {
		shownLines = shownLines.filter(function(line) {
			var nv = parseFloat(line[2]);
			return lineMeta.get(line).isDiff && !isNaN(nv) && nv !== 0;
		});
	}

	var countText = filterError
		? filterError
		: (filter || _cmHideZero)
			? (shownLines.length + ' / ' + lines.length + ' columns')
			: (lines.length + ' columns');
	$('#cm-detail-filter-count').text(countText);
	$('#cm-detail-row-count').text(countText);

	var sampleInfo = '';
	if (r.cmSampleTime) sampleInfo += '&nbsp; SampleTime: <b>' + escHtml(r.cmSampleTime) + '</b>';
	if (r.cmSampleMs  ) sampleInfo += '&nbsp; SampleMs: <b>'   + escHtml(String(r.cmSampleMs)) + '</b>';

	var unpivotCols   = hasDesc ? ['Column', 'Absolute', 'Delta', 'Rate/s', 'Description'] : ['Column', 'Absolute', 'Delta', 'Rate/s'];
	var unpivotIsNum  = hasDesc ? [false, true, true, true, false] : [false, true, true, true];
	var curSel        = r.cmName ? _cmSelectedRowMap[r.cmName] : null;
	var curSelColName = r.cmName ? _cmSelectedColMap[r.cmName] : null;

	// One value cell. A number is right aligned and formatted, everything else is shown as it is.
	function valueCell(v, isNumeric, extraStyle, ci, isCellSel) {
		var style = (isNumeric ? 'text-align:right;' : '') + (extraStyle || '');
		var cell;
		if (v === null || v === undefined)
			cell = '<span style="color:#aaa">null</span>';
		else if (v === true || v === false)
			cell = '<input type="checkbox"' + (v ? ' checked' : '') + ' onclick="return false;" style="cursor:default;pointer-events:none;">';
		else {
			var formatted = isNumeric ? _cmFmtNum(v) : null;
			var s = formatted !== null ? formatted : String(v);
			// A long value (SQL text, a path...) is truncated at 60 chars, so the Delta/Rate columns stay close; the full value is in the tooltip
			cell = s.length > 60 ? '<span title="' + escHtml(s) + '" style="cursor:help;">' + escHtml(s.substring(0, 60)) + '…</span>' : escHtml(s);
		}
		var cls = isCellSel ? ' class="cm-cell-selected"' : '';
		return '<td data-ci="' + ci + '"' + cls + ' style="' + style + '">' + cell + '</td>';
	}

	// A Delta or Rate cell: blue, and bold when it is not zero (as in the normal table). Empty for a column that is not a counter.
	function counterCell(v, isDiff, ci, isCellSel) {
		if (!isDiff) return '<td data-ci="' + ci + '"' + (isCellSel ? ' class="cm-cell-selected"' : '') + '></td>';
		var nv = parseFloat(v);
		return valueCell(v, true, 'color:var(--cm-diff-fg,#0066cc);' + (!isNaN(nv) && nv !== 0 ? 'font-weight:bold;' : ''), ci, isCellSel);
	}

	var h = '<div id="cm-detail-sticky-top"><p style="color:#6c757d;font-size:0.8em;margin:2px 0;">'
		+ 'CM: <b>' + escHtml(r.cmName) + '</b>'
		+ '&nbsp; Type: <b>abs + diff + rate</b> (unpivot: the one row of this Counter, one line per column)'
		+ sampleInfo
		+ '&nbsp; Columns: <b>' + lines.length + '</b></p></div>'
		+ '<table class="table table-sm table-bordered table-hover" style="font-size:0.78em;white-space:nowrap;width:auto;">'
		+ '<thead class="table-light"><tr>'
		+ '<th data-ci="0">Column</th>'
		+ '<th data-ci="1" style="text-align:right;" title="Absolute value: the raw value as reported by the server">Absolute</th>'
		+ '<th data-ci="2" style="text-align:right;color:var(--cm-diff-fg,#0066cc);" title="Delta: the difference between this sample and the previous one. Only for the counter columns.">Delta</th>'
		+ '<th data-ci="3" style="text-align:right;color:var(--cm-diff-fg,#0066cc);" title="Rate per second: the delta divided by the time between the samples. Only for the counter columns.">Rate/s</th>'
		+ (hasDesc ? '<th data-ci="4">Description</th>' : '')
		+ '</tr></thead><tbody>';

	var unpivotExportRows = [];
	var unpivotMetas      = [];
	if (shownLines.length === 0) {
		_cmDetailClickRows = { columns: unpivotCols, tooltips: [], rows: [], rowMetas: [], aggRows: [], isNumeric: unpivotIsNum, isUnpivot: true, cmData: r };
		h += '<tr><td colspan="' + (hasDesc ? 5 : 4) + '" style="text-align:center;color:#6c757d;">' + (filter ? 'No columns match filter' : 'No columns') + '</td></tr>';
	} else {
		shownLines.forEach(function(line, ri) {
			var meta  = lineMeta.get(line);
			var desc  = meta.desc;
			var exRow = hasDesc ? [line[0], line[1], line[2], line[3], desc] : [line[0], line[1], line[2], line[3]];
			unpivotExportRows.push(exRow);
			unpivotMetas.push({ unpivotCol: line[0], modelRowIdx: ri, rawRow: exRow });
			var isSel   = !!(curSel && curSel.unpivotCol === line[0]);
			var selCi   = (isSel && curSelColName) ? unpivotCols.indexOf(curSelColName) : -1;
			var leadCls = 'cm-row-lead-marker' + (selCi === 0 ? ' cm-cell-selected' : '');
			h += '<tr data-ri="' + ri + '"' + (isSel ? ' class="cm-row-selected"' : '') + ' style="cursor:pointer;" title="Click to mark row \u00b7 Double-click for details \u00b7 Right-click for menu">'
				+ '<td data-ci="0" class="' + leadCls + '" style="font-weight:600;"' + (desc ? ' title="' + escHtml(desc) + '"' : '') + '>' + escHtml(line[0]) + '</td>'
				+ valueCell(line[1], meta.isNumeric, meta.isPct ? 'color:var(--cm-pct-fg,#cc0000);' : '', 1, selCi === 1)
				+ counterCell(line[2], meta.isDiff, 2, selCi === 2)
				+ counterCell(line[3], meta.isDiff, 3, selCi === 3)
				+ (hasDesc ? '<td data-ci="4"' + (selCi === 4 ? ' class="cm-cell-selected"' : '') + ' style="color:#6c757d;white-space:normal;min-width:260px;max-width:640px;">' + escHtml(desc.length > 220 ? desc.substring(0, 220) + '…' : desc) + '</td>' : '')
				+ '</tr>';
		});
		_cmDetailClickRows = {
			columns:     unpivotCols,
			tooltips:    [],
			rows:        unpivotExportRows,
			rowMetas:    unpivotMetas,
			aggRows:     [],
			isNumeric:   unpivotIsNum,
			rawColumns:  unpivotCols,
			rawTooltips: [],
			isUnpivot:   true,
			cmData:      r
		};
	}
	h += '</tbody></table>';

	// The scroll position, as for the normal table (see the end of cmDetailRenderFiltered): where the user scrolled to is
	// kept per CM in localStorage by the scroll listener of #cm-detail-table-wrap. It has to be put back after EVERY render:
	// each refresh first empties the table ("loading"), and that makes the browser snap the pane to the top.
	var $scrollPane = $('#cm-detail-table-wrap');
	var savedTop    = 0, savedLeft = 0;
	try {
		var saved = JSON.parse(localStorage.getItem(_scrPfx + 'cmDetail-scroll-' + (r.cmName || 'default')) || 'null');
		if (saved) { savedTop = saved.top || 0; savedLeft = saved.left || 0; }
	} catch(e) {}

	// Destroy existing tooltip instances before replacing the DOM (prevents orphaned tooltip divs)
	_cmDisposeTableTooltips();
	$('#cm-detail-table').html(h);
	_cmBindTableInteractions(r);

	// Sticky column headers sit just below the sticky info bar
	_cmTrackStickyTopHeight();

	// Put the scroll position back. _cmRestoringScroll tells the scroll listener that the 'scroll' events this causes
	// are ours and not the user's (a position that the browser has to clamp must not be saved as the new one).
	_cmRestoringScroll = true;
	$scrollPane.scrollTop(savedTop).scrollLeft(savedLeft);
	setTimeout(function() { $scrollPane.scrollTop(savedTop).scrollLeft(savedLeft); }, 1);   // again, in case the browser resets it after the DOM update
	setTimeout(function() { _cmRestoringScroll = false; }, 60);
}

// Helper: build a CM tab icon <img> element.
// The server returns a default icon for missing files (no 404), so no
// client-side fallback logic is needed. Browser caches for 24 hours.
function cmMakeIcon(iconFile)
{
	var src = '/api/cc/mgt/cm/icon?file=' + encodeURIComponent(iconFile);
	return $('<img>').attr({ src: src, width: 16, height: 16 })
		.css({ verticalAlign: 'middle', marginRight: '3px', marginBottom: '2px' });
}

// Helper: find the CmSampleInfo object for cmName in the last loaded list
function cmDetailFindCmInfo(cmName)
{
	if (!_cmListData || !_cmListData.groups) return null;
	for (var gi = 0; gi < _cmListData.groups.length; gi++) {
		var cms = _cmListData.groups[gi].cms;
		for (var ci = 0; ci < cms.length; ci++) {
			if (cms[ci].cmName === cmName) return cms[ci];
		}
	}
	return null;
}

// Helper: CM was auto-disabled at runtime due to sequential query timeouts (surface as Amber error, not quiet disabled)
function _cmIsTimeoutDisabled(c)
{
	return !!(c && c.isActive === false && c.problemDesc && /multiple timeouts|timeout/i.test(c.problemDesc));
}

// Helper: CM has a collection exception (at this sample or on its latest postponed run) or runtime timeout auto-disable
function _cmHasError(c)
{
	return !!(c && (c.exceptionMsg || c.lastExceptionMsg || _cmIsTimeoutDisabled(c)));
}

// Helper: CM is turned off due to collector configuration / user pause (as opposed to a DBMS prerequisite)
function _cmIsConfigDisabled(c)
{
	if (!c || _cmIsTimeoutDisabled(c)) return false;
	if (c.problemDesc === 'Inactivated by offline config') return true;
	if (c.isActive !== false && (c.isPersistEnabled === false || c.isPaused === true)) return true;
	return false;
}

// Helper: CM is disabled / not persisting / paused (quiet cm-tab-disabled style)
function _cmIsDisabled(c)
{
	if (!c || _cmIsTimeoutDisabled(c)) return false;
	return (c.isActive === false || c.isPersistEnabled === false || c.isPaused === true);
}

// Helper: Active CM has no data in this sample only because it's postponed (it samples every N seconds)
function _cmIsPostponedNoData(c)
{
	return !!(c && !c.hasData && !_cmIsDisabled(c) && !_cmHasError(c) && c.postponeEnabled && c.postponeTime > 0);
}

// Helper: tab state for a CM or a group of CMs: 'error' | 'has-data' | 'postponed' | 'no-data'
// (maps to CSS classes cm-tab-error / cm-tab-has-data / cm-tab-postponed / cm-tab-no-data in graph.html)
function _cmTabState(cms)
{
	if (cms.some(_cmHasError))                        return 'error';
	if (cms.some(function(c) { return c.hasData; }))  return 'has-data';
	if (cms.some(_cmIsPostponedNoData))               return 'postponed';
	return 'no-data';
}

// Helper: set exactly one of the error/has-data/postponed/no-data classes on a tab <li>
function _cmApplyTabState($li, state)
{
	$li.removeClass('cm-tab-has-data cm-tab-postponed cm-tab-no-data cm-tab-error').addClass('cm-tab-' + state);
}

// Re-fetch the CM list then call cmDetailLoadData — used by the timing-race retry path.
function cmDetailReloadListThenData(srvName, cmName, timestamp, type)
{
	_cmNoDataRetryDone = false;
	$.ajax({
		url: '/api/cc/mgt/cm/list',
		data: { srv: srvName, time: timestamp },
		dataType: 'text',
		success: function(data) {
			try {
				var r = JSON.parse(data);
				if (!r.error) {
					_cmListData = r;
					cmDetailUpdateTabColors(r.groups);
				}
			} catch(ex) {}
			cmDetailLoadData(srvName, cmName, timestamp, type);
		},
		error: function() {
			cmDetailLoadData(srvName, cmName, timestamp, type);
		}
	});
}

function cmDetailLoadData(srvName, cmName, timestamp, type)
{
	if (!srvName || !cmName || !timestamp) return;
	// Claim this as the newest in-flight load. Postponed CMs (see the navSample fallback below)
	// take an extra async round-trip to resolve the exact sample time — on the top history slider,
	// whose ticks are driven by the *graphs'* sample interval, the requested timestamp almost never
	// lines up with a postponed CM's own (coarser) interval, so that fallback fires on every single
	// move. That extra hop gives a second, faster-resolving load (e.g. the next slider move, or the
	// </>/<< prev/next buttons which jump straight to an exact known-good sample and never need the
	// fallback) a real chance to finish and render first — after which this slower, now-stale call's
	// own eventual success callback must not overwrite it. mySeq captured below is compared against
	// _cmDataLoadSeq in every async callback this call schedules; a mismatch means bail out quietly.
	var mySeq = ++_cmDataLoadSeq;
	_cmDbg('cmDetailLoadData ENTER', 'cm=' + cmName, 'ts=' + timestamp, 'type=' + type, 'mySeq=' + mySeq, 'isPostponeFallback=' + _cmPostponeFallback, 'splitLoadedCm=' + _cmSplitLoadedCm);
	var _isPostponeFallback = _cmPostponeFallback;
	_cmPostponeFallback = false;
	if (_cmPostponeInterval) { clearInterval(_cmPostponeInterval); _cmPostponeInterval = null; }

	// Clear previous charts immediately — prevents stale charts from a previous CM
	// lingering while the new CM's data is loading (or if it has no charts/data).
	_cmChartInstances.forEach(function(c) { try { c.destroy(); } catch(e) {} });
	_cmChartInstances = [];
	$('#cm-detail-charts').empty().hide();
	// Destroy previous split pane and reset to table-only layout — but only when actually
	// switching to a different CM. This used to run unconditionally on every call, including
	// every live-refresh tick and every history-slider move that stayed on the SAME CM — which
	// physically re-parents #cm-detail-table-wrap (via cmChartRender()'s rebuild) on every single
	// refresh and resets its scrollTop/scrollLeft to 0 (moving an element in the DOM does that
	// even when it ends up in the same place), fighting the scroll-position restore in
	// cmDetailRenderFiltered(). Skipping this when the CM hasn't changed lets cmChartRender()'s
	// own "layout unchanged" check actually take effect for repeated refreshes of the same CM;
	// a genuine CM switch still resets immediately here so there's no stale split-layout flash
	// while the new CM's data loads.
	if (_cmSplitLoadedCm !== cmName) {
		if (_cmSplitInstance) { try { _cmSplitInstance.destroy(); } catch(e) {} _cmSplitInstance = null; }
		_cmSplitDir = null;
		$('#cm-detail-content').css({ flexDirection: 'row' });
		$('#cm-detail-table-wrap').css({ width: '100%', height: '100%' });
	}
	_cmSplitLoadedCm = cmName;

	// Check collector status for this CM at this sample time
	var cmInfo = cmDetailFindCmInfo(cmName);

	// 1) Disabled at startup (version/role/DBMS config prerequisite or offline config) with no data at this sample:
	//    render the reason immediately without making a wasted /cm/data round-trip (even when postponeTime > 0 or isAppend).
	//    Note: if an Append CM is active in init (isActive !== false) and only paused/persist-disabled at runtime,
	//    let it check /cm/data first in case earlier events exist in today's DB.
	if (cmInfo && !cmInfo.hasData && cmInfo.isActive === false) {
		$('#cm-detail-loading').hide();
		_cmRenderDiagnosticCard(srvName, cmName, timestamp, type, null, cmInfo);
		return;
	}
	if (cmInfo && !cmInfo.hasData && !cmInfo.isAppend && _cmIsDisabled(cmInfo)) {
		$('#cm-detail-loading').hide();
		_cmRenderDiagnosticCard(srvName, cmName, timestamp, type, null, cmInfo);
		return;
	}

	// 2) Collector threw an exception at this sample time — show Amber warning directly
	if (cmInfo && cmInfo.exceptionMsg) {
		$('#cm-detail-loading').hide();
		_cmRenderDiagnosticCard(srvName, cmName, timestamp, type, null, cmInfo);
		return;
	}

	// 3) Active, non-append, non-postponed CM with 0 rows in this sample
	var _hasPostpone = cmInfo && cmInfo.postponeEnabled && cmInfo.postponeTime > 0;
	if (cmInfo && !cmInfo.hasData && !cmInfo.isAppend && !_hasPostpone) {
		$('#cm-detail-loading').hide();

		// Check if the collector's PCS write queue might still be draining (async timing race, live mode only).
		// Only suspect a race when MonSessionSampleDetailes didn't already confirm a 0-row sample (!cmInfo.wasSampled).
		var queueSize      = _cmListData ? (_cmListData.pcsQueueSize || 0) : 0;
		var lastPersisted  = _cmListData ? (_cmListData.pcsLastPersistedTime || '') : '';
		var mightBeRace    = !isHistoryViewActive() && !cmInfo.wasSampled && ((queueSize > 0) || (lastPersisted && lastPersisted < timestamp));

		if (mightBeRace && !_cmNoDataRetryDone) {
			_cmNoDataRetryDone = true;
			_cmSetTableHtmlGuarded('<div class="cm-status-card cm-status-empty">'
				+ '&#8987; Data is still syncing for <strong>' + escHtml(cmName) + '</strong>'
				+ ' &mdash; retrying&hellip;'
				+ '</div>');
			setTimeout(function() {
				cmDetailReloadListThenData(srvName, cmName, timestamp, type);
			}, 500);
			return;
		}

		_cmRenderDiagnosticCard(srvName, cmName, timestamp, type, null, cmInfo, mightBeRace);
		return;
	}
	_cmNoDataRetryDone = false;

	$('#cm-detail-loading').show();
	_cmClearTableForLoading();
	// Show spinner after 100ms (avoids flicker on fast responses)
	var busyTimer = setTimeout(function() {
		document.getElementById('dbx-history-get-data-bussy').style.visibility = 'visible';
	}, 100);
	$.ajax({
		url: '/api/cc/mgt/cm/data',
		data: { srv: srvName, cm: cmName, time: timestamp, type: type, showAll: _cmShowAll ? 'true' : 'false' },
		dataType: 'text',
		success: function(data) {
			// A newer cmDetailLoadData() call has since started (e.g. another slider move) —
			// this response is stale, drop it so it can't clobber the newer call's render.
			if (mySeq !== _cmDataLoadSeq) {
				_cmDbg('cmDetailLoadData SUCCESS but STALE, dropping', 'mySeq=' + mySeq, 'current=' + _cmDataLoadSeq, 'cm=' + cmName, 'ts=' + timestamp, 'type=' + type);
				return;
			}
			_cmDbg('cmDetailLoadData SUCCESS, proceeding', 'mySeq=' + mySeq, 'cm=' + cmName, 'ts=' + timestamp, 'type=' + type);
			clearTimeout(busyTimer);
			document.getElementById('dbx-history-get-data-bussy').style.visibility = 'hidden';
			$('#cm-detail-loading').hide();
			try {
				var r = JSON.parse(data);

				// --- Auto-switch to ABS when diff/rate table doesn't exist ---
				// HostMonitor CMs (iostat, vmstat, etc.) and other ABS-only CMs don't
				// have _diff/_rate tables.  When we request type=diff/rate and get
				// "table-not-found", silently switch to ABS instead of showing an error.
				// Also handle "no-data-in-window" for diff/rate: the table may exist
				// but have no rows (e.g. first sample after startup — diff needs 2 samples).
				// Exception: a postponed CM (e.g. CmExecQueryStats, every 10 min) will almost never
				// have a row within the window -- let the postpone-fallback below resolve the real
				// sample time first, keeping the requested type. Only if that retry also finds no
				// diff/rate data do we fall back to ABS here.
				var isPostponeCase = (r.error === 'no-data-in-window' && r.postponeEnabled && r.postponeTime > 0 && !_isPostponeFallback);
				if (r.error && type !== 'abs' && !isPostponeCase) {
					var isTableMissing = (r.error === 'table-not-found');
					var isNoData       = (r.error === 'no-data-in-window');
					if (isTableMissing || isNoData) {
						_cmType = 'abs';
						// Persist only when the table is structurally missing (not transient "no data")
						if (isTableMissing)
							try { localStorage.setItem('cmDetail-type-' + cmName, 'abs'); } catch(e) {}
						$('#cm-detail-type-abs').prop('checked', true);
						if (isTableMissing) {
							$('#cm-detail-type-diff, #cm-detail-type-rate')
								.prop('disabled', true)
								.attr('title', 'No Diff/Rate data for this CM');
							$('#cm-detail-label-diff, #cm-detail-label-rate').css('text-decoration', 'line-through');
						}
						_cmDbg('cmDetailLoadData: auto-switch to abs, recursing', 'cm=' + cmName, 'ts=' + timestamp, 'reason=' + r.error);
						cmDetailLoadData(srvName, cmName, timestamp, 'abs');
						return;
					}
				}
				// Postponed CM: no data at this timestamp — ask navSample for the exact last
				// DB timestamp (same source the << prev button uses), then re-fetch with it.
				// Using navSample avoids two failure modes of r.lastSampleMs: it being 0
				// (server just restarted) or off by milliseconds (±1s window miss on re-fetch).
				if (r.error === 'no-data-in-window' && r.postponeEnabled && r.postponeTime > 0
						&& !_isPostponeFallback) {
					_cmPostponeFallback = true;
					_cmDbg('cmDetailLoadData: postpone-fallback triggered, calling navSample', 'cm=' + cmName, 'requestedTs=' + timestamp);
					$.ajax({
						url: '/api/cc/mgt/cm/navSample',
						data: { srv: srvName, time: timestamp, cm: cmName, dir: 'prev' },
						dataType: 'json',
						success: function(nav) {
							if (mySeq !== _cmDataLoadSeq) {
								_cmDbg('cmDetailLoadData: navSample SUCCESS but STALE, dropping', 'mySeq=' + mySeq, 'current=' + _cmDataLoadSeq);
								return; // superseded — see top of cmDetailLoadData()
							}
							if (nav.found && nav.sampleTime) {
								_cmDbg('cmDetailLoadData: navSample resolved, recursing', 'resolvedTs=' + nav.sampleTime);
								cmDetailLoadData(srvName, cmName, nav.sampleTime, type);
							} else {
								_cmRenderDiagnosticCard(srvName, cmName, timestamp, type, r, cmInfo);
							}
						},
						error: function() {
							if (mySeq !== _cmDataLoadSeq) return;
							_cmRenderDiagnosticCard(srvName, cmName, timestamp, type, r, cmInfo);
						}
					});
					return;
				}
				if (r.error) { _cmRenderDiagnosticCard(srvName, cmName, timestamp, type, r, cmInfo); return; }

				// Case 3: data returned but no diff columns in schema
				var hasNoDiffCols = (!r.diffColumns || r.diffColumns.length === 0);
				var hasNoDiffData = (r.rowCount === 0 || hasNoDiffCols);
				$('#cm-detail-type-diff, #cm-detail-type-rate')
					.prop('disabled', hasNoDiffCols)
					.attr('title', hasNoDiffCols ? 'No Diff/Rate data for this CM' : '');
				$('#cm-detail-label-diff, #cm-detail-label-rate').css('text-decoration', hasNoDiffCols ? 'line-through' : 'none');
				if (!hasNoDiffCols) {
					$('#cm-detail-type-diff').attr('title', 'Delta values \u2014 the difference between this sample and the previous one. Displayed in blue.');
					$('#cm-detail-type-rate').attr('title', 'Rate per second \u2014 the delta divided by the elapsed time between samples, giving a per-second rate. Displayed in blue.');
				}
				if (type !== 'abs' && hasNoDiffData) {
					_cmType = 'abs';
					if (hasNoDiffCols)
						try { localStorage.setItem('cmDetail-type-' + cmName, 'abs'); } catch(e) {}
					$('#cm-detail-type-abs').prop('checked', true);
					_cmDbg('cmDetailLoadData: no diff data, recursing to abs', 'cm=' + cmName, 'ts=' + timestamp);
					cmDetailLoadData(srvName, cmName, timestamp, 'abs');
					return;
				}
				r._effectiveType = type;
				$('#cm-detail-type-' + type).prop('checked', true);
				// Update the CM tab tooltip with the confirmed description + legend from data response
				_cmSetTabTooltip(cmName, r.description, r.highlighterDescriptors);

				// UNPIVOT: a CM that holds ONE row can be shown one line per column, with Abs, Delta and Rate next to each other
				// (that needs the two other counter types as well, so they are fetched first)
				var isUnpivotCandidate = _cmUnpivotIsCandidate(r);
				$('#cm-detail-unpivot-bar').css('display', isUnpivotCandidate ? 'flex' : 'none');
				if (isUnpivotCandidate && _cmUnpivotIsOn()) {
					_cmUnpivotLoad(srvName, cmName, timestamp, type, r, mySeq);
					return;
				}

				_cmDbg('cmDetailLoadData: calling cmDetailRenderTable', 'cm=' + cmName, 'r.cmName=' + r.cmName, 'ts=' + timestamp, 'rowCount=' + r.rowCount);
				cmDetailRenderTable(r);
			} catch(ex) { cmDetailShowMsg('Parse error: ' + ex); }
		},
		error: function(xhr) {
			if (mySeq !== _cmDataLoadSeq) return;
			clearTimeout(busyTimer);
			document.getElementById('dbx-history-get-data-bussy').style.visibility = 'hidden';
			$('#cm-detail-loading').hide();
			cmDetailShowMsg('HTTP ' + xhr.status);
		}
	});
}

function cmDetailRenderTable(r)
{
	// Preserve original full columns & rows before reordering/hiding so PK calculation
	// and double-click Row Detail always see all columns (even hidden ones).
	if (!r._origColumns) {
		r._origColumns  = (r.columns  || []).slice();
		r._origTooltips = (r.tooltips || []).slice();
		r._origRows     = (r.rows     || []).slice();
	}

	// Apply preferred column order if the CM declares one
	if (r.preferredColumnOrder && r.preferredColumnOrder.length > 0)
		r = _cmApplyPreferredColumnOrder(r);

	_cmCurrentData = r;
	$('#cm-detail-type-bar').css('display', 'flex');
	$('#cm-detail-filter-bar').css('display', 'flex');
	_cmFilter = $('#cm-detail-filter-input').val() || '';
	cmDetailRenderFiltered(r, _cmFilter);
}

/**
 * Reorder columns, tooltips, isNumeric, and row values according to
 * preferredColumnOrder from the server (mirrors GTable.loadColumnLayout).
 *
 * Each entry: { columnName, viewPos, visible }
 *   viewPos = desired position (0-based); Integer.MAX_VALUE (2147483647) = last
 *   visible = false → hide the column entirely
 *
 * Columns NOT in the preferred list keep their original relative order and are
 * placed after all explicitly positioned columns (before any AS_LAST ones).
 */
function _cmApplyPreferredColumnOrder(r)
{
	var cols     = r._origColumns  || r.columns  || [];
	var tooltips = r._origTooltips || r.tooltips || [];
	var isNum    = r._origIsNumeric || r.isNumeric || [];
	var rows     = r._origRows     || r.rows     || [];
	if (cols.length === 0) return r;

	var AS_LAST = 2147483647; // ColumnHeaderPropsEntry.AS_LAST_VIEW_COLUMN

	// Build lookup: columnName → { viewPos, visible }
	var prefMap = {};
	r.preferredColumnOrder.forEach(function(p) { prefMap[p.columnName] = p; });

	// Build indices for three buckets:
	//   positioned: has explicit viewPos (not AS_LAST)
	//   unprefixed: not mentioned in preferred list — keep original order
	//   last:       viewPos === AS_LAST
	var positioned = [], unmentioned = [], last = [], hidden = [];
	cols.forEach(function(colName, origIdx) {
		var p = prefMap[colName];
		if (!p) {
			unmentioned.push(origIdx);
		} else if (p.visible === false) {
			hidden.push(origIdx);
		} else if (p.viewPos === AS_LAST) {
			last.push(origIdx);
		} else {
			positioned.push({ origIdx: origIdx, viewPos: p.viewPos });
		}
	});

	// Sort positioned by viewPos
	positioned.sort(function(a, b) { return a.viewPos - b.viewPos; });

	// Merge: positioned first, then unmentioned (original order), then last
	var newOrder = positioned.map(function(e) { return e.origIdx; })
		.concat(unmentioned)
		.concat(last);
	// hidden columns are excluded

	// Rebuild arrays in new order
	var newCols = [], newTT = [], newIsNum = [];
	newOrder.forEach(function(oi) {
		newCols.push(cols[oi]);
		newTT.push(tooltips[oi] != null ? tooltips[oi] : null);
		newIsNum.push(isNum[oi] != null ? isNum[oi] : false);
	});

	var rawRowMap = new Map();
	var newRows = rows.map(function(row) {
		var nr = [];
		newOrder.forEach(function(oi) { nr.push(row[oi]); });
		rawRowMap.set(nr, row);
		return nr;
	});

	// Return a shallow copy with reordered arrays
	var out = {};
	for (var k in r) { if (r.hasOwnProperty(k)) out[k] = r[k]; }
	out._origColumns   = cols;
	out._origTooltips  = tooltips;
	out._origIsNumeric = isNum;
	out._origRows      = rows;
	out._rawRowMap     = rawRowMap;
	out.columns        = newCols;
	out.tooltips       = newTT;
	out.isNumeric      = newIsNum;
	out.rows           = newRows;
	return out;
}

/**
 * Called from the filter input's 'oninput': waits until typing pauses before
 * re-rendering, since every render rebuilds the table and charts.
 * The value is read when the timer fires, so the latest text is always used.
 */
function cmDetailApplyFilterDebounced()
{
	clearTimeout(_cmFilterTimer);
	_cmFilterTimer = setTimeout(function() {
		_cmFilterTimer = null;
		cmDetailApplyFilter($('#cm-detail-filter-input').val() || '');
	}, _CM_FILTER_DEBOUNCE_MS);
}

/**
 * Drop a pending debounced apply without rendering, but keep the typed text in '_cmFilter'
 * so it is saved in '_cmFilterMap' when switching CM.
 */
function _cmFilterCancelPending()
{
	if (!_cmFilterTimer) return;
	clearTimeout(_cmFilterTimer);
	_cmFilterTimer = null;
	_cmFilter = $('#cm-detail-filter-input').val() || '';
}

function cmDetailApplyFilter(filter, statusText)
{
	// Immediate apply (clear button, hide-zero, sort, Enter) supersedes any pending debounced one
	clearTimeout(_cmFilterTimer);
	_cmFilterTimer = null;

	_cmFilter = filter;
	// Remember filter per-CM for this session (not persisted to localStorage)
	if (_cmName) _cmFilterMap[_cmName] = filter;
	// Persist hide-zero per-CM whenever the filter bar changes
	if (_cmName) {
		var hz = document.getElementById('cm-detail-hide-zero');
		try { localStorage.setItem('cmDetail-hideZero-' + _cmName, (hz && hz.checked) ? '1' : '0'); } catch(e) {}
	}
	if (!_cmCurrentData) return;

	// Show a status text, then yield so the browser can paint it before the (synchronous)
	// render blocks the UI. The render overwrites the text with the row count when done.
	// rAF + setTimeout: the timeout runs after the frame that shows the text has been painted.
	$('#cm-detail-filter-count').text(statusText || 'Applying filter...');
	var seq = ++_cmFilterApplySeq;
	requestAnimationFrame(function() {
		setTimeout(function() {
			// A newer apply was requested, or the panel was closed, while waiting
			if (seq !== _cmFilterApplySeq || !_cmCurrentData) return;
			cmDetailRenderFiltered(_cmCurrentData, _cmFilter);
		}, 0);
	});
}

/** Returns an HTML badge for an aggregate column type (SUM/AVG/MIN/MAX), or '' if none. */
function _cmAggSymbol(aggregateColumns, colName) {
	if (!aggregateColumns || !colName) return '';
	var agg = aggregateColumns[colName];
	if (!agg) return '';
	var sym = agg === 'SUM' ? '\u03A3'   // Σ
	        : agg === 'AVG' ? '~'
	        : agg === 'MIN' ? '\u2193'   // ↓
	        : agg === 'MAX' ? '\u2191'   // ↑
	        : '';
	var tt  = agg === 'SUM' ? 'Aggregated SUM'
	        : agg === 'AVG' ? 'Aggregated AVG (average)'
	        : agg === 'MIN' ? 'Aggregated MIN (minimum)'
	        : agg === 'MAX' ? 'Aggregated MAX (maximum)'
	        : '';
	return sym ? '<span title="' + tt + '" style="color:#888;font-size:0.85em;margin-right:2px;cursor:help;">' + sym + '</span>' : '';
}

function cmDetailRenderFiltered(r, filter)
{
	// Remember which CM run is on screen -- but only if the server confirmed the rows ARE from that run
	// (PCS writes are async, so 'lastSampleMs' can be ahead of the stored rows)
	_cmRenderedRun = (r.isLatestSample && r.lastSampleMs > 0)
		? { key: _cmSrvName + '|' + r.cmName + '|' + r.type, lastRunMs: r.lastSampleMs }
		: null;

	// cursor 'progress' while sorting (cmDetailSortCol): the render is synchronous, so the reset shows when it is done
	$('#cm-detail-table').css('cursor', '');

	// UNPIVOT: the ONE row of this CM is shown one line per column (see _cmUnpivotLoad)
	if (r._unpivot) { _cmUnpivotRender(r, filter); return; }

	// Apply the user's column layout: order + hidden columns (right-click menu, Hide/View Column dialog, header drag)
	var baseCols  = r.columns   || [];
	var baseTT    = r.tooltips  || [];
	var baseIsNum = r.isNumeric || [];
	var baseRows  = r.rows      || [];
	var colLayout  = _cmColLayout(r.cmName);
	var visColIdxs = _cmColLayoutVisibleIdxs(baseCols, colLayout); // null = all columns in their original order
	var dispCols  = visColIdxs ? visColIdxs.map(function(i) { return baseCols[i]; })  : baseCols;
	var dispTT    = visColIdxs ? visColIdxs.map(function(i) { return baseTT[i]; })    : baseTT;
	var dispIsNum = visColIdxs ? visColIdxs.map(function(i) { return baseIsNum[i]; }) : baseIsNum;

	var origCols   = r._origColumns  || baseCols;
	var origTT     = r._origTooltips || baseTT;
	var origRows   = r._origRows     || baseRows;
	var rawRowMap  = r._rawRowMap    || null;

	// Lookup raw PK column indices against origCols (works even if raw PK column is hidden in display)
	var origColIdxLC = {};
	origCols.forEach(function(c, idx) { origColIdxLC[c.toLowerCase()] = idx; });
	var rawPkIdxs = [];
	if (r.pkColumns && r.pkColumns.length > 0) {
		r.pkColumns.forEach(function(pk) {
			var idx = origColIdxLC[pk.toLowerCase()];
			if (idx !== undefined) rawPkIdxs.push({ name: pk, idx: idx });
		});
	}

	// Fallback natural identifier columns for snapshot CMs that declare no PK
	var natIdIdxs = [];
	if (rawPkIdxs.length === 0) {
		['instanceid', 'spid', 'session_id', 'pid', 'kpid', 'sid', 'connection_id', 'ecid', 'exec_context_id', 'request_id'].forEach(function(nc) {
			if (origColIdxLC[nc] !== undefined) natIdIdxs.push({ name: nc, idx: origColIdxLC[nc] });
		});
	}

	// Separate aggregate (footer) rows — they go to <tfoot> and bypass filter/sort
	// Also build stable logical row metadata BEFORE filtering/sorting so selection tracks rows across sorts & refreshes.
	var rowStates    = r.rowStates || {};
	var aggRows      = [];
	var firstDiffSet = new Set();
	var bodyRows     = [];
	var rowMetaMap   = new Map();
	var pkOccurCount = {};
	var natKeyCount  = {};
	baseRows.forEach(function(baseRow, i) {
		var dispRow = visColIdxs ? visColIdxs.map(function(ci) { return baseRow[ci]; }) : baseRow;
		var state   = rowStates[String(i)];
		if (state && state.indexOf('aggRow') >= 0) {
			aggRows.push(dispRow);
		} else {
			if (state && state.indexOf('firstDiffOrRateRow') >= 0) firstDiffSet.add(dispRow);
			var rawRow      = rawRowMap ? (rawRowMap.get(baseRow) || origRows[i] || baseRow) : (origRows[i] || baseRow);
			var modelRowIdx = bodyRows.length;
			var pkKey       = null;
			var pkOccur     = 0;
			if (rawPkIdxs.length > 0) {
				pkKey = rawPkIdxs.map(function(p) {
					var v = rawRow[p.idx];
					return p.name + '=' + (v === null || v === undefined ? '\u0000null' : String(v));
				}).join('\u0001');
				pkOccur = pkOccurCount[pkKey] || 0;
				pkOccurCount[pkKey] = pkOccur + 1;
			}
			var naturalKey = null;
			if (rawPkIdxs.length === 0 && natIdIdxs.length > 0) {
				naturalKey = natIdIdxs.map(function(p) {
					var v = rawRow[p.idx];
					return p.name + '=' + (v === null || v === undefined ? '\u0000null' : String(v));
				}).join('\u0001');
				natKeyCount[naturalKey] = (natKeyCount[naturalKey] || 0) + 1;
			}
			var rowSig = r.isAppend ? _cmRowSignature(rawRow) : null;
			rowMetaMap.set(dispRow, {
				rawRow:      rawRow,
				modelRowIdx: modelRowIdx,
				pkKey:       pkKey,
				pkOccur:     pkOccur,
				naturalKey:  naturalKey,
				rowSig:      rowSig
			});
			bodyRows.push(dispRow);
		}
	});
	// Disallow non-unique naturalKey matches across refreshes (avoids highlighting a random duplicate row)
	if (natIdIdxs.length > 0) {
		rowMetaMap.forEach(function(m) {
			if (m.naturalKey && natKeyCount[m.naturalKey] > 1) m.naturalKey = null;
		});
	}

	var result = applyRowFilter(bodyRows, dispCols, filter);
	var filteredRows = result.filteredRows;
	var filterError  = result.filterError;

	// Hide-zero filter: remove rows where every diff/rate column is 0 or null
	_cmHideZero = document.getElementById('cm-detail-hide-zero') ? document.getElementById('cm-detail-hide-zero').checked : false;
	filter = (filter || '').trim();

	// Apply column sort (stage 1=desc, stage 2=asc, stage 0=original order)
	if (_cmSort.col >= 0 && _cmSort.stage > 0 && _cmSort.col < dispCols.length) {
		var sc   = _cmSort.col;
		var desc = _cmSort.stage === 1;
		filteredRows = filteredRows.slice().sort(function(a, b) {
			var va = a[sc], vb = b[sc];
			if (va === null || va === undefined) va = '';
			if (vb === null || vb === undefined) vb = '';
			var na = Number(va), nb = Number(vb);
			if (!isNaN(na) && !isNaN(nb)) return desc ? nb - na : na - nb;
			var sa = String(va).toLowerCase(), sb = String(vb).toLowerCase();
			return desc ? (sa > sb ? -1 : sa < sb ? 1 : 0) : (sa < sb ? -1 : sa > sb ? 1 : 0);
		});
	}

	// Build diff-column and pct-column name sets (case-insensitive) for colouring
	var diffSet = {};
	if (r.diffColumns) r.diffColumns.forEach(function(dc) { diffSet[dc.toLowerCase()] = true; });
	var pctSet = {};
	if (r.pctColumns) r.pctColumns.forEach(function(pc) { pctSet[pc.toLowerCase()] = true; });
	// Client-side ID -> Name PK rewrite fallback (supports older un-restarted collectors too)
	function _cmFallbackPkRewrite(pkColLC, cols, pkSet) {
		var fbMap = cmDetailRenderFiltered._pkFb || (cmDetailRenderFiltered._pkFb = {
			'dbid':           ['DBName', 'DbName', 'dbname', 'datname', 'DB_NAME'],
			'database_id':    ['DBName', 'DbName', 'dbname'],
			'datid':          ['datname', 'dbname'],
			'reldatabase':    ['dbname', 'datname'],
			'objectid':       ['ObjectName', 'TableName'],
			'object_id':      ['ObjectName', 'TableName', 'OBJECT_NAME'],
			'data_object_id': ['OBJECT_NAME'],
			'relid':          ['relname', 'relation_name', 'tablename'],
			'relfilenode':    ['relation_name', 'relname'],
			'indexid':        ['IndexName'],
			'index_id':       ['IndexName', 'INDEX_NAME'],
			'indexrelid':     ['indexrelname'],
			'partitionid':    ['PartitionName'],
			'partition_id':   ['PartitionName', 'PARTITION_NAME'],
			'owneruserid':    ['OwnerName', 'UserName'],
			'userid':         ['usename', 'UserName', 'username'],
			'usesysid':       ['usename'],
			'file_id':        ['LogicalName', 'devicename', 'FILE_NAME', 'filename'],
			'devicenumber':   ['deviceName', 'DeviceName'],
			'segmentnumber':  ['segmentName', 'SegmentName'],
			'cacheid':        ['CacheName'],
			'moduleid':       ['ModuleName'],
			'allocatorid':    ['AllocatorName'],
			'operationid':    ['OperationName'],
			'waiteventid':    ['WaitEventDesc'],
			'event_id':       ['EVENT'],
			'statisticid':    ['Statistic'],
			'funcid':         ['funcname'],
			'tbsp_id':        ['TBSP_NAME'],
			'ts_id':          ['TABLESPACE_NAME', 'TBSP_NAME'],
			'con_id':         ['CON_NAME']
		});
		var cands = fbMap[pkColLC];
		if (!cands) return null;
		for (var ci = 0; ci < cands.length; ci++) {
			var candLC = cands[ci].toLowerCase();
			if (pkSet && pkSet[candLC]) continue;
			for (var di = 0; di < cols.length; di++) {
				if (cols[di].toLowerCase() === candLC) return cols[di];
			}
		}
		return null;
	}
	// pkRewrite: raw PK column -> friendlier column already present in the row (e.g. database_id -> DBName)
	var pkRewrite = {};
	if (r.pkRewrite) Object.keys(r.pkRewrite).forEach(function(k) { pkRewrite[k.toLowerCase()] = r.pkRewrite[k]; });
	var pkSetLC = {};
	if (r.pkColumns) r.pkColumns.forEach(function(p) { pkSetLC[p.toLowerCase()] = true; });
	// Resolve PK display columns against dispCols (preserving r.pkColumns order, using rewritten DisplayPK when present)
	var pkDisplayCols = [];
	var stickyColCandidateIdxs = [];
	if (r.pkColumns && r.pkColumns.length > 0) {
		r.pkColumns.forEach(function(pkCol) {
			var pkLC        = pkCol.toLowerCase();
			var friendly    = pkRewrite[pkLC];
			if (!friendly || friendly.toLowerCase() === pkLC) {
				var fb = _cmFallbackPkRewrite(pkLC, dispCols, pkSetLC);
				if (fb) friendly = fb;
			}
			var friendlyIdx = friendly ? dispCols.findIndex(function(c2) { return c2.toLowerCase() === friendly.toLowerCase(); }) : -1;
			var rawDispIdx  = dispCols.findIndex(function(c2) { return c2.toLowerCase() === pkLC; });
			// Guard against all-null/empty display columns (e.g. Oracle non-CDB CON_NAME=NULL while CON_ID=0,
			// or uncached relation_name='' while relid/relfilenode is populated): fall back to raw PK column.
			if (friendlyIdx >= 0 && friendlyIdx !== rawDispIdx && rawDispIdx >= 0 && bodyRows.length > 0) {
				var anyFriendlyVal = bodyRows.some(function(row) {
					var fv = row[friendlyIdx];
					return fv !== null && fv !== undefined && String(fv).trim() !== '';
				});
				if (!anyFriendlyVal) friendlyIdx = -1;
			}
			var targetIdx   = friendlyIdx >= 0 ? friendlyIdx : rawDispIdx;
			var targetLabel = friendlyIdx >= 0 ? dispCols[friendlyIdx] : (rawDispIdx >= 0 ? dispCols[rawDispIdx] : (friendly || pkCol));
			var origTargetIdx = origColIdxLC[targetLabel.toLowerCase()];
			pkDisplayCols.push({ label: targetLabel, dispIdx: targetIdx, origIdx: origTargetIdx !== undefined ? origTargetIdx : -1 });
			if (targetIdx >= 0 && stickyColCandidateIdxs.indexOf(targetIdx) < 0)
				stickyColCandidateIdxs.push(targetIdx);
		});
	}
	// Explicit stickyColumns declared by the CM (e.g. CmErrorLog timestamp column across DBMS vendors:
	// log_time / LogTime / LOG_TIME / LogDate / Time / TIMESTAMP), plus a client-side fallback for older recordings/collectors.
	var extraStickyCols = (r.stickyColumns && r.stickyColumns.length > 0) ? r.stickyColumns : null;
	if (!extraStickyCols && (!r.pkColumns || r.pkColumns.length === 0) && r.cmName === 'CmErrorLog') {
		extraStickyCols = ['log_time', 'LogTime', 'LOG_TIME', 'LogDate', 'Time', 'TIMESTAMP'];
	}
	if (extraStickyCols && extraStickyCols.length > 0) {
		extraStickyCols.forEach(function(sc) {
			if (!sc) return;
			var scLC  = String(sc).toLowerCase();
			var scIdx = dispCols.findIndex(function(c2) { return c2.toLowerCase() === scLC; });
			if (scIdx >= 0 && stickyColCandidateIdxs.indexOf(scIdx) < 0)
				stickyColCandidateIdxs.push(scIdx);
		});
	}
	// User pinned columns (right-click -> "Pin columns up to here"): every column from the left edge up to that one
	var userPinIdx = colLayout.pinUpTo ? dispCols.indexOf(colLayout.pinUpTo) : -1;
	for (var _pi = 0; _pi <= userPinIdx; _pi++) {
		if (stickyColCandidateIdxs.indexOf(_pi) < 0) stickyColCandidateIdxs.push(_pi);
	}
	stickyColCandidateIdxs.sort(function(a, b) { return a - b; });

	// Show "Sticky PK" (or "Sticky col" when driven by stickyColumns without a PK) checkbox in toolbar
	var hasStickyCandidates = stickyColCandidateIdxs.length > 0;
	var hasPkSticky         = !!(r.pkColumns && r.pkColumns.length > 0);
	$('#cm-detail-sticky-pk-bar').css('display', hasStickyCandidates ? 'inline-flex' : 'none');
	if (hasStickyCandidates) {
		$('#cm-detail-sticky-pk-text').html(hasPkSticky ? 'Sticky&nbsp;PK' : 'Sticky&nbsp;col');
		$('#cm-detail-sticky-pk-lbl').attr('title', hasPkSticky
			? 'Keep Primary Key (or Display PK) column(s) pinned to the left edge when scrolling horizontally'
			: 'Keep sticky column(s) pinned to the left edge when scrolling horizontally');
	}
	var stickyPkActive = hasStickyCandidates && _cmStickyPkIsOn();
	var stickyRankByCol = {};   // dispColIdx -> 0..K-1
	if (stickyPkActive) {
		stickyColCandidateIdxs.forEach(function(ci, k) { stickyRankByCol[ci] = k; });
	}
	var lastStickyColIdx = stickyPkActive && stickyColCandidateIdxs.length > 0
		? stickyColCandidateIdxs[stickyColCandidateIdxs.length - 1]
		: -1;
	var leadMarkerColIdx = (stickyPkActive && stickyColCandidateIdxs.length > 0) ? stickyColCandidateIdxs[0] : 0;

	// Per-column flags
	var isNumeric     = dispIsNum;
	var isDiff        = dispCols.map(function(c) { return !!diffSet[c.toLowerCase()]; });
	var isPct         = dispCols.map(function(c) { return !!pctSet[c.toLowerCase()]; });
	var effectiveType = r._effectiveType || _cmType;  // may be auto-switched to abs for ABS-only CMs

	// Apply hide-zero: drop rows where ALL diff/rate columns are 0 or null
	if (_cmHideZero && effectiveType !== 'abs') {
		var anyDiff = isDiff.some(function(d) { return d; });
		if (anyDiff) {
			filteredRows = filteredRows.filter(function(row) {
				return isDiff.some(function(d, i) {
					if (!d) return false;
					var nv = parseFloat(row[i]);
					return !isNaN(nv) && nv !== 0;
				});
			});
		}
	}

	// ---- Smart truncation limit ------------------------------------------------
	// Estimate whether the table would overflow the container and, if so, how
	// tightly we need to truncate long text cells.  This avoids needlessly
	// truncating wide error-message columns on Append CMs while still keeping
	// narrow tables that fit the viewport fully readable.
	var CHR_W    = 7.5;  // approximate pixels per character at 0.78em (~12px)
	var CELL_PAD = 18;   // Bootstrap table-sm horizontal padding (left+right) + border
	var colCount = dispCols.length || 1;
	// Sample max raw-string length per column across ALL rows (body + agg + tfoot)
	var allSampleRows = bodyRows.concat(aggRows);
	var maxColLen = [];
	for (var _ci = 0; _ci < colCount; _ci++) maxColLen.push(0);
	allSampleRows.forEach(function(row) {
		row.forEach(function(v, ci) {
			if (v === null || v === undefined || v === true || v === false) return;
			var s = String(v);
			if (s.length > maxColLen[ci]) maxColLen[ci] = s.length;
		});
	});
	// estimatedW = sum of each column's contribution (capped at 200 chars wide)
	var estimatedW = maxColLen.reduce(function(acc, len) {
		return acc + Math.min(len, 200) * CHR_W + CELL_PAD;
	}, 0);
	var containerW = ($('#cm-detail-table-wrap').width() || 900);
	var truncLimit;
	if (estimatedW <= containerW * 1.25) {
		// Table fits comfortably — no truncation needed
		truncLimit = Infinity;
	} else {
		// Distribute available width equally across columns
		var availableW = containerW * 1.1 - colCount * CELL_PAD;
		truncLimit = Math.max(120, Math.floor(availableW / colCount / CHR_W));
	}
	// A column with a user width (resized) is cut by CSS ("...") instead, so it shows as much as fits
	var userColW   = dispCols.map(function(c) { return colLayout.widths[c] || 0; });
	var truncCols  = {};   // columns where some cell was cut by truncLimit: a resize must re-render them
	// ---------------------------------------------------------------------------

	// Row count — computed AFTER hide-zero so the displayed number matches what's visible
	var hiddenBadge = (visColIdxs && visColIdxs.length < baseCols.length)
		? ' (' + (baseCols.length - visColIdxs.length) + ' hidden col)'
		: '';
	var countText = filterError
		? filterError
		: (filter || _cmHideZero)
			? (filteredRows.length + ' / ' + bodyRows.length + ' rows' + hiddenBadge)
			: (bodyRows.length + ' rows' + hiddenBadge);
	$('#cm-detail-filter-count').text(countText);
	$('#cm-detail-row-count').text(countText);

	// Info bar: show cmSampleTime and cmSampleMs alongside resolved time and row count
	var sampleInfo = '';
	if (r.cmSampleTime) sampleInfo += '&nbsp; SampleTime: <b>' + escHtml(r.cmSampleTime) + '</b>';
	if (r.cmSampleMs  ) sampleInfo += '&nbsp; SampleMs: <b>'   + escHtml(String(r.cmSampleMs)) + '</b>';

	// #cm-detail-sticky-top (info bar + postpone watermark) and <thead> stay pinned while scrolling (CSS in graph.html)
	// Colour legend of the row/cell highlighters (same as in the CM tab tooltip), at the right edge of the info bar
	var legendHtml = '', legendSeen = {};
	(r.highlighterDescriptors || []).forEach(function(hd) {
		var name = hd.name || hd.column || '';
		var key  = name + '|' + (hd.bgColor || '') + '|' + (hd.fgColor || '');
		if (!name || legendSeen[key]) return;
		legendSeen[key] = true;
		legendHtml += '<span title="' + escHtml(name) + (hd.scope === 'CELL' ? ' (colours the cell, not the row)' : '') + '">'
			+ '<i class="cm-legend-swatch" style="background:' + escHtml(hd.bgColor || '#eeeeee') + ';"></i>'
			+ escHtml(name) + (hd.scope === 'CELL' ? ' <small>(cell)</small>' : '') + '</span>';
	});
	// Not a highlighter, but a row colour too (the same colour as the Swing GUI, see the row loop below)
	if (firstDiffSet.size > 0)
		legendHtml += '<span title="New Diff or Rate entries: the first sample of this row, so there is no earlier value to calculate the Diff/Rate from (same as \'Mark new Diff or Rate entries with a Aqua Marine Green background color\' in the GUI)">'
			+ '<i class="cm-legend-swatch" style="background:rgb(102,205,170);"></i>New Diff/Rate row</span>';

	var h = '<div id="cm-detail-sticky-top"><p style="color:#6c757d;font-size:0.8em;margin:2px 0;display:flex;align-items:center;flex-wrap:wrap;column-gap:12px;">'
		+ '<span>'
		+ 'CM: <b>' + escHtml(r.cmName) + '</b>'
		+ '&nbsp; Type: <b>' + escHtml(r.type) + '</b>'
		+ sampleInfo
		+ '&nbsp; Rows: <b>' + r.rowCount + '</b></span>'
		+ (legendHtml ? '<span class="cm-legend">' + legendHtml + '</span>' : '')
		+ '</p></div>'
		+ '<table class="table table-sm table-bordered table-hover cm-lay-table" style="font-size:0.78em;white-space:nowrap;width:auto;">'
		+ '<thead class="table-light"><tr>'
		+ dispCols.map(function(c, i) {
			var indicator = (_cmSort.col === i) ? (_cmSort.stage === 1 ? ' &#9660;' : ' &#9650;') : '';
			var tt = (dispTT && dispTT[i]) ? dispTT[i] : '';
			var ttAttr = '';
			if (tt) {
				// Some tooltips are wrapped in <html>...</html> -- strip the outer wrapper so
				// inner HTML (tables, bold, line-breaks etc.) renders correctly in the tooltip.
				var ttHtml = tt.replace(/^\s*<html>\s*/i, '').replace(/\s*<\/html>\s*$/i, '').trim();
				// Bootstrap tooltip with html:true renders markup instead of raw text.
				ttAttr = ' data-bs-toggle="tooltip" data-bs-html="true" data-bs-placement="bottom" title="'
					+ ttHtml.replace(/"/g, '&quot;') + '"';
			}
			var stkRank = stickyRankByCol[i];
			var thCls = '';
			var thStyle = 'cursor:pointer;user-select:none;';
			if (stkRank !== undefined) {
				thCls = ' class="cm-sticky-col' + (i === lastStickyColIdx ? ' cm-sticky-col-last' : '') + '" data-stk-k="' + stkRank + '"';
				thStyle += 'left:var(--cm-stk-' + stkRank + ',0px);';
			}
			if (isPct[i])                                  thStyle += 'color:var(--cm-pct-fg,#cc0000);';
			else if (isDiff[i] && effectiveType !== 'abs') thStyle += 'color:var(--cm-diff-fg,#0066cc);';
			var pkIcon = pkDisplayCols.some(function(pc) { return pc.dispIdx === i; }) ? '<span class="cm-pk-key">&#128273;</span>' : '';
			return '<th data-ci="' + i + '"' + thCls + ' style="' + thStyle + '" onclick="cmDetailSortCol(' + i + ');"' + ttAttr + '>'
				+ pkIcon + escHtml(c) + indicator
				+ '<span class="cm-col-grip" title="Drag to resize the column &middot; Double-click: fit to content"></span></th>';
		}).join('')
		+ '</tr></thead><tbody>';

	// Pre-process highlighter descriptors: build column-index lookups against origCols so rules
	// continue working even when their condition column was hidden from display!
	var hlRules = _cmHighlighterPrepare(r.highlighterDescriptors, origCols);
	var dispToOrigColIdx = dispCols.map(function(c) { return origColIdxLC[c.toLowerCase()]; });

	var sampleKey     = String(r.cmSampleTime || r.resolvedTime || _cmTimestamp || '');
	var curSel        = r.cmName ? _cmSelectedRowMap[r.cmName] : null;
	var curSelColName = r.cmName ? _cmSelectedColMap[r.cmName] : null;
	var curSelColIdx  = curSelColName ? dispCols.indexOf(curSelColName) : -1;
	var isSameSample  = !!(curSel && curSel.sampleKey && curSel.sampleKey === sampleKey);

	if (!filteredRows || filteredRows.length === 0) {
		_cmDetailClickRows = {
			columns:     dispCols,
			tooltips:    dispTT,
			rows:        [],
			rowMetas:    [],
			aggRows:     aggRows,
			isNumeric:   isNumeric,
			rawColumns:  origCols,
			rawTooltips: origTT,
			sampleKey:   sampleKey,
			hasPk:       rawPkIdxs.length > 0,
			isAppend:    !!r.isAppend,
			truncCols:   truncCols,
			cmData:      r
		};
		h += '<tr><td colspan="' + dispCols.length + '" style="text-align:center;color:#6c757d;">'
			+ (filter ? 'No rows match filter' : (r.isAppend && !r.showAll) ? 'No new records in this sample' : 'No rows') + '</td></tr>';
	} else {
		var filteredMetas = filteredRows.map(function(row) { return rowMetaMap.get(row); });
		// Resolve which filtered row (if any) matches the persisted selection for this CM
		var matchedRi = _cmFindSelectedRowIndex(curSel, filteredMetas, rawPkIdxs.length > 0, isSameSample, !!r.isAppend);

		// Store rows + metadata for single-click mark, double-click detail modal & right-click context menu
		_cmDetailClickRows = {
			columns:     dispCols,
			tooltips:    dispTT,
			rows:        filteredRows,
			rowMetas:    filteredMetas,
			aggRows:     aggRows,
			isNumeric:   isNumeric,
			rawColumns:  origCols,
			rawTooltips: origTT,
			sampleKey:   sampleKey,
			hasPk:       rawPkIdxs.length > 0,
			isAppend:    !!r.isAppend,
			truncCols:   truncCols,
			cmData:      r
		};
		filteredRows.forEach(function(row, ri) {
			var meta     = filteredMetas[ri];
			var rawRow   = meta ? meta.rawRow : row;
			var isRowSel = (ri === matchedRi);
			// Evaluate highlighter rules against full rawRow
			var hlResult = _cmHighlighterEval(hlRules, rawRow);

			// Row background/foreground from ROW-scope highlighter rules.
			// We push the color down to each <td> instead of <tr> because
			// Bootstrap's td backgrounds (striping, hover) would otherwise
			// override a <tr> background-color.
			var rowTitle = 'Click to mark row \u00b7 Double-click for full row details \u00b7 Right-click for menu';
			if (pkDisplayCols.length > 0) {
				rowTitle += '\nPK: ' + pkDisplayCols.map(function(pc) {
					var v = pc.dispIdx >= 0 ? row[pc.dispIdx] : (pc.origIdx >= 0 ? rawRow[pc.origIdx] : undefined);
					return pc.label + '=' + (v === null || v === undefined ? 'null' : v);
				}).join(', ');
			}
			h += '<tr data-ri="' + ri + '"' + (isRowSel ? ' class="cm-row-selected"' : '') + ' style="cursor:pointer;" title="' + escHtml(rowTitle) + '">'
				+ row.map(function(v, i) {
				var stkRank = stickyRankByCol[i];
				var tdClasses = [];
				if (stkRank !== undefined) {
					tdClasses.push('cm-sticky-col');
					if (i === lastStickyColIdx) tdClasses.push('cm-sticky-col-last');
				}
				if (i === leadMarkerColIdx) tdClasses.push('cm-row-lead-marker');
				if (isRowSel && i === curSelColIdx) tdClasses.push('cm-cell-selected');
				var tdClsAttr = tdClasses.length
					? (' class="' + tdClasses.join(' ') + '"' + (stkRank !== undefined ? ' data-stk-k="' + stkRank + '"' : ''))
					: '';

				var style = 'style="';
				if (stkRank !== undefined) style += 'left:var(--cm-stk-' + stkRank + ',0px);';
				if (isNumeric[i]) style += 'text-align:right;';
				// PCT columns: red, bold when non-zero, with percent bar — shown even in ABS mode
				// Use background-image (not shorthand 'background') so background-color on sticky/selected cells stays intact underneath
				if (isPct[i]) {
					style += 'color:var(--cm-pct-fg,#cc0000);';
					var _pctVal = parseFloat(v);
					if (isNumeric[i] && !isNaN(_pctVal) && _pctVal !== 0) style += 'font-weight:bold;';
					if (isNumeric[i] && !isNaN(_pctVal) && _pctVal > 0) {
						var pctW = Math.min(100, Math.max(0, _pctVal));
						style += 'background-image:linear-gradient(to right,rgba(220,53,69,0.12) ' + pctW + '%,transparent ' + pctW + '%);';
					}
				} else if (isDiff[i] && effectiveType !== 'abs') {
					style += 'color:var(--cm-diff-fg,#0066cc);';
					// Bold when non-zero numeric (mirrors Active Statements colouring)
					var _numVal = parseFloat(v);
					if (isNumeric[i] && !isNaN(_numVal) && _numVal !== 0) style += 'font-weight:bold;';
				}
				// Apply row-level highlight to each td (beats Bootstrap's td striping/hover)
				// The colour is also put in --hl-bg / --hl-fg: in dark mode (graph.html CSS, #cm-detail-panel.cm-dark)
				// it is mixed into a dark tint, so the light highlight colours stay readable with light text
				if (hlResult.rowBg && !isPct[i]) style += _cmHlBgStyle(hlResult.rowBg);
				else if (firstDiffSet.has(row) && !isPct[i]) style += _cmHlBgStyle('rgb(102,205,170)');
				if (hlResult.rowFg) style += _cmHlFgStyle(hlResult.rowFg);
				// Cell-level highlighter overrides (win over row-level)
				var origCi = dispToOrigColIdx[i];
				var cellHl = origCi !== undefined ? hlResult.cells[origCi] : null;
				if (cellHl) {
					if (cellHl.bg) style += _cmHlBgStyle(cellHl.bg);
					if (cellHl.fg) style += _cmHlFgStyle(cellHl.fg);
				}
				style += '"';
				var cell;
				if (v === null || v === undefined)
					cell = '<span style="color:#aaa">null</span>';
				else if (v === true || v === false)
					cell = '<input type="checkbox"' + (v ? ' checked' : '') + ' onclick="return false;" style="cursor:default;pointer-events:none;">';
				else {
					// Format large numbers with thousands separators for readability
					var formatted = isNumeric[i] ? _cmFmtNum(v) : null;
					var s = formatted !== null ? formatted : String(v);
					if (userColW[i] > 0) {
						// User width: CSS cuts it; the full text as tooltip when it probably does not fit
						cell = (s.length * CHR_W > userColW[i] - 8)
							? '<span title="' + escHtml(s.replace(/<[^>]+>/g, '').trim().substring(0, 500)) + '">' + escHtml(s) + '</span>'
							: escHtml(s);
					} else if (s.length > truncLimit) {
						var plain = s.replace(/<[^>]+>/g, '').trim();
						cell = '<span title="' + escHtml(plain.substring(0, 500)) + '">'
							+ escHtml(plain.substring(0, truncLimit)) + '\u2026</span>';
						truncCols[dispCols[i]] = true;
					} else {
						cell = escHtml(s);
					}
				}
				var titleAttr = '';
				var colName = dispCols[i] || null;
				if (colName && isNumeric[i] && /bytes/i.test(colName)) {
					var numV = parseFloat(v);
					if (!isNaN(numV) && numV > 0) {
						var humanBytes = _cmBytesToHuman(numV);
						if (humanBytes) titleAttr = ' title="' + escHtml(humanBytes) + '"';
					}
				}
				return '<td data-ci="' + i + '"' + tdClsAttr + ' ' + style + titleAttr + '>' + cell + '</td>';
			}).join('') + '</tr>';
		});
	}
	h += '</tbody>';
	// Aggregate rows → <tfoot> (pinned at bottom, excluded from sort/filter)
	if (aggRows.length > 0) {
		h += '<tfoot>';
		aggRows.forEach(function(row) {
			h += '<tr>'
				+ row.map(function(v, i) {
					var colName = dispCols[i] || null;
					var agg     = (r.aggregateColumns && colName) ? r.aggregateColumns[colName] : null;
					var aggTt   = agg === 'SUM' ? 'Aggregated SUM'
					            : agg === 'AVG' ? 'Aggregated AVG (average)'
					            : agg === 'MIN' ? 'Aggregated MIN (minimum)'
					            : agg === 'MAX' ? 'Aggregated MAX (maximum)'
					            : '';
					var stkRank = stickyRankByCol[i];
					var tfCls = stkRank !== undefined
						? (' class="cm-sticky-col' + (i === lastStickyColIdx ? ' cm-sticky-col-last' : '') + '" data-stk-k="' + stkRank + '"')
						: '';
					var style = 'style="background-color:var(--cm-sum-bg,rgb(222,246,250));'; // summary (Total) row
					if (stkRank !== undefined) style += 'left:var(--cm-stk-' + stkRank + ',0px);';
					if (isNumeric[i]) style += 'text-align:right;';
					style += '"';
					if (colName && /bytes/i.test(colName)) {
						var _numV = parseFloat(v);
						if (!isNaN(_numV) && _numV > 0) {
							var _humanBytes = _cmBytesToHuman(_numV);
							if (_humanBytes) aggTt = (aggTt ? aggTt + '  |  ' : '') + _humanBytes;
						}
					}
					var titleAttr = aggTt ? ' title="' + aggTt + '"' : '';
					var sym = _cmAggSymbol(r.aggregateColumns, colName);
					var cellContent;
					if (v === null || v === undefined)
						cellContent = sym + '<span style="color:#aaa">null</span>';
					else {
						var formatted = isNumeric[i] ? _cmFmtNum(v) : null;
						var s = formatted !== null ? formatted : String(v);
						if (s.length > truncLimit && !(userColW[i] > 0)) {
							var plain = s.replace(/<[^>]+>/g, '').trim();
							cellContent = sym + '<span title="' + escHtml(plain.substring(0, 500)) + '">'
								+ escHtml(plain.substring(0, truncLimit)) + '\u2026</span>';
							truncCols[dispCols[i]] = true;
						} else {
							cellContent = sym + escHtml(s);
						}
					}
					return '<td data-ci="' + i + '"' + tfCls + ' ' + style + titleAttr + '>' + cellContent + '</td>';
				}).join('') + '</tr>';
		});
		h += '</tfoot>';
	}
	h += '</table>';

	// Restore scroll position from localStorage (persists across tab switches and panel close/reopen)
	// The scrollable element is #cm-detail-table-wrap (inside the Split.js pane)
	var $scrollPane = $('#cm-detail-table-wrap');
	var scrollKey   = _scrPfx + 'cmDetail-scroll-' + (r.cmName || 'default');
	var savedTop    = 0, savedLeft = 0;
	try {
		var saved = JSON.parse(localStorage.getItem(scrollKey) || 'null');
		if (saved) { savedTop = saved.top || 0; savedLeft = saved.left || 0; }
	} catch(e) {}
	_cmDbg('cmDetailRenderFiltered: read saved scroll', 'r.cmName=' + r.cmName, 'scrollKey=' + scrollKey, 'savedTop=' + savedTop, 'savedLeft=' + savedLeft);

	// Destroy existing tooltip instances before replacing the DOM (prevents orphaned tooltip divs)
	_cmDisposeTableTooltips();
	$('#cm-detail-table').html(h);
	_cmApplyColWidthCss(dispCols, colLayout);

	// Postpone watermark: prepend a subtle banner when postpone is active.
	// In history mode: show prev/next sample navigation instead of a live countdown.
	// An Append CM with no new records at this sample has no rows (so no cmSampleTime) -- use resolvedTime.
	var _wmSampleTs = r.cmSampleTime || r.resolvedTime;
	if (r.postponeEnabled && r.postponeTime > 0 && _wmSampleTs) {
		var _durStr   = _cmFmtDuration(r.postponeTime);
		var _wm;
		if (isHistoryViewActive()) {
			// History mode — navigate to the actual adjacent DB samples (same as << / >>)
			// Buttons rendered with placeholder text; async navSample calls fill in real timestamps.
			var _curLabel = moment(_wmSampleTs).format('HH:mm');
			var _prevBtn = '<button id="cm-postpone-prev-lnk" type="button"'
				+ ' class="btn btn-sm btn-outline-secondary py-0 px-2"'
				+ ' onclick="_cmDetailNav(\'prev\')" title="Previous postpone sample">'
				+ '&laquo; &hellip;</button>';
			var _nextBtn = '<button id="cm-postpone-next-lnk" type="button"'
				+ ' class="btn btn-sm btn-outline-secondary py-0 px-2"'
				+ ' onclick="_cmDetailNav(\'next\')" title="Next postpone sample">'
				+ '&hellip; &raquo;</button>';
			_wm = '<div id="cm-postpone-watermark" class="py-1 px-2 mb-1"'
				+ ' style="font-size:0.85em;background-color:#fff3cd;border:1px solid #ffc107;border-radius:4px;color:#856404;display:flex;align-items:center;gap:6px;">'
				+ '&#9201; <strong>Postpone</strong> (interval: ' + escHtml(_durStr) + ') &mdash; '
				+ _prevBtn
				+ ' <span id="cm-postpone-cur-ts" style="font-weight:600;">@' + escHtml(_curLabel) + '</span> '
				+ _nextBtn + '</div>';
			$('#cm-detail-sticky-top').prepend(_wm);

			// Async-fetch real prev/next timestamps and update the button labels
			var _navTs  = _cmTimestampMs || _wmSampleTs;
			var _navSrv = _cmSrvName;
			var _navCm  = _cmName;
			var _today  = moment().format('YYYY-MM-DD');
			var _fmtNavTs = function(ts) {
				var m = moment(ts);
				return m.format('YYYY-MM-DD') === _today ? m.format('HH:mm') : m.format('YYYY-MM-DD HH:mm');
			};
			if (_navTs && _navSrv && _navCm) {
				$.ajax({ url: '/api/cc/mgt/cm/navSample', data: { srv: _navSrv, time: _navTs, cm: _navCm, dir: 'prev' }, dataType: 'json',
					success: function(nr) {
						if (nr && nr.found) {
							var _ts = moment(nr.sampleTime).format('HH:mm:ss');
							$('#cm-postpone-prev-lnk').html('&laquo; ' + escHtml(_fmtNavTs(nr.sampleTime))).attr('title', 'Previous postpone sample @ ' + _ts);
						} else {
							$('#cm-postpone-prev-lnk').html('&laquo; (none)').prop('disabled', true).attr('title', 'No previous postpone sample');
						}
					}
				});
				$.ajax({ url: '/api/cc/mgt/cm/navSample', data: { srv: _navSrv, time: _navTs, cm: _navCm, dir: 'next' }, dataType: 'json',
					success: function(nr) {
						if (nr && nr.found) {
							var _ts = moment(nr.sampleTime).format('HH:mm:ss');
							$('#cm-postpone-next-lnk').html(escHtml(_fmtNavTs(nr.sampleTime)) + ' &raquo;').attr('title', 'Next postpone sample @ ' + _ts);
						} else {
							$('#cm-postpone-next-lnk').html('(none) &raquo;').prop('disabled', true).attr('title', 'No next postpone sample');
						}
					}
				});
			}
		} else {
			// Live mode — countdown to next expected sample, from when the CM last actually ran
			// (lastSampleMs = collector's last refresh). The newest stored row is not that for an
			// Append CM: a refresh that finds nothing new stores no row.
			var _lastRunMs = (r.lastSampleMs > 0) ? r.lastSampleMs : new Date(_wmSampleTs).getTime();
			var _nextAt = _lastRunMs + r.postponeTime * 1000;
			_wm = '<div id="cm-postpone-watermark" class="py-1 px-2 mb-1"'
				+ ' style="font-size:0.85em;background-color:#fff3cd;border:1px solid #ffc107;border-radius:4px;color:#856404;">'
				+ '&#9201; <strong>Postpone enabled</strong> (interval: ' + escHtml(_durStr) + ') &mdash; next sample in approx '
				+ '<strong id="cm-postpone-countdown"></strong>'
				+ '<span id="cm-postpone-force" class="ms-2">'
				+ ' <button type="button" data-refresh-now="false" class="btn btn-sm btn-outline-warning py-0"'
				+ ' style="font-size:0.95em;color:#856404;"'
				+ ' title="Include this CM in the collector&#39;s next regular sample (ignoring postpone, just once)">'
				+ '<i class="fa fa-clock-o"></i> Next sample</button>'
				+ ' <button type="button" data-refresh-now="true" class="btn btn-sm btn-outline-warning py-0"'
				+ ' style="font-size:0.95em;color:#856404;"'
				+ ' title="Include this CM and start a new sample right away.&#10;Note: that sample is taken early for ALL CMs (shorter sample interval)">'
				+ '<i class="fa fa-refresh"></i> Collect now</button>'
				+ '</span></div>';
			$('#cm-detail-sticky-top').prepend(_wm);
			_cmInitForceButtons(r);
			var _updWm = function() { $('#cm-postpone-countdown').text(_cmFmtCountdown(_nextAt - Date.now())); };
			_updWm();
			if (!_cmPostponeInterval)
				_cmPostponeInterval = setInterval(_updWm, 1000);
		}
	}

	// Postponed CM showing rows from an earlier sample while a NEWER refresh failed with an exception:
	// prepend an Amber banner so the error isn't silently hidden behind the older good rows.
	if (r.latestExceptionMsg) {
		var _leHtml = '<div class="py-1 px-2 mb-1 cm-status-amber" style="font-size:0.84em;border-radius:4px;border:1px solid #f59e0b;border-left:4px solid #d97706;">'
			+ '&#9888; <strong>Latest refresh failed</strong>'
			+ (r.cmSampleTime ? ' <span style="opacity:0.85;">(showing previous sample @ ' + escHtml(r.cmSampleTime) + ')</span>' : '')
			+ ': ' + escHtml(r.latestExceptionMsg);
		if (r.latestExceptionFullText) {
			_leHtml += '<details style="margin-top:3px;"><summary style="cursor:pointer;">Full stack trace</summary>'
				+ '<pre style="font-size:0.82em;white-space:pre-wrap;margin:4px 0 0;">' + escHtml(r.latestExceptionFullText) + '</pre></details>';
		}
		_leHtml += '</div>';
		$('#cm-detail-sticky-top').prepend(_leHtml);
	}

	// Non-configured monitoring warning (e.g. ASE MDA partial configuration)
	if (r.hasNonConfiguredMonitoring) {
		var _ncParams = r.nonConfiguredMonitoringMissingParams ? '<code>' + escHtml(r.nonConfiguredMonitoringMissingParams) + '</code>' : 'some required DBMS configuration options';
		var _ncHtml = '<div class="py-1 px-2 mb-1 cm-status-amber" style="font-size:0.84em;border-radius:4px;border:1px solid #f59e0b;border-left:4px solid #d97706;">'
			+ '&#9888; <strong>Warning: Counters may be incomplete</strong> &mdash; missing DBMS configuration: ' + _ncParams;
		if (r.nonConfiguredMonitoringMessage) {
			_ncHtml += '<details style="margin-top:3px;"><summary style="cursor:pointer;">Server message(s)</summary>'
				+ '<div style="font-size:0.9em;white-space:pre-wrap;margin-top:3px;">' + escHtml(r.nonConfiguredMonitoringMessage) + '</div></details>';
		}
		_ncHtml += '</div>';
		$('#cm-detail-sticky-top').prepend(_ncHtml);
	}

	// Advisory / partial-configuration warnings (e.g. Postgres auto_explain.log_verbose = off)
	if (Array.isArray(r.configWarnings) && r.configWarnings.length > 0) {
		var _cwHtml = _cmBuildConfigWarningsBannerHtml(_cmSrvName, r.cmName, r.configWarnings, false);
		if (_cwHtml)
			$('#cm-detail-sticky-top').prepend(_cwHtml);
	}

	// Sticky column headers sit just below the sticky info bar -- its height varies (watermark, legend lines)
	_cmTrackStickyTopHeight();

	// Activate Bootstrap tooltips on the freshly rendered column headers
	$('#cm-detail-table th[data-bs-toggle="tooltip"]').tooltip({ container: '#cm-detail-panel' });

	// Bind single-click (mark row), double-click (Row Detail modal), and right-click (context menu)
	_cmBindTableInteractions(r);

	// Restore scroll position. Setting scrollTop/scrollLeft programmatically fires a native
	// 'scroll' event just like a real user scroll — and if THIS sample's table happens to be
	// narrower/shorter than when the position was saved (different row/column content at a
	// different history timestamp), the browser silently clamps the value we set. Left alone,
	// that clamped value would flow straight into the scroll-save listener below and overwrite
	// the good saved position with the wrong (clamped) one — invisible on this render, but then
	// wrongly "restored" as position 0-ish on the *next* render. _cmRestoringScroll tells the
	// save listener to ignore 'scroll' events for the duration of this restore (including any
	// reflow cmChartRender() below triggers) so a clamp here can never corrupt the saved value.
	_cmRestoringScroll = true;
	// Restore immediately (works when content height is already known)
	$scrollPane.scrollTop(savedTop).scrollLeft(savedLeft);
	_cmDbg('cmDetailRenderFiltered: restore #1 (immediate)', 'wanted=' + savedTop + '/' + savedLeft,
		'got=' + $scrollPane.scrollTop() + '/' + $scrollPane.scrollLeft(),
		'scrollWidth=' + $scrollPane[0].scrollWidth, 'clientWidth=' + $scrollPane[0].clientWidth);
	// Also restore after a tick in case the browser resets scroll after DOM update
	setTimeout(function() {
		$scrollPane.scrollTop(savedTop).scrollLeft(savedLeft);
		_cmDbg('cmDetailRenderFiltered: restore #2 (setTimeout 1ms)', 'wanted=' + savedTop + '/' + savedLeft,
			'got=' + $scrollPane.scrollTop() + '/' + $scrollPane.scrollLeft());
	}, 1);

	// Render chart(s) if the CM declares any chart descriptors
	cmChartRender(r, filteredRows);
	// Measure sticky PK column widths AFTER cmChartRender (Split.js may have resized #cm-detail-table-wrap)
	_cmUpdateStickyColOffsets();
	_cmDbg('cmDetailRenderFiltered: after cmChartRender', 'scrollLeft-now=' + $scrollPane.scrollLeft());

	// Re-enable scroll-position saving once this render's restore (and any Split.js/chart
	// reflow above) has settled — well before the save listener's own 200ms debounce could
	// fire from a stray scroll event caused by the above, but after all of it has happened.
	setTimeout(function() {
		_cmRestoringScroll = false;
		_cmDbg('cmDetailRenderFiltered: _cmRestoringScroll cleared', 'finalScrollLeft=' + $scrollPane.scrollLeft());
	}, 60);
}

//-----------------------------------------------------------
// HIGHLIGHTER ENGINE — evaluates CmHighlighterDescriptor rules
//-----------------------------------------------------------

/**
 * Pre-process highlighter descriptors: resolve column indices,
 * sort by priority.  Returns an array of rule objects ready for _cmHighlighterEval.
 * @param descriptors  Array of {name,column,operator,value,compareColumn,scope,highlightColumns,bgColor,fgColor,priority}
 * @param columns      Array of column names (from the data response)
 * @returns Array of pre-processed rules, or empty array if no descriptors
 */
function _cmHighlighterPrepare(descriptors, columns)
{
	if (!descriptors || !descriptors.length || !columns) return [];

	// Build case-insensitive column name → index map
	var colIdx = {};
	for (var i = 0; i < columns.length; i++)
		colIdx[columns[i].toLowerCase()] = i;

	var rules = [];
	for (var d = 0; d < descriptors.length; d++) {
		var desc = descriptors[d];
		var ci = (desc.column) ? colIdx[desc.column.toLowerCase()] : undefined;
		// Skip rules where the condition column doesn't exist in this result set
		if (ci === undefined && desc.operator !== 'NOT_EMPTY' && desc.operator !== 'IS_EMPTY') {
			// For NOT_EMPTY / IS_EMPTY we still need the column index
			if (desc.column) continue;
		}
		if (ci === undefined && desc.column) ci = colIdx[desc.column.toLowerCase()];
		if (ci === undefined) continue;

		var rule = {
			name:       desc.name || '',
			colIdx:     ci,
			op:         desc.operator || 'GT',
			value:      desc.value,
			scope:      desc.scope || 'ROW',
			bgColor:    desc.bgColor || null,
			fgColor:    desc.fgColor || null,
			priority:   desc.priority || 100,
			// Column-to-column: resolve the other column index
			cmpColIdx:  undefined,
			// Cell scope: resolve highlight column indices
			hlColIdxs:  null
		};

		// Column-to-column comparison
		if (desc.compareColumn) {
			var cci = colIdx[desc.compareColumn.toLowerCase()];
			if (cci === undefined) continue; // compare column missing
			rule.cmpColIdx = cci;
		}

		// Cell scope highlight columns
		if (rule.scope === 'CELL') {
			var hcols = desc.highlightColumns;
			if (!hcols || !hcols.length) hcols = [desc.column]; // default to condition column
			rule.hlColIdxs = [];
			for (var hi = 0; hi < hcols.length; hi++) {
				var hci = colIdx[hcols[hi].toLowerCase()];
				if (hci !== undefined) rule.hlColIdxs.push(hci);
			}
			if (rule.hlColIdxs.length === 0) continue; // no valid highlight columns
		}

		rules.push(rule);
	}

	// Sort by priority (lower first — later rules override earlier ones)
	rules.sort(function(a, b) { return a.priority - b.priority; });
	return rules;
}

/**
 * Evaluate all prepared highlighter rules against a single row.
 * @param rules  Pre-processed rules from _cmHighlighterPrepare
 * @param row    Array of cell values
 * @returns {rowBg, rowFg, cells: {}} where cells is a sparse map: colIdx → {bg,fg}
 */
function _cmHighlighterEval(rules, row)
{
	var result = { rowBg: null, rowFg: null, cells: {} };
	if (!rules || !rules.length) return result;

	for (var r = 0; r < rules.length; r++) {
		var rule = rules[r];
		var val  = row[rule.colIdx];

		// Evaluate condition
		var match = false;
		switch (rule.op) {
			// Numeric comparisons against constant
			case 'GT': match = _hlNum(val) !== null && _hlNum(val) >  Number(rule.value); break;
			case 'GE': match = _hlNum(val) !== null && _hlNum(val) >= Number(rule.value); break;
			case 'LT': match = _hlNum(val) !== null && _hlNum(val) <  Number(rule.value); break;
			case 'LE': match = _hlNum(val) !== null && _hlNum(val) <= Number(rule.value); break;
			case 'EQ': match = _hlNum(val) !== null && _hlNum(val) === Number(rule.value); break;
			case 'NE': match = _hlNum(val) !== null && _hlNum(val) !== Number(rule.value); break;

			// Column-to-column comparisons
			case 'GT_COL': match = _hlNum(val) !== null && _hlNum(row[rule.cmpColIdx]) !== null && _hlNum(val) >  _hlNum(row[rule.cmpColIdx]); break;
			case 'GE_COL': match = _hlNum(val) !== null && _hlNum(row[rule.cmpColIdx]) !== null && _hlNum(val) >= _hlNum(row[rule.cmpColIdx]); break;
			case 'LT_COL': match = _hlNum(val) !== null && _hlNum(row[rule.cmpColIdx]) !== null && _hlNum(val) <  _hlNum(row[rule.cmpColIdx]); break;
			case 'LE_COL': match = _hlNum(val) !== null && _hlNum(row[rule.cmpColIdx]) !== null && _hlNum(val) <= _hlNum(row[rule.cmpColIdx]); break;
			case 'EQ_COL': match = _hlNum(val) !== null && _hlNum(row[rule.cmpColIdx]) !== null && _hlNum(val) === _hlNum(row[rule.cmpColIdx]); break;
			case 'NE_COL': match = _hlNum(val) !== null && _hlNum(row[rule.cmpColIdx]) !== null && _hlNum(val) !== _hlNum(row[rule.cmpColIdx]); break;

			// String operations
			case 'STARTS_WITH': match = val !== null && val !== undefined && String(val).toLowerCase().indexOf(String(rule.value).toLowerCase()) === 0; break;
			case 'CONTAINS':    match = val !== null && val !== undefined && String(val).toLowerCase().indexOf(String(rule.value).toLowerCase()) >= 0; break;
			case 'EQUALS':      match = val !== null && val !== undefined && String(val).toLowerCase() === String(rule.value).toLowerCase(); break;
			case 'NOT_EQUALS':  match = val !== null && val !== undefined && String(val).toLowerCase() !== String(rule.value).toLowerCase(); break;
			case 'NOT_EMPTY':   match = val !== null && val !== undefined && String(val).trim() !== ''; break;
			case 'IS_EMPTY':    match = val === null || val === undefined || String(val).trim() === ''; break;

			// Boolean
			case 'IS_TRUE':  match = val === true  || String(val).toLowerCase() === 'true'  || val === 1; break;
			case 'IS_FALSE': match = val === false || String(val).toLowerCase() === 'false' || val === 0 || val === null || val === undefined; break;
		}

		if (!match) continue;

		// Apply styling
		if (rule.scope === 'CELL' && rule.hlColIdxs) {
			for (var ci = 0; ci < rule.hlColIdxs.length; ci++) {
				var idx = rule.hlColIdxs[ci];
				if (!result.cells[idx]) result.cells[idx] = {};
				if (rule.bgColor) result.cells[idx].bg = rule.bgColor;
				if (rule.fgColor) result.cells[idx].fg = rule.fgColor;
			}
		} else {
			// ROW scope: reset rowFg when a higher-priority rule overrides rowBg without its own fgColor
			if (rule.bgColor) { result.rowBg = rule.bgColor; result.rowFg = rule.fgColor || null; }
			else if (rule.fgColor) { result.rowFg = rule.fgColor; }
		}
	}

	return result;
}

/** Inline style for a highlight background / text colour, also as --hl-bg / --hl-fg (dark mode tints them, see graph.html) */
function _cmHlBgStyle(c) { return '--hl-bg:' + c + ';background-color:' + c + ';'; }
function _cmHlFgStyle(c) { return '--hl-fg:' + c + ';color:' + c + ';'; }

/** Parse value as number, return null if not numeric. */
function _hlNum(v)
{
	if (v === null || v === undefined) return null;
	if (typeof v === 'number') return v;
	var n = parseFloat(v);
	return isNaN(n) ? null : n;
}


//-----------------------------------------------------------
// NUMBER FORMATTING — locale-aware thousands separators
//-----------------------------------------------------------

// Persisted number format: 'locale' or 'spaces' (default 'spaces')
var _cmNumFmtMode = (function() {
	try { return localStorage.getItem('cmDetail-numFmt') || 'spaces'; } catch(e) { return 'spaces'; }
}());

// Lazily created formatters
var _cmNumFmtLocale = null;  // Intl.NumberFormat for 'locale' mode
var _cmNumFmtDecSep = null;  // locale decimal separator (for 'spaces' mode)

/** Called when the user changes the Number Format radio. */
function cmDetailNumFmtChanged(mode)
{
	_cmNumFmtMode = mode;
	try { localStorage.setItem('cmDetail-numFmt', mode); } catch(e) {}
	// Reset cached formatters so they are rebuilt with the new mode
	_cmNumFmtLocale = null;
	_cmNumFmtDecSep = null;
	// Re-render the current table without re-fetching
	if (_cmCurrentData) cmDetailRenderFiltered(_cmCurrentData, _cmFilter);
}

/** Initialise the radio buttons from the persisted setting (call once on page load). */
function cmDetailNumFmtInit()
{
	var el = document.getElementById('cm-detail-numfmt-' + _cmNumFmtMode);
	if (el) el.checked = true;
}

/**
 * Move the history timeline slider to the nearest sample at or after targetTsStr,
 * then fire its change event (which triggers cmDetailSliderRefresh automatically).
 * Falls back to cmDetailLoadList if the slider or moments array isn't available.
 */
function cmPostponeSliderGoTo(targetTsStr)
{
	var slider = document.getElementById('dbx-history-timeline-slider');
	var arr    = (typeof _lastHistoryMomentsArray !== 'undefined') ? _lastHistoryMomentsArray : null;
	if (!slider || !arr || !arr.length) {
		// Fallback: direct load (no slider to move)
		if (_cmSrvName) cmDetailLoadList(_cmSrvName, targetTsStr);
		return;
	}
	var targetMs = moment(targetTsStr).valueOf();
	// Find nearest index (same logic as getHistoryArrayPosForTs in dbxGraphPage.js)
	var idx = arr.length - 1;
	for (var i = 0; i < arr.length; i++) {
		var start = arr[i].valueOf();
		var end   = (i + 1 < arr.length) ? arr[i + 1].valueOf() : start + 60000;
		if (targetMs >= start && targetMs < end) { idx = i; break; }
	}
	slider.value = idx + 1; // slider is 1-indexed
	slider.dispatchEvent(new Event('change'));
}

/**
 * Wire up the "Next sample" / "Collect now" buttons in the live postpone banner.
 * The request is remembered per sample, since the banner is re-rendered on every refresh/filter.
 */
function _cmInitForceButtons(r)
{
	var srv      = _cmSrvName;
	var cm       = r.cmName;
	// Key on when the CM last ran (lastSampleMs), not on the newest row's cmSampleTime: an Append CM
	// that finds nothing new stores no row, so cmSampleTime would never change and the banner would
	// stay "Requested..." forever.
	var lastRunMs = r.lastSampleMs > 0 ? r.lastSampleMs : 0;
	var forceKey  = srv + '|' + cm + '|' + (lastRunMs || r.cmSampleTime);
	var $span    = $('#cm-postpone-force');

	var setRequested = function(refreshNow) {
		$span.html(refreshNow
			? '<strong><i class="fa fa-refresh fa-spin"></i> Collecting now&hellip;</strong>'
			: '<strong><i class="fa fa-clock-o"></i> Requested, will be collected on next sample</strong>');
	};
	if (_cmForceRequestedKey && _cmForceRequestedKey.indexOf(forceKey + '|') === 0) {
		setRequested(_cmForceRequestedKey.endsWith('|true'));
		return;
	}

	$span.find('button').on('click', function() {
		var refreshNow = $(this).attr('data-refresh-now') === 'true';
		var $btns = $span.find('button').prop('disabled', true);
		var fail  = function(msg) { $btns.prop('disabled', false).attr('title', 'Request failed: ' + msg); };
		$.ajax({ url: '/api/cc/mgt/cm/force-refresh?' + $.param({ srv: srv, cm: cm, refreshNow: refreshNow }), type: 'POST', dataType: 'json',
			success: function(fr) {
				if (!fr || !fr.requested) { fail((fr && (fr.message || fr.error)) || 'unknown error'); return; }
				_cmForceRequestedKey = forceKey + '|' + refreshNow;
				setRequested(refreshNow);
				if (refreshNow)
					_cmPollForForcedSample(srv, cm, _cmTimestamp, lastRunMs);
			},
			error: function(xhr) { fail(xhr.responseText || xhr.statusText); }
		});
	});
}

/**
 * After "Collect now": the page only refreshes on its own schedule, so poll the (cheap) CM list
 * every 3s (max 60s) and do a live refresh as soon as a newer sample holds data for this CM --
 * or, for a CM that ran but stored nothing (Append CM with no new records), as soon as a newer
 * sample is persisted and the CM's lastSampleMs has moved past baselineLastRunMs.
 */
function _cmPollForForcedSample(srv, cm, baselineTs, baselineLastRunMs)
{
	if (_cmForceNowPoll) clearInterval(_cmForceNowPoll);
	var startMs = Date.now();
	var stop = function() { clearInterval(_cmForceNowPoll); _cmForceNowPoll = null; };
	_cmForceNowPoll = setInterval(function() {
		// Give up after 60s, or if the user moved on (other server/CM, history view, panel closed)
		if (Date.now() - startMs > 60000 || _cmSrvName !== srv || _cmName !== cm
				|| isHistoryViewActive() || !$('#cm-detail-panel').is(':visible')) {
			stop();
			return;
		}
		$.ajax({ url: '/api/cc/mgt/cm/list', data: { srv: srv, time: moment().format('YYYY-MM-DD HH:mm:ss') }, dataType: 'json',
			success: function(lr) {
				if (!_cmForceNowPoll || !lr || lr.error || !lr.resolvedTime) return;
				if (baselineTs && lr.resolvedTime.substring(0, 19) <= baselineTs) return; // no newer sample yet
				var hasData = (lr.groups || []).some(function(g) {
					return g.cms.some(function(c) {
						return c.cmName === cm && (c.hasData || (baselineLastRunMs > 0 && c.lastSampleMs > baselineLastRunMs));
					});
				});
				if (!hasData) return; // newer sample, but this CM isn't stored yet (PCS writes async) / hasn't run yet
				stop();
				cmDetailLiveRefresh(srv);
			}
		});
	}, 3000);
}

/** Format seconds into a compact duration string: "1h", "30m", "1h 30m", "45s". */
function _cmFmtDuration(secs)
{
	var h = Math.floor(secs / 3600);
	var m = Math.floor((secs % 3600) / 60);
	var s = secs % 60;
	var parts = [];
	if (h) parts.push(h + 'h');
	if (m) parts.push(m + 'm');
	if (s || parts.length === 0) parts.push(s + 's');
	return parts.join(' ');
}

/** Format remaining milliseconds as a countdown string: "mm:ss" or "Xh mm:ss". */
function _cmFmtCountdown(ms)
{
	if (ms <= 0) return 'any moment now';
	var secs = Math.ceil(ms / 1000);
	var h = Math.floor(secs / 3600);
	var m = Math.floor((secs % 3600) / 60);
	var s = secs % 60;
	var mm = String(m).padStart(2, '0');
	var ss = String(s).padStart(2, '0');
	return h > 0 ? h + 'h ' + mm + ':' + ss : mm + ':' + ss;
}

/**
 * Convert a byte count to a human-readable string (KB / MB / GB).
 * Returns null when the value is below 1 KB (no conversion useful).
 */
function _cmBytesToHuman(bytes)
{
	if (bytes < 1024)                return null;
	if (bytes < 1024 * 1024)         return (bytes / 1024).toFixed(1) + ' KB';
	if (bytes < 1024 * 1024 * 1024)  return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
	return (bytes / (1024 * 1024 * 1024)).toFixed(1) + ' GB';
}

/**
 * Format a numeric value with thousands separators for readability.
 * Returns the formatted string, or null if the value is not numeric
 * or doesn't benefit from formatting (integer part < 1000).
 *
 * Mode 'locale' : uses Intl.NumberFormat with the browser locale for everything
 *                 e.g. US → "1,234,567.89"  SE/DE → "1 234 567,89"
 * Mode 'spaces' : forces a space as thousands separator; decimal from the locale
 *                 e.g. US → "1 234 567.89"  SE/DE → "1 234 567,89"
 */
function _cmFmtNum(v)
{
	if (v === null || v === undefined) return null;
	var n = (typeof v === 'number') ? v : parseFloat(v);
	if (isNaN(n)) return null;

	// Count decimal places in original string
	var srcStr  = String(v);
	var dotPos  = srcStr.indexOf('.');
	var decDigs = (dotPos >= 0) ? srcStr.length - dotPos - 1 : 0;

	if (decDigs > 0) {
		// Fractional-only values (0 < |n| < 1, e.g. 0.0000365) are left untouched.
		if (Math.abs(n) < 1) return null;
		// Cap to 1 decimal for all values with an integer part >= 1.
		decDigs = 1;
		// Fall through to format even when |n| < 1000.
	} else if (Math.abs(n) < 1000) {
		return null; // small integer – no formatting needed
	}

	try {
		if (_cmNumFmtMode === 'locale') {
			// Full locale formatting
			if (!_cmNumFmtLocale) {
				_cmNumFmtLocale = new Intl.NumberFormat(undefined, {
					minimumFractionDigits: 0,
					maximumFractionDigits: 6
				});
			}
			return _cmNumFmtLocale.format(n);

		} else {
			// 'spaces' mode: space thousands separator + locale decimal
			if (_cmNumFmtDecSep === null) {
				// Detect locale decimal separator using Intl
				var sample = new Intl.NumberFormat(undefined).format(1.1);
				_cmNumFmtDecSep = sample.charAt(1); // character between the two 1s
			}

			// Format integer part with space thousands separator
			var intPart  = Math.trunc(Math.abs(n));
			var intStr   = String(intPart).replace(/\B(?=(\d{3})+(?!\d))/g, '\u00a0'); // non-breaking space
			var sign     = n < 0 ? '-' : '';

			if (decDigs === 0) {
				return sign + intStr;
			} else {
				// Decimal part: round to original precision
				var factor  = Math.pow(10, decDigs);
				var decPart = Math.round(Math.abs(n) * factor) % factor;
				var decStr  = String(decPart).padStart(decDigs, '0');
				return sign + intStr + _cmNumFmtDecSep + decStr;
			}
		}
	} catch(e) {
		// Safe fallback
		return null;
	}
}


/**
 * Show a click-to-detail modal for a Counter Details row.
 * Unpivots the column array + value array into a 2-column table rendered client-side.
 * Column tooltips (descriptions) are shown as a third column when available.
 */
/**
 * Returns true if the string value appears to be an HTML fragment —
 * i.e. it starts with '<' (after leading whitespace) and contains '>'.
 * Used by the row-detail modals to decide whether to render a value as
 * HTML or escape it as plain text.
 */
function looksLikeHtml(s) {
	var t = s.replace(/^\s+/, '');
	return t.charAt(0) === '<' && t.indexOf('>') >= 0;
}

function cmDetailRowShowModal(columns, row, tooltips)
{
	var $modal = $('#dbx-view-alarmView-dialog');
	if ($modal.length === 0) return;

	var topZ = (window._dbxTopZ || 910) + 200;
	$modal.css('z-index', topZ);
	setTimeout(function() { $('.modal-backdrop').css('z-index', topZ - 1); }, 30);
	_dbxModalApplyDark($modal);

	$('#dbx-view-alarmView-label').text('Row Detail');
	$('#dbx-view-alarmView-objectName').text('');

	var hasTooltips = tooltips && tooltips.some(function(t) { return t && t.length > 0; });
	var html = '<table class="table table-sm table-bordered" style="font-size:0.85em;word-break:break-word;">'
		+ '<thead class="table-light"><tr><th style="white-space:nowrap">Column</th><th>Value</th>'
		+ (hasTooltips ? '<th>Description</th>' : '') + '</tr></thead><tbody>';

	columns.forEach(function(col, i) {
		var v = row[i];
		var cellHtml;
		if (v === null || v === undefined)
			cellHtml = '<span style="color:#aaa">null</span>';
		else if (v === true || v === false)
			cellHtml = v ? '<i class="fa fa-check-square-o text-success"></i>'
			             : '<i class="fa fa-square-o text-muted"></i>';
		else {
			var s = String(v);
			if (col === 'DeadlockXml') // XML, not HTML: highlighted by Prism below
				cellHtml = '<pre class="language-xml" style="white-space:pre-wrap;margin:0;max-height:400px;overflow:auto;font-size:0.9em;">'
					+ '<code class="language-xml" style="white-space:pre-wrap;word-break:break-all;">' + escHtml(s) + '</code></pre>';
			else if (looksLikeHtml(s))
				cellHtml = '<div style="overflow:auto;">' + s + '</div>';
			else
				cellHtml = '<pre style="white-space:pre-wrap;margin:0;font-size:0.9em;">' + escHtml(s) + '</pre>';
		}

		var ttHtml = '';
		if (hasTooltips && tooltips[i]) {
			ttHtml = '<td style="font-size:0.8em;color:#555;">'
				+ tooltips[i].replace(/^\s*<html>\s*/i,'').replace(/\s*<\/html>\s*$/i,'') + '</td>';
		}

		html += '<tr><td style="white-space:nowrap;font-weight:bold;">' + escHtml(col) + '</td>'
			+ '<td>' + cellHtml + '</td>' + ttHtml + '</tr>';
	});

	html += '</tbody></table>';

	// If this row has a SQL-text-like column (e.g. Active Statements' MonSqlText/DbccSqlText),
	// offer a "Get LLM Optimization Advice" action. Uses whatever showplan-like column is present
	// (e.g. ShowPlanText) as extra context, if any. DDL/index/stats context isn't looked up here
	// (no DBMS vendor/connection info available in this generic, vendor-agnostic dialog) - the LLM
	// still gets useful context from the SQL text and plan alone.
	var sqlColIdx  = columns.findIndex(function(c) { return /sqltext/i.test(c); });
	var planColIdx = columns.findIndex(function(c) { return /showplan/i.test(c); });

	// Deadlock timeline picture above the columns for SQL Server, SAP ASE, Postgres, Oracle, MySQL/MariaDB, and Db2
	var dlXmlIdx    = _cmName === 'CmDeadlocks' ? columns.indexOf('DeadlockXml')      : -1;
	var myDlTxtIdx  = _cmName === 'CmDeadlocks' ? columns.indexOf('DeadlockText')     : -1;
	var oraDlTrcIdx = _cmName === 'CmDeadlocks' ? columns.indexOf('DeadlockTrace')    : -1;
	var db2DlXmlIdx = _cmName === 'CmDeadlocks' ? columns.indexOf('DeadlockEventXml') : -1;
	var aseDlInput  = null;
	if (_cmName === 'CmDeadlock' && typeof aseDeadlockRender === 'function') {
		var aseTxtIdx = columns.indexOf('DeadlockGraphText');
		if (aseTxtIdx >= 0 && row[aseTxtIdx]) {
			aseDlInput = row[aseTxtIdx];
		} else {
			// Legacy CmDeadlock recording without DeadlockGraphText: gather all rows sharing this DeadlockID
			var dlIdIdx = columns.indexOf('DeadlockID');
			if (dlIdIdx >= 0 && row[dlIdIdx] !== null && _cmCurrentData && _cmCurrentData.rows) {
				var targetId = row[dlIdIdx];
				var sibRows = _cmCurrentData.rows.filter(function(r) { return r[dlIdIdx] === targetId; }).map(function(r) {
					var obj = {};
					columns.forEach(function(c, ci) { obj[c] = r[ci]; });
					return obj;
				});
				if (sibRows.length > 0)
					aseDlInput = { rowsJson: JSON.stringify(sibRows) };
			}
		}
	}
	var pgDlRow = null;
	if ((_cmName === 'CmErrorLog' || _cmName === 'CmErrorLogJson') && typeof postgresDeadlockRender === 'function') {
		var pgStateIdx  = columns.indexOf('sql_state_code') >= 0 ? columns.indexOf('sql_state_code') : columns.indexOf('state_code');
		var pgDetailIdx = columns.indexOf('detail');
		if (pgStateIdx >= 0 && pgDetailIdx >= 0 && row[pgStateIdx] === '40P01' && row[pgDetailIdx]) {
			var colVal = function(n1, n2) { var idx = columns.indexOf(n1); if (idx < 0 && n2) idx = columns.indexOf(n2); return idx >= 0 ? (row[idx] || '') : ''; };
			pgDlRow = {
				eventTime: colVal('log_time', 'timestamp'),
				pid:       colVal('process_id', 'pid'),
				user:      colVal('user_name', 'user'),
				db:        colVal('database_name', 'dbname'),
				app:       colVal('application_name'),
				host:      colVal('connection_from', 'remote_host'),
				message:   colVal('message'),
				detail:    row[pgDetailIdx],
				hint:      colVal('hint'),
				context:   colVal('context'),
				query:     colVal('query', 'statement')
			};
		}
	}
	var hasDlPic = (dlXmlIdx >= 0 && row[dlXmlIdx])
		|| (myDlTxtIdx >= 0 && row[myDlTxtIdx])
		|| (oraDlTrcIdx >= 0 && row[oraDlTrcIdx])
		|| (db2DlXmlIdx >= 0 && row[db2DlXmlIdx])
		|| aseDlInput || pgDlRow;
	if (hasDlPic)
		html = '<div id="dbx-view-alarmView-deadlock-pic" class="mb-2" style="overflow:auto;"></div>' + html;

	$('#dbx-view-alarmView-content').html(html);
	var dlOpts = { isDark: $modal.find('.modal-content').hasClass('dbx-modal-dark'), $modal: $modal };
	var evTimeVal = columns.indexOf('EventTime') >= 0 ? (row[columns.indexOf('EventTime')] || '')
		: (columns.indexOf('ResolveTime') >= 0 ? (row[columns.indexOf('ResolveTime')] || '') : '');
	if (dlXmlIdx >= 0 && row[dlXmlIdx] && typeof sqlServerDeadlockRender === 'function')
		sqlServerDeadlockRender($('#dbx-view-alarmView-deadlock-pic'), row[dlXmlIdx], evTimeVal, dlOpts);
	else if (aseDlInput && typeof aseDeadlockRender === 'function')
		aseDeadlockRender($('#dbx-view-alarmView-deadlock-pic'), aseDlInput, evTimeVal, dlOpts);
	else if (pgDlRow && typeof postgresDeadlockRender === 'function')
		postgresDeadlockRender($('#dbx-view-alarmView-deadlock-pic'), pgDlRow, pgDlRow.eventTime, dlOpts);
	else if (myDlTxtIdx >= 0 && row[myDlTxtIdx] && typeof mysqlDeadlockRender === 'function')
		mysqlDeadlockRender($('#dbx-view-alarmView-deadlock-pic'), row[myDlTxtIdx], evTimeVal, dlOpts);
	else if (oraDlTrcIdx >= 0 && row[oraDlTrcIdx] && typeof oracleDeadlockRender === 'function')
		oracleDeadlockRender($('#dbx-view-alarmView-deadlock-pic'), row[oraDlTrcIdx], evTimeVal, dlOpts);
	else if (db2DlXmlIdx >= 0 && row[db2DlXmlIdx] && typeof db2DeadlockRender === 'function')
		db2DeadlockRender($('#dbx-view-alarmView-deadlock-pic'), row[db2DlXmlIdx], evTimeVal, dlOpts);
	if (typeof Prism !== 'undefined')
		$('#dbx-view-alarmView-content code.language-xml').each(function() { Prism.highlightElement(this); });

	// Feature-toggle gated (DbxCentral.llm.enabled) - appended after the fact so a disabled feature
	// never shows the button at all, rather than showing one that would error out on click.
	if (sqlColIdx >= 0 && row[sqlColIdx] && typeof dbxLlmAdvice !== 'undefined') {
		dbxLlmAdvice.isEnabled().then(function(enabled) {
			if (!enabled) return;

			$('#dbx-view-alarmView-content').append(
				'<div class="mt-2">'
				+ '<button type="button" class="btn btn-sm btn-outline-primary" id="dbx-view-alarmView-llm-advice-btn">'
				+ 'Get LLM Optimization Advice</button></div>');

			var adviceBtn = document.getElementById('dbx-view-alarmView-llm-advice-btn');
			if (adviceBtn) {
				adviceBtn.onclick = function() {
					dbxLlmAdvice.open({
						sql:  row[sqlColIdx],
						plan: planColIdx >= 0 ? row[planColIdx] : null,
						// Lets dbxLlmAdvice read the DBMS version out of CmSummary for this very sample
						srv:        _cmSrvName,
						sampleTime: _cmCurrentData ? _cmCurrentData.resolvedTime : null,
						origin:     'Counter Details: ' + _cmName
					});
				};
			}
		});
	}

	$modal.modal('show');
}

//-----------------------------------------------------------
// Client-side WHERE filter
// Supports:  col = val   col != val   col <> val
//            col > val   col >= val   col < val   col <= val
//            col LIKE 'pattern'  (% = .*)
/**
 * Shared row-filter utility used by CM Detail and DBMS Config panels.
 * Supports two modes:
 *   "where <expr>"  — SQL-like WHERE evaluated by cmDetailWhereFilter()
 *   anything else   — case-insensitive regex matched against each cell
 *
 * Returns { filteredRows, filterError }.  filteredRows === rows when
 * filter is empty or an error occurs (callers never receive undefined).
 */
// applyRowFilter and where-filter helpers live in dbxcentral.utils.js (shared)

/** Ctrl+Space column completion for the Counter Details filter input */
function cmDetailFilterKeydown(e)
{
	dbxFilterKeydown(e, function() {
		return (_cmCurrentData && _cmCurrentData.columns) ? _cmCurrentData.columns : [];
	});

	// Enter applies right away (skip the debounce) -- unless column completion consumed it
	if (e.key === 'Enter' && !e.defaultPrevented)
		cmDetailApplyFilter(e.target.value);
}

function cmDetailShowMsg(msg)
{
	_cmCurrentData = null;
	_cmRenderedRun = null;
	$('#cm-detail-row-count').text('');
	$('#cm-detail-filter-count').text('');
	_cmSetTableHtmlGuarded('<div style="padding:15px;text-align:center;color:#6c757d;">' + escHtml(String(msg)) + '</div>');
}

/**
 * Render an informative status card when a CM has no rows or no storage table at the requested sample time.
 * Distinguishes:
 *   1. Collection exception (at this sample or on the latest run of a postponed CM) — Amber
 *   2. Runtime auto-disable due to sequential timeouts — Amber + Properties button
 *   3. Disabled in collector configuration / paused — Muted card + Open Properties button
 *   4. Disabled due to server prerequisite (DBMS version, role, DBMS config, cloud limitation) — Prerequisite card + Fix block
 *   5. Active & healthy CM that simply returned 0 rows (including lazy H2 table not yet created) — Clean empty-state card
 */
function _cmRenderDiagnosticCard(srvName, cmName, timestamp, type, r, cmInfo, mightBeRace)
{
	_cmCurrentData = null;
	_cmRenderedRun = null;
	$('#cm-detail-type-bar').css('display', 'flex');
	$('#cm-detail-filter-bar').hide();
	$('#cm-detail-unpivot-bar').hide();
	$('#cm-detail-sticky-pk-bar').hide();
	$('#cm-detail-row-count').text('');
	$('#cm-detail-filter-count').text('');

	var displayName     = (r && r.displayName) || (cmInfo && cmInfo.displayName) || cmName;
	var rawDesc         = (r && r.description) || (cmInfo && cmInfo.description) || '';
	var isActive        = (r && r.isActive !== undefined) ? r.isActive : (cmInfo ? cmInfo.isActive : undefined);
	var isPersist       = (r && r.isPersistEnabled !== undefined) ? r.isPersistEnabled : (cmInfo ? cmInfo.isPersistEnabled : undefined);
	var isPaused        = !!(r && r.isPaused) || !!(cmInfo && cmInfo.isPaused);
	var isAppend        = !!(r && r.isAppend) || !!(cmInfo && cmInfo.isAppend);
	var postponeEnabled = (r && r.postponeEnabled !== undefined) ? r.postponeEnabled : !!(cmInfo && cmInfo.postponeEnabled);
	var postponeTime    = (r && r.postponeTime !== undefined) ? r.postponeTime : ((cmInfo && cmInfo.postponeTime) || 0);
	var lastSampleMs    = (r && r.lastSampleMs) || (cmInfo && cmInfo.lastSampleMs) || 0;
	var stateDesc       = (r && r.stateDesc) || (cmInfo && cmInfo.stateDesc) || '';

	var mergedState = {
		cmName:           cmName,
		isActive:         isActive,
		isPersistEnabled: isPersist,
		isPaused:         isPaused,
		problemDesc:      (r && r.problemDesc) || (cmInfo && cmInfo.problemDesc) || '',
		needSrvVersion:   (r && r.needSrvVersion) || (cmInfo && cmInfo.needSrvVersion) || '',
		srvVersion:       (r && r.srvVersion) || (cmInfo && cmInfo.srvVersion) || ''
	};
	var problemDesc = _cmSynthesizeProblemDesc(mergedState);
	mergedState.problemDesc = problemDesc;

	var excMsg  = (r && (r.exceptionMsg || r.lastExceptionMsg)) || (cmInfo && (cmInfo.exceptionMsg || cmInfo.lastExceptionMsg)) || '';
	var excFull = (r && (r.exceptionFullText || r.lastExceptionFullText)) || (cmInfo && (cmInfo.exceptionFullText || cmInfo.lastExceptionFullText)) || '';

	var wasSampled      = !!(r && r.wasSampled) || !!(cmInfo && cmInfo.wasSampled);
	var lastAttemptTime = (r && r.lastAttemptTime) || (wasSampled ? timestamp : '');
	var lastAttemptMs   = (r && r.lastAttemptRefreshMs !== undefined) ? r.lastAttemptRefreshMs
	                    : ((cmInfo && cmInfo.sqlRefreshTime !== undefined) ? cmInfo.sqlRefreshTime : -1);

	if (rawDesc) {
		_cmSetTabTooltip(cmName, rawDesc, (r && r.highlighterDescriptors) || (cmInfo && cmInfo.highlighterDescriptors));
	}

	var descClean = String(rawDesc || '').trim().replace(/^\s*<html>\s*/i, '').replace(/\s*<\/html>\s*$/i, '').trim();
	var descFooter = descClean
		? '<div class="cm-status-desc"><b>About this counter:</b><br>' + descClean + '</div>'
		: '';

	var safeCmJs  = String(cmName || '').replace(/\\/g, '\\\\').replace(/'/g, "\\'");
	var safeSrvJs = String(srvName || '').replace(/\\/g, '\\\\').replace(/'/g, "\\'");
	var safeTsJs  = String(timestamp || '').replace(/\\/g, '\\\\').replace(/'/g, "\\'");
	var propsBtn  = '<button type="button" class="btn btn-sm btn-outline-secondary"'
		+ ' style="font-size:0.88em;padding:1px 8px;"'
		+ ' onclick="cmPropsOpen(\'' + safeCmJs + '\');">'
		+ '<i class="fa fa-cog"></i> Properties&hellip;</button>';
	var headerIdent = '<b>' + escHtml(displayName) + '</b>'
		+ (displayName !== cmName ? ' <span style="opacity:0.75;">(<code>' + escHtml(cmName) + '</code>)</span>' : '');

	// Hard API / transport errors (e.g. collector-offline, missing historical .mv.db file, SQL syntax bug)
	if (r && r.error && r.error !== 'table-not-found' && r.error !== 'no-data-in-window') {
		var isNoHistDb = (r.error === 'no-data');
		var errCardCls = isNoHistDb ? 'cm-status-prereq' : 'cm-status-amber';
		_cmSetTableHtmlGuarded('<div class="cm-status-card ' + errCardCls + '">'
			+ '<strong>' + (isNoHistDb ? '&#8505; Storage unavailable' : '&#9888; Error loading counter data') + '</strong> &mdash; ' + headerIdent
			+ '<div style="margin-top:6px;">' + escHtml(r.message || r.error) + '</div>'
			+ '</div>');
		return;
	}

	// 1. Collection exception (at this sample or on the most recent postponed refresh)
	if (excMsg) {
		var html = '<div class="cm-status-card cm-status-amber">'
			+ '<div style="display:flex;justify-content:space-between;align-items:center;gap:8px;">'
			+ '<span><strong>&#9888; Collector problem during sample</strong> &mdash; ' + headerIdent
			+ (lastAttemptTime ? ' <span style="opacity:0.85;">@ ' + escHtml(lastAttemptTime.substring(0, 19)) + '</span>' : '')
			+ '</span>' + propsBtn + '</div>'
			+ '<div style="margin-top:6px;white-space:pre-wrap;">' + escHtml(excMsg) + '</div>';
		if (excFull) {
			html += '<details style="margin-top:6px;"><summary style="cursor:pointer;">Full stack trace</summary>'
				+ '<pre style="font-size:0.82em;white-space:pre-wrap;margin-top:4px;margin-bottom:0;">'
				+ escHtml(excFull) + '</pre></details>';
		}
		html += descFooter + '</div>';
		_cmSetTableHtmlGuarded(html);
		return;
	}

	// 2. Auto-disabled at runtime due to repeated timeouts (Amber)
	if (_cmIsTimeoutDisabled(mergedState)) {
		_cmSetTableHtmlGuarded('<div class="cm-status-card cm-status-amber">'
			+ '<div style="display:flex;justify-content:space-between;align-items:center;gap:8px;">'
			+ '<span><strong>&#9888; Counter auto-disabled at runtime</strong> &mdash; ' + headerIdent + '</span>'
			+ propsBtn + '</div>'
			+ '<div style="margin-top:6px;">' + _cmFormatProblemHtml(problemDesc) + '</div>'
			+ descFooter + '</div>');
		return;
	}

	// 3. Disabled in collector configuration / paused by user
	if (_cmIsConfigDisabled(mergedState)) {
		var cfgTitle = isPaused
			? '&#9208; Counter polling is paused'
			: '&#9208; Counter collection is disabled in configuration';
		var cfgBody = isPaused
			? 'Data polling is currently paused for this counter.'
			: 'Counter persistence is turned off in the collector configuration (<code>' + escHtml(cmName) + '.persistCounters = false</code>), so no samples are recorded.';
		_cmSetTableHtmlGuarded('<div class="cm-status-card cm-status-config">'
			+ '<div style="display:flex;justify-content:space-between;align-items:center;gap:8px;">'
			+ '<span><strong>' + cfgTitle + '</strong> &mdash; ' + headerIdent + '</span>'
			+ propsBtn + '</div>'
			+ '<div style="margin-top:6px;">' + cfgBody + '</div>'
			+ descFooter + '</div>');
		return;
	}

	// 4. Disabled due to server prerequisite (DBMS version, role/privilege, DBMS config, cloud limitation)
	if (isActive === false) {
		var reasonHtml = _cmFormatProblemHtml(problemDesc || 'This counter was disabled during collector initialization because a server prerequisite was not met.');
		_cmSetTableHtmlGuarded('<div class="cm-status-card cm-status-prereq">'
			+ '<div style="display:flex;justify-content:space-between;align-items:center;gap:8px;">'
			+ '<span><strong>&#8856; Counter not available on this server</strong> &mdash; ' + headerIdent + '</span>'
			+ propsBtn + '</div>'
			+ '<div style="margin-top:6px;">' + reasonHtml + '</div>'
			+ descFooter + '</div>');
		return;
	}

	// 5. Special collector hold state (e.g. SRV_IN_SHUTDOWN)
	if (stateDesc) {
		_cmSetTableHtmlGuarded('<div class="cm-status-card cm-status-amber">'
			+ '<strong>&#9888; Counter on hold</strong> &mdash; ' + headerIdent
			+ '<div style="margin-top:6px;">' + escHtml(stateDesc) + '</div>'
			+ descFooter + '</div>');
		return;
	}

	// 6. Active & healthy CM with 0 rows (or lazy H2 table not created yet because 0 rows matched so far)
	var bodyMsg;
	if (wasSampled || lastAttemptTime) {
		var tsDisp = (lastAttemptTime || timestamp).substring(0, 19);
		var msDisp = (lastAttemptMs >= 0) ? ' (' + lastAttemptMs + ' ms)' : '';
		bodyMsg = 'This counter is <b>active</b> &mdash; sampled at <b>' + escHtml(tsDisp) + '</b>' + escHtml(msDisp) + ', returning <b>0 rows</b>.';
	} else if (isAppend) {
		bodyMsg = 'This event counter is <b>active</b> &mdash; no events have been recorded in this database yet.';
	} else if (postponeEnabled && postponeTime > 0) {
		bodyMsg = 'This counter is <b>active</b> (sampled every <b>' + escHtml(_cmFmtDuration(postponeTime)) + '</b>) &mdash; no rows have been recorded yet.';
	} else {
		var retryBtn = '<button type="button" class="btn btn-sm btn-outline-secondary ms-2"'
			+ ' style="font-size:0.88em;padding:1px 8px;"'
			+ ' onclick="cmDetailReloadListThenData(\'' + safeSrvJs + '\',\'' + safeCmJs + '\',\'' + safeTsJs + '\',\'' + escHtml(type) + '\')">'
			+ '&#8635; Retry</button>';
		bodyMsg = 'No rows recorded for this counter at sample time <b>' + escHtml(timestamp) + '</b>.'
			+ (mightBeRace ? ' Data may still be syncing.' : '') + retryBtn;
	}

	var postponeBanner = '';
	var needForceInit  = false;
	var nextAtMs       = 0;
	if (postponeEnabled && postponeTime > 0 && !isHistoryViewActive()) {
		var baseRunMs = (lastSampleMs > 0) ? lastSampleMs : (lastAttemptTime ? new Date(lastAttemptTime).getTime() : Date.now());
		nextAtMs      = baseRunMs + postponeTime * 1000;
		needForceInit = true;
		postponeBanner = '<div style="margin-top:8px;padding:4px 8px;background:rgba(255,193,7,0.14);border:1px solid rgba(255,193,7,0.45);border-radius:4px;font-size:0.94em;">'
			+ '&#9201; <strong>Postpone enabled</strong> (interval: ' + escHtml(_cmFmtDuration(postponeTime)) + ') &mdash; next sample in approx '
			+ '<strong id="cm-postpone-countdown"></strong>'
			+ '<span id="cm-postpone-force" class="ms-2">'
			+ ' <button type="button" data-refresh-now="false" class="btn btn-sm btn-outline-warning py-0"'
			+ ' style="font-size:0.92em;" title="Include this CM in the collector&#39;s next regular sample (ignoring postpone, just once)">'
			+ '<i class="fa fa-clock-o"></i> Next sample</button>'
			+ ' <button type="button" data-refresh-now="true" class="btn btn-sm btn-outline-warning py-0"'
			+ ' style="font-size:0.92em;" title="Include this CM and start a new sample right away.&#10;Note: that sample is taken early for ALL CMs (shorter sample interval)">'
			+ '<i class="fa fa-refresh"></i> Collect now</button>'
			+ '</span></div>';
	}

	var configWarningsHtml = _cmBuildConfigWarningsBannerHtml(
		srvName, cmName, (r && r.configWarnings) || (cmInfo && cmInfo.configWarnings), true);

	_cmSetTableHtmlGuarded('<div class="cm-status-card cm-status-empty">'
		+ '<div style="display:flex;justify-content:space-between;align-items:center;gap:8px;">'
		+ '<span><strong>&#8505; No rows in sample</strong> &mdash; ' + headerIdent + '</span>'
		+ propsBtn + '</div>'
		+ '<div style="margin-top:6px;">' + bodyMsg + '</div>'
		+ postponeBanner
		+ configWarningsHtml
		+ descFooter + '</div>');

	if (needForceInit) {
		_cmInitForceButtons({ cmName: cmName, lastSampleMs: lastSampleMs, cmSampleTime: lastAttemptTime || timestamp });
		var _updEmptyWm = function() { $('#cm-postpone-countdown').text(_cmFmtCountdown(nextAtMs - Date.now())); };
		_updEmptyWm();
		if (!_cmPostponeInterval)
			_cmPostponeInterval = setInterval(_updEmptyWm, 1000);
	}
}

function cmDetailToggle()
{
	var $panel = $('#cm-detail-panel');
	if ($panel.is(':visible')) {
		cmDetailClose();
		return;
	}
	// Colours: the panel's Auto/Light/Dark choice (Auto = same as the page)
	_cmDetailTheme.refresh();

	// Restore number-format radio from localStorage
	cmDetailNumFmtInit();

	// Attach scroll listener once — saves position to localStorage per CM
	// Targets #cm-detail-table-wrap (the scrollable pane inside Split.js)
	var $tw = $('#cm-detail-table-wrap');
	if (!$tw.data('cmScrollListenerAttached')) {
		$tw.data('cmScrollListenerAttached', true);
		var _cmScrollTimer = null;
		$tw.on('scroll', function() {
			if (_cmRestoringScroll) {
				_cmDbg('scroll listener: IGNORED (restoring)', 'scrollLeft-now=' + $tw.scrollLeft());
				return; // ignore scrolls caused by our own programmatic restore
			}
			// Capture the position NOW, at the moment of the actual scroll event, rather than
			// re-reading $tw.scrollTop()/scrollLeft() live inside the debounced callback below.
			// A same-CM re-render (e.g. the next slider move landing before this debounce fires)
			// can restore-then-reset the pane in between — if the callback read the DOM fresh at
			// that point it would persist that reverted position instead of what the user actually
			// scrolled to. Capturing here means the save is always for this exact scroll, no matter
			// what else happens to the pane before the debounce timer runs.
			var _cmScrollTopAtEvent  = $tw.scrollTop();
			var _cmScrollLeftAtEvent = $tw.scrollLeft();
			var _cmScrollTargetCm    = _cmName; // which CM this scroll belongs to, captured now
			// A plain clearTimeout(_cmScrollTimer) below only cancels whichever ONE pending timer
			// _cmScrollTimer currently points at. _cmDoSave() can reschedule itself (the retry
			// branch), and each such reschedule overwrites the shared _cmScrollTimer with a new id
			// — so if an earlier scroll's retry chain is still alive when a later scroll event
			// clears the variable, that earlier chain doesn't actually stop: it already holds its
			// own still-pending id from before being overwritten, and clearTimeout can't reach it
			// anymore. Left alone, that orphaned chain keeps retrying forever on its own captured
			// (stale) values and can eventually save over whatever this newer scroll just wrote.
			// mySeq/_cmScrollEventSeq makes every retry check "is a newer scroll event's chain now
			// the active one" and self-terminate immediately if so, instead of relying on
			// clearTimeout alone to reach every possible orphan.
			var mySeq = ++_cmScrollEventSeq;
			_cmDbg('scroll listener: EVENT captured', 'mySeq=' + mySeq, 'top=' + _cmScrollTopAtEvent, 'left=' + _cmScrollLeftAtEvent, 'targetCm=' + _cmScrollTargetCm);
			clearTimeout(_cmScrollTimer);
			var _cmDoSave = function() {
				if (mySeq !== _cmScrollEventSeq) {
					_cmDbg('scroll save: ABANDONED (superseded by newer scroll)', 'mySeq=' + mySeq, 'current=' + _cmScrollEventSeq);
					return; // a newer scroll has superseded this chain
				}
				// A render's restore can coincide with exactly this moment — rather than silently
				// dropping the user's scroll (which left the *previous* value sitting in storage,
				// looking like this scroll never got saved at all), retry shortly after instead.
				// _cmRestoringScroll always clears again within ~60ms of any single render.
				if (_cmRestoringScroll) {
					_cmDbg('scroll save: RETRYING in 75ms (restore in progress)', 'mySeq=' + mySeq);
					_cmScrollTimer = setTimeout(_cmDoSave, 75);
					return;
				}
				if (_cmScrollTargetCm) {
					_cmDbg('scroll save: COMMITTED', 'mySeq=' + mySeq, 'cm=' + _cmScrollTargetCm, 'top=' + _cmScrollTopAtEvent, 'left=' + _cmScrollLeftAtEvent);
					try {
						localStorage.setItem(_scrPfx + 'cmDetail-scroll-' + _cmScrollTargetCm,
							JSON.stringify({ top: _cmScrollTopAtEvent, left: _cmScrollLeftAtEvent }));
					} catch(e) {}
				}
			};
			_cmScrollTimer = setTimeout(_cmDoSave, 200);
		});
	}

	$panel.css({ display: 'flex', 'z-index': dbxNextTopZ() });
	try { localStorage.setItem('cmDetail-panelOpen', '1'); } catch(e) {}
	// Auto-load on first open (both live and history mode)
	if (!_cmSrvName && (_cmGraphSrvName || (_serverList && _serverList.length > 0))) {
		var _autoTs;
		if (isHistoryViewActive()) {
			// History mode: use last-known timestamp or read from the slider display text
			_autoTs = _cmTimestamp;
			if (!_autoTs) {
				var _sliderTxt = ($('#dbx-history-slider-center-text').text() || '').trim();
				_autoTs = _sliderTxt.split(' - ')[0].trim();
			}
		} else {
			_autoTs = moment().format('YYYY-MM-DD HH:mm:ss');
		}
		if (_autoTs && _autoTs.match(/^\d{4}-\d{2}-\d{2}/))
			cmDetailLoadList(_cmGraphSrvName || _serverList[0], _autoTs);
	}
}

// Colours of the CM detail panel: [Auto | Light | Dark] in its header (Auto = same as the page), remembered per browser
var _cmDetailTheme = DbxTheme.panelMode({
	key   : 'counterDetails',
	mount : '#cm-detail-theme',
	apply : function(dark) { $('#cm-detail-panel').toggleClass('cm-dark', dark); _cmChartsRecolor(); }
});

// Called from addData() on every live sample — refresh current CM if panel is open and not paused
function cmDetailLiveRefresh(srvName)
{
	if (!_cmAutoOpenChecked) {
		_cmAutoOpenChecked = true;
		// Only auto-open if the panel is not already open — calling toggle on a visible panel closes it.
		if (!$('#cm-detail-panel').is(':visible')) {
			try {
				if (localStorage.getItem('cmDetail-panelOpen') === '1') {
					cmDetailToggle(); // opens panel + fires cmDetailLoadList internally
					return;           // don't also run the refresh below — that would double-fetch
				}
			} catch(e) {}
		}
	}
	if (!$('#cm-detail-panel').is(':visible')) return;
	if ($('#cm-detail-paused').prop('checked')) return;
	var srv = _cmSrvName || srvName;
	if (!srv) return;
	var ts = moment().format('YYYY-MM-DD HH:mm:ss');
	_cmTimestamp = ts;
	$('#cm-detail-ts').text('@ ' + ts);

	if (!_cmName)
	{
		// No CM selected yet — do a full load (builds tabs, selects first CM with data)
		cmDetailLoadList(srv, ts);
		return;
	}

	// Re-query MonSessionSampleDetailes to update tab colours (same as native GUI on every sample),
	// then refresh data for the currently selected CM — without rebuilding the tab DOM.
	$.ajax({
		url: '/api/cc/mgt/cm/list',
		data: { srv: srv, time: ts },
		dataType: 'text',
		success: function(data) {
			try {
				var r = JSON.parse(data);
				if (!r.error) {
					_cmListData = r;
					cmDetailUpdateTabColors(r.groups);
					// Use exact SessionSampleTime from MonSessionSampleDetailes
					if (r.resolvedTime) { _cmTimestamp = r.resolvedTime.substring(0, 19); $('#cm-detail-ts').text('@ ' + _cmTimestamp); }

					// Postponed CM that hasn't run since the data on screen: nothing new to fetch (keeps scroll/sort, no flicker)
					if (_cmCanSkipLiveLoad(srv, cmDetailFindCmInfo(_cmName))) {
						_cmDbg('cmDetailLiveRefresh: skip data load, CM has not run since rendered data', 'cm=' + _cmName, 'lastRunMs=' + _cmRenderedRun.lastRunMs);
						return;
					}
				}
			} catch(ex) {}
			cmDetailLoadData(srv, _cmName, _cmTimestamp, _cmType);
		},
		error: function() {
			// Still refresh CM data even if list call failed
			cmDetailLoadData(srv, _cmName, ts, _cmType);
		}
	});
}

// Live refresh: true if the selected (postponed) CM has not run since the rendered data -- so there's nothing new to load.
// Uses 'lastSampleMs' (collector's in-memory last run of the CM), compared to the run that is on screen.
function _cmCanSkipLiveLoad(srv, c)
{
	if (!c || !_cmRenderedRun)                          return false;
	if (!(c.postponeEnabled && c.postponeTime > 0))     return false; // only postponed CMs
	if (c.exceptionMsg || c.lastExceptionMsg)           return false; // let the load path surface the collector problem
	if (_cmRenderedRun.key !== srv + '|' + c.cmName + '|' + _cmType) return false;
	return c.lastSampleMs > 0 && c.lastSampleMs === _cmRenderedRun.lastRunMs;
}

// Update only the has-data/no-data/error/disabled classes on existing tab <li> elements.
// Called on live refresh so tab colours stay current without rebuilding the DOM.
function cmDetailUpdateTabColors(groups)
{
	if (!groups) return;
	groups.forEach(function(g) {
		var groupState = _cmTabState(g.cms);
		$('#cm-group-tabs li[data-group-name]').each(function() {
			if ($(this).attr('data-group-name') === g.groupName) {
				_cmApplyTabState($(this), groupState);
			}
		});
		g.cms.forEach(function(c) {
			$('#cm-name-tabs li[data-cm-name]').each(function() {
				if ($(this).attr('data-cm-name') === c.cmName) {
					_cmApplyTabState($(this), _cmTabState([c]));
					$(this).toggleClass('cm-tab-disabled', _cmIsDisabled(c));
				}
			});
		});
	});
}

// Called when the history slider moves — refresh CM data for the selected time
function cmDetailSliderRefresh(startTime)
{
	_cmDbg('cmDetailSliderRefresh ENTER (top slider moved)', 'startTime=' + startTime, 'cmName=' + _cmName);
	if (!_cmAutoOpenChecked) {
		_cmAutoOpenChecked = true;
		if (!$('#cm-detail-panel').is(':visible')) {
			try {
				if (localStorage.getItem('cmDetail-panelOpen') === '1') {
					cmDetailToggle();
					return;
				}
			} catch(e) {}
		}
	}
	if (!$('#cm-detail-panel').is(':visible')) return;
	var srv = _cmSrvName || (_serverList && _serverList.length > 0 ? _serverList[0] : null);
	if (!srv || !startTime) return;
	cmDetailLoadList(srv, startTime);
}

// Column sort: 3-stage cycle — desc → asc → original
function cmDetailSortCol(colIdx)
{
	// The click that ends a column resize or a header drag is not a sort click
	if (Date.now() < _cmColSuppressClickUntil) return;

	// Force-hide any stuck Bootstrap tooltip before re-rendering the table
	$('[data-bs-toggle="tooltip"]').tooltip('hide');

	if (_cmSort.col === colIdx) {
		_cmSort.stage = (_cmSort.stage === 1) ? 2 : (_cmSort.stage === 2) ? 0 : 1;
		if (_cmSort.stage === 0) _cmSort.col = -1;
	} else {
		_cmSort.col   = colIdx;
		_cmSort.stage = 1;   // start with desc (highest first)
	}

	// Keep map in sync so slider timestamp changes restore the current sort
	if (_cmName) {
		_cmSortMap[_cmName] = { col: _cmSort.col, stage: _cmSort.stage };
		// Also persist to localStorage so sort survives page reload
		try {
			if (_cmSort.col >= 0)
				localStorage.setItem('cmDetail-sort-' + _cmName, JSON.stringify({ col: _cmSort.col, stage: _cmSort.stage }));
			else
				localStorage.removeItem('cmDetail-sort-' + _cmName);
		} catch(e) {}
	}

	// Busy feedback while a big table sorts: spinner in the clicked header + wait cursor (the render replaces both)
	var thEl = document.querySelector('#cm-detail-table table.cm-lay-table > thead th[data-ci="' + colIdx + '"]');
	if (thEl) {
		var oldInd = thEl.querySelector('.cm-sort-busy');
		if (!oldInd) thEl.insertAdjacentHTML('beforeend', ' <i class="fa fa-spinner fa-spin cm-sort-busy" title="Sorting..."></i>');
	}
	$('#cm-detail-table').css('cursor', 'progress');
	cmDetailApplyFilter($('#cm-detail-filter-input').val() || '', 'Sorting...'); // not '_cmFilter': it lags the input while a debounce is pending
}

function cmDetailClose()
{
	try { localStorage.setItem('cmDetail-panelOpen', '0'); } catch(e) {}
	$('#cm-detail-panel').hide();
	_cmSrvName = _cmTimestamp = _cmTimestampMs = _cmGroup = _cmName = _cmListData = _cmCurrentData = null;
	_cmNoDataRetryDone = false;
	clearTimeout(_cmFilterTimer);
	_cmFilterTimer = null;
	_cmFilter = '';
	_cmSort    = { col: -1, stage: 0 };
	_cmSortMap = {};
	// Destroy active charts
	_cmChartInstances.forEach(function(c) { try { c.destroy(); } catch(e) {} });
	_cmChartInstances = [];
	$('#cm-detail-charts').empty().hide();
	$('#cm-name-tabs .nav-link').tooltip('dispose');   // tab tooltips live on <body>: dispose before removing their triggers
	$('#cm-group-tabs,#cm-name-tabs').empty();
	$('#cm-detail-type-bar').hide();
	$('#cm-detail-filter-bar').hide();
	$('#cm-detail-sticky-pk-bar').hide();
	$('#cm-detail-filter-input').val('');
	$('#cm-detail-filter-count').text('');
	$('#cm-detail-row-count').text('');
	_cmHideTableContextMenu();
	cmColLayoutDialogClose();
	_cmDisposeTableTooltips();
	$('#cm-detail-table').html('');
}

//-----------------------------------------------------------
// << >> NAVIGATION — prev / next sample with data for this CM
//
// Instead of reloading only Counter Details, we move the
// timeline slider to the found timestamp.  This triggers ALL
// panels (Active Statements, Alarm History, DBMS Config, etc.)
// via GraphBus 'slider-change'.
//
// If we're not in history mode yet, dbxHistoryAction() enters
// it automatically.
//-----------------------------------------------------------

var _cmNavBusy     = false; // guard against double-clicks
var _cmTimestampMs = null;  // full-precision timestamp (with millis) for nav queries

/**
 * Navigate to the previous sample that has data for the currently selected CM.
 */
function cmDetailNavPrev() { _cmDetailNav('prev'); }

/**
 * Navigate to the next sample that has data for the currently selected CM.
 */
function cmDetailNavNext() { _cmDetailNav('next'); }

function _cmDetailNav(dir)
{
	if (_cmNavBusy) return;
	// Need at least a CM and a server name.  Timestamp may come from the
	// slider or from the Counter Details panel — use whatever is available.
	if (!_cmName) return;
	var srv = _cmSrvName || (_serverList && _serverList.length > 0 ? _serverList[0] : null);
	if (!srv) return;

	_cmNavBusy = true;

	// Use full-precision timestamp (with millis) so the SQL > / < comparison
	// doesn't re-match the current sample.  Falls back to the truncated one.
	var navTime = _cmTimestampMs || _cmTimestamp;
	if (!navTime) { _cmNavBusy = false; return; }

	$.ajax({
		url: '/api/cc/mgt/cm/navSample',
		data: { srv: srv, time: navTime, cm: _cmName, dir: dir },
		dataType: 'json',
		success: function(r) {
			_cmNavBusy = false;
			if (r.error) {
				console.warn('cmNav: ' + (r.message || r.error));
				_cmNavShowToast('Error: ' + (r.message || r.error));
				return;
			}
			if (!r.found) {
				var label = (dir === 'prev') ? 'previous' : 'next';
				_cmNavShowToast('No ' + label + ' sample with data for this CM.');
				return;
			}

			// Store full-precision timestamp for subsequent nav calls
			_cmTimestampMs = r.sampleTime;

			// Move the timeline slider — this drives everything:
			// Active Statements, Alarm History, Counter Details, DBMS Config.
			// dbxHistoryAction() enters history mode if not already active.
			if (typeof dbxHistoryAction === 'function') {
				dbxHistoryAction(r.sampleTime);
			}

			// Refresh << / >> button titles with the new prev/next timestamps
			_cmNavUpdateButtonTitles();
		},
		error: function(xhr) {
			_cmNavBusy = false;
			console.warn('cmNav HTTP error: ' + xhr.status);
			_cmNavShowToast('Navigation failed (HTTP ' + xhr.status + ')');
		}
	});
}

/**
 * Fetch prev/next sample timestamps from the server and update the << / >> button titles.
 * Called after CM data loads and after each navigation.
 */
function _cmNavUpdateButtonTitles()
{
	var srv    = _cmSrvName;
	var navTime = _cmTimestampMs || _cmTimestamp;
	var cm     = _cmName;
	if (!srv || !navTime || !cm) return;

	var _today = moment().format('YYYY-MM-DD');
	var _fmtTs = function(ts) {
		var m = moment(ts);
		return m.format('YYYY-MM-DD') === _today ? m.format('HH:mm:ss') : m.format('YYYY-MM-DD HH:mm:ss');
	};

	$.ajax({ url: '/api/cc/mgt/cm/navSample', data: { srv: srv, time: navTime, cm: cm, dir: 'prev' }, dataType: 'json',
		success: function(r) {
			var base = 'Go to previous sample that has data for this CM (moves timeline slider)\nKeyboard: Alt + ←';
			var ts   = r.found ? _fmtTs(r.sampleTime) : '';
			$('#cm-nav-prev').attr('title', r.found ? base + '\n← ' + ts : base);
			$('#cm-nav-prev-ts').text(ts);
		}
	});
	$.ajax({ url: '/api/cc/mgt/cm/navSample', data: { srv: srv, time: navTime, cm: cm, dir: 'next' }, dataType: 'json',
		success: function(r) {
			var base = 'Go to next sample that has data for this CM (moves timeline slider)\nKeyboard: Alt + →';
			var ts   = r.found ? _fmtTs(r.sampleTime) : '';
			$('#cm-nav-next').attr('title', r.found ? base + '\n' + ts + ' →' : base);
			$('#cm-nav-next-ts').text(ts);
		}
	});
}

/**
 * Show a transient message overlay in the data table area.
 * Fades out and removes itself after 3 seconds.
 */
function _cmNavShowToast(msg)
{
	var $toast = $('<div>')
		.text(msg)
		.css({
			position:       'absolute',
			top:            '50%',
			left:           '50%',
			transform:      'translate(-50%, -50%)',
			background:     'rgba(0,0,0,0.75)',
			color:          '#fff',
			padding:        '10px 20px',
			borderRadius:   '6px',
			fontSize:       '0.9em',
			zIndex:         9999,
			pointerEvents:  'none',
			whiteSpace:     'nowrap'
		});

	// Insert into the table wrap (which is position:relative via Split.js)
	var $wrap = $('#cm-detail-table-wrap');
	if (!$wrap.length) $wrap = $('#cm-detail-body');
	$wrap.css('position', 'relative').append($toast);

	setTimeout(function() {
		$toast.fadeOut(600, function() { $toast.remove(); });
	}, 3000);
}

// Keyboard shortcuts when Counter Details panel is visible:
//   Alt+Left / Alt+Right : prev / next sample with data
//   Escape               : close table context menu, or clear marked row
//   Enter                : open Row Detail modal for marked row
//   ArrowUp / ArrowDown  : move marked row up / down
$(document).on('keydown', function(e) {
	if (document.getElementById('cm-coldlg')) return; // the Hide/View Column dialog has its own keys
	if (e.key === 'Escape') {
		var $ctx = $('#cm-table-context-menu');
		if ($ctx.length && $ctx.is(':visible')) {
			e.preventDefault();
			_cmHideTableContextMenu();
			return;
		}
		if ($('#cm-detail-panel').is(':visible') && !$('.modal.show').length && _cmName && _cmSelectedRowMap[_cmName]) {
			var tagEsc = (e.target.tagName || '').toLowerCase();
			if (tagEsc !== 'input' && tagEsc !== 'textarea' && tagEsc !== 'select') {
				_cmClearRowSelection();
				return;
			}
		}
	}

	if (!$('#cm-detail-panel').is(':visible')) return;
	// Don't intercept if focus is in a text input / textarea / select or a modal is open
	var tag = (e.target.tagName || '').toLowerCase();
	if (tag === 'input' || tag === 'textarea' || tag === 'select') return;
	if ($('.modal.show').length) return;

	if (e.altKey && !e.ctrlKey && !e.shiftKey && !e.metaKey) {
		if (e.key === 'ArrowLeft') {
			e.preventDefault();
			cmDetailNavPrev();
		} else if (e.key === 'ArrowRight') {
			e.preventDefault();
			cmDetailNavNext();
		}
		return;
	}

	if (!e.altKey && !e.ctrlKey && !e.shiftKey && !e.metaKey && _cmDetailClickRows && _cmName && _cmSelectedRowMap[_cmName]) {
		var $selTr = $('#cm-detail-table tbody tr.cm-row-selected');
		if (!$selTr.length) return;
		var curRi = parseInt($selTr.attr('data-ri'), 10);
		if (isNaN(curRi)) return;

		if (e.key === 'Enter') {
			e.preventDefault();
			_cmOpenDetailForRow(curRi);
		} else if (e.key === 'ArrowUp' && curRi > 0) {
			e.preventDefault();
			_cmStepSelectedRow(curRi - 1);
		} else if (e.key === 'ArrowDown' && curRi + 1 < _cmDetailClickRows.rows.length) {
			e.preventDefault();
			_cmStepSelectedRow(curRi + 1);
		}
	}
});

/**
 * Render a single table cell value.
 * - URLs (http/https) become clickable links opening in a new tab.
 * - Native booleans and the strings "true"/"false" become disabled checkboxes.
 * - Everything else is HTML-escaped text.
 */
function renderCell(val)
{
	if (val === null || val === undefined) return '<span style="color:#aaa;">null</span>';
	if (val === true  || String(val).toLowerCase() === 'true')
		return '<input type="checkbox" checked onclick="return false;" style="cursor:default;pointer-events:none;">';
	if (val === false || String(val).toLowerCase() === 'false')
		return '<input type="checkbox" onclick="return false;" style="cursor:default;pointer-events:none;">';
	var s = String(val);
	if (s.match(/^https?:\/\//i))
		return '<a href="' + escHtml(s) + '" target="_blank" rel="noopener noreferrer">' + escHtml(s) + '</a>';
	return escHtml(s);
}

// escHtml() defined in dbxcentral.utils.js

//-----------------------------------------------------------
// CM CHART RENDERING (Chart.js)
// Driven by CmChartDescriptor[] in the JSON response.
//-----------------------------------------------------------

/** Active Chart.js instances — destroyed before re-rendering */
var _cmChartInstances = [];

/** Per-descriptor chart-mode override (pie vs bar for dual-pie-bar) */
var _cmChartModeMap = {};

/** Per-descriptor bar orientation override: 'auto' (default), 'horizontal', 'vertical' */
var _cmChartOrientMap = {};

/** Bar orientation: 'auto' = horizontal (laying) bars up to 30 rows, vertical (standing) above that */
function _cmChartIsHorizontal(orient, rowCount) {
	if (orient === 'horizontal') return true;
	if (orient === 'vertical')   return false;
	return rowCount <= 30;
}

/**
 * Horizontal bar charts: the canvas height follows both the pane and the row count.
 * A few rows fill the pane (the bars stay slim via maxBarThickness), many rows get ~20px each
 * and the charts pane scrolls -- then the % axis moves to the top so it stays visible.
 * 'wrapEl' is the canvas wrapper with data-fit-rows / data-fit-extra / data-fit-n.
 */
var _CM_CHART_ROW_PX = 14; // with the 0.86 bar fill in _cmChartCreateBar: ~12px bars (room for the 10px "FREE MB" text), ~2px gap
function _cmChartFitHeight(wrapEl) {
	var rows = +wrapEl.getAttribute('data-fit-rows');
	var cont = document.getElementById('cm-detail-charts');
	if (!rows || !cont || !wrapEl.parentNode) return;

	// Charts beside the table are stacked (share the height); charts above the table sit side by side
	var perPane = (_cmSplitDir === 'vertical') ? 1 : (+wrapEl.getAttribute('data-fit-n') || 1);
	// Title, toolbar, margin, padding, border -- summed from the parts (the card itself is stretched to the pane by flex)
	var $card  = $(wrapEl.parentNode);
	var chrome = $card.outerHeight(true) - $card.height();
	$card.children().not(wrapEl).each(function() { chrome += $(this).outerHeight(true); });
	var avail   = Math.floor((cont.clientHeight - 8) / perPane) - chrome;     // 8 = the pane's top+bottom padding
	var need    = rows * _CM_CHART_ROW_PX + (+wrapEl.getAttribute('data-fit-extra') || 40);
	var scrolls = need > avail;

	wrapEl.style.height = Math.max(avail, need, 100) + 'px';
	wrapEl.setAttribute('data-fit-scrolls', scrolls ? '1' : '0');

	// An existing chart: move the value axis when the scroll state changed (Chart.js resizes itself to the new height)
	var chart = (typeof Chart !== 'undefined' && Chart.getChart) ? Chart.getChart(wrapEl.querySelector('canvas')) : null;
	var pos   = scrolls ? 'top' : 'bottom';
	if (chart && chart.options.scales.x && chart.options.scales.x.position !== pos) {
		chart.options.scales.x.position = pos;
		chart.update('none');
	}
}

/** Re-fit all horizontal bar charts when the charts pane changes size (divider drag, panel or window resize) */
var _cmChartPaneObserver = null;
function _cmChartObservePane() {
	if (_cmChartPaneObserver || typeof ResizeObserver === 'undefined') return;
	var cont = document.getElementById('cm-detail-charts');
	if (!cont) return;
	_cmChartPaneObserver = new ResizeObserver(function() {
		$('#cm-detail-charts [data-fit-rows]').each(function() { _cmChartFitHeight(this); });
	});
	_cmChartPaneObserver.observe(cont);
}

/**
 * Color palette for chart series — 20 distinct, visually pleasant colors.
 * Cycles if more items are needed.
 */
var _cmChartPalette = [
	'#4e79a7','#f28e2b','#e15759','#76b7b2','#59a14f',
	'#edc948','#b07aa1','#ff9da7','#9c755f','#bab0ac',
	'#86bcb6','#8cd17d','#b6992d','#499894','#d37295',
	'#fabfd2','#d4a6c8','#a0cbe8','#ffbe7d','#d7b5a6'
];

/**
 * Get a threshold-aware color for a percentage value.
 */
function _cmChartPctColor(val, warn, crit) {
	if (val >= crit) return '#dc3545'; // red
	if (val >= warn) return '#fd7e14'; // orange
	return '#28a745';                  // green
}

/**
 * Main entry: render all chart descriptors for the current CM data.
 * Called at the end of cmDetailRenderFiltered().
 */
function cmChartRender(r, filteredRows) {
	// Destroy previous charts
	_cmChartInstances.forEach(function(c) { try { c.destroy(); } catch(e) {} });
	_cmChartInstances = [];

	var $container = $('#cm-detail-charts');
	$container.empty();

	var descriptors = r.chartDescriptors;
	if (!descriptors || descriptors.length === 0) {
		_cmDbg('cmChartRender: no chartDescriptors, no reparent needed', 'r.cmName=' + r.cmName);
		$container.hide();
		// Destroy split pane, table takes full space
		if (_cmSplitInstance) { try { _cmSplitInstance.destroy(); } catch(e) {} _cmSplitInstance = null; }
		_cmSplitDir = null;
		$('#cm-detail-content').css({ flexDirection: 'row' });
		$('#cm-detail-table-wrap').css({ width: '100%', height: '100%' });
		return;
	}

	$container.show();

	// Determine layout from first descriptor's splitDir
	// "horizontal" = charts to the right of table (default)
	// "vertical"   = charts above the table
	var splitDir  = (descriptors[0].splitDir || 'horizontal');
	var splitRatio = descriptors[0].splitRatio || 0.5; // table fraction
	var defaultTablePct = Math.round(splitRatio * 100);
	var defaultChartPct = 100 - defaultTablePct;

	// Restore saved divider position (per splitDir) from localStorage
	var storageKey = _scrPfx + 'cmDetail-split-' + splitDir;
	var savedSizes = null;
	try {
		var s = JSON.parse(localStorage.getItem(storageKey));
		if (s && Array.isArray(s) && s.length === 2 && s[0] > 5 && s[1] > 5)
			savedSizes = s;
	} catch(e) {}

	// Only (re)build the Split.js layout when it's actually changing (first time for this
	// CM, or the splitDir switched). Rebuilding on every render — including every live-refresh
	// tick — physically re-parents #cm-detail-table-wrap via $content.append() below, and moving
	// an element in the DOM resets its scrollTop/scrollLeft to 0 even when it's already in the
	// right place. That fought the scroll-position restore in cmDetailRenderFiltered() on every
	// single refresh, not just on real layout changes.
	if (_cmSplitInstance && _cmSplitDir === splitDir) {
		// Layout unchanged — leave the existing Split instance, DOM order and user-dragged
		// sizes alone. Chart canvases were already cleared/rebuilt above via $container.empty().
		_cmDbg('cmChartRender: layout unchanged, SKIPPING reparent', 'splitDir=' + splitDir);
	} else {
		_cmDbg('cmChartRender: REBUILDING split layout (reparents table-wrap)', 'splitDir=' + splitDir, 'prevSplitDir=' + _cmSplitDir, 'hadInstance=' + !!_cmSplitInstance);
		// Destroy previous Split instance before creating a new one
		if (_cmSplitInstance) { try { _cmSplitInstance.destroy(); } catch(e) {} _cmSplitInstance = null; }

		// Reset inline styles that Split.js or previous layout may have set
		$('#cm-detail-table-wrap').attr('style', 'overflow:auto;');
		$container.attr('style', 'padding:4px 6px;overflow:auto;');

		// Save handler — persist sizes to localStorage on drag end & re-check sticky column fit
		var onDragEnd = function(sizes) {
			try { localStorage.setItem(storageKey, JSON.stringify(sizes)); } catch(e) {}
			_cmUpdateStickyColOffsets();
		};

		var makeGutter = function(index, direction) {
			var g = document.createElement('div');
			g.className = 'cm-gutter cm-gutter-' + direction;
			return g;
		};

		// Split.js inserts gutters based on DOM order, so we must physically
		// reorder the elements to match the desired visual layout.
		var $content = $('#cm-detail-content');

		if (splitDir === 'horizontal') {
			var sizes = savedSizes || [defaultTablePct, defaultChartPct];
			$content.css({ flexDirection: 'row' });
			$container.css({ display: 'block' });
			// DOM order: table first, charts second → left | right
			$content.append($('#cm-detail-table-wrap'));
			$content.append($container);
			_cmSplitInstance = Split(['#cm-detail-table-wrap', '#cm-detail-charts'], {
				sizes:      sizes,
				minSize:    [200, 150],
				gutterSize: 5,
				direction:  'horizontal',
				gutterAlign: 'center',
				gutter:     makeGutter,
				onDragEnd:  onDragEnd
			});
		} else {
			// Vertical: charts ABOVE table
			var sizes = savedSizes || [defaultChartPct, defaultTablePct];
			$content.css({ flexDirection: 'column' });
			$container.css({ display: 'flex', flexWrap: 'wrap' });
			// DOM order: charts first, table second → top | bottom
			$content.append($container);
			$content.append($('#cm-detail-table-wrap'));
			_cmSplitInstance = Split(['#cm-detail-charts', '#cm-detail-table-wrap'], {
				sizes:      sizes,
				minSize:    [80, 100],
				gutterSize: 5,
				direction:  'vertical',
				gutterAlign: 'center',
				gutter:     makeGutter,
				onDragEnd:  onDragEnd
			});
		}
		_cmSplitDir = splitDir;
	}

	// Build column-name → index map
	var colIdx = {};
	(r.columns || []).forEach(function(c, i) { colIdx[c] = i; });

	var chartCount = descriptors.length;

	descriptors.forEach(function(desc) {
		var chartId = 'cm-chart-' + (desc.id || 'unknown');

		// Wrapper div — sizing depends on layout direction
		var wrapStyle = 'margin:4px;padding:6px;border:1px solid #ddd;border-radius:4px;background:#fff;';
		if (splitDir === 'vertical') {
			// Share full width evenly; min-width so they wrap if panel is narrow
			var pct = Math.floor(100 / chartCount) - 1;
			wrapStyle += 'flex:1 1 ' + pct + '%;min-width:200px;box-sizing:border-box;';
		}
		var $wrap = $('<div id="' + chartId + '-wrap" style="' + wrapStyle + '"></div>');

		// Header: the title with the toolbar buttons on the same line (more room for the chart); wraps below in a narrow chart
		var $header = $('<div style="text-align:center;margin-bottom:4px;"></div>');
		if (desc.title) {
			$header.append('<span style="font-size:0.82em;font-weight:600;">' + escHtml(desc.title) + '</span>');
		}

		// Resolve chart type and orientation
		var chartType = desc.chartType || 'dual-pie-bar';
		var effectiveType = chartType;
		var isBarMode = false;

		if (chartType === 'dual-pie-bar') {
			var chartKey = (_cmName || '') + '::' + desc.id;
			var mode = _cmChartModeMap[chartKey];
			if (!mode) { try { mode = localStorage.getItem('cmChart-mode-' + chartKey); } catch(e) {} }
			if (!mode) mode = 'pie';
			effectiveType = mode === 'bar' ? 'stacked-bar' : 'pie';
			isBarMode = (mode === 'bar');
		} else if (chartType === 'stacked-bar' || chartType === 'bar' || chartType === 'horizontal-bar') {
			isBarMode = true;
		}

		// Build toolbar row
		var $toolbar = $('<span style="display:inline-block;white-space:nowrap;margin-left:10px;vertical-align:middle;"></span>');
		var btnStyle = 'font-size:0.72em;padding:1px 6px;margin:0 2px;';
		var hasToolbar = false;

		// Pie/Bar toggle for dual-pie-bar
		if (chartType === 'dual-pie-bar') {
			var chartKey = (_cmName || '') + '::' + desc.id;
			var mode = _cmChartModeMap[chartKey];
			if (!mode) { try { mode = localStorage.getItem('cmChart-mode-' + chartKey); } catch(e) {} }
			if (!mode) mode = 'pie';
			var $btnPie = $('<button class="btn btn-xs btn-sm ' + (mode === 'pie' ? 'btn-primary' : 'btn-outline-secondary')
				+ '" style="' + btnStyle + '">Pie</button>');
			var $btnBar = $('<button class="btn btn-xs btn-sm ' + (mode === 'bar' ? 'btn-primary' : 'btn-outline-secondary')
				+ '" style="' + btnStyle + '">Bar</button>');
			(function(ck) {
				$btnPie.click(function() { _cmChartModeMap[ck] = 'pie'; try { localStorage.setItem('cmChart-mode-' + ck, 'pie'); } catch(e) {} cmChartRender(r, filteredRows); });
				$btnBar.click(function() { _cmChartModeMap[ck] = 'bar'; try { localStorage.setItem('cmChart-mode-' + ck, 'bar'); } catch(e) {} cmChartRender(r, filteredRows); });
			})(chartKey);
			$toolbar.append($btnPie).append($btnBar);
			hasToolbar = true;
		}

		// Orientation toggle for any bar-type chart (including bar mode of dual-pie-bar)
		if (isBarMode) {
			var orient = _cmChartOrientMap[desc.id] || 'auto';
			if (hasToolbar) $toolbar.append($('<span style="margin:0 4px;color:#ccc;">|</span>'));
			var orientBtns = [
				{ key: 'auto',       label: 'Auto (switch based on row count)',  icon: '<i class="fa fa-magic"></i>' },
				{ key: 'horizontal', label: 'Horizontal bars (laying)',          icon: '<i class="fa fa-bar-chart fa-rotate-90"></i>' },
				{ key: 'vertical',   label: 'Vertical bars (standing)',          icon: '<i class="fa fa-bar-chart"></i>' }
			];
			orientBtns.forEach(function(ob) {
				var cls = (orient === ob.key) ? 'btn-primary' : 'btn-outline-secondary';
				var $btn = $('<button class="btn btn-xs btn-sm ' + cls + '" style="' + btnStyle + '" title="' + ob.label + '">'
					+ ob.icon + '</button>');
				(function(descId, key) {
					$btn.click(function() { _cmChartOrientMap[descId] = key; cmChartRender(r, filteredRows); });
				})(desc.id, ob.key);
				$toolbar.append($btn);
			});
			hasToolbar = true;
		}

		if (hasToolbar) $header.append($toolbar);
		if (desc.title || hasToolbar) $wrap.append($header);

		// Extract data from filtered rows
		var data = _cmChartExtractData(desc, colIdx, filteredRows);
		var orientOverride = isBarMode ? (_cmChartOrientMap[desc.id] || 'auto') : null;

		// Canvas -- in a dedicated wrapper with explicit height (Chart.js responsive sizing takes the size from the parent)
		// Horizontal bars: the height is fitted to the pane and the row count (see _cmChartFitHeight)
		var $canvasWrap = $('<div style="position:relative;height:280px;"></div>');
		var $canvas = $('<canvas id="' + chartId + '"></canvas>');
		$canvasWrap.append($canvas);
		$wrap.append($canvasWrap);
		$container.append($wrap);

		if (!data || data.labels.length === 0) {
			$canvasWrap.replaceWith('<div style="color:#999;font-size:0.8em;text-align:center;padding:20px;">No data</div>');
			return;
		}

		if (isBarMode && _cmChartIsHorizontal(orientOverride, data.labels.length)) {
			$canvasWrap.attr({ 'data-fit-rows': data.labels.length, 'data-fit-n': chartCount,
			                   'data-fit-extra': data.datasets.length > 1 ? 60 : 40 }); // value axis (+ legend)
			_cmChartFitHeight($canvasWrap[0]);
		}

		// Create chart — pass orientation override for bar charts
		var chart = _cmChartCreate($canvas[0], effectiveType, desc, data, orientOverride);
		if (chart) _cmChartInstances.push(chart);
	});
	_cmChartObservePane();
}

/**
 * Extract labels and datasets from filtered rows based on a descriptor.
 * Returns { labels: [...], datasets: [{ label, data, colors }] }
 */
function _cmChartExtractData(desc, colIdx, rows) {
	var labelIdx = colIdx[desc.labelColumn];
	if (labelIdx === undefined) return null;

	var valCols = desc.valueColumns || [];
	var valIdxs = valCols.map(function(c) { return colIdx[c]; });
	// Check all value columns exist
	if (valIdxs.some(function(i) { return i === undefined; })) return null;

	var groupByIdx = desc.groupByColumn ? colIdx[desc.groupByColumn] : undefined;
	var barLabelIdx = desc.barLabelColumn ? colIdx[desc.barLabelColumn] : undefined;

	// filterColumn/filterValue: only the rows of one kind (a CM with a 'ROW_TYPE' column). A column that is not there filters nothing.
	var filterIdx = desc.filterColumn ? colIdx[desc.filterColumn] : undefined;
	// labelPrefixColumns: "PDB1.HR.EMPLOYEES" instead of "EMPLOYEES" (the columns that are not there are left out)
	var prefixIdxs = (desc.labelPrefixColumns || []).map(function(c) { return colIdx[c]; }).filter(function(i) { return i !== undefined; });

	// Aggregate rows into: { label -> [agg_per_value_column] }
	// groupAggFunc: "sum" (default), "avg", "max", "first"
	var aggFunc    = desc.groupAggFunc || 'sum';
	var aggregated = {};
	var aggCounts  = {};   // label -> row count (for avg calculation)
	var barLabels  = {};   // label -> barLabelColumn value (max-wins for grouped rows)
	var labelOrder = [];

	// Inner function: process one row with given label/value/barLabel indices
	function processRow(row, lIdx, gIdx, vIdxs, blIdx) {
		var label = gIdx !== undefined ? String(row[gIdx] || '') : String(row[lIdx] || '');
		if (!label || label === 'null' || label === 'undefined') return;

		// skipValue filter
		if (desc.skipValue && String(row[lIdx] || '') === desc.skipValue) return;

		// filterColumn/filterValue
		if (filterIdx !== undefined && String(row[filterIdx]) !== String(desc.filterValue)) return;

		// labelPrefixColumns (not for a group)
		if (gIdx === undefined) {
			var prefix = '';
			prefixIdxs.forEach(function(pi) {
				var p = row[pi];
				if (p !== null && p !== undefined && String(p) !== '') prefix += String(p) + '.';
			});
			label = prefix + label;
		}

		var vals = vIdxs.map(function(vi) {
			var v = row[vi];
			return (v === null || v === undefined) ? 0 : parseFloat(v) || 0;
		});

		// skipZeroRows: skip if all values are zero
		if (desc.skipZeroRows && vals.every(function(v) { return v === 0; })) return;

		if (!aggregated[label]) {
			aggregated[label] = vals.slice();
			aggCounts[label]  = 1;
			labelOrder.push(label);
		} else if (aggFunc === 'first') {
			// first-wins deduplication: ignore subsequent rows with same label
			return;
		} else {
			aggCounts[label]++;
			for (var i = 0; i < vals.length; i++) {
				if (aggFunc === 'max')
					aggregated[label][i] = Math.max(aggregated[label][i], vals[i]);
				else // sum (and avg — we divide after the loop)
					aggregated[label][i] += vals[i];
			}
		}

		// Capture bar label value (for "FREE MB: xxx" text on bars) — use max for grouped
		if (blIdx !== undefined) {
			var blv = row[blIdx];
			var parsed = (blv === null || blv === undefined) ? 0 : parseFloat(blv) || 0;
			barLabels[label] = Math.max(barLabels[label] || 0, parsed);
		}
	}

	// Pass 1: main columns
	rows.forEach(function(row) {
		processRow(row, labelIdx, groupByIdx, valIdxs, barLabelIdx);
	});

	// Pass 2+: extra sources (e.g. LogOsDisk columns merged into same chart)
	if (desc.extraSources && desc.extraSources.length > 0) {
		desc.extraSources.forEach(function(es) {
			var esLabelIdx    = colIdx[es.labelColumn];
			var esValIdx      = es.valueColumn ? colIdx[es.valueColumn] : undefined;
			var esBarLabelIdx = es.barLabelColumn ? colIdx[es.barLabelColumn] : undefined;
			if (esLabelIdx === undefined || esValIdx === undefined) return;
			// Extra sources contribute one value column mapped to the first valueColumn slot
			var esValIdxs = [esValIdx];
			rows.forEach(function(row) {
				processRow(row, esLabelIdx, esLabelIdx, esValIdxs, esBarLabelIdx);
			});
		});
	}

	// For avg: divide sums by count
	if (aggFunc === 'avg') {
		labelOrder.forEach(function(label) {
			var cnt = aggCounts[label] || 1;
			for (var i = 0; i < aggregated[label].length; i++)
				aggregated[label][i] = aggregated[label][i] / cnt;
		});
	}

	// Sort by first value column descending (largest slice first)
	labelOrder.sort(function(a, b) {
		return (aggregated[b][0] || 0) - (aggregated[a][0] || 0);
	});

	// Apply maxItems limit
	if (desc.maxItems > 0 && labelOrder.length > desc.maxItems) {
		var kept  = labelOrder.slice(0, desc.maxItems);
		var rest  = labelOrder.slice(desc.maxItems);
		var others = new Array(valCols.length).fill(0);
		rest.forEach(function(lbl) {
			for (var i = 0; i < valCols.length; i++)
				others[i] += aggregated[lbl][i];
		});
		aggregated['Others'] = others;
		kept.push('Others');
		labelOrder = kept;
	}

	// Apply pieOtherLimit for pie charts — done at render time
	// Build datasets (one per valueColumn)
	var datasets = valCols.map(function(vc, vi) {
		return {
			label: (desc.seriesLabels && desc.seriesLabels[vi]) ? desc.seriesLabels[vi] : vc,
			data: labelOrder.map(function(lbl) { return aggregated[lbl][vi]; })
		};
	});

	// Build bar label array parallel to labelOrder (for "FREE MB: xxx" on bars)
	var barLabelValues = barLabelIdx !== undefined
		? labelOrder.map(function(lbl) { return barLabels[lbl] || 0; })
		: null;

	return { labels: labelOrder, datasets: datasets, aggregated: aggregated, barLabelValues: barLabelValues };
}

/**
 * Create a Chart.js chart on a canvas element.
 */
function _cmChartCreate(canvas, chartType, desc, data, orientOverride) {
	var ctx = canvas.getContext('2d');

	if (chartType === 'pie') {
		return _cmChartCreatePie(ctx, desc, data);
	} else if (chartType === 'stacked-bar' || chartType === 'bar' || chartType === 'horizontal-bar') {
		return _cmChartCreateBar(ctx, desc, data, chartType === 'stacked-bar', orientOverride);
	}
	return null;
}

/**
 * Create a pie chart. For dual-pie-bar with multiple value columns,
 * show only the first valueColumn in the pie (consistent with the Swing GUI).
 */
function _cmChartCreatePie(ctx, desc, data) {
	var labels   = data.labels.slice();
	var values   = data.datasets[0].data.slice();
	var serLabel = data.datasets[0].label;

	// Collapse small slices into "Others" based on pieOtherLimit
	var total = values.reduce(function(s, v) { return s + v; }, 0);
	if (total > 0 && desc.pieOtherLimit > 0) {
		var threshold = total * desc.pieOtherLimit;
		var newLabels = [], newValues = [], othersVal = 0;
		for (var i = 0; i < labels.length; i++) {
			if (values[i] < threshold) {
				othersVal += values[i];
			} else {
				newLabels.push(labels[i]);
				newValues.push(values[i]);
			}
		}
		if (othersVal > 0) {
			newLabels.push('Others');
			newValues.push(othersVal);
		}
		labels = newLabels;
		values = newValues;
	}

	// Colors
	var bgColors;
	if (desc.isPercent) {
		bgColors = values.map(function(v) {
			return _cmChartPctColor(v, desc.thresholdWarn || 80, desc.thresholdCrit || 90);
		});
	} else {
		bgColors = labels.map(function(_, i) { return _cmChartPalette[i % _cmChartPalette.length]; });
	}

	return new Chart(ctx, {
		type: 'pie',
		data: {
			labels: labels,
			datasets: [{
				label: serLabel,
				data: values,
				backgroundColor: bgColors,
				borderWidth: 1
			}]
		},
		options: {
			responsive: true,
			maintainAspectRatio: false,
			plugins: {
				legend: {
					position: 'right',
					labels: { font: { size: 10 }, boxWidth: 12, color: _cmChartTextColor }
				},
				tooltip: {
					callbacks: {
						title: function(tooltipItems) {
							// Show the slice/item name as the tooltip title
							return tooltipItems.length > 0 ? (tooltipItems[0].label || '') : '';
						},
						label: function(tooltipItem) {
							var dsLabel = tooltipItem.dataset.label || '';
							var val     = tooltipItem.raw;
							var total   = tooltipItem.dataset.data.reduce(function(s, v) { return s + v; }, 0);
							var pct     = total > 0 ? ((val / total) * 100).toFixed(1) : '0.0';
							return dsLabel + ': ' + _cmChartFormatNumber(val) + ' (' + pct + '%)';
						}
					}
				}
			}
		}
	});
}

/**
 * Create a bar (or stacked bar) chart.
 * Auto-layout: ≤10 items → horizontal bars (laying), >10 → vertical bars (standing).
 * This mirrors the native GUI's PlotOrientation.AUTO behaviour.
 */
function _cmChartCreateBar(ctx, desc, data, stacked, orientOverride) {
	// Orientation: 'auto' (default) uses native-GUI threshold (≤10 → horizontal, >10 → vertical)
	// User can override via toggle buttons: 'horizontal' or 'vertical'
	var horizontal = _cmChartIsHorizontal(orientOverride, data.labels.length);

	var datasets = data.datasets.map(function(ds, di) {
		var bgColors;
		if (desc.isPercent && data.datasets.length === 1) {
			// Per-bar threshold colors (green/orange/red)
			bgColors = ds.data.map(function(v) {
				return _cmChartPctColor(v, desc.thresholdWarn || 80, desc.thresholdCrit || 90);
			});
		} else {
			bgColors = _cmChartPalette[di % _cmChartPalette.length];
		}
		return {
			label: ds.label,
			data: ds.data,
			backgroundColor: bgColors,
			borderWidth: 1,
			maxBarThickness: 18,  // a few rows in a tall pane: slim bars, not blocks
			// Horizontal: the rows are sized by _cmChartFitHeight, so the bar fills most of its row -- a small gap (default 0.8 * 0.9)
			categoryPercentage: horizontal ? 0.86 : 0.8,
			barPercentage:      horizontal ? 1.0  : 0.9
		};
	});

	// The "value axis" is the one that shows numbers (Y for vertical, X for horizontal)
	var valueScale = {
		beginAtZero: true,
		stacked: stacked,
		grid:  { color: _cmChartGridColor },
		ticks: {
			font: { size: 10 },
			color: _cmChartTextColor,
			callback: function(value) { return _cmChartFormatNumber(value); }
		}
	};
	if (desc.isPercent) {
		valueScale.max = 100;
		valueScale.min = 0;
	}
	// A horizontal chart taller than the pane (scrolls): the value axis on top, where it stays visible
	if (horizontal && ctx.canvas.parentNode && ctx.canvas.parentNode.getAttribute('data-fit-scrolls') === '1')
		valueScale.position = 'top';

	// The "category axis" shows labels (X for vertical, Y for horizontal)
	var categoryScale = { stacked: stacked, grid: { color: _cmChartGridColor }, ticks: { font: { size: 9 }, color: _cmChartTextColor } };
	if (!horizontal) {
		categoryScale.ticks.autoSkip = true;
		categoryScale.ticks.maxRotation = 45;
	} else {
		categoryScale.ticks.autoSkip = false; // every row has room for its name (_cmChartFitHeight), never drop a database name
	}

	// Horizontal: labels on Y-axis, values on X-axis -- Vertical: labels on X-axis, values on Y-axis
	var scales = horizontal ? { x: valueScale, y: categoryScale } : { x: categoryScale, y: valueScale };

	// Bar label text on bars (e.g. "FREE MB: 3 144")
	var barLabelVals  = data.barLabelValues; // array parallel to data.labels, or null
	var barLabelPfx   = desc.barLabelPrefix || 'FREE MB: ';
	var hasBarLabels  = barLabelVals && barLabelVals.length > 0;

	// Build tooltip callback — include FREE MB in tooltip when available
	var tooltipCb = function(tooltipItem) {
		var ds  = tooltipItem.dataset;
		var val = tooltipItem.raw;
		var suffix = desc.isPercent ? '%' : '';
		var line = ds.label + ': ' + _cmChartFormatNumber(val) + suffix;
		if (hasBarLabels) {
			var freeMb = barLabelVals[tooltipItem.dataIndex];
			line += '  (' + barLabelPfx + _cmChartFormatNumber(freeMb) + ')';
		}
		return line;
	};

	// Plugin (afterDatasetsDraw, so it survives every redraw): draw "FREE MB: xxx" text inside/beside each bar
	var barLabelPlugin = {
		id: 'dbxBarLabels',
		afterDatasetsDraw: function(chart) {
			if (!hasBarLabels) return;
			var ctx2  = chart.ctx;
			ctx2.save();
			ctx2.font      = '10px sans-serif';
			ctx2.fillStyle = '#333';            // inside a bar (the bar colours are the same in light and dark)
			ctx2.textBaseline = 'middle';
			var outsideClr = _cmChartDark() ? '#ddd' : '#333'; // beside/above a short bar: on the chart background

			var meta = chart.getDatasetMeta(0);
			if (!meta || !meta.data) { ctx2.restore(); return; }

			meta.data.forEach(function(bar, idx) {
				var freeMb = barLabelVals[idx];
				if (freeMb === undefined || freeMb === null) return;
				var txt = barLabelPfx + _cmChartFormatNumber(freeMb);

				if (horizontal) {
					// Horizontal bar: text inside bar, vertically centred
					var barWidth = bar.x - bar.base;
					var textW    = ctx2.measureText(txt).width;
					if (barWidth > textW + 8) {
						// Fits inside bar
						ctx2.textAlign = 'left';
						ctx2.fillText(txt, bar.base + 4, bar.y);
					} else {
						// Draw right of bar
						ctx2.textAlign = 'left';
						ctx2.fillStyle = outsideClr;
						ctx2.fillText(txt, bar.x + 3, bar.y);
						ctx2.fillStyle = '#333';
					}
				} else {
					// Vertical bar: text inside bar, horizontally centred
					var barHeight = bar.base - bar.y;
					if (barHeight > 16) {
						ctx2.textAlign = 'center';
						ctx2.fillText(txt, bar.x, bar.y + barHeight / 2);
					}
					// If bar too short, skip (tooltip still shows it)
				}
			});
			ctx2.restore();
		}
	};

	return new Chart(ctx, {
		type: 'bar',
		data: { labels: data.labels, datasets: datasets },
		plugins: [ barLabelPlugin ],
		options: {
			indexAxis: horizontal ? 'y' : 'x',
			responsive: true,
			maintainAspectRatio: false,
			scales: scales,
			plugins: {
				legend: {
					display: data.datasets.length > 1,
					labels: { font: { size: 10 }, boxWidth: 12, color: _cmChartTextColor }
				},
				tooltip: {
					callbacks: { label: tooltipCb }
				}
			}
		}
	});
}

/** Counter Details charts follow the panel's Theme (not Chart.defaults.color: graph.html sets that for its always-dark charts) */
function _cmChartDark()       { return $('#cm-detail-panel').hasClass('cm-dark'); }
function _cmChartTextColor()  { return _cmChartDark() ? '#ccc' : '#666'; }
function _cmChartGridColor()  { return _cmChartDark() ? 'rgba(255,255,255,0.1)' : 'rgba(0,0,0,0.1)'; }
/** Redraw the panel's charts after a Theme change (the colours above are read when a chart updates) */
function _cmChartsRecolor()
{
	if (typeof Chart === 'undefined' || !Chart.getChart) return;
	$('#cm-detail-panel canvas').each(function() { var c = Chart.getChart(this); if (c) c.update('none'); });
}

/**
 * Format numbers with space as thousands separator (e.g. 27 793, 3 144.1).
 * No K/M/B abbreviations — mirrors the native GUI's NumberFormat style.
 */
function _cmChartFormatNumber(val) {
	if (val === null || val === undefined) return '0';
	var n = parseFloat(val);
	if (isNaN(n)) return String(val);
	// Up to 2 decimal places, trim trailing zeros
	var str = parseFloat(n.toFixed(2)).toString();
	// Add space thousands separator to the integer part
	var parts = str.split('.');
	parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
	return parts.join('.');
}

//-----------------------------------------------------------
// TREND GRAPHS BUTTON
//-----------------------------------------------------------

/** Update the Trend Graphs button state for the current CM. Called after CM switch. */
function cmTrendGraphsUpdateButton()
{
	var $btn = $('#cm-detail-trend-btn');
	if (!$btn.length) return;

	var graphs = _cmTrendGetGraphsForCm(_cmName);
	var $badge = $('#cm-detail-trend-badge');
	if (graphs.length === 0) {
		$btn.prop('disabled', true).attr('title', 'No Trend Graphs for this Performance Counter');
		$badge.hide();
	} else {
		$btn.prop('disabled', false).attr('title', graphs.length + ' Trend Graph' + (graphs.length > 1 ? 's' : '') + ' for this Performance Counter');
		$badge.text(graphs.length).show();
	}
	// Close popup when switching CMs
	$('#cm-trend-popup').hide();
}

/** Fetch (cached) all graph properties for this server */
function _cmTrendEnsureCache(callback)
{
	if (_cmTrendCache) { callback(_cmTrendCache); return; }
	var srv = (_cmSrvName || getParameter('sessionName', '')).split(',')[0].trim();
	if (!srv) { callback([]); return; }
	$.ajax({
		url: '/api/graphs?sessionName=' + srv,
		dataType: 'json',
		success: function(data) {
			_cmTrendCache = Array.isArray(data) ? data
			              : Array.isArray(data.graphs) ? data.graphs
			              : Array.isArray(data.data)   ? data.data
			              : Object.values(data).find(function(v) { return Array.isArray(v); }) || [];
			callback(_cmTrendCache);
		},
		error: function() { _cmTrendCache = []; callback([]); }
	});
}

/** Get graphs belonging to a specific CM from cache */
function _cmTrendGetGraphsForCm(cmName)
{
	if (!_cmTrendCache || !cmName) return [];
	return _cmTrendCache.filter(function(g) { return g.cmName === cmName; });
}

/** Get set of graph tableNames currently loaded on the page */
function _cmTrendLoadedSet()
{
	var s = {};
	if (typeof _graphMap !== 'undefined' && _graphMap) {
		for (var i = 0; i < _graphMap.length; i++)
			s[_graphMap[i]._fullName || _graphMap[i].getFullName()] = true;
	}
	return s;
}

/** Toggle the trend graphs popup */
function cmTrendGraphsToggle()
{
	var $popup = $('#cm-trend-popup');
	if ($popup.is(':visible')) { $popup.hide(); return; }

	var graphs = _cmTrendGetGraphsForCm(_cmName);
	if (graphs.length === 0) return;

	var loaded = _cmTrendLoadedSet();
	var html = '<div class="cm-tg-hdr" style="padding:5px 8px;font-weight:600;font-size:0.9em;border-bottom:1px solid #dee2e6;background:#f1f3f5;">'
		+ '<i class="fa fa-line-chart" style="margin-right:4px;"></i>'
		+ escHtml(_cmName) + ' &mdash; ' + graphs.length + ' graph' + (graphs.length > 1 ? 's' : '')
		+ '</div>';

	graphs.forEach(function(g) {
		var isLoaded = !!loaded[g.tableName];
		var icon = isLoaded
			? '<i class="fa fa-check-circle" style="color:#28a745;margin-right:5px;" title="Loaded on this page &mdash; click to jump"></i>'
			: '<i class="fa fa-circle-o" style="color:#aaa;margin-right:5px;" title="Not loaded &mdash; click to open Graph Picker"></i>';
		var style = 'padding:5px 8px;cursor:pointer;border-bottom:1px solid #f0f0f0;display:flex;align-items:center;';
		html += '<div class="cm-tg-item" style="' + style + '" '
			+ 'onclick="cmTrendGraphClick(\'' + escHtml(g.tableName) + '\',' + isLoaded + ');" '
			+ 'title="' + (isLoaded ? 'Jump to this graph' : 'Open Graph Picker to add this graph') + '">'
			+ icon
			+ '<span style="flex:1;">' + escHtml(g.graphLabel || g.graphName) + '</span>'
			+ '<span class="badge" style="background:' + (isLoaded ? '#e8f5e9;color:#2e7d32' : '#f5f5f5;color:#999') + ';font-size:0.8em;margin-left:4px;">'
			+ escHtml(g.graphCategory || '') + '</span>'
			+ '</div>';
	});

	$popup.html(html).show();
}

/** Handle click on a trend graph item */
function cmTrendGraphClick(tableName, isLoaded)
{
	$('#cm-trend-popup').hide();

	if (isLoaded) {
		// Reuse the same scroll + bounce effect as the search/filter dialog
		var el = document.getElementById(tableName);
		if (el && typeof scrollToAction === 'function') {
			scrollToAction(el);
		} else if (el) {
			el.scrollIntoView({ behavior: 'smooth', block: 'center' });
		}
	} else {
		// Open the Graph Picker with search pre-set to CM name
		var srv       = (_cmSrvName || getParameter('sessionName', '')).split(',')[0].trim();
		var startTime = getParameter('startTime', '2h');
		var endTime   = getParameter('endTime',   '');
		var preSel    = (typeof _graphMap !== 'undefined' && _graphMap)
			? _graphMap.map(function(g) { return g._fullName || g.getFullName(); })
			: [];

		dbxOpenGraphPickerModal(srv, startTime, {
			target:      '_self',
			preSelected: preSel,
			endTime:     endTime,
			sessionName: getParameter('sessionName', '') || srv,
			gorder:      getParameter('gorder', '')
		});

		// Pre-fill search with CM name and highlight the clicked graph
		setTimeout(function() {
			var $search = $('#dbxGraphPickerSearch');
			if ($search.length) {
				$search.val(_cmName).trigger('input');
			}
			// Find the checkbox for the clicked graph and highlight its row
			var $cb = $('#dbxGraphPickerList input[value="' + tableName + '"]');
			if ($cb.length) {
				var $item = $cb.closest('.dbx-gp-item');
				$item.css('background', '#d0e8ff');
				// Scroll into view within the picker list
				if ($item[0]) {
					$item[0].scrollIntoView({ behavior: 'smooth', block: 'center' });
				}
			}
		}, 300);
	}
}

// Close popup when clicking outside
$(document).on('click', function(e) {
	if (!$(e.target).closest('#cm-trend-popup, #cm-detail-trend-btn').length)
		$('#cm-trend-popup').hide();
});

// Add hover effect for popup items (light mode)
$(document).on('mouseenter', '.cm-tg-item', function() { $(this).css('background', '#f0f4ff'); });
$(document).on('mouseleave', '.cm-tg-item', function() { $(this).css('background', ''); });

//-----------------------------------------------------------
// CM CONTEXT MENU + PROPERTIES DIALOG
//-----------------------------------------------------------

var _cmConfigCache = null;   // cached response from /api/cc/mgt/config/get
var _cmConfigCacheSrv = null; // which server the cache is for

/** Show context menu at mouse position for the given CM tab */
function _cmShowContextMenu(e, cmName) {
	var $menu = $('#cm-context-menu');
	$menu.css({ top: e.clientY + 'px', left: e.clientX + 'px' }).show();
	// Bind click
	$('#cm-ctx-properties').off('click').on('click', function(ev) {
		ev.preventDefault();
		$menu.hide();
		cmPropsOpen(cmName);
	});
	// Close on click outside
	$(document).one('click', function() { $menu.hide(); });
}

/**
 * Get config data from '/api/cc/mgt/config/get' for srvName (cached, one server at a time).
 * Calls onSuccess(data) directly when cached, otherwise after the fetch; onError(xhr) on failure.
 */
function _cmConfigFetch(srvName, onSuccess, onError) {
	if (_cmConfigCache && _cmConfigCacheSrv === srvName) {
		onSuccess(_cmConfigCache);
		return;
	}
	$.ajax({
		url: '/api/cc/mgt/config/get',
		data: { srvName: srvName },
		dataType: 'json',
		success: function(data) {
			_cmConfigCache = data;
			_cmConfigCacheSrv = srvName;
			onSuccess(data);
		},
		error: onError
	});
}

/**
 * Fetch config data (cached per server) and open properties modal
 * @param initialTab  optional: 'alarms' to open on the Alarms tab (default: Info)
 * @param srvName     optional: server (default: the Counter Details server)
 */
var _cmPropsCmName  = null;  // CM shown in the Properties modal
var _cmPropsSrvName = null;  // ... and its server

function cmPropsOpen(cmName, initialTab, srvName) {
	srvName = srvName || _cmSrvName;
	if (!srvName) return;
	_cmPropsCmName  = cmName;
	_cmPropsSrvName = srvName;

	// If we already have it cached for this server, use it
	if (_cmConfigCache && _cmConfigCacheSrv === srvName) {
		_cmPropsRender(cmName, _cmConfigCache, initialTab);
		return;
	}

	// Show modal immediately with loading state
	$('#cm-props-title').html('<i class="fa fa-info-circle"></i> ' + cmName + ' — Properties');
	$('#cm-props-info-fields').html('<div class="text-center text-muted py-3"><i class="fa fa-spinner fa-spin"></i> Loading...</div>');
	$('#cm-props-info-sql').hide();
	$('#cm-props-options-content').html('');
	$('#cm-props-settings-content').html('');
	$('#cm-props-alarms-content').html('');
	$('#cm-props-modal').modal('show');

	_cmConfigFetch(srvName,
		function(data) { _cmPropsRender(cmName, data, initialTab); },
		function(xhr) {
			$('#cm-props-info-fields').html('<div class="text-danger">Failed to load configuration: ' + (xhr.statusText || 'Unknown error') + '</div>');
		}
	);
}

/** Render all 4 tabs of the properties modal */
function _cmPropsRender(cmName, configData, initialTab) {
	// Find the CM object in the config response
	var cmList = configData.cmList || configData.counters || configData;
	var cmObj = null;
	if (Array.isArray(cmList)) {
		for (var i = 0; i < cmList.length; i++) {
			if (cmList[i].cmName === cmName) { cmObj = cmList[i]; break; }
		}
	}

	if (!cmObj) {
		$('#cm-props-info-fields').html('<div class="text-warning">CM "' + cmName + '" not found in configuration.</div>');
		$('#cm-props-info-sql').hide();
		$('#cm-props-options-content').html('');
		$('#cm-props-settings-content').html('');
		$('#cm-props-alarms-content').html('');
		// Still show modal
		$('#cm-props-modal').modal('show');
		return;
	}

	var displayName = cmObj.displayName || cmName;
	$('#cm-props-title').html('<i class="fa fa-info-circle"></i> ' + displayName + ' — Properties');

	// --- INFO tab ---
	// Extract Postpone Time / Query Timeout from options array (if present)
	var postponeTimeVal = null;
	var postponeTimeDef = null;
	var queryTimeoutVal = null;
	var queryTimeoutDef = null;
	if (cmObj.options && Array.isArray(cmObj.options)) {
		cmObj.options.forEach(function(o) {
			if (o.name === 'Postpone Time') { postponeTimeVal = o.value; postponeTimeDef = o.defaultValue; }
			if (o.name === 'Query Timeout') { queryTimeoutVal = o.value; queryTimeoutDef = o.defaultValue; }
		});
	}
	var postponeTime = postponeTimeVal != null ? (postponeTimeVal + ' s (' + (String(postponeTimeVal) === String(postponeTimeDef) ? 'default' : 'modified') + ')') : '(not available)';
	var queryTimeout = queryTimeoutVal != null ? (queryTimeoutVal + ' s (' + (String(queryTimeoutVal) === String(queryTimeoutDef) ? 'default' : 'modified') + ')') : '(not available)';

	// Use 'divider' as a special marker for a visual separator row
	var needVerHtml = cmObj.needSrvVersion
		? (escHtml(cmObj.needSrvVersion) + (cmObj.srvVersion ? ' &nbsp;<span style="color:var(--cmp-muted);">(connected server: ' + escHtml(cmObj.srvVersion) + ')</span>' : ''))
		: '(any)';
	var infoFields = [
		{ label: 'CM Name',              value: cmObj.cmName },
		{ label: 'Display Name',         value: cmObj.displayName },
		{ label: 'Group',                value: cmObj.groupName },
		{ label: 'Is Enabled',           value: _cmPropsBool(cmObj.isCmEnabled), isHtml: true }
	];
	if (cmObj.isCmEnabled === false && cmObj.problemDesc) {
		infoFields.push({ label: 'Disabled Reason', value: _cmFormatProblemHtml(cmObj.problemDesc), isHtml: true });
	}
	if (cmObj.isPersistCountersEnabled !== undefined) {
		infoFields.push({
			label: 'Persist Counters',
			value: _cmPropsBool(cmObj.isPersistCountersEnabled) + (cmObj.isPaused ? '&nbsp;&nbsp;<span style="color:#d97706;font-weight:600;">(Paused)</span>' : ''),
			isHtml: true
		});
	}
	infoFields.push(
		{ label: 'Has System Alarms',    value: _cmPropsBool(cmObj.hasSystemAlarms) + (cmObj.hasSystemAlarms ? '&nbsp;&nbsp;(enabled: ' + _cmPropsBool(cmObj.isSystemAlarmsEnabled) + ')' : ''), isHtml: true },
		{ label: 'Has User Defined Alarms', value: _cmPropsBool(cmObj.hasUserDefinedAlarmInterrogator) + (cmObj.hasUserDefinedAlarmInterrogator ? '&nbsp;&nbsp;(enabled: ' + _cmPropsBool(cmObj.isUserDefinedAlarmsEnabled) + ')' : ''), isHtml: true },
		{ label: 'Postpone Time',        value: postponeTime },
		{ label: 'Query Timeout',        value: queryTimeout },
		'divider',
		{ label: 'Primary Key',          value: _cmPropsArr(cmObj.pkCols) },
		{ label: 'Diff Columns',         value: _cmPropsArr(cmObj.diffCols) },
		{ label: 'Pct Columns',          value: _cmPropsArr(cmObj.pctCols) },
		'divider',
		{ label: 'Need Server Config',   value: _cmPropsArr(cmObj.needSrvConfig) },
		{ label: 'Need Server Roles',    value: _cmPropsArr(cmObj.needSrvRoles) },
		{ label: 'Need Server Version',  value: needVerHtml, isHtml: true },
		{ label: 'Depends On CM',        value: _cmPropsArr(cmObj.dependsOnCm) },
		{ label: 'Init SQL',             value: cmObj.sqlInit || '(none)' },
		{ label: 'Close SQL',            value: cmObj.sqlClose || '(none)' }
	);
	// Host Monitor CM's: where and how the OS Command is executed (the command itself is shown below, instead of the SQL)
	if (cmObj.osCommand) {
		infoFields.push('divider');
		infoFields.push({ label: 'OS Host',         value: cmObj.osHost });
		infoFields.push({ label: 'OS Command Mode', value: cmObj.osCommandExecMode });
	}
	var html = '<table class="table table-sm table-borderless" style="font-size:0.92em;">';
	infoFields.forEach(function(f) {
		if (f === 'divider') {
			html += '<tr><td colspan="2" style="border-bottom:1px solid var(--cmp-sep);padding:2px 0;"></td></tr>';
			return;
		}
		var val = f.value || '(none)';
		var valHtml = f.isHtml ? val : escHtml(val);
		html += '<tr><td style="width:180px;font-weight:600;white-space:nowrap;color:var(--cmp-label);">' + f.label + '</td>'
		      + '<td style="word-break:break-all;">' + valHtml + '</td></tr>';
	});
	html += '</table>';
	$('#cm-props-info-fields').html(html);

	// SQL (or for Host Monitor CM's: the OS Command)
	var sql = cmObj.sqlRefresh || '';
	if (sql) {
		$('#cm-props-sql-label').text('Get Counter SQL:');
		$('#cm-props-sql').attr('class', 'language-sql').css('white-space', '').text(sql);
		$('#cm-props-info-sql').show();
		if (typeof Prism !== 'undefined') Prism.highlightElement($('#cm-props-sql')[0]);
	} else if (cmObj.osCommand) {
		$('#cm-props-sql-label').text('OS Command:');
		$('#cm-props-sql').attr('class', 'language-none').css('white-space', 'pre-wrap').text(cmObj.osCommand);
		$('#cm-props-info-sql').show();
	} else {
		$('#cm-props-info-sql').hide();
	}

	// --- OPTIONS tab ---
	$('#cm-props-options-content').html(_cmPropsSettingsTable(cmObj.options, 'Collector Options'));

	// --- LOCAL SETTINGS tab ---
	$('#cm-props-settings-content').html(_cmPropsSettingsTable(cmObj.settings, 'Local Settings'));

	// --- ALARMS tab ---
	$('#cm-props-alarms-content').html(_cmPropsAlarmsHtml(cmObj.alarmSettings));

	// Reset to Info tab (or the requested tab)
	if (initialTab === 'alarms')
		$('#cm-props-tabs a[href="#cm-props-alarms"]').tab('show');
	else
		$('#cm-props-tabs a:first').tab('show');

	// Show modal if not yet visible
	$('#cm-props-modal').modal('show');
}

/** Format an array or string value for display */
function _cmPropsArr(val) {
	if (!val) return '(none)';
	if (Array.isArray(val)) return val.length === 0 ? '(none)' : val.join(', ');
	return String(val);
}

/** Format a boolean for display — green Yes / red No */
function _cmPropsBool(val) {
	if (val === true)  return '<span style="color:#28a745;font-weight:600;">Yes</span>';
	if (val === false) return '<span style="color:#dc3545;font-weight:600;">No</span>';
	return '(unknown)';
}

/** Build an HTML table for Options or Local Settings arrays */
function _cmPropsSettingsTable(arr, title) {
	if (!arr || !arr.length) return '<div class="text-muted py-2">No ' + title.toLowerCase() + ' available.</div>';

	var html = '<table class="table table-sm table-striped table-hover" style="font-size:0.88em;">'
		+ '<thead><tr>'
		+ '<th>Name</th>'
		+ '<th>Value</th>'
		+ '<th>Default</th>'
		+ '<th style="width:50px;text-align:center;">Changed</th>'
		+ '<th>Property</th>'
		+ '<th>Description</th>'
		+ '</tr></thead><tbody>';

	arr.forEach(function(s) {
		var changed = s.isDefaultValue === false;
		var changedIcon = changed ? '<span style="color:#dc3545;" title="Non-default value">●</span>' : '<span style="color:var(--cmp-dash);">–</span>';
		var valStyle = changed ? 'font-weight:600;color:var(--cmp-changed);' : '';
		html += '<tr>'
			+ '<td style="white-space:nowrap;">' + escHtml(s.name || '') + '</td>'
			+ '<td style="' + valStyle + '">' + renderCell(s.value) + '</td>'
			+ '<td style="color:var(--cmp-muted);">' + renderCell(s.defaultValue) + '</td>'
			+ '<td style="text-align:center;">' + changedIcon + '</td>'
			+ '<td style="color:var(--cmp-faint);font-size:0.88em;font-family:monospace;word-break:break-all;">' + escHtml(s.property || '') + '</td>'
			+ '<td style="color:var(--cmp-desc);font-size:0.92em;">' + escHtml(s.description || '') + '</td>'
			+ '</tr>';
	});

	html += '</tbody></table>';
	return html;
}

/** Build HTML for the Alarms tab (preChecks + alarm list with expandable parameters) */
function _cmPropsAlarmsHtml(alarmSettings) {
	if (!alarmSettings) return '<div class="text-muted py-2">No alarm settings available.</div>';

	var html = '';

	// Pre-checks
	if (alarmSettings.preChecks && alarmSettings.preChecks.length) {
		html += '<b>Pre Checks</b> <span style="color:var(--cmp-muted);font-size:0.88em;">(checked before applying alarm thresholds)</span>';
		html += _cmPropsSettingsTable(alarmSettings.preChecks, 'Pre Checks');
	}

	// Alarms
	var alarms = alarmSettings.alarms;
	if (!alarms || !alarms.length) {
		html += '<div class="text-muted py-2">No alarms defined.</div>';
		return html;
	}

	html += '<b>Alarms</b> <span style="color:var(--cmp-muted);font-size:0.88em;">(click an alarm to see its parameters)</span>';
	html += '<div class="list-group mt-1" style="font-size:0.88em;">';

	alarms.forEach(function(alarm, idx) {
		var alarmId = 'cm-props-alarm-' + idx;
		html += '<div class="list-group-item list-group-item-action" style="cursor:pointer;padding:6px 12px;" '
			+ 'onclick="$(\'#' + alarmId + '\').toggle();">'
			+ '<div style="display:flex;justify-content:space-between;align-items:center;">'
			+ '<span><i class="fa fa-bell" style="color:#ffc107;margin-right:6px;"></i><b>' + escHtml(alarm.name || '') + '</b></span>'
			+ '<span style="white-space:nowrap;">'
			+ '<button type="button" class="btn btn-sm btn-outline-secondary" style="font-size:0.85em;padding:0 8px;margin-right:10px;" title="Change this alarm"'
			+ ' data-alarm="' + escHtml(alarm.name || '') + '" onclick="event.stopPropagation(); cmPropsAlarmEdit(this.getAttribute(\'data-alarm\'));">Edit...</button>'
			+ '<i class="fa fa-chevron-down" style="color:var(--cmp-faint);font-size:0.8em;"></i>'
			+ '</span>'
			+ '</div>';
		if (alarm.description) {
			html += '<div style="color:var(--cmp-desc);font-size:0.9em;margin-top:2px;">' + escHtml(alarm.description) + '</div>';
		}
		html += '</div>';

		// Expandable parameters section
		html += '<div id="' + alarmId + '" style="display:none;padding:4px 12px 8px;border:1px solid var(--cmp-box-border);border-top:none;background:var(--cmp-box-bg);">';
		if (alarm.parameters && alarm.parameters.length) {
			html += '<table class="table table-sm table-striped mb-0" style="font-size:0.88em;">'
				+ '<thead><tr><th>Name</th><th>Value</th><th>Default</th><th style="width:50px;text-align:center;">Changed</th><th>Property</th><th>Description</th></tr></thead><tbody>';
			alarm.parameters.forEach(function(p) {
				var changed = p.isDefaultValue === false;
				var changedIcon = changed ? '<span style="color:#dc3545;">●</span>' : '<span style="color:var(--cmp-dash);">–</span>';
				var valStyle = changed ? 'font-weight:600;color:var(--cmp-changed);' : '';
				html += '<tr>'
					+ '<td style="white-space:nowrap;">' + escHtml(p.name || '') + '</td>'
					+ '<td style="' + valStyle + '">' + renderCell(p.value) + '</td>'
					+ '<td style="color:var(--cmp-muted);">' + renderCell(p.defaultValue) + '</td>'
					+ '<td style="text-align:center;">' + changedIcon + '</td>'
					+ '<td style="color:var(--cmp-faint);font-size:0.88em;font-family:monospace;word-break:break-all;">' + escHtml(p.property || '') + '</td>'
					+ '<td style="color:var(--cmp-desc);font-size:0.92em;">' + escHtml(p.description || '') + '</td>'
					+ '</tr>';
			});
			html += '</tbody></table>';
		} else {
			html += '<div class="text-muted" style="font-size:0.88em;">No parameters for this alarm.</div>';
		}
		html += '</div>';
	});

	html += '</div>';
	return html;
}


//-----------------------------------------------------------
// ALARM OVERVIEW (all alarms in all CMs) — rows from dbxAlarmOverviewFlatten() in dbxAlarmOverview.js
//-----------------------------------------------------------

var _cmAlarmOverviewRows = [];
var _cmAlarmOverviewFiltered = [];  // rows currently shown (after search/filters)
var _cmAlarmOverviewSrv  = null;  // server currently shown in the modal

/** Servers on this graph page: the URL's server list (_serverList in dbxcentral.graph.js) + the Counter Details server */
function _cmAlarmOverviewServers() {
	var list = (typeof _serverList !== 'undefined' && Array.isArray(_serverList)) ? _serverList.slice() : [];
	if (_cmSrvName && list.indexOf(_cmSrvName) === -1)
		list.unshift(_cmSrvName);
	return list.filter(function(s) { return s; });
}

/**
 * Open the "All Alarms" modal (from Counter Details or the Active Alarms panel).
 * @param forceRefresh  true drops the cached config first
 * @param srvName       optional: default is the server already shown, then the Counter Details server, then the first server on the page
 */
function cmAlarmOverviewOpen(forceRefresh, srvName) {
	var servers = _cmAlarmOverviewServers();
	srvName = srvName
		|| (servers.indexOf(_cmAlarmOverviewSrv) !== -1 ? _cmAlarmOverviewSrv : null)
		|| _cmSrvName
		|| servers[0];
	if (!srvName) return;
	_cmAlarmOverviewSrv = srvName;

	if (forceRefresh) {
		_cmConfigCache = null;
		_cmConfigCacheSrv = null;
	}

	// Several servers on this page: let the user pick one
	var $sel = $('#cm-alarm-overview-srv-select');
	if (servers.length > 1) {
		$sel.html(servers.map(function(s) { return '<option value="' + escHtml(s) + '">' + escHtml(s) + '</option>'; }).join('')).val(srvName).show();
		$('#cm-alarm-overview-srv').hide();
	} else {
		$sel.hide();
		$('#cm-alarm-overview-srv').text(srvName).show();
	}

	$('#cm-alarm-overview-content').html('<div class="text-center text-muted py-3"><i class="fa fa-spinner fa-spin"></i> Loading...</div>');
	$('#cm-alarm-overview-count').text('');
	// Follow the page colour scheme (graph.html: dbxTheme.js -> _colorSchema); Bootstrap 5.3 does the modal, table and inputs
	$('#cm-alarm-overview-modal').attr('data-bs-theme', (typeof _colorSchema !== 'undefined' && _colorSchema === 'dark') ? 'dark' : 'light');
	$('#cm-alarm-overview-modal').modal('show');

	_cmConfigFetch(srvName,
		function(data) {
			_cmAlarmOverviewRows = dbxAlarmOverviewFlatten(data.cmList || []);
			cmAlarmOverviewRender();
		},
		function(xhr) {
			$('#cm-alarm-overview-content').html('<div class="text-danger">Failed to load configuration: ' + escHtml(xhr.statusText || 'Unknown error') + '</div>');
		}
	);
}

/** Hover text for the "mod" badge: each parameter that differs from its default, and where the value comes from */
function _cmAlarmOverviewModTitle(r) {
	var srcLabel = { server: 'Server config', shared: 'Shared config', temp: 'Temporary', user: 'User config', system: 'System config', 'default': 'Default' };
	var lines = (r.parameters || []).filter(function(p) { return p.isDefaultValue === false; }).map(function(p) {
		var n = String(p.name || '');
		if (n.indexOf(r.name + ' ') === 0) n = n.substring(r.name.length + 1);
		var v = (p.value === '' || p.value === null || p.value === undefined) ? '(empty)' : p.value;
		var d = (p.defaultValue === '' || p.defaultValue === null || p.defaultValue === undefined) ? '(empty)' : p.defaultValue;
		// 'source' is sent by collectors from 2026-09-28 (NoGuiConfigGetServlet), older ones do not
		var src = p.source ? '  [' + (srcLabel[p.source] || p.source) + (p.sourceInMemoryOnly ? ', in memory only' : '') + ']' : '';
		return '• ' + n + ' = ' + v + '  (default: ' + d + ')' + src;
	});
	return 'Differs from the default:\n' + lines.join('\n');
}

/** Styles for the All Alarms table (injected once; same "modified" look as the Collector Configuration page) */
function _cmAlarmOverviewInjectCss() {
	if (document.getElementById('cm-ao-css')) return;
	var css = [
		'.cm-ao-table { font-size:0.88em; width:100%; }',
		'.cm-ao-table thead { position:sticky; top:0; z-index:1; }',
		'.cm-ao-table thead th { background:var(--bs-body-bg); white-space:nowrap; }',
		'.cm-ao-table td { white-space:nowrap; vertical-align:middle; }',
		/* the one flexible column: max-width:0 + width:100% makes it take the rest of the width, then cut with "..." */
		'.cm-ao-table td.cm-ao-desc { max-width:0; width:100%; overflow:hidden; text-overflow:ellipsis; color:#666; font-size:0.92em; }',
		/* capped columns (long alarm names / regex values): "..." + full text on hover, so Description keeps some room */
		'.cm-ao-table td.cm-ao-val  { max-width:170px; overflow:hidden; text-overflow:ellipsis; }',
		'.cm-ao-table td.cm-ao-name { max-width:270px; overflow:hidden; text-overflow:ellipsis; }',
		'.cm-ao-table td.cm-ao-cm   { max-width:170px; overflow:hidden; text-overflow:ellipsis; }',
		'.cm-ao-table td.cm-ao-val-mod { font-weight:600; color:#3b5bdb; }',
		'.cm-ao-table .cm-ao-edit { width:1%; }',
		/* modified alarm: tinted row + left edge (Bootstrap 5.3 cells paint their own background -> set it on the cells) */
		'.cm-ao-table tr.cm-ao-mod > td { background-color:#f3f6ff; }',
		'.cm-ao-table tr.cm-ao-mod > td:first-child { box-shadow:inset 3px 0 0 #748ffc; }',
		'.cm-ao-table tr.cm-ao-mod:hover > td { background-color:#e9eefe; }',
		'.cm-ao-mod-bdg { font-size:0.8em; font-weight:400; background:#edf2ff; color:#3b5bdb; border-radius:9px; padding:0 7px; margin-right:6px; cursor:help; }',
		/* dark (modal has data-bs-theme="dark", see cmAlarmOverviewOpen) */
		'[data-bs-theme="dark"] .cm-ao-table td.cm-ao-desc { color:#adb5bd; }',
		'[data-bs-theme="dark"] .cm-ao-table td.cm-ao-val-mod { color:#91a7ff; }',
		'[data-bs-theme="dark"] .cm-ao-table tr.cm-ao-mod > td { background-color:#1f2940; }',
		'[data-bs-theme="dark"] .cm-ao-table tr.cm-ao-mod:hover > td { background-color:#27345a; }',
		'[data-bs-theme="dark"] .cm-ao-mod-bdg { background:#2b3a67; color:#bac8ff; }',
		'[data-bs-theme="dark"] .cm-ao-yes { color:#4cd07d !important; }',
		'[data-bs-theme="dark"] .cm-ao-no  { color:#ff6b6b !important; }'
	].join('\n');
	var st = document.createElement('style');
	st.id = 'cm-ao-css';
	st.textContent = css;
	document.head.appendChild(st);
}

/** (Re)render the table, applying the search box and checkboxes */
function cmAlarmOverviewRender() {
	var rows = dbxAlarmOverviewFilter(_cmAlarmOverviewRows, {
		search        : $('#cm-alarm-overview-search').val(),
		onlyEffective : $('#cm-alarm-overview-only-effective').is(':checked'),
		onlyModified  : $('#cm-alarm-overview-only-modified' ).is(':checked')
	});
	$('#cm-alarm-overview-count').text(rows.length + ' of ' + _cmAlarmOverviewRows.length + ' alarms');
	_cmAlarmOverviewFiltered = rows;

	if (!rows.length) {
		$('#cm-alarm-overview-content').html('<div class="text-muted py-2">No alarms match.</div>');
		return;
	}

	_cmAlarmOverviewInjectCss();

	// Layout: every column is one line (nowrap); Description takes whatever width is left and is cut with "..."
	// (full text on hover) - so the edit icons (first column) are always visible and a row stays one line high
	var html = '<table class="table table-sm table-hover cm-ao-table">'
		+ '<thead><tr>'
		+ '<th class="cm-ao-edit"></th>'
		+ '<th>Counter</th>'
		+ '<th>Alarm</th>'
		+ '<th style="text-align:center;" title="Counter enabled, its System Alarms enabled, and the Alarm enabled">Effective</th>'
		+ '<th>Value</th>'
		+ '<th>Default</th>'
		+ '<th>Time Range</th>'
		+ '<th class="cm-ao-desc">Description</th>'
		+ '</tr></thead><tbody>';

	rows.forEach(function(r) {
		var effective = r.isEffective
			? '<span class="cm-ao-yes" style="color:#28a745;font-weight:600;">Yes</span>'
			: '<span class="cm-ao-no" style="color:#dc3545;" title="Not evaluated:'
				+ (r.isCmEnabled           ? '' : ' Counter is disabled.')
				+ (r.isSystemAlarmsEnabled ? '' : ' Counter System Alarms are disabled.')
				+ (r.isAlarmEnabled        ? '' : ' Alarm is disabled.')
				+ '">No</span>';
		var editUrl  = '/config.html?srvName=' + encodeURIComponent(_cmAlarmOverviewSrv) + '&cm=' + encodeURIComponent(r.cmName) + '&alarm=' + encodeURIComponent(r.name);
		// before the name (not after): a long name is cut with "...", the badge must stay visible
		var modBadge = r.isModified
			? '<span class="cm-ao-mod-bdg" title="' + escHtml(_cmAlarmOverviewModTitle(r)) + '">mod ' + r.modifiedParamNames.length + '</span>'
			: '';

		html += '<tr' + (r.isModified ? ' class="cm-ao-mod"' : '') + '>'
			+ '<td class="cm-ao-edit">'
			+ '<a href="#" class="cm-alarm-overview-edit" data-cm="' + escHtml(r.cmName) + '" data-alarm="' + escHtml(r.name) + '" title="Change this alarm"><i class="fa fa-pencil"></i></a>'
			+ '&nbsp;&nbsp;<a href="' + editUrl + '" target="_blank" rel="noopener" title="Show in Collector Configuration (new tab)" style="color:#aaa;"><i class="fa fa-external-link"></i></a>'
			+ '</td>'
			+ '<td class="cm-ao-cm"><a href="#" class="cm-alarm-overview-cm" data-cm="' + escHtml(r.cmName) + '" title="' + escHtml(r.cmName) + (r.groupName ? ' (group: ' + escHtml(r.groupName) + ')' : '') + ' — show Properties">' + escHtml(r.displayName) + '</a></td>'
			+ '<td class="cm-ao-name" title="' + escHtml(r.name) + '">' + modBadge + '<b>' + escHtml(r.name) + '</b></td>'
			+ '<td style="text-align:center;">' + effective + '</td>'
			+ '<td class="cm-ao-val' + (r.isModified ? ' cm-ao-val-mod' : '') + '" title="' + escHtml(r.mainParamValue) + '">' + renderCell(r.mainParamValue) + '</td>'
			+ '<td class="cm-ao-val" style="color:#888;" title="' + escHtml(r.mainParamDefault) + '">' + renderCell(r.mainParamDefault) + '</td>'
			+ '<td title="' + escHtml(r.timeRangeDescription) + '">' + escHtml(r.timeRangeCron) + '</td>'
			+ '<td class="cm-ao-desc" title="' + escHtml(r.description) + '">' + escHtml(r.description) + '</td>'
			+ '</tr>';
	});

	html += '</tbody></table>';
	$('#cm-alarm-overview-content').html(html);
}

/** CM Properties modal: follow the page colour scheme (graph.html: dbxTheme.js -> _colorSchema).
 *  Bootstrap 5.3 does the modal/tabs/tables (data-bs-theme); the own inline colours use these --cmp-* variables. */
function _cmPropsInjectCss() {
	if (document.getElementById('cm-props-css')) return;
	var st = document.createElement('style');
	st.id = 'cm-props-css';
	st.textContent = [
		'#cm-props-modal { --cmp-label:#555; --cmp-muted:#888; --cmp-faint:#999; --cmp-desc:#666; --cmp-dash:#ccc; --cmp-sep:#dee2e6;'
		+ ' --cmp-changed:#0d6efd; --cmp-box-bg:#fafafa; --cmp-box-border:#eee; }',
		'#cm-props-modal[data-bs-theme="dark"] { --cmp-label:#adb5bd; --cmp-muted:#8f969d; --cmp-faint:#7f878f; --cmp-desc:#a3abb3; --cmp-dash:#495057; --cmp-sep:#495057;'
		+ ' --cmp-changed:#6ea8fe; --cmp-box-bg:#1c2025; --cmp-box-border:#343a40; }'
	].join(' ');
	document.head.appendChild(st);
}

$(function() {
	$('#cm-alarm-overview-search').on('input', cmAlarmOverviewRender);
	$('#cm-props-modal').on('show.bs.modal', function() {
		_cmPropsInjectCss();
		$(this).attr('data-bs-theme', (typeof _colorSchema !== 'undefined' && _colorSchema === 'dark') ? 'dark' : 'light');
	});
	$('#cm-alarm-overview-only-effective, #cm-alarm-overview-only-modified').on('change', cmAlarmOverviewRender);

	// Counter name: close this modal, then open the CM Properties modal on its Alarms tab (no stacked modals)
	$('#cm-alarm-overview-content').on('click', 'a.cm-alarm-overview-cm', function(e) {
		e.preventDefault();
		var cmName = $(this).data('cm');
		$('#cm-alarm-overview-modal').one('hidden.bs.modal', function() { cmPropsOpen(cmName, 'alarms', _cmAlarmOverviewSrv); }).modal('hide');
	});

	$('#cm-alarm-overview-srv-select').on('change', function() { cmAlarmOverviewOpen(false, $(this).val()); });

	// Pencil: edit the alarm (Previous/Next walks the rows currently shown)
	$('#cm-alarm-overview-content').on('click', 'a.cm-alarm-overview-edit', function(e) {
		e.preventDefault();
		var srvName = _cmAlarmOverviewSrv;
		DbxAlarmEditor.open({
			srvName    : srvName,
			cmName     : $(this).attr('data-cm'),
			alarmName  : $(this).attr('data-alarm'),
			configData : _cmConfigCacheSrv === srvName ? _cmConfigCache : null,
			list       : _cmAlarmOverviewFiltered.map(function(r) { return { cmName: r.cmName, name: r.name }; }),
			onSaved    : function(newConfig) {
				_cmConfigCache    = newConfig;
				_cmConfigCacheSrv = srvName;
				_cmAlarmOverviewRows = dbxAlarmOverviewFlatten(newConfig.cmList || []);
				cmAlarmOverviewRender();
			}
		});
	});
});

/** Properties modal -> Alarms tab -> "Edit..." */
function cmPropsAlarmEdit(alarmName) {
	var cmName = _cmPropsCmName, srvName = _cmPropsSrvName;
	if (!cmName || !srvName) return;
	DbxAlarmEditor.open({
		srvName    : srvName,
		cmName     : cmName,
		alarmName  : alarmName,
		configData : _cmConfigCacheSrv === srvName ? _cmConfigCache : null,
		onSaved    : function(newConfig) {
			_cmConfigCache    = newConfig;
			_cmConfigCacheSrv = srvName;
			$('#cm-props-alarms-content').html(_cmPropsAlarmsHtml((_cmPropsFindCm(newConfig, cmName) || {}).alarmSettings));
		}
	});
}

function _cmPropsFindCm(configData, cmName) {
	var cmList = (configData && configData.cmList) || [];
	for (var i = 0; i < cmList.length; i++)
		if (cmList[i].cmName === cmName) return cmList[i];
	return null;
}

/**
 * Open the Counter Details panel for a specific server (graph context menu), or switch server if it is already open.
 */
function cmDetailOpenForSrv(srvName)
{
	_cmGraphSrvName = srvName;
	if (!$('#cm-detail-panel').is(':visible'))
		cmDetailToggle();
	else if (_cmSrvName !== srvName)
		cmDetailLoadList(srvName, _cmTimestamp);
}

/**
 * Open the Counter Details panel, optionally navigating to a specific CM.
 * Called from graph.html when the openCounterDetails URL parameter is present.
 *   cmName = '1'      → just open the panel
 *   cmName = 'CmFoo'  → open the panel and navigate to that CM (and its parent group)
 */
function cmDetailOpenWithCm(cmName)
{
	if (cmName && cmName !== '1')
		_cmPendingOpenCm = cmName;
	if (!$('#cm-detail-panel').is(':visible'))
		cmDetailToggle();
}

//-----------------------------------------------------------
// ROW SELECTION, STICKY PK COLUMNS & TABLE CONTEXT MENU
//-----------------------------------------------------------

/**
 * Compact FNV-1a content signature for Append CM event rows (where no PK is declared
 * and rows are immutable once recorded).
 */
function _cmRowSignature(row)
{
	if (!row || !row.length) return '';
	var h = 2166136261;
	for (var i = 0; i < row.length; i++) {
		var v = row[i];
		var s = (v === null || v === undefined) ? '\u0000' : String(v);
		// Cap per-cell scan at 256 chars so large XML/SQL CLOBs hash in microseconds
		var len = Math.min(s.length, 256);
		for (var c = 0; c < len; c++) {
			h ^= s.charCodeAt(c);
			h = Math.imul(h, 16777619);
		}
		h ^= 1;
		h = Math.imul(h, 16777619);
	}
	return row.length + ':' + (h >>> 0).toString(36) + ':' + String(row[0] == null ? '' : row[0]).substring(0, 40);
}

/**
 * Find the visible row index (0..metas.length-1) matching a saved per-CM selection descriptor,
 * or -1 if the marked row is not present in the current view.
 */
function _cmFindSelectedRowIndex(sel, metas, hasPk, isSameSample, isAppend)
{
	if (!sel || !metas || !metas.length) return -1;

	// 1) CM with Primary Key: match on PK tuple (disambiguated by pkOccur when duplicate PKs exist)
	if (hasPk && sel.pkKey !== null && sel.pkKey !== undefined) {
		var wantOccur = sel.pkOccur || 0;
		var firstPkMatch = -1;
		for (var i = 0; i < metas.length; i++) {
			var m = metas[i];
			if (m && m.pkKey === sel.pkKey) {
				if (firstPkMatch < 0) firstPkMatch = i;
				if ((m.pkOccur || 0) === wantOccur) return i;
			}
		}
		return firstPkMatch;
	}

	// 2) CM without Primary Key:
	//    a) Within the exact same sample (sort / filter / hide-zero / number-format / Abs-Diff-Rate):
	//       match on logical modelRowIdx (original row index before filter & sort).
	if (isSameSample && typeof sel.modelRowIdx === 'number' && sel.modelRowIdx >= 0) {
		for (var j = 0; j < metas.length; j++) {
			if (metas[j] && metas[j].modelRowIdx === sel.modelRowIdx) return j;
		}
		return -1;
	}

	//    b) Append CM across live refreshes: event rows are immutable, match on content signature.
	if (isAppend && sel.rowSig) {
		for (var k = 0; k < metas.length; k++) {
			if (metas[k] && metas[k].rowSig === sel.rowSig) return k;
		}
		return -1;
	}

	//    c) Snapshot CM without PK across refreshes: match unique natural identifier (SPID/session_id/pid) if available.
	if (sel.naturalKey) {
		for (var n = 0; n < metas.length; n++) {
			if (metas[n] && metas[n].naturalKey === sel.naturalKey) return n;
		}
	}

	return -1;
}

/**
 * Measure rendered header widths of sticky PK / DisplayPK columns and set cumulative
 * --cm-stk-K offsets on the <table>. If a CM has many PK columns that would consume >45%
 * of a narrow table pane (e.g. Split.js charts open on the right), excess trailing sticky
 * columns are gracefully un-pinned while keeping at least the first DisplayPK column sticky.
 */
function _cmUpdateStickyColOffsets()
{
	var tblWrap = document.getElementById('cm-detail-table-wrap');
	var tblHost = document.getElementById('cm-detail-table');
	if (!tblHost) return;
	var tableEl = tblHost.querySelector('table');
	if (!tableEl) return;

	var thList = tableEl.querySelectorAll('thead th[data-stk-k]');
	if (!thList || !thList.length) return;

	var wrapW     = (tblWrap && tblWrap.clientWidth) ? tblWrap.clientWidth : 900;
	// Columns the user pinned (right-click -> "Pin columns up to here") may take more of the pane
	var userPinned = !!(_cmName && _cmColLayout(_cmName).pinUpTo);
	var maxTotalW = Math.max(160, Math.floor(wrapW * (userPinned ? 0.75 : 0.45)));

	// Reset sticky classes on all candidate columns first (in case pane grew wider again)
	var totalK = thList.length;
	for (var r = 0; r < totalK; r++) {
		var cellsR = tableEl.querySelectorAll('[data-stk-k="' + r + '"]');
		for (var cr = 0; cr < cellsR.length; cr++) {
			cellsR[cr].classList.add('cm-sticky-col');
			cellsR[cr].classList.remove('cm-sticky-col-last');
		}
	}

	var cumLeft    = 0;
	var lastKeptK  = -1;
	for (var k = 0; k < totalK; k++) {
		var th = tableEl.querySelector('thead th[data-stk-k="' + k + '"]');
		if (!th) continue;
		var w = th.getBoundingClientRect().width || th.offsetWidth || 0;
		if (k > 0 && (cumLeft + w) > maxTotalW) {
			// Too wide for current pane — un-stick k and all subsequent columns
			for (var u = k; u < totalK; u++) {
				var dropCells = tableEl.querySelectorAll('[data-stk-k="' + u + '"]');
				for (var dc = 0; dc < dropCells.length; dc++) {
					dropCells[dc].classList.remove('cm-sticky-col', 'cm-sticky-col-last');
				}
			}
			break;
		}
		tableEl.style.setProperty('--cm-stk-' + k, Math.round(cumLeft) + 'px');
		cumLeft   += w;
		lastKeptK  = k;
	}

	if (lastKeptK >= 0) {
		var lastCells = tableEl.querySelectorAll('[data-stk-k="' + lastKeptK + '"]');
		for (var lc = 0; lc < lastCells.length; lc++) {
			lastCells[lc].classList.add('cm-sticky-col-last');
		}
	}
}

/**
 * Mark row `ri` (and optional column `ci`) in the currently rendered Counter Details table,
 * updating per-CM selection state and DOM classes in place without re-rendering.
 */
function _cmSelectRowAt(ri, ci)
{
	var store = _cmDetailClickRows;
	if (!store || !_cmName || ri < 0 || ri >= store.rows.length) return;

	var meta = store.rowMetas ? store.rowMetas[ri] : null;
	if (store.isUnpivot) {
		_cmSelectedRowMap[_cmName] = {
			unpivotCol:  meta ? meta.unpivotCol : store.rows[ri][0],
			modelRowIdx: ri
		};
	} else if (meta) {
		_cmSelectedRowMap[_cmName] = {
			pkKey:       meta.pkKey,
			pkOccur:     meta.pkOccur || 0,
			modelRowIdx: meta.modelRowIdx,
			sampleKey:   store.sampleKey || '',
			rowSig:      meta.rowSig || null,
			naturalKey:  meta.naturalKey || null
		};
	}

	if (typeof ci === 'number' && ci >= 0 && ci < store.columns.length) {
		_cmSelectedColMap[_cmName] = store.columns[ci];
	}

	var $tbody = $('#cm-detail-table tbody');
	$tbody.find('tr.cm-row-selected').removeClass('cm-row-selected');
	$tbody.find('td.cm-cell-selected').removeClass('cm-cell-selected');

	var $tr = $tbody.find('tr[data-ri="' + ri + '"]');
	$tr.addClass('cm-row-selected');
	var selColName = _cmSelectedColMap[_cmName];
	var selCi = (typeof ci === 'number' && ci >= 0) ? ci : (selColName ? store.columns.indexOf(selColName) : -1);
	if (selCi >= 0) {
		$tr.find('td[data-ci="' + selCi + '"]').addClass('cm-cell-selected');
	}
}

function _cmClearRowSelection()
{
	if (_cmName) {
		delete _cmSelectedRowMap[_cmName];
		delete _cmSelectedColMap[_cmName];
	}
	$('#cm-detail-table tbody tr.cm-row-selected').removeClass('cm-row-selected');
	$('#cm-detail-table tbody td.cm-cell-selected').removeClass('cm-cell-selected');
}

function _cmStepSelectedRow(nextRi)
{
	var store = _cmDetailClickRows;
	if (!store || nextRi < 0 || nextRi >= store.rows.length) return;
	var curColName = _cmName ? _cmSelectedColMap[_cmName] : null;
	var ci = curColName ? store.columns.indexOf(curColName) : -1;
	_cmSelectRowAt(nextRi, ci);
	var trEl = document.querySelector('#cm-detail-table tbody tr[data-ri="' + nextRi + '"]');
	if (trEl && trEl.scrollIntoView) {
		trEl.scrollIntoView({ block: 'nearest' });
	}
}

/**
 * Open the Row Detail modal for visible row `ri` (always showing ALL original columns of the row,
 * even if some columns were hidden in the table view).
 */
function _cmOpenDetailForRow(ri)
{
	var store = _cmDetailClickRows;
	if (!store || ri < 0 || ri >= store.rows.length) return;

	if (store.isUnpivot) {
		cmDetailRowShowModal(store.columns, store.rows[ri], store.tooltips || []);
		$('#dbx-view-alarmView-objectName').text((_cmName || '') + ' \u2014 ' + (store.rows[ri][0] || ''));
		return;
	}

	var meta    = store.rowMetas ? store.rowMetas[ri] : null;
	var fullRow = (meta && meta.rawRow) ? meta.rawRow : store.rows[ri];
	var cols    = store.rawColumns  || store.columns;
	var tts     = store.rawTooltips || store.tooltips || [];
	cmDetailRowShowModal(cols, fullRow, tts);

	// Enrich modal subtitle with CM name + PK summary when available
	var subParts = [];
	if (_cmName) subParts.push(_cmName);
	if (meta && meta.pkKey) {
		subParts.push('[' + meta.pkKey.replace(/\u0000null/g, 'null').replace(/\u0001/g, ', ') + ']');
	}
	if (subParts.length) {
		$('#dbx-view-alarmView-objectName').text(' \u2014 ' + subParts.join(' '));
	}
}

/**
 * Attach single-click (mark row), double-click (Row Detail modal), and right-click (context menu)
 * handlers to the freshly rendered table in #cm-detail-table.
 */
function _cmBindTableInteractions(r)
{
	var $tbl = $('#cm-detail-table');
	$tbl.off('.cmRowUx');

	// Single-click on a body row: mark row (Ctrl/Cmd+click on an already-marked row unmarks it)
	$tbl.on('click.cmRowUx', 'tbody tr[data-ri]', function(e) {
		var ri = parseInt($(this).attr('data-ri'), 10);
		if (isNaN(ri) || !_cmDetailClickRows) return;
		var $td = $(e.target).closest('td[data-ci]');
		var ci  = $td.length ? parseInt($td.attr('data-ci'), 10) : -1;

		if ((e.ctrlKey || e.metaKey) && $(this).hasClass('cm-row-selected')) {
			_cmClearRowSelection();
			return;
		}
		_cmSelectRowAt(ri, isNaN(ci) ? -1 : ci);
	});

	// Double-click on a body row: open full Row Detail modal (previous single-click behaviour)
	$tbl.on('dblclick.cmRowUx', 'tbody tr[data-ri]', function(e) {
		var ri = parseInt($(this).attr('data-ri'), 10);
		if (isNaN(ri) || !_cmDetailClickRows) return;
		var $td = $(e.target).closest('td[data-ci]');
		var ci  = $td.length ? parseInt($td.attr('data-ci'), 10) : -1;
		// Clear accidental browser double-click word selection before opening modal
		try {
			var sel = window.getSelection ? window.getSelection() : null;
			if (sel && sel.removeAllRanges) sel.removeAllRanges();
		} catch(ex) {}
		_cmSelectRowAt(ri, isNaN(ci) ? -1 : ci);
		_cmOpenDetailForRow(ri);
	});

	// Header: drag the right edge (grip) = resize, drag the header = move the column, double-click the grip = fit to content
	$tbl.on('pointerdown.cmRowUx', 'table.cm-lay-table > thead th[data-ci]', function(e) {
		if (e.button !== 0) return;
		if ($(e.target).hasClass('cm-col-grip')) _cmColResizeStart(e, this);
		else                                     _cmColMoveStart(e, this);
	});
	$tbl.on('dblclick.cmRowUx', 'table.cm-lay-table > thead .cm-col-grip', function(e) {
		e.preventDefault();
		e.stopPropagation();
		var colName = _cmColNameOfHeader($(this).closest('th[data-ci]')[0]);
		if (colName) _cmColLayoutChange(function(lay) { delete lay.widths[colName]; });
	});

	// Right-click on body row or header cell: open Native-GUI-style table context menu
	$tbl.on('contextmenu.cmRowUx', 'tbody tr[data-ri], thead th[data-ci], tfoot tr', function(e) {
		if (!_cmDetailClickRows) return;
		e.preventDefault();
		e.stopPropagation();

		var $tr = $(this).closest('tbody tr[data-ri]');
		var ri  = $tr.length ? parseInt($tr.attr('data-ri'), 10) : -1;
		var $cell = $(e.target).closest('td[data-ci], th[data-ci]');
		var ci    = $cell.length ? parseInt($cell.attr('data-ci'), 10) : -1;

		if (ri >= 0) {
			_cmSelectRowAt(ri, isNaN(ci) ? -1 : ci);
		}
		_cmShowTableContextMenu(e.clientX, e.clientY, isNaN(ri) ? -1 : ri, isNaN(ci) ? -1 : ci);
	});
}

//-----------------------------------------------------------
// CLIPBOARD & COPY FORMATTERS (mirrors Swing TabularCntrPanel + SwingUtils.tableToString)
//-----------------------------------------------------------

function _cmCopyToClipboard(text, toastMsg)
{
	var str = (text === null || text === undefined) ? '' : String(text);
	var done = function(ok) {
		if (ok) _cmNavShowToast(toastMsg || 'Copied to clipboard');
		else    _cmNavShowToast('Clipboard copy failed');
	};

	if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function' && window.isSecureContext) {
		navigator.clipboard.writeText(str).then(function() { done(true); }, function() {
			done(_cmCopyExecCommandFallback(str));
		});
	} else {
		done(_cmCopyExecCommandFallback(str));
	}
}

function _cmCopyExecCommandFallback(str)
{
	var ta = document.createElement('textarea');
	ta.value = str;
	ta.setAttribute('readonly', '');
	ta.style.position = 'fixed';
	ta.style.top      = '-9999px';
	ta.style.left     = '-9999px';
	ta.style.opacity  = '0';
	document.body.appendChild(ta);
	ta.focus();
	ta.select();
	var ok = false;
	try { ok = document.execCommand('copy'); } catch(e) {}
	document.body.removeChild(ta);
	return ok;
}

/** Convert a cell value to clean plain text (stripping HTML fragments like Swing's stripHtml=true). */
function _cmCleanCellStr(v, nullToken)
{
	if (v === null || v === undefined) return (nullToken !== undefined) ? nullToken : '';
	var s = String(v);
	if (looksLikeHtml(s)) {
		s = stripHtml(s);
	}
	while (s.endsWith('\r') || s.endsWith('\n')) {
		s = s.substring(0, s.length - 1);
	}
	return s;
}

function _cmDelimCell(v, sep, nullToken)
{
	var s = _cmCleanCellStr(v, nullToken);
	if (sep === ',') {
		if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
			return '"' + s.replace(/"/g, '""') + '"';
		}
		return s;
	}
	// Tab-separated: replace embedded tabs/newlines so column alignment in spreadsheets stays intact
	return s.replace(/\t/g, '    ').replace(/\r?\n/g, ' ');
}

function _cmGetSampleMetaForCopy()
{
	var r    = (_cmDetailClickRows && _cmDetailClickRows.cmData) || _cmCurrentData || {};
	var info = _cmName ? cmDetailFindCmInfo(_cmName) : null;
	return {
		displayName: (info && info.displayName) || r.displayName || r.cmName || _cmName || '',
		cmName:      r.cmName || _cmName || '',
		srvName:     _cmSrvName || '',
		sampleTime:  r.cmSampleTime || r.resolvedTime || _cmTimestamp || '',
		sampleMs:    (r.cmSampleMs !== undefined && r.cmSampleMs !== null) ? String(r.cmSampleMs) : ''
	};
}

function _cmBuildCopyHeaderLines(sep)
{
	var m = _cmGetSampleMetaForCopy();
	return [
		'Collector Name'  + sep + m.displayName + (m.cmName && m.cmName !== m.displayName ? ' (' + m.cmName + ')' : ''),
		'',
		'ServerName'      + sep + m.srvName,
		'SampleTime'      + sep + m.sampleTime,
		'SampleIntervall' + sep + m.sampleMs,
		''
	].join('\n') + '\n';
}

/**
 * Format rows as Tab-separated or Comma-separated text (mirrors TabularCntrPanel.copyRow / copyTable formatType=1).
 * opts: { withColNames, copyHeaderInfo, copySamplePrefix }
 */
function _cmFormatDelimited(cols, rows, sep, opts)
{
	opts = opts || {};
	var m   = _cmGetSampleMetaForCopy();
	var out = '';

	if (opts.copyHeaderInfo) {
		out += _cmBuildCopyHeaderLines(sep);
	}

	var pfxCols = opts.copySamplePrefix ? ['ServerName', 'SampleTime', 'SampleIntervall'] : [];
	var pfxVals = opts.copySamplePrefix ? [m.srvName, m.sampleTime, m.sampleMs]            : [];
	var allCols = pfxCols.concat(cols);

	if (opts.withColNames) {
		out += allCols.map(function(c) { return _cmDelimCell(c, sep, ''); }).join(sep) + '\n';
	}

	rows.forEach(function(row) {
		var full = pfxVals.concat(row);
		out += full.map(function(v) { return _cmDelimCell(v, sep, ''); }).join(sep) + '\n';
	});

	return out.replace(/\n$/, '');
}

/**
 * Format rows as an aligned +---+---+ ASCII box table (mirrors SwingUtils.tableToString).
 * opts: { copyHeaderInfo, copySamplePrefix, printRowCount }
 */
function _cmFormatAsciiTable(cols, rows, isNumeric, opts)
{
	opts = opts || {};
	var m        = _cmGetSampleMetaForCopy();
	var pfxCols  = opts.copySamplePrefix ? ['ServerName', 'SampleTime', 'SampleIntervall'] : [];
	var pfxVals  = opts.copySamplePrefix ? [m.srvName, m.sampleTime, m.sampleMs]            : [];
	var pfxIsNum = opts.copySamplePrefix ? [false, false, true]                             : [];

	var head  = pfxCols.concat(cols);
	var isNum = pfxIsNum.concat(isNumeric || []);
	var colCnt = head.length;
	if (colCnt === 0) return '';

	var hasMultiLine = false;
	var grid = rows.map(function(row) {
		var full = pfxVals.concat(row);
		return full.map(function(v, ci) {
			if (v === null || v === undefined) return [''];
			var s;
			if (isNum[ci]) {
				var fmt = _cmFmtNum(v);
				s = fmt !== null ? fmt.replace(/\u00a0/g, ' ') : String(v);
			} else {
				s = _cmCleanCellStr(v, '').replace(/\t/g, '        ');
			}
			if (s.length > 20480) s = s.substring(0, 20480) + '... [truncated]';
			if (s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
				var lines = s.split(/\r?\n/).map(function(l) { return l.replace(/\s+$/, ''); });
				if (lines.length > 1) hasMultiLine = true;
				return lines;
			}
			return [s];
		});
	});

	var colW = head.map(function(h, ci) {
		var maxL = String(h).length;
		grid.forEach(function(rCells) {
			rCells[ci].forEach(function(line) {
				if (line.length > maxL) maxL = line.length;
			});
		});
		return maxL;
	});

	var sepLine = '+' + colW.map(function(w) { return '-'.repeat(w); }).join('+') + '+\n';
	var sb = '';
	if (opts.copyHeaderInfo) {
		sb += _cmBuildCopyHeaderLines(': ');
	}

	sb += sepLine;
	sb += '|' + head.map(function(h, ci) { return String(h).padEnd(colW[ci], ' '); }).join('|') + '|\n';
	sb += sepLine;

	grid.forEach(function(rCells, ri) {
		if (hasMultiLine && ri > 0) sb += sepLine;
		var maxLines = 1;
		rCells.forEach(function(lines) { if (lines.length > maxLines) maxLines = lines.length; });
		for (var li = 0; li < maxLines; li++) {
			sb += '|' + rCells.map(function(lines, ci) {
				var txt = li < lines.length ? lines[li] : '';
				return isNum[ci] ? txt.padStart(colW[ci], ' ') : txt.padEnd(colW[ci], ' ');
			}).join('|') + '|\n';
		}
	});

	sb += sepLine;
	if (opts.printRowCount !== false) {
		sb += '(' + rows.length + (rows.length === 1 ? ' row' : ' rows') + ' affected)';
	}
	return sb;
}

function _cmFormatMarkdownTable(cols, rows, isNumeric)
{
	if (!cols || !cols.length) return '';
	var escMd = function(s) { return String(s).replace(/\|/g, '\\|').replace(/\r?\n/g, ' '); };
	var out = '| ' + cols.map(escMd).join(' | ') + ' |\n';
	out += '| ' + cols.map(function(_, i) { return (isNumeric && isNumeric[i]) ? '---:' : ':---'; }).join(' | ') + ' |\n';
	rows.forEach(function(row) {
		out += '| ' + cols.map(function(_, i) {
			var v = row[i];
			if (v === null || v === undefined) return '';
			if (isNumeric && isNumeric[i]) {
				var fmt = _cmFmtNum(v);
				if (fmt !== null) return escMd(fmt.replace(/\u00a0/g, ' '));
			}
			return escMd(_cmCleanCellStr(v, ''));
		}).join(' | ') + ' |\n';
	});
	return out.replace(/\n$/, '');
}

function _cmCopyCell(ri, ci)
{
	var store = _cmDetailClickRows;
	if (!store || ri < 0 || ri >= store.rows.length || ci < 0 || ci >= store.columns.length) return;
	var raw = store.rows[ri][ci];
	var txt = (raw === null || raw === undefined) ? 'NULL' : _cmCleanCellStr(raw, 'NULL');
	_cmCopyToClipboard(txt, 'Copied cell (' + store.columns[ci] + ')');
}

function _cmCopyRow(ri, mode)
{
	var store = _cmDetailClickRows;
	if (!store || ri < 0 || ri >= store.rows.length) return;
	var cols  = store.columns;
	var row   = store.rows[ri];
	var isNum = store.isNumeric || [];
	var txt   = '';

	switch (mode) {
		case 'tab-hdr':    txt = _cmFormatDelimited(cols, [row], '\t', { withColNames: true }); break;
		case 'tab':        txt = _cmFormatDelimited(cols, [row], '\t', { withColNames: false }); break;
		case 'csv-hdr':    txt = _cmFormatDelimited(cols, [row], ',',  { withColNames: true }); break;
		case 'csv':        txt = _cmFormatDelimited(cols, [row], ',',  { withColNames: false }); break;
		case 'ascii-pfx':  txt = _cmFormatAsciiTable(cols, [row], isNum, { copyHeaderInfo: true,  copySamplePrefix: true }); break;
		case 'ascii-hdr':  txt = _cmFormatAsciiTable(cols, [row], isNum, { copyHeaderInfo: true,  copySamplePrefix: false }); break;
		case 'ascii':      txt = _cmFormatAsciiTable(cols, [row], isNum, { copyHeaderInfo: false, copySamplePrefix: false }); break;
		case 'kv':
			txt = cols.map(function(c, i) {
				var v = row[i];
				return c + ' = ' + (v === null || v === undefined ? 'NULL' : _cmCleanCellStr(v, 'NULL'));
			}).join('\n');
			break;
	}
	_cmCopyToClipboard(txt, 'Copied row to clipboard');
}

function _cmCopyTable(mode)
{
	var store = _cmDetailClickRows;
	if (!store) return;
	var cols    = store.columns;
	var allRows = (store.rows || []).concat(store.aggRows || []);
	var isNum   = store.isNumeric || [];
	var txt     = '';

	switch (mode) {
		case 'tab':       txt = _cmFormatDelimited(cols, allRows, '\t', { withColNames: true }); break;
		case 'tab-hdr':   txt = _cmFormatDelimited(cols, allRows, '\t', { withColNames: true, copyHeaderInfo: true }); break;
		case 'tab-pfx':   txt = _cmFormatDelimited(cols, allRows, '\t', { withColNames: true, copyHeaderInfo: true, copySamplePrefix: true }); break;
		case 'csv':       txt = _cmFormatDelimited(cols, allRows, ',',  { withColNames: true }); break;
		case 'csv-hdr':   txt = _cmFormatDelimited(cols, allRows, ',',  { withColNames: true, copyHeaderInfo: true }); break;
		case 'csv-pfx':   txt = _cmFormatDelimited(cols, allRows, ',',  { withColNames: true, copyHeaderInfo: true, copySamplePrefix: true }); break;
		case 'ascii':     txt = _cmFormatAsciiTable(cols, allRows, isNum, { copyHeaderInfo: false, copySamplePrefix: false }); break;
		case 'ascii-hdr': txt = _cmFormatAsciiTable(cols, allRows, isNum, { copyHeaderInfo: true,  copySamplePrefix: false }); break;
		case 'ascii-pfx': txt = _cmFormatAsciiTable(cols, allRows, isNum, { copyHeaderInfo: true,  copySamplePrefix: true }); break;
		case 'md':        txt = _cmFormatMarkdownTable(cols, allRows, isNum); break;
	}
	_cmCopyToClipboard(txt, 'Copied table (' + allRows.length + ' rows) to clipboard');
}

//-----------------------------------------------------------
// COLUMN LAYOUT: width, order, hidden and pinned columns, per CM
// Mirrors the Swing GTable header popup (GTable.createTableHeaderPopupMenu) and GTableHeaderPropertiesDialog.
// Kept in localStorage 'cmDetail-colLayout-<cmName>' = { widths:{col:px}, hidden:{col:true}, order:[col...], pinUpTo:col }
// Columns are kept by NAME (display indexes move when columns are hidden or moved).
//-----------------------------------------------------------

function _cmColLayout(cmName)
{
	if (!cmName) return { widths: {}, hidden: {}, order: [], pinUpTo: null };
	var lay = _cmColLayoutCache[cmName];
	if (lay) return lay;
	var s = null;
	try { s = JSON.parse(localStorage.getItem('cmDetail-colLayout-' + cmName) || 'null'); } catch(e) {}
	lay = {
		widths:  (s && s.widths && typeof s.widths === 'object') ? s.widths : {},
		hidden:  (s && s.hidden && typeof s.hidden === 'object') ? s.hidden : {},
		order:   (s && Array.isArray(s.order)) ? s.order : [],
		pinUpTo: (s && s.pinUpTo) ? s.pinUpTo : null
	};
	_cmColLayoutCache[cmName] = lay;
	return lay;
}

function _cmColLayoutIsEmpty(lay)
{
	return !Object.keys(lay.widths).length && !Object.keys(lay.hidden).length && !lay.order.length && !lay.pinUpTo;
}

function _cmColLayoutSave(cmName)
{
	var lay = _cmColLayoutCache[cmName];
	if (!cmName || !lay) return;
	var key = 'cmDetail-colLayout-' + cmName;
	try {
		if (_cmColLayoutIsEmpty(lay)) localStorage.removeItem(key);
		else                          localStorage.setItem(key, JSON.stringify(lay));
	} catch(e) {}
}

/** All column indexes of 'baseCols' in the user's order (hidden ones included). Columns not in the saved order go last. */
function _cmColLayoutFullOrder(baseCols, lay)
{
	var all = baseCols.map(function(c, i) { return i; });
	if (!lay || !lay.order.length) return all;
	var pos = {};
	lay.order.forEach(function(c, k) { pos[c] = k; });
	var known = [], unknown = [];
	all.forEach(function(i) { (pos[baseCols[i]] !== undefined ? known : unknown).push(i); });
	known.sort(function(a, b) { return pos[baseCols[a]] - pos[baseCols[b]]; });
	return known.concat(unknown);
}

/** Visible column indexes of 'baseCols' in display order, or null when that is simply all columns in their original order */
function _cmColLayoutVisibleIdxs(baseCols, lay)
{
	if (!lay || (!lay.order.length && !Object.keys(lay.hidden).length)) return null;
	var full = _cmColLayoutFullOrder(baseCols, lay);
	var vis  = full.filter(function(i) { return !lay.hidden[baseCols[i]]; });
	if (vis.length === 0) vis = full; // never hide 100% of the columns
	var identity = vis.length === baseCols.length && vis.every(function(v, k) { return v === k; });
	return identity ? null : vis;
}

/**
 * Change the layout of a CM, save it and re-render. The sorted column follows by name
 * (hiding/moving an earlier column must not move the sort onto another column).
 * 'cmName' defaults to the CM on screen; for another CM the change is only saved.
 */
function _cmColLayoutChange(mutate, cmName)
{
	cmName = cmName || _cmName;
	if (!cmName) return;
	var lay = _cmColLayout(cmName);
	var onScreen = (cmName === _cmName && _cmCurrentData && !_cmCurrentData._unpivot);
	var sortedColName = (onScreen && _cmDetailClickRows && _cmSort.col >= 0) ? _cmDetailClickRows.columns[_cmSort.col] : null;

	mutate(lay);
	_cmColLayoutSave(cmName);
	if (!onScreen) return;

	if (sortedColName) {
		var baseCols = _cmCurrentData.columns || [];
		var vis      = _cmColLayoutVisibleIdxs(baseCols, lay);
		var dispCols = vis ? vis.map(function(i) { return baseCols[i]; }) : baseCols;
		var newIdx   = dispCols.indexOf(sortedColName);
		_cmSort = newIdx >= 0 ? { col: newIdx, stage: _cmSort.stage } : { col: -1, stage: 0 };
		_cmSortMap[cmName] = { col: _cmSort.col, stage: _cmSort.stage };
		try {
			if (_cmSort.col >= 0) localStorage.setItem('cmDetail-sort-' + cmName, JSON.stringify(_cmSortMap[cmName]));
			else                  localStorage.removeItem('cmDetail-sort-' + cmName);
		} catch(e) {}
	}
	$('[data-bs-toggle="tooltip"]').tooltip('hide');
	cmDetailRenderFiltered(_cmCurrentData, _cmFilter);
}

/**
 * The user's column widths as ONE generated <style> (no inline style on every cell, cheap to change while dragging).
 * Scoped to the normal (not unpivot) table: 'table.cm-lay-table'.
 */
function _cmApplyColWidthCss(dispCols, lay)
{
	var st = document.getElementById('cm-col-width-css');
	if (!st) {
		st = document.createElement('style');
		st.id = 'cm-col-width-css';
		document.head.appendChild(st);
	}
	var css = '';
	(dispCols || []).forEach(function(c, i) {
		var w = lay && lay.widths[c];
		if (!w) return;
		css += '#cm-detail-table table.cm-lay-table th[data-ci="' + i + '"], #cm-detail-table table.cm-lay-table td[data-ci="' + i + '"]'
			+ ' { width:' + w + 'px; min-width:' + w + 'px; max-width:' + w + 'px; overflow:hidden; text-overflow:ellipsis; }\n';
	});
	if (st.textContent !== css) st.textContent = css;
}

function _cmColNameOfHeader(th)
{
	var store = _cmDetailClickRows;
	if (!th || !store || store.isUnpivot) return null;
	var ci = parseInt(th.getAttribute('data-ci'), 10);
	return (ci >= 0 && ci < store.columns.length) ? store.columns[ci] : null;
}

/** Drag the grip at the right edge of a header: live width (min 30px), saved on release */
function _cmColResizeStart(e, th)
{
	e.preventDefault();
	e.stopPropagation();
	var colName = _cmColNameOfHeader(th);
	var cmName  = _cmName;
	var store   = _cmDetailClickRows;
	if (!colName || !cmName) return;

	var lay    = _cmColLayout(cmName);
	var grip   = e.target;
	var startX = e.clientX;
	var startW = th.getBoundingClientRect().width;
	var moved  = false;
	_cmColSuppressClickUntil = Infinity;
	grip.classList.add('cm-active');
	$(th).tooltip('hide');
	document.body.style.userSelect = 'none';
	document.body.style.cursor     = 'col-resize';

	var onMove = function(ev) {
		var w = Math.max(30, Math.round(startW + ev.clientX - startX));
		if (!moved && Math.abs(ev.clientX - startX) < 2) return;
		moved = true;
		lay.widths[colName] = w;
		_cmApplyColWidthCss(store.columns, lay);
		_cmUpdateStickyColOffsets();
	};
	var onUp = function() {
		document.removeEventListener('pointermove',   onMove);
		document.removeEventListener('pointerup',     onUp);
		document.removeEventListener('pointercancel', onUp);
		grip.classList.remove('cm-active');
		document.body.style.userSelect = '';
		document.body.style.cursor     = '';
		_cmColSuppressClickUntil = Date.now() + 300;
		if (!moved) return;
		_cmColLayoutSave(cmName);
		// Cells cut by the char limit (truncLimit) need a re-render to show their full text in the new width
		if (store === _cmDetailClickRows && store.truncCols && store.truncCols[colName] && _cmCurrentData)
			cmDetailRenderFiltered(_cmCurrentData, _cmFilter);
		else
			_cmUpdateStickyColOffsets();
	};
	document.addEventListener('pointermove',   onMove);
	document.addEventListener('pointerup',     onUp);
	document.addEventListener('pointercancel', onUp);
}

/** Drag a header sideways (more than 6px) to move the column; a short press is still a normal sort click */
function _cmColMoveStart(e, th)
{
	var colName = _cmColNameOfHeader(th);
	var cmName  = _cmName;
	var store   = _cmDetailClickRows;
	if (!colName || !cmName) return;

	var wrap     = document.getElementById('cm-detail-table-wrap');
	var startX   = e.clientX;
	var dragging = false;
	var marker   = null;
	var dropAt   = -1;     // display index to drop before (store.columns.length = at the end)
	var lastX    = startX;
	var scrollTimer = null;

	var ths = function() { return Array.prototype.slice.call(th.parentNode.querySelectorAll('th[data-ci]')); };
	var placeMarker = function() {
		var list = ths();
		if (!list.length || !th.isConnected) return;
		dropAt = list.length;
		for (var k = 0; k < list.length; k++) {
			var rc = list[k].getBoundingClientRect();
			if (lastX < rc.left + rc.width / 2) { dropAt = k; break; }
		}
		var edgeRc = dropAt < list.length ? list[dropAt].getBoundingClientRect() : list[list.length - 1].getBoundingClientRect();
		var x      = dropAt < list.length ? edgeRc.left : edgeRc.right;
		var wrapRc = wrap ? wrap.getBoundingClientRect() : { left: 0, right: window.innerWidth, bottom: window.innerHeight };
		x = Math.max(wrapRc.left, Math.min(wrapRc.right - 2, x));
		var top = th.getBoundingClientRect().top;
		marker.style.left   = x + 'px';
		marker.style.top    = top + 'px';
		marker.style.height = Math.max(20, wrapRc.bottom - top) + 'px';
	};
	// Scroll the table sideways while the pointer is near the left/right edge of the pane
	var autoScroll = function() {
		if (!wrap) return;
		var rc = wrap.getBoundingClientRect();
		var dx = lastX > rc.right - 40 ? 25 : lastX < rc.left + 40 ? -25 : 0;
		if (dx) { wrap.scrollLeft += dx; placeMarker(); }
	};

	var onMove = function(ev) {
		lastX = ev.clientX;
		if (!dragging) {
			if (Math.abs(ev.clientX - startX) < 6) return;
			dragging = true;
			_cmColSuppressClickUntil = Infinity;
			$('[data-bs-toggle="tooltip"]').tooltip('hide');
			th.classList.add('cm-col-dragging');
			document.body.style.userSelect = 'none';
			document.body.style.cursor     = 'grabbing';
			marker = document.createElement('div');
			marker.className = 'cm-col-drop-marker';
			document.body.appendChild(marker);
			scrollTimer = setInterval(autoScroll, 60);
		}
		placeMarker();
	};
	var onUp = function() {
		document.removeEventListener('pointermove',   onMove);
		document.removeEventListener('pointerup',     onUp);
		document.removeEventListener('pointercancel', onUp);
		if (!dragging) return;
		clearInterval(scrollTimer);
		if (marker && marker.parentNode) marker.parentNode.removeChild(marker);
		th.classList.remove('cm-col-dragging');
		document.body.style.userSelect = '';
		document.body.style.cursor     = '';
		_cmColSuppressClickUntil = Date.now() + 300;

		// The table was re-rendered meanwhile (live refresh / other CM): skip the move
		if (store !== _cmDetailClickRows || cmName !== _cmName || !th.isConnected) return;
		var fromIdx = store.columns.indexOf(colName);
		if (dropAt < 0 || dropAt === fromIdx || dropAt === fromIdx + 1) return;
		var beforeName = dropAt < store.columns.length ? store.columns[dropAt] : null;
		_cmColMoveColumn(colName, beforeName);
	};
	document.addEventListener('pointermove',   onMove);
	document.addEventListener('pointerup',     onUp);
	document.addEventListener('pointercancel', onUp);
}

/** Move column 'colName' to just before 'beforeName' (null = last), in the full order (hidden columns included) */
function _cmColMoveColumn(colName, beforeName)
{
	if (!_cmCurrentData) return;
	var baseCols = _cmCurrentData.columns || [];
	_cmColLayoutChange(function(lay) {
		var names = _cmColLayoutFullOrder(baseCols, lay).map(function(i) { return baseCols[i]; });
		names.splice(names.indexOf(colName), 1);
		var at = beforeName ? names.indexOf(beforeName) : -1;
		if (at < 0) names.push(colName); else names.splice(at, 0, colName);
		lay.order = names;
	});
}

/**
 * "Reset all Counter Details settings...": clears every Counter Details key in localStorage (column layouts, sort,
 * Abs/Diff/Rate, show-all, hide-unchanged, chart modes, divider/scroll positions...) and reloads the page.
 * Kept: panel open + last viewed group/CM, so the reload comes back to the same CM. (Everything: Tools -> Reset Browser Settings)
 */
function _cmResetAllSettings()
{
	var keep = { 'cmDetail-panelOpen': 1, 'cmDetail-lastGroup': 1, 'cmDetail-lastCm': 1, 'cmDetail-lastCmPerGroup': 1 };
	var keys = [];
	try {
		for (var i = 0; i < localStorage.length; i++) {
			var k = localStorage.key(i);
			// plain 'cmDetail-*' / 'cmChart-*', or with the screen-size prefix ('1920x1080_cmDetail-scroll-...')
			if (!keep[k] && /^(\d+x\d+_)?(cmDetail-|cmChart-)/.test(k)) keys.push(k);
		}
	} catch(e) {}
	if (keys.length === 0) { _cmNavShowToast('No saved Counter Details settings'); return; }
	if (!confirm('Reset all saved Counter Details settings (' + keys.length + ' entries) in this browser?\n\n'
			+ 'Column layouts (widths, order, hidden, pinned), sort, Abs/Diff/Rate, filter options, chart modes and positions are cleared, for ALL CMs.\n'
			+ 'The page is reloaded afterwards.'))
		return;
	keys.forEach(function(k) { try { localStorage.removeItem(k); } catch(e) {} });
	location.reload();
}

function _cmHideColumn(colName)
{
	if (!colName) return;
	_cmColLayoutChange(function(lay) { lay.hidden[colName] = true; });
}

function _cmSetColumnVisible(colName, visible)
{
	if (!colName) return;
	_cmColLayoutChange(function(lay) {
		if (visible) delete lay.hidden[colName];
		else         lay.hidden[colName] = true;
	});
}

function _cmResetHiddenColumns()
{
	_cmColLayoutChange(function(lay) { lay.hidden = {}; });
}

/** "Reset to Original Column Layout": the layout the CM ships with (server preferredColumnOrder) */
function _cmColLayoutReset()
{
	_cmColLayoutChange(function(lay) { lay.widths = {}; lay.hidden = {}; lay.order = []; lay.pinUpTo = null; });
}

/**
 * "Adjust Column Width": back to fit-to-content.
 *   growOnly=false: every column (both shrink and grow)
 *   growOnly=true:  only the resized columns that are too narrow for their content; wider ones keep their width
 */
function _cmColAdjustWidths(growOnly)
{
	var store   = _cmDetailClickRows;
	var tableEl = document.querySelector('#cm-detail-table table.cm-lay-table');
	if (!store || !tableEl) return;
	var tooNarrow = {};
	if (growOnly) {
		store.columns.forEach(function(c, ci) {
			var need = 0;
			var cells = tableEl.querySelectorAll('th[data-ci="' + ci + '"], td[data-ci="' + ci + '"]');
			for (var k = 0; k < cells.length; k++) need = Math.max(need, cells[k].scrollWidth);
			if (need > cells[0].getBoundingClientRect().width + 1) tooNarrow[c] = true;
		});
	}
	_cmColLayoutChange(function(lay) {
		if (!growOnly) { lay.widths = {}; return; }
		Object.keys(lay.widths).forEach(function(c) { if (tooNarrow[c]) delete lay.widths[c]; });
	});
}

/** "Pin columns up to here": columns from the left edge up to 'colName' stay put on horizontal scroll (null = unpin) */
function _cmColPinUpTo(colName)
{
	if (colName) {
		// Pinning does nothing while "Sticky PK" is off -- turn it on
		try { localStorage.setItem('cmDetail-stickyPk', '1'); } catch(e) {}
		$('#cm-detail-sticky-pk').prop('checked', true);
	}
	_cmColLayoutChange(function(lay) { lay.pinUpTo = colName || null; });
}

/** "Copy Column to clipboard": header + the value of every visible row (display order), one per line */
function _cmCopyColumn(ci)
{
	var store = _cmDetailClickRows;
	if (!store || ci < 0 || ci >= store.columns.length) return;
	var lines = [store.columns[ci]];
	store.rows.forEach(function(row) {
		var v = row[ci];
		lines.push((v === null || v === undefined) ? 'NULL' : _cmCleanCellStr(v, 'NULL'));
	});
	_cmCopyToClipboard(lines.join('\n'), 'Copied column ' + store.columns[ci] + ' (' + store.rows.length + ' rows)');
}

//-----------------------------------------------------------
// HIDE/VIEW COLUMN DIALOG (mirrors Swing GTableHeaderPropertiesDialog)
// Self-contained floating dialog: movable (header), resizable (8 edges/corners), geometry per screen resolution.
//-----------------------------------------------------------

function _cmColDlgInjectCss()
{
	if (document.getElementById('cm-coldlg-css')) return;
	var st = document.createElement('style');
	st.id = 'cm-coldlg-css';
	st.textContent = [
		'#cm-coldlg-backdrop { position:fixed; inset:0; z-index:100400; background:rgba(0,0,0,0.25); }',
		'#cm-coldlg { position:fixed; z-index:100401; display:flex; flex-direction:column; min-width:420px; min-height:260px;',
		'  background:#fff; color:#212529; border:1px solid #adb5bd; border-radius:6px; box-shadow:0 8px 28px rgba(0,0,0,0.3); font-size:0.86em; }',
		'#cm-coldlg .cm-coldlg-hdr { display:flex; align-items:center; gap:8px; padding:6px 10px; cursor:move; user-select:none;',
		'  background:#f1f3f5; border-bottom:1px solid #dee2e6; border-radius:6px 6px 0 0; font-weight:600; }',
		'#cm-coldlg .cm-coldlg-hdr .cm-coldlg-x { margin-left:auto; border:0; background:none; font-size:1.3em; line-height:1; cursor:pointer; color:inherit; }',
		'#cm-coldlg .cm-coldlg-bar { display:flex; flex-wrap:wrap; align-items:center; gap:4px; padding:6px 10px; border-bottom:1px solid #dee2e6; }',
		'#cm-coldlg .cm-coldlg-bar input[type=text] { flex:1 1 160px; min-width:120px; }',
		'#cm-coldlg .cm-coldlg-body { flex:1 1 auto; overflow:auto; min-height:0; }',
		'#cm-coldlg table { width:100%; border-collapse:collapse; }',
		'#cm-coldlg thead th { position:sticky; top:0; z-index:1; background:#f8f9fa; border-bottom:1px solid #dee2e6; padding:3px 6px; text-align:left; white-space:nowrap; }',
		'#cm-coldlg tbody td { padding:2px 6px; border-bottom:1px solid #f1f3f5; vertical-align:top; }',
		'#cm-coldlg tbody td.cm-coldlg-name { white-space:nowrap; font-family:monospace; }',
		'#cm-coldlg tbody td.cm-coldlg-tt { color:#6c757d; max-width:0; width:100%; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }',
		'#cm-coldlg tbody tr { cursor:pointer; }',
		'#cm-coldlg tbody tr.cm-coldlg-off td.cm-coldlg-name { color:#adb5bd; text-decoration:line-through; }',
		'#cm-coldlg tbody tr.cm-coldlg-sel td { background:#d6e8ff; }',
		'#cm-coldlg .cm-coldlg-ftr { display:flex; align-items:center; gap:6px; padding:6px 10px; border-top:1px solid #dee2e6; }',
		'#cm-coldlg .cm-coldlg-msg { color:#b02a37; margin-right:auto; }',
		'#cm-coldlg .cm-coldlg-rz { position:absolute; z-index:2; }',
		'#cm-coldlg .cm-coldlg-rz-n  { top:-3px; left:6px; right:6px; height:6px; cursor:n-resize; }',
		'#cm-coldlg .cm-coldlg-rz-s  { bottom:-3px; left:6px; right:6px; height:6px; cursor:s-resize; }',
		'#cm-coldlg .cm-coldlg-rz-e  { right:-3px; top:6px; bottom:6px; width:6px; cursor:e-resize; }',
		'#cm-coldlg .cm-coldlg-rz-w  { left:-3px; top:6px; bottom:6px; width:6px; cursor:w-resize; }',
		'#cm-coldlg .cm-coldlg-rz-nw { left:-4px; top:-4px; width:10px; height:10px; cursor:nw-resize; }',
		'#cm-coldlg .cm-coldlg-rz-ne { right:-4px; top:-4px; width:10px; height:10px; cursor:ne-resize; }',
		'#cm-coldlg .cm-coldlg-rz-sw { left:-4px; bottom:-4px; width:10px; height:10px; cursor:sw-resize; }',
		'#cm-coldlg .cm-coldlg-rz-se { right:-4px; bottom:-4px; width:10px; height:10px; cursor:se-resize; }',
		'#cm-coldlg.cm-dark { background:#2b3035; color:#dee2e6; border-color:#495057; }',
		'#cm-coldlg.cm-dark .cm-coldlg-hdr, #cm-coldlg.cm-dark thead th { background:#343a40; border-color:#495057; }',
		'#cm-coldlg.cm-dark .cm-coldlg-bar, #cm-coldlg.cm-dark .cm-coldlg-ftr { border-color:#495057; }',
		'#cm-coldlg.cm-dark tbody td { border-color:#3a3f44; }',
		'#cm-coldlg.cm-dark tbody td.cm-coldlg-tt { color:#9aa4b2; }',
		'#cm-coldlg.cm-dark tbody tr.cm-coldlg-off td.cm-coldlg-name { color:#6c757d; }',
		'#cm-coldlg.cm-dark tbody tr.cm-coldlg-sel td { background:#1a3556; }'
	].join('\n');
	document.head.appendChild(st);
}

function cmColLayoutDialogClose()
{
	$('#cm-coldlg, #cm-coldlg-backdrop').remove();
	$(document).off('keydown.cmColDlg');
}

/** Hide/View Column Dialog: Visible | Column Name | ToolTip Description, reorder with Up/Down */
function cmColLayoutDialogOpen()
{
	var store  = _cmDetailClickRows;
	var cmName = _cmName;
	if (!store || store.isUnpivot || !cmName || !_cmCurrentData) return;
	cmColLayoutDialogClose();
	_cmColDlgInjectCss();

	var baseCols = (_cmCurrentData.columns  || []).slice();
	var baseTT   = _cmCurrentData.tooltips || [];
	var ttByCol  = {};
	baseCols.forEach(function(c, i) {
		var t = baseTT[i] ? String(baseTT[i]) : '';
		if (t) { var d = document.createElement('div'); d.innerHTML = t.replace(/<br\s*\/?>/gi, ' '); t = (d.textContent || '').replace(/\s+/g, ' ').trim(); }
		ttByCol[c] = t;
	});
	var pkSet = {};
	(_cmCurrentData.pkColumns || []).forEach(function(p) { pkSet[String(p).toLowerCase()] = true; });

	// Working copy -- nothing changes until OK/Apply
	var lay    = _cmColLayout(cmName);
	var work   = { order: _cmColLayoutFullOrder(baseCols, lay).map(function(i) { return baseCols[i]; }), hidden: $.extend({}, lay.hidden) };
	var selCol = null;

	var $bd  = $('<div id="cm-coldlg-backdrop"></div>').appendTo(document.body);
	var $dlg = $('<div id="cm-coldlg" role="dialog" aria-label="Hide/View Columns"></div>').appendTo(document.body);
	$dlg.toggleClass('cm-dark', $('#cm-detail-panel').hasClass('cm-dark'));
	var btn = function(act, icon, label, title) {
		return '<button type="button" class="btn btn-sm btn-outline-secondary py-0" data-act="' + act + '" title="' + escHtml(title) + '">'
			+ (icon ? '<i class="fa ' + icon + '"></i> ' : '') + label + '</button>';
	};
	$dlg.html(''
		+ '<div class="cm-coldlg-hdr"><i class="fa fa-columns"></i><span>Hide/View Columns &mdash; ' + escHtml(cmName) + '</span>'
		+ '<button type="button" class="cm-coldlg-x" data-act="cancel" title="Close (Esc)">&times;</button></div>'
		+ '<div class="cm-coldlg-bar">'
		+ '<input type="text" class="form-control form-control-sm cm-coldlg-filter" placeholder="Filter column name or description">'
		+ btn('all',   'fa-check-square-o', 'Show All', 'Make all (filtered) columns visible')
		+ btn('none',  'fa-square-o',       'Hide All', 'Hide all (filtered) columns')
		+ btn('up',    'fa-arrow-up',       '',         'Move the selected column up (left in the table)')
		+ btn('down',  'fa-arrow-down',     '',         'Move the selected column down (right in the table)')
		+ btn('orig',  'fa-undo',           'To Original Order', 'Restore the column order the CM ships with')
		+ '</div>'
		+ '<div class="cm-coldlg-body"><table><thead><tr><th>Visible</th><th>Column Name</th><th>ToolTip Description</th></tr></thead><tbody></tbody></table></div>'
		+ '<div class="cm-coldlg-ftr"><span class="cm-coldlg-msg"></span><span class="cm-coldlg-cnt" style="color:#6c757d;margin-right:auto;"></span>'
		+ '<button type="button" class="btn btn-sm btn-primary"   data-act="ok">OK</button>'
		+ '<button type="button" class="btn btn-sm btn-secondary" data-act="apply">Apply</button>'
		+ '<button type="button" class="btn btn-sm btn-secondary" data-act="cancel">Cancel</button></div>'
		+ ['n','s','e','w','nw','ne','sw','se'].map(function(d) { return '<div class="cm-coldlg-rz cm-coldlg-rz-' + d + '" data-rz="' + d + '"></div>'; }).join(''));

	var $filter = $dlg.find('.cm-coldlg-filter');
	var matches = function(c) {
		var f = ($filter.val() || '').trim().toLowerCase();
		return !f || c.toLowerCase().indexOf(f) >= 0 || (ttByCol[c] || '').toLowerCase().indexOf(f) >= 0;
	};
	var renderRows = function() {
		var h = '';
		work.order.forEach(function(c) {
			if (!matches(c)) return;
			var vis = !work.hidden[c];
			h += '<tr data-col="' + escHtml(c) + '" class="' + (vis ? '' : 'cm-coldlg-off') + (c === selCol ? ' cm-coldlg-sel' : '') + '">'
				+ '<td style="text-align:center;"><input type="checkbox" class="cm-coldlg-vis"' + (vis ? ' checked' : '') + '></td>'
				+ '<td class="cm-coldlg-name">' + (pkSet[c.toLowerCase()] ? '<span title="Primary Key column">&#128273;</span>' : '') + escHtml(c) + '</td>'
				+ '<td class="cm-coldlg-tt" title="' + escHtml(ttByCol[c] || '') + '">' + escHtml(ttByCol[c] || '') + '</td></tr>';
		});
		$dlg.find('tbody').html(h || '<tr><td colspan="3" style="color:#6c757d;text-align:center;">No column matches the filter</td></tr>');
		var visCnt = work.order.filter(function(c) { return !work.hidden[c]; }).length;
		$dlg.find('.cm-coldlg-cnt').text(visCnt + ' of ' + work.order.length + ' columns visible');
		$dlg.find('.cm-coldlg-msg').text('');
		var selRow = $dlg.find('tr.cm-coldlg-sel')[0];
		if (selRow && selRow.scrollIntoView) selRow.scrollIntoView({ block: 'nearest' });
	};
	var apply = function() {
		if (!work.order.some(function(c) { return !work.hidden[c]; })) {
			$dlg.find('.cm-coldlg-msg').text('At least one column must be visible');
			return false;
		}
		var isOrig = work.order.every(function(c, k) { return c === baseCols[k]; });
		var hidden = {};
		Object.keys(work.hidden).forEach(function(c) { if (work.hidden[c]) hidden[c] = true; });
		_cmColLayoutChange(function(l) { l.order = isOrig ? [] : work.order.slice(); l.hidden = hidden; }, cmName);
		return true;
	};

	$dlg.on('click', 'tbody tr[data-col]', function(e) {
		var c = $(this).attr('data-col');
		if ($(e.target).is('input.cm-coldlg-vis')) {
			if (e.target.checked) delete work.hidden[c]; else work.hidden[c] = true;
		}
		selCol = c;
		renderRows();
	});
	$dlg.on('dblclick', 'tbody td.cm-coldlg-name, tbody td.cm-coldlg-tt', function() {
		var c = $(this).closest('tr').attr('data-col');
		if (work.hidden[c]) delete work.hidden[c]; else work.hidden[c] = true;
		renderRows();
	});
	$filter.on('input', renderRows);
	$dlg.on('click', 'button[data-act]', function() {
		var act = $(this).attr('data-act');
		if (act === 'all' || act === 'none') {
			work.order.forEach(function(c) { if (matches(c)) { if (act === 'all') delete work.hidden[c]; else work.hidden[c] = true; } });
		} else if (act === 'up' || act === 'down') {
			var k = selCol ? work.order.indexOf(selCol) : -1;
			var j = act === 'up' ? k - 1 : k + 1;
			if (k < 0 || j < 0 || j >= work.order.length) return;
			work.order[k] = work.order[j];
			work.order[j] = selCol;
		} else if (act === 'orig') {
			work.order = baseCols.slice();
		} else if (act === 'apply') {
			apply();
			return;
		} else if (act === 'ok') {
			if (apply()) cmColLayoutDialogClose();
			return;
		} else if (act === 'cancel') {
			cmColLayoutDialogClose();
			return;
		}
		renderRows();
	});
	$(document).on('keydown.cmColDlg', function(e) {
		if (e.key === 'Escape') { e.preventDefault(); cmColLayoutDialogClose(); }
	});

	// Geometry: saved per screen resolution
	var geomKey = _scrPfx + 'cmDetail-colDlg-geom';
	var g = null;
	try { g = JSON.parse(localStorage.getItem(geomKey) || 'null'); } catch(e) {}
	if (!g || !(g.w > 0)) {
		var w0 = Math.min(720, window.innerWidth - 40), h0 = Math.min(560, window.innerHeight - 80);
		g = { l: Math.round((window.innerWidth - w0) / 2), t: Math.round((window.innerHeight - h0) / 3), w: w0, h: h0 };
	}
	var setGeom = function(geo) {
		geo.w = Math.max(420, Math.min(geo.w, window.innerWidth));
		geo.h = Math.max(260, Math.min(geo.h, window.innerHeight));
		geo.l = Math.max(0, Math.min(geo.l, window.innerWidth  - 80));
		geo.t = Math.max(0, Math.min(geo.t, window.innerHeight - 40));
		$dlg.css({ left: geo.l + 'px', top: geo.t + 'px', width: geo.w + 'px', height: geo.h + 'px' });
		g = geo;
	};
	setGeom(g);
	var dragOp = function(e, kind) {
		if (e.button !== 0) return;
		e.preventDefault();
		var sx = e.clientX, sy = e.clientY, g0 = $.extend({}, g);
		var onMove = function(ev) {
			var dx = ev.clientX - sx, dy = ev.clientY - sy, n = $.extend({}, g0);
			if (kind === 'move') { n.l += dx; n.t += dy; }
			else {
				if (kind.indexOf('e') >= 0) n.w = g0.w + dx;
				if (kind.indexOf('s') >= 0) n.h = g0.h + dy;
				if (kind.indexOf('w') >= 0) { n.w = Math.max(420, g0.w - dx); n.l = g0.l + (g0.w - n.w); }
				if (kind.indexOf('n') >= 0) { n.h = Math.max(260, g0.h - dy); n.t = g0.t + (g0.h - n.h); }
			}
			setGeom(n);
		};
		var onUp = function() {
			document.removeEventListener('pointermove', onMove);
			document.removeEventListener('pointerup',   onUp);
			try { localStorage.setItem(geomKey, JSON.stringify(g)); } catch(ex) {}
		};
		document.addEventListener('pointermove', onMove);
		document.addEventListener('pointerup',   onUp);
	};
	$dlg.on('pointerdown', '.cm-coldlg-hdr', function(e) { if (!$(e.target).closest('button, input').length) dragOp(e, 'move'); });
	$dlg.on('pointerdown', '.cm-coldlg-rz',  function(e) { dragOp(e, $(this).attr('data-rz')); });

	renderRows();
	$filter.trigger('focus');
}

//-----------------------------------------------------------
// QUICK FILTER HELPER
//-----------------------------------------------------------

function _cmQuickFilterCell(ri, ci, op)
{
	var store = _cmDetailClickRows;
	if (!store || ri < 0 || ri >= store.rows.length || ci < 0 || ci >= store.columns.length) return;
	var colName = store.columns[ci];
	var rawVal  = store.rows[ri][ci];
	var isNum   = !!(store.isNumeric && store.isNumeric[ci]);
	var expr;

	if (rawVal === null || rawVal === undefined) {
		expr = 'where ' + colName + (op === '!=' ? " != 'null'" : " = ''");
	} else if (isNum && !isNaN(Number(rawVal))) {
		expr = 'where ' + colName + ' ' + op + ' ' + String(rawVal);
	} else {
		var clean = _cmCleanCellStr(rawVal, '').replace(/'/g, "''");
		expr = 'where ' + colName + ' ' + op + " '" + clean + "'";
	}
	$('#cm-detail-filter-input').val(expr);
	cmDetailApplyFilter(expr);
}

//-----------------------------------------------------------
// CONTEXTUAL ROW VIEWERS (Showplan / SQL Text / Collector DDL Storage)
//-----------------------------------------------------------

function _cmDetectRowRichContext(ri)
{
	var store = _cmDetailClickRows;
	if (!store || store.isUnpivot || ri < 0 || ri >= store.rows.length) return null;

	var meta   = store.rowMetas ? store.rowMetas[ri] : null;
	var rawRow = (meta && meta.rawRow) ? meta.rawRow : store.rows[ri];
	var cols   = store.rawColumns || store.columns || [];

	var planCol = null, planVal = null;
	var sqlCol  = null, sqlVal  = null;
	var objCol  = null, objVal  = null;
	var dbVal   = null, schemaVal = null;

	for (var i = 0; i < cols.length; i++) {
		var c   = cols[i];
		var cl  = c.toLowerCase();
		var val = rawRow[i];
		if (val === null || val === undefined || val === '') continue;
		var s = String(val).trim();
		if (!s) continue;

		if (!planVal && (/^(query_plan|showplantext|xmlplan|oldesttranshowplantext|plan_text|execution_plan|explain_plan|execplan|exec_plan)$/.test(cl)
				|| s.indexOf('<ShowPlanXML') >= 0
				|| s.indexOf('Showplan:') === 0)) {
			planCol = c;
			planVal = s;
		}
		if (!sqlVal && (/sqltext|sql_text|batch_text|lastknownsql|last_known_sql_statement|oldesttransqltext|^sql$|^query$/.test(cl)) && !looksLikeHtml(s)) {
			sqlCol = c;
			sqlVal = s;
		}
		if (!dbVal && /^(dbname|db_name|database_name|datname)$/.test(cl)) {
			dbVal = s;
		}
		if (!schemaVal && /^(schemaname|schema_name|ownername|owner)$/.test(cl)) {
			schemaVal = s;
		}
		if (!objVal && /^(objectname|object_name|tablename|table_name|procname|procedurename|procedure_name|relname)$/.test(cl)
				&& s.charAt(0) !== '-') {
			objCol = c;
			objVal = s;
		}
	}

	return {
		planCol:   planCol,
		planVal:   planVal,
		sqlCol:    sqlCol,
		sqlVal:    sqlVal,
		objCol:    objCol,
		objVal:    objVal,
		dbVal:     dbVal,
		schemaVal: schemaVal
	};
}

function _cmOpenRowShowplan(ctx)
{
	if (!ctx || !ctx.planVal) return;
	var p     = ctx.planVal;
	var sql   = ctx.sqlVal || '';
	var label = (_cmName || 'Counter Details') + (ctx.objVal ? ' \u2014 ' + ctx.objVal : '');
	var ts    = (_cmCurrentData && (_cmCurrentData.cmSampleTime || _cmCurrentData.resolvedTime)) || _cmTimestamp || '';
	var meta  = { srv: _cmSrvName, dbname: ctx.dbVal || '', ts: ts };

	if (p.indexOf('<ShowPlanXML') >= 0 && typeof window.showSqlServerShowplanDialog === 'function') {
		window.showSqlServerShowplanDialog(p, sql, label, meta);
	} else if ((p.indexOf('Showplan:') >= 0 || p.indexOf('<query') >= 0 || p.indexOf('QUERY PLAN FOR STATEMENT') >= 0)
			&& typeof window.showAseShowplanDialog === 'function') {
		var isXml = p.charAt(0) === '<';
		window.showAseShowplanDialog(p, sql, isXml, label, meta);
	} else if (typeof window.showOracleShowplanDialog === 'function' && /Plan hash value:|^\s*\|?\s*Id\s*\|/m.test(p)) {
		window.showOracleShowplanDialog(p, sql, label, meta);
	} else if (typeof window.showPostgresShowplanDialog === 'function'
			&& window.PostgresShowplan && window.PostgresShowplan.parseText
			&& window.PostgresShowplan.parseText(p)) {
		window.showPostgresShowplanDialog(p, sql, label, meta);
	} else {
		// Fallback: open in SQL/Text dialog
		_cmOpenRowSqlText({ sqlCol: ctx.planCol, sqlVal: p });
	}
}

function _cmOpenRowSqlText(ctx)
{
	if (!ctx || !ctx.sqlVal) return;
	var $dlg = $('#dbx-view-sqltext-dialog');
	if ($dlg.length) {
		var isDark = $('#cm-detail-panel').hasClass('cm-dark');
		$dlg.attr('data-bs-theme', isDark ? 'dark' : 'light');
		var topZ = (window._dbxTopZ || 910) + 200;
		$dlg.css('z-index', topZ);
		setTimeout(function() { $('.modal-backdrop').last().css('z-index', topZ - 1); }, 30);
		$('#dbx-view-sqltext-objectName', $dlg).text((_cmName || '') + (ctx.sqlCol ? ' \u2014 ' + ctx.sqlCol : ''));
		$('#dbx-view-sqltext-sqlDialect', $dlg).text('tsql');
		$('#dbx-view-sqltext-content',    $dlg).text(ctx.sqlVal);
		$dlg.modal('show');
		setTimeout(function() {
			if (window.dbxSqlFormat && window.dbxSqlFormat.isAutoFormat() && typeof window.sqlTextDialogFormatSQL === 'function')
				window.sqlTextDialogFormatSQL(true);
			if (typeof Prism !== 'undefined')
				Prism.highlightAllUnder($dlg[0]);
		}, 40);
	} else {
		_cmCopyToClipboard(ctx.sqlVal, 'Copied SQL text to clipboard');
	}
}

/**
 * Query the Collector's MonDdlStorage via DbxCentral's /api/cc/mgt/ddl-storage proxy
 * (mirrors Native GUI's DdlViewer / ProcedureText xmenu actions).
 */
function _cmOpenRowDdlLookup(ctx)
{
	if (!ctx || !ctx.objVal || !_cmSrvName) return;
	var $modal = $('#dbx-view-alarmView-dialog');
	if (!$modal.length) return;

	var topZ = (window._dbxTopZ || 910) + 200;
	$modal.css('z-index', topZ);
	setTimeout(function() { $('.modal-backdrop').last().css('z-index', topZ - 1); }, 30);
	_dbxModalApplyDark($modal);

	// Strip db..owner.obj if objVal is qualified
	var cleanObj = ctx.objVal;
	if (cleanObj.indexOf('.') >= 0) {
		var parts = cleanObj.split('.');
		cleanObj = parts[parts.length - 1];
	}
	cleanObj = cleanObj.replace(/^\[|\]$/g, '');

	var qualTitle = (ctx.dbVal ? ctx.dbVal + '..' : '') + (ctx.schemaVal ? ctx.schemaVal + '.' : '') + cleanObj;
	$('#dbx-view-alarmView-label').text('DDL Lookup');
	$('#dbx-view-alarmView-objectName').text(' \u2014 ' + qualTitle);
	$('#dbx-view-alarmView-content').html('<div class="text-center text-muted py-4"><i class="fa fa-spinner fa-spin"></i> Looking up <code>'
		+ escHtml(qualTitle) + '</code> in Collector DDL Storage&hellip;</div>');
	$modal.modal('show');

	var ts = (_cmCurrentData && (_cmCurrentData.cmSampleTime || _cmCurrentData.resolvedTime)) || _cmTimestamp || '';
	$.ajax({
		url: '/api/cc/mgt/ddl-storage',
		data: {
			srv:         _cmSrvName,
			objectName:  cleanObj,
			dbname:      ctx.dbVal || '',
			includeText: 'true',
			limit:       20,
			ts:          ts
		},
		dataType: 'json',
		success: function(res) {
			var items = (res && res.items) ? res.items : [];
			if (!items.length) {
				$('#dbx-view-alarmView-content').html(
					'<div class="alert alert-secondary mb-0" style="font-size:0.9em;">'
					+ 'No DDL entry found in <code>MonDdlStorage</code> for <b>' + escHtml(qualTitle) + '</b>'
					+ (ctx.dbVal ? ' (database: <code>' + escHtml(ctx.dbVal) + '</code>)' : '')
					+ '.<br><small class="text-muted">Note: DDL Storage only holds objects that triggered a DDL Lookup during collection (e.g. active/top statements or object activity).</small>'
					+ '</div>');
				return;
			}
			var html = '';
			items.forEach(function(it, idx) {
				var hdr = escHtml((it.dbname ? it.dbname + '.' : '') + (it.owner ? it.owner + '.' : '') + (it.objectName || cleanObj))
					+ (it.type ? ' <span class="badge bg-secondary">' + escHtml(it.type) + '</span>' : '')
					+ (it.sampleTime ? ' <small class="text-muted ms-2">Captured: ' + escHtml(it.sampleTime) + '</small>' : '');
				html += '<div class="mb-3" style="border:1px solid var(--bs-border-color,#dee2e6);border-radius:4px;padding:8px 10px;">'
					+ '<div style="font-weight:600;margin-bottom:6px;">' + hdr + '</div>';
				if (it.objectText) {
					html += '<details open><summary style="cursor:pointer;font-weight:600;font-size:0.86em;">Object DDL / Text</summary>'
						+ '<pre class="language-sql" style="max-height:420px;overflow:auto;font-size:0.84em;margin-top:4px;"><code class="language-sql">'
						+ escHtml(it.objectText) + '</code></pre></details>';
				}
				if (it.extraInfoText) {
					html += '<details' + (!it.objectText ? ' open' : '') + ' style="margin-top:4px;"><summary style="cursor:pointer;font-weight:600;font-size:0.86em;">Table / Index Extra Info</summary>'
						+ '<pre style="max-height:360px;overflow:auto;font-size:0.82em;margin-top:4px;white-space:pre;">'
						+ escHtml(it.extraInfoText) + '</pre></details>';
				}
				if (it.optdiagText) {
					html += '<details style="margin-top:4px;"><summary style="cursor:pointer;font-weight:600;font-size:0.86em;">Optimizer / Statistics Info</summary>'
						+ '<pre style="max-height:360px;overflow:auto;font-size:0.82em;margin-top:4px;white-space:pre;">'
						+ escHtml(it.optdiagText) + '</pre></details>';
				}
				if (it.dependsText) {
					html += '<details style="margin-top:4px;"><summary style="cursor:pointer;font-weight:600;font-size:0.86em;">Dependencies</summary>'
						+ '<pre style="max-height:240px;overflow:auto;font-size:0.82em;margin-top:4px;white-space:pre;">'
						+ escHtml(it.dependsText) + '</pre></details>';
				}
				html += '</div>';
			});
			$('#dbx-view-alarmView-content').html(html);
			if (typeof Prism !== 'undefined') {
				$('#dbx-view-alarmView-content code.language-sql').each(function() { Prism.highlightElement(this); });
			}
		},
		error: function(xhr) {
			$('#dbx-view-alarmView-content').html('<div class="text-danger">DDL Lookup failed (HTTP ' + xhr.status + '): '
				+ escHtml(xhr.responseText || xhr.statusText || 'Unknown error') + '</div>');
		}
	});
}

//-----------------------------------------------------------
// COUNTER DETAILS TABLE CONTEXT MENU (right-click)
//-----------------------------------------------------------

function _cmEnsureTableContextMenu()
{
	var existing = document.getElementById('cm-table-context-menu');
	if (existing) return existing;

	var st = document.createElement('style');
	st.id = 'cm-table-ctx-css';
	st.textContent = [
		'#cm-table-context-menu { display:none; position:fixed; z-index:99999; min-width:220px; background:#fff; color:#212529;',
		'  border:1px solid #cbd5e1; border-radius:5px; box-shadow:0 4px 16px rgba(0,0,0,0.22); padding:4px 0; font-size:0.84em; user-select:none; }',
		'#cm-table-context-menu.cm-ctx-dark { background:#2b3035; color:#dee2e6; border-color:#495057; box-shadow:0 4px 18px rgba(0,0,0,0.65); }',
		'#cm-table-context-menu .cm-ctx-sep { height:1px; margin:4px 0; background:#e2e8f0; }',
		'#cm-table-context-menu.cm-ctx-dark .cm-ctx-sep { background:#495057; }',
		'#cm-table-context-menu .cm-ctx-item { position:relative; display:flex; align-items:center; justify-content:space-between; gap:14px;',
		'  padding:5px 12px; cursor:pointer; white-space:nowrap; color:inherit; text-decoration:none; }',
		'#cm-table-context-menu .cm-ctx-item:hover:not(.cm-ctx-disabled) { background:#0d6efd; color:#fff; }',
		'#cm-table-context-menu .cm-ctx-item:hover:not(.cm-ctx-disabled) > .cm-ctx-hint { color:rgba(255,255,255,0.82); }',
		'#cm-table-context-menu .cm-ctx-item:hover:not(.cm-ctx-disabled) > .cm-ctx-lbl code { color:#fff; }',
		'#cm-table-context-menu .cm-ctx-item.cm-ctx-disabled { opacity:0.45; cursor:default; }',
		'#cm-table-context-menu .cm-ctx-lbl { display:inline-flex; align-items:center; gap:7px; overflow:hidden; text-overflow:ellipsis; max-width:300px; }',
		'#cm-table-context-menu .cm-ctx-lbl i.fa { width:14px; text-align:center; opacity:0.85; }',
		'#cm-table-context-menu .cm-ctx-hint { font-size:0.86em; color:#6c757d; margin-left:auto; }',
		'#cm-table-context-menu.cm-ctx-dark .cm-ctx-hint { color:#9aa4b2; }',
		'#cm-table-context-menu .cm-ctx-sub { display:none; position:absolute; top:-4px; left:100%; min-width:245px; background:#fff; color:#212529;',
		'  border:1px solid #cbd5e1; border-radius:5px; box-shadow:0 4px 16px rgba(0,0,0,0.22); padding:4px 0; z-index:100000; }',
		'#cm-table-context-menu.cm-ctx-dark .cm-ctx-sub { background:#2b3035; color:#dee2e6; border-color:#495057; box-shadow:0 4px 18px rgba(0,0,0,0.65); }',
		'#cm-table-context-menu .cm-ctx-sub.cm-ctx-sub-left { left:auto; right:100%; }',
		'#cm-table-context-menu .cm-ctx-has-sub:hover:not(.cm-ctx-disabled) > .cm-ctx-sub { display:block; }',
		'#cm-table-context-menu .cm-ctx-sub-scroll { max-height:60vh; overflow-y:auto; }'
	].join('\n');
	document.head.appendChild(st);

	var menu = document.createElement('div');
	menu.id = 'cm-table-context-menu';
	document.body.appendChild(menu);

	// Position flyout submenus so they flip left/up when near viewport edges
	$(menu).on('mouseenter', '.cm-ctx-has-sub', function() {
		var $sub = $(this).children('.cm-ctx-sub');
		if (!$sub.length || $(this).hasClass('cm-ctx-disabled')) return;
		$sub.removeClass('cm-ctx-sub-left').css({ top: '-4px' });
		var rect = $sub[0].getBoundingClientRect();
		if (rect.right > window.innerWidth - 6) {
			$sub.addClass('cm-ctx-sub-left');
		}
		var rect2 = $sub[0].getBoundingClientRect();
		if (rect2.bottom > window.innerHeight - 6) {
			var shift = rect2.bottom - (window.innerHeight - 8);
			$sub.css({ top: (-4 - shift) + 'px' });
		}
	});

	// Dismiss on outside click / scroll
	$(document).on('mousedown.cmTblCtx', function(ev) {
		if (menu.style.display !== 'none' && !menu.contains(ev.target)) {
			_cmHideTableContextMenu();
		}
	});
	$('#cm-detail-table-wrap').on('scroll.cmTblCtx', function() {
		_cmHideTableContextMenu();
	});

	return menu;
}

function _cmHideTableContextMenu()
{
	var m = document.getElementById('cm-table-context-menu');
	if (m) m.style.display = 'none';
}

function _cmShowTableContextMenu(clientX, clientY, ri, ci)
{
	var store = _cmDetailClickRows;
	if (!store) return;

	var menu   = _cmEnsureTableContextMenu();
	var isDark = $('#cm-detail-panel').hasClass('cm-dark');
	$(menu).toggleClass('cm-ctx-dark', isDark);

	var onRow   = (ri >= 0 && ri < store.rows.length);
	var onCol   = (ci >= 0 && ci < store.columns.length);
	var colName = onCol ? store.columns[ci] : '';
	var actions = [];

	var addItem = function(icon, labelHtml, hint, fn, disabled) {
		var id = actions.length;
		actions.push(disabled ? null : fn);
		return '<div class="cm-ctx-item' + (disabled ? ' cm-ctx-disabled' : '') + '" data-act="' + id + '">'
			+ '<span class="cm-ctx-lbl"><i class="fa ' + icon + '"></i><span>' + labelHtml + '</span></span>'
			+ (hint ? '<span class="cm-ctx-hint">' + escHtml(hint) + '</span>' : '')
			+ '</div>';
	};
	var addSubMenu = function(icon, labelHtml, subItemsHtml, disabled) {
		return '<div class="cm-ctx-item cm-ctx-has-sub' + (disabled ? ' cm-ctx-disabled' : '') + '">'
			+ '<span class="cm-ctx-lbl"><i class="fa ' + icon + '"></i><span>' + labelHtml + '</span></span>'
			+ '<span class="cm-ctx-hint">&#9656;</span>'
			+ (disabled ? '' : '<div class="cm-ctx-sub">' + subItemsHtml + '</div>')
			+ '</div>';
	};
	var sep = '<div class="cm-ctx-sep"></div>';

	var html = '';

	// 1) Row Detail + Contextual Viewers (Showplan, SQL Text, Collector DDL Storage)
	html += addItem('fa-list-alt', 'Row Detail&hellip;', 'Dbl-click', function() { _cmOpenDetailForRow(ri); }, !onRow);

	var richCtx = onRow ? _cmDetectRowRichContext(ri) : null;
	if (richCtx) {
		if (richCtx.planVal) {
			html += addItem('fa-sitemap', 'View Execution Plan&hellip;', richCtx.planCol || '', function() { _cmOpenRowShowplan(richCtx); }, false);
		}
		if (richCtx.sqlVal) {
			html += addItem('fa-code', 'View SQL Text&hellip;', richCtx.sqlCol || '', function() { _cmOpenRowSqlText(richCtx); }, false);
		}
		if (richCtx.objVal && _cmSrvName) {
			var ddlTarget = (richCtx.dbVal ? richCtx.dbVal + '..' : '') + richCtx.objVal;
			var shortDdl  = ddlTarget.length > 26 ? ddlTarget.substring(0, 25) + '\u2026' : ddlTarget;
			html += addItem('fa-database', 'DDL Lookup: <b>' + escHtml(shortDdl) + '</b>&hellip;', '', function() { _cmOpenRowDdlLookup(richCtx); }, false);
		}
	}

	html += sep;

	// 2) Copy Cell / Copy Row / Copy Table (mirrors Swing TabularCntrPanel.createCopyPasteMenu)
	var shortCol = colName.length > 18 ? colName.substring(0, 17) + '\u2026' : colName;
	html += addItem('fa-clone', 'Copy Cell to clipboard' + (onRow && onCol ? ' <small style="opacity:0.8;">(' + escHtml(shortCol) + ')</small>' : ''), '',
		function() { _cmCopyCell(ri, ci); }, !(onRow && onCol));

	var copyRowSub = ''
		+ addItem('fa-table',      'ASCII Table &mdash; Only Data Row',                '', function() { _cmCopyRow(ri, 'ascii'); },     false)
		+ addItem('fa-table',      'ASCII Table &mdash; Header Info + Data Row',       '', function() { _cmCopyRow(ri, 'ascii-hdr'); }, false)
		+ addItem('fa-table',      'ASCII Table &mdash; Header + Prefixed (Srv/Time)', '', function() { _cmCopyRow(ri, 'ascii-pfx'); }, false)
		+ sep
		+ addItem('fa-columns',    'Tab separator (\\t), With Column Names',           'Excel', function() { _cmCopyRow(ri, 'tab-hdr'); }, false)
		+ addItem('fa-columns',    'Tab separator (\\t)',                              '',      function() { _cmCopyRow(ri, 'tab'); },     false)
		+ sep
		+ addItem('fa-file-text-o','Comma separator (,), With Column Names',           'CSV',   function() { _cmCopyRow(ri, 'csv-hdr'); }, false)
		+ addItem('fa-file-text-o','Comma separator (,)',                              '',      function() { _cmCopyRow(ri, 'csv'); },     false)
		+ sep
		+ addItem('fa-align-left', 'Column = Value list (vertical)',                   '',      function() { _cmCopyRow(ri, 'kv'); },      false);
	html += addSubMenu('fa-bars', 'Copy Row to clipboard', copyRowSub, !onRow);
	html += addItem('fa-ellipsis-v', 'Copy Column to clipboard' + (onCol ? ' <small style="opacity:0.8;">(' + escHtml(shortCol) + ')</small>' : ''), '',
		function() { _cmCopyColumn(ci); }, !onCol || !store.rows.length);

	var hasAnyRows = (store.rows && store.rows.length > 0) || (store.aggRows && store.aggRows.length > 0);
	var copyTabSub = ''
		+ addItem('fa-table',      'ASCII Table &mdash; Only Data Rows',                '',      function() { _cmCopyTable('ascii'); },     false)
		+ addItem('fa-table',      'ASCII Table &mdash; Header Info + Data Rows',       '',      function() { _cmCopyTable('ascii-hdr'); }, false)
		+ addItem('fa-table',      'ASCII Table &mdash; Header + Prefixed (Srv/Time)',  '',      function() { _cmCopyTable('ascii-pfx'); }, false)
		+ sep
		+ addItem('fa-columns',    'Tab separator (\\t) &mdash; Data Rows',             'Excel', function() { _cmCopyTable('tab'); },       false)
		+ addItem('fa-columns',    'Tab separator (\\t) &mdash; Header Info + Data',    '',      function() { _cmCopyTable('tab-hdr'); },   false)
		+ addItem('fa-columns',    'Tab separator (\\t) &mdash; Header + Prefixed',     '',      function() { _cmCopyTable('tab-pfx'); },   false)
		+ sep
		+ addItem('fa-file-text-o','Comma separator (,) &mdash; Data Rows',             'CSV',   function() { _cmCopyTable('csv'); },       false)
		+ addItem('fa-file-text-o','Comma separator (,) &mdash; Header Info + Data',    '',      function() { _cmCopyTable('csv-hdr'); },   false)
		+ addItem('fa-file-text-o','Comma separator (,) &mdash; Header + Prefixed',     '',      function() { _cmCopyTable('csv-pfx'); },   false)
		+ sep
		+ addItem('fa-hashtag',    'Markdown Table',                                    '',      function() { _cmCopyTable('md'); },        false);
	html += addSubMenu('fa-clipboard', 'Copy Table to clipboard', copyTabSub, !hasAnyRows);

	// 3) Quick Filter (mirrors Swing GTable popup helpers)
	if (!store.isUnpivot) {
		var qfHtml = '';
		if (onRow && onCol) {
			qfHtml += addItem('fa-filter', 'Filter: <code>' + escHtml(shortCol) + '</code> = cell value',  '', function() { _cmQuickFilterCell(ri, ci, '='); },  false);
			qfHtml += addItem('fa-ban',    'Exclude: <code>' + escHtml(shortCol) + '</code> != cell value','', function() { _cmQuickFilterCell(ri, ci, '!='); }, false);
		}
		if (_cmFilter && _cmFilter.trim().length > 0) {
			qfHtml += addItem('fa-times-circle', 'Clear Active Filter', '', function() {
				$('#cm-detail-filter-input').val('');
				cmDetailApplyFilter('');
			}, false);
		}
		if (qfHtml) html += sep + qfHtml;
	}

	// 4) Column Layout (mirrors Swing GTable.createTableHeaderPopupMenu)
	if (!store.isUnpivot && _cmName && _cmCurrentData) {
		var lay       = _cmColLayout(_cmName);
		var baseCols  = _cmCurrentData.columns || [];
		var hiddenCnt = baseCols.filter(function(c) { return lay.hidden[c]; }).length;
		var hasWidths = Object.keys(lay.widths).length > 0;
		html += sep;
		html += addItem('fa-undo',      'Reset to Original Column Layout',           '', function() { _cmColLayoutReset(); },          _cmColLayoutIsEmpty(lay));
		html += addItem('fa-arrows-h',  'Adjust Column Width, both shrink and grow', '', function() { _cmColAdjustWidths(false); },    !hasWidths);
		html += addItem('fa-expand',    'Adjust Column Width, grow only',            '', function() { _cmColAdjustWidths(true); },     !hasWidths);
		html += addItem('fa-columns',   'Hide/View Column Dialog&hellip;',           '', function() { cmColLayoutDialogOpen(); },      false);
		if (onCol && store.columns.length > 1) {
			html += addItem('fa-eye-slash', "Hide this column '" + escHtml(shortCol) + "'", '', function() { _cmHideColumn(colName); }, false);
		}
		if (hiddenCnt > 0) {
			html += addItem('fa-eye', 'Show All Hidden Columns (' + hiddenCnt + ')', '', function() { _cmResetHiddenColumns(); }, false);
		}
		if (onCol && lay.widths[colName]) {
			html += addItem('fa-compress', "Fit column '" + escHtml(shortCol) + "' to content", 'Dbl-click edge', function() {
				_cmColLayoutChange(function(l) { delete l.widths[colName]; });
			}, false);
		}
		if (onCol) {
			html += addItem('fa-thumb-tack', "Pin columns up to '" + escHtml(shortCol) + "'", '', function() { _cmColPinUpTo(colName); }, lay.pinUpTo === colName);
		}
		if (lay.pinUpTo) {
			html += addItem('fa-times', "Unpin columns <small style=\"opacity:0.8;\">(up to " + escHtml(lay.pinUpTo) + ')</small>', '', function() { _cmColPinUpTo(null); }, false);
		}

		// Columns > one checkbox per column (all columns, in the user's order)
		var visCnt  = baseCols.length - hiddenCnt;
		var colsSub = _cmColLayoutFullOrder(baseCols, lay).map(function(bi) {
			var c   = baseCols[bi];
			var vis = !lay.hidden[c];
			return addItem(vis ? 'fa-check-square-o' : 'fa-square-o', escHtml(c), '', function() { _cmSetColumnVisible(c, !vis); }, vis && visCnt <= 1);
		}).join('');
		html += addSubMenu('fa-list', 'Columns', '<div class="cm-ctx-sub-scroll">' + colsSub + '</div>', baseCols.length === 0);
		html += addItem('fa-trash-o', 'Reset all Counter Details settings&hellip;', 'all CMs', function() { _cmResetAllSettings(); }, false);
	}

	// 5) Unmark row / Counter Properties
	html += sep;
	if (_cmName && _cmSelectedRowMap[_cmName]) {
		html += addItem('fa-eraser', 'Unmark Selected Row', 'Esc', function() { _cmClearRowSelection(); }, false);
	}
	if (_cmName) {
		html += addItem('fa-cog', 'Counter Properties&hellip;', '', function() { cmPropsOpen(_cmName); }, false);
	}

	menu.innerHTML = html;
	$(menu).off('click.cmAct').on('click.cmAct', '.cm-ctx-item[data-act]', function(ev) {
		ev.preventDefault();
		ev.stopPropagation();
		if ($(this).hasClass('cm-ctx-disabled')) return;
		var actIdx = parseInt($(this).attr('data-act'), 10);
		var fn = actions[actIdx];
		_cmHideTableContextMenu();
		if (typeof fn === 'function') fn();
	});

	menu.style.left    = '0px';
	menu.style.top     = '0px';
	menu.style.display = 'block';

	var mRect = menu.getBoundingClientRect();
	var x = clientX;
	var y = clientY;
	if (x + mRect.width  > window.innerWidth  - 6) x = Math.max(6, window.innerWidth  - mRect.width  - 6);
	if (y + mRect.height > window.innerHeight - 6) y = Math.max(6, window.innerHeight - mRect.height - 6);
	menu.style.left = x + 'px';
	menu.style.top  = y + 'px';
}

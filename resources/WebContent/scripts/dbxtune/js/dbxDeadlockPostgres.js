/**
 * PostgreSQL deadlock picture: an interactive SVG swimlane timeline with hover tooltips,
 * step-by-step "Play" emulation, and SQL to look up wait resources (regclass / ctid).
 * Used by:
 *   - Counter Details "Row Detail" of CmErrorLog / CmErrorLogJson when sql_state_code = '40P01' (dbxGraphCounterDetails.js)
 *   - Deadlock Viewer page (DeadlockPostgresServlet, Tools -> Deadlock -> Postgres, /deadlock/postgres)
 * Parsed on the server by /api/postgres/deadlock-parse (same PostgresDeadlock parser as DSR and AlarmEventPgDeadlock);
 * visual layout matches PostgresDeadlockTimelinePainter and dbxDeadlockSqlServer.js.
 */

/**
 * Parse a PostgreSQL deadlock on the server and draw it into $pic (replaces its content).
 * @param input      either a pasted log string, or a structured row object { detail, pid, user, db, app, host, context, hint, query, message }
 * @param eventTime  detection timestamp 'yyyy-MM-dd HH:mm:ss.SSS', or ''
 * @param opts       { isDark: bool, $modal: optional Bootstrap modal, onParsed: function(d), index: 0 }
 */
function postgresDeadlockRender($pic, input, eventTime, opts)
{
	opts = opts || {};
	$pic.addClass('dbx-dl-pic').html('<i class="fa fa-spinner fa-spin"></i> Drawing the deadlock...');

	var postData;
	if (typeof input === 'object' && input !== null) {
		postData = $.extend({}, input, { eventTime: eventTime || input.eventTime || '', index: opts.index || 0 });
	} else {
		postData = { log: String(input || ''), eventTime: eventTime || '', index: opts.index || 0 };
	}

	$.ajax({
		url: '/api/postgres/deadlock-parse',
		type: 'POST',
		data: postData,
		dataType: 'json',
		success: function(d) {
			if (d.error) { $pic.html('<i>' + escHtml(d.error) + '</i>'); if (opts.onParsed) opts.onParsed(d); return; }
			var dl = postgresDeadlockSvg(d, opts.isDark);
			var waitSqlList = d.processes.map(function(p) { return p.waitResourceSql; })
				.filter(function(v, i, a) { return v && a.indexOf(v) === i; });

			$pic.html('<div class="d-flex align-items-start mb-1" style="gap:6px;">'
				+ '<div class="btn-group btn-group-sm">'
				+ '<button type="button" class="btn btn-outline-secondary" data-dl="play" title="Play: how the deadlock happened, step by step"><i class="fa fa-play"></i> Play</button>'
				+ '<button type="button" class="btn btn-outline-secondary" data-dl="prev" title="Previous step"><i class="fa fa-step-backward"></i></button>'
				+ '<button type="button" class="btn btn-outline-secondary" data-dl="next" title="Next step"><i class="fa fa-step-forward"></i></button>'
				+ '<button type="button" class="btn btn-outline-secondary" data-dl="all"  title="Show the whole picture">Show all</button>'
				+ '</div><div class="dbx-dl-caption" style="font-size:0.85em;padding-top:3px;min-height:2.6em;max-width:700px;"></div></div>'
				+ dl.html
				+ (waitSqlList.length > 0
					? '<details class="mt-1" style="max-width:960px;"><summary style="font-size:0.85em;cursor:pointer;">'
						+ '<b>SQL: look up the wait resources</b> (what the sessions waited for, as it looks <b>now</b>: rows may have changed or been vacuumed)</summary>'
						+ '<pre class="language-sql" style="white-space:pre-wrap;margin:4px 0 0;font-size:0.8em;"><code class="language-sql" style="white-space:pre-wrap;">'
						+ escHtml(waitSqlList.join('\n\n'))
						+ '</code></pre></details>'
					: ''));

			if (typeof Prism !== 'undefined')
				$pic.find('code.language-sql').each(function() { Prism.highlightElement(this); });

			var $svg = $pic.find('svg'), nSteps = dl.steps.length, cur = 0, timer = null;
			function showStep(k) {
				cur = k;
				$svg.find('[data-step]').each(function() {
					var st = +this.getAttribute('data-step');
					this.style.opacity = (k === 0 || st <= k) ? 1 : 0.08;
					$(this).toggleClass('dbx-dl-now', k > 0 && st === k);
				});
				$svg.toggleClass('dbx-dl-cycle', k >= dl.stepCycle);
				$pic.find('.dbx-dl-caption').html(k === 0
					? 'Press <b>Play</b> to see how the deadlock happened, step by step.'
					: '<b>Step ' + k + '/' + nSteps + ':</b> ' + dl.steps[k - 1]);
			}
			function stopPlay() {
				clearInterval(timer); timer = null;
				$pic.find('[data-dl=play]').html('<i class="fa fa-play"></i> Play');
			}
			$pic.find('[data-dl]').on('click', function() {
				var what = this.getAttribute('data-dl');
				if (what === 'play' && timer === null) {
					showStep(cur === 0 || cur === nSteps ? 1 : cur + 1);
					$(this).html('<i class="fa fa-pause"></i> Pause');
					timer = setInterval(function() { if (cur >= nSteps) stopPlay(); else showStep(cur + 1); }, 2500);
					return;
				}
				stopPlay();
				if (what === 'prev') showStep(Math.max(1, cur - 1));
				if (what === 'next') showStep(Math.min(nSteps, cur + 1));
				if (what === 'all')  showStep(0);
			});
			showStep(0);
			if (opts.$modal) opts.$modal.one('hide.bs.modal', stopPlay);

			var $tip = $('#dbx-dl-tip');
			if ($tip.length === 0)
				$tip = $('<div id="dbx-dl-tip" style="position:fixed;z-index:100000;display:none;max-width:560px;padding:6px 9px;border-radius:4px;'
					+ 'background:#222;color:#eee;font-size:12px;line-height:1.35;box-shadow:0 2px 8px rgba(0,0,0,.35);pointer-events:none;"></div>').appendTo('body');
			$pic.find('[data-tip]')
				.on('mousemove', function(e) {
					$tip.html(this.getAttribute('data-tip')).show();
					var x = e.clientX + 14, y = e.clientY + 14;
					if (x + $tip.outerWidth()  > window.innerWidth)  x = Math.max(0, e.clientX - $tip.outerWidth()  - 8);
					if (y + $tip.outerHeight() > window.innerHeight) y = Math.max(0, e.clientY - $tip.outerHeight() - 8);
					$tip.css({ left: x, top: y });
				})
				.on('mouseleave', function() { $tip.hide(); });
			if (opts.$modal) opts.$modal.one('hide.bs.modal', function() { $tip.hide(); });
			if (opts.onParsed) opts.onParsed(d);
		},
		error: function(xhr) {
			$pic.html('<i>Could not draw the deadlock: ' + escHtml(xhr.status + ' ' + xhr.statusText) + '</i>');
		}
	});
}

/**
 * Render JSON from /api/postgres/deadlock-parse as an interactive SVG timeline with hover tooltips and Play steps.
 */
function postgresDeadlockSvg(d, isDark)
{
	var W = 960, MARGIN = 14, LABEL_W = 170, AFTER_W = 125, LANE_H = 34, LANE_GAP = 26, HEADER_H = 34, MAX_LANES = 8;
	var C = isDark
		? { text:'#ddd', muted:'#aaa', holdFill:'#12352c', holdLine:'#3fb58f', holdText:'#a6e6cf', waitFill:'#3d1d1d', waitLine:'#e06c6c', waitText:'#f4bcbc', arrow:'#ff6b6b', axis:'#888' }
		: { text:'#2c2c2a', muted:'#5f5e5a', holdFill:'#e1f5ee', holdLine:'#0f6e56', holdText:'#085041', waitFill:'#fcebeb', waitLine:'#a32d2d', waitText:'#791f1f', arrow:'#e24b4a', axis:'#888780' };
	var FONT = '12px sans-serif', FONT_BOLD = 'bold 13px sans-serif', FONT_SMALL = '11px sans-serif', FONT_MONO = '11px monospace';

	var esc = escHtml;
	var ctx = document.createElement('canvas').getContext('2d');
	function fit(text, width, font) {
		text = text || '';
		ctx.font = font;
		if (ctx.measureText(text).width <= width) return text;
		for (var len = text.length - 1; len > 3; len--)
			if (ctx.measureText(text.substring(0, len) + '...').width <= width) return text.substring(0, len) + '...';
		return '';
	}
	function fmtMs(v) {
		if (v < 1000)    return v + ' ms';
		if (v < 10000)   return (v / 1000).toFixed(2) + ' s';
		if (v < 60000)   return (v / 1000).toFixed(1) + ' s';
		if (v < 3600000) return Math.floor(v / 60000) + ' min ' + Math.floor((v % 60000) / 1000) + ' s';
		return Math.floor(v / 3600000) + ' h ' + Math.floor((v % 3600000) / 60000) + ' min';
	}
	function stmtHtml(p) {
		return (p.procName ? '<br><b>function:</b> ' + esc(p.procName + (p.procLine > 0 ? ' (line ' + p.procLine + ')' : '')) : '')
			+ (p.statement ? '<br><b>statement:</b><pre style="color:inherit;white-space:pre-wrap;margin:2px 0 0;font-size:11px;max-height:200px;overflow:hidden;">' + esc(p.statement) + '</pre>' : '');
	}
	function tipAttr(html) { return ' data-tip="' + esc(html) + '" style="cursor:help"'; }
	function stepAttr(n)   { return ' data-step="' + n + '"'; }

	var procs = (d.processes || []).slice(0, MAX_LANES);
	var baseTimeout = d.deadlockTimeoutMs > 0 ? d.deadlockTimeoutMs : 1000;
	var unmeasuredIdx = 0;

	var lanes = procs.map(function(p) {
		var sortWaitMs, tickLabel = null;
		if (p.waitTimeMs > 0) {
			sortWaitMs = p.waitTimeMs;
			tickLabel  = (p.waitTimeEstimated ? '~-' : '-') + fmtMs(p.waitTimeMs);
		} else {
			unmeasuredIdx++;
			var step = Math.max(50, Math.floor(baseTimeout / (procs.length + 1)));
			sortWaitMs = Math.max(50, baseTimeout - unmeasuredIdx * step);
		}
		return { proc: p, sortWaitMs: sortWaitMs, tickLabel: tickLabel };
	});

	var plotX0    = MARGIN + LABEL_W;
	var detectX   = W - MARGIN - AFTER_W;
	var plotW     = detectX - plotX0;
	var holdZoneW = Math.floor(plotW * 0.46);
	var waitZoneX = plotX0 + holdZoneW;
	var waitZoneW = detectX - waitZoneX;

	// Distinct wait moments ordered earliest first (largest sortWaitMs first)
	var waitMoments = [];
	var momentLabels = {};
	lanes.forEach(function(l) {
		if (waitMoments.indexOf(l.sortWaitMs) < 0)
			waitMoments.push(l.sortWaitMs);
		if (l.tickLabel && !momentLabels[l.sortWaitMs])
			momentLabels[l.sortWaitMs] = l.tickLabel;
	});
	waitMoments.sort(function(a, b) { return b - a; });

	function waitMomentX(msVal) {
		var idx = Math.max(0, waitMoments.indexOf(msVal));
		return waitZoneX + Math.floor(waitZoneW * (idx / (Math.max(1, waitMoments.length) + 0.6)));
	}

	lanes.forEach(function(l, i) {
		var stagger = lanes.length <= 1 ? 0 : Math.min(24 * i, Math.floor(holdZoneW / 3));
		l.xStart = plotX0 + stagger;
		l.xWait  = waitMomentX(l.sortWaitMs);
		if (l.xWait < l.xStart + 60)
			l.xWait = Math.min(detectX - 40, l.xStart + 60);
	});

	// Build step-by-step Play sequence:
	//   Phase 1: each lane acquires its initial lock (lane order)
	//   Phase 2: each lane starts waiting on its conflicting lock (earliest wait first = largest sortWaitMs)
	//   Phase 3: deadlock cycle detected -> victim aborted (40P01) -> survivors continue
	var steps = [];
	lanes.forEach(function(l) {
		l.stepHold = steps.length + 1;
		var p = l.proc;
		var holds = p.holdsText && p.holdsText !== 'running' ? p.holdsText.replace(/^holds\s+/, '') : null;
		steps.push('<b>pid ' + p.pid + '</b> runs in its transaction' + (holds ? ' and acquires lock on <b>' + esc(holds) + '</b>.' : '.'));
	});

	var waitOrder = lanes.slice().sort(function(a, b) { return b.sortWaitMs - a.sortWaitMs; });
	waitOrder.forEach(function(l) {
		l.stepWait = steps.length + 1;
		var p = l.proc;
		var durNote = p.waitTimeMs > 0
			? ' (' + (p.waitTimeEstimated ? '~' : '') + fmtMs(p.waitTimeMs) + ' before detection)'
			: '';
		steps.push('<b>pid ' + p.pid + '</b> requests <b>' + esc(p.lockMode || 'Lock') + '</b> on <b>'
			+ esc(p.displayTargetShort || p.waitTarget || '?') + '</b>' + durNote
			+ (p.blockedByPid > 0 ? ', held by <b>pid ' + p.blockedByPid + '</b>: <b>pid ' + p.pid + ' waits</b>.' : ': <b>pid ' + p.pid + ' waits</b>.'));
	});

	var stepCycle  = steps.length + 1;
	var stepVictim = steps.length + 2;
	var stepAfter  = steps.length + 3;

	var cycleEdges = lanes.filter(function(l) { return l.proc.blockedByPid > 0; })
		.map(function(l) { return 'pid ' + l.proc.pid + ' waits for pid ' + l.proc.blockedByPid; });
	steps.push('<b>Deadlock cycle:</b> ' + esc(cycleEdges.join(', ')) + ' - nobody can proceed. After <code>deadlock_timeout</code> (' + fmtMs(baseTimeout) + '), PostgreSQL\'s deadlock detector finds the cycle'
		+ (d.eventTime ? ' (detected ' + esc(d.eventTime.substring(11)) + ')' : '') + '.');

	var victims = lanes.filter(function(l) { return l.proc.victim; }).map(function(l) { return 'pid ' + l.proc.pid; });
	var others  = lanes.filter(function(l) { return !l.proc.victim; }).map(function(l) { return 'pid ' + l.proc.pid; });
	steps.push('<b>' + esc(victims.join(', ') || '?') + '</b> is aborted as the deadlock victim (<code>SQLSTATE 40P01: deadlock detected</code>), rolling back its transaction and releasing its locks.');
	if (others.length)
		steps.push('<b>' + esc(others.join(', ')) + '</b> ' + (others.length > 1 ? 'acquire their locks and continue.' : 'acquires its lock and continues.'));

	// Summary lines below the swimlanes
	var lines = [];
	lanes.forEach(function(l) {
		var p = l.proc;
		var fn = p.procName ? p.procName + (p.procLine > 0 ? ' (line ' + p.procLine + ')' : '') : null;
		lines.push({
			text: 'pid ' + p.pid + (p.victim ? ' (victim)' : '') + ': ' + (fn ? fn + ': ' : '') + (p.statement || '').replace(/\s+/g, ' ').trim(),
			tip:  '<b>pid ' + p.pid + (p.victim ? ' (victim)' : '') + '</b>' + stmtHtml(p)
		});
	});
	lanes.forEach(function(l) {
		var p = l.proc;
		if (p.waitTarget) {
			lines.push({
				text: 'lock: pid ' + p.pid + ' waits for ' + (p.lockMode || 'Lock') + ' on ' + (p.displayTarget || p.waitTarget) + ' -> blocked by pid ' + p.blockedByPid,
				tip:  '<b>Lock wait edge</b><br>waiter: <b>pid ' + p.pid + '</b><br>mode: <b>' + esc(p.lockMode || '?') + '</b>'
					+ '<br>target: <b>' + esc(p.displayTarget || p.waitTarget) + '</b>'
					+ (p.inferredTable && !p.resolvedObject ? '<br><i>(~' + esc(p.inferredTable) + ' inferred from SQL statement)</i>' : '')
					+ '<br>blocked by: <b>pid ' + p.blockedByPid + '</b>'
			});
		}
	});

	var lanesTop = MARGIN + HEADER_H;
	var axisY    = lanesTop + lanes.length * (LANE_H + LANE_GAP) - LANE_GAP + 16;
	var stmtTop  = axisY + 40;
	var H        = stmtTop + lines.length * 16 + 30;

	var s = [];
	function text(x, y, str, font, color, extra) {
		s.push('<text x="' + x + '" y="' + y + '" style="font:' + font + '" fill="' + color + '"' + (extra || '') + '>' + esc(str) + '</text>');
	}
	function bar(x, y, w, str, fill, line, color, dashed, tip, step) {
		w = Math.max(w, 2);
		s.push('<g' + tipAttr(tip) + stepAttr(step) + '><rect x="' + x + '" y="' + y + '" width="' + w + '" height="' + LANE_H + '" rx="3" fill="' + fill + '" stroke="' + line + '"'
			+ (dashed ? ' stroke-dasharray="4 3"' : '') + '/>');
		var t = fit(str, w - 10, FONT);
		if (t) text(x + 6, y + LANE_H / 2 + 5, t, FONT, color);
		s.push('</g>');
	}

	// Header
	var dbName    = d.columns && d.columns.DbName;
	var lockModes = d.columns && d.columns.LockModes;
	var hdr = (d.eventTime ? d.eventTime + '   ' : '') + (dbName ? 'database ' + dbName + '   ' : '') + (lockModes || '');
	text(MARGIN, MARGIN + 14, fit(hdr, W - 2 * MARGIN, FONT_BOLD), FONT_BOLD, C.text);

	// Lanes
	lanes.forEach(function(l, i) {
		var p = l.proc;
		l.y = lanesTop + i * (LANE_H + LANE_GAP);

		var waitInfo = p.waitTimeMs > 0
			? (p.waitTimeEstimated ? '~' + fmtMs(p.waitTimeMs) + ' (estimated from deadlock_timeout)' : fmtMs(p.waitTimeMs) + ' (measured via log_lock_waits)')
			: 'not logged (enable log_lock_waits = on for exact duration)';

		var laneTip = '<b>pid ' + p.pid + '</b>' + (p.victim ? ' <span style="color:#ff8a8a">victim (SQLSTATE 40P01)</span>' : '')
			+ '<br>user: ' + esc(p.userName || '-') + '<br>host: ' + esc(p.host || '-') + '<br>application: ' + esc(p.appName || '-')
			+ '<br>database: ' + esc(p.dbName || '-')
			+ '<br>waited: ' + esc(waitInfo)
			+ stmtHtml(p);

		s.push('<g' + tipAttr(laneTip) + '><rect x="' + MARGIN + '" y="' + l.y + '" width="' + (LABEL_W - 10) + '" height="' + LANE_H + '" fill="transparent"/>');
		text(MARGIN, l.y + 14, 'pid ' + p.pid, FONT_BOLD, C.text);
		text(MARGIN, l.y + 29, fit((p.victim ? 'victim  ' : '') + (p.appName || p.userName || ''), LABEL_W - 10, FONT_SMALL), FONT_SMALL, p.victim ? C.waitLine : C.muted);
		s.push('</g>');

		// Holds bar
		var holdsTxt = p.holdsTextShort || 'running';
		var holdsTip = '<b>pid ' + p.pid + ' ' + esc(p.holdsText || 'runs') + '</b>'
			+ '<br><span style="color:#bbb">PostgreSQL does not log the timestamp when a lock was first acquired; shown in sequence before the session starts waiting.</span>';
		bar(l.xStart, l.y, l.xWait - l.xStart, holdsTxt, C.holdFill, C.holdLine, C.holdText, false, holdsTip, l.stepHold);

		// Waits bar
		var waitDur = p.waitTimeMs > 0 ? '  (' + (p.waitTimeEstimated ? '~' : '') + fmtMs(p.waitTimeMs) + ')' : '';
		var waitsTxt = 'waits ' + (p.lockMode ? p.lockMode + ' ' : '') + 'on ' + (p.displayTargetShort || p.waitTarget || '?') + waitDur;
		var waitsTip = '<b>pid ' + p.pid + ' waits' + (p.waitTimeMs > 0 ? ' ' + (p.waitTimeEstimated ? '~' : '') + fmtMs(p.waitTimeMs) : '') + '</b>'
			+ '<br>lock mode: <b>' + esc(p.lockMode || '?') + '</b>'
			+ '<br>lock target: <b>' + esc(p.displayTarget || p.waitTarget || '-') + '</b>'
			+ (p.inferredTable && !p.resolvedObject ? '<br><i>(~' + esc(p.inferredTable) + ' inferred from SQL statement; transaction lock itself only logs XID)</i>' : '')
			+ '<br>blocked by: <b>pid ' + p.blockedByPid + '</b>'
			+ (p.waitResourceSql ? '<br><i>(SQL to inspect wait target: below the picture)</i>' : '')
			+ stmtHtml(p);
		bar(l.xWait, l.y, detectX - l.xWait, waitsTxt, C.waitFill, C.waitLine, C.waitText, true, waitsTip, l.stepWait);

		// After detection
		if (p.victim) {
			s.push('<g' + tipAttr('<b>pid ' + p.pid + ' is the deadlock victim</b><br>PostgreSQL aborts its transaction with <code>ERROR: deadlock detected (SQLSTATE 40P01)</code>, freeing its locks.') + stepAttr(stepVictim) + '>');
			text(detectX + 8, l.y + LANE_H / 2 + 5, 'aborted (40P01)', FONT, C.waitLine);
			s.push('</g>');
		} else {
			bar(detectX, l.y, AFTER_W - 10, 'continues', C.holdFill, C.holdLine, C.holdText, false,
				'<b>pid ' + p.pid + ' continues</b><br>Acquires its requested lock as soon as the victim rolls back.', stepAfter);
		}
	});

	// Arrows: waiting lane -> blocker lane
	s.push('<defs><marker id="dbx-pgdl-arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
		+ '<path d="M0,0 L10,5 L0,10 z" fill="' + C.arrow + '"/></marker></defs>');
	var arrowNo = 0;
	lanes.forEach(function(from) {
		var p = from.proc;
		if (!p.blockedByPid || p.blockedByPid === p.pid) return;
		var to = lanes.find(function(x) { return x.proc.pid === p.blockedByPid; });
		if (!to) return;

		var fromX = from.xWait + Math.min(40 + (arrowNo % 4) * 18, Math.max(10, Math.floor((detectX - from.xWait) / 2)));
		var toX   = Math.max(to.xStart + 14, to.xWait - 20 - (arrowNo % 4) * 14);
		var fromY = to.y > from.y ? from.y + LANE_H : from.y;
		var toY   = to.y > from.y ? to.y            : to.y + LANE_H;
		var tip   = '<b>pid ' + p.pid + ' blocked by pid ' + to.proc.pid + '</b>'
			+ '<br>pid ' + p.pid + ' wants <b>' + esc(p.lockMode || '?') + '</b> on <b>' + esc(p.displayTarget || p.waitTarget || '?') + '</b>, held by pid ' + to.proc.pid;

		s.push('<g class="dbx-dl-arr"' + tipAttr(tip) + stepAttr(from.stepWait || stepCycle) + '>'
			+ '<line x1="' + fromX + '" y1="' + fromY + '" x2="' + toX + '" y2="' + toY + '" stroke="transparent" stroke-width="10"/>'
			+ '<line x1="' + fromX + '" y1="' + fromY + '" x2="' + toX + '" y2="' + toY + '" stroke="' + C.arrow + '" stroke-width="1.6" marker-end="url(#dbx-pgdl-arrow)"/></g>');
		arrowNo++;
	});

	// Detection line & axis
	s.push('<line x1="' + detectX + '" y1="' + (lanesTop - 8) + '" x2="' + detectX + '" y2="' + axisY + '" stroke="' + C.axis + '" stroke-dasharray="4 4"' + stepAttr(stepCycle) + '/>');
	s.push('<line x1="' + plotX0 + '" y1="' + axisY + '" x2="' + (detectX + AFTER_W - 10) + '" y2="' + axisY + '" stroke="' + C.axis + '"/>');

	var lastLabelEnd = -1e9;
	ctx.font = FONT_SMALL;
	waitMoments.forEach(function(msVal) {
		var x   = waitMomentX(msVal);
		var lbl = momentLabels[msVal];
		s.push('<line x1="' + x + '" y1="' + (axisY - 4) + '" x2="' + x + '" y2="' + (axisY + 4) + '" stroke="' + C.axis + '"/>');
		if (lbl) {
			var w = ctx.measureText(lbl).width;
			if (x - w / 2 > lastLabelEnd + 6) {
				var whoStarted = lanes.filter(function(l) { return l.sortWaitMs === msVal; })
					.map(function(l) {
						return 'pid ' + l.proc.pid + ' started waiting' + (l.proc.waitTimeEstimated ? ' (~deadlock_timeout estimate)' : ' (measured via log_lock_waits)');
					});
				s.push('<g' + tipAttr('<b>' + esc(lbl) + '</b> before detection<br>' + whoStarted.join('<br>')) + '>');
				text(x - w / 2, axisY + 18, lbl, FONT_SMALL, C.muted);
				s.push('</g>');
				lastLabelEnd = x + w / 2;
			}
		}
	});

	var detLbl = 'detected' + (d.eventTime ? ' ' + d.eventTime.substring(11) : '');
	var detW   = ctx.measureText(detLbl).width;
	s.push('<g' + tipAttr('<b>Deadlock detected</b> ' + esc(d.eventTime || '') + '<br>After <code>deadlock_timeout</code> (' + fmtMs(baseTimeout) + '), PostgreSQL ran <code>DeadLockCheck()</code> and aborted the victim.') + stepAttr(stepCycle) + '>');
	text(Math.min(detectX - detW / 2, W - MARGIN - detW), axisY + 18, detLbl, FONT_SMALL, C.text);
	s.push('</g>');

	// Bottom summary lines
	lines.forEach(function(ln, i) {
		s.push('<g' + tipAttr(ln.tip) + '>');
		text(MARGIN, stmtTop + i * 16, fit(ln.text, W - 2 * MARGIN, FONT_MONO), FONT_MONO, C.text);
		s.push('</g>');
	});

	// Legend
	var legend = d.hasMeasuredWaitTimes
		? 'Sequence timeline (~table = inferred from SQL; measured wait times from log_lock_waits). Red = waiting. Arrow = blocked by. Hover for details.'
		: 'Sequence timeline (~time = deadlock_timeout estimate, ~table = inferred from SQL; enable log_lock_waits = on for exact wait times). Hover for details.';
	text(MARGIN, H - 10, fit(legend, W - 2 * MARGIN, FONT_SMALL), FONT_SMALL, C.muted);

	var css = '<style>'
		+ '.dbx-dl-pic [data-step]{transition:opacity .5s}'
		+ '.dbx-dl-pic .dbx-dl-now{filter:drop-shadow(0 0 4px #f5a623)}'
		+ '.dbx-dl-pic svg.dbx-dl-cycle .dbx-dl-arr line[marker-end]{stroke-width:3;stroke-dasharray:7 4;animation:cmDlFlow .7s linear infinite}'
		+ '@keyframes cmDlFlow{to{stroke-dashoffset:-11}}</style>';

	return {
		html: '<svg xmlns="http://www.w3.org/2000/svg" width="' + W + '" height="' + H + '" viewBox="0 0 ' + W + ' ' + H + '">' + css + s.join('') + '</svg>',
		steps: steps,
		stepCycle: stepCycle
	};
}

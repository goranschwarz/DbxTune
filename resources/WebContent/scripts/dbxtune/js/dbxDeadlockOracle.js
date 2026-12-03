/**
 * Oracle ORA-00060 deadlock picture: an interactive SVG swimlane timeline with hover tooltips,
 * step-by-step "Play" emulation, ROWID lookup SQL, and clear warning that ORA-00060 only rolls back
 * the victim's current statement (leaving its transaction open!).
 */

function oracleDeadlockRender($pic, input, eventTime, opts)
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
		url: '/api/oracle/deadlock-parse',
		type: 'POST',
		data: postData,
		dataType: 'json',
		success: function(d) {
			if (d.error) { $pic.html('<i>' + escHtml(d.error) + '</i>'); if (opts.onParsed) opts.onParsed(d); return; }
			var dl = oracleDeadlockSvg(d, opts.isDark);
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
						+ '<b>SQL: look up the rows waited on (ROWID / OBJECT_ID)</b> (as they look <b>now</b>)</summary>'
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

function oracleDeadlockSvg(d, isDark)
{
	var W = 960, MARGIN = 14, LABEL_W = 165, AFTER_W = 230, LANE_H = 34, LANE_GAP = 26, HEADER_H = 34, MAX_LANES = 8;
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
		if (v < 1000)  return v + ' ms';
		if (v < 10000) return (v / 1000).toFixed(2) + ' s';
		return (v / 1000).toFixed(1) + ' s';
	}
	function stmtHtml(p) {
		return (p.sqlId ? '<br><b>sql_id:</b> <code>' + esc(p.sqlId) + '</code>' : '')
			+ (p.statement ? '<br><b>statement:</b><pre style="color:inherit;white-space:pre-wrap;margin:2px 0 0;font-size:11px;max-height:200px;overflow:hidden;">' + esc(p.statement) + '</pre>' : '');
	}
	function tipAttr(html) { return ' data-tip="' + esc(html) + '" style="cursor:help"'; }
	function stepAttr(n)   { return ' data-step="' + n + '"'; }

	var procs = (d.processes || []).slice(0, MAX_LANES);
	var baseMs = 3000;
	procs.forEach(function(p) { if (p.waitTimeMs > baseMs) baseMs = p.waitTimeMs; });
	var unmeasuredIdx = 0;

	var lanes = procs.map(function(p) {
		var sortWaitMs, tickLabel = null;
		if (p.waitTimeMs > 0) {
			sortWaitMs = p.waitTimeMs;
			tickLabel  = (p.waitTimeEstimated ? '~-' : '-') + fmtMs(p.waitTimeMs);
		} else {
			unmeasuredIdx++;
			var step = Math.max(200, Math.floor(baseMs / (procs.length + 1)));
			sortWaitMs = Math.max(200, baseMs - unmeasuredIdx * step);
		}
		return { proc: p, sortWaitMs: sortWaitMs, tickLabel: tickLabel };
	});

	var plotX0    = MARGIN + LABEL_W;
	var detectX   = W - MARGIN - AFTER_W;
	var plotW     = detectX - plotX0;
	var holdZoneW = Math.floor(plotW * 0.46);
	var waitZoneX = plotX0 + holdZoneW;
	var waitZoneW = detectX - waitZoneX;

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
		var stagger = lanes.length <= 1 ? 0 : Math.min(22 * i, Math.floor(holdZoneW / 3));
		l.xStart = plotX0 + stagger;
		l.xWait  = waitMomentX(l.sortWaitMs);
		if (l.xWait < l.xStart + 55)
			l.xWait = Math.min(detectX - 40, l.xStart + 55);
	});

	var steps = [];
	lanes.forEach(function(l) {
		l.stepHold = steps.length + 1;
		var p = l.proc;
		steps.push('<b>sid ' + p.sid + '</b> runs in its transaction and ' + esc(p.holdsText || 'holds enqueue lock') + '.');
	});

	var waitOrder = lanes.slice().sort(function(a, b) { return b.sortWaitMs - a.sortWaitMs; });
	waitOrder.forEach(function(l) {
		l.stepWait = steps.length + 1;
		var p = l.proc;
		steps.push('<b>sid ' + p.sid + '</b> requests <b>' + esc(p.lockMode || '?') + '</b> on <b>'
			+ esc(p.displayTargetShort || '?') + '</b>, blocked by <b>sid ' + p.blockedBySid + '</b>.');
	});

	var stepCycle  = steps.length + 1;
	var stepVictim = steps.length + 2;
	var stepAfter  = steps.length + 3;

	steps.push('<b>Deadlock cycle:</b> After ~3 seconds of enqueue wait, Oracle wakes up, traverses the enqueue wait-for graph, and writes the <code>ORA-00060</code> trace.');
	var victims = lanes.filter(function(l) { return l.proc.victim; }).map(function(l) { return 'sid ' + l.proc.sid; });
	var others  = lanes.filter(function(l) { return !l.proc.victim; }).map(function(l) { return 'sid ' + l.proc.sid; });
	steps.push('<b>' + esc(victims.join(', ') || '?') + '</b> receives <code>ORA-00060</code>: Oracle rolls back <b>only its current statement</b> - its transaction remains <b>OPEN</b> and still holds its earlier locks until the app commits or rolls back!');
	if (others.length)
		steps.push('<b>' + esc(others.join(', ')) + '</b> ' + (others.length > 1 ? 'continue once the conflicting lock is released.' : 'continues once the conflicting lock is released.'));

	var lines = [];
	lanes.forEach(function(l) {
		var p = l.proc;
		lines.push({
			text: 'sid ' + p.sid + (p.victim ? ' (victim, ORA-00060)' : '') + (p.sqlId ? ' [sql_id=' + p.sqlId + ']' : '') + ': ' + (p.statement || '').replace(/\s+/g, ' ').trim(),
			tip:  '<b>sid ' + p.sid + (p.victim ? ' (victim)' : '') + '</b>' + stmtHtml(p)
		});
	});
	lanes.forEach(function(l) {
		var p = l.proc;
		if (p.blockedBySid > 0) {
			lines.push({
				text: 'lock: sid ' + p.sid + ' waits ' + (p.lockMode || '?') + ' on ' + (p.displayTarget || '?') + ' -> blocked by sid ' + p.blockedBySid,
				tip:  '<b>Oracle Enqueue Wait</b><br>waiter: <b>sid ' + p.sid + '</b><br>resource: <code>' + esc(p.waitResource || '?') + '</code>'
					+ '<br>mode: <b>' + esc(p.lockMode || '?') + '</b><br>target: <b>' + esc(p.displayTarget || '?') + '</b>'
					+ '<br>blocked by: <b>sid ' + p.blockedBySid + '</b>'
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

	var lockModes = d.columns && d.columns.LockModes;
	var hdr = (d.eventTime ? d.eventTime + '   ' : '') + (d.pdbName ? 'PDB ' + d.pdbName + '   ' : '') + (lockModes || '');
	text(MARGIN, MARGIN + 14, fit(hdr, W - 2 * MARGIN, FONT_BOLD), FONT_BOLD, C.text);

	lanes.forEach(function(l, i) {
		var p = l.proc;
		l.y = lanesTop + i * (LANE_H + LANE_GAP);

		var laneTip = '<b>sid ' + p.sid + (p.serial ? ',' + p.serial : '') + '</b>'
			+ (p.victim ? ' <span style="color:#ff8a8a">victim (ORA-00060 - statement rollback only!)</span>' : '')
			+ '<br>user: ' + esc(p.userName || '-') + '<br>machine: ' + esc(p.machine || '-') + '<br>program: ' + esc(p.program || '-')
			+ stmtHtml(p);

		s.push('<g' + tipAttr(laneTip) + '><rect x="' + MARGIN + '" y="' + l.y + '" width="' + (LABEL_W - 10) + '" height="' + LANE_H + '" fill="transparent"/>');
		text(MARGIN, l.y + 14, 'sid ' + p.sid + (p.serial ? ',' + p.serial : ''), FONT_BOLD, C.text);
		text(MARGIN, l.y + 29, fit((p.victim ? 'victim  ' : '') + (p.program || p.userName || ''), LABEL_W - 10, FONT_SMALL), FONT_SMALL, p.victim ? C.waitLine : C.muted);
		s.push('</g>');

		bar(l.xStart, l.y, l.xWait - l.xStart, p.holdsTextShort || 'tx open', C.holdFill, C.holdLine, C.holdText, false,
			'<b>sid ' + p.sid + ' ' + esc(p.holdsText || 'holds lock') + '</b>', l.stepHold);

		var waitsTxt = 'waits ' + (p.lockMode ? p.lockMode + ' ' : '') + 'on ' + (p.displayTargetShort || '?');
		var waitsTip = '<b>sid ' + p.sid + ' waits on enqueue</b>'
			+ '<br>resource: <code>' + esc(p.waitResource || '-') + '</code>'
			+ '<br>mode: <b>' + esc(p.lockMode || '?') + '</b>'
			+ '<br>target: <b>' + esc(p.displayTarget || '-') + '</b>'
			+ (p.noRowWait ? '<br><i>("no row" wait: check PK/Unique key collision, unindexed FK, or ITL exhaustion)</i>' : '')
			+ '<br>blocked by: <b>sid ' + p.blockedBySid + '</b>'
			+ stmtHtml(p);
		bar(l.xWait, l.y, detectX - l.xWait, waitsTxt, C.waitFill, C.waitLine, C.waitText, true, waitsTip, l.stepWait);

		if (p.victim) {
			s.push('<g' + tipAttr('<b>ORA-00060 Statement-Level Rollback!</b><br>Oracle rolls back <b>only the current statement</b> of sid ' + p.sid + '.<br><b>Warning:</b> Its transaction stays OPEN and continues holding all locks acquired by earlier statements until the application explicitly issues <code>ROLLBACK</code> or <code>COMMIT</code>!') + stepAttr(stepVictim) + '>');
			text(detectX + 6, l.y + LANE_H / 2 + 4, 'stmt rolled back (ORA-00060) - tx open!', FONT_SMALL, C.waitLine);
			s.push('</g>');
		} else {
			bar(detectX, l.y, AFTER_W - 14, 'continues', C.holdFill, C.holdLine, C.holdText, false,
				'<b>sid ' + p.sid + ' continues</b><br>Proceeds once the conflicting lock is released.', stepAfter);
		}
	});

	s.push('<defs><marker id="dbx-oradl-arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">'
		+ '<path d="M0,0 L10,5 L0,10 z" fill="' + C.arrow + '"/></marker></defs>');
	var arrowNo = 0;
	lanes.forEach(function(from) {
		var p = from.proc;
		if (!p.blockedBySid || p.blockedBySid === p.sid) return;
		var to = lanes.find(function(x) { return x.proc.sid === p.blockedBySid; });
		if (!to) return;

		var fromX = from.xWait + Math.min(36 + (arrowNo % 4) * 16, Math.max(10, Math.floor((detectX - from.xWait) / 2)));
		var toX   = Math.max(to.xStart + 14, to.xWait - 18 - (arrowNo % 4) * 14);
		var fromY = to.y > from.y ? from.y + LANE_H : from.y;
		var toY   = to.y > from.y ? to.y            : to.y + LANE_H;
		var tip   = '<b>sid ' + p.sid + ' blocked by sid ' + to.proc.sid + '</b>'
			+ '<br>sid ' + p.sid + ' wants <b>' + esc(p.lockMode || '?') + '</b> on <b>' + esc(p.displayTarget || '?') + '</b>';

		s.push('<g class="dbx-dl-arr"' + tipAttr(tip) + stepAttr(from.stepWait || stepCycle) + '>'
			+ '<line x1="' + fromX + '" y1="' + fromY + '" x2="' + toX + '" y2="' + toY + '" stroke="transparent" stroke-width="10"/>'
			+ '<line x1="' + fromX + '" y1="' + fromY + '" x2="' + toX + '" y2="' + toY + '" stroke="' + C.arrow + '" stroke-width="1.6" marker-end="url(#dbx-oradl-arrow)"/></g>');
		arrowNo++;
	});

	s.push('<line x1="' + detectX + '" y1="' + (lanesTop - 8) + '" x2="' + detectX + '" y2="' + axisY + '" stroke="' + C.axis + '" stroke-dasharray="4 4"' + stepAttr(stepCycle) + '/>');
	s.push('<line x1="' + plotX0 + '" y1="' + axisY + '" x2="' + (detectX + AFTER_W - 14) + '" y2="' + axisY + '" stroke="' + C.axis + '"/>');

	var lastLabelEnd = -1e9;
	ctx.font = FONT_SMALL;
	waitMoments.forEach(function(msVal) {
		var x   = waitMomentX(msVal);
		var lbl = momentLabels[msVal];
		s.push('<line x1="' + x + '" y1="' + (axisY - 4) + '" x2="' + x + '" y2="' + (axisY + 4) + '" stroke="' + C.axis + '"/>');
		if (lbl) {
			var w = ctx.measureText(lbl).width;
			if (x - w / 2 > lastLabelEnd + 6) {
				s.push('<g' + tipAttr('<b>' + esc(lbl) + '</b> before detection') + '>');
				text(x - w / 2, axisY + 18, lbl, FONT_SMALL, C.muted);
				s.push('</g>');
				lastLabelEnd = x + w / 2;
			}
		}
	});

	var detLbl = 'detected' + (d.eventTime ? ' ' + d.eventTime.substring(11) : '');
	var detW   = ctx.measureText(detLbl).width;
	s.push('<g' + tipAttr('<b>ORA-00060 detected</b> ' + esc(d.eventTime || '')) + stepAttr(stepCycle) + '>');
	text(Math.min(detectX - detW / 2, W - MARGIN - detW), axisY + 18, detLbl, FONT_SMALL, C.text);
	s.push('</g>');

	lines.forEach(function(ln, i) {
		s.push('<g' + tipAttr(ln.tip) + '>');
		text(MARGIN, stmtTop + i * 16, fit(ln.text, W - 2 * MARGIN, FONT_MONO), FONT_MONO, C.text);
		s.push('</g>');
	});

	var legend = 'Oracle ORA-00060: only the victim\'s STATEMENT is rolled back - its transaction stays OPEN and keeps earlier locks until COMMIT/ROLLBACK! Hover for details.';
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

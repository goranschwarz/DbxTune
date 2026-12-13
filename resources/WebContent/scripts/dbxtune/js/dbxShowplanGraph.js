/**
 * dbxShowplanGraph.js — layout/rendering plumbing shared by the ASE and SQL Server Showplan renderers.
 *
 * dbxShowplanSqlServer.js was built as a copy of dbxShowplanAse.js ("copy now, extract later"), and
 * both have been independently bugfixed many times since. This module holds the pieces that are
 * provably IDENTICAL in both - so a fix lands once instead of twice, and the two can no longer
 * silently drift apart.
 *
 * What lives here is deliberately limited to code with ZERO vendor knowledge: it never looks at a
 * node's fields, only at the rendered DOM, and takes the renderer's CSS class prefix as a parameter.
 * Anything that differs between the two renderers - parsing, icons, findings rules, connector
 * thickness/tooltips - deliberately stays in each renderer file.
 *
 * Vendor-specific by design, NOT candidates for this module:
 *   - drawConnectorLines(): SQL Server's version grew row-scaled line thickness, per-thickness
 *     arrowheads and hover tooltips (with wider invisible hit paths); ASE's draws fixed 1.5px lines
 *     with a single arrowhead and no tooltips. Converging those is a deliberate behaviour change for
 *     ASE, not a refactor - so it is not forced into a shared implementation here.
 *
 * Loaded BEFORE dbxShowplanAse.js / dbxShowplanSqlServer.js / dbxShowplanOracle.js (graph.html,
 * ShowplanAseServlet, ShowplanSqlServerServlet, ShowplanOracleServlet). Each renderer keeps thin
 * same-named local wrappers that pass their own prefix, so the (many) existing call sites inside
 * those files stay untouched. (The Oracle renderer, the third one, calls these functions directly.)
 */

/**
 * DbxShowplanTheme — light/dark colours for ALL Showplan UI (plan dialogs, both renderers, node panels,
 * Properties pane, findings, LLM advice, table info). Lives here because this file is loaded FIRST on every
 * page that shows plans (graph.html, ShowplanSqlServerServlet, ShowplanAseServlet).
 *
 * All colours are CSS variables (--sp-*): the light values below are exactly the colours the code used before
 * (so light mode looks unchanged), the dark values apply when <html> has the class 'dbx-sp-dark'. Setting the class
 * on <html> (not on the dialog) means panels/tooltips appended to <body> (node panels, qp.js tooltip clones) follow too.
 *
 * Dark is:  the Showplan's own Theme choice in the plan dialog header (Light / Dark), else (Auto) the page:
 *           graph.html -> its own colour scheme (window._colorSchema, from dbxTheme.js)
 *           other pages -> dbxTheme.js (<html data-theme="dark">)
 */
window.DbxShowplanTheme = (function () {

	var PALETTE = [
		// name               light        dark
		['text',             '#212529',   '#e9ecef'],
		['text-1',           '#444',      '#dee2e6'],
		['text-2',           '#555',      '#ced4da'],
		['text-3',           '#666',      '#b8bfc6'],
		['text-4',           '#777',      '#a3abb3'],
		['text-5',           '#888',      '#939ba3'],
		['text-6',           '#999',      '#7d868f'],
		['text-7',           '#aaa',      '#6c757d'],
		['bg',               '#fff',      '#22272e'],   // node boxes, cards
		['bg-2',             '#fafafa',   '#1c2025'],   // sections, statement box
		['bg-btn',           '#f0f0f0',   '#2b3035'],
		['bg-3',             '#e4e4e4',   '#343a40'],
		['bg-track',         '#eee',      '#343a40'],
		['bg-code',          '#f4f4f4',   '#1a1d21'],
		['border',           '#d0d0d0',   '#3a414b'],
		['border-2',         '#e2e2e2',   '#30363d'],
		['border-btn',       '#bbb',      '#555c63'],
		['node-border',      '#999',      '#6c757d'],
		['stmt-border',      '#7a7a7a',   '#adb5bd'],
		['edge',             '#8a8a8a',   '#7d868f'],   // connector lines/arrows
		['edge-2',           '#b0b0b0',   '#5c636a'],   // tree lines between boxes
		['edge-ns',          '#c3d0de',   '#3d5570'],   // connector into a "not started yet" branch
		['edge-dead',        '#cfcfcf',   '#4a5058'],   // connector into a never executed branch
		['dash',             '#c6c6c6',   '#555c63'],
		['hatch',            'rgba(130,130,130,0.16)', 'rgba(160,160,160,0.14)'],
		['err',              '#c0392b',   '#ff6b5e'],
		['err-bg',           '#fdf1f0',   '#3a1c1a'],
		['err-2',            '#b71c1c',   '#ff8a80'],
		['warn-border',      '#d9a24a',   '#d9a24a'],
		['warn-bg',          '#fff8ec',   '#33291a'],
		['warn-text',        '#a8500f',   '#f0a35e'],
		['warn-text-2',      '#b45309',   '#f5b35c'],
		['warn-text-3',      '#a3690a',   '#e0b050'],
		['sel',              '#4a90d9',   '#5aa2ef'],
		['sel-bg',           '#eef5fc',   '#1a2b40'],
		['blue',             '#2a6ebb',   '#74b3ff'],
		['blue-2',           '#2a6f97',   '#7cc0e8'],
		['info',             '#1565c0',   '#74b3ff'],
		['tt-bg',            '#fffef5',   '#2b2a22'],   // node hover/pinned panel
		['tt-border',        '#c9b98a',   '#6b6040'],
		['tt-sep',           '#e6dcb8',   '#4d4630'],
		['tt-text',          '#6b5f3d',   '#cfc6a6'],
		['tt-muted',         '#9a8f6d',   '#a39a7c'],
		['ns-bg',            '#fbfcfe',   '#1c2530'],   // "not started yet" nodes (live plans)
		['ns-border',        '#9fb4cc',   '#4a6b8a'],
		['ns-text',          '#6b7a8c',   '#9fb4cc'],
		['ns-note',          '#4a6b8a',   '#9fb4cc'],
		['chip',             '#707070',   '#5c636a'],
		['bg-4',             '#f8f8f8',   '#22272e'],
		['border-3',         '#ccc',      '#555c63'],
		['sep',              '#e0e0e0',   '#333'],
		['grid',             'rgba(0,0,0,0.08)', 'rgba(255,255,255,0.08)'],   // chart grid lines
		['err-3',            '#a33',      '#ff8a80'],
		['link',             '#3a7bc8',   '#74b3ff'],
		['hdr-blue',         '#555',      '#9ecbff'],   // ASE runtime section headers
		// findings: severity colours (dark values = the ones dbxShowplan.js used for graph.html dark before)
		['sev-err-bg',       '#fff0f0',   '#3b1111'],
		['sev-warn-bg',      '#fffbeb',   '#2e2000'],
		['sev-info-bg',      '#eff6ff',   '#0d1f3c'],
		['sev-err-border',   '#f87171',   '#c62828'],
		['sev-warn-border',  '#fbbf24',   '#b45309'],
		['sev-info-border',  '#93c5fd',   '#1565c0'],
		// plan-type chips (Actual / Estimated / Live)
		['ok-chip-bg',       '#d1fae5',   '#12372a'],
		['ok-chip-text',     '#065f46',   '#6ee7b7'],
		['ok-chip-border',   '#6ee7b7',   '#1f6b4f'],
		['warn-chip-bg',     '#fff3cd',   '#3a2e0c'],
		['warn-chip-text',   '#7c4a00',   '#ffd766'],
		['warn-chip-border', '#ffc107',   '#8a6d00'],
		['est-chip-bg',      '#fef9c3',   '#3a360c'],
		['est-chip-text',    '#713f12',   '#fde047'],
		['est-chip-border',  '#fde047',   '#7a6a10'],
		['shadow',           'rgba(0,0,0,0.08)', 'rgba(0,0,0,0.5)'],
		['shadow-2',         'rgba(0,0,0,0.3)',  'rgba(0,0,0,0.6)'],
		// overview map (minimap) of a big plan
		['mm-bg',            'rgba(255,255,255,0.80)', 'rgba(34,39,46,0.82)'],
		['mm-border',        'rgba(0,0,0,0.18)',       'rgba(255,255,255,0.18)'],
		['mm-node',          '#9aa4b1',   '#6c7785'],
		['mm-view',          'rgba(74,144,217,0.16)',  'rgba(90,162,239,0.18)']
	];

	function injectCss() {
		if (document.getElementById('dbx-sp-theme-css')) return;
		var light = PALETTE.map(function (p) { return '  --sp-' + p[0] + ': ' + p[1] + ';'; }).join('\n');
		var dark  = PALETTE.map(function (p) { return '  --sp-' + p[0] + ': ' + p[2] + ';'; }).join('\n');
		var style = document.createElement('style');
		style.id = 'dbx-sp-theme-css';
		style.textContent = ':root {\n' + light + '\n}\n:root.dbx-sp-dark {\n' + dark + '\n}\n';
		document.head.appendChild(style);
	}

	/** Should the Showplan UI be dark right now? */
	/** The page's scheme */
	function pageDark() {
		if (typeof window._colorSchema === 'string')   // graph.html
			return window._colorSchema === 'dark';
		return document.documentElement.getAttribute('data-theme') === 'dark';   // dbxTheme.js pages
	}

	/** The Showplan's own Theme choice (dialog header dropdown, see mountSwitch()): 'light' | 'dark' | null (= Auto) */
	var PM_KEY = 'showplan';
	function override() {
		var v = null;
		try { v = window.localStorage.getItem('dbxtune.panelTheme.' + PM_KEY); } catch (e) {}
		return (v === 'light' || v === 'dark') ? v : null;
	}

	/** Dark right now: the Showplan's own choice, else the page's scheme */
	function isDark() {
		var o = override();
		return o ? o === 'dark' : pageDark();
	}

	/**
	 * Call when a plan dialog / panel is shown: sets the palette (class on <html>) and Bootstrap's own theme on
	 * the given element (modal chrome, buttons, form controls inside it).
	 * @param el  DOM element or jQuery object (optional)
	 */
	function apply(el) {
		injectCss();
		var dark = isDark();
		document.documentElement.classList.toggle('dbx-sp-dark', dark);
		var node = el && el.jquery ? el[0] : el;
		if (node && node.setAttribute) {
			node.setAttribute('data-bs-theme', dark ? 'dark' : 'light');
			node.setAttribute('data-dbx-sp-themed', '');   // found again if the theme changes while it is open
		}
		return dark;
	}

	/** Colour value of a palette variable right now (for canvas drawing, e.g. Chart.js, which cannot use var()) */
	function color(name) {
		injectCss();
		return getComputedStyle(document.documentElement).getPropertyValue('--sp-' + name).trim();
	}

	/** Re-apply to everything that is themed (open dialogs, node panels) */
	function applyAll() {
		apply();
		document.querySelectorAll('[data-dbx-sp-themed]').forEach(function (e) { apply(e); });
		if (window.DbxShowplanGraph) DbxShowplanGraph.minimapRedrawAll();   // canvas colours are read when drawing
	}

	/**
	 * Put the Showplan's own [Theme ▾] dropdown (Auto / Light / Dark, DbxTheme.panelMode) in a dialog header,
	 * so only the Showplan can be switched. One shared choice for all Showplan UI; Auto = same as the page.
	 * @param el  mount element or selector (nothing happens on pages without dbxTheme.js)
	 */
	var switches = [];
	function mountSwitch(el) {
		if (!(window.DbxTheme && DbxTheme.panelMode)) return;
		switches.push(DbxTheme.panelMode({ key: PM_KEY, mount: el, apply: function () { applyAll(); } }));
	}
	/** Update the dropdown icons (the choice may have been changed in another plan dialog) */
	function refreshSwitches() {
		switches.forEach(function (sw) { sw.refresh(); });
	}

	injectCss();

	// Theme switched while a plan dialog is open (dbxTheme.js navbar switch / OS change): re-apply to the open ones
	if (window.DbxTheme && DbxTheme.onChange) {
		DbxTheme.onChange(function () { applyAll(); });
	}

	return { isDark: isDark, apply: apply, color: color, mountSwitch: mountSwitch, refreshSwitches: refreshSwitches };
})();

window.DbxShowplanGraph = (function () {

	// Walks the parsed-plan node tree (the {op, props, metrics, children} model built by
	// parseXml()/parseText() - not the rendered DOM tree, see drawConnectorLines() for that),
	// invoking fn(node) for every node.
	function walkPlanNodes(root, fn) {
		fn(root);
		if (root.children) root.children.forEach(function (child) { walkPlanNodes(child, fn); });
	}

	// Sorting by VA (above) fixed the "sometimes matches, sometimes doesn't" complaint, but exposed a
	// separate structural issue: whichever child block-stacks SECOND in a table cell starts only after
	// the FIRST child's full natural height - and for a "continuing chain" child, that natural height
	// is its entire recursive subtree (the chain's own <li> is itself a nested table whose row height
	// is the max of its own box and ITS children-cell, recursively all the way down), not just its own
	// box. So when the chain sorts before its sibling leaf (chain VA < leaf VA - common), the leaf gets
	// pushed hundreds of pixels down by a subtree that actually extends sideways (into deeper table
	// columns), not down in this column at all - "why can't 26 sit just below 25 instead of trailing
	// the entire subtree" was exactly this.
	//
	// Fix: a leaf has no children of its own, so it doesn't need to participate in that block-stacking
	// flow at all. Pull it out of flow (position:absolute) and place it in a small band sized from
	// real measured box heights (box height isn't fixed - it grows with an optional subtitle/metric
	// line), so the visual gap depends only on the leaf's own small size, never on how deep the OTHER
	// sibling's chain continues.
	//
	// First version of this always tucked every leaf into a band at the very TOP of the cell,
	// regardless of VA - which silently undid the renderer's own sibling-order pass for exactly the joins it mattered
	// most for: when the continuing chain has the LOWER VA (chain executes first - the common case),
	// tucking the leaf above it put the HIGHER VA operator physically higher on screen, the opposite
	// of "lower VA reads first" (caught by the user comparing against the VA badges directly). Fixed
	// by tucking relative to the chain's own position instead of unconditionally to the top: a leaf
	// that VA-sorts BEFORE the chain tucks into a band above it (as before); a leaf that VA-sorts
	// AFTER the chain tucks into a band starting right below the chain's OWN box - specifically its
	// own small box height, not its full recursive subtree height (measured separately: the chain
	// li's natural height reflects its whole subtree per the comment above, but .<prefix>-box itself,
	// one level in, is never stretched - see the .<prefix>-box-cell comment above in the CSS block).
	// Either way the chain still flows normally and still needs its full natural subtree height
	// reserved in the cell - only the LEAF's position is decoupled from that height, never the
	// chain's own layout. Horizontal mode only for now - vertical mode's transposed table-row/
	// table-cell structure would need mirrored left/right positioning instead of top, not yet done.
	function tuckLeavesNearParent(treeEl, prefix) {
		var GAP = 9; // matches the li > ul > li margin in the CSS above
		treeEl.querySelectorAll('li').forEach(function (li) {
			var ul = li.querySelector(':scope > ul');
			if (!ul) return;
			var kids = Array.prototype.slice.call(ul.children); // already sibling-sorted by the renderer, see the renderer's own sibling-order pass
			var leafKids = [], nonLeafKids = [];
			kids.forEach(function (k) {
				(k.querySelectorAll(':scope > ul > li').length === 0 ? leafKids : nonLeafKids).push(k);
			});
			// Only handle the common "one chain, one or more leaves" shape - a node with 2+ continuing
			// children is the separate "balanced" case (see the renderer's own sibling-order pass's comment), where
			// every child's full subtree height genuinely is needed to avoid its descendants colliding
			// with a sibling's, so it's left on normal block-stacking untouched.
			if (!leafKids.length || nonLeafKids.length !== 1) return;
			var chainLi = nonLeafKids[0];
			var chainIndex = kids.indexOf(chainLi);

			ul.style.position = 'relative';
			// A CSS-absolutely-positioned child is placed relative to its containing block's PADDING
			// edge, not its content edge - so "left: 0" here would land the leaf flush against the
			// padding edge, i.e. INSIDE the ul's own padding-left, undoing that padding rather than
			// respecting it. Reading the real computed value (rather than hardcoding the CSS's 40px)
			// keeps this from silently drifting out of sync if that padding-left ever changes.
			var stepLeft = window.getComputedStyle(ul).paddingLeft || '0px';
			var maxLeafWidth = 0;

			function tuck(leafLi, top) {
				var box = leafLi.querySelector(':scope > .' + prefix + '-box-cell > .' + prefix + '-box');
				if (!box) return 76;
				var rect = box.getBoundingClientRect();
				maxLeafWidth = Math.max(maxLeafWidth, rect.width);
				leafLi.style.position = 'absolute';
				leafLi.style.top = top + 'px';
				leafLi.style.left = stepLeft;
				leafLi.style.margin = '0';
				return rect.height;
			}

			var beforeChain = kids.slice(0, chainIndex).filter(function (k) { return leafKids.indexOf(k) >= 0; });
			var afterChain  = kids.slice(chainIndex + 1).filter(function (k) { return leafKids.indexOf(k) >= 0; });

			var offset = 0;
			beforeChain.forEach(function (leafLi) { offset += tuck(leafLi, offset) + GAP; });
			// Reserves exactly the "before" leaves' own height for them, so the (still block-flowing)
			// chain starts right after that small band instead of unconditionally at the cell's top.
			ul.style.paddingTop = offset + 'px';

			var chainOwnBox = chainLi.querySelector(':scope > .' + prefix + '-box-cell > .' + prefix + '-box');
			var chainOwnHeight = chainOwnBox ? chainOwnBox.getBoundingClientRect().height : 76;
			var afterOffset = offset + chainOwnHeight + GAP;
			afterChain.forEach(function (leafLi) { afterOffset += tuck(leafLi, afterOffset) + GAP; });

			// A tucked leaf's box width (up to the CSS max-width, driven by however long its label
			// text is) no longer feeds into the native table's own column-width calculation once it's
			// pulled out of flow via position:absolute - only the chain's own (possibly narrower) box
			// still does. So if some tucked leaf is wider than the chain's own box, the chain's OWN
			// children (one column further right) would otherwise start too close and visually collide
			// with that wider tucked sibling. Widen the gap before the chain's own children by exactly
			// the excess to compensate - the chain's own box position/width is untouched, only where
			// ITS children begin shifts right.
			var chainOwnWidth = chainOwnBox ? chainOwnBox.getBoundingClientRect().width : 0;
			if (maxLeafWidth > chainOwnWidth) {
				var chainChildrenUl = chainLi.querySelector(':scope > ul');
				if (chainChildrenUl) {
					var chainStep = parseFloat(window.getComputedStyle(chainChildrenUl).paddingLeft) || 0;
					chainChildrenUl.style.paddingLeft = (chainStep + (maxLeafWidth - chainOwnWidth)) + 'px';
				}
			}

			// The perpendicular half of the same problem, and the counterpart of the vertical
			// version's minWidth compensation further down.
			//
			// An after-tucked leaf is pulled out of flow entirely (position:absolute), so nothing in
			// normal flow reports how far DOWN it actually reaches. Left alone, this <ul> auto-sizes
			// to its in-flow content only (the chain), and that shorter height propagates up to this
			// node's own <li> and on to ITS parent - which then stacks the NEXT SIBLING BRANCH as if
			// this subtree ended higher than it visually does, dropping that branch's boxes straight
			// on top of the tucked leaf.
			//
			// Found by measuring, not by eye: a sweep over html-query-plan's 55-plan corpus checking
			// every pair of boxes for intersection flagged exactly one case - a Clustered Index Scan
			// (node 18) tucked under one branch of "what is my accepted answer percentage rate.sqlplan"
			// landing underneath an Index Seek (node 34) from the next branch. Reserving the real
			// measured extent fixes it and leaves every other plan's layout untouched.
			//
			// The reservation goes on the <li> (display:table), NOT on the <ul> (display:table-cell):
			// CSS leaves the effect of min-height on a table-cell undefined, and browsers duly ignore
			// it - verified here by setting it and watching the overlap survive unchanged. min-height
			// on the table box itself is honoured. This is also exactly what the vertical version
			// below does with min-width, on its own axis.
			if (afterChain.length) {
				var ulTop = ul.getBoundingClientRect().top;
				var lowest = 0;
				afterChain.forEach(function (leafLi) {
					lowest = Math.max(lowest, leafLi.getBoundingClientRect().bottom - ulTop);
				});
				var curMinHeight = parseFloat(window.getComputedStyle(li).minHeight) || 0;
				li.style.minHeight = Math.max(curMinHeight, Math.ceil(lowest)) + 'px';
			}
		});
	}

	// Mirrors tuckLeavesNearParent() above for vertical (top-to-bottom) mode's transposed table-row/
	// table-cell structure: siblings sit side by side (left-to-right) instead of stacked top-to-bottom,
	// so the same bug shows up rotated 90 degrees - a leaf's table-CELL used to start only after the
	// chain sibling's full subtree WIDTH (a deep chain fans out into many cells further down and can be
	// very wide), pushing a small leaf box far to the right of where it actually connects, with a big
	// empty gap in between (reported directly by the user pointing at exactly this on a real render:
	// "move right operator closer to the left operator"). Same fix, same two axes swapped: pull the
	// leaf out of the table-row's cell flow via position:absolute and place it in a small band sized
	// from the chain's own (not its subtree's) measured box width, tucked left of the chain if the
	// leaf's VA sorts before it, right of the chain (starting right after the chain's own box width,
	// not its subtree width) otherwise.
	function tuckLeavesNearParentVertical(treeEl, prefix) {
		var GAP = 9;
		// Unlike the horizontal version, a chain's box POSITION here depends on its own cell's width
		// (it's centered within it, per the caption-based CSS above), which in turn depends on whether
		// ITS OWN children have already been tucked - so processing has to go bottom-up (descendants
		// before ancestors), not top-down: querySelectorAll() returns document/pre-order (ancestors
		// first), so every ancestor-descendant pair's order is simply reversed by reversing the whole
		// list, without needing a real tree walk.
		Array.prototype.slice.call(treeEl.querySelectorAll('li')).reverse().forEach(function (li) {
			var ul = li.querySelector(':scope > ul');
			if (!ul) return;
			var kids = Array.prototype.slice.call(ul.children); // already sibling-sorted by the renderer, see the renderer's own sibling-order pass
			var leafKids = [], nonLeafKids = [];
			kids.forEach(function (k) {
				(k.querySelectorAll(':scope > ul > li').length === 0 ? leafKids : nonLeafKids).push(k);
			});
			// Same restriction as the horizontal version - only the common "one chain, one or more
			// leaves" shape; 2+ continuing children is left on normal table-row flow untouched.
			if (!leafKids.length || nonLeafKids.length !== 1) return;
			var chainLi = nonLeafKids[0];
			var chainIndex = kids.indexOf(chainLi);

			ul.style.position = 'relative';
			var ulRect = ul.getBoundingClientRect();
			// Every normal (non-tucked) cell in this row gets its vertical offset from its own CSS
			// padding-top (40px, set via ".<prefix>-tree.<prefix>-compact-v li > ul > li"), not from the
			// row itself - reading it from the chain cell (which stays untouched, still a real table
			// cell throughout) keeps a tucked leaf's own top offset in sync with that CSS value instead
			// of hardcoding it.
			var stepTop = window.getComputedStyle(chainLi).paddingTop || '0px';
			var maxLeafHeight = 0;

			function tuck(leafLi, leftRel) {
				var box = leafLi.querySelector(':scope > .' + prefix + '-box-cell > .' + prefix + '-box');
				if (!box) return 130;
				var rect = box.getBoundingClientRect();
				maxLeafHeight = Math.max(maxLeafHeight, rect.height);
				leafLi.style.position = 'absolute';
				leafLi.style.left = leftRel + 'px';
				leafLi.style.top = stepTop;
				leafLi.style.padding = '0';
				return rect.width;
			}

			var beforeChain = kids.slice(0, chainIndex).filter(function (k) { return leafKids.indexOf(k) >= 0; });
			var afterChain  = kids.slice(chainIndex + 1).filter(function (k) { return leafKids.indexOf(k) >= 0; });

			var offset = 0;
			beforeChain.forEach(function (leafLi) { offset += tuck(leafLi, offset) + GAP; });
			// Reserves exactly the "before" leaves' own width for them, so the (still normal-flow) chain
			// cell starts right after that small band instead of unconditionally at the row's left edge.
			// Has to go on the CHAIN CELL, not the row (`ul`, display:table-row) - padding on a table-row
			// isn't rendered at all per the CSS table model (unlike the horizontal version's equivalent,
			// which targets a table-CELL where padding does apply).
			if (offset > 0) {
				// The chain cell was processed before this one (bottom-up), and may already have reserved a
				// min-width for its OWN after-tucked leaves (see below). Under box-sizing:border-box - which
				// Bootstrap sets on everything - min-width INCLUDES the padding, so the padding added here
				// would be taken out of that reservation: the cell stays as wide as it was, its content gets
				// narrower by `offset`, and the chain's tucked leaf ends up in the next branch's column
				// (found on an Oracle plan: a full scan tucked beside a nested loop's first child, drawn on
				// top of the index scan of the neighbouring branch). So the reservation grows with the padding.
				var chainStyle = window.getComputedStyle(chainLi);
				var padBefore  = parseFloat(chainStyle.paddingLeft) || 0;
				var reserved   = parseFloat(chainLi.style.minWidth);
				chainLi.style.paddingLeft = offset + 'px';
				if (!isNaN(reserved) && chainStyle.boxSizing === 'border-box')
					chainLi.style.minWidth = (reserved + offset - padBefore) + 'px';
			}

			// The chain's own box is CENTERED (a caption, ".<prefix>-compact-v li > .<prefix>-box-cell")
			// over its own cell's FULL width - which is sized to fit its entire subtree, not just its own
			// box, and can be far wider once its descendants fan out. So unlike the horizontal version
			// (whose box-cells are never centered, always flush), the chain's box left/right edges can't
			// be derived by arithmetic from its own width alone - unaccounted centering silently ate part
			// of the intended gap and let the first after-tucked leaf overlap the chain's box. Measure the
			// real rendered edges directly instead, after the before-chain reservation above (which shifts
			// the chain, and everything centered inside it, right by `offset`).
			var chainOwnBox = chainLi.querySelector(':scope > .' + prefix + '-box-cell > .' + prefix + '-box');
			var chainRect = chainOwnBox ? chainOwnBox.getBoundingClientRect() : null;
			var afterOffset = chainRect ? (chainRect.right - ulRect.left + GAP) : (offset + 130 + GAP);
			afterChain.forEach(function (leafLi) { afterOffset += tuck(leafLi, afterOffset) + GAP; });

			// After-tucked leaves are pulled out of flow entirely (position:absolute), so - unlike the
			// before-tucked band, which stays accounted for via the real padding-left set on chainLi
			// above - nothing in normal flow reports how far right they actually reach. Left alone, this
			// node's own <li> (itself a table, per the CSS above) auto-sizes to only its in-flow content
			// (the chain's own subtree) and reports that narrower width to ITS OWN parent's row - which
			// then positions the NEXT sibling column (an entirely unrelated branch) as if this node were
			// only that narrow, letting it overlap the tucked leaf sticking out past it. Reported live by
			// the user on the real dialog: two unrelated "Index Scan" boxes rendered stacked on top of
			// each other. Force this node's own reported width to cover the true rightmost extent.
			if (afterChain.length) {
				// afterOffset is measured from the left edge of the children row, which is the CONTENT of
				// this cell. Under box-sizing:border-box min-width also has to cover the cell's own padding
				// (6px on each side for a cell with siblings), or the last few pixels of the leaf stick out.
				var liStyle = window.getComputedStyle(li);
				var ownPad  = liStyle.boxSizing === 'border-box'
					? (parseFloat(liStyle.paddingLeft) || 0) + (parseFloat(liStyle.paddingRight) || 0) : 0;
				var curMinWidth = parseFloat(liStyle.minWidth) || 0;
				li.style.minWidth = Math.max(curMinWidth, afterOffset + ownPad) + 'px';
			}

			// Mirrors the horizontal version's width-collision compensation, on the perpendicular axis:
			// a tucked leaf's HEIGHT no longer feeds into this row's natural height once pulled out of
			// flow, so a leaf taller than the chain's own box could otherwise have its bottom edge run
			// into the chain's OWN children (the next row down, whose top offset is only sized from the
			// chain cell's natural height). Push that next row down by the excess when needed.
			var chainOwnHeight = chainRect ? chainRect.height : 0;
			if (maxLeafHeight > chainOwnHeight) {
				var chainChildrenUl = chainLi.querySelector(':scope > ul');
				if (chainChildrenUl) {
					var extra = maxLeafHeight - chainOwnHeight;
					Array.prototype.forEach.call(chainChildrenUl.children, function (cellLi) {
						var curPad = parseFloat(window.getComputedStyle(cellLi).paddingTop) || 0;
						cellLi.style.paddingTop = (curPad + extra) + 'px';
					});
				}
			}
		});
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Hover / pinned detail panel
	//
	// Originally each renderer appended the panel INSIDE its own box, positioned with CSS
	// (top:100%) and flipped upward when it would run off the bottom. That is simple but the panel
	// is then clipped by the diagram's own scroll container, and a long panel near the bottom has no
	// way to be read at all. The SQL Server renderer moved to a fixed-position overlay attached to
	// <body>, clamped into the viewport - strictly better, and now shared so ASE gets it too.
	//
	// The cost of leaving the box's coordinate space is that a fixed panel no longer travels with the
	// diagram, so scrolling/resizing has to be handled explicitly - see reposition() below.
	//
	// A factory rather than a singleton: each renderer supplies its own class prefix and its own
	// panel-content builder, and gets its own registry, so two renderers loaded on the same page
	// (graph.html loads both) can never close each other's panels.
	// ─────────────────────────────────────────────────────────────────────────

	function createPanelSystem(cfg) {
		var prefix     = cfg.prefix;
		var buildPanel = cfg.buildPanel;
		var openPanels = [];            // { $panel, boxEl, pinned }
		var listenersBound = false;
		var GAP = 6;

		/** Place a panel just below its box, flipping above / clamping to stay fully on screen. */
		function position($panel, boxEl) {
			var r = boxEl.getBoundingClientRect();
			// Measure before placing - the panel's size depends on its content.
			var pw = $panel[0].offsetWidth;
			var ph = $panel[0].offsetHeight;

			var top = r.bottom + GAP;
			if (top + ph > window.innerHeight - GAP) {
				var above = r.top - ph - GAP;
				// Prefer opening upward; if it does not fit either way, clamp to the viewport so the top
				// of the panel is always readable rather than letting it run off the bottom.
				top = (above >= GAP) ? above : Math.max(GAP, window.innerHeight - ph - GAP);
			}
			var left = r.left + (r.width / 2) - (pw / 2);
			left = Math.max(GAP, Math.min(left, window.innerWidth - pw - GAP));

			$panel.css({ left: Math.round(left) + 'px', top: Math.round(top) + 'px' });
		}

		/**
		 * Re-place open panels after anything that could have moved their box. A pinned panel follows
		 * its box; a transient hover tooltip is simply dismissed (the pointer has left it by then
		 * anyway). A panel whose box has been scrolled out of sight is closed rather than left
		 * stranded against the viewport edge.
		 */
		function reposition() {
			for (var i = openPanels.length - 1; i >= 0; i--) {
				var e = openPanels[i];
				if (!e.pinned || !document.body.contains(e.boxEl)) { closeAt(i); continue; }
				var r = e.boxEl.getBoundingClientRect();
				var offScreen = r.bottom < 0 || r.top > window.innerHeight
				             || r.right  < 0 || r.left > window.innerWidth;
				if (offScreen) { closeAt(i); continue; }
				position(e.$panel, e.boxEl);
			}
		}

		function bindListeners() {
			if (listenersBound) return;
			listenersBound = true;
			// Capture phase: the diagram scrolls in its own inner container, and a scroll event on a
			// descendant does not bubble - capturing on window is what catches it.
			window.addEventListener('scroll', reposition, true);
			window.addEventListener('resize', reposition);
		}

		function closeAt(i) {
			var e = openPanels[i];
			if (e) {
				e.$panel.remove();
				if (e.boxEl) e.boxEl.__dbxPlanPanel = undefined;
				openPanels.splice(i, 1);
			}
		}

		function panelFor(boxEl) { return boxEl ? boxEl.__dbxPlanPanel : undefined; }
		function isPinned(boxEl) { var p = panelFor(boxEl); return !!(p && p.pinned); }

		function close(boxEl) {
			for (var i = 0; i < openPanels.length; i++) {
				if (openPanels[i].boxEl === boxEl) { closeAt(i); return; }
			}
		}

		function closeAll(onlyTooltips) {
			for (var i = openPanels.length - 1; i >= 0; i--) {
				if (!onlyTooltips || !openPanels[i].pinned) closeAt(i);
			}
		}

		/** Build, attach and place a panel for a node. Replaces any panel already open on that box. */
		function open(node, boxEl, pinned) {
			close(boxEl);
			// Pinning is exclusive. When panels were anchored inside their own box they sat in the
			// diagram's flow and several could coexist harmlessly; now that they are large fixed
			// overlays, two pinned panels on nearby operators simply cover each other. One at a time
			// also matches the Properties pane, which already tracks the single selected operator.
			if (pinned) {
				for (var i = openPanels.length - 1; i >= 0; i--) {
					if (openPanels[i].pinned) closeAt(i);
				}
			}
			bindListeners();
			var $panel = buildPanel(node);
			if (!pinned) $panel.addClass(prefix + '-tooltip');
			// Lives on <body> (outside the plan dialog): give it the same light/dark theme as the dialog
			DbxShowplanTheme.apply($panel);
			$('body').append($panel);
			position($panel, boxEl);
			var entry = { $panel: $panel, boxEl: boxEl, pinned: !!pinned };
			boxEl.__dbxPlanPanel = entry;
			openPanels.push(entry);
			return $panel;
		}

		/** Is any panel open? Lets an Escape handler know whether it has something to close here. */
		function anyOpen() { return openPanels.length > 0; }

		return { open: open, panelFor: panelFor, isPinned: isPinned, anyOpen: anyOpen,
		         close: close, closeAll: closeAll, reposition: reposition, position: position };
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Properties pane building blocks
	//
	// The SSMS-style Properties pane was built for SQL Server first; ASE is getting the same pane, and
	// there is no reason for the two to drift in how a key/value row, a section header or a collapsed
	// XML subtree looks. What is shared here is deliberately only the generic scaffolding - each
	// renderer still composes its OWN sections, because the fields worth showing genuinely differ
	// (ASE has no NodeId/parallel-thread data; SQL Server has no VA numbers). Forcing the section
	// LISTS into shared config too would be an abstraction over something that isn't actually common.
	// ─────────────────────────────────────────────────────────────────────────

	/** One "key: value" line. */
	function propRow($into, prefix, key, val) {
		if (val === undefined || val === null || val === '') return;
		$into.append($('<div class="' + prefix + '-prop-row"></div>')
			.append($('<span class="' + prefix + '-prop-key"></span>').text(key))
			.append($('<span class="' + prefix + '-prop-val"></span>').text(String(val))));
	}

	/** A titled section; returns the body element to append rows into. */
	function propSection($into, prefix, title) {
		var $sec = $('<div class="' + prefix + '-prop-sect"></div>');
		$sec.append($('<div class="' + prefix + '-prop-sect-hdr"></div>').text(title));
		var $body = $('<div class="' + prefix + '-prop-sect-body"></div>');
		$sec.append($body);
		$into.append($sec);
		return $body;
	}

	/**
	 * Recursive, collapsible rendering of an XML element: its attributes as key/value rows, then its
	 * child elements as nested collapsible blocks.
	 *
	 * opts:
	 *   stopAt      - predicate(el, parentDepth): true for an element that starts a DIFFERENT
	 *                 operator, so one operator's pane never swallows its children's XML. A predicate
	 *                 rather than a tag name because the two formats differ: SQL Server has a single
	 *                 <RelOp> marker at any depth, while in an ASE plan a child OPERATOR is simply a
	 *                 direct child that isn't a known property tag - which makes the test meaningful
	 *                 only at the operator's own level. Hence parentDepth: deeper elements (an <est>
	 *                 block's <rowCnt>/<lio>/...) have their own vocabulary and must not be filtered
	 *                 against the operator-level one, or they all vanish.
	 *   formatValue - per-renderer attribute formatting (plan XML is full of scientific notation).
	 */
	function propXmlTree($into, prefix, el, depth, opts) {
		opts = opts || {};
		var stopAt      = opts.stopAt || function () { return false; };
		var formatValue = opts.formatValue || function (v) { return v; };

		var kids = Array.prototype.filter.call(el.childNodes || [], function (n) { return n.nodeType === 1; })
			.filter(function (k) { return !stopAt(k, depth); });
		var a = attributesOf(el);
		var attrKeys = Object.keys(a);
		var ownText = (el.childNodes.length === 1 && el.firstChild.nodeType === 3)
			? (el.textContent || '').trim() : '';

		// A text-only leaf reads far better as a plain "name: value" row than as a collapsible block
		// containing a single "(text)" row. This is the normal shape of an ASE plan, where properties
		// are ELEMENTS with text (<objName>authors</objName>); SQL Server's ShowPlanXML is
		// attribute-heavy and hits this case only rarely. Note the ownText test has to happen BEFORE
		// the "nothing to show" return below - checking only attributes and element children dropped
		// every one of these leaves silently, which is exactly what it did on first run.
		if (!attrKeys.length && !kids.length) {
			if (ownText) propRow($into, prefix, localName(el), formatValue(ownText));
			return;
		}

		var $details = $('<details class="' + prefix + '-prop-xml"></details>');
		if (depth < 1) $details.attr('open', 'open');
		$details.append($('<summary></summary>').text(localName(el)
			+ (attrKeys.length ? ' (' + attrKeys.length + ')' : '')));
		var $body = $('<div class="' + prefix + '-prop-xml-body"></div>');
		attrKeys.forEach(function (k) { propRow($body, prefix, k, formatValue(a[k])); });
		if (ownText) propRow($body, prefix, '(text)', ownText);
		kids.forEach(function (k) { propXmlTree($body, prefix, k, depth + 1, opts); });
		$details.append($body);
		$into.append($details);
	}

	function localName(el) {
		return el ? (el.localName || el.nodeName || '').replace(/^.*:/, '') : '';
	}

	function attributesOf(el) {
		var out = {};
		if (!el || !el.attributes) return out;
		for (var i = 0; i < el.attributes.length; i++) out[el.attributes[i].name] = el.attributes[i].value;
		return out;
	}

	/**
	 * The generic half of the Properties pane's styling, so both panes look identical and a styling
	 * fix lands once. Vendor-specific extras (SQL Server's per-thread distribution bars) stay in the
	 * renderer that has the data for them.
	 */
	function propsCss(prefix) {
		var P = '.' + prefix + '-';
		return ''
			// Scroll shadow: a soft shading at the top/bottom edge that appears ONLY while there is more
			// content to scroll to in that direction, so "is this the end of the list?" is answerable at a
			// glance. Pure CSS, no scroll handler: the two `local` white gradients scroll WITH the content
			// and so cover the fixed (`scroll`) shadow gradients exactly when the pane is at that end.
			+ P + 'props-scroll {'
			+   'background:'
			+     'linear-gradient(var(--sp-bg) 30%, transparent) top / 100% 14px no-repeat local,'
			+     'linear-gradient(transparent, var(--sp-bg) 70%) bottom / 100% 14px no-repeat local,'
			+     'radial-gradient(farthest-side at 50% 0, rgba(0,0,0,0.14), rgba(0,0,0,0)) top / 100% 7px no-repeat scroll,'
			+     'radial-gradient(farthest-side at 50% 100%, rgba(0,0,0,0.14), rgba(0,0,0,0)) bottom / 100% 7px no-repeat scroll;'
			+ '}'
			+ P + 'prop-title { font-weight: 700; font-size: 12px; margin-bottom: 1px; }'
			+ P + 'prop-subtitle { color: var(--sp-text-4); font-size: 10px; margin-bottom: 5px; }'
			+ P + 'prop-desc { font-style: italic; color: var(--sp-text-2); font-size: 10px; line-height: 1.35; margin-bottom: 8px; }'
			+ P + 'prop-empty { color: var(--sp-text-6); font-style: italic; font-size: 11px; }'
			+ P + 'prop-sect { margin-bottom: 8px; }'
			+ P + 'prop-sect-hdr { font-weight: 600; font-size: 10px; text-transform: uppercase; letter-spacing: 0.03em; color: var(--sp-text-3); border-bottom: 1px solid var(--sp-border); padding-bottom: 2px; margin-bottom: 3px; }'
			+ P + 'prop-row { display: flex; gap: 8px; font-size: 11px; padding: 1px 0; align-items: baseline; }'
			+ P + 'prop-key { flex: 0 0 42%; color: var(--sp-text-4); word-break: break-word; }'
			// break-word (not nowrap+ellipsis): a Predicate/ScalarString value is often very long, and in a
			// narrow pane truncating it would hide exactly the part being investigated.
			+ P + 'prop-val { flex: 1 1 auto; word-break: break-word; }'
			+ P + 'prop-warn { color: var(--sp-warn-text); font-size: 11px; line-height: 1.35; margin-bottom: 3px; }'
			+ P + 'prop-xml > summary { cursor: pointer; font-size: 10px; color: var(--sp-text-2); padding: 1px 0; user-select: none; }'
			+ P + 'prop-xml-body { padding-left: 10px; border-left: 1px solid var(--sp-border-2); margin-left: 3px; }';
	}

	/**
	 * Marks the operators that provably never ran, so the renderer can visually strike them out and
	 * the findings rules can stay quiet about them.
	 *
	 * The obvious test - "this node's ActualExecutions is 0" - is NOT safe, and gets it wrong on 32 of
	 * the 52 zero-execution operators in the reference corpus. SQL Server 2012 batch-mode plans emit
	 * Parallelism (Repartition Streams) exchanges whose per-thread counters are all zero (or which
	 * carry only the Thread="0" coordinator row) while the entire subtree below them demonstrably ran
	 * 12 times over 108M rows. Those zeroes are a counter-reporting artifact, not evidence.
	 *
	 * So the test used here is the SUBTREE one: a node counts as never-executed only when it reports
	 * zero executions AND nothing anywhere below it reports a non-zero count. On the corpus that marks
	 * 20 operators with zero false positives, and - the useful part - it needs no per-operator
	 * allow/block list, because a running subtree is exactly what disqualifies the batch-mode
	 * exchanges. Adding an operator-name exclusion on top of it changes nothing (verified: same 20).
	 *
	 * `execOf(node)` returns that node's summed-across-threads execution count, or null/undefined when
	 * the node carries no runtime counters at all. Absent is deliberately NOT treated as zero: on an
	 * estimated-only plan every node is counter-less, and conflating the two would grey out the whole
	 * diagram (14 of the 55 corpus plans are estimated-only).
	 *
	 * One inference on top of the counters: a node that carries NO counters but whose every child is
	 * already marked is marked too (see visit() for why - it keeps a dead branch from rendering with
	 * holes in it). The tree root is exempt.
	 *
	 * Sets `node._neverExecuted` (always, true or false - so a re-parse cannot leave stale marks) and
	 * returns how many nodes were marked.
	 */
	function markNeverExecuted(root, execOf) {
		var count = 0;

		// Everything below a never-executed node is unreachable by definition, so it is marked too -
		// including nodes that carry no counters of their own, which would otherwise punch holes in an
		// otherwise solid greyed-out region.
		function markSubtree(node) {
			if (!node._neverExecuted) { node._neverExecuted = true; count++; }
			(node.children || []).forEach(markSubtree);
		}

		// Post-order: a node cannot be judged until its whole subtree has reported back.
		// Returns true when this node, or anything below it, actually ran.
		function visit(node) {
			var own      = execOf(node);
			var ranHere  = (typeof own === 'number' && own > 0);
			var ranBelow = false;
			var kids     = node.children || [];
			kids.forEach(function (child) { if (visit(child)) ranBelow = true; });

			node._neverExecuted = false;
			if (own === 0 && !ranBelow) {
				markSubtree(node);
			}
			// A counter-less node whose every input is dead is dead too - it can only ever have emitted
			// the rows its children fed it, and they fed it none. Without this rule a dead branch renders
			// with holes in it: SQL Server folds a Compute Scalar into the operator that consumes it and
			// gives it no <RunTimeInformation> at all, so a hatched Table Scan ends up feeding two
			// full-colour Compute Scalars, which reads as a rendering bug rather than as a branch that
			// did nothing. Note this is the exact opposite situation to the "absent is not zero" rule in
			// the header: absent counters still do not make a node dead on their own, only its children
			// can - so an estimated-only plan (where nothing is ever marked, hence no node ever has all
			// children marked) stays completely untouched, as do leaves.
			//
			// The ROOT is exempt: inferring the whole tree's verdict from its only child would hatch the
			// statement box itself, and a root that genuinely did not run is already covered by the
			// own === 0 rule above.
			else if (typeof own !== 'number' && node !== root && kids.length
			      && kids.every(function (c) { return c._neverExecuted; })) {
				markSubtree(node);
			}

			return ranHere || ranBelow;
		}

		visit(root);
		return count;
	}

	/**
	 * Styling for the never-executed marking - diagonal grey hatching over the whole box, with its
	 * icon desaturated and its text muted, so an untaken branch reads as "nothing to see here" at a
	 * glance without hiding what the operator actually was.
	 */
	function neverExecutedCss(prefix) {
		var P = '.' + prefix + '-';
		return ''
			// Placed after the other box-state rules (big-table, eager-spool, has-warning) so the
			// hatching wins on a box that is both never-executed and, say, over the size threshold -
			// a warning about a branch that never ran is the less important of the two.
			+ P + 'box.' + prefix + '-never-exec {'
			+   ' background-image: repeating-linear-gradient(135deg,'
			+     ' rgba(0,0,0,0) 0, rgba(0,0,0,0) 5px,'
			+     ' var(--sp-hatch) 5px, var(--sp-hatch) 10px);'
			// Explicit neutral fill so no other box state (big-table's red wash, eager-spool's) can tint a
			// dead branch - background-image alone would sit on top of whatever colour they set.
			+   ' background-color: var(--sp-bg-2);'
			+   ' border-color: var(--sp-dash); border-style: dashed; }'
			// Compound selectors (two classes deep) so these beat the plain .xx-plan-label /
			// .xx-plan-cost colours without needing !important.
			+ P + 'box.' + prefix + '-never-exec ' + P + 'label,'
			+ P + 'box.' + prefix + '-never-exec ' + P + 'logicalop,'
			+ P + 'box.' + prefix + '-never-exec ' + P + 'subtitle,'
			+ P + 'box.' + prefix + '-never-exec ' + P + 'metric,'
			+ P + 'box.' + prefix + '-never-exec ' + P + 'cost { color: var(--sp-text-5); }'
			+ P + 'box.' + prefix + '-never-exec ' + P + 'icon { filter: grayscale(1); opacity: 0.45; }'
			// The "never executed" caption itself - the only part of the box kept legible.
			+ P + 'never-exec-note { font-size: 10px; font-style: italic; color: var(--sp-text-4);'
			+   ' letter-spacing: 0.02em; }'

			// ...and the "not started yet" variant, for a plan captured while the query was still
			// running, where zero executions means "not reached yet" rather than "skipped". The hatching
			// is dropped and the icon kept mostly readable, in a cooler blue-grey: this operator is
			// expected to run, it simply has not yet, and marking it like a dead branch is exactly what
			// made a live plan look as though whole branches had been abandoned.
			//
			// Three classes deep so every rule beats its two-class counterpart above without !important,
			// and placed after them so an equal-specificity tie would still fall this way.
			+ P + 'box.' + prefix + '-never-exec.' + prefix + '-not-started {'
			+   ' background-image: none; background-color: var(--sp-ns-bg);'
			+   ' border-color: var(--sp-ns-border); border-style: dashed; }'
			+ P + 'box.' + prefix + '-never-exec.' + prefix + '-not-started ' + P + 'label,'
			+ P + 'box.' + prefix + '-never-exec.' + prefix + '-not-started ' + P + 'logicalop,'
			+ P + 'box.' + prefix + '-never-exec.' + prefix + '-not-started ' + P + 'subtitle,'
			+ P + 'box.' + prefix + '-never-exec.' + prefix + '-not-started ' + P + 'metric,'
			+ P + 'box.' + prefix + '-never-exec.' + prefix + '-not-started ' + P + 'cost { color: var(--sp-ns-text); }'
			+ P + 'box.' + prefix + '-never-exec.' + prefix + '-not-started ' + P + 'icon {'
			+   ' filter: grayscale(0.5); opacity: 0.72; }'
			// Two classes, so it beats the one-class caption rule above.
			+ P + 'never-exec-note.' + prefix + '-not-started-note { color: var(--sp-ns-note); }';
	}

	/**
	 * Shared CSS for the thin 3px bottom heat bar inside each operator box (4-tier colour scale:
	 * soft blue >0.5%, amber >=10%, orange >=25%, red >=50%). Bumps bottom padding only on boxes
	 * that actually carry a bar so statement nodes / plain text plans stay untouched.
	 */
	function heatBarCss(prefix) {
		var P = '.' + prefix + '-';
		return ''
			+ P + 'box.' + prefix + '-has-hl-bar { padding-bottom: 7px; }'
			+ P + 'hl-track { position: absolute; left: 2px; right: 2px; bottom: 1px; height: 3px;'
			+   ' border-radius: 0 0 3px 3px; background: var(--sp-bg-track); overflow: hidden; }'
			+ P + 'hl-fill { display: block; height: 100%; width: 0; transition: width 0.15s ease; }'
			+ P + 'hl-lvl-1 { background: #6ea8fe; }'
			+ P + 'hl-lvl-2 { background: #f0ad4e; }'
			+ P + 'hl-lvl-3 { background: #e87722; }'
			+ P + 'hl-lvl-4 { background: #d93829; }';
	}

	/**
	 * Appends the thin bottom heat bar to an operator box when pct is a valid number in [0, 100].
	 */
	function appendHeatBar($box, prefix, pct, title) {
		if (!$box || pct === undefined || pct === null || isNaN(pct)) return;
		var clamped = Math.max(0, Math.min(100, Number(pct)));
		var lvl = clamped >= 50 ? 4 : clamped >= 25 ? 3 : clamped >= 10 ? 2 : clamped > 0.5 ? 1 : 0;
		$box.addClass(prefix + '-has-hl-bar');
		var $track = $('<div class="' + prefix + '-hl-track"></div>');
		if (title) $track.attr('title', title);
		var $fill = $('<span class="' + prefix + '-hl-fill"></span>').css('width', clamped.toFixed(1) + '%');
		if (lvl) $fill.addClass(prefix + '-hl-lvl-' + lvl);
		$track.append($fill);
		$box.append($track);
	}

	/**
	 * Shared CSS for the PEV2-inspired "Where to look:" clickable hotspot indicator bar
	 * rendered above the diagram viewport (matches dbxShowplanPostgres.js's header pills).
	 */
	function hotspotBarCss(prefix) {
		var P = '.' + prefix + '-';
		return ''
			+ P + 'hs-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 6px;'
			+   ' padding: 5px 10px; margin-bottom: 6px; border: 1px solid var(--sp-border);'
			+   ' border-radius: 4px; background: var(--sp-bg); font-size: 11px; color: var(--sp-text-1); }'
			+ P + 'hs-lbl { font-size: 10px; color: var(--sp-text-4); margin-right: 2px; white-space: nowrap; }'
			+ P + 'hs-pill { display: inline-flex; align-items: center; gap: 4px; padding: 1px 7px;'
			+   ' border-radius: 10px; font-size: 10px; font-weight: 600; border: 1px solid var(--sp-border);'
			+   ' background: var(--sp-bg-2); color: var(--sp-text-2); cursor: pointer; line-height: 1.5;'
			+   ' transition: filter 0.12s ease, transform 0.08s ease; }'
			+ P + 'hs-pill:hover { filter: brightness(0.95); }'
			+ P + 'hs-pill:active { transform: translateY(1px); }'
			+ P + 'hs-pill ' + P + 'hs-sub { font-weight: 400; opacity: 0.9; }'
			+ P + 'hs-crit { background: var(--sp-sev-err-bg); border-color: var(--sp-sev-err-border); color: var(--sp-err); }'
			+ P + 'hs-warn { background: var(--sp-sev-warn-bg); border-color: var(--sp-sev-warn-border); color: var(--sp-warn-text); }'
			+ P + 'hs-info { background: var(--sp-sev-info-bg); border-color: var(--sp-sev-info-border); color: var(--sp-info); }';
	}

	/**
	 * Smoothly scrolls a rendered operator box into view, selects it (updating Properties),
	 * and triggers the vendor's <prefix>-flash highlight animation.
	 */
	function jumpToNode(node, prefix, selectNodeFn) {
		if (!node || !node._$box || !node._$box.length) return;
		var box = node._$box[0];
		box.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'center' });
		if (selectNodeFn) selectNodeFn(node._$box, node);
		var cls = prefix + '-flash';
		box.classList.remove(cls);
		void box.offsetWidth;
		box.classList.add(cls);
	}

	/**
	 * Renders a clickable "Where to look:" hotspot bar into targetEl (if given) or prepended
	 * inside $fallbackWrap. Clicking a pill jumps to its top matching node and cycles through
	 * additional matching nodes on repeat clicks.
	 *
	 * Each entry in pills: { icon, label, severity ('crit'|'warn'|'info'), summary,
	 *                        items: [{ node, idLabel, text }] }
	 */
	function renderHotspotBar(targetEl, $fallbackWrap, prefix, pills, selectNodeFn) {
		var $target = targetEl ? $(targetEl) : null;
		if ($target) {
			$target.empty();
			if (!pills || !pills.length) {
				$target.hide();
				return null;
			}
		}
		if (!pills || !pills.length) return null;

		var $bar = $('<div class="' + prefix + '-hs-bar"></div>');
		$bar.append($('<span class="' + prefix + '-hs-lbl"></span>').text('Where to look:'));
		pills.forEach(function (h) {
			if (!h || !h.items || !h.items.length) return;
			var cycleIdx = 0;
			var tipLines = h.items.slice(0, 6).map(function (it, i) {
				return (i + 1) + '. ' + (it.idLabel ? '[' + it.idLabel + '] ' : '') + it.text;
			});
			if (h.items.length > 6) tipLines.push('...and ' + (h.items.length - 6) + ' more');
			tipLines.push(h.items.length > 1
				? 'Click to jump & cycle through ' + h.items.length + ' operators'
				: 'Click to jump to this operator');

			var countTag = h.items.length > 1 ? ' (' + h.items.length + ')' : '';
			var $pill = $('<button type="button" class="' + prefix + '-hs-pill"></button>')
				.addClass(prefix + '-hs-' + (h.severity || 'info'))
				.attr('title', tipLines.join('\n'));
			$pill.append($('<span></span>').text((h.icon ? h.icon + ' ' : '') + h.label + countTag));
			if (h.summary) {
				$pill.append($('<span class="' + prefix + '-hs-sub"></span>').text('\u00B7 ' + h.summary));
			}
			$pill.on('click', function (e) {
				e.stopPropagation();
				var target = h.items[cycleIdx % h.items.length].node;
				cycleIdx = (cycleIdx + 1) % h.items.length;
				jumpToNode(target, prefix, selectNodeFn);
			});
			$bar.append($pill);
		});

		if ($target) {
			$target.append($bar).show();
		} else if ($fallbackWrap) {
			$fallbackWrap.prepend($bar);
		}
		return $bar;
	}

	// Crisp 11x11 inline SVG glyphs for PEV2-style per-operator marker badges (works offline,
	// in DSR reports, and in both Light & Dark themes without external icon-font dependencies).
	var MARKER_SVGS = {
		clock:    '<svg viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><circle cx="8" cy="8" r="5.8"/><path d="M8 4.6V8l2.5 1.5"/></svg>',
		cost:     '<svg viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M8 1.8v12.4"/><path d="M10.8 4.7c0-1-1.2-1.7-2.8-1.7s-2.8.7-2.8 1.8c0 1.2 1.1 1.7 2.8 2.1 1.7.4 2.8.9 2.8 2.2 0 1.2-1.2 2-2.8 2s-2.8-.8-2.8-1.9"/></svg>',
		estimate: '<svg viewBox="0 0 16 16" width="11" height="11" fill="currentColor"><path d="M11.3 2H5.6c-.7 0-1.3.4-1.5 1.1L2.6 7.5c-.2.7.3 1.5 1.1 1.5H7l-.5 3.1c-.1.5.1 1 .5 1.3.3.2.8.1 1-.2L11 9h.3V2zm1.1 0v7h1.9c.4 0 .7-.3.7-.7V2.7c0-.4-.3-.7-.7-.7h-1.9z"/></svg>',
		filter:   '<svg viewBox="0 0 16 16" width="11" height="11" fill="currentColor"><path d="M1.5 2.5h13L9.6 8.3v4.4l-3.2 1.3V8.3L1.5 2.5z"/></svg>',
		spill:    '<svg viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.7"><ellipse cx="8" cy="4" rx="4.8" ry="1.9"/><path d="M3.2 4v4c0 1.1 2.1 1.9 4.8 1.9s4.8-.8 4.8-1.9V4"/><path d="M3.2 8v4c0 1.1 2.1 1.9 4.8 1.9s4.8-.8 4.8-1.9V8"/></svg>',
		io:       '<svg viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="9" width="12" height="4.5" rx="1.2"/><path d="M3.5 9L5.2 3.5h5.6L12.5 9"/><circle cx="11.2" cy="11.2" r="0.9" fill="currentColor" stroke="none"/></svg>',
		activity: '<svg viewBox="0 0 16 16" width="11" height="11" fill="currentColor"><path d="M8.6 1.6c.4 2.1-1.3 3.3-1.3 5 0 .8.5 1.5 1.2 1.6.7.1 1.4-.4 1.6-1.2 1.3 1.1 2.1 2.5 2.1 4.1 0 2.4-1.9 4.2-4.3 4.2S3.6 13.5 3.6 11c0-2.5 1.8-4.5 3.4-6.4.6-.7 1.2-1.8 1.6-3z"/></svg>',
		lookup:   '<svg viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="7" cy="7" r="4.2"/><path d="M10.2 10.2L14 14"/></svg>',
		warn:     '<svg viewBox="0 0 16 16" width="11" height="11" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round"><path d="M8 2.2L14 13H2L8 2.2z"/><path d="M8 6.4v2.9" stroke-linecap="round"/><circle cx="8" cy="11.2" r="0.8" fill="currentColor" stroke="none"/></svg>'
	};

	/**
	 * Shared CSS for PEV2-inspired per-operator marker badges sitting right beside the operator
	 * icon inside .<prefix>-icon-row. Three severity tiers match PEV2's colour ramp:
	 *   lvl-1 (moderate): golden yellow, lvl-2 (high): amber-orange, lvl-3 (critical): vivid red.
	 */
	function operatorMarkersCss(prefix) {
		var P = '.' + prefix + '-';
		return ''
			+ P + 'icon-row { position: relative; display: flex; align-items: center; justify-content: center; gap: 2px; }'
			+ P + 'icon-row ' + P + 'icon { margin: 0; flex: none; }'
			// Reserve right-side clearance when markers are present so they never overlap an
			// absolute-positioned DDL Storage badge (right:2px) or the top-right Node ID / VA label.
			+ P + 'icon-row.' + prefix + '-has-markers { padding-right: 22px; padding-left: 4px; }'
			+ P + 'markers { display: inline-flex; align-items: center; gap: 3px; margin-left: 4px; flex: none; }'
			+ P + 'marker { display: inline-flex; align-items: center; justify-content: center;'
			+   ' width: 17px; height: 17px; border-radius: 4px; flex: none; cursor: help;'
			+   ' box-shadow: 0 1px 2px var(--sp-shadow); }'
			+ P + 'marker svg { display: block; }'
			+ P + 'marker-lvl-1 { background: #f5c542; color: #1c1f24; }'
			+ P + 'marker-lvl-2 { background: #f08c1a; color: #1c1f24; }'
			+ P + 'marker-lvl-3 { background: #d93829; color: #ffffff; }';
	}

	/**
	 * Attaches PEV2-style colored square marker badges onto each flagged operator box's icon row,
	 * driven directly from the same hotspot pill list passed to renderHotspotBar().
	 * Call AFTER renderNode() creates boxes and BEFORE layoutTuckAndConnectors() measures positions.
	 *
	 * Each pill with pill.markerKind (one of MARKER_SVGS keys) attaches badges to its pill.items[].node,
	 * using item.markerLevel (1|2|3) or falling back to pill.severity ('crit'->3, 'warn'->1).
	 */
	function applyOperatorMarkers(prefix, pills) {
		if (!pills || !pills.length) return;
		var entries = [];
		var byNode  = new Map();

		pills.forEach(function (h) {
			if (!h || !h.markerKind || !MARKER_SVGS[h.markerKind] || !h.items) return;
			h.items.forEach(function (it) {
				var n = it && it.node;
				if (!n || !n._$box || !n._$box.length) return;
				var lvl = it.markerLevel || (h.severity === 'crit' ? 3 : h.severity === 'warn' ? 1 : 1);
				var tip = it.markerTip || (h.label + ': ' + (it.text || ''));
				var list = byNode.get(n);
				if (!list) {
					list = [];
					byNode.set(n, list);
					entries.push({ node: n, markers: list });
				}
				// Deduplicate same marker kind on the same node, keeping the highest severity level
				var existing = null;
				for (var i = 0; i < list.length; i++) {
					if (list[i].kind === h.markerKind) { existing = list[i]; break; }
				}
				if (existing) {
					if (lvl > existing.lvl) existing.lvl = lvl;
					if (tip && existing.tip.indexOf(tip) === -1) existing.tip += '\n' + tip;
				} else {
					list.push({ kind: h.markerKind, lvl: lvl, tip: tip });
				}
			});
		});

		entries.forEach(function (entry) {
			var n = entry.node;
			var $row = (n._$iconRow && n._$iconRow.length) ? n._$iconRow : n._$box.find('.' + prefix + '-icon-row').first();
			if (!$row || !$row.length) return;
			$row.find('.' + prefix + '-markers').remove();
			var $wrap = $('<div class="' + prefix + '-markers"></div>');
			entry.markers.forEach(function (mk) {
				var $m = $('<span class="' + prefix + '-marker ' + prefix + '-marker-lvl-' + mk.lvl + '"></span>')
					.attr('title', mk.tip)
					.html(MARKER_SVGS[mk.kind]);
				$wrap.append($m);
			});
			// Insert directly after the main operator/join icon(s), before any absolute-positioned
			// DDL badge at the right edge of the row.
			var $ddl = $row.children('.' + prefix + '-ddlinfo-icon').first();
			if ($ddl.length) $wrap.insertBefore($ddl);
			else             $row.append($wrap);
			$row.addClass(prefix + '-has-markers');
		});
	}

	// ---------------------------------------------------------------------------------------------
	// Overview map (minimap) of a big plan diagram
	// ---------------------------------------------------------------------------------------------

	/**
	 * The element that actually scrolls on a given axis: the viewport itself when it overflows, else
	 * the nearest ancestor that does. The diagram viewport is only constrained horizontally - it grows
	 * to its full height and it is the .modal-body that scrolls vertically - so both the drag-to-pan
	 * code (dbxShowplan.js) and the minimap move whichever box happens to own the scrolling.
	 *
	 * includeHidden: also an overflow:hidden box (it can still be scrolled from code). graph.html has
	 * `.modal-body { overflow: hidden }` and `overflow: auto` only on :hover - and the minimap sits outside the
	 * .modal-body, so while the mouse is on the map the body is not hovered and would not count as a scroller.
	 */
	function scrollerFor(el, axis, includeHidden) {
		var canScroll = function (n) {
			return axis === 'y' ? n.scrollHeight > n.clientHeight : n.scrollWidth > n.clientWidth;
		};
		if (canScroll(el)) return el;
		for (var p = el.parentElement; p; p = p.parentElement) {
			var ov = getComputedStyle(p)[axis === 'y' ? 'overflowY' : 'overflowX'];
			if ((includeHidden ? /(auto|scroll|hidden)/ : /(auto|scroll)/).test(ov) && canScroll(p)) return p;
		}
		return null;
	}

	var MM_KEY      = 'dbxtune_showplan_minimap';        // 'false' = turned off (default on)
	var MM_FOLD_KEY = 'dbxtune_showplan_minimap_fold';   // 'true'  = folded to its header
	var MM_POS_KEY  = 'dbxtune_showplan_minimap_pos';    // {"v":{fx,fy},"h":{fx,fy}} where the user dragged it
	var MM_SIZE_KEY = 'dbxtune_showplan_minimap_size';   // 'auto' (default) | '1' | '2' | '3' = x1 (220x170) .. x3
	var mmInstances = [];

	function mmGet(key, def) { try { var v = localStorage.getItem(key); return v === null ? def : v; } catch (e) { return def; } }
	function mmSet(key, v)   { try { localStorage.setItem(key, v); } catch (e) {} }
	function mmPosAll()      { try { return JSON.parse(mmGet(MM_POS_KEY, '{}')) || {}; } catch (e) { return {}; } }

	/** The toolbar "Map" button (class dbx-sp-mm-btn in each plan dialog): one shared on/off for every plan dialog */
	function minimapToggle() {
		mmSet(MM_KEY, mmGet(MM_KEY, 'true') === 'false' ? 'true' : 'false');
		minimapRedrawAll();
	}
	function minimapRedrawAll() {
		mmInstances.forEach(function (m) { m.refresh({}); });
	}

	function minimapCss() {
		if (document.getElementById('dbx-sp-mm-css')) return;
		var style = document.createElement('style');
		style.id = 'dbx-sp-mm-css';
		style.textContent = ''
			+ '.dbx-sp-mm { position: absolute; z-index: 4; background: var(--sp-mm-bg); border: 1px solid var(--sp-mm-border); border-radius: 6px;'
			+   ' box-shadow: 0 2px 10px var(--sp-shadow-2); backdrop-filter: blur(3px); -webkit-backdrop-filter: blur(3px);'
			+   ' opacity: 0.9; transition: opacity 0.15s; user-select: none; }'
			+ '.dbx-sp-mm:hover, .dbx-sp-mm.dbx-sp-mm-busy { opacity: 1; }'
			+ '.dbx-sp-mm-hdr { box-sizing: border-box; display: flex; align-items: center; gap: 2px; padding: 1px 3px 1px 7px; font-size: 11px; line-height: 16px; color: var(--sp-text-5); cursor: move; }'
			+ '.dbx-sp-mm-hdr span { flex: 1; }'
			+ '.dbx-sp-mm-hdr button { border: 0; background: none; color: var(--sp-text-5); cursor: pointer; font-size: 13px; line-height: 1; padding: 1px 4px; border-radius: 3px; }'
			+ '.dbx-sp-mm-hdr button:hover { background: var(--sp-bg-3); color: var(--sp-text); }'
			+ '.dbx-sp-mm canvas { display: block; margin: 0 auto 6px auto; cursor: pointer; }'
			+ '.dbx-sp-mm.dbx-sp-mm-folded canvas { display: none; }';
		document.head.appendChild(style);
	}

	/**
	 * Overview map for one plan dialog: a small picture of the whole diagram in a corner of the visible
	 * part of it. Drag the blue frame or click to move there, mouse wheel scrolls the plan. Shown only
	 * when the plan does not fit, not while Zoom is on (Panzoom owns the view then).
	 *
	 * Drawn on a canvas from the rendered boxes alone (their position and the renderer's own classes,
	 * all named from the same prefix: <prefix>-box, -selected, -never-exec, -hl-fill/-hl-lvl-N, -marker),
	 * so no renderer has map code of its own.
	 *
	 * "Visible part": the diagram viewport only scrolls sideways, the .modal-body scrolls up/down and the
	 * sticky section header + toolbar cover the top of it when scrolled. So it is the viewport clipped by
	 * every scrolling ancestor and pushed down below the sticky bars; the map itself lives in .modal-content,
	 * so it stays put while the plan scrolls under it.
	 *
	 * @param viewportEl  the diagram's scroll viewport (overflow:auto), inside a .modal-content
	 * @return { refresh(opts) }  merges opts and re-measures (call after every draw / orientation / zoom change):
	 *         prefix ('ss-plan', ...), boxSelector (default '.<prefix>-box'), horizontal, zoomOn, hidden
	 */
	function minimap(viewportEl) {
		minimapCss();
		var host = viewportEl.closest('.modal-content') || viewportEl.parentElement;
		var wrap = document.createElement('div');
		wrap.className = 'dbx-sp-mm';
		wrap.style.display = 'none';
		wrap.innerHTML = '<div class="dbx-sp-mm-hdr" title="Overview of the whole plan. Drag here to move it, double-click to put it back in its corner.">'
			+ '<span>Overview</span>'
			+ '<button type="button" data-mm="size"></button>'
			+ '<button type="button" data-mm="fold" title="Fold / unfold"></button>'
			+ '<button type="button" data-mm="close" title="Turn the overview map off (same as the Map button)">&times;</button>'
			+ '</div><canvas></canvas>';
		host.appendChild(wrap);
		var hdr = wrap.firstChild, cv = wrap.querySelector('canvas'), ctx = cv.getContext('2d');

		var opts = {}, boxes = [], cw = 0, ch = 0, scale = 1, vis = null, frame = null, shown = false;

		// What can be seen of the diagram right now (screen coords), plus how big that could ever get
		function visibleArea() {
			var r = viewportEl.getBoundingClientRect();
			var v = { left: r.left + viewportEl.clientLeft, top: r.top + viewportEl.clientTop };
			v.right = v.left + viewportEl.clientWidth; v.bottom = v.top + viewportEl.clientHeight;
			v.origX = v.left - viewportEl.scrollLeft; v.origY = v.top - viewportEl.scrollTop;   // content (0,0) on screen
			var capW = viewportEl.clientWidth, capH = viewportEl.clientHeight, stickyH = 0;
			for (var p = viewportEl.parentElement; p && p !== host; p = p.parentElement) {
				Array.prototype.forEach.call(p.children, function (c) {
					if (c.contains(viewportEl) || getComputedStyle(c).position !== 'sticky') return;
					var cr = c.getBoundingClientRect();
					if (cr.right <= v.left || cr.left >= v.right || cr.height === 0) return;   // beside the plan (Properties pane)
					stickyH += cr.height;
					if (cr.top < v.bottom && cr.bottom > v.top) v.top = Math.max(v.top, cr.bottom);   // stuck over the plan
				});
				var cs = getComputedStyle(p);
				if (/(auto|scroll|hidden)/.test(cs.overflowX + cs.overflowY)) {
					var pr = p.getBoundingClientRect(), pl = pr.left + p.clientLeft, pt = pr.top + p.clientTop;
					v.left  = Math.max(v.left,  pl);  v.right  = Math.min(v.right,  pl + p.clientWidth);
					v.top   = Math.max(v.top,   pt);  v.bottom = Math.min(v.bottom, pt + p.clientHeight);
					capW = Math.min(capW, p.clientWidth);
					capH = Math.min(capH, p.clientHeight - stickyH);
				}
			}
			v.w = Math.max(0, v.right - v.left); v.h = Math.max(0, v.bottom - v.top);
			v.capW = capW; v.capH = capH;
			return v;
		}

		function measure() {
			var p = opts.prefix;
			boxes = [];
			cw = viewportEl.scrollWidth; ch = viewportEl.scrollHeight;
			if (!p || opts.hidden || opts.zoomOn || mmGet(MM_KEY, 'true') === 'false') return;   // not shown: nothing to measure
			var r = viewportEl.getBoundingClientRect();
			var ox = r.left + viewportEl.clientLeft - viewportEl.scrollLeft, oy = r.top + viewportEl.clientTop - viewportEl.scrollTop;
			viewportEl.querySelectorAll(opts.boxSelector || ('.' + p + '-box')).forEach(function (el) {
				var br = el.getBoundingClientRect();
				if (!br.width || !br.height) return;   // collapsed subtree, display:contents
				var fill = el.querySelector('.' + p + '-hl-fill'), m = fill && /-hl-lvl-(\d)/.exec(fill.className);
				var lvl = m ? +m[1] : 0;
				var mark = 0;
				el.querySelectorAll('.' + p + '-marker').forEach(function (mk) {
					var ml = /-marker-lvl-(\d)/.exec(mk.className); mark = Math.max(mark, ml ? +ml[1] : 1);
				});
				boxes.push({ el: el, x: br.left - ox, y: br.top - oy, w: br.width, h: br.height, lvl: lvl,
				             heat: lvl >= 2 ? getComputedStyle(fill).backgroundColor : null, mark: mark,
				             dead: el.classList.contains(p + '-never-exec') });
			});
		}

		function update() {
			var on = mmGet(MM_KEY, 'true') !== 'false';
			host.querySelectorAll('.dbx-sp-mm-btn').forEach(function (b) {
				b.classList.toggle('active', on);
				b.setAttribute('aria-pressed', on ? 'true' : 'false');
			});
			vis = visibleArea();
			var needed = cw > vis.capW + 2 || ch > vis.capH + 2;
			shown = on && !!opts.prefix && !opts.hidden && !opts.zoomOn && needed && boxes.length > 0 && vis.w >= 220 && vis.h >= 140;
			wrap.style.display = shown ? '' : 'none';
			if (!shown) return;

			var folded = mmGet(MM_FOLD_KEY, 'false') === 'true';
			wrap.classList.toggle('dbx-sp-mm-folded', folded);
			hdr.querySelector('[data-mm=fold]').innerHTML = folded ? '+' : '&ndash;';
			// Auto: x2 for a big plan - many operators, or boxes that would be only a few px wide at x1
			var sizeSetting = mmGet(MM_SIZE_KEY, 'auto'), f = parseInt(sizeSetting, 10);
			if (!(f >= 1 && f <= 3)) {
				var s1 = Math.min(Math.min(220, vis.w * 0.4) / cw, Math.min(170, vis.h * 0.45) / ch);
				var avgW = boxes.reduce(function (sum, b) { return sum + b.w; }, 0) / boxes.length;
				f = (boxes.length >= 20 || s1 * avgW < 10) ? 2 : 1;
				sizeSetting = 'auto';
			}
			var sizeBtn = hdr.querySelector('[data-mm=size]');
			sizeBtn.innerHTML = '&times;' + f + (sizeSetting === 'auto' ? '<small style="font-size:0.75em;opacity:0.8;">A</small>' : '');
			sizeBtn.title = 'Map size: ' + (sizeSetting === 'auto' ? 'Auto (x2 for a big plan), now x' + f : 'x' + f)
				+ '. Click for the next one: Auto, x1, x2, x3';

			// size: whole plan scaled into at most 220x170 (x1, x2, x3) and a share of the visible area (bigger for a bigger size)
			scale = Math.min(Math.min(220 * f, vis.w * Math.min(0.85, 0.4 * f)) / cw,
			                 Math.min(170 * f, vis.h * Math.min(0.85, 0.45 * f)) / ch);
			var w = Math.max(20, Math.round(cw * scale)), h = Math.max(20, Math.round(ch * scale));
			var dpr = window.devicePixelRatio || 1;
			if (cv.width !== Math.round(w * dpr) || cv.height !== Math.round(h * dpr)) {
				cv.style.width = w + 'px'; cv.style.height = h + 'px';
				cv.width = Math.round(w * dpr); cv.height = Math.round(h * dpr);
			}
			ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
			hdr.style.width = Math.max(folded ? 130 : 116, w + 12) + 'px';   // room for the title and both buttons on a narrow (tall) plan

			// place: top right (top-to-bottom plan) or bottom left (left-to-right, below the root), or where the user dragged it
			var hr = host.getBoundingClientRect(), mw = wrap.offsetWidth, mh = wrap.offsetHeight;
			var key = opts.horizontal ? 'h' : 'v', pos = mmPosAll()[key];
			var x, y;
			if (pos) { x = vis.left + pos.fx * Math.max(0, vis.w - mw); y = vis.top + pos.fy * Math.max(0, vis.h - mh); }
			else if (opts.horizontal) { x = vis.left + 8; y = vis.bottom - mh - 8; }
			else { x = vis.right - mw - 8; y = vis.top + 8; }
			wrap.style.left = Math.round(x - hr.left - host.clientLeft) + 'px';
			wrap.style.top  = Math.round(y - hr.top  - host.clientTop)  + 'px';

			frame = { x: vis.left - vis.origX, y: vis.top - vis.origY, w: vis.w, h: vis.h };
			if (!folded) draw(w, h);
		}

		function draw(w, h) {
			var color = DbxShowplanTheme.color, base = color('mm-node'), selPfx = opts.prefix + '-selected';
			ctx.clearRect(0, 0, w, h);
			boxes.forEach(function (b) {
				ctx.globalAlpha = b.dead ? 0.25 : (b.heat ? 0.95 : 0.6);
				ctx.fillStyle = b.heat || base;
				ctx.fillRect(b.x * scale, b.y * scale, Math.max(2, b.w * scale), Math.max(2, b.h * scale));
			});
			ctx.globalAlpha = 1;
			boxes.forEach(function (b) {
				if (b.mark) {
					ctx.fillStyle = color(b.mark >= 3 ? 'err' : 'warn-border');
					ctx.beginPath(); ctx.arc((b.x + b.w) * scale, b.y * scale, 2.5, 0, 2 * Math.PI); ctx.fill();
				}
				if (b.el.classList.contains(selPfx)) {
					ctx.strokeStyle = color('sel'); ctx.lineWidth = 2;
					ctx.strokeRect(b.x * scale - 2, b.y * scale - 2, b.w * scale + 4, b.h * scale + 4);
				}
			});
			ctx.fillStyle = color('mm-view');
			ctx.fillRect(frame.x * scale, frame.y * scale, frame.w * scale, frame.h * scale);
			ctx.strokeStyle = color('sel'); ctx.lineWidth = 1.5;
			ctx.strokeRect(frame.x * scale + 0.75, frame.y * scale + 0.75, Math.max(2, frame.w * scale - 1.5), Math.max(2, frame.h * scale - 1.5));
		}

		// one measure/update per animation frame, whatever triggered it
		var pending = 0, rafId = 0;
		function schedule(what) {
			pending = Math.max(pending, what);
			if (rafId) return;
			rafId = requestAnimationFrame(function () {
				var p = pending; pending = 0; rafId = 0;
				if (p >= 2) measure();
				update();
			});
		}

		// Move the plan so the frame's top-left lands on content point (x,y): scroll whatever owns each axis
		// Clamped to the plan: the .modal-body that scrolls up/down also holds the sections below the plan
		// (Plan Analysis, SQL Text, ...), so an unclamped move ran off into those, down to the end of the dialog.
		function scrollFrameTo(x, y) {
			var v = visibleArea(), fx = v.left - v.origX, fy = v.top - v.origY;
			x = Math.max(0, Math.min(x, cw - v.w));
			y = Math.max(0, Math.min(y, ch - v.h));
			var xEl = scrollerFor(viewportEl, 'x', true), yEl = scrollerFor(viewportEl, 'y', true);
			if (xEl) xEl.scrollLeft += x - fx;
			if (yEl) yEl.scrollTop  += y - fy;
		}
		function mapPoint(e) {
			var r = cv.getBoundingClientRect();
			return { x: (e.clientX - r.left) / scale, y: (e.clientY - r.top) / scale };
		}

		var drag = null;   // { kind: 'frame', gx, gy } | { kind: 'move', dx, dy }
		cv.addEventListener('mousedown', function (e) {
			if (e.button !== 0 || !frame) return;
			var pt = mapPoint(e);
			var inFrame = pt.x >= frame.x && pt.x <= frame.x + frame.w && pt.y >= frame.y && pt.y <= frame.y + frame.h;
			var gx = frame.w / 2, gy = frame.h / 2;   // outside the frame: center it on the click, then keep dragging
			if (inFrame) { gx = pt.x - frame.x; gy = pt.y - frame.y; }
			else scrollFrameTo(pt.x - gx, pt.y - gy);
			drag = { kind: 'frame', gx: gx, gy: gy };
			wrap.classList.add('dbx-sp-mm-busy');
			e.preventDefault(); e.stopPropagation();
		});
		hdr.addEventListener('mousedown', function (e) {
			if (e.button !== 0 || e.target.tagName === 'BUTTON') return;
			var r = wrap.getBoundingClientRect();
			drag = { kind: 'move', dx: e.clientX - r.left, dy: e.clientY - r.top };
			wrap.classList.add('dbx-sp-mm-busy');
			e.preventDefault(); e.stopPropagation();
		});
		document.addEventListener('mousemove', function (e) {
			if (!drag) return;
			if (!(e.buttons & 1)) { drag = null; wrap.classList.remove('dbx-sp-mm-busy'); return; }   // button released where we did not see it
			if (drag.kind === 'frame') {
				var pt = mapPoint(e);
				scrollFrameTo(pt.x - drag.gx, pt.y - drag.gy);
			} else {
				var v = visibleArea(), mw = wrap.offsetWidth, mh = wrap.offsetHeight;
				var fx = Math.max(0, Math.min(1, (e.clientX - drag.dx - v.left) / Math.max(1, v.w - mw)));
				var fy = Math.max(0, Math.min(1, (e.clientY - drag.dy - v.top)  / Math.max(1, v.h - mh)));
				var all = mmPosAll(); all[opts.horizontal ? 'h' : 'v'] = { fx: fx, fy: fy };
				mmSet(MM_POS_KEY, JSON.stringify(all));
				update();
			}
			e.preventDefault();
		});
		document.addEventListener('mouseup', function () {
			if (!drag) return;
			drag = null;
			wrap.classList.remove('dbx-sp-mm-busy');
		});
		hdr.addEventListener('dblclick', function (e) {
			if (e.target.tagName === 'BUTTON') return;
			var all = mmPosAll(); delete all[opts.horizontal ? 'h' : 'v'];
			mmSet(MM_POS_KEY, JSON.stringify(all));
			update();
		});
		cv.addEventListener('wheel', function (e) {
			var v = visibleArea();
			var dx = e.shiftKey && !e.deltaX ? e.deltaY : e.deltaX, dy = e.shiftKey && !e.deltaX ? 0 : e.deltaY;
			scrollFrameTo(v.left - v.origX + dx, v.top - v.origY + dy);
			e.preventDefault();
		}, { passive: false });
		hdr.querySelector('[data-mm=size]').addEventListener('click', function () {
			var f = parseInt(mmGet(MM_SIZE_KEY, 'auto'), 10);   // Auto -> x1 -> x2 -> x3 -> Auto
			mmSet(MM_SIZE_KEY, !(f >= 1 && f <= 3) ? '1' : f >= 3 ? 'auto' : String(f + 1));
			minimapRedrawAll();
		});
		hdr.querySelector('[data-mm=fold]').addEventListener('click', function () {
			mmSet(MM_FOLD_KEY, mmGet(MM_FOLD_KEY, 'false') === 'true' ? 'false' : 'true');
			minimapRedrawAll();
		});
		hdr.querySelector('[data-mm=close]').addEventListener('click', minimapToggle);

		// scroll of the viewport or the .modal-body: only the frame/placement moves (content coords are unchanged)
		host.addEventListener('scroll', function (e) { if (e.target !== wrap) schedule(1); }, true);
		window.addEventListener('resize', function () { schedule(2); });
		// new plan drawn (live plans too), subtree collapsed/expanded, heat mode, selection, markers, dialog resized
		new MutationObserver(function () { schedule(2); })
			.observe(viewportEl, { subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'style'] });
		var ro = new ResizeObserver(function () { schedule(2); });
		ro.observe(viewportEl); ro.observe(host);

		var api = {
			refresh: function (o) { for (var k in o) opts[k] = o[k]; schedule(2); }
		};
		mmInstances.push(api);
		return api;
	}

	return {
		walkPlanNodes:                walkPlanNodes,
		markNeverExecuted:            markNeverExecuted,
		tuckLeavesNearParent:         tuckLeavesNearParent,
		tuckLeavesNearParentVertical: tuckLeavesNearParentVertical,

		createPanelSystem:            createPanelSystem,

		propRow:                      propRow,
		propSection:                  propSection,
		propXmlTree:                  propXmlTree,
		propsCss:                     propsCss,
		neverExecutedCss:             neverExecutedCss,
		heatBarCss:                   heatBarCss,
		appendHeatBar:                appendHeatBar,
		hotspotBarCss:                hotspotBarCss,
		jumpToNode:                   jumpToNode,
		renderHotspotBar:             renderHotspotBar,
		operatorMarkersCss:           operatorMarkersCss,
		applyOperatorMarkers:         applyOperatorMarkers,

		scrollerFor:                  scrollerFor,
		minimap:                      minimap,
		minimapToggle:                minimapToggle,
		minimapRedrawAll:             minimapRedrawAll
	};
})();

/**
 * dbxSqlText.js — injectable SQL Text + Lock Table dialogs
 *
 * Self-contained: injects its own modal HTML into document.body on DOM ready.
 * No changes to graph.html required beyond adding the <script> tag.
 *
 * Global functions exposed:
 *   sqlTextDialogCopySql()
 *   sqlTextDialogFormatSQL()
 *   dbxSqlText.open({ text, title, dialect, format, opener })   open the SQL Text dialog from code
 *
 * Both dialogs are movable (drag the header), resizable (all edges/corners) and have Full screen
 * (header button or double-click); the size is remembered per screen resolution.
 */
(function () {
	'use strict';

	// -------------------------------------------------------------------------
	// Inject modal HTML
	// -------------------------------------------------------------------------
	function _injectHtml() {
		if (document.getElementById('dbx-view-sqltext-dialog')) return; // already present

		document.body.insertAdjacentHTML('beforeend', [
			// ---- SQL Text dialog ----
			"<div class='modal fade' id='dbx-view-sqltext-dialog' tabindex='-1' role='dialog' aria-labelledby='dbx-view-sqltext-dialog' aria-hidden='true'>",
			"	<div class='modal-dialog dbx-stx-dlg' role='document'>",
			"		<div class='modal-content'>",
			"			<div class='modal-header'>",
			"				<h5 class='modal-title' id='dbx-view-sqltext-dialog-title'><b>Text Type:</b> <span id='dbx-view-sqltext-objectName'></span> <span id='dbx-view-sqltext-sqlDialect'></span></h5>",
			MAX_BTN_HTML,
			"				<button type='button' class='btn-close' data-bs-dismiss='modal' aria-label='Close'></button>",
			"			</div>",
			"			<div class='modal-body' style='overflow-x: auto;'>",
			"				<div id='dbx-view-sqltext-sqlFmtPanel'></div>",
			"				<div class='scroll-tree' style='width: 3000px;'>",
			"					<pre><code id='dbx-view-sqltext-content' class='language-sql line-numbers dbx-view-sqltext-content'></code></pre>",
			"				</div>",
			"			</div>",
			"			<div class='modal-footer'>",
			"				<button type='button' class='btn btn-outline-secondary' onclick='sqlTextDialogFormatSQL();'>Format SQL Text</button>",
			(window.dbxSqlFormat ? window.dbxSqlFormat.settingsButtonHtml('dbx-view-sqltext-sqlFmtPanel', 'sqlTextDialogFormatSQL', '', 'btn btn-outline-secondary') : ''),
			"				<button type='button' class='btn btn-outline-secondary' onclick='sqlTextDialogCopySql();'>Copy SQL Text</button>",
			"				&emsp;&emsp;&emsp;&emsp;&emsp;",
			"				<button type='button' class='btn btn-secondary' data-bs-dismiss='modal'>Close</button>",
			"			</div>",
			"		</div>",
			RESIZE_HANDLES_HTML,
			"	</div>",
			"</div>",

			// ---- Lock Table dialog ----
			"<div class='modal fade' id='dbx-view-lockTable-dialog' tabindex='-1' role='dialog' aria-labelledby='dbx-view-lockTable-dialog' aria-hidden='true'>",
			"	<div class='modal-dialog dbx-stx-dlg' role='document'>",
			"		<div class='modal-content'>",
			"			<div class='modal-header'>",
			"				<h5 class='modal-title' id='dbx-view-lockTable-dialog-title'><b><span id='dbx-view-lockTable-objectName'></span></b></h5>",
			MAX_BTN_HTML,
			"				<button type='button' class='btn-close' data-bs-dismiss='modal' aria-label='Close'></button>",
			"			</div>",
			"			<div class='modal-body' style='overflow-x: auto;'>",
			"				<div class='scroll-tree' style='width: 3000px;'>",
			"					<div id='dbx-view-lockTable-content' class='dbx-view-lockTable-content'></div>",
			"				</div>",
			"			</div>",
			"			<div class='modal-footer'>",
			"				<button type='button' class='btn btn-secondary' data-bs-dismiss='modal'>Close</button>",
			"			</div>",
			"		</div>",
			RESIZE_HANDLES_HTML,
			"	</div>",
			"</div>",

			"<style>",
			".dbx-stx-dlg { position: fixed; margin: 0; max-width: none; transform: none !important; transition: none !important; }",
			".dbx-stx-dlg .modal-content { position: relative; width: 100%; height: 100%; display: flex; flex-direction: column; overflow: hidden; }",
			".dbx-stx-dlg .modal-header { flex: 0 0 auto; cursor: move; user-select: none; }",
			".dbx-stx-dlg .modal-header .btn-close { margin-left: 0; }",
			".dbx-stx-dlg .modal-footer { flex: 0 0 auto; }",
			".dbx-stx-dlg .modal-body { flex: 1 1 auto; min-height: 0; overflow: auto; }",
			".dbx-stx-dlg .dbx-stx-max { margin-left: auto; margin-right: 10px; padding: 1px 7px; }",
			".dbx-stx-rz { position: absolute; z-index: 25; touch-action: none; pointer-events: auto; }", // Bootstrap: no pointer events on .modal-dialog
			".dbx-stx-rz-n  { top: -5px;    left: 10px; right: 10px; height: 8px; cursor: ns-resize; }",
			".dbx-stx-rz-s  { bottom: -5px; left: 10px; right: 10px; height: 8px; cursor: ns-resize; }",
			".dbx-stx-rz-w  { left: -5px;   top: 10px; bottom: 10px; width: 8px; cursor: ew-resize; }",
			".dbx-stx-rz-e  { right: -5px;  top: 10px; bottom: 10px; width: 8px; cursor: ew-resize; }",
			".dbx-stx-rz-nw { top: -5px;    left: -5px;  width: 14px; height: 14px; cursor: nwse-resize; z-index: 26; }",
			".dbx-stx-rz-ne { top: -5px;    right: -5px; width: 14px; height: 14px; cursor: nesw-resize; z-index: 26; }",
			".dbx-stx-rz-sw { bottom: -5px; left: -5px;  width: 14px; height: 14px; cursor: nesw-resize; z-index: 26; }",
			".dbx-stx-rz-se { bottom: -5px; right: -5px; width: 14px; height: 14px; cursor: nwse-resize; z-index: 26; }",
			".dbx-stx-dlg.dbx-stx-full .modal-content { border: 0; border-radius: 0; }",
			".dbx-stx-dlg.dbx-stx-full .modal-header { cursor: default; }",
			".dbx-stx-dlg.dbx-stx-full .dbx-stx-rz { display: none; }",
			"body.dbx-stx-no-select { user-select: none !important; }",
			"</style>"
		].join('\n'));
	}

	var MAX_BTN_HTML = "				<button type='button' class='btn btn-sm btn-outline-secondary dbx-stx-max' title='Full screen (or double-click the header)'><i class='fa fa-expand'></i></button>";
	var RESIZE_HANDLES_HTML = ['n', 's', 'e', 'w', 'nw', 'ne', 'sw', 'se'].map(function (d) {
		return "<div class='dbx-stx-rz dbx-stx-rz-" + d + "' data-rz='" + d + "'></div>";
	}).join('');

	// -------------------------------------------------------------------------
	// Move / resize / full screen, remembered per screen resolution (per dialog)
	// -------------------------------------------------------------------------
	var MIN_W = 420, MIN_H = 260;
	function _initGeometry(modalEl) {
		var dlg    = modalEl.querySelector('.modal-dialog');
		var hdr    = modalEl.querySelector('.modal-header');
		var maxBtn = modalEl.querySelector('.dbx-stx-max');
		var key    = 'dbx.' + modalEl.id + '.geom.' + screen.width + 'x' + screen.height;
		var g      = null;

		function vw() { return document.documentElement.clientWidth  || window.innerWidth; }
		function vh() { return document.documentElement.clientHeight || window.innerHeight; }
		function clamp(x) { // the whole dialog inside the window
			var w = Math.max(Math.min(MIN_W, vw() - 16), Math.min(Math.round(x.width),  vw() - 16));
			var h = Math.max(Math.min(MIN_H, vh() - 16), Math.min(Math.round(x.height), vh() - 16));
			return { left: Math.max(8, Math.min(Math.round(x.left), vw() - w - 8)),
			         top:  Math.max(8, Math.min(Math.round(x.top),  vh() - h - 8)), width: w, height: h, full: !!x.full };
		}
		function load() {
			var w = vw() * 0.75, h = vh() * 0.75;
			var geom = { left: (vw() - w) / 2, top: (vh() - h) / 2, width: w, height: h, full: false };
			try {
				var saved = JSON.parse(localStorage.getItem(key) || 'null');
				if (saved && saved.width > 0 && saved.height > 0) geom = saved;
			} catch (e) { /* a bad value: the default */ }
			return clamp(geom);
		}
		function save() {
			try { localStorage.setItem(key, JSON.stringify(g)); } catch (e) { /* private mode */ }
		}
		function apply() {
			var r = g.full ? { left: 0, top: 0, width: vw(), height: vh() } : g;
			dlg.classList.toggle('dbx-stx-full', g.full);
			dlg.style.left   = r.left   + 'px';
			dlg.style.top    = r.top    + 'px';
			dlg.style.width  = r.width  + 'px';
			dlg.style.height = r.height + 'px';
			maxBtn.title     = g.full ? 'Normal size (or double-click the header)' : 'Full screen (or double-click the header)';
			maxBtn.innerHTML = g.full ? "<i class='fa fa-compress'></i>" : "<i class='fa fa-expand'></i>";
		}
		function toggleFull() {
			g.full = !g.full;
			if (!g.full) g = clamp(g);
			apply();
			save();
		}
		/** A pointer drag: onMove(dx, dy) while the button is down, saved at the end */
		function drag(ev, cursor, onMove) {
			ev.preventDefault();
			var x0 = ev.clientX, y0 = ev.clientY;
			var prevCursor = document.body.style.cursor;
			document.body.classList.add('dbx-stx-no-select');
			if (cursor) document.body.style.cursor = cursor;
			function move(e) { onMove(e.clientX - x0, e.clientY - y0); apply(); }
			function up() {
				window.removeEventListener('pointermove',   move);
				window.removeEventListener('pointerup',     up);
				window.removeEventListener('pointercancel', up);
				document.body.classList.remove('dbx-stx-no-select');
				document.body.style.cursor = prevCursor;
				save();
			}
			window.addEventListener('pointermove',   move);
			window.addEventListener('pointerup',     up);
			window.addEventListener('pointercancel', up);
		}

		maxBtn.addEventListener('click', toggleFull);
		hdr.addEventListener('dblclick', function (ev) {
			if (!ev.target.closest('button, a, input, select')) toggleFull();
		});
		hdr.addEventListener('pointerdown', function (ev) {
			if (ev.button !== 0 || g.full || ev.target.closest('button, a, input, select')) return;
			var l0 = g.left, t0 = g.top;
			drag(ev, '', function (dx, dy) { // some of it stays on screen, the header below the top
				g.left = Math.max(80 - g.width, Math.min(l0 + dx, vw() - 80));
				g.top  = Math.max(0, Math.min(t0 + dy, vh() - 40));
			});
		});
		modalEl.querySelectorAll('.dbx-stx-rz').forEach(function (handle) {
			handle.addEventListener('pointerdown', function (ev) {
				if (ev.button !== 0 || g.full) return;
				ev.stopPropagation();
				var dir = handle.getAttribute('data-rz');
				var s = { left: g.left, top: g.top, width: g.width, height: g.height };
				drag(ev, getComputedStyle(handle).cursor, function (dx, dy) {
					if (dir.indexOf('e') >= 0) g.width  = Math.max(MIN_W, Math.min(s.width  + dx, vw() - s.left));
					if (dir.indexOf('s') >= 0) g.height = Math.max(MIN_H, Math.min(s.height + dy, vh() - s.top));
					if (dir.indexOf('w') >= 0) { var r = s.left + s.width;  g.left = Math.max(0, Math.min(s.left + dx, r - MIN_W)); g.width  = r - g.left; }
					if (dir.indexOf('n') >= 0) { var b = s.top  + s.height; g.top  = Math.max(0, Math.min(s.top  + dy, b - MIN_H)); g.height = b - g.top;  }
				});
			});
		});
		modalEl.addEventListener('show.bs.modal', function () { g = load(); apply(); });
		window.addEventListener('resize', function () { // keep it inside a smaller browser window (not saved)
			if (g && modalEl.classList.contains('show')) { if (!g.full) g = clamp(g); apply(); }
		});
	}

	// -------------------------------------------------------------------------
	// Functions (global so inline onclick= handlers in the modal can call them)
	// -------------------------------------------------------------------------
	window.sqlTextDialogCopySql = function () {
		var sqlText = $('#dbx-view-sqltext-content').text();
		// Inside the modal, not on <body> - Bootstrap's modal focus trap would otherwise steal focus
		// from the textarea and execCommand('copy') would silently copy an empty string.
		var host = $('#dbx-view-sqltext-content').closest('.modal')[0] || document.body;
		var textArea = document.createElement('textarea');
		textArea.value = sqlText;
		textArea.setAttribute('readonly', '');
		textArea.style.position = 'fixed'; textArea.style.top = '0'; textArea.style.left = '0'; textArea.style.opacity = '0';
		host.appendChild(textArea);
		textArea.focus();
		textArea.select();
		var ok = false;
		try { ok = document.execCommand('copy'); } catch (err) {}
		host.removeChild(textArea);
		if (!ok) alert('Unable to copy to the clipboard - select the text and press Ctrl+C instead.');
	};

	// silent=true is the auto-format-on-open path (a SQL Format option): a text sql-formatter cannot
	// parse is then left as-is (console warning) instead of an alert() on every open.
	window.sqlTextDialogFormatSQL = function (silent) {
		var sqlDialect = $('#dbx-view-sqltext-sqlDialect').text();
		if (sqlDialect === '') sqlDialect = 'tsql';

		var language   = sqlDialect;
		var extraOpts  = undefined;

		var sqlText = $('#dbx-view-sqltext-content').text();

		// Remove leading ')' — known issue in SqlServerTune
		if (sqlText.startsWith(')')) sqlText = sqlText.substr(1);

		// Handle ASE "DYNAMIC_SQL dyn198: ..." prefix
		if (sqlText.startsWith('DYNAMIC_SQL ')) {
			var startPos = sqlText.indexOf(':');
			if (startPos >= 0) sqlText = sqlText.substr(startPos + 1);
		}

		// If it's a Sybase showplan, extract the SQL from between the markers
		var isSybaseShowplan = false;
		var searchForStr = 'Showplan:---- BEGIN: SQL Statement Executed ------------------------------------';
		if (sqlText.startsWith(searchForStr)) {
			var sp = sqlText.indexOf(searchForStr) + searchForStr.length;
			var ep = sqlText.indexOf('---- END: SQL Statement Executed --------------------------------------') - 1;
			if (sp >= 0 && ep >= 0) {
				isSybaseShowplan = true;
				sqlText = sqlText.substring(sp + 1, ep);
				language  = 'tsql';
				extraOpts = { paramTypes: { positional: true, numbered: [], named: ['@'] } };
			}
		}

		try {
			var formattedSqlText = window.dbxSqlFormat
				? window.dbxSqlFormat.format(sqlText, language, extraOpts)
				: sqlFormatter.format(sqlText, $.extend({ language: language, tabWidth: 4, keywordCase: 'upper', functionCase: 'upper', dataTypeCase: 'upper' }, extraOpts));
			if (isSybaseShowplan) {
				var originTxt = $('#dbx-view-sqltext-content').text();
				var newTxt    = originTxt.replace(sqlText, formattedSqlText);
				$('#dbx-view-sqltext-content').text(newTxt);
			} else {
				$('#dbx-view-sqltext-content').text(formattedSqlText);
			}
			Prism.highlightAll();
		} catch (error) {
			if (silent === true) console.warn('Auto-format of the SQL Text failed, showing it as-is: ' + error);
			else                 alert(error);
		}
	};

	// -------------------------------------------------------------------------
	// Event handlers
	// -------------------------------------------------------------------------
	// Theme of the dialog = the theme of what opened it: these dialogs are shared (Active Statements, Counter
	// Details, Query Store, table info, ...). Opened from a panel -> that panel's own Theme (its Auto/Light/Dark
	// choice sets a dark class on it); from inside a dialog/area with data-bs-theme -> that; else the page.
	var PANEL_DARK_CLASS = [
		['#active-statements',       'as-dark'],
		['#cm-detail-panel',         'cm-dark'],
		['#query-store-panel',       'qs-dark'],
		['#dbms-config-panel',       'dc-dark'],
		['#alarm-panel',             'alarm-dark'],
		['#hist-alarm-panel',        'ha-dark'],
		['#hist-alarm-detail-panel', 'ha-dark']
	];
	function _openerIsDark(opener) {
		if (opener && opener.closest) {
			for (var i = 0; i < PANEL_DARK_CLASS.length; i++) {
				var panel = opener.closest(PANEL_DARK_CLASS[i][0]);
				if (panel) return panel.classList.contains(PANEL_DARK_CLASS[i][1]);
			}
			var themed = opener.closest('[data-bs-theme]');
			if (themed && themed !== document.documentElement) return themed.getAttribute('data-bs-theme') === 'dark';
		}
		if (typeof window._colorSchema === 'string') return window._colorSchema === 'dark';   // graph.html
		return document.documentElement.getAttribute('data-theme') === 'dark';               // dbxTheme.js pages
	}

	var _pendingOpen = null; // dbxSqlText.open(): what the shown handler shows (instead of the opener's data-* attributes)

	window.dbxSqlText = {
		/**
		 * Open the SQL Text dialog from code.
		 * opts: text, title (after "Text Type:"), dialect (sql-formatter language, default tsql),
		 *       format (true = format it at open), opener (the clicked element: the dialog takes its Theme)
		 */
		open: function (opts) {
			_injectHtml();
			_pendingOpen = opts || {};
			bootstrap.Modal.getOrCreateInstance(document.getElementById('dbx-view-sqltext-dialog')).show(_pendingOpen.opener);
		}
	};

	function _initHandlers() {
		_initGeometry(document.getElementById('dbx-view-sqltext-dialog'));
		_initGeometry(document.getElementById('dbx-view-lockTable-dialog'));

		$('#dbx-view-sqltext-dialog, #dbx-view-lockTable-dialog').on('show.bs.modal', function (e) {
			this.setAttribute('data-bs-theme', _openerIsDark(e.relatedTarget) ? 'dark' : 'light');
		});

		$('#dbx-view-sqltext-dialog').on('shown.bs.modal', function (e) {
			var p = _pendingOpen;
			_pendingOpen = null;
			var data = p ? { objectname: p.title || '', sqldialect: p.dialect || '', tooltip: p.text || '' } : $(e.relatedTarget).data();
			$('#dbx-view-sqltext-objectName', this).text(data.objectname);
			$('#dbx-view-sqltext-sqlDialect', this).text(data.sqldialect);
			$('#dbx-view-sqltext-content',    this).text(data.tooltip);
			if ((p && p.format) || (window.dbxSqlFormat && window.dbxSqlFormat.isAutoFormat())) sqlTextDialogFormatSQL(true);
			Prism.highlightAll();
			$('.modal-body', this).animate({ scrollTop: 0 }, 'slow');
		});

		$('#dbx-view-lockTable-dialog').on('shown.bs.modal', function (e) {
			var data = $(e.relatedTarget).data();
			$('#dbx-view-lockTable-objectName', this).text(data.objectname);
			$('#dbx-view-lockTable-content',    this).html(data.tooltip);
			$('.modal-body', this).animate({ scrollTop: 0 }, 'slow');
		});
	}

	// -------------------------------------------------------------------------
	// Bootstrap
	// -------------------------------------------------------------------------
	$(document).ready(function () {
		_injectHtml();
		_initHandlers();
	});

}());

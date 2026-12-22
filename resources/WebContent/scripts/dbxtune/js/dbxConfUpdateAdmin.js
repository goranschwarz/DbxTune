/**
 * dbxConfUpdateAdmin.js - Admin UI for checking, visually diffing, upgrading, creating,
 * and restoring DbxTune / DbxCentral configuration files in ${DBXTUNE_CONF_DIR}.
 *
 * Backed by ConfUpdateAdminServlet (/admin/conf-update) and DbxConfUpdater.java.
 * Uses locally bundled jsdiff 9.0.0, diff2html 3.4.56, Prism 1.30.0, and CodeMirror 5.65.18.
 */
var dbxConfUpdateAdmin = (function()
{
	'use strict';

	var API_URL           = '/admin/conf-update';
	var JSDIFF_URL        = '/scripts/jsdiff/9.0.0/diff.min.js';
	var DIFF2HTML_JS_URL  = '/scripts/diff2html/3.4.56/diff2html.min.js';
	var DIFF2HTML_CSS_URL = '/scripts/diff2html/3.4.56/diff2html.min.css';
	var PRISM_JS_URL      = '/scripts/prism/prism-1.30.0.js';
	var PRISM_CSS_URL     = '/scripts/prism/prism-1.30.0.css';
	var CM_JS_URL         = '/scripts/codemirror/5.65.18/codemirror.min.js';
	var CM_ACTIVE_JS_URL  = '/scripts/codemirror/5.65.18/addon/selection/active-line.min.js';
	var CM_CSS_URL        = '/scripts/codemirror/5.65.18/codemirror.min.css';
	var CM_DARK_CSS_URL   = '/scripts/codemirror/5.65.18/theme/material-darker.min.css';

	var STORAGE_DIFF_FORMAT  = 'dbxConfUpdate.diffFormat';   // 'split' | 'unified'
	var STORAGE_DIFF_CONTEXT = 'dbxConfUpdate.diffContext';  // '3' | '10' | 'all'

	var _diffLibsPromise = null;
	var _cmLibsPromise   = null;
	var _styleInjected   = false;

	function esc(v)
	{
		return $('<span>').text(v === null || v === undefined ? '' : String(v)).html();
	}

	/** A property catalog text (plain text, `backticks` = code) as HTML */
	function propDocText(s)
	{
		return esc(s).replace(/`([^`]+)`/g, '<code>$1</code>');
	}

	/** The tooltip for a key: description + default/unit/since (the property catalog entry from the servlet's propDocs) */
	function propDocTitle(doc)
	{
		var t = (doc.desc || '').replace(/`/g, '');
		if (doc['default'] !== undefined && !doc.sensitive) t += '\nDefault: ' + doc['default'] + (doc.unit ? ' (' + doc.unit + ')' : '');
		else if (doc.unit)                                  t += '\nUnit: ' + doc.unit;
		if (doc.since)                                      t += '\nSince: ' + doc.since;
		if (doc.restartRequired)                            t += '\nRead at start: a restart is needed';
		return t;
	}

	/** The property catalog's tool name for a template file: 'sqlserver.GENERIC.conf' -> 'sqlserver', 'DBX_CENTRAL.conf' -> 'central' ('' = not known) */
	function catalogTool(templateFile)
	{
		var n = String(templateFile || '').toLowerCase();
		if (n.indexOf('dbx_central') === 0)
			return 'central';
		var first = n.split('.')[0];
		return ['ase', 'sqlserver', 'postgres', 'oracle', 'mysql', 'db2', 'hana', 'iq', 'rs', 'rax'].indexOf(first) >= 0 ? first : '';
	}

	/** The description shown under a key in the Properties table */
	function propDocHtml(doc)
	{
		var title = propDocTitle(doc).replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
		// At most 2 lines (a long text is in the tooltip, and a click shows it all)
		return '<div class="dbx-cu-propdoc text-muted small fw-normal" style="word-break:normal; white-space:pre-line; font-family:var(--bs-body-font-family);'
			+ ' display:-webkit-box; -webkit-box-orient:vertical; -webkit-line-clamp:2; overflow:hidden; cursor:help;"'
			+ ' onclick="this.style.webkitLineClamp = this.style.webkitLineClamp === \'unset\' ? \'2\' : \'unset\';" title="' + title + '">'
			+ (doc.level === 'ADVANCED' ? '<span class="badge text-bg-light border me-1" title="Advanced / expert setting">advanced</span>' : '')
			+ propDocText(doc.desc)
			+ (doc.since ? ' <span class="text-nowrap opacity-75">&middot; since ' + esc(doc.since) + '</span>' : '')
			+ '</div>';
	}

	/** ' title="<full path>"' (file names show their full path as a tooltip) */
	function titleAttr(path)
	{
		return path ? ' title="' + esc(path) + '"' : '';
	}

	// a <select class="dbx-path-sel"> of files: its tooltip is the full path of the selected option
	$(document).on('mouseenter change', 'select.dbx-path-sel', function()
	{
		$(this).attr('title', $(this).find('option:selected').attr('title') || '');
	});

	function humanBytes(bytes)
	{
		if (bytes === null || bytes === undefined || isNaN(bytes))
			return '';
		if (bytes < 1024)
			return bytes + ' B';
		if (bytes < 1024 * 1024)
			return (bytes / 1024).toFixed(1) + ' KB';
		return (bytes / (1024 * 1024)).toFixed(2) + ' MB';
	}

	function isDarkTheme()
	{
		return document.documentElement.getAttribute('data-theme') === 'dark';
	}

	function ensureStylesheet(href)
	{
		if (!document.querySelector('link[href="' + href + '"]'))
		{
			var link = document.createElement('link');
			link.rel  = 'stylesheet';
			link.href = href;
			document.head.appendChild(link);
		}
	}

	function loadScriptOnce(url, checkFn)
	{
		if (checkFn())
			return Promise.resolve();
		return new Promise(function(resolve, reject)
		{
			var script = document.createElement('script');
			script.src = url;
			script.onload  = function() { if (checkFn()) resolve(); else reject(new Error('Library missing after loading ' + url)); };
			script.onerror = function() { reject(new Error('Failed to load ' + url)); };
			document.head.appendChild(script);
		});
	}

	function loadDiffLibs()
	{
		if (!_diffLibsPromise)
		{
			ensureStylesheet(DIFF2HTML_CSS_URL);
			ensureStylesheet(PRISM_CSS_URL);
			if (!window.Prism)
			{
				window.Prism = { manual: true };
			}
			_diffLibsPromise = Promise.all([
				loadScriptOnce(JSDIFF_URL,       function() { return window.Diff && typeof window.Diff.createTwoFilesPatch === 'function'; }),
				loadScriptOnce(DIFF2HTML_JS_URL, function() { return window.Diff2Html && typeof window.Diff2Html.html === 'function'; }),
				loadScriptOnce(PRISM_JS_URL,     function() { return window.Prism && typeof window.Prism.highlight === 'function'; })
			]).catch(function(err) { _diffLibsPromise = null; throw err; });
		}
		return _diffLibsPromise;
	}

	function loadCodeMirrorLibs()
	{
		if (!_cmLibsPromise)
		{
			ensureStylesheet(CM_CSS_URL);
			ensureStylesheet(CM_DARK_CSS_URL);
			_cmLibsPromise = loadScriptOnce(CM_JS_URL, function() { return window.CodeMirror && typeof window.CodeMirror.fromTextArea === 'function'; })
				.then(function()
				{
					registerPropertiesMode();
					registerPlainFileModes();
					ensureStylesheet(CM_HINT_CSS_URL);
					return Promise.all([
						loadScriptOnce(CM_ACTIVE_JS_URL, function() { return true; }),
						loadScriptOnce(CM_HINT_JS_URL,   function() { return typeof window.CodeMirror.showHint === 'function'; })
					]);
				})
				.catch(function(err) { _cmLibsPromise = null; throw err; });
		}
		return _cmLibsPromise;
	}

	// =====================================================================
	// Property assist for the .conf editors, from the property dictionary (/api/property-catalog, only this file's tool):
	//   Ctrl+Space    a key: 'CmSumm' = starts with, '*alarm*lock' = contains these, in this order, '?words' = search the descriptions;
	//                 after the '=': the value (true / false, the default)
	//   hover a key   what it means
	//   unknown key   a yellow underline (a typo?)
	// =====================================================================
	var CATALOG_API_URL = '/api/property-catalog';
	var VALIDATE_URL    = '/admin/property-validate';
	// 'encrypted:' hides a value (no plain text when the file is shown, mailed or pasted), it does not make it secure: the key is in DbxTune's source
	var SECRET_NOTE     = 'An encrypted value is hidden, not secure: anyone who can read the file and knows DbxTune can decrypt it. '
		+ 'The real protection is the file\'s permissions, or the password file (~/.passwd.enc) for the DBMS and SSH logins.';
	var SECRET_PLAIN    = 'A secret (password, API key, token) in plain text: encrypt it so it is not in plain text in the file.';   // DbxCentral checks the values with the collectors' own checks (PropertyValidateServlet)
	var CM_HINT_JS_URL  = '/scripts/codemirror/5.65.18/addon/hint/show-hint.min.js';
	var CM_HINT_CSS_URL = '/scripts/codemirror/5.65.18/addon/hint/show-hint.min.css';
	var MAX_HINTS       = 300;
	var _catalogs       = {};   // tool ('' = all tools) -> Promise of the catalog (null if it could not be read)

	var HAS_PLACEHOLDER  = /<[A-Za-z_]+>|\{[A-Za-z_]+\}/;   // as PropertyCatalog.PLACEHOLDER
	var CM_PLACEHOLDERS  = ['<CM_NAME>', '<CMNAME>'];
	var KEY_LINE_RE      = /^(\s*#*\s*)([A-Za-z_][\w.<>{}$\-]*)(\s*[=:])/;   // [1] indent + '#', [2] key: also a commented-out key
	var KEY_CHARS_RE     = /[\w.<>{}*$\-]/;

	var ASSIST_HELP = '<span class="text-nowrap"><kbd>Ctrl</kbd>+<kbd>Space</kbd>: complete a key</span> (<code>*</code> = any text, <code>?words</code> = search the descriptions; after <code>=</code>: the value), hover a key to see what it means.'
		+ ' <span class="text-nowrap"><kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>Space</kbd>: the Properties panel.</span>';

	var SERVERLIST_HELP = '<span class="text-nowrap"><kbd>Ctrl</kbd>+<kbd>Space</kbd>: a new server entry or <code>#FORMAT</code> row (empty line), the start scripts and the switches (field 4)</span>; hover a word to see what it means.';

	var INTERNAL_NOTE = 'Internal: not one of the documented settings. It works, but it may change or go away in a later version: change it only if you know why (or were told to).';

	var PANEL_PREFS_KEY = 'dbxConfEditor.propertiesPanel';   // localStorage: { open, width, q, adv, internal }
	var PANEL_DEFAULT_W = 380, PANEL_MIN_W = 240, PANEL_MAX_ROWS = 200;

	var TOOL_NAMES = { ase: 'AseTune', sqlserver: 'SqlServerTune', postgres: 'PostgresTune', oracle: 'OracleTune', mysql: 'MySqlTune', db2: 'Db2Tune',
		hana: 'HanaTune', iq: 'IqTune', rs: 'RsTune', rax: 'RaxTune', central: 'DbxCentral' };

	function loadPropertyCatalog(tool)
	{
		tool = tool || '';
		if (!_catalogs[tool])
		{
			_catalogs[tool] = new Promise(function(resolve)
			{
				$.ajax({ url: CATALOG_API_URL, data: tool ? { tool: tool, internal: true } : { internal: true }, dataType: 'json' })
					.done(function(rows) { resolve(buildCatalog(rows || [], tool)); })
					.fail(function() { delete _catalogs[tool]; resolve(null); });
			});
		}
		return _catalogs[tool];
	}

	/** "<CM_NAME>.postponeTime" -> /^[^.]+\.postponeTime$/ (as PropertyCatalog.toPattern: a placeholder at the end may hold dots) */
	function patternRegExp(key)
	{
		var rx = /<[A-Za-z_]+>|\{[A-Za-z_]+\}/g, re = '', last = 0, m;
		while ((m = rx.exec(key)) !== null)
		{
			re += key.substring(last, m.index).replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + (m.index + m[0].length === key.length ? '.+' : '[^.]+');
			last = m.index + m[0].length;
		}
		return new RegExp('^' + re + key.substring(last).replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '$');
	}

	/** The rows of /api/property-catalog: one row per key (this tool's own entry first), the patterns, the CM names, lookup() */
	function buildCatalog(rows, tool)
	{
		var byKey = {}, list = [], patterns = [], cmNames = {}, cms = null;
		rows.forEach(function(r)
		{
			if (r.kind === 'CM')   // the tool's Counter Models (also those without settings): not keys
			{
				cms = cms || {};
				cms[r.key] = r;
				cmNames[r.key] = true;
				return;
			}
			var prev = byKey[r.key];
			if (prev && !(tool && r.tools && r.tools.indexOf(tool) >= 0 && !(prev.tools && prev.tools.indexOf(tool) >= 0)))
				return;
			if (prev)
				list[list.indexOf(prev)] = r;
			else
				list.push(r);
			byKey[r.key] = r;
		});
		list.forEach(function(r)
		{
			if (HAS_PLACEHOLDER.test(r.key))
				patterns.push({ row: r, re: patternRegExp(r.key), literal: r.key.replace(/<[A-Za-z_]+>|\{[A-Za-z_]+\}/g, '').length });
			else
			{
				var m = /^(Cm[A-Z][A-Za-z0-9_]*)\./.exec(r.key);
				if (m)
					cmNames[m[1]] = true;
			}
		});
		patterns.sort(function(a, b) { return b.literal - a.literal; });   // the most specific pattern first
		list.sort(function(a, b) { return a.key.toLowerCase() < b.key.toLowerCase() ? -1 : 1; });
		return {
			tool:    tool,
			rows:    list,
			cmNames: Object.keys(cmNames).sort(),
			cms:     cms,   // name -> { key, desc: the display name }; null = an older DbxCentral: no CM name check
			lookup:  function(key)
			{
				if (byKey[key] && !HAS_PLACEHOLDER.test(key))
					return byKey[key];
				for (var i = 0; i < patterns.length; i++)
					if (patterns[i].re.test(key))
						return patterns[i].row;
				return byKey[key] || null;
			}
		};
	}

	/**
	 * How a typed word matches a row: null = no match, otherwise { score, ranges (in the key), words (the ?words) }.
	 * 'CmSumm' = the key starts with it, '*alarm*lock' = the key contains 'alarm' and then 'lock', '?blocking time' = every word in the key or the description
	 */
	function matchRow(query, row)
	{
		var lk = row.key.toLowerCase();
		if (query.charAt(0) === '?')
		{
			var words = query.substring(1).toLowerCase().split(/\s+/).filter(Boolean);
			var desc = (row.desc || '').toLowerCase(), inKey = 0, ranges = [];
			for (var i = 0; i < words.length; i++)
			{
				var k = lk.indexOf(words[i]);
				if (k >= 0)
				{
					inKey++;
					ranges.push([k, k + words[i].length]);
				}
				else if (desc.indexOf(words[i]) < 0)
					return null;
			}
			return { score: inKey, ranges: ranges, words: words };
		}
		var parts = query.toLowerCase().split('*'), pos = 0, rngs = [];
		if (parts.length === 1)
			return lk.indexOf(parts[0]) === 0 ? { score: 0, ranges: parts[0] ? [[0, parts[0].length]] : [], words: [] } : null;
		for (var p = 0; p < parts.length; p++)
		{
			if (!parts[p])
				continue;
			var at = lk.indexOf(parts[p], pos);
			if (at < 0 || (p === 0 && at !== 0))   // no leading '*': the key starts with the first part
				return null;
			rngs.push([at, at + parts[p].length]);
			pos = at + parts[p].length;
		}
		return { score: 0, ranges: rngs, words: [] };
	}

	/** text as HTML, the ranges ([from, to]) wrapped in <tag> */
	function markRanges(text, ranges, tag)
	{
		var rs = ranges.slice().sort(function(a, b) { return a[0] - b[0]; }), html = '', pos = 0;
		rs.forEach(function(r)
		{
			if (r[1] <= pos)
				return;
			var from = Math.max(r[0], pos);
			html += esc(text.substring(pos, from)) + '<' + tag + '>' + esc(text.substring(from, r[1])) + '</' + tag + '>';
			pos = r[1];
		});
		return html + esc(text.substring(pos));
	}

	/** Every place of the words in the text (for <mark>) */
	function wordRanges(text, words)
	{
		var lt = (text || '').toLowerCase(), ranges = [];
		(words || []).forEach(function(w)
		{
			for (var at = lt.indexOf(w); w && at >= 0; at = lt.indexOf(w, at + w.length))
				ranges.push([at, at + w.length]);
		});
		return ranges;
	}

	/** A row as HTML for the info box and the hover: key, badges, description, default, unit, since, read at start */
	function assistRowHtml(row, words, extra)
	{
		var internal = row.level === 'INTERNAL';
		var desc = row.desc || (internal ? 'No description.' : '');
		var meta = [];
		if (row['default'] !== undefined && row['default'] !== '') meta.push('default: <code>' + esc(row['default']) + '</code>');
		if (row.unit)            meta.push('unit: ' + esc(row.unit));
		if (row.type)            meta.push('type: ' + esc(row.type));
		if (row.check)           meta.push('checked as: ' + esc(row.check === 'RegExp' ? 'a regular expression (Java)' : row.check));
		if (row.since)           meta.push('since ' + esc(row.since));
		if (row.restartRequired) meta.push('<span class="text-warning-emphasis">read at start: a restart is needed</span>');
		return '<div class="dbx-pa-key">' + esc(row.key)
			+ (row.deprecated ? ' <span class="badge text-bg-secondary">deprecated</span>' : '')
			+ (row.level === 'ADVANCED' ? ' <span class="badge text-bg-light border">advanced</span>' : '')
			+ (internal ? ' <span class="badge text-bg-warning">internal</span>' : '')
			+ (row.sensitive ? ' <span class="badge text-bg-light border">secret</span>' : '') + '</div>'
			+ (internal ? '<div class="dbx-pa-internal">' + esc(INTERNAL_NOTE) + '</div>' : '')
			+ (row.deprecated ? '<div class="dbx-pa-internal">' + esc(deprecatedPlain(row)) + '</div>' : '')
			+ (HAS_PLACEHOLDER.test(row.key) ? '<div class="dbx-pa-meta"><i>A pattern: the part in brackets is a name (a Counter Model, a provider, ...).</i></div>' : '')
			+ '<div class="dbx-pa-desc">' + (words && words.length ? markRanges(desc, wordRanges(desc, words), 'mark') : propDocText(desc)) + '</div>'
			+ (meta.length ? '<div class="dbx-pa-meta">' + meta.join(' &middot; ') + '</div>' : '')
			+ (extra || '');
	}

	/** Word wrap of a key's comment: at COMMENT_WIDTH, but no break when the rest of the paragraph ends within COMMENT_SLACK after it (as DbxCentralConfTemplateWriter) */
	var COMMENT_WIDTH = 120, COMMENT_SLACK = 30;

	/** The description of a key as '## ' lines (a newline in the text is kept), the default on a line of its own */
	function descCommentLines(row, indent)
	{
		var out = [];
		String(row.desc).replace(/\r/g, '').split('\n').forEach(function(p)
		{
			var words = $.trim(p).split(/ +/), line = indent + '##', empty = line.length;
			words.forEach(function(word, w)
			{
				if (!word)
					return;
				if (line.length > empty && line.length + 1 + word.length > COMMENT_WIDTH
					&& line.length + 1 + words.slice(w).join(' ').length > COMMENT_WIDTH + COMMENT_SLACK)
				{
					out.push(line);
					line = indent + '##';
				}
				line += ' ' + word;
			});
			out.push(line);
		});
		if (row['default'] !== undefined && row['default'] !== '' && !row.sensitive)
			out.push(indent + '## [default: ' + row['default'] + (row.unit ? ' ' + row.unit : '') + ']');
		return out;
	}

	/** Why a deprecated key is struck through (plain text) */
	function deprecatedPlain(row)
	{
		return 'Deprecated: still read, but ' + (row.replacedBy ? 'use \'' + row.replacedBy + '\' instead.' : 'it should not be used any more.');
	}

	/** A floating box (one per name) for the completion info and the hover */
	function assistBox(name)
	{
		var $b = $('#dbx-pa-' + name);
		if (!$b.length)
			$b = $('<div id="dbx-pa-' + name + '" class="dbx-pa-box" style="display:none;"></div>').appendTo(document.body);
		return $b;
	}

	/** Put the box beside a rectangle (right of it, or left if there is no room), inside the window */
	function placeBox($b, rect, below)
	{
		$b.css({ left: 0, top: 0 }).show();
		var w = $b.outerWidth(), h = $b.outerHeight(), left, top;
		if (below)
		{
			left = Math.min(rect.left, window.innerWidth - w - 4);
			top  = rect.bottom + 4 + h < window.innerHeight ? rect.bottom + 4 : rect.top - h - 4;
		}
		else
		{
			left = rect.right + 4 + w < window.innerWidth ? rect.right + 4 : rect.left - w - 4;
			top  = Math.min(rect.top, window.innerHeight - h - 4);
		}
		$b.css({ left: Math.max(4, left), top: Math.max(4, top) });
	}

	/**
	 * fn(lineHandle, match) for every line: match = KEY_LINE_RE on the line, null on a value's continuation line
	 * (the line before ends with an odd number of '\': "    where a = 1" in a SQL is not a key)
	 */
	function eachKeyLine(cm, fn)
	{
		var cont = false;
		cm.eachLine(function(lh)
		{
			var t = lh.text, bs = /\\+$/.exec(t);
			var m = cont ? null : KEY_LINE_RE.exec(t);
			var comment = !cont && /^\s*[#!]/.test(t);   // a comment line does not continue
			cont = !comment && !!bs && bs[0].length % 2 === 1;
			fn(lh, m);
		});
	}

	/** The key of line 'ln' (KEY_LINE_RE match), null when the line continues the value of the line before */
	function keyLineMatch(cm, ln)
	{
		var n = 0, bs;
		while (ln - n - 1 >= 0 && (bs = /\\+$/.exec(cm.getLine(ln - n - 1))) && bs[0].length % 2 === 1)
			n++;
		if (n > 0 && !/^\s*[#!]/.test(cm.getLine(ln - n)))   // the first of the lines ending with '\' is not a comment
			return null;
		return KEY_LINE_RE.exec(cm.getLine(ln) || '');
	}

	/** The keys that are set (not commented out) in the editor: key -> line number */
	function keysInEditor(cm)
	{
		var keys = {};
		eachKeyLine(cm, function(lh, m)
		{
			if (m && m[1].indexOf('#') < 0 && keys[m[2]] === undefined)
				keys[m[2]] = cm.getLineNumber(lh);
		});
		return keys;
	}

	// ---- User Defined Counters (udc.<UDC_NAME>.xxx) ----
	var UDC_KEY_RE = /^(hostmon\.)?udc\.([^.]+)\./;

	/** The UDC names in the editor (udc.X.... or, with host = true, hostmon.udc.X....) */
	function udcNamesInEditor(cm, host)
	{
		var names = {};
		eachKeyLine(cm, function(lh, m)
		{
			var u = m && m[1].indexOf('#') < 0 && UDC_KEY_RE.exec(m[2]);
			if (u && !!u[1] === !!host && !HAS_PLACEHOLDER.test(u[2]))
				names[u[2]] = true;
		});
		return Object.keys(names).sort();
	}

	/** What is wrong with a UDC name: { error: true } = the collector refuses it (CountersModel.checkForValidCmName), a hint, or null */
	function udcNameProblem(name)
	{
		if (/^cm/i.test(name))              return { error: true, text: 'The collector refuses this name: "Cm" at the start is only for the built-in Counter Models. Start it with "Udc".' };
		if (name.length > 20)               return { error: true, text: 'The collector refuses this name: at most 20 characters (it has ' + name.length + ').' };
		if (!/^[A-Za-z0-9]+$/.test(name))   return { error: true, text: 'The collector refuses this name: only letters and digits.' };
		if (!/^Udc/.test(name))             return { error: false, text: 'Works, but User Defined Counter names start with "Udc" (UdcMyCounter): then they are easy to tell from the built-in "Cm" ones.' };
		return null;
	}

	/** A User Defined Counter that works on the tool's DBMS (one row per pk; diff = counters; a graph of the rate) */
	var UDC_EXAMPLES = {
		ase:       { name: 'UdcSysWaits',   displayName: 'System Waits (UDC)',          description: 'What the ASE server waits on (master..monSysWaits)',
		             sql: ['select WaitEventID, Waits, WaitTime', 'from master..monSysWaits'], pk: 'WaitEventID', diff: 'Waits, WaitTime',
		             needRole: 'mon_role', toolTipMonTables: 'monSysWaits', graph: { label: 'System Wait Time (UDC)', cols: 'WaitTime', methods: 'rateSum', labels: 'Wait time per second' } },
		sqlserver: { name: 'UdcWaitStats',  displayName: 'Wait Statistics (UDC)',       description: 'What the SQL Server waits on (sys.dm_os_wait_stats)',
		             sql: ['select wait_type, waiting_tasks_count, wait_time_ms, signal_wait_time_ms', 'from sys.dm_os_wait_stats', 'where waiting_tasks_count > 0'],
		             pk: 'wait_type', diff: 'waiting_tasks_count, wait_time_ms, signal_wait_time_ms',
		             graph: { label: 'Wait Time per second (UDC)', cols: 'wait_time_ms, signal_wait_time_ms', methods: 'rateSum, rateSum', labels: 'Wait time ms, Signal wait time ms' } },
		postgres:  { name: 'UdcDbXacts',    displayName: 'Database Transactions (UDC)', description: 'Commits, rollbacks and block reads per database (pg_stat_database)',
		             sql: ['select datname, xact_commit, xact_rollback, blks_read, blks_hit', 'from pg_stat_database', 'where datname is not null'],
		             pk: 'datname', diff: 'xact_commit, xact_rollback, blks_read, blks_hit',
		             graph: { label: 'Transactions per second (UDC)', cols: 'xact_commit, xact_rollback', methods: 'rateSum, rateSum', labels: 'Commits, Rollbacks' } },
		oracle:    { name: 'UdcSysEvents',  displayName: 'System Events (UDC)',         description: 'What the Oracle instance waits on (v$system_event, no idle events)',
		             sql: ['select event, total_waits, time_waited_micro', 'from v$system_event', "where wait_class <> 'Idle'"], pk: 'event', diff: 'total_waits, time_waited_micro',
		             graph: { label: 'Wait Time per second (UDC)', cols: 'time_waited_micro', methods: 'rateSum', labels: 'Wait time us' } },
		mysql:     { name: 'UdcWaitEvents', displayName: 'Wait Events (UDC)',           description: 'Wait events (performance_schema.events_waits_summary_global_by_event_name)',
		             sql: ['select EVENT_NAME, COUNT_STAR, SUM_TIMER_WAIT', 'from performance_schema.events_waits_summary_global_by_event_name', 'where COUNT_STAR > 0'],
		             pk: 'EVENT_NAME', diff: 'COUNT_STAR, SUM_TIMER_WAIT',
		             graph: { label: 'Waits per second (UDC)', cols: 'COUNT_STAR', methods: 'rateSum', labels: 'Waits' } },
		db2:       { name: 'UdcDbActivity', displayName: 'Database Activity (UDC)',     description: 'Commits, rollbacks and rows read per member (MON_GET_DATABASE)',
		             sql: ['select MEMBER, TOTAL_APP_COMMITS, TOTAL_APP_ROLLBACKS, ROWS_READ', 'from TABLE(MON_GET_DATABASE(-2))'],
		             pk: 'MEMBER', diff: 'TOTAL_APP_COMMITS, TOTAL_APP_ROLLBACKS, ROWS_READ',
		             graph: { label: 'Commits per second (UDC)', cols: 'TOTAL_APP_COMMITS, TOTAL_APP_ROLLBACKS', methods: 'rateSum, rateSum', labels: 'Commits, Rollbacks' } },
		other:     { name: 'UdcMyCounter',  displayName: 'My Counter (UDC)',            description: 'Replace the SQL, pk and diff with your own',
		             sql: ['select my_key_column, my_counter_column', 'from my_table'], pk: 'my_key_column', diff: 'my_counter_column',
		             graph: { label: 'My Counter per second (UDC)', cols: 'my_counter_column', methods: 'rateSum', labels: 'My counter' } }
	};

	/** The UDC example block (as the native GUI's wizard writes it) for a tool, with 'name' as the counter name */
	function udcExampleText(tool, name)
	{
		var x = UDC_EXAMPLES[tool] || UDC_EXAMPLES.other, p = 'udc.' + name + '.', lines = [];
		function kv(k, v) { lines.push((p + k + '                              ').substring(0, p.length + 27) + '= ' + v); }
		lines.push('### ================================================================================');
		lines.push('### BEGIN: UDC(User Defined Counter) - ' + name);
		lines.push('### --------------------------------------------------------------------------------');
		lines.push('## name: at most 20 letters and digits, not starting with "Cm" (the built-in counters): start it with "Udc".');
		lines.push('## The collector reads its User Defined Counters when it starts: restart it after a change.');
		kv('name', name);
		kv('displayName', x.displayName);
		kv('description', x.description);
		lines.push('## sql: one row per pk. On several lines: start the value with \\, each line with \\ (that keeps the indent), end each line but the last with \\n\\');
		kv('sql', '\\');
		x.sql.forEach(function(s, i) { lines.push('\\    ' + s + (i < x.sql.length - 1 ? ' \\n\\' : '')); });
		lines.push('## pk: the columns that make a row unique. diff: the counters (only growing): their difference and rate per second are calculated');
		kv('pk', x.pk);
		kv('diff', x.diff);
		kv('negativeDiffCountersToZero', 'true');
		if (x.needRole)         kv('needRole', x.needRole);
		if (x.toolTipMonTables) kv('toolTipMonTables', x.toolTipMonTables);
		lines.push('## graph (optional): byCol = one line per column (rateSum = the rate of all rows added together), byRow = one line per row');
		kv('graph', 'true');
		kv('graph.type', 'byCol');
		kv('graph.label', x.graph.label);
		kv('graph.data.cols', x.graph.cols);
		kv('graph.data.methods', x.graph.methods);
		kv('graph.data.labels', x.graph.labels);
		lines.push('### ================================================================================');
		lines.push('### END: UDC(User Defined Counter) - ' + name);
		lines.push('### --------------------------------------------------------------------------------');
		lines.push('');   // an empty line before what follows
		return lines.join('\n');
	}

	/** Before a save: the values the collector would not accept, true = save anyway (or nothing wrong) */
	function confirmValueProblems(assist)
	{
		var list = assist ? assist.problems() : [];
		if (!list.length)
			return true;
		var lines = list.slice(0, 10).map(function(p) { return '  line ' + (p.line + 1) + ': ' + p.key + ' = ' + p.value + '\n      ' + p.error; });
		return confirm(list.length + ' value(s) the collector would not accept:\n\n' + lines.join('\n')
			+ (list.length > 10 ? '\n  ...and ' + (list.length - 10) + ' more' : '') + '\n\nSave anyway?');
	}

	/**
	 * Adds Ctrl+Space completion, the hover and the unknown-key underline to the CodeMirror editor of a .conf file.
	 * @param tool  the dictionary's tool of the file ('ase', 'central', ...), '' = not known (all tools)
	 * @param aopts { secrets: true } = mark the secrets in plain text, Encrypt them, a password prompt when a secret key is inserted (a .conf file that is saved with plainWrite)
	 * @return { lookup(key) }: the dictionary entry of a key (null while the dictionary is loading, or for an unknown key); 'ready' is triggered on cm when it is loaded
	 */
	function attachPropertyAssist(cm, tool, aopts)
	{
		aopts = aopts || {};
		var cat = null, toolText = tool ? (TOOL_NAMES[tool] || tool) : 'all tools';
		var $info = assistBox('info'), $tip = assistBox('tip');

		loadPropertyCatalog(tool).then(function(c)
		{
			cat = c;
			markUnknownKeys();
			window.CodeMirror.signal(cm, 'cursorActivity', cm);   // the cursor-line help, now with the dictionary
		});

		cm.addKeyMap({ 'Ctrl-Space': function() { complete(); } });
		// Escape closes the list only, not the modal dialog around the editor
		cm.on('keydown', function(cm2, ev)
		{
			if (ev.key === 'Escape' && cm2.state.completionActive)
				ev.stopPropagation();
		});

		function complete()
		{
			if (cm.getOption('readOnly'))
				return;
			if (!cat)
			{
				$info.html('<i class="fa fa-spinner fa-spin"></i> Loading the property dictionary...');
				placeBox($info, cm.cursorCoords(true, 'window'), true);
				setTimeout(function() { $info.hide(); }, 1500);
				return;
			}
			cm.showHint({ hint: hintAtCursor, completeSingle: false, closeCharacters: /[()\[\]{};>,]/ });
		}

		// ---- what is before the cursor: a key (or *wildcard / ?words), or a value ----
		function hintAtCursor(cm2)
		{
			var cur = cm2.getCursor('from'), line = cm2.getLine(cur.line), before = line.substring(0, cur.ch);   // 'from': a selected value is replaced, not a filter
			var vm = /^\s*#*\s*([A-Za-z_][\w.<>{}$\-]*)\s*[=:]\s*/.exec(before);
			if (vm)
				return valueHints(vm[1], { line: cur.line, ch: vm[0].length }, { line: cur.line, ch: line.length }, before.substring(vm[0].length));

			var km = /^(\s*(?:#+\s*)?)(.*)$/.exec(before), text = km[2];
			if (text.charAt(0) !== '?' && !/^[\w.<>{}*$\-]*$/.test(text))
				return null;   // comment text
			var end = cur.ch;
			while (text.charAt(0) !== '?' && end < line.length && KEY_CHARS_RE.test(line.charAt(end)))
				end++;   // Ctrl+Space in the middle of a key: replace all of it
			return keyHints(text, { line: cur.line, ch: km[1].length }, { line: cur.line, ch: end });
		}
		hintAtCursor.supportsSelection = true;   // Ctrl+Space on the selected default value (after a pick): the value list

		function keyHints(query, from, to)
		{
			var inFile = keysInEditor(cm), hits = [];
			// a new User Defined Counter (an example): on an empty line, or for 'u', 'ud', 'udc', 'new' (not in DBX_CENTRAL.conf)
			var udcItem = tool !== 'central' && (query === '' || /^(u|ud|udc|n|ne|new)$/i.test(query)) ? {
				text:   '',
				udc:    true,
				hint:   insertUdcExample,
				render: function(el) { el.innerHTML = '<span class="dbx-pa-hk"><i class="fa fa-plus-circle"></i> New User Defined Counter (an example)</span><span class="dbx-pa-def">udc.Udc...</span>'; }
			} : null;
			cat.rows.forEach(function(r)
			{
				var m = matchRow(query, r);
				if (m)
					hits.push({ row: r, m: m, line: inFile[r.key] });
			});
			// not yet in the file first, the internal and deprecated keys after the documented ones, then (for ?words) the key hits first; the rows are sorted by key
			hits.sort(function(a, b) { return ((a.line !== undefined) - (b.line !== undefined)) || ((a.row.level === 'INTERNAL' || !!a.row.deprecated) - (b.row.level === 'INTERNAL' || !!b.row.deprecated)) || (b.m.score - a.m.score); });
			var shown = hits.slice(0, MAX_HINTS);
			var data = {
				from: from,
				to:   to,
				list: (udcItem ? [udcItem] : []).concat(shown.map(function(h)
				{
					return {
						text:   h.row.key,
						hit:    h,
						hint:   applyKey,
						render: function(el)
						{
							var def = h.row['default'] !== undefined ? String(h.row['default']) : '';
							el.innerHTML = '<span class="dbx-pa-hk">' + markRanges(h.row.key, h.m.ranges, 'b') + '</span>'
								+ (h.row.level === 'ADVANCED' ? '<span class="dbx-pa-adv">adv</span>' : '')
								+ (h.row.level === 'INTERNAL' ? '<span class="dbx-pa-adv dbx-pa-int" title="Internal: not one of the documented settings">int</span>' : '')
								+ (h.row.deprecated ? '<span class="dbx-pa-adv" title="' + esc(deprecatedPlain(h.row)) + '">old</span>' : '')
								+ (h.line !== undefined ? '<span class="dbx-pa-in" title="Already set in this file (line ' + (h.line + 1) + ')">&#10003;</span>' : '')
								+ '<span class="dbx-pa-def">' + esc(def) + '</span>';
							if (h.line !== undefined)
								el.className += ' dbx-pa-infile';
						}
					};
				}))
			};
			var foot = '<div class="dbx-pa-foot">' + (hits.length > shown.length ? 'First ' + shown.length + ' of ' : '') + hits.length + ' of ' + cat.rows.length + ' ' + esc(toolText) + ' keys'
				+ ' &middot; <code>*</code> = any text &middot; <code>?words</code> = search the descriptions &middot; <span class="dbx-pa-adv dbx-pa-int">int</span> = internal (last)</div>';
			if (!hits.length && !udcItem)
			{
				$info.html(foot + '<div class="dbx-pa-meta">No key matches <code>' + esc(query) + '</code>.</div>');
				placeBox($info, cm.cursorCoords(true, 'window'), true);
				setTimeout(function() { $info.hide(); }, 2500);
				return null;
			}
			window.CodeMirror.on(data, 'select', function(c, el)
			{
				if (c.udc)
				{
					$info.html(foot + '<div class="dbx-pa-key">New User Defined Counter</div>'
						+ '<div class="dbx-pa-desc">Inserts an example that works on ' + esc(toolText === 'all tools' ? 'a DBMS (replace the SQL)' : toolText + "'s DBMS")
						+ ': the SQL, the primary key, the counters (diff) and a graph, each with a short help line, as the native GUI\'s wizard writes it.\n'
						+ 'The name is selected in every line: type the new one (it starts with <code>Udc</code>).</div>'
						+ '<div class="dbx-pa-meta">The collector reads its User Defined Counters when it starts: restart it after a change.</div>');
					placeBox($info, el.parentNode.getBoundingClientRect(), false);
					return;
				}
				$info.html(foot + assistRowHtml(c.hit.row, c.hit.m.words,
					c.hit.line !== undefined ? '<div class="dbx-pa-meta">&#10003; Already set in this file, line ' + (c.hit.line + 1) + '.</div>' : ''));
				placeBox($info, el.parentNode.getBoundingClientRect(), false);
			});
			window.CodeMirror.on(data, 'close', function() { $info.hide(); });
			return data;
		}

		/** The UDC example on the line, its name selected in every line (typing renames it everywhere) */
		function insertUdcExample(cm2, data)
		{
			var x = UDC_EXAMPLES[tool] || UDC_EXAMPLES.other, used = udcNamesInEditor(cm2, false), name = x.name, n = 1;
			while (used.indexOf(name) >= 0)
				name = x.name + (++n);
			var text = udcExampleText(tool, name), first = data.from.line;
			cm2.replaceRange(text, { line: first, ch: 0 }, { line: data.to.line, ch: cm2.getLine(data.to.line).length }, 'complete');
			var sels = [];
			text.split('\n').forEach(function(l, i)
			{
				for (var at = l.indexOf(name); at >= 0; at = l.indexOf(name, at + name.length))
					sels.push({ anchor: { line: first + i, ch: at }, head: { line: first + i, ch: at + name.length } });
			});
			cm2.setSelections(sels, 0);
			cm2.scrollIntoView({ line: first + text.split('\n').length - 1, ch: 0 });
			cm2.scrollIntoView({ line: first, ch: 0 });
		}

		/**
		 * Insert 'key = default' (keep a value already on the line), select the value, or the first placeholder of a pattern.
		 * A new key line also gets its description as a '## ...' comment above it (one line per paragraph).
		 */
		function applyKey(cm2, data, c)
		{
			cm2.operation(function() { applyKeyOp(cm2, data, c); });   // one undo step: the comment and the key
		}
		function applyKeyOp(cm2, data, c)
		{
			var row = c.hit.row, lineNo = data.from.line;
			var hasValue = /^\s*[=:]/.test(cm2.getLine(lineNo).substring(data.to.ch));
			var def = row['default'] !== undefined ? String(row['default']) : '';
			var indent = cm2.getLine(lineNo).substring(0, data.from.ch);
			if (!hasValue && /^\s*$/.test(indent) && row.desc)
			{
				var comment = descCommentLines(row, indent);
				if (lineNo === 0 || cm2.getLine(lineNo - 1) !== comment[comment.length - 1])   // not twice
				{
					cm2.replaceRange(comment.join('\n') + '\n', { line: lineNo, ch: 0 }, null, 'complete');
					lineNo += comment.length;
					data = { from: { line: lineNo, ch: data.from.ch }, to: { line: lineNo, ch: data.to.ch } };
				}
			}
			cm2.replaceRange(row.key + (hasValue ? '' : ' = ' + def), data.from, data.to, 'complete');
			var ph = HAS_PLACEHOLDER.exec(row.key);
			if (ph)
			{
				var pFrom = { line: lineNo, ch: data.from.ch + ph.index }, pTo = { line: lineNo, ch: data.from.ch + ph.index + ph[0].length };
				cm2.setSelection(pFrom, pTo);
				var names = CM_PLACEHOLDERS.indexOf(ph[0]) >= 0 ? cat.cmNames.concat(udcNamesInEditor(cm2, false), udcNamesInEditor(cm2, true))
					: (ph[0] === '<UDC_NAME>' ? udcNamesInEditor(cm2, /^hostmon\./.test(row.key)) : []);
				var what  = ph[0] === '<UDC_NAME>' ? 'User Defined Counters in this file' : 'Counter Models in ' + toolText + ' (and the User Defined Counters in this file)';
				if (names.length)
					setTimeout(function() { nameHints(pFrom, ph[0], names, what); }, 0);
			}
			else if (!hasValue && def)
			{
				var vFrom = data.from.ch + row.key.length + 3;
				cm2.setSelection({ line: lineNo, ch: vFrom }, { line: lineNo, ch: vFrom + def.length });
			}
			// A secret (not a pattern: its name is not complete yet): ask for the value in a password field, so it is never in plain text in the editor
			if (!ph && !hasValue && row.sensitive && aopts.secrets)
			{
				var keyLine = cm2.getLineHandle(lineNo), valueCh = data.from.ch + row.key.length + 3;
				setTimeout(function() { promptSecretValue(row.key, keyLine, valueCh); }, 0);
			}
		}

		/** The password prompt of a secret key that was just inserted: 'Encrypt and insert' / 'Insert as plain text' / Cancel (the value stays empty) */
		function promptSecretValue(key, keyLine, valueCh)
		{
			smallDialog({
				title:   '<i class="fa fa-lock"></i> Value of <code>' + esc(key) + '</code>',
				body:    '<label class="form-label small mb-1">The value (a password, API key or token):</label>'
					+    '<input type="password" class="form-control form-control-sm dbx-sec-val" autocomplete="new-password" spellcheck="false">'
					+    '<div class="form-check small mt-1"><input class="form-check-input dbx-sec-show" type="checkbox" id="dbx-sec-show"><label class="form-check-label" for="dbx-sec-show">Show the value</label></div>'
					+    '<div class="small text-muted mt-2">Encrypted, it is written as <code>encrypted:...</code>: DbxTune decrypts it when it reads the file. ' + esc(SECRET_NOTE) + '</div>',
				buttons: [{ id: 'enc', label: '<i class="fa fa-lock"></i> Encrypt and insert', cls: 'btn-primary' }, { id: 'plain', label: 'Insert as plain text', cls: 'btn-outline-secondary' }, { id: null, label: 'Cancel', cls: 'btn-secondary' }],
				focus:   '.dbx-sec-val',
				onShown: function($m)
				{
					$m.find('.dbx-sec-show').on('change', function() { $m.find('.dbx-sec-val').attr('type', this.checked ? 'text' : 'password'); });
					$m.find('.dbx-sec-val').on('keydown', function(ev) { if (ev.key === 'Enter') { ev.preventDefault(); $m.find('[data-dbx-btn="enc"]').trigger('click'); } });
				}
			}, function(id, $m)
			{
				var value = id ? $m.find('.dbx-sec-val').val() : '';
				cm.focus();
				if (!id || value === '')
					return;
				var put = function(v)
				{
					var ln = cm.getLineNumber(keyLine);   // the line may have moved (lines added above it)
					if (ln === null || (cm.getLine(ln) || '').indexOf(key) < 0)
						return;
					cm.replaceRange(v, { line: ln, ch: valueCh }, { line: ln, ch: cm.getLine(ln).length });
					cm.setCursor({ line: ln, ch: valueCh + v.length });
				};
				if (id === 'plain')
					return put(value);
				$.ajax({ url: API_URL + '?op=encryptValue', method: 'POST', contentType: 'application/json', dataType: 'json', data: JSON.stringify({ key: key, value: value }) })
					.done(function(res) { put(res.value); })
					.fail(function(xhr) { alert('The value was not inserted: ' + ((xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status))); });
			});
		}

		/** A list of names (the CMs of this tool, the UDCs in the file) for the placeholder 'ph' that starts at 'from' */
		function nameHints(from, ph, names, what)
		{
			function hint(cm2)
			{
				var to = cm2.getCursor('to');
				if (to.line !== from.line || to.ch < from.ch)
					return null;
				var typed = cm2.getRange(from, to);
				if (typed === ph)
					typed = '';
				var list = names.filter(function(n) { return n.toLowerCase().indexOf(typed.toLowerCase()) === 0; });
				if (!list.length)
					return null;
				var data = { from: from, to: to, list: list };
				window.CodeMirror.on(data, 'select', function(c, el)
				{
					var cmRow = cat.cms && cat.cms[c];
					$info.html((cmRow && cmRow.desc ? '<div class="dbx-pa-desc"><b>' + esc(c) + '</b>: ' + esc(cmRow.desc) + '</div>' : '')
						+ '<div class="dbx-pa-foot">' + list.length + ' ' + esc(what) + '</div>');
					placeBox($info, el.parentNode.getBoundingClientRect(), false);
				});
				window.CodeMirror.on(data, 'close', function() { $info.hide(); });
				return data;
			}
			hint.supportsSelection = true;   // the placeholder is selected (show-hint does nothing on a selection otherwise)
			cm.showHint({ completeSingle: false, closeCharacters: /[\s.=]/, hint: hint });
		}

		/** After the '=': true / false for a boolean, the default */
		function valueHints(key, from, to, typed)
		{
			var row = cat.lookup(key);
			if (!row)
				return null;
			var def  = row['default'] !== undefined ? String(row['default']) : null;
			var vals = /^boolean$/i.test(row.type || '') ? ['true', 'false'] : [];
			if (def !== null && def !== '' && vals.indexOf(def) < 0)
				vals.unshift(def);
			vals = vals.filter(function(v) { return v.toLowerCase().indexOf(typed.toLowerCase()) === 0; });
			if (!vals.length)
				return null;
			var data = {
				from: from,
				to:   to,
				list: vals.map(function(v) { return { text: v, displayText: v + (v === def ? '   (default)' : '') }; })
			};
			window.CodeMirror.on(data, 'select', function(c, el)
			{
				$info.html(assistRowHtml(row));
				placeBox($info, el.parentNode.getBoundingClientRect(), false);
			});
			window.CodeMirror.on(data, 'close', function() { $info.hide(); });
			return data;
		}

		// ---- hover: what the key under the mouse means ----
		var tipTimer = null;
		function hideTip() { clearTimeout(tipTimer); $tip.hide(); }
		$(cm.getWrapperElement())
			.on('mousemove', function(ev)
			{
				clearTimeout(tipTimer);
				var x = ev.clientX, y = ev.clientY;
				tipTimer = setTimeout(function() { showTip(x, y); }, 350);
			})
			.on('mouseleave mousedown', hideTip);
		cm.on('keydown', hideTip);
		cm.on('scroll',  hideTip);

		function showTip(x, y)
		{
			if (!cat || !document.body.contains(cm.getWrapperElement()))
				return hideTip();
			var pos = cm.coordsChar({ left: x, top: y }, 'window');
			var m = keyLineMatch(cm, pos.line);
			if (!m)
				return hideTip();
			var kFrom = cm.charCoords({ line: pos.line, ch: m[1].length }, 'window');
			var kTo   = cm.charCoords({ line: pos.line, ch: m[1].length + m[2].length }, 'window');
			var lineEnd = cm.charCoords({ line: pos.line, ch: (cm.getLine(pos.line) || '').length }, 'window');
			var right   = valueProblems[pos.line] ? lineEnd.left : kTo.left;   // a wrong value: the tip also over the value
			if (x < kFrom.left || x > right || y < kFrom.top || y > kFrom.bottom)
				return hideTip();
			var row = cat.lookup(m[2]);
			if (!row && m[1].indexOf('#') >= 0)
				return hideTip();   // comment text, not a commented-out key
			var u = row && m[1].indexOf('#') < 0 && /^udc\./.test(m[2]) && UDC_KEY_RE.exec(m[2]), up = u && udcNameProblem(u[2]);
			var vp = row && m[1].indexOf('#') < 0 && valueProblems[pos.line];
			var uc = row && m[1].indexOf('#') < 0 && unknownCmName(m[2], row, null);
			$tip.html(row ? assistRowHtml(row, null,
				  (uc ? '<div class="dbx-pa-internal">' + esc(unknownCmPlain(uc)) + '</div>' : '')
				+ (up ? '<div class="dbx-pa-internal' + (up.error ? ' dbx-pa-err' : '') + '">' + esc(up.text) + '</div>' : '')
				+ (vp ? '<div class="dbx-pa-internal dbx-pa-err">Not accepted by the collector: ' + esc(vp.error) + '</div>' : '')
				+ secretTipHtml(pos.line)) : unknownText(m[2]) + secretTipHtml(pos.line));
			placeBox($tip, { left: kFrom.left, top: kFrom.top, right: kTo.left, bottom: kFrom.bottom }, true);
		}

		var CM_KEY_RE = /^<CM_?NAME>\./;
		/**
		 * A &lt;CM_NAME&gt; key (CmXxx.postponeTime) whose CM is not one of the tool's and not a User Defined Counter in the file: the name, else null
		 * @param udcs  the UDC names in the file (name -> true), null = look them up now
		 */
		function unknownCmName(key, row, udcs)
		{
			if (!row || !cat.cms || !CM_KEY_RE.test(row.key))
				return null;
			var name = key.substring(0, key.indexOf('.'));
			if (cat.cms[name])
				return null;
			if (!udcs)
			{
				udcs = {};
				udcNamesInEditor(cm, false).concat(udcNamesInEditor(cm, true)).forEach(function(n) { udcs[n] = true; });
			}
			return udcs[name] ? null : name;
		}
		function unknownCmPlain(name)
		{
			return toolText + ' has no Counter Model \'' + name + '\': maybe a typo (a User Defined Counter must have its udc. keys in this file).';
		}

		/** Why a key is underlined (plain text: the hover and the underline's own title say the same) */
		function unknownPlain()
		{
			return 'Unknown to the property dictionary for ' + toolText + ': maybe a typo, but it can still be valid (an internal, user-defined or version-specific key).';
		}

		function unknownText(key)
		{
			return '<div class="dbx-pa-key">' + esc(key) + '</div><div class="dbx-pa-desc">' + esc(unknownPlain()) + '</div>'
				+ '<div class="dbx-pa-meta">Ctrl+Space lists the known keys.</div>';
		}

		// ---- the issues of the file (the Issues bar of the editor): each check below keeps its own list, fn() after each check ----
		var keyIssues = [], issueListeners = [];
		function fireIssues()
		{
			issueListeners.forEach(function(fn) { fn(); });
		}

		// ---- unknown keys (set, not commented out): a yellow underline ----
		var marks = [], markTimer = null;
		function markUnknownKeys()
		{
			marks.forEach(function(mk) { mk.clear(); });
			marks = [];
			keyIssues = [];
			if (!cat)
				return;
			var udcSeen = {}, udcs = {};
			udcNamesInEditor(cm, false).concat(udcNamesInEditor(cm, true)).forEach(function(n) { udcs[n] = true; });
			eachKeyLine(cm, function(lh, m)
			{
				if (!m || m[1].indexOf('#') >= 0)
					return;
				var ln = cm.getLineNumber(lh);
				var row = cat.lookup(m[2]);
				if (!row)
				{
					marks.push(cm.markText({ line: ln, ch: m[1].length }, { line: ln, ch: m[1].length + m[2].length },
						{ className: 'dbx-pa-unknown', title: unknownPlain() }));
					keyIssues.push({ line: ln, type: 'unknownKey', text: m[2] + ': ' + unknownPlain() });
					return;
				}
				if (row.deprecated)
				{
					marks.push(cm.markText({ line: ln, ch: m[1].length }, { line: ln, ch: m[1].length + m[2].length },
						{ className: 'dbx-pa-deprecated', title: deprecatedPlain(row) }));
					keyIssues.push({ line: ln, type: 'deprecated', text: m[2] + ': ' + deprecatedPlain(row) });
					return;
				}
				var uc = unknownCmName(m[2], row, udcs);   // CmSummaryy.postponeTime: the CM name
				if (uc)
				{
					marks.push(cm.markText({ line: ln, ch: m[1].length }, { line: ln, ch: m[1].length + uc.length },
						{ className: 'dbx-pa-unknown', title: unknownCmPlain(uc) }));
					keyIssues.push({ line: ln, type: 'unknownKey', text: m[2] + ': ' + unknownCmPlain(uc) });
					return;
				}
				// a User Defined Counter's name: checked at its first key
				var u = /^udc\./.test(m[2]) && UDC_KEY_RE.exec(m[2]), up = u && !udcSeen[u[2]] && udcNameProblem(u[2]);
				if (u)
					udcSeen[u[2]] = true;
				if (up)
				{
					var at = m[1].length + 4;   // after 'udc.'
					marks.push(cm.markText({ line: ln, ch: at }, { line: ln, ch: at + u[2].length },
						{ className: up.error ? 'dbx-pa-error' : 'dbx-pa-hint', title: up.text }));
					keyIssues.push({ line: ln, type: 'udcName', text: 'User Defined Counter \'' + u[2] + '\': ' + up.text });
				}
			});
			fireIssues();
		}
		cm.on('change', function()
		{
			clearTimeout(markTimer);
			markTimer = setTimeout(markUnknownKeys, 500);
			clearTimeout(checkTimer);
			checkTimer = setTimeout(checkValues, 1200);
		});

		// ---- the values: DbxCentral checks them as the collector would (type, regular expression, URL, cron, ...): a red underline ----
		var valueProblems = {}, valueMarks = [], checkTimer = null, checkSeq = 0;
		function checkValues()
		{
			var seq = ++checkSeq, text = cm.getValue();
			$.ajax({ url: VALIDATE_URL, method: 'POST', contentType: 'application/json', dataType: 'json', data: JSON.stringify({ tool: tool || '', text: text }) })
				.done(function(list)
				{
					if (seq !== checkSeq || cm.getValue() !== text)
						return;   // the text changed meanwhile: a newer check comes
					valueMarks.forEach(function(mk) { mk.clear(); });
					valueMarks = [];
					valueProblems = {};
					(list || []).forEach(function(p)
					{
						var m = keyLineMatch(cm, p.line);
						if (!m)
							return;
						valueProblems[p.line] = p;
						var line = cm.getLine(p.line), from = m[0].length;
						while (from < line.length && /\s/.test(line.charAt(from)))
							from++;
						var end = p.line;   // a value continued on the next lines (ends with a '\'): underline all of it
						while (end + 1 < cm.lineCount() && /(^|[^\\])(\\\\)*\\$/.test(cm.getLine(end)))
							end++;
						valueMarks.push(cm.markText({ line: p.line, ch: from }, { line: end, ch: Math.max(end > p.line ? 0 : from + 1, cm.getLine(end).length) },
							{ className: 'dbx-pa-error', title: 'The collector would not accept this value: ' + p.error }));
					});
					fireIssues();
				});   // no answer (not logged in as admin, an old DbxCentral): no check
		}
		loadPropertyCatalog(tool).then(function() { checkValues(); });

		// ---- secrets (passwords, API keys, tokens): DbxCentral finds them (PropertyCatalog.isSecretKey), the plain text ones get an
		//      orange underline and an orange line number, an encrypted value that does not decrypt with its key a red one (aopts.secrets only) ----
		var secretLines = [], secretMarks = [], secretGutters = [], secretTimer = null, secretSeq = 0, secretListeners = [];
		function secretAt(ln)
		{
			for (var i = 0; i < secretLines.length; i++)
				if (secretLines[i].line === ln)
					return secretLines[i];
			return null;
		}
		function secretTipHtml(ln)
		{
			var sl = aopts.secrets && secretAt(ln);
			if (!sl)
				return '';
			if (sl.state === 'plain')
				return '<div class="dbx-pa-internal"><i class="fa fa-unlock"></i> ' + esc(SECRET_PLAIN) + ' Put the cursor on the line: <b>Encrypt this value</b> below the editor, or <b>Encrypt secrets</b> above it.</div>';
			if (sl.state === 'badEncrypted')
				return '<div class="dbx-pa-internal dbx-pa-err"><i class="fa fa-lock"></i> ' + esc(sl.reason) + '</div>';
			if (sl.state === 'encrypted')
				return '<div class="dbx-pa-meta"><i class="fa fa-lock"></i> Encrypted (decrypted when DbxTune reads the file).</div>';
			return '';
		}
		/** Ask DbxCentral which lines are secrets; done(lines) (an older DbxCentral or an error: []) */
		function fetchSecrets(done)
		{
			var seq = ++secretSeq, text = cm.getValue();
			$.ajax({ url: API_URL + '?op=secretLines', method: 'POST', contentType: 'application/json', dataType: 'json', data: JSON.stringify({ text: text }) })
				.done(function(res)
				{
					if (seq !== secretSeq || cm.getValue() !== text)
						return done && done(null);   // the text changed meanwhile: a newer check comes
					secretMarks.forEach(function(mk) { mk.clear(); });
					secretGutters.forEach(function(g) { cm.removeLineClass(g.lh, 'gutter', g.cls); });
					secretMarks = []; secretGutters = [];
					secretLines = res.lines || [];
					secretLines.forEach(function(sl)
					{
						if (sl.state !== 'plain' && sl.state !== 'badEncrypted')
							return;
						var m = keyLineMatch(cm, sl.line);
						if (!m)
							return;
						var line = cm.getLine(sl.line), from = m[0].length;
						while (from < line.length && /\s/.test(line.charAt(from)))
							from++;
						var plain = sl.state === 'plain', cls = plain ? 'dbx-pa-secret-gutter' : 'dbx-pa-secret-gutter-bad';
						secretMarks.push(cm.markText({ line: sl.line, ch: from }, { line: sl.endLine, ch: Math.max(sl.endLine > sl.line ? 0 : from + 1, cm.getLine(sl.endLine).length) },
							{ className: plain ? 'dbx-pa-secret' : 'dbx-pa-error', title: plain ? SECRET_PLAIN : sl.reason }));
						secretGutters.push({ lh: cm.addLineClass(sl.line, 'gutter', cls), cls: cls });
					});
					secretListeners.forEach(function(fn) { fn(secretLines); });
					fireIssues();
					if (done)
						done(secretLines);
				})
				.fail(function() { if (done) done([]); });
		}
		/**
		 * Encrypt the plain text secrets: lines = the key lines (0 based), null = all. DbxCentral encrypts (the key is not in the browser),
		 * the editor puts the new lines in (one undo step). done(count) or done(null, error)
		 */
		function encryptSecrets(lines, done)
		{
			var text = cm.getValue();
			$.ajax({ url: API_URL + '?op=encryptLines', method: 'POST', contentType: 'application/json', dataType: 'json', data: JSON.stringify(lines ? { text: text, lines: lines } : { text: text }) })
				.done(function(res)
				{
					var reps = res.replacements || [];
					if (cm.getValue() !== text)
						return done && done(null, 'The text was changed meanwhile: try again.');
					cm.operation(function()
					{
						for (var i = reps.length - 1; i >= 0; i--)   // from the end: the line numbers before stay right
							cm.replaceRange(reps[i].text, { line: reps[i].line, ch: 0 }, { line: reps[i].endLine, ch: cm.getLine(reps[i].endLine).length }, '+encrypt');
					});
					fetchSecrets(null);
					if (done)
						done(reps.length);
				})
				.fail(function(xhr) { if (done) done(null, (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status)); });
		}
		if (aopts.secrets)
		{
			cm.on('change', function()
			{
				clearTimeout(secretTimer);
				secretTimer = setTimeout(function() { fetchSecrets(null); }, 1000);
			});
			fetchSecrets(null);
		}

		// ---- the Properties side panel (the Properties button, Ctrl+Shift+Space): search in the keys and descriptions, Insert, jump to a key in the file ----
		var $wrap = $(cm.getWrapperElement()).parent(), $panel = null, panelTimer = null;
		cm.addKeyMap({ 'Shift-Ctrl-Space': function() { togglePanel(); } });

		function panelPrefs()
		{
			try { return JSON.parse(localStorage.getItem(PANEL_PREFS_KEY)) || {}; } catch (e) { return {}; }
		}
		function savePanelPrefs(change)
		{
			try { localStorage.setItem(PANEL_PREFS_KEY, JSON.stringify($.extend(panelPrefs(), change))); } catch (e) { /* private mode */ }
		}

		function togglePanel(open)
		{
			open = open === undefined ? !$panel : !!open;
			if (open === !!$panel)
				return;
			savePanelPrefs({ open: open });
			if (!open)
			{
				$wrap.removeClass('dbx-pa-split').children('.dbx-pa-splitter, .dbx-pa-panel').remove();
				$panel = null;
				syncButton();
				cm.refresh();
				cm.focus();
				return;
			}
			var p = panelPrefs();
			$wrap.addClass('dbx-pa-split');
			$panel = $('<div class="dbx-pa-panel"><div class="dbx-pa-pin">'
				+ '<div class="dbx-pa-phead">'
				+   '<input type="search" class="form-control form-control-sm dbx-pa-q" placeholder="Search keys and descriptions...">'
				+   '<button type="button" class="btn-close btn-sm dbx-pa-pclose" title="Close the panel (Ctrl+Shift+Space)"></button>'
				+ '</div>'
				+ '<div class="dbx-pa-popts small">'
				+   '<label><input type="checkbox" class="dbx-pa-adv-cb"' + (p.adv === false ? '' : ' checked') + '> Advanced</label>'
				+   '<label title="' + esc(INTERNAL_NOTE) + '"><input type="checkbox" class="dbx-pa-int-cb"' + (p.internal ? ' checked' : '') + '> Internal</label>'
				+   '<span class="dbx-pa-pcount ms-auto"></span>'
				+ '</div>'
				+ '<div class="dbx-pa-plist"></div>'
				+ '</div></div>');
			$panel.css('width', Math.max(PANEL_MIN_W, p.width || PANEL_DEFAULT_W) + 'px');
			$wrap.append('<div class="dbx-pa-splitter" title="Drag to change the width (double click: default width)"></div>').append($panel);
			syncButton();
			cm.refresh();
			renderPanel();
			$panel.find('.dbx-pa-q').val(p.q || '').trigger('focus');

			$panel.on('input', '.dbx-pa-q', function()
			{
				clearTimeout(panelTimer);
				panelTimer = setTimeout(renderPanel, 150);
			});
			$panel.on('change', '.dbx-pa-adv-cb, .dbx-pa-int-cb', renderPanel);
			$panel.on('keydown', '.dbx-pa-q', function(ev)
			{
				if (ev.key === ' ' && ev.ctrlKey && ev.shiftKey)   // as in the editor
				{
					ev.preventDefault();
					togglePanel(false);
				}
				else if (ev.key === 'Escape' && this.value)
				{
					ev.stopPropagation();   // clear the search, not close the dialog
					this.value = '';
					renderPanel();
				}
			});
			$panel.on('click', '.dbx-pa-pclose', function() { togglePanel(false); });
			$panel.on('click', '.dbx-pa-pdesc', function() { $(this).toggleClass('dbx-pa-open'); });
			$panel.on('click', '.dbx-pa-pins', function()
			{
				var row = cat && cat.rows[+$(this).closest('.dbx-pa-prow').attr('data-i')];
				if (row)
					insertRow(row);
			});
			$panel.on('click', '.dbx-pa-pjump', function()
			{
				var ln = +$(this).attr('data-line');
				cm.focus();
				cm.setCursor({ line: ln, ch: 0 });
				cm.scrollIntoView({ line: ln, ch: 0 }, cm.getScrollInfo().clientHeight / 3);
			});

			// the splitter: drag = width, double click = the default width
			$wrap.children('.dbx-pa-splitter').on('pointerdown', function(ev)
			{
				ev.preventDefault();
				var startX = ev.clientX, startW = $panel.outerWidth(), maxW = Math.max(PANEL_MIN_W, $wrap.width() * 0.7);
				this.setPointerCapture(ev.pointerId);
				$(this).on('pointermove.pa', function(mv)
				{
					$panel.css('width', Math.round(Math.min(maxW, Math.max(PANEL_MIN_W, startW + startX - mv.clientX))) + 'px');
				}).on('pointerup.pa pointercancel.pa', function()
				{
					$(this).off('.pa');
					savePanelPrefs({ width: $panel.outerWidth() });
					cm.refresh();
				});
			}).on('dblclick', function()
			{
				$panel.css('width', PANEL_DEFAULT_W + 'px');
				savePanelPrefs({ width: PANEL_DEFAULT_W });
				cm.refresh();
			});
		}

		function renderPanel()
		{
			if (!$panel)
				return;
			var $list = $panel.find('.dbx-pa-plist');
			if (!cat)
			{
				$list.html('<div class="text-muted small p-2"><i class="fa fa-spinner fa-spin"></i> Loading the property dictionary...</div>');
				return;
			}
			var q = $.trim($panel.find('.dbx-pa-q').val() || ''), adv = $panel.find('.dbx-pa-adv-cb').prop('checked'), internal = $panel.find('.dbx-pa-int-cb').prop('checked');
			savePanelPrefs({ q: q, adv: adv, internal: internal });
			var inFile = keysInEditor(cm), hits = [];
			cat.rows.forEach(function(r, i)
			{
				if ((!adv && r.level === 'ADVANCED') || (!internal && r.level === 'INTERNAL'))
					return;
				var m = q ? matchRow('?' + q, r) : { score: 0, ranges: [], words: [] };
				if (m)
					hits.push({ row: r, i: i, m: m });
			});
			hits.sort(function(a, b) { return (b.m.score - a.m.score) || ((a.row.level === 'INTERNAL') - (b.row.level === 'INTERNAL')); });
			var shown = hits.slice(0, PANEL_MAX_ROWS);
			$panel.find('.dbx-pa-pcount').text(hits.length + ' of ' + cat.rows.length + ' ' + toolText + ' keys');
			$list.html(shown.map(function(h)
			{
				var r = h.row, line = inFile[r.key], desc = r.desc || (r.level === 'INTERNAL' ? 'No description.' : '');
				var def = r['default'] !== undefined && r['default'] !== '' ? String(r['default']) : null;
				return '<div class="dbx-pa-prow' + (line !== undefined ? ' dbx-pa-infile' : '') + '" data-i="' + h.i + '">'
					+ '<div class="dbx-pa-pkey">'
					+   '<span class="dbx-pa-hk">' + markRanges(r.key, h.m.ranges, 'mark') + '</span>'
					+   (r.level === 'ADVANCED' ? '<span class="dbx-pa-adv">adv</span>' : '')
					+   (r.level === 'INTERNAL' ? '<span class="dbx-pa-adv dbx-pa-int" title="' + esc(INTERNAL_NOTE) + '">int</span>' : '')
					+   (line !== undefined ? '<a href="#" class="dbx-pa-pjump" data-line="' + line + '" title="In this file: line ' + (line + 1) + ' (click to go there)" onclick="return false;">&#10003; ' + (line + 1) + '</a>' : '')
					+   '<button type="button" class="btn btn-outline-primary dbx-pa-pins" title="Insert ' + esc(r.key) + (def !== null ? ' = ' + esc(def) : '') + ' at the cursor (on its own line)">Insert</button>'
					+ '</div>'
					+ '<div class="dbx-pa-pdesc" title="Click: show all / less">' + markRanges(desc, wordRanges(desc, h.m.words), 'mark') + '</div>'
					+ (def !== null ? '<div class="dbx-pa-pmeta">default: <code>' + esc(def) + '</code>' + (r.unit ? ' &middot; ' + esc(r.unit) : '') + '</div>' : '')
					+ '</div>';
			}).join('')
				+ (hits.length > shown.length ? '<div class="text-muted small p-2">The first ' + shown.length + ' of ' + hits.length + ': type more words to narrow the list.</div>' : '')
				+ (!hits.length ? '<div class="text-muted small p-2">No key or description has all of <b>' + esc(q) + '</b>.</div>' : ''));
		}

		/** key = default on the cursor's line if it is empty, otherwise on a new line below it (then as a pick in the Ctrl+Space list) */
		function insertRow(row)
		{
			if (cm.getOption('readOnly'))
				return;
			var ln = cm.getCursor().line, text = cm.getLine(ln);
			if ($.trim(text) !== '')
			{
				cm.replaceRange('\n', { line: ln, ch: text.length });
				ln++;
			}
			cm.focus();
			applyKey(cm, { from: { line: ln, ch: 0 }, to: { line: ln, ch: cm.getLine(ln).length } }, { hit: { row: row } });
			cm.scrollIntoView(null, 60);
		}

		var $button = $();
		function syncButton()
		{
			$button.toggleClass('active', !!$panel).attr('aria-pressed', !!$panel);
		}

		cm.on('change', function()   // the ✓ (in the file) of the rows
		{
			if ($panel)
			{
				clearTimeout(panelTimer);
				panelTimer = setTimeout(renderPanel, 600);
			}
		});
		loadPropertyCatalog(tool).then(function() { renderPanel(); });
		if (panelPrefs().open)
			setTimeout(function() { togglePanel(true); }, 0);

		return {
			lookup:      function(key) { return cat ? cat.lookup(key) : null; },
			/** The values the collector would not accept (the last check): [{ line, key, value, error }] */
			problems:    function() { return Object.keys(valueProblems).map(function(k) { return valueProblems[k]; }); },
			/** The issues the editor marks: [{ line (0 based), type: unknownKey | deprecated | udcName | badValue | secret | badEncrypted, text }], sorted by line */
			issues:      function()
			{
				var list = keyIssues.slice();
				Object.keys(valueProblems).forEach(function(k)
				{
					var p = valueProblems[k];
					list.push({ line: p.line, type: 'badValue', text: p.key + ' = ' + p.value + ': the collector would not accept this value: ' + p.error });
				});
				if (aopts.secrets)
					secretLines.forEach(function(sl)
					{
						if (sl.state === 'plain')
							list.push({ line: sl.line, type: 'secret', text: sl.key + ': ' + SECRET_PLAIN });
						else if (sl.state === 'badEncrypted')
							list.push({ line: sl.line, type: 'badEncrypted', text: sl.key + ': ' + sl.reason });
					});
				return list.sort(function(a, b) { return a.line - b.line; });
			},
			/** fn() after each check of the issues (the keys, the values, the secrets) */
			onIssues:    function(fn) { issueListeners.push(fn); },
			togglePanel: togglePanel,
			/** The secret on line ln (0 based): { line, endLine, key, state: plain | encrypted | badEncrypted | skipped, reason }, null = none (aopts.secrets) */
			secretAt:       secretAt,
			/** fn(lines) after each check of the secrets */
			onSecrets:      function(fn) { secretListeners.push(fn); },
			fetchSecrets:   fetchSecrets,
			encryptSecrets: encryptSecrets,
			/** The button that opens / closes the panel (shown pressed while it is open) */
			setButton:   function($b) { $button = $b; $b.on('click', function() { togglePanel(); }); syncButton(); }
		};
	}


	// ======================================================================================================
	// SERVER_LIST: Ctrl+Space (a new server entry, #FORMAT rows, the start scripts and the collector switches), hover help
	// ======================================================================================================
	var SERVER_ADMIN_URL = '/admin/server-admin';
	var SL_DBMS_NAMES    = { ase: 'ASE', rs: 'Replication Server', sqlserver: 'SQL Server', postgres: 'Postgres', mysql: 'MySQL', oracle: 'Oracle', db2: 'Db2' };
	var _serverListData  = null;   // Promise of { isWindows, ext, wrappers, types, switches } (the "Add server" dialog's own data)

	var SL_FIELDS = [
		'Field 1 - the server name: the connection info sent to the collector (<code>&lt;SRVNAME&gt;</code> in field 4). Must be unique. '
			+ 'With <code>/ \\ : ;</code> in it (<code>host:port</code>, <code>HOST\\INSTANCE</code>, <code>host:port/SERVICE</code>) add <code>-A alias</code> in field 4.',
		'Field 2 - <code>1</code> = enabled (DbxCentral starts the collector), <code>0</code> = disabled.',
		'Field 3 - a description of the server (shown in DbxCentral).',
		'Field 4 - the command that starts the collector: normally a start script in <code>${DBXTUNE_CENTRAL_BASE}/bin</code>, followed by <code>&lt;SRVNAME&gt;</code> and any switches.'
	];
	var SL_WORDS = {
		'#FORMAT':    'A layout row for the DbxCentral landing page (not a server): <code>#FORMAT; GROUP; name; border=true</code> or <code>#FORMAT; LABEL; text</code>.',
		'GROUP':      'The servers below this row are one group (a box on the landing page) until the next GROUP. '
			+ 'The group name is also used by the alarm writers: the <code>${serverGroup}</code> variable, the "same group" active alarms summary and the group filter.',
		'LABEL':      'A heading between the server buttons on the landing page (an empty text = just a new line).',
		'border':     '<code>border=true</code> draws a border around the group\'s box on the landing page (default: no border).',
		'<SRVNAME>':  'Replaced with the server name in field 1 when the collector is started.',
		'${DBXTUNE_CENTRAL_BASE}': 'DbxCentral\'s base directory, normally <code>${HOME}/.dbxtune/dbxc</code> (the start scripts are in its <code>bin</code>).'
	};

	function loadServerListData()
	{
		if (!_serverListData)
		{
			_serverListData = Promise.all([
				$.getJSON(SERVER_ADMIN_URL, { op: 'scripts' }),
				$.getJSON(SERVER_ADMIN_URL, { op: 'switches' })
			]).then(function(r)
			{
				var s = r[0] || {};
				return { isWindows: !!s.isWindows, ext: s.isWindows ? '.bat' : '.sh', wrappers: s.wrappers || [], types: s.types || [], switches: (r[1] || {}).switches || [] };
			}, function() { _serverListData = null; return null; });
		}
		return _serverListData;
	}

	/** The -A alias for a server name with / \ : ; (the same rules as the "Add server" dialog), '' if none is needed */
	function serverListAlias(name)
	{
		if (!/[\/\\:;]/.test(name))
			return '';
		var alias = /:\d+\//.test(name) ? name.split(':')[0] + '-' + name.split('/').pop()   // host:port/SERVICE -> host-SERVICE
			: (name.indexOf('\\') >= 0 ? name.replace(/\\/g, '__')                            // HOST\INSTANCE     -> HOST__INSTANCE
			: name.split(':')[0]);                                                              // host:port         -> host
		return alias.replace(/[^A-Za-z0-9_.-]/g, '_');
	}

	/** The fields of a SERVER_LIST line up to 'ch': { format: true|false, field: 0.., start: ch where the field starts } (an escaped \; is not a separator) */
	function serverListField(line, ch)
	{
		var format = /^\s*#+\s*FORMAT\s*;/i.test(line), field = 0, start = 0;
		for (var i = 0; i < ch; i++)
		{
			if (line.charAt(i) === '\\') { i++; continue; }
			if (line.charAt(i) === ';') { field++; start = i + 1; }
		}
		return { format: format, field: field, start: start };
	}

	function attachServerListAssist(cm)
	{
		var data = null, $info = assistBox('info'), $tip = assistBox('tip');
		loadServerListData().then(function(d) { data = d; });

		cm.addKeyMap({ 'Ctrl-Space': function() { complete(); } });
		cm.on('keydown', function(cm2, ev)
		{
			if (ev.key === 'Escape' && cm2.state.completionActive)
				ev.stopPropagation();   // close the list, not the dialog
		});

		function complete()
		{
			if (cm.getOption('readOnly'))
				return;
			if (!data)
			{
				$info.html('<i class="fa fa-spinner fa-spin"></i> Loading the start scripts and switches...');
				placeBox($info, cm.cursorCoords(true, 'window'), true);
				setTimeout(function() { $info.hide(); }, 1500);
				return;
			}
			cm.showHint({ hint: hintAtCursor, completeSingle: false, closeCharacters: /[;]/ });
		}

		/** An item: text to insert (or hint fn), the label, a short note, the help for the info box */
		function item(text, label, note, help, hintFn)
		{
			return {
				text: text, help: help, hint: hintFn,
				render: function(el) { el.innerHTML = '<span class="dbx-pa-hk">' + label + '</span>' + (note ? '<span class="dbx-pa-def">' + esc(note) + '</span>' : ''); }
			};
		}

		function hintAtCursor(cm2)
		{
			var cur = cm2.getCursor(), line = cm2.getLine(cur.line), before = line.substring(0, cur.ch);
			var f = serverListField(line, cur.ch), list = [], from, to = cur;

			if (f.format)
			{
				var word = /[^;\s]*$/.exec(before)[0];
				from = { line: cur.line, ch: cur.ch - word.length };
				if (f.field === 1)
				{
					list.push(item(' GROUP; ',  'GROUP',  'a box of servers', SL_WORDS.GROUP));
					list.push(item(' LABEL; ',  'LABEL',  'a heading',        SL_WORDS.LABEL));
				}
				else if (f.field === 3 && /GROUP/i.test(line.split(';')[1] || ''))
				{
					list.push(item('border=true',  'border=true',  'a border around the group', SL_WORDS.border));
					list.push(item('border=false', 'border=false', 'no border (default)',       SL_WORDS.border));
				}
				else
					return showHelp(f.field === 2 ? 'The text: the group name or the label.' : SL_WORDS['#FORMAT']);
			}
			else if (/^\s*#/.test(before) && !/^\s*#+\s*[A-Za-z]*$/.test(before))
				return null;   // comment text
			else if (f.field === 0)
			{
				var m = /^(\s*)(.*)$/.exec(before), typed = m[2].replace(/^#+\s*/, '');
				from = { line: cur.line, ch: 0 };
				to   = { line: cur.line, ch: line.length };
				if (/^#?\s*F?O?R?M?A?T?$/i.test(m[2]) && (m[2] === '' || m[2].charAt(0) === '#'))
				{
					list.push(item('#FORMAT; GROUP; Group Name; border=false', '<i class="fa fa-object-group"></i> #FORMAT; GROUP; ...', 'a box of servers', SL_WORDS.GROUP, insertSelecting('Group Name')));
					list.push(item('#FORMAT; LABEL; Label Text',               '<i class="fa fa-font"></i> #FORMAT; LABEL; ...',        'a heading',        SL_WORDS.LABEL, insertSelecting('Label Text')));
					if (m[2].charAt(0) === '#')
						typed = '';
				}
				if (m[2].charAt(0) !== '#')
					data.types.forEach(function(t) { entryItems(t, typed).forEach(function(it) { list.push(it); }); });
			}
			else if (f.field === 1)
			{
				from = { line: cur.line, ch: f.start };
				to   = { line: cur.line, ch: line.indexOf(';', f.start) >= 0 ? line.indexOf(';', f.start) : line.length };
				list.push(item(' 1 ', '1', 'enabled',  SL_FIELDS[1]));
				list.push(item(' 0 ', '0', 'disabled', SL_FIELDS[1]));
			}
			else if (f.field === 2)
				return showHelp(SL_FIELDS[2]);
			else
				return field4Hints(cur, line, before, f);

			if (!list.length)
				return null;
			var res = { list: list, from: from, to: to };
			window.CodeMirror.on(res, 'select', function(c, el)
			{
				$info.html('<div class="dbx-pa-desc">' + (c.help || '') + '</div>');
				placeBox($info, el.parentNode.getBoundingClientRect(), false);
			});
			window.CodeMirror.on(res, 'close', function() { $info.hide(); });
			return res;
		}

		/** "New server entry" items for a DBMS type: one per start script of that type in bin/ (else the standard name) */
		function entryItems(t, typed)
		{
			var scripts = data.wrappers.filter(function(w) { return w.dbmsType === t.key && w.usable !== false; }).map(function(w) { return w.name; });
			var std = 'start_' + t.key + 'tune' + data.ext, missing = !scripts.length;
			if (missing)
				scripts = [std];
			var hostStyle = t.key === 'oracle' || t.key === 'db2';
			var name = typed || (hostStyle ? 'host:' + t.defaultPort + '/' + (t.key === 'oracle' ? 'SERVICE' : 'DBNAME') : 'SERVERNAME');
			var alias = serverListAlias(name), dbms = SL_DBMS_NAMES[t.key] || t.key;
			return scripts.map(function(script)
			{
				var text = name + ' ; 1 ; ' + dbms + ' ; ${DBXTUNE_CENTRAL_BASE}/bin/' + script + ' <SRVNAME>' + (alias ? ' -A ' + alias : '');
				var help = '<div class="dbx-pa-key">New ' + esc(dbms) + ' server (' + esc(t.product) + ')</div>'
					+ '<div class="dbx-pa-desc"><code>' + esc(text) + '</code>\n\n' + SL_FIELDS.join('\n') + '</div>'
					+ (missing ? '<div class="dbx-pa-internal dbx-pa-err">bin/' + esc(std) + ' does not exist yet: create it with <b>Add server...</b> (DBMS Server Administration), which copies the template.</div>' : '')
					+ (typed ? '' : '<div class="dbx-pa-meta">The name is selected: type the server name (the <code>-A</code> alias follows it).</div>');
				return item(text, '<i class="fa fa-plus-circle"></i> New ' + esc(dbms) + ' server', script, help, typed ? null : insertSelecting(name, true));
			});
		}

		/** A hint fn: insert the item's text, then select the placeholder in it (aliasFollows: the -A alias follows the typed server name) */
		function insertSelecting(placeholder, aliasFollows)
		{
			return function(cm2, res, c)
			{
				cm2.replaceRange(c.text, res.from, res.to);
				var at = c.text.indexOf(placeholder), ln = res.from.line;
				cm2.setSelection({ line: ln, ch: res.from.ch + at }, { line: ln, ch: res.from.ch + at + placeholder.length });
				if (aliasFollows)
					followAlias(cm2, cm2.getLineHandle(ln));
			};
		}

		/** While the cursor is on the new entry's line: a changed server name (field 1) gets the matching -A alias (added, changed or removed) */
		function followAlias(cm2, lh)
		{
			function onChange()
			{
				var ln = cm2.getLineNumber(lh);
				if (ln === null || cm2.getCursor().line !== ln)
					return stop();
				var line = lh.text, name = line.split(';')[0].trim(), alias = serverListAlias(name);
				var m = /(\s+-A\s+\S+)?\s*$/.exec(line), want = alias ? ' -A ' + alias : '';
				if ((m[1] || '') !== want)
					cm2.replaceRange(want, { line: ln, ch: m.index }, { line: ln, ch: m.index + (m[1] || '').length }, '+followAlias');
			}
			function onCursor() { var ln = cm2.getLineNumber(lh); if (ln === null || cm2.getCursor().line !== ln) stop(); }
			function stop() { cm2.off('changes', onChange); cm2.off('cursorActivity', onCursor); }
			cm2.on('changes', onChange);
			cm2.on('cursorActivity', onCursor);
		}

		/** Field 4: the start scripts, <SRVNAME>, ${DBXTUNE_CENTRAL_BASE} and the collector switches */
		function field4Hints(cur, line, before, f)
		{
			var word = /[^\s;]*$/.exec(before)[0], from = { line: cur.line, ch: cur.ch - word.length }, list = [];
			var rest = line.substring(f.start), lw = word.toLowerCase();
			if (word.charAt(0) !== '-')
			{
				if (!/\S/.test(before.substring(f.start)) || /^[$\/]/.test(word))
					data.wrappers.forEach(function(w)
					{
						var text = '${DBXTUNE_CENTRAL_BASE}/bin/' + w.name + ' <SRVNAME>';
						if (!word || text.toLowerCase().indexOf(lw) === 0 || w.name.toLowerCase().indexOf(lw) >= 0)
							list.push(item(text, esc('bin/' + w.name), w.dbmsType || '', 'A start script in DbxCentral\'s bin directory' + (w.cfgFile ? ' (it uses <code>' + esc(w.cfgFile) + '</code>)' : '') + ', followed by the server name.'));
					});
				['<SRVNAME>', '${DBXTUNE_CENTRAL_BASE}'].forEach(function(w)
				{
					if (rest.indexOf(w) < 0 || w.charAt(0) === '$')
						if (!word || w.toLowerCase().indexOf(lw) === 0)
							list.push(item(w, esc(w), '', SL_WORDS[w]));
				});
			}
			var groupText = { common: '', other: '', direct: 'when field 4 starts the collector itself (a start script sets these)' };
			data.switches.forEach(function(s)
			{
				var key = s.key, inLine = new RegExp('(^|\\s)(' + escRe(key) + (s['long'] ? '|' + escRe(s['long']) : '') + ')(\\s|=|$)').test(rest);
				if (word && key.toLowerCase().indexOf(lw) !== 0 && !(s['long'] && s['long'].toLowerCase().indexOf(lw) === 0))
					return;
				if (!word && list.length && s.group === 'direct')
					return;   // the direct-start switches only when asked for ('-')
				var other = s['long'] && s['long'] !== key ? s['long'] : null;
				list.push(item(key + (s.hasArg ? ' ' : ''), esc(key) + (other ? ' <span class="text-muted">' + esc(other) + '</span>' : '') + (inLine ? ' <span class="dbx-pa-in" title="Already in this line">&#10003;</span>' : ''),
					s.desc, '<div class="dbx-pa-key">' + esc(key) + (other ? ', ' + esc(other) : '') + (s.hasArg ? ' &lt;value&gt;' : '') + '</div><div class="dbx-pa-desc">' + esc(s.desc) + '</div>'
					+ (groupText[s.group] ? '<div class="dbx-pa-meta">' + esc(groupText[s.group]) + '</div>' : '')));
			});
			if (!list.length)
				return null;
			var res = { list: list, from: from, to: cur };
			window.CodeMirror.on(res, 'select', function(c, el)
			{
				$info.html('<div class="dbx-pa-desc">' + (c.help || '') + '</div>');
				placeBox($info, el.parentNode.getBoundingClientRect(), false);
			});
			window.CodeMirror.on(res, 'close', function() { $info.hide(); });
			return res;
		}

		function escRe(s) { return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'); }

		function showHelp(html)
		{
			$info.html('<div class="dbx-pa-desc">' + html + '</div>');
			placeBox($info, cm.cursorCoords(true, 'window'), true);
			setTimeout(function() { $info.hide(); }, 4000);
			return null;
		}

		// ---- hover: #FORMAT, GROUP, LABEL, border, <SRVNAME>, ${DBXTUNE_CENTRAL_BASE}, a switch or a start script in field 4 ----
		var tipTimer = null;
		function hideTip() { clearTimeout(tipTimer); $tip.hide(); }
		$(cm.getWrapperElement())
			.on('mousemove', function(ev)
			{
				clearTimeout(tipTimer);
				var x = ev.clientX, y = ev.clientY;
				tipTimer = setTimeout(function() { showTip(x, y); }, 350);
			})
			.on('mouseleave mousedown', hideTip);
		cm.on('keydown', hideTip);
		cm.on('scroll',  hideTip);

		/** What the word at ch of the line means (HTML), null if nothing */
		function wordHelp(line, ch)
		{
			var s = ch, e = ch;
			while (s > 0 && /[^\s;=,]/.test(line.charAt(s - 1))) s--;
			while (e < line.length && /[^\s;=,]/.test(line.charAt(e))) e++;
			var w = line.substring(s, e), f = serverListField(line, ch), base;
			if (!w)
				return null;
			if (f.format)
			{
				base = w.replace(/^#+/, '#');
				var h = SL_WORDS[base.toUpperCase() === '#FORMAT' ? '#FORMAT' : (/^(GROUP|LABEL)$/i.test(w) ? w.toUpperCase() : (/^border$/i.test(w) ? 'border' : ''))];
				return h ? { html: '<div class="dbx-pa-key">' + esc(w) + '</div><div class="dbx-pa-desc">' + h + '</div>', s: s, e: e } : null;
			}
			if (/^\s*#/.test(line))
				return null;
			if (f.field < 3)
				return { html: '<div class="dbx-pa-desc">' + SL_FIELDS[f.field] + '</div>', s: s, e: e };
			if (SL_WORDS[w])
				return { html: '<div class="dbx-pa-key">' + esc(w) + '</div><div class="dbx-pa-desc">' + SL_WORDS[w] + '</div>', s: s, e: e };
			if (w.indexOf('${DBXTUNE_CENTRAL_BASE}') === 0 || /start_\w+\.(sh|bat)$/.test(w))
			{
				var file = w.split(/[\/\\]/).pop(), wr = data && data.wrappers.filter(function(x) { return x.name === file; })[0];
				return { html: '<div class="dbx-pa-key">' + esc(file) + '</div><div class="dbx-pa-desc">' + (wr
					? 'A start script in DbxCentral\'s bin directory' + (wr.dbmsType ? ' for ' + esc(wr.dbmsType) : '') + (wr.cfgFile ? ', it uses <code>' + esc(wr.cfgFile) + '</code>' : '') + '.'
					: (data ? '<span class="dbx-pa-err">Not found in DbxCentral\'s bin directory.</span>' : '')) + '</div>' + '<div class="dbx-pa-meta">' + SL_WORDS['${DBXTUNE_CENTRAL_BASE}'] + '</div>', s: s, e: e };
			}
			// -A, --serverAlias, -localHostMon (one dash, older rows), -Dname=value
			var bare = /^-D./.test(w) ? 'D' : w.replace(/^-+/, '');
			var sw = /^-/.test(w) && data && data.switches.filter(function(x) { return x.key.replace(/^-+/, '') === bare || (x['long'] && x['long'].replace(/^-+/, '') === bare); })[0];
			if (sw)
				return { html: '<div class="dbx-pa-key">' + esc(sw.key) + (sw['long'] && sw['long'] !== sw.key ? ', ' + esc(sw['long']) : '') + '</div><div class="dbx-pa-desc">' + esc(sw.desc) + '</div>', s: s, e: e };
			return null;
		}

		function showTip(x, y)
		{
			if (!document.body.contains(cm.getWrapperElement()))
				return hideTip();
			var pos = cm.coordsChar({ left: x, top: y }, 'window'), line = cm.getLine(pos.line) || '';
			var h = wordHelp(line, pos.ch);
			if (!h)
				return hideTip();
			var a = cm.charCoords({ line: pos.line, ch: h.s }, 'window'), b = cm.charCoords({ line: pos.line, ch: h.e }, 'window');
			if (x < a.left || x > b.left || y < a.top || y > a.bottom)
				return hideTip();
			$tip.html(h.html);
			placeBox($tip, { left: a.left, top: a.top, right: b.left, bottom: a.bottom }, true);
		}

		return {
			/** The help for the cursor's line (HTML): which field the cursor is in, or the #FORMAT row */
			lineHelp: function()
			{
				var cur = cm.getCursor(), line = cm.getLine(cur.line) || '', f = serverListField(line, cur.ch);
				if (f.format)
					return SL_WORDS['#FORMAT'] + ' ' + (/GROUP/i.test(line) ? SL_WORDS.GROUP : (/LABEL/i.test(line) ? SL_WORDS.LABEL : ''));
				if (/^\s*#/.test(line) || !/\S/.test(line))
					return null;
				return SL_FIELDS[Math.min(f.field, 3)];
			}
		};
	}


	// ======================================================================================================
	// Start scripts (.sh / .bat): Ctrl+Space (the collector switches, -Dkey= properties, environment variables), hover help
	// ======================================================================================================
	var SCRIPT_HELP = '<span class="text-nowrap"><kbd>Ctrl</kbd>+<kbd>Space</kbd>: after <code>-</code> the collector switches, after <code>-D</code> a property (<code>*</code> / <code>?words</code> as in .conf files),'
		+ ' after <code>$</code> / <code>%</code> or on a name an environment variable</span>; hover a switch, property or variable to see what it means.';

	/** The catalog tool of a start script: start_sqlservertune_PROD.sh -> 'sqlserver', start_dbxcentral.bat -> 'central' */
	function scriptTool(fileName)
	{
		var n = String(fileName || '').toLowerCase().split(/[\/\\]/).pop(), m = /^start_([a-z0-9]+?)tune/.exec(n);
		if (/^start_dbxcentral/.test(n))
			return 'central';
		return m && catalogTool(m[1] + '.conf') ? m[1] : '';
	}

	function attachScriptAssist(cm, fileName, isBat)
	{
		var tool = scriptTool(fileName), cat = null, allCat = null, switches = [], $info = assistBox('info'), $tip = assistBox('tip');
		loadPropertyCatalog(tool).then(function(c) { cat = c; });
		loadPropertyCatalog('').then(function(c) { allCat = c; });   // the environment variables of all tools (a collector's script also uses DBXTUNE_CENTRAL_BASE)
		loadServerListData().then(function(d) { switches = d ? d.switches : []; });

		cm.addKeyMap({ 'Ctrl-Space': function() { if (!cm.getOption('readOnly')) cm.showHint({ hint: hintAtCursor, completeSingle: false, closeCharacters: /[\s"'=;]/ }); } });
		cm.on('keydown', function(cm2, ev)
		{
			if (ev.key === 'Escape' && cm2.state.completionActive)
				ev.stopPropagation();   // close the list, not the dialog
		});

		/** The variables set in the script: name -> line ("name=", "export name=", "set name=", 'set "name=') */
		function scriptVars()
		{
			var vars = {};
			cm.eachLine(function(lh)
			{
				var m = (isBat ? /^\s*(?:if\s+not\s+defined\s+\w+\s+)?set\s+"?([A-Za-z_]\w*)=/i : /^\s*(?:export\s+)?([A-Za-z_]\w*)=/).exec(lh.text);
				if (m && vars[m[1]] === undefined)
					vars[m[1]] = cm.getLineNumber(lh);
			});
			return vars;
		}

		/** The environment variables of the dictionary (ENV, and the SYSTEM_PROPERTY ones that are DBXTUNE_* names, also read from the environment) */
		function envRows()
		{
			return allCat ? allCat.rows.filter(function(r) { return r.kind === 'ENV' || (r.kind === 'SYSTEM_PROPERTY' && /^[A-Z][A-Z0-9_]+$/.test(r.key)); }) : [];
		}

		function hintAtCursor(cm2)
		{
			var cur = cm2.getCursor(), line = cm2.getLine(cur.line), before = line.substring(0, cur.ch);
			var w = /(-D[^\s"'=]*|--?[A-Za-z]*|\$\{?[A-Za-z_0-9]*|%[A-Za-z_0-9]*|[A-Za-z_][A-Za-z_0-9]*)$/.exec(before);
			var word = w ? w[1] : '', from = { line: cur.line, ch: cur.ch - word.length }, list = [];
			if (!word)
			{
				$info.html('<div class="dbx-pa-desc">' + SCRIPT_HELP + '</div>');
				placeBox($info, cm2.cursorCoords(true, 'window'), true);
				setTimeout(function() { $info.hide(); }, 4000);
				return null;
			}

			if (/^-D/.test(word) && cat)   // a property: -Dkey=value (a .conf key also works as a -D property)
			{
				var q = word.substring(2), hits = [];
				cat.rows.forEach(function(r)
				{
					var m = (r.kind === 'PROPERTY' || r.kind === 'SYSTEM_PROPERTY' || !r.kind) && matchRow(q, r);
					if (m)
						hits.push({ row: r, m: m });
				});
				hits.sort(function(a, b) { return ((a.row.level === 'INTERNAL') - (b.row.level === 'INTERNAL')) || (b.m.score - a.m.score); });
				hits.slice(0, MAX_HINTS).forEach(function(h)
				{
					var def = h.row['default'] !== undefined && !h.row.sensitive ? String(h.row['default']) : '';
					list.push({ text: '-D' + h.row.key + '=' + (/\s/.test(def) ? '' : def), help: assistRowHtml(h.row, h.m.words),
						render: function(el) { el.innerHTML = '<span class="dbx-pa-hk">-D' + markRanges(h.row.key, h.m.ranges, 'b') + '</span>'
							+ (h.row.level === 'INTERNAL' ? '<span class="dbx-pa-adv dbx-pa-int">int</span>' : (h.row.level === 'ADVANCED' ? '<span class="dbx-pa-adv">adv</span>' : ''))
							+ '<span class="dbx-pa-def">' + esc(def) + '</span>'; } });
				});
			}
			else if (word.charAt(0) === '-')   // a collector switch
			{
				var lw = word.toLowerCase();
				switches.forEach(function(s)
				{
					var other = s['long'] && s['long'] !== s.key ? s['long'] : null;
					if (s.key.toLowerCase().indexOf(lw) !== 0 && !(other && other.toLowerCase().indexOf(lw) === 0))
						return;
					var text = (lw.indexOf('--') === 0 && other ? other : s.key) + (s.hasArg ? ' ' : '');
					list.push({ text: text, help: switchHtml(s),
						render: function(el) { el.innerHTML = '<span class="dbx-pa-hk">' + esc(s.key) + (other ? ' <span class="text-muted">' + esc(other) + '</span>' : '') + '</span><span class="dbx-pa-def">' + esc(s.desc) + '</span>'; } });
				});
			}
			else   // an environment variable: ${NAME} / %NAME% after $ / %, else the bare name
			{
				var sigil = /^\$|^%/.test(word), q2 = word.replace(/^\$\{?|^%/, '').toUpperCase(), seen = {}, vars = scriptVars();
				var add = function(name, help, note)
				{
					if (seen[name] || name.toUpperCase().indexOf(q2) !== 0)
						return;
					seen[name] = true;
					var text = !sigil ? name : (isBat ? '%' + name + '%' : '${' + name + '}');
					list.push({ text: text, help: help, render: function(el) { el.innerHTML = '<span class="dbx-pa-hk">' + esc(text) + '</span><span class="dbx-pa-def">' + esc(note) + '</span>'; } });
				};
				envRows().forEach(function(r) { add(r.key, assistRowHtml(r), r.kind === 'ENV' ? 'environment' : 'environment / -D'); });
				Object.keys(vars).forEach(function(v) { add(v, '<div class="dbx-pa-key">' + esc(v) + '</div><div class="dbx-pa-desc">Set in this script, line ' + (vars[v] + 1) + '.</div>', 'line ' + (vars[v] + 1)); });
			}
			if (!list.length)
				return null;
			var res = { list: list, from: from, to: cur };
			window.CodeMirror.on(res, 'select', function(c, el)
			{
				$info.html(c.help || '');
				placeBox($info, el.parentNode.getBoundingClientRect(), false);
			});
			window.CodeMirror.on(res, 'close', function() { $info.hide(); });
			return res;
		}

		function switchHtml(s)
		{
			var other = s['long'] && s['long'] !== s.key ? s['long'] : null;
			return '<div class="dbx-pa-key">' + esc(s.key) + (other ? ', ' + esc(other) : '') + (s.hasArg ? ' &lt;value&gt;' : '') + '</div><div class="dbx-pa-desc">' + esc(s.desc) + '</div>';
		}

		/** What the word at ch means (HTML + its range), null if nothing known */
		function wordHelp(line, ch)
		{
			var s = ch, e = ch;
			while (s > 0 && /[^\s"'=;()|]/.test(line.charAt(s - 1))) s--;
			while (e < line.length && /[^\s"'=;()|]/.test(line.charAt(e))) e++;
			var w = line.substring(s, e), m, row;
			if (!w)
				return null;
			if ((m = /^-D([^=]+)/.exec(w)) && cat && (row = cat.lookup(m[1])))
				return { html: assistRowHtml(row), s: s, e: e };
			if (w.charAt(0) === '-')
			{
				var sw = switches.filter(function(x) { return x.key === w || x['long'] === w || '--' + w.replace(/^-+/, '') === x.key; })[0]
					|| (/^-[A-Za-z]./.test(w) && switches.filter(function(x) { return x.hasArg && x.key === w.substring(0, 2); })[0]);   // -U${dbmsUser}
				return sw ? { html: switchHtml(sw), s: s, e: e } : null;
			}
			var name = (m = /\$\{?([A-Za-z_]\w*)|%([A-Za-z_]\w*)%|^([A-Za-z_]\w*)$/.exec(w)) ? (m[1] || m[2] || m[3]) : null;
			if (!name && (m = /^(?:export\s+|set\s+"?)?([A-Za-z_]\w*)$/.exec(line.substring(s, e))))
				name = m[1];
			if (!name)
				return null;
			row = envRows().filter(function(r) { return r.key === name; })[0];
			var vars = scriptVars();
			if (!row && vars[name] === undefined)
				return null;
			return { html: (row ? assistRowHtml(row) : '<div class="dbx-pa-key">' + esc(name) + '</div>')
				+ (vars[name] !== undefined ? '<div class="dbx-pa-meta">Set in this script, line ' + (vars[name] + 1) + '.</div>' : ''), s: s, e: e };
		}

		var tipTimer = null;
		function hideTip() { clearTimeout(tipTimer); $tip.hide(); }
		$(cm.getWrapperElement())
			.on('mousemove', function(ev)
			{
				clearTimeout(tipTimer);
				var x = ev.clientX, y = ev.clientY;
				tipTimer = setTimeout(function() { showTip(x, y); }, 350);
			})
			.on('mouseleave mousedown', hideTip);
		cm.on('keydown', hideTip);
		cm.on('scroll',  hideTip);

		function showTip(x, y)
		{
			if (!document.body.contains(cm.getWrapperElement()))
				return hideTip();
			var pos = cm.coordsChar({ left: x, top: y }, 'window'), h = wordHelp(cm.getLine(pos.line) || '', pos.ch);
			if (!h)
				return hideTip();
			var a = cm.charCoords({ line: pos.line, ch: h.s }, 'window'), b = cm.charCoords({ line: pos.line, ch: h.e }, 'window');
			if (x < a.left || x > b.left || y < a.top || y > a.bottom)
				return hideTip();
			$tip.html(h.html);
			placeBox($tip, { left: a.left, top: a.top, right: b.left, bottom: a.bottom }, true);
		}

		return {
			/** The help for the word at the cursor (HTML), null if nothing known */
			cursorHelp: function() { var c = cm.getCursor(), h = wordHelp(cm.getLine(c.line) || '', c.ch); return h ? h.html : null; }
		};
	}

	/** Lightweight Java .properties / DbxTune .conf mode for CodeMirror 5 */
	function registerPropertiesMode()
	{
		if (!window.CodeMirror || (window.CodeMirror.modes && window.CodeMirror.modes['dbx-properties']))
			return;

		window.CodeMirror.defineMode('dbx-properties', function()
		{
			return {
				startState: function() { return { afterSep: false, continued: false }; },
				token: function(stream, state)
				{
					if (stream.sol())
					{
						if (!state.continued)
							state.afterSep = false;
						state.continued = false;

						stream.eatSpace();
						var ch = stream.peek();
						if (ch === '#' || ch === '!')
						{
							stream.skipToEnd();
							return 'comment';
						}
					}

					if (!state.afterSep)
					{
						if (stream.eatSpace())
							return null;
						var c = stream.peek();
						if (c === '=' || c === ':')
						{
							stream.next();
							state.afterSep = true;
							return 'operator';
						}
						while (!stream.eol())
						{
							var kch = stream.peek();
							if (kch === '\\')
							{
								stream.next();
								if (!stream.eol()) stream.next();
								continue;
							}
							if (kch === '=' || kch === ':' || /\s/.test(kch))
								break;
							stream.next();
						}
						return 'property';
					}
					else
					{
						if (stream.eatSpace())
							return null;
						if (stream.match('USE_DEFAULT:'))
							return 'keyword';
						if (stream.match('encrypted:'))
							return 'atom';
						if (stream.match(/\$\{[^}\r\n]+\}/))
							return 'variable-2';

						while (!stream.eol())
						{
							var vch = stream.next();
							if (vch === '\\' && stream.eol())
							{
								state.continued = true;
								return 'string';
							}
							if (stream.peek() === '$')
								break;
						}
						return 'string';
					}
				}
			};
		});
	}

	/**
	 * Small modes for the plain files (no extra CodeMirror mode files are bundled):
	 *  - 'dbx-script'     : start_*.sh / start_*.bat - comments (#, rem, ::), "strings", ${VAR} $VAR %VAR%, -switches
	 *  - 'dbx-serverlist' : conf/SERVER_LIST - comments, #FORMAT rows, the ';' between the 4 fields, <SRVNAME>
	 */
	function registerPlainFileModes()
	{
		if (!window.CodeMirror || (window.CodeMirror.modes && window.CodeMirror.modes['dbx-script']))
			return;

		window.CodeMirror.defineMode('dbx-script', function()
		{
			return {
				token: function(stream)
				{
					if (stream.sol())
					{
						stream.eatSpace();
						if (stream.peek() === '#' || stream.match(/^(@?rem\b|::)/i, false))
						{
							stream.skipToEnd();
							return 'comment';
						}
					}
					if (stream.eatSpace())
						return null;
					if (stream.match(/^"(?:[^"\\]|\\.)*"?/) || stream.match(/^'[^']*'?/))
						return 'string';
					if (stream.match(/^\$\{[^}]*\}/) || stream.match(/^\$[A-Za-z_][A-Za-z0-9_]*/) || stream.match(/^%~?[A-Za-z0-9_]+%?/))
						return 'variable-2';
					if (stream.match(/^--?[A-Za-z][A-Za-z0-9]*/))
						return 'attribute';
					if (stream.match(/^<SRVNAME>/))
						return 'keyword';
					stream.next();
					while (!stream.eol() && !/[\s"'$%<]/.test(stream.peek()))
						stream.next();
					return null;
				}
			};
		});

		window.CodeMirror.defineMode('dbx-serverlist', function()
		{
			return {
				startState: function() { return { field: 0 }; },
				token: function(stream, state)
				{
					if (stream.sol())
					{
						state.field = 0;
						stream.eatSpace();
						if (stream.match(/^#+\s*FORMAT\s*;/i))
						{
							stream.skipToEnd();
							return 'keyword';
						}
						if (stream.peek() === '#')
						{
							stream.skipToEnd();
							return 'comment';
						}
					}
					if (stream.eatSpace())
						return null;
					if (stream.match(/^\\;/))
						return 'string';
					if (stream.peek() === ';')
					{
						stream.next();
						state.field++;
						return 'operator';
					}
					if (stream.match(/^<SRVNAME>/))
						return 'keyword';
					if (stream.match(/^\$\{[^}]*\}/))
						return 'variable-2';
					if (state.field === 3 && stream.match(/^--?[A-Za-z][A-Za-z0-9]*/))
						return 'attribute';
					stream.next();
					while (!stream.eol() && !/[\s;<$\\]/.test(stream.peek()))
						stream.next();
					return state.field === 0 ? 'property' : (state.field === 1 ? 'number' : (state.field === 2 ? 'string' : null));
				}
			};
		});
	}

	function injectStyles()
	{
		if (_styleInjected)
			return;
		_styleInjected = true;

		var css = ''
			+ '.dbx-confupd-workspace { border: 1px solid var(--bs-border-color); border-radius: 0.375rem; background: var(--bs-body-bg); padding: 0.85rem; margin-top: 0.85rem; }'
			+ '.dbx-confupd-diff { border: 1px solid var(--bs-border-color); border-radius: 4px; position: relative; max-height: 68vh; overflow: auto; background: #fff; }'
			+ '.dbx-confupd-diff .d2h-file-header { display: none; }'
			+ '.dbx-confupd-diff .d2h-file-wrapper { border: none; border-radius: 0; margin-bottom: 0; }'
			+ '.dbx-confupd-diff .d2h-diff-table { font-family: "Courier New", Consolas, monospace; font-size: 0.82rem; line-height: 1.42; }'
			/* Undo dbxcentral.css generic even-row striping inside diff2html tables */
			+ '.dbx-confupd-diff tr { background-color: transparent !important; }'
			+ '.dbx-confupd-diff { --d2h-change-del-color: var(--d2h-del-bg-color); --d2h-change-ins-color: var(--d2h-ins-bg-color); }'
			+ '.dbx-confupd-diff .token { background: none !important; }'
			/* Dark theme support for diff2html + Prism */
			+ 'html[data-theme="dark"] .dbx-confupd-diff { border-color: #30363d; color: #e6edf3; background: #0d1117;'
			+ '  --d2h-bg-color: var(--d2h-dark-bg-color); --d2h-border-color: var(--d2h-dark-border-color); --d2h-dim-color: var(--d2h-dark-dim-color);'
			+ '  --d2h-line-border-color: var(--d2h-dark-line-border-color); --d2h-file-header-bg-color: var(--d2h-dark-file-header-bg-color);'
			+ '  --d2h-file-header-border-color: var(--d2h-dark-file-header-border-color); --d2h-empty-placeholder-bg-color: var(--d2h-dark-empty-placeholder-bg-color);'
			+ '  --d2h-empty-placeholder-border-color: var(--d2h-dark-empty-placeholder-border-color); --d2h-selected-color: var(--d2h-dark-selected-color);'
			+ '  --d2h-ins-bg-color: var(--d2h-dark-ins-bg-color); --d2h-ins-border-color: var(--d2h-dark-ins-border-color); --d2h-ins-highlight-bg-color: var(--d2h-dark-ins-highlight-bg-color);'
			+ '  --d2h-ins-label-color: var(--d2h-dark-ins-label-color); --d2h-del-bg-color: var(--d2h-dark-del-bg-color); --d2h-del-border-color: var(--d2h-dark-del-border-color);'
			+ '  --d2h-del-highlight-bg-color: var(--d2h-dark-del-highlight-bg-color); --d2h-del-label-color: var(--d2h-dark-del-label-color);'
			+ '  --d2h-change-del-color: var(--d2h-dark-del-bg-color); --d2h-change-ins-color: var(--d2h-dark-ins-bg-color);'
			+ '  --d2h-info-bg-color: var(--d2h-dark-info-bg-color); --d2h-info-border-color: var(--d2h-dark-info-border-color);'
			+ '  --d2h-change-label-color: var(--d2h-dark-change-label-color); --d2h-moved-label-color: var(--d2h-dark-moved-label-color); }'
			+ 'html[data-theme="dark"] .dbx-confupd-diff .token.comment { color: #8b949e; }'
			+ 'html[data-theme="dark"] .dbx-confupd-diff .token.attr-name, html[data-theme="dark"] .dbx-confupd-diff .token.key { color: #79c0ff; }'
			+ 'html[data-theme="dark"] .dbx-confupd-diff .token.attr-value, html[data-theme="dark"] .dbx-confupd-diff .token.value { color: #a5d6ff; }'
			+ 'html[data-theme="dark"] .dbx-confupd-diff .token.punctuation { color: #e6edf3; }'
			+ '.dbx-confupd-raw-pre { max-height: 65vh; overflow: auto; font-family: "Courier New", Consolas, monospace; font-size: 0.82rem; padding: 0.65rem; border: 1px solid var(--bs-border-color); border-radius: 4px; background: var(--bs-tertiary-bg); white-space: pre; margin-bottom: 0; }'
			+ '.dbx-confupd-cm-wrap .CodeMirror { height: 62vh; min-height: 240px; border: 1px solid var(--bs-border-color); border-radius: 4px; font-family: "Courier New", Consolas, monospace; font-size: 0.84rem; resize: vertical; }'
			+ '.dbx-pfe-dialog.modal-fullscreen .dbx-confupd-cm-wrap .CodeMirror { height: calc(100vh - 250px); }'
			+ '.dbx-cu-dialog.modal-fullscreen .dbx-confupd-diff, .dbx-cu-dialog.modal-fullscreen .dbx-confupd-raw-pre { max-height: calc(100vh - 300px); }'
			+ '.dbx-cu-dialog.modal-fullscreen .dbx-confupd-cm-wrap .CodeMirror { height: calc(100vh - 300px); }'
			+ '.dbx-cu-modal.dbx-cu-resized .dbx-confupd-diff, .dbx-cu-modal.dbx-cu-resized .dbx-confupd-raw-pre { max-height: var(--dbx-cu-fill); }'
			+ '.dbx-cu-modal.dbx-cu-resized .dbx-confupd-cm-wrap .CodeMirror { height: var(--dbx-cu-fill); }'
			+ '.dbx-confupd-highlight-line { outline: 2px solid #fd7e14 !important; background-color: rgba(253, 126, 20, 0.18) !important; }'
			+ '.dbx-confupd-key-link { cursor: pointer; text-decoration: none; font-family: var(--bs-font-monospace); }'
			+ '.dbx-confupd-key-link:hover { text-decoration: underline; }'
			+ '.dbx-cu-path { font-family: var(--bs-font-monospace); font-size: 0.78rem; color: var(--bs-secondary-color); overflow: hidden; white-space: nowrap; text-overflow: ellipsis; direction: rtl; text-align: left; min-width: 0; flex: 1; }'
			+ '.dbx-cu-sides { display: grid; grid-template-columns: minmax(0,1fr) 2.4em minmax(0,1fr); gap: 0; margin-bottom: 4px; }'
			+ '.dbx-cu-val { white-space: pre-wrap; word-break: break-all; }'
			+ 'table.dbx-sbs { width: 100%; table-layout: fixed; border-collapse: collapse; font-family: "Courier New", Consolas, monospace; font-size: 0.8rem; }'
			+ 'table.dbx-sbs td { padding: 0 4px; vertical-align: top; border-bottom: 1px solid rgba(128,128,128,0.08); }'
			+ 'table.dbx-sbs td.dbx-sbs-c { white-space: pre-wrap; word-break: break-all; }'
			+ 'table.dbx-sbs td.dbx-sbs-n { color: var(--bs-secondary-color); text-align: right; user-select: none; font-size: 0.72rem; }'
			+ 'table.dbx-sbs td.dbx-sbs-g { text-align: center; border-left: 1px solid var(--bs-border-color); border-right: 1px solid var(--bs-border-color); padding: 0; }'
			+ 'table.dbx-sbs .dbx-sbs-copy { padding: 0 4px; line-height: 1.1; font-size: 0.75rem; }'
			+ 'table.dbx-sbs td.dbx-sbs-del { background: rgba(220, 53, 69, 0.12); }'
			+ 'table.dbx-sbs td.dbx-sbs-add { background: rgba(25, 135, 84, 0.14); }'
			+ 'table.dbx-sbs td.dbx-sbs-fill { background: repeating-linear-gradient(45deg, rgba(128,128,128,0.06), rgba(128,128,128,0.06) 4px, transparent 4px, transparent 8px); }'
			+ 'table.dbx-sbs mark.dbx-sbs-w-del { background: rgba(220, 53, 69, 0.35); padding: 0; color: inherit; }'
			+ 'table.dbx-sbs mark.dbx-sbs-w-add { background: rgba(25, 135, 84, 0.38); padding: 0; color: inherit; }'
			+ 'table.dbx-sbs tr.dbx-sbs-skip td { text-align: center; color: var(--bs-secondary-color); background: var(--bs-tertiary-bg); font-family: var(--bs-body-font-family); font-size: 0.75rem; }'
			+ 'table.dbx-sbs tr.dbx-sbs-cur td { outline: 2px solid #0d6efd; outline-offset: -2px; }'
			// Property assist: the completion list (in <body>, above the modal), its info box, the hover, the unknown-key underline
			+ 'ul.CodeMirror-hints { z-index: 2100; font-family: "Courier New", Consolas, monospace; font-size: 0.8rem; max-height: 22em; max-width: 46em; }'
			+ 'li.CodeMirror-hint { display: flex; align-items: baseline; gap: 0.5em; padding: 1px 6px; }'
			+ '.CodeMirror-hint .dbx-pa-hk { white-space: nowrap; }'
			+ '.CodeMirror-hint .dbx-pa-adv { font-family: var(--bs-body-font-family); font-size: 0.65rem; border: 1px solid #adb5bd; border-radius: 3px; padding: 0 3px; opacity: 0.8; }'
			+ '.CodeMirror-hint .dbx-pa-in { color: #198754; font-weight: bold; }'
			+ 'li.CodeMirror-hint-active .dbx-pa-in { color: #fff; }'
			+ '.CodeMirror-hint .dbx-pa-def { margin-left: auto; padding-left: 1.5em; opacity: 0.65; max-width: 14em; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }'
			+ '.CodeMirror-hint.dbx-pa-infile .dbx-pa-hk { opacity: 0.6; }'
			+ 'html[data-theme="dark"] ul.CodeMirror-hints { background: #212529; color: #dee2e6; border-color: #495057; }'
			+ 'html[data-theme="dark"] li.CodeMirror-hint { color: #dee2e6; }'
			+ 'html[data-theme="dark"] li.CodeMirror-hint-active { background: #0d6efd; color: #fff; }'
			+ '.dbx-pa-box { position: fixed; z-index: 2110; max-width: 440px; padding: 6px 9px; font-size: 0.8rem; line-height: 1.35; background: #fff; color: #212529;'
			+ '  border: 1px solid #ced4da; border-radius: 4px; box-shadow: 0 3px 12px rgba(0,0,0,0.18); pointer-events: none; }'
			+ 'html[data-theme="dark"] .dbx-pa-box { background: #2b3035; color: #dee2e6; border-color: #495057; }'
			+ '.dbx-pa-box .dbx-pa-key { font-family: var(--bs-font-monospace); font-weight: 600; overflow-wrap: anywhere; margin-bottom: 2px; }'
			+ '.dbx-pa-box .dbx-pa-desc { white-space: pre-line; }'
			+ '.dbx-pa-box .dbx-pa-meta { opacity: 0.75; margin-top: 3px; }'
			+ '.dbx-pa-error { text-decoration: underline wavy #dc3545; text-decoration-skip-ink: none; text-underline-offset: 3px; }'
			+ '.dbx-pa-hint { text-decoration: underline dotted #6c8ebf; text-underline-offset: 3px; }'
			+ '.dbx-pa-box .dbx-pa-internal.dbx-pa-err { border-left-color: #dc3545; background: rgba(220, 53, 69, 0.12); }'
			+ '.dbx-pa-box .dbx-pa-internal { margin: 3px 0; padding: 2px 6px; border-left: 3px solid #e0a800; background: rgba(255, 193, 7, 0.12); font-size: 0.75rem; }'
			+ '.dbx-pa-int { border-color: #e0a800 !important; color: #997404; }'
			+ '.dbx-confupd-cm-wrap.dbx-pa-split { display: flex; align-items: stretch; }'
			+ '.dbx-confupd-cm-wrap.dbx-pa-split > .CodeMirror { flex: 1 1 auto; min-width: 0; }'
			+ '.dbx-pa-splitter { flex: 0 0 6px; cursor: col-resize; touch-action: none; }'
			+ '.dbx-pa-splitter:hover { background: var(--bs-secondary-bg); }'
			+ '.dbx-pa-panel { flex: 0 0 auto; position: relative; min-width: 240px; border: 1px solid var(--bs-border-color); border-radius: 4px; background: var(--bs-body-bg); }'
			+ '.dbx-pa-pin { position: absolute; inset: 0; display: flex; flex-direction: column; }'   /* the editor sets the height, not the list */
			+ '.dbx-pa-phead { display: flex; align-items: center; gap: 6px; padding: 6px 6px 2px; }'
			+ '.dbx-pa-popts { display: flex; align-items: center; gap: 10px; padding: 0 8px 4px; border-bottom: 1px solid var(--bs-border-color); }'
			+ '.dbx-pa-popts label { display: flex; align-items: center; gap: 3px; margin: 0; }'
			+ '.dbx-pa-pcount { opacity: 0.7; white-space: nowrap; }'
			+ '.dbx-pa-plist { flex: 1 1 auto; overflow: auto; min-height: 0; }'
			+ '.dbx-pa-prow { padding: 4px 8px; border-bottom: 1px solid var(--bs-border-color-translucent); font-size: 0.78rem; }'
			+ '.dbx-pa-prow:hover { background: var(--bs-tertiary-bg); }'
			+ '.dbx-pa-prow.dbx-pa-infile .dbx-pa-hk { opacity: 0.6; }'
			+ '.dbx-pa-pkey { display: flex; align-items: center; gap: 5px; }'
			+ '.dbx-pa-pkey .dbx-pa-hk { font-family: "Courier New", Consolas, monospace; font-weight: 600; word-break: break-all; flex: 1 1 auto; }'
			+ '.dbx-pa-pkey .dbx-pa-adv { font-size: 0.65rem; border: 1px solid #adb5bd; border-radius: 3px; padding: 0 3px; opacity: 0.8; }'
			+ '.dbx-pa-pjump { white-space: nowrap; text-decoration: none; color: var(--bs-success); }'
			+ '.dbx-pa-pins { font-size: 0.7rem; padding: 0 6px; line-height: 1.5; }'
			+ '.dbx-pa-pdesc { white-space: pre-line; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; cursor: pointer; opacity: 0.85; }'
			+ '.dbx-pa-pdesc.dbx-pa-open { -webkit-line-clamp: unset; }'
			+ '.dbx-pa-pmeta { opacity: 0.65; font-size: 0.72rem; }'
			+ '.dbx-pa-panel mark { padding: 0; background: rgba(255, 193, 7, 0.45); color: inherit; }'
			+ '[data-theme="dark"] .dbx-pa-int, [data-bs-theme="dark"] .dbx-pa-int { color: #ffda6a; }'
			+ '.dbx-pa-box .dbx-pa-foot { opacity: 0.7; font-size: 0.72rem; border-bottom: 1px solid rgba(128,128,128,0.3); padding-bottom: 3px; margin-bottom: 4px; }'
			+ '.dbx-pa-box mark { padding: 0; background: #ffe066; color: inherit; }'
			+ 'html[data-theme="dark"] .dbx-pa-box mark { background: #806600; }'
			+ '.dbx-pa-unknown { text-decoration: underline wavy #e0a800; text-underline-offset: 3px; }'
			+ '.dbx-pa-deprecated { text-decoration: line-through #6c757d; }'
			+ '.dbx-pa-secret { text-decoration: underline dashed #fd7e14; text-underline-offset: 3px; }'
			+ '.dbx-pa-secret-gutter .CodeMirror-linenumber { background: rgba(253, 126, 20, 0.30); }'
			+ '.dbx-pa-secret-gutter-bad .CodeMirror-linenumber { background: rgba(220, 53, 69, 0.35); }';

		var style = document.createElement('style');
		style.type = 'text/css';
		style.textContent = css;
		document.head.appendChild(style);
	}

	function highlightPropertiesLine(text)
	{
		if (window.Prism && window.Prism.languages && window.Prism.languages.properties)
			return window.Prism.highlight(text, window.Prism.languages.properties, 'properties');
		return esc(text);
	}

	function drawVisualDiff(boxEl, leftName, rightName, leftText, rightText, format, contextOpt, jumpToKey)
	{
		if (!boxEl)
			return;

		loadDiffLibs().then(function()
		{
			var lNorm = leftText.replace(/\r\n/g, '\n');
			var rNorm = rightText.replace(/\r\n/g, '\n');

			if (lNorm.trim() === rNorm.trim())
			{
				boxEl.innerHTML = '<div class="p-3 text-success small"><i class="fa fa-check-circle"></i> <b>No differences</b> between <code>'
					+ esc(leftName) + '</code> and <code>' + esc(rightName) + '</code> (ignoring header save timestamps).</div>';
				return;
			}

			var ctxLines = (contextOpt === 'all') ? 100000 : (parseInt(contextOpt, 10) || 3);
			var patch = window.Diff.createTwoFilesPatch(leftName, rightName, lNorm, rNorm, '', '', { context: ctxLines });

			boxEl.innerHTML = window.Diff2Html.html(patch, {
				drawFileList: false,
				outputFormat: (format === 'unified') ? 'line-by-line' : 'side-by-side',
				matching:     'lines',
				diffStyle:    'word',
				colorScheme:  'light'
			});

			// Syntax highlight .properties tokens while preserving diff2html <ins>/<del> marks
			boxEl.querySelectorAll('.d2h-code-line-ctn').forEach(function(ctn)
			{
				Array.prototype.slice.call(ctn.childNodes).forEach(function(n)
				{
					if (n.nodeType === 1)
						n.innerHTML = highlightPropertiesLine(n.textContent);
					else if (n.nodeType === 3)
					{
						var span = document.createElement('span');
						span.innerHTML = highlightPropertiesLine(n.textContent);
						ctn.replaceChild(span, n);
					}
				});
			});

			// Synchronize horizontal scroll in side-by-side mode
			var sides = boxEl.querySelectorAll('.d2h-file-side-diff');
			if (sides.length === 2)
			{
				var syncing = false;
				sides.forEach(function(side, idx)
				{
					side.addEventListener('scroll', function()
					{
						if (syncing) return;
						syncing = true;
						sides[1 - idx].scrollLeft = side.scrollLeft;
						syncing = false;
					});
				});
			}

			// Jump to property key if clicked from Structured Summary
			if (jumpToKey)
			{
				var lines = boxEl.querySelectorAll('.d2h-code-line-ctn');
				for (var i = 0; i < lines.length; i++)
				{
					var t = lines[i].textContent || '';
					if (t.indexOf(jumpToKey) >= 0)
					{
						var row = lines[i].closest('tr') || lines[i];
						row.classList.add('dbx-confupd-highlight-line');
						row.scrollIntoView({ behavior: 'smooth', block: 'center' });
						break;
					}
				}
			}
		}).catch(function(err)
		{
			boxEl.innerHTML = '<div class="p-3 text-danger small">Could not render visual diff: ' + esc(err.message || String(err)) + '</div>';
		});
	}

	function getPref(key, defVal)
	{
		try { return window.localStorage.getItem(key) || defVal; }
		catch (e) { return defVal; }
	}
	function setPref(key, val)
	{
		try { window.localStorage.setItem(key, val); }
		catch (e) {}
	}

	// =====================================================================
	// Plain file editor: conf/SERVER_LIST and bin/start_*.sh|bat (edit + visual diff, no template merge)
	// Shown in a modal by editFile() (the "Config Files" and "DBMS Servers" cards)
	// =====================================================================
	var _liveEditors = [];   // for the dark/light theme switch
	if (window.MutationObserver)
	{
		new MutationObserver(function()
		{
			_liveEditors.forEach(function(ed) { ed.applyTheme(); });
		}).observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
	}

	/**
	 * Edit / visual diff of one plain file, rendered into $host.
	 * opts: files       - [{id}] for the "File" select (null: read with op=list)
	 *       onEditorReady() - the text editor (CodeMirror) was created (again)
	 *       onState(canSave) - there are unsaved changes that can be saved (or not any more): for a Save button outside the editor
	 * After a save the event 'dbxConfFileSaved' (id) is triggered on document.
	 */
	function PlainFileEditor($host, opts)
	{
		injectStyles();
		opts = opts || {};
		var self = this;
		var st = {
			files:       opts.files || null,
			file:        '',          // id: 'conf/SERVER_LIST' | 'bin/start_xxx.sh'
			data:        null,        // op=plainRead answer
			dirty:       false,
			tab:         'edit',      // 'edit' | 'diff'
			compare:     'saved',     // 'saved' | 'template' | 'bak:<location>:<name>'
			bakTexts:    {},          // backup name -> text
			problems:    null,        // validation answer of the last save
			cm:          null,
			cmHeight:    null,        // px when the modal was resized, null = the CSS height
			diffFormat:  getPref(STORAGE_DIFF_FORMAT, 'split'),
			diffContext: getPref(STORAGE_DIFF_CONTEXT, '3'),
			destroyed:   false
		};
		function $e(cls) { return $host.find('.' + cls); }

		function showMsg(html, isError)
		{
			$e('dbx-pfe-msg').html(!html ? '' :
				'<div class="alert ' + (isError ? 'alert-danger' : 'alert-success') + ' alert-dismissible py-1 px-2 mb-2 small">' + html
				+ '<button type="button" class="btn-close py-2" data-bs-dismiss="alert" aria-label="Close"></button></div>');
		}

		function destroyCm()
		{
			if (st.cm)
			{
				try { st.cm.toTextArea(); } catch (e) {}
				st.cm = null;
			}
			st.assist = null;   // it belongs to the editor
		}

		function editorText()
		{
			if (st.cm)
				return st.cm.getValue();
			return st.data ? st.data.text : '';
		}

		function fileOptions()
		{
			var files = st.files || [{ id: st.file }];
			if (st.file && !files.some(function(f) { return f.id === st.file; }))
				files = [{ id: st.file, path: st.data ? st.data.path : null }].concat(files);   // a .conf file opened with Edit: not one of the plain files
			return files.map(function(f)
			{
				return '<option value="' + esc(f.id) + '"' + titleAttr(f.path) + (f.id === st.file ? ' selected' : '') + '>' + esc(f.id) + '</option>';
			}).join('');
		}

		function renderShell()
		{
			$host.html(
				  '<div class="small text-muted mb-2 dbx-pfe-status" style="word-break:break-all;"></div>'
				+ '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
				+   '<label class="small fw-semibold">File:</label>'
				+   '<select class="form-select form-select-sm dbx-pfe-sel dbx-path-sel" style="width:auto; max-width:100%;">' + fileOptions() + '</select>'
				+   '<label class="small fw-semibold ms-1">Compare with:</label>'
				+   '<select class="form-select form-select-sm dbx-pfe-cmp dbx-path-sel" style="width:auto; max-width:100%;"></select>'
				+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-pfe-usebak" style="display:none;" title="Put the text of this backup in the editor (then Save to restore it)"><i class="fa fa-undo"></i> Use this backup in the editor</button>'
				+   '<span class="dbx-pfe-dirty" style="display:none;"><span class="badge text-bg-warning"><i class="fa fa-pencil"></i> Unsaved changes</span></span>'
				+   '<button type="button" class="btn btn-sm btn-outline-warning ms-auto dbx-pfe-encrypt" style="display:none;" disabled title="' + esc(SECRET_PLAIN + ' ' + SECRET_NOTE) + '"><i class="fa fa-lock"></i> Encrypt secrets <span class="badge text-bg-warning dbx-pfe-encrypt-n">0</span></button>'
				+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-pfe-reload" title="Read the file from disk again"><i class="fa fa-refresh"></i> Reload</button>'
				+   '<button type="button" class="btn btn-sm btn-primary dbx-pfe-save"><i class="fa fa-save"></i> Save (keeps a .bak)</button>'
				+ '</div>'
				+ '<div class="dbx-pfe-msg"></div>'
				+ '<div class="dbx-pfe-banners"></div>'
				+ '<div class="dbx-pfe-issues"></div>'
				+ '<div class="dbx-pfe-body"><div class="text-muted small py-3"><i class="fa fa-spinner fa-spin"></i> Loading file...</div></div>'
			);
		}

		function load()
		{
			destroyCm();
			var id = st.file;
			$.ajax({
				url:      API_URL,
				data:     { op: 'plainRead', file: id },
				dataType: 'json',
				cache:    false,
				success: function(res)
				{
					if (st.destroyed || st.file !== id)
						return;
					st.data  = res;
					st.dirty = false;
					renderBody();
				},
				error: function(xhr)
				{
					if (st.destroyed || st.file !== id)
						return;
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					$e('dbx-pfe-body').html('<div class="alert alert-danger small mb-0">' + esc(msg) + '</div>');
				}
			});
		}

		function renderBanners()
		{
			var d = st.data;
			var banners = '';
			if (d && d.secretsMasked)
				banners += '<div class="alert alert-info py-1 px-2 small mb-2"><i class="fa fa-lock"></i> <b>Secrets are masked</b> (<code>DbxTuneCentral.conf.showSecretsToAdmin = false</code>): the file is read only here.</div>';

			$e('dbx-pfe-banners').html(banners);
		}

		// ---- the Issues bar: what the editor marks (attachPropertyAssist) + the problems DbxCentral found at the last Save ----
		var ISSUE_TYPES = {   // the chips, in this order
			badValue:     { label: 'Bad value',         icon: 'fa-times-circle',       danger: true },
			badEncrypted: { label: 'Won\'t decrypt',    icon: 'fa-lock',               danger: true },
			saveError:    { label: 'Save error',        icon: 'fa-times-circle',       danger: true },
			secret:       { label: 'Plain-text secret', icon: 'fa-unlock' },
			unknownKey:   { label: 'Unknown key',       icon: 'fa-question-circle' },
			deprecated:   { label: 'Deprecated key',    icon: 'fa-history' },
			udcName:      { label: 'UDC name',          icon: 'fa-cube' },
			saveWarning:  { label: 'Save warning',      icon: 'fa-exclamation-triangle' }
		};
		st.issueFilter = 'all';   // a type of ISSUE_TYPES, 'all'
		st.issueNav    = [];      // the issues with a line, of the selected chip, sorted by line (Prev / Next)

		function renderIssues()
		{
			var all = st.assist ? st.assist.issues() : [];
			((st.problems && st.problems.problems) || []).forEach(function(p)
			{
				all.push({ line: p.lineNo ? p.lineNo - 1 : -1, type: p.error ? 'saveError' : 'saveWarning', text: p.message });
			});
			all.sort(function(a, b) { return a.line - b.line; });

			var $box = $e('dbx-pfe-issues');
			if (!all.length)
			{
				st.issueNav = [];
				$box.empty();
				return;
			}
			var counts = {};
			all.forEach(function(i) { counts[i.type] = (counts[i.type] || 0) + 1; });
			if (st.issueFilter !== 'all' && !counts[st.issueFilter])
				st.issueFilter = 'all';
			var shown  = all.filter(function(i) { return st.issueFilter === 'all' || i.type === st.issueFilter; });
			st.issueNav = shown.filter(function(i) { return i.line >= 0; });
			var noLine = shown.filter(function(i) { return i.line < 0; });
			var danger = all.some(function(i) { return ISSUE_TYPES[i.type].danger; });

			function chip(type, label, n)
			{
				return '<button type="button" class="btn btn-sm py-0 px-2 dbx-pfe-ifilter ' + (st.issueFilter === type ? 'btn-secondary' : 'btn-outline-secondary') + '" data-type="' + type + '">'
					+ label + ' <span class="badge ' + (st.issueFilter === type ? 'text-bg-light' : 'text-bg-secondary') + '">' + n + '</span></button>';
			}
			var html = '<div class="alert ' + (danger ? 'alert-danger' : 'alert-warning') + ' py-1 px-2 small mb-2">'
				+ '<div class="d-flex flex-wrap align-items-center gap-1">'
				+   '<b class="me-1"><i class="fa fa-exclamation-triangle"></i> Issues: ' + all.length + '</b>'
				+   chip('all', 'All', all.length);
			Object.keys(ISSUE_TYPES).forEach(function(t)
			{
				if (counts[t])
					html += chip(t, '<i class="fa ' + ISSUE_TYPES[t].icon + '"></i> ' + ISSUE_TYPES[t].label, counts[t]);
			});
			html += '<span class="ms-auto d-flex align-items-center gap-1">'
				+     '<button type="button" class="btn btn-sm btn-outline-secondary py-0 dbx-pfe-iprev" title="The previous issue (Shift+F8)"><i class="fa fa-chevron-up"></i> Prev</button>'
				+     '<span class="dbx-pfe-ipos text-nowrap text-center" style="min-width:4.5em;"></span>'
				+     '<button type="button" class="btn btn-sm btn-outline-secondary py-0 dbx-pfe-inext" title="The next issue (F8)">Next <i class="fa fa-chevron-down"></i></button>'
				+   '</span>'
				+ '</div>'
				+ '<div class="dbx-pfe-imsg mt-1" style="white-space:pre-line;"></div>'
				+ noLine.map(function(i) { return '<div class="mt-1"><span class="badge ' + (ISSUE_TYPES[i.type].danger ? 'text-bg-danger' : 'text-bg-warning') + '">' + ISSUE_TYPES[i.type].label + '</span> ' + esc(i.text) + '</div>'; }).join('')
				+ '</div>';
			$box.html(html);
			showIssuePos();
		}

		/** "2 of 5" and the text of the issues on the cursor's line */
		function showIssuePos()
		{
			var nav = st.issueNav, cur = st.cm && st.tab === 'edit' ? st.cm.getCursor().line : -1, first = -1, last = -1;
			for (var i = 0; i < nav.length; i++)
				if (nav[i].line === cur)
				{
					if (first < 0) first = i;
					last = i;
				}
			$e('dbx-pfe-ipos').text(!nav.length ? '0 of 0' : (first < 0 ? '- of ' : (first + 1) + (last > first ? '-' + (last + 1) : '') + ' of ') + nav.length);
			$e('dbx-pfe-imsg').html(first < 0
				? '<span class="opacity-75">' + (nav.length ? 'Prev / Next (Shift+F8 / F8) go to the issues.' : 'No issues of this kind on a line.') + '</span>'
				: nav.slice(first, last + 1).map(function(i)
				{
					return '<b>Line ' + (i.line + 1) + ':</b> <span class="badge ' + (ISSUE_TYPES[i.type].danger ? 'text-bg-danger' : 'text-bg-warning') + '">' + ISSUE_TYPES[i.type].label + '</span> ' + esc(i.text);
				}).join('\n'));
		}

		/** dir 1 = the next issue below the cursor's line, -1 = the one above (both wrap around) */
		function gotoIssue(dir)
		{
			var nav = st.issueNav;
			if (!nav.length || !st.cm)
				return;
			switchTab('edit');
			var cur = st.cm.getCursor().line, target = null, i;
			if (dir > 0)
			{
				for (i = 0; i < nav.length && !target; i++)
					if (nav[i].line > cur) target = nav[i];
				target = target || nav[0];
			}
			else
			{
				for (i = nav.length - 1; i >= 0 && !target; i--)
					if (nav[i].line < cur) target = nav[i];
				target = target || nav[nav.length - 1];
			}
			st.cm.focus();
			st.cm.setCursor({ line: target.line, ch: 0 });
			st.cm.scrollIntoView({ line: target.line, ch: 0 }, st.cm.getScrollInfo().clientHeight / 3);
		}

		function renderCompareOptions()
		{
			var d = st.data;
			var opts2 = '<option value="saved"' + titleAttr(d.path) + '>The saved file (on disk)</option>';
			if (d.templateName)
				opts2 += '<option value="template"' + titleAttr(d.templatePath) + '>Shipped template: ' + esc(d.templateName) + '</option>';
			(d.backups || []).forEach(function(b)
			{
				var val = 'bak:' + (b.location || 'backup') + ':' + b.name;
				opts2 += '<option value="' + esc(val) + '"' + titleAttr(b.path) + '>Backup: ' + esc(b.name) + ' (' + esc(b.lastModified) + ')</option>';
			});
			var $sel = $e('dbx-pfe-cmp');
			$sel.html(opts2);
			if ($sel.find('option[value="' + st.compare.replace(/"/g, '') + '"]').length === 0)
				st.compare = 'saved';
			$sel.val(st.compare);
			$e('dbx-pfe-usebak').toggle(st.compare.indexOf('bak:') === 0 && !d.readOnly);
		}

		function renderBody()
		{
			var d = st.data;
			if (!d)
				return;

			$e('dbx-pfe-status').html('<code>' + esc(d.path) + '</code> &middot; ' + esc(d.lastModified));
			$e('dbx-pfe-save').prop('disabled', !!d.readOnly);
			$e('dbx-pfe-dirty').toggle(st.dirty);
			notifyState();
			renderCompareOptions();
			renderBanners();
			renderIssues();   // the Save problems now, the editor's issues when it has checked the text

			$e('dbx-pfe-body').html(
				  '<ul class="nav nav-tabs nav-tabs-sm mb-2 dbx-pfe-tabs">'
				+   '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (st.tab === 'edit' ? 'active' : '') + '" href="#" data-tab="edit"><i class="fa fa-pencil"></i> Edit</a></li>'
				+   '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (st.tab === 'diff' ? 'active' : '') + '" href="#" data-tab="diff"><i class="fa fa-columns"></i> Visual Diff</a></li>'
				+   (d.kind === 'conf' ? '<li class="nav-item ms-auto dbx-pfe-props-li"' + (st.tab === 'edit' ? '' : ' style="display:none;"') + '>' + '<button type="button" class="btn btn-sm btn-outline-secondary py-0 dbx-pfe-props" title="Search the property dictionary: keys and descriptions, Insert (Ctrl+Shift+Space)"><i class="fa fa-book"></i> Properties</button>' + '</li>' : '')
				+ '</ul>'
				+ '<div class="dbx-pfe-pane-edit" style="' + (st.tab === 'edit' ? '' : 'display:none;') + '"><div class="dbx-confupd-cm-wrap"><textarea class="dbx-pfe-ta"></textarea></div>'
				+   (d.kind === 'conf' ? '<div class="dbx-pfe-keydoc small text-muted border-top pt-1 mt-1" style="min-height:2.6em;"><i>Put the cursor on a line with a key to see what it means.</i> ' + ASSIST_HELP + '</div>' : '')
				+   (d.kind === 'serverlist' ? '<div class="dbx-pfe-keydoc small text-muted border-top pt-1 mt-1" style="min-height:2.6em;">' + SERVERLIST_HELP + '</div>' : '')
				+   (d.kind === 'sh' || d.kind === 'bat' ? '<div class="dbx-pfe-keydoc small text-muted border-top pt-1 mt-1" style="min-height:2.6em;">' + SCRIPT_HELP + '</div>' : '')
				+ '</div>'
				+ '<div class="dbx-pfe-pane-diff" style="' + (st.tab === 'diff' ? '' : 'display:none;') + '"></div>'
			);

			var ta = $e('dbx-pfe-ta')[0];
			ta.value = d.text || '';
			loadCodeMirrorLibs().then(function()
			{
				if (st.destroyed || !document.body.contains(ta))
					return;
				st.cm = window.CodeMirror.fromTextArea(ta, {
					mode:            d.kind === 'serverlist' ? 'dbx-serverlist' : (d.kind === 'conf' ? 'dbx-properties' : 'dbx-script'),
					theme:           isDarkTheme() ? 'material-darker' : 'default',
					lineNumbers:     true,
					styleActiveLine: true,
					indentUnit:      4,
					lineWrapping:    false,
					readOnly:        !!d.readOnly
				});
				if (st.cmHeight)
					st.cm.setSize(null, st.cmHeight);
				if (opts.onEditorReady)
					opts.onEditorReady();
				st.cm.on('change', function()
				{
					st.dirty = st.cm.getValue() !== (st.data ? st.data.text : '');
					$e('dbx-pfe-dirty').toggle(st.dirty);
					notifyState();
				});
				st.cm.addKeyMap({ 'F8': function() { gotoIssue(1); }, 'Shift-F8': function() { gotoIssue(-1); } });
				st.cm.on('cursorActivity', showIssuePos);
				// What the key on the cursor's line means (the property dictionary: Ctrl+Space, hover; the servlet's propDocs until it is loaded)
				if (d.kind === 'conf')
				{
					var assist = st.assist = attachPropertyAssist(st.cm, catalogTool(d.templateName || d.name), { secrets: !d.readOnly });
					assist.setButton($e('dbx-pfe-props'));
					assist.onIssues(renderIssues);
					assist.onSecrets(function(lines)
					{
						var n = lines.filter(function(sl) { return sl.state === 'plain'; }).length;
						$e('dbx-pfe-encrypt').toggle(!d.readOnly).prop('disabled', n === 0);
						$e('dbx-pfe-encrypt-n').text(n).toggleClass('text-bg-warning', n > 0).toggleClass('text-bg-secondary', n === 0);
						window.CodeMirror.signal(st.cm, 'cursorActivity', st.cm);   // the cursor-line help: the secret's state
					});
					st.cm.on('cursorActivity', function()
					{
						var km  = keyLineMatch(st.cm, st.cm.getCursor().line);   // not on a value's continuation line (a SQL)
						var m   = km && /^\s*#?\s*$/.test(km[1]) ? [km[0], km[2]] : null;
						var doc = m && (assist.lookup(m[1]) || (d.propDocs || {})[m[1]]);
						$e('dbx-pfe-keydoc').html(!m
							? '<i>Put the cursor on a line with a key to see what it means.</i> ' + ASSIST_HELP
							: (doc
								? '<code>' + esc(m[1]) + '</code>' + (doc.level === 'ADVANCED' ? ' <span class="badge text-bg-light border">advanced</span>' : '')
									+ (doc.level === 'INTERNAL' ? ' <span class="badge text-bg-warning" title="' + esc(INTERNAL_NOTE) + '">internal</span>' : '') + ': '
									+ '<span style="white-space:pre-line;">' + propDocText(doc.desc || (doc.level === 'INTERNAL' ? 'No description.' : '')) + '</span>'
									+ (doc['default'] !== undefined && !doc.sensitive ? ' &middot; default: <code>' + esc(doc['default']) + '</code>' : '')
									+ (doc.unit ? ' &middot; unit: ' + esc(doc.unit) : '')
									+ (doc.since ? ' &middot; since ' + esc(doc.since) : '')
									+ (doc.restartRequired ? ' &middot; <span class="text-warning-emphasis">read at start (restart needed)</span>' : '')
								: '<code>' + esc(m[1]) + '</code>: <i>no description</i>')
							+ (m ? secretLineHtml(st.cm.getCursor().line) : ''));
					});
				}
				if (d.kind === 'sh' || d.kind === 'bat')
				{
					var scAssist = attachScriptAssist(st.cm, d.name, d.kind === 'bat');
					st.cm.on('cursorActivity', function() { $e('dbx-pfe-keydoc').html(scAssist.cursorHelp() || SCRIPT_HELP); });
				}
				if (d.kind === 'serverlist')
				{
					var slAssist = attachServerListAssist(st.cm);
					st.cm.on('cursorActivity', function()
					{
						var h = slAssist.lineHelp();
						$e('dbx-pfe-keydoc').html(h ? h : SERVERLIST_HELP);
					});
				}
				if (st.tab === 'diff')
					renderDiff();
			});
			if (st.tab === 'diff')
				renderDiff();
		}

		function renderDiff()
		{
			var d = st.data;
			if (!d)
				return;
			$e('dbx-pfe-pane-diff').html(
				  '<div class="d-flex flex-wrap align-items-center gap-2 mb-2 small">'
				+   '<span class="fw-semibold">Context:</span>'
				+   '<div class="btn-group btn-group-sm" role="group">'
				+     '<button type="button" class="btn ' + (st.diffContext === '3'   ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-pfe-ctx" data-ctx="3">3 lines</button>'
				+     '<button type="button" class="btn ' + (st.diffContext === '10'  ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-pfe-ctx" data-ctx="10">10 lines</button>'
				+     '<button type="button" class="btn ' + (st.diffContext === 'all' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-pfe-ctx" data-ctx="all">Full file</button>'
				+   '</div>'
				+   '<div class="btn-group btn-group-sm ms-auto" role="group">'
				+     '<button type="button" class="btn ' + (st.diffFormat === 'split'   ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-pfe-fmt" data-fmt="split">Side by side</button>'
				+     '<button type="button" class="btn ' + (st.diffFormat === 'unified' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-pfe-fmt" data-fmt="unified">Unified</button>'
				+   '</div>'
				+ '</div>'
				+ '<div class="small text-muted mb-1 dbx-pfe-diff-caption"></div>'
				+ '<div class="dbx-confupd-diff dbx-pfe-diff-box"><div class="p-3 text-muted small"><i class="fa fa-spinner fa-spin"></i> Rendering visual diff...</div></div>');

			withCompareText(function(leftName, leftText)
			{
				var leftPath = st.compare === 'template' ? d.templatePath
					: (st.compare.indexOf('bak:') === 0 ? ((d.backups || []).filter(function(b) { return st.compare === 'bak:' + (b.location || 'backup') + ':' + b.name; })[0] || {}).path : d.path);
				$e('dbx-pfe-diff-caption').html('Left: <code' + titleAttr(leftPath) + '>' + esc(leftName) + '</code> &middot; Right: the editor <code' + titleAttr(d.path) + '>' + esc(d.name) + '</code>' + (st.dirty ? ' (with your unsaved changes)' : ''));
				drawVisualDiff($e('dbx-pfe-diff-box')[0], leftName, d.name + ' (editor)', leftText, editorText(), st.diffFormat, st.diffContext, null);
			});
		}

		/** callback(name, text) of what the editor is compared with */
		function withCompareText(callback)
		{
			var d = st.data;
			var cmp = st.compare;
			if (cmp === 'template')
				return callback(d.templateName, d.templateText || '');
			if (cmp.indexOf('bak:') !== 0)
				return callback(d.name + ' (saved)', d.text || '');

			var rest     = cmp.substring(4);
			var location = rest.substring(0, rest.indexOf(':'));
			var bakName  = rest.substring(rest.indexOf(':') + 1);
			if (st.bakTexts[bakName] !== undefined)
				return callback(bakName, st.bakTexts[bakName]);

			$.ajax({
				url:      API_URL,
				data:     { op: 'plainBackup', file: st.file, backup: bakName, location: location },
				dataType: 'json',
				cache:    false,
				success: function(res)
				{
					st.bakTexts[bakName] = res.backupText || '';
					callback(bakName, st.bakTexts[bakName]);
				},
				error: function(xhr)
				{
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					$e('dbx-pfe-diff-box').html('<div class="p-3 text-danger small">' + esc(msg) + '</div>');
				}
			});
		}

		function notifyState()
		{
			if (opts.onState)
				opts.onState(!!(st.data && !st.data.readOnly && st.dirty && !st.saving));
		}

		/** The cursor-line help's part about a secret on line ln: plain text (with 'Encrypt this value'), encrypted, or encrypted for another key */
		function secretLineHtml(ln)
		{
			var sl = st.assist && st.assist.secretAt(ln);
			if (!sl)
				return '';
			if (sl.state === 'plain')
				return ' &middot; <span class="text-warning-emphasis" title="' + esc(SECRET_PLAIN + ' ' + SECRET_NOTE) + '"><i class="fa fa-unlock"></i> secret in plain text</span>'
					+ ' <a href="#" class="dbx-pfe-encrypt-line" data-line="' + sl.line + '"><i class="fa fa-lock"></i> Encrypt this value</a>';
			if (sl.state === 'encrypted')
				return ' &middot; <span title="' + esc(SECRET_NOTE) + '"><i class="fa fa-lock"></i> encrypted</span>';
			if (sl.state === 'badEncrypted')
				return ' &middot; <span class="text-danger"><i class="fa fa-lock"></i> ' + esc(sl.reason) + '</span>';
			return ' &middot; <span class="text-muted" title="' + esc(sl.reason || '') + '"><i class="fa fa-unlock"></i> secret, not encrypted: ' + esc(sl.reason || '') + '</span>';
		}

		function save()
		{
			var d = st.data;
			if (!d || d.readOnly)
				return;
			if (!st.dirty && !confirm("No changes in '" + d.name + "'. Save it anyway?"))
				return;
			if (d.kind === 'conf' && !confirmValueProblems(st.assist))
				return;
			if (d.kind !== 'conf' || !st.assist)
				return doSave(false);

			// Secrets in plain text: "Encrypt them and save" / "Save as is" / Cancel
			st.assist.fetchSecrets(function(lines)
			{
				var plain = (lines || []).filter(function(sl) { return sl.state === 'plain'; });
				if (!plain.length)
					return doSave(false);
				smallDialog({
					title:   '<i class="fa fa-unlock"></i> ' + plain.length + ' secret value' + (plain.length > 1 ? 's' : '') + ' in plain text',
					body:    '<div class="small mb-1">These passwords, API keys or tokens are in plain text in <code>' + esc(d.name) + '</code>:</div>'
						+    '<ul class="small mb-2 ps-3">' + plain.slice(0, 10).map(function(sl) { return '<li>line ' + (sl.line + 1) + ': <code>' + esc(sl.key) + '</code></li>'; }).join('')
						+      (plain.length > 10 ? '<li>...and ' + (plain.length - 10) + ' more</li>' : '') + '</ul>'
						+    '<div class="small">Encrypted, a value is written as <code>encrypted:...</code> (DbxTune decrypts it when it reads the file).</div>'
						+    '<div class="small text-muted mt-1">' + esc(SECRET_NOTE) + '</div>',
					buttons: [{ id: 'enc', label: '<i class="fa fa-lock"></i> Encrypt them and save', cls: 'btn-primary' }, { id: 'plain', label: 'Save as is', cls: 'btn-outline-secondary' }, { id: null, label: 'Cancel', cls: 'btn-secondary' }]
				}, function(id)
				{
					if (id)
						doSave(id === 'enc');
				});
			});
		}

		/** encryptSecrets: DbxCentral encrypts the plain text secrets before it writes the file */
		function doSave(encryptSecrets)
		{
			var d = st.data;
			$e('dbx-pfe-save').prop('disabled', true);
			st.saving = true;
			notifyState();
			var savedId = st.file;
			$.ajax({
				url:         API_URL + '?op=plainWrite',
				method:      'POST',
				contentType: 'application/json',
				data:        JSON.stringify({ file: savedId, content: editorText(), expectedLastModifiedMs: d.lastModifiedMs, encryptSecrets: !!encryptSecrets }),
				dataType:    'json',
				success: function(res)
				{
					st.saving = false;
					self.savedCount++;
					showMsg('<b>' + esc(res.message || 'Saved.') + '</b>', false);
					st.problems = (res.problems && res.problems.length > 0) ? res : null;
					if (!st.destroyed && st.file === savedId)
						load();
					// The "DBMS Servers" and "Config Files" cards show these files: tell them
					$(document).trigger('dbxConfFileSaved', [savedId]);
				},
				error: function(xhr)
				{
					$e('dbx-pfe-save').prop('disabled', false);
					st.saving = false;
					notifyState();
					var r = xhr.responseJSON || {};
					st.problems = (r.problems && r.problems.length > 0) ? r : null;
					renderIssues();
					showMsg('Save failed: ' + esc(r.message || ('HTTP ' + xhr.status)), true);
				}
			});
		}

		function switchTab(tab)
		{
			st.tab = tab;
			$e('dbx-pfe-tabs').find('.nav-link').removeClass('active');
			$e('dbx-pfe-tabs').find('[data-tab="' + tab + '"]').addClass('active');
			$e('dbx-pfe-pane-edit').toggle(tab === 'edit');
			$e('dbx-pfe-pane-diff').toggle(tab === 'diff');
			$e('dbx-pfe-props-li').toggle(tab === 'edit');
			if (tab === 'diff')
				renderDiff();
			else if (st.cm)
				st.cm.refresh();
			showIssuePos();
		}

		// ---- events (namespaced, removed by destroy())
		$host.on('change.pfe', '.dbx-pfe-sel', function()
		{
			if (!self.open($(this).val(), null))
				$(this).val(st.file);
		});
		$host.on('change.pfe', '.dbx-pfe-cmp', function()
		{
			st.compare = $(this).val() || 'saved';
			$e('dbx-pfe-usebak').toggle(st.compare.indexOf('bak:') === 0 && !(st.data && st.data.readOnly));
			switchTab('diff');
		});
		$host.on('click.pfe', '.dbx-pfe-tabs .nav-link', function(e)
		{
			e.preventDefault();
			switchTab($(this).attr('data-tab'));
		});
		$host.on('click.pfe', '.dbx-pfe-ctx', function()
		{
			st.diffContext = $(this).attr('data-ctx');
			setPref(STORAGE_DIFF_CONTEXT, st.diffContext);
			renderDiff();
		});
		$host.on('click.pfe', '.dbx-pfe-fmt', function()
		{
			st.diffFormat = $(this).attr('data-fmt');
			setPref(STORAGE_DIFF_FORMAT, st.diffFormat);
			renderDiff();
		});
		$host.on('click.pfe', '.dbx-pfe-usebak', function()
		{
			withCompareText(function(name, text)
			{
				if (!st.cm)
					return;
				if (st.dirty && !confirm('Replace your unsaved changes with the text of ' + name + '?'))
					return;
				st.cm.setValue(text);
				showMsg('The text of <code>' + esc(name) + '</code> is in the editor: press <b>Save</b> to restore it.', false);
			});
		});
		$host.on('click.pfe', '.dbx-pfe-reload', function()
		{
			if (!self.confirmDiscard()) return;
			st.problems = null;
			load();
		});
		$host.on('click.pfe', '.dbx-pfe-save', function() { save(); });
		function encryptDone(n, err)
		{
			if (err)
				showMsg('Not encrypted: ' + esc(err), true);
			else
				showMsg(n + ' secret value' + (n === 1 ? '' : 's') + ' encrypted in the editor: press <b>Save</b> to write ' + (n === 1 ? 'it' : 'them') + ' to the file.', false);
		}
		$host.on('click.pfe', '.dbx-pfe-encrypt', function()
		{
			if (st.assist && st.data && !st.data.readOnly)
				st.assist.encryptSecrets(null, encryptDone);
		});
		$host.on('click.pfe', '.dbx-pfe-encrypt-line', function(e)
		{
			e.preventDefault();
			var line = parseInt($(this).attr('data-line'), 10);
			if (st.assist && st.data && !st.data.readOnly && !isNaN(line))
				st.assist.encryptSecrets([line], encryptDone);
		});
		$host.on('click.pfe', '.dbx-pfe-inext', function() { gotoIssue(1); });
		$host.on('click.pfe', '.dbx-pfe-iprev', function() { gotoIssue(-1); });
		$host.on('click.pfe', '.dbx-pfe-ifilter', function()
		{
			st.issueFilter = $(this).attr('data-type');
			renderIssues();
		});

		// ---- public
		this.savedCount = 0;

		/** Open a file (asks first when there are unsaved changes). compare: null | 'saved' | 'template' | 'bak:...'. false = not opened */
		this.open = function(id, compare)
		{
			if (st.file && !self.confirmDiscard())
				return false;
			st.file     = id;
			st.data     = null;
			st.dirty    = false;
			st.tab      = compare ? 'diff' : 'edit';
			st.compare  = compare || 'saved';
			st.bakTexts = {};
			st.problems = null;
			destroyCm();
			renderShell();
			load();
			notifyState();
			return true;
		};
		this.save         = function() { save(); };
		this.isDirty      = function() { return st.dirty; };
		this.confirmDiscard = function()
		{
			return !st.dirty || confirm("Discard your unsaved changes to '" + st.file + "'?");
		};
		this.setFiles = function(files)
		{
			st.files = files;
			$e('dbx-pfe-sel').html(fileOptions());
		};
		this.refresh    = function() { if (st.cm) st.cm.refresh(); };
		/** Height of the text editor in px (the modal was resized), null = back to the CSS height */
		this.setEditorHeight = function(px)
		{
			st.cmHeight = px;
			if ( ! st.cm )
				return;
			if (px)
				st.cm.setSize(null, px);
			else
			{
				st.cm.getWrapperElement().style.height = '';
				st.cm.refresh();
			}
		};
		this.applyTheme = function() { if (st.cm) st.cm.setOption('theme', isDarkTheme() ? 'material-darker' : 'default'); };
		this.destroy = function()
		{
			st.destroyed = true;
			destroyCm();
			$host.off('.pfe').empty();
			_liveEditors = _liveEditors.filter(function(ed) { return ed !== self; });
		};

		_liveEditors.push(this);

		if (!st.files)
		{
			$.ajax({ url: API_URL, data: { op: 'list', refresh: 'false' }, dataType: 'json', cache: false })
				.done(function(data) { if (!st.destroyed) self.setFiles(data.plainFiles || []); });
		}
	}

	/**
	 * The frame of a big modal, like the dialogs on graph.html: a full screen toggle (a '.dbx-modal-max' button in the header),
	 * movable (drag the header) and resizable (drag an edge or a corner); full screen and the size are remembered
	 * in the prefs prefKey + 'Fullscreen' / prefKey + 'Size' ('width,height').
	 * fit(resized): the size changed - fit the content to the dialog (resized = false: back to the normal CSS sizes)
	 */
	function modalFrame($m, prefKey, fit)
	{
		var $dlg     = $m.find('.modal-dialog');
		var $content = $m.find('.modal-content');
		var $max     = $m.find('.dbx-modal-max');

		function isFull() { return $dlg.hasClass('modal-fullscreen'); }
		function doFit()  { fit( ! isFull() && !! $content[0].style.height ); }

		function showMaxState()
		{
			$max.attr('title', isFull() ? 'Normal size' : 'Full screen').find('i').attr('class', 'fa ' + (isFull() ? 'fa-compress' : 'fa-expand'));
		}
		function setMovable(on)
		{
			if ( ! $.fn.draggable || ! $.fn.resizable )
				return;
			if ( ! $dlg.hasClass('ui-draggable') )
			{
				$dlg.draggable({ handle: '.modal-header', cancel: 'button', containment: 'window' });
				$content.resizable({
					handles:    'n, e, s, w, ne, nw, se, sw',
					alsoResize: $dlg,
					minWidth:   500,
					minHeight:  350,
					// keep the left edge where it is (the dialog is centered by margin:auto)
					start:      function() { $dlg.css({ maxWidth: 'none', marginLeft: $dlg[0].offsetLeft - (parseFloat($dlg.css('left')) || 0), marginRight: 0 }); },
					resize:     doFit,
					stop:       function() { doFit(); setPref(prefKey + 'Size', Math.round($content.outerWidth()) + ',' + Math.round($content.outerHeight())); }
				});
			}
			$dlg.draggable(on ? 'enable' : 'disable');
			$content.resizable(on ? 'enable' : 'disable');
			$m.find('.modal-header').css('cursor', on ? 'move' : '');
		}
		function resetGeometry()
		{
			$dlg.css({ left: '', top: '', width: '', height: '', maxWidth: '', marginLeft: '', marginRight: '' });
			$content.css({ left: '', top: '', width: '', height: '' });
		}
		function applySavedSize()
		{
			var sz = getPref(prefKey + 'Size', '').split(',');
			var w = parseInt(sz[0], 10), h = parseInt(sz[1], 10);
			if ( ! (w > 0 && h > 0) )
				return;
			w = Math.min(w, window.innerWidth  - 20);
			h = Math.min(h, window.innerHeight - 40);
			$dlg.css({ maxWidth: 'none', width: w });
			$content.css({ width: w, height: h });
		}

		$dlg.toggleClass('modal-fullscreen', getPref(prefKey + 'Fullscreen', 'false') === 'true');
		showMaxState();
		$m.find('.modal-header').attr('title', 'Drag to move, drag an edge or a corner of the dialog to resize');

		$max.on('click', function()
		{
			$dlg.toggleClass('modal-fullscreen');
			setPref(prefKey + 'Fullscreen', isFull() ? 'true' : 'false');
			showMaxState();
			resetGeometry();
			setMovable( ! isFull() );
			if ( ! isFull() )
				applySavedSize();
			doFit();
		});
		// each time it is opened: at its normal place, with the remembered size
		$m.on('show.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			resetGeometry();
			if ( ! isFull() )
				applySavedSize();
		});
		$m.on('shown.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			setMovable( ! isFull() );
			doFit();
		});
		return { fit: doFit };
	}

	/** The header of a modalFrame(): title, full screen button, close button */
	function modalFrameHeader(titleHtml)
	{
		return '<div class="modal-header py-2">'
			+     '<h6 class="modal-title">' + titleHtml + '</h6>'
			+     '<button type="button" class="btn btn-sm btn-outline-secondary ms-auto me-2 dbx-modal-max"><i class="fa fa-expand"></i></button>'
			+     '<button type="button" class="btn-close m-0" data-bs-dismiss="modal" aria-label="Close"></button>'
			+   '</div>';
	}

	/**
	 * A small question dialog over the editor: movable (drag the header) and resizable (drag an edge or a corner, the body scrolls).
	 * opts: title (html), body (html), buttons [{ id, label (html), cls }] (id null = just close), focus (a selector), onShown($m)
	 * done(id, $m): the clicked button's id, null = closed; called while the dialog is still there (read its inputs), then it is closed
	 */
	function smallDialog(opts, done)
	{
		var $m = $(
			  '<div class="modal fade" tabindex="-1" data-bs-backdrop="static" aria-label="Question">'
			+ '<div class="modal-dialog modal-dialog-centered" style="max-width:560px;"><div class="modal-content">'
			+   '<div class="modal-header py-2"><h6 class="modal-title">' + opts.title + '</h6><button type="button" class="btn-close" data-bs-dismiss="modal" aria-label="Close"></button></div>'
			+   '<div class="modal-body py-2" style="overflow:auto; min-height:0;">' + opts.body + '</div>'
			+   '<div class="modal-footer py-1">' + opts.buttons.map(function(b)
				{
					return '<button type="button" class="btn btn-sm ' + (b.cls || 'btn-secondary') + '" data-dbx-btn="' + esc(b.id === null ? '' : b.id) + '">' + b.label + '</button>';
				}).join('') + '</div>'
			+ '</div></div></div>').appendTo(document.body);
		stackOnTop($m);
		var answered = false;
		$m.on('click', '[data-dbx-btn]', function()
		{
			answered = true;
			done($(this).attr('data-dbx-btn') || null, $m);
			bootstrap.Modal.getInstance($m[0]).hide();
		});
		$m.on('shown.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			var $dlg = $m.find('.modal-dialog');
			if ($.fn.draggable && $.fn.resizable)   // jQuery UI: loaded on admin.html, as for the other dialogs here
			{
				$dlg.draggable({ handle: '.modal-header', cancel: 'button', containment: 'window' });
				$m.find('.modal-header').css('cursor', 'move').attr('title', 'Drag to move, drag an edge or a corner of the dialog to resize');
				$m.find('.modal-content').resizable({
					handles:    'n, e, s, w, ne, nw, se, sw',
					alsoResize: $dlg,
					minWidth:   360,
					minHeight:  180,
					start:      function() { $dlg.css({ maxWidth: 'none', marginLeft: $dlg[0].offsetLeft - (parseFloat($dlg.css('left')) || 0), marginRight: 0 }); }
				});
			}
			if (opts.onShown)
				opts.onShown($m);
			$m.find(opts.focus || '.modal-footer .btn').first().trigger('focus');
		});
		$m.on('hidden.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			if (!answered)
				done(null, $m);
			$m.remove();
		});
		new bootstrap.Modal($m[0]).show();
	}

	/**
	 * A modal opened over another one (e.g. from the Config file dialog): Bootstrap gives every modal and backdrop
	 * the same z-index, so put this one and its backdrop above the open ones; the one below keeps its scroll lock after.
	 */
	function stackOnTop($m)
	{
		var level = 0;
		$m.on('show.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			level = $('.modal.show').not($m).length;
			if (level > 0)
				$m.css('z-index', 1055 + 10 * level);
		});
		$m.on('shown.bs.modal', function(e)
		{
			if (e.target === $m[0] && level > 0)
				$('.modal-backdrop').last().css('z-index', 1050 + 10 * level);
		});
		$m.on('hidden.bs.modal', function(e)
		{
			if (e.target === $m[0] && $('.modal.show').not($m).length > 0)
				$(document.body).addClass('modal-open');
		});
	}

	/**
	 * Show a file read only in its own modal (over the Config file dialog): the full path in the title, line numbers.
	 * text: the file's text as the server sent it (secrets masked when they are hidden)
	 */
	function viewFile(path, name, text)
	{
		var $m = $(
			  '<div class="modal fade dbx-view-modal" tabindex="-1" aria-label="View file">'
			+ '<div class="modal-dialog modal-xl modal-dialog-scrollable dbx-pfe-dialog"><div class="modal-content">'
			+   modalFrameHeader('<i class="fa fa-eye"></i> <code' + titleAttr(path) + '>' + esc(path || name) + '</code> <span class="small text-muted">(read only)</span>')
			+   '<div class="modal-body py-2"><div class="dbx-confupd-cm-wrap"><textarea class="dbx-view-ta"></textarea></div></div>'
			+   '<div class="modal-footer py-1"><button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Close</button></div>'
			+ '</div></div></div>').appendTo(document.body);

		stackOnTop($m);
		var cm = null;
		var ta = $m.find('.dbx-view-ta')[0];
		ta.value = text || '';

		var frame = modalFrame($m, 'dbxConfUpdate.viewer', function(resized)
		{
			if ( ! cm )
				return;
			var $body = $m.find('.modal-body');
			var $cmEl = $m.find('.CodeMirror');
			if (resized)
				cm.setSize(null, Math.max(150, Math.floor($body.innerHeight() - ($cmEl.offset().top - $body.offset().top) - 12)));
			else
				cm.setSize(null, '');
			cm.refresh();
		});

		$m.on('shown.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			loadCodeMirrorLibs().then(function()
			{
				if ( ! document.body.contains(ta) )
					return;
				cm = window.CodeMirror.fromTextArea(ta, {
					mode:        'dbx-properties',
					theme:       isDarkTheme() ? 'material-darker' : 'default',
					lineNumbers: true,
					readOnly:    true
				});
				frame.fit();
			});
		});
		$m.on('hidden.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			if (cm) { try { cm.toTextArea(); } catch (ex) {} }
			$m.remove();
		});
		new bootstrap.Modal($m[0]).show();
	}

	/**
	 * Edit conf/SERVER_LIST, a bin/start_*.sh|bat or a conf/<name>.conf (as it is) in a modal (Edit + Visual Diff, Save keeps a .bak).
	 * Used by the "DBMS Servers" card (dbxServerAdmin.js) and the "Config Files" card, so you stay where you are.
	 * opts: compare   - null | 'saved' | 'template' (open the Visual Diff against it)
	 *       onClose(savedCount) - called when the modal is gone
	 * After a save the event 'dbxConfFileSaved' (id) is triggered on document.
	 */
	function editFile(id, opts)
	{
		opts = opts || {};
		var $m = $(
			  '<div class="modal fade" tabindex="-1" data-bs-backdrop="static" aria-label="Edit file">'
			+ '<div class="modal-dialog modal-xl modal-dialog-scrollable dbx-pfe-dialog"><div class="modal-content">'
			+   modalFrameHeader('<i class="fa fa-pencil"></i> Edit file')
			+   '<div class="modal-body py-2 dbx-pfe-host"></div>'
			+   '<div class="modal-footer py-1">'
			+     '<button type="button" class="btn btn-sm btn-primary dbx-pfe-footer-save" disabled title="Enabled when you have unsaved changes"><i class="fa fa-save"></i> Save (keeps a .bak)</button>'
			+     '<button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Close</button>'
			+   '</div>'
			+ '</div></div></div>').appendTo(document.body);

		stackOnTop($m);
		var frame = null;
		var ed    = new PlainFileEditor($m.find('.dbx-pfe-host'), {
			files:         null,
			onEditorReady: function() { if (frame) frame.fit(); },
			onState:       function(canSave) { $m.find('.dbx-pfe-footer-save').prop('disabled', ! canSave); }   // the Save button next to Close
		});
		$m.on('click', '.dbx-pfe-footer-save', function() { ed.save(); });
		ed.open(id, opts.compare || null);

		// a resized dialog: the text editor fills it
		frame = modalFrame($m, 'dbxConfUpdate.editor', function(resized)
		{
			var $cm   = $m.find('.CodeMirror');
			var $body = $m.find('.modal-body');
			if ( ! resized )
				ed.setEditorHeight(null);
			else if ($cm.length > 0 && $cm.is(':visible'))
			{
				var above = $cm.offset().top - $body.offset().top + $body.scrollTop();
				ed.setEditorHeight(Math.max(150, Math.floor($body.innerHeight() - above - 12)));
			}
			ed.refresh();
		});
		$m.on('click', '.dbx-pfe-tabs .nav-link', function() { setTimeout(frame.fit, 0); });

		$m.on('hide.bs.modal', function(e)
		{
			if (e.target === $m[0] && !ed.confirmDiscard())
				e.preventDefault();
		});
		$m.on('hidden.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			var cnt = ed.savedCount;
			ed.destroy();
			$m.remove();
			if (opts.onClose)
				opts.onClose(cnt);
		});
		new bootstrap.Modal($m[0]).show();
	}

	function init(containerId)
	{
		injectStyles();

		var $root = $('#' + containerId);
		if ($root.length === 0)
			return;

		var state = {
			confDir:        '',
			templateDir:    '',
			showSecrets:    true,
			files:          [],
			templates:      [],
			// Workspace state
			wsOpen:         false,
			mode:           'upgrade',   // 'upgrade' | 'create' | 'backup'
			currentFile:    '',
			templateFile:   '',
			outputFile:     '',
			keepCmPersist:  false,
			resetCmPersist: false,
			createBackup:   true,
			forceOverwrite: false,
			// Preview data from server
			preview:        null,
			// Backup view state
			backupFile:     '',
			backupLocation: 'backup',
			backupData:     null,
			// Active UI view inside workspace
			activeTab:      'props',     // 'props' | 'diff' | 'merged' | 'summary'
			diffSource:     'cur-mrg',   // 'cur-mrg' | 'tpl-mrg' | 'bak-cur'
			diffFormat:     getSavedPref(STORAGE_DIFF_FORMAT, 'split'),
			diffContext:    getSavedPref(STORAGE_DIFF_CONTEXT, '3'),
			// Optional inline CodeMirror editing
			editEnabled:    false,       // the CodeMirror editor is shown in the "Result text" tab
			manualEdited:   false,       // the result differs from the server's merge (resultText !== null)
			resultText:     null,        // the result (null = the server's merge as it is)
			undo:           [],          // earlier result texts (copy arrows, property choices)
			diffBlocks:     null,        // the changes of the side-by-side diff (for the copy arrows)
			curBlock:       -1,
			propAll:        false,       // Properties: all keys, not only the differing ones
			propFilter:     '',
			cmInstance:     null,
			// Plain files (conf/SERVER_LIST, bin/start_*.sh|bat): edited in the editFile() modal
			plainFiles:     []
		};

		function getSavedPref(key, defVal)
		{
			try { return window.localStorage.getItem(key) || defVal; }
			catch (e) { return defVal; }
		}
		function setSavedPref(key, val)
		{
			try { window.localStorage.setItem(key, val); }
			catch (e) {}
		}

		// Render top-level skeleton
		$root.html(
			  '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
			+   '<button type="button" class="btn btn-sm btn-primary dbx-cu-refresh"><i class="fa fa-refresh"></i> Refresh</button>'
			+   '<button type="button" class="btn btn-sm btn-success dbx-cu-new"><i class="fa fa-plus"></i> Create New Config File...</button>'
			+   '<button type="button" class="btn btn-sm btn-warning dbx-cu-upgrade-all" style="display:none;"><i class="fa fa-arrow-circle-up"></i> <span class="dbx-cu-upgrade-all-lbl">Upgrade All Outdated</span></button>'
			+   '<input type="text" class="form-control form-control-sm dbx-cu-filter" style="width:240px;" placeholder="Filter config files...">'
			+   '<span class="ms-auto small dbx-cu-badges"></span>'
			+ '</div>'
			+ '<div class="small text-muted mb-2 dbx-cu-dirs"></div>'
			+ '<div class="mb-2 dbx-cu-top-msg"></div>'
			+ '<div style="width:100%; overflow-x:auto;">'
			+   '<table class="table table-sm table-bordered table-hover align-middle mb-0 dbx-cu-table" style="width:100%; white-space:nowrap; display:none;">'
			+     '<thead class="table-light"><tr>'
			+       '<th title="Edit the file as it is, compare/upgrade it with its release template, use it as the base for a new file, or restore a backup">Actions</th>'
			+       '<th title="The config file in ~/.dbxtune/dbxc/conf (click: open the formatted viewer in a new tab)">Config File</th>'
			+       '<th title="The template shipped with this release that the file is compared with (by DBMS type and tier)">Matched Release Template</th>'
			+       '<th title="The template level of the file (for example SMALL / MEDIUM / LARGE): how many Counter Models are stored">Tier</th>'
			+       '<th title="UP TO DATE = has everything in the template; NEEDS UPDATE = the template has new sections or properties; NO AUTO-TEMPLATE = no matching template">Status</th>'
			+       '<th title="What an upgrade would do: your custom values (kept), new sections / Counter Models, new active and commented properties, and warnings (hover a warning count to see them)">Summary</th>'
			+       '<th class="text-end" title="File size">Size</th>'
			+       '<th title="When the file was last changed">Last Modified</th>'
			+     '</tr></thead>'
			+     '<tbody class="dbx-cu-tbody"></tbody>'
			+   '</table>'
			+ '</div>'
			+ '<div class="dbx-cu-plain mt-3"></div>'
		);

		// The workspace (Upgrade / Create / Backups) opens in a modal: on <body> (a folded card can not hide it),
		// the click handlers and lookups below work on the card AND the modal ($ev)
		var $wsModal = $(
			  '<div class="modal fade dbx-cu-modal" tabindex="-1" data-bs-backdrop="static" aria-label="Config file">'
			+ '<div class="modal-dialog modal-xl modal-dialog-scrollable dbx-cu-dialog"><div class="modal-content">'
			+   modalFrameHeader('<i class="fa fa-cog"></i> Config file')
			+   '<div class="modal-body py-2"><div class="dbx-cu-ws"></div></div>'
			+   '<div class="modal-footer py-1">'
			+     '<button type="button" class="btn btn-sm btn-primary dbx-cu-btn-apply dbx-cu-footer-apply" disabled><i class="fa fa-save"></i> <span class="dbx-cu-btn-apply-lbl">Apply Upgrade</span></button>'
			+     '<button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Close</button>'
			+   '</div>'
			+ '</div></div></div>').appendTo(document.body);
		var wsModal = new bootstrap.Modal($wsModal[0]);
		var $ev     = $root.add($wsModal);

		function $el(cls) { return $ev.find('.' + cls); }

		// a resized dialog: the diff / text / editor fill it (a CSS variable, the panes are rendered again and again)
		var wsFrame = modalFrame($wsModal, 'dbxConfUpdate.confWs', function(resized)
		{
			if ( ! resized )
				$wsModal.removeClass('dbx-cu-resized');
			else
			{
				var $body = $wsModal.find('.modal-body');
				var $pane = $wsModal.find('.dbx-confupd-diff, .dbx-confupd-raw-pre, .dbx-confupd-cm-wrap .CodeMirror').filter(':visible').first();
				if ($pane.length > 0)
				{
					var above = $pane.offset().top - $body.offset().top + $body.scrollTop();
					$wsModal[0].style.setProperty('--dbx-cu-fill', Math.max(150, Math.floor($body.innerHeight() - above - 14)) + 'px');
					$wsModal.addClass('dbx-cu-resized');
				}
			}
			if (state.cmInstance)
				state.cmInstance.refresh();
		});
		$wsModal.on('click', '.nav-link, .dbx-cu-mode-btn', function() { setTimeout(wsFrame.fit, 50); });
		$wsModal.on('hide.bs.modal', function(e)
		{
			if (e.target === $wsModal[0] && state.wsOpen && ! guardUnsavedManualEdits())
				e.preventDefault();
		});
		$wsModal.on('hidden.bs.modal', function(e)
		{
			if (e.target !== $wsModal[0]) return;
			state.wsOpen       = false;
			state.editEnabled  = false;
			state.manualEdited = false;
			state.resultText   = null;
			state.undo         = [];
			destroyCodeMirror();
			$el('dbx-cu-ws').empty();
			renderFileTable();
		});

		function showTopMsg(html, isError)
		{
			if (!html)
			{
				$el('dbx-cu-top-msg').empty();
				return;
			}
			var alertCls = isError ? 'alert-danger' : 'alert-success';
			$el('dbx-cu-top-msg').html(
				'<div class="alert ' + alertCls + ' alert-dismissible py-1 px-2 mb-0 small">'
				+ html
				+ '<button type="button" class="btn-close py-2" data-bs-dismiss="alert" aria-label="Close"></button>'
				+ '</div>');
		}

		// Observe dark/light theme switches for CodeMirror
		if (window.MutationObserver)
		{
			var themeObs = new MutationObserver(function()
			{
				if (state.cmInstance)
					state.cmInstance.setOption('theme', isDarkTheme() ? 'material-darker' : 'default');
			});
			themeObs.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
		}

		// -----------------------------------------------------------------
		// Load & render overview list
		// -----------------------------------------------------------------
		function loadList(forceRefresh, onDone)
		{
			$el('dbx-cu-refresh').prop('disabled', true);
			$.ajax({
				url:      API_URL,
				data:     { op: 'list', refresh: forceRefresh ? 'true' : 'false' },
				dataType: 'json',
				cache:    false,
				success: function(data)
				{
					$el('dbx-cu-refresh').prop('disabled', false);
					state.confDir     = data.confDir || '';
					state.templateDir = data.templateDir || '';
					state.showSecrets = data.showSecrets !== false;
					state.files       = data.files || [];
					state.templates   = data.templates || [];
					state.plainFiles  = data.plainFiles || [];

					$el('dbx-cu-dirs').html(
						'Live conf dir: <code>' + esc(state.confDir) + '</code> &middot; '
						+ 'Release templates: <code>' + esc(state.templateDir) + '</code>');

					renderFileTable();
					renderPlainTable();
					if (onDone) onDone();
				},
				error: function(xhr)
				{
					$el('dbx-cu-refresh').prop('disabled', false);
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					showTopMsg('Could not load config files: ' + esc(msg), true);
				}
			});
		}

		function renderFileTable()
		{
			var filterStr = ($el('dbx-cu-filter').val() || '').trim().toLowerCase();
			var outdatedCnt = 0;
			var upToDateCnt = 0;
			var skippedCnt  = 0;

			state.files.forEach(function(f)
			{
				if (f.status === 'NEEDS_UPDATE') outdatedCnt++;
				else if (f.status === 'UP_TO_DATE') upToDateCnt++;
				else skippedCnt++;
			});

			$el('dbx-cu-badges').html(
				  '<span class="badge text-bg-secondary me-1">' + state.files.length + ' files</span>'
				+ (outdatedCnt > 0 ? '<span class="badge text-bg-warning me-1">' + outdatedCnt + ' needs update</span>' : '')
				+ '<span class="badge text-bg-success me-1">' + upToDateCnt + ' up to date</span>'
				+ (skippedCnt > 0 ? '<span class="badge text-bg-secondary">' + skippedCnt + ' custom/unmatched</span>' : '')
			);

			if (outdatedCnt > 0)
			{
				$el('dbx-cu-upgrade-all-lbl').text('Upgrade All Outdated (' + outdatedCnt + ')');
				$el('dbx-cu-upgrade-all').show();
			}
			else
			{
				$el('dbx-cu-upgrade-all').hide();
			}

			var rowsHtml = '';
			state.files.forEach(function(f)
			{
				var hay = (f.name + ' ' + (f.matchedTemplate || '') + ' ' + (f.status || '') + ' ' + (f.currentTier || '')).toLowerCase();
				if (filterStr && hay.indexOf(filterStr) < 0)
					return;

				var statusBadge;
				if (f.status === 'NEEDS_UPDATE')
					statusBadge = '<span class="badge text-bg-warning">NEEDS UPDATE</span>';
				else if (f.status === 'UP_TO_DATE')
					statusBadge = '<span class="badge text-bg-success">UP TO DATE</span>';
				else if (f.status === 'ERROR')
					statusBadge = '<span class="badge text-bg-danger" title="' + esc(f.error || '') + '">ERROR</span>';
				else
					statusBadge = '<span class="badge text-bg-secondary">NO AUTO-TEMPLATE</span>';

				var summaryParts = [];
				if (f.customCount > 0)
					summaryParts.push('<b>' + f.customCount + '</b> custom');
				if (f.addedSectionsCount > 0)
					summaryParts.push('<span class="text-primary">+' + f.addedSectionsCount + ' section(s)/CM(s)</span>');
				if (f.addedActiveKeysCount > 0)
					summaryParts.push('+' + f.addedActiveKeysCount + ' active');
				if (f.addedCommentedKeysCount > 0)
					summaryParts.push('+' + f.addedCommentedKeysCount + ' commented');
				if (f.warningsCount > 0)
				{
					// The tooltip lists the warnings (the first 15)
					var w = f.warnings || [];
					var wTip = w.length
						? w.slice(0, 15).map(function(x) { return '- ' + x; }).join('\n') + (w.length > 15 ? '\n... and ' + (w.length - 15) + ' more (open Diff / Upgrade)' : '')
						: 'Open Diff / Upgrade to see them';
					summaryParts.push('<span class="text-warning" style="cursor:help;" title="' + esc(wTip) + '"><i class="fa fa-exclamation-triangle"></i> ' + f.warningsCount + ' warning(s)</span>');
				}
				var summaryHtml = summaryParts.length > 0 ? summaryParts.join(' &middot; ') : '<span class="text-muted">Matches stock template</span>';

				var baks = f.backups || [];
				var isSelected = state.wsOpen && state.currentFile === f.name && state.mode !== 'create';
				var trClass = isSelected ? ' class="table-active"' : '';

				var primaryBtnLbl = (f.status === 'NEEDS_UPDATE')
					? '<i class="fa fa-exchange"></i> Diff / Upgrade'
					: (f.status === 'UP_TO_DATE' ? '<i class="fa fa-search"></i> Diff / Inspect' : '<i class="fa fa-columns"></i> Compare...');
				var primaryBtnCls = (f.status === 'NEEDS_UPDATE') ? 'btn-primary' : 'btn-outline-primary';

				rowsHtml += '<tr' + trClass + ' data-file="' + esc(f.name) + '">'
					+ '<td>'
					+   '<div class="btn-group btn-group-sm">'
					+     '<button type="button" class="btn btn-outline-secondary dbx-cu-act-edit" data-file="' + esc(f.name) + '" title="Edit ' + esc(f.name) + ' as it is (no template merge, Save keeps a .bak)"><i class="fa fa-pencil"></i> Edit</button>'
					+     '<button type="button" class="btn ' + primaryBtnCls + ' dbx-cu-act-inspect" data-file="' + esc(f.name) + '">' + primaryBtnLbl + '</button>'
					+     '<button type="button" class="btn btn-outline-secondary dbx-cu-act-derive" data-file="' + esc(f.name) + '" title="Create a new config file seeded with settings from ' + esc(f.name) + '"><i class="fa fa-clone"></i> Use as Base</button>'
					+     (baks.length > 0
						? '<button type="button" class="btn btn-outline-secondary dbx-cu-act-backups" data-file="' + esc(f.name) + '" title="Compare or restore timestamped .bak backups"><i class="fa fa-history"></i> Backups (' + baks.length + ')</button>'
						: '')
					+   '</div>'
					+ '</td>'
					+ '<td><a href="/conf?name=' + encodeURIComponent(f.name) + '" target="_blank" title="' + esc((f.path ? f.path + '\n' : '') + 'Open formatted viewer in a new tab') + '"><code>' + esc(f.name) + '</code></a></td>'
					+ '<td>' + (f.matchedTemplate ? '<code' + titleAttr(f.matchedTemplatePath) + '>' + esc(f.matchedTemplate) + '</code>' : '<span class="text-muted">-</span>') + '</td>'
					+ '<td>' + (f.currentTier ? '<span class="badge text-bg-light border text-dark">' + esc(f.currentTier) + '</span>' : '<span class="text-muted">-</span>') + '</td>'
					+ '<td>' + statusBadge + '</td>'
					+ '<td class="small">' + summaryHtml + '</td>'
					+ '<td class="text-end small">' + esc(humanBytes(f.size)) + '</td>'
					+ '<td class="small">' + esc(f.lastModified || '') + '</td>'
					+ '</tr>';
			});

			if (!rowsHtml)
			{
				rowsHtml = '<tr><td colspan="8" class="text-center text-muted py-3">No matching *.conf files found.</td></tr>';
			}

			$el('dbx-cu-tbody').html(rowsHtml);
			$el('dbx-cu-table').show();
		}

		// -----------------------------------------------------------------
		// Workspace / Inspector Panel
		// -----------------------------------------------------------------
		function guardUnsavedManualEdits()
		{
			if (state.manualEdited)
				return confirm('Discard your changes to the result?');
			return true;
		}

		/** <code> of a file name with its full path as the tooltip: kind 'conf' (conf dir) | 'tpl' (template dir) */
		function codeFile(name, kind)
		{
			var path;
			if (kind === 'tpl')
				path = ((state.templates || []).filter(function(t) { return t.name === name; })[0] || {}).path || pathIn(state.templateDir, name);
			else
				path = (findFileMeta(name) || {}).path || pathIn(state.confDir, name);
			return '<code' + titleAttr(path) + '>' + esc(name) + '</code>';
		}

		function findFileMeta(fileName)
		{
			for (var i = 0; i < state.files.length; i++)
				if (state.files[i].name === fileName)
					return state.files[i];
			return null;
		}

		function openUpgradeWorkspace(fileName)
		{
			if (!guardUnsavedManualEdits())
				return;

			var meta = findFileMeta(fileName);
			state.wsOpen         = true;
			state.mode           = 'upgrade';
			state.currentFile    = fileName;
			state.templateFile   = (meta && meta.matchedTemplate) ? meta.matchedTemplate : (state.templates[0] ? state.templates[0].name : '');
			state.keepCmPersist  = false;
			state.resetCmPersist = false;
			state.createBackup   = true;
			state.forceOverwrite = false;
			state.editEnabled    = false;
			state.manualEdited   = false;
			state.activeTab      = 'props';
			state.diffSource     = 'cur-mrg';

			renderFileTable();
			renderWorkspaceShell();
			loadPreview();
		}

		function openCreateWorkspace(seedFileName)
		{
			if (!guardUnsavedManualEdits())
				return;

			var meta = seedFileName ? findFileMeta(seedFileName) : null;
			var defaultTpl = (meta && meta.matchedTemplate)
				? meta.matchedTemplate
				: (state.templates.length > 0 ? state.templates[0].name : '');

			state.wsOpen         = true;
			state.mode           = 'create';
			state.currentFile    = seedFileName || '';
			state.templateFile   = defaultTpl;
			state.outputFile     = suggestNewConfFilename(seedFileName, defaultTpl);
			state.keepCmPersist  = false;
			state.resetCmPersist = false;
			state.createBackup   = true;
			state.forceOverwrite = false;
			state.editEnabled    = false;
			state.manualEdited   = false;
			state.activeTab      = seedFileName ? 'props' : 'diff';
			state.diffSource     = seedFileName ? 'cur-mrg' : 'tpl-mrg';

			renderFileTable();
			renderWorkspaceShell();
			loadPreview();
		}

		function openBackupWorkspace(fileName)
		{
			if (!guardUnsavedManualEdits())
				return;

			var meta = findFileMeta(fileName);
			var baks = (meta && meta.backups) ? meta.backups : [];
			if (baks.length === 0)
				return;

			state.wsOpen         = true;
			state.mode           = 'backup';
			state.currentFile    = fileName;
			state.backupFile     = baks[0].name;
			state.backupLocation = baks[0].location || 'backup';
			state.editEnabled    = false;
			state.manualEdited   = false;
			state.activeTab      = 'diff';
			state.diffSource     = 'bak-cur';

			renderFileTable();
			renderWorkspaceShell();
			loadBackupDiff();
		}

		function suggestNewConfFilename(seedName, tplName)
		{
			if (!tplName)
				return 'custom.NEW.conf';
			if (tplName === 'DBX_CENTRAL.conf')
				return 'DBX_CENTRAL.NEW.conf';
			var parts = tplName.split('.');
			var dbms = parts[0] || 'dbms';
			var tier = (parts.length >= 4 && parts[1] === 'GENERIC') ? parts[2] : 'CUSTOM';
			return dbms + '.MY_SERVER.' + tier + '.conf';
		}

		function buildTemplateSelectOptions(selectedTpl)
		{
			var groups = {};
			var order  = [];
			state.templates.forEach(function(t)
			{
				var g = t.group || 'Other';
				if (!groups[g]) { groups[g] = []; order.push(g); }
				groups[g].push(t);
			});

			var html = '';
			order.forEach(function(g)
			{
				var label = (g === 'DbxCentral') ? 'DbxCentral' : g.toUpperCase();
				html += '<optgroup label="' + esc(label) + '">';
				groups[g].forEach(function(t)
				{
					var sel = (t.name === selectedTpl) ? ' selected' : '';
					var tierSuffix = t.tier ? ' [' + t.tier + ']' : '';
					html += '<option value="' + esc(t.name) + '"' + titleAttr(t.path) + sel + '>' + esc(t.name + tierSuffix) + '</option>';
				});
				html += '</optgroup>';
			});
			return html;
		}

		function buildCurrentFileSelectOptions(selectedCur, allowNone)
		{
			var html = allowNone ? '<option value="">(None - start from clean release template)</option>' : '';
			state.files.forEach(function(f)
			{
				var sel = (f.name === selectedCur) ? ' selected' : '';
				html += '<option value="' + esc(f.name) + '"' + titleAttr(f.path) + sel + '>' + esc(f.name) + (f.currentTier ? ' [' + esc(f.currentTier) + ']' : '') + '</option>';
			});
			return html;
		}

		function renderWorkspaceShell()
		{
			var $ws = $el('dbx-cu-ws');
			if (!state.wsOpen)
			{
				destroyCodeMirror();
				$ws.empty();
				return;
			}

			var meta = state.currentFile ? findFileMeta(state.currentFile) : null;
			var baks = (meta && meta.backups) ? meta.backups : [];

			var modePills = ''
				+ '<div class="btn-group btn-group-sm me-2" role="group">'
				+   '<button type="button" class="btn ' + (state.mode === 'upgrade' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-mode-btn" data-mode="upgrade"'
				+     (state.files.length === 0 ? ' disabled' : '') + '><i class="fa fa-arrow-circle-up"></i> Upgrade Existing</button>'
				+   '<button type="button" class="btn ' + (state.mode === 'create' ? 'btn-success' : 'btn-outline-secondary') + ' dbx-cu-mode-btn" data-mode="create">'
				+     '<i class="fa fa-plus-circle"></i> Create New File</button>'
				+   '<button type="button" class="btn ' + (state.mode === 'backup' ? 'btn-info' : 'btn-outline-secondary') + ' dbx-cu-mode-btn" data-mode="backup"'
				+     (baks.length === 0 ? ' disabled title="No .bak backups found for this file"' : '') + '><i class="fa fa-history"></i> Backups (' + baks.length + ')</button>'
				+ '</div>';

			var controlsHtml = '';
			if (state.mode === 'backup')
			{
				var bakOpts = baks.map(function(b)
				{
					var val = (b.location || 'backup') + ':' + b.name;
					var cur = (state.backupLocation || 'backup') + ':' + state.backupFile;
					return '<option value="' + esc(val) + '"' + titleAttr(b.path) + (val === cur ? ' selected' : '') + '>'
						+ esc(b.name) + ' (' + esc(b.lastModified) + ', ' + esc(humanBytes(b.size)) + ')</option>';
				}).join('');

				controlsHtml = ''
					+ '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
					+   '<label class="small fw-semibold">Config File:</label>'
					+   '<select class="form-select form-select-sm dbx-cu-sel-cur dbx-path-sel" style="width:auto;">' + buildCurrentFileSelectOptions(state.currentFile, false) + '</select>'
					+   '<label class="small fw-semibold ms-2">Backup (.bak):</label>'
					+   '<select class="form-select form-select-sm dbx-cu-sel-bak dbx-path-sel" style="width:auto;">' + bakOpts + '</select>'
					+   '<button type="button" class="btn btn-sm btn-warning ms-auto dbx-cu-btn-restore"><i class="fa fa-undo"></i> Restore Selected Backup</button>'
					+ '</div>';
			}
			else
			{
				var applyBtnCls = (state.mode === 'create') ? 'btn-success' : 'btn-primary';
				var applyBtnIcon = (state.mode === 'create') ? 'fa-save' : 'fa-check-circle';
				var applyBtnText = (state.mode === 'create') ? 'Create Config File' : 'Apply Upgrade';

				controlsHtml = ''
					+ '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
					+   '<label class="small fw-semibold">' + (state.mode === 'create' ? 'Seed Settings From:' : 'Current File:') + '</label>'
					+   '<select class="form-select form-select-sm dbx-cu-sel-cur dbx-path-sel" style="width:auto;">'
					+     buildCurrentFileSelectOptions(state.currentFile, state.mode === 'create')
					+   '</select>'
					+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-view dbx-cu-view-cur" data-which="cur" title="View the selected file (read only)"' + (state.currentFile ? '' : ' disabled') + '><i class="fa fa-eye"></i></button>'
					+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-edit-cur" title="Edit the selected file as it is (no template merge, Save keeps a .bak)"' + (state.currentFile ? '' : ' disabled') + '><i class="fa fa-pencil"></i></button>'
					+   '<label class="small fw-semibold ms-1">Release Template:</label>'
					+   '<select class="form-select form-select-sm dbx-cu-sel-tpl dbx-path-sel" style="width:auto;">'
					+     buildTemplateSelectOptions(state.templateFile)
					+   '</select>'
					+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-view" data-which="tpl" title="View the selected template (read only)"><i class="fa fa-eye"></i></button>'
					+   (state.mode === 'create'
						? '<label class="small fw-semibold ms-1">New Filename:</label>'
						  + '<input type="text" class="form-control form-control-sm dbx-cu-inp-out" style="width:230px;"' + titleAttr(pathIn(state.confDir, state.outputFile)) + ' value="' + esc(state.outputFile) + '" placeholder="e.g. ase.DEV_SMALL.conf">'
						: '')
					+   '<button type="button" class="btn btn-sm ' + applyBtnCls + ' ms-auto dbx-cu-btn-apply"><i class="fa ' + applyBtnIcon + '"></i> <span class="dbx-cu-btn-apply-lbl">' + applyBtnText + '</span></button>'
					+ '</div>'
					+ '<div class="d-flex flex-wrap align-items-center gap-3 small mb-2">'
					+   '<div class="form-check mb-0">'
					+     '<input class="form-check-input dbx-cu-chk-keepcm" type="checkbox" id="dbx-cu-chk-keepcm"' + (state.keepCmPersist ? ' checked' : '') + '>'
					+     '<label class="form-check-label" for="dbx-cu-chk-keepcm" title="When switching template tiers (e.g. LARGE -> SMALL), keep current Cm*.persistCounters instead of applying the new template tier preset">Keep current <code>Cm*.persistCounters</code></label>'
					+   '</div>'
					+   '<div class="form-check mb-0">'
					+     '<input class="form-check-input dbx-cu-chk-resetcm" type="checkbox" id="dbx-cu-chk-resetcm"' + (state.resetCmPersist ? ' checked' : '') + '>'
					+     '<label class="form-check-label" for="dbx-cu-chk-resetcm" title="Reset all Cm*.persistCounters flags to the selected template preset">Reset <code>Cm*.persistCounters</code> to template</label>'
					+   '</div>'
					+   (state.mode === 'upgrade'
						? '<div class="form-check mb-0">'
						  + '<input class="form-check-input dbx-cu-chk-bak" type="checkbox" id="dbx-cu-chk-bak"' + (state.createBackup ? ' checked' : '') + '>'
						  + '<label class="form-check-label" for="dbx-cu-chk-bak">Create timestamped <code>.bak</code> backup</label>'
						  + '</div>'
						  + '<div class="form-check mb-0">'
						  + '<input class="form-check-input dbx-cu-chk-force" type="checkbox" id="dbx-cu-chk-force"' + (state.forceOverwrite ? ' checked' : '') + '>'
						  + '<label class="form-check-label" for="dbx-cu-chk-force" title="Allow rewriting the file even if it is already UP TO DATE">Force write</label>'
						  + '</div>'
						: '<div class="form-check mb-0">'
						  + '<input class="form-check-input dbx-cu-chk-force" type="checkbox" id="dbx-cu-chk-force"' + (state.forceOverwrite ? ' checked' : '') + '>'
						  + '<label class="form-check-label" for="dbx-cu-chk-force">Overwrite if file already exists (creates <code>.bak</code>)</label>'
						  + '</div>')
					+   '<span class="ms-auto dbx-cu-manual-badge" style="display:none;"><span class="badge text-bg-warning"><i class="fa fa-pencil"></i> Manual edits active</span></span>'
					+ '</div>';
			}

			$ws.html(
				  '<div class="d-flex align-items-center border-bottom pb-2 mb-2">'
				+   modePills
				+   '<span class="small text-muted dbx-cu-ws-status"></span>'
				+ '</div>'
				+ controlsHtml
				+ '<div class="dbx-cu-ws-banners"></div>'
				+ '<div class="dbx-cu-ws-body"><div class="text-muted small py-3"><i class="fa fa-spinner fa-spin"></i> Computing preview...</div></div>'
			);
			// the Save/Apply button in the footer: not for Backups (that has "Restore Selected Backup"); disabled until the preview is there
			$wsModal.find('.dbx-cu-footer-apply').toggle(state.mode !== 'backup').prop('disabled', true);
			wsModal.show();   // (no-op when it is already open)
		}

		// -----------------------------------------------------------------
		// Fetch Dry-Run Merge Preview
		// -----------------------------------------------------------------
		function loadPreview()
		{
			destroyCodeMirror();
			state.editEnabled  = false;
			state.manualEdited = false;
			state.resultText   = null;
			state.undo         = [];
			$el('dbx-cu-manual-badge').hide();
			$el('dbx-cu-ws-body').html('<div class="text-muted small py-3"><i class="fa fa-spinner fa-spin"></i> Running template merge preview...</div>');

			$.ajax({
				url:         API_URL + '?op=preview',
				method:      'POST',
				contentType: 'application/json',
				data: JSON.stringify({
					current:        state.currentFile || null,
					template:       state.templateFile || null,
					keepCmPersist:  state.keepCmPersist,
					resetCmPersist: state.resetCmPersist
				}),
				dataType: 'json',
				success: function(res)
				{
					state.preview = res;
					if (res.templateFile && res.templateFile !== state.templateFile)
					{
						state.templateFile = res.templateFile;
						$el('dbx-cu-sel-tpl').val(res.templateFile);
					}
					// If no currentFile (pure template create), cur-mrg has no current side -> use tpl-mrg
					if (!state.currentFile && state.diffSource === 'cur-mrg')
						state.diffSource = 'tpl-mrg';

					renderPreviewContent();
				},
				error: function(xhr)
				{
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					$el('dbx-cu-ws-body').html('<div class="alert alert-danger small mb-0">' + esc(msg) + '</div>');
				}
			});
		}

		function loadBackupDiff()
		{
			destroyCodeMirror();
			$el('dbx-cu-ws-body').html('<div class="text-muted small py-3"><i class="fa fa-spinner fa-spin"></i> Loading backup diff...</div>');

			$.ajax({
				url:      API_URL,
				data:     { op: 'backupContent', file: state.currentFile, backup: state.backupFile, location: state.backupLocation },
				dataType: 'json',
				cache:    false,
				success: function(res)
				{
					state.backupData = res;
					renderBackupDiffContent();
				},
				error: function(xhr)
				{
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					$el('dbx-cu-ws-body').html('<div class="alert alert-danger small mb-0">' + esc(msg) + '</div>');
				}
			});
		}

		// -----------------------------------------------------------------
		// Render Preview Tabs (Visual Diff | Structured Summary | Merged / Edit)
		// -----------------------------------------------------------------
		function renderPreviewContent()
		{
			var p = state.preview;
			if (!p)
				return;

			// Banners (secrets masked, tier switch, warnings)
			var banners = '';
			if (p.secretsMasked)
			{
				banners += '<div class="alert alert-info py-1 px-2 small mb-2">'
					+ '<i class="fa fa-lock"></i> <b>Secrets are masked</b> in this preview (<code>DbxTuneCentral.conf.showSecretsToAdmin = false</code>). '
					+ 'Applying a template upgrade still preserves all real secret values on the server; manual raw-text editing is disabled to protect masked values.'
					+ '</div>';
			}
			if (p.tierSwitched)
			{
				banners += '<div class="alert alert-primary py-1 px-2 small mb-2">'
					+ '<i class="fa fa-sliders"></i> <b>Template Tier Switch:</b> <code>' + esc(p.currentTier) + '</code> &rarr; <code>' + esc(p.templateTier) + '</code>. '
					+ (state.keepCmPersist
						? 'Keeping current <code>Cm*.persistCounters</code> flags (<code>Keep current Cm*.persistCounters</code> is checked).'
						: 'Applying <code>' + esc(p.templateTier) + '</code> preset for <code>CounterSet.template.default</code> and <code>Cm*.persistCounters</code> while preserving your mail, PCS, alarm, DSR, and non-persist CM settings.')
					+ '</div>';
			}
			if (p.warnings && p.warnings.length > 0)
			{
				banners += '<div class="alert alert-warning py-1 px-2 small mb-2"><b><i class="fa fa-exclamation-triangle"></i> Warnings / Notes (' + p.warnings.length + '):</b><ul class="mb-0 ps-3">';
				p.warnings.forEach(function(w) { banners += '<li>' + esc(w) + '</li>'; });
				banners += '</ul></div>';
			}
			$el('dbx-cu-ws-banners').html(banners);

			// Update Apply button state in Upgrade mode
			updateApplyButtonState();

			var c = p.counts || {};
			var customTotal = (c.keptCustom || 0) + (c.uncommentedCustom || 0) + (c.commentedByUser || 0) + (c.insertedCustom || 0);
			var summaryCountBadge = customTotal + (c.tierPresetApplied || 0) + (c.addedSections || 0) + (c.addedActiveKeys || 0) + (c.deprecatedCm || 0);

			var propDiffs = propRows().filter(function(r) { return r.differs; }).length;
			function tabLink(tab, html) { return '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (state.activeTab === tab ? 'active' : '') + '" href="#" data-tab="' + tab + '">' + html + '</a></li>'; }
			function tabPane(tab)       { return '<div class="dbx-cu-tab-pane dbx-cu-pane-' + tab + '" style="' + (state.activeTab === tab ? '' : 'display:none;') + '"></div>'; }
			var navHtml = ''
				+ '<div class="dbx-cu-outcome"></div>'
				+ '<ul class="nav nav-tabs nav-tabs-sm mb-2 dbx-cu-subtabs">'
				+   tabLink('props',   '<i class="fa fa-sliders"></i> Properties <span class="badge text-bg-secondary ms-1" title="Properties with another value in the template">' + propDiffs + '</span>')
				+   tabLink('diff',    '<i class="fa fa-columns"></i> Visual Diff')
				+   tabLink('merged',  '<i class="fa fa-file-code-o"></i> Result text <span class="badge text-bg-warning dbx-cu-edited"' + (state.manualEdited ? '' : ' style="display:none;"') + '>changed by you</span>')
				+   tabLink('summary', '<i class="fa fa-list-ul"></i> Merge report <span class="badge text-bg-secondary ms-1">' + summaryCountBadge + '</span>')
				+ '</ul>'
				+ tabPane('props') + tabPane('diff') + tabPane('merged') + tabPane('summary');

			$el('dbx-cu-ws-body').html(navHtml);

			renderOutcome();
			renderPropsPane();
			renderDiffPane();
			renderSummaryPane();
			renderMergedPane();
		}

		/**
		 * The common case in one line: keep my settings + get what's new in the template = just press Apply / Create.
		 * The tabs below are for checking, or for taking a template default back.
		 */
		function renderOutcome()
		{
			var p = state.preview;
			var $o = $el('dbx-cu-outcome');
			if (!p || $o.length === 0)
				return;
			var rows   = propRows();
			var kept   = rows.filter(function(r) { return r.mine !== undefined && r.differs && r.res === r.mine; }).length;
			var added  = rows.filter(function(r) { return r.mine === undefined && r.tpl !== undefined && r.res === r.tpl; }).length;
			var tpl    = codeFile(p.templateFile, 'tpl');
			var yours  = state.manualEdited ? ' <span class="badge text-bg-info">+ your changes</span>' : '';
			var html;
			if (state.mode === 'create')
			{
				var out = (($el('dbx-cu-inp-out').val() || state.outputFile || '') + '').trim();
				html = '<b>Create Config File</b> makes ' + (out ? codeFile(out, 'conf') : '<code>(new file)</code>') + ' from the template ' + tpl
					+ (p.currentFile ? ', with the ' + kept + ' setting(s) of ' + codeFile(p.currentFile, 'conf') + ' that differ from the template' : '') + '.' + yours;
			}
			else if (p.upToDate && !state.manualEdited)
				html = '<b>Nothing to do:</b> ' + codeFile(p.currentFile, 'conf') + ' already has everything from the template ' + tpl + '.';
			else
				html = '<b>Apply</b> (or Save/Apply) keeps your ' + kept + ' setting(s) that differ from the template, and adds ' + added + ' new setting(s) plus the new comments and documentation of ' + tpl + '.' + yours;
			$o.html('<div class="alert alert-light border py-1 px-2 small mb-2"><i class="fa fa-info-circle text-primary"></i> ' + html
				+ ' <span class="text-muted">Nothing to choose for that: the tabs below are to check the result, or to take a template default back.</span></div>');
		}

		function updateApplyButtonState()
		{
			var p = state.preview;
			if (!p || state.mode === 'backup')
				return;

			var $btn = $el('dbx-cu-btn-apply');
			var $lbl = $el('dbx-cu-btn-apply-lbl');
			if (state.mode === 'upgrade')
			{
				var canWrite = !p.upToDate || state.forceOverwrite || state.manualEdited;
				$btn.prop('disabled', !canWrite);
				$lbl.text(state.manualEdited ? 'Save/Apply (with your changes)' : (p.upToDate && !state.forceOverwrite ? 'Already Up to Date' : 'Apply Upgrade'));
				$el('dbx-cu-ws-status').html(p.upToDate
					? '<span class="badge text-bg-success">UP TO DATE</span> with ' + codeFile(p.templateFile, 'tpl')
					: '<span class="badge text-bg-warning">CHANGES READY</span> vs ' + codeFile(p.templateFile, 'tpl'));
			}
			else if (state.mode === 'create')
			{
				$btn.prop('disabled', false);
				$lbl.text(state.manualEdited ? 'Create Config File (with your changes)' : 'Create Config File');
				$el('dbx-cu-ws-status').html('Creating new config from ' + codeFile(p.templateFile, 'tpl')
					+ (p.currentFile ? ' seeded from ' + codeFile(p.currentFile, 'conf') : ''));
			}
		}

		function getEffectiveMergedText()
		{
			return resultText();
		}

		// -----------------------------------------------------------------
		// The RESULT text: starts as the server's merge; the copy arrows (Visual Diff), the choices (Properties)
		// and the text editor (Result text) all change it; Apply / Create writes it (op=apply editedContent)
		// -----------------------------------------------------------------
		function normNl(txt) { return (txt || '').replace(/\r\n/g, '\n'); }
		function baseMergedText() { return normNl(state.preview ? state.preview.mergedText : ''); }
		function resultText() { return state.resultText !== null ? state.resultText : baseMergedText(); }
		function canEditResult() { return !!(state.preview && state.preview.allowInlineEdit); }
		var NO_EDIT_REASON = 'Disabled while secrets are masked (DbxTuneCentral.conf.showSecretsToAdmin = false)';

		/** Change the result. opts.undo: push the old text on the undo stack; opts.from: 'editor' (do not rebuild the editor) */
		function setResult(txt, opts)
		{
			opts = opts || {};
			if (opts.undo)
				state.undo.push(resultText());
			state.resultText   = (txt === baseMergedText()) ? null : txt;
			state.manualEdited = state.resultText !== null;
			$el('dbx-cu-manual-badge').toggle(state.manualEdited);
			$el('dbx-cu-subtabs').find('[data-tab="merged"] .dbx-cu-edited').toggle(state.manualEdited);
			updateApplyButtonState();
			renderOutcome();
			if (opts.from === 'editor')
				return;
			if (state.activeTab === 'diff')   renderDiffPane(null, true);
			if (state.activeTab === 'props')  renderPropsPane();
			if (state.activeTab === 'merged') renderMergedPane();
		}

		function undoResult()
		{
			if (state.undo.length === 0)
				return;
			setResult(state.undo.pop(), {});
		}

		/** text <-> lines, keeping a trailing newline */
		function toLines(txt)
		{
			var lines = txt.split('\n');
			var nl = lines.length > 0 && lines[lines.length - 1] === '';
			if (nl) lines.pop();
			return { lines: lines, nl: nl };
		}
		function fromLines(tl) { return tl.lines.join('\n') + (tl.nl ? '\n' : ''); }

		/** The full path of a file in the conf dir / template dir (as the server shows its dirs) */
		function pathIn(dir, name)
		{
			if (!name) return '';
			if (!dir)  return name;
			var sep = dir.indexOf('\\') >= 0 ? '\\' : '/';
			return dir.replace(/[\\/]+$/, '') + sep + name;
		}

		/** A column header: a role badge + the full path (ellipsis at the start, the whole path in the tooltip) */
		function sideHeader(role, roleCls, path, extraHtml)
		{
			return '<div class="d-flex align-items-center gap-2" style="min-width:0;">'
				+ '<span class="badge ' + roleCls + '">' + esc(role) + '</span>'
				+ '<span class="dbx-cu-path" title="' + esc(path) + '"><bdi>' + esc(path) + '</bdi></span>'
				+ (extraHtml || '')
				+ '</div>';
		}

		// -----------------------------------------------------------------
		// Visual Diff, side by side, with a copy arrow per change (left block -> the result)
		// -----------------------------------------------------------------
		function wordMarks(a, b)
		{
			var la = '', rb = '';
			window.Diff.diffWordsWithSpace(a, b).forEach(function(part)
			{
				if (part.added)        rb += '<mark class="dbx-sbs-w-add">' + esc(part.value) + '</mark>';
				else if (part.removed) la += '<mark class="dbx-sbs-w-del">' + esc(part.value) + '</mark>';
				else { la += esc(part.value); rb += esc(part.value); }
			});
			return [la, rb];
		}

		/** keepPos: { box, body } scroll positions to restore (the diff is rendered again after a copy arrow / undo) */
		function renderSideBySide(boxEl, leftTxt, rightTxt, ctxOpt, jumpToKey, canCopy, keepPos)
		{
			loadDiffLibs().then(function()
			{
				var parts = window.Diff.diffLines(leftTxt, rightTxt);
				var rows = [];          // {t:'same'|'chg', l, r, ln, rn, blk, first}
				var blocks = [];        // {lStart, lLines, rStart, rCount}
				var li = 0, ri = 0;
				for (var i = 0; i < parts.length; i++)
				{
					var p = parts[i];
					var lines = toLines(p.value).lines;
					if (!p.added && !p.removed)
					{
						lines.forEach(function(s) { rows.push({ t: 'same', l: s, r: s, ln: ++li, rn: ++ri }); });
						continue;
					}
					var del = [], add = [];
					if (p.removed) { del = lines; if (i + 1 < parts.length && parts[i + 1].added) { add = toLines(parts[i + 1].value).lines; i++; } }
					else           { add = lines; }
					var blk = { lStart: li, lLines: del, rStart: ri, rCount: add.length };
					blocks.push(blk);
					var n = Math.max(del.length, add.length);
					for (var k = 0; k < n; k++)
					{
						rows.push({ t: 'chg', blk: blocks.length - 1, first: k === 0,
							l: k < del.length ? del[k] : null, ln: k < del.length ? li + k + 1 : '',
							r: k < add.length ? add[k] : null, rn: k < add.length ? ri + k + 1 : '' });
					}
					li += del.length;
					ri += add.length;
				}
				state.diffBlocks = blocks;

				// context: only N unchanged lines around a change ('all' = everything)
				var ctx = ctxOpt === 'all' ? Infinity : (parseInt(ctxOpt, 10) || 3);
				var keep = rows.map(function(r) { return r.t !== 'same'; });
				if (ctx === Infinity)
					keep = rows.map(function() { return true; });
				else
					rows.forEach(function(r, idx) { if (r.t !== 'same') for (var d = -ctx; d <= ctx; d++) if (rows[idx + d]) keep[idx + d] = true; });

				if (blocks.length === 0)
				{
					boxEl.innerHTML = '<div class="p-3 text-success small"><i class="fa fa-check-circle"></i> <b>No differences.</b></div>';
					return;
				}

				var h = '<table class="dbx-sbs"><colgroup><col style="width:3.2em"><col><col style="width:2.4em"><col style="width:3.2em"><col></colgroup><tbody>';
				var skipped = 0;
				function flushSkip() { if (skipped > 0) h += '<tr class="dbx-sbs-skip"><td colspan="5">&#8942; ' + skipped + ' unchanged line' + (skipped > 1 ? 's' : '') + '</td></tr>'; skipped = 0; }
				rows.forEach(function(r, idx)
				{
					if (!keep[idx]) { skipped++; return; }
					flushSkip();
					if (r.t === 'same')
					{
						h += '<tr><td class="dbx-sbs-n">' + r.ln + '</td><td class="dbx-sbs-c">' + esc(r.l) + '</td><td class="dbx-sbs-g"></td><td class="dbx-sbs-n">' + r.rn + '</td><td class="dbx-sbs-c">' + esc(r.r) + '</td></tr>';
						return;
					}
					var lh = r.l === null ? '' : esc(r.l), rh = r.r === null ? '' : esc(r.r);
					if (r.l !== null && r.r !== null) { var w = wordMarks(r.l, r.r); lh = w[0]; rh = w[1]; }
					var b = blocks[r.blk];
					var arrow = '';
					if (r.first)
					{
						var tip = b.lLines.length > 0
							? (b.rCount > 0 ? 'Copy these ' + b.lLines.length + ' line(s) into the result (replaces the ' + b.rCount + ' line(s) on the right)' : 'Copy these ' + b.lLines.length + ' line(s) into the result')
							: 'Remove these ' + b.rCount + ' line(s) from the result (they are not on the left)';
						arrow = canCopy
							? '<button type="button" class="btn btn-sm btn-outline-primary dbx-sbs-copy" data-blk="' + r.blk + '" title="' + esc(tip) + '" aria-label="' + esc(tip) + '"><i class="fa fa-arrow-right"></i></button>'
							: '<span class="text-muted" title="' + esc(NO_EDIT_REASON) + '"><i class="fa fa-lock"></i></span>';
					}
					h += '<tr class="' + (r.first ? 'dbx-sbs-first' : '') + '" data-blk="' + r.blk + '">'
						+ '<td class="dbx-sbs-n">' + r.ln + '</td><td class="dbx-sbs-c ' + (r.l === null ? 'dbx-sbs-fill' : 'dbx-sbs-del') + '">' + lh + '</td>'
						+ '<td class="dbx-sbs-g">' + arrow + '</td>'
						+ '<td class="dbx-sbs-n">' + r.rn + '</td><td class="dbx-sbs-c ' + (r.r === null ? 'dbx-sbs-fill' : 'dbx-sbs-add') + '">' + rh + '</td></tr>';
				});
				flushSkip();
				boxEl.innerHTML = h + '</tbody></table>';
				if (keepPos)
				{
					boxEl.style.minHeight = '';
					boxEl.scrollTop = keepPos.box;
					$wsModal.find('.modal-body').scrollTop(keepPos.body);
				}

				$el('dbx-cu-chg-count').text(blocks.length + ' change' + (blocks.length > 1 ? 's' : ''));
				state.curBlock = -1;

				if (jumpToKey)
				{
					var cells = boxEl.querySelectorAll('.dbx-sbs-c');
					for (var c = 0; c < cells.length; c++)
					{
						if ((cells[c].textContent || '').indexOf(jumpToKey) >= 0)
						{
							var tr = cells[c].closest('tr');
							tr.classList.add('dbx-confupd-highlight-line');
							tr.scrollIntoView({ block: 'center' });
							break;
						}
					}
				}
			}).catch(function(err)
			{
				boxEl.innerHTML = '<div class="p-3 text-danger small">Could not render the diff: ' + esc(err.message || String(err)) + '</div>';
			});
		}

		/** The arrow: the left lines of a change replace its right lines in the result */
		function copyBlock(idx)
		{
			var b = state.diffBlocks && state.diffBlocks[idx];
			if (!b || !canEditResult())
				return;
			var tl = toLines(resultText());
			Array.prototype.splice.apply(tl.lines, [b.rStart, b.rCount].concat(b.lLines));
			setResult(fromLines(tl), { undo: true });
		}

		function gotoBlock(step)
		{
			var firsts = $el('dbx-cu-diff-box').find('tr.dbx-sbs-first');
			if (firsts.length === 0)
				return;
			state.curBlock = Math.max(0, Math.min(firsts.length - 1, state.curBlock + step));
			firsts.removeClass('dbx-sbs-cur');
			var tr = firsts.eq(state.curBlock).addClass('dbx-sbs-cur')[0];
			tr.scrollIntoView({ block: 'center' });
			$el('dbx-cu-chg-count').text('change ' + (state.curBlock + 1) + ' of ' + firsts.length);
		}

		// -----------------------------------------------------------------
		// Properties: one row per key whose value differs between your file and the template; you pick which goes into the result
		// -----------------------------------------------------------------
		var RE_ACTIVE    = /^\s*([^#!\s=:][^\s=:]*)\s*[=:]\s?(.*)$/;
		var RE_COMMENTED = /^\s*#([A-Za-z_][\w.\-\[\]$@\/]*)\s*[=:]\s?(.*)$/;

		/** key -> { active: value (last one), activeIdx, commented: value (first one), commentedIdx, multi: has '\' continuation lines } */
		function parseProps(txt)
		{
			var map = {};
			var lines = toLines(txt).lines;
			var cont = false;
			for (var i = 0; i < lines.length; i++)
			{
				var s = lines[i];
				var wasCont = cont;
				cont = /(^|[^\\])(\\\\)*\\$/.test(s);
				if (wasCont)
					continue;
				var m = RE_ACTIVE.exec(s);
				if (m)
				{
					var e = map[m[1]] || (map[m[1]] = {});
					e.active = m[2].replace(/\s+$/, '');
					e.activeIdx = i;
					if (cont) e.multi = true;
					continue;
				}
				m = RE_COMMENTED.exec(s);
				if (m)
				{
					var c = map[m[1]] || (map[m[1]] = {});
					if (c.commented === undefined) { c.commented = m[2].replace(/\s+$/, ''); c.commentedIdx = i; }
					if (cont) c.multi = true;
				}
			}
			return map;
		}

		/** Set a key in a text: value undefined = comment out the active line */
		function setKeyInText(txt, key, val)
		{
			var tl = toLines(txt);
			var e = parseProps(txt)[key] || {};
			var keyRe = new RegExp('^(\\s*#?' + key.replace(/[.*+?^${}()|[\]\\\/]/g, '\\$&') + '\\s*[=:]\\s?)(.*)$');
			if (e.activeIdx !== undefined)
			{
				if (val === undefined)
					tl.lines[e.activeIdx] = '#' + tl.lines[e.activeIdx];
				else
					tl.lines[e.activeIdx] = tl.lines[e.activeIdx].replace(keyRe, function(all, pre) { return pre + val; });
			}
			else if (val !== undefined)
			{
				if (e.commentedIdx !== undefined)
					tl.lines[e.commentedIdx] = tl.lines[e.commentedIdx].replace(/^(\s*)#/, '$1').replace(keyRe, function(all, pre) { return pre + val; });
				else
					tl.lines.push(key + ' = ' + val);
			}
			return fromLines(tl);
		}

		/**
		 * Your value is just the application default: the template has '#key = USE_DEFAULT:<value>' (not active), and your value
		 * is that value or a 'USE_DEFAULT...' itself - the merge keeps the template line commented (it is not a setting of yours)
		 */
		function isTheDefault(mine, t)
		{
			if (mine === undefined || t.active !== undefined || t.commented === undefined)
				return false;
			var m = /^USE_DEFAULT:(.*)$/.exec(t.commented.trim());
			return !!m && (mine.trim() === m[1].trim() || /^USE_DEFAULT(:|$)/.test(mine.trim()));
		}

		function propRows()
		{
			var p = state.preview;
			var cur = parseProps(normNl(p.currentText || ''));
			var tpl = parseProps(normNl(p.templateText || ''));
			var res = parseProps(resultText());
			var keys = {};
			Object.keys(cur).forEach(function(k) { if (cur[k].active !== undefined) keys[k] = true; });
			Object.keys(tpl).forEach(function(k) { if (tpl[k].active !== undefined) keys[k] = true; });
			return Object.keys(keys).sort(function(a, b) { return a.toLowerCase() < b.toLowerCase() ? -1 : (a.toLowerCase() > b.toLowerCase() ? 1 : 0); }).map(function(k)
			{
				var c = cur[k] || {}, t = tpl[k] || {}, r = res[k] || {};
				return { key: k, mine: c.active, tpl: t.active, tplCommented: t.commented, res: r.active,
					differs: c.active !== t.active && !isTheDefault(c.active, t), multi: !!(c.multi || t.multi || r.multi),
					inTemplate: t.active !== undefined || t.commented !== undefined };
			});
		}

		function renderPropsPane()
		{
			var p = state.preview;
			var $pane = $el('dbx-cu-pane-props');
			if (!p || $pane.length === 0)
				return;
			var hasMine = !!p.currentFile;
			var all = propRows();
			var diffCnt = all.filter(function(r) { return r.differs; }).length;
			var filter = (state.propFilter || '').toLowerCase();
			var docsF = p.propDocs || {};
			var rows = all.filter(function(r)
			{
				var d = docsF[r.key];
				return (state.propAll || r.differs) && (!filter || r.key.toLowerCase().indexOf(filter) >= 0 || (d && (d.desc || '').toLowerCase().indexOf(filter) >= 0));
			});
			var can = canEditResult();
			var dis = can ? '' : ' disabled title="' + esc(NO_EDIT_REASON) + '"';
			var mineLbl = state.mode === 'create' ? 'Seed file' : 'Your file';

			function val(v, extra) { return v === undefined ? '<span class="text-muted">not set' + (extra || '') + '</span>' : '<code class="dbx-cu-val">' + esc(v) + '</code>'; }
			var docs = p.propDocs || {};

			var body = rows.map(function(r)
			{
				var pickMine = r.res === r.mine, pickTpl = r.res === r.tpl;
				var name = 'dbx-cu-pick-' + r.key.replace(/[^\w]/g, '_');
				var lock = r.multi ? ' disabled title="A value on several lines (\\): edit it in the Result text tab"' : dis;
				var doc = docs[r.key];
				var badges = (!r.inTemplate ? ' <span class="badge text-bg-info" title="Not in the template">custom key</span>' : '')
					+ (r.mine === undefined && hasMine && r.tpl !== undefined ? ' <span class="badge text-bg-primary" title="Not set in ' + esc(mineLbl.toLowerCase()) + (doc && doc.since ? '. The setting exists since ' + esc(doc.since) : '') + '">new in template</span>' : '')
					+ (doc ? propDocHtml(doc) : '');
				var resCell = r.res === undefined ? '<span class="text-muted">not set</span>' : '<code class="dbx-cu-val">' + esc(r.res) + '</code>';
				if (!pickMine && !pickTpl) resCell += ' <span class="badge text-bg-warning" title="Changed in the Result text">edited</span>';
				return '<tr data-key="' + esc(r.key) + '"' + (r.differs ? '' : ' class="text-muted"') + '>'
					+ '<td class="font-monospace" style="word-break:break-all;"><a href="#" class="dbx-confupd-key-link dbx-cu-jump-key" data-key="' + esc(r.key) + '" title="Show it in the Visual Diff">' + esc(r.key) + '</a>' + badges + '</td>'
					+ (hasMine ? '<td><label class="d-flex gap-1 align-items-start mb-0"><input type="radio" class="form-check-input mt-1 dbx-cu-pick" name="' + name + '" data-pick="mine"' + (pickMine ? ' checked' : '') + lock + '> ' + val(r.mine) + '</label></td>' : '')
					+ '<td><label class="d-flex gap-1 align-items-start mb-0"><input type="radio" class="form-check-input mt-1 dbx-cu-pick" name="' + name + '" data-pick="tpl"' + (pickTpl ? ' checked' : '') + lock + '> ' + val(r.tpl, r.tplCommented !== undefined ? ' (commented: ' + esc(r.tplCommented) + ')' : '') + '</label></td>'
					+ '<td>' + resCell + '</td>'
					+ '</tr>';
			}).join('');

			$pane.html(
				  '<div class="d-flex flex-wrap align-items-center gap-2 mb-2 small">'
				+   '<div class="btn-group btn-group-sm" role="group">'
				+     '<button type="button" class="btn ' + (!state.propAll ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-propall" data-all="false">Only differences (' + diffCnt + ')</button>'
				+     '<button type="button" class="btn ' + (state.propAll ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-propall" data-all="true">All properties (' + all.length + ')</button>'
				+   '</div>'
				+   '<input type="text" class="form-control form-control-sm dbx-cu-propfilter" style="width:200px;" placeholder="Filter keys / descriptions" value="' + esc(state.propFilter || '') + '">'
				+   '<a href="/property-catalog?tool=' + encodeURIComponent(catalogTool(p.templateFile)) + '" target="_blank" rel="noopener" title="Property dictionary: all configuration keys and what they mean (opens a new tab)"><i class="fa fa-book"></i> Dictionary</a>'
				+   '<span class="ms-auto"></span>'
				+   (hasMine ? '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-takeall" data-pick="mine"' + dis + '>Take all of ' + (state.mode === 'create' ? 'the seed' : 'yours') + '</button>' : '')
				+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-takeall" data-pick="tpl"' + dis + '>Take all template values</button>'
				+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-undo"' + (state.undo.length ? '' : ' disabled') + '><i class="fa fa-undo"></i> Undo</button>'
				+ '</div>'
				+ '<div class="small text-muted mb-1">Which value goes into the result. ' + (hasMine ? '' : 'There is no source file: only the template values. ') + 'The template merge keeps your values; pick the template value to get its default back. "Not set" comments the line out.</div>'
				+ (rows.length === 0
					? '<div class="text-muted small py-2">' + (diffCnt === 0 && !state.propAll ? 'No property has a different value in ' + esc(mineLbl.toLowerCase()) + ' and the template.' : 'No property matches the filter.') + '</div>'
					: '<div class="dbx-confupd-diff" style="background:var(--bs-body-bg);"><table class="table table-sm table-hover mb-0 small" style="table-layout:fixed;">'
					+ '<colgroup><col style="width:34%">' + (hasMine ? '<col>' : '') + '<col><col></colgroup>'
					+ '<thead class="table-light" style="position:sticky; top:0; z-index:1;"><tr><th title="The property key">Property</th>' + (hasMine ? '<th title="The value in ' + esc(mineLbl.toLowerCase()) + ' (click to use it in the result)">' + esc(mineLbl) + '</th>' : '') + '<th title="The value in the release template (click to use it in the result)">Template</th><th title="The value that goes into the result file">In the result</th></tr></thead>'
					+ '<tbody>' + body + '</tbody></table></div>'));
		}

		/** Pick a value for one key (or for all differing keys: keys = null) */
		function pickProps(keys, pick)
		{
			var rows = propRows().filter(function(r) { return keys ? keys.indexOf(r.key) >= 0 : r.differs; });
			var txt = resultText();
			rows.forEach(function(r)
			{
				if (r.multi) return;
				var v = pick === 'mine' ? r.mine : r.tpl;
				if (v === r.res) return;
				txt = setKeyInText(txt, r.key, v);
			});
			if (txt !== resultText())
				setResult(txt, { undo: true });
		}


		function renderDiffPane(jumpToKey, keepScroll)
		{
			var p = state.preview;
			if (!p)
				return;

			var keep = null;
			if (keepScroll && $el('dbx-cu-diff-box').length > 0)
				keep = { box: $el('dbx-cu-diff-box').scrollTop(), body: $wsModal.find('.modal-body').scrollTop(), height: $el('dbx-cu-diff-box').outerHeight() };

			var $pane      = $el('dbx-cu-pane-diff');
			var hasCurrent = !!p.currentFile;
			if (!hasCurrent)
				state.diffSource = 'tpl-mrg';
			var useTpl  = state.diffSource === 'tpl-mrg';
			var mineLbl = state.mode === 'create' ? 'Seed file' : 'Your file';
			var split   = state.diffFormat !== 'unified';
			var can     = canEditResult();
			var outName = state.mode === 'create' ? (($el('dbx-cu-inp-out').val() || state.outputFile || '') + '').trim() : state.currentFile;

			var leftRole = useTpl ? 'Template' : mineLbl;
			var leftPath = useTpl ? pathIn(state.templateDir, p.templateFile) : pathIn(state.confDir, p.currentFile);
			var leftTxt  = normNl(useTpl ? p.templateText : p.currentText);

			$pane.html(
				  '<div class="d-flex flex-wrap align-items-center gap-2 mb-2 small">'
				+   '<span class="fw-semibold">Compare the result with:</span>'
				+   '<div class="btn-group btn-group-sm" role="group">'
				+     '<button type="button" class="btn ' + (!useTpl ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-diffsrc" data-src="cur-mrg"' + (!hasCurrent ? ' disabled' : '') + ' title="What the result changes in ' + esc(mineLbl.toLowerCase()) + '">' + esc(mineLbl) + '</button>'
				+     '<button type="button" class="btn ' + (useTpl ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-diffsrc" data-src="tpl-mrg" title="How the result differs from the stock template: your customizations">Template</button>'
				+   '</div>'
				+   '<span class="fw-semibold ms-2">Context:</span>'
				+   '<div class="btn-group btn-group-sm" role="group">'
				+     '<button type="button" class="btn ' + (state.diffContext === '3' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-diffctx" data-ctx="3">3 lines</button>'
				+     '<button type="button" class="btn ' + (state.diffContext === '10' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-diffctx" data-ctx="10">10 lines</button>'
				+     '<button type="button" class="btn ' + (state.diffContext === 'all' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-diffctx" data-ctx="all">Full file</button>'
				+   '</div>'
				+   '<div class="btn-group btn-group-sm ms-auto" role="group">'
				+     '<button type="button" class="btn ' + (split ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-difffmt" data-fmt="split">Side by side</button>'
				+     '<button type="button" class="btn ' + (!split ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-difffmt" data-fmt="unified" title="Read only: the copy arrows are in Side by side">Unified</button>'
				+   '</div>'
				+ '</div>'
				+ (split
					? '<div class="d-flex flex-wrap align-items-center gap-2 mb-2 small">'
					+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-prevchg"><i class="fa fa-arrow-up"></i> Previous change</button>'
					+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-nextchg"><i class="fa fa-arrow-down"></i> Next change</button>'
					+   '<span class="text-muted dbx-cu-chg-count"></span>'
					+   '<button type="button" class="btn btn-sm btn-outline-secondary ms-auto dbx-cu-undo"' + (state.undo.length ? '' : ' disabled') + '><i class="fa fa-undo"></i> Undo' + (state.undo.length ? ' (' + state.undo.length + ')' : '') + '</button>'
					+ '</div>'
					: '')
				+ '<div class="dbx-cu-sides small">'
				+   sideHeader(leftRole, 'text-bg-secondary', leftPath)
				+   '<div></div>'
				+   sideHeader('Result', 'text-bg-success', pathIn(state.confDir, outName),
						'<span class="badge text-bg-warning">not saved yet</span>' + (state.manualEdited ? ' <span class="badge text-bg-info">with your changes</span>' : ''))
				+ '</div>'
				+ '<div class="small text-muted mb-1">Result = ' + (state.mode === 'create' ? 'a new file: ' + (hasCurrent ? 'the settings of the seed file' : 'the template') : 'your file after the upgrade: your settings')
				+   ' in the layout of the template ' + codeFile(p.templateFile, 'tpl') + '. Red = not in the result, green = new in the result.'
				+   (split ? (can ? ' Use <i class="fa fa-arrow-right"></i> to copy a change from the left into the result.' : ' <i class="fa fa-lock"></i> ' + esc(NO_EDIT_REASON) + '.') : '')
				+ '</div>'
				+ '<div class="dbx-confupd-diff dbx-cu-diff-box"' + (keep ? ' style="min-height:' + Math.round(keep.height) + 'px;"' : '') + '><div class="p-3 text-muted small"><i class="fa fa-spinner fa-spin"></i> Rendering the diff...</div></div>');

			var box = $el('dbx-cu-diff-box')[0];
			if (keep)
				$wsModal.find('.modal-body').scrollTop(keep.body);   // the same place while it renders (the box keeps its height)
			if (split)
				renderSideBySide(box, leftTxt, resultText(), state.diffContext, jumpToKey, can, keep);
			else
				drawVisualDiff(box, leftRole + ': ' + (useTpl ? p.templateFile : p.currentFile), 'Result', stripVolatileHeaderMeta(leftTxt), stripVolatileHeaderMeta(resultText()), 'unified', state.diffContext, jumpToKey);
		}

		function renderBackupDiffContent()
		{
			var b = state.backupData;
			if (!b)
				return;

			var banners = '';
			if (b.secretsMasked)
			{
				banners += '<div class="alert alert-info py-1 px-2 small mb-2">'
					+ '<i class="fa fa-lock"></i> <b>Secrets are masked</b> in this diff view (<code>DbxTuneCentral.conf.showSecretsToAdmin = false</code>). Restoring a backup still copies the real unmasked file on the server.'
					+ '</div>';
			}
			$el('dbx-cu-ws-banners').html(banners);
			$el('dbx-cu-ws-status').html('Comparing backup <code' + titleAttr(b.backupPath) + '>' + esc(b.backup) + '</code> &rarr; current <code' + titleAttr(b.filePath) + '>' + esc(b.file) + '</code>');

			var html = ''
				+ '<div class="d-flex flex-wrap align-items-center gap-2 mb-2 small">'
				+   '<span class="fw-semibold">Context:</span>'
				+   '<div class="btn-group btn-group-sm" role="group">'
				+     '<button type="button" class="btn ' + (state.diffContext === '3' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-bakctx" data-ctx="3">3 lines</button>'
				+     '<button type="button" class="btn ' + (state.diffContext === '10' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-bakctx" data-ctx="10">10 lines</button>'
				+     '<button type="button" class="btn ' + (state.diffContext === 'all' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-bakctx" data-ctx="all">Full file</button>'
				+   '</div>'
				+   '<div class="btn-group btn-group-sm ms-auto" role="group">'
				+     '<button type="button" class="btn ' + (state.diffFormat === 'split' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-bakfmt" data-fmt="split">Side by side</button>'
				+     '<button type="button" class="btn ' + (state.diffFormat === 'unified' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-bakfmt" data-fmt="unified">Unified</button>'
				+   '</div>'
				+ '</div>'
				+ '<div class="small text-muted mb-1">Left: Backup <code' + titleAttr(b.backupPath) + '>' + esc(b.backup) + '</code> &middot; Right: Current <code' + titleAttr(b.filePath) + '>' + esc(b.file) + '</code></div>'
				+ '<div class="dbx-confupd-diff dbx-cu-diff-box"></div>';

			$el('dbx-cu-ws-body').html(html);
			drawVisualDiff($el('dbx-cu-diff-box')[0], b.backup, b.file, b.backupText || '', b.currentText || '', state.diffFormat, state.diffContext, null);
		}

		function stripVolatileHeaderMeta(txt)
		{
			return txt.split('\n').filter(function(line)
			{
				return !/^\s*#+\s*(Last save time:|Updated by dbxConfUpdate:)/.test(line);
			}).join('\n');
		}

		// -----------------------------------------------------------------
		// Structured Summary Tab
		// -----------------------------------------------------------------
		function renderSummaryPane()
		{
			var p = state.preview;
			if (!p)
				return;

			var $pane = $el('dbx-cu-pane-summary');
			var changes = p.changes || [];
			var html = '';

			if (p.addedSections && p.addedSections.length > 0)
			{
				html += '<div class="mb-3">'
					+ '<h6 class="fw-bold mb-1"><span class="badge text-bg-primary me-1">' + p.addedSections.length + '</span> New Sections / CounterModels in Release Template</h6>'
					+ '<div class="d-flex flex-wrap gap-1">';
				p.addedSections.forEach(function(sec)
				{
					html += '<span class="badge text-bg-light border text-dark font-monospace">+' + esc(sec) + '</span>';
				});
				html += '</div></div>';
			}

			html += buildChangeGroupTable(
				'Customer Settings Preserved',
				'success',
				changes.filter(function(c) { return c.type === 'KEPT_CUSTOM' || c.type === 'UNCOMMENTED_CUSTOM' || c.type === 'COMMENTED_BY_USER' || c.type === 'INSERTED_CUSTOM'; }),
				'tpl-mrg');

			html += buildChangeGroupTable(
				'Same as the Default (left commented out, they follow the application default)',
				'secondary',
				changes.filter(function(c) { return c.type === 'DEFAULT_LEFT_COMMENTED'; }),
				'cur-mrg');

			html += buildChangeGroupTable(
				'Template Tier Preset Adjustments (' + esc(p.currentTier || '') + ' -> ' + esc(p.templateTier || '') + ')',
				'info',
				changes.filter(function(c) { return c.type === 'TIER_PRESET_APPLIED'; }),
				'cur-mrg');

			html += buildChangeGroupTable(
				'Unmatched / Deprecated CounterModel Keys',
				'warning',
				changes.filter(function(c) { return c.type === 'UNMATCHED_DEPRECATED'; }),
				'tpl-mrg');

			html += buildChangeGroupTable(
				'New Active Keys Added from Release Template',
				'primary',
				changes.filter(function(c) { return c.type === 'ADDED_ACTIVE_KEY'; }),
				'cur-mrg');

			var addedComm = (p.counts && p.counts.addedCommentedKeys) || 0;
			if (addedComm > 0)
			{
				html += '<div class="small text-muted mt-2"><i class="fa fa-info-circle"></i> Plus <b>' + addedComm + '</b> new commented documentation/default property line(s) added from the template (visible in the Visual Diff tab).</div>';
			}

			if (!html)
			{
				html = '<div class="text-muted small py-2">No property differences vs stock template.</div>';
			}
			else
			{
				html = '<div class="small text-muted mb-2">Click any property key below to jump directly to it in the <b>Visual Diff</b> tab.</div>' + html;
			}

			$pane.html(html);
		}

		function buildChangeGroupTable(title, badgeColor, list, preferredDiffSrc)
		{
			if (!list || list.length === 0)
				return '';

			var typeLabels = {
				'KEPT_CUSTOM':          '<span class="badge text-bg-success">Modified</span>',
				'UNCOMMENTED_CUSTOM':   '<span class="badge text-bg-success">Uncommented</span>',
				'COMMENTED_BY_USER':    '<span class="badge text-bg-secondary">Kept Commented</span>',
				'DEFAULT_LEFT_COMMENTED': '<span class="badge text-bg-secondary" title="Your value is the application default: the template line is kept (commented out)">Default &rarr; Commented</span>',
				'INSERTED_CUSTOM':      '<span class="badge text-bg-info">Custom Key</span>',
				'UNMATCHED_DEPRECATED': '<span class="badge text-bg-warning">Unmatched CM</span>',
				'TIER_PRESET_APPLIED':  '<span class="badge text-bg-primary">Tier Preset</span>',
				'ADDED_ACTIVE_KEY':     '<span class="badge text-bg-primary">New Active</span>'
			};

			var html = '<div class="mb-3">'
				+ '<h6 class="fw-bold mb-1"><span class="badge text-bg-' + badgeColor + ' me-1">' + list.length + '</span> ' + esc(title) + '</h6>'
				+ '<div style="max-height:32vh; overflow:auto;">'
				+ '<table class="table table-sm table-bordered table-hover mb-0 small" style="white-space:nowrap;">'
				+ '<thead class="table-light"><tr><th title="What the upgrade does with the property">Kind</th><th title="The property key">Property Key</th><th title="The value in your file now">Current Value</th><th title="The default value in the release template">Template Default</th><th title="Why, or where it goes in the result">Notes</th></tr></thead><tbody>';

			list.forEach(function(item)
			{
				html += '<tr>'
					+ '<td>' + (typeLabels[item.type] || esc(item.type)) + '</td>'
					+ '<td><a href="#" class="dbx-confupd-key-link dbx-cu-jump-key" data-key="' + esc(item.key) + '" data-src="' + esc(preferredDiffSrc) + '">' + esc(item.key) + '</a></td>'
					+ '<td class="font-monospace">' + (item.currentValue !== null && item.currentValue !== undefined ? esc(item.currentValue) : '<span class="text-muted">-</span>') + '</td>'
					+ '<td class="font-monospace">' + (item.templateValue !== null && item.templateValue !== undefined ? esc(item.templateValue) : '<span class="text-muted">-</span>') + '</td>'
					+ '<td class="text-muted">' + esc(item.detail || '') + '</td>'
					+ '</tr>';
			});

			html += '</tbody></table></div></div>';
			return html;
		}

		// -----------------------------------------------------------------
		// Merged Result / Optional Inline CodeMirror Editor Tab
		// -----------------------------------------------------------------
		function destroyCodeMirror()
		{
			if (state.cmInstance)
			{
				try { state.cmInstance.toTextArea(); } catch (e) {}
				state.cmInstance = null;
			}
		}

		function renderMergedPane()
		{
			var p = state.preview;
			if (!p)
				return;

			destroyCodeMirror();
			var $pane = $el('dbx-cu-pane-merged');
			var txt   = resultText();
			var head = '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
				+ '<span class="small text-muted">' + (state.editEnabled
					? '<i class="fa fa-pencil text-warning"></i> You are editing the result: it is written when you press <b>' + (state.mode === 'create' ? 'Create Config File' : 'Apply') + '</b>.'
					: 'The complete result (' + toLines(txt).lines.length + ' lines)' + (state.manualEdited ? ', with your changes.' : ', as the template merge made it.')) + '</span>'
				+ '<div class="ms-auto d-flex gap-2">'
				+   (state.editEnabled ? '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-props" title="Search the property dictionary: keys and descriptions, Insert (Ctrl+Shift+Space)"><i class="fa fa-book"></i> Properties</button>' : '')
				+   (state.manualEdited ? '<button type="button" class="btn btn-sm btn-outline-secondary dbx-cu-discard-edit"><i class="fa fa-undo"></i> Discard all your changes</button>' : '')
				+   (state.editEnabled ? '' : (canEditResult()
						? '<button type="button" class="btn btn-sm btn-outline-primary dbx-cu-enable-edit"><i class="fa fa-pencil"></i> Edit the result</button>'
						: '<button type="button" class="btn btn-sm btn-outline-secondary" disabled title="' + esc(NO_EDIT_REASON) + '"><i class="fa fa-lock"></i> Editing disabled (secrets masked)</button>'))
				+ '</div>'
				+ '</div>';

			if (!state.editEnabled)
			{
				$pane.html(head + '<pre class="dbx-confupd-raw-pre">' + esc(txt) + '</pre>');
				return;
			}

			$pane.html(head + '<div class="dbx-confupd-cm-wrap"><textarea class="dbx-cu-cm-textarea"></textarea></div>'
				+ '<div class="small text-muted mt-1">' + ASSIST_HELP + '</div>');
			var ta = $pane.find('.dbx-cu-cm-textarea')[0];
			ta.value = txt;
			loadCodeMirrorLibs().then(function()
			{
				if (!state.editEnabled || !document.body.contains(ta))
					return;
				state.cmInstance = window.CodeMirror.fromTextArea(ta, {
					mode:            'dbx-properties',
					theme:           isDarkTheme() ? 'material-darker' : 'default',
					lineNumbers:     true,
					styleActiveLine: true,
					indentUnit:      4,
					lineWrapping:    false
				});
				state.cmInstance.on('change', function() { setResult(normNl(state.cmInstance.getValue()), { from: 'editor' }); });
				state.assist = attachPropertyAssist(state.cmInstance, catalogTool(p.templateFile));
				state.assist.setButton($pane.find('.dbx-cu-props'));
			});
		}

		// -----------------------------------------------------------------
		// Write Operations: Apply (Upgrade / Create), Upgrade All, Restore Backup
		// -----------------------------------------------------------------
		function executeApply()
		{
			var p = state.preview;
			if (!p)
				return;
			if (state.editEnabled && state.cmInstance && !confirmValueProblems(state.assist))
				return;

			var targetName = (state.mode === 'create') ? ($el('dbx-cu-inp-out').val() || '').trim() : state.currentFile;
			if (state.mode === 'create')
			{
				state.outputFile = targetName;
				if (!targetName)
				{
					alert('Please enter a new config filename ending with .conf (for example: ase.DEV_SMALL.conf).');
					$el('dbx-cu-inp-out').focus();
					return;
				}
				if (!/^[A-Za-z0-9_.-]+\.conf$/.test(targetName))
				{
					alert("Filename must contain only letters, digits, '.', '_', '-' and end with '.conf'.");
					$el('dbx-cu-inp-out').focus();
					return;
				}
				if (findFileMeta(targetName) && !state.forceOverwrite)
				{
					alert("File '" + targetName + "' already exists in " + state.confDir + ".\n\nCheck 'Overwrite if file already exists' if you want to replace it.");
					return;
				}
			}
			else
			{
				var confirmMsg = "Upgrade '" + state.currentFile + "' using template '" + state.templateFile + "'"
					+ (state.manualEdited ? " (with your changes)" : "")
					+ "?\n\n"
					+ (state.createBackup ? "A timestamped .bak backup will be saved in conf/backup/ first." : "WARNING: Backup creation is unchecked!");
				if (!confirm(confirmMsg))
					return;
			}

			var payload = {
				mode:           state.mode,
				current:        state.currentFile || null,
				template:       state.templateFile,
				output:         state.mode === 'create' ? targetName : null,
				keepCmPersist:  state.keepCmPersist,
				resetCmPersist: state.resetCmPersist,
				backup:         state.createBackup,
				force:          state.forceOverwrite || state.manualEdited,
				editedContent:  state.manualEdited ? resultText() : null
			};

			$el('dbx-cu-btn-apply').prop('disabled', true);
			$.ajax({
				url:         API_URL + '?op=apply',
				method:      'POST',
				contentType: 'application/json',
				data:        JSON.stringify(payload),
				dataType:    'json',
				success: function(res)
				{
					var note = '<b>' + esc(res.message || 'Saved.') + '</b> '
						+ '<span class="text-muted">(Collectors running with <code>--reconfigure</code> pick up dynamic CM settings automatically; restart collectors or DbxCentral for startup-only settings.)</span>';
					showTopMsg(note, false);
					state.editEnabled  = false;
					state.manualEdited = false;
					state.resultText   = null;
					state.undo         = [];

					var savedFile = res.outputFile || targetName;
					loadList(true, function()
					{
						openUpgradeWorkspace(savedFile);
					});
				},
				error: function(xhr)
				{
					$el('dbx-cu-btn-apply').prop('disabled', false);
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					showTopMsg('Save failed: ' + esc(msg), true);
				}
			});
		}

		function executeUpgradeAll()
		{
			var outdated = state.files.filter(function(f) { return f.status === 'NEEDS_UPDATE'; });
			if (outdated.length === 0)
				return;

			var namesList = outdated.map(function(f) { return '  - ' + f.name + '  (<- ' + f.matchedTemplate + ')'; }).join('\n');
			if (!confirm('Upgrade ' + outdated.length + ' outdated config file(s) in ' + state.confDir + '?\n\n'
					+ namesList + '\n\nTimestamped .bak backups will be saved in conf/backup/ for every file.'))
			{
				return;
			}

			$el('dbx-cu-upgrade-all').prop('disabled', true);
			$.ajax({
				url:         API_URL + '?op=upgradeAll',
				method:      'POST',
				contentType: 'application/json',
				data:        JSON.stringify({ backup: true }),
				dataType:    'json',
				success: function(res)
				{
					$el('dbx-cu-upgrade-all').prop('disabled', false);
					showTopMsg('<b>' + esc(res.message || 'Upgraded all outdated files.') + '</b>', false);
					loadList(true, function()
					{
						if (state.wsOpen && state.mode === 'upgrade' && state.currentFile)
							loadPreview();
					});
				},
				error: function(xhr)
				{
					$el('dbx-cu-upgrade-all').prop('disabled', false);
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					showTopMsg('Batch upgrade failed: ' + esc(msg), true);
				}
			});
		}

		function executeRestoreBackup()
		{
			if (!state.currentFile || !state.backupFile)
				return;

			if (!confirm("Restore '" + state.currentFile + "' from backup '" + state.backupFile + "'?\n\n"
					+ "The current '" + state.currentFile + "' will first be backed up as a '.pre-restore.bak' file in conf/backup/."))
			{
				return;
			}

			$el('dbx-cu-btn-restore').prop('disabled', true);
			$.ajax({
				url:         API_URL + '?op=restoreBackup',
				method:      'POST',
				contentType: 'application/json',
				data:        JSON.stringify({ file: state.currentFile, backup: state.backupFile, location: state.backupLocation }),
				dataType:    'json',
				success: function(res)
				{
					showTopMsg('<b>' + esc(res.message || 'Backup restored.') + '</b>', false);
					var restoredFile = state.currentFile;
					loadList(true, function()
					{
						openUpgradeWorkspace(restoredFile);
					});
				},
				error: function(xhr)
				{
					$el('dbx-cu-btn-restore').prop('disabled', false);
					var msg = (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status);
					showTopMsg('Restore failed: ' + esc(msg), true);
				}
			});
		}

		// -----------------------------------------------------------------
		// Plain files: conf/SERVER_LIST and bin/start_*.sh|bat (edited in the editFile() modal, as from the "DBMS Servers" card)
		// -----------------------------------------------------------------
		function renderPlainTable()
		{
			var $box = $el('dbx-cu-plain');
			if (state.plainFiles.length === 0)
			{
				$box.empty();
				return;
			}

			var rows = '';
			state.plainFiles.forEach(function(f)
			{
				var baks = f.backups || [];
				rows += '<tr>'
					+ '<td><div class="btn-group btn-group-sm">'
					+   '<button type="button" class="btn btn-outline-primary dbx-cu-plain-open" data-file="' + esc(f.id) + '"><i class="fa fa-pencil"></i> Edit / Diff</button>'
					+   (baks.length > 0
						? '<button type="button" class="btn btn-outline-secondary dbx-cu-plain-open" data-file="' + esc(f.id) + '" data-compare="bak:' + esc((baks[0].location || 'backup') + ':' + baks[0].name) + '" title="Compare with the .bak backups"><i class="fa fa-history"></i> Backups (' + baks.length + ')</button>'
						: '')
					+ '</div></td>'
					+ '<td><code' + titleAttr(f.path) + '>' + esc(f.id) + '</code></td>'
					+ '<td>' + (f.template ? '<code' + titleAttr(f.templatePath) + '>' + esc(f.template) + '</code>' : '<span class="text-muted">-</span>') + '</td>'
					+ '<td class="text-end small">' + esc(humanBytes(f.size)) + '</td>'
					+ '<td class="small">' + esc(f.lastModified || '') + '</td>'
					+ '</tr>';
			});

			$box.html(
				  '<div class="small fw-semibold mb-1">SERVER_LIST and start scripts '
				+   '<span class="fw-normal text-muted">&mdash; DbxCentral starts the collectors from these (see the "DBMS Servers" section). A save keeps a timestamped <code>.bak</code>.</span></div>'
				+ '<div style="width:100%; overflow-x:auto;">'
				+ '<table class="table table-sm table-bordered table-hover align-middle mb-0" style="width:100%; white-space:nowrap;">'
				+   '<thead class="table-light"><tr><th title="Edit the file (a save keeps a timestamped .bak), or compare it with its .bak backups">Actions</th><th title="SERVER_LIST, or a start script in ~/.dbxtune/dbxc">File</th><th title="The template of this file shipped with the release">Shipped Template</th><th class="text-end" title="File size">Size</th><th title="When the file was last changed">Last Modified</th></tr></thead>'
				+   '<tbody>' + rows + '</tbody>'
				+ '</table></div>');
		}


		// A plain file was saved in the editFile() modal (from here or the "DBMS Servers" card): new size, date, backups
		$(document).on('dbxConfFileSaved', function() { loadList(true); });

		// -----------------------------------------------------------------
		// Event Delegation
		// -----------------------------------------------------------------
		$ev.on('click', '.dbx-cu-plain-open', function()
		{
			editFile($(this).attr('data-file'), { compare: $(this).attr('data-compare') || null });
		});
		$ev.on('click', '.dbx-cu-refresh', function() { loadList(true); });
		$ev.on('click', '.dbx-cu-new', function() { openCreateWorkspace(''); });
		$ev.on('click', '.dbx-cu-upgrade-all', function() { executeUpgradeAll(); });
		$ev.on('input', '.dbx-cu-filter', function() { renderFileTable(); });

		$ev.on('click', '.dbx-cu-act-inspect', function() { openUpgradeWorkspace($(this).attr('data-file')); });
		$ev.on('click', '.dbx-cu-act-derive',  function() { openCreateWorkspace($(this).attr('data-file')); });
		$ev.on('click', '.dbx-cu-act-edit',    function() { editFile('conf/' + $(this).attr('data-file'), {}); });   // the list is reloaded on 'dbxConfFileSaved'
		$ev.on('click', '.dbx-cu-act-backups', function() { openBackupWorkspace($(this).attr('data-file')); });


		$ev.on('click', '.dbx-cu-mode-btn', function()
		{
			var newMode = $(this).attr('data-mode');
			if (newMode === state.mode) return;
			if (newMode === 'upgrade')
				openUpgradeWorkspace(state.currentFile || (state.files[0] && state.files[0].name) || '');
			else if (newMode === 'create')
				openCreateWorkspace(state.currentFile);
			else if (newMode === 'backup')
				openBackupWorkspace(state.currentFile);
		});

		$ev.on('change', '.dbx-cu-sel-cur', function()
		{
			if (!guardUnsavedManualEdits())
			{
				$(this).val(state.currentFile);
				return;
			}
			var val = $(this).val() || '';
			if (state.mode === 'backup')
			{
				openBackupWorkspace(val);
				return;
			}
			state.currentFile = val;
			var meta = val ? findFileMeta(val) : null;
			if (state.mode === 'upgrade' && meta && meta.matchedTemplate)
			{
				state.templateFile = meta.matchedTemplate;
				$el('dbx-cu-sel-tpl').val(state.templateFile);
			}
			$el('dbx-cu-view-cur').prop('disabled', !val);
			$el('dbx-cu-edit-cur').prop('disabled', !val);
			renderFileTable();
			loadPreview();
		});

		// the eye buttons: view the selected file / template as the preview has it
		$ev.on('click', '.dbx-cu-view', function()
		{
			var p   = state.preview;
			var cur = $(this).data('which') === 'cur';
			var name = cur ? state.currentFile : state.templateFile;
			if (!name)
				return;
			if (!p || (cur ? p.currentFile : p.templateFile) !== name)
			{
				alert('The file is still loading, try again in a moment.');
				return;
			}
			var path = cur
				? ((findFileMeta(name) || {}).path || pathIn(state.confDir, name))
				: (((state.templates || []).filter(function(t) { return t.name === name; })[0] || {}).path || pathIn(state.templateDir, name));
			viewFile(path, name, normNl(cur ? p.currentText : p.templateText));
		});

		// edit the current file as it is: afterwards the preview is made again from what is on disk
		$ev.on('click', '.dbx-cu-edit-cur', function()
		{
			var name = state.currentFile;
			if (!name || !guardUnsavedManualEdits())
				return;
			editFile('conf/' + name, {
				onClose: function(savedCount)
				{
					// the new backup(s) in "Backups (n)", and a new preview
					if (savedCount > 0 && state.currentFile === name && $wsModal.hasClass('show'))
						loadList(true, function() { renderWorkspaceShell(); loadPreview(); });
				}
			});
		});

		$ev.on('change', '.dbx-cu-sel-tpl', function()
		{
			if (!guardUnsavedManualEdits())
			{
				$(this).val(state.templateFile);
				return;
			}
			state.templateFile = $(this).val() || '';
			if (state.mode === 'create')
			{
				var curOut = ($el('dbx-cu-inp-out').val() || '').trim();
				if (!curOut || curOut === state.outputFile)
				{
					state.outputFile = suggestNewConfFilename(state.currentFile, state.templateFile);
					$el('dbx-cu-inp-out').val(state.outputFile);
				}
			}
			loadPreview();
		});

		$ev.on('change', '.dbx-cu-sel-bak', function()
		{
			var raw = $(this).val() || '';
			var colon = raw.indexOf(':');
			if (colon > 0)
			{
				state.backupLocation = raw.substring(0, colon);
				state.backupFile     = raw.substring(colon + 1);
				loadBackupDiff();
			}
		});

		$ev.on('input', '.dbx-cu-inp-out', function()
		{
			state.outputFile = ($(this).val() || '').trim();
			$(this).attr('title', pathIn(state.confDir, state.outputFile));
			// the new name in the outcome line and in the "Result" column header
			renderOutcome();
			var rp = $el('dbx-cu-sides').find('.dbx-cu-path').last();
			rp.attr('title', pathIn(state.confDir, state.outputFile)).find('bdi').text(pathIn(state.confDir, state.outputFile));
		});

		$ev.on('change', '.dbx-cu-chk-keepcm', function()
		{
			if (!guardUnsavedManualEdits()) { $(this).prop('checked', state.keepCmPersist); return; }
			state.keepCmPersist = $(this).is(':checked');
			if (state.keepCmPersist && state.resetCmPersist)
			{
				state.resetCmPersist = false;
				$el('dbx-cu-chk-resetcm').prop('checked', false);
			}
			loadPreview();
		});

		$ev.on('change', '.dbx-cu-chk-resetcm', function()
		{
			if (!guardUnsavedManualEdits()) { $(this).prop('checked', state.resetCmPersist); return; }
			state.resetCmPersist = $(this).is(':checked');
			if (state.resetCmPersist && state.keepCmPersist)
			{
				state.keepCmPersist = false;
				$el('dbx-cu-chk-keepcm').prop('checked', false);
			}
			loadPreview();
		});

		$ev.on('change', '.dbx-cu-chk-bak', function()
		{
			state.createBackup = $(this).is(':checked');
		});

		$ev.on('change', '.dbx-cu-chk-force', function()
		{
			state.forceOverwrite = $(this).is(':checked');
			updateApplyButtonState();
		});

		$ev.on('click', '.dbx-cu-subtabs .nav-link', function(e)
		{
			e.preventDefault();
			var tab = $(this).attr('data-tab');
			if (!tab || tab === state.activeTab) return;
			state.activeTab = tab;
			$el('dbx-cu-subtabs').find('.nav-link').removeClass('active');
			$(this).addClass('active');
			$ev.find('.dbx-cu-tab-pane').hide();
			$el('dbx-cu-pane-' + tab).show();

			if (tab === 'diff')
				renderDiffPane();
			else if (tab === 'props')
				renderPropsPane();
			else if (tab === 'merged')
				renderMergedPane();
		});

		// Visual Diff: the copy arrows, navigation, undo
		$ev.on('click', '.dbx-sbs-copy', function() { copyBlock(parseInt($(this).attr('data-blk'), 10)); });
		$ev.on('click', '.dbx-cu-prevchg', function() { gotoBlock(-1); });
		$ev.on('click', '.dbx-cu-nextchg', function() { gotoBlock(+1); });
		$ev.on('click', '.dbx-cu-undo',    function() { undoResult(); });

		// Properties: pick a value, take all, filter
		$ev.on('change', '.dbx-cu-pick', function()
		{
			pickProps([$(this).closest('tr').attr('data-key')], $(this).attr('data-pick'));
		});
		$ev.on('click', '.dbx-cu-takeall', function() { pickProps(null, $(this).attr('data-pick')); });
		$ev.on('click', '.dbx-cu-propall', function() { state.propAll = $(this).attr('data-all') === 'true'; renderPropsPane(); });
		$ev.on('input', '.dbx-cu-propfilter', function()
		{
			state.propFilter = $(this).val();
			var pos = this.selectionStart;
			renderPropsPane();
			var inp = $el('dbx-cu-propfilter')[0];
			if (inp) { inp.focus(); inp.setSelectionRange(pos, pos); }
		});

		$ev.on('click', '.dbx-cu-diffsrc', function()
		{
			state.diffSource = $(this).attr('data-src');
			renderDiffPane();
		});
		$ev.on('click', '.dbx-cu-diffctx', function()
		{
			state.diffContext = $(this).attr('data-ctx');
			setSavedPref(STORAGE_DIFF_CONTEXT, state.diffContext);
			renderDiffPane();
		});
		$ev.on('click', '.dbx-cu-difffmt', function()
		{
			state.diffFormat = $(this).attr('data-fmt');
			setSavedPref(STORAGE_DIFF_FORMAT, state.diffFormat);
			renderDiffPane();
		});

		$ev.on('click', '.dbx-cu-bakctx', function()
		{
			state.diffContext = $(this).attr('data-ctx');
			setSavedPref(STORAGE_DIFF_CONTEXT, state.diffContext);
			renderBackupDiffContent();
		});
		$ev.on('click', '.dbx-cu-bakfmt', function()
		{
			state.diffFormat = $(this).attr('data-fmt');
			setSavedPref(STORAGE_DIFF_FORMAT, state.diffFormat);
			renderBackupDiffContent();
		});

		$ev.on('click', '.dbx-cu-jump-key', function(e)
		{
			e.preventDefault();
			var key = $(this).attr('data-key');
			var src = $(this).attr('data-src');
			if (src && (src !== 'cur-mrg' || (state.preview && state.preview.currentFile)))
				state.diffSource = src;
			state.activeTab = 'diff';
			$el('dbx-cu-subtabs').find('.nav-link').removeClass('active');
			$el('dbx-cu-subtabs').find('[data-tab="diff"]').addClass('active');
			$ev.find('.dbx-cu-tab-pane').hide();
			$el('dbx-cu-pane-diff').show();
			renderDiffPane(key);
		});

		$ev.on('click', '.dbx-cu-enable-edit', function()
		{
			state.editEnabled = true;
			renderMergedPane();
		});

		$ev.on('click', '.dbx-cu-discard-edit', function()
		{
			if (state.manualEdited && !confirm('Discard all your changes and go back to the result of the template merge?'))
				return;
			state.editEnabled = false;
			state.undo        = [];
			setResult(baseMergedText(), {});
		});

		$ev.on('click', '.dbx-cu-btn-apply',   function() { executeApply(); });
		$ev.on('click', '.dbx-cu-btn-restore', function() { executeRestoreBackup(); });

		// Initial load + support deep-link '/admin/admin.html?confFile=<name>#dbx-conf-files'
		loadList(false, function()
		{
			var params = new URLSearchParams(window.location.search || '');
			var deepConf = params.get('confFile');
			if (deepConf && findFileMeta(deepConf))
			{
				var $card = $('#dbx-conf-files');
				if ($card.length > 0)
				{
					if (typeof window.dbxFoldCard === 'function')
						window.dbxFoldCard($card, false);
					else
						$card.removeClass('dbx-folded');
				}
				openUpgradeWorkspace(deepConf);
			}
		});
	}

	return {
		init:       init,
		editFile:   editFile,
		modalFrame: modalFrame   // also used by the Log Levels dialog on admin.html
	};
})();

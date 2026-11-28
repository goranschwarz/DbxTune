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
					return loadScriptOnce(CM_ACTIVE_JS_URL, function() { return true; });
				})
				.catch(function(err) { _cmLibsPromise = null; throw err; });
		}
		return _cmLibsPromise;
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
			+ '.dbx-confupd-key-link:hover { text-decoration: underline; }';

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
			return files.map(function(f)
			{
				return '<option value="' + esc(f.id) + '"' + (f.id === st.file ? ' selected' : '') + '>' + esc(f.id) + '</option>';
			}).join('');
		}

		function renderShell()
		{
			$host.html(
				  '<div class="small text-muted mb-2 dbx-pfe-status" style="word-break:break-all;"></div>'
				+ '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
				+   '<label class="small fw-semibold">File:</label>'
				+   '<select class="form-select form-select-sm dbx-pfe-sel" style="width:auto; max-width:100%;">' + fileOptions() + '</select>'
				+   '<label class="small fw-semibold ms-1">Compare with:</label>'
				+   '<select class="form-select form-select-sm dbx-pfe-cmp" style="width:auto; max-width:100%;"></select>'
				+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-pfe-usebak" style="display:none;" title="Put the text of this backup in the editor (then Save to restore it)"><i class="fa fa-undo"></i> Use this backup in the editor</button>'
				+   '<span class="dbx-pfe-dirty" style="display:none;"><span class="badge text-bg-warning"><i class="fa fa-pencil"></i> Unsaved changes</span></span>'
				+   '<button type="button" class="btn btn-sm btn-outline-secondary ms-auto dbx-pfe-reload" title="Read the file from disk again"><i class="fa fa-refresh"></i> Reload</button>'
				+   '<button type="button" class="btn btn-sm btn-primary dbx-pfe-save"><i class="fa fa-save"></i> Save (keeps a .bak)</button>'
				+ '</div>'
				+ '<div class="dbx-pfe-msg"></div>'
				+ '<div class="dbx-pfe-banners"></div>'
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

			var pr = st.problems;
			if (pr && pr.problems && pr.problems.length > 0)
			{
				var hasErr = pr.problems.some(function(p) { return p.error; });
				banners += '<div class="alert ' + (hasErr ? 'alert-danger' : 'alert-warning') + ' py-1 px-2 small mb-2"><b>'
					+ (hasErr ? '<i class="fa fa-times-circle"></i> Not saved: ' : '<i class="fa fa-exclamation-triangle"></i> Saved, but check: ')
					+ '</b><ul class="mb-0 ps-3">';
				pr.problems.slice().sort(function(a, b) { return (b.error ? 1 : 0) - (a.error ? 1 : 0) || a.lineNo - b.lineNo; }).forEach(function(p)
				{
					banners += '<li>' + (p.error ? '<span class="badge text-bg-danger">error</span> ' : '<span class="badge text-bg-warning">warning</span> ')
						+ (p.lineNo ? '<a href="#" class="dbx-pfe-gotoline" data-line="' + p.lineNo + '">line ' + p.lineNo + '</a>: ' : '')
						+ esc(p.message) + '</li>';
				});
				banners += '</ul></div>';
			}
			$e('dbx-pfe-banners').html(banners);
		}

		function renderCompareOptions()
		{
			var d = st.data;
			var opts2 = '<option value="saved">The saved file (on disk)</option>';
			if (d.templateName)
				opts2 += '<option value="template">Shipped template: ' + esc(d.templateName) + '</option>';
			(d.backups || []).forEach(function(b)
			{
				var val = 'bak:' + (b.location || 'backup') + ':' + b.name;
				opts2 += '<option value="' + esc(val) + '">Backup: ' + esc(b.name) + ' (' + esc(b.lastModified) + ')</option>';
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
			renderCompareOptions();
			renderBanners();

			$e('dbx-pfe-body').html(
				  '<ul class="nav nav-tabs nav-tabs-sm mb-2 dbx-pfe-tabs">'
				+   '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (st.tab === 'edit' ? 'active' : '') + '" href="#" data-tab="edit"><i class="fa fa-pencil"></i> Edit</a></li>'
				+   '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (st.tab === 'diff' ? 'active' : '') + '" href="#" data-tab="diff"><i class="fa fa-columns"></i> Visual Diff</a></li>'
				+ '</ul>'
				+ '<div class="dbx-pfe-pane-edit" style="' + (st.tab === 'edit' ? '' : 'display:none;') + '"><div class="dbx-confupd-cm-wrap"><textarea class="dbx-pfe-ta"></textarea></div></div>'
				+ '<div class="dbx-pfe-pane-diff" style="' + (st.tab === 'diff' ? '' : 'display:none;') + '"></div>'
			);

			var ta = $e('dbx-pfe-ta')[0];
			ta.value = d.text || '';
			loadCodeMirrorLibs().then(function()
			{
				if (st.destroyed || !document.body.contains(ta))
					return;
				st.cm = window.CodeMirror.fromTextArea(ta, {
					mode:            d.kind === 'serverlist' ? 'dbx-serverlist' : 'dbx-script',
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
				});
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
				$e('dbx-pfe-diff-caption').html('Left: <code>' + esc(leftName) + '</code> &middot; Right: the editor' + (st.dirty ? ' (with your unsaved changes)' : ''));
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

		function save()
		{
			var d = st.data;
			if (!d || d.readOnly)
				return;
			if (!st.dirty && !confirm("No changes in '" + d.name + "'. Save it anyway?"))
				return;

			$e('dbx-pfe-save').prop('disabled', true);
			var savedId = st.file;
			$.ajax({
				url:         API_URL + '?op=plainWrite',
				method:      'POST',
				contentType: 'application/json',
				data:        JSON.stringify({ file: savedId, content: editorText(), expectedLastModifiedMs: d.lastModifiedMs }),
				dataType:    'json',
				success: function(res)
				{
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
					var r = xhr.responseJSON || {};
					st.problems = (r.problems && r.problems.length > 0) ? r : null;
					renderBanners();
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
			if (tab === 'diff')
				renderDiff();
			else if (st.cm)
				st.cm.refresh();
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
		$host.on('click.pfe', '.dbx-pfe-gotoline', function(e)
		{
			e.preventDefault();
			var line = parseInt($(this).attr('data-line'), 10) - 1;
			if (!st.cm || isNaN(line)) return;
			switchTab('edit');
			st.cm.focus();
			st.cm.setCursor({ line: line, ch: 0 });
			st.cm.scrollIntoView({ line: line, ch: 0 }, 120);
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
			return true;
		};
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
	 * Edit conf/SERVER_LIST or a bin/start_*.sh|bat in a modal (Edit + Visual Diff, Save keeps a .bak).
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
			+   '<div class="modal-footer py-1"><button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Close</button></div>'
			+ '</div></div></div>').appendTo(document.body);

		var frame = null;
		var ed    = new PlainFileEditor($m.find('.dbx-pfe-host'), { files: null, onEditorReady: function() { if (frame) frame.fit(); } });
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
			activeTab:      'diff',      // 'diff' | 'summary' | 'merged'
			diffSource:     'cur-mrg',   // 'cur-mrg' | 'tpl-mrg' | 'bak-cur'
			diffFormat:     getSavedPref(STORAGE_DIFF_FORMAT, 'split'),
			diffContext:    getSavedPref(STORAGE_DIFF_CONTEXT, '3'),
			// Optional inline CodeMirror editing
			editEnabled:    false,
			manualEdited:   false,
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
			+       '<th>Config File</th>'
			+       '<th>Matched Release Template</th>'
			+       '<th>Tier</th>'
			+       '<th>Status</th>'
			+       '<th>Summary</th>'
			+       '<th class="text-end">Size</th>'
			+       '<th>Last Modified</th>'
			+       '<th>Actions</th>'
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
			+   '<div class="modal-footer py-1"><button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Close</button></div>'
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
					summaryParts.push('<span class="text-warning"><i class="fa fa-exclamation-triangle"></i> ' + f.warningsCount + ' warning(s)</span>');
				var summaryHtml = summaryParts.length > 0 ? summaryParts.join(' &middot; ') : '<span class="text-muted">Matches stock template</span>';

				var baks = f.backups || [];
				var isSelected = state.wsOpen && state.currentFile === f.name && state.mode !== 'create';
				var trClass = isSelected ? ' class="table-active"' : '';

				var primaryBtnLbl = (f.status === 'NEEDS_UPDATE')
					? '<i class="fa fa-exchange"></i> Diff / Upgrade'
					: (f.status === 'UP_TO_DATE' ? '<i class="fa fa-search"></i> Diff / Inspect' : '<i class="fa fa-columns"></i> Compare...');
				var primaryBtnCls = (f.status === 'NEEDS_UPDATE') ? 'btn-primary' : 'btn-outline-primary';

				rowsHtml += '<tr' + trClass + ' data-file="' + esc(f.name) + '">'
					+ '<td><a href="/conf?name=' + encodeURIComponent(f.name) + '" target="_blank" title="Open formatted viewer in a new tab"><code>' + esc(f.name) + '</code></a></td>'
					+ '<td>' + (f.matchedTemplate ? '<code>' + esc(f.matchedTemplate) + '</code>' : '<span class="text-muted">-</span>') + '</td>'
					+ '<td>' + (f.currentTier ? '<span class="badge text-bg-light border text-dark">' + esc(f.currentTier) + '</span>' : '<span class="text-muted">-</span>') + '</td>'
					+ '<td>' + statusBadge + '</td>'
					+ '<td class="small">' + summaryHtml + '</td>'
					+ '<td class="text-end small">' + esc(humanBytes(f.size)) + '</td>'
					+ '<td class="small">' + esc(f.lastModified || '') + '</td>'
					+ '<td>'
					+   '<div class="btn-group btn-group-sm">'
					+     '<button type="button" class="btn ' + primaryBtnCls + ' dbx-cu-act-inspect" data-file="' + esc(f.name) + '">' + primaryBtnLbl + '</button>'
					+     '<button type="button" class="btn btn-outline-secondary dbx-cu-act-derive" data-file="' + esc(f.name) + '" title="Create a new config file seeded with settings from ' + esc(f.name) + '"><i class="fa fa-clone"></i> Use as Base</button>'
					+     (baks.length > 0
						? '<button type="button" class="btn btn-outline-secondary dbx-cu-act-backups" data-file="' + esc(f.name) + '" title="Compare or restore timestamped .bak backups"><i class="fa fa-history"></i> Backups (' + baks.length + ')</button>'
						: '')
					+   '</div>'
					+ '</td>'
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
			if (state.editEnabled && state.manualEdited)
			{
				return confirm('Discard your manual text edits in the editor?');
			}
			return true;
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
			state.activeTab      = 'diff';
			state.diffSource     = (meta && meta.status === 'UP_TO_DATE') ? 'tpl-mrg' : 'cur-mrg';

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
			state.activeTab      = 'diff';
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
					html += '<option value="' + esc(t.name) + '"' + sel + '>' + esc(t.name + tierSuffix) + '</option>';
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
				html += '<option value="' + esc(f.name) + '"' + sel + '>' + esc(f.name) + (f.currentTier ? ' [' + esc(f.currentTier) + ']' : '') + '</option>';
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
					return '<option value="' + esc(val) + '"' + (val === cur ? ' selected' : '') + '>'
						+ esc(b.name) + ' (' + esc(b.lastModified) + ', ' + esc(humanBytes(b.size)) + ')</option>';
				}).join('');

				controlsHtml = ''
					+ '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
					+   '<label class="small fw-semibold">Config File:</label>'
					+   '<select class="form-select form-select-sm dbx-cu-sel-cur" style="width:auto;">' + buildCurrentFileSelectOptions(state.currentFile, false) + '</select>'
					+   '<label class="small fw-semibold ms-2">Backup (.bak):</label>'
					+   '<select class="form-select form-select-sm dbx-cu-sel-bak" style="width:auto;">' + bakOpts + '</select>'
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
					+   '<select class="form-select form-select-sm dbx-cu-sel-cur" style="width:auto;">'
					+     buildCurrentFileSelectOptions(state.currentFile, state.mode === 'create')
					+   '</select>'
					+   '<label class="small fw-semibold ms-1">Release Template:</label>'
					+   '<select class="form-select form-select-sm dbx-cu-sel-tpl" style="width:auto;">'
					+     buildTemplateSelectOptions(state.templateFile)
					+   '</select>'
					+   (state.mode === 'create'
						? '<label class="small fw-semibold ms-1">New Filename:</label>'
						  + '<input type="text" class="form-control form-control-sm dbx-cu-inp-out" style="width:230px;" value="' + esc(state.outputFile) + '" placeholder="e.g. ase.DEV_SMALL.conf">'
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

			var navHtml = ''
				+ '<ul class="nav nav-tabs nav-tabs-sm mb-2 dbx-cu-subtabs">'
				+   '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (state.activeTab === 'diff' ? 'active' : '') + '" href="#" data-tab="diff"><i class="fa fa-columns"></i> Visual Diff</a></li>'
				+   '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (state.activeTab === 'summary' ? 'active' : '') + '" href="#" data-tab="summary"><i class="fa fa-list-ul"></i> Structured Summary <span class="badge text-bg-secondary ms-1">' + summaryCountBadge + '</span></a></li>'
				+   '<li class="nav-item"><a class="nav-link py-1 px-3 ' + (state.activeTab === 'merged' ? 'active' : '') + '" href="#" data-tab="merged"><i class="fa fa-file-code-o"></i> Merged Output / Edit'
				+     (state.manualEdited ? ' <span class="badge text-bg-warning">Edited</span>' : '') + '</a></li>'
				+ '</ul>'
				+ '<div class="dbx-cu-tab-pane dbx-cu-pane-diff" style="' + (state.activeTab === 'diff' ? '' : 'display:none;') + '"></div>'
				+ '<div class="dbx-cu-tab-pane dbx-cu-pane-summary" style="' + (state.activeTab === 'summary' ? '' : 'display:none;') + '"></div>'
				+ '<div class="dbx-cu-tab-pane dbx-cu-pane-merged" style="' + (state.activeTab === 'merged' ? '' : 'display:none;') + '"></div>';

			$el('dbx-cu-ws-body').html(navHtml);

			renderDiffPane();
			renderSummaryPane();
			renderMergedPane();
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
				$lbl.text(state.manualEdited ? 'Save Manual Edits' : (p.upToDate && !state.forceOverwrite ? 'Already Up to Date' : 'Apply Upgrade'));
				$el('dbx-cu-ws-status').html(p.upToDate
					? '<span class="badge text-bg-success">UP TO DATE</span> with <code>' + esc(p.templateFile) + '</code>'
					: '<span class="badge text-bg-warning">CHANGES READY</span> vs <code>' + esc(p.templateFile) + '</code>');
			}
			else if (state.mode === 'create')
			{
				$btn.prop('disabled', false);
				$lbl.text(state.manualEdited ? 'Create File (with Manual Edits)' : 'Create Config File');
				$el('dbx-cu-ws-status').html('Creating new config from <code>' + esc(p.templateFile) + '</code>'
					+ (p.currentFile ? ' seeded from <code>' + esc(p.currentFile) + '</code>' : ''));
			}
		}

		function getEffectiveMergedText()
		{
			if (state.cmInstance && state.editEnabled)
				return state.cmInstance.getValue();
			return (state.preview && state.preview.mergedText) ? state.preview.mergedText : '';
		}

		function renderDiffPane(jumpToKey)
		{
			var p = state.preview;
			if (!p)
				return;

			var $pane = $el('dbx-cu-pane-diff');
			var hasCurrent = !!p.currentFile;

			var toolbar = ''
				+ '<div class="d-flex flex-wrap align-items-center gap-2 mb-2 small">'
				+   '<span class="fw-semibold">Compare:</span>'
				+   '<div class="btn-group btn-group-sm" role="group">'
				+     '<button type="button" class="btn ' + (state.diffSource === 'cur-mrg' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-diffsrc" data-src="cur-mrg"'
				+       (!hasCurrent ? ' disabled' : '') + ' title="What changes between your current file and the merged result">Current &rarr; Merged (Upgrade Changes)</button>'
				+     '<button type="button" class="btn ' + (state.diffSource === 'tpl-mrg' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-diffsrc" data-src="tpl-mrg"'
				+       ' title="How the merged file differs from the clean stock release template (highlights all your customizations)">Stock Template &rarr; Merged (My Customizations)</button>'
				+   '</div>'
				+   '<span class="fw-semibold ms-2">Context:</span>'
				+   '<div class="btn-group btn-group-sm" role="group">'
				+     '<button type="button" class="btn ' + (state.diffContext === '3' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-diffctx" data-ctx="3">3 lines</button>'
				+     '<button type="button" class="btn ' + (state.diffContext === '10' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-diffctx" data-ctx="10">10 lines</button>'
				+     '<button type="button" class="btn ' + (state.diffContext === 'all' ? 'btn-secondary' : 'btn-outline-secondary') + ' dbx-cu-diffctx" data-ctx="all">Full file</button>'
				+   '</div>'
				+   '<div class="btn-group btn-group-sm ms-auto" role="group">'
				+     '<button type="button" class="btn ' + (state.diffFormat === 'split' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-difffmt" data-fmt="split">Side by side</button>'
				+     '<button type="button" class="btn ' + (state.diffFormat === 'unified' ? 'btn-primary' : 'btn-outline-secondary') + ' dbx-cu-difffmt" data-fmt="unified">Unified</button>'
				+   '</div>'
				+ '</div>'
				+ '<div class="small text-muted mb-1 dbx-cu-diff-caption"></div>'
				+ '<div class="dbx-confupd-diff dbx-cu-diff-box"><div class="p-3 text-muted small"><i class="fa fa-spinner fa-spin"></i> Rendering visual diff...</div></div>';

			$pane.html(toolbar);

			var mergedTxt = getEffectiveMergedText();
			var leftLabel, rightLabel, leftTxt, rightTxt;
			if (state.diffSource === 'tpl-mrg' || !hasCurrent)
			{
				leftLabel  = 'Template: ' + p.templateFile;
				rightLabel = 'Merged Result';
				leftTxt    = stripVolatileHeaderMeta(p.templateText || '');
				rightTxt   = stripVolatileHeaderMeta(mergedTxt);
				$el('dbx-cu-diff-caption').html('Comparing stock release template <code>' + esc(p.templateFile) + '</code> (left) against merged output (right) &mdash; highlights all customer customizations.');
			}
			else
			{
				leftLabel  = 'Current: ' + p.currentFile;
				rightLabel = 'Merged Result';
				leftTxt    = stripVolatileHeaderMeta(p.currentText || '');
				rightTxt   = stripVolatileHeaderMeta(mergedTxt);
				$el('dbx-cu-diff-caption').html('Comparing current <code>' + esc(p.currentFile) + '</code> (left) against merged output (right) &mdash; highlights what this upgrade adds or changes.');
			}

			drawVisualDiff($el('dbx-cu-diff-box')[0], leftLabel, rightLabel, leftTxt, rightTxt, state.diffFormat, state.diffContext, jumpToKey);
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
			$el('dbx-cu-ws-status').html('Comparing backup <code>' + esc(b.backup) + '</code> &rarr; current <code>' + esc(b.file) + '</code>');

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
				+ '<div class="small text-muted mb-1">Left: Backup <code>' + esc(b.backup) + '</code> &middot; Right: Current <code>' + esc(b.file) + '</code></div>'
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
				'INSERTED_CUSTOM':      '<span class="badge text-bg-info">Custom Key</span>',
				'UNMATCHED_DEPRECATED': '<span class="badge text-bg-warning">Unmatched CM</span>',
				'TIER_PRESET_APPLIED':  '<span class="badge text-bg-primary">Tier Preset</span>',
				'ADDED_ACTIVE_KEY':     '<span class="badge text-bg-primary">New Active</span>'
			};

			var html = '<div class="mb-3">'
				+ '<h6 class="fw-bold mb-1"><span class="badge text-bg-' + badgeColor + ' me-1">' + list.length + '</span> ' + esc(title) + '</h6>'
				+ '<div style="max-height:32vh; overflow:auto;">'
				+ '<table class="table table-sm table-bordered table-hover mb-0 small" style="white-space:nowrap;">'
				+ '<thead class="table-light"><tr><th>Kind</th><th>Property Key</th><th>Current Value</th><th>Template Default</th><th>Notes</th></tr></thead><tbody>';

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

			if (!state.editEnabled)
			{
				var editBtnHtml = p.allowInlineEdit
					? '<button type="button" class="btn btn-sm btn-outline-primary dbx-cu-enable-edit"><i class="fa fa-pencil"></i> Edit Merged Result before Saving</button>'
					: '<button type="button" class="btn btn-sm btn-outline-secondary" disabled title="Disabled while secrets are masked (DbxTuneCentral.conf.showSecretsToAdmin = false)"><i class="fa fa-lock"></i> Inline Edit Disabled (Secrets Masked)</button>';

				$pane.html(
					  '<div class="d-flex align-items-center gap-2 mb-2">'
					+   '<span class="small text-muted">Preview of the complete merged configuration file (' + (p.mergedText ? p.mergedText.split('\n').length : 0) + ' lines).</span>'
					+   '<div class="ms-auto">' + editBtnHtml + '</div>'
					+ '</div>'
					+ '<pre class="dbx-confupd-raw-pre">' + esc(p.mergedText || '') + '</pre>'
				);
			}
			else
			{
				$pane.html(
					  '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
					+   '<span class="small"><i class="fa fa-pencil text-warning"></i> <b>Manual Editor Active:</b> Any edits you make below will be written when you press <b>'
					+     (state.mode === 'create' ? 'Create Config File' : 'Save Manual Edits') + '</b>, and reflected in the Visual Diff tab.</span>'
					+   '<button type="button" class="btn btn-sm btn-outline-secondary ms-auto dbx-cu-discard-edit"><i class="fa fa-undo"></i> Discard Manual Edits &amp; Revert to Clean Merge</button>'
					+ '</div>'
					+ '<div class="dbx-confupd-cm-wrap"><textarea class="dbx-cu-cm-textarea"></textarea></div>'
				);

				var ta = $pane.find('.dbx-cu-cm-textarea')[0];
				ta.value = p.mergedText || '';

				loadCodeMirrorLibs().then(function()
				{
					if (!state.editEnabled || !document.body.contains(ta))
						return;
					state.cmInstance = window.CodeMirror.fromTextArea(ta, {
						mode:           'dbx-properties',
						theme:          isDarkTheme() ? 'material-darker' : 'default',
						lineNumbers:    true,
						styleActiveLine: true,
						indentUnit:     4,
						lineWrapping:   false
					});
					state.cmInstance.on('change', function()
					{
						var changed = state.cmInstance.getValue() !== (state.preview ? state.preview.mergedText : '');
						state.manualEdited = changed;
						$el('dbx-cu-manual-badge').toggle(changed);
						updateApplyButtonState();
					});
				});
			}
		}

		// -----------------------------------------------------------------
		// Write Operations: Apply (Upgrade / Create), Upgrade All, Restore Backup
		// -----------------------------------------------------------------
		function executeApply()
		{
			var p = state.preview;
			if (!p)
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
					+ (state.manualEdited ? " (including your manual editor changes)" : "")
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
				editedContent:  (state.editEnabled && state.manualEdited && state.cmInstance) ? state.cmInstance.getValue() : null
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
					+ '<td><code>' + esc(f.id) + '</code></td>'
					+ '<td>' + (f.template ? '<code>' + esc(f.template) + '</code>' : '<span class="text-muted">-</span>') + '</td>'
					+ '<td class="text-end small">' + esc(humanBytes(f.size)) + '</td>'
					+ '<td class="small">' + esc(f.lastModified || '') + '</td>'
					+ '<td><div class="btn-group btn-group-sm">'
					+   '<button type="button" class="btn btn-outline-primary dbx-cu-plain-open" data-file="' + esc(f.id) + '"><i class="fa fa-pencil"></i> Edit / Diff</button>'
					+   (baks.length > 0
						? '<button type="button" class="btn btn-outline-secondary dbx-cu-plain-open" data-file="' + esc(f.id) + '" data-compare="bak:' + esc((baks[0].location || 'backup') + ':' + baks[0].name) + '" title="Compare with the .bak backups"><i class="fa fa-history"></i> Backups (' + baks.length + ')</button>'
						: '')
					+ '</div></td>'
					+ '</tr>';
			});

			$box.html(
				  '<div class="small fw-semibold mb-1">SERVER_LIST and start scripts '
				+   '<span class="fw-normal text-muted">&mdash; DbxCentral starts the collectors from these (see the "DBMS Servers" section). A save keeps a timestamped <code>.bak</code>.</span></div>'
				+ '<div style="width:100%; overflow-x:auto;">'
				+ '<table class="table table-sm table-bordered table-hover align-middle mb-0" style="width:100%; white-space:nowrap;">'
				+   '<thead class="table-light"><tr><th>File</th><th>Shipped Template</th><th class="text-end">Size</th><th>Last Modified</th><th>Actions</th></tr></thead>'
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
			renderFileTable();
			loadPreview();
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
			else if (tab === 'merged' && state.cmInstance)
				state.cmInstance.refresh();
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
			if (state.manualEdited && !confirm('Discard manual edits and revert to the clean template merge result?'))
				return;
			state.editEnabled  = false;
			state.manualEdited = false;
			$el('dbx-cu-manual-badge').hide();
			updateApplyButtonState();
			renderMergedPane();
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
		init:     init,
		editFile: editFile
	};
})();

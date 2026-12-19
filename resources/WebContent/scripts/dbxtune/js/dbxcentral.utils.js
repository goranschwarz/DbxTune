/* jshint esversion: 6 */

/**
 * Utility function: decodeURIComponent() that does NOT throw on malformed input.
 * A literal '%' in a URL (for example a chart line named '% Idle Time') makes
 * decodeURIComponent() throw 'URIError: URI malformed'. Falling back to the raw
 * string is far better than aborting the caller.
 * @param {*} str 
 */
function safeDecodeUriComponent(str)
{
	if (str === undefined || str === null)
		return str;

	try
	{
		return decodeURIComponent(str);
	}
	catch (error)
	{
		console.log("safeDecodeUriComponent(): Failed to decode '" + str + "'. Using the raw value as-is. Error: " + error);
		return str;
	}
}

/**
 * Utility function: Get a specififc parameter from the window URL
 * @param {*} key 
 * @param {*} defaultValue 
 */
function getParameter(key, defaultValue)
{
	// const inputUrl = new URL(window.location.href);
	// const value = inputUrl.searchParams.get(key);
	// return inputUrl.searchParams.has(key) ? value : defaultValue;

	var vars = [], hash;
    var hashes = window.location.href.slice(window.location.href.indexOf('?') + 1).split('&');
    for(var i = 0; i < hashes.length; i++)
    {
        hash = hashes[i].split('=');
        vars.push(hash[0]);
        vars[hash[0]] = hash[1];
	}
	
	// NOTE: getParameter() is manually copied into: dbxcentral.graph.js and config.html
	//       The copies have DRIFTED: only this version does the '+' --> ' ' (space) replacement below.
	//return vars.hasOwnProperty(key) ? vars[key] : defaultValue;
	//return vars.hasOwnProperty(key) ? decodeURIComponent(vars[key]) : defaultValue;
//	var retValue = vars.hasOwnProperty(key) ? decodeURIComponent(vars[key]) : defaultValue;
	var retValue = vars.hasOwnProperty(key) ? safeDecodeUriComponent((vars[key] || '').replace(/\+/g, ' ')) : defaultValue;
	//console.log("getParameter(key='"+key+"',default='"+defaultValue+"') <<--- '"+retValue+"'.");
	return retValue;
}

/**
 * Utility function: Get CHECK if parameter is part of the URL parameters
 * @param {*} key 
 */
function isParameter(key)
{
	var vars = [], hash;
    var hashes = window.location.href.slice(window.location.href.indexOf('?') + 1).split('&');
    for(var i = 0; i < hashes.length; i++)
    {
        hash = hashes[i].split('=');
        vars.push(hash[0]);
        vars[hash[0]] = hash[1];
	}

	if (vars.hasOwnProperty(key))
		return true;
	return false;
}

///**
// * Utility function: get Current login name. If we are not logged in a blank field will be returned.
// * TODO: possibly better to do this async... with a callback function as a parameter
// */
//function getCurrentLogin()
//{
//	var userName = "";
//	var isLogin  = false;
//	console.log("getCurrentLogin(): /login-check");
//	$.ajax(
//	{
//		url: "/login-check",
//		type: 'get',
//		async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)
//
//		success: function(data, status)
//		{
//			var jsonResp = JSON.parse(data);
//			console.log("getCurrentLogin(): jsonResp", jsonResp);
//			
//			userName = jsonResp.userName;
//			isLogin  = jsonResp.isLogin;
//		},
//		error: function(xhr, desc, err) 
//		{
//			console.log(xhr);
//			console.log("Details: " + desc + "\nError: " + err);
//		}
//	}); // end: ajax call
//	
//	if (isLogin === false)
//		return "";
//	return userName;
//}

/**
 * The page is served by a DbxTune GUI's own web server (Tools -> Top SQL Explorer (in browser)), not by DbxCentral.
 * Adds the class 'dbx-local-mode' to <body>: the CSS (dbxNavbar.css, dbxTopSql.css) hides the DbxCentral-only links
 * and cards. The brand shows the tool and server instead of "DbxCentral".
 */
function dbxApplyLocalMode(info)
{
	window.dbxLocalMode = info || true;
	document.body.classList.add("dbx-local-mode");

	// A recording opened offline in the GUI: no live DBMS behind it, so the CSS hides the live-only buttons ('.tsq-live-only')
	if (info && info.recordingMode === "offline")
		document.body.classList.add("dbx-offline-recording");

	// The Top SQL page may have its first data already (it then opens an offline recording on the recording's own days)
	document.dispatchEvent(new CustomEvent("dbx-local-mode"));

	var brand = document.querySelector(".navbar-brand");
	if (brand)
	{
		brand.textContent = (info && info.appName ? info.appName : "DbxTune") + (info && info.serverName ? " - " + info.serverName : "");
		brand.setAttribute("href", "/top-sql.html");
		brand.title = "Served by the " + (info && info.appName ? info.appName : "DbxTune") + " GUI (no DbxCentral)";
	}
}

/**
 * Utility function: check if a user is logged in, a callback function will be called on completion
 */
function isLoggedIn(callback)
{
	console.log("getCurrentLogin(callback): /login-check");
	$.ajax(
	{
		url: "/login-check",
		type: 'get',
		// async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)

		success: function(data, status)
		{
			var jsonResp = JSON.parse(data);
			console.log("isLoggedIn(): jsonResp", jsonResp);
			
			var asUserName   = jsonResp.asUserName;
			var displayName  = jsonResp.displayName || asUserName;
			var isLoggedIn   = jsonResp.isLoggedIn;
			var isAdmin      = false;

			if (jsonResp.hasOwnProperty("isAdmin"))
				isAdmin    = jsonResp.isAdmin;

			// Served by a DbxTune GUI (no DbxCentral): hide what only DbxCentral has
			if (jsonResp.localMode)
				dbxApplyLocalMode(jsonResp);

			// Set some stuff in the NavigationBar (elements may not exist on all pages)
			var elIn   = document.getElementById("dbx-nb-isLoggedIn-div");
			var elOut  = document.getElementById("dbx-nb-isLoggedOut-div");
			var elUser = document.getElementById("dbx-nb-isLoggedInUser-div");
			if (isLoggedIn)
			{
				if (elIn)   elIn  .style.display = "block";
				if (elOut)  elOut .style.display = "none";
				if (elUser) { elUser.textContent = displayName; elUser.title = asUserName; }
			}
			else
			{
				if (elIn)   elIn  .style.display = "none";
				if (elOut)  elOut .style.display = "block";
				if (elUser) elUser.textContent   = "";
			}
			
			if (typeof callback === 'function')
				callback(isLoggedIn, asUserName, isAdmin);
		},
		error: function(xhr, desc, err) 
		{
			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
		}
	}); // end: ajax call
}

/**
 * Utility function: Create a HTML Table using a JSON input
 * grabbed from: http://www.encodedna.com/javascript/populate-json-data-to-html-table-using-javascript.htm
 */
function jsonToTable(json, stripHtmlInCells) 
{
	// EXTRACT json VALUES FOR HTML HEADER. 
	var col = [];
	for (var i = 0; i < json.length; i++) {
		for (var key in json[i]) {
			if (col.indexOf(key) === -1) {
				col.push(key);
			}
		}
	}

	// CREATE DYNAMIC TABLE.
	var table = document.createElement("table");
	var thead = table.createTHead();
	var tbody = table.createTBody();

	var borderStyle = "1px solid black";
	table.style.border = borderStyle;
	table.style.borderCollapse = "collapse";

	// CREATE HTML TABLE HEADER ROW USING THE EXTRACTED HEADERS ABOVE.
	var tr = thead.insertRow(-1);                   // TABLE ROW.

	for (let i = 0; i < col.length; i++) {
		var th = document.createElement("th");      // TABLE HEADER.
		th.noWrap = true;
		th.style.border = borderStyle;
		th.innerHTML = col[i];
		tr.appendChild(th);
	}

	// ADD JSON DATA TO THE TABLE AS ROWS.
	for (let i = 0; i < json.length; i++) {

		tr = tbody.insertRow(-1);

		for (var j = 0; j < col.length; j++) {
			var tabCell = tr.insertCell(-1);
			tabCell.noWrap = true;
			tabCell.style.border = borderStyle;
			
			var originTxt = json[i][col[j]];

			// Render cell value directly — full content always visible;
			// details available via the row-detail modal (click any row).
			tabCell.innerHTML = originTxt;
		}
	}
	return table;
}

function stripHtml(html)
{
	var tmp = document.createElement("DIV");
	tmp.innerHTML = html;
	return tmp.textContent || tmp.innerText || "";
}

function isHTML(str) {
	var a = document.createElement('div');
	a.innerHTML = str;

	for (var c = a.childNodes, i = c.length; i--; ) 
	{
		if (c[i].nodeType == 1) 
			return true; 
	}

	return false;
}

/**
 * detect IE
 * returns version of IE or false, if browser is not Internet Explorer
 */
function detectIE() 
{
	var ua = window.navigator.userAgent;

	// Test values; Uncomment to check result …

	// IE 10
	// ua = 'Mozilla/5.0 (compatible; MSIE 10.0; Windows NT 6.2; Trident/6.0)';

	// IE 11
	// ua = 'Mozilla/5.0 (Windows NT 6.3; Trident/7.0; rv:11.0) like Gecko';

	// Edge 12 (Spartan)
	// ua = 'Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/39.0.2171.71 Safari/537.36 Edge/12.0';

	// Edge 13
	// ua = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/46.0.2486.0 Safari/537.36 Edge/13.10586';

	console.log("Browser UserAgent: " + ua);

	var msie = ua.indexOf('MSIE ');
	if (msie > 0) {
		// IE 10 or older => return version number
		return parseInt(ua.substring(msie + 5, ua.indexOf('.', msie)), 10);
	}

	var trident = ua.indexOf('Trident/');
	if (trident > 0) {
		// IE 11 => return version number
		var rv = ua.indexOf('rv:');
		return parseInt(ua.substring(rv + 3, ua.indexOf('.', rv)), 10);
	}

	var edge = ua.indexOf('Edge/');
	if (edge > 0) {
		// Edge (IE 12+) => return version number
		return parseInt(ua.substring(edge + 5, ua.indexOf('.', edge)), 10);
	}

	// other browser
	return false;
}



/** 
 * moment.min(...) do not accept undefined... so wrap the moment.min 
 */
function dbxMinDt(dt1, dt2)
{
	if (dt1 !== undefined && dt2 !== undefined)
		return moment.min(dt1, dt2);
	if (dt1 !== undefined)
		return dt1;
	if (dt2 !== undefined)
		return dt2;
	return undefined;
}

/** 
 * moment.max(...) do not accept undefined... so wrap the moment.max 
 */
function dbxMaxDt(dt1, dt2)
{
	if (dt1 !== undefined && dt2 !== undefined)
		return moment.max(dt1, dt2);
	if (dt1 !== undefined)
		return dt1;
	if (dt2 !== undefined)
		return dt2;
	return undefined;
}




/**
 * Make the windows tab title "blink"
 * Usage: pageTitleNotification.on("New Message!", 1000);
 *        pageTitleNotification.off
 * grabbed from: https://github.com/curttimson/Flashing-Page-Title-Notification/blob/master/src/PageTitleNotification.js
 */
(function(window, document) 
{
	window.pageTitleNotification = (function () 
	{
		var config = {
			currentTitle: null,
			interval: null
		};

		var on = function (notificationText, intervalSpeed) {
			if (!config.interval) {
				config.currentTitle = document.title;
				config.interval = window.setInterval(function() {
					document.title = (config.currentTitle === document.title) ? notificationText : config.currentTitle;
				}, (intervalSpeed) ? intervalSpeed : 1000);
			}
		};

		var off = function () {
			window.clearInterval(config.interval);
			config.interval = null;
			if (config.currentTitle !== null)
				document.title = config.currentTitle;
		};

		return {
			on: on,
			off: off
		};
	})();
}(window, document));




/**
 * this function will return us an object with a "set" and "get" method
 * using either localStorage if available, or defaulting to document.cookie
 */
function getStorage(key_prefix) 
{
    if (window.localStorage) {
        // use localStorage:
        return {
            set: function(id, data) {
				//console.log("storedData[localStorage].set(): id="+id+", val="+data);
                localStorage.setItem(key_prefix+id, data);
            },
            get: function(id) {
				var val = localStorage.getItem(key_prefix+id); 
				//console.log("storedData[localStorage].get(): id="+id+", val="+val);
                return val;
            }
        };
    } else {
        // use document.cookie:
        return {
            set: function(id, data) {
				//console.log("storedData[cookie].set(): id="+id+", val="+data);
                document.cookie = key_prefix+id+'='+encodeURIComponent(data);
            },
            get: function(id, data) {
                var cookies = document.cookie, parsed = {};
                cookies.replace(/([^=]+)=([^;]*);?\s*/g, function(whole, key, value) {
                    parsed[key] = unescape(value);
                });
                return parsed[key_prefix+id];
            }
        };
    }
}

// ── Reset saved browser settings ────────────────────────────────────────────
// Tools menu -> "Reset Browser Settings...": clears this browser's localStorage for DbxCentral
// (UI preferences only: column layouts, sort, panel positions, theme, Showplan options...; no logins or tokens)
// so a page starts from a clean state. localStorage is per host, so every DbxCentral page is reset.

function dbxResetBrowserSettings()
{
	var cnt = 0;
	try { cnt = localStorage.length; } catch(e) {}
	if (cnt === 0) {
		alert('There are no saved browser settings for DbxCentral (localStorage is empty).');
		return;
	}
	if (!confirm('Reset ALL saved browser settings for DbxCentral (' + cnt + ' entries)?\n\n'
			+ 'This clears UI preferences kept in this browser for every DbxCentral page:\n'
			+ 'column layouts, sort order, panel positions/sizes, theme, Showplan options, etc.\n\n'
			+ 'Server-side settings and your login are NOT affected.\n'
			+ 'The page is reloaded afterwards.'))
		return;
	try { localStorage.clear(); } catch(e) {}
	location.reload();
}

// ── HTML escaping ───────────────────────────────────────────────────────────
// Defined here so it is available to dbxAlarm.js and dbxcentral.graph.js alike.

function escHtml(s)
{
	if (s == null) return '';
	return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}

// Alarm callbacks, modal helpers and mute dialog are in dbxAlarm.js

// ── Row filter (shared by Counter Details, DBMS Config, Alarm History) ────────
//
// applyRowFilter(rows, columns, filter)
//   rows    – array of arrays  (each row is an array of cell values)
//   columns – array of column name strings, parallel to row cells
//   filter  – free-text: plain regex  OR  "where col op val [AND/OR ...]"
//
// Returns { filteredRows, filterError }

function applyRowFilter(rows, columns, filter)
{
	filter = (filter || '').trim();
	if (filter === '') return { filteredRows: rows || [], filterError: '' };

	var filteredRows = rows || [];
	var filterError  = '';

	if (filter.match(/^where\s+/i)) {
		try   { filteredRows = _whereFilter(rows, columns, filter.replace(/^where\s+/i, '')); }
		catch (e) { filterError = '(where error: ' + e.message + ')'; filteredRows = rows; }
	} else {
		try {
			var re = new RegExp(filter, 'i');
			filteredRows = (rows || []).filter(function(row) {
				return row.some(function(cell) {
					return re.test(cell === null || cell === undefined ? '' : String(cell));
				});
			});
		} catch (e) { filterError = '(invalid regex)'; filteredRows = rows; }
	}

	return { filteredRows: filteredRows, filterError: filterError };
}

function _whereFilter(rows, columns, whereExpr)
{
	var colIndex = {};
	columns.forEach(function(c, i) { colIndex[c.toLowerCase()] = i; });
	var conditions = _splitWhereConditions(whereExpr);
	return rows.filter(function(row) {
		var result = _evalWhereCondition(conditions[0].expr, colIndex, row);
		for (var i = 1; i < conditions.length; i++) {
			var right = _evalWhereCondition(conditions[i].expr, colIndex, row);
			result = (conditions[i].op === 'OR') ? result || right : result && right;
		}
		return result;
	});
}

function _splitWhereConditions(expr)
{
	var parts = [], ops = [], cur = '', inQuote = false, i = 0;
	while (i < expr.length) {
		if (!inQuote && expr[i] === "'") { inQuote = true;  cur += expr[i++]; continue; }
		if ( inQuote && expr[i] === "'") { inQuote = false; cur += expr[i++]; continue; }
		if (!inQuote) {
			var rest = expr.substring(i);
			var andM = rest.match(/^AND\b/i), orM = rest.match(/^OR\b/i);
			if (andM) { parts.push(cur.trim()); ops.push('AND'); cur = ''; i += andM[0].length; continue; }
			if (orM)  { parts.push(cur.trim()); ops.push('OR');  cur = ''; i += orM[0].length;  continue; }
		}
		cur += expr[i++];
	}
	if (cur.trim()) parts.push(cur.trim());
	return parts.map(function(p, idx) { return { expr: p, op: idx === 0 ? null : ops[idx - 1] }; });
}

function _evalWhereCondition(expr, colIndex, row)
{
	expr = expr.trim();
	var m, ci;

	m = expr.match(/^(\w+)\s+IS\s+NOT\s+NULL$/i);
	if (m) { ci = _whereColIdx(m[1], colIndex); return row[ci] !== null && row[ci] !== undefined && row[ci] !== ''; }

	m = expr.match(/^(\w+)\s+IS\s+NULL$/i);
	if (m) { ci = _whereColIdx(m[1], colIndex); return row[ci] === null || row[ci] === undefined || row[ci] === ''; }

	m = expr.match(/^(\w+)\s+LIKE\s+'([^']*)'$/i);
	if (m) {
		ci = _whereColIdx(m[1], colIndex);
		var pat = '^' + m[2].replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/%/g, '.*').replace(/_/g, '.') + '$';
		return new RegExp(pat, 'i').test(row[ci] === null ? '' : String(row[ci]));
	}

	m = expr.match(/^(\w+)\s*(=|!=|<>|>=|<=|>|<)\s*(.+)$/i);
	if (m) {
		ci = _whereColIdx(m[1], colIndex);
		var op = m[2], valRaw = m[3].trim(), cell = row[ci], val;
		if      (valRaw.match(/^'[^']*'$/))             { val = valRaw.slice(1, -1); cell = cell === null || cell === undefined ? '' : String(cell); }
		else if (valRaw.toLowerCase() === 'null')        { val = null; }
		else if (!isNaN(Number(valRaw)))                 { val = Number(valRaw); cell = Number(cell); }
		else                                             { val = valRaw; cell = cell === null || cell === undefined ? '' : String(cell); }
		switch (op) {
			case '=':  return cell == val;
			case '!=': case '<>': return cell != val;
			case '>':  return cell >  val;
			case '>=': return cell >= val;
			case '<':  return cell <  val;
			case '<=': return cell <= val;
		}
	}
	throw new Error('Cannot parse: ' + expr);
}

function _whereColIdx(name, colIndex)
{
	var idx = colIndex[name.toLowerCase()];
	if (idx === undefined) throw new Error('Unknown column: ' + name);
	return idx;
}

// ── Column-name completion  (Ctrl+Space in filter inputs) ─────────────────────
//
// Usage:
//   dbxFilterKeydown(event, function() { return myColumns; })
//
// The second argument is a zero-arg function that returns the current column
// names array.  Each filter input calls a thin wrapper that supplies its own
// column source:
//   onkeydown="cmDetailFilterKeydown(event);"
//   onkeydown="dbmsConfigFilterKeydown(event);"
//   onkeydown="alarmFilterKeydown(event);"
//   onkeydown="dbmsAsciiFilterKeydown(event, 'tableId');"

var _colComp    = null;   // { inputEl, $drop, matches, partial }
var _colCompIdx = -1;

function dbxFilterKeydown(e, getColumnsFn)
{
	if (e.ctrlKey && e.key === ' ') {
		e.preventDefault();
		_showColCompletion(e.target, getColumnsFn());
		return;
	}
	_colCompKeydown(e);
}

function _showColCompletion(inputEl, columns)
{
	if (!columns || !columns.length) return;

	// Word before cursor — includes * and % as wildcard chars
	var pos     = inputEl.selectionStart;
	var partial = (inputEl.value.substring(0, pos).match(/([\w*%]*)$/) || ['',''])[1];

	// Match: wildcards → regex; otherwise substring (contains)
	var matches;
	if (!partial) {
		matches = columns.slice();
	} else if (/[*%]/.test(partial)) {
		var reStr = partial.replace(/[.+?^${}()|[\]\\]/g, '\\$&').replace(/[*%]/g, '.*');
		var wcRe  = new RegExp(reStr, 'i');
		matches = columns.filter(function(h) { return wcRe.test(h); });
	} else {
		var lc = partial.toLowerCase();
		matches = columns.filter(function(h) { return h.toLowerCase().indexOf(lc) >= 0; });
	}
	if (!matches.length) { _hideColCompletion(); return; }

	_hideColCompletion();
	_colCompIdx = -1;

	var rect  = inputEl.getBoundingClientRect();
	var $drop = $('<div>').css({
		position: 'fixed', left: rect.left + 'px', top: (rect.bottom + 1) + 'px',
		zIndex: 9999, background: '#fff', border: '1px solid #adb5bd',
		borderRadius: '3px', boxShadow: '0 2px 8px rgba(0,0,0,0.15)',
		maxHeight: '200px', overflowY: 'auto',
		minWidth: Math.max(160, rect.width) + 'px',
		fontSize: '0.82em', fontFamily: 'monospace'
	});

	matches.forEach(function(col, idx) {
		$('<div>').text(col).css({ padding: '2px 8px', cursor: 'pointer', whiteSpace: 'nowrap' })
			.on('mouseover', function() { $drop.children().css('background',''); $(this).css('background','#e8f0fe'); _colCompIdx = idx; })
			.on('mousedown', function(e) {
				e.preventDefault();
				_insertColCompletion(inputEl, col, partial.length);
				_hideColCompletion();
			})
			.appendTo($drop);
	});

	$('body').append($drop);
	_colComp = { inputEl: inputEl, $drop: $drop, matches: matches, partial: partial };
	$(document).one('mousedown.colcomp', function(e) {
		if (!$(e.target).closest($drop).length) _hideColCompletion();
	});
}

function _colCompKeydown(e)
{
	if (!_colComp) return;
	var items = _colComp.$drop.children();
	var n     = items.length;

	if      (e.key === 'ArrowDown') { e.preventDefault(); _colCompIdx = (_colCompIdx + 1) % n; }
	else if (e.key === 'ArrowUp'  ) { e.preventDefault(); _colCompIdx = (_colCompIdx - 1 + n) % n; }
	else if (e.key === 'Escape'   ) { e.preventDefault(); _hideColCompletion(); return; }
	else if (e.key === 'Enter' || e.key === 'Tab') {
		if (_colCompIdx >= 0) {
			e.preventDefault();
			_insertColCompletion(_colComp.inputEl, _colComp.matches[_colCompIdx], _colComp.partial.length);
			_hideColCompletion();
		} else { _hideColCompletion(); }
		return;
	} else { return; }

	items.css('background','');
	items.eq(_colCompIdx).css('background','#e8f0fe')[0].scrollIntoView({ block: 'nearest' });
}

function _hideColCompletion()
{
	if (_colComp) { _colComp.$drop.remove(); _colComp = null; }
	_colCompIdx = -1;
	$(document).off('mousedown.colcomp');
}

function _insertColCompletion(inputEl, col, partialLen)
{
	var pos = inputEl.selectionStart, val = inputEl.value;
	inputEl.value = val.substring(0, pos - partialLen) + col + val.substring(pos);
	var np = pos - partialLen + col.length;
	inputEl.setSelectionRange(np, np);
	$(inputEl).trigger('input');
}

//=============================================================================
// Navbar "Tools" dropdown submenus (fly-out)
//
// The CSS in dbxcentral.css handles the desktop ':hover' case, and flattens the
// submenu inline when the navbar is collapsed. This adds click/tap support for
// touch devices, plus flipping the fly-out left when it would run off-screen.
//
// NOTE: This is deliberately written in VANILLA JS, no jQuery.
//       config.html loads this file BEFORE it loads jQuery, so a '$(...)' at
//       file scope would throw 'ReferenceError: $ is not defined' on that page.
//=============================================================================
function dbxInitNavbarSubmenus()
{
	document.addEventListener('click', function(ev)
	{
		var toggle = ev.target.closest('.dbx-dropdown-submenu > a');

		if (toggle)
		{
			// Do not follow the '#' href, and do not let Bootstrap close the parent menu
			ev.preventDefault();
			ev.stopPropagation();

			var submenu = toggle.parentElement;
			var wasOpen = submenu.classList.contains('show');

			// Close any sibling submenus, then toggle this one
			var parentMenu = toggle.closest('.dropdown-menu');
			if (parentMenu)
			{
				parentMenu.querySelectorAll('.dbx-dropdown-submenu.show').forEach(function(el) { el.classList.remove('show'); });
			}
			submenu.classList.toggle('show', !wasOpen);

			// If the fly-out would run off the right edge, flip it to the left
			var menu = submenu.querySelector('.dropdown-menu');
			if (menu && !wasOpen)
			{
				menu.classList.remove('dropdown-menu-start');
				if (menu.getBoundingClientRect().right > window.innerWidth)
					menu.classList.add('dropdown-menu-start');
			}
			return;
		}

		// Clicked outside a submenu toggle: close all open submenus
		document.querySelectorAll('.dbx-dropdown-submenu.show').forEach(function(el) { el.classList.remove('show'); });
	});
}

if (document.readyState === 'loading')
	document.addEventListener('DOMContentLoaded', dbxInitNavbarSubmenus);
else
	dbxInitNavbarSubmenus();

//-----------------------------------------------------------
// TABLE HELPERS shared by Counter Details, Active Statements and the Active Alarms panel
// (number format, clipboard copy + formats, the right-click table menu). Moved here from dbxGraphCounterDetails.js
// so that pages without Counter Details (index.html) can use them too.
//-----------------------------------------------------------

// Persisted number format: 'locale' or 'spaces' (default 'spaces')
var _cmNumFmtMode = (function() {
	try { return localStorage.getItem('cmDetail-numFmt') || 'spaces'; } catch(e) { return 'spaces'; }
}());

// Lazily created formatters
var _cmNumFmtLocale = null;  // Intl.NumberFormat for 'locale' mode
var _cmNumFmtDecSep = null;  // locale decimal separator (for 'spaces' mode)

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
 * Returns true if the string value appears to be an HTML fragment —
 * i.e. it starts with '<' (after leading whitespace) and contains '>'.
 * Used by the row-detail modals to decide whether to render a value as
 * HTML or escape it as plain text.
 */
function looksLikeHtml(s) {
	var t = s.replace(/^\s+/, '');
	return t.charAt(0) === '<' && t.indexOf('>') >= 0;
}

/**
 * Show a transient message overlay in the data table area.
 * Fades out and removes itself after 3 seconds.
 * wrapSel (optional): where to show it (default: the Counter Details table)
 */
function _cmNavShowToast(msg, wrapSel)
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
	var $wrap = wrapSel ? $(wrapSel) : $('#cm-detail-table-wrap');
	if (!$wrap.length) $wrap = $('#cm-detail-body');
	if ($wrap.css('position') === 'static') $wrap.css('position', 'relative'); // a fixed/absolute panel already positions the toast
	$wrap.append($toast);

	setTimeout(function() {
		$toast.fadeOut(600, function() { $toast.remove(); });
	}, 3000);
}

function _cmCopyToClipboard(text, toastMsg, toastWrapSel)
{
	var str = (text === null || text === undefined) ? '' : String(text);
	var done = function(ok) {
		if (ok) _cmNavShowToast(toastMsg || 'Copied to clipboard', toastWrapSel);
		else    _cmNavShowToast('Clipboard copy failed',           toastWrapSel);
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

/**
 * Format rows as Tab-separated or Comma-separated text (mirrors TabularCntrPanel.copyRow / copyTable formatType=1).
 * opts: { withColNames, copyHeaderInfo, copySamplePrefix }
 */
function _cmFormatDelimited(cols, rows, sep, opts)
{
	opts = opts || {};
	var m   = (opts.copyHeaderInfo || opts.copySamplePrefix) ? _cmGetSampleMetaForCopy() : {}; // Counter Details only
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
	var m        = (opts.copyHeaderInfo || opts.copySamplePrefix) ? _cmGetSampleMetaForCopy() : {}; // Counter Details only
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

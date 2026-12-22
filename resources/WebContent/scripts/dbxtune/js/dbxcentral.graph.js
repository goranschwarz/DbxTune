/* jshint esversion: 6 */

/* **********************************************************************
** ** BEGIN INCLUDE: dbxcentral.utils.js
** **********************************************************************
** ** Since javascript do not allow "include", I just copied my "utils" script file in here
** ** DO NOT CHANGE BELOW: instead edit in 'dbxcentral.utils.js' and then copy the content here
** **********************************************************************/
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
	// console.log("window.location.href: "+window.location.href);
	// console.log("window.location: "+window.location);
	// // const inputUrl = new URL(window.location.href);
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
	
	//return vars.hasOwnProperty(key) ? vars[key] : defaultValue;
//	return vars.hasOwnProperty(key) ? decodeURIComponent(vars[key]) : defaultValue;
	var retValue = vars.hasOwnProperty(key) ? safeDecodeUriComponent(vars[key]) : defaultValue;
	//console.log("getParameter(key='"+key+"',default='"+defaultValue+"') <<--- '"+retValue+"'.");
	return retValue;
}
/**
 * Utility function: Create a HTML Table using a JSON input
 * grabbed from: http://www.encodedna.com/javascript/populate-json-data-to-html-table-using-javascript.htm
 */
function jsonToTable(json, stripHtmlInCells, trCallback, tdCallback, jsonMetaDataArr) 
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

	// If it's NOT a array with MetaData Objects...
	// Create a *simple* object 
	if ( ! Array.isArray(jsonMetaDataArr) )
	{
		jsonMetaDataArr = [];
		
		for (var i = 0; i < col.length; i++) 
		{
			jsonMetaDataArr.push( {columnName:col[i]} );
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

			// Render cell value directly — HTML content is rendered as HTML,
			// plain text is rendered as plain text.  The old "Toggle: Compact or
			// Formatted Content" link has been removed; full values are always
			// available via the row-detail modal (click any row).
			tabCell.innerHTML = originTxt;
			
			// Use callback function to set TD properties
			if (typeof tdCallback === 'function')
			{
				var cellMetaData = {};
				if (Array.isArray(jsonMetaDataArr))
					cellMetaData = jsonMetaDataArr[j];

				tdCallback(tabCell, cellMetaData, originTxt, json[i]);
			}

		}
		
		// Use callback function to set TR properties
		if (typeof trCallback === 'function')
		{
			trCallback(tr, json[i]);
		}
	}
	return table;
}

/**
 * Utility function: Create a Text Table using a HTML Table
 * Produced by: Claude
 * 
 * Example usage with string:
 * const htmlString = '<table><tr><th>Name</th><th>Age</th></tr><tr><td>Alice</td><td>30</td></tr></table>';
 * console.log(htmlTableToAscii(htmlString));
 *
 * Example with DOM element:
 * const table = document.querySelector('table');
 * if (table) {
 *     console.log(htmlTableToAscii(table));
 * }
 * 
 * // Example with non-table string (returns original):
 * console.log(htmlTableToAscii('<div>Not a table</div>')); // Returns: '<div>Not a table</div>'
 * 
 */
function htmlTableToAscii(input) {
	let tableElement;
	
	// Handle string input
	if (typeof input === 'string') {
		const parser = new DOMParser();
		const doc = parser.parseFromString(input, 'text/html');
		tableElement = doc.querySelector('table');
		
		// If no table found, return original string
		if (!tableElement) {
			return input;
		}
	} else {
		tableElement = input;
	}
	
	// Get all rows from the table
	const rows = Array.from(tableElement.querySelectorAll('tr'));
	
	if (rows.length === 0) {
		return typeof input === 'string' ? input : '';
	}
	
	// Extract cell data from each row
	const data = rows.map(row => {
		const cells = Array.from(row.querySelectorAll('th, td'));
		return cells.map(cell => cell.textContent.trim());
	});
	
	// Calculate column widths
	const numCols = Math.max(...data.map(row => row.length));
	const colWidths = Array(numCols).fill(0);
	
	data.forEach(row => {
		row.forEach((cell, i) => {
			colWidths[i] = Math.max(colWidths[i], cell.length);
		});
	});
	
	// Helper function to create a separator line
	const createSeparator = () => {
		return '+' + colWidths.map(w => '-'.repeat(w + 2)).join('+') + '+';
	};
	
	// Helper function to format a row
	const formatRow = (row) => {
		const cells = row.map((cell, i) => {
			return ' ' + cell.padEnd(colWidths[i]) + ' ';
		});
		return '|' + cells.join('|') + '|';
	};
	
	// Build the ASCII table
	const separator = createSeparator();
	const result = [separator];
	
	data.forEach((row, i) => {
		result.push(formatRow(row));
		// Add separator after header (first row) and at the end
		if (i === 0 || i === data.length - 1) {
			result.push(separator);
		}
	});
	
	return result.join('\n');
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

function toggleActiveTableExtendedDescription(containerId)
{
	var root = containerId ? document.getElementById(containerId) : document;
	if (!root) root = document;
	var extDesc = root.querySelectorAll('.active-table-extDesc-origin-class,.active-table-extDesc-stripped-class');

	// Toggle all elements in the above classes (scoped to container when provided)
	for (let i=0; i<extDesc.length; i++)
	{
		extDesc[i].style.display = extDesc[i].style.display === 'none' ? 'block' : 'none';
	}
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

/* **********************************************************************
** ** END INCLUDE: dbxcentral.utils.js
** **********************************************************************/






/**
 * The page colour schema: "dark" or "white"
 * - the DbxCentral light/dark choice (dbxTheme.js: Auto = follow the OS, or the navbar switch's Light/Dark)
 * - else (dbxTheme.js not loaded) "dark", the old default
 * The old URL parameter 'cs=dark|white' is ignored (still present in old bookmarks/links).
 */
function dbxGraphColorSchema()
{
	if (typeof DbxTheme !== "undefined")
		return DbxTheme.effective() === "dark" ? "dark" : "white";
	return "dark";
}

/**
 * Charts (page background, chart boxes, axis/grid/tooltip colours) are ALWAYS dark, whatever the light/dark choice.
 * Dialogs and panels (All Alarms, CM Properties, Showplan, ...) still follow the choice (_colorSchema).
 * Set to false to let the charts follow the choice too (the light chart colours are still in the code).
 */
var _graphsAlwaysDark = true;

/** Colour schema for the CHARTS: "dark" or "white" (see _graphsAlwaysDark) */
function dbxGraphChartSchema()
{
	return _graphsAlwaysDark ? "dark" : _colorSchema;
}

/**
 * Follow a light/dark change (navbar switch, OS switch in 'Auto', other tab).
 * Dialogs/panels read _colorSchema when they open, so updating it is enough - unless the charts follow the
 * choice too: they take their colours when they are created, so then the page is reloaded.
 */
if (typeof DbxTheme !== "undefined")
{
	DbxTheme.onChange(function(effective)
	{
		var wanted = (effective === "dark") ? "dark" : "white";
		if (wanted === _colorSchema)
			return;
		if (_graphsAlwaysDark)
		{
			_colorSchema = wanted;
			document.documentElement.classList.toggle('dbx-ui-dark', wanted === 'dark');
		}
		else
			window.location.reload();
	});
}

/* **********************************************************************
** ** GLOBAL VARIABLES
** **********************************************************************/
var _serverList   = [];      // What servers does the URL reflect
var _graphMap     = [];      // Graphs that are displaied / instantiated
var _debug        = 0;       // Debug level: 0=off, 1=more, 2=evenMore, 3...
var _subscribe    = false;   // If we should subscribe to Graph data from the server
var _colorSchema  = dbxGraphColorSchema(); // Color schema, can be: "white" or "dark"
// Page UI dark marker for shared CSS (e.g. the date range picker in dbxcentral.css): graph.html keeps its own <html> attributes
document.documentElement.classList.toggle('dbx-ui-dark', _colorSchema === 'dark');
var _showSrvTimer = null;
var _lastHistoryMomentsArray = null;
var _hasActiveHistoryStatementArr = null;
var _lastLiveSampleTs             = '';  // Last live sample timestamp (yyyy-MM-dd HH:mm:ss) — used for showplan table info context
var _historySampleTs              = '';  // History View: time of the shown history sample (yyyy-MM-dd HH:mm:ss) — used for showplan table info context

// Alarm badge refresh throttle for history mode
var _lastAlarmRefreshMs = 0;

// This was previously part of ChartJS 2.x -- WebContent\scripts\chartjs\samples\utils.js and it's used in function: addData(jsonData)
window.chartColors = {
	red:    'rgb(255, 99, 132)',
	orange: 'rgb(255, 159, 64)',
	yellow: 'rgb(255, 205, 86)',
	green:  'rgb(75, 192, 192)',
	blue:   'rgb(54, 162, 235)',
	purple: 'rgb(153, 102, 255)',
	grey:   'rgb(201, 203, 207)'
};


//-----------------------------------------------------------
// Observer so we can update properties when entries enters visiblity in a scroll
// add element to it using: _graphObserver.observe(document.getElementById("test"));
//-----------------------------------------------------------
const _graphObserver = new IntersectionObserver(entries => 
{
	entries.forEach(entry => 
	{
		if (entry.isIntersecting)
		{
			//console.log("Observer: entry.isIntersecting -- " + entry.target.id)
			let dbxGraph = getDbxGraphByName(entry.target.id);
			if (dbxGraph !== undefined)
			{
				dbxGraph.enterVisibility();
			}
		}
	});
});

function getDbxGraphByName(name)
{
	for (let i = 0; i < _graphMap.length; i++) 
	{
		if (_graphMap[i].getFullName() === name)
			return _graphMap[i];
	}	
	return undefined;
}


function isHistoryViewActive()
{
	return $("#dbx-history-container-div").is(":visible");
}

//-----------------------------------------------------------
// ACTIVE STATEMENTS
//-----------------------------------------------------------

// Column-header tooltip cache: { srvName → { colName → plainTextTooltip } }
// Fetched once per server via navSample + /api/cc/mgt/cm/data.
var _asTooltipCache    = {}; // srvName → map (populated on success)
var _asTooltipFetching = {}; // srvName → true (in-flight guard)

function _asCleanTooltip(t) {
	return t.replace(/<\/?html>/gi, '')
	         .replace(/<ul>/gi, '\n').replace(/<\/ul>/gi, '')
	         .replace(/<li>/gi, '• ').replace(/<\/li>/gi, '\n')
	         .replace(/<b>/gi, '').replace(/<\/b>/gi, '')
	         .replace(/<[^>]+>/g, '')
	         .trim();
}

function _asFetchTooltips(srvName) {
	if (!srvName || _asTooltipCache[srvName] || _asTooltipFetching[srvName]) return;
	_asTooltipFetching[srvName] = true;
	// Step 1: find a real sample timestamp via navSample
	$.ajax({
		url: '/api/cc/mgt/cm/navSample',
		data: { srv: srvName, cm: 'CmActiveStatements', time: moment().format('YYYY-MM-DD HH:mm:ss'), dir: 'prev' },
		dataType: 'json',
		success: function(nav) {
			if (!nav || !nav.found) { delete _asTooltipFetching[srvName]; return; }
			// Step 2: fetch CM data at that timestamp to get column tooltips
			$.ajax({
				url: '/api/cc/mgt/cm/data',
				data: { srv: srvName, cm: 'CmActiveStatements', time: nav.sampleTime, type: 'abs' },
				dataType: 'json',
				success: function(r) {
					var map = {};
					var cols = r.columns  || [];
					var tips = r.tooltips || [];
					for (var i = 0; i < cols.length; i++) {
						if (tips[i]) map[cols[i]] = _asCleanTooltip(tips[i]);
					}
					_asTooltipCache[srvName] = map;
					delete _asTooltipFetching[srvName];

					// The table is normally already shown (built before this answer came): set the header tooltips now, not at the next sample
					var wrap   = document.getElementById("active-statements-srv-tab-" + srvName);
					var srvDiv = wrap ? wrap.parentNode : null;
					if (srvDiv && srvDiv._asData)
					{
						Array.prototype.forEach.call(wrap.querySelectorAll("table.as-tab thead th[data-ci]"), function(th) {
							var tip = map[srvDiv._asData.cols[th.getAttribute("data-ci")]];
							if (tip) th.title = tip;
						});
					}
				},
				error: function() { delete _asTooltipFetching[srvName]; }
			});
		},
		error: function() { delete _asTooltipFetching[srvName]; }
	});
}

function openActiveStatementsWindow()
{
	console.log('openActiveStatementsWindow()');

	var $as = $("#active-statements");
	$as.toggle();
	if ($as.is(':visible')) $as.css('z-index', dbxNextTopZ());
	_asRestoreLayout(); // widths/scroll positions can only be set while it is visible
}
function activeStatementsExecTimeClick(textField)
{
	if (textField === null)
		return;

	var val = textField.value;
	console.log('activeStatementsExecTimeClick(): Active Statement MaxExecTimeInMs[text]: ' + val);
	
//	// Save last known value in "WebBrowser storage"
//	getStorage('dbxtune_checkboxes_').set("active-statements-execTime-txt", val);
//	
//	// get Counters...
//	dbxTuneCheckActiveStatements();
}
function activeStatementsRadioClick(radioBut) 
{
	if (radioBut === null)
		return;

	var rVal = typeof(radioBut) == "string" ? radioBut : radioBut.value;
	console.log('activeStatementsRadioClick(): Active Statement Window Size[RadioBut]: ' + rVal);
	
	if (rVal === "hide")
	{
		// Hide all Statements
		$("#active-statements-win").css("display", "none");
	}
	else
	{
		// Set The OUTER max-size; clear any explicit height so CSS height:auto takes effect
		$("#active-statements").css({ "max-height": rVal, "height": "" });

		// SHOW all Statements
		$("#active-statements-win").css("display", "block");
	}

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-statements-show-radio", rVal);
}
function activeStatementsCounterTypeClick(radioBut)
{
	if (radioBut === null)
		return;

	var rVal = typeof(radioBut) == "string" ? radioBut : radioBut.value;
	console.log('activeStatementsCounterTypeClick(): Active Statement CounterType[RadioBut]: ' + rVal);

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-statements-counter-type", rVal);

	// Re-render from cached data — the raw JSON is unchanged, only the display type
	// changed, so dbxTuneCheckActiveStatements() would short-circuit on the
	// data === _lastActiveStatementData guard and never re-render.
	if (_lastActiveStatementData) {
		try {
			setActiveStatement(JSON.parse(_lastActiveStatementData));
			return;
		} catch(e) { /* fall through */ }
	}

	// No cached data yet — fetch from server
	dbxTuneCheckActiveStatements();
}
function activeStatementsPausedChkClick(checkbox) 
{
	if (checkbox === null)
		return;

	console.log('activeStatementsPausedChkClick(): Checked: ' + checkbox.checked);

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-statements-paused-chk", checkbox.checked ? 'checked' : 'not');

	if ( ! document.getElementById("active-statements-paused-chk").checked )
	{
		// Reset Last Active to ensure refresh
		_lastActiveStatementData = "";

		// When we UN-Pause we need to check for saved/current Active Statements
		dbxTuneCheckActiveStatements(); 
	}
	else
	{
		// This will just set the WATERMARK to PAUSED
		setActiveStatement();
	}
}
function activeStatementsAutoOpenChkClick(checkbox) 
{
	if (checkbox === null)
		return;

	console.log('activeStatementsAutoOpenChkClick(): Checked: ' + checkbox.checked);

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-statements-auto-open-chk", checkbox.checked ? 'checked' : 'not');
}
function activeStatementsStickyChkClick(checkbox)
{
	if (checkbox === null)
		return;

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-statements-sticky-chk", checkbox.checked ? 'checked' : 'not');

	// Only the CSS classes / offsets change: no need to rebuild the tables
	$('#active-statements-win .as-srv').each(function() { _asApplySticky(this); });
}
function activeStatementsCollapseAll()
{
	var $all    = $('#active-statements-win .as-srv');
	var anyOpen = $all.filter(':not(.as-collapsed)').length > 0;
	$all.each(function() { _asSetCollapsed(this, anyOpen); });
	_asRestoreLayout();
}
function activeStatementsCompExtDescClick(checkbox)
{
	if (checkbox === null)
		return;

	console.log('activeStatementsCompExtDescClick(): Checked: ' + checkbox.checked);

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-statements-compExtDesc-chk", checkbox.checked ? 'checked' : 'not');

	// Toggle only within the active-statements panel (not alarm panel)
	toggleActiveTableExtendedDescription('active-statements-win');
}



/**
 * Send a "refresh" request to all collectors
 */
function collectorRequestRefresh()
{
	console.log('collectorRequestRefresh(): CALLED');

//	const srvName = _serverList[0]; // NOTE: This needs to be improved... check for many etc...
	const srvName = _serverList.join(','); // to CSV

	$.ajax(
	{
		url: "/api/collector-refresh?srv="+srvName,
		type: 'get',
		dataType: 'json',
		//async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)

		success: function(data, status)
		{
			var jsonResp = data;
			console.log("RECEIVED DATA[collectorRequestRefresh]: ", jsonResp);
		},
		error: function(xhr, desc, err) 
		{
			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
		}
	}); // end: ajax call
} // end: function


// do: when the DOM is ready (this file is loaded in <head>: a short setTimeout could fire before <body> was parsed,
//     then the checkboxes did not exist yet and the saved values were silently ignored, for example 'Auto Open')
$(function()
{
	// Restore MaxExecTimeInMs
//	var savedVal_activeStatementsExecTime = getStorage('dbxtune_checkboxes_').get("active-statements-execTime-txt");
//	if (savedVal_activeStatementsExecTime === null || savedVal_activeStatementsExecTime === '')
//		savedVal_activeStatementsExecTime = 1000;
//	document.getElementById("active-statements-execTime-txt").value = savedVal_activeStatementsExecTime;
//	console.log("Restored 'active-statements-execTime-txt', value="+savedVal_activeStatementsExecTime);
	
	// Restore 'Paused' at the ACTIVE STATEMENTS "window"
//	var savedVal_activeStatementsPausedChk = getStorage('dbxtune_checkboxes_').get("active-statements-paused-chk");
//	if (savedVal_activeStatementsPausedChk == 'checked') $("#active-statements-paused-chk").attr('checked', 'checked');
//	if (savedVal_activeStatementsPausedChk == 'not')     $("#active-statements-paused-chk").removeAttr('checked');
	//activeStatementsPausedClick( document.getElementById("active-statements-paused-chk") );

	// Restore 'Auto Open' at the ACTIVE STATEMENTS "window"
	var savedVal_activeStatementsAutoOpenChk = getStorage('dbxtune_checkboxes_').get("active-statements-auto-open-chk");
	if (savedVal_activeStatementsAutoOpenChk == 'checked') $("#active-statements-auto-open-chk").attr('checked', 'checked');
	if (savedVal_activeStatementsAutoOpenChk == 'not')     $("#active-statements-auto-open-chk").removeAttr('checked');

	// Restore 'Auto Open' for the Alarm Panel
	var savedVal_alarmAutoOpenChk = getStorage('dbxtune_checkboxes_').get(_alarmPageKey('alarm-auto-open-chk'));
	if (savedVal_alarmAutoOpenChk == 'checked') $("#alarm-auto-open-chk").attr('checked', 'checked');
	if (savedVal_alarmAutoOpenChk == 'not')     $("#alarm-auto-open-chk").removeAttr('checked');
	//activeStatementsAutoOpenChkClick( document.getElementById("active-statements-auto-open-chk") );

	// Restore 'Sticky PK' at the ACTIVE STATEMENTS "window"
	if (getStorage('dbxtune_checkboxes_').get("active-statements-sticky-chk") == 'not') $("#active-statements-sticky-chk").prop('checked', false);

	// Restore 'Window Size' at the ACTIVE STATEMENTS "window"
	var savedVal_activeStatementsShowRadio = getStorage('dbxtune_checkboxes_').get("active-statements-show-radio");
	console.log("RESTORE ALARM Window size: savedVal_activeStatementsShowRadio="+savedVal_activeStatementsShowRadio);
	activeStatementsRadioClick( savedVal_activeStatementsShowRadio );
	radionButtonGroupSetSelectedValue("active-statements-show-radio", savedVal_activeStatementsShowRadio);
	
	// Restore 'CounterType'
	var savedVal_activeStatementsCounterType = getStorage('dbxtune_checkboxes_').get("active-statements-counter-type");
	console.log("RESTORE ALARM Window size: savedVal_activeStatementsCounterType="+savedVal_activeStatementsCounterType);
	activeStatementsCounterTypeClick( savedVal_activeStatementsCounterType );
	radionButtonGroupSetSelectedValue("active-statements-counter-type", savedVal_activeStatementsCounterType);
});


//-----------------------------------------------------------
// ACTIVE STATEMENTS: Collector-problem indicator
//-----------------------------------------------------------
// DbxCmLastSampleJson/DbxCmHistorySampleJson only get a row written for
// 'CmActiveStatements' when the collector actually produced rows that cycle
// (see CentralPersistWriterJdbc.saveCmJsonCounters()). When the collector fails
// (e.g. a SQLTimeoutException against the monitored DBMS), no row is written at
// all, so the panel would otherwise just silently show stale/no data.
//
// "Counter Details" already solves this for other CMs by live-proxying to the
// collector itself via /api/cc/mgt/cm/list (see dbxGraphCounterDetails.js) --
// that response already includes exceptionMsg/exceptionFullText for CmActiveStatements
// whenever it had a problem. We reuse that same endpoint here.

// srvName -> { exceptionMsg, exceptionFullText } | { offline:true, message } | (absent = OK)
var _asCollectorProblems = {};
// Last successfully parsed /api/last-sample or /api/history-sample payload, so a
// collector-problem state change alone can trigger a re-render without waiting
// for new counter data.
var _asLastAllEntries = null;

/** Parse a /api/cc/mgt/cm/list response body into a collector-problem descriptor, or undefined if none. */
function _asParseCollectorProblemFromCmList(bodyText)
{
	try
	{
		var r = JSON.parse(bodyText);
		if (r.error)
		{
			// e.g. "collector-offline", "srv-not-found" -- the proxy couldn't reach/resolve the collector
			return { offline: true, message: r.message || r.error };
		}
		if (r.groups)
		{
			for (var g=0; g<r.groups.length; g++)
			{
				var cms = (r.groups[g] && r.groups[g].cms) || [];
				for (var c=0; c<cms.length; c++)
				{
					if (cms[c].cmName === "CmActiveStatements" && cms[c].exceptionMsg)
						return { exceptionMsg: cms[c].exceptionMsg, exceptionFullText: cms[c].exceptionFullText };
				}
			}
		}
	}
	catch (ex)
	{
		console.log("_asParseCollectorProblemFromCmList(): failed to parse response: " + ex, bodyText);
	}
	return undefined; // no problem found
}

/**
 * Live-check every server in '_serverList' for a CmActiveStatements collector problem,
 * via the same '/api/cc/mgt/cm/list' proxy endpoint "Counter Details" uses. Updates
 * '_asCollectorProblems' and calls 'doneCallback(changed)' once all servers responded.
 * @param onlySrvName  (optional) check only this server (used on live data: only the server that just sent a sample)
 */
function _asRefreshCollectorProblems(timeStr, doneCallback, onlySrvName)
{
	var srvList = (_serverList || []).filter(function(srv) { return ! onlySrvName || srv === onlySrvName; });
	if (srvList.length === 0)
	{
		if (typeof doneCallback === "function") doneCallback(false);
		return;
	}

	var pending = srvList.length;
	var changed = false;

	srvList.forEach(function(srvName)
	{
		$.ajax({
			url: "/api/cc/mgt/cm/list",
			data: { srv: srvName, time: timeStr },
			dataType: "text",
			complete: function(xhr)
			{
				var newVal = (xhr.status === 0)
					? { offline: true, message: "Network error contacting DbxCentral" }
					: _asParseCollectorProblemFromCmList(xhr.responseText);

				if (JSON.stringify(_asCollectorProblems[srvName]) !== JSON.stringify(newVal))
					changed = true;

				if (newVal === undefined) delete _asCollectorProblems[srvName];
				else                       _asCollectorProblems[srvName] = newVal;

				pending--;
				if (pending <= 0 && typeof doneCallback === "function")
					doneCallback(changed);
			}
		});
	});
}

/** Build the same "Collector problem at sample time" warning banner Counter Details uses (dbxGraphCounterDetails.js). */
function _asBuildCollectorProblemBanner(srvName, problem)
{
	var div = document.createElement("div");
	// Override Bootstrap's '.alert' default margin-bottom:1rem (which otherwise stacks with
	// the per-server '<br>' spacer and shows up as an oversized gap above whatever follows --
	// the table, or the next server's "Active Statements on server:" label).
	div.style.margin = "4px 0";

	if (problem.offline)
	{
		div.className = "alert alert-secondary";
		div.style.fontSize = "0.85em";
		div.innerHTML = "<strong>&#9888; Collector unreachable</strong><br>"
			+ "Could not reach the collector for server '" + $("<span>").text(srvName).html() + "' to check for problems."
			+ (problem.message ? ("<br><span style='opacity:0.8'>" + $("<span>").text(problem.message).html() + "</span>") : "");
		return div;
	}

	div.className = "alert alert-warning";
	div.style.fontSize = "0.85em";
	var html = "<strong>&#9888; Collector problem at sample time</strong><br>"
		+ $("<span>").text(problem.exceptionMsg).html();

	if (problem.exceptionFullText)
	{
		html += "<br><details style='margin-top:4px'><summary style='cursor:pointer;'>Full stack trace</summary>"
			+ "<pre style='font-size:0.8em;white-space:pre-wrap;margin-top:4px;'>" + $("<span>").text(problem.exceptionFullText).html() + "</pre></details>";
	}

	div.innerHTML = html;
	return div;
}


//-----------------------------------------------------------
// ACTIVE STATEMENTS: server blocks, sticky columns, marked row, scroll positions, context menu
//-----------------------------------------------------------
// The panel is rebuilt for every new sample (setActiveStatement()), so everything the user did in it
// (scroll, marked row, collapsed servers) is kept here and put back after each rebuild.

// Primary key of CmActiveStatements per collector (getPkForVersion() of each CmActiveStatements):
// the sample JSON in Central has no PK information, and this also works for the history samples.
var ACTIVE_STMT_PK_COLS = {
	AseTune:       ['InstanceID', 'SPID', 'monSource'], // InstanceID: only on Cluster Edition
	SqlServerTune: ['session_id', 'monSource'],
	PostgresTune:  ['pid'],
	OracleTune:    ['SID'],
	MySqlTune:     ['Pid'],
	Db2Tune:       ['APPLICATION_HANDLE', 'MEMBER'],
	HanaTune:      ['HOST', 'PORT', 'CONNECTION_ID', 'STATEMENT_ID']
};

function _asLoadJson(key) { try { return JSON.parse(localStorage.getItem(key) || '{}') || {}; } catch(e) { return {}; } }
function _asSaveJson(key, obj) { try { localStorage.setItem(key, JSON.stringify(obj)); } catch(e) {} }

var _asScroll    = _asLoadJson('dbxc-as-scroll');      // srvName -> {l, t};  '\u0000panel' -> scrollTop of the whole panel
var _asCollapsed = _asLoadJson('dbxc-as-collapsed');   // srvName -> true
var _asMarked    = {};                                 // srvName -> row key (the PK values) of the marked row
var _asScrollSaveTimer = null;
function _asSaveScroll()
{
	clearTimeout(_asScrollSaveTimer);
	_asScrollSaveTimer = setTimeout(function() { _asSaveJson('dbxc-as-scroll', _asScroll); }, 300);
}

/** Sticky columns of a collector: the user's choice (right-click menu), or else the PK */
function _asGetStickyCols(appName, pkCols)
{
	var all = _asLoadJson('dbxc-as-sticky-cols');
	return Array.isArray(all[appName]) ? all[appName] : pkCols;
}
function _asSetStickyCols(appName, cols) // null = back to the PK
{
	var all = _asLoadJson('dbxc-as-sticky-cols');
	if (cols) all[appName] = cols; else delete all[appName];
	_asSaveJson('dbxc-as-sticky-cols', all);
}
function _asGetHiddenCols(appName) { return _asLoadJson('dbxc-as-hidden-cols')[appName] || {}; }
function _asSetHiddenCols(appName, map)
{
	var all = _asLoadJson('dbxc-as-hidden-cols');
	if (map && Object.keys(map).length) all[appName] = map; else delete all[appName];
	_asSaveJson('dbxc-as-hidden-cols', all);
}

/** Identifies a row between samples: its PK values (or the first columns when the collector has no known PK) */
function _asRowKey(row, pkCols, cols)
{
	var keyCols = pkCols.length ? pkCols : cols.slice(0, 3);
	return keyCols.map(function(c) { return String(row[c]); }).join('\u0001');
}

/** One block per server: header (collapse, name, collector, count, colour legend); the content is added by the caller */
function _asBuildSrvDiv(appName, srvName, rowCount, legend)
{
	var div = document.createElement("div");
	div.id        = "active-statements-srv-" + srvName;
	div.className = "as-srv" + (_asCollapsed[srvName] ? " as-collapsed" : "");
	div.setAttribute("data-srv", srvName);
	div.statementsRowCount = rowCount;

	var legendHtml = "";
	if (legend)
	{
		legendHtml = '<span class="as-legend">' + legend.map(function(l) {
			var shortTxt = l[1].split(/[(,]/)[0].trim(); // the full text is the tooltip
			return '<span title="' + escHtml(l[1]) + '"><i class="active-statement-row-' + l[0] + '"></i>' + escHtml(shortTxt) + '</span>';
		}).join('') + '</span>';
	}

	var hdr = document.createElement("div");
	hdr.className = "as-srv-hdr";
	hdr.title     = "Click to collapse / expand";
	hdr.innerHTML = '<span class="as-caret">&#9662;</span>'
		+ '<span class="as-srv-name">' + escHtml(srvName) + '</span>'
		+ '<span class="as-app-tag">' + escHtml(appName) + '</span>'
		+ '<span class="badge rounded-pill ' + (rowCount ? 'text-bg-danger' : 'text-bg-secondary') + '">' + rowCount + '</span>'
		+ '<span>Active Statement' + (rowCount === 1 ? '' : 's') + '</span>'
		+ legendHtml;
	div.appendChild(hdr);
	return div;
}

function _asSetCollapsed(srvDiv, collapsed)
{
	var srvName = srvDiv.getAttribute("data-srv");
	srvDiv.classList.toggle("as-collapsed", collapsed);
	if (collapsed) _asCollapsed[srvName] = true; else delete _asCollapsed[srvName];
	_asSaveJson('dbxc-as-collapsed', _asCollapsed);
}

/**
 * Pin the sticky columns of one server table to the left edge (same idea as Counter Details 'Sticky PK'):
 * the k-th sticky column gets 'left' = the widths of the sticky columns before it.
 * Needs the real column widths, so it only works while the panel is visible (see _asRestoreLayout()).
 */
function _asApplySticky(srvDiv)
{
	var d   = srvDiv._asData;
	var tab = srvDiv.querySelector("table.as-tab");
	if (!d || !tab) return;

	Array.prototype.forEach.call(tab.querySelectorAll(".as-sticky"), function(el) {
		el.classList.remove("as-sticky", "as-sticky-last");
		el.style.left = "";
	});
	if ( ! document.getElementById("active-statements-sticky-chk").checked ) return;

	var hiddenMap  = _asGetHiddenCols(d.appName);
	var stickyCols = _asGetStickyCols(d.appName, d.pkCols);
	var headCells  = tab.tHead.rows[0].cells;
	var maxLeft    = srvDiv.querySelector(".as-tab-wrap").clientWidth * 0.6; // never let the pinned columns take the whole width
	var stickyIdx  = [], lefts = [], left = 0;
	for (var ci = 0; ci < d.cols.length; ci++)
	{
		if (stickyCols.indexOf(d.cols[ci]) < 0 || hiddenMap[d.cols[ci]]) continue;
		var w = headCells[ci].getBoundingClientRect().width;
		if (w === 0 || left + w > maxLeft) break; // not visible (yet), or too wide
		stickyIdx.push(ci); lefts.push(left); left += w;
	}
	Array.prototype.forEach.call(tab.rows, function(tr) {
		stickyIdx.forEach(function(ci, k) {
			var cell = tr.cells[ci];
			if (!cell) return;
			cell.classList.add("as-sticky");
			if (k === stickyIdx.length - 1) cell.classList.add("as-sticky-last");
			cell.style.left = lefts[k] + "px";
		});
	});
}

/**
 * After a rebuild (or when the panel is opened): size the table scrollers, pin the sticky columns, and put back
 * the scroll positions. Done right after the new content is in the (visible) document: a scroll position set on
 * an element that is not in the document, or not visible, is ignored by the browser.
 */
function _asRestoreLayout()
{
	var as  = document.getElementById("active-statements");
	var win = document.getElementById("active-statements-win");
	if (!as || !win || !$(as).is(':visible')) return;

	// Height of the table scrollers: a single server may use the whole panel, several servers share it
	var maxH    = parseFloat(getComputedStyle(as).maxHeight) || window.innerHeight * 0.85;
	if (as.style.height) maxH = Math.min(maxH, parseFloat(as.style.height)); // resized by the user
	var srvDivs = win.querySelectorAll(".as-srv");
	var avail   = maxH - document.getElementById("active-statements-ctl").offsetHeight - 16 - srvDivs.length * 30;
	var openCnt = win.querySelectorAll(".as-srv:not(.as-collapsed) .as-tab-wrap").length;
	var wrapH   = Math.max(120, openCnt <= 1 ? avail : avail / Math.min(openCnt, 2));

	Array.prototype.forEach.call(srvDivs, function(srvDiv) {
		var wrap = srvDiv.querySelector(".as-tab-wrap");
		if (!wrap) return;
		wrap.style.maxHeight = Math.floor(wrapH) + "px";
		_asApplySticky(srvDiv);
		var pos = _asScroll[srvDiv.getAttribute("data-srv")];
		if (pos)
		{
			wrap._asRestoring = true;
			wrap.scrollLeft   = pos.l;
			wrap.scrollTop    = pos.t;
			setTimeout(function() { wrap._asRestoring = false; }, 0); // the scroll event of the restore comes after this
		}
	});
	if (_asScroll['\u0000panel']) win.scrollTop = _asScroll['\u0000panel'];
}

/** Mark the row (single click); remembered per server by its PK, so it stays marked in the next samples */
function _asMarkRow(srvDiv, ri)
{
	var d = srvDiv._asData;
	$(srvDiv).find("tr.as-row-marked").removeClass("as-row-marked");
	if (ri < 0) { delete _asMarked[d.srvName]; return; }
	_asMarked[d.srvName] = _asRowKey(d.rows[ri], d.pkCols, d.cols);
	$(srvDiv).find('tbody tr[data-ri="' + ri + '"]').addClass("as-row-marked");
}

/** Right-click menu: the same menu (and copy formats) as Counter Details, see dbxGraphCounterDetails.js */
function _asShowContextMenu(clientX, clientY, srvDiv, ri, ci)
{
	var d = srvDiv._asData;
	var menu = _cmEnsureTableContextMenu();
	$(menu).toggleClass('cm-ctx-dark', $('#active-statements').hasClass('as-dark'));

	var hiddenMap  = _asGetHiddenCols(d.appName);
	var visCols    = d.cols.filter(function(c) { return !hiddenMap[c]; });
	var isNumeric  = visCols.map(function(c) { return d.rows.some(function(r) { return typeof r[c] === 'number'; }); });
	var rowVals    = function(row) { return visCols.map(function(c) { return row[c]; }); };
	var onRow      = ri >= 0;
	var colName    = ci >= 0 ? d.cols[ci] : '';
	var shortCol   = colName.length > 22 ? colName.substring(0, 21) + '…' : colName;
	var stickyCols = _asGetStickyCols(d.appName, d.pkCols);
	var isSticky   = stickyCols.indexOf(colName) >= 0;
	var hiddenCnt  = Object.keys(hiddenMap).length;
	var copy       = function(txt, what) { _cmCopyToClipboard(txt, what + ' copied to clipboard'); };

	var actions = [];
	var item = function(icon, labelHtml, hint, fn) {
		actions.push(fn || null);
		return '<div class="cm-ctx-item' + (fn ? '' : ' cm-ctx-disabled') + '" data-act="' + (actions.length - 1) + '">'
			+ '<span class="cm-ctx-lbl"><i class="fa ' + icon + '"></i><span>' + labelHtml + '</span></span>'
			+ (hint ? '<span class="cm-ctx-hint">' + escHtml(hint) + '</span>' : '') + '</div>';
	};
	var subMenu = function(icon, labelHtml, subHtml, enabled) {
		return '<div class="cm-ctx-item cm-ctx-has-sub' + (enabled ? '' : ' cm-ctx-disabled') + '">'
			+ '<span class="cm-ctx-lbl"><i class="fa ' + icon + '"></i><span>' + labelHtml + '</span></span><span class="cm-ctx-hint">&#9656;</span>'
			+ (enabled ? '<div class="cm-ctx-sub">' + subHtml + '</div>' : '') + '</div>';
	};
	var sep = '<div class="cm-ctx-sep"></div>';
	var row = onRow ? d.rows[ri] : null;

	var html = item('fa-list-alt', 'Row Detail&hellip;', 'Dbl-click', onRow ? function() { d.openDetail(row); } : null);
	html += sep;
	html += item('fa-clone', 'Copy Cell to clipboard' + (onRow && colName ? ' <small style="opacity:0.8;">(' + escHtml(shortCol) + ')</small>' : ''), '',
		onRow && colName ? function() { copy(_cmCleanCellStr(row[colName], ''), 'Cell'); } : null);
	html += subMenu('fa-bars', 'Copy Row to clipboard', ''
		+ item('fa-table',       'ASCII Table',                            '',      function() { copy(_cmFormatAsciiTable(visCols, [rowVals(row)], isNumeric, {}), 'Row'); })
		+ item('fa-columns',     'Tab separator (\\t), With Column Names', 'Excel', function() { copy(_cmFormatDelimited(visCols, [rowVals(row)], '\t', { withColNames: true }), 'Row'); })
		+ item('fa-file-text-o', 'Comma separator (,), With Column Names', 'CSV',   function() { copy(_cmFormatDelimited(visCols, [rowVals(row)], ',',  { withColNames: true }), 'Row'); })
		+ item('fa-align-left',  'Column = Value list (vertical)',         '',      function() { copy(visCols.map(function(c) { return c + ' = ' + _cmCleanCellStr(row[c], 'NULL'); }).join('\n'), 'Row'); }),
		onRow);
	html += subMenu('fa-clipboard', 'Copy Table to clipboard', ''
		+ item('fa-table',       'ASCII Table',                            '',      function() { copy(_cmFormatAsciiTable(visCols, d.rows.map(rowVals), isNumeric, {}), 'Table'); })
		+ item('fa-columns',     'Tab separator (\\t), With Column Names', 'Excel', function() { copy(_cmFormatDelimited(visCols, d.rows.map(rowVals), '\t', { withColNames: true }), 'Table'); })
		+ item('fa-file-text-o', 'Comma separator (,), With Column Names', 'CSV',   function() { copy(_cmFormatDelimited(visCols, d.rows.map(rowVals), ',',  { withColNames: true }), 'Table'); }),
		true);

	// Sticky + hidden columns: saved per collector type (the same columns for all its servers)
	html += sep;
	if (colName)
	{
		html += isSticky
			? item('fa-thumb-tack', "Remove sticky from column '" + escHtml(shortCol) + "'", '', function() { _asSetStickyCols(d.appName, stickyCols.filter(function(c) { return c !== colName; })); _asReapplyAll(false); })
			: item('fa-thumb-tack', "Make column '"              + escHtml(shortCol) + "' sticky", '', function() { _asSetStickyCols(d.appName, stickyCols.concat([colName])); _asReapplyAll(false); });
	}
	if (_asGetStickyCols(d.appName, d.pkCols) !== d.pkCols)
		html += item('fa-undo', 'Reset sticky columns (to the PK)', '', function() { _asSetStickyCols(d.appName, null); _asReapplyAll(false); });
	if (colName && visCols.length > 1)
		html += item('fa-eye-slash', "Hide column '" + escHtml(shortCol) + "'", '', function() { hiddenMap[colName] = true; _asSetHiddenCols(d.appName, hiddenMap); _asReapplyAll(true); });
	if (hiddenCnt > 0)
		html += item('fa-eye', 'Reset Hidden Columns (' + hiddenCnt + ')', '', function() { _asSetHiddenCols(d.appName, null); _asReapplyAll(true); });

	if (_asMarked[d.srvName] !== undefined)
	{
		html += sep;
		html += item('fa-eraser', 'Unmark Selected Row', 'Ctrl+Click', function() { _asMarkRow(srvDiv, -1); });
	}

	menu.innerHTML = html;
	$(menu).off('click.cmAct').on('click.cmAct', '.cm-ctx-item[data-act]', function(ev) {
		ev.preventDefault();
		ev.stopPropagation();
		var fn = actions[parseInt($(this).attr('data-act'), 10)];
		_cmHideTableContextMenu();
		if (typeof fn === 'function') fn();
	});

	menu.style.left = '0px'; menu.style.top = '0px'; menu.style.display = 'block';
	var r = menu.getBoundingClientRect();
	menu.style.left = Math.max(6, Math.min(clientX, window.innerWidth  - r.width  - 6)) + 'px';
	menu.style.top  = Math.max(6, Math.min(clientY, window.innerHeight - r.height - 6)) + 'px';
}

/** After a sticky/hidden column change: hidden columns need a re-render (the cells' classes), sticky only new offsets */
function _asReapplyAll(rerender)
{
	if (rerender && _lastActiveStatementData)
		setActiveStatement(JSON.parse(_lastActiveStatementData));
	else
		$('#active-statements-win .as-srv').each(function() { _asApplySticky(this); });
}

// Mouse actions on the tables (bound once: the content is rebuilt for every sample)
$(function()
{
	var $win = $('#active-statements-win');

	$win.on('scroll', function() { _asScroll['\u0000panel'] = this.scrollTop; _asSaveScroll(); });

	$win.on('click', '.as-srv-hdr', function() {
		var srvDiv = this.parentNode;
		_asSetCollapsed(srvDiv, !srvDiv.classList.contains('as-collapsed'));
		_asRestoreLayout();
	});

	// Single click: mark the row (Ctrl/Cmd+click on the marked row: unmark). Not on the plan/SQL/lock icons, they open their own dialog
	$win.on('click', 'table.as-tab tbody tr[data-ri]', function(e) {
		if ($(e.target).closest('[data-bs-toggle="modal"]').length > 0) return;
		var srvDiv = $(this).closest('.as-srv')[0];
		if ((e.ctrlKey || e.metaKey) && this.classList.contains('as-row-marked'))
			_asMarkRow(srvDiv, -1);
		else
			_asMarkRow(srvDiv, parseInt(this.getAttribute('data-ri'), 10));
	});

	// Double click: the row detail dialog
	$win.on('dblclick', 'table.as-tab tbody tr[data-ri]', function(e) {
		if ($(e.target).closest('[data-bs-toggle="modal"]').length > 0) return;
		try { window.getSelection().removeAllRanges(); } catch(ex) {} // the word the double click selected
		var srvDiv = $(this).closest('.as-srv')[0];
		var ri     = parseInt(this.getAttribute('data-ri'), 10);
		_asMarkRow(srvDiv, ri);
		srvDiv._asData.openDetail(srvDiv._asData.rows[ri]);
	});

	// Right click on a row or a column header: the menu
	$win.on('contextmenu', 'table.as-tab tbody tr[data-ri], table.as-tab thead th[data-ci]', function(e) {
		e.preventDefault();
		e.stopPropagation();
		var srvDiv = $(this).closest('.as-srv')[0];
		var $tr    = $(this).closest('tbody tr[data-ri]');
		var ri     = $tr.length ? parseInt($tr.attr('data-ri'), 10) : -1;
		var $cell  = $(e.target).closest('td, th');
		var ci     = $cell.length ? $cell.index() : -1;
		if (ri >= 0) _asMarkRow(srvDiv, ri);
		_asShowContextMenu(e.clientX, e.clientY, srvDiv, ri, ci);
	});
});


/**
 * Get Active Statements saved in the Central PCS (last known/received values)
 */
// Remember last active statements (if no changes, then we can skip the update)
var _lastActiveStatementData = "";
/**
 * @param onlySrvName (optional) on live data: only check the collector problem for the server that just sent a sample
 *                    (otherwise every sample from ANY server would check ALL servers: N*N calls per sample interval)
 */
function dbxTuneCheckActiveStatements(onlySrvName)
{
	console.log("dbxTuneCheckActiveStatements(onlySrvName=" + onlySrvName + ")");

	if ( ! _subscribe )
	{
		$("#subscribe-feedback-msg").html("<s>subscribe</s>");
		return;
	}

//	const srvName = _serverList[0]; // NOTE: This needs to be improved... check for many etc...
	const srvName = _serverList.join(','); // to CSV
	
	if (_serverList.length > 1)
	{
		console.log("dbxTuneCheckActiveStatements(): Found " + _serverList.length + " entries in the serverlist. ONLY FIRST WILL BE CHECKED. _serverList=" + _serverList);
	}

	// Live-check each collector for a CmActiveStatements problem (see _asRefreshCollectorProblems()
	// above) -- catches the case where the collector failed and no new sample was ever written,
	// which otherwise looks identical to "no active statements" or "nothing changed".
	_asRefreshCollectorProblems(moment().format('YYYY-MM-DD HH:mm:ss'), function(changed)
	{
		if (changed && _asLastAllEntries)
			setActiveStatement(_asLastAllEntries);
	}, onlySrvName);

	$.ajax(
	{
		url: "/api/last-sample?srv="+srvName+"&cm=CmActiveStatements",
		type: 'get',
		//async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)

		success: function(data, status)
		{
			console.log("DEBUG: dbxTuneCheckActiveStatements(): CALL SUCCESS...");
		//	console.log("DEBUG: dbxTuneCheckActiveStatements(): CALL SUCCESS... data & _lastActiveStatementData", data, _lastActiveStatementData);
			if (data === _lastActiveStatementData)
			{
				console.log("DEBUG: dbxTuneCheckActiveStatements(): NO DATA CHANGE for STATEMENTS...");

				// This will just clear the Watermark if we are in PAUSED mode
				setActiveStatement();

				return;
			}
			_lastActiveStatementData = data;

			var jsonResp = JSON.parse(data);
			console.log("RECEIVED DATA[dbxTuneCheckActiveStatements]: ", jsonResp);

			_asLastAllEntries = jsonResp;
			setActiveStatement(jsonResp);
		},
		error: function(xhr, desc, err) 
		{
			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
		}
	}); // end: ajax call
} // end: function

//function dbxTuneGetHistoryStatements(sampleTime)
function dbxTuneGetHistoryStatements(startTime, endTime)
{
	console.log("dbxTuneGetHistoryStatements(startTime=|" + startTime + "|, endTime=|" + endTime + "|.");

	// The statements shown are from this time (showplan "Table Information" should describe the tables as they were then)
	_historySampleTs = startTime || '';

//	if ( ! _subscribe )
//	{
//		$("#subscribe-feedback-msg").html("<s>subscribe</s>");
//		return;
//	}

//	const srvName = _serverList[0]; // NOTE: This needs to be improved... check for many etc...
	const srvName = _serverList.join(','); // to CSV
	
	if (_serverList.length > 1)
	{
		console.log("dbxTuneGetHistoryStatements(): Found " + _serverList.length + " entries in the serverlist. ONLY FIRST WILL BE CHECKED. _serverList=" + _serverList);
	}

	const urlStr = "/api/history-sample"
	             + "?srv="        + srvName
	             + "&cm="         + "CmActiveStatements"
//	             + "&sampleTime=" + sampleTime
	             + "&startTime="  + startTime
	             + "&endTime="    + endTime
	             + "";
	console.log("dbxTuneGetHistoryStatements(): Calling url '" + urlStr + "'.");

	// Show info that we are getting data (this might be slow), only disaply after x ms
	// And in the below SUCCESS/FAIL -- CLOSE the info field/popup
//	document.getElementById("dbx-history-get-data-bussy").style.visibility = 'visible';
	var dbxHistoryGetDataBussyTime = setTimeout(function() { document.getElementById("dbx-history-get-data-bussy").style.visibility = 'visible'; }, 20);

	// Live-check each collector for a CmActiveStatements problem at this point in history (same
	// idea as dbxTuneCheckActiveStatements() -- see _asRefreshCollectorProblems() above).
	_asRefreshCollectorProblems(startTime, function(changed)
	{
		if (changed && _asLastAllEntries)
			setActiveStatement(_asLastAllEntries);
	});

	// GET Data
	$.ajax(
	{
		url: urlStr,
		type: 'get',
		//async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)
			
		success: function(data, status) 
		{
			console.log("DEBUG: dbxTuneGetHistoryStatements(): CALL SUCCESS...");
//			console.log("DEBUG: dbxTuneGetHistoryStatements(): DATA: " + data, data);
//			console.log("DEBUG: dbxTuneGetHistoryStatements(): DATA: ", data);
		//	console.log("DEBUG: dbxTuneGetHistoryStatements(): CALL SUCCESS... data & _lastActiveStatementData", data, _lastActiveStatementData);
//			if (data === _lastActiveStatementData)
//			{
//				console.log("DEBUG: dbxTuneGetHistoryStatements(): NO DATA CHANGE for STATEMENTS...");
//
//				// This will just clear the Watermark if we are in PAUSED mode
//				//setActiveStatement();
//
//				return;
//			}
			_lastActiveStatementData = data;

			var jsonResp = JSON.parse(data);
			console.log("RECEIVED DATA[dbxTuneGetHistoryStatements]: ", jsonResp);

			_asLastAllEntries = jsonResp;
			setHistoryStatement(jsonResp);

			// CLOSE the info field (that we are getting data from the DB)
			clearTimeout(dbxHistoryGetDataBussyTime);
			document.getElementById("dbx-history-get-data-bussy").style.visibility = 'hidden';
		},
		error: function(xhr, desc, err) 
		{
			clearTimeout(dbxHistoryGetDataBussyTime);
			document.getElementById("dbx-history-get-data-bussy").style.visibility = 'hidden';

			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
		}
	}); // end: ajax call
} // end: function

/**
 * This should return active Statements (or CM's)
 * This so we can draw a "marker" section below the history-timeline-slider to indicate where we have ACTIVITY
 */
function dbxTuneGetActiveHistoryStatements(startTime, endTime)
{
	console.log("dbxTuneGetActiveHistoryStatements(startTime=|" + startTime + "|, endTime=|" + endTime + "|.");

//	if ( ! _subscribe )
//	{
//		$("#subscribe-feedback-msg").html("<s>subscribe</s>");
//		return;
//	}

//	const srvName = _serverList[0]; // NOTE: This needs to be improved... check for many etc...
	const srvName = _serverList.join(','); // to CSV
	
	if (_serverList.length > 1)
	{
		console.log("dbxTuneGetActiveHistoryStatements(): Found " + _serverList.length + " entries in the serverlist. ONLY FIRST WILL BE CHECKED. _serverList=" + _serverList);
	}

	const urlStr = "/api/history-active-samples"
		+ "?srv="       + srvName 
		+ "&cm="        + "CmActiveStatements" 
		+ "&startTime=" + startTime
		+ "&endTime="   + endTime;
	console.log("dbxTuneGetActiveHistoryStatements(): Calling url '" + urlStr + "'.");
	
	var returnVal = null;
	$.ajax(
	{
		url: urlStr,
		type: 'get',
		async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)
			
		success: function(data, status) 
		{
			console.log("DEBUG: dbxTuneGetActiveHistoryStatements(): CALL SUCCESS...");
//			console.log("DEBUG: dbxTuneGetActiveHistoryStatements(): DATA: " + data, data);
		//	console.log("DEBUG: dbxTuneGetActiveHistoryStatements(): CALL SUCCESS... data & _lastActiveStatementData", data, _lastActiveStatementData);
//			if (data === _lastActiveStatementData)
//			{
//				console.log("DEBUG: dbxTuneGetActiveHistoryStatements(): NO DATA CHANGE for STATEMENTS...");
//
//				// This will just clear the Watermark if we are in PAUSED mode
//				//setActiveStatement();
//
//				return;
//			}
//			_lastActiveStatementData = data;
			
			var jsonResp = JSON.parse(data);
			console.log("RECEIVED DATA[dbxTuneGetActiveHistoryStatements]: ", jsonResp);

			//setHistoryStatement(jsonResp);
			
			returnVal = jsonResp;
			
		},
		error: function(xhr, desc, err) 
		{
			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
		}
	}); // end: ajax call
	
	return returnVal;
} // end: function


//-----------------------------------------------------------
// ACTIVE ALARMS
//-----------------------------------------------------------
function radionButtonGroupSetSelectedValue(name, selectdValue) 
{
	console.log("radionButtonGroupSetSelectedValue(): name="+name+", selectedValue="+selectdValue);
	$('input[name="' + name+ '"][value="' + selectdValue + '"]').prop('checked', true);
}

function activeAlarmsRadioClick(radioBut) 
{
	if (radioBut === 'undefined' || radioBut === null)
		return;

	var rVal = typeof(radioBut) == "string" ? radioBut : radioBut.value;
	console.log('activeAlarmsRadioClick(): Active Alarm Window Size[RadioBut]: ' + rVal);
	
	if (rVal === "hide")
	{
		// Hide all Alarms
		$("#active-alarms-win").css("display", "none");
	}
	else
	{
		// Set The OUTER max-size
		$("#active-alarms").css("max-height", rVal);

		// SHOW all Alarms
		$("#active-alarms-win").css("display", "block");
	}

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-alarms-show-radio", rVal);
}
function activeAlarmsChkClick(checkbox) 
{
	if (checkbox === 'undefined' || checkbox === null)
		return;

	console.log('activeAlarmsChkClick(): Checked: ' + checkbox.checked);
	if (checkbox.checked)
	{
		$("#active-alarms-ctl").css("background-color", 'rgba(255, 195, 83, 1.0)');
		$("#active-alarms")    .css("background-color", 'rgba(255, 195, 83, 1.0)');
	}
	else
	{
		$("#active-alarms-ctl").css("background-color", 'rgba(255, 195, 83, 0.5)');
		$("#active-alarms")    .css("background-color", 'rgba(255, 195, 83, 0.5)');
	}

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-alarms-solid-chk", checkbox.checked ? 'checked' : 'not');
}
function activeAlarmsCompExtDescClick(checkbox)
{
	if (checkbox === 'undefined' || checkbox === null)
		return;

	console.log('activeAlarmsCompExtDescClick(): Checked: ' + checkbox.checked);

	// Save last known value in "WebBrowser storage"
	getStorage('dbxtune_checkboxes_').set("active-alarms-compExtDesc-chk", checkbox.checked ? 'checked' : 'not');

	// Toggle only within the alarm panel (not active-statements panel)
	toggleActiveTableExtendedDescription('alarm-panel');
}

// do: deferred (since all DOM elements might not be created yet)
setTimeout(function()
{
	// Restore 'Solid Background' at the ACTIVE ALARMS "window"
	var savedVal_activeAlarmsSolidChk = getStorage('dbxtune_checkboxes_').get("active-alarms-solid-chk");
	if (savedVal_activeAlarmsSolidChk == 'checked') $("#active-alarms-solid-chk").attr('checked', 'checked');
	if (savedVal_activeAlarmsSolidChk == 'not')     $("#active-alarms-solid-chk").removeAttr('checked');
	activeAlarmsChkClick( document.getElementById("active-alarms-solid-chk") );

	// Restore 'Window Size' at the ACTIVE ALARMS "window"
	var savedVal_activeAlarmsShowRadio = getStorage('dbxtune_checkboxes_').get("active-alarms-show-radio");
	console.log("RESTORE ALARM Window size: savedVal_activeAlarmsShowRadio="+savedVal_activeAlarmsShowRadio);
	activeAlarmsRadioClick( savedVal_activeAlarmsShowRadio );
	radionButtonGroupSetSelectedValue("active-alarms-show-radio", savedVal_activeAlarmsShowRadio);

	// Restore alarm history window size from localStorage
	try {
		var sb = localStorage.getItem('alarmHistoryBefore');
		var sa = localStorage.getItem('alarmHistoryAfter');
		if (sb !== null) _alarmHistoryBefore = parseInt(sb, 10) || 30;
		if (sa !== null) _alarmHistoryAfter  = parseInt(sa, 10) || 5;
	} catch(e) {}
}, 10);


// Create a CALLBACK function to set TableRow Colors etc, used when calling: jsonToTable(...)
// alarmTrCallback and alarmTdCallback defined in dbxcentral.utils.js


/**
 * Open the #dbx-view-alarmView-dialog modal and populate it via /api/alarm/formatter.
 * Works in both graph.html and index.html (both have the modal + formatter handler).
 * Z-index is bumped above all floating panels using window._dbxTopZ.
 */
// _dbxModalApplyDark, alarmDetailShowModal, alarmTrCallback, alarmTdCallback,
// alarmShowMuteDialog, alarmMuteSubmit, _alarmMuteCurrentRow
// → all defined in dbxcentral.utils.js (loaded by both index.html and graph.html)


// ───────────────────────────────────────────────────────────────────────────
// Alarm Panel — replaces old orange bottom bar
// ───────────────────────────────────────────────────────────────────────────

var _alarmPanelTab      = 'active';  // graph-specific: 'active' or 'history'
var _alarmHistoryTs     = null;
var _alarmHistoryBefore = 30;  // minutes before clicked timestamp
var _alarmHistoryAfter  = 5;   // minutes after clicked timestamp
// History mode alarm cache: fetched once per history range, reused on every slider tick.
var _alarmHistoryCache    = null; // cached raw event array for the full history range
var _alarmHistoryCacheKey = null; // fetchStart string used as the cache key
// Note: _alarmPanelOpen and _alarmPanelAllData are defined in dbxAlarm.js (shared)

// Colours of the Active Statements panel: [Auto | Light | Dark] in its header (Auto = same as the page), remembered per browser
var _activeStatementsTheme = DbxTheme.panelMode({
	key   : 'activeStatements',
	mount : '#active-statements-theme',
	apply : function(dark) { $('#active-statements').toggleClass('as-dark', dark); }
});

// graph.html override of alarmPanelToggle — adds history-tab + _colorSchema support
function alarmPanelToggle()
{
	_alarmPanelOpen = !_alarmPanelOpen;
	if (_alarmPanelOpen) {
		var $p = $('#alarm-panel');
		// Convert bottom-anchored to top/left so jQuery UI draggable works
		if (!$p.data('positioned')) {
			var h = $p.outerHeight() || Math.round(window.innerHeight * 0.30);
			$p.css({ bottom: '', top: (window.innerHeight - h) + 'px', left: '0px' });
			$p.data('positioned', true);
		}
		// Colours: the panel's Auto/Light/Dark choice (Auto = same as the page), see dbxAlarm.js
		_alarmThemeCtrl().refresh();
		$p.show();
		if (_alarmHistoryTs) {
			alarmPanelShowTab('history');
			alarmPanelLoadHistory(_alarmHistoryTs);
		} else {
			alarmPanelShowTab('active');
			alarmPanelLoadActive();
		}
	} else {
		$('#alarm-panel').hide();
	}
}

function alarmPanelShowTab(tab)
{
	_alarmPanelTab = tab;
	if (tab === 'history' && _alarmHistoryTs) {
		alarmPanelLoadHistory(_alarmHistoryTs);
	} else if (tab === 'active') {
		$('#alarm-panel-title').text('Active Alarms');
		$('#alarm-history-range').hide();
	}
}

function alarmHistoryWindowChanged()
{
	var b = parseInt($('#alarm-panel-before').val(), 10);
	var a = parseInt($('#alarm-panel-after').val(), 10);
	if (isNaN(b) || b < 1) b = 1;
	if (isNaN(a) || a < 0) a = 0;
	_alarmHistoryBefore = b;
	_alarmHistoryAfter  = a;
	try { localStorage.setItem('alarmHistoryBefore', b); localStorage.setItem('alarmHistoryAfter', a); } catch(e) {}
	if (_alarmHistoryTs) alarmPanelLoadHistory(_alarmHistoryTs);
}

// alarmPanelUpdateBtn is defined in dbxAlarm.js (shared)

function alarmPanelLiveRefresh(srvName)
{
	// If the user is viewing history, capture that state now (before the async AJAX).
	// We must NOT overwrite _alarmHistoryTs / _alarmPanelTab or re-render the panel
	// while history mode is active — doing so (as the old code did unconditionally) would
	// replace the history view with one server's live alarms on every data push.
	var inHistory = (_alarmHistoryTs !== null);

	if (!inHistory) {
		_alarmPanelTab = 'active';
		$('#alarm-panel-title').text('Active Alarms');
	}

	$.ajax({
		url: "api/alarm/active",
		type: 'get',
		success: function(data) {
			var jsonResp;
			try { jsonResp = JSON.parse(data); } catch(e) { return; }
			// Filter to servers currently shown in this graph page
			if (Array.isArray(jsonResp) && _serverList && _serverList.length > 0)
				jsonResp = jsonResp.filter(function(e) { return _serverList.indexOf(e.srvName) >= 0; });
			var activeCount = Array.isArray(jsonResp) ? jsonResp.filter(function(e) { return !e.isMuted; }).length : 0;
			var mutedCount  = Array.isArray(jsonResp) ? jsonResp.filter(function(e) { return  e.isMuted; }).length : 0;

			// Always update button badge + page title notification
			alarmPanelUpdateBtn(activeCount, mutedCount);
			if (activeCount > 0) pageTitleNotification.on("---ALARM---", 1000);
			else                 pageTitleNotification.off();

			// Auto Open / Close — skip auto-close in history mode (user is actively reviewing)
			if (activeCount > 0 && !_alarmPanelOpen && $('#alarm-auto-open-chk').prop('checked'))
				alarmPanelToggle();
			else if (!inHistory && activeCount === 0 && _alarmPanelOpen && $('#alarm-auto-open-chk').prop('checked'))
				alarmPanelToggle();

			// Only re-render panel content in live/active mode
			if (!inHistory && _alarmPanelOpen && _alarmPanelTab === 'active')
				alarmPanelRenderActive(jsonResp, srvName);
		},
		error: function() {}
	});
}

function alarmPanelLoadActive()
{
	$('#alarm-panel-title').text('Active Alarms');
	$('#alarm-panel-content').html('<em style="color:#777">Loading&hellip;</em>');
	$.ajax({
		url: "api/alarm/active",
		type: 'get',
		success: function(data) {
			var jsonResp;
			try { jsonResp = JSON.parse(data); } catch(e) {
				$('#alarm-panel-content').html('<em>Parse error</em>'); return;
			}
			// Filter to servers currently shown in this graph page
			if (Array.isArray(jsonResp) && _serverList && _serverList.length > 0)
				jsonResp = jsonResp.filter(function(e) { return _serverList.indexOf(e.srvName) >= 0; });
			var activeCount = Array.isArray(jsonResp) ? jsonResp.filter(function(e) { return !e.isMuted; }).length : 0;
			var mutedCount  = Array.isArray(jsonResp) ? jsonResp.filter(function(e) { return  e.isMuted; }).length : 0;
			alarmPanelUpdateBtn(activeCount, mutedCount);
			alarmPanelRenderActive(jsonResp, null);
		},
		error: function() {
			$('#alarm-panel-content').html('<em style="color:red">Failed to load alarms.</em>');
		}
	});
}

function alarmPanelLoadHistory(ts, historyStart)
{
	_alarmHistoryTs = ts;
	_alarmPanelTab  = 'history';
	var mTs = moment(ts, "YYYY-MM-DD HH:mm:ss");

	if (_alarmPanelOpen) {
		$('#alarm-panel-title').text('Active Alarms at  ' + mTs.format('YYYY-MM-DD HH:mm:ss'));
		$('#alarm-history-range').hide();
		// Capture scroll pos and freeze listener BEFORE replacing content
		_alarmScrollPos.top  = $('#alarm-panel-body').scrollTop();
		_alarmScrollPos.left = $('#alarm-panel-body').scrollLeft();
		_alarmScrollFrozen   = true;
	}

	// Compute fetch window start: whichever is earlier — historyStart or 7 days ago.
	var sevenDaysAgo = mTs.clone().subtract(7, 'days');
	var histMoment   = historyStart ? moment(historyStart, "YYYY-MM-DD HH:mm:ss") : null;
	var fetchFrom    = (histMoment && histMoment.isBefore(sevenDaysAgo)) ? histMoment : sevenDaysAgo;
	// Cache key MUST be fixed for the whole history session, not derived from the
	// sliding mTs (which changes every tick). historyStart is the slider's fixed
	// left-edge; use it directly. Fall back to computed fetchFrom only when
	// historyStart is not available (e.g. panel opened via button with no slider active).
	var cacheKey = historyStart || fetchFrom.format("YYYY-MM-DD HH:mm:ss");

	// In history mode the data never changes: if the cache covers this range,
	// just recompute active-at-T locally -- no network call needed.
	if (_alarmHistoryCache !== null && _alarmHistoryCacheKey === cacheKey) {
		_alarmHistoryComputeAndRender(_alarmHistoryCache, mTs);
		return;
	}

	// Cache miss: fetch the FULL range (fetchFrom to now+1h) in one request so
	// every subsequent slider tick is served from cache without another fetch.
	// NOTE: fetchStart uses fetchFrom (7 days ago or historyStart, whichever is earlier),
	// NOT cacheKey — the cache key is just the session identifier, not the fetch window.
	var fetchStart = fetchFrom.format("YYYY-MM-DD HH:mm:ss");
	var fetchEnd   = moment().add(1, 'hour').format("YYYY-MM-DD HH:mm:ss");
	if (_alarmPanelOpen)
		$('#alarm-panel-content').html('<em style="color:#777">Loading&hellip;</em>');
	$.ajax({
		url: "api/alarm/history",
		data: { startTime: fetchStart, endTime: fetchEnd },
		type: 'get',
		success: function(data) {
			var jsonResp;
			try { jsonResp = JSON.parse(data); } catch(e) {
				if (_alarmPanelOpen) $('#alarm-panel-content').html('<em>Parse error</em>');
				return;
			}
			// Filter to servers shown in this graph page, then cache the result
			if (Array.isArray(jsonResp) && _serverList && _serverList.length > 0)
				jsonResp = jsonResp.filter(function(e) { return _serverList.indexOf(e.srvName) >= 0; });
			// alarmAction=REPORT: only recorded (Alarm History, Daily Summary Report), not an active alarm (null = older collector = ALARM)
			if (Array.isArray(jsonResp))
				jsonResp = jsonResp.filter(function(e) { return !e.alarmAction || e.alarmAction === 'ALARM'; });
			_alarmHistoryCache    = Array.isArray(jsonResp) ? jsonResp : [];
			_alarmHistoryCacheKey = cacheKey;
			_alarmHistoryComputeAndRender(_alarmHistoryCache, mTs);
		},
		error: function() {
			if (_alarmPanelOpen) $('#alarm-panel-content').html('<em style="color:red">Failed to load alarm history.</em>');
		}
	});
}

/**
 * Compute which alarms were active at mTs from the (cached) event array,
 * update the badge, and render the panel if open.
 * Called on both cache-hit (sync) and after a fresh network fetch.
 */
function _alarmHistoryComputeAndRender(events, mTs)
{
	var activeAtT = alarmComputeActiveAt(events, mTs);
	var nonMuted  = activeAtT.filter(function(a) { return !a.isMuted; });
	var muted     = activeAtT.filter(function(a) { return  a.isMuted; });
	alarmPanelUpdateBtn(nonMuted.length, muted.length);
	// In history mode: never auto-open/close -- panel stays as the user left it.
	if (_alarmPanelOpen) {
		alarmPanelRenderHistory(activeAtT, mTs);
	}
}

/**
 * From a list of alarm history events, compute which alarms were ACTIVE at moment mTs.
 * An alarm is active at T when createTime <= T and (cancelTime is null/blank or cancelTime > T).
 * Multiple events for the same alarm key are deduplicated — only the latest event before T is kept.
 */
function alarmComputeActiveAt(events, mTs)
{
	if (!Array.isArray(events)) return [];
	var alarmMap = {}; // unique alarm key → latest event

	events.forEach(function(ev) {
		var evTime = ev.eventTime ? moment(ev.eventTime) : null;
		if (evTime && evTime.isAfter(mTs)) return; // skip events after T

		// Logical alarm identity — mirrors AlarmEvent.equals()/hashCode() in AlarmEvent.java.
		// AlarmEvent also includes: category, severity, state — intentionally omitted here
		// because those can change across RAISE/CANCEL cycles for the same logical alarm
		// (e.g. severity can be promoted). extraInfo is included because it distinguishes
		// sub-variants of the same alarmClass (e.g. per-partition alarms).
		var key = [ev.srvName, ev.alarmClass, ev.serviceType, ev.serviceName, ev.serviceInfo, ev.extraInfo || ''].join('|');
		if (!alarmMap[key] || (evTime && evTime.isAfter(moment(alarmMap[key].eventTime)))) {
			alarmMap[key] = ev;
		}
	});

	var active = [];
	Object.keys(alarmMap).forEach(function(key) {
		var ev          = alarmMap[key];
		var createTime  = ev.createTime ? moment(ev.createTime) : null;
		var cancelTime  = ev.cancelTime ? moment(ev.cancelTime) : null;
		var createdBeforeT  = createTime && !createTime.isAfter(mTs);
		var notCancelledAtT = !cancelTime || cancelTime.isAfter(mTs);
		if (createdBeforeT && notCancelledAtT) {
			active.push(ev);
		}
	});

	return active;
}

// alarmPanelRenderActive, alarmPanelApplyFilter, alarmPanelFilterInput,
// alarmPanelShowMutedToggle, alarmPanelRevealMuted — all defined in dbxAlarm.js (shared)

function alarmPanelRenderHistory(jsonResp, mTs)
{
	// Store into the shared data variable so alarmPanelApplyFilter() operates
	// on the history snapshot rather than stale active-alarm data.
	_alarmPanelAllData = Array.isArray(jsonResp) ? jsonResp : [];
	if (_alarmPanelAllData.length === 0) {
		var atStr = mTs ? ' at ' + mTs.format('HH:mm:ss') : '';
		$('#alarm-panel-content').html('<div class="alert alert-success mt-1 mb-0 py-1 px-2" style="font-size:0.9em;">&#10003; No active alarms' + atStr + '.</div>');
		$('#alarm-filter-count').text('0 rows');
		return;
	}
	alarmPanelApplyFilter();
}

function alarmPanelSliderRefresh(ts, historyStart)
{
	alarmPanelLoadHistory(ts, historyStart);
}

// Fetch alarm events covering the full timeline range and render orange tick marks
// on the slider for any timestamp where a RAISE event occurred.
function _fmtDurationMs(ms)
{
	if (ms == null || ms < 0) return '?';
	var s   = Math.floor(ms / 1000);
	var m   = Math.floor(s / 60);  s = s % 60;
	var h   = Math.floor(m / 60);  m = m % 60;
	if (h > 0) return h + 'h ' + m + 'm ' + s + 's';
	if (m > 0) return m + 'm ' + s + 's';
	return s + 's';
}

function renderAlarmTimelineMarkers(oldestTsStr, newestTsStr, momentsArray)
{
	if (!momentsArray || momentsArray.length < 2) return;
	$.ajax({
		url: 'api/alarm/history',
		data: { startTime: oldestTsStr, endTime: newestTsStr },
		type: 'get',
		success: function(data) {
			var alarms;
			try { alarms = JSON.parse(data); } catch(e) { return; }
			if (!Array.isArray(alarms) || alarms.length === 0) return;
			// Filter to servers currently shown in this graph page
			if (_serverList && _serverList.length > 0)
				alarms = alarms.filter(function(a) { return _serverList.indexOf(a.srvName) >= 0; });
			// alarmAction=REPORT: only recorded, no alarm marker on the timeline (null = older collector = ALARM)
			alarms = alarms.filter(function(a) { return !a.alarmAction || a.alarmAction === 'ALARM'; });
			if (alarms.length === 0) return;

			// Match RAISE ↔ CANCEL by alarmId (primary) or the alarm's identity (fallback):
			// srvName + the DbxAlarmActive primary key (class, type, svc, info, extraInfo, severity)
			// The fallback skips CANCELs that have their own RAISE (by alarmId), see _histAlarmMatchEvents() in dbxHistAlarms.js
			var cancelById  = {}, cancelByKey = {}, raiseById = {};
			var alarmKey = function(a) {
				return (a.srvName || '') + '|' + (a.alarmClass || '') + '|' + (a.serviceType || '') + '|' + (a.serviceName || '') + '|' + (a.serviceInfo || '') + '|' + (a.extraInfo || '') + '|' + (a.severity || '');
			};
			alarms.forEach(function(a) {
				var action = (a.action || '').toUpperCase();
				if (action === 'RAISE' && a.alarmId) raiseById[a.alarmId] = true;
				if (action !== 'CANCEL') return;
				if (a.alarmId) cancelById[a.alarmId] = a;
				var k = alarmKey(a);
				if (!cancelByKey[k]) cancelByKey[k] = [];
				cancelByKey[k].push(a);
			});
			alarms.forEach(function(a) {
				if ((a.action || '').toUpperCase() !== 'RAISE') return;
				var raiseMs = moment(a.eventTime).valueOf();
				var best = null, bestDiff = Infinity;
				if (a.alarmId && cancelById[a.alarmId]) {
					var diff = moment(cancelById[a.alarmId].eventTime).valueOf() - raiseMs;
					if (diff >= 0) { best = cancelById[a.alarmId]; bestDiff = diff; }
				}
				if (!best) {
					(cancelByKey[alarmKey(a)] || []).forEach(function(c) {
						if (c.alarmId && raiseById[c.alarmId]) return;
						var diff = moment(c.eventTime).valueOf() - raiseMs;
						if (diff >= 0 && diff < bestDiff) { bestDiff = diff; best = c; }
					});
				}
				a._matchedCancel = best;
				a._durationMs    = best ? bestDiff : null;
				if (best) best._matchedRaise = a;
			});

			var slider = document.getElementById('dbx-history-timeline-slider');
			if (!slider) return;
			var parent = slider.parentNode;
			// Clear any old alarm markers before adding new ones
			var old = parent.getElementsByClassName('dbx-history-alarm-marker');
			while (old[0]) old[0].parentNode.removeChild(old[0]);

			var FMT = 'YYYY-MM-DD HH:mm:ss';
			var lastPos = -999;
			alarms.forEach(function(alarm) {
				var evtTime = alarm.eventTime || alarm.SessionSampleTime;
				if (!evtTime) return;
				var evtMs  = moment(evtTime, ['YYYY-MM-DD HH:mm:ss', moment.ISO_8601]).valueOf();
				var action = (alarm.action || '').toUpperCase();

				// Find the nearest index in momentsArray (same index-space as slider.max)
				var nearestIdx = 0, minDiff = Infinity;
				for (var i = 0; i < momentsArray.length; i++) {
					var diff = Math.abs(momentsArray[i].valueOf() - evtMs);
					if (diff < minDiff) { minDiff = diff; nearestIdx = i; }
				}

				// Compute targetIdx the same way the click handler does, so the blip sits
				// exactly where the slider thumb lands when the user clicks the blip.
				// Slider is 1-indexed: slider.value = targetIdx+1 -> thumb at (targetIdx+1)/max*100
				var targetIdx = nearestIdx;
				if (action === 'RAISE') {
					for (var ri = 0; ri < momentsArray.length; ri++) {
						if (momentsArray[ri].valueOf() >= evtMs) { targetIdx = ri; break; }
					}
				} else if (action === 'CANCEL') {
					for (var ci = momentsArray.length - 1; ci >= 0; ci--) {
						if (momentsArray[ci].valueOf() < evtMs) { targetIdx = ci; break; }
					}
				}
				var pct = ((targetIdx + 1) / slider.max) * 100;
				if (Math.abs(pct - lastPos) < 0.5) return; // deduplicate close markers
				lastPos = pct;

				// Build tooltip
				var tip = (alarm.alarmClass || '') + (alarm.serviceName ? ' / ' + alarm.serviceName : '');
				if (action === 'RAISE') {
					tip += '\nRAISE  @ ' + moment(evtMs).format(FMT);
					if (alarm._matchedCancel) {
						var cancelMs = moment(alarm._matchedCancel.eventTime).valueOf();
						tip += '\nCANCEL @ ' + moment(cancelMs).format(FMT);
						tip += '\nDuration: ' + _fmtDurationMs(alarm._durationMs);
					} else {
						tip += '\n(no CANCEL found in range)';
					}
				} else if (action === 'CANCEL') {
					if (alarm._matchedRaise) {
						tip += '\nRAISE  @ ' + moment(alarm._matchedRaise.eventTime).format(FMT);
						var durMs = evtMs - moment(alarm._matchedRaise.eventTime).valueOf();
						tip += '\nCANCEL @ ' + moment(evtMs).format(FMT);
						tip += '\nDuration: ' + _fmtDurationMs(durMs);
					} else {
						tip += '\nCANCEL @ ' + moment(evtMs).format(FMT);
					}
				} else {
					tip += '\n' + (alarm.action || '') + ' @ ' + moment(evtMs).format(FMT);
				}

				var el = document.createElement('div');
				el.className = 'dbx-history-alarm-marker';
				el.style.left = pct + '%';
				el.style.cursor = 'pointer';
				el.style.backgroundColor = (action === 'CANCEL') ? 'rgba(0,180,0,0.7)' : 'rgba(255,100,0,0.85)';
				el.title = tip;

				// Click: move slider to correct sample for this event type.
				// Slider is 1-indexed (change handler does value-1 to get array index),
				// so we always set slider.value = targetIdx + 1.
				//   RAISE  → first sample ON OR AFTER eventTime (alarm already created)
				//   CANCEL → last sample BEFORE cancelTime (alarm still active)
				(function(evtMsVal, actionStr) {
					el.addEventListener('click', function() {
						var targetIdx = nearestIdx; // fallback
						if (actionStr === 'RAISE') {
							for (var i = 0; i < momentsArray.length; i++) {
								if (momentsArray[i].valueOf() >= evtMsVal) { targetIdx = i; break; }
							}
						} else if (actionStr === 'CANCEL') {
							for (var i = momentsArray.length - 1; i >= 0; i--) {
								if (momentsArray[i].valueOf() < evtMsVal) { targetIdx = i; break; }
							}
						}
						slider.value = targetIdx + 1; // +1: slider is 1-indexed
						slider.dispatchEvent(new Event('change'));
						if (!_alarmPanelOpen) alarmPanelToggle();
					});
				})(evtMs, action);

				parent.appendChild(el);
			});
		},
		error: function() {} // silently ignore
	});
}


function dbxTuneCheckActiveAlarms()
{
	console.log("dbxTuneCheckActiveAlarms()");

	if ( ! _subscribe )
	{
		$("#subscribe-feedback-msg").html("<s>subscribe</s>");
		return;
	}

	$.ajax(
	{
		url: "api/alarm/active",
		type: 'get',
		//async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)
			
		success: function(data, status) 
		{
			// console.log("RECEIVED DATA: "+data);
			var jsonResp = JSON.parse(data);
				
			// update ACTIVE Alarm view (note: there can be several servers)
			var activeAlarmsTopDiv = document.getElementById("active-alarms-top");
			var activeAlarmsDiv    = document.getElementById("active-alarms");
			var activeAlarmsWinDiv = document.getElementById("active-alarms-win");

			var alarmSrvCount = 0;
			var alarmSumCount = 0;

			// reorder: stuff an outer "map", which is the server, and all it's alarms
			var srvAlarmMap = {}; // new object (this will be the Map with <String>, Array<AlarmEntry>)
			for (var i=0; i<jsonResp.length; i++) {
				var srvName = jsonResp[i].srvName;

				// Check if KEY exists, if NOT create an array, where we will "stuff" AlarmEntries
				if ( ! srvAlarmMap.hasOwnProperty(srvName) )
					srvAlarmMap[srvName] = [];

				srvAlarmMap[srvName].push(jsonResp[i]);
			}
			if (_debug > 1)
				console.log("dbxTuneCheckActiveAlarms(): srvAlarmMap:",srvAlarmMap);

			// Loop the alarm MAP
			for (var key in srvAlarmMap) 
			{
				var entry = srvAlarmMap[key];
				
				// re-write the "alarmEntry"... add 'hasExtDesc' and 'hasLastExtDesc'
				entry = reWriteAlarmEntry(entry);

				// var graphServerName = entry.srvName;
				var graphServerName = key;

				alarmSrvCount++;

				if (_serverList.indexOf(graphServerName) == -1)
				{
					if (_debug > 1)
						console.log("dbxTuneCheckActiveAlarms(): SKIPPING... NOT in the server list. graphServerName="+graphServerName+", serverlist:", _serverList);
					continue;
				}
				if (_debug > 1)
					console.log("dbxTuneCheckActiveAlarms(): graphServerName="+graphServerName+", entry:", entry);

				// If any Active alarms create a new SRV-DIV and a table...
				if (typeof graphServerName !== 'undefined')
				{
					let srvDiv = document.getElementById("active-alarms-srv-"+graphServerName);
					if (srvDiv === null)
					{
						srvDiv = document.createElement("div");
						srvDiv.id = "active-alarms-srv-"+graphServerName;

						activeAlarmsWinDiv.appendChild(srvDiv);
					}
					let tab = jsonToTable(entry, false, alarmTrCallback, alarmTdCallback);
					srvDiv.innerHTML = "Active Alarms for server: <b>"+graphServerName+"</b>";
					srvDiv.appendChild(tab);
					srvDiv.appendChild(document.createElement("br"));

					alarmSumCount += entry.length;

					if (_debug > 1)
						console.log("TABLE for srv'"+graphServerName+"': ", tab);
				}
				else // Remove the SRV-DIV if no active alarm
				{
					let srvDiv = document.getElementById("active-alarms-srv-"+graphServerName);
					if (srvDiv !== null)
						activeAlarmsWinDiv.removeChild(srvDiv);
				}
			}

			// should we show the activeAlarmsDiv or not?
			if (_debug > 0)
				console.log("activeAlarmsWinDiv.getElementsByTagName('*').length: "+activeAlarmsWinDiv.getElementsByTagName('*').length+", alarmSumCount="+alarmSumCount);
			
//			if (activeAlarmsWinDiv.getElementsByTagName('*').length > 0)
			if (alarmSumCount > 0)
			{
				activeAlarmsTopDiv.style.visibility = 'visible';
				activeAlarmsDiv.style.visibility = 'visible';
				pageTitleNotification.on("---ALARM---", 1000);
				// Auto Open: open panel when alarms exist
				if ($("#alarm-auto-open-chk").prop('checked') && !_alarmPanelOpen) { alarmPanelToggle(); }
			}
			else
			{
				activeAlarmsTopDiv.style.visibility = 'hidden';
				activeAlarmsDiv.style.visibility = 'hidden';
				pageTitleNotification.off();
				// Auto Open: close panel when no alarms
				if ($("#alarm-auto-open-chk").prop('checked') &&  _alarmPanelOpen) { alarmPanelToggle(); }
			}

			// Set how many ACTIVE ALarms we have...
			document.getElementById('active-alarms-count').innerHTML = alarmSumCount;

			// Update the alarm panel button pills and refresh the panel if open
			var _filteredResp = Array.isArray(jsonResp) ? jsonResp.filter(function(e) { return _serverList.indexOf(e.srvName) >= 0; }) : [];
			var _activeCount  = _filteredResp.filter(function(e) { return !e.isMuted; }).length;
			var _mutedCount   = _filteredResp.filter(function(e) { return  e.isMuted; }).length;
			alarmPanelUpdateBtn(_activeCount, _mutedCount);
			if (_alarmPanelOpen && _alarmPanelTab === 'active')
				alarmPanelRenderActive(_filteredResp, null);
		},
		error: function(xhr, desc, err) 
		{
			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
		}
	}); // end: ajax call
} // end: function

// Add "helper" entries 'hasExtDesc' and 'hasLastExtDesc' in the AlarmEntry...
function reWriteAlarmEntry(inAlarmRows)
{
	//console.log("reWriteAlarmEntry-input", inAlarmRows);
	let outAlarmRows = [];
	
	// Loop the input and add it to the output
	inAlarmRows.forEach(function (row)
	{
		let outRow = {};
		for (let key in row)
		{
			if (row.hasOwnProperty(key))
			{
				if (key === 'reRaiseExtendedDescription')
				{
					// rename 'reRaiseExtendedDescription' column to 'lastExtendedDescription'
					outRow['lastExtendedDescription'] = row[key];
				}
				else
				{
					// Copy key=value into the output object
					outRow[key] = row[key];
				}
			
				// after key 'repeatCnt' add 'hasExtDesc' and 'hasLastExtDesc'
				if (key === 'repeatCnt')
				{
					let hasExtDesc     = row.hasOwnProperty('extendedDescription')        && row['extendedDescription']        !== "";
					let hasLastExtDesc = row.hasOwnProperty('lastExtendedDescription')    && row['lastExtendedDescription']    !== "";
					let hasReRaiseExtD = row.hasOwnProperty('reRaiseExtendedDescription') && row['reRaiseExtendedDescription'] !== "";

					outRow['alarmInfo']      = true;
					outRow['hasExtDesc']     = hasExtDesc;
					outRow['hasLastExtDesc'] = hasLastExtDesc || hasReRaiseExtD;
				}
			}
		}
		outAlarmRows.push(outRow);
	});
	//console.log("reWriteAlarmEntry-output", outAlarmRows);
	return outAlarmRows;
}


/** 
 * Subscribe to graph changes from the server side
 */
function dbxTuneGraphSubscribe() 
{
	const sessionName = getParameter("sessionName");
	const graphList   = getParameter("graphList", "");
//	var   subscribe   = getParameter("subscribe", false);
	// const debug       = getParameter("debug",     0);
	const endTime     = getParameter("endTime",   "");
//	console.log("Passed subscribe="+subscribe);

	var webSocket;

//	if (subscribe === "false")
//		subscribe = false;
//
//	// turn subscribe off if 'endTime' is present
//	if (endTime !== "")
//		subscribe = false;

	if ( ! _subscribe )
	{
		$("#subscribe-feedback-msg").html("<s>subscribe</s>");
		return;
	}

	// data the updates every time we get a new message
	var dbxLastSubscribeTime = moment();

	/** 
	 * Update clock... on when last subscription event was received
	 */
	function startUpdateSubscribeClock()
	{
		updateSubscribeClock();
		setTimeout(startUpdateSubscribeClock, 1000);
	}

	function updateSubscribeClock()
	{
		if (isHistoryViewActive())
		{
			if (webSocket !== undefined)
			{
				webSocket.close();
			}

			$("#subscribe-feedback-msg" ).html("");
			$("#subscribe-feedback-srv" ).html("");

			$("#subscribe-feedback-time").css("color", "");
			$("#subscribe-feedback-time").html("History View");

//			if ($("#subscribe-feedback-time").text() == "> History View <")
//				$("#subscribe-feedback-time").html("History View &nbsp;&nbsp;");
//			else
//				$("#subscribe-feedback-time").text("> History View <");

			// Keep alarm badge + auto-open alive in history mode (WebSocket is closed).
			// Throttle to once every 15 seconds to avoid hammering the server.
			var _now = Date.now();
			if (_now - _lastAlarmRefreshMs > 15000) {
				_lastAlarmRefreshMs = _now;
				if (typeof alarmPanelLiveRefresh === 'function') {
					alarmPanelLiveRefresh(null);
				}
			}

			return;
		}
		
		let ageInSec = Math.floor((moment() - dbxLastSubscribeTime) / 1000);

		$("#subscribe-feedback-msg").css("display", "none");
		$("#subscribe-feedback-time").css("color", "");
//		$("#subscribe-feedback-time").html(", " + ageInSec + " seconds ago.");
		$("#subscribe-feedback-time").html("&nbsp;" + ageInSec + "s");

		if (ageInSec > 120)
		{
			$("#subscribe-feedback-msg").css("display", "block");
			$("#subscribe-feedback-time").css("color", "red");
		}
		if (ageInSec > 300)
		{
			// Reload page if we havn't got any data in 5 minutes
			location.reload();
		}

		let msgText = $("#subscribe-feedback-msg").text();
		if ( ! msgText.startsWith("data") )
			$("#subscribe-feedback-msg").css("display", "block");
		
		
		// TEST: pageTitleNotification
		// if (ageInSec > 10 && ageInSec < 20)
		// 	pageTitleNotification.on("---DUMMY---", 1000);
		// else
		//  	pageTitleNotification.off();
	}

	function subscribeConnectWs() 
	{
		if (isHistoryViewActive())
			return;

		if ( ! _subscribe )
			return;
			
		// open the connection if one does not exist
		if (webSocket !== undefined && webSocket.readyState !== WebSocket.CLOSED) 
		{
			return;
		}

		// Create a websocket
		const protocol = window.location.protocol === 'https:' ? 'wss://' : 'ws://';
		const wsUrl = protocol + location.host + "/api/chart/broadcast-ws?serverList="+_serverList+"&graphList="+encodeURIComponent(graphList);
		console.log("subscribeConnectWs(): url="+wsUrl);
		webSocket = new WebSocket(wsUrl);
		
 
		webSocket.onmessage = function(e) 
		{
			let json;
			try {
				json = JSON.parse(e.data);
			} catch(ex) {
				console.log("Problems parsing message: "+e.data);
				return;
			}

			// "What is the collector doing right now" (a long running sample), handled by dbxRefreshStatus.js
			// This is NOT data, so do not touch 'dbxLastSubscribeTime' (the navbar clock shows seconds since last DATA)
			if (json.type === 'refreshStatus')
			{
				if (typeof GraphBus !== 'undefined')
					GraphBus.emit('ws-refresh-status', json);
				return;
			}

			dbxLastSubscribeTime = moment();
			addData(json);
			addSubscribeFeedback('data', e.data);
		};
 
		webSocket.onopen = function(e) 
		{
			dbxLastSubscribeTime = moment();
			addSubscribeFeedback('ws', 'conn opened');
		};
 
		webSocket.onclose = function(e) 
		{
			addSubscribeFeedback('ws', 'conn closed');
			setTimeout(subscribeConnectWs, 10*1000);
		};

		// Log some extra info on errors
		webSocket.onerror = function (e)
		{
			console.log("WebSocket.onError: code="+e.code+", e="+e, e);
		}
		// webSocket.onerror = function (e) 
		// {
		// 	dbxLastSubscribeTime = moment();
		// 	if      (e.readyState == WebSocket.CONNECTING) { addSubscribeFeedback('ws', 'CONNECTING'); } 
		// 	else if (e.readyState == WebSocket.OPEN)       { addSubscribeFeedback('ws', 'OPEN');       } 
		// 	else if (e.readyState == WebSocket.CLOSING)    { addSubscribeFeedback('ws', 'CLOSING');    } 
		// 	else if (e.readyState == WebSocket.CLOSED)     { addSubscribeFeedback('ws', 'CLOSED');     }
		// };
	}
	

	console.log("dbxTuneGraphSubscribe(): _subscribe="+_subscribe+", expr="+(_subscribe===true));
	$("#subscribe-feedback-time").html("subscribe="+_subscribe);
	if (_subscribe)
	{
		startUpdateSubscribeClock(); // is automatically executed every second

		if (!!window.WebSocket)
		{
			subscribeConnectWs();
		} else {
			alert('The browser does not support WebSocket, dynamic graph updates will not be done.');
		}
	} // end: if subscribe

	/**
	 * 
	 */
	function addSubscribeFeedback(type, message) 
	{
		// var msg = type + ": received at: " + moment().format("HH:mm:ss");
		let msg = type + ": " + moment().format("HH:mm:ss");
		if (type !== "data") {
			msg = msg + " " + message;
		}
		$("#subscribe-feedback-msg").html(msg);
	}

	/**
	 * 
	 */
	function addData(graphJson)
	{
		if (isHistoryViewActive())
		{
			console.log("addData(): SKIPPING this since we are in 'HISTORY' mode.");
			return;
		}

		if (_debug > 0)
			console.log("/api/chart/broadcast: add(): graphJson=", graphJson);

		let graphHead       = graphJson.head;
		let graphServerName = graphHead.serverName;
		let graphCollectors = graphJson.collectors;
		let dbxtuneAppName  = graphHead.appName;

		let appName     = graphHead.appName;

		// Dispatch live data to all module panels via GraphBus
		if (typeof GraphBus !== 'undefined')
			GraphBus.emit('ws-data', { srvName: graphServerName, appName: appName, sampleInterval: graphHead.collectorSampleInterval, head: graphHead });

		// TODO:
		// to let the Browser update it's GUI it would have been nice with a yield() method
		// but we might be able to do something like:
		//  - loop and -> push: "dbxGraph" and "graph" onto a queue/array
		//  - then pass the queue/array to a method, which dequeues the array, calls "dbxGraph.addSubscribeData([graph])", then calls itself via: setTimeout(..., 0)
		// or maybe something like this: http://debuggable.com/posts/run-intense-js-without-freezing-the-browser:480f4dd6-f864-4f72-ae16-41cccbdd56cb
		//-----------------------------------------------------------------------------------
		// Note the below code takes too looooong when we have many graphs... the above "queue"/setTimeout() stuff might be a viable solution.
		for(let gc=0; gc<graphCollectors.length; gc++) 
		{
			let collector = graphCollectors[gc];
//			let cmName    = collector.cmName;

			// console.log("addDate(): collector="+collector, collector);
			for(let g=0; g<collector.graphs.length; g++) 
			{
				const graph = collector.graphs[g];

				// console.log("addDate(): graph="+graph, graph);
				const cmName          = graph.cmName;
				const graphName       = graph.graphName;

				for(let i=0; i<_graphMap.length; i++)
				{
					const dbxGraph = _graphMap[i];

					if (dbxGraph.getServerName() === graphServerName && dbxGraph.getCmName() === cmName && dbxGraph.getGraphName() === graphName)
					{
					//	setTimeout(function() { 
							if (_debug > 0)
								console.log("ADD: subscribe-graph-data for srvName="+graphServerName+", cmName="+cmName+", graphName="+graphName+": ", graph);
							dbxGraph.addSubscribeData( [ graph ] );  // as a array with 1 entry
					//	}, i+1);
					}
				}
			}
		}

		// update ACTIVE Alarm view (note: there can be several servers)
		var activeAlarmsDiv    = document.getElementById("active-alarms");
		var activeAlarmsWinDiv = document.getElementById("active-alarms-win");

		// If any Active alarms create a new SRV-DIV and a table...
		if (typeof graphJson.activeAlarms !== 'undefined')
		{
//			var entry = srvAlarmMap[key];
			var entry = graphJson.activeAlarms
			
			// re-write the "alarmEntry"... add 'hasExtDesc' and 'hasLastExtDesc'
			entry = reWriteAlarmEntry(entry);

			
			let srvDiv = document.getElementById("active-alarms-srv-"+graphServerName);
			if (srvDiv === null)
			{
				srvDiv = document.createElement("div");
				srvDiv.id = "active-alarms-srv-"+graphServerName;

				activeAlarmsWinDiv.appendChild(srvDiv);
			}
			let tab = jsonToTable(entry, false, alarmTrCallback, alarmTdCallback);
			srvDiv.innerHTML = "Active Alarms for server: <b>"+graphServerName+"</b>";
			srvDiv.appendChild(tab);
			srvDiv.appendChild(document.createElement("br"));

			if (_debug > 0)
				console.log("TABLE for srv'"+graphServerName+"': ", tab);
		}
		else // Remove the SRV-DIV if no active alarm
		{
			let srvDiv = document.getElementById("active-alarms-srv-"+graphServerName);
			if (srvDiv !== null)
				activeAlarmsWinDiv.removeChild(srvDiv);
		}
		// should we show the activeAlarmsDiv or not?
		if (_debug > 0)
			console.log("activeAlarmsWinDiv.getElementsByTagName('*').length: "+activeAlarmsWinDiv.getElementsByTagName('*').length);

		if (activeAlarmsWinDiv.getElementsByTagName('*').length > 0)
		{
			activeAlarmsDiv.style.visibility = 'visible';
			pageTitleNotification.on("---ALARM---", 1000);
		}
		else
		{
			activeAlarmsDiv.style.visibility = 'hidden';
			pageTitleNotification.off();
		}


		// Track last live sample timestamp — used for showplan table info context
		// sessionSampleTime is a java Timestamp.toString(): "yyyy-MM-dd HH:mm:ss.SSS" (the replace('T') also handles ISO-8601)
		if (graphHead.sessionSampleTime) {
			_lastLiveSampleTs = graphHead.sessionSampleTime.replace('T', ' ').replace(/\.\d+$/, '').substring(0, 19);
		}

		// Update fisrt/last timestamp in the navbar
		updateNavbarInfo();

		// Show LAST Received "Server name" in navbar, and after X seconds fade out 
		$("#subscribe-feedback-srv").css("display", "block");
		$("#subscribe-feedback-srv").html("<i class='fa fa-mail-forward'></i> " + graphServerName + " <i class='fa fa-line-chart'></i> "); // fa fa-mail-forward SRVNAME -> 
		updateSubscribeClock();

		// Cancel previous timer
		if (_showSrvTimer !== null)
			clearTimeout(_showSrvTimer);

		// Kick off a new timer
		_showSrvTimer = setTimeout(function() {
			$('#subscribe-feedback-srv').fadeToggle(1000);
			_showSrvTimer = null;
		}, 4000); // hide after 4s

		// NOTE: Counter Details live refresh is done via GraphBus 'ws-data' -> cmDetailLiveRefresh() (dbxGraphBus.js)
		//       DBMS Config has no live data reload (see dbxGraphBus.js)
	} // end: addData()
} // end: function


	function escapeXml(unsafe) 
	{
		return unsafe.replace(/[<>&'"]/g, function (c) 
		{
			switch (c) {
				case '<': return '&lt;';
				case '>': return '&gt;';
				case '&': return '&amp;';
				case '\'': return '&apos;';
				case '"': return '&quot;';
			}
		});
	}
	/**
	 * INTERNAL: createToolTipDiv()
	 */
	function createActiveStatementToolTipDiv(data, sqlDialect)
	{
			if (_debug > 1)
				console.log("createActiveStatementToolTipDiv():: sqlDialect=|" + sqlDialect + "|");

		//const TT_PREFIX  = "<div title='Click for Detailes' data-bs-toggle='modal' data-bs-target='#dbx-view-sqltext-dialog' data-objectname='' data-tooltip='";
		//const TT_POSTFIX = "'>&nbsp;</div>";
		
		//const ttData = stripHtml(rowData.DbccSqlText);
		//td.innerHTML = TT_PREFIX + ttData + TT_POSTFIX;

		var doStrip = true;
		if (typeof data === 'string' || data instanceof String)
		{
			if (data.startsWith("<?xml") || data.startsWith("<ShowPlanXML "))
				doStrip = false;
		}
//		if (data.star)
		
		// Mabe check if data is XML or similar, then do NOT strip...
		const dataVal = doStrip ? stripHtml(data) : data;
//		const dataVal = data;

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open Text Dialog... \n-------------------------------\n" + dataVal);
		div.setAttribute("data-bs-toggle"     , 'modal');
		div.setAttribute("data-bs-target"     , '#dbx-view-sqltext-dialog');
		div.setAttribute("data-objectname" , '');
		div.setAttribute("data-tooltip"    , dataVal);
		div.setAttribute("data-sqldialect" , sqlDialect);
	
		return div;
	}
	function createLockTableToolTipDiv(data, label)
	{
		const dataVal  = data;
		const labelVal = label;

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open Text Dialog... \n-------------------------------\n" + htmlTableToAscii(dataVal));
		div.setAttribute("data-bs-toggle"     , 'modal');
		div.setAttribute("data-bs-target"     , '#dbx-view-lockTable-dialog');
		div.setAttribute("data-objectname" , labelVal);
		div.setAttribute("data-tooltip"    , dataVal);
	
		return div;
	}
	function createSqlServerQueryPlanToolTipDiv(data, rowData, srvName)
	{
		// FIXME: create a modal-div that can show a SQL Server Showplan (using https://github.com/JustinPealing/html-query-plan)
		//return createActiveStatementToolTipDiv(data);

		const dataVal      = data;
		const lastKnownSql = rowData.hasOwnProperty('lastKnownSql') ? rowData.lastKnownSql : "";
		const srv          = srvName || (_serverList.length ? _serverList[0] : '');
		const dbname       = rowData.hasOwnProperty('database_name') ? (rowData.database_name || '') : '';

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open Text Dialog... \n-------------------------------\n" + dataVal);
		div.setAttribute("data-bs-toggle"     , 'modal');
		div.setAttribute("data-bs-target"     , '#dbx-view-ssShowplan-dialog');
		div.setAttribute("data-objectname" , '');
		div.setAttribute("data-tooltip"    , dataVal);
		div.setAttribute("data-sqltext"    , lastKnownSql);
		div.setAttribute("data-srv"        , srv);
		div.setAttribute("data-dbname"     , dbname);
		div.setAttribute("data-ts"         , (isHistoryViewActive() ? _historySampleTs : _lastLiveSampleTs) || '');

		return div;
	}
	function createAseQueryPlanToolTipDiv(data, rowData, srvName, isXml)
	{
		// creates a div that will open the rich ASE Showplan dialog (dbxShowplan.js, #dbx-view-aseShowplan-dialog) -
		// same trigger pattern as createSqlServerQueryPlanToolTipDiv() above (data-bs-toggle="modal", read by
		// dbxShowplan.js's show.bs.modal handler via $(e.relatedTarget).data()).

		const dataVal = data;
		const sqlText = _activeStmtFirstNonEmpty(rowData, ACTIVE_STMT_SQL_KEYS.AseTune) || '';
		const srv     = srvName || (_serverList.length ? _serverList[0] : '');
		const dbname  = rowData.hasOwnProperty('dbname') ? (rowData.dbname || '') : '';

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open Text Dialog... \n-------------------------------\n" + dataVal);
		div.setAttribute("data-bs-toggle"     , 'modal');
		div.setAttribute("data-bs-target"     , '#dbx-view-aseShowplan-dialog');
		div.setAttribute("data-objectname" , '');
		div.setAttribute("data-plan"       , dataVal);
		div.setAttribute("data-planisxml"  , isXml ? 'true' : 'false');
		div.setAttribute("data-sqltext"    , sqlText);
		div.setAttribute("data-srv"        , srv);
		div.setAttribute("data-dbname"     , dbname);

		return div;
	}
	function createOracleQueryPlanToolTipDiv(data, rowData, srvName, what)
	{
		// creates a div that will open the Oracle Execution Plan dialog (dbxShowplan.js, #dbx-view-oraShowplan-dialog) -
		// same trigger pattern as createAseQueryPlanToolTipDiv() above. The plan is the text of DBMS_XPLAN.DISPLAY_CURSOR,
		// or a SQL Monitor report (column 'SqlMonitorReport', which is only filled in when the Tuning Pack is licensed): the dialog draws both.

		const dataVal = data;
		const sqlText = rowData.hasOwnProperty('SqlText') ? (rowData.SqlText || '') : '';
		const srv     = srvName || (_serverList.length ? _serverList[0] : '');
		const dbname  = rowData.hasOwnProperty('CON_NAME') ? (rowData.CON_NAME || '') : '';   // the container (PDB), empty when it is not a Container Database

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open the " + (what || "Execution Plan") + "... \n-------------------------------\n" + dataVal);
		div.setAttribute("data-bs-toggle"     , 'modal');
		div.setAttribute("data-bs-target"     , '#dbx-view-oraShowplan-dialog');
		div.setAttribute("data-objectname" , rowData.EffectiveSqlId ? ('SQL_ID ' + rowData.EffectiveSqlId) : '');
		div.setAttribute("data-plan"       , dataVal);
		div.setAttribute("data-sqltext"    , sqlText);
		div.setAttribute("data-srv"        , srv);
		div.setAttribute("data-dbname"     , dbname);

		return div;
	}
	function createMySqlQueryPlanToolTipDiv(data, rowData, srvName)
	{
		// creates a div that will open the plan dialog (dbxShowplan.js, #dbx-view-oraShowplan-dialog: it draws MySQL's plans too, with dbxShowplanMySql.js).
		// The plan is the JSON of EXPLAIN FORMAT=JSON FOR CONNECTION. 'dbname' is the schema: a table without a schema in the statement is there

		const dataVal = data;
		const sqlText = rowData.hasOwnProperty('SqlText') ? (rowData.SqlText || '') : '';
		const srv     = srvName || (_serverList.length ? _serverList[0] : '');
		const dbname  = rowData.hasOwnProperty('CurrentSchema') ? (rowData.CurrentSchema || '') : '';

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open the Execution Plan... \n-------------------------------\n" + dataVal);
		div.setAttribute("data-bs-toggle"  , 'modal');
		div.setAttribute("data-bs-target"  , '#dbx-view-oraShowplan-dialog');
		div.setAttribute("data-objectname" , rowData.Pid ? ('Pid ' + rowData.Pid) : '');
		div.setAttribute("data-plan"       , dataVal);
		div.setAttribute("data-sqltext"    , sqlText);
		div.setAttribute("data-srv"        , srv);
		div.setAttribute("data-dbname"     , dbname);
		div.setAttribute("data-dbvendor"   , 'MySQL');

		return div;
	}
	function createDb2QueryPlanToolTipDiv(data, rowData, srvName)
	{
		// creates a div that will open the plan dialog (dbxShowplan.js, #dbx-view-oraShowplan-dialog: it draws Db2's plans too, with dbxShowplanDb2.js).
		// The plan is the JSON of the explain tables (Db2ExplainUtils). No 'dbname': a table without a schema in the statement is looked for in all schemas
		const dataVal = data;
		const sqlText = rowData.hasOwnProperty('SQL_TEXT') ? (rowData.SQL_TEXT || '') : '';
		const srv     = srvName || (_serverList.length ? _serverList[0] : '');

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open the Execution Plan... \n-------------------------------\n" + dataVal);
		div.setAttribute("data-bs-toggle"  , 'modal');
		div.setAttribute("data-bs-target"  , '#dbx-view-oraShowplan-dialog');
		div.setAttribute("data-objectname" , rowData.APPLICATION_HANDLE ? ('Application ' + rowData.APPLICATION_HANDLE) : '');
		div.setAttribute("data-plan"       , dataVal);
		div.setAttribute("data-sqltext"    , sqlText);
		div.setAttribute("data-srv"        , srv);
		div.setAttribute("data-dbname"     , '');
		div.setAttribute("data-dbvendor"   , 'DB2/');

		return div;
	}
	function createPostgresQueryPlanToolTipDiv(data, rowData, srvName)
	{
		// creates a div that will open the unified Postgres Showplan dialog (dbxShowplan.js, #dbx-view-pgShowplan-dialog)
		// with native DbxTune viewer + "Use PEV2" toggle, Plan Analysis, Table Information, and LLM Advice.
		const dataVal = data;
		const row     = rowData || {};
		const sqlText = _activeStmtFirstNonEmpty(row, ACTIVE_STMT_SQL_KEYS.PostgresTune) || '';
		const srv     = srvName || (_serverList.length ? _serverList[0] : '');
		const dbname  = row.hasOwnProperty('datname') ? (row.datname || '')
		              : row.hasOwnProperty('dbname')  ? (row.dbname  || '') : '';
		const objName = row.query_id ? String(row.query_id) : (row.pid ? ('PID ' + row.pid) : '');

		const div = document.createElement("div");
		div.innerHTML = "&nbsp;";
		div.setAttribute("title"           , "Click to Open PostgreSQL Execution Plan... \n-------------------------------\n" + dataVal);
		div.setAttribute("data-bs-toggle"  , 'modal');
		div.setAttribute("data-bs-target"  , '#dbx-view-pgShowplan-dialog');
		div.setAttribute("data-objectname" , objName);
		div.setAttribute("data-tooltip"    , dataVal);
		div.setAttribute("data-plan"       , dataVal);
		div.setAttribute("data-sqltext"    , sqlText);
		div.setAttribute("data-srv"        , srv);
		div.setAttribute("data-dbname"     , dbname);
		div.setAttribute("data-ts"         , (isHistoryViewActive() ? _historySampleTs : _lastLiveSampleTs) || '');

		return div;
	}
	 
	 
	/**
	 * Show a click-to-detail modal for an Active Statements row.
	 * Renders all non-empty fields as a 2-column table, client-side — no API call needed.
	 * Reuses #dbx-view-alarmView-dialog (same modal, different content).
	 */
	// Candidate row-key names holding SQL text / execution plan, per DbxTune collector appName,
	// in priority order (first present-and-non-empty key wins). Column names differ per collector.
	var ACTIVE_STMT_SQL_KEYS = {
		AseTune:      ['MonSqlText', 'DbccSqlText', 'LastKnownSqlText'],
		SqlServerTune:['lastKnownSql', 'LastBufferSqlText'],
		PostgresTune: ['last_known_sql_statement'],
		OracleTune:   ['SqlText'],
		MySqlTune:    ['SqlText', 'TxnSqlText'],   // (TxnSqlText: the statements of the open transaction, for a blocker that waits for its client = no SqlText)
		Db2Tune:      ['SQL_TEXT']
	};
	var ACTIVE_STMT_PLAN_KEYS = {
		AseTune:      ['ShowPlanText', 'CachedPlanInXml'],
		SqlServerTune:[],
		PostgresTune: ['query_plan'],
		OracleTune:   ['ExecPlan'],
		MySqlTune:    ['ExecPlan'],   // (only there when the collector's login has ALL global privileges: EXPLAIN FOR CONNECTION needs it)
		Db2Tune:      ['EXEC_PLAN']
	};
	var ACTIVE_STMT_DB_VENDOR = {
		AseTune:       'Adaptive Server Enterprise',
		SqlServerTune: 'Microsoft SQL Server',
		PostgresTune:  'PostgreSQL',
		OracleTune:    'Oracle',  // (for Oracle dbxLlmAdvice.js looks up the tables of the SQL text also without a 'dbname': it has no database name to give)
		MySqlTune:     'MySQL',
		Db2Tune:       'DB2/'     // DbUtils.DB_PROD_NAME_DB2_LUW (the product name is 'DB2/' + the platform). No 'dbname': a table without a schema is looked for in all schemas
	};

	function _activeStmtFirstNonEmpty(row, keys)
	{
		for (var i = 0; i < (keys || []).length; i++)
		{
			if (row.hasOwnProperty(keys[i]) && row[keys[i]]) return row[keys[i]];
		}
		return null;
	}

	function activeStmtDetailShowModal(row, metaDataArr, stripHtml, appName, srvName)
	{
		var $modal = $('#dbx-view-alarmView-dialog');
		if ($modal.length === 0) return;

		var topZ = (window._dbxTopZ || 910) + 200;
		$modal.css('z-index', topZ);
		setTimeout(function() { $('.modal-backdrop').css('z-index', topZ - 1); }, 30);
		_dbxModalApplyDark($modal);

		$('#dbx-view-alarmView-label').text('Statement Detail');
		$('#dbx-view-alarmView-objectName').text('');

		// Build meta lookup for label/description overrides
		var metaMap = {};
		if (Array.isArray(metaDataArr))
			metaDataArr.forEach(function(m) { if (m && m.columnName) metaMap[m.columnName] = m; });

		var html = '<table class="table table-sm table-bordered" style="font-size:0.85em;word-break:break-word;">';
		html += '<thead class="table-light"><tr><th style="white-space:nowrap">Field</th><th>Value</th></tr></thead><tbody>';

		Object.keys(row).forEach(function(key) {
			var val = row[key];
			if (val === null || val === undefined || val === '') return; // skip empty

			var displayVal;
			if (typeof val === 'boolean') {
				displayVal = val
					? '<i class="fa fa-check-square-o text-success"></i>'
					: '<i class="fa fa-square-o text-muted"></i>';
			} else if (typeof val === 'string') {
				if (stripHtml) {
					var safe = val.replace(/<[^>]+>/g, '');
					displayVal = '<pre style="white-space:pre-wrap;margin:0;font-size:0.9em;">'
						+ $('<span>').text(safe).html() + '</pre>';
				} else if (looksLikeHtml(val)) {
					displayVal = '<div style="overflow:auto;">' + val + '</div>';
				} else {
					displayVal = '<pre style="white-space:pre-wrap;margin:0;font-size:0.9em;">'
						+ $('<span>').text(val).html() + '</pre>';
				}
			} else {
				displayVal = String(val);
			}

			var label = (metaMap[key] && metaMap[key].label) ? metaMap[key].label : key;
			html += '<tr><td style="white-space:nowrap;font-weight:bold;">' + label
				+ '</td><td>' + displayVal + '</td></tr>';
		});

		html += '</tbody></table>';

		// "Get LLM Optimization Advice" - only when this row actually has SQL text for this appName.
		// No DDL/index/stats context is looked up here (this dialog doesn't have a server connection
		// or DDL Storage proxy in scope) - the LLM still gets useful value from SQL + plan alone.
		var llmSql  = _activeStmtFirstNonEmpty(row, ACTIVE_STMT_SQL_KEYS[appName]);
		var llmPlan = _activeStmtFirstNonEmpty(row, ACTIVE_STMT_PLAN_KEYS[appName]);

		$('#dbx-view-alarmView-content').html(html);

		// Feature-toggle gated (DbxCentral.llm.enabled) - appended after the fact so a disabled
		// feature never shows the button at all, rather than one that would error out on click.
		if (llmSql && typeof dbxLlmAdvice !== 'undefined')
		{
			dbxLlmAdvice.isEnabled().then(function(enabled) {
				if (!enabled) return;

				$('#dbx-view-alarmView-content').append(
					'<div class="mt-2"><button type="button" class="btn btn-sm btn-outline-primary" id="dbx-view-alarmView-llm-advice-btn">'
					+ 'Get LLM Optimization Advice</button></div>');

				var adviceBtn = document.getElementById('dbx-view-alarmView-llm-advice-btn');
				if (adviceBtn)
				{
					adviceBtn.onclick = function() {
						// 'srv' lets dbxLlmAdvice resolve the DBMS version from the Collector (no 'dbname', so no DDL lookup: except for Oracle, which needs none)
						dbxLlmAdvice.open({ sql: llmSql, plan: llmPlan, dbVendor: ACTIVE_STMT_DB_VENDOR[appName], srv: srvName, origin: 'Active Statements' });
					};
				}
			});
		}

		$modal.modal('show');
	}

	/**
	 * INTERNAL: buildActiveStatementDiv
	 */
	function buildActiveStatementDiv(appName, srvName, counters, collectorProblem)
	{
		// No sample data at all for this server (either the collector has never produced a
		// valid CmActiveStatements row, or this is a synthetic problem-only entry) -- if we
		// also know *why* (collectorProblem), just show that instead of an empty/broken table.
		var hasCounterData = counters && Array.isArray(counters.rateCounters);
		if (collectorProblem && ! hasCounterData)
		{
			var problemOnlyDiv = _asBuildSrvDiv(appName, srvName, 0, null);
			problemOnlyDiv.appendChild(_asBuildCollectorProblemBanner(srvName, collectorProblem));

			return problemOnlyDiv;
		}

		// Get what Type we want to view: ABS, DIFF or RATE
		var counterData = counters.rateCounters;
		var selectedCounterType = document.querySelector('input[name="active-statements-counter-type"]:checked').value;
//console.log('buildActiveStatementDiv(): selectedCounterType: ' + selectedCounterType);
		if      (selectedCounterType === 'abs' ) counterData = counters.absCounters;
		else if (selectedCounterType === 'diff') counterData = counters.diffCounters;
		else if (selectedCounterType === 'rate') counterData = counters.rateCounters;
		else console.log('buildActiveStatementDiv(): Unknown selectedCounterType: ' + selectedCounterType);
		
		// Set MetaData
		var metaDataArr = counters.metaData;

		console.log("DEBUG: buildActiveStatementDiv() appName='"+appName+"', srvName='"+srvName+"', counterData.length="+counterData.length);

		// Create a CALLBACK function to set TD/CELL Colors & formatted values
		var tdCallback = function(td, metaData, cellContent, rowData)
		{
			// Truncate long string cells up-front — full content accessible via row-click modal
			// Cells holding HTML (for example ASE MonSqlText: "<html><pre>...</pre></html>") are shown as plain text on ONE line,
			// otherwise the <pre> (monospace + margin) makes the row taller than the others.
			var AS_TRUNC = 120;
			if (typeof cellContent === 'string' && (cellContent.length > AS_TRUNC || /<[a-z!\/][^>]*>/i.test(cellContent)))
			{
				var plain = stripHtml(cellContent).replace(/\s+/g, ' ').trim();
				td.textContent = plain.length > AS_TRUNC ? plain.substring(0, AS_TRUNC) + '\u2026' : plain;
				td.title = plain.substring(0, 300);
			}

			if (isNaN(cellContent)) // Typically STRING
			{
				// Set to ABS
				td.className = "active-statement-cell-abs";
				
				// Highlight some columns (for some DbxTune collectors)
				if (metaData !== undefined && metaData.hasOwnProperty('columnName'))
				{
					if ("SqlServerTune" === appName)
					{
						if (metaData.columnName === "exec_status")
						{
							if (cellContent.startsWith("runn")) // "running" or "runnable"
								td.style.backgroundColor = "green";

							if (cellContent.startsWith("runnable")) // "running" or "runnable"
								td.style.backgroundColor = "lightgreen";
						}
					}
				}
			}
			else if (typeof(cellContent) === typeof(true)) // BOOLEAN ... isNaN(true) is FALSE
			{
				// Translate booleans into checkboxes... true=[x], false=[ ]
//				if (false === cellContent) td.innerHTML = "&#x2610;";
//				if (true  === cellContent) td.innerHTML = "&#x2611;";

				if (false === cellContent) { td.innerHTML = ""; td.className = "image-unchecked"; }
				if (true  === cellContent) { td.innerHTML = ""; td.className = "image-checked"; }

			}
			else // I guss this must be a NUMBER
			{
				// check if this is a DIFF/RATE or PCT column
				if (metaData !== undefined && metaData.hasOwnProperty('isDiffColumn') && metaData.isDiffColumn === true) 
				{
					if (selectedCounterType === 'abs') 
					{
						if (cellContent !== null)
							td.innerHTML = cellContent.toLocaleString(undefined);
						td.className = "active-statement-cell-abs";
					}

					if (selectedCounterType === 'diff') 
					{
						if (cellContent !== null)
							td.innerHTML = cellContent.toLocaleString(undefined);
						td.className = "active-statement-cell-diff";

						if (cellContent != 0)
							td.style.fontWeight = "bold";
					}

					if (selectedCounterType === 'rate') 
					{
						if (cellContent !== null)
							td.innerHTML = cellContent.toLocaleString(undefined, {minimumFractionDigits: 1, maximumFractionDigits: 1});
						td.className = "active-statement-cell-rate";

						if (cellContent != 0)
							td.style.fontWeight = "bold";
					}
				}
				else if (metaData !== undefined && metaData.hasOwnProperty('isPctColumn') && metaData.isPctColumn === true) 
				{
					if (cellContent !== null)
						td.innerHTML = cellContent.toLocaleString(undefined);
					td.className = "active-statement-cell-pct";

					if (cellContent != 0)
						td.style.fontWeight = "bold";
				}
				else 
				{
					if (cellContent !== null)
						td.innerHTML = cellContent.toLocaleString(undefined);
					td.className = "active-statement-cell-abs";
				}

				// Highlight some columns (for some DbxTune collectors)
				if (metaData !== undefined && metaData.hasOwnProperty('columnName'))
				{
					if ("SqlServerTune" === appName)
					{
						if (metaData.columnName === "dop")
						{
							if (cellContent > 1)
								td.style.backgroundColor = "green";
						}
					}
				}
			}
			
			// Possibly fill in Tooltop for SQL Text etc
			if (metaData !== undefined && metaData.hasOwnProperty('columnName'))
			{
				if ("AseTune" === appName)
				{
					if (metaData.columnName === "HasMonSqlText"       && rowData.hasOwnProperty('MonSqlText')       && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.MonSqlText,      'tsql') ); }
					if (metaData.columnName === "HasDbccSqlText"      && rowData.hasOwnProperty('DbccSqlText')      && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.DbccSqlText,     'tsql') ); }
					if (metaData.columnName === "HasProcCallStack"    && rowData.hasOwnProperty('ProcCallStack')    && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.ProcCallStack,   'text') ); }
					if (metaData.columnName === "HasShowPlan"         && rowData.hasOwnProperty('ShowPlanText')     && cellContent === true) { td.appendChild( createAseQueryPlanToolTipDiv(rowData.ShowPlanText,    rowData, srvName, false) ); }
					if (metaData.columnName === "HasStackTrace"       && rowData.hasOwnProperty('DbccStacktrace')   && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.DbccStacktrace,  'text') ); }
					if (metaData.columnName === "HasCachedPlanInXml"  && rowData.hasOwnProperty('CachedPlanInXml')  && cellContent === true) { td.appendChild( createAseQueryPlanToolTipDiv(rowData.CachedPlanInXml, rowData, srvName, true ) ); }
					if (metaData.columnName === "HasSpidLocks"        && rowData.hasOwnProperty('SpidLocks')        && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.SpidLocks,       'Lock Table'       ) ); }
					if (metaData.columnName === "HasBlockedSpidsInfo" && rowData.hasOwnProperty('BlockedSpidsInfo') && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.BlockedSpidsInfo,'Blocked SPID Info') ); }
					if (metaData.columnName === "HasLastKnownSqlText" && rowData.hasOwnProperty('LastKnownSqlText') && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.LastKnownSqlText,'tsql'             ) ); }
				}
				else if ("SqlServerTune" === appName && metaData !== undefined && metaData.hasOwnProperty('columnName'))
				{
					if (metaData.columnName === "HasBufferSqlText"    && rowData.hasOwnProperty('LastBufferSqlText') && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(   rowData.LastBufferSqlText, 'tsql') ); }
					if (metaData.columnName === "HasSqlText"          && rowData.hasOwnProperty('lastKnownSql')      && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(   rowData.lastKnownSql     , 'tsql') ); }
					if (metaData.columnName === "HasQueryplan"        && rowData.hasOwnProperty('query_plan')        && cellContent === true) { td.appendChild( createSqlServerQueryPlanToolTipDiv(rowData.query_plan       , rowData, srvName) ); }
					if (metaData.columnName === "HasLiveQueryplan"    && rowData.hasOwnProperty('LiveQueryPlan')     && cellContent === true) { td.appendChild( createSqlServerQueryPlanToolTipDiv(rowData.LiveQueryPlan    , rowData, srvName) ); }
					if (metaData.columnName === "HasSpidLocks"        && rowData.hasOwnProperty('SpidLocks')         && cellContent === true) { td.appendChild( createLockTableToolTipDiv(         rowData.SpidLocks       ,'Lock Table'       ) ); }
					if (metaData.columnName === "HasBlockedSpidsInfo" && rowData.hasOwnProperty('BlockedSpidsInfo')  && cellContent === true) { td.appendChild( createLockTableToolTipDiv(         rowData.BlockedSpidsInfo,'Blocked SPID Info') ); }
					if (metaData.columnName === "HasSpidWaitInfo"     && rowData.hasOwnProperty('SpidWaitInfo')      && cellContent === true) { td.appendChild( createLockTableToolTipDiv(         rowData.SpidWaitInfo    ,'SPID Wait Info'   ) ); }
					if (metaData.columnName === "HasRtOperators"      && rowData.hasOwnProperty('RtOperators')       && cellContent === true) { td.appendChild( createLockTableToolTipDiv(         rowData.RtOperators     ,'Runtime Operator Info') ); }
				}
				else if ("PostgresTune" === appName && metaData !== undefined && metaData.hasOwnProperty('columnName'))
				{
					if (metaData.columnName === "has_sql_text"          && rowData.hasOwnProperty('last_known_sql_statement') && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.last_known_sql_statement, 'postgresql') ); }
					if (metaData.columnName === "has_query_plan"        && rowData.hasOwnProperty('query_plan')               && cellContent === true) { td.appendChild( createPostgresQueryPlanToolTipDiv(rowData.query_plan, rowData, srvName) ); }
					if (metaData.columnName === "has_pid_lock_info"     && rowData.hasOwnProperty('pid_lock_info')            && cellContent === true) { td.appendChild( createLockTableToolTipDiv(rowData.pid_lock_info, 'PID Lock Info') ); }
					if (metaData.columnName === "has_blocked_pids_info"                                                       && cellContent === true) { td.appendChild( createLockTableToolTipDiv(rowData.pid_lock_info, 'PID Lock Info') ); }
				}
				else if ("OracleTune" === appName && metaData !== undefined && metaData.hasOwnProperty('columnName'))
				{
					// The tooltip goes on the CHECKBOX columns (as for the other collectors). On the text columns it made the row one line higher.
					if (metaData.columnName === "HasSqlText"          && rowData.hasOwnProperty('SqlText')          && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.SqlText          , 'plsql') ); }
					if (metaData.columnName === "HasExecPlan"         && rowData.hasOwnProperty('ExecPlan')         && cellContent === true) { td.appendChild( createOracleQueryPlanToolTipDiv(rowData.ExecPlan         , rowData, srvName) ); }
					if (metaData.columnName === "HasSqlMonitorReport" && rowData.hasOwnProperty('SqlMonitorReport') && cellContent === true) { td.appendChild( createOracleQueryPlanToolTipDiv(rowData.SqlMonitorReport , rowData, srvName, 'SQL Monitor Report') ); }
					if (metaData.columnName === "HasSidLocks"         && rowData.hasOwnProperty('SidLocks')         && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.SidLocks         , 'Lock Table'      ) ); }
					if (metaData.columnName === "HasBlockedSidsInfo"  && rowData.hasOwnProperty('BlockedSidsInfo')  && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.BlockedSidsInfo  , 'Blocked SID Info') ); }
					if (metaData.columnName === "HasSidWaitInfo"      && rowData.hasOwnProperty('SidWaitInfo')      && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.SidWaitInfo      , 'SID Wait Info'   ) ); }
				}
				else if ("MySqlTune" === appName && metaData !== undefined && metaData.hasOwnProperty('columnName'))
				{
					// The tooltip goes on the CHECKBOX columns (as for the other collectors). The plan is the JSON of EXPLAIN FORMAT=JSON FOR CONNECTION (drawn by the plan dialog)
					if (metaData.columnName === "HasSqlText"          && rowData.hasOwnProperty('SqlText')          && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.SqlText          , 'mysql') ); }
					if (metaData.columnName === "HasTxnSqlText"       && rowData.hasOwnProperty('TxnSqlText')       && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.TxnSqlText       , 'mysql') ); }
					if (metaData.columnName === "HasExecPlan"         && rowData.hasOwnProperty('ExecPlan')         && cellContent === true) { td.appendChild( createMySqlQueryPlanToolTipDiv( rowData.ExecPlan         , rowData, srvName) ); }
					if (metaData.columnName === "HasPidLocks"         && rowData.hasOwnProperty('PidLocks')         && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.PidLocks         , 'Lock Table'      ) ); }
					if (metaData.columnName === "HasBlockedPidsInfo"  && rowData.hasOwnProperty('BlockedPidsInfo')  && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.BlockedPidsInfo  , 'Blocked Pid Info') ); }
				}
				else if ("Db2Tune" === appName && metaData !== undefined && metaData.hasOwnProperty('columnName'))
				{
					// The tooltip goes on the CHECKBOX columns (as for the other collectors). EXEC_PLAN is JSON (from the explain tables), drawn by the plan dialog
					if (metaData.columnName === "HAS_SQL_TEXT"        && rowData.hasOwnProperty('SQL_TEXT')           && cellContent === true) { td.appendChild( createActiveStatementToolTipDiv(rowData.SQL_TEXT          , 'sql' ) ); }
					if (metaData.columnName === "HAS_EXEC_PLAN"       && rowData.hasOwnProperty('EXEC_PLAN')          && cellContent === true) { td.appendChild( createDb2QueryPlanToolTipDiv(   rowData.EXEC_PLAN         , rowData, srvName) ); }
					if (metaData.columnName === "HAS_APPL_LOCKS"      && rowData.hasOwnProperty('APPL_LOCKS')         && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.APPL_LOCKS        , 'Lock Table') ); }
					if (metaData.columnName === "HAS_BLOCKED_INFO"    && rowData.hasOwnProperty('BLOCKED_APPLS_INFO') && cellContent === true) { td.appendChild( createLockTableToolTipDiv(      rowData.BLOCKED_APPLS_INFO, 'Blocked Application Info') ); }
				}
			} // end: metaData && columnName
		};

		// Create a CALLBACK function to set TableRow Colors
		// This is done per: DbxTune Collector
		var trCallback = "";
		var legend = null;
		if ("AseTune" === appName)
		{
			trCallback = function(tr, row)
			{
//				console.log("AseTune:trCallback(): row:", row)

				// multiSampled
				if (row.hasOwnProperty('multiSampled') && row.multiSampled !== '')
					tr.className = "active-statement-row-multi-sampled";

				// HOLDING-LOCKS
				if (row.hasOwnProperty('monSource') && row.monSource === 'HOLDING-LOCKS')
					tr.className = "active-statement-row-holding-locks-while-idle";
				
				// Blocked by some spid
				if (row.hasOwnProperty('BlockingSPID') && row.BlockingSPID !== 0 && row.BlockingSPID !== null)
					tr.className = "active-statement-row-blocked";
				
				// Blocking OTHER Spids (only root blockers, i.e. BlockingSPID === 0; intermediate blockers stay PINK)
				if (   row.hasOwnProperty('BlockingSPID') && row.BlockingSPID === 0
				    && (   (row.hasOwnProperty('BlockingOtherSpids') && row.BlockingOtherSpids !== '')
				        || (row.hasOwnProperty('monSource')          && row.monSource          === 'BLOCKER') ) )
				{
					tr.className = "active-statement-row-blocking";
				}
			};
			legend = [ // row class (active-statement-row-*), text
				['multi-sampled', 'Multi Sampled Statement (has been running for more than 1 sample)'],
				['holding-locks-while-idle', 'Holding locks, while client has control (poor transaction control)'],
				['blocked', 'Blocked by some other SPID'],
				['blocking', 'BLOCKING other spid\'s from working.']
			];
		}
		else if ("SqlServerTune" === appName)
		{
			trCallback = function(tr, row)
			{
//				console.log("SqlServerTune:trCallback(): row:", row)

				// multiSampled
				if (row.hasOwnProperty('multiSampled') && row.multiSampled !== '')
					tr.className = "active-statement-row-multi-sampled";

				// Waiting-MemoryGrant
				if (row.hasOwnProperty('memory_grant_wait_time_ms') && row.memory_grant_wait_time_ms !== 0)
					tr.className = "active-statement-row-waiting-for-memory-grant";
				
				// HOLDING-LOCKS
				if (row.hasOwnProperty('monSource') && row.monSource === 'HOLDING-LOCKS')
					tr.className = "active-statement-row-holding-locks-while-idle";
				
				// Blocked by some spid
				if (row.hasOwnProperty('ImBlockedBySessionId') && row.ImBlockedBySessionId !== 0)
					tr.className = "active-statement-row-blocked";
				
				// Blocking OTHER Spids
				if (   row.hasOwnProperty('ImBlockingOtherSessionIds') && row.ImBlockingOtherSessionIds !== ''
				    && row.hasOwnProperty('ImBlockedBySessionId')      && row.ImBlockedBySessionId      === 0 )
				{
					tr.className = "active-statement-row-blocking";
				}
			};
			legend = [ // row class (active-statement-row-*), text
				['multi-sampled', 'Multi Sampled Statement (has been running for more than 1 sample)'],
				['waiting-for-memory-grant', 'Waiting for a memory grant'],
				['holding-locks-while-idle', 'Holding locks, while client has control (poor transaction control)'],
				['blocked', 'Blocked by some other SPID'],
				['blocking', 'BLOCKING other spid\'s from working.']
			];
		}
		else if ("PostgresTune" === appName)
		{
			// FIXME: both in the CmActiveStatementsPanel and in here
			trCallback = function(tr, row)
			{
//				console.log("SqlServerTune:trCallback(): row:", row)

				// idle in transaction
				if (row.hasOwnProperty('state') && row.state === 'idle in transaction')
					tr.className = "active-statement-row-holding-locks-while-idle";

				// multiSampled
				if (row.hasOwnProperty('multi_sampled') && row.multi_sampled !== '')
					tr.className = "active-statement-row-multi-sampled";

				// Blocked by some spid
				if (row.hasOwnProperty('im_blocked_by_pids') && row.im_blocked_by_pids !== "")
					tr.className = "active-statement-row-blocked";
				
				// Blocking OTHER Spids
				if (   row.hasOwnProperty('im_blocking_other_pids') && row.im_blocking_other_pids !== ''
				    && row.hasOwnProperty('im_blocked_by_pids')     && row.im_blocked_by_pids     === '' )
				{
					tr.className = "active-statement-row-blocking";
				}
			};
			legend = [ // row class (active-statement-row-*), text
				['holding-locks-while-idle', 'In Transaction, while client has control (poor transaction control)'],
				['multi-sampled', 'Multi Sampled Statement (has been running for more than 1 sample)'],
				['blocked', 'Blocked by some other session(s)'],
				['blocking', 'BLOCKING other session(s) from working.']
			];
		}
		else if ("OracleTune" === appName)
		{
			// The same colors, with the same meaning, as for the other collectors (and as the GUI: CmActiveStatementsPanel). The last one that matches wins.
			trCallback = function(tr, row)
			{
				// multiSampled
				if (row.hasOwnProperty('MultiSampled') && row.MultiSampled !== null && row.MultiSampled !== '')
					tr.className = "active-statement-row-multi-sampled";

				// Holding open transaction while idle (STATUS != ACTIVE)
				if (row.hasOwnProperty('HasOpenTxn') && row.HasOpenTxn === 'Y' &&
				    row.hasOwnProperty('STATUS') && row.STATUS !== 'ACTIVE')
					tr.className = "active-statement-row-holding-locks-while-idle";

				// Blocked by some other session ('BlockedBySid' is 0 when it is not blocked)
				var isBlocked = row.hasOwnProperty('BlockedBySid') && row.BlockedBySid !== null && row.BlockedBySid > 0;
				if (isBlocked)
					tr.className = "active-statement-row-blocked";

				// Blocking OTHER sessions, and not blocked itself (the root cause)
				if (row.hasOwnProperty('BlockingOtherSids') && row.BlockingOtherSids !== null && row.BlockingOtherSids !== '' && ! isBlocked)
					tr.className = "active-statement-row-blocking";
			};
			legend = [ // row class (active-statement-row-*), text
				['multi-sampled', 'Multi Sampled Statement (has been running for more than 1 sample)'],
				['holding-locks-while-idle', 'Holds an open transaction while STATUS is not ACTIVE (waits for the client, and holds its locks)'],
				['blocked', 'Blocked by some other session'],
				['blocking', 'BLOCKING other session(s) from working.']
			];
		}
		else if ("MySqlTune" === appName)
		{
			// The same colors, with the same meaning, as for the other collectors (and as the GUI: CmActiveStatementsPanel). The last one that matches wins.
			trCallback = function(tr, row)
			{
				// multiSampled
				if (row.hasOwnProperty('MultiSampled') && row.MultiSampled !== null && row.MultiSampled !== '')
					tr.className = "active-statement-row-multi-sampled";

				// Holding open transaction while idle (Command is Sleep)
				if (row.hasOwnProperty('HasOpenTxn') && row.HasOpenTxn === 'Y' &&
				    row.hasOwnProperty('Command') && row.Command === 'Sleep')
					tr.className = "active-statement-row-holding-locks-while-idle";

				// Blocked by some other connection ('BlockedByPid' is 0 when it is not blocked)
				var isBlocked = row.hasOwnProperty('BlockedByPid') && row.BlockedByPid !== null && row.BlockedByPid > 0;
				if (isBlocked)
					tr.className = "active-statement-row-blocked";

				// Blocking OTHER connections, and not blocked itself (the root cause)
				if (row.hasOwnProperty('BlockingOtherPids') && row.BlockingOtherPids !== null && row.BlockingOtherPids !== '' && ! isBlocked)
					tr.className = "active-statement-row-blocking";
			};
			legend = [ // row class (active-statement-row-*), text
				['multi-sampled', 'Multi Sampled Statement (has been running for more than 1 sample)'],
				['holding-locks-while-idle', 'Holds an open transaction while Command is Sleep (waits for the client, and holds its locks)'],
				['blocked', 'Blocked by some other connection'],
				['blocking', 'BLOCKING other connection(s) from working.']
			];
		}
		else if ("Db2Tune" === appName)
		{
			// The same colors, with the same meaning, as for the other collectors (and as the GUI: db2/gui/CmActiveStatementsPanel). The last one that matches wins.
			trCallback = function(tr, row)
			{
				// multiSampled
				if (row.hasOwnProperty('MULTI_SAMPLED') && row.MULTI_SAMPLED !== null && row.MULTI_SAMPLED !== '')
					tr.className = "active-statement-row-multi-sampled";

				// An open unit of work, and the connection waits for the client (it holds its locks)
				if (row.hasOwnProperty('UOW_STATE') && row.UOW_STATE === 'UOWWAIT')
					tr.className = "active-statement-row-holding-locks-while-idle";

				// Blocked by some other connection ('BLOCKED_BY_APPL_HANDLE' is 0 when it is not blocked)
				var isBlocked = row.hasOwnProperty('BLOCKED_BY_APPL_HANDLE') && row.BLOCKED_BY_APPL_HANDLE !== null && row.BLOCKED_BY_APPL_HANDLE > 0;
				if (isBlocked)
					tr.className = "active-statement-row-blocked";

				// Blocking OTHER connections, and not blocked itself (the root cause)
				if (row.hasOwnProperty('BLOCKING_OTHER_APPL_HANDLES') && row.BLOCKING_OTHER_APPL_HANDLES !== null && row.BLOCKING_OTHER_APPL_HANDLES !== '' && ! isBlocked)
					tr.className = "active-statement-row-blocking";
			};
			legend = [ // row class (active-statement-row-*), text
				['multi-sampled', 'Multi Sampled Statement (has been running for more than 1 sample)'],
				['holding-locks-while-idle', 'An open unit of work while the connection waits for the client (UOWWAIT, it holds its locks)'],
				['blocked', 'Blocked by some other connection'],
				['blocking', 'BLOCKING other connection(s) from working.']
			];
		}
		else
		{
			console.log("WARNING: buildActiveStatementDiv(): Unknown appName='" + appName + "', no trCallback function will be used.");
		}


		// Wrap the appName-specific trCallback: mouse actions are delegated (see _asBindPanelEvents())
		var _origTrCallback = trCallback;
		trCallback = function(tr, row) {
			if (typeof _origTrCallback === 'function') _origTrCallback(tr, row);
			tr.title = 'Click to mark row · Double-click for details · Right-click for menu';
		};

		//-----------------------------------------------------------
		// FILTER out rows that has a "to short execution time"
		let filteredCounterData = counterData;
//		let execTimeInMs = -1;
//		let execTimeDiv = document.getElementById("active-statements-execTime-txt");
//		if (execTimeDiv)
//			execTimeInMs = execTimeDiv.value;
//
//		// 0 or Negative number == NO Filtering
//		if (execTimeInMs > 0)
//		{
//			// Different AppNames has different Column Names
//			if ("AseTune" === appName)
//			{
//				// Column name is AseTune is 'ExecTimeInMs'
//				filteredCounterData = counterData.filter(row => row.ExecTimeInMs > execTimeInMs);
//			}
//			else if ("SqlServerTune" === appName)
//			{
//				// Column name is SqlServerTune is 'ExecTimeInMs'
//				filteredCounterData = counterData.filter(row => row.ExecTimeInMs > execTimeInMs);
//			}
//			else if ("PostgresTune" === appName)
//			{
//				// Column name is PostgresTune is 'execTimeInMs'
//				filteredCounterData = counterData.filter(row => row.execTimeInMs > execTimeInMs);
//			}
//		}

//		var stmntSrvTabClasses = document.getElementsByClassName('active-statements-srv-tab-class');
//		for (var i=0; i< stmntSrvTabClasses.length; i++ ) {
//			console.log("stmntSrvTabClasses["+i+"].id=" + stmntSrvTabClasses[i].id + ", scrollLeft=" + stmntSrvTabClasses[i].scrollLeft );
//		}

		// The server block: header (collapse, name, collector, count, colour legend), problem banner, table
		var newSrvDiv = _asBuildSrvDiv(appName, srvName, filteredCounterData.length, legend);
		newSrvDiv.statementsRowCount = filteredCounterData.length; // read later by setActiveStatement()
		if (collectorProblem)
			newSrvDiv.appendChild(_asBuildCollectorProblemBanner(srvName, collectorProblem));

		// Kick off a one-time tooltip fetch for this server (no-op if already cached or in-flight)
		_asFetchTooltips(srvName);

		if (filteredCounterData.length === 0)
		{
			var emptyDiv = document.createElement("div");
			emptyDiv.className   = "as-srv-empty";
			emptyDiv.textContent = "No active statements in the last sample.";
			newSrvDiv.appendChild(emptyDiv);
			return newSrvDiv;
		}

		// Create the table: jsonToTable() + the callbacks above, then the classes of the new layout
		let tab = jsonToTable(filteredCounterData, false, trCallback, tdCallback, metaDataArr);
		tab.className = "as-tab";
		tab.removeAttribute("style"); // jsonToTable() puts a black border on the table and on every cell: the CSS does the grid

		var cols      = Array.prototype.map.call(tab.tHead.rows[0].cells, function(th) { return th.textContent; });
		var pkCols    = (ACTIVE_STMT_PK_COLS[appName] || []).filter(function(c) { return cols.indexOf(c) >= 0; });
		var hiddenMap = _asGetHiddenCols(appName);
		var markedKey = _asMarked[srvName];
		var _tipMap   = _asTooltipCache[srvName] || {}; // cached column-header tooltips (map may be populated already or on next render)

		Array.prototype.forEach.call(tab.tHead.rows[0].cells, function(th, ci) {
			th.removeAttribute("style");
			th.setAttribute("data-ci", ci);
			if (_tipMap[cols[ci]]) th.title = _tipMap[cols[ci]];
			if (pkCols.indexOf(cols[ci]) >= 0) th.innerHTML = '<span class="as-key" title="Primary Key">&#128273;</span>' + th.innerHTML;
			if (hiddenMap[cols[ci]]) th.classList.add("as-col-hidden");
		});
		Array.prototype.forEach.call(tab.tBodies[0].rows, function(tr, ri) {
			var row = filteredCounterData[ri];
			tr.setAttribute("data-ri", ri);
			if (markedKey !== undefined && _asRowKey(row, pkCols, cols) === markedKey)
				tr.classList.add("as-row-marked");
			Array.prototype.forEach.call(tr.cells, function(td, ci) {
				td.style.border = "";
				var v = row[cols[ci]];
				if (typeof v === "number") { td.classList.add("as-num"); if (v === 0) td.classList.add("as-zero"); }
				if (hiddenMap[cols[ci]]) td.classList.add("as-col-hidden");
			});
		});

		// Kept on the block: used by the mouse actions, the context menu and _asApplySticky()
		newSrvDiv._asData = { appName: appName, srvName: srvName, cols: cols, pkCols: pkCols, rows: filteredCounterData,
		                      openDetail: function(row) { activeStmtDetailShowModal(row, metaDataArr, false, appName, srvName); } };

		// Scrolls in both directions; the position is kept per server (restored by _asRestoreLayout() after each new sample)
		var newSrvTabDiv = document.createElement("div");
		newSrvTabDiv.id        = "active-statements-srv-tab-" + srvName;
		newSrvTabDiv.className = "as-tab-wrap";
		newSrvTabDiv.appendChild(tab);
		newSrvTabDiv.addEventListener("scroll", function() {
			if (newSrvTabDiv._asRestoring) return; // our own restore, not the user
			_asScroll[srvName] = { l: newSrvTabDiv.scrollLeft, t: newSrvTabDiv.scrollTop };
			_asSaveScroll();
		}, { passive: true });

		newSrvDiv.appendChild(newSrvTabDiv);
		return newSrvDiv;
	}

	function setActiveStatement(allEntries)
	{
		if ( document.getElementById("active-statements-paused-chk").checked )
		{
			document.getElementById("active-statements-watermark").innerHTML = "PAUSED";
			console.log("DEBUG: setActiveStatement() in PAUSED mode...");
			return;
		}
		// Set the Watermark
		document.getElementById("active-statements-watermark").innerHTML = "";

		if (allEntries === undefined)
		{
			console.log("DEBUG: setActiveStatement() parameter 'allEntries' is not passed, exiting...");
			return;
		}

		// push 'active statements' for each server on this array
		var activeStatementsDivArr = [];

		// Keep count on TOTAL active statements (in all servers)
		var totalActiveStatementsCount = 0;

		// Track which servers we've built a div for, so a collector-problem-only server (one
		// that never made it into 'allEntries' because it never produced a valid sample) still
		// gets a div below with just the warning banner.
		var srvNamesSeen = {};

		// Loop all entries
		// Build a "div" foreach of the servers that has active statements
		// One entry looks like:
		//    { appName: xxx, srvName: xxx, cmNames: [ { cmName: CmActiveStatements, lastSample: { counters: { metaData:[], absCounters: [{row},{row}], diffCounters: [{row},{row}], rateCounters: [{row},{row}] } } }... ]
		for(let e=0; e<allEntries.length; e++)
		{
			var entry = allEntries[e];
			console.log("DEBUG: CmActiveStatements--entry: "+entry, entry);

			var appName = entry.appName;
			var srvName = entry.srvName;
			srvNamesSeen[srvName] = true;

			var counters = {};
			for(let c=0; c<entry.cmNames.length; c++)
			{
				var cmNamesEntry = entry.cmNames[c];

				if (cmNamesEntry.cmName === "CmActiveStatements")
					counters = cmNamesEntry.lastSample.counters;
			}

			var newSrvDiv = buildActiveStatementDiv(appName, srvName, counters, _asCollectorProblems[srvName]);

			// Push the new div on the array, which will be read later
			activeStatementsDivArr.push(newSrvDiv);
		}

		// Servers with a currently-known collector problem that never showed up above (the
		// collector has never produced a valid CmActiveStatements sample at all).
		for (var problemSrvName in _asCollectorProblems)
		{
			if (srvNamesSeen[problemSrvName]) continue;
			var problemSrvDiv = buildActiveStatementDiv("Unknown", problemSrvName, {}, _asCollectorProblems[problemSrvName]);
			activeStatementsDivArr.push(problemSrvDiv);
		}

		// Replace the content of the Statements Window in one go (the scroll positions are put back by _asRestoreLayout() below)
		var activeStatementsWin = document.getElementById("active-statements-win");
		activeStatementsWin.replaceChildren.apply(activeStatementsWin, activeStatementsDivArr);
		for (let i=0; i<activeStatementsDivArr.length; i++) 
		{
			// Read "user defined" name 'statementsRowCount' from the SrvDiv
			totalActiveStatementsCount += activeStatementsDivArr[i].statementsRowCount;
		}


		// Auto-size the panel to fit its content, but never extend past the screen bottom
		(function() {
			var $as = $('#active-statements');
			if (!$as.is(':visible')) return;
			var top  = $as[0].getBoundingClientRect().top;
			var maxH = Math.max(80, Math.floor(window.innerHeight - top - 8));
			$as.css({ 'max-height': maxH + 'px' }); // the panel itself does not scroll: #active-statements-win does
		})();

		// Re-apply the panel colours after every render (Auto/Light/Dark choice)
		$('#active-statements').toggleClass('as-dark', _activeStatementsTheme.isDark());

		// Set count at the top of the poupup window
		$("#active-statements-count").text(totalActiveStatementsCount)
			.toggleClass("text-bg-danger", totalActiveStatementsCount > 0).toggleClass("text-bg-secondary", totalActiveStatementsCount === 0);

		// A collector problem should draw the same attention as active statements do, even
		// when the current row count is 0 -- which is exactly the case a collector problem
		// (no valid sample this cycle) very often causes.
		var hasAnyCollectorProblem = Object.keys(_asCollectorProblems).length > 0;

		// Floating button: update badge count and blink when active
		if ( totalActiveStatementsCount > 0 || hasAnyCollectorProblem )
		{
			$("#active-stmt-count").text( totalActiveStatementsCount > 0 ? totalActiveStatementsCount : "!" ).show();
			$("#active-statements-btn").css("animation", "blink 1.5s infinite");
			$("#active-statements-btn").css("background", "rgba(229, 228, 226, 0.5)");
		}
		else
		{
			// Reset floating button: active-statements-btn
			$("#active-stmt-count").text("0").hide();
			$("#active-statements-btn").css("animation", "");
			$("#active-statements-btn").css("background", "rgba(32, 32, 32, 0.5)");
		}

		// SHOW all Statements div
		if ( document.getElementById("active-statements-auto-open-chk").checked )
		{
			if ( totalActiveStatementsCount > 0 || hasAnyCollectorProblem )
				$("#active-statements").css("display", "flex"); // show (flex: header + scrolling body, see the CSS)
			else
				$("#active-statements").css("display", "none"); // hide
		}

		// Column widths + scroll positions: only now, when the new content is in the (visible) document
		_asRestoreLayout();
	}

	function setHistoryStatement(allEntries)
	{
//		console.log("DEBUG: setHistoryStatement(): allEntries=" + allEntries, allEntries);
		console.log("DEBUG: setHistoryStatement(): allEntries.size=" + allEntries.length);
		// This should more or less be the same as: setActiveStatement()
		// Most possibly reuse the same modal dialog
		setActiveStatement(allEntries);
	}


	function dbxTuneSetTimeLineMarkerForAllGraphs(ts, momentArrayPos)
	{
		console.log("dbxTuneSetTimeLineMarkerForAllGraphs(ts=|" + ts + "|, momentArrayPos=" + momentArrayPos + ")");

		for(var i=0; i<_graphMap.length; i++)
		{
			const dbxGraph = _graphMap[i];

//			console.log("dbxTuneSetTimeLineMarkerForAllGraphs(ts=|" + ts + "|, momentArrayPos=" + momentArrayPos + ") i=" + i +", isInViewport=" + dbxGraph.isInViewport());

			// It takes to long to update ALL graphs (the UI feels "slugish", so just update the ones that are visible)
			// So: if dbxGraph is NOT visible "on screen".... then it just SETS the timeline (and do not update the GUI)
			// Then when the graph comes "into view" the UI update will happen
			// The above async behaviour is done by: https://developer.mozilla.org/en-US/docs/Web/API/Intersection_Observer_API
			dbxGraph.setTimelineMarker(ts);
		}
	}

//--------------------------------------------------------------------
//--------------------------------------------------------------------
// Class: DbxGraph
//--------------------------------------------------------------------
//--------------------------------------------------------------------
class DbxGraph
{
	constructor(outerChartDiv, serverName, cmName, graphName, graphLabel, graphProps, graphCategory, 
		isPercentGraph, graphLineProps, subscribeAgeInSec, gheight, gwidth, debug, 
		initStartTime, initEndTime, initSampleType, initSampleValue, isMultiDayChart,
		markStartTime, markEndTime)
	{
		// Properties/fields
		this._serverName        = serverName;
		this._cmName            = cmName;
		this._graphName         = graphName;
		this._fullName          = cmName + "_" + graphName;
		this._graphLabel        = graphLabel;
		this._graphProps        = graphProps;
		this._graphCategory     = graphCategory;
		this._isPercentGraph    = isPercentGraph;
		this._subscribeAgeInSec = subscribeAgeInSec;
		this._graphLineProps    = graphLineProps;
		this._debug             = debug;

		this._initStartTime     = initStartTime;
		this._initEndTime       = initEndTime;
		this._initSampleType    = initSampleType;
		this._initSampleValue   = initSampleValue;
		this._isMultiDayChart   = isMultiDayChart;

		this._markStartTime     = markStartTime;
		this._markEndTime       = markEndTime;
		
		// this._graphHeight = 150;
		this._graphHeight = 200;
		this._graphHeight = gheight;
		this._graphWidth  = gwidth;

		// Set the DEFAULT yAxes Label units
		this._yAxisScaleName   = "default";
		this._yAxisScaleLabels = ["", " K", " M", " G", " T"];

		this._series = [];
		this._initialized = false;

		if (typeof this._graphLineProps !== 'object')
			this._graphLineProps = {};

		this._timelineMarker = undefined;

		this._annotations = [];

		if (_debug > 0)
			console.log("Creating DbxGraph: " 
				+   "_serverName       ='" + this._serverName        + "'\n"
				+ ", _cmName           ='" + this._cmName            + "'\n"
				+ ", _graphName        ='" + this._graphName         + "'\n"
				+ ", _fullName         ='" + this._fullName          + "'\n"
				+ ", _graphLabel       ='" + this._graphLabel        + "'\n"
				+ ", _graphProps       ='" + this._graphProps        + "'\n"
				+ ", _graphCategory    ='" + this._graphCategory     + "'\n"
				+ ", _isPercentGraph   ='" + this._isPercentGraph    + "'\n"
				+ ", _graphLineProps   ='" + this._graphLineProps    + "'\n"
				+ ", _subscribeAgeInSec='" + this._subscribeAgeInSec + "'\n"
				+ ", _debug            ='" + this._debug             + "'\n"

				+ ", _initStartTime    ='" + this._initStartTime     + "'\n"
				+ ", _initEndTime      ='" + this._initEndTime       + "'\n"
				+ ", _initSampleType   ='" + this._initSampleType    + "'\n"
				+ ", _initSampleValue  ='" + this._initSampleValue   + "'\n"
				+ ", _isMultiDayChart  ='" + this._isMultiDayChart   + "'\n"
				
				+ ", _markStartTime    ='" + this._markStartTime     + "'\n"
				+ ", _markEndTime      ='" + this._markEndTime       + "'\n"
		);
				

		// get _yAxisScaleLabels from 'graphProps', which is a JSON String looking like
		// { "yAxisScaleLabels" : { "name":"normal", "div":"1000", "s0" : "", "s1" : " K",  "s2" : " M",  "s3" : " G", "s4" : " T"} }
		try {
			var tmp = JSON.parse(this._graphProps);

			this._yAxisScaleName = tmp.yAxisScaleLabels.name;

			this._yAxisScaleLabels = [];
			this._yAxisScaleLabels.push(tmp.yAxisScaleLabels.s0);
			this._yAxisScaleLabels.push(tmp.yAxisScaleLabels.s1);
			this._yAxisScaleLabels.push(tmp.yAxisScaleLabels.s2);
			this._yAxisScaleLabels.push(tmp.yAxisScaleLabels.s3);
			this._yAxisScaleLabels.push(tmp.yAxisScaleLabels.s4);

			if (_debug > 0)
				console.log("DbxGraph: " + this._fullName + ", _yAxisScaleLabels="+this._yAxisScaleLabels, this._yAxisScaleLabels);

			// NOTE: Should we look at "autoOverflow" ...
			// NOTE: Not sure if 'sampleType' and 'sampleValue' are valid anymore... but keep it for now...

			// Get defaults (if not specified with initSampleType && initSampleValue)
			if (this._initSampleType === "" && tmp.hasOwnProperty("sampleType")) {
				this._initSampleType = tmp.sampleType;
				console.log(">>>>>>>>>>>>>>>>>> srvName=" + this._serverName + ", cmName=" + this._cmName + ", graphName=" + this._graphName + ">>>> Using sampleType=|" + this._initSampleType + "|", tmp);
			}
			if (this._initSampleValue === "" && tmp.hasOwnProperty("sampleValue")) {
				this._initSampleValue = tmp.sampleValue;
				console.log(">>>>>>>>>>>>>>>>>> srvName=" + this._serverName + ", cmName=" + this._cmName + ", graphName=" + this._graphName + ">>>> Using sampleValue=|" + this._initSampleValue + "|", tmp);
			}
		} catch(e) {
			console.log("Creating DbxGraph: problems parsing 'graphProps' = '" + this._graphProps + "'. Caught: " + e, e);
		}
		

		
		let chartLabel = this._graphLabel + " ::: [" + this._serverName + "]";
		if ( this._isMultiDayChart )
		{
			// this will fail, if the startDate is '2h'... so redo this...
			let lblDateStr = moment(this._initStartTime).format("ddd YYYY-MM-DD");

			this._initStartTime
			//chartLabel = this._graphLabel + " ::: [" + this._serverName + "] at [" + lblDateStr + "]";
			chartLabel = this._graphLabel + " ::: [" + this._serverName + "] @ " + lblDateStr;
		}

		var thisDbxChart = this;

		this._chartConfig = 
		{
			type: 'line',
			data: {
				labels: [],
				datasets: []
			},        
			plugins: [{
				id: 'dbxNoDataMessage',
				afterDraw: function(chart) {
					//console.log("afterDraw(): cmName='"+cmName+"', graphName='"+graphName+"'.");
					thisDbxChart.checkForNoDataInChart(chart); // first draw happens inside 'new Chart()', before '_chartObject' is assigned
				}
			}],
			options: {
				responsive: true,
				maintainAspectRatio: false,
				animation: false,   // many graphs on one page + frequent subscribe updates: skip the animation work
				normalized: true,   // data is always added in time order (labels are pushed at the end)
				spanGaps: true,     // null = no value in that sample (e.g. a cache hit percent of no reads): draw the line across it, a line with a gap at every other point is invisible
				interaction: {
					mode: 'dbxTooltip', // 'all lines at hovered time' or 'closest line', from the user's Graph Settings (see dbxGraphSettings.js)
					intersect: false,
				},
				plugins: {
				title: {
					display: true,
					font: { size: 16 },
//					text: this._graphLabel
//					text: this._cmName + ":" + this._graphName + " ##### " + this._graphLabel
//					text: this._graphLabel + " ::: [" + this._serverName + "] " + this._cmName + ":" + this._graphName
//					text: this._graphLabel + " ::: [" + this._serverName + "]"
					text: chartLabel
				},
				legend: {
					position: 'bottom',
					//fullWidth: false, // Marks that this box should take the full width of the canvas (pushing down other boxes). This is unlikely to need to be changed in day-to-day use. DEFAULT=true
					labels: {
						boxWidth: 10, // width of coloured box
						font: { size: 10 }, // font size of text, default=12
						// fontColor: 'rgb(255, 99, 132)'
						// generateLabels: function(chart) // the below is 
						// {
						// 	var data = chart.data;
						// 	if (data.labels.length && data.datasets.length) 
						// 	{
						// 		// Somewhere here I could count the labels, get there width... and if to wide "shop off" the last part of the string and say "xxxx..." (elipse at the end)
						// 		console.log("data.datasets.length="+data.datasets.length);
						// 		console.log("data.datasets="+data.datasets);
						// 		
						// 		return data.datasets.map(function(dataset, i)
						// 		{
						// 			return {
						// 				text: "xxx:"+dataset.label,
						// 				fillStyle: dataset.backgroundColor,
						// 				hidden: !chart.isDatasetVisible(i),
						// 				lineCap: dataset.borderCapStyle,
						// 				lineDash: dataset.borderDash,
						// 				lineDashOffset: dataset.borderDashOffset,
						// 				lineJoin: dataset.borderJoinStyle,
						// 				lineWidth: dataset.borderWidth,
						// 				strokeStyle: dataset.borderColor,
						// 				// Below is extra data used for toggling the datasets
						// 				datasetIndex: i
						// 			};
						// 		}, this)
						// 	}
						// 	return [];
						// }
					},
					onClick: function(e, legendItem) 
					{
						if ( ! (e.native && e.native.ctrlKey) )
						{
							// ORIGINAL CODE -- Toggle Current 
							var index = legendItem.datasetIndex;
							var ci = this.chart;
							var meta = ci.getDatasetMeta(index);

							// See controller.isDatasetVisible comment
							meta.hidden = meta.hidden === null ? !ci.data.datasets[index].hidden : null;

							// We hid a dataset ... rerender the chart
							ci.update();
						}
						else
						{
							// CTRL -- Toggle Everything else than the current
							var index = legendItem.datasetIndex;
							var ci = this.chart;
							var alreadyHidden = (ci.getDatasetMeta(index).hidden === null) ? false : ci.getDatasetMeta(index).hidden;

							ci.data.datasets.forEach(function(e, i) 
							{
								var meta = ci.getDatasetMeta(i);

								if (i !== index) 
								{
									if (!alreadyHidden) 
									{
										meta.hidden = meta.hidden === null ? !meta.hidden : null;
									} else if (meta.hidden === null) 
									{
										meta.hidden = true;
									}
								} 
								else if (i === index) 
								{
									meta.hidden = null;
								}
							});

							ci.update();
						}
					},
				}, // end: legend
				annotation: {
					// drawTime: 'afterDatasetsDraw',
					drawTime: 'afterDraw',
					annotations: this._annotations, // Array of annotations with an 'id' (timelineMarker, markedStartEndTime)
				},
				zoom: {
					zoom: {
						mode: 'x',
						drag: {
							enabled: true,
							threshold: 10,   // pixels: a plain click (no drag) must still set the timeline-marker
							backgroundColor: 'rgba(128, 128, 128, 0.3)',
						},
					},
				},
				tooltip: {
					filter:   DbxGraphSettings.tooltipFilter,   // skips empty values, and 0 values if "hide zero" is set
					itemSort: DbxGraphSettings.tooltipItemSort, // highest value first, if "sort by value" is set
					callbacks: {
						label: function (tooltipItem) {
							// print numbers localized (typically 1234567.8 -> 1,234,567.8)
							return tooltipItem.dataset.label + ': ' + tooltipItem.parsed.y.toLocaleString();
						}
						,title: DbxGraphSettings.tooltipTitle       // timestamp in the user's chosen format
					}
				},
				}, // end: plugins
				scales: {
					x: {
						type: 'time',
						time: {
							tooltipFormat: 'YYYY-MM-DD (dddd) HH:mm:ss',
							displayFormats: {
								second: 'HH:mm:ss',
								minute: 'HH:mm:ss',
								hour:   'HH:mm',
							}
						},
						ticks: {
							maxRotation: 0,       // no slanted labels: skip labels instead (as in Chart.js 2)
							autoSkipPadding: 15,
						},
						grid: {
							color: thisDbxChart.getGridColorFunction(),
						},
					},
					y: {
						beginAtZero: true,  // if true, scale will include 0 if it is not already included.
						ticks: {
							callback: function(value, index, ticks) 
							{
								// If Percent Graph append a ' %' at the end.
								if ( thisDbxChart._isPercentGraph ) 
								{
									return value + " %";
								}

								var divSize = 1000;
								var units   = thisDbxChart._yAxisScaleLabels;
								
								if (thisDbxChart._yAxisScaleName === "bytes" || thisDbxChart._yAxisScaleName === "kb" || thisDbxChart._yAxisScaleName === "mb" || thisDbxChart._yAxisScaleName === "mbit")
								{
									divSize = 1024;
								}
								
								// TODO: Possibly in the future: if 'seconds', 'millisec', 'microsec' calculate minute/hour/day (right now thet are Ksec/Msec/Gsec)

								// Alter numbers larger than 1k
								if (value >= divSize) 
								{
								//	var units = ["", " K", " M", " G", " T"];

									var order = Math.floor(Math.log(value) / Math.log(divSize));

									// TODO: check more than one label to decide if we should use decimals for all labels or just this one...  
									
									var unitname = units[order];
									//var num = Math.floor(value / 1000 ** order);
									var num = (value / divSize ** order).toFixed(1).replace(/\.0$/, '');

									// output number remainder + unitname
									return num + unitname;
								}

								// return formatted original number
								// Use ChartJS default method for this, otherwise 1.0 till be 1 etc...
								var defaultFormatStr = Chart.Ticks.formatters.numeric.call(this, value, index, ticks);

								return defaultFormatStr + units[0];

								//return value.toFixed(1);
								//return value.toFixed(1).replace(/\.0$/, '');
								//return Chart.Ticks.formatters.numeric.call(this, value, index, ticks);
								//return this.toLocaleString();
								//return value.toString();
								//return value.toLocaleString();
							}
						},
						grid: {
							color: thisDbxChart.getGridColorFunction(),
						},
					},
				}, // end: scales
			},
		};

		
		// Set MIN/MAX values when it's a PERCENT Graph
		if (this._debug > 0)
			console.log("GRAPH: "+this._fullName+": this._isPercentGraph="+this._isPercentGraph);

		if (this._isPercentGraph)
		{
			if (this._debug > 0)
				console.log("This is a PERCENT Graph: GraphName="+this._fullName);

			this._chartConfig.options.scales.y.suggestedMax = 100; // Adjustment used when calculating the maximum  data value
			this._chartConfig.options.scales.y.suggestedMin = 0;   // Adjustment used when calculating the minimum data value
		}

		if (dbxGraphChartSchema() === "dark")
		{
			Chart.defaults.color = '#ccc';

			this._chartConfig.options.plugins.tooltip.backgroundColor = 'rgba(255, 255, 255, 0.8)';
			this._chartConfig.options.plugins.tooltip.titleColor      = '#000';
			this._chartConfig.options.plugins.tooltip.bodyColor       = '#000';
		}

		// Get the outer DIV (where we will insert the graph)
		const _outerChartDiv = document.getElementById(outerChartDiv);
		// _outerChartDiv.style['grid-gap']       = '0px';
		// _outerChartDiv.style['--cols-xl']      = 'auto-fit';
		// _outerChartDiv.style['--cols-size-xl'] = 'minmax('+gwidth+'px, 1fr)';
		// <div id="graphs" class="grid" style="grid-gap: 0px; --cols-xl: auto-fit; --cols-size-xl: minmax(700px, 1fr);">

		const thisClass=this;

		// Create a div for every graph, with ID: cmName_graphName
		// and add it to the outer div
		const newDiv = document.createElement("div");
		newDiv.setAttribute("id", this._fullName);
		newDiv.setAttribute("graph-line-props", this.buildHtmlAttrGraphLineProps());
		newDiv.setAttribute("graph-srv-name", this._serverName);
		// Counter Details: remember the server of the graph last clicked (anywhere in the graph), so the panel uses it when opened via its button
		newDiv.addEventListener('pointerdown', function() { _cmGraphSrvName = thisClass.getServerName(); });
		newDiv.style.border = "1px dotted gray";
		if (dbxGraphChartSchema() === "dark")
		{
			newDiv.style.background = "#343a40";  // same as color as bootstrap "dark"
			document.body.style.background = "#343a40";  // same as color as bootstrap "dark"
			
			$("#api-feedback").css('color', '#ccc');
		}
		else
		{
			// Light: not plain white (too bright for a page full of charts) - light grey page, slightly lighter chart boxes
			newDiv.style.background = "#e9ecef";
			document.body.style.background = "#dee2e6";
		}
		newDiv.style.border = "1px dotted gray";
		newDiv.classList.add("dbx-graph-context-menu"); // add right click menu to the graph, using jQuery contextMenu plugin
		_outerChartDiv.appendChild(newDiv);
		this._chartDiv = newDiv;

		// add a Horizontal Ruler
		// newDiv.appendChild(document.createElement("hr"));

		// Create a canvas for every graph in above div
		// Chart.js (responsive + maintainAspectRatio=false) takes its size from the parent, so the canvas gets
		// a DEDICATED wrapper with position:relative and an explicit height (grown later if the legend needs more rows)
		const canvasWrapper = document.createElement("div");
		canvasWrapper.style.position = "relative";
		canvasWrapper.style.height   = this._graphHeight + "px";
		newDiv.appendChild(canvasWrapper);
		this._canvasWrapper = canvasWrapper;

		const newCanvas = document.createElement("canvas");
		newCanvas.setAttribute("id", "canvas_" + this._fullName);
		newCanvas.style.display = "block";
		canvasWrapper.appendChild(newCanvas);
		this._canvas = newCanvas;

		// Create a "feedback area" for every graph in above div
		const newFeedback = document.createElement("div");
		newFeedback.setAttribute("id", "feedback_" + this._fullName);
		newFeedback.style.display = "block";
		//newCanvas.height = this._graphHeight;
		newDiv.appendChild(newFeedback);
		this._chartFeedback = newFeedback;

		// Create the Chart (for now using Chart.js)
		const ctx = newCanvas.getContext("2d");
		this._chartObject = new Chart(ctx, this._chartConfig);
		this._canvasCtx = ctx;

		// Enable/disable some specififc "lines" 
		
		
		//---------------------------------------------------------------------------------------------------------
		// on right click: 
		//---------------------------------------------------------------------------------------------------------
		try {
			$.contextMenu({
				selector: '.dbx-graph-context-menu',
				// Colours follow the page Theme (_colorSchema), set on every open so a theme switch needs no reload (graph.html CSS)
				events: { show: function(opt) { opt.$menu.toggleClass('dbx-ctx-dark', _colorSchema === 'dark'); } },
				items: {
					selectGraphs: {
						name: "Select Graphs\u2026",
						callback: function(key, opt) {
							// sessionName + times from URL (date picker always reloads page on change)
							var srv       = getParameter('sessionName', '');
							var startTime = getParameter('startTime',   '2h');
							var endTime   = getParameter('endTime',     '');
							// Pre-select from _graphMap — works for graphList=all, specific, or empty
							// Each DbxGraph has ._fullName === tableName (e.g. "CmSummary_DatabaseSizeGraph")
							var preSel = (_graphMap || []).map(function(g) { return g._fullName; });
							// For multi-server pages, use the first server for the graph API call
							var apiSrv = srv ? srv.split(',')[0].trim() : srv;
							dbxOpenGraphPickerModal(apiSrv, startTime, {
								target:      '_self',
								preSelected: preSel,
								endTime:     endTime,
								sessionName: srv,
								gorder:      getParameter('gorder', '')
							});
						}
					},
					graphSettings: {
						name: "Graph Settings…",
						callback: function(key, opt) { DbxGraphSettings.openDialog(); }
					},
					counterDetailsThisSrv: {
						name: "Open 'Counter Details' for this server",
						callback: function(key, opt) { cmDetailOpenForSrv($(this).attr('graph-srv-name')); }
					},
					sep_selectGraphs: '---',
					resetZoomThis: {
						name: "Reset - This graph",
						callback: function(key, opt) 
						{
							var graphName = $(this).attr('id');
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"'.");
							getGraphByDiv($(this)[0])._chartObject.resetZoom();
						}
					},
					resetZoomAll: {
						name: "Reset - ALL graphs",
						callback: function(key, opt) 
						{
							console.log("contextMenu(graphName="+opt.dbxSourceName+"): key='"+key+"'.");
							for(var i=0; i<_graphMap.length; i++)
							{
								const dbxGraph = _graphMap[i];
								dbxGraph._chartObject.resetZoom();
							}
						}
					},
					setMaxValue: {
						name: "Set Max Value in graph",
						callback: function(key, opt) 
						{
							var graphName = $(this).attr('id');
							const curVal = getGraphByDiv($(this)[0]).getMaxValue()
							const newVal = prompt("Set a new temporary MAX value (blank is auto):", curVal);
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"'.");
							getGraphByDiv($(this)[0]).setMaxValue(newVal);
						}
					},
					setMinValue: {
						name: "Set Min Value in graph",
						callback: function(key, opt) 
						{
							var graphName = $(this).attr('id');
							const curVal = getGraphByDiv($(this)[0]).getMinValue()
							const newVal = prompt("Set a new temporary MIN value (blank is auto):", curVal);
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"'.");
							getGraphByDiv($(this)[0]).setMinValue(newVal);
						}
					},
					hideThis: {
						name: "Hide this graph",
						callback: function(key, opt) 
						{
							var graphName = $(this).attr('id');
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"'.");
							$(this).hide();
						}
					},
					filterDialog: {
						name: "Open Filter Dialog...",
						callback: function(key, opt) 
						{
							dbxOpenFilterDialog();
							// $("#dbx-filter-dialog").modal('show');
						}
					},

					copyChartChortName: {
						name: "Copy graph name",
						callback: function(key, opt) 
						{
							var graphName = $(this).attr('id');
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"'.");
							
							// ---- below was grabbed from: https://techoverflow.net/2018/03/30/copying-strings-to-the-clipboard-using-pure-javascript/
							// Create new element
							var el = document.createElement('textarea');

							// Set value (string to be copied)
							el.value = graphName;

							// Set non-editable to avoid focus and move outside of view
							el.setAttribute('readonly', '');
							el.style = {position: 'absolute', left: '-9999px'};
							document.body.appendChild(el);

							// Select text inside element
							el.select();

							// Copy text to clipboard
							document.execCommand('copy');

							// Remove temporary element
							document.body.removeChild(el);
						}
					},

					separator1: "-----",

					showThisInNewTab: {
						name: "Open this graph in new Tab",
						callback: function(key, opt) 
						{
							var graphName      = $(this).attr('id');
							var graphLineProps = $(this).attr('graph-line-props');
							var graphListAttr  = graphName + graphLineProps
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"', graphListAttr='"+graphListAttr+"'.");

							// Get serverName this graph is for
							var srvName = $(this).attr('graph-srv-name');

							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Change/set some parameters
							params.set('gcols',       1);
							params.set('sessionName', srvName);
							params.set('graphList',   graphListAttr);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},
					showThisInNewTabLast7DaysFullDay: {
						name: "Open this graph (last 7 days, full day) in new Tab",
						callback: function(key, opt) 
						{
							var graphName      = $(this).attr('id');
							var graphLineProps = $(this).attr('graph-line-props');
							var graphListAttr  = graphName + graphLineProps
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"', graphListAttr='"+graphListAttr+"'.");

							// Get serverName this graph is for
							var srvName = $(this).attr('graph-srv-name');

							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Change/set some parameters
							params.set('mdc',         "999");
							params.set('mdcp',        "false");
							params.set('gcols',       1);
							params.set('startTime',   new moment().subtract(6, "days").startOf('day').format('YYYY-MM-DD HH:mm'));
							params.set('endTime',     "24h");
							params.set('sessionName', srvName);
							params.set('graphList',   graphListAttr);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},
					showThisInNewTabLast7DaysCurrentPeriod: {
						name: "Open this graph (last 7 days, # time) in new Tab",
						callback: function(key, opt) 
						{
							var graphName      = $(this).attr('id');
							var graphLineProps = $(this).attr('graph-line-props');
							var graphListAttr  = graphName + graphLineProps
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"', graphListAttr='"+graphListAttr+"'.");

							// Get serverName this graph is for
							var srvName = $(this).attr('graph-srv-name');

							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Get current timespan
							var currentHourSpan = parseInt( $("#dbx-sample-time").html().replace("h", "") );
							if (isNaN(currentHourSpan))
								currentHourSpan = 2;
							if (currentHourSpan === 0)
								currentHourSpan = 2;
							if (currentHourSpan > 24)
								currentHourSpan = 24;

							// Change/set some parameters
							params.set('mdc',         "-6");
							params.set('mdcp',        "false");
							params.set('gcols',       1);
							params.set('endTime',     currentHourSpan + "h");
							params.set('sessionName', srvName);
							params.set('graphList',   graphListAttr);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},
					showThisInNewTabLast30DaysFullDay: {
						name: "Open this graph (last 30 days, full day) in new Tab",
						callback: function(key, opt) 
						{
							var graphName      = $(this).attr('id');
							var graphLineProps = $(this).attr('graph-line-props');
							var graphListAttr  = graphName + graphLineProps
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"', graphListAttr='"+graphListAttr+"'.");

							// Get serverName this graph is for
							var srvName = $(this).attr('graph-srv-name');

							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Change/set some parameters
							params.set('mdc',         "999");
							params.set('mdcp',        "false");
							params.set('gcols',       1);
							params.set('startTime',   new moment().subtract(30, "days").startOf('day').format('YYYY-MM-DD HH:mm'));
							params.set('endTime',     "24h");
							params.set('sessionName', srvName);
							params.set('graphList',   graphListAttr);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},
					showThisInNewTabLast30DaysCurrentPeriod: {
						name: "Open this graph (last 30 days, # time) in new Tab",
						callback: function(key, opt) 
						{
							var graphName      = $(this).attr('id');
							var graphLineProps = $(this).attr('graph-line-props');
							var graphListAttr  = graphName + graphLineProps
							console.log("contextMenu(graphName="+graphName+"): key='"+key+"', graphListAttr='"+graphListAttr+"'.");

							// Get serverName this graph is for
							var srvName = $(this).attr('graph-srv-name');

							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Get current timespan
							var currentHourSpan = parseInt( $("#dbx-sample-time").html().replace("h", "") );
							if (isNaN(currentHourSpan))
								currentHourSpan = 2;
							if (currentHourSpan === 0)
								currentHourSpan = 2;
							if (currentHourSpan > 24)
								currentHourSpan = 24;
							
							// Change/set some parameters
							params.set('mdc',         "-30");
							params.set('mdcp',        "false");
							params.set('gcols',       1);
							params.set('endTime',     currentHourSpan + "h");
							params.set('sessionName', srvName);
							params.set('graphList',   graphListAttr);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},

					separator2: "-----",
					
					showAllInNewTabLast3Days: {
						name: "Open ALL graphs in view (last 3 days) in new Tab",
						callback: function(key, opt) 
						{
							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Get current timespan
							var currentHourSpan = parseInt( $("#dbx-sample-time").html().replace("h", "") );
							if (isNaN(currentHourSpan))
								currentHourSpan = 2;
							if (currentHourSpan === 0)
								currentHourSpan = 2;
							if (currentHourSpan > 24)
								currentHourSpan = 24;

							// Change/set some parameters
							params.set('endTime',     currentHourSpan + "h");
							params.set('mdc',         "-2");
							params.set('mdcp',        "false");
							params.set('gcols',       3);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},
					showAllInNewTabLast5Days: {
						name: "Open ALL graphs in view (last 5 days) in new Tab",
						callback: function(key, opt) 
						{
							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Get current timespan
							var currentHourSpan = parseInt( $("#dbx-sample-time").html().replace("h", "") );
							if (isNaN(currentHourSpan))
								currentHourSpan = 2;
							if (currentHourSpan === 0)
								currentHourSpan = 2;
							if (currentHourSpan > 24)
								currentHourSpan = 24;

							// Change/set some parameters
							params.set('endTime',     currentHourSpan + "h");
							params.set('mdc',         "-4");
							params.set('mdcp',        "false");
							params.set('gcols',       5);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},
					showAllInNewTabLast7Days: {
						name: "Open ALL graphs in view (last 7 days) in new Tab",
						callback: function(key, opt) 
						{
							// Get Get current URL
							var currentUrl  = window.location.href;
							const url = new URL(currentUrl);
							const params = new URLSearchParams(url.search);

							// Get current timespan
							var currentHourSpan = parseInt( $("#dbx-sample-time").html().replace("h", "") );
							if (isNaN(currentHourSpan))
								currentHourSpan = 2;
							if (currentHourSpan === 0)
								currentHourSpan = 2;
							if (currentHourSpan > 24)
								currentHourSpan = 24;

							// Change/set some parameters
							params.set('endTime',     currentHourSpan + "h");
							params.set('mdc',         "-6");
							params.set('mdcp',        "false");
							params.set('gcols',       7);

							window.open(`${location.pathname}?${params}`, '_blank');
						}
					},
				}
			});

		} catch (error) {
			console.log("Failed to install Context menu: error="+error);
		}

		//---------------------------------------------------------------------------------------------------------
		// on touch "long-press": open the same context menu as right click
		//             iOS/iPadOS Safari do NOT fire 'contextmenu' on a long-press, so the menu was unreachable from touch
		//---------------------------------------------------------------------------------------------------------
		if ('ontouchstart' in window)
		{
			// Stop iOS from showing its own callout / text selection on the long-press
			newDiv.style.webkitTouchCallout = "none";
			newDiv.style.webkitUserSelect   = "none";
			newDiv.style.userSelect         = "none";
		}
		let longPressTimer  = null;
		let longPressOpened = false;
		let longPressX = 0;
		let longPressY = 0;
		newDiv.addEventListener('touchstart', function(e)
		{
			clearTimeout(longPressTimer);
			longPressOpened = false;
			if (e.touches.length !== 1) // 2 fingers = pinch/scroll, not a long-press
				return;
			longPressX = e.touches[0].pageX;
			longPressY = e.touches[0].pageY;
			longPressTimer = setTimeout(function()
			{
				longPressOpened = true;
				$(newDiv).contextMenu({x: longPressX, y: longPressY});
			}, 600);
		}, {passive: true});
		newDiv.addEventListener('touchmove', function(e)
		{
			// moved more than 10 pixels: it's a scroll/drag, not a long-press
			if (Math.abs(e.touches[0].pageX - longPressX) > 10 || Math.abs(e.touches[0].pageY - longPressY) > 10)
				clearTimeout(longPressTimer);
		}, {passive: true});
		newDiv.addEventListener('touchend', function(e)
		{
			clearTimeout(longPressTimer);
			// The menu was opened: swallow the simulated mouse click that follows, or it closes the menu at once
			if (longPressOpened && e.cancelable)
				e.preventDefault();
		});
		newDiv.addEventListener('touchcancel', function(e) { clearTimeout(longPressTimer); });

		//---------------------------------------------------------------------------------------------------------
		// on "click": get the timestamp in the timeline, and draw a timeline-marker in ALL graphs on the same timestamp
		//             if you didn't click on a "point" then all timeline-markers are removed
		//---------------------------------------------------------------------------------------------------------
		// Chart.js "onClick" (not a DOM listener on the canvas): the zoom plugin then swallows the click that ends a drag-zoom
		this._chartObject.options.onClick = function(chartEvent)
		{
			const event = chartEvent.native;
			// For CTRL + Click --- Hide the current line
			if (event.ctrlKey)
			{
				var clickedOnPoints = thisClass._chartObject.getElementsAtEventForMode(chartEvent, 'nearest', {intersect:true}, true);
				if (clickedOnPoints[0])
				{
					const item = clickedOnPoints[0];
					var ci = thisClass._chartObject;
					
					const dataSetIndex = item.datasetIndex;
					const meta = ci.getDatasetMeta(dataSetIndex);
					meta.hidden = meta.hidden === null ? !ci.data.datasets[dataSetIndex].hidden : null;
					ci.update();
				}
				return;
			}

			// ------------------------------------------------------------
			// If we clicked on a "label" (below the chart) -- Then do "nothing" -- Let chartJs do it's work
			// ------------------------------------------------------------
			var clickedOnPoints = thisClass._chartObject.getElementsAtEventForMode(chartEvent, 'nearest', {intersect:true}, true);
			if (clickedOnPoints.length === 0)
			{
				console.log("Skipping click on 'canvas/chart', since we did NOT click any 'line'... chartJs will do the work needed...");
				return;
			}
			else
			{
				// ------------------------------------------------------------
				// Below is "normal" click --- Mark the time in ALL charts
				// ------------------------------------------------------------
				var firstPoint = clickedOnPoints[0];
				var clickTs = undefined;
				if(firstPoint !== undefined) 
					clickTs = thisClass._chartObject.data.labels[firstPoint.index];

				// Set-or-reset the timeline-markers in ALL graphs
				for(var i=0; i<_graphMap.length; i++)
				{
					const dbxGraph = _graphMap[i];
					dbxGraph.setTimelineMarker(clickTs);
				}
				
				// Then switch to history mode
				dbxHistoryAction(clickTs);

				// Counter Details: only refresh if already open (open via button, not graph click)
				if ($('#cm-detail-panel').is(':visible'))
					cmDetailLoadList(thisClass.getServerName(), clickTs);

				// Refresh DBMS Config panel if it is open
				if ($('#dbms-config-panel').is(':visible'))
					dbmsConfigLoad(thisClass.getServerName(), clickTs);
			}
		};
	} // END: Constructor

//	findClosestTimestamp(inputDate) 
//	{
//		let searchArray = this._chartObject.data.labels;
//		let closestMatch = null;
//		let smallestDiff = Infinity;
//
//		// Loop through the labels array to find the closest match
//		searchArray.forEach(entry => 
//		{
//			let diff = Math.abs(inputDate.diff(moment(entry))); // Get the absolute difference in milliseconds
//
//			if (diff < smallestDiff) 
//			{
//				smallestDiff = diff;
//				closestMatch = entry; // Update closest match
//			}
//		});
//
//		return closestMatch;
//	}
//	findClosestTimestampIndex(inputDate) 
//	{
//		let searchArray = this._chartObject.data.labels;
//		let closestIndex = -1;  // Default to -1 if no match is found
//		let smallestDiff = Infinity;
//
//		// Loop through the labels array to find the closest match
//		searchArray.forEach((entry, index) => 
//		{
//			let diff = Math.abs(inputDate.diff(moment(entry))); // Get the absolute difference in milliseconds
//		  
//			if (diff < smallestDiff) 
//			{
//				smallestDiff = diff;
//				closestIndex = index;
//			}
//		});
//
//		return closestIndex;
//	}

	/**
	 * Set a marker (area of interest) start/end 
	 * @param {*} startTime        The start time to mark
	 * @param {*} endTime          The end time to mark 
	 */
	setMarkerStartEndTime(startTime, endTime)
	{
//		console.log("setMarkerStartEndTime(startTime=|" + startTime + "|, endTime=|" + endTime + "|): srv='" + this._serverName + "', graphName='" + this._fullName + "'.");

		// Reset marker area
		const arrayPos = this._annotations.findIndex(item => item['id'] === 'markedStartEndTime')
		if (arrayPos !== -1)
		{
			this._annotations.splice(arrayPos, 1); // Remove 1 entry in the array
			this._chartObject.options.plugins.annotation.annotations = this._annotations;
		}

		this._chartObject.update('none');

		if ( startTime !== undefined && endTime !== undefined && startTime !== '' && endTime !== '')
		{
			//console.log("SET VALUES: setMarkerStartEndTime(startTime=|" + startTime + "|, endTime=|" + endTime + "|): srv='" + this._serverName + "', graphName='" + this._fullName + "'.");
			this._markStartTime = moment(startTime);
			this._markEndTime   = moment(endTime);

			// NOTE: If you change the below also chang in Chart constructor/init code
			// SET box/marker
			const markedStartEndTime = {
				id:   'markedStartEndTime',
				type: 'box',
				xScaleID: 'x',
				yScaleID: 'y',
				xMin: this._markStartTime,
				xMax: this._markEndTime,
				adjustScaleRange: false, // annotation plugin 2.x+ would otherwise widen the x-scale (breaks mdc: one day per chart)
				backgroundColor: 'rgba(128, 128, 128, 0.2)', // Light gray transparent background
				borderColor: 'gray',
				borderWidth: 0
			};

			this._annotations.push(markedStartEndTime);
			this._chartObject.options.plugins.annotation.annotations = this._annotations;

			this._chartObject.update('none');
		}
	}

	/**
	 * Set a timeline marker on a specific "moment object" timestamp
	 */
	setTimelineMarker(ts)
	{
//		console.log("setTimelineMarker(ts=|" + ts + "|): srv='" + this._serverName + "', graphName='" + this._fullName + "'.");

		this._timelineMarker = ts;
		if ( ! this.isInViewport() )
		{
//			console.log("<<< NOT inViewPort -- setTimelineMarker(ts=|" + ts + "|): srv='" + this._serverName + "', graphName='" + this._fullName + "'.");
			return;
		}

		// Reset timeline-marker
		const arrayPos = this._annotations.findIndex(item => item['id'] === 'timelineMarker')
		if (arrayPos !== -1)
		{
			this._annotations.splice(arrayPos, 1); // Remove 1 entry in the array
			this._chartObject.options.plugins.annotation.annotations = this._annotations;
		}
//console.log("------ arrayPos=" + arrayPos + ", this._annotations.length=" + this._annotations.length + " -- setTimelineMarker(ts=|" + ts + "|): srv='" + this._serverName + "', graphName='" + this._fullName + "'.");
		
		this._chartObject.update('none');
		
		// If no 'ts' input... get out of here (with just reseting the timeline-marker
		if (ts === undefined)
			return;

		// Set label: 2018-01-23 19:33:00
		var tsStr1 = moment(ts).format().substring(0, 10);
		var tsStr2 = moment(ts).format().substring(11, 19);
		var labelTsStr = tsStr1 + " " + tsStr2;
		// if it's the same day: Set label: 19:33:00
		if ( moment().format().substring(0,10) === tsStr1)
			labelTsStr = tsStr2;

		// SET timeline-markers in ALL Graphs
		const annotation = {
			id: 'timelineMarker',
			type: 'line',
			scaleID: 'x',
			value: ts,
			adjustScaleRange: false, // annotation plugin 2.x+ would otherwise widen the x-scale (breaks mdc: one day per chart)
			borderColor: 'gray',
			borderWidth: 2,
			borderDash: [2, 2],
			label: {
				display: true,
				content: labelTsStr,
				font: { size: 10 },
				backgroundColor: 'gray',
				position: 'start'
			}
		};
		this._annotations.push(annotation);
		this._chartObject.options.plugins.annotation.annotations = this._annotations;
		this._chartObject.update('none');
//const arrayPos1 = this._annotations.findIndex(item => item['id'] === 'timelineMarker')
//console.log("<<<<<< arrayPos1=" + arrayPos1 + ", this._annotations.length=" + this._annotations.length + " -- setTimelineMarker(ts=|" + ts + "|): srv='" + this._serverName + "', graphName='" + this._fullName + "'.");
	} // end: method

	/**
	 * Is visible in the viewport (any pixel)
	 */
	isInViewport() 
	{
		const rect = this._canvas.getBoundingClientRect();

		// DOMRect { x: 8, y: 8, width: 100, height: 100, top: 8, right: 108, bottom: 108, left: 8 }
		var windowHeight = (window.innerHeight || document.documentElement.clientHeight);
		var windowWidth = (window.innerWidth || document.documentElement.clientWidth);

		// http://stackoverflow.com/questions/325933/determine-whether-two-date-ranges-overlap
		var vertInView = (rect.top <= windowHeight) && ((rect.top + rect.height) >= 0);
		var horInView = (rect.left <= windowWidth) && ((rect.left + rect.width) >= 0);

		return (vertInView && horInView);
//		return (
//			rect.top >= 0 &&
//			rect.left >= 0 &&
//			rect.bottom <= (window.innerHeight || document.documentElement.clientHeight) &&
//			rect.right <= (window.innerWidth || document.documentElement.clientWidth)
//		);
	}

	/**
	 * Called from _graphObserver when graph is "srolled into"
	 */
	enterVisibility()
	{
//		console.log("enterVisibility: name='" + this._fullName + "', this._timelineMarker='" + this._timelineMarker + "'.");
		if (this._timelineMarker !== undefined)
		{
			this.setTimelineMarker(this._timelineMarker);
		}
	}

	setInitialized()     { this._initialized = true; }
	isInitialized()      { return this._initialized; }
                         
	getHeight()          { return this._graphHeight; }
	getServerName()      { return this._serverName; }
	getCmName()          { return this._cmName; }
	getGraphName()       { return this._graphName; }
	getFullName()        { return this._fullName; }
	getGraphLabel()      { return this._graphLabel; }
	getGraphProps()      { return this._graphProps; }
	getGraphCategory()   { return this._graphCategory; }
	getGraphLineProps()  { return this._graphLineProps; }

	getInitStartTime()   { return this._initStartTime;   }
	getInitEndTime()     { return this._initEndTime;     }
	getInitSampleType()  { return this._initSampleType;  }
	getInitSampleValue() { return this._initSampleValue; }
	isMultiDayChart()    { return this._isMultiDayChart; }

	getMaxValue()        { return this._chartObject.options.scales.y.max === undefined ? "" : this._chartObject.options.scales.y.max; }
	getMinValue()        { return this._chartObject.options.scales.y.min === undefined ? "" : this._chartObject.options.scales.y.min; }
	setMaxValue(val)     { this._chartObject.options.scales.y.max = (val !== "" && val !== null) ? parseFloat(val) : undefined; this._chartObject.update(); }
	setMinValue(val)     { this._chartObject.options.scales.y.min = (val !== "" && val !== null) ? parseFloat(val) : undefined; this._chartObject.update(); }

	// Run AFTER load has been completed, so we can make any "adjustments"
	onLoadCompetion()
	{
		this.enableDisableChartLines();
		
		if ( this._markStartTime !== undefined && this._markEndTime !== undefined && this._markStartTime !== '' && this._markEndTime !== '')
		{
			this.setMarkerStartEndTime(this._markStartTime, this._markEndTime);
		}
	}

	/**
	 * Grid line color for the x/y scales (scriptable option): the "zero line" is a bit stronger than the other grid lines.
	 * (Chart.js 2 had 'gridLines.zeroLineColor', which was removed in Chart.js 3)
	 */
	getGridColorFunction()
	{
		const isDark    = (dbxGraphChartSchema() === "dark");
		const lineColor = isDark ? 'rgba(255, 255, 255, 0.2)' : 'rgba(0, 0, 0, 0.1)';
		const zeroColor = isDark ? 'rgba(255, 255, 255, 0.5)' : 'rgba(0, 0, 0, 0.25)';

		return function(context) {
			return (context.tick && context.tick.value === 0) ? zeroColor : lineColor;
		};
	}

	checkForNoDataInChart(chart = this._chartObject)
	{
		// No data is present (write in chart object)
		if (chart.data.datasets.length === 0)
		{
			var ctx      = chart.ctx;
			var width    = chart.width;
			var height   = chart.height
			var labelTxt = 'No data was found. startTime='+this._initStartTime+', endTime='+this._initEndTime;
			//this._chartObject.clear();
			
			//setTimeout(function() { 
				ctx.save();
				ctx.textAlign    = 'center';
				ctx.textBaseline = 'middle';
				ctx.fillStyle    = "#FF7F50";   // coral, #FF7F50, rgb(255,127,80)
				ctx.font         = "16px normal 'Helvetica Nueue'";
				ctx.fillText(labelTxt, width / 2, height / 2);
				ctx.restore();
			//}, 1000);
		}
	}

	buildHtmlAttrGraphLineProps()
	{
		var retStr = "";
		if (this._graphLineProps.hasOwnProperty("showCol") && this._graphLineProps.showCol.length > 0)
		{
			this._graphLineProps.showCol.forEach(function(name)
			{
				retStr += name + ";";
			});
		}
		if (this._graphLineProps.hasOwnProperty("hideCol") && this._graphLineProps.hideCol.length > 0)
		{
			this._graphLineProps.hideCol.forEach(function(name)
			{
				retStr += "-" + name + ";";
			});
		}

		// Remove last ";"
		if (retStr.endsWith(";"))
			retStr = retStr.substring(0, retStr.length-1);

		// if we got data, surround with []
		if (retStr !== "")
			retStr = "[" + retStr + "]";

		return retStr;
	}
	
	// Based on property "_graphLineProps", hide/show specific laines foreach graph...
	// The is specified in the URL. Example: http://gorans.org:8080/graph.html?startTime=4h&sessionName=GORAN_UB3_DS&graphList=CmExecutionTime_TimeGraph[Sorting;Compilation]
	//   - to show only the following 2 lines 'Sorting' and 'Compilation'                                                                               ^^^^^^^^^^^^^^^^^^^^^
	// Inside the brackets: separate the line names with ';' or ','
	//   '-name' hides that line (all other lines stay visible), '+name' or 'name' shows ONLY the listed lines.
	//   The names must match the chart legend label EXACTLY (case sensitive).
	// See: parseGraphEntryName() for the parser.
	enableDisableChartLines()
	{
		var ci = this._chartObject;

		// Disable all lines EXEPT the ones in "_graphLineProps.showCol"
		if (this._graphLineProps.hasOwnProperty("showCol") && this._graphLineProps.showCol.length > 0)
		{
			// Hide ALL 
			ci.data.datasets.forEach(function(dataset, index)
			{
				var meta = ci.getDatasetMeta(index);
				meta.hidden = true;
			});
			// Show specified
			this._graphLineProps.showCol.forEach(function(name)
			{
				var foundLabel = false;
				ci.data.datasets.forEach(function(dataset, index)
				{
					if (name === dataset.label)
					{
						foundLabel = true;
						var meta = ci.getDatasetMeta(index);
						meta.hidden = false;
					}
				});
				if ( ! foundLabel )
					console.log("WARNING: enableDisableChartLines(): show: did NOT find the label '" + name + "'.");
			});
		}

		// Disable all lines in "_graphLineProps.hideCol"
		if (this._graphLineProps.hasOwnProperty("hideCol") && this._graphLineProps.hideCol.length > 0)
		{
			// HIDE specified
			this._graphLineProps.hideCol.forEach(function(name)
			{
				var foundLabel = false;
				ci.data.datasets.forEach(function(dataset, index)
				{
					if (name === dataset.label)
					{
						foundLabel = true;
						var meta = ci.getDatasetMeta(index);
						meta.hidden = true;
					}
				});
				if ( ! foundLabel )
					console.log("WARNING: enableDisableChartLines(): hide: did NOT find the label '" + name + "'.");
			});
		}

		ci.update();
	}

	getTsArraySize()
	{ 
		return this._chartObject.data.labels.length; 
	}

	getTsArray()
	{ 
		return this._chartObject.data.labels; 
	}

	getOldestTs() 
	{ 
		return this._chartObject.data.labels[0]; 
	}

	getNewestTs() 
	{
		let lastPos = this._chartObject.data.labels.length - 1;
		if (lastPos < 0)
			lastPos = 0;
		return this._chartObject.data.labels[lastPos]; 
	}
	
	// Add data comming from SSE (push data from the server)
	addSubscribeData(jsonData)
	{
		if ( ! this.isInitialized() )
		{
			if (this._debug > 0)
				console.log("Subscribe data can not yet be added for "+this._fullName);

			// Or possible add data to a queue that will be read after initial data has been loaded, but for now just "do nothing"
			return;
		}
		this.addData(jsonData);

		//------------------------------------------------------------------------------------------
		// if subscribe is on, then remove records that are older than the subscribed "time span"
		//------------------------------------------------------------------------------------------
		if (this._subscribeAgeInSec > 0 && this._chartObject.data.labels.length > 0)
		{
			// loop on all labels; break when no more values to delete
			for (let d=0; d<this._chartObject.data.labels.length; d++)
			{
				const oldestTs = this._chartObject.data.labels[0];
				const ageInSec = (moment() - oldestTs) / 1000;   // remove milliseconds
				if (this._debug > 1)
					console.log("addSubscribeData(): INFO 'removeOldValues-loop': d="+d+", name='"+this.getFullName()+"', _subscribeAgeInSec="+this._subscribeAgeInSec+", ageInSec="+ageInSec+", oldestTs="+oldestTs);

				if ( ageInSec > this._subscribeAgeInSec)
				{
					if (this._debug > 1)
						console.log("addSubscribeData(): DO-REMOVE 'removeOldValues-loop': d="+d+", name='"+this.getFullName()+"', _subscribeAgeInSec="+this._subscribeAgeInSec+", ageInSec="+ageInSec+", oldestTs="+oldestTs);

					this._chartObject.data.labels.shift();
					for (let dsi=0; dsi<this._chartObject.data.datasets.length; dsi++)
					{
						var ds = this._chartObject.data.datasets[dsi];
						ds.data.shift();
					}

					// if we have timeline-markers older than the "points" we deleted.
					// Remove the annotation
					const arrayPos = this._annotations.findIndex(item => item['id'] === 'timelineMarker')
					if (arrayPos !== -1)
					{
						if (this._annotations[arrayPos].value <= oldestTs)
						{
							if (this._debug > 0)
								console.log("Clearing timeline-marker for graph '"+this._fullName+"' due to time-expire. annotationTs='"+this._annotations[arrayPos].value+"', graphpOldestTs='"+oldestTs+"'.");
							this._annotations.splice(arrayPos, 1); // Remove 1 entry in the array
							this._chartObject.options.plugins.annotation.annotations = this._annotations;
						}
					}
					
				}
				else
				{
					break;
				}
			}
			// Redraw the graph
			// this._chartObject.update(0);
			this._chartObject.update();
		}
	}

	// method: addData()
	addData(jsonData)
	{
		if (_debug > 2)
			console.log("DbxGraph.addData(): jsonData: ", jsonData);
		if (_debug > 0)
			console.log("DbxGraph.addData(): jsonData.length=", jsonData.length);

		for (let i=0; i<jsonData.length; i++) 
		{
			const graph     = jsonData[i];
			// const cmName    = graph["cmName"];
			// const graphName = graph["graphName"];
			// const dpEntry   = graph["data"];
			// const sessionSampleTime = graph["sessionSampleTime"];
			const cmName    = graph.cmName;
			const graphName = graph.graphName;
			const dpEntry   = graph.data;
			const sessionSampleTime = graph.sessionSampleTime;

			const sstDate = moment(sessionSampleTime);

			if ( !(sstDate in this._chartObject.data.labels) ) 
			{
				this._chartObject.data.labels.push(sstDate);
			}
			const pointLabelPos = this._chartObject.data.labels.indexOf(sstDate);

			for (let dpLabel in dpEntry)
			{
				const dpData = dpEntry[dpLabel];

				var ds = undefined;
				for (let dsi=0; dsi<this._chartObject.data.datasets.length; dsi++) 
				{
					const dataset = this._chartObject.data.datasets[dsi];
					if (dataset.label === dpLabel)
						ds = dataset;
				}

				// if dataset can't be found, add it 
				if ( ds === undefined )
				{
					var colorNames = Object.keys(window.chartColors);
					var colorName = colorNames[this._chartObject.data.datasets.length % colorNames.length];
					var newColor = window.chartColors[colorName];

					//console.log("--- ds UNDEFINED i="+i+", cmName="+cmName+", graphName="+graphName+": sessionSampleTime="+sessionSampleTime+", sstDate="+sstDate+", pointLabelPos="+pointLabelPos+", dpLabel="+dpLabel);
					var newDataset = {
						label: dpLabel,             // The label for the dataset which appears in the legend and tooltips
						backgroundColor: newColor,  // The fill color under the line.
						borderColor: newColor,      // The color of the line.
						borderWidth: 2,             // The width of the line in pixels.
						pointRadius: 0,             // The radius of the point shape. If set to 0, the point is not rendered.
						pointHitRadius: 5,          // The pixel size of the non-displayed point that reacts to mouse events.
						fill: false,                // How to fill the area under the line.
						hidden: DbxGraphSettings.isHiddenByDefault(dpLabel), // CPU idle lines start hidden (Graph Settings)
						data: []
					};

					this._chartObject.data.datasets.push(newDataset);
					ds = newDataset;
				}

				ds.data[pointLabelPos] = dpData;

				if (this._debug > 9)
					console.log("    ds.data.push : i="+i+", cmName="+cmName+", graphName="+graphName+", sessionSampleTime="+sessionSampleTime+", sstDate="+sstDate+", pointLabelPos="+pointLabelPos+", dpLabel="+dpLabel+", dpData="+dpData);
			}
		}
		// set small "dots" on the chart lines if there is less than 100 data points
		if (this._chartObject.data.labels.length <= 50)
		{
			var pointRadiusSize = 1;
			if (this._chartObject.data.labels.length <= 25)
				pointRadiusSize = 2;

			// loop all datasets, and set 'pointRadius'
			for (let dsi=0; dsi<this._chartObject.data.datasets.length; dsi++) 
			{
				const dataset = this._chartObject.data.datasets[dsi];
				dataset.pointRadius = pointRadiusSize;
			}
		}
		this.setInitialized();
		this._chartObject.update();

		//-------------------------------------------------------
		// Below is trying to guess how many Legend rows, we had... if to many rows:
		// Make the canvas a bit bigger...
		//-------------------------------------------------------
		var legendLabelPixWidthSum = 0;
		for (let dsi=0; dsi<this._chartObject.data.datasets.length; dsi++) 
		{
			const dataset = this._chartObject.data.datasets[dsi];
			legendLabelPixWidthSum += dataset.label.length * 5; // lets asume that every char is approx 5 pixel wide (for simplicity)
		}
		legendLabelPixWidthSum += this._chartObject.data.datasets.length * 17; // add 17 pixels for each Legend (10 for the squre, and 7 for some spacing)
		const guessedLegendRows = Math.ceil(legendLabelPixWidthSum / this._chartObject.width);
		// console.log("cmName="+this._cmName+", graphName="+this._graphName+", this._chartObject.data.datasets.length="+this._chartObject.data.datasets.length+", legendLabelPixWidthSum="+legendLabelPixWidthSum);
		// console.log("cmName="+this._cmName+", graphName="+this._graphName+", canvas.height="+this._canvas.height+", canvas.width="+this._canvas.width+".");
		// console.log("cmName="+this._cmName+", graphName="+this._graphName+", canvasCtx.canvas.height="+this._canvasCtx.canvas.height+", canvasCtx.canvas.width="+this._canvasCtx.canvas.width+".");
		// console.log("cmName="+this._cmName+", graphName="+this._graphName+", guessedLegendRows="+guessedLegendRows+".");
		if (guessedLegendRows > 1)
		{
			var curHeight = parseInt(this._canvasWrapper.style.height);

			// If less or equal the original height, then grow the canvas a bit
			if (curHeight <= this._graphHeight)
			{
				var newHeight = curHeight + (guessedLegendRows * 17); // Asume every Legend row takes approx 17px

				if (this._debug > 0)
					console.log("---------------------------- cur-Height: "+this._canvasWrapper.style.height+", newHeight="+newHeight+", guessedLegendRows="+guessedLegendRows+", cmName="+this._cmName+", graphName="+this._graphName+".");

				this._canvasWrapper.style.height = newHeight+"px"; // Chart.js resizes the canvas to its wrapper

				if (this._debug > 1)
					console.log("++++++++++++++++++++++++++ check-Height: "+this._canvasWrapper.style.height);
	
				// Simulate a windows resize to redraw the "whole thing"
				// Changed to: do this-at-the-end in function: graphLoadIsComplete()
				// window.dispatchEvent(new Event('resize'));
			}
		}

		if (jsonData.length === 0) 
		{
			//this.checkForNoDataInChart();
			//this._chartFeedback.innerHTML = "<font color='red'>No data was found. startTime="+this._initStartTime+", endTime="+this._initEndTime+"</font>";
		} else {
			this._chartFeedback.innerHTML = "";
			// this._chartFeedback.innerHTML = jsonData.length + " data points in chart";
		}
	}
}



function dbxChartPrintApiHelp()
{
	// alert("Specify 'sessionName=NAME' as a parameter in the URL.");
	// return;
	var _isDark = (_colorSchema === "dark");
	var _css = _isDark ? (
		'  .param-help-wrap { color: #ccc; font-size: 0.95em; margin-top: 6px; }' +
		'  .param-help-table th { background: #1e1e1e; color: #eee; border-bottom: 2px solid #555; }' +
		'  .param-help-table td { border-bottom: 1px solid #3a3a3a; color: #ccc; }' +
		'  .param-help-table tr:nth-child(even) td { background: #252525; }' +
		'  .param-help-table tr:nth-child(odd)  td { background: #1e1e1e; }' +
		'  .param-help-table tr:hover td { background: #2e2e2e; }' +
		'  .param-help-table td:first-child { color: #7ec8e3; }' +
		'  .param-help-table code { background: #333; color: #f0a050; }' +
		'  .param-help-table a { color: #7ec8e3; }'
	) : (
		'  .param-help-wrap { color: #333; font-size: 0.95em; margin-top: 6px; }' +
		'  .param-help-table th { background: #2c5f8a; color: #fff; border-bottom: 2px solid #1a4a70; }' +
		'  .param-help-table td { border-bottom: 1px solid #d0d7de; color: #24292f; }' +
		'  .param-help-table tr:nth-child(even) td { background: #f6f8fa; }' +
		'  .param-help-table tr:nth-child(odd)  td { background: #ffffff; }' +
		'  .param-help-table tr:hover td { background: #eaf0f7; }' +
		'  .param-help-table td:first-child { color: #0550ae; }' +
		'  .param-help-table code { background: #eef1f5; color: #c7380a; }' +
		'  .param-help-table a { color: #0550ae; }'
	);
	var _introColor = _isDark ? '#aaa' : '#666';
	$("#api-feedback").css("color", "red");
	$("#api-feedback").html(
		'<h2>Error: Missing mandatory parameter <code>sessionName</code> and/or <code>graphList</code>.</h2>' +
		'<div style="color:' + _introColor + '; margin-bottom:10px;">Please use the URL parameters described below.</div>' +
		'<style>' +
		'  .param-help-table { border-collapse: collapse; width: 100%; }' +
		'  .param-help-table th { padding: 8px 14px; text-align: left; font-size: 0.95em; letter-spacing: 0.03em; }' +
		'  .param-help-table td { padding: 10px 14px; vertical-align: top; }' +
		'  .param-help-table td:first-child { font-family: monospace; font-size: 1em; font-weight: bold; white-space: nowrap; width: 1%; padding-right: 24px; }' +
		'  .param-help-table code { padding: 1px 4px; border-radius: 3px; font-size: 0.92em; }' +
		'  .param-help-table ul { margin: 4px 0; padding-left: 20px; }' +
		'  .param-help-table li { margin-bottom: 2px; }' +
		_css +
		'</style>' +
		'<div class="param-help-wrap">' +
		'<table class="param-help-table">' +
		'<tr> <th>Parameter Name</th> <th>Description</th> </tr>' +
		'<tr>' + 
			'<td>sessionName</td>' + 
			'<td>Server Name you want to choose graphs for, Note: This can be a comma (,) separated list of server names (all is a shorthand, for all servers)<br>' +
			'This can also be a saved <i>template/profile</i> stored in the DbxTuneCentral database. To get available profiles: <a href="/api/graph/profiles">/api/graph/profiles</a><br>' +
			'Example 1: <code>PROD_A_ASE</code><br>' +
			'Example 2: <code>PROD_A_ASE,PROD_B_ASE</code><br>' +
			'Example 3: <code>someProfileName</code><br>' +
			'Example 4: <code>all</code><br>' +
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>graphList</td>' + 
			'<td>A JSON Object that contains what you want to display graphs for, or a comma separated list of graph names<br>' + 
			'Example 1: <code>[{"srv":"PROD_A_ASE","graph":"CmSummary_aaCpuGraph"},{"srv":"PROD_B_ASE","graph":"CmSummary_aaCpuGraph"}]</code><br>' +
			'Example 2: <code>[{"graph":"CmSummary_aaCpuGraph"},{"graph":"CmSummary_OldestTranInSecGraph"}]</code><br>' +
			'Example 3: <code>all</code> Special word to choose all graph names.<br>' +
			'Example 4: <code>CmSummary_aaCpuGraph,CmSummary_OldestTranInSecGraph</code> only the 2 graphs specified in the comma separeted list.<br>' +
			'Note 1: Available SRV_NAME(S) or "sessions" can be fetched using: <a href="/api/sessions">/api/sessions</a><br>' +
			'Note 2: Name of graph(s) for a SERVER can be fetched using: <a href="/api/graphs?sessionName=replace-me-with-a-SRV_NAME-from-note-1">/api/graphs?sessionName=replace-me-with-a-SRV_NAME-from-note-1</a><br>' +
			'Note 3: If the "srv":"SRV_NAME" is specified (as in example 1). the <code>sessionName</code> parameter wont have to be specified<br>' +
			'Note 4: If only "graph":"CmName_graphName" is specified (as in example 2), or "all" (as in example 3). the <code>sessionName</code> parameter has to be specified, and if you specify more that one server, the graph(s) will be displayed for all servers<br>' +
			'Note 5: If a comma separated list is specified (as in example 4). the <code>sessionName</code> parameter has to be specified.<br>' +
			'<br>' +
			'<b>Choosing which chart lines to display</b><br>' +
			'Any graph name can be followed by a <code>[...]</code> specification, which decides what chart lines (series) that will be visible.<br>' +
			'Example 5: <code>CmOsMpstat_MpSum[idlePct]</code> show <b>only</b> the line <code>idlePct</code><br>' +
			'Example 6: <code>CmOsMpstat_MpSum[-idlePct]</code> show <b>everything except</b> the line <code>idlePct</code><br>' +
			'Example 7: <code>CmXxx_graph1[+line1;-line2],CmXxx_graph2[-line3]</code> combine it, per graph<br>' +
			'Note 6: Inside the brackets: separate the line names with <code>;</code> or <code>,</code><br>' +
			'Note 7: A line name prefixed with <code>-</code> is <b>hidden</b> (all other lines stay visible). A line name prefixed with <code>+</code> (or with no prefix at all) means: show <b>only</b> the listed lines.<br>' +
			'Note 8: The line names must match the chart legend labels <b>exactly</b> (this is case sensitive).<br>' +
			'Note 9: In a strictly valid URL, a <code>%</code> in a line name should be written as <code>%25</code>, for example: <code>CmOsIostat_UtilPctGraph[-%25 Idle Time]</code>. A "raw" <code>%</code> is tolerated (it is no longer an error that stops all graphs from beeing loaded).<br>' +
			'Note 10: The <code>[...]</code> specification can also be used in a JSON object (as in example 1 and 2), and in a <i>Graph Profile</i> stored in the DbxCentral database. In a JSON object you may instead specify it as an object: <code>{"graph":"CmOsMpstat_MpSum", "graphLineProps":{"hideCol":["idlePct"]}}</code><br>' +
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>startTime</td>' + 
			'<td>A start time from when to show graphs.<br>' + 
			'This can be specified in various formats.<br>' + 
			'<ul>' + 
			'  <li>120m - Start time 120 minutes from current time</li>' + 
			'  <li>2h - Start time 2 hours from current time</li>' + 
			'  <li>1d - 1 day (24 hours) from current time</li>' + 
			'  <li>2018-02-18 18:00 - A Specififc date in time</li>' + 
			'</ul>' + 
			'<b>default:</b> 2h<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>endTime</td>' + 
			'<td>A end time.<br>' + 
			'This can be specified in various formats.<br>' + 
			'<ul>' + 
			'  <li>120m - 120 minutes from the start time</li>' + 
			'  <li>2h - 2 hours from the start time</li>' + 
			'  <li>1d - 1 day (24 hours) from the start time</li>' + 
			'  <li>now - Current time</li>' + 
			'  <li>2018-02-18 23:30 - A Specififc date in time</li>' + 
			'</ul>' + 
			'<b>default:</b> 2h<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>markTime</td>' + 
			'<td>Mark a time in the timeline, where you want to look, (also implies that we are going into history mode)<br>' + 
			'Format: YYYY-mm-dd HH:MM:SS<br>' + 
			'<b>default:</b> none<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>markStartTime</td>' + 
			'<td>Draw a gray area over the chart to indicate a period of interest. (both: markStartTime and markEndTime needs to be specified)<br>' + 
			'Format: YYYY-mm-dd HH:MM:SS<br>' + 
			'<b>default:</b> none<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>markEndTime</td>' + 
			'<td>Draw a gray area over the chart to indicate a period of interest. (both: markStartTime and markEndTime needs to be specified)<br>' + 
			'Format: YYYY-mm-dd HH:MM:SS<br>' + 
			'<b>default:</b> none<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' +
			'<td>mdc</td>' + 
			'<td>Multi Day Chart<br>' + 
			'If you want to compare several charts in the "time line".<br>' + 
			'Lets say you want to compare 2 hours for the whole week (or more) to see any differences.<br>' + 
			'The easiest way to get a MultiDayChart is to right click on a chart and choose "Open this graph (last # days) in new tab".<br>' + 
			'Here is a couple of examples.<br>' + 
			'<ul>' + 
			'  <li>IO Summary for last 7 days, 2 hours every day.<br>' +
			'  <code>graph.html?sessionName=GORAN_UB3_DS&startTime=2h&graphList=CmSummary_aaReadWriteGraph&mdc=-7</code></li>' + 
			'  <li>CPU and IO Summary from 2019-02-01 11:00 and 3 days forward, 4 hours every day, 1 chart per row<br>' +
			'  <code>graph.html?sessionName=GORAN_UB3_DS&startTime=2019-02-01 11:00&graphList=CmSummary_aaCpuGraph,CmSummary_aaReadWriteGraph&mdc=3&endTime=4h&gcols=1</code></li>' + 
			'  <li>All default charts, for last 5 days, last 2 hours every day, 5 charts per row (one day per column in the chart view)<br>' +
			'  <code>graph.html?sessionName=GORAN_UB3_DS&startTime=2h&mdc=4&gcols=5</code></li>' + 
			'</ul>' + 
			'<b>default:</b> not enabled<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' +
			'<td>mdcp</td>' + 
			'<td>Multi Day Chart <b>Pivot</b><br>' + 
			'Just how you do the Graph Layout! (graphs first, or days first)<br>' + 
			'<ul>' + 
			'  <li>false - First: Loop on graph names, Then: Loop on mdc-days    </li>' +
			'  <li>true  - First: Loop on mdc-days,    Then: Loop on graph names </li>' +
			'</ul>' + 
			'<b>default:</b> false<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' +
			'<td>mdcwd</td>' + 
			'<td>Multi Day Chart <b>Week Day</b><br>' + 
			'If you just want some day of the week to be part of the "mdc/Multi Day Chart"<br>' + 
			'This is a comma separated list of numbers.<br>' + 
			'Where: 1=Monday, 2=Tuesday, 3=Wednesday, 4=Thursday, 5=Friday, 6=Saturday, 7=Sunday<br>' + 
			'<b>default:</b> 1,2,3,4,5,6,7 (all days)<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>debug</td>' + 
			'<td>How much "debug" messages we want to print to the "console.log". <br>' +
			'This is a integer from 0-10<br>' + 
			'<b>default:</b> 2h<br>' + 
			'</td>' +
		'</tr>' +
		'<tr>' + 
			'<td>gheight</td>' + 
			'<td>Minimum Height in pixels for the graphs<br>' + 
			'<b>default:</b> 200<br>' + 
			'</td>' +
		'</tr>' +
		'<tr>' + 
			'<td>gwidth</td>' + 
			'<td>Minimum Width in pixels for the graphs<br>' + 
			'<b>default:</b> 650<br>' + 
			'</td>' +
		'</tr>' +
		'<tr>' + 
			'<td>gcols</td>' + 
			'<td>Number of graph columns. This is an automatic way to set gwidth. It just takes current browser width, divides it with <code>gcols</code>, then sets <code>gwidth</code> to that value.<br>' + 
			'<b>default:</b> not specified, meaning: it depends on your current browser size, but normally from 1 to 3<br>' + 
			'<b>Note:</b> if <code>gorder=srv</code> and <code>gcols</code> is not specified, then <code>gcols</code> is set to the number of graphs (one row per server)<br>' + 
			'</td>' +
		'</tr>' +
		'<tr>' + 
			'<td>gorder</td>' + 
			'<td>In what order the graphs are laid out when you have several servers in <code>sessionName</code><br>' + 
			'<ul>' + 
			'  <li><code>graph</code> - Grouped by graph: <code>graph1:SRV1, graph1:SRV2, graph2:SRV1, graph2:SRV2</code></li>' + 
			'  <li><code>srv</code> - Grouped by server: <code>SRV1:graph1, SRV1:graph2, SRV2:graph1, SRV2:graph2</code></li>' + 
			'</ul>' + 
			'Servers are ordered as in <code>sessionName</code> and graphs as in <code>graphList</code><br>' + 
			'Example: <code>graph.html?sessionName=SRV1,SRV2&graphList=CmSummary_aaCpuGraph,CmSummary_aaReadWriteGraph&gorder=srv</code><br>' + 
			'<b>default:</b> not specified, meaning: graphs from <code>graphList</code> are grouped by graph, otherwise as the server delivers them<br>' + 
			'</td>' +
		'</tr>' +
		'<tr>' + 
			'<td>cs</td>' + 
			'<td>Color Schema: <b>no longer used</b> (ignored). Light/dark is chosen in the navbar (Auto = follow the operating system)<br>' + 
			'</td>' +
		'</tr>' +
		'<tr>' + 
			'<td>sampleType</td>' + 
			'<td>Data point about the graph can be fetched by different "methods".<br>' + 
			'Here are the methods:<br>' + 
			'<ul>' + 
			'  <li>ALL - Get all data points</li>' + 
			'  <li>AUTO - Uses a automatic formula, normally uses ALL, if there are to many data-points in the sample intervall, then switch over to: MAX_OVER_SAMPLES or MIN_OVER_SAMPLES</li>' + 
			'  <li>MAX_OVER_SAMPLES - Get MAX values over X number of data points</li>' + 
			'  <li>MIN_OVER_SAMPLES - Get MIN values over X number of data points</li>' + 
			'  <li>MAX_OVER_MINUTES - Get MAX values over X minutes of data points</li>' + 
			'  <li>MIN_OVER_MINUTES - Get MIN values over X minutes of data points</li>' + 
			'  <li>AVG_OVER_MINUTES - Get AVERAGE values over X minutes of data points</li>' + 
			'  <li>SUM_OVER_MINUTES - Get SUM values over X minutes of data points</li>' + 
			'</ul>' + 
			'<b>default:</b> AUTO<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' + 
			'<td>sampleValue</td>' + 
			'<td>Used by <code>sampleType</code> <br>' + 
			'    NOTE: this is a <b>number</b>... sampleValue=360 (for XXX_OVER_SAMPLES) or sampleValue=10 (for XXX_OVER_MINUTES)' + 
			'<ul>' + 
			'  <li>ALL - <code>sampleValue</code> <b>will not be used.</b></li>' + 
			'  <li>AUTO - <code>sampleValue</code> <b>will not be used.</b></li>' + 
			'  <li>sampleValue=360   for: MAX_OVER_SAMPLES - A number value...</li>' + 
			'  <li>sampleValue=360   for: MIN_OVER_SAMPLES - A number value...</li>' + 
			'  <li>sampleValue=10    for: MAX_OVER_MINUTES - A number value... like: 10 for ten minutes</li>' + 
			'  <li>sampleValue=10    for: MIN_OVER_MINUTES - A number value... like: 10 for ten minutes</li>' + 
			'  <li>sampleValue=10    for: AVG_OVER_MINUTES - A number value... like: 10 for ten minutes</li>' + 
			'  <li>sampleValue=10    for: SUM_OVER_MINUTES - A number value... there are 60 minutes in one hour, and 1440 minutes in one day</li>' + 
			'</ul>' + 
			'<b>default:</b> ""<br>' + 
			'</td>' + 
		'</tr>' +
		'<tr>' +
			'<td>openShowplanViewer</td>' +
			'<td>Auto-open the Showplan Viewer dialog when the page loads.<br>' +
			'Value: <code>1</code><br>' +
			'Example: <code>openShowplanViewer=1</code><br>' +
			'<b>default:</b> not set<br>' +
			'</td>' +
		'</tr>' +
		'<tr>' +
			'<td>openQueryStore</td>' +
			'<td>Auto-open the Query Store panel when the page loads (SQL Server only).<br>' +
			'Value: <code>1</code><br>' +
			'Example: <code>openQueryStore=1</code><br>' +
			'<b>default:</b> not set<br>' +
			'</td>' +
		'</tr>' +
		'<tr>' +
			'<td>openCounterDetails<br><i>(alias: cd)</i></td>' +
			'<td>Auto-open the Counter Details panel when the page loads.<br>' +
			'<ul>' +
			'  <li><code>openCounterDetails=1</code> — just open the panel</li>' +
			'  <li><code>openCounterDetails=CmName</code> — open the panel <b>and</b> navigate to the tab for that CM (e.g. <code>CmOpenDatabases</code>)</li>' +
			'</ul>' +
			'The short alias <code>cd</code> is equivalent: <code>cd=1</code> or <code>cd=CmOpenDatabases</code><br>' +
			'<b>default:</b> not set<br>' +
			'</td>' +
		'</tr>' +
		'</table>' +
		'<div style="margin-top:12px; color:#aaa;">Example: &nbsp;<code>http://dbxtune.company.com:8080/graph.html?sessionName=PROD_A_ASE&amp;startTime=2h&amp;subscribe=true</code></div>' +
		'</div>'
	);
}


/**
 * Split a 'graphList' string on ',' but NOT on commas that are inside [ ... ]
 * "CmA_g1[a,b],CmB_g2" --> [ "CmA_g1[a,b]", "CmB_g2" ]
 * @param {*} str 
 */
function splitGraphListEntries(str)
{
	var entries   = [];
	var current   = "";
	var inBracket = false;

	for (let i = 0; i < str.length; i++)
	{
		const c = str.charAt(i);

		if      (c === '[')                { inBracket = true;  current += c; }
		else if (c === ']')                { inBracket = false; current += c; }
		else if (c === ',' && ! inBracket) { entries.push(current); current = ""; }
		else                               { current += c; }
	}
	entries.push(current);

	return entries;
}

/**
 * Parse ONE graph entry, which may have a "chart line specification" appended: CmXxx_graphName[ ... ]
 * Inside the brackets: separate the line names with ';' or ',' 
 *   '-name' hides that chart line (everything else stays visible)
 *   '+name' or 'name' shows ONLY the listed chart lines
 * Example: CmXxx_graph1[+line1;-line2], CmXxx_graph2[-line2], CmXxx_graph3[line1,line2]
 * 
 * @param {*} str A graph name, with or without a "[...]" specification
 * @returns {graph:"CmXxx_graphName", graphLineProps:{hideCol:[], showCol:[]}}
 */
function parseGraphEntryName(str)
{
	var graphName = (str === undefined || str === null) ? "" : ("" + str).trim();

	// Plain graph name (no specifications/properties)
	if ( ! graphName.includes("[") )
		return { graph: graphName, graphLineProps: {} };

	// First copy/separate the: graphName and then properties into two different variables
	const startPos = graphName.indexOf("[");
	var   endPos   = graphName.lastIndexOf("]");

	if (endPos < startPos)
	{
		console.log("WARNING: parseGraphEntryName(): Missing end bracket ']' in '" + graphName + "'. Using everything after '[' as the chart line specification.");
		endPos = graphName.length;
	}

	const tmpStrGraphName  = graphName.substring(0, startPos).trim();
	const tmpStrGraphProps = graphName.substring(startPos + 1, endPos);

	if (_debug > 0)
		console.log("parseGraphEntryName(): tmpStrGraphName='" + tmpStrGraphName + "', tmpStrGraphProps='" + tmpStrGraphProps + "'.");

	// Parse the specification into a "Object" holding: hideCol[] and showCol[]
	const tmpGraphPropArr = tmpStrGraphProps.split(/[;,]/);
	var   tmpGraphPropObj = { hideCol:[], showCol:[] }; // empty Object

	for (let i=0; i<tmpGraphPropArr.length; i++) 
	{
		const tmpPropEntry = tmpGraphPropArr[i].trim();

		if (tmpPropEntry === "")
			continue; // just a trailing or double separator, for example: [line1;]

		if (tmpPropEntry.startsWith("-"))
			tmpGraphPropObj.hideCol.push(tmpPropEntry.substring(1).trim()); // Remove the '-' char
		else if (tmpPropEntry.startsWith("+"))
			tmpGraphPropObj.showCol.push(tmpPropEntry.substring(1).trim()); // Remove the '+' char
		else
			tmpGraphPropObj.showCol.push(tmpPropEntry);
	}

	return { graph: tmpStrGraphName, graphLineProps: tmpGraphPropObj };
}

/**
 * Normalize a "graph profile", so that the "[...]" chart line specification can be used
 * in ALL places where a graph name can be specified:
 *   - graphList=CmXxx_graph[-line1]                                (comma separated list in the URL)
 *   - graphList=[{"graph":"CmXxx_graph[-line1]"}]                  (JSON object in the URL)
 *   - a "Graph Profile" stored in the DbxCentral database          (JSON object from /api/graph/profiles)
 * 
 * An entry that already holds an explicit "graphLineProps" object is left untouched.
 * 
 * @param {*} graphProfile Array of {srv:"...", graph:"..."} objects (changed in place)
 */
function normalizeGraphProfile(graphProfile)
{
	if ( ! Array.isArray(graphProfile) )
		return graphProfile;

	for (let i=0; i<graphProfile.length; i++) 
	{
		const entry = graphProfile[i];

		if (entry === null || typeof entry !== 'object')
			continue;

		if (typeof entry.graph !== 'string')
			continue;

		// Do NOT overwrite an explicitly specified "graphLineProps" object
		if (typeof entry.graphLineProps === 'object' && entry.graphLineProps !== null)
		{
			entry.graph = entry.graph.trim();
			continue;
		}

		const parsed = parseGraphEntryName(entry.graph);

		entry.graph          = parsed.graph;
		entry.graphLineProps = parsed.graphLineProps;
	}

	return graphProfile;
}

//window.onload = function() 
function dbxTuneLoadCharts(destinationDivId)
{
	// get query string parameter
	const sessionName    = getParameter("sessionName");
	var   graphList      = getParameter("graphList");
	var   startTime      = getParameter("startTime",     "2h");
	var   endTime        = getParameter("endTime",       "");
	var   markTime       = getParameter("markTime",      "");               // Mark this time in the timeline (also implies that we are going into history mode)
	var   markStartTime  = getParameter("markStartTime", "");               // Start time for an area of interest
	var   markEndTime    = getParameter("markEndTime",   "");               // End time for an area of interest
	var   multiDayChart  = getParameter("mdc",           "");
	var   mdcPivot       = getParameter("mdcp",          false);
	var   mdcWeekDays    = getParameter("mdcwd",         "1,2,3,4,5,6,7");
	var   subscribe      = getParameter("subscribe",     false);
	const debug          = getParameter("debug",         0);
	const gheight        = getParameter("gheight",       200);
	const gwidth         = getParameter("gwidth",        650);
	const gorder         = getParameter("gorder",        "");               // Graph layout order: srv = SRV:graph, graph = graph:SRV
	const sampleType     = getParameter("sampleType",    "");
	const sampleValue    = getParameter("sampleValue",   "");
	const colorSchema    = dbxGraphColorSchema();
	const openSpvParam   = getParameter("openShowplanViewer", "");
	const openQsParam    = getParameter("openQueryStore",     "");
	const openCdParam    = getParameter("openCounterDetails", "") || getParameter("cd", "");

	_debug = debug;
	_colorSchema = colorSchema;

	console.log("Passed sessionName="          + sessionName);
	console.log("Passed graphList="            + graphList);
	console.log("Passed startTime="            + startTime);
	console.log("Passed endTime="              + endTime);
	console.log("Passed markTime="             + markTime);
	console.log("Passed markStartTime="        + markStartTime);
	console.log("Passed markEndTime="          + markEndTime);
	console.log("Passed mdc="                  + multiDayChart); // Multi Day Chart
	console.log("Passed mdcp="                 + mdcPivot);      // Multi Day Chart - Pivot
	console.log("Passed mdcwd="                + mdcWeekDays);   // Multi Day Chart - WeekDays
	console.log("Passed colorSchema="          + colorSchema);
	console.log("Passed gorder="               + gorder);
	console.log("Passed openShowplanViewer="     + openSpvParam);
	console.log("Passed openQueryStore="         + openQsParam);
	console.log("Passed openCounterDetails/cd="  + openCdParam);

	if (subscribe === "false")
		subscribe = false;

	// turn subscribe off if 'endTime' is present
	if (endTime !== "")
		subscribe = false;

	// turn subscribe off if 'markTime' is present
	if (markTime !== "")
		subscribe = false;

	// Set the global variable
	_subscribe = subscribe;

	var loadAllGraphs = false;
	if (graphList !== undefined && graphList === "all")
	{
		loadAllGraphs = true;
		graphList = undefined;
	}
	if (graphList !== undefined && graphList === "default")
	{
		graphList = undefined; // This will load "System default selected graphs"
	}

	window.addEventListener("resize", function() { console.log("received-resize-event"); });

	// Print HELP and EXIT
	if ( sessionName == null && graphList == null)
	{
		dbxChartPrintApiHelp();
		return;
	}

	// Extract MultiDayChart info from "startTime": which may look like "[5]2h" or "[5]2019-02-01 10:00"
	// if "startTime" starts with [], then put that value inside the [] into multiDayChart... and remove the [] content from startTime
//	var startTimeHasMdcSpec = startTime.match(/\[(.*?)\]/);
//	if (startTimeHasMdcSpec)
//	{
//		multiDayChart = startTimeHasMdcSpec[1];
//		startTime     = startTime.replace(/\[(.*?)\]/, "");
//
//		console.log("startTime has MultiDayChart Spec, setting new values for: multiDayChart="+multiDayChart+", startTime="+startTime);
//	}

	// startTime: 2019-02-03+18:00  --- remove the +
	if (startTime.match("^[0-9][0-9][0-9][0-9][-][0-9][0-9][-][0-9][0-9][+]"))
		startTime = startTime.replace("+", " ");

	// endTime: 2019-02-03+18:00  --- remove the +
	if (endTime.match("^[0-9][0-9][0-9][0-9][-][0-9][0-9][-][0-9][0-9][+]"))
		endTime = endTime.replace("+", " ");

	// markTime: 2019-02-03+18:00  --- remove the +
	if (markTime.match("^[0-9][0-9][0-9][0-9][-][0-9][0-9][-][0-9][0-9][+]"))
		markTime = markTime.replace("+", " ");

	// markStartTime: 2019-02-03+18:00  --- remove the +
	if (markStartTime.match("^[0-9][0-9][0-9][0-9][-][0-9][0-9][-][0-9][0-9][+]"))
		markStartTime = markStartTime.replace("+", " ");

	// markEndTime: 2019-02-03+18:00  --- remove the +
	if (markEndTime.match("^[0-9][0-9][0-9][0-9][-][0-9][0-9][-][0-9][0-9][+]"))
		markEndTime = markEndTime.replace("+", " ");

	// Check the startTime
	// If it's a valid data, if not it might be some strange chars, which can be removed
	//if ( ! moment(startTime).isValid() )
	//{
	//}


	// add MultiDayChart to "startTimeArr"
	// Even if NO MultiDayChart, then add 1 entry to "startTimeArr"
	var startTimeArr = [];
	console.log(">>>>>>>>>>>>>>>>>>>>> multiDayChart=|"+multiDayChart+"|.");
	if (multiDayChart === "") // NO mdc, then push "current" time
	{
		startTimeArr.push( startTime );
	}
	else
	{
		// subscribe is not supported in MultiDayChart
		_subscribe = false;
		
		// Check the startTime
		// If it's a valid data, if not then try to figure out if it's '2h' or similar
		if ( moment(startTime).isValid() )
		{
			if (_debug > 0)
				console.log(">>>>>>>>>>>>>>>>>>>>> startTime: VALID");

			if (endTime === "")
				endTime = "2h";
		}
		else
		{
			if (_debug > 0)
				console.log(">>>>>>>>>>>>>>>>>>>>> startTime: --not-a-valid-YYYY-MM-DD hh:mm-- startTime=|"+startTime+"|");

			var multiplier = 60;
			var localStartTime = startTime;
			if (localStartTime.match("^[0-9]+[mhdlMHDL]$")) // If value starts with a number and ends with m, h, d  m=minutes, h=hour, d=day
			{
				var lastChar = localStartTime.substring(localStartTime.length-1).toLowerCase();
				if ("m" === lastChar) multiplier = 0;       // Minutes
				if ("h" === lastChar) multiplier = 60;      // Hours
				if ("d" === lastChar) multiplier = 60 * 24; // Days
	
				localStartTime = localStartTime.substring(0, localStartTime.length-1);
			}
			var inMinutes = parseInt(localStartTime) * multiplier; 
			if (isNaN(inMinutes))
				inMinutes = 120;

			endTime	  = startTime; // Set end time to '2h' or whatever the startTime was before it was parsed
			startTime = moment().subtract(inMinutes, "minutes").format("YYYY-MM-DD HH:mm");
		}

		var multiDayChartDays = parseInt(multiDayChart); 
		if (isNaN(multiDayChartDays))
		{
			console.log("Can't parse multiDayChart='"+multiDayChart+"', into a number. Using 7 has hard coded value.");
			multiDayChartDays = -7;
		}
		
		// if TODAY and multiDayChartDays is Positive number then make it a negative number
		if (moment(startTime).isSame(moment(), 'day') && multiDayChartDays > 0)
		{
			multiDayChartDays = -Math.abs(multiDayChartDays); // positive to negative number
		}

		// use startTmp endTmp in a loop later on
		// for NEGATIVE NUMBER: move START back in time, and set END to passed
		// for POSITIVE NUMBER: move START to "startTime" and END to number of days
		var startTmp = moment(startTime);
		var endTmp   = moment(startTime);
		if (multiDayChartDays < 0)
		{
			if (_debug > 0)
				console.log(">>>>>>>>>>>>>>>>>>>>> MDC - NEGATIVE: "+multiDayChartDays);

			startTmp = startTmp.add(multiDayChartDays, 'days');
			endTmp   = moment(startTime);
		}
		else
		{
			if (_debug > 0)
				console.log(">>>>>>>>>>>>>>>>>>>>> MDC - POSITIVE: "+multiDayChartDays);

			endTmp   = startTmp.add(multiDayChartDays, 'days');
			startTmp = moment(startTime);
			
			// Do NOT display dates AFTER today
			if ( endTmp.isAfter(moment()) )
			{
				endTmp = moment();
				console.log("NOTE: altering end-time to '"+endTmp+"', due to overrunning current day.");
			}
		}

		if (_debug > 0)
			console.log(">>>>>>>>>>>>>>>>>>>>> startTmp=|"+startTmp.format("YYYY-MM-DD HH:mm")+"|, endTmp=|"+endTmp.format("YYYY-MM-DD HH:mm")+"|, startTime=|"+startTime+"|, endTime=|"+endTime+"|");

		var mdcWeekDaysArr = mdcWeekDays.split(",").map(Number);
		
		// Add entries to: startTimeArr
		while (startTmp.isSameOrBefore(endTmp))
		{
			var dayOfWeekNumber = startTmp.isoWeekday(); // make it into string
			if (mdcWeekDaysArr.includes(dayOfWeekNumber))
				startTimeArr.push( startTmp.format("YYYY-MM-DD HH:mm") );
			else
				console.log("MultiDayChart: Skipping '"+startTmp.format("YYYY-MM-DD")+"', dayOfWeekNumber="+dayOfWeekNumber+", since it's NOT part of the desired days '"+mdcWeekDaysArr+"' you want to include in the graphs.", mdcWeekDaysArr);

			// next day...
			startTmp = startTmp.add(1, 'days');
		}
	}
	if (_debug > 0)
		console.log(">>>>>>>>>>>>>>>>>>>>> startTimeArr:", startTimeArr);
	
	// Remove old data in graphs when subscribing to data. This is the age for when to remove < 0 == do not remove
	var subscribeAgeInSec = -1;
	if (_subscribe)
	{
		var multiplier = 60;
		var localStartTime = startTime;
		if (localStartTime.match("^[0-9]+[mhdlMHDL]$")) // If value starts with a number and ends with m, h, d  m=minutes, h=hour, d=day
		{
			var lastChar = localStartTime.substring(localStartTime.length-1).toLowerCase();
			if ("m" === lastChar) multiplier = 60;           // Minutes
			if ("h" === lastChar) multiplier = 60 * 60;      // Hours
			if ("d" === lastChar) multiplier = 60 * 60 * 24; // Days

			localStartTime = localStartTime.substring(0, localStartTime.length-1);
		}
		subscribeAgeInSec = parseInt(localStartTime) * multiplier; 
		if (isNaN(subscribeAgeInSec))
			subscribeAgeInSec = -1;
	}
	if (_debug > 0)
		console.log("subscribe="+subscribe+", subscribeAgeInSec="+subscribeAgeInSec);

	// Set the window/tab title name
	document.title = sessionName;

	// Get availabe graphs for this SERVER/SessionName
	// - create <div id='fullGraphName'>  <canvas id='canvas_fullGraphName'> </canvas>  <div>
	// - create a chart object
	// After this we do a new AJAX to get initial data for each graph

	// TODO: The below should be fetched from the database based on the 'user name' or 'session/template name'
	//       also the JSON format will look differently
	var graphProfile = [];
	// var graphProfile = [ 
	// 	{graph : 'CmSummary_aaCpuGraph'}, 
	// 	{graph : 'CmSummary_OldestTranInSecGraph'},
	// 	{graph : 'CmSummary_SumLockCountGraph'},
	// 	{graph : 'CmSummary_BlockingLocksGraph'},
	// 	{graph : 'CmProcessActivity_BatchCountGraph'}, 
	// 	{graph : 'CmProcessActivity_ExecTimeGraph'},
	// 	{graph : 'CmSpidWait_spidClassName'}, 
	// 	{graph : 'CmSpidWait_spidWaitName'},
	// 	{graph : 'CmExecutionTime_TimeGraph'},
	// 	{graph : 'CmSysLoad_EngineRunQLengthGraph'},
	// 	{graph : 'CmStatementCache_RequestPerSecGraph'},
	// 	{graph : 'CmOsIostat_IoWait'},
	// 	{graph : 'CmOsUptime_AdjLoadAverage'}
	// ];

	if (graphList === undefined)
	{
		//---------------------------------------------------
		// Get: 
		//---------------------------------------------------
		let url = '/api/graph/profiles?name='+sessionName;
		if (_debug > 0)
			console.log("AJAX Call: "+url);
		$("#api-feedback").html("Loading Graphs PROFILES from url: "+url);

		$.ajax(
		{
			url: url,
			type: 'get',
			async: false,   // (async: true = do it in the background)
			success: function(data, status) 
			{
				if (data === "")
					console.log("No profile was found in the db... continuing...");
				else
				{
					try {
						const jsonResp = JSON.parse(data);
						if (_debug > 4)
							console.log("JSON PARSED DATA: ", jsonResp);
		
						graphProfile = jsonResp;
					} catch (error) {
						console.log("Problems Persing the JSON profile fetched from db.");
					}
				}
			},
			error: function(xhr, desc, err) 
			{
				console.log(xhr);
				console.log("Details: " + desc + "\nError: " + err);
				$("#api-feedback").html("<strong>ERROR Details:</strong> " + desc + "<br /><strong>Error:</strong> " + err + "<br /><strong>ResponseText:</strong> " + xhr.responseText + "<br />");
				$("#api-feedback").css("color", "red");
			}
		}); // end ajax call
	}
	else
	{
		console.log("Using 'graphList' as 'graphProfile': graphList='"+graphList+"'.");
		graphList = graphList.trim();

		// This is a JSON Object, so parse it
		if (graphList.startsWith("[") || graphList.startsWith("{"))
		{
			try {
				graphProfile = JSON.parse(graphList);
			} catch (error) {
				console.log("Parsing 'graphList' Error: " + error);
				$("#api-feedback").html('Error parsing "graphList". <br>Expected value is a JSON object.<br>Your input: <code>'+graphList+'</code><br>Example: <code>graphList=[{"srv":"GORAN_UB3_DS","graph":"CmSummary_OldestTranInSecGraph"},{"srv":"GORAN_UB2_DS","graph":"CmSummary_OldestTranInSecGraph"}]</code><br>or: <code>graphList=all</code><br>or: <code>graphList=name1,name2</code>');
				$("#api-feedback").css("color", "red");
				return;
			}
		}
		else // Try to read it as a comma separated list and create a graphProfile
		{
			// Note: split on ',' but NOT on commas inside a "[...]" chart line specification
			let graphNameArr = splitGraphListEntries(graphList);
			graphProfile = [];
			for (let i=0; i<graphNameArr.length; i++) 
			{
				var graphEntry = {};

				// Parse: "CmXXX_graph1" or "CmXXX_graph1[+line1;-line2]" or "CmXXX_graph1[line1,line2]"
				const parsedEntry = parseGraphEntryName(graphNameArr[i]);

				graphEntry.graph          = parsedEntry.graph;
				graphEntry.graphLineProps = parsedEntry.graphLineProps;

				// Add the object to the profile
				graphProfile.push(graphEntry);
			}
		}
	}

	// Make the "[...]" chart line specification work from ALL sources:
	//  - the comma separated 'graphList' (already parsed above, this is a no-op for those entries)
	//  - a JSON 'graphList' in the URL
	//  - a "Graph Profile" fetched from the DbxCentral database
	normalizeGraphProfile(graphProfile);

	if (_debug > 0)
		console.log("graphProfile="+graphProfile, graphProfile);

	//---------------------------------------------------
	// create a list of SERVERS (from the profile) that we will need to get GraphInformation about:
	//---------------------------------------------------
	// const serverList = [];
	if (sessionName !== undefined)
	{
		// "all", go and get all server names from DbxCentral
		if (sessionName === "all" || sessionName === "ALL")
		{
			$.ajax(
			{
				url: "api/sessions",
				type: 'get',
				async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)
					
				success: function(data, status) 
				{
					// console.log("RECEIVED DATA: "+data);
					var jsonResp = JSON.parse(data);
						
					for (var i=0; i<jsonResp.length; i++) {
						var entry = jsonResp[i];
			
						_serverList.push(entry.serverName);
					}
				},
				error: function(xhr, desc, err) 
				{
					console.log(xhr);
					console.log("Details: " + desc + "\nError: " + err);
				}
			}); // end: ajax call
		}
		else
		{
			// Take the input parameter(s) and put them into global_serverList
			_serverList = sessionName.split(",");
		}
	}

	for (let i=0; i<graphProfile.length; i++) 
	{
		if ( ! graphProfile[i].hasOwnProperty("srv") )
			continue;

		const serverName = graphProfile[i].srv;

		if (_serverList.indexOf(serverName) == -1)
			_serverList.push(serverName);
	}
	console.log("Unique Server List: "+_serverList);

	// Notify other modules that _serverList is now fully populated.
	// dbxGraphQueryStore.js (and others) listen for this to do early server-type detection.
	if (typeof GraphBus !== 'undefined')
		GraphBus.emit('server-list-ready', { serverList: _serverList });

	// If the Showplan Viewer was requested via URL param, auto-open it once
	// dbxShowplan.js has had time to inject its modals (800 ms delay).
	if (openSpvParam === '1') {
		setTimeout(function() {
			if (typeof window.openShowplanViewer === 'function') window.openShowplanViewer();
		}, 800);
	}

	// If Counter Details was requested via URL param, open the panel immediately.
	if (openCdParam && typeof cmDetailOpenWithCm === 'function')
		cmDetailOpenWithCm(openCdParam);

	// If the Query Store panel was requested via URL param, auto-open it once
	// the page has finished loading (600 ms delay).
	if (openQsParam === '1') {
		setTimeout(function() {
			if (typeof queryStoreToggle === 'function') queryStoreToggle();
		}, 600);
	}

	// Set the window/tab title name
	document.title = _serverList;


	//---------------------------------------------------
	// LOAD "graph information" from all servers: 
	// Then create graph objects that are stuffed in _graphMap
	//---------------------------------------------------
	// var url = '/api/graphs?sessionName='+sessionName;
	var url = '/api/graphs?sessionName='+_serverList;
	if (_debug > 0)
		console.log("AJAX Call: "+url);
	$("#api-feedback").html("Loading Graphs NAMES from url: "+url);

	$.ajax(
	{
		url: url,
		type: 'get',
//		async: false,   // (async: true = do it in the background)
		success: function(data, status) 
		{
			const jsonResp = JSON.parse(data);
			if (_debug > 4)
				console.log("JSON PARSED DATA: ", jsonResp);

			// In what order should the graphs be created/loaded
			let createOrder = createGraphLoadOrder(graphProfile, jsonResp, loadAllGraphs);

			// gorder: srv   = SRV1:g1, SRV1:g2, SRV2:g1, SRV2:g2 ...
			//         graph = g1:SRV1, g1:SRV2, g2:SRV1, g2:SRV2 ...
			// Servers are ordered as in 'sessionName', graphs as in 'graphList' (sort is stable)
			if (gorder === "srv" || gorder === "graph")
			{
				const graphOrder = [...new Set(createOrder.map(e => e.tableName))];
				const srvCmp     = (a, b) => _serverList.indexOf(a.serverName) - _serverList.indexOf(b.serverName);
				const graphCmp   = (a, b) => graphOrder.indexOf(a.tableName)   - graphOrder.indexOf(b.tableName);
				createOrder.sort((a, b) => gorder === "srv" ? (srvCmp(a, b) || graphCmp(a, b)) : (graphCmp(a, b) || srvCmp(a, b)));

				// gorder=srv without 'gcols': one row per server (gcols = number of graphs per server)
				if (gorder === "srv" && getParameter("gcols") === undefined)
				{
					const graphsPerSrv = {};
					createOrder.forEach(e => graphsPerSrv[e.serverName] = (graphsPerSrv[e.serverName] || 0) + 1);

					let gcols = Math.max(...Object.values(graphsPerSrv));
					if ( mdcPivot === false )
						gcols = gcols * startTimeArr.length; // Normal mdc layout: each graph is repeated for every day

					const autoGwidth = $(window).width() / gcols -10;
					console.log("Graph layout: gorder=srv and no 'gcols', setting gcols="+gcols+", gwidth="+autoGwidth);
					$('#'+destinationDivId).css({
						"--cols-size-sm": "minmax("+autoGwidth+"px, 1fr)",
						"--cols-size-md": "minmax("+autoGwidth+"px, 1fr)",
						"--cols-size-lg": "minmax("+autoGwidth+"px, 1fr)",
						"--cols-size-xl": "minmax("+autoGwidth+"px, 1fr)"
					});
				}
			}

			if ( mdcPivot === false)
			{
				console.log("Graph layout: mdcPivot="+mdcPivot+", ---Normal--- layout. First=graphList, Then=startTimeArr/mdc");
			
				for(let i = 0; i < createOrder.length; i++) 
				{
					const entry = createOrder[i];
					
					//const initStartTime   = startTime;
					const initEndTime     = endTime;
					const initSampleType  = sampleType;
					const initSampleValue = sampleValue;
					const isMultiDayChart = startTimeArr.length > 1;

					// loop the Multi Day Chart (at least 1 entry in this array)
					for(let s = 0; s < startTimeArr.length; s++)
					{
						var startTimeEntry = startTimeArr[s];
						
						// Create graph object
						const dbxGraph = new DbxGraph(
							destinationDivId,  // put it in "div" that has id
							entry.serverName,
							entry.cmName,
							entry.graphName,
							entry.graphLabel,
							entry.graphProps,
							entry.graphCategory,
							entry.percentGraph,
							entry.graphLineProps,
							subscribeAgeInSec,
							gheight,
							gwidth,
							debug,
							startTimeEntry,
							initEndTime,
							initSampleType,
							initSampleValue,
							isMultiDayChart,
							markStartTime,
							markEndTime
						);

						// add it to the global list/map
						_graphMap.push(dbxGraph);
						
						// Add it to the observer instance
						_graphObserver.observe(dbxGraph._chartDiv);
					}
				} // end: for loop
			}
			else
			{
				console.log("Graph layout: mdcPivot="+mdcPivot+", ---PIVOT--- layout. First=startTimeArr/mdc, Then=graphList");

				// loop the Multi Day Chart (at least 1 entry in this array)
				for(let s = 0; s < startTimeArr.length; s++)
				{
					var startTimeEntry = startTimeArr[s];
						
					for(let i = 0; i < createOrder.length; i++) 
					{
						const entry = createOrder[i];
						
						//const initStartTime   = startTime;
						const initEndTime     = endTime;
						const initSampleType  = sampleType;
						const initSampleValue = sampleValue;
						const isMultiDayChart = startTimeArr.length > 1;

						// Create graph object
						const dbxGraph = new DbxGraph(
							destinationDivId,  // put it in "div" that has id
							entry.serverName,
							entry.cmName,
							entry.graphName,
							entry.graphLabel,
							entry.graphProps,
							entry.graphCategory,
							entry.percentGraph,
							entry.graphLineProps,
							subscribeAgeInSec,
							gheight,
							gwidth,
							debug,
							startTimeEntry,
							initEndTime,
							initSampleType,
							initSampleValue,
							isMultiDayChart,
							markStartTime,
							markEndTime
						);

						// add it to the global list/map
						_graphMap.push(dbxGraph);
					} // end: for loop
				}
			}

			//-------------------------------------------------------------------
			// Load initial data for each of the created graphs in: _graphMap	
			//-------------------------------------------------------------------
			loadDataForGraph(0);

		},
		error: function(xhr, desc, err) 
		{
			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
			$("#api-feedback").html("<strong>ERROR Details:</strong> " + desc + "<br /><strong>Error:</strong> " + err + "<br /><strong>ResponseText:</strong> " + xhr.responseText + "<br />");
			$("#api-feedback").css("color", "red");
		}
	}); // end ajax call
	// $("#api-feedback").html("SUCCESS: Graphs NAMES.");

} // end: function


/**
 * Get the DbxGraph object from the global array by its graph "div"
 * (the graph name is NOT unique: the same graph is shown once per server, and once per day in a Multi Day Chart)
 * 
 * @param {*} div    The graph div (the element the context menu was opened on)
 * @returns The DbxGraph Object
 */
function getGraphByDiv(div)
{
	for(var i=0; i<_graphMap.length; i++)
	{
		const dbxGraph = _graphMap[i];
		if (dbxGraph._chartDiv === div)
			return dbxGraph;
	}
	return null;
}

/**
 * create a object with the correct order that the graphs should be created/loaded
 * 
 * @param {*} graphProfile    Any profileObject from the "dbxcentral-db" or as a url parameter
 * @param {*} graphObjects    All available graph objects available for the specified server(s)
 * @param {*} loadAllGraphs   if we should just load everything...
 * @returns In what order the graphs sould be created/loaded
 */
function createGraphLoadOrder(graphProfile, graphObjects, loadAllGraphs)
{
	if (_debug >= 1)
		console.log("createGraphLoadOrder(graphProfile, graphObjects, loadAllGraphs): called with...", graphProfile, graphObjects, loadAllGraphs);

	if (loadAllGraphs)
		return graphObjects;

	// This is what will be returned from this function
	const retData = [];

	// If NO graph profile, return graphObjects with graphObjects.visibleAtStartup == true
	if (graphProfile === undefined || graphProfile.length === 0)
	{
		for(let i = 0; i < graphObjects.length; i++) 
		{
			const entry = graphObjects[i];
			let addThisGraph = false;

			// show: visibleAtStartup
			if ( entry.visibleAtStartup === true )
				addThisGraph = true;

			// show: User defined Counter Model
			if ( ! entry.cmName.startsWith("Cm") )
				addThisGraph = true;
				
			if ( addThisGraph )
				retData.push(entry);
		}

		if (_debug >= 1)
			console.log("createGraphLoadOrder(graphProfile, graphObjects, loadAllGraphs): returns(no-profile): ", retData);

		return retData; // <<<<----<<<<----<<<<---- RETURN <<<<----<<<<----<<<<----<<<<----
	}


	// We HAVE a profile, then: only add graphs within the profile
	for(let i = 0; i < graphProfile.length; i++) 
	{
		const fullGraphName  = graphProfile[i].graph;
		const graphLineProps = graphProfile[i].graphLineProps;
		var   serverList = [];
		
		if (graphProfile[i].hasOwnProperty("srv"))
		{
			// possibly parse comma separated list into array
			serverList = graphProfile[i].srv.split(",");
			//serverList.push(graphProfile[i].srv);
		}
		else
		{
			serverList = _serverList; // use all Servers from the GLOBAL serverList (which is sessionName=SRV[,SRV2])
		}
		//console.log("serverList.length="+serverList.length+", serverList=|"+serverList+"|", serverList);

		for(let j = 0; j < graphObjects.length; j++) 
		{
			const entry = graphObjects[j];
			
			for(let k = 0; k < serverList.length; k++) 
			{
				const serverName = serverList[k];
				//console.log("entry.tableName=|"+entry.tableName+"|, fullGraphName=|"+fullGraphName+"|, entry.serverName=|"+entry.serverName+"|, serverName=|"+serverName+"|, entry:", entry);

				if (entry.tableName === fullGraphName && entry.serverName === serverName) 
				{
					entry.graphLineProps = graphLineProps;
					retData.push(entry);
				}
			}
		}
	}

	if (_debug >= 1)
		console.log("createGraphLoadOrder(graphProfile, graphObjects, loadAllGraphs): returns: ", retData);

	return retData;
} // end: function


/**
 * Load a graph (or actually load "all" graphs that are in the _graphMap)
 * - At the end this function calls itself with the next index in the _graphMap
 * - When there are no-more-graphs-to-load we call: graphLoadIsComplete()
 * 
 * @param {*} indexToLoad 
 * @param {*} startTime 
 * @param {*} endTime 
 * @param {*} sampleType 
 * @param {*} sampleValue 
 */
function loadDataForGraph(indexToLoad)
{
	if (indexToLoad >= _graphMap.length)
		return;

	const dbxGraph = _graphMap[indexToLoad];

	const serverName  = dbxGraph.getServerName();
	const cmName      = dbxGraph.getCmName();
	const graphName   = dbxGraph.getGraphName();
	const startTime   = dbxGraph.getInitStartTime();
	const endTime     = dbxGraph.getInitEndTime();
	const sampleType  = dbxGraph.getInitSampleType();
	const sampleValue = dbxGraph.getInitSampleValue();

	const url         = '/api/graph/data?sessionName='+serverName+'&cmName='+cmName+'&graphName='+graphName+"&startTime="+startTime+"&endTime="+endTime+"&sampleType="+sampleType+"&sampleValue="+sampleValue;

	$("#api-feedback").html("Loading: "+(indexToLoad+1)+"/"+_graphMap.length+" - "+serverName+" - "+cmName+"_"+graphName);
	if (_debug > 0)
		console.log("AJAX Call: "+url);

	// $( "#progressbar" ).html(i+'% - START - cmName='+cmName+', graphName='+graphName);
	// $('#progressBar').css('width', '0%');
	$.ajax(
	{
		url: url,
		type: 'get',
		// async: false,   // to call it one by one (async: true = spawn away a bunch of them in the background)
		
		success: function(data, status) 
		{
			// console.log("RECEIVED DATA: "+data);
			var jsonResp = JSON.parse(data);
			
			console.time('dbxGraph.addData:: cmName='+cmName+', graphName='+graphName+', startTime='+startTime+', endTime='+endTime);
			dbxGraph.addData(jsonResp);
			console.timeEnd('dbxGraph.addData:: cmName='+cmName+', graphName='+graphName+', startTime='+startTime+', endTime='+endTime);

			// Do stuff after a graph has been loaded
			dbxGraph.onLoadCompetion();
			
			if (_debug > 0)
				console.log('DONE: loading data for cmName='+cmName+', graphName='+graphName);

			// Also do this if error happened, otherwise we wont load anymore data
			const pct = Math.round( (indexToLoad+1) / _graphMap.length * 100);
			$('#progressBar').css('width', pct+'%');
			$('#progressBar').html(pct+'%');
			// $('#progressDiv').html("Done loading: "+cmName+' - '+graphName);
			if (pct === 100)
			{
				graphLoadIsComplete();
			}
			else
			{
				// Load next GRAPH in 1 ms
				setTimeout( loadDataForGraph(indexToLoad + 1), 1);
			}
		},
		error: function(xhr, desc, err) 
		{
			console.log(xhr);
			console.log("Details: " + desc + "\nError: " + err);
			$("#feedback_"+cmName+"_"+graphName).html("<strong>ERROR Details:</strong> " + desc + "<br /><strong>Error:</strong> " + err + "<br /><strong>ResponseText:</strong> " + xhr.responseText + "<br />");
//				$("#api-feedback").html("<strong>ERROR Details:</strong> " + desc + "<br /><strong>Error:</strong> " + err + "<br /><strong>ResponseText:</strong> " + xhr["responseText"] + "<br />");
//				$("#dialog-tab-prevReviewNote").html("<strong>ERROR Details:</strong> " + desc + "<br /><strong>Error:</strong> " + err + "<br /><strong>ResponseText:</strong> " + xhr["responseText"] + "<br />");
//				$("#dialog-tab-prevReviewNote").css("color", "red");

			// Also do this if error happened, otherwise we wont load anymore data
			const pct = Math.round( (indexToLoad+1) / _graphMap.length * 100);
			$('#progressBar').css('width', pct+'%');
			$('#progressBar').html(pct+'%');
			// $('#progressDiv').html("Done loading: "+cmName+' - '+graphName);
			if (pct === 100)
			{
				graphLoadIsComplete();
			}
			else
			{
				// Load next GRAPH in 1 ms
				setTimeout( loadDataForGraph(indexToLoad + 1), 1);
			}
		}
	}); // end: ajax call
}

/** 
 * Call when all graphs has been initially loaded
*/
function graphLoadIsComplete()
{
	$('#progressDiv').hide();
	$("#api-feedback").html("Loaded "+(_graphMap.length)+" Graphs.");

	// Check if we got any alarms that are active
	alarmPanelLiveRefresh(null);

	// Keep alarm badge + auto-open alive even in history mode (WebSocket is closed there).
	// Run every 30s independently of the subscribe data-push cycle.
	window.setInterval(function() { alarmPanelLiveRefresh(null); }, 30 * 1000);

	// Update various info in NavBar: like First/Last time stamp
	updateNavbarInfo();

	setTimeout(function(){ $('#dbx-feedback').hide(); }, 3000); // hide after 10s

	// Simulate a windows resize to redraw the "whole thing" (so that graphs that was "grown" in height gets "redrawn")
	//window.dispatchEvent(new Event('resize'));
	//setTimeout(function(){ window.dispatchEvent(new Event('resize')); }, 500);

	// Since the above 'window.dispatchEvent(new Event('resize'));' didn't work... 
	// Resize all graph object to make them the correct size (if number of labels is to many, the "add" method resizes the div, but the graph objects still needs the "refresh" at the end)
	for(var i=0; i<_graphMap.length; i++)
	{
		const dbxGraph = _graphMap[i];
		dbxGraph._chartObject.resize();
	}

	/* If we have 'markTime' then ebale historical mode, and set the position in the timeline */
	var markTime = getParameter("markTime");
	if (markTime !== undefined)
	{
		dbxHistoryAction();
		dbxHistoryAction(markTime);
	}
	else
	{
		// A fixed 'endTime' (no markTime) also means we're looking at a historical
		// range — subscribe is already forced off for this case (see dbxTuneLoadCharts).
		// Enter history mode so the timeline slider is available; leaving momentTs
		// undefined lands the slider at the end of the range (existing default behavior).
		var endTime = getParameter("endTime", "");
		if (endTime !== "")
			dbxHistoryAction();
	}

//	var markStartTime = getParameter("markStartTime");
//	var markEndTime   = getParameter("markEndTime");
//	if ( markStartTime !== undefined && markEndTime !== undefined && markStartTime !== '' && markEndTime !== '')
//	{
//		for(var i=0; i<_graphMap.length; i++)
//		{
//			const dbxGraph = _graphMap[i];
//
//			dbxGraph.setMarkerStartEndTime(markStartTime, markEndTime);
//		}
//	}

	if (_debug > 0)
		console.log("DONE: loading ALL data...");
}

/** 
 * update various NavBar Information
*/
function updateNavbarInfo()
{
	if (_graphMap.length === 0)
	{
		console.log("updateNavbarInfo: nothing todo - _graphMap.length="+_graphMap.length);
		return;
	}

	// var oldestTs = 'unknown'; // getOldestTs() { return this._chartObject.data.labels[0]; }
	// var newestTs = 'unknown'; // getNewestTs() { return this._chartObject.data.labels[this._chartObject.data.labels.length-1]; }

	// Loop all graphs and get oldest newest timestamps
	var oldestTs = _graphMap[0].getOldestTs();
	var newestTs = _graphMap[0].getNewestTs();
	for(var i=0; i<_graphMap.length; i++)
	{
		const dbxGraph = _graphMap[i];

		//console.log("GRAPH_LOOP: oldestTs: "+oldestTs+", newestTs: "+newestTs);

		oldestTs = dbxMinDt(oldestTs, dbxGraph.getOldestTs());
		newestTs = dbxMaxDt(newestTs, dbxGraph.getNewestTs());
	}

	// if we got oldestTs...
	if (typeof oldestTs !== 'undefined') 
	{
		$("#dbx-start-time").html(oldestTs.format("YYYY-MM-DD HH:mm"));
		$("#dbx-end-time"  ).html(newestTs.format("YYYY-MM-DD HH:mm"));

		// today: only print HH:MM, else: YYYY-MM-DD HH:mm
		if (moment(oldestTs).isSame(moment(), 'day') && moment(newestTs).isSame(moment(), 'day'))
			$('#dbx-report-range span').html(oldestTs.format('HH:mm') + ' - ' + newestTs.format('HH:mm'));
		else
			$('#dbx-report-range span').html(oldestTs.format('YYYY-MM-DD HH:mm') + ' - ' + newestTs.format('YYYY-MM-DD HH:mm'));

		var hourDiff = Math.round(newestTs.diff(oldestTs, 'hours', true));
		$("#dbx-sample-time").html(hourDiff+"h");
		

		console.log("oldestTs: "+oldestTs+" ["+oldestTs.format("YYYY-MM-DD HH:mm:ss")+"], newestTs: "+newestTs+" ["+newestTs.format("YYYY-MM-DD HH:mm:ss")+"], hourDiff="+hourDiff);
	}
	// window.dispatchEvent(new Event('resize'));
}


/**
 * dbxAlarm.js  — Alarm-related UI components for DbxCentral
 * Shared between index.html, graph.html, and any future alarm-displaying pages.
 *
 * Dependencies: jQuery, Bootstrap modal, moment (timestamp formatting),
 *               Font Awesome icons, dbxcentral.utils.js (provides escHtml)
 *
 * On DOMReady this script injects the three alarm modal dialogs into <body>
 * (if not already present) so pages do not need to duplicate that HTML.
 */

// ── Modal HTML injection ────────────────────────────────────────────────────

$(function()
{
	// Extended Description viewer
	if ($('#dbx-view-extDescTable-dialog').length === 0) {
		$('body').append([
			"<div class='modal fade' id='dbx-view-extDescTable-dialog' tabindex='-1' role='dialog'",
			"     aria-labelledby='dbx-view-extDescTable-dialog' aria-hidden='true'>",
			"  <div class='modal-dialog modal-dialog-centered mw-100 w-75' role='document'>",
			"    <div class='modal-content'>",
			"      <div class='modal-header'>",
			"        <h5 class='modal-title'>",
			"          <b><span id='dbx-view-extDescTable-label'></span></b>",
			"          <span id='dbx-view-extDescTable-objectName'></span>",
			"        </h5>",
			"        <button type='button' class='btn-close' data-bs-dismiss='modal' aria-label='Close'>",
			"        </button>",
			"      </div>",
			"      <div class='modal-body' style='overflow-x:auto;'>",
			"        <div class='scroll-tree' style='width:3000px;'>",
			"          <div id='dbx-view-extDescTable-content' class='dbx-view-extDescTable-content'></div>",
			"        </div>",
			"      </div>",
			"      <div class='modal-footer'>",
			"        <button type='button' class='btn btn-secondary' data-bs-dismiss='modal'>Close</button>",
			"      </div>",
			"    </div>",
			"  </div>",
			"</div>"
		].join('\n'));
	}

	// Alarm detail viewer
	if ($('#dbx-view-alarmView-dialog').length === 0) {
		$('body').append([
			"<div class='modal fade' id='dbx-view-alarmView-dialog' tabindex='-1' role='dialog'",
			"     aria-labelledby='dbx-view-alarmView-dialog' aria-hidden='true'>",
			"  <div class='modal-dialog modal-dialog-centered mw-100 w-75' role='document'>",
			"    <div class='modal-content'>",
			"      <div class='modal-header'>",
			"        <h5 class='modal-title'>",
			"          <b><span id='dbx-view-alarmView-label'></span></b>",
			"          <span id='dbx-view-alarmView-objectName'></span>",
			"        </h5>",
			"        <button type='button' class='btn-close' data-bs-dismiss='modal' aria-label='Close'>",
			"        </button>",
			"      </div>",
			"      <div class='modal-body' style='overflow-x:auto;overflow-y:auto;max-height:55vh;'>",
			"        <div class='scroll-tree' style='width:3000px;'>",
			"          <div id='dbx-view-alarmView-content' class='dbx-view-alarmView-content'></div>",
			"        </div>",
			"      </div>",
			"      <div class='modal-footer'>",
			"        <button type='button' class='btn btn-secondary' data-bs-dismiss='modal'>Close</button>",
			"      </div>",
			"    </div>",
			"  </div>",
			"</div>"
		].join('\n'));
	}

	// Alarm mute/unmute dialog
	if ($('#alarm-mute-dialog').length === 0) {
		$('body').append([
			"<div class='modal fade' id='alarm-mute-dialog' tabindex='-1' role='dialog'>",
			"  <div class='modal-dialog modal-md' role='document' style='margin-top:70px;'>",
			"    <div class='modal-content'>",
			"      <div class='modal-header' id='alarm-mute-dialog-header'",
			"           style='background:#1e2d40;color:#e8edf2;padding:10px 16px;'>",
			"        <h5 class='modal-title' id='alarm-mute-dialog-title' style='font-size:0.95rem;'>",
			"          <i class='fa fa-bell-slash' style='color:#f0ad4e;margin-right:6px;'></i> Mute Alarm",
			"        </h5>",
			"        <button type='button' class='btn-close btn-close-white' data-bs-dismiss='modal' aria-label='Close'></button>",
			"      </div>",
			"      <div class='modal-body' style='font-size:0.85rem;padding:16px 20px;'>",
			"        <div id='alarm-mute-info'",
			"             style='background:#f8f9fa;border:1px solid #dee2e6;border-radius:6px;",
			"                    padding:9px 12px;margin-bottom:14px;font-size:0.8rem;'></div>",
			"        <div id='alarm-mute-existing' style='display:none;margin-bottom:14px;'>",
			"          <label style='font-weight:600;font-size:0.8rem;color:#495057;'>Muted by</label>",
			"          <div id='alarm-mute-existing-info'",
			"               style='background:#f8f9fa;border:1px solid #dee2e6;border-radius:5px;",
			"                      padding:8px 12px;font-size:0.8rem;'></div>",
			"        </div>",
			"        <div id='alarm-mute-reason-section'>",
			"          <label style='font-weight:600;font-size:0.8rem;color:#495057;margin-bottom:3px;display:block;'>",
			"            Reason for muting <span style='color:#dc3545;'>*</span>",
			"          </label>",
			"          <textarea id='alarm-mute-reason' rows='3'",
			"            style='width:100%;border:1px solid #ced4da;border-radius:5px;",
			"                   padding:7px 10px;font-size:0.82rem;resize:vertical;'",
			"            placeholder='e.g. Known issue - batch job running until 14:00'></textarea>",
			"          <div style='display:flex;align-items:center;gap:10px;margin-top:10px;'>",
			"            <label style='margin:0;font-weight:600;font-size:0.8rem;white-space:nowrap;'>Auto-unmute after:</label>",
			"            <select id='alarm-mute-expires'",
			"                    style='font-size:0.8rem;border:1px solid #ced4da;border-radius:4px;padding:3px 8px;'>",
			"              <option value='0'>Never (permanent)</option>",
			"              <option value='1'>1 hour</option>",
			"              <option value='2'>2 hours</option>",
			"              <option value='4' selected>4 hours</option>",
			"              <option value='8'>8 hours</option>",
			"              <option value='12'>12 hours</option>",
			"              <option value='24'>24 hours</option>",
			"              <option value='eod'>End of day</option>",
			"              <option value='eow'>End of week</option>",
			"              <option value='168'>7 days</option>",
			"            </select>",
			"          </div>",
			"        </div>",
			"        <div style='margin-top:12px;font-size:0.75rem;color:#6c757d;'>",
			"          <i class='fa fa-user'></i> As: <strong id='alarm-mute-user'>anonymous</strong>",
			"        </div>",
			"      </div>",
			"      <div class='modal-footer' style='padding:10px 16px;'>",
			"        <button type='button' class='btn btn-secondary btn-sm' data-bs-dismiss='modal'>Cancel</button>",
			"        <button type='button' class='btn btn-success btn-sm' id='alarm-unmute-btn'",
			"                style='display:none;' onclick='alarmMuteSubmit(\"unmute\")'>",
			"          <i class='fa fa-bell'></i> Unmute Alarm",
			"        </button>",
			"        <button type='button' class='btn btn-warning btn-sm' id='alarm-mute-btn'",
			"                onclick='alarmMuteSubmit(\"mute\")'>",
			"          <i class='fa fa-bell-slash'></i> Mute Alarm",
			"        </button>",
			"      </div>",
			"    </div>",
			"  </div>",
			"</div>"
		].join('\n'));
	}

	// ── Modal event handlers ────────────────────────────────────────────────

	$('#dbx-view-extDescTable-dialog').on('show.bs.modal', function(e) {
		if (!e.relatedTarget) return;
		var data = $(e.relatedTarget).data();
		$('#dbx-view-extDescTable-objectName', this).text(data.objectname || '');
		$('#dbx-view-extDescTable-content',    this).html(data.tooltip   || '');
		$('#dbx-view-extDescTable-label',      this).html(data.label     || '');
		$('#dbx-view-extDescTable-dialog').animate({ scrollTop: 0 }, 'slow');
	});

	$('#dbx-view-alarmView-dialog').on('show.bs.modal', function(e) {
		if (!e.relatedTarget) return; // programmatic call via alarmDetailShowModal() — content already set
		var data = $(e.relatedTarget).data();
		$('#dbx-view-alarmView-objectName', this).text(data.objectname || '');
		$('#dbx-view-alarmView-content',    this).html('Formatting the Alarm Message&hellip;');
		$('#dbx-view-alarmView-label',      this).html(data.label      || '');
		$.ajax({
			url:         '/api/alarm/formatter',
			type:        'post',
			data:        JSON.stringify(data.tooltip),
			contentType: 'application/json; charset=utf-8',
			success: function(resp) { $('#dbx-view-alarmView-content').html(resp); },
			error:   function(xhr)  { $('#dbx-view-alarmView-content').html(xhr.responseText); }
		});
		$('#dbx-view-alarmView-dialog').animate({ scrollTop: 0 }, 'slow');
	});
});

// ── Tooltip div helpers ─────────────────────────────────────────────────────

function createExtDescTableToolTipDiv(data, label)
{
	var div = document.createElement('div');
	div.innerHTML = '&nbsp;';
	div.setAttribute('title',       'Click to Open Dialog...');
	div.setAttribute('data-bs-toggle', 'modal');
	div.setAttribute('data-bs-target', '#dbx-view-extDescTable-dialog');
	div.setAttribute('data-objectname', '');
	div.setAttribute('data-tooltip', data);
	div.setAttribute('data-label',   label);
	return div;
}

function createAlarmInfoToolTipDiv(data, label)
{
	var div = document.createElement('div');
	div.innerHTML = '&nbsp;';
	div.setAttribute('title',       'Click to Open Dialog...');
	div.setAttribute('data-bs-toggle', 'modal');
	div.setAttribute('data-bs-target', '#dbx-view-alarmView-dialog');
	div.setAttribute('data-objectname', '');
	div.setAttribute('data-tooltip', data);
	div.setAttribute('data-label',   label);
	return div;
}

// ── Dark modal theme helper ─────────────────────────────────────────────────

function _dbxModalApplyDark($modal)
{
	var isDark = $('body').hasClass('cs-dark') || $('body').hasClass('dark')
		|| document.documentElement.getAttribute('data-theme') === 'dark'
		|| window._colorSchema === 'dark';
	$modal.find('.modal-content').toggleClass('dbx-modal-dark', isDark);
}

// ── Alarm detail modal ──────────────────────────────────────────────────────

/**
 * Open #dbx-view-alarmView-dialog and populate it via /api/alarm/formatter.
 * Works in both index.html and graph.html.
 */
function alarmDetailShowModal(rowJson)
{
	var $modal = $('#dbx-view-alarmView-dialog');
	if ($modal.length === 0) return;

	var topZ = (window._dbxTopZ || 910) + 200;
	$modal.css('z-index', topZ);
	setTimeout(function() { $('.modal-backdrop').css('z-index', topZ - 1); }, 30);
	_dbxModalApplyDark($modal);

	$('#dbx-view-alarmView-label').text('Alarm Detail');
	$('#dbx-view-alarmView-objectName').text('');
	$('#dbx-view-alarmView-content').html('<em style="color:#777">Formatting&hellip;</em>');
	$modal.modal('show');

	// The formatter only knows about AlarmEntry fields, so mute info (added by AlarmActiveController) is rendered here
	var row = null;
	try { row = JSON.parse(rowJson); } catch (e) { /* ignore */ }
	var muteHtml = (row && row.isMuted)
		? '<div style="border:1px solid #f0ad4e;background:#fff8e1;color:#212529;border-radius:4px;padding:8px 10px;margin-bottom:12px;font-size:0.85rem;">'
			+ '<div style="font-weight:600;margin-bottom:4px;"><i class="fa fa-bell-slash" style="color:#f0ad4e;margin-right:6px;"></i>This alarm is muted</div>'
			+ _alarmMuteInfoHtml(row)
			+ '</div>'
		: '';

	$.ajax({
		url:         '/api/alarm/formatter',
		type:        'post',
		data:        rowJson,
		contentType: 'application/json; charset=utf-8',
		success: function(data) { $('#dbx-view-alarmView-content').html(muteHtml + data); },
		error:   function(xhr)  { $('#dbx-view-alarmView-content').html(muteHtml + (xhr.responseText || 'Error formatting alarm.')); }
	});
}

// ── Alarm table row/cell callbacks ──────────────────────────────────────────

/**
 * TR callback for alarm tables made by jsonToTable() — severity row-class + muted dimming + click-to-detail.
 * Used by the old (hidden) #active-alarms bar in graph.html; the Alarm Panel has its own table (_alarmRenderTable).
 */
var alarmTrCallback = function(tr, row)
{
	var sev = (row.severity || '').toUpperCase();
	if      (sev === 'ERROR'   || sev === 'CRITICAL') tr.className += ' alarm-row-error';
	else if (sev === 'WARNING')                        tr.className += ' alarm-row-warning';
	else if (sev === 'INFO'    || sev === 'NOTICE')    tr.className += ' alarm-row-info';

	if (row.isMuted) {
		tr.style.opacity    = '0.45';
		tr.style.setProperty('--bs-table-bg-type', '#f8f9fa');  // BS5.3 .table cells hide a <tr> background
	}

	tr.style.cursor = 'pointer';
	tr.title = 'Click to view full alarm details';
	var rowJson = JSON.stringify(row);
	tr.addEventListener('click', function(e) {
		if ($(e.target).closest('[data-bs-toggle="modal"]').length > 0) return;
		alarmDetailShowModal(rowJson);
	});
};

/**
 * TD callback for alarm tables made by jsonToTable() — mute button, severity/action badges,
 * string truncation, timestamp formatting. See alarmTrCallback.
 */
var alarmTdCallback = function(td, metaData, cellContent, rowData)
{
	// Mute / unmute button on the alarmId cell
	if (metaData.columnName === 'alarmId') {
		var muteLabel = rowData.isMuted ? '<i class="fa fa-bell"></i>' : '<i class="fa fa-bell-slash"></i>';
		var muteStyle = rowData.isMuted ? 'background:#6c757d;color:#fff;' : '';
		var btn = document.createElement('button');
		btn.innerHTML = muteLabel;
		btn.title     = rowData.isMuted ? 'Unmute alarm' : 'Mute alarm';
		btn.style.cssText = 'font-size:0.68rem;padding:1px 5px;border-radius:3px;border:1px solid #adb5bd;cursor:pointer;margin-right:5px;' + muteStyle;
		btn.setAttribute('data-bs-toggle', 'modal');
		(function(row) {
			btn.addEventListener('click', function(e) {
				e.stopPropagation();
				alarmShowMuteDialog(row);
			});
		})(rowData);
		td.insertBefore(btn, td.firstChild);
	}

	// Truncate long strings (not timestamp columns)
	var ALARM_TRUNC = 120;
	if (typeof cellContent === 'string' && cellContent.length > ALARM_TRUNC
			&& !(metaData.columnName || '').endsWith('Time'))
	{
		var plain = cellContent.replace(/<[^>]+>/g, '').trim();
		td.textContent = plain.substring(0, ALARM_TRUNC) + '\u2026';
		td.title       = plain.substring(0, 300);
	}

	// Boolean → checkbox image
	if (typeof cellContent === 'boolean') {
		td.innerHTML = '';
		td.className = cellContent ? 'image-checked' : 'image-unchecked';
	}

	// Special tooltip columns (alarmInfo / extendedDescription)
	if (metaData.columnName === 'alarmInfo' && rowData.hasOwnProperty('alarmInfo') && cellContent === true)
		td.appendChild(createAlarmInfoToolTipDiv(JSON.stringify(rowData), 'Alarm Info'));
	if (metaData.columnName === 'hasExtDesc' && rowData.hasOwnProperty('hasExtDesc') && cellContent === true)
		td.appendChild(createExtDescTableToolTipDiv(rowData.extendedDescription, 'Extended Description'));
	if (metaData.columnName === 'hasLastExtDesc' && rowData.hasOwnProperty('hasLastExtDesc') && cellContent === true)
		td.appendChild(createExtDescTableToolTipDiv(rowData.lastExtendedDescription, 'Last Extended Description'));

	// Severity → Bootstrap badge
	if (metaData.columnName === 'severity') {
		var sev = String(cellContent || '').toUpperCase();
		var cls = (sev === 'ERROR' || sev === 'CRITICAL') ? 'danger' : sev === 'WARNING' ? 'warning' : 'info';
		td.innerHTML = '<span class="badge text-bg-' + cls + '">' + escHtml(String(cellContent)) + '</span>';
	}

	// Action → Bootstrap badge
	if (metaData.columnName === 'action') {
		var act    = String(cellContent || '').toUpperCase();
		var actCls = act === 'CANCEL' ? 'success' : 'danger';
		td.innerHTML = '<span class="badge text-bg-' + actCls + '">' + escHtml(String(cellContent)) + '</span>';
	}

	// Timestamp columns → YYYY-MM-DD HH:mm:ss
	if (metaData.columnName && metaData.columnName.endsWith('Time') && cellContent && typeof moment !== 'undefined') {
		var m = moment(cellContent);
		if (m.isValid()) td.textContent = m.format('YYYY-MM-DD HH:mm:ss');
	}
};

// ── Mute / Unmute dialog ────────────────────────────────────────────────────

var _alarmMuteCurrentRow = null;

/** User / At / Expires / Reason lines for a muted alarm row (used by mute dialog and alarm detail modal) */
function _alarmMuteInfoHtml(alarmRow)
{
	return '<div style="display:flex;gap:6px;margin-bottom:3px;"><span style="font-weight:600;color:#6c757d;min-width:70px;">User:</span><span>'    + escHtml(alarmRow.mutedByUser  || '') + '</span></div>'
		+ '<div style="display:flex;gap:6px;margin-bottom:3px;"><span style="font-weight:600;color:#6c757d;min-width:70px;">At:</span><span>'      + escHtml((alarmRow.mutedTime    || '').replace('T',' ').substring(0,19)) + '</span></div>'
		+ '<div style="display:flex;gap:6px;margin-bottom:3px;"><span style="font-weight:600;color:#6c757d;min-width:70px;">Expires:</span><span>' + escHtml(alarmRow.muteExpiresAt ? alarmRow.muteExpiresAt.replace('T',' ').substring(0,19) : 'Never') + '</span></div>'
		+ '<div style="display:flex;gap:6px;"><span style="font-weight:600;color:#6c757d;min-width:70px;">Reason:</span><em>'                     + escHtml(alarmRow.muteReason   || '') + '</em></div>';
}

function alarmShowMuteDialog(alarmRow)
{
	_alarmMuteCurrentRow = alarmRow;
	var isMuted = alarmRow.isMuted;

	document.getElementById('alarm-mute-info').innerHTML =
		  '<div style="display:flex;gap:6px;margin-bottom:3px;"><span style="font-weight:600;color:#6c757d;min-width:90px;">ID:</span><code>'          + escHtml(alarmRow.alarmId      || '') + '</code></div>'
		+ '<div style="display:flex;gap:6px;margin-bottom:3px;"><span style="font-weight:600;color:#6c757d;min-width:90px;">Server:</span><span>'       + escHtml(alarmRow.srvName      || '') + '</span></div>'
		+ '<div style="display:flex;gap:6px;margin-bottom:3px;"><span style="font-weight:600;color:#6c757d;min-width:90px;">Severity:</span><span>'      + escHtml(alarmRow.severity     || '') + '</span></div>'
		+ '<div style="display:flex;gap:6px;"><span style="font-weight:600;color:#6c757d;min-width:90px;">Description:</span><span>'                    + escHtml(alarmRow.description  || alarmRow.lastDescription || '') + '</span></div>';

	if (isMuted) {
		document.getElementById('alarm-mute-dialog-title').innerHTML = '<i class="fa fa-bell" style="color:#f0ad4e;margin-right:6px;"></i> Alarm is Muted \u2013 Unmute?';
		document.getElementById('alarm-mute-reason-section').style.display = 'none';
		document.getElementById('alarm-mute-existing').style.display       = 'block';
		document.getElementById('alarm-mute-existing-info').innerHTML = _alarmMuteInfoHtml(alarmRow);
		document.getElementById('alarm-mute-btn').style.display   = 'none';
		document.getElementById('alarm-unmute-btn').style.display = '';
	} else {
		document.getElementById('alarm-mute-dialog-title').innerHTML = '<i class="fa fa-bell-slash" style="color:#f0ad4e;margin-right:6px;"></i> Mute Alarm';
		document.getElementById('alarm-mute-reason-section').style.display = 'block';
		document.getElementById('alarm-mute-existing').style.display       = 'none';
		document.getElementById('alarm-mute-reason').value = '';
		document.getElementById('alarm-mute-btn').style.display   = '';
		document.getElementById('alarm-unmute-btn').style.display = 'none';
	}

	var userEl = document.getElementById('dbx-logged-in-user');
	document.getElementById('alarm-mute-user').textContent =
		(userEl && userEl.textContent.trim()) ? userEl.textContent.trim() : 'anonymous';

	$('#alarm-mute-dialog').modal('show');
}

function _alarmMuteCalcHours(val)
{
	var now = new Date();
	if (val === 'eod') {
		var eod = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 23, 59, 59);
		return Math.max(1, Math.ceil((eod - now) / 3600000));
	}
	if (val === 'eow') {
		// End of this Sunday; if today is Sunday, use next Sunday
		var day = now.getDay(); // 0=Sun
		var daysToSunday = day === 0 ? 7 : 7 - day;
		var eow = new Date(now.getFullYear(), now.getMonth(), now.getDate() + daysToSunday, 23, 59, 59);
		return Math.max(1, Math.ceil((eow - now) / 3600000));
	}
	return parseInt(val, 10);
}

function alarmMuteSubmit(action)
{
	if (!_alarmMuteCurrentRow) return;
	var body = {
		alarmId:     _alarmMuteCurrentRow.alarmId,
		srvName:     _alarmMuteCurrentRow.srvName || '',
		action:      action,
		mutedByUser: document.getElementById('alarm-mute-user').textContent || 'anonymous'
	};
	if (action === 'mute') {
		body.reason       = document.getElementById('alarm-mute-reason').value.trim();
		var expiresVal    = document.getElementById('alarm-mute-expires').value;
		var expiresHours  = _alarmMuteCalcHours(expiresVal);
		body.expiresHours = expiresHours > 0 ? expiresHours : null;
	}
	$.ajax({
		url:         'api/alarm/mute',
		type:        'post',
		contentType: 'application/json',
		data:        JSON.stringify(body),
		success: function() {
			$('#alarm-mute-dialog').modal('hide');
			// Refresh whichever alarm list is on this page
			if (typeof dbxTuneCheckActiveAlarms === 'function') dbxTuneCheckActiveAlarms();
			else if (typeof alarmPanelLoadActive === 'function') alarmPanelLoadActive();
		},
		error: function(xhr) { alert('Error: ' + (xhr.responseText || 'Unknown error')); }
	});
}

// ── Shared Alarm Panel ────────────────────────────────────────────────────────
// Injected on DOMReady: the same panel on index.html and graph.html (CSS in dbxAlarm.css).
// graph.html adds: the 'Alarms...' button (dbxAlarmOverview.js) and the history window (dbxcentral.graph.js).

$(function() {
	if ($('#alarm-panel').length === 0) {
		var hasOverview = (typeof cmAlarmOverviewOpen === 'function');
		$('body').append([
			"<div id='alarm-panel' class='alarm-panel-class' style='display:none;'>",
			"  <div id='alarm-panel-header' class='alarm-panel-hdr-class'>",
			"    <span class='al-title'><i class='fa fa-bell'></i> <span id='alarm-panel-title'>Active Alarms</span></span>",
			"    <span id='alarm-panel-count' class='badge rounded-pill text-bg-danger' title='Active alarms (not muted)'>0</span>",
			"    <span id='alarm-panel-muted' class='badge rounded-pill text-bg-secondary' style='display:none;' title='Muted alarms'></span>",
			"    <span class='al-grp'>",
			"      <label title='Include the muted alarms in the list'><input type='checkbox' id='alarm-show-muted-chk' onclick='alarmPanelShowMutedToggle(this);'> Show muted</label>",
			"      <label title='Auto: Open when there are Active Alarms, Close when no alarms'><input type='checkbox' id='alarm-auto-open-chk' name='alarm-auto-open-chk' onclick='alarmAutoOpenChkClick(this);' value='auto-open' checked> Auto Open</label>",
			"    </span>",
			"    <span class='al-grp'>",
			"      <span class='al-grp-lbl'>Filter</span>",
			"      <input type='text' id='alarm-filter-input' class='al-filter' placeholder='regex  or  where col = val  (Ctrl+Space for columns)'",
			"             oninput='alarmPanelFilterInput(this.value);' onkeydown='alarmFilterKeydown(event);'>",
			"      <button type='button' class='al-clear' title='Clear filter' onclick=\"document.getElementById('alarm-filter-input').value='';alarmPanelFilterInput('');\">&#x2715;</button>",
			"      <span id='alarm-filter-count' class='al-grp-lbl'></span>",
			"    </span>",
			"    <span style='margin-left:auto;'></span>",
			(hasOverview
				? "    <button type='button' class='btn btn-sm btn-outline-secondary al-hdr-btn' onclick='cmAlarmOverviewOpen();' title='List/Search all alarms in all Counters'><i class='fa fa-bell'></i> Alarms...</button>"
				: ""),
			"    <span id='alarm-theme'></span>",   // Auto/Light/Dark: _alarmThemeCtrl()
			"    <button type='button' class='btn-close' aria-label='Close' title='Close' onclick='alarmPanelToggle();'></button>",
			"  </div>",
			"  <div id='alarm-history-range'>",
			"    Window: &minus;<input type='number' id='alarm-panel-before' min='1' max='1440' value='30' onchange='alarmHistoryWindowChanged();'>&nbsp;min",
			"    &nbsp;/&nbsp;",
			"    +<input type='number' id='alarm-panel-after' min='0' max='1440' value='5' onchange='alarmHistoryWindowChanged();'>&nbsp;min",
			"  </div>",
			"  <div id='alarm-panel-body'>",
			"    <div id='alarm-panel-content'></div>",
			"  </div>",
			"</div>"
		].join('\n'));
		// graph.html (dbxGraphPage.js) sets these again later, with its own geometry save/restore
		if ($.fn.draggable) $('#alarm-panel').draggable({ handle: '#alarm-panel-header', containment: 'window' });
		if ($.fn.resizable) $('#alarm-panel').resizable({ handles: 'n,e,s,w,ne,nw,se,sw' });
	}

	// Seed in-memory scroll pos from localStorage (persists across page reloads).
	try {
		var _saved = JSON.parse(localStorage.getItem(_alarmPageKey('alarmPanel-scroll')) || 'null');
		if (_saved) { _alarmScrollPos.top = _saved.top || 0; _alarmScrollPos.left = _saved.left || 0; }
	} catch(e) {}

	// Attach scroll listener once — update in-memory pos immediately (no debounce) so it
	// is never clobbered by a "Loading…" content reset; also persist to localStorage (debounced).
	var _alarmScrollTimer = null;
	$('#alarm-panel-body').on('scroll', function() {
		if (_alarmScrollFrozen) return;   // ignore resets caused by content-shrink during load
		_alarmScrollPos.top  = $(this).scrollTop();
		_alarmScrollPos.left = $(this).scrollLeft();
		clearTimeout(_alarmScrollTimer);
		_alarmScrollTimer = setTimeout(function() {
			try {
				localStorage.setItem(_alarmPageKey('alarmPanel-scroll'),
					JSON.stringify({ top: _alarmScrollPos.top, left: _alarmScrollPos.left }));
			} catch(e) {}
		}, 500);
	});
});

// ── Shared alarm panel state ──────────────────────────────────────────────────
var _alarmPanelOpen    = false;
var _alarmPanelAllData = [];
var _alarmScrollPos    = { top: 0, left: 0 };  // in-memory scroll pos, updated immediately on scroll
var _alarmScrollFrozen = false;                 // true while loading — prevents content-shrink scroll events from clobbering pos

// ── Shared alarm panel functions ──────────────────────────────────────────────

/** Page-specific storage key — keeps graph.html and index.html settings separate. */
function _alarmPageKey(key)
{
	var page = (window.location.pathname.split('/').pop() || 'index').replace('.html', '');
	return page + '_' + key;
}

/**
 * Colours of the alarm panel: [Auto | Light | Dark] in its header (Auto = same as the page), remembered per browser
 * and page (graph/index). Created on first use: the panel markup is injected on some pages.
 */
var _alarmTheme = null;
function _alarmThemeCtrl()
{
	if (!_alarmTheme)
		_alarmTheme = DbxTheme.panelMode({
			key   : _alarmPageKey('alarmPanel'),
			mount : '#alarm-theme',
			apply : function(dark) { $('#alarm-panel').toggleClass('alarm-dark', dark); }
		});
	return _alarmTheme;
}

function alarmAutoOpenChkClick(checkbox)
{
	if (checkbox === null) return;
	getStorage('dbxtune_checkboxes_').set(_alarmPageKey('alarm-auto-open-chk'), checkbox.checked ? 'checked' : 'not');
}

/**
 * Generic toggle — no history support (used by index.html).
 * graph.html overrides this in dbxcentral.graph.js with a history-aware version.
 */
function alarmPanelToggle()
{
	_alarmPanelOpen = !_alarmPanelOpen;
	if (_alarmPanelOpen) {
		var $p = $('#alarm-panel');
		if (!$p.data('positioned')) {
			var h = $p.outerHeight() || Math.round(window.innerHeight * 0.30);
			$p.css({ bottom: '', top: (window.innerHeight - h) + 'px', left: '0px' });
			$p.data('positioned', true);
		}
		_alarmThemeCtrl().refresh(); // colours: Auto/Light/Dark choice
		$p.show();
		alarmPanelLoadActive();
	} else {
		$('#alarm-panel').hide();
	}
}

function alarmPanelUpdateBtn(activeCount, mutedCount)
{
	if (activeCount > 0) {
		$('#alarm-btn-icon').removeClass('fa-bell-slash').addClass('fa-bell');
		$('#alarm-panel-btn').addClass('alarm-active');
		$('#alarm-btn-count').text(activeCount).css('display', 'inline-block');
		$('#alarm-panel-count').text(activeCount).removeClass('text-bg-secondary').addClass('text-bg-danger');
		$('#active-alarms-top').show();
	} else {
		$('#alarm-btn-icon').removeClass('fa-bell').addClass('fa-bell-slash');
		$('#alarm-panel-btn').removeClass('alarm-active');
		$('#alarm-btn-count').css('display', 'none');
		$('#alarm-panel-count').text('0').removeClass('text-bg-danger').addClass('text-bg-secondary');
		$('#active-alarms-top').hide();
	}
	if (mutedCount > 0) {
		$('#alarm-btn-muted').text(mutedCount).css('display', 'inline-block');
		$('#alarm-panel-muted').text(mutedCount + ' muted').css('display', 'inline-block');
	} else {
		$('#alarm-btn-muted').css('display', 'none');
		$('#alarm-panel-muted').css('display', 'none');
	}
}

/**
 * Fetch /api/alarm/active and update the panel + button pills.
 * serverList (optional array) filters to those servers only.
 * graph.html overrides this in dbxcentral.graph.js to pass _serverList.
 */
function alarmPanelLoadActive(serverList)
{
	$('#alarm-panel-title').text('Active Alarms');
	$('#alarm-panel-content').html('<em style="color:#777">Loading&hellip;</em>');
	$.ajax({
		url: 'api/alarm/active',
		type: 'get',
		success: function(data) {
			var jsonResp;
			try { jsonResp = JSON.parse(data); } catch(e) {
				$('#alarm-panel-content').html('<em>Parse error</em>'); return;
			}
			if (Array.isArray(serverList) && serverList.length > 0)
				jsonResp = jsonResp.filter(function(e) { return serverList.indexOf(e.srvName) >= 0; });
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

function alarmPanelRenderActive(jsonResp, srvName)
{
	$('#alarm-panel-title').text('Active Alarms');
	_alarmPanelAllData = Array.isArray(jsonResp) ? jsonResp : [];
	alarmPanelApplyFilter();
}

function alarmPanelApplyFilter()
{
	var filterText = ($('#alarm-filter-input').val() || '').trim();
	var showMuted  = $('#alarm-show-muted-chk').prop('checked');

	var data = _alarmPanelAllData;
	if (!showMuted)
		data = data.filter(function(e) { return !e.isMuted; });

	if (filterText) {
		try {
			var re = new RegExp(filterText, 'i');
			data = data.filter(function(e) {
				return Object.values(e).some(function(v) {
					return re.test(v === null || v === undefined ? '' : String(v));
				});
			});
		} catch(ex) { /* invalid regex — show all */ }
	}

	var visibleTotal = showMuted
		? _alarmPanelAllData.length
		: _alarmPanelAllData.filter(function(e) { return !e.isMuted; }).length;
	$('#alarm-filter-count').text(filterText ? (data.length + ' / ' + visibleTotal + ' rows') : (visibleTotal + ' rows'));

	if (data.length === 0) {
		var msg = (_alarmPanelAllData.filter(function(e) { return !e.isMuted; }).length === 0)
			? '<div class="alert alert-success mt-1 mb-0 py-1 px-2" style="font-size:0.9em;">&#10003; No active alarms.</div>'
			: '<div class="alert alert-info mt-1 mb-0 py-1 px-2" style="font-size:0.9em;">No alarms match the filter.</div>';
		$('#alarm-panel-content').find('th[data-bs-toggle="tooltip"]').tooltip('dispose');
		$('#alarm-panel-content').html(msg);
		_alarmTab = null;
		_alarmScrollFrozen = false;  // unfreeze even when no rows
		return;
	}

	_alarmRenderTable(data);

	// Restore scroll position after browser finishes layout/paint.
	// setTimeout(50) is unreliable for large tables — use double-rAF instead,
	// which guarantees the browser has completed its first paint (layout is done).
	var $body = $('#alarm-panel-body');
	var sTop  = _alarmScrollPos.top;
	var sLeft = _alarmScrollPos.left;
	requestAnimationFrame(function() {
		$body.scrollTop(sTop).scrollLeft(sLeft);
		requestAnimationFrame(function() {
			$body.scrollTop(sTop).scrollLeft(sLeft);
			_alarmScrollFrozen = false;
		});
	});
}

// ── Alarm Panel table ─────────────────────────────────────────────────────────
// Same behaviour as Active Statements / Counter Details: friendly column names with a tooltip, click a header
// to sort (desc, asc, original), drag a header to move the column, drag its right edge to resize it
// (double-click the edge: fit to content), pinned (sticky) columns, and a right-click menu.
// The column layout is saved per browser and page: localStorage '<graph|index>_alarmPanel-cols'.

/**
 * The columns, in the default order: f = the JSON field, n = the header, d = the header tooltip,
 * show = shown by default, num = right aligned, dur = a '[HH:]MM:SS' duration (sorted as one).
 * A field that is not listed here (a new server field) is hidden by default.
 * '_ext' / '_lastExt' are icons that open the (last) extended description.
 */
var ALARM_COLS = [
	{ f:'eventTime',         n:'Event time',       show:true, d:'History: when this event was recorded' },
	{ f:'action',            n:'Action',           show:true, d:'History: RAISE = the alarm was raised, RE-RAISE = still true at a later check, CANCEL = the condition is gone' },
	{ f:'srvName',           n:'Server',           show:true, d:'The monitored server' },
	{ f:'severity',          n:'Severity',         show:true, d:'INFO, WARNING or ERROR. Change it per alarm class with the property <code>&lt;AlarmEventClass&gt;.severity</code>' },
	{ f:'alarmClass',        n:'Alarm',            show:true, d:'The kind of alarm (the AlarmEvent class)' },
	{ f:'serviceInfo',       n:'Source',           show:true, d:'Where the alarm comes from, usually the Counter Model (CM) that checked it' },
	{ f:'extraInfo',         n:'Extra info',       show:true, d:'What the alarm is about within the source, for example a database, a table or a session (one alarm per value)' },
	{ f:'state',             n:'State',            show:true, d:'UP = the server works, AFFECTED = some users may be affected (for example blocking locks), DOWN = the server is down' },
	{ f:'repeatCnt',         n:'Repeat',           show:true, num:true, d:'How many times the alarm was re-raised: the condition was still true at the next checks' },
	{ f:'duration',          n:'Duration',         show:true, num:true, dur:true, d:'For how long the alarm has been active, as [#d] [#h] #m #s' },
	{ f:'createTime',        n:'Created',          show:true, d:'When the alarm was raised' },
	{ f:'_ext',              n:'Ext',              show:true, d:'Extended description (tables, SQL text, ...) from when the alarm was raised. Click the icon to open it.' },
	{ f:'_lastExt',          n:'Last ext',         show:true, d:'Extended description from the latest re-raise. Click the icon to open it.' },
	{ f:'description',       n:'Description',      show:true, d:'The alarm message when the alarm was raised' },
	{ f:'lastDescription',   n:'Last description', show:true, d:'The alarm message at the latest re-raise (the values may have changed)' },
	{ f:'data',              n:'Data',             show:true, d:'The values the alarm was raised on' },
	{ f:'lastData',          n:'Last data',        show:true, d:'The values at the latest re-raise' },
	{ f:'threshold',         n:'Threshold',        show:true, d:'The threshold that was crossed' },
	{ f:'timeToLive',        n:'TTL (ms)',         show:true, num:true, d:'Time to live, in milliseconds: the alarm is cancelled if it is not re-raised within this time' },
	{ f:'category',          n:'Category',         d:'OTHER, INTERNAL, CPU, DOWN, SPACE, SRV_CONFIG, LOCK, HADR or RPO. Alarm writers can keep or skip alarms per category.' },
	{ f:'serviceType',       n:'Service type',     d:'The collector type, for example AseTune or SqlServerTune' },
	{ f:'serviceName',       n:'Service name',     d:'The server name as the collector knows it' },
	{ f:'alarmId',           n:'Alarm id',         d:'The unique id of the alarm (used when it is muted)' },
	{ f:'alarmDuration',     n:'Alarm duration',   num:true, dur:true, d:'For how long the alarm has been active, as [#d] [#h] #m #s' },
	{ f:'fullDuration',      n:'Full duration',    num:true, dur:true, d:'The duration plus the adjustment (Full dur. adj.): how long the problem has really existed, for example since a transaction started' },
	{ f:'fullDurationAdjustmentInSec', n:'Full dur. adj. (s)', num:true, d:'Seconds added to the raise time to get the full duration' },
	{ f:'cancelTime',        n:'Cancelled',        d:'When the alarm was cancelled' },
	{ f:'cancelDescription', n:'Cancel description', d:'Why the alarm was cancelled' },
	{ f:'alarmAction',       n:'Alarm action',     d:'ALARM = sent to the alarm writers; REPORT / ACCEPTED = only recorded (property <code>&lt;AlarmEventClass&gt;.action</code>)' },
	{ f:'alarmOptions',      n:'Alarm options',    d:'The properties that control this alarm (in full in the alarm detail)' },
	{ f:'group',             n:'Group',            d:'The server group (SERVER_LIST file)' },
	{ f:'isMuted',           n:'Muted',            d:'The alarm is muted: shown dimmed and not counted' },
	{ f:'mutedByUser',       n:'Muted by',         d:'Who muted the alarm' },
	{ f:'mutedTime',         n:'Muted at',         d:'When the alarm was muted' },
	{ f:'muteExpiresAt',     n:'Mute expires',     d:'When the mute ends (empty = never)' },
	{ f:'muteReason',        n:'Mute reason',      d:'Why the alarm was muted' },
	{ f:'sessionStartTime',  n:'Session start',    d:'History: the start of the collector session' },
	{ f:'sessionSampleTime', n:'Session sample',   d:'History: the sample the event belongs to' },
	{ f:'extendedDescription',        n:'Ext (text)',      d:'The extended description, as text' },
	{ f:'lastExtendedDescription',    n:'Last ext (text)', d:'The extended description from the latest re-raise, as text' },
	{ f:'reRaiseExtendedDescription', n:'Last ext (text)', d:'The extended description from the latest re-raise, as text' }
];
var ALARM_STICKY_DEFAULT = ['eventTime', 'action', 'srvName', 'severity']; // Event time + Action: History only

var _alarmTab                = null;  // last render: { rows (sorted), cols (visible fields), allFields, present (fields in the data), isHistory }
var _alarmMarkedId           = null;  // alarmId of the row last clicked: stays marked over refreshes
var _alarmSuppressClickUntil = 0;     // the click that ends a resize/move is not a sort click

function _alarmColDef(f)
{
	for (var i = 0; i < ALARM_COLS.length; i++)
		if (ALARM_COLS[i].f === f) return ALARM_COLS[i];
	return { f: f, n: f, d: '' };
}
function _alarmLayout()
{
	try { return JSON.parse(localStorage.getItem(_alarmPageKey('alarmPanel-cols')) || 'null') || {}; } catch(e) { return {}; }
}
function _alarmSaveLayout(lay)
{
	try { localStorage.setItem(_alarmPageKey('alarmPanel-cols'), JSON.stringify(lay)); } catch(e) {}
}
function _alarmIsVisible(lay, f)
{
	return (lay.vis && lay.vis.hasOwnProperty(f)) ? lay.vis[f] : !!_alarmColDef(f).show;
}
function _alarmIsTimeCol(f)
{
	return /Time$/.test(f) || f === 'muteExpiresAt';
}
function _alarmLastExt(row)
{
	return row.lastExtendedDescription || row.reRaiseExtendedDescription || '';
}

/** The cell as plain text: for the copy menu */
function _alarmCellText(row, f)
{
	if (f === '_ext')     return row.extendedDescription ? 'yes' : '';
	if (f === '_lastExt') return _alarmLastExt(row)      ? 'yes' : '';
	var v = row[f];
	if (v === null || v === undefined) return '';
	if (_alarmIsTimeCol(f) && typeof moment !== 'undefined') {
		var m = moment(v);
		if (m.isValid()) return m.format('YYYY-MM-DD HH:mm:ss');
	}
	var s = String(v);
	if (_alarmColDef(f).dur) return _alarmFmtDuration(s);
	if (/<[a-z\/][^>]*>/i.test(s)) s = stripHtml(s);
	return s.replace(/\s+/g, ' ').trim();
}

/**
 * Duration as "33d 15h 15m 0s" or "4m 45s": what new servers send, and also made from the old "807:15:00 (HH:MM:SS)" / "04:45 (MM:SS)".
 * Only the time: the note after it (" -- Added/Adjusted 180 Seconds ...") is shown in the row popup, see _alarmDurationNote()
 */
function _alarmFmtDuration(s)
{
	var sec = _alarmDurationSec(s);
	if (sec === null) return s;
	var d = Math.floor(sec / 86400), h = Math.floor(sec % 86400 / 3600), m = Math.floor(sec % 3600 / 60);
	return (d ? d + 'd ' : '') + (d || h ? h + 'h ' : '') + m + 'm ' + (sec % 60) + 's';
}

/** The note after a duration: "4m 7s -- Added/Adjusted 180 Seconds to the Alarm Raise Time" gives "Added/Adjusted 180 Seconds to the Alarm Raise Time" ('' if none) */
function _alarmDurationNote(s)
{
	var pos = String(s || '').indexOf(' -- ');
	return pos < 0 ? '' : String(s).substring(pos + 4).trim();
}

/** Seconds of a duration text: "[Dd ][HH:]MM:SS ..." (also "[#d] [#h] #m #s"); null if it is neither */
function _alarmDurationSec(s)
{
	s = String(s);
	var p = /^(?:(\d+)d\s*)?(\d+):(\d+)(?::(\d+))?/.exec(s);
	if (p) return (+(p[1] || 0)) * 86400 + (p[4] !== undefined ? (+p[2]) * 3600 + (+p[3]) * 60 + (+p[4]) : (+p[2]) * 60 + (+p[3]));
	p = /^(?:(\d+)d\s*)?(?:(\d+)h\s*)?(?:(\d+)m\s*)?(\d+)s\b/.exec(s);
	if (p) return (+(p[1] || 0)) * 86400 + (+(p[2] || 0)) * 3600 + (+(p[3] || 0)) * 60 + (+p[4]);
	return null;
}

/** The value a column sorts on: times and durations as numbers, empty values last */
function _alarmSortVal(row, f)
{
	var def = _alarmColDef(f);
	if (f === '_ext' || f === '_lastExt') return _alarmCellText(row, f) ? 1 : null;
	var v = row[f];
	if (v === null || v === undefined || v === '') return null;
	if (typeof v === 'number' || typeof v === 'boolean') return Number(v);
	if (def.dur) {
		var sec = _alarmDurationSec(v);
		if (sec !== null) return sec;
	}
	if (_alarmIsTimeCol(f) && typeof moment !== 'undefined') {
		var m = moment(v);
		if (m.isValid()) return m.valueOf();
	}
	if (def.num && !isNaN(parseFloat(v))) return parseFloat(v);
	return _alarmCellText(row, f).toLowerCase();
}

function _alarmCellHtml(row, f)
{
	if (f === '_ext' || f === '_lastExt') {
		var has = (f === '_ext') ? row.extendedDescription : _alarmLastExt(row);
		return has ? '<i class="fa fa-file-text-o al-icon" data-al-ext="' + f + '" title="Open the ' + (f === '_ext' ? '' : 'last ') + 'extended description"></i>' : '';
	}
	var v = row[f];
	if (v === null || v === undefined || v === '') return '';
	if (f === 'severity') return '<span class="al-sev al-sev-' + escHtml(String(v).toUpperCase()) + '">' + escHtml(String(v)) + '</span>';
	if (f === 'action')   return '<span class="al-sev al-act-' + escHtml(String(v).toUpperCase()) + '">' + escHtml(String(v)) + '</span>';
	if (typeof v === 'boolean') return v ? '&#10003;' : '';
	var s = _alarmCellText(row, f);
	if (s.length > 120) return '<span title="' + escHtml(s.substring(0, 1000)) + '">' + escHtml(s.substring(0, 120)) + '&hellip;</span>';
	return escHtml(s);
}

/** All fields in the user's order (hidden and absent ones included, so the order survives Active <-> History) */
function _alarmAllFields(lay, present)
{
	var all = ALARM_COLS.map(function(c) { return c.f; });
	Object.keys(present).forEach(function(f) { if (all.indexOf(f) < 0) all.push(f); });
	if (!Array.isArray(lay.order)) return all;
	var out = lay.order.filter(function(f) { return all.indexOf(f) >= 0; });
	all.forEach(function(f) { if (out.indexOf(f) < 0) out.push(f); });
	return out;
}

/** Render the rows (already filtered) as the alarm table in #alarm-panel-content */
function _alarmRenderTable(rows)
{
	var lay     = _alarmLayout();
	var present = {};
	rows.forEach(function(r) { for (var k in r) if (r.hasOwnProperty(k)) present[k] = true; });
	if (present.extendedDescription) present._ext = true;
	if (present.lastExtendedDescription || present.reRaiseExtendedDescription) present._lastExt = true;

	var isHistory = !!present.eventTime;
	var allFields = _alarmAllFields(lay, present);
	var cols      = allFields.filter(function(f) { return present[f] && _alarmIsVisible(lay, f); });

	// Sort: a stable sort on the (filtered) server order; empty values last
	var srt    = lay.sort && cols.indexOf(lay.sort.f) >= 0 ? lay.sort : null;
	var sorted = rows.slice();
	if (srt) {
		var keyed = sorted.map(function(r, i) { return { r: r, i: i, v: _alarmSortVal(r, srt.f) }; });
		keyed.sort(function(a, b) {
			if (a.v === b.v) return a.i - b.i;
			if (a.v === null) return 1;
			if (b.v === null) return -1;
			if (typeof a.v !== typeof b.v) { a.v = String(a.v); b.v = String(b.v); }
			return (a.v < b.v ? -1 : 1) * srt.dir;
		});
		sorted = keyed.map(function(k) { return k.r; });
	}
	_alarmTab = { rows: sorted, cols: cols, allFields: allFields, present: present, isHistory: isHistory };

	var widths = lay.widths || {};
	var wAttr  = function(f) { return widths[f] ? ' style="width:' + widths[f] + 'px;min-width:' + widths[f] + 'px;max-width:' + widths[f] + 'px;"' : ''; };

	var h = '<table class="al-tab"><thead><tr>';
	if (!isHistory) h += '<th class="al-mute-col" title="Mute / Unmute"><i class="fa fa-bell-slash-o"></i></th>';
	cols.forEach(function(f) {
		var def  = _alarmColDef(f);
		var tt   = '<b>' + escHtml(def.n) + '</b> &nbsp;<code>' + escHtml(f.charAt(0) === '_' ? (f === '_ext' ? 'extendedDescription' : 'lastExtendedDescription') : f) + '</code>'
		         + (def.d ? '<br>' + def.d : '')
		         + '<br><small>Click: sort &middot; Drag: move &middot; Right-click: menu</small>';
		var sIco = (srt && srt.f === f) ? '<i class="fa fa-caret-' + (srt.dir < 0 ? 'down' : 'up') + ' al-sort"></i>' : '';
		h += '<th data-f="' + escHtml(f) + '"' + (widths[f] ? ' class="al-cut"' : '') + wAttr(f)
		   + ' data-bs-toggle="tooltip" data-bs-html="true" data-bs-placement="bottom" data-bs-custom-class="al-col-tt" title="' + escHtml(tt) + '">'
		   + escHtml(def.n) + sIco
		   + '<span class="al-grip" title="Drag to resize the column &middot; Double-click: fit to content"></span></th>';
	});
	h += '</tr></thead><tbody>';

	sorted.forEach(function(row, ri) {
		var sev = String(row.severity || '').toUpperCase();
		var cls = 'al-row-' + escHtml(sev) + (row.isMuted ? ' al-muted' : '') + (_alarmMarkedId && row.alarmId === _alarmMarkedId ? ' al-marked' : '');
		h += '<tr data-ri="' + ri + '" class="' + cls + '">';  // hover: _alarmRowPopupShow()
		if (!isHistory)
			h += '<td class="al-mute-col"><button type="button" class="al-mute-btn" title="' + (row.isMuted ? 'Unmute alarm' : 'Mute alarm') + '">'
			   + '<i class="fa ' + (row.isMuted ? 'fa-bell' : 'fa-bell-slash') + '"></i></button></td>';
		cols.forEach(function(f) {
			var def  = _alarmColDef(f);
			var tdc  = (def.num ? 'al-num' : '') + (widths[f] ? ' al-cut' : '');
			var full = widths[f] ? _alarmCellText(row, f) : '';
			h += '<td' + (tdc ? ' class="' + tdc + '"' : '') + wAttr(f) + (full ? ' title="' + escHtml(full.substring(0, 1000)) + '"' : '') + '>' + _alarmCellHtml(row, f) + '</td>';
		});
		h += '</tr>';
	});
	h += '</tbody></table>';

	var $content = $('#alarm-panel-content');
	// The tooltips live on <body>: never leave one behind. No animation: a 'hide' (drag, resize, menu) is then done at once,
	// else its fade could end after the dispose of a re-render (Bootstrap error in _isWithActiveTrigger)
	$content.find('th[data-bs-toggle="tooltip"]').tooltip('dispose');
	$('.tooltip.al-col-tt').remove();
	_alarmRowPopupHide();  // its row is about to go
	$content.html(h);
	$content.find('th[data-bs-toggle="tooltip"]').tooltip({ container: 'body', trigger: 'hover', animation: false });
	_alarmApplySticky();
}

/** Pin the sticky columns to the left edge (like _asApplySticky): the mute column, then the user's (default: ALARM_STICKY_DEFAULT) */
function _alarmApplySticky()
{
	var tab  = document.querySelector('#alarm-panel-content table.al-tab');
	var body = document.getElementById('alarm-panel-body');
	if (!tab || !body) return;
	Array.prototype.forEach.call(tab.querySelectorAll('.al-sticky'), function(el) {
		el.classList.remove('al-sticky', 'al-sticky-last');
		el.style.left = '';
	});
	var lay     = _alarmLayout();
	var sticky  = Array.isArray(lay.sticky) ? lay.sticky : ALARM_STICKY_DEFAULT;
	var head    = tab.tHead.rows[0].cells;
	var maxLeft = body.clientWidth * 0.6;  // never let the pinned columns take the whole width
	var idx = [], lefts = [], left = 0;
	for (var ci = 0; ci < head.length; ci++) {
		var f = head[ci].getAttribute('data-f');
		if (f !== null && sticky.indexOf(f) < 0) continue;
		var w = head[ci].getBoundingClientRect().width;
		if (w === 0 || left + w > maxLeft) break;  // not visible (yet), or too wide
		idx.push(ci); lefts.push(left); left += w;
	}
	if (idx.length === 1 && head[0].getAttribute('data-f') === null) return; // only the mute column: nothing to pin
	Array.prototype.forEach.call(tab.rows, function(tr) {
		idx.forEach(function(ci, k) {
			var cell = tr.cells[ci];
			if (!cell) return;
			cell.classList.add('al-sticky');
			if (k === idx.length - 1) cell.classList.add('al-sticky-last');
			cell.style.left = lefts[k] + 'px';
		});
	});
}

/** Change the saved column layout and render again */
function _alarmLayoutChange(fn)
{
	var lay = _alarmLayout();
	fn(lay);
	_alarmSaveLayout(lay);
	alarmPanelApplyFilter();
}

/** Context menu 'Reset Columns': back to the default columns */
function alarmPanelResetColumns()
{
	try { localStorage.removeItem(_alarmPageKey('alarmPanel-cols')); } catch(e) {}
	alarmPanelApplyFilter();
}

/** Drag the grip at the right edge of a header: resize the column */
function _alarmColResizeStart(e, th)
{
	e.preventDefault();
	e.stopPropagation();
	var f      = th.getAttribute('data-f');
	var ci     = th.cellIndex;
	var tab    = th.closest('table');
	var grip   = e.target;
	var startX = e.clientX;
	var startW = th.getBoundingClientRect().width;
	var w      = startW;
	$(th).tooltip('hide');
	grip.classList.add('al-active');
	_alarmSuppressClickUntil = Infinity;
	document.body.style.cursor = 'col-resize';

	var onMove = function(ev) {
		w = Math.max(30, Math.round(startW + ev.clientX - startX));
		Array.prototype.forEach.call(tab.rows, function(tr) {
			var c = tr.cells[ci];
			if (!c) return;
			c.style.width = c.style.minWidth = c.style.maxWidth = w + 'px';
			c.classList.add('al-cut');
		});
	};
	var onUp = function() {
		document.removeEventListener('pointermove',   onMove);
		document.removeEventListener('pointerup',     onUp);
		document.removeEventListener('pointercancel', onUp);
		grip.classList.remove('al-active');
		document.body.style.cursor = '';
		_alarmSuppressClickUntil = Date.now() + 300;
		if (Math.abs(w - startW) < 2) return;
		_alarmLayoutChange(function(lay) { lay.widths = lay.widths || {}; lay.widths[f] = w; });
	};
	document.addEventListener('pointermove',   onMove);
	document.addEventListener('pointerup',     onUp);
	document.addEventListener('pointercancel', onUp);
}

/** Drag a header: move the column (a marker shows where it lands, like Counter Details) */
function _alarmColMoveStart(e, th)
{
	var f      = th.getAttribute('data-f');
	var wrap   = document.getElementById('alarm-panel-body');
	var startX = e.clientX, lastX = e.clientX;
	var dragging = false, marker = null, dropAt = -1, scrollTimer = null;
	if (!f) return;

	var ths = function() { return Array.prototype.slice.call(th.parentNode.querySelectorAll('th[data-f]')); };
	var placeMarker = function() {
		var list = ths();
		if (!list.length || !th.isConnected) return;
		dropAt = list.length;
		for (var k = 0; k < list.length; k++) {
			var rc = list[k].getBoundingClientRect();
			if (lastX < rc.left + rc.width / 2) { dropAt = k; break; }
		}
		var edge   = dropAt < list.length ? list[dropAt].getBoundingClientRect() : list[list.length - 1].getBoundingClientRect();
		var wrapRc = wrap.getBoundingClientRect();
		var x      = Math.max(wrapRc.left, Math.min(wrapRc.right - 2, dropAt < list.length ? edge.left : edge.right));
		var top    = th.getBoundingClientRect().top;
		marker.style.left   = x + 'px';
		marker.style.top    = top + 'px';
		marker.style.height = Math.max(20, wrapRc.bottom - top) + 'px';
	};
	var autoScroll = function() {  // scroll sideways while the pointer is near the left/right edge
		var rc = wrap.getBoundingClientRect();
		var dx = lastX > rc.right - 40 ? 25 : lastX < rc.left + 40 ? -25 : 0;
		if (dx) { wrap.scrollLeft += dx; placeMarker(); }
	};
	var onMove = function(ev) {
		lastX = ev.clientX;
		if (!dragging) {
			if (Math.abs(ev.clientX - startX) < 6) return;
			dragging = true;
			_alarmSuppressClickUntil = Infinity;
			$(th).tooltip('hide');
			th.classList.add('al-dragging');
			document.body.style.userSelect = 'none';
			document.body.style.cursor     = 'grabbing';
			marker = document.createElement('div');
			marker.className = 'al-col-drop-marker';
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
		th.classList.remove('al-dragging');
		document.body.style.userSelect = '';
		document.body.style.cursor     = '';
		_alarmSuppressClickUntil = Date.now() + 300;
		if (!th.isConnected || !_alarmTab) return;  // re-rendered meanwhile (a refresh): skip the move

		var list    = ths().map(function(t) { return t.getAttribute('data-f'); });
		var fromIdx = list.indexOf(f);
		if (dropAt < 0 || dropAt === fromIdx || dropAt === fromIdx + 1) return;
		var before = dropAt < list.length ? list[dropAt] : null;
		_alarmLayoutChange(function(lay) {
			var order = _alarmTab.allFields.filter(function(x) { return x !== f; });
			var at    = before ? order.indexOf(before) : order.length;
			order.splice(at, 0, f);
			lay.order = order;
		});
	};
	document.addEventListener('pointermove',   onMove);
	document.addEventListener('pointerup',     onUp);
	document.addEventListener('pointercancel', onUp);
}

/**
 * Hover popup of a row: the important fields of the alarm, so you don't have to scroll sideways.
 * Shown after a short pause on a row; gone when the pointer leaves the row, at a click, a scroll or a refresh.
 */
var _alarmPopTimer = null;
function _alarmRowPopupHide()
{
	clearTimeout(_alarmPopTimer);
	$('#al-row-pop').remove();
}
function _alarmRowPopupShow(row, clientX, clientY)
{
	_alarmRowPopupHide();
	var lines = [];
	var add = function(f, label) {
		var v = _alarmCellText(row, f);
		if (v !== '') lines.push('<tr><th>' + escHtml(label || _alarmColDef(f).n) + '</th><td>' + escHtml(v) + '</td></tr>');
	};
	add('eventTime'); add('action');
	add('serviceInfo'); add('extraInfo'); add('state'); add('category');
	add('createTime'); add('duration');
	var durNote = _alarmDurationNote(row.duration);
	if (durNote) lines.push('<tr><th></th><td class="al-pop-note">' + escHtml(durNote) + ' (the time threshold of the alarm, so the duration is the full time the problem lasted)</td></tr>');
	add('repeatCnt'); add('threshold');
	add('data'); add('lastData');
	add('description'); add('lastDescription');
	add('cancelTime'); add('cancelDescription');
	if (row.isMuted) {
		add('mutedByUser'); add('mutedTime');
		lines.push('<tr><th>Mute expires</th><td>' + escHtml(_alarmCellText(row, 'muteExpiresAt') || 'Never') + '</td></tr>');
		add('muteReason');
	}
	var sev = String(row.severity || '').toUpperCase();
	var pop = document.createElement('div');
	pop.id        = 'al-row-pop';
	pop.className = $('#alarm-panel').hasClass('alarm-dark') ? 'al-pop-dark' : '';
	pop.innerHTML = '<div class="al-pop-hdr">'
		+ (sev ? '<span class="al-sev al-sev-' + escHtml(sev) + '">' + escHtml(String(row.severity)) + '</span> ' : '')
		+ '<b>' + escHtml(row.alarmClass || '') + '</b>'
		+ (row.srvName ? ' <span class="al-pop-srv">on ' + escHtml(row.srvName) + '</span>' : '')
		+ (row.isMuted ? ' <span class="badge text-bg-secondary">muted</span>' : '')
		+ '</div>'
		+ '<table>' + lines.join('') + '</table>'
		+ '<div class="al-pop-ftr">Click: alarm detail &middot; Right-click: menu</div>';
	document.body.appendChild(pop);

	// Below-right of the pointer; flipped when it does not fit
	var r = pop.getBoundingClientRect();
	var x = clientX + 14, y = clientY + 16;
	if (x + r.width  > window.innerWidth  - 6) x = Math.max(6, clientX - r.width - 14);
	if (y + r.height > window.innerHeight - 6) y = Math.max(6, clientY - r.height - 12);
	pop.style.left = x + 'px';
	pop.style.top  = y + 'px';
}

/** Open the (last) extended description of a row in #dbx-view-extDescTable-dialog */
function _alarmShowExtDesc(row, which)
{
	var $modal = $('#dbx-view-extDescTable-dialog');
	var topZ   = (window._dbxTopZ || 910) + 200;
	$modal.css('z-index', topZ);
	setTimeout(function() { $('.modal-backdrop').css('z-index', topZ - 1); }, 30);
	_dbxModalApplyDark($modal);
	$('#dbx-view-extDescTable-label').text(which === '_ext' ? 'Extended Description' : 'Last Extended Description');
	$('#dbx-view-extDescTable-objectName').text(' ' + (row.srvName || '') + ' - ' + (row.alarmClass || ''));
	$('#dbx-view-extDescTable-content').html(which === '_ext' ? row.extendedDescription : _alarmLastExt(row));
	$modal.modal('show');
}

/** Right-click menu on a row or a header: the same menu (and copy formats) as Counter Details / Active Statements */
function _alarmShowContextMenu(clientX, clientY, ri, f)
{
	var t = _alarmTab;
	if (!t) return;
	var menu = _cmEnsureTableContextMenu();
	$(menu).toggleClass('cm-ctx-dark', $('#alarm-panel').hasClass('alarm-dark'));

	var lay       = _alarmLayout();
	var names     = t.cols.map(function(c) { return _alarmColDef(c).n; });
	var isNumeric = t.cols.map(function(c) { var d = _alarmColDef(c); return !!d.num && !d.dur; });
	var rowVals   = function(r) { return t.cols.map(function(c) { return _alarmCellText(r, c); }); };
	var row       = ri >= 0 ? t.rows[ri] : null;
	var colName   = f ? _alarmColDef(f).n : '';
	var sticky    = Array.isArray(lay.sticky) ? lay.sticky : ALARM_STICKY_DEFAULT;
	var copy      = function(txt, what) { _cmCopyToClipboard(txt, what + ' copied to clipboard', '#alarm-panel-body'); };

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

	var html = item('fa-list-alt', 'Alarm Detail&hellip;', 'Click', row ? function() { alarmDetailShowModal(JSON.stringify(row)); } : null);
	html += sep;
	html += item('fa-clone', 'Copy Cell to clipboard' + (row && f ? ' <small style="opacity:0.8;">(' + escHtml(colName) + ')</small>' : ''), '',
		row && f ? function() { copy(_alarmCellText(row, f), 'Cell'); } : null);
	html += subMenu('fa-bars', 'Copy Row to clipboard', row ? ''
		+ item('fa-table',       'ASCII Table',                            '',      function() { copy(_cmFormatAsciiTable(names, [rowVals(row)], isNumeric, {}), 'Row'); })
		+ item('fa-columns',     'Tab separator (\\t), With Column Names', 'Excel', function() { copy(_cmFormatDelimited(names, [rowVals(row)], '\t', { withColNames: true }), 'Row'); })
		+ item('fa-file-text-o', 'Comma separator (,), With Column Names', 'CSV',   function() { copy(_cmFormatDelimited(names, [rowVals(row)], ',',  { withColNames: true }), 'Row'); })
		+ item('fa-align-left',  'Column = Value list (vertical)',         '',      function() { copy(t.cols.map(function(c, i) { return names[i] + ' = ' + _alarmCellText(row, c); }).join('\n'), 'Row'); })
		: '', !!row);
	html += subMenu('fa-clipboard', 'Copy Table to clipboard', ''
		+ item('fa-table',       'ASCII Table',                            '',      function() { copy(_cmFormatAsciiTable(names, t.rows.map(rowVals), isNumeric, {}), 'Table'); })
		+ item('fa-columns',     'Tab separator (\\t), With Column Names', 'Excel', function() { copy(_cmFormatDelimited(names, t.rows.map(rowVals), '\t', { withColNames: true }), 'Table'); })
		+ item('fa-file-text-o', 'Comma separator (,), With Column Names', 'CSV',   function() { copy(_cmFormatDelimited(names, t.rows.map(rowVals), ',',  { withColNames: true }), 'Table'); }),
		t.rows.length > 0);

	if (row && !t.isHistory) {
		html += sep;
		html += item(row.isMuted ? 'fa-bell' : 'fa-bell-slash', row.isMuted ? 'Unmute Alarm&hellip;' : 'Mute Alarm&hellip;', '', function() { alarmShowMuteDialog(row); });
	}

	// Columns: saved per page in the browser
	html += sep;
	if (f) {
		html += sticky.indexOf(f) >= 0
			? item('fa-thumb-tack', "Unpin column '" + escHtml(colName) + "'", '', function() { _alarmLayoutChange(function(l) { l.sticky = sticky.filter(function(c) { return c !== f; }); }); })
			: item('fa-thumb-tack', "Pin column '"   + escHtml(colName) + "' (sticky)", '', function() { _alarmLayoutChange(function(l) { l.sticky = sticky.concat([f]); }); });
		if (t.cols.length > 1)
			html += item('fa-eye-slash', "Hide column '" + escHtml(colName) + "'", '', function() { _alarmLayoutChange(function(l) { l.vis = l.vis || {}; l.vis[f] = false; }); });
	}
	var hiddenCols = t.allFields.filter(function(c) { return t.present[c] && t.cols.indexOf(c) < 0; });
	html += subMenu('fa-eye', 'Show column', hiddenCols.map(function(c) {
		var d = _alarmColDef(c);
		return item('fa-columns', escHtml(d.n), c, function() { _alarmLayoutChange(function(l) { l.vis = l.vis || {}; l.vis[c] = true; }); });
	}).join(''), hiddenCols.length > 0);
	html += item('fa-undo', 'Reset Columns', 'order, widths, sort, pinned, hidden', (lay.order || lay.widths || lay.sort || lay.vis || lay.sticky) ? alarmPanelResetColumns : null);

	menu.innerHTML = html;
	$(menu).find('.cm-ctx-sub').addClass('cm-ctx-sub-scroll');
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

// Mouse actions on the table (bound once on the document: the panel and its content are (re)built later)
$(function()
{
	var TBL = '#alarm-panel-content table.al-tab';

	// Row click: the mute button, an extended description icon, or else the alarm detail
	$(document).on('click', TBL + ' tbody tr[data-ri]', function(e) {
		var row = _alarmTab && _alarmTab.rows[parseInt(this.getAttribute('data-ri'), 10)];
		if (!row) return;
		_alarmMarkedId = row.alarmId || null;
		$(this).closest('tbody').find('tr.al-marked').removeClass('al-marked');
		$(this).addClass('al-marked');
		if ($(e.target).closest('.al-mute-btn').length) { alarmShowMuteDialog(row); return; }
		var $ext = $(e.target).closest('[data-al-ext]');
		if ($ext.length) { _alarmShowExtDesc(row, $ext.attr('data-al-ext')); return; }
		alarmDetailShowModal(JSON.stringify(row));
	});

	// Header click: sort desc -> asc -> original (like Counter Details)
	$(document).on('click', TBL + ' thead th[data-f]', function(e) {
		if (Date.now() < _alarmSuppressClickUntil || $(e.target).hasClass('al-grip')) return;
		var f = this.getAttribute('data-f');
		_alarmLayoutChange(function(lay) {
			if (!lay.sort || lay.sort.f !== f) lay.sort = { f: f, dir: -1 };
			else if (lay.sort.dir < 0)         lay.sort.dir = 1;
			else                               delete lay.sort;
		});
	});

	// Header: drag the grip = resize, drag the header = move, double-click the grip = fit to content
	$(document).on('pointerdown', TBL + ' thead th[data-f]', function(e) {
		if (e.button !== 0) return;
		if ($(e.target).hasClass('al-grip')) _alarmColResizeStart(e, this);
		else                                 _alarmColMoveStart(e, this);
	});
	$(document).on('dblclick', TBL + ' thead .al-grip', function(e) {
		e.preventDefault();
		e.stopPropagation();
		var f = $(this).closest('th[data-f]').attr('data-f');
		_alarmLayoutChange(function(lay) { if (lay.widths) delete lay.widths[f]; });
	});

	// Right-click on a row or a header: the menu
	$(document).on('contextmenu', TBL + ' tbody tr[data-ri], ' + TBL + ' thead th', function(e) {
		e.preventDefault();
		e.stopPropagation();
		var $tr   = $(this).closest('tbody tr[data-ri]');
		var ri    = $tr.length ? parseInt($tr.attr('data-ri'), 10) : -1;
		var $cell = $(e.target).closest('td, th');
		var th    = $cell.length ? $cell.closest('table')[0].tHead.rows[0].cells[$cell[0].cellIndex] : null;
		$(th).tooltip('hide');
		_alarmShowContextMenu(e.clientX, e.clientY, ri, th ? th.getAttribute('data-f') : null);
	});
	$('#alarm-panel-body').on('scroll', function() { _alarmRowPopupHide(); if (typeof _cmHideTableContextMenu === 'function') _cmHideTableContextMenu(); });

	// Hover a row: the popup with the important fields (after a short pause; not while a button is held = drag/resize)
	var popX = 0, popY = 0;
	$(document).on('mouseenter', TBL + ' tbody tr[data-ri]', function(e) {
		var ri = parseInt(this.getAttribute('data-ri'), 10);
		popX = e.clientX; popY = e.clientY;
		_alarmRowPopupHide();
		_alarmPopTimer = setTimeout(function() {
			var row = _alarmTab && _alarmTab.rows[ri];
			var menu = document.getElementById('cm-table-context-menu');
			if (row && !(menu && menu.style.display === 'block')) _alarmRowPopupShow(row, popX, popY);
		}, 450);
	});
	$(document).on('mousemove', TBL + ' tbody tr[data-ri]', function(e) {
		if (!document.getElementById('al-row-pop')) { popX = e.clientX; popY = e.clientY; }
	});
	$(document).on('mouseleave', TBL + ' tbody tr[data-ri]', _alarmRowPopupHide);
	$(document).on('mousedown contextmenu wheel', TBL, _alarmRowPopupHide);
});

function alarmPanelFilterInput(val)     { alarmPanelApplyFilter(); }
function alarmPanelShowMutedToggle(chk) { alarmPanelApplyFilter(); }

/** Ctrl+Space column completion for the Alarm History filter input */
function alarmFilterKeydown(e)
{
	dbxFilterKeydown(e, function() {
		return (_alarmPanelAllData && _alarmPanelAllData.length > 0)
			? Object.keys(_alarmPanelAllData[0])
			: [];
	});
}

function alarmPanelRevealMuted(event)
{
	event.stopPropagation();
	if (!_alarmPanelOpen) {
		_alarmPanelOpen = true;
		var $p = $('#alarm-panel');
		if (!$p.data('positioned')) {
			var h = $p.outerHeight() || Math.round(window.innerHeight * 0.30);
			$p.css({ bottom: '', top: (window.innerHeight - h) + 'px', left: '0px' });
			$p.data('positioned', true);
		}
		$p.show();
	}
	var chk = document.getElementById('alarm-show-muted-chk');
	if (chk && !chk.checked) { chk.checked = true; alarmPanelShowMutedToggle(chk); }
}

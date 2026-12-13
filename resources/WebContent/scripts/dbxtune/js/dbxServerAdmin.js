/**
 * dbxServerAdmin.js - the "DBMS Servers" card on /admin/admin.html
 *
 *  - a table of DbxCentral itself (restart, log levels) and the servers in conf/SERVER_LIST (groups, labels, collector state) with
 *    Start/Stop/Restart/Edit/Refresh now/Log levels/Clear alarms/...; recorded data of collectors started elsewhere has the same "..." menu
 *  - the "Add server" / "Edit server" dialog: DBMS type, name, description, group, start script (an existing wrapper,
 *    a new wrapper from a template, no wrapper, or a custom command), collector switches (short and long form),
 *    DBMS user + password (saved in the password file), Test connection, a preview of the SERVER_LIST row
 *  - "Edit SERVER_LIST" / start scripts open in a modal editor (dbxConfUpdateAdmin.editFile): you stay where you are
 *  - "Saved passwords": the entries of the password file (~/.passwd.enc, never a password), which server uses which (DBMS / SSH), what is missing; Test / Set / Change / Remove
 *
 * Backed by ServerAdminServlet (/admin/server-admin).
 */
var dbxServerAdmin = (function()
{
	'use strict';

	var API_URL = '/admin/server-admin';

	function esc(v)
	{
		return $('<span>').text(v === null || v === undefined ? '' : String(v)).html();
	}

	function errMsg(xhr)
	{
		return (xhr.responseJSON && xhr.responseJSON.message) || ('HTTP ' + xhr.status + ' ' + (xhr.statusText || ''));
	}

	/** '45 s', '12 min', '3 h', '5 days' */
	function age(sec)
	{
		if (sec === null || sec === undefined) return '';
		if (sec < 90)        return Math.max(0, Math.round(sec)) + ' s';
		if (sec < 90 * 60)   return Math.round(sec / 60) + ' min';
		if (sec < 36 * 3600) return Math.round(sec / 3600) + ' h';
		return Math.round(sec / 86400) + ' days';
	}

	var HIDE_HELP = 'Hidden in DbxCentral: not on the overview and graph pages, and no "no data received" alarm (the session status DISABLED). '
		+ 'Not the same as field 2 in SERVER_LIST, which says if the collector is started.';

	function post(op, data)
	{
		return $.ajax({ url: API_URL + '?op=' + op, method: 'POST', contentType: 'application/json', data: JSON.stringify(data || {}), dataType: 'json' });
	}

	/** A Bootstrap modal: movable (drag the header) and resizable (drag an edge/corner), like the dialogs on graph.html (jQuery UI is loaded on admin.html) */
	function makeMovableResizable($m, minWidth, minHeight)
	{
		$m.on('shown.bs.modal', function(e)
		{
			var $dlg = $m.find('.modal-dialog');
			if (e.target !== $m[0] || ! $.fn.draggable || ! $.fn.resizable || $dlg.hasClass('ui-draggable'))
				return;
			$dlg.draggable({ handle: '.modal-header', cancel: 'button', containment: 'window' });
			$m.find('.modal-content').resizable({
				handles:    'n, e, s, w, ne, nw, se, sw',
				alsoResize: $dlg,
				minWidth:   minWidth,
				minHeight:  minHeight,
				start:      function() { $dlg.css({ maxWidth: 'none', marginLeft: $dlg[0].offsetLeft - (parseFloat($dlg.css('left')) || 0), marginRight: 0 }); }
			});
		});
	}

	function init(containerId)
	{
		var $root = $('#' + containerId);
		if ($root.length === 0)
			return;

		var state = {
			list:     null,   // op=list
			scripts:  null,   // op=scripts
			switches: null,   // op=switches
			polls:    {},     // server name -> timer
			pwd:      null,   // op=passwords
			centralLog: null  // DbxCentral's log file name (for "View log" in its row)
		};

		$root.html(
			  '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
			+   '<button type="button" class="btn btn-sm btn-primary dbx-sa-add"><i class="fa fa-plus"></i> Add server...</button>'
			+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-sa-openfile" data-file="conf/SERVER_LIST" title="Edit the file (visual diff, backups)"><i class="fa fa-file-text-o"></i> Edit SERVER_LIST</button>'
			+   '<div class="dropdown">'
			+     '<button type="button" class="btn btn-sm btn-outline-secondary dropdown-toggle" data-bs-toggle="dropdown" data-flip="false" aria-expanded="false"><i class="fa fa-terminal"></i> Start scripts</button>'
			+     '<ul class="dropdown-menu dbx-sa-scripts-menu" style="max-height:50vh; overflow-y:auto;"></ul>'
			+   '</div>'
			+   '<button type="button" class="btn btn-sm btn-outline-secondary dbx-sa-refresh"><i class="fa fa-refresh"></i> Refresh</button>'
			+   '<input type="text" class="form-control form-control-sm dbx-sa-filter" style="width:200px;" placeholder="Filter servers...">'
			+   '<span class="ms-auto small text-muted dbx-sa-info"></span>'
			+ '</div>'
			+ '<div class="dbx-sa-msg"></div>'
			+ '<div class="dbx-sa-problems"></div>'
			+ '<div style="width:100%; overflow-x:auto;">'
			+   '<table class="table table-sm table-hover align-middle mb-1" style="width:100%;">'
			+     '<thead class="table-light"><tr><th title="The server name in SERVER_LIST (the collector -A alias / -S name)">Server</th><th title="The collector tool (from the start script)">Type</th><th title="The description in SERVER_LIST">Description</th><th title="The command DbxCentral starts the collector with (click: view it)">Start script</th><th title="Is the collector running? (disabled = commented out / not started by DbxCentral)">Collector</th><th title="The DBMS and SSH (Host Monitoring) logins of the collector: is the password in the password file? (see Saved passwords below)">Logins</th><th title="When DbxCentral got the last sample from it">Recorded</th><th class="text-end" title="Edit the SERVER_LIST row, start / stop / restart the collector, and more">Actions</th></tr></thead>'
			+     '<tbody class="dbx-sa-tbody"><tr><td colspan="8" class="text-muted small"><i class="fa fa-spinner fa-spin"></i> Loading SERVER_LIST...</td></tr></tbody>'
			+   '</table>'
			+ '</div>'
			+ '<div class="dbx-sa-reconly mt-3"></div>'
			+ '<details class="dbx-pw-details border rounded mt-3">'
			+   '<summary class="px-2 py-1"><span class="fw-semibold">Saved passwords</span> <code class="small dbx-pw-file"></code> <span class="small dbx-pw-count"></span></summary>'
			+   '<div class="p-2">'
			+     '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
			+       '<select class="form-select form-select-sm dbx-pw-filter" style="width:auto;"><option value="all">All</option><option value="dbms">DBMS</option><option value="ssh">SSH</option><option value="problems">Problems</option></select>'
			+       '<button type="button" class="btn btn-sm btn-outline-primary dbx-pw-add"><i class="fa fa-plus"></i> Add...</button>'
			+       '<button type="button" class="btn btn-sm btn-outline-secondary dbx-pw-refresh"><i class="fa fa-refresh"></i> Refresh</button>'
			+       '<span class="small text-muted dbx-pw-status"></span>'
			+     '</div>'
			+     '<div class="d-flex flex-wrap align-items-center gap-2 mb-2 small">'
			+       '<span class="fw-semibold" title="The entry a collector gets for this user and server: the server\'s own entry, a match on the short host name, else the user\'s entry for any server (a fallback)">Which entry is used?</span>'
			+       '<input type="text" class="form-control form-control-sm dbx-pw-lk-user" style="width:160px;" placeholder="user (-U, or the -u key)" autocomplete="off">'
			+       '<input type="text" class="form-control form-control-sm dbx-pw-lk-srv" style="width:200px;" placeholder="server (-A alias, -S, or SSH host)" autocomplete="off">'
			+       '<button type="button" class="btn btn-sm btn-outline-secondary dbx-pw-lk"><i class="fa fa-search"></i> Check</button>'
			+       '<span class="dbx-pw-lk-res"></span>'
			+     '</div>'
			+     '<div class="dbx-pw-msg"></div><div class="dbx-pw-top"></div>'
			+     '<div style="width:100%; overflow-x:auto;"><table class="table table-sm align-middle mb-1 small" style="width:100%;">'
			+       '<thead class="table-light"><tr><th class="text-end" title="The line number in the password file">Row</th><th title="DBMS or SSH (Host Monitoring) password">Type</th><th title="The user name in the file (an SSH key ending with -os is the OS password of that user)">Key (user)</th><th title="The server / host of the entry; (any server) = used when the user has no entry for the server">Server / host</th><th title="The SERVER_LIST servers that read this entry (fallback = the any-server entry is used)">Used by</th><th title="Encryption version (v1 = old, upgrade it)">Ver</th><th class="text-end" title="Test the login, change or remove the password (a backup is made first)">Actions</th></tr></thead>'
			+       '<tbody class="dbx-pw-tbody"></tbody>'
			+     '</table></div>'
			+     '<div class="small text-muted dbx-pw-foot"></div>'
			+   '</div>'
			+ '</details>'
		);

		function $el(cls) { return $root.find('.' + cls); }

		function showMsg(html, kind)
		{
			if (!html) { $el('dbx-sa-msg').empty(); return; }
			$el('dbx-sa-msg').html('<div class="alert alert-' + (kind || 'success') + ' alert-dismissible py-1 px-2 mb-2 small">' + html
				+ '<button type="button" class="btn-close py-2" data-bs-dismiss="alert" aria-label="Close"></button></div>');
		}

		// -----------------------------------------------------------------
		// The table
		// -----------------------------------------------------------------
		function loadList(onDone)
		{
			$.ajax({ url: API_URL, data: { op: 'list' }, dataType: 'json', cache: false })
				.done(function(res)
				{
					state.list = res;
					renderTable();
					if (onDone) onDone();
				})
				.fail(function(xhr)
				{
					$el('dbx-sa-tbody').html('<tr><td colspan="8"><div class="alert alert-danger small mb-0">Could not read SERVER_LIST: ' + esc(errMsg(xhr)) + '</div></td></tr>');
				});
		}

		function loadScripts(onDone)
		{
			$.when(
				$.ajax({ url: API_URL, data: { op: 'scripts'  }, dataType: 'json', cache: false }),
				$.ajax({ url: API_URL, data: { op: 'switches' }, dataType: 'json', cache: false })
			).done(function(a, b)
			{
				state.scripts  = a[0];
				state.switches = b[0].switches || [];
				renderScriptsMenu();
				if (onDone) onDone();
			}).fail(function(xhr)
			{
				showMsg('Could not read the start scripts: ' + esc(errMsg(xhr)), 'danger');
			});
		}

		function renderScriptsMenu()
		{
			var items = (state.scripts.wrappers || []).map(function(w)
			{
				return '<li><a class="dropdown-item dbx-sa-openfile" href="#" data-file="bin/' + esc(w.name) + '"><code>bin/' + esc(w.name) + '</code></a></li>';
			}).join('');
			$el('dbx-sa-scripts-menu').html(items || '<li><span class="dropdown-item-text small text-muted">No start_*' + (state.scripts.isWindows ? '.bat' : '.sh') + ' in ' + esc(state.scripts.binDir) + '</span></li>');
		}

		function stateBadge(s)
		{
			if (s.state === 'running')
				return '<span class="badge text-bg-success" title="pid ' + esc(s.pid) + '">running</span>';
			if (s.state === 'disabled')
				return '<span class="badge text-bg-secondary" title="Field 2 is 0 in SERVER_LIST: not started">disabled</span>';
			return '<span class="badge text-bg-danger">not running</span>';
		}

		function renderTable()
		{
			var l = state.list;
			var filter = ($el('dbx-sa-filter').val() || '').trim().toLowerCase();

			var info = '<code>' + esc(l.serverListFile) + '</code>';
			if (l.starter)
				info += ' &middot; DbxStarter service ' + (l.starter.reachable
					? '<span class="badge text-bg-success" title="' + esc(l.starter.url) + '">running</span> (starts the collectors)'
					: '<span class="badge text-bg-secondary" title="' + esc(l.starter.url) + '">not reachable</span> (DbxCentral starts the collectors)');
			$el('dbx-sa-info').html(info);

			// Problems in the file (errors and warnings)
			var probs = l.problems || [];
			if (probs.length > 0)
			{
				var h = '<details class="mb-2"><summary class="small text-warning"><i class="fa fa-exclamation-triangle"></i> SERVER_LIST: ' + probs.length + ' problem(s)</summary><ul class="small mb-0">';
				probs.forEach(function(p) { h += '<li>' + (p.error ? '<span class="badge text-bg-danger">error</span> ' : '<span class="badge text-bg-warning">warning</span> ') + 'line ' + p.lineNo + ': ' + esc(p.message) + '</li>'; });
				$el('dbx-sa-problems').html(h + '</ul></details>');
			}
			else
				$el('dbx-sa-problems').empty();

			var html = (!filter || 'dbxcentral'.indexOf(filter) >= 0) ? centralRowHtml() : '';
			var count = 0;
			(l.rows || []).forEach(function(r)
			{
				if (r.type === 'group')
				{
					if (!filter)
						html += '<tr class="table-secondary"><td colspan="8" class="small fw-semibold"><i class="fa fa-folder-open-o"></i> ' + esc(r.text) + '</td></tr>';
					return;
				}
				if (r.type === 'label')
				{
					if (!filter)
						html += '<tr><td colspan="8" class="small text-muted fst-italic ps-3">' + esc(r.text) + '</td></tr>';
					return;
				}

				var hay = (r.name + ' ' + (r.alias || '') + ' ' + (r.displayName || '') + ' ' + (r.description || '') + ' ' + (r.product || '')).toLowerCase();
				if (filter && hay.indexOf(filter) < 0)
					return;
				count++;

				var nameHtml = '<span class="fw-semibold">' + esc(r.name) + '</span>';
				if (r.alias)       nameHtml += '<br><span class="small text-muted" title="-A / --serverAlias">alias: ' + esc(r.alias) + '</span>';
				if (r.displayName) nameHtml += '<br><span class="small text-muted" title="-N / --displayName">shown as: ' + esc(r.displayName) + '</span>';

				var scriptHtml = r.script
					? (r.scriptInBin
						? '<a href="#" class="dbx-sa-openfile" data-file="bin/' + esc(r.script) + '" title="Edit this start script"><code>' + esc(r.script) + '</code></a>'
						: '<code title="' + esc(r.command) + '">' + esc(r.script) + '</code>')
					: '<code class="small" title="' + esc(r.command) + '">' + esc((r.command || '').split(' ')[0]) + '</code>';
				if (!r.scriptExists)
					scriptHtml += ' <span class="badge text-bg-danger" title="The start script does not exist">missing</span>';

				var startStop = r.running
					? '<button type="button" class="btn btn-outline-danger dbx-sa-act" data-act="stop" title="Stop the collector"><i class="fa fa-stop"></i></button>'
					: '<button type="button" class="btn btn-outline-success dbx-sa-act" data-act="start" title="Start the collector"' + (r.enabled ? '' : ' disabled') + '><i class="fa fa-play"></i></button>';

				var more = ''
					+ '<div class="btn-group btn-group-sm">'
					+   '<button type="button" class="btn btn-outline-secondary dropdown-toggle" data-bs-toggle="dropdown" data-flip="false" aria-expanded="false" title="More"><i class="fa fa-ellipsis-h"></i></button>'
					+   '<ul class="dropdown-menu dropdown-menu-end">'
					+     '<li><a class="dropdown-item dbx-sa-act" href="#" data-act="' + (r.enabled ? 'disable' : 'enable') + '">' + (r.enabled ? '<i class="fa fa-toggle-off fa-fw"></i> Disable in SERVER_LIST (field 2 = 0)' : '<i class="fa fa-toggle-on fa-fw"></i> Enable in SERVER_LIST (field 2 = 1)') + '</a></li>'
					+     '<li><a class="dropdown-item" href="/log?name=' + encodeURIComponent(r.logFile) + '" target="_blank"><i class="fa fa-file-text-o fa-fw"></i> View log (' + esc(r.logFile) + ')</a></li>'
					+     '<li><a class="dropdown-item" href="/log?name=' + encodeURIComponent(r.consoleFile) + '" target="_blank"><i class="fa fa-file-text-o fa-fw"></i> View console output (' + esc(r.consoleFile) + ')</a></li>'
					+     '<li><a class="dropdown-item dbx-sa-act" href="#" data-act="showcmd"><i class="fa fa-terminal fa-fw"></i> Show the start command</a></li>'
					+     (r.running ? ccMenuItems(r.recorded ? r.recorded.name : r.nameOrAlias, false) : '')
					+     '<li><a class="dropdown-item dbx-sa-act" href="#" data-act="clearalarms"><i class="fa fa-bell-slash-o fa-fw"></i> Clear active alarms in DbxCentral</a></li>'
					+     hideItem(r.recorded)
					+     '<li><hr class="dropdown-divider"></li>'
					+     '<li><a class="dropdown-item text-danger" href="#" data-record-id="' + esc(r.recorded ? r.recorded.name : r.nameOrAlias) + '" data-record-title="' + esc(r.recorded ? r.recorded.name : r.nameOrAlias) + '" data-bs-toggle="modal" data-bs-target="#dbx-confirm-delete-dialog"><i class="fa fa-trash fa-fw"></i> Remove (stop, comment out the row, delete its data)...</a></li>'
					+   '</ul>'
					+ '</div>';

				html += '<tr data-name="' + esc(r.name) + '"' + (r.enabled ? '' : ' class="text-muted"') + '>'
					+ '<td>' + nameHtml + '</td>'
					+ '<td>' + (r.product ? '<span class="badge text-bg-light border text-dark">' + esc(r.product) + '</span>' : '<span class="text-muted small">?</span>') + '</td>'
					+ '<td class="small">' + esc(r.description) + '</td>'
					+ '<td class="small">' + scriptHtml + '</td>'
					+ '<td class="dbx-sa-state">' + stateBadge(r) + '</td>'
					+ '<td class="dbx-sa-logins small"></td>'
					+ '<td>' + recordedHtml(r.recorded) + '</td>'
					+ '<td class="text-end" style="white-space:nowrap;">'
					+   '<div class="btn-group btn-group-sm me-1">'
					+     '<button type="button" class="btn btn-outline-primary dbx-sa-act" data-act="edit" title="Edit this server"><i class="fa fa-pencil"></i> Edit</button>'
					+     startStop
					+     '<button type="button" class="btn btn-outline-secondary dbx-sa-act" data-act="restart" title="Restart the collector"' + (r.enabled ? '' : ' disabled') + '><i class="fa fa-repeat"></i></button>'
					+   '</div>'
					+   more
					+ '</td>'
					+ '</tr>';
			});
			if (count === 0)
				html += '<tr><td colspan="8" class="text-muted small">' + (filter ? 'No server matches the filter.' : 'No servers in SERVER_LIST yet: press "Add server...".') + '</td></tr>';
			$el('dbx-sa-tbody').html(html);
			renderLoginCells();
			renderRecordedOnly();
		}

		/**
		 * Menu items that talk to a running collector through DbxCentral (srv = the name its data is recorded under):
		 * "Refresh now", "Log levels...", and with askRestart "Restart (ask the collector)" - for collectors DbxCentral did not start
		 */
		function ccMenuItems(srv, askRestart)
		{
			return '<li><a class="dropdown-item dbx-sa-cc" href="#" data-act="refresh" data-srv="' + esc(srv) + '" title="Ask the collector to take a sample now (it does not wait for its sample interval)"><i class="fa fa-bolt fa-fw"></i> Refresh now (take a sample)</a></li>'
				+ (askRestart ? '<li><a class="dropdown-item dbx-sa-cc" href="#" data-act="ccrestart" data-srv="' + esc(srv) + '" title="Ask the collector to restart itself (for a collector that DbxCentral did not start)"><i class="fa fa-repeat fa-fw"></i> Restart (ask the collector)</a></li>' : '')
				+ '<li><a class="dropdown-item dbx-sa-cc" href="#" data-act="loglevel" data-srv="' + esc(srv) + '" title="Show and set the log levels (Log4j) of the collector: write DEBUG or TRACE messages to its log file"><i class="fa fa-sliders fa-fw"></i> Log levels...</a></li>';
		}

		/** The first row of the table: DbxCentral itself (restart, log levels, its log) */
		function centralRowHtml()
		{
			var logItems = state.centralLog
				? '<li><a class="dropdown-item" href="/log?name=' + encodeURIComponent(state.centralLog) + '&tail=5000" target="_blank"><i class="fa fa-file-text-o fa-fw"></i> View log (' + esc(state.centralLog) + ')</a></li>'
				+ '<li><a class="dropdown-item" href="/log?name=' + encodeURIComponent(state.centralLog.replace(/\.log$/, '') + '.console') + '&tail=5000" target="_blank"><i class="fa fa-file-text-o fa-fw"></i> View console output</a></li>'
				: '';
			return '<tr data-central="true" class="border-bottom border-2">'
				+ '<td><span class="fw-semibold">DbxCentral</span><br><span class="small text-muted">this server</span></td>'
				+ '<td><span class="badge text-bg-light border text-dark">DbxCentral</span></td>'
				+ '<td class="small" title="The web server: it receives the samples of all the collectors, keeps the alarms and the recordings">Receives the samples of all collectors</td>'
				+ '<td class="small text-muted">-</td>'
				+ '<td><span class="badge text-bg-success">running</span></td>'
				+ '<td></td>'
				+ '<td></td>'
				+ '<td class="text-end" style="white-space:nowrap;">'
				+   '<div class="btn-group btn-group-sm me-1">'
				+     '<button type="button" class="btn btn-outline-secondary dbx-sa-central-restart" data-type="normal" title="Restart DbxCentral (no collector is restarted)"><i class="fa fa-repeat"></i></button>'
				+   '</div>'
				+   '<div class="btn-group btn-group-sm">'
				+     '<button type="button" class="btn btn-outline-secondary dropdown-toggle" data-bs-toggle="dropdown" data-flip="false" aria-expanded="false" title="More"><i class="fa fa-ellipsis-h"></i></button>'
				+     '<ul class="dropdown-menu dropdown-menu-end">'
				+       '<li><a class="dropdown-item dbx-sa-central-restart" href="#" data-type="normal"><i class="fa fa-repeat fa-fw"></i> Restart DbxCentral</a></li>'
				+       '<li><a class="dropdown-item dbx-sa-central-restart" href="#" data-type="compact" title="Restart, and compact its H2 database while it is down (takes longer)"><i class="fa fa-compress fa-fw"></i> Restart DbxCentral (with compact)</a></li>'
				+       '<li><a class="dropdown-item dbx-sa-central-restart" href="#" data-type="defrag" title="Restart, and defrag its H2 database while it is down (takes longer)"><i class="fa fa-th fa-fw"></i> Restart DbxCentral (with defrag)</a></li>'
				+       '<li><hr class="dropdown-divider"></li>'
				+       '<li><a class="dropdown-item dbx-sa-cc" href="#" data-act="loglevel" data-srv="DbxCentral" title="Show and set the log levels (Log4j) of DbxCentral"><i class="fa fa-sliders fa-fw"></i> Log levels...</a></li>'
				+       logItems
				+     '</ul>'
				+   '</div>'
				+ '</td>'
				+ '</tr>';
		}

		function recordedHtml(rec)
		{
			if (!rec)
				return '<span class="text-muted small" title="DbxCentral has no recorded data for it">-</span>';
			return '<span class="small" title="Last sample ' + esc(rec.lastSampleTime) + ' (' + esc(rec.numOfSamples) + ' samples in the last session), recorded as: ' + esc(rec.name) + '">' + esc(age(rec.ageSec)) + ' ago</span>'
				+ (rec.hidden ? ' <span class="badge text-bg-secondary" title="' + esc(HIDE_HELP) + '">hidden</span>' : '');
		}

		function hideItem(rec)
		{
			if (!rec)
				return '';
			return rec.hidden
				? '<li><a class="dropdown-item dbx-sa-hide" href="#" data-rec="' + esc(rec.name) + '" data-hidden="false" title="' + esc(HIDE_HELP) + '"><i class="fa fa-eye fa-fw"></i> Show in DbxCentral again</a></li>'
				: '<li><a class="dropdown-item dbx-sa-hide" href="#" data-rec="' + esc(rec.name) + '" data-hidden="true" title="' + esc(HIDE_HELP) + '"><i class="fa fa-eye-slash fa-fw"></i> Hide in DbxCentral (overview, graphs, no-data alarm)</a></li>';
		}

		// Recorded data that belongs to no SERVER_LIST row (collectors started elsewhere, or the row was deleted)
		function renderRecordedOnly()
		{
			var l = state.list;
			var list = l.recordedOnly || [];
			var filter = ($el('dbx-sa-filter').val() || '').trim().toLowerCase();
			if (filter)
				list = list.filter(function(r) { return (r.name + ' ' + (r.displayName || '') + ' ' + (r.product || '')).toLowerCase().indexOf(filter) >= 0; });

			if (list.length === 0)
			{
				$el('dbx-sa-reconly').html(l.sessionsError ? '<div class="small text-danger">' + esc(l.sessionsError) + '</div>' : '');
				return;
			}
			var rows = list.map(function(r)
			{
				return '<tr data-rec="' + esc(r.name) + '"' + (r.hidden ? ' class="text-muted"' : '') + '>'
					+ '<td class="fw-semibold">' + esc(r.name) + (r.displayName && r.displayName !== r.name ? '<br><span class="small text-muted fw-normal">shown as: ' + esc(r.displayName) + '</span>' : '') + '</td>'
					+ '<td>' + (r.product ? '<span class="badge text-bg-light border text-dark">' + esc(r.product) + '</span>' : '') + '</td>'
					+ '<td>' + recordedHtml(r) + '</td>'
					+ '<td class="text-end" style="white-space:nowrap;">'
					+   '<div class="btn-group btn-group-sm">'
					+     (r.hidden
						? '<button type="button" class="btn btn-outline-secondary dbx-sa-hide" data-rec="' + esc(r.name) + '" data-hidden="false" title="' + esc(HIDE_HELP) + '"><i class="fa fa-eye"></i> Show</button>'
						: '<button type="button" class="btn btn-outline-secondary dbx-sa-hide" data-rec="' + esc(r.name) + '" data-hidden="true" title="' + esc(HIDE_HELP) + '"><i class="fa fa-eye-slash"></i> Hide</button>')
					+     '<button type="button" class="btn btn-outline-danger" data-record-id="' + esc(r.name) + '" data-record-title="' + esc(r.name) + '" data-bs-toggle="modal" data-bs-target="#dbx-confirm-delete-dialog" title="Stop it (when it runs here), delete its recorded data and files"><i class="fa fa-trash"></i> Remove...</button>'
					+   '</div>'
					+   '<div class="btn-group btn-group-sm ms-1">'
					+     '<button type="button" class="btn btn-outline-secondary dropdown-toggle" data-bs-toggle="dropdown" data-flip="false" aria-expanded="false" title="More"><i class="fa fa-ellipsis-h"></i></button>'
					+     '<ul class="dropdown-menu dropdown-menu-end">'
					+       ccMenuItems(r.name, true)
					+       '<li><a class="dropdown-item dbx-sa-cc" href="#" data-act="clearalarms" data-srv="' + esc(r.name) + '"><i class="fa fa-bell-slash-o fa-fw"></i> Clear active alarms in DbxCentral</a></li>'
					+     '</ul>'
					+   '</div>'
					+ '</td>'
					+ '</tr>';
			}).join('');

			$el('dbx-sa-reconly').html(
				  '<div class="small fw-semibold mb-1">Recorded data without a SERVER_LIST row '
				+   '<span class="fw-normal text-muted">&mdash; DbxCentral has data for these, but no row in SERVER_LIST has that name or <code>-A</code> alias '
				+   '(a collector started elsewhere, a deleted row, or a row without <code>-A</code>: its data is saved under the name the DBMS reports).</span></div>'
				+ '<div style="width:100%; overflow-x:auto;">'
				+ '<table class="table table-sm table-hover align-middle mb-0" style="width:100%;">'
				+   '<thead class="table-light"><tr><th title="The server name the data is saved under in DbxCentral">Recorded as</th><th title="The collector tool that sent the data">Type</th><th title="When DbxCentral got the last sample">Recorded</th><th class="text-end" title="Hide / show it in DbxCentral, stop it and delete its recorded data and files, and more: refresh, restart, log levels, clear alarms">Actions</th></tr></thead>'
				+   '<tbody>' + rows + '</tbody>'
				+ '</table></div>');
		}

		function findServer(name)
		{
			var rows = (state.list && state.list.rows) || [];
			for (var i = 0; i < rows.length; i++)
				if (rows[i].type === 'server' && rows[i].name === name)
					return rows[i];
			return null;
		}

		// -----------------------------------------------------------------
		// Start / Stop / Restart: then wait for the collector (info file) to come up or go away
		// -----------------------------------------------------------------
		function serverAction(act, name, noConfirm)
		{
			var s = findServer(name);
			if (!noConfirm && act === 'stop' && !confirm("Stop the collector for '" + name + "'?"))
				return;
			if (!noConfirm && act === 'restart' && !confirm("Restart the collector for '" + name + "'?" + (s && s.running ? '\n\n(the stop can take up to a minute)' : '')))
				return;

			showMsg('<i class="fa fa-spinner fa-spin"></i> ' + esc(act) + ' <b>' + esc(name) + '</b>...', 'info');
			post(act, { name: name })
				.done(function(res)
				{
					if (res.status === 'FAILED')
					{
						showMsg('<b>' + esc(res.message) + '</b>' + (res.consoleTail ? '<pre class="small mb-0 mt-1" style="max-height:30vh; overflow:auto;">' + esc(res.consoleTail) + '</pre>' : ''), 'danger');
						loadList();
						return;
					}
					showMsg(esc(res.message), 'info');
					waitForState(name, act === 'stop' ? false : true, function(ok, st)
					{
						if (ok)
							showMsg((act === 'stop' ? 'Stopped' : 'Running') + ': <b>' + esc(name) + '</b>' + (st && st.pid ? ' (pid ' + esc(st.pid) + ')' : '') + '.', 'success');
						else
							showMsg('<b>' + esc(name) + '</b> is ' + (act === 'stop' ? 'still running' : 'not running') + ' after 60 seconds.'
								+ (st && st.consoleTail ? ' The end of ' + esc(st.consoleFile) + ':<pre class="small mb-0 mt-1" style="max-height:30vh; overflow:auto;">' + esc(st.consoleTail) + '</pre>' : ''), 'warning');
					});
				})
				.fail(function(xhr) { showMsg(esc(errMsg(xhr)), 'danger'); });
		}

		/** Poll op=status until running == wantRunning (60 s), then callback(ok, status) */
		function waitForState(name, wantRunning, callback)
		{
			if (state.polls[name])
				clearTimeout(state.polls[name]);
			var t0 = Date.now();
			function poll()
			{
				$.ajax({ url: API_URL, data: { op: 'status', name: name }, dataType: 'json', cache: false })
					.done(function(st)
					{
						var $td = $el('dbx-sa-tbody').find('tr').filter(function() { return $(this).attr('data-name') === name; }).find('.dbx-sa-state');
						$td.html(st.running === wantRunning ? stateBadge(st) : '<span class="badge text-bg-warning"><i class="fa fa-spinner fa-spin"></i> ' + (wantRunning ? 'starting' : 'stopping') + '</span>');
						if (st.running === wantRunning)
						{
							delete state.polls[name];
							loadList();
							callback(true, st);
						}
						else if (Date.now() - t0 > 60000)
						{
							delete state.polls[name];
							loadList();
							callback(false, st);
						}
						else
							state.polls[name] = setTimeout(poll, 3000);
					})
					.fail(function() { delete state.polls[name]; loadList(); callback(false, null); });
			}
			state.polls[name] = setTimeout(poll, 2000);
		}

		// -----------------------------------------------------------------
		// The Add / Edit dialog
		// -----------------------------------------------------------------
		var dlg = null; // { $m, modal, mode, original, touchedAlias, buildTimer }

		function openDialog(mode, server)
		{
			if (!state.scripts || !state.switches)
			{
				loadScripts(function() { openDialog(mode, server); });
				return;
			}

			var isWin = state.scripts.isWindows;
			var ext   = isWin ? '.bat' : '.sh';
			var types = state.scripts.types || [];

			var typeOpts = types.map(function(t) { return '<option value="' + esc(t.key) + '">' + esc(t.product) + '</option>'; }).join('');
			var groupOpts = '<option value="">(no group)</option>'
				+ (state.list.groups || []).map(function(g) { return '<option value="' + esc(g) + '">' + esc(g) + '</option>'; }).join('')
				+ '<option value="__new__">New group...</option>';

			// The switches: both forms, 'direct' ones are written by choice (c) itself
			var swRows = { common: '', other: '' };
			state.switches.forEach(function(sw)
			{
				if (sw.group === 'direct')
					return;
				var label = (sw.short ? '<code>' + esc(sw.short) + '</code>' : '') + (sw.short && sw.long ? ' ' : '') + (sw.long ? '<code>' + esc(sw.long) + '</code>' : '');
				swRows[sw.group === 'common' ? 'common' : 'other'] += ''
					+ '<tr data-key="' + esc(sw.key) + '">'
					+   '<td style="width:1%;"><input class="form-check-input dbx-sd-sw-on" type="checkbox"></td>'
					+   '<td style="width:1%; white-space:nowrap;">' + label + ' <span class="badge text-bg-light border text-dark dbx-sd-sw-bywrapper" style="display:none;" title="The start script already sets this switch">set by the script</span></td>'
					+   '<td style="width:30%;">' + (sw.hasArg ? '<input type="text" class="form-control form-control-sm dbx-sd-sw-val">' : '') + '</td>'
					+   '<td class="small text-muted">' + esc(sw.desc) + '</td>'
					+ '</tr>';
			});

			var html = ''
				+ '<div class="modal fade" tabindex="-1" aria-hidden="true">'
				+ '<div class="modal-dialog modal-xl modal-dialog-scrollable"><div class="modal-content">'
				+ '<div class="modal-header py-2" style="cursor:move;" title="Drag to move, drag an edge or a corner of the dialog to resize"><h5 class="modal-title">' + (mode === 'add' ? 'Add server' : 'Edit server <code>' + esc(server.name) + '</code>') + '</h5>'
				+   '<button type="button" class="btn-close" data-bs-dismiss="modal" aria-label="Close"></button></div>'
				+ '<div class="modal-body small">'

				// --- server
				+ '<div class="row g-2 mb-2">'
				+   '<div class="col-md-3"><label class="form-label mb-0 fw-semibold">DBMS type</label><select class="form-select form-select-sm dbx-sd-type">' + typeOpts + '</select></div>'
				+   '<div class="col-md-5"><label class="form-label mb-0 fw-semibold">Server name <span class="text-muted fw-normal">(field 1, the collector\'s <code>-S</code>)</span></label>'
				+     '<input type="text" class="form-control form-control-sm dbx-sd-name" placeholder="" autocomplete="off"><div class="form-text dbx-sd-name-hint mt-0"></div></div>'
				+   '<div class="col-md-4"><label class="form-label mb-0 fw-semibold">Group</label><select class="form-select form-select-sm dbx-sd-group">' + groupOpts + '</select>'
				+     '<input type="text" class="form-control form-control-sm mt-1 dbx-sd-newgroup" style="display:none;" placeholder="Name of the new group"></div>'
				+   '<div class="col-md-8"><label class="form-label mb-0 fw-semibold">Description <span class="text-muted fw-normal">(field 3)</span></label><input type="text" class="form-control form-control-sm dbx-sd-desc"></div>'
				+   '<div class="col-md-4 d-flex align-items-end"><div class="form-check"><input class="form-check-input dbx-sd-enabled" type="checkbox" id="dbx-sd-enabled" checked><label class="form-check-label" for="dbx-sd-enabled">Enabled <span class="text-muted">(field 2 = 1: started by DbxCentral)</span></label></div></div>'
				+ '</div>'

				// --- start script
				+ '<div class="border rounded p-2 mb-2"><div class="fw-semibold mb-1">Start command <span class="text-muted fw-normal">(field 4)</span></div>'
				+   '<div class="form-check"><input class="form-check-input dbx-sd-choice" type="radio" name="dbx-sd-choice" id="dbx-sd-ch-existing" value="existing"><label class="form-check-label" for="dbx-sd-ch-existing">An existing start script in <code>' + esc(state.scripts.binDir) + '</code> (it sets the config file, user, log and save directories)</label></div>'
				+   '<div class="ms-4 mb-1 dbx-sd-pane" data-for="existing"><div class="d-flex gap-2 align-items-center"><select class="form-select form-select-sm dbx-sd-script" style="width:auto;"></select><a href="#" class="dbx-sd-viewscript">View/Edit the script</a></div><div class="text-muted dbx-sd-scriptinfo"></div></div>'
				+   '<div class="form-check"><input class="form-check-input dbx-sd-choice" type="radio" name="dbx-sd-choice" id="dbx-sd-ch-template" value="template"><label class="form-check-label" for="dbx-sd-ch-template">A new start script, a copy of the template <code class="dbx-sd-tplname"></code> (to change things for this server later)<span class="text-danger dbx-sd-tplnote"></span></label></div>'
				+   '<div class="ms-4 mb-1 dbx-sd-pane" data-for="template"><div class="row g-2">'
				+     '<div class="col-md-4"><label class="form-label mb-0">Name of the copy in bin/</label><input type="text" class="form-control form-control-sm dbx-sd-newscript"></div>'
				+     '<div class="col-md-4"><label class="form-label mb-0">Config file (<code>-n</code>)</label><select class="form-select form-select-sm dbx-sd-conf dbx-sd-conf-t"></select></div>'
				+     '<div class="col-md-4"><label class="form-label mb-0">DBMS user (<code>-U</code>)</label><input type="text" class="form-control form-control-sm dbx-sd-user dbx-sd-user-t" autocomplete="off"></div>'
				+   '</div></div>'
				+   '<div class="form-check"><input class="form-check-input dbx-sd-choice" type="radio" name="dbx-sd-choice" id="dbx-sd-ch-direct" value="direct"><label class="form-check-label" for="dbx-sd-ch-direct">No start script: call <code class="dbx-sd-collname"></code> directly (all switches in the row)</label></div>'
				+   '<div class="ms-4 mb-1 dbx-sd-pane" data-for="direct"><div class="row g-2">'
				+     '<div class="col-md-4"><label class="form-label mb-0">Config file (<code>-n</code> <code>--noGui</code>)</label><select class="form-select form-select-sm dbx-sd-conf dbx-sd-conf-d"></select></div>'
				+     '<div class="col-md-4"><label class="form-label mb-0">DBMS user (<code>-U</code> <code>--user</code>)</label><input type="text" class="form-control form-control-sm dbx-sd-user dbx-sd-user-d" autocomplete="off"></div>'
				+     '<div class="col-md-4"><label class="form-label mb-0">SSH user, host monitoring (<code>-u</code> <code>--sshUser</code>)</label><input type="text" class="form-control form-control-sm dbx-sd-sshuser" autocomplete="off"></div>'
				+     '<div class="col-12 text-muted">Also written: <code>-S&lt;SRVNAME&gt;</code> <code>-L</code>&nbsp;<code>--logfile</code> <code>${DBXTUNE_CENTRAL_BASE}/log</code> <code>--savedir</code>&nbsp;(<code>-R</code>) <code>${DBXTUNE_CENTRAL_BASE}/data</code>, and <code>--reconfigure</code> (<code>-r</code>) for ASE.</div>'
				+   '</div></div>'
				+   '<div class="form-check"><input class="form-check-input dbx-sd-choice" type="radio" name="dbx-sd-choice" id="dbx-sd-ch-custom" value="custom"><label class="form-check-label" for="dbx-sd-ch-custom">A command of my own (written as it is)</label></div>'
				+   '<div class="ms-4 mb-1 dbx-sd-pane" data-for="custom"><input type="text" class="form-control form-control-sm font-monospace dbx-sd-custom" placeholder="${DBXTUNE_CENTRAL_BASE}/bin/start_sqlservertune' + ext + ' <SRVNAME> -A alias"></div>'
				+ '</div>'

				// --- switches
				+ '<div class="border rounded p-2 mb-2 dbx-sd-switches-box"><div class="fw-semibold mb-1">Collector switches <span class="text-muted fw-normal">(added after <code>&lt;SRVNAME&gt;</code>, long form in the row)</span></div>'
				+   '<table class="table table-sm mb-1 align-middle"><tbody>' + swRows.common + '</tbody></table>'
				+   '<details><summary class="text-muted">More switches</summary><table class="table table-sm mb-0 align-middle"><tbody>' + swRows.other + '</tbody></table></details>'
				+ '</div>'

				// --- password
				+ '<div class="border rounded p-2 mb-2"><div class="fw-semibold mb-1">Login</div>'
				+   '<div class="row g-2 align-items-end">'
				+     '<div class="col-md-3"><label class="form-label mb-0">DBMS user</label><input type="text" class="form-control form-control-sm dbx-sd-loginuser" readonly></div>'
				+     '<div class="col-md-4"><label class="form-label mb-0">Password <span class="text-muted">(empty = keep the saved one)</span></label><input type="password" class="form-control form-control-sm dbx-sd-pwd" autocomplete="new-password"></div>'
				+     '<div class="col-md-5"><button type="button" class="btn btn-sm btn-outline-primary dbx-sd-test"><i class="fa fa-plug"></i> Test connection</button></div>'
				+     '<div class="col-12 text-muted dbx-sd-pwdinfo"></div>'
				+     '<div class="col-12 dbx-sd-testres"></div>'
				+   '</div>'
				+ '</div>'

				// --- preview
				+ '<div class="fw-semibold">The row in SERVER_LIST</div>'
				+ '<pre class="mb-1 p-2 border rounded bg-body-tertiary dbx-sd-row" style="white-space:pre-wrap; word-break:break-all;"></pre>'
				+ '<div class="text-muted mb-1">Runs: <code class="dbx-sd-expanded" style="word-break:break-all;"></code></div>'
				+ '<div class="mb-1"><button type="button" class="btn btn-sm btn-outline-secondary dbx-sd-dryrun" title="Run this start command (not saved yet) in dry-run mode: nothing is started"><i class="fa fa-terminal"></i> Show the java command line it runs</button></div>'
				+ '<div class="dbx-sd-problems"></div>'
				+ '</div>'
				+ '<div class="modal-footer py-2">'
				+   '<div class="form-check me-auto"><input class="form-check-input dbx-sd-start" type="checkbox" id="dbx-sd-start"' + (mode === 'add' ? ' checked' : '') + '><label class="form-check-label" for="dbx-sd-start">' + (mode === 'add' ? 'Start the collector after saving' : 'Restart the collector after saving (if it runs, else start it)') + '</label></div>'
				+   '<button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Cancel</button>'
				+   '<button type="button" class="btn btn-sm btn-primary dbx-sd-save"><i class="fa fa-save"></i> ' + (mode === 'add' ? 'Add' : 'Save') + '</button>'
				+ '</div>'
				+ '</div></div></div>';

			var $m = $(html).appendTo(document.body);
			dlg = { $m: $m, mode: mode, original: server, touchedAlias: false, choiceTouched: mode === 'edit', buildTimer: null };
			function $d(cls) { return $m.find('.' + cls); }

			// ---- initial values
			var choice = 'existing';
			if (mode === 'edit')
			{
				var e = server.edit || {};
				$d('dbx-sd-type').val(server.dbmsType || (types[0] && types[0].key));
				$d('dbx-sd-name').val(server.name);
				$d('dbx-sd-desc').val(server.description);
				$d('dbx-sd-group').val(server.group || '');
				$d('dbx-sd-enabled').prop('checked', !!server.enabled);
				choice = e.scriptChoice || 'custom';
				$d('dbx-sd-custom').val(e.customCommand || server.command || '');
				dlg.touchedAlias = true;
			}
			else
			{
				$d('dbx-sd-type').val(types[0] ? types[0].key : '');
			}
			$m.find('.dbx-sd-choice[value="' + choice + '"]').prop('checked', true);
			onTypeChange(mode === 'edit' ? server.edit && server.edit.script : null);
			if (mode === 'edit' && server.edit && server.edit.switches)
			{
				server.edit.switches.forEach(function(sw)
				{
					var $tr = $m.find('tr[data-key="' + sw.opt + '"]');
					$tr.find('.dbx-sd-sw-on').prop('checked', true);
					$tr.find('.dbx-sd-sw-val').val(sw.value);
					if ($tr.closest('details').length) $tr.closest('details').prop('open', true);
				});
			}
			onChoiceChange();

			// ---- events
			$m.on('change', '.dbx-sd-type', function() { onTypeChange(null); scheduleBuild(); });
			$m.on('change', '.dbx-sd-choice', function() { dlg.choiceTouched = true; onChoiceChange(); scheduleBuild(); });
			$m.on('change', '.dbx-sd-script', function() { renderScriptInfo(); scheduleBuild(); });
			$m.on('change', '.dbx-sd-group', function() { $d('dbx-sd-newgroup').toggle($(this).val() === '__new__'); scheduleBuild(); });
			$m.on('input change', 'input, select', function(ev)
			{
				if ($(ev.target).closest('tr[data-key="-A"]').length) dlg.touchedAlias = true;
				if ($(ev.target).hasClass('dbx-sd-name')) suggestAlias();
				if ($(ev.target).hasClass('dbx-sd-sw-val') && $(ev.target).val()) $(ev.target).closest('tr').find('.dbx-sd-sw-on').prop('checked', true);
				if ($(ev.target).hasClass('dbx-sd-user')) $d('dbx-sd-loginuser').val($(ev.target).val());
				scheduleBuild();
			});
			$m.on('click', '.dbx-sd-viewscript', function(ev)
			{
				ev.preventDefault();
				var s = $d('dbx-sd-script').val();
				if (!s) return;
				// Hide this dialog (keeps what you typed), edit the script, then come back with what the script now sets
				dlg.suspended = true;
				$m.one('hidden.bs.modal', function()
				{
					openFile('bin/' + s, function(savedCount)
					{
						function back() { dlg.suspended = false; dlg.modal.show(); }
						if (savedCount > 0)
							loadScripts(function() { renderScriptInfo(); scheduleBuild(); back(); });
						else
							back();
					});
				});
				dlg.modal.hide();
			});
			$m.on('click', '.dbx-sd-test', testConnection);
			$m.on('click', '.dbx-sd-dryrun', function()
			{
				// The row as it is now (not saved). Hide this dialog (keeps what you typed), show the result, then come back
				var sp = spec();
				delete sp.dbmsPassword;
				dlg.suspended = true;
				$m.one('hidden.bs.modal', function()
				{
					showCommandDialog({ name: sp.name || '?', running: mode === 'edit' && server.running }, 'dryRunEdited', sp,
						function() { dlg.suspended = false; dlg.modal.show(); });
				});
				dlg.modal.hide();
			});
			$m.on('click', '.dbx-sd-save', save);
			$m.on('hidden.bs.modal', function() { if (dlg && dlg.suspended) return; $m.remove(); dlg = null; });

			makeMovableResizable($m, 500, 300);

			dlg.modal = new bootstrap.Modal($m[0]);
			dlg.modal.show();
			suggestAlias();
			scheduleBuild();

			function curType()
			{
				var k = $d('dbx-sd-type').val();
				for (var i = 0; i < types.length; i++)
					if (types[i].key === k) return types[i];
				return null;
			}

			function onTypeChange(selectScript)
			{
				var t = curType();
				if (!t) return;
				$d('dbx-sd-tplname').text(t.template);
				$d('dbx-sd-collname').text('${DBXTUNE_HOME}/bin/' + t.key + 'tune' + ext);
				var hints = {
					ase: 'ASE name in the interfaces file (sql.ini), or host:port',
					rs: 'Replication Server name in the interfaces file, or host:port',
					sqlserver: 'host, host:port or HOST\\INSTANCE (then add -A)',
					postgres: 'host or host:port (then add -A)',
					mysql: 'host or host:port',
					oracle: 'host:port/serviceName (add -A, it is needed)',
					db2: 'host:port/DBNAME, one collector per database (add -A)'
				};
				$d('dbx-sd-name').attr('placeholder', hints[t.key] || '');
				$d('dbx-sd-name-hint').text(hints[t.key] || '');

				// existing wrappers: the ones of this type first
				var ws = state.scripts.wrappers || [];
				var mine = ws.filter(function(w) { return w.dbmsType === t.key; });
				var other = ws.filter(function(w) { return w.dbmsType !== t.key; });
				function wOpt(w) { return '<option value="' + esc(w.name) + '">' + esc(w.name) + (w.usable ? '' : ' (does not start a collector)') + '</option>'; }
				var opts = mine.map(wOpt).join('');
				if (other.length)
					opts += '<optgroup label="Other types">' + other.map(wOpt).join('') + '</optgroup>';
				$d('dbx-sd-script').html(opts || '<option value="">(no start script in bin/)</option>');
				if (selectScript) $d('dbx-sd-script').val(selectScript);

				// The template: some Windows .bat templates are only "echo SORRY NOT YET IMPLEMENTED"
				var tplW = (state.scripts.templates || []).filter(function(w) { return w.dbmsType === t.key; })[0];
				var tplUsable = !!(tplW && tplW.usable);
				$m.find('#dbx-sd-ch-template').prop('disabled', !tplUsable);
				$d('dbx-sd-tplnote').text(tplUsable ? '' : (tplW ? ' - not usable: ' + tplW.name + ' does not start a collector yet' : ' - there is no template'));

				// A new server: the best choice for this type (unless the user picked one)
				var cur = $m.find('.dbx-sd-choice:checked').val();
				var hasExisting = mine.some(function(w) { return w.usable; });
				if (!dlg.choiceTouched)
					cur = hasExisting ? 'existing' : (tplUsable ? 'template' : 'direct');
				else if (cur === 'template' && !tplUsable)
					cur = 'direct';
				if (cur)
				{
					$m.find('.dbx-sd-choice[value="' + cur + '"]').prop('checked', true);
					if (hasExisting && !selectScript) $d('dbx-sd-script').val(mine.filter(function(w) { return w.usable; })[0].name);
				}

				// config files of this type (the GENERIC ones, see the Config Files section)
				var confs = (t.confFiles && t.confFiles.length) ? t.confFiles : [t.key + '.GENERIC.conf'];
				var confOpts = confs.map(function(c) { return '<option value="' + esc(c) + '">' + esc(c) + '</option>'; }).join('');
				$d('dbx-sd-conf').html(confOpts);
				$d('dbx-sd-conf').val(t.key + '.GENERIC.conf');

				// the template's user as the default
				var tpl = (state.scripts.templates || []).filter(function(w) { return w.dbmsType === t.key; })[0];
				if (tpl && tpl.dbmsUser && !$d('dbx-sd-user-t').val()) $d('dbx-sd-user').val(tpl.dbmsUser);
				suggestScriptName();
				renderScriptInfo();
			}

			function suggestScriptName()
			{
				var t = curType();
				if (!t) return;
				var n = ($d('dbx-sd-name').val() || '').split(/[:\/\\.]/)[0].replace(/[^A-Za-z0-9_-]/g, '_');
				$d('dbx-sd-newscript').val('start_' + t.key + 'tune' + (n ? '_' + n : '') + ext);
			}

			/** Name with / \ : ; -> suggest -A (unless the user typed one) */
			function suggestAlias()
			{
				suggestScriptName();
				if (dlg.touchedAlias) return;
				var name = ($d('dbx-sd-name').val() || '').trim();
				var $tr = $m.find('tr[data-key="-A"]');
				if (/[\/\\:;]/.test(name))
				{
					var alias;
					if (/:\d+\//.test(name))            // host:port/SERVICE -> host-SERVICE
						alias = name.split(':')[0] + '-' + name.split('/').pop();
					else if (name.indexOf('\\') >= 0)   // HOST\INSTANCE -> HOST__INSTANCE
						alias = name.replace(/\\/g, '__');
					else
						alias = name.split(':')[0];     // host:port -> host
					$tr.find('.dbx-sd-sw-val').val(alias.replace(/[^A-Za-z0-9_.-]/g, '_'));
					$tr.find('.dbx-sd-sw-on').prop('checked', true);
				}
				else
				{
					$tr.find('.dbx-sd-sw-val').val('');
					$tr.find('.dbx-sd-sw-on').prop('checked', false);
				}
			}

			function currentWrapper()
			{
				var c = $m.find('.dbx-sd-choice:checked').val();
				if (c === 'existing')
				{
					var n = $d('dbx-sd-script').val();
					return (state.scripts.wrappers || []).filter(function(w) { return w.name === n; })[0] || null;
				}
				if (c === 'template')
				{
					var t = curType();
					return (state.scripts.templates || []).filter(function(w) { return t && w.dbmsType === t.key; })[0] || null;
				}
				return null;
			}

			function renderScriptInfo()
			{
				var c = $m.find('.dbx-sd-choice:checked').val();
				var w = currentWrapper();
				if (c === 'existing' && w)
					$d('dbx-sd-scriptinfo').html('Sets: ' + (w.switches.length ? w.switches.map(function(s) { return '<code>' + esc(s) + '</code>'; }).join(' ') : 'nothing found')
						+ (w.cfgFile ? ' &middot; config: <code>' + esc(w.cfgFile) + '</code>' : '') + (w.dbmsUser ? ' &middot; user: <code>' + esc(w.dbmsUser) + '</code>' : ''));
				else
					$d('dbx-sd-scriptinfo').empty();

				// the switches the script already sets: shown, not repeated
				var set = (c === 'existing' || c === 'template') && w ? w.switches : (c === 'direct' ? ['-n', '-U', '-S', '-u', '-L', '-R', '-r'] : []);
				$m.find('.dbx-sd-switches-box tr[data-key]').each(function()
				{
					var by = set.indexOf($(this).attr('data-key')) >= 0;
					$(this).find('.dbx-sd-sw-bywrapper').toggle(by).text(c === 'direct' ? 'set above' : 'set by the script');
					$(this).find('.dbx-sd-sw-on').prop('disabled', by);
					if (by) $(this).find('.dbx-sd-sw-on').prop('checked', false);
				});

				// the login user
				var user = c === 'existing' ? (w && w.dbmsUser) : (c === 'template' ? $d('dbx-sd-user-t').val() : (c === 'direct' ? $d('dbx-sd-user-d').val() : ''));
				$d('dbx-sd-loginuser').val(user || '').prop('readonly', c === 'existing' || c === 'template' || c === 'direct').attr('title', c === 'existing' ? 'Set by the start script (dbmsUser=...)' : '');
			}

			function onChoiceChange()
			{
				var c = $m.find('.dbx-sd-choice:checked').val();
				$m.find('.dbx-sd-pane').each(function() { $(this).toggle($(this).attr('data-for') === c); });
				$d('dbx-sd-switches-box').toggle(c !== 'custom');
				if (c === 'template') $d('dbx-sd-user-d').val($d('dbx-sd-user-t').val());
				if (c === 'direct')   $d('dbx-sd-user-t').val($d('dbx-sd-user-d').val());
				renderScriptInfo();
			}

			function spec()
			{
				var c = $m.find('.dbx-sd-choice:checked').val();
				var g = $d('dbx-sd-group').val();
				var switches = [];
				if (c !== 'custom')
				{
					$m.find('.dbx-sd-switches-box tr[data-key]').each(function()
					{
						if ($(this).find('.dbx-sd-sw-on').is(':checked') && !$(this).find('.dbx-sd-sw-on').is(':disabled'))
							switches.push({ opt: $(this).attr('data-key'), value: ($(this).find('.dbx-sd-sw-val').val() || '').trim() });
					});
				}
				var user = c === 'template' ? $d('dbx-sd-user-t').val() : (c === 'direct' ? $d('dbx-sd-user-d').val() : $d('dbx-sd-loginuser').val());
				return {
					originalName:  mode === 'edit' ? server.name : null,
					name:          ($d('dbx-sd-name').val() || '').trim(),
					enabled:       $d('dbx-sd-enabled').is(':checked'),
					description:   $d('dbx-sd-desc').val() || '',
					group:         g === '__new__' ? ($d('dbx-sd-newgroup').val() || '').trim() : (mode === 'edit' && g === (server.group || '') ? null : g),
					dbmsType:      $d('dbx-sd-type').val(),
					scriptChoice:  c,
					script:        $d('dbx-sd-script').val() || '',
					newScriptName: ($d('dbx-sd-newscript').val() || '').trim(),
					confFile:      c === 'template' ? $d('dbx-sd-conf-t').val() : $d('dbx-sd-conf-d').val(),
					dbmsUser:      (user || '').trim(),
					sshUser:       ($d('dbx-sd-sshuser').val() || '').trim(),
					customCommand: ($d('dbx-sd-custom').val() || '').trim(),
					dbmsPassword:  $d('dbx-sd-pwd').val() || '',
					switches:      switches
				};
			}

			function scheduleBuild()
			{
				if (!dlg) return;
				clearTimeout(dlg.buildTimer);
				dlg.buildTimer = setTimeout(buildRow, 250);
			}

			function renderProblems(problems)
			{
				var h = '';
				(problems || []).forEach(function(p)
				{
					h += '<div class="' + (p.error ? 'text-danger' : 'text-warning-emphasis') + '"><i class="fa ' + (p.error ? 'fa-times-circle' : 'fa-exclamation-triangle') + '"></i> ' + esc(p.message) + '</div>';
				});
				$d('dbx-sd-problems').html(h);
			}

			function buildRow()
			{
				var sp = spec();
				delete sp.dbmsPassword;
				post('buildRow', sp).done(function(res)
				{
					if (!dlg) return;
					$d('dbx-sd-row').text(res.row || '(not complete yet)');
					$d('dbx-sd-expanded').text(res.commandExpanded || '');
					renderProblems(res.problems);
					$d('dbx-sd-save').prop('disabled', !!res.hasErrors);
					if (res.dbmsUser && !$d('dbx-sd-loginuser').val()) $d('dbx-sd-loginuser').val(res.dbmsUser);
					$d('dbx-sd-pwdinfo').html(res.passwordKey
						? 'The password is saved encrypted in the password file (as <code>dbxPassword</code> does) for user <code>' + esc(res.dbmsUser || '?') + '</code>, server <code>' + esc(res.passwordKey) + '</code> &mdash; the name the collector looks it up with (the alias, or the host part of the name).'
						: '');
				}).fail(function(xhr) { renderProblems([{ error: true, message: errMsg(xhr) }]); });
			}

			function testConnection()
			{
				var sp = spec();
				$d('dbx-sd-testres').html('<span class="text-muted"><i class="fa fa-spinner fa-spin"></i> Connecting...</span>');
				$d('dbx-sd-test').prop('disabled', true);
				post('testConnection', sp)
					.done(function(res)
					{
						$d('dbx-sd-testres').html(res.ok
							? '<span class="text-success"><i class="fa fa-check-circle"></i> ' + esc(res.message) + '</span>'
							: '<span class="text-danger"><i class="fa fa-times-circle"></i> ' + esc(res.message) + '</span> <span class="text-muted">(' + esc(res.url) + ')</span>');
					})
					.fail(function(xhr) { $d('dbx-sd-testres').html('<span class="text-danger"><i class="fa fa-times-circle"></i> ' + esc(errMsg(xhr)) + '</span>'); })
					.always(function() { $d('dbx-sd-test').prop('disabled', false); });
			}

			function save()
			{
				var sp = spec();
				var startAfter = $d('dbx-sd-start').is(':checked');
				var wasRunning = mode === 'edit' && server.running;
				sp.start = startAfter && !wasRunning;
				$d('dbx-sd-save').prop('disabled', true);
				post('save', sp)
					.done(function(res)
					{
						dlg.modal.hide();
						var msg = (res.messages || []).map(esc).join('<br>');
						if (res.start)
							msg += '<br>' + esc(res.start.message || '');
						showMsg(msg, res.start && res.start.status === 'FAILED' ? 'danger' : 'success');
						loadList();
						loadScripts();
						$(document).trigger('dbxServerListChanged');
						if (startAfter && wasRunning)
							serverAction('restart', sp.name, true);
						else if (res.start && res.start.status !== 'FAILED')
							waitForState(sp.name, true, function(ok, st)
							{
								showMsg(msg + '<br>' + (ok ? '<b>Running</b>' + (st && st.pid ? ' (pid ' + esc(st.pid) + ')' : '') + '.'
									: '<b>Not running after 60 seconds.</b>' + (st && st.consoleTail ? ' The end of ' + esc(st.consoleFile) + ':<pre class="small mb-0 mt-1" style="max-height:30vh; overflow:auto;">' + esc(st.consoleTail) + '</pre>' : '')), ok ? 'success' : 'warning');
							});
					})
					.fail(function(xhr)
					{
						$d('dbx-sd-save').prop('disabled', false);
						renderProblems([{ error: true, message: errMsg(xhr) }]);
					});
			}
		}

		// -----------------------------------------------------------------
		// Show the start command: SERVER_LIST field 4, expanded, and the java command line the scripts would run now
		// (op=dryRun: the launcher prints it instead of starting java), + the one a running collector was started with
		// -----------------------------------------------------------------
		// op/params: 'dryRun' (the saved row, default) or 'dryRunEdited' (the row in the Edit/Add dialog); onClose() when it is gone
		function showCommandDialog(s, op, params, onClose)
		{
			var edited = op === 'dryRunEdited';
			var raw = {}; // the java command lines as one line (what the copy buttons copy): { java, running }
			function pre(txt, cls) { return '<pre class="mb-2 p-2 border rounded bg-body-tertiary small ' + (cls || '') + '" style="white-space:pre-wrap; word-break:break-all;">' + esc(txt) + '</pre>'; }
			function copyBtn(id) { return ' <button type="button" class="btn btn-sm btn-link p-0 dbx-sc-copy" data-copy="' + id + '" title="Copy (as one line)"><i class="fa fa-clipboard"></i></button>'; }

			// One line per switch: "java", the JVM options, the main class, then the program switches, each with its value
			function cmdLines(str)
			{
				var tokens = str.match(/(?:[^\s"]+|"[^"]*")+/g) || [];
				// JVM options with the value as the next word (the others are -Xmx..., -Dname=value, -XX:...)
				var JVM_VALUE_OPTS = ['-cp', '-classpath', '--class-path', '-p', '--module-path', '--add-modules', '--add-opens', '--add-exports', '--add-reads', '-jar'];
				// The collector switches the page knows (exact words): -U takes a value, -r does not
				var known = {};
				(state.switches || []).forEach(function(sw)
				{
					if (sw.short) known[sw.short] = sw.hasArg;
					if (sw.long)  known[sw.long]  = sw.hasArg;
					if (sw.long && !sw.short) known[sw.long.substring(1)] = sw.hasArg; // -localHostMon (older rows: a long name with one dash)
				});
				var lines = [], i = 0;
				if (tokens.length && /(^|[\\\/])java(\.exe)?"?$/i.test(tokens[0]))
					lines.push({ text: tokens[i++], indent: 0 });
				for (; i < tokens.length && tokens[i].charAt(0) === '-'; i++)
				{
					var t = tokens[i];
					if (JVM_VALUE_OPTS.indexOf(t) >= 0 && i + 1 < tokens.length)
						t += ' ' + tokens[++i];
					lines.push({ text: t, indent: 1 });
				}
				if (i < tokens.length)
					lines.push({ text: tokens[i++], indent: 0 }); // the main class
				for (; i < tokens.length; i++)
				{
					var a = tokens[i], next = tokens[i + 1];
					// A switch takes the next word unless that is a switch too (the collectors have no plain arguments)
					var takesValue = a.charAt(0) === '-' && next !== undefined
						&& (known.hasOwnProperty(a) ? known[a] : next.charAt(0) !== '-');
					if (takesValue)
						a += ' ' + tokens[++i];
					lines.push({ text: a, indent: 1 });
				}
				// Compared without quotes: cmd.exe's echo keeps them (-Dx="C:\dir"), the JVM gets the value without them
				lines.forEach(function(l) { l.key = l.text.replace(/"/g, ''); });
				return lines;
			}

			// The java command line in a box: one switch per line (lines not in 'other' highlighted), or as one line
			function cmdBox(str, other, cls)
			{
				if (oneLine())
					return pre(str, cls);
				var otherKeys = other ? cmdLines(other).map(function(l) { return l.key; }) : null;
				var html = cmdLines(str).map(function(l)
				{
					var diff = otherKeys && otherKeys.indexOf(l.key) < 0;
					return '<div' + (diff ? ' class="bg-warning-subtle fw-semibold" title="Not in the other command line"' : '') + ' style="padding-left:' + (l.indent * 2) + 'em; text-indent:-1em; margin-left:1em;">' + esc(l.text) + '</div>';
				}).join('');
				return '<div class="mb-2 p-2 border rounded bg-body-tertiary small font-monospace ' + (cls || '') + '" style="word-break:break-all;">' + html + '</div>';
			}

			// "Show one switch per line" (default on), remembered in the browser
			var PER_LINE_KEY = 'dbxServerAdmin.cmdSwitchPerLine';
			var perLine = true;
			try { perLine = localStorage.getItem(PER_LINE_KEY) !== 'false'; } catch (e) {}
			function oneLine() { return ! perLine; }

			var $m = $('<div class="modal fade" tabindex="-1" aria-hidden="true">'
				+ '<div class="modal-dialog modal-xl modal-dialog-scrollable"><div class="modal-content">'
				+ '<div class="modal-header py-2"><h5 class="modal-title">Start command of <code>' + esc(s.name) + '</code>' + (edited ? ' <span class="badge text-bg-warning">not saved yet</span>' : '') + '</h5>'
				+   '<button type="button" class="btn-close" data-bs-dismiss="modal" aria-label="Close"></button></div>'
				+ '<div class="modal-body small">'
				+   '<div class="fw-semibold">' + (edited ? 'The row as edited' : 'In SERVER_LIST') + ' <span class="text-muted fw-normal">(field 4)</span></div>' + pre('', 'dbx-sc-cmd')
				+   '<div class="fw-semibold">Runs</div>' + pre('', 'dbx-sc-expanded')
				+   '<div class="dbx-sc-result"><i class="fa fa-spinner fa-spin"></i> Running the start command in dry-run mode (<code>DBXTUNE_DRYRUN=1</code>: nothing is started)...</div>'
				+ '</div>'
				+ '<div class="modal-footer py-2"><button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Close</button></div>'
				+ '</div></div></div>');
			$('body').append($m);
			$m.on('hidden.bs.modal', function() { $m.remove(); if (onClose) onClose(); });
			$m.on('click', '.dbx-sc-copy', function()
			{
				var txt = raw[$(this).attr('data-copy')];
				if (txt && navigator.clipboard) navigator.clipboard.writeText(txt);
			});
			$m.on('change', '.dbx-sc-perline', function()
			{
				perLine = $(this).is(':checked');
				try { localStorage.setItem(PER_LINE_KEY, perLine ? 'true' : 'false'); } catch (e) {}
				renderCmds();
			});
			function renderCmds()
			{
				if (raw.java)
					$m.find('.dbx-sc-java').replaceWith(cmdBox(raw.java, raw.running, 'dbx-sc-java'));
				if (raw.running)
					$m.find('.dbx-sc-running').replaceWith(cmdBox(raw.running, raw.java, 'dbx-sc-running'));
			}
			new bootstrap.Modal($m[0]).show();

			post(op || 'dryRun', params || { name: s.name })
				.done(function(res)
				{
					// The server's copies: passwords masked
					$m.find('.dbx-sc-cmd').text(res.command || '');
					$m.find('.dbx-sc-expanded').text(res.commandExpanded || '');

					var h = '';
					if (res.message)
						h += '<div class="alert alert-warning py-1 px-2 mb-2">' + esc(res.message) + '</div>';
					raw.java    = res.javaCmd    || null;
					raw.running = res.runningCmd || null;
					var both = raw.java && raw.running;
					if (raw.java || raw.running)
						h += '<div class="form-check mb-1"><input class="form-check-input dbx-sc-perline" type="checkbox" id="dbx-sc-perline"' + (perLine ? ' checked' : '') + '>'
							+ '<label class="form-check-label" for="dbx-sc-perline">Show one switch per line <span class="text-muted">(else: as executed)</span></label></div>';
					if (raw.java)
						h += '<div class="fw-semibold">Java command line the start scripts would run now' + copyBtn('java') + '</div>' + cmdBox(raw.java, raw.running, 'dbx-sc-java');

					if (raw.running)
					{
						h += '<div class="fw-semibold">The running collector was started with' + copyBtn('running') + '</div>' + cmdBox(raw.running, raw.java, 'dbx-sc-running');
						if (both)
						{
							var keysOf = function(str) { return cmdLines(str).map(function(l) { return l.key; }).sort().join('\n'); };
							if (keysOf(raw.java) === keysOf(raw.running))
								h += '<div class="alert alert-success py-1 px-2 mb-2"><i class="fa fa-check"></i> The running collector uses the same command line.</div>';
							else
								h += '<div class="alert alert-warning py-1 px-2 mb-2"><i class="fa fa-exclamation-triangle"></i> '
									+ (edited ? 'The running collector uses another command line: save, and restart it, to use this one.'
									          : 'The start scripts (or the files they read) changed after the collector was started: restart it to use the new command line.')
									+ ' <span class="text-muted">(The lines that differ are highlighted, with "Show one switch per line".)</span></div>';
						}
					}
					else if (s.running)
						h += '<div class="text-muted mb-2">The collector runs, but its info file has no command line (it was started by an older version): restart it to see it here.</div>';

					h += '<details' + (res.javaCmd ? '' : ' open') + '><summary class="text-muted">Output of the start scripts (exit code ' + esc(res.exitCode === null ? '-' : res.exitCode) + ', ' + esc(res.elapsedMs) + ' ms)</summary>' + pre(res.output || '(none)') + '</details>';
					h += '<div class="text-muted">Note: what the start script does before it calls the DbxTune launcher (for example reading <code>DBXTUNE.env</code>) is done as by Start. '
						+ (state.scripts && state.scripts.isWindows ? 'With the DbxStarter service, Start runs as the service account, which may have another environment.' : '') + '</div>';
					$m.find('.dbx-sc-result').html(h);
				})
				.fail(function(xhr) { $m.find('.dbx-sc-result').html('<div class="alert alert-danger py-1 px-2 mb-0" style="white-space:pre-wrap;">' + esc(errMsg(xhr)) + '</div>'); });
		}

		/** Edit SERVER_LIST or a start script in a modal (dbxConfUpdateAdmin.editFile); onClose(savedCount) when it is gone */
		function openFile(id, onClose)
		{
			if (window.dbxConfUpdateAdmin && typeof window.dbxConfUpdateAdmin.editFile === 'function')
				window.dbxConfUpdateAdmin.editFile(id, { onClose: onClose });
			else if (onClose)
				onClose(0);
		}

		// -----------------------------------------------------------------
		// Saved passwords (the password file of the OS user running DbxCentral): which server uses which entry (DBMS / SSH), what is missing.
		// A password never comes to the browser: Test logs in on the server, Set/Change only writes.
		// -----------------------------------------------------------------
		var PWD_OPEN_KEY = 'dbxServerAdmin.savedPasswords.open';

		function loadPasswords()
		{
			$el('dbx-pw-status').html('<i class="fa fa-spinner fa-spin"></i> Reading the password file and what each collector uses...');
			$.ajax({ url: API_URL, data: { op: 'passwords' }, dataType: 'json', cache: false })
				.done(function(res) { state.pwd = res; renderPasswords(); renderLoginCells(); })
				.fail(function(xhr) { $el('dbx-pw-status').html('<span class="text-danger">Could not read the saved passwords: ' + esc(errMsg(xhr)) + '</span>'); });
		}

		function usesOf(server)
		{
			return state.pwd ? state.pwd.uses.filter(function(u) { return u.server === server; }) : [];
		}

		function typeBadge(type)
		{
			return type === 'ssh'
				? '<span class="badge text-bg-info" title="SSH login (Host Monitoring)">SSH</span>'
				: '<span class="badge text-bg-primary" title="DBMS login">DBMS</span>';
		}

		function whereText(u)
		{
			return (u.loginUser || u.user) + (u.host ? ' @ ' + u.host : '') + (u.user !== u.loginUser ? ' (password key \'' + u.user + '\')' : '');
		}

		/** How the entry of a login matched, as a small badge: a fallback to the "any server" entry, or a match on the short host name (else '') */
		function matchBadge(u)
		{
			if (u.match === 'anyServer' && u.host)
				return ' <span class="badge text-bg-warning" title="There is no \'' + esc(u.user + ': ' + u.host) + '\' entry: the entry for any server is used">fallback</span>';
			if (u.match === 'shortHost')
				return ' <span class="badge text-bg-light border text-dark" title="\'' + esc(u.host) + '\' matched the entry \'' + esc(u.entryServer) + '\' on the short host name (the domain is not compared)">short host name</span>';
			return '';
		}

		/** The DBMS / SSH login of a server, in the server table */
		function loginBadge(u)
		{
			var label = u.type === 'ssh' ? 'SSH' : 'DBMS';
			var tip   = whereText(u);
			// No password: GCP IAM token (DBMS) or Host Monitoring from a Cloud API; click = test it
			if (u.passwdFrom === 'gcpIam' || u.passwdFrom === 'cloud')
			{
				var cred = u.credFile === null || u.credFile === undefined ? '' : (u.credFile ? 'credentials file ' + u.credFile : 'Application Default Credentials (of the collector\'s OS user)');
				var what = u.passwdFrom === 'gcpIam'
					? 'GCP IAM login as ' + u.loginUser + ': no password, an OAuth2 token at connect time'
					: 'Host Monitoring from the Cloud API (' + u.cloud + '): no SSH, no password';
				var t = what + (cred ? '. Uses the ' + cred : '') + (u.credProblem ? '.\nPROBLEM: ' + u.credProblem : '') + '.\nClick to test (gets a token' + (u.passwdFrom === 'gcpIam' ? ' and logs in' : '') + ', on the DbxCentral host)';
				var txt = u.passwdFrom === 'gcpIam' ? '<i class="fa fa-cloud"></i> DBMS: GCP IAM' : '<i class="fa fa-cloud"></i> ' + esc((u.cloud || 'Cloud').split(' ')[0]);
				return '<a href="#" class="badge ' + (u.credProblem ? 'text-bg-danger' : 'text-bg-info') + ' text-decoration-none dbx-pw-testuse" data-server="' + esc(u.server) + '" data-type="' + esc(u.type) + '" title="' + esc(t) + '">' + txt + '</a>';
			}
			if (u.passwdFrom === 'keyFile')     return '<span class="badge text-bg-light border text-dark" title="' + esc(tip) + ': SSH key file">' + label + ': key file</span>';
			if (u.passwdFrom === 'commandLine') return '<span class="badge text-bg-light border text-dark" title="' + esc(tip) + ': the password is in the start command">' + label + ': start cmd</span>';
			if (u.passwdFrom === 'configFile')  return '<span class="badge text-bg-light border text-dark" title="' + esc(tip) + ': the password is in the config file">' + label + ': config file</span>';
			if (u.passwdFrom === 'notNeeded')   return '<span class="badge text-bg-light border text-dark" title="' + esc(tip) + ': no password needed">' + label + ': -</span>';
			if (u.missing)
				return '<a href="#" class="badge text-bg-danger text-decoration-none dbx-pw-set" data-server="' + esc(u.server) + '" data-type="' + esc(u.type) + '" title="' + esc(tip) + ': no entry in the password file. Click to set it">'
					+ '<i class="fa fa-key"></i> ' + label + ': missing</a>';
			if (u.found === false)
				return '<span class="badge text-bg-warning" title="' + esc(tip) + ': the collector found no entry when it started (the entry was added later): restart it">' + label + ': restart</span>';
			var how = u.match === 'anyServer' && u.host ? ' - FALLBACK to the entry for any server (no \'' + u.user + ': ' + u.host + '\' entry)'
				: (u.match === 'shortHost' ? ' - matched \'' + u.entryServer + '\' on the short host name' : '');
			return '<a href="#" class="badge text-decoration-none dbx-pw-goto ' + (u.match === 'anyServer' && u.host ? 'text-bg-success border border-warning border-2' : 'text-bg-success') + '" data-row="' + esc(u.entryRow) + '" data-type="' + esc(u.type) + '" title="' + esc(tip) + ', row ' + esc(u.entryRow) + ' in the password file' + how + (u.source === 'startCommand' ? ' (collector not running: from its start command)' : '') + '.\nClick to show it in Saved passwords"><i class="fa fa-key"></i> ' + label + '</a>';
		}

		function renderLoginCells()
		{
			$el('dbx-sa-tbody').find('tr[data-name]').each(function()
			{
				var $td = $(this).find('.dbx-sa-logins');
				if (!state.pwd) { $td.html('<span class="text-muted"><i class="fa fa-spinner fa-spin"></i></span>'); return; }
				var uses = usesOf($(this).attr('data-name'));
				$td.html(uses.length ? uses.map(loginBadge).join(' ') : '<span class="text-muted" title="The start command could not be read (dry run)">?</span>');
			});
		}

		function renderPasswords()
		{
			var p = state.pwd;
			var filter = $el('dbx-pw-filter').val() || 'all';
			$el('dbx-pw-file').text(p.file);
			$el('dbx-pw-status').empty();

			// One row per (entry, type): an entry used both as DBMS and SSH password shows twice
			var rows = [];
			p.entries.forEach(function(e)
			{
				var types = {};
				e.usedBy.forEach(function(u) { types[u.type] = true; });
				var tl = Object.keys(types);
				if (tl.length === 0)
					tl = [e.ssh ? 'ssh' : null];
				tl.forEach(function(t) { rows.push({ entry: e, type: t, usedBy: e.usedBy.filter(function(u) { return u.type === t; }) }); });
			});
			var missing = p.uses.filter(function(u) { return u.missing; });

			// The warning line
			var nCred     = p.uses.filter(function(u) { return u.credProblem; }).length;
			var nMissDbms = missing.filter(function(u) { return u.type === 'dbms'; }).length;
			var nMissSsh  = missing.length - nMissDbms;
			var nUnused   = p.entries.filter(function(e) { return e.usedBy.length === 0; }).length;
			var nV1       = p.entries.filter(function(e) { return e.version === 1; }).length;
			var warn = [];
			if (nMissDbms) warn.push(nMissDbms + ' server(s) have no DBMS password');
			if (nMissSsh)  warn.push(nMissSsh  + ' server(s) have no SSH password');
			if (nCred)     warn.push(nCred     + ' server(s) have a problem with the GCP credentials file (red cloud badge in the Logins column)');
			if (nUnused)   warn.push(nUnused   + ' entr' + (nUnused === 1 ? 'y is' : 'ies are') + ' not used by any server in SERVER_LIST');
			if (nV1)       warn.push(nV1       + ' entr' + (nV1 === 1 ? 'y uses' : 'ies use') + ' the old encryption (v1): upgrade with <code>dbxPassword' + (state.list && state.list.isWindows ? '.bat' : '.sh') + ' upgrade</code>, or Change it here');
			var top = '';
			if (p.insecure)
				top += '<div class="alert alert-danger py-1 px-2 mb-2 small"><i class="fa fa-unlock"></i> This page is not on HTTPS: a password you set here goes over the network as plain text.</div>';
			if (!p.fileExists)
				top += '<div class="alert alert-info py-1 px-2 mb-2 small">The file <code>' + esc(p.file) + '</code> does not exist yet: it is created when you set the first password.</div>';
			if (warn.length)
				top += '<div class="alert alert-warning py-1 px-2 mb-2 small"><i class="fa fa-exclamation-triangle"></i> ' + warn.join('. ') + '.</div>';
			$el('dbx-pw-top').html(top);
			$el('dbx-pw-count').html(p.entries.length + ' entries' + (missing.length ? ' <span class="badge text-bg-danger">' + missing.length + ' missing</span>' : ''));

			var html = '';
			rows.forEach(function(r)
			{
				var e = r.entry;
				var problem = r.usedBy.length === 0 || e.version === 1;
				if ((filter === 'dbms' && r.type !== 'dbms') || (filter === 'ssh' && r.type !== 'ssh') || (filter === 'problems' && !problem))
					return;

				var used = r.usedBy.length === 0
					? '<span class="badge text-bg-warning">not used</span>'
					: r.usedBy.map(function(u)
						{
							return '<span class="text-nowrap">' + esc(u.server)
								+ (u.host && u.host !== e.server ? ' <span class="text-muted" title="The server/host the collector looks up">(' + esc(u.host) + ')</span>' : '')
								+ matchBadge(u)
								+ (u.loginUser && u.loginUser !== u.user ? ' <span class="text-muted">(logs in as <code>' + esc(u.loginUser) + '</code>)</span>' : '')
								+ (u.found === false ? ' <span class="badge text-bg-warning" title="The collector found no entry when it started: restart it">restart</span>' : '')
								+ (u.source === 'startCommand' ? ' <span class="text-muted" title="The collector is not running: from a dry run of its start command">(stopped)</span>' : '')
								+ ' <span class="dbx-pw-res" data-server="' + esc(u.server) + '" data-type="' + esc(u.type) + '"></span></span>';
						}).join('<br>');

				html += '<tr data-row="' + esc(e.row) + '" data-user="' + esc(e.user) + '" data-srv="' + esc(e.server || '') + '" data-type="' + esc(r.type || '') + '">'
					+ '<td class="text-end text-muted">' + esc(e.row) + '</td>'
					+ '<td>' + (r.type ? typeBadge(r.type) : '<span class="text-muted">-</span>') + '</td>'
					+ '<td><code>' + esc(e.user) + '</code></td>'
					+ '<td>' + (e.server ? esc(e.server) : '<i class="text-muted">(any server)</i>') + '</td>'
					+ '<td>' + used + '</td>'
					+ '<td>' + (e.version === 1 ? '<span class="badge text-bg-warning" title="Old encryption: upgrade it">v1</span>' : 'v2') + '</td>'
					+ '<td class="text-end text-nowrap"><div class="btn-group btn-group-sm">'
					+   (r.usedBy.length ? '<button type="button" class="btn btn-outline-primary dbx-pw-test" title="Log in with the saved password, for each server that uses it"><i class="fa fa-plug"></i> Test</button>' : '')
					+   '<button type="button" class="btn btn-outline-secondary dbx-pw-change" title="Set a new password for this entry"><i class="fa fa-pencil"></i> Change</button>'
					+   '<button type="button" class="btn btn-outline-danger dbx-pw-remove" title="Remove this entry from the password file"><i class="fa fa-trash"></i></button>'
					+ '</div></td>'
					+ '</tr>';
			});
			missing.forEach(function(u)
			{
				if ((filter === 'dbms' && u.type !== 'dbms') || (filter === 'ssh' && u.type !== 'ssh'))
					return;
				html += '<tr class="table-danger">'
					+ '<td class="text-end text-muted" title="Not in the password file">-</td>'
					+ '<td>' + typeBadge(u.type) + '</td>'
					+ '<td><code>' + esc(u.user) + '</code></td>'
					+ '<td>' + (u.host ? esc(u.host) : '<span class="badge text-bg-warning" title="The SSH host is not known for a stopped collector without -s / conn.sshHostname: start it, then refresh">host unknown</span>') + '</td>'
					+ '<td>' + esc(u.server) + (u.loginUser !== u.user ? ' <span class="text-muted">(<code>-u ' + esc(u.loginUser) + ':' + esc(u.user) + '</code>)</span>' : '') + ': <b>no entry</b>'
					+   (u.source === 'startCommand' ? ' <span class="text-muted">(stopped)</span>' : '') + '</td>'
					+ '<td>-</td>'
					+ '<td class="text-end"><button type="button" class="btn btn-sm btn-danger dbx-pw-set" data-server="' + esc(u.server) + '" data-type="' + esc(u.type) + '"><i class="fa fa-key"></i> Set password</button></td>'
					+ '</tr>';
			});
			$el('dbx-pw-foot').html('Passwords are never shown or sent to the browser: Test logs in on the DbxCentral host. Every change makes a backup in <code>' + esc(p.backupDir) + '</code>. '
				+ 'This is the file of OS user <code>' + esc(p.osUser) + '</code> on this host: a collector on another host, or running as another OS user, has its own file. '
				+ 'The default passphrase hides the passwords, it does not really protect them: keep the file readable by its owner only.');
			$el('dbx-pw-tbody').html(html || '<tr><td colspan="7" class="text-muted small">' + (p.entries.length || missing.length ? 'Nothing matches the filter.' : 'No saved passwords, and no server needs one.') + '</td></tr>');
		}

		/** Test: log in with the saved password, for each server of the row */
		function testRow($tr)
		{
			$tr.find('.dbx-pw-res').each(function()
			{
				var $r = $(this);
				$r.html('<i class="fa fa-spinner fa-spin"></i>');
				post('passwordTest', { server: $r.attr('data-server'), type: $r.attr('data-type') })
					.done(function(res) { $r.html(res.ok ? '<span class="badge text-bg-success" title="' + esc(res.message) + '">login ok</span>' : '<span class="badge text-bg-danger" title="' + esc(res.message) + '">login failed</span>'); })
					.fail(function(xhr) { $r.html('<span class="badge text-bg-danger" title="' + esc(errMsg(xhr)) + '">error</span>'); });
			});
		}

		/**
		 * The Set / Change password dialog.
		 * @param o {type, user, server, loginUser, fixed (change an existing entry: user/server can't be changed), testServer}
		 */
		function openPasswordDialog(o)
		{
			var uses = state.pwd ? state.pwd.uses : [];
			var isOs = o.type === 'ssh' && /-os$/.test(o.user || '');
			var html = ''
				+ '<div class="modal fade" tabindex="-1" aria-hidden="true">'
				+ '<div class="modal-dialog modal-dialog-scrollable" style="max-width:600px;"><div class="modal-content">'
				+ '<div class="modal-header py-2" style="cursor:move;" title="Drag to move, drag an edge or a corner of the dialog to resize"><h5 class="modal-title">' + (o.fixed ? 'Change password' : 'Set password') + '</h5>'
				+   '<button type="button" class="btn-close" data-bs-dismiss="modal" aria-label="Close"></button></div>'
				+ '<div class="modal-body small">'
				+   '<div class="mb-2"><div class="form-check form-check-inline"><input class="form-check-input dbx-pd-type" type="radio" name="dbx-pd-type" id="dbx-pd-t-dbms" value="dbms"><label class="form-check-label" for="dbx-pd-t-dbms">DBMS</label></div>'
				+     '<div class="form-check form-check-inline"><input class="form-check-input dbx-pd-type" type="radio" name="dbx-pd-type" id="dbx-pd-t-ssh" value="ssh"><label class="form-check-label" for="dbx-pd-t-ssh">SSH (OS, Host Monitoring)</label></div></div>'
				+   '<label class="form-label mb-0 dbx-pd-userlabel">User</label><input type="text" class="form-control form-control-sm mb-1 dbx-pd-user" autocomplete="off">'
				+   '<div class="form-check mb-2 dbx-pd-osbox"><input class="form-check-input dbx-pd-os" type="checkbox" id="dbx-pd-os"><label class="form-check-label" for="dbx-pd-os">The OS password differs from the DBMS password: store it as <code class="dbx-pd-oskey"></code></label></div>'
				+   '<label class="form-label mb-0 dbx-pd-srvlabel">Server</label><input type="text" class="form-control form-control-sm dbx-pd-server" autocomplete="off" placeholder="empty = any server">'
				+   '<div class="form-text mt-0 mb-2">The key in the file: <code class="dbx-pd-key"></code></div>'
				+   '<label class="form-label mb-0">New password</label><input type="password" class="form-control form-control-sm mb-2 dbx-pd-pwd" autocomplete="new-password" placeholder="Not shown, only replaced">'
				+   '<div class="d-flex align-items-center gap-2 mb-1"><div class="form-check mb-0"><input class="form-check-input dbx-pd-dotest" type="checkbox" id="dbx-pd-dotest" checked><label class="form-check-label" for="dbx-pd-dotest">Test the login before saving, as</label></div>'
				+     '<select class="form-select form-select-sm dbx-pd-testsrv" style="width:auto;"></select></div>'
				+   '<div class="text-muted dbx-pd-hint"></div>'
				+   '<div class="mt-2 dbx-pd-res"></div>'
				+ '</div>'
				+ '<div class="modal-footer py-2">'
				+   '<button type="button" class="btn btn-sm btn-secondary" data-bs-dismiss="modal">Cancel</button>'
				+   '<button type="button" class="btn btn-sm btn-primary dbx-pd-save"><i class="fa fa-save"></i> <span>Save</span></button>'
				+ '</div>'
				+ '</div></div></div>';

			var $m = $(html).appendTo(document.body);
			function $d(cls) { return $m.find('.' + cls); }

			$m.find('.dbx-pd-type[value="' + (o.type || 'dbms') + '"]').prop('checked', true);
			$d('dbx-pd-user').val(isOs ? (o.loginUser || o.user.replace(/-os$/, '')) : (o.user || ''));
			$d('dbx-pd-os').prop('checked', isOs);
			$d('dbx-pd-server').val(o.server || '');
			if (o.fixed)
			{
				$m.find('.dbx-pd-type, .dbx-pd-os').prop('disabled', true);
				$d('dbx-pd-user').prop('readonly', true);
				$d('dbx-pd-server').prop('readonly', true);
			}

			function curType() { return $m.find('.dbx-pd-type:checked').val(); }
			function keyUser()
			{
				var u = $d('dbx-pd-user').val().trim();
				if (o.fixed) return o.user;
				return curType() === 'ssh' && $d('dbx-pd-os').is(':checked') ? u + '-os' : u;
			}
			function update()
			{
				var ssh = curType() === 'ssh';
				var u   = $d('dbx-pd-user').val().trim();
				$d('dbx-pd-osbox').toggle(ssh && !o.fixed);
				$d('dbx-pd-oskey').text((u || 'user') + '-os');
				$d('dbx-pd-userlabel').text(ssh ? 'SSH login user' : 'DBMS user');
				$d('dbx-pd-srvlabel').text(ssh ? 'SSH host' : 'Server (the -A alias, else the -S name/host)');
				var srv = $d('dbx-pd-server').val().trim();
				$d('dbx-pd-key').text(keyUser() + ': ' + (srv ? srv + ': ' : '') + '<encrypted password>');

				// The servers to test with: the ones that would use this entry type
				var cur = $d('dbx-pd-testsrv').val() || o.testServer;
				var opts = uses.filter(function(x) { return x.type === curType() && x.passwdFrom === 'passwordFile'; })
					.map(function(x) { return '<option value="' + esc(x.server) + '">' + esc(x.server) + ' (' + esc(whereText(x)) + ')</option>'; });
				$d('dbx-pd-testsrv').html(opts.join('') || '<option value="">(no server reads a ' + (ssh ? 'SSH' : 'DBMS') + ' password from the file)</option>');
				if (cur && $d('dbx-pd-testsrv').find('option[value="' + cur.replace(/"/g, '') + '"]').length) $d('dbx-pd-testsrv').val(cur);
				var canTest = opts.length > 0;
				$d('dbx-pd-dotest').prop('disabled', !canTest);
				if (!canTest) $d('dbx-pd-dotest').prop('checked', false);
				$d('dbx-pd-save').find('span').text($d('dbx-pd-dotest').is(':checked') ? 'Test and save' : 'Save');

				var hint = 'Saved in <code>' + esc(state.pwd ? state.pwd.file : '~/.passwd.enc') + '</code> (a backup is made first). A running collector uses it at its next start.';
				if (ssh && $d('dbx-pd-os').is(':checked') && !o.fixed)
					hint += '<br>The start script must log in with <code>-u ' + esc(u || 'user') + ':' + esc((u || 'user') + '-os') + '</code> (login user : password key). The start script is not changed here.';
				$d('dbx-pd-hint').html(hint);
			}
			$m.on('input change', 'input, select', update);
			update();

			$m.on('click', '.dbx-pd-save', function()
			{
				var body = {
					user:     keyUser(),
					server:   $d('dbx-pd-server').val().trim(),
					password: $d('dbx-pd-pwd').val()
				};
				if (!$d('dbx-pd-user').val().trim()) { $d('dbx-pd-res').html('<div class="text-danger">Enter the user.</div>'); return; }
				if (/^#/.test($d('dbx-pd-user').val().trim())) { $d('dbx-pd-res').html('<div class="text-danger">The user can\'t start with \'#\': the line would be a comment in the password file.</div>'); return; }
				if (!body.password)                   { $d('dbx-pd-res').html('<div class="text-danger">Enter the password.</div>'); return; }
				if ($d('dbx-pd-dotest').is(':checked') && $d('dbx-pd-testsrv').val())
				{
					body.testServer = $d('dbx-pd-testsrv').val();
					body.testType   = curType();
				}
				var $btn = $(this).prop('disabled', true);
				$d('dbx-pd-res').html('<i class="fa fa-spinner fa-spin"></i> ' + (body.testServer ? 'Testing the login, then saving...' : 'Saving...'));
				post('passwordSet', body)
					.done(function(res)
					{
						$btn.prop('disabled', false);
						if (!res.ok) { $d('dbx-pd-res').html('<div class="alert alert-danger py-1 px-2 mb-0">' + esc(res.message) + '</div>'); return; }
						showPwdMsg(esc(res.message), 'success');
						bootstrap.Modal.getInstance($m[0]).hide();
						loadPasswords();
					})
					.fail(function(xhr) { $btn.prop('disabled', false); $d('dbx-pd-res').html('<div class="alert alert-danger py-1 px-2 mb-0">' + esc(errMsg(xhr)) + '</div>'); });
			});
			$m.on('hidden.bs.modal', function() { $m.find('.dbx-pd-pwd').val(''); $m.remove(); });
			makeMovableResizable($m, 420, 300);
			new bootstrap.Modal($m[0]).show();
		}

		function showPwdMsg(html, kind)
		{
			$el('dbx-pw-msg').html(html ? '<div class="alert alert-' + (kind || 'success') + ' alert-dismissible py-1 px-2 mb-2 small">' + html
				+ '<button type="button" class="btn-close py-2" data-bs-dismiss="alert" aria-label="Close"></button></div>' : '');
		}

		/** The entry of a row: {user, server, type, usedBy} */
		function rowEntry($tr)
		{
			var user = $tr.attr('data-user'), srv = $tr.attr('data-srv') || null, type = $tr.attr('data-type') || null;
			var e = (state.pwd.entries || []).filter(function(x) { return x.user === user && (x.server || null) === srv; })[0];
			return { user: user, server: srv, type: type, usedBy: e ? e.usedBy.filter(function(u) { return !type || u.type === type; }) : [] };
		}

		$root.on('click', '.dbx-pw-refresh', function() { showPwdMsg(null); loadPasswords(); });

		// "Which entry is used?" for a user + server: the row is highlighted in the table
		function lookupEntry()
		{
			var user = $el('dbx-pw-lk-user').val().trim(), srv = $el('dbx-pw-lk-srv').val().trim();
			var $res = $el('dbx-pw-lk-res');
			$el('dbx-pw-tbody').find('tr').removeClass('table-info');
			if (!user) { $res.html('<span class="text-danger">Enter the user.</span>'); return; }
			$res.html('<i class="fa fa-spinner fa-spin"></i>');
			post('passwordLookup', { user: user, server: srv })
				.done(function(res)
				{
					var cls = res.noPassword ? 'text-info-emphasis' : (res.entryRow === null ? 'text-danger' : (res.fallback ? 'text-warning-emphasis' : 'text-success'));
					$res.html('<span class="' + cls + '">' + (res.fallback ? '<span class="badge text-bg-warning">fallback</span> ' : '') + esc(res.message) + '</span>');
					if (res.entryRow !== null && state.pwd)
					{
						var e = state.pwd.entries.filter(function(x) { return x.row === res.entryRow; })[0];
						if (e)
							$el('dbx-pw-tbody').find('tr').filter(function() { return $(this).attr('data-user') === e.user && ($(this).attr('data-srv') || null) === (e.server || null); }).addClass('table-info');
					}
				})
				.fail(function(xhr) { $res.html('<span class="text-danger">' + esc(errMsg(xhr)) + '</span>'); });
		}
		$root.on('click', '.dbx-pw-lk', lookupEntry);

		// Test a login that has no password-file entry (GCP IAM token, Cloud API): from its badge in the Logins column
		$root.on('click', '.dbx-pw-testuse', function(ev)
		{
			ev.preventDefault();
			var $b = $(this), server = $b.attr('data-server');
			var html0 = $b.html();
			$b.html('<i class="fa fa-spinner fa-spin"></i> testing');
			post('passwordTest', { server: server, type: $b.attr('data-type') })
				.done(function(res) { showPwdMsg(esc(server) + ': ' + esc(res.message), res.ok ? 'success' : 'danger'); })
				.fail(function(xhr) { showPwdMsg(esc(server) + ': ' + esc(errMsg(xhr)), 'danger'); })
				.always(function() { $b.html(html0); });
		});
		$root.on('keydown', '.dbx-pw-lk-user, .dbx-pw-lk-srv', function(ev) { if (ev.key === 'Enter') lookupEntry(); });
		$root.on('change', '.dbx-pw-filter', function() { if (state.pwd) renderPasswords(); });
		$root.on('click', '.dbx-pw-add', function() { openPasswordDialog({ type: 'dbms' }); });
		$root.on('click', '.dbx-pw-test', function() { testRow($(this).closest('tr')); });
		$root.on('click', '.dbx-pw-change', function()
		{
			var e = rowEntry($(this).closest('tr'));
			openPasswordDialog({ type: e.type || (/-os$/.test(e.user) ? 'ssh' : 'dbms'), user: e.user, server: e.server, fixed: true, testServer: e.usedBy.length ? e.usedBy[0].server : null });
		});
		$root.on('click', '.dbx-pw-remove', function()
		{
			var e = rowEntry($(this).closest('tr'));
			var all = (state.pwd.entries.filter(function(x) { return x.user === e.user && (x.server || null) === e.server; })[0] || { usedBy: [] }).usedBy;
			var msg = "Remove the entry for user '" + e.user + "', " + (e.server ? "server '" + e.server + "'" : 'any server') + ' from the password file?'
				+ (all.length ? '\n\nUsed by: ' + all.map(function(u) { return u.server + ' (' + u.type.toUpperCase() + ')'; }).join(', ') + '\nThey can not log in at their next start.' : '')
				+ '\n\n(a backup of the file is made first)';
			if (!confirm(msg))
				return;
			post('passwordRemove', { user: e.user, server: e.server })
				.done(function(res) { showPwdMsg(esc(res.message), 'success'); loadPasswords(); })
				.fail(function(xhr) { showPwdMsg(esc(errMsg(xhr)), 'danger'); });
		});
		// "missing" (a table row or a badge in the server table): set the password for that server's login
		// A DBMS / SSH badge in the server list: show the entry it reads in Saved passwords (open the section, clear a filter that hides it)
		$root.on('click', '.dbx-pw-goto', function(ev)
		{
			ev.preventDefault();
			var row = $(this).attr('data-row'), type = $(this).attr('data-type');
			$el('dbx-pw-details').prop('open', true);
			function find() { return $el('dbx-pw-tbody').find('tr[data-row="' + row + '"]').filter(function() { return $(this).attr('data-type') === type || !$(this).attr('data-type'); }); }
			var $tr = find();
			if (!$tr.length && $el('dbx-pw-filter').val() !== 'all')
			{
				$el('dbx-pw-filter').val('all');
				renderPasswords();
				$tr = find();
			}
			$el('dbx-pw-tbody').find('tr').removeClass('table-info');
			if (!$tr.length)
				return;
			$tr.addClass('table-info');
			$tr[0].scrollIntoView({ behavior: 'smooth', block: 'center' });
		});

		$root.on('click', '.dbx-pw-set', function(ev)
		{
			ev.preventDefault();
			var server = $(this).attr('data-server'), type = $(this).attr('data-type');
			var u = usesOf(server).filter(function(x) { return x.type === type; })[0];
			if (!u) return;
			openPasswordDialog({ type: type, user: u.user, loginUser: u.loginUser, server: u.host || '', testServer: server });
		});
		// the open/closed state of the section (the 'toggle' event does not bubble: bound on the element)
		try { $el('dbx-pw-details').prop('open', localStorage.getItem(PWD_OPEN_KEY) === 'true'); } catch (e) {}
		$el('dbx-pw-details').on('toggle', function()
		{
			try { localStorage.setItem(PWD_OPEN_KEY, this.open ? 'true' : 'false'); } catch (e) {}
		});

		// -----------------------------------------------------------------
		// Events
		// -----------------------------------------------------------------
		$root.on('click', '.dbx-sa-add',     function() { openDialog('add', null); });
		$root.on('click', '.dbx-sa-refresh', function() { showMsg(null); loadList(); loadScripts(); loadPasswords(); });
		$root.on('input', '.dbx-sa-filter',  function() { renderTable(); });
		$root.on('click', '.dbx-sa-hide', function(e)
		{
			e.preventDefault();
			var name   = $(this).attr('data-rec');
			var hidden = $(this).attr('data-hidden') === 'true';
			post('setHidden', { name: name, hidden: hidden })
				.done(function(res) { showMsg(esc(res.message), 'success'); loadList(); })
				.fail(function(xhr) { showMsg(esc(errMsg(xhr)), 'danger'); });
		});
		$root.on('click', '.dbx-sa-openfile', function(e) { e.preventDefault(); openFile($(this).attr('data-file')); });
		$root.on('click', '.dbx-sa-act', function(e)
		{
			e.preventDefault();
			var act  = $(this).attr('data-act');
			var name = $(this).closest('tr').attr('data-name');
			var s    = findServer(name);
			if (!s) return;

			if (act === 'edit')
				openDialog('edit', s);
			else if (act === 'start' || act === 'stop' || act === 'restart')
				serverAction(act, name);
			else if (act === 'enable' || act === 'disable')
			{
				post('setEnabled', { name: name, enabled: act === 'enable' })
					.done(function(res) { showMsg(esc(res.message), 'success'); loadList(); $(document).trigger('dbxServerListChanged'); })
					.fail(function(xhr) { showMsg(esc(errMsg(xhr)), 'danger'); });
			}
			else if (act === 'showcmd')
				showCommandDialog(s);
			else if (act === 'clearalarms')
			{
				if (typeof window.clearActiveAlarms === 'function')
					window.clearActiveAlarms(s.nameOrAlias);
			}
		});

		// Talk to a running collector through DbxCentral (data-srv = the name its data is recorded under, or DbxCentral)
		$root.on('click', '.dbx-sa-cc', function(e)
		{
			e.preventDefault();
			var act = $(this).attr('data-act');
			var srv = $(this).attr('data-srv');

			if (act === 'loglevel')
			{
				if (typeof window.dbxLogLevelShow === 'function')
					window.dbxLogLevelShow(srv);
				return;
			}
			if (act === 'clearalarms')
			{
				if (typeof window.clearActiveAlarms === 'function')
					window.clearActiveAlarms(srv);
				return;
			}
			if (act === 'ccrestart' && !confirm("Ask the collector '" + srv + "' to restart itself?"))
				return;

			var what = act === 'refresh' ? 'Refresh' : 'Restart';
			showMsg('<i class="fa fa-spinner fa-spin"></i> ' + what + ': sending it to ' + esc(srv) + '...', 'info');
			$.ajax({ url: act === 'refresh' ? '/api/collector-refresh' : '/api/collector-restart', data: { srv: srv }, dataType: 'json' }) // no cache:false: the servlet refuses unknown parameters (like '_')
				.done(function(res)
				{
					var txt = (res && res[srv]) || 'OK';
					showMsg('<b>' + what + ' ' + esc(srv) + ':</b> ' + esc(txt), txt.indexOf('ERROR') >= 0 ? 'danger' : 'success');
				})
				.fail(function(xhr) { showMsg('<b>' + what + ' ' + esc(srv) + ':</b> ' + esc($('<textarea>').html(errMsg(xhr)).text()), 'danger'); }); // the servlet's message is HTML-escaped already
		});

		// Restart DbxCentral (normal, compact or defrag), then wait until it answers again
		$root.on('click', '.dbx-sa-central-restart', function(e)
		{
			e.preventDefault();
			var type = $(this).attr('data-type');
			var how  = type === 'compact' ? ' (with compact)' : type === 'defrag' ? ' (with defrag)' : '';
			if (!confirm('Restart DbxCentral' + how + '?\n\nNo collector is restarted, but the web pages are not available until it is up again.'))
				return;

			$.ajax({ url: '/admin/shutdown', data: 'password=secret&restart&h2ShutdownType=' + (type === 'compact' ? 'COMPACT' : type === 'defrag' ? 'DEFRAG' : 'DEFAULT') }) // the same call as the old "DbxCentral" card (no cache:false, no extra parameters)
				.done(function()
				{
					var started = Date.now();
					showMsg('<i class="fa fa-spinner fa-spin"></i> Waiting for DbxCentral to restart' + esc(how) + '...', 'info');
					function waitForIt()
					{
						$.ajax({ url: '/dummy' })
							.done(function()
							{
								showMsg('DbxCentral was restarted' + esc(how) + ' (' + Math.round((Date.now() - started) / 1000) + ' s).', 'success');
								loadList();
							})
							.fail(function() { setTimeout(waitForIt, 1000); });
					}
					setTimeout(waitForIt, 4000);
				})
				.fail(function(xhr) { showMsg('Restart DbxCentral: ' + esc(errMsg(xhr)), 'danger'); });
		});

		// The name of DbxCentral's own log file, for "View log" in its row
		$.ajax({ url: '/admin/log-level', data: { srv: 'DbxCentral' }, dataType: 'json', cache: false })
			.done(function(data)
			{
				state.centralLog = (data.logFile || '').replace(/\\/g, '/').split('/').pop() || null;
				if (state.list)
					renderTable();
			});

		// SERVER_LIST or a start script was saved (in the modal editor or the Config Files card), or a server was removed: read it again
		$(document).on('dbxConfFileSaved', function(e, id) { if (id === 'conf/SERVER_LIST') loadList(); else loadScripts(); });
		$('#dbx-confirm-delete-dialog').on('hidden.bs.modal', function() { loadList(); });

		loadList();
		loadScripts();
		loadPasswords();
	}

	return {
		init: init
	};
})();

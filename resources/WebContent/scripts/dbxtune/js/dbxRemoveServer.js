/**
 * dbxRemoveServer.js - the "Remove server" dialog on /admin/admin.html (#dbx-confirm-delete-dialog)
 *
 *  - opened by any element with data-bs-target="#dbx-confirm-delete-dialog" data-record-id="<server name>"
 *    (the "More -> Remove" of the DBMS Servers card, and the Remove buttons under "Recorded data in DbxCentral")
 *  - first: what will be done, a checkbox per step
 *  - "Remove Server": the steps run one at a time (POST /admin/server-admin?op=removeStep), each row gets
 *    OK / WARNING / FAILED and what was done; a FAILED step does not stop the others
 *  - when it is closed after a run: event 'dbxServerRemoved' (name) on document
 *
 * Backed by ServerAdminServlet.opRemoveStep().
 */
var dbxRemoveServer = (function()
{
	'use strict';

	var API_URL = '/admin/server-admin';

	// key = the step in ServerAdminServlet.opRemoveStep(); waitStop runs (and is shown) only when stop is checked
	var STEPS = [
		{ key: 'stop',       label: 'Stop the collector' },
		{ key: 'waitStop',   label: 'Wait for the collector to stop', follows: 'stop' },
		{ key: 'serverList', label: 'Comment out the row in <code>conf/SERVER_LIST</code> (a <code>.bak</code> is kept)' },
		{ key: 'dbmsData',   label: 'Remove the recorded data in DbxCentral (database schema + meta data)' },
		{ key: 'h2Files',    label: 'Remove the DBMS recordings (H2 database files)' },
		{ key: 'logFiles',   label: 'Remove the log and alarm files' },
		{ key: 'dsrFiles',   label: 'Remove the DSR (Daily Summary Report) files' }
	];

	function esc(v)
	{
		return $('<span>').text(v === null || v === undefined ? '' : String(v)).html();
	}

	function badge(status)
	{
		if (status === 'OK')      return '<span class="badge text-bg-success"><i class="fa fa-check"></i> OK</span>';
		if (status === 'WARNING') return '<span class="badge text-bg-warning"><i class="fa fa-exclamation-triangle"></i> WARNING</span>';
		if (status === 'FAILED')  return '<span class="badge text-bg-danger"><i class="fa fa-times"></i> FAILED</span>';
		if (status === 'SKIPPED') return '<span class="badge text-bg-secondary">skipped</span>';
		if (status === 'RUNNING') return '<span class="badge text-bg-primary"><i class="fa fa-spinner fa-spin"></i> <span class="dbx-rs-secs">running</span></span>';
		return '<span class="badge text-bg-light border text-muted">waiting</span>';
	}

	function init(dialogId)
	{
		var $m = $('#' + dialogId);
		if ($m.length === 0)
			return;

		var run = null;   // { name, running, done, results{} }

		function $d(cls) { return $m.find('.' + cls); }

		function render()
		{
			var rows = STEPS.map(function(s)
			{
				var res = run.results[s.key];
				var chk = s.follows
					? ''
					: '<input class="form-check-input mt-0 dbx-rs-chk" type="checkbox" data-step="' + s.key + '"' + (!res || res.status !== 'SKIPPED' ? ' checked' : '') + (run.started ? ' disabled' : '') + '>';
				var details = '';
				if (res && res.message)
				{
					details = '<div class="small mt-1">' + esc(res.message) + '</div>';
					if (res.details && res.details.length > 0)
					{
						var list = '<pre class="small mb-0 mt-1 p-1 border rounded bg-body-tertiary" style="white-space:pre-wrap; word-break:break-all; max-height:20vh; overflow:auto;">' + esc(res.details.join('\n')) + '</pre>';
						details += res.details.length > 3
							? '<details class="small"><summary>' + res.details.length + ' lines</summary>' + list + '</details>'
							: list;
					}
				}
				return '<tr data-step="' + s.key + '"' + (s.follows ? ' class="dbx-rs-follows"' : '') + '>'
					+ '<td style="width:1.5rem;">' + chk + '</td>'
					+ '<td>' + (s.follows ? '<span class="text-muted ms-2">&#8627;</span> ' : '') + s.label + details + '</td>'
					+ '<td class="text-end" style="width:8rem;">' + (run.started ? badge(res ? res.status : null) : '') + '</td>'
					+ '</tr>';
			}).join('');

			var summary = '';
			if (run.done)
			{
				var cnt = { OK: 0, WARNING: 0, FAILED: 0 };
				Object.keys(run.results).forEach(function(k) { var st = run.results[k].status; if (cnt[st] !== undefined) cnt[st]++; });
				var cls = cnt.FAILED > 0 ? 'alert-danger' : (cnt.WARNING > 0 ? 'alert-warning' : 'alert-success');
				summary = '<div class="alert ' + cls + ' py-1 px-2 small mb-0">Done: <b>' + cnt.OK + '</b> OK, <b>' + cnt.WARNING + '</b> warning(s), <b>' + cnt.FAILED + '</b> failed.'
					+ (cnt.FAILED > 0 || cnt.WARNING > 0 ? ' See the steps above (and the DbxCentral log).' : '') + '</div>';
			}

			$d('dbx-rs-body').html(
				  (run.started ? '' : '<p class="mb-2">These steps will be done for <b>' + esc(run.name) + '</b> (uncheck what you want to keep):</p>')
				+ '<table class="table table-sm align-middle mb-2"><tbody>' + rows + '</tbody></table>'
				+ summary);

			$d('dbx-rs-go').toggle(!run.started).prop('disabled', false);
			$d('dbx-rs-close').prop('disabled', run.started && !run.done).text(run.done ? 'Close' : 'Cancel');
			$m.find('.modal-header .btn-close').prop('disabled', run.started && !run.done);
			syncFollows();
		}

		function syncFollows()
		{
			STEPS.forEach(function(s)
			{
				if (!s.follows) return;
				var on = $m.find('.dbx-rs-chk[data-step="' + s.follows + '"]').is(':checked') || (run.started && run.results[s.key] && run.results[s.key].status !== 'SKIPPED');
				$m.find('tr[data-step="' + s.key + '"]').toggleClass('text-muted', !on);
			});
		}

		function setResult(key, res)
		{
			run.results[key] = res;
			render();
		}

		function runSteps()
		{
			var chosen = {};
			$m.find('.dbx-rs-chk').each(function() { chosen[$(this).attr('data-step')] = $(this).is(':checked'); });
			STEPS.forEach(function(s) { if (s.follows) chosen[s.key] = chosen[s.follows]; });

			run.started = true;
			STEPS.forEach(function(s) { if (!chosen[s.key]) run.results[s.key] = { status: 'SKIPPED' }; });
			render();

			var i = 0;
			function next()
			{
				while (i < STEPS.length && !chosen[STEPS[i].key])
					i++;
				if (i >= STEPS.length)
				{
					run.done = true;
					render();
					return;
				}
				var step = STEPS[i++].key;
				setResult(step, { status: 'RUNNING' });

				var t0 = Date.now();
				var timer = setInterval(function() { $m.find('tr[data-step="' + step + '"] .dbx-rs-secs').text(Math.round((Date.now() - t0) / 1000) + ' s'); }, 1000);

				$.ajax({
					url:         API_URL + '?op=removeStep',
					method:      'POST',
					contentType: 'application/json',
					data:        JSON.stringify({ name: run.name, step: step }),
					dataType:    'json',
					timeout:     5 * 60 * 1000
				})
				.done(function(res) { setResult(step, res); })
				.fail(function(xhr)
				{
					var r = xhr.responseJSON || {};
					setResult(step, { status: 'FAILED', message: r.message || ('HTTP ' + xhr.status + ' ' + (xhr.statusText || '')) });
				})
				.always(function() { clearInterval(timer); next(); });
			}
			next();
		}

		// ---- the dialog markup (title + body + footer are ours)
		$m.find('.modal-dialog').addClass('modal-dialog-scrollable');
		$m.find('.modal-body').html('<div class="dbx-rs-body"></div>');
		$m.find('.modal-footer').html(
			  '<button type="button" class="btn btn-secondary dbx-rs-close" data-bs-dismiss="modal">Cancel</button>'
			+ '<button type="button" class="btn btn-danger dbx-rs-go"><i class="fa fa-trash"></i> Remove Server</button>');

		// Movable (drag the header) and resizable (drag an edge/corner), like the dialogs on graph.html
		$m.find('.modal-header').css('cursor', 'move').attr('title', 'Drag to move, drag an edge or a corner of the dialog to resize');
		$m.on('shown.bs.modal', function(e)
		{
			var $dlg = $m.find('.modal-dialog');
			if (e.target !== $m[0] || ! $.fn.draggable || ! $.fn.resizable || $dlg.hasClass('ui-draggable'))
				return;
			$dlg.draggable({ handle: '.modal-header', cancel: 'button', containment: 'window' });
			$m.find('.modal-content').resizable({
				handles:    'n, e, s, w, ne, nw, se, sw',
				alsoResize: $dlg,
				minWidth:   450,
				minHeight:  250,
				start:      function() { $dlg.css({ maxWidth: 'none', marginLeft: $dlg[0].offsetLeft - (parseFloat($dlg.css('left')) || 0), marginRight: 0 }); }
			});
		});

		$m.on('show.bs.modal', function(e)
		{
			if (e.target !== $m[0]) return;
			// a new server: back to the normal place and size
			$m.find('.modal-dialog').css({ left: '', top: '', width: '', height: '', maxWidth: '', marginLeft: '', marginRight: '' });
			$m.find('.modal-content').css({ left: '', top: '', width: '', height: '' });
			var name = String($(e.relatedTarget).attr('data-record-id') || '');
			run = { name: name, started: false, done: false, results: {} };
			$m.find('.title').text(name);
			render();
		});
		$m.on('hide.bs.modal', function(e)
		{
			if (e.target === $m[0] && run && run.started && !run.done)
				e.preventDefault();   // not while the steps run
		});
		$m.on('hidden.bs.modal', function(e)
		{
			if (e.target !== $m[0] || !run || !run.started) return;
			var r = run;
			run = null;
			$(document).trigger('dbxServerRemoved', [r.name, r.results]);
		});
		$m.on('change', '.dbx-rs-chk', syncFollows);
		$m.on('click', '.dbx-rs-go', function()
		{
			if ($m.find('.dbx-rs-chk:checked').length === 0)
				return;
			$(this).prop('disabled', true);
			runSteps();
		});
	}

	return {
		init: init
	};
})();

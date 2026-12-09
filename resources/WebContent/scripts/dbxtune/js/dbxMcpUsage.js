/**
 * dbxMcpUsage.js - the MCP usage log on the Admin page ("MCP Usage"): who called which MCP tool, on which server,
 * how long it took and if it failed. Data from /admin/mcp-usage (McpUsageServlet.java), written by McpUsageLog.java.
 *
 * Usage:
 *   dbxMcpUsage.init('container-id');
 *   dbxMcpUsage.showCaller('username');   // filter on one caller and scroll to the card (from User Administration)
 *
 * A click on a row in 'By caller', 'By tool' or 'By server' filters everything on it (the filters are shown as chips),
 * a click on a recent call shows its arguments and error under it.
 *
 * Needs jQuery.
 */
var dbxMcpUsage = (function()
{
	'use strict';

	var $root;
	var filter = { who: null, tool: null, srv: null, status: null };

	var FILTER_LABELS = { who: 'Caller', tool: 'Tool', srv: 'Server', status: 'Status' };

	function esc(v)
	{
		return $('<span>').text(v === null || v === undefined ? '' : String(v)).html();
	}

	function fmtInt(n)
	{
		return (n || 0).toLocaleString();
	}

	function fmtMs(ms)
	{
		ms = ms || 0;
		return ms < 1000 ? ms + ' ms' : (ms / 1000).toFixed(ms < 10000 ? 2 : 1) + ' s';
	}

	function fmtSize(chars)
	{
		chars = chars || 0;
		if (chars < 1024)        return chars + ' B';
		if (chars < 1024 * 1024) return (chars / 1024).toFixed(1) + ' KB';
		return (chars / 1024 / 1024).toFixed(1) + ' MB';
	}

	/** A caller: the user name, or a badge for calls without a user (shared apiToken, anonymous) */
	function callerHtml(user, authType)
	{
		if (user)
			return esc(user) + (authType && authType !== 'oauth' ? ' <span class="badge text-bg-light border">' + esc(authType) + '</span>' : '');
		return '<span class="badge text-bg-secondary">' + esc(authType || 'anonymous') + '</span>';
	}

	function statusHtml(status)
	{
		if (status === 'ok')        return '<span class="text-success">ok</span>';
		if (status === 'toolError') return '<span class="badge text-bg-warning" title="The tool answered with an error (isError=true)">tool error</span>';
		return '<span class="badge text-bg-danger">' + esc(status || 'error') + '</span>';
	}

	function query(op)
	{
		var q = { op: op, hours: $root.find('.dbx-mcpu-period').val() };
		$.each(filter, function(k, v) { if (v !== null) q[k] = v; });
		return $.ajax({ url: '/admin/mcp-usage', data: q, dataType: 'json' });
	}

	function setFilter(key, value)
	{
		filter[key] = (filter[key] === value) ? null : value; // a second click on the same row removes the filter
		load();
	}

	function renderChips()
	{
		var html = '';
		$.each(filter, function(k, v)
		{
			if (v === null) return;
			var label = (k === 'srv' && v === '-') ? '(no server)' : v;
			html += '<span class="badge rounded-pill text-bg-primary me-1">' + FILTER_LABELS[k] + ': ' + esc(label)
			      + ' <a href="#" class="text-white text-decoration-none ms-1 dbx-mcpu-chip-x" data-key="' + k + '" title="Remove this filter">&times;</a></span>';
		});
		$root.find('.dbx-mcpu-chips').html(html);
		$root.find('.dbx-mcpu-failed').prop('checked', filter.status === 'failed');
	}

	/** One of the 3 summary tables: key = the filter it sets, nameFn = the first cell */
	function renderAggTable(title, rows, key, keyFn, nameFn)
	{
		var html = '<div class="col-12 col-xl-4 mb-2">'
		         + '<div class="fw-semibold mb-1">' + title + '</div>'
		         + '<div style="width:100%; overflow-x:auto;">'
		         + '<table class="table table-sm table-bordered table-hover mb-0" style="white-space:nowrap;">'
		         + '<thead class="table-light"><tr><th></th><th class="text-end">Calls</th><th class="text-end">Errors</th>'
		         + '<th class="text-end">Avg</th><th class="text-end">Max</th><th>Last call</th></tr></thead><tbody>';
		if (!rows || rows.length === 0)
			html += '<tr><td colspan="6" class="text-body-secondary">No calls</td></tr>';
		$.each(rows || [], function(i, r)
		{
			var k = keyFn(r);
			html += '<tr class="dbx-mcpu-agg-row' + (filter[key] === k ? ' table-primary' : '') + '" style="cursor:pointer;" data-key="' + key + '" data-val="' + esc(k) + '"'
			      + ' title="Click: show only these calls (click again: show all)">'
			      + '<td>' + nameFn(r) + '</td>'
			      + '<td class="text-end">' + fmtInt(r.calls) + '</td>'
			      + '<td class="text-end">' + (r.errors > 0 ? '<span class="text-danger">' + fmtInt(r.errors) + '</span>' : '0') + '</td>'
			      + '<td class="text-end">' + fmtMs(r.avgMs) + '</td>'
			      + '<td class="text-end">' + fmtMs(r.maxMs) + '</td>'
			      + '<td>' + esc((r.lastCall || '').substring(0, 19)) + '</td>'
			      + '</tr>';
		});
		return html + '</tbody></table></div></div>';
	}

	function renderSummary(d)
	{
		var t = d.totals || {};
		$root.find('.dbx-mcpu-totals').html(
			  '<b>' + fmtInt(t.calls) + '</b> call' + (t.calls === 1 ? '' : 's')
			+ ' &middot; <b>' + fmtInt(t.callers) + '</b> caller' + (t.callers === 1 ? '' : 's')
			+ ' &middot; ' + (t.errors > 0 ? '<b class="text-danger">' + fmtInt(t.errors) + '</b>' : '<b>0</b>') + ' failed'
			+ ' &middot; avg <b>' + fmtMs(t.avgMs) + '</b>, max <b>' + fmtMs(t.maxMs) + '</b>');

		$root.find('.dbx-mcpu-agg').html(
			  renderAggTable('By caller', d.byWho, 'who',
					function(r) { return r.who; },
					function(r) { return callerHtml(r.isUser ? r.who : null, r.isUser ? r.authType : r.who)
					                   + (r.clients ? '<div class="small text-body-secondary text-truncate" style="max-width:260px;" title="' + esc(r.clients) + '">' + esc(r.clients) + '</div>' : ''); })
			+ renderAggTable('By tool', d.byTool, 'tool',
					function(r) { return r.tool || ''; },
					function(r) { return esc(r.tool || '-') + (r.method && r.method !== 'tools/call' ? ' <span class="badge text-bg-light border">' + esc(r.method) + '</span>' : ''); })
			+ renderAggTable('By server', d.bySrv, 'srv',
					function(r) { return r.srv || '-'; },
					function(r) { return r.srv ? esc(r.srv) : '<span class="text-body-secondary" title="Tools that are not about one server (list_servers, get_servers_overview, ...)">(no server)</span>'; }));

		var info = 'Every MCP call (tools, resources, prompts) is logged; kept ' + (d.keepDays > 0 ? d.keepDays + ' days' : 'forever')
		         + ' (<code>DbxTuneCentral.mcp.usage.keepDays</code>).';
		if (!d.enabled)
			info = '<span class="text-danger">The MCP usage log is OFF (<code>DbxTuneCentral.mcp.usage.enabled=false</code>): new calls are not logged.</span> ' + info;
		$root.find('.dbx-mcpu-info').html(info);
	}

	function renderRecent(d)
	{
		var rows = d.calls || [];
		var html = '';
		if (rows.length === 0)
			html = '<tr><td colspan="9" class="text-body-secondary">No calls</td></tr>';
		$.each(rows, function(i, c)
		{
			var hasDetail = c.args || c.error;
			html += '<tr class="dbx-mcpu-call' + (hasDetail ? '' : ' dbx-mcpu-nodetail') + '"' + (hasDetail ? ' style="cursor:pointer;" title="Click: show the arguments' + (c.error ? ' and the error' : '') + '"' : '') + '>'
			      + '<td>' + esc((c.time || '').substring(0, 19)) + '</td>'
			      + '<td>' + callerHtml(c.user, c.authType) + '</td>'
			      + '<td class="text-truncate" style="max-width:220px;" title="' + esc(c.client) + '">' + esc(c.client) + '</td>'
			      + '<td>' + esc(c.ip) + '</td>'
			      + '<td>' + esc(c.tool) + (c.method && c.method !== 'tools/call' ? ' <span class="badge text-bg-light border">' + esc(c.method) + '</span>' : '') + '</td>'
			      + '<td>' + esc(c.srv) + '</td>'
			      + '<td class="text-end">' + fmtMs(c.ms) + '</td>'
			      + '<td class="text-end">' + fmtSize(c.chars) + '</td>'
			      + '<td>' + statusHtml(c.status) + '</td>'
			      + '</tr>';
			if (hasDetail)
			{
				var args = c.args || '';
				try { args = JSON.stringify(JSON.parse(args), null, 2); } catch (e) { /* cut at 2000 chars: show as is */ }
				html += '<tr class="dbx-mcpu-detail" style="display:none;"><td colspan="9" style="white-space:normal;">'
				      + (c.error ? '<div class="text-danger mb-1"><b>Error:</b> ' + esc(c.error) + '</div>' : '')
				      + (c.args  ? '<pre class="mb-0 small" style="max-height:300px; overflow:auto; white-space:pre-wrap;">' + esc(args) + '</pre>' : '')
				      + '</td></tr>';
			}
		});
		$root.find('.dbx-mcpu-recent-tbody').html(html);
		$root.find('.dbx-mcpu-recent-note').text(rows.length >= d.maxRows ? '(the latest ' + d.maxRows + ')' : '(' + rows.length + ')');
	}

	function load()
	{
		renderChips();
		$root.find('.dbx-mcpu-err').text('');
		$.when(query('summary'), query('recent'))
			.done(function(s, r) { renderSummary(s[0]); renderRecent(r[0]); })
			.fail(function(xhr)
			{
				var msg = (xhr && xhr.responseJSON && xhr.responseJSON.error) ? xhr.responseJSON.error : ('HTTP ' + (xhr ? xhr.status : '?'));
				$root.find('.dbx-mcpu-err').text('Could not read the MCP usage log: ' + msg);
			});
	}

	function init(containerId)
	{
		$root = $('#' + containerId);
		$root.html(
			  '<div class="d-flex flex-wrap align-items-center gap-2 mb-2">'
			+   '<select class="form-select form-select-sm dbx-mcpu-period" style="width:auto;">'
			+     '<option value="24">Last 24 hours</option>'
			+     '<option value="168" selected>Last 7 days</option>'
			+     '<option value="720">Last 30 days</option>'
			+     '<option value="2160">Last 90 days</option>'
			+   '</select>'
			+   '<button type="button" class="btn btn-sm btn-primary dbx-mcpu-refresh"><i class="fa fa-refresh"></i> Refresh</button>'
			+   '<div class="form-check form-check-inline mb-0 ms-1">'
			+     '<input class="form-check-input dbx-mcpu-failed" type="checkbox" id="' + containerId + '-failed">'
			+     '<label class="form-check-label small" for="' + containerId + '-failed">Only failed calls</label>'
			+   '</div>'
			+   '<span class="dbx-mcpu-chips"></span>'
			+   '<span class="text-danger small dbx-mcpu-err"></span>'
			+ '</div>'
			+ '<div class="small text-muted mb-1 dbx-mcpu-info"></div>'
			+ '<div class="mb-2 dbx-mcpu-totals"></div>'
			+ '<div class="row dbx-mcpu-agg"></div>'
			+ '<div class="fw-semibold mb-1">Recent calls <span class="small text-body-secondary fw-normal dbx-mcpu-recent-note"></span></div>'
			+ '<div style="width:100%; overflow-x:auto;">'
			+   '<table class="table table-sm table-bordered table-hover" style="width:100%; white-space:nowrap;">'
			+     '<thead class="table-light"><tr>'
			+       '<th>Time</th><th>Caller</th><th>Client</th><th>IP</th><th>Tool</th><th>Server</th>'
			+       '<th class="text-end">Duration</th><th class="text-end">Size</th><th>Status</th>'
			+     '</tr></thead>'
			+     '<tbody class="dbx-mcpu-recent-tbody"></tbody>'
			+   '</table>'
			+ '</div>');

		$root.on('change', '.dbx-mcpu-period',  load);
		$root.on('click',  '.dbx-mcpu-refresh', load);
		$root.on('change', '.dbx-mcpu-failed', function() { filter.status = this.checked ? 'failed' : null; load(); });
		$root.on('click',  '.dbx-mcpu-chip-x', function(e) { e.preventDefault(); filter[$(this).data('key')] = null; load(); });
		$root.on('click',  '.dbx-mcpu-agg-row', function() { setFilter($(this).data('key'), String($(this).attr('data-val'))); });
		$root.on('click',  '.dbx-mcpu-call:not(.dbx-mcpu-nodetail)', function() { $(this).next('.dbx-mcpu-detail').toggle(); });

		load();
	}

	/** Show only one caller's calls, and scroll to the card (the 'MCP Clients' column in User Administration) */
	function showCaller(who)
	{
		if (!$root) return;
		filter.who = who;
		load();
		var card = $root.closest('.card');
		if (card.hasClass('dbx-folded') && typeof dbxFoldCard === 'function')
			dbxFoldCard(card, false);
		card[0].scrollIntoView({ behavior: 'smooth', block: 'start' });
	}

	return { init: init, showCaller: showCaller };
})();

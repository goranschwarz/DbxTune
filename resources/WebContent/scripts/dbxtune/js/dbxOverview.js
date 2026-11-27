/*
 * DbxCentral - Server Overview page (/overview, OverviewServlet)
 *  - sticky section menu: counts copied from each section header, highlights the section in view
 *  - a section header folds the section; "Expand/Collapse all sections" in the menu
 *  - per section toolbar: Expand all / Collapse all server blocks + filter on server name
 *  - deep links (#dsr-srv-X, #offline-srv-X, any id inside a folded block/section) open what they point at
 *  - which sections are folded and which blocks are open is remembered in this browser (localStorage)
 * Loaded at the end of the page (after the content).
 */
(function ()
{
	'use strict';

	var STATE_KEY = 'dbxOverview.state.v1';

	// ---- navbar height -> CSS variable (sticky menu + sticky table headers sit below it)
	function setNavbarHeight()
	{
		var nav = document.querySelector('nav.navbar');
		if (nav)
			document.documentElement.style.setProperty('--dbx-navbar-h', nav.getBoundingClientRect().height + 'px');
	}
	setNavbarHeight();
	window.addEventListener('resize', setNavbarHeight);
	if (window.ResizeObserver && document.querySelector('nav.navbar'))
		new ResizeObserver(setNavbarHeight).observe(document.querySelector('nav.navbar'));

	var sections = Array.prototype.slice.call(document.querySelectorAll('.dbx-sec'));
	var blocks   = Array.prototype.slice.call(document.querySelectorAll('details.dbx-srv'));

	// ---- remembered state
	function saveState()
	{
		try
		{
			localStorage.setItem(STATE_KEY, JSON.stringify({
				folded: sections.filter(function (s) { return s.classList.contains('folded'); }).map(function (s) { return s.id; }),
				open:   blocks  .filter(function (d) { return d.open; })                       .map(function (d) { return d.id; })
			}));
		}
		catch (e) { /* private window / storage blocked: just don't remember */ }
	}
	function restoreState()
	{
		try
		{
			var st = JSON.parse(localStorage.getItem(STATE_KEY) || 'null');
			if ( ! st )
				return;
			sections.forEach(function (s) { s.classList.toggle('folded', st.folded.indexOf(s.id) >= 0); });
			(st.open || []).forEach(function (id) { var d = document.getElementById(id); if (d && d.tagName === 'DETAILS') d.open = true; });
		}
		catch (e) { /* ignore */ }
	}

	// ---- section folding
	sections.forEach(function (sec)
	{
		var hdr = sec.querySelector(':scope > .card-header');
		if ( ! hdr )
			return;
		hdr.addEventListener('click', function (e)
		{
			if (e.target.closest('a, button, input'))
				return;
			sec.classList.toggle('folded');
			saveState();
		});
	});

	function setAllSections(folded)
	{
		sections.forEach(function (s) { s.classList.toggle('folded', folded); });
		saveState();
	}
	// Kept as globals: older links/bookmarklets may still call them
	window.collapseSection = function (name) { if (name === 'ALL') setAllSections(true);  else { var s = document.getElementById(name); if (s) { s.classList.add('folded');    saveState(); } } return false; };
	window.expandSection   = function (name) { if (name === 'ALL') setAllSections(false); else { var s = document.getElementById(name); if (s) { s.classList.remove('folded'); saveState(); } } return false; };

	var expandAll   = document.getElementById('dbx-ov-expand-all');
	var collapseAll = document.getElementById('dbx-ov-collapse-all');
	if (expandAll)   expandAll  .addEventListener('click', function (e) { e.preventDefault(); setAllSections(false); });
	if (collapseAll) collapseAll.addEventListener('click', function (e) { e.preventDefault(); setAllSections(true);  });

	// ---- per section toolbar: expand/collapse blocks + filter
	Array.prototype.forEach.call(document.querySelectorAll('.dbx-section-toolbar'), function (tb)
	{
		var list = document.getElementById(tb.getAttribute('data-list'));
		if ( ! list )
			return;
		var listBlocks = function () { return Array.prototype.slice.call(list.querySelectorAll('details.dbx-srv')); };

		tb.addEventListener('click', function (e)
		{
			var btn = e.target.closest('[data-act]');
			if ( ! btn )
				return;
			var act = btn.getAttribute('data-act');
			if (act === 'expand' || act === 'collapse')
			{
				listBlocks().forEach(function (d) { if (d.style.display !== 'none') d.open = (act === 'expand'); });
				saveState();
			}
		});
		var input = tb.querySelector('input[data-act=filter]');
		if (input)
		{
			input.addEventListener('input', function ()
			{
				var q = input.value.trim().toLowerCase();
				listBlocks().forEach(function (d) { d.style.display = ( ! q || (d.getAttribute('data-srv') || '').indexOf(q) >= 0) ? '' : 'none'; });
			});
		}
	});

	// ---- deep links: open the section + block that the #hash points at
	function openHash(scroll)
	{
		if ( ! location.hash )
			return;
		var el;
		try { el = document.getElementById(decodeURIComponent(location.hash.substring(1))); } catch (e) { return; }
		if ( ! el )
			return;
		var sec = el.closest('.dbx-sec');
		if (sec)
			sec.classList.remove('folded');
		var d = el.closest('details');
		if (d)
		{
			d.open = true;
			d.classList.add('flash');
			setTimeout(function () { d.classList.remove('flash'); }, 2500);
		}
		if (scroll !== false)
			(d || el).scrollIntoView({ block: 'start' });
	}
	window.dbxOverviewOpenHash = openHash;
	window.addEventListener('hashchange', function () { openHash(true); });

	// ---- section counts: written at the END of each section (only known then), shown in the section header and the menu
	sections.forEach(function (sec)
	{
		var src = sec.querySelector('.dbx-sec-count-src');
		var hdr = sec.querySelector(':scope > .card-header .dbx-sec-count');
		if ( ! src || ! hdr )
			return;
		hdr.textContent = src.getAttribute('data-text');
		hdr.className   = 'badge dbx-sec-count ' + src.getAttribute('data-class');
		hdr.hidden      = false;
	});

	// ---- section menu: counts + scroll spy
	var links = Array.prototype.slice.call(document.querySelectorAll('#dbx-ov-side a.nav-link[href^="#"]')).filter(function (a) { return a.getAttribute('href').length > 1; });
	links.forEach(function (a)
	{
		var sec   = document.querySelector(a.getAttribute('href'));
		var src   = sec ? sec.querySelector('.dbx-sec-count-src') : null;
		var badge = a.querySelector('.badge');
		if (src && badge)
		{
			var cls = src.getAttribute('data-class') || '';
			badge.textContent = src.getAttribute('data-count');
			// a grey count is shown light in the menu, a coloured one (alarms, late servers) keeps its colour
			badge.className   = 'badge ' + (cls === 'text-bg-secondary' ? 'bg-body-secondary text-body border' : cls);
			badge.hidden      = false;
		}
		a.addEventListener('click', function () { if (sec) { sec.classList.remove('folded'); saveState(); } });
	});
	function spy()
	{
		var cur = null;
		var limit = window.innerHeight * 0.3;
		links.forEach(function (a)
		{
			var s = document.querySelector(a.getAttribute('href'));
			if (s && s.getBoundingClientRect().top < limit)
				cur = a;
		});
		links.forEach(function (a) { a.classList.toggle('active', a === (cur || links[0])); });
	}
	window.addEventListener('scroll', spy, { passive: true });

	// ---- "Page loaded N seconds ago"
	var t0 = Date.now();
	var ago = document.getElementById('last-update-ts');
	if (ago)
	{
		setInterval(function ()
		{
			var s = Math.floor((Date.now() - t0) / 1000);
			ago.textContent = (s < 120) ? (s + ' seconds ago') : (Math.floor(s / 60) + ' minutes ago');
		}, 1000);
	}

	// ---- start: remembered state, then a deep link wins
	restoreState();
	blocks.forEach(function (d) { d.addEventListener('toggle', saveState); });
	openHash(true);
	spy();
})();

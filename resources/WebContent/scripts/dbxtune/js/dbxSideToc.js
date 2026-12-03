/*
 * DbxCentral - left side menu (table of contents) that can be hidden and resized (same as in the Daily Summary Report)
 * Used by: /overview (OverviewServlet) and /admin/admin.html. Layout and looks: dbxSideToc.css
 *
 * Call it right after the menu and the grip (not at the end of the page), so the saved width / hidden state is set before it is drawn:
 *   <script>dbxSideToc.init(document.currentScript.parentNode, 'dbxOverview');</script>
 *
 *  - the 'dbx-side-hide' button in the menu hides it, the 'dbx-side-open' button on the left edge shows it again
 *  - drag the grip = width (160-800 px), double click the grip = default width
 *  - both are remembered in this browser (localStorage: <keyPrefix>.side.width / <keyPrefix>.side.collapsed)
 *  - the link of the section in view gets the class 'active' (links added later, by the page's own script, are included)
 *  - --dbx-navbar-h = height of the navbar, so the sticky menu sits below it
 */
var dbxSideToc = (function ()
{
	'use strict';

	function getItem(k)    { try { return localStorage.getItem(k); } catch (e) { return null; } }
	function setItem(k, v) { try { localStorage.setItem(k, v);    } catch (e) {} }

	function init(lay, keyPrefix)
	{
		var side    = lay.querySelector('.dbx-side');
		var grip    = lay.querySelector('.dbx-side-grip');
		var keyW    = keyPrefix + '.side.width';
		var keyHide = keyPrefix + '.side.collapsed';

		// ---- navbar height
		var navbar = document.querySelector('nav.navbar');
		function setNavbarHeight() { if (navbar) document.documentElement.style.setProperty('--dbx-navbar-h', navbar.getBoundingClientRect().height + 'px'); }
		setNavbarHeight();
		window.addEventListener('resize', setNavbarHeight);

		// ---- saved width + hidden state
		var w = parseInt(getItem(keyW), 10);
		if (w >= 160 && w <= 800)
			lay.style.setProperty('--dbx-side-w', w + 'px');
		if (getItem(keyHide) === '1')
			lay.classList.add('dbx-side-collapsed');

		function toggle() { setItem(keyHide, lay.classList.toggle('dbx-side-collapsed') ? '1' : '0'); }
		lay.querySelectorAll('.dbx-side-hide, .dbx-side-open').forEach(function (b) { b.addEventListener('click', toggle); });

		// ---- the grip: drag = width, double click = default width
		grip.addEventListener('pointerdown', function (e)
		{
			e.preventDefault();
			var x0 = e.clientX, w0 = side.getBoundingClientRect().width;
			grip.classList.add('dbx-dragging');
			document.body.style.userSelect = 'none';
			function move(ev) { lay.style.setProperty('--dbx-side-w', Math.max(160, Math.min(800, w0 + ev.clientX - x0)) + 'px'); }
			function up()
			{
				document.removeEventListener('pointermove', move);
				document.removeEventListener('pointerup', up);
				grip.classList.remove('dbx-dragging');
				document.body.style.userSelect = '';
				setItem(keyW, Math.round(side.getBoundingClientRect().width));
			}
			document.addEventListener('pointermove', move);
			document.addEventListener('pointerup', up);
		});
		grip.addEventListener('dblclick', function () { lay.style.removeProperty('--dbx-side-w'); setItem(keyW, ''); });

		// ---- scroll spy: the link of the section at the top (just below the navbar) is 'active'
		//      scrolled to the bottom: the last section that is visible (the last sections can't reach the top)
		function spy()
		{
			var links    = Array.prototype.slice.call(side.querySelectorAll('a.nav-link[href^="#"]')).filter(function (a) { return a.getAttribute('href').length > 1; });
			var cur      = null;
			var atBottom = window.scrollY > 0 && window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 2;
			var limit    = atBottom ? window.innerHeight : (navbar ? navbar.getBoundingClientRect().height : 0) + 100;
			links.forEach(function (a)
			{
				var s = document.getElementById(a.getAttribute('href').substring(1));
				if (s && s.offsetParent !== null && s.getBoundingClientRect().top < limit)
					cur = a;
			});
			links.forEach(function (a) { a.classList.toggle('active', a === (cur || links[0])); });
		}
		window.addEventListener('scroll',    spy, { passive: true });
		window.addEventListener('scrollend', spy); // a smooth scroll (link click, scroll-behavior: smooth) can end without a last 'scroll' at its final position
		window.addEventListener('load',      spy);
	}

	return { init: init };
})();

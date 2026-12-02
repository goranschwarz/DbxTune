/**
 * dbxShowplanPostgres.js — PostgreSQL graphical execution plan renderer
 *
 * Parses PostgreSQL EXPLAIN output — both EXPLAIN (FORMAT JSON) (including auto_explain log lines
 * and GCP Cloud SQL Query Insights stitched plans) and plain-text EXPLAIN / EXPLAIN ANALYZE — into
 * the same tree model used by the other DbxTune Showplan renderers, and renders it as the same
 * CSS/DOM box-and-connector diagram with DbxTune's light/dark palette (--sp-*).
 *
 * Inspired by Dalibo PEV2 (https://github.com/dalibo/pev2) for PostgreSQL-specific insights:
 *   - Exclusive (self) vs inclusive duration, cost, and buffer accounting (parallel worker aware)
 *   - Plan Summary bar (Actual vs Estimated, Execution/Planning time, Buffers, Triggers, JIT, Settings)
 *   - Interactive Highlight metric switcher (Duration / Cost / Rows / Buffers / Estimation)
 *   - Row misestimation factor badges, disk spill (Sort / Hash Batches / Temp blocks), Lossy Bitmap,
 *     Heap Fetches, Parallel worker stacks + per-worker breakdown bars, never-executed hatching
 *   - Live DDL Storage per-operator table/index size lookups & "Big table > N MB" warnings
 *   - PostgreSQL Plan Analysis findings with clickable [Node N] jump-to-box
 *
 * Entry points (same contract as SqlServerShowplan):
 *   var parsed = PostgresShowplan.parseText(planText);
 *   PostgresShowplan.render(containerEl, parsed, opts);
 *   PostgresShowplan.collectFindings(parsed, opts);
 *   PostgresShowplan.extractTableNames(parsed);
 *   PostgresShowplan.clearTableInfoCache();
 *   PostgresShowplan.renderPropertiesInto(containerEl, node);
 *   PostgresShowplan.closePanels();
 *   PostgresShowplan.anyPanelsOpen();
 *   PostgresShowplan.getLastParseError();
 *
 * Loaded AFTER dbxShowplanGraph.js (graph.html, ShowplanPostgresServlet).
 */

window.PostgresShowplan = (function () {

	var lastParseError = null;
	var BLOCK_BYTES = 8192; // PostgreSQL standard 8 KB page size

	// ─────────────────────────────────────────────────────────────────────────
	// Number & formatting helpers
	// ─────────────────────────────────────────────────────────────────────────

	function num(v) {
		if (v === undefined || v === null || v === '') return undefined;
		var n = parseFloat(v);
		return isNaN(n) ? undefined : n;
	}

	function fmtNum(n) {
		if (n === undefined || n === null || isNaN(n)) return undefined;
		var v = (Math.abs(n) < 10 && n !== Math.floor(n)) ? Math.round(n * 100) / 100 : Math.round(n);
		var parts = String(v).split('.');
		parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ',');
		return parts.join('.');
	}

	function fmtCost(n) {
		if (n === undefined || n === null || isNaN(n)) return undefined;
		if (n === 0) return '0';
		var s = (Math.abs(n) < 10 ? n.toFixed(2) : Math.abs(n) < 1000 ? n.toFixed(1) : String(Math.round(n)));
		s = s.replace(/\.00$/, '').replace(/(\.\d)0$/, '$1');
		var parts = s.split('.');
		parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ',');
		return parts.join('.');
	}

	function fmtPercent(p) {
		if (p === undefined || p === null || isNaN(p)) return undefined;
		if (p === 0) return '0%';
		if (p > 0 && p < 0.1) return '<0.1%';
		return (p >= 10 ? Math.round(p) : Math.round(p * 10) / 10) + '%';
	}

	function fmtDuration(ms) {
		if (ms === undefined || ms === null || isNaN(ms)) return undefined;
		if (ms <= 0) return '0 ms';
		if (ms < 1) return (Math.round(ms * 1000) / 1000) + ' ms';
		if (ms < 10) return (Math.round(ms * 100) / 100) + ' ms';
		if (ms < 1000) return (Math.round(ms * 10) / 10) + ' ms';
		var d = Math.floor(ms / 86400000);
		var h = Math.floor((ms % 86400000) / 3600000);
		var m = Math.floor((ms % 3600000) / 60000);
		var s = Math.floor((ms % 60000) / 1000);
		var rest = Math.round(ms % 1000);
		var parts = [];
		if (d > 0) parts.push(d + 'd');
		if (h > 0) parts.push(h + 'h');
		if (m > 0) parts.push(m + 'm');
		if (s > 0) parts.push(s + 's');
		if (rest > 0 || !parts.length) parts.push(rest + 'ms');
		return parts.join(' ');
	}

	function fmtBytes(b) {
		if (b === undefined || b === null || isNaN(b)) return undefined;
		if (b >= 1073741824) return (b / 1073741824).toFixed(2) + ' GB';
		if (b >= 1048576)    return (b / 1048576).toFixed(1) + ' MB';
		if (b >= 1024)       return (b / 1024).toFixed(1) + ' KB';
		return Math.round(b) + ' B';
	}

	function fmtBlocks(blocks) {
		if (blocks === undefined || blocks === null || isNaN(blocks) || blocks === 0) return undefined;
		return fmtNum(blocks) + ' blks (' + fmtBytes(blocks * BLOCK_BYTES) + ')';
	}

	function fmtKb(kb) {
		if (kb === undefined || kb === null || isNaN(kb)) return undefined;
		return fmtBytes(kb * 1024);
	}

	// Row estimation factor: 10x off with at least 100 rows triggers warning (matching DbxTune + PEV2)
	function estActFactor(m) {
		if (m.estRowsTotal === undefined || m.actRowsTotal === undefined) return undefined;
		if (m.loops === 0) return undefined;
		var est = m.estRowsTotal, act = m.actRowsTotal;
		if (est <= 0 && act <= 0) return { factor: 1, dir: 'exact' };
		if (est <= 0) return { factor: Infinity, dir: 'over' };
		if (act <= 0) return { factor: Infinity, dir: 'under' };
		if (act >= est) return { factor: act / est, dir: 'over' };
		return { factor: est / act, dir: 'under' };
	}

	function isEstActWarn(m) {
		if (m.estRowsTotal === undefined || m.actRowsTotal === undefined) return false;
		if (m.loops === 0) return false;
		if (Math.max(m.estRowsTotal, m.actRowsTotal) < 100) return false;
		var f = estActFactor(m);
		return !!(f && f.factor >= 10);
	}

	function fmtEstActDiff(m) {
		if (m.estRowsTotal === undefined || m.actRowsTotal === undefined || m.loops === 0) return undefined;
		var f = estActFactor(m);
		if (!f) return undefined;
		if (m.actRowsTotal === 0) return m.estRowsTotal >= 10 ? '0 rows (est ' + fmtNum(m.estRowsTotal) + ')' : undefined;
		if (m.estRowsTotal <= 0)  return 'est 0';
		if (f.factor < 2) return undefined;
		var times = f.factor < 10 ? String(Math.round(f.factor * 10) / 10) : fmtNum(Math.round(f.factor));
		return times + 'x ' + (f.dir === 'over' ? 'more' : 'fewer');
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Parser — Sanitization + JSON & Plain-Text EXPLAIN
	// ─────────────────────────────────────────────────────────────────────────

	function trimBlankLines(str) {
		var lines = str.split('\n');
		while (lines.length && !lines[0].trim()) lines.shift();
		while (lines.length && !lines[lines.length - 1].trim()) lines.pop();
		return lines.join('\n');
	}

	function cleanRawInput(raw) {
		var text = trimBlankLines(String(raw || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n'));
		var preambleSql = undefined;
		var preambleParams = undefined;
		var autoExplainDurationMs = undefined;

		// Strip optional timestamp / LOG: / auto_explain prefix line(s):
		//   2026-12-02 10:00:00 UTC [1234] LOG:  duration: 245.123 ms  plan:
		//   duration: 245.123 ms  plan:
		var durMatch = text.match(/^(?:[^\n]*?\bLOG:\s+)?duration:\s*([0-9.]+)\s*ms\s+plan:\s*\n?/i);
		if (durMatch) {
			autoExplainDurationMs = parseFloat(durMatch[1]);
			text = trimBlankLines(text.substring(durMatch[0].length));
		}

		// Capture optional "Query Text:" header before a text plan (auto_explain text format)
		if (/^\s*Query Text:\s*/i.test(text) && !/^\s*[\[{]/.test(text)) {
			var lines = text.split('\n');
			var sqlLines = [lines[0].replace(/^\s*Query Text:\s*/i, '')];
			var idx = 1;
			while (idx < lines.length) {
				var ln = lines[idx];
				if (/^\s*$/.test(ln)) { idx++; break; }
				// Stop if next line looks like the start of a plan line (has "(cost=")
				if (/\(cost=\d/.test(ln)) break;
				if (/^\s*Query Parameters:\s*/i.test(ln)) {
					preambleParams = ln.replace(/^\s*Query Parameters:\s*/i, '').trim();
					idx++;
					continue;
				}
				sqlLines.push(ln);
				idx++;
			}
			preambleSql = sqlLines.join('\n').trim();
			text = trimBlankLines(lines.slice(idx).join('\n'));
		}

		// Strip psql table framing around JSON or text output:
		//   QUERY PLAN
		//   ------------
		//   ...
		//   (1 row) / (15 rows)
		var psqlLines = text.split('\n');
		if (psqlLines.length >= 3 && /^\s*\|?\s*QUERY PLAN\s*\|?\s*$/i.test(psqlLines[0]) && /^\s*[\-+=|]+\s*$/.test(psqlLines[1])) {
			psqlLines = psqlLines.slice(2);
			while (psqlLines.length && /^\s*\(\d+\s+rows?\)\s*$/i.test(psqlLines[psqlLines.length - 1])) {
				psqlLines.pop();
			}
			// Strip optional outer `| ... |` box borders & trailing `+` psql wrap markers (preserving relative indentation!)
			psqlLines = psqlLines.map(function (ln) {
				var s = ln;
				if (/^\s*\|.*\|\s*$/.test(s)) s = s.replace(/^\s*\|\s?/, '').replace(/\s*\|\s*$/, '');
				s = s.replace(/\s*\+\s*$/, '');
				return s;
			});
			text = trimBlankLines(psqlLines.join('\n'));
		} else {
			// Also strip trailing psql `+` line continuations inside JSON output
			if (/^\s*[\[{]/.test(text) && /\+\s*$/m.test(text)) {
				text = trimBlankLines(text.split('\n').map(function (ln) { return ln.replace(/\s*\+\s*$/, ''); }).join('\n'));
			}
		}

		return {
			text: text,
			preambleSql: preambleSql,
			preambleParams: preambleParams,
			autoExplainDurationMs: autoExplainDurationMs
		};
	}

	function tryParseJson(text) {
		var trimmed = text.trim();
		// Try direct parse first
		if (trimmed.charAt(0) === '[' || trimmed.charAt(0) === '{') {
			try { return JSON.parse(trimmed); } catch (e) {}
		}
		// CSV/pgAdmin double-quoted JSON cell: `"[{""Plan"": ...}]"`
		if (trimmed.charAt(0) === '"' && trimmed.charAt(trimmed.length - 1) === '"') {
			var inner = trimmed.slice(1, -1).replace(/""/g, '"');
			if (inner.charAt(0) === '[' || inner.charAt(0) === '{') {
				try { return JSON.parse(inner); } catch (e) {}
			}
			// Escaped JSON string `"{\\"Plan\\": ...}"`
			try {
				var unesc = JSON.parse(trimmed);
				if (typeof unesc === 'string') return JSON.parse(unesc);
			} catch (e) {}
		}
		// Look for embedded outermost [ ... ] or { ... } if surrounded by log headers/footers
		var firstArr = trimmed.indexOf('[');
		var firstObj = trimmed.indexOf('{');
		if (firstArr >= 0 && (firstObj === -1 || firstArr < firstObj)) {
			var lastArr = trimmed.lastIndexOf(']');
			if (lastArr > firstArr) {
				try { return JSON.parse(trimmed.substring(firstArr, lastArr + 1)); } catch (e) {}
			}
		}
		if (firstObj >= 0) {
			var lastObj = trimmed.lastIndexOf('}');
			if (lastObj > firstObj) {
				try { return JSON.parse(trimmed.substring(firstObj, lastObj + 1)); } catch (e) {}
			}
		}
		return null;
	}

	// ---- Plain-text EXPLAIN parser -> normalizes into official PG EXPLAIN JSON object ----

	function parseBufferList(str, target, prefix) {
		// e.g. "shared hit=123 read=45 dirtied=2 written=1, local hit=3, temp read=10 written=10"
		var scope = 'Shared';
		var parts = str.split(',');
		parts.forEach(function (part) {
			var p = part.trim();
			var sc = /^(shared|local|temp)\s+/i.exec(p);
			if (sc) {
				scope = sc[1].charAt(0).toUpperCase() + sc[1].slice(1).toLowerCase();
				p = p.substring(sc[0].length);
			}
			var re = /\b(hit|read|dirtied|written)\s*=\s*(\d+)/gi;
			var m;
			while ((m = re.exec(p)) !== null) {
				var kind = m[1].charAt(0).toUpperCase() + m[1].slice(1).toLowerCase();
				var key = (prefix || '') + scope + ' ' + kind + ' Blocks';
				target[key] = parseInt(m[2], 10);
			}
		});
	}

	function parseIoTimings(str, target) {
		// PG 17+: "shared read=1.234 write=0.567, temp read=2.345 write=0.100"
		// PG <=16: "read=1.234 write=0.567"
		var parts = str.split(',');
		parts.forEach(function (part) {
			var p = part.trim();
			var scope = 'Shared';
			var sc = /^(shared|local|temp)\s+/i.exec(p);
			if (sc) {
				scope = sc[1].charAt(0).toUpperCase() + sc[1].slice(1).toLowerCase();
				p = p.substring(sc[0].length);
			}
			var re = /\b(read|write)\s*=\s*([0-9.]+)/gi;
			var m;
			while ((m = re.exec(p)) !== null) {
				var kind = m[1].toLowerCase() === 'read' ? 'Read' : 'Write';
				var key = (scope === 'Temp' ? 'Temp I/O ' : scope === 'Local' ? 'Local I/O ' : 'I/O ') + kind + ' Time';
				target[key] = parseFloat(m[2]);
			}
		});
	}

	function parseSizeToKb(valStr, unitStr) {
		var v = parseFloat(valStr);
		if (isNaN(v)) return undefined;
		var u = (unitStr || 'kB').toLowerCase();
		if (u === 'gb') return Math.round(v * 1024 * 1024);
		if (u === 'mb') return Math.round(v * 1024);
		if (u === 'b')  return Math.round(v / 1024);
		return Math.round(v);
	}

	function parseTextHeader(headerStr) {
		var obj = {};
		var s = headerStr.trim();

		// Extract trailing parenthesized stats blocks:
		//   (cost=0.00..35.50 rows=2550 width=4) (actual time=0.015..0.240 rows=100 loops=1)
		//   (cost=0.00..10.00 rows=10 width=4) (never executed)
		var parenBlocks = [];
		s = s.replace(/\s*\(([^()]*)\)\s*$/g, function (full, inner) {
			parenBlocks.unshift(inner.trim());
			return '';
		});
		// Repeat in case there are 2 or 3 consecutive (...) blocks at the end
		while (/\([^()]*\)\s*$/.test(s)) {
			var mTail = /\s*\(([^()]*)\)\s*$/.exec(s);
			if (!mTail) break;
			// Only consume if it looks like cost/actual/never-executed stats, NOT part of an expression
			if (/^(?:cost=|actual\s|never\s+executed)/i.test(mTail[1].trim())) {
				parenBlocks.unshift(mTail[1].trim());
				s = s.substring(0, mTail.index);
			} else {
				break;
			}
		}

		parenBlocks.forEach(function (blk) {
			if (/^never executed$/i.test(blk)) {
				obj['Actual Loops'] = 0;
				obj['Actual Rows'] = 0;
				obj['_textNeverExecuted'] = true;
				return;
			}
			var cm = /cost=([0-9.]+)\.\.([0-9.]+)/i.exec(blk);
			if (cm) {
				obj['Startup Cost'] = parseFloat(cm[1]);
				obj['Total Cost']   = parseFloat(cm[2]);
			}
			var atm = /actual\s+time=([0-9.]+)\.\.([0-9.]+)/i.exec(blk);
			if (atm) {
				obj['Actual Startup Time'] = parseFloat(atm[1]);
				obj['Actual Total Time']   = parseFloat(atm[2]);
			}
			if (/^actual\b/i.test(blk)) {
				var ar = /\brows=(\d+)/i.exec(blk);
				if (ar) obj['Actual Rows'] = parseInt(ar[1], 10);
				var al = /\bloops=(\d+)/i.exec(blk);
				if (al) obj['Actual Loops'] = parseInt(al[1], 10);
			} else {
				var pr = /\brows=(\d+)/i.exec(blk);
				if (pr) obj['Plan Rows'] = parseInt(pr[1], 10);
				var pw = /\bwidth=(\d+)/i.exec(blk);
				if (pw) obj['Plan Width'] = parseInt(pw[1], 10);
			}
		});

		// Prefix modifiers: "Parallel ", "Async "
		if (/^Parallel\s+/i.test(s)) {
			obj['Parallel Aware'] = true;
			s = s.replace(/^Parallel\s+/i, '');
		}
		if (/^Async\s+/i.test(s)) {
			obj['Async Capable'] = true;
			s = s.replace(/^Async\s+/i, '');
		}

		// Partial / Finalize Aggregate
		var pm = /^(Partial|Finalize|Simple)\s+(HashAggregate|GroupAggregate|MixedAggregate|Aggregate)\b(.*)$/i.exec(s);
		if (pm) {
			obj['Partial Mode'] = pm[1].charAt(0).toUpperCase() + pm[1].slice(1).toLowerCase();
			s = pm[2] + pm[3];
		}

		// Normalize Join Type embedded in Node Type: "Hash Left Join", "Nested Loop Semi Join", "Merge Anti Join", etc.
		var jm = /^(Hash|Nested Loop|Merge)\s+(Right Semi|Right Anti|Left|Right|Full|Semi|Anti)\s+Join\b(.*)$/i.exec(s);
		if (jm) {
			obj['Join Type'] = jm[2];
			var base = jm[1].toLowerCase() === 'nested loop' ? 'Nested Loop' : (jm[1] + ' Join');
			s = base + jm[3];
		}

		// Normalize HashAggregate / GroupAggregate / MixedAggregate -> Aggregate + Strategy
		if (/^HashAggregate\b/i.test(s)) {
			obj['Node Type'] = 'Aggregate';
			obj['Strategy']  = 'Hashed';
			return obj;
		}
		if (/^GroupAggregate\b/i.test(s)) {
			obj['Node Type'] = 'Aggregate';
			obj['Strategy']  = 'Sorted';
			return obj;
		}
		if (/^MixedAggregate\b/i.test(s)) {
			obj['Node Type'] = 'Aggregate';
			obj['Strategy']  = 'Mixed';
			return obj;
		}

		// Extract "using <index>" and "on <rel> [alias]"
		// Examples:
		//   Index Scan Backward using idx_orders_dt on public.orders o
		//   Index Only Scan using idx_pk on orders
		//   Bitmap Index Scan on idx_status
		//   Seq Scan on public.customers c
		//   CTE Scan on my_cte cte_alias
		//   Insert on orders
		//   Update on public.orders o
		var scanM;
		if ((scanM = /^(Index Only Scan|Index Scan)(?:\s+(Backward))?\s+using\s+(\S+)\s+on\s+(\S+)(?:\s+(\S+))?$/i.exec(s))) {
			obj['Node Type'] = scanM[1];
			if (scanM[2]) obj['Scan Direction'] = 'Backward';
			obj['Index Name'] = scanM[3];
			setRelationFromToken(obj, scanM[4], scanM[5]);
			return obj;
		}
		if ((scanM = /^(Bitmap Index Scan)\s+on\s+(\S+)$/i.exec(s))) {
			obj['Node Type']  = scanM[1];
			obj['Index Name'] = scanM[2];
			return obj;
		}
		if ((scanM = /^(CTE Scan)\s+on\s+(\S+)(?:\s+(\S+))?$/i.exec(s))) {
			obj['Node Type'] = 'CTE Scan';
			obj['CTE Name']  = scanM[2];
			if (scanM[3]) obj['Alias'] = scanM[3];
			return obj;
		}
		if ((scanM = /^(Subquery Scan)\s+on\s+(\S+)$/i.exec(s))) {
			obj['Node Type'] = 'Subquery Scan';
			obj['Alias']     = scanM[2];
			return obj;
		}
		if ((scanM = /^(Function Scan|Table Function Scan)\s+on\s+(\S+)(?:\s+(\S+))?$/i.exec(s))) {
			obj['Node Type']     = scanM[1];
			obj['Function Name'] = scanM[2];
			if (scanM[3]) obj['Alias'] = scanM[3];
			return obj;
		}
		if ((scanM = /^(Values Scan)\s+on\s+(\S+)$/i.exec(s))) {
			obj['Node Type'] = 'Values Scan';
			obj['Alias']     = scanM[2];
			return obj;
		}
		if ((scanM = /^(Insert|Update|Delete|Merge)\s+on\s+(\S+)(?:\s+(\S+))?$/i.exec(s))) {
			obj['Node Type'] = 'ModifyTable';
			obj['Operation'] = scanM[1].charAt(0).toUpperCase() + scanM[1].slice(1).toLowerCase();
			setRelationFromToken(obj, scanM[2], scanM[3]);
			return obj;
		}
		if ((scanM = /^(.+?)\s+on\s+(\S+)(?:\s+(\S+))?$/i.exec(s))) {
			obj['Node Type'] = scanM[1].trim();
			setRelationFromToken(obj, scanM[2], scanM[3]);
			return obj;
		}

		obj['Node Type'] = s || 'Unknown';
		return obj;
	}

	function setRelationFromToken(obj, token, alias) {
		var clean = token.replace(/^"+|"+$/g, '');
		var dot = clean.indexOf('.');
		if (dot > 0) {
			obj['Schema']        = clean.substring(0, dot).replace(/^"+|"+$/g, '');
			obj['Relation Name'] = clean.substring(dot + 1).replace(/^"+|"+$/g, '');
		} else {
			obj['Relation Name'] = clean;
		}
		if (alias) obj['Alias'] = alias.replace(/^"+|"+$/g, '');
	}

	function applyTextAttributeLine(node, line) {
		var t = line.trim();
		var m;

		// Worker N: ...
		if ((m = /^Worker\s+(\d+):\s*(.*)$/i.exec(t))) {
			var wNum = parseInt(m[1], 10);
			var rest = m[2].trim();
			if (!node['Workers']) node['Workers'] = [];
			var worker = null;
			for (var wi = 0; wi < node['Workers'].length; wi++) {
				if (node['Workers'][wi]['Worker Number'] === wNum) { worker = node['Workers'][wi]; break; }
			}
			if (!worker) {
				worker = { 'Worker Number': wNum };
				node['Workers'].push(worker);
			}
			if (/^actual\s/i.test(rest) || /^never executed$/i.test(rest)) {
				var parsedW = parseTextHeader('W (' + rest + ')');
				['Actual Startup Time', 'Actual Total Time', 'Actual Rows', 'Actual Loops'].forEach(function (k) {
					if (parsedW[k] !== undefined) worker[k] = parsedW[k];
				});
			} else {
				applyTextAttributeLine(worker, rest);
			}
			return;
		}

		if ((m = /^Buffers:\s*(.+)$/i.exec(t))) {
			parseBufferList(m[1], node, '');
			return;
		}
		if ((m = /^I\/O Timings:\s*(.+)$/i.exec(t))) {
			parseIoTimings(m[1], node);
			return;
		}
		if ((m = /^WAL:\s*(.+)$/i.exec(t))) {
			var wr = /records=(\d+)/i.exec(m[1]); if (wr) node['WAL Records'] = parseInt(wr[1], 10);
			var wf = /fpi=(\d+)/i.exec(m[1]);     if (wf) node['WAL FPI']     = parseInt(wf[1], 10);
			var wb = /bytes=(\d+)/i.exec(m[1]);   if (wb) node['WAL Bytes']   = parseInt(wb[1], 10);
			return;
		}
		if ((m = /^Sort Method:\s*(.+?)\s+(Disk|Memory):\s*([0-9.]+)\s*(kB|MB|GB|B)\b/i.exec(t))) {
			node['Sort Method']     = m[1].trim();
			node['Sort Space Type'] = m[2].charAt(0).toUpperCase() + m[2].slice(1).toLowerCase();
			node['Sort Space Used'] = parseSizeToKb(m[3], m[4]);
			return;
		}
		if ((m = /^Buckets:\s*(\d+)(?:\s*\(originally\s+(\d+)\))?\s+Batches:\s*(\d+)(?:\s*\(originally\s+(\d+)\))?\s+Memory Usage:\s*([0-9.]+)\s*(kB|MB|GB|B)/i.exec(t))) {
			node['Hash Buckets']          = parseInt(m[1], 10);
			if (m[2]) node['Original Hash Buckets'] = parseInt(m[2], 10);
			node['Hash Batches']          = parseInt(m[3], 10);
			if (m[4]) node['Original Hash Batches'] = parseInt(m[4], 10);
			node['Peak Memory Usage']     = parseSizeToKb(m[5], m[6]);
			return;
		}
		if ((m = /^Hits:\s*(\d+)\s+Misses:\s*(\d+)\s+Evictions:\s*(\d+)\s+Overflows:\s*(\d+)\s+Memory Usage:\s*([0-9.]+)\s*(kB|MB|GB|B)/i.exec(t))) {
			node['Cache Hits']        = parseInt(m[1], 10);
			node['Cache Misses']      = parseInt(m[2], 10);
			node['Cache Evictions']   = parseInt(m[3], 10);
			node['Cache Overflows']   = parseInt(m[4], 10);
			node['Peak Memory Usage'] = parseSizeToKb(m[5], m[6]);
			return;
		}
		if ((m = /^Heap Blocks:\s*(.+)$/i.exec(t))) {
			var ex = /exact=(\d+)/i.exec(m[1]); if (ex) node['Exact Heap Blocks'] = parseInt(ex[1], 10);
			var lo = /lossy=(\d+)/i.exec(m[1]); if (lo) node['Lossy Heap Blocks'] = parseInt(lo[1], 10);
			return;
		}
		if ((m = /^Disk Usage:\s*([0-9.]+)\s*(kB|MB|GB|B)/i.exec(t))) {
			node['Disk Usage'] = parseSizeToKb(m[1], m[2]);
			return;
		}
		if ((m = /^Memory Usage:\s*([0-9.]+)\s*(kB|MB|GB|B)/i.exec(t))) {
			node['Peak Memory Usage'] = parseSizeToKb(m[1], m[2]);
			return;
		}

		// Generic "Key: Value"
		var kv = /^([A-Za-z][A-Za-z0-9 \-\/]+):\s*(.*)$/.exec(t);
		if (kv) {
			var key = kv[1].trim();
			var val = kv[2].trim();
			// Known integer keys
			if (/^(?:Rows Removed by .+|Heap Fetches|Workers Planned|Workers Launched|Subplans Removed|Tuples Inserted|Conflicting Tuples|Exact Heap Blocks|Lossy Heap Blocks|Hash Buckets|Hash Batches)$/i.test(key)) {
				var iv = parseInt(val, 10);
				node[key] = isNaN(iv) ? val : iv;
			} else if (/^(?:Output|Sort Key|Presorted Key|Group Key)$/i.test(key)) {
				node[key] = val.split(/,\s*/);
			} else if (/^(?:Single Copy|Async Capable|Parallel Aware|Inner Unique)$/i.test(key)) {
				node[key] = /^true$/i.test(val);
			} else {
				node[key] = val;
			}
		}
	}

	function parsePlainTextExplain(text) {
		var lines = text.split('\n');
		// Find the first line that looks like a PostgreSQL plan root: has `(cost=...)`
		var startIdx = -1;
		for (var i = 0; i < lines.length; i++) {
			if (/\(cost=\d/.test(lines[i])) { startIdx = i; break; }
		}
		if (startIdx === -1) return null;

		var rootObj = parseTextHeader(lines[startIdx]);
		if (!rootObj['Node Type']) return null;

		var rootIndent = lines[startIdx].search(/\S/);
		var topWrapper = { Plan: rootObj };
		var stack = [{ indent: rootIndent, node: rootObj }];
		var pendingSubplan = null; // { indent, name, rel }
		var inFooter = null;       // 'Planning' | 'JIT' | null

		for (var li = startIdx + 1; li < lines.length; li++) {
			var rawLine = lines[li];
			if (!rawLine.trim()) continue;
			var indent = rawLine.search(/\S/);
			var trimmed = rawLine.trim();

			// Top-level footer lines (at or left of rootIndent — psql pads all rows with 1 leading space)
			if (indent <= rootIndent) {
				var fm;
				if ((fm = /^Query Identifier:\s*(.+)$/i.exec(trimmed))) {
					topWrapper['Query Identifier'] = fm[1].trim();
					inFooter = null;
					continue;
				}
				if ((fm = /^Planning Time:\s*([0-9.]+)\s*ms/i.exec(trimmed))) {
					topWrapper['Planning Time'] = parseFloat(fm[1]);
					inFooter = null;
					continue;
				}
				if ((fm = /^Execution Time:\s*([0-9.]+)\s*ms/i.exec(trimmed))) {
					topWrapper['Execution Time'] = parseFloat(fm[1]);
					inFooter = null;
					continue;
				}
				if (/^Planning:$/i.test(trimmed)) {
					topWrapper['Planning'] = topWrapper['Planning'] || {};
					inFooter = 'Planning';
					continue;
				}
				if (/^JIT:$/i.test(trimmed)) {
					topWrapper['JIT'] = topWrapper['JIT'] || {};
					inFooter = 'JIT';
					continue;
				}
				if ((fm = /^Trigger\s+(.+?):\s*time=([0-9.]+)\s+calls=(\d+)/i.exec(trimmed))) {
					topWrapper['Triggers'] = topWrapper['Triggers'] || [];
					topWrapper['Triggers'].push({
						'Trigger Name': fm[1].trim(),
						'Time': parseFloat(fm[2]),
						'Calls': parseInt(fm[3], 10)
					});
					inFooter = null;
					continue;
				}
				if ((fm = /^Settings:\s*(.+)$/i.exec(trimmed))) {
					var settings = {};
					fm[1].split(/,\s*(?=[a-zA-Z_][a-zA-Z0-9_.]*\s*=)/).forEach(function (pair) {
						var eq = pair.indexOf('=');
						if (eq > 0) {
							settings[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim().replace(/^'|'$/g, '');
						}
					});
					topWrapper['Settings'] = settings;
					inFooter = null;
					continue;
				}
			}

			// Indented footer attributes (Planning Buffers, JIT details)
			if (inFooter === 'Planning' && indent > rootIndent) {
				var pm;
				if ((pm = /^Buffers:\s*(.+)$/i.exec(trimmed))) {
					parseBufferList(pm[1], topWrapper['Planning'], '');
				} else if ((pm = /^I\/O Timings:\s*(.+)$/i.exec(trimmed))) {
					parseIoTimings(pm[1], topWrapper['Planning']);
				}
				continue;
			}
			if (inFooter === 'JIT' && indent > rootIndent) {
				var jm;
				if ((jm = /^Functions:\s*(\d+)/i.exec(trimmed))) {
					topWrapper['JIT']['Functions'] = parseInt(jm[1], 10);
				} else if ((jm = /^Options:\s*(.+)$/i.exec(trimmed))) {
					var optsObj = {};
					jm[1].split(',').forEach(function (p) {
						var op = /^\s*([A-Za-z]+)\s+(true|false)\s*$/i.exec(p);
						if (op) optsObj[op[1]] = /^true$/i.test(op[2]);
					});
					topWrapper['JIT']['Options'] = optsObj;
				} else if ((jm = /^Timing:\s*(.+)$/i.exec(trimmed))) {
					var timObj = {};
					var tre = /([A-Za-z]+)\s+([0-9.]+)\s*ms/gi;
					var tm;
					while ((tm = tre.exec(jm[1])) !== null) {
						timObj[tm[1]] = parseFloat(tm[2]);
					}
					topWrapper['JIT']['Timing'] = timObj;
				}
				continue;
			}

			inFooter = null;

			// SubPlan / InitPlan / CTE section header inside the tree
			var spm = /^(InitPlan\s+\d+(?:\s*\([^)]*\))?|SubPlan\s+\d+(?:\s*\([^)]*\))?|CTE\s+\S+)\s*$/i.exec(trimmed);
			if (spm) {
				var spRel = /^InitPlan/i.test(spm[1]) ? 'InitPlan'
					: /^CTE/i.test(spm[1]) ? 'InitPlan' : 'SubPlan';
				pendingSubplan = { indent: indent, name: spm[1], rel: spRel };
				continue;
			}

			// Child operator line: "->  Node Type ..."
			var arrowMatch = /^->\s+(.+)$/.exec(trimmed);
			if (arrowMatch) {
				var childObj = parseTextHeader(arrowMatch[1]);
				// Pop stack until we find the parent with strictly smaller indent
				// If a pendingSubplan preceded this arrow at smaller/equal indent, anchor at pendingSubplan's indent
				var effIndent = (pendingSubplan && indent > pendingSubplan.indent) ? pendingSubplan.indent : indent;
				while (stack.length > 1 && stack[stack.length - 1].indent >= effIndent) {
					stack.pop();
				}
				if (pendingSubplan && indent > pendingSubplan.indent) {
					childObj['Subplan Name']        = pendingSubplan.name;
					childObj['Parent Relationship'] = pendingSubplan.rel;
					pendingSubplan = null;
				}
				var parent = stack[stack.length - 1].node;
				if (!parent['Plans']) parent['Plans'] = [];
				parent['Plans'].push(childObj);
				stack.push({ indent: indent, node: childObj });
				continue;
			}

			// Attribute line belonging to the node at the top of the stack (or matching ancestor indent)
			pendingSubplan = null;
			while (stack.length > 1 && stack[stack.length - 1].indent >= indent) {
				stack.pop();
			}
			applyTextAttributeLine(stack[stack.length - 1].node, trimmed);
		}

		return topWrapper;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Tree Model Builder + Exclusive/Inclusive Metric Calculator
	// ─────────────────────────────────────────────────────────────────────────

	function inferStatementVerb(sqlText, rootPlan) {
		if (rootPlan && rootPlan['Node Type'] === 'ModifyTable' && rootPlan['Operation']) {
			return String(rootPlan['Operation']).toUpperCase();
		}
		if (sqlText) {
			var m = /^\s*(?:\/\*[\s\S]*?\*\/\s*|--[^\n]*\n\s*)*(WITH\b[\s\S]*?\b(?:INSERT|UPDATE|DELETE|MERGE|SELECT)\b|SELECT|INSERT|UPDATE|DELETE|MERGE|CREATE|REFRESH|COPY|VALUES)\b/i.exec(sqlText);
			if (m) {
				var kw = m[1].toUpperCase();
				if (kw.indexOf('WITH') === 0) {
					var inner = /\b(INSERT|UPDATE|DELETE|MERGE|SELECT)\b/i.exec(kw);
					return inner ? inner[1].toUpperCase() : 'SELECT';
				}
				return kw;
			}
		}
		return 'QUERY PLAN';
	}

	function extractNode(rawNode, ctx, activeWorkers) {
		var op = rawNode['Node Type'] || 'Unknown';
		var label = op;
		if (op === 'ModifyTable' && rawNode['Operation']) label = rawNode['Operation'];
		else if (op === 'Aggregate' && rawNode['Strategy']) {
			if (rawNode['Strategy'] === 'Hashed') label = 'HashAggregate';
			else if (rawNode['Strategy'] === 'Sorted') label = 'GroupAggregate';
			else if (rawNode['Strategy'] === 'Mixed') label = 'MixedAggregate';
		}

		var nodeId = ctx.nextId++;
		var p = {
			nodeId:             nodeId,
			nodeType:           op,
			operation:          rawNode['Operation'],
			strategy:           rawNode['Strategy'],
			partialMode:        rawNode['Partial Mode'],
			joinType:           rawNode['Join Type'],
			innerUnique:        rawNode['Inner Unique'],
			parentRelationship: rawNode['Parent Relationship'],
			subplanName:        rawNode['Subplan Name'],
			schema:             rawNode['Schema'],
			relationName:       rawNode['Relation Name'],
			alias:              rawNode['Alias'],
			indexName:          rawNode['Index Name'],
			scanDirection:      rawNode['Scan Direction'],
			cteName:            rawNode['CTE Name'],
			functionName:       rawNode['Function Name'],
			parallelAware:      !!rawNode['Parallel Aware'],
			asyncCapable:       !!rawNode['Async Capable'],
			singleCopy:         !!rawNode['Single Copy'],
			// Predicates & keys
			indexCond:          rawNode['Index Cond'],
			filter:             rawNode['Filter'],
			joinFilter:         rawNode['Join Filter'],
			hashCond:           rawNode['Hash Cond'],
			mergeCond:          rawNode['Merge Cond'],
			recheckCond:        rawNode['Recheck Cond'],
			oneTimeFilter:      rawNode['One-Time Filter'],
			tidCond:            rawNode['TID Cond'],
			orderBy:            rawNode['Order By'],
			sortKey:            Array.isArray(rawNode['Sort Key']) ? rawNode['Sort Key'] : (rawNode['Sort Key'] ? [rawNode['Sort Key']] : undefined),
			presortedKey:       Array.isArray(rawNode['Presorted Key']) ? rawNode['Presorted Key'] : (rawNode['Presorted Key'] ? [rawNode['Presorted Key']] : undefined),
			groupKey:           Array.isArray(rawNode['Group Key']) ? rawNode['Group Key'] : (rawNode['Group Key'] ? [rawNode['Group Key']] : undefined),
			output:             Array.isArray(rawNode['Output']) ? rawNode['Output'] : undefined,
			cacheKey:           rawNode['Cache Key'],
			cacheMode:          rawNode['Cache Mode'],
			sortMethod:         rawNode['Sort Method'],
			sortSpaceType:      rawNode['Sort Space Type'],
			remoteSql:          rawNode['Remote SQL']
		};

		// Full table name for DDL Storage lookup (real relations only, never CTEs)
		if (p.relationName) {
			p.objName = p.schema ? (p.schema + '.' + p.relationName) : p.relationName;
		}
		if (p.cteName) ctx.cteNames[p.cteName.toLowerCase()] = true;

		var m = {
			startupCost:    num(rawNode['Startup Cost']),
			totalCost:      num(rawNode['Total Cost']),
			estRows:        num(rawNode['Plan Rows']),
			planWidth:      num(rawNode['Plan Width']),
			actStartupMs:   num(rawNode['Actual Startup Time']),
			actTotalMs:     num(rawNode['Actual Total Time']),
			actRows:        num(rawNode['Actual Rows']),
			loops:          num(rawNode['Actual Loops']),
			// Filtering / heap / sort / hash / memoize
			rowsRemovedByFilter:       num(rawNode['Rows Removed by Filter']),
			rowsRemovedByJoinFilter:   num(rawNode['Rows Removed by Join Filter']),
			rowsRemovedByIndexRecheck: num(rawNode['Rows Removed by Index Recheck']),
			rowsRemovedByConflict:     num(rawNode['Rows Removed by Conflict Filter']),
			subplansRemoved:           num(rawNode['Subplans Removed']),
			heapFetches:               num(rawNode['Heap Fetches']),
			exactHeapBlocks:           num(rawNode['Exact Heap Blocks']),
			lossyHeapBlocks:           num(rawNode['Lossy Heap Blocks']),
			sortSpaceUsedKb:           num(rawNode['Sort Space Used']),
			hashBuckets:               num(rawNode['Hash Buckets']),
			origHashBuckets:           num(rawNode['Original Hash Buckets']),
			hashBatches:               num(rawNode['Hash Batches']),
			origHashBatches:           num(rawNode['Original Hash Batches']),
			peakMemoryKb:              num(rawNode['Peak Memory Usage']),
			diskUsageKb:               num(rawNode['Disk Usage']),
			cacheHits:                 num(rawNode['Cache Hits']),
			cacheMisses:               num(rawNode['Cache Misses']),
			cacheEvictions:            num(rawNode['Cache Evictions']),
			cacheOverflows:            num(rawNode['Cache Overflows']),
			// Parallelism
			workersPlanned:            num(rawNode['Workers Planned']),
			workersLaunched:           num(rawNode['Workers Launched']),
			// Buffers (inclusive, cumulative per PG)
			sharedHit:                 num(rawNode['Shared Hit Blocks']),
			sharedRead:                num(rawNode['Shared Read Blocks']),
			sharedDirtied:             num(rawNode['Shared Dirtied Blocks']),
			sharedWritten:             num(rawNode['Shared Written Blocks']),
			localHit:                  num(rawNode['Local Hit Blocks']),
			localRead:                 num(rawNode['Local Read Blocks']),
			localDirtied:              num(rawNode['Local Dirtied Blocks']),
			localWritten:              num(rawNode['Local Written Blocks']),
			tempRead:                  num(rawNode['Temp Read Blocks']),
			tempWritten:               num(rawNode['Temp Written Blocks']),
			ioReadMs:                  num(rawNode['I/O Read Time']) !== undefined ? num(rawNode['I/O Read Time']) : num(rawNode['Shared I/O Read Time']),
			ioWriteMs:                 num(rawNode['I/O Write Time']) !== undefined ? num(rawNode['I/O Write Time']) : num(rawNode['Shared I/O Write Time']),
			tempIoReadMs:              num(rawNode['Temp I/O Read Time']),
			tempIoWriteMs:             num(rawNode['Temp I/O Write Time']),
			// WAL
			walRecords:                num(rawNode['WAL Records']),
			walFpi:                    num(rawNode['WAL FPI']),
			walBytes:                  num(rawNode['WAL Bytes'])
		};

		if (Array.isArray(rawNode['Workers']) && rawNode['Workers'].length) {
			m.workers = rawNode['Workers'];
		}

		// Track whether this plan carries EXPLAIN ANALYZE / BUFFERS
		if (m.actTotalMs !== undefined || m.actRows !== undefined || (m.loops !== undefined && m.loops > 0)) {
			ctx.hasActuals = true;
		}
		if (m.sharedHit !== undefined || m.sharedRead !== undefined || m.tempRead !== undefined || m.tempWritten !== undefined || m.localHit !== undefined || m.localRead !== undefined) {
			ctx.hasBuffers = true;
		}

		// Parallel workers context propagated below Gather / Gather Merge
		var childWorkers = activeWorkers || 0;
		if ((op === 'Gather' || op === 'Gather Merge') && !p.singleCopy) {
			var wl = m.workersLaunched !== undefined ? m.workersLaunched : (m.workersPlanned || 0);
			if (wl > 0) childWorkers = wl;
		}
		// Display double-frame stack + worker chip on EVERY operator running inside a parallel Gather
		// subtree (not Gather itself, and not InitPlans which run outside the worker pool), matching
		// SQL Server's parallel-zone visual language. Also handle standalone Parallel Aware fragments.
		if (activeWorkers > 0) {
			m.parWorkers = activeWorkers;
		} else if (p.parallelAware && m.workers && m.workers.length > 0) {
			m.parWorkers = m.workers.length;
		}
		m._activeWorkers = activeWorkers || 0;

		var node = {
			op:       label,
			label:    label,
			metrics:  m,
			props:    p,
			warnings: [],
			children: [],
			_rawJson: rawNode
		};

		var childPlans = Array.isArray(rawNode['Plans']) ? rawNode['Plans'] : [];
		childPlans.forEach(function (cp) {
			// InitPlan / SubPlan inside Gather usually run outside the parallel worker pool or independently
			var rel = cp['Parent Relationship'];
			var cw = (rel === 'InitPlan') ? 0 : childWorkers;
			node.children.push(extractNode(cp, ctx, cw));
		});

		return node;
	}

	function computeMetrics(stmtRoot, planInfo) {
		var hasActuals = planInfo.hasActuals;
		var planRoot = stmtRoot.children[0];
		if (!planRoot) return;

		// 1. Mark never-executed subtrees (only when the plan has actual runtime data).
		//    In EXPLAIN ANALYZE (and Cloud SQL Insights), a never-executed node either has Actual Loops === 0
		//    or omits Actual Loops / Actual Total Time altogether while siblings ran.
		if (hasActuals) {
			DbxShowplanGraph.markNeverExecuted(stmtRoot, function (n) {
				if (n.isStatement) return null;
				var m = n.metrics || {};
				if (m.loops !== undefined) return m.loops;
				if (m.actTotalMs === undefined && m.actRows === undefined) return 0;
				return 1;
			});
		}

		// 2. Post-order pass: compute loop-adjusted inclusive & exclusive time, cost, rows, and buffers
		function visit(n) {
			var m = n.metrics;
			n.children.forEach(visit);

			if (n.isStatement) return;

			var loops = (m.loops !== undefined) ? m.loops : (hasActuals && !n._neverExecuted ? 1 : undefined);
			var divisor = (m._activeWorkers > 0 && (n.props.parallelAware || (m.workers && m.workers.length > 0) || (loops && loops > 1 && m._activeWorkers > 0)))
				? (m._activeWorkers + 1) : 1;

			if (hasActuals && !n._neverExecuted) {
				var effLoops = loops !== undefined ? loops : 1;
				if (m.actRows !== undefined) m.actRowsTotal = Math.round(m.actRows * effLoops);
				if (m.estRows !== undefined) m.estRowsTotal = Math.round(m.estRows * effLoops);
				if (m.actTotalMs !== undefined) {
					m.inclusiveTimeMs = (m.actTotalMs * effLoops) / divisor;
				}
			} else if (!hasActuals) {
				if (m.estRows !== undefined) m.estRowsTotal = m.estRows;
			} else {
				// never executed
				m.actRowsTotal = 0;
				m.inclusiveTimeMs = 0;
			}

			// Exclusive duration: subtract direct non-InitPlan children's inclusive wall-clock time.
			// For Gather / Gather Merge, children's inclusiveTimeMs is already divided by (workers + 1).
			if (m.inclusiveTimeMs !== undefined) {
				var childTimeSum = 0;
				n.children.forEach(function (c) {
					if (c.metrics.inclusiveTimeMs !== undefined && c.props.parentRelationship !== 'InitPlan') {
						childTimeSum += c.metrics.inclusiveTimeMs;
					}
				});
				m.exclusiveTimeMs = Math.max(0, m.inclusiveTimeMs - childTimeSum);
			}

			// Exclusive cost (clamped at 0; Nested Loop inner cost is per-loop while parent is cumulative)
			if (m.totalCost !== undefined) {
				var childCostSum = 0;
				n.children.forEach(function (c) {
					if (c.metrics.totalCost !== undefined && c.props.parentRelationship !== 'InitPlan') {
						childCostSum += c.metrics.totalCost;
					}
				});
				m.exclusiveCost = Math.max(0, m.totalCost - childCostSum);
			}

			// Exclusive buffers (PG buffers are cumulative across subtree)
			var bufKeys = [
				['sharedHit', 'exSharedHit'], ['sharedRead', 'exSharedRead'],
				['sharedDirtied', 'exSharedDirtied'], ['sharedWritten', 'exSharedWritten'],
				['localHit', 'exLocalHit'], ['localRead', 'exLocalRead'],
				['localDirtied', 'exLocalDirtied'], ['localWritten', 'exLocalWritten'],
				['tempRead', 'exTempRead'], ['tempWritten', 'exTempWritten'],
				['ioReadMs', 'exIoReadMs'], ['ioWriteMs', 'exIoWriteMs']
			];
			bufKeys.forEach(function (pair) {
				var incKey = pair[0], exKey = pair[1];
				if (m[incKey] !== undefined) {
					var cSum = 0;
					n.children.forEach(function (c) {
						if (c.metrics[incKey] !== undefined) cSum += c.metrics[incKey];
					});
					m[exKey] = Math.max(0, m[incKey] - cSum);
				}
			});

			// Totals for highlight bar
			var exBuf = (m.exSharedHit || 0) + (m.exSharedRead || 0) + (m.exSharedDirtied || 0) + (m.exSharedWritten || 0)
				+ (m.exLocalHit || 0) + (m.exLocalRead || 0) + (m.exTempRead || 0) + (m.exTempWritten || 0);
			var incBuf = (m.sharedHit || 0) + (m.sharedRead || 0) + (m.sharedDirtied || 0) + (m.sharedWritten || 0)
				+ (m.localHit || 0) + (m.localRead || 0) + (m.tempRead || 0) + (m.tempWritten || 0);
			if (planInfo.hasBuffers) {
				m.exTotalBlocks  = exBuf;
				m.incTotalBlocks = incBuf;
			}
			var shTotal = (m.sharedHit || 0) + (m.sharedRead || 0);
			if (shTotal > 0) m.cacheHitPct = (m.sharedHit || 0) * 100 / shTotal;
		}
		visit(stmtRoot);

		// 3. Plan-wide denominators for percentages & highlight normalization
		var totalExecMs = planInfo.executionTimeMs !== undefined
			? planInfo.executionTimeMs
			: (planRoot.metrics.inclusiveTimeMs || 0);
		var totalCost = planRoot.metrics.totalCost || 0;
		var maxRows = 0, maxExBlocks = 0, maxExCost = 0;

		DbxShowplanGraph.walkPlanNodes(planRoot, function (n) {
			var m = n.metrics;
			var rows = m.actRowsTotal !== undefined ? m.actRowsTotal : m.estRows;
			if (rows !== undefined && rows > maxRows) maxRows = rows;
			if (m.exTotalBlocks !== undefined && m.exTotalBlocks > maxExBlocks) maxExBlocks = m.exTotalBlocks;
			if (m.exclusiveCost !== undefined && m.exclusiveCost > maxExCost) maxExCost = m.exclusiveCost;
		});

		var totalBuffers = {
			sharedHit: planRoot.metrics.sharedHit || 0,
			sharedRead: planRoot.metrics.sharedRead || 0,
			sharedDirtied: planRoot.metrics.sharedDirtied || 0,
			sharedWritten: planRoot.metrics.sharedWritten || 0,
			tempRead: planRoot.metrics.tempRead || 0,
			tempWritten: planRoot.metrics.tempWritten || 0,
			ioReadMs: planRoot.metrics.ioReadMs || 0,
			ioWriteMs: planRoot.metrics.ioWriteMs || 0
		};
		planInfo.totalExecMs  = totalExecMs;
		planInfo.totalCost    = totalCost;
		planInfo.maxRows      = maxRows;
		planInfo.maxExBlocks  = maxExBlocks;
		planInfo.totalBuffers = totalBuffers;

		// Statement root summary metrics
		stmtRoot.metrics.totalCost       = totalCost;
		stmtRoot.metrics.estRows         = planRoot.metrics.estRows;
		stmtRoot.metrics.actRowsTotal    = planRoot.metrics.actRowsTotal;
		stmtRoot.metrics.executionTimeMs = totalExecMs;
		stmtRoot.metrics.planningTimeMs  = planInfo.planningTimeMs;

		// Stamp percentages & inline warning objects on every operator
		DbxShowplanGraph.walkPlanNodes(planRoot, function (n) {
			var m = n.metrics, p = n.props;
			if (m.exclusiveTimeMs !== undefined && totalExecMs > 0) {
				m.exclusiveTimePct = Math.min(100, (m.exclusiveTimeMs / totalExecMs) * 100);
			}
			if (m.exclusiveCost !== undefined && totalCost > 0) {
				m.exclusiveCostPct = Math.min(100, (m.exclusiveCost / totalCost) * 100);
			}

			// Inline operator warnings (drive the corner `!` badge + detail panel Warnings)
			if (!n._neverExecuted) {
				if (p.sortSpaceType && /disk/i.test(p.sortSpaceType)) {
					n.warnings.push({
						type: 'SortSpill',
						text: 'External disk sort (' + (p.sortMethod || 'external') + (m.sortSpaceUsedKb ? ', ' + fmtKb(m.sortSpaceUsedKb) : '') + ') - exceeded work_mem.'
					});
				}
				if (m.hashBatches !== undefined && m.hashBatches > 1) {
					n.warnings.push({
						type: 'HashSpill',
						text: 'Hash spilled to disk (' + m.hashBatches + ' batches' + (m.origHashBatches && m.origHashBatches !== m.hashBatches ? ', originally ' + m.origHashBatches : '') + (m.peakMemoryKb ? ', peak ' + fmtKb(m.peakMemoryKb) : '') + ') - exceeded work_mem.'
					});
				}
				if (m.diskUsageKb !== undefined && m.diskUsageKb > 0) {
					n.warnings.push({
						type: 'DiskUsage',
						text: 'Operator spilled ' + fmtKb(m.diskUsageKb) + ' to temporary disk storage.'
					});
				}
				if (m.lossyHeapBlocks !== undefined && m.lossyHeapBlocks > 0) {
					n.warnings.push({
						type: 'LossyBitmap',
						text: 'Bitmap Heap Scan had ' + fmtNum(m.lossyHeapBlocks) + ' lossy heap blocks (recheck required) - work_mem too small for exact TIDs.'
					});
				}
				if (m.workersPlanned !== undefined && m.workersLaunched !== undefined && m.workersLaunched < m.workersPlanned) {
					n.warnings.push({
						type: 'WorkerShortfall',
						text: 'Only ' + m.workersLaunched + ' of ' + m.workersPlanned + ' planned parallel workers launched (check max_parallel_workers / max_worker_processes).'
					});
				}
				if (isEstActWarn(m)) {
					n.warnings.push({
						type: 'RowMisestimate',
						text: 'Row estimate was off: estimated ' + fmtNum(m.estRowsTotal) + ', actual ' + fmtNum(m.actRowsTotal) + ' (' + fmtEstActDiff(m) + ').'
					});
				}
			}
		});
	}

	function parseText(planText) {
		lastParseError = null;
		if (planText && typeof planText === 'object') {
			try { planText = JSON.stringify(planText); } catch (e) { planText = ''; }
		}
		if (!planText || !String(planText).trim()) {
			lastParseError = 'The plan is empty.';
			return null;
		}

		var cleaned = cleanRawInput(planText);
		var format = 'json';
		var entries = [];

		var json = tryParseJson(cleaned.text);
		if (json !== null) {
			if (Array.isArray(json)) {
				entries = json.filter(function (item) { return item && typeof item === 'object' && (item.Plan || item['Node Type']); });
			} else if (typeof json === 'object') {
				if (json.Plan || json['Node Type']) entries = [json];
			}
			if (!entries.length) {
				lastParseError = 'Valid JSON, but no PostgreSQL "Plan" or "Node Type" object was found.';
				return null;
			}
		} else {
			var textEntry = parsePlainTextExplain(cleaned.text);
			if (!textEntry) {
				lastParseError = 'Could not recognize a PostgreSQL EXPLAIN plan (expected EXPLAIN (FORMAT JSON) or plain-text EXPLAIN output with "(cost=...)").';
				return null;
			}
			format = 'text';
			entries = [textEntry];
		}

		var statements = [];
		entries.forEach(function (entry, idx) {
			var rawRoot = entry.Plan ? entry.Plan : entry;
			if (!rawRoot || !rawRoot['Node Type']) return;

			var sqlText = entry['Query Text'] || cleaned.preambleSql || '';
			var queryId = entry['Query Identifier'];
			var ctx = { nextId: 1, hasActuals: false, hasBuffers: false, cteNames: {} };
			var planTree = extractNode(rawRoot, ctx, 0);

			var execTimeMs = num(entry['Execution Time']);
			if (execTimeMs === undefined && cleaned.autoExplainDurationMs !== undefined) {
				execTimeMs = cleaned.autoExplainDurationMs;
			}
			if (execTimeMs !== undefined) ctx.hasActuals = true;

			var triggers = Array.isArray(entry['Triggers']) ? entry['Triggers'] : [];
			var triggersTotalMs = 0;
			triggers.forEach(function (tr) { triggersTotalMs += num(tr['Time']) || 0; });

			var jit = (entry['JIT'] && typeof entry['JIT'] === 'object') ? entry['JIT'] : null;
			var jitTotalMs = jit && jit.Timing ? num(jit.Timing.Total) : undefined;
			var settings = (entry['Settings'] && typeof entry['Settings'] === 'object') ? entry['Settings'] : null;
			var planning = (entry['Planning'] && typeof entry['Planning'] === 'object') ? entry['Planning'] : null;

			var stmtVerb = inferStatementVerb(sqlText, rawRoot);
			var stmtRoot = {
				op:          stmtVerb,
				label:       stmtVerb,
				isStatement: true,
				metrics:     {},
				props:       { nodeId: 0, queryId: queryId, queryParameters: entry['Query Parameters'] || cleaned.preambleParams },
				warnings:    [],
				children:    [planTree],
				_rawJson:    entry
			};

			var planInfo = {
				format:           format,
				sqlText:          sqlText,
				queryId:          queryId,
				nodeCount:        ctx.nextId - 1,
				hasActuals:       ctx.hasActuals,
				hasBuffers:       ctx.hasBuffers,
				planningTimeMs:   num(entry['Planning Time']),
				executionTimeMs:  execTimeMs,
				planning:         planning,
				triggers:         triggers,
				triggersTotalMs:  triggersTotalMs,
				jit:              jit,
				jitTotalMs:       jitTotalMs,
				settings:         settings,
				cteNames:         ctx.cteNames
			};
			stmtRoot._planInfo = planInfo;

			computeMetrics(stmtRoot, planInfo);

			statements.push({
				label: stmtVerb + (queryId !== undefined && queryId !== null ? ' (Query ID: ' + queryId + ')' : ''),
				meta:  planInfo,
				steps: [{ label: '', root: stmtRoot }]
			});
		});

		if (!statements.length) {
			lastParseError = 'No executable plan nodes were found in the input.';
			return null;
		}

		return { format: format, rawText: planText, statements: statements };
	}

	/** Extract distinct real table names referenced in the parsed plan (excluding CTEs). */
	function extractTableNames(parsed) {
		var seen = {};
		var out = [];
		if (!parsed || !parsed.statements) return out;
		parsed.statements.forEach(function (stmt) {
			stmt.steps.forEach(function (step) {
				var ctes = (step.root._planInfo && step.root._planInfo.cteNames) || {};
				DbxShowplanGraph.walkPlanNodes(step.root, function (n) {
					var name = n.props && n.props.objName;
					if (!name) return;
					var low = name.toLowerCase();
					var bare = (n.props.relationName || '').toLowerCase();
					if (ctes[low] || ctes[bare]) return;
					if (!seen[low]) {
						seen[low] = true;
						out.push(name);
					}
				});
			});
		});
		return out;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Icons — reuses /images/qp_icons.png + /images/sql_join_*.png for visual parity
	// ─────────────────────────────────────────────────────────────────────────

	var ICON_SPRITE_URL = '/images/qp_icons.png';
	var ICON = {
		Catchall:           [-96, -256],
		Statement:          [-256, -128],
		TableScan:          [-32, -192],
		IndexScan:          [-96, -96],
		IndexSeek:          [-128, -96],
		ClusteredIndexScan: [-224, 0],
		Bitmap:             [-256, -192],
		KeyLookup:          [-256, 0],
		NestedLoops:        [0, -96],
		HashMatch:          [-64, -64],
		MergeJoin:          [-288, -64],
		Sort:               [-128, -160],
		StreamAggregate:    [-224, -160],
		WindowAggregate:    [-160, -256],
		GatherStreams:      [-32, -64],
		Top:                [-160, -192],
		Concatenation:      [-64, -32],
		Filter:             [0, -64],
		TableSpool:         [-64, -192],
		IndexSpool:         [-160, -96],
		ConstantScan:       [-96, -32],
		ComputeScalar:      [-32, -32],
		TableInsert:        [0, -192],
		TableUpdate:        [-96, -192],
		TableDelete:        [-288, -160],
		TableMerge:         [-65, -256],
		TableValuedFunction:[-128, -192],
		RemoteScan:         [-160, -128],
		Assert:             [-32, 0]
	};

	function iconStyleFor(node) {
		var key = 'Catchall';
		var rawType = (node.props && node.props.nodeType) ? node.props.nodeType : (node.op || '');
		var t = String(rawType).replace(/^(?:Parallel|Finalize|Partial|Async)\s+/i, '');
		if (node.isStatement) key = 'Statement';
		else if (/^Seq Scan$/i.test(t)) key = 'TableScan';
		else if (/^Index Only Scan$/i.test(t)) key = 'IndexSeek';
		else if (/^Index Scan$/i.test(t)) key = 'IndexSeek';
		else if (/^Bitmap Index Scan$/i.test(t)) key = 'Bitmap';
		else if (/^Bitmap Heap Scan$/i.test(t)) key = 'KeyLookup';
		else if (/^BitmapAnd|BitmapOr$/i.test(t)) key = 'Bitmap';
		else if (/^Tid/i.test(t)) key = 'KeyLookup';
		else if (/^Sample Scan$/i.test(t)) key = 'TableScan';
		else if (/^Foreign Scan$/i.test(t)) key = 'RemoteScan';
		else if (/^Function Scan|Table Function Scan|ProjectSet$/i.test(t)) key = 'TableValuedFunction';
		else if (/^Values Scan|Result$/i.test(t)) key = 'ConstantScan';
		else if (/^CTE Scan|Named Tuplestore Scan|WorkTable Scan|Subquery Scan$/i.test(t)) key = 'TableSpool';
		else if (/^Nested Loop$/i.test(t)) key = 'NestedLoops';
		else if (/^Hash Join$/i.test(t)) key = 'HashMatch';
		else if (/^Hash$/i.test(t)) key = 'HashMatch';
		else if (/^Merge Join$/i.test(t)) key = 'MergeJoin';
		else if (/Sort$/i.test(t)) key = 'Sort';
		else if (/^HashAggregate$/i.test(t)) key = 'HashMatch';
		else if (/^(?:Group|Mixed)?Aggregate$|^Group$/i.test(t)) key = (node.props && node.props.strategy === 'Hashed') ? 'HashMatch' : 'StreamAggregate';
		else if (/^WindowAgg$/i.test(t)) key = 'WindowAggregate';
		else if (/^Gather/i.test(t)) key = 'GatherStreams';
		else if (/^Limit$/i.test(t)) key = 'Top';
		else if (/^Append|Merge Append|Recursive Union|SetOp$/i.test(t)) key = 'Concatenation';
		else if (/^Materialize|Memoize$/i.test(t)) key = 'IndexSpool';
		else if (/^Unique$/i.test(t)) key = 'Filter';
		else if (/^LockRows$/i.test(t)) key = 'Assert';
		else if (/^ModifyTable$/i.test(t)) {
			var modOp = (node.props && node.props.operation) || '';
			if (/insert/i.test(modOp)) key = 'TableInsert';
			else if (/update/i.test(modOp)) key = 'TableUpdate';
			else if (/delete/i.test(modOp)) key = 'TableDelete';
			else if (/merge/i.test(modOp)) key = 'TableMerge';
			else key = 'TableUpdate';
		}

		var pos = ICON[key] || ICON.Catchall;
		return 'background-image:url(' + ICON_SPRITE_URL + ');background-position:' + pos[0] + 'px ' + pos[1] + 'px;';
	}

	function joinTypeIconFor(node) {
		var jt = (node.props && node.props.joinType) || '';
		if (!jt) return null;
		if (/^inner$/i.test(jt)) return 'sql_join_inner.png';
		if (/^left$/i.test(jt))  return 'sql_join_left.png';
		if (/^right$/i.test(jt)) return 'sql_join_right.png';
		if (/^full$/i.test(jt))  return 'sql_join_outer.png';
		if (/^anti$/i.test(jt) || /left.*anti/i.test(jt)) return 'sql_join_left_exclude.png';
		if (/right.*anti/i.test(jt)) return 'sql_join_right_exclude.png';
		if (/^semi$/i.test(jt)) return 'sql_join_inner.png';
		return null;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Plain-English PostgreSQL operator descriptions (inspired by PEV2 + DbxTune)
	// ─────────────────────────────────────────────────────────────────────────

	var OPERATOR_DESCRIPTIONS = [
		{ test: /^Seq Scan$/i,             text: 'Reads every page of the table sequentially from disk/shared buffers. Efficient for small tables or when reading a large fraction of the table; costly on large tables when only a few rows match.' },
		{ test: /^Index Scan$/i,           text: 'Searches an index for matching entries and then fetches the full row from the table heap (checking MVCC visibility). Fast when selective; can become random-I/O heavy if many rows match.' },
		{ test: /^Index Only Scan$/i,      text: 'Satisfies the query directly from the index without reading the table heap — except for pages not marked all-visible in the visibility map (reported as Heap Fetches; VACUUM updates the visibility map).' },
		{ test: /^Bitmap Index Scan$/i,    text: 'Scans an index and builds an in-memory bitmap of matching heap page/tuple locations (TIDs), feeding a Bitmap Heap Scan above it.' },
		{ test: /^Bitmap Heap Scan$/i,     text: 'Reads heap pages in physical order using the bitmap from child Bitmap Index Scan(s), then rechecks conditions. If the bitmap exceeds work_mem it degrades to lossy (page-level) blocks and rechecks every row on those pages.' },
		{ test: /^Tid Scan|Tid Range Scan$/i, text: 'Fetches rows directly by physical tuple identifier (ctid).' },
		{ test: /^Nested Loop$/i,          text: 'For every row produced by the outer (first) child, executes the inner (second) child. Very fast when the outer input is small and the inner side uses an index; very slow when outer rows are large and inner loops run thousands of times.' },
		{ test: /^Hash Join$/i,            text: 'Joins two inputs by probing an in-memory hash table built by its child Hash node. Ideal for medium/large unsorted equality joins; if the hash table exceeds work_mem it splits into multiple disk batches.' },
		{ test: /^Hash$/i,                 text: 'Builds an in-memory hash table from its child rows for a Hash Join above it. Watch Hash Batches > 1 (disk spill) and Peak Memory Usage.' },
		{ test: /^Merge Join$/i,           text: 'Walks two inputs that are already sorted on the join key in lockstep. Very fast with ordered indexes; expensive if it requires large Sort nodes underneath.' },
		{ test: /^Incremental Sort$/i,     text: 'Sorts data that is already ordered on a leading prefix of the sort key, sorting only within each prefix group in smaller memory batches.' },
		{ test: /^Sort$/i,                 text: 'Sorts all input rows on the Sort Key (blocking operator). Uses quicksort/top-N heapsort in work_mem when it fits, or spills to temporary disk files ("external merge Disk") when it does not.' },
		{ test: /^HashAggregate$/i,        text: 'Groups rows and evaluates aggregates using an in-memory hash table (no input ordering needed). Spills to disk if groups exceed work_mem * hash_mem_multiplier.' },
		{ test: /^GroupAggregate$/i,       text: 'Aggregates rows that arrive already sorted on the Group Key, emitting each group as soon as the key changes (streaming, low memory).' },
		{ test: /^MixedAggregate|Aggregate$/i, text: 'Computes aggregate functions (COUNT, SUM, AVG, etc.) over input rows.' },
		{ test: /^WindowAgg$/i,            text: 'Evaluates window functions (OVER (PARTITION BY ... ORDER BY ...)) over sorted partitions.' },
		{ test: /^Gather Merge$/i,         text: 'Collects pre-sorted streams from parallel background workers and merges them while preserving sort order.' },
		{ test: /^Gather$/i,               text: 'Launches parallel background workers to run the subtree beneath it concurrently and collects their rows back to the leader process.' },
		{ test: /^Limit$/i,                text: 'Stops requesting rows from its child once the LIMIT (and OFFSET) count is satisfied, allowing upstream nodes to short-circuit.' },
		{ test: /^Materialize$/i,          text: 'Caches child rows in memory (or temp file) so a parent operator (such as a Nested Loop inner side) can re-scan them without re-executing the subtree.' },
		{ test: /^Memoize$/i,              text: 'Caches results of parameterized inner scans by Cache Key (PG 14+) to avoid repeating identical Nested Loop lookups.' },
		{ test: /^Append|Merge Append$/i,  text: 'Combines rows from multiple child plans (used for partitioned tables, inheritance, and UNION ALL).' },
		{ test: /^CTE Scan$/i,             text: 'Reads rows from a materialized Common Table Expression (WITH ... AS MATERIALIZED).' },
		{ test: /^Subquery Scan$/i,        text: 'Scans the output of a subquery that could not be flattened into the outer query.' },
		{ test: /^Function Scan|Table Function Scan$/i, text: 'Executes a set-returning function and yields its rows as a scan.' },
		{ test: /^Foreign Scan$/i,         text: 'Fetches rows from a foreign table via a Foreign Data Wrapper (FDW).' },
		{ test: /^Unique$/i,               text: 'Eliminates consecutive duplicate rows from a pre-sorted stream (DISTINCT / UNION).' },
		{ test: /^LockRows$/i,             text: 'Acquires row-level locks (SELECT ... FOR UPDATE / FOR SHARE).' },
		{ test: /^ModifyTable|Insert|Update|Delete|Merge$/i, text: 'Applies INSERT, UPDATE, DELETE, or MERGE row modifications to the target table and its indexes.' },
		{ test: /^Result$/i,               text: 'Computes constant expressions or checks a One-Time Filter without scanning a table.' },
		{ test: /^BitmapAnd|BitmapOr$/i,   text: 'Combines multiple child bitmaps using bitwise AND/OR before feeding a Bitmap Heap Scan.' }
	];

	function operatorDescriptionFor(node) {
		if (node.isStatement) return 'The top-level PostgreSQL statement and its overall Planning, Execution, Buffer, Trigger, and JIT totals.';
		var candidates = [node.label, node.props && node.props.nodeType];
		for (var c = 0; c < candidates.length; c++) {
			if (!candidates[c]) continue;
			for (var i = 0; i < OPERATOR_DESCRIPTIONS.length; i++) {
				if (OPERATOR_DESCRIPTIONS[i].test.test(candidates[c])) return OPERATOR_DESCRIPTIONS[i].text;
			}
		}
		return undefined;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// CSS (mirrors dbxShowplanSqlServer.js using DbxShowplanTheme --sp-* palette)
	// ─────────────────────────────────────────────────────────────────────────

	var STYLE_INJECTED = false;
	var CSS = ''
		+ '.pg-plan-wrap { font-family: -apple-system, Segoe UI, Roboto, sans-serif; font-size: 0.8em; padding: 4px 0 8px 0; }'
		// Summary & Highlight bar (inspired by PEV2, styled with DbxTune --sp-* palette)
		+ '.pg-plan-summary { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; padding: 6px 10px; margin-bottom: 8px; border: 1px solid var(--sp-border); border-radius: 4px; background: var(--sp-bg); font-size: 11px; color: var(--sp-text-1); }'
		+ '.pg-plan-stat { display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; }'
		+ '.pg-plan-stat-lbl { color: var(--sp-text-4); }'
		+ '.pg-plan-stat-val { font-weight: 600; color: var(--sp-text); }'
		+ '.pg-plan-stat-warn { color: var(--sp-err); font-weight: 700; }'
		+ '.pg-plan-chip { display: inline-block; padding: 1px 7px; border-radius: 10px; font-size: 10px; font-weight: 600; border: 1px solid var(--sp-border); background: var(--sp-bg-2); color: var(--sp-text-2); }'
		+ '.pg-plan-chip-actual { background: var(--sp-ok-chip-bg); color: var(--sp-ok-chip-text); border-color: var(--sp-ok-chip-border); }'
		+ '.pg-plan-chip-est { background: var(--sp-est-chip-bg); color: var(--sp-est-chip-text); border-color: var(--sp-est-chip-border); }'
		+ '.pg-plan-chip-warn { background: var(--sp-warn-chip-bg); color: var(--sp-warn-chip-text); border-color: var(--sp-warn-chip-border); }'
		+ '.pg-plan-hl-group { display: inline-flex; align-items: center; margin-left: auto; }'
		+ '.pg-plan-hl-lbl { font-size: 10px; color: var(--sp-text-4); margin-right: 5px; }'
		+ '.pg-plan-hl-btns { display: inline-flex; align-items: stretch; }'
		+ '.pg-plan-hl-btn { position: relative; border: 1px solid var(--sp-border-btn); background: var(--sp-bg-btn); color: var(--sp-text-2); font-size: 10px; padding: 2px 8px; border-radius: 0; margin-left: -1px; cursor: pointer; line-height: 1.45; transition: background 0.12s ease, color 0.12s ease; }'
		+ '.pg-plan-hl-btn:first-child { margin-left: 0; border-radius: 4px 0 0 4px; }'
		+ '.pg-plan-hl-btn:last-child { border-radius: 0 4px 4px 0; }'
		+ '.pg-plan-hl-btn:hover:not(:disabled) { z-index: 1; background: var(--sp-bg-3); color: var(--sp-text); }'
		+ '.pg-plan-hl-btn.active { z-index: 2; background: var(--sp-blue); border-color: var(--sp-blue); color: #fff; font-weight: 600; }'
		+ '.pg-plan-hl-btn:disabled { opacity: 0.42; cursor: not-allowed; }'
		// PEV2-inspired hotspot indicator strip inside the summary bar ("Where to look")
		+ '.pg-plan-hotspots { flex: 1 0 100%; display: flex; flex-wrap: wrap; align-items: center; gap: 4px 6px; padding-top: 5px; margin-top: 1px; border-top: 1px solid var(--sp-border-2); }'
		+ '.pg-plan-hs-lbl { font-size: 10px; color: var(--sp-text-4); margin-right: 2px; white-space: nowrap; }'
		+ '.pg-plan-hs-pill { display: inline-flex; align-items: center; gap: 4px; padding: 1px 7px; border-radius: 10px; font-size: 10px; font-weight: 600; border: 1px solid var(--sp-border); background: var(--sp-bg-2); color: var(--sp-text-2); cursor: pointer; line-height: 1.5; transition: filter 0.12s ease, transform 0.08s ease; }'
		+ '.pg-plan-hs-pill:hover { filter: brightness(0.95); }'
		+ '.pg-plan-hs-pill:active { transform: translateY(1px); }'
		+ '.pg-plan-hs-pill .pg-plan-hs-sub { font-weight: 400; opacity: 0.9; }'
		+ '.pg-plan-hs-crit { background: var(--sp-sev-err-bg); border-color: var(--sp-sev-err-border); color: var(--sp-err); }'
		+ '.pg-plan-hs-warn { background: var(--sp-sev-warn-bg); border-color: var(--sp-sev-warn-border); color: var(--sp-warn-text); }'
		+ '.pg-plan-hs-info { background: var(--sp-sev-info-bg); border-color: var(--sp-sev-info-border); color: var(--sp-info); }'
		// Compact tree layout (identical geometry to dbxShowplanSqlServer.js)
		+ '.pg-plan-tree { width: max-content; padding: 8px 4px 16px 4px; }'
		+ '.pg-plan-tree.pg-plan-lines li::before, .pg-plan-tree.pg-plan-lines li::after, .pg-plan-tree.pg-plan-lines ul ul::before { display: none !important; }'
		+ '.pg-plan-tree.pg-plan-lines { position: relative; }'
		+ '.pg-plan-connector-svg { position: absolute; top: 0; left: 0; overflow: visible; pointer-events: none; }'
		+ '.pg-plan-connector-hit { pointer-events: stroke; cursor: help; }'
		+ '.pg-plan-tree ul, .pg-plan-tree li { pointer-events: none; }'
		+ '.pg-plan-box { pointer-events: auto; }'
		+ '.pg-plan-box-cell { display: contents; }'
		+ '.pg-plan-tree.pg-plan-compact-h ul { display: block; list-style: none; margin: 0; padding: 0; position: static; }'
		+ '.pg-plan-tree.pg-plan-compact-h li { display: table; list-style: none; position: static; padding: 0; margin: 0; }'
		+ '.pg-plan-tree.pg-plan-compact-h li > .pg-plan-box-cell { display: table-cell; vertical-align: top; }'
		+ '.pg-plan-tree.pg-plan-compact-h li > ul { display: table-cell; vertical-align: top; padding-left: 56px; }'
		+ '.pg-plan-tree.pg-plan-compact-h li > ul > li { display: table; margin: 9px 0; }'
		+ '.pg-plan-tree.pg-plan-compact-h li > ul > li:first-child { margin-top: 0; }'
		+ '.pg-plan-tree.pg-plan-compact-h li > ul > li:last-child { margin-bottom: 0; }'
		+ '.pg-plan-tree.pg-plan-compact-h li:only-child { padding: 0; }'
		+ '.pg-plan-tree.pg-plan-compact-v ul { display: block; list-style: none; margin: 0; padding: 0; position: static; }'
		+ '.pg-plan-tree.pg-plan-compact-v li { display: table; list-style: none; position: static; padding: 0; margin: 0; }'
		+ '.pg-plan-tree.pg-plan-compact-v li > .pg-plan-box-cell { display: table-caption; caption-side: top; text-align: center; margin-bottom: 6px; }'
		+ '.pg-plan-tree.pg-plan-compact-v .pg-plan-box { display: inline-block; }'
		+ '.pg-plan-tree.pg-plan-compact-v li > ul { display: table-row; }'
		+ '.pg-plan-tree.pg-plan-compact-v li > ul > li { display: table-cell; vertical-align: top; padding: 40px 6px 0 6px; }'
		+ '.pg-plan-tree.pg-plan-compact-v li > ul > li:first-child { padding-left: 0; }'
		+ '.pg-plan-tree.pg-plan-compact-v li > ul > li:last-child { padding-right: 0; }'
		// Node boxes
		+ '.pg-plan-box { position: relative; border: 1px solid var(--sp-node-border); border-radius: 5px; background: var(--sp-bg); padding: 5px 9px 7px 9px; cursor: pointer; min-width: 128px; max-width: 230px; text-align: center; box-shadow: 0 1px 2px var(--sp-shadow); }'
		+ '.pg-plan-box:hover { border-color: var(--sp-sel); }'
		+ '.pg-plan-box.pg-plan-warn { border-color: var(--sp-warn-border); background: var(--sp-warn-bg); }'
		+ '.pg-plan-box.pg-plan-has-warning { border-color: var(--sp-warn-border); }'
		+ '.pg-plan-box.pg-plan-big-table { border-color: var(--sp-err); border-width: 2px; background: var(--sp-err-bg); }'
		+ '.pg-plan-box.pg-plan-spill { border-color: var(--sp-err); border-width: 2px; background: var(--sp-err-bg); }'
		+ '.pg-plan-box.pg-plan-selected { border-color: var(--sp-blue); border-width: 2px; box-shadow: 0 0 0 3px rgba(42,110,187,0.18); }'
		+ '.pg-plan-box.pg-plan-statement { border-color: var(--sp-stmt-border); border-width: 2px; background: var(--sp-bg-2); }'
		+ '.pg-plan-nodeid { position: absolute; top: 2px; right: 4px; font-size: 0.72em; color: var(--sp-text-7); line-height: 1; }'
		+ '.pg-plan-corner-warn { position: absolute; top: -8px; left: -8px; width: 17px; height: 17px; border-radius: 50%; background: #d9822b; border: 1.5px solid var(--sp-bg); color: #fff; font-size: 12px; font-weight: 700; line-height: 1; display: flex; align-items: center; justify-content: center; box-shadow: 0 1px 3px var(--sp-shadow-2); }'
		+ '.pg-plan-rel-chip { display: inline-block; font-size: 0.72em; font-weight: 600; padding: 0 5px; margin-bottom: 2px; border-radius: 3px; background: var(--sp-sel-bg); color: var(--sp-blue); border: 1px solid var(--sp-border); max-width: 190px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }'
		+ '.pg-plan-icon { width: 32px; height: 32px; margin: 0 auto; background-repeat: no-repeat; }'
		+ '.pg-plan-icon-row { position: relative; display: flex; align-items: center; justify-content: center; gap: 2px; }'
		+ '.pg-plan-icon-row .pg-plan-icon { margin: 0; }'
		+ '.pg-plan-jointype-icon { width: 32px; height: 32px; background-repeat: no-repeat; background-size: 32px 32px; flex: none; }'
		+ '.pg-plan-icon-badge { width: 16px; height: 16px; background-repeat: no-repeat; flex: none; }'
		+ '.pg-plan-ddlinfo-icon { position: absolute; right: 2px; top: 50%; transform: translateY(-50%); background-image: url(/images/ddlinfo.png); background-size: 16px 16px; }'
		+ '.pg-plan-ddlinfo-icon.pg-plan-ddlinfo-missing::after { content: \'\'; position: absolute; right: -3px; bottom: -3px; width: 9px; height: 9px; border-radius: 50%; background: var(--sp-err); box-shadow: 0 0 0 1.5px var(--sp-bg); }'
		+ '.pg-plan-ddlinfo-icon.pg-plan-ddlinfo-missing::before { content: \'\\2715\'; position: absolute; right: -3px; bottom: -4px; width: 9px; height: 9px; font-size: 7px; line-height: 9px; color: #fff; text-align: center; z-index: 1; }'
		+ '.pg-plan-label { font-weight: 600; white-space: nowrap; }'
		+ '.pg-plan-logicalop { font-size: 0.85em; color: var(--sp-text-3); font-style: italic; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; max-width: 205px; margin: 0 auto; }'
		+ '.pg-plan-subtitle { font-size: 0.85em; color: var(--sp-text-2); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; max-width: 205px; margin: 0 auto; }'
		+ '.pg-plan-metric { font-size: 0.85em; color: var(--sp-text-3); white-space: nowrap; }'
		+ '.pg-plan-metric.pg-plan-warn-text { color: var(--sp-warn-text-3); font-weight: 600; }'
		+ '.pg-plan-metric-pct-warn { color: var(--sp-err); font-weight: 700; }'
		+ '.pg-plan-detail-pct-warn { color: var(--sp-err); font-weight: 700; }'
		+ '.pg-plan-metric-filter { color: var(--sp-blue-2); font-size: 0.85em; white-space: nowrap; }'
		+ '.pg-plan-metric.pg-plan-tablesize-warn { color: var(--sp-err); font-weight: 600; }'
		+ '.pg-plan-cost { font-weight: 600; color: var(--sp-text-1); }'
		+ '.pg-plan-cost.pg-plan-cost-high { color: var(--sp-err); }'
		+ '.pg-plan-time { color: var(--sp-blue); font-weight: 600; }'
		+ '.pg-plan-time.pg-plan-time-high { color: var(--sp-err); }'
		+ '.pg-plan-loops { color: var(--sp-text-4); font-weight: normal; }'
		// Bottom highlight bar on each box (driven by the active Highlight mode)
		+ '.pg-plan-hl-track { position: absolute; left: 2px; right: 2px; bottom: 1px; height: 3px; border-radius: 0 0 3px 3px; background: var(--sp-bg-track); overflow: hidden; }'
		+ '.pg-plan-hl-fill { display: block; height: 100%; width: 0; transition: width 0.15s ease; }'
		+ '.pg-plan-hl-lvl-1 { background: #6ea8fe; }'
		+ '.pg-plan-hl-lvl-2 { background: #f0ad4e; }'
		+ '.pg-plan-hl-lvl-3 { background: #e87722; }'
		+ '.pg-plan-hl-lvl-4 { background: #d93829; }'
		// Parallel sheets + chip
		+ '.pg-plan-parallel-overlay { position: absolute; top: 0; left: 0; pointer-events: none; }'
		+ '.pg-plan-parallel-sheet { position: absolute; border: 1px solid var(--sp-node-border); border-radius: 5px; background: var(--sp-bg); }'
		+ '.pg-plan-parallel-chip { position: absolute; right: -9px; bottom: -9px; min-width: 15px; height: 15px; padding: 0 3px; border-radius: 8px; background: var(--sp-chip); color: #fff; font-size: 10px; font-weight: 600; line-height: 15px; text-align: center; box-shadow: 0 1px 2px var(--sp-shadow-2); }'
		// Hover / pinned detail panel
		+ '.pg-plan-detail { position: fixed; z-index: 2000; color: var(--sp-text); background: var(--sp-tt-bg); border: 1px solid var(--sp-tt-border); border-radius: 4px; padding: 6px 10px; min-width: 230px; max-width: 580px; text-align: left; box-shadow: 0 2px 10px var(--sp-shadow-2); font-size: 11px; line-height: 1.35; max-height: 80vh; overflow-y: auto; overscroll-behavior: contain; }'
		+ '.pg-plan-detail table { border-collapse: collapse; }'
		+ '.pg-plan-detail-desc { white-space: normal; font-style: italic; color: var(--sp-tt-text); margin-bottom: 6px; padding-bottom: 6px; border-bottom: 1px solid var(--sp-tt-sep); line-height: 1.35; }'
		+ '.pg-plan-detail-grid { display: flex; align-items: flex-start; gap: 0 14px; }'
		+ '.pg-plan-detail-right { border-left: 1px solid var(--sp-tt-sep); padding-left: 14px; }'
		+ '.pg-plan-detail-idx-hdr { font-size: 10px; color: var(--sp-tt-text); font-weight: 600; margin-top: 5px; }'
		+ '.pg-plan-detail-wrap { white-space: normal; word-break: break-word; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 10.5px; }'
		+ '.pg-plan-idx-tbl td { white-space: normal; }'
		+ '.pg-plan-detail td { padding: 1px 6px 1px 0; vertical-align: top; white-space: nowrap; }'
		+ '.pg-plan-detail td.pg-plan-detail-key { color: var(--sp-text-4); }'
		+ '.pg-plan-detail.pg-plan-tooltip { pointer-events: none; cursor: default; }'
		+ '.pg-plan-detail-warnings { margin-bottom: 5px; }'
		+ '.pg-plan-detail-warn-line { color: var(--sp-warn-text); white-space: normal; max-width: 520px; line-height: 1.3; }'
		+ '.pg-plan-detail-hint { margin-top: 5px; padding-top: 4px; border-top: 1px solid var(--sp-tt-sep); color: var(--sp-tt-muted); font-size: 10px; white-space: normal; }'
		// Flash on [Node N] jump
		+ '@keyframes pg-plan-flash { 0%, 100% { box-shadow: 0 1px 2px var(--sp-shadow); } 20%, 60% { box-shadow: 0 0 0 5px rgba(74,144,217,0.85); } 40%, 80% { box-shadow: 0 1px 2px var(--sp-shadow); } }'
		+ '.pg-plan-box.pg-plan-flash { animation: pg-plan-flash 0.8s ease-in-out 5; }'
		// Per-worker bar rows in Properties pane
		+ '.pg-plan-prop-worker-row { display: flex; align-items: center; gap: 6px; font-size: 11px; padding: 1px 0; }'
		+ '.pg-plan-prop-worker-lbl { flex: 0 0 58px; color: var(--sp-text-4); }'
		+ '.pg-plan-prop-worker-track { flex: 1 1 auto; height: 9px; background: var(--sp-bg-track); border-radius: 2px; overflow: hidden; }'
		+ '.pg-plan-prop-worker-fill { display: block; height: 100%; background: var(--sp-sel); }'
		+ '.pg-plan-prop-worker-val { flex: 0 0 auto; min-width: 72px; text-align: right; color: var(--sp-text-1); }'
		// Shared DbxShowplanGraph styling
		+ DbxShowplanGraph.neverExecutedCss('pg-plan')
		+ DbxShowplanGraph.propsCss('pg-plan')
		+ DbxShowplanGraph.operatorMarkersCss('pg-plan');

	function injectStyle() {
		if (STYLE_INJECTED) return;
		var styleEl = document.createElement('style');
		styleEl.type = 'text/css';
		styleEl.appendChild(document.createTextNode(CSS));
		document.head.appendChild(styleEl);
		STYLE_INJECTED = true;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Shared detail panel system & Properties pane
	// ─────────────────────────────────────────────────────────────────────────

	var _panels = DbxShowplanGraph.createPanelSystem({
		prefix:     'pg-plan',
		buildPanel: function (node) { return buildDetailPanel(node); }
	});
	var _propsTarget = null;
	var _selectedBox = null;

	function selectNode($box, node) {
		if (_selectedBox) _selectedBox.removeClass('pg-plan-selected');
		_selectedBox = $box;
		if ($box) $box.addClass('pg-plan-selected');
		if (_propsTarget) renderPropertiesInto(_propsTarget, node);
	}

	function subtitleFor(node) {
		var p = node.props || {};
		var parts = [];
		if (p.objName) {
			parts.push(p.objName + (p.alias && p.alias !== p.relationName && p.alias !== p.objName ? ' (' + p.alias + ')' : ''));
		} else if (p.cteName) {
			parts.push('CTE ' + p.cteName + (p.alias && p.alias !== p.cteName ? ' (' + p.alias + ')' : ''));
		} else if (p.functionName) {
			parts.push(p.functionName + '()');
		} else if (p.alias) {
			parts.push(p.alias);
		}
		if (p.indexName) parts.push(p.indexName);
		return parts.length ? parts.join(' · ') : undefined;
	}

	function logicalSublineFor(node) {
		var p = node.props || {};
		var bits = [];
		if (p.partialMode) bits.push(p.partialMode);
		if (p.joinType && !/inner/i.test(p.joinType)) bits.push(p.joinType + ' Join');
		else if (p.joinType) bits.push('Inner Join');
		if (p.scanDirection && /backward/i.test(p.scanDirection)) bits.push('Backward');
		if (p.parallelAware) bits.push('Parallel');
		if (p.asyncCapable)  bits.push('Async');
		return bits.length ? bits.join(' · ') : undefined;
	}

	function propRow($into, key, val) { return DbxShowplanGraph.propRow($into, 'pg-plan', key, val); }
	function propSection($into, title) { return DbxShowplanGraph.propSection($into, 'pg-plan', title); }

	function propSectionIfAny($into, title, fill) {
		var $tmp = $('<div></div>');
		fill($tmp);
		if ($tmp.children().length) propSection($into, title).append($tmp.children());
	}

	function buildWorkerRows(workers, cap) {
		var rows = workers.map(function (w) {
			var loops = num(w['Actual Loops']);
			var r = num(w['Actual Rows']);
			return { num: w['Worker Number'], rows: (r !== undefined ? Math.round(r * (loops || 1)) : 0), ms: num(w['Actual Total Time']) };
		});
		var maxR = Math.max.apply(null, rows.map(function (r) { return r.rows; })) || 1;
		var shown = cap ? rows.slice(0, cap) : rows;
		var $frag = $();
		shown.forEach(function (w) {
			var pct = Math.max(0, Math.min(100, (w.rows / maxR) * 100));
			$frag = $frag.add($('<div class="pg-plan-prop-worker-row"></div>')
				.append($('<span class="pg-plan-prop-worker-lbl"></span>').text('Worker ' + w.num))
				.append($('<span class="pg-plan-prop-worker-track"></span>')
					.append($('<span class="pg-plan-prop-worker-fill"></span>').css('width', pct + '%')))
				.append($('<span class="pg-plan-prop-worker-val"></span>')
					.text(fmtNum(w.rows) + ' rows' + (w.ms !== undefined ? ' · ' + fmtDuration(w.ms) : ''))));
		});
		if (cap && rows.length > cap) {
			$frag = $frag.add($('<div style="font-size:10px;color:var(--sp-text-6);font-style:italic;margin-top:2px;"></div>')
				.text('+ ' + (rows.length - cap) + ' more workers - see Properties'));
		}
		return $frag;
	}

	function renderJsonTree($into, obj, depth) {
		if (!obj || typeof obj !== 'object') return;
		Object.keys(obj).forEach(function (k) {
			if (k === 'Plans' || k === 'Plan' || k === '_textNeverExecuted') return;
			var v = obj[k];
			if (v === null || v === undefined) return;
			if (Array.isArray(v)) {
				if (!v.length) return;
				if (typeof v[0] === 'object') {
					var $det = $('<details class="pg-plan-prop-xml"></details>');
					$det.append($('<summary></summary>').text(k + ' (' + v.length + ')'));
					var $body = $('<div class="pg-plan-prop-xml-body"></div>');
					v.forEach(function (item, idx) {
						var $sub = $('<details class="pg-plan-prop-xml"></details>');
						$sub.append($('<summary></summary>').text('[' + idx + ']'));
						var $sb = $('<div class="pg-plan-prop-xml-body"></div>');
						renderJsonTree($sb, item, depth + 2);
						$sub.append($sb);
						$body.append($sub);
					});
					$det.append($body);
					$into.append($det);
				} else {
					propRow($into, k, v.join(', '));
				}
			} else if (typeof v === 'object') {
				var $detObj = $('<details class="pg-plan-prop-xml"></details>');
				if (depth < 1) $detObj.attr('open', 'open');
				$detObj.append($('<summary></summary>').text(k + ' (' + Object.keys(v).length + ')'));
				var $bodyObj = $('<div class="pg-plan-prop-xml-body"></div>');
				renderJsonTree($bodyObj, v, depth + 1);
				$detObj.append($bodyObj);
				$into.append($detObj);
			} else {
				propRow($into, k, typeof v === 'number' ? fmtNum(v) : String(v));
			}
		});
	}

	function buildDetailPanel(node) {
		var $panel = $('<div class="pg-plan-detail"></div>');
		var m = node.metrics || {}, p = node.props || {};
		var warn = isEstActWarn(m) && !node._neverExecuted;

		var desc = operatorDescriptionFor(node);
		if (desc) $panel.append($('<div class="pg-plan-detail-desc"></div>').text(desc));

		if (node.warnings && node.warnings.length) {
			var $w = $('<div class="pg-plan-detail-warnings"></div>');
			node.warnings.forEach(function (wn) {
				$w.append($('<div class="pg-plan-detail-warn-line"></div>').text('⚠ ' + wn.text));
			});
			$panel.append($w);
		}

		var $tbl = $('<table></table>');
		function makeRowFn($t) {
			return function (key, val, cls) {
				if (val === undefined || val === null || val === '') return;
				var $td = $('<td></td>').text(String(val));
				if (cls) $td.addClass(cls);
				$t.append($('<tr></tr>').append($('<td class="pg-plan-detail-key"></td>').text(key)).append($td));
			};
		}
		var row = makeRowFn($tbl);

		row('Operator',       node.op + (p.nodeId ? ' [Node ' + p.nodeId + ']' : ''));
		if (p.parentRelationship) row('Role', p.parentRelationship + (p.subplanName ? ' (' + p.subplanName + ')' : ''));
		if (p.joinType)       row('Join Type', p.joinType + (p.innerUnique ? ' (Inner Unique)' : ''));
		row('Relation',       p.objName);
		row('Alias',          p.alias && p.alias !== p.relationName ? p.alias : undefined);
		row('Index',          p.indexName);
		row('CTE',            p.cteName);

		if (node.isStatement) {
			var pi = node._planInfo || {};
			row('Execution Time', fmtDuration(pi.executionTimeMs));
			row('Planning Time',  fmtDuration(pi.planningTimeMs));
			row('Total Cost',     fmtCost(pi.totalCost));
			row('Nodes',          fmtNum(pi.nodeCount));
			if (pi.triggers && pi.triggers.length) row('Triggers', pi.triggers.length + ' (' + fmtDuration(pi.triggersTotalMs) + ')');
			if (pi.jitTotalMs !== undefined) row('JIT Total', fmtDuration(pi.jitTotalMs));
			if (pi.settings && Object.keys(pi.settings).length) row('Custom Settings', Object.keys(pi.settings).length + ' non-default');
		} else {
			if (m.exclusiveTimeMs !== undefined) {
				row('Exclusive Time', fmtDuration(m.exclusiveTimeMs) + (m.exclusiveTimePct !== undefined ? ' (' + fmtPercent(m.exclusiveTimePct) + ')' : ''));
			}
			if (m.inclusiveTimeMs !== undefined) row('Inclusive Time', fmtDuration(m.inclusiveTimeMs));
			if (m.loops !== undefined && m.loops > 1) row('Loops', fmtNum(m.loops));
			row('Est Rows', fmtNum(m.estRowsTotal !== undefined ? m.estRowsTotal : m.estRows) + (m.loops > 1 && m.estRows !== undefined ? ' (' + fmtNum(m.estRows) + '/loop)' : ''));
			if (m.actRowsTotal !== undefined) {
				row('Act Rows', fmtNum(m.actRowsTotal) + (m.loops > 1 && m.actRows !== undefined ? ' (' + fmtNum(m.actRows) + '/loop)' : ''));
			}
			var diff = fmtEstActDiff(m);
			if (diff && !node._neverExecuted) row('Estimation', diff, warn ? 'pg-plan-detail-pct-warn' : '');
			row('Row Width',      m.planWidth !== undefined ? fmtNum(m.planWidth) + ' B' : undefined);
			row('Exclusive Cost', m.exclusiveCost !== undefined ? fmtCost(m.exclusiveCost) + (m.exclusiveCostPct !== undefined ? ' (' + fmtPercent(m.exclusiveCostPct) + ')' : '') : undefined);
			row('Total Cost',     m.totalCost !== undefined ? fmtCost(m.startupCost) + ' .. ' + fmtCost(m.totalCost) : undefined);

			if (m.rowsRemovedByFilter)       row('Removed (Filter)', fmtNum(m.rowsRemovedByFilter));
			if (m.rowsRemovedByJoinFilter)   row('Removed (Join)',   fmtNum(m.rowsRemovedByJoinFilter));
			if (m.rowsRemovedByIndexRecheck) row('Removed (Recheck)',fmtNum(m.rowsRemovedByIndexRecheck));
			if (m.heapFetches !== undefined) row('Heap Fetches',     fmtNum(m.heapFetches));
			if (p.sortMethod)                row('Sort',             p.sortMethod + ' (' + (p.sortSpaceType || '') + (m.sortSpaceUsedKb ? ' ' + fmtKb(m.sortSpaceUsedKb) : '') + ')');
			if (m.hashBatches !== undefined) row('Hash',             'Buckets ' + fmtNum(m.hashBuckets) + ', Batches ' + fmtNum(m.hashBatches) + (m.peakMemoryKb ? ', Peak ' + fmtKb(m.peakMemoryKb) : ''));
			if (m.workersPlanned !== undefined) row('Workers',       'Planned ' + m.workersPlanned + (m.workersLaunched !== undefined ? ', Launched ' + m.workersLaunched : ''));

			// Buffers
			if (m.sharedHit)    row('Shared Hit',     fmtBlocks(m.sharedHit) + (m.exSharedHit !== undefined && m.exSharedHit !== m.sharedHit ? ' (self ' + fmtNum(m.exSharedHit) + ')' : ''));
			if (m.sharedRead)   row('Shared Read',    fmtBlocks(m.sharedRead) + (m.exSharedRead !== undefined && m.exSharedRead !== m.sharedRead ? ' (self ' + fmtNum(m.exSharedRead) + ')' : ''));
			if (m.cacheHitPct !== undefined) row('Cache Hit %', fmtPercent(m.cacheHitPct));
			if (m.tempRead || m.tempWritten) row('Temp I/O', 'Read ' + (fmtBlocks(m.tempRead) || '0') + ', Write ' + (fmtBlocks(m.tempWritten) || '0'));
			if (m.ioReadMs || m.ioWriteMs) row('I/O Timing', 'Read ' + fmtDuration(m.ioReadMs || 0) + ', Write ' + fmtDuration(m.ioWriteMs || 0));
		}

		// Right-hand live DDL Storage Table Info column (identical to SQL Server / ASE)
		if (p.objName && (node._tableInfo || node._tableInfoPending)) {
			var $right = $('<div class="pg-plan-detail-right"></div>');
			var $rtbl = $('<table></table>');
			var rrow = makeRowFn($rtbl);
			var info = node._tableInfo;
			if (node._tableInfoPending) {
				rrow('Table Info', '⏳ Loading…');
			} else if (!info || info.found === false) {
				rrow('Table Info', 'not found in DDL Storage');
			} else {
				rrow('DDL Sample',  (info.sampleTime || '').replace(/\.\d+$/, ''));
				rrow('Table Rows',  fmtNum(info.rowTotal));
				rrow('Total Size',  info.totalMb !== undefined ? fmtNum(info.totalMb) + ' MB' : undefined);
				rrow('Data Size',   info.dataMb  !== undefined ? fmtNum(info.dataMb)  + ' MB' : undefined);
				rrow('Index Size',  info.indexMb !== undefined ? fmtNum(info.indexMb) + ' MB' : undefined);
				if (info.toastMb > 0) rrow('TOAST', fmtNum(info.toastMb) + ' MB');
				rrow('Index Count', info.indexCount);
				if (info.autovacuumVerdict) rrow('Autovacuum', info.autovacuumVerdict);
			}
			$right.append($rtbl);

			if (info && info.indexes && info.indexes.length) {
				$right.append($('<div class="pg-plan-detail-idx-hdr"></div>').text('Indexes (' + info.indexes.length + '):'));
				var $idxTbl = $('<table class="pg-plan-idx-tbl"></table>');
				var idxRow = makeRowFn($idxTbl);
				var used = p.indexName;
				info.indexes.forEach(function (idx) {
					var cols = (idx.keys && idx.keys.length) ? idx.keys.join(', ') : '-';
					if (idx.includeCols && idx.includeCols.length) cols += ' INCLUDE (' + idx.includeCols.join(', ') + ')';
					var isUsed = used && idx.indexName && used.toLowerCase() === idx.indexName.toLowerCase();
					idxRow((isUsed ? '▶ ' : '') + (idx.indexName || '(idx)'),
						(idx.sizeMb !== undefined ? fmtNum(idx.sizeMb) + ' MB ' : '') + '(' + cols + ')');
				});
				$right.append($idxTbl);
			}

			$panel.append($('<div class="pg-plan-detail-grid"></div>')
				.append($('<div class="pg-plan-detail-left"></div>').append($tbl))
				.append($right));
		} else {
			$panel.append($tbl);
		}

		// Full-width predicate/key expressions below the grid
		var exprs = [
			['Index Cond',      p.indexCond],
			['Hash Cond',       p.hashCond],
			['Merge Cond',      p.mergeCond],
			['Recheck Cond',    p.recheckCond],
			['Filter',          p.filter],
			['Join Filter',     p.joinFilter],
			['One-Time Filter', p.oneTimeFilter],
			['Sort Key',        p.sortKey ? p.sortKey.join(', ') : undefined],
			['Group Key',       p.groupKey ? p.groupKey.join(', ') : undefined]
		];
		exprs.forEach(function (kv) {
			if (!kv[1]) return;
			$panel.append($('<div class="pg-plan-detail-idx-hdr"></div>').text(kv[0] + ':'));
			$panel.append($('<div class="pg-plan-detail-wrap"></div>').text(kv[1]));
		});

		if (m.workers && m.workers.length) {
			$panel.append($('<div class="pg-plan-detail-idx-hdr"></div>').text('Parallel Workers (' + m.workers.length + '):'));
			$panel.append(buildWorkerRows(m.workers, 6));
		}

		$panel.append($('<div class="pg-plan-detail-hint"></div>')
			.text('Click the box to pin this and inspect all properties in the Properties pane.'));
		return $panel;
	}

	function renderPropertiesInto(container, node) {
		var $c = $(container);
		$c.empty();
		if (!node) {
			$c.append($('<div class="pg-plan-prop-empty"></div>')
				.text('Click an operator in the plan to see all of its properties here.'));
			return;
		}

		var m = node.metrics || {}, p = node.props || {};
		$c.append($('<div class="pg-plan-prop-title"></div>').text(node.op));
		var sub = subtitleFor(node);
		if (sub) $c.append($('<div class="pg-plan-prop-subtitle"></div>').text(sub));
		var desc = operatorDescriptionFor(node);
		if (desc) $c.append($('<div class="pg-plan-prop-desc"></div>').text(desc));

		if (node.warnings && node.warnings.length) {
			var $w = propSection($c, 'Warnings');
			node.warnings.forEach(function (wn) {
				$w.append($('<div class="pg-plan-prop-warn"></div>').text('⚠ ' + wn.text));
			});
		}

		if (node.isStatement) {
			var pi = node._planInfo || {};
			propSectionIfAny($c, 'Execution Summary', function ($s) {
				propRow($s, 'Query Identifier', pi.queryId);
				propRow($s, 'Plan Format',      pi.format === 'text' ? 'EXPLAIN (Text)' : 'EXPLAIN (JSON)');
				propRow($s, 'Execution Time',   fmtDuration(pi.executionTimeMs));
				propRow($s, 'Planning Time',    fmtDuration(pi.planningTimeMs));
				propRow($s, 'Total Cost',       fmtCost(pi.totalCost));
				propRow($s, 'Total Operators',  fmtNum(pi.nodeCount));
				propRow($s, 'Query Parameters', p.queryParameters);
			});
			if (pi.planning) {
				propSectionIfAny($c, 'Planning Buffers', function ($s) {
					Object.keys(pi.planning).forEach(function (k) {
						var v = pi.planning[k];
						if (v) propRow($s, k, /Blocks/i.test(k) ? fmtBlocks(v) : (/Time/i.test(k) ? fmtDuration(v) : String(v)));
					});
				});
			}
			if (pi.triggers && pi.triggers.length) {
				propSectionIfAny($c, 'Triggers (' + pi.triggers.length + ')', function ($s) {
					pi.triggers.forEach(function (tr) {
						var name = (tr['Trigger Name'] || 'Trigger') + (tr['Relation'] ? ' on ' + tr['Relation'] : '');
						propRow($s, name, fmtDuration(num(tr['Time'])) + ' (' + fmtNum(num(tr['Calls'])) + ' calls)');
					});
				});
			}
			if (pi.jit) {
				propSectionIfAny($c, 'JIT Compilation', function ($s) {
					propRow($s, 'Functions', fmtNum(pi.jit.Functions));
					if (pi.jit.Options) {
						Object.keys(pi.jit.Options).forEach(function (k) { propRow($s, 'Option: ' + k, String(pi.jit.Options[k])); });
					}
					if (pi.jit.Timing) {
						Object.keys(pi.jit.Timing).forEach(function (k) { propRow($s, 'Time: ' + k, fmtDuration(num(pi.jit.Timing[k]))); });
					}
				});
			}
			if (pi.settings && Object.keys(pi.settings).length) {
				propSectionIfAny($c, 'Non-Default Settings (' + Object.keys(pi.settings).length + ')', function ($s) {
					Object.keys(pi.settings).forEach(function (k) { propRow($s, k, pi.settings[k]); });
				});
			}
		} else {
			propSectionIfAny($c, 'Operator', function ($s) {
				propRow($s, 'Node ID',      p.nodeId);
				propRow($s, 'Node Type',    p.nodeType);
				propRow($s, 'Operation',    p.operation);
				propRow($s, 'Strategy',     p.strategy);
				propRow($s, 'Partial Mode', p.partialMode);
				propRow($s, 'Join Type',    p.joinType);
				propRow($s, 'Inner Unique', p.innerUnique !== undefined ? String(p.innerUnique) : undefined);
				propRow($s, 'Role',         p.parentRelationship);
				propRow($s, 'Subplan Name', p.subplanName);
				propRow($s, 'Schema',       p.schema);
				propRow($s, 'Relation',     p.relationName);
				propRow($s, 'Alias',        p.alias);
				propRow($s, 'Index',        p.indexName);
				propRow($s, 'Scan Dir',     p.scanDirection);
				propRow($s, 'CTE Name',     p.cteName);
				propRow($s, 'Parallel',     p.parallelAware ? 'True' : undefined);
				propRow($s, 'Async',        p.asyncCapable ? 'True' : undefined);
			});

			propSectionIfAny($c, 'Timing & Cost', function ($s) {
				if (m.exclusiveTimeMs !== undefined) {
					propRow($s, 'Exclusive Time', fmtDuration(m.exclusiveTimeMs) + (m.exclusiveTimePct !== undefined ? ' (' + fmtPercent(m.exclusiveTimePct) + ')' : ''));
				}
				propRow($s, 'Inclusive Time', fmtDuration(m.inclusiveTimeMs));
				propRow($s, 'Actual Startup', fmtDuration(m.actStartupMs));
				propRow($s, 'Actual Total',   fmtDuration(m.actTotalMs));
				propRow($s, 'Actual Loops',   fmtNum(m.loops));
				propRow($s, 'Exclusive Cost', m.exclusiveCost !== undefined ? fmtCost(m.exclusiveCost) + (m.exclusiveCostPct !== undefined ? ' (' + fmtPercent(m.exclusiveCostPct) + ')' : '') : undefined);
				propRow($s, 'Startup Cost',   fmtCost(m.startupCost));
				propRow($s, 'Total Cost',     fmtCost(m.totalCost));
			});

			propSectionIfAny($c, 'Rows & Estimation', function ($s) {
				propRow($s, 'Plan Rows (per loop)', fmtNum(m.estRows));
				if (m.loops > 1) propRow($s, 'Plan Rows (total)', fmtNum(m.estRowsTotal));
				if (m.actRows !== undefined) propRow($s, 'Actual Rows (per loop)', fmtNum(m.actRows));
				if (m.actRowsTotal !== undefined && m.loops > 1) propRow($s, 'Actual Rows (total)', fmtNum(m.actRowsTotal));
				var diff = fmtEstActDiff(m);
				if (diff && !node._neverExecuted) propRow($s, 'Estimation Diff', diff);
				propRow($s, 'Plan Width',            m.planWidth !== undefined ? fmtNum(m.planWidth) + ' bytes' : undefined);
				propRow($s, 'Removed by Filter',     fmtNum(m.rowsRemovedByFilter));
				propRow($s, 'Removed by Join Filter',fmtNum(m.rowsRemovedByJoinFilter));
				propRow($s, 'Removed by Recheck',    fmtNum(m.rowsRemovedByIndexRecheck));
				propRow($s, 'Removed by Conflict',   fmtNum(m.rowsRemovedByConflict));
				propRow($s, 'Subplans Removed',      fmtNum(m.subplansRemoved));
			});

			propSectionIfAny($c, 'Buffers, I/O & WAL', function ($s) {
				propRow($s, 'Shared Hit',      fmtBlocks(m.sharedHit));
				propRow($s, 'Shared Hit (self)', m.exSharedHit !== undefined && m.exSharedHit !== m.sharedHit ? fmtBlocks(m.exSharedHit) : undefined);
				propRow($s, 'Shared Read',     fmtBlocks(m.sharedRead));
				propRow($s, 'Shared Read (self)', m.exSharedRead !== undefined && m.exSharedRead !== m.sharedRead ? fmtBlocks(m.exSharedRead) : undefined);
				propRow($s, 'Shared Dirtied',  fmtBlocks(m.sharedDirtied));
				propRow($s, 'Shared Written',  fmtBlocks(m.sharedWritten));
				propRow($s, 'Cache Hit Ratio', fmtPercent(m.cacheHitPct));
				propRow($s, 'Local Hit',       fmtBlocks(m.localHit));
				propRow($s, 'Local Read',      fmtBlocks(m.localRead));
				propRow($s, 'Local Dirtied',   fmtBlocks(m.localDirtied));
				propRow($s, 'Local Written',   fmtBlocks(m.localWritten));
				propRow($s, 'Temp Read',       fmtBlocks(m.tempRead));
				propRow($s, 'Temp Written',    fmtBlocks(m.tempWritten));
				propRow($s, 'I/O Read Time',   fmtDuration(m.ioReadMs));
				propRow($s, 'I/O Write Time',  fmtDuration(m.ioWriteMs));
				propRow($s, 'Temp I/O Read',   fmtDuration(m.tempIoReadMs));
				propRow($s, 'Temp I/O Write',  fmtDuration(m.tempIoWriteMs));
				propRow($s, 'WAL Records',     fmtNum(m.walRecords));
				propRow($s, 'WAL FPI',         fmtNum(m.walFpi));
				propRow($s, 'WAL Bytes',       fmtBytes(m.walBytes));
			});

			propSectionIfAny($c, 'Memory, Sort, Hash & Heap', function ($s) {
				propRow($s, 'Sort Method',     p.sortMethod);
				propRow($s, 'Sort Space Type', p.sortSpaceType);
				propRow($s, 'Sort Space Used', fmtKb(m.sortSpaceUsedKb));
				propRow($s, 'Hash Buckets',    fmtNum(m.hashBuckets));
				propRow($s, 'Orig Buckets',    m.origHashBuckets !== m.hashBuckets ? fmtNum(m.origHashBuckets) : undefined);
				propRow($s, 'Hash Batches',    fmtNum(m.hashBatches));
				propRow($s, 'Orig Batches',    m.origHashBatches !== m.hashBatches ? fmtNum(m.origHashBatches) : undefined);
				propRow($s, 'Peak Memory',     fmtKb(m.peakMemoryKb));
				propRow($s, 'Disk Usage',      fmtKb(m.diskUsageKb));
				propRow($s, 'Heap Fetches',    fmtNum(m.heapFetches));
				propRow($s, 'Exact Heap Blks', fmtNum(m.exactHeapBlocks));
				propRow($s, 'Lossy Heap Blks', fmtNum(m.lossyHeapBlocks));
				propRow($s, 'Cache Key',       p.cacheKey);
				propRow($s, 'Cache Mode',      p.cacheMode);
				propRow($s, 'Cache Hits',      fmtNum(m.cacheHits));
				propRow($s, 'Cache Misses',    fmtNum(m.cacheMisses));
				propRow($s, 'Cache Evictions', fmtNum(m.cacheEvictions));
				propRow($s, 'Cache Overflows', fmtNum(m.cacheOverflows));
			});

			var predEntries = [
				['Index Cond',      p.indexCond],
				['Hash Cond',       p.hashCond],
				['Merge Cond',      p.mergeCond],
				['Recheck Cond',    p.recheckCond],
				['Filter',          p.filter],
				['Join Filter',     p.joinFilter],
				['One-Time Filter', p.oneTimeFilter],
				['TID Cond',        p.tidCond],
				['Sort Key',        p.sortKey ? p.sortKey.join(', ') : undefined],
				['Presorted Key',   p.presortedKey ? p.presortedKey.join(', ') : undefined],
				['Group Key',       p.groupKey ? p.groupKey.join(', ') : undefined],
				['Remote SQL',      p.remoteSql]
			];
			predEntries.forEach(function (kv) {
				if (!kv[1]) return;
				var $sec = propSection($c, kv[0]);
				$sec.append($('<div class="pg-plan-prop-row" style="font-family:monospace;font-size:10.5px;"></div>').text(kv[1]));
			});

			if (p.output && p.output.length) {
				var $outSec = propSection($c, 'Output (' + p.output.length + ')');
				p.output.forEach(function (col) {
					$outSec.append($('<div class="pg-plan-prop-row" style="font-family:monospace;font-size:10.5px;"></div>').text(col));
				});
			}

			if (m.workersPlanned !== undefined || (m.workers && m.workers.length)) {
				var $par = propSection($c, 'Parallel Workers');
				propRow($par, 'Workers Planned',  fmtNum(m.workersPlanned));
				propRow($par, 'Workers Launched', fmtNum(m.workersLaunched));
				if (m.workers && m.workers.length) $par.append(buildWorkerRows(m.workers, 0));
			}

			if (node._tableInfo && node._tableInfo.found) {
				var ti = node._tableInfo;
				propSectionIfAny($c, 'DDL Storage (Live Table Info)', function ($s) {
					propRow($s, 'Table',      ti.tableName);
					propRow($s, 'Rows',       fmtNum(ti.rowTotal));
					propRow($s, 'Total MB',   ti.totalMb !== undefined ? fmtNum(ti.totalMb) + ' MB' : undefined);
					propRow($s, 'Data MB',    ti.dataMb  !== undefined ? fmtNum(ti.dataMb)  + ' MB' : undefined);
					propRow($s, 'Index MB',   ti.indexMb !== undefined ? fmtNum(ti.indexMb) + ' MB' : undefined);
					propRow($s, 'TOAST MB',   ti.toastMb > 0 ? fmtNum(ti.toastMb) + ' MB' : undefined);
					propRow($s, 'Autovacuum', ti.autovacuumVerdict);
				});
			}
		}

		// Collapsible raw JSON properties so nothing is ever lost
		if (node._rawJson) {
			var $rawSec = propSection($c, 'All Plan Properties');
			var $det = $('<details class="pg-plan-prop-xml"></details>');
			$det.append($('<summary></summary>').text('Raw node fields'));
			var $body = $('<div class="pg-plan-prop-xml-body"></div>');
			renderJsonTree($body, node._rawJson, 0);
			$det.append($body);
			$rawSec.append($det);
		}
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Connector sizing, tooltips & SVG elbow drawing (mirrors SqlServerShowplan)
	// ─────────────────────────────────────────────────────────────────────────

	function connectorRows(node) {
		if (!node || !node.metrics) return undefined;
		return node.metrics.actRowsTotal !== undefined ? node.metrics.actRowsTotal : node.metrics.estRows;
	}

	function rowsToThickness(rows) {
		var r = (rows !== undefined && rows > 0) ? rows : 1;
		return Math.max(2, Math.min(Math.floor(Math.log(r)), 12));
	}

	function connectorTooltip(childNode, parentNode) {
		if (!childNode) return undefined;
		var m = childNode.metrics || {}, p = childNode.props || {};
		var lines = [];
		var from = childNode.op + (p.objName ? ' (' + p.objName + ')' : p.cteName ? ' (CTE ' + p.cteName + ')' : '');
		lines.push(from + '  \u2192  ' + (parentNode ? parentNode.op : ''));
		if (p.parentRelationship) lines.push('Role: ' + p.parentRelationship + (p.subplanName ? ' (' + p.subplanName + ')' : ''));
		lines.push('');
		if (m.actRowsTotal !== undefined) lines.push('Actual rows:      ' + fmtNum(m.actRowsTotal));
		if (m.estRowsTotal !== undefined) lines.push('Estimated rows:   ' + fmtNum(m.estRowsTotal));
		else if (m.estRows !== undefined) lines.push('Estimated rows:   ' + fmtNum(m.estRows));
		if (m.loops !== undefined && m.loops > 1) lines.push('Loops:            ' + fmtNum(m.loops));
		if (m.planWidth !== undefined) {
			lines.push('Row width:        ' + fmtNum(m.planWidth) + ' B');
			var rows = connectorRows(childNode);
			if (rows !== undefined) lines.push('Est data size:    ' + fmtBytes(rows * m.planWidth));
		}
		return lines.join('\n');
	}

	var _arrowMarkerSeq = 0;
	function drawConnectorLines(treeEl, horizontal) {
		var previousSvg = treeEl.querySelector(':scope > svg.pg-plan-connector-svg');
		if (previousSvg) previousSvg.remove();

		var svgNS = 'http://www.w3.org/2000/svg';
		var containerRect = treeEl.getBoundingClientRect();
		var svg = document.createElementNS(svgNS, 'svg');
		svg.setAttribute('class', 'pg-plan-connector-svg');
		svg.setAttribute('width', treeEl.scrollWidth);
		svg.setAttribute('height', treeEl.scrollHeight);

		var markerSeq = ++_arrowMarkerSeq;
		var defs = document.createElementNS(svgNS, 'defs');
		svg.appendChild(defs);
		var markersByThickness = {};

		function markerFor(thickness) {
			if (markersByThickness[thickness]) return markersByThickness[thickness];
			var id = 'pg-plan-arrow-' + markerSeq + '-' + thickness;
			var w = Math.round(6 + thickness * 0.9);
			var h = Math.round(4 + thickness * 0.9);
			var marker = document.createElementNS(svgNS, 'marker');
			marker.setAttribute('id', id);
			marker.setAttribute('markerWidth',  String(w));
			marker.setAttribute('markerHeight', String(h));
			marker.setAttribute('markerUnits', 'userSpaceOnUse');
			marker.setAttribute('refX', String(w));
			marker.setAttribute('refY', String(h / 2));
			marker.setAttribute('orient', 'auto');
			var arrowHead = document.createElementNS(svgNS, 'path');
			arrowHead.setAttribute('d', 'M0,0 L' + w + ',' + (h / 2) + ' L0,' + h + ' Z');
			arrowHead.style.fill = 'var(--sp-edge)';
			marker.appendChild(arrowHead);
			defs.appendChild(marker);
			markersByThickness[thickness] = id;
			return id;
		}

		var allBoxRects = Array.prototype.map.call(treeEl.querySelectorAll('.pg-plan-box'), function (b) {
			var r = b.getBoundingClientRect();
			return { left: r.left - containerRect.left, right: r.right - containerRect.left,
			         top: r.top - containerRect.top, bottom: r.bottom - containerRect.top };
		});

		function segCrossesRect(x1, y1, x2, y2, rect) {
			var steps = 20;
			for (var i = 0; i <= steps; i++) {
				var t = i / steps;
				var x = x1 + (x2 - x1) * t, y = y1 + (y2 - y1) * t;
				if (x > rect.left + 1 && x < rect.right - 1 && y > rect.top + 1 && y < rect.bottom - 1) return true;
			}
			return false;
		}

		function elbowCrossesOtherBox(pts) {
			var x1 = pts[0][0], y1 = pts[0][1], x2 = pts[pts.length - 1][0], y2 = pts[pts.length - 1][1];
			for (var i = 0; i < allBoxRects.length; i++) {
				var rect = allBoxRects[i];
				var nearOwnEnd =
					(Math.abs(rect.right - x1) < 3 || Math.abs(rect.left - x1) < 3) && y1 > rect.top - 3 && y1 < rect.bottom + 3 ||
					(Math.abs(rect.right - x2) < 3 || Math.abs(rect.left - x2) < 3) && y2 > rect.top - 3 && y2 < rect.bottom + 3;
				if (nearOwnEnd) continue;
				for (var s = 0; s < pts.length - 1; s++) {
					if (segCrossesRect(pts[s][0], pts[s][1], pts[s + 1][0], pts[s + 1][1], rect)) return true;
				}
			}
			return false;
		}

		treeEl.querySelectorAll('li').forEach(function (li) {
			var ul = li.parentElement;
			var parentLi = ul && ul.parentElement && ul.parentElement.tagName === 'LI' ? ul.parentElement : null;
			if (!parentLi) return;
			var box = li.querySelector(':scope > .pg-plan-box-cell > .pg-plan-box');
			var parentBox = parentLi.querySelector(':scope > .pg-plan-box-cell > .pg-plan-box');
			if (!box || !parentBox) return;

			var r = box.getBoundingClientRect();
			var pr = parentBox.getBoundingClientRect();

			var siblings = ul ? Array.prototype.slice.call(ul.children) : [li];
			var siblingIndex = siblings.indexOf(li);
			var siblingCount = siblings.length;
			var spread = (siblingIndex + 1) / (siblingCount + 1);
			var baseBendFraction = 0.15 + 0.2 * spread;
			var bendCandidates = [0, -0.07, 0.1, -0.14, 0.2, 0.35, 0.5, 0.65];

			var x1, y1, x2, y2, d;
			if (horizontal) {
				x1 = r.left - containerRect.left; y1 = (r.top + r.bottom) / 2 - containerRect.top;
				x2 = pr.right - containerRect.left; y2 = pr.top + pr.height * spread - containerRect.top;
				var midX = x1 + (x2 - x1) * baseBendFraction;
				for (var bi = 0; bi < bendCandidates.length; bi++) {
					var cf = Math.min(0.85, Math.max(0.06, baseBendFraction + bendCandidates[bi]));
					var cx = x1 + (x2 - x1) * cf;
					if (!elbowCrossesOtherBox([[x1, y1], [cx, y1], [cx, y2], [x2, y2]])) { midX = cx; break; }
				}
				d = 'M' + x1 + ',' + y1 + ' L' + midX + ',' + y1 + ' L' + midX + ',' + y2 + ' L' + x2 + ',' + y2;
			} else {
				x1 = (r.left + r.right) / 2 - containerRect.left; y1 = r.top - containerRect.top;
				x2 = pr.left + pr.width * spread - containerRect.left; y2 = pr.bottom - containerRect.top;
				var midY = y1 + (y2 - y1) * baseBendFraction;
				for (var bj = 0; bj < bendCandidates.length; bj++) {
					var cfv = Math.min(0.85, Math.max(0.06, baseBendFraction + bendCandidates[bj]));
					var cy = y1 + (y2 - y1) * cfv;
					if (!elbowCrossesOtherBox([[x1, y1], [x1, cy], [x2, cy], [x2, y2]])) { midY = cy; break; }
				}
				d = 'M' + x1 + ',' + y1 + ' L' + x1 + ',' + midY + ' L' + x2 + ',' + midY + ' L' + x2 + ',' + y2;
			}

			var childNode = box.__pgPlanNode;
			var thickness = rowsToThickness(connectorRows(childNode));
			var deadEnd = !!(childNode && childNode._neverExecuted);
			var isSubplan = !!(childNode && childNode.props && (childNode.props.parentRelationship === 'InitPlan' || childNode.props.parentRelationship === 'SubPlan'));

			var path = document.createElementNS(svgNS, 'path');
			path.setAttribute('d', d);
			path.setAttribute('fill', 'none');
			path.style.stroke = deadEnd ? 'var(--sp-edge-dead)' : 'var(--sp-edge)';
			path.setAttribute('stroke-width', String(thickness));
			if (deadEnd || isSubplan) path.setAttribute('stroke-dasharray', '5,3');
			path.setAttribute('stroke-linejoin', 'round');
			path.setAttribute('stroke-linecap', 'butt');
			path.setAttribute('marker-end', 'url(#' + markerFor(thickness) + ')');
			svg.appendChild(path);

			var tip = connectorTooltip(childNode, parentBox.__pgPlanNode);
			if (tip) {
				var hit = document.createElementNS(svgNS, 'path');
				hit.setAttribute('d', d);
				hit.setAttribute('fill', 'none');
				hit.setAttribute('stroke', 'transparent');
				hit.setAttribute('stroke-width', String(Math.max(thickness, 12)));
				hit.setAttribute('class', 'pg-plan-connector-hit');
				var title = document.createElementNS(svgNS, 'title');
				title.textContent = tip;
				hit.appendChild(title);
				svg.appendChild(hit);
			}
		});

		treeEl.insertBefore(svg, treeEl.firstChild);
	}

	function drawParallelStacks(treeEl) {
		var previous = treeEl.querySelector(':scope > div.pg-plan-parallel-overlay');
		if (previous) previous.remove();

		var boxes = Array.prototype.filter.call(treeEl.querySelectorAll('.pg-plan-box'), function (b) {
			var n = b.__pgPlanNode;
			return n && n.metrics && n.metrics.parWorkers > 0;
		});
		if (!boxes.length) return;

		var overlay = document.createElement('div');
		overlay.className = 'pg-plan-parallel-overlay';
		var containerRect = treeEl.getBoundingClientRect();

		boxes.forEach(function (box) {
			var r = box.getBoundingClientRect();
			var sheet = document.createElement('div');
			sheet.className = 'pg-plan-parallel-sheet';
			sheet.style.left   = (r.left - containerRect.left + 6) + 'px';
			sheet.style.top    = (r.top  - containerRect.top  + 6) + 'px';
			sheet.style.width  = r.width  + 'px';
			sheet.style.height = r.height + 'px';
			overlay.appendChild(sheet);
		});

		treeEl.insertBefore(overlay, treeEl.firstChild);
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Highlight metric bar (PEV2-inspired: Duration / Cost / Rows / Buffers / Estimation)
	// ─────────────────────────────────────────────────────────────────────────

	function computeHighlightFraction(node, mode, planInfo) {
		if (!node || node.isStatement || node._neverExecuted) return { pct: 0, lvl: 0, tip: '' };
		var m = node.metrics || {};
		var pct = 0, tip = '';
		if (mode === 'duration') {
			pct = m.exclusiveTimePct || 0;
			if (m.exclusiveTimeMs !== undefined) tip = 'Duration: ' + fmtDuration(m.exclusiveTimeMs) + ' (' + fmtPercent(pct) + ')';
		} else if (mode === 'cost') {
			pct = m.exclusiveCostPct || 0;
			if (m.exclusiveCost !== undefined) tip = 'Exclusive cost: ' + fmtCost(m.exclusiveCost) + ' (' + fmtPercent(pct) + ')';
		} else if (mode === 'rows') {
			var r = m.actRowsTotal !== undefined ? m.actRowsTotal : (m.estRows || 0);
			pct = planInfo.maxRows > 0 ? Math.min(100, (r / planInfo.maxRows) * 100) : 0;
			tip = 'Rows: ' + fmtNum(r) + (planInfo.maxRows > 0 ? ' (' + fmtPercent(pct) + ' of max)' : '');
		} else if (mode === 'buffers') {
			pct = planInfo.maxExBlocks > 0 ? Math.min(100, ((m.exTotalBlocks || 0) / planInfo.maxExBlocks) * 100) : 0;
			if (m.exTotalBlocks > 0) tip = 'Exclusive buffers: ' + fmtBlocks(m.exTotalBlocks);
		} else if (mode === 'estimation') {
			var f = estActFactor(m);
			if (!f || !isFinite(f.factor)) pct = (f && f.factor === Infinity && Math.max(m.estRowsTotal || 0, m.actRowsTotal || 0) >= 100) ? 100 : 0;
			else if (f.factor < 2) pct = 0;
			else pct = Math.min(100, Math.log10(f.factor) * 33.3); // 10x -> 33%, 100x -> 67%, 1000x -> 100%
			var d = fmtEstActDiff(m);
			if (d) tip = 'Row estimation: ' + d;
		}
		var lvl = pct >= 50 ? 4 : pct >= 25 ? 3 : pct >= 10 ? 2 : pct > 0.5 ? 1 : 0;
		return { pct: Math.max(0, Math.min(100, pct)), lvl: lvl, tip: tip };
	}

	function applyHighlightMode($wrap, $bar, mode, planInfo) {
		var $btnScope = $bar && $bar.length ? $bar : $wrap;
		$btnScope.find('.pg-plan-hl-btn').each(function () {
			var isAct = $(this).attr('data-hl') === mode;
			$(this).toggleClass('active', isAct).attr('aria-pressed', isAct ? 'true' : 'false');
		});
		$wrap.find('.pg-plan-box').each(function () {
			var node = this.__pgPlanNode;
			var fill = this.querySelector('.pg-plan-hl-fill');
			if (!fill || !node) return;
			var h = computeHighlightFraction(node, mode, planInfo);
			fill.style.width = h.pct.toFixed(1) + '%';
			fill.className = 'pg-plan-hl-fill' + (h.lvl ? ' pg-plan-hl-lvl-' + h.lvl : '');
			if (fill.parentNode) fill.parentNode.title = h.tip || '';
		});
	}

	function jumpToNodeInWrap($wrap, nodeId) {
		var box = $wrap[0] && $wrap[0].querySelector('.pg-plan-box[data-nodeid="' + nodeId + '"]');
		if (!box) return;
		box.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'center' });
		if (box.__pgPlanNode) selectNode($(box), box.__pgPlanNode);
		box.classList.remove('pg-plan-flash');
		void box.offsetWidth;
		box.classList.add('pg-plan-flash');
	}

	function shortNodeTag(node) {
		var p = node.props || {};
		return node.label + (p.objName ? ' (' + p.objName.replace(/^public\./, '') + ')' : '');
	}

	function collectHotspots(stmtRoot, planInfo) {
		var slow = [], costly = [], badEst = [], spills = [], filters = [], highIo = [], rows = [];
		DbxShowplanGraph.walkPlanNodes(stmtRoot, function (n) {
			if (n.isStatement || n._neverExecuted) return;
			var m = n.metrics || {}, p = n.props || {};
			if (planInfo.hasActuals && m.exclusiveTimePct >= 10) {
				var tLvl = m.exclusiveTimePct >= 50 ? 3 : m.exclusiveTimePct >= 25 ? 2 : 1;
				slow.push({ node: n, score: m.exclusiveTimePct, markerLevel: tLvl,
					markerTip: 'Slow: ' + fmtDuration(m.exclusiveTimeMs) + ' (' + fmtPercent(m.exclusiveTimePct) + ' of execution time)',
					text: shortNodeTag(n) + ' · ' + fmtDuration(m.exclusiveTimeMs) + ' (' + fmtPercent(m.exclusiveTimePct) + ')' });
			}
			if (m.exclusiveCostPct >= 20) {
				var cLvl = m.exclusiveCostPct >= 60 ? 3 : m.exclusiveCostPct >= 40 ? 2 : 1;
				costly.push({ node: n, score: m.exclusiveCostPct, markerLevel: cLvl,
					markerTip: 'High cost: ' + fmtCost(m.exclusiveCost) + ' (' + fmtPercent(m.exclusiveCostPct) + ' of total cost)',
					text: shortNodeTag(n) + ' · ' + fmtPercent(m.exclusiveCostPct) });
			}
			if (planInfo.hasActuals && isEstActWarn(m)) {
				var ef = estActFactor(m);
				var sc = ef ? (isFinite(ef.factor) ? ef.factor : 1e9) : 10;
				var eLvl = sc >= 1000 ? 3 : sc >= 100 ? 2 : 1;
				var ediff = fmtEstActDiff(m) || 'mismatch';
				badEst.push({ node: n, score: sc, markerLevel: eLvl,
					markerTip: 'Bad row estimate: ' + ediff + ' (est ' + fmtNum(m.estRowsTotal) + ', act ' + fmtNum(m.actRowsTotal) + ')',
					text: shortNodeTag(n) + ' · ' + ediff });
			}
			var spillDesc = null;
			if (p.sortSpaceType && /disk/i.test(p.sortSpaceType)) spillDesc = 'Disk Sort' + (m.sortSpaceUsedKb ? ' ' + fmtKb(m.sortSpaceUsedKb) : '');
			else if (m.hashBatches > 1) spillDesc = 'Hash ' + m.hashBatches + ' batches';
			else if (m.lossyHeapBlocks > 0) spillDesc = 'Lossy Bitmap ' + fmtNum(m.lossyHeapBlocks) + ' blks';
			else if ((m.exTempRead || 0) + (m.exTempWritten || 0) >= 16) spillDesc = 'Temp ' + fmtBytes(((m.exTempRead || 0) + (m.exTempWritten || 0)) * BLOCK_BYTES);
			if (spillDesc) {
				spills.push({ node: n, score: (m.sortSpaceUsedKb || 0) + (m.hashBatches || 0) * 1000 + ((m.exTempRead || 0) + (m.exTempWritten || 0)) * 8,
					markerLevel: 3, markerTip: 'Disk spill: ' + spillDesc,
					text: shortNodeTag(n) + ' · ' + spillDesc });
			}
			var rem = (m.rowsRemovedByFilter || 0) + (m.rowsRemovedByJoinFilter || 0) + (m.rowsRemovedByIndexRecheck || 0);
			var actR = m.actRowsTotal !== undefined ? m.actRowsTotal : 0;
			var remTot = rem + actR;
			if (rem >= 100 && remTot > 0 && (rem / remTot) >= 0.5) {
				var fpct = Math.round(rem * 100 / remTot);
				var fLvl = fpct >= 95 ? 3 : fpct >= 80 ? 2 : 1;
				filters.push({ node: n, score: rem, markerLevel: fLvl,
					markerTip: 'High filter: ' + fpct + '% removed (' + fmtNum(rem) + ' rows discarded)',
					text: shortNodeTag(n) + ' · ' + fpct + '% filtered (' + fmtNum(rem) + ' rows)' });
			}
			if (planInfo.hasBuffers && m.exSharedRead >= 128) {
				var ioLvl = m.exSharedRead >= 1280 ? 3 : m.exSharedRead >= 640 ? 2 : 1;
				highIo.push({ node: n, score: m.exSharedRead, markerLevel: ioLvl,
					markerTip: 'Disk reads: ' + fmtBytes(m.exSharedRead * BLOCK_BYTES) + ' (' + fmtNum(m.exSharedRead) + ' blocks)',
					text: shortNodeTag(n) + ' · ' + fmtBytes(m.exSharedRead * BLOCK_BYTES) + ' read' });
			}
			var rowVal = m.actRowsTotal !== undefined ? m.actRowsTotal : (m.estRows || 0);
			if (rowVal >= 1000) {
				rows.push({ node: n, score: rowVal, text: shortNodeTag(n) + ' · ' + fmtNum(rowVal) + ' rows' });
			}
		});

		function byScoreDesc(a, b) { return b.score - a.score; }
		[slow, costly, badEst, spills, filters, highIo, rows].forEach(function (arr) { arr.sort(byScoreDesc); });

		var pills = [];
		if (slow.length) {
			pills.push({
				icon: '\u23F1', label: 'Slow', hlMode: 'duration', markerKind: 'clock',
				severity: slow[0].score >= 25 ? 'crit' : 'warn',
				summary: shortNodeTag(slow[0].node) + ' ' + fmtPercent(slow[0].score),
				items: slow
			});
		}
		if (spills.length) {
			pills.push({
				icon: '\uD83D\uDCBE', label: 'Disk Spill', hlMode: planInfo.hasBuffers ? 'buffers' : null, markerKind: 'spill',
				severity: 'crit',
				summary: shortNodeTag(spills[0].node),
				items: spills
			});
		}
		if (costly.length) {
			pills.push({
				icon: '\uD83D\uDCB2', label: 'High Cost', hlMode: 'cost', markerKind: 'cost',
				severity: costly[0].score >= 40 ? 'crit' : 'warn',
				summary: shortNodeTag(costly[0].node) + ' ' + fmtPercent(costly[0].score),
				items: costly
			});
		}
		if (badEst.length) {
			pills.push({
				icon: '\uD83D\uDC4E', label: 'Bad Estimate', hlMode: 'estimation', markerKind: 'estimate',
				severity: badEst[0].score >= 100 ? 'crit' : 'warn',
				summary: shortNodeTag(badEst[0].node) + ' (' + (fmtEstActDiff(badEst[0].node.metrics) || 'off') + ')',
				items: badEst
			});
		}
		if (filters.length) {
			pills.push({
				icon: '\u25BD', label: 'High Filter', hlMode: null, markerKind: 'filter',
				severity: 'warn',
				summary: shortNodeTag(filters[0].node) + ' (' + Math.round(((filters[0].node.metrics.rowsRemovedByFilter || 0) + (filters[0].node.metrics.rowsRemovedByJoinFilter || 0) + (filters[0].node.metrics.rowsRemovedByIndexRecheck || 0)) * 100 / (((filters[0].node.metrics.rowsRemovedByFilter || 0) + (filters[0].node.metrics.rowsRemovedByJoinFilter || 0) + (filters[0].node.metrics.rowsRemovedByIndexRecheck || 0)) + (filters[0].node.metrics.actRowsTotal || 0))) + '%)',
				items: filters
			});
		}
		if (highIo.length) {
			pills.push({
				icon: '\uD83D\uDCBF', label: 'Disk Reads', hlMode: 'buffers', markerKind: 'io',
				severity: highIo[0].score >= 1280 ? 'crit' : 'warn',
				summary: shortNodeTag(highIo[0].node) + ' ' + fmtBytes(highIo[0].score * BLOCK_BYTES),
				items: highIo
			});
		}
		if (rows.length) {
			pills.push({
				icon: '\u25A4', label: 'Most Rows', hlMode: 'rows',
				severity: 'info',
				summary: shortNodeTag(rows[0].node) + ' (' + fmtNum(rows[0].score) + ')',
				items: rows.slice(0, 3)
			});
		}
		return pills;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Plan Analysis Findings (runs in BOTH native and PEV2 modes!)
	// ─────────────────────────────────────────────────────────────────────────

	var MANY_ROWS = 1000;

	function collectTreeFindings(stepRoots) {
		var findings = [];
		function add(node, severity, category, title, detail) {
			findings.push({
				severity: severity,
				category: category,
				title:    title,
				detail:   detail,
				nodeId:   node ? node.props.nodeId : null,
				nodeName: node ? node.op : undefined
			});
		}

		stepRoots.forEach(function (root) {
			var pi = root._planInfo || {};
			var neverExecCount = 0;

			// Plan-level checks: Planning Time, JIT, Triggers
			if (pi.planningTimeMs !== undefined && pi.executionTimeMs !== undefined) {
				var totalMs = pi.planningTimeMs + pi.executionTimeMs;
				if (pi.planningTimeMs >= 50 && totalMs > 0 && (pi.planningTimeMs / totalMs) >= 0.5) {
					add(root, 'warning', 'Planning', 'High planning time (' + fmtDuration(pi.planningTimeMs) + ' vs ' + fmtDuration(pi.executionTimeMs) + ' execution)',
						'Planning took ' + fmtPercent(pi.planningTimeMs * 100 / totalMs) + ' of total time. Common causes: many partitions without runtime pruning, very complex joins (join_collapse_limit / geqo), or missing prepared statement reuse.');
				}
			}
			if (pi.jitTotalMs !== undefined && pi.executionTimeMs > 0 && pi.jitTotalMs >= 5 && (pi.jitTotalMs / pi.executionTimeMs) >= 0.2) {
				add(root, 'warning', 'JIT', 'JIT compilation took ' + fmtDuration(pi.jitTotalMs) + ' (' + fmtPercent(pi.jitTotalMs * 100 / pi.executionTimeMs) + ' of execution time)',
					'JIT compiled ' + (pi.jit.Functions || '?') + ' function(s) and consumed a significant share of runtime. For OLTP queries, consider raising jit_above_cost or disabling jit.');
			}
			if (pi.triggers && pi.triggers.length && pi.executionTimeMs > 0 && (pi.triggersTotalMs / pi.executionTimeMs) >= 0.2 && pi.triggersTotalMs >= 5) {
				var worst = pi.triggers.slice().sort(function (a, b) { return (num(b.Time) || 0) - (num(a.Time) || 0); })[0];
				add(root, 'warning', 'Triggers', 'Triggers took ' + fmtDuration(pi.triggersTotalMs) + ' (' + fmtPercent(pi.triggersTotalMs * 100 / pi.executionTimeMs) + ' of execution time)',
					'Top trigger: ' + (worst['Trigger Name'] || 'Trigger') + ' (' + fmtDuration(num(worst.Time)) + ' across ' + fmtNum(num(worst.Calls)) + ' calls).');
			}

			DbxShowplanGraph.walkPlanNodes(root, function (n) {
				if (n.isStatement) return;
				if (n._neverExecuted) { neverExecCount++; return; }

				var m = n.metrics || {}, p = n.props || {};
				var rows = m.actRowsTotal !== undefined ? m.actRowsTotal : m.estRows;

				// 1. Disk Sort spill
				if (p.sortSpaceType && /disk/i.test(p.sortSpaceType)) {
					add(n, 'error', 'Spill', 'External disk sort (' + (m.sortSpaceUsedKb ? fmtKb(m.sortSpaceUsedKb) : 'on disk') + ')',
						'Sort (' + (p.sortMethod || 'external') + (p.sortKey ? ' on ' + p.sortKey.join(', ') : '') + ') exceeded work_mem and spilled to temporary disk files. Increase work_mem or add an index matching the ORDER BY.');
				}

				// 2. Hash multi-batch spill / Disk Usage
				if (m.hashBatches !== undefined && m.hashBatches > 1) {
					add(n, 'warning', 'Spill', 'Hash spilled to disk (' + m.hashBatches + ' batches' + (m.peakMemoryKb ? ', peak ' + fmtKb(m.peakMemoryKb) : '') + ')',
						'The hash table could not fit in work_mem and split into ' + m.hashBatches + ' batches (temporary disk I/O). Consider raising work_mem or reducing the build-side row count.');
				} else if (m.diskUsageKb !== undefined && m.diskUsageKb > 0) {
					add(n, 'warning', 'Spill', n.op + ' spilled ' + fmtKb(m.diskUsageKb) + ' to disk',
						'Memory usage exceeded work_mem (or hash_mem_multiplier) and spilled to temporary disk storage.');
				}

				// 3. Temp blocks I/O (not already covered by Sort/Hash above)
				var exTemp = (m.exTempRead || 0) + (m.exTempWritten || 0);
				if (exTemp >= 128 && !(p.sortSpaceType && /disk/i.test(p.sortSpaceType)) && !(m.hashBatches > 1)) {
					add(n, 'warning', 'Spill', 'Temporary disk I/O (' + fmtBlocks(exTemp) + ')',
						n.op + ' performed ' + fmtNum(m.exTempRead || 0) + ' temp reads and ' + fmtNum(m.exTempWritten || 0) + ' temp writes. Check work_mem.');
				}

				// 4. Lossy Bitmap Heap Scan
				if (m.lossyHeapBlocks !== undefined && m.lossyHeapBlocks > 0) {
					add(n, 'warning', 'Scan', 'Lossy Bitmap Heap Scan on ' + (p.objName || 'table') + ' (' + fmtNum(m.lossyHeapBlocks) + ' lossy blocks)',
						'The TID bitmap exceeded work_mem and degraded from exact tuples to whole pages, forcing Postgres to recheck every row on ' + fmtNum(m.lossyHeapBlocks) + ' pages. Increase work_mem.');
				}

				// 5. Large / costly Seq Scan
				if (/^Seq Scan$/i.test(p.nodeType || n.op) && p.objName && ((rows !== undefined && rows >= 10 * MANY_ROWS) || (m.rowsRemovedByFilter >= 10 * MANY_ROWS) || (m.exclusiveTimePct >= 20 && m.exclusiveTimeMs >= 10))) {
					add(n, 'warning', 'Scan', 'Sequential scan on ' + p.objName + (rows !== undefined ? ' (' + fmtNum(rows) + ' rows)' : ''),
						'Full table scan on ' + p.objName + (p.filter ? ' with filter ' + p.filter : '') + (m.rowsRemovedByFilter ? ' (discarded ' + fmtNum(m.rowsRemovedByFilter) + ' rows)' : '') + '. Consider an index supporting the WHERE/JOIN predicate if only a small subset of rows is needed.');
				}

				// 6. High Rows Removed by Filter / Index Recheck / Join Filter
				var removed = m.rowsRemovedByFilter || m.rowsRemovedByJoinFilter || m.rowsRemovedByIndexRecheck;
				if (removed !== undefined && removed >= MANY_ROWS && m.actRowsTotal !== undefined) {
					var totalSeen = m.actRowsTotal + removed * (m.loops || 1);
					var removedTotal = removed * (m.loops || 1);
					var pctRemoved = totalSeen > 0 ? (removedTotal * 100 / totalSeen) : 0;
					if (pctRemoved >= 90 && removedTotal >= MANY_ROWS) {
						var kind = m.rowsRemovedByFilter ? 'Filter' : m.rowsRemovedByJoinFilter ? 'Join Filter' : 'Index Recheck';
						add(n, 'warning', 'Filter', fmtPercent(pctRemoved) + ' of rows discarded by ' + kind + ' (' + fmtNum(removedTotal) + ' removed)',
							n.op + (p.objName ? ' on ' + p.objName : '') + ' read ' + fmtNum(totalSeen) + ' rows to keep ' + fmtNum(m.actRowsTotal) + '. '
							+ (p.filter ? 'Filter: ' + p.filter + '. ' : '') + 'An index covering the filter columns avoids reading discarded rows.');
					}
				}

				// 7. Index Only Scan with high Heap Fetches
				if (/^Index Only Scan$/i.test(p.nodeType || n.op) && m.heapFetches !== undefined && m.heapFetches >= MANY_ROWS) {
					var fetchRatio = (m.actRowsTotal > 0) ? (m.heapFetches * 100 / m.actRowsTotal) : 100;
					if (fetchRatio >= 25) {
						add(n, 'info', 'Scan', 'Index Only Scan on ' + (p.objName || p.indexName || 'index') + ' did ' + fmtNum(m.heapFetches) + ' heap fetches',
							'Pages were not marked all-visible in the visibility map, reducing the benefit of Index Only Scan. Run VACUUM on ' + (p.objName || 'the table') + ' or tune autovacuum.');
					}
				}

				// 8. Severe row misestimation
				if (isEstActWarn(m)) {
					add(n, 'warning', 'Estimate', 'Row misestimate on ' + n.op + (p.objName ? ' (' + p.objName + ')' : '') + ': ' + fmtEstActDiff(m),
						'Planner estimated ' + fmtNum(m.estRowsTotal) + ' rows, actual was ' + fmtNum(m.actRowsTotal) + '. Outdated stats or correlated columns can cause poor join order or scan choice — run ANALYZE' + (p.objName ? ' ' + p.objName : '') + ' or consider CREATE STATISTICS.');
				}

				// 9. Hot Nested Loop / Looped SubPlan
				if (m.loops !== undefined && m.loops >= 1000 && (m.inclusiveTimeMs >= 10 || (m.exclusiveTimePct !== undefined && m.exclusiveTimePct >= 10))) {
					var isSub = p.parentRelationship === 'SubPlan';
					add(n, 'warning', isSub ? 'Subquery' : 'Join',
						(isSub ? 'Correlated SubPlan executed ' : n.op + ' executed ') + fmtNum(m.loops) + ' times',
						'Executed ' + fmtNum(m.loops) + ' loops (' + fmtDuration(m.inclusiveTimeMs) + ' total). ' + (isSub ? 'Consider rewriting the correlated subquery as a JOIN or CTE.' : 'Check whether a Hash/Merge Join or better index on the inner input would avoid repeated probes.'));
				}

				// 10. Parallel worker shortfall
				if (m.workersPlanned !== undefined && m.workersLaunched !== undefined && m.workersLaunched < m.workersPlanned) {
					add(n, 'warning', 'Parallelism', 'Only ' + m.workersLaunched + ' of ' + m.workersPlanned + ' parallel workers launched',
						'PostgreSQL planned ' + m.workersPlanned + ' parallel workers for ' + n.op + ' but only ' + m.workersLaunched + ' could be started. Check max_parallel_workers and max_worker_processes.');
				}

				// 11. Low shared buffer cache hit ratio on heavy reads
				if (m.exSharedRead !== undefined && m.exSharedRead >= 1000) {
					var exShTot = (m.exSharedHit || 0) + m.exSharedRead;
					var exHitPct = exShTot > 0 ? ((m.exSharedHit || 0) * 100 / exShTot) : 0;
					if (exHitPct < 80) {
						add(n, 'info', 'I/O', 'Heavy disk reads on ' + n.op + (p.objName ? ' (' + p.objName + ')' : '') + ': ' + fmtBlocks(m.exSharedRead) + ' (' + fmtPercent(exHitPct) + ' cache hit)',
							'Node read ' + fmtNum(m.exSharedRead) + ' shared blocks from OS cache/disk' + (m.exIoReadMs ? ' in ' + fmtDuration(m.exIoReadMs) : '') + '.');
					}
				}

				// 12. Memoize evictions / overflows
				if (/^Memoize$/i.test(p.nodeType || n.op) && (m.cacheEvictions > 0 || m.cacheOverflows > 0)) {
					add(n, 'info', 'Memory', 'Memoize cache evictions (' + fmtNum(m.cacheEvictions || 0) + ' evictions, ' + fmtNum(m.cacheOverflows || 0) + ' overflows)',
						'Memoize exceeded work_mem * hash_mem_multiplier (Hits: ' + fmtNum(m.cacheHits || 0) + ', Misses: ' + fmtNum(m.cacheMisses || 0) + ').');
				}
			});

			if (neverExecCount > 0) {
				add(null, 'info', 'Execution', neverExecCount + ' operator' + (neverExecCount > 1 ? 's' : '') + ' never executed',
					'Hatched operators had 0 loops (e.g. empty outer input, One-Time Filter false, or partition pruning).');
			}
		});

		return findings;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Live DDL Storage Table Info lookup (format=json via /api/cc/mgt/table-info)
	// ─────────────────────────────────────────────────────────────────────────

	function scannedSizeInfo(node, info) {
		if (!info || info.found === false) return null;
		var t = (node.props && node.props.nodeType) || node.op || '';
		if (/^Seq Scan$|^Bitmap Heap Scan$|^Sample Scan$/i.test(t)) {
			var mb = info.dataMb !== undefined ? info.dataMb : info.totalMb;
			return mb === undefined ? null : { mb: mb, what: 'table' };
		}
		if (/^Index Scan$|^Index Only Scan$|^Bitmap Index Scan$/i.test(t) && node.props.indexName && info.indexes) {
			var target = node.props.indexName.toLowerCase();
			for (var i = 0; i < info.indexes.length; i++) {
				if (info.indexes[i].indexName && info.indexes[i].indexName.toLowerCase() === target) {
					return { mb: info.indexes[i].sizeMb, what: 'index' };
				}
			}
		}
		return null;
	}

	var _tableInfoCache = {};
	function clearTableInfoCache() { _tableInfoCache = {}; }

	function fetchTableInfoJson(srv, dbname, ts, tables) {
		var key = [srv, dbname || '', ts || '', tables.slice().sort().join(',')].join('|');
		if (_tableInfoCache[key]) return _tableInfoCache[key];

		var req = $.ajax({
			url:      '/api/cc/mgt/table-info',
			data:     { srv: srv, dbVendor: 'PostgreSQL', dbname: dbname || '',
			            tables: tables.join(','), format: 'json', ts: ts || '' },
			dataType: 'json'
		});
		req.fail(function () {
			if (_tableInfoCache[key] === req) delete _tableInfoCache[key];
		});
		_tableInfoCache[key] = req;
		return req;
	}

	function loadTableInfoAsync(roots, srv, dbname, ts, tableSizeWarnMb, onBoxesChanged, findings, onFindingsChanged) {
		if (!srv) return;
		var nodesByTable = {};
		roots.forEach(function (root) {
			var ctes = (root._planInfo && root._planInfo.cteNames) || {};
			DbxShowplanGraph.walkPlanNodes(root, function (n) {
				var name = n.props && n.props.objName;
				if (!name) return;
				if (ctes[name.toLowerCase()] || ctes[(n.props.relationName || '').toLowerCase()]) return;
				(nodesByTable[name] = nodesByTable[name] || []).push(n);
				n._tableInfoPending = true;
			});
		});
		var tables = Object.keys(nodesByTable);
		if (!tables.length) return;

		fetchTableInfoJson(srv, dbname, ts, tables).done(function (r) {
			var byTable = (r && r.tables) || {};
			var anyBoxGrew = false;

			tables.forEach(function (name) {
				var info = byTable[name];
				nodesByTable[name].forEach(function (n) {
					n._tableInfoPending = false;
					n._tableInfo = info;

					if (n._$iconRow) {
						var dFound = !!(info && info.found);
						var $ddlIcon = $('<div class="pg-plan-icon-badge pg-plan-ddlinfo-icon"></div>')
							.attr('title', dFound ? 'DDL/Table info available' : 'DDL/Table info not found in DbxTune\'s DDL Storage');
						if (!dFound) $ddlIcon.addClass('pg-plan-ddlinfo-missing');
						n._$iconRow.append($ddlIcon);
						anyBoxGrew = true;
					}

					if (!info || info.found === false) return;

					// Flag Seq Scan on large table (> tableSizeWarnMb)
					var isSeqScan = /^Seq Scan$/i.test((n.props && n.props.nodeType) || n.op || '');
					var scanned = scannedSizeInfo(n, info);
					if (isSeqScan && scanned && scanned.mb !== undefined && !n._neverExecuted) {
						var isBig = scanned.mb > tableSizeWarnMb;
						if (isBig && n._$box) {
							n._$box.addClass('pg-plan-big-table');
							n._$box.append($('<div class="pg-plan-metric pg-plan-tablesize-warn"></div>')
								.text('\u26A0 Large ' + scanned.what + ' (' + fmtNum(scanned.mb) + ' MB)'));
							anyBoxGrew = true;
						}
						if (findings) {
							findings.push({
								severity: isBig ? 'warning' : 'info',
								category: 'Scan',
								title:    (isBig ? 'Seq Scan of a ' : '') + fmtNum(scanned.mb) + ' MB table ' + name,
								detail:   'Seq Scan reads ' + name + ' (' + fmtNum(scanned.mb) + ' MB data, ' + fmtNum(info.totalMb) + ' MB total, ' + fmtNum(info.rowTotal) + ' rows per DDL Storage).' + (isBig ? ' Consider an index if only a subset of rows is needed.' : ''),
								nodeId:   n.props.nodeId,
								nodeName: n.op
							});
						}
					}
				});
			});

			roots.forEach(function (root) {
				DbxShowplanGraph.walkPlanNodes(root, function (n) {
					if (!n._$box) return;
					var open = _panels.panelFor(n._$box[0]);
					if (open) _panels.open(n, n._$box[0], open.pinned);
					if (_selectedBox && _selectedBox[0] === n._$box[0] && _propsTarget) {
						renderPropertiesInto(_propsTarget, n);
					}
				});
			});

			if (findings && onFindingsChanged) onFindingsChanged(findings);
			if (anyBoxGrew && onBoxesChanged) onBoxesChanged();
		}).fail(function () {
			roots.forEach(function (root) {
				DbxShowplanGraph.walkPlanNodes(root, function (n) { n._tableInfoPending = false; });
			});
		});
	}

	function stepRootsOf(parsed) {
		var roots = [];
		(parsed && parsed.statements || []).forEach(function (stmt) {
			stmt.steps.forEach(function (step) { roots.push(step.root); });
		});
		return roots;
	}

	/** Plan Analysis findings independent of whether native diagram or PEV2 is active. */
	function collectFindings(parsed, opts) {
		opts = opts || {};
		if (!parsed || !parsed.statements || !parsed.statements.length) return [];
		var stepRoots = stepRootsOf(parsed);
		var findings = collectTreeFindings(stepRoots);
		if (opts.onFindingsChanged) opts.onFindingsChanged(findings);
		var warnMb = (typeof opts.tableSizeWarnMb === 'number' && opts.tableSizeWarnMb >= 0) ? opts.tableSizeWarnMb : 100;
		loadTableInfoAsync(stepRoots, opts.srv, opts.dbname, opts.ts, warnMb, undefined, findings, opts.onFindingsChanged);
		return findings;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Node Box & Plan Summary Bar rendering
	// ─────────────────────────────────────────────────────────────────────────

	function renderSummaryBar(stmtRoot, planInfo, $wrap) {
		var $bar = $('<div class="pg-plan-summary"></div>');

		$bar.append($('<span class="pg-plan-chip"></span>')
			.addClass(planInfo.hasActuals ? 'pg-plan-chip-actual' : 'pg-plan-chip-est')
			.text(planInfo.hasActuals ? 'Actual (EXPLAIN ANALYZE)' : 'Estimated (EXPLAIN)'));

		function addStat(lbl, val, isWarn, tip) {
			if (val === undefined || val === null || val === '') return;
			var $st = $('<span class="pg-plan-stat"></span>');
			if (tip) $st.attr('title', tip);
			$st.append($('<span class="pg-plan-stat-lbl"></span>').text(lbl + ':'));
			$st.append($('<span></span>').addClass(isWarn ? 'pg-plan-stat-warn' : 'pg-plan-stat-val').text(val));
			$bar.append($st);
		}

		if (planInfo.executionTimeMs !== undefined) addStat('Execution', fmtDuration(planInfo.executionTimeMs));
		if (planInfo.planningTimeMs !== undefined)  addStat('Planning',  fmtDuration(planInfo.planningTimeMs));
		if (planInfo.totalCost !== undefined)       addStat('Cost',      fmtCost(planInfo.totalCost));
		addStat('Nodes', fmtNum(planInfo.nodeCount));

		if (planInfo.hasBuffers && planInfo.totalBuffers) {
			var tb = planInfo.totalBuffers;
			var shTotal = tb.sharedHit + tb.sharedRead;
			var hitPct = shTotal > 0 ? fmtPercent(tb.sharedHit * 100 / shTotal) : undefined;
			var bufParts = [];
			if (tb.sharedHit)  bufParts.push('Hit ' + fmtBytes(tb.sharedHit * BLOCK_BYTES));
			if (tb.sharedRead) bufParts.push('Read ' + fmtBytes(tb.sharedRead * BLOCK_BYTES));
			if (tb.tempRead || tb.tempWritten) bufParts.push('Temp ' + fmtBytes((tb.tempRead + tb.tempWritten) * BLOCK_BYTES));
			if (bufParts.length) {
				addStat('Buffers', bufParts.join(' · ') + (hitPct ? ' (' + hitPct + ' hit)' : ''),
					(tb.tempRead + tb.tempWritten) > 0,
					'Shared Hit: ' + fmtNum(tb.sharedHit) + ' blks, Shared Read: ' + fmtNum(tb.sharedRead) + ' blks, Dirtied: ' + fmtNum(tb.sharedDirtied) + ', Written: ' + fmtNum(tb.sharedWritten) + ', Temp Read: ' + fmtNum(tb.tempRead) + ', Temp Written: ' + fmtNum(tb.tempWritten));
			}
		}

		if (planInfo.triggers && planInfo.triggers.length) {
			addStat('Triggers', planInfo.triggers.length + ' (' + fmtDuration(planInfo.triggersTotalMs) + ')',
				planInfo.executionTimeMs > 0 && (planInfo.triggersTotalMs / planInfo.executionTimeMs) >= 0.2);
		}
		if (planInfo.jitTotalMs !== undefined) {
			addStat('JIT', fmtDuration(planInfo.jitTotalMs),
				planInfo.executionTimeMs > 0 && (planInfo.jitTotalMs / planInfo.executionTimeMs) >= 0.2);
		}
		if (planInfo.settings && Object.keys(planInfo.settings).length) {
			var sKeys = Object.keys(planInfo.settings);
			var sTip = sKeys.map(function (k) { return k + ' = ' + planInfo.settings[k]; }).join('\n');
			$bar.append($('<span class="pg-plan-chip" style="cursor:help;"></span>')
				.attr('title', 'Non-default planner settings:\n' + sTip)
				.text('Settings (' + sKeys.length + ')'));
		}

		// PEV2-inspired combined segmented Highlight metric switcher
		var defaultMode = planInfo.hasActuals ? 'duration' : 'cost';
		var $hl = $('<div class="pg-plan-hl-group"></div>');
		$hl.append($('<span class="pg-plan-hl-lbl">Highlight:</span>'));
		var $hlBtns = $('<div class="pg-plan-hl-btns" role="group" aria-label="Highlight metric"></div>');
		var modes = [
			{ id: 'duration',   label: 'Duration',   enabled: planInfo.hasActuals, tip: 'Highlight operators by exclusive execution duration %' },
			{ id: 'cost',       label: 'Cost',       enabled: planInfo.totalCost > 0, tip: 'Highlight operators by exclusive planner cost %' },
			{ id: 'rows',       label: 'Rows',       enabled: true, tip: 'Highlight operators by row volume' },
			{ id: 'buffers',    label: 'Buffers',    enabled: planInfo.hasBuffers, tip: planInfo.hasBuffers ? 'Highlight operators by exclusive buffer blocks' : 'Run EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) to include buffer stats' },
			{ id: 'estimation', label: 'Estimation', enabled: planInfo.hasActuals, tip: 'Highlight operators by row estimation error factor (est vs act)' }
		];
		modes.forEach(function (md) {
			var $btn = $('<button type="button" class="pg-plan-hl-btn"></button>')
				.attr('data-hl', md.id)
				.attr('aria-pressed', md.id === defaultMode ? 'true' : 'false')
				.attr('title', md.tip)
				.text(md.label);
			if (!md.enabled) $btn.prop('disabled', true);
			if (md.id === defaultMode) $btn.addClass('active');
			$btn.on('click', function (e) {
				e.stopPropagation();
				applyHighlightMode($wrap, $bar, md.id, planInfo);
			});
			$hlBtns.append($btn);
		});
		$hl.append($hlBtns);
		$bar.append($hl);

		// PEV2-inspired clickable hotspot indicator strip ("Where to look")
		var hotspots = collectHotspots(stmtRoot, planInfo);
		if (hotspots.length) {
			var $hs = $('<div class="pg-plan-hotspots"></div>');
			$hs.append($('<span class="pg-plan-hs-lbl">Where to look:</span>'));
			hotspots.forEach(function (h) {
				var cycleIdx = 0;
				var tipLines = h.items.slice(0, 6).map(function (it, i) {
					return (i + 1) + '. [Node ' + it.node.props.nodeId + '] ' + it.text;
				});
				if (h.items.length > 6) tipLines.push('...and ' + (h.items.length - 6) + ' more');
				tipLines.push(h.items.length > 1 ? 'Click to jump & cycle through ' + h.items.length + ' operators' : 'Click to jump to this operator');
				var $pill = $('<button type="button" class="pg-plan-hs-pill"></button>')
					.addClass('pg-plan-hs-' + h.severity)
					.attr('title', tipLines.join('\n'));
				var countTag = h.items.length > 1 ? ' (' + h.items.length + ')' : '';
				$pill.append($('<span></span>').text(h.icon + ' ' + h.label + countTag));
				$pill.append($('<span class="pg-plan-hs-sub"></span>').text('\u00B7 ' + h.summary));
				$pill.on('click', function (e) {
					e.stopPropagation();
					var target = h.items[cycleIdx % h.items.length].node;
					cycleIdx = (cycleIdx + 1) % h.items.length;
					if (h.hlMode) {
						var $hlBtn = $bar.find('.pg-plan-hl-btn[data-hl="' + h.hlMode + '"]');
						if ($hlBtn.length && !$hlBtn.prop('disabled')) {
							applyHighlightMode($wrap, $bar, h.hlMode, planInfo);
						}
					}
					jumpToNodeInWrap($wrap, target.props.nodeId);
				});
				$hs.append($pill);
			});
			$bar.append($hs);
		}

		return { $bar: $bar, defaultMode: defaultMode, hotspots: hotspots };
	}

	function renderNode(node, planInfo) {
		var $li = $('<li></li>');
		var m = node.metrics || {}, p = node.props || {};
		var warn = isEstActWarn(m) && !node._neverExecuted;
		var hasSpill = !node._neverExecuted && (
			(p.sortSpaceType && /disk/i.test(p.sortSpaceType))
			|| (m.hashBatches !== undefined && m.hashBatches > 1)
			|| (m.diskUsageKb !== undefined && m.diskUsageKb > 0)
			|| (m.lossyHeapBlocks !== undefined && m.lossyHeapBlocks > 0)
		);

		var $box = $('<div class="pg-plan-box"></div>');
		if (warn) $box.addClass('pg-plan-warn');
		if (node.isStatement) $box.addClass('pg-plan-statement');
		if (node.warnings && node.warnings.length) $box.addClass('pg-plan-has-warning');
		if (hasSpill) $box.addClass('pg-plan-spill');
		if (node._neverExecuted) $box.addClass('pg-plan-never-exec');

		node._$box = $box;
		$box[0].__pgPlanNode = node;

		if (p.nodeId !== undefined && p.nodeId !== null) {
			$box.attr('data-nodeid', p.nodeId);
			$box.append($('<div class="pg-plan-nodeid" title="Node ID"></div>').text(p.nodeId));
		}

		if (node.warnings && node.warnings.length) {
			$box.append($('<div class="pg-plan-corner-warn"></div>')
				.attr('title', node.warnings.map(function (w) { return w.text; }).join('\n')).text('!'));
		}

		if (m.parWorkers > 0) {
			var parTip = m.parWorkers + ' parallel worker' + (m.parWorkers > 1 ? 's' : '')
				+ (planInfo.hasActuals ? ' (plus leader)' : ' planned');
			$box.append($('<div class="pg-plan-parallel-chip"></div>')
				.attr('title', parTip).text(m.parWorkers));
		}

		// SubPlan / InitPlan / CTE pill badge
		if (p.subplanName) {
			$box.append($('<div class="pg-plan-rel-chip"></div>').attr('title', p.subplanName).text(p.subplanName));
		} else if (p.parentRelationship === 'InitPlan' || p.parentRelationship === 'SubPlan') {
			$box.append($('<div class="pg-plan-rel-chip"></div>').text(p.parentRelationship));
		}

		var $iconRow = $('<div class="pg-plan-icon-row"></div>');
		node._$iconRow = $iconRow;
		$iconRow.append($('<div class="pg-plan-icon"></div>').attr('style', iconStyleFor(node)));
		var joinIcon = joinTypeIconFor(node);
		if (joinIcon) {
			$iconRow.append($('<div class="pg-plan-jointype-icon"></div>')
				.attr('style', 'background-image:url(/images/' + joinIcon + ');')
				.attr('title', p.joinType + ' Join'));
		}
		$box.append($iconRow);

		$box.append($('<div class="pg-plan-label"></div>').text(node.label));

		var logSub = logicalSublineFor(node);
		if (logSub) $box.append($('<div class="pg-plan-logicalop"></div>').text(logSub));

		var sub = subtitleFor(node);
		if (sub) $box.append($('<div class="pg-plan-subtitle"></div>').attr('title', sub).text(sub));

		if (node.isStatement) {
			if (planInfo.executionTimeMs !== undefined) {
				$box.append($('<div class="pg-plan-metric pg-plan-time"></div>').text('Exec: ' + fmtDuration(planInfo.executionTimeMs)));
			}
			if (planInfo.planningTimeMs !== undefined) {
				$box.append($('<div class="pg-plan-metric"></div>').text('Plan: ' + fmtDuration(planInfo.planningTimeMs)));
			}
			if (planInfo.totalCost !== undefined) {
				$box.append($('<div class="pg-plan-metric pg-plan-cost"></div>').text('Cost: ' + fmtCost(planInfo.totalCost)));
			}
		} else {
			// Primary metric line: exclusive time + % (when ANALYZE) OR cost % (when estimated)
			if (m.exclusiveTimeMs !== undefined && !node._neverExecuted) {
				var $t = $('<div class="pg-plan-metric pg-plan-time"></div>')
					.text(fmtDuration(m.exclusiveTimeMs) + (m.exclusiveTimePct !== undefined ? ' (' + fmtPercent(m.exclusiveTimePct) + ')' : ''));
				if (m.exclusiveTimePct >= 25) $t.addClass('pg-plan-time-high');
				if (m.loops > 1) $t.append($('<span class="pg-plan-loops"></span>').text(' \u00D7' + fmtNum(m.loops)));
				$box.append($t);
			} else if (m.exclusiveCostPct !== undefined) {
				var $c = $('<div class="pg-plan-metric pg-plan-cost"></div>')
					.text('Cost: ' + fmtPercent(m.exclusiveCostPct));
				if (m.exclusiveCostPct >= 25) $c.addClass('pg-plan-cost-high');
				$box.append($c);
			}

			// Rows line (Est vs Act + estimation diff factor)
			var estStr = fmtNum(m.estRowsTotal !== undefined ? m.estRowsTotal : m.estRows);
			var actStr = (m.actRowsTotal !== undefined && !node._neverExecuted) ? fmtNum(m.actRowsTotal) : undefined;
			if (estStr !== undefined || actStr !== undefined) {
				var diff = fmtEstActDiff(m);
				var estTxt = 'Est ' + (estStr === undefined ? '?' : estStr);
				var actTxt = actStr === undefined ? undefined : 'Act ' + actStr;
				var oneLine = estTxt + (actTxt ? ' / ' + actTxt : '') + (diff ? ' (' + diff + ')' : '');
				if (actTxt && oneLine.length > 30) {
					var $el = $('<div class="pg-plan-metric"></div>').text(estTxt);
					var $al = $('<div class="pg-plan-metric"></div>').text(actTxt);
					if (warn) { $el.addClass('pg-plan-warn-text'); $al.addClass('pg-plan-warn-text'); }
					if (diff) $al.append($('<span></span>').addClass(warn ? 'pg-plan-metric-pct-warn' : '').text(' (' + diff + ')'));
					$box.append($el).append($al);
				} else {
					var $rowLine = $('<div class="pg-plan-metric"></div>');
					if (warn) $rowLine.addClass('pg-plan-warn-text');
					$rowLine.text(estTxt + (actTxt ? ' / ' + actTxt : ''));
					if (diff) $rowLine.append($('<span></span>').addClass(warn ? 'pg-plan-metric-pct-warn' : '').text(' (' + diff + ')'));
					$box.append($rowLine);
				}
			}

			// Compact filter-discard badge (>= 50% discarded & >= 100 rows)
			var rem = m.rowsRemovedByFilter || m.rowsRemovedByJoinFilter || m.rowsRemovedByIndexRecheck;
			if (rem && m.actRowsTotal !== undefined && !node._neverExecuted) {
				var remTot = rem * (m.loops || 1);
				var totSeen = m.actRowsTotal + remTot;
				if (totSeen >= 100 && (remTot / totSeen) >= 0.5) {
					$box.append($('<div class="pg-plan-metric pg-plan-metric-filter"></div>')
						.text('\u2193 ' + fmtPercent(remTot * 100 / totSeen) + ' filtered out'));
				}
			}

			// Compact spill / critical PEV2-style badges
			if (!node._neverExecuted) {
				if (p.sortSpaceType && /disk/i.test(p.sortSpaceType)) {
					$box.append($('<div class="pg-plan-metric pg-plan-tablesize-warn"></div>')
						.text('\u26A0 Disk Sort' + (m.sortSpaceUsedKb ? ' (' + fmtKb(m.sortSpaceUsedKb) + ')' : '')));
				}
				if (m.hashBatches !== undefined && m.hashBatches > 1) {
					$box.append($('<div class="pg-plan-metric pg-plan-tablesize-warn"></div>')
						.text('\u26A0 Hash Spill (' + m.hashBatches + ' batches)'));
				}
				if (m.lossyHeapBlocks !== undefined && m.lossyHeapBlocks > 0) {
					$box.append($('<div class="pg-plan-metric pg-plan-tablesize-warn"></div>')
						.text('\u26A0 Lossy Bitmap (' + fmtNum(m.lossyHeapBlocks) + ' blks)'));
				}
				if (m.exTempRead || m.exTempWritten) {
					var exT = (m.exTempRead || 0) + (m.exTempWritten || 0);
					if (exT >= 16 && !hasSpill) {
						$box.append($('<div class="pg-plan-metric pg-plan-tablesize-warn"></div>')
							.text('\u26A0 Temp I/O (' + fmtBytes(exT * BLOCK_BYTES) + ')'));
					}
				}
				if (m.exSharedRead >= 128) {
					$box.append($('<div class="pg-plan-metric"></div>')
						.text('Read: ' + fmtBytes(m.exSharedRead * BLOCK_BYTES)));
				}
			}

			if (node._neverExecuted) {
				$box.append($('<div class="pg-plan-never-exec-note"></div>')
					.attr('title', 'This operator had 0 loops (never executed during query execution).')
					.text('never executed'));
			}

			// Bottom highlight bar
			$box.append($('<div class="pg-plan-hl-track"><span class="pg-plan-hl-fill"></span></div>'));
		}

		// Interactions: hover transient tooltip, click pin + Properties pane
		$box.on('mouseenter', function () {
			if (_panels.panelFor($box[0])) return;
			_panels.open(node, $box[0], false);
		});
		$box.on('mouseleave', function () {
			if (!_panels.isPinned($box[0])) _panels.close($box[0]);
		});
		$box.on('click', function (e) {
			e.stopPropagation();
			selectNode($box, node);
			if (_panels.isPinned($box[0])) { _panels.close($box[0]); return; }
			_panels.open(node, $box[0], true);
		});

		$li.append($('<div class="pg-plan-box-cell"></div>').append($box));
		if (node.children && node.children.length) {
			var $childUl = $('<ul></ul>');
			node.children.forEach(function (child) { $childUl.append(renderNode(child, planInfo)); });
			$li.append($childUl);
		}
		return $li;
	}

	// ─────────────────────────────────────────────────────────────────────────
	// Public render()
	// ─────────────────────────────────────────────────────────────────────────

	function render(container, parsed, opts) {
		injectStyle();
		opts = opts || {};
		var $container = $(container);
		_panels.closeAll(false);
		$container.empty();
		_propsTarget = opts.propsTarget || null;
		_selectedBox = null;
		if (_propsTarget) renderPropertiesInto(_propsTarget, null);
		if (!parsed || !parsed.statements || !parsed.statements.length) return;

		var $summaryTarget = opts.summaryTarget ? $(opts.summaryTarget) : null;
		if ($summaryTarget) $summaryTarget.empty();

		var horizontal = !!opts.horizontal;
		var $wrap = $('<div class="pg-plan-wrap"></div>');
		var trees = [];
		var stepRoots = [];

		parsed.statements.forEach(function (stmt) {
			stmt.steps.forEach(function (step) {
				var pi = step.root._planInfo || {};
				var sum = renderSummaryBar(step.root, pi, $wrap);
				if ($summaryTarget) $summaryTarget.append(sum.$bar);
				else                $wrap.append(sum.$bar);

				var $tree = $('<div class="pg-plan-tree pg-plan-lines"></div>');
				$tree.addClass(horizontal ? 'pg-plan-compact-h' : 'pg-plan-compact-v');
				$tree.append($('<ul></ul>').append(renderNode(step.root, pi)));
				DbxShowplanGraph.applyOperatorMarkers('pg-plan', sum.hotspots);
				$wrap.append($tree);
				trees.push($tree);
				stepRoots.push(step.root);

				applyHighlightMode($wrap, sum.$bar, sum.defaultMode, pi);
			});
		});

		$wrap.on('click', function () { _panels.closeAll(false); });
		$container.append($wrap);

		var findings = collectTreeFindings(stepRoots);
		if (opts.onFindingsChanged) opts.onFindingsChanged(findings);

		function layoutTuckAndConnectors() {
			var tuckFn = horizontal ? DbxShowplanGraph.tuckLeavesNearParent : DbxShowplanGraph.tuckLeavesNearParentVertical;
			trees.forEach(function ($tree) {
				tuckFn($tree[0], 'pg-plan');
				drawConnectorLines($tree[0], horizontal);
				drawParallelStacks($tree[0]);
			});
		}
		layoutTuckAndConnectors();

		var warnMb = (typeof opts.tableSizeWarnMb === 'number' && opts.tableSizeWarnMb >= 0) ? opts.tableSizeWarnMb : 100;
		loadTableInfoAsync(stepRoots, opts.srv, opts.dbname, opts.ts, warnMb, layoutTuckAndConnectors, findings, opts.onFindingsChanged);
	}

	return {
		parseText:            parseText,
		render:               render,
		collectFindings:      collectFindings,
		extractTableNames:    extractTableNames,
		clearTableInfoCache:  clearTableInfoCache,
		renderPropertiesInto: renderPropertiesInto,
		closePanels:          function () { _panels.closeAll(false); },
		anyPanelsOpen:        function () { return _panels.anyOpen(); },
		getLastParseError:    function () { return lastParseError; }
	};
})();

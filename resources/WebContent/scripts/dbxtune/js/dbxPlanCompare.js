/**
 * dbxPlanCompare.js — Client-side Execution Plan Comparator (SAP ASE & SQL Server)
 *
 * Shared between:
 *   - Top SQL Explorer (top-sql.html & graph.html panel) — SAP ASE & SQL Server
 *   - ASE Showplan viewer (/showplan/ase & graph.html Showplan dialog)
 *
 * Features:
 *   Level 1 (zero-click):
 *     - Structural fingerprinting (operator tree topology + table/index/scan/join/IO properties,
 *       ignoring VA#/NodeId and est/act numbers) -> shape letters [A], [B], ...
 *     - Verdict classification: identical copies vs estimate/param-only diffs vs distinct shapes
 *     - Smart default pair selection: different shapes first, otherwise fastest vs slowest
 *
 *   Level 2 (Compare Plans modal):
 *     - Auto-generated plain-English Verdict Banner
 *     - Timing, Cost & Shape Matrix (ASE PreQueryTime/ExecTime/TotalTime/LIO/PIO/Status/Sharing;
 *       SQL Server SubTreeCost/CompileTime/Memory/DOP/MemoryGrant/Warnings/MissingIndexes)
 *     - Table Access & Index Diff (TableScan vs IndexScan/Seek, index, Covered/NonCovered, IO size,
 *       LRU/MRU, Ordered/Lookup, Est/Act rows & LIO)
 *     - Operator Tree Diff ("Differences only" vs "Full tree", join-order swap detection,
 *       added/removed/changed operators, estimate-only shifts)
 *     - Compile & Exec Parameters Diff (parameter-sniffing check)
 *     - "Compare with LLM" / "Compare Prompt" button via dbxLlmAdvice.open(...)
 *
 * Public API (window.DbxPlanCompare):
 *   - parseAsePlanXml(xmlString, meta)
 *   - parseAseMultiPlanXml(xmlString, meta)
 *   - parseSqlServerPlanXml(xmlString, meta)
 *   - analyzePlans(vendor, planEntries)
 *   - compareNormalizedPlans(planA, planB)
 *   - buildLlmComparePayload(planA, planB, diff, ctx)
 *   - openModal(opts)
 */
(function (root) {
	'use strict';

	// =========================================================================
	// Small helpers (formatting, escaping, XML DOM traversal)
	// =========================================================================

	function esc(s) {
		if (s === null || s === undefined) return '';
		return String(s)
			.replace(/&/g, '&amp;')
			.replace(/</g, '&lt;')
			.replace(/>/g, '&gt;')
			.replace(/"/g, '&quot;')
			.replace(/'/g, '&#39;');
	}

	function trimStr(s) {
		return (s === null || s === undefined) ? '' : String(s).trim();
	}

	function numOrNull(v) {
		if (v === null || v === undefined || v === '') return null;
		var n = Number(v);
		return isFinite(n) ? n : null;
	}

	function shapeLetter(idx) {
		var alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ';
		if (idx < alphabet.length) return alphabet.charAt(idx);
		return alphabet.charAt(Math.floor(idx / alphabet.length) - 1) + alphabet.charAt(idx % alphabet.length);
	}

	function fmtInt(n) {
		if (n === null || n === undefined || !isFinite(n)) return '-';
		return Math.round(n).toLocaleString('en-US');
	}

	function fmtNum(n, digits) {
		if (n === null || n === undefined || !isFinite(n)) return '-';
		var abs = Math.abs(n);
		if (abs === 0) return '0';
		if (digits !== undefined) return Number(n).toFixed(digits);
		if (abs >= 1000000) return (n / 1000000).toFixed(2) + 'M';
		if (abs >= 10000)   return (n / 1000).toFixed(1) + 'K';
		if (abs >= 100)     return Math.round(n).toLocaleString('en-US');
		if (abs >= 1)       return (Math.round(n * 10) / 10).toString();
		return (Math.round(n * 1000) / 1000).toString();
	}

	function fmtCost(n) {
		if (n === null || n === undefined || !isFinite(n)) return '-';
		var abs = Math.abs(n);
		if (abs >= 1000) return n.toLocaleString('en-US', { maximumFractionDigits: 1 });
		if (abs >= 1)    return n.toFixed(2);
		return n.toFixed(4);
	}

	function fmtUs(us) {
		if (us === null || us === undefined || !isFinite(us)) return '-';
		if (us === 0) return '0 \u00b5s';
		var abs = Math.abs(us);
		if (abs < 1000)    return Math.round(us) + ' \u00b5s';
		if (abs < 10000)   return (us / 1000).toFixed(2) + ' ms';
		if (abs < 1000000) return (us / 1000).toFixed(1) + ' ms';
		if (abs < 60e6)    return (us / 1e6).toFixed(2) + ' s';
		var totalSec = Math.round(us / 1e6);
		var m = Math.floor(totalSec / 60);
		var s = totalSec % 60;
		return m + 'm ' + s + 's';
	}

	function fmtMs(ms) {
		if (ms === null || ms === undefined || !isFinite(ms)) return '-';
		if (ms === 0) return '0 ms';
		var abs = Math.abs(ms);
		if (abs < 1)      return (ms * 1000).toFixed(0) + ' \u00b5s';
		if (abs < 10)     return ms.toFixed(2) + ' ms';
		if (abs < 1000)   return ms.toFixed(1) + ' ms';
		if (abs < 60000)  return (ms / 1000).toFixed(2) + ' s';
		var totalSec = Math.round(ms / 1000);
		var m = Math.floor(totalSec / 60);
		var s = totalSec % 60;
		return m + 'm ' + s + 's';
	}

	function fmtKb(kb) {
		if (kb === null || kb === undefined || !isFinite(kb)) return '-';
		if (kb === 0) return '0 KB';
		var abs = Math.abs(kb);
		if (abs >= 1048576) return (kb / 1048576).toFixed(2) + ' GB';
		if (abs >= 1024)    return (kb / 1024).toFixed(1) + ' MB';
		return fmtInt(kb) + ' KB';
	}

	function fmtDelta(rawA, rawB, unitFmt, higherIsWorse) {
		if (rawA === null || rawA === undefined || rawB === null || rawB === undefined) {
			if (rawA === rawB) return { text: '=', status: 'same' };
			return { text: rawB === null ? 'removed' : 'added', status: 'diff' };
		}
		var diff = rawB - rawA;
		if (Math.abs(diff) < 1e-9) return { text: '=', status: 'same' };
		var sign = diff > 0 ? '+' : '-';
		var absDiffText = unitFmt ? unitFmt(Math.abs(diff)) : fmtNum(Math.abs(diff));
		var ratioText = '';
		var ratio = null;
		if (rawA > 0 && rawB > 0) {
			ratio = rawB / rawA;
			if (ratio >= 1.15)      ratioText = ' (' + ratio.toFixed(ratio >= 10 ? 0 : 1) + 'x)';
			else if (ratio <= 0.87) ratioText = ' (' + (rawA / rawB).toFixed((rawA / rawB) >= 10 ? 0 : 1) + 'x less)';
		}
		var status = 'diff';
		if (higherIsWorse === true) {
			if ((ratio !== null && ratio >= 1.5) || (rawA === 0 && rawB > 0))      status = 'warn';
			else if ((ratio !== null && ratio <= 0.67) || (rawB === 0 && rawA > 0)) status = 'good';
		} else if (higherIsWorse === false) {
			if (ratio !== null && ratio >= 1.5) status = 'good';
			else if (ratio !== null && ratio <= 0.67) status = 'warn';
		}
		return { text: sign + absDiffText + ratioText, status: status, ratio: ratio, diff: diff };
	}

	function ratioSignificant(a, b, minRatio, minAbs) {
		if (a === null || b === null || a === undefined || b === undefined) return a !== b;
		var absDiff = Math.abs(b - a);
		if (minAbs && absDiff < minAbs) return false;
		if (a === 0 && b === 0) return false;
		if (a === 0 || b === 0) return absDiff >= (minAbs || 1);
		var r = Math.max(a, b) / Math.min(a, b);
		return r >= (minRatio || 1.25);
	}

	function lname(el) {
		if (!el) return '';
		return el.localName || String(el.nodeName || el.tagName || '').replace(/^.*:/, '');
	}

	function childElements(el) {
		var out = [];
		if (!el || !el.childNodes) return out;
		for (var i = 0; i < el.childNodes.length; i++) {
			if (el.childNodes[i].nodeType === 1) out.push(el.childNodes[i]);
		}
		return out;
	}

	function firstChildByName(el, name) {
		var kids = childElements(el);
		for (var i = 0; i < kids.length; i++) {
			if (lname(kids[i]) === name) return kids[i];
		}
		return null;
	}

	function childrenByName(el, name) {
		return childElements(el).filter(function (k) { return lname(k) === name; });
	}

	function descendantsByName(el, name) {
		var out = [];
		if (!el) return out;
		(function walk(e) {
			if (lname(e) === name) out.push(e);
			var kids = childElements(e);
			for (var i = 0; i < kids.length; i++) walk(kids[i]);
		})(el);
		return out;
	}

	function childText(el, name) {
		var c = firstChildByName(el, name);
		return c ? trimStr(c.textContent) : '';
	}

	function attrStr(el, name) {
		if (!el || !el.getAttribute) return '';
		var v = el.getAttribute(name);
		return v === null || v === undefined ? '' : String(v);
	}

	function parseXmlDocument(xmlStr) {
		if (!xmlStr || typeof xmlStr !== 'string') return null;
		var cleaned = xmlStr.replace(/^\uFEFF/, '').trim();
		if (!cleaned) return null;
		try {
			var ParserCtor = (typeof root !== 'undefined' && root.DOMParser) ? root.DOMParser
				: (typeof DOMParser !== 'undefined' ? DOMParser : null);
			if (!ParserCtor) return null;
			var doc = new ParserCtor().parseFromString(cleaned, 'text/xml');
			if (!doc || !doc.documentElement) return null;
			if (lname(doc.documentElement) === 'parsererror') return null;
			var errs = doc.getElementsByTagName ? doc.getElementsByTagName('parsererror') : [];
			if (errs && errs.length > 0) return null;
			return doc;
		} catch (ex) {
			return null;
		}
	}

	function extractAseXmlText(rawText) {
		if (!rawText || typeof rawText !== 'string') return null;
		if (typeof root !== 'undefined' && root.AseShowplan && typeof root.AseShowplan.extractXml === 'function') {
			var ext = root.AseShowplan.extractXml(rawText);
			if (ext && ext.xml) return ext.xml;
		}
		var s = rawText;
		var preOpen = s.match(/^[\s\S]*?<pre\b[^>]*>/i);
		if (preOpen) {
			var afterPre = s.slice(preOpen[0].length);
			var preCloseIdx = afterPre.search(/<\/pre>/i);
			s = preCloseIdx >= 0 ? afterPre.slice(0, preCloseIdx) : afterPre;
		}
		var startMatch = s.match(/(?:<\?xml\b|<query(?:\s|>))/i);
		if (!startMatch) return null;
		var body = s.slice(startMatch.index);
		var closeIdx = body.toLowerCase().lastIndexOf('</query>');
		if (closeIdx >= 0) body = body.slice(0, closeIdx + '</query>'.length);
		return body.trim();
	}

	// =========================================================================
	// Canonical Fingerprinting & Operator Counting (shared ASE + SQL Server)
	// =========================================================================

	function computeSignaturesAndStats(rootNode, vendor) {
		var counts = {
			ops: 0,
			tableScans: 0,
			indexScans: 0,
			indexSeeks: 0,
			lookups: 0,
			nlJoins: 0,
			mergeJoins: 0,
			hashJoins: 0,
			otherJoins: 0,
			sorts: 0,
			worktables: 0,
			reformats: 0,
			parallelOps: 0
		};
		var ops = [];
		var tableAccesses = [];

		function walk(node, depth, path) {
			if (!node) return { shape: '', topo: '', est: '' };
			counts.ops++;
			node.depth = depth;
			node.path  = path;
			ops.push(node);

			var opLow = (node.op || '').toLowerCase();
			var scanTypeLow = (node.props.scanType || '').toLowerCase();

			if (vendor === 'ase') {
				if (opLow === 'tablescan' || scanTypeLow === 'tablescan') {
					counts.tableScans++;
				} else if (opLow === 'indexscan' || scanTypeLow === 'indexscan' || opLow === 'orscan') {
					counts.indexScans++;
				}
				if (/nestloop|narynl/i.test(opLow))      counts.nlJoins++;
				else if (/mergejoin/i.test(opLow))       counts.mergeJoins++;
				else if (/hashjoin/i.test(opLow))        counts.hashJoins++;
				else if (/join$/i.test(opLow))           counts.otherJoins++;
				if (/^sort/i.test(opLow))                counts.sorts++;
				if (node.props.workTable || /^store$/i.test(opLow)) counts.worktables++;
				if (node.props.reformatWorktable || /^storeindex$/i.test(opLow)) counts.reformats++;
				if (/^exchange$/i.test(opLow))           counts.parallelOps++;
			} else {
				// SQL Server
				if (/table scan/i.test(opLow))                           counts.tableScans++;
				else if (/clustered index scan|index scan/i.test(opLow)) counts.indexScans++;
				else if (/seek/i.test(opLow))                            counts.indexSeeks++;
				if (/lookup/i.test(opLow) || node.props.lookup)          counts.lookups++;
				if (/nested loops/i.test(opLow))                         counts.nlJoins++;
				else if (/merge join/i.test(opLow))                      counts.mergeJoins++;
				else if (/hash match/i.test(opLow) && /join/i.test(node.props.logicalOp || '')) counts.hashJoins++;
				if (/^sort$/i.test(opLow))                               counts.sorts++;
				if (/spool/i.test(opLow))                                counts.worktables++;
				if (node.props.parallel || /parallelism/i.test(opLow))   counts.parallelOps++;
			}

			if (node.isTableAccess) {
				tableAccesses.push({
					nodeId:    node.id,
					path:      path,
					op:        node.op,
					logicalOp: node.props.logicalOp || '',
					tableName: node.props.objName || '',
					alias:     node.props.corrName || '',
					indexName: node.props.indexName || '',
					scanType:  node.props.scanType || node.op,
					positioning: node.props.positioning || '',
					scanOrder: node.props.scanOrder || '',
					coverage:  node.props.scanCoverage || '',
					keys:      node.props.keys || '',
					ioSizeKb:  node.props.dataIOSizeInKB || node.props.indexIOSizeInKB || '',
					bufRepl:   node.props.dataBufReplStrategy || node.props.indexBufReplStrategy || '',
					ordered:   node.props.ordered || '',
					lookup:    node.props.lookup || '',
					forcedIndex: node.props.forcedIndex || '',
					storage:   node.props.storage || '',
					estRows:   node.metrics.estRows,
					actRows:   node.metrics.actRows,
					estLio:    node.metrics.estLio,
					actLio:    node.metrics.actLio,
					estPio:    node.metrics.estPio,
					actPio:    node.metrics.actPio,
					estIo:     node.metrics.estIo,
					estCpu:    node.metrics.estCpu,
					subtreeCost: node.metrics.subtreeCost
				});
			}

			var chShapes = [];
			var chTopos  = [];
			var chEsts   = [];
			for (var i = 0; i < node.children.length; i++) {
				var r = walk(node.children[i], depth + 1, path + '.' + i);
				chShapes.push(r.shape);
				chTopos.push(r.topo);
				chEsts.push(r.est);
			}

			// Structural signature: op + table/index/scan/join/IO/coverage/worktable/sort properties.
			// Deliberately ignores VA#/NodeId/varNo and est/act numbers.
			var p = node.props;
			var topoPart = [
				node.op,
				p.logicalOp && p.logicalOp !== node.op ? p.logicalOp : '',
				p.objName || '',
				p.indexName || '',
				p.scanType && p.scanType !== node.op ? p.scanType : '',
				p.joinType || '',
				p.lookup ? 'LKP' : '',
				p.reformatWorktable ? 'REFMT' : '',
				p.workTable ? 'WT' : '',
				p.parallel ? 'PAR' : ''
			].join('|');

			var detailPart = [
				topoPart,
				p.scanCoverage || '',
				p.positioning || '',
				p.scanOrder || '',
				p.dataIOSizeInKB || '',
				p.dataBufReplStrategy || '',
				p.indexIOSizeInKB || '',
				p.indexBufReplStrategy || '',
				p.ordered || '',
				p.sortType || '',
				p.keys || ''
			].join('|');

			// Estimate signature (rounded to 3 sig figs to ignore float noise)
			var m = node.metrics;
			var estPart = [
				roundSig(m.estRows),
				roundSig(m.estLio),
				roundSig(m.estPio),
				roundSig(m.estIo),
				roundSig(m.estCpu),
				roundSig(m.subtreeCost)
			].join(',');

			return {
				shape: detailPart + '(' + chShapes.join(',') + ')',
				topo:  topoPart + '(' + chTopos.join(',') + ')',
				est:   estPart + '(' + chEsts.join(',') + ')'
			};
		}

		var sig = walk(rootNode, 0, '0');
		return {
			counts: counts,
			ops: ops,
			tableAccesses: tableAccesses,
			shapeKey: sig.shape,
			topologyKey: sig.topo,
			estSignature: sig.est
		};
	}

	function roundSig(n) {
		if (n === null || n === undefined || !isFinite(n)) return '';
		if (n === 0) return '0';
		return Number(n.toPrecision(3)).toString();
	}

	// =========================================================================
	// SAP ASE XML Parser
	// =========================================================================

	var ASE_PROPERTY_TAGS = {
		VA: true, est: true, act: true, arity: true, varNo: true, objName: true, corrName: true,
		scanType: true, indId: true, indexName: true, indName: true, scanOrder: true, positioning: true,
		scanCoverage: true, dataIOSizeInKB: true, dataBufReplStrategy: true, updateMode: true,
		i2Name: true, ascDesc: true, sortType: true, groupBy: true, joinType: true, joinPred: true,
		indexIOSizeInKB: true, indexBufReplStrategy: true, lavaContext: true, wtObjName: true
	};

	function parseAseEstAct(el, target, prefix) {
		if (!el) return;
		var rowCnt = numOrNull(childText(el, 'rowCnt'));
		var lio    = numOrNull(childText(el, 'lio'));
		var pio    = numOrNull(childText(el, 'pio'));
		var rowSz  = numOrNull(childText(el, 'rowSz'));
		if (rowCnt !== null) target[prefix + 'Rows']  = rowCnt;
		if (lio    !== null) target[prefix + 'Lio']   = lio;
		if (pio    !== null) target[prefix + 'Pio']   = pio;
		if (rowSz  !== null) target[prefix + 'RowSz'] = rowSz;
	}

	function buildAseNode(el) {
		var opName = lname(el);
		var node = {
			op: opName,
			id: '',
			metrics: {
				estRows: null, actRows: null,
				estLio: null,  actLio: null,
				estPio: null,  actPio: null,
				estRowSz: null, actRowSz: null,
				estIo: null, estCpu: null, subtreeCost: null
			},
			props: {},
			isTableAccess: false,
			children: []
		};

		var kids = childElements(el);
		for (var i = 0; i < kids.length; i++) {
			var kid = kids[i];
			var tag = lname(kid);
			if (tag === 'VA') {
				node.id = trimStr(kid.textContent);
				node.props.va = node.id;
			} else if (tag === 'est') {
				parseAseEstAct(kid, node.metrics, 'est');
			} else if (tag === 'act') {
				parseAseEstAct(kid, node.metrics, 'act');
			} else if (tag === 'indName' || tag === 'indexName') {
				node.props.indexName = trimStr(kid.textContent);
			} else if (tag === 'wtObjName') {
				node.props.objName = trimStr(kid.textContent);
			} else if (tag === 'WorkTable') {
				var wt = childText(kid, 'wtObjName');
				if (wt) node.props.workTable = wt;
			} else if (tag === 'perKey') {
				var kc = childText(kid, 'keyCol');
				var ko = childText(kid, 'keyOrder');
				var ks = [kc, ko].filter(Boolean).join(' ');
				if (ks) node.props.keys = node.props.keys ? (node.props.keys + ', ' + ks) : ks;
			} else if (ASE_PROPERTY_TAGS.hasOwnProperty(tag)) {
				node.props[tag] = trimStr(kid.textContent);
			} else {
				node.children.push(buildAseNode(kid));
			}
		}

		if (/^StoreIndex$/i.test(opName)) {
			var wtName = node.props.objName || '';
			for (var wi = 0; wi < node.children.length && !wtName; wi++) {
				var koName = node.children[wi].props.objName || '';
				if (/^Work\s*Table$/i.test(node.children[wi].op) && koName) wtName = koName;
				else if (koName && /^Worktable/i.test(koName)) wtName = koName;
			}
			node.props.reformatWorktable = wtName || 'Worktable';
		}

		var isScanOp = /^(TableScan|IndexScan|OrScan|Scan)$/i.test(opName) || !!node.props.scanType;
		if (isScanOp && node.props.objName && !/^Worktable/i.test(node.props.objName)) {
			node.isTableAccess = true;
		}
		return node;
	}

	function parseAseParams(planEl) {
		var map = {};
		var order = [];

		function readList(containerName, bucket) {
			var container = firstChildByName(planEl, containerName);
			if (!container) return;
			var pEls = childrenByName(container, 'parameter');
			for (var i = 0; i < pEls.length; i++) {
				var pe = pEls[i];
				var pName = childText(pe, 'name');
				var pNum  = childText(pe, 'number');
				var pType = childText(pe, 'type');
				var pVal  = childText(pe, 'value');
				var key   = pName ? pName : ('?' + (pNum || (i + 1)));
				if (!map[key]) {
					map[key] = { name: key, number: pNum || String(i + 1), type: pType, compileValue: null, execValue: null };
					order.push(key);
				}
				if (pType && !map[key].type) map[key].type = pType;
				if (bucket === 'compile') map[key].compileValue = pVal;
				else                      map[key].execValue    = pVal;
			}
		}

		readList('compileParameters', 'compile');
		readList('execParameters', 'exec');
		return order.map(function (k) { return map[k]; });
	}

	function extractAsePlanElementRawSlice(cleanXml, planIndexInDoc) {
		if (!cleanXml) return '';
		var headerEnd = cleanXml.search(/<plan(?:\s|>)/i);
		var header = headerEnd >= 0 ? cleanXml.slice(0, headerEnd).trim() : '<query>';
		var matches = cleanXml.match(/<plan(?:\s[^>]*)?>[\s\S]*?<\/plan>/gi);
		if (!matches || planIndexInDoc < 0 || planIndexInDoc >= matches.length) return cleanXml;
		return header + '\n\t' + matches[planIndexInDoc] + '\n</query>';
	}

	function parseSingleAsePlanElement(planEl, docRoot, rawXmlSlice, meta) {
		meta = meta || {};
		var opTreeEl = firstChildByName(planEl, 'opTree');
		if (!opTreeEl) return null;

		var opKids = childElements(opTreeEl);
		var rootEl = null;
		for (var i = 0; i < opKids.length; i++) {
			if (!ASE_PROPERTY_TAGS.hasOwnProperty(lname(opKids[i]))) {
				rootEl = opKids[i];
				break;
			}
		}
		if (!rootEl) return null;

		var rootNode = buildAseNode(rootEl);
		var sig = computeSignaturesAndStats(rootNode, 'ase');

		var planId = childText(planEl, 'planId') || trimStr(meta.planId || '');
		var execCount = numOrNull(childText(planEl, 'execCount'));
		var avgTimeUs = numOrNull(childText(planEl, 'avgTime'));
		var maxTimeUs = numOrNull(childText(planEl, 'maxTime'));
		var avgPreUs  = numOrNull(childText(planEl, 'avgPreQueryTime'));
		var maxPreUs  = numOrNull(childText(planEl, 'maxPreQueryTime'));
		var avgExecUs = numOrNull(childText(planEl, 'avgExecTime'));
		var maxExecUs = numOrNull(childText(planEl, 'maxExecTime'));
		var totalTimeUs = (execCount !== null && avgTimeUs !== null) ? (execCount * avgTimeUs) : 0;

		var estEl = firstChildByName(opTreeEl, 'est');
		var actEl = firstChildByName(opTreeEl, 'act');
		var estTotalLio = estEl ? numOrNull(childText(estEl, 'totalLio')) : null;
		var estTotalPio = estEl ? numOrNull(childText(estEl, 'totalPio')) : null;
		var actTotalLio = actEl ? numOrNull(childText(actEl, 'totalLio')) : null;
		var actTotalPio = actEl ? numOrNull(childText(actEl, 'totalPio')) : null;

		// Sum operator-level est/act LIO if <opTree><est><totalLio> isn't present
		if (estTotalLio === null) {
			var sumEstLio = 0, anyEstLio = false;
			sig.ops.forEach(function (o) {
				if (o.metrics.estLio !== null) { sumEstLio += o.metrics.estLio; anyEstLio = true; }
			});
			if (anyEstLio) estTotalLio = sumEstLio;
		}
		if (estTotalPio === null) {
			var sumEstPio = 0, anyEstPio = false;
			sig.ops.forEach(function (o) {
				if (o.metrics.estPio !== null) { sumEstPio += o.metrics.estPio; anyEstPio = true; }
			});
			if (anyEstPio) estTotalPio = sumEstPio;
		}
		if (actTotalLio === null) {
			var sumActLio = 0, anyActLio = false;
			sig.ops.forEach(function (o) {
				if (o.metrics.actLio !== null) { sumActLio += o.metrics.actLio; anyActLio = true; }
			});
			if (anyActLio) actTotalLio = sumActLio;
		}
		if (actTotalPio === null) {
			var sumActPio = 0, anyActPio = false;
			sig.ops.forEach(function (o) {
				if (o.metrics.actPio !== null) { sumActPio += o.metrics.actPio; anyActPio = true; }
			});
			if (anyActPio) actTotalPio = sumActPio;
		}

		var params = parseAseParams(planEl);
		var paramSig = params.map(function (p) { return p.name + '=' + (p.compileValue !== null ? p.compileValue : ''); }).join(';');

		return {
			vendor: 'ase',
			id: planId || trimStr(meta.planKey || ''),
			planKey: trimStr(meta.planKey || (planId ? ('planId=' + planId) : '')),
			label: trimStr(meta.label || ''),
			source: trimStr(meta.source || ''),
			sampleTime: trimStr(meta.sampleTime || ''),
			metrics: {
				execCount: execCount,
				avgTimeUs: avgTimeUs,
				maxTimeUs: maxTimeUs,
				totalTimeUs: totalTimeUs,
				avgPreQueryTimeUs: avgPreUs,
				maxPreQueryTimeUs: maxPreUs,
				avgExecTimeUs: avgExecUs,
				maxExecTimeUs: maxExecUs,
				estTotalLio: estTotalLio,
				estTotalPio: estTotalPio,
				actTotalLio: actTotalLio,
				actTotalPio: actTotalPio,
				estRootRows: rootNode.metrics.estRows,
				actRootRows: rootNode.metrics.actRows,
				planStatus: childText(planEl, 'planStatus') || trimStr(meta.planStatus || ''),
				planSharing: childText(planEl, 'planSharing') || trimStr(meta.planSharing || ''),
				obsAvgMs: numOrNull(meta.obsAvgMs),
				obsExecs: numOrNull(meta.obsExecs),
				obsAvgLio: numOrNull(meta.obsAvgLio)
			},
			counts: sig.counts,
			root: rootNode,
			ops: sig.ops,
			tableAccesses: sig.tableAccesses,
			params: params,
			warnings: [],
			missingIndexes: [],
			shapeKey: sig.shapeKey,
			topologyKey: sig.topologyKey,
			estSignature: sig.estSignature,
			paramSignature: paramSig,
			rawXml: rawXmlSlice || ''
		};
	}

	function parseAseMultiPlanXml(xmlString, meta) {
		meta = meta || {};
		var cleanXml = extractAseXmlText(xmlString);
		if (!cleanXml) return [];
		var doc = parseXmlDocument(cleanXml);
		if (!doc || !doc.documentElement) return [];

		var planEls = descendantsByName(doc.documentElement, 'plan');
		var out = [];
		if (planEls.length > 0) {
			for (var i = 0; i < planEls.length; i++) {
				var slice = extractAsePlanElementRawSlice(cleanXml, i);
				var p = parseSingleAsePlanElement(planEls[i], doc.documentElement, slice, meta);
				if (p) {
					p._origIndex = i;
					out.push(p);
				}
			}
			// Match AseShowplan.parseXml() default order: worst totalTimeUs first
			if (!meta.preserveOrder) {
				out.sort(function (a, b) {
					var diff = (b.metrics.totalTimeUs || 0) - (a.metrics.totalTimeUs || 0);
					return diff !== 0 ? diff : (a._origIndex - b._origIndex);
				});
			}
		} else {
			// Direct <opTree> (showplan_in_xml(-1))
			var opTrees = descendantsByName(doc.documentElement, 'opTree');
			for (var j = 0; j < opTrees.length; j++) {
				var fakeWrapper = { childNodes: [opTrees[j]] };
				var dp = parseSingleAsePlanElement(fakeWrapper, doc.documentElement, cleanXml, meta);
				if (dp) out.push(dp);
			}
		}
		return out;
	}

	function parseAsePlanXml(xmlString, meta) {
		var list = parseAseMultiPlanXml(xmlString, Object.assign({}, meta || {}, { preserveOrder: true }));
		return list.length > 0 ? list[0] : null;
	}

	// =========================================================================
	// SQL Server ShowPlanXML Parser
	// =========================================================================

	function ownDescendantsByName(el, name, stopTag) {
		var out = [];
		if (!el) return out;
		(function walk(e, isRoot) {
			var tag = lname(e);
			if (!isRoot && stopTag && tag === stopTag) return;
			if (!isRoot && tag === name) out.push(e);
			var kids = childElements(e);
			for (var i = 0; i < kids.length; i++) walk(kids[i], false);
		})(el, true);
		return out;
	}

	function directChildRelOps(relOpEl) {
		var out = [];
		(function walk(e, isRoot) {
			var kids = childElements(e);
			for (var i = 0; i < kids.length; i++) {
				var k = kids[i];
				if (lname(k) === 'RelOp') {
					out.push(k);
				} else {
					walk(k, false);
				}
			}
		})(relOpEl, true);
		return out;
	}

	function stripBrackets(s) {
		return trimStr(s).replace(/^\[|\]$/g, '');
	}

	function collectSqlServerWarnings(el, sink) {
		if (!el) return;
		var warnEls = ownDescendantsByName(el, 'Warnings', 'RelOp');
		for (var i = 0; i < warnEls.length; i++) {
			var w = warnEls[i];
			if (attrStr(w, 'NoJoinPredicate') === '1' || attrStr(w, 'NoJoinPredicate') === 'true') {
				sink.push('NoJoinPredicate');
			}
			if (attrStr(w, 'SpatialGuess') === '1') sink.push('SpatialGuess');
			if (attrStr(w, 'FullUpdateForOnlineIndexBuild') === '1') sink.push('FullUpdateForOnlineIndexBuild');
			var kids = childElements(w);
			for (var j = 0; j < kids.length; j++) {
				var k = kids[j];
				var tag = lname(k);
				if (tag === 'PlanAffectingConvert') {
					sink.push('Convert(' + (attrStr(k, 'ConvertIssue') || 'Implicit') + ')');
				} else if (tag === 'SpillToTempDb') {
					var lvl = attrStr(k, 'SpillLevel');
					sink.push('SpillToTempDb' + (lvl ? '(L' + lvl + ')' : ''));
				} else if (tag === 'SortSpillDetails' || tag === 'HashSpillDetails') {
					var pages = attrStr(k, 'WritesToTempDb');
					sink.push(tag.replace(/Details$/, '') + (pages ? '(' + pages + 'pg)' : ''));
				} else if (tag === 'ColumnsWithNoStatistics') {
					sink.push('ColumnsWithNoStatistics');
				} else if (tag === 'MemoryGrantWarning') {
					sink.push('MemoryGrant(' + (attrStr(k, 'GrantWarningKind') || 'Warning') + ')');
				} else if (tag === 'Wait') {
					sink.push('Wait(' + (attrStr(k, 'WaitType') || '') + ')');
				} else {
					sink.push(tag);
				}
			}
		}
	}

	function buildSqlServerNode(relOpEl, planWarnings) {
		var physOp = attrStr(relOpEl, 'PhysicalOp') || 'RelOp';
		var logOp  = attrStr(relOpEl, 'LogicalOp');
		var node = {
			op: physOp,
			id: attrStr(relOpEl, 'NodeId'),
			metrics: {
				estRows: numOrNull(attrStr(relOpEl, 'EstimateRows')),
				actRows: null,
				estLio: null,
				actLio: null,
				estPio: null,
				actPio: null,
				estRowSz: numOrNull(attrStr(relOpEl, 'AvgRowSize')),
				actRowSz: null,
				estIo: numOrNull(attrStr(relOpEl, 'EstimateIO')),
				estCpu: numOrNull(attrStr(relOpEl, 'EstimateCPU')),
				subtreeCost: numOrNull(attrStr(relOpEl, 'EstimatedTotalSubtreeCost'))
			},
			props: {
				nodeId: attrStr(relOpEl, 'NodeId'),
				logicalOp: logOp,
				parallel: (attrStr(relOpEl, 'Parallel') === '1' || attrStr(relOpEl, 'Parallel') === 'true') ? '1' : '',
				execMode: attrStr(relOpEl, 'EstimatedExecutionMode')
			},
			isTableAccess: false,
			children: []
		};

		// Runtime counters (Actual execution plans)
		var rti = firstChildByName(relOpEl, 'RunTimeInformation');
		if (rti) {
			var threads = childrenByName(rti, 'RunTimeCountersPerThread');
			var sumRows = 0, anyRows = false;
			var sumLio  = 0, anyLio  = false;
			var sumPio  = 0, anyPio  = false;
			for (var ti = 0; ti < threads.length; ti++) {
				var tr = numOrNull(attrStr(threads[ti], 'ActualRows'));
				var tl = numOrNull(attrStr(threads[ti], 'ActualLogicalReads'));
				var tp = numOrNull(attrStr(threads[ti], 'ActualPhysicalReads'));
				if (tr !== null) { sumRows += tr; anyRows = true; }
				if (tl !== null) { sumLio  += tl; anyLio  = true; }
				if (tp !== null) { sumPio  += tp; anyPio  = true; }
			}
			if (anyRows) node.metrics.actRows = sumRows;
			if (anyLio)  node.metrics.actLio  = sumLio;
			if (anyPio)  node.metrics.actPio  = sumPio;
		}

		// Operator-specific body & Object (strictly NOT descending into child RelOps!)
		var objs = ownDescendantsByName(relOpEl, 'Object', 'RelOp');
		if (objs.length > 0) {
			var obj = objs[0];
			var schema = stripBrackets(attrStr(obj, 'Schema'));
			var table  = stripBrackets(attrStr(obj, 'Table'));
			var idx    = stripBrackets(attrStr(obj, 'Index'));
			var alias  = stripBrackets(attrStr(obj, 'Alias'));
			node.props.objName   = (schema && table) ? (schema + '.' + table) : (table || '');
			node.props.corrName  = alias;
			node.props.indexName = idx;
			node.props.indexKind = attrStr(obj, 'IndexKind');
			node.props.storage   = attrStr(obj, 'Storage');
		}

		var bodyKids = childElements(relOpEl);
		for (var bi = 0; bi < bodyKids.length; bi++) {
			var bTag = lname(bodyKids[bi]);
			if (bTag === 'IndexScan' || bTag === 'TableScan' || bTag === 'Update' || bTag === 'DeletedScan' || bTag === 'InsertedScan') {
				var ord = attrStr(bodyKids[bi], 'Ordered');
				var lkp = attrStr(bodyKids[bi], 'Lookup');
				var dir = attrStr(bodyKids[bi], 'ScanDirection');
				var fi  = attrStr(bodyKids[bi], 'ForcedIndex');
				var st  = attrStr(bodyKids[bi], 'Storage');
				if (ord) node.props.ordered     = (ord === '1' || ord === 'true') ? 'Ordered' : 'Unordered';
				if (lkp === '1' || lkp === 'true') node.props.lookup = 'Lookup';
				if (dir) node.props.scanOrder   = dir;
				if (fi === '1' || fi === 'true') node.props.forcedIndex = 'Forced';
				if (st && !node.props.storage) node.props.storage = st;
				node.props.scanType = physOp;
			} else if (bTag === 'Sort') {
				if (attrStr(bodyKids[bi], 'Distinct') === '1') node.props.sortType = 'Distinct';
			} else if (bTag === 'NestedLoops' || bTag === 'Hash' || bTag === 'Merge') {
				node.props.joinType = logOp || physOp;
			}
		}

		collectSqlServerWarnings(relOpEl, planWarnings);

		var isScanOrSeek = /scan|seek|lookup/i.test(physOp);
		if (isScanOrSeek && node.props.objName) {
			node.isTableAccess = true;
		}

		var subRelOps = directChildRelOps(relOpEl);
		for (var ci = 0; ci < subRelOps.length; ci++) {
			node.children.push(buildSqlServerNode(subRelOps[ci], planWarnings));
		}
		return node;
	}

	function pickBestSqlServerStatement(docRoot, meta) {
		var allStmts = descendantsByName(docRoot, 'StmtSimple');
		var candidates = [];
		for (var i = 0; i < allStmts.length; i++) {
			var qp = firstChildByName(allStmts[i], 'QueryPlan');
			if (qp) candidates.push({ stmt: allStmts[i], qp: qp });
		}
		// Fallback: any <QueryPlan> anywhere (e.g. inside StmtCond)
		if (candidates.length === 0) {
			var qps = descendantsByName(docRoot, 'QueryPlan');
			for (var j = 0; j < qps.length; j++) {
				candidates.push({ stmt: qps[j].parentNode, qp: qps[j] });
			}
		}
		if (candidates.length === 0) return null;
		if (candidates.length === 1) return candidates[0];

		var wantHash = trimStr(meta.queryHash || '').toLowerCase();
		if (wantHash) {
			for (var h = 0; h < candidates.length; h++) {
				if (attrStr(candidates[h].stmt, 'QueryHash').toLowerCase() === wantHash) return candidates[h];
			}
		}

		var wantSql = trimStr(meta.sqlText || '').replace(/\s+/g, ' ').toLowerCase().slice(0, 120);
		if (wantSql && wantSql.length >= 16) {
			for (var s = 0; s < candidates.length; s++) {
				var stTxt = attrStr(candidates[s].stmt, 'StatementText').replace(/\s+/g, ' ').toLowerCase();
				if (stTxt.indexOf(wantSql.slice(0, 60)) >= 0) return candidates[s];
			}
		}

		// Default: highest StatementSubTreeCost (tie-break by most RelOps)
		candidates.sort(function (a, b) {
			var ca = numOrNull(attrStr(a.stmt, 'StatementSubTreeCost')) || 0;
			var cb = numOrNull(attrStr(b.stmt, 'StatementSubTreeCost')) || 0;
			if (cb !== ca) return cb - ca;
			return descendantsByName(b.qp, 'RelOp').length - descendantsByName(a.qp, 'RelOp').length;
		});
		return candidates[0];
	}

	function parseSqlServerPlanXml(xmlString, meta) {
		meta = meta || {};
		if (!xmlString || typeof xmlString !== 'string') return null;
		var doc = parseXmlDocument(xmlString);
		if (!doc || !doc.documentElement) return null;

		var picked = pickBestSqlServerStatement(doc.documentElement, meta);
		if (!picked || !picked.qp) return null;

		var stmt = picked.stmt;
		var qp   = picked.qp;
		var rootRelOp = firstChildByName(qp, 'RelOp');
		if (!rootRelOp) {
			var allRel = descendantsByName(qp, 'RelOp');
			if (!allRel.length) return null;
			rootRelOp = allRel[0];
		}

		var warnings = [];
		collectSqlServerWarnings(qp, warnings);
		var rootNode = buildSqlServerNode(rootRelOp, warnings);
		// Deduplicate warnings while preserving order
		var uniqWarn = [];
		warnings.forEach(function (w) { if (uniqWarn.indexOf(w) < 0) uniqWarn.push(w); });

		var sig = computeSignaturesAndStats(rootNode, 'sqlserver');

		// MemoryGrantInfo
		var mgi = firstChildByName(qp, 'MemoryGrantInfo');
		var grantedMemKb = mgi ? numOrNull(attrStr(mgi, 'GrantedMemory')) : null;
		var maxUsedMemKb = mgi ? numOrNull(attrStr(mgi, 'MaxUsedMemory')) : null;
		var desiredMemKb = mgi ? (numOrNull(attrStr(mgi, 'DesiredMemory')) || numOrNull(attrStr(mgi, 'SerialDesiredMemory'))) : null;

		// MissingIndexes
		var missingIndexes = [];
		var miGroups = descendantsByName(qp, 'MissingIndexGroup');
		for (var mi = 0; mi < miGroups.length; mi++) {
			var imp = numOrNull(attrStr(miGroups[mi], 'Impact'));
			var miEl = firstChildByName(miGroups[mi], 'MissingIndex');
			var tbl = miEl ? (stripBrackets(attrStr(miEl, 'Schema')) + '.' + stripBrackets(attrStr(miEl, 'Table'))).replace(/^\./, '') : '';
			missingIndexes.push({ table: tbl, impact: imp });
		}

		// ParameterList
		var params = [];
		var paramListEl = firstChildByName(qp, 'ParameterList');
		if (paramListEl) {
			var colRefs = childrenByName(paramListEl, 'ColumnReference');
			for (var pi = 0; pi < colRefs.length; pi++) {
				var cr = colRefs[pi];
				params.push({
					name: attrStr(cr, 'Column') || ('@p' + (pi + 1)),
					number: String(pi + 1),
					type: attrStr(cr, 'ParameterDataType'),
					compileValue: cr.hasAttribute && cr.hasAttribute('ParameterCompiledValue') ? attrStr(cr, 'ParameterCompiledValue') : null,
					execValue:    cr.hasAttribute && cr.hasAttribute('ParameterRuntimeValue')  ? attrStr(cr, 'ParameterRuntimeValue')  : null
				});
			}
		}
		var paramSig = params.map(function (p) { return p.name + '=' + (p.compileValue !== null ? p.compileValue : ''); }).join(';');

		var subTreeCost = numOrNull(attrStr(stmt, 'StatementSubTreeCost'));
		if (subTreeCost === null) subTreeCost = rootNode.metrics.subtreeCost;
		var estRows = numOrNull(attrStr(stmt, 'StatementEstRows'));
		if (estRows === null) estRows = rootNode.metrics.estRows;

		var planHash = attrStr(stmt, 'QueryPlanHash');
		var id = trimStr(meta.planId || meta.planKey || planHash || '');

		return {
			vendor: 'sqlserver',
			id: id,
			planKey: trimStr(meta.planKey || id),
			label: trimStr(meta.label || ''),
			source: trimStr(meta.source || ''),
			sampleTime: trimStr(meta.sampleTime || ''),
			metrics: {
				subTreeCost: subTreeCost,
				estRows: estRows,
				actRows: rootNode.metrics.actRows,
				compileTimeMs: numOrNull(attrStr(qp, 'CompileTime')),
				compileCpuMs: numOrNull(attrStr(qp, 'CompileCPU')),
				compileMemKb: numOrNull(attrStr(qp, 'CompileMemory')),
				cachedPlanSizeKb: numOrNull(attrStr(qp, 'CachedPlanSize')),
				dop: numOrNull(attrStr(qp, 'DegreeOfParallelism')),
				nonParallelReason: attrStr(qp, 'NonParallelPlanReason'),
				grantedMemKb: grantedMemKb,
				maxUsedMemKb: maxUsedMemKb,
				desiredMemKb: desiredMemKb,
				optmLevel: attrStr(stmt, 'StatementOptmLevel'),
				earlyAbortReason: attrStr(stmt, 'StatementOptmEarlyAbortReason'),
				ceVersion: attrStr(stmt, 'CardinalityEstimationModelVersion'),
				queryPlanHash: planHash,
				warningCount: uniqWarn.length,
				missingIndexCount: missingIndexes.length,
				obsAvgMs: numOrNull(meta.obsAvgMs),
				obsExecs: numOrNull(meta.obsExecs),
				obsAvgLio: numOrNull(meta.obsAvgLio)
			},
			counts: sig.counts,
			root: rootNode,
			ops: sig.ops,
			tableAccesses: sig.tableAccesses,
			params: params,
			warnings: uniqWarn,
			missingIndexes: missingIndexes,
			shapeKey: sig.shapeKey,
			topologyKey: sig.topologyKey,
			estSignature: sig.estSignature,
			paramSignature: paramSig,
			rawXml: xmlString
		};
	}

	// =========================================================================
	// Level 1: analyzePlans(vendor, planEntries)
	// =========================================================================

	function planSpeedMetric(p) {
		if (!p || !p.metrics) return null;
		if (p.metrics.obsAvgMs !== null && p.metrics.obsAvgMs !== undefined) return p.metrics.obsAvgMs;
		if (p.vendor === 'ase' && p.metrics.avgTimeUs !== null && p.metrics.avgTimeUs !== undefined) return p.metrics.avgTimeUs / 1000.0;
		if (p.vendor === 'sqlserver' && p.metrics.subTreeCost !== null && p.metrics.subTreeCost !== undefined) return p.metrics.subTreeCost;
		if (p.metrics.estTotalLio !== null && p.metrics.estTotalLio !== undefined) return p.metrics.estTotalLio;
		return null;
	}

	function analyzePlans(vendor, planEntries) {
		var vKey = String(vendor || '').toLowerCase();
		if (vKey.indexOf('ase') >= 0 || vKey.indexOf('sybase') >= 0) vKey = 'ase';
		else if (vKey.indexOf('sql') >= 0 || vKey.indexOf('mssql') >= 0) vKey = 'sqlserver';

		var entries = Array.isArray(planEntries) ? planEntries : [];
		var plans = [];

		for (var i = 0; i < entries.length; i++) {
			var item = entries[i];
			var parsed = null;
			if (item && item.root && item.shapeKey) {
				parsed = item;
			} else if (item && typeof item.planText === 'string') {
				parsed = (vKey === 'ase')
					? parseAsePlanXml(item.planText, item)
					: (vKey === 'sqlserver' ? parseSqlServerPlanXml(item.planText, item) : null);
			} else if (typeof item === 'string') {
				parsed = (vKey === 'ase')
					? parseAsePlanXml(item, {})
					: (vKey === 'sqlserver' ? parseSqlServerPlanXml(item, {}) : null);
			}
			if (parsed) {
				parsed.entryIndex = i;
				if (item && item.label && !parsed.label) parsed.label = item.label;
				if (item && item.planId && !parsed.id)   parsed.id    = String(item.planId);
				if (item && item.planKey && !parsed.planKey) parsed.planKey = String(item.planKey);
				if (item && item.obsAvgMs  !== undefined && parsed.metrics.obsAvgMs  === null) parsed.metrics.obsAvgMs  = numOrNull(item.obsAvgMs);
				if (item && item.obsExecs  !== undefined && parsed.metrics.obsExecs  === null) parsed.metrics.obsExecs  = numOrNull(item.obsExecs);
				if (item && item.obsAvgLio !== undefined && parsed.metrics.obsAvgLio === null) parsed.metrics.obsAvgLio = numOrNull(item.obsAvgLio);
			}
			plans.push(parsed);
		}

		// Assign shape letters [A], [B], ... in order of first appearance
		var shapeMap = {};
		var shapeOrder = [];
		var topoSet = {};
		var estSet = {};
		var paramSet = {};
		var validIndices = [];

		for (var j = 0; j < plans.length; j++) {
			var p = plans[j];
			if (!p) continue;
			validIndices.push(j);
			if (!shapeMap.hasOwnProperty(p.shapeKey)) {
				var letter = shapeLetter(shapeOrder.length);
				shapeMap[p.shapeKey] = letter;
				shapeOrder.push(p.shapeKey);
			}
			p.shapeLetter = shapeMap[p.shapeKey];
			topoSet[p.topologyKey] = true;
			estSet[p.estSignature] = true;
			if (p.paramSignature) paramSet[p.paramSignature] = true;
		}

		var shapeCount = shapeOrder.length;
		var topoCount  = Object.keys(topoSet).length;
		var estCount   = Object.keys(estSet).length;
		var paramCount = Object.keys(paramSet).length;

		// Default pair selection:
		//   1. Different shapes first (fastest plan overall vs slowest plan of a different shape)
		//   2. Otherwise Fastest vs Slowest (by speed metric -> maxPreQueryTimeUs -> estTotalLio)
		var defaultPair = [0, validIndices.length > 1 ? validIndices[1] : 0];
		if (validIndices.length >= 2) {
			if (shapeCount > 1) {
				// Find fastest plan (or index 0 if no timing) and slowest plan of a DIFFERENT shape
				var sortedBySpeed = validIndices.slice().sort(function (ia, ib) {
					var sa = planSpeedMetric(plans[ia]);
					var sb = planSpeedMetric(plans[ib]);
					if (sa === null && sb === null) return ia - ib;
					if (sa === null) return 1;
					if (sb === null) return -1;
					return sa - sb;
				});
				var bestA = sortedBySpeed[0];
				var shapeA = plans[bestA].shapeLetter;
				var diffShapeCands = sortedBySpeed.filter(function (idx) { return plans[idx].shapeLetter !== shapeA; });
				var bestB = diffShapeCands[diffShapeCands.length - 1]; // slowest among different shapes
				defaultPair = [bestA, bestB];
			} else {
				// All same shape -> Fastest vs Slowest
				var metricFn = function (idx) { return planSpeedMetric(plans[idx]); };
				var vals = validIndices.map(metricFn);
				var allSameSpeed = vals.every(function (v) { return v === null || v === vals[0]; });
				if (allSameSpeed && vKey === 'ase') {
					metricFn = function (idx) { return plans[idx].metrics.maxPreQueryTimeUs; };
				}
				var byMetric = validIndices.slice().sort(function (ia, ib) {
					var ma = metricFn(ia), mb = metricFn(ib);
					if (ma === null && mb === null) return ia - ib;
					if (ma === null) return 1;
					if (mb === null) return -1;
					return ma - mb;
				});
				defaultPair = [byMetric[0], byMetric[byMetric.length - 1]];
				if (defaultPair[0] === defaultPair[1]) defaultPair = [validIndices[0], validIndices[1]];
			}
		}

		// Level 1 verdict
		var verdict = 'same_identical';
		var verdictLevel = 'ok';
		var verdictLabel = '';
		var verdictTip = '';
		var n = validIndices.length;

		if (n < 2) {
			verdict = 'single';
			verdictLevel = 'ok';
			verdictLabel = n === 1 ? '1 plan' : 'No parseable XML plans';
			verdictTip = verdictLabel;
		} else if (shapeCount > 1) {
			verdict = 'different_shapes';
			verdictLevel = 'warn';
			verdictLabel = shapeCount + ' distinct shapes';
			var sampleDiff = compareNormalizedPlans(plans[defaultPair[0]], plans[defaultPair[1]]);
			verdictTip = shapeCount + ' structurally distinct execution plan shapes detected across ' + n + ' plans'
				+ (topoCount === 1 ? ' (same join/scan topology, different I/O or coverage strategy)' : '')
				+ (sampleDiff && sampleDiff.verdictBullets.length ? ' — ' + sampleDiff.verdictBullets[0] : '');
		} else if (estCount > 1) {
			verdict = 'same_estimates';
			verdictLevel = 'info';
			verdictLabel = 'Same structure \u00b7 estimates differ';
			verdictTip = 'All ' + n + ' plans have the same operator tree, tables, and indexes (Shape [A]), but cardinality/cost estimates differ (e.g. different compile parameters or stats).';
		} else if (paramCount > 1) {
			verdict = 'same_params';
			verdictLevel = 'info';
			verdictLabel = 'Same structure \u00b7 params differ';
			verdictTip = 'All ' + n + ' plans share identical structure and estimates (Shape [A]), compiled with different parameter values.';
		} else {
			verdict = 'same_identical';
			verdictLevel = 'ok';
			verdictLabel = 'Same structure (' + n + ' copies)';
			verdictTip = 'All ' + n + ' plans have the exact same operator tree, table access paths, and estimates (Shape [A]) — e.g. concurrent statement-cache copies.';
		}

		return {
			vendor: vKey,
			plans: plans,
			validCount: n,
			shapeCount: shapeCount,
			topologyCount: topoCount,
			estCount: estCount,
			paramCount: paramCount,
			verdict: verdict,
			verdictLevel: verdictLevel,
			verdictLabel: verdictLabel,
			verdictTip: verdictTip,
			defaultPair: defaultPair
		};
	}

	// =========================================================================
	// Level 2: compareNormalizedPlans(planA, planB)
	// =========================================================================

	function compareTableAccesses(planA, planB) {
		var listA = planA.tableAccesses || [];
		var listB = planB.tableAccesses || [];

		// Assign stable matching keys: table + alias + occurrence#
		function keyAll(list) {
			var seen = {};
			return list.map(function (t, idx) {
				var base = (t.tableName || '?').toLowerCase() + '|' + (t.alias || '').toLowerCase();
				seen[base] = (seen[base] || 0) + 1;
				return { key: base + '#' + seen[base], item: t, order: idx + 1 };
			});
		}

		var kA = keyAll(listA);
		var kB = keyAll(listB);
		var mapB = {};
		kB.forEach(function (e) { mapB[e.key] = e; });

		var rows = [];
		var matchedB = {};

		kA.forEach(function (e) {
			var mB = mapB[e.key] || null;
			if (mB) matchedB[e.key] = true;
			rows.push(buildTableDiffRow(e.key, e.item, mB ? mB.item : null, e.order, mB ? mB.order : null));
		});
		kB.forEach(function (e) {
			if (!matchedB[e.key]) {
				rows.push(buildTableDiffRow(e.key, null, e.item, null, e.order));
			}
		});
		return rows;
	}

	function buildTableDiffRow(key, a, b, orderA, orderB) {
		var tableName = (a && a.tableName) || (b && b.tableName) || '?';
		var alias     = (a && a.alias)     || (b && b.alias)     || '';
		if (!a) {
			return { key: key, tableName: tableName, alias: alias, a: null, b: b, orderA: null, orderB: orderB, status: 'added', changes: ['Table scan/seek added in Plan B (#' + orderB + ')'], estChanges: [] };
		}
		if (!b) {
			return { key: key, tableName: tableName, alias: alias, a: a, b: null, orderA: orderA, orderB: null, status: 'removed', changes: ['Table access removed in Plan B (was #' + orderA + ')'], estChanges: [] };
		}

		var changes = [];
		var estChanges = [];

		if (orderA !== null && orderB !== null && orderA !== orderB) {
			changes.push('Join/scan order: #' + orderA + ' \u2192 #' + orderB);
		}
		if (a.op !== b.op || a.scanType !== b.scanType) {
			changes.push(a.op + ' \u2192 ' + b.op);
		}
		if ((a.indexName || '') !== (b.indexName || '')) {
			changes.push('Index: ' + (a.indexName || '(none)') + ' \u2192 ' + (b.indexName || '(none)'));
		}
		if ((a.coverage || '') !== (b.coverage || '')) {
			changes.push((a.coverage || '-') + ' \u2192 ' + (b.coverage || '-'));
		}
		if ((a.positioning || '') !== (b.positioning || '')) {
			changes.push('Pos: ' + (a.positioning || '-') + ' \u2192 ' + (b.positioning || '-'));
		}
		if ((a.scanOrder || '') !== (b.scanOrder || '')) {
			changes.push('Order: ' + (a.scanOrder || '-') + ' \u2192 ' + (b.scanOrder || '-'));
		}
		if ((a.ioSizeKb || '') !== (b.ioSizeKb || '')) {
			changes.push('I/O: ' + (a.ioSizeKb ? a.ioSizeKb + 'KB' : '-') + ' \u2192 ' + (b.ioSizeKb ? b.ioSizeKb + 'KB' : '-'));
		}
		if ((a.bufRepl || '') !== (b.bufRepl || '')) {
			changes.push('Buf: ' + (a.bufRepl || '-') + ' \u2192 ' + (b.bufRepl || '-'));
		}
		if ((a.ordered || '') !== (b.ordered || '')) {
			changes.push((a.ordered || '-') + ' \u2192 ' + (b.ordered || '-'));
		}
		if ((a.lookup || '') !== (b.lookup || '')) {
			changes.push(b.lookup ? 'Key Lookup added' : 'Key Lookup removed');
		}
		if ((a.keys || '') !== (b.keys || '')) {
			changes.push('Keys changed');
		}

		if (ratioSignificant(a.estRows, b.estRows, 1.25, 1)) {
			estChanges.push('EstRows: ' + fmtNum(a.estRows) + ' \u2192 ' + fmtNum(b.estRows));
		}
		if (ratioSignificant(a.estLio, b.estLio, 1.25, 2)) {
			estChanges.push('EstLIO: ' + fmtNum(a.estLio) + ' \u2192 ' + fmtNum(b.estLio));
		}
		if (ratioSignificant(a.actLio, b.actLio, 1.25, 2)) {
			estChanges.push('ActLIO: ' + fmtNum(a.actLio) + ' \u2192 ' + fmtNum(b.actLio));
		}
		if (ratioSignificant(a.subtreeCost, b.subtreeCost, 1.25, 0.01)) {
			estChanges.push('Cost: ' + fmtCost(a.subtreeCost) + ' \u2192 ' + fmtCost(b.subtreeCost));
		}

		var status = changes.length > 0 ? 'changed' : (estChanges.length > 0 ? 'est_only' : 'same');
		return {
			key: key,
			tableName: tableName,
			alias: alias,
			a: a,
			b: b,
			orderA: orderA,
			orderB: orderB,
			status: status,
			changes: changes,
			estChanges: estChanges
		};
	}

	function isScanOp(op) {
		return /scan|seek|lookup/i.test(op || '');
	}

	function isJoinOp(op) {
		return /join|nested loops|hash match/i.test(op || '');
	}

	function subtreeTableSignature(node) {
		var out = [];
		(function walk(n) {
			if (!n) return;
			if (n.props && n.props.objName) out.push(n.props.objName.toLowerCase() + (n.props.corrName ? ':' + n.props.corrName.toLowerCase() : ''));
			for (var i = 0; i < (n.children || []).length; i++) walk(n.children[i]);
		})(node);
		return out.sort().join(',');
	}

	function summarizeNodeProps(node) {
		if (!node) return '';
		var p = node.props || {};
		var parts = [];
		if (p.objName) {
			parts.push(p.objName + (p.corrName && p.corrName !== p.objName ? ' (' + p.corrName + ')' : ''));
		}
		if (p.indexName)     parts.push('idx: ' + p.indexName);
		if (p.scanCoverage)  parts.push(p.scanCoverage);
		if (p.positioning)   parts.push(p.positioning);
		if (p.dataIOSizeInKB) parts.push(p.dataIOSizeInKB + 'KB');
		if (p.dataBufReplStrategy) parts.push(p.dataBufReplStrategy);
		if (p.ordered)       parts.push(p.ordered);
		if (p.lookup)        parts.push('Lookup');
		if (p.workTable)     parts.push('WT:' + p.workTable);
		if (p.reformatWorktable) parts.push('Reformat:' + p.reformatWorktable);
		if (p.parallel)      parts.push('Parallel');
		if (p.logicalOp && p.logicalOp !== node.op) parts.push(p.logicalOp);
		return parts.join(' \u00b7 ');
	}

	function diffTwoOperators(a, b) {
		var structDiffs = [];
		var estDiffs = [];
		if (a.op !== b.op) structDiffs.push(a.op + ' \u2192 ' + b.op);
		var pa = a.props || {}, pb = b.props || {};
		if ((pa.logicalOp || '') !== (pb.logicalOp || '')) structDiffs.push('Logical: ' + (pa.logicalOp || '-') + ' \u2192 ' + (pb.logicalOp || '-'));
		if ((pa.objName || '') !== (pb.objName || ''))     structDiffs.push('Obj: ' + (pa.objName || '-') + ' \u2192 ' + (pb.objName || '-'));
		if ((pa.indexName || '') !== (pb.indexName || '')) structDiffs.push('Idx: ' + (pa.indexName || '(none)') + ' \u2192 ' + (pb.indexName || '(none)'));
		if ((pa.scanCoverage || '') !== (pb.scanCoverage || '')) structDiffs.push((pa.scanCoverage || '-') + ' \u2192 ' + (pb.scanCoverage || '-'));
		if ((pa.positioning || '') !== (pb.positioning || ''))   structDiffs.push((pa.positioning || '-') + ' \u2192 ' + (pb.positioning || '-'));
		if ((pa.scanOrder || '') !== (pb.scanOrder || ''))       structDiffs.push((pa.scanOrder || '-') + ' \u2192 ' + (pb.scanOrder || '-'));
		if ((pa.dataIOSizeInKB || '') !== (pb.dataIOSizeInKB || '')) structDiffs.push('IO ' + (pa.dataIOSizeInKB || '-') + 'KB \u2192 ' + (pb.dataIOSizeInKB || '-') + 'KB');
		if ((pa.dataBufReplStrategy || '') !== (pb.dataBufReplStrategy || '')) structDiffs.push((pa.dataBufReplStrategy || '-') + ' \u2192 ' + (pb.dataBufReplStrategy || '-'));
		if ((pa.ordered || '') !== (pb.ordered || ''))     structDiffs.push((pa.ordered || '-') + ' \u2192 ' + (pb.ordered || '-'));
		if ((pa.lookup || '') !== (pb.lookup || ''))       structDiffs.push(pb.lookup ? '+Lookup' : '-Lookup');
		if ((pa.parallel || '') !== (pb.parallel || ''))   structDiffs.push(pb.parallel ? '+Parallel' : '-Parallel');
		if (Boolean(pa.workTable) !== Boolean(pb.workTable)) structDiffs.push(pb.workTable ? '+Worktable' : '-Worktable');
		if (Boolean(pa.reformatWorktable) !== Boolean(pb.reformatWorktable)) structDiffs.push(pb.reformatWorktable ? '+Reformat' : '-Reformat');
		if ((pa.keys || '') !== (pb.keys || ''))           structDiffs.push('Keys changed');

		var ma = a.metrics || {}, mb = b.metrics || {};
		if (ratioSignificant(ma.estRows, mb.estRows, 1.25, 1)) estDiffs.push('EstRows ' + fmtNum(ma.estRows) + ' \u2192 ' + fmtNum(mb.estRows));
		if (ratioSignificant(ma.estLio, mb.estLio, 1.25, 2))   estDiffs.push('EstLIO ' + fmtNum(ma.estLio) + ' \u2192 ' + fmtNum(mb.estLio));
		if (ratioSignificant(ma.actLio, mb.actLio, 1.25, 2))   estDiffs.push('ActLIO ' + fmtNum(ma.actLio) + ' \u2192 ' + fmtNum(mb.actLio));
		if (ratioSignificant(ma.subtreeCost, mb.subtreeCost, 1.25, 0.01)) estDiffs.push('Cost ' + fmtCost(ma.subtreeCost) + ' \u2192 ' + fmtCost(mb.subtreeCost));

		return { structDiffs: structDiffs, estDiffs: estDiffs };
	}

	function nodesCompatible(a, b) {
		if (!a || !b) return false;
		if (a.op === b.op) return true;
		if (isScanOp(a.op) && isScanOp(b.op) && (a.props.objName || '').toLowerCase() === (b.props.objName || '').toLowerCase() && a.props.objName) return true;
		if (isJoinOp(a.op) && isJoinOp(b.op)) return true;
		return false;
	}

	function compareOperatorTrees(rootA, rootB) {
		var rows = [];
		var joinOrderSwaps = 0;

		function emitSubtree(node, side, depth) {
			if (!node) return;
			rows.push({
				depth: depth,
				sideA: side === 'A' ? node : null,
				sideB: side === 'B' ? node : null,
				status: side === 'A' ? 'removed' : 'added',
				structDiffs: [side === 'A' ? 'Only in Plan A' : 'Only in Plan B'],
				estDiffs: []
			});
			for (var i = 0; i < (node.children || []).length; i++) {
				emitSubtree(node.children[i], side, depth + 1);
			}
		}

		function align(a, b, depth) {
			if (!a && !b) return;
			if (!a) { emitSubtree(b, 'B', depth); return; }
			if (!b) { emitSubtree(a, 'A', depth); return; }

			if (!nodesCompatible(a, b)) {
				// If one node is a unary wrapper (like Sort, StoreIndex, Restrict, Filter, Parallelism)
				// whose single child matches the other node, peel it off as added/removed instead of
				// misaligning the entire subtree below it!
				if (b.children.length === 1 && nodesCompatible(a, b.children[0])) {
					rows.push({ depth: depth, sideA: null, sideB: b, status: 'added', structDiffs: ['Added ' + b.op], estDiffs: [] });
					align(a, b.children[0], depth + 1);
					return;
				}
				if (a.children.length === 1 && nodesCompatible(a.children[0], b)) {
					rows.push({ depth: depth, sideA: a, sideB: null, status: 'removed', structDiffs: ['Removed ' + a.op], estDiffs: [] });
					align(a.children[0], b, depth + 1);
					return;
				}
				// Pair them at this slot so user sees the direct replacement, and recurse on children
				var repl = diffTwoOperators(a, b);
				rows.push({
					depth: depth,
					sideA: a,
					sideB: b,
					status: 'changed',
					structDiffs: repl.structDiffs.length ? repl.structDiffs : [a.op + ' \u2192 ' + b.op],
					estDiffs: repl.estDiffs
				});
				alignChildren(a.children, b.children, depth + 1, false);
				return;
			}

			var d = diffTwoOperators(a, b);
			var swapped = false;
			if (isJoinOp(a.op) && a.children.length === 2 && b.children.length === 2) {
				var sigA0 = subtreeTableSignature(a.children[0]);
				var sigA1 = subtreeTableSignature(a.children[1]);
				var sigB0 = subtreeTableSignature(b.children[0]);
				var sigB1 = subtreeTableSignature(b.children[1]);
				if (sigA0 && sigA1 && sigA0 !== sigA1 && sigA0 === sigB1 && sigA1 === sigB0) {
					swapped = true;
					joinOrderSwaps++;
					d.structDiffs.push('Join input order flipped (outer \u21c4 inner)');
				}
			}

			var status = d.structDiffs.length > 0 ? 'changed' : (d.estDiffs.length > 0 ? 'est_changed' : 'same');
			rows.push({
				depth: depth,
				sideA: a,
				sideB: b,
				status: status,
				structDiffs: d.structDiffs,
				estDiffs: d.estDiffs
			});

			alignChildren(a.children, b.children, depth + 1, swapped);
		}

		function alignChildren(chA, chB, depth, swapped) {
			if (swapped && chA.length === 2 && chB.length === 2) {
				// Show outer vs outer and inner vs inner in plan order (or swapped notice is already on parent)
				// Aligning A[0] with B[1] keeps deep identical subtrees green while flagging the join flip clearly!
				align(chA[0], chB[1], depth);
				align(chA[1], chB[0], depth);
				return;
			}
			var maxLen = Math.max(chA.length, chB.length);
			for (var i = 0; i < maxLen; i++) {
				align(chA[i] || null, chB[i] || null, depth);
			}
		}

		align(rootA, rootB, 0);
		return { rows: rows, joinOrderSwaps: joinOrderSwaps };
	}

	function compareParams(planA, planB) {
		var pA = planA.params || [];
		var pB = planB.params || [];
		var mapA = {}, mapB = {}, keys = [];
		pA.forEach(function (p) { mapA[p.name] = p; if (keys.indexOf(p.name) < 0) keys.push(p.name); });
		pB.forEach(function (p) { mapB[p.name] = p; if (keys.indexOf(p.name) < 0) keys.push(p.name); });

		return keys.map(function (k) {
			var a = mapA[k] || null;
			var b = mapB[k] || null;
			var cA = a ? a.compileValue : null;
			var cB = b ? b.compileValue : null;
			var eA = a ? a.execValue    : null;
			var eB = b ? b.execValue    : null;
			return {
				name: k,
				type: (a && a.type) || (b && b.type) || '',
				compileA: cA,
				compileB: cB,
				execA: eA,
				execB: eB,
				compileDiff: (cA !== null || cB !== null) && cA !== cB,
				execDiff:    (eA !== null || eB !== null) && eA !== eB
			};
		});
	}

	function buildMetricRows(planA, planB) {
		var mA = planA.metrics || {};
		var mB = planB.metrics || {};
		var cA = planA.counts  || {};
		var cB = planB.counts  || {};
		var rows = [];

		function addNum(group, label, rawA, rawB, fmtFn, higherIsWorse, tip) {
			if (rawA === null && rawB === null) return;
			if (rawA === undefined && rawB === undefined) return;
			var d = fmtDelta(rawA, rawB, fmtFn, higherIsWorse);
			rows.push({
				group: group,
				label: label,
				valA: fmtFn(rawA),
				valB: fmtFn(rawB),
				rawA: rawA,
				rawB: rawB,
				deltaText: d.text,
				status: d.status,
				tip: tip || ''
			});
		}

		function addText(group, label, valA, valB, tip) {
			if (!valA && !valB) return;
			var same = String(valA || '') === String(valB || '');
			rows.push({
				group: group,
				label: label,
				valA: valA || '-',
				valB: valB || '-',
				rawA: valA,
				rawB: valB,
				deltaText: same ? '=' : 'changed',
				status: same ? 'same' : 'diff',
				tip: tip || ''
			});
		}

		// Observed window metrics (from Top SQL Explorer, if available)
		if (mA.obsAvgMs !== null || mB.obsAvgMs !== null) {
			addNum('Observed', 'Window Avg Elapsed', mA.obsAvgMs, mB.obsAvgMs, fmtMs, true, 'Observed average elapsed time in Top SQL Explorer window');
		}
		if (mA.obsExecs !== null || mB.obsExecs !== null) {
			addNum('Observed', 'Window Executions', mA.obsExecs, mB.obsExecs, fmtInt, null, 'Executions observed for this plan in the selected Top SQL window');
		}
		if (mA.obsAvgLio !== null || mB.obsAvgLio !== null) {
			addNum('Observed', 'Window Avg LIO', mA.obsAvgLio, mB.obsAvgLio, fmtNum, true, 'Observed average logical reads per execution');
		}

		if (planA.vendor === 'ase') {
			addNum('Timing', 'Cached Exec Count', mA.execCount, mB.execCount, fmtInt, null, 'Total executions recorded in ASE statement cache for this plan');
			addNum('Timing', 'Avg Total Time', mA.avgTimeUs, mB.avgTimeUs, fmtUs, true, 'ASE <avgTime>: average total wall time per execution');
			addNum('Timing', 'Max Total Time', mA.maxTimeUs, mB.maxTimeUs, fmtUs, true, 'ASE <maxTime>: worst single execution wall time');
			addNum('Timing', 'Avg PreQueryTime', mA.avgPreQueryTimeUs, mB.avgPreQueryTimeUs, fmtUs, true, 'ASE <avgPreQueryTime>: pre-execution overhead (compile/parse/open-object/lock setup)');
			addNum('Timing', 'Max PreQueryTime', mA.maxPreQueryTimeUs, mB.maxPreQueryTimeUs, fmtUs, true, 'ASE <maxPreQueryTime>: peak pre-execution wait/compile spike');
			addNum('Timing', 'Avg ExecTime', mA.avgExecTimeUs, mB.avgExecTimeUs, fmtUs, true, 'ASE <avgExecTime>: time spent inside query execution engine');
			addNum('Timing', 'Max ExecTime', mA.maxExecTimeUs, mB.maxExecTimeUs, fmtUs, true, 'ASE <maxExecTime>: peak execution engine time');

			addNum('Cost / I/O', 'Est Total LIO', mA.estTotalLio, mB.estTotalLio, fmtNum, true, 'Optimizer estimated logical page reads');
			addNum('Cost / I/O', 'Act Total LIO', mA.actTotalLio, mB.actTotalLio, fmtNum, true, 'Captured actual logical page reads');
			addNum('Cost / I/O', 'Est Total PIO', mA.estTotalPio, mB.estTotalPio, fmtNum, true, 'Optimizer estimated physical page reads');
			addNum('Cost / I/O', 'Act Total PIO', mA.actTotalPio, mB.actTotalPio, fmtNum, true, 'Captured actual physical page reads');
			addNum('Cost / I/O', 'Est Root Rows', mA.estRootRows, mB.estRootRows, fmtNum, null, 'Optimizer estimated output rows at Emit/root operator');

			addNum('Shape', 'Operators', cA.ops, cB.ops, fmtInt, null, 'Total operators in <opTree>');
			addNum('Shape', 'Table Scans', cA.tableScans, cB.tableScans, fmtInt, true, 'Full TableScan operators');
			addNum('Shape', 'Index Scans', cA.indexScans, cB.indexScans, fmtInt, null, 'IndexScan / OrScan operators');
			addNum('Shape', 'Joins (NL / Merge / Hash)', (cA.nlJoins + cA.mergeJoins + cA.hashJoins + cA.otherJoins), (cB.nlJoins + cB.mergeJoins + cB.hashJoins + cB.otherJoins), fmtInt, null,
				'Plan A: NL=' + cA.nlJoins + ', Merge=' + cA.mergeJoins + ', Hash=' + cA.hashJoins + (cA.otherJoins ? ', Other=' + cA.otherJoins : '') +
				' | Plan B: NL=' + cB.nlJoins + ', Merge=' + cB.mergeJoins + ', Hash=' + cB.hashJoins + (cB.otherJoins ? ', Other=' + cB.otherJoins : ''));
			addNum('Shape', 'Sorts', cA.sorts, cB.sorts, fmtInt, true, 'Sort / SortDistinct operators');
			addNum('Shape', 'Worktables / Reformat', (cA.worktables + cA.reformats), (cB.worktables + cB.reformats), fmtInt, true,
				'Worktables (Store/WorkTable) + Reformatting clustered-index worktables (StoreIndex)');

			addText('Plan Cache', 'Plan Status', mA.planStatus, mB.planStatus, 'ASE <planStatus> (e.g. available, active, invalid)');
			addText('Plan Cache', 'Plan Sharing', mA.planSharing, mB.planSharing, 'ASE <planSharing> (shareable vs notShareable)');
		} else {
			// SQL Server
			addNum('Cost & Compile', 'Subtree Cost', mA.subTreeCost, mB.subTreeCost, fmtCost, true, 'StatementSubTreeCost estimated by the SQL Server optimizer');
			addNum('Cost & Compile', 'Est Rows', mA.estRows, mB.estRows, fmtNum, null, 'StatementEstRows');
			if (mA.actRows !== null || mB.actRows !== null) {
				addNum('Cost & Compile', 'Actual Rows', mA.actRows, mB.actRows, fmtNum, null, 'ActualRows at root operator');
			}
			addNum('Cost & Compile', 'Compile Time', mA.compileTimeMs, mB.compileTimeMs, fmtMs, true, 'QueryPlan/@CompileTime (ms)');
			addNum('Cost & Compile', 'Compile CPU', mA.compileCpuMs, mB.compileCpuMs, fmtMs, true, 'QueryPlan/@CompileCPU (ms)');
			addNum('Cost & Compile', 'Compile Memory', mA.compileMemKb, mB.compileMemKb, fmtKb, true, 'QueryPlan/@CompileMemory');
			addNum('Cost & Compile', 'Cached Plan Size', mA.cachedPlanSizeKb, mB.cachedPlanSizeKb, fmtKb, true, 'QueryPlan/@CachedPlanSize');
			addNum('Execution', 'Degree of Parallelism', mA.dop, mB.dop, fmtInt, null, 'QueryPlan/@DegreeOfParallelism');
			addNum('Execution', 'Memory Grant (Granted)', mA.grantedMemKb, mB.grantedMemKb, fmtKb, true, 'MemoryGrantInfo/@GrantedMemory');
			addNum('Execution', 'Memory Grant (Desired)', mA.desiredMemKb, mB.desiredMemKb, fmtKb, true, 'MemoryGrantInfo/@DesiredMemory / SerialDesiredMemory');
			addNum('Execution', 'Memory Grant (Max Used)', mA.maxUsedMemKb, mB.maxUsedMemKb, fmtKb, true, 'MemoryGrantInfo/@MaxUsedMemory');
			addNum('Diagnostics', 'Warnings / Spills', mA.warningCount, mB.warningCount, fmtInt, true,
				'Plan A: ' + (planA.warnings.join(', ') || 'none') + ' | Plan B: ' + (planB.warnings.join(', ') || 'none'));
			addNum('Diagnostics', 'Missing Indexes', mA.missingIndexCount, mB.missingIndexCount, fmtInt, true,
				'MissingIndexGroup recommendations in ShowPlanXML');

			addNum('Shape', 'Operators (RelOps)', cA.ops, cB.ops, fmtInt, null, 'Total RelOp nodes in QueryPlan');
			addNum('Shape', 'Table / Index Scans', (cA.tableScans + cA.indexScans), (cB.tableScans + cB.indexScans), fmtInt, true,
				'TableScan + IndexScan / Clustered Index Scan');
			addNum('Shape', 'Index Seeks', cA.indexSeeks, cB.indexSeeks, fmtInt, false, 'Index Seek / Clustered Index Seek operators');
			addNum('Shape', 'Key / RID Lookups', cA.lookups, cB.lookups, fmtInt, true, 'Key Lookup / RID Lookup operators');
			addNum('Shape', 'Joins (NL / Merge / Hash)', (cA.nlJoins + cA.mergeJoins + cA.hashJoins), (cB.nlJoins + cB.mergeJoins + cB.hashJoins), fmtInt, null,
				'Plan A: NL=' + cA.nlJoins + ', Merge=' + cA.mergeJoins + ', Hash=' + cA.hashJoins +
				' | Plan B: NL=' + cB.nlJoins + ', Merge=' + cB.mergeJoins + ', Hash=' + cB.hashJoins);
			addNum('Shape', 'Sorts / Spools', (cA.sorts + cA.worktables), (cB.sorts + cB.worktables), fmtInt, true, 'Sort + Spool operators');

			addText('Optimizer', 'Optimization Level', mA.optmLevel, mB.optmLevel, 'TRIVIAL vs FULL');
			addText('Optimizer', 'Early Abort Reason', mA.earlyAbortReason, mB.earlyAbortReason, 'e.g. TimeOut, GoodEnoughPlanFound');
			addText('Optimizer', 'Non-Parallel Reason', mA.nonParallelReason, mB.nonParallelReason, 'QueryPlan/@NonParallelPlanReason');
			addText('Optimizer', 'CE Model Version', mA.ceVersion, mB.ceVersion, 'CardinalityEstimationModelVersion');
		}
		return rows;
	}

	function compareNormalizedPlans(planA, planB) {
		if (!planA || !planB) return null;
		var sameShape     = planA.shapeKey === planB.shapeKey;
		var sameTopology  = planA.topologyKey === planB.topologyKey;
		var sameEstimates = planA.estSignature === planB.estSignature;
		var sameParams    = planA.paramSignature === planB.paramSignature;

		var metricRows = buildMetricRows(planA, planB);
		var tableRows  = compareTableAccesses(planA, planB);
		var opDiff     = compareOperatorTrees(planA.root, planB.root);
		var paramRows  = compareParams(planA, planB);

		// Build plain-English verdict headline + bullets
		var bullets = [];
		var level = 'ok';
		var headline = '';

		if (!sameShape) {
			level = 'warn';
			headline = sameTopology
				? 'Same join/scan topology, but I/O / coverage / scan strategy changed (Shape [' + (planA.shapeLetter || 'A') + '] vs [' + (planB.shapeLetter || 'B') + '])'
				: 'Execution plan structure changed (Shape [' + (planA.shapeLetter || 'A') + '] vs [' + (planB.shapeLetter || 'B') + '])';

			if (planA.counts.ops !== planB.counts.ops) {
				bullets.push('Operator count changed: ' + planA.counts.ops + ' \u2192 ' + planB.counts.ops + ' operators.');
			}
			// Scan / Index changes per table
			var changedTables = tableRows.filter(function (r) { return r.status === 'changed' || r.status === 'added' || r.status === 'removed'; });
			changedTables.slice(0, 5).forEach(function (t) {
				var nameDisp = t.tableName + (t.alias && t.alias !== t.tableName ? ' (' + t.alias + ')' : '');
				bullets.push('Table ' + nameDisp + ': ' + t.changes.join('; ') + '.');
			});
			if (changedTables.length > 5) {
				bullets.push('...and ' + (changedTables.length - 5) + ' more table access changes.');
			}
			if (opDiff.joinOrderSwaps > 0) {
				bullets.push('Join input order flipped at ' + opDiff.joinOrderSwaps + ' join operator' + (opDiff.joinOrderSwaps > 1 ? 's' : '') + ' (outer \u21c4 inner).');
			} else {
				var seqA = (planA.tableAccesses || []).map(function (t) { return t.tableName + (t.alias && t.alias !== t.tableName ? '(' + t.alias + ')' : ''); });
				var seqB = (planB.tableAccesses || []).map(function (t) { return t.tableName + (t.alias && t.alias !== t.tableName ? '(' + t.alias + ')' : ''); });
				if (seqA.length > 1 && seqA.length === seqB.length && seqA.join('|') !== seqB.join('|') && seqA.slice().sort().join('|') === seqB.slice().sort().join('|')) {
					var previewA = seqA.length <= 6 ? seqA.join(' \u2192 ') : (seqA.slice(0, 5).join(' \u2192 ') + ' \u2192 ...');
					var previewB = seqB.length <= 6 ? seqB.join(' \u2192 ') : (seqB.slice(0, 5).join(' \u2192 ') + ' \u2192 ...');
					bullets.push('Table join/scan order changed: [' + previewA + '] vs [' + previewB + '].');
				}
			}
			if (planA.counts.reformats !== planB.counts.reformats) {
				bullets.push('Reformatting worktables (StoreIndex): ' + planA.counts.reformats + ' \u2192 ' + planB.counts.reformats + '.');
			}
			if (planA.counts.sorts !== planB.counts.sorts) {
				bullets.push('Sort operators: ' + planA.counts.sorts + ' \u2192 ' + planB.counts.sorts + '.');
			}
		} else if (!sameEstimates) {
			level = 'info';
			headline = 'Same plan structure (Shape [' + (planA.shapeLetter || 'A') + ']) \u2014 optimizer estimates differ';
			bullets.push('Identical operator tree, table access paths, and indexes (' + planA.counts.ops + ' operators), but cardinality or I/O cost estimates changed.');
		} else {
			level = 'ok';
			headline = 'Identical plan structure and estimates (Shape [' + (planA.shapeLetter || 'A') + '])';
			bullets.push('Both plans share the exact same ' + planA.counts.ops + '-operator tree, indexes, and optimizer estimates.');
		}

		// Timing & PreQueryTime observations
		var mA = planA.metrics, mB = planB.metrics;
		if (planA.vendor === 'ase') {
			if (ratioSignificant(mA.avgTimeUs, mB.avgTimeUs, 1.35, 100)) {
				var rAvg = (mA.avgTimeUs > 0 && mB.avgTimeUs > 0) ? (mB.avgTimeUs / mA.avgTimeUs) : null;
				bullets.push('Cached Avg Total Time: ' + fmtUs(mA.avgTimeUs) + ' \u2192 ' + fmtUs(mB.avgTimeUs)
					+ (rAvg && rAvg >= 1.35 ? ' (' + rAvg.toFixed(1) + 'x slower)' : (rAvg && rAvg <= 0.74 ? ' (' + (1 / rAvg).toFixed(1) + 'x faster)' : '')) + '.');
				if (level === 'ok' && rAvg && (rAvg >= 2 || rAvg <= 0.5)) level = 'info';
			}
			if (ratioSignificant(mA.avgPreQueryTimeUs, mB.avgPreQueryTimeUs, 1.5, 50) || ratioSignificant(mA.maxPreQueryTimeUs, mB.maxPreQueryTimeUs, 2.0, 1000)) {
				bullets.push('PreQueryTime changed: avg ' + fmtUs(mA.avgPreQueryTimeUs) + ' \u2192 ' + fmtUs(mB.avgPreQueryTimeUs)
					+ ', max ' + fmtUs(mA.maxPreQueryTimeUs) + ' \u2192 ' + fmtUs(mB.maxPreQueryTimeUs)
					+ ' (compile / open-object / lock setup before query execution).');
				if (level === 'ok') level = 'info';
			}
			// Flag big gap between avgTime and avgExecTime (e.g., client fetch / network wait)
			if (mB.avgTimeUs > 100000 && mB.avgExecTimeUs !== null && mB.avgExecTimeUs < mB.avgTimeUs * 0.35) {
				bullets.push('Note: Plan B avgTotalTime (' + fmtUs(mB.avgTimeUs) + ') is much larger than avgExecTime (' + fmtUs(mB.avgExecTimeUs) + ') \u2014 most wall time was outside engine execution (e.g. client fetch / network wait).');
			}
			if (ratioSignificant(mA.estTotalLio, mB.estTotalLio, 1.35, 5)) {
				bullets.push('Estimated Total LIO: ' + fmtNum(mA.estTotalLio) + ' \u2192 ' + fmtNum(mB.estTotalLio) + '.');
			}
		} else {
			if (ratioSignificant(mA.subTreeCost, mB.subTreeCost, 1.25, 0.05)) {
				bullets.push('Estimated Subtree Cost: ' + fmtCost(mA.subTreeCost) + ' \u2192 ' + fmtCost(mB.subTreeCost) + '.');
			}
			if (mA.dop !== mB.dop && (mA.dop !== null || mB.dop !== null)) {
				bullets.push('Degree of Parallelism changed: ' + (mA.dop !== null ? mA.dop : '-') + ' \u2192 ' + (mB.dop !== null ? mB.dop : '-') + '.');
			}
			if (ratioSignificant(mA.grantedMemKb, mB.grantedMemKb, 1.5, 512)) {
				bullets.push('Memory Grant changed: ' + fmtKb(mA.grantedMemKb) + ' \u2192 ' + fmtKb(mB.grantedMemKb) + '.');
			}
			if (planA.warnings.join('|') !== planB.warnings.join('|')) {
				bullets.push('Plan warnings differ: [' + (planA.warnings.join(', ') || 'none') + '] \u2192 [' + (planB.warnings.join(', ') || 'none') + '].');
			}
			if (mA.missingIndexCount !== mB.missingIndexCount) {
				bullets.push('Missing Index recommendations: ' + mA.missingIndexCount + ' \u2192 ' + mB.missingIndexCount + '.');
			}
		}

		// Observed window latency diff (both vendors)
		if (ratioSignificant(mA.obsAvgMs, mB.obsAvgMs, 1.5, 1)) {
			bullets.push('Observed window avg latency: ' + fmtMs(mA.obsAvgMs) + ' \u2192 ' + fmtMs(mB.obsAvgMs) + '.');
		}

		// Parameter diffs
		var diffCompileParams = paramRows.filter(function (p) { return p.compileDiff; });
		if (diffCompileParams.length > 0) {
			var sample = diffCompileParams.slice(0, 3).map(function (p) {
				return p.name + ': ' + (p.compileA !== null ? p.compileA : '(none)') + ' vs ' + (p.compileB !== null ? p.compileB : '(none)');
			}).join(', ');
			bullets.push('Compile parameters differ (' + diffCompileParams.length + '): ' + sample
				+ (diffCompileParams.length > 3 ? ', ...' : '') + ' \u2014 check for parameter sniffing.');
			if (level === 'ok') level = 'info';
		}

		var opDiffCount = opDiff.rows.filter(function (r) { return r.status !== 'same'; }).length;

		return {
			sameShape: sameShape,
			sameTopology: sameTopology,
			sameEstimates: sameEstimates,
			sameParams: sameParams,
			verdictLevel: level,
			verdictHeadline: headline,
			verdictBullets: bullets,
			metricRows: metricRows,
			tableRows: tableRows,
			opDiffRows: opDiff.rows,
			opDiffCount: opDiffCount,
			joinOrderSwaps: opDiff.joinOrderSwaps,
			paramRows: paramRows
		};
	}

	// =========================================================================
	// LLM Compare Payload Builder
	// =========================================================================

	function truncateXmlForLlm(xml, maxChars) {
		if (!xml) return '(not available)';
		if (xml.length <= maxChars) return xml;
		return xml.slice(0, maxChars) + '\n<!-- ... truncated (' + xml.length + ' chars total; showing first ' + maxChars + ') ... -->';
	}

	function buildLlmComparePayload(planA, planB, diff, ctx) {
		ctx = ctx || {};
		var labelA = formatPlanOptionText(planA, 0);
		var labelB = formatPlanOptionText(planB, 1);

		var lines = [];
		lines.push('=== EXECUTION PLAN COMPARISON ===');
		lines.push('Please compare Plan A vs Plan B for the SQL statement above.');
		lines.push('Explain:');
		lines.push('  1. WHY the optimizer chose different plan shapes / join orders / indexes / estimates (or why PreQueryTime / ExecTime / latency differed).');
		lines.push('  2. Whether parameter sniffing, stale statistics, missing/suboptimal indexes, reformatting worktables, spills, or concurrency copies are involved.');
		lines.push('  3. Concrete, actionable recommendations to stabilize on the fast plan or improve both.');
		lines.push('');
		lines.push('Plan A: ' + labelA);
		lines.push('Plan B: ' + labelB);
		lines.push('Verdict: ' + diff.verdictHeadline);
		diff.verdictBullets.forEach(function (b) { lines.push('  - ' + b); });

		lines.push('');
		lines.push('--- TIMING, COST & SHAPE MATRIX ---');
		diff.metricRows.forEach(function (r) {
			lines.push('  ' + r.label + ': Plan A = ' + r.valA + ' | Plan B = ' + r.valB + ' | Delta = ' + r.deltaText);
		});

		if (diff.tableRows.length > 0) {
			lines.push('');
			lines.push('--- TABLE ACCESS & INDEX DIFF ---');
			diff.tableRows.forEach(function (t) {
				var nm = t.tableName + (t.alias && t.alias !== t.tableName ? ' (' + t.alias + ')' : '');
				var descA = t.a ? (t.a.op + (t.a.indexName ? ' [' + t.a.indexName + ']' : '') + (t.a.coverage ? ' ' + t.a.coverage : '') + (t.a.estRows !== null ? ' estRows=' + fmtNum(t.a.estRows) : '')) : '(absent)';
				var descB = t.b ? (t.b.op + (t.b.indexName ? ' [' + t.b.indexName + ']' : '') + (t.b.coverage ? ' ' + t.b.coverage : '') + (t.b.estRows !== null ? ' estRows=' + fmtNum(t.b.estRows) : '')) : '(absent)';
				var note  = t.changes.concat(t.estChanges).join('; ');
				lines.push('  ' + nm + ': A={' + descA + '} vs B={' + descB + '}' + (note ? '  ==> ' + note : '  (same)'));
			});
		}

		var changedOps = diff.opDiffRows.filter(function (r) { return r.status !== 'same'; });
		if (changedOps.length > 0) {
			lines.push('');
			lines.push('--- OPERATOR TREE DIFFERENCES (' + changedOps.length + ' of ' + diff.opDiffRows.length + ') ---');
			changedOps.slice(0, 60).forEach(function (r) {
				var ind = new Array(r.depth + 1).join('  ');
				var aTxt = r.sideA ? (r.sideA.op + (r.sideA.id ? '#' + r.sideA.id : '') + (summarizeNodeProps(r.sideA) ? ' [' + summarizeNodeProps(r.sideA) + ']' : '')) : '(none)';
				var bTxt = r.sideB ? (r.sideB.op + (r.sideB.id ? '#' + r.sideB.id : '') + (summarizeNodeProps(r.sideB) ? ' [' + summarizeNodeProps(r.sideB) + ']' : '')) : '(none)';
				lines.push(ind + '[' + r.status.toUpperCase() + '] A: ' + aTxt + '  |  B: ' + bTxt + '  // ' + r.structDiffs.concat(r.estDiffs).join('; '));
			});
			if (changedOps.length > 60) lines.push('  ... (' + (changedOps.length - 60) + ' more operator differences omitted)');
		}

		if (diff.paramRows.length > 0) {
			lines.push('');
			lines.push('--- COMPILE & EXEC PARAMETERS ---');
			diff.paramRows.forEach(function (p) {
				lines.push('  ' + p.name + (p.type ? ' (' + p.type + ')' : '')
					+ ': Compile A=' + (p.compileA !== null ? p.compileA : '-') + ' vs B=' + (p.compileB !== null ? p.compileB : '-')
					+ (p.execA !== null || p.execB !== null ? (' | Exec A=' + (p.execA !== null ? p.execA : '-') + ' vs B=' + (p.execB !== null ? p.execB : '-')) : '')
					+ (p.compileDiff ? '  [DIFF]' : ''));
			});
		}

		lines.push('');
		lines.push('=== PLAN A RAW XML ===');
		lines.push(truncateXmlForLlm(planA.rawXml, 55000));
		lines.push('');
		lines.push('=== PLAN B RAW XML ===');
		lines.push(truncateXmlForLlm(planB.rawXml, 55000));

		return {
			sql:             ctx.sqlText || '',
			plan:            lines.join('\n'),
			ddlContext:      ctx.ddlContext || undefined,
			workloadData:    ctx.workloadData || undefined,
			workloadProfile: ctx.workloadProfile || undefined,
			dbVendor:        ctx.dbVendor || (planA.vendor === 'ase' ? 'Adaptive Server Enterprise' : 'Microsoft SQL Server'),
			dbmsVersion:     ctx.dbmsVersion || undefined,
			srv:             ctx.srv || undefined,
			dbname:          ctx.dbname || undefined,
			sampleTime:      ctx.sampleTime || undefined,
			ts:              ctx.ts || ctx.sampleTime || undefined,
			origin:          (ctx.origin ? ctx.origin + ' \u2014 ' : '') + 'Plan Compare',
			preview:         !!ctx.preview
		};
	}

	// =========================================================================
	// Modal UI (Self-injecting, Dark & Light Theme Safe)
	// =========================================================================

	var MODAL_ID = 'dbx-plan-compare-modal';
	var STYLE_ID = 'dbx-plan-compare-style';

	function formatPlanOptionText(p, idx) {
		if (!p) return 'Plan ' + (idx + 1) + ' (unparseable)';
		var shapeTag = p.shapeLetter ? '[' + p.shapeLetter + '] ' : '';
		if (p.label) {
			return p.label.indexOf('[' + p.shapeLetter + ']') >= 0 ? p.label : (shapeTag + p.label);
		}
		var idPart = p.planKey || (p.id ? ('planId=' + p.id) : ('Plan ' + (idx + 1)));
		var stats = [];
		if (p.metrics.obsAvgMs !== null) {
			stats.push('avg ' + fmtMs(p.metrics.obsAvgMs));
			if (p.metrics.obsExecs !== null) stats.push(fmtNum(p.metrics.obsExecs) + 'x');
		} else if (p.vendor === 'ase') {
			if (p.metrics.avgTimeUs !== null) stats.push('avg ' + fmtUs(p.metrics.avgTimeUs));
			if (p.metrics.execCount !== null) stats.push(fmtNum(p.metrics.execCount) + 'x');
		} else if (p.vendor === 'sqlserver') {
			if (p.metrics.subTreeCost !== null) stats.push('cost ' + fmtCost(p.metrics.subTreeCost));
			if (p.metrics.dop !== null) stats.push('DOP ' + p.metrics.dop);
		}
		stats.push(p.counts.ops + ' ops');
		return 'Plan ' + (idx + 1) + ' ' + shapeTag + idPart + ' (' + stats.join(', ') + ')';
	}

	function ensureStyleInjected() {
		if (typeof document === 'undefined') return;
		if (document.getElementById(STYLE_ID)) return;
		var css = ''
			+ '#' + MODAL_ID + ' {'
			+ '  --pc-bg: #ffffff; --pc-bg-2: #f8f9fa; --pc-bg-3: #eef1f5;'
			+ '  --pc-border: #d0d7de; --pc-text: #1f2328; --pc-muted: #59636e;'
			+ '  --pc-warn-bg: #fff3cd; --pc-warn-bd: #e0b13b; --pc-warn-fg: #664d03;'
			+ '  --pc-info-bg: #e7f3ff; --pc-info-bd: #6ea8fe; --pc-info-fg: #084298;'
			+ '  --pc-ok-bg: #e8f7ee; --pc-ok-bd: #4caf50; --pc-ok-fg: #0f5132;'
			+ '  --pc-add-bg: #e6ffec; --pc-add-fg: #116329;'
			+ '  --pc-rem-bg: #ffebe9; --pc-rem-fg: #82071e;'
			+ '  --pc-chg-bg: #fff8c5; --pc-chg-fg: #6c4a00;'
			+ '  --pc-est-bg: #edf5ff; --pc-est-fg: #0a58ca;'
			+ '  z-index: 1075;'
			+ '}\n'
			+ '[data-theme="dark"] #' + MODAL_ID + ', html.dbx-sp-dark #' + MODAL_ID + ', #' + MODAL_ID + '.pc-dark {'
			+ '  --pc-bg: #1e2227; --pc-bg-2: #252a31; --pc-bg-3: #2d333b;'
			+ '  --pc-border: #444c56; --pc-text: #e6edf3; --pc-muted: #9aa5b1;'
			+ '  --pc-warn-bg: #3b2f0e; --pc-warn-bd: #9e7314; --pc-warn-fg: #f8d477;'
			+ '  --pc-info-bg: #122a47; --pc-info-bd: #316dca; --pc-info-fg: #9ecbff;'
			+ '  --pc-ok-bg: #123322; --pc-ok-bd: #2ea043; --pc-ok-fg: #7ee787;'
			+ '  --pc-add-bg: #133520; --pc-add-fg: #7ee787;'
			+ '  --pc-rem-bg: #3e181b; --pc-rem-fg: #ff9492;'
			+ '  --pc-chg-bg: #3b2d0c; --pc-chg-fg: #f8d477;'
			+ '  --pc-est-bg: #132842; --pc-est-fg: #79c0ff;'
			+ '}\n'
			+ 'html:not([data-bs-theme="dark"]).dbx-sp-dark #' + MODAL_ID + ' .btn-close, '
			+ 'html:not([data-bs-theme="dark"])[data-theme="dark"] #' + MODAL_ID + ' .btn-close, '
			+ 'html:not([data-bs-theme="dark"]) #' + MODAL_ID + '.pc-dark .btn-close { filter: invert(1) grayscale(100%) brightness(200%); }\n'
			+ '#' + MODAL_ID + ' { overflow: hidden; }\n'
			+ '#' + MODAL_ID + ' .modal-dialog { position: fixed; margin: 0; max-width: none; max-height: none; transform: none !important; transition: none !important; overflow: visible; }\n'
			+ '#' + MODAL_ID + ' .modal-content { position: relative; width: 100%; height: 100%; max-height: none; display: flex; flex-direction: column; overflow: hidden; background: var(--pc-bg); color: var(--pc-text); border: 1px solid var(--pc-border); box-shadow: 0 12px 36px rgba(0, 0, 0, 0.35); }\n'
			+ '#' + MODAL_ID + ' .modal-header { flex: 0 0 auto; background: var(--pc-bg-2); border-bottom: 1px solid var(--pc-border); padding: 10px 16px; cursor: move; user-select: none; }\n'
			+ '#' + MODAL_ID + ' .modal-footer { flex: 0 0 auto; position: relative; background: var(--pc-bg-2); border-top: 1px solid var(--pc-border); padding: 8px 16px; }\n'
			+ '#' + MODAL_ID + ' .modal-body { flex: 1 1 auto; min-height: 0; height: auto !important; max-height: none !important; padding: 12px 16px; overflow: auto; }\n'
			+ '#' + MODAL_ID + ' .pc-hdr-actions { display: flex; align-items: center; gap: 8px; flex: 0 0 auto; margin-left: 12px; }\n'
			+ '#' + MODAL_ID + ' .pc-hdr-btn { padding: 2px 7px; line-height: 1.2; border: 1px solid var(--pc-border); background: transparent; color: var(--pc-text); border-radius: 4px; cursor: pointer; }\n'
			+ '#' + MODAL_ID + ' .pc-hdr-btn:hover { background: var(--pc-bg-3); }\n'
			+ '#' + MODAL_ID + ' .pc-resize-handle { position: absolute; z-index: 25; pointer-events: auto; touch-action: none; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-n  { top: -5px; left: 10px; right: 10px; height: 8px; cursor: ns-resize; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-s  { bottom: -5px; left: 10px; right: 10px; height: 8px; cursor: ns-resize; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-w  { left: -5px; top: 10px; bottom: 10px; width: 8px; cursor: ew-resize; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-e  { right: -5px; top: 10px; bottom: 10px; width: 7px; cursor: ew-resize; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-nw { top: -5px; left: -5px; width: 14px; height: 14px; cursor: nwse-resize; z-index: 26; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-ne { top: -5px; right: -5px; width: 14px; height: 14px; cursor: nesw-resize; z-index: 26; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-sw { bottom: -5px; left: -5px; width: 14px; height: 14px; cursor: nesw-resize; z-index: 26; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-se { bottom: -5px; right: -5px; width: 14px; height: 14px; cursor: nwse-resize; z-index: 26; }\n'
			+ '#' + MODAL_ID + ' .pc-resize-grip { position: absolute; right: 3px; bottom: 3px; margin: 0 !important; width: 11px; height: 11px; pointer-events: none; opacity: 0.55; z-index: 5; background: linear-gradient(135deg, transparent 0 42%, var(--pc-muted) 42% 50%, transparent 50% 66%, var(--pc-muted) 66% 74%, transparent 74%); }\n'
			+ '#' + MODAL_ID + ' .modal-dialog.pc-fullscreen .modal-content, #' + MODAL_ID + ' .modal-dialog.pc-fullscreen .modal-header, #' + MODAL_ID + ' .modal-dialog.pc-fullscreen .modal-footer { border-radius: 0; }\n'
			+ '#' + MODAL_ID + ' .modal-dialog.pc-fullscreen .modal-content { border: 0; }\n'
			+ '#' + MODAL_ID + ' .modal-dialog.pc-fullscreen .modal-header { cursor: default; }\n'
			+ '#' + MODAL_ID + ' .modal-dialog.pc-fullscreen .pc-resize-handle, #' + MODAL_ID + ' .modal-dialog.pc-fullscreen .pc-resize-grip { display: none; }\n'
			+ 'body.pc-no-select { user-select: none !important; -webkit-user-select: none !important; }\n'
			+ '#' + MODAL_ID + ' .pc-picker-bar { display:flex; flex-wrap:wrap; align-items:center; gap:8px; padding:8px 10px; background:var(--pc-bg-2); border:1px solid var(--pc-border); border-radius:6px; margin-bottom:10px; }\n'
			+ '#' + MODAL_ID + ' .pc-picker-slot { flex:1 1 320px; display:flex; align-items:center; gap:6px; min-width:240px; }\n'
			+ '#' + MODAL_ID + ' .pc-picker-slot label { font-weight:700; font-size:12px; white-space:nowrap; margin:0; }\n'
			+ '#' + MODAL_ID + ' .pc-picker-slot select { flex:1; font-size:12px; padding:3px 6px; border:1px solid var(--pc-border); border-radius:4px; background:var(--pc-bg); color:var(--pc-text); min-width:0; }\n'
			+ '#' + MODAL_ID + ' .pc-verdict { padding:9px 12px; border-radius:6px; border:1px solid var(--pc-border); margin-bottom:12px; font-size:12.5px; }\n'
			+ '#' + MODAL_ID + ' .pc-verdict-warn { background:var(--pc-warn-bg); border-color:var(--pc-warn-bd); color:var(--pc-warn-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-verdict-info { background:var(--pc-info-bg); border-color:var(--pc-info-bd); color:var(--pc-info-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-verdict-ok   { background:var(--pc-ok-bg);   border-color:var(--pc-ok-bd);   color:var(--pc-ok-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-verdict-title { font-weight:700; margin-bottom:4px; }\n'
			+ '#' + MODAL_ID + ' .pc-verdict ul { margin:0; padding-left:18px; }\n'
			+ '#' + MODAL_ID + ' .pc-verdict li { margin:1px 0; }\n'
			+ '#' + MODAL_ID + ' .pc-section { border:1px solid var(--pc-border); border-radius:6px; margin-bottom:10px; background:var(--pc-bg); }\n'
			+ '#' + MODAL_ID + ' .pc-section > summary { cursor:pointer; padding:7px 10px; background:var(--pc-bg-2); font-weight:600; font-size:12.5px; list-style:none; display:flex; align-items:center; justify-content:space-between; gap:8px; user-select:none; border-radius:5px; }\n'
			+ '#' + MODAL_ID + ' .pc-section[open] > summary { border-bottom:1px solid var(--pc-border); border-radius:5px 5px 0 0; }\n'
			+ '#' + MODAL_ID + ' .pc-section-body { padding:8px 10px; overflow-x:auto; }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl { width:100%; border-collapse:collapse; font-size:12px; color:var(--pc-text); }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl th, #' + MODAL_ID + ' table.pc-tbl td { padding:4px 7px; border-bottom:1px solid var(--pc-border); vertical-align:top; text-align:left; }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl th { background:var(--pc-bg-3); font-weight:600; white-space:nowrap; }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl tr:nth-child(even) { background-color: transparent; }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl tr.pc-row-warn td, #' + MODAL_ID + ' table.pc-tbl tr.pc-row-changed td { background:var(--pc-chg-bg); color:var(--pc-chg-fg); }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl tr.pc-row-added td { background:var(--pc-add-bg); color:var(--pc-add-fg); }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl tr.pc-row-removed td { background:var(--pc-rem-bg); color:var(--pc-rem-fg); }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl tr.pc-row-est td { background:var(--pc-est-bg); color:var(--pc-est-fg); }\n'
			+ '#' + MODAL_ID + ' table.pc-tbl tr.pc-row-good td { background:var(--pc-ok-bg); color:var(--pc-ok-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-num { text-align:right !important; font-variant-numeric:tabular-nums; white-space:nowrap; }\n'
			+ '#' + MODAL_ID + ' .pc-mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size:11.5px; }\n'
			+ '#' + MODAL_ID + ' .pc-muted { color:var(--pc-muted); }\n'
			+ '#' + MODAL_ID + ' .pc-pill { display:inline-block; padding:1px 6px; border-radius:999px; font-size:10.5px; font-weight:600; border:1px solid transparent; white-space:nowrap; }\n'
			+ '#' + MODAL_ID + ' .pc-pill-warn { background:var(--pc-warn-bg); border-color:var(--pc-warn-bd); color:var(--pc-warn-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-pill-info { background:var(--pc-info-bg); border-color:var(--pc-info-bd); color:var(--pc-info-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-pill-ok   { background:var(--pc-ok-bg);   border-color:var(--pc-ok-bd);   color:var(--pc-ok-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-pill-add  { background:var(--pc-add-bg);  color:var(--pc-add-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-pill-rem  { background:var(--pc-rem-bg);  color:var(--pc-rem-fg); }\n'
			+ '#' + MODAL_ID + ' .pc-grp-row td { background:var(--pc-bg-2) !important; color:var(--pc-muted) !important; font-weight:700; font-size:11px; text-transform:uppercase; letter-spacing:0.04em; padding:3px 7px; }\n'
			+ '.modal-backdrop.pc-stacked-backdrop { z-index: 1070; }\n';
		var style = document.createElement('style');
		style.id = STYLE_ID;
		style.textContent = css;
		document.head.appendChild(style);
	}

	function ensureModalInjected() {
		if (typeof document === 'undefined') return null;
		ensureStyleInjected();
		var existing = document.getElementById(MODAL_ID);
		if (existing) return existing;

		var wrap = document.createElement('div');
		wrap.innerHTML = ''
			+ '<div class="modal fade" id="' + MODAL_ID + '" tabindex="-1" aria-hidden="true" data-dbx-sp-themed="1">'
			+   '<div class="modal-dialog">'
			+     '<div class="modal-content">'
			+       '<div class="modal-header" title="Drag to move \u00b7 Double-click to toggle full screen \u00b7 Drag any edge or corner to resize">'
			+         '<div style="min-width:0;flex:1 1 auto;">'
			+           '<h5 class="modal-title mb-0" style="font-size:15px;font-weight:700;"><i class="fa fa-columns"></i> <span id="dbx-pc-title">Compare Execution Plans</span></h5>'
			+           '<div id="dbx-pc-subtitle" class="pc-muted" style="font-size:11.5px;"></div>'
			+         '</div>'
			+         '<div class="pc-hdr-actions">'
			+           '<button type="button" id="dbx-pc-max-btn" class="pc-hdr-btn" title="Full screen (or double-click header)" aria-label="Toggle full screen"><i class="fa fa-expand"></i></button>'
			+           '<button type="button" class="btn-close m-0" data-bs-dismiss="modal" aria-label="Close"></button>'
			+         '</div>'
			+       '</div>'
			+       '<div class="modal-body">'
			+         '<div class="pc-picker-bar">'
			+           '<div class="pc-picker-slot">'
			+             '<label for="dbx-pc-selA">Plan A:</label>'
			+             '<select id="dbx-pc-selA"></select>'
			+           '</div>'
			+           '<button type="button" id="dbx-pc-swap" class="btn btn-outline-secondary btn-sm" title="Swap Plan A and Plan B">\u21c4 Swap</button>'
			+           '<div class="pc-picker-slot">'
			+             '<label for="dbx-pc-selB">Plan B:</label>'
			+             '<select id="dbx-pc-selB"></select>'
			+           '</div>'
			+         '</div>'
			+         '<div id="dbx-pc-content"></div>'
			+       '</div>'
			+       '<div class="modal-footer" style="justify-content:space-between;">'
			+         '<div id="dbx-pc-footer-left" class="pc-muted" style="font-size:11.5px;"></div>'
			+         '<div style="display:flex;gap:6px;align-items:center;">'
			+           '<button type="button" id="dbx-pc-llm-btn" class="btn btn-primary btn-sm" style="display:none;" title="Send Plan A, Plan B, and the diff summary to LLM Advice for root-cause analysis"><i class="fa fa-magic"></i> Compare with LLM</button>'
			+           '<button type="button" id="dbx-pc-llm-preview-btn" class="btn btn-outline-secondary btn-sm" style="display:none;" title="Preview / copy the full Plan Compare prompt for any external AI chat"><i class="fa fa-file-text-o"></i> Compare Prompt</button>'
			+           '<button type="button" class="btn btn-secondary btn-sm" data-bs-dismiss="modal">Close</button>'
			+         '</div>'
			+         '<span class="pc-resize-grip" aria-hidden="true"></span>'
			+       '</div>'
			+     '</div>'
			+     '<div class="pc-resize-handle pc-resize-n"  data-pc-dir="n"></div>'
			+     '<div class="pc-resize-handle pc-resize-s"  data-pc-dir="s"></div>'
			+     '<div class="pc-resize-handle pc-resize-w"  data-pc-dir="w"></div>'
			+     '<div class="pc-resize-handle pc-resize-e"  data-pc-dir="e"></div>'
			+     '<div class="pc-resize-handle pc-resize-nw" data-pc-dir="nw"></div>'
			+     '<div class="pc-resize-handle pc-resize-ne" data-pc-dir="ne"></div>'
			+     '<div class="pc-resize-handle pc-resize-sw" data-pc-dir="sw"></div>'
			+     '<div class="pc-resize-handle pc-resize-se" data-pc-dir="se"></div>'
			+   '</div>'
			+ '</div>';
		var modalEl = wrap.firstElementChild;
		document.body.appendChild(modalEl);

		setupModalDragResize(modalEl);

		// Preserve body.modal-open when closing on top of another open Bootstrap modal (e.g. Showplan dialog on graph.html)
		modalEl.addEventListener('shown.bs.modal', function () {
			var backdrops = document.querySelectorAll('.modal-backdrop');
			if (backdrops.length > 1) {
				backdrops[backdrops.length - 1].classList.add('pc-stacked-backdrop');
			}
		});
		modalEl.addEventListener('hidden.bs.modal', function () {
			if (document.querySelectorAll('.modal.show').length > 0) {
				document.body.classList.add('modal-open');
			}
		});

		return modalEl;
	}

	/**
	 * Makes the Compare Execution Plans modal movable (drag header), 8-direction
	 * resizable (drag any edge or corner), and full-screen toggleable (header button
	 * or header double-click), with geometry persisted per screen resolution in
	 * localStorage. Zero dependency on jQuery UI so it works identically on
	 * top-sql.html, graph.html, /showplan/ase, and any standalone page.
	 */
	function setupModalDragResize(modalEl) {
		var dialogEl = modalEl.querySelector('.modal-dialog');
		var headerEl = modalEl.querySelector('.modal-header');
		var maxBtn   = modalEl.querySelector('#dbx-pc-max-btn');
		if (!dialogEl || !headerEl) return;

		var MIN_W = 520;
		var MIN_H = 320;
		var hasPointer = (typeof window !== 'undefined' && 'PointerEvent' in window);
		var EV_DOWN   = hasPointer ? 'pointerdown'   : 'mousedown';
		var EV_MOVE   = hasPointer ? 'pointermove'   : 'mousemove';
		var EV_UP     = hasPointer ? 'pointerup'     : 'mouseup';
		var EV_CANCEL = hasPointer ? 'pointercancel' : 'blur';

		var geomState = { left: 0, top: 0, width: 1000, height: 700, fullscreen: false };

		function storageKey() {
			var sw = (typeof screen !== 'undefined' && screen.width)  ? screen.width  : 0;
			var sh = (typeof screen !== 'undefined' && screen.height) ? screen.height : 0;
			return 'dbx.planCompare.geom.' + sw + 'x' + sh;
		}

		function defaultGeom() {
			var vw = window.innerWidth  || 1280;
			var vh = window.innerHeight || 800;
			var minW = Math.min(MIN_W, Math.max(280, vw - 16));
			var minH = Math.min(MIN_H, Math.max(220, vh - 16));
			var w = Math.min(1380, Math.max(minW, Math.round(vw * 0.94)));
			var h = Math.min(920,  Math.max(minH, Math.round(vh * 0.88)));
			return {
				left:   Math.max(8, Math.round((vw - w) / 2)),
				top:    Math.max(8, Math.round((vh - h) / 2)),
				width:  w,
				height: h
			};
		}

		function clampForOpen(g) {
			var vw = window.innerWidth  || 1280;
			var vh = window.innerHeight || 800;
			var minW = Math.min(MIN_W, Math.max(280, vw - 16));
			var minH = Math.min(MIN_H, Math.max(220, vh - 16));
			var w = Math.max(minW, Math.min(Math.round(g.width),  Math.max(minW, vw - 16)));
			var h = Math.max(minH, Math.min(Math.round(g.height), Math.max(minH, vh - 16)));
			var maxL = Math.max(8, vw - w - 8);
			var maxT = Math.max(8, vh - h - 8);
			return {
				left:   Math.max(8, Math.min(Math.round(g.left), maxL)),
				top:    Math.max(8, Math.min(Math.round(g.top),  maxT)),
				width:  w,
				height: h
			};
		}

		function clampForDrag(l, t, w) {
			var vw = window.innerWidth  || 1280;
			var vh = window.innerHeight || 800;
			var minVisX = Math.min(160, Math.max(80, Math.round(w * 0.25)));
			return {
				left: Math.max(minVisX - w, Math.min(Math.round(l), vw - minVisX)),
				top:  Math.max(0, Math.min(Math.round(t), Math.max(0, vh - 52)))
			};
		}

		function loadSavedGeom() {
			var def = defaultGeom();
			var res = { left: def.left, top: def.top, width: def.width, height: def.height, fullscreen: false };
			try {
				var raw = window.localStorage.getItem(storageKey());
				if (raw) {
					var parsed = JSON.parse(raw);
					if (parsed && typeof parsed === 'object') {
						if (isFinite(parsed.width) && parsed.width > 0 && isFinite(parsed.height) && parsed.height > 0) {
							res.width  = parsed.width;
							res.height = parsed.height;
						}
						if (isFinite(parsed.left) && isFinite(parsed.top)) {
							res.left = parsed.left;
							res.top  = parsed.top;
						}
						res.fullscreen = !!parsed.fullscreen;
					}
				}
			} catch (e) {}
			var clamped = clampForOpen(res);
			clamped.fullscreen = res.fullscreen;
			return clamped;
		}

		function saveGeom() {
			try {
				window.localStorage.setItem(storageKey(), JSON.stringify({
					left:       Math.round(geomState.left),
					top:        Math.round(geomState.top),
					width:      Math.round(geomState.width),
					height:     Math.round(geomState.height),
					fullscreen: !!geomState.fullscreen
				}));
			} catch (e) {}
		}

		function applyGeom() {
			var vw = window.innerWidth  || 1280;
			var vh = window.innerHeight || 800;
			if (geomState.fullscreen) {
				dialogEl.classList.add('pc-fullscreen');
				dialogEl.style.left   = '0px';
				dialogEl.style.top    = '0px';
				dialogEl.style.width  = vw + 'px';
				dialogEl.style.height = vh + 'px';
				if (maxBtn) {
					maxBtn.title = 'Normal size (or double-click header)';
					maxBtn.innerHTML = '<i class="fa fa-compress"></i>';
				}
			} else {
				dialogEl.classList.remove('pc-fullscreen');
				dialogEl.style.left   = Math.round(geomState.left)   + 'px';
				dialogEl.style.top    = Math.round(geomState.top)    + 'px';
				dialogEl.style.width  = Math.round(geomState.width)  + 'px';
				dialogEl.style.height = Math.round(geomState.height) + 'px';
				if (maxBtn) {
					maxBtn.title = 'Full screen (or double-click header)';
					maxBtn.innerHTML = '<i class="fa fa-expand"></i>';
				}
			}
		}

		function syncTheme() {
			var isDark = (document.documentElement.getAttribute('data-theme') === 'dark')
				|| document.documentElement.classList.contains('dbx-sp-dark')
				|| (typeof root !== 'undefined' && root._colorSchema === 'dark');
			modalEl.classList.toggle('pc-dark', !!isDark);
		}

		function toggleFullscreen() {
			geomState.fullscreen = !geomState.fullscreen;
			if (!geomState.fullscreen) {
				var c = clampForOpen(geomState);
				geomState.left   = c.left;
				geomState.top    = c.top;
				geomState.width  = c.width;
				geomState.height = c.height;
			}
			applyGeom();
			saveGeom();
		}

		if (maxBtn) {
			maxBtn.addEventListener('click', function (ev) {
				ev.stopPropagation();
				toggleFullscreen();
			});
		}

		headerEl.addEventListener('dblclick', function (ev) {
			if (ev.target && ev.target.closest && ev.target.closest('button, a, input, select, textarea, .btn-close')) {
				return;
			}
			toggleFullscreen();
		});

		// Drag (move) by header
		headerEl.addEventListener(EV_DOWN, function (ev) {
			if (ev.button !== 0 || geomState.fullscreen) return;
			if (ev.target && ev.target.closest && ev.target.closest('button, a, input, select, textarea, .btn-close')) {
				return;
			}
			ev.preventDefault();
			var startX = ev.clientX;
			var startY = ev.clientY;
			var startL = geomState.left;
			var startT = geomState.top;
			document.body.classList.add('pc-no-select');

			function onMove(moveEv) {
				var c = clampForDrag(startL + (moveEv.clientX - startX), startT + (moveEv.clientY - startY), geomState.width);
				geomState.left = c.left;
				geomState.top  = c.top;
				dialogEl.style.left = c.left + 'px';
				dialogEl.style.top  = c.top  + 'px';
			}
			function onUp() {
				window.removeEventListener(EV_MOVE,   onMove);
				window.removeEventListener(EV_UP,     onUp);
				window.removeEventListener(EV_CANCEL, onUp);
				document.body.classList.remove('pc-no-select');
				saveGeom();
			}
			window.addEventListener(EV_MOVE,   onMove);
			window.addEventListener(EV_UP,     onUp);
			window.addEventListener(EV_CANCEL, onUp);
		});

		// 8-direction resize handles
		var CURSOR_BY_DIR = {
			n: 'ns-resize', s: 'ns-resize', e: 'ew-resize', w: 'ew-resize',
			nw: 'nwse-resize', se: 'nwse-resize', ne: 'nesw-resize', sw: 'nesw-resize'
		};
		var handles = dialogEl.querySelectorAll('.pc-resize-handle');
		for (var i = 0; i < handles.length; i++) {
			(function (handle) {
				handle.addEventListener(EV_DOWN, function (ev) {
					if (ev.button !== 0 || geomState.fullscreen) return;
					ev.preventDefault();
					ev.stopPropagation();
					var dir    = handle.getAttribute('data-pc-dir') || '';
					var startX = ev.clientX;
					var startY = ev.clientY;
					var startL = geomState.left;
					var startT = geomState.top;
					var startW = geomState.width;
					var startH = geomState.height;
					document.body.classList.add('pc-no-select');
					var prevCursor = document.body.style.cursor;
					document.body.style.cursor = CURSOR_BY_DIR[dir] || '';

					function onMove(moveEv) {
						var dx = moveEv.clientX - startX;
						var dy = moveEv.clientY - startY;
						var vw = window.innerWidth  || 1280;
						var vh = window.innerHeight || 800;
						var minW = Math.min(MIN_W, Math.max(280, vw - 16));
						var minH = Math.min(MIN_H, Math.max(220, vh - 16));
						var l = startL, t = startT, w = startW, h = startH;

						if (dir.indexOf('e') >= 0) {
							var maxW = Math.max(startW, vw - startL);
							w = Math.max(minW, Math.min(startW + dx, maxW));
						}
						if (dir.indexOf('w') >= 0) {
							var right = startL + startW;
							l = Math.max(0, Math.min(startL + dx, right - minW));
							w = right - l;
						}
						if (dir.indexOf('s') >= 0) {
							var maxH = Math.max(startH, vh - startT);
							h = Math.max(minH, Math.min(startH + dy, maxH));
						}
						if (dir.indexOf('n') >= 0) {
							var bottom = startT + startH;
							t = Math.max(0, Math.min(startT + dy, bottom - minH));
							h = bottom - t;
						}
						geomState.left   = Math.round(l);
						geomState.top    = Math.round(t);
						geomState.width  = Math.round(w);
						geomState.height = Math.round(h);
						applyGeom();
					}
					function onUp() {
						window.removeEventListener(EV_MOVE,   onMove);
						window.removeEventListener(EV_UP,     onUp);
						window.removeEventListener(EV_CANCEL, onUp);
						document.body.classList.remove('pc-no-select');
						document.body.style.cursor = prevCursor;
						saveGeom();
					}
					window.addEventListener(EV_MOVE,   onMove);
					window.addEventListener(EV_UP,     onUp);
					window.addEventListener(EV_CANCEL, onUp);
				});
			})(handles[i]);
		}

		// Keep dialog within viewport if the browser window is resized while open
		window.addEventListener('resize', function () {
			if (!modalEl.classList.contains('show')) return;
			if (!geomState.fullscreen) {
				var c = clampForOpen(geomState);
				geomState.left   = c.left;
				geomState.top    = c.top;
				geomState.width  = c.width;
				geomState.height = c.height;
			}
			applyGeom();
		});

		modalEl._pcPrepareOpen = function () {
			syncTheme();
			geomState = loadSavedGeom();
			applyGeom();
		};
		modalEl.addEventListener('show.bs.modal', function (e) {
			if (e.target === modalEl) modalEl._pcPrepareOpen();
		});
	}

	function renderComparisonHtml(planA, planB, diff, diffOnly) {
		var verdictCls = diff.verdictLevel === 'warn' ? 'pc-verdict-warn' : (diff.verdictLevel === 'info' ? 'pc-verdict-info' : 'pc-verdict-ok');
		var verdictIcon = diff.verdictLevel === 'warn' ? '&#9888; ' : (diff.verdictLevel === 'info' ? '&#8505; ' : '&#10003; ');

		var html = '';
		// 1. Verdict banner
		html += '<div class="pc-verdict ' + verdictCls + '">'
			+ '<div class="pc-verdict-title">' + verdictIcon + esc(diff.verdictHeadline) + '</div>'
			+ '<ul>' + diff.verdictBullets.map(function (b) { return '<li>' + esc(b) + '</li>'; }).join('') + '</ul>'
			+ '</div>';

		// 2. Timing, Cost & Shape Matrix
		var metricDiffCnt = diff.metricRows.filter(function (r) { return r.status !== 'same'; }).length;
		html += '<details class="pc-section" open>'
			+ '<summary>'
			+   '<span>&#128202; Timing, Cost &amp; Shape Matrix</span>'
			+   '<span class="pc-pill ' + (metricDiffCnt > 0 ? 'pc-pill-info' : 'pc-pill-ok') + '">' + metricDiffCnt + ' differing / ' + diff.metricRows.length + ' metrics</span>'
			+ '</summary>'
			+ '<div class="pc-section-body">'
			+   '<table class="pc-tbl">'
			+     '<thead><tr><th>Metric</th><th class="pc-num">Plan A ' + (planA.shapeLetter ? '[' + esc(planA.shapeLetter) + ']' : '') + '</th><th class="pc-num">Plan B ' + (planB.shapeLetter ? '[' + esc(planB.shapeLetter) + ']' : '') + '</th><th class="pc-num">Delta (B vs A)</th></tr></thead>'
			+     '<tbody>';
		var lastGrp = '';
		diff.metricRows.forEach(function (r) {
			if (r.group !== lastGrp) {
				lastGrp = r.group;
				html += '<tr class="pc-grp-row"><td colspan="4">' + esc(r.group) + '</td></tr>';
			}
			var rowCls = r.status === 'warn' ? 'pc-row-warn' : (r.status === 'good' ? 'pc-row-good' : (r.status === 'diff' ? 'pc-row-est' : ''));
			html += '<tr class="' + rowCls + '"' + (r.tip ? ' title="' + esc(r.tip) + '"' : '') + '>'
				+ '<td>' + esc(r.label) + '</td>'
				+ '<td class="pc-num">' + esc(r.valA) + '</td>'
				+ '<td class="pc-num">' + esc(r.valB) + '</td>'
				+ '<td class="pc-num" style="font-weight:600;">' + esc(r.deltaText) + '</td>'
				+ '</tr>';
		});
		html += '</tbody></table></div></details>';

		// 3. Table Access & Index Diff
		var tblStructCnt = diff.tableRows.filter(function (t) { return t.status === 'changed' || t.status === 'added' || t.status === 'removed'; }).length;
		var tblEstCnt    = diff.tableRows.filter(function (t) { return t.status === 'est_only'; }).length;
		var tblBadgeCls  = tblStructCnt > 0 ? 'pc-pill-warn' : (tblEstCnt > 0 ? 'pc-pill-info' : 'pc-pill-ok');
		var tblBadgeTxt  = tblStructCnt > 0 ? (tblStructCnt + ' access change' + (tblStructCnt > 1 ? 's' : ''))
			: (tblEstCnt > 0 ? (tblEstCnt + ' estimate shift' + (tblEstCnt > 1 ? 's' : '')) : 'All ' + diff.tableRows.length + ' identical');
		html += '<details class="pc-section"' + (tblStructCnt > 0 || tblEstCnt > 0 || diff.tableRows.length <= 12 ? ' open' : '') + '>'
			+ '<summary>'
			+   '<span>&#128269; Table Access &amp; Index Diff</span>'
			+   '<span class="pc-pill ' + tblBadgeCls + '">' + esc(tblBadgeTxt) + '</span>'
			+ '</summary>'
			+ '<div class="pc-section-body">';
		if (diff.tableRows.length === 0) {
			html += '<div class="pc-muted">No user table scans or seeks found in either plan.</div>';
		} else {
			html += '<table class="pc-tbl"><thead><tr>'
				+ '<th>Table / Alias</th><th>Plan A Access</th><th>Plan B Access</th><th>Differences</th>'
				+ '</tr></thead><tbody>';
			diff.tableRows.forEach(function (t) {
				var cls = t.status === 'changed' ? 'pc-row-changed'
					: (t.status === 'added' ? 'pc-row-added'
					: (t.status === 'removed' ? 'pc-row-removed'
					: (t.status === 'est_only' ? 'pc-row-est' : '')));
				var nameCell = '<strong>' + esc(t.tableName) + '</strong>'
					+ (t.alias && t.alias !== t.tableName ? ' <span class="pc-muted pc-mono">(' + esc(t.alias) + ')</span>' : '');
				var fmtSide = function (s) {
					if (!s) return '<span class="pc-muted">(absent)</span>';
					var p1 = '<strong>' + esc(s.op) + '</strong>' + (s.indexName ? ' <span class="pc-mono">[' + esc(s.indexName) + ']</span>' : '');
					var tags = [];
					if (s.coverage)    tags.push(s.coverage);
					if (s.positioning) tags.push(s.positioning);
					if (s.ioSizeKb)    tags.push(s.ioSizeKb + 'KB');
					if (s.bufRepl)     tags.push(s.bufRepl);
					if (s.ordered)     tags.push(s.ordered);
					if (s.lookup)      tags.push('Lookup');
					var stats = [];
					if (s.estRows !== null) stats.push('estRows ' + fmtNum(s.estRows));
					if (s.actRows !== null) stats.push('actRows ' + fmtNum(s.actRows));
					if (s.estLio  !== null) stats.push('estLIO ' + fmtNum(s.estLio));
					if (s.actLio  !== null) stats.push('actLIO ' + fmtNum(s.actLio));
					if (s.subtreeCost !== null && s.estLio === null) stats.push('cost ' + fmtCost(s.subtreeCost));
					return p1
						+ (tags.length  ? '<div class="pc-muted" style="font-size:11px;">' + esc(tags.join(' \u00b7 ')) + '</div>' : '')
						+ (stats.length ? '<div class="pc-mono pc-muted" style="font-size:11px;">' + esc(stats.join(', ')) + '</div>' : '');
				};
				var diffTxt = t.changes.concat(t.estChanges);
				html += '<tr class="' + cls + '">'
					+ '<td>' + nameCell + '</td>'
					+ '<td>' + fmtSide(t.a) + '</td>'
					+ '<td>' + fmtSide(t.b) + '</td>'
					+ '<td>' + (diffTxt.length ? esc(diffTxt.join('; ')) : '<span class="pc-muted">= same</span>') + '</td>'
					+ '</tr>';
			});
			html += '</tbody></table>';
		}
		html += '</div></details>';

		// 4. Operator Tree Diff
		var visibleOps = diffOnly ? diff.opDiffRows.filter(function (r) { return r.status !== 'same'; }) : diff.opDiffRows;
		var opBadgeCls = !diff.sameShape ? 'pc-pill-warn' : (diff.opDiffCount > 0 ? 'pc-pill-info' : 'pc-pill-ok');
		html += '<details class="pc-section"' + (diff.opDiffCount > 0 ? ' open' : '') + '>'
			+ '<summary>'
			+   '<span>&#127795; Operator Tree Diff</span>'
			+   '<span style="display:flex;align-items:center;gap:10px;">'
			+     '<label style="font-weight:400;font-size:11.5px;margin:0;cursor:pointer;" onclick="event.stopPropagation();">'
			+       '<input type="checkbox" id="dbx-pc-diffOnly"' + (diffOnly ? ' checked' : '') + '> Differences only'
			+     '</label>'
			+     '<span class="pc-pill ' + opBadgeCls + '">' + diff.opDiffCount + ' diff / ' + diff.opDiffRows.length + ' ops</span>'
			+   '</span>'
			+ '</summary>'
			+ '<div class="pc-section-body">';
		if (visibleOps.length === 0) {
			html += '<div class="pc-muted">All ' + diff.opDiffRows.length + ' operators match (structure, properties, and estimates). Uncheck <strong>Differences only</strong> to inspect the full aligned tree.</div>';
		} else {
			html += '<table class="pc-tbl"><thead><tr>'
				+ '<th style="width:76px;">Status</th><th>Plan A Operator</th><th>Plan B Operator</th><th>Differences</th>'
				+ '</tr></thead><tbody>';
			visibleOps.forEach(function (r) {
				var cls = r.status === 'changed' ? 'pc-row-changed'
					: (r.status === 'added' ? 'pc-row-added'
					: (r.status === 'removed' ? 'pc-row-removed'
					: (r.status === 'est_changed' ? 'pc-row-est' : '')));
				var stPill = r.status === 'changed' ? '<span class="pc-pill pc-pill-warn">Changed</span>'
					: (r.status === 'added' ? '<span class="pc-pill pc-pill-add">+ Added</span>'
					: (r.status === 'removed' ? '<span class="pc-pill pc-pill-rem">- Removed</span>'
					: (r.status === 'est_changed' ? '<span class="pc-pill pc-pill-info">Estimates</span>'
					: '<span class="pc-muted">=</span>')));
				var indentPx = Math.min(r.depth, 12) * 12;
				var fmtOp = function (n) {
					if (!n) return '<span class="pc-muted">-</span>';
					var idTag = n.id !== '' ? ' <span class="pc-muted pc-mono">#' + esc(n.id) + '</span>' : '';
					var propsTxt = summarizeNodeProps(n);
					var m = n.metrics || {};
					var mBits = [];
					if (m.estRows !== null) mBits.push('estRows=' + fmtNum(m.estRows));
					if (m.estLio  !== null) mBits.push('estLIO=' + fmtNum(m.estLio));
					if (m.actLio  !== null) mBits.push('actLIO=' + fmtNum(m.actLio));
					if (m.subtreeCost !== null && m.estLio === null) mBits.push('cost=' + fmtCost(m.subtreeCost));
					return '<div style="padding-left:' + indentPx + 'px;">'
						+ '<strong>' + esc(n.op) + '</strong>' + idTag
						+ (propsTxt ? '<div class="pc-muted" style="font-size:11px;">' + esc(propsTxt) + '</div>' : '')
						+ (mBits.length ? '<div class="pc-mono pc-muted" style="font-size:10.5px;">' + esc(mBits.join(', ')) + '</div>' : '')
						+ '</div>';
				};
				var notes = r.structDiffs.concat(r.estDiffs);
				html += '<tr class="' + cls + '">'
					+ '<td>' + stPill + '</td>'
					+ '<td>' + fmtOp(r.sideA) + '</td>'
					+ '<td>' + fmtOp(r.sideB) + '</td>'
					+ '<td>' + (notes.length ? esc(notes.join('; ')) : '<span class="pc-muted">=</span>') + '</td>'
					+ '</tr>';
			});
			html += '</tbody></table>';
		}
		html += '</div></details>';

		// 5. Compile & Exec Parameters Diff
		var pDiffCnt = diff.paramRows.filter(function (p) { return p.compileDiff || p.execDiff; }).length;
		var hasExecCol = diff.paramRows.some(function (p) { return p.execA !== null || p.execB !== null; });
		html += '<details class="pc-section"' + (pDiffCnt > 0 ? ' open' : '') + '>'
			+ '<summary>'
			+   '<span>&#128295; Compile &amp; Exec Parameters (Parameter Sniffing Check)</span>'
			+   '<span class="pc-pill ' + (pDiffCnt > 0 ? 'pc-pill-warn' : 'pc-pill-ok') + '">'
			+     (diff.paramRows.length === 0 ? 'None captured' : (pDiffCnt > 0 ? pDiffCnt + ' differing / ' + diff.paramRows.length : 'All ' + diff.paramRows.length + ' match'))
			+   '</span>'
			+ '</summary>'
			+ '<div class="pc-section-body">';
		if (diff.paramRows.length === 0) {
			html += '<div class="pc-muted">No compile/exec parameters were recorded in either plan XML.</div>';
		} else {
			html += '<table class="pc-tbl"><thead><tr>'
				+ '<th>Parameter</th><th>Type</th><th>Compile (Plan A)</th><th>Compile (Plan B)</th>'
				+ (hasExecCol ? '<th>Exec (Plan A)</th><th>Exec (Plan B)</th>' : '')
				+ '</tr></thead><tbody>';
			diff.paramRows.forEach(function (p) {
				var cls = p.compileDiff ? 'pc-row-changed' : (p.execDiff ? 'pc-row-est' : '');
				html += '<tr class="' + cls + '">'
					+ '<td class="pc-mono"><strong>' + esc(p.name) + '</strong></td>'
					+ '<td class="pc-mono pc-muted">' + esc(p.type || '-') + '</td>'
					+ '<td class="pc-mono">' + esc(p.compileA !== null ? p.compileA : '-') + '</td>'
					+ '<td class="pc-mono">' + esc(p.compileB !== null ? p.compileB : '-') + '</td>'
					+ (hasExecCol
						? '<td class="pc-mono">' + esc(p.execA !== null ? p.execA : '-') + '</td>'
						  + '<td class="pc-mono">' + esc(p.execB !== null ? p.execB : '-') + '</td>'
						: '')
					+ '</tr>';
			});
			html += '</tbody></table>';
		}
		html += '</div></details>';

		return html;
	}

	function openModal(opts) {
		opts = opts || {};
		var modalEl = ensureModalInjected();
		if (!modalEl) return;

		var analysis = opts.analysis || analyzePlans(opts.vendor, opts.plans || []);
		var validPlans = [];
		var origToValid = {};
		analysis.plans.forEach(function (p, origIdx) {
			if (p) {
				origToValid[origIdx] = validPlans.length;
				validPlans.push(p);
			}
		});

		var titleEl    = document.getElementById('dbx-pc-title');
		var subtitleEl = document.getElementById('dbx-pc-subtitle');
		var selA       = document.getElementById('dbx-pc-selA');
		var selB       = document.getElementById('dbx-pc-selB');
		var swapBtn    = document.getElementById('dbx-pc-swap');
		var contentEl  = document.getElementById('dbx-pc-content');
		var footerLeft = document.getElementById('dbx-pc-footer-left');
		var llmBtn     = document.getElementById('dbx-pc-llm-btn');
		var llmPrevBtn = document.getElementById('dbx-pc-llm-preview-btn');

		if (titleEl) {
			titleEl.textContent = opts.title || ('Compare Execution Plans (' + (analysis.vendor === 'ase' ? 'SAP ASE' : 'SQL Server') + ')');
		}
		if (subtitleEl) {
			var subParts = [];
			if (opts.subtitle) subParts.push(opts.subtitle);
			subParts.push(validPlans.length + ' plans \u00b7 ' + analysis.verdictLabel);
			subtitleEl.textContent = subParts.join(' \u00b7 ');
		}

		if (validPlans.length < 2) {
			if (contentEl) contentEl.innerHTML = '<div class="pc-verdict pc-verdict-info">At least 2 parseable XML execution plans are required to compare.</div>';
			showBootstrapModal(modalEl);
			return;
		}

		// Populate selectors
		var optionsHtml = validPlans.map(function (p, i) {
			return '<option value="' + i + '">' + esc(formatPlanOptionText(p, i)) + '</option>';
		}).join('');
		selA.innerHTML = optionsHtml;
		selB.innerHTML = optionsHtml;

		var defPair = opts.initialPair || analysis.defaultPair || [0, 1];
		var idxA = origToValid.hasOwnProperty(defPair[0]) ? origToValid[defPair[0]] : 0;
		var idxB = origToValid.hasOwnProperty(defPair[1]) ? origToValid[defPair[1]] : (validPlans.length > 1 ? 1 : 0);
		if (idxA === idxB && validPlans.length > 1) idxB = (idxA === 0 ? 1 : 0);

		selA.value = String(idxA);
		selB.value = String(idxB);

		var state = {
			idxA: idxA,
			idxB: idxB,
			diffOnly: true,
			lastDiff: null
		};

		function render() {
			var pA = validPlans[state.idxA];
			var pB = validPlans[state.idxB];
			if (!pA || !pB) return;
			var diff = compareNormalizedPlans(pA, pB);
			state.lastDiff = diff;
			contentEl.innerHTML = renderComparisonHtml(pA, pB, diff, state.diffOnly);
			if (footerLeft) {
				footerLeft.textContent = 'Comparing Plan ' + (state.idxA + 1) + ' [' + (pA.shapeLetter || 'A') + '] vs Plan ' + (state.idxB + 1) + ' [' + (pB.shapeLetter || 'B') + ']';
			}
			var chk = document.getElementById('dbx-pc-diffOnly');
			if (chk) {
				chk.addEventListener('change', function () {
					state.diffOnly = chk.checked;
					render();
				});
			}
		}

		selA.onchange = function () { state.idxA = parseInt(selA.value, 10) || 0; render(); };
		selB.onchange = function () { state.idxB = parseInt(selB.value, 10) || 0; render(); };
		swapBtn.onclick = function () {
			var tmp = state.idxA;
			state.idxA = state.idxB;
			state.idxB = tmp;
			selA.value = String(state.idxA);
			selB.value = String(state.idxB);
			render();
		};

		// Wire LLM Compare buttons
		var hasLlmLib = (typeof root !== 'undefined' && root.dbxLlmAdvice && typeof root.dbxLlmAdvice.open === 'function')
			|| typeof opts.onCompareWithLlm === 'function';

		function triggerLlm(isPreview) {
			var pA = validPlans[state.idxA];
			var pB = validPlans[state.idxB];
			if (!pA || !pB || !state.lastDiff) return;
			var payload = buildLlmComparePayload(pA, pB, state.lastDiff, Object.assign({}, opts, { preview: !!isPreview }));
			if (typeof opts.onCompareWithLlm === 'function') {
				opts.onCompareWithLlm(payload, pA, pB, state.lastDiff, !!isPreview);
			} else if (typeof root !== 'undefined' && root.dbxLlmAdvice && typeof root.dbxLlmAdvice.open === 'function') {
				root.dbxLlmAdvice.open(payload);
			}
		}

		if (llmBtn) {
			llmBtn.onclick = function () { triggerLlm(false); };
			if (!hasLlmLib) {
				llmBtn.style.display = 'none';
			} else if (opts.llmEnabled !== undefined) {
				llmBtn.style.display = opts.llmEnabled ? '' : 'none';
			} else if (typeof root !== 'undefined' && root.dbxLlmAdvice && typeof root.dbxLlmAdvice.isEnabled === 'function') {
				llmBtn.style.display = 'none';
				try {
					var res = root.dbxLlmAdvice.isEnabled();
					if (res && typeof res.then === 'function') {
						res.then(function (enabled) {
							if (llmBtn) llmBtn.style.display = enabled ? '' : 'none';
						});
					} else {
						llmBtn.style.display = res ? '' : 'none';
					}
				} catch (e) {
					llmBtn.style.display = 'none';
				}
			} else {
				llmBtn.style.display = 'none';
			}
		}
		if (llmPrevBtn) {
			llmPrevBtn.style.display = hasLlmLib ? '' : 'none';
			llmPrevBtn.onclick = function () { triggerLlm(true); };
		}

		render();
		showBootstrapModal(modalEl);
	}

	function showBootstrapModal(modalEl) {
		if (typeof modalEl._pcPrepareOpen === 'function') {
			modalEl._pcPrepareOpen();
		}
		if (typeof root !== 'undefined' && root.bootstrap && root.bootstrap.Modal) {
			root.bootstrap.Modal.getOrCreateInstance(modalEl).show();
		} else if (typeof root !== 'undefined' && root.jQuery && typeof root.jQuery(modalEl).modal === 'function') {
			root.jQuery(modalEl).modal('show');
		}
	}

	// =========================================================================
	// Export
	// =========================================================================

	var api = {
		parseAsePlanXml:        parseAsePlanXml,
		parseAseMultiPlanXml:   parseAseMultiPlanXml,
		parseSqlServerPlanXml:  parseSqlServerPlanXml,
		analyzePlans:           analyzePlans,
		compareNormalizedPlans: compareNormalizedPlans,
		buildLlmComparePayload: buildLlmComparePayload,
		openModal:              openModal,
		_fmtUs:                 fmtUs,
		_fmtMs:                 fmtMs
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = api;
	}
	if (root) {
		root.DbxPlanCompare = api;
	}
})(typeof window !== 'undefined' ? window : (typeof global !== 'undefined' ? global : this));

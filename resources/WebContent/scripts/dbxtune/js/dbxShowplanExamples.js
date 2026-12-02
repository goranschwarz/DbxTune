/**
 * dbxShowplanExamples.js — Shared example execution plans and uniform paste-form state
 * management for all six DbxCentral standalone Showplan Viewer pages:
 *   /showplan/sqlserver, /showplan/ase, /showplan/postgres,
 *   /showplan/oracle, /showplan/mysql, /showplan/db2
 *
 * Provides:
 *   - DbxShowplanExamples.getList(vendor)
 *   - DbxShowplanExamples.mountDropdown(vendor, mountElOrId, onSelect)
 *   - DbxShowplanExamples.initPageState(opts)
 *       Uniform POST / #plan= hash / sessionStorage draft handling, file load & drag-drop,
 *       server-name autocomplete, SQL Text status indicator, Clear button, Example Plan
 *       dropdown, and client-side dialog opening (so closing the dialog always preserves
 *       every input field behind it).
 */
window.DbxShowplanExamples = (function () {
	'use strict';

	var DRAFT_KEY_PREFIX = 'dbxtune.showplan.draft.';
	var MAX_DRAFT_BYTES  = 2 * 1024 * 1024; // cap sessionStorage writes at ~2 MB so huge plans never choke storage

	function escHtml(s) {
		return String(s == null ? '' : s)
			.replace(/&/g, '&amp;')
			.replace(/</g, '&lt;')
			.replace(/>/g, '&gt;')
			.replace(/"/g, '&quot;')
			.replace(/'/g, '&#39;');
	}

	function _readDraft(vendor) {
		try {
			var raw = window.sessionStorage.getItem(DRAFT_KEY_PREFIX + vendor);
			if (!raw) return null;
			var obj = JSON.parse(raw);
			return (obj && typeof obj === 'object') ? obj : null;
		} catch (e) {
			return null;
		}
	}

	function _writeDraft(vendor, data) {
		try {
			var payload = JSON.stringify(data || {});
			if (payload.length > MAX_DRAFT_BYTES) {
				// Still keep the smaller metadata fields even if a multi-MB plan exceeds storage quota
				window.sessionStorage.setItem(DRAFT_KEY_PREFIX + vendor, JSON.stringify({
					plan: '', sql: (data.sql || '').slice(0, 65536),
					srv: data.srv || '', dbname: data.dbname || ''
				}));
				return;
			}
			window.sessionStorage.setItem(DRAFT_KEY_PREFIX + vendor, payload);
		} catch (e) { /* storage disabled or quota full - ignore */ }
	}

	function _clearDraft(vendor) {
		try { window.sessionStorage.removeItem(DRAFT_KEY_PREFIX + vendor); } catch (e) {}
	}

	function _populateServerDatalist(datalistId) {
		if (!datalistId) return;
		var dl = document.getElementById(datalistId);
		if (!dl || dl.getAttribute('data-loaded') === 'true') return;
		dl.setAttribute('data-loaded', 'true');
		fetch('/api/sessions').then(function (r) { return r.json(); }).then(function (list) {
			(list || []).forEach(function (entry) {
				if (!entry || !entry.serverName) return;
				var opt = document.createElement('option');
				opt.value = entry.serverName;
				dl.appendChild(opt);
			});
		}).catch(function () {});
	}

	/**
	 * Renders a Bootstrap 5 dropdown button with example plans for a vendor into mountElOrId.
	 */
	function mountDropdown(vendor, mountElOrId, onSelect) {
		var mount = typeof mountElOrId === 'string' ? document.getElementById(mountElOrId) : mountElOrId;
		if (!mount) return;
		var list = getList(vendor);
		if (!list.length) return;

		var btnId = 'dbx-sp-examples-btn-' + vendor;
		var html = ''
			+ '<div class="dropdown d-inline-block ms-2">'
			+ '  <button type="button" class="btn btn-outline-secondary btn-sm dropdown-toggle" id="' + btnId + '"'
			+ '          data-bs-toggle="dropdown" aria-expanded="false"'
			+ '          title="Load a sample execution plan (small to complex) to showcase the viewer">'
			+ '    &#128203; Load Example Plan'
			+ '  </button>'
			+ '  <ul class="dropdown-menu shadow-sm" aria-labelledby="' + btnId + '" style="min-width:340px;max-width:460px;">'
			+ '    <li><h6 class="dropdown-header">Sample Execution Plans (Small &rarr; Complex)</h6></li>';

		list.forEach(function (ex, idx) {
			var badgeCls = ex.badgeClass || 'bg-secondary';
			html += ''
				+ '    <li>'
				+ '      <a class="dropdown-item py-2" href="#" data-example-idx="' + idx + '" style="white-space:normal;">'
				+ '        <div class="d-flex align-items-center gap-2">'
				+ '          <span class="badge ' + escHtml(badgeCls) + '" style="min-width:64px;font-size:0.72em;">' + escHtml(ex.badge) + '</span>'
				+ '          <span class="fw-semibold" style="font-size:0.88em;">' + escHtml(ex.label) + '</span>'
				+ '        </div>'
				+ '        <div class="text-muted" style="font-size:0.76em;margin-top:2px;margin-left:72px;">' + escHtml(ex.description) + '</div>'
				+ '      </a>'
				+ '    </li>';
		});

		html += ''
			+ '  </ul>'
			+ '</div>';

		mount.innerHTML = html;
		mount.addEventListener('click', function (e) {
			var a = e.target.closest('a[data-example-idx]');
			if (!a) return;
			e.preventDefault();
			var idx = parseInt(a.getAttribute('data-example-idx'), 10);
			if (isNaN(idx) || !list[idx]) return;
			if (typeof onSelect === 'function') onSelect(list[idx]);
		});
	}

	/**
	 * Wires uniform paste-form state management for a standalone Showplan page.
	 *
	 * Precedence on load:
	 *   1) opts.initialPost (when initialPost.plan is non-empty)
	 *   2) URL hash fragment (#plan=...&sql=...&srv=...&dbname=...&workloadData=...&dbmsVersion=...&savedContext=...&isXml=...&selectedPlanId=...)
	 *   3) sessionStorage draft for opts.vendor (restores fields without auto-opening modal)
	 */
	function initPageState(opts) {
		if (!opts || !opts.vendor) return null;

		var planEl    = document.getElementById(opts.planId    || 'plan');
		var sqlEl     = document.getElementById(opts.sqlId     || 'sql');
		var srvEl     = document.getElementById(opts.srvId     || 'srv');
		var dbnameEl  = document.getElementById(opts.dbnameId  || 'dbname');
		var detailsEl = opts.detailsId ? document.getElementById(opts.detailsId) : null;
		var summaryEl = opts.summaryId ? document.getElementById(opts.summaryId) : null;
		var msgEl     = opts.msgId     ? document.getElementById(opts.msgId)     : null;
		var formEl    = opts.formId    ? document.getElementById(opts.formId)    : document.getElementById('showplan-form');
		var fileEl    = opts.fileInputId ? document.getElementById(opts.fileInputId) : null;
		var clearEl   = opts.clearBtnId  ? document.getElementById(opts.clearBtnId)  : null;

		// Preserve hidden POST/hash context (workloadData, dbmsVersion, savedContext, isXml, selectedPlanId)
		// while the user closes and re-opens the same plan; cleared when the user edits/replaces the plan.
		var stickyPlanText = null;
		var stickyMeta     = {};

		function getValues() {
			return {
				plan:   planEl   ? planEl.value          : '',
				sql:    sqlEl    ? sqlEl.value           : '',
				srv:    srvEl    ? srvEl.value.trim()    : '',
				dbname: dbnameEl ? dbnameEl.value.trim() : ''
			};
		}

		function setValues(vals) {
			if (planEl   && vals.plan   !== undefined) planEl.value   = vals.plan   || '';
			if (sqlEl    && vals.sql    !== undefined) sqlEl.value    = vals.sql    || '';
			if (srvEl    && vals.srv    !== undefined) srvEl.value    = vals.srv    || '';
			if (dbnameEl && vals.dbname !== undefined) dbnameEl.value = vals.dbname || '';
		}

		function saveDraft() {
			var v = getValues();
			if (!v.plan && !v.sql && !v.srv && !v.dbname) {
				_clearDraft(opts.vendor);
				return;
			}
			_writeDraft(opts.vendor, v);
		}

		function checkSqlText() {
			if (!summaryEl) return;
			var planText = planEl ? planEl.value : '';
			var sqlText  = sqlEl  ? sqlEl.value  : '';
			var hasSqlInPlan = (typeof opts.hasEmbeddedSql === 'function') ? !!opts.hasEmbeddedSql(planText) : false;

			if (sqlText.trim()) {
				summaryEl.innerHTML = 'SQL Text (optional) &mdash; <span style="color:#198754;">SQL text provided below</span>'
					+ (hasSqlInPlan ? ' <span class="text-muted">(plan also contains SQL)</span>' : '');
			} else if (hasSqlInPlan) {
				summaryEl.innerHTML = 'SQL Text (optional) &mdash; <span style="color:#198754;">already found in the plan</span>';
			} else if (!planText.trim()) {
				summaryEl.innerHTML = 'SQL Text (optional)';
			} else {
				summaryEl.innerHTML = 'SQL Text (optional) &mdash; <span style="color:#b45309;">no SQL text found in the plan, consider pasting it below</span>';
				if (detailsEl) detailsEl.open = true;
			}
		}

		function setMsg(text, isInfo) {
			if (!msgEl) return;
			msgEl.style.color = isInfo ? 'var(--bs-secondary-color, #6c757d)' : '#b45309';
			msgEl.textContent = text || '';
		}

		function showPlan(extraMeta) {
			var v = getValues();
			if (!v.plan.trim()) {
				setMsg('Paste a plan first (or choose one from Load Example Plan).', false);
				return;
			}
			setMsg('', false);
			saveDraft();

			var mergedMeta = {};
			if (stickyPlanText !== null && v.plan === stickyPlanText) {
				Object.assign(mergedMeta, stickyMeta);
			}
			if (extraMeta && typeof extraMeta === 'object') {
				Object.assign(mergedMeta, extraMeta);
			}
			// Form inputs always win over stale cached srv/dbname
			mergedMeta.srv    = v.srv;
			mergedMeta.dbname = v.dbname;

			if (typeof opts.openDialog === 'function') {
				opts.openDialog(v.plan, v.sql, mergedMeta);
			}
		}

		function clearAll() {
			stickyPlanText = null;
			stickyMeta     = {};
			setValues({ plan: '', sql: '', srv: '', dbname: '' });
			_clearDraft(opts.vendor);
			if (detailsEl) detailsEl.open = false;
			checkSqlText();
			setMsg('', false);
			if (planEl) planEl.focus();
		}

		function loadFile(file) {
			if (!file || !planEl) return;
			var reader = new FileReader();
			reader.onload = function (e) {
				stickyPlanText = null;
				stickyMeta     = {};
				planEl.value   = e.target.result || '';
				checkSqlText();
				saveDraft();
				setMsg('Loaded file: ' + file.name, true);
			};
			reader.readAsText(file);
		}

		// Wire form events
		if (formEl) {
			formEl.addEventListener('submit', function (e) {
				e.preventDefault();
				showPlan();
			});
		}

		var saveTimer = null;
		function onFieldEdit() {
			if (planEl && stickyPlanText !== null && planEl.value !== stickyPlanText) {
				stickyPlanText = null;
				stickyMeta     = {};
			}
			checkSqlText();
			if (saveTimer) clearTimeout(saveTimer);
			saveTimer = setTimeout(saveDraft, 250);
		}
		[planEl, sqlEl, srvEl, dbnameEl].forEach(function (el) {
			if (!el) return;
			el.addEventListener('input', onFieldEdit);
			el.addEventListener('change', saveDraft);
		});

		// Wire file input & drag/drop
		if (fileEl) {
			fileEl.addEventListener('change', function (e) {
				loadFile(e.target.files && e.target.files[0]);
				e.target.value = '';
			});
		}
		if (planEl) {
			planEl.addEventListener('dragover', function (e) {
				e.preventDefault();
				planEl.style.borderColor = '#4a90d9';
			});
			planEl.addEventListener('dragleave', function () {
				planEl.style.borderColor = '';
			});
			planEl.addEventListener('drop', function (e) {
				e.preventDefault();
				planEl.style.borderColor = '';
				loadFile(e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files[0]);
			});
		}

		if (clearEl) {
			clearEl.addEventListener('click', clearAll);
		}

		// Wire Example Plan dropdown: fill form fields AND open the GUI Plan immediately
		if (opts.exampleMountId) {
			mountDropdown(opts.vendor, opts.exampleMountId, function (ex) {
				stickyPlanText = null;
				stickyMeta     = {};
				setValues({
					plan:   ex.plan || '',
					sql:    ex.sql  || '',
					srv:    '',
					dbname: ''
				});
				if (detailsEl) detailsEl.open = !!(ex.sql && ex.sql.trim());
				checkSqlText();
				saveDraft();
				setMsg('Loaded example: ' + ex.label, true);
				showPlan(ex.meta || {});
			});
		}

		// Server autocomplete
		_populateServerDatalist(opts.srvDatalistId);

		// Startup precedence: 1) POST, 2) URL #hash, 3) sessionStorage draft
		var post = opts.initialPost;
		if (post && post.plan && String(post.plan).trim()) {
			stickyPlanText = String(post.plan);
			stickyMeta = {
				dbmsVersion:    post.dbmsVersion    || '',
				workloadData:   post.workloadData   || '',
				savedContext:   post.savedContext   || '',
				isXml:          post.isXml,
				selectedPlanId: post.selectedPlanId || ''
			};
			setValues({
				plan:   post.plan,
				sql:    post.sql    || '',
				srv:    post.srv    || '',
				dbname: post.dbname || ''
			});
			if (detailsEl && post.sql && String(post.sql).trim()) detailsEl.open = true;
			checkSqlText();
			saveDraft();
			if (opts.autoOpen !== false) showPlan(stickyMeta);
		} else {
			var hashStr = (window.location && window.location.hash) ? window.location.hash.replace(/^#/, '') : '';
			var qs = hashStr ? new URLSearchParams(hashStr) : null;
			var hashPlan = qs ? qs.get('plan') : null;
			if (hashPlan && hashPlan.trim()) {
				var hashSql    = qs.get('sql')    || '';
				var hashSrv    = qs.get('srv')    || '';
				var hashDbname = qs.get('dbname') || '';
				stickyPlanText = hashPlan;
				stickyMeta = {
					dbmsVersion:    qs.get('dbmsVersion')    || '',
					workloadData:   qs.get('workloadData')   || '',
					savedContext:   qs.get('savedContext')   || '',
					isXml:          qs.get('isXml'),
					selectedPlanId: qs.get('selectedPlanId') || ''
				};
				setValues({ plan: hashPlan, sql: hashSql, srv: hashSrv, dbname: hashDbname });
				if (detailsEl && hashSql.trim()) detailsEl.open = true;
				checkSqlText();
				saveDraft();
				showPlan(stickyMeta);
			} else {
				var draft = _readDraft(opts.vendor);
				if (draft && (draft.plan || draft.sql || draft.srv || draft.dbname)) {
					setValues(draft);
					if (detailsEl && draft.sql && String(draft.sql).trim()) detailsEl.open = true;
					checkSqlText();
				} else {
					checkSqlText();
				}
			}
		}

		return {
			showPlan:     showPlan,
			clearAll:     clearAll,
			checkSqlText: checkSqlText,
			loadFile:     loadFile
		};
	}

	// =========================================================================
	// Example Plans (4 per vendor: Small -> Medium -> Large/Complex -> Showcase)
	// =========================================================================

	var EXAMPLES = {};

	// -------------------------------------------------------------------------
	// 1. SQL SERVER (ShowPlanXML - compatible with both Native & html-query-plan)
	// -------------------------------------------------------------------------
	EXAMPLES.sqlserver = [
		{
			id: 'ss-small',
			badge: 'Small',
			badgeClass: 'bg-success',
			label: 'Simple Clustered Index Seek (OLTP)',
			description: 'Fast single-row PK lookup joined to Customer via Clustered Index Seek. Clean estimates, zero warnings.',
			sql: '',
			plan: [
				'<?xml version="1.0" encoding="utf-16"?>',
				'<ShowPlanXML xmlns="http://schemas.microsoft.com/sqlserver/2004/07/showplan" Version="1.539" Build="16.0.1000.6">',
				'  <BatchSequence>',
				'    <Batch>',
				'      <Statements>',
				'        <StmtSimple StatementCompId="1" StatementEstRows="1" StatementId="1" StatementOptmLevel="TRIVIAL" CardinalityEstimationModelVersion="160" StatementSubTreeCost="0.0065704" StatementText="SELECT o.OrderID, o.OrderDate, o.TotalAmount, c.CustomerName&#10;FROM dbo.Orders AS o&#10;INNER JOIN dbo.Customers AS c ON c.CustomerID = o.CustomerID&#10;WHERE o.OrderID = @OrderID;" StatementType="SELECT" QueryHash="0x3A1F09C812004B11" QueryPlanHash="0x7E4C1022A88D0101">',
				'          <StatementSetOptions ANSI_NULLS="true" ANSI_PADDING="true" ANSI_WARNINGS="true" ARITHABORT="true" CONCAT_NULL_YIELDS_NULL="true" NUMERIC_ROUNDABORT="false" QUOTED_IDENTIFIER="true" />',
				'          <QueryPlan DegreeOfParallelism="1" CachedPlanSize="24" CompileTime="2" CompileCPU="2" CompileMemory="192">',
				'            <QueryTimeStats CpuTime="1" ElapsedTime="1" />',
				'            <WaitStats />',
				'            <RelOp AvgRowSize="72" EstimateCPU="0.0000042" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" LogicalOp="Inner Join" NodeId="0" Parallel="false" PhysicalOp="Nested Loops" EstimatedTotalSubtreeCost="0.0065704">',
				'              <OutputList>',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="CustomerName" />',
				'              </OutputList>',
				'              <RunTimeInformation>',
				'                <RunTimeCountersPerThread Thread="0" ActualRows="1" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="1" ActualCPUms="1" />',
				'              </RunTimeInformation>',
				'              <NestedLoops Optimized="false">',
				'                <OuterReferences>',
				'                  <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" />',
				'                </OuterReferences>',
				'                <RelOp AvgRowSize="36" EstimateCPU="0.0001581" EstimateIO="0.003125" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" EstimatedRowsRead="1" LogicalOp="Clustered Index Seek" NodeId="1" Parallel="false" PhysicalOp="Clustered Index Seek" EstimatedTotalSubtreeCost="0.0032831" TableCardinality="1450000">',
				'                  <OutputList>',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" />',
				'                  </OutputList>',
				'                  <RunTimeInformation>',
				'                    <RunTimeCountersPerThread Thread="0" ActualRows="1" ActualRowsRead="1" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="0" ActualCPUms="0" ActualScans="0" ActualLogicalReads="3" ActualPhysicalReads="0" ActualReadAheads="0" />',
				'                  </RunTimeInformation>',
				'                  <IndexScan Ordered="true" ScanDirection="FORWARD" ForcedIndex="false" ForceSeek="false" ForceScan="false" NoExpandHint="false" Storage="RowStore">',
				'                    <DefinedValues />',
				'                    <Object Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Index="[PK_Orders]" Alias="[o]" IndexKind="Clustered" Storage="RowStore" />',
				'                    <SeekPredicates>',
				'                      <SeekPredicateNew>',
				'                        <SeekKeys>',
				'                          <Prefix ScanType="EQ">',
				'                            <RangeColumns><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /></RangeColumns>',
				'                            <RangeExpressions><ScalarOperator ScalarString="[@OrderID]" /></RangeExpressions>',
				'                          </Prefix>',
				'                        </SeekKeys>',
				'                      </SeekPredicateNew>',
				'                    </SeekPredicates>',
				'                  </IndexScan>',
				'                </RelOp>',
				'                <RelOp AvgRowSize="48" EstimateCPU="0.0001581" EstimateIO="0.003125" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" EstimatedRowsRead="1" LogicalOp="Clustered Index Seek" NodeId="2" Parallel="false" PhysicalOp="Clustered Index Seek" EstimatedTotalSubtreeCost="0.0032831" TableCardinality="85000">',
				'                  <OutputList>',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="CustomerName" />',
				'                  </OutputList>',
				'                  <RunTimeInformation>',
				'                    <RunTimeCountersPerThread Thread="0" ActualRows="1" ActualRowsRead="1" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="0" ActualCPUms="0" ActualScans="0" ActualLogicalReads="3" ActualPhysicalReads="0" ActualReadAheads="0" />',
				'                  </RunTimeInformation>',
				'                  <IndexScan Ordered="true" ScanDirection="FORWARD" ForcedIndex="false" ForceSeek="false" ForceScan="false" NoExpandHint="false" Storage="RowStore">',
				'                    <DefinedValues />',
				'                    <Object Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Index="[PK_Customers]" Alias="[c]" IndexKind="Clustered" Storage="RowStore" />',
				'                    <SeekPredicates>',
				'                      <SeekPredicateNew>',
				'                        <SeekKeys>',
				'                          <Prefix ScanType="EQ">',
				'                            <RangeColumns><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="CustomerID" /></RangeColumns>',
				'                            <RangeExpressions><ScalarOperator ScalarString="[SalesDB].[dbo].[Orders].[CustomerID] as [o].[CustomerID]" /></RangeExpressions>',
				'                          </Prefix>',
				'                        </SeekKeys>',
				'                      </SeekPredicateNew>',
				'                    </SeekPredicates>',
				'                  </IndexScan>',
				'                </RelOp>',
				'              </NestedLoops>',
				'            </RelOp>',
				'            <ParameterList>',
				'              <ColumnReference Column="@OrderID" ParameterDataType="bigint" ParameterCompiledValue="(1048576)" ParameterRuntimeValue="(1048576)" />',
				'            </ParameterList>',
				'          </QueryPlan>',
				'        </StmtSimple>',
				'      </Statements>',
				'    </Batch>',
				'  </BatchSequence>',
				'</ShowPlanXML>'
			].join('\n')
		},
		{
			id: 'ss-medium',
			badge: 'Medium',
			badgeClass: 'bg-primary',
			label: 'Key Lookup + Missing Index + Parameter Sniffing',
			description: 'Index Seek with 4,800 Key Lookups, 120x row misestimate, CONVERT_IMPLICIT warning, Missing Index suggestion, and parameter sniffing skew.',
			sql: '',
			plan: [
				'<?xml version="1.0" encoding="utf-16"?>',
				'<ShowPlanXML xmlns="http://schemas.microsoft.com/sqlserver/2004/07/showplan" Version="1.539" Build="16.0.1000.6">',
				'  <BatchSequence>',
				'    <Batch>',
				'      <Statements>',
				'        <StmtSimple StatementCompId="1" StatementEstRows="40" StatementId="1" StatementOptmLevel="FULL" StatementOptmEarlyAbortReason="GoodEnoughPlanFound" CardinalityEstimationModelVersion="160" StatementSubTreeCost="1.8421" StatementText="SELECT o.OrderID, o.OrderDate, o.TotalAmount, o.ShippingNote, c.AccountCode&#10;FROM dbo.Orders AS o&#10;INNER JOIN dbo.Customers AS c ON c.CustomerID = o.CustomerID&#10;WHERE o.StatusCode = @StatusCode&#10;  AND o.OrderDate &gt;= @SinceDate&#10;  AND c.AccountCode = @AccountCode&#10;ORDER BY o.OrderDate DESC;" StatementType="SELECT" QueryHash="0x5B92C441008E31F2" QueryPlanHash="0x91D0F7A1C332009A">',
				'          <StatementSetOptions ANSI_NULLS="true" ANSI_PADDING="true" ANSI_WARNINGS="true" ARITHABORT="true" CONCAT_NULL_YIELDS_NULL="true" NUMERIC_ROUNDABORT="false" QUOTED_IDENTIFIER="true" />',
				'          <QueryPlan DegreeOfParallelism="1" CachedPlanSize="48" CompileTime="14" CompileCPU="14" CompileMemory="640" MemoryGrant="1024">',
				'            <MissingIndexes>',
				'              <MissingIndexGroup Impact="88.42">',
				'                <MissingIndex Database="[SalesDB]" Schema="[dbo]" Table="[Orders]">',
				'                  <ColumnGroup Usage="EQUALITY"><Column Name="[StatusCode]" ColumnId="4" /></ColumnGroup>',
				'                  <ColumnGroup Usage="INEQUALITY"><Column Name="[OrderDate]" ColumnId="3" /></ColumnGroup>',
				'                  <ColumnGroup Usage="INCLUDE">',
				'                    <Column Name="[CustomerID]" ColumnId="2" />',
				'                    <Column Name="[TotalAmount]" ColumnId="6" />',
				'                    <Column Name="[ShippingNote]" ColumnId="9" />',
				'                  </ColumnGroup>',
				'                </MissingIndex>',
				'              </MissingIndexGroup>',
				'            </MissingIndexes>',
				'            <MemoryGrantInfo SerialRequiredMemory="512" SerialDesiredMemory="1024" RequiredMemory="512" DesiredMemory="1024" RequestedMemory="1024" GrantedMemory="1024" MaxUsedMemory="780" GrantWaitTimeMs="0" />',
				'            <QueryTimeStats CpuTime="312" ElapsedTime="485" />',
				'            <WaitStats>',
				'              <Wait WaitType="PAGEIOLATCH_SH" WaitTimeMs="165" WaitCount="412" />',
				'            </WaitStats>',
				'            <Warnings>',
				'              <PlanAffectingConvert ConvertIssue="Seek Plan" Expression="CONVERT_IMPLICIT(nvarchar(20),[c].[AccountCode],0)=[@AccountCode]" />',
				'            </Warnings>',
				'            <RelOp AvgRowSize="148" EstimateCPU="0.0012" EstimateIO="0.0112613" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="40" LogicalOp="Sort" NodeId="0" Parallel="false" PhysicalOp="Sort" EstimatedTotalSubtreeCost="1.8421">',
				'              <OutputList>',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="ShippingNote" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="AccountCode" />',
				'              </OutputList>',
				'              <RunTimeInformation>',
				'                <RunTimeCountersPerThread Thread="0" ActualRows="4820" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="485" ActualCPUms="312" />',
				'              </RunTimeInformation>',
				'              <Sort Distinct="false">',
				'                <OrderBy><OrderByColumn Ascending="false"><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" /></OrderByColumn></OrderBy>',
				'                <RelOp AvgRowSize="148" EstimateCPU="0.0008" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="40" LogicalOp="Inner Join" NodeId="1" Parallel="false" PhysicalOp="Nested Loops" EstimatedTotalSubtreeCost="1.8296">',
				'                  <OutputList>',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="ShippingNote" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="AccountCode" />',
				'                  </OutputList>',
				'                  <RunTimeInformation>',
				'                    <RunTimeCountersPerThread Thread="0" ActualRows="4820" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="442" ActualCPUms="275" />',
				'                  </RunTimeInformation>',
				'                  <NestedLoops Optimized="false">',
				'                    <OuterReferences><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /></OuterReferences>',
				'                    <RelOp AvgRowSize="128" EstimateCPU="0.0014" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="40" LogicalOp="Inner Join" NodeId="2" Parallel="false" PhysicalOp="Nested Loops" EstimatedTotalSubtreeCost="1.4820">',
				'                      <OutputList>',
				'                        <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" />',
				'                        <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" />',
				'                        <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" />',
				'                        <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" />',
				'                        <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="ShippingNote" />',
				'                      </OutputList>',
				'                      <RunTimeInformation>',
				'                        <RunTimeCountersPerThread Thread="0" ActualRows="4820" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="318" ActualCPUms="198" />',
				'                      </RunTimeInformation>',
				'                      <NestedLoops Optimized="true">',
				'                        <OuterReferences><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /></OuterReferences>',
				'                        <RelOp AvgRowSize="24" EstimateCPU="0.00025" EstimateIO="0.003125" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="40" EstimatedRowsRead="40" LogicalOp="Index Seek" NodeId="3" Parallel="false" PhysicalOp="Index Seek" EstimatedTotalSubtreeCost="0.003375" TableCardinality="2450000">',
				'                          <OutputList>',
				'                            <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" />',
				'                            <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" />',
				'                          </OutputList>',
				'                          <RunTimeInformation>',
				'                            <RunTimeCountersPerThread Thread="0" ActualRows="4820" ActualRowsRead="4820" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="12" ActualCPUms="9" ActualScans="1" ActualLogicalReads="38" ActualPhysicalReads="0" ActualReadAheads="0" />',
				'                          </RunTimeInformation>',
				'                          <IndexScan Ordered="true" ScanDirection="FORWARD" ForcedIndex="false" Storage="RowStore">',
				'                            <DefinedValues />',
				'                            <Object Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Index="[IX_Orders_Status_Date]" Alias="[o]" IndexKind="NonClustered" Storage="RowStore" />',
				'                            <SeekPredicates>',
				'                              <SeekPredicateNew>',
				'                                <SeekKeys>',
				'                                  <Prefix ScanType="EQ">',
				'                                    <RangeColumns><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="StatusCode" /></RangeColumns>',
				'                                    <RangeExpressions><ScalarOperator ScalarString="[@StatusCode]" /></RangeExpressions>',
				'                                  </Prefix>',
				'                                  <StartRange ScanType="GE">',
				'                                    <RangeColumns><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderDate" /></RangeColumns>',
				'                                    <RangeExpressions><ScalarOperator ScalarString="[@SinceDate]" /></RangeExpressions>',
				'                                  </StartRange>',
				'                                </SeekKeys>',
				'                              </SeekPredicateNew>',
				'                            </SeekPredicates>',
				'                          </IndexScan>',
				'                        </RelOp>',
				'                        <RelOp AvgRowSize="112" EstimateCPU="0.0063" EstimateIO="1.4709" EstimateRebinds="39" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" EstimatedRowsRead="1" LogicalOp="Key Lookup" NodeId="4" Parallel="false" PhysicalOp="Key Lookup" EstimatedTotalSubtreeCost="1.4772" TableCardinality="2450000">',
				'                          <OutputList>',
				'                            <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" />',
				'                            <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" />',
				'                            <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="ShippingNote" />',
				'                          </OutputList>',
				'                          <RunTimeInformation>',
				'                            <RunTimeCountersPerThread Thread="0" ActualRows="4820" ActualRowsRead="4820" ActualEndOfScans="0" ActualExecutions="4820" ActualExecutionMode="Row" ActualElapsedms="295" ActualCPUms="182" ActualScans="0" ActualLogicalReads="19280" ActualPhysicalReads="412" ActualReadAheads="0" />',
				'                          </RunTimeInformation>',
				'                          <IndexScan Lookup="true" Ordered="true" ScanDirection="FORWARD" ForcedIndex="false" Storage="RowStore">',
				'                            <DefinedValues />',
				'                            <Object Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Index="[PK_Orders]" Alias="[o]" IndexKind="Clustered" Storage="RowStore" />',
				'                            <SeekPredicates>',
				'                              <SeekPredicateNew>',
				'                                <SeekKeys>',
				'                                  <Prefix ScanType="EQ">',
				'                                    <RangeColumns><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /></RangeColumns>',
				'                                    <RangeExpressions><ScalarOperator ScalarString="[SalesDB].[dbo].[Orders].[OrderID] as [o].[OrderID]" /></RangeExpressions>',
				'                                  </Prefix>',
				'                                </SeekKeys>',
				'                              </SeekPredicateNew>',
				'                            </SeekPredicates>',
				'                          </IndexScan>',
				'                        </RelOp>',
				'                      </NestedLoops>',
				'                    </RelOp>',
				'                    <RelOp AvgRowSize="28" EstimateCPU="0.0640" EstimateIO="0.2828" EstimateRebinds="39" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" EstimatedRowsRead="85000" LogicalOp="Clustered Index Scan" NodeId="5" Parallel="false" PhysicalOp="Clustered Index Scan" EstimatedTotalSubtreeCost="0.3468" TableCardinality="85000">',
				'                      <OutputList>',
				'                        <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="AccountCode" />',
				'                      </OutputList>',
				'                      <Warnings>',
				'                        <PlanAffectingConvert ConvertIssue="Seek Plan" Expression="CONVERT_IMPLICIT(nvarchar(20),[c].[AccountCode],0)=[@AccountCode]" />',
				'                      </Warnings>',
				'                      <RunTimeInformation>',
				'                        <RunTimeCountersPerThread Thread="0" ActualRows="4820" ActualRowsRead="124000" ActualEndOfScans="1" ActualExecutions="4820" ActualExecutionMode="Row" ActualElapsedms="112" ActualCPUms="71" ActualScans="4820" ActualLogicalReads="9640" ActualPhysicalReads="0" ActualReadAheads="0" />',
				'                      </RunTimeInformation>',
				'                      <IndexScan Ordered="false" ForcedIndex="false" Storage="RowStore">',
				'                        <DefinedValues />',
				'                        <Object Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Index="[PK_Customers]" Alias="[c]" IndexKind="Clustered" Storage="RowStore" />',
				'                        <Predicate><ScalarOperator ScalarString="[SalesDB].[dbo].[Customers].[CustomerID] as [c].[CustomerID]=[o].[CustomerID] AND CONVERT_IMPLICIT(nvarchar(20),[c].[AccountCode],0)=[@AccountCode]" /></Predicate>',
				'                      </IndexScan>',
				'                    </RelOp>',
				'                  </NestedLoops>',
				'                </RelOp>',
				'              </Sort>',
				'            </RelOp>',
				'            <ParameterList>',
				'              <ColumnReference Column="@StatusCode" ParameterDataType="varchar(10)" ParameterCompiledValue="(\'HOLD\')" ParameterRuntimeValue="(\'OPEN\')" />',
				'              <ColumnReference Column="@SinceDate" ParameterDataType="date" ParameterCompiledValue="(\'2026-12-01\')" ParameterRuntimeValue="(\'2025-01-01\')" />',
				'              <ColumnReference Column="@AccountCode" ParameterDataType="nvarchar(20)" ParameterCompiledValue="(N\'EU-1042\')" ParameterRuntimeValue="(N\'EU-1042\')" />',
				'            </ParameterList>',
				'          </QueryPlan>',
				'        </StmtSimple>',
				'      </Statements>',
				'    </Batch>',
				'  </BatchSequence>',
				'</ShowPlanXML>'
			].join('\n')
		},
		{
			id: 'ss-complex',
			badge: 'Complex',
			badgeClass: 'bg-warning text-dark',
			label: 'Parallel Analytics: Hash & Sort TempDB Spill, Skew & Batch Mode',
			description: 'DOP 4 parallel 4-table query with Hash & Sort spills to TempDB, skewed Repartition Streams, Batch Mode Columnstore Scan, Filter 95% drop, Memory Grant wait, and WaitStats.',
			sql: '',
			plan: [
				'<?xml version="1.0" encoding="utf-16"?>',
				'<ShowPlanXML xmlns="http://schemas.microsoft.com/sqlserver/2004/07/showplan" Version="1.539" Build="16.0.1000.6">',
				'  <BatchSequence>',
				'    <Batch>',
				'      <Statements>',
				'        <StmtSimple StatementCompId="1" StatementEstRows="1200" StatementId="1" StatementOptmLevel="FULL" StatementOptmEarlyAbortReason="TimeOut" CardinalityEstimationModelVersion="160" StatementSubTreeCost="148.62" StatementText="SELECT c.Region, p.Category, COUNT(*) AS OrderLines, SUM(ol.NetAmount) AS Revenue&#10;FROM dbo.FactOrderLines AS ol&#10;INNER JOIN dbo.Orders AS o ON o.OrderID = ol.OrderID&#10;LEFT OUTER JOIN dbo.Customers AS c ON c.CustomerID = o.CustomerID&#10;INNER JOIN dbo.Products AS p ON p.ProductID = ol.ProductID&#10;WHERE o.OrderDate &gt;= @FromDate&#10;GROUP BY c.Region, p.Category&#10;HAVING SUM(ol.NetAmount) &gt; 50000&#10;ORDER BY Revenue DESC;" StatementType="SELECT" QueryHash="0x8C42F0119A8B7712" QueryPlanHash="0x4D91E20B12AA5508">',
				'          <StatementSetOptions ANSI_NULLS="true" ANSI_PADDING="true" ANSI_WARNINGS="true" ARITHABORT="true" CONCAT_NULL_YIELDS_NULL="true" NUMERIC_ROUNDABORT="false" QUOTED_IDENTIFIER="true" />',
				'          <QueryPlan DegreeOfParallelism="4" CachedPlanSize="128" CompileTime="1240" CompileCPU="1180" CompileMemory="4820" MemoryGrant="32768">',
				'            <MemoryGrantInfo SerialRequiredMemory="16384" SerialDesiredMemory="98304" RequiredMemory="32768" DesiredMemory="131072" RequestedMemory="32768" GrantedMemory="32768" MaxUsedMemory="32768" GrantWaitTimeMs="1420" />',
				'            <QueryTimeStats CpuTime="7850" ElapsedTime="4620" />',
				'            <ThreadStat Branches="2" UsedThreads="8"><ThreadReservation NodeId="0" ReservedThreads="8" /></ThreadStat>',
				'            <WaitStats>',
				'              <Wait WaitType="CXPACKET" WaitTimeMs="4820" WaitCount="910" />',
				'              <Wait WaitType="RESOURCE_SEMAPHORE" WaitTimeMs="1420" WaitCount="1" />',
				'              <Wait WaitType="IO_COMPLETION" WaitTimeMs="1180" WaitCount="384" />',
				'              <Wait WaitType="PAGEIOLATCH_SH" WaitTimeMs="640" WaitCount="512" />',
				'            </WaitStats>',
				'            <RelOp AvgRowSize="68" EstimateCPU="0.42" EstimateIO="14.80" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1200" LogicalOp="Sort" NodeId="0" Parallel="false" PhysicalOp="Sort" EstimatedTotalSubtreeCost="148.62">',
				'              <OutputList>',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="Region" />',
				'                <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Products]" Alias="[p]" Column="Category" />',
				'                <ColumnReference Column="Expr1004" />',
				'                <ColumnReference Column="Expr1005" />',
				'              </OutputList>',
				'              <Warnings>',
				'                <SpillToTempDb SpillLevel="2" SpilledThreadCount="1" />',
				'                <SortSpillDetails GrantedMemoryKb="4096" UsedMemoryKb="4096" WritesToTempDb="6400" ReadsFromTempDb="6400" />',
				'              </Warnings>',
				'              <RunTimeInformation>',
				'                <RunTimeCountersPerThread Thread="0" ActualRows="1420" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="4620" ActualCPUms="610" />',
				'              </RunTimeInformation>',
				'              <Sort Distinct="false">',
				'                <OrderBy><OrderByColumn Ascending="false"><ColumnReference Column="Expr1005" /></OrderByColumn></OrderBy>',
				'                <RelOp AvgRowSize="68" EstimateCPU="0.18" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1200" LogicalOp="Filter" NodeId="1" Parallel="false" PhysicalOp="Filter" EstimatedTotalSubtreeCost="133.40">',
				'                  <OutputList>',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="Region" />',
				'                    <ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Products]" Alias="[p]" Column="Category" />',
				'                  </OutputList>',
				'                  <RunTimeInformation>',
				'                    <RunTimeCountersPerThread Thread="0" ActualRows="1420" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="3890" ActualCPUms="95" />',
				'                  </RunTimeInformation>',
				'                  <Filter StartupExpression="false">',
				'                    <Predicate><ScalarOperator ScalarString="[Expr1005]&gt;(50000.00)" /></Predicate>',
				'                    <RelOp AvgRowSize="68" EstimateCPU="2.40" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="28500" LogicalOp="Gather Streams" NodeId="2" Parallel="true" PhysicalOp="Parallelism" EstimatedTotalSubtreeCost="133.22">',
				'                      <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="Region" /></OutputList>',
				'                      <RunTimeInformation>',
				'                        <RunTimeCountersPerThread Thread="0" ActualRows="28500" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="3780" ActualCPUms="140" />',
				'                      </RunTimeInformation>',
				'                      <Parallelism>',
				'                        <RelOp AvgRowSize="68" EstimateCPU="18.60" EstimateIO="22.40" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Batch" EstimateRows="28500" LogicalOp="Aggregate" NodeId="3" Parallel="true" PhysicalOp="Hash Match" EstimatedTotalSubtreeCost="130.82">',
				'                          <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="Region" /></OutputList>',
				'                          <RunTimeInformation>',
				'                            <RunTimeCountersPerThread Thread="1" ActualRows="7120" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="42" ActualElapsedms="3520" ActualCPUms="420" />',
				'                            <RunTimeCountersPerThread Thread="2" ActualRows="7150" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="44" ActualElapsedms="3490" ActualCPUms="415" />',
				'                            <RunTimeCountersPerThread Thread="3" ActualRows="7080" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="41" ActualElapsedms="3510" ActualCPUms="408" />',
				'                            <RunTimeCountersPerThread Thread="4" ActualRows="7150" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="43" ActualElapsedms="3530" ActualCPUms="422" />',
				'                          </RunTimeInformation>',
				'                          <Hash>',
				'                            <HashKeysBuild><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="Region" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Products]" Alias="[p]" Column="Category" /></HashKeysBuild>',
				'                            <RelOp AvgRowSize="84" EstimateCPU="24.20" EstimateIO="36.50" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="12000" LogicalOp="Left Outer Join" NodeId="4" Parallel="true" PhysicalOp="Hash Match" EstimatedTotalSubtreeCost="89.82">',
				'                              <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="Region" /></OutputList>',
				'                              <Warnings>',
				'                                <SpillToTempDb SpillLevel="2" SpilledThreadCount="4" />',
				'                                <HashSpillDetails GrantedMemoryKb="24576" UsedMemoryKb="24576" WritesToTempDb="18400" ReadsFromTempDb="18400" />',
				'                              </Warnings>',
				'                              <RunTimeInformation>',
				'                                <RunTimeCountersPerThread Thread="1" ActualRows="420000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="2840" ActualCPUms="910" />',
				'                                <RunTimeCountersPerThread Thread="2" ActualRows="410000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="2790" ActualCPUms="890" />',
				'                                <RunTimeCountersPerThread Thread="3" ActualRows="435000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="2910" ActualCPUms="940" />',
				'                                <RunTimeCountersPerThread Thread="4" ActualRows="395000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="2750" ActualCPUms="870" />',
				'                              </RunTimeInformation>',
				'                              <Hash>',
				'                                <HashKeysBuild><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="CustomerID" /></HashKeysBuild>',
				'                                <HashKeysProbe><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /></HashKeysProbe>',
				'                                <RelOp AvgRowSize="42" EstimateCPU="1.80" EstimateIO="4.20" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="85000" EstimatedRowsRead="85000" LogicalOp="Clustered Index Scan" NodeId="5" Parallel="true" PhysicalOp="Clustered Index Scan" EstimatedTotalSubtreeCost="6.00" TableCardinality="85000">',
				'                                  <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="CustomerID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Alias="[c]" Column="Region" /></OutputList>',
				'                                  <RunTimeInformation>',
				'                                    <RunTimeCountersPerThread Thread="1" ActualRows="21250" ActualRowsRead="21250" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="42" ActualCPUms="24" ActualScans="1" ActualLogicalReads="420" />',
				'                                    <RunTimeCountersPerThread Thread="2" ActualRows="21250" ActualRowsRead="21250" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="39" ActualCPUms="22" ActualScans="1" ActualLogicalReads="415" />',
				'                                    <RunTimeCountersPerThread Thread="3" ActualRows="21250" ActualRowsRead="21250" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="41" ActualCPUms="23" ActualScans="1" ActualLogicalReads="418" />',
				'                                    <RunTimeCountersPerThread Thread="4" ActualRows="21250" ActualRowsRead="21250" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="40" ActualCPUms="22" ActualScans="1" ActualLogicalReads="412" />',
				'                                  </RunTimeInformation>',
				'                                  <IndexScan Ordered="false" ForcedIndex="false" Storage="RowStore">',
				'                                    <DefinedValues />',
				'                                    <Object Database="[SalesDB]" Schema="[dbo]" Table="[Customers]" Index="[PK_Customers]" Alias="[c]" IndexKind="Clustered" Storage="RowStore" />',
				'                                  </IndexScan>',
				'                                </RelOp>',
				'                                <RelOp AvgRowSize="64" EstimateCPU="4.10" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="12000" LogicalOp="Repartition Streams" NodeId="6" Parallel="true" PhysicalOp="Parallelism" EstimatedTotalSubtreeCost="23.12">',
				'                                  <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /></OutputList>',
				'                                  <RunTimeInformation>',
				'                                    <RunTimeCountersPerThread Thread="1" ActualRows="1340000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="1640" ActualCPUms="580" />',
				'                                    <RunTimeCountersPerThread Thread="2" ActualRows="120000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="420" ActualCPUms="110" />',
				'                                    <RunTimeCountersPerThread Thread="3" ActualRows="105000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="390" ActualCPUms="98" />',
				'                                    <RunTimeCountersPerThread Thread="4" ActualRows="95000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="380" ActualCPUms="92" />',
				'                                  </RunTimeInformation>',
				'                                  <Parallelism PartitioningType="Hash">',
				'                                    <PartitionColumns><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /></PartitionColumns>',
				'                                    <RelOp AvgRowSize="64" EstimateCPU="6.80" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Batch" EstimateRows="12000" LogicalOp="Inner Join" NodeId="7" Parallel="true" PhysicalOp="Hash Match" EstimatedTotalSubtreeCost="19.02">',
				'                                      <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /></OutputList>',
				'                                      <RunTimeInformation>',
				'                                        <RunTimeCountersPerThread Thread="1" ActualRows="415000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="460" ActualElapsedms="920" ActualCPUms="310" />',
				'                                        <RunTimeCountersPerThread Thread="2" ActualRows="415000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="458" ActualElapsedms="910" ActualCPUms="305" />',
				'                                        <RunTimeCountersPerThread Thread="3" ActualRows="415000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="462" ActualElapsedms="925" ActualCPUms="312" />',
				'                                        <RunTimeCountersPerThread Thread="4" ActualRows="415000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="455" ActualElapsedms="905" ActualCPUms="302" />',
				'                                      </RunTimeInformation>',
				'                                      <Hash>',
				'                                        <HashKeysBuild><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /></HashKeysBuild>',
				'                                        <HashKeysProbe><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[FactOrderLines]" Alias="[ol]" Column="OrderID" /></HashKeysProbe>',
				'                                        <RelOp AvgRowSize="28" EstimateCPU="2.10" EstimateIO="4.92" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="12000" EstimatedRowsRead="2450000" LogicalOp="Clustered Index Scan" NodeId="8" Parallel="true" PhysicalOp="Clustered Index Scan" EstimatedTotalSubtreeCost="7.02" TableCardinality="2450000">',
				'                                          <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /></OutputList>',
				'                                          <RunTimeInformation>',
				'                                            <RunTimeCountersPerThread Thread="1" ActualRows="130000" ActualRowsRead="612500" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="310" ActualCPUms="145" ActualScans="1" ActualLogicalReads="4820" ActualPhysicalReads="128" />',
				'                                            <RunTimeCountersPerThread Thread="2" ActualRows="130000" ActualRowsRead="612500" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="305" ActualCPUms="142" ActualScans="1" ActualLogicalReads="4810" ActualPhysicalReads="128" />',
				'                                            <RunTimeCountersPerThread Thread="3" ActualRows="130000" ActualRowsRead="612500" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="312" ActualCPUms="148" ActualScans="1" ActualLogicalReads="4830" ActualPhysicalReads="128" />',
				'                                            <RunTimeCountersPerThread Thread="4" ActualRows="130000" ActualRowsRead="612500" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="308" ActualCPUms="144" ActualScans="1" ActualLogicalReads="4805" ActualPhysicalReads="128" />',
				'                                          </RunTimeInformation>',
				'                                          <IndexScan Ordered="false" ForcedIndex="false" Storage="RowStore">',
				'                                            <DefinedValues />',
				'                                            <Object Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Index="[PK_Orders]" Alias="[o]" IndexKind="Clustered" Storage="RowStore" />',
				'                                            <Predicate><ScalarOperator ScalarString="[SalesDB].[dbo].[Orders].[OrderDate] as [o].[OrderDate]&gt;=[@FromDate]" /></Predicate>',
				'                                          </IndexScan>',
				'                                        </RelOp>',
				'                                        <RelOp AvgRowSize="36" EstimateCPU="2.40" EstimateIO="2.80" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Batch" EstimateRows="1660000" EstimatedRowsRead="8500000" LogicalOp="Columnstore Index Scan" NodeId="9" Parallel="true" PhysicalOp="Columnstore Index Scan" EstimatedTotalSubtreeCost="5.20" TableCardinality="8500000">',
				'                                          <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[FactOrderLines]" Alias="[ol]" Column="OrderID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[FactOrderLines]" Alias="[ol]" Column="ProductID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[FactOrderLines]" Alias="[ol]" Column="NetAmount" /></OutputList>',
				'                                          <RunTimeInformation>',
				'                                            <RunTimeCountersPerThread Thread="1" ActualRows="415000" ActualRowsRead="2125000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="460" ActualElapsedms="180" ActualCPUms="95" ActualScans="1" ActualLogicalReads="1240" />',
				'                                            <RunTimeCountersPerThread Thread="2" ActualRows="415000" ActualRowsRead="2125000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="458" ActualElapsedms="178" ActualCPUms="92" ActualScans="1" ActualLogicalReads="1220" />',
				'                                            <RunTimeCountersPerThread Thread="3" ActualRows="415000" ActualRowsRead="2125000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="462" ActualElapsedms="185" ActualCPUms="96" ActualScans="1" ActualLogicalReads="1260" />',
				'                                            <RunTimeCountersPerThread Thread="4" ActualRows="415000" ActualRowsRead="2125000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" Batches="455" ActualElapsedms="175" ActualCPUms="91" ActualScans="1" ActualLogicalReads="1210" />',
				'                                          </RunTimeInformation>',
				'                                          <IndexScan Ordered="false" ForcedIndex="false" Storage="ColumnStore">',
				'                                            <DefinedValues />',
				'                                            <Object Database="[SalesDB]" Schema="[dbo]" Table="[FactOrderLines]" Index="[CCI_FactOrderLines]" Alias="[ol]" IndexKind="Clustered" Storage="ColumnStore" />',
				'                                          </IndexScan>',
				'                                        </RelOp>',
				'                                      </Hash>',
				'                                    </RelOp>',
				'                                  </Parallelism>',
				'                                </RelOp>',
				'                              </Hash>',
				'                            </RelOp>',
				'                          </Hash>',
				'                        </RelOp>',
				'                      </Parallelism>',
				'                    </RelOp>',
				'                  </Filter>',
				'                </RelOp>',
				'              </Sort>',
				'            </RelOp>',
				'            <ParameterList>',
				'              <ColumnReference Column="@FromDate" ParameterDataType="date" ParameterRuntimeValue="(\'2025-01-01\')" />',
				'            </ParameterList>',
				'          </QueryPlan>',
				'        </StmtSimple>',
				'      </Statements>',
				'    </Batch>',
				'  </BatchSequence>',
				'</ShowPlanXML>'
			].join('\n')
		},
		{
			id: 'ss-batch',
			badge: 'Multi-Stmt',
			badgeClass: 'bg-danger',
			label: 'Multi-Statement Batch: Adaptive Join (Never Executed), Eager Spool & Scalar UDF',
			description: '2-statement batch: Statement 1 shows an Adaptive Join with hatched never-executed branch + Eager Index Spool; Statement 2 shows Scalar UDF blocking parallelism + Table Variable.',
			sql: '',
			plan: [
				'<?xml version="1.0" encoding="utf-16"?>',
				'<ShowPlanXML xmlns="http://schemas.microsoft.com/sqlserver/2004/07/showplan" Version="1.539" Build="16.0.1000.6">',
				'  <BatchSequence>',
				'    <Batch>',
				'      <Statements>',
				'        <StmtSimple StatementCompId="1" StatementEstRows="450" StatementId="1" StatementOptmLevel="FULL" CardinalityEstimationModelVersion="160" StatementSubTreeCost="18.45" StatementText="INSERT INTO @Stage (OrderID, CustomerID, TotalAmount)&#10;SELECT o.OrderID, o.CustomerID, o.TotalAmount&#10;FROM dbo.Orders AS o&#10;INNER JOIN dbo.InvoiceAudit AS a ON a.OrderID = o.OrderID&#10;WHERE o.OrderDate &gt;= @SinceDate;" StatementType="INSERT" QueryHash="0x11A09C22F0448801" QueryPlanHash="0x22B18D33E0559902">',
				'          <QueryPlan DegreeOfParallelism="1" CachedPlanSize="64" CompileTime="18" CompileCPU="18" CompileMemory="820" MemoryGrant="4096">',
				'            <QueryTimeStats CpuTime="290" ElapsedTime="340" />',
				'            <WaitStats><Wait WaitType="PAGEIOLATCH_SH" WaitTimeMs="48" WaitCount="64" /></WaitStats>',
				'            <RelOp AvgRowSize="32" EstimateCPU="0.01" EstimateIO="0.02" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="450" LogicalOp="Insert" NodeId="0" Parallel="false" PhysicalOp="Table Insert" EstimatedTotalSubtreeCost="18.45">',
				'              <OutputList />',
				'              <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="3200" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="340" ActualCPUms="290" /></RunTimeInformation>',
				'              <Update><Object Table="[@Stage]" /><RelOp AvgRowSize="48" EstimateCPU="0.82" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Batch" EstimateRows="450" LogicalOp="Inner Join" NodeId="1" Parallel="false" PhysicalOp="Adaptive Join" IsAdaptive="true" AdaptiveThresholdRows="180.5" EstimatedJoinType="Hash Match" EstimatedTotalSubtreeCost="18.42">',
				'                <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" /></OutputList>',
				'                <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="3200" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" ActualJoinType="Hash Match" ActualElapsedms="315" ActualCPUms="270" /></RunTimeInformation>',
				'                <AdaptiveJoin>',
				'                  <HashKeysBuild><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /></HashKeysBuild>',
				'                  <HashKeysProbe><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" Column="OrderID" /></HashKeysProbe>',
				'                  <RelOp AvgRowSize="36" EstimateCPU="0.12" EstimateIO="0.48" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Batch" EstimateRows="450" EstimatedRowsRead="12000" LogicalOp="Index Seek" NodeId="2" Parallel="false" PhysicalOp="Index Seek" EstimatedTotalSubtreeCost="0.60" TableCardinality="2450000">',
				'                    <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="OrderID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="CustomerID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Alias="[o]" Column="TotalAmount" /></OutputList>',
				'                    <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="3200" ActualRowsRead="3200" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" ActualElapsedms="18" ActualCPUms="12" ActualLogicalReads="95" /></RunTimeInformation>',
				'                    <IndexScan Ordered="true" ScanDirection="FORWARD" Storage="RowStore"><DefinedValues /><Object Database="[SalesDB]" Schema="[dbo]" Table="[Orders]" Index="[IX_Orders_OrderDate]" Alias="[o]" IndexKind="NonClustered" Storage="RowStore" /></IndexScan>',
				'                  </RelOp>',
				'                  <RelOp AvgRowSize="24" EstimateCPU="3.40" EstimateIO="13.20" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Batch" EstimateRows="480000" EstimatedRowsRead="480000" LogicalOp="Eager Spool" NodeId="3" Parallel="false" PhysicalOp="Index Spool" EstimatedTotalSubtreeCost="16.60">',
				'                    <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" Column="OrderID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" Column="AuditFlag" /></OutputList>',
				'                    <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="480000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" ActualElapsedms="265" ActualCPUms="210" ActualLogicalReads="4200" /></RunTimeInformation>',
				'                    <Spool>',
				'                      <SeekPredicateNew><SeekKeys><Prefix ScanType="EQ"><RangeColumns><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" Column="OrderID" /></RangeColumns><RangeExpressions><ScalarOperator ScalarString="[o].[OrderID]" /></RangeExpressions></Prefix></SeekKeys></SeekPredicateNew>',
				'                      <RelOp AvgRowSize="24" EstimateCPU="0.80" EstimateIO="6.40" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Batch" EstimateRows="480000" EstimatedRowsRead="480000" LogicalOp="Table Scan" NodeId="4" Parallel="false" PhysicalOp="Table Scan" EstimatedTotalSubtreeCost="7.20" TableCardinality="480000">',
				'                        <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" Column="OrderID" /><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" Column="AuditFlag" /></OutputList>',
				'                        <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="480000" ActualRowsRead="480000" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Batch" ActualElapsedms="110" ActualCPUms="68" ActualLogicalReads="3800" /></RunTimeInformation>',
				'                        <TableScan Ordered="false"><DefinedValues /><Object Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" IndexKind="Heap" Storage="RowStore" /></TableScan>',
				'                      </RelOp>',
				'                    </Spool>',
				'                  </RelOp>',
				'                  <RelOp AvgRowSize="24" EstimateCPU="0.05" EstimateIO="0.35" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" EstimatedRowsRead="1" LogicalOp="Index Seek" NodeId="5" Parallel="false" PhysicalOp="Index Seek" EstimatedTotalSubtreeCost="0.40" TableCardinality="480000">',
				'                    <OutputList><ColumnReference Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Alias="[a]" Column="OrderID" /></OutputList>',
				'                    <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="0" ActualRowsRead="0" ActualEndOfScans="0" ActualExecutions="0" ActualExecutionMode="Row" ActualElapsedms="0" ActualCPUms="0" /></RunTimeInformation>',
				'                    <IndexScan Ordered="true" ScanDirection="FORWARD" Storage="RowStore"><DefinedValues /><Object Database="[SalesDB]" Schema="[dbo]" Table="[InvoiceAudit]" Index="[IX_InvoiceAudit_OrderID]" Alias="[a]" IndexKind="NonClustered" Storage="RowStore" /></IndexScan>',
				'                  </RelOp>',
				'                </AdaptiveJoin>',
				'              </RelOp></Update>',
				'            </RelOp>',
				'          </QueryPlan>',
				'        </StmtSimple>',
				'        <StmtSimple StatementCompId="2" StatementEstRows="1" StatementId="2" StatementOptmLevel="FULL" CardinalityEstimationModelVersion="160" StatementSubTreeCost="0.084" StatementText="SELECT s.OrderID, dbo.fn_ComputeTaxTier(s.CustomerID, s.TotalAmount) AS TaxTier&#10;FROM @Stage AS s;" StatementType="SELECT" QueryHash="0x33C29E44A1660011" QueryPlanHash="0x44D3AF55B2771122">',
				'          <QueryPlan DegreeOfParallelism="1" NonParallelPlanReason="TSQLUserDefinedFunctionsNotParallelizable" CachedPlanSize="16" CompileTime="4" CompileCPU="4" CompileMemory="240">',
				'            <QueryTimeStats CpuTime="1620" ElapsedTime="1740" UdfCpuTime="1595" UdfElapsedTime="1710" />',
				'            <WaitStats />',
				'            <RelOp AvgRowSize="40" EstimateCPU="0.001" EstimateIO="0" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" LogicalOp="Compute Scalar" NodeId="0" Parallel="false" PhysicalOp="Compute Scalar" EstimatedTotalSubtreeCost="0.084">',
				'              <OutputList><ColumnReference Table="[@Stage]" Alias="[s]" Column="OrderID" /><ColumnReference Column="Expr1002" /></OutputList>',
				'              <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="3200" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="1740" ActualCPUms="1620" UdfElapsedTime="1710" /></RunTimeInformation>',
				'              <ComputeScalar>',
				'                <DefinedValues><DefinedValue><ColumnReference Column="Expr1002" /><ScalarOperator ScalarString="[SalesDB].[dbo].[fn_ComputeTaxTier]([s].[CustomerID],[s].[TotalAmount])" /></DefinedValue></DefinedValues>',
				'                <RelOp AvgRowSize="32" EstimateCPU="0.003" EstimateIO="0.080" EstimateRebinds="0" EstimateRewinds="0" EstimatedExecutionMode="Row" EstimateRows="1" EstimatedRowsRead="1" LogicalOp="Table Scan" NodeId="1" Parallel="false" PhysicalOp="Table Scan" EstimatedTotalSubtreeCost="0.083" TableCardinality="1">',
				'                  <OutputList><ColumnReference Table="[@Stage]" Alias="[s]" Column="OrderID" /><ColumnReference Table="[@Stage]" Alias="[s]" Column="CustomerID" /><ColumnReference Table="[@Stage]" Alias="[s]" Column="TotalAmount" /></OutputList>',
				'                  <RunTimeInformation><RunTimeCountersPerThread Thread="0" ActualRows="3200" ActualRowsRead="3200" ActualEndOfScans="1" ActualExecutions="1" ActualExecutionMode="Row" ActualElapsedms="8" ActualCPUms="5" ActualLogicalReads="42" /></RunTimeInformation>',
				'                  <TableScan Ordered="false"><DefinedValues /><Object Table="[@Stage]" Alias="[s]" IndexKind="Heap" Storage="RowStore" /></TableScan>',
				'                </RelOp>',
				'              </ComputeScalar>',
				'            </RelOp>',
				'          </QueryPlan>',
				'        </StmtSimple>',
				'      </Statements>',
				'    </Batch>',
				'  </BatchSequence>',
				'</ShowPlanXML>'
			].join('\n')
		}
	];

	// -------------------------------------------------------------------------
	// 2. SAP ASE (show_cached_plan_in_xml XML + classic sp_showplan text + Multi-Plan)
	// -------------------------------------------------------------------------
	EXAMPLES.ase = [
		{
			id: 'ase-small',
			badge: 'Small',
			badgeClass: 'bg-success',
			label: 'Simple Index Scan Lookup (XML)',
			description: 'Fast OLTP point lookup using Covered IndexScan (By Key) + Nested Loop Join in show_cached_plan_in_xml format.',
			sql: '',
			plan: [
				'<?xml version="1.0" encoding="UTF-8"?>',
				'<query>',
				'  <statementId>20419901</statementId>',
				'  <text><![CDATA[SQL Text: SELECT o.order_id, o.order_date, o.total_amt, c.cust_name',
				'FROM dbo.orders o, dbo.customers c',
				'WHERE o.order_id = @order_id',
				'  AND c.cust_id = o.cust_id]]></text>',
				'  <plan>',
				'    <planId>1</planId>',
				'    <planStatus>available</planStatus>',
				'    <planSharing>shareable</planSharing>',
				'    <execCount>18450</execCount>',
				'    <avgTime>620</avgTime>',
				'    <maxTime>4100</maxTime>',
				'    <avgPreQueryTime>80</avgPreQueryTime>',
				'    <avgExecTime>540</avgExecTime>',
				'    <compileParameters>',
				'      <parameter><number>1</number><name>@order_id</name><type>int</type><value>1048576</value></parameter>',
				'    </compileParameters>',
				'    <opTree>',
				'      <Emit>',
				'        <VA>0</VA>',
				'        <est><rowCnt>1</rowCnt><lio>7</lio><pio>0</pio><rowSz>76</rowSz></est>',
				'        <act><rowCnt>1</rowCnt><lio>7</lio><pio>0</pio></act>',
				'        <NLJoin>',
				'          <VA>1</VA>',
				'          <joinType>Inner Join</joinType>',
				'          <est><rowCnt>1</rowCnt><lio>7</lio><pio>0</pio><rowSz>76</rowSz></est>',
				'          <act><rowCnt>1</rowCnt><lio>7</lio><pio>0</pio></act>',
				'          <IndexScan>',
				'            <VA>2</VA>',
				'            <objName>orders</objName>',
				'            <corrName>o</corrName>',
				'            <scanType>IndexScan</scanType>',
				'            <indName>pk_orders</indName>',
				'            <indId>2</indId>',
				'            <positioning>ByKey</positioning>',
				'            <scanOrder>ForwardScan</scanOrder>',
				'            <scanCoverage>NonCovered</scanCoverage>',
				'            <perKey><keyCol>order_id</keyCol><keyOrder>ASC</keyOrder></perKey>',
				'            <dataIOSizeInKB>2</dataIOSizeInKB>',
				'            <dataBufReplStrategy>LRU</dataBufReplStrategy>',
				'            <indexIOSizeInKB>2</indexIOSizeInKB>',
				'            <indexBufReplStrategy>LRU</indexBufReplStrategy>',
				'            <est><rowCnt>1</rowCnt><lio>4</lio><pio>0</pio><rowSz>40</rowSz></est>',
				'            <act><rowCnt>1</rowCnt><lio>4</lio><pio>0</pio></act>',
				'          </IndexScan>',
				'          <IndexScan>',
				'            <VA>3</VA>',
				'            <objName>customers</objName>',
				'            <corrName>c</corrName>',
				'            <scanType>IndexScan</scanType>',
				'            <indName>ix_customers_id_name</indName>',
				'            <indId>3</indId>',
				'            <positioning>ByKey</positioning>',
				'            <scanOrder>ForwardScan</scanOrder>',
				'            <scanCoverage>Covered</scanCoverage>',
				'            <perKey><keyCol>cust_id</keyCol><keyOrder>ASC</keyOrder></perKey>',
				'            <indexIOSizeInKB>2</indexIOSizeInKB>',
				'            <indexBufReplStrategy>LRU</indexBufReplStrategy>',
				'            <est><rowCnt>1</rowCnt><lio>3</lio><pio>0</pio><rowSz>36</rowSz></est>',
				'            <act><rowCnt>1</rowCnt><lio>3</lio><pio>0</pio></act>',
				'          </IndexScan>',
				'        </NLJoin>',
				'      </Emit>',
				'      <est><totalLio>7</totalLio><totalPio>0</totalPio></est>',
				'      <act><totalLio>7</totalLio><totalPio>0</totalPio></act>',
				'    </opTree>',
				'  </plan>',
				'</query>'
			].join('\n')
		},
		{
			id: 'ase-text',
			badge: 'Text Plan',
			badgeClass: 'bg-info text-dark',
			label: 'Classic sp_showplan Text (Reformatting + Deferred Update)',
			description: 'Classic text showplan with Worktable reformatting, MRU cache strategy, deferred_varcol update, and Optimizer timeout warning.',
			sql: '',
			plan: [
				'---- BEGIN: SQL Statement Executed ----',
				'UPDATE dbo.orders',
				'SET status_note = c.tier_label',
				'FROM dbo.orders o',
				'LEFT OUTER JOIN dbo.customers c ON c.cust_id = o.cust_id',
				'WHERE o.region_code = @region',
				'  AND o.order_date >= @since_date',
				'---- END: SQL Statement Executed ----',
				'',
				'TABLE: [orders] rows: 1450000 use count: 1 datachange: 24.80',
				'TABLE: [customers] rows: 92000 use count: 1 datachange: 3.10',
				'total number of tables used: 2',
				'total number of worktables: 1',
				'Optimizer timed out 1 time(s) while generating this plan, Timeout Limit percentage: 10',
				'',
				'QUERY PLAN FOR STATEMENT 1 (at line 1).',
				'Optimized using Serial Mode.',
				'7 operator(s) under root',
				'',
				'STEP 1',
				'The type of query is UPDATE.',
				'',
				'|ROOT:EMIT Operator (VA = 0)',
				'|',
				'|   |UPDATE Operator (VA = 1)',
				'|   |  The update mode is deferred_varcol.',
				'|   |',
				'|   |   |NESTED LOOP JOIN Operator (Join Type: Left Outer Join) (VA = 2)',
				'|   |   |',
				'|   |   |   |SCAN Operator (VA = 3)',
				'|   |   |   |  FROM TABLE',
				'|   |   |   |  orders',
				'|   |   |   |  o',
				'|   |   |   |  Index : ix_orders_region_date',
				'|   |   |   |  Forward Scan.',
				'|   |   |   |  Positioning by key.',
				'|   |   |   |  Keys are:',
				'|   |   |   |    region_code ASC',
				'|   |   |   |    order_date ASC',
				'|   |   |   |  Using I/O Size 16 Kbytes for data pages.',
				'|   |   |   |  With MRU Buffer Replacement Strategy for data pages.',
				'|   |   |',
				'|   |   |   |STORE Operator (VA = 4)',
				'|   |   |   |  Worktable1 created, in allpages locking mode, for reformatting.',
				'|   |   |   |  Creating clustered index.',
				'|   |   |   |',
				'|   |   |   |   |SCAN Operator (VA = 5)',
				'|   |   |   |   |  FROM TABLE',
				'|   |   |   |   |  customers',
				'|   |   |   |   |  c',
				'|   |   |   |   |  Table Scan.',
				'|   |   |   |   |  Forward Scan.',
				'|   |   |   |   |  Positioning at start of table.',
				'|   |   |   |   |  (Total Rows: 92000)',
				'|   |   |   |   |  Using I/O Size 16 Kbytes for data pages.',
				'|   |   |   |   |  With MRU Buffer Replacement Strategy for data pages.',
				'|   |',
				'|   |  TO TABLE',
				'|   |  orders',
				'|   |  Using I/O Size 2 Kbytes for data pages.',
				'',
				'Total estimated I/O cost for statement 1 (at line 1): 48250.',
				'Total estimated LIO: 38420.',
				'Total estimated PIO: 2410.',
				'Total estimated CPU time: 1850.',
				'Proccache used during compilation: 142.'
			].join('\n')
		},
		{
			id: 'ase-complex',
			badge: 'Complex',
			badgeClass: 'bg-warning text-dark',
			label: 'Complex Analytics: HashJoin, Sort Spill, Reformatting & 80x Misestimate (XML)',
			description: '12-operator XML plan with HashJoin, MergeJoin, Sort Worktable disk spill, StoreIndex reformatting, Restrict 92% filter drop, MRU TableScan, and Est/Act row skew.',
			sql: '',
			plan: [
				'<?xml version="1.0" encoding="UTF-8"?>',
				'<query>',
				'  <statementId>30981122</statementId>',
				'  <text><![CDATA[SQL Text: SELECT c.region, p.category, COUNT(*) AS cnt, SUM(ol.net_amt) AS revenue',
				'FROM dbo.orders o',
				'INNER JOIN dbo.order_lines ol ON ol.order_id = o.order_id',
				'LEFT OUTER JOIN dbo.customers c ON c.cust_id = o.cust_id',
				'INNER JOIN dbo.products p ON p.prod_id = ol.prod_id',
				'WHERE o.order_date >= @from_date',
				'  AND o.status = \'SHIPPED\'',
				'GROUP BY c.region, p.category',
				'ORDER BY revenue DESC]]></text>',
				'  <plan>',
				'    <planId>1</planId>',
				'    <planStatus>available</planStatus>',
				'    <planSharing>shareable</planSharing>',
				'    <execCount>85</execCount>',
				'    <avgTime>1845000</avgTime>',
				'    <maxTime>4120000</maxTime>',
				'    <avgPreQueryTime>4200</avgPreQueryTime>',
				'    <avgExecTime>1840800</avgExecTime>',
				'    <compileParameters>',
				'      <parameter><number>1</number><name>@from_date</name><type>date</type><value>2026-11-01</value></parameter>',
				'    </compileParameters>',
				'    <execParameters>',
				'      <parameter><number>1</number><name>@from_date</name><type>date</type><value>2025-01-01</value></parameter>',
				'    </execParameters>',
				'    <opTree>',
				'      <Emit>',
				'        <VA>0</VA>',
				'        <est><rowCnt>420</rowCnt><lio>18200</lio><pio>820</pio><rowSz>96</rowSz></est>',
				'        <act><rowCnt>1840</rowCnt><lio>198400</lio><pio>14620</pio></act>',
				'        <Sort>',
				'          <VA>1</VA>',
				'          <sortType>MergeSort</sortType>',
				'          <WorkTable><wtObjName>Worktable1</wtObjName></WorkTable>',
				'          <est><rowCnt>420</rowCnt><lio>840</lio><pio>120</pio><rowSz>96</rowSz></est>',
				'          <act><rowCnt>1840</rowCnt><lio>24200</lio><pio>3180</pio></act>',
				'          <GroupSorted>',
				'            <VA>2</VA>',
				'            <groupBy>c.region, p.category</groupBy>',
				'            <est><rowCnt>420</rowCnt><lio>120</lio><pio>0</pio><rowSz>96</rowSz></est>',
				'            <act><rowCnt>1840</rowCnt><lio>940</lio><pio>0</pio></act>',
				'            <Restrict>',
				'              <VA>3</VA>',
				'              <est><rowCnt>12000</rowCnt><lio>50</lio><pio>0</pio><rowSz>88</rowSz></est>',
				'              <act><rowCnt>28400</rowCnt><lio>410</lio><pio>0</pio></act>',
				'              <HashJoin>',
				'                <VA>4</VA>',
				'                <joinType>Left Outer Join</joinType>',
				'                <est><rowCnt>18000</rowCnt><lio>4200</lio><pio>220</pio><rowSz>88</rowSz></est>',
				'                <act><rowCnt>385000</rowCnt><lio>38500</lio><pio>4120</pio></act>',
				'                <MergeJoin>',
				'                  <VA>5</VA>',
				'                  <joinType>Inner Join</joinType>',
				'                  <est><rowCnt>16000</rowCnt><lio>1800</lio><pio>40</pio><rowSz>64</rowSz></est>',
				'                  <act><rowCnt>385000</rowCnt><lio>14200</lio><pio>820</pio></act>',
				'                  <IndexScan>',
				'                    <VA>6</VA>',
				'                    <objName>orders</objName>',
				'                    <corrName>o</corrName>',
				'                    <scanType>IndexScan</scanType>',
				'                    <indName>ix_orders_date</indName>',
				'                    <indId>2</indId>',
				'                    <positioning>ByKey</positioning>',
				'                    <scanOrder>ForwardScan</scanOrder>',
				'                    <scanCoverage>NonCovered</scanCoverage>',
				'                    <perKey><keyCol>order_date</keyCol><keyOrder>ASC</keyOrder></perKey>',
				'                    <dataIOSizeInKB>16</dataIOSizeInKB>',
				'                    <dataBufReplStrategy>MRU</dataBufReplStrategy>',
				'                    <est><rowCnt>3200</rowCnt><lio>2400</lio><pio>140</pio><rowSz>36</rowSz></est>',
				'                    <act><rowCnt>264000</rowCnt><lio>42800</lio><pio>2140</pio></act>',
				'                  </IndexScan>',
				'                  <TableScan>',
				'                    <VA>7</VA>',
				'                    <objName>order_lines</objName>',
				'                    <corrName>ol</corrName>',
				'                    <scanType>TableScan</scanType>',
				'                    <positioning>StartOfTable</positioning>',
				'                    <scanOrder>ForwardScan</scanOrder>',
				'                    <dataIOSizeInKB>16</dataIOSizeInKB>',
				'                    <dataBufReplStrategy>MRU</dataBufReplStrategy>',
				'                    <est><rowCnt>650000</rowCnt><lio>7200</lio><pio>240</pio><rowSz>48</rowSz></est>',
				'                    <act><rowCnt>650000</rowCnt><lio>64200</lio><pio>3840</pio></act>',
				'                  </TableScan>',
				'                </MergeJoin>',
				'                <StoreIndex>',
				'                  <VA>8</VA>',
				'                  <objName>Worktable2</objName>',
				'                  <est><rowCnt>92000</rowCnt><lio>1590</lio><pio>60</pio><rowSz>42</rowSz></est>',
				'                  <act><rowCnt>92000</rowCnt><lio>13150</lio><pio>520</pio></act>',
				'                  <Insert>',
				'                    <VA>9</VA>',
				'                    <objName>Worktable2</objName>',
				'                    <est><rowCnt>92000</rowCnt><lio>820</lio><pio>20</pio></est>',
				'                    <act><rowCnt>92000</rowCnt><lio>6400</lio><pio>180</pio></act>',
				'                    <TableScan>',
				'                      <VA>10</VA>',
				'                      <objName>customers</objName>',
				'                      <corrName>c</corrName>',
				'                      <scanType>TableScan</scanType>',
				'                      <positioning>StartOfTable</positioning>',
				'                      <scanOrder>ForwardScan</scanOrder>',
				'                      <dataIOSizeInKB>16</dataIOSizeInKB>',
				'                      <dataBufReplStrategy>MRU</dataBufReplStrategy>',
				'                      <est><rowCnt>92000</rowCnt><lio>770</lio><pio>40</pio><rowSz>42</rowSz></est>',
				'                      <act><rowCnt>92000</rowCnt><lio>6750</lio><pio>340</pio></act>',
				'                    </TableScan>',
				'                  </Insert>',
				'                </StoreIndex>',
				'              </HashJoin>',
				'            </Restrict>',
				'          </GroupSorted>',
				'        </Sort>',
				'      </Emit>',
				'      <est><totalLio>18200</totalLio><totalPio>820</totalPio></est>',
				'      <act><totalLio>198400</totalLio><totalPio>14620</totalPio></act>',
				'    </opTree>',
				'  </plan>',
				'</query>'
			].join('\n')
		},
		{
			id: 'ase-multiplan',
			badge: 'Multi-Plan',
			badgeClass: 'bg-danger',
			label: '3 Cached Plan Variants (Showcases Plan Picker & Compare Plans)',
			description: 'One cached statement with 3 <plan> variants: fast Covered IndexScan [A], regressed TableScan + Reformat + flipped join [B], and client-fetch slow [A]. Try "Compare Plans"!',
			sql: '',
			plan: [
				'<?xml version="1.0" encoding="UTF-8"?>',
				'<query>',
				'  <statementId>90814420</statementId>',
				'  <text><![CDATA[SQL Text: SELECT o.order_id, o.order_date, o.total_amt, c.cust_name',
				'FROM dbo.customers c',
				'INNER JOIN dbo.orders o ON o.cust_id = c.cust_id',
				'WHERE c.region_code = @region_code',
				'  AND o.status = \'OPEN\']]></text>',
				'  <plan>',
				'    <planId>101</planId>',
				'    <planStatus>available</planStatus>',
				'    <planSharing>shareable</planSharing>',
				'    <execCount>4200</execCount>',
				'    <avgTime>1850</avgTime>',
				'    <maxTime>9400</maxTime>',
				'    <avgPreQueryTime>120</avgPreQueryTime>',
				'    <maxPreQueryTime>650</maxPreQueryTime>',
				'    <avgExecTime>1730</avgExecTime>',
				'    <maxExecTime>8900</maxExecTime>',
				'    <compileParameters>',
				'      <parameter><number>1</number><name>@region_code</name><type>varchar(8)</type><value>SE</value></parameter>',
				'    </compileParameters>',
				'    <opTree>',
				'      <Emit>',
				'        <VA>0</VA>',
				'        <est><rowCnt>85</rowCnt><lio>190</lio><pio>2</pio><rowSz>80</rowSz></est>',
				'        <act><rowCnt>92</rowCnt><lio>210</lio><pio>1</pio></act>',
				'        <NLJoin>',
				'          <VA>1</VA>',
				'          <joinType>Inner Join</joinType>',
				'          <est><rowCnt>85</rowCnt><lio>190</lio><pio>2</pio></est>',
				'          <act><rowCnt>92</rowCnt><lio>210</lio><pio>1</pio></act>',
				'          <IndexScan>',
				'            <VA>2</VA>',
				'            <objName>customers</objName>',
				'            <corrName>c</corrName>',
				'            <scanType>IndexScan</scanType>',
				'            <indName>ix_customers_region</indName>',
				'            <indId>2</indId>',
				'            <positioning>ByKey</positioning>',
				'            <scanOrder>ForwardScan</scanOrder>',
				'            <scanCoverage>Covered</scanCoverage>',
				'            <perKey><keyCol>region_code</keyCol><keyOrder>ASC</keyOrder></perKey>',
				'            <indexIOSizeInKB>2</indexIOSizeInKB>',
				'            <indexBufReplStrategy>LRU</indexBufReplStrategy>',
				'            <est><rowCnt>22</rowCnt><lio>12</lio><pio>0</pio></est>',
				'            <act><rowCnt>24</rowCnt><lio>14</lio><pio>0</pio></act>',
				'          </IndexScan>',
				'          <IndexScan>',
				'            <VA>3</VA>',
				'            <objName>orders</objName>',
				'            <corrName>o</corrName>',
				'            <scanType>IndexScan</scanType>',
				'            <indName>ix_orders_cust_status</indName>',
				'            <indId>4</indId>',
				'            <positioning>ByKey</positioning>',
				'            <scanOrder>ForwardScan</scanOrder>',
				'            <scanCoverage>NonCovered</scanCoverage>',
				'            <perKey><keyCol>cust_id</keyCol><keyOrder>ASC</keyOrder></perKey>',
				'            <dataIOSizeInKB>2</dataIOSizeInKB>',
				'            <dataBufReplStrategy>LRU</dataBufReplStrategy>',
				'            <est><rowCnt>85</rowCnt><lio>178</lio><pio>2</pio></est>',
				'            <act><rowCnt>92</rowCnt><lio>196</lio><pio>1</pio></act>',
				'          </IndexScan>',
				'        </NLJoin>',
				'      </Emit>',
				'      <est><totalLio>190</totalLio><totalPio>2</totalPio></est>',
				'      <act><totalLio>210</totalLio><totalPio>1</totalPio></act>',
				'    </opTree>',
				'  </plan>',
				'  <plan>',
				'    <planId>102</planId>',
				'    <planStatus>available</planStatus>',
				'    <planSharing>notShareable</planSharing>',
				'    <execCount>640</execCount>',
				'    <avgTime>485000</avgTime>',
				'    <maxTime>1250000</maxTime>',
				'    <avgPreQueryTime>92000</avgPreQueryTime>',
				'    <maxPreQueryTime>310000</maxPreQueryTime>',
				'    <avgExecTime>393000</avgExecTime>',
				'    <maxExecTime>940000</maxExecTime>',
				'    <compileParameters>',
				'      <parameter><number>1</number><name>@region_code</name><type>varchar(8)</type><value>US</value></parameter>',
				'    </compileParameters>',
				'    <opTree>',
				'      <Emit>',
				'        <VA>0</VA>',
				'        <est><rowCnt>14000</rowCnt><lio>42000</lio><pio>1800</pio><rowSz>80</rowSz></est>',
				'        <act><rowCnt>18400</rowCnt><lio>86400</lio><pio>4210</pio></act>',
				'        <Sort>',
				'          <VA>1</VA>',
				'          <sortType>MergeSort</sortType>',
				'          <WorkTable><wtObjName>Worktable1</wtObjName></WorkTable>',
				'          <est><rowCnt>14000</rowCnt><lio>2400</lio><pio>180</pio></est>',
				'          <act><rowCnt>18400</rowCnt><lio>6800</lio><pio>640</pio></act>',
				'          <NLJoin>',
				'            <VA>2</VA>',
				'            <joinType>Inner Join</joinType>',
				'            <est><rowCnt>14000</rowCnt><lio>39600</lio><pio>1620</pio></est>',
				'            <act><rowCnt>18400</rowCnt><lio>79600</lio><pio>3570</pio></act>',
				'            <TableScan>',
				'              <VA>3</VA>',
				'              <objName>orders</objName>',
				'              <corrName>o</corrName>',
				'              <scanType>TableScan</scanType>',
				'              <positioning>StartOfTable</positioning>',
				'              <scanOrder>ForwardScan</scanOrder>',
				'              <dataIOSizeInKB>16</dataIOSizeInKB>',
				'              <dataBufReplStrategy>MRU</dataBufReplStrategy>',
				'              <est><rowCnt>180000</rowCnt><lio>31000</lio><pio>1320</pio></est>',
				'              <act><rowCnt>225000</rowCnt><lio>64200</lio><pio>2980</pio></act>',
				'            </TableScan>',
				'            <StoreIndex>',
				'              <VA>4</VA>',
				'              <objName>Worktable2</objName>',
				'              <est><rowCnt>32000</rowCnt><lio>8600</lio><pio>300</pio></est>',
				'              <act><rowCnt>38500</rowCnt><lio>15400</lio><pio>590</pio></act>',
				'              <Insert>',
				'                <VA>5</VA>',
				'                <objName>Worktable2</objName>',
				'                <est><rowCnt>32000</rowCnt><lio>4100</lio><pio>120</pio></est>',
				'                <act><rowCnt>38500</rowCnt><lio>7200</lio><pio>240</pio></act>',
				'                <TableScan>',
				'                  <VA>6</VA>',
				'                  <objName>customers</objName>',
				'                  <corrName>c</corrName>',
				'                  <scanType>TableScan</scanType>',
				'                  <positioning>StartOfTable</positioning>',
				'                  <scanOrder>ForwardScan</scanOrder>',
				'                  <dataIOSizeInKB>16</dataIOSizeInKB>',
				'                  <dataBufReplStrategy>MRU</dataBufReplStrategy>',
				'                  <est><rowCnt>32000</rowCnt><lio>4500</lio><pio>180</pio></est>',
				'                  <act><rowCnt>38500</rowCnt><lio>8200</lio><pio>350</pio></act>',
				'                </TableScan>',
				'              </Insert>',
				'            </StoreIndex>',
				'          </NLJoin>',
				'        </Sort>',
				'      </Emit>',
				'      <est><totalLio>42000</totalLio><totalPio>1800</totalPio></est>',
				'      <act><totalLio>86400</totalLio><totalPio>4210</totalPio></act>',
				'    </opTree>',
				'  </plan>',
				'  <plan>',
				'    <planId>103</planId>',
				'    <planStatus>available</planStatus>',
				'    <planSharing>shareable</planSharing>',
				'    <execCount>120</execCount>',
				'    <avgTime>245000</avgTime>',
				'    <maxTime>610000</maxTime>',
				'    <avgPreQueryTime>250</avgPreQueryTime>',
				'    <maxPreQueryTime>1100</maxPreQueryTime>',
				'    <avgExecTime>24500</avgExecTime>',
				'    <maxExecTime>52000</maxExecTime>',
				'    <compileParameters>',
				'      <parameter><number>1</number><name>@region_code</name><type>varchar(8)</type><value>NO</value></parameter>',
				'    </compileParameters>',
				'    <opTree>',
				'      <Emit>',
				'        <VA>0</VA>',
				'        <est><rowCnt>140</rowCnt><lio>310</lio><pio>4</pio><rowSz>80</rowSz></est>',
				'        <act><rowCnt>165</rowCnt><lio>340</lio><pio>2</pio></act>',
				'        <NLJoin>',
				'          <VA>1</VA>',
				'          <joinType>Inner Join</joinType>',
				'          <est><rowCnt>140</rowCnt><lio>310</lio><pio>4</pio></est>',
				'          <act><rowCnt>165</rowCnt><lio>340</lio><pio>2</pio></act>',
				'          <IndexScan>',
				'            <VA>2</VA>',
				'            <objName>customers</objName>',
				'            <corrName>c</corrName>',
				'            <scanType>IndexScan</scanType>',
				'            <indName>ix_customers_region</indName>',
				'            <indId>2</indId>',
				'            <positioning>ByKey</positioning>',
				'            <scanOrder>ForwardScan</scanOrder>',
				'            <scanCoverage>Covered</scanCoverage>',
				'            <perKey><keyCol>region_code</keyCol><keyOrder>ASC</keyOrder></perKey>',
				'            <indexIOSizeInKB>2</indexIOSizeInKB>',
				'            <indexBufReplStrategy>LRU</indexBufReplStrategy>',
				'            <est><rowCnt>35</rowCnt><lio>18</lio><pio>0</pio></est>',
				'            <act><rowCnt>41</rowCnt><lio>22</lio><pio>0</pio></act>',
				'          </IndexScan>',
				'          <IndexScan>',
				'            <VA>3</VA>',
				'            <objName>orders</objName>',
				'            <corrName>o</corrName>',
				'            <scanType>IndexScan</scanType>',
				'            <indName>ix_orders_cust_status</indName>',
				'            <indId>4</indId>',
				'            <positioning>ByKey</positioning>',
				'            <scanOrder>ForwardScan</scanOrder>',
				'            <scanCoverage>NonCovered</scanCoverage>',
				'            <perKey><keyCol>cust_id</keyCol><keyOrder>ASC</keyOrder></perKey>',
				'            <dataIOSizeInKB>2</dataIOSizeInKB>',
				'            <dataBufReplStrategy>LRU</dataBufReplStrategy>',
				'            <est><rowCnt>140</rowCnt><lio>292</lio><pio>4</pio></est>',
				'            <act><rowCnt>165</rowCnt><lio>318</lio><pio>2</pio></act>',
				'          </IndexScan>',
				'        </NLJoin>',
				'      </Emit>',
				'      <est><totalLio>310</totalLio><totalPio>4</totalPio></est>',
				'      <act><totalLio>340</totalLio><totalPio>2</totalPio></act>',
				'    </opTree>',
				'  </plan>',
				'</query>'
			].join('\n')
		}
	];

	// -------------------------------------------------------------------------
	// 3. POSTGRESQL (JSON & Plain-Text EXPLAIN - compatible with Native & PEV2)
	// -------------------------------------------------------------------------
	EXAMPLES.postgres = [
		{
			id: 'pg-small',
			badge: 'Small',
			badgeClass: 'bg-success',
			label: 'Simple Index Scan Lookup (JSON, ANALYZE + BUFFERS)',
			description: 'Fast OLTP Index Scan + Limit on public.orders with 100% buffer cache hit and accurate estimates. Works in Native & PEV2.',
			sql: '',
			plan: JSON.stringify([{
				'Query Text': 'SELECT o.order_id, o.order_date, o.total_amount, c.customer_name\nFROM public.orders o\nJOIN public.customers c ON c.customer_id = o.customer_id\nWHERE o.customer_id = 4821\nORDER BY o.order_date DESC\nLIMIT 20;',
				'Plan': {
					'Node Type': 'Limit',
					'Parallel Aware': false,
					'Async Capable': false,
					'Startup Cost': 0.85,
					'Total Cost': 14.92,
					'Plan Rows': 20,
					'Plan Width': 68,
					'Actual Startup Time': 0.068,
					'Actual Total Time': 0.245,
					'Actual Rows': 20,
					'Actual Loops': 1,
					'Shared Hit Blocks': 26,
					'Shared Read Blocks': 0,
					'Shared Dirtied Blocks': 0,
					'Shared Written Blocks': 0,
					'Temp Read Blocks': 0,
					'Temp Written Blocks': 0,
					'Plans': [
						{
							'Node Type': 'Nested Loop',
							'Parent Relationship': 'Outer',
							'Parallel Aware': false,
							'Async Capable': false,
							'Join Type': 'Inner',
							'Inner Unique': true,
							'Startup Cost': 0.85,
							'Total Cost': 14.92,
							'Plan Rows': 20,
							'Plan Width': 68,
							'Actual Startup Time': 0.065,
							'Actual Total Time': 0.238,
							'Actual Rows': 20,
							'Actual Loops': 1,
							'Shared Hit Blocks': 26,
							'Shared Read Blocks': 0,
							'Plans': [
								{
									'Node Type': 'Index Scan',
									'Parent Relationship': 'Outer',
									'Parallel Aware': false,
									'Async Capable': false,
									'Scan Direction': 'Backward',
									'Index Name': 'idx_orders_cust_date',
									'Relation Name': 'orders',
									'Schema': 'public',
									'Alias': 'o',
									'Startup Cost': 0.43,
									'Total Cost': 8.48,
									'Plan Rows': 20,
									'Plan Width': 36,
									'Actual Startup Time': 0.032,
									'Actual Total Time': 0.124,
									'Actual Rows': 20,
									'Actual Loops': 1,
									'Index Cond': '(customer_id = 4821)',
									'Shared Hit Blocks': 18,
									'Shared Read Blocks': 0
								},
								{
									'Node Type': 'Index Scan',
									'Parent Relationship': 'Inner',
									'Parallel Aware': false,
									'Async Capable': false,
									'Scan Direction': 'Forward',
									'Index Name': 'customers_pkey',
									'Relation Name': 'customers',
									'Schema': 'public',
									'Alias': 'c',
									'Startup Cost': 0.42,
									'Total Cost': 0.32,
									'Plan Rows': 1,
									'Plan Width': 36,
									'Actual Startup Time': 0.004,
									'Actual Total Time': 0.005,
									'Actual Rows': 1,
									'Actual Loops': 20,
									'Index Cond': '(customer_id = o.customer_id)',
									'Shared Hit Blocks': 8,
									'Shared Read Blocks': 0
								}
							]
						}
					]
				},
				'Planning': { 'Shared Hit Blocks': 12, 'Shared Read Blocks': 0 },
				'Planning Time': 0.382,
				'Execution Time': 0.295
			}], null, 2)
		},
		{
			id: 'pg-text',
			badge: 'Text Plan',
			badgeClass: 'bg-info text-dark',
			label: 'Plain-Text EXPLAIN (ANALYZE, BUFFERS) with Lossy Bitmap & Disk Sort',
			description: 'Standard psql plain-text EXPLAIN output featuring Lossy Bitmap Heap Scan, Seq Scan with 95% filter drop, external Disk Sort spill, and Settings.',
			sql: [
				'SELECT o.order_id, o.order_date, o.total_amount, c.region',
				'FROM public.orders o',
				'LEFT JOIN public.customers c ON c.customer_id = o.customer_id',
				'WHERE o.status = \'SHIPPED\'',
				'  AND o.total_amount > 250',
				'ORDER BY o.total_amount DESC;'
			].join('\n'),
			plan: [
				'Sort  (cost=48210.45..48420.12 rows=83868 width=52) (actual time=612.400..654.820 rows=42100 loops=1)',
				'  Sort Key: o.total_amount DESC',
				'  Sort Method: external merge  Disk: 18432kB',
				'  Buffers: shared hit=6840 read=14210, temp read=2304 written=2312',
				'  ->  Hash Left Join  (cost=16420.00..38920.50 rows=83868 width=52) (actual time=185.200..498.600 rows=42100 loops=1)',
				'        Hash Cond: (o.customer_id = c.customer_id)',
				'        Buffers: shared hit=6840 read=14210',
				'        ->  Bitmap Heap Scan on orders o  (cost=1420.50..21150.20 rows=83868 width=40) (actual time=48.100..284.400 rows=42100 loops=1)',
				'              Recheck Cond: (status = \'SHIPPED\'::text)',
				'              Rows Removed by Index Recheck: 185400',
				'              Filter: (total_amount > \'250\'::numeric)',
				'              Rows Removed by Filter: 782400',
				'              Heap Blocks: exact=1240 lossy=8420',
				'              Buffers: shared hit=4210 read=11420',
				'              ->  Bitmap Index Scan on idx_orders_status  (cost=0.00..1399.53 rows=824500 width=0) (actual time=44.800..44.800 rows=824500 loops=1)',
				'                    Index Cond: (status = \'SHIPPED\'::text)',
				'                    Buffers: shared hit=1120 read=1480',
				'        ->  Hash  (cost=12150.00..12150.00 rows=220000 width=20) (actual time=136.400..136.400 rows=220000 loops=1)',
				'              Buckets: 65536 (originally 65536)  Batches: 1 (originally 1)  Memory Usage: 12480kB',
				'              Buffers: shared hit=2630 read=2790',
				'              ->  Seq Scan on customers c  (cost=0.00..12150.00 rows=220000 width=20) (actual time=0.042..88.200 rows=220000 loops=1)',
				'                    Buffers: shared hit=2630 read=2790',
				'Planning:',
				'  Buffers: shared hit=28 read=2',
				'Planning Time: 1.840 ms',
				'Execution Time: 668.420 ms',
				'Settings: effective_cache_size = \'8GB\', random_page_cost = \'1.1\', work_mem = \'4MB\''
			].join('\n')
		},
		{
			id: 'pg-complex',
			badge: 'Complex',
			badgeClass: 'bg-warning text-dark',
			label: 'Parallel Hash Join Spill, Worker Shortfall, Memoize, JIT & Triggers (JSON)',
			description: 'Parallel query with Workers Launched < Planned, 8-batch Hash spill, 60x row misestimate, Index Only Scan Heap Fetches, Memoize evictions, JIT overhead, and Triggers.',
			sql: '',
			plan: JSON.stringify([{
				'Query Text': 'SELECT c.region, p.category, COUNT(*) AS cnt, SUM(ol.net_amount) AS revenue\nFROM public.order_lines ol\nJOIN public.orders o ON o.order_id = ol.order_id\nJOIN public.customers c ON c.customer_id = o.customer_id\nJOIN public.products p ON p.product_id = ol.product_id\nWHERE o.order_date >= DATE \'2025-01-01\'\nGROUP BY c.region, p.category\nORDER BY revenue DESC;',
				'Plan': {
					'Node Type': 'Sort',
					'Parallel Aware': false,
					'Async Capable': false,
					'Startup Cost': 184220.40,
					'Total Cost': 184245.90,
					'Plan Rows': 10200,
					'Plan Width': 64,
					'Actual Startup Time': 1142.80,
					'Actual Total Time': 1148.20,
					'Actual Rows': 1420,
					'Actual Loops': 1,
					'Sort Key': ['(sum(ol.net_amount)) DESC'],
					'Sort Method': 'quicksort',
					'Sort Space Used': 196,
					'Sort Space Type': 'Memory',
					'Shared Hit Blocks': 48200,
					'Shared Read Blocks': 62400,
					'Temp Read Blocks': 14800,
					'Temp Written Blocks': 14880,
					'I/O Read Time': 312.40,
					'Plans': [
						{
							'Node Type': 'Aggregate',
							'Strategy': 'Hashed',
							'Partial Mode': 'Finalize',
							'Parent Relationship': 'Outer',
							'Parallel Aware': false,
							'Async Capable': false,
							'Startup Cost': 183100.00,
							'Total Cost': 183540.00,
							'Plan Rows': 10200,
							'Plan Width': 64,
							'Actual Startup Time': 1132.40,
							'Actual Total Time': 1140.10,
							'Actual Rows': 1420,
							'Actual Loops': 1,
							'Group Key': ['c.region', 'p.category'],
							'Hash Buckets': 16384,
							'Peak Memory Usage': 1240,
							'Shared Hit Blocks': 48200,
							'Shared Read Blocks': 62400,
							'Temp Read Blocks': 14800,
							'Temp Written Blocks': 14880,
							'Plans': [
								{
									'Node Type': 'Gather Merge',
									'Parent Relationship': 'Outer',
									'Parallel Aware': false,
									'Async Capable': false,
									'Startup Cost': 180200.00,
									'Total Cost': 182450.00,
									'Plan Rows': 20400,
									'Plan Width': 64,
									'Actual Startup Time': 1098.20,
									'Actual Total Time': 1126.50,
									'Actual Rows': 4260,
									'Actual Loops': 1,
									'Workers Planned': 4,
									'Workers Launched': 2,
									'Shared Hit Blocks': 48200,
									'Shared Read Blocks': 62400,
									'Temp Read Blocks': 14800,
									'Temp Written Blocks': 14880,
									'Plans': [
										{
											'Node Type': 'Aggregate',
											'Strategy': 'Hashed',
											'Partial Mode': 'Partial',
											'Parent Relationship': 'Outer',
											'Parallel Aware': false,
											'Async Capable': false,
											'Startup Cost': 176200.00,
											'Total Cost': 177100.00,
											'Plan Rows': 10200,
											'Plan Width': 64,
											'Actual Startup Time': 1065.00,
											'Actual Total Time': 1072.40,
											'Actual Rows': 1420,
											'Actual Loops': 3,
											'Group Key': ['c.region', 'p.category'],
											'Shared Hit Blocks': 48200,
											'Shared Read Blocks': 62400,
											'Temp Read Blocks': 14800,
											'Temp Written Blocks': 14880,
											'Plans': [
												{
													'Node Type': 'Nested Loop',
													'Parent Relationship': 'Outer',
													'Parallel Aware': false,
													'Async Capable': false,
													'Join Type': 'Inner',
													'Inner Unique': true,
													'Startup Cost': 54200.00,
													'Total Cost': 168400.00,
													'Plan Rows': 12500,
													'Plan Width': 48,
													'Actual Startup Time': 312.00,
													'Actual Total Time': 980.20,
													'Actual Rows': 248000,
													'Actual Loops': 3,
													'Shared Hit Blocks': 48200,
													'Shared Read Blocks': 62400,
													'Temp Read Blocks': 14800,
													'Temp Written Blocks': 14880,
													'Plans': [
														{
															'Node Type': 'Hash Join',
															'Parent Relationship': 'Outer',
															'Parallel Aware': true,
															'Async Capable': false,
															'Join Type': 'Inner',
															'Inner Unique': false,
															'Startup Cost': 54199.40,
															'Total Cost': 152800.00,
															'Plan Rows': 12500,
															'Plan Width': 40,
															'Actual Startup Time': 310.50,
															'Actual Total Time': 845.60,
															'Actual Rows': 248000,
															'Actual Loops': 3,
															'Hash Cond': '(ol.order_id = o.order_id)',
															'Shared Hit Blocks': 24200,
															'Shared Read Blocks': 58200,
															'Temp Read Blocks': 14800,
															'Temp Written Blocks': 14880,
															'Plans': [
																{
																	'Node Type': 'Seq Scan',
																	'Parent Relationship': 'Outer',
																	'Parallel Aware': true,
																	'Async Capable': false,
																	'Relation Name': 'order_lines',
																	'Schema': 'public',
																	'Alias': 'ol',
																	'Startup Cost': 0.00,
																	'Total Cost': 68400.00,
																	'Plan Rows': 600000,
																	'Plan Width': 24,
																	'Actual Startup Time': 0.140,
																	'Actual Total Time': 318.40,
																	'Actual Rows': 610000,
																	'Actual Loops': 3,
																	'Shared Hit Blocks': 11200,
																	'Shared Read Blocks': 41800,
																	'I/O Read Time': 224.80,
																	'Workers': [
																		{ 'Worker Number': 0, 'Actual Startup Time': 0.160, 'Actual Total Time': 322.10, 'Actual Rows': 618000, 'Actual Loops': 1 },
																		{ 'Worker Number': 1, 'Actual Startup Time': 0.130, 'Actual Total Time': 315.40, 'Actual Rows': 598000, 'Actual Loops': 1 }
																	]
																},
																{
																	'Node Type': 'Hash',
																	'Parent Relationship': 'Inner',
																	'Parallel Aware': true,
																	'Async Capable': false,
																	'Startup Cost': 48200.00,
																	'Total Cost': 48200.00,
																	'Plan Rows': 8500,
																	'Plan Width': 24,
																	'Actual Startup Time': 298.00,
																	'Actual Total Time': 298.00,
																	'Actual Rows': 142000,
																	'Actual Loops': 3,
																	'Hash Buckets': 65536,
																	'Original Hash Buckets': 16384,
																	'Hash Batches': 8,
																	'Original Hash Batches': 1,
																	'Peak Memory Usage': 4096,
																	'Shared Hit Blocks': 13000,
																	'Shared Read Blocks': 16400,
																	'Temp Written Blocks': 14880,
																	'Plans': [
																		{
																			'Node Type': 'Index Only Scan',
																			'Parent Relationship': 'Outer',
																			'Parallel Aware': true,
																			'Async Capable': false,
																			'Scan Direction': 'Forward',
																			'Index Name': 'idx_orders_date_cust',
																			'Relation Name': 'orders',
																			'Schema': 'public',
																			'Alias': 'o',
																			'Startup Cost': 0.43,
																			'Total Cost': 48200.00,
																			'Plan Rows': 8500,
																			'Plan Width': 24,
																			'Actual Startup Time': 0.220,
																			'Actual Total Time': 195.40,
																			'Actual Rows': 142000,
																			'Actual Loops': 3,
																			'Index Cond': '(order_date >= \'2025-01-01\'::date)',
																			'Heap Fetches': 198400,
																			'Shared Hit Blocks': 13000,
																			'Shared Read Blocks': 16400
																		}
																	]
																}
															]
														},
														{
															'Node Type': 'Memoize',
															'Parent Relationship': 'Inner',
															'Parallel Aware': false,
															'Async Capable': false,
															'Startup Cost': 0.60,
															'Total Cost': 0.72,
															'Plan Rows': 1,
															'Plan Width': 20,
															'Actual Startup Time': 0.001,
															'Actual Total Time': 0.001,
															'Actual Rows': 1,
															'Actual Loops': 248000,
															'Cache Key': 'ol.product_id',
															'Cache Mode': 'logical',
															'Cache Hits': 210400,
															'Cache Misses': 37600,
															'Cache Evictions': 18420,
															'Cache Overflows': 42,
															'Peak Memory Usage': 4097,
															'Shared Hit Blocks': 24000,
															'Shared Read Blocks': 4200,
															'Plans': [
																{
																	'Node Type': 'Index Scan',
																	'Parent Relationship': 'Outer',
																	'Parallel Aware': false,
																	'Async Capable': false,
																	'Scan Direction': 'Forward',
																	'Index Name': 'products_pkey',
																	'Relation Name': 'products',
																	'Schema': 'public',
																	'Alias': 'p',
																	'Startup Cost': 0.42,
																	'Total Cost': 0.68,
																	'Plan Rows': 1,
																	'Plan Width': 20,
																	'Actual Startup Time': 0.002,
																	'Actual Total Time': 0.003,
																	'Actual Rows': 1,
																	'Actual Loops': 37600,
																	'Index Cond': '(product_id = ol.product_id)',
																	'Shared Hit Blocks': 24000,
																	'Shared Read Blocks': 4200
																}
															]
														}
													]
												}
											]
										}
									]
								}
							]
						}
					]
				},
				'Settings': {
					'work_mem': '4MB',
					'effective_cache_size': '16GB',
					'max_parallel_workers_per_gather': '4',
					'random_page_cost': '1.1'
				},
				'Planning': { 'Shared Hit Blocks': 64, 'Shared Read Blocks': 4 },
				'Planning Time': 4.82,
				'Triggers': [
					{ 'Trigger Name': 'trg_audit_analytics_log', 'Relation': 'analytics_audit', 'Time': 345.20, 'Calls': 1420 }
				],
				'JIT': {
					'Functions': 24,
					'Options': { 'Inlining': true, 'Optimization': true, 'Expressions': true, 'Deforming': true },
					'Timing': { 'Generation': 4.20, 'Inlining': 38.40, 'Optimization': 242.10, 'Emission': 64.50, 'Total': 349.20 }
				},
				'Execution Time': 1520.40
			}], null, 2)
		},
		{
			id: 'pg-cte-neverexec',
			badge: 'CTE + SubPlan',
			badgeClass: 'bg-danger',
			label: 'CTE, Correlated SubPlan (Hot Loop), WindowAgg & Never-Executed Partition',
			description: 'Partitioned Append with a hatched Never-Executed branch (Actual Loops=0), CTE materialization, correlated SubPlan running 2,500 loops, WindowAgg, and Disk Sort.',
			sql: '',
			plan: JSON.stringify([{
				'Query Text': 'WITH recent_orders AS MATERIALIZED (\n  SELECT order_id, customer_id, order_date, total_amount\n  FROM public.orders_part\n  WHERE order_date >= DATE \'2026-01-01\'\n)\nSELECT r.order_id, r.customer_id, r.total_amount,\n       RANK() OVER (PARTITION BY r.customer_id ORDER BY r.total_amount DESC) AS cust_rank,\n       (SELECT MAX(i.paid_at) FROM public.invoices i WHERE i.order_id = r.order_id) AS last_paid_at\nFROM recent_orders r\nORDER BY r.total_amount DESC;',
				'Plan': {
					'Node Type': 'Sort',
					'Parallel Aware': false,
					'Async Capable': false,
					'Startup Cost': 42850.00,
					'Total Cost': 43120.00,
					'Plan Rows': 2500,
					'Plan Width': 56,
					'Actual Startup Time': 582.40,
					'Actual Total Time': 612.80,
					'Actual Rows': 2500,
					'Actual Loops': 1,
					'Sort Key': ['r.total_amount DESC'],
					'Sort Method': 'external merge',
					'Sort Space Used': 9420,
					'Sort Space Type': 'Disk',
					'Shared Hit Blocks': 19840,
					'Shared Read Blocks': 3210,
					'Temp Read Blocks': 1180,
					'Temp Written Blocks': 1190,
					'Plans': [
						{
							'Node Type': 'WindowAgg',
							'Parent Relationship': 'Outer',
							'Parallel Aware': false,
							'Async Capable': false,
							'Startup Cost': 14200.00,
							'Total Cost': 42150.00,
							'Plan Rows': 2500,
							'Plan Width': 56,
							'Actual Startup Time': 142.20,
							'Actual Total Time': 524.60,
							'Actual Rows': 2500,
							'Actual Loops': 1,
							'Shared Hit Blocks': 19840,
							'Shared Read Blocks': 3210,
							'Plans': [
								{
									'Node Type': 'Append',
									'Parent Relationship': 'InitPlan',
									'Subplan Name': 'CTE recent_orders',
									'Parallel Aware': false,
									'Async Capable': false,
									'Startup Cost': 0.00,
									'Total Cost': 12400.00,
									'Plan Rows': 2500,
									'Plan Width': 40,
									'Actual Startup Time': 0.085,
									'Actual Total Time': 118.40,
									'Actual Rows': 2500,
									'Actual Loops': 1,
									'Subplans Removed': 4,
									'Shared Hit Blocks': 6420,
									'Shared Read Blocks': 1840,
									'Plans': [
										{
											'Node Type': 'Seq Scan',
											'Parent Relationship': 'Member',
											'Parallel Aware': false,
											'Async Capable': false,
											'Relation Name': 'orders_part_2026_q4',
											'Schema': 'public',
											'Alias': 'orders_part_1',
											'Startup Cost': 0.00,
											'Total Cost': 11200.00,
											'Plan Rows': 2400,
											'Plan Width': 40,
											'Actual Startup Time': 0.082,
											'Actual Total Time': 116.80,
											'Actual Rows': 2500,
											'Actual Loops': 1,
											'Filter': '(order_date >= \'2026-01-01\'::date)',
											'Rows Removed by Filter': 48500,
											'Shared Hit Blocks': 6420,
											'Shared Read Blocks': 1840
										},
										{
											'Node Type': 'Index Scan',
											'Parent Relationship': 'Member',
											'Parallel Aware': false,
											'Async Capable': false,
											'Scan Direction': 'Forward',
											'Index Name': 'idx_orders_2025_date',
											'Relation Name': 'orders_part_2025_archive',
											'Schema': 'public',
											'Alias': 'orders_part_2',
											'Startup Cost': 0.43,
											'Total Cost': 1200.00,
											'Plan Rows': 100,
											'Plan Width': 40,
											'Actual Startup Time': 0.0,
											'Actual Total Time': 0.0,
											'Actual Rows': 0,
											'Actual Loops': 0,
											'Index Cond': '(order_date >= \'2026-01-01\'::date)',
											'Shared Hit Blocks': 0,
											'Shared Read Blocks': 0
										}
									]
								},
								{
									'Node Type': 'Sort',
									'Parent Relationship': 'Outer',
									'Parallel Aware': false,
									'Async Capable': false,
									'Startup Cost': 14200.00,
									'Total Cost': 14260.00,
									'Plan Rows': 2500,
									'Plan Width': 40,
									'Actual Startup Time': 141.80,
									'Actual Total Time': 146.40,
									'Actual Rows': 2500,
									'Actual Loops': 1,
									'Sort Key': ['r.customer_id', 'r.total_amount DESC'],
									'Sort Method': 'quicksort',
									'Sort Space Used': 248,
									'Sort Space Type': 'Memory',
									'Shared Hit Blocks': 6420,
									'Shared Read Blocks': 1840,
									'Plans': [
										{
											'Node Type': 'CTE Scan',
											'Parent Relationship': 'Outer',
											'Parallel Aware': false,
											'Async Capable': false,
											'CTE Name': 'recent_orders',
											'Alias': 'r',
											'Startup Cost': 0.00,
											'Total Cost': 50.00,
											'Plan Rows': 2500,
											'Plan Width': 40,
											'Actual Startup Time': 0.092,
											'Actual Total Time': 124.20,
											'Actual Rows': 2500,
											'Actual Loops': 1,
											'Shared Hit Blocks': 6420,
											'Shared Read Blocks': 1840
										}
									]
								},
								{
									'Node Type': 'Aggregate',
									'Strategy': 'Plain',
									'Partial Mode': 'Simple',
									'Parent Relationship': 'SubPlan',
									'Subplan Name': 'SubPlan 1',
									'Parallel Aware': false,
									'Async Capable': false,
									'Startup Cost': 10.80,
									'Total Cost': 10.81,
									'Plan Rows': 1,
									'Plan Width': 8,
									'Actual Startup Time': 0.142,
									'Actual Total Time': 0.143,
									'Actual Rows': 1,
									'Actual Loops': 2500,
									'Shared Hit Blocks': 13420,
									'Shared Read Blocks': 1370,
									'Plans': [
										{
											'Node Type': 'Index Scan',
											'Parent Relationship': 'Outer',
											'Parallel Aware': false,
											'Async Capable': false,
											'Scan Direction': 'Forward',
											'Index Name': 'idx_invoices_order_id',
											'Relation Name': 'invoices',
											'Schema': 'public',
											'Alias': 'i',
											'Startup Cost': 0.43,
											'Total Cost': 10.78,
											'Plan Rows': 3,
											'Plan Width': 8,
											'Actual Startup Time': 0.135,
											'Actual Total Time': 0.138,
											'Actual Rows': 2,
											'Actual Loops': 2500,
											'Index Cond': '(order_id = r.order_id)',
											'Shared Hit Blocks': 13420,
											'Shared Read Blocks': 1370
										}
									]
								}
							]
						}
					]
				},
				'Planning Time': 2.15,
				'Execution Time': 621.40
			}], null, 2)
		}
	];

	// -------------------------------------------------------------------------
	// 4. ORACLE (DBMS_XPLAN TYPICAL / ALLSTATS LAST / Parallel+Adaptive / SQL Monitor)
	// -------------------------------------------------------------------------
	EXAMPLES.oracle = [
		{
			id: 'ora-small',
			badge: 'Small',
			badgeClass: 'bg-success',
			label: 'Simple PK Index Unique Scan (DBMS_XPLAN TYPICAL)',
			description: 'Clean OLTP lookup via INDEX UNIQUE SCAN + TABLE ACCESS BY INDEX ROWID with Predicate Information and Query Block aliases.',
			sql: '',
			plan: [
				'SQL_ID  7g4k2m9p8q1r3, child number 0',
				'-------------------------------------',
				'SELECT o.order_id, o.order_date, o.total_amount, c.customer_name',
				'FROM sales.orders o',
				'JOIN sales.customers c ON c.customer_id = o.customer_id',
				'WHERE o.order_id = :b1',
				'',
				'Plan hash value: 2841905124',
				'',
				'-----------------------------------------------------------------------------------------------',
				'| Id  | Operation                     | Name         | Rows  | Bytes | Cost (%CPU)| Time     |',
				'-----------------------------------------------------------------------------------------------',
				'|   0 | SELECT STATEMENT              |              |       |       |     5 (100)|          |',
				'|   1 |  NESTED LOOPS                 |              |     1 |    72 |     5   (0)| 00:00:01 |',
				'|   2 |   TABLE ACCESS BY INDEX ROWID | ORDERS       |     1 |    38 |     3   (0)| 00:00:01 |',
				'|*  3 |    INDEX UNIQUE SCAN          | PK_ORDERS    |     1 |       |     2   (0)| 00:00:01 |',
				'|   4 |   TABLE ACCESS BY INDEX ROWID | CUSTOMERS    |     1 |    34 |     2   (0)| 00:00:01 |',
				'|*  5 |    INDEX UNIQUE SCAN          | PK_CUSTOMERS |     1 |       |     1   (0)| 00:00:01 |',
				'-----------------------------------------------------------------------------------------------',
				'',
				'Query Block Name / Object Alias (identified by operation id):',
				'-------------------------------------------------------------',
				'   1 - SEL$58A6D7F6',
				'   2 - SEL$58A6D7F6 / O@SEL$1',
				'   3 - SEL$58A6D7F6 / O@SEL$1',
				'   4 - SEL$58A6D7F6 / C@SEL$1',
				'   5 - SEL$58A6D7F6 / C@SEL$1',
				'',
				'Predicate Information (identified by operation id):',
				'---------------------------------------------------',
				'   3 - access("O"."ORDER_ID"=:B1)',
				'   5 - access("C"."CUSTOMER_ID"="O"."CUSTOMER_ID")'
			].join('\n')
		},
		{
			id: 'ora-medium',
			badge: 'Medium',
			badgeClass: 'bg-primary',
			label: 'ALLSTATS LAST: 120x Row Misestimate, Temp Spill & Implicit Conversion',
			description: 'Runtime statistics showing severe E-Rows vs A-Rows skew, Hash Join spilling to Temp, Full Table Scan with INTERNAL_FUNCTION conversion, and dynamic sampling note.',
			sql: '',
			plan: [
				'SQL_ID  3f9z1x8c2v5b7, child number 1',
				'-------------------------------------',
				'SELECT o.order_id, o.order_date, o.total_amount, c.region_code',
				'FROM sales.orders o',
				'JOIN sales.customers c ON c.customer_id = o.customer_id',
				'WHERE o.status = 1',
				'  AND o.order_date >= :b_since',
				'ORDER BY o.total_amount DESC',
				'',
				'Plan hash value: 3910428711',
				'',
				'-----------------------------------------------------------------------------------------------------------------------------------------------------------',
				'| Id  | Operation             | Name      | Starts | E-Rows | Cost (%CPU)| TempSpc| A-Rows |   A-Time   | Buffers | Reads  |  OMem |  1Mem | Used-Mem | Used-Tmp|',
				'-----------------------------------------------------------------------------------------------------------------------------------------------------------',
				'|   0 | SELECT STATEMENT      |           |      1 |        | 18420 (100)|        |  48200 |00:00:06.84 |   94210 |  28410 |       |       |          |         |',
				'|   1 |  SORT ORDER BY        |           |      1 |    400 | 18420   (4)|    18M |  48200 |00:00:06.84 |   94210 |  28410 |  9420K|  1190K| 2048K (1)|     16M |',
				'|*  2 |   HASH JOIN           |           |      1 |    400 | 17850   (3)|    64M |  48200 |00:00:05.92 |   94210 |  28410 | 48200K|  6420K| 8192K (1)|     58M |',
				'|*  3 |    TABLE ACCESS FULL  | CUSTOMERS |      1 |  85000 |  2420   (2)|        |  85000 |00:00:00.48 |   12410 |   1200 |       |       |          |         |',
				'|*  4 |    TABLE ACCESS FULL  | ORDERS    |      1 |    400 | 14820   (3)|        |  48200 |00:00:04.12 |   81800 |  27210 |       |       |          |         |',
				'-----------------------------------------------------------------------------------------------------------------------------------------------------------',
				'',
				'Predicate Information (identified by operation id):',
				'---------------------------------------------------',
				'   2 - access("C"."CUSTOMER_ID"="O"."CUSTOMER_ID")',
				'   3 - filter("C"."ACTIVE_FLAG"=\'Y\')',
				'   4 - filter(("O"."ORDER_DATE">=:B_SINCE AND INTERNAL_FUNCTION("STATUS")=1))',
				'',
				'Note',
				'-----',
				'   - dynamic statistics used: dynamic sampling (level=2)',
				'   - statistics feedback used for this statement'
			].join('\n')
		},
		{
			id: 'ora-complex',
			badge: 'Complex',
			badgeClass: 'bg-warning text-dark',
			label: 'Parallel + Partitioned + Adaptive Plan + Unused Hint Report',
			description: 'PX COORDINATOR parallel execution (P->P, P->S, S->P bottleneck), PARTITION RANGE ALL, HASH JOIN BUFFERED, Bloom filter, inactive adaptive branch, Temp spill, and Hint Report warnings.',
			sql: '',
			plan: [
				'SQL_ID  9p2m4k6j8h0g1, child number 0',
				'-------------------------------------',
				'SELECT /*+ PARALLEL(8) USE_NL(p) BAD_HINT(o) */ c.region, p.category, SUM(ol.net_amount) AS rev',
				'FROM sales.order_lines ol',
				'JOIN sales.orders o ON o.order_id = ol.order_id',
				'JOIN sales.customers c ON c.customer_id = o.customer_id',
				'JOIN sales.products p ON p.product_id = ol.product_id',
				'WHERE o.order_date >= DATE \'2025-01-01\'',
				'GROUP BY c.region, p.category',
				'ORDER BY rev DESC',
				'',
				'Plan hash value: 4108892317',
				'',
				'---------------------------------------------------------------------------------------------------------------------------------------------------',
				'| Id  | Operation                       | Name        | Rows  | Bytes |TempSpc| Cost (%CPU)| Time     | Pstart| Pstop |    TQ  |IN-OUT| PQ Distrib |',
				'---------------------------------------------------------------------------------------------------------------------------------------------------',
				'|   0 | SELECT STATEMENT                |             |   420 | 32760 |       | 84250   (3)| 00:00:04 |       |       |        |      |            |',
				'|   1 |  PX COORDINATOR                 |             |       |       |       |            |          |       |       |        |      |            |',
				'|   2 |   PX SEND QC (ORDER)            | :TQ10004    |   420 | 32760 |       | 84250   (3)| 00:00:04 |       |       |  Q1,04 | P->S | QC (ORDER) |',
				'|   3 |    SORT ORDER BY                |             |   420 | 32760 |       | 84250   (3)| 00:00:04 |       |       |  Q1,04 | PCWP |            |',
				'|   4 |     PX RECEIVE                  |             |   420 | 32760 |       | 84249   (3)| 00:00:04 |       |       |  Q1,04 | PCWP |            |',
				'|   5 |      PX SEND RANGE              | :TQ10003    |   420 | 32760 |       | 84249   (3)| 00:00:04 |       |       |  Q1,03 | P->P | RANGE      |',
				'|   6 |       HASH GROUP BY             |             |   420 | 32760 |       | 84249   (3)| 00:00:04 |       |       |  Q1,03 | PCWP |            |',
				'|   7 |        PX RECEIVE               |             |   420 | 32760 |       | 84249   (3)| 00:00:04 |       |       |  Q1,03 | PCWP |            |',
				'|   8 |         PX SEND HASH            | :TQ10002    |   420 | 32760 |       | 84249   (3)| 00:00:04 |       |       |  Q1,02 | P->P | HASH       |',
				'|   9 |          HASH GROUP BY          |             |   420 | 32760 |       | 84249   (3)| 00:00:04 |       |       |  Q1,02 | PCWP |            |',
				'|* 10 |           HASH JOIN BUFFERED    |             |  4800K|   360M|   182M| 84120   (3)| 00:00:04 |       |       |  Q1,02 | PCWP |            |',
				'|  11 |            PX RECEIVE           |             |   250K|    12M|       |  4820   (2)| 00:00:01 |       |       |  Q1,02 | PCWP |            |',
				'|  12 |             PX SEND BROADCAST   | :TQ10000    |   250K|    12M|       |  4820   (2)| 00:00:01 |       |       |  Q1,00 | S->P | BROADCAST  |',
				'|  13 |              TABLE ACCESS FULL  | PRODUCTS    |   250K|    12M|       |  4820   (2)| 00:00:01 |       |       |        |      |            |',
				'|* 14 |            HASH JOIN            |             |  4800K|   240M|   140M| 62400   (3)| 00:00:03 |       |       |  Q1,02 | PCWP |            |',
				'|- 15 |             NESTED LOOPS        |             |  4800K|   240M|       | 62400   (3)| 00:00:03 |       |       |  Q1,02 | PCWP |            |',
				'|- 16 |              STATISTICS COLLECTOR|            |       |       |       |            |          |       |       |  Q1,02 | PCWP |            |',
				'|  17 |               PX RECEIVE        |             |   640K|    24M|       | 14200   (2)| 00:00:01 |       |       |  Q1,02 | PCWP |            |',
				'|  18 |                PX SEND HASH     | :TQ10001    |   640K|    24M|       | 14200   (2)| 00:00:01 |       |       |  Q1,01 | P->P | HASH       |',
				'|  19 |                 JOIN FILTER CREATE| :BF0000   |   640K|    24M|       | 14200   (2)| 00:00:01 |       |       |  Q1,01 | PCWP |            |',
				'|  20 |                  PX BLOCK ITERATOR|           |   640K|    24M|       | 14200   (2)| 00:00:01 |     1 |    12 |  Q1,01 | PCWC |            |',
				'|* 21 |                   TABLE ACCESS FULL| ORDERS   |   640K|    24M|       | 14200   (2)| 00:00:01 |     1 |    12 |  Q1,01 | PCWP |            |',
				'|  22 |             PX PARTITION RANGE ALL|           |  8500K|   280M|       | 32100   (3)| 00:00:02 |     1 |    24 |  Q1,02 | PCWC |            |',
				'|* 23 |              TABLE ACCESS FULL  | ORDER_LINES |  8500K|   280M|       | 32100   (3)| 00:00:02 |     1 |    24 |  Q1,02 | PCWP |            |',
				'---------------------------------------------------------------------------------------------------------------------------------------------------',
				'',
				'Predicate Information (identified by operation id):',
				'---------------------------------------------------',
				'  10 - access("P"."PRODUCT_ID"="OL"."PRODUCT_ID")',
				'  14 - access("O"."ORDER_ID"="OL"."ORDER_ID")',
				'  21 - filter("O"."ORDER_DATE">=TO_DATE(\' 2025-01-01 00:00:00\', \'syyyy-mm-dd hh24:mi:ss\'))',
				'  23 - filter(SYS_OP_BLOOM_FILTER(:BF0000,"OL"."ORDER_ID"))',
				'',
				'Hint Report (identified by operation id / Query Block Name / Object Alias):',
				'Total hints for statement: 3 (U - Unused (1), E - Syntax error (1))',
				'---------------------------------------------------------------------------',
				'   1 -  SEL$1',
				'           E -  BAD_HINT(o)',
				'  13 -  SEL$1 / P@SEL$1',
				'           U -  USE_NL(p)',
				'',
				'Note',
				'-----',
				'   - Degree of Parallelism is 8 because of hint',
				'   - this is an adaptive plan (rows marked \'-\' are inactive)'
			].join('\n')
		},
		{
			id: 'ora-sqlmon',
			badge: 'SQL Monitor',
			badgeClass: 'bg-danger',
			label: 'SQL Monitor TEXT Report (Live EXECUTING + Activity Samples + Temp Spill)',
			description: 'DBMS_SQLTUNE.REPORT_SQL_MONITOR live report with DOP=8, active executing operators (->), ASH Activity % breakdown, direct path read temp, and 180x actual row skew.',
			sql: '',
			plan: [
				'SQL Monitoring Report',
				'',
				'SQL Text',
				'------------------------------',
				'SELECT /*+ MONITOR PARALLEL(8) */ o.region_id, p.category, SUM(ol.net_amount)',
				'FROM sales.order_lines ol',
				'JOIN sales.orders o ON o.order_id = ol.order_id',
				'JOIN sales.products p ON p.product_id = ol.product_id',
				'WHERE o.order_date >= DATE \'2025-01-01\'',
				'GROUP BY o.region_id, p.category',
				'',
				'Global Information',
				'------------------------------',
				' Status              :  EXECUTING',
				' Instance ID         :  1',
				' Session             :  ANALYTICS (412:19821)',
				' SQL ID              :  8k3m9x2q4w7z1',
				' SQL Execution ID    :  16777216',
				' Execution Started   :  12/02/2026 14:22:08',
				' First Refresh Time  :  12/02/2026 14:22:10',
				' Last Refresh Time   :  12/02/2026 14:22:54',
				' Duration            :  46s',
				' Module/Action       :  ReportingEngine/MonthlyRollup',
				' Program             :  java@app01',
				'',
				'Parallel Execution Details (DOP=8 , Servers Allocated=16)',
				'',
				'Global Stats',
				'==============================================================================================================',
				'| Elapsed |   Cpu   |    IO    | Concurrency |  Other   | Buffer | Read | Read  | Write | Write | Cell   |',
				'| Time(s) | Time(s) | Waits(s) |  Waits(s)   | Waits(s) |  Gets  | Reqs | Bytes | Reqs  | Bytes | Offload|',
				'==============================================================================================================',
				'|     184 |      62 |      118 |           1 |        3 |     2M |  94K |   8GB |   28K |   4GB |   0.0% |',
				'==============================================================================================================',
				'',
				'SQL Plan Monitoring Details (Plan Hash Value=359705799)',
				'=====================================================================================================================================================================================',
				'| Id   | Operation                     | Name        |  Rows   | Cost  |   Time    | Start  | Execs |   Rows   | Read | Read  | Write | Write |  Mem  | Temp  | Activity | Activity Detail             |',
				'|      |                               |             | (Estim) |       | Active(s) | Active |       | (Actual) | Reqs | Bytes | Reqs  | Bytes | (Max) | (Max) |   (%)    | (# samples)                 |',
				'=====================================================================================================================================================================================',
				'|    0 | SELECT STATEMENT              |             |         |       |        40 |     +6 |     1 |        0 |      |       |       |       |     . |     . |          |                             |',
				'|    1 |  PX COORDINATOR               |             |         |       |        40 |     +6 |    17 |        0 |      |       |       |       |     . |     . |          |                             |',
				'|    2 |   PX SEND QC (RANDOM)         | :TQ10002    |     420 | 84250 |        38 |     +8 |     8 |        0 |      |       |       |       |     . |     . |          |                             |',
				'| -> 3 |    HASH GROUP BY              |             |     420 | 84250 |        38 |     +8 |     8 |        0 |      |       |       |       |   48M |     . |     8.33 | Cpu (6)                     |',
				'| -> 4 |     HASH JOIN                 |             |     25K | 72400 |        44 |     +2 |     8 |    4500K |  18K |   2GB |   28K |   4GB |  256M |   4GB |    58.33 | Cpu (14)                    |',
				'|      |                               |             |         |       |           |        |       |          |      |       |       |       |       |       |          | direct path read temp (16)  |',
				'|      |                               |             |         |       |           |        |       |          |      |       |       |       |       |       |          | direct path write temp (12) |',
				'|    5 |      PX RECEIVE               |             |     12K | 14200 |         8 |     +2 |     8 |    2200K |      |       |       |       |     . |     . |     2.78 | Cpu (2)                     |',
				'|    6 |       PX SEND HASH            | :TQ10000    |     12K | 14200 |         8 |     +2 |     8 |    2200K |      |       |       |       |     . |     . |     2.78 | Cpu (2)                     |',
				'|    7 |        PX BLOCK ITERATOR      |             |     12K | 14200 |         8 |     +2 |     8 |    2200K |      |       |       |       |     . |     . |          |                             |',
				'|    8 |         TABLE ACCESS FULL     | ORDERS      |     12K | 14200 |         8 |     +2 |   104 |    2200K |  12K |   1GB |       |       |     . |     . |     5.56 | db file scattered read (4)  |',
				'| -> 9 |      PX BLOCK ITERATOR        |             |   8500K | 41200 |        42 |     +4 |     8 |    6800K |      |       |       |       |     . |     . |          |                             |',
				'| -> 10|       TABLE ACCESS FULL       | ORDER_LINES |   8500K | 41200 |        42 |     +4 |   208 |    6800K |  64K |   5GB |       |       |     . |     . |    22.22 | direct path read (12)       |',
				'|      |                               |             |         |       |           |        |       |          |      |       |       |       |       |       |          | Cpu (4)                     |',
				'====================================================================================================================================================================================='
			].join('\n')
		}
	];

	// -------------------------------------------------------------------------
	// 5. MYSQL (EXPLAIN FORMAT=JSON v1, v2 EXPLAIN ANALYZE, UNION/CTE/Window)
	// -------------------------------------------------------------------------
	EXAMPLES.mysql = [
		{
			id: 'my-small',
			badge: 'Small',
			badgeClass: 'bg-success',
			label: 'Simple Primary Key & Covering Index Lookup (Format 1 JSON)',
			description: 'Fast OLTP 2-table nested_loop join using const/eq_ref PK lookup and Covering Index ref lookup. Low cost, zero warnings.',
			sql: [
				'SELECT o.order_id, o.order_date, o.total_amount, c.customer_name',
				'FROM orders o',
				'JOIN customers c ON c.customer_id = o.customer_id',
				'WHERE o.order_id = 1048576;'
			].join('\n'),
			plan: JSON.stringify({
				query_block: {
					select_id: 1,
					cost_info: { query_cost: '2.10' },
					nested_loop: [
						{
							table: {
								table_name: 'o',
								access_type: 'const',
								possible_keys: ['PRIMARY', 'idx_orders_customer'],
								key: 'PRIMARY',
								used_key_parts: ['order_id'],
								key_length: '8',
								ref: ['const'],
								rows_examined_per_scan: 1,
								rows_produced_per_join: 1,
								filtered: '100.00',
								cost_info: {
									read_cost: '0.00',
									eval_cost: '0.10',
									prefix_cost: '0.00',
									data_read_per_join: '64'
								},
								used_columns: ['order_id', 'customer_id', 'order_date', 'total_amount']
							}
						},
						{
							table: {
								table_name: 'c',
								access_type: 'eq_ref',
								possible_keys: ['PRIMARY'],
								key: 'PRIMARY',
								used_key_parts: ['customer_id'],
								key_length: '8',
								ref: ['const'],
								rows_examined_per_scan: 1,
								rows_produced_per_join: 1,
								filtered: '100.00',
								using_index: true,
								cost_info: {
									read_cost: '1.00',
									eval_cost: '0.10',
									prefix_cost: '2.10',
									data_read_per_join: '48'
								},
								used_columns: ['customer_id', 'customer_name']
							}
						}
					]
				}
			}, null, 2)
		},
		{
			id: 'my-medium',
			badge: 'Medium',
			badgeClass: 'bg-primary',
			label: 'Full Scan + Filesort + Temp Table + Dependent Subquery (Format 1 JSON)',
			description: '3-table join with Full Table Scan (ALL), Hash Join buffer (no join index), Using temporary table, Using filesort, low 5% filter selectivity, and correlated dependent subquery.',
			sql: [
				'SELECT c.region, COUNT(*) AS order_cnt, SUM(o.total_amount) AS revenue',
				'FROM orders o',
				'JOIN customers c ON c.customer_id = o.customer_id',
				'JOIN order_lines ol ON ol.order_id = o.order_id',
				'WHERE o.status = \'SHIPPED\'',
				'  AND o.total_amount > 250',
				'  AND EXISTS (SELECT 1 FROM payments p WHERE p.order_id = o.order_id AND p.paid = 1)',
				'GROUP BY c.region',
				'ORDER BY revenue DESC;'
			].join('\n'),
			plan: JSON.stringify({
				query_block: {
					select_id: 1,
					cost_info: { query_cost: '48250.80' },
					ordering_operation: {
						using_filesort: true,
						cost_info: { sort_cost: '6420.00' },
						grouping_operation: {
							using_temporary_table: true,
							using_filesort: false,
							nested_loop: [
								{
									table: {
										table_name: 'o',
										access_type: 'ALL',
										possible_keys: ['idx_orders_status', 'idx_orders_date'],
										rows_examined_per_scan: 285000,
										rows_produced_per_join: 14250,
										filtered: '5.00',
										cost_info: {
											read_cost: '21400.00',
											eval_cost: '2850.00',
											prefix_cost: '24250.00',
											data_read_per_join: '1M'
										},
										attached_condition: '((`sales`.`o`.`status` = \'SHIPPED\') and (`sales`.`o`.`total_amount` > 250))',
										attached_subqueries: [
											{
												dependent: true,
												cacheable: false,
												query_block: {
													select_id: 2,
													cost_info: { query_cost: '1.20' },
													table: {
														table_name: 'p',
														access_type: 'ref',
														possible_keys: ['idx_payments_order'],
														key: 'idx_payments_order',
														used_key_parts: ['order_id'],
														ref: ['sales.o.order_id'],
														rows_examined_per_scan: 2,
														rows_produced_per_join: 1,
														filtered: '50.00',
														cost_info: { read_cost: '1.00', eval_cost: '0.20', prefix_cost: '1.20' },
														attached_condition: '(`sales`.`p`.`paid` = 1)'
													}
												}
											}
										]
									}
								},
								{
									table: {
										table_name: 'c',
										access_type: 'ALL',
										rows_examined_per_scan: 85000,
										rows_produced_per_join: 14250,
										filtered: '10.00',
										using_join_buffer: 'hash join',
										cost_info: {
											read_cost: '6800.00',
											eval_cost: '2400.00',
											prefix_cost: '33450.00',
											data_read_per_join: '2M'
										},
										attached_condition: '(`sales`.`c`.`customer_id` = `sales`.`o`.`customer_id`)'
									}
								},
								{
									table: {
										table_name: 'ol',
										access_type: 'ref',
										possible_keys: ['idx_order_lines_order'],
										key: 'idx_order_lines_order',
										used_key_parts: ['order_id'],
										ref: ['sales.o.order_id'],
										rows_examined_per_scan: 4,
										rows_produced_per_join: 57000,
										filtered: '100.00',
										index_condition: '(`sales`.`ol`.`order_id` = `sales`.`o`.`order_id`)',
										cost_info: {
											read_cost: '6200.00',
											eval_cost: '2180.80',
											prefix_cost: '41830.80',
											data_read_per_join: '4M'
										}
									}
								}
							]
						}
					}
				}
			}, null, 2)
		},
		{
			id: 'my-complex-v2',
			badge: 'Complex v2',
			badgeClass: 'bg-warning text-dark',
			label: 'EXPLAIN ANALYZE Format 2 (MySQL 8.3+): Hash Join, Temp Aggregate & 150x Skew',
			description: 'MySQL 8.3+ iterator tree with actual_rows/actual_last_row_ms timings, 150x row misestimate, Slow hotspot, Temp Table Aggregate, Sort filesort, and Hash Join.',
			sql: '',
			plan: JSON.stringify({
				query: '/* select#1 */ select `c`.`region` AS `region`, `p`.`category` AS `category`, count(0) AS `line_cnt`, sum(`ol`.`net_amount`) AS `revenue` from `sales`.`order_lines` `ol` join `sales`.`orders` `o` on((`o`.`order_id` = `ol`.`order_id`)) join `sales`.`customers` `c` on((`c`.`customer_id` = `o`.`customer_id`)) join `sales`.`products` `p` on((`p`.`product_id` = `ol`.`product_id`)) where (`o`.`order_date` >= DATE\'2025-01-01\') group by `c`.`region`, `p`.`category` order by `revenue` desc limit 100',
				query_type: 'select',
				json_schema_version: '2.0',
				query_plan: {
					operation: 'Limit: 100 row(s)',
					access_type: 'limit',
					estimated_rows: 100,
					estimated_total_cost: 92450.5,
					actual_rows: 100,
					actual_loops: 1,
					actual_first_row_ms: 1482.6,
					actual_last_row_ms: 1483.1,
					inputs: [
						{
							operation: 'Sort: revenue DESC, limit input to 100 row(s) per chunk',
							access_type: 'sort',
							sort_fields: ['revenue DESC'],
							estimated_rows: 1200,
							estimated_total_cost: 92450.5,
							actual_rows: 100,
							actual_loops: 1,
							actual_first_row_ms: 1482.5,
							actual_last_row_ms: 1482.9,
							inputs: [
								{
									operation: 'Table scan on <temporary>',
									access_type: 'table',
									table_name: '<temporary>',
									estimated_rows: 1200,
									estimated_total_cost: 89200.0,
									actual_rows: 1840,
									actual_loops: 1,
									actual_first_row_ms: 1465.2,
									actual_last_row_ms: 1468.4,
									inputs: [
										{
											operation: 'Aggregate using temporary table',
											access_type: 'temp_table_aggregate',
											estimated_rows: 1200,
											estimated_total_cost: 88900.0,
											actual_rows: 1840,
											actual_loops: 1,
											actual_first_row_ms: 1464.8,
											actual_last_row_ms: 1467.9,
											inputs: [
												{
													operation: 'Nested loop inner join',
													access_type: 'join',
													join_type: 'inner join',
													join_algorithm: 'nested_loop',
													estimated_rows: 4800,
													estimated_total_cost: 76200.0,
													actual_rows: 420000,
													actual_loops: 1,
													actual_first_row_ms: 148.2,
													actual_last_row_ms: 1285.4,
													inputs: [
														{
															operation: 'Inner hash join (o.order_id = ol.order_id)',
															access_type: 'join',
															join_type: 'inner join',
															join_algorithm: 'hash',
															hash_condition: ['(o.order_id = ol.order_id)'],
															estimated_rows: 4800,
															estimated_total_cost: 68400.0,
															actual_rows: 420000,
															actual_loops: 1,
															actual_first_row_ms: 146.5,
															actual_last_row_ms: 980.2,
															inputs: [
																{
																	operation: 'Table scan on ol',
																	access_type: 'table',
																	schema_name: 'sales',
																	table_name: 'order_lines',
																	alias: 'ol',
																	estimated_rows: 1850000,
																	estimated_total_cost: 42100.0,
																	actual_rows: 1850000,
																	actual_loops: 1,
																	actual_first_row_ms: 0.42,
																	actual_last_row_ms: 485.6
																},
																{
																	operation: 'Hash',
																	access_type: 'hash',
																	estimated_rows: 2200,
																	estimated_total_cost: 18200.0,
																	actual_rows: 340000,
																	actual_loops: 1,
																	actual_first_row_ms: 145.8,
																	actual_last_row_ms: 145.8,
																	inputs: [
																		{
																			operation: 'Filter: (o.order_date >= DATE\'2025-01-01\')',
																			access_type: 'filter',
																			condition: '(o.order_date >= DATE\'2025-01-01\')',
																			estimated_rows: 2200,
																			estimated_total_cost: 18200.0,
																			actual_rows: 340000,
																			actual_loops: 1,
																			actual_first_row_ms: 0.35,
																			actual_last_row_ms: 112.4,
																			inputs: [
																				{
																					operation: 'Table scan on o',
																					access_type: 'table',
																					schema_name: 'sales',
																					table_name: 'orders',
																					alias: 'o',
																					estimated_rows: 620000,
																					estimated_total_cost: 18200.0,
																					actual_rows: 620000,
																					actual_loops: 1,
																					actual_first_row_ms: 0.28,
																					actual_last_row_ms: 88.2
																				}
																			]
																		}
																	]
																}
															]
														},
														{
															operation: 'Single-row index lookup on p using PRIMARY (product_id = ol.product_id)',
															access_type: 'index',
															index_access_type: 'index_lookup',
															schema_name: 'sales',
															table_name: 'products',
															alias: 'p',
															index_name: 'PRIMARY',
															lookup_condition: 'product_id = ol.product_id',
															estimated_rows: 1,
															estimated_total_cost: 0.35,
															actual_rows: 1,
															actual_loops: 420000,
															actual_first_row_ms: 0.0005,
															actual_last_row_ms: 0.0006
														}
													]
												}
											]
										}
									]
								}
							]
						}
					]
				}
			}, null, 2)
		},
		{
			id: 'my-union-window',
			badge: 'UNION + CTE',
			badgeClass: 'bg-danger',
			label: 'UNION + Materialized Derived Table + Windowing (Format 1 JSON)',
			description: 'Multi-branch UNION with materialized CTE/derived table, Window function with filesort, full index scan, and index_merge.',
			sql: [
				'WITH combined_orders AS (',
				'  SELECT customer_id, order_date, total_amount FROM orders_2025 WHERE status = \'CLOSED\'',
				'  UNION',
				'  SELECT customer_id, order_date, total_amount FROM orders_2026 WHERE status = \'CLOSED\'',
				')',
				'SELECT c.region, co.customer_id, co.total_amount,',
				'       RANK() OVER (PARTITION BY c.region ORDER BY co.total_amount DESC) AS rnk',
				'FROM combined_orders co',
				'JOIN customers c ON c.customer_id = co.customer_id;'
			].join('\n'),
			plan: JSON.stringify({
				query_block: {
					select_id: 1,
					cost_info: { query_cost: '28450.25' },
					windowing: {
						windows: [
							{
								name: '<unnamed window>',
								using_filesort: true,
								filesort_key: ['c.region', 'co.total_amount desc'],
								functions: ['rank']
							}
						],
						cost_info: { sort_cost: '4200.00' },
						nested_loop: [
							{
								table: {
									table_name: 'co',
									access_type: 'ALL',
									rows_examined_per_scan: 48500,
									rows_produced_per_join: 48500,
									filtered: '100.00',
									cost_info: { read_cost: '12400.00', eval_cost: '4850.00', prefix_cost: '17250.00' },
									materialized_from_subquery: {
										using_temporary_table: true,
										dependent: false,
										cacheable: true,
										query_block: {
											union_result: {
												using_temporary_table: true,
												table_name: '<union2,3>',
												query_specifications: [
													{
														dependent: false,
														cacheable: true,
														query_block: {
															select_id: 2,
															cost_info: { query_cost: '6420.00' },
															table: {
																table_name: 'orders_2025',
																access_type: 'index',
																possible_keys: ['idx_o25_status_amt'],
																key: 'idx_o25_status_amt',
																using_index: true,
																rows_examined_per_scan: 32000,
																rows_produced_per_join: 24000,
																filtered: '75.00',
																cost_info: { read_cost: '4820.00', eval_cost: '1600.00', prefix_cost: '6420.00' },
																attached_condition: '(`sales`.`orders_2025`.`status` = \'CLOSED\')'
															}
														}
													},
													{
														dependent: false,
														cacheable: true,
														query_block: {
															select_id: 3,
															cost_info: { query_cost: '4980.00' },
															table: {
																table_name: 'orders_2026',
																access_type: 'range',
																possible_keys: ['idx_o26_status_date'],
																key: 'idx_o26_status_date',
																used_key_parts: ['status'],
																rows_examined_per_scan: 24500,
																rows_produced_per_join: 24500,
																filtered: '100.00',
																cost_info: { read_cost: '3780.00', eval_cost: '1200.00', prefix_cost: '4980.00' },
																index_condition: '(`sales`.`orders_2026`.`status` = \'CLOSED\')'
															}
														}
													}
												]
											}
										}
									}
								}
							},
							{
								table: {
									table_name: 'c',
									access_type: 'eq_ref',
									possible_keys: ['PRIMARY'],
									key: 'PRIMARY',
									used_key_parts: ['customer_id'],
									ref: ['co.customer_id'],
									rows_examined_per_scan: 1,
									rows_produced_per_join: 48500,
									filtered: '100.00',
									cost_info: { read_cost: '5200.00', eval_cost: '1800.25', prefix_cost: '24250.25' }
								}
							}
						]
					}
				}
			}, null, 2)
		}
	];

	// -------------------------------------------------------------------------
	// 6. DB2 (LUW) (db2-explain-tables-1 JSON + db2exfmt text + Section Actuals)
	// -------------------------------------------------------------------------
	EXAMPLES.db2 = [
		{
			id: 'db2-small-json',
			badge: 'Small JSON',
			badgeClass: 'bg-success',
			label: 'Simple Index Lookup + Fetch (Db2Tune JSON)',
			description: 'Clean OLTP lookup in Db2Tune db2-explain-tables-1 JSON format: RETURN -> FETCH -> IXSCAN with START/STOP predicates and fresh statistics.',
			sql: '',
			plan: JSON.stringify({
				planFormat: 'db2-explain-tables-1',
				source: 'EXPLAIN_FROM_SECTION',
				explainTime: '2026-12-02 14:30:22.123456',
				db2Version: 'SQL11059',
				queryOpt: 5,
				isolation: 'CS',
				statementText: 'SELECT o.ORDER_ID, o.ORDER_DATE, o.TOTAL_AMOUNT\nFROM DBXAPP.ORDERS o\nWHERE o.ORDER_ID = ?',
				statementType: 'S',
				totalCost: 6.84,
				operators: [
					{
						id: 1, type: 'RETURN',
						totalCost: 6.84, ioCost: 1.0, cpuCost: 24500, firstRowCost: 6.84, buffers: 4,
						args: [], predicates: []
					},
					{
						id: 2, type: 'FETCH',
						totalCost: 6.84, ioCost: 1.0, cpuCost: 24100, firstRowCost: 6.84, buffers: 4,
						args: [{ type: 'PREFETCH', value: 'NONE' }, { type: 'ROWLOCK', value: 'SHARE' }],
						predicates: []
					},
					{
						id: 3, type: 'IXSCAN',
						totalCost: 3.42, ioCost: 0.5, cpuCost: 12400, firstRowCost: 3.42, buffers: 3,
						args: [{ type: 'SCANDIR', value: 'FORWARD' }, { type: 'MAXPAGES', value: '1' }],
						predicates: [
							{ id: 1, howApplied: 'START', whenEvaluated: 'EVAL', filterFactor: 0.000001, text: '(Q1.ORDER_ID = ?)' },
							{ id: 2, howApplied: 'STOP',  whenEvaluated: 'EVAL', filterFactor: 0.000001, text: '(Q1.ORDER_ID = ?)' }
						]
					}
				],
				streams: [
					{ id: 1, sourceType: 'O', sourceId: 2, targetType: 'O', targetId: 1, objectSchema: null, objectName: null, rows: 1, columnCount: 3, columns: '+Q1.ORDER_ID+Q1.ORDER_DATE+Q1.TOTAL_AMOUNT' },
					{ id: 2, sourceType: 'O', sourceId: 3, targetType: 'O', targetId: 2, objectSchema: null, objectName: null, rows: 1, columnCount: 1, columns: '+Q1.$RID$' },
					{ id: 3, sourceType: 'D', sourceId: -1, targetType: 'O', targetId: 2, objectSchema: 'DBXAPP', objectName: 'ORDERS', rows: 2450000, columnCount: 3, columns: '+Q1.ORDER_ID+Q1.ORDER_DATE+Q1.TOTAL_AMOUNT' },
					{ id: 4, sourceType: 'D', sourceId: -1, targetType: 'O', targetId: 3, objectSchema: 'DBXAPP', objectName: 'PK_ORDERS', rows: 2450000, columnCount: 1, columns: '+Q1.ORDER_ID' }
				],
				objects: [
					{ schema: 'DBXAPP', name: 'ORDERS', type: 'TA', rows: 2450000, pages: 48200, statsTime: '2026-12-01 03:00:00.000000', nleaf: -1, nlevels: -1, fullKeyCard: -1, tablespace: 'USERSPACE1' },
					{ schema: 'DBXAPP', name: 'PK_ORDERS', type: 'IX', rows: 2450000, pages: -1, statsTime: '2026-12-01 03:00:00.000000', nleaf: 6820, nlevels: 4, fullKeyCard: 2450000, tablespace: 'USERSPACE1' }
				]
			}, null, 2)
		},
		{
			id: 'db2-exfmt-medium',
			badge: 'db2exfmt',
			badgeClass: 'bg-info text-dark',
			label: 'db2exfmt Text: NLJOIN Inner TBSCAN, Missing Stats & EXP0256I Index Advice',
			description: 'Full db2exfmt text with HSJOIN, NLJOIN repeating inner TBSCAN, unanalyzed table (no statistics), Sort, Plan Details predicates, and Db2 Extended Diagnostic Index Advice.',
			sql: '',
			plan: [
				'DB2 Universal Database Version 11.5, 5622-044 (c) Copyright IBM Corp. 1991, 2024',
				'DB2_VERSION: SQL11059',
				'EXPLAIN_TIME: 2026-12-02-14.45.10.000000',
				'Explain level: Explain from section',
				'Optimization Level: 5',
				'Isolation Level: Cursor Stability',
				'Query Degree: 1',
				'',
				'Original Statement:',
				'------------------',
				'SELECT o.ORDER_ID, c.REGION, ol.NET_AMOUNT',
				'FROM DBXAPP.ORDERS o',
				'JOIN DBXAPP.ORDER_LINES ol ON ol.ORDER_ID = o.ORDER_ID',
				'JOIN DBXAPP.CUSTOMERS c ON c.CUSTOMER_ID = o.CUSTOMER_ID',
				'WHERE o.ORDER_DATE >= \'2026-01-01\'',
				'ORDER BY ol.NET_AMOUNT DESC',
				'',
				'Access Plan:',
				'-----------',
				'	Total Cost: 		48250',
				'	Query Degree:		1',
				'',
				'                           18500',
				'                          RETURN',
				'                          (   1)',
				'                           48250',
				'                            3120',
				'                            |',
				'                           18500',
				'                           SORT',
				'                          (   2)',
				'                           48250',
				'                            3120',
				'                            |',
				'                           18500',
				'                          HSJOIN^',
				'                          (   3)',
				'                           46420',
				'                            2980',
				'              /-------------+-------------\u005c',
				'            18500                       92000',
				'            NLJOIN                      TBSCAN',
				'            (   4)                      (   7)',
				'            39800                        4120',
				'             2410                         420',
				'     /--------+--------\u005c                  |',
				'    3200              185000            92000',
				'   IXSCAN             TBSCAN        TABLE: DBXAPP',
				'   (   5)             (   6)          CUSTOMERS',
				'    1420              38100              Q3',
				'     110               2300',
				'     |                  |',
				'  2450000             185000',
				'INDEX: DBXAPP     TABLE: DBXAPP',
				' IX_ORDERS_DT      ORDER_LINES',
				'     Q1                 Q2',
				'',
				'Extended Diagnostic Information:',
				'--------------------------------',
				'Diagnostic Identifier: EXP0256I',
				'Diagnostic Details: Create index DBXAPP.IX_ORDER_LINES_ORDID on DBXAPP.ORDER_LINES(ORDER_ID) INCLUDE (NET_AMOUNT) to avoid repeated full table scan inside NLJOIN (4).',
				'',
				'Diagnostic Identifier: EXP0021W',
				'Diagnostic Details: Table DBXAPP.ORDER_LINES has never had RUNSTATS executed; optimizer used default table cardinality.',
				'',
				'Plan Details:',
				'-------------',
				'',
				'	2) SORT  : (Sort)',
				'		Cumulative Total Cost: 		48250',
				'		Cumulative CPU Cost: 		184000000',
				'		Cumulative I/O Cost: 		3120',
				'		Cumulative First Row Cost: 	48250',
				'		Estimated Bufferpool Buffers: 	4800',
				'',
				'		Arguments:',
				'		---------',
				'		SORTKEY : (Sort Key column)',
				'			1: Q2.NET_AMOUNT(D)',
				'		TEMPSIZE: (Temporary Table Page Size)',
				'			32768',
				'		SPILLED : (Sort Spilled)',
				'			TRUE',
				'',
				'	3) HSJOIN: (Hash Join)',
				'		Cumulative Total Cost: 		46420',
				'		Cumulative CPU Cost: 		142000000',
				'		Cumulative I/O Cost: 		2980',
				'		Cumulative First Row Cost: 	42100',
				'		Estimated Bufferpool Buffers: 	4200',
				'',
				'		Predicates:',
				'		----------',
				'		3) Join Predicate,',
				'			Filter Factor: 0.00012',
				'',
				'			Predicate Text:',
				'			--------------',
				'			(Q3.CUSTOMER_ID = Q1.CUSTOMER_ID)',
				'',
				'	4) NLJOIN: (Nested Loop Join)',
				'		Cumulative Total Cost: 		39800',
				'		Cumulative CPU Cost: 		118000000',
				'		Cumulative I/O Cost: 		2410',
				'',
				'	5) IXSCAN: (Index Scan)',
				'		Cumulative Total Cost: 		1420',
				'		Cumulative CPU Cost: 		8200000',
				'		Cumulative I/O Cost: 		110',
				'',
				'		Arguments:',
				'		---------',
				'		SCANDIR : (Scan Direction)',
				'			FORWARD',
				'',
				'		Predicates:',
				'		----------',
				'		1) Start Key Predicate,',
				'			Filter Factor: 0.025',
				'',
				'			Predicate Text:',
				'			--------------',
				'			(\'2026-01-01\' <= Q1.ORDER_DATE)',
				'',
				'	6) TBSCAN: (Table Scan)',
				'		Cumulative Total Cost: 		38100',
				'		Cumulative CPU Cost: 		98000000',
				'		Cumulative I/O Cost: 		2300',
				'',
				'		Arguments:',
				'		---------',
				'		JN INPUT: (Join input leg)',
				'			INNER',
				'		PREFETCH: (Type of Prefetch)',
				'			SEQUENTIAL',
				'',
				'		Predicates:',
				'		----------',
				'		4) Sargable Predicate,',
				'			Filter Factor: 0.005',
				'',
				'			Predicate Text:',
				'			--------------',
				'			(Q2.ORDER_ID = Q1.ORDER_ID)',
				'',
				'	7) TBSCAN: (Table Scan)',
				'		Cumulative Total Cost: 		4120',
				'		Cumulative CPU Cost: 		18500000',
				'		Cumulative I/O Cost: 		420',
				'',
				'Objects Used in Access Plan:',
				'---------------------------',
				'',
				'	Schema: DBXAPP',
				'	Name: 	IX_ORDERS_DT',
				'	Type: 	Index',
				'			Last statistics update: 	2026-12-01-03.00.00.000000',
				'			Tablespace name: 		USERSPACE1',
				'			Number of rows: 		2450000',
				'			Index leaf pages: 		6420',
				'			Index tree levels: 		4',
				'			Index full key cardinality: 	2450000',
				'			Base Table Schema: 		DBXAPP',
				'			Base Table Name: 		ORDERS',
				'			Columns in index: 		+ORDER_DATE+ORDER_ID+CUSTOMER_ID',
				'',
				'	Schema: DBXAPP',
				'	Name: 	ORDER_LINES',
				'	Type: 	Table',
				'			Tablespace name: 		USERSPACE1',
				'			Number of rows: 		185000',
				'			Number of buffer pool pages: 	4820',
				'',
				'	Schema: DBXAPP',
				'	Name: 	CUSTOMERS',
				'	Type: 	Table',
				'			Last statistics update: 	2026-12-01-03.00.00.000000',
				'			Tablespace name: 		USERSPACE1',
				'			Number of rows: 		92000',
				'			Number of buffer pool pages: 	1640'
			].join('\n')
		},
		{
			id: 'db2-exfmt-actuals',
			badge: 'Actuals',
			badgeClass: 'bg-warning text-dark',
			label: 'db2exfmt with Section Actuals (Rows Actual): 120x Skew, Shared TEMP & BLU Table',
			description: 'db2exfmt with Rows Actual showing 120x cardinality skew (Bad Estimate), shared TEMP reference box, CO-TABLE column-organized table, GRPBY + SORT, and Repeatable Read note.',
			sql: '',
			plan: [
				'DB2 Universal Database Version 11.5',
				'DB2_VERSION: SQL11059',
				'EXPLAIN_TIME: 2026-12-02-15.10.05.000000',
				'Explain level: Explain from activity',
				'Optimization Level: 5',
				'Isolation Level: Repeatable Read',
				'Query Degree: 4',
				'',
				'Original Statement:',
				'------------------',
				'WITH cust_totals AS (',
				'  SELECT CUSTOMER_ID, SUM(NET_AMOUNT) AS TOT_AMT',
				'  FROM ANALYTICS.FACT_SALES',
				'  WHERE FISCAL_YEAR = 2026',
				'  GROUP BY CUSTOMER_ID',
				')',
				'SELECT a.CUSTOMER_ID, a.TOT_AMT, b.TOT_AMT AS PEER_AMT',
				'FROM cust_totals a',
				'LEFT OUTER JOIN cust_totals b ON b.CUSTOMER_ID = a.CUSTOMER_ID',
				'ORDER BY a.TOT_AMT DESC',
				'',
				'Access Plan:',
				'-----------',
				'	Total Cost: 		124800',
				'	Query Degree:		4',
				'',
				'                      Rows',
				'                   Rows Actual',
				'                     RETURN',
				'                     (   1)',
				'                     124800',
				'                      6420',
				'                       |',
				'                      1200',
				'                     148500',
				'                      SORT',
				'                     (   2)',
				'                     124800',
				'                      6420',
				'                       |',
				'                      1200',
				'                     148500',
				'                    >HSJOIN',
				'                     (   3)',
				'                     112400',
				'                      5840',
				'           /-----------+-----------\u005c',
				'         1200                      1200',
				'        148500                    148500',
				'        TBSCAN                    TBSCAN',
				'        (   4)                    (   7)',
				'         84200                     4200',
				'          4120                      210',
				'          |                         |',
				'         1200                      1200',
				'        148500                    148500',
				'         TEMP                      TEMP',
				'        (   5)                    (   5)',
				'         81400                     81400',
				'          3980                      3980',
				'          |',
				'         1200',
				'        148500',
				'        GRPBY',
				'        (   6)',
				'         78200',
				'          3820',
				'          |',
				'        640000',
				'        4820000',
				'        TBSCAN',
				'        (   8)',
				'         62400',
				'          3120',
				'          |',
				'       18500000',
				'          NA',
				'  CO-TABLE: ANALYTICS',
				'      FACT_SALES',
				'          Q1',
				'',
				'Plan Details:',
				'-------------',
				'',
				'	2) SORT  : (Sort)',
				'		Cumulative Total Cost: 		124800',
				'		Cumulative CPU Cost: 		412000000',
				'		Cumulative I/O Cost: 		6420',
				'',
				'		Arguments:',
				'		---------',
				'		SORTKEY : (Sort Key column)',
				'			1: Q2.TOT_AMT(D)',
				'		SPILLED : (Sort Spilled)',
				'			TRUE',
				'',
				'	3) >HSJOIN: (Hash Join)',
				'		Cumulative Total Cost: 		112400',
				'		Cumulative CPU Cost: 		342000000',
				'		Cumulative I/O Cost: 		5840',
				'',
				'		Arguments:',
				'		---------',
				'		OUTERJN : (Outer Join type)',
				'			LEFT',
				'',
				'		Predicates:',
				'		----------',
				'		1) Join Predicate,',
				'			Filter Factor: 0.0008',
				'',
				'			Predicate Text:',
				'			--------------',
				'			(Q2.CUSTOMER_ID = Q3.CUSTOMER_ID)',
				'',
				'	8) TBSCAN: (Table Scan)',
				'		Cumulative Total Cost: 		62400',
				'		Cumulative CPU Cost: 		210000000',
				'		Cumulative I/O Cost: 		3120',
				'',
				'		Predicates:',
				'		----------',
				'		2) Sargable Predicate,',
				'			Filter Factor: 0.035',
				'',
				'			Predicate Text:',
				'			--------------',
				'			(Q1.FISCAL_YEAR = 2026)',
				'',
				'Objects Used in Access Plan:',
				'---------------------------',
				'',
				'	Schema: ANALYTICS',
				'	Name: 	FACT_SALES',
				'	Type: 	Table',
				'			Last statistics update: 	2026-11-30-04.00.00.000000',
				'			Tablespace name: 		COLSPACE1',
				'			Number of rows: 		18500000',
				'			Number of buffer pool pages: 	142000'
			].join('\n')
		},
		{
			id: 'db2-complex-json',
			badge: 'Complex JSON',
			badgeClass: 'bg-danger',
			label: 'Complex Multi-Branch UNION + Shared TEMP + Full IXSCAN + Missing Stats (JSON)',
			description: 'Large Db2Tune db2-explain-tables-1 JSON plan combining UNION, HSJOIN with shared TEMP reference, full IXSCAN (>=10K rows), NLJOIN inner TBSCAN on unanalyzed table, and RR isolation.',
			sql: '',
			plan: JSON.stringify({
				planFormat: 'db2-explain-tables-1',
				source: 'EXPLAIN_FROM_SECTION',
				executableId: '0100000000000000000000000000000000000000020020261202153012999888',
				explainTime: '2026-12-02 15:30:12.999888',
				db2Version: 'SQL11059',
				queryOpt: 5,
				isolation: 'RR',
				statementText: 'SELECT r.REGION, SUM(r.AMT) AS TOTAL_AMT\nFROM (\n  SELECT c.REGION, o.TOTAL_AMOUNT AS AMT FROM DBXAPP.ORDERS o JOIN DBXAPP.CUSTOMERS c ON c.CUSTOMER_ID = o.CUSTOMER_ID\n  UNION ALL\n  SELECT c.REGION, a.ADJ_AMOUNT AS AMT FROM DBXAPP.ADJUSTMENTS a JOIN DBXAPP.CUSTOMERS c ON c.CUSTOMER_ID = a.CUSTOMER_ID\n) r\nGROUP BY r.REGION\nORDER BY TOTAL_AMT DESC',
				statementType: 'S',
				totalCost: 94620.5,
				operators: [
					{ id: 1, type: 'RETURN', totalCost: 94620.5, ioCost: 5820, cpuCost: 412000000, firstRowCost: 94620.5, buffers: 6200, args: [], predicates: [] },
					{ id: 2, type: 'SORT', totalCost: 94620.5, ioCost: 5820, cpuCost: 410000000, firstRowCost: 94620.5, buffers: 6200,
						args: [{ type: 'SORTKEY', value: 'TOTAL_AMT DESC' }, { type: 'SPILLED', value: 'TRUE' }, { type: 'TEMPSIZE', value: '32768' }], predicates: [] },
					{ id: 3, type: 'GRPBY', totalCost: 82400.0, ioCost: 5120, cpuCost: 360000000, firstRowCost: 82400.0, buffers: 5400,
						args: [{ type: 'GROUPBYC', value: 'REGION' }], predicates: [] },
					{ id: 4, type: 'UNION', totalCost: 78200.0, ioCost: 4980, cpuCost: 328000000, firstRowCost: 1200.0, buffers: 5100, args: [], predicates: [] },
					{ id: 5, type: 'HSJOIN', totalCost: 44800.0, ioCost: 2840, cpuCost: 192000000, firstRowCost: 18400.0, buffers: 3100,
						args: [{ type: 'BITFLTR', value: 'TRUE' }, { type: 'HASHCODE', value: '24 BIT' }],
						predicates: [{ id: 1, howApplied: 'JOIN', whenEvaluated: 'EVAL', filterFactor: 0.0001, text: '(Q1.CUSTOMER_ID = Q2.CUSTOMER_ID)' }] },
					{ id: 6, type: 'FETCH', totalCost: 28400.0, ioCost: 1920, cpuCost: 112000000, firstRowCost: 14.2, buffers: 2100,
						args: [{ type: 'PREFETCH', value: 'LIST' }], predicates: [] },
					{ id: 7, type: 'IXSCAN', totalCost: 9400.0, ioCost: 620, cpuCost: 42000000, firstRowCost: 1.5, buffers: 840,
						args: [{ type: 'SCANDIR', value: 'FORWARD' }],
						predicates: [{ id: 2, howApplied: 'SARG', whenEvaluated: 'EVAL', filterFactor: 0.35, text: '(Q1.STATUS = \'SHIPPED\')' }] },
					{ id: 8, type: 'TEMP', totalCost: 6200.0, ioCost: 410, cpuCost: 24000000, firstRowCost: 6200.0, buffers: 580,
						args: [{ type: 'TEMPSIZE', value: '16384' }], predicates: [] },
					{ id: 9, type: 'TBSCAN', totalCost: 4800.0, ioCost: 340, cpuCost: 19000000, firstRowCost: 1.2, buffers: 460,
						args: [{ type: 'PREFETCH', value: 'SEQUENTIAL' }], predicates: [] },
					{ id: 10, type: 'NLJOIN', totalCost: 33400.0, ioCost: 2140, cpuCost: 136000000, firstRowCost: 24.0, buffers: 2000,
						args: [{ type: 'EARLYOUT', value: 'NONE' }], predicates: [] },
					{ id: 11, type: 'TBSCAN', totalCost: 27200.0, ioCost: 1730, cpuCost: 112000000, firstRowCost: 22.0, buffers: 1420,
						args: [{ type: 'JN INPUT', value: 'INNER' }, { type: 'PREFETCH', value: 'SEQUENTIAL' }],
						predicates: [{ id: 3, howApplied: 'SARG', whenEvaluated: 'EVAL', filterFactor: 0.01, text: '(Q3.CUSTOMER_ID = Q2.CUSTOMER_ID)' }] }
				],
				streams: [
					{ id: 1,  sourceType: 'O', sourceId: 2,  targetType: 'O', targetId: 1,  rows: 48,      columnCount: 2, columns: '+REGION+TOTAL_AMT' },
					{ id: 2,  sourceType: 'O', sourceId: 3,  targetType: 'O', targetId: 2,  rows: 48,      columnCount: 2, columns: '+REGION+TOTAL_AMT' },
					{ id: 3,  sourceType: 'O', sourceId: 4,  targetType: 'O', targetId: 3,  rows: 312000,  columnCount: 2, columns: '+REGION+AMT' },
					{ id: 4,  sourceType: 'O', sourceId: 5,  targetType: 'O', targetId: 4,  rows: 248000,  columnCount: 2, columns: '+REGION+AMT' },
					{ id: 5,  sourceType: 'O', sourceId: 10, targetType: 'O', targetId: 4,  rows: 64000,   columnCount: 2, columns: '+REGION+AMT' },
					{ id: 6,  sourceType: 'O', sourceId: 6,  targetType: 'O', targetId: 5,  rows: 248000,  columnCount: 2, columns: '+Q1.CUSTOMER_ID+Q1.TOTAL_AMOUNT' },
					{ id: 7,  sourceType: 'O', sourceId: 8,  targetType: 'O', targetId: 5,  rows: 92000,   columnCount: 2, columns: '+Q2.CUSTOMER_ID+Q2.REGION' },
					{ id: 8,  sourceType: 'O', sourceId: 7,  targetType: 'O', targetId: 6,  rows: 248000,  columnCount: 1, columns: '+Q1.$RID$' },
					{ id: 9,  sourceType: 'D', sourceId: -1, targetType: 'O', targetId: 6,  objectSchema: 'DBXAPP', objectName: 'ORDERS',       rows: 2450000, columnCount: 3, columns: '+Q1.CUSTOMER_ID+Q1.TOTAL_AMOUNT+Q1.STATUS' },
					{ id: 10, sourceType: 'D', sourceId: -1, targetType: 'O', targetId: 7,  objectSchema: 'DBXAPP', objectName: 'IX_ORDERS_ST', rows: 2450000, columnCount: 1, columns: '+Q1.STATUS' },
					{ id: 11, sourceType: 'O', sourceId: 9,  targetType: 'O', targetId: 8,  rows: 92000,   columnCount: 2, columns: '+Q2.CUSTOMER_ID+Q2.REGION' },
					{ id: 12, sourceType: 'D', sourceId: -1, targetType: 'O', targetId: 9,  objectSchema: 'DBXAPP', objectName: 'CUSTOMERS',    rows: 92000,   columnCount: 2, columns: '+Q2.CUSTOMER_ID+Q2.REGION' },
					{ id: 13, sourceType: 'O', sourceId: 8,  targetType: 'O', targetId: 10, rows: 92000,   columnCount: 2, columns: '+Q2.CUSTOMER_ID+Q2.REGION' },
					{ id: 14, sourceType: 'O', sourceId: 11, targetType: 'O', targetId: 10, rows: 64000,   columnCount: 2, columns: '+Q3.CUSTOMER_ID+Q3.ADJ_AMOUNT' },
					{ id: 15, sourceType: 'D', sourceId: -1, targetType: 'O', targetId: 11, objectSchema: 'DBXAPP', objectName: 'ADJUSTMENTS',  rows: 64000,   columnCount: 2, columns: '+Q3.CUSTOMER_ID+Q3.ADJ_AMOUNT' }
				],
				objects: [
					{ schema: 'DBXAPP', name: 'ORDERS',       type: 'TA', rows: 2450000, pages: 48200, statsTime: '2026-12-01 03:00:00.000000', nleaf: -1,   nlevels: -1, fullKeyCard: -1,      tablespace: 'USERSPACE1' },
					{ schema: 'DBXAPP', name: 'IX_ORDERS_ST', type: 'IX', rows: 2450000, pages: -1,    statsTime: '2026-12-01 03:00:00.000000', nleaf: 4210, nlevels: 3,  fullKeyCard: 6,       tablespace: 'USERSPACE1' },
					{ schema: 'DBXAPP', name: 'CUSTOMERS',    type: 'TA', rows: 92000,   pages: 1640,  statsTime: '2026-12-01 03:00:00.000000', nleaf: -1,   nlevels: -1, fullKeyCard: -1,      tablespace: 'USERSPACE1' },
					{ schema: 'DBXAPP', name: 'ADJUSTMENTS',  type: 'TA', rows: 64000,   pages: 1420,  statsTime: null,                         nleaf: -1,   nlevels: -1, fullKeyCard: -1,      tablespace: 'USERSPACE1' }
				]
			}, null, 2)
		}
	];

	function getList(vendor) {
		var key = String(vendor || '').toLowerCase();
		return EXAMPLES[key] ? EXAMPLES[key].slice() : [];
	}

	return {
		getList:       getList,
		mountDropdown: mountDropdown,
		initPageState: initPageState
	};
})();

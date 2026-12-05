/**
 * dbxDeadlockExamples.js - Example deadlock reports for the six DbxCentral Deadlock Viewer pages
 * (Tools -> Deadlock):  /deadlock/sqlserver, /deadlock/ase, /deadlock/postgres, /deadlock/oracle, /deadlock/mysql, /deadlock/db2
 *
 * A "Load Example Deadlock" drop-down (small to complex) that fills the paste area and shows the deadlock,
 * to showcase the viewer without a real deadlock at hand. Every example is parsed by the vendor's parser
 * (CmDeadlocks / AseDeadlock / PostgresDeadlock / OracleDeadlock / MySqlDeadlock / Db2Deadlock).
 *
 * Provides:
 *   - DbxDeadlockExamples.getList(vendor)
 *   - DbxDeadlockExamples.mountDropdown(vendor, mountElOrId, onSelect)   onSelect(example): example.text is the report
 */
window.DbxDeadlockExamples = (function () {
	'use strict';

	function escHtml(s) {
		return String(s == null ? '' : s)
			.replace(/&/g, '&amp;')
			.replace(/</g, '&lt;')
			.replace(/>/g, '&gt;')
			.replace(/"/g, '&quot;')
			.replace(/'/g, '&#39;');
	}

	/**
	 * Renders a Bootstrap 5 drop-down button with the example deadlocks of a vendor into mountElOrId.
	 */
	function mountDropdown(vendor, mountElOrId, onSelect) {
		var mount = typeof mountElOrId === 'string' ? document.getElementById(mountElOrId) : mountElOrId;
		if (!mount) return;
		var list = getList(vendor);
		if (!list.length) return;

		var btnId = 'dbx-dl-examples-btn-' + vendor;
		var html = ''
			+ '<div class="dropdown d-inline-block ms-2">'
			+ '  <button type="button" class="btn btn-outline-secondary btn-sm dropdown-toggle" id="' + btnId + '"'
			+ '          data-bs-toggle="dropdown" aria-expanded="false"'
			+ '          title="Load a sample deadlock report (small to complex) to showcase the viewer">'
			+ '    &#128203; Load Example Deadlock'
			+ '  </button>'
			+ '  <ul class="dropdown-menu shadow-sm" aria-labelledby="' + btnId + '" style="min-width:340px;max-width:460px;">'
			+ '    <li><h6 class="dropdown-header">Sample Deadlock Reports (Small &rarr; Complex)</h6></li>';

		list.forEach(function (ex, idx) {
			html += ''
				+ '    <li>'
				+ '      <a class="dropdown-item py-2" href="#" data-example-idx="' + idx + '" style="white-space:normal;">'
				+ '        <div class="d-flex align-items-center gap-2">'
				+ '          <span class="badge ' + escHtml(ex.badgeClass || 'bg-secondary') + '" style="min-width:64px;font-size:0.72em;">' + escHtml(ex.badge) + '</span>'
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

	//-------------------------------------------------------------------------
	// The examples, per vendor (Small -> Medium -> Large -> Complex / Multiple)
	//-------------------------------------------------------------------------
	var EXAMPLES = {};

	EXAMPLES.sqlserver = [
		{
			badge:       'Small',
			badgeClass:  'bg-success',
			label:       '2-way Stored Procedure Key Lock',
			description: 'Two procedures update customers and orders in opposite order: classic KEY lock cycle with full execution stack, input buffer and a 2.4 s wait.',
			text: [
				'<event name="xml_deadlock_report" package="sqlserver" timestamp="2026-11-15T20:51:23.000Z"><data name="xml_report"><value><deadlock>',
				' <victim-list>',
				'  <victimProcess id="processe0078f468"/>',
				' </victim-list>',
				' <process-list>',
				'  <process id="processe0078f468" taskpriority="0" logused="240" waitresource="KEY: 6:72057594045923328 (40fd182c0dd9)" waittime="2424" ownerId="6811" transactionname="user_transaction" lasttranstarted="2026-11-15T20:51:20.520" XDES="0xe15800470" lockMode="X" schedulerid="20" kpid="380" status="suspended" spid="79" sbid="0" ecid="0" priority="0" trancount="2" lastbatchstarted="2026-11-15T20:51:20.510" lastbatchcompleted="2026-11-15T20:51:20.510" lastattention="1900-01-01T00:00:00.510" clientapp="SQLCMD" hostname="1574bb333561" hostpid="413" loginname="sa" isolationlevel="read committed (2)" xactid="6811" currentdb="6" currentdbname="dlk" lockTimeout="4294967295" clientoption1="673185824" clientoption2="128056">',
				'   ',
				'   <executionStack>',
				'    <frame procname="dlk.dbo.p_customer_then_order" line="6" stmtstart="342" stmtend="458" sqlhandle="0x0300060027b3813a48a8570103b5000001000000000000000000000000000000000000000000000000000000">',
				'update dbo.orders    set amount  = amount-1  where id = @i    </frame>',
				'    <frame procname="adhoc" line="4" stmtstart="130" stmtend="212" sqlhandle="0x0200000027a8aa389319e4d6059ae5e6c13b07d041e01b790000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'set nocount on',
				'declare @i int = 0',
				'while @i &lt; 3 begin',
				'  begin try exec dlk.dbo.p_customer_then_order @id = 7 end try',
				'  begin catch if @@trancount &gt; 0 rollback end catch',
				'  set @i += 1',
				'end',
				'   </inputbuf>',
				'  </process>',
				'  <process id="processe00069848" taskpriority="0" logused="240" waitresource="KEY: 6:72057594045857792 (40fd182c0dd9)" waittime="2425" ownerId="6810" transactionname="user_transaction" lasttranstarted="2026-11-15T20:51:20.520" XDES="0xe1ad80470" lockMode="X" schedulerid="9" kpid="528" status="suspended" spid="80" sbid="0" ecid="0" priority="0" trancount="2" lastbatchstarted="2026-11-15T20:51:20.513" lastbatchcompleted="2026-11-15T20:51:20.510" lastattention="1900-01-01T00:00:00.510" clientapp="SQLCMD" hostname="1574bb333561" hostpid="412" loginname="sa" isolationlevel="read committed (2)" xactid="6810" currentdb="6" currentdbname="dlk" lockTimeout="4294967295" clientoption1="673185824" clientoption2="128056">',
				'   ',
				'   <executionStack>',
				'    <frame procname="dlk.dbo.p_order_then_customer" line="6" stmtstart="342" stmtend="458" sqlhandle="0x03000600ee8e8d3946a8570103b5000001000000000000000000000000000000000000000000000000000000">',
				'update dbo.customers set balance = balance+1 where id = @i    </frame>',
				'    <frame procname="adhoc" line="4" stmtstart="130" stmtend="212" sqlhandle="0x0200000068e0a8089ef3adeaae987f3e6dfbf9b9f4d39e0c0000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'set nocount on',
				'declare @i int = 0',
				'while @i &lt; 3 begin',
				'  begin try exec dlk.dbo.p_order_then_customer @id = 7 end try',
				'  begin catch if @@trancount &gt; 0 rollback end catch',
				'  set @i += 1',
				'end',
				'   </inputbuf>',
				'  </process>',
				' </process-list>',
				' <resource-list>',
				'  <keylock hobtid="72057594045923328" dbid="6" objectname="dlk.dbo.orders" indexname="PK__orders__3213E83F117CD434" id="locke058f3f80" mode="X" associatedObjectId="72057594045923328">',
				'   <owner-list>',
				'    <owner id="processe00069848" mode="X"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="processe0078f468" mode="X" requestType="wait"/>',
				'   </waiter-list>',
				'  </keylock>',
				'  <keylock hobtid="72057594045857792" dbid="6" objectname="dlk.dbo.customers" indexname="PK__customer__3213E83FDCFC5F72" id="locke05a54100" mode="X" associatedObjectId="72057594045857792">',
				'   <owner-list>',
				'    <owner id="processe0078f468" mode="X"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="processe00069848" mode="X" requestType="wait"/>',
				'   </waiter-list>',
				'  </keylock>',
				' </resource-list>',
				'</deadlock>',
				'</value></data></event>'
			].join('\n')
		},
		{
			badge:       'Medium',
			badgeClass:  'bg-info',
			label:       '3-way Ad-hoc Cycle (A -> B -> C -> A)',
			description: 'Three ad-hoc batches each hold one row and wait for the next table\'s row: a 3-session KEY lock ring. Press Play to step through it.',
			text: [
				'<event name="xml_deadlock_report" package="sqlserver" timestamp="2026-11-15T20:51:15.491Z"><data name="xml_report"><value><deadlock>',
				' <victim-list>',
				'  <victimProcess id="processe05fc0108"/>',
				' </victim-list>',
				' <process-list>',
				'  <process id="processe05fc0108" taskpriority="0" logused="240" waitresource="KEY: 6:72057594046119936 (8194443284a0)" waittime="306" ownerId="6567" transactionname="user_transaction" lasttranstarted="2026-11-15T20:51:13.180" XDES="0xe15800470" lockMode="X" schedulerid="20" kpid="1360" status="suspended" spid="95" sbid="0" ecid="0" priority="0" trancount="2" lastbatchstarted="2026-11-15T20:51:13.173" lastbatchcompleted="2026-11-15T20:51:13.173" lastattention="1900-01-01T00:00:00.173" clientapp="SQLCMD" hostname="1574bb333561" hostpid="387" loginname="sa" isolationlevel="read committed (2)" xactid="6567" currentdb="1" currentdbname="master" lockTimeout="4294967295" clientoption1="673185824" clientoption2="128056">',
				'   ',
				'   <executionStack>',
				'    <frame procname="adhoc" line="6" stmtstart="38" stmtend="146" sqlhandle="0x020000009fbd610ebbe949531164a2b6f20e82951c87e6690000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'    <frame procname="adhoc" line="6" stmtstart="212" stmtend="286" sqlhandle="0x02000000c8e79a3775e1446ec2117f867e8672461c4278e90000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'set nocount on',
				'begin try',
				'begin tran',
				'  update dlk.dbo.tb set v=v+1 where id=1',
				'  waitfor delay &apos;00:00:02&apos;',
				'  update dlk.dbo.tc set v=v+1 where id=1',
				'commit',
				'end try begin catch if @@trancount&gt;0 rollback; print error_number() end catch',
				'   </inputbuf>',
				'  </process>',
				'  <process id="processe0005f088" taskpriority="0" logused="240" waitresource="KEY: 6:72057594045988864 (8194443284a0)" waittime="304" ownerId="6569" transactionname="user_transaction" lasttranstarted="2026-11-15T20:51:13.180" XDES="0xe19c8c470" lockMode="X" schedulerid="4" kpid="1016" status="suspended" spid="96" sbid="0" ecid="0" priority="0" trancount="2" lastbatchstarted="2026-11-15T20:51:13.177" lastbatchcompleted="2026-11-15T20:51:13.173" lastattention="1900-01-01T00:00:00.173" clientapp="SQLCMD" hostname="1574bb333561" hostpid="388" loginname="sa" isolationlevel="read committed (2)" xactid="6569" currentdb="1" currentdbname="master" lockTimeout="4294967295" clientoption1="673185824" clientoption2="128056">',
				'   ',
				'   <executionStack>',
				'    <frame procname="adhoc" line="6" stmtstart="38" stmtend="146" sqlhandle="0x020000006103b93083d948cbfca205f0427df68a682c7f110000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'    <frame procname="adhoc" line="6" stmtstart="212" stmtend="286" sqlhandle="0x02000000c8f98406b8c6e4f28e6590d852f300744b4e402d0000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'set nocount on',
				'begin try',
				'begin tran',
				'  update dlk.dbo.tc set v=v+1 where id=1',
				'  waitfor delay &apos;00:00:02&apos;',
				'  update dlk.dbo.ta set v=v+1 where id=1',
				'commit',
				'end try begin catch if @@trancount&gt;0 rollback; print error_number() end catch',
				'   </inputbuf>',
				'  </process>',
				'  <process id="processe0005f468" taskpriority="0" logused="240" waitresource="KEY: 6:72057594046054400 (8194443284a0)" waittime="309" ownerId="6565" transactionname="user_transaction" lasttranstarted="2026-11-15T20:51:13.180" XDES="0xe19c80470" lockMode="X" schedulerid="4" kpid="1152" status="suspended" spid="93" sbid="0" ecid="0" priority="0" trancount="2" lastbatchstarted="2026-11-15T20:51:13.170" lastbatchcompleted="2026-11-15T20:51:13.170" lastattention="1900-01-01T00:00:00.170" clientapp="SQLCMD" hostname="1574bb333561" hostpid="386" loginname="sa" isolationlevel="read committed (2)" xactid="6565" currentdb="1" currentdbname="master" lockTimeout="4294967295" clientoption1="673185824" clientoption2="128056">',
				'   ',
				'   <executionStack>',
				'    <frame procname="adhoc" line="6" stmtstart="38" stmtend="146" sqlhandle="0x020000009f0454351c7388207a181144d854fbb5c8c2704d0000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'    <frame procname="adhoc" line="6" stmtstart="212" stmtend="286" sqlhandle="0x0200000038cc3b316418786da25a75073b9d489a39266ef80000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'set nocount on',
				'begin try',
				'begin tran',
				'  update dlk.dbo.ta set v=v+1 where id=1',
				'  waitfor delay &apos;00:00:02&apos;',
				'  update dlk.dbo.tb set v=v+1 where id=1',
				'commit',
				'end try begin catch if @@trancount&gt;0 rollback; print error_number() end catch',
				'   </inputbuf>',
				'  </process>',
				' </process-list>',
				' <resource-list>',
				'  <keylock hobtid="72057594046119936" dbid="6" objectname="dlk.dbo.tc" indexname="PK__tc__3213E83FAF80752C" id="locke005ee580" mode="X" associatedObjectId="72057594046119936">',
				'   <owner-list>',
				'    <owner id="processe0005f088" mode="X"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="processe05fc0108" mode="X" requestType="wait"/>',
				'   </waiter-list>',
				'  </keylock>',
				'  <keylock hobtid="72057594045988864" dbid="6" objectname="dlk.dbo.ta" indexname="PK__ta__3213E83F8DCEA6C0" id="locke005ee980" mode="X" associatedObjectId="72057594045988864">',
				'   <owner-list>',
				'    <owner id="processe0005f468" mode="X"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="processe0005f088" mode="X" requestType="wait"/>',
				'   </waiter-list>',
				'  </keylock>',
				'  <keylock hobtid="72057594046054400" dbid="6" objectname="dlk.dbo.tb" indexname="PK__tb__3213E83FCBF2CDBF" id="locke05a54080" mode="X" associatedObjectId="72057594046054400">',
				'   <owner-list>',
				'    <owner id="processe05fc0108" mode="X"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="processe0005f468" mode="X" requestType="wait"/>',
				'   </waiter-list>',
				'  </keylock>',
				' </resource-list>',
				'</deadlock>',
				'</value></data></event>'
			].join('\n')
		},
		{
			badge:       'Large',
			badgeClass:  'bg-warning text-dark',
			label:       'SERIALIZABLE Object Lock (S vs X)',
			description: 'TABLOCKX + HOLDLOCK under serializable isolation: two sessions hold an exclusive OBJECT lock and request a shared one on the other table.',
			text: [
				'<event name="xml_deadlock_report" package="sqlserver" timestamp="2026-11-15T20:51:20.497Z"><data name="xml_report"><value><deadlock>',
				' <victim-list>',
				'  <victimProcess id="processe00795848"/>',
				' </victim-list>',
				' <process-list>',
				'  <process id="processe00795848" taskpriority="0" logused="0" waitresource="OBJECT: 6:1365579903:0 " waittime="2977" ownerId="6604" transactionname="user_transaction" lasttranstarted="2026-11-15T20:51:15.513" XDES="0xe13500470" lockMode="S" schedulerid="23" kpid="1028" status="suspended" spid="95" sbid="0" ecid="0" priority="0" trancount="1" lastbatchstarted="2026-11-15T20:51:15.513" lastbatchcompleted="2026-11-15T20:51:15.513" lastattention="1900-01-01T00:00:00.513" clientapp="SQLCMD" hostname="1574bb333561" hostpid="403" loginname="sa" isolationlevel="serializable (4)" xactid="6604" currentdb="1" currentdbname="master" lockTimeout="4294967295" clientoption1="673185824" clientoption2="128056">',
				'   ',
				'   <executionStack>',
				'    <frame procname="adhoc" line="7" stmtstart="346" stmtend="462" sqlhandle="0x020000007aacd933b96d1bb2ccad4968df9cbf082d15a2bd0000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'set nocount on',
				'set transaction isolation level serializable',
				'begin try',
				'begin tran',
				'  select count(*) from dlk.dbo.heap2 with (tablockx, holdlock)',
				'  waitfor delay &apos;00:00:02&apos;',
				'  select count(*) from dlk.dbo.heap1 with (tablock, holdlock)',
				'commit',
				'end try begin catch if @@trancount&gt;0 rollback; print error_number() end catch',
				'   </inputbuf>',
				'  </process>',
				'  <process id="processe0005f088" taskpriority="0" logused="0" waitresource="OBJECT: 6:1381579960:0 " waittime="2977" ownerId="6606" transactionname="user_transaction" lasttranstarted="2026-11-15T20:51:15.513" XDES="0xe19c8c470" lockMode="S" schedulerid="4" kpid="1016" status="suspended" spid="93" sbid="0" ecid="0" priority="0" trancount="1" lastbatchstarted="2026-11-15T20:51:15.513" lastbatchcompleted="2026-11-15T20:51:15.513" lastattention="1900-01-01T00:00:00.513" clientapp="SQLCMD" hostname="1574bb333561" hostpid="402" loginname="sa" isolationlevel="serializable (4)" xactid="6606" currentdb="1" currentdbname="master" lockTimeout="4294967295" clientoption1="673185824" clientoption2="128056">',
				'   ',
				'   <executionStack>',
				'    <frame procname="adhoc" line="7" stmtstart="346" stmtend="462" sqlhandle="0x0200000078596d1ce2353844ab094dea6de6152c7d15441a0000000000000000000000000000000000000000">',
				'unknown    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'set nocount on',
				'set transaction isolation level serializable',
				'begin try',
				'begin tran',
				'  select count(*) from dlk.dbo.heap1 with (tablockx, holdlock)',
				'  waitfor delay &apos;00:00:02&apos;',
				'  select count(*) from dlk.dbo.heap2 with (tablock, holdlock)',
				'commit',
				'end try begin catch if @@trancount&gt;0 rollback; print error_number() end catch',
				'   </inputbuf>',
				'  </process>',
				' </process-list>',
				' <resource-list>',
				'  <objectlock lockPartition="0" objid="1365579903" subresource="FULL" dbid="6" objectname="dlk.dbo.heap1" id="locke058e8c80" mode="X" associatedObjectId="1365579903">',
				'   <owner-list>',
				'    <owner id="processe0005f088" mode="X"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="processe00795848" mode="S" requestType="wait"/>',
				'   </waiter-list>',
				'  </objectlock>',
				'  <objectlock lockPartition="0" objid="1381579960" subresource="FULL" dbid="6" objectname="dlk.dbo.heap2" id="locke05a55c00" mode="X" associatedObjectId="1381579960">',
				'   <owner-list>',
				'    <owner id="processe00795848" mode="X"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="processe0005f088" mode="S" requestType="wait"/>',
				'   </waiter-list>',
				'  </objectlock>',
				' </resource-list>',
				'</deadlock>',
				'</value></data></event>'
			].join('\n')
		},
		{
			badge:       'Complex',
			badgeClass:  'bg-danger',
			label:       'Parallel Query (Intra-query Exchange)',
			description: 'One parallel SELECT deadlocks with itself: the coordinator (ecid 0) and two worker threads (ecid 3, 4) wait on exchange event pipes. Fix: MAXDOP / indexing.',
			text: [
				'<event name="xml_deadlock_report" package="sqlserver" timestamp="2026-11-15T10:00:00.500Z"><data name="xml_report"><value><deadlock>',
				' <victim-list>',
				'  <victimProcess id="process10"/>',
				' </victim-list>',
				' <process-list>',
				'  <process id="process10" waittime="400" lasttranstarted="2026-11-15T10:00:00.000" spid="60" ecid="0" loginname="app" hostname="h1" clientapp="ReportApp" currentdbname="sales" isolationlevel="read committed (2)" lockMode="S" waitresource="OBJECT: 5:12345:0">',
				'   <executionStack>',
				'    <frame procname="adhoc" line="1" sqlhandle="0x02">',
				'select o.cust_id, sum(o.amount) from dbo.orders o group by o.cust_id    </frame>',
				'   </executionStack>',
				'   <inputbuf>',
				'select o.cust_id, sum(o.amount) from dbo.orders o group by o.cust_id   </inputbuf>',
				'  </process>',
				'  <process id="process11" waittime="300" lasttranstarted="2026-11-15T10:00:00.000" spid="60" ecid="3" loginname="app" hostname="h1" clientapp="ReportApp" currentdbname="sales" isolationlevel="read committed (2)">',
				'   <executionStack/>',
				'   <inputbuf/>',
				'  </process>',
				'  <process id="process12" waittime="300" lasttranstarted="2026-11-15T10:00:00.000" spid="60" ecid="4" loginname="app" hostname="h1" clientapp="ReportApp" currentdbname="sales" isolationlevel="read committed (2)">',
				'   <executionStack/>',
				'   <inputbuf/>',
				'  </process>',
				' </process-list>',
				' <resource-list>',
				'  <exchangeEvent id="Pipe1" WaitType="e_waitPipeGetRow" nodeId="2">',
				'   <owner-list>',
				'    <owner id="process11"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="process10"/>',
				'   </waiter-list>',
				'  </exchangeEvent>',
				'  <exchangeEvent id="Pipe2" WaitType="e_waitPipeNewRow" nodeId="4">',
				'   <owner-list>',
				'    <owner id="process10"/>',
				'   </owner-list>',
				'   <waiter-list>',
				'    <waiter id="process12"/>',
				'   </waiter-list>',
				'  </exchangeEvent>',
				' </resource-list>',
				'</deadlock>',
				'</value></data></event>'
			].join('\n')
		}
	];

	EXAMPLES.ase = [
		{
			badge:       'Small',
			badgeClass:  'bg-success',
			label:       '2-way Row Lock (errorlog)',
			description: 'ASE errorlog block from \'print deadlock information\': two UPDATEs on the same table (datarows locking), victim inside a stored procedure.',
			text: [
				'00:0006:00000:00047:2026/11/30 14:25:01.12 server  Deadlock Id 19 detected',
				'Deadlock Id 19: detected. 1 deadlock chain(s) involved.',
				'Deadlock Id 19: Process (Familyid 0, Spid 47, Suid 1) was executing a UPDATE command in the procedure \'usp_transfer\' at line 42.',
				'SQL Text: update dbo.accounts set balance = balance - 100 where acct_id = 200',
				'Deadlock Id 19: Process (Familyid 0, Spid 52, Suid 1) was executing a UPDATE command at line 1.',
				'SQL Text: update dbo.accounts set balance = balance + 100 where acct_id = 100',
				'Deadlock Id 19: Process (Familyid 0, Spid 52) was waiting for a \'exclusive row\' lock on row 3 of page 1842 of the \'accounts\' table in database \'tpcc\' (5) but process (Familyid 0, Spid 47) already held a \'exclusive row\' lock on it.',
				'Deadlock Id 19: Process (Familyid 0, Spid 47) was waiting for a \'exclusive row\' lock on row 1 of page 1840 of the \'accounts\' table in database \'tpcc\' (5) but process (Familyid 0, Spid 52) already held a \'exclusive row\' lock on it.',
				'Deadlock Id 19: Process (Familyid 0, Spid 47) was chosen as the victim. End of deadlock information.'
			].join('\n')
		},
		{
			badge:       'Medium',
			badgeClass:  'bg-info',
			label:       '3-way Page Lock Chain (3 procedures)',
			description: 'Order shipping, invoicing and a cleanup job lock pages of three tables in different order (allpages locking): a 3-session ring with shared and exclusive page locks.',
			text: [
				'00:0002:00000:00061:2026/12/01 09:12:44.38 server  Deadlock Id 27 detected',
				'Deadlock Id 27: detected. 1 deadlock chain(s) involved.',
				'Deadlock Id 27: Process (Familyid 0, Spid 61, Suid 4) was executing a UPDATE command in the procedure \'p_ship_order\' at line 18.',
				'SQL Text: update orders set status = \'S\', shipped_date = getdate() where order_id = @order_id',
				'Deadlock Id 27: Process (Familyid 0, Spid 74, Suid 4) was executing a INSERT command in the procedure \'p_add_invoice\' at line 31.',
				'SQL Text: insert into invoices (order_id, amount, created) values (@order_id, @amount, getdate())',
				'Deadlock Id 27: Process (Familyid 0, Spid 88, Suid 7) was executing a DELETE command at line 1.',
				'SQL Text: delete from stock_reservations where order_id = 50017',
				'Deadlock Id 27: Process (Familyid 0, Spid 74) was waiting for a \'exclusive page\' lock on page 9921 of the \'orders\' table in database \'erp\' (7) but process (Familyid 0, Spid 61) already held a \'exclusive page\' lock on it.',
				'Deadlock Id 27: Process (Familyid 0, Spid 88) was waiting for a \'exclusive page\' lock on page 4410 of the \'invoices\' table in database \'erp\' (7) but process (Familyid 0, Spid 74) already held a \'exclusive page\' lock on it.',
				'Deadlock Id 27: Process (Familyid 0, Spid 61) was waiting for a \'shared page\' lock on page 1203 of the \'stock_reservations\' table in database \'erp\' (7) but process (Familyid 0, Spid 88) already held a \'exclusive page\' lock on it.',
				'Deadlock Id 27: Process (Familyid 0, Spid 88) was chosen as the victim. End of deadlock information.'
			].join('\n')
		},
		{
			badge:       'Large',
			badgeClass:  'bg-warning text-dark',
			label:       'monDeadLock rows (measured wait times)',
			description: 'JSON rows from master..monDeadLock (deadlock pipe): Wait/Held SPID, application, host, procedure and line, plus the exact WaitTime in ms for each session.',
			text: [
				'[',
				'  { "DeadlockID": 14, "VictimKPID": 900101, "ResolveTime": "2026-11-30 14:22:10.450", "ObjectDBID": 5, "ObjectDBName": "tpcc", "ObjectID": 128000456, "ObjectName": "accounts", "PageNumber": 1840, "RowNumber": 1,',
				'    "WaitSPID": 47, "WaitKPID": 900101, "WaitFamilyID": 0, "WaitUserName": "app_login", "WaitApplName": "TransferSvc", "WaitHostName": "app01", "WaitLockType": "exclusive row", "WaitTime": 1420,',
				'    "HeldSPID": 52, "HeldKPID": 900202, "HeldFamilyID": 0, "HeldUserName": "app_login", "HeldApplName": "BillingSvc", "HeldProcName": "usp_credit", "HeldLineNumber": 29, "HeldLockType": "exclusive row", "HeldCommand": "UPDATE" },',
				'  { "DeadlockID": 14, "VictimKPID": 900101, "ResolveTime": "2026-11-30 14:22:10.450", "ObjectDBID": 5, "ObjectDBName": "tpcc", "ObjectID": 128000456, "ObjectName": "accounts", "PageNumber": 1842, "RowNumber": 3,',
				'    "WaitSPID": 52, "WaitKPID": 900202, "WaitFamilyID": 0, "WaitUserName": "app_login", "WaitApplName": "BillingSvc", "WaitHostName": "app02", "WaitLockType": "exclusive row", "WaitTime": 850,',
				'    "HeldSPID": 47, "HeldKPID": 900101, "HeldFamilyID": 0, "HeldUserName": "app_login", "HeldApplName": "TransferSvc", "HeldProcName": "usp_debit", "HeldLineNumber": 42, "HeldLockType": "exclusive row", "HeldCommand": "UPDATE" }',
				']'
			].join('\n')
		},
		{
			badge:       'Multiple',
			badgeClass:  'bg-secondary',
			label:       '2 Deadlocks in one errorlog paste',
			description: 'Two errorlog blocks pasted at once (a table lock deadlock and a row lock deadlock): use the drop-down above the picture to switch between them.',
			text: [
				'00:0004:00000:00102:2026/12/01 22:40:07.91 server  Deadlock Id 31 detected',
				'Deadlock Id 31: detected. 1 deadlock chain(s) involved.',
				'Deadlock Id 31: Process (Familyid 0, Spid 102, Suid 9) was executing a INSERT command in the procedure \'p_nightly_load\' at line 112.',
				'SQL Text: insert into sales_hist select * from #sales_stage',
				'Deadlock Id 31: Process (Familyid 0, Spid 115, Suid 9) was executing a UPDATE command in the procedure \'p_rebuild_totals\' at line 54.',
				'SQL Text: update sales_totals set amount = t.amount from #totals t where sales_totals.region_id = t.region_id',
				'Deadlock Id 31: Process (Familyid 0, Spid 115) was waiting for a \'shared intent\' lock on the \'sales_hist\' table in database \'dw\' (9) but process (Familyid 0, Spid 102) already held a \'exclusive table\' lock on it.',
				'Deadlock Id 31: Process (Familyid 0, Spid 102) was waiting for a \'shared intent\' lock on the \'sales_totals\' table in database \'dw\' (9) but process (Familyid 0, Spid 115) already held a \'exclusive table\' lock on it.',
				'Deadlock Id 31: Process (Familyid 0, Spid 115) was chosen as the victim. End of deadlock information.',
				'00:0001:00000:00047:2026/12/01 22:41:30.02 server  Deadlock Id 32 detected',
				'Deadlock Id 32: detected. 1 deadlock chain(s) involved.',
				'Deadlock Id 32: Process (Familyid 0, Spid 47, Suid 1) was executing a UPDATE command in the procedure \'usp_transfer\' at line 42.',
				'SQL Text: update dbo.accounts set balance = balance - 100 where acct_id = 300',
				'Deadlock Id 32: Process (Familyid 0, Spid 58, Suid 1) was executing a UPDATE command in the procedure \'usp_transfer\' at line 48.',
				'SQL Text: update dbo.accounts set balance = balance + 100 where acct_id = 400',
				'Deadlock Id 32: Process (Familyid 0, Spid 58) was waiting for a \'exclusive row\' lock on row 7 of page 1850 of the \'accounts\' table in database \'tpcc\' (5) but process (Familyid 0, Spid 47) already held a \'exclusive row\' lock on it.',
				'Deadlock Id 32: Process (Familyid 0, Spid 47) was waiting for a \'exclusive row\' lock on row 2 of page 1861 of the \'accounts\' table in database \'tpcc\' (5) but process (Familyid 0, Spid 58) already held a \'exclusive row\' lock on it.',
				'Deadlock Id 32: Process (Familyid 0, Spid 47) was chosen as the victim. End of deadlock information.'
			].join('\n')
		}
	];

	EXAMPLES.postgres = [
		{
			badge:       'Small',
			badgeClass:  'bg-success',
			label:       '2-way Transaction Lock (stderr + log_lock_waits)',
			description: 'Standard text server log: ERROR/DETAIL/CONTEXT/STATEMENT for the victim, plus the survivor\'s log_lock_waits line with the exact wait time.',
			text: [
				'2026-12-01 10:15:01.500 UTC [4101] alice@appdb ERROR:  deadlock detected',
				'2026-12-01 10:15:01.500 UTC [4101] alice@appdb DETAIL:  Process 4101 waits for ShareLock on transaction 70112; blocked by process 4102.',
				'\tProcess 4102 waits for ShareLock on transaction 70111; blocked by process 4101.',
				'\tProcess 4101: UPDATE accounts SET balance = balance - 100 WHERE id = 1;',
				'\tProcess 4102: UPDATE accounts SET balance = balance + 100 WHERE id = 2;',
				'2026-12-01 10:15:01.500 UTC [4101] alice@appdb HINT:  See server log for query details.',
				'2026-12-01 10:15:01.500 UTC [4101] alice@appdb CONTEXT:  while updating tuple (0,7) in relation "accounts"',
				'2026-12-01 10:15:01.500 UTC [4101] alice@appdb STATEMENT:  UPDATE accounts SET balance = balance - 100 WHERE id = 1;',
				'2026-12-01 10:15:01.502 UTC [4102] bob@appdb LOG:  process 4102 acquired ShareLock on transaction 70111 after 1523.800 ms'
			].join('\n')
		},
		{
			badge:       'Medium',
			badgeClass:  'bg-info',
			label:       '3-way Tuple / Relation / Transaction (PL/pgSQL)',
			description: 'Three sessions: a tuple lock, an ALTER TABLE waiting for AccessExclusiveLock and a transaction lock, with multi-line SQL and the PL/pgSQL function + line of the victim.',
			text: [
				'2026-12-01 11:42:17.031 UTC [3301] erp_app@erp ERROR:  deadlock detected',
				'2026-12-01 11:42:17.031 UTC [3301] erp_app@erp DETAIL:  Process 3301 waits for ExclusiveLock on tuple (4,12) of relation 16401 of database 16384; blocked by process 3302.',
				'\tProcess 3302 waits for AccessExclusiveLock on relation 16402 of database 16384; blocked by process 3303.',
				'\tProcess 3303 waits for ShareLock on transaction 99001; blocked by process 3301.',
				'\tProcess 3301: UPDATE stock',
				'\t   SET qty = qty - 1,',
				'\t       updated_at = now()',
				'\t WHERE warehouse_id = 1 AND item_id = 55;',
				'\tProcess 3302: ALTER TABLE shipments ADD COLUMN carrier text;',
				'\tProcess 3303: DELETE FROM reservations',
				'\t WHERE reservation_id = 888;',
				'2026-12-01 11:42:17.031 UTC [3301] erp_app@erp HINT:  See server log for query details.',
				'2026-12-01 11:42:17.031 UTC [3301] erp_app@erp CONTEXT:  SQL statement "UPDATE stock',
				'\t   SET qty = qty - 1,',
				'\t       updated_at = now()',
				'\t WHERE warehouse_id = 1 AND item_id = 55"',
				'\tPL/pgSQL function reserve_item(integer,integer) line 18 at SQL statement',
				'2026-12-01 11:42:17.031 UTC [3301] erp_app@erp STATEMENT:  SELECT reserve_item(1, 55);'
			].join('\n')
		},
		{
			badge:       'Large',
			badgeClass:  'bg-warning text-dark',
			label:       'jsonlog (PostgreSQL 15+)',
			description: 'JSON log lines (log_destination = \'jsonlog\'): the 40P01 entry with user, database, application and client host, plus the correlated log_lock_waits line.',
			text: [
				'{"timestamp":"2026-12-01 12:00:02.250 UTC","user":"pguser","dbname":"jsondb","pid":6001,"remote_host":"10.0.4.21","remote_port":51544,"session_id":"674c4f2a.1771","line_num":3,"ps":"UPDATE","session_start":"2026-12-01 11:58:02 UTC","vxid":"5/1201","txid":810,"error_severity":"ERROR","state_code":"40P01","message":"deadlock detected","detail":"Process 6001 waits for ShareLock on transaction 810; blocked by process 6002.\\nProcess 6002 waits for ShareLock on transaction 809; blocked by process 6001.\\nProcess 6001: UPDATE items SET qty = qty - 1 WHERE id = 2;\\nProcess 6002: UPDATE items SET qty = qty - 1 WHERE id = 1;","hint":"See server log for query details.","context":"while updating tuple (0,2) in relation \\"items\\"","statement":"UPDATE items SET qty = qty - 1 WHERE id = 2;","application_name":"InventoryApi","backend_type":"client backend","query_id":0}',
				'{"timestamp":"2026-12-01 12:00:02.252 UTC","user":"pguser","dbname":"jsondb","pid":6002,"remote_host":"10.0.4.22","error_severity":"LOG","message":"process 6002 acquired ShareLock on transaction 809 after 1333.200 ms","application_name":"InventoryApi","backend_type":"client backend"}'
			].join('\n')
		},
		{
			badge:       'Multiple',
			badgeClass:  'bg-secondary',
			label:       '2 Deadlocks in one log paste',
			description: 'A transaction-lock deadlock and an explicit LOCK TABLE / FOR SHARE relation deadlock in one paste (different log_line_prefix styles): use the drop-down to switch.',
			text: [
				'2026-11-30 10:15:01.500 UTC [4101]: [1-1] db=appdb,user=alice,app=WebApi ERROR:  deadlock detected',
				'2026-11-30 10:15:01.500 UTC [4101]: [2-1] db=appdb,user=alice,app=WebApi DETAIL:  Process 4101 waits for ShareLock on transaction 701; blocked by process 4102.',
				'\tProcess 4102 waits for ShareLock on transaction 700; blocked by process 4101.',
				'\tProcess 4101: UPDATE accounts SET bal = bal - 1 WHERE id = 1;',
				'\tProcess 4102: UPDATE accounts SET bal = bal + 1 WHERE id = 2;',
				'2026-11-30 10:15:01.502 UTC [4102]: [1-1] db=appdb,user=bob LOG:  process 4102 acquired ShareLock on transaction 700 after 1523.800 ms',
				'2026-11-30 10:20:00.100 UTC [5101] charlie@appdb ERROR:  deadlock detected',
				'2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5101 waits for ExclusiveLock on relation 22000 of database 16384; blocked by process 5102.',
				'2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5102 waits for AccessShareLock on relation 22001 of database 16384; blocked by process 5101.',
				'2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5101: LOCK TABLE t_alpha IN EXCLUSIVE MODE;',
				'2026-11-30 10:20:00.100 UTC [5101] charlie@appdb DETAIL:  Process 5102: SELECT * FROM t_beta FOR SHARE;'
			].join('\n')
		}
	];

	EXAMPLES.oracle = [
		{
			badge:       'Small',
			badgeClass:  'bg-success',
			label:       '2-way TX Row Lock (ORA-00060 trace)',
			description: 'Classic trace file deadlock: two sessions update two rows of ORDERS in opposite order (TX X/X), with Rows waited on, client details and the victim\'s sql_id.',
			text: [
				'*** 2026-11-30T16:15:22.418291+01:00 (ORCLPDB1(3))',
				'DEADLOCK DETECTED ( ORA-00060 )',
				'',
				'[Transaction Deadlock]',
				'',
				'The following deadlock is not an ORACLE error. It is a',
				'deadlock due to user error in the design of an application',
				'or from issuing incorrect ad-hoc SQL. The following',
				'information may aid in determining the deadlock:',
				'',
				'Deadlock graph:',
				'                                          ---------Blocker(s)--------  ---------Waiter(s)---------',
				'Resource Name                             process session holds waits  process session holds waits',
				'TX-000A0015-000014B2                         34     142     X             36     218           X',
				'TX-00090004-000021C9                         36     218     X             34     142           X',
				'',
				'Rows waited on:',
				'  Session 142: obj - rowid = 00012A4F - AAAspPAABAAALGRAAA',
				'  (dictionary objn - 76367, file - 1, block - 45457, slot - 0)',
				'  Session 218: obj - rowid = 00012A4F - AAAspPAABAAALGRAAB',
				'  (dictionary objn - 76367, file - 1, block - 45457, slot - 1)',
				'',
				'----- Information for waiting sessions -----',
				'Session 218:',
				'  sid: 218 ser: 49182 audsid: 482910 user: 108/APPUSER',
				'  client details:',
				'    machine: appserver01 program: JDBC Thin Client',
				'    application name: OrderService, hash value=123456',
				'  current SQL:',
				'  UPDATE orders SET status = \'PAID\' WHERE order_id = 1001',
				'',
				'----- End of information for waiting sessions -----',
				'',
				'Information for THIS session:',
				'',
				'----- Current SQL Statement for this session (sql_id=8f9a1b2c3d4e5) -----',
				'UPDATE orders SET status = \'SHIPPED\' WHERE order_id = 1002',
				'==================================================='
			].join('\n')
		},
		{
			badge:       'Medium',
			badgeClass:  'bg-info',
			label:       '3-way TX Row Lock Ring',
			description: 'Three sessions (order entry, payment and a batch job) each hold a row and wait for the next one: a 3-row Deadlock graph across ORDERS, PAYMENTS and INVOICES.',
			text: [
				'*** 2026-12-01T08:03:51.902114+01:00 (SALESPDB(4))',
				'DEADLOCK DETECTED ( ORA-00060 )',
				'',
				'[Transaction Deadlock]',
				'',
				'Deadlock graph:',
				'                                          ---------Blocker(s)--------  ---------Waiter(s)---------',
				'Resource Name                             process session holds waits  process session holds waits',
				'TX-00060011-0000A3B1                         48     301     X             52     377           X',
				'TX-0003001F-00007C20                         52     377     X             61     412           X',
				'TX-0008000A-0000F114                         61     412     X             48     301           X',
				'',
				'Rows waited on:',
				'  Session 301: obj - rowid = 00013B21 - AAATshAAMAAAAEbAAF',
				'  (dictionary objn - 80673, file - 12, block - 283, slot - 5)',
				'  Session 377: obj - rowid = 00013B35 - AAATs1AAMAAAAGkAAC',
				'  (dictionary objn - 80693, file - 12, block - 420, slot - 2)',
				'  Session 412: obj - rowid = 00013B40 - AAATtAAAMAAAAHfAAA',
				'  (dictionary objn - 80704, file - 12, block - 479, slot - 0)',
				'',
				'----- Information for waiting sessions -----',
				'Session 377:',
				'  sid: 377 ser: 21877 audsid: 590112 user: 111/SALES',
				'  client details:',
				'    machine: payhost02 program: PaymentGateway.exe',
				'    application name: PaymentGateway, hash value=0',
				'  current SQL:',
				'  UPDATE payments SET status = \'CAPTURED\' WHERE payment_id = 77120',
				'',
				'Session 412:',
				'  sid: 412 ser: 6012 audsid: 590140 user: 111/SALES',
				'  client details:',
				'    machine: batch01 program: sqlplus@batch01 (TNS V1-V3)',
				'    application name: SQL*Plus, hash value=3669949024',
				'  current SQL:',
				'  UPDATE invoices SET paid = \'Y\' WHERE invoice_id = 30455',
				'',
				'----- End of information for waiting sessions -----',
				'',
				'Information for THIS session:',
				'',
				'----- Current SQL Statement for this session (sql_id=4qv7m2a9xk1zt) -----',
				'UPDATE orders SET payment_state = \'PENDING\' WHERE order_id = 99381',
				'==================================================='
			].join('\n')
		},
		{
			badge:       'Large',
			badgeClass:  'bg-warning text-dark',
			label:       'TM Lock: Unindexed Foreign Key',
			description: 'TM (table) lock deadlock: deleting parent rows takes a share lock on the child table because the foreign key column has no index (holds SX, waits SSX).',
			text: [
				'*** 2026-12-01T13:27:05.118022+01:00 (HRPDB(5))',
				'DEADLOCK DETECTED ( ORA-00060 )',
				'',
				'[Transaction Deadlock]',
				'',
				'Deadlock graph:',
				'                                          ---------Blocker(s)--------  ---------Waiter(s)---------',
				'Resource Name                             process session holds waits  process session holds waits',
				'TM-0001A2B3-00000000-00000000-00000000       27      85    SX             31     196    SX   SSX',
				'TM-0001A2B3-00000000-00000000-00000000       31     196    SX             27      85    SX   SSX',
				'',
				'Rows waited on:',
				'  Session 85: no row',
				'  Session 196: no row',
				'',
				'----- Information for waiting sessions -----',
				'Session 196:',
				'  sid: 196 ser: 3310 audsid: 70021 user: 120/HR',
				'  client details:',
				'    machine: hrapp01 program: JDBC Thin Client',
				'    application name: HrAdmin, hash value=0',
				'  current SQL:',
				'  DELETE FROM departments WHERE department_id = 270',
				'',
				'----- End of information for waiting sessions -----',
				'',
				'Information for THIS session:',
				'',
				'----- Current SQL Statement for this session (sql_id=9xq2b7r5ht3km) -----',
				'DELETE FROM departments WHERE department_id = 280',
				'==================================================='
			].join('\n')
		}
	];

	EXAMPLES.mysql = [
		{
			badge:       'Small',
			badgeClass:  'bg-success',
			label:       '2-way Record Lock (SHOW ENGINE INNODB STATUS)',
			description: 'The LATEST DETECTED DEADLOCK section: two money transfers lock the PRIMARY key records of bank.accounts in opposite order; transaction (2) is rolled back.',
			text: [
				'=====================================',
				'2026-11-30 15:04:15 0x7f8a4c123700 INNODB MONITOR OUTPUT',
				'=====================================',
				'------------------------',
				'LATEST DETECTED DEADLOCK',
				'------------------------',
				'2026-11-30 15:04:12 0x7f8a4c123700',
				'*** (1) TRANSACTION:',
				'TRANSACTION 48291, ACTIVE 3 sec starting index read',
				'mysql tables in use 1, locked 1',
				'LOCK WAIT 3 lock struct(s), heap size 1128, 2 row lock(s), undo log entries 1',
				'MySQL thread id 41, OS thread handle 140231987654400, query id 9812 10.0.1.15 appuser updating',
				'UPDATE accounts SET balance = balance - 100 WHERE id = 2',
				'*** (1) HOLDS THE LOCK(S):',
				'RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48291 lock_mode X locks rec but not gap',
				'Record lock, heap no 2 PHYSICAL RECORD: n_fields 4; compact format; info bits 0',
				' 0: len 4; hex 80000001; asc     ;;',
				'*** (1) WAITING FOR THIS LOCK TO BE GRANTED:',
				'RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48291 lock_mode X locks rec but not gap waiting',
				'Record lock, heap no 3 PHYSICAL RECORD: n_fields 4; compact format; info bits 0',
				' 0: len 4; hex 80000002; asc     ;;',
				'*** (2) TRANSACTION:',
				'TRANSACTION 48292, ACTIVE 1 sec starting index read',
				'mysql tables in use 1, locked 1',
				'LOCK WAIT 3 lock struct(s), heap size 1128, 2 row lock(s), undo log entries 1',
				'MySQL thread id 42, OS thread handle 140231987126016, query id 9815 10.0.1.16 appuser updating',
				'UPDATE accounts SET balance = balance + 100 WHERE id = 1',
				'*** (2) HOLDS THE LOCK(S):',
				'RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48292 lock_mode X locks rec but not gap',
				'Record lock, heap no 3 PHYSICAL RECORD: n_fields 4; compact format; info bits 0',
				' 0: len 4; hex 80000002; asc     ;;',
				'*** (2) WAITING FOR THIS LOCK TO BE GRANTED:',
				'RECORD LOCKS space id 54 page no 4 n bits 72 index PRIMARY of table `bank`.`accounts` trx id 48292 lock_mode X locks rec but not gap waiting',
				'Record lock, heap no 2 PHYSICAL RECORD: n_fields 4; compact format; info bits 0',
				' 0: len 4; hex 80000001; asc     ;;',
				'*** WE ROLL BACK TRANSACTION (2)',
				'------------',
				'TRANSACTIONS',
				'------------'
			].join('\n')
		},
		{
			badge:       'Medium',
			badgeClass:  'bg-info',
			label:       'Gap Lock + Insert Intention (error log)',
			description: 'MySQL 8 error log with innodb_print_all_deadlocks = ON: two sessions lock a gap on a secondary index (SELECT ... FOR UPDATE on a missing key), then both INSERT into it.',
			text: [
				'2026-12-01T09:31:44.207311Z 0 [Note] [MY-012468] [InnoDB] Transactions deadlock detected, dumping detailed information.',
				'2026-12-01T09:31:44.207362Z 0 [Note] [MY-012469] [InnoDB]',
				'*** (1) TRANSACTION:',
				'',
				'TRANSACTION 1093310, ACTIVE 2 sec inserting',
				'mysql tables in use 1, locked 1',
				'LOCK WAIT 3 lock struct(s), heap size 1128, 2 row lock(s)',
				'MySQL thread id 517, OS thread handle 140001223, query id 88123 10.0.2.31 shop_app update',
				'INSERT INTO order_items (order_id, sku, qty) VALUES (70011, \'SKU-4410\', 1)',
				'2026-12-01T09:31:44.207402Z 0 [Note] [MY-012469] [InnoDB] *** (1) HOLDS THE LOCK(S):',
				'',
				'RECORD LOCKS space id 88 page no 5 n bits 96 index idx_order_sku of table `shop`.`order_items` trx id 1093310 lock_mode X locks gap before rec',
				'2026-12-01T09:31:44.207440Z 0 [Note] [MY-012469] [InnoDB] *** (1) WAITING FOR THIS LOCK TO BE GRANTED:',
				'',
				'RECORD LOCKS space id 88 page no 5 n bits 96 index idx_order_sku of table `shop`.`order_items` trx id 1093310 lock_mode X locks gap before rec insert intention waiting',
				'2026-12-01T09:31:44.207477Z 0 [Note] [MY-012469] [InnoDB] *** (2) TRANSACTION:',
				'',
				'TRANSACTION 1093312, ACTIVE 2 sec inserting',
				'mysql tables in use 1, locked 1',
				'LOCK WAIT 3 lock struct(s), heap size 1128, 2 row lock(s)',
				'MySQL thread id 522, OS thread handle 140001891, query id 88127 10.0.2.32 shop_app update',
				'INSERT INTO order_items (order_id, sku, qty) VALUES (70012, \'SKU-4410\', 3)',
				'2026-12-01T09:31:44.207512Z 0 [Note] [MY-012469] [InnoDB] *** (2) HOLDS THE LOCK(S):',
				'',
				'RECORD LOCKS space id 88 page no 5 n bits 96 index idx_order_sku of table `shop`.`order_items` trx id 1093312 lock_mode X locks gap before rec',
				'2026-12-01T09:31:44.207549Z 0 [Note] [MY-012469] [InnoDB] *** (2) WAITING FOR THIS LOCK TO BE GRANTED:',
				'',
				'RECORD LOCKS space id 88 page no 5 n bits 96 index idx_order_sku of table `shop`.`order_items` trx id 1093312 lock_mode X locks gap before rec insert intention waiting',
				'2026-12-01T09:31:44.207588Z 0 [Note] [MY-012469] [InnoDB] *** WE ROLL BACK TRANSACTION (2)'
			].join('\n')
		},
		{
			badge:       'Large',
			badgeClass:  'bg-warning text-dark',
			label:       'MariaDB (partial lock info)',
			description: 'MariaDB error log dump where transaction (1) has no HOLDS THE LOCK(S) section: the viewer infers the held lock from the other transaction\'s wait.',
			text: [
				'2026-11-30 16:00:00 0x7f11',
				'*** (1) TRANSACTION:',
				'TRANSACTION 901, ACTIVE 2 sec starting index read',
				'MariaDB thread id 88, OS thread handle 0x7f11, query id 500 localhost root Updating',
				'UPDATE `shop`.`items` SET qty = qty - 1 WHERE sku = 10',
				'*** (1) WAITING FOR THIS LOCK TO BE GRANTED:',
				'RECORD LOCKS space id 12 page no 3 n bits 72 index PRIMARY of table `shop`.`items` trx id 901 lock_mode X waiting',
				'*** (2) TRANSACTION:',
				'TRANSACTION 902, ACTIVE 4 sec starting index read',
				'MariaDB thread id 89, OS thread handle 0x7f12, query id 501 localhost root Updating',
				'UPDATE `shop`.`items` SET qty = qty + 1 WHERE sku = 20',
				'*** (2) HOLDS THE LOCK(S):',
				'RECORD LOCKS space id 12 page no 3 n bits 72 index PRIMARY of table `shop`.`items` trx id 902 lock_mode X',
				'*** (2) WAITING FOR THIS LOCK TO BE GRANTED:',
				'RECORD LOCKS space id 12 page no 4 n bits 72 index PRIMARY of table `shop`.`items` trx id 902 lock_mode X waiting',
				'*** WE ROLL BACK TRANSACTION (1)'
			].join('\n')
		}
	];

	EXAMPLES.db2 = [
		{
			badge:       'Small',
			badgeClass:  'bg-success',
			label:       '2-way Row Lock (XML event monitor)',
			description: 'db2_lock_event XML from a LOCKING event monitor: two applications update rows of DB2INST1.ACCOUNTS in opposite order, with exact lock wait start/end times.',
			text: [
				'<db2_lock_event id="14" type="DEADLOCK" timestamp="2026-11-30-17.20.15.412890" member="0">',
				'  <deadlock_graph dl_conns="2" rolled_back_participant_no="2" deadlock_type="LOCAL">',
				'    <participant no="1" application_handle="412" holding_participant_no="2">',
				'      <lock_wait start_time="2026-11-30-17.20.06.112000" end_time="2026-11-30-17.20.15.412890">',
				'        <lock_object_requested>',
				'          <lock_name>00020004000000000008000552</lock_name>',
				'          <lock_object_type>ROW</lock_object_type>',
				'          <lock_mode_requested>X</lock_mode_requested>',
				'          <table_schema>DB2INST1</table_schema>',
				'          <table_name>ACCOUNTS</table_name>',
				'          <row_id>5</row_id>',
				'        </lock_object_requested>',
				'      </lock_wait>',
				'    </participant>',
				'    <participant no="2" application_handle="419" holding_participant_no="1">',
				'      <lock_wait start_time="2026-11-30-17.20.09.412000" end_time="2026-11-30-17.20.15.412890">',
				'        <lock_object_requested>',
				'          <lock_name>00020004000000000008000152</lock_name>',
				'          <lock_object_type>ROW</lock_object_type>',
				'          <lock_mode_requested>X</lock_mode_requested>',
				'          <table_schema>DB2INST1</table_schema>',
				'          <table_name>ACCOUNTS</table_name>',
				'          <row_id>1</row_id>',
				'        </lock_object_requested>',
				'      </lock_wait>',
				'    </participant>',
				'  </deadlock_graph>',
				'  <db2_participant no="1" type="REQUESTOR" application_handle="412" member="0">',
				'    <application_details>',
				'      <application_name>OrderApp</application_name>',
				'      <auth_id>APPUSER</auth_id>',
				'      <client_hostname>app01</client_hostname>',
				'    </application_details>',
				'    <current_activity>',
				'      <stmt_text>UPDATE DB2INST1.ACCOUNTS SET BALANCE = BALANCE - 100 WHERE ID = 2</stmt_text>',
				'    </current_activity>',
				'  </db2_participant>',
				'  <db2_participant no="2" type="REQUESTOR" application_handle="419" member="0">',
				'    <application_details>',
				'      <application_name>PayApp</application_name>',
				'      <auth_id>APPUSER</auth_id>',
				'      <client_hostname>app02</client_hostname>',
				'    </application_details>',
				'    <current_activity>',
				'      <stmt_text>UPDATE DB2INST1.ACCOUNTS SET BALANCE = BALANCE + 100 WHERE ID = 1</stmt_text>',
				'    </current_activity>',
				'  </db2_participant>',
				'</db2_lock_event>'
			].join('\n')
		},
		{
			badge:       'Medium',
			badgeClass:  'bg-info',
			label:       'db2evmonfmt Text Report',
			description: 'The text output of db2evmonfmt -type LOCKING (Java tool in sqllib/samples/java/jdbc): Deadlock Graph, rolled back participant and the details of each participant.',
			text: [
				'-------------------------------------------------------',
				'Event ID               : 22',
				'Event Type             : DEADLOCK',
				'Event Timestamp        : 2026-11-30-18.00.10.500000',
				'Partition of detection : 0',
				'-------------------------------------------------------',
				'Deadlock Graph',
				'Participant No  1 requesting lock  000200040001 -- Held by Participant No  2',
				'Participant No  2 requesting lock  000200040002 -- Held by Participant No  1',
				'Rolled back Appl Participant No : 1',
				'',
				'Participant No 1',
				'  Application Handle       : 701',
				'  Application Name         : BatchJob',
				'  Authentication ID        : DB2INST1',
				'  Lock Object Type         : ROW',
				'  Lock Mode Requested      : X (Exclusive)',
				'  Lock Wait Start Time     : 2026-11-30-18.00.01.500000',
				'  Table Schema             : SALES',
				'  Table Name               : ORDERS',
				'  Statement Text           : UPDATE SALES.ORDERS SET STATUS = \'C\' WHERE ID = 10',
				'',
				'Participant No 2',
				'  Application Handle       : 702',
				'  Application Name         : WebCheckout',
				'  Authentication ID        : DB2INST1',
				'  Lock Object Type         : ROW',
				'  Lock Mode Requested      : X (Exclusive)',
				'  Lock Wait Start Time     : 2026-11-30-18.00.04.500000',
				'  Table Schema             : SALES',
				'  Table Name               : ORDERS',
				'  Statement Text           : UPDATE SALES.ORDERS SET STATUS = \'P\' WHERE ID = 20'
			].join('\n')
		},
		{
			badge:       'Large',
			badgeClass:  'bg-warning text-dark',
			label:       '3-way Row + Table Lock (XML)',
			description: 'Three applications: two row locks on ORDERS and ORDER_LINES plus a REORG-style job waiting for an exclusive TABLE lock, with different wait start times.',
			text: [
				'<db2_lock_event id="31" type="DEADLOCK" timestamp="2026-12-01-14.05.40.250000" member="0">',
				'  <deadlock_graph dl_conns="3" rolled_back_participant_no="3" deadlock_type="LOCAL">',
				'    <participant no="1" application_handle="1201" holding_participant_no="3">',
				'      <lock_wait start_time="2026-12-01-14.05.31.000000" end_time="2026-12-01-14.05.40.250000">',
				'        <lock_object_requested>',
				'          <lock_name>0003000E000000000012000452</lock_name>',
				'          <lock_object_type>ROW</lock_object_type>',
				'          <lock_mode_requested>X</lock_mode_requested>',
				'          <table_schema>SALES</table_schema>',
				'          <table_name>ORDER_LINES</table_name>',
				'          <row_id>18</row_id>',
				'        </lock_object_requested>',
				'      </lock_wait>',
				'    </participant>',
				'    <participant no="2" application_handle="1207" holding_participant_no="1">',
				'      <lock_wait start_time="2026-12-01-14.05.33.750000" end_time="2026-12-01-14.05.40.250000">',
				'        <lock_object_requested>',
				'          <lock_name>0003000D000000000009000652</lock_name>',
				'          <lock_object_type>ROW</lock_object_type>',
				'          <lock_mode_requested>U</lock_mode_requested>',
				'          <table_schema>SALES</table_schema>',
				'          <table_name>ORDERS</table_name>',
				'          <row_id>6</row_id>',
				'        </lock_object_requested>',
				'      </lock_wait>',
				'    </participant>',
				'    <participant no="3" application_handle="1215" holding_participant_no="2">',
				'      <lock_wait start_time="2026-12-01-14.05.37.500000" end_time="2026-12-01-14.05.40.250000">',
				'        <lock_object_requested>',
				'          <lock_name>0003000F00000000000000000054</lock_name>',
				'          <lock_object_type>TABLE</lock_object_type>',
				'          <lock_mode_requested>X</lock_mode_requested>',
				'          <table_schema>SALES</table_schema>',
				'          <table_name>CUSTOMERS</table_name>',
				'        </lock_object_requested>',
				'      </lock_wait>',
				'    </participant>',
				'  </deadlock_graph>',
				'  <db2_participant no="1" type="REQUESTOR" application_handle="1201" member="0">',
				'    <application_details>',
				'      <application_name>OrderEntry</application_name>',
				'      <auth_id>SALESAPP</auth_id>',
				'      <client_hostname>web01</client_hostname>',
				'    </application_details>',
				'    <current_activity>',
				'      <stmt_text>UPDATE SALES.ORDER_LINES SET QTY = QTY + 1 WHERE ORDER_ID = 5501 AND LINE_NO = 2</stmt_text>',
				'    </current_activity>',
				'  </db2_participant>',
				'  <db2_participant no="2" type="REQUESTOR" application_handle="1207" member="0">',
				'    <application_details>',
				'      <application_name>CustomerSvc</application_name>',
				'      <auth_id>SALESAPP</auth_id>',
				'      <client_hostname>web02</client_hostname>',
				'    </application_details>',
				'    <current_activity>',
				'      <stmt_text>SELECT * FROM SALES.ORDERS WHERE ORDER_ID = 5501 FOR UPDATE WITH RS</stmt_text>',
				'    </current_activity>',
				'  </db2_participant>',
				'  <db2_participant no="3" type="REQUESTOR" application_handle="1215" member="0">',
				'    <application_details>',
				'      <application_name>db2bp</application_name>',
				'      <auth_id>DB2INST1</auth_id>',
				'      <client_hostname>dbadmin01</client_hostname>',
				'    </application_details>',
				'    <current_activity>',
				'      <stmt_text>LOCK TABLE SALES.CUSTOMERS IN EXCLUSIVE MODE</stmt_text>',
				'    </current_activity>',
				'  </db2_participant>',
				'</db2_lock_event>'
			].join('\n')
		}
	];

	function getList(vendor) {
		var key = String(vendor || '').toLowerCase();
		return EXAMPLES[key] ? EXAMPLES[key].slice() : [];
	}

	return {
		getList:       getList,
		mountDropdown: mountDropdown
	};
})();

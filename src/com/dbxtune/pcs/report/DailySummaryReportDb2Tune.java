/*******************************************************************************
 * Copyright (C) 2010-2027 Goran Schwarz
 * 
 * This file is part of DbxTune
 * DbxTune is a family of sub-products *Tune, hence the Dbx
 * Here are some of the tools: AseTune, IqTune, RsTune, RaxTune, HanaTune, 
 *          SqlServerTune, PostgresTune, MySqlTune, MariaDbTune, Db2Tune, ...
 * 
 * DbxTune is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 * 
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.pcs.report;

import com.dbxtune.pcs.report.content.DbmsConfigIssues;
import com.dbxtune.pcs.report.content.db2.Db2Backups;
import com.dbxtune.pcs.report.content.db2.Db2ChattyStatements;
import com.dbxtune.pcs.report.content.db2.Db2Deadlocks;
import com.dbxtune.pcs.report.content.db2.Db2ErrorLog;
import com.dbxtune.pcs.report.content.db2.Db2Hadr;
import com.dbxtune.pcs.report.content.db2.Db2LoadOverview;
import com.dbxtune.pcs.report.content.db2.Db2LongRunningStmnts;
import com.dbxtune.pcs.report.content.db2.Db2Memory;
import com.dbxtune.pcs.report.content.db2.Db2SpaceOverview;
import com.dbxtune.pcs.report.content.db2.Db2TableSize;
import com.dbxtune.pcs.report.content.db2.Db2TimeSpent;
import com.dbxtune.pcs.report.content.db2.Db2TopSql;
import com.dbxtune.pcs.report.content.db2.Db2TopTableAccess;
import com.dbxtune.pcs.report.content.db2.Db2TransactionLog;
import com.dbxtune.pcs.report.content.os.CmOsNwInfoOverview;
import com.dbxtune.pcs.report.content.os.OsCpuUsageOverview;
import com.dbxtune.pcs.report.content.os.OsIoStatOverview;
import com.dbxtune.pcs.report.content.os.OsIoStatSlowIo;
import com.dbxtune.pcs.report.content.os.OsSpaceUsageOverview;

public class DailySummaryReportDb2Tune
extends DailySummaryReportDefault
{
	@Override
	public void addReportEntries()
	{
		// Add the Alarms Active/History
		super.addReportEntries();

		// Load / CPU / Time Spent
		addReportEntry( new Db2LoadOverview(this)      );
		addReportEntry( new OsCpuUsageOverview(this)   );
		addReportEntry( new Db2TimeSpent(this)         );

		// SQL, Tables, Long Running and Blocking
		addReportEntry( new Db2TopSql(this, Db2TopSql.ReportType.OVERVIEW      ) );   // the share of all statements' time, rows...: links to the sections below
		addReportEntry( new Db2TopSql(this, Db2TopSql.ReportType.STMT_TIME     ) );   // one section per measure (as SQL Server, ASE, Postgres, Oracle and MySQL)
		addReportEntry( new Db2TopSql(this, Db2TopSql.ReportType.CPU_TIME      ) );
		addReportEntry( new Db2TopSql(this, Db2TopSql.ReportType.ROWS_READ     ) );
		addReportEntry( new Db2TopSql(this, Db2TopSql.ReportType.PHYSICAL_READS) );
		addReportEntry( new Db2TopSql(this, Db2TopSql.ReportType.LOCK_WAIT     ) );
		addReportEntry( new Db2TopSql(this, Db2TopSql.ReportType.EXECUTIONS    ) );
		addReportEntry( new Db2ChattyStatements(this)  );
		addReportEntry( new Db2TopTableAccess(this)    );
		addReportEntry( new Db2LongRunningStmnts(this) );

		// Transaction Log, Deadlocks, Error Log, HADR and Backups
		addReportEntry( new Db2TransactionLog(this)    );
		addReportEntry( new Db2Deadlocks(this)         );
		addReportEntry( new Db2ErrorLog(this)          );
		addReportEntry( new Db2Hadr(this)              );
		addReportEntry( new Db2Backups(this)           );

		// Space, Memory, Disk IO Activity
		addReportEntry( new Db2SpaceOverview(this)     );
		addReportEntry( new Db2TableSize(this)         );
		addReportEntry( new Db2Memory(this)            );
		addReportEntry( new OsSpaceUsageOverview(this) );
		addReportEntry( new OsIoStatOverview(this)     );
		addReportEntry( new OsIoStatSlowIo(this)       );

		// Network Activity
		addReportEntry( new CmOsNwInfoOverview(this)   );

		// Configuration
		addReportEntry( new DbmsConfigIssues(this)     );
	}
}

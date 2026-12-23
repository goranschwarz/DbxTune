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
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * DbxTune is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with DbxTune.  If not, see <http://www.gnu.org/licenses/>.
 ******************************************************************************/
package com.dbxtune.cm;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import com.dbxtune.cm.CmSummaryAbstract.ServerRole;

/** The role text of each DBMS. A text we do not know must never be STANDBY: then the backup checks go silent */
public class ServerRoleTest
{
	@Test
	public void oracle()
	{
		assertEquals(ServerRole.PRIMARY, com.dbxtune.cm.oracle.CmSummary.toServerRole("PRIMARY"));
		for (String str : new String[] {"PHYSICAL STANDBY", "LOGICAL STANDBY", "SNAPSHOT STANDBY", "FAR SYNC"})
			assertEquals(str, ServerRole.STANDBY, com.dbxtune.cm.oracle.CmSummary.toServerRole(str));
		assertEquals(ServerRole.UNKNOWN, com.dbxtune.cm.oracle.CmSummary.toServerRole(null));
		assertEquals(ServerRole.UNKNOWN, com.dbxtune.cm.oracle.CmSummary.toServerRole(" "));
		assertEquals(ServerRole.UNKNOWN, com.dbxtune.cm.oracle.CmSummary.toServerRole("SOMETHING NEW"));
	}

	@Test
	public void db2()
	{
		assertEquals(ServerRole.STANDALONE, com.dbxtune.cm.db2.CmSummary.toServerRole("STANDARD"));
		assertEquals(ServerRole.PRIMARY   , com.dbxtune.cm.db2.CmSummary.toServerRole("PRIMARY"));
		assertEquals(ServerRole.STANDBY   , com.dbxtune.cm.db2.CmSummary.toServerRole("STANDBY"));
		assertEquals(ServerRole.UNKNOWN   , com.dbxtune.cm.db2.CmSummary.toServerRole(null));
	}

	@Test
	public void ase()
	{
		assertEquals(ServerRole.PRIMARY   , com.dbxtune.cm.ase.CmSummary.toServerRole("Primary"));
		assertEquals(ServerRole.STANDBY   , com.dbxtune.cm.ase.CmSummary.toServerRole("Standby"));
		assertEquals(ServerRole.STANDALONE, com.dbxtune.cm.ase.CmSummary.toServerRole("No HADR"));
		assertEquals(ServerRole.STANDALONE, com.dbxtune.cm.ase.CmSummary.toServerRole("Not Supported"));
		assertEquals(ServerRole.UNKNOWN   , com.dbxtune.cm.ase.CmSummary.toServerRole("Unreachable"));
		assertEquals(ServerRole.UNKNOWN   , com.dbxtune.cm.ase.CmSummary.toServerRole("Starting"));
		assertEquals(ServerRole.UNKNOWN   , com.dbxtune.cm.ase.CmSummary.toServerRole(null));
	}
}

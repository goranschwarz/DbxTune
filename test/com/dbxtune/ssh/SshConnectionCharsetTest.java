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
package com.dbxtune.ssh;

import java.lang.reflect.Field;

import com.jcraft.jsch.JSch;

/**
 * SshConnection: the Linux charset detection in getOsInfo(), with canned answers instead of a real SSH connection.
 * <p>
 * Run: java -cp ... com.dbxtune.ssh.SshConnectionCharsetTest
 */
public class SshConnectionCharsetTest
{
	private static int _checks = 0;

	private static void check(String lang, String expected) throws Exception
	{
		SshConnection conn = new SshConnection("dummy", "dummy", "dummy")
		{
			@Override
			public synchronized String execCommandOutputAsStr(String command)
			{
				if (command.equals("uname"))      return "Linux";
				if (command.startsWith("echo $")) return lang;
				throw new AssertionError("unexpected command: " + command);
			}
		};

		// getOsInfo() only checks that there is a session, it's never connected
		Field f = SshConnection.class.getDeclaredField("_conn");
		f.setAccessible(true);
		f.set(conn, new JSch().getSession("dummy", "dummy"));

		conn.getOsInfo();
		_checks++;
		if (!expected.equals(conn.getOsCharset()))
			throw new AssertionError("lang '" + lang + "': expected <" + expected + "> but was <" + conn.getOsCharset() + ">");
	}

	public static void main(String[] args) throws Exception
	{
		check("en_US.UTF-8"           , "UTF-8");
		check("sv_SE.ISO-8859-1"      , "ISO-8859-1");
		check("sv_SE.ISO-8859-15@euro", "ISO-8859-15");
		check("C.UTF-8"               , "UTF-8");
		check(""                      , "UTF-8");
		check("C"                     , "UTF-8");
		check("POSIX"                 , "UTF-8");
		check("en_US"                 , "UTF-8");
		check("sv_SE@euro"            , "UTF-8");

		System.out.println("OK, " + _checks + " checks");
	}
}

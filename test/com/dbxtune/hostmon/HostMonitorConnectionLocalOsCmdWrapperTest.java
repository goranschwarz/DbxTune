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
package com.dbxtune.hostmon;

import java.io.File;
import java.util.HashMap;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * HostMonitorConnectionLocalOsCmdWrapper: getOsName(), getOsCharset() and execCommandOutputAsStr() must return with a wrapper command
 * (they used to call each other forever), and the output must be decoded with the detected charset.
 * <p>
 * The wrapper command is the class FakeShell (below), which answers the command in the env variable HOSTMON_CMD.
 * <p>
 * Run: java -cp ... com.dbxtune.hostmon.HostMonitorConnectionLocalOsCmdWrapperTest ["a real wrapper command" expectedOsName expectedCharset]
 */
public class HostMonitorConnectionLocalOsCmdWrapperTest
{
	private static final int TIMEOUT_SEC = 20;
	private static int _checks = 0;

	private static void assertEquals(Object expected, Object actual, String what)
	{
		_checks++;
		if (!Objects.equals(expected, actual))
			throw new AssertionError(what + ": expected <" + expected + "> but was <" + actual + ">");
	}

	/** Every call has a time limit, since the error was an endless loop */
	private static <T> T timed(String what, Callable<T> call) throws Exception
	{
		ExecutorService exec = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
		try
		{
			return exec.submit(call).get(TIMEOUT_SEC, TimeUnit.SECONDS);
		}
		catch (java.util.concurrent.TimeoutException ex)
		{
			throw new AssertionError(what + ": did not return within " + TIMEOUT_SEC + " seconds");
		}
		finally
		{
			exec.shutdownNow();
		}
	}

	private static HostMonitorConnection connect(String wrapperCmd)
	{
		return new HostMonitorConnectionLocalOsCmdWrapper(true, wrapperCmd, new HashMap<>());
	}

	private static String fakeShell(String osName, String lang, String codepage)
	{
		String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
		String cp   = System.getProperty("java.class.path").split(File.pathSeparator)[0]; // the test classes must be first in the class path
		return "\"" + java + "\" -cp \"" + new File(cp).getAbsolutePath() + "\" " + FakeShell.class.getName() + " " + osName + " " + lang + " " + codepage;
	}

	/** Each method is the first call on a new connection, so nothing is cached */
	private static void check(String wrapperCmd, String osName, String charset, String cmd, String expectedOutput) throws Exception
	{
		String what = osName + "/" + charset;
		assertEquals(osName        , timed(what + " getOsName()"             , () -> connect(wrapperCmd).getOsName())                , what + " getOsName()");
		assertEquals(charset       , timed(what + " getOsCharset()"          , () -> connect(wrapperCmd).getOsCharset())             , what + " getOsCharset()");
		assertEquals(expectedOutput, timed(what + " execCommandOutputAsStr()", () -> connect(wrapperCmd).execCommandOutputAsStr(cmd)), what + " execCommandOutputAsStr()");
	}

	//------------------------------------------------------------------------------------------
	public void testFakeShells() throws Exception
	{
		// 'text' answers 'a-ring' in the charset of the fake OS, so a wrong charset gives another string
		check(fakeShell("Linux"      , "en_US.UTF-8"     , "-"    ), "Linux"      , "UTF-8"     , "text", "\u00e5");
		check(fakeShell("Linux"      , "sv_SE.ISO-8859-1", "-"    ), "Linux"      , "ISO-8859-1", "text", "\u00e5");
		check(fakeShell("Linux"      , "-"               , "-"    ), "Linux"      , "UTF-8"     , "text", "\u00e5");
		// No charset in the variable -> UTF-8
		check(fakeShell("Linux"      , "C"               , "-"    ), "Linux"      , "UTF-8"     , "text", "\u00e5");
		check(fakeShell("Linux"      , "POSIX"           , "-"    ), "Linux"      , "UTF-8"     , "text", "\u00e5");
		check(fakeShell("Linux"      , "en_US"           , "-"    ), "Linux"      , "UTF-8"     , "text", "\u00e5");
		check(fakeShell("Linux"      , "sv_SE.ISO-8859-15@euro", "-"), "Linux"    , "ISO-8859-15", "text", "\u00e5");
		check(fakeShell("SunOS"      , "-"               , "-"    ), "SunOS"      , "ISO-8859-1", "text", "\u00e5");
		check(fakeShell("Windows-CMD", "-"               , "437"  ), "Windows-CMD", "IBM437"    , "text", "\u00e5");
		check(fakeShell("Windows-CMD", "-"               , "65001"), "Windows-CMD", "UTF-8"     , "text", "\u00e5");
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			if (args.length == 3)
				check(args[0], args[1], args[2], "echo hello", "hello");
			else
				new HostMonitorConnectionLocalOsCmdWrapperTest().testFakeShells();

			System.out.println("OK, " + _checks + " checks");
			System.exit(0);
		}
		catch (Throwable ex)
		{
			ex.printStackTrace();
			System.exit(1); // also stops a call that is still looping
		}
	}
}

/** Started as a process of its own, with only the test classes in the class path: args = osName, lang, codepage ("-" = not set) */
class FakeShell
{
	public static void main(String[] args) throws Exception
	{
		String osName   = args[0];
		String lang     = args[1];
		String codepage = args[2];

		String cmd     = System.getenv("HOSTMON_CMD");
		String charset = "UTF-8";
		if (lang.contains("ISO-8859-1") || osName.equals("SunOS")) charset = "ISO-8859-1";
		if (codepage.equals("437"))                                charset = "IBM437";

		String answer = "unexpected command: " + cmd;
		if (cmd.equals("uname"))      answer = osName;
		if (cmd.startsWith("echo $")) answer = lang.equals("-") ? "" : lang;
		if (cmd.equals("chcp"))       answer = "Active code page: " + codepage;
		if (cmd.equals("text"))       answer = "\u00e5";

		System.out.write((answer + "\n").getBytes(charset));
		System.out.flush();
	}
}

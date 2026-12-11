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
package com.dbxtune.cache;

import com.dbxtune.utils.Configuration;

/**
 * CLI test for {@link ExecPlanCache#propKey(String)}: property names from before the XmlPlanCache* -&gt; ExecPlanCache* rename
 * are still honoured.
 */
public class ExecPlanCachePropKeyTest
{
	private static int _passed = 0;
	private static int _failed = 0;

	public static void main(String[] args)
	{
		Configuration conf = new Configuration();
		Configuration.setInstance(Configuration.SYSTEM_CONF, conf);
		Configuration.setSearchOrder(Configuration.SYSTEM_CONF);

		String newKey = ExecPlanCachePostgres.PROPKEY_planShapes_maxPerQueryId;
		String oldKey = "XmlPlanCachePostgres.planShapes.maxPerQueryId";
		int    def    = ExecPlanCachePostgres.DEFAULT_planShapes_maxPerQueryId;

		check("nothing set -> default",      def, read(newKey, def));

		conf.setProperty(oldKey, "7");
		check("only old key set -> old",       7, read(newKey, def));

		conf.setProperty(newKey, "9");
		check("both set -> new",               9, read(newKey, def));

		conf.remove(oldKey);
		check("only new key set -> new",       9, read(newKey, def));

		conf.remove(newKey);
		conf.setProperty("CounterCollectorThreadNoGui.on.memoryUsageLow.XmlPlanCache.clean", "false");
		check("old name in the middle of the key", false, Configuration.getCombinedConfiguration().getBooleanProperty(ExecPlanCache.propKey("CounterCollectorThreadNoGui.on.memoryUsageLow.ExecPlanCache.clean"), true));

		System.out.println("ExecPlanCachePropKeyTest: passed=" + _passed + ", failed=" + _failed);
		System.exit(_failed == 0 ? 0 : 1);
	}

	/** Same way the plan cache classes read their properties */
	private static int read(String key, int def)
	{
		return Configuration.getCombinedConfiguration().getIntProperty(ExecPlanCache.propKey(key), def);
	}

	private static void check(String name, Object expected, Object actual)
	{
		boolean ok = expected.equals(actual);
		if (ok) _passed++; else _failed++;
		System.out.println((ok ? "OK   " : "FAIL ") + name + " (expected=" + expected + ", actual=" + actual + ")");
	}
}

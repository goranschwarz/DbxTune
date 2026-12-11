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

import java.util.LinkedHashMap;
import java.util.Map;

import com.dbxtune.sql.conn.DbxConnection;
import com.dbxtune.sql.showplan.postgres.PgPlanShape;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.ConnectionProvider;

/**
 * CLI test for {@link ExecPlanCachePostgres#storePlanPerShape(String, String, String)} with an in-memory MonDdlStorage.
 * <p>
 * The fake storage can delay "stored" (like the real asynchronous writer) to check that a second plan
 * arriving before the first is written is not stored twice under the plain key.
 */
public class ExecPlanCachePostgresShapeTest
{
	private static int _passed = 0;
	private static int _failed = 0;

	/** In-memory MonDdlStorage: 'written' is what isPlanStored() sees, 'queued' is everything storePlan() got */
	static class FakeDdl implements ExecPlanCachePostgres.DdlStorageBridge
	{
		final Map<String, String> queued  = new LinkedHashMap<>();
		final Map<String, String> written = new LinkedHashMap<>();
		boolean writeAtOnce = true;

		@Override public boolean isPlanStored(String key)                 { return written.containsKey(key); }
		@Override public String  readPlan(String key)                     { return written.get(key); }
		@Override public void    storePlan(String key, String src, String plan)
		{
			queued.put(key, src + "|" + plan);
			if (writeAtOnce)
				written.put(key, plan);
		}
		void flush() { for (Map.Entry<String, String> e : queued.entrySet()) written.put(e.getKey(), e.getValue().substring(e.getValue().indexOf('|') + 1)); }
	}

	public static void main(String[] args)
	{
		ConnectionProvider noConn = new ConnectionProvider()
		{
			@Override public DbxConnection getNewConnection(String appname) { throw new AssertionError("no PG connection expected"); }
			@Override public DbxConnection getConnection()                  { throw new AssertionError("no PG connection expected"); }
		};

		String seq1 = plan("Seq Scan",   null,       1.0);
		String seq2 = plan("Seq Scan",   null,       999.0);  // same shape, other numbers
		String idx  = plan("Index Scan", "orders_pk", 1.0);
		String bmp  = plan("Bitmap Heap Scan", null,  1.0);
		String shapeIdx = PgPlanShape.shapeHash(idx);

		// 1. first plan -> plain key; same shape again -> nothing; new shape -> queryId_<shape>
		{
			FakeDdl ddl = new FakeDdl();
			ExecPlanCachePostgres c = new ExecPlanCachePostgres(noConn);
			c.setDdlStorageBridge(ddl);

			assertTrue("first plan stored",                   c.storePlanPerShape("123", "GcpQueryInsights", seq1));
			assertTrue("first plan under the plain key",      ddl.queued.containsKey("123"));
			assertTrue("same shape (other numbers) skipped", !c.storePlanPerShape("123", "GcpQueryInsights", seq2));
			assertTrue("new shape stored",                    c.storePlanPerShape("123", "GcpQueryInsights", idx));
			assertTrue("new shape under queryId_<shape>",     ddl.queued.containsKey("123_" + shapeIdx));
			assertTrue("new shape again skipped",            !c.storePlanPerShape("123", "GcpQueryInsights", idx));
			assertTrue("2 rows stored", ddl.queued.size() == 2);
			assertTrue("NewShapesStored counter = 1", c.getStatNewShapesStored() == 1);
		}

		// 2. asynchronous writer: the second plan comes before the first is written
		{
			FakeDdl ddl = new FakeDdl();
			ddl.writeAtOnce = false;
			ExecPlanCachePostgres c = new ExecPlanCachePostgres(noConn);
			c.setDdlStorageBridge(ddl);

			c.storePlanPerShape("456", "CmErrorLog", "duration: 5.1 ms  plan:\n" + seq1);
			assertTrue("async: same shape not stored twice", !c.storePlanPerShape("456", "CmErrorLog", "duration: 9.9 ms  plan:\n" + seq2));
			assertTrue("async: new shape -> shape key",       c.storePlanPerShape("456", "CmErrorLog", "duration: 1.0 ms  plan:\n" + idx));
			assertTrue("async: plain key queued once, shape key once", ddl.queued.size() == 2 && ddl.queued.containsKey("456") && ddl.queued.containsKey("456_" + shapeIdx));
		}

		// 3. after a restart (new cache, storage already has the plain plan): the stored shape is learned, not stored again
		{
			FakeDdl ddl = new FakeDdl();
			ddl.written.put("789", seq1);
			ExecPlanCachePostgres c = new ExecPlanCachePostgres(noConn);
			c.setDdlStorageBridge(ddl);

			assertTrue("restart: shape of the stored plain plan is known", !c.storePlanPerShape("789", "GcpQueryInsights", seq2));
			assertTrue("restart: other shape stored",                       c.storePlanPerShape("789", "GcpQueryInsights", idx));
		}

		// 4. cap: max 2 shapes per query_id
		{
			Configuration conf = Configuration.getInstance(Configuration.SYSTEM_CONF);
			if (conf == null)
			{
				conf = new Configuration();
				Configuration.setInstance(Configuration.SYSTEM_CONF, conf);
			}
			conf.setProperty(ExecPlanCachePostgres.PROPKEY_planShapes_maxPerQueryId, "2");
			try
			{
				FakeDdl ddl = new FakeDdl();
				ExecPlanCachePostgres c = new ExecPlanCachePostgres(noConn);
				c.setDdlStorageBridge(ddl);

				c.storePlanPerShape("999", "GcpQueryInsights", seq1);
				c.storePlanPerShape("999", "GcpQueryInsights", idx);
				assertTrue("cap: third shape not stored", !c.storePlanPerShape("999", "GcpQueryInsights", bmp));
				assertTrue("cap: 2 rows", ddl.queued.size() == 2);
			}
			finally
			{
				conf.remove(ExecPlanCachePostgres.PROPKEY_planShapes_maxPerQueryId);
			}
		}

		// 5. not a plan: first one stored under the plain key (old behaviour), nothing else
		{
			FakeDdl ddl = new FakeDdl();
			ExecPlanCachePostgres c = new ExecPlanCachePostgres(noConn);
			c.setDdlStorageBridge(ddl);
			assertTrue("no-plan text: first stored",      c.storePlanPerShape("555", "X", "some text without a plan"));
			assertTrue("no-plan text: second not stored", !c.storePlanPerShape("555", "X", "other text without a plan"));
		}

		System.out.println("");
		System.out.println("ExecPlanCachePostgresShapeTest: passed=" + _passed + ", failed=" + _failed);
		System.exit(_failed == 0 ? 0 : 1);
	}

	private static void assertTrue(String name, boolean ok)
	{
		if (ok) { _passed++; System.out.println("PASS: " + name); }
		else    { _failed++; System.out.println("FAIL: " + name); }
	}

	private static String plan(String scanType, String index, double cost)
	{
		return "{ \"Query Text\": \"select * from orders where id = $1\", \"Plan\": { \"Node Type\": \"" + scanType + "\", "
			+ (index != null ? "\"Index Name\": \"" + index + "\", " : "")
			+ "\"Relation Name\": \"orders\", \"Alias\": \"orders\", \"Total Cost\": " + cost + ", \"Plan Rows\": " + (int) cost + " } }";
	}
}

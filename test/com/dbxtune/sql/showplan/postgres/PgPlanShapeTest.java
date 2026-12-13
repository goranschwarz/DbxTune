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
package com.dbxtune.sql.showplan.postgres;

/**
 * CLI test for {@link PgPlanShape} (self-contained main(), like the other tests in test/).
 */
public class PgPlanShapeTest
{
	private static int _passed = 0;
	private static int _failed = 0;

	public static void main(String[] args)
	{
		check("same plan, other numbers -> same hash",
			PgPlanShape.shapeHash(hashJoin("Seq Scan", null, "orders", 10.5, 0.123)),
			PgPlanShape.shapeHash(hashJoin("Seq Scan", null, "orders", 99999.0, 2345.6)), true);

		check("seq scan vs index scan -> other hash",
			PgPlanShape.shapeHash(hashJoin("Seq Scan",   null,             "orders", 1, 1)),
			PgPlanShape.shapeHash(hashJoin("Index Scan", "orders_pk_idx", "orders", 1, 1)), false);

		check("join order swapped -> other hash",
			PgPlanShape.shapeHash(join("customer", "orders")),
			PgPlanShape.shapeHash(join("orders", "customer")), false);

		check("Append: 3 partitions vs 2 partitions (same scan) -> same hash",
			PgPlanShape.shapeHash(append("Seq Scan", "Seq Scan", "Seq Scan")),
			PgPlanShape.shapeHash(append("Seq Scan", "Seq Scan")), true);

		check("Append: a partition scanned another way -> other hash",
			PgPlanShape.shapeHash(append("Seq Scan", "Seq Scan")),
			PgPlanShape.shapeHash(append("Seq Scan", "Index Scan")), false);

		String json = hashJoin("Seq Scan", null, "orders", 1, 1);
		check("auto_explain JSON message == plain JSON",
			PgPlanShape.shapeHash("duration: 11011.113 ms  plan:\n" + json),
			PgPlanShape.shapeHash(json), true);

		check("EXPLAIN array form == object form",
			PgPlanShape.shapeHash("[" + json + "]"),
			PgPlanShape.shapeHash(json), true);

		check("text plan, other numbers -> same hash",
			PgPlanShape.shapeHash(textPlan("Seq Scan on orders o", 12.3, "0.010..5.123")),
			PgPlanShape.shapeHash(textPlan("Seq Scan on orders o", 987.6, "1.000..99.0")), true);

		check("text plan, seq vs index scan -> other hash",
			PgPlanShape.shapeHash(textPlan("Seq Scan on orders o", 1, "1..2")),
			PgPlanShape.shapeHash(textPlan("Index Scan using orders_pk on orders o", 1, "1..2")), false);

		check("text plan with '{' in Query Text is read as text",
			PgPlanShape.shapeHash("duration: 1.0 ms  plan:\nQuery Text: select '{' from t\n" + textPlan("Seq Scan on orders o", 1, "1..2")),
			PgPlanShape.shapeHash(textPlan("Seq Scan on orders o", 1, "1..2")), true);

		String h = PgPlanShape.shapeHash(json);
		assertTrue("hash is " + PgPlanShape.HASH_LENGTH + " hex chars", h != null && h.matches("[0-9a-f]{" + PgPlanShape.HASH_LENGTH + "}"));
		assertTrue("no plan -> null", PgPlanShape.shapeHash("duration: 1.0 ms  statement: select 1") == null);
		assertTrue("null -> null",    PgPlanShape.shapeHash(null) == null);

		System.out.println("");
		System.out.println("PgPlanShapeTest: passed=" + _passed + ", failed=" + _failed);
		System.exit(_failed == 0 ? 0 : 1);
	}

	private static void check(String name, String h1, String h2, boolean expectEqual)
	{
		boolean ok = h1 != null && h2 != null && (h1.equals(h2) == expectEqual);
		assertTrue(name + " [" + h1 + " / " + h2 + "]", ok);
	}

	private static void assertTrue(String name, boolean ok)
	{
		if (ok) { _passed++; System.out.println("PASS: " + name); }
		else    { _failed++; System.out.println("FAIL: " + name); }
	}

	private static String scan(String nodeType, String index, String table, double cost, double time)
	{
		return "{ \"Node Type\": \"" + nodeType + "\", \"Parent Relationship\": \"Outer\", "
			+ (index != null ? "\"Index Name\": \"" + index + "\", " : "")
			+ "\"Relation Name\": \"" + table + "\", \"Schema\": \"public\", \"Alias\": \"" + table.charAt(0) + "\", "
			+ "\"Startup Cost\": 0.0, \"Total Cost\": " + cost + ", \"Plan Rows\": " + (int) (cost * 3) + ", "
			+ "\"Actual Total Time\": " + time + ", \"Shared Hit Blocks\": " + (int) (time * 7) + " }";
	}

	private static String hashJoin(String scanType, String index, String table, double cost, double time)
	{
		return "{ \"Query Text\": \"select ...\", \"Plan\": { \"Node Type\": \"Hash Join\", \"Join Type\": \"Inner\", "
			+ "\"Total Cost\": " + (cost * 2) + ", \"Hash Cond\": \"(o.cid = c.id)\", \"Plans\": [ "
			+ scan(scanType, index, table, cost, time) + ", "
			+ "{ \"Node Type\": \"Hash\", \"Parent Relationship\": \"Inner\", \"Hash Buckets\": " + (int) (cost * 10) + ", \"Plans\": [ "
			+ scan("Seq Scan", null, "customer", cost, time) + " ] } ] }, \"Execution Time\": " + time + " }";
	}

	private static String join(String outer, String inner)
	{
		return "{ \"Plan\": { \"Node Type\": \"Nested Loop\", \"Join Type\": \"Inner\", \"Plans\": [ "
			+ scan("Seq Scan", null, outer, 1, 1) + ", " + scan("Seq Scan", null, inner, 1, 1) + " ] } }";
	}

	private static String append(String... scanTypes)
	{
		StringBuilder sb = new StringBuilder("{ \"Plan\": { \"Node Type\": \"Append\", \"Subplans Removed\": " + (5 - scanTypes.length) + ", \"Plans\": [ ");
		for (int i = 0; i < scanTypes.length; i++)
		{
			if (i > 0) sb.append(", ");
			sb.append(scan(scanTypes[i], scanTypes[i].startsWith("Index") ? "orders_p" + i + "_idx" : null, "orders_p" + i, i + 1, i + 1));
		}
		return sb.append(" ] } }").toString();
	}

	private static String textPlan(String scanLine, double cost, String actual)
	{
		return "Hash Join  (cost=" + cost + ".." + (cost * 2) + " rows=10 width=4) (actual time=" + actual + " rows=1 loops=1)\n"
			+ "  Hash Cond: (o.cid = c.id)\n"
			+ "  ->  " + scanLine + "  (cost=0.00.." + cost + " rows=100 width=4) (actual time=" + actual + " rows=5 loops=1)\n"
			+ "        Filter: (o.amount > 100)\n"
			+ "  ->  Hash  (cost=1.00..1.00 rows=10 width=4) (actual time=" + actual + " rows=10 loops=1)\n"
			+ "        ->  Seq Scan on customer c  (cost=0.00..1.00 rows=10 width=4) (actual time=" + actual + " rows=10 loops=1)\n";
	}
}

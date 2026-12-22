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
package com.dbxtune.tools.sqlw.msg;

import com.dbxtune.utils.ColorUtils;

/**
 * Db2: the plan of an EXPLAIN statement, read from the explain tables (as the JSON of Db2ExplainUtils).
 * SQL Window shows a button after it, which opens the plan in the browser plan viewer.
 */
public class JDb2ExplainMessage
extends JAseMessage
{
	private static final long serialVersionUID = 1L;

	private final String _planJson;

	public JDb2ExplainMessage(String planJson, String originSql)
	{
		super("Db2 EXPLAIN: the plan was read from the explain tables.", originSql);
		_planJson = planJson;

		setForeground(ColorUtils.VERY_DARK_BLUE);
	}

	public String getPlanJson() { return _planJson; }
}

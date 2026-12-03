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

/**
 * @author <a href="mailto:goran_schwarz@hotmail.com">Goran Schwarz</a>
 */
package com.dbxtune.pcs;

/**
 * Unchecked signal thrown by an {@link IPersistWriter} when a severe or
 * connection-level storage failure occurs (for example: storage database out of
 * disk space, shutdown in progress, or storage connection closed) and the
 * current sample must be aborted for this writer rather than continuing with
 * remaining CounterModels.
 * <p>
 * Single-CM non-severe failures (such as a bad CREATE TABLE DDL or a per-CM
 * RuntimeException) must NOT throw this exception so remaining CounterModels
 * and MonSessionSamples continue to be persisted.
 */
public class PersistWriterSevereException
extends RuntimeException
{
	private static final long serialVersionUID = 1L;

	public PersistWriterSevereException(String message)
	{
		super(message);
	}

	public PersistWriterSevereException(String message, Throwable cause)
	{
		super(message, cause);
	}
}

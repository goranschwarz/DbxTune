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
package com.dbxtune.utils.propdoc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Describes a property key (the value of the annotated <code>String</code> constant).
 * <p>
 * Put it on a <code>PROPKEY_xxx</code> constant:
 * <pre>
 * &#64;PropDoc(desc = "Seconds between each sample", unit = "seconds")
 * public static final String PROPKEY_sampleTime = "offline.sampleTime";
 * public static final int    DEFAULT_sampleTime = 30;
 * </pre>
 * The annotation does nothing at runtime. {@link PropDocProcessor} reads it while <code>javac</code> runs and writes the
 * entry (with the value of the matching <code>DEFAULT_xxx</code> constant) to <code>META-INF/dbxtune/propdoc.jsonl</code>
 * in the class output, which the runtime class <code>PropertyCatalog</code> reads.
 * <p>
 * A <code>PROPKEY_xxx</code> constant that is <b>not</b> annotated is listed as "undocumented" (INTERNAL: never shown, but its
 * <code>DEFAULT_xxx</code> is known, and the coverage report lists it as missing a description).
 * <p>
 * On a <b>class</b>: applies to the class's <code>PROPKEY_xxx</code> constants without their own annotation. Typically
 * <code>&#64;PropDoc(level = Level.UI_STATE, desc = "SQL Window: saved GUI settings")</code> on a Swing class.
 * <p>
 * Repeatable: a "part" constant used under several prefixes gets one annotation per prefix (each with its own <code>prefix</code> or <code>key</code>).
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.FIELD, ElementType.TYPE})
@Repeatable(PropDocs.class)
public @interface PropDoc
{
	/** Who should see it */
	enum Level
	{
		/** Shown in the UI and in the docs */
		PUBLIC,
		/** Shown, but marked as an expert / tuning setting */
		ADVANCED,
		/** Never exported with its description (only the key is listed, so the coverage report knows it is handled) */
		INTERNAL,
		/** Saved GUI state (window sizes, last used file, ...): never shown */
		UI_STATE
	}

	/** What kind of setting it is */
	enum Kind
	{
		/** A key in a .conf / .properties file (the default) */
		PROPERTY,
		/** A JVM system property: <code>-Dkey=value</code> */
		SYSTEM_PROPERTY,
		/** An environment variable */
		ENV,
		/** A command line switch that is kept as a property (<code>cmdLine.xxx</code>) */
		CMDLINE
	}

	/** One or two sentences, plain text. <code>`backticks`</code> are shown as code in the web UI. */
	String desc();

	Level level() default Level.PUBLIC;

	Kind kind() default Kind.PROPERTY;

	/** A password, token or similar: the UI masks the value */
	boolean sensitive() default false;

	/** seconds, ms, MB, rows, ... */
	String unit() default "";

	/** Date (YYYY-MM-DD) the key was added. Normally empty: the date then comes from the git history (propdoc_since.properties) */
	String since() default "";

	/** The value is only read at start */
	boolean restartRequired() default false;

	/** Other keys that belong with this one */
	String[] related() default {};

	/** An old key that is still read, but should not be used any more (the docs and the UI say so, the .conf editor marks it) */
	boolean deprecated() default false;

	/** The key to use instead (implies {@link #deprecated()}) */
	String replacedBy() default "";

	/**
	 * The full key, when the constant's value is not the key (or the field is not a String constant).<br>
	 * May hold placeholders: <code>&lt;CM_NAME&gt;</code>, <code>&lt;COL_NAME&gt;</code>, <code>&lt;SRV_NAME&gt;</code>, <code>&lt;NAME&gt;</code>, ...
	 */
	String key() default "";

	/** Put before the constant's value, for "part" keys. Example: <code>"&lt;CM_NAME&gt;."</code> for <code>PROPKEY_postponeTime = "postponeTime"</code> */
	String prefix() default "";

	/**
	 * Tools that use the key: ase, sqlserver, postgres, oracle, mysql, db2, hana, iq, rs, rax, central.<br>
	 * Empty = taken from the package (<code>com.dbxtune.cm.sqlserver</code> = sqlserver, <code>com.dbxtune.central</code> = central), otherwise all tools.
	 */
	String[] tools() default {};
}

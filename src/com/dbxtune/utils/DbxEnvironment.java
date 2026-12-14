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
package com.dbxtune.utils;

import com.dbxtune.utils.propdoc.PropDoc;
import com.dbxtune.utils.propdoc.PropDoc.Kind;
import com.dbxtune.utils.propdoc.PropDoc.Level;

/**
 * The names of DbxTune's own environment variables and JVM system properties (<code>-Dname=value</code>), with what they mean.
 * <p>
 * Read them with <code>System.getenv(DbxEnvironment.DBXTUNE_HOME)</code> / <code>System.getProperty(DbxEnvironment.DBXTUNE_SAVE_DIR)</code>.
 * Most DBXTUNE_* names are environment variables that the start scripts (bin/*.bat, bin/*.sh) pass on to Java as <code>-D</code> properties.
 */
public class DbxEnvironment
{
	//---------------------------------------------------------------------
	// Directories: a collector / the GUI
	//---------------------------------------------------------------------
	@PropDoc(kind = Kind.ENV, restartRequired = true, desc = "Where DbxTune is installed (the directory with bin/, lib/ and resources/). Set by the start scripts; also read as a -D property.")
	public static final String DBXTUNE_HOME                = "DBXTUNE_HOME";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, restartRequired = true, desc = "DbxTune's own directory for the user (conf, log, data, info, resources). Default: `${HOME}/.dbxtune`.")
	public static final String DBXTUNE_USER_HOME           = "DBXTUNE_USER_HOME";

	@PropDoc(kind = Kind.ENV, restartRequired = true, desc = "Where the recording databases (H2 files) are saved. Default: `<DBXTUNE_USER_HOME>/data` (DbxCentral: `<DBXTUNE_USER_HOME>/dbxc/data`). Can be used as `${DBXTUNE_SAVE_DIR}` in a JDBC URL.")
	public static final String DBXTUNE_SAVE_DIR            = "DBXTUNE_SAVE_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, restartRequired = true, desc = "Where the log files are written. Default: `<DBXTUNE_USER_HOME>/log` (DbxCentral: `<DBXTUNE_USER_HOME>/dbxc/log`).")
	public static final String DBXTUNE_LOG_DIR             = "DBXTUNE_LOG_DIR";

	@PropDoc(kind = Kind.ENV, restartRequired = true, desc = "Where the configuration files are. Default: `<DBXTUNE_USER_HOME>/conf` (DbxCentral: `<DBXTUNE_USER_HOME>/dbxc/conf`).")
	public static final String DBXTUNE_CONF_DIR            = "DBXTUNE_CONF_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, restartRequired = true, desc = "Where a running collector writes its info file (management port, token), which DbxCentral reads. Default: `<DBXTUNE_USER_HOME>/info`.")
	public static final String DBXTUNE_INFO_DIR            = "DBXTUNE_INFO_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, restartRequired = true, desc = "Where the Daily Summary Reports are saved. Default: `<DBXTUNE_USER_HOME>/dbxc/reports`.")
	public static final String DBXTUNE_REPORTS_DIR         = "DBXTUNE_REPORTS_DIR";

	@PropDoc(kind = Kind.ENV, desc = "A file with JVM parameters (memory and so on) that the start script reads; the GUI can open it for editing. Default: `${HOME}/.dbxtune/.dbxtune_jvm_settings.properties` (SqlWindow: `.sqlw_jvm_settings.properties`).")
	public static final String DBXTUNE_JVM_PARAMETER_FILE  = "DBXTUNE_JVM_PARAMETER_FILE";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, level = Level.ADVANCED, restartRequired = true, desc = "Use this file name instead of the tool's normal configuration file (conf/dbxtune.properties).")
	public static final String CONFIG_FILE_NAME            = "CONFIG_FILE_NAME";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, level = Level.ADVANCED, restartRequired = true, desc = "Use this file name instead of the tool's normal user configuration file.")
	public static final String USER_CONFIG_FILE_NAME       = "USER_CONFIG_FILE_NAME";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, level = Level.ADVANCED, restartRequired = true, desc = "Use this file name instead of the tool's normal file for saved GUI settings (window sizes, last used values).")
	public static final String TMP_CONFIG_FILE_NAME        = "TMP_CONFIG_FILE_NAME";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, restartRequired = true, desc = "Where SqlWindow (sqlw) is installed. Set by the sqlw start script.")
	public static final String SQLW_HOME                   = "SQLW_HOME";

	@PropDoc(kind = Kind.ENV, level = Level.ADVANCED, desc = "SqlWindow: connection properties for a new window that is a clone of another (set when a window is cloned).")
	public static final String SQLW_CLONE_CONNECT_PROPS    = "SQLW_CLONE_CONNECT_PROPS";

	//---------------------------------------------------------------------
	// Directories: DbxCentral (a DBXTUNE_CENTRAL_xxx wins over the DBXTUNE_xxx)
	//---------------------------------------------------------------------
	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", restartRequired = true, desc = "DbxCentral: where the software is (default: DBXTUNE_HOME).")
	public static final String DBXTUNE_CENTRAL_HOME        = "DBXTUNE_CENTRAL_HOME";

	@PropDoc(kind = Kind.ENV, tools = "central", restartRequired = true, desc = "DbxCentral: its base directory (with conf/, data/, log/); used to find DbxCentral's configuration directory.")
	public static final String DBXTUNE_CENTRAL_BASE        = "DBXTUNE_CENTRAL_BASE";

	@PropDoc(kind = Kind.ENV, tools = "central", restartRequired = true, desc = "DbxCentral: where its configuration files are (DBX_CENTRAL.conf, the collectors' .conf files, SERVER_LIST). Default: `<DBXTUNE_USER_HOME>/dbxc/conf`.")
	public static final String DBXTUNE_CENTRAL_CONF_DIR    = "DBXTUNE_CENTRAL_CONF_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", restartRequired = true, desc = "DbxCentral: where its database and the recordings are. Default: DBXTUNE_SAVE_DIR, else `<DBXTUNE_USER_HOME>/dbxc/data`.")
	public static final String DBXTUNE_CENTRAL_SAVE_DIR    = "DBXTUNE_CENTRAL_SAVE_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", level = Level.ADVANCED, restartRequired = true, desc = "DbxCentral: the same as DBXTUNE_CENTRAL_SAVE_DIR (wins over it).")
	public static final String DBXTUNE_DATA_DIR            = "DBXTUNE_DATA_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", level = Level.ADVANCED, restartRequired = true, desc = "DbxCentral: the same as DBXTUNE_CENTRAL_SAVE_DIR (wins over it and DBXTUNE_DATA_DIR).")
	public static final String DBXTUNE_CENTRAL_DATA_DIR    = "DBXTUNE_CENTRAL_DATA_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", restartRequired = true, desc = "DbxCentral: where its log files are. Default: DBXTUNE_LOG_DIR, else `<DBXTUNE_USER_HOME>/dbxc/log`.")
	public static final String DBXTUNE_CENTRAL_LOG_DIR     = "DBXTUNE_CENTRAL_LOG_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", restartRequired = true, desc = "DbxCentral: where it reads the collectors' info files. Default: DBXTUNE_INFO_DIR, else `<DBXTUNE_USER_HOME>/info`.")
	public static final String DBXTUNE_CENTRAL_INFO_DIR    = "DBXTUNE_CENTRAL_INFO_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", level = Level.ADVANCED, restartRequired = true, desc = "DbxCentral: where the web pages are served from. Default: `<DBXTUNE_CENTRAL_HOME>/resources/WebContent`.")
	public static final String DBXTUNE_CENTRAL_WEB_DIR     = "DBXTUNE_CENTRAL_WEB_DIR";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, tools = "central", restartRequired = true, desc = "DbxCentral: where the Daily Summary Reports are saved. Default: DBXTUNE_REPORTS_DIR, else `<DBXTUNE_USER_HOME>/dbxc/reports`.")
	public static final String DBXTUNE_CENTRAL_REPORTS_DIR = "DBXTUNE_CENTRAL_REPORTS_DIR";

	//---------------------------------------------------------------------
	// Sybase / ASE client
	//---------------------------------------------------------------------
	@PropDoc(kind = Kind.ENV, tools = { "ase", "rs", "rax", "iq" }, desc = "Where the Sybase client software is installed (its interfaces file / sql.ini is used to look up server names).")
	public static final String SYBASE                      = "SYBASE";

	@PropDoc(kind = Kind.ENV, tools = { "ase", "rs", "rax", "iq" }, desc = "The default Sybase server name (used when no server is given).")
	public static final String DSQUERY                     = "DSQUERY";

	//---------------------------------------------------------------------
	// Debugging (not published)
	//---------------------------------------------------------------------
	@PropDoc(kind = Kind.SYSTEM_PROPERTY, level = Level.INTERNAL, desc = "Debug: write passwords to the log.")
	public static final String NOGUI_PASSWORD_PRINT        = "nogui.password.print";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, level = Level.INTERNAL, desc = "Debug: print alarm checks.")
	public static final String SEND_ALARM_REQUEST_DEBUG    = "sendAlarmRequest.debug";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, level = Level.INTERNAL, desc = "Debug: print connection details at connect.")
	public static final String DBXCONNECTION_NOGUI_PRINT   = "DbxConnection.connect.nogui.print";

	@PropDoc(kind = Kind.SYSTEM_PROPERTY, level = Level.INTERNAL, desc = "Debug: print the command line arguments at start.")
	public static final String DBXTUNE_PRINT_INPUT_ARGS    = "dbxtune.print.input.args";

	//---------------------------------------------------------------------------------
	// Read only by the launchers bin/dbxtune.sh / bin/dbxtune.bat (documented here, so the property dictionary and the start script editor know them)
	//---------------------------------------------------------------------------------
	@PropDoc(kind = Kind.ENV, restartRequired = true, desc = "The JVM memory switches for the collector / DbxCentral, for example `-Xmx4096m -Xms64m`. Default: `-Xmx2048m -Xms64m` (dbxtune.bat: `-Xmx4096m -Xms64m`). Can also be stored in the DBXTUNE_JVM_PARAMETER_FILE.")
	public static final String DBXTUNE_JVM_MEMORY_PARAMS   = "DBXTUNE_JVM_MEMORY_PARAMS";

	@PropDoc(kind = Kind.ENV, level = Level.ADVANCED, restartRequired = true, desc = "Garbage collector switches for the JVM, for example `-XX:+UseG1GC`. Default: none.")
	public static final String DBXTUNE_JVM_GC_PARAMS       = "DBXTUNE_JVM_GC_PARAMS";

	@PropDoc(kind = Kind.ENV, level = Level.ADVANCED, restartRequired = true, desc = "Other JVM switches; replaces the default `-XX:-UseGCOverheadLimit`. Only bin/dbxtune.sh (Linux / Unix).")
	public static final String DBXTUNE_JVM_PARAMS          = "DBXTUNE_JVM_PARAMS";

	@PropDoc(kind = Kind.ENV, restartRequired = true, desc = "Extra switches added to the java command line, typically `-Dkey=value` properties, for example `-Dnogui.password.print=true`. Only bin/dbxtune.sh (Linux / Unix); on Windows use the collector switch `-Dkey=value`.")
	public static final String DBXTUNE_JVM_SWITCHES        = "DBXTUNE_JVM_SWITCHES";

	@PropDoc(kind = Kind.ENV, restartRequired = true, desc = "Where the Java to use is installed (its bin/ is put first in the PATH). Default: JAVA_HOME, else the java in the PATH.")
	public static final String DBXTUNE_JAVA_HOME           = "DBXTUNE_JAVA_HOME";

	@PropDoc(kind = Kind.ENV, desc = "A file the launcher reads first, to set environment variables for all tools. Default: `${HOME}/.dbxtune/DBXTUNE.env` (Windows: `%USERPROFILE%\\.dbxtune\\DBXTUNE.env.bat`).")
	public static final String DBXTUNE_USER_ENV_FILE       = "DBXTUNE_USER_ENV_FILE";

	@PropDoc(kind = Kind.ENV, level = Level.ADVANCED, desc = "`1` or `true`: the launcher does not print its start messages.")
	public static final String DBXTUNE_QUIET               = "DBXTUNE_QUIET";

	@PropDoc(kind = Kind.ENV, level = Level.ADVANCED, desc = "`1` or `true`: only print the java command line that would be run (with the marker `DBXTUNE_DRYRUN_CMD: `), do not start java. DbxCentral's server administration uses it to show a start command.")
	public static final String DBXTUNE_DRYRUN              = "DBXTUNE_DRYRUN";

	@PropDoc(kind = Kind.ENV, level = Level.ADVANCED, desc = "A number greater than 0: start the JVM with Java Flight Recorder enabled (then use `jcmd <pid> JFR.start ...`). Only bin/dbxtune.sh (Linux / Unix).")
	public static final String DBXTUNE_ENABLE_JFR          = "DBXTUNE_ENABLE_JFR";

	@PropDoc(kind = Kind.ENV, level = Level.INTERNAL, desc = "Old name for DBXTUNE_HOME.", replacedBy = "DBXTUNE_HOME")
	public static final String APPL_HOME                   = "APPL_HOME";
}

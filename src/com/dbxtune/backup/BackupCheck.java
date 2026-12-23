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
package com.dbxtune.backup;

import com.dbxtune.cm.CmSettingsHelper;
import com.dbxtune.cm.CmSettingsHelper.ValidationException;
import com.dbxtune.cm.CmSummaryAbstract.ServerRole;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;

/**
 * In a group of servers (primary + standbys) ONE fresh backup is needed, not one per server:
 * on which of them should a missing or old backup be reported?
 * <p>
 * It follows the role the server has right now, so the check moves by itself at a failover (a server name filter does not).
 * Only for "missing", "too old" and "automated backups are disabled". A FAILED backup is always reported: somebody runs backups there.
 */
public class BackupCheck
{
	public static final String ON_PRIMARY = "primary";
	public static final String ON_STANDBY = "standby";
	public static final String ON_ANY     = "any";

	@PropDoc(desc = "Servers with a standby: on which server a missing or old backup is reported (alarms and the Daily Summary Report). `primary` = not on a standby, `standby` = only on a standby (backups are taken there; do not use it for a server without a standby), `any` = on every server. Follows the current role, also after a failover. SQL Server: the role of each database in its Availability Group, a database outside a group is always checked. A failed backup is always reported.")
	public static final String  PROPKEY_onRole = "BackupCheck.onRole";
	public static final String  DEFAULT_onRole = ON_PRIMARY;

	/** Added to the cancel text of an "old backup" alarm, when it was cancelled by a role change and not by a new backup */
	public static final String  ROLE_CHANGED_TEXT = ". The role of the server has changed: old backups are now checked on another server (" + PROPKEY_onRole + ").";

	/** For the Local Settings of every CM that has the setting: one text = one entry in the property catalog */
	public static final String  DESCRIPTION_onRole = "Servers with a standby: on which server a missing or old backup is reported (alarms and the Daily Summary Report). 'primary' = not on a standby, 'standby' = only on a standby (backups are taken there; do not use it for a server without a standby), 'any' = on every server. Follows the current role, also after a failover. SQL Server: the role of each database in its Availability Group, a database outside a group is always checked. A failed backup is always reported.";

	@PropDoc(desc = "Same as `BackupCheck.onRole`, but for transaction log backups. For example when full backups are taken on the primary, and log backups on a secondary. Blank = same as `BackupCheck.onRole`.")
	public static final String  PROPKEY_onRole_log = "BackupCheck.onRole.log";
	public static final String  DEFAULT_onRole_log = "";

	/** The configured value. An unknown value is the default */
	public static String getOnRole()
	{
		String val = StringUtil.nullToValue(Configuration.getCombinedConfiguration().getProperty(PROPKEY_onRole, DEFAULT_onRole), "").trim().toLowerCase();
		return isKnown(val) ? val : DEFAULT_onRole;
	}

	/** The configured value for log backups. Blank or an unknown value = the same as for the other backups */
	public static String getOnRoleLog()
	{
		String val = StringUtil.nullToValue(Configuration.getCombinedConfiguration().getProperty(PROPKEY_onRole_log, DEFAULT_onRole_log), "").trim().toLowerCase();
		return isKnown(val) ? val : getOnRole();
	}

	/**
	 * Should a missing or old backup be reported for a server with this role?
	 * When the role is not known (or there is no standby): always, so a server never goes silent because of a role we could not read.
	 */
	public static boolean isAgeCheckedFor(ServerRole role)
	{
		return isAgeCheckedFor(role, getOnRole());
	}

	/** Same as {@link #isAgeCheckedFor(ServerRole)}, but for transaction log backups */
	public static boolean isLogAgeCheckedFor(ServerRole role)
	{
		return isAgeCheckedFor(role, getOnRoleLog());
	}

	private static boolean isAgeCheckedFor(ServerRole role, String onRole)
	{
		if (role == ServerRole.STANDBY) return ! ON_PRIMARY.equals(onRole);
		if (role == ServerRole.PRIMARY) return ! ON_STANDBY.equals(onRole);
		return true;
	}

	private static boolean isKnown(String val)
	{
		return ON_PRIMARY.equals(val) || ON_STANDBY.equals(val) || ON_ANY.equals(val);
	}

	/** primary, standby or any */
	public static class OnRoleInputValidator
	implements CmSettingsHelper.InputValidator
	{
		@Override
		public boolean isValid(CmSettingsHelper sh, String val) throws ValidationException
		{
			if ( ! isKnown(StringUtil.nullToValue(val, "").trim().toLowerCase()) )
				throw new ValidationException("The value '" + val + "' is not valid. Use: '" + ON_PRIMARY + "', '" + ON_STANDBY + "' or '" + ON_ANY + "'.");
			return true;
		}
	}

	/** primary, standby, any or blank */
	public static class OnRoleLogInputValidator
	extends OnRoleInputValidator
	{
		@Override
		public boolean isValid(CmSettingsHelper sh, String val) throws ValidationException
		{
			return StringUtil.isNullOrBlank(val) || super.isValid(sh, val);
		}
	}
}

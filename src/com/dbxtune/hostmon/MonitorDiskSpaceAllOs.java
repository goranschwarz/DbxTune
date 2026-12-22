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
package com.dbxtune.hostmon;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import com.dbxtune.sql.FilterPredicate;
import com.dbxtune.ssh.SshConnection;
import com.dbxtune.utils.Configuration;
import com.dbxtune.utils.StringUtil;
import com.dbxtune.utils.propdoc.PropDoc;

public class MonitorDiskSpaceAllOs
extends HostMonitor
{
//	private static final Logger _logger = LogManager.getLogger(MethodHandles.lookup().lookupClass());

	@PropDoc(desc = "Host monitor, disk space (`df`): leave out the loop devices (`/dev/loop*`).")
	public static final String  PROPKEY_skipLoopDevices     = "hostmon.MonitorDiskSpace.skip.loop.devices";
	public static final boolean DEFAULT_skipLoopDevices     = true;
	@PropDoc(desc = "Host monitor, disk space (`df`): leave out the `tmpfs` and `devtmpfs` file systems.")
	public static final String  PROPKEY_skipTmpfsDevices    = "hostmon.MonitorDiskSpace.skip.tmpfs.devices";
	public static final boolean DEFAULT_skipTmpfsDevices    = true;
	@PropDoc(desc = "Host monitor, disk space (`df`): leave out the `efivarfs` file system (the UEFI variables).")
	public static final String  PROPKEY_skipEfivarfsDevices = "hostmon.MonitorDiskSpace.skip.efivarfs.devices";
	public static final boolean DEFAULT_skipEfivarfsDevices = true;
	@PropDoc(desc = "Host monitor, disk space (`df`): leave out the file systems mounted below `/boot/`.")
	public static final String  PROPKEY_skipMountedOnBoot   = "hostmon.MonitorDiskSpace.skip.mountedOn.boot";
	public static final boolean DEFAULT_skipMountedOnBoot   = true;
	@PropDoc(desc = "Host monitor, disk space (`df`): leave out the file systems mounted below `/sys/`.")
	public static final String  PROPKEY_skipMountedOnSys    = "hostmon.MonitorDiskSpace.skip.mountedOn.sys";
	public static final boolean DEFAULT_skipMountedOnSys    = true;
	@PropDoc(unit = "MB", desc = "Host monitor, disk space (`df`): leave out the file systems smaller than this. 0 = list all.")
	public static final String  PROPKEY_skipSizeMbLt        = "hostmon.MonitorDiskSpace.skip.sizeMb.lt";
	public static final int     DEFAULT_skipSizeMbLt        = 500;

	public MonitorDiskSpaceAllOs()
	{
		this(-1, null);
	}
	public MonitorDiskSpaceAllOs(int utilVersion, String utilExtraInfo)
	{
		super(utilVersion, utilExtraInfo);
	}

	@Override
	public String getModuleName()
	{
		return "MonitorDiskSpaceAllOs";
	}

	@Override
	public String getCommand()
	{
		String cmd = super.getCommand();
		
		if (StringUtil.hasValue(cmd))
			return cmd;
		
		if (isConnectedToVendor(OsVendor.Windows))
		{
			// NOTE: the reader splits on "whitespace", so simulate spaces with "&nbsp;", which will be translated back again in parseRow() method 
			return getWindowsCmd(getConnection().getOsName());
		}
		else
		{
			return "df -kP | sed '1d'";
		}
	}

	@Override
	public String getPowershellScript()
	{
		// Only on Windows, and a command from the configuration is always executed as a normal OS Command
		if ( ! isConnectedToVendor(OsVendor.Windows) || StringUtil.hasValue(super.getCommand()) )
			return null;

		return getWindowsPowershellScript();
	}

	// SMALL TEST -- via main... Just to get the Command
	public static void main(String[] args)
	{
		String cmd = getWindowsCmd("Windows-CMD");
		System.out.println("CMD: ");
		System.out.println(cmd);

		System.out.println("----------------------------------");

		cmd = getWindowsCmd("Windows-Powershell-Desktop");
		System.out.println("POWER-SHELL: ");
		System.out.println(cmd);
	}

	/**
	 * This one seems to work best.
	 * 
	 * It does NOT require any elevated permissions (plain user seems to work) <br>
	 * It ALSO works over a SSH Connection (where Get-PSDrive did not work that great)
	 * <p>
	 * <b>Use .NET Classes Directly (Best for SSH)...</b>
	 * <p>
	 * The issue you're experiencing is a known limitation with PowerShell remoting and SSH sessions 
	 * - they run in a constrained environment that doesn't have access to mounted drives in the same way an interactive session does.<br>
	 * When you SSH into Windows, PowerShell runs without full access to the filesystem drives, which is why Get-PSDrive returns zeros or incomplete data. 
	 * 
	 * @param osName Name of the Connected OS: Linux, SunOS, AIX, HP-UX, Windows-CMD, Windows-Powershell-Core, Windows-Powershell-Desktop
	 *  
	 * @return
	 */
	private static String getWindowsCmd(String osName)
	{
		// maxm\dbxtune@MM-GCP-DW C:\Users\dbxtune>powershell -Command "[System.IO.DriveInfo]::GetDrives() | Where-Object {$_.DriveType -eq 'Fixed' -and $_.IsReady} | ForEach-Object { $label = if($_.VolumeLabel){'['+$_.VolumeLabel+']'}else{''}; $mountedOn = ($_.Name.TrimEnd('\') + ' ' + $label).Replace('[]','').Replace(' ','&nbsp;').TrimEnd('&nbsp;'); '{0} {1} {2} {3} {4:F2} {5}' -f $_.Name.TrimEnd('\'), [math]::Round($_.TotalSize/1KB,2), [math]::Round(($_.TotalSize-$_.AvailableFreeSpace)/1KB,2), [math]::Round($_.AvailableFreeSpace/1KB,2), (($_.TotalSize-$_.AvailableFreeSpace)/$_.TotalSize*100), $mountedOn }"

		if (osName == null)
			osName = "";

		String pwshCmd = getWindowsPowershellScript();

		// Should we return a "clean" PowerShell command or a DOS Command which does: powershell -Command "pwshCmd"
		if (osName.startsWith("Windows-Powershell-"))
		{
			return pwshCmd;
		}
		else
		{
			return "powershell -NoLogo -NoProfile -NonInteractive -Command \"" + pwshCmd + "\"";
		}
	}

	private static String getWindowsPowershellScript()
	{
		return ""
			+ "[System.IO.DriveInfo]::GetDrives() "
			+ "| Where-Object {$_.DriveType -eq 'Fixed' -and $_.IsReady} "
			+ "| ForEach-Object "
			+ "{ "
			    + "$label = if($_.VolumeLabel){'['+$_.VolumeLabel+']'}else{''}; "
			    + "$mountedOn = ($_.Name.TrimEnd('\\\\') + ' ' + $label).Replace('[]','').Replace(' ','&nbsp;').TrimEnd('&nbsp;'); "
			    + "'{0} {1} {2} {3} {4:F2} {5}' -f "
			        + "$_.Name.TrimEnd('\\\\')"
			        + ", [math]::Round($_.TotalSize/1KB,2)"
			        + ", [math]::Round(($_.TotalSize-$_.AvailableFreeSpace)/1KB,2)"
			        + ", [math]::Round($_.AvailableFreeSpace/1KB,2)"
			        + ", (($_.TotalSize-$_.AvailableFreeSpace)/$_.TotalSize*100)"
			        + ", $mountedOn "
			+ "}";
	}
	

	private static String getWindowsCmd_ORIGIN()
	{
		return "powershell \"Get-CimInstance Win32_LogicalDisk | Format-Table -HideTableHeaders"
				+ " DeviceId"
				+ ", @{n='SizeKb'; e={[math]::Round($_.Size/1KB,2)}}"
				+ ", @{n='UsedKb'; e={[math]::Round(($_.Size-$_.FreeSpace)/1KB)}}"
				+ ", @{n='AvailableKb';e={[math]::Round($_.FreeSpace/1KB,2)}}"
				+ ", @{n='UsedPct'; e={[math]::Round(($_.Size-$_.FreeSpace)/$_.Size*100.0,2)}}"
				+ ", @{n='MountedOn'; e={($_.DeviceId+' ['+$_.VolumeName+']').Replace('[]','').Replace(' ','&nbsp;')}}" // MountedOn == Can be used to get: "D: [Disk Label]"
				+ "\" ";
	}

	private static String getWindowsCmd_A_LittleBitBetter_butDoNotWorkOverSSH()
	{
		String psScript =
				"$labels = Get-CimInstance Win32_LogicalDisk -ErrorAction SilentlyContinue | " +
				"Select-Object DeviceID, VolumeName;" +
				"Get-PSDrive -PSProvider FileSystem | " +
				"Where-Object { $_.Used + $_.Free -gt 0 } | " + // skip drives with 0 size
				"Sort-Object Name | ForEach-Object {" +
				"  $devId = ($_.Name + ':').ToUpper();" +
				"  $label = ($labels | Where-Object { $_.DeviceID.ToUpper() -eq $devId }).VolumeName;" +
				"  $mount = if ($label) { \"$($_.Name):&nbsp;[$($label -replace ' ','&nbsp;')]\" } else { \"$($_.Name):&nbsp;\" };" +
				"  $size = [math]::Round(($_.Used + $_.Free)/1KB);" +
				"  $used = [math]::Round($_.Used/1KB);" +
				"  $free = [math]::Round($_.Free/1KB);" +
				"  $total = $_.Used + $_.Free;" +
				"  $usedPct = if ($total -gt 0) { [math]::Round(($_.Used / $total * 100),2) } else { 0 };" +
				"  \"{0,-3} {1,12} {2,12} {3,12} {4,7:N2} {5}\" -f ($_.Name + ':'), $size, $used, $free, $usedPct, $mount;" +
				"}";
		// Convert script to UTF-16LE bytes and Base64 encode
		byte[] psBytes = psScript.getBytes(StandardCharsets.UTF_16LE);
		String base64Command = Base64.getEncoder().encodeToString(psBytes);
		
		String command = "powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -EncodedCommand " + base64Command;

		return command;
	}

//	gorans@gorans-ub2:/etc/postgresql/9.5/main$ df -k
//	Filesystem     1K-blocks     Used Available Use% Mounted on
//	udev             8137404        0   8137404   0% /dev
//	tmpfs            1631564   157804   1473760  10% /run
//	/dev/sda2       98334332 91646324   1669796  99% /
//	tmpfs            8157816      180   8157636   1% /dev/shm
//	tmpfs               5120        4      5116   1% /run/lock
//	tmpfs            8157816        0   8157816   0% /sys/fs/cgroup
//	/dev/sda1         523248     3480    519768   1% /boot/efi
//	cgmfs                100        0       100   0% /run/cgmanager/fs
//	tmpfs            1631564       72   1631492   1% /run/user/1000
	
	@Override
	public HostMonitorMetaData createMetaData(int utilVersion, Configuration utilExtraInfo)
	{
		HostMonitorMetaData md = new HostMonitorMetaData();
		md.setTableName(getModuleName());

		md.addStrColumn ("Filesystem",       1, 1, false, 100,   "Type of filesystem");
		md.addLongColumn("Size-KB",          2, 2, false,        "Total size of usable space (KB) in the file system");
		md.addLongColumn("Used-KB",          3, 3, false,        "Amount of space used in KB");
		md.addLongColumn("Available-KB",     4, 4, false,        "Amount of space available for use, in KB");
		md.addIntColumn ("Size-MB",          5, 0, false,        "Total size of usable space (MB) in the file system");
		md.addIntColumn ("Used-MB",          6, 0, false,        "Amount of space used in MB");
		md.addIntColumn ("Available-MB",     7, 0, false,        "Amount of space available for use, in MB");
		md.addDecColumn ("UsedPct",          8, 5, true,  5, 2,  "<html>Amount of space used, as a percentage of the total capacity<br><br><b>Formula:</b> 100.0 - (availableKB / sizeKB * 100.0)</html>");
		md.addStrColumn ("MountedOn",        9, 6, true,  400,   "Mount point");

		// TODO: Possibly for Linux: Add switch '-T' to get file system type: xfs, ext4, btfs, ...

		// What regexp to use to split the input row into individual fields
		md.setParseRegexp(HostMonitorMetaData.REGEXP_IS_SPACE);

		md.setOsCommandStreaming(false);
		
		md.setPercentCol("UsedPct");

		md.setPkCol("MountedOn");
		
		md.setDiffCol( "Used-KB", "Available-KB", "Used-MB", "Available-MB" );

		// Skip "loop" devices
		if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_skipLoopDevices, DEFAULT_skipLoopDevices))
		{
//			md.addSkipRows("Filesystem", "^loop[0-9]+");
			md.addSkipRows("Filesystem", "^/dev/loop[0-9]+");
		}

		// Skip "tmpfs" devices
		if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_skipTmpfsDevices, DEFAULT_skipTmpfsDevices))
		{
			md.addSkipRows("Filesystem", "^devtmpfs");
			md.addSkipRows("Filesystem", "^tmpfs");
		}
		
		// skip "efivarfs" -- (U)EFI Variable Filesystem
		// It is a Linux kernel pseudo-filesystem that exposes Unified Extensible Firmware Interface (UEFI) variables�stored in motherboard NVRAM�as files, 
		// allowing userspace tools to create, delete, and modify variables, such as boot entries or security keys, by interacting with files in /sys/firmware/efi/efivars
		if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_skipEfivarfsDevices, DEFAULT_skipEfivarfsDevices))
		{
			md.addSkipRows("Filesystem", "^efivarfs");
		}

		// Skip "/boot/" mountedOn
		if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_skipMountedOnBoot, DEFAULT_skipMountedOnBoot))
		{
			md.addSkipRows("MountedOn", "^/boot/.*");
		}

		// Skip "/sys/" mountedOn
		if (Configuration.getCombinedConfiguration().getBooleanProperty(PROPKEY_skipMountedOnSys, DEFAULT_skipMountedOnSys))
		{
			md.addSkipRows("MountedOn", "^/sys/.*");
		}

		// Skip any "disks" smaller than # MB
		int skipSizeMbLessThan = Configuration.getCombinedConfiguration().getIntProperty(PROPKEY_skipSizeMbLt, DEFAULT_skipSizeMbLt);
		if (skipSizeMbLessThan > 0)
		{
			int sizeKb = skipSizeMbLessThan * 1024; // Just convert to KB
			md.addSkipRowsFilter("Size-KB", FilterPredicate.Operator.LESS_THAN, sizeKb);
		}
		
		// Skip the header line
//		md.addSkipRows("Filesystem", "Filesystem");

//		// Get SKIP and ALLOW from the Configuration
//		md.setSkipAndAllowRows(null, Configuration.getCombinedConfiguration());
//		md.setSkipAndAllowRows("hostmon.MonitorVmstat.", Configuration.getCombinedConfiguration());

		return md;
	}

	@Override
	public String[] parseRow(HostMonitorMetaData md, String row, String[] preParsed, int type)
	{
		if (type == SshConnection.STDERR_DATA)
			return null;

		// Let "super" do it's intended work
		String[] data = super.parseRow(md, row, preParsed, type);
		if (data == null)
			return null;

		// Strip off *trailing* '%' characters in 'UsedPct' fields
		int usedPct_pos = 4; // 5-1
		if (usedPct_pos < data.length)
		{
			if (data[usedPct_pos].endsWith("%"))
				data[usedPct_pos] = data[usedPct_pos].substring(0, data[usedPct_pos].length()-1);
		}

		// in Windows for column 'MountedOn' we use '&nbsp;' to simulate spaces... since we split on spaces 
		// Change them back to normal spaces 
		int mountPoint_pos = 5; // 6-1
		if (mountPoint_pos < data.length)
		{
			if (data[mountPoint_pos].contains("&nbsp;"))
				data[mountPoint_pos] = data[mountPoint_pos].replace("&nbsp;", " ").trim();
		}

		return data;
	}
	
	
}

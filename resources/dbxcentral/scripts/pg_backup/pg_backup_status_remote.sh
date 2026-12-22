#!/bin/bash
#-----------------------------------------------------------------------------
# Print the backup history as JSON, for DbxTune (property PgBackupToolReader.user.command).
# This one is for backups that are stored on ANOTHER host: it lists the files there with ssh + find, and works out the
# backups and the WAL archive from the file names, sizes and times. Nothing is written, nothing is needed on the other host
#
# Usage: pg_backup_status_remote.sh -r user@host [-d dir] [-w waldir] [-s segment_mb] [-m minutes] [-n name]
#   -r  where the backups are. The ssh login must work without a password
#   -d  directory on that host, with the backups of this server. Default: /pg_backup/<short host name>
#   -w  the WAL archive, below -d. Default: wal_archive. Use -w "" to not check it
#   -s  WAL segment size in MB. Default: the size of an uncompressed WAL file in the archive, else 16
#   -m  a backup that is not complete, and has not been written to for this long, has failed. Default: 60 minutes
#   -n  name shown in DbxTune. Default: the short host name
#
# What is a backup? Each directory (at any level) where pg_basebackup has written, in tar or plain format:
#   SUCCESSFUL  it has a 'backup_manifest' (pg_basebackup writes that one last, Postgres 13+), and base.tar* or global/pg_control
#   RUNNING     not complete, but it is being written to
#   FAILED      not complete, and nothing has been written for a while
#
# Exit code: 0     = the JSON is valid. Also when a backup has FAILED: that is in the JSON
#            not 0 = the check itself did not work (ssh, permissions), what was printed is shown as the reason
#-----------------------------------------------------------------------------
REMOTE=
DIR="/pg_backup/$(hostname -s)"
WAL_SUB=wal_archive
WAL_SEG_MB=0
FAILED_AFTER_MIN=60
NAME=$(hostname -s)

usage() { echo "Usage: $(basename "$0") -r user@host [-d dir] [-w waldir] [-s segment_mb] [-m minutes] [-n name]"; exit 64; }
while getopts "r:d:w:s:m:n:" opt
do
	case $opt in
		r) REMOTE=$OPTARG ;;
		d) DIR=${OPTARG%/} ;;
		w) WAL_SUB=${OPTARG%/} ;;
		s) WAL_SEG_MB=$OPTARG ;;
		m) FAILED_AFTER_MIN=$OPTARG ;;
		n) NAME=$OPTARG ;;
		*) usage ;;
	esac
done
[ -z "$REMOTE" ] && usage

json_str() { printf '"%s"' "$(printf '%s' "$1" | tr '\n\r\t' '   ' | tr -d '\000-\037' | sed 's/\\/\\\\/g; s/"/\\"/g')"; }

PROBLEMS=
add_problem() { PROBLEMS="$PROBLEMS${PROBLEMS:+,}$(json_str "$1")"; }

#--- All files on the other host, one per line: F <tab> size <tab> modified (epoch) <tab> path below $DIR
# BatchMode: fail instead of asking for a password. The time limit is below the one in DbxTune (60 seconds)
list_files()
{
	timeout 50 ssh -n -o BatchMode=yes -o ConnectTimeout=10 "$REMOTE" "LC_ALL=C find $(printf '%q' "$DIR/") -type f -printf 'F\\t%s\\t%T@\\t%P\\n'" 2>&1
}
OUT=$(list_files); RC=$?
[ $RC -eq 1 ] && { OUT=$(list_files); RC=$?; }            # find: a cleanup job can remove files while they are listed
if [ $RC -ne 0 ]
then
	# Half a list would look like missing files, so it is not used
	[ $RC -eq 124 ] && echo "No answer within 50 seconds."
	echo "Can't list the files in $REMOTE:$DIR (exit code $RC)"
	printf '%s\n' "$OUT" | grep -v '^F	' | head -n 5
	exit 2
fi
FILES=$(printf '%s\n' "$OUT" | grep '^F	')               # not a login message from the other host

#--- The backups
BACKUPS=$(printf '%s\n' "$FILES" | LC_ALL=C awk -F '\t' -v NOW="$(date +%s)" -v MAXAGE="$((FAILED_AFTER_MIN * 60))" -v WAL="$WAL_SUB/" -v LOC="$REMOTE:$DIR" -v NAME="$NAME" '
	function js(s) { gsub(/\\/, "\\\\", s); gsub(/"/, "\\\"", s); gsub(/[\001-\037]/, " ", s); return "\"" s "\"" }
	function parent(p) { return match(p, /\/[^\/]*$/) ? substr(p, 1, RSTART - 1) : "" }
	NF >= 4 {
		path = $4
		if (WAL != "/" && index(path, WAL) == 1) next
		dir = parent(path); file = dir == "" ? path : substr(path, length(dir) + 2)
		n++; size[n] = $2; time[n] = $3; indir[n] = dir
		if (file ~ /^(backup_manifest|backup_manifest\.tmp|backup_label|base\.tar|base\.tar\.[a-z0-9]+)$/) root[dir] = 1
		if (file == "backup_manifest")         manifest[dir] = $3
		if (file ~ /^base\.tar(\.[a-z0-9]+)?$/) data[dir] = 1
		if (path == "global/pg_control")       data[""] = 1
		else if (path ~ /\/global\/pg_control$/) data[parent(dir)] = 1
	}
	END {
		for (i = 1; i <= n; i++)
		{
			d = indir[i]                                      # the backup this file belongs to: the nearest directory above it
			while (!(d in root) && d != "") d = parent(d)
			if (!(d in root)) continue
			bytes[d] += size[i]
			if (time[i] + 0 > last[d] + 0) last[d] = time[i]
		}
		for (d in root)
		{
			id = d == "" ? NAME : d
			if (d in manifest && d in data) { status = "SUCCESSFUL"; end = manifest[d] }
			else                            { status = NOW - last[d] < MAXAGE ? "RUNNING" : "FAILED"; end = last[d] }
			printf "%s    { \"id\": %s, \"status\": \"%s\"", sep, js(id), status
			if (status != "RUNNING") printf ", \"end_time\": %.0f", int(end)
			if (status == "FAILED")  printf ", \"error\": \"Not complete: %s, and nothing has been written since then\"", d in manifest ? "no base.tar or global/pg_control" : "no backup_manifest"
			printf ", \"size_bytes\": %.0f, \"location\": %s }", bytes[d], js(LOC (d == "" ? "" : "/" d))
			sep = ",\n"
		}
		if (sep != "") print ""
	}')

if [ -z "$BACKUPS" ]
then
	OTHER=$(printf '%s\n' "$FILES" | cut -f 4 | awk -v WAL="$WAL_SUB/" '$0 != "" && (WAL == "/" || index($0, WAL) != 1) { if (++n <= 3) s = s (n > 1 ? ", " : "") $0 } END { if (n > 0) print n " other file(s), like: " s }')
	add_problem "No base backup (made by pg_basebackup) in $REMOTE:$DIR. ${OTHER:-There are no other files than the WAL archive}"
fi

#--- WAL archive: is every file there, from the start of the newest base backup to the newest file?
# A WAL name is TTTTTTTTLLLLLLLLSSSSSSSS: timeline, log, segment (hex). The segment restarts at 0 for each log (4 GB)
# Postgres archives a small <first WAL file>.<offset>.backup file for each base backup: that is where the check starts
wal_check()
{
	LC_ALL=C awk -v SEG="$1" '
	function hex(s,   i, v) { v = 0; for (i = 1; i <= length(s); i++) v = v * 16 + index("0123456789ABCDEF", substr(s, i, 1)) - 1; return v }
	function pow2mb(b) { b = b / 1048576; while (b > 1) b = b / 2; return b == 1 }
	function pos(n) { return hex(substr(n, 9, 8)) * PER + hex(substr(n, 17, 8)) }
	function wal(tl, p) { return tl sprintf("%08X%08X", int(p / PER), p % PER) }
	{
		size = $1; name = substr($2, 1, 24); rest = substr($2, 25)
		if (NF != 2 || length(name) != 24 || name ~ /[^0-9A-F]/) next
		if (rest ~ /\.backup(\.[A-Za-z0-9]+)?$/) { if (name > label) label = name; next }
		if (rest != "" && rest !~ /^\.[A-Za-z0-9]+$/ || rest ~ /^\.(partial|tmp|part)$/) next
		if (rest == "")                                               # not compressed: all have the same size
		{
			plain[name] = size
			if (size > max && pow2mb(size)) max = size
		}
		else if (size > 0) names[name] = 1
		else               bad[name]   = 1
	}
	END {
		if (SEG <= 0) SEG = max > 0 ? max / 1048576 : 16
		PER = 4096 / SEG
		# Another size than a WAL segment: the copy did not finish (full disk?), and the file is as good as missing
		for (n in plain) if (plain[n] == SEG * 1048576) names[n] = 1; else bad[n] = 1
		for (n in names)
		{
			cnt++
			if (oldest == "" || n < oldest) oldest = n
			if (n > newest) newest = n
		}
		# (one that is newer than all others is probably being copied right now)
		for (n in bad) if (!(n in names) && n < newest) incomplete++
		printf "\"segment_mb\": %d, \"count\": %d, \"incomplete\": %d", SEG, cnt, incomplete
		if (cnt == 0) exit
		from = label != "" ? label : oldest
		tl   = substr(from, 1, 8)
		for (n in names) if (substr(n, 1, 8) >= tl) { p = pos(n); if (substr(n, 1, 8) > have[p]) have[p] = substr(n, 1, 8) }
		first = pos(from); last = pos(newest); if (last < first) last = first
		for (p = first; p <= last + 1; p++)
		{
			if (p > last || p in have)                                # the end of a gap
			{
				if (gap > 0 && ++gaps <= 10)
					list = list (list == "" ? "" : ", ") "\"" wal(tl, p - gap) (gap > 1 ? " - " wal(tl, p - 1) " (" gap " files)" : "") "\""
				gap = 0
				if (p <= last) tl = have[p]                           # a new timeline continues with the same numbers
			}
			else { gap++; missing++ }
		}
		if (gaps > 10) list = list ", \"... " (gaps - 10) " more gaps\""
		printf ", \"oldest\": \"%s\", \"newest\": \"%s\", \"checked_from\": \"%s\", \"missing_count\": %d, \"missing\": [%s]", oldest, newest, from, missing, list
	}'
}
WAL_JSON=
if [ -n "$WAL_SUB" ]
then
	WAL_FILES=$(printf '%s\n' "$FILES" | awk -F '\t' -v WAL="$WAL_SUB/" 'index($4, WAL) == 1 { name = $4; sub(/.*\//, "", name); print $2, name }')
	WAL_JSON="{ \"location\": $(json_str "$REMOTE:$DIR/$WAL_SUB"), $(printf '%s\n' "$WAL_FILES" | wal_check "$WAL_SEG_MB") }"
fi

#--- Your own checks: each add_problem is shown as a WARNING in the Daily Summary Report

echo "{"
echo "  \"name\": $(json_str "$NAME"),"
echo "  \"problems\": [$PROBLEMS],"
[ -n "$WAL_JSON" ] && echo "  \"wal_archive\": $WAL_JSON,"
echo "  \"backups\": ["
[ -n "$BACKUPS" ] && printf '%s\n' "$BACKUPS"
echo "  ]"
echo "}"
exit 0

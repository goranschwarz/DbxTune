#!/bin/bash
#-----------------------------------------------------------------------------
# Print the backup history as JSON, for DbxTune (property PgBackupToolReader.user.command).
# This one prints what pg_backup_run.sh has written. The JSON format is in README.md
#
# Usage: pg_backup_status.sh [-f histfile] [-n name] [-c count] [-a archivedir [-s segment_mb]]
#   -f  history file. Default: $PG_BACKUP_HISTORY, or pg_backup_history.jsonl in this script's directory
#   -n  name shown in DbxTune. Default: the host name
#   -c  how many of the newest backups to print. Default: 60
#   -a  check the WAL archive in this directory (and below it) for missing files, from the start of the newest base
#       backup. The files must have their WAL names, also compressed (000000010000000000000017.gz). Needs GNU find
#   -s  WAL segment size in MB. Default: the size of an uncompressed WAL file in the archive, else 16
#       Only needed when the files are compressed, and the server does not use the default 16 MB (show wal_segment_size)
#
# Exit code: 0     = the JSON is valid. Also when a backup has FAILED: that is in the JSON
#            not 0 = the check itself did not work, what was printed is shown as the reason
#-----------------------------------------------------------------------------
HIST="${PG_BACKUP_HISTORY:-$(cd "$(dirname "$0")" && pwd)/pg_backup_history.jsonl}"
NAME=$(hostname)
COUNT=60
WAL_DIR=
WAL_SEG_MB=0

while getopts "f:n:c:a:s:" opt
do
	case $opt in
		f) HIST=$OPTARG ;;
		n) NAME=$OPTARG ;;
		c) COUNT=$OPTARG ;;
		a) WAL_DIR=$OPTARG ;;
		s) WAL_SEG_MB=$OPTARG ;;
		*) echo "Usage: $(basename "$0") [-f histfile] [-n name] [-c count] [-a archivedir [-s segment_mb]]"; exit 64 ;;
	esac
done

json_str() { printf '"%s"' "$(printf '%s' "$1" | tr '\n\r\t' '   ' | tr -d '\000-\037' | sed 's/\\/\\\\/g; s/"/\\"/g')"; }

PROBLEMS=
add_problem() { PROBLEMS="$PROBLEMS${PROBLEMS:+,}$(json_str "$1")"; }

# Not there / not allowed to read it: the operating system's message is the reason
LINES_ALL=$(tail -n "$COUNT" "$HIST" 2>&1) || { echo "$LINES_ALL"; exit 2; }

# One bad line (for example a full disk while it was written) must not make all of it unreadable
GOOD=$(printf '%s\n' "$LINES_ALL" | grep '^{.*}$')
BAD=$(printf '%s\n' "$LINES_ALL" | grep -v '^{.*}$' | grep -c '[^[:space:]]')
[ "$BAD" -gt 0 ] && add_problem "$BAD line(s) in $HIST are not JSON, and were skipped"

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
if [ -n "$WAL_DIR" ]
then
	# Once more if it fails: a cleanup job can remove files while they are listed
	FILES=$(find "$WAL_DIR/" -type f -printf '%s %f\n' 2>&1) || FILES=$(find "$WAL_DIR/" -type f -printf '%s %f\n' 2>&1)
	if [ $? -eq 0 ]
	then
		WAL_JSON="{ \"location\": $(json_str "$WAL_DIR"), $(printf '%s\n' "$FILES" | wal_check "$WAL_SEG_MB") }"
	else
		add_problem "Can't check the WAL archive: $(printf '%s\n' "$FILES" | grep '^find:' | head -n 1)"
	fi
fi

#--- Your own checks: each add_problem is shown as a WARNING in the Daily Summary Report. For example:
# PCT=$(df -P /backup | awk 'NR==2 {sub("%","",$5); print $5}')
# [ "${PCT:-0}" -gt 90 ] && add_problem "The backup disk is $PCT% full"

echo "{"
echo "  \"name\": $(json_str "$NAME"),"
echo "  \"problems\": [$PROBLEMS],"
[ -n "$WAL_JSON" ] && echo "  \"wal_archive\": $WAL_JSON,"
echo "  \"backups\": ["
printf '%s\n' "$GOOD" | sed '$!s/$/,/; s/^/    /'
echo "  ]"
echo "}"
exit 0

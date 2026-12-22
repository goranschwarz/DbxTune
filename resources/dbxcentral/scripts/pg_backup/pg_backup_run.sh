#!/bin/bash
#-----------------------------------------------------------------------------
# Run a Postgres backup command, and write the outcome (ok or failed) as one JSON
# line in a history file. pg_backup_status.sh prints that file for DbxTune.
#
# Usage: pg_backup_run.sh [-f histfile] [-i id] [-k kind] [-l location] -- command [args...]
#   -f  history file. Default: $PG_BACKUP_HISTORY, or pg_backup_history.jsonl in this script's directory
#   -i  backup id.    Default: the start time, for example 20261222_010000
#   -k  full, diff, incr ... Default: full
#   -l  directory or file the backup is written to: its size is measured when the backup is done
#
# Example (crontab for the postgres user, % must be written as \% there):
#   0 1 * * * D=/backup/$(date +\%Y\%m\%d); /home/postgres/admin/bin/pg_backup_run.sh -l $D -- pg_basebackup -D $D -Ft -z -X stream -c fast
#
# The exit code is the backup command's own exit code. Its stderr is printed when it has ended.
# If this script is killed (or the host goes down) nothing is written: DbxTune then sees the last backup getting old.
#-----------------------------------------------------------------------------
HIST="${PG_BACKUP_HISTORY:-$(cd "$(dirname "$0")" && pwd)/pg_backup_history.jsonl}"
ID=$(date +%Y%m%d_%H%M%S)
KIND=full
LOCATION=

usage() { echo "Usage: $(basename "$0") [-f histfile] [-i id] [-k kind] [-l location] -- command [args...]" >&2; exit 64; }

while getopts "f:i:k:l:" opt
do
	case $opt in
		f) HIST=$OPTARG ;;
		i) ID=$OPTARG ;;
		k) KIND=$OPTARG ;;
		l) LOCATION=$OPTARG ;;
		*) usage ;;
	esac
done
shift $((OPTIND - 1))
[ $# -gt 0 ] || usage

# ISO-8601 with the time zone offset: DbxTune needs it to know how old the backup is
now() { date +%Y-%m-%dT%H:%M:%S%z; }

# "text" as a JSON string: one line, no control characters, \ and " escaped
json_str() { printf '"%s"' "$(printf '%s' "$1" | tr '\n\r\t' '   ' | tr -d '\000-\037' | sed 's/\\/\\\\/g; s/"/\\"/g')"; }

ERRFILE=$(mktemp) || exit 73
trap 'rm -f "$ERRFILE"' EXIT

START=$(now)
"$@" 2>"$ERRFILE"
RC=$?
END=$(now)
cat "$ERRFILE" >&2

LINE="{\"id\":$(json_str "$ID"),\"kind\":$(json_str "$KIND"),\"start_time\":\"$START\",\"end_time\":\"$END\""
[ -n "$LOCATION" ] && LINE="$LINE,\"location\":$(json_str "$LOCATION")"

if [ $RC -eq 0 ]
then
	LINE="$LINE,\"status\":\"SUCCESSFUL\""
	if [ -n "$LOCATION" ] && [ -e "$LOCATION" ]
	then
		KB=$(du -sk "$LOCATION" 2>/dev/null | awk '{print $1}')
		[ -n "$KB" ] && LINE="$LINE,\"size_bytes\":$((KB * 1024))"
	fi
else
	# The last lines of stderr normally have the reason
	MSG=$(grep -v '^[[:space:]]*$' "$ERRFILE" | tail -n 3 | cut -c1-500)
	LINE="$LINE,\"status\":\"FAILED\",\"error\":$(json_str "exit code $RC: ${MSG:-no error message}")"
fi

# Readable for the DbxTune Host Monitor login (the directory must also be)
[ -e "$HIST" ] || (umask 022; : > "$HIST")
# A line that was cut off (full disk) has no newline: do not continue on it
[ -s "$HIST" ] && [ -n "$(tail -c 1 "$HIST")" ] && echo >> "$HIST"
echo "$LINE}" >> "$HIST" || echo "WARNING: could not write the backup history file '$HIST'" >&2

exit $RC

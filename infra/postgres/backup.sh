#!/bin/sh
# Runs inside the postgres container:
#   docker compose exec postgres sh /scripts/backup.sh full     everything
#   docker compose exec postgres sh /scripts/backup.sh incr     only what changed since the newest backup
# Continuous part: the server itself archives its WAL to /backups/wal (archive_command in compose.yaml).
# In production: nightly, on a schedule, to another machine.
set -eu
KEEP=2   # full backups, each with its incrementals
cd /backups/base
name="$(date -u +%Y%m%dT%H%M%S)-${1:?full or incr}"
case "$1" in
  full) set -- ;;
  incr) last=$(ls -d *-full *-incr 2>/dev/null | sort | tail -n 1)
        [ -n "$last" ] || { echo "make a full backup first"; exit 1; }
        set -- --incremental="/backups/base/$last/backup_manifest" ;;
  *) echo "full or incr"; exit 1 ;;
esac

# .tmp first: a backup that broke off must never be picked for a restore, nor as the base of the next one.
rm -rf ./*.tmp
gosu postgres pg_basebackup -U "$POSTGRES_USER" -D "$name.tmp" -c fast -X none "$@"
mv "$name.tmp" "$name"
echo "$name  $(du -sh "$name" | cut -f1)"

# Older than the oldest full backup we keep: useless, also its WAL.
oldest=$(ls -d *-full | sort | tail -n $KEEP | head -n 1)
for b in *-full *-incr; do
  if [ -d "$b" ] && [ "$b" != "$oldest" ] && [ "$(printf '%s\n%s\n' "$b" "$oldest" | sort | head -n 1)" = "$b" ]; then rm -rf "$b"; fi
done
first_wal=$(sed -n 's/^START WAL LOCATION: .*(file \([0-9A-F]*\))$/\1/p' "$oldest/backup_label")
gosu postgres pg_archivecleanup -x .gz /backups/wal "$first_wal"

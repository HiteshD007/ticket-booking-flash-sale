#!/bin/sh
# Entrypoint of a THROWAWAY server that restores the backups as they were at $TARGET_TIME (point-in-time recovery).
# Never touches the real server. See backend/scripts/restore-drill.mjs.
set -eu
cd /backups/base
# The newest backup that was finished before the target, and everything it builds on.
target=$(date -u -d "$TARGET_TIME" +%Y%m%dT%H%M%S)
chain=""
for b in $(ls -d *-full *-incr 2>/dev/null | sort -r); do
  if [ -z "$chain" ]; then
    done_at=$(date -u -d "@$(stat -c %Y "$b/backup_manifest")" +%Y%m%dT%H%M%S)
    [ "$(printf '%s\n%s\n' "$done_at" "$target" | sort | head -n 1)" = "$done_at" ] || continue
  fi
  chain="$b $chain"
  case "$b" in *-full) break ;; esac
done
case "$chain" in *-full*) ;; *) echo "no backup from before $TARGET_TIME"; exit 1 ;; esac
echo "restoring: $chain"
mkdir -p "$PGDATA" && chown -R postgres:postgres /var/lib/postgresql && chmod 700 "$PGDATA"
# shellcheck disable=SC2086
gosu postgres pg_combinebackup $chain -o "$PGDATA"
gosu postgres touch "$PGDATA/recovery.signal"
# Replay the archived WAL up to the target, then become a normal server.
exec docker-entrypoint.sh postgres \
  -c restore_command='gunzip -c /backups/wal/%f.gz > %p' \
  -c recovery_target_time="$TARGET_TIME" -c recovery_target_action=promote

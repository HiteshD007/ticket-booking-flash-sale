#!/bin/sh
# Entrypoint of the read replica. First start: copy the whole primary. Later starts: go on where it stopped.
set -eu
if [ ! -s "$PGDATA/PG_VERSION" ]; then
  rm -rf "$PGDATA.new" && mkdir -p "$PGDATA.new" && chown -R postgres:postgres /var/lib/postgresql
  PGPASSWORD=$(cat /run/secrets/db-replicator 2> /dev/null || echo secret)   # a file when deployed
  export PGPASSWORD
  # -R writes standby.signal and the connection to the primary. -C -S creates a slot: the primary keeps the WAL we still need.
  # An old slot goes first: it may be unusable (more than 1 GB behind).
  # Fails until the primary has the login (init-databases.sh). Into .new first: a half copy must not look finished.
  until gosu postgres psql -q "host=postgres user=replicator replication=true" -c "DROP_REPLICATION_SLOT replica" 2> /dev/null || true
        gosu postgres pg_basebackup -h postgres -U replicator -D "$PGDATA.new" -R -C -S replica -X stream -c fast; do
    sleep 2
    rm -rf "$PGDATA.new"
  done
  unset PGPASSWORD   # the server reads it from its own settings
  rm -rf "$PGDATA" && mv "$PGDATA.new" "$PGDATA"
fi
exec docker-entrypoint.sh postgres "$@"

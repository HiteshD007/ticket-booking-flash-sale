#!/bin/sh
# One Postgres server, one database and login per service (D-033). Runs on every container start (post_start in
# compose.yaml) and changes only what's missing. Not docker-entrypoint-initdb.d: that's skipped when the volume already has data.
set -eu
until pg_isready -q -h 127.0.0.1 -U "$POSTGRES_USER"; do sleep 0.5; done   # over TCP: the image's temporary setup server has none

# Deployed: a mounted file per login (compose.deploy.yaml). Development: `secret`.
password() { cat "/run/secrets/db-$1" 2> /dev/null || echo secret; }

psql -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v main="$(password main)" -v auth="$(password auth)" \
  -v payment="$(password payment)" -v notification="$(password notification)" -v replicator="$(password replicator)" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN', r) FROM unnest(ARRAY['main_service', 'auth_service', 'payment_service', 'notification_service']) r
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = r) \gexec
-- Every time: a changed password file counts after a restart.
SET log_min_error_statement = panic;   -- keep passwords out of the log
ALTER ROLE main_service PASSWORD :'main';
ALTER ROLE auth_service PASSWORD :'auth';
ALTER ROLE payment_service PASSWORD :'payment';
ALTER ROLE notification_service PASSWORD :'notification';
SELECT 'CREATE DATABASE auth OWNER auth_service' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'auth') \gexec
SELECT 'CREATE DATABASE payment OWNER payment_service' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'payment') \gexec
SELECT 'CREATE DATABASE notification OWNER notification_service' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'notification') \gexec

-- Up to Phase 6, main-service used the admin login: hand its tables over.
ALTER DATABASE ticketing OWNER TO main_service;
ALTER SCHEMA public OWNER TO main_service;
SELECT format('ALTER TABLE public.%I OWNER TO main_service', tablename) FROM pg_tables
WHERE schemaname = 'public' AND tableowner <> 'main_service' \gexec

-- By default every login may connect to every database.
REVOKE CONNECT ON DATABASE ticketing, auth, payment, notification FROM PUBLIC;

-- For the read replica (D-052), see replica.sh.
SELECT 'CREATE ROLE replicator REPLICATION LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'replicator') \gexec
ALTER ROLE replicator PASSWORD :'replicator';
SQL

# The image's rules allow remote logins to databases, but not replication.
if ! grep -q replicator "$PGDATA/pg_hba.conf"; then
  echo "host replication replicator all scram-sha-256" >> "$PGDATA/pg_hba.conf"
  psql -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT pg_reload_conf()" > /dev/null
fi

mkdir -p /backups/wal /backups/base   # a new volume belongs to root; Postgres runs as postgres
chown postgres:postgres /backups /backups/wal /backups/base

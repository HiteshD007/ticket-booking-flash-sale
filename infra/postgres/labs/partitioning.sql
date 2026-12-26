-- Bookings of three years, once as a normal table and once with a partition per month (D-053).
-- Run it in a throwaway server:  node scripts/partition-lab.mjs
\set QUIET on
\pset footer off
SET max_parallel_workers_per_gather = 0;   -- easier to compare
SET jit = off;

CREATE TABLE plain (
    id         uuid        NOT NULL,
    user_id    uuid        NOT NULL,
    created_at timestamptz NOT NULL,
    amount     numeric(10,2) NOT NULL,
    PRIMARY KEY (id)
);
-- The partition column must be in every unique key: Postgres checks uniqueness inside one partition only.
CREATE TABLE parted (LIKE plain, PRIMARY KEY (id, created_at)) PARTITION BY RANGE (created_at);
SELECT format('CREATE TABLE parted_%s PARTITION OF parted FOR VALUES FROM (%L) TO (%L)', to_char(m, 'YYYY_MM'), m, m + interval '1 month')
FROM generate_series(timestamptz '2024-01-01', '2026-12-01', interval '1 month') m \gexec

INSERT INTO plain SELECT gen_random_uuid(), ('00000000-0000-0000-0000-' || lpad((i % 100000)::text, 12, '0'))::uuid,
                         timestamptz '2024-01-01' + (i / 3e6) * interval '1095 days', 1500
FROM generate_series(0, 2999999) i;
INSERT INTO parted SELECT * FROM plain;
CREATE INDEX ON plain (user_id, created_at);
CREATE INDEX ON parted (user_id, created_at);
VACUUM ANALYZE plain;
VACUUM ANALYZE parted;

\echo
\echo '=== 1. One month of revenue: only one partition is read (partition pruning)'
EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF, BUFFERS OFF) SELECT sum(amount) FROM plain  WHERE created_at >= '2026-03-01' AND created_at < '2026-04-01';
EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF, BUFFERS OFF) SELECT sum(amount) FROM parted WHERE created_at >= '2026-03-01' AND created_at < '2026-04-01';

\echo '=== 2. Booking history of one user: no date, so all 36 partitions are searched'
\timing on
\echo 'plain:'
SELECT count(*) FROM plain  WHERE user_id = '00000000-0000-0000-0000-000000000042';
\echo 'partitioned:'
SELECT count(*) FROM parted WHERE user_id = '00000000-0000-0000-0000-000000000042';

\echo
\echo '=== 3. Remove the oldest month'
\echo 'plain, DELETE (the space is free only after a VACUUM):'
DELETE FROM plain WHERE created_at < '2024-02-01';
\echo 'partitioned, DROP TABLE:'
DROP TABLE parted_2024_01;
\timing off

\echo
\echo '=== 4. A unique key without the partition column (like our idempotency key)'
ALTER TABLE parted ADD UNIQUE (user_id);

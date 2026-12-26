-- Dev/test seed data. Lives in db/seed (not db/migration) so a prod profile can leave it out
-- by dropping that folder from spring.flyway.locations.
--
-- Fixed ids, so you can call the API by hand:
--   stadium  00000000-0000-0000-0000-00000000a001
--   match    00000000-0000-0000-0000-00000000b001
--   admin    00000000-0000-0000-0000-00000000c001  (+919000000001)
--   user     00000000-0000-0000-0000-00000000c002  (+919000000002)
--
-- Layout: 4 stands × 3 blocks × 10 rows (A–J) × 16 seats = 1,920 seats.
--   Blocks A, B = LOWER, C = UPPER. West stand's C is HOSPITALITY instead.

INSERT INTO users (id, phone, phone_verified, name, role) VALUES
    ('00000000-0000-0000-0000-00000000c001', '+919000000001', true, 'Admin', 'ADMIN'),
    ('00000000-0000-0000-0000-00000000c002', '+919000000002', true, 'Test User', 'USER');

INSERT INTO stadiums (id, name, country, state, total_capacity) VALUES
    ('00000000-0000-0000-0000-00000000a001', 'Demo Cricket Ground', 'India', 'Maharashtra', 0);

INSERT INTO stands (stadium_id, name, gate_number)
SELECT '00000000-0000-0000-0000-00000000a001', s.name, s.gate
FROM (VALUES ('North', 'G1'), ('East', 'G2'), ('South', 'G3'), ('West', 'G4')) AS s(name, gate);

INSERT INTO blocks (stand_id, tier, block_code, is_covered)
SELECT st.id,
       CASE WHEN b.code IN ('A', 'B') THEN 'LOWER'
            WHEN st.name = 'West'     THEN 'HOSPITALITY'
            ELSE 'UPPER' END,
       left(st.name, 1) || b.code,              -- e.g. NA, NB, NC
       b.code = 'C'                             -- upper/hospitality blocks are covered
FROM stands st
CROSS JOIN (VALUES ('A'), ('B'), ('C')) AS b(code)
WHERE st.stadium_id = '00000000-0000-0000-0000-00000000a001';

-- seat_index: one fixed order across the stadium (stand, block, row, seat), 0-based (D-008).
INSERT INTO seats (block_id, stadium_id, row_label, seat_number, seat_index, seat_type)
SELECT bl.id,
       st.stadium_id,
       chr(64 + r),                             -- 1 → 'A' … 10 → 'J'
       n,
       row_number() OVER (ORDER BY st.name, bl.block_code, r, n) - 1,
       CASE WHEN bl.tier = 'HOSPITALITY' THEN 'VIP'
            WHEN r = 1 AND n IN (1, 16)  THEN 'WHEELCHAIR'   -- aisle ends of the front row
            ELSE 'STANDARD' END
FROM blocks bl
JOIN stands st ON st.id = bl.stand_id
CROSS JOIN generate_series(1, 10) AS r
CROSS JOIN generate_series(1, 16) AS n
WHERE st.stadium_id = '00000000-0000-0000-0000-00000000a001';

UPDATE stadiums
SET total_capacity = (SELECT count(*) FROM seats WHERE stadium_id = stadiums.id AND is_active)
WHERE id = '00000000-0000-0000-0000-00000000a001';

-- One upcoming match, with its inventory, prices, a flash sale and a refund policy.
INSERT INTO matches (id, stadium_id, home_team, away_team, starts_at) VALUES
    ('00000000-0000-0000-0000-00000000b001', '00000000-0000-0000-0000-00000000a001',
     'Mumbai', 'Chennai', '2027-03-20 14:00:00+00');

INSERT INTO match_seats (match_id, seat_id)
SELECT '00000000-0000-0000-0000-00000000b001', id
FROM seats
WHERE stadium_id = '00000000-0000-0000-0000-00000000a001' AND is_active;

INSERT INTO match_block_prices (match_id, block_id, price)
SELECT '00000000-0000-0000-0000-00000000b001',
       bl.id,
       CASE bl.tier WHEN 'LOWER' THEN 1500 WHEN 'UPPER' THEN 800 ELSE 5000 END
FROM blocks bl
JOIN stands st ON st.id = bl.stand_id
WHERE st.stadium_id = '00000000-0000-0000-0000-00000000a001';

INSERT INTO sales (match_id, name, starts_at, ends_at, discount_percent) VALUES
    ('00000000-0000-0000-0000-00000000b001', 'Launch flash sale',
     '2027-03-01 06:30:00+00', '2027-03-01 08:30:00+00', 20);

INSERT INTO refund_policy_tiers (match_id, min_hours_before_start, refund_percent) VALUES
    ('00000000-0000-0000-0000-00000000b001', 168, 90),
    ('00000000-0000-0000-0000-00000000b001', 48, 50),
    ('00000000-0000-0000-0000-00000000b001', 0, 0);

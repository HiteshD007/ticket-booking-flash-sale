-- Users now live in auth-service's own database (D-028, D-033). bookings.user_id stays, as the id from the verified
-- token; no foreign key can point into another database.
ALTER TABLE bookings DROP CONSTRAINT bookings_user_id_fkey;
DROP TABLE users;

-- Deleting a match or a stadium (admin CRUD) removes what belongs to it in one statement.
-- bookings → matches and matches → stadiums have NO cascade on purpose: the database itself refuses to delete a match
-- that was ever booked, or a stadium that has matches (D-068).
ALTER TABLE sales               DROP CONSTRAINT sales_match_id_fkey,
                                ADD  CONSTRAINT sales_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id) ON DELETE CASCADE;
ALTER TABLE refund_policy_tiers DROP CONSTRAINT refund_policy_tiers_match_id_fkey,
                                ADD  CONSTRAINT refund_policy_tiers_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id) ON DELETE CASCADE;
ALTER TABLE match_block_prices  DROP CONSTRAINT match_block_prices_match_id_fkey,
                                ADD  CONSTRAINT match_block_prices_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id) ON DELETE CASCADE;
ALTER TABLE match_seats         DROP CONSTRAINT match_seats_match_id_fkey,
                                ADD  CONSTRAINT match_seats_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id) ON DELETE CASCADE;
ALTER TABLE waiting_rooms       DROP CONSTRAINT waiting_rooms_match_id_fkey,
                                ADD  CONSTRAINT waiting_rooms_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id) ON DELETE CASCADE;

-- "Does this match still have live bookings?" (edit, cancel). Partial: finished bookings aren't in it.
CREATE INDEX bookings_match_live_idx ON bookings (match_id) WHERE status IN ('PENDING_PAYMENT', 'CONFIRMED');
-- "Was it ever booked?" and the foreign key check of a delete.
CREATE INDEX bookings_match_idx ON bookings (match_id);
-- "Is the stadium free at that time?"
CREATE INDEX matches_stadium_starts_idx ON matches (stadium_id, starts_at);

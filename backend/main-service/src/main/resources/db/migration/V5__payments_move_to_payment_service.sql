-- Payments now live in payment-service's own database (D-035). Nothing was ever written to this table.
DROP TABLE payments;

-- The payment that confirmed the booking. A second one for the same booking is refunded.
ALTER TABLE bookings ADD COLUMN payment_id uuid;

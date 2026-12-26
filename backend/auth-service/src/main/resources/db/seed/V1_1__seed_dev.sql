-- Dev users. Same ids as the old users table in main-service, so existing bookings still belong to them.
INSERT INTO users (id, phone, name, role) VALUES
    ('00000000-0000-0000-0000-00000000c001', '+919000000001', 'Admin', 'ADMIN'),
    ('00000000-0000-0000-0000-00000000c002', '+919000000002', 'Test User', 'USER');

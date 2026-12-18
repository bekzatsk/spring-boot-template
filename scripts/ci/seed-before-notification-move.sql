-- A database as 0.2.2 left it: the core's migrations applied, the notification tables in `auth`,
-- one row in each. check-notification-move.sql looks for these rows after the move.
INSERT INTO auth.users (id, email) VALUES ('00000000-0000-7000-8000-00000000a001', 'seed@example.test');
INSERT INTO auth.device_tokens (id, user_id, platform, fcm_token, device_id)
VALUES ('00000000-0000-7000-8000-00000000d001', '00000000-0000-7000-8000-00000000a001', 'IOS', 'seed-token', 'seed-device');
INSERT INTO auth.notification_history (id, user_id, type, recipient, title, body)
VALUES ('00000000-0000-7000-8000-00000000d002', '00000000-0000-7000-8000-00000000a001', 'SINGLE', 'seed-token', 't', 'b');
INSERT INTO auth.notification_preferences (id, user_id, channel)
VALUES ('00000000-0000-7000-8000-00000000d003', '00000000-0000-7000-8000-00000000a001', 'PUSH');
INSERT INTO auth.mail_history (id, user_id, to_address, subject)
VALUES ('00000000-0000-7000-8000-00000000d004', '00000000-0000-7000-8000-00000000a001', 'seed@example.test', 's');
INSERT INTO auth.notification_topics (id, name) VALUES ('00000000-0000-7000-8000-00000000d005', 'seed-topic');

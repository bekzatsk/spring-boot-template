-- The state after notificationFlyway on PostgreSQL, on a database seeded by
-- seed-before-notification-move.sql. Any failed check raises, and psql (ON_ERROR_STOP) exits non-zero.
DO $$
DECLARE
    t text;
    n bigint;
    fk_tables text[] := ARRAY['device_tokens', 'notification_history', 'notification_preferences', 'mail_history'];
BEGIN
    -- 1. Every table is in `notification`, none is left in `auth`, and its seeded row came with it.
    FOREACH t IN ARRAY fk_tables || 'notification_topics'::text LOOP
        IF to_regclass('notification.' || t) IS NULL THEN
            RAISE EXCEPTION 'notification.% does not exist', t;
        END IF;
        IF to_regclass('auth.' || t) IS NOT NULL THEN
            RAISE EXCEPTION 'auth.% is still there', t;
        END IF;
        EXECUTE format('SELECT count(*) FROM notification.%I', t) INTO n;
        IF n <> 1 THEN
            RAISE EXCEPTION 'notification.% has % rows, the seeded row was 1', t, n;
        END IF;
    END LOOP;

    -- 2. The foreign keys to auth.users moved with the tables: declared, validated, ON DELETE CASCADE.
    FOREACH t IN ARRAY fk_tables LOOP
        IF NOT EXISTS (
            SELECT 1 FROM pg_constraint c
            WHERE c.contype = 'f' AND c.conrelid = ('notification.' || t)::regclass
              AND c.confrelid = 'auth.users'::regclass AND c.convalidated AND c.confdeltype = 'c'
        ) THEN
            RAISE EXCEPTION 'notification.% has no validated ON DELETE CASCADE foreign key to auth.users', t;
        END IF;
    END LOOP;

    -- 3. ... and PostgreSQL enforces them across the schemas: an unknown user is refused.
    FOREACH t IN ARRAY fk_tables LOOP
        BEGIN
            CASE t
                WHEN 'device_tokens' THEN
                    INSERT INTO notification.device_tokens (id, user_id, platform, fcm_token, device_id)
                    VALUES (gen_random_uuid(), gen_random_uuid(), 'IOS', 'orphan-token', 'orphan-device');
                WHEN 'notification_history' THEN
                    INSERT INTO notification.notification_history (id, user_id, type, recipient, title, body)
                    VALUES (gen_random_uuid(), gen_random_uuid(), 'SINGLE', 'r', 't', 'b');
                WHEN 'notification_preferences' THEN
                    INSERT INTO notification.notification_preferences (id, user_id, channel)
                    VALUES (gen_random_uuid(), gen_random_uuid(), 'EMAIL');
                WHEN 'mail_history' THEN
                    INSERT INTO notification.mail_history (id, user_id, to_address, subject)
                    VALUES (gen_random_uuid(), gen_random_uuid(), 'x@example.test', 's');
            END CASE;
            RAISE EXCEPTION 'notification.% accepted a row for a user that does not exist', t;
        EXCEPTION WHEN foreign_key_violation THEN
            NULL; -- expected
        END;
    END LOOP;

    -- 4. Deleting the user in `auth` removes its rows in `notification` (ON DELETE CASCADE).
    DELETE FROM auth.users WHERE id = '00000000-0000-7000-8000-00000000a001';
    FOREACH t IN ARRAY fk_tables LOOP
        EXECUTE format('SELECT count(*) FROM notification.%I', t) INTO n;
        IF n <> 0 THEN
            RAISE EXCEPTION 'notification.% kept % rows of a deleted user', t, n;
        END IF;
    END LOOP;

    RAISE NOTICE 'Notification tables moved with their rows; foreign keys to auth.users kept and enforced.';
END
$$;

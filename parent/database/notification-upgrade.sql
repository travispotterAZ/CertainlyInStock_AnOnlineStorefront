-- notification_db upgrade, run by db-init (run-all.sql) on every `docker compose up`.
--
-- Hibernate (ddl-auto=update) creates and extends the notifications table, but it never drops
-- a constraint or fills a new NOT NULL column. A database created before notifications had a
-- "kind" (one email per order) needs both, so this script:
--   1. adds the kind column, existing rows being order confirmations;
--   2. drops the old unique constraint on order_id alone (an order can now have a confirmation
--      and an "unfulfilled" email; Hibernate adds the (order_id, kind) constraint itself).
-- On a fresh volume the table does not exist yet and nothing happens. Idempotent.
DO $$
DECLARE
    constraint_name text;
BEGIN
    IF to_regclass('public.notifications') IS NULL THEN
        RETURN;
    END IF;

    ALTER TABLE notifications ADD COLUMN IF NOT EXISTS kind VARCHAR(32) NOT NULL DEFAULT 'ORDER_CONFIRMATION';

    FOR constraint_name IN
        SELECT c.conname
        FROM pg_constraint c
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
        WHERE c.conrelid = 'public.notifications'::regclass
          AND c.contype = 'u'
          AND cardinality(c.conkey) = 1
          AND a.attname = 'order_id'
    LOOP
        EXECUTE format('ALTER TABLE notifications DROP CONSTRAINT %I', constraint_name);
    END LOOP;
END $$;

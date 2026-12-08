-- Database setup, run by the db-init service on every `docker compose up`:
--   psql -v ON_ERROR_STOP=1 -d postgres -f /sql/run-all.sql
-- Works on a fresh volume and on an existing one. Everything here must be idempotent:
-- a script that fails on its second run stops the whole stack from starting.
--
-- Only product_db has hand-written SQL. The other services' tables are created by
-- Hibernate (ddl-auto=update), so they only need their database to exist (plus one upgrade
-- step for notification_db that Hibernate cannot do itself).

-- 1. One database per service (CREATE DATABASE has no IF NOT EXISTS in PostgreSQL).
SELECT 'CREATE DATABASE auth_db'         WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'auth_db')\gexec
SELECT 'CREATE DATABASE user_db'         WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'user_db')\gexec
SELECT 'CREATE DATABASE product_db'      WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'product_db')\gexec
SELECT 'CREATE DATABASE cart_db'         WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'cart_db')\gexec
SELECT 'CREATE DATABASE order_db'        WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'order_db')\gexec
SELECT 'CREATE DATABASE notification_db' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'notification_db')\gexec

-- 2. product_db schema, then demo data.
\connect product_db
\ir product.sql
\ir product-seed.sql

-- 3. notification_db: upgrade a notifications table created before email kinds existed.
\connect notification_db
\ir notification-upgrade.sql

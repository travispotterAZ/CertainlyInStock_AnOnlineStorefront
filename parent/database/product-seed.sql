-- Development demo data for product_db. Run by db-init after product.sql on every
-- `docker compose up`; never loaded by the tests. Must stay idempotent.
BEGIN;

-- Demo products, only on an empty catalog, so existing data is never touched.
-- pid is left to the identity column so its sequence stays correct.
INSERT INTO product (category, image, price, status, date_added, last_updated)
SELECT v.category, v.image, v.price, v.status, CURRENT_DATE, CURRENT_DATE
FROM (VALUES
    ('Shoes',       'https://example.com/images/shoes.png',      59.99, TRUE),
    ('Tops',        'https://example.com/images/tops.png',       24.99, TRUE),
    ('Bottoms',     'https://example.com/images/bottoms.png',    39.99, TRUE),
    ('Accessories', 'https://example.com/images/accessories.png', 14.99, TRUE),
    ('Outerwear',   'https://example.com/images/outerwear.png',  89.99, TRUE)
) AS v (category, image, price, status)
WHERE NOT EXISTS (SELECT 1 FROM product);

-- Starting stock for every product that has no inventory row yet. Rows that already
-- exist (for example stock an admin has set) are left alone.
INSERT INTO inventory (pid, qty, backorder)
SELECT pid, 25, FALSE FROM product
ON CONFLICT (pid) DO NOTHING;

COMMIT;

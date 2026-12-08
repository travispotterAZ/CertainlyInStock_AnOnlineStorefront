-- Development demo data for product_db. Run by db-init after product.sql on every
-- docker compose up; never loaded by the tests. Must stay idempotent.

BEGIN;

-- Populate the storefront when the product catalog is empty.
-- Existing product records are preserved.
INSERT INTO product (category, image, price, status, date_added, last_updated)
SELECT v.category, v.image, v.price, v.status, CURRENT_DATE, CURRENT_DATE
FROM (VALUES
    ('Running Shoes', '/products/running-shoes.jpg', 89.99, TRUE),
    ('Casual Sneakers', '/products/casual-sneakers.jpg', 64.99, TRUE),
    ('Classic T-Shirt', '/products/classic-tshirt.jpg', 24.99, TRUE),
    ('Polo Shirt', '/products/polo-shirt.jpg', 34.99, TRUE),
    ('Slim Fit Jeans', '/products/slim-fit-jeans.jpg', 49.99, TRUE),
    ('Joggers', '/products/joggers.jpg', 39.99, TRUE),
    ('Pullover Hoodie', '/products/pullover-hoodie.jpg', 54.99, TRUE),
    ('Denim Jacket', '/products/denim-jacket.jpg', 79.99, FALSE)
) AS v (category, image, price, status)
WHERE NOT EXISTS (SELECT 1 FROM product);

-- Starting stock for products without an inventory row.
-- Existing inventory quantities are preserved.
INSERT INTO inventory (pid, qty, backorder)
SELECT pid, 25, FALSE FROM product
ON CONFLICT (pid) DO NOTHING;

COMMIT;
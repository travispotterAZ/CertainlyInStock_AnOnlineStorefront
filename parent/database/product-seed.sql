-- Populate the CertainlyInStock storefront with demonstration products.
-- Apply to product_db after initializing the product schema.

BEGIN;

INSERT INTO product (
    category,
    image,
    price,
    status,
    date_added,
    last_updated
)
SELECT
    seed.category,
    seed.image,
    seed.price,
    seed.status,
    CURRENT_DATE,
    CURRENT_DATE
FROM (
    VALUES
        ('Running Shoes', '/products/running-shoes.jpg', 89.99, TRUE),
        ('Casual Sneakers', '/products/casual-sneakers.jpg', 64.99, TRUE),
        ('Classic T-Shirt', '/products/classic-tshirt.jpg', 24.99, TRUE),
        ('Polo Shirt', '/products/polo-shirt.jpg', 34.99, TRUE),
        ('Slim Fit Jeans', '/products/slim-fit-jeans.jpg', 49.99, TRUE),
        ('Joggers', '/products/joggers.jpg', 39.99, TRUE),
        ('Pullover Hoodie', '/products/pullover-hoodie.jpg', 54.99, TRUE),
        ('Denim Jacket', '/products/denim-jacket.jpg', 79.99, FALSE)
) AS seed(category, image, price, status)
WHERE NOT EXISTS (
    SELECT 1
    FROM product
    WHERE product.category = seed.category
);

COMMIT;
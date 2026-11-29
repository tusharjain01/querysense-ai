INSERT INTO ecommerce.categories (category_id, name, created_at) VALUES
(1, 'Electronics', '2026-01-01T00:00:00Z'), (2, 'Books', '2026-01-01T00:00:00Z');
INSERT INTO ecommerce.customers (customer_id, name, email, city, state, created_at) VALUES
(1, 'Alice', 'alice@example.invalid', 'Mumbai', 'MH', '2026-01-01T00:00:00Z'),
(2, 'Bob', 'bob@example.invalid', 'Delhi', 'DL', '2026-01-01T00:00:00Z');
INSERT INTO ecommerce.products (product_id, category_id, name, price, cost_price, created_at) VALUES
(1, 1, 'Phone', 1000.00, 700, '2026-01-01T00:00:00Z'), (2, 2, 'Novel', 500.00, 300, '2026-01-01T00:00:00Z');
INSERT INTO ecommerce.orders (order_id, customer_id, order_date, status, total_amount) VALUES
(1, 1, '2026-11-15T10:00:00Z', 'COMPLETED', 2000.00),
(2, 2, '2026-11-20T10:00:00Z', 'COMPLETED', 500.00),
(3, 1, '2026-11-21T10:00:00Z', 'CANCELLED', 900.00);
INSERT INTO ecommerce.order_items (item_id, order_id, product_id, quantity, unit_price, unit_cost) VALUES
(1, 1, 1, 2, 1000.00, 700.00),
(2, 2, 2, 1, 500.00, 300.00),
(3, 3, 1, 1, 900.00, 600.00);

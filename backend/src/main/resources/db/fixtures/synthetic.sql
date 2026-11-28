SET LOCAL TIME ZONE 'UTC';

CREATE TEMP TABLE fixture_settings ON COMMIT DROP AS
SELECT current_setting('querysense.fixture_seed')::bigint AS seed,
       current_setting('querysense.fixture_customers')::integer AS customers,
       current_setting('querysense.fixture_categories')::integer AS categories,
       current_setting('querysense.fixture_products')::integer AS products,
       current_setting('querysense.fixture_orders')::integer AS orders,
       (current_setting('querysense.fixture_anchor')::date::timestamp AT TIME ZONE 'UTC') AS anchor;

INSERT INTO ecommerce.customers (customer_id, name, email, city, state, created_at)
SELECT id, 'Synthetic customer ' || id, 'customer' || id || '@example.invalid',
       (ARRAY['Mumbai', 'Pune', 'Bengaluru', 'Chennai'])[region],
       (ARRAY['Maharashtra', 'Maharashtra', 'Karnataka', 'Tamil Nadu'])[region],
       anchor - interval '731 days'
FROM fixture_settings
CROSS JOIN LATERAL generate_series(1, customers) AS ids(id)
CROSS JOIN LATERAL (SELECT 1 + mod(abs(seed + id * 37::bigint), 4) AS region) AS regions;

INSERT INTO ecommerce.categories (category_id, name, created_at)
SELECT id, 'Category ' || id, anchor - interval '731 days'
FROM fixture_settings CROSS JOIN LATERAL generate_series(1, categories) AS ids(id);

INSERT INTO ecommerce.products (product_id, category_id, name, price, cost_price, created_at)
SELECT id, 1 + mod(id - 1, categories), 'Product ' || id, price, round(price * 0.6, 2),
       anchor - interval '731 days'
FROM fixture_settings
CROSS JOIN LATERAL generate_series(1, products) AS ids(id)
CROSS JOIN LATERAL (SELECT (100 + mod(abs(seed + id * 97::bigint), 9000))::numeric / 10 AS price) AS prices;

INSERT INTO ecommerce.orders (order_id, customer_id, order_date, status, total_amount)
SELECT id, 1 + mod(abs(seed + id * 31::bigint), customers),
       anchor - (8 + mod(abs(seed + id * 17::bigint), 723)) * interval '24 hours',
       CASE WHEN id % 10 = 0 THEN 'CANCELLED'
            WHEN id % 10 = 1 THEN 'PENDING' ELSE 'COMPLETED' END,
       0
FROM fixture_settings CROSS JOIN LATERAL generate_series(1, orders) AS ids(id);

INSERT INTO ecommerce.order_items (item_id, order_id, product_id, quantity, unit_price, unit_cost)
SELECT (o.order_id - 1) * 5 + line, o.order_id, p.product_id,
       1 + mod(abs(s.seed + o.order_id * 13 + line * 7), 5),
       p.price, p.cost_price
FROM ecommerce.orders o
CROSS JOIN fixture_settings s
CROSS JOIN LATERAL generate_series(1, 1 + mod(o.order_id, 5)::integer) AS lines(line)
JOIN ecommerce.products p
  ON p.product_id = 1 + mod(abs(s.seed + o.order_id * 41 + line * 23), s.products);

UPDATE ecommerce.orders o SET total_amount = totals.amount
FROM (SELECT order_id, sum(quantity * unit_price) AS amount
      FROM ecommerce.order_items GROUP BY order_id) AS totals
WHERE totals.order_id = o.order_id;

INSERT INTO ecommerce.payments (payment_id, order_id, amount, status, created_at, paid_at)
SELECT order_id, order_id, total_amount,
       CASE status WHEN 'COMPLETED' THEN 'PAID' WHEN 'PENDING' THEN 'PENDING' ELSE 'FAILED' END,
       order_date,
       CASE WHEN status = 'COMPLETED' THEN order_date + interval '1 hour' END
FROM ecommerce.orders;

INSERT INTO ecommerce.returns (return_id, item_id, quantity, refund_amount, status, returned_at)
SELECT i.item_id, i.item_id, 1, CASE WHEN i.item_id % 3 = 0 THEN i.unit_price ELSE 0 END,
       CASE i.item_id % 3 WHEN 0 THEN 'APPROVED' WHEN 1 THEN 'REQUESTED' ELSE 'REJECTED' END,
       o.order_date + interval '168 hours'
FROM ecommerce.order_items i JOIN ecommerce.orders o USING (order_id)
WHERE o.status = 'COMPLETED' AND i.item_id % 7 = 0;

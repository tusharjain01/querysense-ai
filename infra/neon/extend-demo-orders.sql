-- Development fixtures only. Run with the analytics owner in one transaction,
-- after setting the session timezone to the analytics business timezone.
SELECT pg_advisory_xact_lock(726039835413);

WITH calendar AS (
    SELECT month_start::date AS month_start
    FROM generate_series(
        LEAST(date_trunc('year', CURRENT_DATE), date_trunc('month', CURRENT_DATE) - interval '1 month'),
        date_trunc('month', CURRENT_DATE),
        interval '1 month'
    ) AS months(month_start)
),
products AS (
    SELECT product_id, price, cost_price,
           row_number() OVER (ORDER BY category_id) AS slot
    FROM (
        SELECT DISTINCT ON (category_id) product_id, category_id, price, cost_price
        FROM ecommerce.products
        WHERE price > cost_price
        ORDER BY category_id, product_id
    ) AS products_per_category
    ORDER BY category_id
    LIMIT 8
),
customer AS (
    SELECT customer_id FROM ecommerce.customers ORDER BY customer_id LIMIT 1
),
planned AS (
    SELECT 9000000000000 + extract(year FROM month_start)::bigint * 100000
               + extract(month FROM month_start)::bigint * 1000 + wave * 10 + slot AS id,
           customer_id, product_id, price, cost_price,
           (wave + slot)::integer AS quantity,
           ((month_start + wave * 5 - 4) + TIME '10:00')::timestamptz AS ordered_at
    FROM calendar
    CROSS JOIN products
    CROSS JOIN customer
    CROSS JOIN generate_series(1, 4) AS waves(wave)
    WHERE month_start + wave * 5 - 4 < CURRENT_DATE
),
inserted_orders AS (
    INSERT INTO ecommerce.orders (order_id, customer_id, order_date, status, total_amount)
    SELECT id, customer_id, ordered_at, 'COMPLETED', quantity * price FROM planned
    ON CONFLICT (order_id) DO NOTHING
    RETURNING order_id
),
inserted_items AS (
    INSERT INTO ecommerce.order_items (item_id, order_id, product_id, quantity, unit_price, unit_cost)
    SELECT id, id, product_id, quantity, price, cost_price
    FROM planned JOIN inserted_orders ON order_id = id
    RETURNING item_id
),
inserted_payments AS (
    INSERT INTO ecommerce.payments (payment_id, order_id, amount, status, created_at, paid_at)
    SELECT id, id, quantity * price, 'PAID', ordered_at, ordered_at + interval '1 hour'
    FROM planned JOIN inserted_orders ON order_id = id
    RETURNING payment_id
)
SELECT (SELECT count(*) FROM inserted_orders) AS orders_added,
       (SELECT count(*) FROM inserted_items) AS items_added,
       (SELECT count(*) FROM inserted_payments) AS payments_added;

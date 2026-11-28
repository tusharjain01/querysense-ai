CREATE SCHEMA ecommerce;
CREATE SCHEMA analytics;
ALTER DEFAULT PRIVILEGES REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;

CREATE TABLE ecommerce.customers (
    customer_id bigint PRIMARY KEY CHECK (customer_id > 0),
    name text NOT NULL CHECK (btrim(name) <> ''),
    email text NOT NULL UNIQUE,
    city text NOT NULL,
    state text NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE INDEX customers_city_idx ON ecommerce.customers (city);

CREATE TABLE ecommerce.categories (
    category_id bigint PRIMARY KEY CHECK (category_id > 0),
    name text NOT NULL UNIQUE,
    description text,
    created_at timestamptz NOT NULL
);

CREATE TABLE ecommerce.products (
    product_id bigint PRIMARY KEY CHECK (product_id > 0),
    category_id bigint NOT NULL REFERENCES ecommerce.categories (category_id),
    name text NOT NULL,
    price numeric(14, 2) NOT NULL CHECK (price >= 0 AND price <> 'NaN'),
    cost_price numeric(14, 2) NOT NULL CHECK (cost_price BETWEEN 0 AND price),
    created_at timestamptz NOT NULL
);
CREATE INDEX products_category_idx ON ecommerce.products (category_id);

CREATE TABLE ecommerce.orders (
    order_id bigint PRIMARY KEY CHECK (order_id > 0),
    customer_id bigint NOT NULL REFERENCES ecommerce.customers (customer_id),
    order_date timestamptz NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'CANCELLED')),
    total_amount numeric(14, 2) NOT NULL CHECK (total_amount >= 0 AND total_amount <> 'NaN')
);
CREATE INDEX orders_customer_idx ON ecommerce.orders (customer_id);
CREATE INDEX orders_status_date_idx ON ecommerce.orders (status, order_date);

CREATE TABLE ecommerce.order_items (
    item_id bigint PRIMARY KEY CHECK (item_id > 0),
    order_id bigint NOT NULL REFERENCES ecommerce.orders (order_id),
    product_id bigint NOT NULL REFERENCES ecommerce.products (product_id),
    quantity integer NOT NULL CHECK (quantity > 0),
    unit_price numeric(14, 2) NOT NULL CHECK (unit_price >= 0 AND unit_price <> 'NaN'),
    unit_cost numeric(14, 2) NOT NULL CHECK (unit_cost BETWEEN 0 AND unit_price)
);
CREATE INDEX order_items_order_idx ON ecommerce.order_items (order_id);
CREATE INDEX order_items_product_idx ON ecommerce.order_items (product_id);

CREATE TABLE ecommerce.payments (
    payment_id bigint PRIMARY KEY CHECK (payment_id > 0),
    order_id bigint NOT NULL UNIQUE REFERENCES ecommerce.orders (order_id),
    amount numeric(14, 2) NOT NULL CHECK (amount >= 0 AND amount <> 'NaN'),
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'PAID', 'FAILED')),
    created_at timestamptz NOT NULL,
    paid_at timestamptz,
    CHECK ((status = 'PAID') = (paid_at IS NOT NULL)),
    CHECK (paid_at >= created_at)
);

CREATE TABLE ecommerce.returns (
    return_id bigint PRIMARY KEY CHECK (return_id > 0),
    item_id bigint NOT NULL UNIQUE REFERENCES ecommerce.order_items (item_id),
    quantity integer NOT NULL CHECK (quantity > 0),
    refund_amount numeric(14, 2) NOT NULL CHECK (refund_amount >= 0 AND refund_amount <> 'NaN'),
    status varchar(16) NOT NULL CHECK (status IN ('REQUESTED', 'APPROVED', 'REJECTED')),
    returned_at timestamptz NOT NULL,
    CHECK (status = 'APPROVED' OR refund_amount = 0)
);

CREATE VIEW analytics.customers AS
    SELECT customer_id, name, city, state FROM ecommerce.customers;
CREATE VIEW analytics.categories AS
    SELECT category_id, name FROM ecommerce.categories;
CREATE VIEW analytics.products AS
    SELECT product_id, category_id, name, price FROM ecommerce.products;
CREATE VIEW analytics.orders AS
    SELECT order_id, customer_id, order_date, status, total_amount FROM ecommerce.orders;
CREATE VIEW analytics.order_items AS
    SELECT item_id, order_id, product_id, quantity, unit_price, unit_cost FROM ecommerce.order_items;

GRANT USAGE ON SCHEMA analytics TO querysense_analytics_reader;
GRANT SELECT ON analytics.customers, analytics.categories, analytics.products,
    analytics.orders, analytics.order_items TO querysense_analytics_reader;

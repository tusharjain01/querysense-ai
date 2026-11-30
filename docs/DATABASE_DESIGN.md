# Database design

Neon hosts `querysense_app` and `querysense_analytics`. The Neon bootstrap creates databases and logins. Apply versioned SQL from `db/migration/app` and `db/migration/analytics` explicitly as the corresponding schema owner before starting the backend. Hibernate does not generate DDL.

Spring uses the primary application pool and `transactionManager` for JPA. The qualified `analyticsJdbcTemplate` and `analyticsTransactionManager` target the reader pool. Mark analytics transactions read-only to have the transaction manager issue `SET TRANSACTION READ ONLY`. The PostgreSQL role also defaults to read-only transactions. There are no cross-database transactions in this phase.

## Application metadata

All primary keys are UUIDs supplied by the application. Times use `timestamptz`. Updates must maintain `updated_at` when the service layer is implemented.

| Table | Relevant columns and constraints |
|---|---|
| `app.users` | Normalized unique email, nonempty password hash, enabled flag, creation and update times |
| `app.refresh_tokens` | User FK, unique token hash, family ID, creation/expiry/revocation times, optional replacement constrained to the same user and family |
| `app.conversations` | Owner FK, title, nonnegative optimistic version, state, paired active turn and lease, soft-deletion and update times |
| `app.messages` | Conversation FK, turn ID, role, content, optional response type and creation time |
| `app.query_history` | Conversation FK, unique client message ID per conversation, request hash, status, JSONB intent, parameters, result, assumptions and metrics, optional SQL template |
| `app.audit_events` | Nullable user FK, action, resource, outcome, trace ID and creation time. The runtime can insert and read events. |
| `app.login_rate_limits` | Client IP primary key, attempt count, fixed-window expiration, and expiry index. Spring deletes expired windows periodically. |

Conversation indexes support owner-scoped listing and lease lookup. Message and query-history indexes support stable chronological retrieval. Token indexes support family and expiration lookups. Audit indexes support user/time and trace lookup. User IDs, optimistic versions and client message IDs support future authorization and idempotency logic. This phase creates their storage and constraints.

```mermaid
erDiagram
  USERS ||--o{ REFRESH_TOKENS : owns
  USERS ||--o{ CONVERSATIONS : owns
  USERS o|--o{ AUDIT_EVENTS : actor
  CONVERSATIONS ||--o{ MESSAGES : contains
  CONVERSATIONS ||--o{ QUERY_HISTORY : records
```

## Analytics data

Private base tables live in `ecommerce`. Primary keys are positive `bigint` IDs. Money uses exact `numeric(14,2)`, and fixture timestamps are generated in UTC.

| Private table | Main fields | Approved view columns |
|---|---|---|
| `customers` | ID, synthetic name and email, city, state, creation time | `customer_id, name, city, state` |
| `categories` | ID, unique name, description, creation time | `category_id, name` |
| `products` | ID, category FK, name, price, cost price, creation time | `product_id, category_id, name, price` |
| `orders` | ID, customer FK, order time, status, total | `order_id, customer_id, order_date, status, total_amount` |
| `order_items` | ID, order and product FKs, positive quantity, historical unit price and unit cost | `item_id, order_id, product_id, quantity, unit_price, unit_cost` |
| `payments` | ID, unique order FK, amount, status, created and paid times | Private |
| `returns` | ID, unique item FK, positive quantity, refund amount, status, return time | Private |

Views are in `analytics` and explicitly project approved business columns. The reader has no access to the private schema. Base tables index foreign keys, customer city, and order status/time. Unique order and item FKs in payments and returns also serve as indexes.

```mermaid
erDiagram
  CUSTOMERS ||--o{ ORDERS : places
  CATEGORIES ||--o{ PRODUCTS : contains
  ORDERS ||--o{ ORDER_ITEMS : contains
  PRODUCTS ||--o{ ORDER_ITEMS : sold_as
  ORDERS ||--o| PAYMENTS : paid_by
  ORDER_ITEMS ||--o| RETURNS : returned_as
```

Supported statuses are `PENDING / COMPLETED / CANCELLED` for orders, `PENDING / PAID / FAILED` for payments, and `REQUESTED / APPROVED / REJECTED` for returns. The fixture derives order totals from item quantities and recorded prices, creates one payment per order, and generates returns on completed orders only. Return quantity stays within the purchased quantity. Approved returns refund that quantity at the historical unit price. Pending and rejected returns carry zero refund. The database enforces referential integrity, money/quantity constraints, allowed statuses and same-row checks. The generator and integration assertions cover cross-table financial rules. There is no analytics ingestion API.

### Metric definitions

All metrics use completed orders. Amounts are INR. Revenue is gross completed order value before refunds, tax, discounts and shipping. Time grouping uses the business timezone specified by the [semantic design](SEMANTIC_LAYER.md).

| Metric | Grain | Formula |
|---|---|---|
| Revenue | Order | Sum of `total_amount` |
| Product revenue | Order item | Sum of `quantity * unit_price` |
| Order count | Order | Count of distinct `order_id` |
| Units sold | Order item | Sum of `quantity` |
| Gross profit | Order item | Sum of `quantity * (unit_price - unit_cost)` |
| Average order value | Order | Average of `total_amount` |

Use order-item grain for product and category sales. Joining orders to items before summing order totals can multiply revenue by the number of lines per order.

## Database roles

| Login | Connects to | Privileges |
|---|---|---|
| Neon project administrator | Hosted Neon branch | Creates and owns the two databases and provisions the restricted logins |
| `querysense_app_owner` | `querysense_app` | Owns app DDL |
| `querysense_app_runtime` | `querysense_app` | Usage of `app`; explicit CRUD on application tables and read/insert on audit events |
| `querysense_analytics_owner` | `querysense_analytics` | Owns analytics DDL, views; development fixture writer |
| `querysense_analytics_reader` | `querysense_analytics` | Usage of `analytics`, SELECT on the five views, fixed search path, read-only default, 5-second statement and 1-second lock timeouts |

Bootstrap revokes PUBLIC connect and temporary-object privileges on both QuerySense databases. The two product databases also revoke PUBLIC access to the `public` schema. The analytics database revokes public execution of large-object creation functions, which otherwise do not require schema creation privileges. There are no role memberships or runtime grants to private tables. The default transaction mode is a second layer. Explicit object grants still deny writes if a client changes its session default. PostgreSQL’s built-in catalog visibility and functions still require application-level query policy when arbitrary generated SQL is introduced. Production deployments should provision the same boundaries through their infrastructure and keep migration secrets out of routine runtime configuration.

## Bootstrap and fixtures

Follow the [README](../README.md) to provision Neon and start Spring. Bootstrap is safe to rerun serially with the same settings, on the same Neon branch. Bootstrap stops if an existing QuerySense login has unexpected role attributes or membership, or if an existing QuerySense database has the wrong owner. It does not reconcile arbitrary object grants. Password changes for existing logins require an explicit credential rotation by the database administrator. Spring rejects a runtime username that matches its configured migration username even when migrations are disabled. Pool acquisition timeouts can be set with `APP_DB_POOL_CONNECTION_TIMEOUT` and `ANALYTICS_DB_POOL_CONNECTION_TIMEOUT`.

The `seed` profile runs a one-shot CLI, uses the analytics owner and is unavailable with `prod`. Seeding is opt-in and atomic. A transaction-scoped advisory lock serializes competing invocations. The generator uses READ COMMITTED so the emptiness check sees a competing seed’s commit after waiting for the lock. A populated database causes the command to stop before changing data. Use a fresh analytics database for a different seed or preset.

| Preset | Customers | Categories | Products | Orders | Items |
|---|---:|---:|---:|---:|---:|
| `small` | 12 | 3 | 10 | 20 | 60 |
| `demo` | 10,000 | 20 | 1,000 | 100,000 | 300,000 |

Both presets default to seed 42 and anchor `2026-01-01`. Override `querysense.seed.value`, `anchor`, `customers`, `categories`, `products`, or `orders` via CLI properties. The same settings reproduce the same records, including prices and dates. Fixture email addresses use `example.invalid`. Integration tests check both sizes and the small fixture’s known completed revenue of INR 11,375.40.

## Vector extension

Neon supplies pgvector. The privileged Neon bootstrap installs it in the administrator-owned `querysense_app.vector_store` schema. The app owner and runtime logins get schema usage. The analytics database has no vector extension. Any future embedding tables and indexes should be introduced through an versioned application SQL script. This setup provides vector types and operators. The application has no embedding or retrieval flow yet. [pgvector release](https://github.com/pgvector/pgvector/releases/tag/v0.8.7) · [PostgreSQL extension privileges](https://www.postgresql.org/docs/17/sql-createextension.html)

## Hosted PostgreSQL on Neon

A dedicated Neon branch can host both QuerySense databases. Use the direct endpoint for explicit schema setup and the Hikari pools. The production and development application datasource boundaries stay the same. The optional backend container connects directly to Neon.

The project administrator owns both database objects and installs pgvector. App and analytics migration roles get `CONNECT` and `CREATE` only on their respective databases and own the schemas and objects they create. SQL-created runtime roles receive the existing migration grants. Bootstrap revokes PUBLIC privileges on both QuerySense databases. It leaves the Neon maintenance database and provider-owned catalogs under Neon’s management. Neon administrators cannot change ACLs on built-in functions, so the large-object function revokes apply only to the isolated Testcontainers database. The reader’s default read-only mode and app-table/view boundaries still apply. Application SQL validation remains necessary before exposing analytics execution. [Neon roles and privileges](https://neon.com/docs/manage/roles) · [Neon pgvector](https://neon.com/docs/extensions/pgvector)

The [setup steps](../README.md#use-hosted-postgresql-on-neon) cover fresh provisioning. Existing local data stays in its local volume until migrated separately.


### Extend a populated Neon demo database

[Extend demo orders](../infra/neon/extend-demo-orders.sql) adds completed synthetic orders, matching items, and paid payments through the current month. It reuses existing customers and products. Run it with the analytics owner on a synthetic development database, inside one transaction with the session timezone set to the application's business timezone. The script holds the fixture advisory lock and uses a reserved ID range so rerunning it in the same month keeps the existing records and inserts only missing orders. Read-only runtime permissions stay in place.

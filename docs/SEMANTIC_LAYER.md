# Analytics semantic layer

Phase 6 provides an internal catalog for the five approved views in the `analytics` schema. The service reads names, data types, numeric precision and scale, and reported nullability from PostgreSQL's `information_schema` through the analytics runtime data source. It requires effective SELECT privilege on each column and intersects the results with the view and column allowlist in `backend/src/main/resources/semantic/catalog.yml`. PostgreSQL views do not carry primary and foreign key constraints, so the catalog declares logical keys based on the direct projections of the constrained source tables. View nullability is metadata and may be more conservative than the source constraints.

## Metrics

All six metrics require `analytics.orders.status = COMPLETED`. Currency is INR. Calendar grouping uses `Asia/Kolkata` and weeks start on Monday. Amounts are gross completed-order values before refunds. Sales tax, discounts, and shipping charges are outside the model. City and state describe the customer, and payment and return data are outside the approved views.

| Metric | Base grain | Calculation | Compatible dimensions |
|---|---|---|---|
| `REVENUE` | One row per order | Sum stored order totals | Customer, city, state, day, week, month |
| `PRODUCT_REVENUE` | One row per line item | Sum quantity × unit sale price | Order dimensions plus product and category |
| `ORDER_COUNT` | One row per order | Count distinct order IDs | Customer, city, state, day, week, month |
| `UNITS_SOLD` | One row per line item | Sum quantity | Order dimensions plus product and category |
| `GROSS_PROFIT` | One row per line item | Sum quantity × (unit sale price − historical unit cost) | Order dimensions plus product and category |
| `AVG_ORDER_VALUE` | One row per order | Average of stored order totals | Customer, city, state, day, week, month |

Product revenue uses historical line prices. Gross profit measures merchandise margin before refunds and operating costs. Changing a grouping does not silently change which metric is used. Product-level order count and average order value are unsupported. Entity dimensions carry their IDs so later consumers can distinguish equal display names.

## Join safety

Every approved edge goes from a foreign key to the target view's logical primary key.

- Orders → customers via `customer_id`.
- Order items → orders via `order_id`.
- Order items → products via `product_id`.
- Products → categories via `category_id`.

The catalog validates the key columns and types and rejects cycles, multiple routes to the same view, unknown identifiers, incompatible dimensions, bad calculation operand counts or types, and missing completed-order filters. `resolve` starts at the metric grain and follows only approved forward paths. An order metric cannot traverse orders → order items, which would repeat totals for orders with multiple items. Future SQL generation and validation must consume the resolved plan. The registry does not parse or execute SQL.

## Linking and prompt context

`link` lowercases with a fixed locale, tokenizes whole words, and takes the longest configured phrase at each position. For example, “product revenue” resolves to `PRODUCT_REVENUE`, “buyer” to `CUSTOMER`, and “sales” retains `REVENUE` and `UNITS_SOLD` as candidates. “Delivery city” suppresses the generic city match. “Net revenue”, “net sales”, and “refund-adjusted revenue” suppress the gross metric candidates. The linker provides candidates. Intent recognition, negotiation of ambiguous requests, and value extraction belong to later phases.

`promptContext` accepts a selection of metric and dimension IDs. The output includes only the selected calculations, mandatory filter, dimensions, join paths, logical grain keys, and relevant approved columns and types. It uses deterministic ordering and does not include input text, database rows, credentials, or private tables.

## Startup, refresh, and verification

Configuration and view metadata are required for normal startup. `SEMANTIC_METADATA_TIMEOUT_SECONDS` defaults to five seconds, in addition to the existing connection pool timeout. The immutable catalog is cached per backend instance. An internal synchronized `refresh()` rereads live metadata and publishes a new snapshot only after validation succeeds. Readers can keep using the previous snapshot if refresh fails. YAML changes require a deployment. There is no HTTP refresh route. View uniqueness depends on the approved view definitions continuing to preserve source grain, so view changes need schema review.

Run `./mvnw clean verify` from `backend/` with Java 21 and Docker available. `SemanticCatalogTest` exercises business rules without a database. `PostgresFoundationIT` checks extraction with the restricted role and refresh after temporarily replacing SELECT with REFERENCES, which keeps metadata visible without allowing reads. When using Neon, rebuild and start the backend with `docker compose up -d --build --wait backend`. Startup validates the deployed views without reading business rows.

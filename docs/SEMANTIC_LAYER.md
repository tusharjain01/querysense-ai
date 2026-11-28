# Semantic layer

Business metrics are versioned configuration, not model guesses. Registry validates all names, grain, allowed dimensions, mandatory predicates and relationships at startup. Use fully qualified analytics views, canonical aliases and explicit column references. The LLM may select metric IDs but may not invent formulas.

| Metric ID | Grain | Formula | Mandatory filter |
|---|---|---|---|
| REVENUE | ORDER | SUM(o.total_amount) | o.status = COMPLETED |
| PRODUCT_REVENUE | ORDER_ITEM | SUM(oi.quantity * oi.unit_price) | o.status = COMPLETED |
| ORDER_COUNT | ORDER | COUNT(DISTINCT o.order_id) | o.status = COMPLETED |
| UNITS_SOLD | ORDER_ITEM | SUM(oi.quantity) | o.status = COMPLETED |
| GROSS_PROFIT | ORDER_ITEM | SUM(oi.quantity * (oi.unit_price-oi.unit_cost)) | o.status = COMPLETED |
| AVG_ORDER_VALUE | ORDER | AVG(o.total_amount) | o.status = COMPLETED |

Revenue means gross completed order value before returns, not net revenue or cash received. No refund deduction in MVP. Show this assumption. Product/category revenue uses PRODUCT_REVENUE. Customer/city/order-time revenue uses REVENUE unless product filters require item-level semantics; clarify if meaning changes. Reject unsupported combinations rather than silently switching grain.

## Dimensions and joins
CUSTOMER, CITY, STATE via customers; PRODUCT and CATEGORY via products/categories; DAY, WEEK, MONTH via order_date in business timezone. Approved paths orders.customer_id -> customers.customer_id; order_items.order_id -> orders.order_id; order_items.product_id -> products.product_id; products.category_id -> categories.category_id. Never aggregate order totals after an unbounded one-to-many join. ORDER_COUNT by product requires distinct orders and explicit compatible plan. AVG_ORDER_VALUE cannot be grouped by product in MVP. Require deterministic tie-breaker by entity ID for rankings.

## Synonyms and ambiguity
Buyer/customer -> CUSTOMER; sales -> REVENUE or UNITS_SOLD; best/top -> ranking with unknown metric unless explicit; profit -> GROSS_PROFIT; recent -> ambiguous period; last month -> previous calendar month. Never map delivery city to customer city silently.

## Config shape
```yaml
metrics:
  PRODUCT_REVENUE:
    grain: ORDER_ITEM
    expression: 'SUM(oi.quantity * oi.unit_price)'
    requiredFilters: ['o.status = :completedStatus']
    dimensions: [PRODUCT, CATEGORY, CUSTOMER, CITY, DAY, MONTH]
```
Store metrics.yml, dimensions.yml, relationships.yml, synonyms.yml under backend resources/semantic. Parameter names/values derive from trusted registry. Unit tests cover each metric, joins, defaults and incompatible combinations. Semantic correctness should be enforced by canonical query templates/compiler for supported MVP queries; model SQL candidates outside verifiable subset are rejected.

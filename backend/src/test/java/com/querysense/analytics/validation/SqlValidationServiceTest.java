package com.querysense.analytics.validation;

import com.querysense.analytics.generation.GeneratedQuery;
import com.querysense.analytics.generation.QueryParameter;
import com.querysense.analytics.intent.FilterOperator;
import com.querysense.analytics.intent.IntentExtractionService;
import com.querysense.analytics.intent.QueryFilter;
import com.querysense.analytics.intent.QueryIntent;
import com.querysense.analytics.intent.QueryOperation;
import com.querysense.analytics.intent.SortDirection;
import com.querysense.analytics.intent.TimeRange;
import com.querysense.analytics.semantic.AnalyticsSchema;
import com.querysense.analytics.semantic.AnalyticsSchema.Column;
import com.querysense.analytics.semantic.AnalyticsSchema.ColumnRef;
import com.querysense.analytics.semantic.AnalyticsSchema.DataType;
import com.querysense.analytics.semantic.AnalyticsSchema.Relationship;
import com.querysense.analytics.semantic.AnalyticsSchema.Table;
import com.querysense.analytics.semantic.SchemaRegistryService;
import com.querysense.analytics.semantic.SemanticDefinitions.Calculation;
import com.querysense.analytics.semantic.SemanticDefinitions.Dimension;
import com.querysense.analytics.semantic.SemanticDefinitions.DimensionKind;
import com.querysense.analytics.semantic.SemanticDefinitions.Filter;
import com.querysense.analytics.semantic.SemanticDefinitions.Metric;
import com.querysense.analytics.semantic.SemanticDefinitions.MetricPlan;
import com.querysense.common.web.ApiException;
import com.querysense.common.web.ErrorCode;
import com.querysense.llm.LlmGateway;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SqlValidationServiceTest {
    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-01T20:00:00Z"), ZoneId.of("UTC"));
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final TimeRange FEB = new TimeRange(
            Instant.parse("2026-01-31T18:30:00Z"),
            Instant.parse("2026-02-28T18:30:00Z"));

    private final SchemaRegistryService registry = registry();
    private final IntentExtractionService intents = new IntentExtractionService(
            mock(LlmGateway.class), registry, VALIDATION.getValidator(), CLOCK, 100);
    private final SqlValidationService service = new SqlValidationService(
            registry, intents, new SqlValidationSettings(4, 25, 25, 20, 30), 100);

    @AfterAll
    static void closeValidation() {
        VALIDATION.close();
    }

    @Test
    void validatesSafeAggregationRankingAndTrendQueries() {
        var aggIntent = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE",
                List.of(), List.of(), FEB, null, null, null);
        var aggQuery = new GeneratedQuery(
                "SELECT sum(o.total_amount) AS revenue FROM analytics.orders o "
                        + "WHERE o.status = :req_status_0 AND o.order_date >= :time_start AND o.order_date < :time_end",
                List.of(
                        QueryParameter.text("req_status_0", "COMPLETED"),
                        QueryParameter.timestamp("time_start", FEB.startInclusive()),
                        QueryParameter.timestamp("time_end", FEB.endExclusive())),
                List.of("Currency is INR"),
                aggIntent);

        ValidatedQuery validatedAgg = service.validate(aggQuery);
        assertThat(ValidatedQuery.class.getConstructors()).isEmpty();
        assertThat(validatedAgg.sql()).contains("analytics.orders");
        assertThat(validatedAgg.parameters()).hasSize(3);

        var rankIntent = new QueryIntent(QueryOperation.RANKING, null, "PRODUCT_REVENUE",
                List.of("CATEGORY"),
                List.of(new QueryFilter(new ColumnRef("customers", "city"),
                        FilterOperator.EQ, List.of(new QueryFilter.Text("Pune")))),
                FEB, null, SortDirection.DESC, 5);
        var rankQuery = new GeneratedQuery(
                "SELECT c.category_id, c.name, sum(oi.quantity * (oi.unit_price - oi.unit_cost)) AS product_revenue "
                        + "FROM analytics.order_items oi "
                        + "JOIN analytics.orders o ON oi.order_id = o.order_id "
                        + "JOIN analytics.customers cust ON o.customer_id = cust.customer_id "
                        + "JOIN analytics.products p ON oi.product_id = p.product_id "
                        + "JOIN analytics.categories c ON p.category_id = c.category_id "
                        + "WHERE o.status = :req_status_0 AND cust.city = :filter_0 "
                        + "AND o.order_date >= :time_start AND o.order_date < :time_end "
                        + "GROUP BY c.category_id, c.name "
                        + "ORDER BY product_revenue DESC, c.category_id ASC "
                        + "LIMIT :limit",
                List.of(
                        QueryParameter.text("req_status_0", "COMPLETED"),
                        QueryParameter.text("filter_0", "Pune"),
                        QueryParameter.timestamp("time_start", FEB.startInclusive()),
                        QueryParameter.timestamp("time_end", FEB.endExclusive()),
                        QueryParameter.integer("limit", 5)),
                List.of(),
                rankIntent);

        ValidatedQuery validatedRank = service.validate(rankQuery);
        assertThat(validatedRank.intent().operation()).isEqualTo(QueryOperation.RANKING);

        var trendIntent = new QueryIntent(QueryOperation.TREND, null, "REVENUE",
                List.of("MONTH"), List.of(), FEB, null, null, 12);
        var trendQuery = new GeneratedQuery(
                "SELECT date_trunc('month', analytics.orders.order_date AT TIME ZONE 'Asia/Kolkata') AS period, "
                        + "sum(analytics.orders.total_amount) AS revenue "
                        + "FROM analytics.orders WHERE analytics.orders.status = :req_status_0 "
                        + "AND analytics.orders.order_date >= :time_start AND analytics.orders.order_date < :time_end "
                        + "GROUP BY period ORDER BY period ASC LIMIT :limit",
                List.of(
                        QueryParameter.text("req_status_0", "COMPLETED"),
                        QueryParameter.timestamp("time_start", FEB.startInclusive()),
                        QueryParameter.timestamp("time_end", FEB.endExclusive()),
                        QueryParameter.integer("limit", 12)),
                List.of(),
                trendIntent);

        assertThat(service.validate(trendQuery).parameters()).hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "o.order_date >= :time_end AND o.order_date < :time_start",
            "o.order_date > :time_start AND o.order_date <= :time_end",
            "o.order_date >= :time_start OR o.order_date < :time_end",
            "o.order_id >= :time_start AND o.order_id < :time_end"
    })
    void rejectsParametersThatDoNotConstrainTheValidatedDateWindow(String predicate) {
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(), List.of(),
                FEB, null, null, 5);
        var query = new GeneratedQuery("SELECT o.order_id FROM analytics.orders o WHERE "
                + predicate + " ORDER BY o.order_id LIMIT :limit",
                List.of(QueryParameter.timestamp("time_start", FEB.startInclusive()),
                        QueryParameter.timestamp("time_end", FEB.endExclusive()),
                        QueryParameter.integer("limit", 5)), List.of(), intent);

        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> service.validate(query))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));
    }

    @Test
    void acceptsReversedOperandsAndRejectsBindingValuesDifferentFromIntent() {
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(), List.of(),
                FEB, null, null, 5);
        String sql = "SELECT o.order_id FROM analytics.orders o WHERE "
                + "(:time_start <= o.order_date AND :time_end > o.order_date) ORDER BY o.order_id LIMIT :limit";
        var start = QueryParameter.timestamp("time_start", FEB.startInclusive());
        var end = QueryParameter.timestamp("time_end", FEB.endExclusive());
        var limit = QueryParameter.integer("limit", 5);

        assertThat(service.validate(new GeneratedQuery(sql, List.of(start, end, limit), List.of(), intent)).parameters())
                .containsExactly(start, end, limit);
        var wrongStart = QueryParameter.timestamp("time_start", FEB.startInclusive().minusSeconds(1));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.validate(new GeneratedQuery(sql, List.of(wrongStart, end, limit),
                        List.of(), intent)))
                .satisfies(error -> assertThat(error.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // Disallowed statements & multi-statement
            "INSERT INTO analytics.orders (order_id) VALUES (1)",
            "UPDATE analytics.orders SET status = 'COMPLETED'",
            "DELETE FROM analytics.orders",
            "DROP VIEW analytics.orders",
            "CREATE TABLE analytics.evil (id int)",
            "SELECT sum(total_amount) FROM analytics.orders WHERE status = :req_status_0; DELETE FROM analytics.orders",
            // SELECT INTO and locking clauses
            "SELECT total_amount INTO analytics.temp FROM analytics.orders WHERE status = :req_status_0",
            "SELECT total_amount FROM analytics.orders WHERE status = :req_status_0 FOR UPDATE",
            // SELECT * and t.*
            "SELECT * FROM analytics.orders WHERE status = :req_status_0",
            "SELECT o.* FROM analytics.orders o WHERE o.status = :req_status_0",
            // Nested subqueries & CTEs
            "WITH cte AS (SELECT total_amount FROM analytics.orders) SELECT sum(total_amount) FROM cte WHERE status = :req_status_0",
            "SELECT sum(total_amount) FROM (SELECT total_amount FROM analytics.orders) sub WHERE status = :req_status_0",
            "SELECT sum(total_amount) FROM analytics.orders WHERE status = :req_status_0 AND customer_id IN (SELECT customer_id FROM analytics.customers)",
            "SELECT (SELECT count(*) FROM analytics.orders) FROM analytics.orders WHERE status = :req_status_0",
            // Set operations
            "SELECT total_amount FROM analytics.orders WHERE status = :req_status_0 UNION SELECT total_amount FROM analytics.orders",
            // System catalogs, private schemas, and unqualified tables
            "SELECT table_name FROM information_schema.tables WHERE table_schema = :req_status_0",
            "SELECT tablename FROM pg_catalog.pg_tables WHERE schemaname = :req_status_0",
            "SELECT total_amount FROM ecommerce.orders WHERE status = :req_status_0",
            "SELECT email FROM app.users WHERE email = :req_status_0",
            "SELECT total_amount FROM orders WHERE status = :req_status_0",
            // Unauthorized columns & fan-out joins
            "SELECT c.email FROM analytics.orders o JOIN analytics.customers c ON o.customer_id = c.customer_id WHERE o.status = :req_status_0",
            "SELECT sum(o.total_amount) FROM analytics.orders o JOIN analytics.order_items oi ON o.order_id = oi.order_id WHERE o.status = :req_status_0",
            "SELECT sum(o.total_amount) FROM analytics.orders o CROSS JOIN analytics.customers c WHERE o.status = :req_status_0",
            // Unapproved functions
            "SELECT pg_sleep(5) FROM analytics.orders WHERE status = :req_status_0",
            "SELECT pg_catalog.lo_create(0) FROM analytics.orders WHERE status = :req_status_0",
            "SELECT version() FROM analytics.orders WHERE status = :req_status_0",
            "SELECT date_trunc('second', order_date AT TIME ZONE 'Asia/Kolkata') FROM analytics.orders WHERE status = :req_status_0",
            // Inline literals in WHERE and positional ? parameters
            "SELECT sum(total_amount) FROM analytics.orders WHERE status = 'COMPLETED'",
            "SELECT sum(total_amount) FROM analytics.orders WHERE status = ?",
            // Malformed SQL
            "SELECT sum(total_amount) FROM analytics.orders WHERE"
    })
    void rejectsUnsafeOrMalformedSql(String unsafeSql) {
        var intent = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE",
                List.of(), List.of(), null, null, null, null);
        var query = new GeneratedQuery(
                unsafeSql,
                List.of(QueryParameter.text("req_status_0", "COMPLETED")),
                List.of(),
                intent);

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.validate(query))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));
    }

    @Test
    void rejectsOversizedLimitMissingLimitAndParameterMismatch() {
        var listIntent = new QueryIntent(QueryOperation.LIST, "orders", null,
                List.of(), List.of(), null, null, null, 20);

        // Missing LIMIT on row-returning query
        var noLimit = new GeneratedQuery(
                "SELECT order_id FROM analytics.orders ORDER BY order_date DESC",
                List.of(QueryParameter.integer("limit", 20)),
                List.of(), listIntent);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.validate(noLimit))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));

        // Oversized literal LIMIT > maxResults
        var oversizedLimit = new GeneratedQuery(
                "SELECT order_id FROM analytics.orders ORDER BY order_date DESC LIMIT 500",
                List.of(), List.of(), listIntent);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.validate(oversizedLimit))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));

        // Parameter mismatch (bound parameter missing from SQL)
        var paramMismatch = new GeneratedQuery(
                "SELECT order_id FROM analytics.orders LIMIT :limit",
                List.of(
                        QueryParameter.integer("limit", 20),
                        QueryParameter.text("extra", "unused")),
                List.of(), listIntent);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.validate(paramMismatch))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));
    }

    @Test
    void rejectsDuplicateAliasesAndComplexityViolations() {
        var rankIntent = new QueryIntent(QueryOperation.RANKING, null, "PRODUCT_REVENUE",
                List.of("CATEGORY"), List.of(), null, null, SortDirection.DESC, 5);

        // Duplicate table alias
        var dupAlias = new GeneratedQuery(
                "SELECT a.name FROM analytics.order_items a "
                        + "JOIN analytics.products a ON a.product_id = a.product_id "
                        + "JOIN analytics.orders o ON a.order_id = o.order_id "
                        + "WHERE o.status = :req_status_0 GROUP BY a.name ORDER BY a.name DESC LIMIT :limit",
                List.of(
                        QueryParameter.text("req_status_0", "COMPLETED"),
                        QueryParameter.integer("limit", 5)),
                List.of(), rankIntent);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.validate(dupAlias))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));

        // Missing ORDER BY on RANKING
        var noOrderBy = new GeneratedQuery(
                "SELECT c.name, sum(oi.quantity * oi.unit_price) AS rev FROM analytics.order_items oi "
                        + "JOIN analytics.orders o ON oi.order_id = o.order_id "
                        + "JOIN analytics.products p ON oi.product_id = p.product_id "
                        + "JOIN analytics.categories c ON p.category_id = c.category_id "
                        + "WHERE o.status = :req_status_0 GROUP BY c.name LIMIT :limit",
                List.of(
                        QueryParameter.text("req_status_0", "COMPLETED"),
                        QueryParameter.integer("limit", 5)),
                List.of(), rankIntent);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.validate(noOrderBy))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SQL_POLICY_VIOLATION));
    }

    private static SchemaRegistryService registry() {
        var registry = mock(SchemaRegistryService.class);
        var tables = Map.of(
                "orders", table("orders",
                        column("order_id", DataType.BIGINT),
                        column("customer_id", DataType.BIGINT),
                        column("order_date", DataType.TIMESTAMPTZ),
                        column("status", DataType.VARCHAR),
                        column("total_amount", DataType.NUMERIC)),
                "order_items", table("order_items",
                        column("item_id", DataType.BIGINT),
                        column("order_id", DataType.BIGINT),
                        column("product_id", DataType.BIGINT),
                        column("quantity", DataType.INTEGER),
                        column("unit_price", DataType.NUMERIC),
                        column("unit_cost", DataType.NUMERIC)),
                "customers", table("customers",
                        column("customer_id", DataType.BIGINT),
                        column("name", DataType.VARCHAR),
                        column("city", DataType.VARCHAR),
                        column("state", DataType.VARCHAR)),
                "products", table("products",
                        column("product_id", DataType.BIGINT),
                        column("category_id", DataType.BIGINT),
                        column("name", DataType.VARCHAR),
                        column("price", DataType.NUMERIC)),
                "categories", table("categories",
                        column("category_id", DataType.BIGINT),
                        column("name", DataType.VARCHAR)));

        var relationships = List.of(
                new Relationship(new ColumnRef("orders", "customer_id"), new ColumnRef("customers", "customer_id")),
                new Relationship(new ColumnRef("order_items", "order_id"), new ColumnRef("orders", "order_id")),
                new Relationship(new ColumnRef("order_items", "product_id"), new ColumnRef("products", "product_id")),
                new Relationship(new ColumnRef("products", "category_id"), new ColumnRef("categories", "category_id")));

        when(registry.schema()).thenReturn(new AnalyticsSchema(tables, relationships));
        when(registry.businessTimezone()).thenReturn(INDIA);

        var completedFilter = List.of(new Filter(new ColumnRef("orders", "status"), "COMPLETED"));
        var revenue = new Metric("REVENUE", "orders", Calculation.SUM,
                List.of(new ColumnRef("orders", "total_amount")), completedFilter, Set.of("CITY", "STATE", "MONTH"));
        var productRevenue = new Metric("PRODUCT_REVENUE", "order_items", Calculation.SUM_PRODUCT,
                List.of(new ColumnRef("order_items", "quantity"), new ColumnRef("order_items", "unit_price")),
                completedFilter, Set.of("CITY", "STATE", "MONTH", "CATEGORY", "PRODUCT"));

        when(registry.metrics()).thenReturn(Map.of(
                "REVENUE", revenue,
                "PRODUCT_REVENUE", productRevenue));
        var categoryDim = new Dimension("CATEGORY", DimensionKind.FIELD,
                new ColumnRef("categories", "name"), new ColumnRef("categories", "category_id"));
        var monthDim = new Dimension("MONTH", DimensionKind.MONTH,
                new ColumnRef("orders", "order_date"), null);
        when(registry.dimensions()).thenReturn(Map.of(
                "CITY", new Dimension("CITY", DimensionKind.FIELD, new ColumnRef("customers", "city"), null),
                "STATE", new Dimension("STATE", DimensionKind.FIELD, new ColumnRef("customers", "state"), null),
                "MONTH", monthDim,
                "CATEGORY", categoryDim,
                "PRODUCT", new Dimension("PRODUCT", DimensionKind.FIELD, new ColumnRef("products", "name"), null)));

        when(registry.resolve(eq("REVENUE"), any())).thenReturn(new MetricPlan(revenue, List.of(), List.of(), INDIA));
        when(registry.resolve(eq("PRODUCT_REVENUE"), eq(Set.of("CATEGORY")))).thenReturn(
                new MetricPlan(productRevenue, List.of(categoryDim), List.of(
                        new Relationship(new ColumnRef("order_items", "order_id"), new ColumnRef("orders", "order_id")),
                        new Relationship(new ColumnRef("order_items", "product_id"), new ColumnRef("products", "product_id")),
                        new Relationship(new ColumnRef("products", "category_id"), new ColumnRef("categories", "category_id"))),
                        INDIA));
        when(registry.resolveColumn(any(), any(ColumnRef.class))).thenAnswer(invocation -> {
            String grain = invocation.getArgument(0);
            ColumnRef ref = invocation.getArgument(1);
            var table = tables.get(ref.table());
            var column = table == null ? null : table.columns().get(ref.column());
            if (column == null || (grain.equals("orders") && ref.table().equals("products"))) {
                throw new IllegalArgumentException();
            }
            return column;
        });
        return registry;
    }

    private static Column column(String name, DataType type) {
        return new Column(name, type, null, null, false);
    }

    private static Table table(String name, Column... columns) {
        var fields = new java.util.HashMap<String, Column>();
        for (Column column : columns) {
            fields.put(column.name(), column);
        }
        return new Table(name, fields, List.of());
    }
}

package com.querysense.analytics.generation;

import com.querysense.analytics.clarification.Ambiguity;
import com.querysense.analytics.clarification.AmbiguityType;
import com.querysense.analytics.clarification.ClarificationQuestion;
import com.querysense.analytics.clarification.ClarificationResolution;
import com.querysense.analytics.intent.AmbiguityCandidate.Field;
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
import com.querysense.llm.LlmException;
import com.querysense.llm.LlmGateway;
import com.querysense.llm.LlmRequest;
import com.querysense.llm.LlmResult;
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
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SqlGenerationServiceTest {
    private static final ValidatorFactory VALIDATION = Validation.buildDefaultValidatorFactory();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-01T20:00:00Z"), ZoneId.of("UTC"));
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final TimeRange FEB = new TimeRange(
            Instant.parse("2026-01-31T18:30:00Z"),
            Instant.parse("2026-02-28T18:30:00Z"));
    private static final TimeRange JAN = new TimeRange(
            Instant.parse("2025-12-31T18:30:00Z"),
            Instant.parse("2026-01-31T18:30:00Z"));

    private final LlmGateway gateway = mock(LlmGateway.class);
    private final SchemaRegistryService registry = registry();
    private final IntentExtractionService intents = new IntentExtractionService(
            gateway, registry, VALIDATION.getValidator(), CLOCK, 100);
    private final SqlGenerationService service = new SqlGenerationService(
            gateway, registry, intents, VALIDATION.getValidator(), 100);

    @AfterAll
    static void closeValidation() {
        VALIDATION.close();
    }

    @Test
    void appliesAClarifiedDateRangeToTheDeterministicOrderList() {
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null,
                List.of(), List.of(), FEB, null, SortDirection.DESC, 3);

        var result = service.generate(intent);

        assertThat(result.sql()).contains("analytics.orders.order_date >= :time_start",
                "analytics.orders.order_date < :time_end", "order_date DESC, analytics.orders.order_id DESC");
        assertThat(result.parameters()).containsExactly(QueryParameter.integer("limit", 3),
                QueryParameter.timestamp("time_start", FEB.startInclusive()),
                QueryParameter.timestamp("time_end", FEB.endExclusive()));
        verifyNoInteractions(gateway);
    }

    @Test
    void generatesAggregationWithRequiredStatusAndDateFilters() {
        var intent = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE",
                List.of(), List.of(), FEB, null, null, null);
        respond(new SqlProposal(
                "SELECT sum(analytics.orders.total_amount) AS revenue FROM analytics.orders "
                        + "WHERE analytics.orders.status = :req_status_0 "
                        + "AND analytics.orders.order_date >= :time_start "
                        + "AND analytics.orders.order_date < :time_end",
                List.of("req_status_0", "time_start", "time_end"),
                List.of("Currency is INR")));

        var result = service.generate(intent);

        assertThat(result.sql()).contains("analytics.orders", ":req_status_0", ":time_start", ":time_end");
        assertThat(result.parameters()).extracting(QueryParameter::name)
                .containsExactly("req_status_0", "time_start", "time_end");
        assertThat(result.parameters().get(0).value()).isEqualTo("COMPLETED");
        assertThat(result.parameters().get(1).value()).isEqualTo(FEB.startInclusive());
        assertThat(result.parameters().get(2).value()).isEqualTo(FEB.endExclusive());
        assertThat(result.assumptions()).contains("Filtered to analytics.orders.status = COMPLETED", "Currency is INR");

        var captor = ArgumentCaptor.forClass(LlmRequest.class);
        verify(gateway).generateStructured(captor.capture(), eq(SqlProposal.class));
        assertThat(captor.getValue().template()).isEqualTo(LlmRequest.Template.SQL_GENERATION_V1);
        assertThat(captor.getValue().userInput()).contains("REVENUE");
        assertThat(captor.getValue().trustedContext()).contains("Asia/Kolkata", ":req_status_0");
    }

    @Test
    void generatesRankingWithJoinsDeterministicSortAndExplicitLimit() {
        var intent = new QueryIntent(QueryOperation.RANKING, null, "PRODUCT_REVENUE",
                List.of("CATEGORY"),
                List.of(new QueryFilter(new ColumnRef("customers", "city"),
                        FilterOperator.EQ, List.of(new QueryFilter.Text("Pune")))),
                FEB, null, SortDirection.DESC, 5);
        respond(new SqlProposal(
                "SELECT analytics.categories.category_id, analytics.categories.name, "
                        + "sum(analytics.order_items.quantity * analytics.order_items.unit_price) AS product_revenue "
                        + "FROM analytics.order_items "
                        + "JOIN analytics.orders ON analytics.order_items.order_id = analytics.orders.order_id "
                        + "JOIN analytics.customers ON analytics.orders.customer_id = analytics.customers.customer_id "
                        + "JOIN analytics.products ON analytics.order_items.product_id = analytics.products.product_id "
                        + "JOIN analytics.categories ON analytics.products.category_id = analytics.categories.category_id "
                        + "WHERE analytics.orders.status = :req_status_0 "
                        + "AND analytics.customers.city = :filter_0 "
                        + "AND analytics.orders.order_date >= :time_start "
                        + "AND analytics.orders.order_date < :time_end "
                        + "GROUP BY analytics.categories.category_id, analytics.categories.name "
                        + "ORDER BY product_revenue DESC, analytics.categories.category_id ASC "
                        + "LIMIT :limit",
                List.of("req_status_0", "filter_0", "time_start", "time_end", "limit"),
                List.of()));

        var result = service.generate(intent);

        assertThat(result.parameters()).extracting(QueryParameter::name)
                .containsExactly("req_status_0", "filter_0", "time_start", "time_end", "limit");
        assertThat(result.parameters().get(1).value()).isEqualTo("Pune");
        assertThat(result.parameters().get(4).value()).isEqualTo(5);
    }

    @Test
    void generatesComparisonAndTrendQueriesWithBoundedLimit() {
        var comparison = new QueryIntent(QueryOperation.COMPARISON, null, "ORDER_COUNT",
                List.of(), List.of(), FEB, JAN, null, null);
        respond(new SqlProposal(
                "SELECT count(DISTINCT CASE WHEN analytics.orders.order_date >= :time_start "
                        + "AND analytics.orders.order_date < :time_end THEN analytics.orders.order_id END) AS current_orders, "
                        + "count(DISTINCT CASE WHEN analytics.orders.order_date >= :comp_start "
                        + "AND analytics.orders.order_date < :comp_end THEN analytics.orders.order_id END) AS previous_orders "
                        + "FROM analytics.orders WHERE analytics.orders.status = :req_status_0 LIMIT :limit",
                List.of("req_status_0", "time_start", "time_end", "comp_start", "comp_end", "limit"),
                List.of()));

        var compResult = service.generate(comparison);
        assertThat(compResult.parameters()).extracting(QueryParameter::name)
                .containsExactly("req_status_0", "time_start", "time_end", "comp_start", "comp_end", "limit");
        assertThat(compResult.assumptions()).anyMatch(a -> a.contains("Applied safe row limit"));

        var trend = new QueryIntent(QueryOperation.TREND, null, "REVENUE",
                List.of("MONTH"), List.of(), FEB, null, null, 12);
        respond(new SqlProposal(
                "SELECT date_trunc('month', analytics.orders.order_date AT TIME ZONE 'Asia/Kolkata') AS month, "
                        + "sum(analytics.orders.total_amount) AS revenue "
                        + "FROM analytics.orders WHERE analytics.orders.status = :req_status_0 "
                        + "AND analytics.orders.order_date >= :time_start "
                        + "AND analytics.orders.order_date < :time_end "
                        + "GROUP BY month ORDER BY month ASC LIMIT :limit",
                List.of("req_status_0", "time_start", "time_end", "limit"),
                List.of()));

        var trendResult = service.generate(trend);
        assertThat(trendResult.parameters()).extracting(QueryParameter::name)
                .containsExactly("req_status_0", "time_start", "time_end", "limit");
    }

    @Test
    void generatesListQueryWithNumericAndInFiltersFromApplicationIntent() {
        var intent = new QueryIntent(QueryOperation.LIST, "orders", null, List.of(),
                List.of(
                        new QueryFilter(new ColumnRef("orders", "total_amount"),
                                FilterOperator.GTE, List.of(new QueryFilter.Number(new BigDecimal("500.00")))),
                        new QueryFilter(new ColumnRef("customers", "city"),
                                FilterOperator.IN, List.of(new QueryFilter.Text("Pune"), new QueryFilter.Text("Mumbai")))),
                null, null, null, 20);
        respond(new SqlProposal(
                "SELECT analytics.orders.order_id, analytics.orders.total_amount FROM analytics.orders "
                        + "JOIN analytics.customers ON analytics.orders.customer_id = analytics.customers.customer_id "
                        + "WHERE analytics.orders.total_amount >= :filter_0 "
                        + "AND analytics.customers.city IN (:filter_1) "
                        + "ORDER BY analytics.orders.order_date DESC, analytics.orders.order_id DESC LIMIT :limit",
                List.of("filter_0", "filter_1", "limit"),
                List.of()));

        var result = service.generate(intent);

        assertThat(result.parameters()).hasSize(3);
        assertThat(result.parameters().get(0).type()).isEqualTo(QueryParameter.ParameterType.NUMBER);
        assertThat(result.parameters().get(0).value()).isEqualTo(new BigDecimal("500.00"));
        assertThat(result.parameters().get(1).type()).isEqualTo(QueryParameter.ParameterType.TEXT_LIST);
        assertThat(result.parameters().get(1).value()).isEqualTo(List.of("Pune", "Mumbai"));
        assertThat(result.parameters().get(2).value()).isEqualTo(20);
    }

    @Test
    void rejectsIncompleteClarificationAndMissingLimit() {
        var incomplete = new ClarificationResolution(
                ClarificationResolution.Status.QUESTION,
                new QueryIntent(QueryOperation.LIST, null, null, List.of(), List.of(), null, null, null, null),
                new ClarificationQuestion(Field.ENTITY, "Which entity?", List.of()),
                List.of(new Ambiguity(AmbiguityType.ENTITY, Field.ENTITY, List.of("orders"))),
                List.of(), 0, null);

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(incomplete))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        var listWithoutLimit = new QueryIntent(QueryOperation.LIST, "orders", null,
                List.of(), List.of(), null, null, null, null);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(listWithoutLimit))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        verifyNoInteractions(gateway);
    }

    @Test
    void rejectsFanOutJoinAndMissingSchemaReferences() {
        var orderRevenue = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE",
                List.of(), List.of(), null, null, null, null);

        // Order-grain metric trying to join order_items (double-counting risk)
        respond(new SqlProposal(
                "SELECT sum(analytics.orders.total_amount) FROM analytics.orders "
                        + "JOIN analytics.order_items ON analytics.orders.order_id = analytics.order_items.order_id "
                        + "WHERE analytics.orders.status = :req_status_0",
                List.of("req_status_0"),
                List.of()));

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(orderRevenue))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        // Unapproved column reference
        respond(new SqlProposal(
                "SELECT analytics.customers.email FROM analytics.orders "
                        + "JOIN analytics.customers ON analytics.orders.customer_id = analytics.customers.customer_id "
                        + "WHERE analytics.orders.status = :req_status_0",
                List.of("req_status_0"),
                List.of()));

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(orderRevenue))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        // Private schema reference
        respond(new SqlProposal(
                "SELECT sum(ecommerce.orders.total_amount) FROM ecommerce.orders WHERE status = :req_status_0",
                List.of("req_status_0"),
                List.of()));

        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(orderRevenue))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));
    }

    @Test
    void rejectsMalformedStructuredOutputAndParameterMismatch() {
        var intent = new QueryIntent(QueryOperation.AGGREGATION, null, "REVENUE",
                List.of(), List.of(), null, null, null, null);

        when(gateway.generateStructured(any(), eq(SqlProposal.class)))
                .thenThrow(new LlmException(LlmException.Reason.INVALID_RESPONSE));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(intent))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        // Missing required :req_status_0 placeholder (inline literal instead)
        respond(new SqlProposal(
                "SELECT sum(analytics.orders.total_amount) FROM analytics.orders WHERE analytics.orders.status = 'COMPLETED'",
                List.of(),
                List.of()));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(intent))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        // Semicolon / multi-statement injection attempt
        respond(new SqlProposal(
                "SELECT sum(analytics.orders.total_amount) FROM analytics.orders WHERE analytics.orders.status = :req_status_0; DROP TABLE app.users",
                List.of("req_status_0"),
                List.of()));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(intent))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        // Unqualified table name bypass attempt
        respond(new SqlProposal(
                "SELECT sum(analytics.orders.total_amount) FROM analytics.orders JOIN order_items ON analytics.orders.order_id = order_items.order_id WHERE analytics.orders.status = :req_status_0",
                List.of("req_status_0"),
                List.of()));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(intent))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INVALID_INTENT));

        // Provider rate limit and availability mapping
        when(gateway.generateStructured(any(), eq(SqlProposal.class)))
                .thenThrow(new LlmException(LlmException.Reason.RATE_LIMITED));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(intent))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PROVIDER_RATE_LIMITED));

        when(gateway.generateStructured(any(), eq(SqlProposal.class)))
                .thenThrow(new LlmException(LlmException.Reason.UNAVAILABLE));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> service.generate(intent))
                .satisfies(ex -> assertThat(ex.code()).isEqualTo(ErrorCode.LLM_UNAVAILABLE));
    }

    private void respond(SqlProposal proposal) {
        when(gateway.generateStructured(any(), eq(SqlProposal.class)))
                .thenReturn(new LlmResult<>(proposal, "mock", "mock", new LlmResult.Usage(10, 10, 20)));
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
        var orderCount = new Metric("ORDER_COUNT", "orders", Calculation.COUNT_DISTINCT,
                List.of(new ColumnRef("orders", "order_id")), completedFilter, Set.of("CITY", "STATE", "MONTH"));
        var productRevenue = new Metric("PRODUCT_REVENUE", "order_items", Calculation.SUM_PRODUCT,
                List.of(new ColumnRef("order_items", "quantity"), new ColumnRef("order_items", "unit_price")),
                completedFilter, Set.of("CITY", "STATE", "MONTH", "CATEGORY", "PRODUCT"));

        when(registry.metrics()).thenReturn(Map.of(
                "REVENUE", revenue,
                "ORDER_COUNT", orderCount,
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
        when(registry.resolve(eq("ORDER_COUNT"), any())).thenReturn(new MetricPlan(orderCount, List.of(), List.of(), INDIA));
        when(registry.resolve(eq("PRODUCT_REVENUE"), eq(Set.of("CATEGORY")))).thenReturn(
                new MetricPlan(productRevenue, List.of(categoryDim), List.of(
                        new Relationship(new ColumnRef("order_items", "order_id"), new ColumnRef("orders", "order_id")),
                        new Relationship(new ColumnRef("order_items", "product_id"), new ColumnRef("products", "product_id")),
                        new Relationship(new ColumnRef("products", "category_id"), new ColumnRef("categories", "category_id"))),
                        INDIA));
        when(registry.resolve(eq("REVENUE"), eq(Set.of("PRODUCT")))).thenThrow(new IllegalArgumentException());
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
        when(registry.promptContext(any())).thenReturn("Semantic catalog v1; timezone=Asia/Kolkata; currency=INR\n");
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
